package com.project.nepantla

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// ---------- Cómo se dibuja la revisión de calidad ----------

// Una duda no es un error: ámbar y no rojo
private val AMBAR_DUDA = Color(0xFFFFC266)
private val SOBRE_AMBAR = Color(0xFF2A1800)

@Composable
private fun textoDeDuda(): Color = if (MaterialTheme.colorScheme.onSurface.luminance() > 0.5f) AMBAR_DUDA else Color(0xFF8A5100)

@Composable
private fun MarcaDeAnimo(animo: Animo, tamano: Dp, forma: Shape) {
    val c = MaterialTheme.colorScheme
    val (fondo, encima) = when (animo) {
        Animo.BIEN -> c.primary to c.onPrimary
        Animo.AVISO -> AMBAR_DUDA to SOBRE_AMBAR
        Animo.MAL -> c.error to c.onError
    }
    Box(Modifier.size(tamano).background(fondo, forma), contentAlignment = Alignment.Center) {
        Icon(painterResource(if (animo == Animo.BIEN) R.drawable.ic_check else R.drawable.ic_flag), null, Modifier.size(tamano * 0.46f), tint = encima)
    }
}

@Composable
fun TituloDeGrupo(texto: String) =
    Text(texto, Modifier.padding(start = 12.dp, top = 20.dp, bottom = 10.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)

@Composable
fun NotaDeCalidad(texto: String) =
    Text(texto, Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

// Lo largo ocupa todo el ancho; lo corto va de dos en dos
fun deDosEnDos(datos: List<DatoDeCancion>): List<List<DatoDeCancion>> {
    val filas = mutableListOf<List<DatoDeCancion>>()
    var suelto: DatoDeCancion? = null
    for (d in datos) {
        val antes = suelto
        when {
            d.valor.length > 18 -> { antes?.let { filas += listOf(it) }; filas += listOf(d); suelto = null }
            antes == null -> suelto = d
            else -> { filas += listOf(antes, d); suelto = null }
        }
    }
    suelto?.let { filas += listOf(it) }
    return filas
}

@Composable
fun TarjetaRevisando() {
    Row(
        Modifier.fillMaxWidth().clip(formaEnGrupo(0, 1)).background(colorTarjeta()).padding(18.dp),
        horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        CircularProgressIndicator(Modifier.size(36.dp))
        Column(Modifier.weight(1f)) {
            Text("Revisando…", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("La escucho completa. Solo hace falta una vez.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun TarjetaAviso(titulo: String, texto: String) {
    Column(Modifier.fillMaxWidth().clip(formaEnGrupo(0, 1)).background(colorTarjeta()).padding(18.dp)) {
        Text(titulo, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(texto, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun CuerpoRevision(calidad: CalidadMedida, v: Veredicto, medidas: List<List<DatoDeCancion>>, duracionMs: Long, onComo: () -> Unit) {
    val c = MaterialTheme.colorScheme
    var vista by remember { mutableIntStateOf(0) }
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(
            Modifier.fillMaxWidth().clip(formaEnGrupo(0, 2)).background(colorTarjeta()).clickable(onClickLabel = "Ver cómo la revisé", onClick = onComo).padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically
        ) {
            MarcaDeAnimo(v.animo, 48.dp, FormaGalleta7)
            Column(Modifier.weight(1f)) {
                Text(v.titulo, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(v.texto, style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
            }
            Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(22.dp), tint = c.onSurfaceVariant)
        }
        Column(Modifier.fillMaxWidth().clip(formaEnGrupo(1, 2)).background(colorTarjeta()).padding(18.dp)) {
            if (vista == 0) GraficaPorTono(calidad, v.animo == Animo.AVISO) else GraficaPorMomento(calidad, duracionMs)
            Spacer(Modifier.height(16.dp))
            GrupoConectado(listOf("Por tono", "Por momento"), vista, { vista = it }, fondoSinElegir = colorSobreTarjeta())
        }
    }
    TituloDeGrupo("Medidas")
    FilasDeDatos(medidas)
}

@Composable
private fun GraficaPorTono(calidad: CalidadMedida, duda: Boolean) {
    val c = MaterialTheme.colorScheme
    val barras = remember(calidad) { barrasDeTonos(calidad) }
    val corte = calidad.corteHz
    val texto = if (corte != null) "Se corta en ${textoKhzCorto(corte)}" else "Llega a ${textoKhzCorto(calidad.llegaHz)}"
    // Un corte normal (arriba, o de un formato con pérdida) no va en ámbar
    val colorCorte = if (duda && corte != null) textoDeDuda() else c.primary
    Text(texto, Modifier.fillMaxWidth(), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = colorCorte, textAlign = TextAlign.End)
    Spacer(Modifier.height(8.dp))
    val gris = c.onSurfaceVariant.copy(alpha = 0.35f)
    val barra = c.primary
    Canvas(Modifier.fillMaxWidth().height(124.dp).semantics { contentDescription = "Volumen de cada tono, del más grave al más agudo. $texto" }) {
        val paso = size.width / barras.size
        val ancho = paso * 0.62f
        barras.forEachIndexed { i, alto ->
            val x = i * paso + (paso - ancho) / 2
            val y = (size.height * alto).coerceAtLeast(ancho)
            drawRoundRect(if (alto == 0f) gris else barra, Offset(x, size.height - y), Size(ancho, y), CornerRadius(ancho / 2))
        }
        if (corte != null) {
            val x = size.width * lugarDeTono(calidad, corte)
            drawLine(
                colorCorte, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx(), StrokeCap.Round, PathEffect.dashPathEffect(floatArrayOf(1f, 6.dp.toPx()))
            )
        }
    }
    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { listOf("Graves", "Voces", "Agudos", "Brillo").forEach { Etiqueta(it) } }
}

@Composable
private fun Etiqueta(texto: String) = Text(texto, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun GraficaPorMomento(calidad: CalidadMedida, duracionMs: Long) {
    val c = MaterialTheme.colorScheme
    val fondo = colorTarjeta()
    val capas = remember(calidad) { capasDeMomentos(calidad) }
    // Opacos: las capas se dibujan una sobre otra
    val colores = listOf(c.primary, c.primary.copy(alpha = 0.6f).compositeOver(fondo), c.primary.copy(alpha = 0.28f).compositeOver(fondo))
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        listOf("Graves", "Voces", "Agudos").forEachIndexed { i, t ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.size(10.dp).background(colores[i], CircleShape))
                Text(t, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    Canvas(Modifier.fillMaxWidth().height(124.dp).clip(formaEnGrupo(0, 1, esquina(12), esquina(12))).semantics { contentDescription = "Graves, voces y agudos a lo largo de la canción" }) {
        if (capas.size < 2) return@Canvas
        // De la más alta a la más baja, cada una tapa a la anterior
        for (capa in 2 downTo 0) {
            val alturas = capas.map { size.height * (1 - it.take(capa + 1).sum()) }
            val paso = size.width / (alturas.size - 1)
            val ola = Path().apply {
                moveTo(0f, size.height)
                lineTo(0f, alturas[0])
                for (i in 1 until alturas.size) {
                    val medio = (i - 0.5f) * paso
                    cubicTo(medio, alturas[i - 1], medio, alturas[i], i * paso, alturas[i])
                }
                lineTo(size.width, size.height)
                close()
            }
            drawPath(ola, colores[capa])
        }
    }
    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { Etiqueta("0:00"); if (duracionMs > 0) Etiqueta(textoDuracion(duracionMs)) }
}

@Composable
fun CuerpoComoLaRevise(v: Veredicto, puntos: List<PuntoRevisado>, duracionMs: Long?, onCompartir: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Column(Modifier.padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 8.dp, end = 8.dp, bottom = 16.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Cómo la revisé", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(
                    duracionMs?.let { "Escuché los ${textoDuracion(it)} completos." } ?: "Escuché el archivo completo.",
                    style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant
                )
            }
            Spacer(Modifier.width(16.dp))
            MarcaDeAnimo(v.animo, 58.dp, FormaGalleta7)
        }
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            puntos.forEachIndexed { i, p ->
                Row(
                    Modifier.fillMaxWidth().clip(formaEnGrupo(i, puntos.size)).background(colorTarjeta()).padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    MarcaDeAnimo(p.animo, 28.dp, CircleShape)
                    Column(Modifier.weight(1f)) {
                        Text(p.titulo, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(p.texto, style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
                        Spacer(Modifier.height(8.dp))
                        Row {
                            Text(p.dato, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            Text(p.valor, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
        NotaDeCalidad(aclaracionDeRevision(v))
        Spacer(Modifier.height(16.dp))
        FilledTonalButton(onCompartir, Modifier.fillMaxWidth().height(52.dp), contentPadding = PaddingValues(horizontal = 12.dp)) {
            Icon(painterResource(R.drawable.ic_share), null, Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Text("Compartir el reporte", fontWeight = FontWeight.Bold)
        }
    }
}
