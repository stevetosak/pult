package net.tosak.pult.machines.actions

/** Where an item of a diff is: in both sequences, only in the old one, or only in the new one. */
enum class Change { Same, Removed, Added }

/** One item of a diff with its [change]. */
data class Diffed<T>(val change: Change, val item: T)

/**
 * The diff of two sequences, from their longest common subsequence. A Removed
 * item comes before the Added item that takes its place. The texts of an
 * Action are short (a `run` of some tens of lines, a line of some tens of
 * words), so the quadratic table costs nothing, and the diff needs no library.
 */
fun <T> diff(old: List<T>, new: List<T>): List<Diffed<T>> {
    // common[i][j] is the length of the longest common subsequence of old[i..] and new[j..].
    val common = Array(old.size + 1) { IntArray(new.size + 1) }
    for (i in old.indices.reversed()) {
        for (j in new.indices.reversed()) {
            common[i][j] = if (old[i] == new[j]) common[i + 1][j + 1] + 1 else maxOf(common[i + 1][j], common[i][j + 1])
        }
    }
    val result = mutableListOf<Diffed<T>>()
    var i = 0
    var j = 0
    while (i < old.size && j < new.size) {
        when {
            old[i] == new[j] -> result += Diffed(Change.Same, old[i++]).also { j++ }
            common[i + 1][j] >= common[i][j + 1] -> result += Diffed(Change.Removed, old[i++])
            else -> result += Diffed(Change.Added, new[j++])
        }
    }
    while (i < old.size) result += Diffed(Change.Removed, old[i++])
    while (j < new.size) result += Diffed(Change.Added, new[j++])
    return result
}

/**
 * One line of a text diff. [number] counts from 1 in the line's own text: the
 * old text for a Removed line, the new one otherwise. [marks] are the
 * character ranges of the words that differ from the line's pair.
 */
data class DiffLine(val change: Change, val text: String, val number: Int, val marks: List<IntRange> = emptyList())

/**
 * The line diff of two texts. Each block of Removed lines is paired one to
 * one with the block of Added lines that follows it, and the words that
 * differ within a pair are marked, so that one changed word in a long line
 * shows.
 */
fun lineDiff(old: List<String>, new: List<String>): List<DiffLine> {
    val lines = numbered(diff(old, new)).toMutableList()
    var start = 0
    while (start < lines.size) {
        val removedEnd = runEnd(lines, start, Change.Removed)
        val addedEnd = runEnd(lines, removedEnd, Change.Added)
        for (k in 0 until minOf(removedEnd - start, addedEnd - removedEnd)) {
            val removed = lines[start + k]
            val added = lines[removedEnd + k]
            val (oldMarks, newMarks) = wordMarks(removed.text, added.text)
            lines[start + k] = removed.copy(marks = oldMarks)
            lines[removedEnd + k] = added.copy(marks = newMarks)
        }
        start = maxOf(addedEnd, start + 1)
    }
    return lines
}

private fun numbered(items: List<Diffed<String>>): List<DiffLine> {
    var oldNumber = 0
    var newNumber = 0
    return items.map { (change, text) ->
        val number = when (change) {
            Change.Same -> { oldNumber++; ++newNumber }
            Change.Removed -> ++oldNumber
            Change.Added -> ++newNumber
        }
        DiffLine(change, text, number)
    }
}

/** The end of the run of [change] lines that starts at [from]. */
private fun runEnd(lines: List<DiffLine>, from: Int, change: Change): Int {
    var end = from
    while (end < lines.size && lines[end].change == change) end++
    return end
}

/** A word or a run of white space, so that a diff over them keeps the line's spacing. */
private val Token = Regex("""\s+|\S+""")

/**
 * The ranges of the words that differ between [old] and [new]: the first of
 * the pair for [old], the second for [new]. Two marks with only white space
 * between them become one, and a mark does not end in white space unless it
 * is only white space (a change of spacing). Two lines with no word in common get no marks: the
 * whole line changed, and its line mark says so.
 */
internal fun wordMarks(old: String, new: String): Pair<List<IntRange>, List<IntRange>> {
    val oldTokens = Token.findAll(old).toList()
    val newTokens = Token.findAll(new).toList()
    val items = diff(oldTokens.map { it.value }, newTokens.map { it.value })
    if (items.none { it.change == Change.Same && it.item.isNotBlank() }) return emptyList<IntRange>() to emptyList()
    val oldMarks = mutableListOf<IntRange>()
    val newMarks = mutableListOf<IntRange>()
    var i = 0
    var j = 0
    for (item in items) {
        when (item.change) {
            Change.Same -> { i++; j++ }
            Change.Removed -> oldMarks.addJoined(oldTokens[i++].range, old)
            Change.Added -> newMarks.addJoined(newTokens[j++].range, new)
        }
    }
    return oldMarks.map { it.trimmedIn(old) } to newMarks.map { it.trimmedIn(new) }
}

/** Adds [range] to the marks of [text], joined to the last mark when only white space lies between them. */
private fun MutableList<IntRange>.addJoined(range: IntRange, text: String) {
    val last = lastOrNull()
    if (last != null && text.substring(last.last + 1, range.first).isBlank()) {
        this[lastIndex] = last.first..range.last
    } else {
        add(range)
    }
}

/** This range of [text] without the white space at its ends, unless it is all white space. */
private fun IntRange.trimmedIn(text: String): IntRange {
    val part = text.substring(this)
    if (part.isBlank()) return this
    return (first + part.length - part.trimStart().length)..(last - (part.length - part.trimEnd().length))
}
