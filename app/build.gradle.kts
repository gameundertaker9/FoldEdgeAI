import java.util.Properties
import org.gradle.internal.os.OperatingSystem

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "com.foldedge.ai"
    compileSdk = 36
    ndkVersion = "27.3.13750724"

    defaultConfig {
        applicationId = "com.foldedge.ai"
        minSdk = 31
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0-fold8"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            abiFilters += listOf("arm64-v8a")
        }

        externalNativeBuild {
            cmake {
                val props = Properties()
                val localPropsFile = rootDir.resolve("local.properties")
                if (localPropsFile.exists()) {
                    localPropsFile.inputStream().use { props.load(it) }
                }
                val sdkDirPath = props.getProperty("sdk.dir") ?: System.getenv("ANDROID_HOME") ?: ""
                val hostOs = OperatingSystem.current()
                val hostTag = when {
                    hostOs.isLinux -> "linux-x86_64"
                    hostOs.isMacOsX -> "darwin-x86_64"
                    else -> "windows-x86_64"
                }
                val glslcName = if (hostOs.isWindows) "glslc.exe" else "glslc"
                val glslcFile = if (sdkDirPath.isNotBlank()) {
                    file("$sdkDirPath/ndk/$ndkVersion/shader-tools/$hostTag/$glslcName")
                } else {
                    null
                }
                val cmakeArgs = mutableListOf(
                    "-DANDROID_STL=c++_shared",
                    "-DANDROID_PLATFORM=android-31",
                    "-DFOLDEDGE_ENABLE_VULKAN=ON",
                    "-DVulkan_INCLUDE_DIR=${rootDir}/third_party/Vulkan-Headers/include"
                )
                if (glslcFile != null && glslcFile.exists()) {
                    cmakeArgs += "-DVulkan_GLSLC_EXECUTABLE=${glslcFile.absolutePath}"
                }
                arguments += cmakeArgs
                cppFlags += listOf("-std=c++20", "-O3", "-fno-finite-math-only")
                abiFilters += listOf("arm64-v8a")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            isMinifyEnabled = false
            applicationIdSuffix = ".debug"
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.31.6"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

android {

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        jniLibs {
            // Mandatory for Qualcomm Hexagon NPU FastRPC + LiteRT QNN dynamic library loading
            useLegacyPackaging = true
            // Keep Fold 8 (Hexagon v81 / SM8850) & Fold 7/S25 (Hexagon v79 / SM8750) + core HTP/System libs;
            // strip legacy/unused QNN DSP/GPU & older Hexagon architectures to save >110MB in the APK.
            excludes += listOf(
                "**/libQnnDsp*.so",
                "**/libQnnGpu.so",
                "**/libQnnHtpV68*.so",
                "**/libQnnHtpV69*.so",
                "**/libQnnHtpV73*.so",
                "**/libQnnHtpV75*.so",
                "**/libQnnHtpV85*.so"
            )
        }
        resources {
            excludes += listOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "META-INF/INDEX.LIST",
                "META-INF/io.netty.versions.properties"
            )
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    // --- Engine A: Google LiteRT-LM + Qualcomm Hexagon v81 NPU Runtime ---
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.21.0")
    implementation("com.google.ai.edge.litert:litert-npu-runtime-qualcomm:2.5.0")
    implementation("com.qualcomm.qti:qnn-runtime:2.53.0")

    // --- Android Core, Lifecycle & Fold 8 Window/Foldable Support ---
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.0")
    implementation("androidx.window:window:1.5.1")

    // --- Jetpack Compose Material 3 ---
    val composeBom = platform("androidx.compose:compose-bom:2025.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")

    // --- Coroutines & Serialization ---
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")

    // --- Networking (Hugging Face Hub API & Resumable Downloader) ---
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // --- Embedded OpenAI-Compatible Local API Server (Ktor CIO) ---
    implementation("io.ktor:ktor-server-core-jvm:3.6.3")
    implementation("io.ktor:ktor-server-cio-jvm:3.6.3")
    implementation("io.ktor:ktor-server-content-negotiation-jvm:3.6.3")
    implementation("io.ktor:ktor-server-cors-jvm:3.6.3")
    implementation("io.ktor:ktor-serialization-kotlinx-json-jvm:3.6.3")

    // --- Testing ---
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    testImplementation("io.ktor:ktor-server-test-host-jvm:3.6.3")
}
