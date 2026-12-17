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
     * Nombre para la píldora, Ajustes y el Laboratorio.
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
    // Formato (0.15.0 #4): el del mezclador. 16 bits → entero de 16 con dither TPDF; si no, float.
    data class Plan(
        val mezcladorHz: Int?,
        val dispositivo: String?,
        val motivo: String,
        // Id de Android del dispositivo al que va MEDIA (Core solo reutiliza un flujo suyo)
        val dispositivoId: Int? = null,
        // El mezclador es de 16 bits: Core entrega entero de 16 con dither TPDF
        val bits16: Boolean = false,
        // Si no: float de 32 bits sin dither
        val flotante: Boolean = !bits16,
        // 0.15.0 #6 (modo Avanzado): frecuencia fija, seguir la de la pista y bits de la pista
        val frecuenciaFija: Int? = null,
        val frecuenciaPista: Boolean = false,
        val bitsPista: Boolean = false
    ) {
        // ¿Misma salida? (el nombre y el motivo son solo informativos: no obligan a reabrir)
        fun mismaSalidaQue(o: Plan?) = o != null && mezcladorHz == o.mezcladorHz && dispositivoId == o.dispositivoId &&
            bits16 == o.bits16 && flotante == o.flotante && frecuenciaFija == o.frecuenciaFija &&
            frecuenciaPista == o.frecuenciaPista && bitsPista == o.bitsPista

        // Formato en que Core entrega (texto para el diagnóstico y la interfaz)
        val formato: String get() = when {
            bits16 -> "Entero 16 con dither TPDF"
            flotante -> "Float 32"
            else -> "Entero 32"
        }

        // JSON de PlanSalida (motor/src/salida/plan.rs)
        fun aJson(): String = JSONObject().apply {
            put("mezclador_hz", mezcladorHz ?: JSONObject.NULL)
            put("dispositivo", dispositivo ?: JSONObject.NULL)
            put("dispositivo_id", dispositivoId ?: JSONObject.NULL)
            put("bits_16", bits16)
            put("flotante", flotante)
            frecuenciaFija?.let { put("frecuencia_fija", it) }
            if (frecuenciaPista) put("frecuencia_pista", true)
            if (bitsPista) put("bits_pista", true)
        }.toString()
    }

    fun plan(mezcladorHz: Int?, tipoDispositivo: Int?, nombreDispositivo: String? = null, dispositivoId: Int? = null, mezclador16: Boolean = false): Plan =
        Plan(mezcladorHz, nombreDispositivo,
            "Mezclador de Android " + (mezcladorHz?.let { "a ${textoKhz(it)}" } ?: "(frecuencia desconocida: la del sondeo de Core o 48 kHz)") +
                " en ${nombreDispositivo(tipoDispositivo)}" +
                if (mezclador16) " · mezclador de 16 bits (perfil medido): entero 16 con dither" else " · float 32",
            dispositivoId, bits16 = mezclador16)

    // ---------- Formato del mezclador (0.15.0 #4) ----------
    // Android no publica el formato de su mezclador. Lo medido con la Sonda: el LG G8 con
    // LineageOS mezcla en 16 bits (48 kHz PCM_16 en todas las rutas de API pública); el Moto Edge
    // 60 Fusion en 32 bits. Sin perfil medido: float (regla de salida aprobada). Solo el G8 CON esa
    // ROM cambia: el mismo modelo con otra ROM no se midió y sigue la regla general.
    fun mezcladorDe16Bits(modelo: String?, rom: String?): Boolean =
        modelo?.trim()?.startsWith("LM-G820", ignoreCase = true) == true &&
            rom?.contains("lineage", ignoreCase = true) == true
}

object DetectorSalida {
    // Lo que se leyó de Android (se vuelve a leer al cambiar de dispositivo)
    data class Deteccion(
        val sdk: Int,
        val dispositivo: JSONObject?,
        val tipoDispositivo: Int?,
        val mezcladorPropiedadHz: Int?,
        val mezcladorSondeoHz: Int?,
        val framesPorBufer: Int?
    ) {
        val mezcladorHz: Int? get() = mezcladorSondeoHz ?: mezcladorPropiedadHz
    }

    private fun atributos() = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()

    // Llamar fuera del hilo principal (binder y un flujo AAudio de sondeo)
    fun detectar(context: Context): Deteccion = PropiedadesAudio.recordar(context, "deteccion") {
        val am = context.getSystemService(AudioManager::class.java)
        val mezclador = PropiedadesAudio.mezclador(context)
        // El dispositivo al que va MEDIA ahora (Android 13+)
        val dispositivo: AudioDeviceInfo? = when {
            am == null -> null
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
                runCatching { am.getAudioDevicesForAttributes(atributos()).firstOrNull()?.let { d ->
                    am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.type == d.type && it.address == d.address }
                } }.getOrNull()
            else -> null
        }
        Deteccion(
            sdk = Build.VERSION.SDK_INT,
            dispositivo = dispositivo?.let { d ->
                JSONObject().put("id", d.id).put("tipo", ContextoInforme.tipoDispositivo(d.type))
                    .put("tipo_codigo", d.type).put("nombre", d.productName?.toString() ?: "")
                    .put("nombre_mostrado", ContextoInforme.nombreMostrado(d))
            },
            tipoDispositivo = dispositivo?.type,
            mezcladorPropiedadHz = mezclador.hz,
            mezcladorSondeoHz = MotorNepantla.sondearMezclador(),
            framesPorBufer = mezclador.framesPorBufer
        )
    }

    // El plan solo si la detección ya está en caché (no toca Android: seguro en el hilo principal)
    fun planEnCache(): ReglaSalida.Plan? =
        PropiedadesAudio.enCache<Deteccion>("deteccion")?.let(::planDe)

    private fun planDe(d: Deteccion) = ReglaSalida.plan(d.mezcladorHz, d.tipoDispositivo, nombreMostrado(d), idDispositivo(d),
        mezclador16 = ReglaSalida.mezcladorDe16Bits(Build.MODEL, Build.DISPLAY))

    private fun idDispositivo(d: Deteccion): Int? = d.dispositivo?.takeIf { it.has("id") }?.optInt("id")

    // Nombre del dispositivo actual para la interfaz (null = no se sabe)
    fun nombreMostrado(d: Deteccion?): String? = d?.dispositivo?.textoONulo("nombre_mostrado")

    // Nombre en caché (no toca Android: seguro en el hilo principal)
    fun nombreEnCache(): String? = nombreMostrado(PropiedadesAudio.enCache<Deteccion>("deteccion"))

    // Plan para el motor con lo detectado (del caché: se vuelve a leer al cambiar de dispositivo).
    // Puede preguntar a Android y abrir un flujo de sondeo: llamar FUERA del hilo principal.
    fun plan(context: Context): ReglaSalida.Plan = planDe(detectar(context))
}
