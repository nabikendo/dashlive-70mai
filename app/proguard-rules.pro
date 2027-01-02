# O R8 tira do APK o código das bibliotecas que o app não usa. Só vale para o APK final (release).

# Os nomes ficam como no código: ele é aberto, e um erro no aparelho sai legível no logcat.
-dontobfuscate

# Os motores 3D e de detecção são nativos (.so) e procuram as classes Java pelo nome: o R8 não enxerga esse uso.
-keep class com.google.android.filament.** { *; }
-keep class org.tensorflow.lite.** { *; }

# Anotação que só existe na compilação do TensorFlow.
-dontwarn com.google.auto.value.**
