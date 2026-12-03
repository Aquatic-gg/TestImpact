package gg.aquatic.testimpact.fallback

import gg.aquatic.testimpact.gradle.GitFixture
import gg.aquatic.testimpact.gradle.ImpactFixture
import groovy.json.JsonSlurper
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

    private fun modules(
        broadIn: String? = null,
        platform: Boolean = false,
        relocatedChild: Boolean = false,
        scriptOfA: String = "",
        scriptOfB: String = "",
        rootScript: String = "",
        files: Map<String, String> = emptyMap(),
    ) {
        ImpactFixture.multiModule(projectDir)
        if (scriptOfA.isNotEmpty()) appendTo("a/build.gradle.kts", "\n$scriptOfA\n")
        if (scriptOfB.isNotEmpty()) appendTo("b/build.gradle.kts", "\n$scriptOfB\n")
        if (rootScript.isNotEmpty()) appendTo("build.gradle.kts", "\n$rootScript\n")
        files.forEach { (path, content) -> ImpactFixture.file(projectDir, path, content) }
        val settings = projectDir.resolve("settings.gradle.kts")
        if (platform) {
            Files.writeString(settings, Files.readString(settings).replace("\"e\")", "\"e\", \"p\")"))
            ImpactFixture.file(projectDir, "p/build.gradle.kts", "plugins {\n    `java-platform`\n}\n")
            appendTo("c/build.gradle.kts", "\ndependencies { implementation(platform(project(\":p\"))) }\n")
        }
        if (relocatedChild) {
            // :b:child lives outside b/ and inherits what b/build.gradle.kts sets. Its script names no other project:
            // a script below the module that names its parent, even to read it, ends the narrowing.
            appendTo("settings.gradle.kts", "include(\"b:child\")\nproject(\":b:child\").projectDir = file(\"relocated/child\")\n")
            appendTo("b/build.gradle.kts", "\nextra[\"flag\"] = \"1\"\n")
            ImpactFixture.file(projectDir, "relocated/child/build.gradle.kts", Files.readString(projectDir.resolve("a/build.gradle.kts")))
            ImpactFixture.file(
                projectDir, "relocated/child/src/test/java/child/ChildTest.java",
                "package child;\n\nimport org.junit.jupiter.api.Test;\n\nclass ChildTest {\n    @Test\n    void runs() { System.getProperty(\"flag\"); }\n}\n",
            )
        }
        if (broadIn != null) {
            val script = projectDir.resolve("$broadIn/build.gradle.kts")
            Files.writeString(script, Files.readString(script) + "\ntestImpact { broadRules.add(\"build-logic\") }\n")
        }
        GitFixture.init(projectDir)
        val primed = listOf("a", "b", "c", "k", "e") + listOfNotNull("relocated/child".takeIf { relocatedChild })
        primed.forEach { FallbackFixture.primeHistory(projectDir, it) }
    }

    private fun appendTo(path: String, text: String) {
        val file = projectDir.resolve(path)
        Files.writeString(file, Files.readString(file) + text)
    }

    private fun ran(module: String, className: String) = FallbackFixture.ran(projectDir.resolve(module), className)

    @Test
    fun `a module script runs the tasks that read the module and no other`() {
        modules()
        appendTo("b/build.gradle.kts", "\ntasks.test { systemProperty(\"edited\", \"1\") }\n")

        val result = build("test", "--continue")

        assertContains(result.output, "full: build-logic")
        assertTrue(ran("b", "b.UtilTest"), result.output)
        assertTrue(ran("e", "e.UtilUserTest"), result.output)
        assertFalse(ran("a", "a.CoreTest"), result.output)
        assertFalse(ran("c", "c.CoreUserTest\$Inner"), result.output)
        assertFalse(ran("k", "k.CallerTest"), result.output)
    }

    @Test
    fun `a module script reaches a child project that lies outside the module directory`() {
        modules(relocatedChild = true)
        appendTo("b/build.gradle.kts", "\nextra[\"flag\"] = \"2\"\n")

        val result = build("test", "--continue")

        assertContains(result.output, "full: build-logic")
        assertTrue(ran("relocated/child", "child.ChildTest"), result.output)
        assertTrue(ran("b", "b.UtilTest"), result.output)
        assertFalse(ran("a", "a.CoreTest"), result.output)
        assertFalse(ran("k", "k.CallerTest"), result.output)
    }

    @Test
    fun `a platform module with no source of its own reaches the module that resolves it`() {
        modules(platform = true)
        appendTo("p/build.gradle.kts", "\nval edited = 1\n")

        val result = build("test", "--continue")

        assertContains(result.output, "full: build-logic")
        assertTrue(ran("c", "c.CoreUserTest\$Inner"), result.output)
        assertFalse(ran("b", "b.UtilTest"), result.output)
        assertFalse(ran("k", "k.CallerTest"), result.output)
    }

    @Test
    fun `a module script reaches a task that depends on a task of the module`() {
        modules(scriptOfA = "tasks.test { dependsOn(\":b:jar\") }")
        appendTo("b/build.gradle.kts", "\ntasks.jar { manifest { attributes(\"Edited\" to \"1\") } }\n")

        val result = build("test", "--continue")

        assertContains(result.output, "full: build-logic")
        assertTrue(ran("a", "a.CoreTest"), result.output)
        assertTrue(ran("b", "b.UtilTest"), result.output)
        assertFalse(ran("k", "k.CallerTest"), result.output)
    }

    @Test
    fun `a module script reaches a depended task and no other without the configuration cache`() {
        modules(scriptOfA = "tasks.test { dependsOn(\":b:jar\") }")
        appendTo("b/build.gradle.kts", "\ntasks.jar { manifest { attributes(\"Edited\" to \"1\") } }\n")

        val result = FallbackFixture.build(projectDir, "test", "--continue", configurationCache = false)

        assertContains(result.output, "full: build-logic")
        assertTrue(ran("a", "a.CoreTest"), result.output)
        assertTrue(ran("b", "b.UtilTest"), result.output)
        assertTrue(ran("e", "e.UtilUserTest"), result.output)
        assertFalse(ran("c", "c.CoreUserTest\$Inner"), result.output)
        assertFalse(ran("k", "k.CallerTest"), result.output)
    }

    private fun assertEveryTaskRan(output: String) {
        assertTrue(ran("a", "a.CoreTest"), output)
        assertTrue(ran("b", "b.UtilTest"), output)
        assertTrue(ran("c", "c.CoreUserTest\$Inner"), output)
        assertTrue(ran("k", "k.CallerTest"), output)
        assertTrue(ran("e", "e.UtilUserTest"), output)
    }

    @Test
    fun `a module script runs every task once the script of a project reads the model of another`() {
        modules(scriptOfA = "tasks.test { systemProperty(\"v\", project(\":b\").version.toString()) }")
        appendTo("e/build.gradle.kts", "\nversion = \"2\"\n")

        val result = build("test", "--continue")

        assertContains(result.output, "full: build-logic")
        assertEveryTaskRan(result.output)
    }

    @Test
    fun `a module script runs every task once the root script walks the projects for their values`() {
        modules(rootScript = "val names = subprojects.map { it.name }")
        appendTo("b/build.gradle.kts", "\ntasks.test { systemProperty(\"edited\", \"1\") }\n")

        val result = build("test", "--continue")

        assertEveryTaskRan(result.output)
    }

    @Test
    fun `a module script that sets a system property another project reads runs every task`() {
        modules(scriptOfA = "tasks.test { systemProperty(\"mode\", System.getProperty(\"shared.mode\", \"none\")) }")
        appendTo("b/build.gradle.kts", "\nSystem.setProperty(\"shared.mode\", \"x\")\n")

        val result = build("test", "--continue")

        assertEveryTaskRan(result.output)
    }

    @Test
    fun `a module property file runs every task once the unchanged script of the module writes into the root`() {
        modules(scriptOfA = "rootProject.extra[\"shared\"] = property(\"mode\").toString()", files = mapOf("a/gradle.properties" to "mode=x\n"))
        appendTo("a/gradle.properties", "mode=y\n")

        val result = build("test", "--continue")

        assertEveryTaskRan(result.output)
    }

    @Test
    fun `a module property file runs every task once the script of another project reads it by path`() {
        modules(
            scriptOfB = "tasks.test { systemProperty(\"mode\", file(\"../a/gradle.properties\").readText()) }",
            files = mapOf("a/gradle.properties" to "mode=x\n"),
        )
        appendTo("a/gradle.properties", "mode=y\n")

        val result = build("test", "--continue")

        assertEveryTaskRan(result.output)
    }

    @Test
    fun `a module property file runs the tasks that read the module and no other`() {
        modules(files = mapOf("a/gradle.properties" to "mode=x\n"))
        appendTo("a/gradle.properties", "mode=y\n")

        val result = build("test", "--continue")

        assertContains(result.output, "full: build-logic")
        assertTrue(ran("a", "a.CoreTest"), result.output)
        assertTrue(ran("c", "c.CoreUserTest\$Inner"), result.output)
        assertFalse(ran("b", "b.UtilTest"), result.output)
        assertFalse(ran("e", "e.UtilUserTest"), result.output)
    }

    @Test
    fun `a build script of a test fixture in no project directory runs every task`() {
        val fixture = "b/src/test/resources/projects/foo/build.gradle.kts"
        modules(files = mapOf(fixture to "plugins {\n    java\n}\n"))
        appendTo(fixture, "\nversion = \"2\"\n")

        val result = build("test", "--continue")

        assertContains(result.output, "full: build-logic")
        assertEveryTaskRan(result.output)
    }

    @Test
    fun `a module script runs every task with isolated projects on`() {
        modules()
        appendTo("b/build.gradle.kts", "\ntasks.test { systemProperty(\"edited\", \"1\") }\n")

        val result = build("test", "--continue", "-Dorg.gradle.unsafe.isolated-projects=true")

        assertFalse(result.output.contains("gg.aquatic.testimpact"), result.output)
        assertEveryTaskRan(result.output)
    }

    private val quietPlugin = "package conv;\n\nimport org.gradle.api.Plugin;\nimport org.gradle.api.Project;\n\n" +
        "public class Conv implements Plugin<Project> {\n    public void apply(Project target) {\n        target.getLogger().info(\"conv\");\n    }\n}\n"

    private val buildLogic = mapOf(
        "buildSrc/build.gradle.kts" to "plugins {\n    java\n}\n\ndependencies { implementation(gradleApi()) }\n",
        "buildSrc/src/main/java/conv/Conv.java" to quietPlugin,
        "gradle/shared.gradle.kts" to "tasks.withType<Test>().configureEach { systemProperty(\"shared\", \"1\") }\n",
    )

    @Test
    fun `build logic that stays in its project keeps the narrowing and build logic that reads other projects ends it`() {
        modules(rootScript = "subprojects {\n    apply(from = \"\$rootDir/gradle/shared.gradle.kts\")\n}", files = buildLogic)
        appendTo("b/build.gradle.kts", "\ntasks.test { systemProperty(\"edited\", \"1\") }\n")

        val narrowed = build("test", "--continue")

        assertContains(narrowed.output, "full: build-logic")
        assertTrue(ran("b", "b.UtilTest"), narrowed.output)
        assertTrue(ran("e", "e.UtilUserTest"), narrowed.output)
        assertFalse(ran("a", "a.CoreTest"), narrowed.output)
        assertFalse(ran("k", "k.CallerTest"), narrowed.output)

        ImpactFixture.file(
            projectDir, "buildSrc/src/main/java/conv/Conv.java",
            quietPlugin.replace("target.getLogger().info(\"conv\");", "target.getLogger().info(\"conv \" + target.getRootProject().getAllprojects().size());"),
        )
        GitFixture.commitAll(projectDir, "a convention plugin that reads every project")
        appendTo("b/build.gradle.kts", "\ntasks.test { systemProperty(\"again\", \"1\") }\n")

        val wide = build("test", "--continue")

        assertEveryTaskRan(wide.output)
    }

    @Test
    fun `a module script runs every task once a script applies one from outside the build logic`() {
        modules(scriptOfA = "apply(from = \"local.gradle.kts\")", files = mapOf("a/local.gradle.kts" to "version = \"1\"\n"))
        appendTo("b/build.gradle.kts", "\ntasks.test { systemProperty(\"edited\", \"1\") }\n")

        val result = build("test", "--continue")

        assertEveryTaskRan(result.output)
    }

    @Test
    fun `a module script that names other projects runs every task`() {
        modules()
        appendTo("b/build.gradle.kts", "\nallprojects { }\n")

        build("test", "--continue")

        assertTrue(ran("b", "b.UtilTest"))
        assertTrue(ran("a", "a.CoreTest"))
        assertTrue(ran("k", "k.CallerTest"))
    }

    @Test
    fun `broadRules build-logic restores the full run of the task that sets it`() {
        modules(broadIn = "a")
        appendTo("b/build.gradle.kts", "\ntasks.test { systemProperty(\"edited\", \"1\") }\n")

        build("test", "--continue")

        assertTrue(ran("a", "a.CoreTest"))
        assertTrue(ran("b", "b.UtilTest"))
        assertFalse(ran("k", "k.CallerTest"))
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
