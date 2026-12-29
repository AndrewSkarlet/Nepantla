package com.project.nepantla

import kotlinx.coroutines.async
import android.content.ContentUris
import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.LruCache
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import android.util.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

// Una canción de la biblioteca
data class Cancion(
    val id: Long,
    val titulo: String,
    val artista: String,
    val album: String,
    val fechaAgregada: Long, // Segundos desde 1970; sirve para "Agregadas recientemente"
    val uri: Uri,
    val duracionMs: Long = 0L,
    val pista: Int = 0,       // Número de pista dentro del álbum (0 = sin número)
    val albumId: Long = 0L,   // ALBUM_ID de MediaStore (≤ 0 = no se sabe); ver IdentidadAlbum.kt
    val artistaAlbum: String? = null,
    // 0.27.0: 0 = no se sabe (en un álbum de un disco, lo normal)
    val disco: Int = 0,
    val tipoLanzamiento: String? = null, // RELEASETYPE del archivo: «album; live»
    val medio: String? = null,           // MEDIA: «CD»
    // Dónde está el archivo: «/storage/…». En una carpeta elegida, el id del documento («primary:Music/a.ape»); ver rutaDeArchivo
    val ruta: String? = null,
    // 0.30.0: solo ese trozo del archivo (una pista de una hoja .cue)
    val tramo: TramoCue? = null
)

// Tiempo transcurrido que se muestra. Sin duración (un WebM escrito de corrido no la dice) la barra no
// puede avanzar, pero el tiempo sí.
internal fun tiempoTranscurrido(duracionMs: Long, fraccion: Float, posicionMs: Long): Long =
    if (duracionMs > 0) (duracionMs * fraccion).toLong() else posicionMs.coerceAtLeast(0)

// Lo que la interfaz necesita saber del reproductor.
// MainActivity lo mantiene actualizado escuchando al servicio.
class EstadoReproductor {
    var titulo by mutableStateOf<String?>(null)
    var artista by mutableStateOf<String?>(null)
    var reproduciendo by mutableStateOf(false)
    var idActual by mutableStateOf<Long?>(null) // Canción que suena
    // Canción de la que se lee la portada del reproductor: dentro de un mismo álbum se
    // conserva la que ya está en pantalla (no se recarga al cambiar de pista)
    var idPortada by mutableStateOf<Long?>(null)
    var claveAlbum by mutableStateOf<String?>(null) // Identidad del álbum que suena
    var progreso by mutableStateOf(0f)          // De 0 a 1
    var duracionMs by mutableStateOf(0L)        // Duración de la canción actual
    var posicionMs by mutableStateOf(0L)        // Posición (solo se usa si no se sabe la duración)
    var aleatorio by mutableStateOf(false)      // Reproducción mixta activa
    var repeticion by mutableStateOf(ModoRepeticion.HASTA_EL_FINAL)
    var velocidad by mutableStateOf(1f)
    var tono by mutableStateOf(1f)
    var cola by mutableStateOf<List<Long>>(emptyList()) // Ids de la fila de reproducción, en orden
    var indiceCola by mutableStateOf(0)                 // Posición de la canción actual en la fila
    var bloqueadas by mutableStateOf(0)                 // Cuántas de las siguientes tienen candado (0 = abierto)
    var infinita by mutableStateOf(false)               // ∞: al acabarse la fila, sigue con canciones parecidas
    var enOtroTelefono by mutableStateOf(false) // Se controla otro teléfono: la música no suena en este
    var volumenRemoto by mutableStateOf<VolumenRemoto?>(null) // El del teléfono que se controla, o el del DAC en USB exclusivo; null = el de Android
}

// Reducción en potencias de 2 que usa decodificarIncrustada(): la mayor que deja ambos
// lados en al menos `tamano` px (el resultado puede llegar a casi el doble de lo pedido).
// OJO (M1): esta misma decodificación (cubeta 512, o la de 1024 si ya está en memoria) es
// la ENTRADA del análisis de color (colorDePortada: Palette y HCT a 112×112). Cambiarla
// cambia los colores del tema. Una optimización M1 debe dejar intacta esta ruta para el
// color (o darle su propia decodificación idéntica). Pruebas: MuestraPortadaTest.
internal fun muestraSinBajarDe(ancho: Int, alto: Int, tamano: Int): Int {
    var muestra = 1
    while (ancho / (muestra * 2) >= tamano && alto / (muestra * 2) >= tamano) muestra *= 2
    return muestra
}

// Carga las portadas incrustadas en los archivos, con memoria temporal
// para no leerlas otra vez cada que aparecen en pantalla.
object Caratulas {
    // Tamaños fijos (px) en los que se guardan las portadas. Cada vista pide el que
    // cubre su tamaño real en pantalla: una miniatura de lista no gasta como una
    // portada grande, y una portada grande ya no se estira (pixelada).
    private val cubetas = intArrayOf(144, 256, 512, 1024)

    // Máximo 3 portadas leyéndose a la vez: al hacer scroll rápido ya no se lanzan
    // decenas de lecturas en paralelo (eso causaba tirones y podía agotar la memoria)
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val lector = Dispatchers.IO.limitedParallelism(3)
    fun cubeta(px: Int): Int = cubetas.firstOrNull { it >= px } ?: cubetas.last()

    // Memoria limitada por peso real (1/8 de la memoria de la app), no por cantidad
    private val cache = object : LruCache<String, ImageBitmap>(
        (Runtime.getRuntime().maxMemory() / 1024 / 8).toInt()
    ) {
        override fun sizeOf(key: String, value: ImageBitmap): Int =
            (value.asAndroidBitmap().allocationByteCount / 1024).coerceAtLeast(1)
    }
    private val sinCaratula = java.util.Collections.synchronizedSet(mutableSetOf<Long>())

    // Al buscar cambios: la portada se pudo poner después en la carpeta
    fun olvidarLasQueFaltan() = sinCaratula.clear()

    // Sube cuando una canción que no tenía portada ya la tiene (FichasInternet): lo que está a la vista la vuelve a pedir
    var version by androidx.compose.runtime.mutableIntStateOf(0)
        private set
    fun portadasNuevas() {
        sinCaratula.clear()
        olvidarSemillas(todas = false)
        version++
    }

    // Se borraron las bajadas de internet, o se apagó esa opción
    fun olvidarTodo() {
        cache.evictAll(); cacheMini.evictAll(); cacheGrande.evictAll()
        sinCaratula.clear()
        olvidarSemillas(todas = true)
        version++
    }

    // Lee de antemano las portadas que se verán primero (p. ej. al volver arriba de una
    // lista larga). Con tope de tiempo: nunca retrasa mucho lo que el usuario pidió.
    suspend fun precargar(context: Context, ids: List<Long>, tamano: Int = 256) {
        kotlinx.coroutines.withTimeoutOrNull(900) {
            kotlinx.coroutines.coroutineScope {
                ids.map { id -> async { cargar(context, id, tamano) } }.forEach { it.await() }
            }
        }
    }

    // La mejor versión ya en memoria que alcance para ese tamaño (o null)
    fun enMemoria(id: Long, tamano: Int): ImageBitmap? {
        val minima = cubeta(tamano)
        return cubetas.filter { it >= minima }.firstNotNullOfOrNull { cache.get("$id:$it") }
    }

    suspend fun cargar(context: Context, id: Long, tamano: Int = 320): ImageBitmap? =
        withContext(lector) {
            val c = cubeta(tamano)
            enMemoria(id, c)?.let {
                if (BuildConfig.DEBUG) DiagnosticoPortadas.acierto(DiagnosticoPortadas.VIA_CARGAR, c)
                return@withContext it
            }
            if (id in sinCaratula) {
                if (BuildConfig.DEBUG) DiagnosticoPortadas.consultaSinCaratula(DiagnosticoPortadas.VIA_CARGAR)
                return@withContext null
            }
            if (BuildConfig.DEBUG) DiagnosticoPortadas.fallo(DiagnosticoPortadas.VIA_CARGAR, c)
            val imagen = leer(context, id, c, DiagnosticoPortadas.VIA_CARGAR)
            if (imagen != null) cache.put("$id:$c", imagen)
            // La de otro teléfono pudo no llegar: que se vuelva a pedir
            else if (!com.project.nepantla.red.PortadasRemotas.conoce(id)) sinCaratula.add(id)
            imagen
        }

    // Decodifica la carátula incrustada reduciéndola en potencias de 2 solo mientras
    // siga siendo al menos del tamaño pedido (nunca más chica que lo que se ve)
    private fun decodificarIncrustada(
        context: Context, uri: android.net.Uri, tamano: Int,
        m: DiagnosticoPortadas.Medicion? = null // Solo en depuración (P0): no cambia nada
    ): android.graphics.Bitmap? {
        val mmr = MediaMetadataRetriever()
        return try {
            val tArchivo = if (BuildConfig.DEBUG && m != null) m.ahora() else 0L
            mmr.setDataSource(context, uri)
            val incrustada = mmr.embeddedPicture
            if (BuildConfig.DEBUG && m != null) {
                m.archivoLeido(incrustada)
                m.msArchivo = m.ms(tArchivo)
            }
            val bytes = incrustada ?: return null
            val limites = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, limites)
            val muestra = muestraSinBajarDe(limites.outWidth, limites.outHeight, tamano)
            val tDecodificacion = if (BuildConfig.DEBUG && m != null) m.ahora() else 0L
            val resultado = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = muestra })
            if (BuildConfig.DEBUG && m != null) {
                m.original = "${limites.outWidth}x${limites.outHeight}"
                m.muestra = muestra
                m.msDecodificacion = m.ms(tDecodificacion)
                if (resultado != null) m.fuente = "incrustada"
            }
            resultado
        } catch (e: Exception) {
            null
        } finally {
            try { mmr.release() } catch (_: Exception) {}
        }
    }

    // Versión diminuta (80 px) para fondos desenfocados: gasta muy poca memoria y
    // el blur por GPU trabaja sobre poquitos píxeles (60/120 fps estables)
    private val cacheMini = LruCache<Long, ImageBitmap>(60)
    suspend fun cargarMiniatura(context: Context, id: Long): ImageBitmap? =
        withContext(Dispatchers.IO) {
            cacheMini.get(id)?.let {
                if (BuildConfig.DEBUG) DiagnosticoPortadas.acierto(DiagnosticoPortadas.VIA_MINI, 80)
                return@withContext it
            }
            if (id in sinCaratula) {
                if (BuildConfig.DEBUG) DiagnosticoPortadas.consultaSinCaratula(DiagnosticoPortadas.VIA_MINI)
                return@withContext null
            }
            if (BuildConfig.DEBUG) DiagnosticoPortadas.fallo(DiagnosticoPortadas.VIA_MINI, 80)
            val imagen = leer(context, id, 80, DiagnosticoPortadas.VIA_MINI)
            if (imagen != null) cacheMini.put(id, imagen)
            imagen
        }

    // Versión grande para la portada de borde a borde del reproductor (pocas en memoria)
    private val cacheGrande = LruCache<Long, ImageBitmap>(3)
    suspend fun cargarGrande(context: Context, id: Long): ImageBitmap? =
        withContext(Dispatchers.IO) {
            cacheGrande.get(id)?.let {
                if (BuildConfig.DEBUG) DiagnosticoPortadas.acierto(DiagnosticoPortadas.VIA_GRANDE, 1440)
                return@withContext it
            }
            if (id in sinCaratula) {
                if (BuildConfig.DEBUG) DiagnosticoPortadas.consultaSinCaratula(DiagnosticoPortadas.VIA_GRANDE)
                return@withContext null
            }
            if (BuildConfig.DEBUG) DiagnosticoPortadas.fallo(DiagnosticoPortadas.VIA_GRANDE, 1440)
            // Resolución original (solo se reduce si pasa de ~1440 px, para no gastar de más)
            val imagen = leer(context, id, 1440, DiagnosticoPortadas.VIA_GRANDE)
            if (imagen != null) cacheGrande.put(id, imagen)
            imagen
        }

    // `via`: por dónde se pidió (solo para la instrumentación de depuración, P0)
    private fun leer(context: Context, id: Long, tamano: Int, via: String): ImageBitmap? {
        val m = if (BuildConfig.DEBUG) DiagnosticoPortadas.empezar(via, id, tamano) else null
        val imagen = leer(context, id, tamano, m)
        if (BuildConfig.DEBUG && m != null) {
            val b = imagen?.asAndroidBitmap()
            DiagnosticoPortadas.terminar(m, b?.width, b?.height, b?.allocationByteCount)
        }
        // Al final: la suya siempre gana. La de otro teléfono pudo no llegar todavía, y esa se espera
        return imagen ?: if (com.project.nepantla.red.PortadasRemotas.conoce(id)) null else FichasInternet.portada(context, id, tamano)?.asImageBitmap()
    }

    private fun leer(context: Context, pedido: Long, tamano: Int, m: DiagnosticoPortadas.Medicion?): ImageBitmap? {
        val id = UrisCanciones.archivoDe(pedido)
        // Archivos fuera de MediaStore (APE, WavPack, DSD…): la portada la lee Core; si el
        // archivo no trae, la de su carpeta (bloque 7, punto 8)
        if (UrisCanciones.esPropia(id)) {
            // Una canción que solo está en el teléfono que se controla
            com.project.nepantla.red.PortadasRemotas.leer(id, tamano)?.let { return if (it.isEmpty()) null else bitmapDeBytes(it, tamano)?.asImageBitmap() }
            val uri = UrisCanciones.de(id)
            return primeraPortada(CarpetasMusica.portadaDeCarpeta(context), { portadaDeCarpeta(context, id, uri, tamano) }) { portadaDeCore(context, uri, tamano) }?.asImageBitmap()
        }
        val uri = UrisCanciones.de(id)
        // Si ninguna de las dos está, la otra
        return primeraPortada(CarpetasMusica.portadaDeCarpeta(context), { portadaDeCarpeta(context, id, uri, tamano) }) { portadaDelArchivo(context, uri, tamano, m) }?.asImageBitmap()
    }

    // La de una canción de MediaStore, sin mirar su carpeta
    private fun portadaDelArchivo(context: Context, uri: android.net.Uri, tamano: Int, m: DiagnosticoPortadas.Medicion?): android.graphics.Bitmap? {
        // Tamaños grandes: la carátula incrustada en el archivo, a su resolución real.
        // (La miniatura de Android suele venir limitada a ~512 px y se veía pixelada)
        if (tamano >= 512) decodificarIncrustada(context, uri, tamano, m)?.let { return it }
        return try {
            if (Build.VERSION.SDK_INT >= 29) {
                val tMiniatura = if (BuildConfig.DEBUG && m != null) { m.miniaturaPedida(); m.ahora() } else 0L
                context.contentResolver.loadThumbnail(uri, Size(tamano, tamano), null).also {
                    if (BuildConfig.DEBUG && m != null) {
                        m.msMiniatura = m.ms(tMiniatura)
                        m.fuente = "miniatura"
                    }
                }
            } else {
                val mmr = MediaMetadataRetriever()
                try {
                    mmr.setDataSource(context, uri)
                    mmr.embeddedPicture.also { if (BuildConfig.DEBUG && m != null) { m.archivoLeido(it); if (it != null) m.fuente = "incrustada" } }?.let {
                        val opciones = BitmapFactory.Options().apply {
                            inSampleSize = if (tamano <= 120) 8 else 1
                        }
                        BitmapFactory.decodeByteArray(it, 0, it.size, opciones)
                    }
                } finally {
                    mmr.release()
                }
            }
        } catch (e: Exception) {
            null
        }
    }

    // Bytes de Core → bitmap reducido en potencias de 2 sin bajar del tamaño pedido
    private fun portadaDeCore(context: Context, uri: android.net.Uri, tamano: Int): android.graphics.Bitmap? =
        MotorNepantla.portada(context, uri)?.let { bitmapDeBytes(it, tamano) }

    // cover.jpg / folder.jpg… de la carpeta de la canción
    private fun portadaDeCarpeta(context: Context, id: Long, uri: android.net.Uri, tamano: Int): android.graphics.Bitmap? =
        PortadaCarpeta.leer(context, id, uri)?.let { bitmapDeBytes(it, tamano) }

    private fun bitmapDeBytes(bytes: ByteArray, tamano: Int): android.graphics.Bitmap? {
        val limites = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, limites)
        if (limites.outWidth <= 0 || limites.outHeight <= 0) return null
        val opciones = BitmapFactory.Options().apply { inSampleSize = muestraSinBajarDe(limites.outWidth, limites.outHeight, tamano) }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opciones)
    }

    // Solo en depuración (P0): ocupación de las tres cachés para los resúmenes
    init {
        if (BuildConfig.DEBUG) {
            DiagnosticoPortadas.estadoCaches = {
                fun bytes(c: LruCache<*, ImageBitmap>) = c.snapshot().values.sumOf { it.asAndroidBitmap().allocationByteCount.toLong() }
                "principal_kb=${cache.size()}/${cache.maxSize()} principal_entradas=${cache.snapshot().size} " +
                    "mini_entradas=${cacheMini.size()}/${cacheMini.maxSize()} mini_bytes=${bytes(cacheMini)} " +
                    "grande_entradas=${cacheGrande.size()}/${cacheGrande.maxSize()} grande_bytes=${bytes(cacheGrande)} " +
                    "sin_caratula=${sinCaratula.size}"
            }
        }
    }
}

// Las órdenes que la interfaz le puede dar al reproductor.
// 0.16.0 #4A: reproducir, mezclar, reproducir siguiente y agregar a la fila llevan la playlist de
// origen (`playlist`, su clave; null = no viene de una playlist). Las vistas de una playlist usan
// `desdePlaylist(clave)`: cada canción que encolan dice que vino de esa playlist (para su EQ).
class AccionesReproductor(
    private val reproducirDesde: (lista: List<Cancion>, indice: Int, playlist: String?) -> Unit,
    private val mezclarDesde: (lista: List<Cancion>, playlist: String?) -> Unit,
    val alternar: () -> Unit,   // Play / pausa
    val siguiente: () -> Unit,
    val anterior: () -> Unit,
    val buscar: (fraccion: Float) -> Unit,   // Mover a un punto de la canción (0..1)
    private val reproducirSiguienteDesde: (lista: List<Cancion>, playlist: String?) -> Unit, // Justo después de la actual
    private val agregarAFilaDesde: (lista: List<Cancion>, playlist: String?) -> Unit,        // Al final de la cola
    val cerrar: () -> Unit,                                  // Detiene y vacía la cola
    val alternarAleatorio: () -> Unit,
    val cambiarRepeticion: (ModoRepeticion) -> Unit,
    val pausar: () -> Unit,
    val saltarA: (indice: Int) -> Unit,                      // Reproducir un elemento de la fila
    val moverEnCola: (desde: Int, hasta: Int) -> Unit,
    // La playlist desde la que actúa esta vista (null = no es una playlist)
    val playlist: String? = null,
    // Desde un punto de la canción (0.27.0: la línea de una letra)
    private val reproducirEnDesde: (lista: List<Cancion>, indice: Int, ms: Long, playlist: String?) -> Unit =
        { lista, indice, _, p -> reproducirDesde(lista, indice, p) },
    val alternarCandado: () -> Unit = {},                    // Bloquear o soltar las siguientes de la fila
    val alternarInfinita: () -> Unit = {},
    private val bloqueadas: () -> Int = { 0 }
) {
    fun reproducir(lista: List<Cancion>, indice: Int) = reproducirDesde(lista, indice, playlist)
    fun reproducir(lista: List<Cancion>, indice: Int, desdeMs: Long) = reproducirEnDesde(lista, indice, desdeMs, playlist)
    fun mezclar(lista: List<Cancion>) = mezclarDesde(lista, playlist)
    fun reproducirSiguiente(lista: List<Cancion>) = reproducirSiguienteDesde(lista, playlist)
    fun agregarAFila(lista: List<Cancion>) = agregarAFilaDesde(lista, playlist)
    fun avisoDeSiguiente(varias: Boolean): String = avisoDeSiguiente(varias, bloqueadas())

    // Las mismas acciones, con lo que encolen marcado como venido de la playlist `clave`
    fun desdePlaylist(clave: String?): AccionesReproductor = if (clave == playlist) this else AccionesReproductor(
        reproducirDesde, mezclarDesde, alternar, siguiente, anterior, buscar, reproducirSiguienteDesde, agregarAFilaDesde,
        cerrar, alternarAleatorio, cambiarRepeticion, pausar, saltarA, moverEnCola, clave, reproducirEnDesde, alternarCandado, alternarInfinita, bloqueadas
    )
}

private fun limpiar(texto: String?, porDefecto: String): String =
    texto?.takeIf { it.isNotBlank() && it != "<unknown>" } ?: porDefecto

// Cola guardada (0.14.0 #4): las canciones de MediaStore con esos ids (en tandas de «_id IN (…)»),
// sin filtrar música ni audiolibros: se restaura lo que estaba en la cola. null = alguna consulta
// falló (sin permiso o almacenamiento no disponible). Bloqueante (IO).
fun leerPorIds(context: Context, ids: List<Long>): Map<Long, Cancion>? {
    val encontradas = HashMap<Long, Cancion>()
    for (tanda in enTandas(ids.distinct())) {
        val filtro = "${MediaStore.Audio.Media._ID} IN (${tanda.joinToString(",")})"
        val leidas = escanear(context, filtro) ?: return null
        leidas.forEach { encontradas[it.id] = it }
    }
    return encontradas
}

// El MediaItem de una canción: lo usan la app (al armar la cola) y el servicio (al restaurarla).
// La duración viaja en los metadatos para mostrar la posición antes de que suene.
// `playlist` (0.16.0 #4A): la clave de la playlist desde la que se eligió (para su EQ), ORIGEN_CANCIONES o null.
fun mediaItemDe(cancion: Cancion, playlist: String? = null): MediaItem =
    MediaItem.Builder()
        .setMediaId(cancion.id.toString())
        .setUri(cancion.uri)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(cancion.titulo)
                .setArtist(cancion.artista)
                .setAlbumTitle(cancion.album)
                .setAlbumArtist(cancion.artistaAlbum)
                // Identidad del álbum (ALBUM_ID): decide si la portada se conserva
                .setExtras(android.os.Bundle().apply {
                    putString(EXTRA_ALBUM, cancion.identidadAlbum)
                    putInt(EXTRA_PISTA, lugarEnDisco(cancion.disco, cancion.pista))
                    if (playlist == ORIGEN_CANCIONES) putBoolean(EXTRA_DE_CANCIONES, true) else playlist?.let { putString(EXTRA_PLAYLIST, it) }
                    cancion.tramo?.let { putString(EXTRA_TRAMO, it.texto()) }
                })
                // La portada la carga CargadorPortadas (notificación y pantalla de bloqueo)
                .setArtworkUri(CargadorPortadas.uriDe(cancion.id))
                .setDurationMs(cancion.duracionMs.takeIf { it > 0 })
                .build()
        )
        .build()

// La playlist de origen de un elemento de la cola (0.16.0 #4A); null = no viene de una playlist
val MediaItem.playlistOrigen: String?
    get() = mediaMetadata.extras?.getString(EXTRA_PLAYLIST)

// El mismo elemento con otra playlist de origen (null = ya no viene de una playlist): al renombrar
// o borrar la playlist (0.16.0 #4D)
fun conPlaylistOrigen(item: MediaItem, playlist: String?): MediaItem {
    val extras = android.os.Bundle(item.mediaMetadata.extras ?: android.os.Bundle()).apply {
        if (playlist == null) remove(EXTRA_PLAYLIST) else putString(EXTRA_PLAYLIST, playlist)
    }
    return item.buildUpon().setMediaMetadata(item.mediaMetadata.buildUpon().setExtras(extras).build()).build()
}

// "album_artist" existe en MediaStore desde siempre, aunque la constante pública es de Android 11
internal const val COLUMNA_ARTISTA_ALBUM = "album_artist"

// null = la consulta falló también sin la columna del artista del álbum
private fun escanear(context: Context, filtro: String): List<Cancion>? =
    // Si algún Android viejo no tiene la columna del artista del álbum, se lee sin ella
    escanear(context, filtro, conArtistaAlbum = true) ?: escanear(context, filtro, conArtistaAlbum = false)

// null = la consulta falló (sin permiso o columna inexistente)
private fun escanear(context: Context, filtro: String, conArtistaAlbum: Boolean): List<Cancion>? {
    val lista = mutableListOf<Cancion>()
    val coleccion = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
    val columnas = listOfNotNull(
        MediaStore.Audio.Media._ID,
        MediaStore.Audio.Media.TITLE,
        MediaStore.Audio.Media.ARTIST,
        MediaStore.Audio.Media.ALBUM,
        MediaStore.Audio.Media.DATE_ADDED,
        MediaStore.Audio.Media.DURATION,
        MediaStore.Audio.Media.TRACK,
        MediaStore.Audio.Media.ALBUM_ID,
        COLUMNA_ARTISTA_ALBUM.takeIf { conArtistaAlbum }
    ).toTypedArray()

    try {
        context.contentResolver.query(
            coleccion,
            columnas,
            filtro,
            null,
            "${MediaStore.Audio.Media.TITLE} ASC"
        )?.use { cursor ->
            val colId = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val colTitulo = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val colArtista = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val colAlbum = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
            val colFecha = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
            val colDuracion = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            val colPista = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TRACK)
            val colAlbumId = cursor.getColumnIndex(MediaStore.Audio.Media.ALBUM_ID)
            val colArtistaAlbum = cursor.getColumnIndex(COLUMNA_ARTISTA_ALBUM)

            while (cursor.moveToNext()) {
                val id = cursor.getLong(colId)
                lista += Cancion(
                    id = id,
                    titulo = limpiar(cursor.getString(colTitulo), "Sin título"),
                    artista = limpiar(cursor.getString(colArtista), "Artista desconocido"),
                    album = limpiar(cursor.getString(colAlbum), "Álbum desconocido"),
                    fechaAgregada = cursor.getLong(colFecha),
                    uri = ContentUris.withAppendedId(coleccion, id),
                    duracionMs = cursor.getLong(colDuracion),
                    // Android guarda disco*1000 + pista (ej. 1003 = disco 1, pista 3)
                    pista = cursor.getInt(colPista) % 1000,
                    disco = cursor.getInt(colPista) / 1000,
                    albumId = if (colAlbumId >= 0 && !cursor.isNull(colAlbumId)) cursor.getLong(colAlbumId) else 0L,
                    artistaAlbum = if (colArtistaAlbum >= 0) cursor.getString(colArtistaAlbum)?.takeIf { it.isNotBlank() && it != "<unknown>" } else null
                )
            }
        }
    } catch (e: Exception) {
        // Sin permiso o columna no disponible
        return null
    }
    return lista
}
