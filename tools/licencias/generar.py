#!/usr/bin/env python3
"""Junta los textos de licencia que la app muestra en Acerca de > Ver licencias.

    cd motor && cargo fetch --locked && cd ..
    python3 tools/licencias/generar.py

Escribe app/src/main/assets/licencias/. Se corre al cambiar cualquier dependencia (si se olvida, falla LicenciasTest).
Lee los textos de cada paquete de Rust tal como se publicó, los de motor/terceros y, para lo que no trae su texto, los de
tools/licencias/textos (cada uno dice de dónde salió en LEEME.md). Lo de Kotlin y Android se anota a mano en INTERFAZ.
"""
import hashlib
import html
import json
import os
import re
import shutil
import subprocess
import sys

RAIZ = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
MOTOR = os.path.join(RAIZ, "motor")
TERCEROS = os.path.join(MOTOR, "terceros")
PROPIOS = os.path.join(RAIZ, "tools", "licencias", "textos")
SALIDA = os.path.join(RAIZ, "app", "src", "main", "assets", "licencias")
OBJETIVO = "aarch64-linux-android"
REPO = "https://github.com/AndrewSkarlet/Nepantla"

# Sin su texto en el paquete: (archivo de textos/, quién figura como autor)
SIN_TEXTO = {
    "dasp_frame": ("MIT.txt", "Autor según el paquete: mitchmindtree (RustAudio)."),
    "dasp_sample": ("MIT.txt", "Autor según el paquete: mitchmindtree (RustAudio)."),
    "jni": ("jni.txt", None),
    "ndk-sys": ("MIT.txt", "Autores según el paquete: The Rust Windowing contributors."),
    "rusty-chromaprint": ("chromaprint.txt", "Pasado a Rust por darksv a partir de Chromaprint, de Lukas Lalinsky. El paquete dice MIT y no trae el texto: este es el de Chromaprint."),
}
# Además de la licencia del paquete, la de aquello de lo que viene
TAMBIEN = {"ape-decoder": ("monkeys-audio.txt", "Basado en el SDK de Monkey's Audio:")}

# Nuestro y todavía sin licencia: la escoge Andrew. Va como el resto del código de Nepantla, sin fila propia. Al escogerla, se quita de aquí
PROPIO_SIN_LICENCIA = {"nepantla-cuiclatl"}

# Lo que el paquete enlaza de la biblioteca estándar de Rust en Android
DE_STD = ["cfg-if", "gimli", "hashbrown", "libc", "memchr", "rustc-demangle"]

# `modulos`: grupo de Maven, o grupo:artefacto. LicenciasTest comprueba que cubren todo lo que entra al APK
INTERFAZ = [
    ("Kotlin", "Apache-2.0", "https://github.com/JetBrains/kotlin", "Apache-2.0.txt", "Copyright JetBrains s.r.o. y colaboradores de Kotlin.", ["org.jetbrains.kotlin", "org.jetbrains:annotations"]),
    ("kotlinx: corrutinas y serialización", "Apache-2.0", "https://github.com/Kotlin/kotlinx.coroutines", "Apache-2.0.txt", "Copyright JetBrains s.r.o. y colaboradores.", ["org.jetbrains.kotlinx"]),
    ("AndroidX, Jetpack Compose y Media3", "Apache-2.0", "https://github.com/androidx/androidx", "Apache-2.0.txt", "Copyright The Android Open Source Project. Compose Multiplatform, que trae Haze: copyright JetBrains s.r.o.", ["androidx", "org.jetbrains.androidx", "org.jetbrains.compose"]),
    ("Material Components", "Apache-2.0", "https://github.com/material-components/material-components-android", "Apache-2.0.txt", "Copyright The Android Open Source Project.", ["com.google.android.material"]),
    ("Iconos de Material Design", "Apache-2.0", "https://github.com/google/material-design-icons", "Apache-2.0.txt", "Copyright Google LLC. Varios iconos de la app son de esta colección.", []),
    ("Google Sans", "OFL-1.1", "https://github.com/googlefonts/googlesans", "google-sans.txt", "Nepantla lleva una versión recortada, solo con letras latinas, griegas y cirílicas (tools/fuentes/google_sans.py).", []),
    ("Haze", "Apache-2.0", "https://github.com/chrisbanes/haze", "Apache-2.0.txt", "Copyright Chris Banes y colaboradores.", ["dev.chrisbanes.haze"]),
    ("Bouncy Castle", "MIT", "https://www.bouncycastle.org", "bouncycastle.txt", None, ["org.bouncycastle"]),
    ("Guava y Error Prone", "Apache-2.0", "https://github.com/google/guava", "Apache-2.0.txt", "Copyright The Guava Authors y The Error Prone Authors.", ["com.google.guava", "com.google.errorprone"]),
    ("JSpecify", "Apache-2.0", "https://github.com/jspecify/jspecify", "Apache-2.0.txt", "Copyright The JSpecify Authors.", ["org.jspecify"]),
    ("ZXing", "Apache-2.0", "https://github.com/zxing/zxing", "Apache-2.0.txt", "Copyright ZXing authors.", ["com.google.zxing"]),
    ("Shizuku API", "MIT", "https://github.com/RikkaApps/Shizuku-API", "shizuku.txt", None, ["dev.rikka.shizuku"]),
    ("AutoEq", "MIT", "https://github.com/jaakkopasanen/AutoEq", "autoeq.txt", "Los ajustes de «Mis audífonos», pasados a una sola lista (tools/audifonos/generar.py).", []),
]


def leer(*ruta):
    with open(os.path.join(*ruta), encoding="utf-8") as f:
        return f.read()


def cargo(*args):
    r = subprocess.run(["cargo", *args], cwd=MOTOR, capture_output=True, text=True)
    if r.returncode:
        sys.exit(r.stderr)
    return r.stdout


class Salida:
    def __init__(self):
        self.textos = {}
        self.componentes = []

    def texto(self, partes):
        t = "\n\n".join(p.replace("\r\n", "\n").replace("\f", "").strip("\n") for p in partes if p) + "\n"
        clave = hashlib.sha256(t.encode()).hexdigest()[:12] + ".txt"
        self.textos[clave] = t
        return clave

    def poner(self, grupo, nombre, licencia, codigo, partes, version=None, modulos=None):
        c = {"grupo": grupo, "nombre": nombre, "licencia": licencia, "codigo": codigo, "texto": self.texto(partes)}
        if version:
            c["version"] = version
        if modulos:
            c["modulos"] = modulos
        self.componentes.append(c)


def texto_de_crate(carpeta, licencia):
    """MIT si se puede elegir: es la que pide menos y se lleva bien con cualquier licencia que tome Nepantla."""
    hay = {f.lower(): f for f in os.listdir(carpeta) if re.match(r"(?i)(licen[cs]e|copying)", f) and os.path.isfile(os.path.join(carpeta, f))}
    orden = ["license-mit", "license-0bsd", "license", "license.txt", "license-apache"]
    for n in orden:
        if n in hay:
            # Un LICENSE corto que solo remite a los otros no es la licencia
            t = leer(carpeta, hay[n])
            if len(t) > 400:
                partes = [t]
                for base, _, archivos in os.walk(os.path.join(carpeta, "src")):
                    partes += [leer(base, a) for a in sorted(archivos) if a.startswith("LICENSE")]
                return partes
    return None


def biblioteca_estandar():
    doc = os.path.join(subprocess.run(["rustc", "--print", "sysroot"], capture_output=True, text=True).stdout.strip(), "share", "doc", "rust")
    t = html.unescape(re.sub(r"<[^>]+>", "", leer(doc, "COPYRIGHT-library.html")))
    partes = [
        "La biblioteca estándar de Rust va dentro del motor. Copyright The Rust Project Developers (https://thanks.rust-lang.org). "
        "Se puede usar con la licencia MIT o la Apache 2.0.",
        leer(PROPIOS, "MIT.txt"),
        "Tablas de Unicode, copyright 1991-2024 Unicode, Inc.:", leer(doc, "licenses", "Unicode-3.0.txt"),
        "Lleva además estas piezas:",
    ]
    vistos = set()
    for nombre, cuerpo in re.findall(r"📦 (\S+)\n(.*?)(?=📦 |\Z)", t, re.S):
        base = re.sub(r"-\d.*", "", nombre)
        m = re.search(r"LICENSE-MIT\s*\n(.*?)(?=\n\s+(?:UNLICENSE|LICENSE|COPYING|README)\S*\s*\n|\Z)", cuerpo, re.S)
        if base in DE_STD and m and (base, m.group(1)) not in vistos:
            vistos.add((base, m.group(1)))
            partes += [nombre, re.sub(r"\n\s*\n\s*\n+", "\n\n", m.group(1)).strip()]
    faltan = set(DE_STD) - {b for b, _ in vistos}
    if faltan:
        print("Sin aviso MIT en la biblioteca estándar:", ", ".join(sorted(faltan)), file=sys.stderr)
    return partes, doc


def main():
    s = Salida()
    for nombre, licencia, codigo, archivo, aviso, modulos in INTERFAZ:
        s.poner("interfaz", nombre, licencia, codigo, [aviso, leer(PROPIOS, archivo)], modulos=modulos)

    arbol = cargo("tree", "--locked", "--target", OBJETIVO, "-e", "normal,no-proc-macro", "--prefix", "none", "-f", "{p}")
    usados = {tuple(l.split()[:2]) for l in arbol.splitlines() if l.strip()}
    datos = json.loads(cargo("metadata", "--locked", "--format-version", "1", "--filter-platform", OBJETIVO))
    paquetes = [p for p in datos["packages"] if (p["name"], "v" + p["version"]) in usados and p["name"] != "nepantla_motor"]

    symphonia = next(p for p in paquetes if p["name"] == "symphonia")
    codecs = next(p for p in paquetes if p["name"] == "nepantla-codecs")
    commit = lambda p: p["source"].rsplit("#", 1)[1]
    s.poner("motor", "Symphonia", "MPL-2.0", "https://github.com/pdeljanov/Symphonia/tree/" + commit(symphonia),
            ["Copyright Philip Deljanov y los colaboradores de Symphonia. Se usa sin cambios.", leer(os.path.dirname(symphonia["manifest_path"]), "LICENSE")], symphonia["version"])
    raiz_codecs = os.path.dirname(codecs["manifest_path"])
    url_codecs = "https://github.com/AndrewSkarlet/Nepantla-Codecs/tree/" + commit(codecs)
    s.poner("motor", "Nepantla Codecs", "MPL-2.0", url_codecs, [leer(raiz_codecs, "LICENSE")], codecs["version"])
    for nombre, licencia, archivo in [("libmpcdec", "BSD-3-Clause", "Musepack.txt"), ("libspeex", "BSD-3-Clause", "Speex.txt"), ("opencore-amr", "Apache-2.0", "OpenCORE.txt")]:
        s.poner("motor", nombre, licencia, url_codecs, ["Pasado a Rust en Nepantla Codecs.", leer(raiz_codecs, "LICENSES", archivo)])
    s.poner("motor", "libsoxr", "LGPL-2.1-or-later", REPO + "/tree/{commit}/motor/terceros/soxr", [
        leer(TERCEROS, "soxr", "LICENCE").split("\nNotes\n")[0],
        "Nepantla la usa con cambios, descritos en docs/Parches-libsoxr.md. Contiene la transformada de Fourier de Takuya Ooura:",
        leer(TERCEROS, "soxr", "fft4g.c").split("*/")[0].split("Fast Fourier/")[0].replace("/* ", "", 1),
        leer(TERCEROS, "soxr", "COPYING.LGPL-2.1"),
    ], "0.1.3")
    s.poner("motor", "WavPack", "BSD-3-Clause", "https://www.wavpack.com", [leer(TERCEROS, "wavpack", "COPYING")], "5.6.0")
    s.poner("motor", "Signalsmith Stretch", "MIT", "https://github.com/Signalsmith-Audio/signalsmith-stretch",
            [leer(TERCEROS, "signalsmith", "LICENSE.txt"), "Signalsmith Linear, que usa Stretch:", leer(TERCEROS, "signalsmith", "signalsmith-linear", "LICENSE.txt")], "1.4.0")
    std, doc = biblioteca_estandar()
    s.poner("motor", "Rust", "MIT OR Apache-2.0", "https://github.com/rust-lang/rust", std)
    s.poner("motor", "LLVM: libc++, libc++abi y libunwind", "Apache-2.0 WITH LLVM-exception", "https://github.com/llvm/llvm-project",
            ["Copyright 2003-2019 University of Illinois at Urbana-Champaign y colaboradores de LLVM.", leer(doc, "licenses", "LLVM-exception.txt"), leer(PROPIOS, "Apache-2.0.txt")])

    for p in sorted(paquetes, key=lambda p: (p["name"], p["version"])):
        n = p["name"]
        if n in PROPIO_SIN_LICENCIA and not p["license"]:
            continue
        if n == "nepantla-codecs" or n.startswith("symphonia") and n != "symphonia-adapter-libopus":
            continue
        carpeta = os.path.dirname(p["manifest_path"])
        if n in SIN_TEXTO:
            archivo, aviso = SIN_TEXTO[n]
            partes = [aviso, leer(PROPIOS, archivo)]
        else:
            partes = texto_de_crate(carpeta, p["license"])
            if not partes:
                sys.exit(f"{n} {p['version']} no trae su licencia: agrégala a SIN_TEXTO")
        if n in TAMBIEN:
            archivo, aviso = TAMBIEN[n]
            partes += [aviso, leer(PROPIOS, archivo)]
        nombre = "libopus (opusic-sys)" if n == "opusic-sys" else n
        s.poner("motor" if n == "opusic-sys" else "piezas", nombre, p["license"].replace("/", " OR "), p["repository"], partes, p["version"])
        s.componentes[-1]["paquete"] = n

    shutil.rmtree(SALIDA, ignore_errors=True)
    os.makedirs(os.path.join(SALIDA, "textos"))
    for clave, t in s.textos.items():
        with open(os.path.join(SALIDA, "textos", clave), "w", encoding="utf-8", newline="\n") as f:
            f.write(t)
    with open(os.path.join(SALIDA, "indice.json"), "w", encoding="utf-8", newline="\n") as f:
        f.write("[\n" + ",\n".join(json.dumps(c, ensure_ascii=False) for c in s.componentes) + "\n]\n")
    print(len(s.componentes), "componentes,", len(s.textos), "textos,", sum(len(t.encode()) for t in s.textos.values()) // 1024, "KB")


main()
