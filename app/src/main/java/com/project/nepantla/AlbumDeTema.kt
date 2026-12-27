package com.project.nepantla

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

// ---------- Un álbum con un tema puesto (la parte `album` de un .neptema) ----------
//
// Los botones del encabezado y las filas de canciones que no son los de Nepantla Expresive. Los de siempre siguen en PantallaAlbum.kt.

// Círculo: agregar a la izquierda, y mezclar y reproducir a la derecha. En el álbum que suena, el círculo pausa y reanuda
@Composable
internal fun BotonesEnCirculo(suenaAqui: Boolean, reproduciendo: Boolean, onReproducir: () -> Unit, onAlternar: () -> Unit, onMezclar: () -> Unit, onALista: (() -> Unit)?, onAFila: () -> Unit) {
    val colores = MaterialTheme.colorScheme
    val pausar = suenaAqui && reproduciendo
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (onALista != null) IconoSuelto(R.drawable.ic_playlist_add, "Agregar a la lista", colores.onSurfaceVariant, onALista)
        IconoSuelto(R.drawable.ic_queue_add, "Agregar a la fila", colores.onSurfaceVariant, onAFila)
        Spacer(Modifier.weight(1f))
        IconoSuelto(R.drawable.ic_shuffle, "Reproducción mixta", colores.onSurface, onMezclar)
        Spacer(Modifier.width(8.dp))
        FilledIconButton(if (suenaAqui) onAlternar else onReproducir, Modifier.size(56.dp), shape = CircleShape) {
            Icon(painterResource(if (pausar) R.drawable.ic_pause else R.drawable.ic_play), if (pausar) "Pausa" else "Reproducir", Modifier.size(28.dp))
        }
    }
}

@Composable
private fun IconoSuelto(icono: Int, descripcion: String, tinta: Color, onClick: () -> Unit) =
    IconButton(onClick, Modifier.size(48.dp)) { Icon(painterResource(icono), descripcion, Modifier.size(26.dp), tint = tinta) }

// Dos del mismo tamaño. `lleno`: el de reproducir, del color del texto; si no, los dos grises con el acento
@Composable
internal fun DosBotones(lleno: Boolean, onReproducir: () -> Unit, onMezclar: () -> Unit) {
    val colores = MaterialTheme.colorScheme
    val tinta = if (lleno) colores.onSurface else colores.primary
    val gris = ButtonDefaults.buttonColors(containerColor = colorTarjeta(), contentColor = tinta)
    val fuerte = colores.onSurface.copy(alpha = 1f)
    val primero = if (lleno) ButtonDefaults.buttonColors(containerColor = fuerte, contentColor = Color(textoSobre(fuerte.toArgb()))) else gris
    @Composable
    fun Boton(texto: String, icono: Int, colors: androidx.compose.material3.ButtonColors, onClick: () -> Unit, modifier: Modifier) =
        Button(onClick, modifier.heightIn(min = 50.dp), shape = RoundedCornerShape(esquina(20)), colors = colors, contentPadding = PaddingValues(horizontal = 12.dp)) {
            Icon(painterResource(icono), null, Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(texto, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Boton("Reproducir", R.drawable.ic_play, primero, onReproducir, Modifier.weight(1f))
        Boton("Aleatorio", R.drawable.ic_shuffle, gris, onMezclar, Modifier.weight(1f))
    }
}

// Una canción sin tarjeta. La que suena: las barritas entran donde iba el número (o antes del título) y el título toma el acento, sin
// que nada cambie de lugar
@Composable
internal fun FilaPistaLisa(
    numero: Int?, cancion: Cancion, conLinea: Boolean, conArtista: Boolean, conDuracion: Boolean, seleccionada: Boolean, onClick: () -> Unit, onMantener: () -> Unit
) {
    val colores = MaterialTheme.colorScheme
    val estado = LocalEstadoReproductor.current
    val suena = estado?.idActual == cancion.id
    val titulo by animateColorAsState(if (suena) colores.primary else colores.onSurface, tween(300), label = "tituloPista")
    val explicito = rememberExplicito(cancion)
    val interaccion = remember { MutableInteractionSource() }
    val linea = colores.outlineVariant.copy(alpha = 0.55f)
    val sangria = if (numero != null) 60.dp else 20.dp
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .tocable(interaccion, onClick = onClick, onLongClick = onMantener, escalaPresion = 0.98f)
            .ondaEn(interaccion, RoundedCornerShape(esquina(12)))
            .background(if (seleccionada) colores.secondaryContainer else Color.Transparent)
            .drawWithContent {
                drawContent()
                if (conLinea) drawLine(linea, Offset(sangria.toPx(), size.height), Offset(size.width, size.height), 1.dp.toPx())
            }
            .heightIn(min = 60.dp)
            .padding(start = 20.dp, end = 4.dp, top = 8.dp, bottom = 8.dp)
    ) {
        if (numero != null) {
            Box(Modifier.width(28.dp), contentAlignment = Alignment.Center) {
                if (!seleccionada) AnimatedContent(
                    suena, transitionSpec = { (fadeIn(tween(260, delayMillis = 90)) + scaleIn(tween(320, delayMillis = 90), 0.55f)) togetherWith (fadeOut(tween(160)) + scaleOut(tween(200), 0.55f)) },
                    contentAlignment = Alignment.Center, label = "numeroPista"
                ) { s ->
                    if (s) BarrasEcualizador(estado?.reproduciendo == true, colores.primary, Modifier.size(18.dp))
                    else Text("$numero", style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum"), color = colores.onSurfaceVariant, maxLines = 1)
                }
                MarcaSeleccion(seleccionada)
            }
            Spacer(Modifier.width(12.dp))
        } else if (seleccionada) {
            MarcaSeleccion(true)
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (numero == null) androidx.compose.animation.AnimatedVisibility(suena) {
                    BarrasEcualizador(estado?.reproduciendo == true, colores.primary, Modifier.padding(end = 8.dp).size(14.dp))
                }
                Text(cancion.titulo, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = titulo, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (conArtista || explicito) Row(verticalAlignment = Alignment.CenterVertically) {
                if (explicito) {
                    EtiquetaExplicito(colores.onSurfaceVariant)
                    Spacer(Modifier.width(6.dp))
                }
                if (conArtista) Text(cancion.artista, style = MaterialTheme.typography.bodyMedium, color = colores.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (conDuracion && cancion.duracionMs > 0) Text(
            textoDuracion(cancion.duracionMs), Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"), color = colores.onSurfaceVariant
        )
        IconButton(onMantener, Modifier.size(48.dp)) { Icon(painterResource(R.drawable.ic_more_vert), "Opciones de ${cancion.titulo}", Modifier.size(22.dp), tint = colores.onSurfaceVariant) }
    }
}
