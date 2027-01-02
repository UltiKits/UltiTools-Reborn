#!/usr/bin/env bash
# The framework manifest selects the required release projects before any publisher can write.
set -euo pipefail

INPUTS="$RUNNER_TEMP/retained-inputs"
HELPER="$GITHUB_WORKSPACE/.github/scripts/release_artifacts.py"
FRAMEWORK_MANIFEST="UltiTools-API-$VERSION-release-manifest.json"
mkdir "$INPUTS" || { echo "Expected a new retained-inputs directory: $INPUTS" >&2; exit 1; }
mkdir "$INPUTS/UltiTools-API"
gh release download "$GITHUB_REF_NAME" --dir "$INPUTS/UltiTools-API" --pattern "$FRAMEWORK_MANIFEST" </dev/null
python3 -I "$HELPER" plan --source-checkout "$GITHUB_WORKSPACE" --source-head "$GITHUB_SHA" \
    --version "$VERSION" --framework-manifest "$INPUTS/UltiTools-API/$FRAMEWORK_MANIFEST" > "$INPUTS/plan.tsv"

while IFS=$'\t' read -r POM _ ARTIFACT_ID MANIFEST GITHUB_ID; do
    FOLDER="$INPUTS/$ARTIFACT_ID"
    BASE="${MANIFEST%-release-manifest.json}"
    mkdir -p "$FOLDER"
    ASSETS=(--pattern "$BASE.jar" --pattern "$BASE.pom"
            --pattern "$BASE-sources.jar" --pattern "$BASE-javadoc.jar")
    if [ "$GITHUB_ID" != - ]; then
        ASSETS+=(--pattern "$BASE-github-packages.pom" --pattern 'ultitools-dialog-*.zip'
                 --pattern "demo-module-$VERSION.jar")
    else
        ASSETS+=(--pattern "$MANIFEST")
    fi
    gh release download "$GITHUB_REF_NAME" --dir "$FOLDER" "${ASSETS[@]}" </dev/null
    python3 -I "$HELPER" validate --pom "$POM" --manifest "$FOLDER/$MANIFEST" \
        --source-checkout "$GITHUB_WORKSPACE" --expected-source-head "$GITHUB_SHA" --tag "$GITHUB_REF_NAME"
done < "$INPUTS/plan.tsv"

printf 'inputs=%s\n' "$INPUTS" >> "$GITHUB_OUTPUT"
