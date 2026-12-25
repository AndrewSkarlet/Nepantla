package com.project.nepantla.red

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import android.webkit.MimeTypeMap
import com.project.nepantla.AlcanceLectura
import com.project.nepantla.BibliotecaCompartida
import com.project.nepantla.CARPETA_RECIBIDOS
import com.project.nepantla.Cancion
import com.project.nepantla.PortadaCarpeta
import com.project.nepantla.Telefono
import com.project.nepantla.UrisCanciones
import com.project.nepantla.VideosPortada
import com.project.nepantla.elegirPortadaDeCarpeta
import com.project.nepantla.identidadAlbum
import com.project.nepantla.rutaLegible
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

private const val TAG = "NepantlaRed"

// ---------- Enviar y recibir, en Android ----------
//
// Lo recibido va a Descargas/Nepantla/<artista>/<álbum>. En Música, Android solo deja a una app poner audio: la letra, la
// portada y el video no podrían ir con su canción.
class EnviosRed(private val app: Context, private val biblioteca: BibliotecaRemota, private val temporales: TemporalesRed, private val avisar: (String) -> Unit, private val publicar: (List<Envio>) -> Unit) {
    @Volatile private var nodo: Nodo? = null
    fun conectar(n: Nodo) { nodo = n; biblioteca.acompanante = ::acompanante }

    private val ordenes = Executors.newSingleThreadExecutor { Thread(it, "nepantla-red-enviar") }
    private fun hacer(que: () -> Unit) { ordenes.execute { runCatching(que).onFailure { Log.w(TAG, "Envío", it) } } }

    // ---------- La lista ----------

    private class Anotado(val telefono: String, var envio: Envio, val loEnvioElOtro: Boolean = false, val prestada: Boolean = false, var dicho: Long = 0)
    private val lista = LinkedHashMap<String, Anotado>()
    @Volatile private var nombres: Map<String, String> = emptyMap()
    @Volatile private var conectados: Set<String> = emptySet()

    // Para la notificación
    val texto: String? get() = synchronized(lista) { lista.values.firstOrNull { it.envio.estado == EstadoEnvio.PASANDO } }?.envio?.let { e ->
        "${if (e.recibo) "Recibiendo" else "Enviando"} «${e.titulo}» · ${(e.avance * 100).toInt()} %"
    }

    private fun anotar(id: String, cambio: (Anotado) -> Envio) {
        val (antes, a) = synchronized(lista) {
            val a = lista[id] ?: return
            val antes = a.envio
            a.envio = cambio(a)
            // Solo los últimos, y nunca se quita uno que sigue
            while (lista.size > 30) lista.remove(lista.entries.firstOrNull { it.value.envio.estado.terminado }?.key ?: break)
            antes to a
        }
        contar()
        val e = a.envio
        if (e.estado != antes.estado && e.estado.terminado) {
            Log.i(TAG, "Envío «${e.titulo}»: ${e.estado} ${e.motivo.orEmpty()} ${e.hechos}/${e.total}")
            textoDelFinal(e)?.let(avisar)
        }
    }

    private fun contar() = publicar(synchronized(lista) { lista.values.map { it.envio } }.reversed())

    fun limpiar() { synchronized(lista) { lista.values.removeAll { it.envio.estado.terminado } }; contar() }

    fun alCambiar(f: FotoRed) {
        nombres = f.datos.emparejados.associate { it.id to it.nombre }
        val antes = conectados
        conectados = f.conectados.keys.toSet()
        // Lo que se le enviaba a uno que se fue: lo sigue bajando él cuando vuelva, y lo cuenta
        if (antes != conectados) synchronized(lista) { lista.filter { (_, a) -> !a.envio.recibo && !a.envio.estado.terminado && a.telefono !in conectados }.keys }
            .forEach { id -> anotar(id) { it.envio.copy(estado = EstadoEnvio.ESPERANDO) } }
        // Con «Quitar», «Desconectar» o «Solo compartir», lo que ese teléfono estaba mandando no sigue
        synchronized(lista) { lista.filter { (_, a) -> a.loEnvioElOtro && !a.prestada && !a.envio.estado.terminado && f.datos[a.telefono]?.let(f.datos::aceptoDe) != true }.keys }
            .forEach(recibe::cancelar)
    }

    // ---------- Órdenes ----------

    // Una por álbum: cada uno va a su carpeta
    private fun porAlbum(c: List<Cancion>) = c.groupBy { it.identidadAlbum }.values.map { l -> (if (l.size == 1 && l[0].tramo == null) l[0].titulo else l[0].album) to l }

    fun enviar(t: Telefono, canciones: List<Cancion>, album: Boolean) = hacer {
        val deAqui = canciones.filterNot { esUriRemota(it.uri) }
        if (deAqui.isEmpty()) return@hacer
        for ((titulo, l) in porAlbum(deAqui)) {
            val id = java.util.UUID.randomUUID().toString()
            synchronized(lista) { lista[id] = Anotado(t.id, Envio(id, t.nombre, recibo = false, titulo = titulo)) }
            contar()
            // Una pista de un disco en un solo archivo: va el archivo, y con su .cue, para que allá también salga separado
            val ids = l.map { UrisCanciones.archivoDe(it.id).toString() }.distinct()
            val entero = album || l.any { it.tramo != null }
            try {
                (nodo ?: throw ErrorRemoto("SE_FUE")).pedir(t.id, "envio.toma", JSONObject().put("envio", id).put("titulo", titulo).put("album", entero).put("canciones", JSONArray(ids)))
            } catch (e: Exception) {
                anotar(id) { it.envio.copy(estado = EstadoEnvio.FALLO, motivo = (e as? ErrorRemoto)?.clave ?: "SE_FUE") }
            }
        }
    }

    fun guardarAqui(canciones: List<Cancion>, album: Boolean) = hacer {
        for ((telefono, suyas) in canciones.filter { esUriRemota(it.uri) }.groupBy { it.uri.pathSegments[0] }) for ((titulo, l) in porAlbum(suyas)) {
            val id = java.util.UUID.randomUUID().toString()
            synchronized(lista) { lista[id] = Anotado(telefono, Envio(id, nombres[telefono].orEmpty(), recibo = true, titulo = titulo)) }
            recibe.poner(id, telefono, titulo, l.map { it.uri.pathSegments[1].substringBefore('.') }, album)
        }
    }

    fun cancelar(e: Envio) = hacer {
        val a = synchronized(lista) { lista[e.id] } ?: return@hacer
        if (a.envio.estado.terminado) return@hacer
        if (a.envio.recibo) recibe.cancelar(e.id)
        else {
            nodo?.avisar(a.telefono, "envio.cancelar", JSONObject().put("envio", e.id))
            anotar(e.id) { it.envio.copy(estado = EstadoEnvio.CANCELADO) }
        }
    }

    // ---------- Lo que pide el otro ----------

    fun atender(telefono: String, permisos: Set<Permiso>, que: String, d: JSONObject): JSONObject = when (que) {
        // Quiere bajar esto de aquí
        "envio.lista" -> {
            val ids = d.optJSONArray("canciones").textos().take(1_000)
            val todo = Permiso.BIBLIOTECA in permisos
            // «Conservar» una prestada: esa, con su letra y su portada, y nada más
            if (!todo && (ids.isEmpty() || ids.any { temporales.prestadas.una(telefono, it) == null })) throw ErrorRemoto("SIN_PERMISO")
            plan(telefono, ids, todo && d.optBoolean("album")).aJson()
        }
        // Envía algo. Que se reciba lo decide este teléfono (DatosRed.recibeDe), no lo que diga el otro
        "envio.toma" -> {
            val id = (d.opt("envio") as? String)?.takeIf(Envio::esId) ?: throw ErrorRemoto("MAL_ESCRITO")
            val canciones = d.optJSONArray("canciones").textos().filter { it.length <= 20 }.take(1_000)
            // O de quien controla este, solo las que ya suenan prestadas aquí
            val prestada = nodo?.recibeDe(telefono) != true
            if (prestada && (canciones.isEmpty() || canciones.any { temporales.recibidas.una(telefono, it) == null })) throw ErrorRemoto("SIN_PERMISO")
            val titulo = limpiarTexto(d.opt("titulo") as? String)
            synchronized(lista) {
                if (id in lista) throw ErrorRemoto("MAL_ESCRITO")
                if (lista.values.count { !it.envio.estado.terminado } >= 100) throw ErrorRemoto("OCUPADO")
                lista[id] = Anotado(telefono, Envio(id, nombres[telefono].orEmpty(), recibo = true, titulo = titulo), loEnvioElOtro = true, prestada = prestada)
            }
            recibe.poner(id, telefono, titulo, canciones, d.optBoolean("album"))
            // Pudo cambiar mientras se anotaba, y entonces alCambiar no lo vio en la lista
            if (!prestada && nodo?.recibeDe(telefono) != true) recibe.cancelar(id)
            JSONObject()
        }
        else -> throw ErrorRemoto("DESCONOCIDO")
    }

    fun recibir(telefono: String, que: String, d: JSONObject) {
        val id = d.opt("envio") as? String ?: return
        // Cada uno habla solo de los suyos
        val a = synchronized(lista) { lista[id] }?.takeIf { it.telefono == telefono } ?: return
        when (que) {
            "envio.avance" -> if (!a.envio.recibo && !a.envio.estado.terminado) anotar(id) { it.envio.con(d) }
            "envio.cancelar" -> if (a.loEnvioElOtro) recibe.cancelar(id)
        }
    }

    // ---------- Quien envía: qué va con cada canción ----------

    private class Acompanante(val telefono: String, val uri: Uri, val pedido: PedidoArchivo, val hasta: Long)
    private val claves = ConcurrentHashMap<String, Acompanante>()
    private fun acompanante(telefono: String, p: PedidoArchivo): Uri? = claves[p.id]?.takeIf { it.telefono == telefono && it.pedido == p && it.hasta > System.currentTimeMillis() }?.uri

    private fun plan(telefono: String, ids: List<String>, album: Boolean): PlanDeEnvio {
        claves.values.removeAll { it.hasta < System.currentTimeMillis() }
        val tablas = BibliotecaCompartida.fuente(app).tablas
        class Una(val ficha: FichaBiblioteca, val nombre: String, val carpeta: String)
        val canciones = ids.distinct().mapNotNull { id ->
            val f = biblioteca.tablas.mia(id)?.takeIf { it.pedido != null } ?: return@mapNotNull null
            val a = tablas.archivo(id.toLong()) ?: return@mapNotNull null
            Una(f, a.nombre, rutaLegible(a.ruta).orEmpty().substringBeforeLast('/', ""))
        }
        if (canciones.isEmpty()) throw ErrorRemoto("NO_ESTA")
        // Un álbum en varias carpetas («CD1», «CD2») las conserva
        val varias = canciones.map { it.carpeta }.distinct().size > 1
        fun sub(carpeta: String) = if (varias) carpeta.substringAfterLast('/') else ""
        val archivos = ArrayList<ArchivoDeEnvio>()
        for ((carpeta, suyas) in canciones.groupBy { it.carpeta }) {
            suyas.mapTo(archivos) { ArchivoDeEnvio(it.ficha.pedido!!, it.nombre, sub(carpeta)) }
            val idLocal = suyas[0].ficha.id.toLong()
            val junto = PortadaCarpeta.junto(app, idLocal, UrisCanciones.de(idLocal))
            for (nombre in acompanantesDe(junto.keys, suyas.map { it.nombre }, album)) {
                val uri = junto.getValue(nombre)
                val tamano = runCatching { app.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } }.getOrNull()?.takeIf { it > 0 } ?: continue
                val clave = "x" + aBase64(ByteArray(12).also(SecureRandom()::nextBytes))
                val p = PedidoArchivo(clave, tamano, "")
                claves[clave] = Acompanante(telefono, uri, p, System.currentTimeMillis() + VALEN_MS)
                archivos += ArchivoDeEnvio(p, nombre, sub(carpeta))
            }
        }
        val primera = canciones[0].ficha.ficha
        return PlanDeEnvio(primera.artistaAlbum ?: primera.artista, primera.album, archivos)
    }

    // ---------- Quien recibe ----------

    private val destino = object : DestinoDeEnvios {
        private val raiz get() = File(Environment.getExternalStorageDirectory(), CARPETA_RECIBIDOS)
        override fun espacio(): Long = Environment.getExternalStorageDirectory().usableSpace - RESERVA

        // Lo escribió esta app: lo ve por su ruta
        override fun yaEsta(carpetas: List<String>, nombre: String, tamano: Long) = File(raiz, (carpetas + nombre).joinToString("/")).length() == tamano

        override fun yaEnLaBiblioteca(nombre: String, tamano: Long) = BibliotecaCompartida.fuente(app).tablas.hayArchivo(nombre, tamano)

        override fun guardar(carpetas: List<String>, nombre: String, datos: File) {
            val cr = app.contentResolver
            val coleccion = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val uri = cr.insert(coleccion, ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, nombre)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$CARPETA_RECIBIDOS/${carpetas.joinToString("/")}")
                // Con uno que no corresponda a la extensión, Android le agrega otra al nombre
                put(MediaStore.MediaColumns.MIME_TYPE, MimeTypeMap.getSingleton().getMimeTypeFromExtension(nombre.substringAfterLast('.')) ?: "application/octet-stream")
                put(MediaStore.MediaColumns.IS_PENDING, 1) // Nadie lo ve a medias
            }) ?: throw IOException("Android no dejó crear el archivo")
            try {
                (cr.openOutputStream(uri) ?: throw IOException("Android no abrió el archivo")).use { s -> datos.inputStream().use { it.copyTo(s, 256 * 1024) } }
                cr.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            } catch (e: Exception) {
                runCatching { cr.delete(uri, null, null) }
                throw e as? IOException ?: IOException(e)
            }
        }

        override fun alTerminar() {
            VideosPortada.olvidar()
            // Las letras y lo que Android no indexa (DSD, APE) se encuentran recorriendo la carpeta
            BibliotecaCompartida.de(app).actualizar(AlcanceLectura.COMPLETO)
        }
    }

    private val recibe = RecibeEnvios(
        { t, ids, album -> (nodo ?: throw IOException("Sin red")).pedir(t, "envio.lista", JSONObject().put("canciones", JSONArray(ids)).put("album", album), 30_000) },
        { t -> (nodo ?: throw IOException("Sin red")).abrirCanal(t) }, { t -> nodo?.conectadoA(t) == true },
        biblioteca.canciones, destino, android.os.SystemClock::elapsedRealtime
    ) { e ->
        val a = synchronized(lista) { lista[e.id] }
        val cambia = a?.envio?.estado != e.estado
        val ahora = android.os.SystemClock.elapsedRealtime()
        // Unas veces por segundo basta, y los cambios de estado, siempre
        if (a != null && (cambia || ahora - a.dicho >= 300)) {
            a.dicho = ahora
            anotar(e.id) { e.copy(telefono = it.envio.telefono) }
            if (a.loEnvioElOtro) nodo?.avisar(a.telefono, "envio.avance", e.aJson())
        }
    }

    private companion object {
        const val RESERVA = 300L * 1024 * 1024
        const val VALEN_MS = 6 * 3_600_000L
    }
}

// De lo que hay en la carpeta, lo que va: la letra de cada canción (.ttml y .lrc), la portada, y cover.mp4 o canvas.mp4. Con el
// álbum completo, además todas las imágenes y las hojas .cue
internal fun acompanantesDe(carpeta: Collection<String>, canciones: List<String>, albumCompleto: Boolean): List<String> {
    val bases = canciones.mapTo(HashSet()) { it.substringBeforeLast('.').lowercase() }
    fun extension(n: String) = n.substringAfterLast('.', "").lowercase()
    val letras = carpeta.filter { extension(it) in setOf("lrc", "ttml") && it.substringBeforeLast('.').lowercase() in bases }
    val video = listOf("cover.mp4", "canvas.mp4").firstNotNullOfOrNull { v -> carpeta.firstOrNull { it.equals(v, ignoreCase = true) } }
    val imagenes = if (albumCompleto) carpeta.filter { !it.startsWith(".") && extension(it) in setOf("jpg", "jpeg", "png", "webp") } else listOfNotNull(elegirPortadaDeCarpeta(carpeta.toList()))
    val hojas = if (albumCompleto) carpeta.filter { extension(it) == "cue" } else emptyList()
    return (letras + imagenes + listOfNotNull(video) + hojas).distinct()
}

internal fun textoDelFinal(e: Envio): String? = when (e.estado) {
    EstadoEnvio.LISTO -> if (e.motivo == "YA_ESTABA") "«${e.titulo}» ya estaba en ${if (e.recibo) "este teléfono" else e.telefono}" else if (e.recibo) "Llegó «${e.titulo}»" else "«${e.titulo}» ya está en ${e.telefono}"
    EstadoEnvio.FALLO -> "«${e.titulo}» no se pudo ${if (e.recibo) "recibir" else "enviar"}: " + when (e.motivo) {
        "SIN_ESPACIO" -> "no hay espacio"
        "SE_FUE" -> "el otro teléfono no volvió"
        "SIN_PERMISO" -> "los dos teléfonos tienen que compartir su música"
        "NO_ESTA", "CAMBIO" -> "el archivo ya no está"
        else -> "algo falló (${e.motivo})"
    }
    else -> null
}
