# symphonia-codec-aac 0.6.1 con un parche de Nepantla

## De dónde viene

Copia sin cambios de `symphonia-codec-aac` **0.6.1** tal como se publica en crates.io (proyecto
Symphonia, <https://github.com/pdeljanov/Symphonia>), salvo el cambio de abajo y este archivo. Se
quitaron solo los archivos que deja cargo al descomprimir (`.cargo-ok`, `.cargo_vcs_info.json`,
`Cargo.lock`). Core la usa en lugar de la de crates.io con `[patch.crates-io]` en `motor/Cargo.toml`.

## Licencia

**MPL-2.0** (Mozilla Public License 2.0), ver `LICENSE`. Es la licencia de Symphonia, no la de
Nepantla, y rige estos archivos aunque estén en este repositorio:

- Cada archivo conserva su encabezado de licencia y de autores originales; no se quita ni se cambia.
- Lo que se modifique aquí sigue bajo MPL-2.0, y su código fuente debe estar disponible para quien
  reciba la app (por eso vive en el repositorio y no se distribuye solo compilado).
- La MPL-2.0 es por archivo: no se extiende al resto de Core ni a la app.

## Qué se cambió y por qué

**Único cambio**: `src/aac/mod.rs`, en el elemento de relleno (`ID_FIL`), tipos de extensión
`EXT_SBR_DATA` (`0xd`) y `EXT_SBR_DATA_CRC` (`0xe`). Está marcado con un comentario «Nepantla:».

```diff
-                            0xd | 0xe => self.asc.sbr_present = true,
+                            0xd | 0xe => {
+                                self.asc.sbr_present = true;
+                                return unsupported_error("aac: SBR (HE-AAC)");
+                            }
```

**Por qué**: Symphonia solo decodifica AAC-LC. Si el archivo **declara** HE-AAC (señalización
explícita: AOT 5 o 29, o SBR en la configuración), Symphonia ya lo rechaza al crear el decodificador.
Pero si el archivo declara AAC-LC y lleva SBR dentro del flujo (señalización **implícita**: típico en
ADTS y en muchos MP4 de radio y podcasts), Symphonia anotaba `sbr_present` y seguía: sonaba solo el
núcleo AAC-LC, a la **mitad de la frecuencia de muestreo** y sin agudos (y en HE-AACv2, en mono, porque
el estéreo paramétrico viaja dentro del SBR). Nepantla no reproduce nada a medias: con el cambio, el
decodificador devuelve `Unsupported("aac: SBR (HE-AAC)")`, Core lo detecta al abrir la pista
(`decodificador::revisar_he_aac`, primeros 8 paquetes) y la rechaza con «Formato aún no compatible:
HE-AAC (SBR/PS)». Cuando Core tenga FFmpeg, estos archivos irán por ahí.

Pruebas: `motor/src/pruebas_formatos.rs` (`he_aac_implicito_se_rechaza_al_abrir`,
`aac_lc_se_sigue_leyendo_completo`) con `motor/pruebas/formatos/he_aac_implicito.aac`.

## Al actualizar Symphonia (revisar siempre)

Esta copia **no se actualiza sola**: mientras exista el `[patch.crates-io]`, subir la versión de
Symphonia en `motor/Cargo.toml` no cambia este lector, y si la versión nueva no coincide, cargo
avisa que el parche no se usa (y entonces el HE-AAC implícito volvería a sonar a medias).

1. Ver si la versión nueva ya rechaza o decodifica SBR (ver `PROPUESTA-SYMPHONIA.md`). Si sí, quitar
   esta carpeta y el `[patch.crates-io]`.
2. Si no, copiar de nuevo el crate de la versión nueva, reaplicar el cambio de arriba y actualizar
   la versión en este archivo.
3. En los dos casos, correr las pruebas de formatos (`cargo test pruebas_formatos`).
