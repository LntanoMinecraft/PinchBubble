plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.lntano.pinchbubble"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.lntano.pinchbubble"
        minSdk = 35
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"

        vectorDrawables {
            useSupportLibrary = true
        }
    }

    signingConfigs {
        val localDebugKeystore = rootProject.file("debug.keystore")
        getByName("debug") {
            if (localDebugKeystore.exists()) {
                storeFile = localDebugKeystore
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }

        val ciKeystorePath = System.getenv("SIGNING_KEY_FILE")
        if (!ciKeystorePath.isNullOrBlank() && file(ciKeystorePath).exists()) {
            create("release") {
                storeFile = file(ciKeystorePath)
                storePassword = System.getenv("SIGNING_STORE_PASSWORD")
                keyAlias = System.getenv("SIGNING_KEY_ALIAS")
                keyPassword = System.getenv("SIGNING_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = signingConfigs.findByName("release")
                ?: signingConfigs.getByName("debug")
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

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.10.00")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")

    compileOnly("io.github.libxposed:api:102.0.0")
    implementation("io.github.libxposed:service:102.0.0")

    testImplementation("junit:junit:4.13.2")
}

// 云端 CI 动态版本号覆写（与本地静态 defaultConfig 解耦）
if (System.getenv("GITHUB_ACTIONS") == "true") {
    val runNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()
    val releaseVersion = System.getenv("RELEASE_VERSION")?.removePrefix("v")?.takeIf { it.isNotBlank() }
    val shortSha = System.getenv("GITHUB_SHA")?.take(7)
    androidComponents {
        onVariants { variant ->
            variant.outputs.forEach { output ->
                if (runNumber != null) {
                    output.versionCode.set(runNumber)
                }
                when {
                    releaseVersion != null -> output.versionName.set(releaseVersion)
                    variant.buildType == "debug" && !shortSha.isNullOrBlank() -> {
                        output.versionName.set("dev-$shortSha")
                    }
                }
            }
        }
    }
}

// libxposed:service:102.0.0 / interface:102.0.0 声明了 minCompileSdk=37（无 API 37 专属符号）；
// 在 compileSdk = 36 环境下跳过 AarMetadata 校验，待云端支持 API 37 升级 compileSdk 后移除。
tasks.configureEach {
    if (name.startsWith("check") && name.endsWith("AarMetadata")) {
        enabled = false
    }
}
