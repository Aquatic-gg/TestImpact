rootProject.name = "recall-corpus"

dependencyResolutionManagement { repositories { mavenCentral() } }

include("api", "core", "app", "appk")

project(":appk").projectDir = file("modules/appk")
