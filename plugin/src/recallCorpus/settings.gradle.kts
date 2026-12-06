pluginManagement { includeBuild("build-logic") }

rootProject.name = "recall-corpus"

dependencyResolutionManagement { repositories { mavenCentral() } }

include("api", "core", "app", "appk", "constlib", "wide")

project(":appk").projectDir = file("modules/appk")
project(":wide").projectDir = file("modules/wide")
project(":constlib").projectDir = file("modules/constlib")
