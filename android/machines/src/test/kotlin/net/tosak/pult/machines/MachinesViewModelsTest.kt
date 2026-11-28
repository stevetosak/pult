package net.tosak.pult.machines

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import net.tosak.pult.bridge.Machine
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MachinesViewModelsTest {
    private val core = FakeCore()

    @Before
    fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun reset() = Dispatchers.resetMain()

    private fun laptop(pinned: Boolean = false) =
        Machine("m1", "laptop", "laptop:22", "operator", hostKey = if (pinned) Errors.laptopKey else null)
            .also(core.machines::add)

    @Test
    fun theListShowsTheMachinesOfTheCore() {
        laptop()
        val model = MachinesViewModel(core)
        model.refresh()
        assertEquals(MachinesState.Loaded(core.machines), model.state.value)
    }

    @Test
    fun addMachineSavesAndGivesTheNewId() {
        val model = AddMachineViewModel(core)
        model.onName("laptop")
        model.onAddress("laptop")
        model.onUser("operator")
        model.save()
        assertEquals("m1", model.state.value.savedId)
        assertEquals("laptop", core.machines.single().name)
    }

    @Test
    fun addMachineShowsTheRefusalOfTheCoreAndClearsItOnEdit() {
        core.addRefusal = Errors.invalid("a Machine needs a name and a user")
        val model = AddMachineViewModel(core)
        model.save()
        assertEquals("a Machine needs a name and a user", model.state.value.error)
        assertNull(model.state.value.savedId)
        model.onName("laptop")
        assertNull(model.state.value.error)
    }

    @Test
    fun theFirstConnectionAsksForTheKeyAndTrustConnectsWithIt() {
        laptop()
        core.connectResult = { throw Errors.unpinned() }
        val model = MachineViewModel(core, "m1")
        val asked = model.state.value.connection as Connection.Unpinned
        assertEquals("SHA256:first", asked.key.fingerprint)

        core.connectResult = {}
        model.trust()
        assertEquals("m1", core.pinned.single().first)
        assertEquals(Connection.Connected, model.state.value.connection)
        assertEquals(Errors.laptopKey, model.state.value.machine?.hostKey)
    }

    @Test
    fun aChangedKeyShowsBothKeysAndTrustDoesNothing() {
        laptop(pinned = true)
        core.connectResult = { throw Errors.keyChanged() }
        val model = MachineViewModel(core, "m1")
        val changed = model.state.value.connection as Connection.KeyChanged
        assertEquals("SHA256:new", changed.shown.fingerprint)
        assertEquals("SHA256:old", changed.pinned.fingerprint)

        model.trust()
        assertTrue(core.pinned.isEmpty())
        assertEquals(changed, model.state.value.connection)
    }

    @Test
    fun removeForgetsTheMachineAndLeavesTheScreen() {
        laptop(pinned = true)
        core.connectResult = { throw Errors.keyChanged() }
        val model = MachineViewModel(core, "m1")
        model.remove()
        assertEquals(listOf("m1"), core.removed)
        assertTrue(model.state.value.removed)
    }

    @Test
    fun aMachineThatIsGoneFailsWithoutAConnection() {
        val model = MachineViewModel(core, "m9")
        assertTrue(model.state.value.connection is Connection.Failed)
        assertEquals(0, core.connects)
    }

    @Test
    fun theHintNamesTheKeyFilesOfTheAlgorithm() {
        assertEquals(
            listOf(
                "ssh-keygen -lf /etc/ssh/ssh_host_ed25519_key.pub",
                "sudo ssh-keygen -lf /var/lib/tailscale/ssh/ssh_host_ed25519_key",
            ),
            fingerprintCommands("ssh-ed25519"),
        )
        assertEquals("ssh-keygen -lf /etc/ssh/ssh_host_ecdsa_key.pub", fingerprintCommands("ecdsa-sha2-nistp256").first())
        assertEquals("ssh-keygen -lf /etc/ssh/ssh_host_rsa_key.pub", fingerprintCommands("rsa-sha2-512").first())
    }
}
