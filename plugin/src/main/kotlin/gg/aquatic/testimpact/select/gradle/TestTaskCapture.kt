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
 * field, so it is a configuration cache value: the collections are resolved when the cache entry is stored, after
 * configuration has finished.
 *
 * Threading: nothing here touches shared state. [resolve] reads files and archives, so call it at execution time.
 */
internal class TestTaskCapture private constructor(
    val taskPath: String,
    val testClassesDirs: FileCollection,
    val classpath: FileCollection,
    val framework: Provider<TestFrameworkKind>,
    val excludedRoots: Provider<List<File>>,
    val compileOnlyRoots: FileCollection,
    val externalModules: FileCollection,
) {

    /**
     * Reads the classpath, the engines and the global extension registrations of the task.
     *
     * @throws IOException when a service file or archive cannot be read; the caller treats this as an unknown
     * selection.
     */
    @Throws(IOException::class)
    fun resolve(): TestTaskInput {
        val classpathPaths = classpath.files.map(File::toPath)
        val excluded = excludedRoots.get().map(File::toPath)
        val split = ClasspathPartition.split(testClassesDirs.files.map(File::toPath), classpathPaths, excluded)
        val everything = split.testRoots + classpathPaths
        val engines = ServiceFiles.read(everything, ENGINE_SERVICE)
        val own = split.testRoots + split.otherRoots
        val globals = EngineCatalog.globalServices.flatMap { ServiceFiles.read(own, it) }.toSet()
        val known = own.toSet()
        val compileOnly = ClasspathPartition.split(emptyList(), compileOnlyRoots.files.map(File::toPath), excluded)
            .otherRoots.filter { it !in known }
        val external = externalModules.files.mapTo(HashSet()) { it.toPath().toAbsolutePath().normalize() }
        return TestTaskInput(
            taskPath,
            split.testRoots,
            split.otherRoots + compileOnly,
            framework.get(),
            engines,
            globals,
            external,
        )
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
            val compileOnly = objects.fileCollection().from(
                Callable { compileOnlyProjects(sourceSets, configurations, testClassesDirs.files + classpath.files) },
            )
            val external = objects.fileCollection().from(
                Callable { externalModules(sourceSets, configurations, testClassesDirs.files + classpath.files) },
            )
            return TestTaskCapture(test.path, testClassesDirs, classpath, framework, excluded, compileOnly, external)
        }

        /** The jars of resolved external modules on the runtime classpath of the source sets under test. */
        private fun externalModules(
            sourceSets: SourceSetContainer?,
            configurations: ConfigurationContainer,
            onPath: Set<File>,
        ): List<FileCollection> {
            if (sourceSets == null) return emptyList()
            return sourceSets.filter { set -> set.output.classesDirs.any { it in onPath } }.map { set ->
                configurations.getByName(set.runtimeClasspathConfigurationName).incoming.artifactView { view ->
                    view.isLenient = true
                    view.componentFilter { it is ModuleComponentIdentifier }
                }.files
            }
        }

        /**
         * The project outputs that the source sets under test compile against but do not run against (`compileOnly`
         * project dependencies). Their constants and inline bodies are copied into the users at compile time, so the
         * classes must be in the graph although the test JVM never loads them. A project the runtime classpath holds
         * as well is left out: the classpath already carries it. The containers are captured at configuration time;
         * nothing resolves before the file collection does.
         */
        private fun compileOnlyProjects(
            sourceSets: SourceSetContainer?,
            configurations: ConfigurationContainer,
            onPath: Set<File>,
        ): List<FileCollection> {
            if (sourceSets == null) return emptyList()
            return sourceSets.filter { set -> set.output.classesDirs.any { it in onPath } }.map { set ->
                val runtime = configurations.getByName(set.runtimeClasspathConfigurationName)
                val onRuntime by lazy {
                    runtime.incoming.resolutionResult.allComponents.mapTo(HashSet<ComponentIdentifier>()) { it.id }
                }
                configurations.getByName(set.compileClasspathConfigurationName).incoming.artifactView { view ->
                    view.isLenient = true
                    view.componentFilter { it is ProjectComponentIdentifier && it !in onRuntime }
                }.files
            }
        }
    }
}
