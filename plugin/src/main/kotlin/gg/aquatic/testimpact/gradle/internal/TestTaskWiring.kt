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
import gg.aquatic.testimpact.results.AttachResultWatch
import gg.aquatic.testimpact.results.KeyInputs
import gg.aquatic.testimpact.results.RecordResults
import org.gradle.api.InvalidUserDataException
import org.gradle.api.Project
import org.gradle.api.configuration.BuildFeatures
import org.gradle.api.file.RegularFile
import org.gradle.api.provider.Provider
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
    private const val RESULT_CACHE_PROPERTY = "testImpact.resultCache"
    private const val RESULT_CACHE_ENVIRONMENT = "TEST_IMPACT_RESULT_CACHE"
    private const val RESULT_CACHE_TRUST_PROPERTY = "testImpact.resultCacheTrust"
    private const val RESULT_CACHE_TRUST_ENVIRONMENT = "TEST_IMPACT_RESULT_CACHE_TRUST"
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
        features: BuildFeatures? = null,
    ) {
        val mode = mode(project, extension)
        if (mode == TestImpactMode.OFF) return
        val userTests = userTests(project)
        val incremental = incremental(project, extension) && mode == TestImpactMode.AUTO
        val resultCache = resultCache(project, extension) && mode == TestImpactMode.AUTO
        val trust = if (resultCache) resultCacheTrust(project, extension) else emptyList()
        val order = order(project, extension)
        val autoForks = autoForks(project, extension)
        val ordererJar = if (order || autoForks) ordererJar(project) else null
        for (name in project.tasks.withType(Test::class.java).names.toList()) {
            try {
                wireTask(
                    project, extension, classGraph, selectionInputs, cachedRun, name, mode, userTests, incremental,
                    resultCache, trust, order, autoForks, ordererJar, features,
                )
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
        resultCache: Boolean,
        trust: List<String>,
        order: Boolean,
        autoForks: Boolean,
        ordererJar: Provider<RegularFile>?,
        features: BuildFeatures?,
    ) {
        val testTask = project.tasks.named(name, Test::class.java)
        val select = project.tasks.register(
            "testImpactSelect" + name.replaceFirstChar { it.uppercase() },
            TestImpactSelectTask::class.java,
        ) { task ->
            task.group = "verification"
            task.description = "Selects the classes of '$name' that the changes since the base can reach."
            val run = SelectionRun.of(project, testTask.get(), features)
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
            task.broadRules.set(extension.broadRules)
            task.mode.set(mode.name)
            task.userTests.set(userTests)
            if (incremental) task.incremental.set(true)
            if (incremental || resultCache) {
                // Not testTask.map: that would make the selection task depend on the Test task that depends on it.
                task.filterFingerprint.set(project.providers.provider { FilterFingerprint.of(testTask.get()) })
            }
            if (resultCache) {
                task.resultCache.set(true)
                task.resultCacheTrust.set(trust)
                val providers = project.providers
                val projectDir = project.projectDir.toPath()
                task.jvmArgs.set(providers.provider { jvmArguments(testTask.get()) })
                task.environment.set(providers.provider { addedEnvironment(testTask.get()) })
                task.workingDir.set(
                    providers.provider { KeyInputs.relativeWorkingDir(projectDir, testTask.get().workingDir.toPath()) },
                )
            }
            task.selectionFile.set(project.layout.buildDirectory.file("testimpact/selection/$name.sel"))
            task.resultFile.set(project.layout.buildDirectory.file("testimpact/selection/$name.txt"))
        }
        val selection = select.flatMap { it.selectionFile }
        val escalation = EscalationWiring.wire(project, testTask, select, selection, mode, userTests, extension.quickFailFast)
        testTask.configure { test ->
            test.usesService(selectionInputs)
            test.dependsOn(select)
            // The selection as a property and not as an input file built on the select task's output: such a file makes
            // test.inputs.files unreadable before the select task ran, which the data file naming of the selection needs.
            // A file input checked for existence would instead drop the configuration cache entry at the next build,
            // since the check is recorded at store time. The provider is tied to the select task, so it is read after it.
            test.inputs.property(
                "testImpactSelection",
                selection.map { file -> file.asFile.takeIf { it.isFile }?.readText().orEmpty() },
            )
            // The file of an earlier build stays on disk when the selection task is excluded; without this marker such
            // a run would look like the partial run that wrote the file.
            val taskKey = TaskKey.of(project.buildTreePath, test.name)
            test.inputs.property("testImpactSelectionRan", selectionInputs.map { it.hasSelected(taskKey) })
            val baseline = test.filter.includePatterns.toSet()
            val notEmpty = SelectionNotEmpty(selection, selectionInputs, baseline, taskKey)
            val apply = ApplySelection(selection, selectionInputs, baseline, taskKey)
            test.onlyIf("TestImpact selected no test class", escalation?.spec(notEmpty, baseline) ?: notEmpty)
            test.doFirst(escalation?.action(apply, baseline) ?: apply)
            escalation?.configure(test, baseline)
            val capture = FallbackCapture.of(project, test)
            test.doLast(RecordHistory(selection, selectionInputs, baseline, taskKey, capture))
            test.usesService(cachedRun)
            test.onlyIf(
                "TestImpact records a cached full run",
                RecordCachedRun(FullRunCheck(selection, selectionInputs, baseline, taskKey), cachedRun, capture, taskKey),
            )
            val durations = durationsFile(project, name)
            test.doFirst(RecordDurations(durations, selectionInputs, taskKey))
            if (ordererJar != null) {
                val orderFile = project.layout.buildDirectory.file("testimpact/order/${FallbackCapture.fileName(name)}.txt")
                // Gradle fingerprints the classpath once and does not read it again, so the jar is on it from the start;
                // the provider carries the task that writes it, which therefore runs before the fingerprint.
                test.classpath += project.files(ordererJar)
                test.doFirst(OrderClasses(durations, orderFile, ordererJar, selectionInputs, taskKey, order, autoForks))
            }
            if (autoForks) {
                // Added after them, so it runs before them: the listener and the orderer read the fork count it sets.
                val owed = if (escalation != null) EscalationWiring.stateFile(project, name) else null
                test.doFirst(ApplyForks(durations, selection, selectionInputs, baseline, taskKey, owed))
            }
            if (incremental) {
                val snapshotFile = SelectionRun.snapshotFile(project, name)
                // doFirst actions run last added first: this one asks the gate before the selection narrows the task.
                test.doFirst(AttachGreenRun(selectionInputs, snapshotFile, baseline, taskKey))
                test.doLast(
                    RecordSnapshot(
                        selection,
                        selectionInputs,
                        snapshotFile,
                        EscalationWiring.stateFile(project, name).get().asFile,
                        FullRunCheck(selection, selectionInputs, baseline, taskKey),
                        SelectionRun.baselineDirectory(project.gradle.gradleUserHomeDir),
                        project.layout.settingsDirectory.asFile,
                        project.buildTreePath,
                    ),
                )
            }
            if (resultCache) {
                val home = project.gradle.gradleUserHomeDir
                test.doFirst(AttachResultWatch(selectionInputs, home, project.projectDir, baseline, taskKey))
                test.doLast(RecordResults(selectionInputs, EscalationWiring.stateFile(project, name).get().asFile, taskKey))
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
     * Whether the build leaves out classes that passed in earlier builds: the Gradle property, then the environment,
     * then the `testImpact` block, then off.
     *
     * @throws InvalidUserDataException naming where an invalid value came from
     */
    internal fun resultCache(project: Project, extension: TestImpactExtension): Boolean {
        val providers = project.providers
        return try {
            ResultCacheResolution.resolve(
                providers.gradleProperty(RESULT_CACHE_PROPERTY).orNull,
                providers.environmentVariable(RESULT_CACHE_ENVIRONMENT).orNull,
                extension.resultCache.orNull,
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
     * What the build vouches for in the result cache: the Gradle property, then the environment, then the `testImpact`
     * block, then nothing.
     *
     * @throws InvalidUserDataException naming where an invalid entry came from
     */
    internal fun resultCacheTrust(project: Project, extension: TestImpactExtension): List<String> {
        val providers = project.providers
        return try {
            ResultCacheTrustResolution.resolve(
                providers.gradleProperty(RESULT_CACHE_TRUST_PROPERTY).orNull,
                providers.environmentVariable(RESULT_CACHE_TRUST_ENVIRONMENT).orNull,
                extension.resultCacheTrust.getOrElse(emptySet()),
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

    /** How [test] runs its tests as the result cache keys see it: the same values the selection task gets. */
    internal fun resultCacheRequest(project: Project, test: Test, trust: List<String>): Provider<ResultCacheRequest> {
        val providers = project.providers
        val projectDir = project.projectDir.toPath()
        // The Test task is read inside a callable provider, which the configuration cache evaluates when it stores the
        // report task; a transform that captured the task could not be stored.
        return providers.provider {
            ResultCacheRequest(
                jvmArguments(test),
                addedEnvironment(test),
                KeyInputs.relativeWorkingDir(projectDir, test.workingDir.toPath()),
                trust,
            )
        }
    }

    /**
     * The environment entries the build script put on [test]. The task's environment is a snapshot of the build
     * process, and a configuration cache entry keeps that snapshot, so the process environment is read in the same
     * evaluation, by a copy that Gradle does not track as a configuration input: a variable of the shell then neither
     * invalidates the entry nor moves the result-cache keys.
     */
    private fun addedEnvironment(test: Test): Map<String, String> =
        KeyInputs.addedEnvironment(test.environment.mapValues { it.value.toString() }, ProcessBuilder().environment())

    /**
     * The JVM arguments of [test] for a result-cache key. An argument provider that throws (or depends on the execution)
     * must not fail the build while the key is resolved, so its arguments become a marker that leaves the task without keys:
     * no stored result is reused and none is recorded.
     */
    internal fun jvmArguments(test: Test): List<String> = try {
        test.allJvmArgs.toList()
    } catch (e: Exception) {
        test.logger.info("testImpact: the JVM arguments of '{}' cannot be read, the task is not keyed ({})", test.path, e.javaClass.name)
        listOf(ResultCacheRequest.UNREADABLE_ARGUMENTS)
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
