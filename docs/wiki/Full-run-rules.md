# Full-run rules

A task runs in full, and the console line says `full: <id>`, in these cases. The report shows the same id in upper case with underscores.

| Id | Runs in full when |
| --- | --- |
| `analysis-error` | the analysis failed, for example the repository could not be read |
| `no-base` | the changes cannot be compared with a base commit: not a repository, no git, a shallow clone, no commit, a detached HEAD without `baseRef`, an unknown `baseRef` |
| `dependency-change` | a version catalog (`*.versions.toml`), a lock file (`*.lockfile`, such as `gradle.lockfile`) or a `verification-metadata.xml` changed, also on the old side of a rename |
| `toolchain-change` | `gradle/wrapper/gradle-wrapper.properties`, `gradle/wrapper/gradle-wrapper.jar`, `gradlew`, `gradlew.bat`, `gradle/gradle-daemon-jvm.properties`, `.java-version`, `.tool-versions`, `.sdkmanrc`, `mise.toml` or `.mise.toml` changed, or the Java launcher of the test task differs from the one of the last full run |
| `build-logic` | a build script, `buildSrc`, `build-logic` or another file of the build logic changed. A script of one module (`build.gradle`, `build.gradle.kts`, `gradle.properties`) runs every task as well. Only a precompiled script plugin is narrowed to the tasks it reaches, see [Precompiled convention plugins](#precompiled-convention-plugins) |
| `unknown-file-type` | a changed file inside a `src/<set>/` tree is not Java, Kotlin or a resource, for example `.proto`, or a `.java`, `.kt`, `.groovy` or `.scala` file lies outside every source root. A documentation or data file (`md`, `adoc`, `rst`, `txt`, and `json`, `csv` in a known test set) in a source tree runs the task only when a string of the task may name it; see [Data files](#data-files) |
| `resource-change` | a resource file changed and the classes that read it cannot be told: a resource is narrowed to its readers only when it lies on a root of the test task (layout roots incl. split roots, `compileOnly` roots) in a directory that is a package of a scanned class, and the classes that name it are known; a resource of a module that is not on the task's roots, a text or descriptor too large to read, or any string of the task that may name the file, a directory above it or a pattern it matches without a known reader runs the task in full. A resource that is gone (deleted, renamed, moved away) runs in full as well, see [Known gaps](Known-gaps.md) for what reading does not see |
| `no-index` | a changed source file resolves to no class, or an archive or a classpath root could not be read into the class graph (also more than 512 MiB read from one root, or a descriptor over 8 MiB: then every selection of the build runs in full), or the seed scan could not read a class file whose name cannot be derived from its path (`module-info.class`); a single unreadable class file does not cause it, see [How tests are selected](How-tests-are-selected.md) |
| `first-run` | no earlier full run of this task is recorded |
| `wide-change` | the change lies in at least two modules and reaches more than `wideChangePercent` of the test classes and at least `wideChangeMinClasses`; the detail names the number of modules. A change in one module never trips it, see [Wide change](#wide-change) |
| `not-recognised` | no selected class is recognised as a test class |
| `unsupported-framework` | the test framework is not supported |
| `unknown-engine` | a JUnit Platform engine is missing or not supported |
| `mode-full` | `mode` is `full` |
| `mode-off` | `mode` is `off`, the plugin leaves the task as it is |
| `user-tests` | the build was given `--tests` |

Changes to documentation and other files outside every `src/<set>/` tree and outside the build logic, such as `README.md`, do not trigger a rule. A file outside the roots that is deleted or moved away does: the old side cannot be matched against the roots, so the task runs in full. A file in a source root added by the build, for example a generated source directory, is treated like any other source file.

With `incremental` on, every rule above still judges the full git diff against the base, never only the files that differ from the last green run, so a build-logic, toolchain, dependency or resource change on the branch keeps forcing a full run as without the setting. `wide-change` is the one rule judged on the narrowed selection. The ids of the snapshot reasons are on [Incremental runs](Modes-and-red-runs.md#incremental-runs).

A test that reads a file outside every `src/<set>/` tree through its path is never seen as affected by a change of that file, see [Known gaps](Known-gaps.md).

## Narrowed rules

Three rules are narrower than their first form. Each narrowing applies only when the reach can be shown; when it cannot, the older, wider rule stays. The ids in the console line and in the report are the same as before. The `broadRules` setting brings the old behaviour back, see [Configuration](Configuration.md). A changed build script is not narrowed: the script of one module runs every task in full with `build-logic`, like any other file of the build logic. Only a precompiled script plugin is, as described next.

### Precompiled convention plugins

A changed precompiled script plugin of `buildSrc/`, `build-logic/` or another included build of the repository (`src/main/groovy/<id>.gradle`, `src/main/kotlin/<id>.gradle.kts`) runs in full, as `build-logic`, only the tasks it can reach:

- a task of a project that applies the plugin, also through another convention plugin that applies it (the plugins each project applied are recorded while the build is configured);
- a task that consumes the output of such a project: the build directory of an applier on its test runtime path, among its declared input files, or in a path-valued system property.

Every other task is selected as if the file had not changed, and the file does not reach the seed selection as an unknown change. The plugin id is derived from the file name and its `package` line, and must appear in the plugin descriptors (`META-INF/gradle-plugins`) of the logic build; an id that cannot be derived or found keeps the full run.

What stays a full run with `build-logic`, for every task:

- a plugin class, a helper source, a logic build script, a settings or init plugin, a script applied by file (`apply(from = ...)`) and a changed `plugins {}` entry of the script;
- a script that uses cross-project or global-state calls (`allprojects`, `subprojects`, `rootProject`, `gradle.`, `project(...)`, reflection and the like), or that calls build logic that does;
- a build with isolated projects, because the record of applied plugins reads other projects;
- an entry of a task's path under no known build directory, inside the repository;
- a state the model cannot read (a plugin record that is missing, input files that cannot be listed).

`broadRules = ["build-logic"]` brings the old behaviour back for every build-logic change. The result cache still refuses for such a change. What the narrowing does not see is on [Known gaps](Known-gaps.md).

### Data files

A changed file with the extension `md`, `adoc`, `rst` or `txt` inside `src/<set>/`, or `json` or `csv` inside a known test source set (`test`, `jmh`, `integrationTest`, `functionalTest` or a name ending in `Test`; not a resource of the task, which has its own rule) no longer runs everything for its kind alone. It runs the task in full, as `unknown-file-type`, only when a string of the task names it: its path, a directory above it, its file name or a pattern it matches, found in a class, a mention or a scanned text resource. A class that spells a source root, or a text that could not be read in full, names every file. A build script names the file the same way through any of its string literals, read against the repo-relative path and the path from the script's directory, for the build script of every directory that holds the file (its module and every directory up to the repository top) and of the task's project and every project above it: a code generator input (`source = files("src/test/schema")`) or a directory a task copies (`processResources { from("src/main/templates") }`) reaches the tests through the script alone. A literal that is a single directory at or above the source set (`"test"`, `"main"`, `"src"`, `":core"`) is not counted, since it names a task, a set or a project far more often; a script that exists but cannot be read names every file. The build logic names the file through its string literals too: the scripts and the Kotlin, Java and Groovy sources below `buildSrc/`, `build-logic/`, `gradle/` and the included builds inside the repository, each literal read against the repo-relative path and the path from every directory above the `src/<set>/` tree of the file, since a convention plugin runs for whichever project applies it. Build logic that cannot be read in full (an unreadable or non-UTF-8 file, a file over 512 KiB, more than 2000 files or 16 MiB, an `includeBuild` whose path is computed) names every file, and so does a script above the file or of the task's project that applies a script (`apply(from = ...)`) whose text was not read. Scripts are read from the worktree. A file nothing names selects nothing, but the [result cache](Result-cache.md) still refuses for it: a recorded green result cannot vouch for a changed data file. Only a file outside every configured source folder of the project is narrowed. A data file under any configured source folder (`src/test/java`, a flat `java.srcDir("src")`, a custom `srcDir("src/test/approvals")`) is not narrowed and keeps `unknown-file-type`: a library such as ApprovalTests stores `FooTest.bar.approved.txt` beside the test and builds the path at run time, so no string names it. A file no configured source folder of the projects holds is judged by its path alone and keeps `unknown-file-type` as well when a `java`, `kotlin`, `groovy` or `scala` folder follows the set after any `src` of the path, not only the last one (a package named `src` does not hide it). A file of any other extension in a source tree still runs everything, and so does a `json` or `csv` file of any other set (`main`, Android variants such as `debug`, custom names), which may feed a code generator. The set is the folder after the last `src/` of the path, so a module nested under a `src` folder (`src/gen/src/main/api.json`) is read as its own; `main` and every set ending in `Main` (Kotlin Multiplatform `commonMain`, `jvmMain`, the Apollo default `src/commonMain/graphql`) are main sets, and a file below any main set stays in it.

### Wide change

The rule judges the number of changed modules: the directory before the last `/src/<set>/` of the source or resource root of every changed source or resource file, or the directory of a file outside a `src` tree. The root is the file's directory without the package of the classes it declares, or without its resource path, so a package or resource folder named `src` does not split a module. It fires only when at least two modules changed and the selection is above the threshold. A widely used constant of one module is a selection the plugin handles; a change across modules is the case the rule exists for. The module count comes from the whole diff, also with `incremental` on, so a narrowed run never hides a change in several modules.

## History marker

After a green full run that the plugin decided, it writes `build/testimpact/history/<task>.properties` in the build directory of the project. It holds the Java launcher of the task. With `incremental` on, an accepted baseline stands in for a missing marker and its Java launcher feeds `toolchain-change`, see the baseline notes on [Incremental runs](Modes-and-red-runs.md#incremental-runs). The next build selects only when the marker or such a baseline exists; a task without one, such as a new test suite, runs in full with `first-run` while the other tasks of the project still select. A full run that Gradle restores from the build cache writes it too. The exception is a task with `ignoreFailures = true`: its cached result may hide failures, so the next build after `clean` stays `first-run` and executes the tests. A subset run, a failed run, a `--tests` run and an up-to-date run do not write it, and a damaged marker counts as no history.

`clean` removes the marker, so the next build is `first-run`; the full run that follows writes it again, whether the tests execute or the result comes from the build cache. On CI the marker is only there when `build/testimpact/history` is restored from a cache; without it, every build starts with `first-run`.

The launcher is read from the toolchain of the test task. When it differs from the recorded one, the task runs in full with `toolchain-change`. If the launcher cannot be determined, the check is skipped.
