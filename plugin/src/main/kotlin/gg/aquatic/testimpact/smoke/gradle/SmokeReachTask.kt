package gg.aquatic.testimpact.smoke.gradle

import gg.aquatic.testimpact.change.ChangeDetection
import gg.aquatic.testimpact.change.DetectionInput
import gg.aquatic.testimpact.change.internal.RepoPaths
import gg.aquatic.testimpact.escalation.state.RedState
import gg.aquatic.testimpact.escalation.state.RedStateFile
import gg.aquatic.testimpact.fallback.ScriptDataNaming
import gg.aquatic.testimpact.fallback.ScriptNaming
import gg.aquatic.testimpact.gradle.ClassGraphService
import gg.aquatic.testimpact.gradle.SelectionInputsService
import gg.aquatic.testimpact.gradle.internal.AtomicFile
import gg.aquatic.testimpact.gradle.internal.SelectionRun
import gg.aquatic.testimpact.report.PathScrubber
import gg.aquatic.testimpact.seed.SeedRules
import gg.aquatic.testimpact.smoke.NestedJars
import gg.aquatic.testimpact.smoke.SmokeDecision
import gg.aquatic.testimpact.smoke.SmokeReach
import gg.aquatic.testimpact.smoke.SmokeReachJson
import gg.aquatic.testimpact.smoke.SmokeReason
import gg.aquatic.testimpact.smoke.SmokeRequest
import org.gradle.api.DefaultTask
import org.gradle.api.InvalidUserDataException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFile
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.SetProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.UntrackedTask
import org.gradle.api.tasks.options.Option
import java.io.File
import java.nio.file.Path

/**
 * Writes `smoke-reach.json`: whether the changes of the working tree can reach a class the smoke run loads. It decides
 * at execution time and never fails on an analysis problem, which becomes a `run` answer in the report; only an invalid
 * setting or a file that cannot be written fails it. Without a configured classpath it answers `run` and reads no git
 * state.
 */
@UntrackedTask(because = "It reads the git working tree, which Gradle does not track.")
internal abstract class SmokeReachTask : DefaultTask() {

    /** The classes the smoke run loads; empty when smoke reach is not configured. */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val classpath: ConfigurableFileCollection

    @get:Input
    abstract val roots: SetProperty<String>

    @get:Input
    abstract val dynamicPackages: SetProperty<String>

    /** The class directories to source directories of every source set of the project, read when the task is wired. */
    @get:Internal
    abstract val sourceSets: ListProperty<Pair<Set<File>, Set<File>>>

    @get:Internal
    abstract val sourceRoots: ConfigurableFileCollection

    @get:Internal
    abstract val resourceRoots: ConfigurableFileCollection

    /** The red memory file of each Test task of the project, by task path. */
    @get:Internal
    abstract val states: MapProperty<String, RegularFile>

    @get:Internal
    abstract val settingsDir: DirectoryProperty

    @get:Internal
    abstract val projectDirectory: DirectoryProperty

    @get:Internal
    abstract val gradleUserHome: DirectoryProperty

    @get:Internal
    abstract val classGraph: Property<ClassGraphService>

    @get:Internal
    abstract val selectionInputs: Property<SelectionInputsService>

    @get:Input
    @get:Optional
    @get:Option(option = "base", description = "Git ref to compare the working tree with, such as main.")
    abstract val baseRef: Property<String>

    @get:OutputFile
    abstract val reportFile: RegularFileProperty

    @TaskAction
    fun reach() {
        val project = projectPath()
        val target = reportFile.get().asFile.toPath()
        val universe = classpath.files.map(File::toPath)
        if (universe.isEmpty()) {
            AtomicFile.write(target, SmokeReachJson.notConfigured(project))
            logger.lifecycle("TestImpact smoke: run (${SmokeReason.NOT_CONFIGURED.id})")
            return
        }
        val rules = try {
            SeedRules.of(dynamicPackages.get(), emptyList())
        } catch (e: IllegalArgumentException) {
            throw InvalidUserDataException("testImpact: ${e.message}", e)
        }
        val service = selectionInputs.get()
        val graphs = classGraph.get()
        val settingsRoot = settingsDir.get().asFile.toPath()
        val naming by lazy { scriptNaming(service, settingsRoot) }
        var detection: ChangeDetection? = null
        val decision = try {
            val detected = service.changes(detection(universe, settingsRoot))
            detection = detected
            val expanded = NestedJars.expand(universe, temporaryDir.toPath())
            SmokeReach.decide(
                SmokeRequest(
                    universe = expanded.elements,
                    patterns = roots.get(),
                    detection = detected,
                    red = redMemory(),
                    rules = rules,
                    scan = graphs::graph,
                    seedScan = { paths -> service.seeds(paths, emptyList(), nestedJars = true) },
                    entryScan = service::entries,
                    nested = expanded.nestedIn,
                    nestedProblems = expanded.problems,
                    dataNamed = { path -> naming.names(path) },
                ),
            )
        } catch (e: Exception) {
            logger.warn("TestImpact smoke: the analysis failed, reported as run ({}: {})", e.javaClass.name, e.message)
            logger.info("TestImpact smoke: analysis failure", e)
            SmokeDecision.run(SmokeReason.ANALYSIS_ERROR, "${e.javaClass.name}: ${e.message}")
        }
        val scrubber = PathScrubber.of(
            settingsRoot,
            gradleUserHome.get().asFile.toPath(),
            System.getProperty("user.home")?.takeIf(String::isNotBlank)?.let { Path.of(it) },
            ignoreCase = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true),
        )
        AtomicFile.write(
            target,
            SmokeReachJson.render(project, decision, detection) { scrubber.scrub(it.replace('\\', '/')) },
        )
        logger.lifecycle("TestImpact smoke: ${if (decision.skip) "skip" else "run"} (${decision.reason.id})")
    }

    /**
     * What the scripts of the smoke project and every directory above it, and the build logic, name; read when the first
     * narrowed data file asks.
     */
    private fun scriptNaming(service: SelectionInputsService, settingsRoot: Path): ScriptDataNaming {
        val top = service.topLevel(projectDirectory.get().asFile.toPath())
        val paths = RepoPaths(top)
        val project = paths.relativize(projectDirectory.get().asFile.toPath())
        val own = project?.let { ScriptNaming.scriptsAbove(if (it.isEmpty()) "x" else "$it/x") }
        return ScriptDataNaming(
            top,
            paths.relativize(settingsRoot),
            own ?: listOf(null),
            { script -> service.scriptContent(top, script) },
            { root -> service.logicSources(top, root) },
            { root, path -> service.namedByLogic(top, root, path) },
        )
    }

    private fun detection(universe: List<Path>, settingsRoot: Path): DetectionInput {
        val onPath = universe.mapTo(HashSet()) { it.toFile() }
        val sources = sourceRoots.files.map(File::toPath)
        return DetectionInput(
            projectDir = projectDirectory.get().asFile.toPath(),
            baseRef = baseRef.orNull,
            sourceRoots = sources,
            resourceRoots = resourceRoots.files.map(File::toPath),
            classOutputDirs = universe,
            buildLogicRoots = SelectionRun.BUILD_LOGIC_DIRECTORIES.map(settingsRoot::resolve),
            conventionalRoots = true,
            ownSourceRoots = SelectionRun.ownSources(sourceSets.get(), onPath).distinct().map(File::toPath),
            settingsDir = settingsRoot,
        )
    }

    private fun redMemory(): RedState {
        val all = states.get().values.map { RedStateFile.read(it.asFile.toPath()) }
        if (all.isEmpty()) return RedState.NONE
        return RedState.NONE.copy(
            fullRunRequired = all.any { it.fullRunRequired },
            red = all.flatMapTo(sortedSetOf()) { it.red },
            unknownFailure = all.any { it.unknownFailure },
        )
    }

    private fun projectPath(): String = path.substringBeforeLast(':').ifEmpty { ":" }
}
