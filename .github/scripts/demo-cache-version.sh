#!/usr/bin/env bash
set -eu
version=$(awk '{gsub(/\033\[[0-9;]*m/, "")} $1 == "Apache" && $2 == "Maven" && $3 ~ /^[0-9]/ {print $3; exit}' <<< "$1")
if [[ -z "$version" ]]; then
  echo "Could not read the Apache Maven version from mvn -v" >&2
  exit 1
fi
echo "version=$version" >> "$GITHUB_OUTPUT"
