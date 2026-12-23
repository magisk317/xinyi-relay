#!/usr/bin/env bash
# Build the rustls-platform-verifier JVM support component -- the AAR that
# matrix-rust-sdk reflects into at runtime -- from upstream source, align its
# toolchain with this repository, and publish it to the GitLab Maven package
# registry under rustls/rustls-platform-verifier.
#
# Upstream only builds this component as part of the
# rustls-platform-verifier-android crate; it never lands on Maven, so the app
# resolves it from our registry (settings.gradle.kts pins the "rustls" group
# to the GitLab Maven repo). This script makes that artifact reproducible from
# source instead of hand-uploaded.
#
# The build runs on the main repository's Gradle wrapper via `gradlew -p`
# (same Gradle/AGP/Kotlin as the app), against the upstream tree patched by
# scripts/ci/rustls_pv_toolchain.patch. The patch is a pure overlay: every
# hunk is anchored to upstream content, so an upstream layout change fails
# `git apply --check` loudly instead of silently producing a wrong artifact.
# When upstream moves, rebase the patch against the new tag and re-run.
#
# Every publish also writes <group>/<artifact>/maven-metadata.xml. A raw PUT
# does not generate that listing, and without it the registry holds an
# artifact nothing can enumerate -- Renovate's maven datasource reports
# `no-result` and Gradle dynamic versions resolve to nothing. The version set
# is read back from the Packages API, never trusted from the last uploaded
# listing, so a run that died between the two PUTs still converges.
#
# Environment:
#   RUSTLS_PV_VERSION    override the version (default: catalog [libraries])
#   RUSTLS_PV_FORCE=1    republish even when the registry already has it
#   RUSTLS_PV_DRY_RUN=1  build + contract check + POM/metadata only, no writes
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$ROOT_DIR"
TOOLKIT_DIR="${MAGISK_CI_TOOLKIT_DIR:-$(bash scripts/resolve_ci_toolkit.sh)}"
source "$TOOLKIT_DIR/ci/gitlab_api.sh"

CATALOG="gradle/libs.versions.toml"
PATCH_FILE="scripts/ci/rustls_pv_toolchain.patch"
UPSTREAM_URL="https://github.com/rustls/rustls-platform-verifier.git"
GROUP_ID="rustls"
ARTIFACT_ID="rustls-platform-verifier"
MODULE="rustls-platform-verifier"
AAR_NAME="rustls-platform-verifier-release.aar"

PROJECT_ID="${CI_PROJECT_ID:-84113188}"
DRY_RUN="${RUSTLS_PV_DRY_RUN:-0}"
FORCE="${RUSTLS_PV_FORCE:-0}"
WORK_DIR="$ROOT_DIR/.cache/rustls-platform-verifier"
METADATA_NAME="maven-metadata.xml"
METADATA_ENDPOINT="projects/$PROJECT_ID/packages/maven/$GROUP_ID/$ARTIFACT_ID/$METADATA_NAME"
METADATA_SCRIPT="$ROOT_DIR/scripts/ci/rustls_pv_metadata.sh"
# GitLab indexes Maven packages under "<group>/<artifact>", and the name filter
# has to carry the separator percent-encoded.
PACKAGE_NAME_FILTER="$GROUP_ID%2F$ARTIFACT_ID"

die() {
  echo "ERROR: $*" >&2
  exit 1
}


catalog_version() {
  sed -nE "s/^$1[[:space:]]*=[[:space:]]*\"([^\"]+)\".*/\1/p" "$CATALOG" | head -n 1
}

# put_asset <endpoint> <file> -- one registry PUT with the GitLab quirks
# already absorbed: an immutable versioned path answers 409, or 400 with an
# "already exists" body, both of which mean the bytes are already there.
put_asset() {
  local endpoint="$1" asset="$2" name status
  name="$(basename "$asset")"
  mkdir -p "$WORK_DIR"
  echo "==> PUT $name"
  status="$(gitlab_api_curl "$endpoint" --output "$WORK_DIR/upload.json" --write-out '%{http_code}' \
    --request PUT --upload-file "$asset" || true)"
  case "$status" in
    200|201|409) ;;
    400)
      if ! grep -qiE 'already|taken|exist' "$WORK_DIR/upload.json"; then
        die "failed to upload $name (HTTP $status): $(cat "$WORK_DIR/upload.json")"
      fi
      ;;
    *)
      die "failed to upload $name (HTTP $status): $(cat "$WORK_DIR/upload.json")"
      ;;
  esac
}

registry_versions() {
  # The Packages API is the authoritative list of what the registry holds; the
  # previously uploaded listing may be missing (pre-metadata publish) or stale.
  # gitlab_api_curl takes the endpoint first, so the curl switches follow it.
  local listing http_code
  mkdir -p "$WORK_DIR"
  listing="$WORK_DIR/packages.json"
  http_code="$(gitlab_api_curl "projects/$PROJECT_ID/packages" --get \
    --data-urlencode "package_type=maven" \
    --data-urlencode "package_name=$GROUP_ID/$ARTIFACT_ID" \
    --data-urlencode "per_page=100" \
    --output "$listing" --write-out '%{http_code}' 2>/dev/null || true)"
  if [[ "$http_code" != "200" ]]; then
    echo "    Packages API returned HTTP '${http_code:-no-response}'" >&2
    return 1
  fi
  python3 - "$GROUP_ID/$ARTIFACT_ID" "$listing" <<'PY'
import json
import sys

wanted, path = sys.argv[1], sys.argv[2]
with open(path) as handle:
    raw = handle.read()
try:
    packages = json.loads(raw)
except ValueError as err:
    sys.stderr.write(f"unparseable Packages API response: {err}\n{raw[:200]}\n")
    raise SystemExit(1)
if not isinstance(packages, list):
    sys.stderr.write(f"unexpected Packages API payload: {str(packages)[:200]}\n")
    raise SystemExit(1)
if len(packages) == 100:
    sys.stderr.write("Packages API returned a full page; the listing needs pagination\n")
    raise SystemExit(1)
for package in packages:
    if package.get("name") == wanted and package.get("version"):
        print(package["version"])
PY
}

build_metadata() {
  # build_metadata <strict(1|0)> -- writes $WORK_DIR/maven-metadata.xml
  local strict="${1:-1}" known
  mkdir -p "$WORK_DIR"
  if ! known="$(registry_versions)"; then
    if [[ "$strict" == "1" ]]; then
      die "cannot list published versions from the Packages API; refusing to write a version listing that might drop artifacts"
    fi
    echo "    Packages API unreachable; listing only the current version"
    known=""
  fi
  # shellcheck disable=SC2086  # deliberate word split of a newline-free list
  bash "$METADATA_SCRIPT" "$GROUP_ID" "$ARTIFACT_ID" "$VERSION" $known > "$WORK_DIR/$METADATA_NAME"
}

metadata_lists_current() {
  # Prove the listing is really served and really names this version; a 200 on
  # the PUT does not show that the bytes landed.
  mkdir -p "$WORK_DIR"
  local code
  code="$(gitlab_api_curl "$METADATA_ENDPOINT" \
    --output "$WORK_DIR/$METADATA_NAME.remote" --write-out '%{http_code}' 2>/dev/null || true)"
  if [[ "$code" != "200" ]]; then
    echo "    maven-metadata.xml: HTTP '${code:-no-response}'" >&2
    return 1
  fi
  grep -qF "<version>$VERSION</version>" "$WORK_DIR/$METADATA_NAME.remote"
}

publish_metadata() {
  build_metadata 1
  put_asset "$METADATA_ENDPOINT" "$WORK_DIR/$METADATA_NAME"
  metadata_lists_current || die "maven-metadata.xml does not list $VERSION after upload"
}

VERSION="${RUSTLS_PV_VERSION:-}"
if [[ -z "$VERSION" ]]; then
  VERSION="$(sed -nE 's/^rustls-platform-verifier[[:space:]]*=.*version[[:space:]]*=[[:space:]]*"([^"]+)".*/\1/p' "$CATALOG" | head -n 1)"
fi
[[ -n "$VERSION" ]] || die "cannot resolve rustls-platform-verifier version from $CATALOG (set RUSTLS_PV_VERSION to override)"

KOTLIN="$(catalog_version kotlin)"
AGP="$(catalog_version agp)"
BUILD_TOOLS="$(catalog_version buildTools)"
TARGET_SDK="$(catalog_version targetSdk)"
JAVA_BYTECODE="$(catalog_version javaBytecode)"
COMPILE_SDK="$(catalog_version compileSdk)"
if [[ "$COMPILE_SDK" == "DEV" || "$COMPILE_SDK" != *.* ]]; then
  sdk_package="${MAGISK_ANDROID_COMPILE_SDK_PACKAGE:-}"
  case "$sdk_package" in
    platforms\;android-*) COMPILE_SDK="${sdk_package#platforms;android-}" ;;
    platforms/android-*) COMPILE_SDK="${sdk_package#platforms/android-}" ;;
  esac
fi
COMPILE_SDK_MAJOR="${COMPILE_SDK%%.*}"
COMPILE_SDK_MINOR="${COMPILE_SDK#*.}"

for entry in "kotlin=$KOTLIN" "agp=$AGP" "buildTools=$BUILD_TOOLS" "targetSdk=$TARGET_SDK" \
  "javaBytecode=$JAVA_BYTECODE" "compileSdk=$COMPILE_SDK"; do
  [[ -n "${entry#*=}" ]] || die "cannot resolve ${entry%%=*} from $CATALOG"
done
if [[ "$COMPILE_SDK_MINOR" == "$COMPILE_SDK" ]]; then
  die "compileSdk '$COMPILE_SDK' is not MAJOR.MINOR; the toolchain patch needs a minor API level"
fi

POM_NAME="rustls-platform-verifier-$VERSION.pom"
MAVEN_URL="$(gitlab_api_base_url)/projects/$PROJECT_ID/packages/maven/$GROUP_ID/$ARTIFACT_ID/$VERSION"

echo "==> rustls-platform-verifier $VERSION (dry_run=$DRY_RUN force=$FORCE)"
echo "    toolchain: kotlin=$KOTLIN agp=$AGP buildTools=$BUILD_TOOLS targetSdk=$TARGET_SDK java=$JAVA_BYTECODE compileSdk=$COMPILE_SDK_MAJOR.$COMPILE_SDK_MINOR"

# Skip the build when the registry already serves this exact version; a manual
# run must always rebuild from the current sources.
if [[ "$DRY_RUN" != "1" && "$FORCE" != "1" ]]; then
  status="$(gitlab_api_curl "projects/$PROJECT_ID/packages/maven/$GROUP_ID/$ARTIFACT_ID/$VERSION/$POM_NAME" --output /dev/null --write-out '%{http_code}' || true)"
  if [[ "$status" == "200" ]]; then
    # The artifact exists, but publishes made before this script wrote a
    # version listing left one behind. Converge instead of exiting early, or
    # the backfill could never happen without RUSTLS_PV_FORCE=1.
    if metadata_lists_current; then
      echo "==> $GROUP_ID:$ARTIFACT_ID:$VERSION already published and listed; nothing to do (RUSTLS_PV_FORCE=1 to republish)"
      exit 0
    fi
    echo "==> $GROUP_ID:$ARTIFACT_ID:$VERSION artifact is published but not listed; uploading the version listing"
    publish_metadata
    exit 0
  fi
fi

# Fetch the pinned upstream tag and overlay the toolchain patch.
rm -rf "$WORK_DIR"
mkdir -p "$WORK_DIR"
CLONE_DIR="$WORK_DIR/upstream"

git clone --quiet --depth 1 --branch "v/$VERSION" "$UPSTREAM_URL" "$CLONE_DIR" \
  || die "cannot clone $UPSTREAM_URL at tag v/$VERSION"

sed -e "s/@KOTLIN@/$KOTLIN/g" \
  -e "s/@AGP@/$AGP/g" \
  -e "s/@BUILD_TOOLS@/$BUILD_TOOLS/g" \
  -e "s/@TARGET_SDK@/$TARGET_SDK/g" \
  -e "s/@JAVA_BYTECODE@/$JAVA_BYTECODE/g" \
  -e "s/@COMPILE_SDK_MAJOR@/$COMPILE_SDK_MAJOR/g" \
  -e "s/@COMPILE_SDK_MINOR@/$COMPILE_SDK_MINOR/g" \
  "$PATCH_FILE" > "$WORK_DIR/toolchain.patch"

git -C "$CLONE_DIR" apply --check "$WORK_DIR/toolchain.patch" \
  || die "toolchain patch does not apply to $ARTIFACT_ID v/$VERSION; rebase $PATCH_FILE against that tag"
git -C "$CLONE_DIR" apply "$WORK_DIR/toolchain.patch"
echo "==> toolchain patch applied to upstream v/$VERSION"

# `-p` keeps the wrapper's Gradle version while building the patched upstream
# tree; the Android SDK and the aarch64 AAPT2 override come from
# .magisk_android_base through the environment.
./gradlew --no-daemon --console=plain -p "$CLONE_DIR/android" ":$MODULE:assembleRelease"

AAR="$CLONE_DIR/android/$MODULE/build/outputs/aar/$AAR_NAME"
[[ -f "$AAR" ]] || die "release AAR not found at $AAR"

# Contract check: matrix-rust-sdk reflects into these exact symbols at runtime
# (the three classes, the JNI entry point, and the seven status codes), so a
# silent upstream rename or signature change must fail here, not in the app.
CHECK_DIR="$WORK_DIR/aar-check"
rm -rf "$CHECK_DIR"
mkdir -p "$CHECK_DIR"
unzip -qo "$AAR" classes.jar -d "$CHECK_DIR"
unzip -qo "$CHECK_DIR/classes.jar" -d "$CHECK_DIR"

if [[ ! -d "$CHECK_DIR/org/rustls/platformverifier" ]]; then
  die "package org.rustls.platformverifier is missing from $AAR_NAME"
fi
class_count="$(find "$CHECK_DIR/org/rustls/platformverifier" -name '*.class' | wc -l)"
[[ "$class_count" -eq 3 ]] || die "expected exactly 3 classes in $ARTIFACT_ID, found $class_count"

javap -p -cp "$CHECK_DIR" org.rustls.platformverifier.CertificateVerifier \
  | grep -q 'verifyCertificateChain(android.content.Context, java.lang.String, java.lang.String, java.lang.String\[\], byte\[\], long, byte\[\]\[\])' \
  || die "CertificateVerifier.verifyCertificateChain drifted from the JNI contract"

status_codes="$(javap -p -cp "$CHECK_DIR" org.rustls.platformverifier.StatusCode | grep -c 'public static final' || true)"
[[ "$status_codes" -eq 7 ]] || die "expected 7 StatusCode constants, found $status_codes"
echo "==> contract check passed (3 classes, JNI entry point, 7 StatusCode constants)"

# POM: the registry path and settings.gradle.kts pin group "rustls", while
# upstream's template ships "org.rustls".
POM_TEMPLATE="$CLONE_DIR/android-release-support/pom-template.xml"
[[ -f "$POM_TEMPLATE" ]] || die "POM template not found at $POM_TEMPLATE"
sed -e "s/\\\$VERSION/$VERSION/g" \
  -e "s|<groupId>org.rustls</groupId>|<groupId>$GROUP_ID</groupId>|" \
  "$POM_TEMPLATE" > "$WORK_DIR/$POM_NAME"

cp "$AAR" "$WORK_DIR/$ARTIFACT_ID-$VERSION.aar"

if [[ "$DRY_RUN" == "1" ]]; then
  echo "==> dry run: skipping registry writes"
  echo "    aar: $WORK_DIR/$ARTIFACT_ID-$VERSION.aar"
  echo "    pom: $WORK_DIR/$POM_NAME"
  # Show the listing shape too. It is built in soft mode because the new
  # version is not in the registry yet during a dry run.
  build_metadata 0
  echo "    metadata: $WORK_DIR/$METADATA_NAME"
  exit 0
fi


put_asset "projects/$PROJECT_ID/packages/maven/$GROUP_ID/$ARTIFACT_ID/$VERSION/$ARTIFACT_ID-$VERSION.aar" \
  "$WORK_DIR/$ARTIFACT_ID-$VERSION.aar"
put_asset "projects/$PROJECT_ID/packages/maven/$GROUP_ID/$ARTIFACT_ID/$VERSION/$POM_NAME" \
  "$WORK_DIR/$POM_NAME"

verify_status="$(gitlab_api_curl "projects/$PROJECT_ID/packages/maven/$GROUP_ID/$ARTIFACT_ID/$VERSION/$POM_NAME" --output /dev/null --write-out '%{http_code}' || true)"
[[ "$verify_status" == "200" ]] || die "post-publish verification failed (HTTP $verify_status)"

# After the artifact PUT, so the Packages API already reflects this version and
# the listing is rebuilt from what the registry really holds.
publish_metadata

echo "==> Published $GROUP_ID:$ARTIFACT_ID:$VERSION"
echo "    $MAVEN_URL/$ARTIFACT_ID-$VERSION.aar"
echo "    $MAVEN_URL/$POM_NAME"
echo "    $(gitlab_api_base_url)/projects/$PROJECT_ID/packages/maven/$GROUP_ID/$ARTIFACT_ID/$METADATA_NAME"
