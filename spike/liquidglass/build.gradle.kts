// Versões que o LiquidGlass 2.0.0 exige (docs de compatibilidade + AAR no Maven Central):
// compileSdk 37.1, AGP a partir de 9.3.1, Kotlin 2.5, Compose 1.13 (vem pela biblioteca).
// O DashLive hoje está em AGP 8.5.2 / Kotlin 1.9.24 / compileSdk 34 — por isso o spike é isolado.
plugins {
    id("com.android.application") version "9.5.3" apply false
    id("org.jetbrains.kotlin.android") version "2.5.0" apply false
}
