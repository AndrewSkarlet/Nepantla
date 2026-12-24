# Ecualizador v1 de Nepantla Core (0.13.0)

Código: `src/ecualizador.rs` (filtros, perfil, procesamiento) y su enganche en `src/sesion.rs`.

## Dónde va

```
decodificador → a estéreo + ReplayGain + margen → remuestreador (SoXR) → ECUALIZADOR → limitador → entero 32/16 bits → búfer → AAudio
```

- A la **frecuencia de salida**, después del remuestreador: todas las pistas de una cadena gapless salen
  a esa frecuencia, así que los coeficientes no cambian y el estado de los filtros cruza la frontera sin
  clics (prueba: `ecualizador_activo_sigue_sin_cortes_entre_pistas_y_no_es_bit_perfecto`).
- Vive **con la salida**: si la frecuencia de salida cambia, la salida se reabre (no hay gapless) y el
  ecualizador se crea de nuevo a la frecuencia nueva.
- **Estéreo**: el downmix ITU a estéreo es anterior. El estado de los filtros es por canal (listo para más).
- Biquads RBJ (Audio EQ Cookbook) en **f64**, forma directa transpuesta II, en cascada.

## Comportamiento

| Situación | Qué hace |
|---|---|
| Sin perfil, `activo: false` o perfil **plano** | Se salta: las muestras salen intactas y sin copia (bit-perfect posible) |
| Mover ganancia, frecuencia, Q o preamp (misma estructura) | Rampa de parámetros de 30 ms; coeficientes cada 32 frames, preamp por muestra |
| Cambiar tipos, número de bandas o modo; encender o apagar | Fundido cruzado de 30 ms (cadena vieja o señal seca → nueva) |
| Cambio a mitad de un fundido | Si es de la misma estructura va por rampa; si no, se aplica al terminar el fundido |
| Búsqueda | El estado de los filtros vuelve a cero (el audio anterior ya no sigue) |
| Silencio largo | Estados bajo 1e-30 pasan a 0 (sin números subnormales) |
| EQ activo | Limitador (techo −0.3 dBFS) en la pista; a 16 bits, dither TPDF; `bit_perfecta: false` en las transiciones |

**Plano** = todas las bandas de pico o shelf a 0 dB y preamp efectivo 0 dB, sin filtros de paso alto, paso
bajo, paso banda, notch ni paso todo (estos cambian las muestras aunque no tengan ganancia).

**Limitador**: aunque el preamp automático deja |H(f)| ≤ 0 dB, el pico en el tiempo puede subir (la fase
cambia el factor de cresta). Con el EQ activo se usa el limitador que ya existía (techo −0.3 dBFS,
anticipación de 1.5 ms, camino rápido en reposo):

- Si la pista empieza con el EQ activo, el limitador va desde el principio.
- Si el EQ se **enciende a mitad de pista**, el limitador entra en ese mismo trozo. En reposo deja pasar las
  mismas muestras, solo 1.5 ms después: ese trozo escribe 1.5 ms menos en el búfer, pero no se pierde ni
  se repite ninguna muestra (el búfer va adelantado), así que no hace falta fundido.
- Si el EQ se **apaga a mitad de pista** y el limitador estaba solo por él, entrega su anticipación y sale:
  la pista vuelve a ser bit-perfect (no sigue tocando picos sobre −0.3 dBFS). Si el limitador está por el
  remuestreo, se queda.
- Al terminar la pista, su anticipación se entrega también sin remuestreo.

**bit_perfecta**: se marca al entrar la pista al búfer (~1 s antes de oírse). Si el EQ se enciende en ese
segundo, la transición de esa pista no lo refleja.

**Latencia de los controles (búfer adaptable)**: el EQ corre en el hilo de decodificación, que va
adelantado por el búfer (1 s). Mientras la app avisa que la pantalla del EQ está abierta, el decodificador
deja solo **200 ms** en el búfer (**400 ms** con APE y DSD, de bloques pesados): un ajuste se oye en
~200 ms más el búfer de AAudio. El anillo no cambia de tamaño (es un límite al escribir) y el callback no
se toca. Al abrir la pantalla, lo que ya estaba en el búfer (≤1 s) se vacía una vez.

- El aviso vale **30 s**: la app lo renueva antes (cada ~10 s). Si deja de renovarlo (se cerró mal o la app
  murió), el búfer vuelve solo a 1 s.
- Con el búfer bajo, la cola del remuestreador espera a la pista siguiente hasta que queden 100 ms (la
  mitad de lo que se deja) en lugar de 250 ms; si no, se vaciaría de inmediato y la siguiente ya no podría
  seguir con el mismo remuestreador (frontera continua).
- Costo: el hilo despierta ~10 veces por segundo en lugar de ~2, solo con la pantalla abierta.
- La foto del motor dice el objetivo: `"bufer_objetivo_ms"` (1000, 200 o 400).

## Perfil v1 (JSON)

```json
{
  "version": 1,
  "activo": true,
  "modo": "GRAFICO",
  "preamp": {"modo": "AUTOMATICO"},
  "grafico": {"ganancias_db": [0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0]},
  "parametrico": {"bandas": [
    {"tipo": "PICO", "frecuencia_hz": 1000, "q": 1.0, "ganancia_db": 3.0, "activa": true}
  ]}
}
```

| Campo | Valores | Notas |
|---|---|---|
| `version` | `1` | Obligatorio. Otra versión → error `VERSION_DESCONOCIDA` |
| `activo` | `true` / `false` | Opcional (true). `false` = se salta |
| `modo` | `GRAFICO` / `PARAMETRICO` | Solo suena la sección del modo; la otra se conserva (cambiar de modo no pierde ajustes) |
| `preamp` | `{"modo": "AUTOMATICO"}` o `{"modo": "MANUAL", "db": x}` | Opcional (automático). Manual: −24 … +12 dB |
| `grafico.ganancias_db` | 12 valores, −12 … +12 dB | Otra cantidad es `BANDAS_NO_ADMITIDAS`. Los de 10 los convierte la app |
| `parametrico.bandas` | hasta 16 | Ver la tabla de tipos |
| `banda.tipo` | ver abajo | |
| `banda.frecuencia_hz` | 20 … 20 000 | En tiempo de ejecución no pasa de 0.45 × la frecuencia de salida |
| `banda.q` | 0.1 … 10 (notch hasta 30) | Opcional: 0.7071 (Butterworth) |
| `banda.pendiente` | 0.1 … 1.0 | Solo shelves: pendiente S de RBJ en lugar de Q (1 = la más empinada sin sobrepaso) |
| `banda.ganancia_db` | −15 … +15 | Solo pico y shelves; en los demás se ignora |
| `banda.activa` | `true` / `false` | Opcional (true). Inactiva: se valida pero no suena |

- Los **campos desconocidos se ignoran** (un perfil más nuevo con campos extra sigue sirviendo si su versión es 1).
- Un valor fuera de rango es un **error** (`FUERA_DE_RANGO`), no se ajusta en silencio, y no cambia nada.
- Otros errores: `JSON_INVALIDO`, `SIN_VERSION`, `PERFIL_INVALIDO` (tipo desconocido, falta un campo),
  `FALTA_SECCION`, `BANDAS_NO_ADMITIDAS`, `DEMASIADAS_BANDAS`.
- Texto vacío = sin ecualizador.

### Modo gráfico

12 bandas de pico (0.32.0): 25, 45, 80, 140, 250, 450, 800, 1400, 2500, 4500, 8000 y 14 000 Hz, con Q = 1.71. Están a la misma
distancia (0.83 de octava), así que se suman parejo: todas a +6 dB dan un pico de unos 9 dB, casi como las 10 de antes (`las_12_bandas_se_suman_parejo`).

Hasta la 0.31.0 eran 10, de una octava, de 31.25 Hz a 16 kHz. La app convierte esos perfiles al leerlos (`aDoceBandas`, `PerfilEq.kt`).

### Tipos del paramétrico y Equalizer APO / AutoEq

| `tipo` | Filtro (RBJ) | Usa | APO |
|---|---|---|---|
| `PICO` | Campana | f, Q, ganancia | `PK` |
| `SHELF_BAJO` | Low shelf | f, Q o pendiente, ganancia | `LSC` |
| `SHELF_ALTO` | High shelf | f, Q o pendiente, ganancia | `HSC` |
| `PASO_BAJO` | Low-pass 2.º orden | f, Q | `LPQ` (`LP` = `LPQ` con Q 0.7071) |
| `PASO_ALTO` | High-pass 2.º orden | f, Q | `HPQ` (`HP` = `HPQ` con Q 0.7071) |
| `PASO_BANDA` | Band-pass, pico de 0 dB | f, Q | `BP` |
| `NOTCH` | Notch | f, Q | `NO` |
| `PASO_TODO` | All-pass (solo fase) | f, Q | `AP` |

`TipoFiltro::codigo_apo()` y `TipoFiltro::desde_codigo_apo()` llevan esta tabla en el código. El
importador y el exportador están en la app (`ApoEq.kt`, 0.16.0 #3; ver `docs/CONTRATO_INTERFAZ.md`):
`Preamp:` → preamp manual (sumados, como en APO), `BW Oct` → Q, `LP`/`HP` → Q 0.7071. Se rechazan
`LS`/`HS` sin "C" (frecuencia central en vez de esquina) y `LS x dB` (pendiente en dB/octava): no
tienen equivalente directo aquí.

### Preamp

- **Automático**: −máx(0, pico de |H(f)|) de toda la cascada a la frecuencia de salida. El pico se busca
  en 512 frecuencias logarítmicas (10 Hz … 0.49·fs) más los centros de las bandas; así cuenta que bandas
  vecinas se sumen. Solo cortes → 0 dB.
- **Manual**: exactamente el valor pedido (puede saturar: el limitador lo atrapa).
- **Adaptativo** (solo con automático, #2.14): el automático mira la respuesta en frecuencia, pero en
  masters muy recortados el pico real tras el EQ puede pasar de 0 dBFS (al quitar contenido, los picos
  que el recorte había aplanado reaparecen; también con cortes). El motor mide el pico de cada trozo
  ecualizado y, si con la ganancia actual pasaría del techo del limitador (−0.3 dBFS), baja el preamp lo
  justo. La rampa (hasta 50 ms) termina **antes** de la primera muestra que se pasaría, porque el trozo
  entero está a la vista: el limitador casi no trabaja. Nunca baja de −12 dB y **nunca sube a mitad de
  pista**: vuelve a 0 dB (con rampa) al empezar otra pista o al cambiar de perfil, y se mide de nuevo.
  La foto y el informe dicen `preamp_adaptativo_db`, `preamp_adaptativo_origen` (`NINGUNO` o
  `MEDICION` o `MEMORIA`) y `preamp_total_db`.
- **Memoria por canción y perfil** (0.13.0, #3.7): la app recuerda el preamp adaptativo de cada canción
  con cada perfil y lo manda en la petición por pista (`eq_adaptativo_db` y `eq_perfil` en el JSON de
  `ganancia`). `eq_perfil` es el hash del texto del perfil: FNV-1a de 64 bits sobre sus bytes UTF-8, en 16
  cifras hexadecimales (`ecualizador::hash_perfil`; la app calcula el mismo). Core lo usa solo con headroom
  automático y si el hash es el del perfil vigente; entonces la pista arranca **de golpe** en ese valor (en
  la frontera, como ReplayGain por pista): ni el primer exceso ni la bajada audible. Si mide algo más bajo,
  baja como siempre. La foto ligera trae `eq_adaptativo` (`pista_token`, `db`, `origen`, `perfil_hash`)
  para que la app guarde lo medido.
  En la app (`MemoriaAdaptativo.kt`, #3.8): base `nepantla_eq_adaptativo.db`, una fila por canción
  (id de MediaStore) y perfil; solo guarda una medición (`origen` `MEDICION`) más baja que lo recordado;
  hasta 10 000 filas, y al pasarse borra las de uso más antiguo.

### Para después (sin cambiar este formato)

- **EQ por canción o por playlist**: la app elige qué perfil mandar; el motor podrá recibir un perfil por
  pista junto con la pista siguiente (como hoy recibe `ganancia`) y cambiarlo en la frontera con el
  fundido. Campos como `id` o `nombre` se pueden agregar ya: el motor los ignora.

## API

- JNI `nativeFijarEcualizador(perfil)` → `{"ok": true, "ecualizador": {resumen}}` o `{"error": {"codigo", "mensaje"}}`.
- JNI `nativePantallaEcualizador(abierta)`: la app avisa que la pantalla del EQ se abrió (renovar cada
  ~10 s; vale 30 s) o se cerró. Baja el búfer a 200/400 ms.
- Foto del motor (`estado()`): `"ecualizador": {"version", "activo", "plano", "modo", "bandas",
  "preamp_automatico", "preamp_db", "pico_db", "frecuencia_referencia", "detalle", "en_fundido"}`; el
  informe del motor (esquema 4) lleva ese mismo bloque, `"bit_perfecta"` y `"dsp"` ACTIVO/INACTIVO.

## Pruebas

`cargo test --lib ecualizador` (módulo) y `cargo test --lib pruebas_cadena::ecualizador` (cadena).
Costo en la PC: `cargo test --release --lib -- --ignored costo --nocapture` (≈ 60 ns por frame estéreo
con 12 bandas; en el teléfono hay que medirlo).
