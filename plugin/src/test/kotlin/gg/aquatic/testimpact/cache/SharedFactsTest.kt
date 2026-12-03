package gg.aquatic.testimpact.cache

import gg.aquatic.testimpact.cache.CacheCorpus.CountingParser
import gg.aquatic.testimpact.graph.ClassGraphScanner
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.time.Instant
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.writeBytes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal class SharedFactsTest {
    @TempDir
    lateinit var tmp: Path

    private val stamp = CacheStamp(CacheStamp.FORMAT_VERSION, "1.0")
    private val repoId = "a".repeat(64)
    private val logs = ArrayList<String>()
    private val base: Path get() = tmp.resolve("analysis")

    private fun checkout(name: String): Path = tmp.resolve(name).also(Files::createDirectories)

    private fun shared(settings: Path, stamp: CacheStamp = this.stamp, repo: String = repoId, maxPacks: Int = SharedFacts.MAX_PACKS) =
        SharedFacts(base, repo, settings, stamp, maxPacks = maxPacks, log = logs::add)

    private fun cache(settings: Path, parser: CountingParser, shared: SharedFacts? = shared(settings)) =
        ClassGraphCache(settings.resolve("cache"), stamp, parser, logs::add, now = { Instant.now().plusSeconds(3600) }, shared = shared)

    private fun packs(): List<Path> = base.resolve("v${stamp.formatVersion}").resolve(repoId).listDirectoryEntries("*.bin")

    @Test
    fun `a second checkout with the same key parses nothing`() {
        val a = checkout("a")
        val b = checkout("b")
        val rootA = CacheCorpus.create(a)
        val rootB = CacheCorpus.create(b)
        val cold = CountingParser()
        cache(a, cold).scan(listOf(rootA))
        assertTrue(cold.count > 0)

        val parser = CountingParser()
        val result = cache(b, parser).scan(listOf(rootB))

        assertEquals(0, parser.count)
        CacheCorpus.assertSameGraph(ClassGraphScanner.scan(listOf(rootB)), result)
        assertTrue(logs.any { it.startsWith("reused ") && "shared entries" in it }, logs.toString())
    }

    @Test
    fun `the key is relative inside the settings directory and absolute outside it`() {
        val a = checkout("a")
        val facts = shared(a)

        assertEquals("$repoId/corpus", facts.key(a.resolve("corpus")))
        assertEquals("$repoId/x/y", facts.key(a.resolve("x").resolve("y").resolve("..").resolve("y")))
        assertNotEquals("$repoId/other", facts.key(tmp.resolve("other")))
        assertTrue(facts.key(tmp.resolve("other")).endsWith("/other"))
    }

    @Test
    fun `a pack of another plugin version is a miss`() {
        val a = checkout("a")
        val b = checkout("b")
        val rootA = CacheCorpus.create(a)
        val rootB = CacheCorpus.create(b)
        val cold = CountingParser()
        cache(a, cold).scan(listOf(rootA))

        val parser = CountingParser()
        val foreign = shared(b, stamp = CacheStamp(CacheStamp.FORMAT_VERSION, "2.0"))
        cache(b, parser, foreign).scan(listOf(rootB))

        assertEquals(cold.count, parser.count)
        assertTrue(logs.any { "ignored" in it }, logs.toString())
    }

    @Test
    fun `a corrupt pack is a miss and is replaced`() {
        val a = checkout("a")
        val b = checkout("b")
        val rootA = CacheCorpus.create(a)
        val rootB = CacheCorpus.create(b)
        val cold = CountingParser()
        cache(a, cold).scan(listOf(rootA))
        packs().single().writeBytes(ByteArray(64) { it.toByte() })

        val parser = CountingParser()
        val result = cache(b, parser).scan(listOf(rootB))

        assertEquals(cold.count, parser.count)
        CacheCorpus.assertSameGraph(ClassGraphScanner.scan(listOf(rootB)), result)
        assertTrue(shared(b).load(shared(b).key(rootB)) != null)
    }

    @Test
    fun `a pack is not rewritten when nothing was parsed`() {
        val a = checkout("a")
        val b = checkout("b")
        val rootA = CacheCorpus.create(a)
        val rootB = CacheCorpus.create(b)
        cache(a, CountingParser()).scan(listOf(rootA))
        val pack = packs().single()
        val old = FileTime.from(Instant.now().minusSeconds(2 * 3600).truncatedTo(java.time.temporal.ChronoUnit.SECONDS))
        Files.setLastModifiedTime(pack, old)

        cache(b, CountingParser()).scan(listOf(rootB))

        assertEquals(old, Files.getLastModifiedTime(pack))
    }

    @Test
    fun `without a shared tier nothing is written beside the local cache`() {
        val a = checkout("a")
        val rootA = CacheCorpus.create(a)

        cache(a, CountingParser(), shared = null).scan(listOf(rootA))

        assertTrue(!Files.exists(base))
    }

    @Test
    fun `a load of a missing pack is null`() {
        assertNull(shared(checkout("a")).load("$repoId/none"))
    }

    @Test
    fun `packs beyond the cap are removed oldest first`() {
        val a = checkout("a")
        val facts = shared(a, maxPacks = 2)
        facts.store("$repoId/one", emptyMap())
        val dir = packs().single()
        Files.setLastModifiedTime(dir, FileTime.from(Instant.now().minusSeconds(3 * 3600)))
        val second = shared(a, maxPacks = 2)
        second.store("$repoId/two", emptyMap())
        Files.setLastModifiedTime(packs().first { it != dir }, FileTime.from(Instant.now().minusSeconds(2 * 3600)))
        shared(a, maxPacks = 2).store("$repoId/three", emptyMap())

        assertEquals(2, packs().size)
        assertTrue(!Files.exists(dir))
    }

    @Test
    fun `a write sweeps the other repositories and formats of the tier too`() {
        val a = checkout("a")
        val foreign = Files.createDirectories(base.resolve("v1").resolve("b".repeat(64)))
        val stale = Files.createFile(foreign.resolve("old.bin"))
        Files.setLastModifiedTime(stale, FileTime.from(Instant.now().minusSeconds(8 * 24 * 3600L)))
        val crowded = Files.createDirectories(base.resolve("v${stamp.formatVersion}").resolve("c".repeat(64)))
        val ages = listOf(1L, 2L, 3L)
        val crowd = ages.map { hours ->
            Files.createFile(crowded.resolve("p$hours.bin")).also {
                Files.setLastModifiedTime(it, FileTime.from(Instant.now().minusSeconds(hours * 3600)))
            }
        }

        shared(a, maxPacks = 2).store("$repoId/x", emptyMap())

        assertTrue(!Files.exists(stale))
        assertTrue(!Files.exists(foreign))
        assertEquals(listOf(true, true, false), crowd.map { Files.exists(it) })
        assertEquals(1, packs().size)
    }

    @Test
    fun `a root without classes shares no pack`() {
        val a = checkout("a")
        val empty = Files.createDirectories(a.resolve("empty"))

        cache(a, CountingParser()).scan(listOf(empty))

        assertTrue(!Files.exists(base.resolve("v${stamp.formatVersion}").resolve(repoId)) || packs().isEmpty())
    }

    @Test
    fun `an oversized pack is not written`() {
        val a = checkout("a")
        val tiny = SharedFacts(base, repoId, a, stamp, maxFileBytes = 1, log = logs::add)

        assertTrue(!tiny.store("$repoId/big", emptyMap()))
        assertTrue(logs.any { "not written" in it })
    }
}
