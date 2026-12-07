package gg.aquatic.testimpact.durations

import gg.aquatic.testimpact.escalation.EscalationFixture
import gg.aquatic.testimpact.gradle.GitFixture
import gg.aquatic.testimpact.gradle.ImpactFixture
import groovy.json.JsonSlurper
import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A slow, a fast and a red class on a temporary repository: the durations are recorded, ordered by and reported. */
class DurationsFunctionalTest {

    @TempDir
    lateinit var projectDir: Path

    @TempDir
    lateinit var cacheDir: Path

    private val log: Path get() = projectDir.resolve("build/order.log")

    private val durations: Path get() = projectDir.resolve("build/testimpact/durations/test.txt")

    private val orderer: Path get() = projectDir.resolve("build/testimpact/orderer")

    private val jarTask = ":testImpactOrdererJar"

    /** [redFails] false keeps the class `RedTest` but lets it pass, for a history that calls it red on a green build. */
    private fun fixture(red: Boolean = true, extra: String = "", redFails: Boolean = true) {
        ImpactFixture.singleModule(
            projectDir,
            extra = extra,
            settingsExtra = EscalationFixture.localCache(cacheDir),
        )
        Files.delete(projectDir.resolve("src/test/java/app/CalcTest.java"))
        Files.delete(projectDir.resolve("src/test/java/app/OtherTest.java"))
        ImpactFixture.file(
            projectDir, "src/test/java/app/OrderLog.java",
            """
            package app;

            import java.nio.file.Files;
            import java.nio.file.Path;
            import java.nio.file.StandardOpenOption;

            final class OrderLog {
                static synchronized void add(String name) throws Exception {
                    Path file = Path.of("build/order.log");
                    Files.createDirectories(file.getParent());
                    Files.writeString(file, name + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                }
            }
            """.trimIndent() + "\n",
        )
        testClass("SlowTest", "Thread.sleep(600);")
        testClass("FastTest", "")
        if (red) testClass("RedTest", if (redFails) "org.junit.jupiter.api.Assertions.fail(\"red\");" else "")
        GitFixture.init(projectDir)
    }

    /** A history in which `RedTest` was red and slower than `FastTest`, so the order on is Red, Fast, Slow. */
    private fun history() {
        Files.createDirectories(durations.parent)
        Files.writeString(
            durations,
            "testimpact-durations 1\nrun=1\napp.FastTest\t5\tgreen\t1\napp.RedTest\t50\tred\t1\napp.SlowTest\t600\tgreen\t1\n",
        )
    }

    private fun deleteOrderer() {
        Files.walk(orderer).use { paths -> paths.sorted(Comparator.reverseOrder()).forEach { Files.delete(it) } }
    }

    private fun testClass(name: String, body: String) = ImpactFixture.file(
        projectDir, "src/test/java/app/$name.java",
        """
        package app;

        import org.junit.jupiter.api.BeforeAll;
        import org.junit.jupiter.api.Test;

        class $name {
            @BeforeAll
            static void start() throws Exception {
                OrderLog.add("$name");
            }

            @Test
            void runs() throws Exception {
                $body
            }
        }
        """.trimIndent() + "\n",
    )

    private fun order(): List<String> = Files.readAllLines(log).filter { it.isNotBlank() }

    private fun executed(): Set<String> = Files.list(projectDir.resolve("build/test-results/test")).use { files ->
        files.map { it.fileName.toString() }.filter { it.startsWith("TEST-") }.toList().toSet()
    }

    private fun again(vararg args: String): BuildResult {
        Files.deleteIfExists(log)
        return runner("cleanTest", *args).buildAndFail()
    }

    private fun runner(vararg args: String): GradleRunner = GradleRunner.create()
        .withProjectDir(projectDir.toFile())
        .withPluginClasspath()
        .withArguments(args.toList() + listOf("--configuration-cache", "--warning-mode=fail", "--no-watch-fs", "--stacktrace"))
        .forwardOutput()

    @Test
    fun `a run records every class and the report lists the slowest first`() {
        fixture()

        runner("-PtestImpact=full", "test").buildAndFail()

        val lines = Files.readAllLines(durations)
        assertEquals("testimpact-durations 2", lines.first())
        val classes = lines.filter { it.startsWith("app.") }.associate { line -> line.split('\t').let { it[0] to it } }
        assertEquals(setOf("app.FastTest", "app.RedTest", "app.SlowTest"), classes.keys)
        assertEquals("red", classes.getValue("app.RedTest")[2])
        assertEquals("green", classes.getValue("app.SlowTest")[2])
        assertTrue(classes.getValue("app.SlowTest")[1].toLong() >= 500, lines.toString())

        history()
        runner("testImpactReport").build()

        @Suppress("UNCHECKED_CAST")
        val task = ((JsonSlurper().parseText(Files.readString(projectDir.resolve("build/reports/testimpact/report.json"))) as Map<String, Any?>)["tasks"] as List<Map<String, Any?>>).single()
        @Suppress("UNCHECKED_CAST")
        val shown = task["durations"] as Map<String, Any?>
        assertEquals("known", shown["state"])
        @Suppress("UNCHECKED_CAST")
        val slowest = shown["slowest"] as List<Map<String, Any?>>
        assertEquals("app.SlowTest", slowest.first()["className"])
        assertContains(Files.readString(projectDir.resolve("build/reports/testimpact/report.txt")), "slowest: app.SlowTest")
    }

    @Test
    fun `with order on the red class starts first then the fastest and the class set is the same`() {
        fixture()
        runner("-PtestImpact=full", "test").buildAndFail()
        val before = executed()
        history()

        again("-PtestImpact=full", "-PtestImpact.order=true", "test")

        assertEquals(listOf("RedTest", "FastTest", "SlowTest"), order())
        assertEquals(before, executed())
    }

    @Test
    fun `a reused configuration cache entry writes the jar again after the build directory was cleaned`() {
        fixture()
        runner("-PtestImpact=full", "test").buildAndFail()
        history()
        val args = arrayOf("-PtestImpact=full", "-PtestImpact.order=true", "test")
        again(*args)
        deleteOrderer()
        history()

        val second = again(*args)

        assertContains(second.output, "Reusing configuration cache")
        assertEquals(TaskOutcome.SUCCESS, second.task(jarTask)?.outcome, second.output)
        assertEquals(listOf("RedTest", "FastTest", "SlowTest"), order())
        assertTrue(Files.list(orderer).use { files -> files.anyMatch { it.fileName.toString().startsWith("testimpact-orderer-") } })

        history()

        val third = again(*args)

        assertContains(third.output, "Reusing configuration cache")
        assertEquals(listOf("RedTest", "FastTest", "SlowTest"), order())
    }

    @Test
    fun `without history the order is the one of the setting off`() {
        fixture()

        again("-PtestImpact=full", "-PtestImpact.order=true", "test")
        val on = order()
        Files.delete(durations)
        val result = again("-PtestImpact=full", "test")
        val off = order()

        assertEquals(off, on)
        assertEquals(3, on.size)
        assertNull(result.task(jarTask), "no orderer jar task with order off")
    }

    @Test
    fun `with history and order on the second of two identical runs after clean is up to date`() {
        fixture(redFails = false)
        runner("clean").build()
        history()
        val args = arrayOf("-PtestImpact=full", "-PtestImpact.order=true", "test")

        val first = runner(*args).build()

        assertEquals(TaskOutcome.SUCCESS, first.task(":test")?.outcome, first.output)
        assertEquals(listOf("RedTest", "FastTest", "SlowTest"), order())
        Files.delete(log)

        val second = runner(*args).build()

        assertContains(second.output, "Reusing configuration cache")
        assertEquals(TaskOutcome.UP_TO_DATE, second.task(jarTask)?.outcome, second.output)
        assertEquals(TaskOutcome.UP_TO_DATE, second.task(":test")?.outcome, second.output)
        assertFalse(Files.exists(log))
    }

    @Test
    fun `a damaged file is ignored with one warning and the build goes on`() {
        fixture()
        Files.createDirectories(durations.parent)
        Files.writeString(durations, "not a duration file\n")

        val result = again("-PtestImpact=full", "-PtestImpact.order=true", "test")

        assertEquals(1, Regex("the duration history could not be read").findAll(result.output).count(), result.output)
        assertEquals(3, order().size)
        assertEquals("testimpact-durations 2", Files.readAllLines(durations).first())
    }

    @Test
    fun `clean deletes the durations`() {
        fixture()
        runner("-PtestImpact=full", "test").buildAndFail()
        assertTrue(Files.exists(durations))

        runner("clean").build()

        assertFalse(Files.exists(durations))
    }

    @Test
    fun `an ordered run is taken from the cache whether or not the jar was on disk before`() {
        fixture(redFails = false)
        history()
        val args = arrayOf("-PtestImpact=full", "-PtestImpact.order=true", "--build-cache", "test")
        assertFalse(Files.exists(orderer))

        runner(*args).build()

        assertEquals(listOf("RedTest", "FastTest", "SlowTest"), order())

        val present = runner("cleanTest", *args).build()

        assertEquals(TaskOutcome.UP_TO_DATE, present.task(jarTask)?.outcome, present.output)
        assertEquals(TaskOutcome.FROM_CACHE, present.task(":test")?.outcome, present.output)

        deleteOrderer()
        val missing = runner("cleanTest", *args).build()

        assertEquals(TaskOutcome.SUCCESS, missing.task(jarTask)?.outcome, missing.output)
        assertEquals(TaskOutcome.FROM_CACHE, missing.task(":test")?.outcome, missing.output)

        runner("clean").build()
        val cleaned = runner(*args).build()

        assertEquals(TaskOutcome.FROM_CACHE, cleaned.task(":test")?.outcome, cleaned.output)
    }

    @Test
    fun `an orderer of the build wins over the setting`() {
        fixture(
            extra = "tasks.test { systemProperty(\"junit.jupiter.testclass.order.default\", \"org.junit.jupiter.api.ClassOrderer\\\$ClassName\") }",
        )
        runner("-PtestImpact=full", "test").buildAndFail()

        again("-PtestImpact=full", "-PtestImpact.order=true", "test")

        assertEquals(listOf("FastTest", "RedTest", "SlowTest"), order())
    }

    @Test
    fun `an orderer of junit-platform properties wins over the setting`() {
        fixture()
        ImpactFixture.file(
            projectDir, "src/test/resources/junit-platform.properties",
            "junit.jupiter.testclass.order.default=org.junit.jupiter.api.ClassOrderer\$ClassName\n",
        )
        runner("-PtestImpact=full", "test").buildAndFail()

        again("-PtestImpact=full", "-PtestImpact.order=true", "test")

        assertEquals(listOf("FastTest", "RedTest", "SlowTest"), order())
    }
}
