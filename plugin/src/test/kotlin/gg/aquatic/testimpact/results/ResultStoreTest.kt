package gg.aquatic.testimpact.results

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ResultStoreTest {
    @TempDir
    lateinit var tmp: Path

    private val repo = "c".repeat(64)
    private val key = "ab" + "0".repeat(62)
    private val warnings = CopyOnWriteArrayList<String>()
    private var clock: Instant = Instant.parse("2026-06-01T00:00:00Z")

    private fun store(run: String, root: Path = tmp.resolve("store"), maxBytes: Long = ResultStore.MAX_BYTES) =
        ResultStore(root, repo, run, { clock }, warnings::add, ResultStore.MAX_AGE, maxBytes)

    private fun keyFile(k: String = key): Path = tmp.resolve("store").resolve(repo).resolve("g").resolve(k.substring(0, 2)).resolve(k)

    private fun files(): List<Path> = if (!tmp.resolve("store").exists()) emptyList() else Files.walk(tmp.resolve("store")).use { s -> s.filter { Files.isRegularFile(it) }.toList() }

    @Test
    fun `a green entry round trips`() {
        val store = store("run-a")

        assertNull(store.green(key))
        store.recordGreen(key, ":test")

        val entry = assertNotNull(store.green(key))
        assertEquals(1, entry.runs)
        assertEquals("run-a", entry.runId)
        assertEquals(":test", entry.task)
        assertEquals(clock, entry.at)
        assertTrue(warnings.isEmpty())
    }

    @Test
    fun `the count rises only when the last recording was another build`() {
        val first = store("run-a")
        first.recordGreen(key, ":test")
        first.recordGreen(key, ":integrationTest")
        assertEquals(1, first.green(key)?.runs)

        store("run-b").recordGreen(key, ":test")
        assertEquals(2, first.green(key)?.runs)

        store("run-b").recordGreen(key, ":test")
        assertEquals(2, first.green(key)?.runs)

        first.recordGreen(key, ":test")
        assertEquals(3, first.green(key)?.runs)
    }

    @Test
    fun `a green entry is a miss once it is older than the window`() {
        val store = store("run-a")
        store.recordGreen(key, ":test")

        clock = clock.plus(ResultStore.MAX_AGE).minusSeconds(1)
        assertNotNull(store.green(key))
        clock = clock.plusSeconds(2)
        assertNull(store.green(key))
    }

    @Test
    fun `a red mark blocks inside the window and expires outside it`() {
        val store = store("run-a")
        assertEquals(false, store.isRed("p.A"))

        store.markRed("p.A", ":test")
        assertEquals(true, store.isRed("p.A"))
        assertEquals(false, store.isRed("p.B"))
        assertEquals(true, store("run-b").isRed("p.A"))

        clock = clock.plus(ResultStore.MAX_AGE).plusSeconds(1)
        assertEquals(false, store.isRed("p.A"))
        assertTrue(warnings.isEmpty())
    }

    @Test
    fun `a key that is not 64 hex characters never reaches the file system`() {
        val store = store("run-a")

        for (bad in listOf("", "../../x", "AB" + "0".repeat(62), "ab".repeat(33), "ab")) {
            store.recordGreen(bad, ":test")
            assertNull(store.green(bad))
        }
        assertTrue(files().isEmpty() || !tmp.resolve("store").exists())
    }

    @Test
    fun `garbage, a foreign entry, an oversize file and a directory are misses with exactly one warning`() {
        val file = keyFile()
        file.parent.createDirectories()
        val store = store("run-a")

        file.writeText("garbage")
        assertNull(store.green(key))

        file.writeBytes(ResultEntry("d".repeat(64), 5, "x", clock, ":test").encode())
        assertNull(store.green(key))

        file.writeBytes(ByteArray(ResultEntry.MAX_BYTES + 1) { 'a'.code.toByte() })
        assertNull(store.green(key))

        Files.delete(file)
        file.createDirectories()
        assertNull(store.green(key))

        assertEquals(1, warnings.size, warnings.toString())
        assertTrue(warnings.single().contains("TestImpact result cache"))
    }

    @Test
    fun `a corrupt entry is replaced by the next recording`() {
        val file = keyFile()
        file.parent.createDirectories()
        file.writeText("garbage")
        val store = store("run-a")

        store.recordGreen(key, ":test")

        assertEquals(1, store.green(key)?.runs)
    }

    @Test
    fun `a corrupt red mark still blocks the class`() {
        val store = store("run-a")
        store.markRed("p.A", ":test")
        val mark = files().single()
        mark.writeText("garbage")

        assertTrue(store.isRed("p.A"))
        assertEquals(1, warnings.size)
    }

    @Test
    fun `a symbolic link is never followed`() {
        val target = tmp.resolve("target").also { it.writeBytes(ResultEntry(repo, 9, "x", clock, ":test").encode()) }
        val file = keyFile()
        file.parent.createDirectories()
        val created = runCatching { Files.createSymbolicLink(file, target) }
        assumeTrue(created.isSuccess, "symbolic links are not available")

        assertNull(store("run-a").green(key))
        assertEquals(1, warnings.size)
    }

    @Test
    fun `an unwritable root is one warning and a normal run`() {
        val blocker = tmp.resolve("blocker").also { it.writeText("a file where the store directory should be") }
        val store = store("run-a", root = blocker.resolve("store"))

        store.recordGreen(key, ":test")
        store.markRed("p.A", ":test")

        assertNull(store.green(key))
        assertEquals(1, warnings.size, warnings.toString())
    }

    @Test
    fun `housekeeping removes old entries and keeps recent ones`() {
        val store = store("run-a")
        store.recordGreen(key, ":test")
        val other = "cd" + "1".repeat(62)
        store.recordGreen(other, ":test")
        Files.setLastModifiedTime(keyFile(), FileTime.from(clock.minus(Duration.ofDays(15))))

        store.housekeep()

        assertTrue(!keyFile().exists())
        assertTrue(keyFile(other).exists())
        assertTrue(!keyFile().parent.exists(), "the emptied directory goes with it")
    }

    @Test
    fun `housekeeping removes the oldest entries until the store is under its size`() {
        val writer = store("run-a")
        val keys = (0 until 4).map { n -> "e$n" + "2".repeat(62) }
        keys.forEachIndexed { n, k ->
            writer.recordGreen(k, ":test")
            Files.setLastModifiedTime(keyFile(k), FileTime.from(clock.minus(Duration.ofDays(10L - n))))
        }
        val one = Files.size(keyFile(keys[0]))

        store("run-b", maxBytes = one * 2).housekeep()

        assertEquals(listOf(false, false, true, true), keys.map { keyFile(it).exists() })
    }

    @Test
    fun `housekeeping runs once per store and spares a young temp file of another process`() {
        val store = store("run-a")
        store.recordGreen(key, ":test")
        val directory = keyFile().parent
        val young = directory.resolve("testimpact-young.tmp").also { it.writeText("x") }
        val old = directory.resolve("testimpact-old.tmp").also { it.writeText("x") }
        Files.setLastModifiedTime(old, FileTime.from(clock.minus(Duration.ofHours(2))))
        Files.setLastModifiedTime(young, FileTime.from(clock.minus(Duration.ofMinutes(5))))

        store.housekeep()
        assertTrue(young.exists())
        assertTrue(!old.exists())

        old.writeText("again")
        Files.setLastModifiedTime(old, FileTime.from(clock.minus(Duration.ofHours(2))))
        store.housekeep()
        assertTrue(old.exists(), "a second call in the same build does nothing")
    }

    @Test
    fun `two writers racing on one store never leave an unreadable entry`() {
        val shared = tmp.resolve("store")
        val keys = (0 until 4).map { n -> "f$n" + "3".repeat(62) }
        val threads = 8
        val pool = Executors.newFixedThreadPool(threads)
        val start = CountDownLatch(1)
        val results = CopyOnWriteArrayList<Any?>()
        try {
            repeat(threads) { t ->
                pool.execute {
                    val own = ResultStore(shared, repo, "run-$t", { clock }, warnings::add)
                    start.await()
                    repeat(150) { i ->
                        val k = keys[(i + t) % keys.size]
                        own.recordGreen(k, ":test")
                        results.add(own.green(k))
                    }
                }
            }
            start.countDown()
        } finally {
            pool.shutdown()
        }
        assertTrue(pool.awaitTermination(60, TimeUnit.SECONDS))

        val reader = ResultStore(shared, repo, "run-reader", { clock })
        for (k in keys) {
            val entry = assertNotNull(reader.green(k))
            assertTrue(entry.runs >= 1, "runs ${entry.runs}")
        }
        assertTrue(results.filterNotNull().all { (it as ResultEntry).runs >= 1 })
        assertTrue(files().none { it.fileName.toString().endsWith(".tmp") })
    }
}
