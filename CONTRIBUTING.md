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

The README is the product page; the reference documentation is the wiki, whose source is `docs/wiki/` (reviewed in the pull request like code). Some of it is checked by tests: the full-run rule table against the rule ids, the JSON schema against the report writer, the Getting started and Configuration snippets against a real build (`ReadmeUsageFunctionalTest` and `InstallationFunctionalTest`), the recall figures against the corpus recall run (`:plugin:recallTest`) and the relative links and anchors of the README, `CHANGELOG.md`, this file and `docs/wiki/` (`DocsLinksTest`). Change the code and the documentation in the same commit.

Write links between wiki pages as `Page-name.md#anchor`, so they resolve in the repository and in the checks. Links from the README and the changelog to the wiki are absolute (`https://github.com/Aquatic-gg/TestImpact/wiki/Page-name#anchor`); the check maps each of them to a file of `docs/wiki/`.

`scripts/mirror-wiki.sh` copies `docs/wiki/` into a clone of the wiki repository (`Aquatic-gg/TestImpact.wiki.git`), rewrites the `.md` links to the form the wiki serves and commits there. It never pushes and no Gradle task runs it; the maintainer reads the printed diff and pushes the clone by hand. GitHub creates the wiki repository only after a first page has been saved in the web interface.

## Releases

A release is one pushed tag; a pull request never publishes. The maintainer moves the finished entries of `## [Unreleased]` in [CHANGELOG.md](CHANGELOG.md) under a new `## [X.Y.Z]` heading, merges that, then tags the merge commit with `vX.Y.Z` and pushes the tag.

The `release` workflow (`.github/workflows/release.yml`) refuses a tag that is not on `master`, has no filled `## [X.Y.Z]` section (`scripts/release-notes.sh X.Y.Z` prints it) or is a `-SNAPSHOT`. It then builds and tests the tagged commit at the version in `gradle.properties` (the tests check the documented version), publishes with `publishPlugins -Pversion=X.Y.Z` (the Portal refuses a `-SNAPSHOT` version) and creates the GitHub release from the changelog section; a version with a `-` suffix becomes a pre-release. If a job fails after the publish step, use "Re-run failed jobs" for the GitHub release only; never push the tag again, because the Portal refuses an existing version. If the run failed before the publish step, nothing was published: fix it on `master`, delete the tag (`git push origin :refs/tags/vX.Y.Z`) and tag the fixed commit again.

Credentials never enter the repository:

- Portal key and secret: the repository secrets `GRADLE_PUBLISH_KEY` and `GRADLE_PUBLISH_SECRET` in CI; locally the Gradle properties `gradle.publish.key` and `gradle.publish.secret`, or the same environment variables.
- Signing is optional, because the Portal does not require it: set the Gradle properties `signingKey` and `signingPassword` (environment variables `ORG_GRADLE_PROJECT_signingKey` and `ORG_GRADLE_PROJECT_signingPassword`) and the artifacts are signed.

The first version of a plugin id goes through a manual review by Gradle, which writes to the email of the Portal account; a change of group or plugin id starts that review again. The Portal may ask for proof of the domain behind the id (`gg.aquatic`, a DNS TXT record).

Add every user-visible change to `## [Unreleased]` in [CHANGELOG.md](CHANGELOG.md).
