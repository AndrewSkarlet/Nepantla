package com.project.nepantla.sonda.ui

import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.project.nepantla.sonda.ConfigEscenario
import com.project.nepantla.sonda.TipoEscenario
import com.project.nepantla.sonda.informe.Nombres
import com.project.nepantla.sonda.pruebas.Combinaciones
import com.project.nepantla.sonda.pruebas.Modo

/** Elegir o escribir el escenario, el dispositivo y el modo. */
@Composable
fun PantallaEscenario(alCorrer: (ConfigEscenario) -> Unit, alVolver: () -> Unit) {
    val contexto = LocalContext.current
    val am = remember { contexto.getSystemService(AudioManager::class.java) }
    var salidas by remember { mutableStateOf(am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()) }
    // La lista se actualiza sola al conectar o desconectar audífonos, Bluetooth o USB
    DisposableEffect(am) {
        val callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(agregados: Array<out AudioDeviceInfo>?) {
                salidas = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
            }
            override fun onAudioDevicesRemoved(quitados: Array<out AudioDeviceInfo>?) {
                salidas = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
            }
        }
        am.registerAudioDeviceCallback(callback, null)
        onDispose { am.unregisterAudioDeviceCallback(callback) }
    }

    var tipo by rememberSaveable { mutableStateOf(TipoEscenario.ALTAVOZ) }
    var etiqueta by rememberSaveable { mutableStateOf("") }
    var codec by rememberSaveable { mutableStateOf("") }
    var modo by rememberSaveable { mutableStateOf(Modo.RAPIDO) }
    var elegido by rememberSaveable { mutableIntStateOf(0) }

    // Sugerencia: el primer dispositivo que corresponde al tipo de escenario
    val sugerido = salidas.firstOrNull { it.type in tipo.tiposSugeridos }
    val ordenadas = salidas.sortedBy { if (it.type in tipo.tiposSugeridos) 0 else 1 }
    val dispositivoId = salidas.firstOrNull { it.id == elegido }?.id ?: sugerido?.id ?: salidas.firstOrNull()?.id

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Nuevo escenario", style = MaterialTheme.typography.headlineSmall)

        Text("Escenario", style = MaterialTheme.typography.titleSmall)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TipoEscenario.entries.filter { it != TipoEscenario.OBSERVACION }.forEach { t ->
                FilterChip(selected = tipo == t, onClick = { tipo = t; elegido = 0 }, label = { Text(t.nombre) })
            }
        }
        OutlinedTextField(
            value = etiqueta, onValueChange = { etiqueta = it },
            label = { Text("Descripción (opcional), p. ej. «Sennheiser HD 600»") },
            singleLine = true, modifier = Modifier.fillMaxWidth(),
        )
        if (tipo == TipoEscenario.BLUETOOTH) {
            OutlinedTextField(
                value = codec, onValueChange = { codec = it },
                label = { Text("Códec Bluetooth (LDAC, aptX HD, AAC, SBC…)") },
                singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
        }

        Text("Dispositivo de salida", style = MaterialTheme.typography.titleSmall)
        if (sugerido == null && tipo != TipoEscenario.OTRO) {
            Text(
                "No hay un dispositivo de tipo «${tipo.nombre}» conectado. Conéctalo o elige otro de la lista.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
            )
        }
        ordenadas.forEach { d ->
            Row(
                Modifier.fillMaxWidth().selectable(selected = d.id == dispositivoId, onClick = { elegido = d.id }).padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = d.id == dispositivoId, onClick = { elegido = d.id })
                Column {
                    Text(Nombres.tipoDispositivo(d.type), style = MaterialTheme.typography.bodyMedium)
                    Text("${d.productName} · id ${d.id}", style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        Text("Modo", style = MaterialTheme.typography.titleSmall)
        Modo.entries.forEach { m ->
            val n = Combinaciones.de(m).size
            Row(
                Modifier.fillMaxWidth().selectable(selected = modo == m, onClick = { modo = m }),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = modo == m, onClick = { modo = m })
                Column {
                    Text("${m.nombre} · $n pruebas", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        when (m) {
                            Modo.RAPIDO -> "A, B, C y las combinaciones más comunes de D (hasta 384 kHz)"
                            Modo.COMPLETO -> "A, B, C y todas las combinaciones de D (tarda unos minutos)"
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = alVolver) { Text("Volver") }
            Button(
                enabled = dispositivoId != null,
                onClick = {
                    alCorrer(ConfigEscenario(tipo, etiqueta.trim(), codec.trim(), dispositivoId!!, modo))
                },
            ) { Text("Correr sonda") }
        }
    }
}
