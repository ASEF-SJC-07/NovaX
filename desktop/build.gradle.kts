plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.compose") version "1.6.11"
}
group = "app.novax"
version = "0.0.1"
kotlin { jvmToolchain(17) }
dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation("org.yaml:snakeyaml:2.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.8.1")
}
compose.desktop {
    application {
        mainClass = "app.novax.desktop.MainKt"
        // Release packaging currently fails in the plugin's default ProGuard pass:
        // it reports hundreds of optional Compose/Kotlin serialization references.
        // Keep the release packages runnable and deterministic; minification is not
        // required for this desktop client.
        buildTypes.release.proguard {
            isEnabled.set(false)
        }
        nativeDistributions {
            targetFormats(
                org.jetbrains.compose.desktop.application.dsl.TargetFormat.Exe,
                org.jetbrains.compose.desktop.application.dsl.TargetFormat.Msi
            )
            packageName = "NovaX"
            packageVersion = "0.0.1"
            description = "NovaX dual-core proxy client"
            vendor = "NovaX"
        }
    }
}
