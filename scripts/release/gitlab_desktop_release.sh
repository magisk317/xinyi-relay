#!/usr/bin/env bash
set -euo pipefail

require_env() {
  local name="$1"
  if [[ -z "${!name:-}" ]]; then
    echo "ERROR: $name is required" >&2
    exit 2
  fi
}

require_env CI_COMMIT_TAG

sanitize_asset_name() {
  local name="$1"
  printf '%s\n' "$name" | sed -E 's/[^A-Za-z0-9._-]+/-/g'
}

eval "$(bash scripts/release/release_ref.sh parse-ref tag "$CI_COMMIT_TAG")"

asset_root="${XINYI_DESKTOP_RELEASE_ASSET_ROOT:-desktop-artifacts}"
prepared_asset_dir="${XINYI_DESKTOP_RELEASE_PREPARED_ASSET_DIR:-desktop-release-assets}"
notes_file="${MAGISK_RELEASE_NOTES_FILE:-desktop-release-notes.md}"
package_name="${XINYI_DESKTOP_RELEASE_PACKAGE_NAME:-desktop-release}"
release_name="${XINYI_DESKTOP_RELEASE_NAME:-$release_title}"

# The two upgrade paragraphs are fixed here on purpose: the desktop app has no
# updater, so a release note is the only place a user can learn that upgrading
# means a manual download, and that the credentials a previous Tauri install
# kept are not the ones this build reads. Keeping them in the default (instead
# of letting every release re-word them) is what makes the statement
# reviewable. Drop the second paragraph once every pre-switch install is gone.
default_desktop_section() {
  cat <<EOF
The desktop app has no automatic updater: upgrading means downloading the
package for this release manually. Installing it over an older version keeps
your local data.

Desktop builds from before this release were a different application (Tauri).
Their saved sign-in is not read by this one, so you will sign in once after
upgrading.
EOF
}

# Backend image pin section (2026-12-01): the backend ships a version-tagged
# image per release on Docker Hub (linux/arm64); surface the exact pull command
# here so a release notes reader can pin the same backend version. Compose
# still defaults to the floating beta tag. The GitHub Actions publish workflow
# is disabled manually: GHCR version tags stopped at v0.2.1-beta and Docker Hub
# amd64 version tags stopped at v0.2.8, so Docker Hub linux/arm64 is the only
# per-release version tag (re-enable backend-publish-ghcr.yml to restore both).
default_backend_section() {
  cat <<EOF
Docker image for this release (linux/arm64):

    docker pull docker.io/alpha317/xinyi-relay-backend:${CI_COMMIT_TAG}-arm64

The compose default still tracks the floating \`beta\` tag; pin the version tag
above to run exactly this release. The GitHub Actions publish workflow is
currently disabled manually - GHCR version tags stopped at v0.2.1-beta and
Docker Hub amd64 version tags stopped at v0.2.8, so Docker Hub linux/arm64 is
the only per-release version tag today.
EOF
}

if [[ -n "${XINYI_DESKTOP_RELEASE_DESCRIPTION:-}" ]]; then
  # Explicit override wins: write it verbatim and skip the shared assembler.
  printf '%s\n' "$XINYI_DESKTOP_RELEASE_DESCRIPTION" > "${notes_file}"
else
  section_desktop="$(mktemp)"
  section_backend="$(mktemp)"
  trap 'rm -f "$section_desktop" "$section_backend"' EXIT
  default_desktop_section > "$section_desktop"
  default_backend_section > "$section_backend"

  bash "$MAGISK_CI_TOOLKIT_DIR/release/release_notes.sh" \
    --tag "$CI_COMMIT_TAG" \
    --package-name "io.github.magisk317.xinyi.relay" \
    --source-repo "magisk317/xinyi-relay" \
    --gitlab-project-url "${CI_PROJECT_URL:-https://gitlab.com/magisk3171/xinyi-relay}" \
    --no-changelog \
    --section "Desktop release assets for ${CI_COMMIT_TAG}" --section-file "$section_desktop" \
    --section "Backend image" --section-file "$section_backend" \
    --table-head "平台|Android APK|deb 安装包|uber jar" \
    --table-abis "arm64-v8a=arm64,armeabi-v7a=armv7,x86=x86,x86_64=x64,universal=universal,linux-x64=x64,linux-arm64=arm64" \
    --table-columns "APK|xinyi-relay|.apk|1E88E5|arm64-v8a;armeabi-v7a;x86;x86_64;universal,deb||.deb|1E88E5|linux-x64;linux-arm64,jar||.jar|2E7D32|linux-x64;linux-arm64" \
    --table-cell "linux-x64|deb|kmp-linux-x64-xinyi-relay-desktop-kmp_{tag_no_v}_amd64.deb" \
    --table-cell "linux-arm64|deb|kmp-linux-arm64-xinyi-relay-desktop-kmp_{tag_no_v}_arm64.deb" \
    --table-cell "linux-x64|jar|kmp-linux-x64-xinyi-relay-desktop-kmp-linux-x64-{tag_no_v}.jar" \
    --table-cell "linux-arm64|jar|kmp-linux-arm64-xinyi-relay-desktop-kmp-linux-arm64-{tag_no_v}.jar" \
    --table-source gitlab \
    --output "$notes_file"
fi

if [[ ! -d "$asset_root" ]]; then
  echo "ERROR: desktop artifact root not found: $asset_root" >&2
  exit 1
fi

mapfile -d '' source_files < <(
  find "$asset_root" -type f \
    \( -name '*.AppImage' -o -name '*.deb' -o -name '*.rpm' -o -name '*.exe' -o -name '*.msix' -o -name '*.msi' -o -name '*.dmg' -o -name '*.jar' -o -name '*.zip' \) \
    -print0 | sort -z
)
if [[ ${#source_files[@]} -eq 0 ]]; then
  echo "ERROR: no desktop release files found under $asset_root" >&2
  find "$asset_root" -type f -print >&2 || true
  exit 1
fi

rm -rf "$prepared_asset_dir"
mkdir -p "$prepared_asset_dir"
declare -A used_names=()
for source_file in "${source_files[@]}"; do
  platform="$(basename "$(dirname "$source_file")")"
  asset_name="$(sanitize_asset_name "${platform}-$(basename "$source_file")")"
  if [[ -n "${used_names[$asset_name]:-}" ]]; then
    echo "ERROR: duplicate desktop release asset name: $asset_name" >&2
    exit 1
  fi
  used_names[$asset_name]=1
  cp "$source_file" "$prepared_asset_dir/$asset_name"
done

MAGISK_RELEASE_NOTES_FILE="$notes_file" \
MAGISK_RELEASE_NAME="$release_name" \
MAGISK_GITLAB_RELEASE_PACKAGE_NAME="$package_name" \
MAGISK_GITLAB_RELEASE_PREPARED_ASSET_DIR="$prepared_asset_dir" \
MAGISK_GITLAB_RELEASE_DIRECT_ASSET_PREFIX="/desktop" \
  bash "$MAGISK_CI_TOOLKIT_DIR/release/gitlab_release.sh"
