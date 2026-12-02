#!/usr/bin/env python3
"""Check Central coordinates and finish user-managed uploads from publish-packages.yml."""

import argparse
import base64
import http.client
import json
import os
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path


BASE = "https://central.sonatype.com/api/v1/publisher/"
STATES = {"PENDING", "VALIDATING", "VALIDATED", "PUBLISHING", "PUBLISHED", "FAILED"}
DEPLOYMENT_ID = r"([0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12})"
# The pinned publisher (0.9.0) logs this after every successful upload, whatever autoPublish and waitUntil
# are, and it is the only line that says how the deployment will be published.
UPLOADED = re.compile(r"^\[INFO\] Uploaded bundle successfully, deployment name: .*, deploymentId: "
                      + DEPLOYMENT_ID + r"\. Deployment will (require manual publishing|publish automatically)\s*$",
                      re.MULTILINE)
MANUAL = "require manual publishing"
# Its waitUntil=uploaded acknowledgement names the same deployment. Do not act on an ambiguous ID.
UPLOAD_ACK = re.compile(r"^\[INFO\] Deployment " + DEPLOYMENT_ID + r" has been uploaded\. To finish publishing visit "
                        r"https://central\.sonatype\.com/publishing/deployments\s*$", re.MULTILINE)
ANSI_COLOR = re.compile(r"\x1b\[[0-9;]*m")


class PortalError(Exception):
    pass


class Portal:
    def __init__(self):
        username = os.environ.get("SONATYPE_USERNAME")
        password = os.environ.get("SONATYPE_PASSWORD")
        if not username or not password:
            raise PortalError("Central Portal credentials are missing")
        self.authorization = "Bearer " + base64.b64encode(f"{username}:{password}".encode()).decode("ascii")

    def request(self, method, endpoint, expected_status, **query):
        url = BASE + endpoint + ("?" + urllib.parse.urlencode(query) if query else "")
        request = urllib.request.Request(url, method=method, headers={"Accept": "application/json"})
        request.add_unredirected_header("Authorization", self.authorization)
        try:
            # The URL has a fixed HTTPS base; credentials never follow a redirect.
            with urllib.request.urlopen(request, timeout=60) as response:  # nosemgrep
                if response.geturl() != url:
                    raise PortalError(f"{method} {endpoint} redirected")
                if response.status != expected_status:
                    raise PortalError(f"{method} {endpoint} returned HTTP {response.status}")
                if expected_status == 204:
                    return None
                limit = 256 << 10
                body = response.read(limit + 1)
                if len(body) > limit:
                    raise PortalError(f"{method} {endpoint} response is too large")
                return json.loads(body)
        except urllib.error.HTTPError as exc:
            # Do not log response bodies, request headers or credentials.
            raise PortalError(f"{method} {endpoint} returned HTTP {exc.code}") from None
        except (http.client.HTTPException, OSError, ValueError) as exc:
            raise PortalError(f"{method} {endpoint} failed ({type(exc).__name__})") from None

    def published(self, namespace, name, version):
        result = self.request("GET", "published", 200, namespace=namespace, name=name, version=version)
        if not isinstance(result, dict) or not isinstance(result.get("published"), bool):
            raise PortalError(f"invalid published response for {namespace}:{name}:{version}")
        return result["published"]

    def status(self, deployment_id):
        result = self.request("POST", "status", 200, id=deployment_id)
        state = result.get("deploymentState") if isinstance(result, dict) else None
        if not isinstance(state, str) or state not in STATES or result.get("deploymentId") != deployment_id:
            raise PortalError(f"invalid status response for deployment {deployment_id}")
        return state


def error(message):
    print(f"::error::{message}", file=sys.stderr)


def wait_for(portal, deployments, target, wait_seconds):
    """Wait round-robin so all known deployments can be accounted for, even if one fails."""
    in_progress = {"VALIDATED": {"PENDING", "VALIDATING"}, "PUBLISHED": {"VALIDATED", "PUBLISHING"}}[target]
    active = dict(deployments)
    observed = {}
    deadline = time.monotonic() + wait_seconds
    while active:
        for artifact, deployment_id in list(active.items()):
            try:
                state = portal.status(deployment_id)
            except PortalError as exc:
                error(f"{artifact} ({deployment_id}): {exc}; waiting for {target}")
                del active[artifact]
                continue
            observed[artifact] = state
            if state not in in_progress:
                del active[artifact]
                if state != target:
                    error(f"{artifact} ({deployment_id}) reached {state}, expected {target}")
                else:
                    print(f"::notice::{artifact} ({deployment_id}) is {state}")
        if active:
            remaining = deadline - time.monotonic()
            if remaining <= 0:
                for artifact, deployment_id in active.items():
                    error(f"{artifact} ({deployment_id}) timed out waiting for {target}; last state {observed[artifact]}")
                break
            time.sleep(min(10, remaining))
    return observed


def finish(portal, args):
    deployments = {}
    upload_failed = args.upload_failed
    for artifact in args.artifact:
        try:
            log = ANSI_COLOR.sub("", (args.logs / f"central-{artifact}.log").read_text(encoding="utf-8",
                                                                                      errors="replace"))
        except OSError:
            log = ""
        uploads = UPLOADED.findall(log)
        ids = sorted({deployment_id for deployment_id, _ in uploads} | set(UPLOAD_ACK.findall(log)))
        if len(ids) != 1 or ids[0] in deployments.values():
            found = f" (found {', '.join(ids)})" if ids else ""
            error(f"{artifact}: expected one unique Central deployment ID{found}; inspect the upload log and Portal")
            upload_failed = True
            continue
        deployments[artifact] = ids[0]
        # Only user-managed deployments may wait for the others; anything else is dropped with them.
        if not uploads:
            error(f"{artifact} ({ids[0]}): the upload log does not say how the deployment will be published")
            upload_failed = True
        elif any(mode != MANUAL for _, mode in uploads):
            error(f"{artifact} ({ids[0]}) was uploaded for automatic publishing; every release deployment must "
                  "require manual publishing")
            upload_failed = True

    validated = wait_for(portal, deployments, "VALIDATED", args.wait_seconds)
    if upload_failed or any(validated.get(artifact) != "VALIDATED" for artifact in deployments):
        error("Central upload or validation failed; no publish requests were sent. Dropping known deployments.")
        for artifact, deployment_id in deployments.items():
            # Never try to drop a deployment we have observed publishing or already published.
            if validated.get(artifact) in ("PUBLISHING", "PUBLISHED"):
                error(f"{artifact} ({deployment_id}) is {validated[artifact]} and cannot be dropped; "
                      "inspect it in the Portal")
                continue
            try:
                portal.request("DELETE", f"deployment/{deployment_id}", 204)
            except PortalError as exc:
                error(f"{artifact} ({deployment_id}): drop not confirmed ({exc}); inspect it in the Portal")
        return 1

    accepted = {}
    for artifact, deployment_id in deployments.items():
        try:
            portal.request("POST", f"deployment/{deployment_id}", 204)
        except PortalError as exc:
            # Do not drop or retry an irreversible request whose outcome may be unknown.
            error(f"{artifact} ({deployment_id}): publish not confirmed ({exc}); inspect it in the Portal")
        else:
            accepted[artifact] = deployment_id
    published = wait_for(portal, accepted, "PUBLISHED", args.wait_seconds)
    return 0 if all(published.get(artifact) == "PUBLISHED" for artifact in deployments) else 1


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    check = commands.add_parser("published")
    check.add_argument("namespace")
    check.add_argument("name")
    check.add_argument("version")
    complete = commands.add_parser("finish")
    complete.add_argument("--logs", type=Path, required=True)
    complete.add_argument("--wait-seconds", type=int, required=True)
    complete.add_argument("--upload-failed", action="store_true")
    complete.add_argument("artifact", nargs="+")
    args = parser.parse_args()
    try:
        portal = Portal()
        if args.command == "published":
            print("true" if portal.published(args.namespace, args.name, args.version) else "false")
            return 0
        if args.wait_seconds <= 0 or len(set(args.artifact)) != len(args.artifact) or any(
                not re.fullmatch(r"[A-Za-z0-9_.-]+", artifact) for artifact in args.artifact):
            parser.error("finish needs a positive timeout and unique artifact names")
        return finish(portal, args)
    except PortalError as exc:
        error(str(exc))
        return 1


if __name__ == "__main__":
    sys.exit(main())
