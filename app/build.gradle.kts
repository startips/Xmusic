import com.android.build.api.variant.FilterConfiguration
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.io.FileInputStream
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

val customVersionCode = project.findProperty("MYAPP_VERSION_CODE")?.toString()?.trim()?.toIntOrNull() ?: 100
val customVersionName = project.findProperty("MYAPP_VERSION_NAME")?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: "4.0.0-alpha.1"
val customVersionSuffix = project.findProperty("MYAPP_VERSION_SUFFIX")?.toString()?.trim()?.takeIf { it.isNotEmpty() }
val fullVersionName = if (customVersionSuffix != null) "$customVersionName-$customVersionSuffix" else customVersionName
val activeAbis = (project.findProperty("xmusicAbis")?.toString()?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }
    ?: listOf("arm64-v8a"))

android {
    namespace = "cn.toside.music.mobile"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.startips.xmusic"
        minSdk = 26
        targetSdk = 35
        versionCode = customVersionCode
        versionName = fullVersionName
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    splits {
        abi {
            isEnable = true
            reset()
            include(*activeAbis.toTypedArray())
            isUniversalApk = false
        }
    }

    signingConfigs {
        create("release") {
            if (project.hasProperty("MYAPP_UPLOAD_STORE_FILE")) {
                storeFile = file(project.property("MYAPP_UPLOAD_STORE_FILE").toString())
                storePassword = project.property("MYAPP_UPLOAD_STORE_PASSWORD").toString()
                keyAlias = project.property("MYAPP_UPLOAD_KEY_ALIAS").toString()
                keyPassword = project.property("MYAPP_UPLOAD_KEY_PASSWORD").toString()
            } else {
                val keystorePropsFile = rootProject.file("keystore.properties")
                if (keystorePropsFile.exists()) {
                    val props = Properties()
                    FileInputStream(keystorePropsFile).use { props.load(it) }
                    storeFile = file(props.getProperty("storeFile"))
                    storePassword = props.getProperty("storePassword")
                    keyAlias = props.getProperty("keyAlias")
                    keyPassword = props.getProperty("keyPassword")
                } else {
                    storeFile = file("debug.keystore")
                    storePassword = "android"
                    keyAlias = "androiddebugkey"
                    keyPassword = "android"
                }
            }
        }
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = signingConfigs.getByName("release")
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

androidComponents {
    val devBuildNum = (project.findProperty("MYAPP_DEV_BUILD_NUM")?.toString()?.trim()?.toIntOrNull() ?: 0)
        .coerceIn(0, 99)
    val abiCodeOffsets = mapOf(
        "armeabi-v7a" to 1,
        "x86" to 2,
        "arm64-v8a" to 3,
        "x86_64" to 4,
    )
    onVariants { variant ->
        variant.outputs.forEach { output ->
            val abi = output.filters.find { it.filterType == FilterConfiguration.FilterType.ABI }?.identifier
            val abiOffset = if (abi != null) abiCodeOffsets[abi] ?: 0 else 0
            if (abi != null) {
                output.versionCode.set(customVersionCode * 1000 + devBuildNum * 10 + abiOffset)
            }
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.profileinstaller)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.animation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)

    implementation(libs.media3.exoplayer)
    implementation(libs.media3.common)
    implementation(libs.media3.database)
    implementation(libs.media3.datasource)
    implementation(libs.media3.datasource.okhttp)
    implementation(libs.androidx.media)

    implementation(libs.okhttp)
    implementation(libs.okhttp.urlconnection)
    implementation(libs.glide)
    implementation(libs.quickjs)

    testImplementation(libs.junit)
    testImplementation(libs.org.json)
}
