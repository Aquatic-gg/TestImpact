# Known gaps

## Not guaranteed

Some links between code and tests do not show up in bytecode, so selection can miss them:

- Tests that reach code only through reflection with computed names.
- Class names inside resources that are not scanned. Scanned are files under `META-INF/` (except `.kotlin_module` and signature files `.SF`, `.RSA`, `.DSA`, `.EC`) and files with the extension `yml`, `yaml`, `properties`, `json`, `xml`, `conf`, `toml`, `txt` or `mf`; other resources count by path only.
- Reflection on classes outside the package of the reflecting class that is not listed in `dynamicPackages`.
- External state such as databases, files outside the build, and the environment.
- Non-JVM tests.

Run the full suite on your main branch and before a release. Treat selection as a fast feedback loop, not a replacement for the full run.

## Known gaps in selection

- A non-JVM file outside every `src/<set>/` tree and outside the build logic, for example a data file in a non-conventional directory next to `src`, is not seen as a change that matters.
- With `ignoreFailures = true` on a test task, a failed full run still counts as a green one for the history marker and writes it. The red-run memory above still records the failure and keeps a full run owed. A cached result cannot tell a green run from such a red one, and the red memory is not restored with it, so a full run restored from the build cache writes no marker for a task with `ignoreFailures = true`.
- Constants and inline function bodies of a project that is only a `compileOnly` dependency are folded into the class using them, so a change to them can be missed.
- A resource folder another module adds outside the conventional layout (for example `srcDir("config")` in `:lib`) is not classified: a change there does not select the tests of `:app` that read the file from the `lib` jar, in the build and in the report alike.
- A constant folded into an unreadable class from a changed class and re-exported from there to a third class is not followed.
- Project outputs that a build step transforms into the Gradle user home are not scanned.
- Frameworks that find tests by scanning the classpath, such as Cucumber or custom runners, are not understood.
