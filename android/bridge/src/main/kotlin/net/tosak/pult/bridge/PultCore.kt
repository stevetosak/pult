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

/** Receives an output Run, on a Go thread, one call at a time. */
fun interface OutputListener {
    /** The Run's id in the history ([Run.id]), before its command starts. */
    fun onStarted(runId: String) {}

    /** [data] is valid only during the call. [stream] is [STDOUT] or [STDERR]. */
    fun onOutput(stream: Int, data: ByteArray)

    companion object {
        const val STDOUT = 1
        const val STDERR = 2
    }
}

/** Receives a terminal's events, on a Go thread, one call at a time. */
interface TerminalListener {
    /** The login is done; keys can be written. */
    fun onOpened()

    /** Output for the terminal component; [data] is valid only during the call. */
    fun onOutput(data: ByteArray)
}

/**
 * A terminal Run or the Shell (ADR 0005). It starts at once; [write] is an
 * error until [TerminalListener.onOpened]. [await] returns when the process
 * ends; cancelling its coroutine hangs up.
 */
interface TerminalSession {
    fun write(keys: ByteArray)

    /** Before the terminal is open, sets the size it opens with. */
    fun resize(rows: Int, cols: Int)

    /** Hangs up, also during the login. */
    fun hangUp()

    suspend fun await(): Exit
}

/**
 * The Core for Kotlin (ADR 0005). Every failure is a [PultError]. Screens and
 * their tests depend on this interface; [open] gives the one over the Bridge.
 */
interface PultCore {
    suspend fun machines(): List<Machine>
    suspend fun addMachine(name: String, address: String, user: String): Machine

    /** Changes the Machine's name, address and user; its host key and Action pins stay. */
    suspend fun editMachine(id: String, name: String, address: String, user: String): Machine
    suspend fun removeMachine(id: String)

    /** Pins the key of an [PultError.Unpinned] error, unchanged. */
    suspend fun pinHostKey(machineId: String, unpinned: PultError.Unpinned)

    /** Confirms the Action as the Machine listed it, unchanged. */
    suspend fun confirmAction(machineId: String, action: MachineAction)
    suspend fun history(machineId: String): List<Run>

    /**
     * Connects to the Machine, or returns at once when it is connected. Throws
     * [PultError.Unpinned] for a Machine with no host key pin and
     * [PultError.HostKeyChanged] for a changed key.
     */
    suspend fun connect(machineId: String)
    suspend fun actions(machineId: String): List<MachineAction>
    suspend fun run(machineId: String, action: MachineAction, values: Map<String, String>, output: OutputListener): Exit

    /** Starts an Action of the Kind terminal; the history keeps the Run, never what is typed. */
    fun startTerminalRun(
        machineId: String,
        action: MachineAction,
        values: Map<String, String>,
        rows: Int,
        cols: Int,
        listener: TerminalListener,
    ): TerminalSession

    /** Opens the Machine's login shell; it is not a Run. */
    fun shell(machineId: String, rows: Int, cols: Int, listener: TerminalListener): TerminalSession
    fun close()

    companion object {
        /** The version of the Core the app was built with. */
        val version: String get() = Mobile.version()

        /** Opens the Core on the app's private directory, once per process. */
        fun open(dir: File, banners: BannerListener): PultCore = try {
            BridgeCore(Mobile.open(dir.absolutePath) { machineId, text -> banners.onBanner(machineId, text) })
        } catch (e: Exception) {
            throw PultError.from(e)
        }
    }
}

/**
 * The Core over the Bridge. Local calls run on [Dispatchers.IO]; network calls
 * wait on their own thread and are cancelled with their coroutine.
 */
private class BridgeCore(private val core: mobile.Core) : PultCore {

    override suspend fun machines(): List<Machine> = local {
        BridgeJson.decodeFromString(ListSerializer(Machine.serializer()), core.machines())
    }

    override suspend fun addMachine(name: String, address: String, user: String): Machine = local {
        BridgeJson.decodeFromString(Machine.serializer(), core.addMachine(name, address, user))
    }

    override suspend fun editMachine(id: String, name: String, address: String, user: String): Machine = local {
        BridgeJson.decodeFromString(Machine.serializer(), core.editMachine(id, name, address, user))
    }

    override suspend fun removeMachine(id: String) = local { core.removeMachine(id) }

    override suspend fun pinHostKey(machineId: String, unpinned: PultError.Unpinned) =
        local { core.pinHostKey(machineId, unpinned.rawKey.toString()) }

    override suspend fun confirmAction(machineId: String, action: MachineAction) =
        local { core.confirmAction(machineId, action.raw.toString()) }

    override suspend fun history(machineId: String): List<Run> = local {
        BridgeJson.decodeFromString(ListSerializer(Run.serializer()), core.history(machineId))
    }

    override suspend fun connect(machineId: String) {
        val call = core.connect(machineId)
        awaitHandle(call::waitResult, call::cancel)
    }

    override suspend fun actions(machineId: String): List<MachineAction> {
        val call = core.actions(machineId)
        val text = awaitHandle(call::waitResult, call::cancel)
        return decodeActions(text)
    }

    override suspend fun run(
        machineId: String,
        action: MachineAction,
        values: Map<String, String>,
        output: OutputListener,
    ): Exit {
        val call = core.run(machineId, action.raw.toString(), encodeValues(values), adapt(output))
        return BridgeJson.decodeFromString(Exit.serializer(), awaitHandle(call::waitResult, call::cancel))
    }

    override fun startTerminalRun(
        machineId: String,
        action: MachineAction,
        values: Map<String, String>,
        rows: Int,
        cols: Int,
        listener: TerminalListener,
    ): TerminalSession = BridgeTerminal(
        core.startTerminalRun(machineId, action.raw.toString(), encodeValues(values), rows.toLong(), cols.toLong(), adapt(listener)),
    )

    override fun shell(machineId: String, rows: Int, cols: Int, listener: TerminalListener): TerminalSession =
        BridgeTerminal(core.shell(machineId, rows.toLong(), cols.toLong(), adapt(listener)))

    override fun close() = runCatching { core.close() }.getOrElse { throw PultError.from(it) }

    private suspend fun <T> local(block: () -> T): T = withContext(Dispatchers.IO) {
        try {
            block()
        } catch (e: Exception) {
            throw PultError.from(e)
        }
    }
}

private fun encodeValues(values: Map<String, String>): String =
    BridgeJson.encodeToString(MapSerializer(String.serializer(), String.serializer()), values)

private fun adapt(listener: OutputListener) = object : mobile.Output {
    override fun started(runID: String) = listener.onStarted(runID)
    override fun write(stream: Long, data: ByteArray) = listener.onOutput(stream.toInt(), data)
}

private fun adapt(listener: TerminalListener) = object : mobile.TerminalOutput {
    override fun opened() = listener.onOpened()
    override fun write(data: ByteArray) = listener.onOutput(data)
}

private class BridgeTerminal(private val terminal: mobile.Terminal) : TerminalSession {
    override fun write(keys: ByteArray) = bridged { terminal.write(keys) }
    override fun resize(rows: Int, cols: Int) = bridged { terminal.resize(rows.toLong(), cols.toLong()) }
    override fun hangUp() = bridged { terminal.close() }

    override suspend fun await(): Exit =
        BridgeJson.decodeFromString(Exit.serializer(), awaitHandle(terminal::waitResult, cancel = { runCatching { terminal.close() } }))

    private fun bridged(block: () -> Unit) = try {
        block()
    } catch (e: Exception) {
        throw PultError.from(e)
    }
}
