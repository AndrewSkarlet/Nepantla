# Pendientes de la 0.23.0

**Nada de esto está programado.** Es lo que quedó por decidir al hacer el crossfade, con lo que ya se analizó.
Lo que sí hace la 0.23.0 está en [CONTRATO_INTERFAZ.md](CONTRATO_INTERFAZ.md).

| # | Pendiente | Qué falta para empezar |
|---|---|---|
| 1 | Crossfade entre pistas de distinta frecuencia en «Seguir pista» (dos salidas) | Medir en los teléfonos (abajo) |
| 2 | Opciones de salida con DAC, sin BitPerfect | Decidir cuál, y sus textos |
| 3 | Modo BitPerfect | Decidir qué lo activa |
| 4 | Buscar en la que sale justo antes de que empiece el fundido | Ver si molesta |

---

# 1 · Crossfade entre frecuencias distintas

## Cuándo hace falta

Solo en Avanzado con **«Seguir pista»** (frecuencia o bits). En Automático y Manual todas las pistas salen a
la frecuencia del mezclador, así que el crossfade entre 44.1, 96 kHz o DSD **ya funciona**: cada una lleva su
remuestreo. En «Seguir pista» también funciona si las dos coinciden en frecuencia y formato.

Hoy, si no coinciden: el paso automático espera a que acabe la primera y reabre la salida; «siguiente» y
«anterior» la apagan en 8 ms y reabren (`cruce::misma_salida`, `Sesion::callar_para_saltar`).

## Las dos formas

| | Convertir la que entra a la frecuencia abierta | Dos salidas a la vez |
|---|---|---|
| Mezcla | En el motor: exacta, con limitador | La hace Android, sin nuestro limitador |
| Frecuencia de la que entra | La de la anterior durante toda la canción, o reabrir a media canción (corte) | La suya desde el principio |
| Consumo | Un remuestreo más | Dos flujos y dos búferes mientras dura |
| Código | Poco | Bastante: hoy la sesión tiene una sola salida |
| Problema de fondo | Deja de ser «Seguir pista», y se arrastra: la siguiente también entraría en esa frecuencia | Depende del teléfono y del DAC |

**Elegida: dos salidas.** Convertir queda descartada porque rompe lo que promete el modo.

## Riesgos de las dos salidas

**Medido en este proyecto** ([SalidaDirecta-0.12.0.md](SalidaDirecta-0.12.0.md),
[Propuesta-ModosSalida-0.13.0.md](Propuesta-ModosSalida-0.13.0.md)):

- **LG G8 (DAC dedicado), por encima de 192 kHz**: Android usa la salida directa (`direct_pcm`), que admite
  **una sola** abierta. La segunda cae al mezclador (`deep_buffer`), y la directa tarda ~0.6 s en soltarse
  después de cerrarla. Afecta a DSD (352.8 / 384 kHz) y a PCM de esas tasas.
- **LG G8 hasta 192 kHz**: todo va al mezclador, a 48 kHz y 16 bits. Dos salidas caben.
- **Motorola con DAC USB**: el mezclador **sigue la tasa** de lo que suena, hasta 96 kHz (44.1 → 48).
- **Motorola, altavoz**: mezclador fijo a 48 kHz.

**Sin medir (son la razón de no empezar todavía):**

- Con un DAC que sigue la tasa, qué hace Android con dos flujos de tasas distintas. Puede dejar el DAC en la
  de la primera y convertir la segunda **toda la canción**, o cambiar la tasa a media mezcla con un chasquido.
- Si el volumen o la latencia cambian con dos flujos en baja latencia, y si el segundo cae a otra ruta.
- Con BitPerfect de Android (API 34) solo puede haber un flujo; ahí el crossfade va anulado de todos modos.

**Saturación:** sin limitador después de la suma, la curva natural puede pasar de 0 dBFS hasta 3 dB. Con dos
salidas hay que usar siempre la **lineal** (las ganancias suman 1, nunca satura); a cambio, a la mitad el nivel
baja unos 3 dB.

## Cómo hacerlo

1. **Medir primero** con lo que ya hay más un flujo de prueba (sin tocar la reproducción): dos flujos AAudio a
   44.1 y 96 kHz a la vez, en el altavoz y en el DAC USB del Motorola, y en los audífonos del G8. Mirar
   `dumpsys media.audio_flinger` (qué hilo lleva cada uno y a qué tasa) y escuchar si hay chasquido.
2. **Motor · estado por salida.** Hoy `Sesion::compartido` (posición, pausa, corte, fundidos) es de la sesión,
   que solo tiene una `SalidaAbierta`. Hay que mover a cada salida lo que el callback usa, y dejar en la sesión
   lo que ve la interfaz (qué pista se oye y su posición), que pasa a leerse de la salida **nueva**. Pausar,
   el reposo por pausa larga, desconexión y detener tienen que ir a las dos.
3. **Motor · la que sale.** Al empezar, la `Voz` de la que sale (`sesion/cruce.rs`) se queda con la salida vieja
   en su propio hilo: sigue escribiendo hasta que acaba su bajada y cierra el flujo. La cadena abre la salida
   nueva como en `REINICIALIZACION_BACKEND`, pero **sin** esperar a que la vieja termine.
4. **Motor · las ganancias.** Cada salida aplica la suya (`Fundidos::ganancia`, curva lineal) antes de su
   nivelador. La bajada empieza cuando el callback nuevo consume su primer frame, no antes: si la salida nueva
   tarda en abrir, la vieja sigue a volumen completo y no queda un hueco. No hace falta alinear por muestra:
   son dos canciones distintas.
5. **Buscar durante el fundido**: solo se toca la salida nueva. Se reutiliza lo de `relevar` y
   `rehacer_desde`, que ya trabajan con un solo búfer.
6. **AAudio**: el flujo que sale no se puede estacionar para reutilizarlo (`salida/aaudio.rs`, `ESTACIONADO`)
   mientras suena; se cierra al terminar.
7. **Cuándo no**: alguna de las dos pasa de 192 kHz, la segunda no abre, o Android la abre a otra tasa. Entonces
   la primera se apaga con su fundido, se reabre, y la segunda entra con el suyo, **sin mezclarse**. El informe
   lo dice con su motivo.
8. **Pruebas**: la salida simulada (`pruebas_cadena.rs`) ya guarda varias aperturas; hay que anotar cuándo se
   consume cada frame para comprobar que las dos bajan y suben a la vez. Casos: buscar, pausar, saltar otra
   vez, desconectar el DAC a media mezcla, la segunda que no abre, y más de 192 kHz.
9. **App**: nada nuevo; `pista_actual` y `posicion_ms` siguen cambiando al empezar a oírse la nueva.

---

# 2 · Salida con DAC, sin BitPerfect

Para quien usa un DAC y quiere elegir qué le llega, sin el modo BitPerfect. Dos formas, no excluyentes:

- **A. Seguir pista, con advertencia.** Ya existe en Avanzado (frecuencia y bits). Faltaría ofrecerla al
  conectar un DAC y avisar de lo que cuesta: al cambiar de frecuencia la salida se reabre (sin gapless ni
  crossfade), y Android puede convertir de todos modos si su mezclador va a otra tasa.
- **B. Fijar frecuencia y bits.** También existe en Avanzado (`frecuencia_fija`, bits de 16, 32 y float; 24
  sigue en «Próximamente»). Con todo a una misma salida hay gapless y crossfade siempre, a cambio de
  remuestrear lo que no coincida. Lo natural es fijar la máxima que el DAC siga de verdad.

**Lo que ya se sabe:**

- Lo que Android **declara** del DAC no sirve para decidir (`AudioDeviceInfo`, `isDirectPlaybackSupported`): hay
  que medirlo. El del Motorola sigue hasta 96 kHz, y a 44.1 kHz abre a 48.
- El motor ya cae solo a la frecuencia del mezclador, o a otro formato, si Android no abre lo pedido
  (`FRECUENCIA_SALIDA_DEGRADADA`, `FORMATO_SALIDA_DEGRADADO`): la advertencia puede apoyarse en eso.
- Hoy el ajuste es **global**, no por dispositivo: con una frecuencia fija para el DAC, el altavoz también iría a
  ella. Lo correcto sería guardarlo por dispositivo.

**Por decidir:** A, B o las dos; si se guarda por DAC; dónde va la advertencia y su texto.

Mientras tanto, la salida sigue como está: por el mezclador, a su frecuencia.

---

# 3 · Modo BitPerfect

**Hecho en la interfaz 0.13.0**: un botón que lo une al USB exclusivo (`docs/ESTADO-usb.md`). Lo de abajo es lo que se pensaba antes.

La app no tiene ese modo: «BitPerfect» es solo un texto. La regla acordada (con él se anulan el crossfade, la
velocidad y el tono) ya está hecha y se prueba con un interruptor temporal (`bitperfect_prueba`). Falta decidir
**qué lo activa**: un modo nuevo en Ajustes, o que la app lo deduzca cuando la canción sale sin tocar. Con lo
segundo, una canción sin EQ ni ReplayGain a la frecuencia del mezclador no tendría crossfade nunca.

---

# 4 · Buscar en la que sale, justo antes del fundido

El motor escribe hasta 1 s por delante. Si se busca en la canción que suena en ese último segundo antes de que
el fundido empiece a **oírse**, la mezcla ya está hecha y la app reabre la canción en la posición pedida, con un
corte breve. Ya pasaba con gapless. Durante el fundido, en cambio, buscar no corta nada.
