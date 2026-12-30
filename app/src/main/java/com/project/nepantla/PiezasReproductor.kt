package com.project.nepantla

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

// ---------- El reproductor armado por un tema ----------
//
// Dibuja los renglones de `acomodo` y de `encabezado` (AcomodoTema.kt). Sin ellos no se usa: el reproductor de Nepantla Expresive sigue en
// PantallaReproductor.kt tal cual.

private val ALTO_ENTRE_RENGLONES = 10.dp
private const val HUECO_NORMAL = 16
private val TRANSPORTE = setOf(PiezaReproductor.ANTERIOR, PiezaReproductor.REPRODUCIR, PiezaReproductor.SIGUIENTE)

// Lo que hace cada pieza: lo pone la pantalla, que es la que tiene las hojas y los diálogos
internal class DatosDePiezas(
    val estado: EstadoReproductor,
    val acciones: AccionesReproductor,
    val delTema: ReproductorTema,
    val cancion: Cancion?,
    val colecciones: Colecciones,
    val info: InfoAudio?,
    val conLetra: Boolean,
    val arrastre: () -> Float?,
    val onArrastre: (Float?) -> Unit,
    val onAlbum: () -> Unit,
    val onElegirRepeticion: () -> Unit,
    // Lo que abre cada botón que no es de reproducir. Aquí no hay que saber cómo
    val abrir: (PiezaReproductor) -> Unit
)

@Composable
internal fun RenglonesDelReproductor(renglones: Renglones<PiezaReproductor>, d: DatosDePiezas) {
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(ALTO_ENTRE_RENGLONES)) {
        for (r in renglones) {
            val solo = r.singleOrNull()
            when (solo?.pieza) {
                // Solos en su renglón separan hacia abajo, no a los lados
                PiezaReproductor.HUECO -> Spacer(Modifier.height((solo.medida ?: HUECO_NORMAL).dp))
                PiezaReproductor.ESPACIO -> Spacer(Modifier.height(HUECO_NORMAL.dp))
                // El volumen se esconde también desde «Más opciones», y sin él no queda su hueco
                PiezaReproductor.VOLUMEN -> AnimatedVisibility(AjustesAudio.volumenVisible) { ControlVolumen() }
                else -> Renglon(r, d, bloques = d.delTema.controles != ControlesTema.SUELTOS)
            }
        }
    }
}

// Arriba de la portada: siempre solo los íconos, del color que se lea ahí
@Composable
internal fun EncabezadoDelReproductor(piezas: List<PiezaPuesta<PiezaReproductor>>, d: DatosDePiezas, tinta: Color, modifier: Modifier = Modifier) {
    if (piezas.isEmpty()) return
    CompositionLocalProvider(LocalContentColor provides tinta) {
        Box(modifier, contentAlignment = Alignment.Center) { Renglon(piezas, d, bloques = false, tinta = tinta) }
    }
}

private fun anchoDe(p: PiezaPuesta<PiezaReproductor>, bloques: Boolean, encabezado: Boolean): Int? = when (p.pieza) {
    PiezaReproductor.HUECO -> p.medida ?: HUECO_NORMAL
    PiezaReproductor.TRANSCURRIDO, PiezaReproductor.DURACION, PiezaReproductor.RESTANTE -> 52
    PiezaReproductor.INSIGNIA -> 58
    PiezaReproductor.REPRODUCIR -> if (bloques) null else p.medida ?: if (encabezado) 48 else 76
    PiezaReproductor.ANTERIOR, PiezaReproductor.SIGUIENTE -> if (bloques) null else p.medida ?: if (encabezado) 48 else 62
    PiezaReproductor.CALIDAD -> null
    else -> if (p.pieza.ancha) null else p.medida ?: if (bloques) 68 else if (encabezado) 48 else 50
}

@Composable
private fun Renglon(r: List<PiezaPuesta<PiezaReproductor>>, d: DatosDePiezas, bloques: Boolean, tinta: Color = Color.Unspecified) {
    val encabezado = tinta != Color.Unspecified
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val fijos = r.map { anchoDe(it, bloques, encabezado) }
        // Lo que se estira necesita al menos algo de sitio
        val minimo = r.zip(fijos).sumOf { (p, a) -> a ?: if (p.pieza == PiezaReproductor.ESPACIO) 0 else 64 }
        // En un teléfono angosto se achica todo por igual, en vez de salirse por un lado
        val escala = (maxWidth.value / minimo.coerceAtLeast(1)).coerceIn(0.5f, 1f)
        val estira = r.any { it.pieza.ancha || (bloques && it.pieza in TRANSPORTE) }
        val reparto = when {
            estira -> if (bloques && r.any { it.pieza in TRANSPORTE }) Arrangement.spacedBy(10.dp) else Arrangement.Start
            r.size == 1 -> Arrangement.Center
            r.size <= 3 -> Arrangement.SpaceEvenly
            else -> Arrangement.SpaceBetween
        }
        Row(Modifier.fillMaxWidth(), reparto, Alignment.CenterVertically) {
            r.forEachIndexed { i, p -> Pieza(p, fijos[i]?.let { it.dp * escala }, d, bloques, tinta) }
        }
    }
}

@Composable
private fun RowScope.Pieza(p: PiezaPuesta<PiezaReproductor>, ancho: Dp?, d: DatosDePiezas, bloques: Boolean, tinta: Color) {
    val estado = d.estado
    val id = estado.idActual
    val c = MaterialTheme.colorScheme
    val centrado = d.delTema.titulo == TituloTema.CENTRO
    val boton: @Composable (Int, String, Boolean) -> Unit = { icono, descripcion, activo ->
        BotonDePieza(icono, descripcion, activo, ancho ?: 50.dp, bloques, tinta) { d.abrir(p.pieza) }
    }
    when (p.pieza) {
        PiezaReproductor.TITULOS -> TitulosDeCancion(estado, d.cancion, centrado, conArtista = true, Modifier.weight(1f).padding(horizontal = 6.dp), p.medida, tinta)
        PiezaReproductor.TITULO -> TextoDePieza(estado.titulo.orEmpty(), MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold), p.medida, centrado, tinta.takeOrElse { c.onSurface }, 2)
        PiezaReproductor.ARTISTA -> TextoDePieza(estado.artista.orEmpty(), MaterialTheme.typography.titleMedium, p.medida, centrado, tinta.takeOrElse { c.onSurfaceVariant })
        PiezaReproductor.ALBUM -> TextoDePieza(
            d.cancion?.album.orEmpty(), MaterialTheme.typography.titleSmall, p.medida, centrado, tinta.takeOrElse { c.onSurfaceVariant }, onClick = d.onAlbum.takeIf { d.cancion != null }
        )
        PiezaReproductor.CONTEXTO -> Contexto(d, centrado = tinta != Color.Unspecified || centrado)
        PiezaReproductor.BARRA -> BarraProgreso(
            estado, d.acciones, Modifier.weight(1f).height(36.dp), altoBarra = 20.dp, altoArrastrando = 26.dp, grosor = 4.dp, amplitud = 3.6.dp, onArrastre = d.onArrastre
        )
        PiezaReproductor.TRANSCURRIDO -> Box(Modifier.padding(start = 6.dp)) { TextoTiempoTranscurrido(estado, d.arrastre) }
        PiezaReproductor.DURACION -> TextoDeTiempo(if (estado.duracionMs > 0) textoDuracion(estado.duracionMs) else "–:––")
        PiezaReproductor.RESTANTE -> TiempoRestante(estado, d.arrastre)
        PiezaReproductor.CALIDAD -> Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            d.info?.let {
                PildoraFormato(AjustesAudio.textoPildora(it), AjustesAudio.modoEnPildora(), grabando = Depuracion.grabacion && DiagnosticoReproduccion.grabando) { d.abrir(p.pieza) }
            }
        }
        PiezaReproductor.INSIGNIA -> d.info?.categoria?.let {
            InsigniaCalidad(it, Modifier.clip(CircleShape).clickable(onClickLabel = "Ver la calidad del audio") { d.abrir(p.pieza) })
        }
        PiezaReproductor.VOLUMEN -> if (AjustesAudio.volumenVisible) Box(Modifier.weight(1f)) { ControlVolumen() } else Spacer(Modifier.weight(1f))
        PiezaReproductor.ANTERIOR -> Paso(R.drawable.ic_previous, "Anterior", ancho, p.medida, tinta, d.acciones.anterior)
        PiezaReproductor.SIGUIENTE -> Paso(R.drawable.ic_next, "Siguiente", ancho, p.medida, tinta, d.acciones.siguiente)
        PiezaReproductor.REPRODUCIR -> Reproducir(d, ancho, p.medida, tinta)
        PiezaReproductor.ALEATORIO -> BotonDePieza(R.drawable.ic_shuffle, "Reproducción mixta", estado.aleatorio, ancho ?: 50.dp, bloques, tinta, onClick = d.acciones.alternarAleatorio)
        PiezaReproductor.REPETIR -> {
            val context = LocalContext.current
            BotonDePieza(
                estado.repeticion.icono, "Repetición: ${estado.repeticion.titulo}", estado.repeticion != ModoRepeticion.HASTA_EL_FINAL, ancho ?: 50.dp, bloques, tinta,
                onMantener = d.onElegirRepeticion
            ) { pasarRepeticion(context, estado, d.acciones) }
        }
        PiezaReproductor.FAVORITA -> {
            val es = id != null && d.colecciones.esFavorito(id)
            BotonDePieza(
                if (es) R.drawable.ic_favorite else R.drawable.ic_favorite_border, if (es) "Quitar de favoritas" else "Agregar a favoritas", es, ancho ?: 50.dp, bloques, tinta, conPunto = false
            ) { if (id != null) d.colecciones.alternarFavorito(id) }
        }
        PiezaReproductor.LETRA -> boton(R.drawable.ic_lyrics, "Letras", d.conLetra)
        PiezaReproductor.FILA -> boton(R.drawable.ic_queue_add, "Fila", false)
        PiezaReproductor.SALIDA -> boton(R.drawable.ic_speaker, "Salida de audio", false)
        PiezaReproductor.AGREGAR -> boton(R.drawable.ic_playlist_add, "Agregar a una lista", false)
        PiezaReproductor.COMPARTIR -> boton(R.drawable.ic_share, "Compartir", false)
        PiezaReproductor.TEMPORIZADOR -> boton(R.drawable.ic_timer, "Temporizador", false)
        PiezaReproductor.ECUALIZADOR -> boton(R.drawable.ic_equalizer, "Ecualizador de la canción", false)
        PiezaReproductor.VELOCIDAD -> boton(R.drawable.ic_speed, "Velocidad y tono", estado.velocidad != 1f || estado.tono != 1f)
        PiezaReproductor.VISUALIZADOR -> boton(R.drawable.ic_waveform, "Visualizador", false)
        PiezaReproductor.DETALLES -> boton(R.drawable.ic_info, "Detalles", false)
        PiezaReproductor.MAS -> boton(R.drawable.ic_more_vert, "Más opciones", false)
        PiezaReproductor.CERRAR -> boton(R.drawable.ic_expand_more, "Cerrar", false)
        PiezaReproductor.ESPACIO -> Spacer(Modifier.weight(1f))
        PiezaReproductor.HUECO -> Spacer(Modifier.width(ancho ?: HUECO_NORMAL.dp))
    }
}

// Sin `ancho` va en bloques y se estira; con él, solo el ícono
@Composable
private fun RowScope.Paso(@DrawableRes icono: Int, descripcion: String, ancho: Dp?, medida: Int?, tinta: Color, onClick: () -> Unit) {
    if (ancho == null) BotonControl(icono, descripcion, primario = false, onClick, Modifier.weight(1f).height((medida ?: 88).dp))
    else IconButton(onClick, Modifier.size(ancho)) { Icon(painterResource(icono), descripcion, Modifier.size(ancho * 0.66f), tint = tinta.takeOrElse { MaterialTheme.colorScheme.onSurface }) }
}

@Composable
private fun RowScope.Reproducir(d: DatosDePiezas, ancho: Dp?, medida: Int?, tinta: Color) {
    val suena = d.estado.reproduciendo
    val icono = if (suena) R.drawable.ic_pause else R.drawable.ic_play
    val descripcion = if (suena) "Pausa" else "Reproducir"
    val fuerte = tintaDelTema(d.delTema.colorBoton)
    if (ancho == null) BotonControl(icono, descripcion, primario = true, d.acciones.alternar, Modifier.weight(1.55f).height((medida ?: 88).dp), pildora = suena)
    else if (d.delTema.boton == BotonTema.SOLO || tinta != Color.Unspecified) IconButton(d.acciones.alternar, Modifier.size(ancho)) {
        Icon(painterResource(icono), descripcion, Modifier.size(ancho * 0.78f), tint = tinta.takeOrElse { fuerte })
    }
    else FilledIconButton(
        d.acciones.alternar, Modifier.size(ancho), shape = CircleShape,
        colors = IconButtonDefaults.filledIconButtonColors(containerColor = fuerte, contentColor = Color(textoSobre(fuerte.copy(alpha = 1f).toArgb())))
    ) { Icon(painterResource(icono), descripcion, Modifier.size(ancho * 0.5f)) }
}

@Composable
private fun BotonDePieza(
    @DrawableRes icono: Int, descripcion: String, activo: Boolean, ancho: Dp, bloques: Boolean, tinta: Color, onMantener: (() -> Unit)? = null, conPunto: Boolean = true, onClick: () -> Unit
) {
    if (!bloques) return BotonSuelto(icono, descripcion, activo, onMantener, ancho, tinta, conPunto, onClick)
    val forma = RoundedCornerShape(ancho * 0.36f)
    if (onMantener == null) return BotonCuadro(icono, descripcion, activo, forma, Modifier.size(ancho, ancho * 0.84f), onClick)
    // El de Material no se puede dejar oprimido: el suelto, sobre el mismo fondo
    val c = MaterialTheme.colorScheme
    val fondo = if (c.onSurface.luminance() > 0.5f) c.onSurface.copy(alpha = 0.10f) else c.secondaryContainer.copy(alpha = 0.75f)
    Box(Modifier.size(ancho, ancho * 0.84f).background(fondo, forma), contentAlignment = Alignment.Center) { BotonSuelto(icono, descripcion, activo, onMantener, ancho * 0.84f, onClick = onClick) }
}

@Composable
private fun RowScope.TextoDePieza(texto: String, estilo: TextStyle, medida: Int?, centrado: Boolean, color: Color, renglones: Int = 1, onClick: (() -> Unit)? = null) {
    val conMedida = medida?.let { estilo.copy(fontSize = it.sp, lineHeight = 1.22.em) } ?: estilo
    Text(
        texto, Modifier.weight(1f).then(if (onClick != null) Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = "Ver el álbum", onClick = onClick) else Modifier).padding(horizontal = 6.dp),
        color = color, style = conMedida, textAlign = if (centrado) TextAlign.Center else TextAlign.Start, maxLines = renglones, overflow = TextOverflow.Ellipsis
    )
}

// De dónde sale lo que suena: el álbum. Sin él, lo de siempre
@Composable
private fun RowScope.Contexto(d: DatosDePiezas, centrado: Boolean) {
    val album = d.cancion?.album?.takeIf { it.isNotBlank() }
    val color = LocalContentColor.current
    Column(Modifier.weight(1f).padding(horizontal = 4.dp), horizontalAlignment = if (centrado) Alignment.CenterHorizontally else Alignment.Start) {
        if (album != null) Text("Reproduciendo de", style = MaterialTheme.typography.labelSmall, color = color.copy(alpha = 0.75f), maxLines = 1)
        Text(album ?: "Reproduciendo ahora", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun TextoDeTiempo(texto: String) = Text(
    texto, Modifier.padding(end = 6.dp).width(52.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End, maxLines = 1,
    style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum")
)

// Aparte, como el transcurrido: es lo único que lee el progreso
@Composable
private fun TiempoRestante(estado: EstadoReproductor, arrastre: () -> Float?) {
    val falta = estado.duracionMs - tiempoTranscurrido(estado.duracionMs, arrastre() ?: estado.progreso, estado.posicionMs)
    TextoDeTiempo(if (estado.duracionMs > 0) "-" + textoDuracion(falta.coerceAtLeast(0)) else "–:––")
}

// Título y artista. Al cambiar de canción el texto nuevo sube mientras el anterior se va. `conArtista`: la «E» va con el artista, porque
// junto a un título de dos renglones queda suelta. `medida`: la letra del título, en sp
@Composable
internal fun TitulosDeCancion(
    estado: EstadoReproductor, cancionActual: Cancion?, centrado: Boolean, conArtista: Boolean, modifier: Modifier, medida: Int? = null, tinta: Color = Color.Unspecified
) = AnimatedContent(
    targetState = Triple(cancionActual, estado.titulo ?: "", estado.artista ?: ""),
    transitionSpec = {
        (fadeIn(tween(450, delayMillis = 140)) + slideInVertically(tween(520, delayMillis = 140)) { it / 2 }) togetherWith
            (fadeOut(tween(220)) + slideOutVertically(tween(300)) { -it / 2 })
    },
    contentKey = { it.second to it.third },
    label = "tituloCancion",
    modifier = modifier
) { (cancion, titulo, artista) ->
    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (centrado) Alignment.CenterHorizontally else Alignment.Start) {
        // Uno largo se achica antes de cortarse, y sus renglones van juntos
        val base = MaterialTheme.typography.headlineMedium.let { if (medida != null) it.copy(fontSize = medida.sp) else it }
        val estilo = base.copy(lineHeight = 1.22.em, textAlign = if (centrado) TextAlign.Center else TextAlign.Start)
        val minimo = base.fontSize * 0.72f
        if (conArtista) Text(
            titulo, style = estilo, color = tinta, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth(),
            autoSize = TextAutoSize.StepBased(minFontSize = minimo, maxFontSize = base.fontSize, stepSize = 1.sp)
        )
        else TituloConExplicito(cancion = cancion, titulo = titulo, style = estilo, fontWeight = FontWeight.Bold, maxLines = 2, minimo = minimo)
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                artista,
                style = MaterialTheme.typography.titleMedium,
                color = tinta.takeOrElse { MaterialTheme.colorScheme.onSurfaceVariant },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
            if (conArtista && rememberExplicito(cancion)) EtiquetaExplicito()
        }
    }
}
