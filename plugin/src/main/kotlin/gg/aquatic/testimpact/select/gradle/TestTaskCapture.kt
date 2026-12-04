package gg.aquatic.testimpact.select.gradle

import gg.aquatic.testimpact.select.TestFrameworkKind
import gg.aquatic.testimpact.select.TestTaskInput
import gg.aquatic.testimpact.select.gradle.internal.ClasspathPartition
import gg.aquatic.testimpact.select.gradle.internal.ServiceFiles
import gg.aquatic.testimpact.select.internal.EngineCatalog
import org.gradle.api.artifacts.ConfigurationContainer
import org.gradle.api.artifacts.component.ComponentIdentifier
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.component.ProjectComponentIdentifier
import org.gradle.api.file.FileCollection
import org.gradle.api.model.ObjectFactory
import org.gradle.api.provider.Provider
import org.gradle.api.provider.ProviderFactory
import org.gradle.api.tasks.SourceSet
import org.gradle.api.tasks.SourceSetContainer
import org.gradle.api.tasks.testing.Test
import org.gradle.api.tasks.testing.junit.JUnitOptions
import org.gradle.api.tasks.testing.junitplatform.JUnitPlatformOptions
import org.gradle.api.tasks.testing.testng.TestNGOptions
import java.io.File
import java.io.IOException
import java.util.concurrent.Callable

/**
 * What the build knows about one test task, captured at configuration time. The framework, the test class
 * directories and the classpath are lazy file collections that read the task when resolved: `useJUnitPlatform()`,
 * `classpath += ...` or a new `testClassesDirs` may come after the capture. The capture holds no project or task
 * field, so it is a configuration cache value: with the configuration cache the dependency graphs behind each source
 * set's views are resolved at store time but no file is read; files are read only in [resolve], at execution. A file
 * read earlier would see a file a task produces (a listing read by a value source) before that task ran.
 *
 * Threading: nothing here touches shared state. [resolve] reads files and archives, so call it at execution time.
 */
internal class TestTaskCapture private constructor(
    val taskPath: String,
    val testClassesDirs: FileCollection,
    val classpath: FileCollection,
    val framework: Provider<TestFrameworkKind>,
    val excludedRoots: Provider<List<File>>,
    private val sourceSets: Provider<List<SourceSetViews>>,
) {

    /**
     * The class directories, the compile-only project outputs and the external module jars of one source set. Nothing
     * here is resolved before [resolve] picks the source sets the task runs against, at execution time.
     */
    internal class SourceSetViews(
        val classesDirs: FileCollection,
        val compileOnlyProjects: FileCollection,
        val externalModules: FileCollection,
    )

    /**
     * Reads the classpath, the engines and the global extension registrations of the task.
     *
     * @throws IOException when a service file or archive cannot be read; the caller treats this as an unknown
     * selection.
     */
    @Throws(IOException::class)
    fun resolve(): TestTaskInput = resolveWithPath().input

    /** The [TestTaskInput] together with the test class directories and classpath files it was read from. */
    internal class Resolved(val input: TestTaskInput, val onPath: Set<File>)

    /**
     * Like [resolve], and also returns the files the test JVM runs against, so a caller needs no second resolution.
     *
     * @throws IOException as [resolve] does.
     */
    @Throws(IOException::class)
    fun resolveWithPath(): Resolved {
        val testFiles = testClassesDirs.files
        val classpathFiles = classpath.files
        val classpathPaths = classpathFiles.map(File::toPath)
        val excluded = excludedRoots.get().map(File::toPath)
        val split = ClasspathPartition.split(testFiles.map(File::toPath), classpathPaths, excluded)
        val everything = split.testRoots + classpathPaths
        val engines = ServiceFiles.read(everything, ENGINE_SERVICE)
        val own = split.testRoots + split.otherRoots
        val globals = EngineCatalog.globalServices.flatMap { ServiceFiles.read(own, it) }.toSet()
        val known = own.toSet()
        val onPath = testFiles + classpathFiles
        val underTest = sourceSets.get().filter { set -> set.classesDirs.files.any { it in onPath } }
        val compileOnlyPaths = underTest.flatMapTo(LinkedHashSet()) { it.compileOnlyProjects.files }.map(File::toPath)
        val compileOnly = ClasspathPartition.split(emptyList(), compileOnlyPaths, excluded)
            .otherRoots.filter { it !in known }
        val external = underTest.flatMapTo(HashSet()) { set ->
            set.externalModules.files.map { it.toPath().toAbsolutePath().normalize() }
        }
        val others = split.otherRoots + compileOnly
        val input = TestTaskInput(
            taskPath,
            split.testRoots,
            others,
            framework.get(),
            engines,
            globals,
            external,
            ClasspathPartition.fixtureRoots(others, external),
        )
        return Resolved(input, onPath)
    }

    companion object {
        private const val ENGINE_SERVICE = "org.junit.platform.engine.TestEngine"

        fun of(test: Test, providers: ProviderFactory, objects: ObjectFactory, gradleUserHome: File): TestTaskCapture {
            val framework = providers.provider { test.options }.map { options ->
                when (options) {
                    is JUnitPlatformOptions -> TestFrameworkKind.JUNIT_PLATFORM
                    is JUnitOptions -> TestFrameworkKind.JUNIT4
                    is TestNGOptions -> TestFrameworkKind.TESTNG
                    else -> TestFrameworkKind.OTHER
                }
            }
            val mavenLocal = providers.systemProperty("maven.repo.local").map { File(it) }
                .orElse(providers.systemProperty("user.home").map { File(it, ".m2/repository") })
            val excluded = mavenLocal.map { listOf(gradleUserHome, it) }.orElse(listOf(gradleUserHome))
            val testClassesDirs = objects.fileCollection().from(Callable { test.testClassesDirs })
            val classpath = objects.fileCollection().from(Callable { test.classpath })
            val sourceSets = test.project.extensions.findByType(SourceSetContainer::class.java)
            val configurations = test.project.configurations
            val views = providers.provider { sourceSets?.mapNotNull { views(it, configurations) }.orEmpty() }
            return TestTaskCapture(test.path, testClassesDirs, classpath, framework, excluded, views)
        }

        /**
         * The lazy views of one source set, null without its classpath configurations. The external modules are the
         * jars of resolved external modules on its runtime classpath. The compile-only projects are the project outputs
         * it compiles against but does not run against (`compileOnly` project dependencies): their constants and inline
         * bodies are copied into the users at compile time, so the classes must be in the graph although the test JVM
         * never loads them. A project the runtime classpath holds as well is left out: the classpath carries it.
         * No task depends on these views: the compile task of the source set builds what its compile classpath holds.
         */
        private fun views(set: SourceSet, configurations: ConfigurationContainer): SourceSetViews? {
            val runtime = configurations.findByName(set.runtimeClasspathConfigurationName) ?: return null
            val compile = configurations.findByName(set.compileClasspathConfigurationName) ?: return null
            val onRuntime by lazy {
                runtime.incoming.resolutionResult.allComponents.mapTo(HashSet<ComponentIdentifier>()) { it.id }
            }
            val compileOnlyProjects = compile.incoming.artifactView { view ->
                view.isLenient = true
                view.componentFilter { it is ProjectComponentIdentifier && it !in onRuntime }
            }.files
            val externalModules = runtime.incoming.artifactView { view ->
                view.isLenient = true
                view.componentFilter { it is ModuleComponentIdentifier }
            }.files
            return SourceSetViews(set.output.classesDirs, compileOnlyProjects, externalModules)
        }
    }
}
