package com.project.nepantla

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// ---------- Revisión de calidad: la hoja que abre la insignia (Andrew, 28 dic 2026) ----------
//
// Lo que se dice está en RevisionCalidad.kt, y cómo se dibuja, en DibujoCalidad.kt. Aquí, de dónde sale.

private class Revisada(
    val calidad: CalidadMedida?, val revision: RevisionArchivo?, val sonoridad: SonoridadMedida?, val rangoDb: Double?, val recortadas: Long?,
    // Falta medir su calidad: se analizó antes de que existiera, o todavía no le toca
    val falta: Boolean
)

private suspend fun leerRevisada(c: Context, id: Long): Revisada = withContext(Dispatchers.IO) {
    val a = BibliotecaCompartida.fuente(c).tablas.analisisDe(id)
    val revision = a[ClaseAnalisis.DANADO]?.let(::leerRevision)
    Revisada(
        leerCalidad(a[ClaseAnalisis.CALIDAD]), revision, a[ClaseAnalisis.SONORIDAD]?.let(::leerSonoridad), a[ClaseAnalisis.RANGO]?.toDoubleOrNull(),
        a[ClaseAnalisis.RECORTE]?.toLongOrNull(),
        // Las que cerraron la app varias veces no se intentan otra vez
        falta = ClaseAnalisis.CALIDAD !in a && revision?.estado != EstadoArchivo.SIN_ANALIZAR
    )
}

private sealed interface PasoRevision {
    data object Revisando : PasoRevision
    class Aviso(val titulo: String, val texto: String) : PasoRevision
    class Lista(val calidad: CalidadMedida, val veredicto: Veredicto, val puntos: List<PuntoRevisado>, val medidas: List<List<DatoDeCancion>>) : PasoRevision
}

private suspend fun revisar(c: Context, cancion: Cancion, formato: String?): PasoRevision {
    if (com.project.nepantla.red.esUriRemota(cancion.uri)) return PasoRevision.Aviso("Está en otro teléfono", "La calidad solo se puede revisar en el teléfono que tiene el archivo.")
    var r = leerRevisada(c, cancion.id)
    if (r.falta) {
        if (!AnalizadorBiblioteca.repetirUna(c, cancion.id)) return PasoRevision.Aviso("No la pude revisar", "No se pudo leer el archivo. Cierra y vuelve a tocar la insignia para intentarlo otra vez.")
        r = leerRevisada(c, cancion.id)
    }
    val danada = r.revision?.estado == EstadoArchivo.DANADO
    val m = r.calidad ?: return when {
        danada -> PasoRevision.Aviso("Está dañada", (r.revision?.motivo?.texto ?: "Algo del archivo no se pudo leer") + ".")
        r.revision?.estado == EstadoArchivo.NO_COMPATIBLE -> PasoRevision.Aviso("No la puedo revisar", "Nepantla Core todavía no lee este formato.")
        r.revision?.estado == EstadoArchivo.SIN_ANALIZAR -> PasoRevision.Aviso("Sin revisar", "La app se cerró varias veces al revisarla, y se dejó.")
        else -> PasoRevision.Aviso("Sin nada que revisar", "Es muy corta, o casi todo es silencio.")
    }
    return PasoRevision.Lista(m, veredicto(m, r.revision, formato), puntosRevisados(m, r.revision), medidasDeCalidad(m, r.sonoridad, r.rangoDb, r.recortadas, danada))
}

@Composable
fun HojaRevisionCalidad(cancion: Cancion?, info: InfoAudio?, duracionMs: Long, onCerrar: () -> Unit) {
    val context = LocalContext.current
    // Las de radio y las que no están en la biblioteca no traen canción: se ve lo que se sepa
    val paso by produceState<PasoRevision?>(if (cancion == null) null else PasoRevision.Revisando, cancion?.id, info?.formato) {
        value = if (cancion == null) null else PasoRevision.Revisando
        if (cancion != null) value = revisar(context, cancion, info?.formato)
    }
    val secciones by produceState(emptyList<SeccionInfo>(), cancion?.id, info) {
        value = if (cancion != null && info != null) leerInfoAudio(context, cancion, info, duracionMs) else emptyList()
    }
    var como by remember(cancion?.id) { mutableStateOf(false) }

    val tasaDeBits = secciones.firstOrNull()?.filas?.firstOrNull { it.first == "Tasa de bits" }?.second
    val sinPerdida = when (info?.categoria) { null, CategoriaCalidad.DSD -> null; CategoriaCalidad.LOSSY -> "con pérdida"; else -> "sin pérdida" }
    val titulo = info?.detalle?.takeIf { it.isNotEmpty() } ?: info?.formato ?: "Calidad del audio"
    val subtitulo = listOfNotNull(listOfNotNull(info?.formato, sinPerdida).joinToString(", ").takeIf { it.isNotEmpty() }, tasaDeBits).joinToString(" · ")

    Solapa(onCerrar, completa = true) {
        Column(Modifier.padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 8.dp, end = 8.dp, bottom = 16.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(titulo, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text(subtitulo, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                info?.categoria?.let { Spacer(Modifier.width(16.dp)); InsigniaCalidad(it) }
            }
            when (val p = paso) {
                null -> Unit
                PasoRevision.Revisando -> TarjetaRevisando()
                is PasoRevision.Aviso -> TarjetaAviso(p.titulo, p.texto)
                is PasoRevision.Lista -> CuerpoRevision(p.calidad, p.veredicto, p.medidas, duracionMs) { como = true }
            }
            if (cancion?.tramo != null) NotaDeCalidad("Es la revisión del disco entero: está en un solo archivo.")
            secciones.forEach { s ->
                TituloDeGrupo(s.titulo)
                FilasDeDatos(s.filas.map { (que, valor) -> DatoDeCancion(que, valor) }.let(::deDosEnDos))
            }
        }
    }

    val lista = paso as? PasoRevision.Lista
    if (como && lista != null && cancion != null) Solapa({ como = false }, completa = true) {
        // En un disco de un solo archivo se escuchó todo el disco, no lo que dura la canción
        CuerpoComoLaRevise(lista.veredicto, lista.puntos, duracionMs.takeIf { cancion.tramo == null && it > 0 }) {
            val calidad = listOf(titulo, subtitulo).filter { it.isNotEmpty() }.joinToString(" · ")
            compartirReporte(context, cancion, textoDelReporte(cancion.titulo, cancion.artista, calidad, lista.veredicto, lista.puntos, lista.medidas))
        }
    }
}

private fun compartirReporte(context: Context, cancion: Cancion, texto: String) {
    val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, texto).putExtra(Intent.EXTRA_SUBJECT, "Calidad de «${cancion.titulo}»")
    context.startActivity(Intent.createChooser(intent, "Compartir el reporte"))
}
