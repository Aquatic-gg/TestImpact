package gg.aquatic.testimpact.recall

import gg.aquatic.testimpact.gradle.internal.IncrementalOutcome.State

/**
 * What a selecting build said about the snapshot of one task: the text after `incremental: ` on its console line.
 * [reason] is set for [State.IGNORED], [delta] (the number of changed files that differ from the snapshot) for [State.USED].
 * [baseline] is the commit of the baseline of the merge base the task compared with, null when it used a snapshot of its own.
 */
internal data class IncrementalLine(
    val state: State,
    val reason: String? = null,
    val delta: Int? = null,
    val baseline: String? = null,
) {

    companion object {
        private const val NONE_TEXT = "no snapshot, measured from the git base"
        private val IGNORED = Regex("""(?:snapshot|baseline) \S+ not used \((.+)\), measured from the git base""")
        private val USED = Regex("""compared with (?:snapshot \S+|baseline (\S+)) of .*: (\d+)(?: of \d+)? changed files differ.*""")
        private val CONSOLE = Regex("""^TestImpact (\S+): .*; incremental: (.+)$""")

        /** The line for the text after `incremental: `, or null when it is none of the three forms the plugin writes. */
        fun parse(text: String): IncrementalLine? {
            val trimmed = text.trim()
            if (trimmed == NONE_TEXT) return IncrementalLine(State.NONE)
            IGNORED.matchEntire(trimmed)?.let { return IncrementalLine(State.IGNORED, reason = it.groupValues[1]) }
            USED.matchEntire(trimmed)?.let {
                return IncrementalLine(State.USED, delta = it.groupValues[2].toInt(), baseline = it.groupValues[1].ifEmpty { null })
            }
            return null
        }

        /**
         * The incremental line of each task in the console [output], keyed by task path. A task that printed none is absent;
         * a line in no known form is kept in [unreadable] with its task, so a changed message cannot read as a missing one.
         */
        fun fromConsole(output: String, unreadable: MutableList<String> = mutableListOf()): Map<String, IncrementalLine> {
            val lines = linkedMapOf<String, IncrementalLine>()
            for (line in output.lineSequence()) {
                val match = CONSOLE.matchEntire(line.trimEnd()) ?: continue
                val task = match.groupValues[1]
                val parsed = parse(match.groupValues[2])
                if (parsed == null) unreadable += "$task: ${match.groupValues[2]}" else lines.putIfAbsent(task, parsed)
            }
            return lines
        }
    }
}
