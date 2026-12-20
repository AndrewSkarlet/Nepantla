package com.project.nepantla

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---------- Fila TEMPORAL de Ajustes: EQ por canción (0.16.0 #4D) ----------
//
// Desechable, visual mínimo: solo para probar en el teléfono el EQ por canción, álbum, playlist
// de origen y global hasta que exista la interfaz definitiva. Lee y escribe nepantla_eq.db fuera
// del hilo principal; el reproductor oye cada cambio (generación de AlmacenEq) y lo aplica en vivo.

// Perfiles de ejemplo para tener con qué probar
private val PERFILES_EJEMPLO_EQ = listOf(
    "Prueba: graves +6" to """{"version":1,"modo":"PARAMETRICO","parametrico":{"bandas":[{"tipo":"SHELF_BAJO","frecuencia_hz":120,"q":0.7071,"ganancia_db":6}]}}""",
    "Prueba: corte en medios" to """{"version":1,"modo":"PARAMETRICO","parametrico":{"bandas":[{"tipo":"PICO","frecuencia_hz":1500,"q":1,"ganancia_db":-9}]}}""",
    "Prueba: paso alto 200 Hz" to """{"version":1,"modo":"PARAMETRICO","parametrico":{"bandas":[{"tipo":"PASO_ALTO","frecuencia_hz":200,"q":0.7071}]}}"""
)

private class DatosEqTemporal(val perfiles: List<PerfilGuardado>, val asignaciones: AsignacionesEq)

private enum class NivelEqTemporal(val titulo: String) { CANCION("Canción"), ALBUM("Álbum"), PLAYLIST("Playlist de origen"), GLOBAL("Global") }

@Composable
internal fun ColumnScope.FilaEqPorCancionTemporal() {
    val context = LocalContext.current
    val alcance = rememberCoroutineScope()
    // Se refresca solo (la canción cambia, Core confirma el EQ): cada 1.5 s mientras se ve
    var pulso by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(1_500); pulso++ } }
    val actual = remember(pulso) { ReproductorNepantla.activo?.get()?.eqDeLaActual() }
    val item = actual?.first
    val contexto = item?.let {
        val m = it.mediaMetadata
        contextoEqDe(it.mediaId, m.albumTitle?.toString(), m.albumArtist?.toString(), m.artist?.toString(), it.playlistOrigen)
    }
    val generacion = remember(pulso) { AlmacenEq.generacion() }
    var datos by remember { mutableStateOf<DatosEqTemporal?>(null) }
    var aviso by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(contexto, generacion) {
        datos = withContext(Dispatchers.IO) {
            runCatching {
                val p = AlmacenEq.perfiles(context).listar()
                val a = AlmacenEq.asignaciones(context)
                DatosEqTemporal(p, contexto?.let(a::asignaciones) ?: AsignacionesEq(global = a.global()))
            }.getOrNull()
        }
    }

    fun asignar(nivel: NivelEqTemporal, perfil: PerfilGuardado?) {
        val c = contexto
        alcance.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    val a = AlmacenEq.asignaciones(context)
                    when (nivel) {
                        NivelEqTemporal.GLOBAL -> a.fijarGlobal(perfil?.id)
                        NivelEqTemporal.CANCION -> c?.mediaId?.let { a.fijarCancion(it, perfil?.id) }
                        NivelEqTemporal.ALBUM -> c?.album?.let { a.fijarAlbum(it, perfil?.id) }
                        NivelEqTemporal.PLAYLIST -> c?.playlist?.let { a.fijarPlaylist(it, perfil?.id) }
                    }
                }.exceptionOrNull()
            }
            // El global también es lo que edita la pantalla temporal y lo que oye el Laboratorio
            if (r == null && nivel == NivelEqTemporal.GLOBAL) AjustesAudio.reflejarEcualizadorGlobal(perfil?.perfil?.aJson() ?: "")
            aviso = if (r != null) "Error: ${r.message}" else "${nivel.titulo}: ${perfil?.nombre ?: "quitado"}"
            pulso++
        }
    }

    fun crear(perfiles: List<Pair<String, String>>) {
        alcance.launch {
            val creados = withContext(Dispatchers.IO) {
                runCatching {
                    val p = AlmacenEq.perfiles(context)
                    perfiles.count { (nombre, texto) ->
                        val perfil = PerfilEq.desdeJson(texto).valor
                        perfil != null && !p.nombreOcupado(nombre) && p.crear(nombre, perfil).ok
                    }
                }.getOrDefault(0)
            }
            aviso = "Perfiles creados: $creados"
            pulso++
        }
    }

    HorizontalDivider(Modifier.padding(vertical = 12.dp))
    Text("EQ por canción (temporal)", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
    Text(
        "Fila de prueba hasta la interfaz definitiva. Gana: playlist de origen > canción > álbum > global > ninguno.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(bottom = 6.dp)
    )
    Text(
        when {
            item == null -> "Nada en la cola"
            else -> "«${item.mediaMetadata.title ?: item.mediaId}»: " + (actual.second?.descripcion() ?: "(aún sin EQ calculado)")
        },
        style = MaterialTheme.typography.bodyMedium
    )
    val d = datos
    if (d == null) {
        Text("Cargando…", style = MaterialTheme.typography.bodySmall)
    } else {
        val niveles = buildList {
            if (contexto?.mediaId != null) add(NivelEqTemporal.CANCION)
            if (contexto?.album != null) add(NivelEqTemporal.ALBUM)
            if (contexto?.playlist != null) add(NivelEqTemporal.PLAYLIST)
            add(NivelEqTemporal.GLOBAL)
        }
        niveles.forEach { nivel ->
            val id = when (nivel) {
                NivelEqTemporal.CANCION -> d.asignaciones.cancion
                NivelEqTemporal.ALBUM -> d.asignaciones.album
                NivelEqTemporal.PLAYLIST -> d.asignaciones.playlist
                NivelEqTemporal.GLOBAL -> d.asignaciones.global
            }
            val nombre = id?.let { i -> d.perfiles.firstOrNull { it.id == i }?.nombre } ?: "—"
            val titulo = if (nivel == NivelEqTemporal.PLAYLIST) "Playlist «${contexto?.playlist}»" else nivel.titulo
            var menu by remember(nivel) { mutableStateOf(false) }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text(titulo, style = MaterialTheme.typography.bodyMedium)
                    Text(nombre, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Box {
                    TextButton(onClick = { menu = true }) { Text("Cambiar") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        d.perfiles.forEach { p ->
                            DropdownMenuItem(text = { Text(p.nombre) }, onClick = { menu = false; asignar(nivel, p) })
                        }
                        DropdownMenuItem(text = { Text(if (nivel == NivelEqTemporal.GLOBAL) "Ninguno" else "Quitar") }, onClick = { menu = false; asignar(nivel, null) })
                    }
                }
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = { crear(PERFILES_EJEMPLO_EQ) }) { Text("Crear perfiles de prueba") }
            FilledTonalButton(
                enabled = AjustesAudio.perfilEcualizador.isNotEmpty(),
                onClick = {
                    val n = d.perfiles.size + 1
                    crear(listOf("Mi EQ $n" to AjustesAudio.perfilEcualizador))
                }
            ) { Text("Guardar el EQ de abajo como perfil") }
        }
    }
    aviso?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp)) }
    HorizontalDivider(Modifier.padding(vertical = 12.dp))
}
