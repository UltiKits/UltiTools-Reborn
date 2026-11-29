#!/usr/bin/env bash
# Download the exact expected release assets, then verify both manifests before a publisher can write.
set -euo pipefail

INPUTS="$RUNNER_TEMP/retained-inputs"
HELPER="$GITHUB_WORKSPACE/.github/scripts/release_artifacts.py"
mkdir "$INPUTS"
python3 -I "$HELPER" plan --source-checkout "$GITHUB_WORKSPACE" \
    --source-head "$GITHUB_SHA" --version "$VERSION" > "$INPUTS/plan.tsv"

while IFS=$'\t' read -r POM GROUP_ID ARTIFACT_ID MANIFEST GITHUB_ID; do
    FOLDER="$INPUTS/$ARTIFACT_ID"
    BASE="${MANIFEST%-release-manifest.json}"
    mkdir "$FOLDER"
    ASSETS=(--pattern "$MANIFEST" --pattern "$BASE.jar" --pattern "$BASE.pom"
            --pattern "$BASE-sources.jar" --pattern "$BASE-javadoc.jar")
    if [ "$GITHUB_ID" != - ]; then
        ASSETS+=(--pattern "$BASE-github-packages.pom")
    fi
    gh release download "$GITHUB_REF_NAME" --dir "$FOLDER" "${ASSETS[@]}"
    python3 -I "$HELPER" validate --pom "$POM" --manifest "$FOLDER/$MANIFEST" \
        --source-checkout "$GITHUB_WORKSPACE" --expected-source-head "$GITHUB_SHA" --tag "$GITHUB_REF_NAME"
done < "$INPUTS/plan.tsv"

printf 'inputs=%s\n' "$INPUTS" >> "$GITHUB_OUTPUT"
