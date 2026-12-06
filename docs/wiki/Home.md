# TestImpact

A Gradle plugin that runs only the tests a change can reach.

This wiki holds the reference documentation. The [README](https://github.com/Aquatic-gg/TestImpact#readme) has the problem, the promise and the guarantees.

## Status

Early development. Every Test task of a project that applies the plugin runs only the selected classes; `mode = "off"` restores the stock behaviour. The `testImpactReport` task shows what would be selected. A red run is followed by a quick run of the failed classes and then a full run; see [Red runs](Modes-and-red-runs.md#red-runs).

## Pages

- [Getting started](Getting-started.md): installation, the one-line usage and what the console line means, requirements
- [Configuration](Configuration.md): the `testImpact` block
- [Modes and red runs](Modes-and-red-runs.md): `auto`, `full` and `off`; what happens after a failed run
- [How tests are selected](How-tests-are-selected.md): the dependency graph and the links bytecode cannot show
- [Full-run rules](Full-run-rules.md): every reason the whole task runs, and the history marker
- [Report and JSON schema](Report-and-JSON-schema.md): `testImpactReport` and the layout of `report.json`
- [Analysis cache](Analysis-cache.md): the class file cache and its limits
- [Recall and validation](Recall-and-validation.md): measuring that the selection never drops a failing test
- [Smoke reach](Smoke-reach.md): whether a change can reach a class the smoke server loads
- [Known gaps](Known-gaps.md): what the selection can miss
- [Troubleshooting](Troubleshooting.md): flaky tests, CI running everything, why a task ran in full
