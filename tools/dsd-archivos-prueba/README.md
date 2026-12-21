# Archivos DSD de prueba (válidos, cortados y hostiles)

`generar.py` toma un DSF o DFF pequeño (unos segundos) y escribe 23 archivos para probar en el
teléfono qué hace el motor con DSD válidos, cortados y hostiles. Solo usa la biblioteca
estándar de Python 3; no hay archivos binarios en el repositorio.

```bash
python3 tools/dsd-archivos-prueba/generar.py mi_cancion.dsf -o dsd-prueba
```

Sin archivo propio, `--sintetico` usa 3 s de un tono de 1 kHz a DSD64:

```bash
python3 tools/dsd-archivos-prueba/generar.py --sintetico -o dsd-prueba
```

Con un DSF o un DFF de entrada salen los dos formatos con el mismo audio.

## Revisarlos en la PC (opcional)

Abre cada archivo como lo hace la app y dice cómo termina:

```bash
cd motor
NEPANTLA_DSD_DIR=../dsd-prueba cargo test --release revisar_carpeta_dsd -- --ignored --nocapture
```

## Probarlos en el teléfono

1. Copia la carpeta al teléfono (por ejemplo a `Música/dsd-prueba`).
2. En Nepantla: Ajustes › Biblioteca › Carpetas de música › «Agregar carpeta» y elige esa
   carpeta (Android no indexa DSD: hay que agregarla aunque esté dentro de Música).
3. Abre «Diagnóstico de reproducción» (Ajustes › Acerca de, o desde el reproductor) y toca
   «Grabar sesión».
4. Reproduce los archivos (por ejemplo, la carpeta entera en orden).
5. «Detener y guardar» y abre el informe en «Historial de diagnósticos»: la sección «Eventos»
   tiene lo que se lista abajo.

## Qué debe pasar con cada archivo

Con ninguno de ellos se debe cerrar la app, colgar ni quedar en silencio sin avanzar.

| Archivo | Qué debe pasar |
|---|---|
| `valido.dsf`, `valido.dff` | Suena completo. Evento `DSD_ABIERTO`: tasa (DSD64…DSD512), canales, frames declarados, retardo en frames (y el exacto) y ms de apertura. |
| `cortado_50.dsf`, `cortado_50.dff`, `cortado_50_con_etiquetas.dff` (0.20.0: llevaba un ID3 después del audio) | Suena más o menos la mitad y la cola sigue. Advertencia `ARCHIVO_INCOMPLETO` con el nombre del archivo y cuántos frames faltaron. |
| `hostil_dsf_01_cabecera_truncada.dsf` | No suena; la app salta a la siguiente. Error de pista `ARCHIVO_CORRUPTO`. |
| `hostil_dsf_02_tam_fmt_desborda.dsf` | Igual: `ARCHIVO_CORRUPTO` («la posición se desborda»). |
| `hostil_dsf_03_muestras_desbordan.dsf` | Igual: las muestras no caben en el bloque data. |
| `hostil_dsf_04_bloque_cero.dsf` | Igual: bloque de 0 bytes por canal. |
| `hostil_dsf_05_cero_canales.dsf` | Igual: 0 canales. |
| `hostil_dsf_06_nueve_canales.dsf` | Igual: 9 canales (el máximo es 8). |
| `hostil_dsf_07_bloque_512mb_8_canales.dsf` | Igual, y sin pedir memoria: antes reservaba 4 GiB al empezar a leer. |
| `hostil_dsf_08_data_mas_corto_que_lo_declarado.dsf` | Igual: el bloque data es más corto que las muestras declaradas. |
| `hostil_dff_01_cabecera_truncada.dff` | No suena; la app salta a la siguiente. `ARCHIVO_CORRUPTO`. |
| `hostil_dff_02_frm8_desborda.dff` | Igual («la posición se desborda»). |
| `hostil_dff_03_bloque_u64max_menos_11.dff` | Igual, al instante (1 KB con un bloque de u64::MAX − 11; antes era un ciclo sin fin). |
| `hostil_dff_04_datos_longitud_cero.dff` | Igual: bloque de datos de 0 bytes. |
| `hostil_dff_05_cero_canales.dff` | Igual: 0 canales. |
| `hostil_dff_06_nueve_canales.dff` | Igual: 9 canales. |
| `hostil_dff_07_datos_mas_largos_que_frm8.dff` | Igual: el bloque de datos pasa del final que declara FRM8. |
| `hostil_dff_08_mas_de_256_bloques.dff` | Igual: más de 256 bloques. |
| `hostil_dff_09_mas_de_256_bloques_en_prop.dff` | Igual: más de 256 sub-bloques en PROP. |
| `hostil_dff_10_ciclo_de_prop.dff` | Igual: un sub-bloque de PROP que no deja avanzar (la posición se desborda). |
| `hostil_dff_11_fs_longitud_cero.dff` | Igual: el bloque FS es más corto que su valor. |

Los hostiles pueden aparecer en la biblioteca solo con su nombre de archivo (sin etiquetas):
leer sus metadatos también falla de forma limpia.

El nombre del archivo en `ARCHIVO_INCOMPLETO` sale de la ruta del descriptor que Android le
da al motor. Si Android no la expone, el aviso dice «pista N».
