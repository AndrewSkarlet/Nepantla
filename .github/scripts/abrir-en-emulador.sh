#!/usr/bin/env bash
# Instala una APK en un emulador, la abre y revisa que siga abierta. Las pruebas unitarias no lo notan: la
# «rapida» se cerraba al iniciar y GitHub salía en verde.
# Uso: abrir-en-emulador.sh archivo.apk [guion.sh]
#   guion.sh: opcional; se corre con la app abierta (capturas, por ejemplo).
set -euo pipefail
APK="$1"; GUION="${2:-}"
PAQUETE="${PAQUETE:-com.project.nepantla}"; PANTALLA="${PANTALLA:-.MainActivity}"
# La imagen con Google APIs traduce arm64: la app solo trae el motor de arm64
IMAGEN="${IMAGEN:-system-images;android-34;google_apis;x86_64}"
export PATH="$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH"
export ANDROID_AVD_HOME="${RUNNER_TEMP:-/tmp}/avd"; mkdir -p "$ANDROID_AVD_HOME"

# Sin esto, el emulador no puede usar KVM en los servidores de GitHub
echo 'KERNEL=="kvm", GROUP="kvm", MODE="0666", OPTIONS+="static_node=kvm"' | sudo tee /etc/udev/rules.d/99-kvm4all.rules > /dev/null
sudo udevadm control --reload-rules; sudo udevadm trigger --name-match=kvm

# «yes» termina con error al cerrarse la tubería, y con pipefail pararía todo
set +o pipefail
yes 2>/dev/null | sdkmanager --install emulator platform-tools "$IMAGEN" > /dev/null
echo no | avdmanager create avd --force -n prueba -k "$IMAGEN" -d pixel_6 > /dev/null
set -o pipefail
emulator -help-gpu 2>&1 | grep -v "^INFO" | head -40 || true
# Con «swiftshader_indirect» el emulador se caía (Segmentation fault, siempre él y no la app) en el álbum sin tema al empezar una canción
emulator -avd prueba -no-window -no-audio -no-boot-anim -no-snapshot -gpu "${GPU:-swangle}" -memory 4096 > "${RUNNER_TEMP:-/tmp}/emulador.txt" 2>&1 &
trap 'adb emu kill > /dev/null 2>&1 || true' EXIT
timeout 300 adb wait-for-device shell 'while [ "$(getprop sys.boot_completed)" != 1 ]; do sleep 2; done'
echo "Emulador listo: Android $(adb shell getprop ro.build.version.release), $(adb shell getprop ro.product.cpu.abilist)"

# Con --abi: hay librerías ajenas con versión de PC, Android la instalaba con esas y el motor no aparecía
adb install -r -g --abi arm64-v8a "$APK" || adb install -r -g "$APK"
adb logcat -c
adb shell am start -W -n "$PAQUETE/$PANTALLA"
sleep 20
# Solo lo de Nepantla: en el emulador también se caen otras apps (la de Google, al arrancar)
CAIDA=$(adb logcat -d -b crash | grep -E "Process: $PAQUETE|>>> $PAQUETE" || true)
if [ -n "$CAIDA" ] || [ -z "$(adb shell pidof "$PAQUETE" || true)" ]; then
  echo "::error::La app se cerró al iniciar"
  adb logcat -d -b crash | tail -150
  adb logcat -d | grep -E "AndroidRuntime|$PAQUETE|DEBUG  " | tail -80
  exit 1
fi
# Con el motor sin cargar, la app abre igual y avisa al tocar play
adb logcat -d -s NepantlaMotor | head -20 || true
echo "La app sigue abierta a los 20 segundos"
if [ -n "$GUION" ]; then bash "$GUION"; fi
