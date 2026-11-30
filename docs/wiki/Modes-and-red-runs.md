# Modes and red runs

## Mode

`mode` is `auto` (default), `full` or `off`. The first of these that is set wins:

1. the Gradle property `-PtestImpact=<mode>`
2. the environment variable `TEST_IMPACT=<mode>`
3. `testImpact { mode = "<mode>" }`
4. `auto`

- `auto` selects.
- `full` runs every test and still prints the line, so builds can be compared.
- `off` adds no selection task, input or action to the `Test` tasks. Gradle behaves as without the plugin for them, including build cache hits. `testImpactReport` stays available and reports `MODE_OFF`.

The value is trimmed and not case-sensitive. A value that is none of these fails the build with a message naming where it came from.

## Red runs

A selected run that is green proves little when an earlier run was red. The plugin remembers the failures of every `Test` task and follows them up before it trusts a green result.

- **Memory.** When a run of a `Test` task fails, the failing classes are written to `build/testimpact/escalation/<task>.state`, and a full run is owed. A crashed test JVM counts the same, even when no class can be named, and so does a failure whose class name cannot be stored (see below; the state is then marked `unknown-failure=true`). Only a run that reaches its end updates the memory: a build that dies mid-run leaves `last-result=running` and keeps what was owed before.
- **Quick phase.** In mode `auto`, with a full run owed, `test` first runs its companion task `testImpactQuick<Name>` (`testImpactQuickTest` for `test`). It runs the red classes and the classes the selection picked, and nothing else.
- **Stop on red.** When the quick phase is still red, `test` fails before the full run, naming the classes, the report of the quick task and how to skip it. This holds under `--continue` and `--parallel`.
- **Full run.** When the quick phase is green, `test` runs every class. Only a green full run clears the memory. While a full run is owed, `test` is not up to date and is not taken from or stored in the build cache, and the quick task is never up to date or cached. The quick task runs with the fork settings, classpath, test framework options and filters of `test`; its JVM argument providers are not copied, so a provider the build adds to every `Test` task (a coverage agent, say) is added once, by that rule.
- **The quick task by name.** `gradle testImpactQuickTest` (or an abbreviation of it) without `test` fails on a red class; as the first phase of `test` it only reports, and `test` stops the build.
- **Launchers and `--tests`.** A run that names tests (`--tests`, an IDE or Tooling API launch of single tests) runs exactly those and skips the quick phase. A run that names no task skips it too, because a Tooling API test launch and a run of the build's `defaultTasks` look the same at configuration time; the full run still happens. A green run of that kind leaves the memory as it was; a red one adds its failed classes to it and keeps the full run owed. Such a run may be up to date or taken from the build cache like any other, and then it writes nothing.
- **`mode`.** `full` skips the quick phase and runs every test. `off` adds no quick task and no state file.

The state file is plain text, one `key=value` line each, UTF-8, with the header `testimpact-escalation 1`:

```
testimpact-escalation 1
full-run-required=true
unknown-failure=false
last-phase=quick
last-result=green
red=app.CalcTest
```

`last-phase` is `quick`, `partial` (a run narrowed by `--tests` or by the selection) or `full`; `last-result` is `running`, `green` or `red`. Only `full-run-required=false` with `last-phase=full` and `last-result=green` is a verdict, so a build stopped during a phase leaves `last-result=running`, which is no verdict. The file is written only when a `Test` task actually runs: a build in which the task is up to date, taken from the build cache or skipped leaves it as it was. Any JVM class name is stored, such as a Kotlin class named with backticks (spaces, parentheses); nested and generated classes are recorded under their outer class. Not stored are an empty name, one longer than 1,024 characters, one with a line break, control or format character, or an unpaired surrogate, one with `;`, `[`, `/` or `*`, more than 10,000 red classes, and anything past 1 MiB; the classes left out are recorded as `unknown-failure=true`. A file that is damaged, too large, of another version or holding such a name counts as a full run owed, with one warning. `clean` deletes the file and so the memory.

`testImpactQuick<Name>` is a `Test` task that copies the settings of the task it follows through public API: JVM arguments, system properties, environment, heap size, classpath and test classes, test framework and its options, includes, excludes, filters, forks and the Java launcher, and the task's `dependsOn`. It does not copy `doFirst` or `doLast` actions, listeners, services or properties set through build-specific code, so a test that needs one of those can fail in the quick phase only; the verdict always comes from the task itself, and `-x testImpactQuick<Name>` skips the quick phase. A `useJUnitPlatform()` that the build script applies to the task after the quick task was created is not seen by the quick task, which is created when the task graph is made.
