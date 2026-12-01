package gg.aquatic.testimpact.gradle

import gg.aquatic.testimpact.fallback.FallbackFixture
import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import javax.tools.ToolProvider
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A `compileOnly` and `testImplementation` file dependency whose jars a task lists and a value source reads (the way
 * Waves compiles against a downloaded server). A value source is read once per build, so a selection task that
 * resolves the classpath while the task graph is built, or while the configuration cache entry is stored, freezes it
 * empty before the listing exists and the compile fails. On a cold build directory the compile must see the listed
 * classes.
 */
class LazyClasspathFunctionalTest {

    @TempDir
    lateinit var projectDir: Path

    @Test
    fun `a lazily listed compileOnly dependency compiles on a cold build`() {
        val result = coldBuild(configurationCache = false)

        assertSelected(result)
    }

    @Test
    fun `a lazily listed compileOnly dependency compiles on a cold build with the configuration cache`() {
        val result = coldBuild(configurationCache = true)

        assertSelected(result)
        assertContains(result.output, "Configuration cache entry stored")
    }

    private fun assertSelected(result: BuildResult) {
        assertEquals(TaskOutcome.SUCCESS, result.task(":compileJava")?.outcome, result.output)
        assertEquals(TaskOutcome.SUCCESS, result.task(":test")?.outcome, result.output)
        assertContains(result.output, "TestImpact :test: changed 1, selected 1 of 3 test classes")
        assertTrue(Files.exists(projectDir.resolve("build/test-results/test/TEST-app.LevelTest.xml")))
        assertTrue(Files.notExists(projectDir.resolve("build/test-results/test/TEST-app.OtherTest.xml")))
    }

    private fun coldBuild(configurationCache: Boolean): BuildResult {
        writeFixture()
        GitFixture.init(projectDir)
        FallbackFixture.primeHistory(projectDir)
        ImpactFixture.file(projectDir, "src/main/java/app/Level.java", level(1))
        check(Files.notExists(projectDir.resolve("build/server/classpath.txt")))
        return GradleRunner.create()
            .withProjectDir(projectDir.toFile())
            .withPluginClasspath()
            .withArguments(
                "test",
                if (configurationCache) "--configuration-cache" else "--no-configuration-cache",
                "--warning-mode=fail", "--no-watch-fs", "--stacktrace",
            )
            .forwardOutput()
            .build()
    }

    private fun writeFixture() {
        val server = """
            val serverListing = layout.buildDirectory.file("server/classpath.txt")
            val prepareServer = tasks.register<fixture.PrepareServer>("prepareServer") {
                serverDir.set(layout.projectDirectory.dir("server-cache").asFile.absolutePath)
                listing.set(serverListing)
            }
            val listedJars = providers.of(fixture.ListedJars::class.java) { parameters.listing.set(serverListing) }
            val serverJars = files(listedJars).builtBy(prepareServer)
            dependencies {
                compileOnly(serverJars)
                testImplementation(serverJars)
            }
        """.trimIndent()
        ImpactFixture.singleModule(projectDir, extra = server)
        ImpactFixture.file(projectDir, "buildSrc/build.gradle.kts", "plugins { java }\n")
        ImpactFixture.file(projectDir, "buildSrc/src/main/java/fixture/ListedJars.java", LISTED_JARS)
        ImpactFixture.file(projectDir, "buildSrc/src/main/java/fixture/PrepareServer.java", PREPARE_SERVER)
        ImpactFixture.file(projectDir, "src/main/java/app/Level.java", level(0))
        val levelTest = ImpactFixture.test("LevelTest", "new Level().level();")
        ImpactFixture.file(projectDir, "src/test/java/app/LevelTest.java", levelTest)
        compileServer()
    }

    /** The "downloaded" server: classes outside the build directory, compiled here so the build never compiles them. */
    private fun compileServer() {
        ImpactFixture.file(projectDir, "server-src/server/Api.java", API)
        val source = projectDir.resolve("server-src/server/Api.java")
        val out = Files.createDirectories(projectDir.resolve("server-cache"))
        val compiler = checkNotNull(ToolProvider.getSystemJavaCompiler()) { "the functional tests need a JDK" }
        val exit = compiler.run(null, null, null, "-d", out.toString(), source.toString())
        check(exit == 0) { "could not compile $source" }
    }

    private fun level(offset: Int): String =
        "package app;\n\npublic class Level {\n    public int level() { return server.Api.level() + $offset; }\n}\n"

    private companion object {
        const val API = "package server;\n\npublic final class Api {\n    public static int level() { return 7; }\n}\n"

        val LISTED_JARS = """
            package fixture;

            import java.io.File;
            import java.io.IOException;
            import java.io.UncheckedIOException;
            import java.nio.file.Files;
            import java.util.List;
            import java.util.stream.Collectors;
            import org.gradle.api.file.RegularFileProperty;
            import org.gradle.api.provider.ValueSource;
            import org.gradle.api.provider.ValueSourceParameters;

            public abstract class ListedJars implements ValueSource<List<File>, ListedJars.Params> {
                public interface Params extends ValueSourceParameters {
                    RegularFileProperty getListing();
                }

                @Override
                public List<File> obtain() {
                    File listing = getParameters().getListing().get().getAsFile();
                    if (!listing.isFile()) return List.of();
                    try {
                        return Files.readAllLines(listing.toPath()).stream()
                            .filter(line -> !line.isBlank()).map(File::new).collect(Collectors.toList());
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                }
            }
        """.trimIndent() + "\n"

        val PREPARE_SERVER = """
            package fixture;

            import java.io.IOException;
            import java.nio.file.Files;
            import java.nio.file.Path;
            import org.gradle.api.DefaultTask;
            import org.gradle.api.file.RegularFileProperty;
            import org.gradle.api.provider.Property;
            import org.gradle.api.tasks.Input;
            import org.gradle.api.tasks.OutputFile;
            import org.gradle.api.tasks.TaskAction;

            public abstract class PrepareServer extends DefaultTask {
                @Input
                public abstract Property<String> getServerDir();

                @OutputFile
                public abstract RegularFileProperty getListing();

                @TaskAction
                public void prepare() throws IOException {
                    Path listing = getListing().get().getAsFile().toPath();
                    Files.createDirectories(listing.getParent());
                    Files.writeString(listing, getServerDir().get() + "\n");
                }
            }
        """.trimIndent() + "\n"
    }
}
