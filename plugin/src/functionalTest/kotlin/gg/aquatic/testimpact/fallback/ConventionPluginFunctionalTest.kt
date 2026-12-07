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

/**
 * A precompiled convention plugin of an included logic build: the projects that apply it, and the projects that consume
 * their output, run in full; the others are selected as if the plugin had not changed.
 */
class ConventionPluginFunctionalTest {

    @TempDir
    lateinit var projectDir: Path

    private val script = "build-logic/src/main/groovy/conv.x.gradle"
    private var kitDir: Path? = null

    @Test
    fun `a changed convention plugin runs the appliers and their consumers in full only`() {
        writeFixture()
        change(script, "'on'", "'enabled'")

        val tasks = report()

        assertEquals("full", tasks.getValue(":a:test")["result"])
        assertEquals("full", tasks.getValue(":c:test")["result"])
        assertEquals("selected", tasks.getValue(":b:test")["result"], tasks.getValue(":b:test")["rule"].toString())
    }

    @Test
    fun `a Kotlin DSL convention plugin is judged like a Groovy one`() {
        val kotlinScript = "build-logic/src/main/kotlin/conv.k.gradle.kts"
        writeFixture {
            Files.delete(projectDir.resolve("build-logic/build.gradle"))
            Files.delete(projectDir.resolve("build-logic/settings.gradle"))
            Files.delete(projectDir.resolve(script))
            Files.delete(projectDir.resolve("build-logic/src/main/groovy/conv.outer.gradle"))
            ImpactFixture.file(projectDir, ".gitignore", ".gradle/\nbuild/\n.kotlin/\n")
            ImpactFixture.file(projectDir, "build-logic/settings.gradle.kts", "rootProject.name = \"build-logic\"\n")
            ImpactFixture.file(projectDir, "build-logic/build.gradle.kts", "plugins { `kotlin-dsl` }\n\nrepositories { mavenCentral() }\n")
            ImpactFixture.file(
                projectDir, kotlinScript,
                "tasks.withType<Test>().configureEach { systemProperty(\"conv.flag\", \"on\") }\n",
            )
            ImpactFixture.file(projectDir, "a/build.gradle.kts", module("id(\"conv.k\")"))
        }
        change(kotlinScript, "\"on\"", "\"enabled\"")

        val tasks = report()

        assertEquals("full", tasks.getValue(":a:test")["result"])
        assertEquals("full", tasks.getValue(":c:test")["result"])
        assertEquals("selected", tasks.getValue(":b:test")["result"], tasks.getValue(":b:test")["rule"].toString())
    }

    @Test
    fun `a nested Kotlin DSL logic project is narrowed like a top-level one`() {
        val nested = "build-logic/convention/src/main/kotlin/conv.n.gradle.kts"
        writeFixture {
            Files.delete(projectDir.resolve("build-logic/build.gradle"))
            Files.delete(projectDir.resolve("build-logic/settings.gradle"))
            Files.delete(projectDir.resolve(script))
            Files.delete(projectDir.resolve("build-logic/src/main/groovy/conv.outer.gradle"))
            ImpactFixture.file(projectDir, ".gitignore", ".gradle/\nbuild/\n.kotlin/\n")
            ImpactFixture.file(projectDir, "build-logic/settings.gradle.kts", "rootProject.name = \"build-logic\"\ninclude(\"convention\")\n")
            ImpactFixture.file(projectDir, "build-logic/convention/build.gradle.kts", "plugins { `kotlin-dsl` }\n\nrepositories { mavenCentral() }\n")
            ImpactFixture.file(
                projectDir, nested,
                "tasks.withType<Test>().configureEach { systemProperty(\"conv.flag\", \"on\") }\n",
            )
            ImpactFixture.file(projectDir, "a/build.gradle.kts", module("id(\"conv.n\")"))
        }
        change(nested, "\"on\"", "\"enabled\"")

        val tasks = report()

        assertEquals("full", tasks.getValue(":a:test")["result"])
        assertEquals("full", tasks.getValue(":c:test")["result"])
        assertEquals("selected", tasks.getValue(":b:test")["result"], tasks.getValue(":b:test")["rule"].toString())
    }

    @Test
    fun `a Gradle user home inside the repository narrows like an external one`() {
        // The TestKit daemon keeps its files in the home locked on Windows, so @TempDir could not clean this directory up.
        projectDir = Files.createTempDirectory("testimpact-home")
        try {
            writeFixture { ImpactFixture.file(projectDir, ".gitignore", ".gradle/\nbuild/\n.gradle-home/\n") }
            change(script, "'on'", "'enabled'")
            kitDir = projectDir.resolve(".gradle-home")

            val tasks = report()

            assertEquals("full", tasks.getValue(":a:test")["result"])
            assertEquals("full", tasks.getValue(":c:test")["result"])
            assertEquals("selected", tasks.getValue(":b:test")["result"], tasks.getValue(":b:test")["rule"].toString())
        } finally {
            projectDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `the configuration cache gives the same answer`() {
        writeFixture()
        change(script, "'on'", "'enabled'")

        val first = report("--configuration-cache")
        val second = report("--configuration-cache")

        assertEquals(first.mapValues { it.value["result"] }, second.mapValues { it.value["result"] })
        assertEquals("selected", second.getValue(":b:test")["result"])
        assertEquals("full", second.getValue(":a:test")["result"])
    }

    @Test
    fun `a plugin applied through another plugin reaches the projects of the outer one`() {
        writeFixture { ImpactFixture.file(projectDir, "b/build.gradle.kts", module("id(\"conv.outer\")")) }
        change(script, "'on'", "'enabled'")

        val tasks = report()

        assertEquals("full", tasks.getValue(":b:test")["result"])
    }

    @Test
    fun `a plugin that reaches into other projects keeps every task full`() {
        writeFixture {
            ImpactFixture.file(projectDir, script, "allprojects { tasks.withType(Test).configureEach { systemProperty 'conv.flag', 'on' } }\n")
        }
        change(script, "'on'", "'enabled'")

        val tasks = report()

        for (path in listOf(":a:test", ":b:test", ":c:test")) assertEquals("full", tasks.getValue(path)["result"], path)
    }

    @Test
    fun `a plugin that writes into the extension of a reaching plugin class keeps every task full`() {
        writeFixture {
            ImpactFixture.file(
                projectDir, "build-logic/build.gradle",
                "plugins { id 'groovy-gradle-plugin' }\n\n" +
                    "gradlePlugin { plugins { align { id = 'conv.align'; implementationClass = 'conv.AlignPlugin' } } }\n",
            )
            ImpactFixture.file(
                projectDir, "build-logic/src/main/groovy/conv/AlignPlugin.groovy",
                "package conv\n\nimport org.gradle.api.Plugin\nimport org.gradle.api.Project\n\n" +
                    "class AlignPlugin implements Plugin<Project> {\n    void apply(Project target) {\n" +
                    "        AlignExtension settingsOf = target.extensions.create('align', AlignExtension)\n" +
                    "        target.afterEvaluate {\n            settingsOf.targets.each { target.rootProject.project(it).ext.aligned = true }\n        }\n" +
                    "    }\n}\n",
            )
            ImpactFixture.file(projectDir, "build-logic/src/main/groovy/conv/AlignExtension.groovy", "package conv\n\nclass AlignExtension {\n    List<String> targets = []\n}\n")
            ImpactFixture.file(
                projectDir, script,
                "plugins { id 'conv.align' }\n\ntasks.withType(Test).configureEach { systemProperty 'conv.flag', 'on' }\n\nalign { targets.add(':b') }\n",
            )
        }
        change(script, "'on'", "'enabled'")

        val tasks = report()

        for (path in listOf(":a:test", ":b:test", ":c:test")) assertEquals("full", tasks.getValue(path)["result"], path)
    }

    @Test
    fun `a changed helper source keeps every task full`() {
        writeFixture {
            ImpactFixture.file(projectDir, "build-logic/src/main/groovy/conv/Helper.groovy", "package conv\n\nclass Helper { String value = 'a' }\n")
        }
        change("build-logic/src/main/groovy/conv/Helper.groovy", "'a'", "'b'")

        val tasks = report()

        for (path in listOf(":a:test", ":b:test", ":c:test")) assertEquals("full", tasks.getValue(path)["result"], path)
    }

    @Test
    fun `isolated projects keep every task full`() {
        writeFixture()
        change(script, "'on'", "'enabled'")

        val tasks = report("-Dorg.gradle.unsafe.isolated-projects=true")

        for (path in listOf(":a:test", ":b:test", ":c:test")) assertEquals("full", tasks.getValue(path)["result"], path)
    }

    @Test
    fun `an applier's build output declared as a test input keeps that task full`() {
        writeFixture {
            ImpactFixture.file(
                projectDir, "b/build.gradle.kts",
                module("", "tasks.test { inputs.files(project(\":a\").layout.buildDirectory.file(\"extra.txt\")) }"),
            )
        }
        change(script, "'on'", "'enabled'")

        val plain = report()
        val first = report("--configuration-cache")
        val second = report("--configuration-cache")

        for (tasks in listOf(plain, first, second)) {
            assertEquals("full", tasks.getValue(":b:test")["result"], tasks.getValue(":b:test")["rule"].toString())
        }
        assertEquals(first.mapValues { it.value["result"] }, second.mapValues { it.value["result"] })
    }

    @Test
    fun `the broad build-logic rule restores the full run`() {
        writeFixture(extra = "testImpact { broadRules.add(\"build-logic\") }")
        change(script, "'on'", "'enabled'")

        val tasks = report()

        for (path in listOf(":a:test", ":b:test", ":c:test")) assertEquals("full", tasks.getValue(path)["result"], path)
        assertContains(Files.readString(projectDir.resolve("a/build/reports/testimpact/report.json")), "BUILD_LOGIC")
    }

    private fun module(plugins: String, body: String = "", extra: String = ""): String =
        """
        plugins {
            `java-library`
            $plugins
            id("gg.aquatic.testimpact")
        }

        repositories { mavenCentral() }

        testing { suites { named<JvmTestSuite>("test") { useJUnitJupiter("${ImpactFixture.JUPITER}") } } }

        $body
        $extra
        """.trimIndent() + "\n"

    private fun writeFixture(extra: String = "", tweak: () -> Unit = {}) {
        ImpactFixture.file(
            projectDir, "settings.gradle.kts",
            "pluginManagement { includeBuild(\"build-logic\") }\nrootProject.name = \"fixture\"\ninclude(\"a\", \"b\", \"c\")\n",
        )
        ImpactFixture.file(projectDir, ".gitignore", ".gradle/\nbuild/\n")
        ImpactFixture.file(projectDir, "build.gradle.kts", "plugins { id(\"gg.aquatic.testimpact\") apply false }\n")
        ImpactFixture.file(projectDir, "build-logic/settings.gradle", "rootProject.name = 'build-logic'\n")
        ImpactFixture.file(projectDir, "build-logic/build.gradle", "plugins { id 'groovy-gradle-plugin' }\n")
        ImpactFixture.file(projectDir, script, "tasks.withType(Test).configureEach { systemProperty 'conv.flag', 'on' }\n")
        ImpactFixture.file(projectDir, "build-logic/src/main/groovy/conv.outer.gradle", "plugins { id 'conv.x' }\n")
        ImpactFixture.file(projectDir, "a/build.gradle.kts", module("id(\"conv.x\")", extra = extra))
        ImpactFixture.file(projectDir, "b/build.gradle.kts", module("", extra = extra))
        ImpactFixture.file(projectDir, "c/build.gradle.kts", module("", "dependencies { implementation(project(\":a\")) }", extra))
        ImpactFixture.file(projectDir, "a/src/main/java/a/Core.java", ImpactFixture.core(1))
        ImpactFixture.file(projectDir, "a/src/test/java/a/CoreTest.java", unitTest("a", "CoreTest", "new Core().value();"))
        ImpactFixture.file(projectDir, "b/src/main/java/b/Util.java", "package b;\n\npublic class Util {\n    public int twice(int v) { return v * 2; }\n}\n")
        ImpactFixture.file(projectDir, "b/src/test/java/b/UtilTest.java", unitTest("b", "UtilTest", "new Util().twice(1);"))
        ImpactFixture.file(
            projectDir, "c/src/main/java/c/CoreUser.java",
            "package c;\n\nimport a.Core;\n\npublic class CoreUser {\n    public int use() { return new Core().value(); }\n}\n",
        )
        ImpactFixture.file(projectDir, "c/src/test/java/c/CoreUserTest.java", unitTest("c", "CoreUserTest", "new CoreUser().use();"))
        tweak()
        GitFixture.init(projectDir)
        listOf("a", "b", "c").forEach { FallbackFixture.primeHistory(projectDir, it) }
    }

    private fun unitTest(pkg: String, name: String, body: String): String =
        "package $pkg;\n\nimport org.junit.jupiter.api.Test;\n\nclass $name {\n    @Test\n    void runs() { $body }\n}\n"

    private fun change(relative: String, from: String, to: String) {
        val file = projectDir.resolve(relative)
        Files.writeString(file, Files.readString(file).replace(from, to))
    }

    @Suppress("UNCHECKED_CAST")
    private fun report(vararg arguments: String): Map<String, Map<String, Any?>> {
        val runner = GradleRunner.create().withProjectDir(projectDir.toFile()).withPluginClasspath()
        kitDir?.let { runner.withTestKitDir(it.toFile()) }
        runner
            .withArguments(listOf("testImpactReport", "--warning-mode=none", "--no-watch-fs", "--stacktrace", "--info") + arguments)
            .forwardOutput().build()
        val tasks = listOf("a", "b", "c").flatMap { module ->
            val json = JsonSlurper().parseText(Files.readString(projectDir.resolve("$module/build/reports/testimpact/report.json")))
            (json as Map<String, Any?>)["tasks"] as List<Map<String, Any?>>
        }
        return tasks.associateBy { it["path"] as String }
    }
}
