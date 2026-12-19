"""Exercise the sourced backfill adapter with real Git and isolated provider/build stand-ins."""

from hashlib import sha256
import json
import os
from pathlib import Path
import re
import runpy
import shutil
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import MagicMock, patch
from urllib.error import HTTPError, URLError
from zipfile import ZipFile

from defusedxml.ElementTree import fromstring as parse_xml_text


RELEASE = Path(__file__).resolve().parents[1] / "release.sh"
VERSION = "7.1.0"
TAG = f"v{VERSION}"
BASE = f"ultitools-testkit-{VERSION}"
PAYLOADS = tuple(BASE + suffix for suffix in (".pom", ".jar", "-sources.jar", "-javadoc.jar"))

FAKE = r'''#!/usr/bin/env bash
set -euo pipefail
name=${0##*/}
printf '%s %s\n' "$name" "$*" >> "$TRACE"
opt() {
    local wanted=$1
    shift
    while (($# > 1)); do
        if [[ $1 = "$wanted" ]]; then printf '%s' "$2"; return; fi
        shift
    done
    return 1
}
case "$name $*" in
    'fixture helper plan '*) ;;
    'fixture helper backfill-state '*)
        exec "$FIXTURE_PYTHON" -I "$FIXTURE_TEST" "$HELPER_SCRIPT" "${@:2}" ;;
    'fixture helper retain '*)
        dir=$(opt --retain-dir "$@") || exit 0
        cp -r "$FIXTURE/candidate" "$dir" ;;
    'fixture helper validate '*)
        [[ " $* " = *' --testkit-backfill '* ]]
        [[ ${RECEIPT_STATE:-valid} = valid ]] || { printf 'invalid authority\n' >&2; exit 1; }
        [[ -f $(opt --manifest "$@") && -f $(opt --authority-receipt "$@") ]] ;;
    'python3 -I '*'/release_artifacts.py '*)
        export HELPER_SCRIPT=$2
        if [[ $3 = check-version ]] ||
           [[ ${REAL_HANDOFF:-0} = 1 && $3 =~ ^(plan|retain|validate|central-inputs|central-recheck)$ ]]; then
            exec "$FIXTURE_PYTHON" -I "${@:2}"
        fi
        exec fixture helper "${@:3}" ;;
    'mvn -B -v')
        printf 'Maven home: %s\nJava version: %s, vendor: Fixture\n' "$FIXTURE_MAVEN_HOME" "${FAKE_MAVEN_JAVA:-25.0.5.1}" ;;
    'mvn '*':publish '*)
        [[ " $* " = *' -DautoPublish=false -DwaitUntil=uploaded '* ]]
        printf 'stand-in uploaded\n' ;;
    'mvn '*'clean verify '*)
        test "$PWD" = "$FIXTURE/checkout"
        test -f "$PWD/pom.xml"
        [[ " $* " = *' -f testkit/pom.xml '* && " $* " = *' -Dmaven.repo.local='* ]] ;;
    'gpg '*)
        if [[ -n ${FORCE_SIGNER:-} && " $* " = *' --detach-sign '* ]]; then
            exec "$FIXTURE_GPG" --local-user "$FORCE_SIGNER" --batch --pinentry-mode loopback --passphrase-fd 0 \
                --armor --detach-sign --output "$(opt --output "$@")" "${!#}"
        fi
        exec "$FIXTURE_GPG" "$@" ;;
    'python3 -I '*'/central_portal.py published com.ultikits ultitools-testkit 7.1.0')
        printf '%s\n' "${PORTAL_PUBLISHED:-false}" ;;
    'python3 -I '*'/central_portal.py finish '*)
        args=" $* "
        [[ $args = *' ultitools-testkit ' && $args != *' --upload-failed '* ]]
        grep -qx 'stand-in uploaded' "$(opt --logs "$@")/central-ultitools-testkit.log" ;;
    *) printf 'unexpected stand-in call: %s %s\n' "$name" "$*" >&2; exit 90 ;;
esac
'''


class BackfillTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.checkout = self.root / "checkout"
        self.checkout.mkdir()
        self.trace = self.root / "trace"
        self.env = {**os.environ, "GIT_CONFIG_NOSYSTEM": "1", "GIT_CONFIG_GLOBAL": os.devnull,
                    "GIT_ALLOW_PROTOCOL": "file"}
        self.init_checkout()
        self.init_tools()
        self.init_candidate()

    def git(self, *args):
        return subprocess.run(["git", *map(str, args)], cwd=self.checkout, check=True, env=self.env,
                              capture_output=True, text=True).stdout.strip()

    def init_checkout(self):
        self.git("init", "-q")
        self.git("config", "user.name", "Release Fixture")
        self.git("config", "user.email", "fixture@example.invalid")
        self.git("config", "core.hooksPath", "/dev/null")
        self.write_source_poms()
        alignment = self.checkout / ".github/scripts/check-testkit-version.sh"
        alignment.parent.mkdir(parents=True)
        alignment.write_text("printf 'alignment checked\\n' >> \"$TRACE\"\n", encoding="ascii")
        (self.checkout / ".gitignore").write_text("target/\n.flattened-pom.xml\n", encoding="ascii")
        self.git("add", ".")
        self.git("commit", "-qm", "fixture source")
        self.git("tag", "v7.0.0")
        self.git("tag", "-am", "fixture release", TAG)
        origin = self.root / "origin.git"
        upstream = "https://github.com/UltiKits/UltiTools-Reborn.git"
        self.git("clone", "-q", "--bare", ".", origin)
        self.git("remote", "add", "origin", upstream)
        self.git("config", f"url.{origin.as_uri()}.insteadOf", upstream)
        self.git("checkout", "-q", "--detach", TAG)

    def write_source_poms(self):
        for path in ("pom.xml", "testkit/pom.xml"):
            target = self.checkout / path
            target.parent.mkdir(parents=True, exist_ok=True)
            source = (RELEASE.parents[2] / path).read_bytes()
            target.write_bytes(re.sub(rb"<version>[^<]+</version>",
                                      f"<version>{VERSION}</version>".encode(), source, count=1))

    def init_tools(self):
        self.bin = self.root / "bin"
        self.bin.mkdir()
        for name in ("fixture", "mvn", "gpg", "python3", "gh"):
            target = self.bin / name
            target.write_text(FAKE, encoding="ascii")
            target.chmod(0o700)

    def init_candidate(self):
        candidate = self.root / "candidate"
        candidate.mkdir()
        for name in (*PAYLOADS, f"{BASE}-release-manifest.json"):
            (candidate / name).write_text(f"retained bytes for {name}\n", encoding="ascii")
        (self.root / "authority.json").touch()

    def invoke(self, mode="prepare", dry=False, **overrides):
        from test_publish_workflows import REAL_GPG, maven_home

        self.trace.write_text("", encoding="ascii")
        env = {**self.env, **overrides, "FIXTURE": str(self.root), "FIXTURE_PYTHON": sys.executable,
               "FIXTURE_GPG": str(REAL_GPG), "FIXTURE_MAVEN_HOME": str(maven_home()),
               "FIXTURE_TEST": str(Path(__file__).resolve()), "TRACE": str(self.trace),
               "PATH": f"{self.bin}:{os.environ['PATH']}"}
        for key in ("SONATYPE_USERNAME", "SONATYPE_PASSWORD", "MAVEN_GPG_PASSPHRASE"):
            env.pop(key, None)
        return subprocess.run(self.command(mode, dry), cwd=self.checkout, env=env, capture_output=True,
                              text=True, timeout=20)

    def command(self, mode, dry):
        args = ["bash", str(RELEASE), "--testkit-backfill", VERSION]
        if mode == "prepare":
            args += ["--prepare", str(self.root / "retained")]
        if mode == "publish":
            manifest = self.root / "retained" / f"{BASE}-release-manifest.json"
            args += ["--publish-approved", str(manifest), "--authority-receipt", str(self.root / "authority.json"),
                     "--yes"]
        if dry:
            args += ["--dry-run"]
        return args

    def calls(self):
        return self.trace.read_text(encoding="ascii")

    def assert_not_published(self):
        for forbidden in ("gh ", "gpg ", ":publish", "central_portal.py"):
            self.assertNotIn(forbidden, self.calls())

    def assert_success(self, result):
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)

    def assert_refused(self, result, message):
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(message, result.stdout + result.stderr)

    def test_prepare_builds_and_retains_only_the_kit_from_detached_tag(self):
        self.assert_success(self.invoke())
        calls = self.calls()
        self.assertLess(calls.index("backfill-state"), calls.index("mvn -B"))
        self.assertLess(calls.index("mvn -B -v"), calls.index("clean verify"))
        self.assertIn("alignment checked", calls)
        self.assertIn("retain --backfill --pom testkit/pom.xml", calls)
        self.assertTrue((self.root / "retained" / PAYLOADS[0]).is_file())
        self.assert_not_published()

    def test_prepare_refuses_other_maven_jdks_before_building_the_kit(self):
        self.assert_refused(self.invoke(FAKE_MAVEN_JAVA="21.0.9"), "JDK 25")
        self.assertNotIn("clean verify", self.calls())
        self.assertFalse((self.root / "retained").exists())
        self.assert_not_published()

    def test_dry_run_alone_builds_without_retaining_or_publishing(self):
        self.assert_success(self.invoke("", dry=True))
        self.assertIn("--dry-run", self.calls())
        self.assertFalse((self.root / "retained").exists())
        self.assert_not_published()

    def test_public_preflight_failure_prevents_build(self):
        states = {"framework JAR missing": "framework_not_published", "framework POM missing": "framework_not_published",
                  "kit already present": "testkit_already_published", "unavailable": "repository_unreadable",
                  "HTTP 503": "repository_unreadable"}
        for state, diagnostic in states.items():
            with self.subTest(state=state):
                self.assert_refused(self.invoke(REPO_STATE=state), diagnostic)
                self.assertNotIn("mvn ", self.calls())
                self.assert_not_published()

    def test_missing_remote_tag_prevents_build(self):
        self.git("--git-dir", self.root / "origin.git", "update-ref", "-d", f"refs/tags/{TAG}")
        self.assert_refused(self.invoke(), "origin")
        self.assertNotIn("mvn ", self.calls())

    def test_wrong_checkout_prevents_build(self):
        self.git("commit", "--allow-empty", "-qm", "not the release")
        self.assert_refused(self.invoke(), "HEAD")
        self.assertNotIn("mvn ", self.calls())

    def test_dirty_checkout_prevents_build(self):
        (self.checkout / "dirty.txt").touch()
        self.assert_refused(self.invoke(), "clean")
        self.assertNotIn("mvn ", self.calls())

    def retained(self):
        shutil.copytree(self.root / "candidate", self.root / "retained")

    def test_publish_dry_run_uses_central_only_authority_without_maven_or_credentials(self):
        self.retained()
        self.assert_success(self.invoke("publish", dry=True))
        calls = self.calls()
        self.assertIn("--testkit-backfill", calls)
        self.assertIn("--authority-receipt", calls)
        self.assertIn(f"--tag {TAG}", calls)
        self.assertNotIn("--uat-receipt", calls)
        self.assertNotIn("mvn ", calls)
        self.assert_not_published()

    def test_publish_dry_run_refuses_invalid_authority(self):
        self.retained()
        self.assert_refused(self.invoke("publish", dry=True, RECEIPT_STATE="invalid"), "invalid authority")
        self.assert_not_published()

    def test_real_helper_retains_flattened_kit_and_validates_exact_central_only_receipt(self):
        flattened = self.write_kit_build()
        self.assert_success(self.invoke(REAL_HANDOFF="1"))
        folder = self.root / "retained"
        manifest = folder / f"{BASE}-release-manifest.json"
        self.assertEqual({f.name for f in folder.iterdir()}, {*PAYLOADS, manifest.name})
        retained = (folder / f"{BASE}.pom").read_bytes()
        self.assertIsNone(parse_xml_text(retained, forbid_dtd=True).find("{*}repositories"))
        self.assertEqual(retained, flattened)
        self.write_authority(manifest)
        self.assert_success(self.invoke("publish", dry=True, REAL_HANDOFF="1"))
        self.assert_not_published()
        self.write_authority(manifest, destinations=["GitHub", "MavenCentral"])
        result = self.invoke("publish", dry=True, REAL_HANDOFF="1")
        self.assert_refused(result, "authority_destinations")
        self.assert_not_published()

    def test_prepare_refuses_missing_flattened_pom_when_tag_uses_flattening(self):
        self.write_kit_build(flatten=False)
        result = self.invoke(REAL_HANDOFF="1")
        self.assert_refused(result, ".flattened-pom.xml")
        self.assertFalse((self.root / "retained").exists())
        self.assert_not_published()

    def write_kit_build(self, *, flatten=True):
        target = self.checkout / "testkit/target"
        target.mkdir()
        properties = "META-INF/maven/com.ultikits/ultitools-testkit/pom.properties"
        with ZipFile(target / f"{BASE}.jar", "w") as jar:
            jar.writestr("fixture/Example.class", b"\xca\xfe\xba\xbe")
            jar.writestr(properties, f"groupId=com.ultikits\nartifactId=ultitools-testkit\nversion={VERSION}\n")
        with ZipFile(target / f"{BASE}-sources.jar", "w") as jar:
            jar.writestr("fixture/Example.java", "class Example {}\n")
        with ZipFile(target / f"{BASE}-javadoc.jar", "w") as jar:
            jar.writestr("index.html", "<html></html>\n")
        if flatten:
            from test_publish_workflows import real_flattened_pom_bytes

            source = self.checkout / "testkit/pom.xml"
            flattened = real_flattened_pom_bytes("testkit/pom.xml", source.read_bytes())
            source.with_name(".flattened-pom.xml").write_bytes(flattened)
            return flattened

    def write_authority(self, manifest, *, destinations=None):
        data = json.loads(manifest.read_bytes())
        question, quote = "Publish the retained test kit?", "Yes, publish the retained test kit."
        response = self.root / "response.txt"
        response.write_text(f"Question: {question}\nAnswer: {quote}\n", encoding="ascii")
        scope = {key: data[key] for key in ("repo", "source_head", "product_tree", "version")}
        scope.update({"manifest_sha256": sha256(manifest.read_bytes()).hexdigest(),
                      "artifacts": [{key: item[key] for key in ("bytes", "filename", "sha256")}
                                    for item in data["artifacts"]],
                      "destinations": destinations or ["MavenCentral"], "allowed_actions": ["central-publish"]})
        receipt = {"schema": "phase21-authority/1", "evidence_state": "observed", "action": "testkit-backfill",
                   "repo": data["repo"], "question": question, "decision": "publish", "response_decision_quote": quote,
                   "human_response": {"path": response.name, "sha256": sha256(response.read_bytes()).hexdigest(),
                                      "received_at": "2026-10-19T00:00:00Z"}, "scope": scope}
        (self.root / "authority.json").write_text(json.dumps(receipt), encoding="ascii")

    def prepare_real_publication(self):
        from test_publish_workflows import kill_agent

        self.write_kit_build()
        self.assert_success(self.invoke(REAL_HANDOFF="1"))
        folder = self.root / "retained"
        self.write_authority(folder / f"{BASE}-release-manifest.json")
        home = self.root / "gnupg"
        self.addCleanup(kill_agent, home)
        self.env.update(REAL_HANDOFF="1", GNUPGHOME=str(home))
        return folder, home

    def signing_key(self, home, label):
        from test_publish_workflows import gpg, make_key

        uid = f"{label} <{label}@example.invalid>"
        make_key(home, uid)
        return next(line.split(":")[9] for line in gpg(home, "--with-colons", "--fingerprint", uid)
                    .decode("ascii").splitlines() if line.startswith("fpr:"))

    def test_publish_stages_only_scratch_copies_and_finishes_one_deployment(self):
        from test_publish_workflows import digests

        folder, home = self.prepare_real_publication()
        fingerprint = self.signing_key(home, "release")
        before = digests(folder)
        self.assert_success(self.invoke("publish", MAVEN_GPG_KEY_FINGERPRINT=fingerprint))
        calls = self.calls()
        self.assertEqual(calls.count(f"--local-user {fingerprint}"), 4)
        upload = calls.index("central-publishing-maven-plugin:0.9.0:publish")
        self.assertGreater(calls.rindex("backfill-state"), calls.index("central-inputs"))
        self.assertLess(calls.index(" published com.ultikits ultitools-testkit "), upload)
        self.assertGreater(calls.index(" finish "), upload)
        self.assertIn("central-recheck", calls)
        self.assertNotIn("clean verify", calls)
        self.assertNotIn("gh ", calls)
        self.assertEqual(digests(folder), before)

    def test_publish_requires_a_full_fingerprint_before_signing(self):
        self.retained()
        for value in ("", "0123456789abcdef"):
            with self.subTest(fingerprint=value):
                self.assert_refused(self.invoke("publish", MAVEN_GPG_KEY_FINGERPRINT=value),
                                    "MAVEN_GPG_KEY_FINGERPRINT")
                self.assertNotIn("gpg ", self.calls())

    def test_finish_uses_a_bash_pre_4_4_safe_empty_array_expansion(self):
        source = RELEASE.with_name("testkit-backfill.sh").read_text()
        self.assertIn('${finish_args[@]+"${finish_args[@]}"} "$artifact"', source)

    def test_publish_refuses_valid_signatures_by_another_key(self):
        _, home = self.prepare_real_publication()
        fingerprint = self.signing_key(home, "release")
        different = self.signing_key(home, "different")
        self.assert_refused(self.invoke("publish", MAVEN_GPG_KEY_FINGERPRINT=fingerprint, FORCE_SIGNER=different),
                            "signature fingerprint does not match")
        self.assertNotIn(":publish", self.calls())

    def test_publish_refuses_portal_published_while_repo1_is_still_missing(self):
        _, home = self.prepare_real_publication()
        fingerprint = self.signing_key(home, "release")
        self.assert_refused(self.invoke("publish", PORTAL_PUBLISHED="true", MAVEN_GPG_KEY_FINGERPRINT=fingerprint),
                            "already published")
        self.assertNotIn(":publish", self.calls())
        self.assertNotIn(" finish ", self.calls())


def repo1_stand_in(request, *, timeout):
    """Supply status codes at the actual helper's HTTPS transport boundary."""
    prefix = "https://repo1.maven.org/maven2/com/ultikits/"
    url = request.full_url
    framework = f"{prefix}UltiTools-API/{VERSION}/UltiTools-API-{VERSION}"
    kit = f"{prefix}ultitools-testkit/{VERSION}/{BASE}"
    assert request.get_method() == "HEAD" and timeout == 60
    assert url in {base + suffix for base in (framework, kit) for suffix in (".pom", ".jar")}, url
    state = os.environ.get("REPO_STATE", "ready")
    if state == "unavailable":
        raise URLError("fixture transport unavailable")
    if state == "HTTP 503":
        raise HTTPError(url, 503, "fixture unavailable", None, None)
    missing = {"framework POM missing": framework + ".pom", "framework JAR missing": framework + ".jar"}
    present = (url.startswith(framework) and url != missing.get(state)
               or state == "kit already present" and url == kit + ".pom")
    if not present:
        raise HTTPError(url, 404, "fixture missing", None, None)
    response = MagicMock()
    response.__enter__.return_value.status = 200
    response.__enter__.return_value.geturl.return_value = url
    return response


if __name__ == "__main__":
    if len(sys.argv) > 1 and Path(sys.argv[1]) == RELEASE.with_name("release_artifacts.py"):
        sys.argv = sys.argv[1:]
        with patch("urllib.request.urlopen", side_effect=repo1_stand_in):
            runpy.run_path(sys.argv[0], run_name="__main__")
    else:
        unittest.main()
