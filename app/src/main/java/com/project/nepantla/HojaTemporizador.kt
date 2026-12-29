package com.project.nepantla

import android.text.format.DateFormat
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.util.Date

// ---------- Temporizador de apagado ----------

private val DE_SIEMPRE = listOf(15 to "15 min", 30 to "30 min", 45 to "45 min", 60 to "1 hora")
const val TEMPORIZADOR_MINIMO = 5
const val TEMPORIZADOR_MAXIMO = 180
private const val PASO_MIN = 5

// «25 min», «1 h», «1 h 35 min»
fun textoMinutos(min: Int): String = listOfNotNull("${min / 60} h".takeIf { min >= 60 }, "${min % 60} min".takeIf { min % 60 != 0 || min == 0 }).joinToString(" ")

// Calla lo que suene al cumplirse, sea la música o la radio. `idActual` null = suena la radio, que no tiene «fin de la canción»
@Composable
fun HojaTemporizador(idActual: Long?, onCerrar: () -> Unit) {
    val context = LocalContext.current
    val c = MaterialTheme.colorScheme
    val puestos = Temporizador.minutosPuestos
    val alFinal = Temporizador.alTerminarCancion != null
    var gusto by rememberSaveable { mutableIntStateOf(puestos?.coerceIn(TEMPORIZADOR_MINIMO, TEMPORIZADOR_MAXIMO) ?: 20) }
    val que = if (idActual == null) "La radio" else "La música"
    fun poner(min: Int) {
        Temporizador.programar(min) { Temporizador.pausarMusica?.invoke(); if (Radio.fuente.ahora.value.estado.activa) Radio.fuente.pausar() }
        Toast.makeText(context, "$que se pausará en ${textoMinutos(min)}", Toast.LENGTH_SHORT).show()
        onCerrar()
    }
    HojaConTitulo("Temporizador", Temporizador.descripcion()?.let { "Activo · $it" } ?: "$que se pausa sola", onCerrar = onCerrar, completa = true) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            GrupoConectado(DE_SIEMPRE.map { it.second }, DE_SIEMPRE.indexOfFirst { it.first == puestos }, { poner(DE_SIEMPRE[it].first) }, fondoSinElegir = colorTarjeta())
            if (idActual != null) Button(
                {
                    Temporizador.alFinal(idActual)
                    Toast.makeText(context, "La música se pausará al terminar esta canción", Toast.LENGTH_SHORT).show()
                    onCerrar()
                },
                Modifier.fillMaxWidth().height(60.dp).semantics { selected = alFinal; role = Role.RadioButton }, shape = RoundedCornerShape(esquina(if (alFinal) 30 else 24)),
                colors = ButtonDefaults.buttonColors(if (alFinal) c.primary else colorTarjeta(), if (alFinal) c.onPrimary else c.onSurface)
            ) { Text("Al terminar la canción", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
        }
        Text("A tu gusto", Modifier.padding(start = 8.dp, top = 20.dp, bottom = 8.dp), style = MaterialTheme.typography.titleSmall, color = c.primary)
        Column(Modifier.fillMaxWidth().clip(formaEnGrupo(0, 1)).background(colorTarjeta()).padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BotonDePaso("−", "Cinco minutos menos", gusto > TEMPORIZADOR_MINIMO) { gusto -= PASO_MIN }
                Text(
                    textoMinutos(gusto), Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, maxLines = 1
                )
                BotonDePaso("+", "Cinco minutos más", gusto < TEMPORIZADOR_MAXIMO) { gusto += PASO_MIN }
            }
            Slider(
                gusto.toFloat(), { gusto = Math.round(it / PASO_MIN) * PASO_MIN }, Modifier.semantics { contentDescription = "Minutos" },
                valueRange = TEMPORIZADOR_MINIMO.toFloat()..TEMPORIZADOR_MAXIMO.toFloat(), steps = (TEMPORIZADOR_MAXIMO - TEMPORIZADOR_MINIMO) / PASO_MIN - 1
            )
            Row {
                Text(textoMinutos(TEMPORIZADOR_MINIMO), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                Text(textoMinutos(TEMPORIZADOR_MAXIMO), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
            }
            Spacer(Modifier.height(12.dp))
            // Con la hora del teléfono, en 12 o 24 horas como la tenga
            val hora = DateFormat.getTimeFormat(context).format(Date(System.currentTimeMillis() + gusto * 60_000L))
            Text("Hora en que se pausa: $hora", Modifier.fillMaxWidth().padding(bottom = 8.dp), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
            Button({ poner(gusto) }, Modifier.fillMaxWidth().height(52.dp)) { Text("Poner", fontWeight = FontWeight.Bold) }
        }
        if (puestos != null || alFinal) TextButton(
            { Temporizador.cancelar(); onCerrar() }, Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp).height(48.dp), colors = ButtonDefaults.textButtonColors(contentColor = c.error)
        ) { Text("Desactivar", fontWeight = FontWeight.Bold) }
    }
}
