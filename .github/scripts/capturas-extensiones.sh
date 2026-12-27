#!/usr/bin/env bash
# Guion para abrir-en-emulador.sh: una extensión de prueba empieza apagada, se activa viendo su firma y sus permisos, y si otra ocupa su lugar
# con distinta firma, Nepantla vuelve a preguntar.
set -uo pipefail
PAQUETE=com.project.nepantla
SALIDA="${SALIDA:-${RUNNER_TEMP:-/tmp}/capturas}"; mkdir -p "$SALIDA"
source "$(dirname "$0")/comun-emulador.sh"
T=$(mktemp -d)
HERRAMIENTAS=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1); PLATAFORMA=$(ls -d "$ANDROID_HOME"/platforms/android-* | sort -V | tail -1)
fallo() { echo "::error::$1"; captura "fallo"; exit 1; }
hay() { ver; grep -q "$1" "$SALIDA/v.xml"; }

# Una app sin código: su pantalla es la vacía de Android. Se firma con dos llaves hechas aquí, que se tiran al terminar
mkdir -p "$T/res/values"
echo '<resources><string name="detalle">Una extensión que no hace nada</string></resources>' > "$T/res/values/textos.xml"
cat > "$T/AndroidManifest.xml" <<'X'
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="org.ejemplo.extension">
  <uses-sdk android:minSdkVersion="26" android:targetSdkVersion="34" />
  <uses-permission android:name="android.permission.INTERNET" />
  <uses-permission android:name="android.permission.READ_MEDIA_AUDIO" />
  <uses-permission android:name="android.permission.REQUEST_INSTALL_PACKAGES" />
  <application android:hasCode="false" android:label="Extensión de prueba">
    <activity android:name="android.app.Activity" android:exported="true" android:description="@string/detalle">
      <intent-filter><action android:name="com.project.nepantla.EXTENSION" /><category android:name="android.intent.category.DEFAULT" /></intent-filter>
    </activity>
  </application>
</manifest>
X
"$HERRAMIENTAS/aapt2" compile --dir "$T/res" -o "$T/res.zip" && "$HERRAMIENTAS/aapt2" link -I "$PLATAFORMA/android.jar" --manifest "$T/AndroidManifest.xml" -o "$T/base.apk" "$T/res.zip" || exit 1
for n in "Ana" "Otra persona"; do
  a="$T/${n// /}"
  keytool -genkeypair -keystore "$a.jks" -storepass prueba -keypass prueba -alias a -keyalg RSA -keysize 2048 -validity 30 -dname "CN=$n,O=Taller de prueba" 2> /dev/null
  "$HERRAMIENTAS/apksigner" sign --ks "$a.jks" --ks-pass pass:prueba --out "$a.apk" "$T/base.apk" || exit 1
done

adb install "$T/Ana.apk" || exit 1
tocar "Ajustes"; for _ in 1 2; do adb shell input swipe 540 1700 540 500 400; sleep 2; done
tocar "Visualizadores y otras apps" || exit 1
for _ in 1 2 3; do adb shell input swipe 540 1800 540 500 400; sleep 1; done
hay "Apagada. Tócala" || fallo "La extensión nueva no salió apagada"
hay "De terceros" || fallo "No dice que es de terceros"
captura "1-apagada"
tocar "Extensión de prueba"; captura "2-aviso"
hay "Ana (Taller de prueba)" || fallo "El aviso no dice quién la firmó"
tocar "Activar"; hay "Una extensión que no hace nada" || fallo "No se activó"
captura "3-activada"
tocar "Extensión de prueba"; sleep 2
adb shell dumpsys activity activities | grep -m1 -E "topResumedActivity|mResumedActivity" | tee "$T/arriba"; grep -q org.ejemplo.extension "$T/arriba" || fallo "No se abrió"
adb shell input keyevent BACK; sleep 2

# Android no deja actualizarla con otra firma: hay que quitarla antes, y es lo que se quiere notar
adb shell input keyevent HOME; sleep 1; adb uninstall org.ejemplo.extension > /dev/null; adb install "$T/Otrapersona.apk" || exit 1
adb shell am start -n "$PAQUETE/.MainActivity" > /dev/null; sleep 4
hay "la firmó alguien distinto" || fallo "No notó que cambió la firma"
captura "4-otra-firma"
tocar "Extensión de prueba"; captura "5-aviso-otra-firma"
hay "Cuidado: no la firmó" || fallo "El aviso no dice que cambió la firma"
tocar "Cancelar"; hay "la firmó alguien distinto" || fallo "Cancelar la activó"
if [ -n "$(adb logcat -d -b crash | grep -E "Process: $PAQUETE|>>> $PAQUETE")" ]; then echo "::error::La app se cerró"; adb logcat -d -b crash | tail -80; exit 1; fi
echo "Extensiones: todo bien"
