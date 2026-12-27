#!/usr/bin/env python3
"""Recorta Google Sans para la app: app/src/main/res/font/google_sans.ttf

    pip install fonttools
    python3 tools/fuentes/google_sans.py "GoogleSans[GRAD,opsz,wght].ttf"

La original es la de Google Fonts (https://github.com/google/fonts/tree/main/ofl/googlesans), con licencia OFL 1.1 y sin
nombre reservado, así que se puede recortar y conservar el nombre. Entera pesa 5 MB. Aquí quedan las letras latinas (también las
del vietnamita), griegas y cirílicas, con los grosores de 400 a 700; lo demás lo dibuja la fuente del teléfono.
"""
import hashlib
import os
import sys

from fontTools import subset
from fontTools.ttLib import TTFont
from fontTools.varLib import instancer

ORIGINAL = "d0a87d835a944b8b40d0e82a5651bb59ab97b936a2aeed5946eb57e7b2a3a90a"
SALIDA = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "app", "src", "main", "res", "font", "google_sans.ttf")
LETRAS = [(0x20, 0x7E), (0xA0, 0x52F), (0x1C80, 0x1C8F), (0x1E00, 0x1FFF), (0x2000, 0x20CF), (0x2100, 0x22FF), (0x25A0, 0x25FF), (0x2C60, 0x2C7F), (0x2DE0, 0x2DFF), (0xA640, 0xA69F), (0xA720, 0xA7FF), (0xFB00, 0xFB06), (0xFFFD, 0xFFFD)]

datos = open(sys.argv[1], "rb").read()
if hashlib.sha256(datos).hexdigest() != ORIGINAL:
    print("Aviso: no es la misma versión con la que se hizo la de la app")
f = TTFont(sys.argv[1], recalcTimestamp=False)
# La licencia es de las letras, no de la marca: escribir «Google_logo» dibujaría el logo de Google. Se quitan esas uniones
for busqueda in f["GSUB"].table.LookupList.Lookup:
    for t in busqueda.SubTable:
        t = getattr(t, "ExtSubTable", t)
        if hasattr(t, "ligatures"):
            quedan = {k: [x for x in v if "logo" not in x.LigGlyph] for k, v in t.ligatures.items()}
            t.ligatures = {k: v for k, v in quedan.items() if v}
o = subset.Options()
# Las de siempre (unir, acentos, distancia entre letras) y los números del mismo ancho, para los tiempos
o.layout_features += ["tnum", "lnum"]
o.name_IDs = ["*"]
o.notdef_outline = True
o.hinting = False  # Android no lo usa
o.recalc_timestamp = False
s = subset.Subsetter(o)
s.populate(unicodes=[c for a, b in LETRAS for c in range(a, b + 1)])
s.subset(f)
assert not [g for g in f.getGlyphOrder() if "logo" in g.lower()], "Trae el logo de Google"
# 18 es el tamaño óptico que Google Fonts pone por defecto
f = instancer.instantiateVariableFont(f, {"GRAD": 0, "opsz": 18})
f.save(SALIDA)
print(os.path.getsize(SALIDA) // 1024, "KB,", len(f.getBestCmap()), "caracteres,", [(a.axisTag, a.minValue, a.maxValue) for a in f["fvar"].axes])
