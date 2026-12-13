import java.io.File
import java.util.Base64

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

fun loadDotEnv(file: File): Map<String, String> {
    if (!file.isFile) return emptyMap()
    return file.readLines().mapNotNull { line ->
        val normalized = line.trim().removePrefix("export ").trim()
        if (normalized.isEmpty() || normalized.startsWith("#")) return@mapNotNull null
        val separator = normalized.indexOf('=')
        if (separator <= 0) return@mapNotNull null
        val key = normalized.substring(0, separator).trim()
        val value = normalized.substring(separator + 1).trim()
            .removeSurrounding("\"")
            .removeSurrounding("'")
        key to value
    }.toMap()
}

val dotEnv = loadDotEnv(rootProject.file(".env"))

fun signingValue(name: String): String? = dotEnv[name] ?: System.getenv(name)

fun resolveReleaseStoreFile(): File? {
    val configuredFile = rootProject.file(signingValue("AMINI_RELEASE_KEYSTORE_FILE") ?: "keystore/amini-release.p12")
    if (configuredFile.isFile) return configuredFile
    val encoded = signingValue("AMINI_RELEASE_KEYSTORE_BASE64") ?: return null
    val bytes = Base64.getDecoder().decode(encoded.filterNot { it.isWhitespace() })
    val generatedFile = rootProject.file("build/generated/amini-release-signing/amini-release.p12")
    if (!generatedFile.isFile || !generatedFile.readBytes().contentEquals(bytes)) {
        generatedFile.parentFile.mkdirs()
        generatedFile.writeBytes(bytes)
    }
    return generatedFile
}

val releaseStoreFile = resolveReleaseStoreFile()
val releaseStorePassword = signingValue("AMINI_RELEASE_KEYSTORE_PASSWORD")
val releaseKeyAlias = signingValue("AMINI_RELEASE_KEY_ALIAS")
val releaseKeyPassword = signingValue("AMINI_RELEASE_KEY_PASSWORD")

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.generateKotlin", "true")
}

android {
    namespace = "com.aleksejeei.amini"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.aleksejeei.amini"
        minSdk = 29
        targetSdk = 37
        versionCode = 2
        versionName = "0.1.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("release") {
            storeFile = releaseStoreFile
            storePassword = releaseStorePassword
            keyAlias = releaseKeyAlias
            keyPassword = releaseKeyPassword
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    packaging {
        resources {
            excludes += setOf(
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE",
                "META-INF/LICENSE.txt",
                "META-INF/license.txt",
                "META-INF/NOTICE",
                "META-INF/NOTICE.txt",
                "META-INF/notice.txt",
                "META-INF/ASL2.0",
                "META-INF/*.kotlin_module",
            )
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.retrofit)
    implementation(libs.retrofit.converter.kotlinx.serialization)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}
