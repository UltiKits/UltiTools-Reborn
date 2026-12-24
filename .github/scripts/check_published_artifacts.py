"""Check Maven's download records in a fresh local repository, ignoring older builds of the same snapshot."""

import re
import sys
import xml.etree.ElementTree as element_tree
from pathlib import Path


def check(repo, artifact, version):
    directory = repo / 'com/ultikits' / artifact / version
    snapshot = version.endswith('-SNAPSHOT')
    source = 'central-snapshots' if snapshot else 'central'
    records = (directory / '_remote.repositories').read_text().splitlines()
    if snapshot:
        data = (directory / 'maven-metadata-central-snapshots.xml').read_bytes()
        # Scan ASCII markup in both single-byte and UTF-16 XML; parse the original bytes.
        markup = data.replace(b'\x00', b'')
        if b'<!DOCTYPE' in markup or b'<!ENTITY' in markup:
            raise element_tree.ParseError(f'{artifact}: DOCTYPE and ENTITY declarations are not snapshot metadata')
        # DOCTYPE and ENTITY declarations in downloaded metadata are refused before parsing.
        parser = element_tree.XMLParser()  # nosemgrep: python_xml_rule-element
        parser.feed(data)
        metadata = parser.close()
        for name, expected in [('groupId', 'com.ultikits'), ('artifactId', artifact), ('version', version)]:
            if metadata.findtext(name) != expected:
                raise ValueError(f'{directory}: incorrect metadata {name}')
    for ext in ('jar', 'pom'):
        # Assert the observed source and version independently of what metadata claims.
        files = set()
        for line in records:
            name, sep, origin = line.partition('>')
            if sep and name.startswith(artifact + '-') and name.endswith('.' + ext):
                if origin != source + '=':
                    raise ValueError(f'{artifact}: unexpected source record {line!r}')
                if not (directory / name).is_file():
                    raise ValueError(f'{artifact}: missing {name}')
                files.add(name)
        if not files:
            raise ValueError(f'{artifact}: no tracked .{ext} download')
        resolved = version
        older = set()
        if snapshot:
            values = [node.findtext('value', '') for node in metadata.findall('versioning/snapshotVersions/snapshotVersion')
                      if node.findtext('extension') == ext and not node.findtext('classifier')]
            build = re.compile(re.escape(version.removesuffix('SNAPSHOT')) + r'([0-9]{8}\.[0-9]{6})-[0-9]+')
            latest = build.fullmatch(values[0]) if len(values) == 1 else None
            if not latest:
                raise ValueError(f'{artifact}: missing or invalid snapshot version for .{ext}: {values}')
            resolved = values[0]
            # A snapshot published while the consumers were being verified leaves the previous build behind.
            for name in files:
                match = build.fullmatch(name[len(artifact) + 1:-len(ext) - 1])
                if match and match.group(1) < latest.group(1):
                    older.add(name)
        if files - older != {f'{artifact}-{resolved}.{ext}'}:
            raise ValueError(f'{artifact}: tracked {sorted(files)}, expected {resolved}.{ext} from {source}')
        print(f'com.ultikits:{artifact}:{ext}:{version} -> {resolved} ({source})')


if __name__ == '__main__':
    try:
        for artifact_id in ('UltiTools-API', 'ultitools-testkit'):
            check(Path(sys.argv[1]), artifact_id, sys.argv[2])
    except (OSError, element_tree.ParseError, ValueError) as exc:
        sys.exit(str(exc))
