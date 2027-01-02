"""Fill cold main-branch caches, or with "paper" only the servers, without running tests or starting a server."""
import hashlib
import json
import os
from pathlib import Path
import runpy
import shutil
import subprocess
import sys
import xml.etree.ElementTree as element_tree

SERVERS = runpy.run_path(str(Path(__file__).resolve().parent / "ci_servers.py"))
PAPER_API = runpy.run_path(str(Path(__file__).resolve().parent / "check_paper_api.py"))


def fetch(url):
    if not url.startswith("https://"):
        raise ValueError("Cache downloads require HTTPS")
    return subprocess.run(["curl", "--disable", "--globoff", "--fail", "--silent", "--show-error", "--location",
                           "--proto", "=https", "--proto-redir", "=https", "--retry", "3", "--max-time", "120",
                           "--user-agent", "ultitools-testkit (+https://dev.ultikits.com/)", "--", url],
                          check=True, stdout=subprocess.PIPE).stdout


def download(url, target, sha):
    data = fetch(url)
    if not data or hashlib.sha256(data).hexdigest() != sha:
        raise ValueError(f"Invalid checksum for {target.name}")
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_bytes(data)


def save_server(entry, url, sha):
    """Use the layout of the test kit's own server cache."""
    folder = Path.home() / ".cache/ultitools-testkit/paper" / entry
    download(url, folder / "paper.jar", sha)
    (folder / "paper.sha256").write_text(sha + "\n", encoding="ascii")


def paper():
    for game, build in SERVERS["supported"]().items():
        metadata = json.loads(fetch(f"https://fill.papermc.io/v3/projects/paper/versions/{game}/builds/{build}"))
        if metadata["id"] != int(build):
            raise ValueError("Wrong Paper build")
        artifact = metadata["downloads"]["server:default"]
        save_server(f"{game}/{build}", artifact["url"], artifact["checksums"]["sha256"].lower())
    for server in SERVERS["pinned"]().values():
        url, sha = server.split("#sha256=")
        save_server(f"jar/{sha}", url, sha)


def codacy():
    download("https://github.com/codacy/codacy-coverage-reporter/releases/download/14.1.3/codacy-coverage-reporter-linux",
             Path.home() / ".cache/codacy-coverage-reporter/14.1.3/codacy-coverage-reporter",
             "15c5f052207d27b8501ab5d5910c68c206ea70b0157ee1725132780530580875")


def maven(pom, missing):
    def resolve(*goals):
        subprocess.run(["mvn", "-B", "-ntp", "-DskipTests", "-DskipITs", *goals], check=True)

    # Resolve plugins, test providers and pinned fixtures without compiling or installing this checkout.
    plugins = {p.findtext("{*}artifactId"): p.findtext("{*}version")
               for p in pom.findall("{*}build/{*}plugins/{*}plugin")}
    provider = plugins["maven-surefire-plugin"]
    resolve("dependency:go-offline", "dependency:copy@migration-release-fixture",
            "dependency:copy@snakeyaml-floor-fixtures", "dependency:get",
            f"-Dartifact=org.apache.maven.surefire:surefire-junit-platform:{provider}")
    baseline = pom.findtext("{*}properties/{*}japicmp.baseline.version")
    resolve("dependency:get", "-Dtransitive=false", f"-Dartifact=com.ultikits:UltiTools-API:{baseline}")

    # The independent projects consume this checkout in CI. They must not fetch a published substitute.
    plugin = plugins["maven-dependency-plugin"]
    offline = [f"org.apache.maven.plugins:maven-dependency-plugin:{plugin}:go-offline",
               "-DexcludeGroupIds=com.ultikits"]
    if missing & {"kit", "demo"}:
        resolve("-f", "testkit/pom.xml", *offline)
    if "kit" in missing:
        for version in PAPER_API["coordinates"]():
            PAPER_API["fetch"](version)
    if "demo" in missing:
        for example in ("demo-module", "external-plugin"):
            resolve("-f", f"examples/{example}/pom.xml", *offline)
        repo = Path.home() / ".m2/repository"
        shutil.copytree(repo, Path(os.environ["RUNNER_TEMP"]) / "m2",
                        ignore=lambda path, names: ["ultikits"] if Path(path) == repo / "com" else [])


def prepare(steps):
    missing = {key for key in ("test", "mysql", "kit", "demo", "codacy", "paper")
               if steps[key].get("outputs", {}).get("cache-hit") != "true"}
    # Only read the checked-out repository's own POM on main, never a downloaded XML document.
    pom = element_tree.parse("pom.xml").getroot()  # nosemgrep: python_xml_rule-element
    if "paper" in missing:
        paper()
    if "codacy" in missing:
        codacy()
    if missing & {"test", "mysql", "kit", "demo"}:
        maven(pom, missing)


if __name__ == "__main__":
    if sys.argv[1:] == ["paper"]:
        paper()
    else:
        prepare(json.loads(os.environ["CACHE_HITS"]))
