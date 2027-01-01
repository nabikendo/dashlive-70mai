// Spike isolado do LiquidGlass 2.0 — NÃO entra no settings.gradle.kts do DashLive.
// É um projeto Gradle separado, com a toolchain nova que a biblioteca exige,
// para testar o visual sem mexer no app de verdade. Ver docs/LIQUIDGLASS-PILOTO.md.
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "LiquidGlassSpike"
include(":app")
