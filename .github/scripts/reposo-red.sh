#!/usr/bin/env bash
# Guion para abrir-en-emulador.sh: Nepantla Red en reposo. La app se empareja con un teléfono de mentira (ReposoEnEmuladorTest, en esta PC), se queda
# sola más de 5 minutos con la pantalla apagada y Android en Doze, y el otro la llama: tiene que contestar sin que nadie la toque.
# Lo que no prueba: que el Wi-Fi de un teléfono de verdad despierte a la CPU. El emulador nunca se duerme del todo.
source "$(dirname "$0")/apoyo-capturas.sh"
export NEPANTLA_REPOSO; NEPANTLA_REPOSO=$(mktemp -d)
chmod +x gradlew
./gradlew compileDebugUnitTestKotlin --console=plain > "$SALIDA/compila.txt" 2>&1 || { tail -40 "$SALIDA/compila.txt"; exit 1; }
adb emu redir add tcp:47815:47815
./gradlew testDebugUnitTest --tests '*ReposoEnEmuladorTest*' --console=plain > "$SALIDA/otro.txt" 2>&1 &
OTRO=$!
terminar() { echo "::error::$1"; tail -60 "$SALIDA/otro.txt"; adb logcat -d -s NepantlaRed AndroidRuntime | tail -60; exit 1; }
espera() { for _ in $(seq 1 "$2"); do [ -e "$NEPANTLA_REPOSO/$1" ] && return 0; kill -0 "$OTRO" 2> /dev/null || break; sleep 1; done; captura "sin-$1"; terminar "El otro no llegó a «$1»"; }
sostenes() { adb shell dumpsys power | grep -E "PARTIAL_WAKE_LOCK.*Nepantla:red" || true; }
aviso() { adb shell dumpsys notification --noredact | grep -oE "android.text=String \((En reposo|Esperando|Conectado con)[^)]*" | head -1; }

abrir_con ninguno false
espera enlace 300
adb shell "am start -W -a android.intent.action.VIEW -d '$(cat "$NEPANTLA_REPOSO/enlace")'" > /dev/null; sleep 3
tocar "Conectar" || terminar "Sin la pregunta del enlace"
espera conectados 60
echo "Conectados: $(aviso)"; sostenes
adb shell input keyevent KEYCODE_HOME; adb shell input keyevent KEYCODE_SLEEP
touch "$NEPANTLA_REPOSO/vete"; espera se-fue 30; sleep 5
echo "Recién solo: $(aviso)"; sostenes
[ -n "$(sostenes)" ] || terminar "Recién solo ya no sostiene la CPU"
for _ in $(seq 1 40); do sleep 10; [ -z "$(sostenes)" ] && break; done
[ -z "$(sostenes)" ] || terminar "Tras 6 minutos sigue sosteniendo la CPU"
echo "En reposo: $(aviso)"
aviso | grep -q "En reposo" || terminar "La notificación no dice que está en reposo"
adb shell dumpsys battery unplug; adb shell dumpsys deviceidle force-idle
echo "Doze: $(adb shell dumpsys deviceidle get deep)"
[ "$(adb shell dumpsys deviceidle get deep | tr -d '\r')" = IDLE ] || terminar "El emulador no entró en Doze"
sleep 60
touch "$NEPANTLA_REPOSO/vuelve"; espera volvio 60
echo "Volvió en $(cat "$NEPANTLA_REPOSO/volvio") ms. Doze: $(adb shell dumpsys deviceidle get deep)"; echo "$(aviso)"; sostenes
aviso | grep -q "Conectado con" || terminar "La app no dice que se conectó"
[ -n "$(sostenes)" ] || terminar "Conectado, y no sostiene la CPU"
touch "$NEPANTLA_REPOSO/acaba"
wait "$OTRO" || terminar "Falló la prueba del otro teléfono"
adb shell dumpsys deviceidle unforce; adb shell dumpsys battery reset
adb logcat -d -s NepantlaRed | tail -20
