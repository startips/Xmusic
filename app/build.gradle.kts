import com.android.build.api.variant.FilterConfiguration
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.io.FileInputStream
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

val customVersionCode = project.findProperty("MYAPP_VERSION_CODE")?.toString()?.trim()?.toIntOrNull() ?: 110
val customVersionName = project.findProperty("MYAPP_VERSION_NAME")?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: "4.2.4"
val customVersionSuffix = project.findProperty("MYAPP_VERSION_SUFFIX")?.toString()?.trim()?.takeIf { it.isNotEmpty() }
val fullVersionName = if (customVersionSuffix != null) "$customVersionName-$customVersionSuffix" else customVersionName
val activeAbis = (project.findProperty("xmusicAbis")?.toString()?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }
    ?: listOf("arm64-v8a"))

android {
    namespace = "com.startips.xmusic"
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
        val resolvePropOrEnv: (String) -> String? = { key ->
            project.findProperty(key)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                ?: System.getenv(key)?.trim()?.takeIf { it.isNotEmpty() }
        }
        val envOrPropStoreFile = resolvePropOrEnv("MYAPP_UPLOAD_STORE_FILE")
        val envOrPropStorePass = resolvePropOrEnv("MYAPP_UPLOAD_STORE_PASSWORD")
        val envOrPropKeyAlias = resolvePropOrEnv("MYAPP_UPLOAD_KEY_ALIAS")
        val envOrPropKeyPass = resolvePropOrEnv("MYAPP_UPLOAD_KEY_PASSWORD")
        val hasAllPropCreds = envOrPropStoreFile != null && envOrPropStorePass != null &&
            envOrPropKeyAlias != null && envOrPropKeyPass != null

        val keystorePropsFile = rootProject.file("keystore.properties")
        val localProps = if (!hasAllPropCreds && keystorePropsFile.isFile) {
            Properties().also { props -> FileInputStream(keystorePropsFile).use { props.load(it) } }
        } else {
            null
        }
        val localStoreFile = localProps?.getProperty("storeFile")?.trim()?.takeIf { it.isNotEmpty() }
        val localStorePass = localProps?.getProperty("storePassword")?.trim()?.takeIf { it.isNotEmpty() }
        val localKeyAlias = localProps?.getProperty("keyAlias")?.trim()?.takeIf { it.isNotEmpty() }
        val localKeyPass = localProps?.getProperty("keyPassword")?.trim()?.takeIf { it.isNotEmpty() }
        val hasAllLocalCreds = localStoreFile != null && localStorePass != null &&
            localKeyAlias != null && localKeyPass != null

        val resolvedStoreFile = when {
            hasAllPropCreds -> file(envOrPropStoreFile!!)
            hasAllLocalCreds -> file(localStoreFile!!)
            else -> null
        }
        val isCi = System.getenv("CI").equals("true", ignoreCase = true)
        val allowDebugReleaseSigning = !isCi &&
            project.findProperty("xmusicAllowDebugReleaseSigning")?.toString()?.equals("true", ignoreCase = true) == true
        val hasValidReleaseSigning = resolvedStoreFile != null && resolvedStoreFile.isFile && resolvedStoreFile.length() > 0L

        extra["xmusicHasValidReleaseSigning"] = hasValidReleaseSigning
        extra["xmusicAllowDebugReleaseSigning"] = allowDebugReleaseSigning
        extra["xmusicReleaseStoreName"] = resolvedStoreFile?.name.orEmpty()

        create("release") {
            if (hasValidReleaseSigning && hasAllPropCreds) {
                storeFile = resolvedStoreFile
                storePassword = envOrPropStorePass
                keyAlias = envOrPropKeyAlias
                keyPassword = envOrPropKeyPass
            } else if (hasValidReleaseSigning && hasAllLocalCreds) {
                storeFile = resolvedStoreFile
                storePassword = localStorePass
                keyAlias = localKeyAlias
                keyPassword = localKeyPass
            } else if (allowDebugReleaseSigning) {
                logger.warn("WARNING: Using debug.keystore for release signing because -PxmusicAllowDebugReleaseSigning=true is set.")
                storeFile = file("debug.keystore")
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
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

gradle.taskGraph.whenReady {
    val needsReleaseSigning = allTasks.any { task ->
        task.project == project && (
            task.name.equals("assembleRelease", ignoreCase = true) ||
                task.name.equals("packageRelease", ignoreCase = true) ||
                task.name.equals("bundleRelease", ignoreCase = true) ||
                task.name.equals("signReleaseBundle", ignoreCase = true)
            )
    }
    if (needsReleaseSigning) {
        val hasValid = project.extra.has("xmusicHasValidReleaseSigning") &&
            (project.extra.get("xmusicHasValidReleaseSigning") as? Boolean == true)
        val allowDebug = project.extra.has("xmusicAllowDebugReleaseSigning") &&
            (project.extra.get("xmusicAllowDebugReleaseSigning") as? Boolean == true)
        val storeName = if (project.extra.has("xmusicReleaseStoreName")) {
            project.extra.get("xmusicReleaseStoreName") as? String ?: ""
        } else {
            ""
        }
        val isCi = System.getenv("CI").equals("true", ignoreCase = true)
        if (!hasValid && !allowDebug) {
            throw GradleException(
                "Release signing is not configured or keystore file is missing/empty. " +
                    "Provide keystore.properties or MYAPP_UPLOAD_* env/properties " +
                    "(or pass -PxmusicAllowDebugReleaseSigning=true for local non-CI testing only)."
            )
        }
        if (isCi && storeName.equals("debug.keystore", ignoreCase = true)) {
            throw GradleException("Refusing to sign a CI release build with debug.keystore.")
        }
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

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.animation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.haze)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.kotlinx.coroutines.android)

    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)

    implementation(libs.media3.exoplayer)
    implementation(libs.media3.common)
    implementation(libs.media3.database)
    implementation(libs.media3.datasource)
    implementation(libs.media3.datasource.okhttp)
    implementation(libs.androidx.media)

    implementation(libs.okhttp)
    implementation(libs.xmusic.sdk)

    testImplementation(libs.junit)
    testImplementation(libs.org.json)
    testImplementation(libs.xmusic.sdk.jvm)
}
