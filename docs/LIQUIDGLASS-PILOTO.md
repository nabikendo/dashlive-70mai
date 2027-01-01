# Piloto LiquidGlass 2.0 no DashLive — análise e spike isolado

Data: 2027-01-01. Biblioteca: [shayann07/liquidglass](https://github.com/shayann07/liquidglass),
Apache-2.0, `dev.shayxo.liquidglass:liquidglass:2.0.0` no Maven Central.
Base conferida: `main` em 1.13.0 (padronização recém-juntada/publicada). Este piloto
não mexe em versão, release nem notas, e não adiciona permissão nenhuma.

## Resumo em palavras simples

O `LiquidGlassView` para telas Views **existe** no artefato 2.0.0 — mas ele não é
Views por dentro: ele hospeda os filhos num `ComposeView`. Ou seja, usar o vidro no
DashLive traz o Compose para dentro do APK do mesmo jeito, e exige um salto grande
de toolchain (AGP, Kotlin, compileSdk) que hoje esbarra no teto do Filament.
Forçar isso agora seria trocar a base do app inteiro por um efeito visual.

Por isso este PR entrega o parcial honesto:

1. esta análise, com o custo medido no artefato de verdade;
2. um **spike isolado** em `spike/liquidglass/` — um appzinho separado, Views puro,
   base escura de carro, com cartão e barra inferior de vidro — que **não** entra no
   `settings.gradle.kts` do DashLive, não muda o APK do app e serve para testar o
   visual e o custo no aparelho real antes de decidir.

## O que foi verificado no artefato 2.0.0 (não só na documentação)

Baixado do Maven Central e inspecionado em 2027-01-01:

- `liquidglass-android-2.0.0.aar` (1.650.814 bytes) contém
  `com/wexpa/liquidglass/LiquidGlassView.class` — a View existe mesmo.
- O `aar-metadata.properties` declara `minCompileSdk=37` e `minCompileMinorSdk=1`:
  compilar com compileSdk abaixo de 37.1 é recusado pelo AGP.
- Dependências de runtime do módulo Android (Gradle metadata):
  `kotlin-stdlib 2.5.0`, `kotlinx-coroutines-core 1.11.0` e
  `org.jetbrains.compose.runtime/foundation/ui 1.13.0`. Compose entra no APK
  mesmo usando só o `LiquidGlassView` em XML.
- O manifesto da biblioteca pede só `minSdkVersion 24` — nenhuma permissão nova.
- A fonte (`LiquidGlassView.android.kt`, no sources jar) confirma o desenho:
  é um `FrameLayout` com um `ComposeView` interno; os filhos marcados com
  `app:layout_liquidGlass="regular|clear|tabBar"` (ou `glassBackground`) são
  hospedados na composição, mantêm id/clique/foco/acessibilidade, mas
  `getChildAt`/`getChildCount` não os mostram — alcançar por `findViewById`.
  O hospedeiro precisa ser `ComponentActivity` (a `AppCompatActivity` do DashLive é).
  O vidro refrata só o que está **dentro** do `LiquidGlassView`; filho de vidro não
  deve ter fundo opaco próprio. Android 13+ (API 33): shader completo (AGSL);
  API 24–32: superfície tingida com borda, sem refração.

Os [docs de compatibilidade](https://liquidglass.shayxo.dev/compatibility) dizem o
mesmo pelo outro lado: 2.0 é construído/testado com Compose Multiplatform 1.13 e
Kotlin 2.5; app Android precisa de `compileSdk` 37.1 e AGP a partir de 9.3.1;
Kotlin 2.4 "geralmente" lê as bibliotecas Android/desktop, mas o recomendado é 2.5.

## O salto que isso exigiria no DashLive hoje

| Peça | DashLive 1.13.0 (main) | LiquidGlass 2.0.0 exige |
| --- | --- | --- |
| AGP | 8.5.2 | ≥ 9.3.1 |
| Kotlin | 1.9.24 | 2.5 (2.4 talvez leia) |
| compileSdk / targetSdk | 34 / 34 | 37.1 / (target é escolha nossa) |
| Gradle (CI) | 8.7 | 9.x (AGP 9 pede) |
| Compose no APK | nenhum (Views puro) | runtime+foundation+ui 1.13 + coroutines |
| Java do CI | 17 | 17 continua servindo |

E o teto conhecido: o comentário em `app/build.gradle.kts` registra que o Filament
1.74.0 é "a última que compila com compileSdk 34 / Kotlin 1.9 (a 1.76+ exige
Kotlin 2.4 e Android 37)". Subir a toolchain arrasta junto, no mínimo:

- Filament 1.74 → versão nova (estrada 3D é o coração do app; risco de regressão
  visual e de desempenho no tablet do carro);
- TensorFlow Lite Task Vision 0.4.4 / TFLite 2.13.0 e Media3 1.4.1: compatibilidade
  com Kotlin 2.5/AGP 9 não verificada — pode exigir subir os três também;
- targetSdk novo pode trazer exigências de comportamento (permissões, rede local
  etc.) mesmo mantendo o target em 34 por um tempo — compileSdk 37.1 com target 34
  é permitido, mas é uma combinação pouco exercitada;
- o workflow de CI (Gradle 8.7, Java 17) teria que subir junto, e ele só roda em
  push na `main`/tags — o salto só seria provado no CI depois de juntar.

Nada disso é impossível — Synand/EducLib/SGE já vivem em AGP 9/Kotlin 2.5/compileSdk
37 — mas no DashLive é uma rodada própria de migração, com teste no carro, e não um
piloto visual. O ganho (vidro refratando a estrada atrás da barra) não paga esse
risco sozinho hoje.

## O spike isolado (`spike/liquidglass/`)

Projeto Gradle separado, fora do `settings.gradle.kts` do DashLive:

- uma tela só, Views puro (XML), base escura de carro com estrada simulada atrás;
- cartão de vidro `regular` no topo e barra inferior `tabBar` interativa, com
  botões clicáveis dentro do vidro (prova que clique/id sobrevivem à hospedagem);
- botão "Vidro: regular/clear" alterna a `clarity` para comparar leitura no carro;
- `applicationId` próprio (`com.dashlive.liquidglassspike`): instala ao lado do
  DashLive, sem substituir nada; nenhuma permissão;
- toolchain do spike: AGP 9.5.3, Kotlin 2.5.0, compileSdk 37.1, minSdk 26,
  targetSdk 36 — exatamente o salto que o app teria que dar, contido no spike.

Para compilar (JDK 21 e SDK com plataforma 37.1):

```sh
cd spike/liquidglass
gradle :app:assembleDebug
# APK em app/build/outputs/apk/debug/app-debug.apk
```

O workflow do DashLive não roda em PR e não conhece o spike: ele não é compilado
no CI nem entra em release nenhuma. A validação é local + aparelho real.

Validação local feita em 2027-01-01: `gradle :app:assembleDebug` **passou**
(Gradle 9.9.4, JDK 21, AGP 9.5.3, Kotlin 2.5.0, compileSdk 37.1), gerando um APK
de depuração de 11 MB — esse tamanho é o custo de Compose 1.13 + biblioteca numa
tela só, e é um número para olhar antes de pensar em pôr no app. O APK confirma
`minSdk 26`, `targetSdk 36` e nenhuma permissão de usuário (só a permissão de
assinatura automática do AndroidX). Uma armadilha encontrada no caminho: o Kotlin
embutido no AGP 9.5.3 é 2.2 e **não lê** os metadados 2.5 da biblioteca — foi
preciso `android.builtInKotlin=false` + `android.newDsl=false` e o plugin Kotlin
2.5.0 explícito (está no `gradle.properties` do spike). Ou seja: nem "só subir o
AGP" basta; a combinação AGP/Kotlin precisa ser montada com cuidado.

## Limites honestos

- O spike prova compilação e o desenho da API; **não** prova desempenho no tablet
  do carro, nem o vidro sobre vídeo RTSP/Filament de verdade (aqui o fundo é um
  desenho estático). Shader em GPU fraca pode custar FPS — os docs da biblioteca
  citam 14–17 fps num tablet Mali-G57 no exemplo Flutter; no Android o custo é
  outro, mas só o aparelho real diz.
- Em API < 33 o vidro vira superfície tingida sem refração (o DashLive tem
  minSdk 26; o tablet do carro precisa ser conferido).
- Como os filhos são hospedados numa composição, telas complexas do DashLive
  (vídeo, `Road3DView`, diálogos) dentro do `LiquidGlassView` são território não
  testado: o caminho seguro seria vidro só em barras/cartões sobre o conteúdo,
  com o conteúdo dentro do mesmo `LiquidGlassView` para refratar.
- Licença Apache-2.0: compatível com o DashLive (MIT hoje); manter o aviso de
  licença se um dia entrar no app.

## Recomendação

1. Nabi instala o APK do spike no tablet/celular e julga o visual e a fluidez
   (checklist no PR). Se o vidro não impressionar no aparelho real, o assunto morre
   aqui, sem custo para o app.
2. Se impressionar, a entrada no DashLive vira uma rodada própria de migração de
   toolchain (AGP 9/Kotlin 2.5/compileSdk 37.1/Filament novo), com o vidro entrando
   só na barra/cartões — nunca no meio de outra rodada.
3. Alternativa sem salto, se o desejo for só "vidro" na barra: efeito próprio em
   Views (fundo translúcido + borda + blur via `RenderEffect` na API 31+), sem
   Compose e sem trocar a base — visual mais simples, custo quase zero. Dá para
   comparar com o spike lado a lado.
