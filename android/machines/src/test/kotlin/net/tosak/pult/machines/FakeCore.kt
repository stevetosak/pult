package net.tosak.pult.machines

import net.tosak.pult.bridge.Exit
import net.tosak.pult.bridge.HostKey
import net.tosak.pult.bridge.Machine
import net.tosak.pult.bridge.MachineAction
import net.tosak.pult.bridge.OutputListener
import net.tosak.pult.bridge.PultCore
import net.tosak.pult.bridge.PultError
import net.tosak.pult.bridge.Run

/**
 * A Core in memory for the view models' tests. [connectResult] decides what
 * the next connect does; the calls the screens made are recorded.
 */
class FakeCore : PultCore {
    val machines = mutableListOf<Machine>()
    var connectResult: () -> Unit = {}
    var addRefusal: PultError? = null
    val pinned = mutableListOf<Pair<String, PultError.Unpinned>>()
    val removed = mutableListOf<String>()
    var connects = 0

    override suspend fun machines(): List<Machine> = machines.toList()

    override suspend fun addMachine(name: String, address: String, user: String): Machine {
        addRefusal?.let { throw it }
        return Machine(id = "m${machines.size + 1}", name = name, address = address, user = user).also(machines::add)
    }

    override suspend fun removeMachine(id: String) {
        removed += id
        machines.removeAll { it.id == id }
    }

    override suspend fun pinHostKey(machineId: String, unpinned: PultError.Unpinned) {
        pinned += machineId to unpinned
        val i = machines.indexOfFirst { it.id == machineId }
        machines[i] = machines[i].copy(hostKey = unpinned.key)
    }

    override suspend fun connect(machineId: String) {
        connects++
        connectResult()
    }

    override suspend fun confirmAction(machineId: String, action: MachineAction) = error("not used")
    override suspend fun history(machineId: String): List<Run> = error("not used")
    override suspend fun actions(machineId: String): List<MachineAction> = error("not used")
    override suspend fun run(machineId: String, action: MachineAction, values: Map<String, String>, output: OutputListener): Exit =
        error("not used")
    override fun close() {}
}

/** Errors as the Bridge sends them, decoded by the real decoder. */
object Errors {
    private fun key(fp: String) = """{"algorithm":"ssh-ed25519","fingerprint":"$fp","wire":"AAAA"}"""

    fun unpinned(fp: String = "SHA256:first") =
        PultError.from(Exception("""{"code":"unpinned","message":"not confirmed","key":${key(fp)}}""")) as PultError.Unpinned

    fun keyChanged() = PultError.from(
        Exception("""{"code":"hostKeyChanged","message":"changed","key":${key("SHA256:new")},"pinned":${key("SHA256:old")}}"""),
    ) as PultError.HostKeyChanged

    fun invalid(message: String) = PultError.from(Exception("""{"code":"invalid","message":"$message"}"""))

    val laptopKey = HostKey("ssh-ed25519", "SHA256:first")
}
