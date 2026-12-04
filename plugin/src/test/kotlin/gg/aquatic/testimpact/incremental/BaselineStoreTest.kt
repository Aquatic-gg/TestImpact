package gg.aquatic.testimpact.incremental

import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class BaselineStoreTest {
    @TempDir
    lateinit var dir: Path

    private val repo = "a".repeat(64)
    private val build = "d".repeat(64)
    private val now = Instant.parse("2026-12-03T12:00:00Z")

    private fun commit(n: Int) = n.toString(16).padStart(40, '0')

    private fun record(task: String = ":test", commit: String = commit(1), repoId: String = repo, build: String = this.build) = BaselineRecord(
        repoId, build, commit,
        TreeSnapshot(
            pluginVersion = "1.0", task = task, writtenAt = "2026-12-02T10:00:00Z", baseRef = "origin/main",
            baseCommit = "c".repeat(40), mergeBase = commit, toolchain = "17", settings = "a".repeat(64),
            filter = "b".repeat(64), selection = "e".repeat(64), entries = emptyList(),
        ),
    )

    private fun age(file: Path, by: Duration) = Files.setLastModifiedTime(file, FileTime.from(now.minus(by)))

    private fun put(record: BaselineRecord, by: Duration) {
        val file = BaselineStore.path(dir, record.repoId, record.build, record.snapshot.task, record.commit)
        Files.createDirectories(file.parent)
        Files.write(file, BaselineFile.encode(record)!!)
        age(file, by)
    }

    private fun files(): List<Path> =
        Files.walk(dir).use { stream -> stream.filter { Files.isRegularFile(it) }.toList() }

    @Test
    fun `a written record reads back and a missing one is missing`() {
        assertEquals(BaselineRead.Missing, BaselineStore.read(dir, repo, build, ":test",commit(1)))
        assertTrue(BaselineStore.write(dir, record(), now))
        assertEquals(BaselineRead.Found(record()), BaselineStore.read(dir, repo, build, ":test",commit(1)))
        assertEquals(BaselineRead.Missing, BaselineStore.read(dir, repo, build, ":other",commit(1)))
    }

    @Test
    fun `the same task of another build has its own file`() {
        val other = "e".repeat(64)
        assertTrue(BaselineStore.write(dir, record(), now))
        assertTrue(BaselineStore.write(dir, record(build = other), now))
        assertEquals(2, files().size)
        assertEquals(BaselineRead.Found(record(build = other)), BaselineStore.read(dir, repo, other, ":test", commit(1)))
        assertEquals(BaselineRead.Found(record()), BaselineStore.read(dir, repo, build, ":test", commit(1)))
    }

    @Test
    fun `a task name cannot leave the store`() {
        val task = "../../x/../../escape"
        assertTrue(BaselineStore.write(dir, record(task = task), now))
        val written = files().single()
        assertTrue(written.startsWith(dir.resolve("v1").resolve(repo)))
        assertTrue(written.fileName.toString().matches(Regex("[0-9a-f]{16}-[0-9a-f]{40}\\.baseline")))
        assertEquals(BaselineRead.Found(record(task = task)), BaselineStore.read(dir, repo, build, task, commit(1)))
    }

    @Test
    fun `an id that is not hex is not addressable`() {
        assertFalse(BaselineStore.write(dir, record(commit = "../escape"), now))
        assertFalse(BaselineStore.write(dir, record(repoId = "../.."), now))
        assertFalse(BaselineStore.write(dir, record(build = "../.."), now))
        assertEquals(BaselineRead.Missing, BaselineStore.read(dir, "../..", build, ":test", commit(1)))
        assertEquals(BaselineRead.Missing, BaselineStore.read(dir, repo, "../..", ":test", commit(1)))
        assertEquals(BaselineRead.Missing, BaselineStore.read(dir, repo, build, ":test","../x"))
        assertTrue(files().isEmpty())
    }

    @Test
    fun `published lists the files of one commit in one repository`() {
        put(record(task = ":a:test"), Duration.ofHours(1))
        put(record(task = ":b:test"), Duration.ofHours(1))
        put(record(commit = commit(2)), Duration.ofHours(1))
        put(record(repoId = "b".repeat(64)), Duration.ofHours(1))

        val listed = BaselineStore.published(dir, repo, commit(1))
        assertEquals(2, listed.size)
        assertTrue(listed.all { it.fileName.toString().endsWith("-${commit(1)}.baseline") && it.startsWith(dir.resolve("v1").resolve(repo)) })
        assertEquals(1, BaselineStore.published(dir, repo, commit(2)).size)
        assertTrue(BaselineStore.published(dir, repo, commit(3)).isEmpty())
    }

    @Test
    fun `published of an invalid id or an empty store is empty`() {
        put(record(), Duration.ofHours(1))
        assertTrue(BaselineStore.published(dir, "../..", commit(1)).isEmpty())
        assertTrue(BaselineStore.published(dir, repo, "*").isEmpty())
        assertTrue(BaselineStore.published(dir, repo, "../x").isEmpty())
        assertTrue(BaselineStore.published(dir.resolve("missing"), repo, commit(1)).isEmpty())
    }

    @Test
    fun `a damaged file is corrupt`() {
        val file = BaselineStore.path(dir, repo, build, ":test",commit(1))
        Files.createDirectories(file.parent)
        Files.writeString(file, "garbage")
        assertEquals(BaselineRead.Corrupt, BaselineStore.read(dir, repo, build, ":test",commit(1)))
        Files.write(file, ByteArray(BaselineFile.MAX_BYTES + 10) { 'x'.code.toByte() })
        assertEquals(BaselineRead.Corrupt, BaselineStore.read(dir, repo, build, ":test",commit(1)))
    }

    @Test
    fun `housekeeping keeps the newest 20 per task`() {
        for (n in 1..25) put(record(commit = commit(n)), Duration.ofHours(30L - n))
        put(record(task = ":other", commit = commit(1)), Duration.ofHours(1))
        BaselineStore.housekeeping(dir, now)

        assertEquals(21, files().size)
        assertIs<BaselineRead.Missing>(BaselineStore.read(dir, repo, build, ":test",commit(5)))
        assertIs<BaselineRead.Found>(BaselineStore.read(dir, repo, build, ":test",commit(6)))
        assertIs<BaselineRead.Missing>(BaselineStore.read(dir, repo, build, ":test",commit(1)))
        assertIs<BaselineRead.Found>(BaselineStore.read(dir, repo, build, ":test",commit(25)))
        assertIs<BaselineRead.Found>(BaselineStore.read(dir, repo, build, ":other",commit(1)))
    }

    @Test
    fun `housekeeping drops records over 30 days and temp files over an hour`() {
        put(record(commit = commit(1)), Duration.ofDays(31))
        put(record(commit = commit(2)), Duration.ofDays(1))
        val folder = BaselineStore.path(dir, repo, build, ":test",commit(2)).parent
        val stale = Files.createFile(folder.resolve("testimpact-1.tmp"))
        val fresh = Files.createFile(folder.resolve("testimpact-2.tmp"))
        age(stale, Duration.ofHours(2))
        age(fresh, Duration.ofMinutes(5))

        BaselineStore.housekeeping(dir, now)

        assertEquals(BaselineRead.Missing, BaselineStore.read(dir, repo, build, ":test",commit(1)))
        assertIs<BaselineRead.Found>(BaselineStore.read(dir, repo, build, ":test",commit(2)))
        assertFalse(Files.exists(stale))
        assertTrue(Files.exists(fresh))
    }

    @Test
    fun `an empty repository directory is removed`() {
        put(record(), Duration.ofDays(40))
        val file = BaselineStore.path(dir, repo, build, ":test",commit(1))
        BaselineStore.housekeeping(dir, now)
        assertFalse(Files.exists(file.parent))
    }

    @Test
    fun `eight writers of one target leave a readable record`() {
        val pool = Executors.newFixedThreadPool(8)
        try {
            val start = CountDownLatch(1)
            val results = (1..8).map {
                pool.submit<Boolean> {
                    start.await()
                    BaselineStore.write(dir, record())
                }
            }
            start.countDown()
            results.forEach { assertTrue(it.get(30, TimeUnit.SECONDS)) }
        } finally {
            pool.shutdownNow()
        }
        assertEquals(BaselineRead.Found(record()), BaselineStore.read(dir, repo, build, ":test",commit(1)))
    }

    @Test
    fun `a read during writes sees a whole record or none, never a damaged one`() {
        val pool = Executors.newFixedThreadPool(2)
        try {
            val stop = java.util.concurrent.atomic.AtomicBoolean(false)
            val writer = pool.submit {
                while (!stop.get()) BaselineStore.write(dir, record())
            }
            val seen = (1..300).map { BaselineStore.read(dir, repo, build, ":test",commit(1)) }
            stop.set(true)
            writer.get(30, TimeUnit.SECONDS)
            assertTrue(seen.none { it == BaselineRead.Corrupt })
        } finally {
            pool.shutdownNow()
        }
    }
}
