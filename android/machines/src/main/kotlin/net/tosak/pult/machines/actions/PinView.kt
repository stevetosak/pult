package net.tosak.pult.machines.actions

import net.tosak.pult.bridge.Action
import net.tosak.pult.bridge.Param

/**
 * A field of an Action as the Pin dialog shows it: its lines, diffed against
 * the confirmed Action's. [changed] marks a field with a Removed or Added line;
 * a [script] field is code, shown in the mono font with line numbers.
 */
data class PinField(val name: String, val lines: List<DiffLine>, val script: Boolean = false) {
    val changed: Boolean get() = lines.any { it.change != Change.Same }
}

/**
 * The fields of [action] for the Pin dialog (ADR 0007). With [confirmed], the
 * Action as the Operator confirmed it, each field is a line diff, so that one
 * changed word in a long `run` is marked, and the changed fields come first;
 * without it (a new Action) the whole Action shows with no marks. Every field
 * is text, so one diff serves all. The pin covers the Core's canonical form,
 * not these lines, so their wording is free to change.
 */
fun pinView(action: Action, confirmed: Action? = null): List<PinField> {
    val new = fieldLines(action)
    val old = confirmed?.let(::fieldLines) ?: new
    return new.keys.map { name -> PinField(name, lineDiff(old.getValue(name), new.getValue(name)), script = name == RUN) }
        .filter { it.lines.isNotEmpty() }
        .sortedByDescending { it.changed }
}

private const val RUN = "Run"

private fun fieldLines(a: Action): Map<String, List<String>> = linkedMapOf(
    "Title" to listOf(a.title),
    "Description" to a.description.lines().filter { it.isNotEmpty() },
    "Group" to listOfNotNull(a.group.ifEmpty { null }),
    "Kind" to listOf(if (a.isTerminal) "opens a terminal" else "shows its output"),
    "Confirm" to listOf(if (a.confirm) "asks before it runs" else "runs on one tap"),
    "Parameters" to a.params.map(::paramLine),
    RUN to a.run.trimEnd('\n').lines(),
)

/** One Parameter in plain words: Hours (hours): a whole number from 1 to 12; default 2. */
internal fun paramLine(p: Param): String {
    val name = if (p.title.isEmpty()) p.name else "${p.title} (${p.name})"
    val default = p.default?.let { "; default ${if (p.type == "bool") yesNo(it) else it}" }.orEmpty()
    return "$name: ${valueWords(p)}$default"
}

private fun valueWords(p: Param): String = when (p.type) {
    "int" -> "a whole number" + bounds(p.min, p.max)
    "bool" -> "yes or no"
    "choice" -> "one of ${p.options.joinToString(", ")}"
    "string" -> listOfNotNull(
        "text",
        p.max?.let { "of at most $it characters" },
        p.pattern.ifEmpty { null }?.let { "that matches $it" },
    ).joinToString(" ")
    else -> p.type
}

private fun bounds(min: Long?, max: Long?): String = when {
    min != null && max != null -> " from $min to $max"
    min != null -> " of at least $min"
    max != null -> " of at most $max"
    else -> ""
}

private fun yesNo(value: String) = if (value == "true") "yes" else "no"
