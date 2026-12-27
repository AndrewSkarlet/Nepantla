package com.project.nepantla

import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.layout.Layout
import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog

// ---------- Piezas de las páginas de Ajustes (Interfaz 1.2.0 #17) ----------
//
// Material 3 Expressive: cada función va en un contenedor. El icono, sobre un fondo tonal; las opciones, en píldoras
// rellenas; y lo que se elige, en el color principal y más redondo.

// Como en el diseño, los iconos de una lista alternan cuadro redondeado y círculo
@Composable
fun IconoEnContenedor(@DrawableRes icono: Int, modifier: Modifier = Modifier, redondo: Boolean = false, tamano: Dp = 44.dp) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.size(tamano).background(MaterialTheme.colorScheme.secondaryContainer, if (redondo) CircleShape else RoundedCornerShape(16.dp))
    ) { Icon(painterResource(icono), null, Modifier.size(tamano / 2), tint = MaterialTheme.colorScheme.onSecondaryContainer) }
}

data class Opcion(val texto: String, val disponible: Boolean = true)

// Cuántas caben en cada fila, sin cortar ninguna: el tamaño de cada fila
fun repartirEnFilas(anchos: List<Int>, disponible: Int, espacio: Int): List<Int> {
    val filas = ArrayList<Int>()
    var usado = 0
    anchos.forEach { a ->
        if (filas.isEmpty() || usado + espacio + a > disponible) { filas += 1; usado = a } else { filas[filas.lastIndex]++; usado += espacio + a }
    }
    return filas
}

// El ancho de cada pieza de una fila: todas iguales si así caben; si no, cada una el suyo y se reparte lo que sobra
fun anchosDeFila(anchos: List<Int>, disponible: Int, espacio: Int): List<Int> {
    if (anchos.isEmpty()) return anchos
    val libre = disponible - espacio * (anchos.size - 1)
    val igual = libre / anchos.size
    if (anchos.max() <= igual) return anchos.map { igual }
    val sobra = (libre - anchos.sum()).coerceAtLeast(0) / anchos.size
    return anchos.map { it + sobra }
}

// Llena cada fila sin cortar ningún texto (FlowRow con peso los cortaba)
@Composable
internal fun FilasQueLlenan(espacio: Dp, contenido: @Composable () -> Unit) = Layout(contenido, Modifier.fillMaxWidth()) { piezas, limites ->
    val ancho = limites.maxWidth
    val hueco = espacio.roundToPx()
    val anchos = piezas.map { it.maxIntrinsicWidth(Constraints.Infinity).coerceAtMost(ancho) }
    val filas = repartirEnFilas(anchos, ancho, hueco)
    var i = 0
    val puestas = filas.map { n ->
        anchosDeFila(anchos.subList(i, i + n), ancho, hueco).mapIndexed { k, w -> piezas[i + k].measure(Constraints.fixedWidth(w)) }.also { i += n }
    }
    layout(ancho, puestas.sumOf { f -> f.maxOf { it.height } } + hueco * (puestas.size - 1).coerceAtLeast(0)) {
        var y = 0
        puestas.forEach { f ->
            var x = 0
            f.forEach { it.placeRelative(x, y); x += it.width + hueco }
            y += f.maxOf { it.height } + hueco
        }
    }
}

// Varias opciones que no caben en una fila (con pocas, GrupoConectado). Las que aún no existen se ven, atenuadas
@Composable
fun GrupoOpciones(opciones: List<Opcion>, seleccion: Int, habilitado: Boolean = true, onSeleccion: (Int) -> Unit) {
    FilasQueLlenan(6.dp) {
        opciones.forEachIndexed { i, o -> PiezaOpcion(o, i == seleccion, habilitado, Role.RadioButton) { onSeleccion(i) } }
    }
}

// Las opciones arriba y, debajo, «Desactivado» a todo lo ancho. −1 = desactivado
@Composable
fun GrupoConDesactivado(opciones: List<Opcion>, seleccion: Int, onSeleccion: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        GrupoOpciones(opciones, seleccion, onSeleccion = onSeleccion)
        GrupoOpciones(listOf(Opcion("Desactivado")), if (seleccion < 0) 0 else -1) { onSeleccion(-1) }
    }
}

// Lo mismo, pero se pueden elegir varias (filtros): cada una se prende y se apaga
@Composable
fun GrupoOpcionesVarias(opciones: List<Opcion>, elegidas: Set<Int>, habilitado: Boolean = true, onAlternar: (Int) -> Unit) {
    FilasQueLlenan(6.dp) {
        opciones.forEachIndexed { i, o -> PiezaOpcion(o, i in elegidas, habilitado, Role.Checkbox) { onAlternar(i) } }
    }
}

@Composable
private fun PiezaOpcion(o: Opcion, elegida: Boolean, habilitado: Boolean, rol: Role, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val esquina by animateDpAsState(if (elegida) 24.dp else 12.dp, spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMediumLow), label = "esquina")
    val fondo by animateColorAsState(if (elegida) c.primary else colorSobreTarjeta(), label = "fondo")
    val forma = RoundedCornerShape(esquina)
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.height(48.dp).alpha(if (o.disponible && habilitado) 1f else 0.5f)
            .then(if (o.disponible && habilitado) Modifier.presionable(onClick = onClick, forma = forma) else Modifier)
            .background(fondo, forma).semantics { selected = elegida; role = rol }.padding(horizontal = 14.dp)
    ) {
        Text(
            if (o.disponible) o.texto else "${o.texto} · pronto", color = if (elegida) c.onPrimary else c.onSurface, maxLines = 1, softWrap = false,
            style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold
        )
    }
}

// Entre dos bloques de una página (tarjetas o grupos de filas): 11 dp, con los 3 que ya pone la página
internal val MARGEN_DE_BLOQUE = 4.dp

// Una función con sus opciones: título en el color principal, los controles y para qué sirve
@Composable
fun TarjetaFuncion(titulo: String, ayuda: String? = null, lados: Dp = 16.dp, contenido: @Composable ColumnScope.() -> Unit) {
    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        // `lados`: 0 dentro de una hoja, que ya pone sus márgenes
        modifier = Modifier.padding(horizontal = lados, vertical = MARGEN_DE_BLOQUE).fillMaxWidth().clip(RoundedCornerShape(esquina(24))).background(colorTarjeta()).padding(16.dp)
    ) {
        Text(titulo, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        contenido()
        ayuda?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

// La tarjeta del ajolote, arriba de cada página. Sin él (Apariencia) queda lo que dice
@Composable
fun TarjetaAjolote(
    dibujo: DibujoPixel, titulo: String, detalle: String?, enFila: Boolean = false, anchoDibujo: Dp = 176.dp,
    contenido: (@Composable ColumnScope.() -> Unit)? = null
) {
    val alineado = if (enFila) TextAlign.Start else TextAlign.Center
    val textos: @Composable (Modifier) -> Unit = { m ->
        Column(m, verticalArrangement = Arrangement.spacedBy(4.dp), horizontalAlignment = if (enFila) Alignment.Start else Alignment.CenterHorizontally) {
            Text(titulo, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, textAlign = alineado)
            detalle?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = alineado) }
        }
    }
    val base = Modifier.padding(horizontal = 16.dp, vertical = MARGEN_DE_BLOQUE).fillMaxWidth().clip(RoundedCornerShape(32.dp)).background(colorTarjeta())
    if (enFila) Row(base.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        if (PreferenciasVisuales.ajolote) Dibujo(dibujo, Modifier.width(anchoDibujo))
        textos(Modifier.weight(1f))
    } else Column(base.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (PreferenciasVisuales.ajolote) Dibujo(dibujo, Modifier.width(anchoDibujo))
        textos(Modifier)
        contenido?.invoke(this)
    }
}

@Composable
fun BotonGrande(texto: String, modifier: Modifier = Modifier, habilitado: Boolean = true, onClick: () -> Unit) =
    Button(onClick, modifier.fillMaxWidth().height(52.dp), enabled = habilitado) { Text(texto, fontWeight = FontWeight.Bold) }

@Composable
fun BotonTonal(texto: String, modifier: Modifier = Modifier, habilitado: Boolean = true, onClick: () -> Unit) =
    FilledTonalButton(onClick, modifier.fillMaxWidth().height(48.dp), enabled = habilitado, contentPadding = PaddingValues(horizontal = 12.dp)) {
        Text(texto, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }

// Lo que borra o deshace los datos o ajustes de una sección: rojo y con el bote de basura, al final de la
// sección (como el «Eliminar» del panel de selección). `modifier` reemplaza los márgenes de bloque
@Composable
fun BotonReiniciar(
    texto: String,
    modifier: Modifier = Modifier.padding(horizontal = 16.dp, vertical = MARGEN_DE_BLOQUE),
    habilitado: Boolean = true,
    onClick: () -> Unit
) = Button(
    onClick, modifier.fillMaxWidth().height(52.dp), enabled = habilitado,
    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError)
) {
    Icon(painterResource(R.drawable.ic_delete), contentDescription = null, modifier = Modifier.size(20.dp))
    Spacer(Modifier.width(8.dp))
    Text(texto, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

// Una pregunta antes de algo importante
@Composable
fun DialogoPregunta(titulo: String, texto: String, aceptar: String, rechazar: String, peligro: Boolean = false, onRechazar: () -> Unit, onAceptar: () -> Unit) {
    Dialog(onDismissRequest = onRechazar) {
        BarrasDeHoja(ajustarBordes = false)
        Surface(shape = RoundedCornerShape(esquina(32)), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.widthIn(max = 420.dp)) {
            Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(titulo, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                Text(texto, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                Button(
                    onAceptar, Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    colors = if (peligro) ButtonDefaults.buttonColors(MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.onError) else ButtonDefaults.buttonColors()
                ) { Text(aceptar, fontWeight = FontWeight.Bold) }
                TextButton(onRechazar, Modifier.fillMaxWidth().height(48.dp)) { Text(rechazar, fontWeight = FontWeight.Bold) }
            }
        }
    }
}
