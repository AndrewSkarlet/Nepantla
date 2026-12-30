package com.project.nepantla

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// ---------- Escoger las piezas de un tema con el dedo (Ajustes › Temas › Editar › Piezas) ----------
//
// Lo que hace cada una al moverse, en AcomodoTema.kt. Lo que se cambia aquí se escribe en el código del tema, y al revés.

@DrawableRes
private fun iconoDe(p: PiezaReproductor): Int? = when (p) {
    PiezaReproductor.ANTERIOR -> R.drawable.ic_previous
    PiezaReproductor.REPRODUCIR -> R.drawable.ic_play
    PiezaReproductor.SIGUIENTE -> R.drawable.ic_next
    PiezaReproductor.ALEATORIO -> R.drawable.ic_shuffle
    PiezaReproductor.REPETIR -> R.drawable.ic_repeat
    PiezaReproductor.FAVORITA -> R.drawable.ic_favorite_border
    PiezaReproductor.LETRA -> R.drawable.ic_lyrics
    PiezaReproductor.FILA -> R.drawable.ic_queue_add
    PiezaReproductor.SALIDA -> R.drawable.ic_speaker
    PiezaReproductor.AGREGAR -> R.drawable.ic_playlist_add
    PiezaReproductor.COMPARTIR -> R.drawable.ic_share
    PiezaReproductor.TEMPORIZADOR -> R.drawable.ic_timer
    PiezaReproductor.ECUALIZADOR -> R.drawable.ic_equalizer
    PiezaReproductor.VELOCIDAD -> R.drawable.ic_speed
    PiezaReproductor.VISUALIZADOR -> R.drawable.ic_waveform
    PiezaReproductor.DETALLES -> R.drawable.ic_info
    PiezaReproductor.MAS -> R.drawable.ic_more_vert
    PiezaReproductor.CERRAR -> R.drawable.ic_expand_more
    else -> null
}

@DrawableRes
private fun iconoDe(p: PiezaMini): Int? = when (p) {
    PiezaMini.ANTERIOR -> R.drawable.ic_previous
    PiezaMini.REPRODUCIR -> R.drawable.ic_play
    PiezaMini.SIGUIENTE -> R.drawable.ic_next
    PiezaMini.FAVORITA -> R.drawable.ic_favorite_border
    PiezaMini.SALIDA -> R.drawable.ic_speaker
    PiezaMini.AGREGAR -> R.drawable.ic_playlist_add
    PiezaMini.PORTADA, PiezaMini.TEXTOS, PiezaMini.ESPACIO -> null
}

@Composable
internal fun PiezasDelTema(t: TemaPropio, onCambio: (TemaPropio) -> Unit) {
    val r = t.reproductor
    Text(
        "Toca una pieza para moverla o quitarla. Lo que quites no se borra de la app: deja de verse en esa pantalla.",
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    GrupoDePiezas("Reproductor, arriba", r.encabezado?.let { if (it.isEmpty()) emptyList() else listOf(it) }, listOf(ENCABEZADO_DE_REPRODUCTOR.map { PiezaPuesta(it) }), PiezaReproductor.entries, true) {
        onCambio(t.copy(reproductor = r.copy(encabezado = it?.flatten())))
    }
    GrupoDePiezas("Reproductor, bajo la portada", r.acomodo, ACOMODO_DE_REPRODUCTOR, PiezaReproductor.entries, false) { onCambio(t.copy(reproductor = r.copy(acomodo = it))) }
    GrupoDeUnRenglon("Mini reproductor", t.mini.piezas, PIEZAS_DE_MINI, PiezaMini.entries, conUna = true) { onCambio(t.copy(mini = t.mini.copy(piezas = it))) }
    GrupoDeUnRenglon("Pestañas de abajo", t.navegacion.pestanas, PESTANAS_DE_LA_APP, PiezaNavegacion.entries, conUna = true) { onCambio(t.copy(navegacion = t.navegacion.copy(pestanas = it))) }
    GrupoDeUnRenglon("Inicio, arriba", t.inicio.encabezado, ENCABEZADO_DE_INICIO, PiezaEncabezado.entries) { onCambio(t.copy(inicio = t.inicio.copy(encabezado = it))) }
    GrupoDeUnRenglon("Inicio, de arriba abajo", t.inicio.secciones, SECCIONES_DE_INICIO, SeccionDeInicio.entries, conUna = true) { onCambio(t.copy(inicio = t.inicio.copy(secciones = it))) }
    GrupoDeUnRenglon("Notificación", t.notificacion.botones, BOTONES_DE_AVISO, BotonDeAviso.entries) { onCambio(t.copy(notificacion = t.notificacion.copy(botones = it))) }
    Text(
        "Ajustes siempre se puede abrir: si no está en las pestañas ni arriba en Inicio, la app lo agrega. En la notificación, Android deja cinco botones y pone los suyos donde el tema no diga nada.",
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

// `conUna`: no se puede quedar sin ninguna
@Composable
private fun <P : PiezaTema> GrupoDeUnRenglon(titulo: String, puestas: List<P>?, deFabrica: List<P>, todas: List<P>, conUna: Boolean = false, onCambio: (List<P>?) -> Unit) =
    GrupoDePiezas(titulo, puestas?.let { l -> if (l.isEmpty()) emptyList() else listOf(l.map { PiezaPuesta(it) }) }, listOf(deFabrica.map { PiezaPuesta(it) }), todas, true, conUna) { n ->
        onCambio(n?.flatten()?.map { it.pieza })
    }

// `puestas` null: como viene. Al primer cambio se copia lo de fábrica y se sigue desde ahí
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <P : PiezaTema> GrupoDePiezas(
    titulo: String, puestas: Renglones<P>?, deFabrica: Renglones<P>, todas: List<P>, unRenglon: Boolean, conUna: Boolean = false, onCambio: (Renglones<P>?) -> Unit
) {
    val c = MaterialTheme.colorScheme
    val actuales = puestas ?: deFabrica
    var elegida by remember { mutableStateOf<LugarDePieza?>(null) }
    var agregando by remember { mutableStateOf(false) }
    // El tema pudo cambiar desde el código
    val lugar = elegida?.takeIf { actuales.getOrNull(it.r)?.getOrNull(it.i) != null }
    fun poner(n: Pair<Renglones<P>, LugarDePieza>?) { if (n != null) { elegida = n.second; onCambio(n.first) } }
    GrupoDeFilas(lados = 0.dp) {
        fila("piezas") {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp), Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(titulo, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    if (puestas != null) TextButton({ elegida = null; agregando = false; onCambio(null) }) { Text("Como viene") }
                }
                if (actuales.isEmpty()) Text("Nada", style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
                actuales.forEachIndexed { r, renglon ->
                    Column(Modifier.fillMaxWidth().background(c.onSurface.copy(alpha = 0.05f), RoundedCornerShape(14.dp)).padding(horizontal = 8.dp)) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            renglon.forEachIndexed { i, p ->
                                val l = LugarDePieza(r, i)
                                FilterChip(lugar == l, { elegida = if (lugar == l) null else l }, { Text(p.pieza.titulo + (p.medida?.let { " $it" } ?: ""), maxLines = 1) })
                            }
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton({ agregando = !agregando }) { Text(if (agregando) "Listo" else "Agregar") }
                    Spacer(Modifier.weight(1f))
                    if (lugar != null) {
                        val nombre = actuales[lugar.r][lugar.i].pieza.titulo
                        val antes = actuales.moviendo(lugar, false, unRenglon)
                        val despues = actuales.moviendo(lugar, true, unRenglon)
                        IconButton({ poner(antes) }, enabled = antes != null) { Icon(painterResource(R.drawable.ic_chevron_right), "Mover $nombre antes", Modifier.rotate(180f)) }
                        IconButton({ poner(despues) }, enabled = despues != null) { Icon(painterResource(R.drawable.ic_chevron_right), "Mover $nombre después") }
                        IconButton({ elegida = null; onCambio(actuales.sinPieza(lugar)) }, enabled = !conUna || actuales.sumOf { it.size } > 1) { Icon(painterResource(R.drawable.ic_delete), "Quitar $nombre") }
                    }
                }
                if (agregando) {
                    val usadas = actuales.flatten().map { it.pieza }.toSet()
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        todas.filter { it.repetible || it !in usadas }.forEach { p ->
                            val nueva = actuales.conPieza(p, lugar, unRenglon)
                            FilterChip(false, { poner(nueva) }, { Text(p.titulo, maxLines = 1) }, enabled = nueva != null, leadingIcon = { Icon(painterResource(R.drawable.ic_add), null, Modifier.size(16.dp)) })
                        }
                    }
                }
            }
        }
    }
}

// ---------- Vista previa ----------

// Dos teléfonos en chico, el reproductor e Inicio, con las piezas donde el tema las puso. Es un esquema, no la pantalla de verdad
@Composable
internal fun MuestraDeAcomodo(t: TemaPropio, modifier: Modifier = Modifier) {
    val oscuro = modoConTema(PreferenciasVisuales.tema, t, TemasUsuario.claro).oscuro(androidx.compose.foundation.isSystemInDarkTheme())
    val c = coloresConTema(t, oscuro)
    Row(modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = "Cómo acomoda ${t.nombre} el reproductor e Inicio" }, Arrangement.spacedBy(12.dp)) {
        Telefono(t, oscuro, c, Modifier.weight(1f)) { ReproductorEnChico(t, c) }
        Telefono(t, oscuro, c, Modifier.weight(1f)) { InicioEnChico(t, c) }
    }
}

@Composable
private fun Telefono(t: TemaPropio, oscuro: Boolean, c: ColorScheme, modifier: Modifier, contenido: @Composable () -> Unit) {
    val fondo = fondoCompletoDeTema(t, oscuro, c.onSurface, 1f)
    val forma = RoundedCornerShape(18.dp)
    // No mide la letra del teléfono: con la grande no cabría el dibujo
    Box(modifier.aspectRatio(0.54f).clip(forma).background(c.background).then(fondo?.let { Modifier.background(it.fondo) } ?: Modifier).border(1.dp, c.outlineVariant, forma).padding(10.dp)) { contenido() }
}

@Composable
private fun RowScope.Raya(c: Color, alto: Dp = 4.dp, peso: Float = 1f) = Box(Modifier.weight(peso).height(alto).background(c, CircleShape))

@Composable
private fun Portadita(lado: Modifier, esquinas: Dp) {
    val estado = LocalEstadoReproductor.current
    Box(lado) { Caratula(estado?.titulo ?: "N", 120.dp, 0.dp, rellenar = true, forma = RoundedCornerShape(esquinas), id = estado?.idPortada ?: estado?.idActual, resolucionMax = 256) }
}

@Composable
private fun ReproductorEnChico(t: TemaPropio, c: ColorScheme) = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(5.dp)) {
    val r = t.reproductor
    val encabezado = r.encabezado ?: ENCABEZADO_DE_REPRODUCTOR.map { PiezaPuesta(it) }
    if (encabezado.isNotEmpty()) RenglonEnChico(encabezado, t, c)
    Portadita(Modifier.fillMaxWidth().weight(1f).padding(vertical = 2.dp), if (r.portada == PortadaTema.TARJETA) ((r.esquinas ?: 20) / 3f).dp else 0.dp)
    (r.acomodo ?: ACOMODO_DE_REPRODUCTOR).forEach { RenglonEnChico(it, t, c) }
}

@Composable
private fun RenglonEnChico(renglon: List<PiezaPuesta<PiezaReproductor>>, t: TemaPropio, c: ColorScheme) {
    val seEstira = renglon.any { it.pieza.ancha || it.pieza == PiezaReproductor.CALIDAD }
    Row(Modifier.fillMaxWidth(), if (seEstira) Arrangement.spacedBy(3.dp) else Arrangement.SpaceEvenly, Alignment.CenterVertically) {
        renglon.forEach { p ->
            val icono = iconoDe(p.pieza)
            val tenue = c.onSurface.copy(alpha = 0.35f)
            when {
                p.pieza == PiezaReproductor.REPRODUCIR && t.reproductor.boton != BotonTema.SOLO -> {
                    val fuerte = if (t.reproductor.colorBoton == TintaTema.TEXTO) c.onSurface else c.primary
                    Box(Modifier.size(22.dp).background(fuerte, CircleShape), contentAlignment = Alignment.Center) { Icon(painterResource(R.drawable.ic_play), null, Modifier.size(12.dp), tint = Color(textoSobre(fuerte.toArgb()))) }
                }
                icono != null -> Icon(painterResource(icono), null, Modifier.size(if (p.pieza == PiezaReproductor.REPRODUCIR) 22.dp else 13.dp), tint = c.onSurface)
                p.pieza == PiezaReproductor.TITULOS -> Column(
                    Modifier.weight(1f), Arrangement.spacedBy(3.dp), if (t.reproductor.titulo == TituloTema.CENTRO) Alignment.CenterHorizontally else Alignment.Start
                ) {
                    Box(Modifier.fillMaxWidth(0.8f).height(6.dp).background(c.onSurface, CircleShape))
                    Box(Modifier.fillMaxWidth(0.5f).height(4.dp).background(tenue, CircleShape))
                }
                p.pieza == PiezaReproductor.BARRA -> {
                    val tinta = if (t.reproductor.colorBarra == TintaTema.TEXTO) c.onSurface else c.primary
                    Raya(tinta, 3.dp, 0.4f); Raya(tenue, 3.dp, 0.6f)
                }
                p.pieza == PiezaReproductor.VOLUMEN -> { Raya(c.onSurface, 3.dp, 0.6f); Raya(tenue, 3.dp, 0.4f) }
                p.pieza == PiezaReproductor.ESPACIO -> Spacer(Modifier.weight(1f))
                p.pieza == PiezaReproductor.HUECO -> Spacer(Modifier.size(((p.medida ?: 16) / 4f).dp))
                p.pieza == PiezaReproductor.INSIGNIA -> Box(Modifier.size(14.dp).background(c.primary, CircleShape))
                p.pieza == PiezaReproductor.CALIDAD -> Raya(tenue, 7.dp)
                p.pieza.ancha -> Raya(tenue)
                // Los tiempos
                else -> Box(Modifier.size(12.dp, 4.dp).background(tenue, CircleShape))
            }
        }
    }
}

@Composable
private fun InicioEnChico(t: TemaPropio, c: ColorScheme) = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp)) {
    val tenue = c.onSurface.copy(alpha = 0.35f)
    val tarjeta = c.surfaceContainerHigh
    val e = t.esquinas ?: 24
    Column(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(4.dp)), Arrangement.spacedBy(7.dp)) {
        // Con más, lo de abajo saldría aplastado
        seccionesDeInicio(t).take(4).forEach { s ->
            when (s) {
                SeccionDeInicio.ENCABEZADO -> Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                    encabezadoDeInicio(t).forEach { p ->
                        when (p) {
                            PiezaEncabezado.SALUDO -> Raya(c.onSurface, 7.dp)
                            PiezaEncabezado.ESPACIO -> Spacer(Modifier.weight(1f))
                            else -> Box(Modifier.size(11.dp).background(if (p == PiezaEncabezado.PERFIL) c.primary else tenue, CircleShape))
                        }
                    }
                }
                SeccionDeInicio.ACCESOS -> repeat(2) {
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) { repeat(2) { Box(Modifier.weight(1f).height(15.dp).background(tarjeta, RoundedCornerShape((e / 6f).dp))) } }
                }
                SeccionDeInicio.MEZCLAS -> if (t.inicio.mezclas == MezclasTema.TARJETAS) Cuadros(t, c) else Box(Modifier.fillMaxWidth().height(52.dp).background(c.primaryContainer, RoundedCornerShape((e / 3f).dp)))
                else -> Cuadros(t, c)
            }
        }
    }
    val m = t.mini
    Row(Modifier.fillMaxWidth().background(c.surfaceContainerHighest, RoundedCornerShape(((m.esquinas ?: 28) / 3f).dp)).padding(5.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        (m.piezas ?: PIEZAS_DE_MINI).forEach { p ->
            val icono = iconoDe(p)
            when {
                icono != null -> Icon(painterResource(icono), null, Modifier.size(12.dp), tint = c.onSurface)
                p == PiezaMini.PORTADA -> Portadita(Modifier.size(18.dp), 3.dp)
                p == PiezaMini.TEXTOS -> Raya(c.onSurface, 5.dp)
                else -> Spacer(Modifier.weight(1f))
            }
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        pestanasDeTema(t).forEachIndexed { i, p ->
            val tinta = if (i > 0) c.onSurfaceVariant else if (t.navegacion.color == TintaTema.TEXTO) c.onSurface else c.primary
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(painterResource(p.pestana?.let(::iconoDePestana) ?: R.drawable.ic_search), null, Modifier.size(12.dp), tint = tinta)
                if (t.navegacion.etiquetas != false) Text(
                    nombreDePestana(t, p), color = tinta, maxLines = 1, softWrap = false, overflow = TextOverflow.Clip, fontWeight = FontWeight.Medium,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 5.sp, lineHeight = 6.sp, letterSpacing = 0.sp)
                )
            }
        }
    }
}

@Composable
private fun Cuadros(t: TemaPropio, c: ColorScheme) = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
    val grande = t.inicio.titulos == TitulosInicioTema.GRANDES
    Box(Modifier.width(if (grande) 60.dp else 44.dp).height(if (grande) 6.dp else 4.dp).background(if (grande) c.onSurface else c.primary, CircleShape))
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(5.dp)) {
        repeat(if ((t.inicio.portadas ?: 132) > 140) 2 else 3) { Box(Modifier.weight(1f).aspectRatio(1f).background(c.surfaceContainerHigh, RoundedCornerShape(((t.esquinas ?: 24) / 4f).dp))) }
    }
}
