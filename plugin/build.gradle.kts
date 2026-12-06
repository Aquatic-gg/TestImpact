plugins {
    id("testimpact.kotlin-jvm")
    `java-gradle-plugin`
    alias(libs.plugins.plugin.publish)
    signing
}

gradlePlugin {
    website = "https://github.com/Aquatic-gg/TestImpact"
    vcsUrl = "https://github.com/Aquatic-gg/TestImpact.git"
    plugins {
        register("testImpact") {
            id = "gg.aquatic.testimpact"
            implementationClass = "gg.aquatic.testimpact.gradle.TestImpactPlugin"
            displayName = "TestImpact"
            description = "Runs only the tests a change can reach, with a full-run safety net."
            tags = listOf("testing", "test-selection", "test-impact", "incremental", "performance")
        }
    }
}

val pluginVersionProperties = tasks.register<WriteProperties>("pluginVersionProperties") {
    destinationFile = layout.buildDirectory.file("generated/plugin-version/gg/aquatic/testimpact/plugin.properties")
    property("version", project.version.toString())
}

sourceSets.main {
    resources.srcDir(files(layout.buildDirectory.dir("generated/plugin-version")).builtBy(pluginVersionProperties))
}

// The class orderer runs inside the user's test JVM, so it is its own source set: Java 8 bytecode, compiled only against
// the oldest Jupiter API that has ClassOrderer, and shipped as a jar resource of the plugin.
val ordererSourceSet: SourceSet = sourceSets.create("orderer")

dependencies {
    "ordererCompileOnly"("org.junit.jupiter:junit-jupiter-api:5.8.0")
    "testImplementation"(ordererSourceSet.output)
}

tasks.named<JavaCompile>(ordererSourceSet.compileJavaTaskName) {
    options.release = 8
    options.compilerArgs.add("-Xlint:-options")
}

val ordererJar = tasks.register<Jar>("ordererJar") {
    archiveFileName = "testimpact-orderer.jar"
    destinationDirectory = layout.buildDirectory.dir("generated/orderer")
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
    from(ordererSourceSet.output)
}

tasks.processResources {
    from(ordererJar) { into("gg/aquatic/testimpact") }
}

val testJavaVersion: Int? = providers.gradleProperty("testimpact.testJava").orNull?.let { raw ->
    raw.trim().toIntOrNull()?.takeIf { it >= 17 }
        ?: throw GradleException("testimpact.testJava must be an integer JDK version of 17 or newer, got '$raw'")
}

val repositoryRoot: Directory = layout.settingsDirectory
val documentationFiles: FileCollection = files(
    repositoryRoot.file("README.md").asFile,
    repositoryRoot.file("CHANGELOG.md").asFile,
    repositoryRoot.file("CONTRIBUTING.md").asFile,
    fileTree(repositoryRoot.dir("docs/wiki").asFile),
)

val recallCorpusDir: Directory = layout.projectDirectory.dir("src/recallCorpus")
val recallCorpusFiles: FileCollection = fileTree(recallCorpusDir)

class RecallCorpusArgumentProvider(
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) val corpus: FileCollection,
    @get:Internal val directory: Directory,
) : CommandLineArgumentProvider {
    override fun asArguments(): Iterable<String> = listOf("-Dtestimpact.recallCorpus=${directory.asFile.absolutePath}")
}

val smokeCorpusDir: Directory = layout.projectDirectory.dir("src/smokeCorpus")
val smokeCorpusFiles: FileCollection = fileTree(smokeCorpusDir)

class SmokeCorpusArgumentProvider(
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) val corpus: FileCollection,
    @get:Internal val directory: Directory,
) : CommandLineArgumentProvider {
    override fun asArguments(): Iterable<String> = listOf("-Dtestimpact.smokeCorpus=${directory.asFile.absolutePath}")
}

class ResolveAgainst(private val base: java.io.File) : Transformer<String, String> {
    override fun transform(path: String): String = base.resolve(path).absolutePath
}

class RecallArgumentProvider(
    @get:Input @get:Optional val seed: Provider<String>,
    @get:Input @get:Optional val project: Provider<String>,
    @get:Input @get:Optional val perKind: Provider<String>,
    @get:Input @get:Optional val maxMutants: Provider<String>,
    @get:Input @get:Optional val budgetMinutes: Provider<String>,
    @get:Internal val reportDirectory: Directory,
) : CommandLineArgumentProvider {
    override fun asArguments(): Iterable<String> = buildList {
        seed.orNull?.let { add("--seed=$it") }
        project.orNull?.let { add("--project=$it") }
        perKind.orNull?.let { add("--per-kind=$it") }
        maxMutants.orNull?.let { add("--max-mutants=$it") }
        budgetMinutes.orNull?.let { add("--budget-minutes=$it") }
        add("--report-dir=${reportDirectory.asFile.absolutePath}")
    }
}

testing {
    suites {
        named<JvmTestSuite>("test") {
            useJUnitJupiter(libs.versions.junit)
            dependencies {
                implementation(libs.kotlin.test)
                implementation(libs.kotlin.metadata.jvm)
            }
        }
        register<JvmTestSuite>("functionalTest") {
            useJUnitJupiter(libs.versions.junit)
            dependencies {
                implementation(project())
                implementation(gradleTestKit())
                implementation(libs.kotlin.test.junit5)
            }
            targets.configureEach {
                testTask.configure {
                    shouldRunAfter(tasks.named("test"))
                    systemProperty("testimpact.kotlinVersion", libs.versions.kotlin.get())
                    systemProperty(
                        "testimpact.gradleVersions",
                        listOf(libs.versions.gradle.oldest, libs.versions.gradle.previous, libs.versions.gradle.newest)
                            .joinToString(",") { it.get() }
                    )
                    jvmArgumentProviders.add(DocumentationArgumentProvider(documentationFiles, repositoryRoot))
                    jvmArgumentProviders.add(
                        StagingRepositoryArgumentProvider(layout.buildDirectory.dir("staging-repo"), project.version.toString())
                    )
                    dependsOn(tasks.withType<PublishToMavenRepository>().matching { it.repository.name == "staging" })
                    inputs.files(tasks.jar, tasks.withType<GenerateMavenPom>(), tasks.withType<GenerateModuleMetadata>())
                        .withPropertyName("stagedArtifacts")
                        .withPathSensitivity(PathSensitivity.NONE)
                    testJavaVersion?.let { systemProperty("testimpact.testJava", it) }
                }
            }
        }
        register<JvmTestSuite>("recallTest") {
            useJUnitJupiter(libs.versions.junit)
            dependencies {
                implementation(project())
                implementation(gradleTestKit())
                implementation(libs.kotlin.test.junit5)
            }
            targets.configureEach {
                testTask.configure {
                    shouldRunAfter(tasks.named("test"))
                    systemProperty("testimpact.kotlinVersion", libs.versions.kotlin.get())
                    systemProperty("testimpact.junitVersion", libs.versions.junit.get())
                    jvmArgumentProviders.add(RecallCorpusArgumentProvider(recallCorpusFiles, recallCorpusDir))
                    jvmArgumentProviders.add(SmokeCorpusArgumentProvider(smokeCorpusFiles, smokeCorpusDir))
                    jvmArgumentProviders.add(DocumentationArgumentProvider(documentationFiles, repositoryRoot))
                    testJavaVersion?.let { systemProperty("testimpact.testJava", it) }
                }
            }
        }
    }
}

gradlePlugin.testSourceSets.add(sourceSets["functionalTest"])
gradlePlugin.testSourceSets.add(sourceSets["recallTest"])

kotlin.target.compilations.named("functionalTest") {
    associateWith(kotlin.target.compilations.getByName("main"))
}

kotlin.target.compilations.named("recallTest") {
    associateWith(kotlin.target.compilations.getByName("main"))
}

class StagingRepositoryArgumentProvider(
    @get:Internal val repository: Provider<Directory>,
    @get:Input val version: String,
) : CommandLineArgumentProvider {
    override fun asArguments(): Iterable<String> = listOf(
        "-Dtestimpact.stagingRepository=${repository.get().asFile.absolutePath}",
        "-Dtestimpact.version=$version",
    )
}

class DocumentationArgumentProvider(
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) val files: FileCollection,
    @get:Internal val root: Directory,
) : CommandLineArgumentProvider {
    override fun asArguments(): Iterable<String> = listOf("-Dtestimpact.docsRoot=${root.asFile.absolutePath}")
}

testJavaVersion?.let { jdk ->
    tasks.withType<Test>().configureEach {
        javaLauncher = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(jdk) }
    }
}

class RepositoryArgumentProvider(
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) val files: FileCollection,
    @get:Internal val root: Directory,
) : CommandLineArgumentProvider {
    override fun asArguments(): Iterable<String> = listOf("-Dtestimpact.repoRoot=${root.asFile.absolutePath}")
}

val repositoryDocuments: FileCollection = fileTree(repositoryRoot) {
    exclude("**/build/**", "**/.gradle/**", "**/.git/**", "**/.kotlin/**", "**/.idea/**")
}

tasks.test {
    useJUnitPlatform { excludeTags("benchmark") }
    jvmArgumentProviders.add(DocumentationArgumentProvider(documentationFiles, repositoryRoot))
    jvmArgumentProviders.add(RepositoryArgumentProvider(repositoryDocuments, repositoryRoot))
}

val benchmarkTest = tasks.register<Test>("benchmarkTest") {
    description = "Runs the timing benchmarks excluded from test."
    group = "verification"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform { includeTags("benchmark") }
    shouldRunAfter(tasks.test)
}

val recallUnit = tasks.register<Test>("recallUnit") {
    description = "Runs the recall harness unit tests, without the real-build corpus runs."
    group = "verification"
    testClassesDirs = sourceSets["recallTest"].output.classesDirs
    classpath = sourceSets["recallTest"].runtimeClasspath
    useJUnitPlatform { excludeTags("corpus") }
    shouldRunAfter(tasks.test)
}

val smokeCorpusTest = tasks.register<Test>("smokeCorpusTest") {
    description = "Builds the smoke corpus with TestKit and runs its smoke reach task and smoke harness; a real multi-project build."
    group = "verification"
    testClassesDirs = sourceSets["recallTest"].output.classesDirs
    classpath = sourceSets["recallTest"].runtimeClasspath
    useJUnitPlatform { includeTags("smokeCorpus") }
    systemProperty("testimpact.kotlinVersion", libs.versions.kotlin.get())
    systemProperty("testimpact.junitVersion", libs.versions.junit.get())
    jvmArgumentProviders.add(SmokeCorpusArgumentProvider(smokeCorpusFiles, smokeCorpusDir))
    shouldRunAfter(tasks.test)
}

val startDirectory: java.io.File = gradle.startParameter.currentDir

tasks.register<JavaExec>("recall") {
    description = "Measures recall by injecting faults into a corpus or into -Precall.project and comparing with real builds."
    group = "verification"
    classpath = sourceSets["recallTest"].runtimeClasspath
    mainClass = "gg.aquatic.testimpact.recall.RecallMain"
    systemProperty("testimpact.kotlinVersion", libs.versions.kotlin.get())
    systemProperty("testimpact.junitVersion", libs.versions.junit.get())
    jvmArgumentProviders.add(RecallCorpusArgumentProvider(recallCorpusFiles, recallCorpusDir))
    argumentProviders.add(
        RecallArgumentProvider(
            providers.gradleProperty("recall.seed"),
            providers.gradleProperty("recall.project").map(ResolveAgainst(startDirectory)),
            providers.gradleProperty("recall.perKind"),
            providers.gradleProperty("recall.maxMutants"),
            providers.gradleProperty("recall.budgetMinutes"),
            layout.buildDirectory.dir("reports/recall").get(),
        )
    )
}

tasks.named("check") {
    dependsOn(testing.suites.named("functionalTest"), benchmarkTest, recallUnit)
}

tasks.test {
    finalizedBy(testing.suites.named("functionalTest"), recallUnit)
}

tasks.validatePlugins {
    enableStricterValidation = true
    failOnWarning = true
}

val stagingRepository: Directory = layout.buildDirectory.dir("staging-repo").get()

publishing {
    repositories {
        maven {
            name = "staging"
            url = stagingRepository.asFile.toURI()
        }
    }
}

val signingKey: Provider<String> = providers.gradleProperty("signingKey")
val signingPassword: Provider<String> = providers.gradleProperty("signingPassword")

signing {
    // The Plugin Portal does not require signatures: sign only when a key is supplied.
    setRequired(false)
    if (signingKey.isPresent) {
        useInMemoryPgpKeys(signingKey.get(), signingPassword.orNull)
        sign(publishing.publications)
    }
}

val cleanStagingRepository = tasks.register("cleanStagingRepository") {
    description = "Empties build/staging-repo so a -SNAPSHOT publish never accumulates timestamped files."
    val directory = stagingRepository.asFile
    doLast { directory.deleteRecursively() }
}

tasks.withType<PublishToMavenRepository>().configureEach {
    if (name.endsWith("ToStagingRepository")) {
        dependsOn(cleanStagingRepository)
    }
}

tasks.register("publishDryRun") {
    description = "Publishes every publication to build/staging-repo and validates the plugin; never contacts the Plugin Portal."
    group = "publishing"
    dependsOn(tasks.withType<PublishToMavenRepository>().matching { it.repository.name == "staging" })
    dependsOn(tasks.validatePlugins)
}
