import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

val localApiConfig = Properties().apply {
    rootProject.file("local.properties").takeIf { it.isFile }?.inputStream()?.use { load(it) }
}
fun buildConfigString(value: String): String =
    "\"${value.replace("\\", "\\\\").replace("\"", "\\\"")}\""

val analysisApiMode = "REAL"
val analysisApiBaseUrl = localApiConfig.getProperty("analysis.api.baseUrl", "").trim()
// TODO(BE_CONTRACT): enable HTTP only after the draft contract and deployment URL are confirmed.
val authApiMode = localApiConfig.getProperty("auth.api.mode", "UNCONNECTED").trim()
val authApiBaseUrl = localApiConfig.getProperty("auth.api.baseUrl", "").trim()
val kakaoNativeAppKey = localApiConfig.getProperty("KAKAO_NATIVE_APP_KEY", localApiConfig.getProperty("auth.kakao.nativeAppKey", "")).trim()
val googleWebClientId = localApiConfig.getProperty("GOOGLE_WEB_CLIENT_ID", localApiConfig.getProperty("auth.google.webClientId", "")).trim()

android {
    namespace = "com.dundueni.app"
    compileSdk {
        version = release(36)
    }

    defaultConfig {
        applicationId = "com.dundueni.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"

        buildConfigField("boolean", "HISTORY_MATERIAL_ENABLED",
            localApiConfig.getProperty("history.material.enabled", "false").trim().equals("true", ignoreCase = true).toString())
        buildConfigField("String", "ANALYSIS_API_MODE", buildConfigString(analysisApiMode))
        buildConfigField("String", "AUTH_API_MODE", buildConfigString(authApiMode))
        buildConfigField("String", "AUTH_API_BASE_URL", buildConfigString(authApiBaseUrl))
        buildConfigField("String", "ANALYSIS_API_BASE_URL", buildConfigString(analysisApiBaseUrl))

        buildConfigField("String", "KAKAO_NATIVE_APP_KEY", buildConfigString(kakaoNativeAppKey))
        buildConfigField("String", "GOOGLE_WEB_CLIENT_ID", buildConfigString(googleWebClientId))
        manifestPlaceholders["kakaoRedirectScheme"] = "kakao$kakaoNativeAppKey"
        manifestPlaceholders["kakaoLoginEnabled"] = kakaoNativeAppKey.isNotEmpty().toString()

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        debug {
            val localBackendBaseUrl = "http://10.0.2.2:3000/"
            buildConfigField("String", "AUTH_API_BASE_URL", buildConfigString(authApiBaseUrl.ifEmpty { localBackendBaseUrl }))
            buildConfigField("String", "ANALYSIS_API_BASE_URL", buildConfigString(analysisApiBaseUrl.ifEmpty { localBackendBaseUrl }))
        }

        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    kotlinOptions {
        jvmTarget = "11"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    doFirst { rootProject.file(".gradle-codex").mkdirs() }
    systemProperty("user.home", rootProject.file(".gradle-codex").absolutePath)
}

dependencies {
    implementation(libs.retrofit)
    implementation(libs.retrofit.converter.gson)
    implementation(libs.okhttp)
    implementation(libs.mlkit.text.recognition.korean)
    implementation(libs.kakao.user)
    implementation(libs.androidx.credential.manager)
    implementation(libs.androidx.credential.manager.play.services.auth)
    implementation(libs.google.identity.google.id)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.okhttp.mockwebserver)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
