package gg.aquatic.testimpact.gradle.internal

import gg.aquatic.testimpact.durations.ApplyForks
import gg.aquatic.testimpact.durations.OrderClasses
import gg.aquatic.testimpact.durations.OrdererJarTask
import gg.aquatic.testimpact.durations.RecordDurations
import gg.aquatic.testimpact.escalation.EscalationWiring
import gg.aquatic.testimpact.fallback.CachedRunRecorder
import gg.aquatic.testimpact.fallback.FallbackCapture
import gg.aquatic.testimpact.fallback.FullRunCheck
import gg.aquatic.testimpact.fallback.RecordCachedRun
import gg.aquatic.testimpact.fallback.RecordHistory
import gg.aquatic.testimpact.gradle.ClassGraphService
import gg.aquatic.testimpact.gradle.SelectionInputsService
import gg.aquatic.testimpact.gradle.TestImpactExtension
import gg.aquatic.testimpact.gradle.TestImpactSelectTask
import gg.aquatic.testimpact.incremental.AttachGreenRun
import gg.aquatic.testimpact.incremental.RecordSnapshot
import org.gradle.api.InvalidUserDataException
import org.gradle.api.Project
import org.gradle.api.file.RegularFile
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.testing.Test
import java.io.IOException

/**
 * Connects every Test task of a project to its selection task. Runs once after the project is evaluated: that is when
 * the Test tasks and the user's `testImpact { }` block are known. In mode `off` it adds nothing at all.
 */
internal object TestTaskWiring {
    private const val GRADLE_PROPERTY = "testImpact"
    private const val ENVIRONMENT = "TEST_IMPACT"
    private const val BASE_REF_PROPERTY = "testImpact.baseRef"
    private const val INCREMENTAL_PROPERTY = "testImpact.incremental"
    private const val INCREMENTAL_ENVIRONMENT = "TEST_IMPACT_INCREMENTAL"
    private const val ORDER_PROPERTY = "testImpact.order"
    private const val ORDER_ENVIRONMENT = "TEST_IMPACT_ORDER"
    private const val AUTO_FORKS_PROPERTY = "testImpact.autoForks"
    private const val AUTO_FORKS_ENVIRONMENT = "TEST_IMPACT_AUTO_FORKS"
    private const val TESTS_OPTION = "--tests"

    fun wire(
        project: Project,
        extension: TestImpactExtension,
        classGraph: Provider<ClassGraphService>,
        selectionInputs: Provider<SelectionInputsService>,
        cachedRun: Provider<CachedRunRecorder>,
    ) {
        val mode = mode(project, extension)
        if (mode == TestImpactMode.OFF) return
        val userTests = userTests(project)
        val incremental = incremental(project, extension) && mode == TestImpactMode.AUTO
        val order = order(project, extension)
        val autoForks = autoForks(project, extension)
        val ordererJar = if (order || autoForks) ordererJar(project) else null
        for (name in project.tasks.withType(Test::class.java).names.toList()) {
            try {
                wireTask(project, extension, classGraph, selectionInputs, cachedRun, name, mode, userTests, incremental, order, autoForks, ordererJar)
            } catch (e: Exception) {
                project.logger.warn(
                    "TestImpact: could not wire task '{}' in {}, it runs as without the plugin ({}: {})",
                    name, project.path, e.javaClass.name, e.message,
                )
            }
        }
    }

    /** The orderer jar of [project] and the task writing it; null, with a warning, when the plugin lacks the jar. */
    private fun ordererJar(project: Project): Provider<RegularFile>? = try {
        OrdererJarTask.register(project).flatMap { it.jar }
    } catch (e: IOException) {
        project.logger.warn("TestImpact: the classes of {} run unordered ({})", project.path, e.message)
        null
    }

    private fun wireTask(
        project: Project,
        extension: TestImpactExtension,
        classGraph: Provider<ClassGraphService>,
        selectionInputs: Provider<SelectionInputsService>,
        cachedRun: Provider<CachedRunRecorder>,
        name: String,
        mode: TestImpactMode,
        userTests: Boolean,
        incremental: Boolean,
        order: Boolean,
        autoForks: Boolean,
        ordererJar: Provider<RegularFile>?,
    ) {
        val testTask = project.tasks.named(name, Test::class.java)
        val select = project.tasks.register(
            "testImpactSelect" + name.replaceFirstChar { it.uppercase() },
            TestImpactSelectTask::class.java,
        ) { task ->
            task.group = "verification"
            task.description = "Selects the classes of '$name' that the changes since the base can reach."
            val run = SelectionRun.of(project, testTask.get())
            task.selectionRun.set(run)
            // Not the compile-only views: their projects are built by the compile tasks of the classes on the path, and
            // asking a view for its build dependencies resolves the classpath while the task graph is built.
            task.dependsOn(run.capture.testClassesDirs, run.capture.classpath)
            task.usesService(classGraph)
            task.usesService(selectionInputs)
            task.classGraph.set(classGraph)
            task.selectionInputs.set(selectionInputs)
            task.baseRef.set(baseRef(project, extension))
            task.dynamicPackages.set(extension.dynamicPackages)
            task.alwaysRun.set(extension.alwaysRun)
            task.wideChangePercent.set(extension.wideChangePercent)
            task.wideChangeMinClasses.set(extension.wideChangeMinClasses)
            task.mode.set(mode.name)
            task.userTests.set(userTests)
            if (incremental) {
                task.incremental.set(true)
                // Not testTask.map: that would make the selection task depend on the Test task that depends on it.
                task.filterFingerprint.set(project.providers.provider { FilterFingerprint.of(testTask.get()) })
            }
            task.selectionFile.set(project.layout.buildDirectory.file("testimpact/selection/$name.sel"))
            task.resultFile.set(project.layout.buildDirectory.file("testimpact/selection/$name.txt"))
        }
        val selection = select.flatMap { it.selectionFile }
        val escalation = EscalationWiring.wire(project, testTask, select, selection, mode, userTests, extension.quickFailFast)
        testTask.configure { test ->
            test.usesService(selectionInputs)
            test.dependsOn(select)
            test.inputs.file(selection.filter { it.asFile.isFile })
                .withPropertyName("testImpactSelection")
                .withPathSensitivity(PathSensitivity.NONE)
                .optional()
            // The file of an earlier build stays on disk when the selection task is excluded; without this marker such
            // a run would look like the partial run that wrote the file.
            val path = test.path
            val buildTreeTaskPath = project.buildTreePath.trimEnd(':') + ":" + test.name
            test.inputs.property("testImpactSelectionRan", selectionInputs.map { it.hasSelected(path) })
            val baseline = test.filter.includePatterns.toSet()
            val notEmpty = SelectionNotEmpty(selection, selectionInputs, baseline)
            val apply = ApplySelection(selection, selectionInputs, baseline)
            test.onlyIf("TestImpact selected no test class", escalation?.spec(notEmpty, baseline) ?: notEmpty)
            test.doFirst(escalation?.action(apply, baseline) ?: apply)
            escalation?.configure(test, baseline)
            val capture = FallbackCapture.of(project, test)
            test.doLast(RecordHistory(selection, selectionInputs, baseline, capture))
            test.usesService(cachedRun)
            test.onlyIf(
                "TestImpact records a cached full run",
                RecordCachedRun(FullRunCheck(selection, selectionInputs, baseline), cachedRun, capture, buildTreeTaskPath),
            )
            val durations = durationsFile(project, name)
            test.doFirst(RecordDurations(durations, selectionInputs, path))
            if (ordererJar != null) {
                val orderFile = project.layout.buildDirectory.file("testimpact/order/${FallbackCapture.fileName(name)}.txt")
                // Gradle fingerprints the classpath once and does not read it again, so the jar is on it from the start;
                // the provider carries the task that writes it, which therefore runs before the fingerprint.
                test.classpath += project.files(ordererJar)
                test.doFirst(OrderClasses(durations, orderFile, ordererJar, selectionInputs, order, autoForks))
            }
            if (autoForks) {
                // Added last, so it runs first: the listener and the orderer read the fork count it sets.
                val owed = if (escalation != null) EscalationWiring.stateFile(project, name) else null
                test.doFirst(ApplyForks(durations, selection, selectionInputs, baseline, owed))
            }
            if (incremental) {
                val snapshotFile = SelectionRun.snapshotFile(project, name)
                // doFirst actions run last added first: this one asks the gate before the selection narrows the task.
                test.doFirst(AttachGreenRun(selectionInputs, snapshotFile, baseline))
                test.doLast(
                    RecordSnapshot(
                        selection,
                        selectionInputs,
                        snapshotFile,
                        EscalationWiring.stateFile(project, name).get().asFile,
                        FullRunCheck(selection, selectionInputs, baseline),
                        SelectionRun.baselineDirectory(project.gradle.gradleUserHomeDir),
                        project.layout.settingsDirectory.asFile,
                        project.buildTreePath,
                    ),
                )
            }
        }
    }

    /**
     * The mode of the build: the Gradle property, then the environment, then the `testImpact` block, then `auto`.
     *
     * @throws InvalidUserDataException naming where an invalid value came from
     */
    internal fun mode(project: Project, extension: TestImpactExtension): TestImpactMode {
        val providers = project.providers
        return try {
            ModeResolution.resolve(
                providers.gradleProperty(GRADLE_PROPERTY).orNull,
                providers.environmentVariable(ENVIRONMENT).orNull,
                extension.mode.orNull,
            )
        } catch (e: IllegalArgumentException) {
            throw InvalidUserDataException("testImpact: ${e.message}", e)
        }
    }

    /**
     * Whether the build selects against the last green run: the Gradle property, then the environment, then the
     * `testImpact` block, then off.
     *
     * @throws InvalidUserDataException naming where an invalid value came from
     */
    internal fun incremental(project: Project, extension: TestImpactExtension): Boolean {
        val providers = project.providers
        return try {
            IncrementalResolution.resolve(
                providers.gradleProperty(INCREMENTAL_PROPERTY).orNull,
                providers.environmentVariable(INCREMENTAL_ENVIRONMENT).orNull,
                extension.incremental.orNull,
            )
        } catch (e: IllegalArgumentException) {
            throw InvalidUserDataException("testImpact: ${e.message}", e)
        }
    }

    /**
     * Whether Test tasks start their classes in the order of the recorded durations: the Gradle property, then the
     * environment, then the `testImpact` block, then off.
     *
     * @throws InvalidUserDataException naming where an invalid value came from
     */
    internal fun order(project: Project, extension: TestImpactExtension): Boolean {
        val providers = project.providers
        return try {
            OrderResolution.resolve(
                providers.gradleProperty(ORDER_PROPERTY).orNull,
                providers.environmentVariable(ORDER_ENVIRONMENT).orNull,
                extension.order.orNull,
            )
        } catch (e: IllegalArgumentException) {
            throw InvalidUserDataException("testImpact: ${e.message}", e)
        }
    }

    /**
     * Whether Test tasks derive their fork count from the recorded durations: the Gradle property, then the
     * environment, then the `testImpact` block, then off.
     *
     * @throws InvalidUserDataException naming where an invalid value came from
     */
    internal fun autoForks(project: Project, extension: TestImpactExtension): Boolean {
        val providers = project.providers
        return try {
            AutoForksResolution.resolve(
                providers.gradleProperty(AUTO_FORKS_PROPERTY).orNull,
                providers.environmentVariable(AUTO_FORKS_ENVIRONMENT).orNull,
                extension.autoForks.orNull,
            )
        } catch (e: IllegalArgumentException) {
            throw InvalidUserDataException("testImpact: ${e.message}", e)
        }
    }

    /** The file the durations of the Test task [name] are recorded in. */
    internal fun durationsFile(project: Project, name: String): Provider<RegularFile> =
        project.layout.buildDirectory.file("testimpact/durations/${FallbackCapture.fileName(name)}.txt")

    /**
     * The base ref of the build: the Gradle property `testImpact.baseRef` when it is not empty, otherwise the
     * `testImpact` block. Lets one run measure against another base without editing the build files.
     */
    internal fun baseRef(project: Project, extension: TestImpactExtension): Provider<String> =
        project.providers.gradleProperty(BASE_REF_PROPERTY).filter { it.isNotEmpty() }.orElse(extension.baseRef)

    /** Whether `--tests` was given for any task of the build. */
    internal fun userTests(project: Project): Boolean = project.gradle.startParameter.taskRequests.any { request ->
        request.args.any { it == TESTS_OPTION || it.startsWith("$TESTS_OPTION=") }
    }
}
