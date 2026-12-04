package gg.aquatic.testimpact.gradle

import gg.aquatic.testimpact.gradle.internal.AtomicFile
import gg.aquatic.testimpact.gradle.internal.ResultCacheRequest
import gg.aquatic.testimpact.gradle.internal.SelectionFile
import gg.aquatic.testimpact.gradle.internal.SelectionRun
import gg.aquatic.testimpact.gradle.internal.TaskSelectionCodec
import gg.aquatic.testimpact.gradle.internal.TestImpactMode
import gg.aquatic.testimpact.incremental.ContentHash
import gg.aquatic.testimpact.results.ResultOffer
import org.gradle.api.DefaultTask
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.SetProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.UntrackedTask

/**
 * Decides which test classes one Test task runs. It runs on every build, after the compile tasks and before the Test
 * task, because the answer depends on git and not on declared inputs. It writes [selectionFile], which the Test task
 * takes as an input, and [resultFile], the full record for reports.
 */
@UntrackedTask(because = "The selection depends on the git state of the working tree, which Gradle does not track.")
internal abstract class TestImpactSelectTask : DefaultTask() {

    /** The decision path of the Test task this task decides for, shared with `testImpactReport`. */
    @get:Internal
    abstract val selectionRun: Property<SelectionRun>

    @get:Internal
    abstract val classGraph: Property<ClassGraphService>

    @get:Internal
    abstract val selectionInputs: Property<SelectionInputsService>

    @get:Input
    @get:Optional
    abstract val baseRef: Property<String>

    @get:Input
    abstract val dynamicPackages: SetProperty<String>

    @get:Input
    abstract val alwaysRun: SetProperty<String>

    @get:Input
    abstract val wideChangePercent: Property<Int>

    @get:Input
    abstract val wideChangeMinClasses: Property<Int>

    @get:Input
    abstract val broadRules: SetProperty<String>

    /** Name of a [TestImpactMode], never `OFF`: that mode adds no task. */
    @get:Input
    abstract val mode: Property<String>

    /** Whether the build restricts the run with `--tests`. */
    @get:Input
    abstract val userTests: Property<Boolean>

    /** Whether the task selects against the last green run; unset when the setting is off. */
    @get:Input
    @get:Optional
    abstract val incremental: Property<Boolean>

    /** Whether classes that passed in earlier builds are left out; unset when the setting is off, and the three properties below are set exactly when this is. */
    @get:Input
    @get:Optional
    abstract val resultCache: Property<Boolean>

    /** The validated `resultCacheTrust` entries; not part of any key, but a change of it changes the decision. */
    @get:Input
    @get:Optional
    abstract val resultCacheTrust: ListProperty<String>

    /** The `allJvmArgs` of the Test task. */
    @get:Input
    @get:Optional
    abstract val jvmArgs: ListProperty<String>

    /** The environment entries the build script added to the Test task. */
    @get:Input
    @get:Optional
    abstract val environment: MapProperty<String, String>

    /** The working directory of the Test task, relative to the project when it lies inside it. */
    @get:Input
    @get:Optional
    abstract val workingDir: Property<String>

    /** The [FilterFingerprint] of the Test task; set exactly when [incremental] or [resultCache] is. */
    @get:Input
    @get:Optional
    abstract val filterFingerprint: Property<String>

    @get:OutputFile
    abstract val selectionFile: RegularFileProperty

    @get:OutputFile
    abstract val resultFile: RegularFileProperty

    @TaskAction
    fun select() {
        val run = selectionRun.get()
        val taskPath = run.taskPath
        val isIncremental = incremental.getOrElse(false)
        val isResultCache = resultCache.getOrElse(false)
        val settings = SelectionRun.settings(
            baseRef.orNull,
            wideChangePercent.get(),
            wideChangeMinClasses.get(),
            dynamicPackages.get(),
            alwaysRun.get(),
            isIncremental,
            broadRules.get(),
            isResultCache,
        )
        val request = if (isResultCache) {
            ResultCacheRequest(
                jvmArgs.getOrElse(emptyList()),
                environment.getOrElse(emptyMap()),
                workingDir.getOrElse(""),
                resultCacheTrust.getOrElse(emptyList()),
            )
        } else {
            null
        }
        val outcome = run.run(
            settings,
            TestImpactMode.valueOf(mode.get()),
            userTests.get(),
            classGraph.get(),
            selectionInputs.get(),
            filterFingerprint.getOrElse(""),
            request,
        )
        val decision = outcome.decision
        outcome.failure?.let { failure ->
            logger.warn("TestImpact {}: the selection failed, the whole task runs ({})", taskPath, decision.fullDetail)
            logger.info("TestImpact {}: selection failure", taskPath, failure)
        }
        AtomicFile.write(resultFile.get().asFile.toPath(), TaskSelectionCodec.write(decision))
        val selectionText = SelectionFile.render(decision)
        AtomicFile.write(selectionFile.get().asFile.toPath(), selectionText)
        if (isIncremental) {
            selectionInputs.get().offerCandidate(
                run.snapshotFile.toPath(),
                outcome.candidate?.withSelection(ContentHash.sha256(selectionText)),
            )
        }
        if (isResultCache) {
            val offer = ResultOffer(filterFingerprint.getOrElse(""), outcome.resultKeys, decision.cached.size)
            selectionInputs.get().offerResults(run.taskKey, offer.takeIf { outcome.resultCache?.refusal == null })
        }
        selectionInputs.get().markSelected(run.taskKey)
        val incrementalLine = outcome.incremental?.let { "; incremental: " + it.describe(decision.changedFiles?.size) }.orEmpty()
        logger.lifecycle("TestImpact {}: {}{}", taskPath, decision.consoleLine(), incrementalLine)
    }
}
