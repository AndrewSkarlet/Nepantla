package com.project.nepantla

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// ---------- TEMPORAL (0.28.0): filas para probar el análisis, en Ajustes › Biblioteca ----------
//
// Sin diseño: la interfaz definitiva va aparte. Todo lo que hacen se puede llamar desde otro lado.
@Composable
fun AnalisisTemporal() {
    val context = LocalContext.current
    val avance = AnalizadorBiblioteca.avance
    // También se pausa desde la notificación: se vuelve a mirar cuando para
    var pedido by remember(avance?.corriendo) { mutableStateOf(AnalizadorBiblioteca.activo(context)) }
    val activo = pedido && avance?.faltan != 0
    var solo by remember { mutableStateOf(AnalizadorBiblioteca.soloCargando(context)) }
    var verDanadas by remember { mutableStateOf(false) }
    // La notificación es solo para ver el avance: con permiso o sin él, se empieza
    val permiso = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { AnalizadorBiblioteca.iniciar(context) }

    SeccionDeFilas("Análisis de la música (temporal)") {
        fila("analizar") {
            FilaAjuste(
                if (activo) "Pausar el análisis" else "Analizar la biblioteca",
                when {
                    avance == null -> "Archivos dañados, sonoridad, huella, BPM y tonalidad"
                    avance.corriendo -> "Analizando: ${textoAvance(avance)}"
                    activo && avance.faltan > 0 && solo -> "${textoAvance(avance)}. Sigue al cargar (puede tardar unos minutos en empezar)"
                    else -> textoAvance(avance)
                },
                icono = if (activo) R.drawable.ic_pause else R.drawable.ic_waveform,
                onClick = {
                    pedido = !activo
                    when {
                        activo -> AnalizadorBiblioteca.pausar(context)
                        Build.VERSION.SDK_INT >= 33 &&
                            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED ->
                            permiso.launch(Manifest.permission.POST_NOTIFICATIONS)
                        else -> AnalizadorBiblioteca.iniciar(context)
                    }
                }
            )
        }
        fila("solo_cargando") {
            FilaInterruptor(
                "Analizar solo mientras carga",
                if (solo) "Empieza y se detiene con el cargador, también con la app cerrada" else "También con batería, con una notificación",
                solo, icono = R.drawable.ic_timer
            ) { solo = it; AnalizadorBiblioteca.fijarSoloCargando(context, it) }
        }
        if ((avance?.danadas ?: 0) > 0) fila("danadas") {
            FilaAjuste("Archivos dañados: ${avance?.danadas}", "Toca para ver cuáles y por qué", icono = R.drawable.ic_info, onClick = { verDanadas = true })
        }
    }
    if (verDanadas) DialogoDanadas { verDanadas = false }
}

@Composable
private fun DialogoDanadas(cerrar: () -> Unit) {
    val context = LocalContext.current
    val lista by produceState(emptyList<Pair<FilaArchivo, RevisionArchivo>>()) {
        value = withContext(Dispatchers.IO) { BibliotecaCompartida.fuente(context).tablas.danados() }
    }
    AlertDialog(
        onDismissRequest = cerrar,
        title = { BarrasDeHoja(ajustarBordes = false); Text("Archivos dañados") },
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(lista, key = { it.first.id }) { (f, r) ->
                    Column {
                        Text(f.nombre, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            listOfNotNull(r.motivo?.texto, r.detalles.firstOrNull()).joinToString(". "),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = cerrar) { Text("Cerrar") } }
    )
}
