package com.project.nepantla.sonda.pruebas

import org.json.JSONArray
import org.json.JSONObject

/**
 * Un track listado en la tabla de un hilo de audio_flinger.
 * [uid]: solo en el formato nuevo ("Client(pid/uid)"). [columnas]: valores crudos de la fila por
 * columna (id, tipo, activo, estado, flags, formato, mascara, tasa, streamType, usage, contenido).
 */
data class TrackDump(
    val sesion: Int,
    val cliente: Int?,
    val uid: Int? = null,
    val columnas: Map<String, String> = emptyMap(),
)

/** Una fila de "Global session refs": qué proceso (pid, uid, nombre) tiene cada sesión de audio. */
data class RefSesion(val sesion: Int, val pid: Int, val uid: Int, val nombre: String)

/** Hilo de salida de audio_flinger que atiende un stream: la ruta real, no la supuesta. */
data class HiloAudio(
    val nombre: String,
    /** MIXER, DIRECT, OFFLOAD, MMAP_PLAYBACK, DUPLICATING, SPATIALIZER, BIT_PERFECT… */
    val tipo: String,
    val ioHandle: Int?,
    val standby: Boolean?,
    val tasa: Int?,
    val formatoHal: String?,
    val canales: Int?,
    val framesHal: Int?,
    val dispositivos: String?,
    val flagsHal: List<String>,
    val tracks: List<TrackDump>,
    /** Cómo se encontró: "sesion", "pid" o "mmap_activo" (MMAP compartido, sin la sesión del cliente). */
    val coincidencia: String? = null,
    /** mixPort de la política que abrió este hilo (por su I/O handle en audio_policy), o null. */
    val mixPort: String? = null,
    /** Líneas del dump que corresponden a este hilo (van al ZIP). */
    val texto: String = "",
) {
    fun toJson() = JSONObject().apply {
        put("nombre", nombre)
        put("tipo", tipo)
        put("ioHandle", ioHandle ?: JSONObject.NULL)
        put("standby", standby ?: JSONObject.NULL)
        put("tasaHal", tasa ?: JSONObject.NULL)
        put("formatoHal", formatoHal ?: JSONObject.NULL)
        put("canales", canales ?: JSONObject.NULL)
        put("framesHal", framesHal ?: JSONObject.NULL)
        put("dispositivos", dispositivos ?: JSONObject.NULL)
        put("flagsHal", JSONArray(flagsHal))
        put("coincidencia", coincidencia ?: JSONObject.NULL)
        put("mixPort", mixPort ?: JSONObject.NULL)
    }
}

/**
 * Extrae los hilos de salida de "dumpsys media.audio_flinger" y encuentra el que atiende un
 * stream, por su sesión (o por el pid del cliente). No depende de Android: se prueba en la PC.
 */
/** Un output abierto según audio_policy: su I/O handle, el mixPort (IOProfile) y sus flags. */
data class OutputPolitica(val ioHandle: Int, val mixPort: String, val flags: List<String>)

/** Un perfil de salida tal como lo cargó audio_policy (flags que Android reconoció). */
data class PerfilPoliticaDump(val nombre: String, val flags: List<String>)

object ExtractorHilos {
    /** Separa, en la captura de cada prueba, el dump de audio_flinger de las líneas de audio_policy. */
    const val MARCA_POLITICA = "@@SONDA_AUDIO_POLICY@@"

    private val OUTPUT = Regex("""I/O handle: (\d+); IOProfile name:([^;]+);.*?(0x[0-9a-fA-F]+) \(([^)]*)\)""")
    private val PERFIL = Regex("""^\s*\d+\.\s+"([^"]+)";\s+(0x[0-9a-fA-F]+)\s+\(([^)]*)\)""")

    /**
     * Outputs abiertos en "dumpsys media.audio_policy":
     * "4. Port ID: 154; I/O handle: 333; IOProfile name:direct_pcm; Latency: 80; 0x0009 (…)".
     */
    fun outputsPolitica(texto: String): List<OutputPolitica> = texto.lines().mapNotNull { l ->
        OUTPUT.find(l)?.let { m ->
            OutputPolitica(m.groupValues[1].toInt(), m.groupValues[2].trim(), flags(m.groupValues[4]))
        }
    }

    /** Perfiles de salida cargados ('7. "dop"; 0x0001 (AUDIO_OUTPUT_FLAG_DIRECT)'): flags que Android reconoció. */
    fun perfilesPolitica(texto: String): List<PerfilPoliticaDump> = texto.lines().mapNotNull { l ->
        PERFIL.find(l)?.let { m -> PerfilPoliticaDump(m.groupValues[1], flags(m.groupValues[3])) }
    }

    private fun flags(texto: String) =
        texto.split('|').map { it.trim() }.filter { it.isNotEmpty() && !it.endsWith("_FLAG_NONE") }

    /**
     * Hilo de una captura de prueba (audio_flinger + [MARCA_POLITICA] + líneas de audio_policy),
     * con su mixPort si el I/O handle aparece en audio_policy.
     */
    fun buscarConMixPort(captura: String, sesion: Int?, pid: Int?): HiloAudio? {
        val flinger = captura.substringBefore(MARCA_POLITICA)
        val politica = captura.substringAfter(MARCA_POLITICA, "")
        val hilo = buscar(flinger, sesion, pid) ?: return null
        val mix = hilo.ioHandle?.let { io -> outputsPolitica(politica).firstOrNull { it.ioHandle == io } }
        return hilo.copy(mixPort = mix?.mixPort)
    }

    // "- Output thread …" son hilos ya cerrados ("Historical Thread Log"): marcan un límite y se ignoran
    private val CABECERA = Regex("""^(- )?(Output|Input) thread (0x[0-9a-fA-F]+), name (\S+), tid (\d+), type (\d+) \(([A-Z_]+)\)""")
    private val HISTORIAL = Regex("""^Historical Thread Log""")
    private val REF_SESION = Regex("""^\s*(\d+)\s+(\d+)\s+(\d+)\s+(\d+)\s+(\S+)\s*$""")

    /** Columnas de la tabla de tracks que se guardan (clave → cabecera; algunas cambian entre versiones). */
    private val COLUMNAS_TRACK = listOf(
        "tipo" to "Type", "id" to "Id", "activo" to "Active", "estado" to "S", "flags" to "Flags",
        "formato" to "Format", "mascara" to "Chn mask", "tasa" to "SRate", "streamType" to "ST",
        "usage" to """Usg(/Src)?""", "contenido" to "CT",
    )

    /** La tabla "Global session refs" del principio del dump (sesión, pid, uid y nombre del proceso). */
    fun sesionesGlobales(dump: String): List<RefSesion> {
        val lineas = dump.lines()
        val i = lineas.indexOfFirst { it.trim() == "Global session refs:" }
        if (i < 0) return emptyList()
        return lineas.drop(i + 2).asSequence()
            .map { REF_SESION.find(it) }
            .takeWhile { it != null }
            .map { m -> RefSesion(m!!.groupValues[1].toInt(), m.groupValues[3].toInt(), m.groupValues[4].toInt(), m.groupValues[5]) }
            .toList()
    }
    private val TASA = Regex("""^\s+Sample rate: (\d+) Hz""")
    private val FORMATO = Regex("""^\s+HAL format: 0x[0-9a-fA-F]+ \((\w+)\)""")
    private val CANALES = Regex("""^\s+Channel count: (\d+)""")
    private val FRAMES = Regex("""^\s+HAL frame count: (\d+)""")
    private val DISPOSITIVOS = Regex("""^\s+Output devices?: (.+)$""")
    private val FLAGS = Regex("""^\s+AudioStreamOut: \S+ flags (0x[0-9a-fA-F]+|0) \(([^)]*)\)""")
    private val IO = Regex("""^\s+I/O handle: (\d+)""")
    private val STANDBY = Regex("""^\s+Standby: (yes|no)""")

    /** Todos los hilos de salida del dump. */
    fun hilos(dump: String): List<HiloAudio> {
        val lineas = dump.lines()
        val limites = lineas.indices.filter { CABECERA.containsMatchIn(lineas[it]) || HISTORIAL.containsMatchIn(lineas[it]) }
        return limites.mapIndexedNotNull { n, inicio ->
            val m = CABECERA.find(lineas[inicio]) ?: return@mapIndexedNotNull null
            if (m.groupValues[1].isNotEmpty() || m.groupValues[2] != "Output") return@mapIndexedNotNull null
            val fin = if (n + 1 < limites.size) limites[n + 1] else lineas.size
            bloque(m.groupValues[4], m.groupValues[7], lineas.subList(inicio, fin))
        }
    }

    /**
     * El hilo que atiende el stream: primero por sesión, luego por pid del cliente. Si no aparece
     * y hay un hilo MMAP activo, se devuelve ese (en MMAP compartido el cliente es el servicio AAudio).
     */
    fun buscar(dump: String, sesion: Int?, pid: Int?): HiloAudio? {
        val todos = hilos(dump)
        if (sesion != null && sesion > 0) {
            todos.firstOrNull { h -> h.tracks.any { it.sesion == sesion } }?.let { return it.copy(coincidencia = "sesion") }
        }
        if (pid != null && pid > 0) {
            todos.firstOrNull { h -> h.tracks.any { it.cliente == pid } }?.let { return it.copy(coincidencia = "pid") }
        }
        return todos.firstOrNull { it.tipo.startsWith("MMAP") && it.standby == false }?.copy(coincidencia = "mmap_activo")
    }

    private fun bloque(nombre: String, tipo: String, lineas: List<String>): HiloAudio {
        fun <T> primero(r: Regex, f: (MatchResult) -> T): T? = lineas.firstNotNullOfOrNull { l -> r.find(l)?.let(f) }
        val flags = primero(FLAGS) { m ->
            m.groupValues[2].split('|').map { it.trim() }.filter { it.isNotEmpty() && it != "AUDIO_OUTPUT_FLAG_NONE" }
        }.orEmpty()
        return HiloAudio(
            nombre = nombre,
            tipo = tipo,
            ioHandle = primero(IO) { it.groupValues[1].toInt() },
            standby = primero(STANDBY) { it.groupValues[1] == "yes" },
            tasa = primero(TASA) { it.groupValues[1].toInt() },
            formatoHal = primero(FORMATO) { it.groupValues[1] },
            canales = primero(CANALES) { it.groupValues[1].toInt() },
            framesHal = primero(FRAMES) { it.groupValues[1].toInt() },
            dispositivos = primero(DISPOSITIVOS) { it.groupValues[1].trim() },
            flagsHal = flags,
            tracks = tracks(lineas),
            texto = lineas.joinToString("\n"),
        )
    }

    /**
     * Lee las tablas de tracks. Las columnas están alineadas a la derecha con su cabecera, así que
     * el valor de "Session" es la palabra de la fila que cae bajo esa cabecera. La tabla termina en
     * la primera fila donde eso no es un número (cadenas de efectos, "Local log", etc.).
     */
    fun tracks(lineas: List<String>): List<TrackDump> {
        val lista = mutableListOf<TrackDump>()
        var i = 0
        while (i < lineas.size) {
            val cab = lineas[i]
            val sesionCol = columna(cab, "Session")
            val clienteCol = columna(cab, """Client(\(pid/uid\))?""")
            // Las cabeceras muy indentadas son del "Local log" (tracks que ya se quitaron)
            val sangria = cab.length - cab.trimStart().length
            if (sesionCol == null || clienteCol == null || sangria > 8 || !cab.first().isWhitespace()) { i++; continue }
            val conUid = cab.contains("Client(pid/uid)")
            val otras = COLUMNAS_TRACK.mapNotNull { (clave, cabecera) -> columna(cab, cabecera)?.let { clave to it } }
            var j = i + 1
            while (j < lineas.size) {
                val fila = lineas[j]
                val sesion = valorEn(fila, sesionCol)?.toIntOrNull() ?: break
                // "1594/   1041" (pid/uid) en versiones nuevas: el pid es el primer número y el uid el segundo
                val cliente = valoresEn(fila, clienteCol)
                val pid = cliente.firstOrNull()?.takeWhile { it.isDigit() }?.toIntOrNull()
                val uid = if (conUid) cliente.getOrNull(1)?.toIntOrNull() else null
                val columnas = otras.mapNotNull { (clave, rango) -> valorEn(fila, rango)?.let { clave to it } }.toMap()
                lista += TrackDump(sesion, pid, uid, columnas)
                j++
            }
            i = j
        }
        return lista
    }

    /** Rango de caracteres de una palabra de la cabecera (palabra completa). */
    private fun columna(cabecera: String, palabra: String): IntRange? {
        val m = Regex("""(?<=\s|^)$palabra(?=\s|$)""").find(cabecera) ?: return null
        return m.range
    }

    /** La palabra de la fila que se cruza con el rango de la columna. */
    private fun valorEn(fila: String, col: IntRange): String? = valoresEn(fila, col).firstOrNull()

    /** Todas las palabras de la fila que se cruzan con el rango de la columna. */
    private fun valoresEn(fila: String, col: IntRange): List<String> =
        Regex("""\S+""").findAll(fila).filter { m -> m.range.first <= col.last && m.range.last >= col.first }
            .map { it.value }.toList()
}
