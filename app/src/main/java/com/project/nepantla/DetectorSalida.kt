package com.project.nepantla

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import org.json.JSONObject

// ---------- Detector de salida (0.12.0, bloque 2; desde 0.13.0 solo el mezclador) ----------
//
// Antes de abrir la salida lee el dispositivo al que va MEDIA y la frecuencia del mezclador
// (propiedad del primario y sondeo AAudio de la ruta actual). Con eso arma el plan para Core:
// salir por el mezclador a su frecuencia. La ruta directa a 352.8/384 kHz se retiró en 0.13.0
// (la Sonda mostró que el DAC recibe igual lo del mezclador), y con ella los perfiles directos
// de Android y la heurística de DoP. Todo va por PropiedadesAudio: se consulta una vez y otra
// si cambia un dispositivo.

// Regla pura (sin Android): la usan el reproductor y las pruebas unitarias
object ReglaSalida {
    // Códigos de AudioDeviceInfo.TYPE_* (constantes públicas de Android)
    const val AURICULAR = 1          // TYPE_BUILTIN_EARPIECE
    const val ALTAVOZ = 2            // TYPE_BUILTIN_SPEAKER
    const val DIADEMA_CABLE = 3      // TYPE_WIRED_HEADSET
    const val AUDIFONOS_CABLE = 4    // TYPE_WIRED_HEADPHONES
    const val LINEA_ANALOGICA = 5    // TYPE_LINE_ANALOG
    const val LINEA_DIGITAL = 6      // TYPE_LINE_DIGITAL
    const val USB_DISPOSITIVO = 11   // TYPE_USB_DEVICE
    const val USB_ACCESORIO = 12     // TYPE_USB_ACCESSORY
    const val USB_DIADEMA = 22       // TYPE_USB_HEADSET

    fun nombreDispositivo(tipo: Int?) = when (tipo) {
        null -> "dispositivo desconocido"
        AURICULAR -> "el auricular de llamadas"
        ALTAVOZ -> "el altavoz"
        DIADEMA_CABLE, AUDIFONOS_CABLE -> "audífonos con cable"
        LINEA_ANALOGICA, LINEA_DIGITAL -> "la salida de línea"
        USB_DISPOSITIVO, USB_ACCESORIO, USB_DIADEMA -> "USB"
        else -> "este tipo de dispositivo ($tipo)"
    }

    // ---------- Nombre del dispositivo para la interfaz (bloque 4) ----------
    // Tipo traducido: se usa cuando Android no da un nombre útil
    fun nombreTipo(tipo: Int?) = when (tipo) {
        ALTAVOZ, 24 -> "Altavoz"                            // BUILTIN_SPEAKER(_SAFE)
        AURICULAR -> "Auricular"
        DIADEMA_CABLE, AUDIFONOS_CABLE -> "Audífonos con cable"
        LINEA_ANALOGICA, LINEA_DIGITAL -> "Salida de línea"
        USB_DISPOSITIVO, USB_ACCESORIO, USB_DIADEMA -> "Audífonos USB"
        25 -> "Auto o pantalla compartida"                  // REMOTE_SUBMIX: otra app se lleva el sonido
        21 -> "Auto"                                        // BUS
        7, 8, 26, 27, 30 -> "Bluetooth"                     // SCO, A2DP, BLE_HEADSET/SPEAKER/BROADCAST
        9, 10, 29 -> "HDMI"                                 // HDMI, HDMI_ARC, HDMI_EARC
        23 -> "Prótesis auditiva"                           // HEARING_AID
        13 -> "Base"                                        // DOCK
        else -> "Salida de audio"
    }

    // Prefijos que añade el kernel o el HAL al nombre USB («USB-Audio - FiiO KA3»)
    private val PREFIJOS_NOMBRE = listOf("USB-Audio - ", "USB Audio - ", "USB-Audio-", "USB-Audio: ", "USB Audio: ")
    // Nombres que no dicen nada (comparados sin mayúsculas)
    private val NOMBRES_GENERICOS = setOf(
        "h2w", "usb audio", "usb-audio", "usb audio device", "usb-audio device", "usb2.0 device",
        "usb audio dac", "generic", "generic usb audio", "generic usb audio device", "audio", "headset", "headphones"
    )

    /**
     * Nombre para la píldora y Ajustes.
     * @param crudo AudioDeviceInfo.getProductName()
     * @param modelo Build.MODEL (Android pone el modelo del teléfono en el altavoz y el auricular)
     */
    fun nombreMostrado(crudo: String?, tipo: Int?, modelo: String?): String {
        var n = crudo?.trim().orEmpty()
        PREFIJOS_NOMBRE.firstOrNull { n.startsWith(it, ignoreCase = true) }?.let { n = n.substring(it.length).trim() }
        val generico = n.isEmpty() || n.lowercase() in NOMBRES_GENERICOS ||
            (!modelo.isNullOrBlank() && n.equals(modelo.trim(), ignoreCase = true))
        return if (generico) nombreTipo(tipo) else n
    }

    // ---------- Plan para el motor (bloque 3; desde 0.13.0 solo el mezclador) ----------
    // Core sale por el mezclador a su frecuencia y remuestrea a esa frecuencia exacta.
    // El dispositivo cuenta: Core solo reutiliza un flujo suyo si es el mismo dispositivo.
    // Formato (0.26.0): el de la salida, leído del hardware o de un perfil medido (formatoDelHardware).
    // 16 bits → entero de 16 con dither TPDF; cualquier otro, o si no se sabe, float.
    data class Plan(
        val mezcladorHz: Int?,
        val dispositivo: String?,
        val motivo: String,
        // Id de Android del dispositivo al que va MEDIA (Core solo reutiliza un flujo suyo)
        val dispositivoId: Int? = null,
        // La salida es de 16 bits: Core entrega entero de 16 con dither TPDF
        val bits16: Boolean = false,
        // Si no: float de 32 bits sin dither
        val flotante: Boolean = !bits16,
        // 0.24.0 (modo Avanzado): entero de 24 bits, con dither si el audio se procesa
        val bits24: Boolean = false,
        // 0.15.0 #6 (modo Avanzado): frecuencia fija, seguir la de la pista y bits de la pista
        val frecuenciaFija: Int? = null,
        val frecuenciaPista: Boolean = false,
        val bitsPista: Boolean = false,
        // 0.34.6: por AudioTrack en vez de AAudio
        val audioTrack: Boolean = false,
        // 0.35.0 (USB exclusivo): las que acepta el DAC. Core escoge la de cada canción
        val frecuenciasDac: List<Int> = emptyList(),
        // 0.44.0 (BitPerfect): todo lo que acepta, en (bits, Hz). Vacío = BitperfectXMixed
        val modosDac: List<Pair<Int, Int>> = emptyList(),
        // BitPerfect: una canción que el DAC no acepta no suena, y se dice
        val detenerSiNoCabe: Boolean = false
    ) {
        // ¿Misma salida? (el nombre y el motivo son solo informativos: no obligan a reabrir)
        fun mismaSalidaQue(o: Plan?) = o != null && mezcladorHz == o.mezcladorHz && dispositivoId == o.dispositivoId &&
            bits16 == o.bits16 && bits24 == o.bits24 && flotante == o.flotante && frecuenciaFija == o.frecuenciaFija &&
            frecuenciaPista == o.frecuenciaPista && bitsPista == o.bitsPista && audioTrack == o.audioTrack && frecuenciasDac == o.frecuenciasDac &&
            modosDac == o.modosDac && detenerSiNoCabe == o.detenerSiNoCabe

        // Formato en que Core entrega (texto para el diagnóstico y la interfaz)
        val formato: String get() = when {
            bits16 -> "Entero 16 con dither TPDF"
            bits24 -> "Entero 24"
            flotante -> "Float 32"
            else -> "Entero 32"
        }

        // JSON de PlanSalida (motor/src/salida/plan.rs)
        fun aJson(): String = JSONObject().apply {
            put("mezclador_hz", mezcladorHz ?: JSONObject.NULL)
            put("dispositivo", dispositivo ?: JSONObject.NULL)
            put("dispositivo_id", dispositivoId ?: JSONObject.NULL)
            put("bits_16", bits16)
            if (bits24) put("bits_24", true)
            put("flotante", flotante)
            frecuenciaFija?.let { put("frecuencia_fija", it) }
            if (frecuenciaPista) put("frecuencia_pista", true)
            if (bitsPista) put("bits_pista", true)
            if (audioTrack) put("audiotrack", true)
            if (frecuenciasDac.isNotEmpty()) put("frecuencias_dac", org.json.JSONArray(frecuenciasDac))
            if (modosDac.isNotEmpty()) put("modos_dac", org.json.JSONArray(modosDac.map { org.json.JSONArray(listOf(it.first, it.second)) }))
            if (detenerSiNoCabe) put("detener_si_no_cabe", true)
        }.toString()
    }

    fun plan(mezcladorHz: Int?, tipoDispositivo: Int?, nombreDispositivo: String? = null, dispositivoId: Int? = null, mezclador16: Boolean = false,
             origen: OrigenFormato = OrigenFormato.PERFIL_TELEFONO): Plan =
        Plan(mezcladorHz, nombreDispositivo,
            "Mezclador de Android " + (mezcladorHz?.let { "a ${textoKhz(it)}" } ?: "(frecuencia desconocida: la del sondeo de Core o 48 kHz)") +
                " en ${nombreDispositivo(tipoDispositivo)}" +
                if (mezclador16) " · salida de 16 bits (${origen.texto}): entero 16 con dither" else " · float 32",
            dispositivoId, bits16 = mezclador16)
}

object DetectorSalida {
    // Lo que se leyó de Android (se vuelve a leer al cambiar de dispositivo)
    data class Deteccion(
        val sdk: Int,
        val dispositivo: JSONObject?,
        val tipoDispositivo: Int?,
        val mezcladorPropiedadHz: Int?,
        val mezcladorSondeoHz: Int?,
        val framesPorBufer: Int?,
        // Perfil medido de este teléfono (assets/perfiles_audio.json); null: regla general
        val perfil: PerfilAudio? = null,
        // Lo que el sondeo leyó del hardware (Android 14 o posterior)
        val sondeo: LecturaHardware? = null
    ) {
        val mezcladorHz: Int? get() = mezcladorSondeoHz ?: mezcladorPropiedadHz
        val dispositivoId: Int? get() = dispositivo?.takeIf { it.has("id") }?.optInt("id")
        // El del sondeo, si de verdad pasó por esta salida (al cambiar de dispositivo pudo ir a la anterior)
        val formatoSondeo: String? get() = sondeo?.takeIf { it.esDe(dispositivoId) }?.formato
    }

    private fun atributos() = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()

    // El dispositivo al que va MEDIA ahora. Antes de Android 13 no se puede preguntar: es aquel por el que
    // pasó el sondeo
    private fun dispositivoDeMedia(am: AudioManager?, idSondeo: Int?): AudioDeviceInfo? = runCatching {
        val salidas = am?.getDevices(AudioManager.GET_DEVICES_OUTPUTS) ?: return@runCatching null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            am.getAudioDevicesForAttributes(atributos()).firstOrNull()?.let { d -> salidas.firstOrNull { it.type == d.type && it.address == d.address } }
        } else salidas.firstOrNull { it.id == idSondeo }
    }.getOrNull()

    private const val ESPERA_CAMBIO_DE_SALIDA_MS = 150L

    // Android avisa del dispositivo nuevo antes de terminar de pasar el audio ahí: el sondeo puede leer la
    // frecuencia del anterior, y con ella se quedaba el plan. Pocas veces: hay salidas en las que nunca coinciden
    internal fun <T> sondearLaSalidaActual(sondear: () -> T, esDeLaActual: (T) -> Boolean, esperar: () -> Unit): T {
        var leido = sondear()
        repeat(2) {
            if (esDeLaActual(leido)) return leido
            esperar()
            leido = sondear()
        }
        return leido
    }

    // Android contesta a dónde va la música en general, no la de esta app. En Samsung, «Sonido de aplicación
    // separado» manda una sola app a otro dispositivo, y Android Auto se lleva el sonido aparte: si el sondeo insiste
    // en otra salida, manda él. Si esa no está en la lista, null: con el nombre equivocado se aplicaría el EQ de otro
    internal fun <T : Any> salidaDeLaMusica(segunAndroid: T?, salidas: List<T>, idSondeo: Int?, id: (T) -> Int): T? =
        if (idSondeo == null || idSondeo <= 0 || segunAndroid?.let(id) == idSondeo) segunAndroid
        else salidas.firstOrNull { id(it) == idSondeo }

    // Llamar fuera del hilo principal (binder y un flujo AAudio de sondeo)
    fun detectar(context: Context): Deteccion = PropiedadesAudio.recordar(context, "deteccion") {
        PerfilesSalida.iniciar(context)
        val am = context.getSystemService(AudioManager::class.java)
        val mezclador = PropiedadesAudio.mezclador(context)
        val (sondeo, segunAndroid) = sondearLaSalidaActual(
            sondear = { MotorNepantla.sondearSalida().let { it to dispositivoDeMedia(am, leerHardware(it)?.dispositivoId) } },
            esDeLaActual = { (s, d) -> leerHardware(s)?.esDe(d?.id) != false },
            esperar = { Thread.sleep(ESPERA_CAMBIO_DE_SALIDA_MS) }
        )
        val dispositivo = salidaDeLaMusica(segunAndroid, runCatching { am?.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrNull().orEmpty().toList(),
            leerHardware(sondeo)?.dispositivoId) { it.id }
        Deteccion(
            sdk = Build.VERSION.SDK_INT,
            dispositivo = dispositivo?.let { d ->
                JSONObject().put("id", d.id).put("tipo", ContextoInforme.tipoDispositivo(d.type))
                    .put("tipo_codigo", d.type).put("nombre", d.productName?.toString() ?: "")
                    .put("nombre_mostrado", ContextoInforme.nombreMostrado(d))
            },
            tipoDispositivo = dispositivo?.type,
            mezcladorPropiedadHz = mezclador.hz,
            mezcladorSondeoHz = sondeo?.optInt("frecuencia")?.takeIf { it > 0 },
            framesPorBufer = mezclador.framesPorBufer,
            perfil = PerfilesAudio.delDispositivo(context),
            sondeo = leerHardware(sondeo)
        )
        // El crossfeed y el ecualizador del dispositivo dependen de la salida: se deciden aquí, antes de abrirla
    }.also(AjustesAudio::aplicarCrossfeed).also { AlmacenEq.fijarSalida(claveSalida(it.tipoDispositivo, nombreMostrado(it))) }

    // El plan solo si la detección ya está en caché (no toca Android: seguro en el hilo principal)
    fun planEnCache(): ReglaSalida.Plan? =
        PropiedadesAudio.enCache<Deteccion>("deteccion")?.let(::planDe)

    internal fun planDe(d: Deteccion): ReglaSalida.Plan {
        val f = formatoDe(d)
        return ReglaSalida.plan(d.mezcladorHz, d.tipoDispositivo, nombreMostrado(d), d.dispositivoId, mezclador16 = f.bits16, origen = f.origen)
    }

    // El formato de la salida detectada y de dónde se sabe
    fun formatoDe(d: Deteccion): FormatoHardware = formatoDelHardware(PerfilesSalida.de(d), d.formatoSondeo, d.perfil)

    // Nombre del dispositivo actual para la interfaz (null = no se sabe)
    fun nombreMostrado(d: Deteccion?): String? = d?.dispositivo?.textoONulo("nombre_mostrado")

    // Nombre en caché (no toca Android: seguro en el hilo principal)
    fun nombreEnCache(): String? = nombreMostrado(PropiedadesAudio.enCache<Deteccion>("deteccion"))

    // Plan para el motor con lo detectado (del caché: se vuelve a leer al cambiar de dispositivo).
    // Puede preguntar a Android y abrir un flujo de sondeo: llamar FUERA del hilo principal.
    fun plan(context: Context): ReglaSalida.Plan = planDe(detectar(context))
}
