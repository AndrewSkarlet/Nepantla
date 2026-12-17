# Perfiles de ecualizador de ejemplo (0.16.0 #1)

Los leen **el motor** (`ecualizador::pruebas::archivos_de_ejemplo_de_perfiles`) y **la app**
(`PerfilEqTest`): así la validación de los dos lados no se separa.

- `valido_*.json`: perfil v1 correcto.
- `error_<CODIGO>_*.json`: perfil que debe rechazarse con ese código (`FUERA_DE_RANGO`,
  `PERFIL_INVALIDO`, …; ver `motor/ECUALIZADOR.md`).
