package io.github.magisk317.relay.data.repository

import io.github.magisk317.forward.contract.constant.AppSourceMode
import io.github.magisk317.forward.contract.constant.SenderSubscription
import io.github.magisk317.forward.contract.json.RelayJson
import io.github.magisk317.relay.contract.settings.ControlPlaneConfigMigrator
import io.github.magisk317.relay.contract.settings.ControlPlaneConfigSnapshot
import io.github.magisk317.relay.contract.settings.ForwardTypeGateSnapshot
import io.github.magisk317.relay.contract.settings.MessageTypeGateSnapshot
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

private val LEGACY_SENDER_SUBSCRIPTION_FIELDS = setOf(
    "receiveCode",
    "receiveNonCode",
    "receiveAppNotify",
    "receiveCallNotify",
)

private val LEGACY_APP_SOURCE_FIELDS = setOf("forwarding", "forwardingConfigured")

private fun isKnownSenderSubscription(value: String): Boolean =
    value in SenderSubscription.entries.map { it.name.lowercase() }

internal fun migrateLegacyControlPlaneMirror(legacy: JsonObject): JsonElement {
    val currentControlPlane = legacy["controlPlane"]?.let { runCatching { it.jsonObject }.getOrNull() }
    val controlPlane = currentControlPlane
        ?.takeIf { it["schemaVersion"]?.jsonPrimitive?.intOrNull == ControlPlaneConfigSnapshot.CURRENT_SCHEMA_VERSION }
        ?: run {
            val general = legacy.objectAt("general")
            val verification = legacy.objectAt("verification")
            val relay = legacy.objectAt("relay")
            val message = legacy.objectAt("messageTypeGates")
            val forward = legacy.objectAt("forwardTypeGates")
            val oldMessageGates = MessageTypeGateSnapshot(
                smsCodeEnabled = message.booleanAt("smsCodeEnabled", true),
                smsPlainEnabled = message.booleanAt("smsPlainEnabled", true),
                appNotifyEnabled = message.booleanAt("appNotifyEnabled", true),
                callNotifyEnabled = message.booleanAt("callNotifyEnabled", false),
            )
            val oldForwardGates = ForwardTypeGateSnapshot(
                smsCodeEnabled = forward.booleanAt("smsCodeEnabled", true),
                smsPlainEnabled = forward.booleanAt("smsPlainEnabled", true),
                appNotifyEnabled = forward.booleanAt("appNotifyEnabled", true),
                callNotifyEnabled = forward.booleanAt("callNotifyEnabled", false),
                callNotifyFinalEnabled = forward.booleanAt("callNotifyFinalEnabled", false),
            )
            RelayJson.parseElement(
                RelayJson.encode(
                    ControlPlaneConfigSnapshot.serializer(),
                    ControlPlaneConfigMigrator.fromLegacy(
                        moduleEnabled = general.booleanAt("moduleEnabled", true),
                        verificationFeaturesEnabled = verification.booleanAt("verificationFeaturesEnabled", true),
                        externalDeliveryEnabled = relay.booleanAt("relayFeaturesEnabled", true),
                        messageGates = oldMessageGates,
                        forwardGates = oldForwardGates,
                        callLocalEnabled = legacy.objectAt("specialAlerts").booleanAt("callAlertLocalEnabled", false),
                    ),
                ),
            ).jsonObject
        }
    val migratedSenders = legacy.arrayAt("senders").mapNotNull { it as? JsonObject }.map { sender ->
        val subscriptions = if (sender.containsKey("subscriptions")) {
            (sender["subscriptions"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf(::isKnownSenderSubscription) }
                ?.distinct()
                .orEmpty()
        } else {
            buildList {
                if (sender.legacyBoolean("receiveCode", true)) add(SenderSubscription.SMS_CODE.name.lowercase())
                if (sender.legacyBoolean("receiveNonCode", false)) add(SenderSubscription.SMS_PLAIN.name.lowercase())
                if (sender.legacyBoolean("receiveAppNotify", true)) add(SenderSubscription.APP_NOTIFY.name.lowercase())
                if (sender.legacyBoolean("receiveCallNotify", false)) add(SenderSubscription.CALL_NOTIFY.name.lowercase())
            }
        }
        buildJsonObject {
            sender.forEach { (key, value) ->
                if (key !in LEGACY_SENDER_SUBSCRIPTION_FIELDS) put(key, value)
            }
            put("subscriptions", JsonArray(subscriptions.map(::JsonPrimitive)))
        }
    }
    val migratedApps = legacy["deviceAppInfos"] as? JsonObject
    return buildJsonObject {
        legacy.forEach { (key, value) ->
            when (key) {
                "controlPlane" -> Unit
                "messageTypeGates", "forwardTypeGates" -> Unit
                "general" -> put(key, value.without("moduleEnabled"))
                "verification" -> put(key, value.without("verificationFeaturesEnabled"))
                "relay" -> put(key, value.without("relayFeaturesEnabled"))
                "senders" -> put(key, JsonArray(migratedSenders))
                "deviceAppInfos" -> put(key, migrateApps(migratedApps))
                else -> put(key, value)
            }
        }
        put("controlPlane", controlPlane)
        if (!legacy.containsKey("senders")) put("senders", JsonArray(emptyList()))
        if (!legacy.containsKey("deviceAppInfos")) put("deviceAppInfos", JsonObject(emptyMap()))
    }
}

private fun migrateApps(source: JsonObject?): JsonObject {
    if (source == null) return JsonObject(emptyMap())
    return buildJsonObject {
        source.forEach { (deviceId, entries) ->
            put(deviceId, JsonArray((entries as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.map { app ->
                val sourceMode = if (app.containsKey("sourceMode")) {
                    when ((app["sourceMode"] as? JsonPrimitive)?.contentOrNull) {
                        AppSourceMode.ENABLED.name -> AppSourceMode.ENABLED
                        AppSourceMode.DISABLED.name -> AppSourceMode.DISABLED
                        AppSourceMode.UNCONFIGURED.name -> AppSourceMode.UNCONFIGURED
                        else -> AppSourceMode.UNCONFIGURED
                    }
                } else {
                    when {
                        app.legacyBoolean("forwarding", false) -> AppSourceMode.ENABLED
                        app.legacyBoolean("forwardingConfigured", false) -> AppSourceMode.DISABLED
                        else -> AppSourceMode.UNCONFIGURED
                    }
                }
                buildJsonObject {
                    app.forEach { (key, value) ->
                        if (key !in LEGACY_APP_SOURCE_FIELDS) put(key, value)
                    }
                    put("sourceMode", JsonPrimitive(sourceMode.name))
                }
            }))
        }
    }
}

private fun JsonObject.objectAt(key: String): JsonObject = this[key] as? JsonObject ?: JsonObject(emptyMap())
private fun JsonObject.arrayAt(key: String): JsonArray = this[key] as? JsonArray ?: JsonArray(emptyList())
private fun JsonObject.booleanAt(key: String, default: Boolean): Boolean =
    this[key]?.jsonPrimitive?.booleanOrNull ?: default

private fun JsonObject.legacyBoolean(key: String, default: Boolean): Boolean {
    val value = this[key]?.jsonPrimitive ?: return default
    return value.booleanOrNull ?: value.intOrNull?.let { it != 0 } ?: value.contentOrNull?.toBooleanStrictOrNull() ?: default
}

private fun JsonElement.without(key: String): JsonObject {
    val value = this as? JsonObject ?: return JsonObject(emptyMap())
    return JsonObject(value.filterKeys { it != key })
}
