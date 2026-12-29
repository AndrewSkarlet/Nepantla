package com.project.nepantla

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// ---------- Velocidad y tono (la hoja del reproductor) ----------

internal fun textoVelocidad(v: Float): String {
    val r = (v * 100).roundToInt() / 100f
    val t = if (r == r.toInt().toFloat()) "${r.toInt()}" else String.format(Locale.US, "%.2f", r).trimEnd('0').trimEnd('.')
    return "${t}x"
}

// `idCancion`: la que suena, si es de la biblioteca. null = sin «Recordar» ni ritmo
@Composable
fun HojaVelocidadTono(idCancion: Long?, onCerrar: () -> Unit) {
    // El motor cambia al momento, con su propia rampa, y queda guardado (AjustesAudio)
    val ajuste = AjustesAudio.tempoElegido
    // Mientras se ve, el motor deja menos audio en el búfer: un cambio se oye en ~0.2 s y no en 1 s (el
    // mismo aviso que la pantalla del ecualizador; vale 30 s). En segundo plano, el búfer de siempre
    val ciclo = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(ciclo) {
        sondearMientrasVisible(ciclo, 10_000, alDejarDeVerse = { MotorNepantla.pantallaEcualizador(false) }) { MotorNepantla.pantallaEcualizador(true) }
    }
    HojaConTitulo("Velocidad y tono", onCerrar = onCerrar, completa = true, abajo = 12.dp) {
        // Con BitPerfect las muestras no se tocan: los controles se ven atenuados y no responden
        val bloqueado = AjustesAudio.bitPerfect
        if (bloqueado) {
            Text(
                "Con bit perfect encendido la música sale sin tocar: no se aplican ni la velocidad ni el tono.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(MaterialTheme.colorScheme.secondaryContainer)
                    .padding(horizontal = 18.dp, vertical = 14.dp)
            )
        }
        val suya = idCancion != null && AjustesAudio.cancionConTempo == idCancion
        val lista = AjustesAudio.listaQueSuena?.takeIf { !suya && AjustesAudio.sonidoDeLista.tempo != null }
        if (idCancion != null && !bloqueado) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().clip(formaEnGrupo(0, 1)).background(colorTarjeta())
                    .alternable(suya) { AjustesAudio.recordarTempo(idCancion, it) }.padding(horizontal = 20.dp, vertical = 14.dp)
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Recordar para esta canción", style = MaterialTheme.typography.titleMedium)
                    Text(
                        when {
                            suya -> "Solo ella suena así; lo demás, a ${textoVelocidad(AjustesAudio.tempoPedido.velocidad)}"
                            lista != null -> "Apagado, lo que muevas se guarda en la lista «${tituloDeLista(lista)}»"
                            else -> "Apagado, vale para todo lo que suene"
                        },
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.width(12.dp))
                Interruptor(suya, null)
            }
            Spacer(Modifier.height(14.dp))
        }
        ControlesVelocidadTono(ajuste, bloqueado, AjustesAudio::cambiarTempo, idCancion)
    }
}

// El ritmo en pulsos por minuto: subirlo o bajarlo de uno en uno, o tocar al que se quiere. Corregir los de la canción (÷2, ×2) es lo
// mismo que en el Analizador, y se guarda igual
@Composable
private fun RitmoDeCancion(id: Long, velocidad: Float, onVelocidad: (Float) -> Unit) {
    val context = LocalContext.current
    val c = MaterialTheme.colorScheme
    var version by remember { mutableIntStateOf(0) }
    val leido by produceState<Pair<Long, Double?>?>(null, id, version) {
        value = withContext(Dispatchers.IO) { id to runCatching { perfilMusicalDe(context, id).bpm?.valor }.getOrNull() }
    }
    // Mientras se lee, el de la canción anterior no sirve
    val base = leido?.takeIf { it.first == id }?.second
    var toques by remember(id) { mutableStateOf(emptyList<Long>()) }
    // Sin saber el suyo, se toca lo que se oye, y de ahí sale el de la canción a 1x. Vale para toda la tanda: a la mitad ya se sabe uno,
    // y los toques que siguen no son para cambiar la velocidad
    var contandoElSuyo by remember(id) { mutableStateOf(false) }
    fun corregir(bpm: Double) { CorreccionesMusicales.fijarBpm(context, id, bpm); version++ }

    Column(Modifier.fillMaxWidth().clip(formaEnGrupo(1, 2)).background(colorTarjeta()).padding(horizontal = 20.dp, vertical = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Ritmo", style = MaterialTheme.typography.titleLarge)
                Text(if (base != null) "Tiene ${textoBpm(base)} BPM" else "Aún no se sabe", style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
            }
            if (base != null) {
                BotonDePaso("−", "Un pulso menos", velocidad > VELOCIDAD_MINIMA) { onVelocidad(velocidadConUnPulso(base, velocidad, haciaArriba = false)) }
                Text(
                    "${bpmConVelocidad(base, velocidad)}", Modifier.width(52.dp).semantics { liveRegion = LiveRegionMode.Polite }, textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"), fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false
                )
                BotonDePaso("+", "Un pulso más", velocidad < VELOCIDAD_MAXIMA) { onVelocidad(velocidadConUnPulso(base, velocidad, haciaArriba = true)) }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            FilledTonalButton(
                {
                    toques = conToque(toques, SystemClock.elapsedRealtime())
                    if (toques.size == 1) contandoElSuyo = base == null
                    bpmDeToques(toques)?.let { tocado ->
                        if (contandoElSuyo) corregir(Math.round(tocado / velocidad).toDouble()) else if (base != null) onVelocidad(velocidadAlRitmo(base, tocado))
                    }
                },
                Modifier.weight(1f).height(52.dp), contentPadding = ButtonDefaults.TextButtonContentPadding
            ) {
                Text(
                    when {
                        toques.isEmpty() -> if (base != null) "Toca al ritmo que quieras" else "Toca al ritmo de la canción"
                        toques.size < TOQUES_PARA_CONTAR || base == null -> "Sigue tocando"
                        else -> "Van ${bpmConVelocidad(base, velocidad)} BPM"
                    },
                    fontWeight = FontWeight.Bold, maxLines = 1
                )
            }
            for ((signo, veces, descripcion) in listOf(Triple("÷2", 0.5, "La canción tiene la mitad de pulsos"), Triple("×2", 2.0, "La canción tiene el doble de pulsos"))) {
                val otro = base?.let { bpmPorVeces("", it, veces) }
                TextButton({ otro?.let(::corregir) }, Modifier.width(56.dp).height(48.dp).semantics { contentDescription = descripcion }, enabled = otro != null) {
                    Text(signo, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

// − y + de un número: también en el temporizador
@Composable
internal fun BotonDePaso(signo: String, descripcion: String, habilitado: Boolean = true, onClick: () -> Unit) = FilledTonalButton(
    onClick, Modifier.size(48.dp).semantics { contentDescription = descripcion }, enabled = habilitado, contentPadding = PaddingValues(0.dp)
) { Text(signo, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold) }

// También en Editar lista, para la velocidad y el tono de una lista
@Composable
internal fun ControlesVelocidadTono(ajuste: AjusteTempo, bloqueado: Boolean, cambiar: (AjusteTempo) -> Unit, idCancion: Long? = null) {
    val predefinidas = listOf(0.75f, 1f, 1.25f, 1.5f)
    Box {
        Column(Modifier.graphicsLayer { alpha = if (bloqueado) 0.38f else 1f }) {

            // ----- Velocidad -----
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(formaEnGrupo(0, if (idCancion != null) 2 else 1))
                    .background(colorTarjeta())
                    .padding(horizontal = 20.dp, vertical = 18.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Velocidad", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    ValorEnPastilla(textoVelocidad(ajuste.velocidad))
                }
                Spacer(Modifier.height(8.dp))
                Slider(
                    value = ajuste.velocidad,
                    onValueChange = {
                        val v = (it * 20).roundToInt() / 20f
                        if (v != ajuste.velocidad) cambiar(ajuste.copy(velocidad = v))
                    },
                    valueRange = VELOCIDAD_MINIMA..VELOCIDAD_MAXIMA,
                    steps = 29 // de 0.05 en 0.05
                )
                Spacer(Modifier.height(8.dp))
                GrupoConectado(
                    opciones = predefinidas.map { textoVelocidad(it) },
                    seleccion = predefinidas.indexOfFirst { kotlin.math.abs(it - ajuste.velocidad) < 0.01f },
                    onSeleccion = { cambiar(ajuste.copy(velocidad = predefinidas[it])) },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            if (idCancion != null) {
                Spacer(Modifier.height(3.dp))
                RitmoDeCancion(idCancion, ajuste.velocidad) { cambiar(ajuste.copy(velocidad = it)) }
            }

            Spacer(Modifier.height(14.dp))

            // ----- Mantener tono + Tono (grupo de dos tarjetas) -----
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(formaEnGrupo(0, 2))
                        .background(colorTarjeta())
                        .alternable(ajuste.mantenerTono) { cambiar(ajuste.copy(mantenerTono = it)) }
                        .padding(horizontal = 20.dp, vertical = 18.dp)
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Mantener tono", style = MaterialTheme.typography.titleLarge)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "Apagado, el tono sigue a la velocidad, como un disco tocado más rápido o más lento",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Interruptor(ajuste.mantenerTono, null)
                }
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(formaEnGrupo(1, 2))
                        .background(colorTarjeta())
                        .padding(horizontal = 20.dp, vertical = 18.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Tono", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                        ValorEnPastilla(textoTono(ajuste.semitonos))
                    }
                    Spacer(Modifier.height(8.dp))
                    Slider(
                        value = ajuste.semitonos,
                        onValueChange = {
                            val s = it.roundToInt().toFloat()
                            if (s != ajuste.semitonos) cambiar(ajuste.copy(semitonos = s))
                        },
                        valueRange = -SEMITONOS_MAXIMO.toFloat()..SEMITONOS_MAXIMO.toFloat(),
                        steps = 2 * SEMITONOS_MAXIMO - 1
                    )
                }
            }

            Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.End) {
                TextButton(
                    enabled = ajuste != AjusteTempo(),
                    onClick = { cambiar(AjusteTempo()) }
                ) {
                    Icon(painterResource(R.drawable.ic_restablecer), null, Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Restablecer")
                }
            }
        }
        if (bloqueado) Box(
            Modifier
                .matchParentSize()
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
        )
    }
}
