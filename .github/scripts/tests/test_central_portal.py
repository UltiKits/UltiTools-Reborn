"""Unit tests for central_portal.py finish: every uploaded deployment is found in the upload log, whichever
publishing type it was uploaded with, and is then either published or dropped (#1165).

The log lines are the ones central-publishing-maven-plugin 0.9.0 writes: ArtifactUploaderImpl logs
"Uploaded bundle successfully, ..." after every successful upload, and DeploymentPublishedWatcherImpl adds
"Deployment <id> has been uploaded. ..." only when waitUntil=uploaded. Standard library only; no network.
"""

import argparse
import contextlib
import importlib.util
import io
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path(__file__).resolve().parent.parent / "central_portal.py"

FRAMEWORK_ID = "0f8e2d1c-3b4a-4c5d-8e6f-7a8b9c0d1e2f"
KIT_ID = "1a2b3c4d-5e6f-4a7b-8c9d-0e1f2a3b4c5d"


def uploader_line(deployment_id, automatic):
    mode = "publish automatically" if automatic else "require manual publishing"
    return ("[INFO] Uploaded bundle successfully, deployment name: Deployment, deploymentId: %s. "
            "Deployment will %s" % (deployment_id, mode))


def ack_line(deployment_id):
    return ("[INFO] Deployment %s has been uploaded. To finish publishing visit "
            "https://central.sonatype.com/publishing/deployments" % deployment_id)


def manual_log(deployment_id):
    return "\n".join(["[INFO] Going to upload /tmp/central-bundle.zip", uploader_line(deployment_id, False),
                      ack_line(deployment_id), "[INFO] BUILD SUCCESS"]) + "\n"


def automatic_log(deployment_id):
    # The 7.1.0 framework upload: autoPublish=true and waitUntil=published came from the root POM.
    return "\n".join(["[INFO] Going to upload /tmp/central-bundle.zip", uploader_line(deployment_id, True),
                      "[INFO] Waiting until Deployment %s is published" % deployment_id,
                      "[ERROR] Polling for %s timed out before the deployment completed" % deployment_id,
                      "[INFO] BUILD FAILURE"]) + "\n"


class FakePortal(object):
    """Deployment states advance one step per status poll, like the Portal."""

    NEXT = {"PENDING": "VALIDATING", "VALIDATING": "VALIDATED", "PUBLISHING": "PUBLISHED"}

    def __init__(self, states, automatic=()):
        self.states = dict(states)
        self.automatic = set(automatic)
        self.calls = []

    def status(self, deployment_id):
        state = self.states[deployment_id]
        self.calls.append(("status", deployment_id, state))
        following = self.NEXT.get(state, state)
        if state == "VALIDATED" and deployment_id in self.automatic:
            following = "PUBLISHING"
        self.states[deployment_id] = following
        return state

    def request(self, method, endpoint, expected_status, **query):
        deployment_id = endpoint.split("/", 1)[1]
        self.calls.append((method, deployment_id))
        state = self.states[deployment_id]
        if method == "DELETE":
            if state not in ("VALIDATED", "FAILED"):
                raise self.error("DELETE %s returned HTTP 400" % endpoint)
            del self.states[deployment_id]
        else:
            if state != "VALIDATED":
                raise self.error("POST %s returned HTTP 400" % endpoint)
            self.states[deployment_id] = "PUBLISHING"
        return None

    def sent(self, method):
        return [call[1] for call in self.calls if call[0] == method]


class FinishTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        spec = importlib.util.spec_from_file_location("central_portal_under_test", SCRIPT)
        cls.portal_module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(cls.portal_module)
        FakePortal.error = cls.portal_module.PortalError

    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory(prefix="central-portal-")
        self.logs = Path(self.temporary.name)
        self.portal_module.time.sleep = lambda seconds: None

    def tearDown(self):
        self.temporary.cleanup()

    def finish(self, portal, logs, upload_failed=False):
        for artifact, text in logs.items():
            (self.logs / ("central-%s.log" % artifact)).write_text(text, encoding="utf-8")
        args = argparse.Namespace(logs=self.logs, wait_seconds=60, upload_failed=upload_failed, artifact=list(logs))
        stderr = io.StringIO()
        with contextlib.redirect_stderr(stderr), contextlib.redirect_stdout(io.StringIO()):
            code = self.portal_module.finish(portal, args)
        return code, stderr.getvalue()

    def test_user_managed_uploads_are_validated_then_published(self):
        portal = FakePortal({FRAMEWORK_ID: "PENDING", KIT_ID: "PENDING"})
        code, stderr = self.finish(portal, {"UltiTools-API": manual_log(FRAMEWORK_ID),
                                            "ultitools-testkit": manual_log(KIT_ID)})
        self.assertEqual(code, 0, stderr)
        self.assertEqual(portal.sent("POST"), [FRAMEWORK_ID, KIT_ID])
        self.assertEqual(portal.sent("DELETE"), [])

    def test_uploader_line_alone_identifies_a_user_managed_deployment(self):
        # waitUntil=validated prints no "has been uploaded" line; the uploader's line is always there.
        log = "\n".join([uploader_line(FRAMEWORK_ID, False), "[INFO] BUILD SUCCESS"]) + "\n"
        portal = FakePortal({FRAMEWORK_ID: "PENDING"})
        code, stderr = self.finish(portal, {"UltiTools-API": log})
        self.assertEqual(code, 0, stderr)
        self.assertEqual(portal.sent("POST"), [FRAMEWORK_ID])

    def test_automatic_upload_is_found_and_every_deployment_is_dropped_unpublished(self):
        # The 7.1.0 incident: the framework went up for automatic publishing, the kit for manual publishing.
        portal = FakePortal({FRAMEWORK_ID: "PENDING", KIT_ID: "PENDING"})
        code, stderr = self.finish(portal, {"UltiTools-API": automatic_log(FRAMEWORK_ID),
                                            "ultitools-testkit": manual_log(KIT_ID)}, upload_failed=True)
        self.assertEqual(code, 1)
        self.assertIn(FRAMEWORK_ID, stderr)
        self.assertIn("automatic", stderr)
        self.assertEqual(portal.sent("POST"), [])
        self.assertEqual(sorted(portal.sent("DELETE")), sorted([FRAMEWORK_ID, KIT_ID]))
        self.assertEqual(portal.states, {})

    def test_automatic_upload_is_refused_even_when_maven_succeeded(self):
        log = "\n".join([uploader_line(FRAMEWORK_ID, True), ack_line(FRAMEWORK_ID), "[INFO] BUILD SUCCESS"]) + "\n"
        portal = FakePortal({FRAMEWORK_ID: "PENDING", KIT_ID: "PENDING"})
        code, stderr = self.finish(portal, {"UltiTools-API": log, "ultitools-testkit": manual_log(KIT_ID)})
        self.assertEqual(code, 1)
        self.assertIn("automatic", stderr)
        self.assertEqual(portal.sent("POST"), [])
        self.assertEqual(sorted(portal.sent("DELETE")), sorted([FRAMEWORK_ID, KIT_ID]))

    def test_automatic_deployment_already_publishing_is_reported_not_silently_skipped(self):
        portal = FakePortal({FRAMEWORK_ID: "VALIDATED", KIT_ID: "PENDING"}, automatic={FRAMEWORK_ID})
        portal.states[FRAMEWORK_ID] = "PUBLISHING"
        code, stderr = self.finish(portal, {"UltiTools-API": automatic_log(FRAMEWORK_ID),
                                            "ultitools-testkit": manual_log(KIT_ID)}, upload_failed=True)
        self.assertEqual(code, 1)
        self.assertEqual(portal.sent("DELETE"), [KIT_ID])
        self.assertIn("%s) is PUBLISHING" % FRAMEWORK_ID, stderr)
        self.assertEqual(portal.sent("POST"), [])

    def test_ack_without_the_uploader_line_is_not_trusted_as_user_managed(self):
        log = "\n".join([ack_line(FRAMEWORK_ID), "[INFO] BUILD SUCCESS"]) + "\n"
        portal = FakePortal({FRAMEWORK_ID: "PENDING"})
        code, stderr = self.finish(portal, {"UltiTools-API": log})
        self.assertEqual(code, 1)
        self.assertIn("the upload log does not say how the deployment will be published", stderr)
        self.assertEqual(portal.sent("POST"), [])
        self.assertEqual(portal.sent("DELETE"), [FRAMEWORK_ID])

    def test_conflicting_ids_in_one_log_are_not_acted_on(self):
        log = "\n".join([uploader_line(FRAMEWORK_ID, False), ack_line(KIT_ID)]) + "\n"
        portal = FakePortal({FRAMEWORK_ID: "PENDING", KIT_ID: "PENDING"})
        code, stderr = self.finish(portal, {"UltiTools-API": log})
        self.assertEqual(code, 1)
        self.assertIn("expected one unique Central deployment ID", stderr)
        self.assertEqual([call for call in portal.calls if call[0] != "status"], [])

    def test_colour_codes_do_not_hide_the_uploader_line(self):
        log = "\x1b[1;34mINFO\x1b[m".join(["[", "] " + uploader_line(FRAMEWORK_ID, True)[len("[INFO] "):]]) + "\n"
        portal = FakePortal({FRAMEWORK_ID: "PENDING"})
        code, stderr = self.finish(portal, {"UltiTools-API": log})
        self.assertEqual(code, 1)
        self.assertIn("was uploaded for automatic publishing", stderr)
        self.assertEqual(portal.sent("DELETE"), [FRAMEWORK_ID])


if __name__ == "__main__":
    unittest.main()
