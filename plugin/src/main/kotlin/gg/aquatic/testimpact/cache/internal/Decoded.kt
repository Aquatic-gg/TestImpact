package gg.aquatic.testimpact.cache.internal

import gg.aquatic.testimpact.cache.ContentKey
import gg.aquatic.testimpact.cache.StatEntry
import gg.aquatic.testimpact.graph.ClassFacts

/** Outcome of reading a cache file: the stored facts and stats, or the reason the file cannot be trusted. */
internal sealed interface Decoded {
    data class Entries(
        val entries: Map<ContentKey, ClassFacts>,
        val stats: Map<String, StatEntry> = emptyMap(),
    ) : Decoded

    data class Rejected(val reason: String) : Decoded
}
