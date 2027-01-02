#!/bin/bash
# Monta atras.apk, um app mínimo que fica atrás do DashLive na parte "defeito", com duas telas transparentes: Fica e
# Fecha (se fecha assim que volta a aparecer). Com uma tela transparente ou um diálogo atrás do app, o Android gira a
# tela no meio da abertura da janela flutuante, em vez de esperar. Uso: atras.sh <saída.apk>
set -e
OUT=$(realpath -m "$1"); SDK=$ANDROID_HOME; BT=$(ls -d "$SDK"/build-tools/* | sort -V | tail -1); JAR=$(ls "$SDK"/platforms/*/android.jar | sort -V | tail -1)
cd "$(mktemp -d)"
cat > AndroidManifest.xml <<'XML'
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="teste.atras" android:versionCode="1" android:versionName="1">
  <uses-sdk android:minSdkVersion="26" android:targetSdkVersion="34"/>
  <application android:label="Atras" android:hasCode="true">
    <activity android:name=".Fica" android:exported="true" android:theme="@android:style/Theme.Translucent.NoTitleBar"/>
    <activity android:name=".Fecha" android:exported="true" android:theme="@android:style/Theme.Translucent.NoTitleBar"/>
  </application>
</manifest>
XML
mkdir -p src/teste/atras
cat > src/teste/atras/Fica.java <<'JAVA'
package teste.atras;
public class Fica extends android.app.Activity {
    @Override protected void onStart() {
        super.onStart();
        android.util.Log.i("Atras", "apareceu");
    }
}
JAVA
cat > src/teste/atras/Fecha.java <<'JAVA'
package teste.atras;
public class Fecha extends android.app.Activity {
    @Override protected void onCreate(android.os.Bundle saved) {
        super.onCreate(saved);
        android.util.Log.i("Atras", saved == null ? "abriu" : "refeito: fecha");
        if (saved != null) finish();
    }
    @Override protected void onRestart() {
        super.onRestart();
        android.util.Log.i("Atras", "voltou: fecha");
        finish();
    }
}
JAVA
javac --release 11 -classpath "$JAR" -d classes src/teste/atras/*.java
"$BT/d8" --lib "$JAR" --min-api 26 --output . classes/teste/atras/*.class
"$BT/aapt2" link -o base.apk -I "$JAR" --manifest AndroidManifest.xml
python3 -c "import zipfile; zipfile.ZipFile('base.apk','a',zipfile.ZIP_DEFLATED).write('classes.dex')"
"$BT/zipalign" -f 4 base.apk "$OUT"
[ -f chave ] || keytool -genkeypair -keystore chave -storepass android -keypass android -alias k -keyalg RSA -keysize 2048 -validity 1000 -dname "CN=Teste" 2>/dev/null
"$BT/apksigner" sign --ks chave --ks-pass pass:android "$OUT"
"$BT/apksigner" verify "$OUT" && ls -l "$OUT"
