package com.project.nepantla.sonda.ui

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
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
import com.project.nepantla.sonda.directo.ClienteDirecto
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
                }) { Text(if (trabajando) "Revisando…" else "Revisar símbolos") }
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
