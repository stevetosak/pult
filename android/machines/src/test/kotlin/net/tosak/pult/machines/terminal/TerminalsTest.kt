package net.tosak.pult.machines.terminal

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import net.tosak.pult.bridge.Action
import net.tosak.pult.bridge.Exit
import net.tosak.pult.bridge.MachineAction
import net.tosak.pult.bridge.PinState
import net.tosak.pult.machines.Errors
import net.tosak.pult.machines.FakeCore
import net.tosak.pult.machines.FakeTerminal
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private val unlock = MachineAction(
    Action(id = "unlock-vault", title = "Unlock the vault", kind = "terminal", run = "rbw unlock"),
    "pin-unlock",
    PinState.Confirmed,
)

/** A display that records what reached it. */
private class FakeDisplay(val onKeys: (ByteArray) -> Unit, val onResize: (Int, Int) -> Unit) : TerminalDisplay {
    val shown = StringBuilder()
    val keys = mutableListOf<Pair<ExtraKey, Boolean>>()
    var closed = false

    override fun show(data: ByteArray) {
        shown.append(data.toString(Charsets.UTF_8))
    }

    override fun key(key: ExtraKey, ctrl: Boolean) {
        keys += key to ctrl
    }

    override fun close() {
        closed = true
    }

    @Composable
    override fun Content(terminal: OpenTerminal, modifier: Modifier) = Unit
}

@OptIn(ExperimentalCoroutinesApi::class)
class TerminalsTest {
    private val core = FakeCore()
    private val displays = mutableListOf<FakeDisplay>()
    private lateinit var scope: CoroutineScope
    private lateinit var terminals: Terminals

    @Before
    fun main() {
        val dispatcher = UnconfinedTestDispatcher()
        Dispatchers.setMain(dispatcher)
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        terminals = Terminals(core, scope, { k, r -> FakeDisplay(k, r).also(displays::add) }, io = dispatcher)
    }

    @After
    fun reset() {
        scope.cancel()
        Dispatchers.resetMain()
    }

    private val session: FakeTerminal get() = core.terminals.last()

    @Test
    fun aShellConnectsThenOpensAndShowsItsOutput() {
        val shell = terminals.shell("m1")
        assertEquals(TerminalState.Connecting, shell.state.value)
        assertNull(session.actionId)

        session.listener.onOpened()
        session.listener.onOutput("$ ".toByteArray())

        assertEquals(TerminalState.Open, shell.state.value)
        assertEquals("$ ", displays.single().shown.toString())
    }

    @Test
    fun runningFollowsEachTerminalUntilItEnds() = runTest(UnconfinedTestDispatcher()) {
        val seen = mutableListOf<List<OpenTerminal>>()
        val watch = launch { terminals.running.collect { seen += it } }
        val shell = terminals.shell("m1")
        val shellSession = session
        val run = terminals.startRun("m2", unlock, emptyMap())

        assertEquals(listOf(shell, run), seen.last())
        shellSession.end.complete(Exit(0))
        assertEquals(listOf(run), seen.last())
        assertEquals(listOf(shell, run), terminals.open.value)
        terminals.close(run)
        assertEquals(emptyList<OpenTerminal>(), seen.last())
        watch.cancel()
    }

    @Test
    fun aMachineHasOneShell() {
        val first = terminals.shell("m1")
        assertSame(first, terminals.shell("m1"))
        assertNotSame(first, terminals.shell("m2"))
        assertEquals(2, core.terminals.size)
    }

    @Test
    fun keysWaitForTheLoginAndGoInOrder() {
        val shell = terminals.shell("m1")
        shell.keys("early".toByteArray())
        session.listener.onOpened()
        displays.single().onKeys("l".toByteArray())
        displays.single().onKeys("s\r".toByteArray())

        assertEquals(listOf("l", "s\r"), session.written)
    }

    @Test
    fun theComponentsSizeReachesTheCore() {
        terminals.shell("m1")
        displays.single().onResize(40, 100)
        assertEquals(listOf(40 to 100), session.sizes)
    }

    @Test
    fun theStickyCtrlAppliesToTheNextExtraKeyOnly() {
        val shell = terminals.shell("m1")
        session.listener.onOpened()

        shell.toggleCtrl()
        assertTrue(shell.ctrl.value)
        shell.extraKey(ExtraKey.LEFT)
        shell.extraKey(ExtraKey.ESC)

        assertEquals(listOf(ExtraKey.LEFT to true, ExtraKey.ESC to false), displays.single().keys)
        assertFalse(shell.ctrl.value)
    }

    @Test
    fun theSecretFieldSendsItsTextAndEnter() {
        val run = terminals.startRun("m1", unlock, emptyMap())
        session.listener.onOpened()

        run.sendSecret("example-passphrase")

        assertEquals(listOf("example-passphrase\r"), session.written)
    }

    @Test
    fun aTerminalRunStartsTheActionWithItsValues() {
        val run = terminals.startRun("m1", unlock, mapOf("profile" to "work"))
        assertEquals("unlock-vault", session.actionId)
        assertEquals(mapOf("profile" to "work"), session.values)
        assertSame(run, terminals.runOf("m1"))
        assertNull(terminals.shellOf("m1"))
    }

    @Test
    fun theEndKeepsTheExitCodeUntilTheTerminalCloses() {
        val run = terminals.startRun("m1", unlock, emptyMap())
        session.listener.onOpened()
        session.end.complete(Exit(0))

        assertEquals(TerminalState.Ended(0, null), run.state.value)
        assertSame(run, terminals.runOf("m1"))

        terminals.close(run)
        assertFalse(session.hungUp)
        assertTrue(displays.single().closed)
        assertNull(terminals.runOf("m1"))
    }

    @Test
    fun aRefusalEndsTheRunWithItsMessage() {
        val run = terminals.startRun("m1", unlock, emptyMap())
        session.end.completeExceptionally(Errors.invalid("not confirmed"))
        assertEquals(TerminalState.Ended(null, "not confirmed"), run.state.value)
    }

    @Test
    fun closingATerminalThatGoesOnHangsUp() {
        val shell = terminals.shell("m1")
        session.listener.onOpened()

        terminals.close(shell)

        assertTrue(session.hungUp)
        assertTrue(terminals.open.value.isEmpty())
        shell.keys("x".toByteArray())
        assertTrue(session.written.isEmpty())
    }

    @Test
    fun aNewTerminalRunHangsUpTheMachinesRunningOne() {
        terminals.startRun("m1", unlock, emptyMap())
        val first = session
        terminals.startRun("m1", unlock, emptyMap())

        assertTrue(first.hungUp)
        assertEquals(1, terminals.open.value.size)
    }
}
