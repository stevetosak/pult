package net.tosak.pult.bridge

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/**
 * The JSON values of the Bridge (mobile/json.go, ADR 0005). Unknown keys are
 * ignored, so a newer Core can add fields; the values Kotlin passes back (an
 * Action, a host key) are kept as they came and sent back unchanged.
 */
internal val BridgeJson = Json { ignoreUnknownKeys = true }

@Serializable
data class HostKey(
    val algorithm: String,
    val fingerprint: String,
    /** The fingerprint's hash in groups of four, as `pult host-key` prints them; the Core makes them. */
    val groups: List<String> = emptyList(),
)

@Serializable
data class Machine(
    val id: String,
    val name: String,
    val address: String,
    val user: String,
    val hostKey: HostKey? = null,
)

@Serializable
data class Param(
    val name: String,
    val title: String = "",
    val type: String,
    val default: String? = null,
    val min: Long? = null,
    val max: Long? = null,
    /** An RE2 expression that a string must match as a whole. */
    val pattern: String = "",
    val options: List<String> = emptyList(),
)

/** An Action as the Machine lists it, decoded for the screens. */
@Serializable
data class Action(
    val id: String,
    val title: String,
    val description: String = "",
    val group: String = "",
    val kind: String = "output",
    val confirm: Boolean = false,
    val params: List<Param> = emptyList(),
    val run: String,
) {
    val isTerminal: Boolean get() = kind == "terminal"
}

enum class PinState {
    @SerialName("confirmed") Confirmed,
    @SerialName("new") New,
    @SerialName("changed") Changed,
}

@Serializable
internal data class MachineActionJson(
    val action: JsonObject,
    val pin: String,
    val state: PinState,
    val confirmed: JsonObject? = null,
)

/**
 * An Action of a Machine with its pin state. [raw] is the Action exactly as
 * the Core sent it; ConfirmAction and Run take it back unchanged (ADR 0005).
 * One built in Kotlin (a test's) encodes [action] instead.
 */
class MachineAction(
    val action: Action,
    val pin: String,
    val state: PinState,
    /** The Action as the Operator confirmed it, for a changed Action. */
    val confirmed: Action? = null,
    internal val raw: JsonObject = BridgeJson.encodeToJsonElement(Action.serializer(), action).jsonObject,
)

@Serializable
data class Run(
    val id: String,
    val action: String,
    val params: Map<String, String> = emptyMap(),
    /** RFC 3339, UTC. */
    val start: String,
    val durationMs: Long,
    /** -1 when none arrived. */
    val exitCode: Int,
    val fault: String = "",
    val running: Boolean = false,
)

@Serializable
data class Exit(val exitCode: Int)

/** Decodes the result of Actions, keeping each Action as it came. */
internal fun decodeActions(text: String): List<MachineAction> =
    BridgeJson.decodeFromString(ListSerializer(MachineActionJson.serializer()), text).map { a ->
        MachineAction(
            action = BridgeJson.decodeFromJsonElement(Action.serializer(), a.action),
            pin = a.pin,
            state = a.state,
            confirmed = a.confirmed?.let { BridgeJson.decodeFromJsonElement(Action.serializer(), it) },
            raw = a.action,
        )
    }
