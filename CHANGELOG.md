# Changelog

All notable changes to this project are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/). Release headings carry the version that is tagged `v<version>`; the release workflow publishes the section of the tagged version.

## [Unreleased]

### Added

- The Gradle property `-PtestImpact.baseRef=<ref>` sets the git ref the changes are measured against for one run and takes precedence over `baseRef` in the `testImpact` block; `--base` of `testImpactReport` still wins. A commit of the branch works as a base. See [Configuration](https://github.com/Aquatic-gg/TestImpact/wiki/Configuration).
- `incremental` (opt-in, off by default; also `-PtestImpact.incremental` and `TEST_IMPACT_INCREMENTAL`): after a green run a Test task remembers the tree it verified, and the next run selects only the tests that files changed since then reach; every full-run rule still looks at the full git diff. The console line and `report.json` (new per-task key `incremental`, schema version unchanged) name the snapshot compared with. See [Modes and red runs](https://github.com/Aquatic-gg/TestImpact/wiki/Modes-and-red-runs).
- `resultCache` (opt-in, off by default; also `-PtestImpact.resultCache` and `TEST_IMPACT_RESULT_CACHE`): a `Test` task in mode `auto` leaves out the test classes that passed in at least 3 builds with the same class closure, libraries, JVM arguments, filter, Java launcher and platform. The results are shared through the Gradle user home by every worktree of a repository. Classes that read the clock, a random source, the network or a container runtime, use reflection by name, or failed lately always run, and a run that left classes out writes no history marker or snapshot. `report.json` gets the per-task key `resultCache` (schema version unchanged). See [Result cache](https://github.com/Aquatic-gg/TestImpact/wiki/Result-cache).
- `resultCacheTrust` (also `-PtestImpact.resultCacheTrust` and `TEST_IMPACT_RESULT_CACHE_TRUST`): vouch for `clock`, `random` or a class pattern so the result cache reuses classes above production code that reads them. The report (`resultCache.tainting` in `report.txt` and `report.json`, not the console) names the classes that keep the most test classes from having a key, with the first call of each group.
- Per-class test durations: every `Test` task records them in `build/testimpact/durations/<task>.txt` (a damaged or foreign-version file is ignored with one warning), `report.json` lists the slowest classes (new per-task key `durations`, schema version unchanged), and the opt-in `order` setting (also `-PtestImpact.order` and `TEST_IMPACT_ORDER`) starts the selected classes red first, then the fastest, on JUnit Jupiter 5.8 or newer. The set of classes is unchanged. See [Run order and durations](https://github.com/Aquatic-gg/TestImpact/wiki/Modes-and-red-runs#run-order-and-durations).
- The duration file is version 2 (it still reads version 1) and records per class how many runs measured it and its fastest and slowest time; the report adds `long pole`, `alwaysRun` cost and `spread` lines and the per-task `durations` keys `longPole`, `alwaysRun` and `spread` (additive, schema version unchanged). See [File format](https://github.com/Aquatic-gg/TestImpact/wiki/Modes-and-red-runs#file-format).
- `autoForks` (opt-in, off by default; also `-PtestImpact.autoForks` and `TEST_IMPACT_AUTO_FORKS`): a Test task with the default `maxParallelForks` gets a fork count computed from the recorded class durations, never above the cores, the idle cores or `--max-workers`, and, with several forks, orders the classes red first, then longest first inside each fork (Gradle deals the classes to the forks round-robin, so this does not shorten a fork). A module bound by one long class keeps its count (`long-pole-bound`). See [Fork count from durations](https://github.com/Aquatic-gg/TestImpact/wiki/Modes-and-red-runs#fork-count-from-durations).
- The report names classes that fail only when forked (`not fork-safe`) and shows the fork decision (per-task `durations` keys `forks` and `notForkSafe`, additive, schema version unchanged). See [Report and JSON schema](https://github.com/Aquatic-gg/TestImpact/wiki/Report-and-JSON-schema).
- With both `resultCache` and `order` or `autoForks` on, the classes the result cache leaves out are neither ordered nor counted for the fork count, in the run and in the report.

### Changed

- The result cache sorts what a class reads into the groups duration, clock, random, network and container. A test class refuses for every group; any other class ignores `System.nanoTime`, and a fixed-seed `Random` or a pure `java.net.URI` no longer counts. The default stays strict for the clock, random, network and container reads outside the test roots.
- The result cache no longer refuses a class for what a class reads that it reaches only through a folded constant or an erased typealias: no code of the definer runs there. The definer's bytes stay part of the key, so keys recorded before are unchanged. The remaining blockers are listed on [Known gaps](https://github.com/Aquatic-gg/TestImpact/wiki/Known-gaps#result-cache).

### Changed

- The quick phase stops at the first failing test, and the red classes that did not run stay red; a full run stopped by `failFast` likewise keeps the red classes it did not finish. The state file gets the optional key `quick-not-run`, `report.json` the key `redMemory.quickNotRun` (schema version unchanged), and the message names how many classes did not run. `quickFailFast = false` in the `testImpact` block restores the old behaviour. See [Modes and red runs](https://github.com/Aquatic-gg/TestImpact/wiki/Modes-and-red-runs#red-runs).

- The recall harness measures the `incremental` narrowing in five snapshot states (fresh, stale, absent, another worktree, another base) next to the git-diff selection, fails on any escape or on a state it did not reach, and reports counts and recall per mode. See [Recall and validation](https://github.com/Aquatic-gg/TestImpact/wiki/Recall-and-validation).

## [0.1.0] - 2026-12-02

### Added

- A changed resource is mapped to the classes that read it (constant or inline paths, normalised names, placeholders, descriptors) instead of running the task in full; resource folders outside the conventional layout and constants of `compileOnly` project dependencies are followed, and anything unknown or a gone resource runs in full with `resource-change`. A constant folded into an unreadable class falls back to a full run. The recall report counts the full runs per rule and the `wide-change` counterfactual. See [Known gaps](https://github.com/Aquatic-gg/TestImpact/wiki/Known-gaps).
- Test selection from the compiled bytecode dependencies, extended by class names found in scanned resources and by `dynamicPackages` for reflection. See [How tests are selected](https://github.com/Aquatic-gg/TestImpact/wiki/How-tests-are-selected).
- Fallback to a full run when the analysis is uncertain, with one rule id per case (`no-base`, `dependency-change`, `toolchain-change`, `build-logic`, `wide-change` and the others). See [Full-run rules](https://github.com/Aquatic-gg/TestImpact/wiki/Full-run-rules).
- Modes `auto`, `full` and `off`, set by Gradle property, environment variable or the `testImpact` block. See [Mode](https://github.com/Aquatic-gg/TestImpact/wiki/Modes-and-red-runs#mode).
- The `testImpactReport` task and the JSON report, schema version 1, that explain why a test was chosen or skipped. See [Report](https://github.com/Aquatic-gg/TestImpact/wiki/Report-and-JSON-schema#report).
- Red-run memory: failed classes are remembered, a quick phase reruns them before the full run, and only a green full run clears the memory. See [Red runs](https://github.com/Aquatic-gg/TestImpact/wiki/Modes-and-red-runs#red-runs).
- History marker per test task, so a task without an earlier full run starts with `first-run`. See [History marker](https://github.com/Aquatic-gg/TestImpact/wiki/Full-run-rules#history-marker).
- Analysis cache for class files, keyed by content. See [Analysis cache](https://github.com/Aquatic-gg/TestImpact/wiki/Analysis-cache).
- Recall harness that injects faults into a bundled corpus or another project and compares the selection with real builds. See [Recall](https://github.com/Aquatic-gg/TestImpact/wiki/Recall-and-validation#recall).
- Compatibility matrix: the tests run on JDK 17, 21 and 25 against the oldest supported, the previous and the newest Gradle version. See [Requirements](https://github.com/Aquatic-gg/TestImpact/wiki/Getting-started#requirements).
- Plugin Portal metadata and a `publishDryRun` task that publishes to a local staging repository and validates the plugin.
