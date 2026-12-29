package io.github.magisk317.relay.contract.messageplane

/**
 * One UnifiedPush distributor callback, already decoded from the Android
 * intent shape. The host receiver shell produces these; the message-plane
 * plugin (and, as fallback, the host defaults) decides what to do with them.
 *
 * [instance] is resolved by the receiver shell exclusively from the stored
 * registration matched by the callback's self-client-token; the raw
 * [UnifiedPushSpec.EXTRA_INSTANCE] extra is attacker-chosen and never routed.
 */
sealed interface MessagePlaneEvent {
    val instance: String
    val distributor: String

    /**
     * The distributor handed us the push [endpoint] for [instance]. The token
     * the callback was addressed to travels separately (see the receiver
     * shell) because the spec does not echo it back on this callback.
     */
    data class Registered(
        override val instance: String,
        val endpoint: String,
        override val distributor: String,
    ) : MessagePlaneEvent

    /** The distributor dropped the registration for [instance]. */
    data class Unregistered(
        override val instance: String,
        override val distributor: String,
        val error: String?,
    ) : MessagePlaneEvent

    /**
     * A message body for [instance]. [headers] carries the optional
     * key/value hint pairs; [sender] is the optional sender description.
     *
     * Value equality over the content fields (byte-wise [body] comparison):
     * the sibling events are data classes, and consumers comparing events or
     * keying them into sets/maps for the plane's dedup must not silently see
     * every Message as distinct. [toString] deliberately stays digest-only so
     * logging never dumps raw payloads.
     */
    class Message(
        override val instance: String,
        val body: ByteArray,
        val sender: String?,
        val headers: Map<String, String>,
        override val distributor: String,
    ) : MessagePlaneEvent {
        override fun toString(): String =
            "Message(instance=$instance, bytes=${body.size}, sender=$sender, distributor=$distributor)"

        override fun equals(other: Any?): Boolean =
            this === other ||
                (
                    other is Message &&
                        instance == other.instance &&
                        distributor == other.distributor &&
                        sender == other.sender &&
                        headers == other.headers &&
                        body.contentEquals(other.body)
                    )

        override fun hashCode(): Int {
            var result = instance.hashCode()
            result = 31 * result + distributor.hashCode()
            result = 31 * result + (sender?.hashCode() ?: 0)
            result = 31 * result + headers.hashCode()
            result = 31 * result + body.contentHashCode()
            return result
        }
    }
}
