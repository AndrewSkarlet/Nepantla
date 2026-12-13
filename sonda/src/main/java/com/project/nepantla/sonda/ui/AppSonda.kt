package com.project.nepantla.sonda.ui

import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import com.project.nepantla.sonda.BuildConfig
import com.project.nepantla.sonda.EstadoCorrida
import com.project.nepantla.sonda.Sesion
import com.project.nepantla.sonda.acceso.Acceso
import com.project.nepantla.sonda.informe.Guardado
import com.project.nepantla.sonda.informe.InformeGuardado
import kotlin.concurrent.thread

/** Raíz de la interfaz de la Sonda. */
@Composable
fun AppSonda() {
    val contexto = LocalContext.current
    var enEscenario by rememberSaveable { mutableStateOf(false) }
    var enObservar by rememberSaveable { mutableStateOf(false) }
    val estado = Sesion.estado
    BackHandler(enabled = (enEscenario || enObservar) && estado !is EstadoCorrida.Corriendo) {
        enEscenario = false
        enObservar = false
    }

    Scaffold { relleno ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(relleno)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when {
                estado is EstadoCorrida.Corriendo -> PantallaProgreso(estado)
                enObservar -> PantallaObservar(
                    alObservar = { app ->
                        enObservar = false
                        Sesion.observar(contexto, app)
                    },
                    alVolver = { enObservar = false },
                )
                enEscenario -> PantallaEscenario(
                    alCorrer = { config ->
                        enEscenario = false
                        Sesion.correr(contexto, config)
                    },
                    alVolver = { enEscenario = false },
                )
                else -> Inicio(alNuevoEscenario = { enEscenario = true }, alObservar = { enObservar = true })
            }
        }
    }
}

@Composable
private fun Inicio(alNuevoEscenario: () -> Unit, alObservar: () -> Unit) {
    Text("Nepantla Sonda ${BuildConfig.VERSION_SONDA}", style = MaterialTheme.typography.headlineSmall)
    Text(
        "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
        style = MaterialTheme.typography.bodyMedium,
    )
    Text(
        "Mapea el audio del teléfono y genera un informe. No reproduce sonido audible: " +
            "todo lo que se escribe en un stream es silencio y no se cambia el volumen.",
        style = MaterialTheme.typography.bodySmall,
    )
    TarjetaAcceso()

    (Sesion.estado as? EstadoCorrida.Fallo)?.let {
        Text("La última corrida falló: ${it.mensaje}", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
    }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = alNuevoEscenario) { Text(if (Sesion.escenarios.isEmpty()) "Correr un escenario" else "Agregar escenario") }
        if (Sesion.escenarios.isNotEmpty()) {
            OutlinedButton(onClick = { Sesion.nuevoInforme() }) { Text("Empezar de nuevo") }
        }
    }
    @Suppress("UNUSED_VARIABLE") val c = Acceso.cambios // redibuja si cambia el nivel
    val puedeObservar = Acceso.nivel.numero >= 2
    OutlinedButton(enabled = puedeObservar, onClick = alObservar) { Text("Observar otra app") }
    if (!puedeObservar) {
        Text("«Observar otra app» necesita nivel 2 (Shizuku) o 3 (root).", style = MaterialTheme.typography.bodySmall)
    }
    TarjetaDirecto()

    if (Sesion.escenarios.isNotEmpty() || Sesion.directo.isNotEmpty()) {
        val politica = Sesion.politica
        Text("Informe", style = MaterialTheme.typography.titleLarge)
        BarraGuardar()
        if (politica != null) {
            Text(
                "Política del fabricante: ${politica.archivos.size} archivos, ${politica.politicas.size} audio_policy_configuration, " +
                    "${politica.totalMixPorts} mixPorts" + (politica.principal?.let { " · principal $it" } ?: ""),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Text(
            Sesion.capturas?.let { c -> "Capturas completas: " + c.joinToString { "${it.clave} (${it.ms} ms)" } }
                ?: if (Acceso.nivel.numero >= 2) "Capturas completas de dumpsys: se toman en reposo al correr un escenario de pruebas (no en una observación)."
                else "Sin capturas completas de dumpsys (se necesita nivel 2 o 3).",
            style = MaterialTheme.typography.bodySmall,
        )
        Sesion.escenarios.forEach { TarjetaEscenario(it) }
    }
}

/** Guardar en Descargas/Nepantla Sonda y compartir (JSON + ZIP). */
@Composable
private fun BarraGuardar() {
    val contexto = LocalContext.current
    var trabajando by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val guardado = Sesion.guardado?.takeIf { it.escenarios == Sesion.escenarios.size + Sesion.directo.size }

    fun guardar(despues: (InformeGuardado) -> Unit = {}) {
        trabajando = true
        error = null
        val principal = Handler(Looper.getMainLooper())
        thread(name = "sonda-guardar") {
            val r = runCatching { Guardado.guardar(contexto) }
            principal.post {
                trabajando = false
                r.onSuccess { Sesion.guardado = it; despues(it) }
                    .onFailure { error = it.toString(); Log.e("Sonda", "No se pudo guardar", it) }
            }
        }
    }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(enabled = !trabajando, onClick = { guardar() }) { Text("Guardar en Descargas") }
        OutlinedButton(enabled = !trabajando, onClick = {
            if (guardado != null) Guardado.compartir(contexto, guardado) else guardar { Guardado.compartir(contexto, it) }
        }) { Text("Compartir") }
    }
    when {
        trabajando -> Text("Guardando…", style = MaterialTheme.typography.bodySmall)
        error != null -> Text("No se pudo guardar: $error", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        guardado != null -> Text(
            "Guardado en ${guardado.carpetaDescargas}: ${guardado.json.name} (${guardado.json.length() / 1024} KB) y " +
                "${guardado.zip.name} (${guardado.zip.length() / 1024} KB)",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun PantallaProgreso(estado: EstadoCorrida.Corriendo) {
    // La pantalla queda encendida mientras corre la sonda
    val vista = LocalView.current
    DisposableEffect(Unit) {
        vista.keepScreenOn = true
        onDispose { vista.keepScreenOn = false }
    }
    Text("Corriendo la sonda…", style = MaterialTheme.typography.headlineSmall)
    Text(estado.paso, style = MaterialTheme.typography.titleMedium)
    if (estado.total > 0) {
        LinearProgressIndicator(progress = { estado.indice.toFloat() / estado.total }, modifier = Modifier.fillMaxWidth())
        Text("Prueba ${estado.indice} de ${estado.total}", style = MaterialTheme.typography.bodyMedium)
        Text(estado.detalle, style = MaterialTheme.typography.bodySmall)
    } else {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
    }
    Text(
        "Solo se escribe silencio. No desconectes el dispositivo de salida mientras corre.",
        style = MaterialTheme.typography.bodySmall,
    )
    TextButton(onClick = { Sesion.cancelar() }) { Text("Cancelar") }
}
