package com.project.nepantla

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

// ---------- «Quitada de la lista · Deshacer» ----------
//
// Sale encima del mini reproductor y se va solo. Lo dibuja NepantlaApp; se pide desde cualquier pantalla con EstadoUI.avisoDeshacer.

class AvisoDeshacer(val texto: String, val deshacer: () -> Unit)

// Cómo queda una lista al deshacer. Si nadie la tocó desde entonces, igual que estaba; si cambió, lo quitado vuelve al final y lo
// que se le hizo después se respeta
fun listaAlDeshacer(antes: List<Long>, alQuitar: List<Long>, ahora: List<Long>): List<Long> =
    if (ahora == alQuitar) antes else (ahora + (antes - alQuitar.toSet())).distinct()

// Quita y ofrece deshacerlo
fun quitarConAviso(colecciones: Colecciones, lista: String, ids: List<Long>) {
    val antes = colecciones.listas[lista] ?: return
    colecciones.quitarDeLista(lista, ids)
    val despues = colecciones.listas[lista] ?: return
    val cuantas = antes.size - despues.size
    if (cuantas <= 0) return
    EstadoUI.avisoDeshacer = AvisoDeshacer(if (cuantas == 1) "Quitada de «$lista»" else "$cuantas quitadas de «$lista»") {
        colecciones.listas[lista]?.let { colecciones.fijarLista(lista, listaAlDeshacer(antes, despues, it)) }
    }
}

private const val DURA_MS = 6_000L

@Composable
fun CapaDeshacer(modifier: Modifier = Modifier) {
    val aviso = EstadoUI.avisoDeshacer
    // El último, para que no se quede en blanco mientras se va
    var visto by remember { mutableStateOf(aviso) }
    if (aviso != null) visto = aviso
    val accesibilidad = LocalAccessibilityManager.current
    LaunchedEffect(aviso) {
        if (aviso == null) return@LaunchedEffect
        // Quien usa un lector de pantalla recibe más tiempo
        delay(accesibilidad?.calculateRecommendedTimeoutMillis(DURA_MS, containsIcons = false, containsText = true, containsControls = true) ?: DURA_MS)
        if (EstadoUI.avisoDeshacer === aviso) EstadoUI.avisoDeshacer = null
    }
    AnimatedVisibility(aviso != null, modifier, enter = slideInVertically { it / 2 } + fadeIn(), exit = slideOutVertically { it / 2 } + fadeOut()) {
        val a = visto ?: return@AnimatedVisibility
        val c = MaterialTheme.colorScheme
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().background(c.inverseSurface, RoundedCornerShape(24.dp)).padding(start = 20.dp, end = 8.dp, top = 4.dp, bottom = 4.dp)
                .semantics { liveRegion = LiveRegionMode.Polite }
        ) {
            Text(a.texto, Modifier.weight(1f), color = c.inverseOnSurface, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            TextButton({ a.deshacer(); EstadoUI.avisoDeshacer = null }, colors = ButtonDefaults.textButtonColors(contentColor = c.inversePrimary)) { Text("Deshacer", fontWeight = FontWeight.Bold) }
        }
    }
}
