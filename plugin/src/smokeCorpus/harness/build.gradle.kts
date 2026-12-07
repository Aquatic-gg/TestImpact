plugins {
    id("org.jetbrains.kotlin.jvm")
    id("gg.aquatic.testimpact")
}

// -Psmoke.variant=dyn boots the plugin that loads a class by a computed name instead of the one that names its modules;
// nested boots the plugin whose implementation is a jar inside its jar.
val variant: String = providers.gradleProperty("smoke.variant").getOrElse("plain")
require(variant == "plain" || variant == "dyn" || variant == "nested") { "smoke.variant must be plain, dyn or nested, got '$variant'" }

val smokePlugins: Configuration = configurations.create("smokePlugins") {
    isTransitive = false
    isCanBeConsumed = false
    isCanBeResolved = true
}

// -Psmoke.universe=plugins keeps the harness's test framework and class loader out of the universe: the plugin jars and the helper only.
val universe: String = providers.gradleProperty("smoke.universe").getOrElse("full")
require(universe == "full" || universe == "plugins") { "smoke.universe must be full or plugins, got '$universe'" }

val smokeHelpers: Configuration = configurations.create("smokeHelpers") {
    isTransitive = false
    isCanBeConsumed = false
    isCanBeResolved = true
}

dependencies {
    val pluginProject = when (variant) {
        "dyn" -> ":dyn"
        "nested" -> ":nestedplugin"
        else -> ":server"
    }
    smokePlugins(project(path = pluginProject, configuration = "runtimeElements"))
    smokeHelpers(project(path = ":testonly", configuration = "runtimeElements"))
}

testing {
    suites {
        register<JvmTestSuite>("smokeTest") {
            useJUnitJupiter("@JUNIT_VERSION@")
            dependencies {
                implementation(project())
                implementation(project(":testonly"))
                implementation("org.jetbrains.kotlin:kotlin-stdlib:@KOTLIN_VERSION@")
                implementation("org.jetbrains.kotlin:kotlin-test-junit5:@KOTLIN_VERSION@")
            }
        }
    }
}

testImpact {
    mode.set("off")
    smoke {
        classpath.from(smokePlugins)
        // The full universe is what Waves configures: the main set's runtime classpath (harness code in src/main) and the smoke test's.
        if (universe == "plugins") {
            classpath.from(smokeHelpers)
        } else {
            classpath.from(sourceSets["main"].runtimeClasspath, sourceSets["smokeTest"].runtimeClasspath)
        }
        // -Psmoke.roots=* makes every universe class a root, the oracle that needs no descriptor to be right.
        providers.gradleProperty("smoke.roots").orNull?.let { roots.add(it) }
    }
}

val smokeLoaded: Provider<RegularFile> = layout.buildDirectory.file("smoke-loaded.txt")

tasks.named<Test>("smokeTest") {
    dependsOn(smokePlugins)
    inputs.files(smokePlugins).withPropertyName("smokePlugins")
    outputs.file(smokeLoaded)
    outputs.upToDateWhen { false }
    systemProperty("smoke.variant", variant)
    systemProperty("smoke.out", smokeLoaded.get().asFile.absolutePath)
    jvmArgumentProviders.add(CommandLineArgumentProvider { listOf("-Dsmoke.jar=${smokePlugins.singleFile.absolutePath}") })
}
