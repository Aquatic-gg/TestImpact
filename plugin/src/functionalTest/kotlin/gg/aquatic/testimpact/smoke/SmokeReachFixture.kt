package gg.aquatic.testimpact.smoke

import gg.aquatic.testimpact.gradle.ImpactFixture
import groovy.json.JsonSlurper
import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.GradleRunner
import java.nio.file.Files
import java.nio.file.Path

/** Builds that configure `testImpact.smoke` and read the report `testImpactSmokeReach` writes. */
internal object SmokeReachFixture {
    private val flags = listOf("--configuration-cache", "--warning-mode=fail", "--no-watch-fs", "--stacktrace")

    const val CONFIGURED = "testImpact { smoke { classpath.from(sourceSets.main.get().runtimeClasspath) } }"

    /** One module whose smoke classpath is its production classes: `Calc` and `Other` are loaded, the tests are not. */
    fun configuredModule(root: Path, extra: String = "") {
        ImpactFixture.singleModule(root, extra = "$CONFIGURED\n$extra")
    }

    fun run(root: Path, version: String?, vararg args: String): BuildResult {
        val runner = GradleRunner.create().withProjectDir(root.toFile()).withPluginClasspath()
        val pinned = if (version == null) runner else runner.withGradleVersion(version)
        return pinned.withArguments(args.toList() + flags).forwardOutput().build()
    }

    fun reportPath(root: Path, module: String = ""): Path =
        (if (module.isEmpty()) root else root.resolve(module)).resolve("build/reports/testimpact/smoke-reach.json")

    fun json(root: Path, module: String = ""): Map<String, Any?> {
        @Suppress("UNCHECKED_CAST")
        return JsonSlurper().parseText(Files.readString(reportPath(root, module))) as Map<String, Any?>
    }
}
