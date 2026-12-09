package com.project.nepantla

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.CRC32

// ---------- Instrumentación de portadas (P0, SOLO compilaciones de depuración) ----------
//
// Mide lo que hace Caratulas sin cambiar su comportamiento: lecturas, decodificaciones,
// dimensiones reales, bytes, tiempos, aciertos y fallos de cada caché, lecturas
// duplicadas en curso y decodificaciones repetidas de la MISMA imagen (por su hash).
//
// Privacidad: solo números. El id de MediaStore (un número), tamaños, tiempos y un hash
// corto (CRC32) de los bytes de la imagen. Nunca títulos, nombres de archivo ni rutas.
//
// En las compilaciones optimizadas (rapida, release) BuildConfig.DEBUG es la constante
// false: todas las llamadas de Caratulas están dentro de `if (BuildConfig.DEBUG)` y el
// compilador las elimina. Salida: logcat con la etiqueta NepantlaPortadas.

object DiagnosticoPortadas {
    const val ETIQUETA = "NepantlaPortadas"
    private const val RESUMEN_CADA = 20

    // Por dónde se pidió la portada (método de Caratulas)
    const val VIA_CARGAR = "cargar"   // celdas, mini reproductor, cabeceras, tema (Palette/HCT), notificación
    const val VIA_MINI = "mini"       // 80 px: fondos desenfocados, tonos del reproductor
    const val VIA_GRANDE = "grande"   // 1440: portada del reproductor

    // Para pruebas: dónde se escriben las líneas (logcat en la app)
    internal var salida: (String) -> Unit = { linea -> runCatching { android.util.Log.i(ETIQUETA, linea) } }
    // Para pruebas: reloj y hilo principal
    internal var reloj: () -> Long = System::nanoTime
    internal var esHiloPrincipal: () -> Boolean = {
        runCatching { android.os.Looper.myLooper() == android.os.Looper.getMainLooper() && android.os.Looper.myLooper() != null }.getOrDefault(false)
    }

    // ----- Contadores -----
    private val aciertos = ConcurrentHashMap<String, AtomicLong>()   // "cargar:256", "mini", "grande"
    private val fallos = ConcurrentHashMap<String, AtomicLong>()
    private val consultasSinCaratula = ConcurrentHashMap<String, AtomicLong>()
    private val lecturas = AtomicLong()            // veces que se llamó a leer() (= fallos que llegan a leer)
    private val lecturasArchivo = AtomicLong()     // aperturas del archivo con MediaMetadataRetriever
    private val miniaturasSistema = AtomicLong()   // pedidos a ContentResolver.loadThumbnail (MediaProvider)
    private val decodificaciones = AtomicLong()    // bitmaps producidos (cualquier fuente)
    private val sinResultado = AtomicLong()        // leer() terminó sin imagen
    private val bytesDecodificados = AtomicLong()  // suma de allocationByteCount de lo producido
    private val duplicadasEnCurso = AtomicLong()   // misma petición ya en curso en otro hilo
    private val enHiloPrincipal = AtomicLong()     // debería ser siempre 0
    private val redundantesMismoContenido = AtomicLong() // misma imagen (hash) y mismo pedido ya decodificada antes
    private val enCurso = ConcurrentHashMap.newKeySet<String>()
    // hash de la imagen → ids de canción que la usan / pedidos (via:tamaño) ya decodificados
    private val idsPorHash = ConcurrentHashMap<String, MutableSet<Long>>()
    private val pedidosPorHash = ConcurrentHashMap<String, MutableSet<String>>()

    // Estado de las cachés en el momento del resumen (lo provee Caratulas)
    internal var estadoCaches: () -> String = { "" }

    // ---------- Aciertos y fallos ----------

    fun acierto(via: String, tamano: Int) = contar(aciertos, clave(via, tamano))
    fun fallo(via: String, tamano: Int) = contar(fallos, clave(via, tamano))
    fun consultaSinCaratula(via: String) = contar(consultasSinCaratula, via)

    private fun clave(via: String, tamano: Int) = if (via == VIA_CARGAR) "$via:$tamano" else via
    private fun contar(mapa: ConcurrentHashMap<String, AtomicLong>, clave: String) {
        mapa.getOrPut(clave) { AtomicLong() }.incrementAndGet()
    }

    // ---------- Una lectura (leer → miniatura del sistema o portada incrustada) ----------

    class Medicion internal constructor(val via: String, val id: Long, val pedido: Int, internal val t0: Long) {
        internal var duplicada = false
        var fuente = "ninguna"            // incrustada | miniatura | ninguna
        var original: String = "-"        // ancho x alto de la imagen incrustada (antes de reducir)
        var comprimidos: Int = 0          // bytes de la imagen incrustada (JPEG/PNG…)
        var muestra: Int = 0              // inSampleSize usado (0 = no aplica)
        var msArchivo: Long = 0           // MediaMetadataRetriever: abrir y extraer la imagen
        var msDecodificacion: Long = 0    // BitmapFactory
        var msMiniatura: Long = 0         // ContentResolver.loadThumbnail
        var hash: String? = null          // CRC32 de los bytes incrustados

        // Para medir tramos: devuelve los ms desde `desde`
        fun ms(desde: Long): Long = (DiagnosticoPortadas.reloj() - desde) / 1_000_000
        fun ahora(): Long = DiagnosticoPortadas.reloj()

        fun archivoLeido(bytes: ByteArray?) {
            DiagnosticoPortadas.lecturasArchivo.incrementAndGet()
            if (bytes != null) {
                comprimidos = bytes.size
                hash = CRC32().apply { update(bytes) }.value.toString(16).padStart(8, '0')
            }
        }

        fun miniaturaPedida() {
            DiagnosticoPortadas.miniaturasSistema.incrementAndGet()
        }
    }

    fun empezar(via: String, id: Long, pedido: Int): Medicion {
        lecturas.incrementAndGet()
        if (esHiloPrincipal()) enHiloPrincipal.incrementAndGet()
        val m = Medicion(via, id, pedido, reloj())
        if (!enCurso.add("$via:$id:$pedido")) {
            m.duplicada = true
            duplicadasEnCurso.incrementAndGet()
        }
        return m
    }

    // ancho, alto y bytes del bitmap producido (null si no hubo imagen)
    fun terminar(m: Medicion, ancho: Int?, alto: Int?, bytes: Int?) {
        if (!m.duplicada) enCurso.remove("${m.via}:${m.id}:${m.pedido}")
        val msTotal = m.ms(m.t0)
        var redundante = false
        if (ancho != null && alto != null && bytes != null) {
            decodificaciones.incrementAndGet()
            bytesDecodificados.addAndGet(bytes.toLong())
            m.hash?.let { h ->
                idsPorHash.getOrPut(h) { ConcurrentHashMap.newKeySet() }.add(m.id)
                if (!pedidosPorHash.getOrPut(h) { ConcurrentHashMap.newKeySet() }.add("${m.via}:${m.pedido}")) {
                    redundante = true
                    redundantesMismoContenido.incrementAndGet()
                }
            }
        } else {
            sinResultado.incrementAndGet()
        }
        salida(
            "LECTURA via=${m.via} id=${m.id} pedido=${m.pedido} fuente=${m.fuente} original=${m.original} " +
                "muestra=${m.muestra} resultado=${if (ancho != null) "${ancho}x$alto" else "-"} bytes=${bytes ?: 0} " +
                "comprimidos=${m.comprimidos} ms_total=$msTotal ms_archivo=${m.msArchivo} " +
                "ms_decodificacion=${m.msDecodificacion} ms_miniatura=${m.msMiniatura} " +
                "hash=${m.hash ?: "-"} redundante=${if (redundante) "si" else "no"} " +
                "duplicada_en_curso=${if (m.duplicada) "si" else "no"} hilo=${if (esHiloPrincipal()) "principal" else "fondo"}"
        )
        if (lecturas.get() % RESUMEN_CADA == 0L) resumen("cada_$RESUMEN_CADA")
    }

    // ---------- Resumen ----------

    fun resumen(motivo: String) {
        val compartidas = idsPorHash.values.count { it.size > 1 }
        val maxIds = idsPorHash.values.maxOfOrNull { it.size } ?: 0
        salida(
            "RESUMEN motivo=$motivo lecturas=${lecturas.get()} lecturas_archivo=${lecturasArchivo.get()} " +
                "miniaturas_sistema=${miniaturasSistema.get()} decodificaciones=${decodificaciones.get()} " +
                "sin_resultado=${sinResultado.get()} bytes_decodificados=${bytesDecodificados.get()} " +
                "aciertos=${texto(aciertos)} fallos=${texto(fallos)} consultas_sin_caratula=${texto(consultasSinCaratula)} " +
                "duplicadas_en_curso=${duplicadasEnCurso.get()} redundantes_mismo_contenido=${redundantesMismoContenido.get()} " +
                "imagenes_distintas=${idsPorHash.size} imagenes_compartidas=$compartidas max_canciones_por_imagen=$maxIds " +
                "en_hilo_principal=${enHiloPrincipal.get()} ${estadoCaches()}".trimEnd()
        )
    }

    private fun texto(mapa: Map<String, AtomicLong>): String =
        mapa.entries.sortedBy { it.key }.joinToString(",", "{", "}") { "${it.key}=${it.value.get()}" }

    // Para pruebas
    internal fun reiniciar() {
        listOf(aciertos, fallos, consultasSinCaratula).forEach { it.clear() }
        listOf(lecturas, lecturasArchivo, miniaturasSistema, decodificaciones, sinResultado, bytesDecodificados,
            duplicadasEnCurso, enHiloPrincipal, redundantesMismoContenido).forEach { it.set(0) }
        enCurso.clear(); idsPorHash.clear(); pedidosPorHash.clear()
    }
}
