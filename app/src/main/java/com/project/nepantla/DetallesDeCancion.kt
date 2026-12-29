package com.project.nepantla

import android.content.Context
import android.media.MediaMetadataRetriever
import android.provider.MediaStore
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// ---------- Detalles de la canción (Andrew, 28 dic 2026) ----------
//
// Por grupos y con la portada en galleta. Lo corto va de dos en dos. Lo que no se sabe no sale.

data class DatoDeCancion(val que: String, val valor: String, val abreAlbum: Boolean = false)
class GrupoDeDatos(val titulo: String, val filas: List<List<DatoDeCancion>>)

fun dato(que: String, valor: String?, abreAlbum: Boolean = false): DatoDeCancion? = valor?.trim()?.takeIf { it.isNotEmpty() }?.let { DatoDeCancion(que, it, abreAlbum) }

// Sin lo que falta: si de dos queda uno, ocupa todo el ancho; un grupo vacío no sale
fun grupoDeDatos(titulo: String, vararg filas: List<DatoDeCancion?>): GrupoDeDatos? =
    filas.map { it.filterNotNull() }.filter { it.isNotEmpty() }.takeIf { it.isNotEmpty() }?.let { GrupoDeDatos(titulo, it) }

private val MESES = listOf("ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sep", "oct", "nov", "dic")

// Android suele dar «20260807T000000.000Z» y Core «2026-08-07»: se lee «7 ago 2026». Lo que no sea una fecha entera se deja como está
fun fechaEnPalabras(crudo: String): String {
    val d = crudo.trim().substringBefore('T').replace("-", "")
    if (d.length != 8 || !d.all { it.isDigit() }) return crudo.trim()
    val mes = d.substring(4, 6).toInt()
    val dia = d.substring(6, 8).toInt()
    return if (mes in 1..12 && dia in 1..31) "$dia ${MESES[mes - 1]} ${d.take(4)}" else d.take(4)
}

private suspend fun leerDetalles(context: Context, cancion: Cancion, info: InfoAudio?, duracionMs: Long): List<GrupoDeDatos> = withContext(Dispatchers.IO) {
    var artistaAlbum = cancion.artistaAlbum
    var genero: String? = null
    var compositor: String? = null
    var fecha: String? = null
    // Los de un disco en un solo archivo son los de la hoja: los del archivo son de todo el disco
    var pista = cancion.pista.takeIf { it > 0 }?.toString()
    var disco = cancion.disco.takeIf { it > 0 }?.toString()
    var medio = cancion.medio
    var codec: String? = null
    var canales: String? = null
    var tasaDeBits: String? = null
    val mmr = MediaMetadataRetriever()
    var loAbreAndroid = false
    try {
        mmr.setDataSource(context, cancion.uri)
        loAbreAndroid = true
        fun meta(clave: Int) = try { mmr.extractMetadata(clave)?.trim()?.takeIf { it.isNotEmpty() } } catch (_: Exception) { null }
        artistaAlbum = meta(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST) ?: artistaAlbum
        genero = meta(MediaMetadataRetriever.METADATA_KEY_GENRE)
        compositor = meta(MediaMetadataRetriever.METADATA_KEY_COMPOSER)
        fecha = meta(MediaMetadataRetriever.METADATA_KEY_DATE) ?: meta(MediaMetadataRetriever.METADATA_KEY_YEAR)
        if (cancion.tramo == null) {
            pista = meta(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER)?.substringBefore('/') ?: pista
            disco = meta(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER)?.substringBefore('/') ?: disco
        }
        codec = meta(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)?.substringAfter('/')
        tasaDeBits = meta(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull()?.let { "${it / 1000} kbps" }
    } catch (_: Exception) {
    } finally {
        try { mmr.release() } catch (_: Exception) {}
    }
    // La ISO de un SACD, DSD, APE…: Android no sabe abrirlos, y lo que dicen lo lee Core
    if (!loAbreAndroid) MotorNepantla.metadatos(context, cancion.uri)?.let { m ->
        artistaAlbum = m.textoONulo("artista_album") ?: artistaAlbum
        genero = m.textoONulo("genero")
        fecha = m.textoONulo("anio")
        if (cancion.tramo == null) {
            pista = m.largoONulo("pista")?.toString() ?: pista
            disco = m.largoONulo("disco")?.toString() ?: disco
        }
        medio = m.textoONulo("medio") ?: medio
        codec = m.textoONulo("codec")
        canales = m.largoONulo("canales")?.let { when (it) { 1L -> "Mono"; 2L -> "Estéreo"; else -> "$it canales" } }
    }
    // Tamaño y ubicación, desde la biblioteca de Android
    var tamano: String? = null
    var ubicacion: String? = null
    try {
        context.contentResolver.query(cancion.uri, arrayOf(MediaStore.Audio.Media.SIZE, MediaStore.Audio.Media.DATA), null, null, null)?.use {
            if (it.moveToFirst()) {
                tamano = it.getLong(0).takeIf { b -> b > 0 }?.let { b -> String.format(Locale.US, "%.1f MB", b / 1_048_576.0) }
                ubicacion = it.getString(1)
            }
        }
    } catch (_: Exception) {
    }
    val ritmo = runCatching { perfilMusicalDe(context, cancion.id) }.getOrNull()?.let { p ->
        listOfNotNull(p.bpm?.valor?.let { "${textoBpm(it)} BPM" }, p.tonalidad?.valor?.let { tonalidadEnPalabras(it) }).joinToString(" · ")
    }
    val formato = info?.formato ?: codec
    val calidad = listOfNotNull(formato, info?.bits?.let { "$it-bit" }, info?.tasaHz?.let { textoKhz(it) }).joinToString(" · ")
    val enDisco = if (cancion.tramo == null) null else "El disco entero está en un solo archivo" + rutaLegible(cancion.ruta)?.let { ": ${it.substringAfterLast('/')}" }.orEmpty()
    listOfNotNull(
        grupoDeDatos(
            "Canción",
            listOf(dato("Título", cancion.titulo)),
            listOf(dato("Artista", cancion.artista), dato("Artista del álbum", artistaAlbum)),
            listOf(dato("Álbum", cancion.album, abreAlbum = true)),
            listOf(dato("Género", genero), dato("Ritmo y tono", ritmo)),
            listOf(dato("Compositor", compositor))
        ),
        grupoDeDatos(
            "Lanzamiento",
            listOf(dato("Fecha", fecha?.let(::fechaEnPalabras)), dato(if (disco == null) "Pista" else "Pista · disco $disco", pista) ?: dato("Disco", disco)),
            listOf(dato("Medio", medio))
        ),
        grupoDeDatos(
            "Archivo",
            listOf(dato("Calidad del audio", calidad)),
            listOf(dato("Códec", codec?.takeIf { !it.equals(formato, ignoreCase = true) }), dato("Tasa de bits", tasaDeBits)),
            listOf(dato("Tamaño", tamano), dato("Duración", duracionMs.takeIf { it > 0 }?.let { textoDuracion(it) })),
            listOf(dato("Canales", canales)),
            listOf(dato("Archivo", enDisco)),
            listOf(dato("Ubicación", ubicacion))
        )
    )
}

@Composable
fun HojaDetalles(cancion: Cancion?, info: InfoAudio?, duracionMs: Long, onAlbum: ((String) -> Unit)? = null, onCerrar: () -> Unit) {
    val context = LocalContext.current
    val c = MaterialTheme.colorScheme
    val irAlAlbum = LocalIrAlAlbum.current
    val grupos by produceState(emptyList<GrupoDeDatos>(), cancion?.id, info) { value = cancion?.let { leerDetalles(context, it, info, duracionMs) } ?: emptyList() }
    Solapa(onCerrar, completa = true) {
        Column(Modifier.padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 8.dp, end = 8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("Detalles", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    cancion?.let { Text("${it.titulo}\n${it.artista}", style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis) }
                }
                if (cancion != null) {
                    Spacer(Modifier.width(16.dp))
                    Caratula(cancion.titulo, 88.dp, 0.dp, forma = FormaGalleta7, id = cancion.id)
                }
            }
            grupos.forEach { g ->
                Text(g.titulo, Modifier.padding(start = 12.dp, top = 20.dp, bottom = 10.dp), style = MaterialTheme.typography.titleSmall, color = c.primary)
                FilasDeDatos(g.filas) { d -> if (d.abreAlbum && cancion != null) ({ onCerrar(); (onAlbum ?: irAlAlbum)(cancion.identidadAlbum) }) else null }
            }
        }
    }
}

// Un grupo de datos en celdas. También las usa la revisión de calidad
@Composable
fun FilasDeDatos(filas: List<List<DatoDeCancion>>, alTocar: (DatoDeCancion) -> (() -> Unit)? = { null }) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        filas.forEachIndexed { i, fila ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(3.dp)) {
                fila.forEachIndexed { j, d ->
                    CeldaDeDato(d, i == 0, i == filas.lastIndex, j == 0, j == fila.lastIndex, Modifier.weight(1f)) { alTocar(d) }
                }
            }
        }
    }
}

// Redondeada por fuera del grupo y casi recta por dentro
@Composable
private fun CeldaDeDato(d: DatoDeCancion, arriba: Boolean, abajo: Boolean, izquierda: Boolean, derecha: Boolean, modifier: Modifier, alTocar: () -> (() -> Unit)?) {
    val c = MaterialTheme.colorScheme
    val (fuera, dentro) = esquina(24) to esquina(4)
    val forma = RoundedCornerShape(
        topStart = if (arriba && izquierda) fuera else dentro, topEnd = if (arriba && derecha) fuera else dentro,
        bottomEnd = if (abajo && derecha) fuera else dentro, bottomStart = if (abajo && izquierda) fuera else dentro
    )
    val accion = alTocar()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.fillMaxHeight().heightIn(min = 68.dp).clip(forma).background(colorTarjeta())
            .then(if (accion != null) Modifier.clickable(onClickLabel = "Ir al álbum", onClick = accion) else Modifier).padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Column(Modifier.weight(1f)) {
            Text(d.valor, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
            Text(d.que, style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
        }
        if (accion != null) Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(20.dp), tint = c.onSurfaceVariant)
    }
}
