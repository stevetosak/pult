package net.tosak.pult.machines.actions

/** One line of a diff: in both texts, only in the old one, or only in the new one. */
data class DiffLine(val change: Change, val text: String) {
    enum class Change { Same, Removed, Added }
}

/**
 * The line diff of two texts, from their longest common subsequence of lines.
 * The texts of an Action are short (a `run` of some tens of lines), so the
 * quadratic table costs nothing, and the diff needs no library.
 */
fun lineDiff(old: List<String>, new: List<String>): List<DiffLine> {
    // common[i][j] is the length of the longest common subsequence of old[i..] and new[j..].
    val common = Array(old.size + 1) { IntArray(new.size + 1) }
    for (i in old.indices.reversed()) {
        for (j in new.indices.reversed()) {
            common[i][j] = if (old[i] == new[j]) common[i + 1][j + 1] + 1 else maxOf(common[i + 1][j], common[i][j + 1])
        }
    }
    val diff = mutableListOf<DiffLine>()
    var i = 0
    var j = 0
    while (i < old.size && j < new.size) {
        when {
            old[i] == new[j] -> diff += DiffLine(DiffLine.Change.Same, old[i++]).also { j++ }
            common[i + 1][j] >= common[i][j + 1] -> diff += DiffLine(DiffLine.Change.Removed, old[i++])
            else -> diff += DiffLine(DiffLine.Change.Added, new[j++])
        }
    }
    while (i < old.size) diff += DiffLine(DiffLine.Change.Removed, old[i++])
    while (j < new.size) diff += DiffLine(DiffLine.Change.Added, new[j++])
    return diff
}
