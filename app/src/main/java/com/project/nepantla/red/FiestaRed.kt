package com.project.nepantla.red

import android.content.Context
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.Log
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import com.project.nepantla.Cancion
import com.project.nepantla.ControlFiesta
import com.project.nepantla.EstadoModoFiesta
import com.project.nepantla.FiestaAjena
import com.project.nepantla.FiestaPropia
import com.project.nepantla.HalladasEnFiesta
import com.project.nepantla.ModoRepeticion
import com.project.nepantla.PONIENDO_ESPERA
import com.project.nepantla.PONIENDO_LISTA
import com.project.nepantla.PerfilUsuario
import com.project.nepantla.ReproductorNepantla
import com.project.nepantla.Telefono
import com.project.nepantla.bibliotecaCargada
import com.project.nepantla.busqueda.Normalizacion
import com.project.nepantla.mediaItemDe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

private const val TAG = "NepantlaRed"
private const val EXTRA_PEDIDA = "fiesta"

// ---------- Modo fiesta, en Android: los dos papeles ----------
//
// `mandar`: una orden al Nodo, en el hilo de las órdenes. `unir`: emparejar con el código (pide el permiso si falta)
class FiestaRed(
    private val app: Context, private val biblioteca: BibliotecaRemota, private val temporales: TemporalesRed, private val avisar: (String) -> Unit,
    private val mandar: ((Nodo) -> Unit) -> Unit, private val conPermiso: (() -> Unit) -> Unit, private val unir: (Telefono?, String) -> Unit,
    private val unirEn: (String, String) -> Boolean
) : ControlFiesta {
    private val _estado = MutableStateFlow(EstadoModoFiesta())
    override val estado: StateFlow<EstadoModoFiesta> = _estado

    @Volatile private var nodo: Nodo? = null
    fun conectar(n: Nodo) { nodo = n }

    private val hilo = Executors.newSingleThreadScheduledExecutor { Thread(it, "nepantla-red-fiesta") }
    private fun enHilo(que: () -> Unit) { hilo.execute { runCatching(que).onFailure { Log.w(TAG, "Fiesta", it) } } }
    private fun ahora() = SystemClock.elapsedRealtime()

    // De cada foto de la red: si hay fiesta aquí, y si se está en la de otro
    fun alCambiar(f: FotoRed) = enHilo { revisarPropia(f); revisarAjena(f) }

    // ---------- Quien toca ----------

    private inner class Propia(numero: Int) {
        val fila = FilaFiesta(numero * 100_000).apply { ajustes = guardados() }
        val siguiente = SiguienteDeFiesta(fila)
        // Las pedidas, como canciones de aquí
        val canciones = ConcurrentHashMap<Long, Cancion>()
        val anfitrion = AnfitrionFiesta(fila, Musica(this), ::nombre, { id, que, d -> nodo?.avisar(id, que, d) }, ::revisarFila)
        @Volatile var sinNadieDesde = ahora()
    }
    @Volatile private var propia: Propia? = null
    private var numero = 0
    private var ronda: ScheduledFuture<*>? = null
    private val tocador = TocadorAndroid(app, temporales, ::revisarFila)

    private val prefs = app.getSharedPreferences("nepantla_ajustes", Context.MODE_PRIVATE)
    private fun guardados() = AjustesFiesta(prefs.getInt("fiestaTope", 3).coerceIn(0, 50), prefs.getBoolean("fiestaTurnos", true), prefs.getBoolean("fiestaAprobar", false))
    // El del perfil; si no se puso uno, el del teléfono
    private fun nombre(): String = PerfilUsuario.nombre.takeIf { it.isNotBlank() && it != "AndrewDev" } ?: EntornoAndroid(app).nombre()

    private fun revisarPropia(f: FotoRed) {
        val hay = f.datos.fiesta && f.datos.encendida
        if (!hay) { propia?.let(::cerrarPropia); return }
        val p = propia ?: Propia(++numero).also {
            propia = it
            tocador.sostener(true)
            // El reproductor avisa solo de lo suyo; esto repara lo que se haya perdido, y termina una fiesta olvidada
            ronda = hilo.scheduleWithFixedDelay({ runCatching { repasar() } }, 5, 5, TimeUnit.SECONDS)
        }
        val estan = f.conectados.filter { (id, _) -> f.datos[id]?.let { Permiso.FIESTA in f.datos.dejoA(it) } == true }.keys
        if (estan.isNotEmpty()) p.sinNadieDesde = ahora()
        // El que se fue o lo sacaron. Quien solo se desconectó sigue: quizá se le apagó la pantalla. Se le pregunta al Nodo y no a la foto: esta
        // pudo esperar su turno, y uno que acaba de entrar y ya saludó no sale en ella (se quedaba fuera de la fiesta, y su canción también)
        for (id in p.anfitrion.gente().keys) if (nodo?.let { Permiso.FIESTA in it.leDejo(id) } != true) p.anfitrion.seFue(id, sacado = echados.remove(id))
        _estado.update {
            it.copy(propia = (it.propia ?: FiestaPropia()).copy(codigo = f.codigos[Permiso.FIESTA], qr = f.enlaces[Permiso.FIESTA]?.texto(), nombre = nombre(), invitados = invitados(p), conectados = estan, ajustes = p.fila.ajustes))
        }
        revisarFila()
    }

    private fun invitados(p: Propia) = p.anfitrion.gente().map { Telefono(it.key, it.value) }

    private fun cerrarPropia(p: Propia) {
        propia = null
        ronda?.cancel(false); ronda = null
        _estado.update { it.copy(propia = null) }
        // Lo que estaba puesto detrás de la que suena, fuera. Lo prestado lo borra TemporalesRed, y la música sigue
        p.siguiente.soltar()?.let { clave -> runCatching { tocador.enPrincipal { r -> quitarDe(r, clave) } } }
        tocador.sostener(false)
        echados.clear()
    }

    private fun repasar() {
        val p = propia ?: return
        if (ahora() - p.sinNadieDesde > OLVIDADA_MS && _estado.value.propia?.conectados.isNullOrEmpty()) { terminar(); return }
        revisarFila()
    }

    private val porRevisar = AtomicBoolean()

    // Los cambios vienen en ráfaga: se ven juntos
    private fun revisarFila() {
        if (propia == null || !porRevisar.compareAndSet(false, true)) return
        hilo.schedule({ porRevisar.set(false); runCatching { ponerSiguiente() }.onFailure { Log.w(TAG, "Fila de la fiesta", it) } }, 80, TimeUnit.MILLISECONDS)
    }

    private fun claveDe(i: MediaItem): String = i.mediaMetadata.extras?.getInt(EXTRA_PEDIDA, 0)?.takeIf { it != 0 }?.let(::clavePedida) ?: i.mediaId

    private fun quitarDe(r: ReproductorNepantla, clave: String) {
        val i = r.itemsCola().indexOfFirst { claveDe(it) == clave }
        if (i >= 0 && i != r.indiceCola) r.removeMediaItem(i)
    }

    private class Suena(val item: MediaItem?, val sonando: Boolean, val modo: ModoRepeticion)

    private fun ponerSiguiente() {
        val p = propia ?: return
        val s = tocador.enPrincipal { r ->
            // Con tope: pase lo que pase, no se queda dando vueltas
            for (vez in 0 until 10) when (val paso = p.siguiente.revisar(r.itemsCola().map(::claveDe), r.indiceCola)) {
                null -> break
                is SiguienteDeFiesta.Paso.Quitar -> quitarDe(r, paso.clave)
                is SiguienteDeFiesta.Paso.Poner -> p.canciones[paso.pedida.cancion].let { c -> if (c == null) p.fila.quitar(paso.pedida.uid) else { poner(r, c, paso.pedida); p.siguiente.puse(paso.pedida) } }
            }
            Suena(r.currentMediaItem, r.playWhenReady && r.playbackState != Player.STATE_ENDED && r.playbackState != Player.STATE_IDLE, r.modo)
        }
        contar(p, s)
    }

    private fun poner(r: ReproductorNepantla, c: Cancion, p: Pedida) {
        val sin = mediaItemDe(c)
        val m = sin.mediaMetadata
        val item = sin.buildUpon().setMediaMetadata(m.buildUpon().setExtras(android.os.Bundle(m.extras ?: android.os.Bundle.EMPTY).apply { putInt(EXTRA_PEDIDA, p.uid) }).build()).build()
        if (r.mediaItemCount == 0) { r.setMediaItems(listOf(item)); r.prepare(); r.play(); return }
        // La fila ya había terminado: se sigue con esta
        val acabo = r.playbackState == Player.STATE_ENDED
        val donde = (r.indiceCola + 1).coerceAtMost(r.mediaItemCount)
        r.addMediaItem(donde, item)
        if (acabo) { r.seekTo(donde, 0); r.play() }
    }

    private fun contar(p: Propia, s: Suena) {
        val pedida = p.fila.sonando
        val suena = if (pedida != null) p.anfitrion.mostrar(pedida) else s.item?.let { i ->
            EnFiesta(0, i.mediaId, limpiarTexto(i.mediaMetadata.title?.toString()), limpiarTexto(i.mediaMetadata.artist?.toString()))
        }
        p.anfitrion.contar(suena)
        if (propia !== p) return
        _estado.update {
            it.copy(propia = (it.propia ?: return@update it).copy(
                invitados = invitados(p), sonando = suena, suena = s.sonando, fila = p.fila.orden().map { q -> p.anfitrion.mostrar(q) },
                porAprobar = p.fila.porAprobar().map { q -> p.anfitrion.mostrar(q, esperando = true) }, ajustes = p.fila.ajustes, acomodada = p.fila.acomodada,
                atorada = s.modo.takeIf { m -> m == ModoRepeticion.REPETIR_CANCION || m == ModoRepeticion.UNA_Y_PARAR }
            ))
        }
    }

    // Lo que pide un invitado
    fun atender(id: String, que: String, d: JSONObject): JSONObject = (propia ?: throw ErrorRemoto("SIN_PERMISO")).anfitrion.atender(id, que, d)

    private inner class Musica(private val p: Propia) : MusicaDeFiesta {
        // Normalizar toda la biblioteca en cada letra sería lento: se guarda mientras sea la misma
        private var indice: Pair<Any, List<Pair<String, Cancion>>>? = null
        @Synchronized private fun todas(): List<Pair<String, Cancion>> {
            val datos = runBlocking { bibliotecaCargada(app) }
            indice?.takeIf { it.first === datos.porIdPropias }?.let { return it.second }
            // Solo las de este teléfono: las de otro que comparte su biblioteca no son de quien invita, y se podrían ir a media fiesta
            return datos.porIdPropias.values.filter { it.id !in datos.remotas && !temporales.esTemporal(it.id) }
                .map { Normalizacion.normalizar("${it.titulo} ${it.artista} ${it.album}") to it }.sortedBy { Normalizacion.normalizar(it.second.titulo) }
                .also { indice = datos.porIdPropias to it }
        }

        override fun buscar(texto: String, desde: Int, cuantas: Int): Pair<List<Ficha>, Int> {
            val palabras = Normalizacion.palabras(Normalizacion.normalizar(texto))
            val l = todas().filter { (t, _) -> palabras.all { it in t } }
            return l.drop(desde).take(cuantas).map { fichaDe(it.second, conId = true) } to l.size
        }

        override fun aqui(f: Ficha): Pair<Long, Ficha>? {
            // Con id es una de las que se le enseñaron; sin él, la nombra el invitado porque la tiene en su teléfono
            val c = if (f.presta == null) f.id?.toLongOrNull()?.let { n -> todas().firstOrNull { it.second.id == n }?.second } else tocador.buscador().buscar(f, conId = false)
            return c?.let { p.canciones[it.id] = it; it.id to fichaDe(it, conId = true) }
        }

        override fun tomar(de: String, presta: FichaBiblioteca): Pair<Long, Ficha>? {
            val c = temporales.tomar(de, listOf(presta)).firstOrNull() ?: return null
            p.canciones[c.id] = c
            adelantar.execute { runCatching { traer(p, de, presta.id) } }
            return c.id to fichaDe(c, conId = true)
        }

        override fun portada(id: String, lado: Int): ByteArray? {
            val n = id.toLongOrNull() ?: return null
            if (n !in runBlocking { bibliotecaCargada(app) }.porIdPropias && !p.canciones.containsKey(n)) return null
            return portadaJpeg(app, n, lado)
        }
    }

    // Entera desde que se pide, de una en una: cuando le toque, el invitado puede haber apagado la pantalla o haberse alejado
    private val adelantar = Executors.newSingleThreadExecutor { Thread(it, "nepantla-red-fiesta-traer") }
    private fun traer(p: Propia, de: String, id: String) {
        for (vez in 0 until 20) {
            if (propia !== p || biblioteca.adelantar(de, id) { propia === p }) return
            Thread.sleep(3_000)
        }
    }

    // ----- Órdenes de quien toca -----

    override fun empezar() = conPermiso { enHilo { saliendo = _estado.value.ajena != null }; mandar { it.salirDeFiesta(); it.empezarFiesta() } }
    override fun terminar() = mandar { it.terminarFiesta() }
    override fun ajustar(a: AjustesFiesta) = enHilo {
        prefs.edit().putInt("fiestaTope", a.tope).putBoolean("fiestaTurnos", a.turnos).putBoolean("fiestaAprobar", a.aprobar).apply()
        propia?.let { it.fila.ajustes = a; _estado.update { e -> e.copy(propia = e.propia?.copy(ajustes = a)) }; revisarFila() }
    }
    override fun aprobar(uid: Int) = enHilo { propia?.fila?.aprobar(uid); revisarFila() }
    override fun quitar(uid: Int) = enHilo { propia?.fila?.quitar(uid); revisarFila() }
    override fun mover(uid: Int, antesDe: Int?) = enHilo { propia?.fila?.mover(uid, antesDe); revisarFila() }
    override fun desacomodar() = enHilo { propia?.fila?.desacomodar(); revisarFila() }
    private val echados: MutableSet<String> = ConcurrentHashMap.newKeySet()
    override fun sacar(invitado: Telefono) { echados += invitado.id; mandar { it.sacarDeFiesta(invitado.id) } }
    override fun destrabar() = enHilo { tocador.enPrincipal { r -> r.fijarModo(ModoRepeticion.HASTA_EL_FINAL) }; revisarFila() }

    // ---------- El invitado ----------

    // Solo en `hilo`
    private var saludado = false
    private var perdidoDesde = 0L
    private var saliendo = false
    private var espera: ScheduledFuture<*>? = null
    private val portadas = LruCache<String, ImageBitmap>(80)

    private fun cliente(): ClienteFiesta? {
        val id = _estado.value.ajena?.anfitrion?.id ?: return null
        return nodo?.let { n -> ClienteFiesta { que, d -> n.pedir(id, que, d) } }
    }

    private fun revisarAjena(f: FotoRed) {
        val e = f.datos.emparejados.firstOrNull { Permiso.FIESTA in it.quiero }?.takeIf { f.datos.encendida }
        val antes = _estado.value.ajena
        if (e == null) {
            if (antes == null) return
            _estado.update { it.copy(ajena = null) }
            espera?.cancel(false); espera = null; saludado = false; perdidoDesde = 0; portadas.evictAll()
            if (!saliendo) avisar("La fiesta de ${antes.estado?.anfitrion ?: antes.anfitrion.nombre} terminó")
            saliendo = false
            return
        }
        val c = f.conectados[e.id]?.takeIf { it.dicho && Permiso.FIESTA in it.deja }
        if (antes?.anfitrion?.id != e.id) { saludado = false; portadas.evictAll() }
        _estado.update { it.copy(ajena = FiestaAjena(Telefono(e.id, e.nombre), c != null, antes?.takeIf { a -> a.anfitrion.id == e.id }?.estado)) }
        if (c == null) {
            saludado = false
            if (perdidoDesde == 0L) {
                perdidoDesde = ahora()
                // El anfitrión se fue con la fiesta: no se le busca para siempre
                espera = hilo.schedule({ runCatching { if (perdidoDesde != 0L) mandar { it.salirDeFiesta() } } }, PERDIDA_MS, TimeUnit.MILLISECONDS)
            }
            return
        }
        perdidoDesde = 0; espera?.cancel(false); espera = null
        if (!saludado) { saludado = true; runCatching { cliente()?.hola(nombre()) }.onFailure { saludado = false; Log.w(TAG, "Sin saludar en la fiesta", it) } }
    }

    fun recibir(id: String, que: String, d: JSONObject) {
        if (que != "fiesta.estado") return
        _estado.update { e -> e.ajena?.takeIf { it.anfitrion.id == id }?.let { e.copy(ajena = it.copy(estado = EstadoFiesta.de(d))) } ?: e }
    }

    override fun unirme(anfitrion: Telefono?, codigo: String) = unir(anfitrion, codigo)
    override fun unirmeEn(direccion: String, codigo: String): Boolean = unirEn(direccion, codigo)
    override fun salir() { enHilo { saliendo = true }; mandar { it.salirDeFiesta() } }

    override suspend fun buscar(texto: String, desde: Int): HalladasEnFiesta? =
        withContext(Dispatchers.IO) { runCatching { cliente()?.buscar(texto, desde)?.let { HalladasEnFiesta(it.first, it.second) } }.getOrNull() }

    override suspend fun poner(ficha: Ficha): String = pedir { it.poner(ficha) }

    override suspend fun ponerMia(cancion: Cancion): String = pedir { c ->
        val id = _estado.value.ajena?.anfitrion?.id ?: throw ErrorRemoto("SIN_PERMISO")
        // Una de otro teléfono no es de este: no se puede mandar
        val presta = biblioteca.paraPrestar(id, listOf(cancion.id.toString())).firstOrNull() ?: throw ErrorRemoto("NO_ESTA")
        c.poner(fichaDe(cancion, conId = false).copy(presta = presta))
    }

    private suspend fun pedir(que: (ClienteFiesta) -> Boolean): String = withContext(Dispatchers.IO) {
        try { if (que(cliente() ?: throw ErrorRemoto("SIN_PERMISO"))) PONIENDO_LISTA else PONIENDO_ESPERA }
        catch (e: ErrorRemoto) { textoErrorFiesta(e.clave) }
        catch (e: Exception) { "El teléfono de la fiesta no contestó. Prueba otra vez." }
    }

    override suspend fun quitarMia(uid: Int) { withContext(Dispatchers.IO) { runCatching { cliente()?.quitar(uid) } } }

    override suspend fun portada(id: String): ImageBitmap? = portadas[id] ?: withContext(Dispatchers.IO) {
        runCatching { cliente()?.portada(id, 192)?.takeIf { it.isNotEmpty() }?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }?.asImageBitmap() }.getOrNull()?.also { portadas.put(id, it) }
    }

    private companion object {
        // Sin ningún invitado conectado todo este rato, la fiesta se termina sola: esperar gasta batería
        const val OLVIDADA_MS = 3 * 3_600_000L
        const val PERDIDA_MS = 10 * 60_000L
    }
}
