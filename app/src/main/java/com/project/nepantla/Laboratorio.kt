package com.project.nepantla

import android.content.ClipData
import android.widget.Toast
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---------- Laboratorio del motor (Ajustes) ----------
//
// Prueba el motor Nepantla con la canción actual: pausa ExoPlayer, decodifica con
// Symphonia y sale por AAudio. Muestra lo que detectó y el avance.
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HojaLaboratorio(acciones: AccionesReproductor?, canciones: List<Cancion>, onCerrar: () -> Unit) {
    val context = LocalContext.current
    val estado = LocalEstadoReproductor.current
    val alcance = rememberCoroutineScope()
    val cancion = remember(estado?.idActual, canciones) { canciones.firstOrNull { it.id == estado?.idActual } }
    var info by remember { mutableStateOf<MotorNepantla.InfoMotor?>(null) }
    var sonando by remember { mutableStateOf(false) }
    var pausado by remember { mutableStateOf(false) }
    var posicion by remember { mutableLongStateOf(0L) }

    LaunchedEffect(sonando) {
        while (sonando) {
            posicion = MotorNepantla.posicionMs()
            if (MotorNepantla.terminado()) sonando = false
            delay(250)
        }
    }
    DisposableEffect(Unit) { onDispose { MotorNepantla.detener() } }

    ModalBottomSheet(onDismissRequest = onCerrar) {
        BarrasDeHoja()
        Column(
            Modifier
                .padding(horizontal = 16.dp)
                .navigationBarsPadding()
                .padding(bottom = 20.dp)
        ) {
            Text("Laboratorio del motor", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 4.dp))
            Text(
                "Motor Nepantla · Symphonia + AAudio",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp, bottom = 14.dp)
            )

            val filas = buildList {
                add("Motor" to if (MotorNepantla.disponible) "Disponible" else "No disponible")
                MotorNepantla.errorCarga?.let { add("Motivo" to it) }
                add("Canción" to (cancion?.titulo ?: "Pon a sonar algo primero"))
                info?.let { i ->
                    if (i.error != null) add("Error" to i.error)
                    else {
                        add("Códec (Symphonia)" to i.codec)
                        add("Frecuencia" to textoKhz(i.frecuencia))
                        add("Profundidad" to if (i.bits > 0) "${i.bits}-bit" else "—")
                        add("Canales" to "${i.canales}")
                        add("Avance" to "${textoDuracion(posicion)} / ${textoDuracion(i.duracionMs)}")
                    }
                }
            }
            // Mantén presionado un texto para seleccionarlo; toca "Motivo" para copiarlo
            SelectionContainer {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                filas.forEachIndexed { i, (k, v) ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(formaEnGrupo(i, filas.size))
                            .background(colorTarjeta())
                            .padding(horizontal = 18.dp, vertical = 14.dp)
                    ) {
                        Text(k, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(140.dp))
                        Text(v, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    }
                }
            }
            }
            MotorNepantla.errorCarga?.let { error ->
                val portapapeles = LocalClipboard.current
                TextButton(onClick = {
                    alcance.launch { portapapeles.setClipEntry(ClipEntry(ClipData.newPlainText("Error del motor", error))) }
                    Toast.makeText(context, "Error copiado", Toast.LENGTH_SHORT).show()
                }) { Text("Copiar el motivo") }
            }

            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    enabled = MotorNepantla.disponible && cancion != null,
                    shape = CircleShape,
                    modifier = Modifier.weight(1f).height(52.dp),
                    onClick = {
                        val c = cancion ?: return@Button
                        acciones?.pausar() // Que ExoPlayer no suene encima
                        alcance.launch {
                            val r = withContext(Dispatchers.IO) { MotorNepantla.reproducir(context, c) }
                            info = r
                            sonando = r.error == null
                            pausado = false
                        }
                    }
                ) {
                    Icon(painterResource(R.drawable.ic_play), null, Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Probar con el motor")
                }
                if (sonando) {
                    FilledTonalIconButton(
                        onClick = { pausado = !pausado; MotorNepantla.pausar(pausado) },
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.size(52.dp)
                    ) {
                        Icon(painterResource(if (pausado) R.drawable.ic_play else R.drawable.ic_pause), if (pausado) "Reanudar" else "Pausa")
                    }
                    FilledTonalIconButton(
                        onClick = { MotorNepantla.detener(); sonando = false },
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.size(52.dp)
                    ) {
                        Icon(painterResource(R.drawable.ic_close), "Detener")
                    }
                }
            }
        }
    }
}
