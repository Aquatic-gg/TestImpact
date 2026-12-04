# Modes and red runs

## Mode

`mode` is `auto` (default), `full` or `off`. The first of these that is set wins:

1. the Gradle property `-PtestImpact=<mode>`
2. the environment variable `TEST_IMPACT=<mode>`
3. `testImpact { mode = "<mode>" }`
4. `auto`

- `auto` selects.
- `full` runs every test and still prints the line, so builds can be compared.
- `off` adds no selection task, input or action to the `Test` tasks. Gradle behaves as without the plugin for them, including build cache hits. `testImpactReport` stays available and reports `MODE_OFF`.

The value is trimmed and not case-sensitive. A value that is none of these fails the build with a message naming where it came from.

## Red runs

A selected run that is green proves little when an earlier run was red. The plugin remembers the failures of every `Test` task and follows them up before it trusts a green result.

- **Memory.** When a run of a `Test` task fails, the failing classes are written to `build/testimpact/escalation/<task>.state`, and a full run is owed. A crashed test JVM counts the same, even when no class can be named, and so does a failure whose class name cannot be stored (see below; the state is then marked `unknown-failure=true`). A full run stopped by `failFast` keeps the red classes it did not finish. Only a run that reaches its end updates the memory: a build that dies mid-run leaves `last-result=running` and keeps what was owed before.
- **Quick phase.** In mode `auto`, with a full run owed, `test` first runs its companion task `testImpactQuick<Name>` (`testImpactQuickTest` for `test`). It runs the red classes and the classes the selection picked, and nothing else. It stops at the first failing test (`quickFailFast`, default `true`, see [Configuration](Configuration.md)): the red classes that had not run stay red and are counted as `quick-not-run` in the state file, and the message says how many did not run. With `quickFailFast = false` every red class runs.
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

After a quick phase that stopped at its first failure the file also holds `quick-not-run=<n>`, the number of red classes that did not run (0 to 10,000; any other value counts as damaged). Any other run, including a full run stopped by `failFast`, leaves the key out. An older plugin reads the key as a damaged file, which is a full run owed.

`last-phase` is `quick`, `partial` (a run narrowed by `--tests` or by the selection) or `full`; `last-result` is `running`, `green` or `red`. Only `full-run-required=false` with `last-phase=full` and `last-result=green` is a verdict, so a build stopped during a phase leaves `last-result=running`, which is no verdict. The file is written only when a `Test` task actually runs: a build in which the task is up to date, taken from the build cache or skipped leaves it as it was. Any JVM class name is stored, such as a Kotlin class named with backticks (spaces, parentheses); nested and generated classes are recorded under their outer class. Not stored are an empty name, one longer than 1,024 characters, one with a line break, control or format character, or an unpaired surrogate, one with `;`, `[`, `/` or `*`, more than 10,000 red classes, and anything past 1 MiB; the classes left out are recorded as `unknown-failure=true`. A file that is damaged, too large, of another version or holding such a name counts as a full run owed, with one warning. `clean` deletes the file and so the memory.

## Incremental runs

On a long branch every run measures against the git base, so it selects again every test the branch reaches, although most of them passed on an earlier run of the same tree. With `incremental` on, a `Test` task measures against its own last green run instead. The setting is off by default and the first of these that is set wins, like the [mode](#mode):

1. the Gradle property `-PtestImpact.incremental=<true|false>`
2. the environment variable `TEST_IMPACT_INCREMENTAL=<true|false>`
3. `testImpact { incremental = true }`
4. `false`

The value is trimmed and not case-sensitive; an empty value counts as not set, any other value fails the build with a message naming where it came from. It takes effect in mode `auto` only; `full` and `off` record and read nothing, and neither does a run with `--tests`.

- **What is recorded.** After a green run of a task, the plugin writes `build/testimpact/incremental/<task>.snapshot`: the base ref, base commit and merge base, the Java launcher, the plugin version, a digest of the settings (`wideChangePercent`, `wideChangeMinClasses`, `dynamicPackages`, `alwaysRun`) and of the test filter (include and exclude patterns, tags, engines, categories, groups, system properties and JVM arguments), and for every changed or untracked file its status, paths, a SHA-256 of its content and a fingerprint of the class files compiled from it. A file that cannot be hashed (a directory, a submodule, an unreadable file, a symbolic link out of the repository, a file over 64 MiB) is recorded as such and never equals a recorded one, so it is always part of the difference and does not stop a snapshot from being written.
- **What the next run does.** The selection and every [full-run rule](Full-run-rules.md) still judge the full git diff, as without the setting. Only when that leaves a selection (also a selection that is empty or would be `wide-change`) is the selection repeated from the files that differ from the snapshot, on the current class graph, and that is what runs. `wide-change` is judged on the narrowed selection. A snapshot with no difference selects nothing, so the task is skipped as an empty selection is. The console line and the [report](Report-and-JSON-schema.md#report) say which snapshot the run was compared with and how many test classes the git diff alone would have selected.
- **When it moves.** Only a task that ran its selection to the end and ended green in every class writes: not a red run, a crashed run, a run with `--tests` or `-x` of the selection task, a run that executed no test, a task that was up to date, taken from the build cache or skipped. A task that still owes a green full run (see [Red runs](#red-runs)) does not write either, nor does one whose test filter changed during the build or whose changed files were edited while it ran. A failure to write is logged and never fails the build. A snapshot is also written after a green full run decided by a rule, which is how the first one is born, for example after `clean`.
- **When it is not used.** The run is measured from the git base, as without the setting, and the report names the reason: `plugin-version`, `task`, `base` (the base ref, base commit or merge base differs), `toolchain`, `settings`, `filter`, `left-diff` (a file that differs from the snapshot is back at its base content), `red-memory` (a full run is owed, or the state file is damaged), `selection-unknown` or `unreadable` (the selection of either walk could not map the change or met a class file it cannot read), or the id of the full-run rule that the first selection ended in. A snapshot that is missing, damaged, too large, written by another format version or not valid UTF-8 counts as missing (`no snapshot`).
- **Baselines: same machine, any worktree.** A checkout that has no green run of its own would start on `first-run`. A green full run at the merge base leaves a baseline in the Gradle user home (`caches/testimpact/baseline/v1/<repository id>/`), and a checkout of the same repository (another `git worktree`; a separate clone is another repository, identified by its git common directory) that finds the baseline of its merge base for the same Gradle build (settings directory and build path) and task starts from it: it takes the place of the history marker and of the snapshot, and the report names it in `incremental.baseline`. Publish it once with `./gradlew testImpactBaseline`, or by hand on a clean base with `./gradlew clean test -PtestImpact.incremental=true`.
  - **`testImpactBaseline`.** Checks the tip of the base ref out in a detached scratch worktree next to the repository and runs the `Test` tasks there (`test`, or each `--task <name>`, repeatable) in a separate Gradle process of the invoking distribution with `incremental` on, so the baseline is keyed exactly like the one a checkout looks up. Your checkout is never touched, nothing is fetched (a base ref that does not resolve is reported: fetch it first), and the scratch worktree is removed afterwards; one run per repository at a time. A baseline that is already present is reported as such. A forced `-PtestImpact.baseRef=<ref>` of the invoking build is passed on and wins over `baseRef` in the `testImpact` block of the nested build; without one, the nested build gets the ref this run resolved, again over the block of the project, because a detached worktree has no branch to guess a base from. A red nested build fails the task and leaves no new baseline for the failing task, but the baselines of the modules that were green stay written. The lookup of a baseline needs the worktree that uses it to be on a branch: a detached `HEAD` has no base and runs everything.
  - **When it is written.** Only after a green full run of the whole task (no `--tests`, no red or crashed class, no run owed) in a tree with no changed or untracked file whose `HEAD` is the merge base. A dirty tree, a branch ahead of its base, a partial run and a red run never publish. A failure to write is logged and never fails the build.
  - **When it is refused.** The run is `first-run` and the detail names the refusal, `baseline <commit> refused: <reason>`: another repository, commit or base ref, a baseline with entries, one older than 30 days or from the future, another plugin version, task, Java launcher, settings or test filter, an owed red run, or a damaged file. A baseline missing for the merge base is no refusal.
  - **Bounds.** A file is at most 64 KiB; the newest 20 per task are kept, and files older than 30 days and stale temporary files are deleted when one is written. The file is read as untrusted input; every part of its name is a hash or validated hex.
- **`clean`** deletes the snapshot with the rest of the build directory, so the next build is `first-run`, unless a baseline of the merge base stands in for it. A snapshot is not shared with another machine.

`testImpactQuick<Name>` is a `Test` task that copies the settings of the task it follows through public API: JVM arguments, system properties, environment, heap size, classpath and test classes, test framework and its options, includes, excludes, filters, forks and the Java launcher, and the task's `dependsOn`. It does not copy `doFirst` or `doLast` actions, listeners, services or properties set through build-specific code, so a test that needs one of those can fail in the quick phase only; the verdict always comes from the task itself, and `-x testImpactQuick<Name>` skips the quick phase. A `useJUnitPlatform()` that the build script applies to the task after the quick task was created is not seen by the quick task, which is created when the task graph is made.

## Run order and durations

Every `Test` task records how long each test class took and how it ended. The file is `build/testimpact/durations/<task>.txt`, written once when the task's root suite ends; classes that finished before a crash are still written. It is recorded whatever `mode` and `order` are, except in mode `off`, and never for `testImpactQuick<Name>`.

With `order` on (see [Configuration](Configuration.md)) the task starts the classes of the last run that were red first, then the known ones from the fastest to the slowest, then the classes without history in their usual order; ties go by name. The set of classes is the one the selection chose, only the order changes, and a task without a usable file runs as before. The report shows the order and the ten slowest classes ([Report](Report-and-JSON-schema.md#report)).

- **Mechanism.** With `order` on, the plugin adds a small jar with a JUnit Jupiter class orderer to the task's test classpath. The task `testImpactOrdererJar` (one per project, only registered with `order` on) copies it to `build/testimpact/orderer/` before any `Test` task of the project starts, so the jar is in place when Gradle fingerprints the classpath, also after `clean` and with a reused configuration cache entry. The task also removes `testimpact-orderer-<8hex>.jar` files with another hash from that directory (best effort, other files are left alone). Just before the tests start the plugin sets `junit.jupiter.testclass.order.default` and `testimpact.order.file`, after the task's inputs were fingerprinted, so the order itself never changes the cache key. With `order` on the key and the up-to-date check therefore see one more classpath entry, compared by its content, which is the same on every machine for one plugin version: the key differs from a build with `order` off (and from a plugin version with another orderer), but not between runs with `order` on, whether or not the jar was on disk before the build. The duration and order files are not outputs of the task in the build cache sense: a task taken from the build cache neither restores nor updates them, so the local files stay as they were (none after `clean`).
- **Your own orderer wins.** When the task already sets `junit.jupiter.testclass.order.default` (system property or JVM argument), or a `junit-platform.properties` on the test classpath sets it, the order is left alone and the build logs one info line. The same happens when that search cannot be finished: more than 1000 classpath entries, or a `junit-platform.properties` over 64 KiB or of unknown size. If Gradle refuses the change, the task runs unordered and warns once.
- **A damaged or foreign-version file** is ignored with one warning per build and overwritten by the next run; the report shows `durations: damaged, ignored`. Without history the order is the previous one.
- **`clean`** deletes the file with the rest of the build directory. A file of one machine is not shared with another.

## Fork count from durations

With `autoForks` on (see [Configuration](Configuration.md)) a `Test` task that keeps the default `maxParallelForks` of 1 gets a fork count computed from the recorded durations of the classes it is about to run: the selected ones, or every recorded class when the whole task runs. Without a usable duration file, or with the setting off, the task keeps its own count. A task that sets `maxParallelForks` above 1 itself keeps it (`own-setting`). The count is set after the task's inputs were fingerprinted, so it never changes the cache key, and Gradle still caps the forks at `--max-workers`. Which classes run never changes.

The rules, in this order:

1. A class that holds at least 50% of the summed times bounds the run, more forks cannot shorten it: the task keeps its own count (`long-pole-bound`).
2. Otherwise forks = the smallest of `ceil(total / longest)`, `total / 5000 ms` (a fork must have at least 5 seconds of recorded work), the number of classes, the cores of the machine and the idle cores (`ceil(cores * (1 - cpu load))`, at least 1). A result that does not exceed the own count keeps it (`too-short`, or `no-free-cores` when only the idle cores held it back).
3. With more than one fork the classes start red first, then longest first, inside each fork: Gradle deals the classes to the forks round-robin, so this orders a fork's own work and does not shorten the fork. An orderer of your own still wins, see above.

The classes counted are the ones the run executes: the selected ones, or every recorded class when the selection does not apply (`--tests`, an IDE filter, `-x` of the selection task) or the task owes a full run after a red quick phase. The report counts the same set, but only the classes the plugin selected: it cannot see a `--tests` or IDE filter of a later run, so for such a run the report's `forks:` line may differ from what the task logs.

The task logs one info line with the count and the reason: `computed`, `own-setting`, `no-history`, `long-pole-bound`, `too-short`, `no-free-cores`, `not-fork-safe` or `recheck`. The report shows the same rules with every core counted as idle (`forks:` line, `durations.forks` in the JSON).

**Not fork-safe.** A class that failed in a run with more than one fork and passed in a later run with one fork is named `not fork-safe` in the report (`durations.notForkSafe`). After a forked run that left a class red, the next run uses the own count (`recheck`), which tells a real failure from a forking problem. While a class is named, the task keeps its own count (`not-fork-safe`). To clear the name run `clean` or delete `build/testimpact/durations/<task>.txt`; fix the class first, otherwise the next forked run names it again.

### File format

The file is plain text and may be read by other tools, for example to balance shards of a test run. Lines are separated by `\n`:

```
testimpact-durations 2
run=<n>
<class>\t<millis>\t<green|red|skipped>\t<run>\t<forks>\t<runs>\t<minMs>\t<maxMs>\t<forkedRedRun>\t<singleGreenRun>
```

`<class>` is the binary name of the top-level class (a nested class counts under its outer class, the longest suite wins), `<millis>` the milliseconds it took in run `<run>`, and the lines are sorted by class name. A class that did not run keeps its earlier line; when the file would pass 1 MiB or 10,000 classes the oldest runs are dropped first. A file with another header is not read.

The columns after `<run>` are new in version 2: `<forks>` is the peak number of test JVMs that ran at once (Gradle test executors counted +1 at start and -1 at end; JVMs one after another, as with `forkEvery` or one worker, count 1; 0 when unknown), not the configured `maxParallelForks`, `<runs>` how many runs timed the class (a skipped class is not timed: it neither counts nor seeds the range), `<minMs>` and `<maxMs>` the fastest and slowest time recorded so far, `<forkedRedRun>` the latest run in which the class failed with more than one fork and `<singleGreenRun>` the latest run in which it passed with one fork (0 for never). Times above 1,000,000,000,000 ms, or a latest time of a timed class outside `<minMs>`..`<maxMs>`, make the file damaged. A version 1 file (`testimpact-durations 1`, four columns) is still read, with `<runs>` 1, `<minMs>` and `<maxMs>` equal to `<millis>` and the rest 0 (a skipped line reads as `<runs>` 0 with range 0), and the next run writes it as version 2 without a warning. The layout is version 2; a new version changes the header.
