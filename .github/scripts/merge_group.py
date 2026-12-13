"""Apply the shared PR policies to the queue prefix ending at the ref's PR."""

import json
import os
import re
import subprocess
import sys
from pathlib import Path


def queue_entries(number):
    query = """
    query($owner: String!, $repo: String!, $number: Int!, $endCursor: String) {
      repository(owner: $owner, name: $repo) {
        pullRequest(number: $number) {
          mergeQueueEntry {
            mergeQueue {
              entries(first: 100, after: $endCursor) {
                nodes {
                  position
                  baseCommit { oid }
                  headCommit { oid }
                  pullRequest { number headRefOid baseRef { target { oid } } }
                }
                pageInfo { hasNextPage endCursor }
              }
            }
          }
        }
      }
    }"""
    nodes = subprocess.check_output([  # nosemgrep
        "gh", "api", "graphql", "--paginate", "-f", "query=" + query,
        "-F", "owner={owner}", "-F", "repo={repo}", "-F", f"number={number}",
        "--jq", ".data.repository.pullRequest.mergeQueueEntry.mergeQueue.entries.nodes[]",
    ])
    return [json.loads(line) for line in nodes.splitlines()]


def group_members(group):
    ref = group["head_ref"]
    match = re.fullmatch(r"(?:refs/heads/)?gh-readonly-queue/main/pr-([1-9][0-9]*)-[0-9a-f]{40}", ref)
    if not match:
        raise ValueError("Unreadable merge group ref")
    last = int(match[1])
    entries = sorted(queue_entries(last), key=lambda entry: entry["position"])
    members = []
    for entry in entries:
        pull = entry["pullRequest"]
        number = pull["number"]
        # Each queue entry builds on main or the preceding entry's temporary commit.
        base = members[-1][2] if members else pull["baseRef"]["target"]["oid"]
        if entry["baseCommit"]["oid"] != base:
            raise ValueError(f"Queue base changed for PR #{number}")
        head = entry["headCommit"]["oid"]
        members.append((number, pull["headRefOid"], head))
        if number == last:
            if head != group["head_sha"]:
                raise ValueError("Merge group was rebuilt")
            return members
    raise ValueError(f"PR #{last} is missing from the queue")


def main(mode):
    from policy.scripts import owner_approval, pr_spec

    api = owner_approval.GitHub(os.environ["GITHUB_REPOSITORY"], os.environ["GH_TOKEN"])
    event = json.loads(Path(os.environ["GITHUB_EVENT_PATH"]).read_text())

    def issue(number):
        try:
            return api.request(f"issues/{number}")
        except (OSError, ValueError):
            return None

    def decide(number, sha):
        pull = api.request(f"pulls/{number}")
        if pull["head"]["sha"] != sha:
            raise ValueError(f"PR #{number} changed during validation")
        if mode == "spec":
            result = pr_spec.check(pull.get("body"), pull["user"]["login"], issue)
            print(f"#{number} spec errors: {result.errors}")
            return not result.errors
        reviews, events = [], []
        if not owner_approval.is_owner(pull["user"]):
            reviews = list(api.pages(f"pulls/{number}/reviews"))
            events = list(api.pages(f"issues/{number}/timeline"))
        state, description = owner_approval.decide(pull, reviews, events)
        print(description)
        return state == "success"

    members = group_members(event["merge_group"])
    results = [decide(number, sha) for number, sha, _ in members]
    if not all(results):
        return 1
    if group_members(event["merge_group"]) != members:
        raise ValueError("Merge group changed during validation")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1]))
