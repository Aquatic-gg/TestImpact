plugins {
    id("org.jetbrains.kotlin.jvm")
    id("gg.aquatic.testimpact")
}

testing { suites { named<JvmTestSuite>("test") { useJUnitJupiter("@JUNIT_VERSION@") } } }
