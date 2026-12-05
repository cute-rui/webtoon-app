plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// 版本号：CI 打 tag 时注入（VERSION_NAME=v1.2.3 → 1.2.3，VERSION_CODE=run_number），
// 本地不设环境变量就用默认值。
val ciVersionName: String? = System.getenv("VERSION_NAME")?.trim()?.takeIf { it.isNotEmpty() }
val ciVersionCode: Int? = System.getenv("VERSION_CODE")?.trim()?.toIntOrNull()
// 签名优先级：
//   1. 仓库 secrets 的 KEYSTORE_BASE64（自己正式签名，CI 会写成文件并给 KEYSTORE_FILE）
//   2. 仓库里的 app/release/webtoon-signing.jks —— 固定签名，保证每个版本能互相覆盖升级
//   3. 都没有才退到 Android 默认 debug 签名（每次 runner 随机生成，只能装不能升级）
val keystoreFile: String? = System.getenv("KEYSTORE_FILE")?.trim()?.takeIf { it.isNotEmpty() }
val repoKeystore = project.file("release/webtoon-signing.jks")

data class SigningSpec(val path: String, val storePass: String, val alias: String, val keyPass: String)

val signingSpec: SigningSpec? = when {
    keystoreFile != null -> SigningSpec(
        keystoreFile,
        System.getenv("KEYSTORE_PASSWORD") ?: "",
        System.getenv("KEY_ALIAS") ?: "",
        System.getenv("KEY_PASSWORD") ?: "",
    )
    repoKeystore.exists() -> SigningSpec(repoKeystore.absolutePath, "webtoon-sign", "webtoon", "webtoon-sign")
    else -> null
}

android {
    namespace = "moe.rui.webtoon"
    compileSdk = 35

    defaultConfig {
        applicationId = "moe.rui.webtoon"
        minSdk = 26
        targetSdk = 35
        versionCode = ciVersionCode ?: 1
        versionName = ciVersionName ?: "1.0.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // .so 由 CI 的 cargo-ndk 生成后放进 app/src/main/jniLibs/<abi>/
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
    }

    signingConfigs {
        create("release") {
            signingSpec?.let {
                storeFile = file(it.path)
                storePassword = it.storePass
                keyAlias = it.alias
                keyPassword = it.keyPass
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = if (signingSpec != null) {
                signingConfigs.getByName("release")
            } else {
                // 连仓库里的固定 keystore 都没有：只能退 debug 签名（仅能安装，不能升级）
                signingConfigs.getByName("debug")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
        debug {
            applicationIdSuffix = ".debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        // 自更新要用 BuildConfig.VERSION_NAME 拿当前安装版本
        buildConfig = true
    }

    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}")
    }

    testOptions {
        // JVM 单测里不会真的调 JNI；需要时返回默认值而不是抛 "not mocked"
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    // Compose
    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")

    // Android 基础
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")
    implementation("androidx.navigation:navigation-compose:2.8.3")

    // 图片 + JSON
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // JVM 单测（解析 DTO / 页面无关逻辑；App 的实际运行测试靠 CI 里的 rust + gradle）
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}
