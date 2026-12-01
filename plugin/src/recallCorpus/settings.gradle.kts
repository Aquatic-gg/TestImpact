rootProject.name = "recall-corpus"

dependencyResolutionManagement { repositories { mavenCentral() } }

include("api", "core", "app", "appk", "constlib")

project(":appk").projectDir = file("modules/appk")
project(":constlib").projectDir = file("modules/constlib")
