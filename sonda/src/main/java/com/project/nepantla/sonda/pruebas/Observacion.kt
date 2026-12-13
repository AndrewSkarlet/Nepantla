package com.project.nepantla.sonda.pruebas

import com.project.nepantla.sonda.acceso.EjecutorShell
import com.project.nepantla.sonda.informe.Nombres
import com.project.nepantla.sonda.informe.Privacidad
import org.json.JSONArray
import org.json.JSONObject

/** La app que se observa: paquete, nombre visible y uid (de PackageManager, al elegirla). */
data class AppObservada(val paquete: String, val nombre: String, val uid: Int) {
    fun toJson() = JSONObject().put("paquete", paquete).put("nombre", nombre).put("uid", uid)
}

/** Un track de la app en una muestra: el hilo que lo atiende y las columnas del track. */
class TrackObservado(
    val hilo: HiloAudio,
    val track: TrackDump,
    /** Cómo se supo que es de la app: "uid" (Client pid/uid), "sesion" (Global session refs) o "pid". */
    val coincidencia: String,
) {
    val tasa: Int? get() = track.columnas["tasa"]?.toIntOrNull()
    val formato: String? get() = Nombres.formatoAudio(track.columnas["formato"])
    val activo: Boolean? get() = track.columnas["activo"]?.let { it == "yes" }

    /** Ruta en una línea: "DIRECT AudioOut_7D (direct_pcm) · HAL 96000 Hz PCM_32_BIT". */
    val ruta: String
        get() = "${hilo.tipo} ${hilo.nombre}" + (hilo.mixPort?.let { " ($it)" } ?: "") +
            " · HAL ${hilo.tasa ?: "?"} Hz ${hilo.formatoHal?.removePrefix("AUDIO_FORMAT_") ?: "?"}"

    fun toJson() = JSONObject().apply {
        put("coincidencia", coincidencia)
        put("hilo", hilo.copy(texto = "").toJson())
        put("track", JSONObject().apply {
            put("sesion", track.sesion)
            put("cliente", track.cliente ?: JSONObject.NULL)
            put("uid", track.uid ?: JSONObject.NULL)
            put("id", track.columnas["id"] ?: JSONObject.NULL)
            put("tipo", track.columnas["tipo"] ?: JSONObject.NULL)
            put("activo", activo ?: JSONObject.NULL)
            put("estado", track.columnas["estado"] ?: JSONObject.NULL)
            put("flags", track.columnas["flags"] ?: JSONObject.NULL)
            put("formato", formato ?: JSONObject.NULL)
            put("formatoCrudo", track.columnas["formato"] ?: JSONObject.NULL)
            put("mascaraCanal", track.columnas["mascara"] ?: JSONObject.NULL)
            put("tasa", tasa ?: JSONObject.NULL)
            put("streamType", track.columnas["streamType"] ?: JSONObject.NULL)
            put("usage", Nombres.usoAudio(track.columnas["usage"]) ?: JSONObject.NULL)
            put("contenido", Nombres.contenidoAudio(track.columnas["contenido"]) ?: JSONObject.NULL)
        })
    }
}

/** Una muestra (una captura por segundo). */
class MuestraObservacion(
    val indice: Int,
    /** ms desde que empezó la observación. */
    val tMs: Long,
    /** Cuánto tardó la captura (dumpsys + audio_policy + tinymix). */
    val ms: Long,
    val completo: Boolean,
    /** Sesiones de audio de la app según "Global session refs". */
    val sesionesApp: List<Int>,
    val tracks: List<TrackObservado>,
    val ess: EstadoEss?,
    /** Clientes de la app en audio_policy: flags de salida pedidas y atributos. */
    val clientes: List<ClientePolitica>,
    /** Captura cruda (MAC enmascaradas) para el ZIP. */
    val textoZip: String,
) {
    fun toJson(rutaZip: String) = JSONObject().apply {
        put("indice", indice)
        put("tMs", tMs)
        put("ms", ms)
        put("completo", completo)
        put("sesionesApp", JSONArray(sesionesApp))
        put("tracks", JSONArray(tracks.map { it.toJson() }))
        put("ess", ess?.toJson() ?: JSONObject.NULL)
        put("clientesPolitica", JSONArray(clientes.map { it.toJson() }))
        put("zip", rutaZip)
    }
}

/** Resultado de observar una app durante unos segundos. */
class Observacion(
    val app: AppObservada,
    val intervaloMs: Long,
    val muestras: List<MuestraObservacion>,
    /** Cuánto duró la observación (reloj). */
    val duracionMs: Long = muestras.lastOrNull()?.let { it.tMs + it.ms } ?: 0,
    /** Muestras que se esperaban (una por segundo durante [Observador.DURACION_MS]). */
    val muestrasEsperadas: Int = Observador.MUESTRAS,
) {
    /** Índices (segundo) de las capturas que no terminaron antes del tope. */
    val incompletas: List<Int> get() = muestras.filter { !it.completo }.map { it.indice }

    /** Muestras en las que la app tenía al menos un track activo. */
    val conTrackActivo: Int get() = muestras.count { m -> m.tracks.any { it.activo == true } }

    /** Ruta (texto) → muestras en las que un track activo de la app iba por ahí. */
    val rutas: Map<String, Int>
        get() = muestras.flatMap { m -> m.tracks.filter { it.activo == true }.map { it.ruta }.distinct() }
            .groupingBy { it }.eachCount()

    /** Lo que pidió la app (tasa, formato, usage, contenido) → muestras. */
    val pedidos: Map<String, Int>
        get() = muestras.flatMap { m ->
            m.tracks.filter { it.activo == true }.map { t ->
                "${t.tasa ?: "?"} Hz ${t.formato ?: "?"} · ${Nombres.usoAudio(t.track.columnas["usage"]) ?: "?"}" +
                    " / ${Nombres.contenidoAudio(t.track.columnas["contenido"]) ?: "?"} · flags ${t.track.columnas["flags"] ?: "?"}"
            }.distinct()
        }.groupingBy { it }.eachCount()

    /** Lo que pidió la app a audio_policy (flags y atributos de sus clientes activos) → muestras. */
    val pedidosPolitica: Map<String, Int>
        get() = muestras.flatMap { m ->
            m.clientes.filter { it.estado == "Active" }.map { c ->
                "flags " + (c.flagsPedidas.joinToString("|") { it.removePrefix("AUDIO_OUTPUT_FLAG_") }.ifEmpty { "NONE" }) +
                    " · ${c.uso ?: "?"} / ${c.contenido ?: "?"} · stream ${c.stream ?: "?"} · ${c.tasa ?: "?"} Hz ${c.formato ?: "?"}" +
                    " · ${c.mixPort ?: "?"}"
            }.distinct()
        }.groupingBy { it }.eachCount()

    /** Es9018 State → muestras (solo nivel 3). */
    val estadosEss: Map<String, Int>
        get() = muestras.mapNotNull { it.ess?.estadoChip }.groupingBy { it }.eachCount()

    fun rutaZip(idEscenario: Int, indice: Int) = "observacion/e$idEscenario/m%02d.txt".format(indice)

    fun toJson(idEscenario: Int) = JSONObject().apply {
        put("app", app.toJson())
        put("intervaloMs", intervaloMs)
        put("duracionMs", duracionMs)
        put("muestras", JSONArray(muestras.map { it.toJson(rutaZip(idEscenario, it.indice)) }))
        put("resumen", JSONObject().apply {
            put("muestras", muestras.size)
            put("muestrasEsperadas", muestrasEsperadas)
            put("incompletas", JSONArray(incompletas))
            put("conTrackActivo", conTrackActivo)
            put("rutas", JSONObject(rutas as Map<*, *>))
            put("pedidos", JSONObject(pedidos as Map<*, *>))
            put("pedidosPolitica", JSONObject(pedidosPolitica as Map<*, *>))
            put("estadosEss", JSONObject(estadosEss as Map<*, *>))
        })
    }
}

/**
 * «Observar otra app» (nivel 2 o 3, solo lectura): mientras la app suena, toma una captura por
 * segundo de dumpsys media.audio_flinger, los outputs de audio_policy y (nivel 3) el ESS con
 * tinymix, y se queda con los tracks de esa app. No escribe audio, no toca el volumen y no lee
 * nada de la app más allá de lo que muestran esos dumps.
 */
object Observador {
    const val MUESTRAS = 20
    const val INTERVALO_MS = 1_000L
    /** La observación termina a los 20 s de reloj aunque falten muestras. */
    const val DURACION_MS = MUESTRAS * INTERVALO_MS
    /** Tope de cada captura: si dumpsys tarda más, la muestra queda incompleta. */
    const val TOPE_CAPTURA_MS = 2_000L

    fun comando(leerEss: Boolean): String =
        if (leerEss) "${PruebasApertura.COMANDO_HILOS}; echo '${MezcladorEss.MARCA}'; ${MezcladorEss.comando()}"
        else PruebasApertura.COMANDO_HILOS

    fun observar(
        ejecutor: EjecutorShell,
        app: AppObservada,
        leerEss: Boolean,
        alAvanzar: (indice: Int, total: Int, tracks: Int) -> Unit,
        cancelado: () -> Boolean,
        intervaloMs: Long = INTERVALO_MS,
        duracionMs: Long = DURACION_MS,
        topeMs: Long = TOPE_CAPTURA_MS,
    ): Observacion {
        val esperadas = (duracionMs / intervaloMs).toInt()
        val comando = comando(leerEss)
        val inicio = System.nanoTime()
        fun ahora() = (System.nanoTime() - inicio) / 1_000_000
        val muestras = mutableListOf<MuestraObservacion>()
        // Una muestra por segundo de reloj (índice = segundo). Si una captura se alarga, los segundos
        // que se pasaron quedan sin muestra; a los 20 s se corta aunque falten.
        var segundo = 0L
        while (segundo < esperadas && !cancelado()) {
            val espera = segundo * intervaloMs - ahora()
            if (espera > 0) Thread.sleep(espera)
            val t = ahora()
            val queda = duracionMs - t
            if (queda <= 0) break
            val r = ejecutor.ejecutar(comando, minOf(topeMs, queda))
            val m = analizar(segundo.toInt(), t, r.ms, r.completo, r.salida, app, leerEss)
            muestras += m
            alAvanzar(segundo.toInt() + 1, esperadas, m.tracks.size)
            // Siguiente intervalo que todavía no empezó
            segundo = maxOf(segundo + 1, (ahora() + intervaloMs - 1) / intervaloMs)
        }
        return Observacion(app, intervaloMs, muestras, duracionMs = ahora(), muestrasEsperadas = esperadas)
    }

    /** Interpreta una captura (audio_flinger + outputs de audio_policy + tinymix). No depende de Android. */
    fun analizar(
        indice: Int, tMs: Long, ms: Long, completo: Boolean, captura: String, app: AppObservada, leerEss: Boolean,
    ): MuestraObservacion {
        val conPolitica = captura.substringBefore(MezcladorEss.MARCA)
        val flinger = conPolitica.substringBefore(ExtractorHilos.MARCA_POLITICA)
        val textoPolitica = conPolitica.substringAfter(ExtractorHilos.MARCA_POLITICA, "")
        val outputs = ExtractorHilos.outputsPolitica(textoPolitica)
        val refs = ExtractorHilos.sesionesGlobales(flinger).filter { it.uid == app.uid || it.nombre == app.paquete }
        val sesiones = refs.map { it.sesion }.distinct()
        val pids = refs.map { it.pid }.toSet()
        val tracks = ExtractorHilos.hilos(flinger).flatMap { h ->
            val hilo = h.copy(texto = "", mixPort = h.ioHandle?.let { io -> outputs.firstOrNull { it.ioHandle == io }?.mixPort })
            h.tracks.mapNotNull { t ->
                val porque = when {
                    t.uid != null && t.uid == app.uid -> "uid"
                    t.sesion in sesiones -> "sesion"
                    t.cliente != null && t.cliente in pids -> "pid"
                    else -> null
                }
                porque?.let { TrackObservado(hilo, t, it) }
            }
        }
        val ess = if (leerEss) captura.substringAfter(MezcladorEss.MARCA, "").takeIf { it.isNotBlank() }
            ?.let { MezcladorEss.parsear(it) }?.takeIf { it.controles.isNotEmpty() } else null
        // Clientes de la app: por uid (audio_policy lo da siempre) o por sus sesiones
        val clientes = ExtractorHilos.clientesPolitica(textoPolitica).filter { it.uid == app.uid || it.sesion in sesiones }
        return MuestraObservacion(indice, tMs, ms, completo, sesiones, tracks, ess, clientes, Privacidad.enmascararMac(captura))
    }
}
