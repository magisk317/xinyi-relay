#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
source "$ROOT_DIR/scripts/utils/regex_helpers.sh"
ROOT_BUILD="$ROOT_DIR/build.gradle.kts"
ROOT_SETTINGS="$ROOT_DIR/settings.gradle.kts"
LEGACY_GOVERNANCE_SCRIPT="$ROOT_DIR/build-logic/src/main/kotlin/relay.dependency-governance.gradle.kts"
LEGACY_GOVERNANCE_SOURCE="$ROOT_DIR/build-logic/src/main/kotlin/RelayDependencyGovernance.kt"

fail() {
  echo "dependency governance violation: $*" >&2
  exit 1
}

for legacy_file in "$LEGACY_GOVERNANCE_SCRIPT" "$LEGACY_GOVERNANCE_SOURCE"; do
  [[ ! -e "$legacy_file" ]] \
    || fail "$(realpath --relative-to="$ROOT_DIR" "$legacy_file") must be removed after localizing dependency governance"
done

if regex_quiet 'id\("relay\.dependency-governance"\)' "$ROOT_BUILD"; then
  fail "root build must not apply relay.dependency-governance"
fi

# Single-path check: ROOT_SETTINGS is one fixed file, so the old
# `for file in "$ROOT_SETTINGS"` loop always ran exactly once (SC2066).
# Inlining keeps the behavior byte-identical.
regex_quiet 'RepositoriesMode\.FAIL_ON_PROJECT_REPOS' "$ROOT_SETTINGS" \
  || fail "$(realpath --relative-to="$ROOT_DIR" "$ROOT_SETTINGS") must reject project-level repositories"

regex_quiet 'includeGroupByRegex\("com\\\\\.github\\\\\.\.\*"\)' "$ROOT_SETTINGS" \
  || fail "JitPack must be filtered to com.github.* groups"

if regex_lines 'maven\("https://jitpack\.io"\)|maven\("https://s01\.oss\.sonatype\.org' "$ROOT_BUILD"; then
  fail "root build must not carry project repositories"
fi

# The hand-forced Java 27 ASM override retired with AGP 9.6 (the plugin
# bundles ASM 9.11.1 and lint-api 32.6.0-rc01 resolves 9.11.1). A reintroduced
# org.ow2.asm force is now itself the violation.
if regex_quiet "force\\(\"org\\.ow2\\.asm:" "$ROOT_BUILD"; then
  fail "root build must not hand-force the ASM family (AGP 9.6+ bundles ASM 9.11.1)"
fi

# Hand-written force rules are retired; security-motivated forces are only
# allowed inside the block the dependency-force workflow manages
# (BEGIN/END AUTO FORCED DEPENDENCIES).
if awk '/BEGIN AUTO FORCED DEPENDENCIES/ { skip = 1 }
        !skip && /force\(/ && !/org\.ow2\.asm/ { found = 1 }
        /END AUTO FORCED DEPENDENCIES/ { skip = 0 }
        END { exit !found }' "$ROOT_BUILD"; then
  fail "root build must only hand-force the ASM family; security forces belong in the managed block"
fi
