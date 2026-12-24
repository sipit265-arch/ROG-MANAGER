import java.util.Properties

plugins {
    id("com.android.application")
}

val releaseVersion = Properties().apply {
    rootProject.file("version.properties").inputStream().use { load(it) }
}

android {
    namespace = "com.kynos88.rog"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.kynos88.rog"
        minSdk = 26
        targetSdk = 36
        versionCode = releaseVersion.getProperty("APK_VERSION_CODE").toInt()
        versionName = releaseVersion.getProperty("VERSION_NAME")
    }

    buildTypes {
        release { isMinifyEnabled = false }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

