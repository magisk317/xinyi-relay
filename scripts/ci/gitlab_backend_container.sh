#!/usr/bin/env bash
set -euo pipefail

usage() {
  cat >&2 <<'EOF'
Usage:
  gitlab_backend_container.sh build-arch <amd64|arm64>
  gitlab_backend_container.sh publish-manifests
  gitlab_backend_container.sh list-images
EOF
}

require_env() {
  local name=$1
  if [[ -z "${!name:-}" ]]; then
    echo "ERROR: ${name} is required" >&2
    exit 2
  fi
}

toolkit_dir="${MAGISK_CI_TOOLKIT_DIR:-$(bash scripts/resolve_ci_toolkit.sh)}"
source "$toolkit_dir/ci/optional_registry.sh"

append_proxy_build_arg() {
  local -n tag_args_ref=$1
  local build_arg_name=$2
  shift 2

  local env_name value
  for env_name in "$@"; do
    value="${!env_name:-}"
    if [[ -n "$value" ]]; then
      tag_args_ref+=(--build-arg "${build_arg_name}=${value}")
      return 0
    fi
  done
}

network_use_mirror() {
  [[ "${MAGISK_LINUX_USE_MIRROR:-true}" == "true" ]]
}

go_proxy() {
  if network_use_mirror; then
    printf '%s\n' "${GOPROXY:-https://goproxy.cn,direct}"
  else
    printf '%s\n' "https://proxy.golang.org,direct"
  fi
}

bun_registry() {
  if network_use_mirror; then
    printf '%s\n' "${BUN_CONFIG_REGISTRY:-https://registry.npmmirror.com}"
  else
    printf '%s\n' "https://registry.npmjs.org"
  fi
}

release_tags() {
  local ref_type ref_name
  if [[ -n "${CI_COMMIT_TAG:-}" ]]; then
    ref_type="tag"
    ref_name="$CI_COMMIT_TAG"
  else
    ref_type="branch"
    ref_name="${CI_COMMIT_BRANCH:-${CI_COMMIT_REF_NAME:-}}"
  fi

  eval "$(bash scripts/release/release_ref.sh parse-ref "$ref_type" "$ref_name")"
  # release_ref.sh assigns these variables through the eval above.
  # shellcheck disable=SC2154
  case "$release_kind" in
    beta)
      printf '%s\n' "beta"
      ;;
    full)
      printf '%s\n' "$release_version" "latest"
      ;;
    *)
      echo "ERROR: unsupported backend release kind: ${release_kind}" >&2
      exit 1
      ;;
  esac
}

gitlab_image() {
  require_env CI_REGISTRY_IMAGE
  printf '%s\n' "${BACKEND_GITLAB_IMAGE:-${CI_REGISTRY_IMAGE}/backend}"
}

dockerhub_image() {
  printf '%s\n' "${DOCKERHUB_IMAGE:-docker.io/${DOCKERHUB_USERNAME:-unknown}/xinyi-relay-backend}"
}

# GHCR image name, mirroring backend-publish-ghcr.yml:
# ghcr.io/${GITHUB_REPOSITORY}-backend (one registry, two arches, same tags).
ghcr_image() {
  printf '%s\n' "${GHCR_IMAGE:-ghcr.io/${GITHUB_REPOSITORY:-magisk317/xinyi-relay}-backend}"
}

# Drop the registry credential when the job ends. docker writes it to
# ~/.docker/config.json unencrypted (the "credentials are stored unencrypted"
# warning in the container jobs), and logout also clears it from any configured
# credential store, so the login window should end with the job instead of
# outliving it inside the dind container.
registry_logout() {
  [[ -n "${CI_REGISTRY:-}" ]] || return 0
  docker logout "$CI_REGISTRY" >/dev/null 2>&1 || true
}

docker_login_gitlab() {
  require_env CI_REGISTRY
  require_env CI_REGISTRY_USER
  require_env CI_REGISTRY_PASSWORD

  printf '%s' "$CI_REGISTRY_PASSWORD" \
    | docker login "$CI_REGISTRY" --username "$CI_REGISTRY_USER" --password-stdin

  # build_arch calls create_builder right after this, and create_builder
  # replaces this EXIT trap, so it re-registers registry_logout as well.
  # publish-manifests never reaches create_builder and keeps this trap.
  trap 'registry_logout' EXIT
}

backend_arches() {
  local arches="${XINYI_BACKEND_ARCHES:-amd64}"
  local arch
  for arch in $arches; do
    case "$arch" in
      amd64|arm64) printf '%s\n' "$arch" ;;
      *)
        echo "ERROR: unsupported backend arch: ${arch}" >&2
        exit 2
        ;;
    esac
  done
}

create_builder() {
  BUILDX_BUILDER="xinyi-backend-${CI_JOB_ID:-$$}"
  local -a create_args=(--name "$BUILDX_BUILDER")
  local config_file=""

  # The buildkitd container behind the docker-container driver resolves and
  # dials the registry itself: neither ~/.docker/config.json proxies on the job
  # side nor the build-args reach it, and a direct dial dies on the poisoned DNS
  # answers this network returns for docker.io / auth.docker.io (observed
  # 31.13.95.35 and 108.160.170.26, both foreign ranges, i/o timeout).
  #
  # Measured 2026-10-25 on the amd64 runner with the same two branches and no
  # --push: the proxy branch still failed, because buildkitd fetches its
  # anonymous token from auth.docker.io before any proxy-aware registry request
  # happens, so `--driver-opt env.http_proxy` does not cover that dial; the
  # mirror branch pulled oven/bun fine (115 MB tar). Mirrors rotate -- check
  # https://status.anye.xyz before swapping entries.
  #
  # 2026-12-01: during the v0.4.5 tag pipeline the amd64 build (14:07) died on
  # docker.m.daocloud.io 401 twelve minutes AFTER the arm64 build (13:55)
  # pulled the same images fine through it -- the mirror rotted mid-pipeline.
  # A full-token probe from ct101 then showed ALL candidates dead (daocloud
  # 401, 1ms.run 401, dockerproxy.net 404, dockerpull.org 404, 1panel 403,
  # rat.dev 302->401) while DIRECT registry-1.docker.io returned 200. So
  # XINYI_BACKEND_DIRECT_PULL=true now short-circuits to direct egress and is
  # the default on both build jobs; the mirror branch stays as a manual
  # fallback (flip XINYI_BACKEND_DIRECT_PULL off).
  local proxy="${HTTPS_PROXY:-${https_proxy:-${HTTP_PROXY:-${http_proxy:-}}}}"
  if [[ "${XINYI_BACKEND_DIRECT_PULL:-false}" == "true" ]]; then
    echo "buildx builder: direct egress forced by XINYI_BACKEND_DIRECT_PULL (mirrors rotted 2026-12-01, direct docker.io verified 200)"
  elif network_use_mirror; then
    config_file="$(mktemp)"
    cat > "$config_file" <<'BKC'
[registry."docker.io"]
  mirrors = ["docker.m.daocloud.io", "docker.1ms.run"]
BKC
    create_args+=(--buildkitd-config "$config_file")
    echo "buildx builder: buildkitd egress uses the docker.io mirror (verified route)"
  elif [[ -n "$proxy" ]]; then
    create_args+=(--driver-opt "env.http_proxy=$proxy" --driver-opt "env.https_proxy=$proxy")
    echo "buildx builder: mirrors disabled here; falling back to the job proxy (does not cover the auth.docker.io token fetch)"
  else
    echo "buildx builder: direct egress (no proxy, mirrors disabled by MAGISK_LINUX_USE_MIRROR)"
  fi

  docker buildx create "${create_args[@]}" --use
  if [[ -n "$config_file" ]]; then
    # config_file is local to this function: a trap that names it expands at
    # EXIT, once the scope is gone, and `set -u` then kills a job that the
    # pipeline declares allow_failure. Bind the resolved path into the trap
    # string instead of the variable name.
    trap 'rm -f "'"$config_file"'"; docker buildx rm "$BUILDX_BUILDER" >/dev/null 2>&1 || true; registry_logout' EXIT
  else
    trap 'docker buildx rm "$BUILDX_BUILDER" >/dev/null 2>&1 || true; registry_logout' EXIT
  fi
}

build_target() {
  local image=$1
  local arch=$2
  shift 2
  local build_args=("$@")
  local tag_args=()
  while IFS= read -r tag; do
    [[ -z "$tag" ]] && continue
    tag_args+=(--tag "${image}:${tag}-${arch}")
  done < <(release_tags)

  if [[ ${#tag_args[@]} -eq 0 ]]; then
    echo "ERROR: no backend image tags resolved" >&2
    return 1
  fi

  docker buildx build \
    --platform "linux/${arch}" \
    --file backend/api/Dockerfile \
    --push \
    --provenance=false \
    "${build_args[@]}" \
    "${tag_args[@]}" \
    .
}


build_arch() {
  local arch=${1:-}
  case "$arch" in
    amd64|arm64) ;;
    *)
      usage
      exit 2
      ;;
  esac

  docker_login_gitlab
  docker buildx version
  create_builder

  local gitlab_image source_url revision ref_name
  gitlab_image="$(gitlab_image)"
  source_url="${CI_PROJECT_URL:-https://gitlab.com/magisk3171/xinyi-relay}"
  revision="${CI_COMMIT_SHA:-unknown}"
  ref_name="${CI_COMMIT_REF_NAME:-${CI_COMMIT_TAG:-unknown}}"

  local build_args=(
    --build-arg "GOPROXY=$(go_proxy)"
    --build-arg "BUN_CONFIG_REGISTRY=$(bun_registry)"
  )
  append_proxy_build_arg build_args HTTP_PROXY RELAY_BUILD_HTTP_PROXY HTTP_PROXY
  append_proxy_build_arg build_args HTTPS_PROXY RELAY_BUILD_HTTPS_PROXY HTTPS_PROXY
  append_proxy_build_arg build_args ALL_PROXY RELAY_BUILD_ALL_PROXY ALL_PROXY
  append_proxy_build_arg build_args NO_PROXY RELAY_BUILD_NO_PROXY NO_PROXY
  append_proxy_build_arg build_args http_proxy RELAY_BUILD_HTTP_PROXY http_proxy HTTP_PROXY
  append_proxy_build_arg build_args https_proxy RELAY_BUILD_HTTPS_PROXY https_proxy HTTPS_PROXY
  append_proxy_build_arg build_args all_proxy RELAY_BUILD_ALL_PROXY all_proxy ALL_PROXY
  append_proxy_build_arg build_args no_proxy RELAY_BUILD_NO_PROXY no_proxy NO_PROXY

  local labels=(
    --label "org.opencontainers.image.title=xinyi-relay-backend" \
    --label "org.opencontainers.image.description=Remote backend for Xinyi Relay" \
    --label "org.opencontainers.image.source=${source_url}" \
    --label "org.opencontainers.image.revision=${revision}" \
    --label "org.opencontainers.image.ref.name=${ref_name}"
  )

  build_target "$gitlab_image" "$arch" "${build_args[@]}" "${labels[@]}"

  magisk_publish_optional_registry \
    "${XINYI_DOCKERHUB_PUBLISH:-true}" \
    "Docker Hub" \
    docker.io \
    "${DOCKERHUB_USERNAME:-}" \
    "${DOCKERHUB_TOKEN:-}" \
    build_target "$(dockerhub_image)" "$arch" "${build_args[@]}" "${labels[@]}"

  # Same build, second registry: one compile pushed to both GHCR and Docker
  # Hub (2026-12-01). GHCR credentials need a PAT with write:packages.
  magisk_publish_optional_registry \
    "${XINYI_GHCR_PUBLISH:-true}" \
    "GHCR" \
    ghcr.io \
    "${GHCR_USERNAME:-}" \
    "${GHCR_TOKEN:-}" \
    build_target "$(ghcr_image)" "$arch" "${build_args[@]}" "${labels[@]}"
}

publish_image_manifests() {
  local image=$1
  local tag
  while IFS= read -r tag; do
    [[ -z "$tag" ]] && continue
    local image_sources=()
    while IFS= read -r arch; do
      [[ -z "$arch" ]] && continue
      image_sources+=("${image}:${tag}-${arch}")
    done < <(backend_arches)
    docker buildx imagetools create --tag "${image}:${tag}" "${image_sources[@]}" || return 1
    docker buildx imagetools inspect "${image}:${tag}" || return 1
  done < <(release_tags)
}

publish_manifests() {
  docker_login_gitlab
  docker buildx version

  local gitlab_image
  gitlab_image="$(gitlab_image)"
  publish_image_manifests "$gitlab_image"

  magisk_publish_optional_registry \
    "${XINYI_DOCKERHUB_PUBLISH:-true}" \
    "Docker Hub" \
    docker.io \
    "${DOCKERHUB_USERNAME:-}" \
    "${DOCKERHUB_TOKEN:-}" \
    publish_image_manifests "$(dockerhub_image)"

  magisk_publish_optional_registry \
    "${XINYI_GHCR_PUBLISH:-true}" \
    "GHCR" \
    ghcr.io \
    "${GHCR_USERNAME:-}" \
    "${GHCR_TOKEN:-}" \
    publish_image_manifests "$(ghcr_image)"

  local signal_file="${MAGISK_TELEGRAM_IMAGE_PUBLISH_ENV_FILE:-telegram_images.env}"
  printf 'MAGISK_TELEGRAM_IMAGE_PUBLISH_OK=1\nXINYI_DOCKERHUB_PUBLISH_OK=%s\n' \
    "$MAGISK_OPTIONAL_REGISTRY_PUBLISH_OK" >"$signal_file"
  echo "Wrote publish success signal: $signal_file"
}


list_images() {
  local tag
  local gitlab
  gitlab="$(gitlab_image)"
  while IFS= read -r tag; do
    [[ -z "$tag" ]] && continue
    printf '%s:%s\n' "$gitlab" "$tag"
    if [[ "${XINYI_DOCKERHUB_PUBLISH_OK:-0}" == "1" ]]; then
      printf '%s:%s\n' "$(dockerhub_image)" "$tag"
    fi
  done < <(release_tags)
}

command=${1:-}
case "$command" in
  build-arch)
    build_arch "${2:-}"
    ;;
  publish-manifests)
    publish_manifests
    ;;
  list-images)
    list_images
    ;;
  *)
    usage
    exit 2
    ;;
esac
