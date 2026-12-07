package gg.aquatic.testimpact.smoke

import gg.aquatic.testimpact.recall.CorpusFixture
import groovy.json.JsonOutput
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Timeout

@Tag("corpus")
@Tag("smokeRecall")
class SmokeRecallTest {

    @Test
    @Timeout(value = 90, unit = TimeUnit.MINUTES)
    fun noSmokeMutantEscapesEitherOracle() {
        SmokeCorpusFixture.open(SEED).use { corpus ->
            val planned = SmokePlan.build(corpus.root, SEED)
            println("smoke recall corpus: ${planned.size} mutants planned")
            assertTrue(planned.size >= MIN_PLANNED, "the smoke corpus plans only ${planned.size} mutants")
            val nested = planned.count { it.variant == "nested" }
            assertTrue(nested >= SmokePlan.NESTED_SWAPS, "the plan holds $nested nested mutants, fewer than the ${SmokePlan.NESTED_SWAPS} hand written ones")
            val run = SmokeRecallHarness(corpus, planned).run()
            val text = run.text()
            CorpusFixture.writeReport("smoke-recall", text, JsonOutput.toJson(report(run)))

            assertEquals(planned.size, run.measurements.size + run.discarded.size, "a planned mutant was neither measured nor discarded:\n$text")
            assertTrue(run.discarded.size * 4 <= planned.size, "more than a quarter of the mutants did not compile:\n$text")
            for (oracle in SmokeOracle.entries) {
                val escapes = run.measurements.filter { it.verdict(oracle).outcome == SmokeVerdict.Outcome.ESCAPE }
                assertTrue(escapes.isEmpty(), "${oracle.id} escapes: ${escapes.map { it.mutant.id }}\n$text")
            }
            val stale = run.measurements.filter { it.staleUniverse }
            assertTrue(stale.isEmpty(), "the reach read jars that the smoke test then replaced: ${stale.map { it.mutant.id }}\n$text")
            for (category in SmokeCategory.entries.filter { it.required }) {
                assertTrue(run.categoryCount(category) >= 1, "no mutant of ${category.id} was measured:\n$text")
            }
            assertTrue(run.count(SmokeOracle.ALL_ROOTS, SmokeVerdict.Outcome.CORRECT_SKIP) >= 1, "no correct skip with every class a root:\n$text")
            for (category in listOf(SmokeCategory.TEST_ONLY, SmokeCategory.DEAD_CLASS, SmokeCategory.DOCS, SmokeCategory.NESTED_JAR)) {
                assertTrue(run.correctSkips(SmokeOracle.PLUGIN_DEFAULT_ROOTS, category) >= 1, "no correct skip of ${category.id} with the configured roots:\n$text")
            }
            assertDocumentedFigures(run.figures(), text)
        }
    }

    /** Checked once the page exists: it must quote the measured sentence, so the figures cannot drift from the run. */
    private fun assertDocumentedFigures(figures: SmokeRecallFigures, text: String) {
        val root = Path.of(requireNotNull(System.getProperty("testimpact.docsRoot")) { "testimpact.docsRoot is not set" })
        val page = root.resolve("docs/wiki/Smoke-reach.md")
        if (!Files.exists(page)) return
        val documented = SmokeRecallFigures.parse(Files.readString(page))
        assertEquals(
            figures,
            documented,
            "update docs/wiki/Smoke-reach.md (Recall section) to say: ${figures.sentence()}\n$text",
        )
    }

    private fun report(run: SmokeRecallRun): Map<String, Any> = mapOf(
        "figures" to run.figures().sentence(),
        "planned" to run.planned.size,
        "discarded" to run.discarded.map { it.id },
        "minutes" to run.minutes,
        "mutants" to run.measurements.map { m ->
            mapOf(
                "id" to m.mutant.id,
                "categories" to m.mutant.categories.map { it.id },
                "killed" to m.killed,
                "changedEntries" to m.changedEntries,
                "verdicts" to SmokeOracle.entries.associate { oracle ->
                    val v = m.verdict(oracle)
                    oracle.id to mapOf("expectedRun" to v.expectedRun, "answer" to v.answer, "reason" to v.reason, "outcome" to v.outcome.name)
                },
            )
        },
    )

    private companion object {
        const val SEED = 20260101L
        const val MIN_PLANNED = 25
    }
}
