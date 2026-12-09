import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val releaseStorePath = providers.environmentVariable("ADS_DOWN_STORE_FILE").orNull
val releaseStorePassword = providers.environmentVariable("ADS_DOWN_STORE_PASSWORD").orNull
val releaseKeyAlias = providers.environmentVariable("ADS_DOWN_KEY_ALIAS").orNull
val releaseKeyPassword = providers.environmentVariable("ADS_DOWN_KEY_PASSWORD").orNull
val releaseSigningConfigured =
    !releaseStorePath.isNullOrBlank() &&
        File(releaseStorePath).isFile &&
        !releaseStorePassword.isNullOrBlank() &&
        !releaseKeyAlias.isNullOrBlank() &&
        !releaseKeyPassword.isNullOrBlank()

if (gradle.startParameter.taskNames.any { it.contains("release", ignoreCase = true) } && !releaseSigningConfigured) {
    error("Release builds require the upload-key environment variables. See PLAY_STORE_RELEASE.md.")
}

android {
    namespace = "com.adsdown.app"
    compileSdk = 37
    buildToolsVersion = "36.1.0"
    ndkVersion = "30.0.16248370"

    defaultConfig {
        applicationId = "com.adsdown.app"
        minSdk = 29
        targetSdk = 36
        versionCode = 2
        versionName = "1.0.0"
        ndk { abiFilters += "arm64-v8a" }
    }

    flavorDimensions += "distribution"
    productFlavors {
        create("full") { dimension = "distribution" }
        create("play") { dimension = "distribution" }
    }

    signingConfigs {
        if (releaseSigningConfigured) {
            create("playRelease") {
                storeFile = file(releaseStorePath!!)
                storePassword = releaseStorePassword!!
                keyAlias = releaseKeyAlias!!
                keyPassword = releaseKeyPassword!!
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (releaseSigningConfigured) signingConfigs.getByName("playRelease") else null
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
