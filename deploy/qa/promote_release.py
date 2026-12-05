"""Promote a cloud candidate, never build or sign a worker plan here.

The release operator creates an annotated tag with the receipt only after confirming
the pilot. An ordinary/lightweight tag is deliberately insufficient. Never replace
a tag, draft or asset on retries; unknown writes require reconciliation.
"""
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
from tempfile import TemporaryDirectory
import zipfile

REPO = "zhz520/cangshuo-detla"
NAMES = {"cangshuo-" + k + ".zip" for k in ("backend", "admin", "h5")}
MANIFEST = "release-manifest.json"


def need(value, reason):
    if not value:
        raise ValueError(reason)


def capture(*cmd):
    return subprocess.check_output(cmd, text=True, encoding="utf8").strip()


def api(path):
    return json.loads(capture("gh", "api", "repos/" + REPO + "/" + path))


def sha(path):
    with path.open("rb") as f:
        return hashlib.file_digest(f, "sha256").hexdigest()


def verify_run(run_id, head, workflow, branch):
    need(type(run_id) is int and run_id > 0, "invalid run ID")
    r = api("actions/runs/" + str(run_id))
    need((r["repository"]["full_name"], r["head_branch"], r["head_sha"], r["path"],
          r["event"], r["conclusion"]) == (REPO, branch, head, ".github/workflows/" + workflow,
          "push", "success"), "run does not match the accepted commit")
    return r


def payload(directory, archive, expected, head, version):
    need(sha(archive) == expected["artifact"], "cloud archive digest mismatch")
    with zipfile.ZipFile(archive) as z:
        names = z.namelist()
        need(len(set(names)) == len(names) and NAMES | {MANIFEST} <= set(names), "incomplete candidate")
        for n in sorted(NAMES | {MANIFEST}):
            info = z.getinfo(n)
            need(0 < info.file_size < (512 << 20), "unexpected release member size")
            with z.open(info) as src, (directory / n).open("xb") as dst:
                shutil.copyfileobj(src, dst)
    mf = directory / MANIFEST
    need(sha(mf) == expected["manifest"], "pilot/candidate manifest mismatch")
    m = json.loads(mf.read_bytes())
    need(m["commit"] == head and m["version"] == version and m["dirty"] is False, "release identity mismatch")
    rows = m["assets"]
    need(len(rows) == 3 and {r["name"] for r in rows} == NAMES, "unexpected component set")
    items = {MANIFEST: (mf.stat().st_size, "sha256:" + sha(mf))}
    for r in rows:
        n = r["name"]
        f = directory / n
        need(n == "cangshuo-" + r["component"] + ".zip" and f.stat().st_size == r["size"]
             and sha(f) == r["sha256"], "component identity mismatch")
        items[n] = (r["size"], "sha256:" + r["sha256"])
    return items


def main():
    tag = os.environ["GITHUB_REF_NAME"]
    need(os.environ["GITHUB_REPOSITORY"] == REPO and re.fullmatch(r"v\d+\.\d+\.\d+", tag), "unexpected release ref")
    obj = api("git/ref/tags/" + tag)["object"]
    need(obj["type"] == "tag", "accepted pilot annotation required")
    a = api("git/tags/" + obj["sha"])
    head = capture("git", "rev-parse", "HEAD")
    need(os.environ["GITHUB_SHA"] in (obj["sha"], head) and
         (a["tag"], a["object"]["type"], a["object"]["sha"]) == (tag, "commit", head), "tag must bind checked-out commit")
    proof = json.loads(a["message"])
    need(proof["format"] == "delta-pilot-accepted-v1" and proof["commit"] == head and
         proof["version"] == tag[1:] and all(re.fullmatch("[0-9a-f]{64}", proof[k]) for k in
         ("pins", "manifest", "artifact", "pilotReceipt")), "invalid accepted pilot record")
    import time
    need(time.time() < proof["end"], "maintenance window expired")
    branch = proof["branch"]
    need(isinstance(branch, str) and branch.startswith("codex/"), "unexpected release branch")
    ci = verify_run(proof["ci"], head, "ci.yml", branch)
    jobs = api("actions/runs/{id}/attempts/{run_attempt}/jobs".format(**ci))["jobs"]
    need(len(jobs) == 2 and {j["name"]: j["conclusion"] for j in jobs} ==
         {"validate": "success", "vue-h5-preview": "success"}, "CI gates not green")
    freeze = verify_run(proof["freeze"], head, "frozen-release.yml", branch)
    rows = api("actions/runs/" + str(freeze["id"]) + "/artifacts")["artifacts"]
    bundle, = [r for r in rows if r["name"] == "frozen-candidate-" + head and not r["expired"]]
    need(bundle["digest"] == "sha256:" + proof["artifact"] and bundle["workflow_run"]["head_sha"] == head,
         "accepted artifact no longer available")
    with TemporaryDirectory(dir=os.environ["RUNNER_TEMP"]) as work:
        d = Path(work)
        arc = d / "source.zip"
        with arc.open("xb") as out:
            subprocess.run(["gh", "api", f"repos/{REPO}/actions/artifacts/{bundle['id']}/zip"], stdout=out, check=True)
        expected = payload(d, arc, proof, head, tag[1:])
        need(time.time() < proof["end"], "maintenance window expired")
        # gh refuses duplicate drafts/releases; never use --clobber.
        subprocess.run(["gh", "release", "create", tag, "--repo", REPO, "--verify-tag", "--draft",
                        "--title", "Delta " + tag[1:], "--notes", "已验证的三端正式制品。", "--latest=false",
                        *(str(d/n) for n in sorted(expected))], check=True)
        r, = [r for r in api("releases?per_page=25") if r["tag_name"] == tag]
        release_id = r["id"]
        need(r["draft"] and not r["prerelease"] and r["tag_name"] == tag and len(r["assets"]) == 4 and
             {v["name"]: (v["size"], v["digest"]) for v in r["assets"] if v["state"] == "uploaded"} == expected,
             "draft assets differ; not published")
        need(time.time() < proof["end"], "maintenance window expired")
        subprocess.run(["gh", "release", "edit", tag, "--repo", REPO, "--draft=false", "--latest=false"], check=True)
        result = api("releases/tags/" + tag)
        need(not result["draft"] and not result["prerelease"] and result["id"] == release_id, "formal release not confirmed")


if __name__ == "__main__":
    main()
