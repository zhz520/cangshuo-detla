"""Bundle a local 520-only Vue cutover candidate, not an updater release."""
from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path
import subprocess
import sys
import zipfile

from build_identity import tree_sha256

ROOT = Path(__file__).resolve().parents[2]


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path)
    out = parser.parse_args().output.resolve()
    if sys.platform == "win32" and out.drive.lower() != "d:":
        raise SystemExit("Candidate output must be on D:")
    if out.exists():
        raise SystemExit("Use a new directory; do not overwrite an earlier candidate")

    def git(*args: str) -> str:
        return subprocess.check_output(["git", *args], cwd=ROOT, text=True).strip()

    if git("status", "--porcelain"):
        raise SystemExit("Candidate requires a clean worktree")
    if git("branch", "--show-current") != "codex/vue-h5-migration":
        raise SystemExit("Expected the isolated Vue migration branch")
    inventory = json.loads((ROOT / "contracts/h5-route-migration.json").read_text(encoding="utf-8"))
    if not inventory or any(row["status"] != "local" for row in inventory):
        raise SystemExit("Local functionality cutover is not complete")

    components = {
        "backend": ROOT / "delta-game/delta-admin/target/delta-admin.jar",
        "admin": ROOT / "delta-admin-ui/dist",
        "vue-h5": ROOT / "delta-h5/dist",
    }
    catalog = json.loads((ROOT / "delta-game/delta-admin/src/main/resources/platform/catalog.json").read_text(encoding="utf-8"))
    version = catalog["version"]
    for package in ("delta-admin-ui/package.json", "delta-h5/package.json"):
        if json.loads((ROOT / package).read_text(encoding="utf-8"))["version"] != version:
            raise SystemExit(f"Component source version mismatch: {package}")
    subprocess.run([sys.executable, "-B", str(ROOT / "deploy/qa/check_static_assets.py"),
                    str(components["admin"]), str(components["vue-h5"])], check=True)
    with zipfile.ZipFile(components["backend"]) as jar:
        built_version = json.loads(jar.read("BOOT-INF/classes/platform/catalog.json"))["version"]
    if built_version != version:
        raise SystemExit("Backend must be built from the same source version")

    out.mkdir(parents=True, exist_ok=False)
    artifacts = []
    for name, source in components.items():
        target = out / f"520-validation-{name}.zip"
        with zipfile.ZipFile(target, "w", zipfile.ZIP_DEFLATED) as archive:
            if source.is_file():
                archive.write(source, source.name)
            else:
                for member in sorted(source.rglob("*")):
                    if member.is_file():
                        archive.write(member, member.relative_to(source).as_posix())
                archive.writestr("cangshuo-version.json", json.dumps({
                    "version": version, "component": "h5" if name == "vue-h5" else name,
                    "buildId": tree_sha256(source),
                }))
        with target.open("rb") as stream:
            digest = hashlib.file_digest(stream, "sha256").hexdigest()
        artifacts.append({"name": target.name, "bytes": target.stat().st_size, "sha256": digest})
    for name in ("20261125-product-sku.sql", "20261126-product-service-facts.sql"):
        migration = ROOT / "deploy/baota/migrations" / name
        raw = migration.read_bytes()
        (out / name).write_bytes(raw)
        artifacts.append({"name": name, "bytes": len(raw), "sha256": hashlib.sha256(raw).hexdigest()})
    evidence = {
        "format": "delta-520-vue-validation-candidate-v1",
        "target": "520",
        "sourceVersion": version,
        "sourceCommit": git("rev-parse", "HEAD"),
        "formalRelease": False,
        "deployed": False,
        "requiresProductionBackupAndWeChatAcceptance": True,
        "artifacts": artifacts,
    }
    (out / "candidate-evidence.json").write_text(json.dumps(evidence, indent=2) + "\n", encoding="utf-8")
    print(out)


if __name__ == "__main__":
    main()
