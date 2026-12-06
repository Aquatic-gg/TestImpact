plugins {
    `java-library`
    id("gg.aquatic.testimpact")
}

dependencies {
    implementation(project(":api"))
    compileOnly(project(":core"))
    testRuntimeOnly(project(":core")) // recall-mutant-dependency: the service provider the lookup test needs at run time
    testImplementation(testFixtures(project(":api")))
}

testImpact {
    dynamicPackages.add("plug")
}

testing {
    suites {
        named<JvmTestSuite>("test") { useJUnitJupiter("@JUNIT_VERSION@") }
        register<JvmTestSuite>("integrationTest") {
            useJUnitJupiter("@JUNIT_VERSION@")
            dependencies { implementation(project()) }
        }
    }
}

tasks.named("test") { finalizedBy("integrationTest") }
