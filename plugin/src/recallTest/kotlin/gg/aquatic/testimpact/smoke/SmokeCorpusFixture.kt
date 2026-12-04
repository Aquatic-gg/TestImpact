package gg.aquatic.testimpact.smoke

import gg.aquatic.testimpact.recall.Workspace
import groovy.json.JsonSlurper
import java.nio.file.Files
import java.nio.file.Path
import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.GradleRunner

/**
 * The smoke corpus as a committed throw-away work tree, built through TestKit with the plugin under test. A run asks the
 * `harness` project for its smoke reach report and its smoke test; the `dyn` variant boots the plugin that loads a class
 * by a computed name. One TestKit directory serves every run so the daemon stays warm.
 */
internal class SmokeCorpusFixture private constructor(private val workspace: Workspace, private val kit: Path) : AutoCloseable {
    val root: Path get() = workspace.root

    override fun close() = workspace.close()

    /** `testImpactSmokeReach` and `smokeTest` of the harness for [variant], plus [extra] Gradle arguments; fails the test on a red build. */
    fun run(variant: String, vararg extra: String): BuildResult = GradleRunner.create()
        .withProjectDir(root.toFile())
        .withTestKitDir(kit.toFile())
        .withPluginClasspath()
        .withArguments(listOf(":harness:testImpactSmokeReach", ":harness:smokeTest", "-Psmoke.variant=$variant", "--console=plain", "--stacktrace") + extra)
        .forwardOutput()
        .build()

    /** [tasks] for [variant] with [extra] Gradle arguments; a red build is returned, never thrown, and its output stays in the result. */
    fun execute(variant: String, tasks: List<String>, vararg extra: String): BuildResult = GradleRunner.create()
        .withProjectDir(root.toFile())
        .withTestKitDir(kit.toFile())
        .withPluginClasspath()
        .withArguments(tasks + listOf("-Psmoke.variant=$variant", "--console=plain") + extra)
        .run()

    /** The class names the last smoke run loaded from the plugin jar. */
    fun loaded(): Set<String> = Files.readAllLines(root.resolve("harness/build/smoke-loaded.txt")).filter { it.isNotBlank() }.toSet()

    /** The report of the last `testImpactSmokeReach`. */
    fun report(): Map<String, Any?> {
        @Suppress("UNCHECKED_CAST")
        return JsonSlurper().parseText(Files.readString(root.resolve("harness/build/reports/testimpact/smoke-reach.json"))) as Map<String, Any?>
    }

    companion object {
        private val base: Path = Path.of("build", "tmp", "smoke-corpus-test").toAbsolutePath()

        fun open(seed: Long = 20260101L): SmokeCorpusFixture {
            val corpus = Path.of(checkNotNull(System.getProperty("testimpact.smokeCorpus")) { "the test task must pass testimpact.smokeCorpus" })
            val tokens = mapOf(
                "KOTLIN_VERSION" to checkNotNull(System.getProperty("testimpact.kotlinVersion")) { "the test task must pass testimpact.kotlinVersion" },
                "JUNIT_VERSION" to checkNotNull(System.getProperty("testimpact.junitVersion")) { "the test task must pass testimpact.junitVersion" },
            )
            return SmokeCorpusFixture(Workspace.corpus(corpus, base.resolve("work"), seed, tokens), base.resolve("kit"))
        }
    }
}
