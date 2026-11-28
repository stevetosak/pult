package net.tosak.pult.bridge

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/**
 * An error of the Core, decoded from the Bridge's JSON error text (ADR 0005).
 * Screens match on the subclass, never on the message.
 */
sealed class PultError(message: String) : Exception(message) {
    /** The Machine has no host key pin; [key] is what it showed. */
    class Unpinned(message: String, val key: HostKey, internal val rawKey: JsonObject) : PultError(message)

    /** The Machine showed another key than the pinned one. */
    class HostKeyChanged(message: String, val shown: HostKey, val pinned: HostKey) : PultError(message)

    class NotConfirmed(message: String) : PultError(message)
    class WrongKind(message: String) : PultError(message)
    class ConnectionLost(message: String) : PultError(message)

    /** The call was stopped; [exitCode] is the command's, when one arrived. */
    class Stopped(message: String, val exitCode: Int?) : PultError(message)
    class NotFound(message: String) : PultError(message)

    /**
     * The Core refused an input before it did anything. [faults] maps a field
     * to its fault; for the values of a Run the field is the Parameter's name.
     */
    class Invalid(message: String, val faults: Map<String, String> = emptyMap()) : PultError(message)

    /** A fault in the Core; [detail] is the Go stack. */
    class Panic(message: String, val detail: String) : PultError(message)
    class Internal(message: String) : PultError(message)

    companion object {
        /** Decodes an exception the Bridge threw; anything else is Internal. */
        fun from(e: Throwable): PultError {
            if (e is PultError) return e
            val text = e.message ?: return Internal(e.toString())
            val json = runCatching { BridgeJson.decodeFromString(ErrorJson.serializer(), text) }.getOrNull()
                ?: return Internal(text)
            val m = json.message
            fun key(o: JsonObject?) = o?.let { BridgeJson.decodeFromJsonElement(HostKey.serializer(), it) }
            return when (json.code) {
                "unpinned" -> json.key?.let { Unpinned(m, key(it)!!, it) } ?: Internal(m)
                "hostKeyChanged" -> {
                    val shown = key(json.key)
                    val pinned = key(json.pinned)
                    if (shown != null && pinned != null) HostKeyChanged(m, shown, pinned) else Internal(m)
                }
                "notConfirmed" -> NotConfirmed(m)
                "wrongKind" -> WrongKind(m)
                "connectionLost" -> ConnectionLost(m)
                "stopped" -> Stopped(m, json.exitCode)
                "notFound" -> NotFound(m)
                "invalid" -> Invalid(m, json.faults.associate { it.field to it.message })
                "panic" -> Panic(m, json.detail)
                else -> Internal(m)
            }
        }
    }
}

@Serializable
private data class ErrorJson(
    val code: String,
    val message: String = "",
    val key: JsonObject? = null,
    val pinned: JsonObject? = null,
    val exitCode: Int? = null,
    val detail: String = "",
    val faults: List<FaultJson> = emptyList(),
)

@Serializable
private data class FaultJson(val field: String, val message: String)
