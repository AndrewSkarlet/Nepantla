package com.project.nepantla

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow

// ---------- La curva y los controles del ecualizador (Interfaz 1.2.0 #19) ----------

// Lugar de una frecuencia a lo ancho, de 20 Hz (0) a 20 kHz (1), y al revés
fun lugarDeHz(hz: Double): Float = (log10(hz / FRECUENCIA_MIN_EQ) / log10(FRECUENCIA_MAX_EQ / FRECUENCIA_MIN_EQ)).toFloat().coerceIn(0f, 1f)
fun hzDeLugar(lugar: Float): Double =
    Math.round(FRECUENCIA_MIN_EQ * (FRECUENCIA_MAX_EQ / FRECUENCIA_MIN_EQ).pow(lugar.toDouble())).toDouble().coerceIn(FRECUENCIA_MIN_EQ, FRECUENCIA_MAX_EQ)

// El ancho (Q) también va por proporción: de 0.1 a 1 hay tanto recorrido como de 1 a 10
fun lugarDeQ(q: Double, maximo: Double): Float = (log10(q / Q_MIN_EQ) / log10(maximo / Q_MIN_EQ)).toFloat().coerceIn(0f, 1f)
fun qDeLugar(lugar: Float, maximo: Double): Double = (Math.round(Q_MIN_EQ * (maximo / Q_MIN_EQ).pow(lugar.toDouble()) * 100) / 100.0).coerceIn(Q_MIN_EQ, maximo)

// «80», «1k», «12.5k»
fun textoHzCorto(hz: Double): String {
    fun n(x: Double, decimales: Int) = String.format(java.util.Locale.US, "%.${decimales}f", x).let { if ('.' in it) it.trimEnd('0').trimEnd('.') else it }
    return if (hz >= 1000) n(hz / 1000, 2) + "k" else n(hz, 1)
}

// «+4.5», «−3», «0»
fun textoDbCorto(db: Double): String = String.format(java.util.Locale.US, "%+.1f", db).removeSuffix(".0").replace('-', '−').let { if (it == "+0" || it == "−0") "0" else it }

// Los números de los filtros del paramétrico, o un punto por banda del gráfico
data class PuntoEq(val hz: Double, val numero: Int?, val elegido: Boolean = false, val apagado: Boolean = false)

// Cuántos dB caben arriba y abajo: 12, o más si la curva se sale
fun escalaDeCurva(db: List<Double>): Double = listOf(12.0, 18.0, 24.0, 36.0).firstOrNull { m -> db.all { abs(it) <= m } } ?: 48.0

// La que calcula Core con los mismos coeficientes que suenan. `curva` null: aún no se sabe
@Composable
fun DibujoDeCurva(curva: CurvaEq?, puntos: List<PuntoEq>, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    val medidor = rememberTextMeasurer()
    val rotulo = MaterialTheme.typography.labelSmall.copy(color = c.onSurfaceVariant)
    val fondo = colorTarjeta()
    Canvas(modifier.fillMaxWidth().height(148.dp).semantics { contentDescription = "Curva del ecualizador" }) {
        val alto = size.height - 20.dp.toPx()
        val db = curva?.bandasDb.orEmpty()
        val escala = escalaDeCurva(db)
        fun y(v: Double) = (alto / 2 - v.coerceIn(-escala, escala) / escala * (alto / 2 - 10.dp.toPx())).toFloat()
        listOf(100.0 to "100", 1000.0 to "1k", 10_000.0 to "10k").forEach { (hz, texto) ->
            val x = lugarDeHz(hz) * size.width
            drawLine(c.outlineVariant, Offset(x, 0f), Offset(x, alto), 1.dp.toPx())
            val t = medidor.measure(texto, rotulo)
            drawText(t, topLeft = Offset(x - t.size.width / 2f, alto + 4.dp.toPx()))
        }
        drawLine(c.outline, Offset(0f, y(0.0)), Offset(size.width, y(0.0)), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 5.dp.toPx())))
        if (curva == null || db.size < 2) return@Canvas
        val linea = Path()
        db.forEachIndexed { i, v -> (lugarDeHz(curva.frecuenciasHz[i]) * size.width).let { x -> if (i == 0) linea.moveTo(x, y(v)) else linea.lineTo(x, y(v)) } }
        val area = Path().apply { addPath(linea); lineTo(lugarDeHz(curva.frecuenciasHz.last()) * size.width, y(0.0)); lineTo(lugarDeHz(curva.frecuenciasHz.first()) * size.width, y(0.0)); close() }
        drawPath(area, c.primary.copy(alpha = 0.14f))
        drawPath(linea, c.primary, style = Stroke(3.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        puntos.sortedBy { it.elegido }.forEach { p ->
            val i = curva.frecuenciasHz.indexOfFirst { it >= p.hz }.takeIf { it >= 0 } ?: db.lastIndex
            val radio = if (p.numero == null) 4.5.dp.toPx() else if (p.elegido) 11.dp.toPx() else 9.dp.toPx()
            val centro = Offset((lugarDeHz(p.hz) * size.width).coerceIn(radio, size.width - radio), y(db[i]))
            val color = if (p.apagado) c.outline else c.primary
            drawCircle(if (p.numero == null || p.elegido) color else fondo, radio, centro)
            drawCircle(color, radio, centro, style = Stroke(2.dp.toPx()))
            p.numero?.let { n ->
                val t = medidor.measure("$n", TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Bold, color = if (p.elegido) c.onPrimary else color))
                drawText(t, topLeft = centro - Offset(t.size.width / 2f, t.size.height / 2f))
            }
        }
    }
}

// Las 10 bandas del modo gráfico. Se arrastra desde donde está (tocar no la hace saltar: al desplazar la página no se mueve
// sola) y con dos toques vuelve a 0
@Composable
fun BandasGraficas(gananciasDb: List<Double>, onCambio: (Int, Double) -> Unit) {
    Row(Modifier.fillMaxWidth().height(256.dp)) {
        gananciasDb.forEachIndexed { i, db -> Banda(CENTROS_GRAFICO_EQ[i], db) { onCambio(i, it) } }
    }
}

@Composable
private fun RowScope.Banda(hz: Double, db: Double, onCambio: (Double) -> Unit) {
    val c = MaterialTheme.colorScheme
    val actual by rememberUpdatedState(db)
    val cambiar by rememberUpdatedState(onCambio)
    var arrastre by remember { mutableFloatStateOf(0f) }
    val (carril, relleno, orilla) = Triple(c.secondaryContainer, c.primary, colorTarjeta())
    fun mandar(v: Double) = ((Math.round(v * 2) / 2.0).coerceIn(-GANANCIA_GRAFICO_MAX_DB, GANANCIA_GRAFICO_MAX_DB)).let { if (it != actual) cambiar(it) }
    val nombre = textoHzCorto(hz).let { if (hz < 1000) "${Math.round(hz)}" else it }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.weight(1f).fillMaxHeight().semantics(mergeDescendants = true) {
            contentDescription = "$nombre hercios"
            stateDescription = "${textoDbCorto(db)} decibeles"
            progressBarRangeInfo = ProgressBarRangeInfo(db.toFloat(), -GANANCIA_GRAFICO_MAX_DB.toFloat()..GANANCIA_GRAFICO_MAX_DB.toFloat(), 47)
            setProgress { mandar(it.toDouble()); true }
        }
    ) {
        Text(
            textoDbCorto(db), autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(7.sp, 10.sp, 0.5.sp), lineHeight = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false,
            // El valor en pastilla, del mismo color que el de las barras horizontales (ValorEnPastilla)
            color = if (db == 0.0) c.onSurfaceVariant else c.onPrimaryContainer,
            modifier = Modifier.background(if (db == 0.0) Color.Transparent else c.primaryContainer, RoundedCornerShape(10.dp)).padding(horizontal = 2.dp, vertical = 2.dp)
        )
        Box(
            Modifier.weight(1f).fillMaxWidth()
                .pointerInput(Unit) { detectTapGestures(onDoubleTap = { mandar(0.0) }) }
                .pointerInput(Unit) {
                    detectVerticalDragGestures(onDragStart = { arrastre = actual.toFloat() }) { cambio, dy ->
                        cambio.consume()
                        val tope = GANANCIA_GRAFICO_MAX_DB.toFloat()
                        arrastre = (arrastre - dy / size.height * tope * 2).coerceIn(-tope, tope)
                        mandar(arrastre.toDouble())
                    }
                }
                .drawBehind {
                    // Como las barras horizontales (Slider de Material 3): carril de 16 dp, lo elegido en el color
                    // principal (aquí desde 0 dB), y la perilla es una raya delgada separada del carril por un hueco
                    val ancho = 16.dp.toPx()
                    val x = (size.width - ancho) / 2
                    val perilla = Size(minOf(44.dp.toPx(), size.width - 2.dp.toPx()), 4.dp.toPx())
                    val hueco = 6.dp.toPx()
                    val margen = perilla.height / 2 + hueco
                    val y = margen + ((GANANCIA_GRAFICO_MAX_DB - db) / (GANANCIA_GRAFICO_MAX_DB * 2)).toFloat() * (size.height - margen * 2)
                    val medio = size.height / 2
                    drawRoundRect(carril, Offset(x, 0f), Size(ancho, size.height), CornerRadius(ancho / 2))
                    if (db != 0.0) drawRoundRect(relleno, Offset(x, minOf(y, medio)), Size(ancho, abs(medio - y)), CornerRadius(2.dp.toPx()))
                    // El hueco alrededor de la perilla, del color de la tarjeta
                    drawRect(orilla, Offset(x, y - perilla.height / 2 - hueco), Size(ancho, perilla.height + hueco * 2))
                    drawRoundRect(relleno, Offset((size.width - perilla.width) / 2, y - perilla.height / 2), perilla, CornerRadius(perilla.height / 2))
                }
        )
        Text(nombre, fontSize = 10.sp, lineHeight = 14.sp, maxLines = 1, softWrap = false, color = c.onSurfaceVariant)
    }
}
