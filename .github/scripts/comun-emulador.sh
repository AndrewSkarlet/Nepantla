# Lo que comparten los guiones de abrir-en-emulador.sh. Se usa con «source», con PAQUETE y SALIDA puestos
# Si el emulador se cae, adb espera para siempre: con tope se termina y se dice
adb() { timeout 60 adb "$@"; }
vivo() { adb get-state > /dev/null 2>&1 || { echo "::error::Se cayó el emulador (no la app)"; tail -30 "${RUNNER_TEMP:-/tmp}/emulador.txt"; exit 1; }; }
command -v ffmpeg > /dev/null || { sudo apt-get update -qq; sudo apt-get install -y -qq ffmpeg > /dev/null 2>&1; }
command -v ffmpeg > /dev/null || { echo "::error::Sin ffmpeg no hay capturas"; exit 1; }
captura() {
  vivo
  adb exec-out screencap -p > "$SALIDA/$1.png"
  ffmpeg -v error -i "$SALIDA/$1.png" -vf scale=420:-1 -q:v 5 -y "$SALIDA/$1.jpg"
  echo "INICIO_CAPTURA $1"; base64 -w 2000 "$SALIDA/$1.jpg"; echo "FIN_CAPTURA"
}
# Lo que hay en la pantalla, en $SALIDA/v.xml. Se borra antes: si uiautomator falla, el de la vez pasada diría lo que ya no está
ver() {
  rm -f "$SALIDA/v.xml"; adb shell "rm -f /sdcard/v.xml; uiautomator dump /sdcard/v.xml" > "$SALIDA/v.txt" 2>&1
  adb pull /sdcard/v.xml "$SALIDA/v.xml" > /dev/null 2>&1
}
# Toca lo que tenga ese texto o esa descripción. Con algo que se mueve sin parar, uiautomator puede no contestar: se intenta varias veces
tocar() {
  local punto=""
  for _ in 1 2 3 4 5 6 7 8; do
    ver || { sleep 1; continue; }
    punto=$(python3 - "$SALIDA/v.xml" "$1" <<'PY'
import re, sys, xml.etree.ElementTree as ET
try: raiz = ET.parse(sys.argv[1]).getroot()
except Exception: sys.exit()
for exacto in (True, False):
    for nodo in raiz.iter("node"):
        for t in (nodo.get("text", ""), nodo.get("content-desc", "")):
            if t == sys.argv[2] if exacto else sys.argv[2] in t:
                a, b, c, d = map(int, re.findall(r"\d+", nodo.get("bounds")))
                print((a + c) // 2, (b + d) // 2); sys.exit()
PY
)
    [ -n "$punto" ] && break
    sleep 2
  done
  if [ -z "$punto" ]; then
    echo "No encontré «$1». uiautomator dijo: $(cat "$SALIDA/v.txt"). Había: $(grep -oE '(text|content-desc)="[^"]+"' "$SALIDA/v.xml" 2> /dev/null | cut -d'"' -f2 | tr '\n' '|')"
    captura "no-encontre-$RANDOM"; return 1; fi
  # shellcheck disable=SC2086
  adb shell input tap $punto; sleep 3
}
# Cómo ve Android la sesión de música
sesion() { adb shell dumpsys media_session | grep -A 25 "package=$PAQUETE" | grep -m 2 -E "state=PlaybackState|description=" | cut -c 1-170; }
