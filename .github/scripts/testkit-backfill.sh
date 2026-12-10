#!/usr/bin/env bash
# Sourced by release.sh after parsing. REPO_ROOT is the tagged source checkout;
# SCRIPT_DIR is the checkout that provides the current release tooling.

backfill_check_tag() {
    local status local_tag local_commit listing sha ref remote_tag='' remote_commit=''
    status=$(git status --porcelain --untracked-files=normal --ignore-submodules=none) \
        || die "Could not inspect the backfill checkout."
    [[ -z "$status" ]] || die "Test kit backfill requires a clean checkout of $TAG."
    [[ $(git rev-parse --verify HEAD) == "$LOCAL_SHA" ]] || die "HEAD moved during the backfill."
    local_tag=$(git rev-parse --verify "refs/tags/$TAG") || die "Missing local tag $TAG."
    local_commit=$(git rev-parse --verify "refs/tags/$TAG^{commit}") || die "$TAG must name a commit."
    [[ "$local_commit" == "$LOCAL_SHA" ]] || die "HEAD must be exactly at $TAG."

    listing=$(git ls-remote --tags origin "refs/tags/$TAG" "refs/tags/$TAG^{}") \
        || die "Could not read $TAG from origin."
    while read -r sha ref; do
        case "$ref" in
            "refs/tags/$TAG") remote_tag=$sha ;;
            "refs/tags/$TAG^{}") remote_commit=$sha ;;
        esac
    done <<< "$listing"
    [[ "$remote_tag" == "$local_tag" && "${remote_commit:-$remote_tag}" == "$LOCAL_SHA" ]] \
        || die "$TAG is missing or does not match the checkout on origin."
}

backfill_check_repository() {
    helper backfill-state --version "$VERSION" \
        || die "Maven Central is not ready for the test kit backfill of $VERSION."
}

backfill_prepare() {
    local alignment='.github/scripts/check-testkit-version.sh'
    local settings="$WORK_DIR/build-settings.xml"
    local -a retain=(--retain-dir "$RETAIN_DIR")
    if [[ "$DRY_RUN" == 1 ]]; then
        retain=(--dry-run)
    fi

    [[ -f testkit/pom.xml && -f "$alignment" ]] \
        || die "$TAG must contain the test kit sources and their dependency alignment check."
    helper plan --source-checkout "$REPO_ROOT" --source-head "$LOCAL_SHA" --version "$VERSION" >/dev/null \
        || die "The framework and test kit POMs on $TAG must both match $VERSION."
    bash "$alignment" || die "The tagged test kit dependency is not aligned with the published framework."
    command -v mvn >/dev/null || die "mvn not found."

    # Do not use a local same-version install or a user/system mirror for the framework dependency.
    # The standalone kit build also reads ../pom.xml to generate its Paper target.
    printf '<settings/>\n' > "$settings" || die "Could not create isolated Maven settings."
    note "Building the test kit from $TAG against the published framework."
    backfill_check_tag
    require_maven_jdk_25
    env -u MAVEN_ARGS mvn -B -gs "$settings" -s "$settings" -f testkit/pom.xml \
        "-Dmaven.repo.local=$WORK_DIR/build-maven-repo" clean verify \
        org.apache.maven.plugins:maven-source-plugin:3.4.0:jar-no-fork \
        org.apache.maven.plugins:maven-javadoc-plugin:3.12.0:jar </dev/null \
        || die "The test kit build failed."
    check_build_checkout
    helper retain --backfill --pom testkit/pom.xml --source-checkout "$REPO_ROOT" \
        --source-head "$LOCAL_SHA" --version "$VERSION" "${retain[@]}" \
        || die "The test kit build output was refused."
    note "No artifacts were published."
}

backfill_validate_authority() {
    helper validate --pom testkit/pom.xml --manifest "$1" --source-checkout "$REPO_ROOT" \
        --expected-source-head "$LOCAL_SHA" --tag "$TAG" --authority-receipt "$AUTHORITY_RECEIPT" \
        --testkit-backfill || die "The retained test kit or its Central-only authority was refused."
}

backfill_sign_copy() {
    local inputs=$1 staged_manifest=$2 base=$3 fingerprint=$4 suffix
    mkdir -m 700 "$inputs" || die "Could not create private signing inputs."
    cp -- "$MANIFEST" "$staged_manifest" || die "Could not copy the retained manifest."
    for suffix in .pom .jar -sources.jar -javadoc.jar; do
        cp -- "${MANIFEST%/*}/$base$suffix" "$inputs/" || die "Could not copy retained $base$suffix."
    done
    # Validate the bytes we actually sign, not just the original files that were presented for approval.
    backfill_validate_authority "$staged_manifest"
    for suffix in .pom .jar -sources.jar -javadoc.jar; do
        gpg --batch --local-user "$fingerprint" --pinentry-mode loopback --passphrase-fd 0 --armor --detach-sign \
            --output "$inputs/$base$suffix.asc" "$inputs/$base$suffix" <<< "${MAVEN_GPG_PASSPHRASE:-}" \
            || die "Could not sign retained $base$suffix."
    done
}

backfill_upload() {
    local staged_manifest=$1 fingerprint=$2 artifact=ultitools-testkit
    local maven_info maven_home fields key value published
    local PROJECT_POM='' HELPER_JAR='' PROPERTIES='' STAGING_DIR='' DEFERRED_DIR='' OUTPUT_DIR=''
    local SIGNER_FINGERPRINT=''
    local -a finish_args=()
    maven_info=$(env -u MAVEN_ARGS mvn -B -v) || die "Could not determine the active Maven installation."
    maven_home=$(printf '%s\n' "$maven_info" | sed -n 's/^Maven home: //p')
    [[ -n "$maven_home" ]] || die "Maven did not report its installation directory."
    local -a source=(--pom testkit/pom.xml --manifest "$staged_manifest" --source-checkout "$REPO_ROOT"
                     --expected-source-head "$LOCAL_SHA" --tag "$TAG")
    fields=$(helper central-inputs "${source[@]}" --testkit-backfill --authority-receipt "$AUTHORITY_RECEIPT" \
        --maven-home "$maven_home" \
        --work-dir "$WORK_DIR/registrar" --scratch-dir "$WORK_DIR/publisher" --shell) \
        || die "Could not prepare the retained-artifact registrar."
    while IFS='=' read -r key value; do
        case "$key" in
            PROJECT_POM|HELPER_JAR|PROPERTIES|STAGING_DIR|DEFERRED_DIR|OUTPUT_DIR|SIGNER_FINGERPRINT)
                printf -v "$key" '%s' "$value" ;;
        esac
    done <<< "$fields"
    [[ -n "$PROJECT_POM" && -n "$HELPER_JAR" && -n "$PROPERTIES" && -n "$STAGING_DIR" &&
        -n "$DEFERRED_DIR" && -n "$OUTPUT_DIR" ]] || die "Incomplete retained-artifact registrar output."
    [[ "$SIGNER_FINGERPRINT" == "$fingerprint" ]] || die "The signature fingerprint does not match MAVEN_GPG_KEY_FINGERPRINT."

    local -a recheck=(--pom testkit/pom.xml --manifest "$staged_manifest" --properties "$PROPERTIES")
    helper central-recheck "${recheck[@]}" || die "The staged inputs changed before upload."
    backfill_check_tag
    backfill_check_repository
    # The public replica can still return 404 after the Portal has published the coordinate.
    published=$(python3 -I "$SCRIPT_DIR/central_portal.py" published com.ultikits "$artifact" "$VERSION") \
        || die "Could not confirm the test kit publication status in the Central Portal."
    [[ "$published" != true ]] || die "The test kit $VERSION is already published according to the Central Portal."
    [[ "$published" == false ]] || die "Unexpected Central Portal publication status."

    if ! ( set -o pipefail; cd "$WORK_DIR" &&
        env -u MAVEN_ARGS mvn -B -f "$PROJECT_POM" \
            "-Dmaven.ext.class.path=$HELPER_JAR" "-DretainedArtifacts.properties=$PROPERTIES" \
            "-DstagingDirectory=$STAGING_DIR" "-DdeferredDirectory=$DEFERRED_DIR" "-DoutputDirectory=$OUTPUT_DIR" \
            org.sonatype.central:central-publishing-maven-plugin:0.9.0:publish \
            -DpublishingServerId=ultikits-sonatype -DautoPublish=false -DwaitUntil=uploaded -Dstyle.color=never \
            -Dchecksums=all </dev/null 2>&1 | tee "$WORK_DIR/central-$artifact.log" ); then
        finish_args=(--upload-failed)
    fi
    python3 -I "$SCRIPT_DIR/central_portal.py" finish --logs "$WORK_DIR" --wait-seconds 3600 \
        ${finish_args[@]+"${finish_args[@]}"} "$artifact" || die "Test kit publication was not confirmed; inspect the Central Portal."
    helper central-recheck "${recheck[@]}" || die "Staged inputs failed readback after publication."
    note "Published com.ultikits:$artifact:$VERSION to Maven Central only."
}

backfill_publish() {
    local base="ultitools-testkit-$VERSION" inputs="$WORK_DIR/retained"
    local staged_manifest="$inputs/$base-release-manifest.json"
    local fingerprint="${MAVEN_GPG_KEY_FINGERPRINT:-}"
    backfill_validate_authority "$MANIFEST"
    if [[ "$DRY_RUN" == 1 ]]; then
        note "Dry run: retained bytes and authority validated; no signing or upload attempted."
        return
    fi
    [[ "$fingerprint" =~ ^([0-9a-fA-F]{40}|[0-9a-fA-F]{64})$ ]] \
        || die "Set MAVEN_GPG_KEY_FINGERPRINT to the full primary release key fingerprint."
    fingerprint=$(printf '%s' "$fingerprint" | tr '[:lower:]' '[:upper:]')
    confirm
    backfill_sign_copy "$inputs" "$staged_manifest" "$base" "$fingerprint"
    backfill_upload "$staged_manifest" "$fingerprint"
}

run_testkit_backfill() {
    cd "$REPO_ROOT" || die "Cannot enter the backfill source checkout."
    local LOCAL_SHA
    LOCAL_SHA=$(git rev-parse --verify HEAD) || die "Could not resolve the backfill source HEAD."
    note "Test kit backfill: com.ultikits:ultitools-testkit:$VERSION from $TAG (Maven Central only)."
    backfill_check_tag
    acquire_lock
    backfill_check_repository
    if [[ "$MODE" == publish ]]; then
        backfill_publish
    else
        backfill_prepare
    fi
}
