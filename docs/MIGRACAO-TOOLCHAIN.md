# Migração de toolchain para caber o LiquidGlass 2.0

Data: 2027-01-01. Base: `main` 1.13.0. Biblioteca: LiquidGlass 2.0.0
(`dev.shayxo.liquidglass:liquidglass:2.0.0`, Apache 2.0, Maven Central), que exige
compileSdk 37.1 (declarado no AAR), AGP a partir de 9.3.1 e Kotlin 2.5.
O piloto isolado está no PR #5 (`spike/liquidglass/`); este documento registra a
rodada que traz a toolchain do app até lá, salto a salto, com prova de compilação.

## Saltos (cada um compilado: debug + release com lint vital + testes)

| Salto | O que mudou | Prova |
| --- | --- | --- |
| 0. Baseline | main 1.13.0 intocada: AGP 8.5.2, Kotlin 1.9.24, Gradle 8.7, compileSdk/target 34, Filament 1.74.0 | `assembleDebug` + `assembleRelease` (lint vital) OK; 143 testes OK |
| 1. Toolchain | AGP 9.5.3, Kotlin 2.5.0, Gradle 9.9.4 (compileSdk continua 34, Filament continua 1.74.0) | idem, 143 testes OK |
| 2. compileSdk | compileSdk 34 → 37.1 (targetSdk continua 34, ver abaixo), Filament ainda 1.74.0 | idem, 143 testes OK — o Filament antigo **não** travou no compileSdk novo |
| 3. Filament | Filament 1.74.0 → 1.82.0 (mesma biblioteca; o AAR novo declara minCompileSdk 37 e puxa kotlin-stdlib 2.4) | idem, 143 testes OK; uma quebra de API: `Scene.removeEntity` virou `Scene.remove` (2 usos em `Road3DView.kt`) |
| 4. LiquidGlass | `liquidglass:2.0.0` + `androidx.activity:activity:1.13.1` (para o ComposeView interno, igual ao spike) e vidro nos cartões de estado/carro | idem, 143 testes OK; permissões do APK idênticas às da 1.13.0 |

## Decisões e armadilhas

- **`android.builtInKotlin=false` + `android.newDsl=false`** (em `gradle.properties`):
  o Kotlin embutido no AGP 9.5.3 (2.2) não lê os metadados 2.5 do LiquidGlass.
  Mesmo remendo do spike do PR #5. O `kotlinOptions` virou `kotlin.compilerOptions`.
- **`android.uniquePackageNames=false`**: o AGP 9 recusa namespace repetido entre
  bibliotecas e o TFLite 2.13 (`tensorflow-lite` + `tensorflow-lite-api`, puxado pela
  Task Vision 0.4.4) usa `org.tensorflow.lite` nos dois — erro exato do manifest merger:
  "Namespace 'org.tensorflow.lite' is used in multiple modules and/or libraries".
  A decisão registrada no `CLAUDE.md` é ficar na Task Library 0.4.4 (não há equivalente
  LiteRT), então a checagem foi desligada em vez de trocar o detector.
- **targetSdk continua 34 de propósito.** Subir o target muda comportamento no Android
  novo (tela cheia, permissões, etc.) e é decisão separada, com teste no carro.
  O compileSdk 37.1 é só o que a biblioteca exige para compilar.
- **Vidro só nos cartões de estado e do carro** (painel lateral), desligável em
  Ajustes → Tela e desligado sozinho no modo economia. Vídeo, Estrada (Filament) e
  barra lateral ficam fora: o `LiquidGlassView` hospeda os filhos num `ComposeView`,
  e a superfície de vídeo/3D não pode entrar nesse hospedeiro. A base escura de carro
  continua; nenhum visual foi substituído inteiro.
- **Custo de tamanho**: o APK de distribuição local foi de ~28 MB (antes do vidro)
  para ~34 MB (Compose 1.13 + biblioteca entram mesmo com a tela em Views).
- **Nenhuma permissão nova** (conferido no APK com `aapt2 dump permissions`, lista
  idêntica à da 1.13.0), nenhuma versão/release mexida.

## O que falta antes de juntar na main

1. **Workflow do CI**: `.github/workflows/build.yml` ainda usa Gradle 8.7 e JDK 17.
   Precisa de Gradle 9.9.4 (ou 9.x compatível com o AGP 9.5.3) — o repositório não tem
   Gradle Wrapper, quem manda é o `gradle-version` do workflow. Sem isso, o primeiro
   push na main quebra o build. (Esta rodada não editou o workflow.)
2. **Teste real no carro/tablet** (checklist no corpo do PR): vídeo e lentes, Estrada
   3D com o Filament novo, OBD, bipes do ADAS e fluidez do vidro.
3. O PR #5 (spike isolado) pode ser fechado quando este entrar: o spike cumpriu o papel.

## Validação local

Sem CI de PR neste repositório (o workflow só roda em push na `main`, branches
`preview/*` e tags), a validação foi local: Gradle 9.9.4, JDK 21, SDK 37.1,
`:app:assembleDebug :app:assembleRelease :app:compileDebugUnitTestKotlin`
(o `assembleRelease` inclui o lint vital) em cada salto, e os 143 testes unitários
rodados direto pelo JUnit sobre as classes compiladas — o executor de testes do
Gradle morre nesta VM por um problema de loopback do ambiente, também na main
intocada; é o mesmo conjunto que o CI roda com `:app:testDebugUnitTest`.
