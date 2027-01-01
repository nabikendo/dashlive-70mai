plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.dashlive.liquidglassspike"
    // O AAR do LiquidGlass 2.0.0 declara minCompileSdk 37.1: compilar abaixo disso é recusado.
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        // Instala ao lado do DashLive, sem substituir nada.
        applicationId = "com.dashlive.liquidglassspike"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "spike-1"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    // A tela é Views puro (XML + LiquidGlassView). Mesmo assim a biblioteca puxa
    // Compose 1.13 em runtime: o LiquidGlassView hospeda os filhos num ComposeView.
    implementation("dev.shayxo.liquidglass:liquidglass:2.0.0")
    // ComponentActivity: o ComposeView interno precisa de um dono de ciclo de vida.
    implementation("androidx.activity:activity:1.13.1")
}
