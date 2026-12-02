# Troubleshooting

## A flaky test failed, what now?

A failing test run records its failed classes and owes a full run. With mode `auto`, the next `test` first runs the red classes and the selected ones in the quick phase, then the full run; only a green full run clears the memory (see [Red runs](Modes-and-red-runs.md#red-runs)). The plugin has no retry feature. To skip the quick phase for one run, pass `-x testImpactQuick<Name>`, for example `-x testImpactQuickTest`.

## Why does CI run everything?

- A shallow clone has no merge base, so the task runs in full with `no-base`: fetch the full history, or set `baseRef` to a ref that exists.
- A detached HEAD, which is what a pull-request checkout usually is, selects only when `baseRef` is set and resolves.
- Without `build/testimpact/history` restored from the CI cache, every build starts with `first-run` (see [History marker](Full-run-rules.md#history-marker)).
- Run the full suite on your main branch and before a release; `TEST_IMPACT=full` runs every test and `TEST_IMPACT=off` switches the plugin off (see [Mode](Modes-and-red-runs.md#mode)).

## Why did it run everything?

The console line says `full: <id>`; the ids are listed under [Full-run rules](Full-run-rules.md). `./gradlew testImpactReport` shows the same decision with the reason, and `--explain <class>` shows why one class was or was not selected (see [Report](Report-and-JSON-schema.md#report)).

## Why did incremental ignore the last green run?

With `incremental` on, the console line and `testImpactReport` say `incremental: snapshot <id> not used (<reason>), measured from the git base`, or `no snapshot` when none could be read. The reasons are listed under [Incremental runs](Modes-and-red-runs.md#incremental-runs); the common ones are a changed base (`base`), a changed test filter or system property (`filter`), a build-logic or toolchain change (a [full-run rule](Full-run-rules.md) decides first and the run is full as without the setting, and then no `incremental:` line is printed), and a green run that is still owed after a red one (`red-memory`).

## Does it need network access or an AI service?

No. The selection is computed from the compiled bytecode and the changed files in your git repository, and the same inputs always give the same tests (see [Promise](https://github.com/Aquatic-gg/TestImpact#promise)).
