plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Versão vem da Action (tag vX.Y.Z); valores locais servem para testes
val appVersionName = (project.findProperty("appVersionName") as String?) ?: "1.15.0"
val appVersionCode = (project.findProperty("appVersionCode") as String?)?.toInt() ?: 27

android {
    namespace = "com.dashlive.app"
    // LiquidGlass 2.0.0 declara minCompileSdk 37.1 no AAR; targetSdk continua 34
    // de propósito nesta rodada (subir o target muda comportamento no Android novo
    // e é decisão separada, com teste no carro).
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "com.dashlive.app"
        minSdk = 26
        targetSdk = 34
        versionCode = appVersionCode
        versionName = appVersionName
        buildConfigField("String", "UPDATE_REPO", "\"nabikendo/dashlive-70mai\"")
        // Só ARM (tablets/celulares): o Filament e o TensorFlow trazem bibliotecas por processador
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    // A chave de assinatura NÃO fica no repositório: a Action a recebe pelo segredo
    // ANDROID_KEYSTORE_B64 e aponta para ela por variáveis de ambiente.
    val ksPath = System.getenv("KEYSTORE_FILE")
    val hasKey = ksPath != null && file(ksPath).exists()

    signingConfigs {
        if (hasKey) {
            create("release") {
                storeFile = file(ksPath!!)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = "dashlive"
                keyPassword = System.getenv("KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            // Instala ao lado do app oficial (assinaturas diferentes não deixam substituir)
            applicationIdSuffix = if (project.findProperty("isolatedRoadTest") == "true") ".estrada" else ".debug"
            versionNameSuffix = "-debug"
            // No CI, a mesma chave em cada build permite atualizar a variante de teste.
            signingConfig = signingConfigs.getByName(if (hasKey) "release" else "debug")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Sem a chave (build local), cai na chave de debug só para compilar
            signingConfig = signingConfigs.getByName(if (hasKey) "release" else "debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // O modelo de detecção precisa ficar sem compressão dentro do APK
    androidResources { noCompress += "tflite" }
    buildFeatures {
        viewBinding = true
        buildConfig = true
    }
    // A tela de verdade (MainActivity) roda nos testes, sem aparelho, pelo Robolectric.
    // As imagens das telas ficam em app/build/telas (a Action guarda como anexo).
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.maxHeapSize = "2g"
            it.maxParallelForks = 3 // as telas (Robolectric) são lentas: as classes rodam em paralelo
            it.systemProperty("robolectric.createActivityContexts", "true")
            // o Android de mentira também vem do espelho (ver settings.gradle.kts)
            it.systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2")
            it.systemProperty("dashlive.telas", layout.buildDirectory.dir("telas").get().asFile.path)
        }
    }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    val media3 = "1.4.1"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-exoplayer-rtsp:$media3")
    implementation("androidx.media3:media3-ui:$media3")
    implementation("androidx.media3:media3-muxer:$media3") // grava os últimos 30 s em MP4
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.core:core-ktx:1.13.1")
    // Trava opcional com biometria (padronização). AppCompatActivity já é
    // FragmentActivity, então não precisa de remendo.
    implementation("androidx.biometric:biometric:1.1.0")
    // Detecção de carros, pessoas etc. no próprio tablet (simulação da estrada)
    implementation("org.tensorflow:tensorflow-lite-task-vision:0.4.4")
    // Interpreter puro para o modelo de faixa do ADAS (a Task Library só traz a interface, sem o motor).
    // Mesma versão da tensorflow-lite-api que a Task Library puxa. Não é LiteRT (ver CLAUDE.md, pendência #5).
    debugImplementation("org.tensorflow:tensorflow-lite:2.13.0")
    // Estrada 3D noturna (motor 3D do Google + modelos .glb da Kenney, CC0, em assets/road3d)
    // 1.82.0: mesma biblioteca, versão que acompanha a toolchain nova (o AAR declara
    // minCompileSdk 37 e puxa kotlin-stdlib 2.4; a 1.74.0 era o teto da toolchain antiga
    // AGP 8.5.2/Kotlin 1.9/compileSdk 34). Estrada 3D precisa de teste real depois disto.
    val filament = "1.82.0"
    implementation("com.google.android.filament:filament-android:$filament")
    implementation("com.google.android.filament:gltfio-android:$filament")

    // LiquidGlass 2.0 (shayann07/liquidglass, Apache 2.0): vidro nos cartões do painel
    // lateral, desligável em Ajustes. O LiquidGlassView hospeda os filhos num ComposeView,
    // então o Compose 1.13 entra no APK mesmo com a tela em Views; nenhuma permissão nova.
    // Só os cartões de estado/carro usam vidro: vídeo, Estrada e barra lateral ficam fora
    // (superfície de vídeo/3D não entra no hospedeiro do Compose).
    implementation("dev.shayxo.liquidglass:liquidglass:2.0.0")
    // ComponentActivity atual para o ComposeView interno (mesma versão do spike do PR #5).
    implementation("androidx.activity:activity:1.13.1")

    testImplementation("junit:junit:4.13.2")
    // o org.json do Android não funciona nos testes do PC (OsmMapTest lê JSON do OpenStreetMap)
    testImplementation("org.json:json:20240303")
    // roda as telas do app no PC e no CI, sem aparelho (MainScreenTest, ScreenshotTest)
    testImplementation("org.robolectric:robolectric:4.19")
}
