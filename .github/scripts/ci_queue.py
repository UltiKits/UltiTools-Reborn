"""Reuse only complete, successful queue evidence for this exact main commit."""
import json
import os
import subprocess
import time

REQUIRED = ("🧪 Test & Coverage", "Release tooling regression suites", "Real MySQL comparison contracts",
            "Test kit build", "Standalone demo module", "Demo module on real Paper")


def api(path):
    return json.loads(subprocess.check_output(["gh", "api", path], timeout=8))


def complete(response, key):
    rows = response[key]
    if not isinstance(rows, list) or type(response["total_count"]) is not int or response["total_count"] != len(rows):
        raise ValueError("Incomplete API result")
    return rows


def reuse(repo, sha, get=api, retries=3):
    base = f"repos/{repo}/actions"
    path = f"{base}/workflows/maven-ci.yml/runs?event=merge_group&head_sha={sha}&per_page=100"
    try:
        # At most four run lookups, three sleeps and one jobs lookup (55 seconds).
        for attempt in range(retries + 1):
            runs = complete(get(path), "workflow_runs")
            if any(r["event"] != "merge_group" or r["head_sha"] != sha
                   or r["repository"]["full_name"] != repo or r["head_repository"]["full_name"] != repo
                   or r["path"] != ".github/workflows/maven-ci.yml" or type(r["run_number"]) is not int
                   for r in runs):
                return False
            if runs:
                run = max(runs, key=lambda r: r["run_number"])
                if run["status"] == "completed":
                    break
            if attempt < retries:
                time.sleep(5)
        else:
            return False

        if (run["conclusion"] != "success" or type(run["id"]) is not int or run["id"] <= 0
                or type(run["run_attempt"]) is not int or run["run_attempt"] <= 0):
            return False
        jobs = complete(get(f"{base}/runs/{run['id']}/jobs?filter=latest&per_page=100"), "jobs")
        for name in REQUIRED:
            job, = [job for job in jobs if job["name"] == name]
            if (job["run_id"] != run["id"] or job["head_sha"] != sha or job["run_attempt"] != run["run_attempt"]
                    or job["status"] != "completed" or job["conclusion"] != "success"):
                return False
        print(f"Verified all six checks in queue run {run['id']} for {sha}")
        return True
    except (KeyError, TypeError, ValueError, OSError, subprocess.SubprocessError):
        print("::warning::Could not verify queue evidence. Running full CI.")
        return False


if __name__ == "__main__":
    skip = reuse(os.environ["GITHUB_REPOSITORY"], os.environ["GITHUB_SHA"])
    with open(os.environ["GITHUB_OUTPUT"], "a", encoding="ascii") as output:
        print("skip=" + str(skip).lower(), file=output)
