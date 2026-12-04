rootProject.name = "smoke-corpus"

includeBuild("shared")

dependencyResolutionManagement { repositories { mavenCentral() } }

include("lib", "constlib", "server", "dyn", "testonly", "harness")
