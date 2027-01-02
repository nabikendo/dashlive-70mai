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
        // O Robolectric (só usado nos testes) tem um arquivo de 165 MB que o Maven Central recusa às máquinas do
        // GitHub (429). Ele vem do espelho que o Google mantém; todo o resto segue vindo do Maven Central.
        exclusiveContent {
            forRepository { maven("https://maven-central.storage-download.googleapis.com/maven2") }
            filter { includeModule("org.robolectric", "nativeruntime-dist-compat") }
        }
        mavenCentral()
    }
}
rootProject.name = "DashLive"
include(":app")
