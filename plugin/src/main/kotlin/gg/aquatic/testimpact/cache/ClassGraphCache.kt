package gg.aquatic.testimpact.cache

import gg.aquatic.testimpact.cache.internal.CacheCodec
import gg.aquatic.testimpact.cache.internal.CacheFiles
import gg.aquatic.testimpact.cache.internal.CorruptCacheException
import gg.aquatic.testimpact.cache.internal.Decoded
import gg.aquatic.testimpact.graph.ClassFacts
import gg.aquatic.testimpact.graph.ClassGraphResult
import gg.aquatic.testimpact.graph.ClassGraphScanner
import gg.aquatic.testimpact.graph.ScanBudget
import gg.aquatic.testimpact.graph.internal.classfile.ClassFileReader
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Scans class roots like [ClassGraphScanner] but parses only class files whose content it has not seen before.
 * Each root has its own file in [dir]: a scan with a known result writes exactly the facts it saw, a scan that ended
 * unknown only adds to the file, so a partial scan never replaces a fuller one. The cache never
 * changes a result and never fails a scan: a missing, damaged or foreign file means everything is parsed again.
 * A file whose stat (size, times, device, inode; for a jar entry also jar size and CRC) equals the one recorded
 * with its content is served without being read; a stat is recorded only when the file is older than the scan
 * start by a safety margin (see StatTrust), and the scan start is taken once per scan from [now]. With
 * [statPrefilter] off every file is read and hashed. Residual risk: an edit that keeps size and modification time
 * and leaves no change time to compare (platforms without a unix view) is not noticed until the file changes
 * otherwise; likewise a network file system client may serve a stale stat within its attribute cache time (NFS
 * actimeo) after an edit from another client.
 * Concurrent writers (other scans, other processes) race on whole files; the last one wins and a lost update only
 * costs a re-parse.
 */
internal class ClassGraphCache(
    private val dir: Path,
    private val stamp: CacheStamp = CacheStamp.current,
    private val parse: (ByteArray) -> ClassFacts = ClassFileReader::read,
    private val log: (String) -> Unit = {},
    private val maxFileBytes: Long = CacheFiles.MAX_FILE_BYTES,
    private val now: () -> Instant = Instant::now,
    private val statPrefilter: Boolean = true,
    private val digests: () -> MessageDigest = { MessageDigest.getInstance("SHA-256") },
    private val shared: SharedFacts? = null,
) {
    private val snapshots = ConcurrentHashMap<String, AtomicReference<RootEntries>>()
    private val housekept = AtomicBoolean(false)

    fun scan(
        roots: List<Path>,
        maxClassBytes: Int = ClassGraphScanner.DEFAULT_MAX_CLASS_BYTES,
        maxRootBytes: Long = ScanBudget.DEFAULT_MAX_ROOT_BYTES,
    ): ClassGraphResult {
        val reader = CachingReader(::snapshot, parse, now(), statPrefilter, digests)
        val result = ClassGraphScanner.scan(roots, maxClassBytes, reader, maxRootBytes)
        val unknown = result is ClassGraphResult.Unknown
        for (root in roots.distinctBy(CachingReader::rootKey)) {
            try {
                val rootResult = reader.result(root)
                persist(root, rootResult, unknown)
                if (!unknown) share(root, rootResult)
            } catch (e: IOException) {
                log("class cache for ${CachingReader.rootKey(root)} not updated: ${e.javaClass.simpleName}: ${e.message}")
            } catch (e: RuntimeException) {
                log("class cache for ${CachingReader.rootKey(root)} not updated: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
        if (housekept.compareAndSet(false, true)) CacheFiles.housekeep(dir, Instant.now())
        return result
    }

    private fun persist(root: Path, result: CachingReader.RootResult, unknown: Boolean) {
        val key = result.entries.rootKey
        val file = dir.resolve(fileName(key))
        val previous = snapshot(root)
        val entries = if (unknown) merge(previous, result.entries) else result.entries
        val changed = if (unknown) {
            entries.entries.size != previous.entries.size || entries.stats != previous.stats
        } else {
            result.changed
        }
        if (!changed) {
            touchWhenOld(file)
            return
        }
        val bytes = CacheCodec.encode(stamp, key, entries.entries, entries.stats)
        if (bytes.size > maxFileBytes) {
            log("class cache for $key not written: ${bytes.size} bytes is larger than $maxFileBytes; an older file is left as it is")
            return
        }
        CacheFiles.writeAtomically(dir, file.fileName.toString(), bytes, log)
        snapshots.getOrPut(key) { AtomicReference(entries) }.set(entries)
    }

    /**
     * A scan that ended unknown saw only part of a root, so it never replaces a pack; one that parsed nothing leaves a
     * present pack alone, and a root without classes has no facts worth a pack.
     */
    private fun share(root: Path, result: CachingReader.RootResult) {
        val shared = shared ?: return
        if (result.entries.entries.isEmpty()) return
        val key = shared.key(root)
        if (result.parsed == 0 && shared.exists(key)) return
        shared.store(key, result.entries.entries)
    }

    /** A scan that ended unknown saw only part of the root, so it adds to the file and never prunes it. */
    private fun merge(previous: RootEntries, scanned: RootEntries): RootEntries =
        RootEntries(scanned.rootKey, previous.entries + scanned.entries, previous.stats + scanned.stats)

    private fun snapshot(root: Path): RootEntries {
        val key = CachingReader.rootKey(root)
        snapshots[key]?.let { return it.get() }
        val loaded = load(key).let { local -> if (local.entries.isEmpty()) seeded(root, local) else local }
        return snapshots.getOrPut(key) { AtomicReference(loaded) }.get()
    }

    /** The shared pack of [root] as a snapshot without stats, [local] when there is none. */
    private fun seeded(root: Path, local: RootEntries): RootEntries {
        val facts = shared?.load(shared.key(root)) ?: return local
        log("reused ${facts.size} shared entries for ${local.rootKey}")
        return RootEntries(local.rootKey, facts, emptyMap())
    }

    private fun load(key: String): RootEntries {
        val bytes = CacheFiles.read(dir.resolve(fileName(key)), log) ?: return RootEntries.empty(key)
        val decoded = try {
            CacheCodec.decode(bytes, stamp, key)
        } catch (e: CorruptCacheException) {
            Decoded.Rejected("malformed: ${e.message}")
        } catch (e: RuntimeException) {
            Decoded.Rejected("unreadable: ${e.javaClass.simpleName}: ${e.message}")
        }
        return when (decoded) {
            is Decoded.Entries -> RootEntries(key, decoded.entries, decoded.stats)
            is Decoded.Rejected -> {
                log("class cache for $key ignored: ${decoded.reason}")
                RootEntries.empty(key)
            }
        }
    }

    private fun touchWhenOld(file: Path) {
        try {
            val modified = Files.getLastModifiedTime(file).toInstant()
            if (modified.plus(TOUCH_AFTER).isBefore(Instant.now())) {
                Files.setLastModifiedTime(file, FileTime.from(Instant.now()))
            }
        } catch (_: IOException) {
        }
    }

    private companion object {
        val TOUCH_AFTER: Duration = Duration.ofDays(1)

        fun fileName(rootKey: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(rootKey.toByteArray(Charsets.UTF_8))
            val hex = digest.copyOf(16).joinToString("") { "%02x".format(it) }
            return hex + CacheFiles.CACHE_SUFFIX
        }
    }
}
