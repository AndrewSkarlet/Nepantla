#!/usr/bin/env bash
# Calcula el nombre de la APK y lo deja en NOMBRE_APK (GITHUB_ENV).
# Entradas (variables de entorno): EVENTO, RAMA_REF, RAMA_PR, TITULO_PR, NUMERO_PR.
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
