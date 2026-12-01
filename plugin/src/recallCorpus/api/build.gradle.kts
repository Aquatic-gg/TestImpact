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
