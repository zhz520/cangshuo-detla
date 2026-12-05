"""Native release retention. Only a reviewed, digest-bound plan can unlink files."""

import argparse
import hashlib
import json
import os
import re
import stat
import subprocess
import sys
import time
from pathlib import Path

import shared_release

RELEASE_ID = re.compile(r"[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}")
PARTS = shared_release.COMPONENTS


def require(ok, message):
    if not ok:
        raise ValueError(message)


def digest(doc):
    return hashlib.sha256(json.dumps(doc, sort_keys=True, separators=(",", ":")).encode()).hexdigest()


def mark(p):
    s = p.lstat()
    return [s.st_dev, s.st_ino, s.st_mode, s.st_nlink, s.st_size, s.st_mtime_ns, s.st_ctime_ns]


def checked(path, directory=False):
    s = path.lstat()
    require(path.is_absolute() and path.resolve() == path and
            (stat.S_ISDIR(s.st_mode) if directory else stat.S_ISREG(s.st_mode) and s.st_nlink == 1),
            "unexpected type or alias: " + str(path))
    return path


def read(path):
    return shared_release.load_json(checked(path))


def fingerprint(path, tree=None):
    checked(path)
    before = mark(path)
    h = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            h.update(block)
            if tree is not None:
                tree.update(block)
    require(mark(path) == before, "file changed during verification: " + str(path))
    return {"size": before[4], "sha256": h.hexdigest()}


def backup_fingerprints(folder, tenants):
    """Same pre-switch receipt format as the installed daemon."""
    checked(folder, True)
    names = {"customer-files.tar.gz"} | {"tenant-" + t + ".sql" for t in tenants}
    require({p.name for p in folder.iterdir()} == names, "unexpected backup inventory")
    values = {name: fingerprint(folder / name) for name in sorted(names)}
    require(all(row["size"] > 0 for row in values.values()), "empty backup")
    return values


def check_spec(scope):
    rows = scope["lineage"]  # newest first; the last snapshot points OUTSIDE this chain.
    require(isinstance(rows, list) and len(rows) >= 3, "explicit retained pair and old releases required")
    ids, versions = [], []
    for row in rows:
        require(RELEASE_ID.fullmatch(row["id"]), "invalid frozen release ID")
        ids.append(row["id"])
        versions.append(shared_release.semver(row["version"], "frozen version"))
        for k in ("builds", "archives"):
            require(set(row[k]) == set(PARTS) and all(shared_release.HEX64.fullmatch(s)
                    for s in row[k].values()), "incomplete frozen component digests")
    require(len(set(ids)) == len(ids) and all(a > b for a, b in zip(versions, versions[1:])),
            "duplicate or unordered freeze")
    return rows


def mounted_sources(scope):
    ids = subprocess.check_output(["docker", "ps", "-aq", "--no-trunc"], text=True).splitlines()
    worker = scope["containerId"]
    require(re.fullmatch("[a-f0-9]{64}", worker) and worker in ids, "worker container identity missing")
    fmt = "{{.Id}} {{.Name}} {{.Image}} {{.State.Status}} {{json .Mounts}}"
    output = subprocess.check_output(["docker", "inspect", "-f", fmt, *ids], text=True).splitlines()
    require(len(output) == len(ids), "incomplete container inventory")
    found = set()
    for expected, line in zip(ids, output):
        cid, name, image, status, mounts = line.split(" ", 4)
        require(expected == cid, "container inventory changed")
        if cid == worker:
            require((name, image, status) == ("/delta-shared-worker", scope["imageId"], "running"),
                    "unexpected worker identity")
        for m in json.loads(mounts):
            if m["Type"] == "tmpfs":
                continue
            src = Path(m["Source"])
            require(m["Type"] in ("bind", "volume") and src.is_absolute(), "unknown mount source")
            if (cid == worker and m["Type"] == "bind" and str(src) == m["Destination"] and
                    src in (Path("/www/delta"), Path("/var/lib/delta-shared")) and src.resolve() == src):
                continue  # Only this verified worker's two management ancestors.
            found.update((src, src.resolve()))
    return found


def release_inventory(folder, row, protected):
    """Prove extracted bytes against the release build identities, even if an old ZIP is absent."""
    checked(folder, True)
    allowed = set(PARTS) | {k + ".zip" for k in PARTS}
    require(all(p.name in allowed for p in folder.iterdir()), "unexpected native release root entry")
    files, dirs = {}, []
    for k in PARTS:
        root = checked(folder / k, True)
        dirs.append(k)
        paths = []
        def walk(d):
            entries = list(d.iterdir())
            require(entries, "unregistered empty build directory")
            for p in entries:
                if stat.S_ISDIR(p.lstat().st_mode):
                    checked(p, True)
                    dirs.append(p.relative_to(folder).as_posix())
                    walk(p)
                else:
                    paths.append(checked(p))
        walk(root)
        if k == "backend":
            require(paths == [root / "delta-admin.jar"], "unexpected backend inventory")
            item = fingerprint(paths[0])
            require(item["sha256"] == row["builds"][k], "JAR differs from frozen build")
            files["backend/delta-admin.jar"] = item
        else:
            h = hashlib.sha256()
            version = root / "cangshuo-version.json"
            require(root / "index.html" in paths and version in paths and read(version) == {
                "version": row["version"], "component": k, "buildId": row["builds"][k]},
                "invalid web build identity")
            for p in sorted(paths, key=lambda x: x.relative_to(root).as_posix()):
                if p != version:
                    name = p.relative_to(root).as_posix().encode()
                    h.update(len(name).to_bytes(8, "big") + name + p.stat().st_size.to_bytes(8, "big"))
                files[p.relative_to(folder).as_posix()] = fingerprint(p, None if p == version else h)
            require(h.hexdigest() == row["builds"][k], "web tree differs from frozen build")
        archive = folder / (k + ".zip")
        if protected or os.path.lexists(archive):
            item = fingerprint(archive)
            require(item["sha256"] == row["archives"][k], "ZIP differs from frozen asset")
            files[archive.name] = item
    return files, sorted(dirs)


def in_window(scope):
    require(time.time() < scope["expires"], "cleanup acceptance expired")


def queue_idle(state, config):
    require(not any(os.path.lexists(state / n) for n in ("journal.json", "maintenance", "maintenance.flag")),
            "shared release under recovery")
    for p in (Path(config.get("inbox_dir") or state / "inbox"), state / "processing"):
        require(not any(checked(p, True).iterdir()), "release queue not idle")


def plan(config, scope, state, root, mounts):
    rows = check_spec(scope)
    tenants = scope["tenants"]
    require(isinstance(tenants, list) and tenants and len(tenants) == len(set(tenants))
            and all(shared_release.TENANT_ID.fullmatch(t) for t in tenants), "invalid frozen tenants")
    current = read(state / "current.json")
    require((current["releaseId"], current["release"], current["components"]) ==
            (rows[0]["id"], rows[0]["version"], dict.fromkeys(PARTS, rows[0]["version"])),
            "current state differs from freeze")
    releases = checked(root / "releases", True)
    backups = checked(state / "backups", True)
    require((root / "current").is_symlink() and (root / "current").resolve(strict=True)
            == releases / rows[0]["id"], "live pointer differs")
    audit = {}
    with checked(state / "audit.jsonl").open(encoding="utf-8") as stream:
        for line in stream:
            record = json.loads(line)
            audit[record.get("releaseId")] = record

    candidates, kept, absent = [], [], []
    def inventory(folder, kind, version, protected, files, dirs):
        item = {"path": str(folder), "kind": kind, "version": version, "files": files, "dirs": dirs}
        if not protected:
            require(not any(m == folder or m in folder.parents or folder in m.parents for m in mounts),
                    "candidate referenced by a container: " + str(folder))
            # Bind both preview and unlink to the individual filesystem objects, not just their names.
            item["stamps"] = {n: mark(folder / n) for n in ["", *dirs, *files]}
        (kept if protected else candidates).append(item)

    for i, row in enumerate(rows):
        key, version = row["id"], row["version"]
        record = audit.get(key, {})
        require((record.get("result"), record.get("serviceGroupId"), record.get("targetVersion")) ==
                ("SUCCEEDED", config["service_group_id"], version) and sorted(record["tenants"]) == sorted(tenants),
                "missing matching successful audit: " + key)
        folder = releases / key
        if i < 2 or os.path.lexists(folder):
            files, dirs = release_inventory(folder, row, i < 2)
            inventory(folder, "releases", version, i < 2, files, dirs)
        else:
            absent.append(str(folder))
        if i + 1 == len(rows):
            break  # Never touch the oldest ID's backup: it represents an unapproved older version.
        prior = rows[i + 1]
        receipt_path = state / "retention" / (key + ".json")
        receipt = read(receipt_path)
        if "nativeReceiptSha256" in row:
            require(fingerprint(receipt_path)["sha256"] == row["nativeReceiptSha256"], "historical receipt drift")
        if "snapshotSeal" in row:
            require(digest(receipt["backup"]) == row["snapshotSeal"], "historical snapshot seal drift")
        require(receipt["current"] == key and receipt["previousRelease"] == prior["id"] and
                receipt["previousPath"] == str(releases / prior["id"]) and record["fromVersion"] == prior["version"],
                "snapshot lineage differs: " + key)
        folder = backups / key
        if i == 0 or os.path.lexists(folder):
            files = backup_fingerprints(folder, tenants)
            require(files == receipt["backup"], "snapshot differs from sealed receipt")
            inventory(folder, "backups", prior["version"], i == 0, files, [])
        else:
            absent.append(str(folder))
    binding = {k: scope[k] for k in ("group", "expires", "containerId", "startedAt", "imageId",
               "configSha256", "gateSha256", "engineSha256") if k in scope}
    binding["lineage"] = [{k: r[k] for k in ("id", "version", "pins", "head") if k in r} for r in rows]
    return {"scopeSha256": digest(scope), "binding": binding, "keptReleaseId": rows[0]["id"], "keptRollbackId": rows[1]["id"],
            "keep": kept, "candidates": candidates, "absent": absent}


def cleanup(config, release_id, group, *, scope, expected=None, sources=None, before_apply=None):
    require(group and group == config["service_group_id"] == scope["group"] and config.get("allow_execute"),
            "exact enabled service group required")
    require(release_id == check_spec(scope)[0]["id"], "acceptance must name the frozen release")
    state, root = (checked(Path(config[k]), True) for k in ("state_dir", "root"))
    lock = state / "execute.lock"
    fd = os.open(lock, os.O_CREAT | os.O_EXCL | os.O_WRONLY | getattr(os, "O_NOFOLLOW", 0), 0o600)
    try:
        os.write(fd, str(os.getpid()).encode())
        in_window(scope)
        queue_idle(state, config)
        mounts = sources if sources is not None else lambda: mounted_sources(scope)
        p = plan(config, scope, state, root, mounts())
        sha = digest(p)
        if expected is None:
            return {"mode": "preview", "planSha256": sha, "plan": p}
        require(shared_release.HEX64.fullmatch(expected) and expected == sha, "reviewed preview differs")
        gate_stamps = {f: mark(f) for f in [state / "current.json", root / "current", state / "audit.jsonl",
                      *(state / "retention" / (r["id"] + ".json") for r in scope["lineage"][:-1])]}
        if before_apply is not None:
            before_apply(p, sha)  # Host checks references/holds while the native execute.lock is held.
        queue_idle(state, config)
        require(os.path.samestat(os.fstat(fd), lock.lstat()) and
                all(mark(f) == m for f, m in gate_stamps.items()), "native lock or release identity changed")
        refs = mounts()
        for item in p["candidates"]:
            folder = Path(item["path"])
            require(not any(m == folder or m in folder.parents or folder in m.parents for m in refs),
                    "candidate now referenced")
            require(all(mark(folder / n) == s for n, s in item["stamps"].items()), "inventory changed")
        counts = {"releases": 0, "backups": 0, "downloads": 0}
        in_window(scope)
        for item in p["candidates"]:
            in_window(scope)
            folder = Path(item["path"])
            for name in sorted(item["files"]):
                path = checked(folder / name)
                require(mark(path) == item["stamps"][name], "file replaced after review")
                path.unlink()
            for name in sorted(item["dirs"], key=lambda n: -len(Path(n).parts)):
                directory = checked(folder / name, True)
                require(mark(directory)[:3] == item["stamps"][name][:3], "directory replaced after review")
                directory.rmdir()
            checked(folder, True)
            require(mark(folder)[:3] == item["stamps"][""][:3], "release object replaced after review")
            folder.rmdir()  # Never recursively sweep an unlisted file or directory.
            counts[item["kind"]] += 1
        return {"applied": sha, "native": {"keptReleaseId": p["keptReleaseId"],
                "keptRollbackId": p["keptRollbackId"], "removed": counts}, "rollback": scope["lineage"][1]["version"]}
    finally:
        mine = os.fstat(fd)
        os.close(fd)
        require(os.path.samestat(mine, lock.lstat()), "worker lock replaced")
        lock.unlink()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("mode", choices=("preview", "apply"))
    parser.add_argument("--config", required=True)
    parser.add_argument("--accept-release", required=True)
    parser.add_argument("--confirm", required=True)
    parser.add_argument("--scope", required=True, help="independently frozen release lineage JSON")
    parser.add_argument("--plan-sha256")
    parser.add_argument("--host-review", action="store_true", help="require host interlock on stdin during apply")
    args = parser.parse_args()
    if args.host_review and args.mode != "apply":
        parser.error("--host-review is apply-only")

    def authorize(plan, sha):
        print(json.dumps({"awaitHostReview": sha, "plan": plan}, sort_keys=True), flush=True)
        require(sys.stdin.readline(100) == sha + "\n", "host interlock denied")

    if (args.mode == "apply") != (args.plan_sha256 is not None):
        parser.error("only apply requires --plan-sha256")
    print(json.dumps(cleanup(shared_release.load_config(args.config), args.accept_release, args.confirm,
                             scope=read(Path(args.scope)), expected=args.plan_sha256,
                             before_apply=authorize if args.host_review else None), sort_keys=True))


if __name__ == "__main__":
    main()
