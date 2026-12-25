import java.net.URI

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val debugBaseUrl = providers.gradleProperty("apiBaseUrl").orNull.orEmpty().trimEnd('/')
if (debugBaseUrl.isNotEmpty()) {
    val uri = URI(debugBaseUrl)
    require(uri.scheme == "http" && uri.host in setOf("10.0.2.2", "127.0.0.1") && uri.path.isEmpty() &&
        uri.userInfo == null && uri.fragment == null && uri.query == null && uri.port in 1..65535) {
        "apiBaseUrl 仅支持 http://10.0.2.2:端口 或 http://127.0.0.1:端口"
    }
}

val versionCodeEnv = System.getenv("ANDROID_VERSION_CODE") ?: "1"
val versionNameEnv = System.getenv("ANDROID_VERSION_NAME") ?: "1.0.0"
require((versionCodeEnv.toIntOrNull() ?: 0) in 1..2100000000) { "ANDROID_VERSION_CODE 必须是有效的正整数" }
require(Regex("""[0-9]+\.[0-9]+\.[0-9]+""").matches(versionNameEnv)) { "ANDROID_VERSION_NAME 必须形如 1.0.0" }

val keystorePath = System.getenv("ANDROID_KEYSTORE_PATH")
val keystorePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
val signingAlias = System.getenv("ANDROID_KEY_ALIAS")
val signingPassword = System.getenv("ANDROID_KEY_PASSWORD")
val canSign = listOf(keystorePath, keystorePassword, signingAlias, signingPassword).none { it.isNullOrBlank() }

android {
    namespace = "cn.edu.cqupt.better"
    compileSdk = 37

    defaultConfig {
        applicationId = "cn.edu.cqupt.better"
        minSdk = 24
        targetSdk = 37
        versionCode = versionCodeEnv.toInt()
        versionName = versionNameEnv
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    signingConfigs {
        create("release") {
            if (canSign) {
                storeFile = file(keystorePath!!)
                storePassword = keystorePassword
                keyAlias = signingAlias
                keyPassword = signingPassword
            }
        }
    }
    buildTypes {
        debug {
            applicationIdSuffix = ".mochi"
            buildConfigField("String", "TEST_SERVER", "\"$debugBaseUrl\"")
        }
        create("preview") {
            initWith(getByName("release"))
            applicationIdSuffix = ".mochi"
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release", "debug")
            buildConfigField("String", "TEST_SERVER", "\"$debugBaseUrl\"")
        }
        release {
            buildConfigField("String", "TEST_SERVER", "\"\"")
            signingConfig = signingConfigs.getByName("release")
        }
    }
}

// Keep release packaging fail-closed without requiring signing secrets for lint or debug.
val verifySigning = tasks.register("verifySigning") {
    doLast {
        check(canSign && file(keystorePath!!).isFile) {
            "Release 需要 ANDROID_KEYSTORE_PATH、ANDROID_KEYSTORE_PASSWORD、ANDROID_KEY_ALIAS 和 ANDROID_KEY_PASSWORD"
        }
    }
}
tasks.matching { it.name == "packageRelease" || it.name == "signReleaseBundle" }.configureEach {
    dependsOn(verifySigning)
}

dependencies {
    implementation(libs.androidx.core)
    implementation(libs.androidx.activity.compose)
    implementation(libs.compose.runtime)
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.animation)
    implementation(libs.mochi.compose)
    implementation(libs.mochi.icons)
    implementation(libs.kotlinx.collections.immutable)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.coroutines.android)
    implementation(libs.okhttp)
    testImplementation(libs.junit)
    testImplementation(libs.mockwebserver)
    testImplementation(libs.json)
    testImplementation(libs.coroutines.test)
}
