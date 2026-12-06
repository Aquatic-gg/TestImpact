# Configuration

```kotlin
testImpact {
    mode = "auto"
    baseRef = "origin/main"
    incremental = false
    resultCache = false
    resultCacheTrust.add("clock")
    quickFailFast = true
    order = false
    autoForks = false
    wideChangePercent = 60
    wideChangeMinClasses = 12
    dynamicPackages.add("com.example.plugins")
    alwaysRun.add("*IntegrationTest")
    broadRules.add("wide-change")
}
```

- `mode`: see [Mode](Modes-and-red-runs.md#mode).
- `baseRef`: the git ref the changes are measured against. Default: not set, the first of `origin/HEAD`, `origin/main`, `origin/master`, `main` and `master` that exists; none of them, or no git repository, runs the full task. An empty value counts as not set. At most 255 characters, no whitespace or control characters, no leading `-`, and no `..` at either end. The Gradle property `-PtestImpact.baseRef=<ref>` takes precedence over the block, so one run can measure against another base without editing the build; a commit of the branch works too, which suits a repository whose `master` holds only the skeleton. A ref that does not exist runs the whole task (`no-base`) and the message names it. The report names the base it used.
- `incremental`: default `false`. When `true`, a `Test` task in mode `auto` measures against the tree of its own last green run instead of the whole git diff, see [Incremental runs](Modes-and-red-runs.md#incremental-runs). The first of the Gradle property `-PtestImpact.incremental=<true|false>`, the environment variable `TEST_IMPACT_INCREMENTAL` and the block that is set wins; a value that is not `true` or `false` fails the build naming its source. It also reads and writes the baselines in the Gradle user home, which start another checkout of the same repository.
- `resultCache`: default `false`. When `true`, a `Test` task in mode `auto` leaves out the test classes that passed in at least 3 earlier builds with the same inputs, see [Result cache](Result-cache.md). The first of the Gradle property `-PtestImpact.resultCache=<true|false>`, the environment variable `TEST_IMPACT_RESULT_CACHE` and the block that is set wins; a value that is not `true` or `false` fails the build naming its source.
- `resultCacheTrust`: default empty. Classes the result cache may reuse although they read the clock or a random source, see [When a class you know is safe blocks reuse](Result-cache.md#when-a-class-you-know-is-safe-blocks-reuse). An entry is `clock`, `random` or a class pattern with the syntax of `alwaysRun`; `duration`, `network` and `container` are refused as groups. The first of the Gradle property `-PtestImpact.resultCacheTrust=<a,b>`, the environment variable `TEST_IMPACT_RESULT_CACHE_TRUST` and the block that is set wins, and replaces the others; a blank value counts as not set. At most 1000 entries of at most 512 characters. It is not part of any key and has an effect only with `resultCache`.
- `quickFailFast`: default `true`. The quick phase stops at the first failing test and keeps the red classes that did not run red; `false` runs every red class of the quick phase to the end, as before. Only the quick task is affected, the task you named always runs in full. See [Red runs](Modes-and-red-runs.md#red-runs).
- `order`: default `false`. When `true`, a `Test` task starts its classes red first, then from the fastest to the slowest, using the durations of earlier runs, see [Run order and durations](Modes-and-red-runs.md#run-order-and-durations). The first of the Gradle property `-PtestImpact.order=<true|false>`, the environment variable `TEST_IMPACT_ORDER` and the block that is set wins; a value that is not `true` or `false` fails the build with a message naming where it came from. The durations are recorded whatever the setting is; it changes only the order, never which classes run.
- `autoForks`: default `false`. When `true`, a `Test` task that keeps the default `maxParallelForks` of 1 gets a fork count computed from the recorded class durations, never above the cores of the machine, the cores that are idle and Gradle's `--max-workers`; with several forks the classes also start longest first inside each fork (Gradle deals the classes to the forks round-robin, so this orders a fork's work and does not shorten it). See [Fork count from durations](Modes-and-red-runs.md#fork-count-from-durations). The first of the Gradle property `-PtestImpact.autoForks=<true|false>`, the environment variable `TEST_IMPACT_AUTO_FORKS` and the block that is set wins; a value that is not `true` or `false` fails the build with a message naming where it came from. It changes how many JVMs run the classes, never which classes run.
- `wideChangePercent`, `wideChangeMinClasses`: when the selection holds more than `wideChangePercent` percent (1 to 100, default 60) of at least `wideChangeMinClasses` test classes (0 to 1,000,000, default 12), the whole task runs instead, with the reason `wide-change`, but only when the change lies in at least two modules; see [Wide change](Full-run-rules.md#wide-change).
- `broadRules`: ids of full-run rules that keep their first, wider form: `unknown-file-type` (every changed file of a source tree that is not Java, Kotlin or a resource runs every task) and `wide-change` (also one module can trip it) and `build-logic` (a changed precompiled convention plugin runs every task in full). Default: empty. Another id fails the build naming the valid ones; a changed build script always runs every task in full. Set it in the project of the task it should apply to. See [Narrowed rules](Full-run-rules.md#narrowed-rules).
- `dynamicPackages`: packages whose classes are loaded or called by name in ways bytecode cannot show. A class counts as reflecting when it calls `Class.forName` or another `Class` or `ClassLoader` lookup by name, `ServiceLoader`, `MethodHandles.Lookup`, `java.lang.reflect` (except `Array`), `kotlin.reflect.full` / `kotlin.reflect.jvm`, or `call` / `callBy` on any `kotlin.reflect` type. Such a class is assumed to reach its own package and the packages below it. A change in a listed package, or below it, reaches every class that uses reflection, wherever it lives.
- `alwaysRun`: test classes that run whatever changed. A pattern is made of letters, digits, `_`, `$`, `.` and `*`, where `*` matches any sequence including dots. A pattern without a dot matches the simple class name.

- `smoke { classpath; roots }`: opt-in; what a smoke run loads, read by `testImpactSmokeReach`, see [Smoke reach](Smoke-reach.md#configuration).

`dynamicPackages`, `alwaysRun` and `resultCacheTrust` accept at most 1000 entries of at most 512 characters. Invalid values of any property fail the build with a message naming the property and the value.
