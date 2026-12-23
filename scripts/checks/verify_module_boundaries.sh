#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
source "$ROOT_DIR/scripts/utils/regex_helpers.sh"
APP_BUILD="$ROOT_DIR/app/build.gradle.kts"
MOBILE_CORE_BUILD="$ROOT_DIR/mobile/core/build.gradle.kts"
HOOK_ENTRY_BUILD="$ROOT_DIR/modules/hook/entry/build.gradle.kts"
MOBILE_UI_BUILD="$ROOT_DIR/mobile/ui/build.gradle.kts"
MOBILE_UI_SRC="$ROOT_DIR/mobile/ui/src"
MOBILE_FEATURE_DIR="$ROOT_DIR/mobile/feature"
MOBILE_SOURCE_DIRS=("$ROOT_DIR/mobile" "$ROOT_DIR/modules/relay/android/src" "$ROOT_DIR/modules/runtime/src")
RUNTIME_BUILD="$ROOT_DIR/modules/runtime/build.gradle.kts"
RUNTIME_SRC="$ROOT_DIR/modules/runtime/src"
RELAY_ANDROID_BUILD="$ROOT_DIR/modules/relay/android/build.gradle.kts"
RELAY_CONTRACT_SRC="$ROOT_DIR/modules/relay/contract/src"
RELAY_CONTRACT_BUILD="$ROOT_DIR/modules/relay/contract/build.gradle.kts"
RELAY_MATRIX_E2EE_BUILD="$ROOT_DIR/modules/relay/matrix-e2ee/build.gradle.kts"
MATRIX_FEATURE_BUILD="$ROOT_DIR/features/matrix-e2ee/build.gradle.kts"
MATRIX_FEATURE_SRC="$ROOT_DIR/features/matrix-e2ee/src"
MATRIX_PLUGIN_BUILD="$ROOT_DIR/features/matrix-e2ee-plugin/build.gradle.kts"
MATRIX_PLUGIN_SRC="$ROOT_DIR/features/matrix-e2ee-plugin/src"
XPBRIDGE_CORE_BUILD="$ROOT_DIR/modules/xpbridge/core/build.gradle.kts"
XPBRIDGE_ANDROID_API_BUILD="$ROOT_DIR/modules/xpbridge/android/api/build.gradle.kts"
XPBRIDGE_ANDROID_API_SRC="$ROOT_DIR/modules/xpbridge/android/api/src"
VERSION_CATALOG="$ROOT_DIR/gradle/libs.versions.toml"

violations=()

python3 "$ROOT_DIR/scripts/codegen/generate_sender_schema_contract.py" --check
python3 "$ROOT_DIR/scripts/codegen/generate_openapi_schemas.py" --check
python3 "$ROOT_DIR/scripts/codegen/generate_openapi_route_contracts.py" --check
bash "$ROOT_DIR/scripts/codegen/generate_openapi_contract.sh" --check
python3 "$ROOT_DIR/scripts/codegen/generate_console_contract_from_openapi.py" --check
python3 "$ROOT_DIR/scripts/codegen/generate_config_root_contract.py" --check

require_pattern() {
  local file="$1"
  local pattern="$2"
  local message="$3"
  if ! regex_quiet "$pattern" "$file"; then
    violations+=("$message")
  fi
}

forbid_pattern() {
  local file="$1"
  local pattern="$2"
  local message="$3"
  if regex_quiet "$pattern" "$file"; then
    violations+=("$message")
  fi
}

check_mobile_feature_dependencies() {
  local feature_build
  while IFS= read -r -d '' feature_build; do
    local feature_name
    local feature_path
    feature_name="$(basename "$(dirname "$feature_build")")"
    feature_path=":mobile:feature:$feature_name"

    if regex_quiet 'project\(":mobile:ui"\)' "$feature_build"; then
      violations+=("$feature_path must not depend on :mobile:ui; navigation contracts stay in the shell module")
    fi

    if regex_quiet 'libs\.forward\.sender\.(github|play)' "$feature_build"; then
      violations+=("$feature_path must depend on the forward-sender-api artifact instead of the flavor-specific forward-sender implementation artifacts")
    fi

    local feature_deps
    mapfile -t feature_deps < <(regex_matches 'project\(":mobile:feature:[^"]+"\)' "$feature_build" || true)
    local dependency
    for dependency in "${feature_deps[@]}"; do
      local dependency_path
      dependency_path="$(printf '%s\n' "$dependency" | sed -E 's/^project\("([^"]+)"\)$/\1/')"
      if [[ "$dependency_path" != ":mobile:feature:common" ]]; then
        violations+=("$feature_path must not depend directly on $dependency_path; use :mobile:feature:common, a lower contract/api module, or :mobile:ui composition")
      fi
    done
  done < <(find "$MOBILE_FEATURE_DIR" -mindepth 2 -maxdepth 2 -name build.gradle.kts -print0)
}

forbid_pattern "$RELAY_CONTRACT_BUILD" 'api\(libs\.smscode\.' \
  ":relay:contract must not expose smscode domain modules through api; the cross-platform contract API stays domain-pure and consumers declare their own deps"
# The forward-core engine:api api-leak guard retired with Wave 3: that check
# lives in the kit's own repository now (its verifyModuleBoundaries gate).
require_pattern "$APP_BUILD" 'implementation\(project\(":mobile:core"\)\)' \
  "app must depend directly on :mobile:core"
require_pattern "$APP_BUILD" 'implementation\(project\(":relay:android"\)\)' \
  "app must depend directly on :relay:android for platform adapter installation"
forbid_pattern "$APP_BUILD" 'implementation\(project\(":runtime"\)\)' \
  "app must not runtime-package :runtime directly"
forbid_pattern "$APP_BUILD" 'api\(project\(":runtime"\)\)' \
  "app must not expose :runtime directly"
forbid_pattern "$APP_BUILD" 'compileOnly\(project\(":runtime"\)\)' \
  "app must not compile against :runtime directly"
forbid_pattern "$APP_BUILD" 'implementation\(project\(":hook:entry"\)\)' \
  "app must not package :hook:entry for every flavor; keep it on Xposed-capable flavors only"
forbid_pattern "$APP_BUILD" 'implementation\(project\(":xpbridge:core"\)\)' \
  "app must not package :xpbridge:core for every flavor; keep it on Xposed-capable flavors only"
forbid_pattern "$APP_BUILD" 'implementation\(libs\.libxposed\.service\)' \
  "app must not package libxposed service for every flavor; keep it on Xposed-capable flavors only"
forbid_pattern "$APP_BUILD" 'libs\.smscode\.hook' \
  "app must not package the smscode hook artifact directly"
require_pattern "$APP_BUILD" 'add\("\$\{flavor\}Implementation", project\(":hook:entry"\)\)' \
  "app must package :hook:entry through Xposed flavor-specific dependencies"
require_pattern "$APP_BUILD" 'add\("\$\{flavor\}Implementation", project\(":xpbridge:core"\)\)' \
  "app must package :xpbridge:core through Xposed flavor-specific dependencies"
require_pattern "$APP_BUILD" 'add\("\$\{flavor\}Implementation", libs\.libxposed\.service\)' \
  "app must package libxposed service through Xposed flavor-specific dependencies"
require_pattern "$MOBILE_CORE_BUILD" 'implementation\(project\(":runtime"\)\)' \
  "mobile:core must depend on :runtime as implementation"
forbid_pattern "$MOBILE_CORE_BUILD" 'api\(project\(":runtime"\)\)' \
  "mobile:core must not expose :runtime transitively"
require_pattern "$MOBILE_CORE_BUILD" 'implementation\(libs\.forward\.engine\.api\)' \
  "mobile:core must depend on the forward engine-api artifact for engine contracts"
forbid_pattern "$MOBILE_CORE_BUILD" 'implementation\(libs\.smscode\.hook\)' \
  "mobile:core must not package the smscode hook artifact for every flavor; keep it on Xposed-capable flavors only"
forbid_pattern "$MOBILE_CORE_BUILD" 'api\(libs\.smscode\.hook\)' \
  "mobile:core must not expose the smscode hook artifact transitively"
require_pattern "$MOBILE_CORE_BUILD" 'add\("\$\{flavor\}Implementation", libs\.smscode\.hook\)' \
  "mobile:core runtime bridge may depend on the smscode hook artifact only through Xposed flavor-specific dependencies"
forbid_pattern "$MOBILE_CORE_BUILD" 'project\(":xpbridge:core"\)' \
  "mobile:core must not depend on :xpbridge:core directly"

forbid_pattern "$HOOK_ENTRY_BUILD" 'project\(":mobile:core"\)' \
  "hook/entry must not depend on :mobile:core directly"

forbid_pattern "$XPBRIDGE_CORE_BUILD" 'project\(":relay:engine"\)' \
  "xpbridge/core must not depend on :relay:engine implementation directly"
forbid_pattern "$XPBRIDGE_CORE_BUILD" 'project\(":runtime"\)' \
  "xpbridge/core must not depend on :runtime directly"
forbid_pattern "$XPBRIDGE_CORE_BUILD" 'project\(":relay:android"\)' \
  "xpbridge/core must not depend on :relay:android directly"
forbid_pattern "$XPBRIDGE_CORE_BUILD" 'libs\.smscode\.domain' \
  "xpbridge/core must not depend on the smscode domain artifact directly"
forbid_pattern "$XPBRIDGE_CORE_BUILD" 'androidx\.compose' \
  "xpbridge/core must not depend on Compose runtime"
require_pattern "$XPBRIDGE_CORE_BUILD" 'api\(project\(":xpbridge:android:api"\)\)' \
  "xpbridge/core must expose the Xposed runtime bridge contract through :xpbridge:android:api"
require_pattern "$XPBRIDGE_ANDROID_API_BUILD" 'api\(project\(":relay:contract"\)\)' \
  "xpbridge/android/api must expose relay contract models used by its bridge signatures"
forbid_pattern "$XPBRIDGE_ANDROID_API_BUILD" 'project\(":runtime"\)|project\(":xpbridge:core"\)|project\(":relay:android"\)' \
  "xpbridge/android/api must remain independent from runtime and adapter implementations"
forbid_pattern "$XPBRIDGE_ANDROID_API_SRC" '^\s*import\s+io\.github\.magisk317\.relay\.(data|domain|platform|xpbridge)\.' \
  "xpbridge/android/api must depend only on stable relay contract models, not implementation packages"
forbid_pattern "$RELAY_CONTRACT_SRC" '\b(AppIconEncoder|XpSmsDispatchRuntimeBridge|NoopXpSmsDispatchRuntimeBridge)\b' \
  "relay/contract must not regain Android icon encoding or the Xposed SMS runtime bridge API"
require_pattern "$RUNTIME_BUILD" 'implementation\(project\(":xpbridge:android:api"\)\)' \
  "runtime must implement the Xposed SMS bridge through :xpbridge:android:api"

forbid_pattern "$MOBILE_UI_BUILD" 'project\(":xpbridge:core"\)' \
  "mobile/ui must not depend on :xpbridge:core directly"
forbid_pattern "$MOBILE_UI_BUILD" 'project\(":runtime"\)' \
  "mobile/ui must not depend on :runtime directly"
forbid_pattern "$MOBILE_UI_BUILD" 'project\(":relay:engine"\)' \
  "mobile/ui must depend on the forward engine-api artifact, not :relay:engine implementation"
require_pattern "$MOBILE_UI_BUILD" 'implementation\(libs\.forward\.engine\.api\)' \
  "mobile/ui must depend on the forward engine-api artifact for engine contracts"
forbid_pattern "$MOBILE_UI_BUILD" 'libs\.forward\.sender\.(github|play)' \
  "mobile/ui must depend on the forward-sender-api artifact, not the flavor-specific sender implementation artifacts"
require_pattern "$MOBILE_UI_BUILD" 'implementation\(libs\.forward\.sender\.api\)' \
  "mobile/ui must depend on the forward-sender-api artifact for sender configuration contracts"
forbid_pattern "$MOBILE_UI_BUILD" 'libs\.smscode\.verification' \
  "mobile/ui must not depend on the smscode verification artifacts directly"
forbid_pattern "$MOBILE_UI_SRC" '^\s*import\s+io\.github\.magisk317\.relay\.sender\.(BarkUtils|DingtalkGroupRobotUtils|DingtalkInnerRobotUtils|EmailUtils|FeishuAppUtils|FeishuUtils|GotifyUtils|NtfyUtils|PushplusUtils|ServerchanUtils|PushdeerUtils|SmsUtils|SocketUtils|TelegramUtils|UrlSchemeUtils|WebhookUtils|WeworkAgentUtils|WeworkRobotUtils|DefaultSenderDispatcher|SenderRuntimeInstaller)' \
  "mobile/ui must use stable sender APIs/facades instead of importing relay/sender implementation classes"
forbid_pattern "$MOBILE_UI_SRC" '^\s*import\s+io\.github\.magisk317\.relay\.sender\.config\.' \
  "mobile/ui sender forms must use SenderSettingDrafts/SenderSettingSchemas instead of importing concrete sender config models"
check_mobile_feature_dependencies
forbid_pattern "$MOBILE_FEATURE_DIR" '^\s*import\s+io\.github\.magisk317\.relay\.ui\.nav\.' \
  "mobile feature modules must not import mobile/ui navigation contracts; receive callbacks from :mobile:ui instead"
forbid_pattern "$MOBILE_FEATURE_DIR" '^\s*import\s+androidx\.navigation\.' \
  "mobile feature modules must not own navigation graphs or controllers; route composition stays in :mobile:ui"
forbid_pattern "$MOBILE_FEATURE_DIR" '^\s*import\s+io\.github\.magisk317\.relay\.android\.data\.mapper\.' \
  "mobile feature modules must not import platform DB mappers; repositories expose domain DTOs"
forbid_pattern "$MOBILE_FEATURE_DIR" '^\s*import\s+io\.github\.magisk317\.relay\.android\.data\.db\.legacy\.entity\.' \
  "mobile feature modules must not import legacy DB entities; repositories expose domain DTOs"
forbid_pattern "$VERSION_CATALOG" '(^haze\s*=|^haze-|dev\.chrisbanes\.haze)' \
  "version catalog must not keep haze/blur aliases after the lightweight shell migration"
# Entities are the shared smscode domain model (SmsMsg implements
# runtime.contract.record.SmsMsgRecord), so UI modules may hold entity types -
# but the Room API itself must stay behind the repositories.
for ui_src in "$MOBILE_UI_SRC" "$MOBILE_FEATURE_DIR"/*/src; do
  forbid_pattern "$ui_src" '^\s*import\s+androidx\.room\.' \
    "mobile UI must not import androidx.room; persistence API stays behind AppConfigRepository"
done

for source_dir in "${MOBILE_SOURCE_DIRS[@]}"; do
  forbid_pattern "$source_dir" '^\s*import\s+dev\.chrisbanes\.haze\.' \
    "mobile source must not import Haze; use static surfaces/scrims in the lightweight shell"
  forbid_pattern "$source_dir" '\b(SubcomposeAsyncImage|rememberAsyncImagePainter|AppIconLoader|AppIconImage)\b' \
    "mobile source must not reintroduce composition-time app icon loaders; use AppIconCache and bitmap UI state"
done

forbid_pattern "$RELAY_ANDROID_BUILD" 'project\(":relay:engine"\)' \
  "relay/android must depend on the forward engine-api artifact, not :relay:engine implementation"
require_pattern "$RELAY_ANDROID_BUILD" 'implementation\(libs\.forward\.engine\.api\)' \
  "relay/android must depend on the forward engine-api artifact for engine contracts"
require_pattern "$RELAY_ANDROID_BUILD" 'add\("githubImplementation", libs\.forward\.sender\.github\)' \
  "relay/android may bridge the sender github implementation only through the github flavor"
require_pattern "$RELAY_ANDROID_BUILD" 'add\("playImplementation", libs\.forward\.sender\.play\)' \
  "relay/android may bridge the sender play implementation only through the play flavor"
forbid_pattern "$RELAY_ANDROID_BUILD" 'implementation\(libs\.forward\.sender\.(github|play)\)|api\(libs\.forward\.sender\.(github|play)\)' \
  "relay/android must reach the sender implementation artifacts only through flavor-specific adds"
forbid_pattern "$RELAY_ANDROID_BUILD" 'implementation\(libs\.xposed\.kit\)' \
  "relay/android must not package the xposed kit for every flavor"
require_pattern "$RELAY_ANDROID_BUILD" 'add\("\$\{flavor\}Implementation", libs\.xposed\.kit\)' \
  "relay/android must package the xposed kit only through Xposed flavor-specific dependencies"
require_pattern "$MATRIX_FEATURE_BUILD" 'implementation\(project\(":relay:matrix-e2ee"\)\)' \
  "the Matrix dynamic feature must consume the product-owned Matrix E2EE implementation"
# The GitHub flavor carries no E2EE code: the implementation arrives at runtime
# from the matrix-e2ee-plugin APK. The matching relay/sender guard moved into
# the forward-kit repository with Wave 3 (its own module-boundary gate).
require_pattern "$MATRIX_PLUGIN_BUILD" 'implementation\(project\(":relay:matrix-e2ee"\)\)' \
  "the Matrix E2EE plugin APK must consume the product-owned Matrix E2EE implementation"
require_pattern "$MATRIX_PLUGIN_BUILD" 'compileOnly\(libs\.forward\.sender\.api\)' \
  "the Matrix E2EE plugin APK must compile against the forward-sender-api artifact only (compileOnly, providers stay in the host dex)"
forbid_pattern "$MATRIX_PLUGIN_BUILD" 'libs\.forward\.sender\.(github|play)|project\(":app"\)|project\(":features:matrix_e2ee"\)' \
  "the Matrix E2EE plugin APK must stay independent from the app, the sender implementation module, and the dynamic feature"
forbid_pattern "$MATRIX_PLUGIN_BUILD" 'libs\.play\.feature\.delivery' \
  "the Matrix E2EE plugin APK must not depend on Play Feature Delivery"
forbid_pattern "$RELAY_MATRIX_E2EE_BUILD" 'libs\.forward\.sender\.(github|play)' \
  "relay/matrix-e2ee must use sender host ports and must not depend on the sender implementation artifacts"
forbid_pattern "$RELAY_MATRIX_E2EE_BUILD" 'project\(":app"\)|project\(":features:matrix_e2ee"\)' \
  "relay/matrix-e2ee must remain independent from app and dynamic-feature entrypoints"
forbid_pattern "$MATRIX_FEATURE_SRC" '^\s*import\s+org\.matrix\.rustcomponents\.sdk\.' \
  "the Matrix dynamic feature must remain a thin bridge to relay/matrix-e2ee"
forbid_pattern "$MATRIX_PLUGIN_SRC" '^\s*import\s+org\.matrix\.rustcomponents\.sdk\.' \
  "the Matrix E2EE plugin entry must remain a thin bridge to relay/matrix-e2ee"
forbid_pattern "$MATRIX_PLUGIN_SRC" '\b(MatrixE2eeUtils|MatrixUtils|SenderRuntimeInstaller|SmsUtils|DefaultSenderDispatcher)\b' \
  "the Matrix E2EE plugin entry must use sender api contracts, not sender implementation classes"
forbid_pattern "$MATRIX_FEATURE_BUILD" 'libs\.matrix\.sdk\.android|rustls-platform-verifier' \
  "the Matrix dynamic feature must not duplicate relay/matrix-e2ee SDK dependencies"

require_pattern "$RUNTIME_BUILD" 'implementation\(libs\.smscode\.domain\)' \
  "runtime must depend on the smscode domain artifact"
forbid_pattern "$RUNTIME_BUILD" 'libs\.forward\.sender\.(github|play)' \
  "runtime must not depend on the sender implementation artifacts directly"
forbid_pattern "$RUNTIME_SRC" '^\s*import\s+io\.github\.magisk317\.relay\.sender\.' \
  "runtime must use relay/engine:api SenderDispatcher services instead of importing relay/sender implementation packages"
forbid_pattern "$RUNTIME_SRC" '\b(RemoteSyncRepository|RemoteConfigSnapshot|pushConfigSnapshot|pullConfigSnapshot|ConfigSnapshotPushResult)\b' \
  "runtime must not reintroduce legacy shared cloud snapshot sync APIs"

# Constraint: no legacy/forwarder directories in runtime (docs/ARCHITECTURE.md constraint #4)
for dir in "$RUNTIME_SRC/main/java/io/github/magisk317/relay/legacy" \
           "$RUNTIME_SRC/main/java/io/github/magisk317/relay/forwarder"; do
  if [[ -d "$dir" ]]; then
    violations+=("runtime must not contain legacy/forwarder directories: $dir")
  fi
done

# --- ui-kit shape checks retired with Wave 2 ---
# Billing isolation and the single-root-build rule are enforced by
# shared/magisk-ui-kit's own CI now; the source no longer lands in this build.

if [[ "${#violations[@]}" -ne 0 ]]; then
  printf 'Module boundary verification failed:\n' >&2
  printf ' - %s\n' "${violations[@]}" >&2
  exit 1
fi

echo "Module boundary verification passed."
