import java.io.File
import java.util.Properties

plugins {
    id("com.android.application")
}

val releaseVersion = Properties().apply {
    rootProject.file("version.properties").inputStream().use { load(it) }
}

val defaultReleaseKeyDir = File("/storage/emulated/0/Download/ROG-MANAGER-RELEASE-KEY")
val defaultPassFile = File(defaultReleaseKeyDir, "password")
val ksPath = System.getenv("ROG_KEYSTORE_PATH")?.takeIf { it.isNotBlank() }
    ?: File(defaultReleaseKeyDir, "rog-manager-release.p12").takeIf { it.isFile }?.absolutePath
val ksPass = System.getenv("ROG_KEYSTORE_PASSWORD")?.takeIf { it.isNotBlank() }
    ?: defaultPassFile.takeIf { it.isFile }?.readText()?.trimEnd('\r', '\n')?.takeIf { it.isNotBlank() }
val ksAlias = System.getenv("ROG_KEY_ALIAS")?.takeIf { it.isNotBlank() } ?: "rogmanager_release"
val ksKeyPass = System.getenv("ROG_KEY_PASSWORD")?.takeIf { it.isNotBlank() } ?: ksPass
val hasReleaseSigning = !ksPath.isNullOrBlank() && File(ksPath).isFile && !ksPass.isNullOrBlank() && !ksAlias.isNullOrBlank()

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

    if (hasReleaseSigning) {
        signingConfigs {
            create("release") {
                storeFile = File(ksPath!!)
                storeType = "PKCS12"
                storePassword = ksPass
                keyAlias = ksAlias
                keyPassword = ksKeyPass
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
