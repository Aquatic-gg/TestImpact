package gg.aquatic.testimpact.smoke

import gg.aquatic.testimpact.change.ChangeDetection
import gg.aquatic.testimpact.escalation.state.RedState
import gg.aquatic.testimpact.graph.ClassGraphResult
import gg.aquatic.testimpact.graph.ClassGraphScanner
import gg.aquatic.testimpact.seed.SeedResult
import gg.aquatic.testimpact.seed.SeedRules
import gg.aquatic.testimpact.seed.SeedScanner
import java.nio.file.Path

/**
 * Everything [SmokeReach.decide] needs, with the readers of class files as functions so a caller can share their
 * memoised results with the Test tasks.
 *
 * @property universe class directories and jars the smoke server loads: its plugin jars and the harness classpath; empty
 * when smoke reach is not configured. The nested implementation jars of its plugin jars are expanded into it.
 * @property nested each expanded nested jar of the universe to the jar that holds it.
 * @property nestedProblems nested jars that could not be expanded; any of them leaves the reach unknown.
 * @property patterns the `roots` class name patterns, same syntax as `alwaysRun`.
 * @property red the memory of the project's Test tasks; a red or owed task forces a run.
 * @property dataNamed whether a build script or the build logic names a data file at a repo-relative path; the default
 * names every file, so a data file keeps the unknown-file answer unless the caller reads the scripts.
 * @property rules the user's dynamic packages; its `alwaysRun` does not apply to roots.
 */
internal class SmokeRequest(
    val universe: List<Path>,
    val patterns: Collection<String>,
    val detection: ChangeDetection,
    val red: RedState,
    val rules: SeedRules = SeedRules.NONE,
    val scan: (List<Path>) -> ClassGraphResult = { ClassGraphScanner.scan(it) },
    val seedScan: (List<Path>) -> SeedResult = { SeedScanner.scan(it, emptyList()) },
    val entryScan: (List<Path>) -> SeedResult = { SeedScanner.scan(it, emptyList(), entriesOnly = true) },
    val descriptors: (List<Path>, Map<Path, Path>) -> DescriptorRoots = SmokeRoots::read,
    val nested: Map<Path, Path> = emptyMap(),
    val nestedProblems: List<String> = emptyList(),
    val dataNamed: (path: String) -> Boolean = { true },
)
