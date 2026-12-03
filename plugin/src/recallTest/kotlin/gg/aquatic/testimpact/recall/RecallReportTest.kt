package gg.aquatic.testimpact.recall

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RecallReportTest {
    private val header = ReportHeader(
        seed = 42,
        perKind = 3,
        treeSha = "abc123",
        pluginVersion = "1.0.0",
        rerunCommand = "./gradlew :plugin:recall -Precall.project=/secret/PrivateProject -Precall.seed=42",
    )

    private val score = RecallScore.of(
        listOf(
            MutantObservation(
                Mutant(MutantKind.RETURN_DEFAULT, "vault/src/main/kotlin/SecretLedger.kt", 12, "ledger-scenario"),
                compiled = true,
                failing = setOf("vault.SecretLedgerTest", "vault.OtherTest"),
                executed = setOf("vault.SecretLedgerTest"),
                candidates = 8,
                detail = "task :vault:test outcome SELECTIVE",
            ),
            MutantObservation(
                Mutant(MutantKind.REMOVE_CALL, "vault/src/main/kotlin/SecretLedger.kt", 20),
                compiled = true,
                failing = setOf("vault.SecretLedgerTest"),
                executed = setOf("vault.SecretLedgerTest"),
                candidates = 8,
            ),
        ),
        emptySet(),
    )

    private val report = RecallReport(header, score)

    @Test
    fun `aggregate only output names no class path scenario or command`() {
        val forbidden = listOf("SecretLedger", "vault", "ledger-scenario", "PrivateProject", "/secret", "OtherTest", "src/main")
        for (output in listOf(report.text(aggregateOnly = true), report.json(aggregateOnly = true))) {
            forbidden.forEach { assertFalse(it in output, "$it leaked into: $output") }
            assertTrue("seed" in output.lowercase())
        }
        assertTrue("recall 50.0%" in report.text(aggregateOnly = true))
        assertTrue("return_default: mutants 1" in report.text(aggregateOnly = true))
    }

    @Test
    fun `the rules behind full fallbacks are counted in both forms`() {
        fun fallback(line: Int, vararg rules: String) = MutantObservation(
            Mutant(MutantKind.REMOVE_CALL, "vault/src/main/kotlin/SecretLedger.kt", line),
            compiled = true,
            failing = setOf("vault.SecretLedgerTest"),
            executed = setOf("vault.SecretLedgerTest"),
            candidates = 1,
            fullFallback = true,
            fallbackRules = rules.toList(),
        )
        val rules = RecallReport(header, RecallScore.of(listOf(fallback(1, "wide-change"), fallback(2, "wide-change", "x")), emptySet()))
        assertTrue("full-fallback rules: wide-change 2, x 1" in rules.text(aggregateOnly = true))
        assertTrue("\"fallbackRules\":{\"wide-change\":2,\"x\":1}" in rules.json(aggregateOnly = true))
        assertFalse("full-fallback rules" in report.text())
    }

    @Test
    fun `the full-run share and the wide-change counterfactual are reported without names`() {
        fun mutant(line: Int, full: Boolean, vararg cases: WideChangeCase) = MutantObservation(
            Mutant(MutantKind.REMOVE_CALL, "vault/src/main/kotlin/SecretLedger.kt", line, "ledger-scenario"),
            compiled = true,
            failing = setOf("vault.SecretLedgerTest"),
            executed = setOf("vault.SecretLedgerTest"),
            candidates = 4,
            fullFallback = full,
            fallbackRules = if (full) listOf("wide-change") else emptyList(),
            wideChange = cases.toList(),
        )
        val wide = RecallReport(
            header,
            RecallScore.of(
                listOf(
                    mutant(1, true, WideChangeCase(0.5, true)),
                    mutant(2, true, WideChangeCase(0.75, false)),
                    mutant(3, false),
                    mutant(4, false),
                ),
                emptySet(),
            ),
        )
        val text = wide.text(aggregateOnly = true)
        val json = wide.json(aggregateOnly = true)
        assertTrue("full-run share 50.0%" in text, text)
        assertTrue("full-run share per rule: wide-change 50.0%" in text, text)
        assertTrue("wide-change counterfactual: tasks 2, median selected share 62.5%, counterfactual recall 50.0%" in text, text)
        assertTrue("\"fullShare\":0.5000" in json, json)
        assertTrue("\"fallbackRuleShares\":{\"wide-change\":0.5000}" in json, json)
        assertTrue("\"wideChange\":{\"tasks\":2,\"medianSelectedShare\":0.6250,\"counterfactualRecall\":0.5000}" in json, json)
        listOf("SecretLedger", "vault", "ledger-scenario").forEach { assertFalse(it in text + json) }
    }

    @Test
    fun `a run without wide-change cases reports none`() {
        assertFalse("wide-change counterfactual" in report.text(aggregateOnly = true))
        assertTrue("\"wideChange\":{\"tasks\":0,\"medianSelectedShare\":null,\"counterfactualRecall\":null}" in report.json(aggregateOnly = true))
    }

    @Test
    fun `full text lists each escape with its reason`() {
        val text = report.text()
        assertTrue("escaped (1):" in text)
        assertTrue(
            "RETURN_DEFAULT vault/src/main/kotlin/SecretLedger.kt:12 scenario ledger-scenario missed vault.OtherTest, " +
                "task :vault:test outcome SELECTIVE" in text,
            text,
        )
        assertTrue("rerun: ./gradlew" in text)
        assertTrue("(partial" !in text)
    }

    @Test
    fun `json carries the header and the metrics`() {
        val json = report.json()
        assertTrue("\"seed\":42,\"perKind\":3,\"treeSha\":\"abc123\",\"pluginVersion\":\"1.0.0\",\"partial\":false" in json, json)
        assertTrue("\"total\":{\"mutants\":2,\"stillborn\":0,\"survived\":0,\"unattributed\":0,\"killed\":2,\"caught\":1,\"escaped\":1" in json, json)
        assertTrue("\"recall\":0.5000,\"precision\":1.0000,\"saving\":0.8750" in json, json)
        assertTrue("\"missed\":[\"vault.OtherTest\"]" in json, json)
    }

    private fun modeRun(id: String, faults: List<String> = emptyList()) = ModeRun(id, score, faults, planned = 2, measured = 2)

    @Test
    fun `each mode gets its counts and recall in text and json`() {
        val modes = listOf(modeRun("git-diff"), modeRun("incremental-stale", listOf("m1: harness fault, ledger drift"))).associateBy { it.id }
        val withModes = RecallReport(header, score, modes)
        val text = withModes.text()
        val json = withModes.json()
        assertTrue("modes:" in text, text)
        assertTrue(
            "git-diff: planned 2, measured 2, killed 2, caught 1, escaped 1, flaky 0, faults 0, recall 50.0%" in text,
            text,
        )
        assertTrue("incremental-stale: planned 2, measured 2, killed 2, caught 1, escaped 1, flaky 0, faults 1, recall 50.0%" in text, text)
        assertTrue("incremental-stale fault: m1: harness fault, ledger drift" in text, text)
        assertTrue("\"modes\":{\"git-diff\":{\"planned\":2,\"measured\":2,\"faults\":0,\"metrics\":{\"mutants\":2" in json, json)
        assertTrue("\"incremental-stale\":{\"planned\":2,\"measured\":2,\"faults\":1" in json, json)
        assertTrue("\"faultMessages\":[\"m1: harness fault, ledger drift\"]" in json, json)
    }

    @Test
    fun `the aggregate form of a mode names no fault, class or path`() {
        val withModes = RecallReport(header, score, mapOf("incremental-fresh" to modeRun("incremental-fresh", listOf("SecretLedger fault"))))
        for (output in listOf(withModes.text(aggregateOnly = true), withModes.json(aggregateOnly = true))) {
            assertTrue("incremental-fresh" in output, output)
            listOf("SecretLedger", "vault", "OtherTest", "ledger-scenario").forEach { assertFalse(it in output, "$it leaked into: $output") }
        }
        assertTrue("faults 1" in withModes.text(aggregateOnly = true))
    }

    @Test
    fun `a report without modes has an empty modes object`() {
        assertTrue("\"modes\":{}" in report.json(), report.json())
        assertFalse("modes:" in report.text())
    }

    @Test
    fun `a partial run is marked and an empty run prints n a`() {
        val partial = RecallReport(header.copy(partial = true, perKind = null), RecallScore.of(emptyList(), emptySet()))
        assertTrue("(partial: budget reached)" in partial.text())
        assertTrue("per kind all" in partial.text())
        assertTrue("recall n/a" in partial.text())
        assertTrue("\"recall\":null" in partial.json())
        assertEquals(true, "\"partial\":true" in partial.json())
    }
}
