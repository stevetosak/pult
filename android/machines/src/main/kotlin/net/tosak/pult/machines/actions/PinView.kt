package net.tosak.pult.machines.actions

import net.tosak.pult.bridge.Action
import net.tosak.pult.bridge.Param

/**
 * A field of an Action as the Pin dialog shows it: its lines, diffed against
 * the confirmed Action's. [changed] marks a field with a Removed or Added line.
 */
data class PinField(val name: String, val lines: List<DiffLine>) {
    val changed: Boolean get() = lines.any { it.change != DiffLine.Change.Same }
}

/**
 * The fields of [action] for the Pin dialog (ADR 0007). With [confirmed], the
 * Action as the Operator confirmed it, each field is a line diff, so that one
 * changed word in a long `run` is marked; without it (a new Action) the whole
 * Action shows with no marks. Every field is text, so one diff serves all.
 */
fun pinView(action: Action, confirmed: Action? = null): List<PinField> {
    val new = fieldLines(action)
    val old = confirmed?.let(::fieldLines) ?: new
    return new.keys.map { name -> PinField(name, lineDiff(old.getValue(name), new.getValue(name))) }
        .filter { it.lines.isNotEmpty() }
}

private fun fieldLines(a: Action): Map<String, List<String>> = linkedMapOf(
    "Title" to listOf(a.title),
    "Description" to a.description.lines().filter { it.isNotEmpty() },
    "Group" to listOfNotNull(a.group.ifEmpty { null }),
    "Kind" to listOf(a.kind),
    "Confirm" to listOf(if (a.confirm) "asks before it runs" else "runs on one tap"),
    "Parameters" to a.params.map(::paramLine),
    "Run" to a.run.trimEnd('\n').lines(),
)

/** One Parameter on one line: hours: int, from 1, to 12, default 2, "Hours". */
internal fun paramLine(p: Param): String = buildList {
    add(p.type)
    p.min?.let { add("from $it") }
    p.max?.let { add(if (p.type == "string") "at most $it characters" else "to $it") }
    if (p.pattern.isNotEmpty()) add("pattern ${p.pattern}")
    if (p.options.isNotEmpty()) add(p.options.joinToString(" | "))
    p.default?.let { add("default $it") }
    if (p.title.isNotEmpty()) add("\"${p.title}\"")
}.joinToString(", ", prefix = "${p.name}: ")
