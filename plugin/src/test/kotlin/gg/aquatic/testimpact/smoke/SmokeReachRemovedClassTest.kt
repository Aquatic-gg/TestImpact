package gg.aquatic.testimpact.smoke

import gg.aquatic.testimpact.change.ChangeStatus
import gg.aquatic.testimpact.change.ChangedFile
import gg.aquatic.testimpact.smoke.SmokeFixtures.name
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class SmokeReachRemovedClassTest {

    @TempDir
    lateinit var directory: Path

    private val appMain = name("app.Main")

    private fun universe(): List<Path> {
        val content = SmokeFixtures.universe(directory.resolve("content"), appMain).single()
        val files = Files.walk(content).use { stream -> stream.filter { Files.isRegularFile(it) }.sorted().toList() }
        val jar = directory.resolve("fixture.jar")
        JarOutputStream(Files.newOutputStream(jar)).use { out ->
            for (file in files) {
                out.putNextEntry(JarEntry(content.relativize(file).joinToString("/")))
                Files.copy(file, out)
                out.closeEntry()
            }
        }
        return listOf(jar)
    }

    private fun decide(universe: List<Path>, file: ChangedFile) =
        SmokeReach.decide(SmokeFixtures.request(universe, SmokeFixtures.known(file)))

    @Test
    fun `a class removed from a changed file of a module off the smoke classpath is a run`() {
        val kept = SmokeFixtures.source("elsewhere/src/main/java", name("app.Orphan"))
        val before = assertNotNull(kept.before)
        val shrunk = ChangedFile(
            ChangeStatus.MODIFIED,
            before.copy(classes = listOf(name("app.Orphan"), "far.Removed")),
            kept.after,
        )
        val decision = decide(universe(), shrunk)
        assertEquals(SmokeReason.OUTSIDE_GRAPH, decision.reason, decision.detail)
        assertContains(decision.detail, "far.Removed")
    }

    @Test
    fun `a file deleted from a test set of a module off the smoke classpath is a run`() {
        val gone = SmokeFixtures.source("other/src/test/java", "far.Deleted")
        val decision = decide(universe(), ChangedFile(ChangeStatus.DELETED, gone.before, null))
        assertEquals(SmokeReason.OUTSIDE_GRAPH, decision.reason, decision.detail)
        assertContains(decision.detail, "far.Deleted")
    }
}
