#!/usr/bin/env bash
# Calcula el nombre de la APK y lo deja en NOMBRE_APK (GITHUB_ENV).
# Entradas (variables de entorno): EVENTO, RAMA_REF, RAMA_PR, TITULO_PR, NUMERO_PR.
# Con PRODUCTO=sonda nombra la APK de Nepantla Sonda y la deja en NOMBRE_APK_SONDA.
set -euo pipefail

limpiar() {
  # ": " → " - ", sin caracteres que GitHub no acepta, sin el "Nepantla " inicial repetido
  sed -e 's/: / - /g' -e 's/[":<>|*?\\/]//g' -e 's/^Nepantla //' | tr -d '\r\n'
}
rama_legible() {
  # "motor/0.13.0" → "Motor 0.13.0"
  local r="${1//\// }"
  echo "${r^}"
}

TITULO=$(git log -1 --format=%s)
CUERPO=$(git log -1 --format=%b | sed '/^\s*$/d' | head -1)

# ---------- Nepantla Sonda ----------
# "Nepantla Sonda 0.1.0 #6: Pruebas AAudio y AudioTrack" → "Nepantla Sonda 0.1.0 #6 - Pruebas AAudio y AudioTrack".
# La rama va al final entre paréntesis solo si no es sonda/*: "… (Rama Main)", "… (Rama Motor 0.13.0)".
if [[ "${PRODUCTO:-app}" == "sonda" ]]; then
  VERSION_SONDA=$(sed -n 's/^val versionSonda = "\([^"]*\)".*/\1/p' sonda/build.gradle.kts | head -1)
  base_sonda() {
    # Un título que ya es de la Sonda se usa tal cual; otro lleva delante "Nepantla Sonda <versión> - "
    if [[ "$1" == "Nepantla Sonda "* ]]; then
      printf '%s' "$1" | sed -e 's/: / - /g' -e 's/[":<>|*?\\/]//g' | tr -d '\r\n'
    else
      echo "Nepantla Sonda ${VERSION_SONDA} - $(printf '%s' "$1" | limpiar)"
    fi
  }
  if [[ "${EVENTO:-}" == "pull_request" ]]; then
    NOMBRE="$(base_sonda "$TITULO_PR") (PR #${NUMERO_PR}"
    [[ "${RAMA_PR:-}" == sonda/* ]] || NOMBRE="$NOMBRE, Rama $(rama_legible "$RAMA_PR")"
    NOMBRE="$NOMBRE)"
  elif [[ "${RAMA_REF:-}" == "main" ]]; then
    if [[ "$TITULO" =~ ^Merge\ pull\ request\ \#[0-9]+\ from\ [^/]+/(.+)$ ]]; then
      NOMBRE="$(base_sonda "${CUERPO:-$TITULO}") (Rama Main)"
    else
      NOMBRE="$(base_sonda "$TITULO") (Rama Main)"
    fi
  else
    NOMBRE=$(base_sonda "$TITULO")
    [[ "${RAMA_REF:-}" == sonda/* ]] || NOMBRE="$NOMBRE (Rama $(rama_legible "${RAMA_REF:-desconocida}"))"
  fi
  NOMBRE="${NOMBRE:0:120}"
  NOMBRE="${NOMBRE%% }"
  echo "NOMBRE_APK_SONDA=$NOMBRE" >> "${GITHUB_ENV:-/dev/stdout}"
  echo "APK de la Sonda: $NOMBRE"
  exit 0
fi

if [[ "${EVENTO:-}" == "pull_request" ]]; then
  NOMBRE="Nepantla PR #${NUMERO_PR} $(rama_legible "$RAMA_PR") - $(printf '%s' "$TITULO_PR" | limpiar)"
elif [[ "${RAMA_REF:-}" == "main" ]]; then
  if [[ "$TITULO" =~ ^Merge\ pull\ request\ \#[0-9]+\ from\ [^/]+/(.+)$ ]]; then
    RAMA="${BASH_REMATCH[1]}"
    DESC=$(printf '%s' "${CUERPO:-$TITULO}" | limpiar)
    NOMBRE="Nepantla Rama Main - $(rama_legible "$RAMA") - $DESC"
  else
    NOMBRE="Nepantla Rama Main - $(printf '%s' "$TITULO" | limpiar)"
  fi
else
  NOMBRE="Nepantla Rama $(rama_legible "${RAMA_REF:-desconocida}") - $(printf '%s' "$TITULO" | limpiar)"
fi

# Límite razonable de largo
NOMBRE="${NOMBRE:0:120}"
NOMBRE="${NOMBRE%% }"
echo "NOMBRE_APK=$NOMBRE" >> "${GITHUB_ENV:-/dev/stdout}"
echo "APK: $NOMBRE"
