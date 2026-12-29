package io.github.magisk317.relay.contract.messageplane

/**
 * String surface of the UnifiedPush distributor <-> app protocol (the legacy
 * broadcast flavour every distributor implements), pinned to the extras table
 * at https://unifiedpush.org/developers/spec/android/ .
 *
 * Constants only, deliberately: the host-side receiver shell maps an incoming
 * [android.content.Intent] onto a [MessagePlaneEvent] right at the manifest
 * boundary, and nothing past this module ever touches Android intent types.
 */
object UnifiedPushSpec {
    /** App -> distributor: register this app under [EXTRA_INSTANCE]. */
    const val ACTION_REGISTER = "org.unifiedpush.android.distributor.REGISTER"

    /** App -> distributor: drop the registration identified by token/instance. */
    const val ACTION_UNREGISTER = "org.unifiedpush.android.distributor.UNREGISTER"

    /** Distributor -> app: a message arrived for the token's registration. */
    const val ACTION_MESSAGE = "org.unifiedpush.android.connector.MESSAGE"

    /** Distributor -> app: the endpoint (URL) for the token's registration. */
    const val ACTION_REGISTRATION_ID = "org.unifiedpush.android.connector.REGISTRATION_ID"

    /** Distributor -> app: the registration is gone (distributor-side). */
    const val ACTION_UNREGISTERED = "org.unifiedpush.android.connector.UNREGISTERED"

    /** boolean meta-data on the distributor's <application> element. */
    const val META_DISTRIBUTOR = "org.unifiedpush.android.distributor"

    /** Optional meta-data naming the callback class instead of the default. */
    const val META_CALLBACK = "org.unifiedpush.android.distributor_callback"

    /** Connector-generated token identifying one registration. */
    const val EXTRA_SELF_CLIENT_TOKEN = "self_client_token"

    /** Instance identifier: one app may register several independent clients. */
    const val EXTRA_INSTANCE = "instance"

    /** Push endpoint URL handed back by the distributor (and sent on UNREGISTER). */
    const val EXTRA_ENDPOINT = "endpoint"

    /** Raw message body (required unless [EXTRA_MESSAGE_STRING] is present). */
    const val EXTRA_MESSAGE = "message"

    /** UTF-8 message body alternative. */
    const val EXTRA_MESSAGE_STRING = "message_string"

    /** Optional sender description on MESSAGE. */
    const val EXTRA_SENDER = "sender"

    /** Optional key/value hint pairs on MESSAGE. */
    const val EXTRA_HEADERS = "headers"

    /** Distributor package name on UNREGISTERED (and REGISTRATION_ID in practice). */
    const val EXTRA_DISTRIBUTOR = "distributor"

    /** Optional human-readable reason carried on UNREGISTERED failures. */
    const val EXTRA_ERROR = "error"

    /**
     * Instance value used when the callback carries no [EXTRA_INSTANCE] extra
     * (the spec's default instance is the empty string). Never trust it on its
     * own for routing: the receiver shell attributes every callback through
     * the stored registration's self-client-token and uses the STORED
     * instance, precisely so an attacker cannot steer an unbacked default.
     */
    const val DEFAULT_INSTANCE = ""
}
