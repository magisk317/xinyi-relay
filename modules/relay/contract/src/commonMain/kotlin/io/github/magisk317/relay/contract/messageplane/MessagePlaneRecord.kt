package io.github.magisk317.relay.contract.messageplane

/**
 * Record-plane identity of message-plane (B leg) traffic.
 *
 * The record plane classifies every `forward_event` row through its single
 * `msg_type` Int (0 SMS / 1 app notify / 2 call notify in the kit). Message
 * plane pushes are neither SMS nor notifications, so they own the next value
 * of that axis instead of riding on an existing category; the kit entity and
 * Room schema are untouched because `msg_type` is an open Int column.
 */
object MessagePlaneRecord {
    /** `forward_event.msg_type` value for one inbound message-plane push. */
    const val MSG_TYPE = 3
}
