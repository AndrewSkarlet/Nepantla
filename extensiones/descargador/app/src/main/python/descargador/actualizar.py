"""yt-dlp al día sin instalar otra APK.

Los sitios cambian y yt-dlp saca versión cada pocas semanas: con la que trae la app, un día deja de bajar. Aquí se baja la nueva de PyPI, donde la
publican sus autores, se comprueba su suma y se usa en lugar de la incluida. Si no abre, se borra y vuelve la incluida.
"""
import glob
import hashlib
import importlib
import json
import os
import re
import shutil
import sys
import urllib.request

PYPI = 'https://pypi.org/pypi'


def _leer(url):
    with urllib.request.urlopen(url, timeout=30) as r:
        return r.read()


def _ficha(paquete, version=None):
    return json.loads(_leer('/'.join([PYPI, paquete] + ([version] if version else []) + ['json'])))


def _numeros(version):
    return [int(n) for n in re.findall(r'\d+', version)]


def _olvidar():
    for m in [m for m in sys.modules if m.split('.')[0] in ('yt_dlp', 'yt_dlp_ejs')]:
        del sys.modules[m]
    importlib.invalidate_caches()


def preparar(carpeta):
    """Al abrir, antes de usar yt-dlp: pone delante la versión bajada, si la hay y abre. Devuelve la que quedó."""
    ruedas = glob.glob(os.path.join(carpeta, '*.whl'))
    if ruedas:
        sys.path[:0] = ruedas
        try:
            importlib.import_module('yt_dlp.extractor')
            importlib.import_module('yt_dlp_ejs')
        except Exception:
            sys.path[:] = [p for p in sys.path if p not in ruedas]
            _olvidar()
            shutil.rmtree(carpeta, ignore_errors=True)
    return importlib.import_module('yt_dlp.version').__version__


def buscar(carpeta, actual):
    """Baja la última si es más nueva que `actual`. Se usa la próxima vez que se abra la app."""
    try:
        ficha = _ficha('yt-dlp')
        nueva = ficha['info']['version']
        if _numeros(nueva) <= _numeros(actual):
            return json.dumps({'version': actual, 'nueva': False})
        # La parte en JavaScript tiene que ser justo la que pide esa versión
        pide = next(m.group(1) for d in ficha['info']['requires_dist'] if (m := re.match(r'yt-dlp-ejs==([\w.]+)', d)))
        paso = carpeta + '.nueva'
        shutil.rmtree(paso, ignore_errors=True)
        os.makedirs(paso)
        for f in (ficha, _ficha('yt-dlp-ejs', pide)):
            rueda = next(u for u in f['urls'] if u['packagetype'] == 'bdist_wheel')
            datos = _leer(rueda['url'])
            if hashlib.sha256(datos).hexdigest() != rueda['digests']['sha256']:
                raise ValueError('lo que llegó no coincide con su suma')
            with open(os.path.join(paso, os.path.basename(rueda['filename'])), 'wb') as s:
                s.write(datos)
        # De una vez: nunca queda una a medias
        shutil.rmtree(carpeta, ignore_errors=True)
        os.rename(paso, carpeta)
        return json.dumps({'version': nueva, 'nueva': True})
    except Exception as e:
        return json.dumps({'error': f'No se pudo actualizar: {e}'})
