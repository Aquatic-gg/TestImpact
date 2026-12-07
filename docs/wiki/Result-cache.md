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

- A class whose closure reads something outside its inputs is never stored and never left out. The report counts such classes as `nondeterministic`. What a class reads is sorted into groups:
  - `duration`: `System.nanoTime`, `kotlin.time.TimeSource`. A measurement does not decide a result, so a class outside the test roots that only measures keeps its key. A test class itself that measures is refused: it may assert on the timing.
  - `clock`: `System.currentTimeMillis`, `java.time` `now`, `Clock`, `kotlin.time.Clock.System`, `Calendar.getInstance`, `new Date()`.
  - `random`: `new Random()`, `SplittableRandom`, `SecureRandom`, `ThreadLocalRandom`, `RandomGenerator.getDefault()` and `of`, `RandomGeneratorFactory.create()`, `Math.random`, `UUID.randomUUID`, `kotlin.random.Random.Default` (also read as a value), `list.random()` and `shuffle()` without a source argument. A random source built from a fixed seed (`Random(42)`) is not one; one seeded from the clock still counts, as `random`.
  - `network`: `java.net` sockets and connections, NIO socket channels, `java.net.http`, `javax.net.ssl`, common HTTP clients. `URI`, `URLEncoder` and `URL.getHost` read nothing and are not counted.
  - `container`: Testcontainers, docker-java.
- A class whose closure uses reflection by a computed name, member reflection, service loading, `defineClass` or another API that loads classes (deserializers, bean introspection, `ResourceBundle.getBundle`, scripting, native libraries; the full list is in the `dynamic-loading` row of [Smoke reach](Smoke-reach.md#decision-ladder)) (a lookup by a constant name is the exception, see below), or lies under a `dynamicPackages` entry (`dynamic`), and a class with no content key (`no_content_key`).

- A class that failed in any build inside the window, whatever its key: a failed class stays blocked for 14 days.
- Nothing is stored from a red, partial, timed-out or interrupted run, from a run with `--tests`, from a run with an owed full run (see [Red runs](Modes-and-red-runs.md#red-runs)), or when the selection gate did not let the selection apply. A class with no passed test (every test skipped) is not stored.
- A task whose analysis is unsure is not looked at. The cache applies to a selection, and to a full run only when the rule is `first-run`, `build-logic`, `wide-change`, `dependency-change` or `toolchain-change`; every other full run, a change set that triggers any other rule as well (a build script change together with a changed data file outside the source trees, for example; documentation and repository metadata do not count, which is a [known gap](Known-gaps.md#result-cache) for a test that reads such a file), an unreadable class, a task with red memory and any mode but `auto` run as without the setting, and the report names the refusal.

For `nondeterministic` and `dynamic` the closure is the code a class can run: its supertypes, the classes its bytecode mentions, inlined bodies, the nested classes of its owner and classes named in strings. A class that only reads a constant another class defines (the compiler copied the value, so the definer is never loaded) or uses a typealias it declares runs none of that class's code, so what the definer reads does not refuse it. The definer's bytes are still part of the key, so a changed constant value changes the key, and a definer without a content key still refuses. A lookup by a constant name does not refuse either: `Class.forName("a.B")`, `loadClass` and `findClass` with a literal. The target is part of the closure, so its bytes are part of the key. Only the plain call shape counts (the name loaded directly into the call, no branch joining in between, and a name with a package, as the scan links only those; `Class.forName("a.B", true, loader)` counts with a constant or local flag and a class loader built from locals, fields, parameters and calls with no branch, as the loader does not choose the name; a loader chosen by a branch, an array element and `invokedynamic` keep the name computed); a computed name, a name passed in, a method reference such as `Class::forName` and member reflection (`getDeclaredFields`, `getMethod`) still refuse, and so does a package under `dynamicPackages`. So does every use of `ServiceLoader`, even `ServiceLoader.load(B.class)`: the providers are named in `META-INF/services` files and module descriptors, which are not part of the key. A class that calls `defineClass` refuses too, whatever it loads by name. A class that only looks up constant names does not depend on the rest of its package. A `static final` field set at runtime (`@JvmField val`, a companion `val` that is not `const`) is read through the class and counts like any other reference.

## When a class you know is safe blocks reuse

The groups are looked at differently inside and outside the task's own test roots. A test class refuses for every group. Any other class (production code, a helper, a library module) refuses for `clock`, `random`, `network` and `container`, and ignores `duration`. So production code that logs how long a step took does not stop the tests above it from being reused, while a production class that stamps a record with the current time does.

When that stamp never reaches an assertion, vouch for it with `resultCacheTrust`:

- `clock` or `random` lifts that group for every class outside the test roots, except a class of a test fixture module (a `testFixtures` output, or a module named `testkit`, `test-kit` or ending in `-testkit` / `-test-kit`): such a helper is shared by many tests, so a group is not enough, and it also refuses for `duration`;
- a class pattern, with the syntax of `alwaysRun` (`com.example.Clocked`, `*Stamp`, `com.example.http.*`), lifts every group of that class and its nested classes, a fixture class included. `duration`, `network` and `container` cannot be trusted as a whole, and neither can a pattern without a literal character (only `*` and `.`, such as `*` or `*.*`): name the classes instead.

The setting follows the usual order: `-PtestImpact.resultCacheTrust=clock,com.example.Stamp`, then the environment variable `TEST_IMPACT_RESULT_CACHE_TRUST`, then `testImpact { resultCacheTrust.add("clock") }`. Trust lifts a refusal into a plain miss: the class still has to pass 3 builds with its key before it is left out, and the trust is not part of any key, so withdrawing it makes the cache refuse again at once. It never reaches a test class, and never reflection. You are the one who answers for it: a class that reads the clock and then decides a result stays reused while the key says nothing changed.

The [report](Report-and-JSON-schema.md#report) (`report.txt` and `report.json` from `testImpactReport`; the console shows only the reused count) names the classes that keep the most test classes from having a key (`tainted by: com.example.Stamp (clock: java.lang.System.currentTimeMillis) 14`), at most 5 per task, so you see what to vouch for.

## Why a class that has a key still runs

The [report](Report-and-JSON-schema.md#report) names one reason per keyed class that runs (`resultCache.missed` in `report.json`; per reason, the first 20 names in `report.txt`):

- `red`: the class failed lately and carries a red mark. It runs until it passes again.
- `no-entry`: no build has passed the class under its current key. Either the class was never run with the cache on, or an input of its key changed since: its closure, a resource, a library or a JVM argument. The store keeps one entry per key and no list of the keys a class had before, so the report cannot say which part changed. Run the build again; the class runs and is recorded.
- `few-runs`: builds passed the key, but fewer than 3 (the report carries the count). Each green build that runs the class adds one.

## What a run that reused classes does

The classes that are left out do not run; the others run as the selection decided. When every class is left out the task runs no test, like an empty selection. A full run that leaves classes out lists the remaining top-level test classes.

The counts grow only in builds that run the class green under the same key. A build whose selection is empty, or whose classes were all left out, runs nothing, so it records nothing and reuses nothing: a repository that is built with an unchanged tree reaches 3 only through full runs of the cacheable rules or through builds that select the class.

Such a run proves less than a full run, so it writes no history marker, no [incremental](Modes-and-red-runs.md#incremental-runs) snapshot and no record of a run restored from the Gradle build cache. The console line and the [report](Report-and-JSON-schema.md#report) say which classes were reused, the build their result comes from, and how many builds passed with that key.

## The store

Entries live in the Gradle user home, `caches/testimpact/results/v1/<repository id>/`, so every worktree of a repository and every build of one machine reads and writes the same entries. The repository id is derived from the root commits of the repository, so a repository with no commit or a shallow clone has no id and runs without the cache. A second machine shares entries only when it shares the Gradle user home.

- A green entry is a small text file with the build count, the build id, the time and the task. A red mark is kept per class name.
- The store is bounded: files older than 14 days are deleted, then the oldest files until it is below 256 MiB. A green entry older than the window is not used.
- The store is untrusted input. A corrupt, oversized, foreign (another repository id), unreadable or linked file counts as a miss, and the build logs one warning (`TestImpact: result cache: ...`) and runs the affected classes normally. A store that cannot be written costs nothing but the reuse.
- Two builds that write at the same time never leave a half-written entry; at worst one loses an increment, which only delays a reuse.

To clear it, delete `caches/testimpact/results` under the Gradle user home.

The gaps that remain, such as environment variables inherited from the shell, are on [Known gaps](Known-gaps.md#result-cache).
