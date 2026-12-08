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
- A data file (an ABI dump `<module>/api/*.api` outside `src`, or inside a `src/<set>/` tree `md`, `adoc`, `rst`, `txt`, and `json`, `csv` in a known test source set: `test`, `jmh`, `integrationTest`, `functionalTest`, `*Test`), outside every configured source folder of the project (a file under one, also a flat `srcDir("src")` or a custom `srcDir`, keeps `unknown-file-type`, and so does a file below a `java`, `kotlin`, `groovy` or `scala` folder after any `src` of its path), is mapped only through strings of the task and string literals that name it in the build scripts above it or of the task's project and in the build logic of the repository (`buildSrc/`, `build-logic/`, `gradle/`, included builds inside the repository, scripts applied from there). A path the build hands to the test counts as named: a file, or a folder above it, that is a declared input of the Test task or the value of one of its system properties (also through a `jvmArgumentProvider`, a `systemProperties` map or an `environment(...)` entry; a glob value names the folder before its first wildcard), and a file beside it in the same `src/<set>/` folder. The declared inputs are read at execution, so a file added to a declared folder later is named too; the one exception is a `jvmArgumentProvider`: with the configuration cache on it is read when the cache entry is stored, so a path it computes from something outside the build (an environment value, a file) is not read again until the entry is rebuilt. The remaining gap is a declared folder whose last file was deleted: it is no longer an input that exists, and a file that returns to it is named only by a file beside it, a script or the build logic. A path a test computes at run time (concatenated parts, a directory walk), a script or a convention plugin that builds the path from pieces and does not hand it to the task as an input or a property, a plugin that comes as a binary or from a build outside the repository and feeds a conventional directory to a code generator, the script of a third project (neither above the file nor the task's) that feeds the file to a code generator whose output reaches the task, and a file read through a path outside every `src/<set>/` tree are not seen; list such tests in `alwaysRun`.
- A changed precompiled convention plugin runs only the tasks it can reach (see [Full-run rules](Full-run-rules.md#precompiled-convention-plugins)). The reach is read from the plugins each project applied and from the paths of the task. Not seen, so not narrowed or only as far as the model goes:
  - a script applied by file (`apply(from = ...)`), a plugin class, a helper source and a binary plugin: they keep the full run, because no public Gradle model names the projects they reach;
  - a change that only differs in state the plugin keeps outside the projects (static state of the build logic classes, a file the plugin writes at configuration time) reaches a task only through the applier it names;
  - an applier's output that reaches a test without its build directory on the path, among the declared input files or in a path-valued system property (a directory input is read through the files it holds at selection time, so a directory that a task fills later is not seen);
  - forms the text check of the changed script does not recognise (a call hidden in a string, a call through a name the script computes, a helper reached by reflection): set `broadRules = ["build-logic"]` when a plugin does that;
  - under configure-on-demand a logic change runs every task in full while a project of the build is not configured, because the plugins of a project Gradle skips cannot be recorded without configuring it;
  - helpers are matched by the words they declare, so a helper in another language or file kind than `kt`, `java` and `groovy` is not followed (another convention script only passes on the extensions it registers and the logic types it reads), and a build with more than 2000 logic sources keeps the full run;
  - data the script hands to a reaching helper is followed through calls, the extensions the helper registers and the logic types it reads; a value handed over another way that holds no token, such as a file the script writes and the helper reads, is not;
  - helpers in binary dependencies of the logic build (a library or a plugin jar on its classpath) are not followed: a script that calls one, or writes into its extension, is judged as if the call reached nothing. Set `broadRules = ["build-logic"]` when such a library reaches across projects.
- A changed module script that is not a pure change of dependency coordinates (a task, a property, a plugin, a block) runs every task in full with `build-logic`. A coordinate-only change is narrowed to the tasks the module reaches, see [Full-run rules](Full-run-rules.md#module-scripts); it still misses a test that reads another module's script or outputs at run time without any declaration, the build script of another project that reads the declarations of the changed module (`project(":b").configurations`, `.dependencies`) and uses them for something the resolved classpath and the test configuration of the task do not show, a lazy argument provider of the Test task whose value changes with the coordinate (only the number of providers is fingerprinted, not what they return), a binary plugin that changes the behaviour of a task of another project from the declarations without touching its classpath or test configuration, and a snapshot dependency that changes under the same version.
- With `incremental` on, a test that passed once is trusted until a file it reaches changes: a flaky test that was green at the last snapshot is not run again for an unrelated change. The environment variables of the test JVM are not part of the snapshot, they differ between shells and would invalidate it constantly. Inputs git does not see are as invisible as in a run without the setting, see above. The snapshot is local to the build directory; it is not shared between machines or CI runs.
- `testImpactBaseline` builds the base ref's tip in a scratch worktree, so a commit whose build needs files that are not in git (a local properties file, a generated secret) fails there, and nothing is fetched for it. A red nested build fails the task; the baselines of the modules that were green stay, the failing one has none. Submodules are not initialised in the scratch worktree, so a build that needs their files fails there; the scratch worktree is `<repository directory>.testimpact-baseline` beside the repository, which must be writable.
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

## Result cache

What the [result cache](Result-cache.md) cannot see, so a class can be left out although it would fail:

- The environment variables a test reads from the shell. Only the entries the build script adds to the task are part of the key; the ones the task inherits differ between shells and would stop any sharing. A test that reads such a variable should set it in the build, or be listed in `alwaysRun`.
- Test order pollution: a class is judged alone, so a class that passes only after another one set shared state (a static field, a file in the temp directory, a database) can be left out although a full run would fail it.
- A clock, random source or network call inside a library. Only the call sites of project classes are looked at, so a library that reads the clock internally stays invisible.
- A random source that a class receives from a library is not seen. Building or fetching one (`new Random()`, `Random.Default` read as a value), `list.random()` and `shuffle()` without a source argument are counted as `random`. A fixed-seed source is not counted, and neither is one whose seed comes from a place the scan does not follow.
- A class vouched for with `resultCacheTrust` stays reused while its key does not move, even if it reads the clock and then decides a result.
- A duration read outside the test roots is ignored: production code that branches on `System.nanoTime` can change a result without moving any key.
- Files and services outside the build that a test reads, as for any selection.
- Documentation and repository metadata (`*.md`, `*.adoc`, `*.rst`, a top-level `docs/`, `.github/`, `.idea/`, `LICENSE`, `NOTICE`, `CODEOWNERS`, `.gitignore`, `.gitattributes`) are exempt from the rule that refuses the cache for a change outside the source trees. A test that reads such a file (a hygiene test that reads `README.md`, say) can stay left out after a change to that file. List such a test in `alwaysRun`.
- An absolute path in a JVM argument, a system property or the working directory (outside the project) is part of the key, so two checkouts in different directories do not share entries for such a task.

What keeps the cache from reusing classes it could reuse. On a Kotlin project with 49 test tasks and 1359 test classes, a model of the cache estimated 13 classes with a key while reads behind folded constants still refused, and about 398 (29 %) once they no longer did. Most of the rest are held by:

- Reflection by a computed name, member reflection (`getDeclaredFields`, `getMethod`, `kotlin.reflect` calls), every use of `ServiceLoader` and `defineClass` refuse every class above them, and they cannot be trusted. A lookup by a constant name (`Class.forName("com.example.Target")`, `loadClass`/`findClass` with a literal) no longer refuses: the target is part of the key. Only a call site of exactly that shape counts; a name chosen by a branch, passed in or reached through a method reference stays refused. A data source that loads its JDBC driver by name held 196 test classes, a driver class 67, and a server adapter that looks up a version-specific class 39.
- A helper inside the test roots that reads the clock or a random source refuses every test that uses it, because trust never reaches the test roots. Four such fixtures held 41, 29, 29 and 17 test classes. A helper in a `testFixtures` or `testkit` module is held to the same rule: it refuses for `duration` too, and `resultCacheTrust=clock` or `random` does not lift it; only a class pattern naming it does.
- Taint is counted per class, not per method (a constant-name lookup is judged per call site, but a computed one or member reflection still is not). An interface whose companion calls `Class.forName` with a computed name in one function taints every class that mentions the interface type, even when none of them calls that function.
- With `order` or `autoForks` on, the orderer jar the plugin puts on the test classpath counts as a library in the keys, so switching either setting makes every class wait for three builds again.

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
