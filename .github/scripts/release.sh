#!/usr/bin/env bash
#
# BEGIN USAGE
# Release entrypoint for UltiTools-API. Run locally. It builds a release candidate once,
# keeps the exact bytes it built, and later publishes those same bytes after independent
# acceptance, without building again.
#
# WARNING: --prerelease only labels the GitHub release. It does not prevent
# permanent Maven Central publication when enabled; published coordinates cannot be overwritten or deleted.
#
# After publication (publish-packages.yml, triggered by the published release):
# - GitHub Packages: an interrupted deploy can leave a partial package version. The job then fails
#   closed on every re-run ("unexpected GitHub Packages state") and never overwrites it. Recovery is
#   manual: delete that package version (com.ultikits:ultitools-api) in the repository's Packages
#   settings, then re-run the failed job; it deploys the retained bytes again.
# - Maven Central: the job re-checks its local inputs, not what repo1.maven.org serves; Central can
#   take a while to sync. Read each coordinate back by hand until it reports STATE=identical:
#     python3 -I .github/scripts/release_artifacts.py repository-state \
#       --manifest <retained manifest> --base-url https://repo1.maven.org/maven2
#
# Usage:
#   .github/scripts/release.sh --prepare <new-retention-dir> [--branch <name>] [--framework-only <reason>]
#   .github/scripts/release.sh --publish-approved <manifest> --authority-receipt <file> \
#       --uat-receipt <file> [--notes <text> | --notes-file <path>] [--prerelease] [--yes] [--dry-run]
#   .github/scripts/release.sh --dry-run [--branch <name>] [--framework-only <reason>]
#   .github/scripts/release.sh --testkit-backfill <version> --prepare <new-retention-dir>
#   .github/scripts/release.sh --testkit-backfill <version> --publish-approved <testkit-manifest> \
#       --authority-receipt <file> [--dry-run] [--yes]
#
#   --prepare <dir>           Build the framework and the standalone test kit once with tests.
#                             Before building, reject stale or pre-release references in either README,
#                             stale versioned links in src/main/agent-docs, and
#                             placeholders or misordered sections in compatibility/X.Y.md.
#                             CI allows X.Y.0-SNAPSHOT to start without a compatibility entry.
#                             Add the page compatibility/X.Y.md and its section order
#                             in compatibility/section-order.json in the same commit.
#                             Before the first --prepare, both must be present and match.
#                             Retain both JARs, publication POMs, sources and javadoc JARs, plus
#                             the framework's GitHub Packages POM, in a new directory with one
#                             public manifest per project. Creates no tag and no release.
#   --framework-only <reason> Explicitly skip building, retaining and publishing the test kit.
#                             Both READMEs must still use this release's version for test kit
#                             coordinates. The artifact is unavailable until the backfill.
#                             Give a short public reason (1-240 printable characters); it is saved
#                             in the framework manifest, with test kit backfill marked pending.
#   --publish-approved <file> Pass the framework manifest; the matching test kit manifest must
#                             sit beside it unless the framework manifest records an explicit skip. Publish only the retained files. Requires the
#                             receipts below, re-checks source, remote, version, tag and bytes,
#                             and never runs Maven. Requires codex-review or opus-review (or both).
#                             Only blocked UAT rows exactly listed in the authority scope's
#                             accepted_blocked_uat_rows are allowed; all independence checks still apply.
#   --authority-receipt <f>   The human decision for the exact retained manifest(s). The existing scope
#                             names the framework; scope.testkit holds its manifest_sha256 and
#                             artifacts (bytes, filename, sha256 in manifest order). The test kit
#                             goes to Maven Central only, not GitHub Packages. Omit scope.testkit
#                             for a framework-only release and include the standalone sentence
#                             "Test kit not published." in the approval question. Do not quote,
#                             qualify or contradict that exclusion. The approved manifest still binds the skip record.
#   --uat-receipt <f>         The gates record whose UAT accepted the retained framework JAR.
#   --dry-run                 Alone: run the checks and builds without retaining or publishing. With
#                             --publish-approved: run every re-check, create nothing.
#                             Dry-run output is not acceptance evidence.
#
#   Test kit backfill checklist (Maven Central only; no tag, GitHub Release or GitHub Packages writes):
#   1. In a clean separate checkout at the existing remote tag v<version>, run the backfill prepare
#      command above. If needed, invoke this script by absolute path from a current tooling checkout.
#      The tag must contain aligned test kit source and the framework JAR and POM must be on Central.
#      If the tag's testkit/pom.xml declares org.codehaus.mojo:flatten-maven-plugin under
#      build/plugins with literal pomElements/repositories=remove, retain the build's flattened POM.
#      Older tags without that declaration retain the exact source POM bytes.
#   2. Review the retained kit files and obtain explicit authority for those bytes. Use an observed
#      phase21-authority/1 receipt with action testkit-backfill, the same manifest/response binding as
#      normal publication, destinations ["MavenCentral"] and allowed_actions ["central-publish"].
#      No framework UAT receipt or release notes are used for backfill.
#   3. Pass the kit manifest and receipt to the backfill publish command with --dry-run. Only with
#      explicit approval, run again without --dry-run using Maven 3.9.16 on JDK 25. Configure the
#      Central credentials under server ID ultikits-sonatype in Maven settings. Use the release key
#      identified by MAVEN_GPG_KEY_FINGERPRINT and supply MAVEN_GPG_PASSPHRASE for a protected key.
#      Read back the test kit manifest's coordinate as above.
#
#   Compatibility baseline reset: 7.0.0 alone may use japicmp.skip=true and does not compare
#   against 6.x. Every later candidate must enable japicmp with a released baseline >=7.0.0;
#   the normal clean verify enforces this through tests and the registry generator.
#   The transition to 7.1.0-SNAPSHOT restored japicmp with japicmp.skip=false and
#   japicmp.baseline.version=7.0.0, comparing against the release from Maven Central.
#   Once Maven Central serves a new release, advance japicmp.baseline.version to that release
#   and retire exclusions that are no longer needed.
#
#   --prerelease              Mark the release as a prerelease.
#   --notes <text>            Release notes.
#   --notes-file <path>       Read release notes from a file.
#   --branch <name>           Release branch (default main).
#   --yes                     Skip the interactive confirmation.
#   -h, --help                Show this help.
# END USAGE
#
# 发布入口。在本机跑：--prepare 只构建一次并保留当次产物，独立验收之后
# --publish-approved 发布同一份字节，不再重新构建。
#
# 为什么是本地脚本而不是 workflow：发布是低频、需要人在环判断的动作
# （changelog 措辞、要不要 prerelease、文档站同不同步发）。仓库里曾经有一个
# 更完整的 workflow_dispatch 发布流程，正因为「填表单」比敲命令难用，
# 一次都没被跑过——一份写得对但没人走的流程，比没有它更危险，它会持续
# 制造「已经有门禁了」的错觉。见 issue #230 / #231。
#
# Why the handoff exists: the accepted artifact must be the published artifact. A release that
# rebuilds after acceptance publishes bytes nobody tested, because ZIP timestamps make a
# semantically identical rebuild hash differently. So the build happens once, in --prepare;
# independent UAT and the human decision judge those retained bytes; --publish-approved
# uploads exactly those files. Running the script with no mode no longer builds and
# publishes in one step.
#
# 校验必须在打 tag 之前。tag 一旦推上去，release 一旦建出来，
# publish-packages.yml 就会被触发并往 Maven Central 推——Central 不允许
# 覆盖或删除已发布的坐标，那一步是不可撤销的。
#
set -euo pipefail

MODE=""
DRY_RUN=0
PRERELEASE=0
ASSUME_YES=0
NOTES=""
NOTES_FILE=""
RELEASE_BRANCH="main"
RETAIN_DIR=""
MANIFEST=""
AUTHORITY_RECEIPT=""
UAT_RECEIPT=""
FRAMEWORK_ONLY_REASON=""
TESTKIT_BACKFILL=""
FRAMEWORK_ONLY=0
RETAIN_MODE=(--release-set)
BRANCH_GIVEN=0

framework_only_banner() {
    if [ "$FRAMEWORK_ONLY" = 1 ]; then
        echo "FRAMEWORK ONLY: This release does NOT publish the test kit."
    fi
}

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
HELPER="${SCRIPT_DIR}/release_artifacts.py"

usage() {
    sed -n '/^# BEGIN USAGE$/,/^# END USAGE$/p' "${SCRIPT_DIR}/release.sh" | sed '1d;$d;s/^# \{0,1\}//'
}

die() { echo "❌ $*" >&2; exit 1; }
note() { echo "   $*"; }

# Resolve a caller-supplied path before the script changes directory.
abspath() {
    case "$1" in
        /*) printf '%s' "$1" ;;
        *)  printf '%s/%s' "$PWD" "$1" ;;
    esac
}

set_mode() {
    if [ -n "$MODE" ] && [ "$MODE" != "$1" ]; then
        echo "--prepare and --publish-approved are separate steps; pass only one." >&2
        exit 2
    fi
    MODE="$1"
}

need_value() {
    if [ $# -lt 2 ] || [ -z "$2" ]; then
        echo "$1 needs a value." >&2
        exit 2
    fi
}

while [ $# -gt 0 ]; do
    case "$1" in
        --prepare)           need_value "$@"; set_mode prepare; RETAIN_DIR="$(abspath "$2")"; shift 2 ;;
        --publish-approved)  need_value "$@"; set_mode publish; MANIFEST="$(abspath "$2")"; shift 2 ;;
        --authority-receipt) need_value "$@"; AUTHORITY_RECEIPT="$(abspath "$2")"; shift 2 ;;
        --uat-receipt)       need_value "$@"; UAT_RECEIPT="$(abspath "$2")"; shift 2 ;;
        --framework-only)
            [ "$#" -ge 2 ] || die "--framework-only requires a short reason (1-240 printable characters)."
            [ "$FRAMEWORK_ONLY" = 0 ] || die "Pass --framework-only only once."
            FRAMEWORK_ONLY=1; FRAMEWORK_ONLY_REASON="$2"; shift 2 ;;
        --testkit-backfill) need_value "$@"; TESTKIT_BACKFILL="$2"; shift 2 ;;
        --dry-run)    DRY_RUN=1; shift ;;
        --prerelease) PRERELEASE=1; shift ;;
        --yes|-y)     ASSUME_YES=1; shift ;;
        --notes)      need_value "$@"; NOTES="$2"; shift 2 ;;
        --notes-file) need_value "$@"; NOTES_FILE="$(abspath "$2")"; shift 2 ;;
        --branch)     need_value "$@"; RELEASE_BRANCH="$2"; BRANCH_GIVEN=1; shift 2 ;;
        -h|--help)    usage; exit 0 ;;
        *)            echo "Unknown argument: $1" >&2; usage >&2; exit 2 ;;
    esac
done

if [ -z "$MODE" ] && [ "$DRY_RUN" != 1 ]; then
    cat >&2 <<'EOF'
❌ release.sh no longer builds and publishes in one step.
   1. --prepare <new-dir>        build once and retain the exact files (no tag, no release)
   2. hand the retained files and manifest to independent acceptance
   3. --publish-approved <manifest> --authority-receipt <file> --uat-receipt <file>
EOF
    exit 2
fi
if [ "$MODE" = prepare ]; then
    [ "$DRY_RUN" != 1 ] || { echo "--prepare never publishes; --dry-run adds nothing to it." >&2; exit 2; }
    if [ -n "$AUTHORITY_RECEIPT$UAT_RECEIPT" ]; then
        echo "Receipts belong to --publish-approved, not --prepare." >&2
        exit 2
    fi
fi
if [ -n "$TESTKIT_BACKFILL" ]; then
    if [[ "$FRAMEWORK_ONLY" != 0 || "$BRANCH_GIVEN" != 0 || "$PRERELEASE" != 0 || -n "$NOTES$NOTES_FILE$UAT_RECEIPT" ]]; then
        die "Backfill cannot use framework release options."
    fi
    if [ "$MODE" = publish ] && [ -z "$AUTHORITY_RECEIPT" ]; then
        die "Backfill publish needs --authority-receipt."
    fi
elif [ "$MODE" = publish ] && { [ -z "$AUTHORITY_RECEIPT" ] || [ -z "$UAT_RECEIPT" ]; }; then
    echo "--publish-approved needs both --authority-receipt and --uat-receipt." >&2
    exit 2
fi

command -v python3 >/dev/null 2>&1 || die "python3 not found."
[ -f "$HELPER" ] || die "Missing ${HELPER}."
helper() { python3 -I "$HELPER" "$@"; }

if [ "$FRAMEWORK_ONLY" = 1 ]; then
    [ "$MODE" != publish ] || die "Select framework-only during prepare, not publish."
    helper check-skip-reason --reason="$FRAMEWORK_ONLY_REASON" || exit 1
    RETAIN_MODE+=(--framework-only "$FRAMEWORK_ONLY_REASON")
    framework_only_banner
fi

if [ -n "$TESTKIT_BACKFILL" ] || [ "$MODE" = publish ]; then
    REPO_ROOT="$(git rev-parse --show-toplevel 2>/dev/null)" || die "Not inside a git repository."
else
    REPO_ROOT="$(git -C "$SCRIPT_DIR/../.." rev-parse --show-toplevel 2>/dev/null)" \
        || die "The release script is not inside a git checkout."
fi
cd "$REPO_ROOT"

WORK_DIR="$(mktemp -d)"
LOCK_DIR=""
LOCK_HELD=0
cleanup() {
    rm -rf "$WORK_DIR"
    if [ "$LOCK_HELD" = 1 ]; then
        rm -rf "$LOCK_DIR"
    fi
}
trap cleanup EXIT

# One release operation per repository and version at a time. mkdir is atomic, so two local
# runs cannot both take the lock; the lock lives in the git common directory, so every
# worktree of this repository shares it. It does not coordinate separate machines: that is
# what the remote recheck immediately before every write is for.
acquire_lock() {
    local common
    common="$(cd "$(git rev-parse --git-common-dir)" && pwd)"
    LOCK_DIR="${common}/ultitools-release-${VERSION}.lock"
    if ! mkdir "$LOCK_DIR" 2>/dev/null; then
        die "Another release operation for ${VERSION} is in progress (${LOCK_DIR}).
        If no such run exists, remove that directory and start again."
    fi
    LOCK_HELD=1
    printf 'pid %s\nstarted %s\n' "$$" "$(date -u +%Y-%m-%dT%H:%M:%SZ)" > "${LOCK_DIR}/owner"
}

# ---------------------------------------------------------------- environment

if [ "$MODE" != publish ]; then
    command -v mvn >/dev/null 2>&1 || die "mvn not found."
fi

if [ -z "$TESTKIT_BACKFILL" ]; then
    if [ "$MODE" = publish ] && [ "$(helper framework-mode --manifest "$MANIFEST" 2>/dev/null)" = framework-only ]; then
        FRAMEWORK_ONLY=1
        framework_only_banner
    fi
    command -v gh >/dev/null 2>&1 || die "gh (GitHub CLI) not found."
    gh auth status >/dev/null 2>&1 || die "gh is not logged in; run gh auth login first."
fi

# Every gh call names origin's GitHub repository explicitly. Without --repo, gh uses its own default
# repository (gh repo set-default), which may be a fork while every git check here reads origin.
GH_REPO=""
resolve_gh_repo() {
    local url name
    url="$(git config --get remote.origin.url || true)"
    if [[ "$url" =~ github\.com[:/]([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+)/?$ ]]; then
        name="${BASH_REMATCH[2]}"
        GH_REPO="${BASH_REMATCH[1]}/${name%.git}"
    else
        die "origin (${url:-unset}) is not a GitHub repository URL; the release could not name its repository."
    fi
}

# ---------------------------------------------------------------- checkout

check_checkout() {
    if [ -n "$(git status --porcelain --untracked-files=normal)" ]; then
        die "The working tree is not clean. A release must come from a clean tree, otherwise the JAR does not match the commit the tag points at.
$(git status --porcelain --untracked-files=normal)"
    fi
    resolve_gh_repo

    CURRENT_BRANCH="$(git rev-parse --abbrev-ref HEAD)"
    if [ "$CURRENT_BRANCH" != "$RELEASE_BRANCH" ]; then
        die "On ${CURRENT_BRANCH}, but the release branch is ${RELEASE_BRANCH}.
        Every release so far targeted main. To release from another branch, pass --branch ${CURRENT_BRANCH}."
    fi

    git fetch --quiet origin "$RELEASE_BRANCH" --tags
    LOCAL_SHA="$(git rev-parse HEAD)"
    REMOTE_SHA="$(git rev-parse "origin/${RELEASE_BRANCH}")"
    if [ "$LOCAL_SHA" != "$REMOTE_SHA" ]; then
        die "Local ${RELEASE_BRANCH} and origin/${RELEASE_BRANCH} differ.
        local ${LOCAL_SHA:0:12} / remote ${REMOTE_SHA:0:12}
        The release is created on the remote commit; align both first."
    fi
}

# ---------------------------------------------------------------- version

read_pom_version() {
    echo "▶ Reading the version"
    VERSION="$(mvn -B -q help:evaluate -Dexpression=project.version -DforceStdout 2>/dev/null | tail -1 | tr -d '[:space:]')"
    [ -n "$VERSION" ] || die "Could not read the version from pom.xml."
    note "pom.xml: ${VERSION}"
}

# Explain the development-version case before applying the shared publication rules.
check_formal_version() {
    if [[ "$VERSION" == *SNAPSHOT* ]]; then
        die "The version is ${VERSION}, still a SNAPSHOT.
        Change pom.xml's <version> to the formal version before releasing.
        A -SNAPSHOT in pom.xml means work toward the next version, not that a release is due."
    fi
    helper check-version --version="$VERSION" || exit 1
    TAG="v${VERSION}"
}

# ---------------------------------------------------------------- tag collision

query_release() {
    local prefix="$1" status error
    if gh release view "$TAG" --repo "$GH_REPO" --json tagName,targetCommitish,isDraft,assets \
        > "${prefix}.json" 2> "${prefix}.error"; then
        return 0
    else
        status=$?
    fi
    error="$(<"${prefix}.error")"
    # gh uses exit 1 for many errors; only its complete not-found diagnostic means absence.
    if [ "$status" = 1 ] && [ "$error" = "release not found" ]; then
        return 1
    fi
    die "Could not inspect release ${TAG} (gh exit ${status}): ${error}. Stopped without further release changes."
}

# 三道查，覆盖面不同：
#   本地 tag —— 上面的 git fetch --tags 已经把远端 tag 拉成本地的了，
#               所以实际命中的基本都是这一条，它同时覆盖了远端已有 tag 的情况。
#   ls-remote —— 兜底。防的是 fetch 没报错但也没更新（比如引用被拒绝）的情形。
#   gh release view —— 覆盖前两条查不到的一类：**草稿 release**。
#               草稿的 tag 还没推上去，git 侧完全看不见它，但正式发布时会撞名。
check_tag_free() {
    if git rev-parse -q --verify "refs/tags/${TAG}" >/dev/null 2>&1; then
        die "Tag ${TAG} already exists locally. Releasing one version twice gives consumers two different artifacts."
    fi
    if git ls-remote --exit-code --tags origin "refs/tags/${TAG}" >/dev/null 2>&1; then
        die "Tag ${TAG} already exists on the remote."
    fi
    if query_release "${WORK_DIR}/tag-check"; then
        die "A GitHub release ${TAG} already exists (possibly a draft)."
    fi
    echo "▶ Checks passed: ${TAG} is not taken"
}

# ---------------------------------------------------------------- build

check_release_projects() {
    local options=(--check-readmes --check-compatibility)
    if [ "$FRAMEWORK_ONLY" = 1 ]; then
        options+=(--framework-only)
    else
        bash .github/scripts/check-testkit-version.sh || die "Test kit alignment check failed; nothing was built."
    fi
    helper plan --source-checkout "$REPO_ROOT" --source-head "$LOCAL_SHA" --version "$VERSION" "${options[@]}" >/dev/null \
        || die "Release plan checks failed; nothing was built."
}

check_build_checkout() {
    # Refuse tracked changes and non-ignored untracked files; gitignored files are not inspected.
    if [ -n "$(git status --porcelain --untracked-files=normal)" ]; then
        die "The build changed the working tree; the bytes no longer match ${LOCAL_SHA:0:12}.
$(git status --porcelain --untracked-files=normal)"
    fi
    [ "$(git rev-parse HEAD)" = "$LOCAL_SHA" ] || die "HEAD moved during the build."
}

require_maven_jdk_25() {
    local version_output java_line=$'(^|\n)Java version: ([^,[:space:]]+)'
    if version_output="$(mvn -B -v 2>&1)" && [[ "$version_output" =~ $java_line ]] \
        && [[ "${BASH_REMATCH[2]}" =~ ^25([.+-]|$) ]]; then
        return 0
    fi
    die "Release builds require Maven to run on JDK 25. Set JAVA_HOME to your JDK 25 installation, then check mvn -v.
${version_output}"
}

build_candidate() {
    require_maven_jdk_25
    echo "▶ Verifying and building the framework (mvn -B -Pcentral-publishing clean verify, including tests)"
    mvn -B -Pcentral-publishing clean verify
    check_build_checkout

    # Install only those already-built bytes into a private local repository. An unpublished formal
    # version cannot be resolved from Central, and prepare must not pollute the user's Maven cache with it.
    mvn -B org.apache.maven.plugins:maven-install-plugin:3.1.4:install-file \
        -Dfile="target/UltiTools-API-${VERSION}.jar" -DpomFile=.flattened-pom.xml -DgeneratePom=false \
        -DlocalRepositoryPath="$WORK_DIR/maven-repo"
    # CI has run the demo's tests. They need the test kit, which a framework-only release does not build.
    echo "▶ Building the demo module for the GitHub release"
    mvn -B -f examples/demo-module/pom.xml "-Dmaven.repo.local=$WORK_DIR/maven-repo" "-Dultitools.version=$VERSION" \
        clean process-classes org.apache.maven.plugins:maven-jar-plugin:3.5.1:jar
    check_build_checkout

    [ "$FRAMEWORK_ONLY" = 0 ] || return 0
    echo "▶ Verifying and building the standalone test kit and its attachments"
    mvn -B -f testkit/pom.xml "-Dmaven.repo.local=$WORK_DIR/maven-repo" clean verify \
        org.apache.maven.plugins:maven-source-plugin:3.4.0:jar-no-fork \
        org.apache.maven.plugins:maven-javadoc-plugin:3.12.0:jar
    check_build_checkout
}

# ---------------------------------------------------------------- release notes

resolve_notes() {
    if [ -n "$NOTES_FILE" ]; then
        [ -f "$NOTES_FILE" ] || die "${NOTES_FILE} not found."
        NOTES="$(cat "$NOTES_FILE")"
    fi
    if [ -z "$NOTES" ]; then
        local limit=10
        LAST_TAG="$(git describe --tags --abbrev=0 2>/dev/null || true)"
        # Read one extra subject to detect truncation, without a head pipeline that
        # can cause git to fail with SIGPIPE under pipefail. Keep the existing limits.
        if [ -n "$LAST_TAG" ]; then
            limit=50
            NOTES="$(git log "${LAST_TAG}..HEAD" -n "$((limit + 1))" --pretty=format:'- %s (%h)')"
        else
            NOTES="$(git log --pretty=format:'- %s (%h)' -n "$((limit + 1))")"
        fi
        if [ "$(printf '%s\n' "$NOTES" | wc -l)" -gt "$limit" ]; then
            NOTES="${NOTES%$'\n'*}"
            NOTES+=$'\n\n'"Release notes truncated to the most recent ${limit} commits; use --notes-file for complete release notes."
        fi
    fi
}

confirm() {
    if [ "$ASSUME_YES" != 1 ]; then
        if [ "$FRAMEWORK_ONLY" = 1 ]; then
            printf 'Test kit not published. '
        fi
        printf 'Type the version %s to confirm publication: ' "$VERSION"
        read -r CONFIRM
        [ "$CONFIRM" = "$VERSION" ] || die "Not confirmed; aborted."
    fi
}

if [ -n "$TESTKIT_BACKFILL" ]; then
    VERSION="$TESTKIT_BACKFILL"
    check_formal_version
    # shellcheck source=.github/scripts/testkit-backfill.sh
    source "$SCRIPT_DIR/testkit-backfill.sh"
    run_testkit_backfill
    exit
fi

# ================================================================ --dry-run alone

if [ -z "$MODE" ]; then
    check_checkout
    read_pom_version
    check_formal_version
    check_tag_free
    check_release_projects
    build_candidate

    echo
    echo "  version    ${VERSION}"
    echo "  tag        ${TAG}"
    echo "  branch     ${RELEASE_BRANCH} @ ${LOCAL_SHA:0:12}"
    echo "  retained payloads (role, basename):"
    helper retain "${RETAIN_MODE[@]}" --dry-run --source-checkout "$REPO_ROOT" --source-head "$LOCAL_SHA" \
        --version "$VERSION" || die "The build output was refused; nothing is publishable."
    echo
    echo "✅ Dry run: every check passed; no release was created."
    echo "   Dry-run output is not acceptance evidence: these bytes are not retained, and a"
    echo "   rebuild hashes differently. Use --prepare to produce the candidate for UAT."
    framework_only_banner
    exit 0
fi

# ================================================================ --prepare

if [ "$MODE" = prepare ]; then
    if [ -e "$RETAIN_DIR" ] || [ -L "$RETAIN_DIR" ]; then
        die "${RETAIN_DIR} already exists; --prepare writes into a new directory only."
    fi
    check_checkout
    read_pom_version
    check_formal_version
    acquire_lock
    check_tag_free
    check_release_projects
    build_candidate

    echo "▶ Retaining the exact build output"
    MANIFEST_PATH="$(helper retain "${RETAIN_MODE[@]}" --source-checkout "$REPO_ROOT" --source-head "$LOCAL_SHA" \
        --version "$VERSION" --retain-dir "$RETAIN_DIR")" || die "The build output was refused; nothing is publishable."
    helper validate --release-set --manifest "$MANIFEST_PATH" --source-checkout "$REPO_ROOT" >/dev/null \
        || die "The retained candidate failed its own re-validation."

    echo
    echo "✅ Prepared ${TAG} from ${LOCAL_SHA}. No tag and no release were created."
    framework_only_banner
    echo "   framework manifest   ${MANIFEST_PATH}"
    if [ "$FRAMEWORK_ONLY" = 1 ]; then
        echo "   Hand the retained framework files and manifest to independent acceptance."
        echo "   The test kit backfill is pending. After the decision, publish exactly these bytes with:"
    else
        echo "   test kit manifest    ${RETAIN_DIR}/ultitools-testkit-${VERSION}-release-manifest.json"
        echo "   Hand the retained files and both manifests to independent acceptance. After the"
        echo "   decision, publish exactly these bytes with:"
    fi
    echo "   .github/scripts/release.sh --publish-approved <manifest> --authority-receipt <file> --uat-receipt <file>"
    exit 0
fi

# ================================================================ --publish-approved

check_checkout

FIELDS="$(helper validate --release-set --manifest "$MANIFEST" --source-checkout "$REPO_ROOT" \
    --authority-receipt "$AUTHORITY_RECEIPT" --uat-receipt "$UAT_RECEIPT" --shell)" \
    || die "The manifest, the retained bytes or the receipts were refused; nothing was published."
while IFS='=' read -r key value; do
    case "$key" in
        VERSION)          VERSION="$value" ;;
        TAG)              TAG="$value" ;;
        SOURCE_HEAD)      SOURCE_HEAD="$value" ;;
        MANIFEST_SHA256)  MANIFEST_SHA256="$value" ;;
        PRIMARY_FILENAME) PRIMARY_FILENAME="$value" ;;
        PRIMARY_BYTES)    PRIMARY_BYTES="$value" ;;
        PRIMARY_SHA256)   PRIMARY_SHA256="$value" ;;
        REPO)             MANIFEST_REPO="$value" ;;
    esac
done <<< "$FIELDS"
[ "${MANIFEST_REPO:-}" = "$GH_REPO" ] || die "The manifest names ${MANIFEST_REPO:-no repository}, but origin is ${GH_REPO}; nothing was published."
ACCEPTED_BLOCKED_UAT_COUNT="$(python3 -I -c 'import json,sys; uat=next(g for g in json.load(open(sys.argv[1]))["gates"] if g["gate"] == "uat"); print(len(uat["blocked_rows"]) if uat["status"] == "blocked" else 0)' "$UAT_RECEIPT")" \
    || die "Could not read the validated blocked UAT row count; nothing was published."
echo "Maintainer-accepted blocked UAT rows: $ACCEPTED_BLOCKED_UAT_COUNT"

if [ "$LOCAL_SHA" != "$SOURCE_HEAD" ] || [ "$REMOTE_SHA" != "$SOURCE_HEAD" ]; then
    die "The accepted source is ${SOURCE_HEAD:0:12}, but ${RELEASE_BRANCH} is local ${LOCAL_SHA:0:12} / remote ${REMOTE_SHA:0:12}.
        The release must point at the accepted source; prepare and accept a new candidate instead."
fi

acquire_lock

# The commit a tag names on the remote, peeled through an annotated tag; empty when absent.
remote_tag_commit() {
    local sha ref listing plain="" peeled=""
    # Captured first, not read through a process substitution: an unreachable remote must
    # stop the run instead of looking like "no such tag".
    listing="$(git ls-remote --tags origin "refs/tags/${TAG}" "refs/tags/${TAG}^{}")" \
        || die "Could not read the remote tags; nothing was published."
    while read -r sha ref; do
        case "$ref" in
            "refs/tags/${TAG}^{}") peeled="$sha" ;;
            "refs/tags/${TAG}")    plain="$sha" ;;
        esac
    done <<< "$listing"
    printf '%s' "${peeled:-$plain}"
}

check_tags_point_at_source() {
    local local_tag remote_tag
    if git rev-parse -q --verify "refs/tags/${TAG}" >/dev/null 2>&1; then
        local_tag="$(git rev-parse "refs/tags/${TAG}^{commit}")"
        [ "$local_tag" = "$SOURCE_HEAD" ] || die "Tag ${TAG} already exists at ${local_tag:0:12}, not at the accepted ${SOURCE_HEAD:0:12}.
        One version never names two sources; nothing was published."
    fi
    remote_tag="$(remote_tag_commit)"
    if [ -n "$remote_tag" ] && [ "$remote_tag" != "$SOURCE_HEAD" ]; then
        die "The remote tag ${TAG} points at ${remote_tag:0:12}, not at the accepted ${SOURCE_HEAD:0:12}; nothing was published."
    fi
}

# Download whatever a release already holds and compare it byte for byte with the manifest.
# Sets RELEASE_EXISTS, COMPARE_STATUS, RELEASE_DRAFT and MISSING.
inspect_release() {
    local dir="$1" stage="${2:-check}" out rc asset_count first_error
    RELEASE_EXISTS=0
    COMPARE_STATUS="absent"
    RELEASE_DRAFT="false"
    MISSING=()
    if ! query_release "$dir"; then
        return 0
    fi
    RELEASE_EXISTS=1
    mkdir "$dir"
    asset_count="$(python3 -I -c 'import json,sys; print(len(json.load(open(sys.argv[1]))["assets"]))' "${dir}.json")" \
        || die "Could not inspect release assets for ${TAG}; stopped without further release changes."
    # Empty drafts legitimately have nothing to download. For listed assets a transport failure
    # is not evidence of missing remote bytes. Retry once, discarding only our partial download.
    if [ "$asset_count" -gt 0 ] && ! gh release download "$TAG" --repo "$GH_REPO" --dir "$dir" >/dev/null 2> "${dir}.error"; then
        first_error="$(<"${dir}.error")"
        echo "Release asset download failed; retrying once with a clean download directory." >&2
        rm -rf -- "$dir"
        mkdir "$dir"
        sleep 1
        gh release download "$TAG" --repo "$GH_REPO" --dir "$dir" >/dev/null 2> "${dir}.error" \
            || die "Could not download release assets for ${TAG} after two attempts; stopped without classifying this inspection or making further release changes.
First attempt: ${first_error}
Retry: $(<"${dir}.error")"
    fi
    if out="$(helper compare --release-set --manifest "$MANIFEST" --remote-dir "$dir" --release-json "${dir}.json" --shell)"; then
        rc=0
    else
        rc=$?
    fi
    if [ "$rc" != 0 ] && [ "$rc" != 3 ]; then
        [ "$stage" != readback ] || die "readback failed: the published ${TAG} differs from the accepted candidate (see the refusals above)."
        die "The existing release ${TAG} does not match the accepted candidate (see the refusals above).
        It is never replaced or clobbered; resolve it by hand. Nothing was published."
    fi
    while IFS='=' read -r key value; do
        case "$key" in
            STATUS)  COMPARE_STATUS="$value" ;;
            DRAFT)   RELEASE_DRAFT="$value" ;;
            MISSING) MISSING+=("$value") ;;
        esac
    done <<< "$out"
}

check_tags_point_at_source
inspect_release "${WORK_DIR}/existing"
resolve_notes

STAGED_LIST="$(helper stage --release-set --manifest "$MANIFEST")" || die "The retained files could not be staged."
STAGED=()
while IFS= read -r line; do
    STAGED+=("$line")
done <<< "$STAGED_LIST"

echo
echo "────────────────────────────────────────────────────────"
echo "  version     ${VERSION}"
echo "  tag         ${TAG} → ${SOURCE_HEAD}"
echo "  prerelease  $([ "$PRERELEASE" = 1 ] && echo yes || echo no)"
echo "  primary     ${PRIMARY_FILENAME} (${PRIMARY_BYTES} bytes, sha256 ${PRIMARY_SHA256})"
echo "  manifest    sha256 ${MANIFEST_SHA256}"
if [ "$FRAMEWORK_ONLY" = 1 ]; then
    echo "  testkit     NOT published (framework-only)"
fi
for path in "${STAGED[@]}"; do
    echo "  asset       $(basename "$path")"
done
echo "────────────────────────────────────────────────────────"
echo

if [ "$RELEASE_EXISTS" = 1 ]; then
    echo "  existing release ${TAG}: ${COMPARE_STATUS}, draft ${RELEASE_DRAFT}, missing ${#MISSING[@]} file(s)"
    echo "  Only identical files are kept; missing ones are uploaded; nothing is replaced."
fi

if [ "$DRY_RUN" = 1 ]; then
    echo "✅ Dry run: every re-check passed; no release was created or changed."
    echo "   Dry-run output is not acceptance evidence."
    framework_only_banner
    exit 0
fi

# Re-check everything a concurrent actor could have changed, right before the first write.
# The checks above ran minutes ago (and a confirmation prompt may sit in between); a local
# lock cannot stop another machine, so the remote itself is asked again.
recheck_before_write() {
    local head
    head="$(git ls-remote origin "refs/heads/${RELEASE_BRANCH}" | cut -f1)"
    if [ "$head" != "$SOURCE_HEAD" ]; then
        die "origin/${RELEASE_BRANCH} moved to ${head:0:12} after the checks; the accepted source is ${SOURCE_HEAD:0:12}.
        Nothing was published."
    fi
    check_tags_point_at_source
    local before="$RELEASE_EXISTS:$COMPARE_STATUS:$RELEASE_DRAFT:${MISSING[*]:-}"
    inspect_release "${WORK_DIR}/recheck"
    if [ "$before" != "$RELEASE_EXISTS:$COMPARE_STATUS:$RELEASE_DRAFT:${MISSING[*]:-}" ]; then
        die "The release ${TAG} changed while this run was checking it; nothing was published. Run again."
    fi
    helper validate --release-set --manifest "$MANIFEST" --source-checkout "$REPO_ROOT" \
        --authority-receipt "$AUTHORITY_RECEIPT" --uat-receipt "$UAT_RECEIPT" >/dev/null \
        || die "The retained files or receipts changed after the checks; nothing was published."
}

# Download the published release again and require it to equal the accepted candidate.
read_back() {
    inspect_release "${WORK_DIR}/readback" readback
    if [ "$RELEASE_EXISTS" != 1 ] || [ "$COMPARE_STATUS" != identical ] || [ "$RELEASE_DRAFT" != false ]; then
        die "readback failed: ${TAG} is ${COMPARE_STATUS} (draft ${RELEASE_DRAFT}) instead of identical and published."
    fi
    [ "$(remote_tag_commit)" = "$SOURCE_HEAD" ] || die "readback failed: the remote tag ${TAG} does not point at ${SOURCE_HEAD:0:12}."
}

if [ "$RELEASE_EXISTS" = 1 ] && [ "$COMPARE_STATUS" = identical ] && [ "$RELEASE_DRAFT" = false ]; then
    read_back
    echo "✅ ${TAG} is already published from ${SOURCE_HEAD} with exactly the accepted bytes; nothing to do."
    framework_only_banner
    exit 0
fi

echo "⚠ Publishing ${TAG} triggers publish-packages.yml for ${VERSION}."
echo "  Maven Central does not allow overwriting or deleting a published coordinate."
echo
confirm
recheck_before_write

if [ "$RELEASE_EXISTS" = 0 ]; then
    GH_ARGS=(release create "$TAG" --repo "$GH_REPO"
             --target "$SOURCE_HEAD"
             --title "Release ${TAG}"
             --notes "$NOTES")
    [ "$PRERELEASE" = 1 ] && GH_ARGS+=(--prerelease)
    echo "▶ Creating the release with the retained files"
    gh "${GH_ARGS[@]}" "${STAGED[@]}" || die "Creating ${TAG} failed or was interrupted.
        Run the same --publish-approved command again: it keeps identical assets, uploads the
        missing ones and never replaces a different file."
else
    echo "▶ Completing the interrupted release ${TAG}"
    UPLOAD=()
    for path in "${STAGED[@]}"; do
        for name in "${MISSING[@]:-}"; do
            [ "$(basename "$path")" = "$name" ] && UPLOAD+=("$path")
        done
    done
    if [ "${#UPLOAD[@]}" -gt 0 ]; then
        gh release upload "$TAG" --repo "$GH_REPO" "${UPLOAD[@]}" || die "Uploading the missing files failed; run the same command again."
    fi
    if [ "$RELEASE_DRAFT" = true ]; then
        # The draft gets this run's notes and prerelease flag, as a fresh create would.
        gh release edit "$TAG" --repo "$GH_REPO" --notes "$NOTES" \
            --prerelease="$([ "$PRERELEASE" = 1 ] && echo true || echo false)" --draft=false \
            || die "Publishing the draft failed; run the same command again."
    else
        note "${TAG} is already published: its notes and prerelease flag are left as they are."
    fi
fi

read_back

echo
echo "✅ ${TAG} published from ${SOURCE_HEAD} with the accepted bytes (read back and compared)"
framework_only_banner
echo "   primary sha256 ${PRIMARY_SHA256}"
