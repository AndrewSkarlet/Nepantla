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
import androidx.compose.runtime.mutableStateOf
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
// Avanzada: la lista tiene sus propios ajustes de sonido, que valen solo mientras suena esa lista: el ecualizador
// (PantallaEcualizador.kt) y, en SonidoDeLista.kt, velocidad y tono, cambio de canción y volumen parejo.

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

// Un contador de AlmacenEq (generacion o guardados) que recompone cuando cambia
@Composable
fun rememberCambiosEq(contador: () -> Long): Long {
    var valor by remember { mutableLongStateOf(contador()) }
    DisposableEffect(Unit) {
        val oyente = { valor = contador() }
        AlmacenEq.alCambiar(oyente)
        oyente() // Pudo cambiar entre componer y registrarse
        onDispose { AlmacenEq.quitarOyente(oyente) }
    }
    return valor
}

// null mientras se lee
@Composable
fun rememberEqDeListas(): EqDeListas? {
    val context = LocalContext.current
    val guardados = rememberCambiosEq(AlmacenEq::guardados)
    val datos by produceState<EqDeListas?>(null, guardados) {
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
fun AjustesDeLista(
    avanzada: Boolean, onAvanzada: (Boolean) -> Unit, perfil: PerfilGuardado?, sonido: SonidoDeLista, onSonido: (SonidoDeLista) -> Unit, onEcualizador: () -> Unit
) {
    var hoja by remember { mutableStateOf<ParteDeLista?>(null) }
    Column(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
        GrupoConectado(listOf("Simple", "Avanzada"), if (avanzada) 1 else 0, { onAvanzada(it == 1) })
        Text(
            if (avanzada) "Esta lista tiene sus propios ajustes de sonido." else "La lista suena con tus ajustes generales.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 14.dp, top = 8.dp)
        )
        AnimatedVisibility(visible = avanzada) {
            Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                FilaDeLista(0, "Ecualizador de esta lista", perfil?.nombre ?: USAR_EL_GENERAL, R.drawable.ic_equalizer, onEcualizador)
                ParteDeLista.entries.forEach { p -> FilaDeLista(p.ordinal + 1, p.titulo, p.texto(sonido), p.icono) { hoja = p } }
            }
        }
    }
    hoja?.let { HojaParteDeLista(it, sonido, onSonido) { hoja = null } }
}

private enum class ParteDeLista(val titulo: String, @param:DrawableRes val icono: Int, val texto: (SonidoDeLista) -> String) {
    TEMPO("Velocidad y tono", R.drawable.ic_speed, { textoTempoDeLista(it.tempo) }),
    MEZCLA("Cambio de canción", R.drawable.ic_playlist_play, { textoMezclaDeLista(it.crossfadeS) }),
    VOLUMEN("Volumen parejo", R.drawable.ic_volume_up, { textoVolumenDeLista(it.modoRg) })
}

// El general o uno propio, que empieza como está el general. No se oye aquí: vale al guardar la lista
@Composable
private fun HojaParteDeLista(parte: ParteDeLista, sonido: SonidoDeLista, onSonido: (SonidoDeLista) -> Unit, onCerrar: () -> Unit) {
    val propio = when (parte) {
        ParteDeLista.TEMPO -> sonido.tempo != null
        ParteDeLista.MEZCLA -> sonido.crossfadeS != null
        ParteDeLista.VOLUMEN -> sonido.modoRg != null
    }
    fun cambiarA(suyo: Boolean) = onSonido(when (parte) {
        ParteDeLista.TEMPO -> sonido.copy(tempo = AjustesAudio.tempoPedido.takeIf { suyo })
        ParteDeLista.MEZCLA -> sonido.copy(crossfadeS = AjustesAudio.crossfadeS.takeIf { suyo })
        ParteDeLista.VOLUMEN -> sonido.copy(modoRg = AjustesAudio.modoRg.takeIf { suyo })
    })
    HojaConTitulo(parte.titulo, subtitulo = "Solo mientras suena esta lista", onCerrar = onCerrar, completa = true) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            GrupoConectado(listOf(USAR_EL_GENERAL, "Propio de la lista"), if (propio) 1 else 0, { if ((it == 1) != propio) cambiarA(it == 1) }, fondoSinElegir = colorTarjeta())
            sonido.tempo?.takeIf { parte == ParteDeLista.TEMPO }?.let { t -> ControlesVelocidadTono(t, bloqueado = false, cambiar = { onSonido(sonido.copy(tempo = it.acotado())) }) }
            sonido.crossfadeS?.takeIf { parte == ParteDeLista.MEZCLA }?.let { s ->
                TarjetaFuncion("Entre canciones", if (s == 0) "Pasa a la siguiente sin silencios." else "El final de una canción se mezcla con el inicio de la otra.", lados = 0.dp) {
                    GrupoConectado(listOf("Sin pausas", "Mezclar"), if (s == 0) 0 else 1, {
                        if (it == 0) onSonido(sonido.copy(crossfadeS = 0)) else if (s == 0) onSonido(sonido.copy(crossfadeS = MEZCLA_PREDETERMINADA_S))
                    }, fondoSinElegir = colorSobreTarjeta())
                    if (s > 0) DuracionDeMezcla("Duración de la mezcla", minimo = 1, elegidos = s) { onSonido(sonido.copy(crossfadeS = it)) }
                }
            }
            sonido.modoRg?.takeIf { parte == ParteDeLista.VOLUMEN }?.let { modo ->
                TarjetaFuncion("Cómo se empareja", "${ayudaModoRg(modo)}.", lados = 0.dp) {
                    val modos = ModoRg.entries - ModoRg.APAGADO
                    GrupoConDesactivado(modos.map { Opcion(it.nombre) }, modos.indexOf(modo)) { onSonido(sonido.copy(modoRg = modos.getOrElse(it) { ModoRg.APAGADO })) }
                }
            }
            Text(
                "Se aplica al guardar la lista." + if (AjustesAudio.bitPerfect) " Con bit perfect encendido no se usa: la música sale sin tocar." else "",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp)
            )
        }
    }
}

// Con el mismo aspecto que la fila «Orden» de Editar lista
@Composable
private fun FilaDeLista(i: Int, titulo: String, valor: String, @DrawableRes icono: Int, onClick: () -> Unit) {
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
        Icon(painterResource(R.drawable.ic_chevron_right), null, tint = tenue)
    }
}
