package com.project.nepantla

import androidx.compose.ui.platform.LocalContext
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import android.widget.Toast
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

// ---------- Ajustes › Apariencia (Interfaz 1.2.0 #15) ----------

@Composable
internal fun AjustesApariencia(onTemas: () -> Unit) {
    val visuales = PreferenciasVisuales

    val context = LocalContext.current
    val permisoDeVideo = rememberPermisoDeVideo()

    VistaPrevia()

    TituloSeccion("Tema")
    val soloNoche = TemasUsuario.elegido?.modo == ModoDeTema.NOCHE
    // Con un tema que es siempre de noche, esto se ve pero no responde: manda «Modo claro»
    GrupoConectado(
        opciones = ModoTema.entries.map { it.titulo }, seleccion = modoEnUso().ordinal, fondoSinElegir = colorTarjeta(),
        deshabilitadas = if (soloNoche) ModoTema.entries.indices.toSet() else emptySet(),
        onSeleccion = { visuales.cambiarTema(ModoTema.entries[it]) }, modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = MARGEN_DE_BLOQUE)
    )
    GrupoDeFilas {
        // De día no cambia nada
        if (soloNoche) fila("claro") { InterruptorModoClaro() }
        if (modoEnUso() != ModoTema.DIA) fila("negro") {
            FilaInterruptor("Negro AMOLED", detalleNegroAmoled(visuales.fondoConPortada), visuales.amoled, icono = R.drawable.ic_moon) { visuales.cambiarAmoled(it) }
        }
        fila("fondo") {
            FilaInterruptor(
                "Portada de fondo",
                if (visuales.fondoConPortada) "La portada de lo que suena, difuminada detrás de la app" else "Apagada: un fondo liso",
                visuales.fondoConPortada, icono = R.drawable.ic_image
            ) { visuales.cambiarFondoConPortada(it) }
        }
    }

    SeccionDeFilas("Color") {
        // Aquí también porque en el modo Simple no se ve «Temas»
        fila("temas") {
            FilaAjuste("Temas", TemasUsuario.elegido?.nombre ?: SIN_TEMA, icono = R.drawable.ic_palette, onClick = onTemas) {
                Icon(painterResource(R.drawable.ic_chevron_right), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        fila("color") {
            // Los colores los pone el tema: esto se ve, pero no responde hasta quitarlo
            val tema = TemasUsuario.elegido
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                GrupoConectado(
                    opciones = ColorApp.entries.map { it.titulo }, seleccion = visuales.color.ordinal, fondoSinElegir = colorSobreTarjeta(),
                    deshabilitadas = if (tema != null) ColorApp.entries.indices.toSet() else coloresNoDisponibles(Build.VERSION.SDK_INT),
                    onSeleccion = { visuales.cambiarColor(ColorApp.entries[it]) }
                )
                Text(
                    if (tema != null) "Los colores los pone el tema «${tema.nombre}»." else visuales.color.ayuda,
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (visuales.color != ColorApp.SISTEMA) {
                    Text("Intensidad", style = MaterialTheme.typography.titleSmall)
                    GrupoConectado(
                        opciones = IntensidadColor.entries.map { it.titulo }, seleccion = visuales.intensidad.ordinal, fondoSinElegir = colorSobreTarjeta(),
                        deshabilitadas = if (tema != null) IntensidadColor.entries.indices.toSet() else emptySet(),
                        onSeleccion = { visuales.cambiarIntensidad(IntensidadColor.entries[it]) }
                    )
                }
                if (tema != null) Button(
                    { CambioDeTema.con(context) { TemasUsuario.elegir(null) } }, Modifier.fillMaxWidth().heightIn(min = 52.dp)
                ) { Text("Reiniciar tema", fontWeight = FontWeight.Bold) }
            }
        }
    }

    SeccionDeFilas("Letra") {
        fila("letra") {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                GrupoConectado(LetraApp.entries.map { it.titulo }, visuales.letra.ordinal, { visuales.cambiarLetra(LetraApp.entries[it]) }, fondoSinElegir = colorSobreTarjeta())
                val deTema = TemasUsuario.elegido?.takeIf { it.letra != null || it.fuente != null }
                Text(
                    if (deTema != null) "El tema «${deTema.nombre}» trae su propia letra: esta se verá al quitarlo."
                    else if (visuales.letra == LetraApp.GOOGLE_SANS) "Los alfabetos que no tiene, como el japonés o el árabe, se ven con la letra de tu teléfono."
                    else "La letra que tenga tu teléfono.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }

    SeccionDeFilas("Reproductor y movimiento") {
        fila("ligera") {
            FilaInterruptor("Portada ligera", "En el reproductor, una sola imagen con degradados, sin desenfoque. Para teléfonos modestos", AjustesAudio.portadaLigera, icono = R.drawable.ic_speed) {
                AjustesAudio.cambiarPortadaLigera(it)
            }
        }
        fila("animaciones") {
            FilaInterruptor("Animaciones", "Apágalas para ahorrar batería", visuales.animaciones, icono = R.drawable.ic_sparkle) { visuales.cambiarAnimaciones(it) }
        }
        // Solo mientras falte el permiso: sin él se ven los de las carpetas elegidas, y en lo demás la portada normal
        if (visuales.animaciones && permisoDeVideo != null) fila("video") {
            FilaAjuste(
                "Permitir portadas animadas", "Muestra el cover.mp4 que haya junto a tu música. Android pide un permiso para ver los videos",
                icono = R.drawable.ic_movie,
                onClick = permisoDeVideo
            ) { Icon(painterResource(R.drawable.ic_chevron_right), null, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        fila("ajolote") {
            FilaInterruptor("Mostrar al ajolote", "La mascota en Ajustes y Biblioteca", visuales.ajolote, icono = R.drawable.ic_ajolote) { visuales.cambiarAjolote(it) }
        }
    }
}

// Cómo pedir el permiso de ver videos, o null si ya está
@Composable
internal fun rememberPermisoDeVideo(): (() -> Unit)? {
    val context = LocalContext.current
    var falta by remember(VideosPortada.version) { mutableStateOf(faltaPermisoDeVideo(context)) }
    val pedir = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        VideosPortada.alAbrir(context)
        falta = faltaPermisoDeVideo(context)
        if (falta) Toast.makeText(context, "Sin el permiso se verá la portada normal", Toast.LENGTH_SHORT).show()
    }
    return if (falta) ({ pedir.launch(android.Manifest.permission.READ_MEDIA_VIDEO) }) else null
}

// Los colores de verdad: cambia al momento con lo que se elige abajo
@Composable
private fun VistaPrevia() {
    val c = MaterialTheme.colorScheme
    val fondo = LocalFondoBase.current ?: c.background
    val estado = LocalEstadoReproductor.current
    val forma = RoundedCornerShape(28.dp)
    Box(
        Modifier.padding(horizontal = 16.dp, vertical = MARGEN_DE_BLOQUE).fillMaxWidth().clip(forma).background(fondo).border(2.dp, c.secondaryContainer, forma)
            .clearAndSetSemantics { contentDescription = "Vista previa de los colores" }
    ) {
        Box(Modifier.matchParentSize()) { FondoDifuminado(estado?.let { it.idPortada ?: it.idActual }, fondo, c.onSurface.luminance() > 0.5f) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.padding(16.dp)) {
            Box(Modifier.size(64.dp).background(c.primary, RoundedCornerShape(20.dp)))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Vista previa", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = c.onSurface)
                Box(Modifier.fillMaxWidth().height(8.dp).background(c.secondaryContainer, CircleShape)) {
                    Box(Modifier.fillMaxWidth(0.6f).height(8.dp).background(c.primary, CircleShape))
                }
            }
            Box(Modifier.size(48.dp).background(c.primary, CircleShape))
        }
    }
}
