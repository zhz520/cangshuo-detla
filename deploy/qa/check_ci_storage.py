"""Prevent GitHub Actions storage from filling with preview build bundles."""

from pathlib import Path
import sys


root = Path(__file__).resolve().parents[2]
workflow_dir = root / ".github" / "workflows"
violations = []

for workflow in sorted((*workflow_dir.glob("*.yml"), *workflow_dir.glob("*.yaml"))):
    source = workflow.read_text(encoding="utf-8")
    # Only the SHA-bound formal delivery bundle may use one day for the release assets, compressed images and lightweight evidence.
    if (workflow.name == "frozen-release.yml" and all(fragment in source for fragment in (
        "name: frozen-candidate-${{ github.sha }}", "retention-days: 1",
        "path: ${{ runner.temp }}/candidate/", "permissions:\n  contents: read",
    )) and source.count("upload-artifact") == source.count("retention-days: 1") == 3
            and "name: frozen-evidence-${{ github.sha }}" in source
            and "path: ${{ runner.temp }}/evidence/" in source
            and "name: frozen-images-${{ github.sha }}" in source
            and "path: ${{ runner.temp }}/transport/images.tar.gz" in source and "pull_request" not in source):
        continue
    if "upload-artifact" in source or "preview-build-" in source:
        violations.append(workflow.relative_to(root).as_posix())

if violations:
    print("GitHub Actions must not upload preview build bundles. Use deploy/updater/package_release.py "
          "and GitHub Release assets for formal delivery.", file=sys.stderr)
    for workflow in violations:
        print(f"- {workflow}", file=sys.stderr)
    sys.exit(1)

print("CI storage guard passed: no per-push Actions artifact uploads.")
