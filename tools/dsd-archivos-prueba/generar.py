#!/usr/bin/env python3
"""Genera archivos DSD de prueba (válidos, cortados y hostiles) a partir de un DSF o DFF pequeño.

Uso:
    python3 generar.py ENTRADA.dsf|ENTRADA.dff [-o carpeta]
    python3 generar.py --sintetico [-o carpeta]     # sin archivo: 3 s de 1 kHz a DSD64

Solo la biblioteca estándar de Python 3. Ver README.md: qué debe pasar con cada archivo.
"""

import argparse
import math
import os
import struct
import sys

SILENCIO = 0x69  # 01101001 (MSB primero): media cero
INVERTIR = bytes(int(f"{b:08b}"[::-1], 2) for b in range(256))  # orden de bits de un byte


# ---------- Lectura: cada canal como bytes en el tiempo, MSB primero ----------

def leer_dsf(datos):
    if datos[:4] != b"DSD ":
        raise ValueError("no es DSF")
    tam_dsd = struct.unpack_from("<Q", datos, 4)[0]
    fmt = tam_dsd
    if datos[fmt:fmt + 4] != b"fmt ":
        raise ValueError("DSF sin bloque fmt")
    tam_fmt = struct.unpack_from("<Q", datos, fmt + 4)[0]
    (_ver, formato, _tipo, canales, frecuencia, bits, muestras, bloque) = struct.unpack_from("<IIIIIIQI", datos, fmt + 12)
    if formato != 0 or bits != 1:
        raise ValueError("DSF que no es DSD crudo de 1 bit LSB primero")
    data = fmt + tam_fmt
    if datos[data:data + 4] != b"data":
        raise ValueError("DSF sin bloque data")
    inicio = data + 12
    por_canal = muestras // 8
    salida = [bytearray() for _ in range(canales)]
    grupo = 0
    while len(salida[0]) < por_canal:
        base = inicio + grupo * bloque * canales
        if base >= len(datos):
            break
        for c in range(canales):
            trozo = datos[base + c * bloque: base + (c + 1) * bloque]
            salida[c] += trozo
        grupo += 1
    return frecuencia, [bytes(c[:por_canal]).translate(INVERTIR) for c in salida]


def leer_dff(datos):
    if datos[:4] != b"FRM8" or datos[12:16] != b"DSD ":
        raise ValueError("no es DSDIFF")
    fin = 12 + struct.unpack_from(">Q", datos, 4)[0]
    pos, frecuencia, canales, crudos = 16, 0, 0, None
    for _ in range(256):
        if pos + 12 > min(fin, len(datos)):
            break
        ident = datos[pos:pos + 4]
        tam = struct.unpack_from(">Q", datos, pos + 4)[0]
        contenido = pos + 12
        if ident == b"PROP":
            p = contenido + 4
            while p + 12 <= contenido + tam:
                sid = datos[p:p + 4]
                stam = struct.unpack_from(">Q", datos, p + 4)[0]
                if sid == b"FS  ":
                    frecuencia = struct.unpack_from(">I", datos, p + 12)[0]
                elif sid == b"CHNL":
                    canales = struct.unpack_from(">H", datos, p + 12)[0]
                elif sid == b"CMPR" and datos[p + 12:p + 16] != b"DSD ":
                    raise ValueError("DSDIFF comprimido (DST)")
                p += 12 + stam + (stam & 1)
        elif ident == b"DSD ":
            crudos = datos[contenido:contenido + tam]
        pos = contenido + tam + (tam & 1)
    if not (frecuencia and canales and crudos):
        raise ValueError("DSDIFF sin frecuencia, canales o datos")
    n = len(crudos) // canales
    return frecuencia, [bytes(crudos[c:n * canales:canales]) for c in range(canales)]


def sintetico(segundos=3.0, frecuencia=2_822_400, hz=1000.0, amplitud=0.4):
    """Tono por un modulador sigma-delta de 2.º orden (solo para tener con qué probar)."""
    n = int(frecuencia * segundos) // 8 * 8
    a = b = 0.0
    y = 1.0
    bits = bytearray(n // 8)
    w = 2 * math.pi * hz / frecuencia
    for i in range(n):
        a += amplitud * math.sin(w * i) - y
        b += a - y
        y = 1.0 if b >= 0 else -1.0
        if y > 0:
            bits[i >> 3] |= 0x80 >> (i & 7)
    return frecuencia, [bytes(bits), bytes(bits)]


# ---------- Escritura ----------

def escribir_dsf(frecuencia, canales, bloque=4096, cambios=None):
    """DSF con los canales (MSB primero en el tiempo). `cambios`: {campo: valor} en la cabecera."""
    cambios = cambios or {}
    por_canal = len(canales[0])
    grupos = -(-por_canal // bloque)
    data = bytearray()
    for g in range(grupos):
        for c in canales:
            trozo = c[g * bloque:(g + 1) * bloque].translate(INVERTIR)
            data += trozo + bytes(bloque - len(trozo))  # relleno con ceros (como el estándar)
    v = bytearray()
    total = 28 + 52 + 12 + len(data)
    v += b"DSD " + struct.pack("<QQQ", 28, total, 0)
    tam_fmt = cambios.get("tam_fmt", 52)
    v += b"fmt " + struct.pack("<Q", tam_fmt)
    v += struct.pack("<IIIIII", 1, 0, 2, cambios.get("canales", len(canales)), frecuencia, 1)
    v += struct.pack("<Q", cambios.get("muestras", por_canal * 8))
    v += struct.pack("<II", cambios.get("bloque", bloque), 0)
    v += b"data" + struct.pack("<Q", cambios.get("tam_data", 12 + len(data)))
    v += data
    return bytes(v)


def bloque_dff(ident, tam, contenido=b""):
    return ident + struct.pack(">Q", tam) + contenido


def prop_dff(frecuencia, canales, tam_fs=4, extra=b""):
    p = b"SND " + bloque_dff(b"FS  ", tam_fs, struct.pack(">I", frecuencia))
    chnl = struct.pack(">H", canales) + b"C   " * canales
    p += bloque_dff(b"CHNL", len(chnl), chnl)
    cmpr = b"DSD " + bytes([14]) + b"not compressed" + b"\0"
    p += bloque_dff(b"CMPR", len(cmpr), cmpr)
    return p + extra


def escribir_dff(frecuencia, canales, prop=None, antes=b"", tam_datos=None, tam_frm=None):
    n = len(canales[0])
    datos = bytearray(n * len(canales))
    for c, b in enumerate(canales):
        datos[c::len(canales)] = b
    prop = prop if prop is not None else prop_dff(frecuencia, len(canales))
    cuerpo = bloque_dff(b"FVER", 4, struct.pack(">I", 0x01050000))
    cuerpo += bloque_dff(b"PROP", len(prop), prop) + antes
    cuerpo += bloque_dff(b"DSD ", len(datos) if tam_datos is None else tam_datos, bytes(datos))
    return b"FRM8" + struct.pack(">Q", 4 + len(cuerpo) if tam_frm is None else tam_frm) + b"DSD " + cuerpo


# ---------- Los archivos ----------

def generar(frecuencia, canales, carpeta):
    os.makedirs(carpeta, exist_ok=True)
    M = 2 ** 64 - 1
    corto = [c[:4096] for c in canales]  # lo justo para los hostiles
    dsf = escribir_dsf(frecuencia, canales)
    dff = escribir_dff(frecuencia, canales)
    # Con un ID3 después del audio, como lo dejan los etiquetadores (vacío: solo importa que esté)
    id3 = bloque_dff(b"ID3 ", 64, bytes(64))
    dff_etiquetas = b"FRM8" + struct.pack(">Q", len(dff) - 12 + len(id3)) + dff[12:] + id3
    muchos = b"".join(bloque_dff(b"XTRA", 0) for _ in range(300))
    archivos = {
        # Válidos y cortados (con tu audio)
        "valido.dsf": dsf,
        "valido.dff": dff,
        "cortado_50.dsf": dsf[:len(dsf) // 2],
        "cortado_50.dff": dff[:len(dff) // 2],
        "cortado_50_con_etiquetas.dff": dff_etiquetas[:len(dff_etiquetas) // 2],
        # DSF hostiles
        "hostil_dsf_01_cabecera_truncada.dsf": dsf[:60],
        "hostil_dsf_02_tam_fmt_desborda.dsf": escribir_dsf(frecuencia, corto, cambios={"tam_fmt": M - 10}),
        "hostil_dsf_03_muestras_desbordan.dsf": escribir_dsf(frecuencia, corto, cambios={"muestras": M}),
        "hostil_dsf_04_bloque_cero.dsf": escribir_dsf(frecuencia, corto, cambios={"bloque": 0}),
        "hostil_dsf_05_cero_canales.dsf": escribir_dsf(frecuencia, corto, cambios={"canales": 0}),
        "hostil_dsf_06_nueve_canales.dsf": escribir_dsf(frecuencia, corto, cambios={"canales": 9}),
        "hostil_dsf_07_bloque_512mb_8_canales.dsf": escribir_dsf(frecuencia, corto, cambios={"canales": 8, "bloque": 512 << 20}),
        "hostil_dsf_08_data_mas_corto_que_lo_declarado.dsf": escribir_dsf(frecuencia, corto, cambios={"tam_data": 112}),
        # DFF hostiles
        "hostil_dff_01_cabecera_truncada.dff": dff[:40],
        "hostil_dff_02_frm8_desborda.dff": escribir_dff(frecuencia, corto, tam_frm=M),
        "hostil_dff_03_bloque_u64max_menos_11.dff": (escribir_dff(frecuencia, corto, antes=bloque_dff(b"XTRA", M - 11)) + bytes(1024))[:1024],
        "hostil_dff_04_datos_longitud_cero.dff": escribir_dff(frecuencia, [b"", b""]),
        "hostil_dff_05_cero_canales.dff": escribir_dff(frecuencia, corto, prop=prop_dff(frecuencia, 0)),
        "hostil_dff_06_nueve_canales.dff": escribir_dff(frecuencia, [corto[0]] * 9),
        "hostil_dff_07_datos_mas_largos_que_frm8.dff": escribir_dff(frecuencia, corto, tam_datos=1 << 40),
        "hostil_dff_08_mas_de_256_bloques.dff": escribir_dff(frecuencia, corto, antes=muchos),
        "hostil_dff_09_mas_de_256_bloques_en_prop.dff": escribir_dff(frecuencia, corto, prop=prop_dff(frecuencia, 2, extra=muchos)),
        "hostil_dff_10_ciclo_de_prop.dff": escribir_dff(frecuencia, corto, prop=prop_dff(frecuencia, 2, extra=bloque_dff(b"XTRA", M - 11))),
        "hostil_dff_11_fs_longitud_cero.dff": escribir_dff(frecuencia, corto, prop=prop_dff(frecuencia, 2, tam_fs=0)),
    }
    for nombre, bytes_ in archivos.items():
        with open(os.path.join(carpeta, nombre), "wb") as f:
            f.write(bytes_)
    return archivos


def main():
    a = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    a.add_argument("entrada", nargs="?", help="DSF o DFF pequeño (unos segundos)")
    a.add_argument("--sintetico", action="store_true", help="sin archivo: 3 s de 1 kHz a DSD64")
    a.add_argument("-o", "--salida", default="dsd-prueba", help="carpeta de salida (predeterminada: dsd-prueba)")
    args = a.parse_args()
    if args.sintetico:
        frecuencia, canales = sintetico()
    elif args.entrada:
        with open(args.entrada, "rb") as f:
            datos = f.read()
        frecuencia, canales = leer_dff(datos) if datos[:4] == b"FRM8" else leer_dsf(datos)
    else:
        a.error("falta ENTRADA (o --sintetico)")
    if len(canales[0]) < 4096:
        sys.exit("El archivo es demasiado corto (hacen falta al menos 4096 bytes por canal)")
    archivos = generar(frecuencia, canales, args.salida)
    segundos = len(canales[0]) * 8 / frecuencia
    print(f"{len(archivos)} archivos en {args.salida}/ ({len(canales)} canales, {frecuencia} Hz, {segundos:.1f} s)")
    for nombre, b in archivos.items():
        print(f"  {nombre:<52} {len(b):>10} bytes")


if __name__ == "__main__":
    main()
