# Full-run rules

A task runs in full, and the console line says `full: <id>`, in these cases. The report shows the same id in upper case with underscores.

| Id | Runs in full when |
| --- | --- |
| `analysis-error` | the analysis failed, for example the repository could not be read |
| `no-base` | the changes cannot be compared with a base commit: not a repository, no git, a shallow clone, no commit, a detached HEAD without `baseRef`, an unknown `baseRef` |
| `dependency-change` | a version catalog (`*.versions.toml`), a lock file (`*.lockfile`, such as `gradle.lockfile`) or a `verification-metadata.xml` changed, also on the old side of a rename |
| `toolchain-change` | `gradle/wrapper/gradle-wrapper.properties`, `gradle/wrapper/gradle-wrapper.jar`, `gradlew`, `gradlew.bat`, `gradle/gradle-daemon-jvm.properties`, `.java-version`, `.tool-versions`, `.sdkmanrc`, `mise.toml` or `.mise.toml` changed, or the Java launcher of the test task differs from the one of the last full run |
| `build-logic` | a build script, `buildSrc`, `build-logic` or another file of the build logic changed. A script of one module (`build.gradle`, `build.gradle.kts` or `gradle.properties` below the settings directory, not under `gradle/`, `buildSrc/` or `build-logic/`, and not in a nested build) runs only the tasks that live in that module or read its output; see [Module build scripts](#module-build-scripts) |
| `unknown-file-type` | a changed file inside a `src/<set>/` tree is not Java, Kotlin or a resource, for example `.proto`, or a `.java`, `.kt`, `.groovy` or `.scala` file lies outside every source root. A documentation or data file (`md`, `adoc`, `rst`, `txt`, and `json`, `csv` outside `main`) in a source tree runs the task only when a string of the task may name it; see [Data files](#data-files) |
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

Three rules are narrower than their first form. Each narrowing applies only when the reach can be shown; when it cannot, the older, wider rule stays. The ids in the console line and in the report are the same as before. The `broadRules` setting brings the old behaviour back, see [Configuration](Configuration.md).

### Module build scripts

A changed `build.gradle`, `build.gradle.kts` or `gradle.properties` of one module runs a task in full with `build-logic` only when the task lives in that module or below it, or reads a source, resource or class output directory below it (a task of a dependant module does). The project directories that the runtime class path of the task resolves count as read too, so a platform or aggregator module without source of its own reaches the module that resolves it. When the class path cannot be resolved the task runs in full. Any other task is left to the selection. The root script, `settings.gradle(.kts)`, anything under `gradle/`, `buildSrc/` or `build-logic/`, a script of a nested build and every other build file keep forcing the full run in every task; the report then shows the change as project-wide (`forced`).

A module script also stays a full run in every task when its text, before or after the change, names something beyond its own project: `allprojects`, `subprojects`, `rootProject`, `getRootProject`, `findProject`, `evaluationDependsOn` and `evaluationDependsOnChildren`, `configure(`, `parent`, `childProjects`, `getAllprojects`, `getSubprojects`, `getByPath`, `findByPath`, `gradle.` (the `Gradle` object, also after a dot), or a `project(...)` call that is assigned, or followed by a block, a member access, `?` or `!`; a `project(...)` used as a direct dependency argument does not count. A side that cannot be read, is over 512 KiB or is not valid UTF-8 counts as naming them.

### Data files

A changed file with the extension `md`, `adoc`, `rst` or `txt` inside `src/<set>/`, or `json` or `csv` inside a source set other than `main` (not a resource of the task, which has its own rule) no longer runs everything for its kind alone. It runs the task in full, as `unknown-file-type`, only when a string of the task names it: its path, a directory above it, its file name or a pattern it matches, found in a class, a mention or a scanned text resource. A class that spells a source root, or a text that could not be read in full, names every file. A file nothing names selects nothing. A file of any other extension in a source tree still runs everything, and so does a `json` or `csv` file of the `main` source set, which may feed a code generator.

### Wide change

The rule judges the number of changed modules: the directory before the last `/src/<set>/` of every changed source or resource file, or the directory of a file outside a `src` tree. It fires only when at least two modules changed and the selection is above the threshold. A widely used constant of one module is a selection the plugin handles; a change across modules is the case the rule exists for. The module count comes from the whole diff, also with `incremental` on, so a narrowed run never hides a change in several modules.

## History marker

After a green full run that the plugin decided, it writes `build/testimpact/history/<task>.properties` in the build directory of the project. It holds the Java launcher of the task. The next build selects only when the marker exists; a task without one, such as a new test suite, runs in full with `first-run` while the other tasks of the project still select. A full run that Gradle restores from the build cache writes it too. The exception is a task with `ignoreFailures = true`: its cached result may hide failures, so the next build after `clean` stays `first-run` and executes the tests. A subset run, a failed run, a `--tests` run and an up-to-date run do not write it, and a damaged marker counts as no history.

`clean` removes the marker, so the next build is `first-run`; the full run that follows writes it again, whether the tests execute or the result comes from the build cache. On CI the marker is only there when `build/testimpact/history` is restored from a cache; without it, every build starts with `first-run`.

The launcher is read from the toolchain of the test task. When it differs from the recorded one, the task runs in full with `toolchain-change`. If the launcher cannot be determined, the check is skipped.
