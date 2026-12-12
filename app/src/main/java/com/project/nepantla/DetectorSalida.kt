package com.project.nepantla

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject

// ---------- Nepantla 0.12.0 · bloque 2: detector de salida ----------
//
// Decide ANTES de abrir la salida (abrir AAudio a más de 192 kHz no garantiza
// DIRECT: el Motorola lo acepta y lo remuestrea en el mezclador). Lee:
//  - AudioManager.getDirectProfilesForAttributes(MEDIA/MUSIC) (Android 13+)
//  - la frecuencia del mezclador (propiedad del primario y sondeo AAudio de la ruta actual)
//  - el dispositivo de salida
// Todo va por PropiedadesAudio: se consulta una vez y otra si cambia un dispositivo.
// Todavía no toca el motor de reproducción: la propuesta se prueba en el Laboratorio.

// Regla pura (sin Android): la usan el Laboratorio y las pruebas unitarias
object ReglaSalida {
    // Códigos de AudioFormat.ENCODING_* (constantes públicas de Android)
    const val PCM_16 = 2
    const val PCM_8 = 3
    const val PCM_FLOTANTE = 4
    const val PCM_24_EMPACADO = 21
    const val PCM_32 = 22

    const val MAX_SIN_FLAG_DIRECT = 192_000 // SAMPLE_RATE_HZ_MAX de AudioPolicyManager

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

    // La ruta directa solo se usa en salidas para escuchar con cable: en el altavoz del G8 el HAL
    // abre el hilo DIRECT pero no suena hasta que se apaga la pantalla (fallo del HAL)
    val DISPOSITIVOS_DIRECTA = setOf(DIADEMA_CABLE, AUDIFONOS_CABLE, LINEA_ANALOGICA, LINEA_DIGITAL,
        USB_DISPOSITIVO, USB_ACCESORIO, USB_DIADEMA)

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

    const val ALTA_44 = 352_800
    const val ALTA_48 = 384_000

    data class Perfil(val codificacion: Int, val frecuencias: List<Int>, val mascarasCanales: List<Int>)

    enum class Ruta { DIRECTA, MEZCLADOR }

    data class Propuesta(
        val ruta: Ruta,
        val frecuencia: Int,
        val formato: ExperimentoSalida.Formato,
        val rendimiento: ExperimentoSalida.Rendimiento,
        val volumenEnCore: Boolean,
        val motivos: List<String>,
        val advertencias: List<String>
    )

    fun esPcm(c: Int) = c == PCM_16 || c == PCM_8 || c == PCM_FLOTANTE || c == PCM_24_EMPACADO || c == PCM_32

    // Familia por la frecuencia del archivo: 44.1 kHz y sus múltiplos (11025 Hz) frente a la de 48
    fun esFamilia44(frecuenciaArchivo: Int) = frecuenciaArchivo > 0 && frecuenciaArchivo % 11_025 == 0

    /**
     * @param perfiles lo que devolvió getDirectProfilesForAttributes; null si no se pudo consultar (Android < 13)
     * @param mezcladorHz frecuencia del mezclador de la ruta actual (null = desconocida)
     * @param familia44 true si el archivo es de la familia de 44.1 kHz
     * @param tipoDispositivo AudioDeviceInfo.TYPE_* del dispositivo actual (null = no se sabe)
     */
    fun proponer(perfiles: List<Perfil>?, mezcladorHz: Int?, familia44: Boolean, tipoDispositivo: Int?): Propuesta {
        val motivos = mutableListOf<String>()
        val advertencias = mutableListOf<String>()
        val objetivo = if (familia44) ALTA_44 else ALTA_48

        // Solo cuenta PCM de 32 bits: es lo que se comprobó en el dump (AAudio I32)
        val altas = perfiles.orEmpty()
            .filter { it.codificacion == PCM_32 }
            .flatMap { it.frecuencias }
            .filter { it > MAX_SIN_FLAG_DIRECT }
            .toSortedSet()

        when {
            perfiles == null -> motivos += "Android anterior a 13: no se pueden consultar los perfiles directos"
            perfiles.isEmpty() -> {
                motivos += "Android no anuncia perfiles directos para MEDIA/MÚSICA en este dispositivo"
                advertencias += "La lista también sale vacía si hay un efecto activo que no se puede descargar al hardware (p. ej. un ecualizador)"
            }
            altas.isEmpty() -> motivos += "Hay perfiles directos, pero ninguno PCM de 32 bits a más de 192 kHz"
        }

        val dispositivoAdmite = tipoDispositivo != null && tipoDispositivo in DISPOSITIVOS_DIRECTA
        if (altas.isNotEmpty() && !dispositivoAdmite) {
            motivos += "Hay perfil directo PCM 32 bits a ${altas.joinToString { textoKhz(it) }}, pero la salida es " +
                "${nombreDispositivo(tipoDispositivo)}: la ruta directa solo se usa con audífonos con cable, línea y USB"
            if (tipoDispositivo == ALTAVOZ) {
                motivos += "En el altavoz del G8 el hilo DIRECT se abre pero no suena hasta que se apaga la pantalla (fallo del HAL)"
            }
            if (tipoDispositivo == null) motivos += "No se pudo saber el dispositivo (requiere Android 13): por seguridad, el mezclador"
        }
        if (altas.isNotEmpty() && dispositivoAdmite) {
            val frecuencia = when {
                objetivo in altas -> objetivo
                // Si la de la familia no está, la más alta disponible hasta 384 kHz
                else -> altas.filter { it <= ALTA_48 }.maxOrNull() ?: altas.first()
            }
            motivos += "Perfil directo PCM 32 bits a ${altas.joinToString { textoKhz(it) }}: por encima de 192 kHz Android busca salida directa sin pedir el flag DIRECT"
            motivos += "Core sobremuestrea con SoXR a ${textoKhz(frecuencia)}" +
                if (frecuencia == objetivo) " (familia de ${if (familia44) "44.1" else "48"} kHz)" else " (no hay ${textoKhz(objetivo)} en el perfil)"
            motivos += "Sin volumen digital en Core: el volumen lo aplica el hardware"
            // La lista mezcla los perfiles de todas las salidas directas. Un perfil PCM 32 que solo
            // tiene 176.4/352.8 kHz es la firma de una salida DoP (en el G8, «dop»)
            val pareceDop = perfiles.orEmpty().any { p ->
                p.codificacion == PCM_32 && p.frecuencias.isNotEmpty() && p.frecuencias.all { it == 176_400 || it == ALTA_44 }
            }
            if (frecuencia == ALTA_44 && pareceDop) {
                advertencias += "352.8 kHz también lo anuncia un perfil tipo DoP; en el G8 gana direct_pcm (verificado con dumpsys)"
            }
            return Propuesta(Ruta.DIRECTA, frecuencia, ExperimentoSalida.Formato.ENTERO_32,
                ExperimentoSalida.Rendimiento.NINGUNO, volumenEnCore = false, motivos, advertencias)
        }

        val frecuencia = mezcladorHz ?: 48_000
        if (mezcladorHz == null) advertencias += "No se pudo leer la frecuencia del mezclador: se supone 48 kHz"
        motivos += "Mezclador a ${textoKhz(frecuencia)}: Core remuestrea con SoXR a esa frecuencia exacta"
        motivos += "Entero de 32 bits: es el formato del mezclador del Motorola (HAL y procesamiento PCM_32); " +
            "si el mezclador procesa en float, la conversión desde 32 bits no pierde nada audible"
        motivos += "Baja latencia (FAST): nunca deep_buffer"
        motivos += "Volumen en Core (f64); Android aplica además el volumen del sistema en el mezclador"
        return Propuesta(Ruta.MEZCLADOR, frecuencia, ExperimentoSalida.Formato.ENTERO_32,
            ExperimentoSalida.Rendimiento.BAJA_LATENCIA, volumenEnCore = true, motivos, advertencias)
    }

    // ---------- Plan para el motor (bloque 3) ----------
    // La misma regla que la propuesta del Laboratorio, pero la frecuencia de cada pista la
    // decide Core (384 fijos o por familia): aquí solo van la ruta y lo que anuncia el perfil.

    enum class FrecuenciaDirecta(val clave: String, val nombre: String, val descripcion: String) {
        FIJA_384("FIJA_384", "Fija 384 kHz", "Nunca reabre la salida: gapless entre todas las pistas"),
        POR_FAMILIA("POR_FAMILIA", "Por familia", "352.8 kHz para 44.1/88.2/176.4 y 384 kHz para 48/96/192; reabre al cambiar de familia");

        companion object {
            fun desdeClave(c: String?) = entries.firstOrNull { it.clave == c } ?: FIJA_384
        }
    }

    // Calidad de SoXR en la ruta directa (bloque 7, punto 5)
    enum class CalidadDirecta(val clave: String, val nombre: String, val descripcion: String) {
        ALTA("ALTA", "Alta", "SoXr alta (20 bits): ruido y distorsión cerca de −130 dB, plana hasta 20 kHz; ~25 % más rápida"),
        MUY_ALTA("MUY_ALTA", "Muy alta", "SoXr muy alta (28 bits, doble precisión): ruido cerca de −185 dB; más trabajo para el teléfono");

        companion object {
            fun desdeClave(c: String?) = entries.firstOrNull { it.clave == c } ?: ALTA
        }
    }

    // Perfil de salida: «Calidad» (lo de siempre) o «Eficiente»: el motor se adapta al
    // mezclador de Android (16 bits, ahorro de energía) y deja que Android remuestree, también
    // con audífonos, para no gastar batería en calidad que no se aprovecha
    enum class PerfilSalida(val clave: String, val nombre: String, val descripcion: String) {
        CALIDAD("CALIDAD", "Calidad", "Salida directa a 384 kHz con audífonos o USB; el motor remuestrea con SoXr"),
        EFICIENTE("EFICIENTE", "Eficiente", "Siempre por el mezclador de Android en 16 bits y ahorro de energía; Android remuestrea. Menos batería");

        companion object {
            fun desdeClave(c: String?) = entries.firstOrNull { it.clave == c } ?: CALIDAD
        }
    }

    data class Plan(
        val ruta: Ruta,
        val directas: List<Int>,
        val mezcladorHz: Int?,
        val dispositivo: String?,
        val frecuenciaDirecta: FrecuenciaDirecta,
        val motivo: String,
        val calidadDirecta: CalidadDirecta = CalidadDirecta.ALTA,
        val perfil: PerfilSalida = PerfilSalida.CALIDAD,
        // Id de Android del dispositivo al que va MEDIA (Core solo reutiliza un flujo suyo)
        val dispositivoId: Int? = null
    ) {
        // Perfil eficiente: siempre el mezclador, aunque haya salida directa
        fun conPerfil(p: PerfilSalida): Plan = if (p == PerfilSalida.EFICIENTE)
            copy(ruta = Ruta.MEZCLADOR, directas = emptyList(), perfil = p,
                motivo = "Perfil eficiente: el mezclador de Android en 16 bits y ahorro de energía ($motivo)")
        else copy(perfil = p)

        // ¿Misma salida? (el dispositivo y el motivo son solo informativos: no obligan a reabrir).
        // La calidad de SoXR en la directa sí cuenta: se oye otro filtro.
        fun mismaSalidaQue(o: Plan?) = o != null && ruta == o.ruta && directas == o.directas &&
            mezcladorHz == o.mezcladorHz && frecuenciaDirecta == o.frecuenciaDirecta && perfil == o.perfil &&
            // Otro dispositivo (p. ej. se fueron los audífonos): se reabre en el actual
            dispositivoId == o.dispositivoId &&
            (ruta != Ruta.DIRECTA || calidadDirecta == o.calidadDirecta)

        // JSON de PlanSalida (motor/src/salida/plan.rs)
        fun aJson(): String = org.json.JSONObject().apply {
            put("ruta", ruta.name)
            put("frecuencia_directa", frecuenciaDirecta.clave)
            put("calidad_directa", calidadDirecta.clave)
            put("perfil", perfil.clave)
            put("dispositivo_id", dispositivoId ?: org.json.JSONObject.NULL)
            put("directas", org.json.JSONArray(directas))
            put("mezclador_hz", mezcladorHz ?: org.json.JSONObject.NULL)
            put("dispositivo", dispositivo ?: org.json.JSONObject.NULL)
        }.toString()
    }

    fun altasPcm32(perfiles: List<Perfil>?): List<Int> = perfiles.orEmpty()
        .filter { it.codificacion == PCM_32 }
        .flatMap { it.frecuencias }
        .filter { it > MAX_SIN_FLAG_DIRECT }
        .distinct().sorted()

    fun plan(
        perfiles: List<Perfil>?,
        mezcladorHz: Int?,
        tipoDispositivo: Int?,
        frecuenciaDirecta: FrecuenciaDirecta,
        nombreDispositivo: String? = null
    ): Plan {
        val altas = altasPcm32(perfiles)
        val admite = tipoDispositivo != null && tipoDispositivo in DISPOSITIVOS_DIRECTA
        return when {
            altas.isNotEmpty() && admite -> Plan(Ruta.DIRECTA, altas, mezcladorHz, nombreDispositivo, frecuenciaDirecta,
                "Perfil directo PCM 32 bits a ${altas.joinToString { textoKhz(it) }} en ${nombreDispositivo(tipoDispositivo)}")
            altas.isNotEmpty() -> Plan(Ruta.MEZCLADOR, emptyList(), mezcladorHz, nombreDispositivo, frecuenciaDirecta,
                "Hay perfil directo, pero la salida es ${nombreDispositivo(tipoDispositivo)}: solo con cable, línea o USB")
            else -> Plan(Ruta.MEZCLADOR, emptyList(), mezcladorHz, nombreDispositivo, frecuenciaDirecta,
                "Sin perfil directo PCM 32 bits a más de 192 kHz")
        }
    }

    fun textoPerfil(p: Perfil): String {
        val frecuencias = if (p.frecuencias.isEmpty()) "cualquier frecuencia" else p.frecuencias.joinToString { textoKhz(it) }
        val canales = p.mascarasCanales.map { m ->
            when (m) { 0x4 -> "mono"; 0xC -> "estéreo"; else -> "máscara 0x${Integer.toHexString(m)}" }
        }.distinct().ifEmpty { listOf("canales sin especificar") }.joinToString()
        return "$frecuencias · $canales"
    }
}

object DetectorSalida {
    // Lo que se leyó de Android (se vuelve a leer al cambiar de dispositivo)
    data class Deteccion(
        val sdk: Int,
        val dispositivo: JSONObject?,
        val tipoDispositivo: Int?,
        val perfiles: List<ReglaSalida.Perfil>?,
        val mezcladorPropiedadHz: Int?,
        val mezcladorSondeoHz: Int?,
        val framesPorBufer: Int?,
        val mezclaUsb: List<String>?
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
        val perfiles = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && am != null) {
            runCatching {
                am.getDirectProfilesForAttributes(atributos()).map { p ->
                    ReglaSalida.Perfil(p.format, p.sampleRates.toList(), p.channelMasks.toList())
                }
            }.getOrNull()
        } else null
        val mezclaUsb = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && am != null && dispositivo != null &&
            (dispositivo.type == AudioDeviceInfo.TYPE_USB_HEADSET || dispositivo.type == AudioDeviceInfo.TYPE_USB_DEVICE)
        ) {
            runCatching {
                am.getSupportedMixerAttributes(dispositivo).map { m ->
                    "${ContextoInforme.nombreCodificacion(m.format.encoding)} · ${textoKhz(m.format.sampleRate)}" +
                        if (m.mixerBehavior == android.media.AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT) " · bit-perfect" else ""
                }.distinct()
            }.getOrNull()
        } else null
        Deteccion(
            sdk = Build.VERSION.SDK_INT,
            dispositivo = dispositivo?.let { d ->
                JSONObject().put("id", d.id).put("tipo", ContextoInforme.tipoDispositivo(d.type))
                    .put("tipo_codigo", d.type).put("nombre", d.productName?.toString() ?: "")
                    .put("nombre_mostrado", ContextoInforme.nombreMostrado(d))
            },
            tipoDispositivo = dispositivo?.type,
            perfiles = perfiles,
            mezcladorPropiedadHz = mezclador.hz,
            mezcladorSondeoHz = MotorNepantla.sondearMezclador(),
            framesPorBufer = mezclador.framesPorBufer,
            mezclaUsb = mezclaUsb
        )
    }

    // El plan solo si la detección ya está en caché (no toca Android: seguro en el hilo principal)
    fun planEnCache(frecuenciaDirecta: ReglaSalida.FrecuenciaDirecta): ReglaSalida.Plan? =
        PropiedadesAudio.enCache<Deteccion>("deteccion")?.let { d ->
            ReglaSalida.plan(d.perfiles, d.mezcladorHz, d.tipoDispositivo, frecuenciaDirecta, nombreMostrado(d))
                .copy(calidadDirecta = AjustesAudio.calidadDirecta, dispositivoId = idDispositivo(d)).conPerfil(AjustesAudio.perfilSalida)
        }

    private fun idDispositivo(d: Deteccion): Int? = d.dispositivo?.takeIf { it.has("id") }?.optInt("id")

    // Nombre del dispositivo actual para la interfaz (null = no se sabe)
    fun nombreMostrado(d: Deteccion?): String? = d?.dispositivo?.textoONulo("nombre_mostrado")

    // Nombre en caché (no toca Android: seguro en el hilo principal)
    fun nombreEnCache(): String? = nombreMostrado(PropiedadesAudio.enCache<Deteccion>("deteccion"))

    // Plan para el motor con lo detectado (del caché: se vuelve a leer al cambiar de dispositivo).
    // Puede preguntar a Android y abrir un flujo de sondeo: llamar FUERA del hilo principal.
    fun plan(context: Context, frecuenciaDirecta: ReglaSalida.FrecuenciaDirecta): ReglaSalida.Plan {
        val d = detectar(context)
        return ReglaSalida.plan(d.perfiles, d.mezcladorHz, d.tipoDispositivo, frecuenciaDirecta, nombreMostrado(d))
            .copy(calidadDirecta = AjustesAudio.calidadDirecta, dispositivoId = idDispositivo(d)).conPerfil(AjustesAudio.perfilSalida)
    }

    fun aJson(d: Deteccion, p: ReglaSalida.Propuesta) = JSONObject().apply {
        put("sdk", d.sdk)
        put("dispositivo", d.dispositivo ?: JSONObject.NULL)
        put("perfiles_directos", d.perfiles?.let { lista ->
            JSONArray(lista.map { JSONObject().put("formato", ContextoInforme.nombreCodificacion(it.codificacion))
                .put("frecuencias", JSONArray(it.frecuencias)).put("mascaras_canales", JSONArray(it.mascarasCanales)) })
        } ?: JSONObject.NULL)
        put("mezclador_propiedad_hz", d.mezcladorPropiedadHz ?: JSONObject.NULL)
        put("mezclador_sondeo_hz", d.mezcladorSondeoHz ?: JSONObject.NULL)
        put("mezcla_usb", d.mezclaUsb?.let { JSONArray(it) } ?: JSONObject.NULL)
        put("propuesta", JSONObject().apply {
            put("ruta", p.ruta.name)
            put("frecuencia", p.frecuencia)
            put("formato", p.formato.name)
            put("rendimiento", p.rendimiento.name)
            put("volumen_en_core", p.volumenEnCore)
            put("motivos", JSONArray(p.motivos))
            put("advertencias", JSONArray(p.advertencias))
        })
    }
}
