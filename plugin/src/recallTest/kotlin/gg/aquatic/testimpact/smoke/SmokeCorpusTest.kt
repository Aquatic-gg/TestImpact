package gg.aquatic.testimpact.smoke

import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Timeout

@Tag("corpus")
@Tag("smokeCorpus")
class SmokeCorpusTest {

    @Test
    @Timeout(value = 30, unit = TimeUnit.MINUTES)
    fun `the corpus builds, the smoke runs green and the loaded set is not vacuous`() {
        SmokeCorpusFixture.open().use { corpus ->
            val plain = corpus.run("plain")
            assertEquals(TaskOutcome.SUCCESS, plain.task(":harness:smokeTest")?.outcome)
            assertEquals(TaskOutcome.SUCCESS, plain.task(":harness:testImpactSmokeReach")?.outcome)
            val report = corpus.report()
            assertEquals(1, report["schemaVersion"])
            assertEquals(true, report["configured"])
            assertEquals("skip", report["decision"], "an unmutated tree changes nothing a smoke run loads")

            val loaded = corpus.loaded()
            assertTrue(loaded.isNotEmpty())
            val expected = listOf(
                "server.Main", "server.mod.Extra", "server.UtilKt", "server.Annotated", "server.Main\$Inner", "server.Main\$Nested",
                "lib.BasePlugin", "lib.Greeting", "lib.Extension", "lib.Marker", "shared.Shared",
            )
            for (name in expected) assertTrue(name in loaded, "$name was not loaded: $loaded")
            assertFalse("server.Dead" in loaded, "an unreached class was loaded")
            assertTrue(loaded.none { it.startsWith("constlib.") }, "the compileOnly constants must be inlined: $loaded")

            val dyn = corpus.run("dyn")
            assertEquals(TaskOutcome.SUCCESS, dyn.task(":harness:smokeTest")?.outcome)
            assertTrue("dyn.Hidden" in corpus.loaded(), "the class named by a computed string was not loaded")
            assertEquals(true, corpus.report()["configured"])

            val nested = corpus.run("nested")
            assertEquals(TaskOutcome.SUCCESS, nested.task(":harness:smokeTest")?.outcome)
            assertEquals("skip", corpus.report()["decision"], "an unmutated tree changes nothing a smoke run loads")
            val inside = corpus.loaded()
            for (name in listOf("nested.Loader", "nested.ImplLoader", "impl.Entry", "impl.Used")) assertTrue(name in inside, "$name was not loaded: $inside")
            assertFalse("impl.Dead" in inside, "an unreached nested class was loaded")
        }
    }
}
