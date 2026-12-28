package com.project.nepantla.red

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.SystemClock
import android.os.storage.StorageManager
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.util.Log
import com.project.nepantla.AnalizadorBiblioteca
import com.project.nepantla.BaseSqlAndroid
import com.project.nepantla.BibliotecaCompartida
import com.project.nepantla.Cancion
import com.project.nepantla.ClaseAnalisis
import com.project.nepantla.DiagnosticoReproduccion
import com.project.nepantla.Disponible
import com.project.nepantla.Sincronizacion
import com.project.nepantla.NivelDiag
import com.project.nepantla.OrigenDiag
import com.project.nepantla.LecturaBiblioteca
import com.project.nepantla.ReproductorNepantla
import com.project.nepantla.UrisCanciones
import com.project.nepantla.bibliotecaCargada
import com.project.nepantla.desdeCero
import com.project.nepantla.idArchivoPropio
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private const val TAG = "NepantlaRed"

// ---------- Las canciones de otro teléfono, como canciones de aquí ----------

// Su id aquí: siempre el mismo para la misma canción del mismo teléfono, así las listas y las favoritas la encuentran cuando
// vuelve. Negativo, como el de todo lo que no es de MediaStore: nada la borra ni la busca ahí
internal fun idRemoto(telefono: String, id: String): Long = idArchivoPropio("red:$telefono/$id")

private const val AUTORIDAD = "com.project.nepantla.red"
// La extensión va para el motor, que la usa de pista
internal fun uriRemota(telefono: String, id: String, extension: String?): Uri = Uri.parse("content://$AUTORIDAD/$telefono/$id" + if (extension == null) "" else ".$extension")
internal fun esUriRemota(u: Uri?): Boolean = u?.authority == AUTORIDAD

internal fun cancionRemota(telefono: String, f: FichaBiblioteca, id: String = f.id): Cancion = Cancion(
    id = idRemoto(telefono, id), titulo = f.ficha.titulo, artista = f.ficha.artista, album = f.ficha.album, fechaAgregada = f.agregada, uri = uriRemota(telefono, id, f.extension),
    duracionMs = f.ficha.duracionMs, pista = f.ficha.pista, artistaAlbum = f.ficha.artistaAlbum, disco = f.ficha.disco, tipoLanzamiento = f.tipoLanzamiento, medio = f.medio,
    // Positivo, como un ALBUM_ID, pero de 63 bits: no coincide con los de aquí
    albumId = f.album?.let { -idArchivoPropio("red-album:$telefono/$it") } ?: 0
)

// Las portadas de las canciones de otros teléfonos. Se piden al verlas
object PortadasRemotas {
    @Volatile private var control: Map<Long, () -> ByteArray?> = emptyMap()
    @Volatile private var biblioteca: (Long) -> ((Int) -> ByteArray?)? = { null }
    private val sinPortada = ConcurrentHashMap.newKeySet<Long>()

    @Volatile private var temporales: Map<Long, (Int) -> ByteArray?> = emptyMap()

    internal fun fijarTemporales(m: Map<Long, (Int) -> ByteArray?>) { temporales = m }
    internal fun fijarControl(m: Map<Long, () -> ByteArray?>) { control = m }
    internal fun fijarBiblioteca(b: (Long) -> ((Int) -> ByteArray?)?) { biblioteca = b; sinPortada.clear() }

    fun conoce(id: Long): Boolean = id < 0 && (control.containsKey(id) || temporales.containsKey(id) || biblioteca(id) != null)

    // null = no es de otro teléfono, o no contestó; vacía = no tiene
    fun leer(id: Long, lado: Int): ByteArray? {
        if (id >= 0) return null
        if (id in sinPortada) return ByteArray(0)
        val b = biblioteca(id)?.invoke(lado) ?: temporales[id]?.invoke(lado) ?: control[id]?.invoke()
        if (b?.isEmpty() == true) sinPortada += id
        // De otro teléfono y sin respuesta: vacía, para que no se busque en un archivo que no hay
        return b ?: if (conoce(id)) ByteArray(0) else null
    }
}

// ---------- Biblioteca compartida, en Android: los dos papeles ----------
class BibliotecaRemota(
    private val app: Context, private val temporales: TemporalesRed, private val avisar: (String) -> Unit = {},
    private val alCambiar: (origenes: Map<Long, String>, sincronizacion: Sincronizacion?, disponibles: Map<Long, Disponible>) -> Unit
) {
    @Volatile private var nodo: Nodo? = null
    fun conectar(n: Nodo) { nodo = n }

    private class Ayudante(c: Context) : SQLiteOpenHelper(c, File(c.noBackupFilesDir, "nepantla_red.db").path, null, TablasRed.VERSION) {
        override fun onCreate(db: SQLiteDatabase) = TablasRed.crear(BaseSqlAndroid(db))
        override fun onUpgrade(db: SQLiteDatabase, anterior: Int, nueva: Int) = desdeCero(BaseSqlAndroid(db), TablasRed::crear)
    }
    internal val tablas by lazy { TablasRed(BaseSqlAndroid(Ayudante(app).writableDatabase)) { java.util.UUID.randomUUID().toString() } }
    private val repositorio get() = BibliotecaCompartida.de(app)
    private val alcance = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    // ---------- Quien comparte ----------

    private val escuchan = ConcurrentHashMap.newKeySet<String>()
    private var vigia: Job? = null
    private var puesta: LecturaBiblioteca.Correcta? = null
    @Volatile private var avisada = -1L // hasta qué cambio se avisó

    private val dueno = DuenoBiblioteca(::alDia, ::huellasDeAqui) { id, lado -> id.toLongOrNull()?.takeIf { tablas.esMia(id) }?.let { portadaJpeg(app, it, lado) } }

    private fun huellasDeAqui(ids: List<String>): Map<String, String> {
        val mias = ids.filter(tablas::esMia).mapNotNull { it.toLongOrNull() }
        val hay = BibliotecaCompartida.fuente(app).tablas.huellasDe(mias)
        // Las que faltan se hacen aquí, cuando esté cargando; el otro vuelve a preguntar
        porHuella.addAll(mias - hay.keys)
        seguirConHuellas()
        return hay.mapKeys { it.key.toString() }
    }

    // ----- Las huellas que faltan -----
    //
    // Sacar una es decodificar la canción entera: solo cargando, de una en una, y solo de las que se parecen a otra
    private val porHuella = java.util.Collections.synchronizedSet(LinkedHashSet<Long>())
    private val hiloHuellas = Executors.newSingleThreadExecutor { Thread({ android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND); it.run() }, "nepantla-red-huellas") }
    private val haciendo = java.util.concurrent.atomic.AtomicBoolean()

    private fun seguirConHuellas() {
        if (porHuella.isEmpty() || !AnalizadorBiblioteca.cargando(app) || !haciendo.compareAndSet(false, true)) return
        hiloHuellas.execute {
            var hechas = 0
            try {
                while (AnalizadorBiblioteca.cargando(app) && nodo?.hayConectados() == true) {
                    val id = synchronized(porHuella) { porHuella.firstOrNull()?.also { porHuella.remove(it) } } ?: break
                    if (AnalizadorBiblioteca.analizarUna(app, id)) hechas++
                }
            } finally { haciendo.set(false) }
            if (hechas > 0) enHilo { if (mostradas.isNotEmpty()) publicar() }
        }
    }

    // La portada de una prestada: no por eso escucha la biblioteca
    fun portadaPrestada(id: String, d: JSONObject): JSONObject {
        if ((d.opt("id") as? String)?.let { temporales.prestadas.una(id, it) } == null) throw ErrorRemoto("SIN_PERMISO")
        return dueno.atender("biblioteca.portada", d)
    }

    fun atender(id: String, que: String, d: JSONObject): JSONObject {
        if (escuchan.add(id)) vigilar()
        return dueno.atender(que, d)
    }

    // El registro, como está la biblioteca ahora. Si nunca se leyó (la app recién instalada), se lee primero
    @Synchronized private fun alDia(): TablasRed {
        val l = repositorio.propia.value ?: runBlocking { bibliotecaCargada(app) }.let { repositorio.propia.value } ?: throw ErrorRemoto("SIN_BIBLIOTECA")
        if (l !== puesta) {
            val detalles = BibliotecaCompartida.fuente(app).detalles()
            tablas.actualizarMias(l.canciones.map { c -> fichaDeBiblioteca(c, detalles[c.id]?.let { Detalles(it.genero, it.formato, it.frecuencia, it.bits, it.tamano, it.modificado, it.extension) }) })
            puesta = l
        }
        return tablas
    }

    // Mientras alguien escucha: al cambiar la biblioteca, se le avisa y pide lo nuevo
    @Synchronized private fun vigilar() {
        if (vigia?.isActive == true) return
        vigia = alcance.launch(Dispatchers.IO) {
            repositorio.propia.collect { l ->
                if (l == null) return@collect
                runCatching {
                    val ahora = alDia().revision
                    if (ahora != avisada) escuchan.forEach { nodo?.avisar(it, "biblioteca.cambio", JSONObject().put("revision", ahora)) }
                    avisada = ahora
                }.onFailure { Log.w(TAG, "No se pudo contar el cambio", it) }
            }
        }
    }

    // ---------- Quien escucha ----------

    private class Mostrada(val id: String, var nombre: String) {
        var canciones: List<Cancion> = emptyList()
        var perdidoMs = 0L
        var sinCopiar = true    // falta ponerse al día desde que se conectó
        val idsRemotos = HashMap<Long, String>()
        var fichas: List<FichaBiblioteca> = emptyList()
        var huellas: Map<Pair<String, String>, IntArray> = emptyMap()
        var huellasPedidas = 0L
    }
    private val hilo = Executors.newSingleThreadScheduledExecutor { Thread(it, "nepantla-red-biblioteca") }
    private val mostradas = LinkedHashMap<String, Mostrada>() // Solo en `hilo`
    private val cliente by lazy { ClienteBiblioteca(tablas) { t, q, d -> (nodo ?: throw ErrorDeProtocolo("Sin red")).pedir(t, q, d, 30_000) } }
    // 60 MB: miles de portadas de lista. Es aparte de la de canciones (#4)
    private val portadas = CacheDeArchivos(File(app.cacheDir, "portadas_red")) { 60L * 1024 * 1024 }

    fun recibir(id: String, que: String) { if (que == "biblioteca.cambio") enHilo { mostradas[id]?.let { it.sinCopiar = true; copiar(it) } } }

    private fun enHilo(que: () -> Unit) { hilo.execute { runCatching(que).onFailure { Log.w(TAG, "Biblioteca", it) } } }

    // De cada foto de la red
    fun alCambiar(f: FotoRed) {
        escuchan.removeAll { id -> f.conectados[id] == null || f.datos[id]?.let { Permiso.BIBLIOTECA in f.datos.dejoA(it) } != true }
        if (escuchan.isEmpty()) synchronized(this) { vigia?.cancel(); vigia = null }
        val quiero = if (!f.datos.activo) emptyList() else f.datos.emparejados.filter { Permiso.BIBLIOTECA in f.datos.quieroDe(it) }
        // null = conectado, pero aún no dice qué deja: no se decide nada
        val estan = quiero.associate { e -> e.id to f.conectados[e.id]?.let { Permiso.BIBLIOTECA in it.deja } }
        val sabidos = quiero.filter { f.conectados[it.id]?.dicho != false }.mapTo(HashSet()) { it.id }
        val emparejados = f.datos.emparejados.mapTo(HashSet()) { it.id }
        val nombres = quiero.associate { it.id to it.nombre }
        enHilo { revisar(estan.filterKeys { it in sabidos }, nombres, emparejados) }
    }

    private var emparejadosAntes: Set<String>? = null

    private fun revisar(estan: Map<String, Boolean?>, nombres: Map<String, String>, emparejados: Set<String>) {
        var cambio = false
        // Dejó de quererse, u dejó de compartir: se va ya. Se cortó: se espera un poco
        for (m in mostradas.values.toList()) when {
            m.id !in nombres || estan[m.id] == false -> { mostradas -= m.id; cambio = true }
            m.id in estan && estan[m.id] == null && m.perdidoMs == 0L -> {
                m.perdidoMs = ahora()
                hilo.schedule({ runCatching { if (mostradas[m.id] === m && m.perdidoMs != 0L && ahora() - m.perdidoMs >= GRACIA_MS) { mostradas -= m.id; publicar() } } }, GRACIA_MS + 100, TimeUnit.MILLISECONDS)
            }
        }
        val porCopiar = ArrayList<Mostrada>()
        for ((id, si) in estan) if (si == true) {
            val m = mostradas[id]
            when {
                m == null -> Mostrada(id, nombres.getValue(id)).let { nueva ->
                    // Lo de la última vez, enseguida; después, lo que cambió
                    cargar(nueva); mostradas[id] = nueva; porCopiar += nueva; cambio = true
                }
                m.perdidoMs != 0L -> { m.perdidoMs = 0; m.sinCopiar = true; porCopiar += m }
                m.nombre != nombres[id] -> { m.nombre = nombres.getValue(id); cambio = true }
            }
        }
        if (cambio) publicar()
        porCopiar.forEach(::copiar)
        if (emparejados != emparejadosAntes) { emparejadosAntes = emparejados; tablas.quedarseCon(emparejados) }
    }

    private fun cargar(m: Mostrada) {
        m.idsRemotos.clear()
        m.fichas = tablas.suyas(m.id)
        m.canciones = m.fichas.map { f -> cancionRemota(m.id, f).also { c -> m.idsRemotos[c.id] = f.id; UrisCanciones.registrar(c.id, c.uri) } }
    }

    private fun copiar(m: Mostrada) {
        if (!m.sinCopiar || m.perdidoMs != 0L) return
        // Desde antes de la primera respuesta: el otro teléfono puede tardar en leer la suya
        decir(m, Sincronizacion.Paso.COPIANDO)
        var bien = true
        val cambio = try {
            cliente.ponerAlDia(m.id) { a -> decir(m, Sincronizacion.Paso.COPIANDO, a) }.also { m.sinCopiar = false }
        } catch (e: Exception) {
            // Se cortó a medias: lo que llegó está guardado, y sigue desde ahí. Si solo falló, otra vez en un rato
            Log.w(TAG, "No se terminó de copiar la biblioteca: ${e.message}")
            hilo.schedule({ runCatching { if (mostradas[m.id] === m) copiar(m) } }, REINTENTO_MS, TimeUnit.MILLISECONDS)
            bien = false
            true
        }
        // Al día es cuando ya se ven en la lista, no cuando terminaron de llegar
        try { if (cambio) { cargar(m); publicar() } } finally { decir(m, if (bien) Sincronizacion.Paso.AL_DIA else Sincronizacion.Paso.REINTENTANDO) }
    }

    private fun decir(m: Mostrada, paso: Sincronizacion.Paso, avance: Float = 0f) {
        sincronizacion = Sincronizacion(m.nombre, paso, avance, m.fichas.size)
        contar()
    }

    @Volatile private var origenes: Map<Long, String> = emptyMap()
    private var sincronizacion: Sincronizacion? = null
    private var disponibles: Map<Long, Disponible> = emptyMap()
    private fun contar() = alCambiar(origenes, sincronizacion.takeIf { mostradas.isNotEmpty() }, disponibles)

    // Para saber qué copia tocar sin esperar a nada: se arma en cada publicación
    private class Eleccion(val junta: Junta, val conectados: Set<String>)
    @Volatile private var elecciones: Map<Long, Eleccion> = emptyMap()
    @Volatile var preferirMejor: Boolean = AjustesRed(app).preferirMejor
        set(v) { field = v; ajustes.preferirMejor = v }
    private var avisoPesada = 0L

    // La copia que toca de esta canción, si no es la que dice la fila. En el hilo principal: solo mira lo que ya se sabe
    fun elegir(id: Long, bluetooth: Boolean): Uri? {
        val e = elecciones[id] ?: return null
        val c = elegirCopia(e.junta, e.conectados, bluetooth, preferirMejor) ?: return null
        // Por Bluetooth y sin una ligera: llegará, pero le cuesta más
        if (bluetooth && !preferirMejor && e.junta.propia == null && !c.ficha.conPerdida && c.ficha.tamano > PESADA && (avisoPesada == 0L || ahora() - avisoPesada > 10 * 60_000L)) {
            avisoPesada = ahora()
            avisar("No hay una versión ligera de «${c.ficha.ficha.titulo}»: puede tardar un poco")
        }
        return uriRemota(c.telefono, c.ficha.id, c.ficha.extension)
    }

    private var idsDeQuien: Map<Long, String> = emptyMap() // canción → teléfono, también las que no salen

    private fun publicar() {
        // Lo de aquí, contado igual que lo de los demás
        val l = repositorio.propia.value
        // Con las pistas de los discos en un solo archivo (.cue, ISO): el otro puede tener ese disco en canciones
        val pistas = l?.cue.orEmpty().flatMap { it.pistas }
        val porId = (l?.canciones.orEmpty() + pistas).associateBy { it.id.toString() }
        val virtuales = pistas.mapTo(HashSet()) { it.id }
        val detalles = if (mostradas.isEmpty()) emptyMap() else BibliotecaCompartida.fuente(app).detalles()
        val propias = porId.values.map { c -> fichaDeBiblioteca(c, detalles[UrisCanciones.archivoDe(c.id)]?.let { Detalles(it.genero, it.formato, it.frecuencia, it.bits, if (c.id in virtuales) 0 else it.tamano, it.modificado, it.extension) }) }
        val remotas = mostradas.values.flatMap { m -> m.fichas.map { CopiaRemota(m.id, it) } }
        val huellas = HashMap<String, IntArray?>()
        val huellasDeAqui by lazy { BibliotecaCompartida.fuente(app).tablas.analisis(ClaseAnalisis.HUELLA) }
        val plan = juntarRepetidas(propias, remotas) { t, f ->
            if (t == null) huellas.getOrPut(f.id) { HuellaDeAudio.leer(huellasDeAqui[f.id.toLong()]) } else mostradas[t]?.huellas?.get(f.id to "${f.modificado}")
        }
        val albumes = albumesDeAqui(plan)

        // Lo que sale en la lista, y lo que no sale pero se encuentra
        val lista = ArrayList<Cancion>(); val nuevos = HashMap<Long, String>(); val deQuien = HashMap<Long, Pair<String, String>>()
        val eleccion = HashMap<Long, Eleccion>(); val hay = HashMap<Long, Disponible>(); val alias = HashMap<Long, Cancion>()
        val conectados = mostradas.values.filter { it.perdidoMs == 0L }.mapTo(HashSet()) { it.id }
        val canciones = mostradas.values.associate { m -> m.id to m.canciones.associateBy { m.idsRemotos.getValue(it.id) } }
        fun remota(r: CopiaRemota) = canciones.getValue(r.telefono).getValue(r.ficha.id)
        for (r in remotas) remota(r).let { deQuien[it.id] = r.telefono to r.ficha.id }
        for (j in plan.juntas) {
            val p = j.principal
            if (p != null) {
                val aqui = p.ficha.album?.let { albumes[p.telefono to it] }?.toLongOrNull()
                val c = remota(p).let { if (aqui != null) it.copy(albumId = aqui) else it }
                lista += c
                nuevos[c.id] = mostradas.getValue(p.telefono).nombre
                if (j.copias.size > 1) eleccion[c.id] = Eleccion(j, conectados)
            } else if (j.copias.isNotEmpty()) {
                val c = porId.getValue(j.propia!!.id)
                eleccion[c.id] = Eleccion(j, conectados)
                mejorDisponible(j, conectados)?.let { hay[c.id] = Disponible(textoDeCalidad(it.ficha), mostradas.getValue(it.telefono).nombre, remota(it)) }
            }
        }
        for ((r, j) in plan.ocultas) {
            val id = canciones[r.first]?.get(r.second)?.id ?: continue
            // Con su propio id (una lista puede tener las dos), pero suena el archivo de aquí
            val suya = remota(CopiaRemota(r.first, j.copias.first { it.remota.telefono == r.first && it.remota.ficha.id == r.second }.remota.ficha))
            alias[id] = j.propia?.let { p -> porId[p.id]?.let { suya.copy(uri = it.uri, tramo = it.tramo) } } ?: suya.also { nuevos[id] = mostradas.getValue(r.first).nombre }
            eleccion[id] = Eleccion(j, conectados)
        }
        for ((t, id) in plan.discos) canciones[t]?.get(id)?.let { alias[it.id] = it; nuevos[it.id] = mostradas.getValue(t).nombre }

        // Solo se van las de un teléfono que se fue: una repetida que deja de salir sigue sonando
        val seFueron = idsDeQuien.keys - deQuien.keys
        idsDeQuien = deQuien.mapValues { it.value.first }
        // Las que llegan, ya con su etiqueta; las que se van, sin quedarse un momento como si fueran de aquí
        origenes = origenes + nuevos
        disponibles = hay
        elecciones = eleccion
        contar()
        PortadasRemotas.fijarBiblioteca { id -> deQuien[id]?.let { (t, suyo) -> { lado -> portada(t, suyo, lado) } } }
        runBlocking { repositorio.fijarRemotas(lista, alias) }
        origenes = nuevos
        contar()
        if (seFueron.isNotEmpty()) Handler(Looper.getMainLooper()).post {
            // Si vuelve mientras termina la que suena, se queda
            ReproductorNepantla.activo?.get()?.quitarDeLaFila { i -> esUriRemota(i.localConfiguration?.uri) && i.mediaId.toLongOrNull().let { it in seFueron && it !in idsDeQuien } }
        }
        Log.i(TAG, "Biblioteca: ${propias.size} de aquí, ${remotas.size} de otros, ${plan.ocultas.size + plan.discos.size} repetidas, ${plan.dudosas.size} sin confirmar, ${hay.size} mejores allá")
        pedirHuellas(plan)
        mirarLasDeAqui(l)
    }

    // Para confirmar las que se parecen: las del otro se le piden, y las de aquí se hacen
    private fun pedirHuellas(plan: PlanDeRepetidas) {
        if (plan.dudosas.isEmpty()) return
        var llegaron = false
        for ((t, l) in plan.dudosas.groupBy { it.second.telefono }) {
            val m = mostradas[t] ?: continue
            if (m.huellas.isEmpty()) m.huellas = leerHuellas(t).also { if (it.isNotEmpty()) llegaron = true }
            val faltan = l.map { it.second.ficha }.distinctBy { it.id }.filter { (it.id to "${it.modificado}") !in m.huellas }
            if (faltan.isEmpty() || m.perdidoMs != 0L || m.huellasPedidas != 0L && ahora() - m.huellasPedidas < HUELLAS_CADA_MS) continue
            m.huellasPedidas = ahora()
            try {
                for (tanda in faltan.chunked(HUELLAS_POR_VEZ)) {
                    val r = cliente.huellas(t, tanda.map { it.id })
                    for (f in tanda) r[f.id]?.let { tablas.ponerHuella(t, f.id, "${f.modificado}", it); llegaron = true }
                }
            } catch (e: Exception) { Log.i(TAG, "Sin huellas por ahora: ${e.message}") }
            if (llegaron) m.huellas = leerHuellas(t)
        }
        // De un trozo de archivo no se saca huella
        val deAqui = plan.dudosas.map { it.first.id.toLong() }.filterTo(HashSet()) { UrisCanciones.archivoDe(it) == it }
        porHuella.addAll(deAqui - BibliotecaCompartida.fuente(app).tablas.huellasDe(deAqui).keys)
        seguirConHuellas()
        if (llegaron) enHilo { publicar() }
        // Lo que el otro no tenía todavía
        else {
            otraVez?.cancel(false) // Una sola pendiente, aunque se publique muchas veces
            otraVez = hilo.schedule({ runCatching { if (mostradas.isNotEmpty()) publicar() } }, HUELLAS_CADA_MS, TimeUnit.MILLISECONDS)
        }
    }

    private var otraVez: java.util.concurrent.ScheduledFuture<*>? = null

    private fun leerHuellas(telefono: String): Map<Pair<String, String>, IntArray> =
        tablas.huellas(telefono).mapNotNull { (k, v) -> HuellaDeAudio.leer(v)?.let { k to it } }.toMap()

    // Si cambia la biblioteca de aquí mientras se ve la de otro, se vuelve a juntar
    private var vigiaDeAqui: Job? = null
    private fun mirarLasDeAqui(vista: LecturaBiblioteca.Correcta?) {
        if (mostradas.isEmpty()) { vigiaDeAqui?.cancel(); vigiaDeAqui = null; return }
        if (vigiaDeAqui?.isActive == true) return
        vigiaDeAqui = alcance.launch { repositorio.propia.collect { if (it !== vista) enHilo { publicar() } } }
    }

    // ---------- Escuchar: el archivo que lee el motor (#4) ----------

    private val ajustes = AjustesRed(app)
    private val carpeta = File(app.cacheDir, "canciones_red")
    // El tope elegido, sin dejar el teléfono sin espacio
    internal val canciones = CacheDeCanciones(carpeta) { minOf(ajustes.cache, ocupado() + app.cacheDir.usableSpace - RESERVA) }
    // Lo que ocupan de verdad: los archivos tienen huecos
    private fun ocupado() = carpeta.listFiles().orEmpty().sumOf { f -> runCatching { Os.stat(f.path).st_blocks * 512 }.getOrDefault(0) }

    private class EnUso(val cancion: CancionRemota, val copia: CopiaDeCancion) { var veces = 0 }
    private val abiertas = HashMap<String, EnUso>()

    // Por qué no sonó la última que falló, para el aviso y el diagnóstico
    @Volatile var ultimoFallo: String? = null
        private set
    private fun anotar(que: String, texto: String) {
        Log.i(TAG, texto)
        Handler(Looper.getMainLooper()).post { DiagnosticoReproduccion.registrar("RED", NivelDiag.INFO, que, texto, OrigenDiag.APLICACION) }
    }

    // ¿Sirve en este teléfono leer un archivo por partes? Se prueba una vez, con datos inventados: hay fabricantes donde se abre
    // pero no se puede leer
    private val porPartes: Boolean by lazy {
        val esperado = ByteArray(700_000) { (it * 31 + it / 251).toByte() }
        val hilo = HandlerThread("nepantla-red-prueba").apply { start() }
        val prueba = java.util.concurrent.CompletableFuture<Boolean>()
        Thread({
            prueba.complete(runCatching {
                app.getSystemService(StorageManager::class.java).openProxyFileDescriptor(ParcelFileDescriptor.MODE_READ_ONLY, object : ProxyFileDescriptorCallback() {
                    override fun onGetSize() = esperado.size.toLong()
                    override fun onRead(desde: Long, n: Int, b: ByteArray): Int {
                        val k = minOf(n.toLong(), esperado.size - desde).toInt().coerceAtLeast(0)
                        esperado.copyInto(b, 0, desde.toInt(), desde.toInt() + k)
                        return k
                    }
                    override fun onRelease() { hilo.quitSafely() }
                }, Handler(hilo.looper)).use { fd ->
                    val canal = FileInputStream(fd.fileDescriptor).channel
                    // El final, el principio y todo: como lee el motor
                    val fin = ByteBuffer.allocate(100).also { canal.read(it, esperado.size - 100L) }
                    val todo = ByteBuffer.allocate(esperado.size)
                    while (todo.hasRemaining()) if (canal.read(todo, todo.position().toLong()) <= 0) break
                    fd.statSize == esperado.size.toLong() && fin.array().contentEquals(esperado.copyOfRange(esperado.size - 100, esperado.size)) && todo.array().contentEquals(esperado)
                }
            }.onFailure { Log.w(TAG, "Prueba de lectura por partes", it) }.getOrDefault(false))
        }, "nepantla-red-prueba-leer").apply { isDaemon = true }.start()
        runCatching { prueba.get(3, TimeUnit.SECONDS) }.getOrDefault(false).also { anotar("LECTURA_POR_PARTES", if (it) "Sirve en este teléfono" else "No sirve en este teléfono: las canciones se bajan enteras antes de sonar") }
    }

    private fun enUso(telefono: String, p: PedidoArchivo, copia: CopiaDeCancion) =
        EnUso(CancionRemota(copia, p, { (nodo ?: throw ErrorDeProtocolo("Sin red")).abrirCanal(telefono) }, { nodo?.conectadoA(telefono) == true }), copia)
    private fun soltar(u: EnUso, clave: String, alUltimo: () -> Unit) = synchronized(abiertas) {
        if (--u.veces == 0) { abiertas -= clave; u.cancion.close(); u.copia.close(); alUltimo() }
    }

    // Bloqueante: baja entera una prestada antes de que le toque (la fiesta). true = ya está, o ya no hace falta
    fun adelantar(telefono: String, id: String, sigue: () -> Boolean): Boolean {
        val p = temporales.recibidas.una(telefono, id)?.pedido ?: return true
        val clave = "$telefono/$id/${p.version}"
        val u = synchronized(abiertas) {
            abiertas.getOrPut(clave) {
                val copia = temporales.cache.abrir(telefono, p)
                if (copia.completa) { copia.close(); temporales.cache.soltar(telefono, p); return true }
                enUso(telefono, p, copia)
            }.also { it.veces++ }
        }
        try {
            val b = ByteArray(TROZO); var en = 0L
            while (en < p.tamano) {
                if (!sigue()) return false
                en += u.cancion.leer(en, b, 0, b.size).also { if (it < 0) return false }
            }
            return true
        } catch (e: IOException) {
            return false
        } finally { soltar(u, clave) { temporales.cache.soltar(telefono, p) } }
    }

    // Bloqueante, pero corto: la descarga va por su cuenta. FileNotFoundException si no se puede
    fun abrir(telefono: String, id: String): ParcelFileDescriptor {
        // La prestada primero: de una biblioteca que ya no se comparte puede quedar una copia vieja
        val temporal = temporales.recibidas.una(telefono, id)
        val canciones = if (temporal != null) temporales.cache else canciones
        val p = (temporal ?: tablas.suya(telefono, id))?.pedido ?: throw FileNotFoundException("No está en la biblioteca del otro teléfono")
        val clave = "$telefono/$id/${p.version}"
        val turno = turnoDeAbrir.get()
        val u = synchronized(abiertas) {
            abiertas.getOrPut(clave) {
                val copia = canciones.abrir(telefono, p)
                // Entera: es un archivo como cualquiera (si la caché lo borra mientras suena, sigue sonando)
                if (copia.completa) {
                    copia.close(); canciones.soltar(telefono, p)
                    return ParcelFileDescriptor.open(copia.archivo, ParcelFileDescriptor.MODE_READ_ONLY)
                }
                enUso(telefono, p, copia)
            }.also { it.veces++ }
        }
        fun soltar() = soltar(u, clave) { canciones.soltar(telefono, p) }
        // Entera antes de tocarla. Si mientras tanto se pide otra canción, se deja
        fun entera(): ParcelFileDescriptor {
            try {
                val b = ByteArray(TROZO); var en = 0L
                while (en < p.tamano) {
                    if (turnoDeAbrir.get() != turno) throw IOException("Se pidió otra canción")
                    en += u.cancion.leer(en, b, 0, b.size).also { if (it < 0) throw EOFException() }
                }
                return ParcelFileDescriptor.open(u.copia.archivo, ParcelFileDescriptor.MODE_READ_ONLY)
            } catch (e: IOException) {
                fallo(telefono, u.cancion.motivo ?: e.message)
                throw FileNotFoundException("No llegó del otro teléfono: $ultimoFallo")
            } finally { soltar() }
        }
        if (!porPartes) return entera()
        // Cada uno con su hilo: una lectura que espera a la red no hace esperar a otra canción
        val hilo = HandlerThread("nepantla-red-leer").apply { start() }
        try {
            return app.getSystemService(StorageManager::class.java).openProxyFileDescriptor(ParcelFileDescriptor.MODE_READ_ONLY, object : ProxyFileDescriptorCallback() {
                override fun onGetSize(): Long = p.tamano
                override fun onRead(desde: Long, n: Int, b: ByteArray): Int {
                    var hechos = 0
                    // Para toda la lectura, no para cada parte: el motor cuenta desde que la pidió
                    val limite = SystemClock.elapsedRealtime() + CancionRemota.ESPERA_LECTURA_MS
                    // Android da por final una lectura corta
                    while (hechos < n) {
                        val k = try { u.cancion.leer(desde + hechos, b, hechos, n - hechos, limite - SystemClock.elapsedRealtime()) } catch (e: IOException) {
                            fallo(telefono, u.cancion.motivo ?: e.message)
                            throw ErrnoException("read", OsConstants.EIO)
                        }
                        if (k < 0) break
                        hechos += k
                    }
                    return hechos
                }
                override fun onRelease() { soltar(); hilo.quitSafely() }
            }, Handler(hilo.looper))
        } catch (e: Exception) {
            anotar("LECTURA_POR_PARTES", "No se pudo abrir: ${e.message}")
            hilo.quitSafely()
            return entera()
        }
    }

    private var recopiada = 0L

    // El motor vuelve a leer varias veces antes de rendirse: se cuenta una
    @Synchronized private fun fallo(telefono: String, motivo: String?) {
        if (motivo != ultimoFallo) anotar("DESCARGA", "No llegó del otro teléfono: $motivo")
        ultimoFallo = motivo
        // La copia de su biblioteca no coincide con lo que él tiene. Si creía estar al día, solo se arregla copiándola entera
        if ((motivo == "CAMBIO" || motivo == "NO_ESTA") && (recopiada == 0L || ahora() - recopiada > RECOPIAR_MS)) {
            recopiada = ahora()
            enHilo { mostradas[telefono]?.let { tablas.olvidarMarca(telefono); it.sinCopiar = true; copiar(it) } }
        }
    }

    // Lo que se sabe de una canción sin pedirla: abrir cada una de un álbum solo para decir «FLAC» sería empezar a bajarlas todas
    fun ficha(uri: Uri): FichaBiblioteca? = uri.pathSegments.takeIf { it.size == 2 }?.let { (telefono, id) -> id.substringBefore('.').let { temporales.recibidas.una(telefono, it) ?: tablas.suya(telefono, it) } }

    // Para prestárselas al que se controla: las de aquí con esos ids
    fun paraPrestar(telefono: String, ids: List<String?>): List<FichaBiblioteca?> {
        val t = runCatching(::alDia).getOrNull() ?: return ids.map { null }
        return ids.map { id -> id?.let(t::mia)?.takeIf { temporales.prestadas.poner(telefono, it) } }
    }

    @Volatile internal var acompanante: (telefono: String, p: PedidoArchivo) -> Uri? = { _, _ -> null }

    // Una canción de aquí, para otro teléfono
    fun abrirParaMandar(id: String, p: PedidoArchivo): ArchivoAbierto {
        // Lo que acompaña a una canción que se envía: solo con la clave que se le dio a ese teléfono
        val uri = if (p.id.startsWith("x")) acompanante(id, p) ?: throw ErrorRemoto("NO_ESTA") else {
            // Solo lo que se comparte, y el mismo archivo que se contó
            val f = tablas.mia(p.id) ?: throw ErrorRemoto("NO_ESTA")
            if (f.pedido != p) throw ErrorRemoto("CAMBIO")
            UrisCanciones.de(p.id.toLong())
        }
        val fd = app.contentResolver.openFileDescriptor(uri, "r") ?: throw ErrorRemoto("NO_SE_PUEDE")
        return object : ArchivoAbierto {
            private val canal = FileInputStream(fd.fileDescriptor).channel
            override val tamano = fd.statSize
            override val vale get() = nodo?.leDejo(id)?.contains(Permiso.BIBLIOTECA) == true || if (p.id.startsWith("x")) temporales.prestadas.hay(id) else temporales.prestadas.una(id, p.id) != null
            override fun leer(posicion: Long, destino: ByteArray, n: Int): Int = canal.read(ByteBuffer.wrap(destino, 0, n), posicion)
            override fun close() = fd.close()
        }
    }

    fun cacheUsada(): Long = canciones.usado()
    var cacheMaxima: Long
        get() = ajustes.cache
        set(v) { ajustes.cache = v; canciones.recortar() }
    fun vaciarCache() { canciones.vaciar(); portadas.vaciar() }

    private fun portada(telefono: String, id: String, lado: Int): ByteArray? {
        val clave = "$telefono/$id/$lado"
        portadas.leer(clave)?.let { return it }
        return cliente.portada(telefono, id, lado)?.also { if (it.isNotEmpty()) portadas.guardar(clave, it) }
    }

    private fun ahora() = SystemClock.elapsedRealtime()

    companion object {
        // Sube cada vez que el reproductor pide otra canción: la que se estaba bajando entera ya no interesa
        val turnoDeAbrir = java.util.concurrent.atomic.AtomicInteger()
        private const val RESERVA = 500L * 1024 * 1024
        private const val RECOPIAR_MS = 60_000L
        private const val PESADA = 15L * 1024 * 1024
        private const val HUELLAS_CADA_MS = 10 * 60_000L
        private const val GRACIA_MS = 5_000L
        private const val REINTENTO_MS = 15_000L
    }
}

internal class Detalles(val genero: String?, val formato: String?, val frecuencia: Int, val bits: Int, val tamano: Long, val modificado: Long, val extension: String)

// Lo que se cuenta de una canción propia. Ni su ruta ni el nombre del archivo
internal fun fichaDeBiblioteca(c: Cancion, d: Detalles?) = FichaBiblioteca(
    fichaDe(c, conId = true).let { it.copy(titulo = limpiarTexto(it.titulo), artista = limpiarTexto(it.artista), album = limpiarTexto(it.album), artistaAlbum = it.artistaAlbum?.let(::limpiarTexto)) },
    album = c.albumId.takeIf { it > 0 }?.toString(), genero = d?.genero, agregada = c.fechaAgregada, tipoLanzamiento = c.tipoLanzamiento, medio = c.medio,
    formato = d?.formato, frecuencia = d?.frecuencia ?: 0, bits = d?.bits ?: 0, tamano = d?.tamano ?: 0,
    modificado = d?.modificado ?: 0, extension = d?.extension?.ifEmpty { null }
)
