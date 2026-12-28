package com.project.nepantla.red

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.Player
import com.project.nepantla.BibliotecaCompartida
import com.project.nepantla.Cancion
import com.project.nepantla.ReproductorNepantla
import com.project.nepantla.UrisCanciones
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private const val TAG = "NepantlaRed"

// ---------- Las temporales, en Android: los dos papeles ----------
class TemporalesRed(private val app: Context, private val alCambiar: (Set<Long>) -> Unit) {
    @Volatile private var nodo: Nodo? = null
    fun conectar(n: Nodo) { nodo = n; n.presta = prestadas::hay }

    private val hilo = Executors.newSingleThreadScheduledExecutor { Thread(it, "nepantla-red-temporales") }
    private val principal = Handler(Looper.getMainLooper())
    private fun enHilo(que: () -> Unit) { hilo.execute { runCatching(que).onFailure { Log.w(TAG, "Temporales", it) } } }

    // ---------- Quien controla: qué le presta a cada uno ----------

    val prestadas = Prestadas()
    private var soltadas = HashMap<String, Long>() // desde cuándo no se controla. Solo en `hilo`

    // ---------- Quien suena: lo que le prestaron ----------

    val recibidas = Prestadas()
    // Aparte de la otra caché: esto se borra siempre, y si la app se cerró a medias, al volver a abrirla
    private val carpeta = File(app.cacheDir, "temporales_red")
    val cache = CacheDeCanciones(carpeta) { minOf(MAXIMO, carpeta.listFiles().orEmpty().sumOf { runCatching { android.system.Os.stat(it.path).st_blocks * 512 }.getOrDefault(0) } + app.cacheDir.usableSpace - RESERVA) }
    init { enHilo { if (carpeta.exists() && recibidas.telefonos().isEmpty()) cache.vaciar() } }

    private val canciones = LinkedHashMap<Long, Cancion>() // Las de `recibidas`, como canciones de aquí
    fun esTemporal(id: Long): Boolean = synchronized(canciones) { id in canciones }
    fun cancion(id: Long): Cancion? = synchronized(canciones) { canciones[id] }

    // Todas las de una orden de una vez. null = esa no se puede
    fun tomar(telefono: String, fichas: List<FichaBiblioteca?>): List<Cancion?> {
        val l = fichas.map { f ->
            if (f == null || !recibidas.poner(telefono, f)) null
            else cancionRemota(telefono, f).also { c -> UrisCanciones.registrar(c.id, c.uri); synchronized(canciones) { canciones[c.id] = c } }
        }
        if (l.any { it != null }) publicar()
        return l
    }

    private fun publicar() {
        val todas = synchronized(canciones) { canciones.toMap() }
        PortadasRemotas.fijarTemporales(todas.mapValues { (_, c) -> { lado -> portada(c, lado) } })
        BibliotecaCompartida.de(app).fijarAjenas("temporales", todas)
        alCambiar(todas.keys)
    }

    private fun portada(c: Cancion, lado: Int): ByteArray? = c.uri.pathSegments.let { (telefono, id) ->
        val n = nodo ?: return null
        pedirImagen { n.pedir(telefono, "biblioteca.portada", JSONObject().put("id", id.substringBefore('.')).put("lado", lado), 10_000) }
    }

    // ---------- Cuándo termina ----------

    private val perdidos = HashMap<String, Long>() // Solo en `hilo`
    private val terminando = HashSet<String>()

    fun alCambiar(f: FotoRed) = enHilo {
        for (id in recibidas.telefonos()) when (sigueControlando(f, id)) {
            true -> { perdidos -= id; terminando -= id }
            false -> terminar(id)
            null -> if (id !in perdidos) { perdidos[id] = ahora(); hilo.schedule({ runCatching { perdidos[id]?.let { if (ahora() - it >= GRACIA_MS) terminar(id) } } }, GRACIA_MS + 100, TimeUnit.MILLISECONDS) }
        }
        // Lo prestado se puede seguir pidiendo un poco después: que acabe la que suena
        for (id in prestadas.telefonos()) {
            val controlo = f.datos.activo && f.datos[id]?.let { e -> f.datos.quieroDe(e).let { Permiso.CONTROL in it || Permiso.FIESTA in it } } == true
            if (controlo) soltadas -= id
            else if (f.datos[id] == null || !f.datos.activo) { prestadas.quitar(id); soltadas -= id }
            else if (id !in soltadas) { soltadas[id] = ahora(); hilo.schedule({ runCatching { soltadas[id]?.let { if (ahora() - it >= PRESTADO_MS) { prestadas.quitar(id); soltadas -= id } } } }, PRESTADO_MS + 100, TimeUnit.MILLISECONDS) }
        }
    }

    private fun terminar(telefono: String) {
        perdidos -= telefono
        if (terminando.add(telefono)) borrar(telefono)
    }

    // Se van de la fila, menos la que suena, y con ellas su archivo. La que suena, cuando acabe
    private fun borrar(telefono: String) {
        if (telefono !in terminando) return // Volvió
        val suyas = recibidas.de(telefono).associateBy { idRemoto(telefono, it.id) }
        principal.post {
            val r = ReproductorNepantla.activo?.get()
            // Sin insistir: aquí ya se repasa
            r?.quitarDeLaFila(insistir = false) { it.mediaId.toLongOrNull() in suyas }
            val actual = r?.currentMediaItem?.mediaId?.toLongOrNull()?.takeIf { it in suyas }
            val acabo = r?.playbackState == Player.STATE_ENDED || r?.playbackState == Player.STATE_IDLE
            // Detenida, también se va: sin su archivo no podría volver a sonar
            if (actual != null && acabo) { if (r.mediaItemCount == 1) r.clearMediaItems() else r.removeMediaItem(r.currentMediaItemIndex) }
            val queda = actual?.takeIf { !acabo }
            enHilo {
                if (telefono !in terminando) return@enHilo
                var falta = false
                for ((id, f) in suyas) {
                    if (id == queda || !cache.quitar(telefono, f.pedido!!)) { falta = true; continue }
                    recibidas.quitar(telefono, f.id)
                    synchronized(canciones) { canciones -= id }
                }
                publicar()
                if (falta) hilo.schedule({ runCatching { borrar(telefono) } }, REPASO_MS, TimeUnit.MILLISECONDS)
                else { terminando -= telefono; Log.i(TAG, "Temporales borradas: ${suyas.size}") }
            }
        }
    }

    private fun ahora() = SystemClock.elapsedRealtime()

    private companion object {
        const val MAXIMO = 4L * 1024 * 1024 * 1024
        const val RESERVA = 500L * 1024 * 1024
        // Un poco más de lo que el control espera antes de soltar
        const val GRACIA_MS = 10_000L
        const val PRESTADO_MS = 60_000L
        const val REPASO_MS = 5_000L
    }
}
