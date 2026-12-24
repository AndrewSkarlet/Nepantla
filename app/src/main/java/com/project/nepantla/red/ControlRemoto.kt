package com.project.nepantla.red

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.MediaItem
import com.project.nepantla.BibliotecaCompartida
import com.project.nepantla.Cancion
import com.project.nepantla.DatosBiblioteca
import com.project.nepantla.PlaybackService
import com.project.nepantla.ReproductorEnUso
import com.project.nepantla.ReproductorNepantla
import com.project.nepantla.bibliotecaCargada
import com.project.nepantla.mediaItemDe
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

private const val TAG = "NepantlaRed"

// ---------- Control remoto: los dos papeles, en Android ----------
//
// Anfitrión: contesta a quien tiene permiso y le cuenta lo que cambia. Control: mientras hay conexión, la sesión de Media3
// usa ReproductorRemoto en lugar del reproductor de aquí; la pantalla y la notificación no notan la diferencia.
class ControlRemoto(
    private val app: Context, private val biblioteca: BibliotecaRemota, temporales: TemporalesRed, private val avisar: (String) -> Unit,
    // Las de aquí que en el otro teléfono suenan prestadas
    private val alPrestar: (Set<Long>) -> Unit
) {
    private val principal = Handler(Looper.getMainLooper())
    @Volatile private var nodo: Nodo? = null

    fun conectar(n: Nodo) { nodo = n }

    // De cada foto de la red: quién me puede controlar y a quién controlo
    fun alCambiar(f: FotoRed) {
        for (id in seguidos) if (f.conectados[id] == null || f.datos[id]?.let { Permiso.CONTROL in f.datos.dejoA(it) } != true) dejarDeSeguir(id)
        val nuevo = f.datos.emparejados.firstOrNull { e -> Permiso.CONTROL in f.datos.quieroDe(e) && f.conectados[e.id]?.deja?.contains(Permiso.CONTROL) == true }
        val quiero = f.datos.activo && f.datos.emparejados.any { Permiso.CONTROL in f.datos.quieroDe(it) }
        hilo.execute { runCatching { revisar(nuevo?.id, nuevo?.nombre ?: "", quiero) }.onFailure { Log.w(TAG, "Control", it) } }
    }

    // ---------- Anfitrión ----------

    private val seguidos = ConcurrentHashMap.newKeySet<String>()
    private val tocador = TocadorAndroid(app, temporales, ::contar)
    private val anfitrion = AnfitrionControl(tocador) { id, q, d -> nodo?.avisar(id, q, d) }
    private val cuenta = Executors.newSingleThreadScheduledExecutor { Thread(it, "nepantla-red-contar") }
    private val porContar = AtomicBoolean()
    private var latido: ScheduledFuture<*>? = null

    fun atender(id: String, que: String, d: JSONObject): JSONObject {
        if (que == "control.seguir" && seguidos.add(id)) atenderAlguien(true)
        return anfitrion.atender(id, que, d)
    }

    // Los cambios vienen en ráfaga (una fila nueva son varios): se cuentan juntos
    private fun contar() {
        if (seguidos.isEmpty() || !porContar.compareAndSet(false, true)) return
        cuenta.schedule({ porContar.set(false); runCatching { anfitrion.cambio() } }, 60, TimeUnit.MILLISECONDS)
    }

    private fun dejarDeSeguir(id: String) {
        anfitrion.seVa(id)
        if (seguidos.remove(id) && seguidos.isEmpty()) atenderAlguien(false)
    }

    @Synchronized private fun atenderAlguien(si: Boolean) {
        tocador.sostener(si)
        latido?.cancel(false)
        // También sin cambios: corrige la posición y le dice al control que esto sigue vivo
        latido = if (si) cuenta.scheduleWithFixedDelay({ runCatching { anfitrion.cambio() } }, LATIDO_MS, LATIDO_MS, TimeUnit.MILLISECONDS) else null
    }

    // ---------- Control ----------

    // Todo lo de abajo, en este hilo: las órdenes salen de una en una y en el orden en que se dieron
    private val hilo = Executors.newSingleThreadScheduledExecutor { Thread(it, "nepantla-red-control") }
    private class Controlado(val id: String, val nombre: String, val cliente: ClienteControl, val reproductor: ReproductorRemoto) {
        var puesto = false
        var perdidoMs = 0L // desde cuándo no hay conexión; 0 = la hay
        var vista: VistaControl? = null
        var falloMs = 0L   // la última fila que no se pudo poner
    }
    @Volatile private var actual: Controlado? = null
    private var vigia: ScheduledFuture<*>? = null

    fun recibir(id: String, que: String, d: JSONObject) { actual?.takeIf { it.id == id }?.cliente?.recibir(que, d) }

    private fun revisar(id: String?, nombre: String, quiero: Boolean) {
        val a = actual
        when {
            // Se dejó de querer, o se cambió de teléfono
            a != null && (!quiero || id != null && id != a.id) -> { soltar(a); revisar(id, nombre, quiero) }
            a == null && id != null -> empezar(id, nombre)
            a != null && id == null && a.perdidoMs == 0L -> {
                a.perdidoMs = ahora()
                principal.post { a.reproductor.seCorto() }
                hilo.schedule({ if (actual === a && a.perdidoMs != 0L && ahora() - a.perdidoMs >= GRACIA_MS) soltar(a) }, GRACIA_MS + 100, TimeUnit.MILLISECONDS)
            }
            a != null && id != null && a.perdidoMs != 0L -> { a.perdidoMs = 0; seguir(a) }
        }
    }

    private fun empezar(id: String, nombre: String) {
        lateinit var a: Controlado
        // Llega en el hilo que lee la red: la vista se arma en el de aquí
        val cliente = ClienteControl({ q, d, ms -> (nodo ?: throw ErrorDeProtocolo("Sin red")).pedir(id, q, d, ms) }, ::ahora) { hilo.execute { runCatching { if (actual === a) mostrar(a) } } }
        a = Controlado(id, nombre, cliente, ReproductorRemoto { o, alTerminar -> mandar(a, o, alTerminar) })
        actual = a
        seguir(a)
        vigia?.cancel(false)
        // El anfitrión cuenta algo cada 5 s: si no llega nada, o es de una fila que no se tiene, se pide todo de nuevo
        vigia = hilo.scheduleWithFixedDelay({
            if (actual === a && a.perdidoMs == 0L && ahora() - (a.cliente.foto?.alMs ?: 0) > 3 * LATIDO_MS) seguir(a)
        }, 3 * LATIDO_MS, LATIDO_MS, TimeUnit.MILLISECONDS)
    }

    private fun seguir(a: Controlado) {
        runCatching { a.cliente.seguir(); mostrar(a) }.onFailure { Log.w(TAG, "No se pudo seguir a ${a.id.take(6)}: ${it.message}") }
    }

    // Arrastrar la barra pide muchos niveles seguidos: solo se manda el último
    private val volumenes = java.util.concurrent.atomic.AtomicInteger()

    private fun mandar(a: Controlado, o: Orden, alTerminar: (Boolean) -> Unit) {
        val dada = ahora()
        val turno = if (o is Orden.Volumen) volumenes.incrementAndGet() else 0
        hilo.execute {
            if (o is Orden.Volumen && turno != volumenes.get()) { principal.post { alTerminar(true) }; return@execute }
            // «Tocar esta lista» son varias órdenes seguidas: si la lista no se pudo poner, las que venían con ella tampoco valen
            val vale = actual === a && a.perdidoMs == 0L && (a.falloMs == 0L || dada > a.falloMs)
            val hecha = vale && try {
                val faltan = a.cliente.ordenar(conPrestadas(a.id, o))
                if (faltan > 0) avisar(if (faltan == 1) "Una canción no está en ${a.nombre}" else "$faltan canciones no están en ${a.nombre}")
                true
            } catch (e: ErrorRemoto) {
                if (o is Orden.Poner) a.falloMs = ahora()
                when (e.clave) {
                    "NO_ESTA" -> avisar("Esa canción no está en ${a.nombre}")
                    "CAMBIO" -> Unit // La fila ya era otra: la nueva viene en camino
                    "VOLUMEN" -> avisar("${a.nombre} no cambió su volumen: Android no lo dejó")
                    else -> avisar("${a.nombre} no pudo hacerlo (${e.clave})")
                }
                false
            } catch (e: Exception) {
                if (o is Orden.Poner) a.falloMs = ahora()
                Log.w(TAG, "Orden sin contestar: ${o::class.simpleName}: ${e.message}")
                false // Sin conexión: se ve en la pantalla
            }
            runCatching { mostrar(a) }
            principal.post { alTerminar(hecha) }
        }
    }

    // Cada canción de aquí, con lo necesario para que el anfitrión la pida si no la tiene
    private fun conPrestadas(id: String, o: Orden): Orden {
        fun de(l: List<Ficha>): List<Ficha> = biblioteca.paraPrestar(id, l.map { it.aqui }).let { p -> l.mapIndexed { i, f -> p[i]?.let { f.copy(presta = it) } ?: f } }
        return when (o) { is Orden.Poner -> o.copy(canciones = de(o.canciones)); is Orden.Agregar -> o.copy(canciones = de(o.canciones)); else -> o }
    }

    // ----- La vista: cada canción, la de esta biblioteca si está -----

    private var buscador: Pair<DatosBiblioteca, MismaCancion<Cancion>>? = null
    private fun aqui(): MismaCancion<Cancion> {
        val datos = runBlocking { bibliotecaCargada(app) }
        buscador?.takeIf { it.first.porIdPropias === datos.porIdPropias }?.let { return it.second }
        // Las de este teléfono primero: entre dos iguales gana la primera
        return MismaCancion(datos.porIdPropias.values.sortedBy { it.id in datos.remotas }.map { it to fichaDe(it, conId = false) }).also { buscador = datos to it }
    }

    private fun mostrar(a: Controlado) {
        val foto = a.cliente.foto ?: return
        val v = a.vista?.takeIf { it.foto.fila === foto.fila }?.let { VistaControl(foto, it.items) } ?: run {
            val m = aqui()
            val ajenas = HashMap<Long, Cancion>()
            val portadas = HashMap<Long, () -> ByteArray?>()
            val items: List<MediaItem> = foto.fila.map { f ->
                mediaItemDe(m.buscar(f, conId = false) ?: ajena(a.id, f).also { c ->
                    ajenas[c.id] = c
                    f.id?.let { id -> portadas[c.id] = { if (actual === a) a.cliente.portada(id) else null } }
                })
            }
            PortadasRemotas.fijarControl(portadas)
            BibliotecaCompartida.de(app).fijarAjenas("control", ajenas)
            alPrestar(foto.fila.indices.filter { foto.fila[it].temporal }.mapNotNullTo(HashSet()) { items[it].mediaId.toLongOrNull()?.takeIf { id -> id !in ajenas } })
            VistaControl(foto, items)
        }
        a.vista = v
        principal.post {
            if (actual !== a) return@post
            a.reproductor.poner(v)
            if (!a.puesto) { a.puesto = true; ReproductorEnUso.remoto = a.reproductor; PlaybackService.usarRemoto(a.reproductor) }
        }
    }

    private fun ajena(de: String, f: Ficha) = cancionRemota(de, FichaBiblioteca(f.id?.let { f } ?: f.copy(id = "0")), f.id ?: "${f.titulo}/${f.artista}/${f.album}")

    // Vuelve el reproductor de este teléfono, en pausa y donde estaba
    private fun soltar(a: Controlado) {
        if (actual !== a) return
        actual = null
        vigia?.cancel(false); vigia = null
        principal.post { if (ReproductorEnUso.remoto === a.reproductor) { ReproductorEnUso.remoto = null; PlaybackService.usarRemoto(null) } }
        PortadasRemotas.fijarControl(emptyMap())
        BibliotecaCompartida.de(app).fijarAjenas("control", emptyMap())
        alPrestar(emptySet())
    }

    // «Enviar a este teléfono»: lo que suena allá sigue aquí, en la misma posición, y se deja de controlar
    fun traerAqui() = hilo.execute {
        runCatching {
            val a = actual ?: return@execute
            val foto = a.cliente.foto ?: return@execute
            val m = aqui()
            val halladas = foto.fila.map { m.buscar(it, conId = false) }
            if (halladas.getOrNull(foto.estado.indice) == null) return@execute avisar("Esa canción no está en este teléfono")
            val items = halladas.filterNotNull().map { mediaItemDe(it) }
            val indice = halladas.take(foto.estado.indice).count { it != null }
            a.cliente.ordenar(Orden.Pausar)
            // Después de pausar: la posición exacta en la que quedó
            val ms = a.cliente.foto?.estado?.posicionMs ?: foto.estado.posicionMs
            soltar(a)
            nodo?.dejar(Permiso.CONTROL)
            principal.post { ReproductorNepantla.activo?.get()?.let { r -> r.setMediaItems(items, indice, ms); r.prepare(); r.play() } }
            (halladas.size - items.size).takeIf { it > 0 }?.let { avisar(if (it == 1) "Una canción de la fila no está en este teléfono" else "$it canciones de la fila no están en este teléfono") }
        }.onFailure { Log.w(TAG, "No se pudo traer la música", it); avisar("No se pudo traer la música") }
    }

    private fun ahora() = SystemClock.elapsedRealtime()

    private companion object {
        const val LATIDO_MS = 5_000L
        // Un corte de Wi-Fi de unos segundos no cambia la pantalla
        const val GRACIA_MS = 8_000L
    }
}
