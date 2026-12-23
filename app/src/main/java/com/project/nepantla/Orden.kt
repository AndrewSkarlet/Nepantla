package com.project.nepantla

import android.content.Context
import android.provider.MediaStore
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

// ---------- Orden de las listas ----------

enum class GrupoOrden(val titulo: String) {
    CONTENIDO("Por contenido"),
    ACTIVIDAD("Por actividad"),
    ORGANIZACION("Por organización")
}

enum class CriterioOrden(val grupo: GrupoOrden, val titulo: String, val detalle: String, val necesitaExtras: Boolean = false) {
    TITULO(GrupoOrden.CONTENIDO, "Título", "A → Z"),
    ARTISTA(GrupoOrden.CONTENIDO, "Artista", "A → Z"),
    ALBUM(GrupoOrden.CONTENIDO, "Álbum", "A → Z"),
    DURACION(GrupoOrden.CONTENIDO, "Duración", "Menor → mayor"),
    PISTA(GrupoOrden.CONTENIDO, "Número de pista", "1 → 12"),
    ANIO(GrupoOrden.CONTENIDO, "Año de lanzamiento", "Antiguas → recientes", true),
    GENERO(GrupoOrden.CONTENIDO, "Género", "A → Z", true),
    COMPOSITOR(GrupoOrden.CONTENIDO, "Compositor", "A → Z", true),

    AGREGADA_RECIENTE(GrupoOrden.ACTIVIDAD, "Fecha añadida", "Más recientes primero"),
    AGREGADA_ANTIGUA(GrupoOrden.ACTIVIDAD, "Fecha añadida", "Más antiguas primero"),
    ULTIMA_REPRODUCCION(GrupoOrden.ACTIVIDAD, "Última reproducción", "Reproducidas recientemente"),
    MAS_REPRODUCIDAS(GrupoOrden.ACTIVIDAD, "Reproducciones", "Más reproducidas"),
    MENOS_REPRODUCIDAS(GrupoOrden.ACTIVIDAD, "Reproducciones", "Menos reproducidas"),
    MODIFICADA(GrupoOrden.ACTIVIDAD, "Fecha de modificación", "Últimos cambios", true),

    PERSONALIZADO(GrupoOrden.ORGANIZACION, "Orden personalizado", "Como tú las acomodes"),
    ORIGINAL_ALBUM(GrupoOrden.ORGANIZACION, "Orden original del álbum", "Por álbum y número de pista"),
    NOMBRE_ARCHIVO(GrupoOrden.ORGANIZACION, "Nombre del archivo", "A → Z", true),
    CARPETA(GrupoOrden.ORGANIZACION, "Carpeta de origen", "A → Z", true);

    companion object {
        fun deNombre(nombre: String?): CriterioOrden = entries.firstOrNull { it.name == nombre } ?: PERSONALIZADO
    }
}

// Lo que MediaStore sabe de una canción y no viaja en `Cancion`
data class ExtrasCancion(
    val anio: Int = 0,
    val genero: String? = null,
    val compositor: String? = null,
    val modificada: Long = 0,
    val archivo: String? = null,
    val carpeta: String? = null
)

private val cacheExtras = ConcurrentHashMap<Long, ExtrasCancion>()

// Lo que ya se leyó (sin consultar MediaStore): para decisiones rápidas fuera de una corrutina
internal fun extrasEnCache(ids: List<Long>): Map<Long, ExtrasCancion> =
    ids.mapNotNull { id -> cacheExtras[id]?.let { id to it } }.toMap()

suspend fun leerExtras(context: Context, ids: List<Long>): Map<Long, ExtrasCancion> = withContext(Dispatchers.IO) {
    val pendientes = ids.filter { !cacheExtras.containsKey(it) && !UrisCanciones.esPropia(it) }.distinct()
    pendientes.chunked(400).forEach { grupo ->
        val columnas = listOfNotNull(
            MediaStore.Audio.Media._ID, MediaStore.Audio.Media.YEAR, MediaStore.Audio.Media.COMPOSER,
            MediaStore.Audio.Media.DATE_MODIFIED, MediaStore.Audio.Media.DISPLAY_NAME, MediaStore.Audio.Media.DATA,
            "genre".takeIf { android.os.Build.VERSION.SDK_INT >= 30 }
        ).toTypedArray()
        runCatching {
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, columnas,
                "${MediaStore.Audio.Media._ID} IN (${grupo.joinToString(",")})", null, null
            )?.use { c ->
                val iId = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val iAnio = c.getColumnIndex(MediaStore.Audio.Media.YEAR)
                val iComp = c.getColumnIndex(MediaStore.Audio.Media.COMPOSER)
                val iMod = c.getColumnIndex(MediaStore.Audio.Media.DATE_MODIFIED)
                val iNom = c.getColumnIndex(MediaStore.Audio.Media.DISPLAY_NAME)
                val iRuta = c.getColumnIndex(MediaStore.Audio.Media.DATA)
                val iGen = c.getColumnIndex("genre")
                fun texto(i: Int) = if (i >= 0) c.getString(i)?.takeIf { it.isNotBlank() && it != "<unknown>" } else null
                while (c.moveToNext()) {
                    val ruta = texto(iRuta)
                    cacheExtras[c.getLong(iId)] = ExtrasCancion(
                        anio = if (iAnio >= 0) c.getInt(iAnio) else 0,
                        genero = texto(iGen),
                        compositor = texto(iComp),
                        modificada = if (iMod >= 0) c.getLong(iMod) else 0,
                        archivo = texto(iNom),
                        carpeta = ruta?.substringBeforeLast('/')
                    )
                }
            }
        }
    }
    ids.mapNotNull { id -> cacheExtras[id]?.let { id to it } }.toMap()
}

// Datos mínimos para ordenar (así la lógica se prueba sin Android)
data class FilaOrden(
    val id: Long, val titulo: String, val artista: String, val album: String, val artistaAlbum: String,
    val duracionMs: Long, val pista: Int, val agregada: Long, val extras: ExtrasCancion? = null,
    val disco: Int = 0 // 0 = no se sabe
)

// Sin número de disco cuenta como el primero: en un álbum de varios es lo que suele faltar
fun discoParaOrdenar(disco: Int): Int = disco.coerceAtLeast(1)

// Las pistas de un álbum: por disco y número (sin número, al final de su disco)
fun ordenarPistasDeAlbum(pistas: List<Cancion>): List<Cancion> = pistas.sortedWith(
    compareBy<Cancion> { discoParaOrdenar(it.disco) }.thenBy { if (it.pista > 0) it.pista else Int.MAX_VALUE }.thenBy { it.titulo.lowercase() }
)

fun ordenarFilas(filas: List<FilaOrden>, criterio: CriterioOrden, veces: Map<Long, Int>, recientes: List<Long>): List<FilaOrden> {
    val ci = String.CASE_INSENSITIVE_ORDER
    val titulo = Comparator<FilaOrden> { a, b -> ci.compare(a.titulo, b.titulo) }
    // Los que no tienen el dato (0, sin texto) van al final
    fun texto(sel: (FilaOrden) -> String?) = Comparator<FilaOrden> { a, b ->
        val x = sel(a); val y = sel(b)
        when {
            x == null && y == null -> 0
            x == null -> 1
            y == null -> -1
            else -> ci.compare(x, y)
        }
    }
    fun numero(sel: (FilaOrden) -> Long) = Comparator<FilaOrden> { a, b ->
        val x = sel(a); val y = sel(b)
        when {
            x <= 0 && y <= 0 -> 0
            x <= 0 -> 1
            y <= 0 -> -1
            else -> x.compareTo(y)
        }
    }
    val disco = compareBy<FilaOrden> { discoParaOrdenar(it.disco) }
    val comparador: Comparator<FilaOrden> = when (criterio) {
        CriterioOrden.PERSONALIZADO -> return filas
        CriterioOrden.TITULO -> titulo
        CriterioOrden.ARTISTA -> texto { it.artista }.then(titulo)
        CriterioOrden.ALBUM -> texto { it.album }.then(disco).then(numero { it.pista.toLong() }).then(titulo)
        CriterioOrden.DURACION -> compareBy<FilaOrden> { it.duracionMs }.then(titulo)
        CriterioOrden.PISTA -> numero { it.pista.toLong() }.then(texto { it.album }).then(titulo)
        CriterioOrden.ANIO -> numero { (it.extras?.anio ?: 0).toLong() }.then(titulo)
        CriterioOrden.GENERO -> texto { it.extras?.genero }.then(titulo)
        CriterioOrden.COMPOSITOR -> texto { it.extras?.compositor }.then(titulo)
        CriterioOrden.AGREGADA_RECIENTE -> compareByDescending<FilaOrden> { it.agregada }.then(titulo)
        CriterioOrden.AGREGADA_ANTIGUA -> compareBy<FilaOrden> { it.agregada }.then(titulo)
        CriterioOrden.ULTIMA_REPRODUCCION -> compareBy<FilaOrden> { recientes.indexOf(it.id).let { i -> if (i < 0) Int.MAX_VALUE else i } }.then(titulo)
        CriterioOrden.MAS_REPRODUCIDAS -> compareByDescending<FilaOrden> { veces[it.id] ?: 0 }.then(titulo)
        CriterioOrden.MENOS_REPRODUCIDAS -> compareBy<FilaOrden> { veces[it.id] ?: 0 }.then(titulo)
        CriterioOrden.MODIFICADA -> compareByDescending<FilaOrden> { it.extras?.modificada ?: 0L }.then(titulo)
        CriterioOrden.ORIGINAL_ALBUM -> texto { it.album }.then(texto { it.artistaAlbum }).then(disco).then(numero { it.pista.toLong() }).then(titulo)
        CriterioOrden.NOMBRE_ARCHIVO -> texto { it.extras?.archivo }.then(titulo)
        CriterioOrden.CARPETA -> texto { it.extras?.carpeta }.then(texto { it.extras?.archivo }).then(titulo)
    }
    return filas.sortedWith(comparador)
}

fun ordenarCanciones(
    canciones: List<Cancion>, criterio: CriterioOrden, extras: Map<Long, ExtrasCancion>,
    veces: Map<Long, Int>, recientes: List<Long>
): List<Cancion> {
    if (criterio == CriterioOrden.PERSONALIZADO) return canciones
    val porId = canciones.associateBy { it.id }
    val filas = canciones.map {
        FilaOrden(it.id, it.titulo, it.artista, it.album, it.artistaAlbum ?: it.artista, it.duracionMs, it.pista, it.fechaAgregada, extras[it.id], it.disco)
    }
    return ordenarFilas(filas, criterio, veces, recientes).mapNotNull { porId[it.id] }
}

// ---------- Hoja para elegir el orden ----------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HojaOrdenLista(actual: CriterioOrden, subtitulo: String?, onElegir: (CriterioOrden) -> Unit, onCerrar: () -> Unit) {
    Solapa(onCerrar, completa = true) {
        Column(
            Modifier.padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 20.dp)
        ) {
            TituloHoja("Ordenar canciones", subtitulo)
            GrupoOrden.entries.forEach { grupo ->
                val criterios = CriterioOrden.entries.filter { it.grupo == grupo }
                Text(
                    grupo.titulo, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 8.dp, top = 12.dp, bottom = 8.dp)
                )
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    criterios.forEachIndexed { i, c ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(formaEnGrupo(i, criterios.size))
                                .background(colorTarjeta())
                                .clickable { onElegir(c); onCerrar() }
                                .padding(horizontal = 18.dp, vertical = 14.dp)
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(c.titulo, style = MaterialTheme.typography.bodyLarge, fontWeight = if (c == actual) FontWeight.Bold else FontWeight.Normal)
                                Text(c.detalle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (c == actual) Icon(painterResource(R.drawable.ic_check), "Elegido", tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
    }
}
