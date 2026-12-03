package gg.aquatic.testimpact.durations

import gg.aquatic.testimpact.escalation.state.ClassNames
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

/**
 * The text form of the per-class durations of a Test task, also the input external tools may shard by:
 *
 * ```
 * testimpact-durations 2
 * run=3
 * app.CalcTest<TAB>5123<TAB>green<TAB>3<TAB>2<TAB>3<TAB>4900<TAB>5200<TAB>0<TAB>1
 * app.LoginTest<TAB>87<TAB>red<TAB>2<TAB>1<TAB>1<TAB>87<TAB>87<TAB>0<TAB>0
 * ```
 *
 * Lines end with LF; entries are sorted by class name, each with its milliseconds, result, the number of the run that
 * measured it, the forks of that run, the number of runs that timed it (a skipped class is not timed), the smallest and
 * largest time, and the latest run that failed forked and that passed single. Times stay within about 31 years and the
 * latest time of a timed class lies between the smallest and the largest. A version 1 file (the first four columns) is still read and is rewritten as version 2; its
 * skipped lines read as 0 runs with range 0, like a skipped line of version 2.
 * The file is untrusted input: a foreign header, an unparsable or duplicate line, an inconsistent value, a refused class
 * name (see [ClassNames.isValid]) or a size over the limits reads as [DurationRead.Damaged].
 */
internal object DurationFile {
    const val HEADER = "testimpact-durations 2"

    private const val HEADER_V1 = "testimpact-durations 1"
    private const val MAX_FORKS = 10_000

    /** About 31 years: a larger time is forged, and the bound keeps every sum over the classes far from overflow. */
    private const val MAX_MS = 1_000_000_000_000L
    private const val V1_COLUMNS = 4
    private const val V2_COLUMNS = 10

    internal const val MAX_BYTES = 1L shl 20
    internal const val MAX_CLASSES = 10_000

    private const val RUN_KEY = "run="
    private const val RESERVED_BYTES = 256L

    fun render(known: DurationRead.Known): String = buildString {
        append(HEADER).append('\n')
        append(RUN_KEY).append(known.run).append('\n')
        for (entry in known.entries.values.sortedBy { it.className }) appendEntry(entry)
    }

    /** A missing file is [DurationRead.None]; one that cannot be trusted or read is [DurationRead.Damaged]. */
    fun read(file: Path): DurationRead {
        if (!Files.exists(file)) return DurationRead.None
        return try {
            if (Files.size(file) > MAX_BYTES) return DurationRead.Damaged
            parse(StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(Files.readAllBytes(file))).toString())
        } catch (_: IOException) {
            DurationRead.Damaged
        } catch (_: CharacterCodingException) {
            DurationRead.Damaged
        }
    }

    internal fun parse(text: String): DurationRead {
        val lines = text.split('\n').map { it.removeSuffix("\r") }.toMutableList()
        if (lines.lastOrNull() == "") lines.removeAt(lines.lastIndex)
        val version = when (lines.firstOrNull()) {
            HEADER -> 2
            HEADER_V1 -> 1
            else -> return DurationRead.Damaged
        }
        val runLine = lines.getOrNull(1) ?: return DurationRead.Damaged
        if (!runLine.startsWith(RUN_KEY)) return DurationRead.Damaged
        val run = number(runLine.substring(RUN_KEY.length)) ?: return DurationRead.Damaged
        if (run < 1) return DurationRead.Damaged

        val entries = LinkedHashMap<String, DurationEntry>()
        for (line in lines.drop(2)) {
            if (entries.size >= MAX_CLASSES) return DurationRead.Damaged
            val entry = parseEntry(line, run, version) ?: return DurationRead.Damaged
            if (entries.put(entry.className, entry) != null) return DurationRead.Damaged
        }
        return DurationRead.Known(run, entries)
    }

    /**
     * Merges the classes of a finished run into the earlier file: a class of [fresh] replaces its old entry and carries
     * the next run number, a class the run did not execute keeps its entry. Refused names are left out. Over the limits
     * the oldest runs are dropped first; the result always renders within [MAX_BYTES] and [MAX_CLASSES].
     *
     * The run count and the time range accumulate over the runs; [forks] is the fork count of this run and decides whether
     * a red result counts as forked and a green one as single.
     */
    fun merge(old: DurationRead.Known?, fresh: Collection<DurationEntry>, forks: Int = 0): DurationRead.Known {
        val run = (old?.run ?: 0L) + 1
        val merged = LinkedHashMap<String, DurationEntry>()
        old?.entries?.let { merged.putAll(it) }
        val usedForks = forks.coerceIn(0, MAX_FORKS)
        for (entry in fresh) {
            if (!ClassNames.isValid(entry.className)) continue
            val millis = entry.millis.coerceIn(0, MAX_MS)
            val before = merged[entry.className]
            val timed = entry.result != DurationResult.SKIPPED
            val seeded = before != null && before.runs > 0
            merged[entry.className] = DurationEntry(
                className = entry.className,
                millis = millis,
                result = entry.result,
                run = run,
                forks = usedForks,
                runs = (before?.runs ?: 0L) + if (timed) 1 else 0,
                minMs = when {
                    !timed -> before?.minMs ?: 0L
                    seeded -> minOf(before?.minMs ?: millis, millis)
                    else -> millis
                },
                maxMs = when {
                    !timed -> before?.maxMs ?: 0L
                    seeded -> maxOf(before?.maxMs ?: millis, millis)
                    else -> millis
                },
                forkedRedRun = if (entry.result == DurationResult.RED && usedForks > 1) run else before?.forkedRedRun ?: 0L,
                singleGreenRun = if (entry.result == DurationResult.GREEN && usedForks == 1) run else before?.singleGreenRun ?: 0L,
            )
        }
        val kept = LinkedHashMap<String, DurationEntry>()
        var bytes = RESERVED_BYTES
        val newestFirst = merged.values.sortedWith(compareByDescending<DurationEntry> { it.run }.thenBy { it.className })
        for (entry in newestFirst) {
            val size = lineBytes(entry)
            if (kept.size >= MAX_CLASSES || bytes + size > MAX_BYTES) continue
            kept[entry.className] = entry
            bytes += size
        }
        return DurationRead.Known(run, kept)
    }

    private fun parseEntry(line: String, fileRun: Long, version: Int): DurationEntry? {
        val parts = line.split('\t')
        if (parts.size != if (version == 1) V1_COLUMNS else V2_COLUMNS) return null
        val name = parts[0]
        if (!ClassNames.isValid(name)) return null
        val millis = number(parts[1]) ?: return null
        if (millis > MAX_MS) return null
        val result = DurationResult.fromText(parts[2]) ?: return null
        val run = number(parts[3]) ?: return null
        if (run < 1 || run > fileRun) return null
        if (version == 1) {
            return if (result == DurationResult.SKIPPED) {
                DurationEntry(name, millis, result, run, runs = 0, minMs = 0, maxMs = 0)
            } else {
                DurationEntry(name, millis, result, run)
            }
        }

        val forks = number(parts[4]) ?: return null
        val runs = number(parts[5]) ?: return null
        val minMs = number(parts[6]) ?: return null
        val maxMs = number(parts[7]) ?: return null
        val forkedRedRun = number(parts[8]) ?: return null
        val singleGreenRun = number(parts[9]) ?: return null
        if (forks > MAX_FORKS || runs > fileRun) return null
        if (minMs > maxMs || maxMs > MAX_MS) return null
        if (result != DurationResult.SKIPPED && (runs < 1 || millis < minMs || millis > maxMs)) return null
        if (forkedRedRun > fileRun || singleGreenRun > fileRun) return null
        return DurationEntry(name, millis, result, run, forks.toInt(), runs, minMs, maxMs, forkedRedRun, singleGreenRun)
    }

    private fun number(text: String): Long? {
        if (text.isEmpty() || text.length > 18 || !text.all { it in '0'..'9' }) return null
        return text.toLong()
    }

    private fun lineBytes(entry: DurationEntry): Int =
        StringBuilder().also { it.appendEntry(entry) }.toString().toByteArray(StandardCharsets.UTF_8).size

    private fun StringBuilder.appendEntry(entry: DurationEntry) {
        append(entry.className).append('\t')
        append(entry.millis).append('\t')
        append(entry.result.text).append('\t')
        append(entry.run).append('\t')
        append(entry.forks).append('\t')
        append(entry.runs).append('\t')
        append(entry.minMs).append('\t')
        append(entry.maxMs).append('\t')
        append(entry.forkedRedRun).append('\t')
        append(entry.singleGreenRun).append('\n')
    }
}
