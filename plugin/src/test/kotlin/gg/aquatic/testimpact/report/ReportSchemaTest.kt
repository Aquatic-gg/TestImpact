package gg.aquatic.testimpact.report

import gg.aquatic.testimpact.change.ChangeDetection
import gg.aquatic.testimpact.change.UnknownReason
import gg.aquatic.testimpact.durations.DurationEntry
import gg.aquatic.testimpact.durations.DurationRead
import gg.aquatic.testimpact.durations.DurationResult
import gg.aquatic.testimpact.escalation.state.RedState
import gg.aquatic.testimpact.escalation.state.RunPhase
import gg.aquatic.testimpact.escalation.state.RunResult
import gg.aquatic.testimpact.fallback.FallbackRules
import gg.aquatic.testimpact.fallback.FullRunRule
import gg.aquatic.testimpact.gradle.CachedEntry
import gg.aquatic.testimpact.gradle.internal.ClassMiss
import gg.aquatic.testimpact.gradle.internal.IncrementalOutcome
import gg.aquatic.testimpact.gradle.internal.MissReason
import gg.aquatic.testimpact.gradle.internal.ResultCacheOutcome
import gg.aquatic.testimpact.gradle.internal.Tainting
import gg.aquatic.testimpact.graph.UnreadableClass
import gg.aquatic.testimpact.incremental.BaselineRef
import gg.aquatic.testimpact.results.KeyRefusal
import gg.aquatic.testimpact.results.Taint
import gg.aquatic.testimpact.seed.NondeterministicCall
import gg.aquatic.testimpact.seed.SeedRules
import gg.aquatic.testimpact.seed.internal.NondeterministicApis
import gg.aquatic.testimpact.select.Selection
import gg.aquatic.testimpact.select.SelectionUnknownReason
import groovy.json.JsonSlurper
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReportSchemaTest {

    private data class Observed(val types: MutableMap<String, String> = sortedMapOf(), val nullable: MutableSet<String> = sortedSetOf())

    private fun populated(): ImpactReport {
        val selections = listOf(
            ReportFixtures.known(
                ":c:test",
                listOf(ReportFixtures.reachedTest(), ReportFixtures.globalTest()),
                unreadable = listOf(UnreadableClass("c.Broken", "c/build/classes/c/Broken.class", "truncated")),
            ),
            Selection.Unknown(":f:test", SelectionUnknownReason.UNKNOWN_ENGINE, "f.FakeEngine"),
            Selection.Unknown(":g:test", SelectionUnknownReason.UNKNOWN_ENGINE, "g.FakeEngine"),
        )
        val red = RedState(true, setOf("c.ServiceTest"), false, RunPhase.QUICK, RunResult.RED, quickNotRun = 1)
        val incremental = mapOf(
            ":c:test" to IncrementalOutcome(
                IncrementalOutcome.State.USED, snapshotId = "0123456789ab", writtenAt = "2026-01-01T00:00:00Z",
                delta = listOf("a/src/main/java/a/Core.java"), gitDiffSelected = 3,
                baseline = BaselineRef("0".repeat(40), "2026-01-01T00:00:00Z"),
            ),
            ":f:test" to IncrementalOutcome(
                IncrementalOutcome.State.IGNORED, reason = "filter", snapshotId = "0123456789ab",
                writtenAt = "2026-01-01T00:00:00Z",
            ),
            ":g:test" to IncrementalOutcome(IncrementalOutcome.State.NONE),
        )
        return ReportFixtures.report(
            selections,
            detectionMs = 3,
            selectionMs = mapOf(":c:test" to 4L),
            memory = mapOf(":c:test" to red, ":f:test" to RedState.CORRUPT),
            incremental = incremental,
            resultCache = mapOf(
                ":c:test" to ResultCacheOutcome(
                    1, null, mapOf(KeyRefusal.NONDETERMINISTIC to 2), blocked = 1, misses = 3,
                    missed = listOf(
                        ClassMiss("c.BlockedTest", MissReason.RED),
                        ClassMiss("c.FewTest", MissReason.FEW_RUNS, 2),
                        ClassMiss("c.NewTest", MissReason.NO_ENTRY),
                    ),
                    tainting = listOf(
                        Tainting(
                            Taint(
                                "c.Clocked", KeyRefusal.NONDETERMINISTIC,
                                listOf(NondeterministicCall(NondeterministicApis.CLOCK, "java.lang.System.currentTimeMillis")),
                            ),
                            2,
                        ),
                    ),
                ),
                ":f:test" to ResultCacheOutcome(0, "mode is not auto"),
            ),
            cached = mapOf(":c:test" to listOf(CachedEntry("c.ServiceTest", "run-1", Instant.parse("2026-01-01T00:00:00Z"), 3))),
            durations = mapOf(
                ":c:test" to DurationRead.Known(
                    2,
                    mapOf(
                        "c.ServiceTest" to DurationEntry(
                            "c.ServiceTest", 4000, DurationResult.GREEN, 2, forks = 1, runs = 2, minMs = 1500, maxMs = 4000,
                            forkedRedRun = 1, singleGreenRun = 2,
                        ),
                    ),
                ),
                ":f:test" to DurationRead.Damaged,
            ),
            ordering = true,
            durationRules = SeedRules.of(emptyList(), listOf("c.*Test")),
            forkSetting = ForkSetting(true, mapOf(":c:test" to 1), 4),
        )
    }

    private fun forced(): ImpactReport = ReportFixtures.report(
        listOf(Selection.Unknown(":c:test", SelectionUnknownReason.ANALYSIS_ERROR, "x")),
        changeRule = FallbackRules.Verdict(FullRunRule.RESOURCE_CHANGE, "resource change: x.properties", true),
    )

    private fun unknown(): ImpactReport = ReportFixtures.report(
        listOf(Selection.Unknown(":test", SelectionUnknownReason.ANALYSIS_ERROR, "no repository")),
        ChangeDetection.Unknown(UnknownReason.NOT_A_REPOSITORY, "no repository"),
        detectionMs = 1,
        project = ":",
    )

    private fun observe(value: Any?, path: String, into: Observed) {
        when (value) {
            null -> into.nullable.add(path)
            is Map<*, *> -> {
                if (path.isNotEmpty() && !path.endsWith("[]")) into.types[path] = "object"
                for ((key, child) in value) observe(child, if (path.isEmpty()) "$key" else "$path.$key", into)
            }

            is List<*> -> {
                into.types[path] = "array"
                for (child in value) observe(child, "$path[]", into)
            }

            is String -> into.types[path] = "string"
            is Number -> into.types[path] = "number"
            is Boolean -> into.types[path] = "boolean"
            else -> error("unexpected JSON value ${value.javaClass} at $path")
        }
    }

    private fun documented(): Map<String, Pair<String, Boolean>> {
        val readme = Files.readAllLines(page())
        val start = readme.indexOfFirst { it.trim() == "```text json-schema-v1" }
        assertTrue(start >= 0, "the Report and JSON schema page has no json-schema-v1 block")
        val fields = LinkedHashMap<String, Pair<String, Boolean>>()
        for (line in readme.drop(start + 1).takeWhile { it.trim() != "```" }) {
            val parts = line.split(" | ")
            assertTrue(parts.size == 3, "malformed schema line: $line")
            val type = parts[1].trim()
            assertTrue(fields.put(parts[0].trim(), type.removeSuffix("?") to type.endsWith("?")) == null, "duplicate: $line")
        }
        return fields
    }

    private fun page(): Path =
        Path.of(requireNotNull(System.getProperty("testimpact.docsRoot")) { "testimpact.docsRoot is not set" }).resolve("docs/wiki/Report-and-JSON-schema.md")

    @Test
    fun `the wiki field table equals the fields of the json`() {
        val observed = Observed()
        for (report in listOf(populated(), forced(), unknown())) {
            observe(JsonSlurper().parseText(ReportJson.render(report)), "", observed)
        }
        val documented = documented()

        assertEquals(documented.keys.toSet(), observed.types.keys + observed.nullable)
        for ((path, type) in observed.types) {
            assertEquals(type, documented.getValue(path).first, "type of $path")
        }
        for ((path, entry) in documented) {
            assertEquals(path in observed.nullable, entry.second, "nullable marker of $path")
        }
    }

    @Test
    fun `the missed classes carry their reason and runs only for few-runs`() {
        val json = JsonSlurper().parseText(ReportJson.render(populated())) as Map<*, *>
        val task = (json["tasks"] as List<*>).map { it as Map<*, *> }.first { it["resultCache"] != null }
        val missed = ((task["resultCache"] as Map<*, *>)["missed"] as List<*>).map { it as Map<*, *> }

        assertEquals(listOf("red", "few-runs", "no-entry"), missed.map { it["reason"] })
        assertEquals(listOf(false, true, false), missed.map { it.containsKey("runs") })
        assertEquals(2, (missed[1]["runs"] as Number).toInt())
    }

    @Test
    fun `the schema version is one in the code and in the json`() {
        val json = JsonSlurper().parseText(ReportJson.render(populated())) as Map<*, *>

        assertEquals(1, REPORT_SCHEMA_VERSION)
        assertEquals(1, json["schemaVersion"])
        assertEquals("schemaVersion", json.keys.first())
    }
}
