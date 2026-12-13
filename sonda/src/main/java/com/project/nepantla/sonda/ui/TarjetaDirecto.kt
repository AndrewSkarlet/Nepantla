package com.project.nepantla.sonda.ui

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import android.os.Handler
import android.os.Looper
import com.project.nepantla.sonda.Sesion
import com.project.nepantla.sonda.acceso.Acceso
import com.project.nepantla.sonda.directo.ClienteDirecto
import com.project.nepantla.sonda.directo.ExperimentoDirecto
import com.project.nepantla.sonda.mapeo.DispositivosSalida
import kotlin.concurrent.thread
import com.project.nepantla.sonda.directo.ServicioDirecto
import com.project.nepantla.sonda.directo.SimbolosDirecto
import org.json.JSONObject

/** Experimento con android::AudioTrack nativo (vía privada). Apagado por defecto. */
@Composable
fun TarjetaDirecto() {
    val contexto = LocalContext.current
    var activo by rememberSaveable { mutableStateOf(false) }
    var trabajando by remember { mutableStateOf(false) }
    var resultado by remember { mutableStateOf<JSONObject?>(null) }
    var corrida by remember { mutableStateOf<JSONObject?>(null) }
    var progreso by remember { mutableStateOf("") }
    var confirmar by remember { mutableStateOf<ExperimentoDirecto.Prueba?>(null) }

    fun correr(pruebas: List<ExperimentoDirecto.Prueba>) {
        trabajando = true
        corrida = null
        val principal = Handler(Looper.getMainLooper())
        thread(name = "sonda-directo-corrida") {
            val r = runCatching {
                val c = ExperimentoDirecto.correr(
                    contexto, pruebas, Acceso.ejecutor, DispositivosSalida.salidaMedia(contexto), Sesion.directo.size + 1,
                ) { i, n, p -> principal.post { progreso = "Prueba $i de $n: ${p.etiqueta}" } }
                principal.post { Sesion.directo.add(c) }
                c.json
            }.getOrElse { JSONObject().put("error", it.toString()) }
            principal.post { corrida = r; trabajando = false; progreso = "" }
        }
    }
    val soportado = Build.VERSION.SDK_INT == SimbolosDirecto.API_SOPORTADA
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Experimento: AudioTrack nativo con DIRECT", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                Switch(checked = activo, onCheckedChange = { activo = it })
            }
            Text(
                "Usa una API privada de Android (libaudioclient) en un proceso aparte. Puede dejar de funcionar " +
                    "en otra versión o cerrar ese proceso; la Sonda sigue y lo anota." +
                    if (!soportado) " Solo implementado para API ${SimbolosDirecto.API_SOPORTADA} (este es API ${Build.VERSION.SDK_INT})." else "",
                style = MaterialTheme.typography.bodySmall,
            )
            if (activo) {
                OutlinedButton(enabled = !trabajando, onClick = {
                    trabajando = true
                    ClienteDirecto.pedirEnSegundoPlano(contexto, ServicioDirecto.MSG_SIMBOLOS, 10_000) {
                        resultado = it
                        trabajando = false
                    }
                }) { Text(if (trabajando) "Trabajando…" else "Revisar símbolos") }
                if (soportado) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(enabled = !trabajando, onClick = { correr(listOf(ExperimentoDirecto.PRIMERA)) }) {
                            Text("Probar 44,1 kHz PCM_32")
                        }
                        OutlinedButton(enabled = !trabajando, onClick = { correr(ExperimentoDirecto.TODAS) }) {
                            Text("Probar todas (${ExperimentoDirecto.TODAS.size})")
                        }
                    }
                    Text(
                        "Solo ceros, salvo la prueba con señal (con aviso antes de sonar). Cada stream vive 3 s como máximo " +
                            "(4 s la prueba con señal), en un proceso aparte. Las corridas entran en el informe al guardar.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedButton(enabled = !trabajando, onClick = { correr(ExperimentoDirecto.CORTA) }) {
                        Text("Lista corta (${ExperimentoDirecto.CORTA.size}): 44,1/96/192/384 kHz PCM_32 + AAudio 96 kHz I32 + mezclador")
                    }
                    val tono = ExperimentoDirecto.TONO
                    OutlinedButton(enabled = !trabajando, onClick = { confirmar = tono }) {
                        Text("Prueba con señal: tono 1 kHz −40 dBFS, fundido ${tono.fundidoMs} ms (44,1 kHz PCM_32)")
                    }
                    OutlinedButton(enabled = !trabajando, onClick = { confirmar = ExperimentoDirecto.ESCUCHAR_CEROS }) {
                        Text("Escuchar solo ceros (44,1 kHz PCM_32)")
                    }
                    Text(
                        "Experimento DoP64 (176,4 kHz): necesita el bind de mixer_paths de experimento-dop-g8.md, el Quad DAC " +
                            "en modo Aux con cable a un equipo de línea y el volumen de medios al máximo. Nunca con audífonos.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedButton(enabled = !trabajando, onClick = { confirmar = ExperimentoDirecto.DOP_ETAPA_1 }) {
                        Text("DoP etapa 1: solo silencio DSD")
                    }
                    OutlinedButton(enabled = !trabajando, onClick = { confirmar = ExperimentoDirecto.DOP_ETAPA_2 }) {
                        Text("DoP etapa 2: tono DSD 1 kHz −40 dB")
                    }
                    confirmar?.let { p ->
                        AlertDialog(
                            onDismissRequest = { confirmar = null },
                            title = {
                                Text(
                                    when {
                                        p.dop == 1 -> "DoP etapa 1"
                                        p.dop == 2 -> "DoP etapa 2"
                                        p.tono -> "Prueba con señal"
                                        else -> "Escuchar solo ceros"
                                    }
                                )
                            },
                            text = {
                                Text(
                                    if (p.dop == 1) {
                                        "Nunca con audífonos. El Quad DAC en modo Aux, con cable a un equipo de línea con su volumen en CERO, " +
                                            "y el volumen de medios del teléfono al máximo.\n\n" +
                                            "Se escriben 3 s de silencio DSD en DoP64 a 176,4 kHz. Si el chip no reconoce DoP, sale como " +
                                            "una onda de 88,2 kHz a unos −27 dBFS. En esta etapa solo se leen el kernel, los registros y los errores."
                                    } else if (p.dop == 2) {
                                        "Nunca con audífonos. Solo por el equipo de línea, con su volumen BAJO; el volumen de medios del " +
                                            "teléfono al máximo.\n\n" +
                                            "500 ms de silencio DSD, un tono DSD de 1 kHz a −40 dB (respecto al 0 dB DSD) durante 2 s con " +
                                            "fundidos de 500 ms, y 500 ms de silencio, en DoP64 a 176,4 kHz. Si el chip decodifica DoP, se oye " +
                                            "un tono limpio; si no, silencio o siseo y una onda de 88,2 kHz a unos −27 dBFS."
                                    } else "Baja el volumen y quítate los audífonos de los oídos.\n\n" +
                                        (if (p.tono) {
                                            "Van a sonar ${p.cerosAntesMs} ms de silencio, un tono de 1 kHz a −40 dBFS durante 2 s " +
                                                "con fundido de ${p.fundidoMs} ms a la entrada y a la salida, y ${p.cerosDespuesMs} ms de silencio, " +
                                                "por la vía directa a 44,1 kHz PCM_32."
                                        } else {
                                            "Se abre la vía directa a 44,1 kHz PCM_32 escribiendo solo ceros (sin señal). " +
                                                "Si se oye un clic, viene del DAC o del amplificador al abrir o cerrar la salida."
                                        }) + " La Sonda no cambia el volumen."
                                )
                            },
                            confirmButton = {
                                TextButton(onClick = { confirmar = null; correr(listOf(p)) }) { Text("Listo, reproducir") }
                            },
                            dismissButton = { TextButton(onClick = { confirmar = null }) { Text("Cancelar") } },
                        )
                    }
                }
                if (progreso.isNotEmpty()) Text(progreso, style = MaterialTheme.typography.bodySmall)
                corrida?.let { c ->
                    c.optString("error").takeIf { it.isNotEmpty() }?.let { Text("Error: $it", style = MaterialTheme.typography.bodySmall) }
                    c.optString("detenido").takeIf { it.isNotEmpty() && it != "null" }?.let {
                        Text("Corrida detenida: $it", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                    }
                    c.optJSONArray("pruebas")?.let { arr ->
                        for (i in 0 until arr.length()) {
                            val p = arr.getJSONObject(i)
                            val ped = p.getJSONObject("pedido")
                            val h = p.optJSONObject("hilo")
                            val cl = p.optJSONObject("clientePolitica")
                            val ab = p.optJSONObject("apertura")
                            val ci = p.optJSONObject("cierre")
                            val as_ = p.optJSONObject("audioserver")
                            Text(
                                (if (ped.optString("api") == "AAudio") "AAudio " else "") + (if (ped.optBoolean("altavoz")) "altavoz " else "") +
                                "${ped.optInt("tasa")} Hz ${ped.optString("formato")}${if (ped.optBoolean("atributos")) " +atrib." else ""}: " +
                                    "${p.optString("resultado")} · " +
                                    (h?.let {
                                        "${it.optString("tipo")} ${it.optString("mixPort")} @${it.opt("tasaHal")} ${it.optString("formatoHal").removePrefix("AUDIO_FORMAT_")}" +
                                            " · standby ${it.opt("standby")} · frames ${it.opt("framesEscritos")}"
                                    } ?: "sin hilo") +
                                    " · flags pedidas ${cl?.optJSONArray("flagsPedidasCrudas") ?: cl?.optString("flagsPedidasCrudas") ?: "?"}" +
                                    " · strong ${ab?.opt("strongCountTrasInc") ?: "?"}→${ci?.opt("strongCountAntesDecStrong") ?: "?"} · cierre ${ci?.optString("cierre") ?: ab?.optString("error") ?: "?"}" +
                                    " · audioserver ${as_?.opt("pidAntes")}→${as_?.opt("pidDespues")}" +
                                    (p.optJSONObject("hal")?.let { hal ->
                                        "\nHAL: ${hal.optString("usecase", "?")}" +
                                            (hal.optJSONObject("dac")?.let { d -> " · DAC ${d.opt("bits")} bits ${d.opt("tasa")} Hz" } ?: "") +
                                            (hal.optString("errorHal").takeIf { it.isNotEmpty() && it != "null" }?.let { " · error: $it" } ?: "") +
                                            (hal.optJSONObject("tiemposMs")?.let { t -> " · ESS en Hifi +${t.opt("essHifi")} ms, sin mute +${t.opt("essSinMute")} ms" } ?: "")
                                    } ?: "") +
                                    (p.optJSONObject("es9218")?.takeIf { it.optBoolean("valida") }?.let { e ->
                                        "\nES9218: ${e.opt("tasaMedidaHz")} Hz (÷${e.opt("divisorReloj")}) · ${e.opt("palabraSerie")} · DoP ${e.opt("dop")} · mute ${e.opt("mute")} · DoP válido ${e.opt("dopValido")}"
                                    } ?: "") +
                                    (p.optJSONObject("tono")?.let { "\nTono: ${it.opt("framesEscritos")}/${it.opt("framesEsperados")} frames, pico ${it.opt("picoEscrito")} (esperado ${it.opt("picoEsperado")}), HAL: ${it.opt("comparacionHal")}" } ?: ""),
                                style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
                            )
                        }
                    }
                }
                resultado?.let { r ->
                    Text(
                        "Resultado: ${r.optString("resultado")}" + (r.optString("error").takeIf { it.isNotEmpty() }?.let { " · $it" } ?: "") +
                            (if (r.has("faltan")) " · faltan ${r.optInt("faltan")}" else ""),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    r.optJSONArray("simbolos")?.let { arr ->
                        for (i in 0 until arr.length()) {
                            val s = arr.getJSONObject(i)
                            Text(
                                (if (s.optBoolean("encontrado") && s.optBoolean("bytesCoinciden")) "✓ " else "✗ ") + s.optString("uso") +
                                    (s.optString("motivo").takeIf { it.isNotEmpty() }?.let { " ($it)" } ?: ""),
                                style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
                            )
                        }
                    }
                }
            }
        }
    }
}
