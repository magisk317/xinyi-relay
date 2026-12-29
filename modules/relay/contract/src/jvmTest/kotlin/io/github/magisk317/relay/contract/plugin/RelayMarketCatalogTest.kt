package io.github.magisk317.relay.contract.plugin

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Pins the marketplace trust rules every consumer depends on: unknown-key
 * tolerant parsing, the sanitizer's allowlist behavior, the package-index
 * pointer parsing and download-url shape, and the version comparison used
 * for update hints.
 */
class RelayMarketCatalogTest {

    private val goodSha = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"

    private val sampleJson = """
        {
          "schema": 1,
          "generatedAt": "2026-12-29T00:00:00Z",
          "futureField": {"ignored": true},
          "plugins": [
            {
              "id": "message_plane",
              "version": "1.0.1",
              "fileUrl": "https://gitlab.com/api/v4/projects/84113188/packages/generic/xinyi-message-plane-plugin/1.0.1/xinyi-message-plane-plugin_v1.0.1.apk",
              "sha256": "$goodSha",
              "sizeBytes": 4242,
              "minHostVersionCode": 0,
              "badge": "official"
            },
            { "id": "plain_http", "version": "1.0", "fileUrl": "http://gitlab.com/a.apk", "sha256": "$goodSha" },
            { "id": "foreign_host", "version": "1.0", "fileUrl": "https://evil.example.com/a.apk", "sha256": "$goodSha" },
            { "id": "missing_sha", "version": "1.0", "fileUrl": "https://gitlab.com/a.apk", "sha256": "" },
            { "id": "short_sha", "version": "1.0", "fileUrl": "https://gitlab.com/a.apk", "sha256": "deadbeef" },
            { "id": "missing_version", "version": "", "fileUrl": "https://gitlab.com/a.apk", "sha256": "$goodSha" }
          ]
        }
    """.trimIndent()

    @Test
    fun parseToleratesUnknownFieldsAndSanitizeKeepsOnlyTrustedEntries() {
        val catalog = RelayMarketCatalogContract.parse(sampleJson)
        assertTrue(catalog != null)
        val kept = RelayMarketCatalogContract.sanitize(catalog!!)
        assertEquals(listOf("message_plane"), kept.map { it.id })
        assertEquals("1.0.1", kept.single().version)
        assertEquals(4242L, kept.single().sizeBytes)
    }

    @Test
    fun schemaMismatchDropsEverything() {
        val parsed = RelayMarketCatalogContract.parse(sampleJson)!!
        val catalog = RelayMarketCatalog(schema = 2, plugins = parsed.plugins)
        assertTrue(RelayMarketCatalogContract.sanitize(catalog).isEmpty())
    }

    @Test
    fun trustedUrlRule() {
        assertTrue(RelayMarketListing.isTrustedDownloadUrl("https://gitlab.com/api/v4/x"))
        assertFalse(RelayMarketListing.isTrustedDownloadUrl("http://gitlab.com/api/v4/x"))
        assertFalse(RelayMarketListing.isTrustedDownloadUrl("https://gitlab.com.evil.example/x"))
        assertFalse(RelayMarketListing.isTrustedDownloadUrl("gitlab.com/api"))
    }

    @Test
    fun pointerAndDownloadUrlsFollowTheRegistryShape() {
        assertEquals(
            "20261229.1",
            RelayMarketCatalogContract.parseLatestVersion(
                """[{"name":"xinyi-plugin-catalog","version":"20261229.1"}]""",
            ),
        )
        assertNull(RelayMarketCatalogContract.parseLatestVersion("[]"))
        assertNull(RelayMarketCatalogContract.parseLatestVersion("not json"))
        assertTrue(RelayMarketCatalogContract.CATALOG_INDEX_URL.startsWith("https://gitlab.com/"))
        assertEquals(
            "https://gitlab.com/api/v4/projects/84113188/packages/generic/xinyi-plugin-catalog/7/catalog.json",
            RelayMarketCatalogContract.catalogDownloadUrl("7"),
        )
    }

    @Test
    fun versionCompareHandlesNumericAndBlanks() {
        assertTrue(compareMarketVersions("1.0.1", "1.0.0") > 0)
        assertTrue(compareMarketVersions("1.0.10", "1.0.9") > 0)
        assertTrue(compareMarketVersions("1.0.0", "1.0.1") < 0)
        assertEquals(0, compareMarketVersions("1.0.0", "1.0"))
        assertTrue(compareMarketVersions("", "1.0") < 0)
        assertTrue(compareMarketVersions("1.0", "") > 0)
    }

    @Test
    fun bridgeListingsRoundTripAndLookup() {
        val listing = RelayMarketCatalogContract
            .sanitize(RelayMarketCatalogContract.parse(sampleJson)!!)
            .single()
        RelayMarketBridge.listings = listOf(listing)
        assertEquals(listing, RelayMarketBridge.listingFor("message_plane"))
        assertNull(RelayMarketBridge.listingFor("matrix_e2ee"))
        RelayMarketBridge.listings = emptyList()
        assertNull(RelayMarketBridge.listingFor("message_plane"))
    }
}
