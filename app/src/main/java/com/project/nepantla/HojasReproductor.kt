package com.project.nepantla

import android.content.Context
import android.content.Intent
import android.media.audiofx.AudioEffect
import android.provider.Settings
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

// ---------- Tarjetas agrupadas Expressive ----------
//
// Esquinas exteriores 24 dp (arriba en la primera, abajo en la última) e
// interiores 4 dp, separadas por unos pocos dp.

data class TarjetaOpcion(
    val texto: String,
    @param:DrawableRes val icono: Int,
    val subtitulo: String? = null,
    @param:DrawableRes val iconoFinal: Int? = R.drawable.ic_chevron_right,
    val onClick: () -> Unit
)

@Composable
fun GrupoTarjetas(
    opciones: List<TarjetaOpcion>,
    separacion: androidx.compose.ui.unit.Dp = 3.dp,
    rellenoVertical: androidx.compose.ui.unit.Dp = 16.dp
) {
    Column(verticalArrangement = Arrangement.spacedBy(separacion)) {
        opciones.forEachIndexed { i, o ->
            val arriba = if (i == 0) 24.dp else 4.dp
            val abajo = if (i == opciones.lastIndex) 24.dp else 4.dp
            val forma = RoundedCornerShape(topStart = arriba, topEnd = arriba, bottomStart = abajo, bottomEnd = abajo)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(forma)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .clickable(onClick = o.onClick)
                    .padding(horizontal = 18.dp, vertical = rellenoVertical)
            ) {
                Icon(
                    painterResource(o.icono),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(o.texto, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    o.subtitulo?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                o.iconoFinal?.let {
                    Spacer(Modifier.width(8.dp))
                    Icon(
                        painterResource(it),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }
    }
}

// ---------- Submenú "Salida de audio" ----------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HojaSalidaAudio(onCerrar: () -> Unit) {
    val context = LocalContext.current
    ModalBottomSheet(onDismissRequest = onCerrar) {
        Column(
            Modifier
                .padding(horizontal = 16.dp)
                .navigationBarsPadding()
                .padding(bottom = 20.dp)
        ) {
            Text(
                "Salida de audio",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 14.dp)
            )
            GrupoTarjetas(
                listOf(
                    TarjetaOpcion("Este dispositivo y Bluetooth", R.drawable.ic_smartphone) {
                        onCerrar()
                        abrirSalidaDeAudio(context)
                    },
                    TarjetaOpcion(
                        "Transmitir a TV", R.drawable.ic_cast,
                        subtitulo = "Dispositivos Google Cast en la misma red Wi-Fi"
                    ) {
                        onCerrar()
                        try {
                            context.startActivity(Intent(Settings.ACTION_CAST_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        } catch (e: Exception) {
                            Toast.makeText(context, "Tu teléfono no tiene ajustes de transmisión", Toast.LENGTH_SHORT).show()
                        }
                    },
                    TarjetaOpcion(
                        "Otras TV y bocinas", R.drawable.ic_speaker,
                        subtitulo = "Dispositivos DLNA y FCast en la misma red Wi-Fi"
                    ) {
                        onCerrar()
                        Toast.makeText(context, "La transmisión DLNA y FCast llegará pronto", Toast.LENGTH_SHORT).show()
                    }
                )
            )
        }
    }
}

// ---------- Submenú de opciones de la pista (⋮) ----------

enum class OpcionPista { IR_AL_ALBUM, DETALLES, COMPARTIR, COMPARTIR_LETRA, TEMPORIZADOR, ECUALIZADOR, VELOCIDAD, VOLUMEN }
enum class DialogoReproductor { DETALLES, TEMPORIZADOR, VELOCIDAD }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HojaOpcionesPista(
    titulo: String,
    artista: String,
    onCerrar: () -> Unit,
    onOpcion: (OpcionPista) -> Unit
) {
    ModalBottomSheet(onDismissRequest = onCerrar) {
        Column(
            Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .navigationBarsPadding()
                .padding(bottom = 20.dp)
        ) {
            Column(Modifier.padding(start = 4.dp, end = 4.dp, bottom = 14.dp)) {
                Text(titulo, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(artista, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val temporizadorActivo = Temporizador.finEnMs != null
            GrupoTarjetas(
                separacion = 2.dp,
                rellenoVertical = 14.dp,
                opciones = listOf(
                    TarjetaOpcion("Ir al álbum", R.drawable.ic_album) { onOpcion(OpcionPista.IR_AL_ALBUM) },
                    TarjetaOpcion("Detalles", R.drawable.ic_info) { onOpcion(OpcionPista.DETALLES) },
                    TarjetaOpcion("Compartir", R.drawable.ic_share) { onOpcion(OpcionPista.COMPARTIR) },
                    TarjetaOpcion("Compartir letra", R.drawable.ic_lyrics) { onOpcion(OpcionPista.COMPARTIR_LETRA) },
                    TarjetaOpcion(
                        "Temporizador de apagado", R.drawable.ic_timer,
                        subtitulo = if (temporizadorActivo) "Activo" else null
                    ) { onOpcion(OpcionPista.TEMPORIZADOR) },
                    TarjetaOpcion("Ecualizador", R.drawable.ic_equalizer) { onOpcion(OpcionPista.ECUALIZADOR) },
                    TarjetaOpcion("Velocidad y tono", R.drawable.ic_speed) { onOpcion(OpcionPista.VELOCIDAD) },
                    TarjetaOpcion(
                        if (AjustesAudio.volumenVisible) "Ocultar volumen" else "Mostrar volumen",
                        if (AjustesAudio.volumenVisible) R.drawable.ic_volume_off else R.drawable.ic_volume_up
                    ) { onOpcion(OpcionPista.VOLUMEN) }
                )
            )
        }
    }
}

// ---------- Diálogos ----------

@Composable
fun DialogoDetalles(cancion: Cancion?, info: InfoAudio?, duracionMs: Long, onCerrar: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCerrar,
        title = { Text("Detalles") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                FilaDetalle("Título", cancion?.titulo)
                FilaDetalle("Artista", cancion?.artista)
                FilaDetalle("Álbum", cancion?.album)
                FilaDetalle("Duración", if (duracionMs > 0) textoDuracion(duracionMs) else null)
                FilaDetalle("Formato", info?.formato)
                FilaDetalle("Profundidad", info?.bits?.let { "$it bits" })
                FilaDetalle("Frecuencia", info?.tasaHz?.let { textoKhz(it) })
                FilaDetalle("Calidad", info?.categoria?.insignia)
            }
        },
        confirmButton = { TextButton(onClick = onCerrar) { Text("Cerrar") } }
    )
}

@Composable
private fun FilaDetalle(etiqueta: String, valor: String?) {
    if (valor.isNullOrBlank()) return
    Column {
        Text(etiqueta, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(valor, style = MaterialTheme.typography.bodyLarge)
    }
}

// Temporizador de apagado: pausa la música cuando se acaba el tiempo
object Temporizador {
    var finEnMs by mutableStateOf<Long?>(null)
        private set
    private var trabajo: Job? = null
    private val alcance = CoroutineScope(Dispatchers.Main)

    fun programar(minutos: Int?, pausar: () -> Unit) {
        trabajo?.cancel()
        if (minutos == null) {
            finEnMs = null
            return
        }
        finEnMs = System.currentTimeMillis() + minutos * 60_000L
        trabajo = alcance.launch {
            delay(minutos * 60_000L)
            pausar()
            finEnMs = null
        }
    }
}

@Composable
fun DialogoTemporizador(acciones: AccionesReproductor, estado: EstadoReproductor, onCerrar: () -> Unit) {
    val context = LocalContext.current
    val fin = Temporizador.finEnMs
    val restante = fin?.let { ((it - System.currentTimeMillis()) / 60_000L).coerceAtLeast(0) + 1 }
    AlertDialog(
        onDismissRequest = onCerrar,
        title = { Text("Temporizador de apagado") },
        text = {
            Column {
                if (restante != null) {
                    Text(
                        "La música se pausará en unos $restante min",
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                }
                listOf(15, 30, 45, 60, 90).forEach { min ->
                    TextButton(onClick = {
                        Temporizador.programar(min) { if (estado.reproduciendo) acciones.pausar() }
                        Toast.makeText(context, "Se pausará en $min minutos", Toast.LENGTH_SHORT).show()
                        onCerrar()
                    }) { Text("$min minutos") }
                }
            }
        },
        confirmButton = {
            if (fin != null) {
                TextButton(onClick = {
                    Temporizador.programar(null) {}
                    onCerrar()
                }) { Text("Desactivar") }
            }
        },
        dismissButton = { TextButton(onClick = onCerrar) { Text("Cerrar") } }
    )
}

@Composable
fun DialogoVelocidadTono(estado: EstadoReproductor, acciones: AccionesReproductor, onCerrar: () -> Unit) {
    var velocidad by remember { mutableFloatStateOf(estado.velocidad) }
    var tono by remember { mutableFloatStateOf(estado.tono) }
    AlertDialog(
        onDismissRequest = onCerrar,
        title = { Text("Velocidad y tono") },
        text = {
            Column {
                Text("Velocidad: ${String.format(Locale.US, "%.2f", velocidad)}×")
                Slider(
                    value = velocidad,
                    onValueChange = { velocidad = it; acciones.fijarVelocidadTono(velocidad, tono) },
                    valueRange = 0.5f..2f
                )
                Spacer(Modifier.height(8.dp))
                Text("Tono: ${String.format(Locale.US, "%.2f", tono)}×")
                Slider(
                    value = tono,
                    onValueChange = { tono = it; acciones.fijarVelocidadTono(velocidad, tono) },
                    valueRange = 0.5f..2f
                )
            }
        },
        confirmButton = { TextButton(onClick = onCerrar) { Text("Listo") } },
        dismissButton = {
            TextButton(onClick = {
                velocidad = 1f
                tono = 1f
                acciones.fijarVelocidadTono(1f, 1f)
            }) { Text("Restablecer") }
        }
    )
}

// ---------- Acciones ----------

fun compartirArchivo(context: Context, cancion: Cancion) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "audio/*"
        putExtra(Intent.EXTRA_STREAM, cancion.uri)
        putExtra(Intent.EXTRA_TITLE, cancion.titulo)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, "Compartir \"${cancion.titulo}\""))
}

fun abrirEcualizador(context: Context) {
    val intent = Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL).apply {
        putExtra(AudioEffect.EXTRA_PACKAGE_NAME, context.packageName)
        putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    try {
        context.startActivity(intent)
    } catch (e: Exception) {
        Toast.makeText(context, "No encontré un ecualizador en el teléfono", Toast.LENGTH_SHORT).show()
    }
}
