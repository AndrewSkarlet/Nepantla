# PlaylistDJ: la consola de DJ

**Andrew probó la primera versión en su teléfono y funciona** (25 de diciembre de 2026). La segunda, con pantalla horizontal, rejilla de
golpes y efectos en bucle, está probada en la PC con sonidos generados y **falta probarla en un teléfono**. Es un experimento: no se ha
decidido si entra en la RC, y no debe retrasarla.

## Lo que pidió Andrew

Una consola para hacer mezclas, con scratches y efectos de sonido, apoyada en el BPM y la tonalidad. Sin prisa (25 dic 2026).

Después de probarla (25 dic 2026): en pantalla horizontal, con la medida de tiempo de VirtualDJ, y con los efectos en bucle, como los
aplausos de los dembow mexicanos, que a veces van muy juntos.

## Lo que hay hoy en el motor (leído en el código, sin medir)

- Una sesión toca una sola fila, con un búfer de cerca de 1 s: un scratch se oiría tarde. La consola lleva su propio mezclador y su
  propio flujo de AAudio, y calcula el audio en el momento.
- `tempo.rs` cambia velocidad y tono de 0.5× a 2×, solo hacia delante y con 120 ms de retardo. Sirve para mantener el tono, no para el
  scratch.
- Se pueden aprovechar `decodificador::abrir` y `decodificar` (todos los formatos), `remuestreo::crear` y `limitador::Limitador`.
- El BPM es un dato por canción. En qué momento cae cada golpe lo da `golpes()` de Cuiclatl 0.3.0.

## Cómo está hecha

Todo va en `motor/src/consola/`, sin tocar `sesion.rs` ni `salida/`. En la app, `ConsolaDj.kt` (lógica y JNI), `PantallaConsolaDj.kt`
y `ActividadConsola.kt`: una Activity aparte, porque va acostada y el resto de la app va de pie.

| Pieza | Qué hace |
|---|---|
| `cancion.rs` | La canción entera en memoria, en 16 bits y a la frecuencia de salida: 11.5 MB por minuto a 48 kHz, y hasta 15 minutos |
| `plato.rs` | El disco: suelto va a su velocidad; tocado sigue a la mano, también al revés |
| `filtros.rs` | Graves, medios y agudos (250 Hz y 2.5 kHz), filtro de una perilla y eco |
| `ritmo.rs` | La rejilla de golpes de cada canción, los ritmos de los bucles y el reloj que los lleva |
| `sonidos.rs` | Doce efectos calculados por el motor. Nada grabado ni ajeno |
| `mezclador.rs` | Crossfader, volumen y limitador. Corre en el callback: sin candados y sin pedir memoria (lo mira una prueba) |
| `android.rs` | Un flujo de AAudio propio, de baja latencia y con dos ráfagas de búfer |

- **Con el reproductor no comparte nada.** Pide el foco de audio, y el reproductor se pausa solo.
- **Al cambiar de salida o quitar los audífonos se para todo**, con las canciones y los controles en su sitio.
- **En segundo plano se para.** No tiene servicio propio, y Android la cortaría.
- **Velocidad de −20 % a +20 %, y el tono cambia con ella**, como en un disco.
- **La rejilla:** se busca al cargar, en segundo plano, y la canción ya se puede tocar mientras. Cuiclatl no dice cuál golpe empieza el
  compás, y a veces los pone medio golpe tarde: se corrige en «Rejilla». Lo corregido no se guarda.
- **Las dos ondas se dibujan a la velocidad que suenan.** Si las rayas de arriba y abajo coinciden, los golpes también.
- **«Sync» iguala la velocidad y junta los golpes.** Si la rejilla es dudosa (confianza menor de 0.6) solo iguala la velocidad, y lo dice.
  Si un BPM está al doble o a la mitad, toma lo que pida cambiar menos.
- **Los bucles siguen los golpes del plato que suena**, también si cambia de velocidad. Con la mano en el disco siguen a su paso, y al
  soltarlo se vuelven a juntar. Sin canción van a 110 BPM. Un ritmo dura un compás de cuatro golpes, y el más rápido da 16 por golpe.
- **El reloj de la pantalla es el de la canción**, no el del tiempo real: a +10 % corre más rápido.

## Cómo probarla en el teléfono

Ajustes › Acerca de › 7 toques en «Versión de la app» › Nepantla Depuración › PlaylistDJ.

- [ ] ¿Cabe todo en la pantalla acostada? ¿Se mueven fluidas las ondas?
- [ ] Cargar una canción en cada plato. ¿Cuánto tarda «Buscando los golpes»? ¿Las rayas caen en el bombo?
- [ ] «Sync» con las dos sonando: las rayas quedan parejas y se oyen juntas.
- [ ] Efectos: elegir «Dembow» o «Ráfaga» y tocar «Aplauso». ¿Va con la canción? ¿Y al cambiar la velocidad?
- [ ] Scratch en el disco y en la onda: ¿el sonido va pegado al dedo? ¿Y con un dedo en cada plato?
- [ ] Anotar qué dice abajo en «Rejilla»: búfer, CPU y cortes.
- [ ] Quitar los audífonos mientras suena: se para, y se puede seguir.
- [ ] Con música en el reproductor, tocar un plato: el reproductor se pausa.
- [ ] Con Bluetooth el sonido llega tarde: es del Bluetooth, y para scratch hay que usar cable o la bocina.

## Etapas

1. [x] Dos platos: scratch, velocidad, volumen, tres bandas, filtro, eco, crossfader, efectos e igualar BPM.
2. [x] Rejilla de golpes, ondas y tiempos, juntar los golpes, efectos en bucle y pantalla horizontal.
   [ ] Mantener el tono (con `tempo.rs`), loops de la canción, puntos de salto y guardar la rejilla corregida.
3. [ ] Mezclar desde una playlist, sugerir la siguiente por BPM y tonalidad, y grabar la mezcla.

## Corregido el 26 dic 2026 (motor 0.36.0)

Al quitar los audífonos o salir de la consola, la app podía cerrarse: la memoria de la salida se liberaba al instante, y un aviso atrasado de Android todavía podía
leerla. Ahora espera 10 ms antes de cerrar, el mezclador se quita con un candado y lo demás se guarda 5 s, como en el reproductor. Visto en el código: **el cierre no se
llegó a provocar**, y falta comprobarlo en un teléfono:

- [ ] Con los dos platos sonando, quitar los audífonos varias veces.
- [ ] Abrir y cerrar la consola 20 veces seguidas, con música puesta.

## Límites

- Las pistas de una hoja `.cue` o de una ISO de SACD no salen en la lista: la consola leería el archivo entero. Desde la interfaz 1.5.4 tampoco sale el disco entero.
- No usa ReplayGain ni el ecualizador de la app: el volumen de cada canción se empareja a mano.
- Cargar una canción la decodifica entera antes de poder tocarla.

Una mezcla de ejemplo, con música inventada: `NEPANTLA_DEMO=mezcla.f32 cargo test --lib consola::pruebas::demostracion -- --ignored`
(float de 32 bits, estéreo, 48 kHz).
