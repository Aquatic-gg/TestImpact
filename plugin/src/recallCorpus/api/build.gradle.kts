plugins {
    `java-library`
    `java-test-fixtures`
    id("gg.aquatic.testimpact")
}

dependencies {
    testFixturesApi("org.junit.jupiter:junit-jupiter-api:@JUNIT_VERSION@")
}

testing { suites { named<JvmTestSuite>("test") { useJUnitJupiter("@JUNIT_VERSION@") } } }
