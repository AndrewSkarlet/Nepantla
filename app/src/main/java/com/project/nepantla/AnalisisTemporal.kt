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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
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
    var corregir by remember { mutableStateOf(false) }
    val ultima = remember { Historial.recientes(context).firstOrNull()?.let { BibliotecaCompartida.de(context).estado.value.datos.porId[it] } }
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
        fila("informe") {
            val informe = AnalizadorBiblioteca.informe
            FilaAjuste(
                if (informe is EstadoInforme.Listo) "Compartir el informe de BPM y tonalidad" else "Informe de BPM y tonalidad",
                when (informe) {
                    null -> "De $CANCIONES_DEL_INFORME canciones tuyas, con espacio para escribir los reales y comparar"
                    is EstadoInforme.Haciendo -> "Analizando: faltan ${informe.faltan} de ${informe.ids.size}"
                    EstadoInforme.Listo -> "Listo: una hoja de cálculo (CSV) y un resumen"
                },
                icono = if (informe is EstadoInforme.Listo) R.drawable.ic_share else R.drawable.ic_stats,
                onClick = when (informe) {
                    null -> ({ AnalizadorBiblioteca.pedirInforme(context) })
                    // Si Android detuvo el servicio, se vuelve a pedir
                    is EstadoInforme.Haciendo -> if (avance?.corriendo == true) null else ({ AnalizadorBiblioteca.pedirInforme(context) })
                    EstadoInforme.Listo -> ({ AnalizadorBiblioteca.compartirInforme(context) })
                }
            )
        }
        ultima?.let { c ->
            fila("corregir") {
                FilaAjuste("Corregir BPM y tonalidad", "De la última que sonó: ${c.titulo}", icono = R.drawable.ic_edit, onClick = { corregir = true })
            }
        }
        if ((avance?.danadas ?: 0) > 0) fila("danadas") {
            FilaAjuste("Archivos dañados: ${avance?.danadas}", "Toca para ver cuáles y por qué", icono = R.drawable.ic_info, onClick = { verDanadas = true })
        }
    }
    if (verDanadas) DialogoDanadas { verDanadas = false }
    ultima?.takeIf { corregir }?.let { DialogoCorregir(it) { corregir = false } }
}

@Composable
private fun DialogoCorregir(cancion: Cancion, cerrar: () -> Unit) {
    val context = LocalContext.current
    val perfil by produceState<PerfilMusical?>(null) { value = withContext(Dispatchers.IO) { perfilMusicalDe(context, cancion.id) } }
    val p = perfil ?: return
    // Vacío = sin corregir: vale la etiqueta o lo detectado
    var bpm by remember { mutableStateOf(p.bpm?.takeIf { it.origen == OrigenDato.MANO }?.let { textoBpm(it.valor) }.orEmpty()) }
    var tono by remember { mutableStateOf(p.tonalidad?.takeIf { it.origen == OrigenDato.MANO }?.valor?.nombre.orEmpty()) }
    val bpmMal = bpm.isNotBlank() && leerBpmEscrito(bpm) == null
    val tonoMal = tono.isNotBlank() && Tonalidad.deTexto(tono) == null
    fun de(d: Dato<*>?, texto: String?) = when (d?.origen) {
        null -> "Aún no se sabe"
        OrigenDato.MANO -> "Corregido a mano: $texto"
        OrigenDato.ETIQUETA -> "De la etiqueta: $texto"
        OrigenDato.DETECTADO -> "Detectado: $texto · confianza ${Math.round(d.confianza * 100)} %"
    }
    AlertDialog(
        onDismissRequest = cerrar,
        title = { BarrasDeHoja(ajustarBordes = false); Text("Corregir BPM y tonalidad") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("${cancion.titulo} — ${cancion.artista}", style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    bpm, { bpm = it }, label = { Text("BPM") }, isError = bpmMal, singleLine = true,
                    supportingText = { Text(if (bpmMal) "Un número de 20 a 400" else de(p.bpm, p.bpm?.let { textoBpm(it.valor) })) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                )
                OutlinedTextField(
                    tono, { tono = it }, label = { Text("Tonalidad") }, isError = tonoMal, singleLine = true,
                    supportingText = {
                        Text(if (tonoMal) "Por ejemplo: Am, F#, Bb o 8A" else de(p.tonalidad, p.tonalidad?.valor?.let { "${it.nombre} (${it.camelot})" }))
                    }
                )
                Text("Deja un campo vacío para quitar tu corrección. El archivo no se toca.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(enabled = !bpmMal && !tonoMal, onClick = {
                CorreccionesMusicales.fijarBpm(context, cancion.id, leerBpmEscrito(bpm))
                CorreccionesMusicales.fijarTonalidad(context, cancion.id, Tonalidad.deTexto(tono))
                cerrar()
            }) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = cerrar) { Text("Cancelar") } }
    )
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
