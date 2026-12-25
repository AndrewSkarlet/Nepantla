# PlaylistDJ: la consola de DJ

**Etapa 1 hecha y probada en la PC con sonidos generados** (25 de diciembre de 2026). Nadie la ha tocado en un teléfono: cuánto tarda
en responder, si se corta y cómo se siente el scratch están sin medir. Es un experimento: no se ha decidido si entra en la RC, y no
debe retrasarla.

## Lo que pidió Andrew

Una consola para hacer mezclas, con scratches y efectos de sonido, apoyada en el BPM y la tonalidad. Sin prisa (25 dic 2026).

## Lo que hay hoy en el motor (leído en el código, sin medir)

- Una sesión toca una sola fila, con un búfer de cerca de 1 s: un scratch se oiría tarde. La consola lleva su propio mezclador y su
  propio flujo de AAudio, y calcula el audio en el momento.
- `tempo.rs` cambia velocidad y tono de 0.5× a 2×, solo hacia delante y con 120 ms de retardo. Sirve para mantener el tono, no para el
  scratch.
- Se pueden aprovechar `decodificador::abrir` y `decodificar` (todos los formatos), `remuestreo::crear` y `limitador::Limitador`.
- El BPM es un dato por canción. No se sabe en qué momento cae cada golpe: se le pidió a Cuiclatl, y espera el sí de Andrew.

## Cómo está hecha

Todo va en `motor/src/consola/`, sin tocar `sesion.rs` ni `salida/`. En la app, `ConsolaDj.kt` (lógica y JNI) y `PantallaConsolaDj.kt`
(pantalla de prueba, no el diseño definitivo).

| Pieza | Qué hace |
|---|---|
| `cancion.rs` | La canción entera en memoria, en 16 bits y a la frecuencia de salida: 11.5 MB por minuto a 48 kHz, y hasta 15 minutos |
| `plato.rs` | El disco: suelto va a su velocidad; tocado sigue a la mano, también al revés |
| `filtros.rs` | Graves, medios y agudos (250 Hz y 2.5 kHz), filtro de una perilla y eco |
| `sonidos.rs` | Ocho efectos calculados por el motor. Nada grabado ni ajeno |
| `mezclador.rs` | Crossfader, volumen y limitador. Corre en el callback: sin candados y sin pedir memoria (lo mira una prueba) |
| `android.rs` | Un flujo de AAudio propio, de baja latencia y con dos ráfagas de búfer |

- **Con el reproductor no comparte nada.** Pide el foco de audio, y el reproductor se pausa solo.
- **Al cambiar de salida o quitar los audífonos se para todo**, con las canciones y los controles en su sitio.
- **En segundo plano se para.** No tiene servicio propio, y Android la cortaría.
- **Velocidad de −20 % a +20 %, y el tono cambia con ella**, como en un disco.
- **«Igualar BPM» solo iguala la velocidad.** Que los golpes caigan juntos es a mano. Si un BPM está al doble o a la mitad, toma lo que
  pida cambiar menos. El BPM sale de «Analizar mi música».

## Cómo probarla en el teléfono

Ajustes › Acerca de › 7 toques en «Versión de la app» › Nepantla Depuración › PlaylistDJ.

- [ ] Cargar una canción en cada plato y tocarlas a la vez. Anotar qué dice arriba: búfer, CPU y cortes.
- [ ] Scratch: ¿el sonido va pegado al dedo? ¿Y con un dedo en cada plato?
- [ ] «Igualar BPM», crossfader en Suave y en Corte, y cada control.
- [ ] Quitar los audífonos mientras suena: se para, y se puede seguir.
- [ ] Con música en el reproductor, tocar un plato: el reproductor se pausa.
- [ ] Con Bluetooth el sonido llega tarde: es del Bluetooth, y para scratch hay que usar cable o la bocina.

## Etapas

1. [x] Dos platos: scratch, velocidad, volumen, tres bandas, filtro, eco, crossfader, efectos e igualar BPM.
2. [ ] Alinear los golpes, mantener el tono (con `tempo.rs`), loops y puntos de salto. Los golpes ya los da Cuiclatl 0.2.0
   (`golpes()`, commit `d94381d`), como experimento sin confirmar por Andrew. Ese repositorio es privado, y mientras lo sea GitHub no
   compila una rama que dependa de él.
3. [ ] Mezclar desde una playlist, sugerir la siguiente por BPM y tonalidad, y grabar la mezcla.

## Límites

- Las pistas de una hoja `.cue` no salen en la lista: la consola lee el archivo entero.
- No usa ReplayGain ni el ecualizador de la app: el volumen de cada canción se empareja a mano.
- Cargar una canción la decodifica entera antes de poder tocarla.

Una mezcla de ejemplo, con música inventada: `NEPANTLA_DEMO=mezcla.f32 cargo test --lib consola::pruebas::demostracion -- --ignored`
(float de 32 bits, estéreo, 48 kHz).
