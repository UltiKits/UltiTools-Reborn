"""Check that every supported Paper version has the classes and members the compiled framework uses.

Run after "mvn compile": python3 .github/scripts/check_paper_api.py
Needs Maven to fetch the API of each version. MAVEN_ARGS can set a local repository.

It does not see a class that became an interface or the other way round, a member that became static or stopped being
static, the method a lambda calls, names used through reflection or method handles, and types that only appear in the
descriptor of a method or field.
"""
import functools
import os
import re
import struct
import subprocess
import sys
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SUPPORTED = ROOT / "src/main/resources/tested-paper.properties"
# Supported as far as possible, and not listed as supported.
BETA = ["26.4.1.build.103-beta"]
# Packages that come with the server. Everything else the framework brings along or checks for first.
SERVER = ("org/bukkit/", "io/papermc/", "com/destroystokyo/", "net/kyori/", "net/md_5/", "org/spigotmc/", "co/aikar/",
          "com/mojang/", "com/google/common/", "com/google/gson/", "org/joml/", "org/yaml/", "org/slf4j/",
          "org/apache/logging/", "org/eclipse/aether/", "org/apache/maven/")
POM = """<project xmlns="http://maven.apache.org/POM/4.0.0"><modelVersion>4.0.0</modelVersion>
<groupId>check</groupId><artifactId>libraries-of-one-version</artifactId><version>1</version>
<repositories><repository><id>papermc</id><url>https://repo.papermc.io/repository/maven-public/</url></repository>
</repositories><dependencies><dependency><groupId>{}</groupId><artifactId>{}</artifactId>
<version>{}</version></dependency></dependencies></project>
"""
ABSTRACT = 0x400


class ClassFile:
    """The names a class file declares, and the ones it uses."""

    def __init__(self, data):
        self.data = data
        pool, at = self.constants()
        self.pool = pool
        self.access, this, parent, count = struct.unpack_from(">4H", data, at)
        at += 8
        name = lambda index: pool[pool[index][1]][1] if index else None
        self.name = name(this)
        self.parents = [name(parent)] if parent else []
        self.parents += [name(index) for index in struct.unpack_from(f">{count}H", data, at)]
        at += 2 * count
        self.members = {}
        for _ in "fields", "methods":
            count, = struct.unpack_from(">H", data, at)
            at += 2
            for _ in range(count):
                access, member, kind, attributes = struct.unpack_from(">4H", data, at)
                at += 8
                self.members[pool[member][1], pool[kind][1]] = access
                for _ in range(attributes):
                    at += 6 + struct.unpack_from(">I", data, at + 2)[0]

    def constants(self):
        data, at = self.data, 10
        count, = struct.unpack_from(">H", data, 8)
        pool = [None] * count
        index = 1
        while index < count:
            tag = data[at]
            if tag == 1:
                length, = struct.unpack_from(">H", data, at + 1)
                pool[index] = tag, data[at + 3:at + 3 + length].decode("utf-8", "replace")
                at += 3 + length
            elif tag in (7, 8, 16, 19, 20):
                pool[index] = tag, *struct.unpack_from(">H", data, at + 1)
                at += 3
            elif tag == 15:
                at += 4
            else:
                pool[index] = tag, *struct.unpack_from(">2H", data, at + 1)
                at += 5
                if tag in (5, 6):
                    at += 4
                    index += 1
            index += 1
        return pool, at

    def uses(self):
        """Names of classes, and triples of class, member and descriptor."""
        text = lambda index: self.pool[index][1]
        for entry in filter(None, self.pool):
            if entry[0] == 7:
                yield re.sub(r"^\[+L?|;$", "", text(entry[1]))
            elif entry[0] in (9, 10, 11):
                owner, member = self.pool[entry[1]], self.pool[entry[2]]
                yield text(owner[1]), text(member[1]), text(member[2])


def find(classes, owner, member, wanted=lambda access: True):
    """True or false, or None when a class in between is unknown."""
    if owner not in classes:
        # Nothing the server declares can come from Java: the compiler checks that part with --release.
        return False if owner.startswith(("java/", "javax/")) else None
    found = classes[owner]
    if member in found.members and wanted(found.members[member]):
        return True
    answers = [find(classes, parent, member, wanted) for parent in found.parents]
    return True if True in answers else None if None in answers else False


def ancestors(classes, name):
    for parent in classes[name].parents if name in classes else ():
        yield parent
        yield from ancestors(classes, parent)


def check(framework, server):
    """What the framework uses or must implement and this server lacks or adds."""
    classes = {**server, **framework}
    problems = set()
    for name, compiled in framework.items():
        for use in compiled.uses():
            if isinstance(use, str):
                if use.startswith(SERVER) and use not in server:
                    problems.add(f"missing class {use}, used by {name}")
            elif use[0].startswith(SERVER) or use[0] in framework and any(
                    parent.startswith(SERVER) for parent in ancestors(classes, use[0])):
                if use[0] in classes and find(classes, use[0], use[1:]) is False and not inherited(classes, use):
                    problems.add(f"missing member {' '.join(use)}, used by {name}")
        if compiled.access & ABSTRACT:
            continue
        for parent in set(ancestors(classes, name)):
            if parent not in server:
                continue
            for member, access in server[parent].members.items():
                concrete = lambda found: not found & ABSTRACT
                if access & ABSTRACT and find(classes, name, member, concrete) is False and not inherited(
                        classes, (name, *member)):
                    problems.add(f"{name} does not implement {parent} {' '.join(member)}")
    return sorted(problems)


# What any object, enum or record has from Java, for a receiver of a type of the server.
JAVA = {"equals", "hashCode", "toString", "getClass", "clone", "finalize", "wait", "notify", "notifyAll", "name", "ordinal",
        "compareTo", "getDeclaringClass", "describeConstable"}


def inherited(classes, use):
    if use[1] in JAVA:
        return True
    # A type of Java in between, for example Iterable or Exception.
    return any(parent.startswith(("java/", "javax/")) and parent != "java/lang/Object" and use[1] in java_members(parent)
               for parent in ancestors(classes, use[0]))


@functools.lru_cache(maxsize=None)
def java_members(name):
    output = subprocess.run(["javap", "-public", name.replace("/", ".")], capture_output=True, text=True, check=False)
    members = set(re.findall(r"(\w+)\(", output.stdout))
    for parent in re.findall(r"java(?:x)?\.[\w.$]+", output.stdout.split("{")[0]):
        if parent.replace(".", "/") != name:
            members |= java_members(parent.replace(".", "/"))
    return members


def read(paths):
    classes = {}
    for path in paths:
        if path.is_dir():
            entries = (file.read_bytes() for file in sorted(path.rglob("*.class")))
        else:
            jar = zipfile.ZipFile(path)
            entries = (jar.read(entry) for entry in jar.namelist()
                       if entry.endswith(".class") and not entry.startswith("META-INF/"))
        for data in entries:
            found = ClassFile(data)
            classes.setdefault(found.name, found)
    return classes


def coordinates():
    for line in SUPPORTED.read_text(encoding="ascii").splitlines():
        if match := re.fullmatch(r"([0-9.]+)=(\d+)", line):
            game, build = match.groups()
            # The snapshots of these versions are final.
            yield f"{game}-R0.1-SNAPSHOT" if game.startswith("1.") else f"{game}.build.{build}-stable"
    yield from BETA


@functools.cache
def resolve(group, artifact, version):
    """This library and everything it depends on."""
    directory = ROOT / "target/paper-api" / artifact / version
    directory.mkdir(parents=True, exist_ok=True)
    (directory / "pom.xml").write_text(POM.format(group, artifact, version), encoding="utf-8")
    plugin = re.search(r"maven-dependency-plugin</artifactId>\s*<version>([^<]+)",
                       (ROOT / "pom.xml").read_text(encoding="utf-8")).group(1)
    result = directory / "classpath"
    subprocess.run(["mvn", "-q", "-B", "-ntp", "-f", str(directory / "pom.xml"),
                    f"org.apache.maven.plugins:maven-dependency-plugin:{plugin}:build-classpath",
                    f"-Dmdep.outputFile={result}"], stdin=subprocess.DEVNULL, check=True)
    return [Path(jar) for jar in result.read_text(encoding="utf-8").strip().split(os.pathsep)]


def fetch(version):
    api = resolve("io.papermc.paper", "paper-api", version)
    # Every server has the core of the same Log4j, but the API does not ask for it.
    log4j = next(jar.parent.name for jar in api if jar.name.startswith("log4j-api-"))
    return api + resolve("org.apache.logging.log4j", "log4j-core", log4j)


def main():
    framework = read([ROOT / "target/classes"])
    if not framework:
        sys.exit('There is nothing in target/classes. Run "mvn compile" first.')
    failed = False
    for version in coordinates():
        problems = check(framework, read(fetch(version)))
        failed |= bool(problems)
        print(f"paper-api {version}: {len(problems)} problems", *problems, sep="\n  ", flush=True)
    return failed


if __name__ == "__main__":
    sys.exit(main())
