# Known gaps

## Not guaranteed

Some links between code and tests do not show up in bytecode, so selection can miss them:

- Tests that reach code only through reflection with computed names.
- Class names inside resources that are not scanned. A text resource is read for the paths and file names inside it (see below), but class names are taken only from descriptors: files under `META-INF/` (except `.kotlin_module` and signature files `.SF`, `.RSA`, `.DSA`, `.EC`) and files with the extension `yml`, `yaml`, `properties`, `json`, `xml`, `conf`, `toml`, `txt` or `mf`; other resources count by path only.
- Reflection on classes outside the package of the reflecting class that is not listed in `dynamicPackages`.
- External state such as databases, files outside the build, and the environment.
- Non-JVM tests.

Run the full suite on your main branch and before a release. Treat selection as a fast feedback loop, not a replacement for the full run.

## Known gaps in selection

Closed gaps are not listed: a changed resource is mapped to the classes that read it (see [Full-run rules](Full-run-rules.md), `resource-change`), resource folders outside the conventional layout and constants of a `compileOnly` project dependency are followed, and a constant folded into an unreadable class falls back to a full run when it may matter. What stays:

- A non-JVM file outside every `src/<set>/` tree and outside the build logic, for example a data file in a non-conventional directory next to `src`, is not seen as a change that matters. A sound rule would run every task in full on each edit of a file next to `src` such as `README.md` or a CI file, and nothing in the bytecode shows which tests read such a file. If tests read it, list them in `alwaysRun`, and run the full suite on your main branch.
- With `ignoreFailures = true` on a test task, a failed full run still counts as a green one for the history marker and writes it. The red-run memory above still records the failure and keeps a full run owed. A cached result cannot tell a green run from such a red one, and the red memory is not restored with it, so a full run restored from the build cache writes no marker for a task with `ignoreFailures = true`.
- A constant folded into an unreadable class from a changed class and re-exported from there to a third class is not followed. The fallback is a full run: when a class cannot be read and a changed class that owns constants is reached, every test class of the task is selected, which normally ends as `wide-change`. A build cannot normally produce an unreadable class, so this is the safety net only.
- `wide-change` fires only when the change lies in at least two modules, and `wideChangePercent` stays at 60. A one-module change that reaches many classes is selected; the recall harness measured the selection against the full run and found the failing classes inside it. `broadRules` restores the old rule, see [Configuration](Configuration.md).
- a data file (`md`, `adoc`, `rst`, `txt`, and `json`, `csv` in a known test source set: `test`, `jmh`, `integrationTest`, `functionalTest`, `*Test`) in a source tree is mapped only through strings of the task and string literals that name it in the build scripts above it or of the task's project and in the build logic of the repository (`buildSrc/`, `build-logic/`, `gradle/`, included builds inside the repository, scripts applied from there). A path a test computes at run time (concatenated parts, a directory walk), a script or a convention plugin that builds the path from pieces or reads it from a property, a plugin that comes as a binary or from a build outside the repository and feeds a conventional directory to a code generator, the script of a third project (neither above the file nor the task's) that feeds the file to a code generator whose output reaches the task, and a file read through a path outside every `src/<set>/` tree are not seen; list such tests in `alwaysRun`.
- A module build script is judged by the directories it reaches and by text, in both directions: what the changed script itself names, and whether any project script, build-logic source, applied script or settings script of the build may get hold of another project (then every module script runs every task, see [Module build scripts](Full-run-rules.md#module-build-scripts)). What remains unseen: a plugin that comes as a binary or from a build outside the repository and reads other projects, since it has no text in the repository; a hook registered by an init script; a `subprojects { }` or `allprojects { }` block in any project script, the root or a parent one, that collects values of the projects it walks in a variable of its own script and hands them to another project or to a task of its own project, such as a parent script feeding the collected versions to its own Test task (the block itself is a let-through shape); state shared through the build JVM in a form that is not counted (see the counted forms in [Module build scripts](Full-run-rules.md#module-build-scripts)): a file one project writes at configuration time and another one reads, an environment or JVM setting changed by other means than `System`, a static field of a library class or of a binary plugin, a field set by reflection, and a singleton whose braces a string template hides from the text reading; a member reached by a name computed at run time or by reflection; a Groovy slashy or dollar-slashy string that hides code from the comment rule; and a Test task that reads another project's output through a path its build never declares as an input or a task dependency (a hard-coded `"../b/build/libs/b.jar"` in a system property). The root script and shared build logic always run in full when they change. The price of the whole-build rule is precision, not safety: one such text anywhere, also in a project no task reads, or build logic that mentions `rootProject` or `parent` beyond the let-through members (a `file.parent` in a plugin source counts), gives up the narrowing for every module script of the build. A task whose class path holds a project of an included build (a composite build) runs in full on every module script change, as the reach into the other build is not followed, and so does every task of a build with isolated projects on, as the other projects cannot be looked at there.
- With `incremental` on, a test that passed once is trusted until a file it reaches changes: a flaky test that was green at the last snapshot is not run again for an unrelated change. The environment variables of the test JVM are not part of the snapshot, they differ between shells and would invalidate it constantly. Inputs git does not see are as invisible as in a run without the setting, see above. The snapshot is local to the build directory; it is not shared between machines or CI runs.
- Project outputs that a build step transforms into the Gradle user home are not scanned.
- Frameworks that find tests by scanning the classpath, such as Cucumber or custom runners, are not understood.

### What resource reading does not see

A changed resource selects the classes that name it. A class names a resource by a constant or inline path (a class loader call, a `Path`, a `File`, an annotation value, a pattern, a path inside a longer text, the default of a `${name:default}` placeholder), or by the path of a descriptor (a scanned text resource that lists it). Paths are normalised before the comparison: separators, case, schemes such as `classpath:`, `file:` and `jar:file:...!/`, URLs (only the path counts), placeholders, dotted package names and the pieces of a text. Not visible to it:

- A reader that lower-cases or otherwise rewrites the class name to derive the file name (`Limits` read as `limits.yml`) without a scanned loader call.
- A path assembled from non-constant values, a root made of the words of two classes, a walker whose root is computed (`Files.walk(dir)` with `dir` from a system property), and patterns without any constant path part (`%s/%s`, `file:%s`).
- UTF-16 text without a byte order mark that is mostly CJK.
- Links to text files that are not descriptors.
- A text past 8 MiB, or past the budget of its classpath root (64 MiB read and 100 000 distinct strings kept, 400 000 kept occurrences), and a descriptor whose naming strings do not fit. Such a text is not read and may name anything, so every resource change of the build runs in full while class changes still narrow.
- An include that is not a descriptor, and everything below `META-INF/maven/`.

When the reading is unknown or doubtful, the task runs in full with `resource-change`; this is the safe side.

## Known gaps in run order

- Ordering works for JUnit Jupiter 5.8 or newer only. JUnit 4, TestNG and older Jupiter keep their order, and durations are recorded for the engines that report classes.
- The order applies inside one test JVM. With `maxParallelForks` above 1 or `forkEvery` each fork orders its own classes, and Gradle decides which fork gets which class.
- `testImpactQuick<Name>` neither records nor orders; the red classes are the first thing it runs anyway.
- An orderer you configure yourself wins over `order`; the plugin then leaves the run alone.

## Known gaps in the fork count

- The fork count is computed from the classes' recorded times, not from a plan of which class goes to which fork. Gradle hands the classes to the forks round-robin in the order it scans them, so two long classes can land in the same fork and the run is shorter only on average. Longest-first ordering applies inside each fork.
- The idle cores come from one sample of the cpu load taken when the task starts. A machine that gets busy afterwards, or idle only for that moment, is not followed, and a platform that reports no load counts every core as idle.
- A fix between two runs can look like a fork problem: a class that failed in a forked run and passed alone after being repaired is named not fork-safe. The name stays and the task keeps its own fork count until `clean` or the deletion of `build/testimpact/durations/<task>.txt`.
- A class without a recorded time counts 0 ms, so a new slow class is not part of the computation until it has run once.
