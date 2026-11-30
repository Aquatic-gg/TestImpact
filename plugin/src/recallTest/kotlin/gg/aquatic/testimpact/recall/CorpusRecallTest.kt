package gg.aquatic.testimpact.recall

import gg.aquatic.testimpact.cache.CacheStamp
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Timeout

@Tag("corpus")
class CorpusRecallTest {

    @Test
    @Timeout(value = 60, unit = TimeUnit.MINUTES)
    fun everyKilledCorpusMutantIsCaught() {
        CorpusFixture.open().use { corpus ->
            val run = RecallHarness(corpus.root, corpus.runs, CorpusFixture.SEED).run()
            val header = ReportHeader(
                seed = CorpusFixture.SEED,
                perKind = null,
                treeSha = corpus.treeSha,
                pluginVersion = CacheStamp.current.pluginVersion,
                rerunCommand = "./gradlew :plugin:recall -Precall.seed=${CorpusFixture.SEED}",
                partial = run.partial,
            )
            val report = RecallReport(header, run.score)
            val text = report.text() + run.mismatches.joinToString("") { "mismatch: $it\n" }
            CorpusFixture.writeReport("recall-corpus", text, report.json())

            val total = run.score.total
            assertTrue(run.mismatches.isEmpty(), "selection file and executed classes disagree, or a harness fault was recorded:\n$text")
            assertTrue(!run.partial && run.measured == run.planned, "the corpus run stopped early:\n$text")
            assertTrue(total.mutants in 35..60, "the corpus should offer 35 to 60 mutants, got ${total.mutants}:\n$text")
            assertEquals(0, total.escaped, "escaped mutants:\n$text")
            assertEquals(0, total.flaky, "flaky mutants:\n$text")
            assertEquals(1.0, total.recall, "recall below 100 %:\n$text")
            assertTrue(total.killed >= 25, "too few killed mutants to say anything about recall (${total.killed}):\n$text")
            assertTrue(total.fullFallback * 2 <= total.killed, "more than half of the killed mutants fell back to a full run:\n$text")
            val unreadableFallbacks = run.score.results.filter { "no-index" in it.observation.fallbackRules }
            assertTrue(
                unreadableFallbacks.isEmpty(),
                "a class file the reader refuses made ${unreadableFallbacks.size} mutants run in full (no-index):\n$text",
            )
            val saving = total.saving ?: 0.0
            assertTrue(saving >= MIN_SAVING, "the selection saves only ${"%.1f".format(saving * 100)} % of the test classes:\n$text")
            for ((kind, metrics) in run.score.perKind) {
                if (kind == MutantKind.CHANGE_RESOURCE) continue
                assertTrue(metrics.killed > metrics.fullFallback, "no killed mutant of $kind was decided by the selection itself:\n$text")
                val narrowed = run.score.results.any {
                    it.observation.mutant.kind == kind && it.isKilled && it.observation.executed.size < it.observation.candidates
                }
                assertTrue(narrowed, "every killed mutant of $kind ran all of its candidates, so recall says nothing:\n$text")
            }
        }
    }

    private companion object {
        const val MIN_SAVING = 0.5
    }
}
