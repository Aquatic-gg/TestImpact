plugins {
    `java-library`
    `java-test-fixtures`
    id("gg.aquatic.testimpact")
}

testing { suites { named<JvmTestSuite>("test") { useJUnitJupiter("@JUNIT_VERSION@") } } }
