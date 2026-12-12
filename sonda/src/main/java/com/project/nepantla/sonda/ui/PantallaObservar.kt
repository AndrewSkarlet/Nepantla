package com.project.nepantla.sonda.ui

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.project.nepantla.sonda.pruebas.AppObservada
import com.project.nepantla.sonda.pruebas.Observador
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** «Observar otra app»: elegir la app; el usuario le da play a una canción y luego empieza la observación. */
@Composable
fun PantallaObservar(alObservar: (AppObservada) -> Unit, alVolver: () -> Unit) {
    val contexto = LocalContext.current
    // Apps con ícono en el lanzador (sin la Sonda). Solo nombre, paquete y uid.
    val apps by produceState<List<AppObservada>>(emptyList()) {
        value = withContext(Dispatchers.IO) {
            val pm = contexto.packageManager
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            pm.queryIntentActivities(intent, 0)
                .map { it.activityInfo.applicationInfo }
                .distinctBy { it.packageName }
                .filter { it.packageName != contexto.packageName }
                .map { AppObservada(it.packageName, pm.getApplicationLabel(it).toString(), it.uid) }
                .sortedBy { it.nombre.lowercase() }
        }
    }
    var filtro by rememberSaveable { mutableStateOf("") }
    var elegida by rememberSaveable { mutableStateOf<String?>(null) }
    val app = apps.firstOrNull { it.paquete == elegida }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Observar otra app", style = MaterialTheme.typography.headlineSmall)
        Text(
            "1. Elige la app. 2. Ábrela y dale play a una canción. 3. Vuelve aquí y toca «Observar ${Observador.MUESTRAS} s». " +
                "La Sonda toma una captura por segundo de dumpsys (y del ESS con root) y se queda con los tracks de esa app. " +
                "Solo lectura: no escribe audio, no toca el volumen y no lee nada de la app más allá de lo que muestran los dumpsys.",
            style = MaterialTheme.typography.bodySmall,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = alVolver) { Text("Volver") }
            Button(enabled = app != null, onClick = { app?.let(alObservar) }) {
                Text("Observar ${Observador.MUESTRAS} s" + (app?.let { ": ${it.nombre}" } ?: ""))
            }
        }
        OutlinedTextField(
            value = filtro, onValueChange = { filtro = it }, label = { Text("Buscar app") },
            singleLine = true, modifier = Modifier.fillMaxWidth(),
        )
        if (apps.isEmpty()) Text("Cargando apps…", style = MaterialTheme.typography.bodySmall)
        apps.filter { filtro.isBlank() || it.nombre.contains(filtro, true) || it.paquete.contains(filtro, true) }.forEach { a ->
            Row(
                Modifier.fillMaxWidth().selectable(selected = a.paquete == elegida, onClick = { elegida = a.paquete }).padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = a.paquete == elegida, onClick = { elegida = a.paquete })
                Column {
                    Text(a.nombre, style = MaterialTheme.typography.bodyMedium)
                    Text("${a.paquete} · uid ${a.uid}", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
