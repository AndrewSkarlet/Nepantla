package com.project.nepantla

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.lifecycle.compose.LifecycleStartEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
        if (Extensiones.encendida(Visualizador.IMAGEN)) fila("elegir") {
            FilaAjuste("Escoger la imagen", "Sin una, se usa la portada de la canción", onClick = elegirImagen)
        }
    }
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
            Parrafo("Las hace otra gente y no pasan por Nepantla. Instala solo las que vengan de alguien en quien confíes. Nepantla no les da tus datos ni sus permisos.")
        }
    }
}

// Abre las fotos de Android, que no pide permiso, y guarda la que se escoja
@Composable
internal fun rememberSelectorDeImagen(): () -> Unit {
    val context = LocalContext.current
    val alcance = rememberCoroutineScope()
    val abrir = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) alcance.launch { if (!ImagenVisual.guardar(context, uri)) Toast.makeText(context, "No se pudo leer esa imagen", Toast.LENGTH_LONG).show() }
    }
    return { abrir.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
}
