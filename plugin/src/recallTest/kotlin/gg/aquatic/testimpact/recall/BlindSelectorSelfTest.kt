package gg.aquatic.testimpact.recall

import gg.aquatic.testimpact.cache.CacheStamp
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Timeout

@Tag("corpus")
class BlindSelectorSelfTest {

    @Test
    @Timeout(value = 40, unit = TimeUnit.MINUTES)
    fun aSelectorBlindToOtherModulesScoresBelowFullRecall() {
        CorpusFixture.open().use { corpus ->
            val blind = BlindSelection(corpus.runs, corpus.root)
            val run = RecallHarness(corpus.root, blind, CorpusFixture.SEED, maxMutants = BLIND_MUTANTS).run()
            val header = ReportHeader(
                seed = CorpusFixture.SEED,
                perKind = null,
                treeSha = corpus.treeSha,
                pluginVersion = CacheStamp.current.pluginVersion,
                rerunCommand = "./gradlew :plugin:recallTest",
                partial = run.partial,
            )
            val report = RecallReport(header, run.score)
            CorpusFixture.writeReport("recall-blind", report.text(), report.json())

            val recall = run.score.total.recall
            assertTrue(recall != null && recall < 1.0, "a blind selector must be caught, got recall $recall:\n${report.text()}")
            assertTrue(run.score.escaped.isNotEmpty(), "the blind selector escaped nothing:\n${report.text()}")
            assertTrue(run.score.escaped.all { it.missed.isNotEmpty() }, "every escape must name the missed classes")
        }
    }

    @Test
    fun theSameSeedGivesTheSameMutantList() {
        CorpusFixture.open().use { corpus ->
            val first = RecallHarness(corpus.root, corpus.runs, CorpusFixture.SEED).plan().map { it.id }
            val second = RecallHarness(corpus.root, corpus.runs, CorpusFixture.SEED).plan().map { it.id }
            val other = RecallHarness(corpus.root, corpus.runs, CorpusFixture.SEED + 1).plan().map { it.id }
            assertTrue(first.isNotEmpty())
            assertEquals(first, second)
            assertEquals(first.toSet(), other.toSet())
            assertTrue(first != other, "another seed should order the mutants differently")
        }
    }

    private companion object {
        const val BLIND_MUTANTS = 20
    }
}
