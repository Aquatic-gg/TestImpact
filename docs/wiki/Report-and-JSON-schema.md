# Report and JSON schema

## Report

`testImpactReport` shows what would be selected for the current changes, and why. For every Test task of its project it runs, at execution time, the same decision as the task's `testImpactSelect<Task>`: the change detection against the task's own source roots, the selection, `mode`, `--tests`, the wide-change rule and the fallback rules, with the settings of the `testImpact` block. It also reads the history marker of each task, so a project without one is reported as `FIRST_RUN`. It writes the result and runs no test.

Next to the selection it shows the red memory of each task, read from the task's state file (see [Red runs](Modes-and-red-runs.md#red-runs)); the report never changes the file. `result` stays the selection decision; `redMemory.fullRunRequired` says that a full run is owed whatever the selection or the `full` fallback rules decide. A task without a state file is `none`, a damaged file is `damaged` (a full run is owed); neither is a verdict, only `redMemory.verdict: true` is. `testImpactReport` is not ordered against the Test tasks, so it shows the memory and the history as they are at the moment it runs; run it before or after the tests, as wanted.

Each task also shows what it recorded of the classes' run times (see [Run order and durations](Modes-and-red-runs.md#run-order-and-durations)), read from `build/testimpact/durations/<task>.txt`; the report never changes the file. `durations.state` is `none` (no file), `known` or `damaged` (ignored). The ten slowest recorded classes are listed in `durations.slowest`; with `order` on and a selected result, `durations.order` is the selected classes in the order the task plans to start them (not a guarantee: classes without history and an orderer of the build decide differently), and `report.txt` shows at most 50 of them. Without the setting `order` stays empty and `report.json` has the same shape.

With `incremental` on (see [Incremental runs](Modes-and-red-runs.md#incremental-runs)) each task also says which snapshot its selection was compared with, or why none was used, and how many test classes the plain git diff would select. The report resolves `incremental` and the test filter like the selection task, so it names the snapshot the next build will use, and it never writes one. A task decided by a full-run rule before the snapshot could matter has no `incremental` entry (`null`); without the setting no task has one, and `report.json` stays the same apart from that key.

With `resultCache` on, each task also says which classes the result cache would leave out of the run, from which build their green result comes, and how many classes always run or have not passed often enough. The report resolves the setting and the test run like the selection task and writes nothing to the store. Without the setting no task has a `resultCache` entry (`null`). The classes it leaves out are not part of `durations.order` or `durations.forks`, because the task does not run them.

A task with a readable duration file also gets `long pole` (the slowest class and its share of the summed latest times, which is what one run of all classes in a single JVM costs), `alwaysRun` (what the classes matching `alwaysRun` cost every run) and `spread` (classes whose recorded times differ at least twice over two or more runs, from 1 second up, so a timing that is not stable). A task without a file, or with a damaged one, shows `durations: none` or `durations: damaged, ignored` and nothing more, without a warning. The new `report.json` fields are additive: `schemaVersion` stays 1.

```
./gradlew testImpactReport
./gradlew testImpactReport --base main
./gradlew testImpactReport --explain com.example.FooTest
```

- `--base <ref>` compares with that git ref instead of the Gradle property `-PtestImpact.baseRef`, the `baseRef` of the `testImpact` block, or the default bases when neither is set, in that order of precedence. It is checked like `baseRef` (at most 255 characters, no whitespace or control characters, no leading `-`, no `..` at either end), and an invalid ref fails the task. The report applies the same `alwaysRun` and `dynamicPackages` rules and the same resource links as the selection of a build; in `report.txt` a hop through such a link is named by its seed kind (for example `SERVICE`), in `report.json` by `path[].seed`.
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
  incremental: snapshot 3f9a1c07b2de not used (red-memory), measured from the git base
  run order: c.ServiceTest
  slowest: c.ServiceTest 5123 ms, c.FastTest 7 ms
  long pole: c.ServiceTest 5123 ms = 99% of 5130 ms
  alwaysRun: 7 ms per run (c.FastTest 7 ms, 3 runs)
  spread: c.ServiceTest 2100..5123 ms over 3 runs
  forks: 1 of 8 cores (long-pole-bound)
  not fork-safe: c.LockTest
:f:test full run: a JUnit Platform engine is missing or not supported (UNKNOWN_ENGINE): f.FakeEngine
  red memory: none
  durations: none
analysis 85 ms (detection 60 ms, selection 25 ms)
```

## JSON schema, version 1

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
tasks[].tests[].seedClass | string | the class compiled from the changed file where the path starts, or the name of a deleted class, or of a top-level class or file facade a changed file no longer declares, whatever module declared it, that a string, a service file or a descriptor still names; for reason `UNREADABLE`, and for `GLOBAL` reached through an unreadable class, the unreadable class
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
tasks[].redMemory.quickNotRun | number? | red classes that had no result because the last quick run stopped at its first failure; null unless it stopped
tasks[].incremental | object? | how the snapshot of the last green run was used; `null` when `incremental` is off or the task was decided before the snapshot could matter
tasks[].incremental.state | string | `used`, `none` (no readable snapshot) or `ignored`
tasks[].incremental.reason | string? | why an ignored snapshot was not used, see [Incremental runs](Modes-and-red-runs.md#incremental-runs)
tasks[].incremental.snapshot | object? | the snapshot that was read; `null` for `none`
tasks[].incremental.snapshot.id | string | first 12 hex digits of the SHA-256 of the snapshot file; for a baseline, the first 12 hex digits of its commit
tasks[].incremental.snapshot.writtenAt | string | when the snapshot was written, an ISO instant in UTC
tasks[].incremental.baseline | object? | the baseline of the merge base that stood in for this checkout's snapshot; `null` when the snapshot was this checkout's own
tasks[].incremental.baseline.commit | string | the merge base the baseline measured, a full commit id
tasks[].incremental.baseline.writtenAt | string | when the baseline was written, an ISO instant in UTC
tasks[].incremental.changedSinceSnapshot | array | changed files that differ from the snapshot; empty unless `used`
tasks[].incremental.changedSinceSnapshot[] | string | repository-relative path
tasks[].incremental.gitDiffSelected | number? | test classes the full git diff alone selects; `null` when that selection did not run to the end
tasks[].resultCache | object? | what the result cache did; `null` when `resultCache` is off or the task was decided before the cache could matter
tasks[].resultCache.state | string | `reused` (classes were left out), `none` (nothing was left out) or `refused` (the cache did not look at the classes)
tasks[].resultCache.refusal | string? | why the cache did not look at the classes; set when `state` is `refused`
tasks[].resultCache.reused | array | the classes left out of the run, sorted by name
tasks[].resultCache.reused[].className | string | binary class name
tasks[].resultCache.reused[].run | string | id of the build that last recorded its green result
tasks[].resultCache.reused[].at | string | when that result was recorded, an ISO instant in UTC
tasks[].resultCache.reused[].runs | number | distinct builds that passed with the same key
tasks[].resultCache.notCacheable | array | classes that always run, counted by the reason they have no key
tasks[].resultCache.notCacheable[].reason | string | lower-case reason code
tasks[].resultCache.notCacheable[].count | number | classes with that reason
tasks[].resultCache.blocked | number | classes that run because they failed lately
tasks[].resultCache.misses | number | classes with a key that has not passed often enough
tasks[].resultCache.missed | array | every keyed class that runs, sorted by name, with the reason it was not reused; absent in older reports
tasks[].resultCache.missed[].class | string | binary class name
tasks[].resultCache.missed[].reason | string | `red`, `no-entry` or `few-runs`, see [Result cache](Result-cache.md#why-a-class-that-has-a-key-still-runs)
tasks[].resultCache.missed[].runs | number | builds that passed the current key; only for `few-runs`
tasks[].resultCache.tainting | array | the classes that keep the most test classes from having a key, largest count first, at most 5; empty when none
tasks[].resultCache.tainting[].class | string | binary class name that carries the reason itself
tasks[].resultCache.tainting[].reason | string | `nondeterministic` or `dynamic`
tasks[].resultCache.tainting[].groups | array | what it reads outside its inputs and blocks reuse; empty for `dynamic`
tasks[].resultCache.tainting[].groups[] | string | `duration`, `clock`, `random`, `network` or `container`
tasks[].resultCache.tainting[].apis | array | the first call of each group, in the order of `groups`
tasks[].resultCache.tainting[].apis[] | string | `owner.name` of the call, or the sentence `seeded random source built from the time` for a seeded random source
tasks[].resultCache.tainting[].classes | number | test classes of the task it keeps from having a key
tasks[].durations | object | the recorded run times of the task's classes, read from its duration file
tasks[].durations.state | string | `none` (no file), `known` or `damaged` (the file is ignored)
tasks[].durations.ordering | boolean | the `order` setting is on
tasks[].durations.order | array | the selected classes in the planned order, without those the result cache leaves out; not a guarantee of the start order (classes without history, an orderer of the build); empty unless `ordering` is true, the result is `selected` and the state is `known`
tasks[].durations.order[] | string | binary class name
tasks[].durations.slowest | array | the ten slowest recorded classes, slowest first, ties by name; empty unless `known`
tasks[].durations.slowest[].className | string | binary class name
tasks[].durations.slowest[].durationMs | number | milliseconds the class took in the run that last recorded it
tasks[].durations.slowest[].result | string | `green`, `red` or `skipped`
tasks[].durations.longPole | object? | the slowest recorded class and its share of the summed times; `null` unless `known`
tasks[].durations.longPole.className | string | binary class name
tasks[].durations.longPole.durationMs | number | milliseconds the class took in the run that last recorded it
tasks[].durations.longPole.totalMs | number | the latest times of all recorded classes summed: what one run of all of them costs in one JVM
tasks[].durations.longPole.sharePercent | number | `durationMs` as a whole percent of `totalMs`, rounded down
tasks[].durations.alwaysRun | object? | the recorded cost of the classes that match `alwaysRun`; `null` unless `known` and a recorded class matches
tasks[].durations.alwaysRun.totalMsPerRun | number | the latest times of the matching classes summed, the cost every run pays
tasks[].durations.alwaysRun.entries | array | the matching classes, sorted by name
tasks[].durations.alwaysRun.entries[].className | string | binary class name
tasks[].durations.alwaysRun.entries[].durationMs | number | milliseconds the class took in the run that last recorded it
tasks[].durations.alwaysRun.entries[].runs | number | how many runs measured the class
tasks[].durations.spread | array | classes measured in at least two runs whose slowest time is at least twice the fastest and at least 1000 ms, sorted by name; empty unless `known`
tasks[].durations.spread[].className | string | binary class name
tasks[].durations.spread[].minMs | number | the fastest recorded time
tasks[].durations.spread[].maxMs | number | the slowest recorded time
tasks[].durations.spread[].runs | number | how many runs measured the class
tasks[].durations.forks | object? | the fork rules applied to the classes the task would run, every core counted as idle (the run samples the cpu load itself); `null` unless `known`. The text line `forks:` is printed only when `enabled`
tasks[].durations.forks.enabled | boolean | the `autoForks` setting is on; when `false` the numbers show what it would do
tasks[].durations.forks.own | number | the task's own `maxParallelForks`
tasks[].durations.forks.computed | number | the fork count the rules give
tasks[].durations.forks.reason | string | `computed`, `own-setting`, `no-history`, `long-pole-bound`, `too-short`, `no-free-cores`, `not-fork-safe` or `recheck`
tasks[].durations.forks.cores | number | the processors of the machine that wrote the report
tasks[].durations.notForkSafe | array | classes recorded as failing in a run with several forks and passing alone afterwards, sorted by name; empty unless `known`
tasks[].durations.notForkSafe[] | string | binary class name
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

Reason codes of `forced.reason` and `tasks[].rule.reason` are the ids of the [Full-run rules](Full-run-rules.md) in upper case with underscores: `ANALYSIS_ERROR`, `NO_BASE`, `DEPENDENCY_CHANGE`, `TOOLCHAIN_CHANGE`, `BUILD_LOGIC`, `UNKNOWN_FILE_TYPE`, `RESOURCE_CHANGE`, `NO_INDEX`, `FIRST_RUN`, `WIDE_CHANGE`, `NOT_RECOGNISED`, `UNSUPPORTED_FRAMEWORK`, `UNKNOWN_ENGINE`, `MODE_FULL`, `MODE_OFF`, `USER_TESTS`. `forced` is set when every task is forced by the same rule decided from the change set. The narrowed rules (see [Narrowed rules](Full-run-rules.md#narrowed-rules)) keep their codes and the schema version, and `WIDE_CHANGE` details end with `, changes in N modules`. The detail of `BUILD_LOGIC` for a changed module script is `<script>: <why>` when the task runs in full for it, and `<script> reaches this task (<why>)` when the script was judged to reach the task. The why of the first form is one of: the project layout of the build is not known (isolated projects); the script is outside every project directory; the script belongs to the root project; no fingerprint of the last full run of the task is recorded; the model of the task could not be read; the resolved test runtime classpath or the test configuration differs from the last full run; the task graph of the task could not be read; or why the diff is not a pure change of coordinates. The why of the second form is: the task belongs to the module; its test runtime classpath resolves `:project`; it depends on a task of `:project`; a declared input overlaps the module; or a string of the task names the script. A task a coordinate-only script does not reach has no rule, it runs the narrowed selection. Codes of `changes.reason`: `NOT_A_REPOSITORY`, `GIT_UNAVAILABLE`, `GIT_FAILED`, `NO_HEAD_COMMIT`, `DETACHED_HEAD`, `SHALLOW_CLONE`, `BASE_REF_NOT_FOUND`, `NO_MERGE_BASE`, `ANALYSIS_ERROR`, `NOT_ANALYSED`.

New fields and new codes may appear without a new version: ignore fields you do not know and treat a code you do not know as a full run. Removing or renaming a field, or changing what it means, raises `schemaVersion`.
