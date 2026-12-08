# TestImpact

A Gradle plugin that runs only the tests a change can reach.

## Problem

In a large build, any change reruns every test. Most of those tests cannot be affected by the change, so the wait is wasted.

## Promise

TestImpact selects the tests that can reach what changed. It does this from the compiled bytecode dependencies plus what bytecode cannot show. The selection is deterministic and code-driven: the same inputs always give the same tests. It needs no network access and uses no AI.

## Guarantees

- When the analysis is uncertain, it runs everything.
- A full run is always available and is never removed.
- Every selection can be explained: you can see why a test was chosen or skipped.

Some links between code and tests do not show up in bytecode, so selection can miss them, for example reflection with computed names, class names in resources that are not scanned, a non-JVM file outside `src/<set>/`, and external state; the list is on [Known gaps](https://github.com/Aquatic-gg/TestImpact/wiki/Known-gaps). Run the full suite on your main branch and before a release. Treat selection as a fast feedback loop, not a replacement for the full run.

## Usage

The plugin id is `gg.aquatic.testimpact`. Releases are on the Gradle Plugin Portal; [Getting started](https://github.com/Aquatic-gg/TestImpact/wiki/Getting-started) shows the installation and how to resolve an unreleased change from a checkout of this repository.

```kotlin
plugins {
    id("gg.aquatic.testimpact")
}
```

That is all the setup. Each `Test` task of a project that applies the plugin gets a `testImpactSelect<Name>` task that runs before it, decides which test classes the changes can reach and prints one line:

```
TestImpact :app:test: changed 3, selected 5 of 120 test classes
TestImpact :app:integrationTest: changed ?, selected all test classes, full: no-base: <detail>
```

Anything uncertain runs the whole task, and the line says why after `full:`; a changed build script always does. `./gradlew testImpactReport` shows what would be selected and why, and runs no test.

Every `Test` task also records how long each test class took in `build/testimpact/durations/<task>.txt`; `testImpactReport` lists the slowest classes, and `order = true` (or `-PtestImpact.order=true`) starts the red classes first, then the fastest. `clean` deletes the file with the rest of `build/`. See [Run order and durations](https://github.com/Aquatic-gg/TestImpact/wiki/Modes-and-red-runs#run-order-and-durations). With `autoForks = true` the task also derives its `maxParallelForks` from those durations, see [Fork count from durations](https://github.com/Aquatic-gg/TestImpact/wiki/Modes-and-red-runs#fork-count-from-durations).

## Documentation

The reference lives in the [wiki](https://github.com/Aquatic-gg/TestImpact/wiki):

- [Getting started](https://github.com/Aquatic-gg/TestImpact/wiki/Getting-started): installation, usage in detail, requirements
- [Configuration](https://github.com/Aquatic-gg/TestImpact/wiki/Configuration): the `testImpact` block
- [Modes and red runs](https://github.com/Aquatic-gg/TestImpact/wiki/Modes-and-red-runs): `auto`, `full`, `off` and what follows a failed run (the quick phase stops at its first failure, `quickFailFast`)
- [How tests are selected](https://github.com/Aquatic-gg/TestImpact/wiki/How-tests-are-selected)
- [Full-run rules](https://github.com/Aquatic-gg/TestImpact/wiki/Full-run-rules): every reason the whole task runs
- [Report and JSON schema](https://github.com/Aquatic-gg/TestImpact/wiki/Report-and-JSON-schema)
- [Result cache](https://github.com/Aquatic-gg/TestImpact/wiki/Result-cache): leaves out the test classes that already passed with the same inputs, and names the classes that keep others from being reused
- [Analysis cache](https://github.com/Aquatic-gg/TestImpact/wiki/Analysis-cache)
- [Recall and validation](https://github.com/Aquatic-gg/TestImpact/wiki/Recall-and-validation): the measurement that the selection never drops a failing test
- [Smoke reach](https://github.com/Aquatic-gg/TestImpact/wiki/Smoke-reach): `testImpactSmokeReach` says whether a change can reach a class a smoke server loads, the `smoke` block, the roots and every condition that forces `run`
- [Known gaps](https://github.com/Aquatic-gg/TestImpact/wiki/Known-gaps)
- [Troubleshooting](https://github.com/Aquatic-gg/TestImpact/wiki/Troubleshooting)

## Requirements

- Gradle 9.0 or newer (9.1 or newer when Gradle itself runs on JDK 25)
- JDK 17 or newer

The supported versions and what the plugin does on them are on [Getting started](https://github.com/Aquatic-gg/TestImpact/wiki/Getting-started#requirements).

## Build

```
./gradlew build
```

`./gradlew build -Ptestimpact.testJava=21` runs the tests on another JDK (17 to 25; a newer JDK needs its Gradle floor added to `CompatMatrix` first).

```
./gradlew :plugin:recallTest
./gradlew :plugin:recall -Precall.seed=20260101
./gradlew :plugin:recall -Precall.project=<path>
```

The first runs the recall harness on the bundled corpus and its self-test (see [Recall and validation](https://github.com/Aquatic-gg/TestImpact/wiki/Recall-and-validation)); the others re-run it with a seed or on another project.

The documentation source is `docs/wiki/`. It is mirrored to the wiki by hand with `scripts/mirror-wiki.sh`; see [CONTRIBUTING.md](CONTRIBUTING.md).

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md) for building, testing and the code rules.

## Changelog

See [CHANGELOG.md](CHANGELOG.md).

## License

Apache License 2.0. See [LICENSE](LICENSE).
