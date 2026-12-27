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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
    var eligiendoEstilo by remember { mutableStateOf(false) }

    val context = LocalContext.current
    var sinPermisoDeVideo by remember(VideosPortada.version) { mutableStateOf(faltaPermisoDeVideo(context)) }
    val pedirVideo = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        VideosPortada.alAbrir(context)
        sinPermisoDeVideo = faltaPermisoDeVideo(context)
        if (sinPermisoDeVideo) Toast.makeText(context, "Sin el permiso se verá la portada normal", Toast.LENGTH_SHORT).show()
    }

    VistaPrevia()

    TituloSeccion("Tema")
    GrupoConectado(
        opciones = ModoTema.entries.map { it.titulo }, seleccion = visuales.tema.ordinal, fondoSinElegir = colorTarjeta(),
        onSeleccion = { visuales.cambiarTema(ModoTema.entries[it]) }, modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = MARGEN_DE_BLOQUE)
    )
    GrupoDeFilas {
        // De día no cambia nada
        if (visuales.tema != ModoTema.DIA) fila("negro") {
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
        // Aquí también porque en el modo Simple no se ve «Extensiones y temas»
        fila("temas") {
            FilaAjuste("Temas", TemasUsuario.elegido?.nombre ?: "Ninguno: como viene Nepantla", icono = R.drawable.ic_palette, onClick = onTemas) {
                Icon(painterResource(R.drawable.ic_chevron_right), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        fila("color") {
            // El acento lo pone el tema: ninguno de los tres va marcado, y tocar uno lo cambia sin quitar lo demás
            val deTema = acentoDeTema(MaterialTheme.colorScheme.onSurface.luminance() > 0.5f) != null
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                GrupoConectado(
                    opciones = OrigenColor.entries.map { it.titulo }, seleccion = if (deTema) -1 else visuales.origenColor.ordinal, fondoSinElegir = colorSobreTarjeta(),
                    deshabilitadas = origenesNoDisponibles(Build.VERSION.SDK_INT), onSeleccion = { TemasUsuario.cambiarUsarAcento(false); visuales.cambiarOrigenColor(OrigenColor.entries[it]) }
                )
                Text(
                    if (deTema) "El color lo pone el tema «${TemasUsuario.elegido?.nombre}». Toca uno de estos para usar otro." else visuales.origenColor.ayuda, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text("Intensidad", style = MaterialTheme.typography.titleSmall)
                GrupoConectado(
                    opciones = IntensidadColor.entries.map { it.titulo }, seleccion = indiceIntensidad(visuales.estilo), fondoSinElegir = colorSobreTarjeta(),
                    onSeleccion = { visuales.cambiarEstilo(IntensidadColor.entries[it].estilo) }
                )
            }
        }
        // Los seis de siempre: Clásico, Contenido y Expresivo no son ninguna de las tres intensidades
        fila("estilo") {
            FilaAjuste("Estilo de color", visuales.estilo.titulo, icono = R.drawable.ic_palette, onClick = { eligiendoEstilo = true }) {
                Icon(painterResource(R.drawable.ic_chevron_right), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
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
        if (visuales.animaciones && sinPermisoDeVideo) fila("video") {
            FilaAjuste(
                "Permitir portadas animadas", "Muestra el cover.mp4 que haya junto a tu música. Android pide un permiso para ver los videos",
                icono = R.drawable.ic_movie,
                onClick = { pedirVideo.launch(android.Manifest.permission.READ_MEDIA_VIDEO) }
            ) { Icon(painterResource(R.drawable.ic_chevron_right), null, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        fila("ajolote") {
            FilaInterruptor("Mostrar al ajolote", "La mascota en Ajustes y Biblioteca", visuales.ajolote, icono = R.drawable.ic_ajolote) { visuales.cambiarAjolote(it) }
        }
    }
    if (eligiendoEstilo) HojaEstiloDeColor { eligiendoEstilo = false }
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

@Composable
private fun HojaEstiloDeColor(onCerrar: () -> Unit) {
    Solapa(onCerrar = onCerrar, completa = true) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 20.dp)) {
            Box(Modifier.padding(horizontal = 16.dp)) { TituloHoja("Estilo de color") }
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                val estilos = EstiloColor.entries
                estilos.forEachIndexed { i, e ->
                    Column(Modifier.fillMaxWidth().clip(formaEnGrupo(i, estilos.size)).background(colorTarjeta())) {
                        FilaAjuste(e.titulo, e.descripcion, onClick = { PreferenciasVisuales.cambiarEstilo(e) }) {
                            if (PreferenciasVisuales.estilo == e) {
                                Icon(painterResource(R.drawable.ic_check), "Elegido", tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
            }
        }
    }
}
