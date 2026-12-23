package com.project.nepantla

import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

// ---------- La biblioteca sale de la base (0.27.0) ----------
//
//  1. guardada(): lo de la última vez, para mostrarlo al abrir.
//  2. leer(): busca qué cambió en MediaStore y en las carpetas, y solo eso lo lee y lo guarda. Si nada
//     cambió, la pantalla no se toca.
//  3. Después, en un hilo de prioridad baja, Core abre cada archivo nuevo o cambiado una sola vez (disco,
//     tipo de lanzamiento, medio, formato, letra). Si la app se cierra a medias, sigue la próxima vez.

// Al subirla, Core vuelve a leer todos los archivos (una etiqueta nueva, p. ej.)
const val VERSION_LECTOR = 1

class FuenteBaseDatos(context: Context) : FuenteBiblioteca {
    private val app = context.applicationContext

    // Fuera de la copia de seguridad: se vuelve a leer, en otro teléfono los ids serían otros, y con muchas letras
    // podría pasar del límite de Android (25 MB), que entonces no copia nada: ni playlists ni ecualizadores
    private class Ayudante(context: Context) :
        SQLiteOpenHelper(context, File(context.noBackupFilesDir, "nepantla_biblioteca.db").path, null, TablasBiblioteca.VERSION) {
        override fun onCreate(db: SQLiteDatabase) = TablasBiblioteca.crear(BaseSqlAndroid(db))
        // Son datos que se vuelven a leer: una versión que cambie tablas puede empezar de cero
        override fun onUpgrade(db: SQLiteDatabase, anterior: Int, nueva: Int) = TablasBiblioteca.crear(BaseSqlAndroid(db))
    }

    val tablas by lazy { TablasBiblioteca(BaseSqlAndroid(Ayudante(app).writableDatabase)) }

    // Lo mismo que la base, en memoria (con `candado`): comparar y armar la biblioteca no la vuelve a leer
    private val candado = Any()
    private var filas: LinkedHashMap<Long, FilaArchivo>? = null
    private val etiquetas = java.util.concurrent.ConcurrentHashMap<Long, EtiquetasArchivo>()
    private var revision = 0
    // Con qué se armó lo que se ve: si no cambia, no hay nada que publicar
    private var publicada: Pair<Int, AjustesDeLectura>? = null

    // Al terminar de leer archivos en segundo plano: volver a armar la biblioteca (disco, tipo, medio)
    @Volatile var alCompletar: () -> Unit = {}

    private fun cargadas(): LinkedHashMap<Long, FilaArchivo> = filas ?: LinkedHashMap<Long, FilaArchivo>().also { m ->
        tablas.archivos().associateByTo(m) { it.id }
        etiquetas.putAll(tablas.etiquetas())
        filas = m
        publicarPerfiles()
    }

    private fun conPermiso() = ContextCompat.checkSelfPermission(app, permisoMusica()) == PackageManager.PERMISSION_GRANTED

    private fun ajustes() = AjustesDeLectura(
        CarpetasMusica.idsDeArboles(app), CarpetasMusica.soloEstas(app), CarpetasMusica.omitirGrabaciones(app),
        MarcasAudiolibro.marcados(app), MarcasAudiolibro.quitados(app)
    )

    override fun guardada(): LecturaBiblioteca? = synchronized(candado) {
        if (!conPermiso() || tablas.estado(COMPLETA) != "1") return null
        cargadas()
        armar(ajustes())
    }

    override fun leer(): LecturaBiblioteca = leer(AlcanceLectura.COMPLETO)

    override fun leer(alcance: AlcanceLectura): LecturaBiblioteca = synchronized(candado) {
        if (!conPermiso()) return LecturaBiblioteca.SinPermiso
        if (alcance == AlcanceLectura.COMPLETO) CachesViejas.importar(app)
        cargadas()
        val a = ajustes()
        if (alcance != AlcanceLectura.BASE) {
            if (!leerMediaStore(alcance)) return LecturaBiblioteca.Fallida
            if (alcance == AlcanceLectura.COMPLETO) {
                runCatching { leerCarpetas(a) }.onFailure { Log.w(TAG, "No se pudieron recorrer las carpetas", it) }
                tablas.olvidarAnalisisSueltos()
                tablas.ponerEstado(mapOf(COMPLETA to "1"))
                CachesViejas.borrar(app)
            }
        }
        val lectura = if (publicada == revision to a) LecturaBiblioteca.SinCambios else armar(a)
        if (alcance != AlcanceLectura.BASE) leerArchivosEnSegundoPlano()
        lectura
    }

    private fun armar(a: AjustesDeLectura): LecturaBiblioteca {
        val (musica, libros) = armarBiblioteca(cargadas().values, a, ::cancionDe)
        MarcasAudiolibro.ids = libros.mapTo(HashSet()) { it.id }
        publicada = revision to a
        return LecturaBiblioteca.Correcta(musica, libros)
    }

    private fun cancionDe(f: FilaArchivo): Cancion {
        val e = etiquetas[f.id]
        val uri = uriDe(f)
        if (f.origen == OrigenArchivo.CARPETA) UrisCanciones.registrar(f.id, uri)
        return Cancion(
            id = f.id, titulo = f.titulo, artista = f.artista, album = f.album, fechaAgregada = f.agregado, uri = uri, duracionMs = f.duracionMs,
            pista = f.pista, albumId = f.albumId, artistaAlbum = f.artistaAlbum,
            disco = if (f.disco > 0) f.disco else e?.disco ?: 0, tipoLanzamiento = e?.tipoLanzamiento, medio = e?.medio
        )
    }

    private fun uriDe(f: FilaArchivo): Uri =
        f.uri?.let(Uri::parse) ?: ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, f.id)

    private fun aplicar(c: CambiosBiblioteca) {
        if (c.vacio) return
        tablas.aplicar(c)
        val m = cargadas()
        c.poner.forEach { m[it.id] = it }
        c.ocultar.forEach { id -> m[id]?.let { m[id] = it.copy(presente = false) } }
        c.borrar.forEach { m.remove(it); etiquetas.remove(it) }
        revision++
    }

    // ---------- MediaStore ----------

    // false = no se pudo leer (se conserva lo que había)
    private fun leerMediaStore(alcance: AlcanceLectura): Boolean {
        val t0 = System.nanoTime()
        // Antes de leer: lo que cambie mientras tanto se verá la próxima vez
        val marca = LectorMediaStore.marca(app)
        val generacion = LectorMediaStore.generacion(app)
        val mismaBase = tablas.estado(MARCA) == marca
        val previa = tablas.estado(GENERACION)?.toLongOrNull()
        // Android avisa también por cosas que no son música: si nada subió, no hay que preguntar más. En una
        // lectura completa se comparan igual todos los tamaños y fechas (una consulta corta), por si acaso
        if (alcance == AlcanceLectura.ANDROID && mismaBase && generacion != null && generacion == previa) return true
        val huellas = LectorMediaStore.huellas(app) ?: return false
        val guardadas = cargadas().values.filter { it.origen == OrigenArchivo.MEDIASTORE }
        val porId = guardadas.associateBy { it.id }
        // Android rehízo su base (o es la primera vez): se lee todo. Si no, solo lo nuevo y lo cambiado
        val leidas = if (!mismaBase) LectorMediaStore.filas(app)
        else {
            val ids = huellas.filterTo(HashMap()) { (id, h) -> porId[id]?.let { it.tamano to it.modificado } != h }.keys.toMutableSet()
            if (generacion != null && previa != null) ids += LectorMediaStore.cambiadasDesde(app, previa) ?: return false
            LectorMediaStore.filas(app, ids)
        } ?: return false
        val puesta = LectorMediaStore.disponible(app)
        val vacia = sinNada(guardadas, huellas.keys)
        val cambios = compararBiblioteca(guardadas, leidas, huellas.keys) { !vacia && puesta(it) }
        aplicar(cambios)
        tablas.ponerEstado(mapOf(MARCA to marca, GENERACION to generacion?.toString()))
        Log.i(TAG, "MediaStore: ${huellas.size} archivos, ${leidas.size} leídos, ${cambios.poner.size} nuevos o cambiados, " +
            "${cambios.borrar.size} borrados, ${cambios.ocultar.size} fuera · ${(System.nanoTime() - t0) / 1_000_000} ms")
        return true
    }

    // ---------- Carpetas: lo que Android no indexa y los archivos de letra ----------

    private fun leerCarpetas(a: AjustesDeLectura) {
        val soportadas = MotorNepantla.formatosSoportados.keys
        val t0 = System.nanoTime()
        val r = EscaneoPropio.recorrer(app, predeterminadas = !a.soloEstas)
        // Sin el motor no se sabe qué se puede leer: lo guardado se queda como está
        if (soportadas.isNotEmpty()) {
            val guardadas = cargadas().values.filter { it.origen == OrigenArchivo.CARPETA }
            val enMediaStore = cargadas().values.filter { it.origen == OrigenArchivo.MEDIASTORE && it.presente }.mapTo(HashSet()) { claveArchivo(it.nombre, it.tamano) }
            val encontrados = archivosNuevos(r.archivos, soportadas, enMediaStore)
            val porId = guardadas.associateBy { it.id }
            var leidos = 0
            val actuales = encontrados.map { e ->
                val previa = porId[idArchivoPropio(e.uri)]
                if (previa != null && previa.tamano == e.tamano && previa.modificado == e.modificadoMs) previa.copy(arbol = e.arbol, ruta = e.documento ?: previa.ruta)
                else {
                    leidos++
                    filaPropia(e, CachesViejas.metadatos(e) ?: MotorNepantla.metadatos(app, Uri.parse(e.uri)))
                }
            }
            // Una carpeta que ya no está elegida se olvida; una que no se pudo leer entera, no
            val cambios = compararBiblioteca(guardadas, actuales, actuales.mapTo(HashSet()) { it.id }) { f ->
                f.arbol !in r.incompletos && (f.arbol != ARBOL_PREDETERMINADO || !a.soloEstas)
            }
            aplicar(cambios)
            EscaneoPropio.ultimoResumen = "${r.archivos.size} archivos en las carpetas · ${actuales.size} fuera de MediaStore · " +
                "$leidos nuevos o cambiados · ${(System.nanoTime() - t0) / 1_000_000} ms"
            Log.i(TAG, "Carpetas: ${EscaneoPropio.ultimoResumen}")
        } else EscaneoPropio.ultimoResumen = "Core no está disponible"
        letrasPorLeer = letrasQueCambiaron(
            cargadas().values.filter { it.presente && (it.musica || it.audiolibro) }, r.archivos, CarpetasMusica.idsDeArboles(app), tablas.firmasDeLetra(),
            incompletos = r.incompletos
        )
    }

    // ---------- Leer los archivos en segundo plano ----------

    private val hilo = Executors.newSingleThreadExecutor { r ->
        Thread({
            runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND) }
            r.run()
        }, "nepantla-biblioteca")
    }
    // Sube para que la vuelta en curso se detenga (reconstruir, o una lectura más nueva)
    private val vuelta = AtomicInteger(0)
    private var letrasPorLeer: List<LetraPorLeer> = emptyList()
    // Los que no se pudieron abrir: no se insiste hasta la próxima vez que se abra la app
    private val fallidos = HashSet<Long>()

    private fun leerArchivosEnSegundoPlano() {
        val mia = vuelta.incrementAndGet()
        hilo.execute {
            runCatching { leerArchivos { vuelta.get() == mia } }.onFailure { Log.w(TAG, "Se detuvo la lectura de archivos", it) }
        }
    }

    private fun leerArchivos(seguir: () -> Boolean) {
        val (letras, pendientes) = synchronized(candado) {
            letrasPorLeer to cargadas().values.filter { it.presente && it.lector < VERSION_LECTOR && (it.musica || it.audiolibro) && it.id !in fallidos }
                .sortedByDescending { it.agregado }
        }
        if (LetrasBiblioteca.vacia) LetrasBiblioteca.reconstruir(tablas)
        val t0 = System.nanoTime()
        val total = letras.size + if (MotorNepantla.disponible) pendientes.size else 0
        if (total == 0) { AnalisisArchivos.progreso = null; return }
        var hechos = 0
        var letrasNuevas = false
        var cambioAlgo = false
        var ultimoIndice = System.nanoTime()
        fun avanzar(n: Int) {
            hechos += n
            AnalisisArchivos.progreso = hechos to total
            // El índice de letras se rehace entero: de vez en cuando basta
            if (letrasNuevas && System.nanoTime() - ultimoIndice > 20_000_000_000L) {
                LetrasBiblioteca.reconstruir(tablas); letrasNuevas = false; ultimoIndice = System.nanoTime()
            }
        }
        try {
            // Primero las letras que cambiaron: son pocas y archivos chicos
            for (tanda in letras.chunked(TANDA)) {
                if (!seguir()) return
                val leidas = tanda.map { l -> l to l.archivos.firstNotNullOfOrNull { leerArchivoDeLetra(app, Uri.parse(it)) }?.let { letraParaGuardar(l.id, it) } }
                synchronized(candado) {
                    if (!seguir()) return
                    tablas.guardarLetrasDeArchivo(leidas.map { (l, letra) -> Triple(l.id, letra, l.firma) })
                    letrasPorLeer = letrasPorLeer - tanda.toSet()
                }
                letrasNuevas = true
                avanzar(tanda.size)
            }
            if (MotorNepantla.disponible) for (tanda in pendientes.chunked(TANDA)) {
                if (!seguir()) return
                val leidos = tanda.mapNotNull { f -> leerArchivo(f).also { if (it == null) fallidos += f.id } }
                synchronized(candado) {
                    if (!seguir()) return
                    val buenos = tablas.guardarLecturas(leidos, VERSION_LECTOR)
                    for (l in leidos) if (l.fila.id in buenos) {
                        val m = cargadas()
                        m[l.fila.id]?.let { m[l.fila.id] = it.copy(lector = VERSION_LECTOR) }
                        val antes = etiquetas.put(l.fila.id, l.etiquetas)
                        if (l.etiquetas.disco != (antes?.disco ?: 0) || l.etiquetas.tipoLanzamiento != antes?.tipoLanzamiento || l.etiquetas.medio != antes?.medio) cambioAlgo = true
                        if (l.incrustada != null) letrasNuevas = true
                    }
                }
                avanzar(tanda.size)
                publicarPerfiles()
            }
            Log.i(TAG, "Archivos leídos en segundo plano: $hechos en ${(System.nanoTime() - t0) / 1_000_000} ms")
        } finally {
            if (letrasNuevas) LetrasBiblioteca.reconstruir(tablas)
            // Si se detuvo por una lectura más nueva, esa sigue con el progreso
            if (seguir()) AnalisisArchivos.progreso = null
            if (cambioAlgo) {
                synchronized(candado) { revision++ }
                alCompletar()
            }
        }
    }

    // null = no se pudo abrir
    private fun leerArchivo(f: FilaArchivo): LecturaArchivo? {
        val uri = uriDe(f)
        val m = MotorNepantla.metadatos(app, uri) ?: return null
        fun numero(k: String) = m.largoONulo(k)?.toInt() ?: 0
        val letra = runCatching {
            app.contentResolver.openInputStream(uri)?.buffered()?.use { letraIncrustada(it) }?.let { interpretarLetra(it) }?.let { letraParaGuardar(f.id, it) }
        }.getOrNull()
        return LecturaArchivo(
            f,
            EtiquetasArchivo(
                titulo = m.textoONulo("titulo"), artista = m.textoONulo("artista"), album = m.textoONulo("album"), artistaAlbum = m.textoONulo("artista_album"),
                pista = numero("pista"), disco = numero("disco"), anio = m.textoONulo("anio"), genero = m.textoONulo("genero"),
                tipoLanzamiento = m.textoONulo("tipo_lanzamiento"), medio = m.textoONulo("medio"),
                formato = formatoDeArchivo(extensionDeNombre(f.nombre), m.textoONulo("codec")),
                frecuencia = numero("frecuencia"), bits = numero("bits"), canales = numero("canales"),
                // Sin una incrustada, la de Android o la de la carpeta, como se ve en la biblioteca
                portada = m.optBoolean("portada") || runBlocking { runCatching { Caratulas.cargar(app, f.id, 96) != null }.getOrDefault(false) }
            ),
            letra
        )
    }

    private fun publicarPerfiles() = AnalisisArchivos.publicar(synchronized(candado) {
        etiquetas.mapValues { (_, e) -> PerfilArchivo(e.formato ?: "", e.frecuencia, e.portada) }
    })

    // ---------- Reconstruir ----------

    // Olvida lo leído. Quien llama pide después una lectura completa; mientras, se sigue viendo lo de antes
    fun olvidar() {
        vuelta.incrementAndGet()
        synchronized(candado) {
            tablas.vaciar()
            filas = null
            etiquetas.clear()
            fallidos.clear()
            letrasPorLeer = emptyList()
            publicada = null
            revision++
        }
    }

    // En el mismo hilo que lee los archivos: espera su turno y no compite con él
    fun enSegundoPlano(tarea: () -> Unit) { hilo.execute { runCatching(tarea).onFailure { Log.w(TAG, "Falló una tarea de la biblioteca", it) } } }

    // La canción guardada de un archivo propio, si sigue igual. Directo de la base: la pide la cola al
    // restaurarse, y no debe esperar a que se recorran las carpetas
    fun propia(a: ArchivoEncontrado): Cancion? = tablas.igual(idArchivoPropio(a.uri), a.tamano, a.modificadoMs)?.let(::cancionDe)

    private companion object {
        const val TAG = "NepantlaBiblioteca"
        const val COMPLETA = "completa"
        const val MARCA = "mediastore_marca"
        const val GENERACION = "mediastore_generacion"
        const val TANDA = 20
    }
}
