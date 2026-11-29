plugins {
    `java-library`
    id("gg.aquatic.testimpact")
}

dependencies {
    implementation(project(":api"))
    implementation(project(":core"))
    testImplementation(testFixtures(project(":api")))
}

testing { suites { named<JvmTestSuite>("test") { useJUnitJupiter("@JUNIT_VERSION@") } } }
