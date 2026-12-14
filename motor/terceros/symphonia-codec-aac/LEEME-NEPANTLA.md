# symphonia-codec-aac 0.6.1 con un parche de Nepantla

Copia de `symphonia-codec-aac` 0.6.1 (crates.io, licencia MPL-2.0: ver `LICENSE`) que Core usa con
`[patch.crates-io]` en `motor/Cargo.toml`.

**Único cambio** (`src/aac/mod.rs`, elemento `ID_FIL`): cuando aparecen datos SBR (`EXT_SBR_DATA` o
`EXT_SBR_DATA_CRC`), el decodificador devuelve `Unsupported("aac: SBR (HE-AAC)")`. El original solo
anotaba `sbr_present` y seguía decodificando el núcleo AAC-LC: el HE-AAC con señalización implícita
(ADTS, y MP4 que declara AAC-LC) sonaba a la mitad del ancho de banda. Core lo detecta al abrir la pista
y lo rechaza con «Formato aún no compatible» (0.13.0). El HE-AAC con señalización explícita ya lo rechazaba
Symphonia al crear el decodificador.

Al actualizar Symphonia: volver a copiar el crate y reaplicar el cambio, o quitar el parche si Symphonia
ya rechaza (o decodifica) SBR.
