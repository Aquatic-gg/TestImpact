# Changelog

All notable changes to this project are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/). The project has not published a release yet.

## [Unreleased]

### Added

- Test selection from the compiled bytecode dependencies, extended by class names found in scanned resources and by `dynamicPackages` for reflection. See [How tests are selected](README.md#how-tests-are-selected).
- Fallback to a full run when the analysis is uncertain, with one rule id per case (`no-base`, `dependency-change`, `toolchain-change`, `build-logic`, `wide-change` and the others). See [Full-run rules](README.md#full-run-rules).
- Modes `auto`, `full` and `off`, set by Gradle property, environment variable or the `testImpact` block. See [Mode](README.md#mode).
- The `testImpactReport` task and the JSON report, schema version 1, that explain why a test was chosen or skipped. See [Report](README.md#report).
- Red-run memory: failed classes are remembered, a quick phase reruns them before the full run, and only a green full run clears the memory. See [Red runs](README.md#red-runs).
- History marker per test task, so a task without an earlier full run starts with `first-run`. See [History marker](README.md#history-marker).
- Analysis cache for class files, keyed by content. See [Analysis cache](README.md#analysis-cache).
- Recall harness that injects faults into a bundled corpus or another project and compares the selection with real builds. See [Recall](README.md#recall).
- Compatibility matrix: the tests run on JDK 17, 21 and 25 against the oldest supported, the previous and the newest Gradle version. See [Requirements](README.md#requirements).
- Plugin Portal metadata and a `publishDryRun` task that publishes to a local staging repository and validates the plugin.
