#!/usr/bin/env bash
# Forget which remote repository each cached third-party artifact came from.
# Maven checks a recorded origin that the current build cannot use, such as papermc for a plugin dependency,
# by contacting Central again. Artifacts without a record are used as they are.
# UltiKits artifacts keep their records. Do not use this where a check relies on the origin of a download.
set -euo pipefail
repository=$1
if [[ ! -d "$repository" ]]; then
  echo "No restored Maven repository at $repository"
  exit 0
fi
# -delete disables -prune, so exclude the group by path.
count=$(find "$repository" -type f -name _remote.repositories ! -path "$repository/com/ultikits/*" -print -delete | wc -l)
echo "Cleared $((count)) origin records from $repository"
