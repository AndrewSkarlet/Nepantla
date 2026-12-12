package com.project.nepantla.sonda.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.project.nepantla.sonda.Escenario
import com.project.nepantla.sonda.informe.Resumen

/** Resumen legible de un escenario. */
@Composable
fun TarjetaEscenario(e: Escenario) {
    val r = e.resumen
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val titulo = buildString {
                append("${e.id}. ${e.config.tipo.nombre}")
                if (e.config.etiqueta.isNotEmpty()) append(" · ${e.config.etiqueta}")
                if (e.config.codec.isNotEmpty()) append(" · ${e.config.codec}")
            }
            Text(titulo, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                "${e.dispositivo.optString("tipoNombre")} «${e.dispositivo.optString("nombre")}» · ${e.config.modo.nombre} · " +
                    "nivel ${e.nivel.numero} (${e.nivel.nombre}) · ${e.duracionMs / 1000} s" + if (!e.completo) " · cancelado" else "",
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                "Android: salida ${e.android.opt("tasaSalida")} Hz, ${e.android.opt("framesPorBuffer")} frames · " +
                    "baja latencia ${siNo(e.android.optBoolean("bajaLatencia"))} · pro audio ${siNo(e.android.optBoolean("proAudio"))}",
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                "${r.total} pruebas: ${r.abrieron} abrieron, ${r.fallaron} fallaron" +
                    if (r.noDisponibles > 0) ", ${r.noDisponibles} no disponibles en este Android" else "",
                style = MaterialTheme.typography.bodyMedium,
            )
            if (r.tasasHal.isNotEmpty()) {
                Text(
                    "Tasa del HAL: " + r.tasasHal.toSortedMap().entries.joinToString { (t, n) -> "$t Hz ($n)" },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            r.porVeredicto.forEach { (veredicto, filas) -> Grupo(Resumen.titulo(veredicto), filas) }
        }
    }
}

@Composable
private fun Grupo(titulo: String, filas: List<Resumen.Fila>) {
    var todas by rememberSaveable(titulo) { mutableStateOf(false) }
    Text("$titulo · ${filas.size}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 6.dp))
    val visibles = if (todas) filas else filas.take(MAX_FILAS)
    visibles.forEach { f ->
        Text(
            "${f.pedido}\n   → ${f.ruta}",
            style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
        )
    }
    if (filas.size > MAX_FILAS) {
        TextButton(onClick = { todas = !todas }) { Text(if (todas) "Ver menos" else "Ver las ${filas.size}") }
    }
}

private fun siNo(b: Boolean) = if (b) "sí" else "no"
private const val MAX_FILAS = 8
