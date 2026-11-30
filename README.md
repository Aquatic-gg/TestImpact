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

## Not guaranteed

Some links between code and tests do not show up in bytecode, so selection can miss them:

- Tests that reach code only through reflection with computed names.
- Class names inside resources that are not scanned. Scanned are files under `META-INF/` (except `.kotlin_module` and signature files `.SF`, `.RSA`, `.DSA`, `.EC`) and files with the extension `yml`, `yaml`, `properties`, `json`, `xml`, `conf`, `toml`, `txt` or `mf`; other resources count by path only.
- Reflection on classes outside the package of the reflecting class that is not listed in `dynamicPackages`.
- External state such as databases, files outside the build, and the environment.
- Non-JVM tests.

Run the full suite on your main branch and before a release. Treat selection as a fast feedback loop, not a replacement for the full run.

## Installation

The plugin id is `gg.aquatic.testimpact`. Once a release is on the Gradle Plugin Portal, apply it from there:

```kotlin
plugins {
    id("gg.aquatic.testimpact") version "<version>"
}
```

No release has been published yet; see [Changelog](#changelog) for released versions once there are any. Until then, build the plugin from a checkout of this repository and resolve it from the repository it stages:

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
- Anything uncertain runs the whole task and the line says why after `full:`; the ids are listed under Full-run rules. A failure inside the plugin does the same.
- The selection is an input of the `Test` task, so a partial run is never reused as the result of a full one, from the up-to-date check or the build cache.
- `--tests` on the command line wins: the task runs what `--tests` names and nothing is selected away. `--tests` given for any task of the build makes every `Test` task of the build run in full, because the plugin cannot tell which task the option is meant for. A `filter { }` in the build script stays in force together with the selection; classes it excludes are not run and an empty intersection does not fail the build.
- A test the IDE or the Tooling API launches (`includeTest`, a single test run from an IDE) is treated like `--tests`: the task keeps the tests that run names and the selection does not touch it. The plugin cannot see that request when the task graph is built, so the line for the task may still show a selection; set `TEST_IMPACT=off` to switch the plugin off for such runs. A filter added after the configuration, other than through `--tests`, makes the `Test` task run in full (the filter's tests, not the selection), and the build logs one `TestImpact <task>: the test filter was changed after configuration` line for it. `--tests` is not such a filter and logs no such line.
- `-x testImpactSelect<Task>` leaves the selection out: that `Test` task then runs in full, also when an earlier build left a selection behind.
- Git is read once per build and repository, not once per `Test` task, and the class files of a root are scanned once however many tasks have it on their classpath.
- On a detached HEAD, which is what a pull-request checkout of most CI systems is, the changes are measured only when `baseRef` is set and resolves. Without `baseRef` the whole task runs (`no-base`), because the default candidates are guesses that suit a checked-out branch.
- Changes in other modules are found through the conventional layout `src/<set>/java`, `src/<set>/kotlin` and `src/<set>/resources`. A changed source file whose classes the task's class graph does not know, such as a test of another module, does not affect that task. A Java or Kotlin file outside every known layout runs the full task, and so does a resource change in a resource folder of the task's own project or a change of build logic. A resource folder that another module adds outside the conventional layout (for example `srcDir("config")` in a library) is not known to the task; see Known gaps. Build logic is a build script, `buildSrc`, `build-logic` and `gradle` next to the settings file, and any file of a nested build below it, that is a directory with its own settings file such as an included build.
- Only `Test` tasks that exist after the project is evaluated are wired. A task created later runs as without the plugin.

### Mode

`mode` is `auto` (default), `full` or `off`. The first of these that is set wins:

1. the Gradle property `-PtestImpact=<mode>`
2. the environment variable `TEST_IMPACT=<mode>`
3. `testImpact { mode = "<mode>" }`
4. `auto`

- `auto` selects.
- `full` runs every test and still prints the line, so builds can be compared.
- `off` adds no selection task, input or action to the `Test` tasks. Gradle behaves as without the plugin for them, including build cache hits. `testImpactReport` stays available and reports `MODE_OFF`.

The value is trimmed and not case-sensitive. A value that is none of these fails the build with a message naming where it came from.

### Red runs

A selected run that is green proves little when an earlier run was red. The plugin remembers the failures of every `Test` task and follows them up before it trusts a green result.

- **Memory.** When a run of a `Test` task fails, the failing classes are written to `build/testimpact/escalation/<task>.state`, and a full run is owed. A crashed test JVM counts the same, even when no class can be named, and so does a failure whose class name cannot be stored (see below; the state is then marked `unknown-failure=true`). Only a run that reaches its end updates the memory: a build that dies mid-run leaves `last-result=running` and keeps what was owed before.
- **Quick phase.** In mode `auto`, with a full run owed, `test` first runs its companion task `testImpactQuick<Name>` (`testImpactQuickTest` for `test`). It runs the red classes and the classes the selection picked, and nothing else.
- **Stop on red.** When the quick phase is still red, `test` fails before the full run, naming the classes, the report of the quick task and how to skip it. This holds under `--continue` and `--parallel`.
- **Full run.** When the quick phase is green, `test` runs every class. Only a green full run clears the memory. While a full run is owed, `test` is not up to date and is not taken from or stored in the build cache, and the quick task is never up to date or cached. The quick task runs with the fork settings, classpath, test framework options and filters of `test`; its JVM argument providers are not copied, so a provider the build adds to every `Test` task (a coverage agent, say) is added once, by that rule.
- **The quick task by name.** `gradle testImpactQuickTest` (or an abbreviation of it) without `test` fails on a red class; as the first phase of `test` it only reports, and `test` stops the build.
- **Launchers and `--tests`.** A run that names tests (`--tests`, an IDE or Tooling API launch of single tests) runs exactly those and skips the quick phase. A run that names no task skips it too, because a Tooling API test launch and a run of the build's `defaultTasks` look the same at configuration time; the full run still happens. A green run of that kind leaves the memory as it was; a red one adds its failed classes to it and keeps the full run owed. Such a run may be up to date or taken from the build cache like any other, and then it writes nothing.
- **`mode`.** `full` skips the quick phase and runs every test. `off` adds no quick task and no state file.

The state file is plain text, one `key=value` line each, UTF-8, with the header `testimpact-escalation 1`:

```
testimpact-escalation 1
full-run-required=true
unknown-failure=false
last-phase=quick
last-result=green
red=app.CalcTest
```

`last-phase` is `quick`, `partial` (a run narrowed by `--tests` or by the selection) or `full`; `last-result` is `running`, `green` or `red`. Only `full-run-required=false` with `last-phase=full` and `last-result=green` is a verdict, so a build stopped during a phase leaves `last-result=running`, which is no verdict. The file is written only when a `Test` task actually runs: a build in which the task is up to date, taken from the build cache or skipped leaves it as it was. Any JVM class name is stored, such as a Kotlin class named with backticks (spaces, parentheses); nested and generated classes are recorded under their outer class. Not stored are an empty name, one longer than 1,024 characters, one with a line break, control or format character, or an unpaired surrogate, one with `;`, `[`, `/` or `*`, more than 10,000 red classes, and anything past 1 MiB; the classes left out are recorded as `unknown-failure=true`. A file that is damaged, too large, of another version or holding such a name counts as a full run owed, with one warning. `clean` deletes the file and so the memory.

`testImpactQuick<Name>` is a `Test` task that copies the settings of the task it follows through public API: JVM arguments, system properties, environment, heap size, classpath and test classes, test framework and its options, includes, excludes, filters, forks and the Java launcher, and the task's `dependsOn`. It does not copy `doFirst` or `doLast` actions, listeners, services or properties set through build-specific code, so a test that needs one of those can fail in the quick phase only; the verdict always comes from the task itself, and `-x testImpactQuick<Name>` skips the quick phase. A `useJUnitPlatform()` that the build script applies to the task after the quick task was created is not seen by the quick task, which is created when the task graph is made.

## Configuration

```kotlin
testImpact {
    mode = "auto"
    baseRef = "origin/main"
    wideChangePercent = 60
    wideChangeMinClasses = 12
    dynamicPackages.add("com.example.plugins")
    alwaysRun.add("*IntegrationTest")
}
```

- `mode`: see [Mode](#mode).
- `baseRef`: the git ref the changes are measured against. Default: not set, the first of `origin/HEAD`, `origin/main`, `origin/master`, `main` and `master` that exists; none of them, or no git repository, runs the full task. An empty value counts as not set. At most 255 characters, no whitespace or control characters, no leading `-`, and no `..` at either end.
- `wideChangePercent`, `wideChangeMinClasses`: when the selection holds more than `wideChangePercent` percent (1 to 100, default 60) of at least `wideChangeMinClasses` test classes (0 to 1,000,000, default 12), the whole task runs instead, with the reason `wide-change`.

- `dynamicPackages`: packages whose classes are loaded or called by name in ways bytecode cannot show. A class counts as reflecting when it calls `Class.forName` or another `Class` or `ClassLoader` lookup by name, `ServiceLoader`, `MethodHandles.Lookup`, `java.lang.reflect` (except `Array`), `kotlin.reflect.full` / `kotlin.reflect.jvm`, or `call` / `callBy` on any `kotlin.reflect` type. Such a class is assumed to reach its own package and the packages below it. A change in a listed package, or below it, reaches every class that uses reflection, wherever it lives.
- `alwaysRun`: test classes that run whatever changed. A pattern is made of letters, digits, `_`, `$`, `.` and `*`, where `*` matches any sequence including dots. A pattern without a dot matches the simple class name.

`dynamicPackages` and `alwaysRun` accept at most 1000 entries of at most 512 characters. Invalid values of any property fail the build with a message naming the property and the value.

## How tests are selected

For every test task the plugin reads the compiled classes on the task's runtime classpath and builds a dependency graph from them. A change is mapped to the classes compiled from the changed file, and every test class that can reach one of them is selected.

- The graph follows project dependencies, test fixtures and custom test source sets, because it is built from the resolved test runtime classpath. Libraries from the Gradle user home and the local Maven repository are not scanned.
- A test that inherits from an abstract base class or interface is selected when the base changes, also when the base lives in another module or in test fixtures. An abstract base class or interface is never selected itself, its concrete subclasses are; a concrete base class is selected like any other test class.
- A change reached through a nested, inner or anonymous class selects the top-level test class that contains it.
- Links that bytecode cannot show are followed too: a class name in a string constant or a scanned resource, a `META-INF/services` file, and the classes of a listed `dynamicPackages` package. The record of a selected test in the result file of the task (`build/testimpact/selection/<task>.txt`) names the kind of link it went through; the console line does not print it.
- Test classes matching `alwaysRun` are selected in every automatic run, also when nothing changed.
- JUnit 4, JUnit Jupiter, the Vintage engine and Kotest are supported. A global extension or listener registration, or a Kotest project or package config (also through a base class), that a change reaches selects every test of the task.
- The result is "unknown", and the whole task runs, when the change cannot be mapped to classes (build logic, resources, unresolved sources, a changed source file that declares no classes such as `package-info.java`, unknown change detection), when the framework is TestNG or another runner, when a JUnit Platform engine is missing or not one of the supported ones, or when a service file, an archive or a classpath root cannot be read. Each of these cases has an id, see Full-run rules. A descriptor (a scanned text resource) over 8 MiB, or more than 512 MiB read from one classpath root also make it unknown.
- A class file that cannot be read (damaged, truncated, in a broken archive entry, or over 64 MiB) does not make the result unknown as long as its class name follows from its path. Its outgoing links are unknown, so the class is treated as depending on every changed class: when the task has any reachable change, the class counts as reached: the test classes that depend on it are selected (reason `UNREADABLE`) unless a real change already reaches them, the class itself is selected when it is a test class, and a change in its package selects every test class of the task. With a Kotest engine it may also be a project configuration, so it selects every test class like one. Such classes are listed under `tasks[].unreadable` in the report. A problem that is not tied to a class name, such as a corrupt archive, an unreadable root or a `module-info.class` the seed scan cannot read, still makes the result unknown.

Known gaps:

- A non-JVM file outside every `src/<set>/` tree and outside the build logic, for example a data file in a non-conventional directory next to `src`, is not seen as a change that matters.
- With `ignoreFailures = true` on a test task, a failed full run still counts as a green one for the history marker and writes it. The red-run memory above still records the failure and keeps a full run owed. A cached result cannot tell a green run from such a red one, and the red memory is not restored with it, so a full run restored from the build cache writes no marker for a task with `ignoreFailures = true`.
- Constants and inline function bodies of a project that is only a `compileOnly` dependency are folded into the class using them, so a change to them can be missed.
- A resource folder another module adds outside the conventional layout (for example `srcDir("config")` in `:lib`) is not classified: a change there does not select the tests of `:app` that read the file from the `lib` jar, in the build and in the report alike.
- A constant folded into an unreadable class from a changed class and re-exported from there to a third class is not followed.
- Project outputs that a build step transforms into the Gradle user home are not scanned.
- Frameworks that find tests by scanning the classpath, such as Cucumber or custom runners, are not understood.

## Full-run rules

A task runs in full, and the console line says `full: <id>`, in these cases. The report shows the same id in upper case with underscores.

| Id | Runs in full when |
| --- | --- |
| `analysis-error` | the analysis failed, for example the repository could not be read |
| `no-base` | the changes cannot be compared with a base commit: not a repository, no git, a shallow clone, no commit, a detached HEAD without `baseRef`, an unknown `baseRef` |
| `dependency-change` | a version catalog (`*.versions.toml`), a lock file (`*.lockfile`, such as `gradle.lockfile`) or a `verification-metadata.xml` changed, also on the old side of a rename |
| `toolchain-change` | `gradle/wrapper/gradle-wrapper.properties`, `gradle/wrapper/gradle-wrapper.jar`, `gradlew`, `gradlew.bat`, `gradle/gradle-daemon-jvm.properties`, `.java-version`, `.tool-versions`, `.sdkmanrc`, `mise.toml` or `.mise.toml` changed, or the Java launcher of the test task differs from the one of the last full run |
| `build-logic` | a build script, `buildSrc`, `build-logic` or another file of the build logic changed |
| `unknown-file-type` | a changed file inside a `src/<set>/` tree is not Java, Kotlin or a resource, for example `.proto`, or a `.java`, `.kt`, `.groovy` or `.scala` file lies outside every source root |
| `resource-change` | a resource file of the task's project changed |
| `no-index` | a changed source file resolves to no class, or an archive or a classpath root could not be read into the class graph (also more than 512 MiB read from one root), or the seed scan could not read a class file whose name cannot be derived from its path (`module-info.class`); a single unreadable class file does not cause it, see Selection |
| `first-run` | no earlier full run of this task is recorded |
| `wide-change` | the change reaches more than `wideChangePercent` of the test classes and at least `wideChangeMinClasses` |
| `not-recognised` | no selected class is recognised as a test class |
| `unsupported-framework` | the test framework is not supported |
| `unknown-engine` | a JUnit Platform engine is missing or not supported |
| `mode-full` | `mode` is `full` |
| `mode-off` | `mode` is `off`, the plugin leaves the task as it is |
| `user-tests` | the build was given `--tests` |

Changes to documentation and other files outside every `src/<set>/` tree and outside the build logic, such as `README.md`, do not trigger a rule. A file in a source root added by the build, for example a generated source directory, is treated like any other source file.

### History marker

After a green full run that the plugin decided, it writes `build/testimpact/history/<task>.properties` in the build directory of the project. It holds the Java launcher of the task. The next build selects only when the marker exists; a task without one, such as a new test suite, runs in full with `first-run` while the other tasks of the project still select. A full run that Gradle restores from the build cache writes it too. The exception is a task with `ignoreFailures = true`: its cached result may hide failures, so the next build after `clean` stays `first-run` and executes the tests. A subset run, a failed run, a `--tests` run and an up-to-date run do not write it, and a damaged marker counts as no history.

`clean` removes the marker, so the next build is `first-run`; the full run that follows writes it again, whether the tests execute or the result comes from the build cache. On CI the marker is only there when `build/testimpact/history` is restored from a cache; without it, every build starts with `first-run`.

The launcher is read from the toolchain of the test task. When it differs from the recorded one, the task runs in full with `toolchain-change`. If the launcher cannot be determined, the check is skipped.

## Report

`testImpactReport` shows what would be selected for the current changes, and why. For every Test task of its project it runs, at execution time, the same decision as the task's `testImpactSelect<Task>`: the change detection against the task's own source roots, the selection, `mode`, `--tests`, the wide-change rule and the fallback rules, with the settings of the `testImpact` block. It also reads the history marker of each task, so a project without one is reported as `FIRST_RUN`. It writes the result and runs no test.

Next to the selection it shows the red memory of each task, read from the task's state file (see [Red runs](#red-runs)); the report never changes the file. `result` stays the selection decision; `redMemory.fullRunRequired` says that a full run is owed whatever the selection or the `full` fallback rules decide. A task without a state file is `none`, a damaged file is `damaged` (a full run is owed); neither is a verdict, only `redMemory.verdict: true` is. `testImpactReport` is not ordered against the Test tasks, so it shows the memory and the history as they are at the moment it runs; run it before or after the tests, as wanted.

```
./gradlew testImpactReport
./gradlew testImpactReport --base main
./gradlew testImpactReport --explain com.example.FooTest
```

- `--base <ref>` compares with that git ref instead of the `baseRef` of the `testImpact` block, or the default bases when that is not set. It is checked like `baseRef` (at most 255 characters, no whitespace or control characters, no leading `-`, no `..` at either end), and an invalid ref fails the task. The report applies the same `alwaysRun` and `dynamicPackages` rules and the same resource links as the selection of a build; in `report.txt` a hop through such a link is named by its seed kind (for example `SERVICE`), in `report.json` by `path[].seed`.
- `--explain <class>` prints, for each Test task of the project, the chain from the changed file to the class, the rule that forced a full run, or that the class is not selected. A nested class is explained by its top-level class. An invalid class name fails the task.
- `changes` are the files the first task (by path) read; every task of the project reads the same files. `forced` is set when every task that read them is forced to a full run by the same rule decided from the change set; a rule that does not depend on the changes, such as `FIRST_RUN`, leaves it unset. When no task read the changes, because the project has no Test task or `mode` or `--tests` decided every task first, `changes.state` is `unknown` with the reason `NOT_ANALYSED`. In mode `off` each task is reported as a full run with the rule `MODE_OFF`.
- The files are `build/reports/testimpact/report.json` and `report.txt` of the project. The report lists only what the selection returns: a class that is not selected is not listed, so `--explain` says "not selected" for a class that no change reaches and for a name that is not a test class of the task.
- All paths are relative to the repository. Absolute paths in free text are shown as `<root>` (the settings directory), `<gradle-user-home>` and `<home>`.
- The report is deterministic: two runs on the same tree give the same `report.json` except the `durationsMs` values.

Sample `report.txt`:

```
base main 0123456 merge-base 0123456: 1 changed files
  a/src/main/java/a/Core.java
:c:test selected 1 of 2 test classes (2 recognised) in 12 ms
  c.ServiceTest <- a/src/main/java/a/Core.java: a.Core <-REFERENCE- b.Service <-REFERENCE- c.ServiceTest$Inner
  red memory: full run required, last quick red, red: c.ServiceTest
:f:test full run: a JUnit Platform engine is missing or not supported (UNKNOWN_ENGINE): f.FakeEngine
  red memory: none
analysis 85 ms (detection 60 ms, selection 25 ms)
```

### JSON schema, version 1

One line per field: path, type, meaning. `[]` marks the elements of an array, `?` a value that is `null` when it does not apply. Every field is always present.

```text json-schema-v1
schemaVersion | number | layout version of this file, 1
project | string | path of the project, `:` for the root
changes | object | what changed
changes.state | string | `known` or `unknown`
changes.baseRef | string? | the ref compared with
changes.baseCommit | string? | commit of the base ref
changes.mergeBase | string? | merge base of the base and HEAD
changes.reason | string? | why the changes are unknown
changes.detail | string? | detail of the reason
changes.files | array | changed files, sorted by path
changes.files[].path | string | repository-relative path
changes.files[].status | string | ADDED, MODIFIED, DELETED, RENAMED or UNTRACKED
changes.files[].kind | string | SOURCE, RESOURCE, BUILD_LOGIC or OTHER
changes.files[].classes | array | classes compiled from the file
changes.files[].classes[] | string | binary class name
forced | object? | the rule that forces a full run of every task
forced.reason | string | reason code
forced.text | string | sentence for the reason
forced.detail | string | what triggered it
tasks | array | Test tasks of the project, sorted by path
tasks[].path | string | task path
tasks[].result | string | `selected` or `full`
tasks[].rule | object? | why the task runs in full
tasks[].rule.reason | string | reason code
tasks[].rule.text | string | sentence for the reason
tasks[].rule.detail | string | what triggered it
tasks[].counts | object? | set when the result is `selected`
tasks[].counts.selected | number | selected test classes
tasks[].counts.recognised | number | candidates identified as tests by framework markers, over all candidate classes of the test roots
tasks[].counts.candidates | number | concrete top-level classes of the test roots
tasks[].tests | array | selected test classes, sorted by name; empty for a full run
tasks[].tests[].className | string | binary class name
tasks[].tests[].reason | string | REACHED, GLOBAL, ALWAYS_RUN or UNREADABLE
tasks[].tests[].recognised | boolean | the class is recognised as a test class
tasks[].tests[].changedFile | string | the changed file that started the path; for reason `UNREADABLE`, and for `GLOBAL` reached through an unreadable class (a Kotest stand-in, or a global class depending on one), it is the unreadable class file, or `archive!/entry`, or the changed file of a package-wide selection, without absolute paths
tasks[].tests[].seedClass | string | the class compiled from the changed file where the path starts; for reason `UNREADABLE`, and for `GLOBAL` reached through an unreadable class, the unreadable class
tasks[].tests[].reachedClass | string | the class reached: the test class or a class nested in it; for GLOBAL the class registering the extension
tasks[].tests[].path | array | edges from the seed class outward
tasks[].tests[].path[].from | string | the dependent class
tasks[].tests[].path[].to | string | the class it depends on
tasks[].tests[].path[].kind | string | SUPERTYPE, REFERENCE, INLINE, CONSTANT or TYPEALIAS
tasks[].tests[].path[].seed | string? | for a hop through a link bytecode does not show: SERVICE, CLASS_NAME, PACKAGE_NAME, DESCRIPTOR, RESOURCE_NAME, RESOURCE_LOADER or DYNAMIC
tasks[].unreadable | array | class files of the task that could not be read, sorted by name; also set for a full run decided by a wide change, empty when the analysis did not get that far
tasks[].unreadable[].className | string | binary class name derived from the entry path
tasks[].unreadable[].location | string | the class file, or `archive!/entry`, without absolute paths
tasks[].unreadable[].problem | string | why it could not be read
tasks[].durationsMs | object | time spent on the task
tasks[].durationsMs.selection | number | milliseconds
tasks[].redMemory | object | the red memory of the task, read from its state file
tasks[].redMemory.state | string | `none` (no file), `known` or `damaged` (the file cannot be trusted)
tasks[].redMemory.fullRunRequired | boolean | a full run is owed; true for `damaged`
tasks[].redMemory.unknownFailure | boolean | a failure no class could be named for is remembered; true for `damaged`
tasks[].redMemory.lastPhase | string? | `quick`, `partial` or `full`
tasks[].redMemory.lastResult | string? | `running`, `green` or `red`
tasks[].redMemory.verdict | boolean | the last run was a green full run with nothing owed; false for `none` and `damaged`
tasks[].redMemory.red | array | red classes, sorted
tasks[].redMemory.red[] | string | binary class name
totals | object | sums over the tasks
totals.tasks | number | Test tasks
totals.fullRunTasks | number | tasks that run in full
totals.selectedTests | number | selected test classes of the tasks with a selection
totals.candidates | number | test classes of the tasks with a selection
durationsMs | object | time spent on the analysis
durationsMs.detection | number | milliseconds
durationsMs.selection | number | milliseconds
durationsMs.total | number | milliseconds
```

Reason codes of `forced.reason` and `tasks[].rule.reason` are the ids of the Full-run rules in upper case with underscores: `ANALYSIS_ERROR`, `NO_BASE`, `DEPENDENCY_CHANGE`, `TOOLCHAIN_CHANGE`, `BUILD_LOGIC`, `UNKNOWN_FILE_TYPE`, `RESOURCE_CHANGE`, `NO_INDEX`, `FIRST_RUN`, `WIDE_CHANGE`, `NOT_RECOGNISED`, `UNSUPPORTED_FRAMEWORK`, `UNKNOWN_ENGINE`, `MODE_FULL`, `MODE_OFF`, `USER_TESTS`. `forced` is set when every task is forced by the same rule decided from the change set. Codes of `changes.reason`: `NOT_A_REPOSITORY`, `GIT_UNAVAILABLE`, `GIT_FAILED`, `NO_HEAD_COMMIT`, `DETACHED_HEAD`, `SHALLOW_CLONE`, `BASE_REF_NOT_FOUND`, `NO_MERGE_BASE`, `ANALYSIS_ERROR`, `NOT_ANALYSED`.

New fields and new codes may appear without a new version: ignore fields you do not know and treat a code you do not know as a full run. Removing or renaming a field, or changing what it means, raises `schemaVersion`.

## Status

Early development. Every Test task of a project that applies the plugin runs only the selected classes; `mode = "off"` restores the stock behaviour. The `testImpactReport` task shows what would be selected. A red run is followed by a quick run of the failed classes and then a full run; see [Red runs](#red-runs).

## Requirements

- Gradle 9.0 or newer (9.1 or newer when Gradle itself runs on JDK 25)
- JDK 17 or newer

The tests run on JDK 17, 21 and 25 against three Gradle versions: the oldest supported one, the last release of the previous minor line and the newest stable release. The versions are listed in `gradle/libs.versions.toml`. When a new minor line is released, the newest version moves and the previous one becomes the last release of the line before it. Once a new major version is stable, the list holds the newest release of each of the last two majors. The floor moves only in a plugin minor release, with a note. Gradle 8 is not supported: the Kotlin embedded in Gradle 9.0 is the lowest the plugin's API can rely on.

Behaviour on these versions:

- The configuration cache is supported, and the selection is computed when the build runs, so an edit between two builds changes it even when the cache entry is reused.
- Isolated projects are compatible.
- The selection is part of the cache key of each `Test` task: a clean build with the same selection restores the task from the build cache, also in another checkout, and a different selection runs it.
- `testImpactSelect<Task>` and `testImpactReport` are never up to date or cached and run on every build.

## Analysis cache

Class files are analysed once and the result is cached in `build/testimpact/class-cache` under the build's settings directory, keyed by the content of each class file. A cache written by another plugin version, or a damaged file, is rebuilt without a warning. A cache file unused for 7 days is deleted. To clear the cache, delete that directory; a `clean` task of the root project does not necessarily remove it.

An unchanged class file is not even read. Next to the content key the cache records what the file system reports for each file (size, modification and change time, device and inode; for a jar entry the jar's own stat plus the entry size and CRC), and a later scan that finds exactly the same values uses the recorded result. Any difference means the file is read and hashed as before, so the result never differs from a scan without the cache.

A stat is recorded only for a file last modified or changed more than 3 seconds before the scan started, which covers coarse timestamp granularity (FAT keeps 2 seconds) and files being written while the scan runs. A file system that reports no change time is trusted only when the modification time has a sub-second part, so a whole-second timestamp is always read again. Entry names that occur twice in one jar are always read.

Residual risks: where the platform has no change time (for example Windows), a tool that rewrites a file with different content of the same size and then restores the old modification time to the exact sub-second value is not noticed; the same holds on a remote file system whose clock runs more than 3 seconds behind the build machine, and on a network file system whose client caches attributes (NFS `actimeo`) a file edited from another client may still show its old stat for that time. To rule this out, clear the cache directory.

The first build after this format change (cache format 2) ignores the old files and fills the cache once more.

## Recall

A selection is only worth having if it never drops a test that would have failed. The recall harness measures that. It injects a small fault (a mutant) into a project, runs the whole test suite, and runs the selection for the same change. A mutant is caught when every test class that failed in the full run was also selected, and escaped when a failing class was left out.

Mutant kinds:

- `negate_condition`: flips a condition.
- `return_default`: replaces a returned value with a default.
- `remove_call`: deletes a call statement.
- `change_constant`: changes a constant.
- `change_inherited`: changes the body of an overriding member (a class that implements or extends a base), so tests of the base and of its other subclasses have to be selected.
- `change_resource`: changes a resource file.

Outcomes of a mutant:

- `CAUGHT`: the full run failed and the selection ran every failing class.
- `ESCAPED`: the full run failed in a class the selection did not run.
- `STILLBORN`: the mutated project did not compile; it takes no part in the ratios.
- `FLAKY`: an escape whose failure did not reproduce on a second full run.

A mutant that no test notices (`SURVIVED`), and one whose failure cannot be tied to a test class (`UNATTRIBUTED`), say nothing about the selection and are counted apart.

Ratios, over the mutants that compile and were killed:

- recall: caught divided by killed. The selection is safe when it is 100 %.
- precision: the share of selected test classes that failed in the full run.
- saving: the share of test classes the selection did not run, over every mutant that compiled (killed or not).

The bundled corpus (`plugin/src/recallCorpus`, Java and Kotlin modules, one of them in a directory that differs from its project path, with test fixtures, inheritance, constants, inline functions, a service provider, resources, class names in strings and resources, `dynamicPackages` reflection, nested, inner and anonymous test classes, an abstract test base in test fixtures and a custom test suite) gives, with the fixed seed 20260101 of `:plugin:recallTest`, 51 mutants, recall 100 %, precision 24.5 % and saving 75.5 % (two mutants, the changed resource files, run in full by `resource-change`). The figures are reproducible: the same seed gives the same report. Before the first mutant the harness builds the unmutated project once in `auto` mode, so the run history a user has after one green build exists and no mutant is measured on the `first-run` fallback; a `first-run` in a mutant run is reported as a harness fault and fails the corpus test. The same run checks the harness itself: a deliberately blind selector must be caught with escapes, otherwise the measurement would prove nothing.

```
./gradlew :plugin:recallTest
./gradlew :plugin:recall -Precall.seed=<seed>
```

`:plugin:recallTest` is the pass or fail check CI runs, with a fixed seed. `:plugin:recall` is the one command that repeats a measurement: without `-Precall.project` it runs the bundled corpus with the seed you pass, and it always runs again. The reports are in `plugin/build/reports/recall` (`recall-corpus.txt`, `recall-blind.txt` and a `.json` of each from `recallTest`; `recall.txt` and `recall.json` from `recall`); the first lines of a report hold the seed and the exact command that repeats the run. `recall.perKind`, `recall.maxMutants` and `recall.budgetMinutes` bound a run. CI runs `:plugin:recallTest` on Linux and Windows and uploads the reports. The text report also counts which rule made a killed mutant's tasks run in full (`full-fallback rules`).

To measure another project, pass a path to its root (a relative path is taken from the directory Gradle was started in):

```
./gradlew :plugin:recall -Precall.project=<path>
```

The project must be a git repository with a Gradle wrapper, and the build of its unmodified HEAD must compile and run tests; otherwise the run stops up front with exit code 2 and a message, instead of reporting every mutant as surviving. It is cloned into a throw-away work tree and never changed in place. For such a run the output is aggregate only: counts and ratios per mutant kind, with no file names, class names or mutant locations and no rerun command, so that the result can be shared without disclosing the project. An external run writes only `recall-aggregate.txt` and `recall-aggregate.json` into the report directory, next to what it prints; `recall.txt` and `recall.json` (with file paths, class names and the rerun command) are written for the bundled corpus only.

### A large Kotlin project

One run on a large multi-module Kotlin project of the same family, 3 mutants per kind, seed 1, took about 30 minutes: 18 mutants, of which 2 did not compile (stillborn), 5 were not noticed by any test (survived) and 11 failed a test (killed). All 11 were caught: recall 100 %, 0 escaped, 0 filter mismatches. Precision was 0.5 % and the saving 65.1 % over the mutants that compiled. This run is from before the harness recorded a full run in `auto` mode ahead of the mutants, so a mutant may have run in full only because the project had no run history yet; read the saving as a lower bound. The saving per kind:

| Kind | Saving |
| --- | --- |
| `negate_condition` | 73.2 % |
| `return_default` | 71.9 % |
| `remove_call` | 65.0 % |
| `change_constant` | 89.9 % |
| `change_inherited` | 71.0 % |
| `change_resource` | 0.4 % |

10 of the 11 killed mutants (91 %) ran the whole test suite of their task instead of a selection: 6 because most test classes were affected (`wide-change`), 3 because a generated class file with a name the class reader refused could not be read (`no-index`; the reader now accepts such names, and a class file it still cannot read is selected as unreadable instead of making the task run in full), and 1 because a changed resource file is not mapped to any class (`resource-change`). The recall is safe, but the saving on such a project is far below the bundled corpus.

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

The first runs the recall harness on the bundled corpus and its self-test (see [Recall](#recall)); the others re-run it with a seed or on another project.

## FAQ

### A flaky test failed, what now?

A failing test run records its failed classes and owes a full run. With mode `auto`, the next `test` first runs the red classes and the selected ones in the quick phase, then the full run; only a green full run clears the memory (see [Red runs](#red-runs)). The plugin has no retry feature. To skip the quick phase for one run, pass `-x testImpactQuick<Name>`, for example `-x testImpactQuickTest`.

### Why does CI run everything?

- A shallow clone has no merge base, so the task runs in full with `no-base`: fetch the full history, or set `baseRef` to a ref that exists.
- A detached HEAD, which is what a pull-request checkout usually is, selects only when `baseRef` is set and resolves.
- Without `build/testimpact/history` restored from the CI cache, every build starts with `first-run` (see [History marker](#history-marker)).
- Run the full suite on your main branch and before a release; `TEST_IMPACT=full` runs every test and `TEST_IMPACT=off` switches the plugin off (see [Mode](#mode)).

### Why did it run everything?

The console line says `full: <id>`; the ids are listed under [Full-run rules](#full-run-rules). `./gradlew testImpactReport` shows the same decision with the reason, and `--explain <class>` shows why one class was or was not selected (see [Report](#report)).

### Does it need network access or an AI service?

No. The selection is computed from the compiled bytecode and the changed files in your git repository, and the same inputs always give the same tests (see [Promise](#promise)).

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md) for building, testing and the code rules.

## Changelog

See [CHANGELOG.md](CHANGELOG.md).

## License

Apache License 2.0. See [LICENSE](LICENSE).
