plugins {
    id("org.jetbrains.kotlin.jvm") version "1.9.24"
    id("org.jetbrains.compose") version "1.6.11"
}
group = "app.novax"
version = "0.0.1"
kotlin { jvmToolchain(17) }
dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation("org.yaml:snakeyaml:2.2")
}
compose.desktop {
    application {
        mainClass = "app.novax.desktop.MainKt"
        nativeDistributions {
            targetFormats(org.jetbrains.compose.desktop.application.dsl.TargetFormat.Exe,
                org.jetbrains.compose.desktop.application.dsl.TargetFormat.Msi)
            packageName = "NovaX"
            packageVersion = "0.0.1"
            description = "NovaX dual-core proxy client"
            vendor = "NovaX"
        }
    }
}
