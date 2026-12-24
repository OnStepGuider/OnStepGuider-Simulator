buildscript {
    if (providers.gradleProperty("android").orNull == "true") {
        repositories {
            google()
            mavenCentral()
        }
        dependencies { classpath("com.android.tools.build:gradle:8.13.0") }
    }
}

plugins {
    kotlin("jvm") version "2.0.21"
    application
}
kotlin {
    jvmToolchain(17)
    sourceSets.main { kotlin.srcDir("shared/src/main/kotlin") }
}
sourceSets.main { resources.srcDir("shared/src/main/resources") }
application {
    mainClass.set("io.github.tifisht.observatory.SimulatorMainKt")
    applicationName = "simulator"
    applicationDistribution.from("README.md", "LICENSE", "NOTICE.md")
    applicationDistribution.from("notices") { into("notices") }
    applicationDistribution.from("docs") { into("docs") }
    applicationDistribution.from("examples") { into("examples") }
}
tasks.test { systemProperty("java.awt.headless", "true") }
dependencies { testImplementation("junit:junit:4.13.2") }
