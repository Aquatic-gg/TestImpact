# Recall and validation

## Recall

A selection is only worth having if it never drops a test that would have failed. The recall harness measures that. It injects a small fault (a mutant) into a project, runs the whole test suite, and runs the selection for the same change. A mutant is caught when every test class that failed in the full run was also selected, and escaped when a failing class was left out.

Mutant kinds:

- `negate_condition`: flips a condition.
- `return_default`: replaces a returned value with a default.
- `remove_call`: deletes a call statement.
- `change_constant`: changes a constant.
- `change_inherited`: changes the body of an overriding member (a class that implements or extends a base), so tests of the base and of its other subclasses have to be selected.
- `delete_class`: comments out the marked (`recall-mutant-delete-class`) declaration of a class in a source file that stays. The class is gone while a test still loads it by its name, so the selection has to reach that test from the deleted name alone.
- `change_resource`: changes a resource file.
- `change_build_script`: changes a marked line (`recall-mutant`) of a module build script. It runs every task in full by `build-logic` and is measured by the git-diff mode only.
- `change_convention_plugin`: changes a marked line (`recall-mutant`) of a Groovy convention plugin under `build-logic/` (also of a nested logic project such as `build-logic/conventions`) or of a script applied by file under `gradle/`. A plugin that only one corpus project applies (through a second plugin that applies it) runs that project's test task in full by `build-logic` and every other task runs nothing; the applied script has no model and runs every task in full. The incremental modes skip this kind too.
- `change_build_dependency`: removes the marked line (`recall-mutant-dependency`) of a module build script (the corpus's `app` declares its service provider that way), so the code still compiles and a test fails at run time. The tasks the module does not reach are not run; it is measured by the git-diff mode only, like `change_build_script`.
- `change_data_file`: changes a documentation or data file (`md`, `adoc`, `rst`, `txt`, `json`, `csv`) in a source tree. A file no string names selects nothing, so the mutant of the corpus's `api/src/main/docs/notes.md`, which no test reads, survives by design and must run no test; so do the mutants of the ABI dump `api/api/api.api` and of `core/src/jmh/budgets.json`, which no script, class or test names. A file a build script names runs that task in full by `unknown-file-type`: the mutant of `core/src/test/data/expected.json`, which `ExpectedDataTest` reads and the core build script declares by its path as a test input, must be killed and caught that way. Without the input Gradle would reuse the test result from the build cache and the mutant would survive. A file only a test input and a system property hand to the test, `api/src/test/tables/quota.csv` (the folder arrives through the Gradle property `corpus.tables`, no string names it), runs that task in full by `unknown-file-type` too and must be caught. The script names the file, not its folder: the string `src/test/data` reads as a source layout root and names every data file of the repository, so the documentation file would run the core tests in full.

The kinds `change_resource`, `change_build_script`, `change_build_dependency`, `change_data_file` and `change_convention_plugin` are decided by a change rule or by the build model, not by the class graph, so a run in full by that rule counts as caught and the incremental modes skip the build-script, build-dependency and convention-plugin kinds.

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

The bundled corpus (`plugin/src/recallCorpus`, Java and Kotlin modules, a module `wide` whose one constant is read by 13 test classes, one of them in a directory that differs from its project path, with test fixtures, inheritance, constants, inline functions, a service provider, resources, class names in strings and resources, a class deleted from a file that stays while a test names it in a string, also in a module that no test classpath holds, `dynamicPackages` reflection, nested, inner and anonymous test classes, an abstract test base in test fixtures and a custom test suite) gives, with the fixed seed 20260101 of `:plugin:recallTest`, 75 mutants, recall 100.0 %, precision 14.4 % and saving 79.6 % (eight mutants run tasks in full: a changed build script, the removed dependency of `app` (only the task of `app` runs in full) and the three convention-plugin mutants by `build-logic`, the two changed data files a test reads or the build hands to it by `unknown-file-type`, and a changed resource that no class names by `resource-change`). The corpus test also asserts that a changed convention plugin, also the one of the nested logic project `build-logic/conventions`, runs in full only the one project that applies it (`modules/appk`, through a second plugin or directly) and nothing in the others, that a script applied by file runs every task in full, that an unread documentation file runs no test, that the data file a test reads, and the one handed through an input and a property, keep the full run by `unknown-file-type` and are caught, and that the constant of `wide` is selected with all its 13 classes and caught instead of falling to `wide-change`; the removed dependency of `app` (a line the test needs at run time) is killed and caught, and no test class of `api` or `wide` runs; the class removed from a file of `constlib` (a module on no test classpath, the file keeps another class) selects the test that names it without a full run; it accepts 35 to 80 mutants. The figures are reproducible: the same seed gives the same report. Before the first mutant the harness builds the unmutated project once in `auto` mode, so the run history a user has after one green build exists and no mutant is measured on the `first-run` fallback; a `first-run` in a mutant run is reported as a harness fault and fails the corpus test. The same run checks the harness itself: a deliberately blind selector must be caught with escapes, otherwise the measurement would prove nothing.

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

The incremental modes measure the first 8 planned mutants without the build-script, build-dependency and convention-plugin kinds (a build script runs in full by a change rule in every mode; the git-diff mode measures it) (the kinds take turns, so every other kind is in it) and up to 2 more in the file of the prior edit. The state a task reports on its console line has to be the one the mode promises; any other state, or no incremental line at all, is a harness fault. A task a change rule ran in full (build logic, resource, unknown file type) never reaches the snapshot and promises nothing, except `wide-change`. So that this exemption cannot hide a broken harness, a mode in which no sampled mutant had a task that promises a state is a fault too, and a mode cannot pass without having checked a state.

The `baseline` mode needs a Gradle user home of its own, so the baseline it publishes does not reach the other modes (where it would stand in for the snapshot they promise to be missing or refused). Its prime goes through the same runner as `testImpactBaseline` (`BaselineRunner`): a detached scratch worktree of the commit, one full incremental build there in a TestKit directory of its own, which publishes the baseline of the commit; the mutants are then applied to a second work tree of that commit (on a branch of its own), whose run history and snapshots are deleted before every build, so each selection goes through the baseline. That work tree never publishes: a mutant makes it dirty. The oracle still runs in the project. A prime that publishes no baseline is a harness fault.

The records of a task that ran no test class in the full run (the `test` task of a smoke module whose only class is tagged out of it) are left out of every state check: such a task has nothing to select and never records a run history or a snapshot, so its first-run record is no harness fault.

The rule is zero escapes: `:plugin:recallTest` fails when any mode has an escaped or flaky mutant, a harness fault or a partial run, or when a mode killed no mutant. The self-test replays the real narrowed run of the first mutant as a stale selection: it must run without harness faults and be caught with escapes that name the missed classes, otherwise the incremental measurement would prove nothing.

The `result-cache` mode measures `resultCache` on. Its builds run as first runs (no run history, no build cache), the one way the cache applies to a whole suite. Before the first mutant three green builds of the tree prime the cache, so every class has the three distinct passing builds the cache asks for; each mutant build then reuses the classes whose closure key did not move and has to run every class the oracle failed. A mode in which no sampled mutant had a reused class is a fault, so a cache that never reuses cannot pass as safe. A reused class that fails in the full run is an escape, and its note names the run that recorded it.

The mode also measures three key-input mutants. Before the mutants the harness adds one property to each of three production files, which changes what the cache sees of the class but not what it does:

- a class that holds a `const val` of a Kotlin file reads the clock (`recallClock`). Its users reach it only by constant, so the cache must keep them reusable, and the mutants that change a constant's value must then move their keys. The line goes in after the last constant.
- a production Kotlin class with planned mutants reads `System.nanoTime` (`recallNanos`). A duration outside the test roots does not refuse a class, so its tests stay reusable, and its mutants must move their keys.
- another such class reads the clock (`recallTrusted`), and every build of the mode passes it as `-PtestImpact.resultCacheTrust=<package>.<Class>`. The trust lifts the refusal, so its tests stay reusable, and its mutants must move their keys although the class is vouched for.

The files are not taken by their place in the plan, because a file whose tests the cache could never reuse would only make the check fail without saying anything about the plugin. The harness works in five steps:

1. Prime: three green builds and a fourth of the unedited tree leave the entries in the cache and record which classes the fourth one reuses.
2. Probe: each candidate, in plan order, is written alone with its edit and one git-diff selecting build records which test classes the plugin selects for it. At most 3 constant candidates and 6 class candidates are probed; the class candidates are shared by the duration and the trusted edit. The edit is put back after each probe, also when the build throws. Only the tasks that ran or reused a class in the fourth build are judged: a task that ran no test class (the `test` task of a smoke module whose only class is tagged out of it) has a first-run record that says nothing about the edit.
3. Pick: a candidate is picked when the selection is known and every class it selects is one the unedited tree reused. A selection that is not known (a full run, a problem or no record of a task that counts, a record that does not say what the change affects) never qualifies. The duration edit takes the first qualifying class, the trusted edit the next one.
4. Check: the picks are written together, primed with three more builds and a fourth that records what the edited tree reuses. A pick whose classes are no longer all reused is dropped and the start is recorded again for the remaining picks (one more build, at most once per pick).
5. Skip: an edit that finds no file, loses its candidates to the probe or is dropped by the check is not measured. The report lists it as `<mode> skipped: <edit> edit skipped: <reason>` (`skips` in the JSON, `skipped <n>` in the mode line, also in the aggregate form, which names no file). When every key-input edit is skipped and no sampled mutant reused a class, the mode adds one more skip line, `result-cache measured nothing: ...`, instead of the fault "the cache was never checked". The fault stays when the primed tree reused nothing at start, or when edits were placed and the sampled mutants still reused nothing. A skip is not a harness fault and does not fail the gate; the corpus test asserts that the corpus has none.

The mode costs 4 cached builds when nothing is picked and 8 when something is, one git-diff selecting build per probed candidate (0 to 9) and up to 2 more start builds before the first mutant. An edit that finds no class left after the earlier picks says so in its skip reason.

A class qualifies for the last two when it is the only top-level declaration of its file, a plain class or object with a body, and reads no clock, random, resource or reflection of its own. It must also be no service provider of its module and not be spelled as a string literal in any Kotlin or Java source of the corpus (`Class.forName("named.Target")`): a test reaches such a class only through the service loader or reflection by name, and the cache refuses a service loader and a lookup that does not prove its name constant, which no trust lifts, so none of its tests could be sure to be reused (the filter cannot tell a constant lookup from those). The line goes in before the brace that closes it. No mutant line moves, and the mutants of an edited file behind the inserted line are left out of the sample. The sample is the first 8 planned mutants, up to 4 more constant changes of the constants file and up to 2 more mutants of each of the two classes.

The last build of the edited, unmutated tree records which classes the cache reuses. A mutant of an edited file proves something only when a class it broke was reused there: otherwise that class ran anyway and its key was never put to the test. So each such mutant whose broken classes were all run on the primed tree is a harness fault, and so is an edited file none of whose measured mutants broke a class. A user of a constant that kept its key would be reused although its test fails, an escape. The corpus itself stays as it is, so its figures above hold.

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

Full runs per rule on the bundled corpus, taken from the corpus report at the tip of this change (75 mutants, 70 killed): `build-logic` 5, `unknown-file-type` 2, `resource-change` 1 and `wide-change` 0, eight of 70 (11.4 %). Counted in tasks, the full runs are `build-logic` 16, `resource-change` 14 and `unknown-file-type` 12. With `broadRules = ["build-logic"]` on the same seed and mutants (a paired run) the build-logic full tasks rise from 16 to 30, precision falls from 14.4 % to 12.1 % and saving from 79.6 % to 75.9 %, with recall 100.0 % in both, so the narrowing of the convention plugins and the module scripts is what the difference measures. The two `unknown-file-type` runs are `core/src/test/data/expected.json`, a data file a test reads, and `api/src/test/tables/quota.csv`, handed to the test through an input and a property; the unread `api/src/main/docs/notes.md` and the one-module `CHANGE_CONSTANT` in `wide` are narrowed (the unread file survives by design, the constant mutant is killed and caught). Before the narrowed rules the same two mutants were full runs by the rule's definition (`unknown-file-type` for any unclassified file, `wide-change` for the whole change). Before the module script narrowing the removed dependency of `app` ran every task of the corpus in full by `build-logic` (saving 0.0 % for that mutant); now only the task of `app` runs in full (saving 85.0 %). The other `build-logic` run of a module script is `core/build.gradle.kts`, which is no coordinate change and stays full. The three convention-plugin mutants (the nested `build-logic/conventions` one included) run in full the task of the one project that applies the plugin, or every task for the script applied by file. That is not a measured pair: the corpus run on master at `8cdcf04` (68 mutants, seven fewer than the 75 above, no convention-plugin and no `delete_class` mutant) has five full runs, against the eight of this change.
