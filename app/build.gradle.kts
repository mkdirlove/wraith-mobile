plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// The ARP helper is a native executable built with the NDK and shipped in assets.
// Set ndkDir in local.properties (or in the environment as ANDROID_NDK_HOME).
val ndkDir: String = (project.findProperty("ndkDir") as String?)
    ?: System.getenv("ANDROID_NDK_HOME")
    ?: "${System.getenv("HOME")}/Android/Sdk/ndk/27.0.12077973"

val helperAbis = mapOf(
    "arm64-v8a" to "aarch64-linux-android26-clang",
    "x86_64" to "x86_64-linux-android26-clang",
)

val buildHelpers by tasks.registering {
    val src = file("../helper/wraith-arp.c")
    val outDir = layout.projectDirectory.dir("src/main/assets/helpers")
    inputs.file(src)
    outputs.dir(outDir)
    doLast {
        val clangDir = file("$ndkDir/toolchains/llvm/prebuilt/linux-x86_64/bin")
        outDir.asFile.mkdirs()
        for ((abi, compiler) in helperAbis) {
            val out = outDir.file("wraith-arp-$abi").asFile
            val proc = ProcessBuilder(
                File(clangDir, compiler).absolutePath, "-Wall", "-Wextra", "-O2", "-pie",
                "-o", out.absolutePath, src.absolutePath,
            ).inheritIO().start()
            check(proc.waitFor() == 0) { "NDK build failed for $abi" }
        }
    }
}

tasks.named("preBuild") { dependsOn(buildHelpers) }

android {
    namespace = "com.wraith.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.wraith.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
        ndk { abiFilters += helperAbis.keys }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    buildFeatures { compose = true }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
}
