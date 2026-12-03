package gg.aquatic.testimpact.recall

import gg.aquatic.testimpact.cache.CacheStamp
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Timeout

@Tag("corpus")
class IncrementalSelfTest {

    @Test
    @Timeout(value = 40, unit = TimeUnit.MINUTES)
    fun anIncrementalSelectionThatReplaysAStaleRunIsCaught() {
        CorpusFixture.open().use { corpus ->
            val stale = StaleIncrementalSelection(corpus.runs)
            val modes = listOf(GitDiffMode, IncrementalMode(IncrementalScenario.FRESH))
            val run = RecallHarness(corpus.root, stale, CorpusFixture.SEED, maxMutants = STALE_MUTANTS, modes = modes).run()
            val header = ReportHeader(
                seed = CorpusFixture.SEED,
                perKind = null,
                treeSha = corpus.treeSha,
                pluginVersion = CacheStamp.current.pluginVersion,
                rerunCommand = "./gradlew :plugin:recallTest",
                partial = run.partial,
            )
            val report = RecallReport(header, run.score, run.perMode)
            CorpusFixture.writeReport("recall-stale-incremental", report.text(), report.json())

            val mode = checkNotNull(run.perMode["incremental-fresh"]) { "the incremental mode did not run:\n${report.text()}" }
            assertTrue(mode.faults.isEmpty(), "the replayed run is a valid snapshot state, so only escapes may be reported:\n${report.text()}")
            val escaped = mode.score.escaped
            assertTrue(escaped.isNotEmpty(), "the stale incremental selection escaped nothing:\n${report.text()}")
            assertTrue(escaped.all { it.missed.isNotEmpty() }, "every escape must name the missed classes:\n${report.text()}")
            assertTrue(run.perMode.getValue(GitDiffMode.id).score.escaped.isEmpty(), "the git-diff selection must stay sound:\n${report.text()}")
            val gate = RecallGate.failures(run)
            assertTrue(gate.any { it.startsWith("incremental-fresh: escaped ") }, "the gate must fail on the stale selection:\n$gate")
        }
    }

    private companion object {
        const val STALE_MUTANTS = 10
    }
}
