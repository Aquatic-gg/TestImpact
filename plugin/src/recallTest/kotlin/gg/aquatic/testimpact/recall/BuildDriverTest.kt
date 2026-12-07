package gg.aquatic.testimpact.recall

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BuildDriverTest {

    @Test
    fun `a gradle task path maps to the key of its reports`() {
        assertEquals("a/b:test", BuildDriver.resultKey(":a:b:test"))
        assertEquals("m:integrationTest", BuildDriver.resultKey(":m:integrationTest"))
        assertEquals(":test", BuildDriver.resultKey(":test"))
    }

    @Test
    fun `a crashed task is flagged even when another module has failing tests`() {
        val results = mapOf(
            "a:test" to TestResults(setOf("ATest"), setOf("ATest")),
            "b:test" to TestResults(setOf("BTest"), emptySet()),
        )
        assertEquals(listOf("b:test"), BuildDriver.tasksWithoutVerdict(listOf("a:test", "b:test"), results))
    }

    @Test
    fun `a project mapped to another directory keys its tasks by that directory`() {
        val directories = BuildDriver.parseProjectDirectories("=\n:testkit=testing/testkit\n:a:b=a/b")
        assertEquals("testing/testkit:test", BuildDriver.resultKey(":testkit:test", directories))
        assertEquals("a/b:test", BuildDriver.resultKey(":a:b:test", directories))
        assertEquals(":test", BuildDriver.resultKey(":test", directories))
        assertEquals("other:test", BuildDriver.resultKey(":other:test", directories))
    }

    @Test
    fun `the first line of gradle's explanation is kept per failed task`() {
        val output = "\nFAILURE: Build failed with an exception.\n\n* What went wrong:\nExecution failed for task ':a:b:test'.\n> Process 'Gradle Test Executor 1' finished with non-zero exit value 1\n\n* Try:\n"
        assertEquals(
            mapOf(":a:b:test" to "Process 'Gradle Test Executor 1' finished with non-zero exit value 1"),
            BuildDriver.failureReasons(output),
        )
        assertEquals(emptyMap(), BuildDriver.failureReasons("BUILD SUCCESSFUL"))
    }

    @Test
    fun `a configuration cache failure after green tasks is named with its problems`() {
        val output = listOf(
            "> Task :api:test", "", "FAILURE: Build failed with an exception.", "", "* What went wrong:",
            "Configuration cache problems found in this build.", "", "2 problems were found storing the configuration cache.",
            "- Task `:api:test` of type `org.gradle.api.tasks.testing.Test`: cannot serialize Gradle script object references.",
            "  See https://docs.gradle.org/9.9.1/userguide/configuration_cache_requirements.html", "", "* Try:",
            "> Run with --stacktrace option to get the stack trace.", "", "BUILD FAILED in 46s",
        ).joinToString("\r\n")
        val failure = "Configuration cache problems found in this build. | 2 problems were found storing the configuration cache. | " +
            "- Task `:api:test` of type `org.gradle.api.tasks.testing.Test`: cannot serialize Gradle script object references."
        assertEquals(listOf(failure), BuildDriver.buildFailures(output))
        assertEquals(listOf("build failed: $failure"), BuildDriver.failureNotes(output))
    }

    @Test
    fun `failed tasks keep their reasons and only failures no task owns are build failures`() {
        val output = listOf(
            "FAILURE: Build completed with 2 failures.", "", "1: Task failed with an exception.", "-----------", "* What went wrong:",
            "Execution failed for task ':wide:test'.", "> There were failing tests.", "",
            "==============================================================================", "", "2: Task failed with an exception.",
            "-----------", "* What went wrong:", "Configuration cache problems found in this build.", "",
            "==============================================================================", "BUILD FAILED in 1s",
        ).joinToString("\n")
        assertEquals(listOf("Configuration cache problems found in this build."), BuildDriver.buildFailures(output))
        assertEquals(
            listOf("modules/wide:test failed: There were failing tests.", "build failed: Configuration cache problems found in this build."),
            BuildDriver.failureNotes(output, mapOf(":wide" to "modules/wide")),
        )
    }

    @Test
    fun `a build that fails after green tasks is a harness fault while a failing task owns its failure`() {
        val unowned = listOf(
            "> Task :api:test", "", "FAILURE: Build failed with an exception.", "", "* What went wrong:",
            "Configuration cache problems found in this build.", "", "* Try:", "", "BUILD FAILED in 4s",
        ).joinToString("\n")
        assertEquals(
            listOf("build failed: Configuration cache problems found in this build."),
            BuildDriver.unownedFailures(unowned, emptyList(), buildFailed = true),
        )
        val owned = "* What went wrong:\nExecution failed for task ':api:test'.\n> There were failing tests.\n\n* Try:\n\nBUILD FAILED in 4s"
        assertEquals(emptyList(), BuildDriver.unownedFailures(owned, listOf(":api:test"), buildFailed = true))
        assertEquals(emptyList(), BuildDriver.unownedFailures("BUILD SUCCESSFUL", emptyList(), buildFailed = false))
        assertEquals(
            listOf("build failed, output ends: crashed"),
            BuildDriver.unownedFailures("crashed", emptyList(), buildFailed = true),
        )
    }

    @Test
    fun `a failure without an explanation is reported by the end of the output`() {
        val output = (1..10).joinToString("\n") { "line $it" } + "\n\n"
        assertEquals(emptyList(), BuildDriver.buildFailures(output))
        assertEquals(
            listOf("build failed, output ends: line 5 | line 6 | line 7 | line 8 | line 9 | line 10"),
            BuildDriver.failureNotes(output),
        )
    }

    @Test
    fun `a project without a wrapper is refused with a clear message`() {
        val project = Files.createTempDirectory("recall-wrapper")
        try {
            val failure = kotlin.runCatching { BuildDriver.requireWrapper(project) }.exceptionOrNull()
            assertTrue(failure is IllegalArgumentException)
            assertTrue(failure.message.orEmpty().contains("no Gradle wrapper"), failure.message)
            val properties = project.resolve("gradle/wrapper/gradle-wrapper.properties")
            Files.createDirectories(properties.parent)
            Files.writeString(properties, "distributionUrl=https\\://services.gradle.org/distributions/gradle-9.0-bin.zip\n")
            assertEquals("https://services.gradle.org/distributions/gradle-9.0-bin.zip", BuildDriver.requireWrapper(project).toString())
        } finally {
            Workspace.deleteTree(project)
        }
    }

    @Test
    fun `a task that left no report is flagged and failing tests clear it`() {
        val results = mapOf("a:test" to TestResults(setOf("ATest"), setOf("ATest")))
        assertEquals(listOf("c:test"), BuildDriver.tasksWithoutVerdict(listOf("a:test", "c:test"), results))
        assertEquals(emptyList(), BuildDriver.tasksWithoutVerdict(listOf("a:test"), results))
        assertEquals(emptyList(), BuildDriver.tasksWithoutVerdict(emptyList(), results))
    }

    @Test
    fun `a snapshot is restored only into the incremental directory of a build directory of the project`() {
        val root = Path.of("project").toAbsolutePath()
        val good = "m/build/testimpact/incremental/test.snapshot"
        assertEquals(root.resolve(good), BuildDriver.snapshotTarget(root, good))
        val refused = listOf(
            "m/build/testimpact/incremental/test.txt",
            "m/src/main/test.snapshot",
            "m/testimpact/incremental/test.snapshot",
            "m/build/other/incremental/test.snapshot",
            "m/build/testimpact/incremental/deep/test.snapshot",
            "build/testimpact/incremental/../../../../outside/build/testimpact/incremental/x.snapshot",
            "test.snapshot",
        )
        for (relative in refused) {
            assertTrue(kotlin.runCatching { BuildDriver.snapshotTarget(root, relative) }.exceptionOrNull() is IllegalArgumentException, relative)
        }
    }
}
