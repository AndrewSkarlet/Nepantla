"""De WebM a Ogg, para el Opus: cambia la caja y no toca el sonido.

YouTube entrega el Opus dentro de un WebM, que Android toma por un video y no admite etiquetas de música. Aquí los mismos paquetes, sin
volver a comprimir, pasan a un .opus con título, artista y portada. Escrito desde los formatos publicados (RFC 3533 y 7845 para Ogg, RFC 9559 para
Matroska); hacerlo aquí evita llevar FFmpeg, que pesa varios megas.
"""
import base64
import mmap
import struct
import zlib

HZ = 48_000

# Elementos de Matroska que hacen falta. Los que llevan otros dentro:
_CON_HIJOS = {0x18538067, 0x1F43B675, 0x1654AE6B, 0xAE, 0xA0}  # Segment, Cluster, Tracks, TrackEntry, BlockGroup
_CODEC, _PRIVADO, _NUMERO = 0x86, 0x63A2, 0xD7
_BLOQUE_SIMPLE, _BLOQUE, _SOBRA = 0xA3, 0xA1, 0x75A2
_PISTA, _GRUPO = 0xAE, 0xA0


class NoEsOpus(Exception):
    """El archivo está bien, pero no es un WebM con una sola pista de Opus."""


def _numero(d, i, con_marca):
    """Un número de largo variable: (valor, dónde sigue). Un tamaño con todos los bits en 1 es «no se sabe»: None."""
    primero = d[i]
    largo = 9 - primero.bit_length()
    if primero == 0 or i + largo > len(d):
        raise ValueError('WebM dañado')
    v = int.from_bytes(d[i:i + largo], 'big')
    if not con_marca:
        v -= 1 << (7 * largo)
        if v == (1 << (7 * largo)) - 1:
            v = None
    return v, i + largo


def _elementos(d, i, fin):
    """(id, dónde empieza, dónde acaba) de cada elemento, entrando en los que llevan otros dentro."""
    while i < fin:
        ident, i = _numero(d, i, True)
        tam, i = _numero(d, i, False)
        acaba = fin if tam is None else i + tam
        if acaba > fin:
            return  # Cortado: lo de antes sirve
        yield ident, i, acaba
        # Se entra leyendo lo que sigue; si no, se salta
        if ident not in _CON_HIJOS:
            i = acaba


def _paquetes(d):
    """Primero la cabecera del Opus; después, (paquete, muestras que se tiran al final)."""
    pista = codec = privado = None
    lista = False
    pendiente = None
    for ident, i, fin in _elementos(d, 0, len(d)):
        if ident == _PISTA:
            if pista is not None:
                raise NoEsOpus('lleva más de una pista')
            pista = 0
        elif ident == _NUMERO:
            pista = int.from_bytes(d[i:fin], 'big')
        elif ident == _CODEC:
            codec = bytes(d[i:fin]).rstrip(b'\0')
        elif ident == _PRIVADO:
            privado = bytes(d[i:fin])
        elif ident == _SOBRA and pendiente is not None:
            ns = int.from_bytes(d[i:fin], 'big', signed=True)
            pendiente = (pendiente[0], max(0, round(ns * HZ / 1e9)))
        elif ident in (_BLOQUE_SIMPLE, _BLOQUE):
            if not lista:
                if codec != b'A_OPUS' or not privado or not privado.startswith(b'OpusHead'):
                    raise NoEsOpus('no es Opus')
                lista = True
                yield privado, 0
            # Lo que se tira al final viene detrás de su bloque: se suelta cada uno al llegar el siguiente
            if pendiente is not None:
                yield pendiente
            _, j = _numero(d, i, False)
            if d[j + 2] & 0x06:
                raise NoEsOpus('sus paquetes van en grupos')
            pendiente = (bytes(d[j + 3:fin]), 0)
    if not lista:
        raise NoEsOpus('no trae audio')
    yield pendiente


def _muestras(paquete):
    """Cuánto dura un paquete de Opus, en muestras a 48 kHz (RFC 6716, 3.1)."""
    if not paquete:
        return 0
    config, modo = paquete[0] >> 3, paquete[0] & 3
    if config < 12:
        cuadro = (480, 960, 1920, 2880)[config & 3]
    elif config < 16:
        cuadro = (480, 960)[config & 1]
    else:
        cuadro = 120 << (config & 3)
    cuantos = 1 if modo == 0 else 2 if modo < 3 else (paquete[1] & 0x3F if len(paquete) > 1 else 0)
    return cuadro * cuantos


_AL_REVES = bytes(int(f'{b:08b}'[::-1], 2) for b in range(256))


def _suma(pagina):
    """El CRC de Ogg es el de zlib con los bits al revés y sin invertir: así lo calcula C y no Python, que tardaría segundos por canción."""
    c = zlib.crc32(pagina.translate(_AL_REVES), 0xFFFFFFFF) ^ 0xFFFFFFFF
    return int(f'{c:032b}'[::-1], 2)


class _Ogg:
    def __init__(self, salida):
        self.salida, self.pagina, self.serie = salida, 0, 0x4E455041  # «NEPA»

    def _escribir(self, tamanos, datos, granulo, banderas):
        cabeza = struct.pack('<4sBBqIIIB', b'OggS', 0, banderas, granulo, self.serie, self.pagina, 0, len(tamanos)) + bytes(tamanos)
        entera = bytearray(cabeza + datos)
        entera[22:26] = struct.pack('<I', _suma(bytes(entera)))
        self.salida.write(entera)
        self.pagina += 1

    def poner(self, paquetes, granulo, primera=False, ultima=False):
        """Una o varias páginas con paquetes enteros. Uno grande (la portada) se reparte entre las que haga falta."""
        tamanos = []
        for p in paquetes:
            tamanos += [255] * (len(p) // 255) + [len(p) % 255]
        datos = b''.join(paquetes)
        sigue = False
        while True:
            t, tamanos = tamanos[:255], tamanos[255:]
            n = sum(t)
            # Una página donde no acaba ningún paquete lleva -1
            acaba = any(x < 255 for x in t)
            self._escribir(t, datos[:n], granulo if acaba else -1, sigue | primera << 1 | (ultima and not tamanos) << 2)
            datos = datos[n:]
            if not tamanos:
                return
            sigue, primera = t[-1] == 255, False


def _etiquetas(etiquetas, portada):
    def texto(t):
        b = t.encode()
        return struct.pack('<I', len(b)) + b
    lista = [f'{k.upper()}={v}' for k, v in etiquetas.items() if v]
    if portada:
        # El bloque PICTURE de FLAC: portada de frente, en JPEG. Con 0 en lo que no se sabe
        mime = b'image/jpeg'
        bloque = struct.pack('>II', 3, len(mime)) + mime + struct.pack('>IIIIII', 0, 0, 0, 0, 0, len(portada)) + portada
        lista.append('METADATA_BLOCK_PICTURE=' + base64.b64encode(bloque).decode())
    return b'OpusTags' + texto('Nepantla Descargador') + struct.pack('<I', len(lista)) + b''.join(map(texto, lista))


def de_webm(origen, destino, etiquetas, portada=None):
    """Pasa el Opus de `origen` a un .opus en `destino`. NoEsOpus si no se puede: entonces se deja como estaba."""
    with open(origen, 'rb') as f, mmap.mmap(f.fileno(), 0, access=mmap.ACCESS_READ) as d, open(destino, 'wb') as s:
        todos = _paquetes(d)
        cabecera, _ = next(todos)
        ogg = _Ogg(s)
        ogg.poner([cabecera], 0, primera=True)
        ogg.poner([_etiquetas(etiquetas, portada)], 0)
        # Una página por segundo, más o menos. La última lleva la marca de fin y dónde acaba de verdad
        grupo, segmentos, van, inicio = [], 0, 0, 0
        for p, sobra in todos:
            n = len(p) // 255 + 1
            if grupo and (van - inicio >= HZ or segmentos + n > 255):
                ogg.poner(grupo, van)
                grupo, segmentos, inicio = [], 0, van
            grupo.append(p)
            segmentos += n
            van += _muestras(p) - sobra
        ogg.poner(grupo, van, ultima=True)
