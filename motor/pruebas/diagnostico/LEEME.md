# Contrato de la sección `dsd` (0.20.0)

`foto_dsd.json`: recorte de `nativeEstado()` con una pista DSD sonando. Lo leen las dos partes para
que la sección no se pierda en el camino:

- **motor**, `dsd_en_la_foto_mientras_suena_y_por_pista`: la foto real trae exactamente estos campos.
- **app**, `InformeDsdTest`: con esta foto, el `.nadreport` y el `.txt` exportados traen la sección.

Los valores son inventados; importan los nombres y los tipos.

# Contrato de `cadena.fuente` (0.21.0)

`fuentes.json`: por archivo de `../formatos`, lo que dice `Sesion::cadena()` de la fuente ya sonando.
El **motor** (`la_cadena_dice_que_fuentes_tienen_perdida`) lo compara con la cadena real y la **app**
(`ModosAudioTest`) arma con él el texto de la pestaña Audio. Aquí los valores sí son los reales.
