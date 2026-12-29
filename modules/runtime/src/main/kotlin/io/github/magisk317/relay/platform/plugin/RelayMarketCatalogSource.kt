package io.github.magisk317.relay.platform.plugin

import io.github.magisk317.relay.contract.plugin.RelayMarketBridge
import io.github.magisk317.relay.contract.plugin.RelayMarketCatalogContract
import io.github.magisk317.xposed.logging.MagiskOtel
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Syncs the hosted plugin marketplace. A GitLab package-index pointer picks
 * the newest `catalog.json` from the generic package registry; the document
 * is then parsed, sanitized and published on [RelayMarketBridge] for the
 * plugin-center page and the catalog-pinned loader paths.
 *
 * Every failure mode (no network, empty registry, malformed document) keeps
 * the previous listings in place and only reports to Otel: with no listing
 * the loaders stay on their compile-time pins, so the marketplace is
 * strictly additive and its absence is never load-bearing.
 */
object RelayMarketCatalogSource {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var installed = false

    @Volatile
    private var lastAttemptAt: Long = 0L

    /** Install the bridge refresh hook and kick the first sync. Idempotent. */
    fun install() {
        if (installed) return
        installed = true
        RelayMarketBridge.refresh = { sync() }
        sync()
    }

    /** Coalescing sync trigger: page refreshes cannot hammer the registry. */
    fun sync() {
        val now = System.currentTimeMillis()
        if (now - lastAttemptAt < SYNC_COOLDOWN_MS) return
        lastAttemptAt = now
        scope.launch { syncOnce() }
    }

    private fun syncOnce() {
        val version = runCatching {
            httpClient().newCall(Request.Builder().url(RelayMarketCatalogContract.CATALOG_INDEX_URL).build())
                .execute().use { response ->
                    if (!response.isSuccessful) error("catalog index http ${response.code}")
                    response.body.string()
                }
        }.fold(
            onSuccess = { RelayMarketCatalogContract.parseLatestVersion(it) },
            onFailure = {
                report("market_index_failed", it)
                return
            },
        )
        if (version == null) {
            report("market_index_empty", null)
            return
        }
        val url = RelayMarketCatalogContract.catalogDownloadUrl(version)
        val raw = runCatching {
            httpClient().newCall(Request.Builder().url(url).build()).execute().use { response ->
                if (!response.isSuccessful) error("catalog http ${response.code}")
                response.body.string()
            }
        }.getOrElse {
            report("market_fetch_failed", it)
            return
        }
        val catalog = RelayMarketCatalogContract.parse(raw)
        if (catalog == null) {
            report("market_parse_failed", null)
            return
        }
        RelayMarketBridge.listings = RelayMarketCatalogContract.sanitize(catalog)
        RelayMarketBridge.lastSyncAt = System.currentTimeMillis()
        report("market_synced", null)
    }

    private fun httpClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(HTTP_CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(HTTP_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .callTimeout(HTTP_CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    private fun report(reason: String, error: Throwable?) {
        MagiskOtel.event(
            name = "app.monitor",
            attributes = buildMap {
                put("result", if (reason.contains("failed")) "error" else "info")
                put("reason", "message_plane_$reason")
                put("process", "app")
                error?.let { put("error_class", it.javaClass.simpleName.ifBlank { "unknown" }) }
            },
            statusOk = !reason.contains("failed"),
        )
    }

    private const val SYNC_COOLDOWN_MS = 60_000L

    private const val HTTP_CONNECT_TIMEOUT_SECONDS = 15L
    private const val HTTP_READ_TIMEOUT_SECONDS = 30L
    private const val HTTP_CALL_TIMEOUT_SECONDS = 60L
}
