#!/usr/bin/env bash
# Revisa que R8 (APK «rapida», optimizada) no haya quitado clases de Media3 que la app usa.
# Toma las clases que la app importa de androidx.media3 y las busca en usage.txt, donde R8 lista
# lo que eliminó (una clase eliminada entera aparece sola en su línea, sin sangría).
set -euo pipefail
USO="app/build/outputs/mapping/rapida/usage.txt"
MAPA="app/build/outputs/mapping/rapida/mapping.txt"
if [ ! -f "$USO" ]; then
  echo "No está $USO (¿se compiló assembleRapida con R8?)"; exit 1
fi
CLASES=$(grep -rhoE "^import androidx\.media3\.[A-Za-z0-9_.]+" app/src/main/java | sed 's/^import //' | sort -u)
FALTAN=0
{
  echo "### R8 (APK rapida): clases de Media3 que usa la app"
  echo ""
  echo "| Clase | Resultado |"
  echo "|---|---|"
} >> "${GITHUB_STEP_SUMMARY:-/dev/null}"
for c in $CLASES; do
  if grep -qxF "$c" "$USO"; then
    echo "| \`$c\` | **ELIMINADA por R8** |" >> "${GITHUB_STEP_SUMMARY:-/dev/null}"
    echo "ELIMINADA: $c"; FALTAN=1
  elif grep -qE "^$(printf '%s' "$c" | sed 's/\./\\./g') -> " "$MAPA"; then
    echo "| \`$c\` | se conserva |" >> "${GITHUB_STEP_SUMMARY:-/dev/null}"
    echo "se conserva: $c"
  else
    echo "| \`$c\` | no aparece (constante o interfaz integrada) |" >> "${GITHUB_STEP_SUMMARY:-/dev/null}"
    echo "no aparece en el mapa: $c"
  fi
done
echo "Clases de ExoPlayer en la APK rapida: $(grep -cE '^androidx\.media3\.exoplayer\.' "$MAPA" || true)"
exit $FALTAN
