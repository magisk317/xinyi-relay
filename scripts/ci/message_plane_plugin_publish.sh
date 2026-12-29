#!/usr/bin/env bash
# Build the message-plane plugin APK (single universal APK -- pure Kotlin dex,
# no ABI splits), write a .sha256 sidecar, and PUT both to the GitLab generic
# package registry under xinyi-message-plane-plugin/<plugin-version>/.
#
# Cadence is independent of the main APK: this script publishes when the
# catalog `message-plane-plugin` version moves. Uploads are idempotent
# (409 = already published).
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$ROOT_DIR"
TOOLKIT_DIR="${MAGISK_CI_TOOLKIT_DIR:-$(bash scripts/resolve_ci_toolkit.sh)}"
source "$TOOLKIT_DIR/ci/gitlab_api.sh"

PACKAGE_NAME="xinyi-message-plane-plugin"
APK_OUTPUT_DIR="features/message-plane-plugin/build/outputs/apk"

PLUGIN_VERSION="$(sed -nE 's/^message-plane-plugin[[:space:]]*=[[:space:]]*"([^"]+)".*/\1/p' gradle/libs.versions.toml)"
if [[ -z "$PLUGIN_VERSION" ]]; then
  echo "ERROR: cannot resolve message-plane-plugin version from gradle/libs.versions.toml" >&2
  exit 2
fi

PROJECT_ID="${CI_PROJECT_ID:-84113188}"


echo "==> Building message-plane plugin APK (version $PLUGIN_VERSION)"
./gradlew :features:message_plane_plugin:assembleRelease --console=plain

# Scope to the release/ variant dir: every variant shares outputFileName, so
# a stray assembleDebug leftover in the same build dir would otherwise either
# abort the publish (two matches) or upload the debug-signed APK the host
# signature check must reject.
mapfile -t apk_files < <(find "$APK_OUTPUT_DIR/release" -type f -name '*.apk' | sort)
if [[ ${#apk_files[@]} -ne 1 ]]; then
  echo "ERROR: expected exactly one release plugin APK under $APK_OUTPUT_DIR/release, found ${#apk_files[@]}" >&2
  find "$APK_OUTPUT_DIR" -type f -print >&2 || true
  exit 1
fi


for apk in "${apk_files[@]}"; do
  name="$(basename "$apk")"
  sha_file="$apk.sha256"
  sha256sum "$apk" | awk '{print $1}' > "$sha_file"

  for asset in "$apk" "$sha_file"; do
    asset_name="$(basename "$asset")"
    endpoint="projects/$PROJECT_ID/packages/generic/$PACKAGE_NAME/$PLUGIN_VERSION/$asset_name"
    echo "==> PUT $asset_name"
    status="$(gitlab_api_curl "$endpoint" --output /tmp/message-plane-plugin-upload.json --write-out '%{http_code}' \
      --request PUT --upload-file "$asset" || true)"
    case "$status" in
      200|201|409) ;;
      400)
        if ! grep -qiE 'already|taken|exist' /tmp/message-plane-plugin-upload.json; then
          echo "ERROR: failed to upload $asset_name (HTTP $status)" >&2
          cat /tmp/message-plane-plugin-upload.json >&2 || true
          exit 1
        fi
        ;;
      *)
        echo "ERROR: failed to upload $asset_name (HTTP $status)" >&2
        cat /tmp/message-plane-plugin-upload.json >&2 || true
        exit 1
        ;;
    esac
  done
done

echo "==> Published $PACKAGE_NAME/$PLUGIN_VERSION:"
for apk in "${apk_files[@]}"; do
  echo "    $(basename "$apk")"
done

# ---------------------------------------------------------------------------
# Marketplace catalog. The live catalog is the newest catalog.json published
# under xinyi-plugin-catalog/<version>/ in this project's generic package
# registry; hosts resolve it anonymously through the package index (the newest
# version is the pointer, so nothing is ever overwritten in place). Entries of
# any other plugin id in the previous document are carried over verbatim, so
# future plugins survive this script's updates.
# ---------------------------------------------------------------------------
CATALOG_PACKAGE="xinyi-plugin-catalog"
CATALOG_VERSION="${CI_PIPELINE_ID:-$(date -u +%Y%m%d%H%M%S)}"
catalog_apk="${apk_files[0]}"
catalog_sha="$(cat "$catalog_apk.sha256")"
catalog_size="$(wc -c < "$catalog_apk" | tr -d ' ')"

index_json="/tmp/message-plane-catalog-index.json"
index_status="$(gitlab_api_curl "projects/$PROJECT_ID/packages?package_name=$CATALOG_PACKAGE&order_by=created_at&sort=desc&per_page=1" \
  --output "$index_json" --write-out '%{http_code}' || true)"
echo "==> Previous catalog index probe: HTTP ${index_status:-unknown}"
prev_version="$(python3 -c 'import json,sys
try:
    pkgs = json.load(open(sys.argv[1]))
    print(pkgs[0]["version"] if pkgs else "")
except Exception:
    print("")' "$index_json" || true)"

prev_catalog="/tmp/message-plane-catalog-prev.json"
have_prev=0
if [[ -n "$prev_version" ]]; then
  prev_status="$(gitlab_api_curl "projects/$PROJECT_ID/packages/generic/$CATALOG_PACKAGE/$prev_version/catalog.json" \
    --output "$prev_catalog" --write-out '%{http_code}' || true)"
  [[ "$prev_status" == "200" ]] && have_prev=1
fi
if [[ "$have_prev" != "1" ]]; then
  echo "==> No previous catalog found; creating a new one"
  printf '{"schema":1,"plugins":[]}\n' > "$prev_catalog"
fi

catalog_json="/tmp/message-plane-catalog.json"
PLUGIN_VERSION="$PLUGIN_VERSION" CATALOG_SHA="$catalog_sha" CATALOG_SIZE="$catalog_size" \
  CATALOG_FILE_URL="https://gitlab.com/api/v4/projects/$PROJECT_ID/packages/generic/$PACKAGE_NAME/$PLUGIN_VERSION/$(basename "$catalog_apk")" \
  python3 - "$prev_catalog" "$catalog_json" <<'PY'
import datetime
import json
import os
import sys

src, dst = sys.argv[1], sys.argv[2]
try:
    with open(src, encoding="utf-8") as handle:
        previous = json.load(handle)
except Exception:
    previous = {}
entries = {}
for entry in previous.get("plugins", []):
    if isinstance(entry, dict) and entry.get("id"):
        entries[entry["id"]] = entry
entries["message_plane"] = {
    "id": "message_plane",
    "version": os.environ["PLUGIN_VERSION"],
    "fileUrl": os.environ["CATALOG_FILE_URL"],
    "sha256": os.environ["CATALOG_SHA"],
    "sizeBytes": int(os.environ["CATALOG_SIZE"]),
    "minHostVersionCode": 0,
    "badge": "official",
}
catalog = {
    "schema": 1,
    "generatedAt": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
    "plugins": [entries[key] for key in sorted(entries)],
}
with open(dst, "w", encoding="utf-8") as handle:
    json.dump(catalog, handle, indent=2)
    handle.write("\n")
PY

echo "==> PUT catalog.json as $CATALOG_PACKAGE/$CATALOG_VERSION (message_plane -> v$PLUGIN_VERSION)"
catalog_status="$(gitlab_api_curl "projects/$PROJECT_ID/packages/generic/$CATALOG_PACKAGE/$CATALOG_VERSION/catalog.json" \
  --output /tmp/message-plane-catalog-upload.json --write-out '%{http_code}' \
  --request PUT --upload-file "$catalog_json" || true)"
case "$catalog_status" in
  200|201|409) ;;
  *)
    echo "ERROR: failed to publish catalog.json (HTTP $catalog_status)" >&2
    cat /tmp/message-plane-catalog-upload.json >&2 || true
    exit 1
    ;;
esac
echo "==> Marketplace catalog live: $CATALOG_PACKAGE/$CATALOG_VERSION"
