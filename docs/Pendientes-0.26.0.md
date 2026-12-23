# Pendientes de la 0.26.0

**Nada de esto está programado.** Los anteriores siguen en [Pendientes-0.23.0.md](Pendientes-0.23.0.md); cómo funciona el
perfil por salida, en [CONTRATO_INTERFAZ.md](CONTRATO_INTERFAZ.md) («Motor 0.26.0»).

## Qué se probó en los teléfonos

| Teléfono | Salida | Hardware leído |
|---|---|---|
| LG G8 con LineageOS | Altavoz, cable y DAC USB KT | 16 bits |
| Motorola | Altavoz, EarPods y DAC USB KT | 32 bits |
| Cualquiera | **Bluetooth** | **Sin probar** |

## 1 · Bluetooth

Falta ver qué formato se lee, y si el perfil se corrige al cambiar de códec (LDAC, AAC, SBC…) con los mismos audífonos.
Lo que se lee es lo que Android entrega antes del códec, no lo que llega a los audífonos.

## 2 · G8 con DAC USB: la salida de 24 bits y 96 kHz que no se usa

Con el DAC USB KT conectado al G8 aparece una salida de **24 bits y 96 kHz**, pero lo que suena no pasa por ella: el flujo
de Core sale a 16 bits. Queda para cuando se retome la **salida directa**.

Por averiguar entonces:

- Qué salida es (nombre, banderas y dispositivo en `dumpsys media.audio_flinger` y `media.audio_policy`).
- Si una app la puede abrir con la API pública, o si solo la usa el sistema.
- Si el DAC recibe de verdad 24 bits a 96 kHz por ahí. En la 0.12.0 la salida directa del G8 a 352.8 y 384 kHz no servía
  de nada: el DAC interno recibía 16 bits a 48 kHz igual ([SalidaDirecta-0.12.0.md](SalidaDirecta-0.12.0.md)). Con un DAC
  USB no se ha medido.
