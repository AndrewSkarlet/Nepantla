package com.project.nepantla

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONObject

// Pantalla temporal del ecualizador (solo pruebas, no es el diseño final): 10 deslizadores de
// ±12 dB, preamp manual, headroom automático, encendido, y en vivo el preamp efectivo y el pico
// que calcula Core. Mientras está abierta avisa «pantalla del EQ abierta» (búfer bajo).
// También la abre la opción «Ecualizador» del reproductor hasta que exista la pantalla final.
// Desde el reproductor: en pantalla completa, con su encabezado. En Ajustes es una página más.
@Composable
internal fun PantallaEqPrueba(onCerrar: () -> Unit) {
    PantallaCompleta(onCerrar = onCerrar) { cerrar ->
        Column(Modifier.verticalScroll(rememberScrollState()).statusBarsPadding().navigationBarsPadding().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 12.dp)) {
                BotonBurbuja(icono = R.drawable.ic_back, descripcion = "Volver", onClick = cerrar)
                Spacer(Modifier.width(14.dp))
                Text("Ecualizador", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            }
            ContenidoEqPrueba()
        }
    }
}

// Los controles (sin encabezado ni desplazamiento propios)
@Composable
internal fun ColumnScope.ContenidoEqPrueba() {
    // #4D: edita el perfil global; si otro lo cambia (fila temporal de Ajustes), se vuelve a leer
    var estado by remember(AjustesAudio.revisionGlobalEq) { mutableStateOf(EstadoEqPrueba.desdePerfil(AjustesAudio.perfilEcualizador)) }
    var respuesta by remember { mutableStateOf<JSONObject?>(null) }
    // El resumen del perfil guardado (volver a mandarlo no cambia lo que suena)
    LaunchedEffect(Unit) { respuesta = MotorNepantla.fijarEcualizador(AjustesAudio.perfilEcualizador) }
    // Mientras se ve: aviso renovado cada 10 s (en el motor vale 30 s); al cerrar o pasar a segundo plano se retira
    val ciclo = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(ciclo) {
        sondearMientrasVisible(ciclo, 10_000, alDejarDeVerse = { MotorNepantla.pantallaEcualizador(false) }) { MotorNepantla.pantallaEcualizador(true) }
    }
    fun aplicar(nuevo: EstadoEqPrueba) {
        estado = nuevo
        respuesta = AjustesAudio.cambiarEcualizador(nuevo.aPerfil())
    }
    Text(
        "Pantalla temporal para probar Core, no el diseño final. Edita el perfil global (el de la fila de arriba). Mientras está abierta el búfer del motor baja a 200 ms.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(bottom = 10.dp)
    )
    // En vivo: lo que calculó Core con el último cambio
    val eq = respuesta?.optJSONObject("ecualizador")
    val error = respuesta?.optJSONObject("error")
    Text(
        when {
            respuesta == null -> "Sin motor"
            error != null -> "Error ${error.optString("codigo")}: ${error.optString("mensaje")}"
            eq == null || !eq.optBoolean("activo") -> "Apagado"
            eq.optBoolean("plano") -> "Plano: Core lo salta (muestras intactas)"
            else -> "Preamp efectivo ${textoDbEq(eq.decimalONulo("preamp_db"))} · pico calculado ${textoDbEq(eq.decimalONulo("pico_db"))}" +
                (eq.decimalONulo("preamp_adaptativo_db")?.takeIf { it < 0.0 }?.let { " · adaptativo ${textoDbEq(it)}" } ?: "")
        },
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(bottom = 6.dp)
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Encendido", Modifier.weight(1f))
        Switch(checked = estado.activo, onCheckedChange = { aplicar(estado.copy(activo = it)) })
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Headroom automático", Modifier.weight(1f))
        Switch(checked = estado.headroomAutomatico, onCheckedChange = { aplicar(estado.copy(headroomAutomatico = it)) })
    }
    Text(
        "Preamp manual ${textoDbEq(estado.preampDb.toDouble())}" + if (estado.headroomAutomatico) " (sin usar: automático)" else "",
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(top = 6.dp)
    )
    Slider(
        value = estado.preampDb,
        onValueChange = { aplicar(estado.copy(preampDb = EstadoEqPrueba.redondearMedio(it))) },
        valueRange = PREAMP_EQ_MIN_DB..PREAMP_EQ_MAX_DB,
        enabled = !estado.headroomAutomatico
    )
    CENTROS_EQ_PRUEBA.forEachIndexed { i, nombre ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("$nombre Hz", style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(56.dp))
            Slider(
                value = estado.ganancias[i],
                onValueChange = { v ->
                    aplicar(estado.copy(ganancias = estado.ganancias.toMutableList().also { it[i] = EstadoEqPrueba.redondearMedio(v) }))
                },
                valueRange = -GANANCIA_EQ_PRUEBA_DB..GANANCIA_EQ_PRUEBA_DB,
                modifier = Modifier.weight(1f)
            )
            Text(textoDbEq(estado.ganancias[i].toDouble()), style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(76.dp))
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton(onClick = { aplicar(estado.copy(ganancias = List(BANDAS_EQ_PRUEBA) { 0f })) }) { Text("Todo a 0") }
    }
}
