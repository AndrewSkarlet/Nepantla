"""Corre en la PC, sin internet: python3 -m unittest discover pruebas
Pide ffmpeg y ffprobe, que hacen los archivos de prueba y dicen si los nuestros están bien, y yt-dlp."""
import functools
import hashlib
import http.server
import json
import os
import random
import subprocess
import sys
import tempfile
import threading
import unittest
import zipfile
from unittest import mock

sys.path.insert(0, os.path.join(os.path.dirname(__file__), '../app/src/main/python'))
from descargador import actualizar, descarga, m4a, ogg  # noqa: E402

ETIQUETAS = {'title': 'Canción de prueba', 'artist': 'Los Tonos', 'album': 'Ruido', 'date': '2026'}


def ff(*a):
    subprocess.run(['ffmpeg', '-v', 'error', '-y', *a], check=True)


def sonda(ruta, *mas):
    return json.loads(subprocess.check_output(['ffprobe', '-v', 'error', '-show_format', '-show_streams', '-of', 'json', *mas, ruta]))


def sonido(ruta):
    """Lo que sale al decodificar: si dos archivos dan lo mismo, suenan idénticos."""
    r = subprocess.run(['ffmpeg', '-v', 'warning', '-i', ruta, '-map', '0:a', '-f', 's16le', '-'], capture_output=True, check=True)
    # Lo del «timescale» lo dice ffmpeg de cualquier portada de un M4A
    avisos = [x for x in r.stderr.decode().splitlines() if 'timescale not set' not in x]
    return hashlib.md5(r.stdout).hexdigest(), len(r.stdout), avisos


def etiquetas(ruta):
    j = sonda(ruta)
    t = {**j['format'].get('tags', {}), **next(s for s in j['streams'] if s['codec_type'] == 'audio').get('tags', {})}
    return {k.lower(): v for k, v in t.items()}, any(s['codec_name'] == 'mjpeg' for s in j['streams'])


class Base(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temporal = tempfile.TemporaryDirectory()
        cls.d = cls.temporal.name
        ff('-f', 'lavfi', '-i', 'testsrc=s=640x640', '-frames:v', '1', cls.en('portada.jpg'))
        with open(cls.en('portada.jpg'), 'rb') as f:
            cls.portada = f.read()

    @classmethod
    def tearDownClass(cls):
        cls.temporal.cleanup()

    @classmethod
    def en(cls, n):
        return os.path.join(cls.d, n)


class Ogg(Base):
    def webm(self, nombre, segundos=7.3, *mas):
        ff('-f', 'lavfi', '-i', f'sine=f=440:d={segundos}', '-c:a', 'libopus', *mas, self.en(nombre))
        return self.en(nombre)

    def test_suena_identico_y_lleva_sus_etiquetas(self):
        for i, mas in enumerate([(), ('-frame_duration', '60'), ('-frame_duration', '2.5'), ('-ac', '2', '-b:a', '256k'), ('-dash', '1')]):
            with self.subTest(mas):
                a, b = self.webm(f'a{i}.webm', 7.3, *mas), self.en(f'a{i}.opus')
                ogg.de_webm(a, b, ETIQUETAS, self.portada)
                antes, despues = sonido(a), sonido(b)
                self.assertEqual(antes[:2], despues[:2])
                self.assertEqual([], despues[2])
                t, con_portada = etiquetas(b)
                self.assertEqual(ETIQUETAS, {k: t.get(k) for k in ETIQUETAS})
                self.assertTrue(con_portada)
                self.assertAlmostEqual(7.3, float(sonda(b)['format']['duration']), delta=0.03)

    def test_lo_que_no_es_opus_se_deja(self):
        ff('-f', 'lavfi', '-i', 'sine=d=1', '-c:a', 'libvorbis', self.en('v.webm'))
        with self.assertRaises(ogg.NoEsOpus):
            ogg.de_webm(self.en('v.webm'), self.en('v.opus'), ETIQUETAS)
        copia = descarga._con_etiquetas(self.en('v.webm'), ETIQUETAS, None)
        self.assertEqual(self.en('v.webm'), copia)
        self.assertTrue(os.path.exists(copia) and not os.path.exists(self.en('v.opus')))

    def test_un_archivo_danado_no_se_queda_pensando(self):
        with open(self.webm('d.webm', 1), 'rb') as f:
            bueno = f.read()
        azar = random.Random(5)
        for _ in range(400):
            malo = bytearray(bueno[:azar.randrange(1, len(bueno))])
            for _ in range(8):
                malo[azar.randrange(len(malo))] = azar.randrange(256)
            with open(self.en('malo.webm'), 'wb') as f:
                f.write(malo)
            try:
                ogg.de_webm(self.en('malo.webm'), self.en('malo.opus'), ETIQUETAS)
            except (ogg.NoEsOpus, ValueError, IndexError, StopIteration):
                pass


class M4a(Base):
    def test_suena_identico_con_el_indice_antes_despues_o_en_fragmentos(self):
        for i, mas in enumerate([(), ('-movflags', 'faststart'), ('-movflags', 'frag_keyframe+empty_moov+default_base_moof'), ('-movflags', 'dash')]):
            with self.subTest(mas):
                a, b = self.en(f'm{i}.m4a'), self.en(f'n{i}.m4a')
                # Sin sus propias etiquetas, como llega de YouTube
                ff('-f', 'lavfi', '-i', 'sine=f=440:d=9', '-c:a', 'aac', '-fflags', '+bitexact', '-map_metadata', '-1', '-f', 'mp4', *mas, a)
                try:
                    m4a.etiquetar(a, b, ETIQUETAS, self.portada)
                except ValueError as e:
                    self.fail(f'{mas}: {e}')
                self.assertEqual(sonido(a), sonido(b))
                t, con_portada = etiquetas(b)
                self.assertEqual(ETIQUETAS, {k: t.get(k) for k in ETIQUETAS})
                self.assertTrue(con_portada)

    def test_uno_danado_se_deja_como_estaba(self):
        with open(self.en('x.m4a'), 'wb') as f:
            f.write(b'\0\0\0\x08ftyp' + b'\0\0\xff\xffmoov' + bytes(50))
        self.assertEqual(self.en('x.m4a'), descarga._con_etiquetas(self.en('x.m4a'), ETIQUETAS, None))


class Nombres(unittest.TestCase):
    def test_salen_de_la_fuente_o_del_nombre_del_video(self):
        casos = [
            ({'track': 'Sol', 'artists': ['Ana', 'Beto'], 'title': 'otra cosa'}, ('Sol', 'Ana, Beto')),
            ({'title': 'Ana - Sol (Official Video)', 'channel': 'AnaVEVO'}, ('Sol', 'Ana')),
            ({'title': 'Sol [Letra]', 'channel': 'Ana - Topic'}, ('Sol', 'Ana')),
            ({'title': 'Sol (En vivo)', 'uploader': 'Ana'}, ('Sol (En vivo)', 'Ana')),
            ({'title': '(Video)'}, ('(Video)', '')),
            ({}, ('', '')),
        ]
        for info, esperado in casos:
            self.assertEqual(esperado, descarga.nombres(info), info)


class Oyente:
    def __init__(self, cancelar=False):
        self.cancelar, self.vistos = cancelar, []

    def cancelada(self):
        return self.cancelar

    def avance(self, que, van, total):
        self.vistos.append((que, van, total))


class Completa(Base):
    """yt-dlp de verdad contra un servidor de aquí, que ofrece Opus, AAC y dos videos como lo haría YouTube."""

    @classmethod
    def setUpClass(cls):
        super().setUpClass()
        sitio = cls.en('sitio')
        os.mkdir(sitio)
        cls.manifiesto('todo.mpd', sitio, opus=True)
        cls.manifiesto('aac.mpd', sitio, opus=False)
        mudo = functools.partial(type('Mudo', (http.server.SimpleHTTPRequestHandler,), {'log_message': lambda *a: None}), directory=sitio)
        cls.servidor = http.server.ThreadingHTTPServer(('127.0.0.1', 0), mudo)
        threading.Thread(target=cls.servidor.serve_forever, daemon=True).start()
        cls.url = f'http://127.0.0.1:{cls.servidor.server_port}/'

    @classmethod
    def tearDownClass(cls):
        cls.servidor.shutdown()
        cls.servidor.server_close()
        super().tearDownClass()

    @staticmethod
    def manifiesto(nombre, sitio, opus):
        pistas = ['-map', '0', '-map', '0', '-map', '1'] + (['-map', '1'] if opus else [])
        codecs = ['-c:v', 'libx264', '-preset', 'ultrafast', '-s:v:0', '180x320', '-s:v:1', '360x640', '-c:a:0', 'aac'] + (['-c:a:1', 'libopus'] if opus else [])
        ff('-f', 'lavfi', '-i', 'testsrc=s=360x640:d=4:r=24', '-f', 'lavfi', '-i', 'sine=d=4', *pistas, *codecs,
           '-dash_segment_type', 'auto', '-init_seg_name', nombre[0] + 'i$RepresentationID$.$ext$', '-media_seg_name', nombre[0] + '$RepresentationID$-$Number$.$ext$',
           '-adaptation_sets', 'id=0,streams=v id=1,streams=2' + (' id=2,streams=3' if opus else ''), '-f', 'dash', os.path.join(sitio, nombre))

    def bajar(self, cual, **mas):
        carpeta = tempfile.mkdtemp(dir=self.d)
        return json.loads(descarga.bajar(self.url + cual, carpeta, 'Sol', 'Ana', **mas)), carpeta

    def test_mirar_dice_que_se_va_a_bajar(self):
        j = json.loads(descarga.mirar('mira esto: ' + self.url + 'todo.mpd'))
        self.assertTrue(j['formato'].startswith('Opus'), j)
        self.assertTrue(j['con_video'])
        self.assertTrue(json.loads(descarga.mirar(self.url + 'aac.mpd'))['formato'].startswith('AAC'))
        self.assertIn('error', json.loads(descarga.mirar(self.url + 'no-existe')))

    def test_prefiere_opus_y_baja_el_video_mas_grande_sin_sonido(self):
        o = Oyente()
        j, _ = self.bajar('todo.mpd', con_video=True, oyente=o)
        audio, video = j['archivos']
        self.assertTrue(audio.endswith('.opus'), audio)
        self.assertEqual('Sol', etiquetas(audio)[0]['title'])
        self.assertEqual([('h264', 360, 640)], [(s['codec_name'], s['width'], s['height']) for s in sonda(video)['streams']])
        self.assertEqual({'audio', 'video'}, {v[0] for v in o.vistos})

    def test_sin_opus_baja_aac(self):
        j, _ = self.bajar('aac.mpd')
        audio, = j['archivos']
        self.assertTrue(audio.endswith('.m4a'), audio)
        self.assertEqual('Ana', etiquetas(audio)[0]['artist'])

    def test_cancelar_no_es_un_error(self):
        self.assertEqual({'cancelada': True}, self.bajar('todo.mpd', oyente=Oyente(cancelar=True))[0])


class Actualizar(unittest.TestCase):
    """En un proceso aparte cada vez: se trata de qué yt-dlp queda cargado."""

    def preparar(self, carpeta):
        codigo = 'import sys; sys.path.insert(0, sys.argv[1]); from descargador import actualizar; v = actualizar.preparar(sys.argv[2]); import yt_dlp; print(v, yt_dlp.__file__)'
        return subprocess.check_output([sys.executable, '-c', codigo, sys.path[0], carpeta], text=True).strip().rsplit(' ', 1)

    def rueda(self, carpeta, **archivos):
        for nombre, dentro in archivos.items():
            with zipfile.ZipFile(os.path.join(carpeta, nombre + '-9.whl'), 'w') as z:
                for k, v in dentro.items():
                    z.writestr(k, v)

    def test_usa_la_bajada_y_si_no_abre_vuelve_a_la_incluida(self):
        with tempfile.TemporaryDirectory() as t:
            carpeta = os.path.join(t, 'yt-dlp')
            incluida, _ = self.preparar(carpeta)
            os.mkdir(carpeta)
            ejs = {'yt_dlp_ejs/__init__.py': ''}
            self.rueda(carpeta, yt_dlp={'yt_dlp/__init__.py': '', 'yt_dlp/extractor.py': '', 'yt_dlp/version.py': '__version__ = "9999.1"'}, yt_dlp_ejs=ejs)
            version, donde = self.preparar(carpeta)
            self.assertEqual('9999.1', version)
            self.assertIn(carpeta, donde)
            self.rueda(carpeta, yt_dlp={'yt_dlp/__init__.py': 'import no_existe'}, yt_dlp_ejs=ejs)
            version, donde = self.preparar(carpeta)
            self.assertEqual(incluida, version)
            self.assertFalse(os.path.exists(carpeta))

    def test_baja_la_nueva_y_rechaza_la_que_no_coincide(self):
        with tempfile.TemporaryDirectory() as t:
            carpeta = os.path.join(t, 'yt-dlp')
            suma = hashlib.sha256(b'rueda').hexdigest()

            def ficha(paquete, version=None):
                return {'info': {'version': '2027.01.10', 'requires_dist': ['yt-dlp-ejs==0.9.9; extra == "default"']},
                        'urls': [{'packagetype': 'bdist_wheel', 'url': 'x', 'filename': f'{paquete}-{version}.whl', 'digests': {'sha256': suma}}]}
            with mock.patch.object(actualizar, '_ficha', ficha), mock.patch.object(actualizar, '_leer', lambda _: b'rueda'):
                self.assertFalse(json.loads(actualizar.buscar(carpeta, '2027.1.10'))['nueva'])
                self.assertTrue(json.loads(actualizar.buscar(carpeta, '2026.12.12'))['nueva'])
                self.assertEqual(['yt-dlp-None.whl', 'yt-dlp-ejs-0.9.9.whl'], sorted(os.listdir(carpeta)))
                suma = 'otra'
                self.assertIn('error', json.loads(actualizar.buscar(carpeta, '2026.12.12')))
                self.assertEqual(2, len(os.listdir(carpeta)))


if __name__ == '__main__':
    unittest.main()
