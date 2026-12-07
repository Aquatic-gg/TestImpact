# Smoke reach

A smoke run starts a server with the built plugin jars and checks that they load. It is slow, and most changes (a test, a document, a class no plugin loads) cannot matter to it. The task `testImpactSmokeReach` answers one question for the whole smoke run: can the changes since the base reach a class the smoke server loads? The answer is `skip` or `run`. Any doubt answers `run`.

The feature is opt-in. Without a `smoke` classpath the task writes `run` with the reason `not-configured`, reads no git state, and the selection of the `Test` tasks is unchanged.

## Configuration

```kotlin
val smokeProjectOutputs = configurations["smokeTestRuntimeClasspath"].incoming.artifactView {
    componentFilter { it is ProjectComponentIdentifier }
}.files

testImpact {
    smoke {
        classpath.from(smokeServerPlugins, sourceSets["smokeTest"].output, smokeProjectOutputs)
        roots.add("com.example.plugin.hooks.*")
    }
}
```

- `classpath`: the server plugin jars and every project output the smoke JVM loads, as class directories or jars: the source sets of the harness and the outputs of the projects it depends on, their test fixtures included. Jars of external dependencies are best left out (see Known gaps); the artifact view above keeps the project outputs only. Build dependencies of the files are built before the task runs. Empty means not configured.
- `roots`: dotted class names with `*` wildcards (the syntax of `alwaysRun`), added to the roots below. At most 1000 entries of at most 512 characters. A pattern that matches no class answers `run` (`root-missing`).

`./gradlew testImpactSmokeReach` writes `build/reports/testimpact/smoke-reach.json` and logs `TestImpact smoke: skip (unreached)` or `TestImpact smoke: run (<reason>)`. `--base <ref>` and `-PtestImpact.baseRef` pick the base as for the selection. The task is never up to date and never comes from the build cache.

## Roots

A root is a class the smoke run loads first. An element of the classpath is a plugin when it is a jar and a `plugin.yml`, `paper-plugin.yml` or `bungee.yml` at its root names a `main`, `bootstrapper` or `loader`: a server starts a plugin from a jar, at those classes. Every other element is harness code: a class directory, whatever descriptor it holds, and a jar without such an entry (the harness itself, a library it calls). The test framework or the harness loads it through the class path, at any class. The roots are the union of:

- the `main`, `bootstrapper` and `loader` entries of every descriptor;
- the classes a descriptor-like resource of the classpath names;
- the classes the `roots` patterns match;
- every class of an element that is no plugin jar.

A plugin jar that holds the Waves implementation jar (`META-INF/waves/implementation.jar`) is read together with it. The seed scan treats that one entry as a path only, never as a descriptor, and the task copies it, once and bounded, to a content-keyed file under its temporary directory and adds it to the classpath as a nested element. The nested jar follows its outer jar: it belongs to the plugin, so it is no harness code and its classes are no roots by themselves. Its descriptor-like resources count, so the entrypoint class that a resource of it names is a root. Only that one level and that one entry name are followed: a jar nested in the nested jar, or under another name, is not read. A nested jar that cannot be read, or is over 256 MiB, is a `graph-unknown`, and a broken outer jar leaves its nested jar out.

With no descriptor entry on the classpath nothing tells a plugin from the harness: every class of the classpath is a root, and the patterns narrow nothing. A change reaches a root when the root depends on a changed class through the same graph the test selection uses (inheritance, inlined constants, lambdas, nested classes, file facades, annotations, resources and the other links of [How tests are selected](How-tests-are-selected.md)).

## Decision ladder

The first rung that applies wins. Every rung but the last answers `run`.

| Reason | Meaning |
| --- | --- |
| `not-configured` | the smoke classpath is empty |
| `no-base` | the base cannot be resolved, or there is no git repository |
| `analysis-error` | the changes or the analysis failed |
| `red-memory` | a test task of the project is red, or a green run of every class is owed |
| `build-input` | a dependency, toolchain or build script changed |
| `resource` | a resource file changed, in any source set |
| `unknown-file` | a changed file of a kind the analysis does not know (documents such as `*.md`, `docs/**` and `.github/**` are not) |
| `graph-unknown` | the graph is incomplete: an archive or a root of the classpath cannot be read, a nested implementation jar included (unreadable, over 256 MiB, or not a regular entry) (a single class file that cannot be read does not cause it, see `dynamic-loading`) |
| `change-not-mapped` | a changed source cannot be mapped to classes |
| `resource-not-mapped` | a changed resource cannot be mapped to classes |
| `outside-graph` | the classpath does not show what a changed source feeds: a main-like source (see below) declares no class of the classpath, or declares one class of it and another that it does not hold; a changed source declares a class the classpath does not hold (or a class nested in one it holds) while a class of the classpath uses it, or a literal or a resource (a service file) holds its name; a source no longer declares a class it declared at the base (deleted, renamed or moved to another package), in any source set, since the classpath is built from the changed tree and cannot show what used that class; or the class file of a changed class cannot be read |
| `harness-changed` | a changed source of a test-like set (`test`, `jmh`, `*Test`, `*Tests`) declares a class of the classpath, a changed source sits in a source set of any kind whose name contains `smoke` (`smokeTest`, `smokeHarness`), even when no class of it is on the classpath, or a changed source of any set declares a class of an element of the classpath that is no plugin jar, a class directory or a jar without a descriptor entry (a harness in `src/main`, a helper library): the smoke run is the only check of that code |
| `root-missing` | a descriptor entry or a pattern names no class of the classpath, or a descriptor cannot be read |
| `dynamic-loading` | a class a root reaches loads classes by name (see Known gaps), or is a class file that cannot be read, which may load anything. Every reached class that does it has a scope. A class that only reflects on members or loads classes by names proven constant acts on its own package, the packages below it and the packages its literals name: only a change of a class in that scope answers `run`, a change elsewhere is judged by the graph as usual. A name is proven constant when a string constant reaches the call as is; for `Class.forName(name, initialize, loader)` the flag may be a constant or a local and the class loader may be built from locals, fields, parameters and calls with no branch (a loader chosen by a branch such as a Kotlin elvis or a ternary, an array element and `invokedynamic` keep the name computed, scope all), since the loader only picks where the named class comes from. The detail names the class, why it counts, its scope (`scope all`, or `scope packages` and the package names, at most 5) and the chain from a root, for example `p.Driver (reflects or loads by constant name, scope packages p, q) via p.Main -> p.Driver, which acts on the package p`. A class that loads by a name it computes, uses `ServiceLoader`, `defineClass`, `Class.getPermittedSubclasses`, `MethodType.fromMethodDescriptorString`, `ObjectInput`, `ObjectInputStream` or a class whose simple name ends in `ObjectInputStream` (`BukkitObjectInputStream`), `XMLDecoder`, bean introspection (`Introspector.getBeanInfo`, `BeanInfo.getMethodDescriptors`, `MethodDescriptor.getMethod`), `Beans.instantiate`, `Statement`, `Expression` or `EventHandler`, `ResourceBundle.getBundle` (a bundle may be a class), `ClassDesc` or `MethodTypeDesc.resolveConstantDesc`, a `javax.xml` factory made from a class name and a class loader (`TransformerFactory.newInstance(name, loader)`), `MBeanServer.instantiate` or `createMBean`, `ScriptEngine.eval`, `System` or `Runtime` `load` and `loadLibrary`, or `Instrumentation` `redefineClasses`, `retransformClasses` and `appendTo*ClassLoaderSearch`, looks a member up (`getMethod`, `getField`, `Lookup.find*`) by a name that is not a string constant passed as is (a name computed from constants, by concatenation, a format or a reversal, counts as computed), lists the methods of a class (`getMethods`, `getDeclaredMethods`, Kotlin `functions`, `memberFunctions`, `declaredFunctions`, `staticFunctions`, `members` and the like) that is not a class constant of the code or is a class whose methods load classes (`Class`, a class loader, `MethodHandles`, `Lookup`, `MethodType`, `ServiceLoader`, `ModuleLayer`, a deserializer, `XMLDecoder`, a `javax.xml` factory, the bean, bundle, constant descriptor, management, script, `System`, `Runtime` and `Instrumentation` types above, Kotlin `KClass` and `KClasses`), holds a string constant that names a class loading method (`forName`, `loadClass`, `findClass`, `findSystemClass`, `defineClass`, `defineHiddenClass`, `defineHiddenClassWithClassData`, `bind`, `load`, `loadLibrary`, `loadInstalled`, `fromMethodDescriptorString`, `getPermittedSubclasses`, `readObject`, `readUnshared`, `getBeanInfo`, `getMethodDescriptors`, `instantiate`, `execute`, `getValue`, `create`, `getBundle`, `resolveConstantDesc`, `newInstance`, `newFactory`, `createMBean`, `eval`, `redefineClasses`, `retransformClasses`, `appendToBootstrapClassLoaderSearch`, `appendToSystemClassLoaderSearch`) or a method that looks methods up or lists them (`getMethod`, `getDeclaredMethod`, `getMethods`, `getDeclaredMethods`, `findStatic`, `findVirtual`, `findSpecial`, `getMembers`, `getFunctions` and the other Kotlin member lists) while it reflects, is a class loader, sits in a `dynamicPackages` package or cannot be read has no bound: any change of the graph answers `run`. The loader of a plugin jar that holds an expanded nested implementation jar does not count when its `META-INF/waves/loader-manifest.txt` is valid and its `entrypoint` names a class of the nested jar that is a root (see Known gaps). A loader whose manifest is missing, has no valid header, names no entry point or one outside the nested jar still answers `run`, and so does any plugin jar with a nested jar whose manifest entry point is not such a root, a plugin that depends on the loader included |
| `reached` | a changed class reaches a root; the report holds the paths |
| `unreached` | no changed class reaches a root: the only `skip` |

## JSON schema 1

`smoke-reach.json` holds these keys. A reader needs `configured` and `decision`; the rest is for people.

| Key | Value |
| --- | --- |
| `schemaVersion` | `1` |
| `project` | the project path |
| `configured` | `false` when the classpath is empty |
| `decision` | `run` or `skip` |
| `reason` | one of the ids above |
| `detail` | the free text of the reason, cleaned of machine specific paths |
| `changes` | `null`, or `{ state: known or unknown, baseRef, files }` |
| `reached` | the paths for `reached`: `{ origin, start, path: [{ from, to }] }`, at most 20 |

An unconfigured project still writes the file, with `decision` `run`.

## What forces `run`

A source set is test-like when it is named `test` or `jmh`, or its name ends in `Test` or `Tests`; every other set (`main`, `testFixtures`, `bootstrap`, any custom set) is main-like. Unless a rule below forces `run` (a set named for smoke, a class that a class, literal or resource of the classpath names, a deleted class), a change under a test-like set that the classpath does not hold answers `unreached` (the smoke run is skipped): a test or a benchmark (`src/jmh`) never loads in the smoke JVM, so only a main-like source forces `outside-graph` there.

- no smoke classpath, no base, an analysis problem, a red or owed run;
- any build script, dependency or toolchain change, and any changed resource;
- a changed file of an unknown kind (other than documents);
- a changed source that cannot be mapped, or an archive of the classpath that cannot be read;
- a class file that cannot be read, when a root reaches it (`dynamic-loading`);
- a changed main-like source that declares no class of the classpath, or a class that the classpath does not hold beside one it holds (an output split over two jars);
- a changed class that the classpath does not hold while a class, a literal or a resource of it names that class: the output of another project that the classpath leaves out, or a class deleted while a service file still lists it;
- a class that a changed source no longer declares: a deleted or renamed class, also of a test;
- a changed class whose class file cannot be read;
- a changed source of the smoke harness: a test-like source that declares a class of the classpath, any source of a set named for smoke, or a source of any set whose classes sit in an element of the classpath that is no plugin jar;
- a root that does not exist;
- a class reachable from the roots that reflects, loads services, looks classes up by name or is a class loader. This check is skipped when every class is a root, because then no class is unreachable anyway;
- a changed class that reaches a root.

## Known gaps

- Reflection by a computed name that loads a class from an external jar that did not change is not seen, because the jar did not change and nothing names it. A change in such a jar is seen as a changed class entry of the classpath.
- Inside a plugin jar the roots must cover what the server loads. A class of a plugin jar that the server, or a library outside the classpath, loads by a name it computes or reads from data, while no descriptor, resource, pattern or reached class names it, is not a root, and a change that reaches only it answers `unreached`. Add a pattern for it. A changed class that the classpath holds answers `skip` in this case only: it sits in a plugin jar and no root reaches it.
- The classpath must hold every project output the smoke JVM loads. A changed class of an output that is left out is seen when it is main-like code (`outside-graph`), or when a class, a literal or a resource of the classpath names it. A test class of another project that the harness reaches only through a second class that is left out as well answers `unreached`.
- Every class of an element that is no plugin jar is a root, and the dynamic-loading veto looks at every class the roots reach. A harness that loads classes by a computed name, or a test framework jar on the classpath (class loaders, service contributors), puts such a class below the roots, and then every change of a class of the classpath answers `run`. Keep jars of external dependencies off the classpath: none of them holds a changed class, so nothing is lost. A plugin's class directory on the classpath counts as harness, which only costs runs; put the plugin jar on it instead.
- Only the Waves nested jar is followed: the entry `META-INF/waves/implementation.jar` of a plugin jar, one level deep, by that exact name, at most 256 MiB. Any other nested archive, or one inside the nested jar, is not scanned. The loader class of the plugin jar is exempt from the dynamic-loading veto only while the manifest `META-INF/waves/loader-manifest.txt` of the plugin jar (at most 1 MiB, UTF-8) starts with the header `waves-loader-manifest <1..3>`, holds only known directives with the right number of values (`export` from version 2, `isolated` from version 3) and one `entrypoint` that names a class of the nested jar that is a root; with any doubt the answer stays `run`. The Waves loader loads the entry point of every plugin jar by name, its own and that of each plugin that depends on it, from code of the Waves jar, so the entry point of every plugin jar with a nested jar must be a root, whether or not that jar holds the loader: a missing or unreadable manifest, an entry point outside the nested jar or one that is no root (a name without a package, which no resource makes a root, for one) answers `run` (`dynamic-loading`) for any change of the graph, before the veto looks at a class. This is a behavioural change: a manifest without a valid header used to exempt the loader whenever a token of the plugin jar named a nested class, and now answers `run`. The check is not the full parser of Waves: it reads the header, the known directives and the entry point only, and does not judge whether a repository, an artifact or a relocation is usable.
- A scope is as wide as the package of the class that reflects: a class of the nested jar that does member reflection in the package of the whole implementation makes every change of that package a `run`. A change outside every scope of the reached classes is judged by the graph alone. The scope assumes that such a class acts only on classes the graph reaches or on its own package (Kotlin sealed subclasses, for example); a class that loads a class from another package by a name it computes counts as unbounded. Test selection is unchanged by this: the nested jar feeds the smoke reach only.
- Precision is not complete: a no-op edit (an added unused constant, for example) may still answer `run`, and a source of an included build or a `compileOnly` constant answers `run` as `build-input` or `outside-graph`.

## Measured on Waves

Replayed on the Waves history (December 2026, the build wiring laid over every commit so older ones have the task; plugin `0.1.0-TIA54-SNAPSHOT`, the nested implementation jar expanded and read, so the class graph is known):

- The last 20 merged pull requests: 1 answered `skip` (`unreached`), 19 `run`: 12 `build-input`, 4 `resource`, 2 `unknown-file`, 1 `dynamic-loading`; none `unavailable`, no escapes. Every `build-input` is a real change of a module `build.gradle.kts` (a dependency, plugin or wiring), and the detail line of the answer names the first path (`build-logic: plugin/build.gradle.kts and 2 more`). The 8 merges that changed no build input all reached the smoke decision; the two `unknown-file` answers are a `.api` file and a `src/jmh/budgets.json`, which the data-file rules do not narrow. Replaying with the earlier plugin version (TIA-49) gave 12 `build-input` answers and the later one 20: that was never the plugin. The replay tool cleaned the clone with `git clean -fdq -e .gradle -e build`, and the exclude `build` also spared the build-logic package directory `build-logic/src/main/kotlin/gg/aquatic/waves/build/`, so untracked files of the previous replay stayed in the tree and counted as changed build logic (the plugin counts untracked files as changes). With a plain `git clean -fdq` between replays the answers are the ones above.
- Every smoke run that failed in the recorded task history (58 commits): none answered `skip`, no escapes. 50 answered `run` (44 `build-input`, 3 `unknown-file`, 1 `dynamic-loading`, 1 `resource`, 1 `harness-changed`) and 8 were `unavailable`: 1 is a broken commit (the tree's own Gradle build fails as well, `WAVES-135` `dbd65b5be923`) and 7 are replay setup (`WAVES-27`, five of `WAVES-28`, `WAVES-351`): the tree's own build compiles, but its build scripts name symbols or types that today's overlaid build-logic does not have (`WavesVersions.KAML`, `WavesVersions.EXPOSED_SHIFT`, the loader manifest task), so no single overlay reaches them. They stay `unavailable`, which the decision treats as `run`. Earlier replays reported 26 of 57 as `unavailable (Gradle exit 1)`; 14 of the 58 here ended `unavailable` only because the overlaid build-logic brings a newer Kotlin compiler whose new warnings fail `-Werror` on old code (measured by replaying them again with the opt-out off: they fail, with it on they answer with the build input they changed). The replay (`run/smoke-replay.mjs` of the Aquatic workspace) sets the environment variable `ORG_GRADLE_PROJECT_waves.kotlin.allWarningsAsErrors=false` with `--overlay` (the opt-out of the Waves Kotlin convention, which only affects whether warnings fail the compile). For every `unavailable` row the tool names the cause: a failure that is network, memory or daemon trouble is `infra`; any other failure is built again as the tree's own wiring (`gradlew classes`, no overlay), and if that compiles the cause is `setup`, otherwise `commit`.
- The package-scoped veto on Waves master `1d2d1629` (plugin `0.1.0-TIA59-SNAPSHOT` from `publishToMavenLocal`), measured with a comment in the core `ConcurrentSnapshots.kt` on the tip of this change: `run` (`dynamic-loading`), detail `gg.aquatic.waves.storage.internal.pool.ExposedConnector (reflects or loads by name, scope all) via gg.aquatic.foreign.ForeignKotlinPlugin -> ExposedConnector`. Before this change the probe named `SqliteDriver`, which loads `org.sqlite.SQLiteDataSource` by a constant name with a class loader from a method call, a shape the proof did not follow; it is now bounded and no longer vetoes. The class that still vetoes is a real unbounded one: `ExposedConnector` takes a private field of Exposed's `TransactionManager` by a name it holds in a constructor property (`getDeclaredField(managersField)`), and a name read from a field is no constant, so its scope stays every class. A README-only and a test-only probe (`AllocationFreeTest.kt`) answer `skip` (`unreached`) on the same tree.
- Same-tree checks on Waves master `1d2d1629`: a line of the README and a comment in a test file each answer `skip` (`unreached`); a comment in the core `ConcurrentSnapshots.kt` answers `run` (`dynamic-loading`).

So the decision never skipped a run that failed. The one main-code probe measured (a comment in the core `ConcurrentSnapshots.kt`) answers `run` (`dynamic-loading`): the implementation jar of Waves uses dynamic loading, which vetoes. The nested jar is read and its graph is known; the remaining reasons seen are that veto, `build-input` (on Waves merges a real change of a module build script, 12 of 20), and the data-file answers `resource` (4) and `unknown-file` (2). The veto is scoped by package since TIA-59 (see the `dynamic-loading` row); the figures above were measured before that change, except the `ConcurrentSnapshots.kt` probe. The skip itself is proven by the recall corpus below.

## Recall

The recall harness (`:plugin:recallTest`, test `SmokeRecallTest`) mutates a corpus project and compares the answer with two independent oracles: whether any jar entry of the classpath changed, and whether the corpus fake server loaded or killed a class that the mutant touched. A mutant the oracle says matters must answer `run`; one that answers `skip` is an escape.

The corpus is `plugin/src/smokeCorpus`: a server plugin, a library, a plugin that loads a class by name, a constant library in an included build, a shared module, a harness with a fake server (code in its main set, on the classpath as a class directory as in Waves, and in its smoke test set), a helper library that only the harness calls and that reaches the classpath as a jar, a unit test class that no jar of the smoke run carries, and a docs file. The 52 mutants are 38 hand written swaps and 14 sampled mutants of every mutation kind of the source mutator, seed 20260101. One swap makes the helper library return null, which only the smoke run notices. They cover inheritance, constant inlining, lambda, inner and nested classes, file facade, default method, annotation, included build, multi-module, resource, build script, harness, test-only, dead class, documents, dynamic loading and the dynamic scope (a class inside and a class outside the scope of a member reflecting class of the nested jar, and a loader manifest whose header breaks).

There are four oracles, two root settings on two classpaths. The roots are every class a root (the default without descriptors) or the configured roots (descriptors and patterns); the classpath is the full one (plugins and harness runtime) or the plugin classpath (server plugin jars and the jar of the helper library the harness calls, which carries no descriptor). Every oracle also asserts that the unmutated tree answers `skip`.

52 mutants; with every class a root: 0 escapes, 1 unneeded runs, 2 correct skips; with the configured roots: 0 escapes, 7 unneeded runs, 2 correct skips; with every class a root on the plugin classpath: 0 escapes, 1 unneeded runs, 2 correct skips; with the configured roots on the plugin classpath: 0 escapes, 5 unneeded runs, 4 correct skips

Mutants per kind (a mutant can belong to several): inheritance 2, constant-inline 3, lambda 2, inner-nested 3, file-facade 1, default-method 1, annotation 2, included-build 3, multi-module 12, resource 8, build-script 5, harness 5, test-only 1, dead-class 2, docs 1, dynamic-loading 2, nested-jar 16, dynamic-scope 3.

An unneeded run is a mutant that could not matter (a no-op edit, a dead class, a change of the helper library that no smoke test notices) and still answered `run`; a correct skip is one that answered `skip` (the unit test class, the dead class of the plugin jar, the document). Only an escape is a defect. The test fails when this page does not quote the measured figures.
