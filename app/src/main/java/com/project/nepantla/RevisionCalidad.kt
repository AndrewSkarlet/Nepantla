package com.project.nepantla

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.log10

// ---------- Revisión de calidad (Andrew, 28 dic 2026) ----------
//
// Lo que Core midió del espectro, y qué se le dice a quien la oye. Lo más importante es no acusar a una canción buena: solo se dice que
// puede venir de un MP3 si están las marcas que deja la compresión. Un corte en los agudos, solo, es una duda: también lo tienen
// las grabaciones viejas.

// Lo que dejan los códecs con pérdida aunque el archivo sea un FLAC. Los nombres vienen de Core y se guardan: no cambiarlos
enum class MarcasCompresion(val de: String?) {
    // Es un archivo con pérdida, va a más de 48 kHz, es muy corto o casi todo es silencio
    SIN_BUSCAR(null), NINGUNA(null), MP3("un MP3"), AAC("un AAC"), VORBIS("un Ogg")
}

data class CalidadMedida(
    val llegaHz: Int,               // lo más agudo que se oye
    val corteHz: Int?,              // dónde se acaban de golpe los agudos; null = no hay corte
    val marcas: MarcasCompresion,
    val bits: Int?,                 // null = no es audio entero (con pérdida, flotante o DSD)
    val bitsConMusica: Int?,
    val sumaMd5: Boolean?,          // null = no trae
    val frecuencia: Int, val canales: Int,
    val sinPerdida: Boolean,
    val tonos: List<Int>,           // dB, del grave al agudo. El i empieza en (i / cuántos)² de lo más agudo que cabe
    val momentos: List<List<Int>>   // dB de graves, voces y agudos, a lo largo de la canción
) {
    // Lo más agudo que cabe en el archivo
    val topeHz: Int get() = frecuencia / 2

    fun tonoHz(i: Int): Double = (i.toDouble() / tonos.size).let { it * it } * topeHz
}

// ---------- De Core a la base, y de vuelta ----------

private fun JSONArray.enteros(): List<Int> = (0 until length()).map { getInt(it) }

// Se midió y no hay nada que decir (silencio, o un formato que Core no lee). Vacío no: eso es «falta medir», y se repetiría cada vez
private const val SIN_CALIDAD = "-"

// Una línea con los datos, otra con el espectro y otra con los momentos
fun filaDeCalidad(j: JSONObject): String {
    val c = j.optJSONObject("calidad") ?: return SIN_CALIDAD
    fun de(o: JSONObject, clave: String) = if (o.isNull(clave)) "" else o.get(clave).toString()
    val momentos = c.getJSONArray("momentos")
    return listOf(
        listOf(
            de(c, "llega_hz"), de(c, "corte_hz"), de(c, "marcas"), de(j, "bits"), de(j, "bits_con_musica"), de(j, "suma_md5"),
            de(j, "frecuencia"), de(j, "canales"), de(j, "sin_perdida")
        ).joinToString(";"),
        c.getJSONArray("tonos").enteros().joinToString(","),
        (0 until momentos.length()).joinToString("|") { momentos.getJSONArray(it).enteros().joinToString(",") }
    ).joinToString("\n")
}

fun leerCalidad(texto: String?): CalidadMedida? = runCatching {
    val (datos, tonos, momentos) = texto!!.split('\n')
    val d = datos.split(';')
    CalidadMedida(
        d[0].toInt(), d[1].toIntOrNull(), MarcasCompresion.valueOf(d[2]), d[3].toIntOrNull(), d[4].toIntOrNull(), d[5].toBooleanStrictOrNull(),
        d[6].toInt(), d[7].toInt(), d[8].toBooleanStrict(),
        tonos.split(',').map { it.toInt() }, momentos.split('|').map { m -> m.split(',').map { it.toInt() } }
    )
}.getOrNull()

// ---------- El veredicto ----------

// BIEN; AVISO = algo no cuadra o no está claro; MAL = está dañada
enum class Animo { BIEN, AVISO, MAL }

data class Veredicto(val animo: Animo, val titulo: String, val texto: String)

// Un corte más arriba es el filtro normal de muchas grabaciones y de muchos conversores
private const val CORTE_SOSPECHOSO_HZ = 19_000
// Lo más agudo que cabe a 48 kHz, con un poco de margen
private const val TOPE_DE_48_KHZ = 24_100

private val CalidadMedida.agrandada: Boolean get() = bits != null && frecuencia > 48_000 && corteHz != null && corteHz <= TOPE_DE_48_KHZ
private val CalidadMedida.bitsRellenados: Boolean get() = bits != null && bitsConMusica != null && bits > 16 && bitsConMusica <= 16
private val CalidadMedida.corteDudoso: Boolean get() = sinPerdida && frecuencia in 44_100..48_000 && corteHz != null && corteHz <= CORTE_SOSPECHOSO_HZ

// «16 kHz», «21.3 kHz»
fun textoKhzCorto(hz: Int): String = String.format(Locale.US, "%.1f", hz / 1000.0).removeSuffix(".0") + " kHz"

// `formato`: «FLAC». Lo primero que no cuadre es lo que se dice
fun veredicto(c: CalidadMedida, revision: RevisionArchivo?, formato: String?): Veredicto {
    val archivo = formato?.let { "El archivo es $it" } ?: "El archivo es sin pérdida"
    return when {
        revision?.estado == EstadoArchivo.DANADO -> Veredicto(Animo.MAL, "Está dañada", (revision.motivo?.texto ?: "Algo del archivo no se pudo leer") + ".")
        !c.sinPerdida -> Veredicto(Animo.BIEN, "Sin daños", "Es un formato con pérdida: le quitaron detalles para que pese menos. Es normal.")
        c.marcas.de != null -> Veredicto(Animo.AVISO, "Puede venir de ${c.marcas.de}", "$archivo, pero tiene las marcas que deja la compresión.")
        c.bitsRellenados -> Veredicto(Animo.AVISO, "Son ${c.bitsConMusica} bits, no ${c.bits}", "El archivo dice ${c.bits}, pero los demás van vacíos. No suena peor; solo pesa más.")
        c.agrandada -> Veredicto(Animo.AVISO, "Puede estar agrandada", "Es de ${textoKhz(c.frecuencia)}, pero arriba de ${textoKhzCorto(c.corteHz!!)} no hay nada.")
        c.corteDudoso -> Veredicto(Animo.AVISO, "No es seguro", "Los agudos se cortan en ${textoKhzCorto(c.corteHz!!)}, pero no hay marcas de compresión.")
        c.frecuencia > 48_000 && c.llegaHz > TOPE_DE_48_KHZ -> Veredicto(Animo.BIEN, "Todo bien", "Sin daños, y con sonido más arriba de lo que cabe en un CD.")
        c.marcas == MarcasCompresion.SIN_BUSCAR -> Veredicto(Animo.BIEN, "Sin daños", "No encontré nada raro. Las marcas de un MP3 no se pudieron buscar.")
        else -> Veredicto(Animo.BIEN, "Todo bien", "Sin daños y sin señales de venir de un MP3.")
    }
}

// ---------- Cómo la revisé ----------

data class PuntoRevisado(val animo: Animo, val titulo: String, val texto: String, val dato: String, val valor: String)

fun puntosRevisados(c: CalidadMedida, revision: RevisionArchivo?): List<PuntoRevisado> = listOfNotNull(
    if (revision?.estado == EstadoArchivo.DANADO) PuntoRevisado(
        Animo.MAL, "Está dañada", revision.detalles.firstOrNull()?.let { "$it." } ?: "Algo del archivo no se pudo leer.",
        "Suma MD5", when (c.sumaMd5) { true -> "Coincide"; false -> "No coincide"; null -> "Sin comprobar" }
    ) else PuntoRevisado(
        Animo.BIEN, "No está dañada",
        if (c.sumaMd5 == true) "El audio es el mismo que se guardó en el archivo." else "Se leyó completa y sin errores. No trae una suma para comprobar más.",
        "Suma MD5", if (c.sumaMd5 == true) "Coincide" else "No trae"
    ),
    if (c.bits == null || c.bitsConMusica == null) null else PuntoRevisado(
        if (c.bitsRellenados) Animo.AVISO else Animo.BIEN,
        if (c.bitsRellenados) "Tiene bits vacíos" else if (c.bitsConMusica < c.bits) "Usa ${c.bitsConMusica} de sus ${c.bits} bits" else "Usa todos sus bits",
        when {
            c.bitsRellenados -> "Se guardó en ${c.bits} bits, pero solo ${c.bitsConMusica} llevan música."
            c.bitsConMusica < c.bits -> "Los demás van vacíos. No es señal de nada malo."
            c.bits > 16 -> "Los ${c.bits} llevan música; no son 16 rellenados."
            else -> "Los ${c.bits} llevan música."
        },
        "Bits con música", "${c.bitsConMusica} de ${c.bits}"
    ),
    run {
        val valor = "${textoKhzCorto(c.corteHz ?: c.llegaHz).removeSuffix(" kHz")} de ${c.topeHz / 1000} kHz"
        val (animo, titulo, texto) = when {
            !c.sinPerdida && c.corteHz != null -> Triple(Animo.BIEN, "Se corta en seco", "Los formatos con pérdida quitan lo más agudo, que casi no se oye.")
            c.agrandada -> Triple(Animo.AVISO, "Se corta en seco", "Arriba de ${textoKhzCorto(c.corteHz!!)} no hay nada. Puede ser un archivo de 44.1 o 48 kHz convertido, o una grabación hecha así.")
            c.corteHz != null && (c.corteDudoso || c.marcas.de != null) ->
                Triple(Animo.AVISO, "Se corta en seco", "Arriba de ${textoKhzCorto(c.corteHz)} no hay nada. Los MP3 suelen quedar así, pero también algunas grabaciones viejas.")
            c.corteHz != null -> Triple(Animo.BIEN, "Llega casi hasta arriba", "Se corta en ${textoKhzCorto(c.corteHz)}, como muchas grabaciones buenas.")
            c.llegaHz >= c.topeHz * 0.9 -> Triple(Animo.BIEN, "Llega hasta arriba", "No hay un corte seco en los agudos.")
            else -> Triple(Animo.BIEN, "Baja poco a poco", "No hay un corte seco. La música casi no tiene agudos más altos.")
        }
        PuntoRevisado(animo, titulo, texto, "Sonido más agudo", valor)
    },
    when {
        !c.sinPerdida -> null
        c.marcas.de != null -> PuntoRevisado(Animo.AVISO, "Hay marcas de compresión", "Se parecen a las que deja ${c.marcas.de}.", "Marcas de compresión", "Encontradas")
        c.marcas == MarcasCompresion.SIN_BUSCAR -> PuntoRevisado(
            Animo.BIEN, "No busqué marcas de MP3", if (c.frecuencia > 48_000) "Solo se pueden buscar hasta 48 kHz." else "Es muy corta, o casi todo es silencio.",
            "Marcas de compresión", "Sin buscar"
        )
        else -> PuntoRevisado(
            Animo.BIEN, "No parece venir de un MP3", "No encontré las marcas que dejan MP3, AAC u Ogg. Opus casi no deja, así que no se puede descartar.",
            "Marcas de compresión", "Ninguna"
        )
    }
)

fun aclaracionDeRevision(v: Veredicto): String =
    if (v.animo == Animo.AVISO) "Es una sospecha, no una prueba. Tu archivo no se toca." else "Ningún análisis puede asegurar cómo era la grabación original."

// ---------- Medidas ----------

private fun menos(texto: String) = texto.replace('-', '−')
private fun decibeles(lineal: Double): String? = lineal.takeIf { it > 0 }?.let { menos(String.format(Locale.US, "%.1f", 20 * log10(it)).let { t -> if (t == "-0.0") "0.0" else t }) }

fun volumenEnPalabras(lufs: Double): String = when {
    lufs > -11 -> "Volumen: fuerte"
    lufs > -17 -> "Volumen: medio"
    else -> "Volumen: suave"
}

// De dos en dos, como en Detalles
fun medidasDeCalidad(c: CalidadMedida, s: SonoridadMedida?, rangoDb: Double?, recortadas: Long?, danada: Boolean): List<List<DatoDeCancion>> = listOf(
    listOf(
        dato(s?.lufs?.let(::volumenEnPalabras).orEmpty(), s?.lufs?.let { menos(String.format(Locale.US, "%.1f LUFS", it)) }),
        dato("Rango dinámico", rangoDb?.let { String.format(Locale.US, "%.1f dB", it) })
    ),
    listOf(
        dato("Pico real", s?.picoReal?.let(::decibeles)?.let { "$it dBTP" }),
        dato("Recorte", recortadas?.let { if (it == 0L) "Nada" else if (it == 1L) "1 muestra" else String.format(Locale.US, "%,d muestras", it).replace(',', ' ') })
    ),
    listOf(
        dato("Pico más alto", s?.picoMuestra?.let(::decibeles)?.let { "$it dB" }),
        dato("Cambio de volumen", s?.rangoLu?.let { String.format(Locale.US, "%.1f LU", it) })
    ),
    listOf(
        dato("Bits con música", if (c.bits != null && c.bitsConMusica != null) "${c.bitsConMusica} de ${c.bits}" else null),
        dato("Canales", when (c.canales) { 1 -> "Mono"; 2 -> "Estéreo"; else -> "${c.canales} canales" })
    ),
    listOf(dato("Archivo", if (danada) "Dañado" else "Intacto"))
).map { it.filterNotNull() }.filter { it.isNotEmpty() }

// ---------- Las gráficas ----------

// Desde lo más fuerte de la canción hasta donde ya no se oye
private const val ALTO_TONOS_DB = 90.0
private const val ALTO_MOMENTOS_DB = 45.0

// Alto de cada barra, de 0 a 1. 0 = ahí no hay nada: se dibuja un punto
fun barrasDeTonos(c: CalidadMedida): List<Float> {
    val mas = c.tonos.maxOrNull() ?: return emptyList()
    val fin = c.corteHz ?: c.llegaHz
    return c.tonos.mapIndexed { i, v -> if (c.tonoHz(i) >= fin) 0f else (1 - (mas - v) / ALTO_TONOS_DB).coerceIn(0.04, 1.0).toFloat() }
}

// En qué parte del ancho queda una frecuencia, de 0 a 1
fun lugarDeTono(c: CalidadMedida, hz: Int): Float = kotlin.math.sqrt(hz.toDouble() / c.topeHz).coerceIn(0.0, 1.0).toFloat()

// Cuánto ocupa cada capa (graves, voces y agudos) en cada momento. Juntas llegan a 1 en lo más lleno
fun capasDeMomentos(c: CalidadMedida): List<List<Float>> {
    val mas = c.momentos.maxOfOrNull { it.max() } ?: return emptyList()
    val altos = c.momentos.map { m -> m.map { (1 - (mas - it) / ALTO_MOMENTOS_DB).coerceIn(0.0, 1.0) } }
    val lleno = altos.maxOf { it.sum() }.coerceAtLeast(0.01)
    return altos.map { m -> m.map { (it / lleno).toFloat() } }
}

// ---------- El reporte para compartir ----------

fun textoDelReporte(titulo: String, artista: String, calidad: String, v: Veredicto, puntos: List<PuntoRevisado>, medidas: List<List<DatoDeCancion>>): String = buildString {
    appendLine("$titulo — $artista")
    if (calidad.isNotBlank()) appendLine(calidad)
    appendLine().appendLine("${v.titulo}. ${v.texto}").appendLine()
    puntos.forEach { appendLine("${it.dato}: ${it.valor}") }
    medidas.flatten().filter { m -> puntos.none { it.dato == m.que } }.forEach { appendLine("${it.que}: ${it.valor}") }
    appendLine().append(aclaracionDeRevision(v)).append(" Revisado con Nepantla.")
}
