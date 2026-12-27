import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.androidLibrary)
    `maven-publish`
}

kotlin {
    explicitApi()
    compilerOptions { jvmTarget = JvmTarget.JVM_11 }
}

android {
    namespace = "dev.hizari.adrelay.admob"
    compileSdk = libs.versions.android.compileSdk.get().toInt()
    defaultConfig { minSdk = libs.versions.android.minSdk.get().toInt() }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    publishing { singleVariant("release") { withSourcesJar() } }
}

dependencies {
    api(projects.adRelayCore)
    // The modules only fit one another in the same version, so a wrong mix fails while building and not on a phone.
    constraints { api("$group:ad-relay-core") { version { strictly(project.version.toString()) } } }
    implementation(libs.admob)
    implementation(libs.ump)
}

publishing {
    publications.register<MavenPublication>("release") { afterEvaluate { from(components["release"]) } }
}
