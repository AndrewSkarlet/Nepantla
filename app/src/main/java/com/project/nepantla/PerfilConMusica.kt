package com.project.nepantla

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

// ---------- La foto del perfil, con la música alrededor (Andrew, 28 dic 2026) ----------
//
// Cada barra es una banda de lo que suena, medida por Core igual que en los visualizadores. En pausa se quedan en puntos y nada se mide.

private const val BARRAS = BANDAS_VISUALES * 2

// Qué banda lleva cada barra, desde arriba y en el sentido del reloj: los graves arriba y los agudos abajo, iguales de los dos lados
internal fun bandaDeBarra(i: Int): Int = if (i < BANDAS_VISUALES) i else BARRAS - 1 - i

// `radio`: dónde empiezan. `largo`: lo más que miden. El lado derecho lleva un color y el izquierdo otro
internal fun DrawScope.barrasAlrededor(radio: Float, largo: Float, grueso: Float, derecha: Color, izquierda: Color, nivel: (Int) -> Float) {
    for (i in 0 until BARRAS) {
        val a = ((i + 0.5f) / BARRAS * 2 - 0.5f) * PI.toFloat()
        val d = Offset(cos(a), sin(a))
        val l = largo * nivel(bandaDeBarra(i)).coerceIn(0f, 1f)
        drawLine(if (i < BANDAS_VISUALES) derecha else izquierda, center + d * radio, center + d * (radio + l + 0.1f), grueso, StrokeCap.Round)
    }
}

@Composable
internal fun FotoConMusica(tamano: Dp, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val estado = LocalEstadoReproductor.current
    val suena = estado?.reproduciendo == true && PreferenciasVisuales.animaciones
    // Al pausar bajan poco a poco; ya abajo, se deja de medir
    val fuerza by animateFloatAsState(if (suena) 1f else 0f, tween(500), label = "barrasDelPerfil")
    val c = MaterialTheme.colorScheme
    Box(modifier.size(tamano), contentAlignment = Alignment.Center) {
        if (estado != null && (suena || fuerza > 0f)) {
            val musica = rememberMusicaVisible(estado)
            Barras(c.primary, c.tertiary) { musica.cuadro; musica.bandas[it] * fuerza }
        } else Barras(c.primary, c.tertiary) { 0f }
        AvatarPerfil(tamano * 0.58f, onClick = onClick)
    }
}

@Composable
private fun Barras(derecha: Color, izquierda: Color, nivel: (Int) -> Float) = Canvas(Modifier.fillMaxSize()) {
    val r = size.minDimension / 2
    barrasAlrededor(r * 0.66f, r * 0.30f, r * 0.04f, derecha, izquierda, nivel)
}

// ---------- Las cifras del periodo ----------

data class CifrasDeEscucha(val minutos: Long, val reproducciones: Int, val canciones: Int)

// Solo cuentan como canciones las que siguen en el teléfono
fun cifrasDe(escuchas: Map<Long, Escucha>, enBiblioteca: Set<Long>) =
    CifrasDeEscucha(escuchas.values.sumOf { it.segundos } / 60, escuchas.values.sumOf { it.veces }, escuchas.keys.count { it in enBiblioteca })

// Qué tan llena va cada cifra: contra el mes en que fue más alta. Con «Todo» no hay con qué comparar, y van llenas
fun llenoContra(valor: Long, mejor: Long): Float = if (mejor <= 0) 0f else (valor.toFloat() / mejor).coerceIn(0f, 1f)

// Lo que explica el color. null: no hace falta (con «Todo», o si solo hay un mes con música)
fun textoDeMejorMes(cifras: CifrasDeEscucha, meses: List<CifrasDeEscucha>, periodo: Int): String? {
    val conMusica = meses.filter { it.minutos > 0 }
    if (periodo > 1 || conMusica.size < 2) return null
    return if (cifras.minutos >= conMusica.maxOf { it.minutos }) "Es tu mejor mes hasta ahora." else "El color sube conforme te acercas a tu mejor mes."
}

@Composable
internal fun CifrasDelPerfil(cifras: CifrasDeEscucha, meses: List<CifrasDeEscucha>, periodo: Int) {
    val c = MaterialTheme.colorScheme
    val todo = periodo > 1
    fun lleno(de: (CifrasDeEscucha) -> Long) = if (todo) 1f else llenoContra(de(cifras), meses.maxOfOrNull(de) ?: 0)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Cifra("${cifras.minutos}", if (cifras.minutos == 1L) "minuto" else "minutos", FormasExpresivas[0], lleno { it.minutos }, c.primaryContainer, c.onPrimaryContainer, Modifier.weight(1f))
        Cifra("${cifras.reproducciones}", if (cifras.reproducciones == 1) "reproducción" else "reproducciones", FormaGalleta6, lleno { it.reproducciones.toLong() }, c.tertiaryContainer, c.onTertiaryContainer, Modifier.weight(1f))
        Cifra("${cifras.canciones}", if (cifras.canciones == 1) "canción" else "canciones", FormaGalleta7, lleno { it.canciones.toLong() }, c.secondaryContainer, c.onSecondaryContainer, Modifier.weight(1f))
    }
    textoDeMejorMes(cifras, meses, periodo)?.let { Text(it, Modifier.padding(horizontal = 6.dp), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant) }
}

@Composable
private fun Cifra(numero: String, rotulo: String, forma: Shape, lleno: Float, color: Color, tinta: Color, modifier: Modifier) {
    val alto by animateFloatAsState(lleno, tween(600), label = "lleno")
    val vacio = color.copy(alpha = 0.38f)
    Column(modifier.semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(100.dp).clip(forma).background(vacio).drawBehind { drawRect(color, Offset(0f, size.height * (1 - alto)), Size(size.width, size.height * alto)) },
            contentAlignment = Alignment.Center
        ) {
            // «12 345» no cabe con el tamaño de «412»
            Text(numero, style = if (numero.length > 4) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = tinta, maxLines = 1)
        }
        Spacer(Modifier.height(6.dp))
        Text(rotulo, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}
