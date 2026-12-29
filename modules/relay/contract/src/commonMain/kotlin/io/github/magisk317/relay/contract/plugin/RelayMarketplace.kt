package io.github.magisk317.relay.contract.plugin

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Wire format and trust rules of the hosted plugin marketplace.
 *
 * Catalog documents live in the host project's GitLab generic package
 * registry as immutable `catalog.json` packages; the package-index endpoint
 * [RelayMarketCatalogContract.CATALOG_INDEX_URL] is the mutable pointer (the
 * newest version wins), so nothing has to be overwritten in place. Entries
 * are metadata only: a plugin APK becomes installable because its signing
 * certificate matches the host (loader-enforced), and every entry is pinned
 * by sha256 so a replaced registry object fails closed. Unknown JSON fields
 * are tolerated, letting the catalog grow without stranding older hosts.
 */
@Serializable
data class RelayMarketCatalog(
    val schema: Int = 0,
    val generatedAt: String = "",
    val plugins: List<RelayMarketListing> = emptyList(),
)

/** One installable plugin version hosted at a registry [fileUrl] pinned by [sha256]. */
@Serializable
data class RelayMarketListing(
    val id: String,
    val version: String,
    val fileUrl: String,
    val sha256: String = "",
    val sizeBytes: Long = 0,
    val minHostVersionCode: Long = 0,
    val badge: String = "official",
    /** Display strings for ids this host build does not know yet. */
    val name: String = "",
    /** Short description for ids this host build does not know yet. */
    val description: String = "",
) {
    companion object {
        /** True when [url] is an https download on one of the allowed registry hosts. */
        fun isTrustedDownloadUrl(url: String): Boolean {
            if (!url.startsWith("https://")) return false
            val withoutScheme = url.substringAfter("://", missingDelimiterValue = "")
            if (withoutScheme.isEmpty()) return false
            val host = withoutScheme.substringBefore('/').substringBefore(':').lowercase()
            return host in RelayMarketCatalogContract.ALLOWED_DOWNLOAD_HOSTS
        }
    }
}

/** Schema constants, pointer/index parsing and sanitization of the marketplace. */
object RelayMarketCatalogContract {

    /** Catalog schema this host speaks; documents with other values are dropped. */
    const val SCHEMA_VERSION = 1

    /** Registry hosts plugin APKs may be downloaded from. */
    val ALLOWED_DOWNLOAD_HOSTS: Set<String> = setOf("gitlab.com")

    /** Project whose generic package registry hosts the catalog documents. */
    const val CATALOG_PROJECT_ID: String = "84113188"

    /** Generic package name whose newest version is the live catalog. */
    const val CATALOG_PACKAGE_NAME: String = "xinyi-plugin-catalog"

    private const val REGISTRY_BASE = "https://gitlab.com/api/v4/projects/$CATALOG_PROJECT_ID"

    /** Package-index list endpoint, newest catalog package first. */
    const val CATALOG_INDEX_URL: String =
        "$REGISTRY_BASE/packages?package_name=$CATALOG_PACKAGE_NAME&order_by=created_at&sort=desc&per_page=1"

    /** Generic download URL of the catalog document published as [version]. */
    fun catalogDownloadUrl(version: String): String =
        "$REGISTRY_BASE/packages/generic/$CATALOG_PACKAGE_NAME/$version/catalog.json"

    private val json = Json { ignoreUnknownKeys = true }

    private val sha256Regex = Regex("^[0-9a-fA-F]{64}$")

    /** Parse the catalog document; null on malformed input (fetcher keeps old listings). */
    fun parse(raw: String): RelayMarketCatalog? =
        runCatching { json.decodeFromString(RelayMarketCatalog.serializer(), raw) }.getOrNull()

    /** Newest catalog version from the package-index JSON; null when no catalog exists. */
    fun parseLatestVersion(indexJson: String): String? = runCatching {
        val first = (json.parseToJsonElement(indexJson) as? JsonArray)?.firstOrNull() as? JsonObject
        (first?.get("version") as? JsonPrimitive)
            ?.takeIf { it.isString }
            ?.content
            ?.takeIf { it.isNotBlank() }
    }.getOrNull()

    /** Entries this host may act on: matching schema, trusted url, pinned sha256. */
    fun sanitize(catalog: RelayMarketCatalog): List<RelayMarketListing> {
        if (catalog.schema != SCHEMA_VERSION) return emptyList()
        return catalog.plugins.filter { listing ->
            listing.id.isNotBlank() &&
                listing.version.isNotBlank() &&
                RelayMarketListing.isTrustedDownloadUrl(listing.fileUrl) &&
                listing.sha256.matches(sha256Regex)
        }
    }
}

/**
 * Newer-than comparison for dotted numeric plugin versions (1.0.10 > 1.0.9).
 * Positive when [remote] is newer than [local]; blanks never win. Non-numeric
 * segments fall back to lexicographic compare.
 */
fun compareMarketVersions(remote: String, local: String): Int {
    if (remote.trim() == local.trim()) return 0
    if (remote.isBlank()) return -1
    if (local.isBlank()) return 1
    val left = remote.trim().split('.')
    val right = local.trim().split('.')
    for (index in 0 until maxOf(left.size, right.size)) {
        val a = left.getOrNull(index) ?: "0"
        val b = right.getOrNull(index) ?: "0"
        val aNum = a.toLongOrNull()
        val bNum = b.toLongOrNull()
        val order = if (aNum != null && bNum != null) aNum.compareTo(bNum) else a.compareTo(b)
        if (order != 0) return order
    }
    return 0
}

/**
 * Runtime-published marketplace state, same static-bridge mold as
 * [RelayPluginCenterBridge] because feature UI modules cannot import `:runtime`.
 */
object RelayMarketBridge {

    /** Sanitized listings of the last successful sync. */
    @Volatile
    var listings: List<RelayMarketListing> = emptyList()

    /** Wall-clock millis of the last successful sync, 0 before the first. */
    @Volatile
    var lastSyncAt: Long = 0L

    /**
     * Refresh hook the runtime installs (background fetch with an internal
     * cooldown); the plugin-center page triggers it on entry. Null only before
     * app bootstrap finished.
     */
    @Volatile
    var refresh: (() -> Unit)? = null

    fun listingFor(id: String): RelayMarketListing? = listings.find { it.id == id }
}
