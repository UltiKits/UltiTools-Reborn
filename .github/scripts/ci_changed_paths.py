#!/usr/bin/env python3
"""Classify the complete PR or pushed range; fail closed on unreadable Git evidence."""

import json
import os
import re
import subprocess
import sys
from pathlib import Path


def git(*args):
    return subprocess.check_output(["git", *args], input=b"")


def commit(value):
    if not isinstance(value, str) or not re.fullmatch(r"[0-9a-f]{40}", value):
        raise ValueError("event endpoint must be a full commit SHA")
    git("cat-file", "-e", value + "^{commit}")
    return value


def compatibility_page(path):
    """Match notes for one version or topic, not the generated registry or the archive."""
    return (path.startswith(b"compatibility/") and path.count(b"/") == 1 and path.endswith(b".md")
            and path != b"compatibility/DEPRECATIONS.md")


def plain_documentation(path):
    if compatibility_page(path):
        return True
    # Configuration, compatibility records and test fixtures remain build inputs even when Markdown.
    if path.startswith((b".github/", b"compatibility/", b"src/")):
        return False
    # SelfInvocationDocumentationTest reads PROJECT.md; verify generates DEPRECATIONS.md.
    # The other Markdown readers consume src/test resource manifests or compatibility/DEPRECATIONS.md.
    if path == b"PROJECT.md" or path.rsplit(b"/", 1)[-1] == b"DEPRECATIONS.md":
        return False
    if path.endswith(b".md"):
        return True
    # A path in the Git diff is tracked; only documentation images may use this non-Markdown fast path.
    return path.startswith(b"docs/") and path.rsplit(b".", 1)[-1].lower() in {
        b"png", b"jpg", b"jpeg", b"gif", b"svg", b"webp", b"ico", b"bmp", b"avif", b"tif", b"tiff"}


def classify(event_name, event, head):
    if event_name == "workflow_dispatch":
        # The workflow's job-level main-only guard still applies to manual publication.
        return {"product": True, "build": True, "tooling": True}
    if event_name == "pull_request":
        base = commit(event["pull_request"]["base"]["sha"])
        head = commit(event["pull_request"]["head"]["sha"])
        base = git("merge-base", base, head).decode("ascii").strip()
    elif event_name == "merge_group":
        base = commit(event["merge_group"]["base_sha"])
        head = commit(event["merge_group"]["head_sha"])
    elif event_name == "push":
        head = commit(head)
        base = event["before"]
        if base == "0" * 40:
            base = git("hash-object", "-t", "tree", "--stdin").decode("ascii").strip()
        else:
            base = commit(base)
    else:
        raise ValueError("unsupported event: " + event_name)
    # No rename detection: moving product code out of scope is still a product deletion.
    paths = [p for p in git("diff", "--no-renames", "--name-only", "-z", base, head).split(b"\0") if p]
    # The migration data, unlike the other compatibility records, is shipped in the JAR.
    product = any(p in (b"pom.xml", b"testkit/pom.xml", b"compatibility/migrations.json")
                  or p.startswith((b"src/main/", b"testkit/src/main/")) for p in paths)
    return {"product": product,
            "build": product or any(not plain_documentation(p) for p in paths),
            # test_readme_examples.py compares both READMEs with the demo module.
            "tooling": any(p in (b"COMPATIBILITY.md", b"compatibility/section-order.json", b"README.md", b"README.zh-CN.md")
                           or compatibility_page(p)
                           or p.rsplit(b"/", 1)[-1] == b"pom.xml"
                           or p.startswith((b".github/scripts/", b".github/workflows/", b"examples/demo-module/"))
                           for p in paths)}


def main():
    event = json.loads(Path(os.environ["GITHUB_EVENT_PATH"]).read_text(encoding="utf-8"))
    if os.environ.get("FULL_CI") == "true":
        # Only verification steps set this flag. Snapshot publication still uses the actual range.
        result = {"product": True, "build": True, "tooling": True}
    else:
        result = classify(os.environ["GITHUB_EVENT_NAME"], event, os.environ["GITHUB_SHA"])
    with open(os.environ["GITHUB_OUTPUT"], "a", encoding="ascii") as output:
        for key, value in result.items():
            print("%s=%s" % (key, str(value).lower()), file=output)
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (KeyError, ValueError, OSError, subprocess.CalledProcessError) as error:
        print("::error::cannot classify changed paths: %s" % error, file=sys.stderr)
        sys.exit(1)
