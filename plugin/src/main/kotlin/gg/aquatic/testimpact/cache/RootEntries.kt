package gg.aquatic.testimpact.cache

import gg.aquatic.testimpact.graph.ClassFacts

/**
 * The facts known for one class root, by the content of the class file they were read from, and the stats of the
 * entries whose content was read, by entry name. Every stat refers to a content key in [entries]. Never mutated.
 */
internal class RootEntries(
    val rootKey: String,
    val entries: Map<ContentKey, ClassFacts>,
    val stats: Map<String, StatEntry> = emptyMap(),
) {
    init {
        require(stats.values.all { it.key in entries }) { "a stat refers to content that is not in the entries" }
    }

    companion object {
        fun empty(rootKey: String): RootEntries = RootEntries(rootKey, emptyMap())
    }
}
