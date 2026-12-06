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
 * when smoke reach is not configured.
 * @property patterns the `roots` class name patterns, same syntax as `alwaysRun`.
 * @property red the memory of the project's Test tasks; a red or owed task forces a run.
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
    val descriptors: (List<Path>) -> DescriptorRoots = SmokeRoots::read,
)
