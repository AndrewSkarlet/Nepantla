package com.project.nepantla.sonda.informe

/** Nombres legibles de constantes de Android (con valores literales: no dependen del API del teléfono). */
object Nombres {
    private val TIPOS_DISPOSITIVO = mapOf(
        0 to "UNKNOWN", 1 to "BUILTIN_EARPIECE", 2 to "BUILTIN_SPEAKER", 3 to "WIRED_HEADSET",
        4 to "WIRED_HEADPHONES", 5 to "LINE_ANALOG", 6 to "LINE_DIGITAL", 7 to "BLUETOOTH_SCO",
        8 to "BLUETOOTH_A2DP", 9 to "HDMI", 10 to "HDMI_ARC", 11 to "USB_DEVICE", 12 to "USB_ACCESSORY",
        13 to "DOCK", 14 to "FM", 15 to "BUILTIN_MIC", 16 to "FM_TUNER", 17 to "TV_TUNER", 18 to "TELEPHONY",
        19 to "AUX_LINE", 20 to "IP", 21 to "BUS", 22 to "USB_HEADSET", 23 to "HEARING_AID",
        24 to "BUILTIN_SPEAKER_SAFE", 25 to "REMOTE_SUBMIX", 26 to "BLE_HEADSET", 27 to "BLE_SPEAKER",
        28 to "ECHO_REFERENCE", 29 to "HDMI_EARC", 30 to "BLE_BROADCAST", 31 to "DOCK_ANALOG",
        32 to "MULTICHANNEL_GROUP",
    )

    private val CODIFICACIONES = mapOf(
        1 to "DEFAULT", 2 to "PCM_16BIT", 3 to "PCM_8BIT", 4 to "PCM_FLOAT", 5 to "AC3", 6 to "E_AC3",
        7 to "DTS", 8 to "DTS_HD", 9 to "MP3", 10 to "AAC_LC", 11 to "AAC_HE_V1", 12 to "AAC_HE_V2",
        13 to "IEC61937", 14 to "DOLBY_TRUEHD", 15 to "AAC_ELD", 16 to "AAC_XHE", 17 to "AC4",
        18 to "E_AC3_JOC", 19 to "DOLBY_MAT", 20 to "OPUS", 21 to "PCM_24BIT_PACKED", 22 to "PCM_32BIT",
        23 to "MPEGH_BL_L3", 24 to "MPEGH_BL_L4", 25 to "MPEGH_LC_L3", 26 to "MPEGH_LC_L4",
        27 to "DTS_UHD_P1", 28 to "DRA", 29 to "DTS_HD_MA", 30 to "DTS_UHD_P2", 31 to "DSD",
    )

    fun tipoDispositivo(tipo: Int): String = TIPOS_DISPOSITIVO[tipo] ?: "TIPO_$tipo"
    fun codificacion(cod: Int): String = CODIFICACIONES[cod] ?: "ENCODING_$cod"

    /** Máscara de canales de salida de Java (AudioFormat.CHANNEL_OUT_*). */
    fun mascaraCanal(m: Int): String = when (m) {
        0x4 -> "MONO"
        0xC -> "STEREO"
        0xCC -> "QUAD"
        0xFC -> "5POINT1"
        0x3FC -> "7POINT1"
        else -> "0x" + Integer.toHexString(m)
    }

    // AAudio (aaudio/AAudio.h)
    fun formatoAAudio(f: Int): String = when (f) {
        -1 -> "INVALID"; 0 -> "UNSPECIFIED"; 1 -> "I16"; 2 -> "FLOAT"; 3 -> "I24_PACKED"; 4 -> "I32"
        5 -> "IEC61937"; else -> "FORMATO_$f"
    }

    fun sharingAAudio(s: Int): String = when (s) { 0 -> "EXCLUSIVE"; 1 -> "SHARED"; else -> "SHARING_$s" }

    fun performanceAAudio(p: Int): String = when (p) {
        10 -> "NONE"; 11 -> "POWER_SAVING"; 12 -> "LOW_LATENCY"; else -> "PERFORMANCE_$p"
    }

    // AudioManager.getDirectPlaybackSupport (API 33)
    fun banderasDirectas(valor: Int): List<String> = buildList {
        if (valor and 0x1 != 0) add("OFFLOAD")
        if (valor and 0x2 != 0) add("OFFLOAD_GAPLESS")
        if (valor and 0x4 != 0) add("BITSTREAM")
    }
}
