package com.project.nepantla

import android.widget.FrameLayout
import android.widget.RemoteViews
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.CancellationException

// ---------- Dibujos chicos para elegir viendo: temas y visualizadores (rediseño, interfaz 0.35.0) ----------

// Los colores que tendría la app con ese tema (null: Nepantla Expresive), con los mismos cálculos
@Composable
internal fun coloresConTema(t: TemaPropio?, oscuro: Boolean): ColorScheme {
    // Sin acento propio lo pone la portada: aquí, el que haya ahora
    val semilla = t?.paleta(oscuro)?.acento?.let(::Color) ?: MaterialTheme.colorScheme.primary
    return remember(t, oscuro, semilla, PreferenciasVisuales.color, PreferenciasVisuales.intensidad) {
        val base = if (oscuro) darkColorScheme() else lightColorScheme()
        val sinTema = esquemaDeColor(semilla, base, oscuro)
        if (t == null) sinTema else conTema(sinTema, oscuro, t, semilla) { esquemaDeColor(it, base, oscuro) }
    }
}

@Composable
private fun oscuroConTema(t: TemaPropio?): Boolean = modoConTema(PreferenciasVisuales.tema, t, TemasUsuario.claro).oscuro(isSystemInDarkTheme())

// La app en chico: portada y título, un botón y una tarjeta. El que está puesto lleva la orilla del color principal
@Composable
internal fun MiniaturaDeTema(t: TemaPropio?, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val nombre = t?.nombre ?: SIN_TEMA
    val enUso = TemasUsuario.elegido?.clave == t?.clave
    val oscuro = oscuroConTema(t)
    val c = coloresConTema(t, oscuro)
    val fondo = t?.let { fondoCompletoDeTema(it, oscuro, c.onSurface, 1f) }
    val tarjeta = if (oscuro) c.surfaceContainerHighest else c.surfaceContainerHigh
    fun esquinas(normal: Int) = RoundedCornerShape((normal * (t?.esquinas ?: 24) / 24f).dp)
    val forma = RoundedCornerShape(esquina(22))
    val estado = LocalEstadoReproductor.current
    // Mide siempre lo mismo: al deslizar la fila, lo de abajo ya no brinca (Andrew, 29 dic 2026)
    Column(modifier.selectable(enUso, role = Role.RadioButton, onClick = onClick), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Box {
        Column(
            Modifier.fillMaxWidth().aspectRatio(0.87f).clip(forma).background(c.background).then(fondo?.let { Modifier.background(it.fondo) } ?: Modifier)
                .border(if (enUso) 3.dp else 1.dp, if (enUso) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, forma).padding(12.dp)
                .clearAndSetSemantics {},
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Caratula(estado?.titulo.orEmpty(), 34.dp, 10.dp, forma = esquinas(10), id = estado?.idPortada ?: estado?.idActual, resolucionMax = 144)
                Box(Modifier.weight(1f).height(8.dp).background(c.onSurface, CircleShape))
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.weight(1f).height(22.dp).background(tarjeta, esquinas(11)))
                Box(Modifier.size(24.dp).background(c.primary, CircleShape))
            }
            Box(Modifier.fillMaxWidth().height(20.dp).background(c.secondaryContainer, esquinas(8)))
        }
        if (enUso) Text(
            "En uso", Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp).background(MaterialTheme.colorScheme.primary, CircleShape).padding(horizontal = 10.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onPrimary, maxLines = 1
        )
        }
        Text(nombre, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

// Lo que suena, con los colores que se le den. `oscuro` y `t`: para enseñar un tema que no está puesto
@Composable
internal fun MuestraDelReproductor(c: ColorScheme, descripcion: String, modifier: Modifier = Modifier, t: TemaPropio? = null, oscuro: Boolean = false, detras: (@Composable () -> Unit)? = null) {
    val estado = LocalEstadoReproductor.current
    val fondo = t?.let { fondoCompletoDeTema(it, oscuro, c.onSurface, 1f) }
    val letra = if (t != null) letraDeTema(t, letraDeLaApp()) else MaterialTheme.typography
    fun esquinas(normal: Int) = if (t != null) RoundedCornerShape((normal * (t.esquinas ?: 24) / 24f).dp) else RoundedCornerShape(esquina(normal))
    Box(
        modifier.fillMaxWidth().clip(esquinas(28)).background(c.background).then(fondo?.let { Modifier.background(it.fondo) } ?: Modifier)
            .border(1.dp, c.outlineVariant, esquinas(28)).clearAndSetSemantics { contentDescription = descripcion }
    ) {
        if (detras != null) Box(Modifier.matchParentSize()) { detras() }
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Caratula(estado?.titulo ?: "N", 116.dp, 24.dp, forma = esquinas(24), id = estado?.idPortada ?: estado?.idActual, resolucionMax = 512)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(estado?.titulo ?: "Tu canción", style = letra.titleMedium, fontWeight = FontWeight.SemiBold, color = c.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(estado?.artista ?: "Su artista", style = letra.bodyMedium, color = c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val r = t?.reproductor
                fun tinta(x: TintaTema?) = if (x == TintaTema.TEXTO) c.onSurface else c.primary
                BarraOndulada(
                    0.6f, animar = false, colorActivo = tinta(r?.colorBarra), colorFondo = c.onSurface.copy(alpha = 0.22f), modifier = Modifier.fillMaxWidth().height(18.dp),
                    grosor = (r?.grosor ?: 4).dp, indicador = r?.indicador ?: IndicadorTema.RAYA
                )
                Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val fuerte = if (r?.controles == ControlesTema.SUELTOS) tinta(r.colorBoton) else c.primary
                    if (r?.controles == ControlesTema.SUELTOS && r.boton == BotonTema.SOLO) Icon(painterResource(R.drawable.ic_pause), null, Modifier.size(42.dp), tint = fuerte)
                    else Box(Modifier.size(42.dp).background(fuerte, CircleShape), contentAlignment = Alignment.Center) {
                        Icon(painterResource(R.drawable.ic_pause), null, Modifier.size(20.dp), tint = Color(textoSobre(fuerte.toArgb())))
                    }
                    Box(Modifier.size(42.dp).background(c.secondaryContainer, esquinas(14)), contentAlignment = Alignment.Center) {
                        Icon(painterResource(R.drawable.ic_next), null, Modifier.size(20.dp), tint = c.onSecondaryContainer)
                    }
                }
            }
        }
    }
}

// Cómo se vería con un tema, en la luz que tendría al ponerlo
@Composable
internal fun MuestraDeTema(t: TemaPropio?, modifier: Modifier = Modifier) {
    val oscuro = oscuroConTema(t)
    MuestraDelReproductor(coloresConTema(t, oscuro), "Vista previa de ${t?.nombre ?: SIN_TEMA}", modifier, t, oscuro)
}

// El widget de verdad, dibujado por las mismas funciones que el de la pantalla de inicio. Aquí sus botones no hacen nada
@Composable
internal fun MuestraDeWidget(t: TemaPropio?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val estado = LocalEstadoReproductor.current
    val e = EstadoWidget(estado?.titulo, estado?.artista, estado?.idPortada ?: estado?.idActual, estado?.reproduciendo == true)
    // Con la portada arriba hace falta más alto que ancho
    val alto = if (aspectoDeWidget(t, PreferenciasVisuales.fondoConPortada).acomodo == AcomodoWidgetTema.LADO) 130 else 230
    val luz = isSystemInDarkTheme()
    BoxWithConstraints(modifier.fillMaxWidth().height(alto.dp).clearAndSetSemantics { contentDescription = "Vista previa del widget" }) {
        val ancho = maxWidth.value.toInt()
        val vistas by produceState<RemoteViews?>(null, t, e, ancho, alto, luz, PreferenciasVisuales.amoled, PreferenciasVisuales.fondoConPortada) {
            value = try { armarWidget(context, e, e.id?.let { PortadaWidget.deLaApp(context, it) }, t, ancho, alto) } catch (c: CancellationException) { throw c } catch (x: Exception) { null }
        }
        AndroidView({ FrameLayout(it) }, Modifier.fillMaxSize()) { marco ->
            vistas?.let { v -> marco.removeAllViews(); marco.addView(v.apply(context.applicationContext, marco)) }
        }
    }
}

// Un visualizador, dibujado quieto. Tocarlo lo prende o lo apaga
@Composable
internal fun MiniaturaDeVisualizador(v: Visualizador, modifier: Modifier = Modifier) {
    val puesto = Extensiones.encendida(v)
    val c = MaterialTheme.colorScheme
    val forma = RoundedCornerShape(esquina(22))
    val estado = LocalEstadoReproductor.current
    Column(modifier.toggleable(puesto, role = Role.Switch) { Extensiones.cambiar(v, it) }) {
        Box(Modifier.fillMaxWidth().aspectRatio(1.25f).clip(forma).background(Color.Black).border(3.dp, if (puesto) c.primary else Color.Transparent, forma)) {
            when (v) {
                Visualizador.IMAGEN -> Caratula(estado?.titulo ?: v.titulo, 110.dp, 0.dp, rellenar = true, id = estado?.idPortada ?: estado?.idActual, resolucionMax = 256)
                Visualizador.AGUJERO -> Canvas(Modifier.fillMaxSize()) {
                    val r = size.minDimension * 0.42f
                    drawCircle(Brush.radialGradient(0.45f to Color.Transparent, 0.5f to Color(0xFFFFB366), 0.75f to Color(0xFF8A4B1C), 1f to Color.Transparent, center = center, radius = r), r)
                }
                Visualizador.BANDAS -> Canvas(Modifier.fillMaxSize()) {
                    val n = 9; val ancho = size.width / (n * 2 + 1)
                    val altos = floatArrayOf(0.55f, 0.8f, 0.95f, 0.7f, 0.85f, 0.6f, 0.45f, 0.5f, 0.3f)
                    for (i in 0 until n) {
                        val alto = size.height * 0.8f * altos[i]
                        drawRect(Color(0xFF8B5CF6), Offset(ancho * (i * 2 + 1), size.height - alto), Size(ancho, alto))
                    }
                }
            }
            if (puesto) Box(Modifier.align(Alignment.TopEnd).padding(8.dp).size(22.dp).background(c.primary, CircleShape), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_check), null, Modifier.size(14.dp), tint = c.onPrimary)
            }
        }
        Text(v.titulo, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
