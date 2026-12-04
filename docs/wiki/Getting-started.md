# Getting started

## Installation

The plugin id is `gg.aquatic.testimpact`. Once a release is on the Gradle Plugin Portal, apply it from there:

```kotlin
plugins {
    id("gg.aquatic.testimpact") version "<version>"
}
```

No release has been published yet; see [Changelog](https://github.com/Aquatic-gg/TestImpact/blob/master/CHANGELOG.md) for released versions once there are any. Until then, build the plugin from a checkout of this repository and resolve it from the repository it stages:

```
./gradlew publishDryRun
```

This publishes the plugin and its marker to `plugin/build/staging-repo` inside the checkout without contacting the Plugin Portal. In the `settings.gradle.kts` of the project that should use it, add that directory as a plugin repository, ahead of the Portal (the plugin's own dependencies still come from there):

```kotlin
pluginManagement {
    repositories {
        maven { url = uri("<path to the checkout>/plugin/build/staging-repo") }
        gradlePluginPortal()
    }
}
```

Then apply the plugin with the version the checkout is at, `0.1.0-SNAPSHOT` (the `version` in its `gradle.properties`):

```kotlin
plugins {
    id("gg.aquatic.testimpact") version "0.1.0-SNAPSHOT"
}
```

Run `publishDryRun` again after pulling changes to replace the staged copy; each run empties `plugin/build/staging-repo` first. Requirements are listed under [Requirements](#requirements).

## Usage

```kotlin
plugins {
    id("gg.aquatic.testimpact")
}
```

That is all the setup. Apply the plugin in every project whose tests should be selected, for example from a convention plugin. Each `Test` task of that project, including custom test suites, gets a `testImpactSelect<Name>` task that runs before it, decides which test classes the changes can reach and prints one line:

```
TestImpact :app:test: changed 3, selected 5 of 120 test classes
TestImpact :app:integrationTest: changed ?, selected all test classes, full: no-base: <detail>
```

- Changes are the files that differ from the merge base with `baseRef`, committed or not, plus untracked files. A tree without changes selects nothing, so the tasks are skipped, unless `alwaysRun` names classes.
- A task whose selection is empty is skipped, the build still succeeds.
- Anything uncertain runs the whole task and the line says why after `full:`; the ids are listed under [Full-run rules](Full-run-rules.md). A failure inside the plugin does the same.
- The selection is an input of the `Test` task, so a partial run is never reused as the result of a full one, from the up-to-date check or the build cache.
- `--tests` on the command line wins: the task runs what `--tests` names and nothing is selected away. `--tests` given for any task of the build makes every `Test` task of the build run in full, because the plugin cannot tell which task the option is meant for. A `filter { }` in the build script stays in force together with the selection; classes it excludes are not run and an empty intersection does not fail the build.
- A test the IDE or the Tooling API launches (`includeTest`, a single test run from an IDE) is treated like `--tests`: the task keeps the tests that run names and the selection does not touch it. The plugin cannot see that request when the task graph is built, so the line for the task may still show a selection; set `TEST_IMPACT=off` to switch the plugin off for such runs. A filter added after the configuration, other than through `--tests`, makes the `Test` task run in full (the filter's tests, not the selection), and the build logs one `TestImpact <task>: the test filter was changed after configuration` line for it. `--tests` is not such a filter and logs no such line.
- `-x testImpactSelect<Task>` leaves the selection out: that `Test` task then runs in full, also when an earlier build left a selection behind.
- In a composite build (`includeBuild`) every `Test` task is told apart by its path in the whole build tree, such as `:incl:test`, so a task of an included build never takes the selection, result hand-off or quick-phase outcome of a task with the same name in another build. `-x :incl:testImpactSelectTest` leaves the selection out of the included build's task only; the root build's `:test` keeps its own.
- Git is read once per build and repository, not once per `Test` task, and the class files of a root are scanned once however many tasks have it on their classpath.
- On a detached HEAD, which is what a pull-request checkout of most CI systems is, the changes are measured only when `baseRef` is set and resolves. Without `baseRef` the whole task runs (`no-base`), because the default candidates are guesses that suit a checked-out branch.
- Changes in other modules are found through the conventional layout `src/<set>/java`, `src/<set>/kotlin` and `src/<set>/resources`. A changed source file whose classes the task's class graph does not know, such as a test of another module, does not affect that task. A Java or Kotlin file outside every known layout runs the full task, and so does a resource change in a resource folder of the task's own project or a change of build logic. A resource folder that another module adds outside the conventional layout (for example `srcDir("config")` in a library) is not known to the task; see [Known gaps](Known-gaps.md). Build logic is a build script, `buildSrc`, `build-logic` and `gradle` next to the settings file, and any file of a nested build below it, that is a directory with its own settings file such as an included build.
- Only `Test` tasks that exist after the project is evaluated are wired. A task created later runs as without the plugin.

## Requirements

- Gradle 9.0 or newer (9.1 or newer when Gradle itself runs on JDK 25)
- JDK 17 or newer

The tests run on JDK 17, 21 and 25 against three Gradle versions: the oldest supported one, the last release of the previous minor line and the newest stable release. The versions are listed in `gradle/libs.versions.toml`. When a new minor line is released, the newest version moves and the previous one becomes the last release of the line before it. Once a new major version is stable, the list holds the newest release of each of the last two majors. The floor moves only in a plugin minor release, with a note. Gradle 8 is not supported: the Kotlin embedded in Gradle 9.0 is the lowest the plugin's API can rely on.

Behaviour on these versions:

- The configuration cache is supported, and the selection is computed when the build runs, so an edit between two builds changes it even when the cache entry is reused.
- Isolated projects are compatible.
- The selection is part of the cache key of each `Test` task: a clean build with the same selection restores the task from the build cache, also in another checkout, and a different selection runs it.
- `testImpactSelect<Task>` and `testImpactReport` are never up to date or cached and run on every build.
- `testImpactBaseline` publishes the baseline of the base ref for other worktrees of the repository and is never up to date; see [Modes and red runs](Modes-and-red-runs.md). It needs a base ref that resolves locally, and a user task of that name clashes with it.
