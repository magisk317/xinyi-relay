# Plugin marketplace catalog

`catalog.json` is the shape of the document the hosted marketplace serves;
it is **not** the live catalog. The live catalog is whatever the newest
`xinyi-plugin-catalog/<version>/catalog.json` package in this project's
GitLab generic package registry holds. `scripts/ci/message_plane_plugin_publish.sh`
regenerates and publishes it (real sha256 taken from the APK it just built)
every time the message-plane plugin publishes; entries of other plugin ids
found in the previous document are carried over verbatim.

## How hosts resolve it

1. `GET /api/v4/projects/84113188/packages?package_name=xinyi-plugin-catalog&order_by=created_at&sort=desc&per_page=1`
   (anonymous; the project is public) → newest package version.
2. `GET /api/v4/projects/84113188/packages/generic/xinyi-plugin-catalog/<version>/catalog.json`
   → the document below.

The wire schema and every trust rule (gitlab.com-only `fileUrl`, mandatory
64-hex `sha256`, schema gate, strictly-newer pinning) are owned by
`RelayMarketCatalogContract` in `:relay:contract`; this file is illustrative
only and its placeholder sha256 intentionally fails the host sanitizer.

## Trust model

- A plugin APK is only loadable when it carries the host's release signing
  certificate (loader-enforced before any plugin code runs), so the catalog
  stays official-only; there is no third-party source support by design.
- Each entry pins the APK's sha256: the download is verified against it and
  fails closed before signature/manifest checks.
- Downloads must be `https` on a host in `ALLOWED_DOWNLOAD_HOSTS`.

## Publishing a new plugin version

Bump the `message-plane-plugin` line in `gradle/libs.versions.toml` and land
it on `beta`; the `message-plane-plugin:sync` job builds the APK with the
release keystore, uploads APK + `.sha256` sidecar, then regenerates and
publishes the catalog entry. Hosts pick it up on the next catalog sync
without a host rebuild.
