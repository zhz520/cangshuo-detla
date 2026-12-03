"""Prune only audited release objects, after an explicit on-site acceptance."""

import json
import hashlib
import os
import re
import shutil
import subprocess
from pathlib import Path

import shared_release


RELEASE_ID = re.compile(r"[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}")


def require(ok, message):
    if not ok:
        raise ValueError(message)


def direct_dir(parent, name):
    require(RELEASE_ID.fullmatch(name or ""), "unexpected release identifier")
    target = parent / name
    require(parent.is_dir() and parent.resolve() == parent and target.is_dir()
            and target.resolve() == target and not target.is_symlink(), "unproven release directory")
    return target


def finished(state):
    by_id = {}
    with (state / "audit.jsonl").open(encoding="utf-8") as records:
        for line in records:
            row = json.loads(line)
            if RELEASE_ID.fullmatch(row.get("releaseId", "")):
                by_id[row["releaseId"]] = row
    return by_id


def mounted_sources():
    ids = subprocess.check_output(["docker", "ps", "-aq", "--no-trunc"], text=True).splitlines()
    if not ids:
        raise ValueError("cannot prove running sources")
    raw = subprocess.check_output(["docker", "inspect", "--format", "{{json .Mounts}}", *ids], text=True)
    return {Path(row["Source"]).resolve() for ln in raw.splitlines()
            for row in json.loads(ln) if row.get("Source")}


def release_files(folder):
    files = [folder / "backend/delta-admin.jar", folder / "admin/index.html", folder / "h5/index.html"]
    return all(f.is_file() and f.stat().st_size > 0 and f.resolve() == f for f in files)


def safe_release_inventory(folder):
    allowed = {"backend", "admin", "h5", "backend.zip", "admin.zip", "h5.zip", "manifest.json", "release-manifest.json"}
    return release_files(folder) and all(f.name in allowed and not f.is_symlink() for f in folder.iterdir())


def complete_backup(folder, tenants):
    expected = {"customer-files.tar.gz"} | {"tenant-" + t + ".sql" for t in tenants}
    return {f.name for f in folder.iterdir()} == expected and all(
        f.is_file() and not f.is_symlink() and f.stat().st_size > 0 for f in folder.iterdir())


def backup_fingerprints(folder, tenants):
    """Seal the verified pre-upgrade files, without recording customer contents."""
    require(complete_backup(folder, tenants), "new verified pre-upgrade backup is missing")
    fingerprints = {}
    for file in sorted(folder.iterdir()):
        before = file.stat()
        digest = hashlib.sha256()
        with file.open("rb") as contents:
            for block in iter(lambda: contents.read(1024 * 1024), b""):
                digest.update(block)
        after = file.stat()
        require((before.st_size, before.st_mtime_ns, before.st_ino) ==
                (after.st_size, after.st_mtime_ns, after.st_ino), "backup changed while verifying")
        fingerprints[file.name] = {"size": after.st_size, "sha256": digest.hexdigest()}
    return fingerprints


def safe_backup_inventory(folder):
    """Unknown files (for example an operator hold or audit) block directory removal."""
    files = list(folder.iterdir())
    return bool(files) and all(f.is_file() and not f.is_symlink() and
            (f.name == "customer-files.tar.gz" or re.fullmatch(r"tenant-[a-zA-Z0-9_-]+\.sql", f.name))
            for f in files)


def cleanup(config, release_id, group, sources=None):
    require(group and group == config["service_group_id"] and config.get("allow_execute"),
            "exact enabled service group required")
    require(RELEASE_ID.fullmatch(release_id or ""), "acceptance must name the installed release ID")
    state = Path(config["state_dir"])
    root = Path(config["root"])
    require(state.is_dir() and state.resolve() == state and root.is_dir()
            and root.resolve() == root, "unexpected updater roots")
    lock = state / "execute.lock"
    fd = os.open(lock, os.O_CREAT | os.O_EXCL | os.O_WRONLY | getattr(os, "O_NOFOLLOW", 0), 0o600)
    try:
        os.write(fd, str(os.getpid()).encode())
        require(not any(os.path.lexists(state / n) for n in ("journal.json", "maintenance", "maintenance.flag")),
                "shared release still under recovery")
        inbox = Path(config.get("inbox_dir") or state / "inbox")
        require(all(not any(d.iterdir()) for d in (inbox, state / "processing") if d.exists()),
                "shared release queue is not idle")
        current = shared_release.load_json(state / "current.json")
        shared_release.current_state(state)  # Validate the version and component metadata too.
        require(current.get("releaseId") == release_id, "acceptance does not match current release")
        receipt = shared_release.load_json(state / "retention" / (release_id + ".json"))
        prior = receipt.get("previousRelease")
        live = direct_dir(root / "releases", release_id)
        rollback = direct_dir(root / "releases", prior)
        require(receipt.get("current") == release_id and prior != release_id and
                Path(receipt["previousPath"]).resolve() == rollback and
                (root / "current").is_symlink() and (root / "current").resolve() == live,
                "live and rollback release pointers differ")
        audit = finished(state)
        successes = {key: value for key, value in audit.items()
                     if value.get("serviceGroupId") == group and value.get("result") == "SUCCEEDED"}
        require(release_id in successes and prior in successes and release_files(live) and release_files(rollback),
                "missing audited rollback artifact")
        tenants = successes[release_id].get("tenants")
        require(isinstance(tenants, list) and tenants and all(
            isinstance(t, str) and re.fullmatch(r"[a-zA-Z0-9_-]+", t) for t in tenants), "invalid backup tenant set")
        require(backup_fingerprints(direct_dir(state / "backups", release_id), tenants) == receipt.get("backup"),
                "pre-upgrade backup no longer matches the sealed receipt")
        keep = {release_id, prior}
        mounts = (sources or mounted_sources)()
        candidates = []
        for key, old in successes.items():
            if key in keep or old.get("at", "") >= successes[prior].get("at", ""):
                continue
            for parent, kind in ((root / "releases", "releases"), (state / "backups", "backups")):
                target = parent / key
                if not os.path.lexists(target):
                    continue
                target = direct_dir(parent, key)
                require(not any(m == target or target in m.parents for m in mounts),
                        "older object still referenced by a container")
                require(safe_backup_inventory(target) if kind == "backups" else safe_release_inventory(target),
                        "older release object has an unexpected inventory")
                candidates.append((target, kind))
        # A worker stores the ZIP and the extracted tree together. Once accepted,
        # keep the two extracted trees for live/rollback, not duplicate download ZIPs.
        temporary_downloads = []
        for folder in (live, rollback):
            for comp in shared_release.COMPONENTS:
                archive = folder / (comp + ".zip")
                if not os.path.lexists(archive):
                    continue
                require(archive.is_file() and not archive.is_symlink() and archive not in mounts,
                        "download archive still in use or not a regular file")
                temporary_downloads.append(archive)
        old_prior_backup = state / "backups" / prior
        if os.path.lexists(old_prior_backup):
            target = direct_dir(state / "backups", prior)
            require(not any(m == target or target in m.parents for m in mounts), "backup still mounted")
            require(safe_backup_inventory(target), "older backup has an unexpected inventory")
            candidates.append((target, "backups"))
        counts = {"releases": 0, "backups": 0, "downloads": 0}
        for target, kind in candidates:
            shutil.rmtree(target)
            counts[kind] += 1
        for archive in temporary_downloads:
            archive.unlink()
            counts["downloads"] += 1
        return {"removed": counts, "keptReleaseId": release_id, "keptRollbackId": prior}
    finally:
        os.close(fd)
        lock.unlink()
