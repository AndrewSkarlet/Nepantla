"""Título, artista y portada dentro de un M4A, sin tocar el sonido.

Se agrega una caja `udta` al final de `moov` (ISO/IEC 14496-12, y las cajas `ilst` que usa iTunes). Si `moov` va antes que el sonido, todo lo de
atrás se corre, y las tablas que dicen dónde está cada trozo se corrigen.
"""
import os
import shutil
import struct

_DENTRO = {b'moov', b'trak', b'mdia', b'minf', b'stbl'}


def _cajas(d, i, fin):
    while i + 8 <= fin:
        tam, tipo = struct.unpack_from('>I4s', d, i)
        cabeza = 8
        if tam == 1:
            tam, cabeza = struct.unpack_from('>Q', d, i + 8)[0], 16
        elif tam == 0:
            tam = fin - i
        if tam < cabeza or i + tam > fin:
            raise ValueError('MP4 dañado')
        yield tipo, i, i + cabeza, i + tam
        i += tam


def _caja(tipo, contenido):
    return struct.pack('>I4s', len(contenido) + 8, tipo) + contenido


def _udta(etiquetas, portada):
    def dato(tipo, clase, contenido):
        return _caja(tipo, _caja(b'data', struct.pack('>II', clase, 0) + contenido))
    ilst = b''.join(dato(t, 1, etiquetas[k].encode()) for t, k in ((b'\xa9nam', 'title'), (b'\xa9ART', 'artist'), (b'\xa9alb', 'album'), (b'\xa9day', 'date')) if etiquetas.get(k))
    if portada:
        ilst += dato(b'covr', 13, portada)
    hdlr = _caja(b'hdlr', struct.pack('>II4s4s', 0, 0, b'mdir', b'appl') + bytes(9))
    return _caja(b'udta', _caja(b'meta', bytes(4) + hdlr + _caja(b'ilst', ilst)))


def _correr(moov, i, fin, cuanto):
    for tipo, _, dentro, acaba in _cajas(moov, i, fin):
        if tipo in _DENTRO:
            _correr(moov, dentro, acaba, cuanto)
        elif tipo in (b'stco', b'co64'):
            forma = '>I' if tipo == b'stco' else '>Q'
            ancho = struct.calcsize(forma)
            for k in range(struct.unpack_from('>I', moov, dentro + 4)[0]):
                donde = dentro + 8 + k * ancho
                struct.pack_into(forma, moov, donde, struct.unpack_from(forma, moov, donde)[0] + cuanto)


def _partes(ruta):
    """Las cajas de primer nivel, leyendo solo sus cabeceras: (tipo, dónde empieza, tamaño)."""
    total = os.path.getsize(ruta)
    with open(ruta, 'rb') as f:
        i = 0
        while i + 8 <= total:
            f.seek(i)
            tam, tipo = struct.unpack('>I4s', f.read(8))
            if tam == 1:
                tam = struct.unpack('>Q', f.read(8))[0]
            elif tam == 0:
                tam = total - i
            if tam < 8 or i + tam > total:
                raise ValueError('MP4 dañado')
            yield tipo, i, tam
            i += tam


def etiquetar(origen, destino, etiquetas, portada=None):
    """Copia `origen` en `destino` con sus etiquetas. ValueError si no se entiende: entonces se deja sin ellas."""
    partes = list(_partes(origen))
    donde, tam = next(((i, n) for t, i, n in partes if t == b'moov'), (None, 0))
    if donde is None:
        raise ValueError('sin moov')
    with open(origen, 'rb') as f, open(destino, 'wb') as s:
        f.seek(donde)
        moov = bytearray(f.read(tam))
        cabeza = 16 if moov[:4] == b'\0\0\0\1' else 8
        for t, i, dentro, acaba in list(_cajas(moov, cabeza, tam)):
            if t == b'udta':
                # Ahí va también cuánto silencio sobra, que hace falta para el gapless: ese no se toca
                if b'iTunSMPB' in moov[dentro:acaba]:
                    raise ValueError('ya trae etiquetas')
                moov[i + 4:i + 8] = b'free'
        nueva = _udta(etiquetas, portada)
        if any(t == b'mdat' and i > donde for t, i, _ in partes):
            _correr(moov, cabeza, tam, len(nueva))
        if cabeza == 16:
            struct.pack_into('>Q', moov, 8, tam + len(nueva))
        else:
            struct.pack_into('>I', moov, 0, tam + len(nueva))
        f.seek(0)
        _copiar(f, s, donde)
        s.write(moov + nueva)
        f.seek(donde + tam)
        shutil.copyfileobj(f, s)


def _copiar(f, s, cuantos):
    while cuantos > 0:
        trozo = f.read(min(cuantos, 1 << 20))
        if not trozo:
            raise ValueError('MP4 cortado')
        s.write(trozo)
        cuantos -= len(trozo)
