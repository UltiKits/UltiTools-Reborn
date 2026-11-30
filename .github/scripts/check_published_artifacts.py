"""Check Maven's download records in a fresh, single-build local repository."""

import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path


def check(repo, artifact, version):
    directory = repo / 'com/ultikits' / artifact / version
    snapshot = version.endswith('-SNAPSHOT')
    source = 'central-snapshots' if snapshot else 'central'
    records = (directory / '_remote.repositories').read_text().splitlines()
    if snapshot:
        metadata = ET.parse(directory / 'maven-metadata-central-snapshots.xml').getroot()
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
        if snapshot:
            values = [node.findtext('value', '') for node in metadata.findall('versioning/snapshotVersions/snapshotVersion')
                      if node.findtext('extension') == ext and not node.findtext('classifier')]
            if len(values) != 1 or not re.fullmatch(re.escape(version.removesuffix('SNAPSHOT')) + r'[0-9]{8}\.[0-9]{6}-[0-9]+', values[0]):
                raise ValueError(f'{artifact}: missing or invalid snapshot version for .{ext}: {values}')
            resolved = values[0]
        if files != {f'{artifact}-{resolved}.{ext}'}:
            raise ValueError(f'{artifact}: tracked {sorted(files)}, expected {resolved}.{ext} from {source}')
        print(f'com.ultikits:{artifact}:{ext}:{version} -> {resolved} ({source})')


if __name__ == '__main__':
    try:
        for artifact_id in ('UltiTools-API', 'ultitools-testkit'):
            check(Path(sys.argv[1]), artifact_id, sys.argv[2])
    except (OSError, ET.ParseError, ValueError) as exc:
        sys.exit(str(exc))
