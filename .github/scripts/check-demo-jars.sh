#!/usr/bin/env bash
set -eu
group="$RUNNER_TEMP/m2/com/ultikits"
version=$(python3 -I -c 'import xml.etree.ElementTree as ET; print(ET.parse("pom.xml").getroot().findtext("{*}version"))')
for artifact in UltiTools-API ultitools-testkit; do
  target=target
  if [[ "$artifact" == ultitools-testkit ]]; then target=testkit/target; fi
  jar="$artifact-$version.jar"
  cmp "$target/$jar" "$group/$artifact/$version/$jar"
  snapshot=$(find "$group/$artifact" -regextype posix-extended -type f \
    -regex ".*/$artifact-.+-[0-9]{8}\.[0-9]{6}-[0-9]+(-[^/]*)?\.jar" -print -quit)
  if [[ -n "$snapshot" ]]; then
    echo "Unexpected downloaded snapshot: $snapshot" >&2
    exit 1
  fi
done
