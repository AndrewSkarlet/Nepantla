# Descargador: extensión de ejemplo para Nepantla

**Su repositorio es [Nepantla-Downloader-](https://github.com/AndrewSkarlet/Nepantla-Downloader-).** Los cambios van allá; esta copia es la de antes de separarlo.

Baja música con [yt-dlp](https://github.com/yt-dlp/yt-dlp) en la mejor calidad que ofrezca la fuente, **sin volver a comprimir**, y con su video si lo pides. Sirve para
usarla y para aprender a hacer una extensión: la guía está en [`docs/EXTENSIONES.md`](../../docs/EXTENSIONES.md).

**Baja solo lo que tengas permiso de bajar:** tu música, la de licencia libre o la que su autor permita. Las condiciones de YouTube, entre otras, prohíben descargar sin permiso.

## Qué hace

- Pega un enlace, mándalo desde otra app con «Compartir», o escribe qué buscar. El título y el artista se pueden corregir antes de bajar.
- Prefiere **Opus**; si no hay, AAC; y si no, lo que haya. Le pone título, artista, año y portada.
- «Canción y video» baja además el mejor video en H.264, de hasta 1080p y sin sonido.
- Todo queda en `Descargas/Nepantla`, y sigue ahí si quitas la app.
- «Actualizar yt-dlp», en Acerca de: cuando un sitio cambia, no hace falta otra APK.

## Cómo está hecha

| Parte | Qué hace |
|---|---|
| `app/src/main/python/descargador/descarga.py` | Le pide a yt-dlp mirar un enlace y bajarlo |
| `ogg.py` y `m4a.py` | Pasan el Opus de WebM a Ogg y ponen las etiquetas, sin tocar el sonido. Por eso no lleva FFmpeg |
| `actualizar.py` | Baja la versión nueva de yt-dlp y comprueba su suma. Si no abre, vuelve a la incluida |
| `YtDlp.kt` | El único sitio donde Kotlin habla con Python |
| `Servicio.kt` | Baja aunque salgas de la app |
| `Guardar.kt` | Entrega la canción y su video con el mismo nombre, para que Nepantla los junte |
| `PantallaDescargador.kt` | La pantalla, y la puerta por donde entra Nepantla |
| `quickjs.sh` | Compila QuickJS, que yt-dlp usa para YouTube |

## Compilarla

Hace falta Android Studio con el NDK, CMake y Python 3.13 (Chaquopy pide la misma versión que lleva la app). En Linux o macOS, desde la raíz de Nepantla:

```sh
export ANDROID_NDK_HOME=…                       # el del SDK Manager
bash extensiones/descargador/quickjs.sh          # una sola vez
./gradlew -p extensiones/descargador assembleRelease
```

En Windows, `quickjs.sh` se corre en WSL o Git Bash. Para sacar la carpeta de aquí, copia también `gradlew`, `gradlew.bat` y `gradle/wrapper`. GitHub la compila sola en cada cambio.

Las pruebas del núcleo corren en la PC, sin internet:

```sh
pip install -r extensiones/descargador/app/requirements.txt     # y tener ffmpeg, solo para probar
python3 -m unittest discover extensiones/descargador/pruebas
```

## Licencias

La de esta extensión es [MIT](LICENSE), de Andrew Skarlet: quien la copie conserva ese aviso, con el autor y el enlace a [su repositorio](https://github.com/AndrewSkarlet/Nepantla-Downloader-). Lo que usa es libre y sin GPL: yt-dlp (Unlicense), Chaquopy y QuickJS (MIT), Python (PSF), AndroidX y Kotlin (Apache 2.0). Sus textos, en
`app/src/main/assets/licencias.txt`.
