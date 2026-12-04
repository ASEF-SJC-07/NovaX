import java.security.KeyStore

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val releaseKeystorePath = providers.environmentVariable("NOVAX_KEYSTORE_PATH").orNull
val releaseKeystorePassword = providers.environmentVariable("NOVAX_KEYSTORE_PASSWORD").orNull
val releaseKeyAlias = providers.environmentVariable("NOVAX_KEY_ALIAS").orNull
val releaseKeyPassword = providers.environmentVariable("NOVAX_KEY_PASSWORD").orNull

// Release signing is mandatory only when all four values are present (the official CI always
// provides them; the workflow fails there if they are missing). Forks without the secrets get a
// debug-signed, test-only APK instead of a build failure.
val hasReleaseSigning = listOf(releaseKeystorePath, releaseKeystorePassword, releaseKeyAlias, releaseKeyPassword)
    .all { !it.isNullOrBlank() }
if (!hasReleaseSigning) {
    logger.warn("NovaX: release signing secrets not set; release builds use the debug key (test only).")
}

val verifyReleaseSigning by tasks.registering {
    group = "verification"
    description = "Validates the permanent NovaX release keystore and signing key."
    doLast {
        fun required(name: String, value: String?): String =
            value?.takeIf { it.isNotBlank() }
                ?: throw GradleException("Permanent release signing is required: $name is missing.")

        val path = required("NOVAX_KEYSTORE_PATH", releaseKeystorePath)
        val storePassword = required("NOVAX_KEYSTORE_PASSWORD", releaseKeystorePassword)
        val alias = required("NOVAX_KEY_ALIAS", releaseKeyAlias)
        val keyPassword = required("NOVAX_KEY_PASSWORD", releaseKeyPassword)
        val keystoreFile = file(path)
        if (!keystoreFile.isFile || keystoreFile.length() == 0L) {
            throw GradleException("Permanent release keystore does not exist or is empty.")
        }

        val keyStore: KeyStore = listOf("JKS", "PKCS12").firstNotNullOfOrNull { type ->
            runCatching {
                KeyStore.getInstance(type).also { candidate ->
                    keystoreFile.inputStream().use { candidate.load(it, storePassword.toCharArray()) }
                }
            }.getOrNull()
        } ?: throw GradleException("The permanent release keystore could not be opened as JKS or PKCS12.")
        if (!keyStore.containsAlias(alias) || !keyStore.isKeyEntry(alias)) {
            throw GradleException("The configured release key alias is missing or is not a private-key entry.")
        }
        if (keyStore.getKey(alias, keyPassword.toCharArray()) == null) {
            throw GradleException("The configured release key password could not unlock the key.")
        }
        logger.lifecycle("Permanent release signing validated (alias: $alias).")
    }
}

tasks.configureEach {
    if (name.startsWith("assemble", ignoreCase = true) ||
        name.startsWith("bundle", ignoreCase = true)) {
        if (hasReleaseSigning && name.contains("Release", ignoreCase = true)) {
            dependsOn(verifyReleaseSigning)
        }
    }
}

// Auto version: each CI run becomes 1.1.<run_number>. Tags starting with v override the name.
val ciRunNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()
val taggedVersion = System.getenv("GITHUB_REF_NAME")
    ?.takeIf { it.startsWith("v") }
    ?.removePrefix("v")
val appVersionCode = ciRunNumber ?: 1
val appVersionName = taggedVersion
    ?: if (ciRunNumber != null) "1.1.$ciRunNumber" else "1.1.0-local"

android {
    namespace = "app.novax.client"
    compileSdk = 34

    defaultConfig {
        applicationId = "app.novax.client"
        minSdk = 26
        targetSdk = 34
        versionCode = appVersionCode
        versionName = appVersionName
        // Remote list of free sources (Telegram channels, subscriptions...). In CI this points to the
        // repo's own free-sources.json, so editing that file updates every user without a new APK.
        val remoteRepo = System.getenv("GITHUB_REPOSITORY") ?: ""
        val remoteUrl = if (remoteRepo.isNotBlank()) "https://raw.githubusercontent.com/$remoteRepo/main/free-sources.json" else ""
        buildConfigField("String", "REMOTE_SOURCES_URL", "\"$remoteUrl\"")
        val channelsUrl = if (remoteRepo.isNotBlank()) "https://raw.githubusercontent.com/$remoteRepo/main/telegram-channels.txt" else ""
        buildConfigField("String", "REMOTE_CHANNELS_URL", "\"$channelsUrl\"")
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = true
        }
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("stableRelease") {
                storeFile = file(releaseKeystorePath!!)
                storePassword = releaseKeystorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // With the secrets present, release builds use the permanent key. Without them (forks)
            // the APK is debug-signed and only suitable for testing.
            signingConfig = if (hasReleaseSigning) signingConfigs.getByName("stableRelease")
                else signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    buildFeatures {
        compose = true
        buildConfig = true
    }
    composeOptions { kotlinCompilerExtensionVersion = "1.5.14" }

    packaging {
        jniLibs { useLegacyPackaging = true }
        resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" }
    }
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

dependencies {
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.aar", "*.jar"))))

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.4")
    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    implementation("org.yaml:snakeyaml:2.2")

    testImplementation("junit:junit:4.13.2")
}
