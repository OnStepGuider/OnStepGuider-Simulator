plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21"
}
android {
    namespace = "io.github.tifisht.observatory"
    compileSdk = 36
    defaultConfig {
        applicationId = "io.github.tifisht.observatory"
        minSdk = 24
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    sourceSets["main"].apply {
        java.srcDir("../shared/src/main/kotlin")
        assets.srcDir("../shared/src/main/resources")
    }
    buildFeatures { compose = true }
}
kotlin { jvmToolchain(17) }

val licenseAssets = tasks.register<Sync>("licenseAssets") {
    from(rootProject.file("LICENSE"),rootProject.file("NOTICE.md"))
    from(rootProject.file("notices")) { into("notices") }
    into(layout.buildDirectory.dir("licenseAssets"))
}
android.sourceSets["main"].assets.srcDir(licenseAssets)
tasks.named("preBuild").configure { dependsOn(licenseAssets) }

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
}
