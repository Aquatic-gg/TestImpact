plugins {
    `java-library`
}

description = "smoke nested plugin" // recall-mutant

// The plugin jar carries its implementation as a nested jar at the entry Waves uses; the loader classes stay in the outer jar.
val implementation: SourceSet = sourceSets.create("impl")

val implementationJar = tasks.register<Jar>("implementationJar") {
    from(implementation.output)
    archiveFileName.set("implementation.jar")
    destinationDirectory.set(layout.buildDirectory.dir("implementation"))
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}

tasks.jar {
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
    from(implementationJar) { into("META-INF/waves") }
}
