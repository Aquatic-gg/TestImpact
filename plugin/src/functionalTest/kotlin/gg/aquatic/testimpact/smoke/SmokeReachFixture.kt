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

    /**
     * One module whose smoke classpath is a plugin jar: a loader class and its descriptor in the outer jar, the production
     * classes (`Calc` the entrypoint, `Other` unreached) in the jar nested at the Waves entry.
     */
    fun nestedModule(root: Path, entrypoint: String = "app.Calc") {
        ImpactFixture.singleModule(
            root,
            extra = """
                val loader = sourceSets.create("loader")

                val implementationJar = tasks.register<Jar>("implementationJar") {
                    from(sourceSets.main.get().output)
                    archiveFileName.set("implementation.jar")
                    destinationDirectory.set(layout.buildDirectory.dir("nested"))
                    isPreserveFileTimestamps = false
                    isReproducibleFileOrder = true
                }

                val pluginJar = tasks.register<Jar>("pluginJar") {
                    from(loader.output)
                    from(implementationJar) { into("META-INF/waves") }
                    archiveFileName.set("plugin.jar")
                    destinationDirectory.set(layout.buildDirectory.dir("nested"))
                    isPreserveFileTimestamps = false
                    isReproducibleFileOrder = true
                }

                testImpact { smoke { classpath.from(pluginJar) } }
            """.trimIndent(),
        )
        ImpactFixture.file(root, "src/loader/resources/plugin.yml", "name: Nested\nversion: 1.0\nmain: loader.Loader\n")
        ImpactFixture.file(root, "src/loader/resources/META-INF/waves/loader-manifest.txt", "waves-loader-manifest 1\nentrypoint $entrypoint\n")
        ImpactFixture.file(
            root, "src/loader/java/loader/Loader.java",
            "package loader;\n\npublic class Loader {\n    public Object enable(String name) throws Exception {\n" +
                "        return Class.forName(name).getDeclaredConstructor().newInstance();\n    }\n}\n",
        )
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
