"""Package a clean build for a formal release; resume only byte-verified files."""

import argparse
from concurrent.futures import ThreadPoolExecutor, as_completed
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import re
import subprocess
import sys
from tempfile import NamedTemporaryFile
import zipfile

ROOT = Path(__file__).resolve().parents[2]
CATALOG = Path("delta-game/delta-admin/src/main/resources/platform/catalog.json")
SOURCES = {
    "backend": Path("delta-game/delta-admin/target/delta-admin.jar"),
    "admin": Path("delta-admin-ui/dist"),
    "h5": Path("delta-h5/dist"),
}
ASSETS = {key: f"cangshuo-{key}.zip" for key in SOURCES}
STATE = ".package-state.json"
MANIFEST = "release-manifest.json"
sys.path.insert(0, str(ROOT / "deploy/qa"))
from build_identity import GENERATED_VERSION_FILE, tree_sha256


def read_json(path):
    return json.loads(path.read_text(encoding="utf-8"))


def json_atomic(target, data):
    with NamedTemporaryFile(dir=target.parent, prefix=".package-", delete=False) as file:
        temp = Path(file.name)
    try:
        temp.write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n", encoding="utf-8", newline="\n")
        temp.replace(target)
    finally:
        temp.unlink(missing_ok=True)


def sha(path):
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def git(*args):
    return subprocess.check_output(["git", *args], cwd=ROOT, text=True).strip()


def build_target(component, source, output, version, identity):
    target = output / ASSETS[component]
    with NamedTemporaryFile(dir=output, prefix=".package-", delete=False) as owned:
        temp = Path(owned.name)
    try:
        with zipfile.ZipFile(temp, "w", zipfile.ZIP_DEFLATED) as archive:
            if component == "backend":
                archive.write(source, "delta-admin.jar")
            else:
                for file in sorted(source.rglob("*")):
                    name = file.relative_to(source).as_posix()
                    if file.is_file() and name != GENERATED_VERSION_FILE:
                        archive.write(file, name)
                info = zipfile.ZipInfo(GENERATED_VERSION_FILE, date_time=(1980, 1, 1, 0, 0, 0))
                info.compress_type = zipfile.ZIP_DEFLATED
                archive.writestr(info, json.dumps({"version": version, "component": component, "buildId": identity}))
        asset = {"component": component, "name": target.name, "size": temp.stat().st_size, "sha256": sha(temp)}
        temp.replace(target)
        return asset
    finally:
        temp.unlink(missing_ok=True)


def matches(target, asset, component):
    return (type(asset) is dict and asset.get("component") == component and asset.get("name") == target.name
            and not target.is_symlink() and target.is_file() and target.stat().st_size == asset.get("size")
            and sha(target) == asset.get("sha256"))


def source_identity(sources, version):
    with zipfile.ZipFile(sources["backend"]) as jar:
        embedded = json.loads(jar.read("BOOT-INF/classes/platform/catalog.json"))
    if embedded.get("version") != version or embedded.get("schemaVersion") != 1:
        raise ValueError("backend build version or schemaVersion mismatch")
    return {key: sha(source) if key == "backend" else tree_sha256(source) for key, source in sources.items()}


def package(output, sources, version, commit, *, jobs=3, resume=False, check_source=None):
    """Use this run's owned output directory only. Never overwrite another release."""
    output.mkdir(parents=True, exist_ok=True)
    state_path, mf = output / STATE, output / MANIFEST
    if state_path.is_symlink() or mf.is_symlink() or any((output / n).is_symlink() for n in ASSETS.values()):
        raise ValueError("symlinked release paths are not supported")
    existing = [name for name in (STATE, MANIFEST, *ASSETS.values()) if (output / name).exists()]
    if existing and (not resume or STATE not in existing):
        raise ValueError("use a new output directory or --resume with this run's checkpoint")
    identities = source_identity(sources, version)
    fingerprint = {"receiptVersion": 1, "version": version, "commit": commit, "sources": identities}
    created_at = datetime.now(timezone.utc).isoformat()
    if resume and STATE in existing:
        state = read_json(state_path)
        if any(state.get(k) != v for k, v in fingerprint.items()):
            raise ValueError("checkpoint does not match commit, version and build identities; use a new output directory")
        created_at = state["createdAt"]
        previous = state["assets"]
    else:
        previous = {}
    done = {key: previous[key] for key, filename in ASSETS.items()
            if key in previous and matches(output / filename, previous[key], key)}
    if mf.exists():
        expected = {"schemaVersion": 1, "version": version, "commit": commit, "dirty": False,
                    "createdAt": created_at, "assets": [done[k] for k in SOURCES]} if len(done) == len(SOURCES) else None
        if expected is None or read_json(mf) != expected:
            raise ValueError("published local manifest or asset changed; never overwrite a finalized release")
        if check_source:
            check_source()
        print("reused all three verified assets and existing manifest")
        return expected

    def checkpoint():
        json_atomic(state_path, {**fingerprint, "createdAt": created_at, "assets": done})

    checkpoint()
    with ThreadPoolExecutor(max_workers=jobs) as pool:
        tasks = {k: pool.submit(build_target, k, sources[k], output, version, identities[k])
                 for k in SOURCES if k not in done}
        # Write progress as soon as each worker succeeds, irrespective of component order.
        keys = {task: key for key, task in tasks.items()}
        errors = []
        for task in as_completed(keys):
            key = keys[task]
            try:
                done[key] = task.result()
            except Exception as error:
                errors.append(error)
                continue
            checkpoint()
        if errors:
            raise errors[0]

    if check_source:
        check_source()
    if source_identity(sources, version) != identities:
        raise ValueError("build input changed during packaging; do not publish the output")
    assets = [done[k] for k in SOURCES]
    manifest = {"schemaVersion": 1, "version": version, "commit": commit, "dirty": False,
                "createdAt": created_at, "assets": assets}
    json_atomic(mf, manifest)
    for asset in assets:
        print(asset["component"], version, asset["size"], "verified/reused" if asset["component"] not in tasks else "built")
    print("manifest", version, commit, "clean")
    return manifest


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path)
    parser.add_argument("--resume", action="store_true", help="reuse matching, digest-checked local artifacts")
    parser.add_argument("--jobs", type=int, choices=(1, 2, 3), default=3)
    args = parser.parse_args(argv)
    output = args.output.resolve()
    if sys.platform == "win32" and output.drive.lower() != "d:":
        parser.error("release output must be on D:")
    try:
        version = read_json(ROOT / CATALOG)["version"]
        if not re.fullmatch(r"(?:0|[1-9][0-9]*)[.](?:0|[1-9][0-9]*)[.](?:0|[1-9][0-9]*)", version):
            raise ValueError("only stable releases can be packaged")
        commit = git("rev-parse", "HEAD")

        def clean():
            if git("rev-parse", "HEAD") != commit or git("status", "--porcelain"):
                raise ValueError("release must be packaged from the unchanged clean worktree")

        clean()
        if not args.resume:
            tag = subprocess.run(["git", "rev-parse", "-q", "--verify", "refs/tags/v" + version], cwd=ROOT,
                                 stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, check=False)
            if tag.returncode == 0:
                raise ValueError("version is already tagged; use --resume only for a finalized, matching local manifest")
        elif not (output / MANIFEST).is_file():
            tag_ref = subprocess.run(["git", "rev-parse", "-q", "--verify", "refs/tags/v" + version], cwd=ROOT,
                                     stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, check=False)
            if tag_ref.returncode == 0:
                raise ValueError("an existing tag forbids regenerating incomplete release assets")
        subprocess.run([sys.executable, str(ROOT / "scripts/check_version_alignment.py")], cwd=ROOT, check=True)
        sources = {key: ROOT / path for key, path in SOURCES.items()}
        subprocess.run([sys.executable, str(ROOT / "deploy/qa/check_static_assets.py"),
                        str(sources["admin"]), str(sources["h5"])], check=True)
        package(output, sources, version, commit, jobs=args.jobs, resume=args.resume, check_source=clean)
        return 0
    except (OSError, KeyError, ValueError, subprocess.CalledProcessError, zipfile.BadZipFile) as error:
        parser.exit(1, f"release packaging refused: {error}\n")


if __name__ == "__main__":
    raise SystemExit(main())
