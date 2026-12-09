import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.adblockvpn.app"
    compileSdk = 37
    buildToolsVersion = "36.1.0"
    ndkVersion = "30.0.16248370"

    defaultConfig {
        applicationId = "com.adblockvpn.app"
        minSdk = 29
        targetSdk = 36
        versionCode = 2
        versionName = "1.0.0"
        ndk { abiFilters += "arm64-v8a" }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.icons)

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
}

val cargoExecutable: String = File(System.getProperty("user.home"), ".cargo/bin/cargo.exe")
    .takeIf { it.exists() }?.absolutePath ?: "cargo"

val buildRustCore = tasks.register<Exec>("buildRustCore") {
    description = "Builds the Rust filtering core for arm64-v8a with cargo-ndk."
    val coreDir = rootProject.file("core")
    workingDir = coreDir
    inputs.dir(coreDir.resolve("src"))
    inputs.file(coreDir.resolve("Cargo.toml"))
    outputs.dir(layout.projectDirectory.dir("src/main/jniLibs"))
    commandLine(
        cargoExecutable, "ndk",
        "-t", "arm64-v8a",
        "-P", "29",
        "-o", layout.projectDirectory.dir("src/main/jniLibs").asFile.absolutePath,
        "build", "--release",
    )
}

tasks.named("preBuild") { dependsOn(buildRustCore) }
