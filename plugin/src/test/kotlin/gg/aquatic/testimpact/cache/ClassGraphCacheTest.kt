package gg.aquatic.testimpact.cache

import gg.aquatic.testimpact.cache.CacheCorpus.CountingDigest
import gg.aquatic.testimpact.cache.CacheCorpus.CountingParser
import gg.aquatic.testimpact.cache.internal.CacheCodec
import gg.aquatic.testimpact.cache.internal.Decoded
import gg.aquatic.testimpact.graph.ClassGraphResult
import gg.aquatic.testimpact.graph.ClassGraphScanner
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.FileSystems
import java.nio.file.attribute.FileTime
import java.time.Duration
import java.time.Instant
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import org.junit.jupiter.api.Assumptions.assumeFalse
import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.io.path.deleteExisting
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.writeBytes
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

internal class ClassGraphCacheTest {
    @TempDir
    lateinit var tmp: Path

    private val stamp = CacheStamp(CacheStamp.FORMAT_VERSION, "1.0")
    private val logs = ArrayList<String>()
    private lateinit var corpus: Path
    private lateinit var cacheDir: Path

    private fun prepare() {
        corpus = CacheCorpus.create(tmp)
        cacheDir = tmp.resolve("cache")
    }

    private fun cache(
        parser: CountingParser,
        stamp: CacheStamp = this.stamp,
        dir: Path = cacheDir,
        clock: () -> Instant = { Instant.now().plus(Duration.ofHours(1)) },
        digest: CountingDigest = CountingDigest(),
    ) = ClassGraphCache(dir, stamp, parser, logs::add, now = clock, digests = { digest })

    private fun cacheFile(): Path = cacheDir.listDirectoryEntries("*.bin").single()

    private fun statsOf(root: Path): Map<String, StatEntry> {
        val decoded = CacheCodec.decode(Files.readAllBytes(cacheFile()), stamp, CachingReader.rootKey(root))
        return assertIs<Decoded.Entries>(decoded).stats
    }

    private fun classFiles(root: Path): List<Path> =
        Files.walk(root).use { s -> s.filter { it.name.endsWith(".class") }.sorted().toList() }

    /** Same size, different content and a different hash; the class stays readable. */
    private fun alterInPlace(file: Path) {
        val bytes = Files.readAllBytes(file)
        bytes[5] = (bytes[5] + 1).toByte()
        file.writeBytes(bytes)
    }

    private fun totalBytes(root: Path): Long = classFiles(root).sumOf { Files.size(it) }

    private fun entriesOf(root: Path, stamp: CacheStamp = this.stamp): Int {
        val decoded = CacheCodec.decode(Files.readAllBytes(cacheFile()), stamp, CachingReader.rootKey(root))
        return assertIs<Decoded.Entries>(decoded).entries.size
    }

    private fun distinctClasses(root: Path): Int {
        val parser = CountingParser()
        cache(parser, dir = tmp.resolve("reference")).scan(listOf(root))
        return parser.count
    }

    @Test
    fun `cold scan parses everything and a warm scan parses nothing`() {
        prepare()
        val expected = ClassGraphScanner.scan(listOf(corpus))
        val cold = CountingParser()
        CacheCorpus.assertSameGraph(expected, cache(cold).scan(listOf(corpus)))
        assertTrue(cold.count > 0)
        val warm = CountingParser()
        CacheCorpus.assertSameGraph(expected, cache(warm).scan(listOf(corpus)))
        assertEquals(0, warm.count)
        assertEquals(cold.count, entriesOf(corpus))
    }

    @Test
    fun `cold, warm and plain scans give the same content key for every class and a changed file moves only its own`() {
        prepare()
        val plain = assertIs<ClassGraphResult.Known>(ClassGraphScanner.scan(listOf(corpus))).contents
        val cold = assertIs<ClassGraphResult.Known>(cache(CountingParser()).scan(listOf(corpus))).contents
        val warmParser = CountingParser()
        val warm = assertIs<ClassGraphResult.Known>(cache(warmParser).scan(listOf(corpus))).contents

        assertTrue(plain.isNotEmpty())
        assertEquals(0, warmParser.count)
        assertEquals(plain, cold)
        assertEquals(plain, warm)

        alterInPlace(classFiles(corpus).first())
        val changed = assertIs<ClassGraphResult.Known>(cache(CountingParser()).scan(listOf(corpus))).contents
        assertEquals(1, plain.keys.count { plain.getValue(it) != changed[it] })
    }

    @Test
    fun `a file larger than the cap is not written`() {
        prepare()
        val expected = ClassGraphScanner.scan(listOf(corpus))
        val result = ClassGraphCache(cacheDir, stamp, CountingParser(), logs::add, maxFileBytes = 16).scan(listOf(corpus))
        CacheCorpus.assertSameGraph(expected, result)
        assertTrue(!cacheDir.exists() || cacheDir.listDirectoryEntries("*.bin").isEmpty())
        assertTrue(logs.any { "not written" in it && "larger than 16" in it }, logs.toString())
    }

    @Test
    fun `a new class file is the only one parsed`() {
        prepare()
        cache(CountingParser()).scan(listOf(corpus))
        val before = entriesOf(corpus)
        val extra = checkNotNull(javaClass.classLoader.getResourceAsStream("gg/aquatic/testimpact/cache/CacheFilesTest.class")).use { it.readBytes() }
        corpus.resolve("k0/Extra.class").writeBytes(extra)
        val parser = CountingParser()
        val result = cache(parser).scan(listOf(corpus))
        assertEquals(1, parser.count)
        CacheCorpus.assertSameGraph(ClassGraphScanner.scan(listOf(corpus)), result)
        assertEquals(before + 1, entriesOf(corpus))
    }

    @Test
    fun `a deleted class file is pruned from the file`() {
        prepare()
        cache(CountingParser()).scan(listOf(corpus))
        val victim = Files.walk(corpus).use { s -> s.filter { it.name.endsWith(".class") }.sorted().findFirst().get() }
        victim.deleteExisting()
        val parser = CountingParser()
        val result = cache(parser).scan(listOf(corpus))
        assertEquals(0, parser.count)
        CacheCorpus.assertSameGraph(ClassGraphScanner.scan(listOf(corpus)), result)
        assertEquals(distinctClasses(corpus), entriesOf(corpus))
    }

    @Test
    fun `another plugin version parses everything again and rewrites the file`() {
        prepare()
        val first = CountingParser()
        cache(first, CacheStamp(1, "1.0")).scan(listOf(corpus))
        val second = CountingParser()
        val newer = CacheStamp(1, "2.0")
        val result = cache(second, newer).scan(listOf(corpus))
        assertEquals(first.count, second.count)
        assertTrue(logs.any { it.contains("plugin version") }, logs.toString())
        CacheCorpus.assertSameGraph(ClassGraphScanner.scan(listOf(corpus)), result)
        assertEquals(second.count, entriesOf(corpus, newer))
    }

    @Test
    fun `a damaged cache file is ignored and replaced`() {
        prepare()
        cache(CountingParser()).scan(listOf(corpus))
        val file = cacheFile()
        val good = Files.readAllBytes(file)
        assertTrue(good.size > 100)
        val expected = ClassGraphScanner.scan(listOf(corpus))
        for (damaged in listOf(good.copyOf(good.size / 2), ByteArray(300) { (it * 7).toByte() }, ByteArray(0))) {
            file.writeBytes(damaged)
            val parser = CountingParser()
            CacheCorpus.assertSameGraph(expected, cache(parser).scan(listOf(corpus)))
            assertTrue(parser.count > 0)
            assertEquals(parser.count, entriesOf(corpus))
        }
    }

    @Test
    fun `a directory in place of the cache file does not fail the scan`() {
        prepare()
        cache(CountingParser()).scan(listOf(corpus))
        val file = cacheFile()
        file.deleteExisting()
        Files.createDirectory(file)
        val result = cache(CountingParser()).scan(listOf(corpus))
        CacheCorpus.assertSameGraph(ClassGraphScanner.scan(listOf(corpus)), result)
        assertTrue(Files.isDirectory(file))
    }

    @Test
    fun `an unwritable cache directory does not fail the scan`() {
        prepare()
        val blocker = tmp.resolve("blocker")
        blocker.writeBytes(byteArrayOf(1))
        val result = cache(CountingParser(), dir = blocker.resolve("cache")).scan(listOf(corpus))
        CacheCorpus.assertSameGraph(ClassGraphScanner.scan(listOf(corpus)), result)
        assertTrue(logs.any { it.contains("not written") || it.contains("not updated") }, logs.toString())
    }

    @Test
    fun `a malformed class is unreadable alone and the readable classes are cached`() {
        prepare()
        val broken = corpus.resolve("k0/Broken.class")
        broken.writeBytes(byteArrayOf(1, 2, 3, 4, 5))
        val cold = CountingParser()
        val coldResult = assertIs<ClassGraphResult.Known>(cache(cold).scan(listOf(corpus)))
        assertEquals(listOf("k0.Broken"), coldResult.unreadable.map { it.name })
        val stored = entriesOf(corpus)
        assertEquals(distinctClasses(corpus.also { broken.deleteExisting() }), stored)
        val warm = CountingParser()
        assertIs<ClassGraphResult.Known>(cache(warm).scan(listOf(corpus)))
        assertEquals(0, warm.count)
    }

    @Test
    fun `an unknown scan keeps the entries of the last known scan`() {
        prepare()
        assertIs<ClassGraphResult.Known>(cache(CountingParser()).scan(listOf(corpus)))
        val known = entriesOf(corpus)
        val knownStats = statsOf(corpus)
        val limit = totalBytes(corpus) / 2
        val victim = classFiles(corpus).first()
        victim.deleteExisting()
        assertIs<ClassGraphResult.Unknown>(cache(CountingParser()).scan(listOf(corpus), maxRootBytes = limit))
        assertEquals(known, entriesOf(corpus))
        assertEquals(knownStats.keys, statsOf(corpus).keys)
    }

    @Test
    fun `a known scan after an unknown one prunes the entries of deleted classes`() {
        prepare()
        cache(CountingParser()).scan(listOf(corpus))
        classFiles(corpus).first().deleteExisting()
        val limit = totalBytes(corpus) / 2
        assertIs<ClassGraphResult.Unknown>(cache(CountingParser()).scan(listOf(corpus), maxRootBytes = limit))
        val parser = CountingParser()
        assertIs<ClassGraphResult.Known>(cache(parser).scan(listOf(corpus)))
        assertEquals(0, parser.count)
        assertEquals(distinctClasses(corpus), entriesOf(corpus))
    }

    @Test
    fun `a jar root is cached like a directory root`() {
        prepare()
        val jar = CacheCorpus.jar(corpus, tmp.resolve("classes.jar"))
        val expected = ClassGraphScanner.scan(listOf(jar))
        val cold = CountingParser()
        CacheCorpus.assertSameGraph(expected, cache(cold).scan(listOf(jar)))
        val warm = CountingParser()
        CacheCorpus.assertSameGraph(expected, cache(warm).scan(listOf(jar)))
        assertTrue(cold.count > 0)
        assertEquals(0, warm.count)
    }

    @Test
    fun `a warm unchanged scan leaves the file alone`() {
        prepare()
        cache(CountingParser()).scan(listOf(corpus))
        val file = cacheFile()
        val bytes = Files.readAllBytes(file)
        val modified = Files.getLastModifiedTime(file)
        val parser = CountingParser()
        cache(parser).scan(listOf(corpus))
        assertEquals(0, parser.count)
        assertContentEquals(bytes, Files.readAllBytes(file))
        assertEquals(modified, Files.getLastModifiedTime(file))
        assertEquals(listOf(file.name), cacheDir.listDirectoryEntries().map { it.name })
    }

    @Test
    fun `a warm scan refreshes an old file so housekeeping keeps it`() {
        prepare()
        cache(CountingParser()).scan(listOf(corpus))
        val file = cacheFile()
        val bytes = Files.readAllBytes(file)
        Files.setLastModifiedTime(file, FileTime.from(Instant.now().minus(Duration.ofDays(8))))
        val parser = CountingParser()
        cache(parser).scan(listOf(corpus))
        assertEquals(0, parser.count)
        assertTrue(file.exists())
        assertContentEquals(bytes, Files.readAllBytes(file))
        assertTrue(Files.getLastModifiedTime(file).toInstant().isAfter(Instant.now().minus(Duration.ofHours(1))))
    }

    @Test
    fun `housekeeping removes stale files and keeps fresh ones`() {
        prepare()
        Files.createDirectories(cacheDir)
        val staleTemp = cacheDir.resolve("a.bin.1-2.tmp").also { it.writeBytes(byteArrayOf(1)) }
        val freshTemp = cacheDir.resolve("b.bin.1-3.tmp").also { it.writeBytes(byteArrayOf(1)) }
        val staleCache = cacheDir.resolve("old.bin").also { it.writeBytes(byteArrayOf(1)) }
        val freshCache = cacheDir.resolve("recent.bin").also { it.writeBytes(byteArrayOf(1)) }
        val now = Instant.now()
        Files.setLastModifiedTime(staleTemp, FileTime.from(now.minus(Duration.ofHours(2))))
        Files.setLastModifiedTime(staleCache, FileTime.from(now.minus(Duration.ofDays(8))))
        Files.setLastModifiedTime(freshCache, FileTime.from(now.minus(Duration.ofDays(6))))
        cache(CountingParser()).scan(listOf(corpus))
        assertFalse(staleTemp.exists())
        assertFalse(staleCache.exists())
        assertTrue(freshTemp.exists())
        assertTrue(freshCache.exists())
    }

    @Test
    fun `a warm unchanged scan hashes nothing and equals a plain scan`() {
        prepare()
        val expected = ClassGraphScanner.scan(listOf(corpus))
        val coldDigest = CountingDigest()
        cache(CountingParser(), digest = coldDigest).scan(listOf(corpus))
        assertTrue(coldDigest.count > 0)
        val warmDigest = CountingDigest()
        val warm = CountingParser()
        val result = cache(warm, digest = warmDigest).scan(listOf(corpus))
        assertEquals(0, warmDigest.count)
        assertEquals(0, warm.count)
        CacheCorpus.assertSameGraph(expected, result)
        assertEquals(coldDigest.count, statsOf(corpus).size)
    }

    @Test
    fun `a file with new content and a new time is read again`() {
        prepare()
        cache(CountingParser()).scan(listOf(corpus))
        val victim = classFiles(corpus).first()
        val before = Files.getLastModifiedTime(victim)
        alterInPlace(victim)
        Files.setLastModifiedTime(victim, FileTime.from(before.toInstant().plusSeconds(30)))
        val digest = CountingDigest()
        val parser = CountingParser()
        val result = cache(parser, digest = digest).scan(listOf(corpus))
        assertEquals(1, digest.count)
        assertEquals(1, parser.count)
        CacheCorpus.assertSameGraph(ClassGraphScanner.scan(listOf(corpus)), result)
    }

    @Test
    fun `same size and restored time is detected through the change time`() {
        assumeTrue(FileSystems.getDefault().supportedFileAttributeViews().contains("unix"))
        prepare()
        cache(CountingParser()).scan(listOf(corpus))
        val victim = classFiles(corpus).first()
        val before = Files.getLastModifiedTime(victim)
        alterInPlace(victim)
        Files.setLastModifiedTime(victim, before)
        val parser = CountingParser()
        cache(parser).scan(listOf(corpus))
        assertEquals(1, parser.count)
    }

    @Test
    fun `without a change time a same size edit with a restored time is served stale`() {
        assumeFalse(FileSystems.getDefault().supportedFileAttributeViews().contains("unix"))
        prepare()
        cache(CountingParser()).scan(listOf(corpus))
        val victim = classFiles(corpus).first()
        val before = Files.getLastModifiedTime(victim)
        alterInPlace(victim)
        Files.setLastModifiedTime(victim, before)
        val parser = CountingParser()
        cache(parser).scan(listOf(corpus))
        assertEquals(0, parser.count)
    }

    @Test
    fun `an edit right after the scan start is not hidden by a restored time`() {
        prepare()
        val modified = FileTime.from(Instant.now().minus(Duration.ofHours(1)).truncatedTo(java.time.temporal.ChronoUnit.SECONDS).plusMillis(123))
        val files = classFiles(corpus)
        files.forEach { Files.setLastModifiedTime(it, modified) }
        val clock = { modified.toInstant().plusSeconds(1) }
        cache(CountingParser(), clock = clock).scan(listOf(corpus))
        assertTrue(statsOf(corpus).isEmpty())
        alterInPlace(files.first())
        Files.setLastModifiedTime(files.first(), modified)
        val parser = CountingParser()
        val result = cache(parser, clock = clock).scan(listOf(corpus))
        assertEquals(1, parser.count)
        CacheCorpus.assertSameGraph(ClassGraphScanner.scan(listOf(corpus)), result)
    }

    @Test
    fun `a warm scan with a smaller cap lists the same unreadable classes as a cold one`() {
        prepare()
        cache(CountingParser()).scan(listOf(corpus))
        val expected = assertIs<ClassGraphResult.Known>(ClassGraphScanner.scan(listOf(corpus), 64))
        assertTrue(expected.unreadable.isNotEmpty())
        val warm = assertIs<ClassGraphResult.Known>(cache(CountingParser()).scan(listOf(corpus), maxClassBytes = 64))
        assertEquals(expected.unreadable, warm.unreadable)
        assertEquals(expected.graph.classes, warm.graph.classes)
        CacheCorpus.assertSameGraph(ClassGraphScanner.scan(listOf(corpus)), cache(CountingParser()).scan(listOf(corpus)))
    }

    @Test
    fun `a warm scan over the root budget is unknown like a cold one`() {
        prepare()
        cache(CountingParser()).scan(listOf(corpus))
        val limit = totalBytes(corpus) / 2
        val expected = ClassGraphScanner.scan(listOf(corpus), maxRootBytes = limit)
        assertIs<ClassGraphResult.Unknown>(expected)
        assertEquals(expected, cache(CountingParser()).scan(listOf(corpus), maxRootBytes = limit))
        CacheCorpus.assertSameGraph(ClassGraphScanner.scan(listOf(corpus)), cache(CountingParser()).scan(listOf(corpus)))
    }

    @Test
    fun `an unchanged jar hashes nothing and a rewritten jar is hashed`() {
        prepare()
        val jar = CacheCorpus.jar(corpus, tmp.resolve("classes.jar"))
        val coldDigest = CountingDigest()
        cache(CountingParser(), digest = coldDigest).scan(listOf(jar))
        assertTrue(coldDigest.count > 0)
        val warmDigest = CountingDigest()
        CacheCorpus.assertSameGraph(ClassGraphScanner.scan(listOf(jar)), cache(CountingParser(), digest = warmDigest).scan(listOf(jar)))
        assertEquals(0, warmDigest.count)

        val before = Files.getLastModifiedTime(jar)
        CacheCorpus.jar(corpus, jar)
        Files.setLastModifiedTime(jar, FileTime.from(before.toInstant().plusSeconds(30)))
        val rewritten = CountingDigest()
        cache(CountingParser(), digest = rewritten).scan(listOf(jar))
        assertEquals(coldDigest.count, rewritten.count)
    }

    @Test
    fun `duplicate jar entry names are read on every run`() {
        prepare()
        val files = classFiles(corpus)
        val jar = tmp.resolve("dup.jar")
        JarOutputStream(Files.newOutputStream(jar)).use { out ->
            for ((name, file) in listOf("k/AAAA.class" to files[0], "k/BBBB.class" to files[1])) {
                out.putNextEntry(JarEntry(name))
                out.write(Files.readAllBytes(file))
                out.closeEntry()
            }
        }
        val raw = Files.readAllBytes(jar)
        val from = "k/BBBB.class".toByteArray()
        val to = "k/AAAA.class".toByteArray()
        var index = 0
        while (index <= raw.size - from.size) {
            if (from.indices.all { raw[index + it] == from[it] }) {
                to.copyInto(raw, index)
                index += from.size
            } else {
                index++
            }
        }
        jar.writeBytes(raw)
        val expected = ClassGraphScanner.scan(listOf(jar))
        val cold = CountingDigest()
        CacheCorpus.assertSameGraph(expected, cache(CountingParser(), digest = cold).scan(listOf(jar)))
        assertEquals(2, cold.count)
        assertTrue(statsOf(jar).isEmpty())
        val warm = CountingDigest()
        CacheCorpus.assertSameGraph(expected, cache(CountingParser(), digest = warm).scan(listOf(jar)))
        assertEquals(2, warm.count)
    }

    @Test
    fun `a jar entry whose declared size is not the size read is never trusted`() {
        prepare()
        val jar = tmp.resolve("lying.jar")
        JarOutputStream(Files.newOutputStream(jar)).use { out ->
            out.putNextEntry(JarEntry("k/Only.class"))
            out.write(Files.readAllBytes(classFiles(corpus).first()))
            out.closeEntry()
        }
        val raw = Files.readAllBytes(jar)
        val real = ClassGraphScanner.scan(listOf(jar))
        assertIs<ClassGraphResult.Known>(real)
        val central = byteArrayOf(0x50, 0x4b, 0x01, 0x02)
        val at = (0..raw.size - central.size).first { index -> central.indices.all { raw[index + it] == central[it] } }
        raw[at + 24] = 10
        raw[at + 25] = 0
        raw[at + 26] = 0
        raw[at + 27] = 0
        jar.writeBytes(raw)
        val limit = 16L
        val cold = ClassGraphScanner.scan(listOf(jar), maxRootBytes = limit)
        assertIs<ClassGraphResult.Unknown>(cold)
        assertIs<ClassGraphResult.Known>(cache(CountingParser()).scan(listOf(jar)))
        assertTrue(statsOf(jar).isEmpty())
        assertEquals(cold, cache(CountingParser()).scan(listOf(jar), maxRootBytes = limit))
    }

    @Test
    fun `a symlinked jar is stat-ed through its target`() {
        prepare()
        val real = CacheCorpus.jar(corpus, tmp.resolve("real.jar"))
        val link = tmp.resolve("linked.jar")
        try {
            Files.createSymbolicLink(link, real)
        } catch (e: UnsupportedOperationException) {
            assumeTrue(false, "the platform cannot create symbolic links here")
        } catch (e: java.io.IOException) {
            assumeTrue(false, "the platform cannot create symbolic links here")
        }
        val coldDigest = CountingDigest()
        cache(CountingParser(), digest = coldDigest).scan(listOf(link))
        val before = Files.getLastModifiedTime(real)
        CacheCorpus.jar(corpus, real)
        Files.setLastModifiedTime(real, FileTime.from(before.toInstant().plusSeconds(30)))
        val rewritten = CountingDigest()
        cache(CountingParser(), digest = rewritten).scan(listOf(link))
        assertEquals(coldDigest.count, rewritten.count)
    }

    @Test
    fun `the stat of a deleted file is dropped`() {
        prepare()
        cache(CountingParser()).scan(listOf(corpus))
        val before = statsOf(corpus)
        val victim = classFiles(corpus).first()
        val name = corpus.toRealPath().relativize(victim.toRealPath()).joinToString("/")
        assertTrue(name in before.keys, before.keys.toString())
        victim.deleteExisting()
        cache(CountingParser()).scan(listOf(corpus))
        val after = statsOf(corpus)
        assertFalse(name in after.keys)
        assertEquals(before.size - 1, after.size)
    }

    @Test
    fun `a file of the previous format is ignored logged and parsed again`() {
        prepare()
        val old = CountingParser()
        cache(old, CacheStamp(1, stamp.pluginVersion)).scan(listOf(corpus))
        val parser = CountingParser()
        val result = cache(parser).scan(listOf(corpus))
        assertEquals(old.count, parser.count)
        assertTrue(logs.any { "ignored" in it && "format version 1" in it }, logs.toString())
        CacheCorpus.assertSameGraph(ClassGraphScanner.scan(listOf(corpus)), result)
        assertTrue(statsOf(corpus).isNotEmpty())
    }
}
