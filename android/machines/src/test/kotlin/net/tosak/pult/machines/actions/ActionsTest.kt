package net.tosak.pult.machines.actions

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import net.tosak.pult.bridge.Action
import net.tosak.pult.bridge.MachineAction
import net.tosak.pult.bridge.OutputListener
import net.tosak.pult.bridge.Param
import net.tosak.pult.bridge.PinState
import net.tosak.pult.bridge.Run
import net.tosak.pult.machines.Errors
import net.tosak.pult.machines.FakeCore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private fun action(
    id: String,
    group: String = "",
    params: List<Param> = emptyList(),
    confirm: Boolean = false,
    state: PinState = PinState.Confirmed,
    run: String = "echo $id",
) = MachineAction(Action(id = id, title = id, group = group, confirm = confirm, params = params, run = run), "pin-$id", state)

private val hours = Param(name = "hours", type = "int", min = 1, max = 12, default = "2")
private val lid = Param(name = "lid", type = "bool")

@OptIn(ExperimentalCoroutinesApi::class)
class ActionsViewModelTest {
    private val core = FakeCore()
    private lateinit var appScope: CoroutineScope
    private lateinit var runs: OutputRuns

    @Before
    fun main() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        runs = OutputRuns(core, appScope)
    }

    @After
    fun reset() {
        appScope.cancel()
        Dispatchers.resetMain()
    }

    private fun model() = ActionsViewModel(core, "m1", runs)
    private fun ActionsViewModel.find(id: String) = state.value.groups.flatMap { it.rows }.first { it.action.action.id == id }.action
    private fun ActionsViewModel.output() = (state.value.sheet as Sheet.Output).run.output.value

    @Test
    fun theActionsShowInTheirGroupsInTheOrderOfTheFile() {
        core.actions += listOf(action("unlock", "Vault"), action("awake", "Session"), action("lock", "Vault"), action("other"))
        val groups = model().state.value.groups
        assertEquals(listOf("Vault", "Session", ""), groups.map { it.name })
        assertEquals(listOf("unlock", "lock"), groups[0].rows.map { it.action.action.id })
    }

    @Test
    fun oneTapRunsAnActionThatNeedsNothingMore() {
        core.actions += action("status")
        core.runResult = { out -> out.onOutput(OutputListener.STDOUT, "unlocked\n".toByteArray()); 0 }
        val model = model()
        model.tap(model.find("status"))
        assertEquals(listOf("status" to emptyMap<String, String>()), core.runs)
        assertEquals(RunEnd.Exited(0), model.output().end)
        assertEquals(listOf(Segment(false, "unlocked\n")), model.output().segments)
    }

    @Test
    fun parametersOpenTheFormWithTheDefaultsOfTheFile() {
        core.actions += action("awake", params = listOf(hours, lid))
        val model = model()
        model.tap(model.find("awake"))
        val form = model.state.value.sheet as Sheet.Form
        assertEquals(mapOf("hours" to "2", "lid" to "false"), form.values)
        assertTrue(core.runs.isEmpty())
        model.onValue("hours", "3")
        model.submit()
        assertEquals(listOf("awake" to mapOf("hours" to "3", "lid" to "false")), core.runs)
    }

    @Test
    fun theCoresRefusalShowsAtItsField() {
        core.actions += action("awake", params = listOf(hours))
        core.runResult = { throw Errors.invalidValue("hours", "the value is above 12") }
        val model = model()
        model.tap(model.find("awake"))
        model.onValue("hours", "13")
        model.submit()
        val form = model.state.value.sheet as Sheet.Form
        assertEquals(mapOf("hours" to "the value is above 12"), form.faults)
        assertEquals("13", form.values["hours"])
        assertTrue("a refused Run is not held", runs.runs.value.isEmpty())
        model.onValue("hours", "12")
        assertTrue((model.state.value.sheet as Sheet.Form).faults.isEmpty())
    }

    @Test
    fun confirmAsksInTheSheetBeforeItRuns() {
        core.actions += action("lock", confirm = true)
        val model = model()
        model.tap(model.find("lock"))
        assertTrue((model.state.value.sheet as Sheet.Form).confirming)
        assertTrue(core.runs.isEmpty())
        model.submit()
        assertEquals("lock", core.runs.single().first)
    }

    @Test
    fun aNewActionWaitsForThePinDialogAndThenGoesOn() {
        core.actions += action("status", state = PinState.New)
        val model = model()
        model.tap(model.find("status"))
        assertEquals("status", model.state.value.pin?.action?.action?.id)
        assertTrue(core.runs.isEmpty())
        model.confirmPin()
        assertEquals(listOf("status"), core.confirmed)
        assertNull(model.state.value.pin)
        assertEquals("status", core.runs.single().first)
    }

    @Test
    fun cancelInThePinDialogRunsNothing() {
        core.actions += action("status", state = PinState.Changed)
        val model = model()
        model.tap(model.find("status"))
        model.cancelPin()
        assertTrue(core.confirmed.isEmpty())
        assertTrue(core.runs.isEmpty())
    }

    @Test
    fun aRunGoesOnWhenItsSheetClosesAndItsRowBringsItBack() {
        val done = CompletableDeferred<Int>()
        core.actions += action("awake")
        core.runResult = { done.await() }
        val model = model()
        model.tap(model.find("awake"))
        val run = (model.state.value.sheet as Sheet.Output).run
        model.closeSheet()
        assertNull(model.state.value.sheet)
        assertSame(run, model.state.value.groups.single().rows.single().run)

        model.tap(model.find("awake"))
        assertSame(run, (model.state.value.sheet as Sheet.Output).run)
        assertEquals(1, core.runs.size)

        done.complete(0)
        assertEquals(RunEnd.Exited(0), run.output.value.end)
        model.closeSheet()
        assertNull(model.state.value.groups.single().rows.single().run)
    }

    @Test
    fun stopEndsTheRunAsStopped() {
        core.actions += action("awake")
        core.runResult = { awaitCancellation() }
        val model = model()
        model.tap(model.find("awake"))
        model.stop()
        assertEquals(RunEnd.Faulted("stopped", null), model.output().end)
    }

    @Test
    fun runAgainOpensTheFormWithThatRunsValuesAndNeverRunsAtOnce() {
        core.actions += action("awake", params = listOf(hours, lid))
        val model = model()
        model.runAgain(Run("r1", "awake", mapOf("hours" to "5", "gone" to "x"), "2026-11-28T10:00:00Z", 10, 0))
        val form = model.state.value.sheet as Sheet.Form
        assertEquals(mapOf("hours" to "5", "lid" to "false"), form.values)
        assertTrue(core.runs.isEmpty())
    }

    @Test
    fun runAgainOfAnActionTheMachineNoLongerListsSaysSo() {
        val model = model()
        model.runAgain(Run("r1", "gone", emptyMap(), "2026-11-28T10:00:00Z", 10, 0))
        assertNull(model.state.value.sheet)
        assertTrue(model.state.value.notice!!.contains("gone"))
    }

    @Test
    fun aTerminalActionGoesToTheTerminalAfterItsForm() {
        val unlock = MachineAction(
            Action(id = "unlock", title = "Unlock", kind = "terminal", params = listOf(Param(name = "vault", type = "choice", options = listOf("a", "b"))), run = "x"),
            "pin",
            PinState.Confirmed,
        )
        core.actions += unlock
        val model = model()
        model.tap(model.find("unlock"))
        assertEquals(mapOf("vault" to "a"), (model.state.value.sheet as Sheet.Form).values)
        model.submit()
        assertEquals(mapOf("vault" to "a"), model.state.value.terminal?.values)
        assertNull(model.state.value.sheet)
        assertTrue(core.runs.isEmpty())
    }

    private fun historyRun(id: String, action: String) =
        Run(id = id, action = action, start = "2026-11-29T10:00:00Z", durationMs = 10, exitCode = 0)

    @Test
    fun aRunOfTheHistoryOpensItsOutputWhileTheAppHoldsIt() {
        core.actions += action("status")
        core.runResult = { out -> out.onOutput(OutputListener.STDOUT, "unlocked\n".toByteArray()); 0 }
        val model = model()
        model.tap(model.find("status"))
        model.closeSheet()
        model.openRun(historyRun("run-1", "status"))
        assertEquals("unlocked\n", model.output().text)
    }

    @Test
    fun aRunOfTheHistoryWhoseOutputIsNotKeptSaysSo() {
        val model = model()
        model.openRun(historyRun("run-from-an-earlier-process", "status"))
        assertNull(model.state.value.sheet)
        assertEquals(ActionsViewModel.OUTPUT_NOT_KEPT, model.state.value.notice)
    }

    @Test
    fun runAgainOnTheOutputSheetOpensTheFormWithTheRunsValues() {
        core.actions += action("awake", params = listOf(hours))
        val model = model()
        model.tap(model.find("awake"))
        model.onValue("hours", "5")
        model.submit()
        assertTrue(model.state.value.sheet is Sheet.Output)
        model.runShownAgain()
        assertEquals(mapOf("hours" to "5"), (model.state.value.sheet as Sheet.Form).values)
        assertEquals(1, core.runs.size)
    }

    @Test
    fun aPullReadsTheListAgainAndKeepsTheOldOneWhileItReads() {
        core.actions += action("unlock")
        val model = model()
        core.actions += action("status")
        core.actionsGate = CompletableDeferred()
        model.refresh()
        assertTrue(model.state.value.refreshing)
        assertEquals(listOf("unlock"), model.state.value.groups.flatMap { it.rows }.map { it.action.action.id })
        core.actionsGate!!.complete(Unit)
        assertFalse(model.state.value.refreshing)
        assertEquals(listOf("unlock", "status"), model.state.value.groups.flatMap { it.rows }.map { it.action.action.id })
    }

    @Test
    fun aFailedPullKeepsTheListAndSaysWhy() {
        core.actions += action("unlock")
        val model = model()
        core.actionsRefusal = Errors.invalid("connection lost")
        model.refresh()
        assertEquals(1, (model.state.value.list as ActionList.Loaded).actions.size)
        assertEquals("connection lost", model.state.value.notice)
        assertFalse(model.state.value.refreshing)
    }

    @Test
    fun aPullAfterAFailedLoadLoadsAgain() {
        core.actionsRefusal = Errors.invalid("connection lost")
        core.actions += action("unlock")
        val model = model()
        assertTrue(model.state.value.list is ActionList.Failed)
        core.actionsRefusal = null
        model.refresh()
        assertEquals(1, (model.state.value.list as ActionList.Loaded).actions.size)
    }

    @Test
    fun aPullOnTheHistoryReadsTheHistoryAgain() {
        val model = model()
        model.showHistory(true)
        assertEquals(emptyList<Run>(), model.state.value.history)
        core.history += Run(id = "r1", action = "unlock", start = "2026-11-29T10:00:00Z", durationMs = 10, exitCode = 0)
        model.refresh()
        assertEquals(listOf("r1"), model.state.value.history!!.map { it.id })
    }

    @Test
    fun theListIsReadAgainWhenTheTabShowsAgainButNotAtItsFirstShow() {
        core.actions += action("unlock")
        val model = model()
        model.shown()
        assertEquals(1, core.actionsReads)
        core.actions[0] = action("unlock", state = PinState.Changed)
        model.shown()
        assertEquals(2, core.actionsReads)
        assertEquals(PinState.Changed, model.find("unlock").state)
        assertFalse(model.state.value.refreshing)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class OutputRunsTest {
    private val core = FakeCore()
    private lateinit var appScope: CoroutineScope

    @Before
    fun main() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    }

    @After
    fun reset() {
        appScope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun theAppKeepsTheOutputOfTheNewestRunsAfterTheyAreSeen() {
        val runs = OutputRuns(core, appScope, keep = 2)
        repeat(3) { runs.dismiss(runs.start("m1", action("status"), emptyMap())) }
        assertEquals(emptyList<OutputRun>(), runs.runs.value)
        assertNull(runs.output("run-1"))
        assertEquals("run-2", runs.output("run-2")?.historyId)
        assertEquals("run-3", runs.output("run-3")?.historyId)
    }

    @Test
    fun aRefusedRunKeepsNothing() {
        core.runResult = { throw Errors.invalid("refused") }
        val runs = OutputRuns(core, appScope)
        runs.start("m1", action("status"), emptyMap())
        assertNull(runs.output("run-1"))
    }
}

class PinViewTest {
    @Test
    fun aChangedWordInTheRunIsMarkedOnItsLinePair() {
        val old = Action(id = "a", title = "A", run = "export X=1\nsystemctl --user stop unit\necho done\n")
        val new = old.copy(run = "export X=1\nsystemctl --user disable unit\necho done\n")
        val run = pinView(new, old).first { it.name == "Run" }
        assertTrue(run.script)
        assertEquals(
            listOf(
                DiffLine(Change.Same, "export X=1", 1),
                DiffLine(Change.Removed, "systemctl --user stop unit", 2, listOf(17..20)),
                DiffLine(Change.Added, "systemctl --user disable unit", 2, listOf(17..23)),
                DiffLine(Change.Same, "echo done", 3),
            ),
            run.lines,
        )
    }

    @Test
    fun theChangedFieldsComeFirstInTheirOrder() {
        val old = Action(id = "a", title = "A", group = "G", params = listOf(hours), run = "x")
        val new = old.copy(title = "B", run = "y")
        assertEquals(
            listOf("Title", "Run", "Group", "Kind", "Confirm", "Parameters"),
            pinView(new, old).map { it.name },
        )
    }

    @Test
    fun aNewActionShowsWholeInItsOrderWithNoMarks() {
        val fields = pinView(Action(id = "a", title = "A", description = "d", group = "G", run = "one\ntwo"))
        assertEquals(listOf("Title", "Description", "Group", "Kind", "Confirm", "Run"), fields.map { it.name })
        assertFalse(fields.any { it.changed })
        assertEquals(listOf("Run"), fields.filter { it.script }.map { it.name })
        assertEquals(listOf(1 to "one", 2 to "two"), fields.last().lines.map { it.number to it.text })
    }

    @Test
    fun aChangedParameterLimitIsMarked() {
        val old = Action(id = "a", title = "A", params = listOf(hours), run = "x")
        val new = old.copy(params = listOf(hours.copy(max = 48)))
        val params = pinView(new, old).first { it.name == "Parameters" }
        assertTrue(params.changed)
        assertEquals("hours: a whole number from 1 to 48; default 2", params.lines.last { it.change == Change.Added }.text)
    }

    @Test
    fun eachParameterTypeReadsInPlainWords() {
        assertEquals("Hours (hours): a whole number from 1 to 12; default 2", paramLine(hours.copy(title = "Hours")))
        assertEquals("n: a whole number of at least 1", paramLine(Param(name = "n", type = "int", min = 1)))
        assertEquals("n: a whole number of at most 9", paramLine(Param(name = "n", type = "int", max = 9)))
        assertEquals("lid: yes or no", paramLine(lid))
        assertEquals("lid: yes or no; default yes", paramLine(lid.copy(default = "true")))
        assertEquals(
            "Vault (vault): one of kluster, personal; default kluster",
            paramLine(Param(name = "vault", title = "Vault", type = "choice", options = listOf("kluster", "personal"), default = "kluster")),
        )
        assertEquals(
            "unit: text of at most 40 characters that matches [a-z]+",
            paramLine(Param(name = "unit", type = "string", max = 40, pattern = "[a-z]+")),
        )
        assertEquals("note: text", paramLine(Param(name = "note", type = "string")))
    }
}

class LineDiffTest {
    @Test
    fun theDiffOfAnySequenceKeepsTheLongestCommonPart() {
        assertEquals(
            listOf(
                Diffed(Change.Same, 1),
                Diffed(Change.Removed, 2),
                Diffed(Change.Added, 4),
                Diffed(Change.Same, 3),
            ),
            diff(listOf(1, 2, 3), listOf(1, 4, 3)),
        )
    }

    @Test
    fun theDiffOfEmptyAndFullTexts() {
        assertEquals(listOf(DiffLine(Change.Added, "x", 1)), lineDiff(emptyList(), listOf("x")))
        assertEquals(listOf(DiffLine(Change.Removed, "x", 1)), lineDiff(listOf("x"), emptyList()))
        assertEquals(emptyList<DiffLine>(), lineDiff(emptyList(), emptyList()))
    }

    @Test
    fun aRemovedLineIsNumberedInTheOldTextAndTheOthersInTheNew() {
        val lines = lineDiff(listOf("a", "b", "c"), listOf("x", "y", "a", "c"))
        assertEquals(
            listOf(Change.Added to 1, Change.Added to 2, Change.Same to 3, Change.Removed to 2, Change.Same to 4),
            lines.map { it.change to it.number },
        )
    }

    @Test
    fun aBlockOfRemovedLinesPairsOneToOneWithTheAddedBlockAfterIt() {
        val lines = lineDiff(
            listOf("keep", "rm -f one", "rm -f two", "end"),
            listOf("keep", "rm -rf one", "rm -rf two", "echo extra", "end"),
        )
        assertEquals(
            listOf(
                Change.Same to "keep",
                Change.Removed to "rm -f one",
                Change.Removed to "rm -f two",
                Change.Added to "rm -rf one",
                Change.Added to "rm -rf two",
                Change.Added to "echo extra",
                Change.Same to "end",
            ),
            lines.map { it.change to it.text },
        )
        assertEquals(listOf("-f", "-f", "-rf", "-rf"), lines.subList(1, 5).map { l -> l.text.substring(l.marks.single()) })
        assertEquals(emptyList<IntRange>(), lines[5].marks)
    }

    @Test
    fun changedWordsWithOnlySpaceBetweenThemAreOneMark() {
        val (old, new) = wordMarks("echo unlocked; else", "echo \"unlocked (test)\"; else")
        assertEquals(listOf("unlocked;"), old.map { "echo unlocked; else".substring(it) })
        assertEquals(listOf("\"unlocked (test)\";"), new.map { "echo \"unlocked (test)\"; else".substring(it) })
    }

    @Test
    fun linesWithNoWordInCommonGetNoWordMarks() {
        assertEquals(emptyList<IntRange>() to emptyList<IntRange>(), wordMarks("make build", "go test ./..."))
    }
}

class StreamDecoderTest {
    @Test
    fun aCharacterSplitBetweenTwoWritesWaitsForItsLastByte() {
        val bytes = "ж!".toByteArray() // ж is two bytes in UTF-8
        val d = StreamDecoder()
        assertEquals("", d.decode(bytes.copyOfRange(0, 1)))
        assertEquals("ж!", d.decode(bytes.copyOfRange(1, bytes.size)))
    }

    @Test
    fun anIncompleteCharacterAtTheEndBecomesAReplacement() {
        val d = StreamDecoder()
        d.decode(byteArrayOf(0xD0.toByte()))
        assertEquals("�", d.finish())
    }
}
