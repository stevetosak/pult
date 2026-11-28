package net.tosak.pult.bridge

import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import mobile.Mobile

/** Receives the banners a Machine sends during a login, on a Go thread. */
fun interface BannerListener {
    fun onBanner(machineId: String, text: String)
}

/** Receives the output of an output Run, on a Go thread, one call at a time. */
fun interface OutputListener {
    /** [data] is valid only during the call. [stream] is [STDOUT] or [STDERR]. */
    fun onOutput(stream: Int, data: ByteArray)

    companion object {
        const val STDOUT = 1
        const val STDERR = 2
    }
}

/**
 * The Core for Kotlin: suspend calls over the Bridge (ADR 0005). Local calls
 * run on [Dispatchers.IO]; network calls wait on their own thread and are
 * cancelled with their coroutine. Every failure is a [PultError].
 */
class PultCore private constructor(private val core: mobile.Core) {

    suspend fun machines(): List<Machine> = local {
        BridgeJson.decodeFromString(ListSerializer(Machine.serializer()), core.machines())
    }

    suspend fun addMachine(name: String, address: String, user: String): Machine = local {
        BridgeJson.decodeFromString(Machine.serializer(), core.addMachine(name, address, user))
    }

    suspend fun removeMachine(id: String) = local { core.removeMachine(id) }

    /** Pins the key of an [PultError.Unpinned] error, unchanged. */
    suspend fun pinHostKey(machineId: String, unpinned: PultError.Unpinned) =
        local { core.pinHostKey(machineId, unpinned.rawKey.toString()) }

    /** Confirms the Action as the Machine listed it, unchanged. */
    suspend fun confirmAction(machineId: String, action: MachineAction) =
        local { core.confirmAction(machineId, action.raw.toString()) }

    suspend fun history(machineId: String): List<Run> = local {
        BridgeJson.decodeFromString(ListSerializer(Run.serializer()), core.history(machineId))
    }

    suspend fun connect(machineId: String) {
        val call = core.connect(machineId)
        awaitHandle(call::waitResult, call::cancel)
    }

    suspend fun actions(machineId: String): List<MachineAction> {
        val call = core.actions(machineId)
        val text = awaitHandle(call::waitResult, call::cancel)
        return decodeActions(text)
    }

    suspend fun run(
        machineId: String,
        action: MachineAction,
        values: Map<String, String>,
        output: OutputListener,
    ): Exit {
        val valuesJson = BridgeJson.encodeToString(MapSerializer(String.serializer(), String.serializer()), values)
        val call = core.run(machineId, action.raw.toString(), valuesJson) { stream, data ->
            output.onOutput(stream.toInt(), data)
        }
        return BridgeJson.decodeFromString(Exit.serializer(), awaitHandle(call::waitResult, call::cancel))
    }

    fun close() = runCatching { core.close() }.getOrElse { throw PultError.from(it) }

    private suspend fun <T> local(block: () -> T): T = withContext(Dispatchers.IO) {
        try {
            block()
        } catch (e: Exception) {
            throw PultError.from(e)
        }
    }

    companion object {
        /** The version of the Core the app was built with. */
        val version: String get() = Mobile.version()

        /** Opens the Core on the app's private directory, once per process. */
        fun open(dir: File, banners: BannerListener): PultCore = try {
            PultCore(Mobile.open(dir.absolutePath) { machineId, text -> banners.onBanner(machineId, text) })
        } catch (e: Exception) {
            throw PultError.from(e)
        }
    }
}
