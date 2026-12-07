rootProject.name = "smoke-corpus"

includeBuild("shared")

dependencyResolutionManagement { repositories { mavenCentral() } }

include("lib", "constlib", "server", "dyn", "nestedplugin", "testonly", "harness")
