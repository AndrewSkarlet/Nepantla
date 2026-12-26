package com.project.nepantla

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.project.nepantla.artistas.Artista
import com.project.nepantla.artistas.BibliotecaArtistas
import com.project.nepantla.artistas.fichas.BuscadorFichas
import com.project.nepantla.artistas.fichas.CodecFicha
import com.project.nepantla.artistas.fichas.Ficha
import com.project.nepantla.artistas.fichas.RedFichasHttp
import com.project.nepantla.artistas.fichas.ResultadoFicha
import com.project.nepantla.artistas.fichas.TipoFicha
import com.project.nepantla.artistas.fichas.claveFichaAlbum
import com.project.nepantla.artistas.fichas.hayQueConsultar
import com.project.nepantla.artistas.musicbrainz.ClienteMusicBrainzHttp
import com.project.nepantla.artistas.musicbrainz.LimiteMB
import com.project.nepantla.artistas.musicbrainz.SinConexionMB
import com.project.nepantla.red.PortadasRemotas
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

class EstadoFichas(
    val activa: Boolean = false, val actual: String? = null, val hechos: Int = 0, val total: Int = 0,
    val conError: Int = 0,
    val aviso: String? = null          // por qué espera o por qué se detuvo
)

// ---------- Fotos y descripciones de internet, en el teléfono (opcional) ----------
//
// Nada sale del teléfono si «Fotos y descripciones» está apagado, que es como viene de fábrica. Encendido, se consulta al abrir un
// artista o un álbum, o todos con «Descargar las que faltan». Lo que se manda está en la política de privacidad (Licencias.kt).
object FichasInternet {
    private val alcance = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // Por TIPO:clave. Las pantallas lo observan
    private val fichas = mutableStateMapOf<String, Ficha>()
    private var carga: Job? = null
    private var buscador: BuscadorFichas? = null
    private val deUnaEnUna = Mutex()
    // Lo que falló hace poco no se repite cada vez que se abre la pantalla
    private val fallos = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private const val DESCANSO_TRAS_FALLO_MS = 10 * 60 * 1000L

    // En noBackupFilesDir: son datos que se pueden volver a bajar, y llenarían los 25 MB de la copia de Android
    private fun carpeta(context: Context) = File(context.applicationContext.noBackupFilesDir, "fichas")
    private fun llave(tipo: TipoFicha, clave: String) = "$tipo:$clave"
    private fun archivo(context: Context, llave: String, extension: String): File {
        val nombre = MessageDigest.getInstance("SHA-256").digest(llave.toByteArray()).take(16).joinToString("") { "%02x".format(it) }
        return File(carpeta(context), "$nombre.$extension")
    }

    @Synchronized
    fun iniciar(context: Context) {
        if (carga != null) return
        val app = context.applicationContext
        carga = alcance.launch {
            val leidas = carpeta(app).listFiles().orEmpty().filter { it.extension == "json" }
                .mapNotNull { f -> runCatching { CodecFicha.deJson(f.readText()) }.getOrNull() }
                // Sin su imagen (se interrumpió al guardar) se vuelve a consultar
                .filter { !it.conImagen || archivo(app, llave(it.tipo, it.clave), "jpg").exists() }
            fichas.putAll(leidas.associateBy { llave(it.tipo, it.clave) })
            if (leidas.any { it.tipo == TipoFicha.ALBUM && it.conImagen }) { repartirPortadas(); Caratulas.portadasNuevas() }
        }
    }

    // ----- Lo guardado -----

    fun deArtista(artista: Artista): Ficha? = if (AjustesArtistas.fotosDeInternet) fichas[llave(TipoFicha.ARTISTA, artista.clave)] else null
    fun deAlbum(grupo: GrupoAlbum): Ficha? = if (AjustesArtistas.fotosDeInternet) fichas[llave(TipoFicha.ALBUM, claveDe(grupo))] else null
    fun cuantas(): Int = fichas.values.count { !it.vacia }
    private fun claveDe(g: GrupoAlbum) = claveFichaAlbum(g.artista, g.nombre)

    private val fotos = object : LruCache<String, ImageBitmap>(24 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = (value.asAndroidBitmap().allocationByteCount / 1024).coerceAtLeast(1)
    }
    fun fotoEnMemoria(clave: String, lado: Int): ImageBitmap? = fotos.get("$clave:$lado")
    suspend fun foto(context: Context, clave: String, lado: Int): ImageBitmap? = fotoEnMemoria(clave, lado) ?: withContext(Dispatchers.IO) {
        leer(context, llave(TipoFicha.ARTISTA, clave), lado)?.asImageBitmap()?.also { fotos.put("$clave:$lado", it) }
    }

    private fun leer(context: Context, llave: String, lado: Int): Bitmap? = runCatching {
        val f = archivo(context, llave, "jpg")
        val medidas = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, medidas)
        if (medidas.outWidth <= 0) null
        else BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = muestraSinBajarDe(medidas.outWidth, medidas.outHeight, lado) })
    }.getOrNull()

    // ----- La portada de los álbumes que no tienen (las ISO de SACD, por ejemplo) -----

    @Volatile private var albumes: List<GrupoAlbum> = emptyList()
    // Canción → su álbum, solo de los que tienen portada bajada
    @Volatile private var portadas: Map<Long, String> = emptyMap()

    fun biblioteca(lista: List<GrupoAlbum>) {
        albumes = lista
        alcance.launch { if (repartirPortadas()) Caratulas.portadasNuevas() }
    }

    // true si alguna canción que no tenía ahora la tiene
    @Synchronized
    private fun repartirPortadas(): Boolean {
        val con = fichas.values.filter { it.tipo == TipoFicha.ALBUM && it.conImagen }.mapTo(HashSet()) { it.clave }
        val antes = portadas
        portadas = if (con.isEmpty()) emptyMap() else buildMap {
            for (g in albumes) { val c = claveDe(g); if (c in con) g.pistas.forEach { put(it.id, c) } }
        }
        return portadas.keys.any { it !in antes }
    }

    // La pide Caratulas cuando ni el archivo ni su carpeta traen una
    fun portada(context: Context, id: Long, lado: Int): Bitmap? {
        if (!AjustesArtistas.fotosDeInternet) return null
        return leer(context, llave(TipoFicha.ALBUM, portadas[id] ?: return null), lado)
    }

    // ----- Consultar -----

    @Synchronized
    private fun buscador(app: Context): BuscadorFichas = buscador ?: BuscadorFichas(
        RedFichasHttp(ClienteMusicBrainzHttp.agente(BuildConfig.VERSION_NAME), EnriquecimientoArtistas.limitador, { EnriquecimientoArtistas.redPermitida(app) })
    ).also { buscador = it }

    // Al abrir su página: en silencio. Sin red o con un fallo, la pantalla se queda como estaba
    suspend fun buscarArtista(context: Context, artista: Artista) = callado(context, llave(TipoFicha.ARTISTA, artista.clave)) { consultarArtista(context, artista) }
    suspend fun buscarAlbum(context: Context, grupo: GrupoAlbum) = callado(context, llave(TipoFicha.ALBUM, claveDe(grupo))) { consultarAlbum(context, grupo) }

    private suspend fun callado(context: Context, llave: String, consultar: suspend () -> Unit) {
        val hace = System.currentTimeMillis() - (fallos[llave] ?: 0L)
        if (!AjustesArtistas.fotosDeInternet || hace in 0 until DESCANSO_TRAS_FALLO_MS || !EnriquecimientoArtistas.redPermitida(context)) return
        try {
            consultar()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            fallos[llave] = System.currentTimeMillis()
        }
    }

    private suspend fun consultarArtista(context: Context, artista: Artista) {
        // Un crédito completo («A & B») no es un nombre: no se consulta, como en ColaEnriquecimiento
        if (!artista.verificado) return
        val app = context.applicationContext
        iniciar(app); carga?.join()
        val llave = llave(TipoFicha.ARTISTA, artista.clave)
        deUnaEnUna.withLock {
            if (!hayQueConsultar(fichas[llave], false, System.currentTimeMillis())) return
            val mbid = EnriquecimientoArtistas.identificar(app, artista) ?: return
            guardar(app, buscador(app).artista(artista.clave, mbid))
        }
    }

    private suspend fun consultarAlbum(context: Context, grupo: GrupoAlbum) {
        val primera = grupo.pistas.firstOrNull() ?: return
        if (esAlbumDesconocido(grupo.nombre) || grupo.artista.isBlank() || grupo.artista == "Artista desconocido") return
        val app = context.applicationContext
        iniciar(app); carga?.join()
        val clave = claveDe(grupo)
        deUnaEnUna.withLock {
            val tiene = fichas[llave(TipoFicha.ALBUM, clave)]
            // La de otro teléfono pudo no llegar todavía: eso no es que no tenga
            val sinPortada = tiene?.conImagen != true && !PortadasRemotas.conoce(primera.id) && Caratulas.cargar(app, primera.id, 256) == null
            if (!hayQueConsultar(tiene, sinPortada, System.currentTimeMillis())) return
            guardar(app, buscador(app).album(clave, grupo.artista, grupo.nombre, grupo.pistas.size, sinPortada || tiene?.conImagen == true))
        }
    }

    private suspend fun guardar(app: Context, r: ResultadoFicha) = withContext(Dispatchers.IO) {
        // Se apagó mientras contestaban: lo que llegue ya no se quiere
        if (!AjustesArtistas.fotosDeInternet) return@withContext
        val llave = llave(r.ficha.tipo, r.ficha.clave)
        // Lo que no se puede abrir como imagen no cuenta como imagen
        val imagen = r.imagen?.takeIf { b -> BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeByteArray(b, 0, b.size, it) }.outWidth > 0 }
        val ficha = if (r.ficha.conImagen && imagen == null) r.ficha.copy(conImagen = false, credito = null) else r.ficha
        carpeta(app).mkdirs()
        // Primero la imagen: si se corta aquí, no queda una ficha que diga que la tiene
        if (imagen != null) escribir(archivo(app, llave, "jpg"), imagen)
        escribir(archivo(app, llave, "json"), CodecFicha.aJson(ficha).toByteArray())
        fallos.remove(llave)
        fichas[llave] = ficha
        if (ficha.tipo == TipoFicha.ALBUM && ficha.conImagen && repartirPortadas()) Caratulas.portadasNuevas()
    }

    private fun escribir(destino: File, bytes: ByteArray) {
        val temporal = File(destino.path + ".tmp")
        temporal.writeBytes(bytes)
        if (!temporal.renameTo(destino)) { destino.delete(); check(temporal.renameTo(destino)) { "No se pudo guardar" } }
    }

    // ----- Todas las que faltan -----

    private val _estado = MutableStateFlow(EstadoFichas())
    val estado: StateFlow<EstadoFichas> = _estado
    private var descarga: Job? = null

    @Synchronized
    fun descargarTodas(context: Context, artistas: BibliotecaArtistas, albumes: List<GrupoAlbum>) {
        if (!AjustesArtistas.fotosDeInternet || descarga?.isActive == true) return
        val app = context.applicationContext
        val trabajos: List<Pair<String, suspend () -> Unit>> =
            artistas.artistas.filter { it.verificado }.map { a -> a.nombre to suspend { consultarArtista(app, a) } } +
                albumes.map { g -> g.nombre to suspend { consultarAlbum(app, g) } }
        _estado.value = EstadoFichas(true, null, 0, trabajos.size)
        descarga = alcance.launch {
            var errores = 0
            trabajos.forEachIndexed { i, (nombre, consultar) ->
                var sinRespuesta = 0
                while (isActive) {
                    _estado.value = EstadoFichas(true, nombre, i, trabajos.size, errores)
                    try {
                        consultar()
                        break
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: SinConexionMB) {
                        val permitida = EnriquecimientoArtistas.redPermitida(app)
                        // Con red y sin respuesta tres veces, este se deja y se sigue con el próximo
                        if (permitida && ++sinRespuesta >= 3) { errores++; break }
                        _estado.value = EstadoFichas(true, nombre, i, trabajos.size, errores, if (permitida) "No responden, se vuelve a intentar" else "Esperando conexión")
                        delay(15_000)
                    } catch (e: LimiteMB) {
                        _estado.value = EstadoFichas(true, nombre, i, trabajos.size, errores, "Pidieron esperar un momento")
                        delay(e.esperaMs)
                    } catch (_: Exception) {
                        errores++
                        break
                    }
                }
            }
            _estado.value = EstadoFichas(false, null, trabajos.size, trabajos.size, errores)
        }
    }

    @Synchronized
    fun detener() {
        descarga?.cancel()
        descarga = null
        _estado.value = EstadoFichas()
    }

    fun borrar(context: Context) {
        detener()
        val app = context.applicationContext
        alcance.launch {
            // Espera a la que se esté guardando, para que no reaparezca
            deUnaEnUna.withLock {
                carpeta(app).listFiles()?.forEach { it.delete() }
                fichas.clear(); fallos.clear(); fotos.evictAll()
                repartirPortadas()
            }
            Caratulas.olvidarTodo()
        }
    }
}
