package gg.aquatic.testimpact.results

import gg.aquatic.testimpact.gradle.GitFixture
import gg.aquatic.testimpact.gradle.ImpactFixture
import groovy.json.JsonSlurper
import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.GradleRunner
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name

/**
 * A committed module with `CalcTest` and `OtherTest` and the `resultCache` setting on, built through one TestKit directory
 * for every scenario: the result store lives in its Gradle user home, which is what lets a second worktree and a later
 * build find the entries. Each fixture repository gets a root commit of its own, so the scenarios share the store
 * without sharing a repository id.
 *
 * [run] starts every build as the first build of a fresh checkout would: no history marker, no snapshot. That keeps the
 * task on the `first-run` rule, which runs every class unless the cache vouches for it.
 */
internal object ResultCacheFixture {
    val all = setOf("app.CalcTest", "app.OtherTest")

    private val flags = listOf("--configuration-cache", "--warning-mode=fail", "--no-watch-fs", "--stacktrace")

    val testKitDir: Path by lazy {
        Files.createDirectories(Path.of(System.getProperty("user.dir"), "build", "result-cache-testkit"))
    }

    /**
     * Writes the module and its library at [library]; [jvmArg], [exclude] and the library's content are the inputs a
     * scenario changes between builds. [clock] adds `ClockTest`, which reads the clock and is never reusable.
     */
    fun project(
        root: Path,
        library: Path,
        jvmArg: String = "-Dresult.fixture=1",
        exclude: String = "app.Nothing1",
        clock: Boolean = false,
        incremental: Boolean = false,
        resultCache: Boolean = true,
        production: String? = null,
        fixture: String? = null,
    ) {
        val libraryPath = library.toString().replace('\\', '/')
        val settings = buildString {
            if (resultCache) append("testImpact { resultCache.set(true) }\n")
            if (incremental) append("testImpact { incremental.set(true) }\n")
        }
        val plugins = "id(\"gg.aquatic.testimpact\")" + if (fixture != null) "\n    `java-test-fixtures`" else ""
        ImpactFixture.singleModule(
            root,
            pluginLine = plugins,
            extra = settings +
                "tasks.withType<Test>().configureEach {\n" +
                "    jvmArgs(\"$jvmArg\")\n" +
                "    filter { excludeTestsMatching(\"$exclude\") }\n" +
                "}\n" +
                "dependencies { testRuntimeOnly(files(\"$libraryPath\")) }\n",
        )
        other(root, "other")
        ImpactFixture.file(
            root, "src/test/java/app/OtherTest.java",
            ImpactFixture.test("OtherTest", "org.junit.jupiter.api.Assertions.assertTrue(new Other().name().startsWith(\"other\"));"),
        )
        if (clock) {
            ImpactFixture.file(root, "src/test/java/app/ClockTest.java", ImpactFixture.test("ClockTest", "System.currentTimeMillis();"))
        }
        if (production != null) {
            ImpactFixture.file(
                root, "src/main/java/app/Stamp.java",
                "package app;\n\npublic class Stamp {\n    public long stamp() { return $production; }\n}\n",
            )
            ImpactFixture.file(root, "src/test/java/app/StampTest.java", ImpactFixture.test("StampTest", "new Stamp().stamp();"))
        }
        if (fixture != null) {
            ImpactFixture.file(
                root, "src/testFixtures/java/app/Helper.java",
                "package app;\n\npublic class Helper {\n    public long stamp() { return $fixture; }\n}\n",
            )
            ImpactFixture.file(root, "src/test/java/app/HelperTest.java", ImpactFixture.test("HelperTest", "new Helper().stamp();"))
        }
    }

    const val STAMP_TEST = "app.StampTest"

    const val HELPER_TEST = "app.HelperTest"

    /** A repository whose root commit no other fixture shares. */
    fun commit(root: Path) {
        GitFixture.git(root, "init", "-q", "-b", "main")
        GitFixture.commitAll(root, "initial ${UUID.randomUUID()}")
    }

    /** `Other` returning [name]; one that does not start with `other` fails `OtherTest`. */
    fun other(root: Path, name: String) = ImpactFixture.file(
        root, "src/main/java/app/Other.java",
        "package app;\n\npublic class Other {\n    public String name() { return \"$name\"; }\n}\n",
    )

    /** A jar whose content depends on [version]. */
    fun library(path: Path, version: Int) {
        JarOutputStream(Files.newOutputStream(path)).use { jar ->
            jar.putNextEntry(JarEntry("fixture/version.txt"))
            jar.write("version $version\n".toByteArray(Charsets.UTF_8))
            jar.closeEntry()
        }
    }

    /** Runs `test` from a fresh checkout's state; [args] follow the task. */
    fun run(root: Path, vararg args: String): BuildResult {
        fresh(root)
        return runner(root, listOf("cleanTest", "test") + args).build()
    }

    /** [run] in a build whose process environment is this one plus [variable] set to [value]. */
    fun runWithEnvironment(root: Path, variable: String, value: String, vararg args: String): BuildResult {
        fresh(root)
        return runner(root, listOf("cleanTest", "test") + args).withEnvironment(System.getenv() + (variable to value)).build()
    }

    fun runAndFail(root: Path, vararg args: String): BuildResult {
        fresh(root)
        return runner(root, listOf("cleanTest", "test") + args).buildAndFail()
    }

    /** A build that keeps what earlier builds left in the project. */
    fun build(root: Path, vararg args: String): BuildResult = runner(root, args.toList()).build()

    /** The test classes whose result file the last run left. */
    fun ran(root: Path): Set<String> {
        val dir = root.resolve("build/test-results/test")
        if (!Files.exists(dir)) return emptySet()
        return dir.listDirectoryEntries("TEST-*.xml").map { it.name.removePrefix("TEST-").removeSuffix(".xml") }.toSet()
    }

    fun historyMarker(root: Path): Path = root.resolve("build/testimpact/history/test.properties")

    fun snapshot(root: Path): Path = root.resolve("build/testimpact/incremental/test.snapshot")

    /** The include list the Test task read in the last build. */
    fun selection(root: Path): String = Files.readString(root.resolve("build/testimpact/selection/test.sel"))

    /** What `testImpactReport` says about the result cache of `:test`; null when the report has no such section. */
    @Suppress("UNCHECKED_CAST")
    fun reportCache(root: Path, vararg args: String): Map<String, Any?>? {
        fresh(root)
        build(root, "testImpactReport", *args)
        val report = JsonSlurper().parseText(Files.readString(root.resolve("build/reports/testimpact/report.json"))) as Map<String, Any?>
        val task = (report["tasks"] as List<Map<String, Any?>>).single { it["path"] == ":test" }
        return task["resultCache"] as Map<String, Any?>?
    }

    /** The green entries the store holds for the repository around [root]. */
    fun greenEntries(root: Path): List<Path> {
        val repository = checkNotNull(RepositoryId.of(root)) { "the fixture repository has no id" }
        val green = testKitDir.resolve("caches/testimpact/results/v1").resolve(repository).resolve("g")
        if (!Files.isDirectory(green)) return emptyList()
        return Files.walk(green).use { paths -> paths.filter(Files::isRegularFile).sorted().toList() }
    }

    /** The state of a checkout that never ran: no history, no snapshot, and no baseline of an earlier checkout to start from. */
    private fun fresh(root: Path) {
        val directories = listOf(
            root.resolve("build/testimpact/history"),
            root.resolve("build/testimpact/incremental"),
            testKitDir.resolve("caches/testimpact/baseline"),
        )
        for (dir in directories) {
            if (Files.exists(dir)) Files.walk(dir).use { paths -> paths.sorted(Comparator.reverseOrder()).forEach(Files::delete) }
        }
    }

    private fun runner(root: Path, args: List<String>): GradleRunner =
        GradleRunner.create().withProjectDir(root.toFile()).withPluginClasspath().withTestKitDir(testKitDir.toFile())
            .withArguments(args + flags).forwardOutput()
}
