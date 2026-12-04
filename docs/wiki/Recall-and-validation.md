# Recall and validation

## Recall

A selection is only worth having if it never drops a test that would have failed. The recall harness measures that. It injects a small fault (a mutant) into a project, runs the whole test suite, and runs the selection for the same change. A mutant is caught when every test class that failed in the full run was also selected, and escaped when a failing class was left out.

Mutant kinds:

- `negate_condition`: flips a condition.
- `return_default`: replaces a returned value with a default.
- `remove_call`: deletes a call statement.
- `change_constant`: changes a constant.
- `change_inherited`: changes the body of an overriding member (a class that implements or extends a base), so tests of the base and of its other subclasses have to be selected.
- `change_resource`: changes a resource file.
- `change_build_script`: changes a marked line (`recall-mutant`) of a module build script. It runs every task in full by `build-logic` and is measured by the git-diff mode only.
<<<<<<< HEAD
- `change_convention_plugin`: changes a marked line (`recall-mutant`) of a Groovy convention plugin under `build-logic/` or of a script applied by file under `gradle/`. A plugin that only one corpus project applies (through a second plugin that applies it) runs that project's test task in full by `build-logic` and every other task runs nothing; the applied script has no model and runs every task in full. The incremental modes skip this kind too.
- `change_data_file`: changes a documentation or data file (`md`, `adoc`, `rst`, `txt`, `json`, `csv`) in a source tree. A file no string names selects nothing, so the mutant of the corpus's `api/src/main/docs/notes.md`, which no test reads, survives by design and must run no test. A file a build script names runs that task in full by `unknown-file-type`: the mutant of `core/src/test/data/expected.json`, which `ExpectedDataTest` reads and the core build script declares by its path as a test input, must be killed and caught that way. Without the input Gradle would reuse the test result from the build cache and the mutant would survive. The script names the file, not its folder: the string `src/test/data` reads as a source layout root and names every data file of the repository, so the documentation file would run the core tests in full.
=======
- `change_data_file`: changes a documentation or data file (`md`, `adoc`, `rst`, `txt`, `json`, `csv`) in a source tree. A file no string names selects nothing, so the mutant of the corpus's `api/src/main/docs/notes.md`, which no test reads, survives by design and must run no test. A file a build script names runs that task in full by `unknown-file-type`: the mutant of `core/src/test/data/expected.json`, which `ExpectedDataTest` reads and the core build script declares by its path as a test input, must be killed and caught that way. Without the input Gradle would reuse the test result from the build cache and the mutant would survive. A file only a test input and a system property hand to the test, `api/src/test/tables/quota.csv` (the folder arrives through the Gradle property `corpus.tables`, no string names it), runs that task in full by `unknown-file-type` too and must be caught. The script names the file, not its folder: the string `src/test/data` reads as a source layout root and names every data file of the repository, so the documentation file would run the core tests in full.
>>>>>>> origin/master

The four kinds `change_resource`, `change_build_script`, `change_data_file` and `change_convention_plugin` are decided by a change rule, not by the class graph, so a run in full by that rule counts as caught and the incremental modes skip the build-script and convention-plugin kinds.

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

<<<<<<< HEAD
The bundled corpus (`plugin/src/recallCorpus`, Java and Kotlin modules, a module `wide` whose one constant is read by 13 test classes, one of them in a directory that differs from its project path, with test fixtures, inheritance, constants, inline functions, a service provider, resources, class names in strings and resources, `dynamicPackages` reflection, nested, inner and anonymous test classes, an abstract test base in test fixtures and a custom test suite) gives, with the fixed seed 20260101 of `:plugin:recallTest`, 66 mutants, recall 100.0 %, precision 18.6 % and saving 82.0 % (five mutants run in full: a changed build script and the two convention-plugin mutants by `build-logic`, a changed data file that a test names by `unknown-file-type`, and a changed resource that no class names by `resource-change`). The corpus test also asserts that a changed convention plugin runs in full only the one project that applies it (`modules/appk`, through a second plugin) and nothing in the others, that a script applied by file runs every task in full, that an unread documentation file runs no test, that the data file a test reads keeps the full run by `unknown-file-type` and is caught, and that the constant of `wide` is selected with all its 13 classes and caught instead of falling to `wide-change`; it accepts 35 to 70 mutants. The figures are reproducible: the same seed gives the same report. Before the first mutant the harness builds the unmutated project once in `auto` mode, so the run history a user has after one green build exists and no mutant is measured on the `first-run` fallback; a `first-run` in a mutant run is reported as a harness fault and fails the corpus test. The same run checks the harness itself: a deliberately blind selector must be caught with escapes, otherwise the measurement would prove nothing.
=======
The bundled corpus (`plugin/src/recallCorpus`, Java and Kotlin modules, a module `wide` whose one constant is read by 13 test classes, one of them in a directory that differs from its project path, with test fixtures, inheritance, constants, inline functions, a service provider, resources, class names in strings and resources, `dynamicPackages` reflection, nested, inner and anonymous test classes, an abstract test base in test fixtures and a custom test suite) gives, with the fixed seed 20260101 of `:plugin:recallTest`, 65 mutants, recall 100.0 %, precision 18.9 % and saving 81.8 % (four mutants run in full: a changed build script by `build-logic`, the two changed data files a test reads or the build hands to it by `unknown-file-type`, and a changed resource that no class names by `resource-change`). The corpus test also asserts that an unread documentation file runs no test, that the data file a test reads, and the one handed through an input and a property, keep the full run by `unknown-file-type` and are caught, and that the constant of `wide` is selected with all its 13 classes and caught instead of falling to `wide-change`; it accepts 35 to 70 mutants. The figures are reproducible: the same seed gives the same report. Before the first mutant the harness builds the unmutated project once in `auto` mode, so the run history a user has after one green build exists and no mutant is measured on the `first-run` fallback; a `first-run` in a mutant run is reported as a harness fault and fails the corpus test. The same run checks the harness itself: a deliberately blind selector must be caught with escapes, otherwise the measurement would prove nothing.
>>>>>>> origin/master

## Selection modes

Every way the plugin can skip tests has a harness mode, and a run measures all of them. The git-diff mode measures every planned mutant. The other modes measure a small sample of the same mutants against the same full run (the oracle), after putting the project in the state the mode promises; the selecting build starts from that state for each mutant, never from a snapshot an earlier mutant left behind. The prior edit of a scenario is a comment appended to one file, which moves no line and changes nothing that runs, so the oracle stays valid.

| Mode | Measures |
| --- | --- |
| `git-diff` | The selection from the git diff alone, `incremental` off. Every planned mutant. |
| `incremental-fresh` | `incremental` on, the snapshot was recorded from this tree: the mutant differs from it, plus at most the one file that consumes it (1 or 2 changed files). |
| `incremental-stale` | The snapshot is older than the tree: the prior edit and the mutant both count as changed. |
| `incremental-absent` | `incremental` on without a snapshot. |
| `incremental-other-worktree` | The snapshot was recorded in another worktree of the same project (on a branch of its own, as a detached HEAD has no base and runs everything); the plugin keys nothing on the path, so the snapshot is used like a stale one (2 changed files, 1 when the mutant lies in the prior-edit file). |
| `incremental-other-base` | The snapshot names another base commit and has to be refused. |
| `baseline` | A checkout of the same commit with no run history and no snapshot of its own selects from the baseline of its merge base ([Baselines](Modes-and-red-runs.md)): every selecting record has to carry the commit of that baseline, exactly 1 changed file differs (the mutant: there is no prior edit and the baseline lists no files), and a `first-run` fallback is a harness fault. |
| `result-cache` | `resultCache` on after three priming builds: classes with an unchanged closure key are reused, the rest run. The constants file is clock-flagged, one class reads only a duration and one reads the clock but is trusted, so the classes that test them stay reusable and their keys must move with every mutant there. |

The snapshots come from a real green incremental build of the tree with the prior edit, run without run history and without the build cache: every task then runs its whole suite and records a snapshot. With a history a task the prior edit selects nothing for is skipped and records none, and a task restored from the cache or found up to date runs no recording step either, so the prime would leave only some tasks a snapshot. A prime that still leaves none is a harness fault that carries the outcome of the test tasks and the plugin's reason (`no snapshot recorded (...)`).

The incremental modes measure the first 8 planned mutants without the build-script kind (a build script runs in full by a change rule in every mode; the git-diff mode measures it) (the kinds take turns, so every other kind is in it) and up to 2 more in the file of the prior edit. The state a task reports on its console line has to be the one the mode promises; any other state, or no incremental line at all, is a harness fault. A task a change rule ran in full (build logic, resource, unknown file type) never reaches the snapshot and promises nothing, except `wide-change`. So that this exemption cannot hide a broken harness, a mode in which no sampled mutant had a task that promises a state is a fault too, and a mode cannot pass without having checked a state.

The `baseline` mode needs a Gradle user home of its own, so the baseline it publishes does not reach the other modes (where it would stand in for the snapshot they promise to be missing or refused). Its prime is one full incremental build of the clean project in a TestKit directory of its own, which publishes the baseline of the commit; the mutants are then applied to a second work tree of that commit (on a branch of its own), whose run history and snapshots are deleted before every build, so each selection goes through the baseline. That work tree never publishes: a mutant makes it dirty. The oracle still runs in the project. A prime that publishes no baseline is a harness fault.

The rule is zero escapes: `:plugin:recallTest` fails when any mode has an escaped or flaky mutant, a harness fault or a partial run, or when a mode killed no mutant. The self-test replays the real narrowed run of the first mutant as a stale selection: it must run without harness faults and be caught with escapes that name the missed classes, otherwise the incremental measurement would prove nothing.

The `result-cache` mode measures `resultCache` on. Its builds run as first runs (no run history, no build cache), the one way the cache applies to a whole suite. Before the first mutant three green builds of the tree prime the cache, so every class has the three distinct passing builds the cache asks for; each mutant build then reuses the classes whose closure key did not move and has to run every class the oracle failed. A mode in which no sampled mutant had a reused class is a fault, so a cache that never reuses cannot pass as safe. A reused class that fails in the full run is an escape, and its note names the run that recorded it.

The mode also measures three key-input mutants. Before priming the harness adds one property to each of three production classes, which changes what the cache sees of the class but not what it does:

- the class that holds the last `const val` of the corpus's constants file reads the clock (`recallClock`). Its users reach it only by constant, so the cache must keep them reusable, and the mutants that change a constant's value must then move their keys. The line goes in after the last constant.
- the first other production Kotlin class with planned mutants reads `System.nanoTime` (`recallNanos`). A duration outside the test roots does not refuse a class, so its tests stay reusable, and its mutants must move their keys.
- the next such class reads the clock (`recallTrusted`), and every build of the mode passes it as `-PtestImpact.resultCacheTrust=<package>.<Class>`. The trust lifts the refusal, so its tests stay reusable, and its mutants must move their keys although the class is vouched for.

A class qualifies for the last two when it is the only top-level declaration of its file, a plain class or object with a body, and reads no clock, random, resource or reflection of its own. It must also be no service provider of its module and not be spelled as a string literal in any Kotlin or Java source of the corpus (`Class.forName("named.Target")`): a test reaches such a class only through the service loader or reflection by name, which the cache refuses and no trust lifts, so none of its tests could ever be reused. The line goes in before the brace that closes it. No mutant line moves, and the mutants of an edited file behind the inserted line are left out of the sample. The sample is the first 8 planned mutants, up to 4 more constant changes of the constants file and up to 2 more mutants of each of the two classes.

After the three priming builds one more build of the edited, unmutated tree records which classes the cache reuses. A mutant of an edited file proves something only when a class it broke was reused there: otherwise that class ran anyway and its key was never put to the test. So each such mutant whose broken classes were all run on the primed tree is a harness fault, and so is an edited file none of whose measured mutants broke a class. A user of a constant that kept its key would be reused although its test fails, an escape. The corpus itself stays as it is, so its figures above hold.

Not in the harness yet: key-input mutants for a JVM argument, a library version, a test filter and a clock-reading test class; the plugin's functional tests cover those.

The report has a `modes` section (text and JSON) with planned and measured mutants, counts and recall for each mode; the full form adds the faults and escapes of each mode, the aggregate form only the counts.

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

## A large Kotlin project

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

The harness also reports the share of killed mutants whose task ran in full per rule and, for `wide-change`, a counterfactual: the share of test classes the selection held and whether the failing classes lay inside it. With the threshold at 100 % the counterfactual recall is already 100 % on the large project, so `wideChangePercent` stays at 60 (a documented decision, not a gap in recall). The reading of changed resources and the other closed gaps have changed the selection since the run above. The table compares two fresh measurements of the same project (seed 1, 18 mutants): "before" is a re-measurement with the plugin as it was before this work, so its figures differ from the run above; "after" is the plugin with it.

| | before | after |
| --- | --- | --- |
| Mutants planned / measured | 18 / 18 | 18 / 18 |
| Stillborn / survived | 2 / 5 | 1 / 4 |
| Killed | 11 | 13 |
| Escaped | 0 | 0 |
| Recall | 100 % | 100 % |
| Share of killed mutants that ran the whole task | 90.9 % (10 of 11) | 100 % (13 of 13) |
| of which `wide-change` | 81.8 % | 84.6 % |
| of which `resource-change` | 9.1 % | 15.4 % |
| `wide-change` counterfactual (selected share, recall) | 100 %, 100 % | 100 %, 100 % |
| Precision | 0.6 % | 0.5 % |
| Saving | 69.6 % | 68.3 % |

The share of whole-task runs did not fall on this project: it is 100 % after against 91 % before, and precision and saving are a little lower (0.5 % against 0.6 %, 68.3 % against 69.6 %). Recall stayed 100 % with no escaped mutant. The two runs measured different trees of the project, so the killed and surviving mutants are not the same ones and the figures are aggregates, not a paired comparison. The reason was the project, not the new rules: all 13 killed mutants of the large Kotlin project fell to `wide-change` (the change reaches most test classes through shared code, 11) or `resource-change` (2), both still full runs at the time of that measurement. Since then `wide-change` fires only for a change in at least two modules, and a one-module change is selected (see [Full-run rules](Full-run-rules.md#wide-change)); `resource-change` stays a full run for a resource no class names. In the `git-diff` mode each mutant changes one file, so no mutant there falls to `wide-change` any more.

Full runs per rule on the bundled corpus, measured at the tip of this change (66 mutants): `build-logic` 3, `unknown-file-type` 1, `resource-change` 1 and `wide-change` 0, five of 66 (7.6 %). Counted in tasks, the full runs are `build-logic` 13, `resource-change` 12 and `unknown-file-type` 6. With `broadRules = ["build-logic"]` on the same seed and mutants (a paired run) the `build-logic` full tasks are 18 instead of 13, precision 17.2 % instead of 18.6 %, saving 80.6 % instead of 82.0 %, recall 100.0 % in both. The one `unknown-file-type` run is `core/src/test/data/expected.json`, a data file a test reads; the unread `api/src/main/docs/notes.md` and the one-module `CHANGE_CONSTANT` in `wide` are narrowed (the unread file survives by design, the constant mutant is killed and caught). Before the narrowed rules the same two mutants were full runs by the rule's definition (`unknown-file-type` for any unclassified file, `wide-change` for the whole change). That is not a measured pair: the corpus run on origin/master (60 mutants) has neither mutant, and it had one full run (`resource-change`, 1.7 %).
