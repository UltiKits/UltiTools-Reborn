"""Run a short test on every server that gets no full run, several servers at a time."""
import os
import re
import runpy
import shutil
import subprocess
import sys
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

REPORTS = runpy.run_path(str(Path(__file__).resolve().parent / "check_testkit_integration_tests.py"))
SUPPORTED = Path("src/main/resources/tested-paper.properties")
PINNED = Path(".github/smoke-servers.properties")
WORK = Path("target/smoke")
AT_ONCE = 3
# The module example and an external plugin, each on a fresh server.
SUITES = ("org.example.ultitools.demo.DemoServerIT", "com.ultikits.ultitools.testkit.server.SmokeServerIT")


def entries(path):
    lines = [line.strip() for line in path.read_text(encoding="ascii").splitlines()]
    return dict(line.split("=", 1) for line in lines if line and not line.startswith("#"))


def supported():
    """Minecraft version to Paper build, oldest first."""
    return {game: build for game, build in entries(SUPPORTED).items() if re.fullmatch(r"[0-9.]+", game)}


def pinned():
    return entries(PINNED)


def smoke_servers():
    """Report name to the value of ultitools.test.paperServer. The oldest and the newest version get full runs."""
    between = list(supported())[1:-1]
    return {**{"paper-" + game: game for game in between}, **pinned()}


def java_home(name):
    """Minecraft 1.21 servers run on the Java they require, not on the newer one that runs the tests."""
    return os.environ["JAVA_HOME_21_X64" if re.match(r"(\w+-)?1\.", name) else "JAVA_HOME"]


def smoke(name, server, version):
    root = WORK / name
    shutil.copytree("testkit", root / "testkit")
    shutil.copytree("examples/demo-module", root / "examples/demo-module")
    shutil.copy("pom.xml", root)
    common = ["mvn", "-e", "-B", "-ntp", "-Dmaven.repo.local=" + os.environ["RUNNER_TEMP"] + "/m2",
              "-Dultitools.test.paperServer=" + server, "-Dultitools.test.paperJava=" + java_home(name),
              "-Dultitools.test.requireServerTests=true", "-Dultitools.version=" + version]
    demo = (root / "examples/demo-module").resolve()
    jar, = demo.glob("target/*.jar")
    commands = [
        common + ["-f", str(demo / "pom.xml"), "-Dit.test=DemoServerIT", "-Dultitools.test.moduleJar=" + str(jar),
                  "failsafe:integration-test", "failsafe:verify"],
        common + ["-f", str(root / "testkit/pom.xml"), "failsafe:integration-test@smoke", "failsafe:verify@smoke"]]
    output = []
    for command in commands:
        done = subprocess.run(command, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                              text=True, errors="replace", timeout=900, check=False)
        if done.returncode:
            output.append(done.stdout)
            logs = Path(command[command.index("-f") + 1]).parent.glob("target/ultitools-server/*/run-*/console.log")
            output.extend("\n".join(log.read_text(errors="replace").splitlines()[:600]) for log in logs)
    return "\n".join(output)


def rows(name):
    problems = []
    found = []
    for project in ("examples/demo-module", "testkit"):
        for suite, _, counts, _ in REPORTS["load_reports"](WORK / name / project / "target/failsafe-reports", problems):
            if counts["failures"] or counts["errors"] or counts["skipped"]:
                problems.append(f"{suite}: {counts}")
            found.append((f"{name}/{suite}", counts["tests"], counts["skipped"]))
    if problems:
        raise ValueError(problems)
    return found


def expected():
    return [f"{name}/{suite}" for name in smoke_servers() for suite in SUITES]


def run(version):
    shutil.rmtree(WORK, ignore_errors=True)
    servers = smoke_servers()
    with ThreadPoolExecutor(AT_ONCE) as pool:
        results = {name: pool.submit(smoke, name, server, version) for name, server in servers.items()}
    failed = [name for name, result in results.items() if result.exception() or result.result()]
    for name, result in results.items():
        print(f"{'FAILED' if name in failed else 'passed'}: {name}", flush=True)
        if name in failed:
            print(result.exception() or result.result(), flush=True)
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(run(sys.argv[1]))
