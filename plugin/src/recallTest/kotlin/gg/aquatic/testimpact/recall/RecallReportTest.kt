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
