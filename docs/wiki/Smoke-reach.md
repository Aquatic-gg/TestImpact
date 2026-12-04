# Smoke reach

A smoke run starts a server with the built plugin jars and checks that they load. It is slow, and most changes (a test, a document, a class no plugin loads) cannot matter to it. The task `testImpactSmokeReach` answers one question for the whole smoke run: can the changes since the base reach a class the smoke server loads? The answer is `skip` or `run`. Any doubt answers `run`.

The feature is opt-in. Without a `smoke` classpath the task writes `run` with the reason `not-configured`, reads no git state, and the selection of the `Test` tasks is unchanged.

## Configuration

```kotlin
testImpact {
    smoke {
        classpath.from(smokeServerPlugins, smokeHarness.runtimeClasspath)
        roots.add("com.example.smoke.*")
    }
}
```

- `classpath`: everything the smoke run loads, class directories and jars. Build dependencies of the files are built before the task runs. Empty means not configured.
- `roots`: dotted class names with `*` wildcards (the syntax of `alwaysRun`), added to the roots below. At most 1000 entries of at most 512 characters. A pattern that matches no class answers `run` (`root-missing`).

`./gradlew testImpactSmokeReach` writes `build/reports/testimpact/smoke-reach.json` and logs `TestImpact smoke: skip (unreached)` or `TestImpact smoke: run (<reason>)`. `--base <ref>` and `-PtestImpact.baseRef` pick the base as for the selection. The task is never up to date and never comes from the build cache.

## Roots

A root is a class the server loads first. The roots are the union of:

- the `main`, `bootstrapper` and `loader` entries of every `plugin.yml`, `paper-plugin.yml` and `bungee.yml` at the root of an element of the classpath;
- the classes a descriptor-like resource of the classpath names;
- the classes the `roots` patterns match.

With no descriptor entry and no pattern every class of the classpath is a root. A change reaches a root when the root depends on a changed class through the same graph the test selection uses (inheritance, inlined constants, lambdas, nested classes, file facades, annotations, resources and the other links of [How tests are selected](How-tests-are-selected.md)).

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
| `graph-unknown` | the graph is incomplete: an archive or a root of the classpath cannot be read (a single class file that cannot be read does not cause it, see `dynamic-loading`) |
| `change-not-mapped` | a changed source cannot be mapped to classes |
| `resource-not-mapped` | a changed resource cannot be mapped to classes |
| `outside-graph` | a changed main source declares no class of the classpath, so the classpath does not show what it feeds |
| `harness-changed` | a changed source of a test-like set (`test`, `*Test`) declares a class of the classpath, a changed source sits in a source set whose name contains `smoke` (`smokeTest`), or a changed source declares a class of a class directory of the classpath that carries no plugin descriptor while another element does (a harness in `src/main` or `src/smoke`): the test framework loads the harness, not the server, so no root reaches it and the smoke run is the only check of it |
| `root-missing` | a descriptor entry or a pattern names no class of the classpath, or a descriptor cannot be read |
| `dynamic-loading` | a class a root reaches loads classes by name (see Known gaps), or is a class file that cannot be read, which may load anything |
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

- no smoke classpath, no base, an analysis problem, a red or owed run;
- any build script, dependency or toolchain change, and any changed resource;
- a changed file of an unknown kind (other than documents);
- a changed source that cannot be mapped, or an archive of the classpath that cannot be read;
- a class file that cannot be read, when a root reaches it (`dynamic-loading`);
- a changed main source that declares no class of the classpath;
- a changed source of the smoke harness: a test-like source that declares a class of the classpath, any source of a set named for smoke, or a source of any set whose classes sit in a class directory of the classpath without a plugin descriptor (when some element of the classpath has one);
- a root that does not exist;
- a class reachable from the roots that reflects, loads services, looks classes up by name or is a class loader. This check is skipped when every class is a root, because then no class is unreachable anyway;
- a changed class that reaches a root.

## Known gaps

- Reflection by a computed name that loads a class from an external jar that did not change is not seen, because the jar did not change and nothing names it. A change in such a jar is seen as a changed class entry of the classpath.
- The roots must cover what the servers load. A class the server loads that no descriptor, resource or pattern names is not a root, and a change that reaches only it answers `unreached`. Add a pattern for it.
- Harness code is told apart by where its classes sit: a class directory without a plugin descriptor, next to an element that has one. A jar without a descriptor counts as a library, so a project library that only the harness calls and that reaches the classpath as a jar (a project dependency of the harness) answers `unreached` when it changes; put its classes on the classpath as class directories or add a pattern for them. A plugin's own class directory on the classpath (its descriptor sits in the resource directory) counts as harness, which only costs runs. With no descriptor on the classpath the harness is a root only through the `roots` patterns or when every class is a root.
- The dynamic-loading veto looks at every class the roots reach, so classes such as class loaders and service contributors on the classpath make every class change answer `run`. Keep the classpath to the server plugin jars and the classes of the harness itself; a test framework on it brings such classes.
- Precision is not complete: a no-op edit (an added unused constant, for example) may still answer `run`, and a source of an included build or a `compileOnly` constant answers `run` as `build-input` or `outside-graph`.

## Recall

The recall harness (`:plugin:recallTest`, test `SmokeRecallTest`) mutates a corpus project and compares the answer with two independent oracles: whether any jar entry of the classpath changed, and whether the corpus fake server loaded or killed a class that the mutant touched. A mutant the oracle says matters must answer `run`; one that answers `skip` is an escape.

The corpus is `plugin/src/smokeCorpus`: a server plugin, a library, a plugin that loads a class by name, a constant library in an included build, a shared module, a harness with a fake server (code in its main set, on the classpath as a class directory as in Waves, and in its smoke test set) and a docs file. The 37 mutants are 26 hand written swaps and 2 sampled mutants of every mutation kind of the source mutator, seed 20260101. They cover inheritance, constant inlining, lambda, inner and nested classes, file facade, default method, annotation, included build, multi-module, resource, build script, harness, test-only, dead class, documents and dynamic loading.

There are four oracles, two root settings on two classpaths. The roots are every class a root (the default without descriptors) or the configured roots (descriptors and patterns); the classpath is the full one (plugins and harness runtime) or the plugin classpath (server plugin jars and the test-only jar). Every oracle also asserts that the unmutated tree answers `skip`.

37 mutants; with every class a root: 0 escapes, 1 unneeded runs, 1 correct skips; with the configured roots: 0 escapes, 4 unneeded runs, 1 correct skips; with every class a root on the plugin classpath: 0 escapes, 1 unneeded runs, 1 correct skips; with the configured roots on the plugin classpath: 0 escapes, 1 unneeded runs, 4 correct skips

Mutants per kind (a mutant can belong to several): inheritance 2, constant-inline 3, lambda 1, inner-nested 3, file-facade 1, default-method 1, annotation 2, included-build 4, multi-module 13, resource 5, build-script 5, harness 2, test-only 2, dead-class 1, docs 1, dynamic-loading 2.

An unneeded run is a mutant that could not matter (a no-op edit, a dead class, a test-only helper, a document) and still answered `run`; a correct skip is one that answered `skip`. Only an escape is a defect. The test fails when this page does not quote the measured figures.
