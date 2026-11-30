plugins {
    `java-library`
    id("org.jetbrains.kotlin.jvm")
    id("gg.aquatic.testimpact")
}

dependencies {
    api(project(":api"))
}

testing { suites { named<JvmTestSuite>("test") { useJUnitJupiter("@JUNIT_VERSION@") } } }
