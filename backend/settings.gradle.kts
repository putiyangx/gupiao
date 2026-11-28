pluginManagement { repositories { gradlePluginPortal(); mavenCentral() } }
dependencyResolutionManagement { repositories { mavenCentral(); google() } }
rootProject.name = "ashare-server"
include(":shared")
project(":shared").projectDir = file("../shared")
