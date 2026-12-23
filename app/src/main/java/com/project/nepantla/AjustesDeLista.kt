package com.project.nepantla

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// ---------- Listas Estándar y Personalizadas (Interfaz 1.2.0 #14) ----------
//
// Avanzada: la lista tiene sus propios ajustes de sonido, que valen solo mientras suena esa lista. Hoy solo existe el
// ecualizador por lista (PrecedenciaEq.kt): se elige uno de los perfiles guardados. Lo demás avisa «Próximamente».

// También es personalizada la que ya tenía ecualizador antes de que existiera este interruptor
fun esPersonalizada(marcadaAvanzada: Boolean, conEcualizador: Boolean) = marcadaAvanzada || conEcualizador

fun etiquetaDeLista(personalizada: Boolean) = if (personalizada) "Personalizada" else "Estándar"

const val USAR_EL_GENERAL = "Usar el general"

// El ecualizador que queda asignado al guardar. Simple: ninguno, suena con los ajustes generales
fun eqAlGuardar(avanzada: Boolean, elegido: Long?): Long? = elegido.takeIf { avanzada }

// Los perfiles que hay y qué lista usa cuál. Se vuelve a leer cuando cambia algo del ecualizador
class EqDeListas(val perfiles: List<PerfilGuardado>, private val porLista: Map<String, Long>) {
    fun de(lista: String): PerfilGuardado? = porLista[lista]?.let { id -> perfiles.firstOrNull { it.id == id } }
}

// null mientras se lee
@Composable
fun rememberEqDeListas(): EqDeListas? {
    val context = LocalContext.current
    var generacion by remember { mutableLongStateOf(AlmacenEq.generacion()) }
    DisposableEffect(Unit) {
        val oyente = { generacion = AlmacenEq.generacion() }
        AlmacenEq.alCambiar(oyente)
        onDispose { AlmacenEq.quitarOyente(oyente) }
    }
    val datos by produceState<EqDeListas?>(null, generacion) {
        value = withContext(Dispatchers.IO) {
            runCatching { EqDeListas(AlmacenEq.perfiles(context).listar(), AlmacenEq.asignaciones(context).playlists()) }.getOrNull()
        } ?: value
    }
    return datos
}

@Composable
fun EtiquetaLista(personalizada: Boolean, modifier: Modifier = Modifier) {
    Text(
        etiquetaDeLista(personalizada), maxLines = 1, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold,
        color = if (personalizada) Color(0xFF14300A) else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier
            .background(if (personalizada) Color(0xFFB7D8A0) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f), RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 3.dp)
    )
}

// Simple · Avanzada y, en Avanzada, los ajustes de la lista (en Editar lista)
@Composable
fun AjustesDeLista(avanzada: Boolean, onAvanzada: (Boolean) -> Unit, perfil: PerfilGuardado?, onEcualizador: () -> Unit) {
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
        GrupoConectado(listOf("Simple", "Avanzada"), if (avanzada) 1 else 0, { onAvanzada(it == 1) })
        Text(
            if (avanzada) "Esta lista tiene sus propios ajustes de sonido." else "La lista suena con tus ajustes generales.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 14.dp, top = 8.dp)
        )
        AnimatedVisibility(visible = avanzada) {
            Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                FilaDeLista(0, "Ecualizador de esta lista", perfil?.nombre ?: USAR_EL_GENERAL, R.drawable.ic_equalizer, pronto = false, onEcualizador)
                listOf("Velocidad y tono" to R.drawable.ic_speed, "Cambio de canción" to R.drawable.ic_playlist_play, "Volumen parejo" to R.drawable.ic_volume_up)
                    .forEachIndexed { i, (titulo, icono) -> FilaDeLista(i + 1, titulo, USAR_EL_GENERAL, icono, pronto = true) { avisarProximamente(context) } }
            }
        }
    }
}

// Con el mismo aspecto que la fila «Orden» de Editar lista
@Composable
private fun FilaDeLista(i: Int, titulo: String, valor: String, @DrawableRes icono: Int, pronto: Boolean, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clip(formaEnGrupo(i, 4)).background(colorTarjeta()).clickable(onClick = onClick)
            .heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        val tenue = MaterialTheme.colorScheme.onSurfaceVariant
        IconoEnContenedor(icono, redondo = i % 2 == 1, tamano = 40.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(titulo, style = MaterialTheme.typography.labelMedium, color = tenue)
            Text(valor, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (pronto) Text(PROXIMAMENTE, style = MaterialTheme.typography.labelMedium, color = tenue)
        else Icon(painterResource(R.drawable.ic_chevron_right), null, tint = tenue)
    }
}

// Uno de los perfiles guardados, o el general
@Composable
fun HojaEqDeLista(lista: String, perfiles: List<PerfilGuardado>, elegido: Long?, onElegir: (Long?) -> Unit, onCerrar: () -> Unit) {
    Solapa(onCerrar, completa = true) {
        Column(Modifier.padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 20.dp)) {
            TituloHoja("Ecualizador de esta lista", lista)
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                val opciones = listOf<PerfilGuardado?>(null) + perfiles
                opciones.forEachIndexed { i, p ->
                    Column(Modifier.fillMaxWidth().clip(formaEnGrupo(i, opciones.size)).background(colorTarjeta())) {
                        FilaAjuste(
                            p?.nombre ?: USAR_EL_GENERAL, if (p == null) "El de la canción, el de su álbum o el global" else null,
                            onClick = { onElegir(p?.id); onCerrar() }
                        ) { if (p?.id == elegido) Icon(painterResource(R.drawable.ic_check), "Elegido", Modifier.size(24.dp), tint = MaterialTheme.colorScheme.primary) }
                    }
                }
            }
            Text(
                if (perfiles.isEmpty()) "Aún no tienes perfiles. Guarda uno en Ajustes › Ecualizador y aparecerá aquí."
                else "Suena solo cuando reproduces desde esta lista. Los perfiles se guardan en Ajustes › Ecualizador.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 8.dp, top = 12.dp)
            )
        }
    }
}
