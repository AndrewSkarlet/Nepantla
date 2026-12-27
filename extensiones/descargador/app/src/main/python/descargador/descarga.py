"""Lo que la app le pide a yt-dlp: mirar un enlace y bajarlo. Todo entra y sale como texto o JSON, para que Kotlin no sepa nada de Python.

No se convierte nada: se baja lo mejor que ofrezca la fuente, tal cual. Primero Opus; si no hay, AAC; si no, lo que haya. El video se baja aparte y
sin sonido: Nepantla lo muestra mientras suena la canción que se llama igual.
"""
import json
import os
import re
import urllib.request

import yt_dlp

from . import m4a, ogg

AUDIO = 'bestaudio[acodec^=opus]/bestaudio[acodec^=mp4a]/bestaudio/best'
VIDEO = 'bestvideo'
# H.264 lo decodifica cualquier teléfono. `res` es el lado corto: así un video vertical de 1080 × 1920 también cabe
ORDEN_VIDEO = ['vcodec:h264', 'res:1080', 'fps:30']

# «(Official Video)», «[Letra]»…: del video, no de la canción
_ADORNOS = re.compile(r'\s*[(\[][^)\]]*\b(official|oficial|video|v[ií]deo|audio|lyrics?|letra|visuali[sz]er|hd|4k|m/?v)\b[^)\]]*[)\]]', re.IGNORECASE)


class Cancelada(Exception):
    pass


def nombres(info):
    """Título y artista: los que diga la fuente. Si no los dice, los que se puedan sacar del nombre del video."""
    titulo = info.get('track')
    artistas = info.get('artists') or ([info['artist']] if info.get('artist') else [])
    if titulo and artistas:
        return titulo, ', '.join(artistas)
    completo = info.get('title') or ''
    limpio = _ADORNOS.sub('', completo).strip() or completo
    antes, separa, despues = limpio.partition(' - ')
    if separa and not artistas:
        return titulo or despues.strip(), antes.strip()
    canal = re.sub(r'( - Topic|VEVO)$', '', info.get('channel') or info.get('uploader') or '').strip()
    return titulo or limpio, ', '.join(artistas) or canal


def _portada(info):
    """La dirección de la imagen más grande en JPEG, que es lo que leen todos los reproductores."""
    todas = [t for t in info.get('thumbnails') or [] if re.search(r'\.jpe?g($|\?)', t.get('url', ''))]
    return max(todas, key=lambda t: (t.get('width') or 0, t.get('preference') or -99))['url'] if todas else None


class _Mudo:
    """yt-dlp escribe en la consola, y aquí no hay. Se guarda el último aviso para contarlo si algo falla."""

    def __init__(self):
        self.avisos = []

    def debug(self, _):
        pass

    info = debug

    def warning(self, t):
        self.avisos.append(t)

    error = warning


def _opciones(js, **mas):
    o = {'quiet': True, 'noprogress': True, 'noplaylist': True, 'logger': _Mudo(), 'cachedir': False, 'socket_timeout': 20, 'retries': 3, 'fixup': 'never'}
    # YouTube pide resolver una cuenta en JavaScript: QuickJS va dentro de la app
    if js:
        o['js_runtimes'] = {'quickjs': {'path': js}}
    return {**o, **mas}


def _motivo(e):
    t = re.sub(r'\x1b\[[0-9;]*m', '', str(e))
    return re.sub(r'^ERROR:\s*', '', t).split('; please report')[0].strip() or type(e).__name__


def _formato(f):
    codec = f.get('acodec') or ''
    nombre = 'Opus' if codec.startswith('opus') else 'AAC' if codec.startswith('mp4a') else 'MP3' if 'mp3' in codec else (f.get('ext') or '?').upper()
    kbps = f.get('abr') or f.get('tbr')
    return f'{nombre} · {round(kbps)} kbps' if kbps else nombre


def mirar(texto, js=None):
    """Qué hay en un enlace, sin bajar nada. Lo que no sea un enlace se busca en YouTube."""
    enlace = re.search(r'https?://\S+', texto)
    try:
        with yt_dlp.YoutubeDL(_opciones(js, format=AUDIO)) as y:
            info = y.extract_info(enlace.group() if enlace else 'ytsearch1:' + texto, download=False)
            if info.get('entries') is not None:
                primera = next(iter(info['entries']), None)
                if not primera:
                    return json.dumps({'error': 'No se encontró nada'})
                info = primera
            if info.get('is_live'):
                return json.dumps({'error': 'Es una transmisión en vivo'})
            titulo, artista = nombres(info)
            return json.dumps({
                'url': info.get('webpage_url') or info.get('original_url'), 'titulo': titulo, 'artista': artista, 'album': info.get('album'),
                'segundos': info.get('duration'), 'portada': _portada(info), 'formato': _formato(info), 'fuente': info.get('extractor_key'),
                'con_video': any((f.get('vcodec') or 'none') != 'none' and (f.get('acodec') or 'none') == 'none' for f in info.get('formats') or []),
            })
    except Exception as e:
        return json.dumps({'error': _motivo(e)})


def _bajar(url, que, carpeta, nombre, js, oyente, **mas):
    def avance(d):
        # Aquí es donde se puede parar
        if oyente and oyente.cancelada():
            raise Cancelada()
        if oyente and d.get('status') == 'downloading':
            total = d.get('total_bytes') or d.get('total_bytes_estimate') or 0
            oyente.avance(nombre, float(d.get('downloaded_bytes') or 0), float(total))
    o = _opciones(js, format=que, outtmpl={'default': os.path.join(carpeta, nombre + '.%(ext)s')}, progress_hooks=[avance], **mas)
    with yt_dlp.YoutubeDL(o) as y:
        info = y.extract_info(url)
        return info, info['requested_downloads'][0]['filepath']


def _imagen(url):
    try:
        with urllib.request.urlopen(url, timeout=20) as r:
            datos = r.read(8_000_001)
            return datos if datos.startswith(b'\xff\xd8') and len(datos) <= 8_000_000 else None
    except Exception:
        return None  # Sin portada también suena


def bajar(url, carpeta, titulo, artista, album='', portada='', con_video=False, js=None, oyente=None):
    """Baja el audio, y el video si se pide, a `carpeta`. Devuelve sus rutas, el audio primero, o el motivo por el que no se pudo."""
    try:
        info, ruta = _bajar(url, AUDIO, carpeta, 'audio', js, oyente)
        etiquetas = {'title': titulo, 'artist': artista, 'album': album or '', 'date': (info.get('upload_date') or '')[:4]}
        archivos = [_con_etiquetas(ruta, etiquetas, _imagen(portada) if portada else None)]
        aviso = None
        if con_video:
            try:
                _, video = _bajar(url, VIDEO, carpeta, 'video', js, oyente, format_sort=ORDEN_VIDEO)
                archivos.append(video)
            except Cancelada:
                raise
            except Exception as e:
                aviso = 'La canción se bajó, pero su video no: ' + _motivo(e)
        return json.dumps({'archivos': archivos, 'aviso': aviso})
    except Exception as e:
        # yt-dlp envuelve lo que se lanza desde el avance
        if isinstance(e, Cancelada) or (oyente and oyente.cancelada()):
            return json.dumps({'cancelada': True})
        return json.dumps({'error': _motivo(e)})


def _con_etiquetas(ruta, etiquetas, portada):
    """Las etiquetas son un extra: si no se pueden poner, queda el archivo como llegó."""
    base, ext = os.path.splitext(ruta)
    paso = {'.webm': ('.opus', ogg.de_webm), '.m4a': ('-etiquetas.m4a', m4a.etiquetar)}.get(ext.lower())
    if not paso:
        return ruta
    destino = base + paso[0]
    try:
        paso[1](ruta, destino, etiquetas, portada)
    except (ogg.NoEsOpus, ValueError, IndexError, StopIteration):
        if os.path.exists(destino):
            os.remove(destino)
        return ruta
    os.remove(ruta)
    return destino


def quickjs(js):
    """La versión de QuickJS, si de verdad se puede ejecutar aquí; si no, None."""
    datos = yt_dlp.utils._jsruntime.QuickJsRuntime(js).info
    return datos and datos.version
