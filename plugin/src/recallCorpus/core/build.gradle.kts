plugins {
    `java-library`
    id("org.jetbrains.kotlin.jvm")
    id("gg.aquatic.testimpact")
}

dependencies {
    api(project(":api"))
}

testing { suites { named<JvmTestSuite>("test") { useJUnitJupiter("@JUNIT_VERSION@") } } }

// A script the build applies by file: no model says which projects it reaches, so a change to it is a full run.
apply(from = rootProject.file("gradle/corpus-extra.gradle"))

tasks.test { systemProperty("corpus.greeting", "hello") } // recall-mutant: the greeting the tests read

// ExpectedDataTest reads this file; without the input Gradle would reuse the test result after a change to it. The file,
// not its folder: a string of the folder reads as a source layout root and would name every data file of the repository.
tasks.test { inputs.file("src/test/data/expected.json").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("expectedData") }
