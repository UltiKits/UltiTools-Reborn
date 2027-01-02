"""Choose the servers of the Paper workers, and run a short test on each one that gets no full run."""
import os
import re
import runpy
import shutil
import subprocess
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

REPORTS = runpy.run_path(str(Path(__file__).resolve().parent / "check_testkit_integration_tests.py"))
SUPPORTED = Path("src/main/resources/tested-paper.properties")
PINNED = Path(".github/smoke-servers.properties")
WORK = Path("target/smoke")
AT_ONCE = 3
# Jobs that share the servers below. Each one also needs its copy of the Paper job in maven-ci.yml.
WORKERS = 2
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


def oldest():
    """The report name of the oldest supported version, which gets a full run like the newest one."""
    return "paper-" + next(iter(supported()))


def smoke_servers(worker=None):
    """Report name to the value of ultitools.test.paperServer, of all servers or of one worker."""
    between = list(supported())[1:-1]
    servers = {**{"paper-" + game: game for game in between}, **pinned()}
    return servers if worker is None else dict(list(servers.items())[worker::WORKERS])


def java(name):
    """Minecraft 1.21 servers run on the Java they require, not on the newer one that runs the tests."""
    return 21 if re.match(r"(\w+-)?1\.", name) else 25


def java_home(name):
    return os.environ["JAVA_HOME_21_X64" if java(name) == 21 else "JAVA_HOME"]


def options(name, server):
    """Without these Maven options the test kit starts the newest supported server on the Java of the tests."""
    return ["-Dultitools.test.paperServer=" + server, "-Dultitools.test.paperJava=" + java_home(name)]


def check_version(name, *projects):
    """Each server must report its Java and the Minecraft version of its name, or an option was ignored."""
    wanted = [f"Running Java {java(name)}", "Starting minecraft server version " + name.rsplit("-", 1)[1]]
    logs = [log for project in projects for log in project.glob("target/ultitools-server/*/run-*/console.log")]
    wrong = [str(log) for log in logs
             if not all(re.search(re.escape(text) + r"\s", log.read_text(errors="replace")) for text in wanted)]
    if wrong or not logs:
        raise ValueError(f"Expected {name} on Java {java(name)} in every one of {len(logs)} server logs, not in: {wrong}")


def smoke(name, server, version):
    root = WORK / name
    shutil.copytree("testkit", root / "testkit")
    shutil.copytree("examples/demo-module", root / "examples/demo-module")
    shutil.copy("pom.xml", root)
    common = ["mvn", "-e", "-B", "-ntp", "-Dmaven.repo.local=" + os.environ["RUNNER_TEMP"] + "/m2",
              *options(name, server), "-Dultitools.test.requireServerTests=true", "-Dultitools.version=" + version]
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
    if not output:
        check_version(name, demo, root / "testkit")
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


def expected(servers=None):
    return [f"{name}/{suite}" for name in servers or smoke_servers() for suite in SUITES]


def run(version, worker):
    shutil.rmtree(WORK, ignore_errors=True)
    servers = smoke_servers(worker)
    with ThreadPoolExecutor(AT_ONCE) as pool:
        results = {name: pool.submit(smoke, name, server, version) for name, server in servers.items()}
    failed = [name for name, result in results.items() if result.exception() or result.result()]
    for name, result in results.items():
        print(f"{'FAILED' if name in failed else 'passed'}: {name}", flush=True)
        if name in failed:
            print(result.exception() or result.result(), flush=True)
    return 1 if failed else 0

