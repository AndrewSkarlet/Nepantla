#!/usr/bin/env python3
"""Arma la lista de «Mis audífonos» del ecualizador con los resultados de AutoEq (MIT, https://github.com/jaakkopasanen/AutoEq).

    git clone --depth 1 https://github.com/jaakkopasanen/AutoEq
    python3 tools/audifonos/generar.py RUTA_DE_AUTOEQ

Escribe app/src/main/assets/audifonos.txt. Es texto porque la APK ya lo comprime. La primera línea dice de qué commit salió; siguen las
fuentes («=quien midió<TAB>dónde») y los modelos:

    Nombre del modelo
    <TAB>fuente<TAB>preamp<TAB>filtros            una por medición; la primera es la que recomienda AutoEq

Un filtro es «tipo frecuencia ganancia q»: tipo L (graves), H (agudos) o nada (campana); ganancia en décimas de dB y q en centésimas.
"""
import collections
import os
import re
import subprocess
import sys
import urllib.parse

RAIZ = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
SALIDA = os.path.join(RAIZ, "app", "src", "main", "assets", "audifonos.txt")
FILTRO = re.compile(r"^Filter \d+: ON (LSC|HSC|PK) Fc (\d+) Hz Gain (-?\d+\.\d) dB Q (\d+\.\d\d)$")
PREAMP = re.compile(r"^Preamp: (-?\d+\.\d) dB$")
TIPOS = {"LSC": "L", "HSC": "H", "PK": ""}


def entero(texto):
    return str(int(texto.replace(".", "")) if not texto.startswith("-") else -int(texto[1:].replace(".", "")))


def main():
    autoeq = os.path.abspath(sys.argv[1])
    resultados = os.path.join(autoeq, "results")
    with open(os.path.join(resultados, "README.md"), encoding="utf-8") as f:
        recomendados = {urllib.parse.unquote(r) for r in re.findall(r"^- \[.*?\]\(\./(.*)\)$", f.read(), re.M)}
    modelos, raros = collections.defaultdict(list), []
    for base, _, archivos in os.walk(resultados):
        for a in archivos:
            if not a.endswith(" ParametricEQ.txt"):
                continue
            ruta = os.path.relpath(base, resultados).replace(os.sep, "/")
            fuente, donde, modelo = ruta.split("/")
            with open(os.path.join(base, a), encoding="utf-8") as f:
                lineas = [l.strip() for l in f if l.strip()]
            preamp = PREAMP.match(lineas[0])
            filtros = [FILTRO.match(l) for l in lineas[1:]]
            if not preamp or not filtros or not all(filtros) or len(filtros) > 16 or "\t" in modelo:
                raros.append(ruta)
                continue
            texto = ";".join(f"{TIPOS[t]}{hz} {entero(g)} {entero(q)}" for t, hz, g, q in (m.groups() for m in filtros))
            modelos[modelo].append((ruta not in recomendados, fuente, donde, entero(preamp[1]), texto))
    fuentes = collections.Counter((m[1], m[2]) for l in modelos.values() for m in l)
    numero = {f: i for i, (f, _) in enumerate(sorted(fuentes.items(), key=lambda x: (-x[1], x[0])))}
    commit = subprocess.run(["git", "-C", autoeq, "rev-parse", "HEAD"], capture_output=True, text=True, check=True).stdout.strip()
    with open(SALIDA, "w", encoding="utf-8", newline="\n") as f:
        f.write(f"AutoEq {commit}\n")
        for fuente, donde in numero:
            f.write(f"={fuente}\t{donde}\n")
        for modelo in sorted(modelos, key=lambda m: (m.casefold(), m)):
            f.write(f"{modelo}\n")
            for _, fuente, donde, preamp, texto in sorted(modelos[modelo]):
                f.write(f"\t{numero[fuente, donde]}\t{preamp}\t{texto}\n")
    print(f"{len(modelos)} modelos, {sum(map(len, modelos.values()))} mediciones, {len(numero)} fuentes. Sin entender: {len(raros)} {raros[:5]}")


main()
