package gg.aquatic.testimpact.select.gradle

import gg.aquatic.testimpact.fallback.ModelFacts
import gg.aquatic.testimpact.incremental.ContentHash
import gg.aquatic.testimpact.select.TestFrameworkKind
import gg.aquatic.testimpact.select.TestTaskInput
import gg.aquatic.testimpact.select.gradle.internal.ClasspathPartition
import gg.aquatic.testimpact.select.gradle.internal.ServiceFiles
import gg.aquatic.testimpact.select.internal.EngineCatalog
import org.gradle.api.Task
import org.gradle.api.artifacts.ConfigurationContainer
import org.gradle.api.artifacts.component.ComponentIdentifier
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.component.ProjectComponentIdentifier
import org.gradle.api.configuration.BuildFeatures
import org.gradle.api.file.FileCollection
import org.gradle.api.logging.Logging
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
import java.nio.file.Path
import java.util.TreeSet
import java.util.concurrent.Callable
import javax.inject.Inject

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
    private val closure: Provider<List<String>>,
    private val inputRoots: FileCollection,
    private val configFingerprint: Provider<String>,
    private val repositoryRoot: File,
) {

    /**
     * The class directories, the compile-only project outputs and the external module jars of one source set. Nothing
     * here is resolved before [resolve] picks the source sets the task runs against, at execution time.
     */
    internal class SourceSetViews(
        val classesDirs: FileCollection,
        val compileOnlyProjects: FileCollection,
        val externalModules: FileCollection,
        val runtimeComponents: Provider<List<String>>,
    )

    /**
     * What the Gradle model says about the task, for the rules that must know whether a change of another project's
     * build script can reach it. Null when it cannot be shown: no source set of the task has a runtime classpath, or
     * something could not be read. Never throws. Call it at execution time.
     */
    fun model(): ModelFacts? = try {
        read()?.let {
            ModelFacts(it.components, closure.orNull?.toSet(), it.inputRoots, it.classpathFingerprint, it.configFingerprint)
        }
    } catch (e: RuntimeException) {
        unreadable(e)
    }

    /** The two fingerprints of [model] without the task graph walk, or null when [model] would be null. Never throws. */
    fun fingerprints(): Fingerprints? = try {
        read()?.let { Fingerprints(it.classpathFingerprint, it.configFingerprint) }
    } catch (e: RuntimeException) {
        unreadable(e)
    }

    /**
     * @property classpath digest of the components, the classpath entries in order and the declared input files outside
     * the class directories.
     */
    internal class Fingerprints(val classpath: String, val config: String)

    private class Read(
        val components: Set<String>,
        val inputRoots: Set<Path>,
        val classpathFingerprint: String,
        val configFingerprint: String,
    )

    private fun unreadable(e: RuntimeException): Nothing? {
        Logging.getLogger(TestTaskCapture::class.java).info("TestImpact {}: the model of the task could not be read ({})", taskPath, e.toString())
        return null
    }

    /**
     * The classpath digest covers the components of the task's own source sets, every entry of the classpath in its
     * order (the first entry that holds a class wins) and every declared input file except those below a test class
     * directory or a classpath directory entry. The inputs of a Test task list every test class file; the directory is
     * an entry already and the files below it change with the diff, so a test class added since the last full run
     * keeps the digest. A classpath entry that is not a regular file counts as a directory: a directory not built yet
     * has no files to leave out. Nothing else is left out by where it lies: a classpath or input that carries another
     * project's configuration
     * (`classpath += project(":b").configurations["runtimeClasspath"]`) lists the jars of the projects and modules that
     * configuration resolves, so a project dependency added to `:b` adds an entry inside the repository and a version
     * bump changes an entry outside it. A path is named relative to the repository, the Gradle user home or the local
     * Maven repository when it lies below one, so a checkout or home in another directory keeps the digest. File
     * contents are not read: a file inside the repository changes with the diff, a module jar of the Gradle cache has
     * its content hash in its path (a snapshot in the local Maven repository does not, a known gap).
     */
    private fun read(): Read? {
        val classpathFiles = classpath.files
        val onPath = testClassesDirs.files + classpathFiles
        val underTest = sourceSets.get().filter { set -> set.classesDirs.files.any { it in onPath } }
        val config = configFingerprint.orNull
        if (underTest.isEmpty() || config == null) return null
        val components = underTest.flatMapTo(TreeSet()) { it.runtimeComponents.get() }
        val inputFiles = inputRoots.files
        val roots = inputFiles.mapTo(HashSet()) { it.toPath().toAbsolutePath().normalize() }
        val anchors = (listOf(repositoryRoot) + excludedRoots.get()).map(::anchorForms)
        fun name(file: File): String {
            val path = file.toPath().toAbsolutePath().normalize()
            for ((index, forms) in anchors.withIndex()) {
                val anchor = forms.firstOrNull { path.startsWith(it) } ?: continue
                return "$index:" + anchor.relativize(path).joinToString("/")
            }
            return "-:$path"
        }
        val classDirs = (testClassesDirs.files + classpathFiles.filterNot(File::isFile))
            .map { it.toPath().toAbsolutePath().normalize() }
        val entries = classpathFiles.map(::name)
        val inputs = inputFiles
            .filter { file -> file.toPath().toAbsolutePath().normalize().let { path -> classDirs.none(path::startsWith) } }
            .mapTo(TreeSet(), ::name)
        val digest = ContentHash.sha256(
            components.joinToString("\n") + "\n--\n" + entries.joinToString("\n") + "\n--\n" + inputs.joinToString("\n"),
        )
        return Read(components, roots, digest, config)
    }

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
        private const val MAX_CLOSURE = 50_000

        fun of(
            test: Test,
            providers: ProviderFactory,
            objects: ObjectFactory,
            gradleUserHome: File,
            mavenLocal: Provider<File> = mavenLocalOf(providers),
        ): TestTaskCapture {
            val framework = providers.provider { test.options }.map { options ->
                when (options) {
                    is JUnitPlatformOptions -> TestFrameworkKind.JUNIT_PLATFORM
                    is JUnitOptions -> TestFrameworkKind.JUNIT4
                    is TestNGOptions -> TestFrameworkKind.TESTNG
                    else -> TestFrameworkKind.OTHER
                }
            }
            val excluded = mavenLocal.map { listOf(gradleUserHome, it) }.orElse(listOf(gradleUserHome))
            val testClassesDirs = objects.fileCollection().from(Callable { test.testClassesDirs })
            val classpath = objects.fileCollection().from(Callable { test.classpath })
            val sourceSets = test.project.extensions.findByType(SourceSetContainer::class.java)
            val configurations = test.project.configurations
            val views = providers.provider { sourceSets?.mapNotNull { views(it, configurations, providers) }.orEmpty() }
            val taskGraph = !isolatedProjects(objects)
            val closure = providers.provider { if (taskGraph) closureOf(test) else null }
            val inputRoots = objects.fileCollection().from(Callable { test.inputs.files })
            val config = providers.provider { TestConfigFingerprint.of(test) }
            return TestTaskCapture(test.path, testClassesDirs, classpath, framework, excluded, views, closure, inputRoots, config, test.project.rootDir)
        }

        /** The local Maven repository: `maven.repo.local`, else `.m2/repository` in the user home. */
        private fun mavenLocalOf(providers: ProviderFactory): Provider<File> =
            providers.systemProperty("maven.repo.local").map { File(it) }
                .orElse(providers.systemProperty("user.home").map { File(it, ".m2/repository") })

        /** Isolated projects forbid reading the task dependencies of a project; where that cannot be told, assume it. */
        private fun isolatedProjects(objects: ObjectFactory): Boolean = try {
            objects.newInstance(Features::class.java).features.isolatedProjects.active.getOrElse(true)
        } catch (_: RuntimeException) {
            true
        }

        /** Gradle injects the services into the constructor. */
        internal abstract class Features @Inject constructor(val features: BuildFeatures)

        /**
         * The project paths of the tasks [test] depends on, directly or not, null when the task graph cannot be read.
         * Read from the paths of the tasks, so no project is touched at execution time.
         */
        private fun closureOf(test: Test): List<String>? = try {
            val projects = TreeSet<String>()
            val seen = HashSet<Task>()
            val queue = ArrayDeque<Task>()
            queue.add(test)
            var overflow = false
            while (queue.isNotEmpty() && !overflow) {
                val task = queue.removeFirst()
                if (!seen.add(task)) continue
                if (seen.size > MAX_CLOSURE) {
                    overflow = true
                } else {
                    projects.add(task.path.substringBeforeLast(':').ifEmpty { ":" })
                    queue.addAll(task.taskDependencies.getDependencies(task))
                }
            }
            if (overflow) null else projects.toList()
        } catch (e: RuntimeException) {
            Logging.getLogger(TestTaskCapture::class.java).info("TestImpact {}: the task graph could not be read ({})", test.path, e.toString())
            null
        }

        /**
         * The lexical and the real form of a directory a classpath entry may lie below, so an entry matches whether it
         * is named through a symbolic link on the way to the directory or through its real path. Entries are compared
         * lexically: one that does not exist yet has no real path.
         */
        private fun anchorForms(root: File): List<Path> {
            val lexical = root.toPath().toAbsolutePath().normalize()
            val real = try {
                lexical.toRealPath()
            } catch (_: IOException) {
                lexical
            }
            return listOf(lexical, real).distinct()
        }

        private fun componentName(id: ComponentIdentifier): String = when (id) {
            is ProjectComponentIdentifier -> id.projectPath
            is ModuleComponentIdentifier -> "${id.group}:${id.module}:${id.version}"
            else -> id.displayName
        }

        /**
         * The lazy views of one source set, null without its classpath configurations. The external modules are the
         * jars of resolved external modules on its runtime classpath. The compile-only projects are the project outputs
         * it compiles against but does not run against (`compileOnly` project dependencies): their constants and inline
         * bodies are copied into the users at compile time, so the classes must be in the graph although the test JVM
         * never loads them. A project the runtime classpath holds as well is left out: the classpath carries it.
         * No task depends on these views: the compile task of the source set builds what its compile classpath holds.
         */
        private fun views(set: SourceSet, configurations: ConfigurationContainer, providers: ProviderFactory): SourceSetViews? {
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
            val components = providers.provider { runtime.incoming.resolutionResult.allComponents.map { componentName(it.id) } }
            return SourceSetViews(set.output.classesDirs, compileOnlyProjects, externalModules, components)
        }
    }
}
