# Observaciones para Symphonia

Resumen de lo que encontramos en [Symphonia](https://github.com/pdeljanov/Symphonia) al usarla en Nepantla. **No se ha enviado
a nadie**: es para que decidas si quieres reportarlo, y qué.

- **Versión.** 0.6.1, la última publicada (comprobado el 23 de diciembre de 2026). La rama principal se miró en `a0fded4`, del 5 de
  diciembre: los fallos 1 a 13 seguían ahí. Los 14 a 17 solo se comprobaron en la 0.6.1.
- **Detalle.** Los parches, con su diferencia, su receta para reproducirlos y su prueba, están en
  [PARCHES_SYMPHONIA.md](PARCHES_SYMPHONIA.md).

## En pocas palabras

Symphonia decodifica bien. Casi todo lo que encontramos está en los **contenedores**: buscar, recortar el silencio que agregan los
codificadores y abrir archivos a medias. Lo más grave son tres cosas que le pasan a cualquiera:

1. Buscar en un MKA o WebM hecho con `mkvmerge` falla casi siempre (77 de 80 intentos).
2. Un MP3 VBR sin cabecera Xing puede perder el final.
3. Un HE-AAC que no se declara suena sin agudos y a la mitad de la frecuencia, sin ningún error.

## Fallos con arreglo hecho

Todos tienen un commit aparte en nuestro fork y una prueba que falla sin él.

| # | Qué pasa | Por qué | Importancia |
|---|---|---|---|
| 1 | AAC: un HE-AAC sin declarar suena a medias, sin aviso | Se detecta el SBR y se sigue como si nada | Alta |
| 2 | Matroska: buscar cae en otro sitio o falla | El tiempo del índice se lee en otra unidad, y se usa como hora de todo el grupo | Alta |
| 3 | WAV ADPCM: después de buscar no hay audio | La posición se calcula como si cada bloque tuviera un solo frame | Alta |
| 4 | MP3 sin Xing: se corta el final | Una duración estimada se usa como exacta | Alta |
| 5 | Matroska: al buscar se repite audio | Quedan en la cola los paquetes del bloque anterior | Media |
| 6 | Matroska: al volver al inicio se pierden hasta 160 ms | Se elige el bloque siguiente, y no el que contiene lo pedido | Media |
| 7 | MP4: sobran de 15 a 40 ms entre canciones | La lista de edición se lee y no se usa | Media |
| 8 | Matroska: sobran unos 13 ms al final | `DiscardPadding` se lee y no se usa | Media |
| 9 | AIFF cortado: no abre | Al abrir salta más allá del final | Media |
| 10 | CAF cortado: no abre | Lo mismo | Media |
| 11 | FLAC en Ogg cortado: no abre | Solo busca la última página en los últimos 64 KB | Media |
| 12 | MKA y WebM cortados: no abren | El segmento declara más de lo que hay | Media |
| 13 | MP4 por fragmentos: sobran 23 ms al principio | Con la duración en 0 no se mira la lista de edición (es una mejora del 7) | Baja |

Del 7 y el 13: nuestro cambio solo da los números (`delay` y `padding`), y quien recorta es Nepantla. Para Symphonia quizá prefieran
que recorte ella misma, como hace con el MP3.

## Fallos sin arreglar

Se vieron al preparar los formatos nuevos, con la 0.6.1 sin ningún parche.

| # | Qué pasa | Por qué | Idea |
|---|---|---|---|
| 14 | Un archivo de otro formato se abre como MP1 o como AAC. Pasó con un `.dts` (abre como MP1 y no da ni una muestra), un E-AC-3 y un WMA (abren como AAC y fallan después) | Se busca la firma en todo el primer megabyte, y para MP1 y AAC basta con dos cabeceras de pocos bytes: en datos comprimidos aparecen por azar | Pedir más cabeceras seguidas cuando la primera no está al principio del archivo |
| 15 | Un Ogg con Speex da «unexpected end of file», como si estuviera dañado | Solo conoce FLAC, Vorbis y Opus; con otra cosa lee hasta el final esperando paquetes | Decir «no compatible» si no reconoce ningún flujo |
| 16 | Un MP4 con AAC que describe sus canales aparte (`program config element`) no abre | Está sin hacer, y lo dice en el código | Leer esa descripción: `symphonia-common`, `mpeg/audio/mod.rs` |
| 17 | Un 3GP o MP4 con AMR abre sin ninguna pista de audio | No conoce `samr` ni `sawb` | Mostrar la pista con un códec desconocido, como hace Matroska |

Archivos usados: los de la colección de pruebas de FFmpeg (`lotr_5.1_768.dts`, `csi_miami_stereo_128_spx.eac3`, `g2_24bit.wma`,
`al_sbr_ps_06_new.mp4`, `seed-23k85.awb`) y un Speex hecho con tonos. Los de esa colección no son nuestros: no se suben.

## Lo que falta (no son fallos)

- **Códecs.** Opus, HE-AAC, AC-3, E-AC-3 y DTS: los reconoce dentro de MKA o MP4, y no los decodifica. APE, WavPack, DSD, Musepack,
  Speex, AMR y WMA: no los lee.
- **Volver atrás desde el final.** En MP4, CAF y Matroska, al llegar al final ya no se puede buscar: abrimos el archivo de nuevo.
- **Avisos.** Un bloque de FLAC con la suma mal se descarta sin decirlo, y un Ogg cortado termina como si estuviera completo.
- **Datos que no entrega.** La ganancia de la cabecera de Opus, el bloque `id3 ` de los WAV, si las muestras de FLAC y ALAC son de 16 o
  24 bits en un campo común, y la duración de un Matroska en su pista (va en el contenedor).
- **Etiquetas al final de un FLAC.** Un ID3v1 o un APEv2 pegado detrás estropea el último bloque.

## Si quieres reportarlo

1. Mira antes si la rama principal ya lo trae: la revisada es del 5 de diciembre.
2. Conviene un reporte por fallo. Los 2, 3 y 4 son los más claros: efecto grande, cambio de pocas líneas y archivos de ruido que se
   generan con un comando.
3. El 5 y el 6 dependen del 2: van en ese orden.
4. Nuestros parches son MPL-2.0, igual que Symphonia, así que pueden usarlos.
