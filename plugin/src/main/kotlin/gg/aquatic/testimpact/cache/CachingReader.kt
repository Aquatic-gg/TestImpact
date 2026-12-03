package gg.aquatic.testimpact.cache

import gg.aquatic.testimpact.graph.ClassFacts
import gg.aquatic.testimpact.graph.ClassReading
import gg.aquatic.testimpact.cache.internal.StatTrust
import gg.aquatic.testimpact.graph.EntryStat
import java.nio.file.Path
import java.security.MessageDigest
import java.time.Instant

/**
 * Serves class facts from the snapshot of a root when the digest of the class bytes is known, or when the stat of
 * the entry equals the one recorded with that content, and parses otherwise. One instance belongs to one scan and
 * is not thread safe; it records what the scan saw so the cache can be rewritten with exactly that. A stat is
 * recorded only when [StatTrust] allows it at [scanStart] and the bytes read have the size the stat states. The
 * scanner passes no stat for an entry name that occurs twice in one root.
 */
internal class CachingReader(
    private val snapshots: (Path) -> RootEntries,
    private val parse: (ByteArray) -> ClassFacts,
    private val scanStart: Instant,
    private val statPrefilter: Boolean = true,
    digests: () -> MessageDigest = { MessageDigest.getInstance("SHA-256") },
) : ClassReading {
    /**
     * What a scan found under one root: the entries to persist, whether they differ from the snapshot, and how many
     * class files had to be parsed because no snapshot knew their content.
     */
    class RootResult(val entries: RootEntries, val changed: Boolean, val parsed: Int = 0)

    private class Seen(val snapshot: RootEntries) {
        val facts = HashMap<ContentKey, ClassFacts>()
        val stats = HashMap<String, StatEntry>()
        var added = 0
    }

    private val digest = digests()
    private val seen = HashMap<String, Seen>()
    private var latest: ContentKey? = null

    override val wantsStat: Boolean get() = statPrefilter

    override fun cached(root: Path, entry: EntryStat, cap: Int): ClassFacts? {
        val state = state(root)
        val recorded = state.snapshot.stats[entry.name] ?: return null
        if (entry.size > cap || !StatTrust.matches(recorded.stat, entry)) return null
        val facts = state.snapshot.entries[recorded.key] ?: return null
        state.facts[recorded.key] = facts
        state.stats[entry.name] = recorded
        latest = recorded.key
        return facts
    }

    override fun contentKey(): ContentKey? = latest

    override fun read(root: Path, bytes: ByteArray, entry: EntryStat?): ClassFacts {
        val state = state(root)
        val key = ContentKey.of(digest.digest(bytes))
        val record = entry?.takeIf { bytes.size.toLong() == it.size && StatTrust.recordable(it, scanStart) }
        val facts = factsOf(state, key, bytes)
        if (record != null) state.stats[record.name] = StatEntry(record, key)
        latest = key
        return facts
    }

    private fun factsOf(state: Seen, key: ContentKey, bytes: ByteArray): ClassFacts {
        state.facts[key]?.let { return it }
        val cached = state.snapshot.entries[key]
        if (cached != null) {
            state.facts[key] = cached
            return cached
        }
        val parsed = parse(bytes)
        state.facts[key] = parsed
        state.added++
        return parsed
    }

    /** The outcome for [root]; a root that was never read has no entries. */
    fun result(root: Path): RootResult {
        val state = state(root)
        val changed = state.added > 0 || state.facts.size != state.snapshot.entries.size ||
            state.stats != state.snapshot.stats
        return RootResult(RootEntries(state.snapshot.rootKey, state.facts, state.stats), changed, state.added)
    }

    private fun state(root: Path): Seen =
        seen.getOrPut(rootKey(root)) { Seen(snapshots(root)) }

    companion object {
        fun rootKey(root: Path): String = root.toAbsolutePath().normalize().toString()
    }
}
