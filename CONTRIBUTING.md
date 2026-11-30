# Contributing

## Requirements

Gradle 9.0 or newer and JDK 17 or newer, as listed under [Requirements](README.md#requirements) in the README. Use the wrapper in the repository.

## Build and test

```
./gradlew build
./gradlew :plugin:test
./gradlew :plugin:recallTest
./gradlew publishDryRun
```

- `build` runs the unit tests, the functional tests (TestKit, against the Gradle versions in `gradle/libs.versions.toml`), the recall harness unit tests and the benchmark tests.
- `./gradlew build -Ptestimpact.testJava=21` runs the tests on another JDK (17 to 25).
- `:plugin:recallTest` measures recall on the bundled corpus. `:plugin:recall` runs the harness with a seed or on another project; see [Build](README.md#build).
- `publishDryRun` publishes to `plugin/build/staging-repo` and validates the plugin. It needs no credentials and never contacts the Plugin Portal.

CI runs `./gradlew build :build-logic:validatePlugins` and `:plugin:recallTest` on Ubuntu and Windows, `:plugin:test` on further JDKs, and `publishDryRun` on Ubuntu only, all with `--warning-mode=fail` (see `.github/workflows/build.yml`).

## Code

- Kotlin, with `explicitApi` on: every public declaration states its visibility and type.
- Warnings are errors (`allWarningsAsErrors`), and `validatePlugins` fails on warnings.
- The configuration cache stays on; new tasks and providers must work with it.
- Add a test with each behaviour change.

## Documentation

The README is the product page and is kept in step with the code. Some of it is checked by tests: the full-run rule table against the rule ids, the JSON schema against the report writer, the Installation, Usage and Configuration snippets against a real build (`ReadmeUsageFunctionalTest` and `InstallationFunctionalTest`) and the recall figures against the corpus recall run (`:plugin:recallTest`). Change the code and the README in the same commit.

## Releases

The maintainer publishes and tags releases; a pull request never does. A release goes to the Gradle Plugin Portal with the `publishPlugins` task and `-Pversion=<release version>`, because the Portal refuses a `-SNAPSHOT` version. Credentials come from the maintainer's environment and are never committed:

- Portal key and secret: Gradle properties `gradle.publish.key` and `gradle.publish.secret`, or the environment variables `GRADLE_PUBLISH_KEY` and `GRADLE_PUBLISH_SECRET`.
- Signing key and password: Gradle properties `signingKey` and `signingPassword`, or the environment variables `ORG_GRADLE_PROJECT_signingKey` and `ORG_GRADLE_PROJECT_signingPassword`. Signing is required only when `publishPlugins` runs.

Add every user-visible change to `## [Unreleased]` in [CHANGELOG.md](CHANGELOG.md).
