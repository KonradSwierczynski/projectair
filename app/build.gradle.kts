import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// The release key lives outside the repository. keystore.properties in the repository root
// (ignored by git) says where it is and holds its password; environment variables can stand in
// for a build server, but the file wins. Without a key the build still works, so anyone can
// build from source: the release APK just stays unsigned.
val keystoreProperties = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.isFile) file.inputStream().use { load(it) }
}

fun keystoreValue(name: String, variable: String): String? =
    keystoreProperties.getProperty(name)?.trim()?.takeIf { it.isNotEmpty() }
        ?: providers.environmentVariable(variable).orNull?.trim()?.takeIf { it.isNotEmpty() }

val releaseStoreFile = keystoreValue("storeFile", "PROJECTAIR_KEYSTORE")?.let {
    file(if (it.startsWith("~/")) System.getProperty("user.home") + it.substring(1) else it)
}
val releaseStorePassword = keystoreValue("storePassword", "PROJECTAIR_KEYSTORE_PASSWORD")

// why the release APK is unsigned, or null when it is signed
val releaseKeyMissing = when {
    releaseStoreFile == null -> "no release key configured (keystore.properties or PROJECTAIR_KEYSTORE)"
    !releaseStoreFile.isFile -> "the release key $releaseStoreFile does not exist"
    releaseStorePassword == null -> "no password given for the release key $releaseStoreFile"
    else -> null
}

android {
    namespace = "com.projectair.tv"
    compileSdk = 37
    ndkVersion = "27.0.12077973"

    defaultConfig {
        applicationId = "com.projectair.tv"
        minSdk = 28
        // The projector runs Android 14; targeting its API level keeps the
        // platform behaviour identical to what was tested there.
        targetSdk = 34
        versionCode = 4
        versionName = "2.0.2"

        ndk {
            // MediaTek TV chips often run a 32-bit userspace on a 64-bit CPU
            abiFilters += listOf("armeabi-v7a", "arm64-v8a")
        }

        externalNativeBuild {
            cmake {
                arguments += "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON"
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    if (releaseKeyMissing == null) {
        signingConfigs {
            create("release") {
                storeFile = releaseStoreFile
                storePassword = releaseStorePassword
                keyAlias = keystoreValue("keyAlias", "PROJECTAIR_KEY_ALIAS") ?: "projectair"
                // keytool writes PKCS12 stores, where the key has the store's password
                keyPassword = keystoreValue("keyPassword", "PROJECTAIR_KEY_PASSWORD") ?: releaseStorePassword
            }
        }
    }

    buildTypes {
        release {
            // The native library looks Kotlin methods up by name (raop_callbacks.c);
            // shrinking would need keep rules for little gain.
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
        }
        debug {
            // Signed like a release when the key is there, so a debug build installs over
            // a released one on the development projector without uninstalling it first.
            // Debug APKs are never published.
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    androidResources {
        // lets Android (13+) offer the app's languages in the system settings
        generateLocaleConfig = true
    }

    lint {
        // sideloaded, never published on the Play Store: its target API rule does not apply
        disable += "ExpiredTargetSdkVersion"
    }
}

// the APK is published under this name: ProjectAIR-<version>-release.apk
base.archivesName = "ProjectAIR-${android.defaultConfig.versionName}"

if (releaseKeyMissing != null) {
    tasks.matching { it.name == "assembleRelease" }.configureEach {
        val reason = releaseKeyMissing
        doLast { logger.warn("ProjectAIR: the release APK is unsigned: $reason. See README, Building a release.") }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.datastore.prefs)
    implementation(libs.kotlinx.coroutines)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.tv.material)

    testImplementation(libs.junit)
}
