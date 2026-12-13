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
import com.project.nepantla.sonda.Sesion
import com.project.nepantla.sonda.informe.InformeJson
import com.project.nepantla.sonda.informe.MixPortClave
import com.project.nepantla.sonda.informe.Resumen
import com.project.nepantla.sonda.pruebas.ApiPrueba
import com.project.nepantla.sonda.pruebas.EstadoEss
import com.project.nepantla.sonda.pruebas.Observacion
import com.project.nepantla.sonda.pruebas.Observador

/** Resumen legible de un escenario. */
@Composable
fun TarjetaEscenario(e: Escenario) {
    val r = e.resumen
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val titulo = buildString {
                // En una observación la etiqueta ya dice «Observación: <app>»
                append(if (e.observacion != null) "${e.id}. ${e.config.etiqueta}" else "${e.id}. ${e.config.tipo.nombre}")
                if (e.observacion == null && e.config.etiqueta.isNotEmpty()) append(" · ${e.config.etiqueta}")
                if (e.config.codec.isNotEmpty()) append(" · ${e.config.codec}")
            }
            Text(titulo, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                "${e.dispositivo.optString("tipoNombre")} «${e.dispositivo.optString("nombre")}» · ${if (e.observacion != null) "observación" else e.config.modo.nombre} · " +
                    "nivel ${e.nivel.numero} (${e.nivel.nombre}${if (e.nivelForzado) ", forzado" else ""}) · ${e.duracionMs / 1000} s" + if (!e.completo) " · cancelado" else "",
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                "Android: salida ${e.android.opt("tasaSalida")} Hz, ${e.android.opt("framesPorBuffer")} frames · " +
                    "baja latencia ${siNo(e.android.optBoolean("bajaLatencia"))} · pro audio ${siNo(e.android.optBoolean("proAudio"))}",
                style = MaterialTheme.typography.bodySmall,
            )
            e.observacion?.let { o ->
                TarjetaObservacionCuerpo(o)
                return@Column
            }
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
            if (r.essPorRuta.isNotEmpty()) {
                Text(
                    "ESS con el stream abierto — Bypass en Off: " +
                        r.essPorRuta.entries.joinToString(" · ") { (ruta, c) -> "$ruta ${c.activo}/${c.pruebas}" } +
                        "\nEs9018 State = Hifi: " +
                        r.essPorRuta.entries.joinToString(" · ") { (ruta, c) -> "$ruta ${c.estadoHifi}/${c.pruebas}" },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            e.essReposo?.let { ess ->
                Text(
                    "ESS en reposo: Bypass ${ess.controles[EstadoEss.BYPASS] ?: "?"} · " +
                        listOf("Es9018 State", "HiFi Function", "RX HPH Mode", "LGE ESS DIGITAL FILTER SETTING")
                            .joinToString(" · ") { "$it ${ess.controles[it] ?: "?"}" },
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            e.propiedades["persist.vendor.audio.ess.mode"]?.let { modo ->
                Text(
                    "Propiedades del DAC: hifi.enabled ${e.propiedades["persist.vendor.audio.hifi.enabled"] ?: "?"} · ess.mode $modo · " +
                        "digitalFilter ${e.propiedades["persist.vendor.audio.ess.digitalFilter"] ?: "?"}",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            r.porVeredicto.forEach { (veredicto, filas) -> Grupo(Resumen.titulo(veredicto), filas) }
            SeccionMixPorts(InformeJson.mixPortsClave(e, Sesion.politica, Sesion.capturas))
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
            "${f.pedido}\n   → ${f.ruta}" + when (f.essActivo) {
                true -> " · ESS activo, Bypass Off, State ${f.essEstado} (${f.rutaEss})"
                false -> " · Bypass On, State ${f.essEstado} (${f.rutaEss})"
                null -> ""
            },
            style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
        )
    }
    if (filas.size > MAX_FILAS) {
        TextButton(onClick = { todas = !todas }) { Text(if (todas) "Ver menos" else "Ver las ${filas.size}") }
    }
}

/** dop, hifi_playback y direct_pcm: declaración, flags y qué pruebas llegaron. */
@Composable
private fun SeccionMixPorts(lista: List<MixPortClave>) {
    Text("mixPorts clave", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 10.dp))
    lista.forEach { m ->
        Text(m.nombre, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        m.definiciones.forEach { d ->
            Text(
                "${d.archivo.substringAfterLast('/')} · módulo ${d.modulo} · flags: " +
                    (if (d.flags.isEmpty()) "ninguna" else d.flags.joinToString("|") { it.removePrefix("AUDIO_OUTPUT_FLAG_") }),
                style = MaterialTheme.typography.bodySmall,
            )
            d.perfiles.forEach { p ->
                Text(
                    "   " + (if (p.dinamico) "perfil dinámico" else
                        "${p.formato?.removePrefix("AUDIO_FORMAT_")}: ${p.tasas.joinToString(",") { (it / 100 / 10.0).toString().removeSuffix(".0") }} kHz"),
                    style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
                )
            }
        }
        m.flagsCargadas?.let { f ->
            Text("Android lo cargó con: " + (if (f.isEmpty()) "ninguna flag" else f.joinToString("|") { it.removePrefix("AUDIO_OUTPUT_FLAG_") }),
                style = MaterialTheme.typography.bodySmall)
        }
        if (m.llego) {
            Text(
                "Llegaron ${m.pruebas.size}: " + ApiPrueba.entries.joinToString { api -> "${api.nombre} ${m.pruebas.count { it.combinacion.api == api }}" },
                style = MaterialTheme.typography.bodySmall,
            )
            m.pruebas.take(MAX_FILAS).forEach {
                Text("   ${it.combinacion.etiqueta} → ${it.hilo?.tasa} Hz", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            }
            if (m.pruebas.size > MAX_FILAS) Text("   … y ${m.pruebas.size - MAX_FILAS} más", style = MaterialTheme.typography.bodySmall)
        } else {
            Text(m.nota, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** Resumen de «Observar otra app». */
@Composable
private fun TarjetaObservacionCuerpo(o: Observacion) {
    Text(
        "${o.app.nombre} (${o.app.paquete}, uid ${o.app.uid}) · ${o.muestras.size} de ${o.muestrasEsperadas} capturas " +
            "en ${o.duracionMs / 1000} s, ${o.conTrackActivo} con un track activo de la app" +
            if (o.incompletas.isNotEmpty()) " · incompletas (pasaron de ${Observador.TOPE_CAPTURA_MS / 1000} s): segundos ${o.incompletas.joinToString()}" else "",
        style = MaterialTheme.typography.bodyMedium,
    )
    if (o.conTrackActivo == 0) {
        Text(
            "No se vio ningún track activo de la app. ¿Estaba sonando? (Algunas apps reproducen desde otro proceso o paquete.)",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
        )
    }
    if (o.rutas.isNotEmpty()) {
        Text("Ruta (muestras)", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 6.dp))
        o.rutas.entries.sortedByDescending { it.value }.forEach { (ruta, n) ->
            Text("$ruta · $n", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
        }
        Text("Lo que pidió la app (muestras)", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 6.dp))
        o.pedidos.entries.sortedByDescending { it.value }.forEach { (pedido, n) ->
            Text("$pedido · $n", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
        }
        if (o.pedidosPolitica.isNotEmpty()) {
            Text("Flags y atributos pedidos a audio_policy (muestras)", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 6.dp))
            o.pedidosPolitica.entries.sortedByDescending { it.value }.forEach { (pedido, n) ->
                Text("$pedido · $n", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            }
        }
    }
    if (o.estadosEss.isNotEmpty()) {
        Text(
            "Es9018 State: " + o.estadosEss.entries.joinToString(" · ") { (e, n) -> "$e $n" } +
                " · Bypass: " + o.muestras.mapNotNull { it.ess?.controles?.get(EstadoEss.BYPASS) }.groupingBy { it }.eachCount()
                .entries.joinToString(" · ") { (e, n) -> "$e $n" },
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

private fun siNo(b: Boolean) = if (b) "sí" else "no"
private const val MAX_FILAS = 8
