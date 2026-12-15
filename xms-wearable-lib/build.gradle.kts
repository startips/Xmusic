plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.xiaomi.xms.wearable"
    compileSdk = 36

    buildFeatures {
        aidl = true
    }

    defaultConfig {
        minSdk = 19
        consumerProguardFiles("consumer-rules.pro")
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
}

dependencies {
    compileOnly("androidx.annotation:annotation:1.9.1")
    testImplementation(libs.junit)
}
