plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Địa chỉ máy chủ cloud mặc định (đã cấu hình GITHUB_TOKEN trên server).
// Đặt khi build: CLOUD_SERVER_URL=https://may-chu-cua-ban.example gradle :app:assembleDebug
val cloudServerUrl: String =
    (project.findProperty("CLOUD_SERVER_URL") as String?)
        ?: System.getenv("CLOUD_SERVER_URL")
        ?: ""

android {
    namespace = "com.knmusic.buildjar"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.knmusic.buildjar"
        minSdk = 26
        targetSdk = 34
        versionCode = 6
        versionName = "2.2.1"
        buildConfigField("String", "CLOUD_SERVER_URL", "\"$cloudServerUrl\"")
    }

    buildFeatures {
        buildConfig = true
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    kotlinOptions {
        jvmTarget = "21"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
}
