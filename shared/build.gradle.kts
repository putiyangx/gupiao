plugins {
    kotlin("jvm")
    `java-library`
}
layout.buildDirectory.set(rootProject.layout.buildDirectory.dir("shared"))
kotlin {
    jvmToolchain(21)
    compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11)
}
java { sourceCompatibility = JavaVersion.VERSION_11; targetCompatibility = JavaVersion.VERSION_11 }
dependencies {
    api("androidx.room:room-common:2.7.0")
    api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
    compileOnly("org.json:json:20250517")
}
