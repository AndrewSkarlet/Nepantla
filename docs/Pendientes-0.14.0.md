# Pendientes para la 0.14.0

Lo que quedó fuera de la 0.13.0 (decidido el 14-12-2026), en orden de prioridad.

1. **Guardar la cola y la posición** (primera prioridad). Si Android mata el proceso, hoy se pierden: no lo
   hace nadie (ni Core ni Media3). Al volver, la app debe recuperar la cola, la pista y la posición.
2. **Regla de salida y modos Automático / Manual / Avanzado** (`docs/Propuesta-ModosSalida-0.13.0.md`, diseño
   aprobado). Depende de:
   - el resumen del perfil del dispositivo que exportará la Sonda (pendiente de la Sonda);
   - que la app pida `bits_16` con ese perfil (hilo de 16 bits → 16 con dither TPDF; Core ya lo acepta);
   - las pruebas de batería para «Ligero» (SoXR calidad media).
3. **Velocidad y tono en Core** (hoy visibles, deshabilitados, «Próximamente»).
4. **Formatos con FFmpeg**: HE-AAC / HE-AACv2, AC-3 / E-AC-3, AMR y 3GP (hoy «Formato aún no compatible»).
5. **Pantalla final del ecualizador** (la diseña el dueño) y **EQ por canción o playlist**, cuando existan las
   playlists avanzadas.
6. **Proponer a Symphonia** el cambio del lector AAC (`motor/terceros/symphonia-codec-aac/PROPUESTA-SYMPHONIA.md`,
   borrador sin enviar).
