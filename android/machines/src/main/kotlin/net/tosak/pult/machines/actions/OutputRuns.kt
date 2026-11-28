package net.tosak.pult.machines.actions

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CharsetDecoder
import java.nio.charset.CodingErrorAction
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.tosak.pult.bridge.MachineAction
import net.tosak.pult.bridge.OutputListener
import net.tosak.pult.bridge.PultCore
import net.tosak.pult.bridge.PultError

/** A piece of a Run's output, from one stream. */
data class Segment(val stderr: Boolean, val text: String)

/** How a Run ended. */
sealed interface RunEnd {
    data class Exited(val exitCode: Int) : RunEnd

    /** The Run started and ended with a fault; [exitCode] when one arrived. */
    data class Faulted(val message: String, val exitCode: Int?) : RunEnd

    /**
     * The Core refused the Run before it started (a value outside its
     * Parameter, an Action not confirmed as it is now); the history has no Run.
     */
    data class Refused(val error: PultError) : RunEnd
}

data class RunOutput(val segments: List<Segment> = emptyList(), val end: RunEnd? = null)

/** An output Run that the app holds while it goes on and until the Operator has seen its end. */
class OutputRun internal constructor(
    val id: Long,
    val machineId: String,
    val action: MachineAction,
    val values: Map<String, String>,
) {
    internal val _output = MutableStateFlow(RunOutput())
    val output: StateFlow<RunOutput> = _output.asStateFlow()
    internal var job: Job? = null

    val running: Boolean get() = output.value.end == null

    /** Stops the Run; its end then reads as stopped. */
    fun stop() {
        job?.cancel()
    }
}

/**
 * The output Runs of the app (ADR 0007: a Run belongs to the app, not to its
 * screen). They run in [scope], which lives as long as the app's process, so a
 * Run goes on when its sheet or the Machine's screen closes.
 */
class OutputRuns(private val core: PultCore, private val scope: CoroutineScope) {
    private val ids = AtomicLong()
    private val _runs = MutableStateFlow<List<OutputRun>>(emptyList())

    /** The Runs that go on, and those that ended and are not dismissed. */
    val runs: StateFlow<List<OutputRun>> = _runs.asStateFlow()

    fun start(machineId: String, action: MachineAction, values: Map<String, String>): OutputRun {
        val run = OutputRun(ids.incrementAndGet(), machineId, action, values)
        _runs.update { it + run }
        val sink = OutputSink(run)
        run.job = scope.launch {
            val end = try {
                RunEnd.Exited(core.run(machineId, action, values, sink).exitCode)
            } catch (e: PultError.Invalid) {
                RunEnd.Refused(e)
            } catch (e: PultError.NotConfirmed) {
                RunEnd.Refused(e)
            } catch (e: PultError.WrongKind) {
                RunEnd.Refused(e)
            } catch (e: PultError.Stopped) {
                RunEnd.Faulted("stopped", e.exitCode)
            } catch (e: PultError) {
                RunEnd.Faulted(e.message ?: e.toString(), null)
            } catch (_: CancellationException) {
                // stop() cancelled the wait; the Core stops the command and
                // writes the Run as stopped. The end is set here, without a
                // suspension, and the coroutine ends.
                RunEnd.Faulted("stopped", null)
            }
            sink.flush()
            run._output.update { it.copy(end = end) }
            // A refused Run never started; nothing is left to see.
            if (end is RunEnd.Refused) dismiss(run)
        }
        return run
    }

    /** Forgets a Run that ended; one that goes on stays. */
    fun dismiss(run: OutputRun) {
        if (!run.running) _runs.update { it - run }
    }
}

/**
 * Decodes each stream's bytes as UTF-8 and appends them to the Run's output.
 * A character split between two writes waits for its last byte. The output
 * keeps at most [MAX_CHARS] characters, the newest.
 */
private class OutputSink(private val run: OutputRun) : OutputListener {
    private val decoders = mapOf(
        OutputListener.STDOUT to StreamDecoder(),
        OutputListener.STDERR to StreamDecoder(),
    )

    override fun onOutput(stream: Int, data: ByteArray) {
        val decoder = decoders[stream] ?: return
        append(stream == OutputListener.STDERR, decoder.decode(data))
    }

    fun flush() {
        decoders.forEach { (stream, d) -> append(stream == OutputListener.STDERR, d.finish()) }
    }

    private fun append(stderr: Boolean, text: String) {
        if (text.isEmpty()) return
        run._output.update { out ->
            val last = out.segments.lastOrNull()
            val segments = if (last?.stderr == stderr) {
                out.segments.dropLast(1) + last.copy(text = last.text + text)
            } else {
                out.segments + Segment(stderr, text)
            }
            out.copy(segments = trim(segments))
        }
    }

    private fun trim(segments: List<Segment>): List<Segment> {
        var excess = segments.sumOf { it.text.length } - MAX_CHARS
        if (excess <= 0) return segments
        val kept = ArrayDeque(segments)
        while (excess > 0) {
            val first = kept.removeFirst()
            if (first.text.length > excess) {
                kept.addFirst(first.copy(text = first.text.substring(excess)))
                excess = 0
            } else {
                excess -= first.text.length
            }
        }
        return kept.toList()
    }

    companion object {
        const val MAX_CHARS = 100_000
    }
}

/** A UTF-8 decoder that keeps an incomplete character for the next bytes. */
internal class StreamDecoder {
    private val decoder: CharsetDecoder = Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPLACE)
        .onUnmappableCharacter(CodingErrorAction.REPLACE)
    private var pending = ByteArray(0)

    fun decode(data: ByteArray): String {
        val input = ByteBuffer.wrap(pending + data)
        val out = CharBuffer.allocate(input.remaining() + 1)
        decoder.decode(input, out, false)
        pending = ByteArray(input.remaining()).also(input::get)
        return out.flip().toString()
    }

    /** The end of the stream: an incomplete character becomes a replacement. */
    fun finish(): String {
        val input = ByteBuffer.wrap(pending)
        val out = CharBuffer.allocate(input.remaining() + 2)
        decoder.decode(input, out, true)
        decoder.flush(out)
        pending = ByteArray(0)
        decoder.reset()
        return out.flip().toString()
    }
}
