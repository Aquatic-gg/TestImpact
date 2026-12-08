package gg.aquatic.testimpact.fallback

import gg.aquatic.testimpact.gradle.GitFixture
import gg.aquatic.testimpact.gradle.ImpactFixture
import groovy.json.JsonSlurper
import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The rules decided from the change set: each runs every test class and names its id on the console line. */
class FallbackRulesFunctionalTest {

    @TempDir
    lateinit var projectDir: Path

    private val both = listOf("app.CalcTest", "app.OtherTest")

    private fun project(extra: String = "", files: Map<String, String> = emptyMap()) {
        ImpactFixture.singleModule(projectDir, extra = extra)
        files.forEach { (path, content) -> ImpactFixture.file(projectDir, path, content) }
        GitFixture.init(projectDir)
        FallbackFixture.primeHistory(projectDir)
    }

    private fun build(vararg args: String) = FallbackFixture.build(projectDir, *args)

    @Test
    fun `a changed build script runs everything`() {
        project()
        Files.writeString(projectDir.resolve("build.gradle.kts"), Files.readString(projectDir.resolve("build.gradle.kts")) + "\n// edited\n")

        FallbackFixture.assertFull(projectDir, build("test"), "build-logic", both)
    }

    @Test
    fun `a changed version catalog runs everything`() {
        project(files = mapOf("gradle/libs.versions.toml" to "[versions]\njunit = \"5.14.3\"\n"))
        ImpactFixture.file(projectDir, "gradle/libs.versions.toml", "[versions]\njunit = \"5.14.4\"\n")

        FallbackFixture.assertFull(projectDir, build("test"), "dependency-change", both)
    }

    @Test
    fun `a changed lock file runs everything`() {
        project(files = mapOf("gradle.lockfile" to "# one\n"))
        ImpactFixture.file(projectDir, "gradle.lockfile", "# two\n")

        FallbackFixture.assertFull(projectDir, build("test"), "dependency-change", both)
    }

    private val wideSettings = "testImpact {\n    wideChangePercent.set(40)\n    wideChangeMinClasses.set(2)\n}"

    private val reachingBoth = mapOf(
        "src/test/java/app/OtherTest.java" to ImpactFixture.test("OtherTest", "new Other().name(); new Calc().add(1, 1);"),
    )

    private fun extra(constant: Int) = "package app;\n\npublic class Extra {\n    public int v() { return $constant; }\n}\n"

    @Test
    fun `a change in two modules that reaches both test classes is a wide change`() {
        project(
            extra = "$wideSettings\nsourceSets.main { java.srcDir(\"extra/src/main/java\") }",
            files = reachingBoth + ("extra/src/main/java/app/Extra.java" to extra(1)),
        )
        ImpactFixture.file(projectDir, "src/main/java/app/Calc.java", ImpactFixture.calc(2))
        ImpactFixture.file(projectDir, "extra/src/main/java/app/Extra.java", extra(2))

        val result = build("test")

        FallbackFixture.assertFull(projectDir, result, "wide-change", both)
        assertContains(result.output, "2 of 2 test classes are affected, above 40%, changes in 2 modules")
    }

    @Test
    fun `a change in one module that reaches both test classes is selected`() {
        project(extra = wideSettings, files = reachingBoth)
        ImpactFixture.file(projectDir, "src/main/java/app/Calc.java", ImpactFixture.calc(2))

        val result = build("test")

        assertFalse(result.output.contains("full:"), result.output)
        assertContains(result.output, "selected 2 of 2 test classes")
    }

    @Test
    fun `broadRules wide-change restores the wide change of a single module`() {
        project(extra = "$wideSettings\ntestImpact { broadRules.add(\"wide-change\") }", files = reachingBoth)
        ImpactFixture.file(projectDir, "src/main/java/app/Calc.java", ImpactFixture.calc(2))

        FallbackFixture.assertFull(projectDir, build("test"), "wide-change", both)
    }

    @Test
    fun `a changed module script runs every task`() {
        ImpactFixture.multiModule(projectDir)
        GitFixture.init(projectDir)
        listOf("a", "b", "c", "k", "e").forEach { FallbackFixture.primeHistory(projectDir, it) }
        val script = projectDir.resolve("b/build.gradle.kts")
        Files.writeString(script, Files.readString(script) + "\ntasks.test { systemProperty(\"edited\", \"1\") }\n")

        val result = build("test", "--continue")

        assertContains(result.output, "full: build-logic")
        val every = listOf(
            "a" to "a.CoreTest", "b" to "b.UtilTest", "c" to "c.CoreUserTest\$Inner", "k" to "k.CallerTest", "e" to "e.UtilUserTest",
        )
        for ((module, className) in every) {
            assertTrue(FallbackFixture.ran(projectDir.resolve(module), className), result.output)
        }
    }

    @Test
    fun `a documentation file in a source tree runs nothing and a test that names it runs everything`() {
        project(files = mapOf("src/main/docs/notes.md" to "one\n"))
        ImpactFixture.file(projectDir, "src/main/docs/notes.md", "two\n")
        val docs = build("test")
        assertFalse(docs.output.contains("full:"), docs.output)
        assertContains(docs.output, "selected 0 of 2 test classes")

        GitFixture.commitAll(projectDir, "docs")
        ImpactFixture.file(
            projectDir, "src/test/java/app/OtherTest.java",
            ImpactFixture.test("OtherTest", "new Other().name(); String doc = \"src/main/docs/notes.md\";"),
        )
        GitFixture.commitAll(projectDir, "reader")
        FallbackFixture.primeHistory(projectDir)
        ImpactFixture.file(projectDir, "src/main/docs/notes.md", "three\n")

        FallbackFixture.assertFull(projectDir, build("test"), "unknown-file-type", both)
    }

    @Test
    fun `a data file that the build script copies runs everything`() {
        project(
            extra = "tasks.processResources { from(\"src/main/templates\") }",
            files = mapOf("src/main/templates/greeting.txt" to "one\n"),
        )
        ImpactFixture.file(projectDir, "src/main/templates/greeting.txt", "two\n")

        FallbackFixture.assertFull(projectDir, build("test"), "unknown-file-type", both)
    }

    @Test
    fun `a data file that an applied script copies runs everything`() {
        project(
            extra = "apply(from = \"gradle/templates.gradle.kts\")",
            files = mapOf(
                "gradle/templates.gradle.kts" to
                    "tasks.named<Copy>(\"processResources\") { from(layout.projectDirectory.dir(\"src\").dir(\"main\").dir(\"templates\")) }\n",
                "src/main/templates/greeting.txt" to "one\n",
                "src/main/notes/plain.txt" to "one\n",
            ),
        )
        ImpactFixture.file(projectDir, "src/main/notes/plain.txt", "two\n")
        val unnamed = build("test")
        assertFalse(unnamed.output.contains("full:"), unnamed.output)

        GitFixture.commitAll(projectDir, "notes")
        ImpactFixture.file(projectDir, "src/main/templates/greeting.txt", "two\n")

        FallbackFixture.assertFull(projectDir, build("test"), "unknown-file-type", both)
    }

    @Test
    fun `a file type the plugin cannot map runs everything and documentation does not`() {
        project(files = mapOf("src/main/proto/a.proto" to "syntax = \"proto3\";\n", "README.md" to "one\n"))
        ImpactFixture.file(projectDir, "src/main/proto/a.proto", "syntax = \"proto3\";\nmessage A {}\n")
        FallbackFixture.assertFull(projectDir, build("test"), "unknown-file-type", both)

        GitFixture.commitAll(projectDir, "proto")
        ImpactFixture.file(projectDir, "README.md", "two\n")
        val docs = build("test")

        assertFalse(docs.output.contains("full:"), docs.output)
        assertContains(docs.output, "selected 0 of 2 test classes")
    }

    private val tablesFiles = mapOf(
        "gradle.properties" to "tablesDir=src/test/tables\n",
        "src/test/tables/quota.csv" to "name,limit\nbasic,10\n",
    )

    private fun changeTable() = ImpactFixture.file(projectDir, "src/test/tables/quota.csv", "name,limit\nbasic,20\n")

    @Test
    fun `a data file that a test input folder from a property hands to the test runs everything`() {
        project(
            extra = "tasks.test { inputs.dir(providers.gradleProperty(\"tablesDir\").map { file(it) }).withPropertyName(\"tables\") }",
            files = tablesFiles,
        )
        changeTable()

        FallbackFixture.assertFull(projectDir, build("test"), "unknown-file-type", both)
    }

    @Test
    fun `a data file that a system property from a property hands to the test runs everything`() {
        project(
            extra = "tasks.test { systemProperty(\"tables.dir\", providers.gradleProperty(\"tablesDir\").get()) }",
            files = tablesFiles,
        )
        changeTable()

        FallbackFixture.assertFull(projectDir, build("test"), "unknown-file-type", both)
    }

    @Test
    fun `a data file that only a jvm argument provider hands to the test runs everything`() {
        project(
            extra = "tasks.test { val dir = providers.gradleProperty(\"tablesDir\").get(); " +
                "jvmArgumentProviders.add(CommandLineArgumentProvider { listOf(\"-Dtables.dir=\" + dir) }) }",
            files = tablesFiles,
        )
        changeTable()

        FallbackFixture.assertFull(projectDir, build("test"), "unknown-file-type", both)
    }

    @Test
    fun `a project with java-gradle-plugin stores and reuses the configuration cache entry and its provider still names the data file`() {
        project(
            extra = "plugins.apply(\"java-gradle-plugin\")\n" +
                "tasks.test { val dir = providers.gradleProperty(\"tablesDir\").get(); " +
                "jvmArgumentProviders.add(CommandLineArgumentProvider { listOf(\"-Dtables.dir=\" + dir) }) }",
            files = tablesFiles,
        )
        val first = build("test")
        assertFalse(first.output.contains("full:"), first.output)
        changeTable()

        val second = build("test")

        assertContains(second.output, "Reusing configuration cache")
        FallbackFixture.assertFull(projectDir, second, "unknown-file-type", both)
    }

    @Test
    fun `a data file that a test input hands to the test runs everything on a reused configuration cache entry`() {
        project(
            extra = "tasks.test { inputs.dir(providers.gradleProperty(\"tablesDir\").map { file(it) }).withPropertyName(\"tables\") }",
            files = tablesFiles,
        )
        changeTable()
        FallbackFixture.assertFull(projectDir, build("test"), "unknown-file-type", both)
        ImpactFixture.file(projectDir, "src/test/tables/quota.csv", "name,limit\nbasic,30\n")

        val second = build("test")

        assertContains(second.output, "Reusing configuration cache")
        FallbackFixture.assertFull(projectDir, second, "unknown-file-type", both)
    }

    @Test
    fun `a file added to a test input folder that was empty when the configuration cache entry was stored is named`() {
        project(
            extra = "tasks.test { inputs.dir(providers.gradleProperty(\"tablesDir\").map { file(it) }).withPropertyName(\"tables\") }",
            files = mapOf("gradle.properties" to "tablesDir=src/test/tables\n"),
        )
        Files.createDirectories(projectDir.resolve("src/test/tables"))
        val first = build("test")
        assertFalse(first.output.contains("full:"), first.output)

        changeTable()
        val second = build("test")

        assertContains(second.output, "Reusing configuration cache")
        FallbackFixture.assertFull(projectDir, second, "unknown-file-type", both)
    }

    @Test
    fun `a data file that no input or property hands to the test runs nothing`() {
        project(extra = "val unusedTables = providers.gradleProperty(\"tablesDir\").get()", files = tablesFiles)
        changeTable()

        val result = build("test")

        assertFalse(result.output.contains("full:"), result.output)
        assertContains(result.output, "selected 0 of 2 test classes")
    }

    @Test
    fun `an input another task produces counts every data file of the task as named`() {
        project(
            extra = """
                val generated = tasks.register("generateTables") {
                    val out = layout.buildDirectory.dir("tables")
                    outputs.dir(out)
                    doLast { out.get().asFile.mkdirs() }
                }
                tasks.test { inputs.dir(generated.map { layout.buildDirectory.dir("tables").get() }).withPropertyName("generated") }
            """.trimIndent(),
            files = tablesFiles,
        )
        changeTable()

        FallbackFixture.assertFull(projectDir, build("test"), "unknown-file-type", both)
    }

    @Test
    fun `a data file that a test input hands to the test runs everything without the configuration cache`() {
        project(
            extra = "tasks.test { inputs.dir(providers.gradleProperty(\"tablesDir\").map { file(it) }).withPropertyName(\"tables\") }",
            files = tablesFiles,
        )
        changeTable()

        val result = GradleRunner.create().withProjectDir(projectDir.toFile()).withPluginClasspath()
            .withArguments("test", "--no-configuration-cache", "--warning-mode=fail", "--no-watch-fs", "--stacktrace")
            .forwardOutput().build()

        FallbackFixture.assertFull(projectDir, result, "unknown-file-type", both)
    }

    @Test
    fun `a changed resource runs everything`() {
        project(files = mapOf("src/main/resources/x.txt" to "1\n"))
        ImpactFixture.file(projectDir, "src/main/resources/x.txt", "2\n")

        FallbackFixture.assertFull(projectDir, build("test"), "resource-change", both)
    }

    @Test
    fun `a changed file in a generated source root selects like any source`() {
        project(
            extra = "sourceSets.main { java.srcDir(\"src/generated/java\") }",
            files = mapOf(
                "src/generated/java/app/Gen.java" to "package app;\n\npublic class Gen {\n    public int v() { return 1; }\n}\n",
                "src/test/java/app/GenTest.java" to ImpactFixture.test("GenTest", "new Gen().v();"),
            ),
        )
        ImpactFixture.file(projectDir, "src/generated/java/app/Gen.java", "package app;\n\npublic class Gen {\n    public int v() { return 2; }\n}\n")

        val result = build("test")

        assertFalse(result.output.contains("full:"), result.output)
        assertContains(result.output, "selected 1 of 3 test classes")
        assertTrue(FallbackFixture.ran(projectDir, "app.GenTest"))
        assertFalse(FallbackFixture.ran(projectDir, "app.CalcTest"))
    }

    @Test
    fun `the report names the same rule as the build and as forced`() {
        project()
        Files.writeString(projectDir.resolve("build.gradle.kts"), Files.readString(projectDir.resolve("build.gradle.kts")) + "\n// edited\n")

        val result = build("testImpactReport", "testImpactSelectTest")

        assertContains(result.output, "full: build-logic")
        val json = report()
        assertEquals("BUILD_LOGIC", rule(json))
        assertEquals("BUILD_LOGIC", (json["forced"] as Map<*, *>)["reason"])
    }

    @Test
    fun `the report without history shows the first run`() {
        ImpactFixture.singleModule(projectDir)
        GitFixture.init(projectDir)
        ImpactFixture.file(projectDir, "src/main/java/app/Calc.java", ImpactFixture.calc(2))

        val result = build("testImpactReport", "testImpactSelectTest")

        assertContains(result.output, "full: first-run")
        assertEquals("FIRST_RUN", rule(report()))
    }

    @Suppress("UNCHECKED_CAST")
    private fun report(): Map<String, Any?> =
        JsonSlurper().parseText(Files.readString(projectDir.resolve("build/reports/testimpact/report.json"))) as Map<String, Any?>

    @Suppress("UNCHECKED_CAST")
    private fun rule(json: Map<String, Any?>): Any? =
        ((json["tasks"] as List<Map<String, Any?>>).single { it["path"] == ":test" }["rule"] as Map<String, Any?>)["reason"]
}
