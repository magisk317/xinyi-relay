#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
source "$ROOT_DIR/scripts/utils/regex_helpers.sh"
PARENT_SETTINGS="$ROOT_DIR/settings.gradle.kts"
RULES_DIR="$ROOT_DIR/smscode/rules"

violations=()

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

# Wave 3 retired the smscode-core and forward/core gitlinks: the kits publish
# Maven artifacts and the parent build must not re-embed their sources.
forbid_pattern "$PARENT_SETTINGS" '":smscode-core|":magisk-forward-core' \
  "settings.gradle.kts must not re-embed the smscode-core/forward-core kits (artifact-first Wave 3)"

if [[ ! -f "$RULES_DIR/_meta/rules-index.json" ]]; then
  violations+=("smscode-rules must provide _meta/rules-index.json")
fi
if [[ ! -d "$RULES_DIR/rules" ]]; then
  violations+=("smscode-rules must provide rules/")
fi
if [[ -f "$RULES_DIR/settings.gradle.kts" || -f "$RULES_DIR/build.gradle.kts" ]]; then
  violations+=("smscode-rules must stay a content-only submodule, not a Gradle module")
fi

if [[ "${#violations[@]}" -ne 0 ]]; then
  printf 'Embedded submodule verification failed:\n' >&2
  printf ' - %s\n' "${violations[@]}" >&2
  exit 1
fi

echo "Embedded submodule verification passed."
