package gg.aquatic.testimpact.cache

import gg.aquatic.testimpact.graph.EntryStat

/** The stat a class entry had when its content was last read, and the key of that content. */
internal data class StatEntry(val stat: EntryStat, val key: ContentKey)
