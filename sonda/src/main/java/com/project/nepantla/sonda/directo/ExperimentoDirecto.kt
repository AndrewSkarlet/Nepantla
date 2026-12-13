package com.project.nepantla.sonda.directo

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Bundle
import android.util.Log
import com.project.nepantla.sonda.acceso.Acceso
import com.project.nepantla.sonda.acceso.EjecutorShell
import com.project.nepantla.sonda.acceso.NivelAcceso
import com.project.nepantla.sonda.pruebas.RegistrosEss
import com.project.nepantla.sonda.informe.Nombres
import com.project.nepantla.sonda.pruebas.AAudioNativo
import com.project.nepantla.sonda.pruebas.Combinacion
import com.project.nepantla.sonda.pruebas.ExtractorHilos
import com.project.nepantla.sonda.pruebas.PruebasApertura
import com.project.nepantla.sonda.pruebas.Veredicto
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Experimento: android::AudioTrack nativo con AUDIO_OUTPUT_FLAG_DIRECT (vía privada, API 34), en el
 * proceso «:directo». Solo ceros; cada stream vive 3 s como máximo. Antes y después de cada prueba se
 * anota el pid de audioserver: si cambia, la corrida se detiene («audioserver_reiniciado»).
 */
/** Una corrida del experimento: su JSON y los textos crudos que van al ZIP (ruta relativa → texto). */
class CorridaDirecta(val json: JSONObject, val archivos: Map<String, String>)

object ExperimentoDirecto {
    /** audio_format_t y bytes por muestra. */
    enum class Formato(val valor: Int, val bytes: Int, val nombre: String) {
        PCM_16(0x1, 2, "PCM_16_BIT"), PCM_32(0x3, 4, "PCM_32_BIT"), FLOAT(0x5, 4, "PCM_FLOAT"),
        PCM_24_PACKED(0x6, 3, "PCM_24_BIT_PACKED"),
    }

    data class Prueba(
        val tasa: Int, val formato: Formato, val conAtributos: Boolean = false, val extra: Boolean = false,
        /** Prueba de señal: tono de 1 kHz a −40 dBFS, 2 s, con fundidos. Solo PCM_32 y con confirmación previa. */
        val tono: Boolean = false,
        val fundidoMs: Int = 0,
        val cerosAntesMs: Int = 0,
        val cerosDespuesMs: Int = 0,
        /** Solo ceros, pero para escuchar (el usuario confirma antes, igual que con el tono). */
        val escuchar: Boolean = false,
        /** Control por API pública: AAudio SHARED / performance NONE en este proceso (sin flag DIRECT). */
        val publica: Boolean = false,
        /** Solo en las públicas: al altavoz integrado en lugar del dispositivo de medios. */
        val altavoz: Boolean = false,
        /** Experimento DoP64: 0 = no, 1 = etapa 1 (solo silencio DSD), 2 = etapa 2 (tono DSD de 1 kHz a −40 dB). */
        val dop: Int = 0,
    ) {
        init {
            require(!tono || formato == Formato.PCM_32) { "El tono solo existe en PCM_32" }
            require(dop == 0 || (tasa == GeneradorDop.TASA_DOP64 && formato == Formato.PCM_32 && !tono)) { "DoP64: 176,4 kHz PCM_32" }
        }
        /** Prueba con algo distinto de ceros PCM (tono o DoP): se cierra cuando terminó de sonar. */
        val conSenal: Boolean get() = tono || dop > 0
        val etiqueta: String get() = (if (publica) "AAudio NONE " else "") + "$tasa Hz ${formato.nombre}" +
            (if (altavoz) " · altavoz" else "") + (if (conAtributos) " · atributos MEDIA/MUSIC" else "") +
            (if (tono) " · tono 1 kHz −40 dBFS, fundido $fundidoMs ms, ceros $cerosAntesMs/$cerosDespuesMs ms" else "") +
            (if (escuchar) " · para escuchar" else "") +
            (if (dop == 1) " · DoP64 etapa 1 (silencio DSD)" else if (dop == 2) " · DoP64 etapa 2 (tono DSD 1 kHz −40 dB)" else "")
        /** Lo que dura lo escrito con intención (ceros + tono + ceros, o la señal DoP). */
        val duracionSenalMs: Int
            get() = when {
                tono -> cerosAntesMs + TONO_MS + cerosDespuesMs
                dop > 0 -> GeneradorDop.DURACION_MS
                else -> 0
            }
    }

    const val FLAG_DIRECT = 0x1
    const val MASCARA_ESTEREO = 0x3

    val PRIMERA = Prueba(44100, Formato.PCM_32)

    /** La única prueba con señal: 500 ms de ceros, tono con fundidos de 500 ms, 500 ms de ceros. */
    val TONO = Prueba(44100, Formato.PCM_32, tono = true, fundidoMs = 500, cerosAntesMs = 500, cerosDespuesMs = 500)

    /**
     * Lista corta para comparar el formato del DAC: vía privada a 44,1/96/192/384 kHz PCM_32, AAudio I32 a
     * 96 kHz, y el mezclador (AAudio PCM_16 a 48 kHz) en los audífonos y en el altavoz.
     */
    val CORTA: List<Prueba> = listOf(44100, 96000, 192000, 384000).map { Prueba(it, Formato.PCM_32) } +
        listOf(
            Prueba(96000, Formato.PCM_32, publica = true),
            Prueba(48000, Formato.PCM_16, publica = true),
            Prueba(48000, Formato.PCM_16, publica = true, altavoz = true),
        )

    /**
     * DoP por TERT_MI2S_RX está descartado: en DoP el driver pone #10 [7] MASTER_MODE (el ES9218P saca DATA_CLK y
     * DATA1) y el SoC ya es maestro de TERT_MI2S (qcom,msm-mi2s-master = 1): contienda de reloj. La Sonda rechaza
     * cualquier prueba DoP por esta ruta antes de abrir nada, aunque el bind esté puesto. GeneradorDop y la lectura de
     * DOP_VALID se conservan para la ruta TERT_TDM_RX_0 (pendiente de DAP OS).
     */
    const val DOP_RECHAZO =
        "DoP por TERT_MI2S_RX descartado: con DoP el ES9218P pasa a MASTER_MODE (#10 [7]) y el SoC ya es maestro de " +
            "TERT_MI2S; habría contienda de reloj. Pendiente para DAP OS por TERT_TDM_RX_0 (experimento-dop-g8.md)."

    /** Experimento DoP64 (bloqueado por TERT_MI2S_RX: ver [DOP_RECHAZO]). */
    val DOP_ETAPA_1 = Prueba(GeneradorDop.TASA_DOP64, Formato.PCM_32, dop = 1)
    val DOP_ETAPA_2 = Prueba(GeneradorDop.TASA_DOP64, Formato.PCM_32, dop = 2)

    /** Solo ceros a 44,1 kHz PCM_32, para escuchar si hay clic sin señal. */
    val ESCUCHAR_CEROS = Prueba(44100, Formato.PCM_32, escuchar = true)
    const val TONO_HZ = 1000
    const val TONO_DBFS = -40.0
    const val TONO_MS = 2000

    /** Pico esperado del tono en PCM_32: 10^(−40/20) × (2³¹ − 1). */
    val PICO_TONO_ESPERADO: Long = Math.round(Math.pow(10.0, TONO_DBFS / 20) * Int.MAX_VALUE)

    /** Con tono, se cierra cuando ya sonó todo: la señal más este margen (el proceso :directo cierra solo a los 4 s). */
    private const val MARGEN_CIERRE_TONO_MS = 600L

    /** Las pedidas (44,1/48/96 kHz × PCM_32/PCM_24_PACKED) y las extra. */
    val TODAS: List<Prueba> =
        listOf(44100, 48000, 96000).flatMap { t -> listOf(Prueba(t, Formato.PCM_32), Prueba(t, Formato.PCM_24_PACKED)) } +
            listOf(
                Prueba(44100, Formato.PCM_16, extra = true), Prueba(48000, Formato.PCM_16, extra = true),
                Prueba(96000, Formato.FLOAT, extra = true),
                Prueba(176400, Formato.PCM_32, extra = true), // ¿gana dop?
                Prueba(352800, Formato.PCM_32, extra = true), Prueba(384000, Formato.PCM_32, extra = true),
                Prueba(44100, Formato.PCM_32, conAtributos = true, extra = true),
                Prueba(96000, Formato.PCM_32, conAtributos = true, extra = true),
            )

    /** Pausa entre pruebas: Android tarda en soltar la salida directa (G8: ~614 ms). */
    private const val PAUSA_MS = 1_000L
    /** Espera tras cerrar antes de leer el registro del HAL (standby y apagado del ESS). */
    private const val ESPERA_REGISTRO_MS = 800L
    /** Espera antes de cada captura para que el hilo salga de standby. */
    private const val ESPERA_STANDBY_MS = 300L
    /** Las capturas terminan antes de esto (el proceso :directo cierra solo a los 3 s). */
    private const val TOPE_CAPTURAS_MS = 2_500L

    fun correr(
        contexto: Context,
        pruebas: List<Prueba>,
        ejecutor: EjecutorShell?,
        dispositivo: AudioDeviceInfo?,
        numeroCorrida: Int,
        alAvanzar: (Int, Int, Prueba) -> Unit,
    ): CorridaDirecta {
        val app = contexto.applicationContext
        val am = app.getSystemService(AudioManager::class.java)
        val resultados = JSONArray()
        val archivos = linkedMapOf<String, String>()
        var detenido: String? = null
        val fecha = java.time.OffsetDateTime.now()
        for ((i, p) in pruebas.withIndex()) {
            alAvanzar(i + 1, pruebas.size, p)
            if (i > 0) Thread.sleep(PAUSA_MS)
            val crudos = linkedMapOf<String, String>()
            val r = probar(app, am, p, ejecutor, dispositivo, crudos)
            r.put("indice", i + 1)
            crudos.forEach { (nombre, texto) ->
                val ruta = rutaZip(numeroCorrida, i + 1, nombre)
                archivos[ruta] = texto
                r.optJSONObject("zip")?.put(nombre, ruta) ?: r.put("zip", JSONObject().put(nombre, ruta))
            }
            resultados.put(r)
            Log.i("SondaDirecto", r.toString())
            if (r.optString("resultado") == "audioserver_reiniciado") {
                detenido = "audioserver_reiniciado"
                break
            }
        }
        val total = JSONObject().put("corrida", numeroCorrida)
            .put("fecha", fecha.format(java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME))
            .put("nivel", if (ejecutor != null) "con dumpsys y logcat" else "sin dumpsys (nivel 1)")
            .put("pruebas", resultados).put("detenido", detenido ?: JSONObject.NULL)
            .put("dispositivo", dispositivo?.let { JSONObject().put("id", it.id).put("tipo", it.type) } ?: JSONObject.NULL)
        // Copia para revisar con «run-as … cat cache/directo.json» en la compilación de depuración
        runCatching {
            val texto = total.toString(2)
            File(app.cacheDir, "directo.json").writeText(texto)
            val hora = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.ROOT).format(java.util.Date())
            File(app.cacheDir, "directo-$hora.json").writeText(texto)
        }
        return CorridaDirecta(total, archivos)
    }

    fun rutaZip(corrida: Int, prueba: Int, nombre: String) = "directo/c$corrida/p%02d-$nombre.txt".format(prueba)

    private fun probar(
        app: Context, am: AudioManager, p: Prueba, ejecutor: EjecutorShell?, dispositivo: AudioDeviceInfo?,
        crudos: MutableMap<String, String>,
    ): JSONObject {
        if (p.publica) return probarPublica(am, p, ejecutor, dispositivo, crudos)
        val r = JSONObject().put("pedido", JSONObject().put("tasa", p.tasa).put("formato", p.formato.nombre)
            .put("flags", "AUDIO_OUTPUT_FLAG_DIRECT").put("stream", "MUSIC").put("atributos", p.conAtributos)
            .put("dispositivo", dispositivo?.id ?: 0).put("extra", p.extra)
            .put("senal", if (p.tono) JSONObject().put("tipo", "tono").put("hz", TONO_HZ).put("dbfs", TONO_DBFS)
                .put("ms", TONO_MS).put("fundidoMs", p.fundidoMs).put("cerosAntesMs", p.cerosAntesMs)
                .put("cerosDespuesMs", p.cerosDespuesMs).put("picoEsperado", PICO_TONO_ESPERADO) else "ceros")
            .put("escuchar", p.escuchar))
        if (p.dop > 0) {
            r.getJSONObject("pedido").put("senal", JSONObject().put("tipo", "dop64").put("etapa", p.dop)
                .put("tonoHz", if (p.dop == 2) GeneradorDop.TONO_HZ else JSONObject.NULL)
                .put("nivelDbDsd", if (p.dop == 2) GeneradorDop.NIVEL_DB else JSONObject.NULL)
                .put("ms", GeneradorDop.DURACION_MS))
            // Bloqueado: la vía directa sale por TERT_MI2S_RX, donde DoP causaría contienda de reloj. Se rechaza
            // siempre, aunque el bind de DoP esté puesto, y sin abrir nada.
            r.put("dopPreparacion", preparadoDop(ejecutor))
            return r.put("resultado", "rechazado").put("motivo", DOP_RECHAZO)
        }
        val pidAntes = pidAudioserver(ejecutor)
        val sesion = am.generateAudioSessionId()
        r.put("sesion", sesion)
        val antesDeAbrir = System.currentTimeMillis()
        val s = SesionDirecta.abrir(app)
            ?: return r.put("resultado", "error").put("error", "No se pudo iniciar el proceso :directo")
                .put("audioserver", audioserver(pidAntes, pidAudioserver(ejecutor)))
        var captura: com.project.nepantla.sonda.acceso.ResultadoComando? = null
        var capturasHechas = 0
        var dopAbierto: String? = null
        val apertura: JSONObject
        val cierre: JSONObject?
        try {
            val datos = Bundle().apply {
                putInt("tasa", p.tasa); putInt("formato", p.formato.valor); putInt("bytesFrame", p.formato.bytes * 2)
                putInt("mascara", MASCARA_ESTEREO); putInt("flags", FLAG_DIRECT); putInt("sesion", sesion)
                putInt("dispositivo", dispositivo?.id ?: 0); putBoolean("conAtributos", p.conAtributos)
                putBoolean("tono", p.tono)
                putInt("dop", p.dop)
                putInt("fundidoMs", p.fundidoMs); putInt("cerosAntesMs", p.cerosAntesMs); putInt("cerosDespuesMs", p.cerosDespuesMs)
                putLong("topeMs", p.duracionSenalMs + MARGEN_CIERRE_TONO_MS + 400)
            }
            apertura = s.pedir(ServicioDirecto.MSG_ABRIR, datos, 10_000)
            cierre = if (apertura.optString("resultado") == "abierto") {
                // Con el stream abierto: se espera a que el hilo salga de standby (y le haya dado datos al
                // HAL) antes de capturar el hilo de audio_flinger y el cliente de audio_policy. Todo dentro
                // del tope de 3 s del proceso :directo.
                val abierto = System.nanoTime()
                fun ms() = (System.nanoTime() - abierto) / 1_000_000
                capturarAbierto(ejecutor, sesion, apertura.optInt("pid").takeIf { it > 0 }, abierto).let {
                    captura = it.first
                    capturasHechas = it.second
                }
                // DoP: controles y volumen del DSP con el stream abierto (solo lectura)
                if (p.dop > 0 && ejecutor != null) {
                    dopAbierto = ejecutor.ejecutar(COMANDO_DOP_ABIERTO, 1_500).salida
                }
                // Con tono o DoP: se espera a que termine de sonar antes de cerrar
                if (p.conSenal) Thread.sleep((p.duracionSenalMs + MARGEN_CIERRE_TONO_MS - ms()).coerceAtLeast(0))
                s.pedir(ServicioDirecto.MSG_CERRAR, topeMs = 4_000)
            } else null
        } finally {
            s.close() // el proceso :directo se termina
        }
        // Registro del HAL y del DAC: el standby y el apagado del ESS llegan unos 300–400 ms después de cerrar
        val registro = ejecutor?.let {
            Thread.sleep(ESPERA_REGISTRO_MS)
            it.ejecutar(RegistroHal.comando(antesDeAbrir - 1_000), 3_000).salida
        }
        val pidDespues = pidAudioserver(ejecutor)
        r.put("apertura", apertura).put("cierre", cierre ?: JSONObject.NULL)
        r.put("hal", registro?.let { RegistroHal.analizar(it) } ?: JSONObject.NULL)
        registro?.let { crudos["registro"] = it }
        captura?.salida?.takeIf { it.isNotEmpty() }?.let { crudos["dumpsys"] = it }
        r.put("audioserver", audioserver(pidAntes, pidDespues))

        val crudo = captura?.salida.orEmpty()
        val texto = crudo.substringBefore(RegistrosEss.MARCA)
        r.put("es9218", RegistrosEss.parsear(crudo.substringAfter(RegistrosEss.MARCA, ""))?.toJson() ?: JSONObject.NULL)
        val pidDirecto = apertura.optInt("pid").takeIf { it > 0 }
        val hilo = if (texto.isNotEmpty()) ExtractorHilos.buscarConMixPort(texto, sesion, pidDirecto) else null
        val cliente = ExtractorHilos.clientesPolitica(texto.substringAfter(ExtractorHilos.MARCA_POLITICA, ""))
            .firstOrNull { it.sesion == sesion }
        r.put("captura", captura?.let {
            JSONObject().put("ms", it.ms).put("completo", it.completo).put("intentos", capturasHechas)
        } ?: JSONObject.NULL)
        r.put("hilo", hilo?.copy(texto = "")?.toJson() ?: JSONObject.NULL)
        r.put("clientePolitica", cliente?.toJson() ?: JSONObject.NULL)
        val abrio = apertura.optString("resultado") == "abierto"
        if (p.dop > 0) {
            dopAbierto?.let { crudos["dop"] = it }
            r.put("dop", JSONObject()
                .put("framesSenal", cierre?.optLong("framesTono") ?: 0)
                .put("framesEsperados", GeneradorDop.TASA_DOP64.toLong() * GeneradorDop.DURACION_MS / 1000)
                .put("controles", dopAbierto?.let { lineasControl(it) } ?: JSONObject.NULL)
                .put("modoDriver", r.optJSONObject("hal")?.opt("modoDriver") ?: JSONObject.NULL)
                // #72 [3] DOP_VALID: el decodificador DoP del chip detectó una señal DoP válida (hoja de datos)
                .put("dopValidoChip", r.optJSONObject("es9218")?.opt("dopValido") ?: JSONObject.NULL)
                .put("dopHabilitado", r.optJSONObject("es9218")?.opt("dop") ?: JSONObject.NULL))
        }
        if (p.tono) {
            val total = TONO_MS.toLong() * p.tasa / 1000
            r.put("tono", JSONObject()
                .put("framesEsperados", total).put("framesEscritos", cierre?.optLong("framesTono") ?: 0)
                .put("completo", (cierre?.optLong("framesTono") ?: 0) == total)
                .put("picoEscrito", cierre?.optLong("picoTono") ?: 0).put("picoEsperado", PICO_TONO_ESPERADO)
                .put("fundidoMs", p.fundidoMs).put("framesFundido", cierre?.optLong("framesFundido") ?: 0)
                // Pico por décimo del fundido, medido sobre lo que se entregó a write(), en dBFS
                .put("envolventeInicioDbfs", dbfs(cierre?.optJSONArray("envolventeInicio")))
                .put("envolventeFinalDbfs", dbfs(cierre?.optJSONArray("envolventeFinal")))
                .put("msFinCerosAntes", cierre?.opt("msFinCerosAntes")).put("msFinTono", cierre?.opt("msFinTono"))
                .put("msFinCerosDespues", cierre?.opt("msFinCerosDespues"))
                // Sin tee sink en esta ROM no hay con qué comparar lo que recibió el HAL
                .put("comparacionHal", "sin_datos"))
        }
        r.put("veredicto", Veredicto.de(abrio, hilo, null))
        val resultado = when {
            pidAntes != null && pidDespues != null && pidAntes != pidDespues -> "audioserver_reiniciado"
            abrio -> "ok"
            else -> apertura.optString("resultado")
        }
        return r.put("resultado", resultado)
    }

    /**
     * Captura dumpsys con el stream abierto: espera a que el hilo salga de standby (300 ms, y otra vez si sigue en
     * standby), todo antes de [TOPE_CAPTURAS_MS] desde [abiertoNs]. Devuelve la última captura y cuántas se hicieron.
     */
    private fun capturarAbierto(
        ejecutor: EjecutorShell?, sesion: Int, pid: Int?, abiertoNs: Long,
    ): Pair<com.project.nepantla.sonda.acceso.ResultadoComando?, Int> {
        fun ms() = (System.nanoTime() - abiertoNs) / 1_000_000
        var captura: com.project.nepantla.sonda.acceso.ResultadoComando? = null
        var intento = 0
        // Nivel 3: también los registros del ES9218P (solo lectura), con el stream abierto
        val comando = if (Acceso.nivel == NivelAcceso.ROOT) {
            "${PruebasApertura.COMANDO_HILOS}; echo '${RegistrosEss.MARCA}'; ${RegistrosEss.COMANDO}"
        } else PruebasApertura.COMANDO_HILOS
        while (ejecutor != null) {
            Thread.sleep(ESPERA_STANDBY_MS)
            intento++
            val c = ejecutor.ejecutar(comando, minOf(2_000L, TOPE_CAPTURAS_MS - ms()).coerceAtLeast(100))
            captura = c
            val h = ExtractorHilos.buscarConMixPort(c.salida, sesion, pid)
            if (h == null || h.standby == false || ms() + ESPERA_STANDBY_MS + 400 > TOPE_CAPTURAS_MS) break
        }
        return captura to intento
    }

    /**
     * Control por API pública en este proceso: AAudio SHARED, performance NONE, uso MEDIA y contenido MUSIC, sin
     * flag DIRECT. El callback nativo solo escribe ceros. Se cierra antes de 3 s, aunque falle.
     */
    private fun probarPublica(
        am: AudioManager, p: Prueba, ejecutor: EjecutorShell?, medios: AudioDeviceInfo?, crudos: MutableMap<String, String>,
    ): JSONObject {
        val destino = if (p.altavoz) am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER } else medios
        val formatoAAudio = when (p.formato) {
            Formato.PCM_16 -> 1; Formato.FLOAT -> 2; Formato.PCM_24_PACKED -> 3; Formato.PCM_32 -> 4
        }
        val r = JSONObject().put("pedido", JSONObject().put("api", "AAudio").put("tasa", p.tasa).put("formato", p.formato.nombre)
            .put("sharing", "SHARED").put("performance", "NONE").put("flags", "ninguna (API pública)")
            .put("dispositivo", destino?.id ?: 0).put("altavoz", p.altavoz).put("senal", "ceros"))
        val pidAntes = pidAudioserver(ejecutor)
        val antesDeAbrir = System.currentTimeMillis()
        // Marca para RegistroHal (los tiempos se cuentan desde aquí)
        Log.i("SondaDirecto", "set() AAudio ${p.tasa} ${p.formato.nombre}")
        val inicio = System.nanoTime()
        val a = AAudioNativo.abrir(p.tasa, formatoAAudio, Combinacion.SHARING_SHARED, Combinacion.PERF_NONE, destino?.id ?: 0, 2, true)
        var captura: com.project.nepantla.sonda.acceso.ResultadoComando? = null
        var intentos = 0
        var sesion = 0
        if (a[0] < 0) {
            r.put("apertura", JSONObject().put("resultado", "error").put("error", AAudioNativo.textoResultado(a[0].toInt())))
        } else {
            val handle = a[1]
            try {
                val errorInicio = AAudioNativo.iniciar(handle)
                val inf = AAudioNativo.Info.desde(AAudioNativo.info(handle))
                sesion = inf.sessionId
                r.put("sesion", sesion)
                capturarAbierto(ejecutor, sesion, android.os.Process.myPid(), inicio).let { captura = it.first; intentos = it.second }
                r.put("apertura", JSONObject().put("resultado", if (errorInicio < 0) "error" else "abierto")
                    .put("tasa", inf.tasa).put("formato", Nombres.formatoAAudio(inf.formato))
                    .put("sharing", Nombres.sharingAAudio(inf.sharing)).put("performance", Nombres.performanceAAudio(inf.performance))
                    .put("errorInicio", if (errorInicio < 0) AAudioNativo.textoResultado(errorInicio) else JSONObject.NULL))
            } finally {
                AAudioNativo.cerrar(handle)
                Log.i("SondaDirecto", "Cerrado: AAudio")
            }
            r.put("cierre", JSONObject().put("cierre", "liberado").put("abiertoMs", (System.nanoTime() - inicio) / 1_000_000))
        }
        val registro = ejecutor?.let {
            Thread.sleep(ESPERA_REGISTRO_MS)
            it.ejecutar(RegistroHal.comando(antesDeAbrir - 1_000), 3_000).salida
        }
        val pidDespues = pidAudioserver(ejecutor)
        r.put("audioserver", audioserver(pidAntes, pidDespues))
        r.put("hal", registro?.let { RegistroHal.analizar(it) } ?: JSONObject.NULL)
        registro?.let { crudos["registro"] = it }
        val crudo = captura?.salida.orEmpty()
        val texto = crudo.substringBefore(RegistrosEss.MARCA)
        r.put("es9218", RegistrosEss.parsear(crudo.substringAfter(RegistrosEss.MARCA, ""))?.toJson() ?: JSONObject.NULL)
        crudo.takeIf { it.isNotEmpty() }?.let { crudos["dumpsys"] = it }
        val hilo = if (texto.isNotEmpty() && sesion > 0) ExtractorHilos.buscarConMixPort(texto, sesion, android.os.Process.myPid()) else null
        val cliente = ExtractorHilos.clientesPolitica(texto.substringAfter(ExtractorHilos.MARCA_POLITICA, ""))
            .firstOrNull { it.sesion == sesion }
        r.put("captura", captura?.let { JSONObject().put("ms", it.ms).put("completo", it.completo).put("intentos", intentos) } ?: JSONObject.NULL)
        r.put("hilo", hilo?.copy(texto = "")?.toJson() ?: JSONObject.NULL)
        r.put("clientePolitica", cliente?.toJson() ?: JSONObject.NULL)
        val abrio = r.optJSONObject("apertura")?.optString("resultado") == "abierto"
        r.put("veredicto", Veredicto.de(abrio, hilo, "SHARED"))
        return r.put("resultado", when {
            pidAntes != null && pidDespues != null && pidAntes != pidDespues -> "audioserver_reiniciado"
            abrio -> "ok"
            else -> "error"
        })
    }

    /** Controles que importan con el stream DoP abierto: Es9018 Dop, la interfaz y el volumen del DSP. */
    private const val COMANDO_DOP_ABIERTO =
        "tinymix -D 0 'Es9018 Dop'; tinymix -D 0 'TERT_MI2S_RX SampleRate'; tinymix -D 0 'TERT_MI2S_RX Format'; " +
            "tinymix -D 0 2>/dev/null | grep -E 'Compress Playback [0-9]+ Volume'"

    private fun lineasControl(texto: String): JSONArray =
        JSONArray(texto.lineSequence().map { it.trim().replace(Regex("\\s+"), " ") }.filter { it.isNotEmpty() }.toList())

    /**
     * Solo lectura, antes de abrir: el DAC en modo Aux (persist.vendor.audio.ess.mode = 2, salida de línea), el
     * bind de DoP visto por el HAL (Es9018 Dop y KHZ_176P4 en su mixer_paths) y el volumen de medios al máximo.
     */
    private fun preparadoDop(ejecutor: EjecutorShell?): JSONObject {
        val r = JSONObject()
        if (ejecutor == null || Acceso.nivel != NivelAcceso.ROOT) return r.put("listo", false).put("motivo", "Necesita nivel 3 (root)")
        val salida = ejecutor.ejecutar(
            "getprop persist.vendor.audio.ess.mode; H=\$(pidof android.hardware.audio.service); " +
                "grep -c 'Es9018 Dop' /proc/\$H/root/vendor/etc/mixer_paths_tavil.xml; " +
                "grep -c 'KHZ_176P4' /proc/\$H/root/vendor/etc/mixer_paths_tavil.xml; " +
                "cmd media_session volume --stream 3 --get 2>/dev/null | tail -1",
            3_000,
        ).salida.lines().map { it.trim() }
        val modo = salida.getOrNull(0)
        val conDop = salida.getOrNull(1)?.toIntOrNull() ?: 0
        val con1764 = salida.getOrNull(2)?.toIntOrNull() ?: 0
        val volumen = salida.getOrNull(3).orEmpty()
        r.put("essMode", modo ?: JSONObject.NULL).put("bindDop", conDop > 0 && con1764 > 0).put("volumenMedios", volumen)
        val motivos = mutableListOf<String>()
        if (modo != "2") motivos += "El Quad DAC no está en modo Aux (ess.mode = $modo)"
        if (conDop == 0 || con1764 == 0) motivos += "El HAL no tiene el bind de DoP (Es9018 Dop y KHZ_176P4)"
        val m = Regex("volume is (\\d+) in range \\[(\\d+)\\.\\.(\\d+)]").find(volumen)
        if (m == null || m.groupValues[1] != m.groupValues[3]) motivos += "El volumen de medios no está al máximo ($volumen)"
        return r.put("listo", motivos.isEmpty()).put("motivos", JSONArray(motivos))
    }

    private fun dbfs(a: JSONArray?): JSONArray = JSONArray().also { r ->
        if (a != null) for (i in 0 until a.length()) {
            val v = a.optLong(i)
            r.put(if (v <= 0) "-inf" else Math.round(200 * Math.log10(v / Int.MAX_VALUE.toDouble())) / 10.0)
        }
    }

    private fun audioserver(antes: Int?, despues: Int?) = JSONObject()
        .put("pidAntes", antes ?: JSONObject.NULL).put("pidDespues", despues ?: JSONObject.NULL)
        .put("reiniciado", antes != null && despues != null && antes != despues)

    /** pidof audioserver con el nivel disponible (nivel 1: null). */
    fun pidAudioserver(ejecutor: EjecutorShell?): Int? =
        ejecutor?.ejecutar("pidof audioserver", 2_000)?.takeIf { it.completo }?.salida?.trim()?.split(Regex("\\s+"))
            ?.firstOrNull()?.toIntOrNull()
}
