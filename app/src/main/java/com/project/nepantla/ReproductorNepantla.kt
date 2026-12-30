package com.project.nepantla

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.DeviceInfo
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.runBlocking

// ---------- Reproductor de Media3 con el motor Nepantla (el único desde 0.13.0) ----------
//
// Implementa la interfaz Player de Media3 sobre el motor en Rust, para que la
// sesión, la notificación, la pantalla de bloqueo y la app funcionen con él.
// Velocidad y tono (0.23.0): los hace Core; se piden desde el reproductor (AjustesAudio) o con setPlaybackParameters.
//
// Gapless: mientras suena una canción, el motor prepara la siguiente en segundo
// plano y la encadena en la MISMA salida, sin cerrarla. Cada pista lleva un token;
// cuando la foto del motor dice que lo que se oye cambió de token, aquí se avanza
// el índice (cambio automático). Si la cola, la repetición o el aleatorio cambian,
// la preparación se cancela o se rehace.
//
// Errores de pista (reglas acordadas): códec no soportado, archivo dañado o error
// del decodificador → se salta sin reintentar; error de lectura → un reintento y
// luego se salta; error de salida → se reabre la salida (no es culpa de la pista).
// La cola nunca se detiene por acumular errores: solo si TODAS las que quedan fallaron.
// Si el dispositivo de salida desaparece (USB, audífonos, Bluetooth), el flujo de
// AAudio muere: el reproductor abre una sesión nueva en la misma posición.
class ReproductorNepantla(private val context: Context) : SimpleBasePlayer(Looper.getMainLooper()), ReproductorConFila {

    // Duración inicial: la de los metadatos (MediaStore), para mostrar la posición antes de que
    // suene (cola restaurada, 0.14.0 #4). El motor la corrige en cuanto la lee.
    // `item` cambia solo si se renombra o se borra su playlist de origen (#4D)
    // `lote`: con cuáles se agregó solo al seguir la fila (Continua, Bucle o ∞); 0 = lo puso la persona
    // `parecida`: lo agregó ∞
    // `atras`: se agregó antes de la primera, para poder volver al álbum anterior
    // `puesta`: la agregó la persona a la fila que sonaba; no se esconde (VentanaFila)
    private class Elemento(var item: MediaItem, val lote: Int = 0, val parecida: Boolean = false, val atras: Boolean = false, var puesta: Boolean = false, var duracionMs: Long = item.mediaMetadata.durationMs ?: C.TIME_UNSET) {
        val uid = Any() // único por elemento (lo exige Media3)
        // Nepantla Red #6: la copia que se abrió de verdad, y si la del otro teléfono ya falló una vez
        var usada: android.net.Uri? = null
        var soloLaDeAqui = false
        // Lo que decidió el modo Automático de ReplayGain al mandarla al motor
        var modoRg: ModoRg? = null
    }

    // ----- Gapless: tokens de pista -----
    // Cada vez que una canción entra al motor (al arrancar o preparada como siguiente)
    // recibe un token nuevo; así la foto del motor dice qué se oye.
    private var siguienteToken = 1L
    private val tokens = LinkedHashMap<Long, Elemento>()
    private var tokenActual = 0L
    // Pista siguiente pedida al motor (token y elemento)
    private var siguientePedido: Pair<Long, Elemento>? = null
    // Con qué crossfade se pidió (ms)
    private var crossfadePedido = 0
    // Errores de pista ya atendidos (por token) y estado de la vuelta actual
    private val erroresAtendidos = mutableSetOf<Long>()
    private val fallidas = mutableSetOf<Elemento>()       // fallaron desde la última que sonó bien
    // A la pista que se abre se llegó con «anterior»: si falla, se sigue hacia atrás. Deja de valer
    // en cuanto suena (o queda lista en pausa)
    private var haciaAtras = false
    private val intentos = mutableMapOf<Elemento, Int>() // reintentos por pista
    // Motivo del último cambio de playWhenReady (para no atribuirle al usuario una pausa del sistema)
    private var motivoPlayWhenReady = Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST

    private fun nuevoToken(el: Elemento): Long {
        val t = siguienteToken++
        tokens[t] = el
        // Solo hacen falta los recientes
        while (tokens.size > 64) tokens.remove(tokens.keys.first())
        return t
    }

    private val lista = mutableListOf<Elemento>()
    // En mezclado e infinito, `lista` es solo lo que rodea a la que suena; lo demás espera aquí
    private val ventana = VentanaFila<Elemento>()
    private var indice = 0
    private var playWhenReady = false
    private var preparado = false
    private var terminado = false
    // El modo de repetición (1.2.0 #6). `repeticion`: cómo se avanza por la fila, en constantes de Media3
    override var modo = ModoRepeticion.HASTA_EL_FINAL
        private set
    // ∞: al acabarse la fila, seguir con canciones parecidas (0.30.0 #2)
    override var infinita = false
        private set
    internal val alCambiarModo = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()
    private val origenDeLaFila: OrigenFila get() = lista.lastOrNull()?.item?.origenFila ?: OrigenFila.ALBUM
    private val repeticion: Int get() = repeticionDeLaFila(modo, origenDeLaFila, agotada = lista.lastOrNull()?.let { it === sinContinuacion } == true)
    // Continua, Bucle y ∞: la última de la fila para la que ya se pidió con qué seguir, y la última que se quedó sin nada
    private var continuacionPedida: Elemento? = null
    private var sinContinuacion: Elemento? = null
    private var atrasPedida: Elemento? = null
    private var ordenBiblioteca: OrdenDeBiblioteca? = null
    private var lotes = 0
    // Aleatorio (0.14.0 #4a): Core baraja `lista` misma, porque el Timeline de SimpleBasePlayer
    // no tiene orden aleatorio. Con él encendido, `lista` es el orden en que suena.
    private val mezcla = OrdenMezcla<Elemento>()
    private val aleatorio: Boolean get() = mezcla.activa
    // Las siguientes que no se mueven (0.30.0 #1)
    private val candado = CandadoFila<Elemento>()
    override val bloqueadas: Int get() = candado.fijas(lista, indice)
    private var posicionMs = 0L
    // Último estado del pipeline del motor para la sesión propia (null = sin sesión). Lo usa
    // getState() para decidir BUFFERING (0.15.0 #1); se pone en alArrancar y en cada sondeo.
    private var estadoMotor: String? = null
    // Tras una búsqueda, la posición pedida manda hasta que el motor la confirma
    // (un sondeo puede traer todavía la posición anterior)
    private val sincronizador = SincronizadorPosicion()
    private fun ahora() = android.os.SystemClock.elapsedRealtime()
    // Sesión del motor que pertenece a este reproductor (-1 = ninguna)
    private var sesionPropia = -1L

    private val principal = Handler(Looper.getMainLooper())
    private val audioManager = context.getSystemService(AudioManager::class.java)

    // ----- Wake lock (0.13.0, bloque 1) -----
    // Con la pantalla apagada el hilo de decodificación puede quedarse sin CPU. ExoPlayer no
    // lo evitaba (su setWakeMode no se usaba); Core lo retiene SOLO mientras suena: reproduciendo
    // y con sesión propia o arrancando. Cada camino que cambia eso llama a actualizarWakeLock(),
    // que decide por el estado (no por eventos sueltos). Red de seguridad: se pide con tiempo
    // límite y el sondeo lo renueva, así que si un camino se olvidara de soltarlo, caduca solo.
    private val wakeLock: PowerManager.WakeLock? = runCatching {
        context.getSystemService(PowerManager::class.java)
            ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Nepantla:reproduccion")
            ?.apply { setReferenceCounted(false) }
    }.getOrNull()
    private var wakeLockDesde = 0L

    private fun actualizarWakeLock() {
        // No mira la sesión: entre una canción y otra puede no haber, y la medición no se corta por eso
        Consumo.suena(playWhenReady && !terminado && !liberado)
        val wl = wakeLock ?: return
        runCatching {
            if (debeRetenerWakeLock(playWhenReady, sesionPropia, arrancando, liberado) || (!liberado && reconexion.esperaMicrocorte(ahora()))) {
                val t = ahora()
                if (!wl.isHeld || t - wakeLockDesde >= WAKE_LOCK_RENOVAR_MS) {
                    wl.acquire(WAKE_LOCK_LIMITE_MS)
                    wakeLockDesde = t
                }
            } else if (wl.isHeld) {
                wl.release()
            }
        }
    }

    // ----- «Siguiente» y «anterior» con crossfade (0.23.0) -----
    // Token de la pista a la que se saltó, mientras aún se oye la anterior (el motor tarda décimas de
    // segundo en mezclarla). La interfaz ya está en ella, en 0:00; 0 = ninguno.
    @Volatile private var saltoPendiente = 0L
    private var saltoPedidoEn = 0L
    private var saltoDesde = 0L // desde cuándo cuenta la espera

    // ----- Configuración del motor (Ajustes) -----
    private fun configRemuestreo() = AjustesAudio.remuestreoDelMotor

    // Salida perdida varias veces seguidas (para no entrar en bucle)
    private val recuperacion = RecuperacionSalida()

    // ----- Plan de salida (0.12.0, bloque 3) -----
    // Con qué plan arrancó la sesión propia y con qué versión de los dispositivos se calculó
    private var planSesion: ReglaSalida.Plan? = null
    // Lo detectado cuando se abrió la sesión: su flujo solo enseña de esa salida (aprenderSalida)
    private var deteccionSesion: DetectorSalida.Deteccion? = null
    private var generacionPlan = -1

    // La detección (binder y un flujo de sondeo) corre aquí, nunca en el hilo principal
    private val hiloPlan = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "nepantla-plan-salida") }
    @Volatile private var liberado = false

    // Tras liberar el reproductor el hilo ya no acepta tareas: se ignoran (Core sigue sin plan)
    private fun enSegundoPlano(tarea: () -> Unit) {
        runCatching { hiloPlan.execute(tarea) }
    }

    // ----- Arranque y cierre del motor fuera del hilo principal (bloque 7, punto 3) -----
    // Cerrar una sesión de Core espera su hilo (hasta 3 s) y arrancar otra abre el archivo
    // (ContentResolver) y la salida: todo eso va en este hilo, en orden. El hilo principal
    // solo actualiza el estado.
    private val hiloMotor = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "nepantla-motor") }
    // Cada arranque o cierre pedido cuenta; con saltos rápidos solo arranca el último
    private val ordenMotor = java.util.concurrent.atomic.AtomicLong(0)
    // Sesión de Core que arrancó este reproductor (la escribe solo hiloMotor)
    @Volatile private var sesionEnMotor = -1L
    // Hay un arranque pedido que todavía no vuelve (hilo principal)
    private var arrancando = false
    // Pista siguiente pedida y vigente (la lee hiloMotor antes de pasársela a Core)
    @Volatile private var tokenSiguienteVigente = 0L

    private fun enHiloMotor(tarea: () -> Unit) {
        runCatching { hiloMotor.execute(tarea) }
    }

    // Llamar solo desde hiloPlan
    private fun calcularPlan(): ReglaSalida.Plan? =
        runCatching { AjustesAudio.planConAjustes(DetectorSalida.plan(context)) }.getOrNull()

    // ReplayGain de una pista: ajustes y el análisis guardado (solo memoria: hilo principal).
    // El ecualizador se agrega en hiloMotor (conEqDePista): lee la base de los EQ.
    // De una pista de un .cue, el trozo del archivo que toca, y la sonoridad del archivo.
    // `yaSonaba`: se reabre la misma canción (otra salida, un ajuste). En Automático conserva su modo aunque la fila haya
    // cambiado: el volumen no salta a la mitad.
    private fun ganancia(el: Elemento, yaSonaba: Boolean = false): String {
        val modo = AjustesAudio.modoRgDe(sonidoDe(el.item)).let { m ->
            if (m != ModoRg.AUTOMATICO) m
            else el.modoRg?.takeIf { yaSonaba } ?: modoAutomatico(aleatorio, lista.size, lista.indexOf(el)) { lista[it].item.lugarEnAlbum }.also { el.modoRg = it }
        }
        return peticionConTramo(
            Sonoridad.peticion(el.item.mediaId.toLongOrNull()?.let(UrisCanciones::archivoDe), el.item.mediaMetadata.extras?.getString(EXTRA_ALBUM), modo), el.item.tramoCue
        )
    }

    // ----- El sonido propio de cada lista (SonidoDeLista.kt) -----
    private val oyenteSonido: () -> Unit = { principal.post { if (!liberado) cambioElSonidoDeLista() } }

    // Con la velocidad y el tono de la canción, si tiene los suyos: mandan sobre los de la lista
    private fun sonidoDe(item: MediaItem?): SonidoDeLista {
        val deLista = item?.playlistOrigen?.let { Colecciones.de(context).sonido(it) } ?: SonidoDeLista.GENERAL
        return tempoPropio(item)?.let { deLista.copy(tempo = it.second) } ?: deLista
    }

    private fun tempoPropio(item: MediaItem?): Pair<Long, AjusteTempo>? =
        item?.mediaId?.toLongOrNull()?.let { id -> Colecciones.de(context).tempos[id]?.let { id to it } }

    // Cada vez que cambia la canción actual: rige lo de su lista, o lo general si no viene de una
    private fun aplicarSonidoDeLista() {
        val item = lista.getOrNull(indice)?.item
        AjustesAudio.fijarSonidoDeLista(item?.playlistOrigen, sonidoDe(item), tempoPropio(item)?.first)
    }

    // Se editó una lista, o la que suena cambió de nombre o se borró
    private fun cambioElSonidoDeLista() {
        val antes = AjustesAudio.modoRgDe(AjustesAudio.sonidoDeLista)
        aplicarSonidoDeLista()
        // El volumen parejo va en la petición de la canción: hay que reabrirla
        if (AjustesAudio.modoRgDe(AjustesAudio.sonidoDeLista) != antes) reaplicarConfiguracion("VOLUMEN_DE_LISTA")
        repedirSiguiente()
    }

    // La velocidad y el tono son del motor entero, no de cada pista: encadenada sin cortes, la siguiente empezaría con los de esta.
    // Entonces no se encadena: esta termina y la otra abre su sesión, ya con los suyos
    private fun cambiaElTempo(el: Elemento): Boolean = !mismoTempo(AjustesAudio.tempoDe(sonidoDe(el.item)), AjustesAudio.tempo)

    // ----- EQ por canción (0.16.0 #4D) -----
    // El perfil efectivo de cada canción (playlist de origen > canción > álbum > global > ninguno)
    // se calcula en hiloMotor al arrancar y al preparar la siguiente, con caché por contexto que
    // se vacía al cambiar perfiles o asignaciones (generación de AlmacenEq).
    private val cacheEq = CacheEqPistas(AlmacenEq::generacion) { AlmacenEq.eqDePista(context, it) }
    // Lo que se mandó a Core por token (lo escribe hiloMotor; el hilo principal lo lee)
    private val eqEnviado = java.util.concurrent.ConcurrentHashMap<Long, EqDePista>()
    // Recalcular la actual y la siguiente tras un cambio. Los cambios seguidos (deslizadores de la
    // pantalla temporal) se juntan: corre una vez, 60 ms después del último.
    private val recalculoEq = Runnable { if (!liberado) recalcularEqAhora() }
    private val oyenteEq: () -> Unit = { principal.post { recalcularEqEnVivo() } }

    private fun recalcularEqEnVivo() {
        principal.removeCallbacks(recalculoEq)
        principal.postDelayed(recalculoEq, 60)
    }

    private fun contextoEq(item: MediaItem): ContextoEq {
        val m = item.mediaMetadata
        return contextoEqDe(item.mediaId, m.albumTitle?.toString(), m.albumArtist?.toString(), m.artist?.toString(), item.playlistOrigen)
    }

    // En hiloMotor. null si la base de los EQ no se pudo leer (entonces la pista va sin el campo
    // `eq`: Core usa su global, como antes del #4)
    private fun eqDe(item: MediaItem): EqDePista? = if (AjustesAudio.bitPerfect) EqDePista.NINGUNO else
        runCatching { cacheEq.de(contextoEq(item)) }
            .onFailure { android.util.Log.w("NepantlaEq", "No se pudo calcular el EQ de la pista", it) }
            .getOrNull()

    // En hiloMotor: la petición de la pista con su EQ y lo que se recuerda del preamp adaptativo
    private fun conEqDePista(peticion: String, item: MediaItem, token: Long): String {
        val eq = eqDe(item) ?: return peticion
        eqEnviado[token] = eq
        while (eqEnviado.size > 64) eqEnviado.keys.minOrNull()?.let { eqEnviado.remove(it) }
        val id = item.mediaId.toLongOrNull()
        val memoria = if (id != null && eq.hash != null) MemoriaAdaptativo.recordado(id, eq.hash) else null
        if (memoria != null) MemoriaAdaptativo.usado(id!!, eq.hash!!)
        return peticionConEq(peticion, eq, memoria)
    }

    // Diagnóstico: qué EQ suena en la pista y por qué nivel (al empezar, en la frontera o al editar)
    private fun registrarEqAplicado(token: Long, motivo: String) {
        val eq = eqEnviado[token] ?: return
        val el = tokens[token] ?: return
        DiagnosticoReproduccion.registrar("ECUALIZADOR", NivelDiag.INFO, "EQ_PISTA_APLICADO",
            "Ecualizador: ${eq.descripcion()}",
            if (motivo == "EDICION") OrigenDiag.USUARIO else OrigenDiag.AUTOMATICO,
            eq.aJson().put("cancion", DiagnosticoReproduccion.cancionDe(el.item)).put("token", token).put("motivo", motivo).put("playlist_origen", el.item.playlistOrigen ?: org.json.JSONObject.NULL),
            pista = el.item.mediaId)
    }

    // Cambiaron perfiles o asignaciones: la actual y la siguiente se recalculan; a Core solo va
    // lo que cambia el sonido (otro hash). La actual cambia ya (rampa o fundido de Core); la
    // siguiente empieza con lo nuevo.
    private fun recalcularEqAhora() {
        if (sesionPropia < 0) return
        val sesion = sesionPropia
        val actual = tokenActual
        // Los elementos se leen aquí, en el hilo principal (con el origen ya renombrado)
        val pistas = listOfNotNull(actual.takeIf { it > 0 }, siguientePedido?.first)
            .distinct().mapNotNull { t -> tokens[t]?.let { t to it.item } }
        if (pistas.isEmpty()) return
        enHiloMotor {
            if (sesionEnMotor != sesion) return@enHiloMotor
            for ((token, item) in pistas) {
                val nuevo = eqDe(item) ?: continue
                if (!cambiaElSonido(eqEnviado[token], nuevo)) { eqEnviado[token] = nuevo; continue }
                val r = MotorNepantla.fijarEcualizadorPista(token, nuevo.textoMotor, nuevo.hash ?: "")
                if (r?.optBoolean("ok") == true) {
                    eqEnviado[token] = nuevo
                    if (token == actual) principal.post { if (!liberado) registrarEqAplicado(token, "EDICION") }
                }
            }
        }
    }

    // 0.16.0 #4D: la playlist `viejo` se renombró (`nuevo`) o se borró (null): las canciones de la
    // cola que venían de ella la siguen (o dejan de venir de una playlist). Hilo principal.
    internal fun renombrarPlaylistEnCola(viejo: String, nuevo: String?) {
        var cambio = false
        for (el in ventana.completa(lista)) {
            if (el.item.playlistOrigen != viejo) continue
            el.item = conPlaylistOrigen(el.item, nuevo)
            cambio = true
        }
        if (cambio) {
            invalidateState()
            // La actual y la siguiente con su origen nuevo (si el EQ de la playlist se movió con
            // ella, el hash es el mismo y Core no cambia nada)
            recalcularEqEnVivo()
            cambioElSonidoDeLista()
        }
    }

    // La canción que suena y su EQ (para la fila temporal de Ajustes). Hilo principal.
    internal fun eqDeLaActual(): Pair<MediaItem, EqDePista?>? {
        val el = lista.getOrNull(indice) ?: return null
        return el.item to eqEnviado[tokenActual]?.takeIf { tokens[tokenActual] === el }
    }

    // Core bajó el preamp de una pista porque pasaba del techo: se recuerda para la próxima vez
    private fun revisarAdaptativo(e: org.json.JSONObject) {
        val (token, db, hash) = MemoriaAdaptativo.medicionDe(e) ?: return
        val id = tokens[token]?.item?.mediaId?.toLongOrNull() ?: return
        MemoriaAdaptativo.recordar(id, hash, db)
    }

    // Core dijo que la pista que suena no trae etiquetas: se analiza (y su álbum) en segundo plano
    private fun revisarGanancia(g: org.json.JSONObject?) {
        if (g == null || g.optString("origen") != "NINGUNO" || g.optBoolean("tiene_etiquetas")) return
        val el = tokens[tokenActual] ?: return
        val id = UrisCanciones.archivoDe(el.item.mediaId.toLongOrNull() ?: return)
        val uri = el.item.localConfiguration?.uri ?: return
        Sonoridad.pedirAnalisis(id, uri, el.item.mediaMetadata.extras?.getString(EXTRA_ALBUM))
    }

    // BitPerfect encendido y esta canción se tuvo que convertir para el DAC: se dice una vez por canción
    private var avisadaPorElDac = 0L
    private fun avisarSiNoCabe() {
        if (!AjustesAudio.bitPerfect || UsbDac.exclusivo == null || avisadaPorElDac == tokenActual) return
        val c = RutaSalidaActual.cadena?.takeIf(::porElDac) ?: return
        avisadaPorElDac = tokenActual
        val texto = avisoPorElDac(c)
        avisar(texto)
        DiagnosticoReproduccion.registrar("USB", NivelDiag.INFO, "DAC_NO_ACEPTA", texto, OrigenDiag.AUTOMATICO, pista = lista.getOrNull(indice)?.item?.mediaId)
    }

    // BitPerfect con «Seguir» apagado: la música se detiene en la que el DAC no acepta. Ni se salta ni se reintenta. true = era eso
    private fun detenerSiNoCabe(e: org.json.JSONObject): Boolean {
        val errores = e.optJSONArray("errores_pistas") ?: return false
        val err = (0 until errores.length()).mapNotNull { errores.optJSONObject(it) }.lastOrNull { it.optString("codigo") == "DAC_NO_ACEPTA" } ?: return false
        val token = err.optLong("token")
        val el = tokens[token] ?: return false
        sesionPropia = -1
        siguientePedido = null
        erroresAtendidos += token
        lista.indexOf(el).takeIf { it >= 0 }?.let { if (it != indice) { indice = it; posicionMs = 0 } }
        val texto = "${err.optString("mensaje")}. En BitPerfect se detiene aquí; para que siga, enciende «Seguir si el DAC no acepta una canción», en Sonido › Detalles técnicos"
        DiagnosticoReproduccion.registrar("USB", NivelDiag.ADVERTENCIA, "DAC_NO_ACEPTA", texto, OrigenDiag.AUTOMATICO, pista = el.item.mediaId)
        avisar(texto)
        pausarInterno(Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
        actualizarWakeLock()
        invalidateState()
        return true
    }

    private fun registrarPlan(plan: ReglaSalida.Plan) {
        val datos = org.json.JSONObject(plan.aJson())
        // Nombre crudo de Android y tipo, además del nombre que se muestra
        PropiedadesAudio.enCache<DetectorSalida.Deteccion>("deteccion")?.dispositivo?.let { datos.put("dispositivo_android", it) }
        DiagnosticoReproduccion.registrar("SALIDA", NivelDiag.INFO, "PLAN_SALIDA",
            if (plan.frecuenciasDac.isEmpty()) "Ruta mezclador: ${plan.motivo}" else plan.motivo, OrigenDiag.AUTOMATICO, datos)
    }

    // Cada vez que cambia el dispositivo de salida: nombre crudo, tipo y nombre mostrado
    private var ultimoDispositivo: String? = null
    private fun registrarDispositivo(nombre: String?) {
        if (nombre == null || nombre == ultimoDispositivo) return
        ultimoDispositivo = nombre
        val d = PropiedadesAudio.enCache<DetectorSalida.Deteccion>("deteccion")?.dispositivo ?: return
        DiagnosticoReproduccion.registrar("SALIDA", NivelDiag.INFO, "DISPOSITIVO_SALIDA",
            "Salida: $nombre (Android: «${d.optString("nombre")}», tipo ${d.optString("tipo")} ${d.optInt("tipo_codigo")})",
            OrigenDiag.AUTOMATICO, d)
    }

    // El hardware del flujo que suena corrige el perfil de la salida para la próxima vez que se abra. Si
    // desde que se abrió se volvió a detectar, este flujo es de antes y no cuenta
    private var hardwareRevisado: Pair<DetectorSalida.Deteccion, LecturaHardware>? = null
    private fun aprenderSalida(e: org.json.JSONObject) {
        if (UsbDac.exclusivo != null) return // No es la salida que detecta Android
        val d = deteccionSesion ?: return
        if (e.optBoolean("salida_desconectada") || PropiedadesAudio.enCache<DetectorSalida.Deteccion>("deteccion") !== d) return
        val flujo = leerHardware(e.optJSONObject("ruta_salida")) ?: return
        if (hardwareRevisado?.first === d && hardwareRevisado?.second == flujo) return
        hardwareRevisado = d to flujo
        val antes = DetectorSalida.formatoDe(d)
        val aprendido = PerfilesSalida.aprender(d, flujo)
        revisarFrecuencia(d, flujo)
        val p = aprendido ?: return
        DiagnosticoReproduccion.registrar("SALIDA", NivelDiag.INFO, "PERFIL_SALIDA",
            "${p.salida}: ${p.formato}, leído del flujo que suena" +
                if (antes.bits16 != DetectorSalida.formatoDe(d).bits16) "; el formato de entrega cambia al volver a abrir la salida" else "",
            OrigenDiag.AUTOMATICO, p.aJson().apply { remove("clave") })
    }

    // Una vez por caso: si el sondeo nuevo dice lo mismo que el viejo, no hay nada mejor que pedir
    private val frecuenciasRevisadas = mutableSetOf<Triple<Int?, Int?, Int?>>()
    private fun revisarFrecuencia(d: DetectorSalida.Deteccion, flujo: LecturaHardware) {
        if (!frecuenciaVieja(planSesion, flujo.frecuenciaHz)) return
        if (!frecuenciasRevisadas.add(Triple(d.dispositivoId, d.mezcladorHz, flujo.frecuenciaHz))) return
        DiagnosticoReproduccion.registrar("SALIDA", NivelDiag.INFO, "FRECUENCIA_VIEJA",
            "El plan va a ${d.mezcladorHz} Hz y la salida que suena trabaja a ${flujo.frecuenciaHz} Hz: se vuelve a sondear", OrigenDiag.AUTOMATICO)
        // Con la generación nueva, el siguiente sondeo calcula el plan y reabre solo si de verdad cambió
        PropiedadesAudio.refrescar()
    }

    // ----- Foco de audio y audífonos desconectados -----
    // Pausa causada SOLO por una pérdida transitoria de foco (llamada, aviso de otra app): al volver
    // el foco se reanuda. Cualquier otra causa de pausa (usuario, audífonos, detener…) la cancela.
    private val pausaPorFoco = PausaPorFoco()
    // Android nos dio el foco y no lo ha quitado
    private var tieneFoco = false

    // Se acabó la espera del foco sin que vuelva a sonar: ahora sí es una pausa. (Si estaba sonando, la pausa de siempre)
    private fun pausarSinVolver(motivo: Int): Boolean {
        val esperaba = pausaPorFoco.activa
        pausaPorFoco.cancelar()
        if (pausarInterno(motivo)) return true
        if (esperaba) {
            motivoPlayWhenReady = motivo
            abandonarFoco()
            invalidateState()
        }
        return esperaba
    }

    // Por qué se detuvo, para el reporte
    private fun anotarParada(motivo: String) = RegistroParadas.anotar(context, motivo, pantallaApagada)

    private val alCambiarFoco = AudioManager.OnAudioFocusChangeListener { cambio ->
        when (cambio) {
            AudioManager.AUDIOFOCUS_LOSS -> principal.post {
                if (liberado) return@post
                // Otra app de música tomó el foco: se pausa y no se reanuda sola
                tieneFoco = false
                if (pausarSinVolver(Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS)) anotarParada("Otra app tomó el audio y no lo devuelve")
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> principal.post {
                if (liberado) return@post
                // Solo cuenta si de verdad sonaba (si estaba en pausa a mano, no se reanuda después)
                tieneFoco = false
                pausaPorFoco.perdidaTransitoria(sonaba = playWhenReady)
                if (pausarInterno(Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS)) anotarParada("Otra app pidió el audio un momento (una llamada, un audio): sigue sola cuando lo devuelva")
            }
            AudioManager.AUDIOFOCUS_GAIN -> principal.post { if (!liberado) { tieneFoco = true; reanudarPorFoco() } }
            // AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK: no se toca (opción A, decidida en el bloque 1
            // de 0.13.0). Core no aplica volumen digital; con la solicitud de foco actual (sin
            // setWillPauseWhenDucked) Android baja el volumen por su cuenta.
        }
    }
    private val solicitudFoco = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(
            android.media.AudioAttributes.Builder()
                .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
        )
        .setOnAudioFocusChangeListener(alCambiarFoco)
        .build()
    // Pantalla apagada (sondeo más lento si no se graba una sesión)
    @Volatile internal var pantallaApagada = false
        private set
    private val receptorPantalla = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, intent: Intent?) {
            pantallaApagada = intent?.action == Intent.ACTION_SCREEN_OFF
            if (!pantallaApagada) activarSondeo()
        }
    }
    // Reconexión del mismo dispositivo (pruebas de la #7.20)
    private val reconexion = ReconexionSalida()
    private fun dispositivoEnCache(): Pair<String?, Int?> =
        PropiedadesAudio.enCache<DetectorSalida.Deteccion>("deteccion")?.dispositivo
            ?.let { it.optString("nombre_mostrado").ifBlank { it.optString("nombre") } to it.optInt("tipo_codigo") } ?: (null to null)

    private val receptorRuido = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                // Todavía en caché: el que se va (la detección se refresca después)
                val (nombre, tipo) = dispositivoEnCache()
                val sonaba = playWhenReady
                // Los audífonos se fueron: ni una pérdida de foco anterior ni el regreso del foco lo reanudan
                if (pausarSinVolver(Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY)) anotarParada("Se desconectaron los audífonos o la bocina")
                if (sonaba) {
                    reconexion.desconectado(nombre, tipo, ahora())
                    actualizarWakeLock() // despierto lo que dura un microcorte
                }
            }
        }
    }

    // ----- Sondeo del motor -----
    // 4 veces por segundo mientras suena; 1 vez por segundo en pausa (solo vigila que
    // la salida siga viva: la posición no avanza); nada si no hay sesión propia. Se
    // reactiva al arrancar una sesión y al reanudar (activarSondeo).
    // Revisión de la #7.20: pedir el estado a Core y leer su JSON tardaba 35–100 ms en el
    // hilo principal (G8). Ahora lo hace este hilo; el principal solo procesa el resultado.
    private val hiloSondeo = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "nepantla-sondeo") }
    // Cada activarSondeo empieza una cadena nueva; un resultado de otra cadena no reprograma
    private var cadenaSondeo = 0L

    private val sondeo: Runnable = object : Runnable {
        override fun run() {
            val cadena = cadenaSondeo
            val pedida = sesionPropia
            if (pedida < 0) return
            val grabando = DiagnosticoReproduccion.activo
            // (tras liberar, el hilo ya no acepta tareas: se ignora)
            runCatching {
                hiloSondeo.execute {
                    // Grabando: la foto completa y los eventos (la grabación los usa); si no, la ligera
                    val eventos = if (grabando) DiagnosticoReproduccion.leerEventosMotor() else null
                    val e = if (grabando) MotorNepantla.estado() else MotorNepantla.estadoLigero()
                    principal.post {
                        if (liberado) return@post
                        val (procesar, seguir) = resultadoSondeo(cadena, cadenaSondeo, pedida, sesionPropia)
                        if (!seguir) return@post
                        // Si la sesión cambió mientras tanto, este estado ya no vale
                        if (procesar) {
                            MedidorHiloPrincipal.medir("sondeo_motor") {
                                eventos?.let { DiagnosticoReproduccion.registrarEventosMotor(it) }
                                e?.let { revisarMotor(it) }
                            }
                        }
                        intervaloSondeo(sesionPropia, playWhenReady, pantallaApagada && !DiagnosticoReproduccion.activo)
                            ?.let { principal.postDelayed(this, it) }
                    }
                }
            }
        }
    }

    private fun activarSondeo() {
        cadenaSondeo++
        principal.removeCallbacks(sondeo)
        principal.post(sondeo)
    }

    init {
        ContextCompat.registerReceiver(
            context, receptorRuido, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        ContextCompat.registerReceiver(context, receptorPantalla, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        principal.post(sondeo)
        DiagnosticoReproduccion.resolverToken = { t -> tokens[t]?.item?.mediaId }
        // Bloque 7, punto 3: una orden que tarda en el hilo principal queda en el diagnóstico
        MedidorHiloPrincipal.alPasarDelLimite = { nombre, ms ->
            DiagnosticoReproduccion.registrar("RENDIMIENTO", NivelDiag.ADVERTENCIA, "HILO_PRINCIPAL_LENTO",
                "El hilo principal tardó ${"%.0f".format(java.util.Locale.ROOT, ms)} ms en «$nombre»", OrigenDiag.APLICACION,
                org.json.JSONObject().put("orden", nombre).put("ms", ms))
        }
        // ReplayGain, margen y limitador (0.15.0 #4): igual que el remuestreo, se oyen ya con
        // fundidos y agrupando cambios seguidos (p. ej. arrastrar el control del margen)
        AjustesAudio.alCambiarGanancia = { principal.post { if (!liberado) reaplicarConfiguracion("AJUSTE_GANANCIA") } }
        // 0.15.0 #3: remuestreador, calidad, fase o filtro de SoXR se oyen ya (agrupados)
        AjustesAudio.alCambiarRemuestreo = { principal.post { if (!liberado) reaplicarConfiguracion("AJUSTE_REMUESTREO") } }
        // 0.15.0 #6: bits y frecuencia de salida (Avanzado) cambian el plan: se reabre con el nuevo
        AjustesAudio.alCambiarSalida = { principal.post { if (!liberado) reaplicarConfiguracion("AJUSTE_SALIDA") } }
        // 0.16.0 #4D: perfiles o asignaciones de EQ cambiaron: la actual y la siguiente se recalculan
        AlmacenEq.alCambiar(oyenteEq)
        // 0.23.0: el crossfade va en la petición de la siguiente: se vuelve a pedir
        AjustesAudio.alCambiarCrossfade = { principal.post { if (!liberado) { invalidateState(); repedirSiguiente() } } }
        Temporizador.alCambiarFinal = { principal.post { if (!liberado) revisarSiguiente() } }
        // 0.23.0: el motor ya cambió; aquí, la velocidad que ve Media3. Si «Seguir pista» deja de valer (o
        // vuelve), la salida es otra: se reabre
        AjustesAudio.alCambiarTempo = { antes, ahora -> principal.post { if (!liberado) alCambiarTempo(antes, ahora) } }
        Colecciones.de(context).alCambiarSonido = oyenteSonido
        AjustesAudio.alCambiarTempoDeCancion = { id, tempo -> Colecciones.de(context).fijarTempo(id, tempo) }
        AjustesAudio.alCambiarTempoDeLista = { nombre, tempo -> Colecciones.de(context).let { it.fijarSonido(nombre, it.sonido(nombre).copy(tempo = tempo)) } }
        activo = java.lang.ref.WeakReference(this)
    }

    companion object {
        // El reproductor vivo (el del servicio), para renombrar playlists en la cola y la fila
        // temporal del EQ en Ajustes. Solo hilo principal.
        private val POR_BLUETOOTH = setOf(android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, android.media.AudioDeviceInfo.TYPE_BLE_HEADSET, android.media.AudioDeviceInfo.TYPE_BLE_SPEAKER)
        @Volatile internal var activo: java.lang.ref.WeakReference<ReproductorNepantla>? = null
        private const val SALTO_FALLIDO = "SALTO_CON_CROSSFADE_FALLIDO"
    }

    private fun alCambiarTempo(antes: AjusteTempo, ahora: AjusteTempo) {
        invalidateState()
        if (antes.neutro == ahora.neutro || planSesion == null) return
        val conPlan = DetectorSalida.planEnCache()?.let(AjustesAudio::planConAjustes) ?: return
        if (!conPlan.mismaSalidaQue(planSesion)) reaplicarConfiguracion("VELOCIDAD_Y_TONO")
    }

    // La app, la notificación u otro control piden velocidad y tono
    override fun handleSetPlaybackParameters(playbackParameters: PlaybackParameters): ListenableFuture<*> {
        AjustesAudio.cambiarTempo(tempoDeMedia3(playbackParameters.speed, playbackParameters.pitch, AjustesAudio.tempo))
        return Futures.immediateVoidFuture()
    }

    // En el hilo principal, con el estado que trajo el hilo de sondeo
    private fun revisarMotor(e: org.json.JSONObject) {
        if (sesionPropia < 0) return
        val sesion = e.optLong("sesion", -1)
        if (sesion != sesionPropia) {
            // Otra sesión (no la del reproductor) tomó el motor
            sesionPropia = -1
            siguientePedido = null
            pausaPorFoco.cancelar()
            if (playWhenReady) { playWhenReady = false; anotarParada("Otra parte de la app usó el motor") }
            invalidateState()
            abandonarFoco()
            actualizarWakeLock()
            return
        }
        estadoMotor = e.optString("estado").ifEmpty { null }
        if (saltoPendiente == 0L && (estadoMotor == "REPRODUCIENDO" || estadoMotor == "EN_PAUSA")) haciaAtras = false
        // 1) ¿Lo que se oye ya es otra pista? (transición gapless hecha por el motor)
        val oida = e.optLong("pista_actual", 0)
        if (saltoPendiente != 0L && !revisarSalto(e, oida)) return
        if (oida != 0L && oida != tokenActual) avanzarPorMotor(oida)
        posicionMs = sincronizador.posicionVisible(e.optLong("posicion_ms", posicionMs), ahora())
        val nombreSalida = UsbDac.exclusivo ?: DetectorSalida.nombreEnCache()
        RutaSalidaActual.actualizar(e.optJSONObject("ruta_salida"), e.optJSONObject("ganancia"), nombreSalida, e.optJSONObject("cadena"))
        registrarDispositivo(nombreSalida)
        avisarSiNoCabe()
        aprenderSalida(e)
        revisarGanancia(e.optJSONObject("ganancia"))
        revisarAdaptativo(e)
        // ¿Cambió un dispositivo de salida (o el ajuste de frecuencia directa)? Si la salida que
        // toca es otra, se reabre en la misma posición (respetando la pausa)
        val generacion = PropiedadesAudio.generacion.value
        if (generacion != generacionPlan && !e.optBoolean("salida_desconectada") &&
            e.optString("estado") in setOf("REPRODUCIENDO", "EN_PAUSA", "LLENANDO_BUFER")
        ) {
            generacionPlan = generacion
            // Se vuelve a detectar en segundo plano; el resultado se revisa en el hilo principal
            val sesion = sesionPropia
            enSegundoPlano {
                val nuevo = calcularPlan()
                principal.post {
                    if (!liberado && sesionPropia == sesion && nuevo != null && !nuevo.mismaSalidaQue(planSesion)) {
                        // ¿Volvió el mismo dispositivo que se acababa de ir? Se reabre en él y, si
                        // la pausa fue por la desconexión, sigue sonando
                        val (nombre, tipo) = dispositivoEnCache()
                        val r = reconexion.reconectado(nombre, tipo, cuandoVolvio(PropiedadesAudio.ultimoCambioMs, reconexion.ido?.cuandoMs, ahora()))
                        if (r != ReconexionSalida.Reconexion.NO) {
                            avisar("Reconectado: $nombre")
                            DiagnosticoReproduccion.registrar("SALIDA", NivelDiag.INFO, "RECONEXION_SALIDA",
                                "El mismo dispositivo volvió: $nombre" + if (r == ReconexionSalida.Reconexion.SEGUIR) " (microcorte: sigue sonando)" else " (queda en pausa)",
                                OrigenDiag.AUTOMATICO)
                            // Solo un microcorte sigue sonando; si tardó más, queda en pausa
                            if (r == ReconexionSalida.Reconexion.SEGUIR && !playWhenReady) {
                                reconexion.ordenDelUsuario()
                                pausaPorFoco.cancelar()
                                motivoPlayWhenReady = Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST
                                playWhenReady = true
                                if (!pedirFoco()) negarPorFoco()
                            }
                        }
                        reiniciarActual("CAMBIO_DE_SALIDA: ${planSesion?.dispositivo ?: "?"} → ${nuevo.dispositivo ?: "?"}")
                        invalidateState()
                    }
                }
            }
        }
        val dur = e.largoONulo("duracion_ms")
        lista.getOrNull(indice)?.let { it.duracionMs = duracionConocida(it.duracionMs, dur) }
        // 2) Errores de pista nuevos (preparación o decodificación)
        atenderErrores(e)
        // 3) Fin de la sesión o pista siguiente
        when (e.optString("estado")) {
            "COMPLETADO" -> {
                DiagnosticoReproduccion.resumenSesionNepantla(e, "FIN_DE_CANCION")
                avanzar()
            }
            "ERROR_FATAL" -> sesionFallida(e)
            "REPRODUCIENDO", "EN_PAUSA", "LLENANDO_BUFER" -> {
                if (e.optBoolean("salida_desconectada")) recuperarSalida(e) else revisarSiguiente()
            }
            else -> if (e.optBoolean("salida_desconectada")) recuperarSalida(e)
        }
        // Tras avanzar, fallar o recuperar la salida: ¿sigue sonando? (también renueva el límite)
        actualizarWakeLock()
        if (hayAlgoNuevo()) invalidateState()
    }

    // Se pidió «siguiente» o «anterior» con crossfade y aún no se oye. true = ya suena (el estado que
    // trae es de ella); false = no hay más que mirar en este sondeo
    private fun revisarSalto(e: org.json.JSONObject, oida: Long): Boolean {
        val token = saltoPendiente
        val errores = e.optJSONArray("errores_pistas")
        val err = (0 until (errores?.length() ?: 0)).mapNotNull { errores?.optJSONObject(it) }.lastOrNull { it.optLong("token") == token }
        if (!cuentaLaEsperaDelSalto(playWhenReady, sigueEnPreparacion(e, token), ahora() - saltoPedidoEn)) saltoDesde = ahora()
        val paso = pasoDelSalto(token, oida, e.textoONulo("estado"), err != null, e.optBoolean("salida_desconectada"), ahora() - saltoDesde)
        if (paso == PasoSalto.ESPERAR) return false
        saltoPendiente = 0
        if (paso == PasoSalto.YA_SUENA) return true
        trasElSaltoFallido(paso,
            cerrar = { cerrarSesion(SALTO_FALLIDO) },
            decidirTrasFallar = {
                // Como si fallara al abrirla: se salta y se sigue en el sentido en que se iba
                erroresAtendidos += token
                val el = tokens[token]
                if (el != null && err != null) {
                    registrarCausa(el, token, err)
                    decidirTrasError(el, CausasError.de(err), err.optString("fase"), err.optString("mensaje"), enPreparacion = false)
                }
                el != null && err != null
            },
            abrir = { arrancar(0) })
        actualizarWakeLock()
        invalidateState()
        return false
    }

    // El motor encadenó sin cortes la pista `token`: avanzar el índice sin tocar la sesión
    private fun avanzarPorMotor(token: Long) {
        val anterior = tokens[tokenActual]
        haciaAtras = false
        if (anterior != null && anterior !in fallidas) { fallidas.clear(); intentos.clear() }
        tokenActual = token
        sincronizador.olvidar()
        if (siguientePedido?.first == token) siguientePedido = null
        val el = tokens[token] ?: return
        val i = lista.indexOf(el)
        if (i < 0) return
        // Tras «siguiente» o «anterior» con crossfade la interfaz ya estaba en ella: no hay cambio que
        // explicar. La marca se quedaba puesta y la búsqueda o el salto que hiciera la persona en el
        // siguiente segundo y medio salía como automático
        marcaDelMotor(cambiaDeIndice = i != indice, esLaMisma = el === anterior)
            ?.let { (motivo, codigo) -> DiagnosticoReproduccion.marcarTransicionInterna(motivo, codigo) }
        indice = i
        terminado = false
        aplicarSonidoDeLista()
        registrarEqAplicado(token, "FRONTERA")
    }

    // ----- Modos de repetición (1.2.0 #6) -----

    override fun fijarModo(nuevo: ModoRepeticion) {
        if (liberado || nuevo == modo) return
        modo = nuevo
        alCambiarComoSigue("MODO_REPETICION", "Repetición: ${nuevo.titulo}")
    }

    override fun fijarInfinita(si: Boolean) {
        if (liberado || si == infinita) return
        infinita = si
        alCambiarComoSigue("FILA_INFINITA", "Seguir con canciones parecidas: ${if (si) "sí" else "no"}")
    }

    private fun alCambiarComoSigue(codigo: String, texto: String) {
        olvidarContinuacion()
        quitarContinuacionSobrante()
        DiagnosticoReproduccion.registrar("COLA", NivelDiag.INFO, codigo, texto, OrigenDiag.USUARIO)
        invalidateState()
        alCambiarCola()
        alCambiarModo.forEach { it() }
    }

    // Bloquea las siguientes, o las suelta
    override fun alternarCandado() {
        if (liberado) return
        if (bloqueadas > 0) candado.abrir() else candado.cerrar(lista, indice)
        DiagnosticoReproduccion.registrar("COLA", NivelDiag.INFO, "CANDADO", "Siguientes bloqueadas: $bloqueadas", OrigenDiag.USUARIO)
        alCambiarModo.forEach { it() }
    }

    // Deja en la fila solo 8 por venir y 8 anteriores, o la devuelve entera si ya no va en mezclado ni infinito. true = cambió
    private fun acomodarFila(): Boolean {
        val antes = lista.size to indice
        val primera = lista.firstOrNull(); val ultima = lista.lastOrNull()
        val conVentana = aleatorio || sigueSinFin(infinita, modo) && ventana.completa(lista).any { it.parecida }
        indice = if (conVentana) ventana.acomodar(lista, indice, bloqueadas, vuelve = repeticion == Player.REPEAT_MODE_ALL, seQueda = { it.puesta }, cuenta = { it !in fallidas })
            else ventana.abrir(lista, indice)
        return antes != lista.size to indice || primera !== lista.firstOrNull() || ultima !== lista.lastOrNull()
    }

    // Lo que cambia la fila entera la necesita entera. getState la vuelve a acomodar
    private fun abrirFila() { indice = ventana.abrir(lista, indice) }

    private fun olvidarContinuacion() {
        continuacionPedida = null
        sinContinuacion = null
        atrasPedida = null
        ordenBiblioteca = null
    }

    // Lo que se agregó solo y todavía no suena deja la fila al cambiar de modo
    private fun quitarContinuacionSobrante() {
        abrirFila()
        quitarAtrasSobrante()
        val actual = lista.getOrNull(indice) ?: return
        val sobran = lista.filterIndexed { i, e -> i > indice + bloqueadas && e.lote != 0 && e.lote != actual.lote }
        if (sobran.isEmpty()) return
        mezcla.alQuitar(sobran)
        lista.removeAll(sobran.toSet())
        fallidas.removeAll(sobran.toSet())
    }

    // Lo agregado antes de la primera, si no se ha vuelto a él. Sin esto, el aleatorio lo mezclaría con lo que sigue y
    // «Repetir lista» lo tocaría
    private fun quitarAtrasSobrante() {
        val actual = lista.getOrNull(indice) ?: return
        val sobran = lista.filterIndexed { i, e -> i < indice && e.atras && e.lote != actual.lote }
        if (sobran.isEmpty()) return
        atrasPedida = null
        mezcla.alQuitar(sobran)
        lista.removeAll(sobran.toSet())
        fallidas.removeAll(sobran.toSet())
        indice = lista.indexOf(actual).coerceAtLeast(0)
    }

    // Las de un teléfono que se fue (Nepantla Red). La que suena se queda: puede estar ya descargada
    internal fun quitarDeLaFila(insistir: Boolean = true, cuales: (MediaItem) -> Boolean) {
        val actual = lista.getOrNull(indice) ?: return
        // Cuando deje de sonar, también se va (si no volvió antes)
        if (insistir && cuales(actual.item) && lista.size > 1) principal.postDelayed({ if (!liberado) quitarDeLaFila(cuales = cuales) }, 5_000)
        val sobran = ventana.completa(lista).filterTo(HashSet()) { it !== actual && cuales(it.item) }
        if (sobran.isEmpty()) return
        abrirFila()
        mezcla.alQuitar(sobran.toList())
        lista.removeAll(sobran)
        fallidas.removeAll(sobran)
        indice = lista.indexOf(actual).coerceAtLeast(0)
        invalidateState()
        alCambiarCola()
    }

    // Continua, Bucle y ∞, con la última de la fila sonando: el siguiente álbum (o la siguiente canción, o las parecidas)
    // se agrega ya, así entra sin cortes y se ve en «A continuación»
    private fun revisarContinuacion() {
        val ultimo = lista.lastOrNull() ?: return
        val origen = ultimo.item.origenFila
        // Entre parecidas no se espera a la última: siempre hay 8 por venir
        val faltan = ultimo.parecida && ventana.ocultasDespues == 0 && lista.lastIndex - indice < CANCIONES_ALREDEDOR
        if ((indice != lista.lastIndex && !faltan) || continuacionPedida === ultimo) return
        // Una vez con las parecidas se sigue con ellas, no con el álbum de la última
        val conBiblioteca = !ultimo.parecida && sigueConLaBiblioteca(modo, origen)
        val sinFin = sigueSinFin(infinita, modo)
        if (!conBiblioteca && !sinFin) return
        continuacionPedida = ultimo
        val conModo = modo
        val album = ultimo.item.mediaMetadata.extras?.getString(EXTRA_ALBUM)
        val enLaFila = ventana.completa(lista).filter { it.item.origenFila == OrigenFila.CANCIONES }.mapNotNullTo(HashSet()) { it.item.mediaId.toLongOrNull() }
        val id = ultimo.item.mediaId.toLongOrNull()
        val fila = ventana.completa(lista).mapNotNull { it.item.mediaId.toLongOrNull() }
        val conocido = ordenBiblioteca
        ContinuacionCola.enSuHilo {
            val orden = if (conBiblioteca) conocido ?: ContinuacionCola.leerOrden(context) else conocido
            val sigue = if (conBiblioteca && orden != null) continuacion(conModo, origen, album, enLaFila, orden) else emptyList()
            val parecidas = if (sigue.isEmpty() && sinFin && id != null) runBlocking { cancionesParaSeguir(context, id, fila) } else emptyList()
            val items = sigue.map { mediaItemDe(it, ORIGEN_CANCIONES.takeIf { origen == OrigenFila.CANCIONES }) } + parecidas.map { mediaItemDe(it) }
            principal.post {
                // La fila o el modo cambiaron mientras tanto
                if (liberado || continuacionPedida !== ultimo) return@post
                // Se escondió al regresar: se vuelve a pedir cuando toque
                if (lista.lastOrNull() !== ultimo) { continuacionPedida = null; return@post }
                ordenBiblioteca = orden
                if (items.isEmpty()) sinContinuacion = ultimo
                else {
                    val lote = ++lotes
                    val nuevos = items.map { Elemento(it, lote, parecida = sigue.isEmpty()) }.let { if (aleatorio && sigue.isNotEmpty()) it.shuffled() else it }
                    val en = lista.size
                    lista.addAll(nuevos)
                    mezcla.alAgregar(lista, en, nuevos)
                    DiagnosticoReproduccion.registrar("COLA", NivelDiag.INFO, "FILA_CONTINUADA",
                        "${if (sigue.isEmpty()) "∞" else conModo.titulo}: se agregaron ${nuevos.size} canciones", OrigenDiag.AUTOMATICO)
                }
                invalidateState()
                alCambiarCola()
            }
        }
    }

    // Continua y Bucle, con la primera de la fila sonando: el álbum anterior se agrega antes. Sin nada atrás, «anterior» no
    // hacía nada, ni en la app ni en la notificación
    private fun revisarAtras() {
        val primero = lista.firstOrNull() ?: return
        val origen = primero.item.origenFila
        if (indice != 0 || ventana.ocultasAntes > 0 || atrasPedida === primero || primero.parecida || !sigueConLaBiblioteca(modo, origen)) return
        atrasPedida = primero
        val conModo = modo
        val album = primero.item.mediaMetadata.extras?.getString(EXTRA_ALBUM)
        val enLaFila = ventana.completa(lista).filter { it.item.origenFila == OrigenFila.CANCIONES }.mapNotNullTo(HashSet()) { it.item.mediaId.toLongOrNull() }
        val conocido = ordenBiblioteca
        ContinuacionCola.enSuHilo {
            val orden = conocido ?: ContinuacionCola.leerOrden(context)
            val items = continuacionHaciaAtras(conModo, origen, album, enLaFila, orden).map { mediaItemDe(it, ORIGEN_CANCIONES.takeIf { origen == OrigenFila.CANCIONES }) }
            principal.post {
                // La fila o el modo cambiaron mientras tanto
                if (liberado || atrasPedida !== primero) return@post
                if (lista.firstOrNull() !== primero || ventana.ocultasAntes > 0) { atrasPedida = null; return@post }
                if (ordenBiblioteca == null) ordenBiblioteca = orden
                if (items.isEmpty()) return@post
                val lote = ++lotes
                val nuevos = items.map { Elemento(it, lote, atras = true) }.let { if (aleatorio) it.shuffled() else it }
                lista.addAll(0, nuevos)
                indice += nuevos.size
                mezcla.alAgregar(lista, 0, nuevos)
                DiagnosticoReproduccion.registrar("COLA", NivelDiag.INFO, "FILA_CONTINUADA_ATRAS",
                    "${conModo.titulo}: se agregaron ${nuevos.size} canciones antes de la primera", OrigenDiag.AUTOMATICO)
                invalidateState()
                alCambiarCola()
            }
        }
    }

    // «Fin de la canción» del temporizador: la que suena es la última
    private fun terminaConElTemporizador(): Boolean =
        Temporizador.alTerminarCancion.let { it != null && it == lista.getOrNull(indice)?.item?.mediaId?.toLongOrNull() }

    // «Una y parar», y el temporizador: la que sigue queda lista en pausa, sin abrir el motor (lo abre el siguiente play)
    private fun pararEnLaSiguiente() {
        val n = siguienteSinFallar() ?: return detenerCola(indice)
        anotarParada(if (modo == ModoRepeticion.UNA_Y_PARAR) "«Una y parar»" else "El temporizador")
        DiagnosticoReproduccion.marcarTransicionInterna("UNA_Y_PARAR", "CAMBIO_PISTA_AUTOMATICO")
        indice = n
        aplicarSonidoDeLista()
        posicionMs = 0
        sincronizador.olvidar()
        terminado = false
        siguientePedido = null
        tokenSiguienteVigente = 0
        pausaPorFoco.cancelar()
        motivoPlayWhenReady = Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM
        playWhenReady = false
        abandonarFoco()
        actualizarWakeLock()
    }

    // Pide al motor la pista que sigue (o cancela la pedida si la cola cambió)
    private fun revisarSiguiente() {
        if (sesionPropia < 0 || terminado || !preparado || lista.isEmpty() || saltoPendiente != 0L) return
        // Una que falló deja su lugar a otra
        if (acomodarFila()) invalidateState()
        revisarContinuacion()
        revisarAtras()
        // Con «Una y parar», o si el temporizador acaba con esta, no se prepara ninguna: el motor termina con ella
        val esperado = if (modo == ModoRepeticion.UNA_Y_PARAR || terminaConElTemporizador()) null else siguienteSinFallar()?.let { lista[it] }?.takeUnless(::cambiaElTempo)
        val pedido = siguientePedido
        if (pedido != null && pedido.second === esperado) return
        if (pedido != null) {
            // La siguiente ya no es la misma (cola, repetición o aleatorio cambiaron)
            siguientePedido = null
            tokenSiguienteVigente = 0
            if (!MotorNepantla.cancelarSiguiente()) {
                // El decodificador ya entró en la vieja: se reinicia la actual donde va
                reiniciarActual("COLA_CAMBIADA_DURANTE_TRANSICION")
                return
            }
        }
        if (esperado == null) return
        val uri = uriPara(esperado) ?: return
        val token = nuevoToken(esperado)
        siguientePedido = token to esperado
        tokenSiguienteVigente = token
        val sesion = sesionPropia
        crossfadePedido = crossfadeHacia(esperado)
        val gan = peticionConCrossfade(ganancia(esperado), crossfadePedido)
        val item = esperado.item
        // Abrir el archivo (ContentResolver) y pasárselo a Core, en hiloMotor (con su EQ, #4D)
        enHiloMotor {
            if (tokenSiguienteVigente != token || sesionEnMotor != sesion) return@enHiloMotor
            val error = MotorNepantla.prepararSiguiente(context, uri, token, conEqDePista(gan, item, token)) ?: return@enHiloMotor
            principal.post {
                if (liberado || siguientePedido?.first != token) return@post
                siguientePedido = null
                tokenSiguienteVigente = 0
                // Ni siquiera se pudo abrir el archivo para pasárselo al motor
                RegistroErrores.anotar(context, "Motor Nepantla no pudo preparar «${esperado.item.mediaMetadata.title}»: $error")
                decidirTrasError(esperado, CausasError.ERROR_LECTURA, "PREPARACION", error, enPreparacion = true)
            }
        }
    }

    // Crossfade automático entre la que suena y `el` (0 = gapless)
    private fun crossfadeHacia(el: Elemento): Int {
        val actual = lista.getOrNull(indice)
        return crossfadeAutomaticoMs(AjustesAudio.crossfadeMs, laMisma = actual === el,
            AjustesAudio.crossfadeRespetaAlbumes, actual?.item?.lugarEnAlbum, el.item.lugarEnAlbum,
            terminaAqui = terminaConElTemporizador())
    }

    // Cambió el crossfade en Ajustes: la siguiente se pide otra vez. Si el motor ya entró en ella se
    // queda como iba. Solo si a ella le tocan otros ms: prepararla es abrir y decodificar su principio
    private fun repedirSiguiente() {
        val el = siguientePedido?.second ?: return
        if (saltoPendiente != 0L || sesionPropia < 0 || crossfadeHacia(el) == crossfadePedido) return
        enHiloMotor {
            if (!MotorNepantla.cancelarSiguiente()) return@enHiloMotor
            principal.post {
                if (liberado || saltoPendiente != 0L) return@post
                siguientePedido = null
                tokenSiguienteVigente = 0
                revisarSiguiente()
            }
        }
    }

    // «Siguiente» o «anterior» con crossfade: el motor mezcla la nueva con lo que suena, en la misma
    // sesión. false = no toca (apagado, en pausa, sin sesión sonando…): sesión nueva, como siempre
    private fun saltarConCrossfade(destino: Int, seekCommand: Int): Boolean {
        val ms = AjustesAudio.crossfadeMs
        if (ms == 0 || !esOrdenDeSalto(seekCommand) || !playWhenReady || !preparado || arrancando || terminado || sesionPropia < 0) return false
        if (estadoMotor != "REPRODUCIENDO" && saltoPendiente == 0L) return false
        val el = lista.getOrNull(destino) ?: return false
        if (el.item.localConfiguration?.uri == null) return false
        // A una lista con otra velocidad, o que no mezcla, se pasa con sesión nueva
        if (cambiaElTempo(el) || (sonidoDe(el.item).crossfadeS ?: AjustesAudio.crossfadeS) == 0) return false
        haciaAtras = esOrdenAnterior(seekCommand)
        indice = destino
        aplicarSonidoDeLista()
        posicionMs = 0
        sincronizador.olvidar()
        // Si es la que ya se preparaba, no se abre otra vez
        val pedida = siguientePedido?.takeIf { it.second === el && saltoPendiente == 0L }?.first
        val uri = el.usada?.takeIf { pedida != null } ?: uriPara(el) ?: return false
        val token = pedida ?: nuevoToken(el)
        siguientePedido = token to el
        tokenSiguienteVigente = token
        saltoPendiente = token
        saltoPedidoEn = ahora()
        saltoDesde = saltoPedidoEn
        val sesion = sesionPropia
        val gan = ganancia(el, yaSonaba = pedida != null)
        enHiloMotor {
            if (saltoPendiente != token || sesionEnMotor != sesion) return@enHiloMotor
            val lista = pedida != null || run {
                MotorNepantla.cancelarSiguiente()
                MotorNepantla.prepararSiguiente(context, uri, token, conEqDePista(gan, el.item, token)) == null
            }
            if (lista && MotorNepantla.saltar(token, ms)) return@enHiloMotor
            principal.post {
                // Ya pasaba a otra, o Android no abrió el archivo: por el camino de siempre
                if (!liberado && saltoPendiente == token) { cerrarSesion(SALTO_FALLIDO); arrancar(0); invalidateState() }
            }
        }
        DiagnosticoReproduccion.registrar("MOTOR", NivelDiag.INFO, "SALTO_CON_CROSSFADE",
            "${if (haciaAtras) "Anterior" else "Siguiente"} con crossfade de ${ms / 1000} s", OrigenDiag.USUARIO,
            org.json.JSONObject().put("ms", ms).put("token", token).put("ya_preparada", pedida != null), pista = el.item.mediaId)
        activarSondeo()
        return true
    }

    // Índice de la siguiente pista según la cola, saltando las que ya fallaron en esta vuelta
    private fun siguienteSinFallar(desde: Int = indice): Int? {
        if (repeticion == Player.REPEAT_MODE_ONE) {
            return lista.getOrNull(desde)?.takeIf { it !in fallidas }?.let { desde }
        }
        val t = currentTimeline
        if (t.isEmpty || desde >= t.windowCount) return null
        val fallidasIdx = fallidas.mapNotNull { lista.indexOf(it).takeIf { i -> i >= 0 } }.toSet()
        return PoliticaErrores.siguienteSinFallar(desde, lista.size, fallidasIdx) { i ->
            t.getNextWindowIndex(i, repeticion, aleatorio).takeIf { it != C.INDEX_UNSET }
        }
    }

    // Falló una pista a la que se llegó con «anterior»: la que toca (y desde ahí, en qué sentido).
    // «Repetir una» no cuenta, igual que al tocar «anterior» o «siguiente»
    private fun trasFallarHaciaAtras(desde: Int): Int? {
        val t = currentTimeline
        if (t.isEmpty || desde >= t.windowCount) return null
        val modo = if (repeticion == Player.REPEAT_MODE_ONE) Player.REPEAT_MODE_OFF else repeticion
        val fallidasIdx = fallidas.mapNotNull { lista.indexOf(it).takeIf { i -> i >= 0 } }.toSet()
        val r = PoliticaErrores.trasFallarHaciaAtras(desde, lista.size, fallidasIdx,
            anteriorDe = { i -> t.getPreviousWindowIndex(i, modo, aleatorio).takeIf { it != C.INDEX_UNSET } },
            siguienteDe = { i -> t.getNextWindowIndex(i, modo, aleatorio).takeIf { it != C.INDEX_UNSET } })
        haciaAtras = r?.second ?: false
        return r?.first
    }

    // ¿La cola terminó porque todas las que quedan fallaron (y no por llegar al final)?
    private fun todasFallaron(desde: Int): Boolean {
        if (fallidas.isEmpty()) return false
        val t = currentTimeline
        if (t.isEmpty || desde >= t.windowCount) return false
        val n = if (repeticion == Player.REPEAT_MODE_ONE) desde else t.getNextWindowIndex(desde, repeticion, aleatorio)
        return n != C.INDEX_UNSET && siguienteSinFallar(desde) == null
    }

    // Errores de pista que el motor anotó y todavía no se atienden
    private fun atenderErrores(e: org.json.JSONObject) {
        val errores = e.optJSONArray("errores_pistas") ?: return
        for (i in 0 until errores.length()) {
            val err = errores.optJSONObject(i) ?: continue
            val token = err.optLong("token")
            if (token == 0L || token in erroresAtendidos) continue
            val fase = err.optString("fase")
            // Los de apertura y salida de la pista que suena se atienden cuando la sesión termina
            if (fase == "APERTURA" || fase == "SALIDA") continue
            erroresAtendidos += token
            val el = tokens[token] ?: continue
            val causa = CausasError.de(err)
            registrarCausa(el, token, err)
            when (fase) {
                "PREPARACION" -> if (siguientePedido?.first == token) {
                    siguientePedido = null
                    decidirTrasError(el, causa, fase, err.optString("mensaje"), enPreparacion = true)
                }
                // Terminó antes de tiempo: lo legible ya sonó y la cadena sigue sola
                "DECODIFICACION" -> if (causa == CausasError.ERROR_LECTURA && porLaRed(el) && el === lista.getOrNull(indice) && token == tokenActual &&
                    (intentos[el] ?: 0) < PoliticaErrores.INTENTOS_POR_LA_RED) {
                    // Se cortó el Wi-Fi a la mitad: se abre otra vez donde iba, en lugar de pasar a la siguiente
                    decidirTrasError(el, causa, fase, err.optString("mensaje"), enPreparacion = false)
                } else {
                    if (!CausasError.sonoLoLegible(causa)) fallidas += el
                    DiagnosticoReproduccion.registrar("RECUPERACION", NivelDiag.INFO, "CONTINUACION_COLA",
                        if (causa == CausasError.ARCHIVO_INCOMPLETO) "La pista está incompleta: sonó lo que había y la cola sigue"
                        else "La pista terminó con error; la cola sigue", OrigenDiag.AUTOMATICO,
                        datos = org.json.JSONObject().put("causa", causa).put("token_pista", token), pista = el.item.mediaId)
                }
            }
        }
    }

    // Evento con la causa del error (una sola vez por error)
    private fun registrarCausa(el: Elemento, token: Long, err: org.json.JSONObject) {
        val causa = CausasError.de(err)
        DiagnosticoReproduccion.registrar("ERROR_PISTA",
            if (CausasError.sonoLoLegible(causa) && err.optString("fase") == "DECODIFICACION") NivelDiag.ADVERTENCIA else NivelDiag.ERROR,
            causa, err.optString("mensaje"), OrigenDiag.MOTOR,
            datos = org.json.JSONObject().apply {
                put("fase", err.optString("fase"))
                put("codigo_motor", err.optString("codigo"))
                put("token_pista", token)
                put("intentos_previos", intentos[el] ?: 0)
            },
            motor = MotoresDiag.NEPANTLA, sesion = sesionPropia, pista = el.item.mediaId)
    }

    private fun porLaRed(el: Elemento) = com.project.nepantla.red.esUriRemota(el.usada ?: el.item.localConfiguration?.uri)

    internal val uriQueSuena: android.net.Uri? get() = lista.getOrNull(indice)?.usada

    // Qué archivo abrir: el de la fila, u otra copia de la misma canción en otro teléfono (Nepantla Red #6)
    private fun uriPara(el: Elemento): android.net.Uri? {
        val suya = el.item.localConfiguration?.uri ?: return null
        val otra = if (el.soloLaDeAqui || el.item.tramoCue != null) null else el.item.mediaId.toLongOrNull()?.let { id ->
            Telefonos.red?.biblioteca?.elegir(id, bluetooth = dispositivoEnCache().second in POR_BLUETOOTH)
        }
        return (otra ?: suya).also { el.usada = it }
    }

    // Aplica la política: reintentar, saltar o reabrir la salida
    private fun decidirTrasError(el: Elemento, causa: String, fase: String, mensaje: String, enPreparacion: Boolean) {
        // Bloque 6: un formato que Core no decodifica ya no se salta en silencio
        if (causa == CausasError.CODEC_NO_SOPORTADO) {
            val texto = textoFormatoNoCompatible(mensaje)
            avisar("$texto · «${el.item.mediaMetadata.title}»")
            DiagnosticoReproduccion.registrar("ERROR_PISTA", NivelDiag.ADVERTENCIA, "FORMATO_NO_COMPATIBLE", texto, OrigenDiag.MOTOR,
                org.json.JSONObject().put("mensaje", mensaje).put("fase", fase), pista = el.item.mediaId)
        }
        // La copia mejor del otro teléfono no llegó: suena la de aquí
        if (porLaRed(el) && !com.project.nepantla.red.esUriRemota(el.item.localConfiguration?.uri)) {
            el.soloLaDeAqui = true
            DiagnosticoReproduccion.registrar("RECUPERACION", NivelDiag.ADVERTENCIA, "COPIA_DE_AQUI", "La copia del otro teléfono no llegó: se usa la de aquí", OrigenDiag.AUTOMATICO, pista = el.item.mediaId)
            if (enPreparacion) principal.post { revisarSiguiente() } else { indice = lista.indexOf(el).coerceAtLeast(0); arrancar(posicionMs) }
            return
        }
        val previos = intentos[el] ?: 0
        val accion = PoliticaErrores.decidir(causa, previos, porLaRed(el))
        val datos = org.json.JSONObject().apply {
            put("causa", causa); put("fase", fase); put("intentos_previos", previos); put("mensaje", mensaje)
        }
        when (accion) {
            AccionRecuperacion.REINTENTO -> {
                intentos[el] = previos + 1
                DiagnosticoReproduccion.registrar("RECUPERACION", NivelDiag.ADVERTENCIA, "REINTENTO",
                    "Se reintenta la pista (intento ${previos + 1})", OrigenDiag.AUTOMATICO, datos = datos, pista = el.item.mediaId)
                if (enPreparacion) {
                    principal.post { revisarSiguiente() } // vuelve a pedir la misma
                } else {
                    indice = lista.indexOf(el).coerceAtLeast(0)
                    arrancar(posicionMs)
                }
            }
            AccionRecuperacion.SALTO_DE_PISTA -> {
                fallidas += el
                if (porLaRed(el)) avisar("«${el.item.mediaMetadata.title}» no llegó del otro teléfono (${Telefonos.red?.biblioteca?.ultimoFallo ?: mensaje})")
                DiagnosticoReproduccion.registrar("RECUPERACION", NivelDiag.ADVERTENCIA, "SALTO_AUTOMATICO_POR_ERROR",
                    "Se salta la pista ($causa)", OrigenDiag.AUTOMATICO, datos = datos.put("cancion", DiagnosticoReproduccion.cancionDe(el.item)), pista = el.item.mediaId)
                if (enPreparacion) {
                    principal.post { revisarSiguiente() } // prepara la que sigue a la mala
                } else {
                    val desde = lista.indexOf(el).coerceAtLeast(0)
                    val n = if (haciaAtras) trasFallarHaciaAtras(desde) else siguienteSinFallar(desde)
                    if (n == null) {
                        detenerCola(desde)
                    } else {
                        DiagnosticoReproduccion.registrar("RECUPERACION", NivelDiag.INFO, "CONTINUACION_COLA",
                            "La cola sigue con la pista ${n + 1}", OrigenDiag.AUTOMATICO, pista = lista[n].item.mediaId)
                        DiagnosticoReproduccion.marcarTransicionInterna("SALTO_POR_ERROR", "SALTO_AUTOMATICO_POR_ERROR")
                        indice = n
                        posicionMs = 0
                        arrancar(0)
                    }
                }
            }
            AccionRecuperacion.REABRIR_SALIDA -> {
                // No es culpa de la pista: se reabre la salida en la misma posición
                DiagnosticoReproduccion.registrar("RECUPERACION", NivelDiag.ADVERTENCIA, "REAPERTURA_SALIDA",
                    "Error de la salida de audio: se reabre", OrigenDiag.AUTOMATICO, datos = datos, pista = el.item.mediaId)
                recuperarSalida(null)
            }
        }
    }

    // La cola termina de forma controlada: o se llegó al final, o todas las que quedan fallaron
    private fun detenerCola(desde: Int) {
        val porErrores = todasFallaron(desde) || fallidas.isNotEmpty()
        anotarParada(if (porErrores) "No quedó ninguna canción que se pudiera reproducir (${fallidas.size} fallaron)" else "Se acabó la fila")
        terminado = true
        pausaPorFoco.cancelar()
        motivoPlayWhenReady = Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM
        playWhenReady = false
        abandonarFoco() // terminó la cola: ya no se necesita el foco
        actualizarWakeLock()
        posicionMs = 0
        siguientePedido = null
        if (porErrores) {
            DiagnosticoReproduccion.registrar("RECUPERACION", NivelDiag.ERROR, "COLA_DETENIDA",
                "Ninguna de las pistas que quedan se pudo reproducir", OrigenDiag.AUTOMATICO,
                datos = org.json.JSONObject().put("pistas_fallidas", fallidas.size).put("pistas_en_cola", lista.size))
        }
    }

    // La sesión terminó por un error: se decide por la causa de la pista que sonaba
    private fun sesionFallida(e: org.json.JSONObject) {
        // El DAC ya no estaba: no es culpa de la canción, y la siguiente fallaría igual
        if (UsbDac.siSePerdio()) { sesionPropia = -1; siguientePedido = null; return }
        DiagnosticoReproduccion.resumenSesionNepantla(e, "ERROR")
        if (detenerSiNoCabe(e)) return
        val el = tokens[tokenActual] ?: lista.getOrNull(indice)
        val errores = e.optJSONArray("errores_pistas")
        val err = (0 until (errores?.length() ?: 0)).mapNotNull { errores?.optJSONObject(it) }
            .lastOrNull { it.optLong("token") == tokenActual }
        sesionPropia = -1
        siguientePedido = null
        if (err == null || el == null) {
            // Sin pista culpable: falla del motor mismo
            RegistroErrores.anotar(context, "Motor Nepantla: ${e.optString("motivo")}")
            DiagnosticoReproduccion.registrar("MOTOR", NivelDiag.ERROR, "ERROR_FATAL_MOTOR",
                "El motor no pudo seguir: ${e.optString("motivo")}", OrigenDiag.MOTOR, motor = MotoresDiag.NEPANTLA)
            el?.let { decidirTrasError(it, CausasError.DESCONOCIDO, "MOTOR", e.optString("motivo"), enPreparacion = false) }
            return
        }
        erroresAtendidos += tokenActual
        registrarCausa(el, tokenActual, err)
        // Bloque 6: aviso visible cuando una pista se salta por atorarse
        if (err.optString("codigo") == "SESION_ATORADA") {
            avisar("«${el.item.mediaMetadata.title}» se atoró y se saltó")
        }
        RegistroErrores.anotar(context, "Motor Nepantla: ${err.optString("categoria")} en «${el.item.mediaMetadata.title}»")
        decidirTrasError(el, err.optString("categoria", CausasError.DESCONOCIDO), err.optString("fase"), err.optString("mensaje"), enPreparacion = false)
    }

    // Aviso breve en pantalla (hilo principal)
    private fun avisar(texto: String) {
        principal.post { android.widget.Toast.makeText(context, texto, android.widget.Toast.LENGTH_LONG).show() }
    }

    // ----- Reaplicar la configuración en la canción que suena (0.15.0 #3) -----
    // Reabre la sesión en la posición actual como una búsqueda: Core apaga lo que suena con el
    // fundido de salida, la sesión nueva (con la configuración nueva) entra con el de entrada y
    // reutiliza el flujo de AAudio si la frecuencia no cambia. En pausa sigue en pausa. La cola,
    // el índice y la posición no cambian; la siguiente precargada se vuelve a pedir (revisarSiguiente
    // en el sondeo de la sesión nueva) y se prepara con la configuración nueva.
    // Cambios seguidos (p. ej. tocar varias opciones) se agrupan: se reabre una vez, ~300 ms
    // después del último.
    private val agrupador = AgrupadorCambios(REAPLICAR_ESPERA_MS)
    private val reaplicarAgrupado: Runnable = object : Runnable {
        override fun run() {
            val falta = agrupador.faltan(ahora()) ?: return
            if (falta > 0) principal.postDelayed(this, falta) else reaplicarAhora(agrupador.tomar())
        }
    }

    internal fun reaplicarConfiguracion(motivo: String) {
        if (liberado) return
        agrupador.pedir(motivo, ahora())
        principal.removeCallbacks(reaplicarAgrupado)
        principal.postDelayed(reaplicarAgrupado, REAPLICAR_ESPERA_MS)
    }

    private fun reaplicarAhora(motivos: List<String>) {
        if (liberado) return
        val accion = decidirReaplicacion(lista.isNotEmpty(), preparado, terminado, arrancando, sesionPropia >= 0)
        val datos = org.json.JSONObject().put("motivos", org.json.JSONArray(motivos)).put("accion", accion.name)
            .put("posicion_ms", posicionMs).put("en_pausa", !playWhenReady)
            .put("remuestreo", configRemuestreo().aJson())
        DiagnosticoReproduccion.registrar("MOTOR", NivelDiag.INFO, "CONFIGURACION_REAPLICADA",
            when (accion) {
                Reaplicacion.NADA -> "Configuración nueva: sin sesión abierta, la usará la siguiente canción que empiece"
                Reaplicacion.VOLVER_A_PEDIR -> "Configuración nueva: la canción aún no sonaba, se vuelve a pedir"
                Reaplicacion.REABRIR -> "Configuración nueva aplicada a la canción que suena en ${posicionMs} ms" + if (!playWhenReady) " (en pausa)" else ""
            }, OrigenDiag.USUARIO, datos)
        when (accion) {
            Reaplicacion.NADA -> return
            Reaplicacion.VOLVER_A_PEDIR -> arrancar(posicionMs, fundidoEntrada = true)
            Reaplicacion.REABRIR -> reabrirSesion()
        }
    }

    // Cierra la sesión propia con fundido (en hiloMotor) y, ya con la posición exacta que dio
    // Core, abre la nueva con fundido de entrada. Si entretanto se pidió otra cosa (saltar,
    // buscar, detener), esa orden manda y esto no hace nada.
    private fun reabrirSesion() {
        val vieja = sesionPropia
        // Con una búsqueda que Core aún no confirma, la posición buena es la pedida
        // (y si se saltó a otra que aún no se oye, su principio)
        val buscando = sincronizador.pendiente || saltoPendiente != 0L
        saltoPendiente = 0
        val orden = ordenMotor.incrementAndGet()
        com.project.nepantla.red.BibliotecaRemota.turnoDeAbrir.incrementAndGet()
        arrancando = true
        sesionPropia = -1
        estadoMotor = null
        siguientePedido = null
        tokenSiguienteVigente = 0
        actualizarWakeLock()
        invalidateState()
        enHiloMotor {
            if (ordenMotor.get() != orden) return@enHiloMotor
            val r = MotorNepantla.cerrarParaReabrir(vieja)
            sesionEnMotor = -1
            principal.post {
                if (liberado || ordenMotor.get() != orden) return@post
                // ¿Ya se oía la siguiente (gapless) y el sondeo aún no lo notaba?
                val oida = r?.optLong("token", 0) ?: 0
                if (oida != 0L && oida != tokenActual) avanzarPorMotor(oida)
                if (!buscando && r != null) posicionMs = r.optLong("posicion_ms", posicionMs)
                arrancar(posicionMs, fundidoEntrada = true)
            }
        }
    }

    // Reinicia la pista actual en la misma posición (sin gapless; caso raro)
    private fun reiniciarActual(motivo: String) {
        DiagnosticoReproduccion.registrar("MOTOR", NivelDiag.INFO, "REINICIO_SESION", "Se reinicia la pista actual ($motivo)",
            OrigenDiag.AUTOMATICO, datos = org.json.JSONObject().put("motivo", motivo).put("posicion_ms", posicionMs))
        cerrarSesion(motivo)
        arrancar(posicionMs)
    }

    // El dispositivo de salida se fue (o cambió): sesión nueva en la misma posición,
    // respetando si estaba en pausa. Cuánto se insiste: RecuperacionSalida.
    private fun recuperarSalida(e: org.json.JSONObject?) {
        // USB exclusivo: se fue el DAC. Pausa, y no se abre otra salida
        if (UsbDac.siSePerdio()) return
        val espera = recuperacion.perdida(ahora())
        e?.let { DiagnosticoReproduccion.resumenSesionNepantla(it, "SALIDA_DESCONECTADA") }
        if (espera == null) {
            if (playWhenReady) anotarParada("La salida de audio se perdió varias veces seguidas")
            DiagnosticoReproduccion.registrar("SALIDA", NivelDiag.ERROR, "RECUPERACION_FALLIDA",
                "La salida se perdió varias veces seguidas; se pausa la reproducción", OrigenDiag.AUTOMATICO)
            RegistroErrores.anotar(context, "Motor Nepantla: la salida de audio se perdió varias veces seguidas")
            detenerEnFondo()
            pausaPorFoco.cancelar()
            motivoPlayWhenReady = Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY
            playWhenReady = false
            abandonarFoco()
            actualizarWakeLock()
            return
        }
        // El dispositivo cambió: lo detectado antes ya no vale (el plan se vuelve a calcular)
        PropiedadesAudio.refrescar()
        // La desconexión la produce el sistema; la reapertura la hace el reproductor solo
        DiagnosticoReproduccion.registrar("SALIDA", NivelDiag.ADVERTENCIA, "RECUPERACION_SALIDA",
            "La salida de audio se perdió; se reabre en ${posicionMs} ms", OrigenDiag.AUTOMATICO,
            org.json.JSONObject().put("posicion_ms", posicionMs).put("sesion_anterior", sesionPropia).put("espera_ms", espera))
        detenerEnFondo()
        if (espera == 0L) arrancar(posicionMs) else {
            // Cuenta como arrancando: el teléfono no se duerme, y un play no abre otra encima. Lo que se pida entretanto manda
            val orden = ordenMotor.incrementAndGet()
            arrancando = true
            actualizarWakeLock()
            principal.postDelayed({ if (!liberado && ordenMotor.get() == orden) arrancar(posicionMs) }, espera)
        }
    }

    // Cierra la sesión propia (con su resumen si se está grabando un diagnóstico)
    // (en hiloMotor: el resumen se registra de vuelta en el hilo principal)
    private fun cerrarSesion(motivo: String) {
        detenerEnFondo(if (sesionPropia >= 0 && DiagnosticoReproduccion.activo) motivo else null)
    }

    // Detiene la sesión propia en hiloMotor (también la que esté arrancando). Con `resumen`,
    // registra el resumen de la sesión en el diagnóstico.
    private fun detenerEnFondo(resumen: String? = null) {
        ordenMotor.incrementAndGet()
        arrancando = false
        sesionPropia = -1
        estadoMotor = null
        siguientePedido = null
        tokenSiguienteVigente = 0
        saltoPendiente = 0
        actualizarWakeLock()
        enHiloMotor {
            val sesion = sesionEnMotor
            if (sesion < 0) return@enHiloMotor
            val e = if (resumen != null) MotorNepantla.estado()?.takeIf { it.optLong("sesion", -1) == sesion } else null
            MotorNepantla.detenerSi(sesion)
            sesionEnMotor = -1
            if (e != null) principal.post { DiagnosticoReproduccion.resumenSesionNepantla(e, resumen!!) }
        }
    }

    // La sesión terminó sin pista encadenada (fin de la cola, o la siguiente no llegó a tiempo)
    private fun avanzar() {
        haciaAtras = false
        sesionPropia = -1
        siguientePedido = null
        tokens[tokenActual]?.let { if (it !in fallidas) { fallidas.clear(); intentos.clear() } }
        val seAcaboElTiempo = terminaConElTemporizador()
        if (seAcaboElTiempo) Temporizador.cancelar()
        if (modo == ModoRepeticion.UNA_Y_PARAR || seAcaboElTiempo) return pararEnLaSiguiente()
        val siguiente = siguienteSinFallar()
        if (siguiente == null) {
            detenerCola(indice)
        } else {
            DiagnosticoReproduccion.marcarTransicionInterna(
                if (fallidas.isEmpty()) "FIN_DE_CANCION_SIN_ENCADENAR" else "SALTO_POR_ERROR",
                if (siguiente == indice) "REPETICION_AUTOMATICA" else "CAMBIO_PISTA_AUTOMATICO"
            )
            indice = siguiente
            posicionMs = 0
            arrancar(0)
        }
    }

    // ----- Motor -----
    // Pide la sesión de Core en hiloMotor; el hilo principal solo deja el estado listo
    // `fundidoEntrada`: reabre la canción que sonaba (reaplicar): entra con fundido si no está en pausa
    private fun arrancar(desdeMs: Long, fundidoEntrada: Boolean = false) {
        // Sin la librería nativa: ni un intento, ni reintentos
        // en cadena por toda la cola; el reproductor sigue siendo un Player válido, en pausa
        if (!MotorNepantla.disponible) { sinMotor(); return }
        val el = lista.getOrNull(indice) ?: return
        val uri = uriPara(el) ?: return
        // Antes del plan de salida, que depende de la velocidad
        aplicarSonidoDeLista()
        terminado = false
        siguientePedido = null
        tokenSiguienteVigente = 0
        saltoPendiente = 0
        val yaSonaba = tokens[tokenActual] === el
        val token = nuevoToken(el)
        // Plan de salida del detector: el mezclador a su frecuencia, en el dispositivo actual.
        // Si la detección está en caché va ya; si no, la sesión arranca (abre el archivo) y lo
        // espera mientras un hilo aparte detecta: la interfaz nunca se bloquea.
        val generacion = PropiedadesAudio.generacion.value
        val enCache = DetectorSalida.planEnCache()?.let(AjustesAudio::planConAjustes)
        planSesion = enCache
        deteccionSesion = if (enCache == null) null else PropiedadesAudio.enCache("deteccion")
        generacionPlan = generacion
        enCache?.let { registrarPlan(it) }
        val orden = ordenMotor.incrementAndGet()
        arrancando = true
        sesionPropia = -1
        tokenActual = token
        posicionMs = desdeMs
        sincronizador.buscar(desdeMs, ahora())
        if (playWhenReady && UsbDac.faltaReconectar(context)) negarReproduccion(RECONECTAR) else if (playWhenReady && !pedirFoco(siFalta = true)) negarPorFoco()
        actualizarWakeLock()
        val remuestreo = configRemuestreo()
        val gan = ganancia(el, yaSonaba)
        val item = el.item
        val pausada = !playWhenReady
        val plan = enCache?.aJson() ?: MotorNepantla.PLAN_PENDIENTE
        enHiloMotor {
            // Con saltos rápidos solo arranca la última pedida (las de en medio ni se abren)
            if (ordenMotor.get() != orden) return@enHiloMotor
            val vieja = sesionEnMotor
            val peticion = conEqDePista(gan, item, token)
            val error = RadioNucleo.conMotor {
                MotorNepantla.reproducirUri(context, uri, remuestreo = remuestreo, token = token, plan = plan, ganancia = peticion,
                    fundidoEntrada = fundidoEntrada && !pausada)
            }
            val sesion = sesionTrasArrancar(error, MotorNepantla.ultimaSesion) { MotorNepantla.detenerSi(vieja) }
            sesionEnMotor = sesion
            if (error == null) {
                if (desdeMs > 0) MotorNepantla.buscar(desdeMs)
                if (pausada) MotorNepantla.pausar(true)
            }
            principal.post { alArrancar(orden, el, token, sesion, error, planPendiente = enCache == null) }
        }
    }

    // El motor nativo no cargó: se queda en pausa y se avisa (la interfaz ya muestra su diálogo
    // al tocar play; esto cubre los controles externos: notificación, Bluetooth, pantalla de bloqueo)
    private fun sinMotor() {
        arrancando = false
        sesionPropia = -1
        siguientePedido = null
        pausaPorFoco.cancelar()
        // Reproducir no puede cumplirse: Media3 lo ve como pausa suprimida
        motivoPlayWhenReady = Player.PLAY_WHEN_READY_CHANGE_REASON_SUPPRESSED_TOO_LONG
        playWhenReady = false
        abandonarFoco()
        actualizarWakeLock()
        RegistroErrores.anotar(context, "Motor Nepantla no disponible: ${MotorNepantla.errorCarga ?: "no está incluido en esta compilación"}")
        avisar("Nepantla Core no está disponible en este dispositivo: no se puede reproducir")
        invalidateState()
    }

    // De vuelta en el hilo principal con la sesión arrancada (o el error)
    private fun alArrancar(orden: Long, el: Elemento, token: Long, sesion: Long, error: String?, planPendiente: Boolean) {
        // Ya se pidió otra cosa: esa orden (en hiloMotor, después) detiene esta sesión
        if (liberado || orden != ordenMotor.get()) return
        arrancando = false
        if (error != null) {
            // Ni siquiera se pudo pasar el archivo al motor (Android no lo abrió)
            RegistroErrores.anotar(context, "Motor Nepantla no pudo abrir «${el.item.mediaMetadata.title}»: $error")
            DiagnosticoReproduccion.registrar("ERROR_PISTA", NivelDiag.ERROR, CausasError.ERROR_LECTURA,
                "No se pudo abrir el archivo: $error", OrigenDiag.APLICACION, pista = el.item.mediaId)
            decidirTrasError(el, CausasError.ERROR_LECTURA, "APERTURA", error, enPreparacion = false)
            actualizarWakeLock()
            invalidateState()
            return
        }
        tokenActual = token
        sesionPropia = sesion
        registrarEqAplicado(token, "INICIO")
        // Un cambio de EQ mientras arrancaba no se recalculó (sin sesión): se revisa ahora (si
        // nada cambió, la caché responde y no se manda nada)
        recalcularEqEnVivo()
        // Recién abierta: el motor inicializa y llena el búfer hasta el primer sondeo
        estadoMotor = "INICIALIZANDO"
        actualizarWakeLock()
        // Reproducir o pausar pudo cambiar mientras arrancaba
        MotorNepantla.pausar(!playWhenReady)
        if (planPendiente) {
            enSegundoPlano {
                val plan = calcularPlan()
                // "" = sin plan (la detección falló): Core sigue como antes
                MotorNepantla.fijarPlan(sesion, plan?.aJson() ?: "")
                principal.post {
                    if (!liberado && sesionPropia == sesion) {
                        planSesion = plan
                        deteccionSesion = if (plan == null) null else PropiedadesAudio.enCache("deteccion")
                        plan?.let { registrarPlan(it) }
                    }
                }
            }
        }
        activarSondeo()
        invalidateState()
    }

    private fun sesionViva(): Boolean {
        // Arrancando en hiloMotor: cuenta como viva (no se pide otro arranque encima)
        if (arrancando) return true
        if (sesionPropia < 0) return false
        val e = MotorNepantla.estado() ?: return false
        return e.optLong("sesion", -1) == sesionPropia &&
            e.optString("estado") !in setOf("COMPLETADO", "DETENIDO", "ERROR_FATAL", "VACIANDO")
    }

    // true = estaba sonando y se pausó
    private fun pausarInterno(motivo: Int): Boolean {
        if (!playWhenReady) return false
        motivoPlayWhenReady = motivo
        playWhenReady = false
        // Sin audífonos ni DAC, lo que faltara del fundido saldría por la bocina
        MotorNepantla.pausar(true, deGolpe = motivo == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY,
            breve = motivo == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS)
        // Pérdida transitoria: el foco se conserva para que llegue el GAIN. Cualquier otra pausa
        // del sistema (permanente, audífonos) lo abandona.
        if (pausaPorFoco.abandonaAlPausar()) abandonarFoco()
        actualizarWakeLock()
        invalidateState()
        return true
    }

    // ----- USB exclusivo (UsbDac.kt). En el hilo principal -----

    // Como al quitar los audífonos: el foco no la reanuda
    internal fun pausarPorUsb() {
        if (pausarSinVolver(Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY)) anotarParada("El DAC USB se fue o cambió de modo")
    }

    // Entró o salió: la salida es otra, y el volumen es de otro
    internal fun alCambiarUsb() {
        if (liberado) return
        AjustesAudio.aplicarCrossfeed()
        // Cada modo tiene su tope. Al salir, el extra también se quita
        UsbDac.fijarVolumen(UsbDac.volumen)
        AjustesAudio.aplicarEfectos()
        reaplicarConfiguracion("USB_EXCLUSIVO")
        invalidateState()
    }

    override fun fijarVolumen(nivel: Int) { UsbDac.fijarVolumen(nivel); invalidateState() }
    override fun handleSetDeviceVolume(deviceVolume: Int, flags: Int): ListenableFuture<*> { UsbDac.fijarVolumen(deviceVolume); return Futures.immediateVoidFuture() }
    override fun handleIncreaseDeviceVolume(flags: Int) = handleSetDeviceVolume(UsbDac.volumen + 1, flags)
    override fun handleDecreaseDeviceVolume(flags: Int) = handleSetDeviceVolume(UsbDac.volumen - 1, flags)

    // Volvió el foco (AUDIOFOCUS_GAIN): reanuda solo si la pausa la causó una pérdida transitoria.
    // El motivo es AUDIO_FOCUS_LOSS: el oyente del diagnóstico ya lo anota como REANUDACION_SISTEMA
    // (PERDIDA_DE_FOCO), no como del usuario.
    private fun reanudarPorFoco() {
        if (!pausaPorFoco.foco()) return
        if (playWhenReady || terminado || !preparado || lista.isEmpty()) return
        motivoPlayWhenReady = Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS
        playWhenReady = true
        // El foco ya es nuestro (acaba de volver): no se pide otra vez
        if (sesionViva()) { MotorNepantla.pausar(false); activarSondeo() } else arrancar(posicionMs)
        actualizarWakeLock()
        invalidateState()
    }

    // true = el foco se concedió (o no hay AudioManager). Negado (p. ej. llamada en curso): no se reproduce.
    // `siFalta`: la siguiente canción, o la misma reabierta. Con el foco puesto no se vuelve a pedir: Android podía negarlo en
    // segundo plano, y la música quedaba en pausa entre una canción y otra
    private fun pedirFoco(siFalta: Boolean = false): Boolean {
        RadioNucleo.cederAMusica()
        if (siFalta && tieneFoco) return true
        return focoConcedido(audioManager?.requestAudioFocus(solicitudFoco)).also { tieneFoco = it }
    }

    // La radio va a usar el motor: la música se pausa y suelta su sesión. Play la vuelve a abrir donde iba. Lo que devuelve
    // termina cuando la sesión ya está cerrada
    internal fun cederMotor(): java.util.concurrent.Future<*>? {
        if (liberado) return null
        if (playWhenReady) pause()
        pausaPorFoco.cancelar()
        if (sesionPropia >= 0 || arrancando) detenerEnFondo()
        invalidateState()
        return runCatching { hiloMotor.submit { } }.getOrNull()
    }

    private fun abandonarFoco() { tieneFoco = false; audioManager?.abandonAudioFocusRequest(solicitudFoco) }

    // Android negó el foco: se queda en pausa (sin mandar nada al motor) y se avisa. No queda
    // nada pendiente de reanudar: el GAIN de una petición negada no llega.
    private fun negarPorFoco() = negarReproduccion("No se puede reproducir ahora: otra app tiene el audio (¿una llamada?)")

    private fun negarReproduccion(motivo: String) {
        pausaPorFoco.cancelar()
        motivoPlayWhenReady = Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS
        playWhenReady = false
        MotorNepantla.pausar(true)
        actualizarWakeLock()
        anotarParada(motivo)
        avisar(motivo)
        invalidateState()
    }

    // ----- Estado para Media3 -----
    private val dicho = LoDicho<Elemento>({ it.item }, { it.duracionMs })

    private fun estadoDeAhora() = estadoReproduccion(
        hayCola = lista.isNotEmpty(), terminado = terminado, preparado = preparado,
        arrancando = arrancando, estadoMotor = if (sesionPropia >= 0) estadoMotor else null,
        busquedaPendiente = sesionPropia >= 0 && sincronizador.pendiente
    )

    // Todo lo que va en getState, menos la fila y la posición
    private fun restoDeAhora(estado: Int): List<Any?> =
        listOf(AjustesAudio.bitPerfect, indice, playWhenReady, pausaPorFoco.activa, motivoPlayWhenReady, estado, modo, aleatorio, AjustesAudio.tempo, UsbDac.exclusivo, UsbDac.volumen, UsbDac.pasosMaximos())

    // 0 = no avanza. Recién saltada con crossfade, tampoco hasta que se oye
    private fun avanceDeAhora(estado: Int) =
        if (playWhenReady && estado == Player.STATE_READY && saltoPendiente == 0L) AjustesAudio.tempo.velocidad else 0f

    private fun hayAlgoNuevo(): Boolean = estadoDeAhora().let { dicho.cambio(lista, restoDeAhora(it), posicionMs, avanceDeAhora(it), android.os.SystemClock.elapsedRealtime()) }

    override fun getState(): State {
        candado.revisar(lista, indice)
        acomodarFila()
        val usb = UsbDac.exclusivo != null
        val comandos = Player.Commands.Builder().addAll(*comandosDelReproductor(AjustesAudio.bitPerfect))
            .apply { if (usb) addAll(Player.COMMAND_GET_DEVICE_VOLUME, Player.COMMAND_SET_DEVICE_VOLUME_WITH_FLAGS, Player.COMMAND_ADJUST_DEVICE_VOLUME_WITH_FLAGS) }.build()
        val playlist = lista.map {
            MediaItemData.Builder(it.uid)
                .setMediaItem(it.item)
                .setDurationUs(if (it.duracionMs == C.TIME_UNSET) C.TIME_UNSET else it.duracionMs * 1000)
                .setIsSeekable(true)
                .build()
        }
        val estado = estadoDeAhora()
        val avance = avanceDeAhora(estado)
        dicho.anotar(lista, restoDeAhora(estado), posicionMs, avance, android.os.SystemClock.elapsedRealtime())
        val tempo = AjustesAudio.tempo
        return State.Builder()
            .setAvailableCommands(comandos)
            .setPlaylist(playlist)
            .setCurrentMediaItemIndex(if (lista.isEmpty()) C.INDEX_UNSET else indice.coerceIn(0, lista.size - 1))
            // Esperando el foco, sigue «reproduciendo» pero callada: así conserva el primer plano (PausaPorFoco)
            .setPlayWhenReady(playWhenReady || pausaPorFoco.activa, if (pausaPorFoco.activa) Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST else motivoPlayWhenReady)
            .setPlaybackSuppressionReason(if (pausaPorFoco.activa) Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS else Player.PLAYBACK_SUPPRESSION_REASON_NONE)
            // En USB exclusivo Android ya no pone el volumen: así sus teclas y la barra mueven el del DAC
            .setDeviceInfo(if (usb) DeviceInfo.Builder(DeviceInfo.PLAYBACK_TYPE_REMOTE).setMaxVolume(UsbDac.pasosMaximos()).build() else DeviceInfo.UNKNOWN)
            .setDeviceVolume(if (usb) UsbDac.volumen else 0)
            .setPlaybackState(estado)
            .setRepeatMode(modo.media3)
            .setShuffleModeEnabled(aleatorio)
            .setPlaybackParameters(PlaybackParameters(tempo.velocidad, tempo.factorTono))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build())
            .setContentPositionMs(if (avance > 0f) PositionSupplier.getExtrapolating(posicionMs, avance) else PositionSupplier.getConstant(posicionMs))
            .build()
    }

    // ----- Cola guardada (0.14.0 #4) -----

    // Filas para guardar: ids en el orden en que suena (URI solo en las propias) y, con aleatorio,
    // el lugar de cada una en el orden original. Hilo principal.
    internal fun filasCola(): List<FilaCola> {
        val lista = ventana.completa(lista)
        val ordenOriginal = mezcla.ordenOriginal()?.let { original ->
            val lugar = java.util.IdentityHashMap<Elemento, Int>()
            lista.forEachIndexed { i, e -> lugar[e] = i }
            original.map { lugar[it] ?: -1 }
        }
        val posOriginal = posicionesOriginales(lista.size, ordenOriginal)
        return lista.mapIndexed { i, e ->
            val id = e.item.mediaId.toLongOrNull() ?: 0L
            val uri = e.item.localConfiguration?.uri?.toString().takeIf { id < 0 }
            FilaCola(id, if (e.item.tramoCue != null) PREFIJO_CUE + uri else uri, posOriginal[i], e.item.origenGuardado)
        }
    }

    // Estado para guardar (índice, id de la actual, posición, repetir, aleatorio). Hilo principal.
    internal fun estadoCola(): EstadoCola = EstadoCola(
        version = VERSION_COLA_GUARDADA,
        indice = indice + ventana.ocultasAntes,
        mediaIdActual = lista.getOrNull(indice)?.item?.mediaId?.toLongOrNull(),
        posicionMs = if (lista.isEmpty()) 0L else currentPosition.coerceAtLeast(0),
        repeticion = modo.codigo,
        aleatorio = aleatorio,
        bloqueadas = bloqueadas,
        infinita = infinita
    )

    // Aplica la cola restaurada, en pausa y sin abrir el motor (lo abre el primer play: la sesión
    // de Media3 prepara un reproductor en IDLE). Solo si la cola está vacía. true = se aplicó.
    internal fun restaurarCola(r: ColaRestaurada): Boolean {
        if (liberado || lista.isNotEmpty() || r.items.isEmpty()) return false
        val elementos = r.items.map { Elemento(it) }
        lista.addAll(elementos)
        indice = r.indice.coerceIn(0, lista.lastIndex)
        posicionMs = r.posicionMs.coerceAtLeast(0)
        modo = ModoRepeticion.deCodigo(r.repeticion)
        infinita = r.infinita
        mezcla.restaurar(lista, r.ordenOriginal?.mapNotNull { elementos.getOrNull(it) })
        candado.cerrar(lista, indice, r.bloqueadas)
        acomodarFila()
        aplicarSonidoDeLista()
        terminado = false
        invalidateState()
        return true
    }

    // onPlaybackResumption devuelve la cola que ya tiene el reproductor y la sesión la vuelve a
    // mandar con setMediaItems: esa vez no se rehace (ni se baraja de nuevo ni se reinicia el motor)
    private var reanudacionEsperada: List<String>? = null

    internal fun esperarReanudacion() {
        reanudacionEsperada = lista.map { it.item.mediaId }
    }

    internal fun itemsCola(): List<MediaItem> = lista.map { it.item }
    internal val indiceCola: Int get() = indice

    // ----- Órdenes de Media3 -----
    override fun handleSetMediaItems(mediaItems: MutableList<MediaItem>, startIndex: Int, startPositionMs: Long): ListenableFuture<*> {
        val esperada = reanudacionEsperada
        reanudacionEsperada = null
        if (esperada != null && esperada == mediaItems.map { it.mediaId } && esperada.isNotEmpty() &&
            (startIndex == C.INDEX_UNSET || startIndex == indice)
        ) {
            if (startPositionMs != C.TIME_UNSET) posicionMs = startPositionMs
            return Futures.immediateVoidFuture()
        }
        return MedidorHiloPrincipal.medir("cola_nueva") {
            pausaPorFoco.cancelar()
            cerrarSesion("COLA_NUEVA")
            haciaAtras = false
            fallidas.clear(); intentos.clear()
            olvidarContinuacion()
            val fijas = candado.bloqueadas(lista, indice)
            lista.clear()
            ventana.olvidar()
            lista.addAll(mediaItems.map { Elemento(it) })
            indice = if (startIndex == C.INDEX_UNSET) 0 else startIndex.coerceIn(0, (lista.size - 1).coerceAtLeast(0))
            // Las bloqueadas siguen a la que se tocó
            if (lista.isNotEmpty()) lista.addAll(indice + 1, fijas)
            // Con el aleatorio encendido, la cola nueva se baraja (la que empieza va primero)
            indice = mezcla.alFijar(lista, indice, bloqueadas)
            posicionMs = if (startPositionMs == C.TIME_UNSET) 0 else startPositionMs
            terminado = false
            if (preparado && lista.isNotEmpty()) arrancar(posicionMs) else aplicarSonidoDeLista()
            Futures.immediateVoidFuture()
        }
    }

    override fun handleAddMediaItems(index: Int, mediaItems: MutableList<MediaItem>): ListenableFuture<*> {
        val nuevos = mediaItems.map { Elemento(it, puesta = true) }
        val en = candado.lugarPara(lista, indice, index)
        lista.addAll(en, nuevos)
        if (en <= indice && lista.size > nuevos.size) indice += nuevos.size
        mezcla.alAgregar(lista, en, nuevos)
        alCambiarCola()
        return Futures.immediateVoidFuture()
    }

    override fun handleMoveMediaItems(fromIndex: Int, toIndex: Int, newIndex: Int): ListenableFuture<*> {
        val actual = lista.getOrNull(indice)
        val nueva = lista.toMutableList()
        val movidos = lista.subList(fromIndex, toIndex).toList()
        repeat(toIndex - fromIndex) { nueva.removeAt(fromIndex) }
        nueva.addAll(newIndex.coerceAtMost(nueva.size), movidos)
        val i = actual?.let { nueva.indexOf(it) }?.coerceAtLeast(0) ?: indice
        if (!candado.respeta(lista, indice, nueva, i)) return Futures.immediateVoidFuture()
        lista.clear()
        lista.addAll(nueva)
        indice = i
        alCambiarCola()
        return Futures.immediateVoidFuture()
    }

    override fun handleRemoveMediaItems(fromIndex: Int, toIndex: Int): ListenableFuture<*> {
        // Las bloqueadas no se quitan; vaciar la fila entera, sí
        val todas = fromIndex == 0 && toIndex >= lista.size
        if (!todas && fromIndex <= indice + bloqueadas && toIndex > indice + 1 && bloqueadas > 0) return Futures.immediateVoidFuture()
        val actual = lista.getOrNull(indice)
        val quitaActual = indice in fromIndex until toIndex
        mezcla.alQuitar(if (todas) ventana.completa(lista) else lista.subList(fromIndex, toIndex).toList())
        if (todas) ventana.olvidar()
        repeat(toIndex - fromIndex) { lista.removeAt(fromIndex) }
        if (lista.isEmpty()) {
            cerrarSesion("COLA_VACIA"); indice = 0
            aplicarSonidoDeLista()
        } else if (quitaActual) {
            indice = fromIndex.coerceAtMost(lista.size - 1)
            posicionMs = 0
            if (preparado) arrancar(0) else aplicarSonidoDeLista()
        } else {
            actual?.let { indice = lista.indexOf(it).coerceAtLeast(0) }
            alCambiarCola()
        }
        fallidas.retainAll(lista.toSet())
        return Futures.immediateVoidFuture()
    }

    override fun handlePrepare(): ListenableFuture<*> {
        preparado = true
        if (lista.isNotEmpty() && !sesionViva()) arrancar(posicionMs)
        return Futures.immediateVoidFuture()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        return MedidorHiloPrincipal.medir("reproducir_pausar") {
            if (!playWhenReady && (this.playWhenReady || pausaPorFoco.activa)) anotarParada("Pausa pedida desde ${PlaybackService.quienPide() ?: "la app"}")
            val sonaba = this.playWhenReady
            this.playWhenReady = playWhenReady
            motivoPlayWhenReady = Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST
            reconexion.ordenDelUsuario()
            // Play o pausa del usuario: la pausa ya no es «por el foco»
            pausaPorFoco.cancelar()
            if (playWhenReady && UsbDac.faltaReconectar(context)) {
                // Al salir del USB exclusivo, el teléfono está mudo hasta reconectar el DAC
                negarReproduccion(RECONECTAR)
            } else if (playWhenReady && !pedirFoco()) {
                // Foco negado (llamada en curso…): no se reproduce, se queda en pausa
                negarPorFoco()
            } else if (playWhenReady) {
                // Sonará por el altavoz porque se acaban de ir los audífonos: que no sea sorpresa
                if (reconexion.avisarAltavoz(dispositivoEnCache().second, ahora())) avisar("Sonando por el altavoz")
                if (terminado) { indice = 0; posicionMs = 0; terminado = false }
                if (preparado && sesionViva()) { MotorNepantla.pausar(false); activarSondeo() }
                else if (preparado && lista.isNotEmpty()) arrancar(posicionMs)
            } else {
                // Con la radio puesta, la sesión es suya
                if (!RadioNucleo.usaElMotor) MotorNepantla.pausar(true)
                if (sonaba && UsbDac.tardaEnSoltarse()) avisar(ESPERA_AL_PAUSAR)
                abandonarFoco() // pausa del usuario: ya no se necesita el foco
            }
            actualizarWakeLock()
            Futures.immediateVoidFuture()
        }
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        return MedidorHiloPrincipal.medir("cambio_de_pista") {
            val destino = if (positionMs == C.TIME_UNSET) 0 else positionMs
            if (mediaItemIndex == indice && saltoPendiente != 0L) {
                // Se saltó a ella y aún no se oye: entra desde ahí, con su fundido. (Si el motor todavía
                // no la tiene, se abre directamente en la posición pedida)
                if (MotorNepantla.buscarEn(saltoPendiente, destino)) posicionMs = destino else arrancar(destino)
            } else if (mediaItemIndex == indice && arrancando) {
                // La sesión todavía arranca en hiloMotor: se vuelve a pedir desde la posición nueva
                arrancar(destino)
            } else if (mediaItemIndex == indice && sesionViva()) {
                posicionMs = destino
                sincronizador.buscar(destino, ahora())
                // El motor atiende la búsqueda aunque esté en pausa (Core 0.4.1); si el
                // decodificador ya va en la siguiente pista no puede buscar: se reinicia
                if (!MotorNepantla.buscar(destino)) reiniciarActual("BUSQUEDA_DURANTE_TRANSICION")
            } else if (destino == 0L && saltarConCrossfade(mediaItemIndex, seekCommand)) {
                // El motor hace el resto; la interfaz ya está en la nueva
            } else {
                cerrarSesion("CAMBIO_DE_CANCION")
                haciaAtras = esOrdenAnterior(seekCommand)
                indice = mediaItemIndex.coerceIn(0, (lista.size - 1).coerceAtLeast(0))
                posicionMs = destino
                if (preparado) arrancar(destino) else aplicarSonidoDeLista()
            }
            Futures.immediateVoidFuture()
        }
    }

    override fun handleSetRepeatMode(repeatMode: Int): ListenableFuture<*> {
        fijarModo(ModoRepeticion.deMedia3(repeatMode, modo))
        return Futures.immediateVoidFuture()
    }

    override fun handleSetShuffleModeEnabled(shuffleModeEnabled: Boolean): ListenableFuture<*> {
        // Encender baraja la cola (la actual primero); apagar vuelve al orden original. La canción
        // que suena es el mismo elemento: no se reinicia, solo cambia la siguiente.
        abrirFila()
        quitarAtrasSobrante()
        // Quedan en cualquier lugar: esperar a la última puesta por la persona mostraría la fila casi entera
        lista.forEach { it.puesta = false }
        indice = if (shuffleModeEnabled) mezcla.activar(lista, indice, bloqueadas) else mezcla.desactivar(lista, indice, bloqueadas)
        alCambiarCola()
        return Futures.immediateVoidFuture()
    }

    // La siguiente puede haber cambiado: se revisa cuando Media3 ya tomó el estado nuevo
    private fun alCambiarCola() {
        principal.post { if (sesionViva()) revisarSiguiente() }
    }

    override fun handleStop(): ListenableFuture<*> {
        if (playWhenReady) anotarParada("Detenida desde ${PlaybackService.quienPide() ?: "la app"}")
        pausaPorFoco.cancelar()
        abandonarFoco()
        cerrarSesion("DETENIDO")
        RutaSalidaActual.limpiar()
        preparado = false
        playWhenReady = false
        actualizarWakeLock()
        return Futures.immediateVoidFuture()
    }

    override fun handleRelease(): ListenableFuture<*> {
        if (playWhenReady) anotarParada("Android cerró el servicio de música mientras sonaba")
        UsbDac.salir()
        principal.removeCallbacks(sondeo)
        DiagnosticoReproduccion.resolverToken = null
        liberado = true
        pausaPorFoco.cancelar()
        AjustesAudio.alCambiarGanancia = null
        AjustesAudio.alCambiarRemuestreo = null
        AjustesAudio.alCambiarSalida = null
        AjustesAudio.alCambiarCrossfade = null
        Temporizador.alCambiarFinal = null
        AjustesAudio.alCambiarTempo = null
        AjustesAudio.alCambiarTempoDeLista = null
        AjustesAudio.alCambiarTempoDeCancion = null
        Colecciones.de(context).let { if (it.alCambiarSonido === oyenteSonido) it.alCambiarSonido = null }
        AjustesAudio.fijarSonidoDeLista(null, SonidoDeLista.GENERAL)
        AlmacenEq.quitarOyente(oyenteEq)
        principal.removeCallbacks(recalculoEq)
        if (activo?.get() === this) activo = null
        principal.removeCallbacks(reaplicarAgrupado)
        hiloPlan.shutdown()
        Sonoridad.cancelar()
        cerrarSesion("LIBERADO")
        actualizarWakeLock() // liberado = true: lo suelta siempre
        hiloMotor.shutdown()
        hiloSondeo.shutdown()
        RutaSalidaActual.limpiar()
        runCatching { context.unregisterReceiver(receptorRuido) }
        runCatching { context.unregisterReceiver(receptorPantalla) }
        audioManager?.abandonAudioFocusRequest(solicitudFoco)
        return Futures.immediateVoidFuture()
    }
}

// La duración que da el motor manda; sin ella (o con 0: el archivo no la dice) se queda la de Android
internal fun duracionConocida(actual: Long, motor: Long?): Long = if (motor != null && motor > 0) motor else actual

// El motor pasó solo a otra pista: motivo y código del cambio que va a ver Media3. null = no va a ver
// ninguno (la interfaz ya estaba en ella)
internal fun marcaDelMotor(cambiaDeIndice: Boolean, esLaMisma: Boolean): Pair<String, String>? = when {
    esLaMisma -> "REPETICION_GAPLESS" to "REPETICION_AUTOMATICA"
    cambiaDeIndice -> "TRANSICION_DEL_MOTOR" to "CAMBIO_PISTA_AUTOMATICO"
    else -> null
}

// La sesión que queda en el motor tras pedir otra (-1 = ninguna). Si la nueva no arrancó, la que sonaba
// sigue: la detiene quien arranca otra, y Android puede no dar el archivo (la canción quitada de la cola
// seguía sonando). `detenerVieja` no hace nada si ya no es la del motor
internal inline fun sesionTrasArrancar(error: String?, nueva: Long, detenerVieja: () -> Unit): Long {
    if (error == null) return nueva
    detenerVieja()
    return -1L
}

// Lo que se le puede pedir. Con BitPerfect, ni velocidad ni tono: la petición se guardaba sin verse y
// aparecía al quitarlo
internal fun comandosDelReproductor(bitPerfect: Boolean): IntArray = listOfNotNull(
    Player.COMMAND_PLAY_PAUSE, Player.COMMAND_PREPARE, Player.COMMAND_STOP, Player.COMMAND_RELEASE,
    Player.COMMAND_SEEK_TO_DEFAULT_POSITION, Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
    Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM, Player.COMMAND_SEEK_TO_PREVIOUS,
    Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_MEDIA_ITEM,
    Player.COMMAND_SET_REPEAT_MODE, Player.COMMAND_SET_SHUFFLE_MODE, Player.COMMAND_SET_SPEED_AND_PITCH.takeUnless { bitPerfect },
    Player.COMMAND_GET_CURRENT_MEDIA_ITEM, Player.COMMAND_GET_TIMELINE, Player.COMMAND_GET_METADATA,
    Player.COMMAND_SET_MEDIA_ITEM, Player.COMMAND_CHANGE_MEDIA_ITEMS, Player.COMMAND_GET_AUDIO_ATTRIBUTES
).toIntArray()

// ¿La orden de Media3 es «anterior»? (la app, la notificación, los audífonos)
internal fun esOrdenAnterior(seekCommand: Int): Boolean =
    seekCommand == Player.COMMAND_SEEK_TO_PREVIOUS || seekCommand == Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM

// Qué hacer con un estado que trajo el hilo de sondeo: (procesarlo, seguir la cadena). Un
// resultado de una cadena vieja no hace nada; si la sesión cambió, no se procesa pero la
// cadena sigue (revisión de la #7.20)
internal fun resultadoSondeo(cadena: Long, cadenaActual: Long, sesionPedida: Long, sesionActual: Long): Pair<Boolean, Boolean> =
    (cadena == cadenaActual && sesionPedida == sesionActual) to (cadena == cadenaActual)

// Wake lock: se retiene solo si está reproduciendo y hay sesión propia (o una arrancando), y nunca
// tras liberar el reproductor. Pedido con límite de 10 min y renovado cada 4 por el sondeo.
internal fun debeRetenerWakeLock(playWhenReady: Boolean, sesionPropia: Long, arrancando: Boolean, liberado: Boolean): Boolean =
    !liberado && playWhenReady && (sesionPropia >= 0 || arrancando)

internal const val WAKE_LOCK_LIMITE_MS = 10 * 60_000L
internal const val WAKE_LOCK_RENOVAR_MS = 4 * 60_000L

// Cada cuánto se consulta al motor: 250 ms sonando, 1 s en pausa, nunca sin sesión propia
internal const val SONDEO_SONANDO_MS = 250L
internal const val SONDEO_PAUSA_MS = 1_000L
// Con la pantalla apagada y sin grabar una sesión, una vez por segundo también sonando (la
// app solo necesita notar el cambio de pista y el final). Mientras se graba, 4 por segundo:
// la grabación recibe los eventos del motor en este sondeo y no deben desfasarse.
internal fun intervaloSondeo(sesionPropia: Long, playWhenReady: Boolean, ahorro: Boolean = false): Long? = when {
    sesionPropia < 0 -> null
    ahorro -> SONDEO_PAUSA_MS
    playWhenReady -> SONDEO_SONANDO_MS
    else -> SONDEO_PAUSA_MS
}

// ---------- Estado de reproducción para Media3 (0.15.0 #1) ----------
// Estados del pipeline del motor que ocurren ANTES de que suene la pista: la sesión se abre,
// lee, prepara la salida y llena el búfer (medio segundo) antes de empezar a sonar.
internal val ESTADOS_MOTOR_CARGANDO = setOf(
    "INICIALIZANDO", "LEYENDO", "DECODIFICANDO", "PROCESANDO", "LLENANDO_BUFER", "INICIANDO_SALIDA"
)

// Player.STATE_* que ve la interfaz. BUFFERING mientras no hay audio listo:
//  - la sesión del motor todavía se está abriendo (`arrancando`: empezar, saltar de canción);
//  - el motor está en un estado de carga (ESTADOS_MOTOR_CARGANDO);
//  - hay una búsqueda pedida que el motor aún no confirma (seek: rellena el búfer en la
//    posición nueva sin cambiar de estado, así que se detecta por la posición pendiente).
// Sin sesión (cola restaurada, pausada) sigue siendo READY: no se está cargando nada.
internal fun estadoReproduccion(
    hayCola: Boolean, terminado: Boolean, preparado: Boolean,
    arrancando: Boolean, estadoMotor: String?, busquedaPendiente: Boolean
): Int = when {
    !hayCola -> Player.STATE_IDLE
    terminado -> Player.STATE_ENDED
    !preparado -> Player.STATE_IDLE
    arrancando || busquedaPendiente || estadoMotor in ESTADOS_MOTOR_CARGANDO -> Player.STATE_BUFFERING
    else -> Player.STATE_READY
}

// «Está sonando o va a sonar en cuanto cargue»: lo que el botón play/pausa debe mostrar. Con
// BUFFERING `isPlaying` es false aunque el usuario ya pidió reproducir.
internal fun sonandoOCargando(isPlaying: Boolean, playWhenReady: Boolean, playbackState: Int): Boolean =
    isPlaying || (playWhenReady && playbackState == Player.STATE_BUFFERING)

// ---------- Reaplicar la configuración (0.15.0 #3) ----------
// Espera tras el último cambio antes de reabrir: tocar varias opciones seguidas reabre una vez
internal const val REAPLICAR_ESPERA_MS = 300L

internal enum class Reaplicacion { NADA, VOLVER_A_PEDIR, REABRIR }

// Qué hacer con un cambio de configuración: sin cola, sin preparar o terminada, nada (la siguiente
// canción que empiece ya la usa); si la sesión aún arranca, volver a pedirla; si hay sesión, reabrirla
internal fun decidirReaplicacion(hayCola: Boolean, preparado: Boolean, terminado: Boolean, arrancando: Boolean, haySesion: Boolean): Reaplicacion = when {
    !hayCola || !preparado || terminado -> Reaplicacion.NADA
    arrancando -> Reaplicacion.VOLVER_A_PEDIR
    haySesion -> Reaplicacion.REABRIR
    else -> Reaplicacion.NADA
}

// Agrupa cambios seguidos: se aplican `esperaMs` después del último, todos juntos
internal class AgrupadorCambios(private val esperaMs: Long) {
    private var ultimo = -1L
    private val motivos = linkedSetOf<String>()

    fun pedir(motivo: String, ahora: Long) {
        ultimo = ahora
        motivos += motivo
    }

    // ms que faltan para aplicar (0 = ya); null = nada pendiente
    fun faltan(ahora: Long): Long? = if (ultimo < 0) null else (ultimo + esperaMs - ahora).coerceAtLeast(0)

    // Lo pendiente (y queda vacío)
    fun tomar(): List<String> {
        ultimo = -1
        return motivos.toList().also { motivos.clear() }
    }
}
