package gg.aquatic.testimpact.graph

import gg.aquatic.testimpact.cache.ContentKey
import gg.aquatic.testimpact.graph.internal.classfile.ClassFileReader
import java.nio.file.Path

/** Turns the bytes of one class file found under [root] into its facts; lets a cache sit in front of the parser. */
internal fun interface ClassReading {
    /** [entry] is the stat taken before the bytes were read, or null when none was taken or it could not be built. */
    fun read(root: Path, bytes: ByteArray, entry: EntryStat?): ClassFacts

    /** Whether the scanner should build an [EntryStat] for each class entry. */
    val wantsStat: Boolean get() = false

    /**
     * The facts for [entry] without reading its bytes, only when its content is known to be unchanged and [entry] is
     * at most [cap] bytes. The scanner still charges the entry size to the root budget, so a hit and a read give the
     * same result.
     */
    fun cached(root: Path, entry: EntryStat, cap: Int): ClassFacts? = null

    /**
     * The content key of the class the latest [cached] hit or [read] call returned, or null when this reading does
     * not know it; the scanner then digests the bytes itself. Valid until the next call.
     */
    fun contentKey(): ContentKey? = null

    companion object {
        val Direct: ClassReading = ClassReading { _, bytes, _ -> ClassFileReader.read(bytes) }
    }
}
