# PlaylistDJ: la consola de DJ

**Aún no hay código.** Al 25 de diciembre de 2026 solo están la revisión del motor y este diseño. Es un experimento: no se ha
decidido si entra en la RC, y no debe retrasarla.

## Lo que pidió Andrew

Una consola para hacer mezclas, con scratches y efectos de sonido, apoyada en el BPM y la tonalidad. Sin prisa (25 dic 2026).

## Lo que hay hoy en el motor (leído en el código, sin medir)

- Una sesión toca una sola fila, con un búfer de cerca de 1 s: un scratch se oiría tarde. La consola lleva su propio mezclador y su
  propio flujo de AAudio, y calcula el audio en el momento.
- `tempo.rs` cambia velocidad y tono de 0.5× a 2×, solo hacia delante y con 120 ms de retardo. Sirve para mantener el tono, no para el
  scratch.
- Se pueden aprovechar `decodificador::abrir` y `decodificar` (todos los formatos), `remuestreo::crear` y `limitador::Limitador`.
- El BPM es un dato por canción. No se sabe en qué momento cae cada golpe: se le pidió a Cuiclatl, y espera el sí de Andrew.

## Diseño

- Todo en una carpeta nueva, `motor/src/consola/`, sin tocar `sesion.rs` ni `salida/`.
- Cada plato guarda su canción decodificada en memoria, a la frecuencia de salida: el scratch necesita ir a cualquier punto y al revés.
  En 16 bits son unos 11.5 MB por minuto a 48 kHz, así que lleva un tope de duración.
- Las órdenes llegan al callback sin candados ni memoria nueva.
- El BPM se puede corregir a mano (puede salir al doble o a la mitad), y el primer golpe se marca a mano mientras no lo dé Cuiclatl.
- Los efectos de sonido los genera el motor: nada grabado ni ajeno.

## Etapas

1. [ ] Dos platos: scratch, velocidad, volumen, tres bandas, filtro, eco, crossfader, efectos e igualar BPM. Con una pantalla de prueba
   dentro de Nepantla Depuración, que está oculta.
2. [ ] Alinear los golpes, mantener el tono, loops y puntos de salto.
3. [ ] Mezclar desde una playlist, sugerir la siguiente por BPM y tonalidad, y grabar la mezcla.

## Por dónde seguir

Empezar por el mezclador en Rust y sus pruebas con tonos generados. Después, AAudio, JNI y la pantalla de prueba. Antes de conectar la
salida, mirar si ya se unió la 0.34.2, que cambia `salida/aaudio.rs`.
