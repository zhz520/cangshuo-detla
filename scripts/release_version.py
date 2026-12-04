"""Print or align the three public component version files; does not tag or publish."""
import argparse
import json
from pathlib import Path
import re
import subprocess

ROOT = Path(__file__).resolve().parents[1]
CATALOG = "delta-game/delta-admin/src/main/resources/platform/catalog.json"
FRONTS = ("delta-admin-ui", "delta-h5")
STABLE = re.compile(r"(?:0|[1-9][0-9]*)[.](?:0|[1-9][0-9]*)[.](?:0|[1-9][0-9]*)")


def git(*args):
    return subprocess.check_output(("git", *args), cwd=ROOT, text=True).strip()


def read(relative):
    path = ROOT / relative
    return path, json.loads(path.read_text(encoding="utf-8"))


def version_fields():
    catalog, data = read(CATALOG)
    yield catalog, data, (data,)
    for frontend in FRONTS:
        p, package = read(frontend + "/package.json")
        yield p, package, (package,)
        p, lock = read(frontend + "/package-lock.json")
        yield p, lock, (lock, lock["packages"][""])


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--set", metavar="MAJOR.MINOR.PATCH", help="update a clean branch to a strictly higher version")
    args = parser.parse_args()
    fields = list(version_fields())
    versions = {row["version"] for _, _, targets in fields for row in targets}
    if len(versions) != 1 or not STABLE.fullmatch(old := next(iter(versions))):
        parser.error("component versions are not aligned and stable")
    head = git("rev-parse", "HEAD")
    if args.set:
        after = args.set
        if not STABLE.fullmatch(after) or tuple(map(int, after.split("."))) <= tuple(map(int, old.split("."))):
            parser.error("a greater stable version is required")
        if git("status", "--porcelain"):
            parser.error("use a clean branch before setting release versions")
        local = subprocess.run(("git", "show-ref", "--verify", "--quiet", f"refs/tags/v{after}"), cwd=ROOT)
        if local.returncode != 1:
            parser.error("tag already exists locally or tag lookup failed")
        if git("ls-remote", "--tags", "origin", f"refs/tags/v{after}", f"refs/tags/v{after}^{{}}"):
            parser.error("tag already exists on origin")
        planned = []
        for path, value, targets in fields:
            # A package lock may encode non-ASCII literals differently than the last
            # writer. Change only its top-level/root versions, not every dep version.
            original = path.read_text(encoding="utf-8")
            pattern = r'(?m)^((?: {2}| {6})"version": ")' + re.escape(old) + r'(")'
            expected = len(targets)
            updated, count = re.subn(pattern, lambda m: m[1] + after + m[2], original, count=expected)
            if count != expected:
                parser.error(f"unrecognized version-key formatting: {path.name}")
            for target in targets:
                target["version"] = after
            if json.loads(updated) != value:
                parser.error(f"unexpected version-file content change: {path.name}")
            planned.append((path, updated))
        for path, updated in planned:
            path.write_text(updated, encoding="utf-8", newline='\n')
        old = after
    print(json.dumps({"version": old, "commit": head, "short": head[:8], "dirty": bool(git("status", "--porcelain"))}))


if __name__ == "__main__":
    main()
