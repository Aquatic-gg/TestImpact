# Result cache

A selection decides by what changed since a base. It does not remember that a test class already passed for exactly the inputs it has now. With the result cache on, a `Test` task leaves out the classes that passed in at least 3 earlier builds with the same inputs, even when the git diff would select them again: a change to a build script that touches neither a class's code, its libraries nor the way the tests run, or a fresh worktree of a repository that was built before.

The setting is off by default and the first of these that is set wins, like the [mode](Modes-and-red-runs.md#mode):

1. the Gradle property `-PtestImpact.resultCache=<true|false>`
2. the environment variable `TEST_IMPACT_RESULT_CACHE=<true|false>`
3. `testImpact { resultCache = true }`
4. `false`

The value is trimmed and not case-sensitive; an empty value counts as not set, any other value fails the build with a message naming where it came from. It takes effect in mode `auto` only. A run with `--tests` neither reads the cache nor stores green entries, but a class that fails in it still gets a red mark, like in any other run. With the setting off, the selection file, the report and the console line are the ones of a build without the feature.

## What counts as the same inputs

A green result is stored under a key of 64 hex characters. The key is a digest of:

- the test class and everything it reaches in the compiled class graph: the content of each class file, and the edges between them, so a change to any class in the closure, or to a class that closes a cycle with it, gives another key;
- one digest of every non-class file (resources) on the scanned roots, so a changed resource moves every key of the task;
- the digest of every library on the runtime classpath, in classpath order (the content, not the path or the version label);
- the JVM arguments, the working directory (relative to the project when it lies inside it), the test filter (includes, excludes, tags, engines, system properties) and the environment entries the build script added to the task (an entry the build only inherits from the shell is left out);
- the classes that act on every test of the task (extensions and listeners registered as services, Kotest project configuration and `@AutoScan` classes) with everything they reach, so a change in one of them moves every key of the task;
- the Java launcher, the Gradle version, the operating system and its architecture, the task path and the plugin version. A task whose Java launcher is unknown has no keys.

A class is left out of the run only when the entry for its key was recorded by at least 3 distinct builds. One build counts once, however many tasks record it or how often the task runs inside it.

## What is never reused

- A class whose closure calls the clock (`System.currentTimeMillis`, `java.time` `now`, `Clock`, `kotlin.time.Clock.System`, `Calendar.getInstance`, `new Date()`), a random source (`Random`, `ThreadLocalRandom`, `Math.random`, `UUID.randomUUID`), the network (`java.net`, sockets, common HTTP clients) or a container runtime (Testcontainers, docker-java) is never stored and never left out. The report counts such classes as `nondeterministic`.
- A class whose closure uses reflection by name or service loading, or lies under a `dynamicPackages` entry (`dynamic`), and a class with no content key (`no_content_key`).
- A class that failed in any build inside the window, whatever its key: a failed class stays blocked for 14 days.
- Nothing is stored from a red, partial, timed-out or interrupted run, from a run with `--tests`, from a run with an owed full run (see [Red runs](Modes-and-red-runs.md#red-runs)), or when the selection gate did not let the selection apply. A class with no passed test (every test skipped) is not stored.
- A task whose analysis is unsure is not looked at. The cache applies to a selection, and to a full run only when the rule is `first-run`, `build-logic`, `wide-change`, `dependency-change` or `toolchain-change`; every other full run, a change set that triggers any other rule as well (a build script change together with a changed data file outside the source trees, for example; documentation and repository metadata do not count, which is a [known gap](Known-gaps.md#result-cache) for a test that reads such a file), an unreadable class, a task with red memory and any mode but `auto` run as without the setting, and the report names the refusal.

## What a run that reused classes does

The classes that are left out do not run; the others run as the selection decided. When every class is left out the task runs no test, like an empty selection. A full run that leaves classes out lists the remaining top-level test classes.

Such a run proves less than a full run, so it writes no history marker, no [incremental](Modes-and-red-runs.md#incremental-runs) snapshot and no record of a run restored from the Gradle build cache. The console line and the [report](Report-and-JSON-schema.md#report) say which classes were reused, the build their result comes from, and how many builds passed with that key.

## The store

Entries live in the Gradle user home, `caches/testimpact/results/v1/<repository id>/`, so every worktree of a repository and every build of one machine reads and writes the same entries. The repository id is derived from the root commits of the repository, so a repository with no commit or a shallow clone has no id and runs without the cache. A second machine shares entries only when it shares the Gradle user home.

- A green entry is a small text file with the build count, the build id, the time and the task. A red mark is kept per class name.
- The store is bounded: files older than 14 days are deleted, then the oldest files until it is below 256 MiB. A green entry older than the window is not used.
- The store is untrusted input. A corrupt, oversized, foreign (another repository id), unreadable or linked file counts as a miss, and the build logs one warning (`TestImpact: result cache: ...`) and runs the affected classes normally. A store that cannot be written costs nothing but the reuse.
- Two builds that write at the same time never leave a half-written entry; at worst one loses an increment, which only delays a reuse.

To clear it, delete `caches/testimpact/results` under the Gradle user home.

The gaps that remain, such as environment variables inherited from the shell, are on [Known gaps](Known-gaps.md#result-cache).
