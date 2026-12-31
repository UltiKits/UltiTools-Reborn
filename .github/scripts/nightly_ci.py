"""Report nightly failures once per run attempt. Never include logs or alert details."""
import json
import os
import subprocess
import sys

MARKER = "<!-- ultitools-nightly-ci -->"
READ_ERRORS = (KeyError, TypeError, ValueError, OSError, subprocess.SubprocessError)


def api(path, **fields):
    command = ["gh", "api", "repos/" + os.environ["GITHUB_REPOSITORY"] + "/" + path]
    if fields:
        subprocess.run(command + ["--method", "POST", "--input", "-", "--silent"], input=json.dumps(fields).encode(),
                       check=True, timeout=30)
        return
    pages = json.loads(subprocess.check_output(command + ["--paginate", "--slurp"], timeout=60))
    if not pages or not isinstance(pages, list):
        raise ValueError("Missing API page")
    rows = []
    for page in pages:
        items = page["jobs"] if path.startswith("actions/") else page
        if not isinstance(items, list):
            raise ValueError("Invalid API page")
        rows.extend(items)
    return rows


def bot(item):
    return item["user"]["login"] == "github-actions[bot]"


def publish(request, link, lines):
    body = "\n".join([MARKER, link, os.environ["GITHUB_SHA"], "", *lines])
    issues = request("issues?state=open&creator=github-actions%5Bbot%5D&per_page=100")
    for issue in issues:
        if "pull_request" in issue or not bot(issue) or MARKER not in (issue["body"] or ""):
            continue
        comments = f"issues/{issue['number']}/comments"
        if link in issue["body"].splitlines() or any(
                bot(c) and link in (c["body"] or "").splitlines() for c in request(comments + "?per_page=100")):
            return
        request(comments, body=body)
        return
    request("issues", title="Nightly CI needs attention", body=body)


def report(result, request=api):
    run = os.environ["GITHUB_RUN_ID"]
    link = f"https://github.com/{os.environ['GITHUB_REPOSITORY']}/actions/runs/{run}/attempts/{os.environ['GITHUB_RUN_ATTEMPT']}"
    try:
        alerts = request("code-scanning/alerts?state=open&ref=refs%2Fheads%2Fmain&per_page=100")
        lines = [f"- Alert {int(a['number'])} — `{a['rule']['id']}`" for a in alerts]
    except READ_ERRORS:
        lines = ["- Code scanning"]
    if result != "success":
        try:
            jobs = request(f"actions/runs/{run}/jobs?filter=latest&per_page=100")
            failures = [f"- `{job['name']}`" for job in jobs
                        if job["conclusion"] not in ("success", "skipped", None)]
        except READ_ERRORS:
            failures = []
        lines.extend(failures or ["- Full CI"])
    if lines:
        publish(request, link, lines)
        return False
    return True


if __name__ == "__main__":
    sys.exit(0 if report(os.environ["SUITE_RESULT"]) else 1)
