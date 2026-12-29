package com.project.nepantla

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

// ---------- Radio por internet: las estaciones y el contrato con la pantalla ----------
//
// Las estaciones son de la persona: las agrega con su enlace o las busca (DirectorioRadio.kt), las edita y las borra. Trae unas
// integradas, que se borran igual. Quien las hace sonar es RadioNucleo.

data class Estacion(
    val id: String, val nombre: String, val genero: String, val color: Color, val enlace: String, val ejemplo: Boolean = false, val favorita: Boolean = false,
    // En español, para enseñarlo. Vacío: no se sabe
    val pais: String = ""
) {
    val detalle: String get() = listOfNotNull(genero.ifBlank { null }, pais.ifBlank { null }).joinToString(" · ").ifEmpty { "Radio" }
    val letra: String get() = nombre.take(1).uppercase()
}

enum class EstadoRadio(val texto: String) {
    DETENIDA("Detenida"), CONECTANDO("Conectando…"), EN_VIVO("● En vivo"), SIN_CONEXION("No se pudo conectar");

    // Con play puesto (el botón muestra «detener»)
    val activa: Boolean get() = this == CONECTANDO || this == EN_VIVO
}

// `estacion`: de cuál es el estado (null = de ninguna). `titulo`: el que manda la estación, si lo manda. `formato`: «MP3 · 128 kbps»,
// cuando se sabe. `motivo`: por qué no se pudo. `enPausa`: se detuvo desde la notificación o los audífonos, y ahí se puede seguir
data class RadioAhora(
    val estado: EstadoRadio = EstadoRadio.DETENIDA, val titulo: String? = null, val formato: String? = null,
    val estacion: Estacion? = null, val motivo: String? = null, val enPausa: Boolean = false
) {
    // «Está sonando»: solo en vivo y con título; si no, no se muestra
    val sonando: String? get() = titulo?.trim()?.takeIf { it.isNotEmpty() && estado == EstadoRadio.EN_VIVO }

    // Lo que se queda en el mini reproductor: la que suena, la detenida que se puede seguir y la que no se pudo. Quitarla es
    // `detener`
    val enMini: Boolean get() = estacion != null && (estado.activa || enPausa || estado == EstadoRadio.SIN_CONEXION)

    // Los dos renglones del mini: lo que suena y la estación; sin título, la estación y cómo va
    fun textosMini(e: Estacion): Pair<String, String> =
        sonando?.let { it to e.nombre } ?: (e.nombre to (motivo?.takeIf { estado == EstadoRadio.SIN_CONEXION } ?: estado.texto))

    // Lo que toca ver en la pantalla de `e`: si suena otra, esa está detenida
    fun de(e: Estacion): RadioAhora = if (estacion?.id == e.id) this else RadioAhora()
}

interface FuenteRadio {
    // false: no hay motor
    val disponible: Boolean
    val ahora: StateFlow<RadioAhora>
    fun escuchar(estacion: Estacion)

    // Se calla y se queda en el mini reproductor y en la notificación, para seguir
    fun pausar()

    // Se calla y se quita
    fun detener()
}

object Radio {
    val fuente: FuenteRadio = RadioNucleo

    // Música de México y de Japón (Andrew, 29 dic 2026), y tres de la radio pública suiza. De dónde sale cada enlace:
    //  - México: el Instituto Mexicano de la Radio, que es pública. Su página no los publica: son los de una lista de estaciones en GitHub
    //    (RicNav/RadioStationsMexico), así que son los primeros que hay que mirar si una deja de sonar
    //  - Shonan Beach FM: www.beachfm.co.jp/about/help. LISTEN.moe: su documentación para otras apps. Gensokyo Radio: stream.gensokyoradio.net,
    //    y sus preguntas frecuentes dejan oírla en otras apps
    //  - Suiza (SRG SSR), sin anuncios ni locución: www.broadcast.ch
    val EJEMPLOS = listOf(
        integrada("horizonte", "Horizonte 107.9", "Jazz", "México", 0xFF1F6F8B, "https://s2.mexside.net/8014/stream"),
        integrada("opus", "Opus 94.5", "Clásica", "México", 0xFF7A3B69, "https://s2.mexside.net/8016/stream"),
        integrada("reactor", "Reactor 105.7", "Rock", "México", 0xFFC0392B, "https://s2.mexside.net/8002/stream"),
        integrada("xeb", "La B Grande", "Mexicana", "México", 0xFF2E7D4F, "https://s2.mexside.net/8024/stream"),
        integrada("shonan", "Shonan Beach FM", "Jazz", "Japón", 0xFF2C7DA0, "https://shonanbeachfm.out.airtime.pro/shonanbeachfm_c"),
        integrada("listenmoe", "LISTEN.moe", "J-pop", "Japón", 0xFFE0476B, "https://listen.moe/fallback"),
        // Transmite desde Estados Unidos: lo japonés es la música
        integrada("gensokyo", "Gensokyo Radio", "Juegos japoneses", "", 0xFFB5761A, "https://stream.gensokyoradio.net/3"),
        Estacion("ejemplo-jazz", "Radio Swiss Jazz", "Jazz", Color(0xFF3A6BB0), "http://stream.srg-ssr.ch/srgssr/rsj/mp3/128", ejemplo = true, pais = "Suiza"),
        Estacion("ejemplo-clasica", "Radio Swiss Classic", "Clásica", Color(0xFF8A4FA3), "http://stream.srg-ssr.ch/srgssr/rsc_de/mp3/128", ejemplo = true, pais = "Suiza"),
        Estacion("ejemplo-pop", "Radio Swiss Pop", "Pop", Color(0xFFC4492F), "http://stream.srg-ssr.ch/srgssr/rsp/mp3/128", ejemplo = true, pais = "Suiza")
    )

    private fun integrada(id: String, nombre: String, genero: String, pais: String, color: Long, enlace: String) =
        Estacion("ejemplo-$id", nombre, genero, Color(color), enlace, ejemplo = true, pais = pais)

    var estaciones by mutableStateOf<List<Estacion>>(emptyList())
        private set
    private var contexto: Context? = null

    // Las integradas se ponen una sola vez: quien las borra no las vuelve a ver. Las que trae una versión nueva se agregan a las que ya había
    fun iniciar(context: Context) {
        if (contexto != null) return
        contexto = context.applicationContext
        val guardadas = preferencias()?.getString(CLAVE, null)
        val tenia = guardadas?.let(::estacionesDeTexto)
        val alDia = preferencias()?.getInt(CLAVE_INTEGRADAS, 0) == INTEGRADAS
        estaciones = if (tenia == null) EJEMPLOS else if (alDia) tenia else conIntegradas(tenia, EJEMPLOS)
        if (guardadas == null || !alDia) {
            guardar(estaciones)
            preferencias()?.edit()?.putInt(CLAVE_INTEGRADAS, INTEGRADAS)?.apply()
        }
        directorioAceptado = preferencias()?.getBoolean(CLAVE_DIRECTORIO, false) == true
        recientes = preferencias()?.getString(CLAVE_RECIENTES, null).orEmpty().split('\n').filter { it.isNotEmpty() }
    }

    // Ya leyó qué se manda al buscar en internet
    var directorioAceptado by mutableStateOf(false)
        private set

    fun aceptarDirectorio() {
        directorioAceptado = true
        preferencias()?.edit()?.putBoolean(CLAVE_DIRECTORIO, true)?.apply()
    }

    // Sus ids, de la última a la primera
    var recientes by mutableStateOf<List<String>>(emptyList())
        private set

    // La llama RadioNucleo cuando de verdad se oye
    fun anotarEscuchada(e: Estacion) {
        val nuevas = conReciente(recientes, e.id)
        if (nuevas == recientes || estaciones.none { it.id == e.id }) return
        recientes = nuevas
        preferencias()?.edit()?.putString(CLAVE_RECIENTES, nuevas.joinToString("\n"))?.apply()
    }

    fun alternarFavorita(e: Estacion) = guardar(estaciones.map { if (it.id == e.id) it.copy(favorita = !it.favorita) else it })

    // Nueva, o la misma con otros datos. Una de muestra editada ya es de la persona
    fun poner(e: Estacion) {
        guardar(if (estaciones.any { it.id == e.id }) estaciones.map { if (it.id == e.id) e else it } else estaciones + e)
        // Con otro enlace, lo que suena ya no es ella
        fuente.ahora.value.let { if (it.estado.activa && it.estacion?.id == e.id && it.estacion.enlace != e.enlace) fuente.escuchar(e) }
    }

    fun borrar(e: Estacion) {
        if (fuente.ahora.value.estacion?.id == e.id) fuente.detener()
        guardar(estaciones.filter { it.id != e.id })
    }

    private fun guardar(lista: List<Estacion>) {
        estaciones = lista
        preferencias()?.edit()?.putString(CLAVE, estacionesATexto(lista))?.apply()
    }

    private fun preferencias() = contexto?.getSharedPreferences("nepantla_radio", Context.MODE_PRIVATE)
    private const val CLAVE = "estaciones"
    private const val CLAVE_RECIENTES = "escuchadas"
    private const val CLAVE_DIRECTORIO = "directorio"
    // Sube al agregar integradas
    private const val CLAVE_INTEGRADAS = "integradas"
    private const val INTEGRADAS = 2
}

// Las de quien ya tenía la app, más las integradas que no conocía. Las tres suizas ya las vio: si no están, las borró
internal fun conIntegradas(tenia: List<Estacion>, integradas: List<Estacion>): List<Estacion> {
    val deAntes = setOf("ejemplo-jazz", "ejemplo-clasica", "ejemplo-pop")
    val suyas = tenia.map { e -> integradas.firstOrNull { it.id == e.id && e.ejemplo }?.copy(favorita = e.favorita) ?: e }
    return suyas + integradas.filter { i -> i.id !in deAntes && suyas.none { it.id == i.id || it.enlace == i.enlace } }
}

internal fun estacionesATexto(lista: List<Estacion>): String = JSONArray().apply {
    lista.forEach {
        put(JSONObject().put("id", it.id).put("nombre", it.nombre).put("genero", it.genero).put("color", it.color.toArgb())
            .put("enlace", it.enlace).put("ejemplo", it.ejemplo).put("favorita", it.favorita).put("pais", it.pais))
    }
}.toString()

// null = no se entiende nada de lo guardado. Una fila dañada se salta: las demás siguen
internal fun estacionesDeTexto(texto: String): List<Estacion>? = runCatching {
    val filas = JSONArray(texto)
    (0 until filas.length()).mapNotNull { i ->
        val f = filas.optJSONObject(i) ?: return@mapNotNull null
        val id = f.optString("id").ifEmpty { return@mapNotNull null }
        val enlace = enlaceDeRadio(f.optString("enlace")) ?: return@mapNotNull null
        Estacion(id, f.optString("nombre"), f.optString("genero"), Color(f.optInt("color", COLORES_RADIO[0].toArgb())), enlace, f.optBoolean("ejemplo"), f.optBoolean("favorita"), f.optString("pais"))
    }.distinctBy { it.id }
}.getOrNull()

private val COLORES_RADIO = listOf(0xFF5B8C3E, 0xFF3A6BB0, 0xFFC4492F, 0xFF8A4FA3, 0xFF1F8A83, 0xFFB5761A, 0xFFB03A6B, 0xFF4F5FA3).map { Color(it) }

// El color sale del nombre: la misma estación, el mismo color
internal fun colorDeEstacion(nombre: String): Color = COLORES_RADIO[nombre.trim().lowercase().hashCode().mod(COLORES_RADIO.size)]

// Lo que se escribió, como enlace; null si no lo es. Solo http y https: nada de archivos del teléfono. Sin «https://» se le pone
fun enlaceDeRadio(texto: String): String? {
    val t = texto.trim()
    if (t.isEmpty() || t.any { it.isWhitespace() }) return null
    val completo = if ("://" in t) t else "https://$t"
    val url = runCatching { java.net.URL(completo) }.getOrNull() ?: return null
    return completo.takeIf { url.protocol in setOf("http", "https") && !url.host.isNullOrEmpty() && ('.' in url.host || ':' in url.host) }
}

// Avisa una sola vez de un ajuste que cambió, cuando se queda quieto: mientras se arrastra un control cambia a cada momento
internal class CambioAsentado<T>(private var puesto: T) {
    private var visto = puesto

    fun revisar(ahora: T): Boolean {
        val asentado = ahora != puesto && ahora == visto
        visto = ahora
        if (asentado) puesto = ahora
        return asentado
    }
}

private const val RECIENTES_MAXIMO = 10

fun conReciente(recientes: List<String>, id: String): List<String> = (listOf(id) + (recientes - id)).take(RECIENTES_MAXIMO)

// En el orden del dial: primero las favoritas, y cada grupo como se agregó
fun enElDial(estaciones: List<Estacion>, genero: String?): List<Estacion> =
    estaciones.filter { genero == null || it.genero.trim().equals(genero, ignoreCase = true) }.sortedByDescending { it.favorita }

// Las estaciones que se buscan, por su nombre o su género, sin acentos. Primero las que empiezan así
fun buscarEstaciones(estaciones: List<Estacion>, consulta: String): List<Estacion> {
    val palabras = com.project.nepantla.busqueda.Normalizacion.palabras(com.project.nepantla.busqueda.Normalizacion.normalizar(consulta))
    if (palabras.isEmpty()) return emptyList()
    fun norm(t: String) = com.project.nepantla.busqueda.Normalizacion.normalizar(t)
    // Desde el inicio de una palabra: «pop» no saca «Populares» al buscar «lares»
    return estaciones.filter { e -> val en = " ${norm(e.nombre)} ${norm(e.genero)}"; palabras.all { " $it" in en } }
        .sortedByDescending { norm(it.nombre).startsWith(palabras.first()) }
}

// La de al lado; después de la última, la primera
fun estacionVecina(estaciones: List<Estacion>, actual: Estacion, paso: Int): Estacion {
    val i = estaciones.indexOfFirst { it.id == actual.id }
    return if (i < 0) actual else estaciones[(i + paso).mod(estaciones.size)]
}

// Los géneros de las estaciones, sin repetir por mayúsculas, en su orden
fun generosDe(estaciones: List<Estacion>): List<String> = estaciones.map { it.genero.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }
