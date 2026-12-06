import org.gradle.api.attributes.Category
import org.gradle.api.attributes.Usage

plugins {
    id("org.jetbrains.kotlin.jvm")
}

description = "smoke server" // recall-mutant

// What the plugin jar carries inside: the project library and the included build. constlib is compileOnly, so its
// constants are inlined and its class is not in the jar.
val bundle: Configuration = configurations.create("bundle") {
    isCanBeConsumed = false
    isCanBeResolved = true
    attributes {
        attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME))
        attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.LIBRARY))
    }
}

configurations.implementation { extendsFrom(bundle) }

dependencies {
    bundle(project(":lib"))
    bundle("smoke.shared:shared:1.0")
    compileOnly(project(":constlib"))
}

tasks.jar {
    dependsOn(bundle)
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
    from({ bundle.files.map { zipTree(it) } }) {
        exclude("META-INF/MANIFEST.MF")
    }
}
