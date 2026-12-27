package com.project.nepantla

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.lifecycle.compose.LifecycleStartEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

// ---------- Ajustes › Extensiones ----------

@Composable
internal fun AjustesExtensiones() {
    val context = LocalContext.current
    val alcance = rememberCoroutineScope()
    val elegirImagen = rememberSelectorDeImagen()
    // Al volver a la app: se pudo instalar o quitar una
    var externas by remember { mutableStateOf<List<ExtensionExterna>?>(null) }
    LifecycleStartEffect(Unit) {
        val busca = alcance.launch { externas = withContext(Dispatchers.IO) { Extensiones.externas(context) } }
        onStopOrDispose { busca.cancel() }
    }

    SeccionDeFilas("Visualizadores") {
        Visualizador.entries.forEach { v ->
            fila(v.clave) { FilaInterruptor(v.titulo, v.detalle, Extensiones.encendida(v), icono = v.icono) { Extensiones.cambiar(v, it) } }
        }
    }
    if (Extensiones.encendida(Visualizador.IMAGEN)) SeccionDeFilas("Tu imagen") { opcionesDeImagen(context, elegirImagen) }
    if (Extensiones.visualizadores.isNotEmpty()) SeccionDeFilas("Todos los visualizadores") { opcionesDeTodos() }
    TarjetaFuncion("Cómo se ven") {
        Parrafo("En el reproductor, toca los tres puntos y luego «Visualizador». Desliza a los lados para cambiar entre los que tengas encendidos.")
        Parrafo("Solo miran la música: no cambian cómo suena. La pantalla se queda encendida mientras uno está abierto, así que gastan más batería.")
    }
    val permisoDeVideo = rememberPermisoDeVideo()
    SeccionDeFilas("Videos musicales") {
        fila("video") {
            FilaInterruptor("Video en el reproductor", "Si junto a la canción hay un video con su mismo nombre, se ve mientras suena", PreferenciasVisuales.videoCancion, icono = R.drawable.ic_movie) {
                PreferenciasVisuales.cambiarVideoCancion(it)
            }
        }
        if (PreferenciasVisuales.videoCancion && permisoDeVideo != null) fila("permisoVideo") {
            FilaAjuste("Permitir ver los videos", "Android lo pide aparte. Sin él se ven los de las carpetas elegidas", icono = R.drawable.ic_shield, onClick = permisoDeVideo) {
                Icon(painterResource(R.drawable.ic_chevron_right), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    externas?.let { lista ->
        SeccionDeFilas("De otras apps") {
            if (lista.isEmpty()) fila("ninguna") { FilaAjuste("No tienes ninguna instalada", "Son apps aparte. Al instalar una, aparece aquí") }
            lista.forEach { e ->
                fila(e.componente) {
                    FilaAjuste(e.nombre, e.detalle ?: e.componente.packageName, icono = R.drawable.ic_grid, onClick = {
                        if (!Extensiones.abrir(context, e)) Toast.makeText(context, "No se pudo abrir ${e.nombre}", Toast.LENGTH_SHORT).show()
                    }) { Icon(painterResource(R.drawable.ic_chevron_right), null, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
        TarjetaFuncion("Las de otras apps") {
            Parrafo("Son apps aparte. Nepantla no las revisa ni responde por lo que hagan: instalarlas y usarlas es responsabilidad tuya.")
            Parrafo("Instala solo las de alguien en quien confíes, y mira qué permisos piden. Nepantla no les presta los suyos ni les entrega tu biblioteca, tu historial o tus listas, pero cada una puede hacer lo que tú le permitas en Android.")
            Parrafo("Para quitarle un permiso o desinstalarla: Ajustes de Android › Aplicaciones.")
        }
    }
}

// Las de «Tu imagen»: aquí y en la hoja del propio visualizador
internal fun FilasDeSeccion.opcionesDeImagen(context: Context, elegirImagen: () -> Unit) {
    // `version` avisa que se escogió o se quitó una
    val propia = ImagenVisual.version >= 0 && ImagenVisual.hay(context)
    fila("elegir") {
        FilaAjuste("Escoger la imagen", if (propia) "Ahora se ve la que escogiste" else "Ahora se ve la portada de cada canción", icono = R.drawable.ic_image, onClick = elegirImagen)
    }
    if (propia) fila("portada") {
        FilaAjuste("Volver a la portada", "Quita tu imagen y usa la portada de cada canción", icono = R.drawable.ic_restablecer, onClick = { ImagenVisual.quitar(context) })
    }
    fila("fuente") {
        FilaControl("Con qué se mueve", AjustesVisual.fuente.ayuda) {
            GrupoConectado(
                opciones = FuenteVisual.entries.map { it.titulo }, seleccion = AjustesVisual.fuente.ordinal, fondoSinElegir = colorSobreTarjeta(),
                onSeleccion = { AjustesVisual.cambiarFuente(FuenteVisual.entries[it]) }, modifier = Modifier.fillMaxWidth()
            )
        }
    }
    fila("particulas") {
        FilaControl("Partículas", "Salen más cuando la música sube.") {
            GrupoOpciones(TipoParticula.entries.map { Opcion(it.titulo) }, AjustesVisual.particulas.ordinal) { AjustesVisual.cambiarParticulas(TipoParticula.entries[it]) }
        }
    }
    fila("letra") {
        FilaInterruptor("Letra de la canción", "Solo si está sincronizada", AjustesVisual.letra, icono = R.drawable.ic_lyrics) { AjustesVisual.cambiarLetra(it) }
    }
}

internal fun FilasDeSeccion.opcionesDeTodos() {
    fila("siempre") {
        FilaInterruptor(
            "Siempre activado", "Se ve en el reproductor, y a los 5 segundos sin tocar se desvanecen los controles. Gasta más batería", AjustesVisual.siempre, icono = R.drawable.ic_sparkle
        ) { AjustesVisual.cambiarSiempre(it) }
    }
    val cuales = Extensiones.visualizadores
    if (AjustesVisual.siempre && cuales.size > 1) fila("cual") {
        FilaControl("Cuál se ve en el reproductor") {
            GrupoOpciones(cuales.map { Opcion(it.titulo) }, cuales.indexOf(AjustesVisual.elegido)) { AjustesVisual.elegir(cuales[it]) }
        }
    }
    opcionRetraso()
}

private fun FilasDeSeccion.opcionRetraso() = fila("retraso") {
    FilaControl("Retrasar el dibujo", "Súbelo si lo ves antes de oírlo. Con Bluetooth o un DAC puede hacer falta.", "${AjustesVisual.retrasoMs} ms") {
        Slider(
            AjustesVisual.retrasoMs.toFloat(), { AjustesVisual.cambiarRetraso((it / PASO_RETRASO).roundToInt() * PASO_RETRASO) },
            valueRange = RETRASOS_VISUALES.first.toFloat()..RETRASOS_VISUALES.last.toFloat(), steps = RETRASOS_VISUALES.last / PASO_RETRASO - 1
        )
    }
}
private const val PASO_RETRASO = 20

// Abre las fotos de Android, que no pide permiso, y guarda la que se escoja
@Composable
internal fun rememberSelectorDeImagen(): () -> Unit {
    val context = LocalContext.current
    val abrir = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) ImagenVisual.escoger(context, uri)
    }
    return { abrir.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
}
