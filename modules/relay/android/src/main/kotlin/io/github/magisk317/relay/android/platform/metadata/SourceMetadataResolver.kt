package io.github.magisk317.relay.android.platform.metadata

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import io.github.magisk317.xposed.logging.XLog
import io.github.magisk317.forward.contract.json.RelayJson
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

object SourceMetadataResolver {
    private const val AREA_CONNECT_TIMEOUT_SECONDS = 2L
    private const val AREA_READ_WRITE_TIMEOUT_SECONDS = 2L
    private const val AREA_CALL_TIMEOUT_SECONDS = 3L
    private const val MIN_PHONE_DIGITS = 7
    private const val CHINA_COUNTRY_CODE = "86"
    private const val CHINA_MOBILE_DIGITS = 11
    private val areaCache = ConcurrentHashMap<String, String>()
    private val areaClient = OkHttpClient.Builder()
        .connectTimeout(AREA_CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(AREA_READ_WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .writeTimeout(AREA_READ_WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .callTimeout(AREA_CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    fun resolveContactName(context: Context, rawSender: String): String {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            XLog.d("Contact lookup skipped: READ_CONTACTS not granted")
            return ""
        }
        val normalized = normalizePhoneNumber(rawSender)
        if (normalized.isBlank()) return ""
        return runCatching {
            val lookupUri = Uri.withAppendedPath(
                ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                Uri.encode(normalized),
            )
            context.contentResolver.query(
                lookupUri,
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    cursor.getString(0).orEmpty().trim()
                } else {
                    ""
                }
            } ?: ""
        }.onFailure {
            XLog.w(message = "Contact lookup failed: %s", it.message ?: "unknown")
        }.getOrDefault("")
    }

    fun resolvePhoneArea(rawSender: String): String {
        val normalized = normalizePhoneNumber(rawSender)
        if (normalized.length < MIN_PHONE_DIGITS) return ""
        areaCache[normalized]?.let { return it }

        val url = "https://cx.shouji.360.cn/phonearea.php?number=$normalized"
        val request = Request.Builder().url(url).get().build()
        val area = runCatching {
            areaClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use ""
                val body = response.body.string()
                parsePhoneArea(body)
            }
        }.onFailure {
            XLog.d(message = "Phone area lookup failed for %s: %s", normalized, it.message ?: "unknown")
        }.getOrDefault("")

        if (area.isNotBlank()) {
            areaCache[normalized] = area
        }
        return area
    }

    private fun parsePhoneArea(rawBody: String): String {
        if (rawBody.isBlank()) return ""
        val start = rawBody.indexOf('{')
        val end = rawBody.lastIndexOf('}')
        if (start < 0 || end <= start) return ""
        val jsonBody = rawBody.substring(start, end + 1)
        return runCatching {
            val root = RelayJson.parseElement(jsonBody) as? JsonObject ?: return@runCatching ""
            val data = root["data"] as? JsonObject ?: return@runCatching ""
            val province = data["province"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
            val city = data["city"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
            val carrier = data["sp"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
            listOf(province, city, carrier)
                .filter { it.isNotBlank() }
                .joinToString(" ")
                .replace("\\s+".toRegex(), " ")
                .trim()
        }.getOrDefault("")
    }

    private fun normalizePhoneNumber(rawSender: String): String {
        val digitsOnly = rawSender.filter { it.isDigit() }
        if (digitsOnly.isBlank()) return ""
        return if (digitsOnly.startsWith(CHINA_COUNTRY_CODE) && digitsOnly.length > CHINA_MOBILE_DIGITS) {
            digitsOnly.removePrefix(CHINA_COUNTRY_CODE)
        } else {
            digitsOnly
        }
    }
}
