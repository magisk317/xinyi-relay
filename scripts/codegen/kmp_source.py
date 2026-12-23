#!/usr/bin/env python3
"""Locate a source file inside a Kotlin multiplatform module.

KMP modules keep their sources under `src/<sourceSet>/{kotlin,java}/<package>/`,
so a hardcoded `src/main/java/...` path breaks the moment a file moves into
`commonMain` or `androidMain`. Resolution therefore searches every source set
and prefers the platform-neutral one, which is where the shared contract models
live.

Wave 3 consumed the shared kits as Maven artifacts instead of gitlinks, so kit
sources are no longer in the tree. For those modules `resolve_source` falls back
to the published `-sources.jar` of the *pinned catalog version*: the generated
contracts stay tied to exactly the artifact the build compiles, and bumping the
catalog version re-generates them from the new artifact.
"""

from __future__ import annotations

import tomllib
import urllib.request
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]

# A contract that exists in more than one source set must resolve to the
# platform-neutral copy, otherwise the generators emit an Android-shaped schema.
PREFERRED_SOURCE_SETS = ("commonMain", "main", "jvmMain", "androidMain")

# Wave 3: kit modules consumed as Maven artifacts. Module path -> (GitLab Maven
# registry project id, artifact id, gradle/libs.versions.toml [versions] key).
# Only the sources the generators actually read need an entry here; add more
# when a generator starts reading another kit module.
KIT_ARTIFACTS = {
    "forward/core/contract": ("88251043", "forward-contract", "forward"),
    "forward/core/engine/api": ("88251043", "forward-engine-api", "forward"),
    "forward/core/sender/api": ("88251043", "forward-sender-api", "forward"),
}

KIT_GROUP_PATH = "io/github/magisk317/kit"


def _catalog_version(key: str) -> str:
    """Read a plain-string entry from [versions] in the version catalog."""
    with (ROOT / "gradle" / "libs.versions.toml").open("rb") as handle:
        catalog = tomllib.load(handle)
    value = catalog.get("versions", {}).get(key)
    if not isinstance(value, str):
        raise SystemExit(
            f"gradle/libs.versions.toml needs a plain [versions] entry {key!r} "
            "for the kit codegen fallback"
        )
    return value


def _materialize_kit_sources(module: str) -> Path:
    """Unpack the pinned kit artifact's sources jar into the build cache."""
    project_id, artifact, version_key = KIT_ARTIFACTS[module]
    version = _catalog_version(version_key)
    cache = ROOT / ".gradle" / "kmp-codegen-sources" / f"{artifact}-{version}"
    sources = cache / "sources"
    if not (sources.is_dir() and any(sources.iterdir())):
        jar_name = f"{artifact}-{version}-sources.jar"
        url = (
            f"https://gitlab.com/api/v4/projects/{project_id}/packages/maven/"
            f"{KIT_GROUP_PATH}/{artifact}/{version}/{jar_name}"
        )
        cache.mkdir(parents=True, exist_ok=True)
        try:
            with urllib.request.urlopen(url, timeout=120) as response:
                (cache / jar_name).write_bytes(response.read())
        except OSError as exc:
            raise SystemExit(
                f"cannot download the sources jar for {artifact}:{version} "
                f"({url}): {exc}"
            )
        with zipfile.ZipFile(cache / jar_name) as handle:
            handle.extractall(sources)
    return sources


def resolve_source(module: str, package: str, file_name: str) -> Path:
    module_root = ROOT / module
    if not module_root.is_dir():
        if module in KIT_ARTIFACTS:
            return _resolve_kit_source(module, package, file_name)
        raise SystemExit(f"cannot find module directory {module_root}")

    # `src/*/*/` covers both the `kotlin/` and the legacy `java/` source roots.
    matches = sorted(module_root.glob(f"src/*/*/{package}/{file_name}"))
    if not matches:
        raise SystemExit(
            f"cannot find {file_name} ({package}) under any source set of {module_root}"
        )

    for source_set in PREFERRED_SOURCE_SETS:
        for match in matches:
            if match.parents[2].name == source_set:
                return match
    return matches[0]


def _resolve_kit_source(module: str, package: str, file_name: str) -> Path:
    """Resolve inside an unpacked kit sources jar (`<sourceSet>/<package>/...`)."""
    kit_root = _materialize_kit_sources(module)
    matches = sorted(kit_root.glob(f"*/{package}/{file_name}"))
    if not matches:
        raise SystemExit(
            f"cannot find {file_name} ({package}) in the sources jar of "
            f"{KIT_ARTIFACTS[module][1]} pinned for {module}"
        )
    for source_set in PREFERRED_SOURCE_SETS:
        for match in matches:
            if match.parent.parent.name == source_set:
                return match
    return matches[0]
