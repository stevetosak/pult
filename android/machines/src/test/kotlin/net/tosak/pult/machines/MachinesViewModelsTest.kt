package net.tosak.pult.machines

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import net.tosak.pult.bridge.ConnectFault
import net.tosak.pult.bridge.Machine
import net.tosak.pult.bridge.PultError
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        val model = MachineFormViewModel(core)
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
        val model = MachineFormViewModel(core)
        model.save()
        assertEquals("a Machine needs a name and a user", model.state.value.error)
        assertNull(model.state.value.savedId)
        model.onName("laptop")
        assertNull(model.state.value.error)
    }

    @Test
    fun editOpensOnTheMachinesValuesAndKeepsItsKey() {
        laptop(pinned = true)
        val model = MachineFormViewModel(core, editId = "m1")
        val opened = model.state.value
        assertTrue(opened.editing && opened.loaded)
        assertEquals(listOf("laptop", "laptop:22", "operator"), listOf(opened.name, opened.address, opened.user))

        model.onAddress("desk:22")
        model.save()
        assertEquals("m1", model.state.value.savedId)
        assertEquals("desk:22", core.machines.single().address)
        assertEquals(Errors.laptopKey, core.machines.single().hostKey)
    }

    @Test
    fun editOfAMachineThatIsGoneCannotSave() {
        val model = MachineFormViewModel(core, editId = "m9")
        assertFalse(model.state.value.loaded)
        assertEquals("the Machine is removed", model.state.value.error)
        model.save()
        assertNull(model.state.value.savedId)
    }

    @Test
    fun aFailedConnectKeepsItsReasonAndTheErrorAsItCame() {
        laptop(pinned = true)
        core.connectResult = { throw PultError.ConnectFailed("dial tcp: lookup laptop: no such host", ConnectFault.UnknownHost) }
        val failed = MachineViewModel(core, "m1").state.value.connection as Connection.Failed
        assertEquals(ConnectFault.UnknownHost, failed.reason)
        assertEquals("dial tcp: lookup laptop: no such host", failed.message)

        core.connectResult = { throw PultError.Internal("something else") }
        assertNull((MachineViewModel(core, "m1").state.value.connection as Connection.Failed).reason)
    }

    @Test
    fun anEditConnectsAgainOnlyWhenItMustAfterANewName() {
        laptop(pinned = true)
        val model = MachineViewModel(core, "m1")
        assertEquals(1, core.connects)

        core.machines[0] = core.machines[0].copy(name = "desk")
        model.edited()
        assertEquals("desk", model.state.value.machine?.name)
        assertEquals(1, core.connects)

        core.machines[0] = core.machines[0].copy(address = "desk:22")
        model.edited()
        assertEquals(2, core.connects)
        assertEquals(Connection.Connected, model.state.value.connection)
    }

    @Test
    fun anEditAfterAFailedConnectConnectsAgain() {
        laptop(pinned = true)
        core.connectResult = { throw PultError.ConnectFailed("dial tcp: connection refused", ConnectFault.Refused) }
        val model = MachineViewModel(core, "m1")
        core.connectResult = {}
        model.edited()
        assertEquals(Connection.Connected, model.state.value.connection)
    }

    @Test
    fun eachConnectFaultHasASentenceAndTheRefusedLoginNamesTheUser() {
        for (reason in ConnectFault.entries) assertTrue(reason.name, reason.sentence("operator").isNotBlank())
        assertTrue(ConnectFault.LoginRefused.sentence("operator").contains("operator"))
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
}
