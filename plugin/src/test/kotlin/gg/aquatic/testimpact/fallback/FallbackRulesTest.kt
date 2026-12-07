package gg.aquatic.testimpact.fallback

import gg.aquatic.testimpact.change.ChangeDetection
import gg.aquatic.testimpact.change.ChangeStatus
import gg.aquatic.testimpact.change.ChangedFile
import gg.aquatic.testimpact.change.FileKind
import gg.aquatic.testimpact.change.FileSnapshot
import gg.aquatic.testimpact.change.UnknownReason
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FallbackRulesTest {

    private fun file(path: String, kind: FileKind, classes: List<String> = emptyList(), resolved: Boolean = true): ChangedFile {
        val side = FileSnapshot(path, kind, classes, classesResolved = resolved)
        return ChangedFile(ChangeStatus.MODIFIED, side, side)
    }

    private fun known(vararg files: ChangedFile) = ChangeDetection.Known("main", "a", "b", files.toList())

    private fun ruleOf(vararg files: ChangedFile): FullRunRule? = FallbackRules.forChanges(known(*files))?.rule

    @Test
    fun `dependency files at any depth force dependency-change`() {
        assertEquals(FullRunRule.DEPENDENCY_CHANGE, ruleOf(file("gradle/libs.versions.toml", FileKind.BUILD_LOGIC)))
        assertEquals(FullRunRule.DEPENDENCY_CHANGE, ruleOf(file("sub/gradle.lockfile", FileKind.BUILD_LOGIC)))
        assertEquals(FullRunRule.DEPENDENCY_CHANGE, ruleOf(file("gradle/verification-metadata.xml", FileKind.BUILD_LOGIC)))
        assertEquals(FullRunRule.DEPENDENCY_CHANGE, ruleOf(file("gradle/dependency-locks/x.lockfile", FileKind.BUILD_LOGIC)))
    }

    @Test
    fun `a catalog and a lockfile changed together force dependency-change`() {
        val verdict = FallbackRules.forChanges(
            known(file("gradle/libs.versions.toml", FileKind.BUILD_LOGIC), file("gradle.lockfile", FileKind.BUILD_LOGIC)),
        )
        assertEquals(FullRunRule.DEPENDENCY_CHANGE, verdict?.rule)
        assertEquals("gradle.lockfile and 1 more", verdict?.detail)
    }

    @Test
    fun `a rename away from a lockfile counts through its old side`() {
        val renamed = ChangedFile(
            ChangeStatus.RENAMED,
            FileSnapshot("gradle.lockfile", FileKind.BUILD_LOGIC),
            FileSnapshot("docs/old.txt", FileKind.OTHER),
        )
        assertEquals(FullRunRule.DEPENDENCY_CHANGE, ruleOf(renamed))
    }

    @Test
    fun `toolchain files win over build logic`() {
        assertEquals(FullRunRule.TOOLCHAIN_CHANGE, ruleOf(file("gradle/wrapper/gradle-wrapper.properties", FileKind.BUILD_LOGIC)))
        assertEquals(FullRunRule.TOOLCHAIN_CHANGE, ruleOf(file("gradle/gradle-daemon-jvm.properties", FileKind.BUILD_LOGIC)))
        assertEquals(FullRunRule.TOOLCHAIN_CHANGE, ruleOf(file(".sdkmanrc", FileKind.OTHER)))
        assertEquals(FullRunRule.TOOLCHAIN_CHANGE, ruleOf(file(".java-version", FileKind.OTHER)))
        assertEquals(FullRunRule.TOOLCHAIN_CHANGE, ruleOf(file(".tool-versions", FileKind.OTHER)))
        assertEquals(FullRunRule.TOOLCHAIN_CHANGE, ruleOf(file("mise.toml", FileKind.OTHER)))
        assertEquals(FullRunRule.TOOLCHAIN_CHANGE, ruleOf(file("gradle/wrapper/gradle-wrapper.jar", FileKind.OTHER)))
        assertEquals(FullRunRule.TOOLCHAIN_CHANGE, ruleOf(file("gradlew", FileKind.BUILD_LOGIC)))
        assertEquals(FullRunRule.TOOLCHAIN_CHANGE, ruleOf(file("gradlew.bat", FileKind.BUILD_LOGIC)))
        assertEquals(
            FullRunRule.TOOLCHAIN_CHANGE,
            ruleOf(file("build.gradle.kts", FileKind.BUILD_LOGIC), file(".mise.toml", FileKind.OTHER)),
        )
    }

    @Test
    fun `other build logic forces build-logic`() {
        assertEquals(FullRunRule.BUILD_LOGIC, ruleOf(file("build.gradle.kts", FileKind.BUILD_LOGIC)))
        assertEquals(FullRunRule.BUILD_LOGIC, ruleOf(file("buildSrc/src/main/kotlin/X.kt", FileKind.BUILD_LOGIC)))
        assertEquals(FullRunRule.BUILD_LOGIC, ruleOf(file("gradle.properties", FileKind.BUILD_LOGIC)))
    }

    @Test
    fun `files the plugin cannot map force unknown-file-type`() {
        assertEquals(FullRunRule.UNKNOWN_FILE_TYPE, ruleOf(file("src/main/proto/a.proto", FileKind.OTHER)))
        assertEquals(FullRunRule.UNKNOWN_FILE_TYPE, ruleOf(file("src/test/data/x.json", FileKind.OTHER)))
        assertEquals(FullRunRule.UNKNOWN_FILE_TYPE, ruleOf(file("module/src/main/groovy/X.groovy", FileKind.OTHER)))
        assertEquals(FullRunRule.UNKNOWN_FILE_TYPE, ruleOf(file("scripts/Tool.java", FileKind.OTHER)))
    }

    @Test
    fun `files outside any source tree are ignored`() {
        assertNull(ruleOf(file("README.md", FileKind.OTHER), file("docs/a.md", FileKind.OTHER), file(".github/ci.yml", FileKind.OTHER)))
        assertNull(ruleOf(file("src/README.md", FileKind.OTHER)))
    }

    @Test
    fun `every rule that fires is reported, not only the strongest`() {
        val fired = FallbackRules.firedBy(
            known(file("build.gradle.kts", FileKind.BUILD_LOGIC), file("src/test/data/x.json", FileKind.OTHER)),
        )

        assertEquals(setOf(FullRunRule.BUILD_LOGIC, FullRunRule.UNKNOWN_FILE_TYPE), fired)
    }

    @Test
    fun `a data file outside any source tree fires unknown-file-type for the result cache only`() {
        assertNull(ruleOf(file("testdata/x.json", FileKind.OTHER)))
        assertEquals(setOf(FullRunRule.UNKNOWN_FILE_TYPE), FallbackRules.firedBy(known(file("testdata/x.json", FileKind.OTHER))))
        assertEquals(setOf(FullRunRule.UNKNOWN_FILE_TYPE), FallbackRules.firedBy(known(file("Makefile", FileKind.OTHER))))
    }

    @Test
    fun `documentation and repository metadata fire nothing`() {
        val files = arrayOf(
            file("README.md", FileKind.OTHER), file("docs/a.png", FileKind.OTHER), file(".github/ci.yml", FileKind.OTHER),
            file("LICENSE", FileKind.OTHER), file(".gitignore", FileKind.OTHER),
            file("src/main/kotlin/p/A.kt", FileKind.SOURCE, listOf("p.A")),
        )

        assertEquals(emptySet(), FallbackRules.firedBy(known(*files)))
    }

    @Test
    fun `an unknown detection fires its failure rule`() {
        val unknown = ChangeDetection.Unknown(UnknownReason.NO_MERGE_BASE, "x")

        assertEquals(setOf(FullRunRule.NO_BASE), FallbackRules.firedBy(unknown))
    }

    @Test
    fun `a mapped source file forces nothing`() {
        assertNull(ruleOf(file("src/main/kotlin/p/A.kt", FileKind.SOURCE, listOf("p.A"))))
    }

    @Test
    fun `a resource without a path below its root forces resource-change`() {
        assertEquals(FullRunRule.RESOURCE_CHANGE, ruleOf(file("src/main/resources/x.txt", FileKind.RESOURCE)))
    }

    @Test
    fun `a resource below its root is left to the selection`() {
        val side = FileSnapshot("src/main/resources/p/x.txt", FileKind.RESOURCE, resourcePath = "p/x.txt")
        assertNull(ruleOf(ChangedFile(ChangeStatus.MODIFIED, side, side)))
        assertNull(ruleOf(ChangedFile(ChangeStatus.ADDED, null, side)))
    }

    @Test
    fun `a resource moved across kinds forces resource-change`() {
        val resource = FileSnapshot("src/main/resources/p/x.txt", FileKind.RESOURCE, resourcePath = "p/x.txt")
        val other = FileSnapshot("docs/x.txt", FileKind.OTHER)
        assertEquals(FullRunRule.RESOURCE_CHANGE, ruleOf(ChangedFile(ChangeStatus.RENAMED, other, resource)))
    }

    @Test
    fun `an unresolved base side with a resolved after side forces no-index`() {
        val path = "src/main/kotlin/p/A.kt"
        val base = FileSnapshot(path, FileKind.SOURCE, classesResolved = false)
        val head = FileSnapshot(path, FileKind.SOURCE, listOf("p.A"))
        assertEquals(FullRunRule.NO_INDEX, ruleOf(ChangedFile(ChangeStatus.MODIFIED, base, head)))
    }

    @Test
    fun `a source file without resolved or any classes forces no-index`() {
        assertEquals(FullRunRule.NO_INDEX, ruleOf(file("src/main/kotlin/p/A.kt", FileKind.SOURCE, listOf("p.A"), resolved = false)))
        assertEquals(FullRunRule.NO_INDEX, ruleOf(file("src/main/java/p/package-info.java", FileKind.SOURCE)))
    }

    @Test
    fun `the strongest rule wins whatever the path order`() {
        val files = listOf(
            file("a/Z.kt", FileKind.SOURCE, resolved = false),
            file("b/x.txt", FileKind.RESOURCE),
            file("c/build.gradle.kts", FileKind.BUILD_LOGIC),
            file("d/libs.versions.toml", FileKind.BUILD_LOGIC),
        )
        assertEquals(FullRunRule.DEPENDENCY_CHANGE, FallbackRules.forChanges(known(*files.toTypedArray()))?.rule)
        assertEquals(FullRunRule.DEPENDENCY_CHANGE, FallbackRules.forChanges(known(*files.reversed().toTypedArray()))?.rule)
    }

    @Test
    fun `the detail names the first path and the number of others`() {
        val one = FallbackRules.forChanges(known(file("b.gradle.kts", FileKind.BUILD_LOGIC)))
        assertEquals("b.gradle.kts", one?.detail)
        val verdict = FallbackRules.forChanges(
            known(
                file("z/build.gradle.kts", FileKind.BUILD_LOGIC),
                file("a/build.gradle.kts", FileKind.BUILD_LOGIC),
                file("m/build.gradle.kts", FileKind.BUILD_LOGIC),
            ),
        )
        assertNotNull(verdict)
        assertEquals("a/build.gradle.kts and 2 more", verdict.detail)
        assertTrue(verdict.changeWide)
    }

    @Test
    fun `every detection failure maps to no-base or analysis-error`() {
        val expected = mapOf(
            UnknownReason.NOT_A_REPOSITORY to FullRunRule.NO_BASE,
            UnknownReason.GIT_UNAVAILABLE to FullRunRule.NO_BASE,
            UnknownReason.GIT_FAILED to FullRunRule.ANALYSIS_ERROR,
            UnknownReason.NO_HEAD_COMMIT to FullRunRule.NO_BASE,
            UnknownReason.DETACHED_HEAD to FullRunRule.NO_BASE,
            UnknownReason.SHALLOW_CLONE to FullRunRule.NO_BASE,
            UnknownReason.BASE_REF_NOT_FOUND to FullRunRule.NO_BASE,
            UnknownReason.NO_MERGE_BASE to FullRunRule.NO_BASE,
            UnknownReason.ANALYSIS_ERROR to FullRunRule.ANALYSIS_ERROR,
        )
        assertEquals(UnknownReason.entries.toSet(), expected.keys)
        for (reason in UnknownReason.entries) {
            val verdict = FallbackRules.forChanges(ChangeDetection.Unknown(reason, "why"))
            assertEquals(expected.getValue(reason), verdict?.rule, reason.name)
            assertEquals("$reason: why", verdict?.detail)
        }
    }

    @Test
    fun `no history forces first-run`() {
        val verdict = FallbackRules.forHistory(FallbackFacts(null, "17"))
        assertEquals(FullRunRule.FIRST_RUN, verdict?.rule)
        assertFalse(verdict!!.changeWide)
    }

    @Test
    fun `the refusal of a baseline is named in the first-run detail`() {
        val verdict = FallbackRules.forHistory(FallbackFacts(null, "17", "baseline abc refused: baseline-age"))
        assertEquals(FullRunRule.FIRST_RUN, verdict?.rule)
        assertEquals("no earlier full run of this task is recorded; baseline abc refused: baseline-age", verdict?.detail)
    }

    @Test
    fun `a history taken from a baseline skips first-run and keeps the toolchain rule`() {
        assertNull(FallbackRules.forHistory(FallbackFacts(RunRecord("17"), "17")))
        assertNull(FallbackRules.forHistory(FallbackFacts(RunRecord(null), "17")))
        assertEquals(FullRunRule.TOOLCHAIN_CHANGE, FallbackRules.forHistory(FallbackFacts(RunRecord("17"), "21"))?.rule)
    }

    @Test
    fun `a record without a launcher passes`() {
        assertNull(FallbackRules.forHistory(FallbackFacts(RunRecord(null), "17")))
    }

    @Test
    fun `the same launcher passes and another forces toolchain-change`() {
        assertNull(FallbackRules.forHistory(FallbackFacts(RunRecord("17"), "17")))
        val verdict = FallbackRules.forHistory(FallbackFacts(RunRecord("17"), "21"))
        assertEquals(FullRunRule.TOOLCHAIN_CHANGE, verdict?.rule)
        assertTrue(verdict!!.detail.contains("17") && verdict.detail.contains("21"))
    }

    @Test
    fun `an unknown current launcher passes`() {
        assertNull(FallbackRules.forHistory(FallbackFacts(RunRecord("17"), null)))
        assertNull(FallbackRules.forHistory(FallbackFacts(RunRecord("17"), "")))
    }

    private val narrowing = TaskReach(true)

    private fun verdictOf(reach: TaskReach, vararg files: ChangedFile) = FallbackRules.forChanges(known(*files), reach)

    @Test
    fun `a module build script keeps the project wide full run while data files are narrowed`() {
        for (path in listOf("app/build.gradle.kts", "core/build.gradle", "modules/a/gradle.properties", "build.gradle.kts")) {
            val verdict = verdictOf(narrowing, file(path, FileKind.BUILD_LOGIC))
            assertEquals(FullRunRule.BUILD_LOGIC, verdict?.rule, path)
            assertTrue(verdict!!.changeWide, path)
        }
        val mixed = verdictOf(narrowing, file("app/build.gradle.kts", FileKind.BUILD_LOGIC), file("m/src/test/data/x.json", FileKind.OTHER))
        assertEquals(FullRunRule.BUILD_LOGIC, mixed?.rule)
    }

    @Test
    fun `a build script the model shows unreached is left to the selection and a reached one is not`() {
        val unreached = TaskReach(false, scripts = { ScriptReach.Unreached })
        val reached = TaskReach(false, scripts = { ScriptReach.Full("app/build.gradle.kts reaches this task (x)", perTask = true) })
        val script = file("app/build.gradle.kts", FileKind.BUILD_LOGIC)
        assertNull(verdictOf(unreached, script))
        val verdict = verdictOf(reached, script)
        assertEquals(FullRunRule.BUILD_LOGIC, verdict?.rule)
        assertFalse(verdict!!.changeWide)
        assertEquals("app/build.gradle.kts reaches this task (x)", verdict.detail)
    }

    @Test
    fun `one reached script among unreached ones keeps the full run, and another rule is not hidden`() {
        val reach = TaskReach(false, scripts = { if (it.startsWith("a/")) ScriptReach.Unreached else ScriptReach.Full("b", true) })
        assertEquals(
            FullRunRule.BUILD_LOGIC,
            verdictOf(reach, file("a/build.gradle.kts", FileKind.BUILD_LOGIC), file("b/build.gradle.kts", FileKind.BUILD_LOGIC))?.rule,
        )
        assertEquals(
            FullRunRule.DEPENDENCY_CHANGE,
            verdictOf(TaskReach(false, scripts = { ScriptReach.Unreached }), file("gradle/libs.versions.toml", FileKind.BUILD_LOGIC))?.rule,
        )
    }

    @Test
    fun `a data file in a source tree is left to the selection and any other unknown file is not`() {
        val reach = narrowing
        for (path in listOf("m/src/test/data/x.json", "m/src/main/docs/n.md", "m/src/main/docs/n.adoc", "m/src/x/y.rst", "m/src/x/y.txt", "m/src/test/y.csv", "m/src/x/y.md")) {
            assertNull(verdictOf(reach, file(path, FileKind.OTHER)), path)
        }
        for (path in listOf("m/src/main/proto/a.proto", "m/src/main/groovy/X.groovy", "m/src/main/docs/n.pdf", "scripts/Tool.java")) {
            assertEquals(FullRunRule.UNKNOWN_FILE_TYPE, verdictOf(reach, file(path, FileKind.OTHER))?.rule, path)
        }
    }

    @Test
    fun `a data file stored beside the test code keeps the full run`() {
        for (path in listOf(
            "m/src/test/java/p/FooTest.bar.approved.txt", "m/src/test/java/p/FooTest.bar.approved.json",
            "m/src/test/kotlin/p/x.md", "m/src/test/groovy/p/x.csv", "m/src/test/scala/p/x.json", "m/src/main/java/p/n.txt",
        )) {
            assertEquals(FullRunRule.UNKNOWN_FILE_TYPE, verdictOf(narrowing, file(path, FileKind.OTHER))?.rule, path)
        }
        for (path in listOf("m/src/test/data/FooTest.bar.approved.txt", "m/src/test/data/FooTest.bar.approved.json")) {
            assertNull(verdictOf(narrowing, file(path, FileKind.OTHER)), path)
        }
    }

    private fun inSourceRoot(path: String): ChangedFile {
        val side = FileSnapshot(path, FileKind.OTHER, inSourceRoot = true)
        return ChangedFile(ChangeStatus.MODIFIED, side, side)
    }

    @Test
    fun `a data file under a configured source folder keeps the full run whatever its path says`() {
        for (path in listOf(
            "m/src/com/acme/FooTest.bar.approved.txt", "m/src/test/approvals/FooTest.bar.approved.txt",
            "m/src/test/java/com/src/a/FooTest.x.approved.txt", "m/src/test/data/x.json", "m/src/jmh/budgets.json",
        )) {
            assertEquals(FullRunRule.UNKNOWN_FILE_TYPE, verdictOf(narrowing, inSourceRoot(path))?.rule, path)
        }
        val renamed = ChangedFile(
            ChangeStatus.RENAMED,
            FileSnapshot("m/src/test/approvals/x.txt", FileKind.OTHER, inSourceRoot = true),
            FileSnapshot("m/src/test/data/x.txt", FileKind.OTHER),
        )
        assertEquals(FullRunRule.UNKNOWN_FILE_TYPE, verdictOf(narrowing, renamed)?.rule)
    }

    @Test
    fun `a code folder after any src of a path outside the configured folders keeps the full run`() {
        for (path in listOf(
            "m/src/test/java/com/src/a/FooTest.x.approved.txt", "m/src/test/kotlin/src/test/x.json",
            "src/test/java/src/data/x.md",
        )) {
            assertEquals(FullRunRule.UNKNOWN_FILE_TYPE, verdictOf(narrowing, file(path, FileKind.OTHER))?.rule, path)
        }
        for (path in listOf("m/src/jmh/budgets.json", "src/jmh/budgets.json", "m/src/test/data/x.json")) {
            assertNull(verdictOf(narrowing, file(path, FileKind.OTHER)), path)
        }
        assertNull(verdictOf(narrowing, file("README.md", FileKind.OTHER)))
    }

    @Test
    fun `a data file a build script names keeps the full run for this task only`() {
        val reach = TaskReach(true, dataNamed = { path -> path.startsWith("m/src/test/schema/") })
        val verdict = verdictOf(reach, file("m/src/test/schema/x.json", FileKind.OTHER))
        assertEquals(FullRunRule.UNKNOWN_FILE_TYPE, verdict?.rule)
        assertEquals(false, verdict?.changeWide)
        assertNull(verdictOf(reach, file("m/src/test/data/x.json", FileKind.OTHER)))
        assertNull(verdictOf(narrowing, file("m/src/test/schema/x.json", FileKind.OTHER)))
    }

    @Test
    fun `json and csv in the main source set may feed a code generator and stay unknown`() {
        val reach = narrowing
        for (path in listOf("m/src/main/openapi/schema.json", "m/src/main/graphql/data.csv", "m/src/main/x/Y.JSON")) {
            assertEquals(FullRunRule.UNKNOWN_FILE_TYPE, verdictOf(reach, file(path, FileKind.OTHER))?.rule, path)
        }
    }

    @Test
    fun `json and csv are narrowed only in known test source sets`() {
        val reach = narrowing
        for (path in listOf(
            "m/src/test/resources/x.json", "m/src/integrationTest/resources/x.json", "m/src/functionalTest/x.csv",
            "m/src/jmh/data/x.json", "m/src/fooTest/resources/x.json",
        )) {
            assertNull(verdictOf(reach, file(path, FileKind.OTHER)), path)
        }
        for (path in listOf("m/src/debug/resources/x.json", "m/src/free/x.csv", "m/src/custom/x.json", "m/src/testFixtures/x.json")) {
            assertEquals(FullRunRule.UNKNOWN_FILE_TYPE, verdictOf(reach, file(path, FileKind.OTHER))?.rule, path)
        }
        assertNull(verdictOf(reach, file("m/src/debug/docs/n.md", FileKind.OTHER)))
    }

    @Test
    fun `json in a module nested under src or in a multiplatform main set stays unknown`() {
        val reach = narrowing
        for (path in listOf(
            "src/gen/src/main/api.json", "m/src/gen/src/main/data/x.csv", "m/src/commonMain/graphql/schema.json",
            "m/src/jvmMain/data/x.json", "m/src/main/x/src/test/y.json",
        )) {
            assertEquals(FullRunRule.UNKNOWN_FILE_TYPE, verdictOf(reach, file(path, FileKind.OTHER))?.rule, path)
        }
        for (path in listOf("src/gen/src/test/api.json", "m/src/commonTest/data/x.json")) {
            assertNull(verdictOf(reach, file(path, FileKind.OTHER)), path)
        }
    }

    @Test
    fun `without data narrowing a data file in a source tree is unknown`() {
        assertEquals(FullRunRule.UNKNOWN_FILE_TYPE, verdictOf(TaskReach.NONE, file("m/src/test/data/x.json", FileKind.OTHER))?.rule)
    }

    @Test
    fun `a data file the narrowed rule lets pass still fires unknown-file-type for the result cache`() {
        val data = file("m/src/test/data/x.json", FileKind.OTHER)
        assertNull(verdictOf(narrowing, data))
        assertEquals(setOf(FullRunRule.UNKNOWN_FILE_TYPE), FallbackRules.firedBy(known(data)))
    }

    @Test
    fun `an API dump is judged by its name and the result cache still refuses it`() {
        val dump = file("core/api/core.api", FileKind.OTHER)
        assertEquals(FullRunRule.UNKNOWN_FILE_TYPE, verdictOf(TaskReach(true, dataNamed = { true }), dump)?.rule)
        assertNull(verdictOf(TaskReach(true, dataNamed = { false }), dump))
        assertNull(verdictOf(TaskReach.NONE, dump))
        assertEquals(setOf(FullRunRule.UNKNOWN_FILE_TYPE), FallbackRules.firedBy(known(dump)))
        val budget = file("core/src/jmh/budgets.json", FileKind.OTHER)
        assertEquals(setOf(FullRunRule.UNKNOWN_FILE_TYPE), FallbackRules.firedBy(known(budget)))
    }

    private fun logicReach(verdict: LogicVerdict) = TaskReach(true, buildLogic = { verdict })

    private val plugin = "build-logic/src/main/groovy/conv.x.gradle"

    @Test
    fun `a build logic file that does not reach the task fires nothing`() {
        assertNull(verdictOf(logicReach(LogicVerdict.NotApplied), file(plugin, FileKind.BUILD_LOGIC)))
    }

    @Test
    fun `a build logic file the task applies is a per task build-logic run`() {
        val verdict = verdictOf(logicReach(LogicVerdict.Applied), file(plugin, FileKind.BUILD_LOGIC))
        assertEquals(FullRunRule.BUILD_LOGIC, verdict?.rule)
        assertFalse(verdict?.changeWide ?: true)
    }

    @Test
    fun `an applied build logic file stays a per task run when the module script is not reached`() {
        val reach = TaskReach(true, buildLogic = { LogicVerdict.Applied }, scripts = { ScriptReach.Unreached })
        val verdict = verdictOf(reach, file(plugin, FileKind.BUILD_LOGIC))
        assertEquals(FullRunRule.BUILD_LOGIC, verdict?.rule)
        assertFalse(verdict?.changeWide ?: true)
    }

    @Test
    fun `an unresolved build logic file stays a change wide build-logic run`() {
        val verdict = verdictOf(logicReach(LogicVerdict.Unresolved("why")), file(plugin, FileKind.BUILD_LOGIC))
        assertEquals(FullRunRule.BUILD_LOGIC, verdict?.rule)
        assertTrue(verdict?.changeWide ?: false)
        assertEquals(FullRunRule.BUILD_LOGIC, verdictOf(TaskReach(true), file(plugin, FileKind.BUILD_LOGIC))?.rule)
    }

    @Test
    fun `dependency files keep their rule when the build logic is cleared`() {
        val reach = logicReach(LogicVerdict.NotApplied)
        assertEquals(FullRunRule.DEPENDENCY_CHANGE, verdictOf(reach, file("gradle/libs.versions.toml", FileKind.BUILD_LOGIC))?.rule)
        assertEquals(FullRunRule.TOOLCHAIN_CHANGE, verdictOf(reach, file("gradlew", FileKind.BUILD_LOGIC))?.rule)
    }

    @Test
    fun `the result cache still sees build-logic for a cleared file`() {
        assertEquals(setOf(FullRunRule.BUILD_LOGIC), FallbackRules.firedBy(known(file(plugin, FileKind.BUILD_LOGIC))))
    }

    @Test
    fun `changes are judged before history`() {
        val facts = FallbackFacts(null, null)
        val changed = known(file("build.gradle.kts", FileKind.BUILD_LOGIC))
        assertEquals(FullRunRule.BUILD_LOGIC, FallbackRules.beforeSelection(changed, facts)?.rule)
        assertEquals(FullRunRule.FIRST_RUN, FallbackRules.beforeSelection(known(), facts)?.rule)
        assertNull(FallbackRules.beforeSelection(known(), FallbackFacts(RunRecord(null), null)))
    }
}
