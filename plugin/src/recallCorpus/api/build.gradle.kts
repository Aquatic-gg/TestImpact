plugins {
    `java-library`
    `java-test-fixtures`
    id("gg.aquatic.testimpact")
}

dependencies {
    testFixturesApi("org.junit.jupiter:junit-jupiter-api:@JUNIT_VERSION@")
}

tasks.processResources { from("config") }

testing { suites { named<JvmTestSuite>("test") { useJUnitJupiter("@JUNIT_VERSION@") } } }

// The folder of the tables arrives as a property, so no string of the build script or of the tests names a table file.
// The relative value keeps an absolute path out of the task fingerprint.
val tablesFolder = providers.gradleProperty("corpus.tables")
tasks.test {
    inputs.dir(tablesFolder.map { file(it) }).withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("tables")
    jvmArgumentProviders.add(CommandLineArgumentProvider { listOf("-Dcorpus.tables=${tablesFolder.get()}") })
}
