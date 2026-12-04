plugins {
    id("gg.aquatic.testimpact") apply false
    id("org.jetbrains.kotlin.jvm") version "@KOTLIN_VERSION@" apply false
}

// The harness keeps full-run rules broad for the paired before/after run (-Pcorpus.broadRules=build-logic).
providers.gradleProperty("corpus.broadRules").orNull?.let { ids ->
    subprojects {
        plugins.withId("gg.aquatic.testimpact") {
            extensions.configure<gg.aquatic.testimpact.gradle.TestImpactExtension> { broadRules.set(ids.split(',')) }
        }
    }
}
