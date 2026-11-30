plugins {
    id("org.jetbrains.kotlin.jvm")
    id("gg.aquatic.testimpact")
}

dependencies {
    implementation(project(":api"))
    implementation(project(":core"))
    compileOnly(project(":constlib"))
}

testing { suites { named<JvmTestSuite>("test") { useJUnitJupiter("@JUNIT_VERSION@") } } }
