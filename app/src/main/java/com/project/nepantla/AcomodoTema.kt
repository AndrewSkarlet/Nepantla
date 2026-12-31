package com.project.nepantla

// ---------- El acomodo de las pantallas en un tema (.neptema) ----------
//
// Un tema arma una pantalla escribiendo sus piezas: los espacios las separan en un renglón, y las comas separan los renglones. Lo que no se
// escribe no sale. Son nombres de una lista, no código: la app sabe dibujar cada pieza, y un tema no puede inventar otra ni cambiar lo que
// hace. Aquí va lo que no toca Android (AcomodoTemaTest); quien las dibuja, en PiezasReproductor.kt, MiniReproductor.kt,
// PantallaInicio.kt y BarraDePestanas.kt. El formato, en docs/FORMATO_NEPTEMA.md.

internal const val MAXIMO_RENGLONES = 9
internal const val MAXIMO_PIEZAS = 7
private const val NINGUNO = "ninguno"

// `medida`: entre qué números puede ir su paréntesis, en dp; null = no lleva. `ancha`: ocupa lo que sobre del renglón
interface PiezaTema : OpcionTema {
    val medida: IntRange? get() = null
    val ancha: Boolean get() = false
    val repetible: Boolean get() = false
}

data class PiezaPuesta<P>(val pieza: P, val medida: Int? = null)
typealias Renglones<P> = List<List<PiezaPuesta<P>>>

private val DE_BOTON = 40..96
private val DE_TEXTO = 12..40

enum class PiezaReproductor(
    override val clave: String, override val titulo: String, override val medida: IntRange? = null, override val ancha: Boolean = false, override val repetible: Boolean = false
) : PiezaTema {
    TITULOS("titulos", "Título y artista", DE_TEXTO, ancha = true),
    TITULO("titulo", "Título", DE_TEXTO, ancha = true),
    ARTISTA("artista", "Artista", DE_TEXTO, ancha = true),
    ALBUM("album", "Álbum", DE_TEXTO, ancha = true),
    CONTEXTO("contexto", "Reproduciendo ahora", ancha = true),
    BARRA("barra", "Barra de avance", ancha = true),
    TRANSCURRIDO("transcurrido", "Tiempo que lleva"),
    DURACION("duracion", "Cuánto dura"),
    RESTANTE("restante", "Tiempo que falta"),
    CALIDAD("calidad", "Calidad y salida"),
    INSIGNIA("insignia", "Insignia de calidad"),
    VOLUMEN("volumen", "Volumen", ancha = true),
    ANTERIOR("anterior", "Anterior", DE_BOTON),
    REPRODUCIR("reproducir", "Reproducir", DE_BOTON),
    SIGUIENTE("siguiente", "Siguiente", DE_BOTON),
    ALEATORIO("aleatorio", "Aleatorio", DE_BOTON),
    REPETIR("repetir", "Repetir", DE_BOTON),
    FAVORITA("favorita", "Favorita", DE_BOTON),
    LETRA("letra", "Letra", DE_BOTON),
    FILA("fila", "Fila", DE_BOTON),
    SALIDA("salida", "Dónde suena", DE_BOTON),
    AGREGAR("agregar", "Agregar a una lista", DE_BOTON),
    COMPARTIR("compartir", "Compartir", DE_BOTON),
    TEMPORIZADOR("temporizador", "Temporizador", DE_BOTON),
    ECUALIZADOR("ecualizador", "Ecualizador", DE_BOTON),
    VELOCIDAD("velocidad", "Velocidad y tono", DE_BOTON),
    VISUALIZADOR("visualizador", "Visualizador", DE_BOTON),
    DETALLES("detalles", "Detalles", DE_BOTON),
    MAS("mas", "Más opciones", DE_BOTON),
    CERRAR("cerrar", "Cerrar", DE_BOTON),
    ESPACIO("espacio", "Espacio que empuja", ancha = true, repetible = true),
    HUECO("hueco", "Hueco", 0..80, repetible = true)
}

enum class PiezaMini(override val clave: String, override val titulo: String, override val ancha: Boolean = false, override val repetible: Boolean = false) : PiezaTema {
    PORTADA("portada", "Portada"), TEXTOS("textos", "Título y artista", ancha = true), ANTERIOR("anterior", "Anterior"), REPRODUCIR("reproducir", "Reproducir"),
    SIGUIENTE("siguiente", "Siguiente"), FAVORITA("favorita", "Favorita"), SALIDA("salida", "Dónde suena"),
    AGREGAR("agregar", "Agregar a una lista"), ESPACIO("espacio", "Espacio que empuja", ancha = true, repetible = true)
}

// `BUSCAR` no es una pestaña de la app: abre la búsqueda de Biblioteca
enum class PiezaNavegacion(override val clave: String, override val titulo: String, val pestana: Pestana?) : PiezaTema {
    INICIO("inicio", "Inicio", Pestana.INICIO), BIBLIOTECA("biblioteca", "Biblioteca", Pestana.BIBLIOTECA), SONIDO("sonido", "Sonido", Pestana.SONIDO),
    RADIO("radio", "Radio", Pestana.RADIO), AJUSTES("ajustes", "Ajustes", Pestana.AJUSTES), BUSCAR("buscar", "Buscar", null)
}

enum class PiezaEncabezado(override val clave: String, override val titulo: String, override val ancha: Boolean = false, override val repetible: Boolean = false) : PiezaTema {
    PERFIL("perfil", "Tu foto"), SALUDO("saludo", "Saludo", ancha = true), AJOLOTE("ajolote", "Ajolote"), JUNTOS("juntos", "Juntos"), BUSCAR("buscar", "Buscar"),
    AJUSTES("ajustes", "Ajustes"), ESPACIO("espacio", "Espacio que empuja", ancha = true, repetible = true)
}

enum class SeccionDeInicio(override val clave: String, override val titulo: String) : PiezaTema {
    ENCABEZADO("encabezado", "Lo de arriba"), ACCESOS("accesos", "Accesos"), MEZCLAS("mezclas", "Mezclas"), HECHAS("hechas", "Hechas para ti"),
    AUDIOLIBROS("audiolibros", "Audiolibros"), VUELVE("vuelve", "Vuelve a escuchar"), NUEVAS("nuevas", "Recién agregadas")
}

enum class BotonDeAviso(override val clave: String, override val titulo: String) : PiezaTema {
    ANTERIOR("anterior", "Anterior"), REPRODUCIR("reproducir", "Reproducir"), SIGUIENTE("siguiente", "Siguiente"),
    FAVORITA("favorita", "Favorita"), ALEATORIO("aleatorio", "Aleatorio"), REPETIR("repetir", "Repetir"), CERRAR("cerrar", "Cerrar")
}

enum class SaludoTema(override val clave: String, override val titulo: String) : OpcionTema { HORA("hora", "Según la hora"), NOMBRE("nombre", "El nombre de la pestaña") }
enum class TitulosInicioTema(override val clave: String, override val titulo: String) : OpcionTema { CHICOS("chicos", "Chicos"), GRANDES("grandes", "Grandes") }
enum class MezclasTema(override val clave: String, override val titulo: String) : OpcionTema { CARRUSEL("carrusel", "Carrusel"), TARJETAS("tarjetas", "Tarjetas") }
enum class SeccionesTema(override val clave: String, override val titulo: String) : OpcionTema { BARRA("barra", "Barra"), FICHAS("fichas", "Fichas"), TEXTO("texto", "Texto") }
enum class FondoBarraTema(override val clave: String, override val titulo: String) : OpcionTema { VIDRIO("vidrio", "Vidrio"), LISO("liso", "Liso") }
enum class FondoMiniTema(override val clave: String, override val titulo: String) : OpcionTema { VIDRIO("vidrio", "Vidrio"), PORTADA("portada", "Portada"), LISO("liso", "Liso") }

// null en cualquiera: como en Nepantla Expresive. Vacío: el tema no quiere ninguna
data class InicioTema(
    val encabezado: List<PiezaEncabezado>? = null, val secciones: List<SeccionDeInicio>? = null, val saludo: SaludoTema? = null,
    val titulos: TitulosInicioTema? = null, val portadas: Int? = null, val mezclas: MezclasTema? = null
)
data class BibliotecaTema(
    val secciones: SeccionesTema? = null, val filas: FilasAlbumTema? = null, val portada: Int? = null, val esquinasPortada: Int? = null, val boton: Boolean? = null
)
data class NotificacionTema(val botones: List<BotonDeAviso>? = null, val tinte: Int? = null)

val PORTADAS_INICIO_TEMA = 96..200
val PORTADAS_FILA_TEMA = 40..64
val PORTADAS_MINI_TEMA = 32..64
val TINTES_TEMA = 0..60
val MARGENES_TEMA = 12..36
val ESQUINAS_PORTADA_TEMA = 0..48

// ---------- Leer y escribir ----------

private val PIEZA = Regex("""([a-z-]{1,24})(?:\((\d{1,3})\))?""")

// `saltar`: recibe cada pieza que no se conoce, se repite o ya no cabe; las demás se quedan. null = no quedó ninguna, y no decía «ninguno»
internal inline fun <reified P> leerRenglones(valor: String, noinline saltar: (String) -> Unit): Renglones<P>? where P : Enum<P>, P : PiezaTema =
    leerRenglones(valor, enumValues<P>().associateBy { it.clave }, saltar)

internal fun <P : PiezaTema> leerRenglones(valor: String, todas: Map<String, P>, saltar: (String) -> Unit): Renglones<P>? {
    val texto = sinAcentos(valor)
    if (texto == NINGUNO) return emptyList()
    val puestas = HashSet<P>()
    val r = ArrayList<List<PiezaPuesta<P>>>()
    for (renglon in texto.split(',')) {
        val l = ArrayList<PiezaPuesta<P>>()
        for (palabra in renglon.split(' ', '\n', '\r', '\t')) {
            if (palabra.isEmpty()) continue
            val m = PIEZA.matchEntire(palabra)
            val pieza = m?.let { todas[it.groupValues[1]] }
            val cabe = r.size < MAXIMO_RENGLONES && l.size < MAXIMO_PIEZAS
            if (pieza == null || !cabe || (!pieza.repetible && !puestas.add(pieza))) { saltar(palabra); continue }
            val medida = m.groupValues[2].toIntOrNull()
            // Una medida donde no va se dice, pero la pieza se queda
            if (medida != null && pieza.medida == null) saltar(palabra)
            l += PiezaPuesta(pieza, pieza.medida?.let { limites -> medida?.coerceIn(limites.first, limites.last) })
        }
        if (l.isNotEmpty()) r += l
    }
    return r.ifEmpty { null }
}

// Donde todo va en un renglón, las comas valen como espacios
internal inline fun <reified P> leerPiezas(valor: String, noinline saltar: (String) -> Unit): List<P>? where P : Enum<P>, P : PiezaTema =
    leerRenglones<P>(valor.replace(',', ' '), saltar)?.flatten()?.map { it.pieza }

internal fun <P : PiezaTema> Renglones<P>.enTexto(): String =
    if (isEmpty()) NINGUNO else joinToString(", ") { r -> r.joinToString(" ") { p -> p.pieza.clave + (p.medida?.let { "($it)" } ?: "") } }

internal fun <P : PiezaTema> List<P>.piezasEnTexto(): String = if (isEmpty()) NINGUNO else joinToString(" ") { it.clave }

// ---------- Lo que queda puesto ----------

val ENCABEZADO_DE_INICIO = listOf(PiezaEncabezado.PERFIL, PiezaEncabezado.SALUDO, PiezaEncabezado.AJOLOTE, PiezaEncabezado.JUNTOS, PiezaEncabezado.BUSCAR)
val SECCIONES_DE_INICIO = listOf(
    SeccionDeInicio.ENCABEZADO, SeccionDeInicio.MEZCLAS, SeccionDeInicio.HECHAS, SeccionDeInicio.AUDIOLIBROS, SeccionDeInicio.VUELVE, SeccionDeInicio.NUEVAS
)
val PESTANAS_DE_LA_APP = listOf(PiezaNavegacion.INICIO, PiezaNavegacion.BIBLIOTECA, PiezaNavegacion.SONIDO, PiezaNavegacion.RADIO, PiezaNavegacion.AJUSTES)

fun encabezadoDeInicio(t: TemaPropio?): List<PiezaEncabezado> = t?.inicio?.encabezado ?: ENCABEZADO_DE_INICIO
fun seccionesDeInicio(t: TemaPropio?): List<SeccionDeInicio> = t?.inicio?.secciones ?: SECCIONES_DE_INICIO

// Ajustes se puede abrir con cualquier tema: ahí se quita. Si no está en la barra ni en un Inicio al que se pueda llegar, se agrega a la barra
fun pestanasDeTema(t: TemaPropio?): List<PiezaNavegacion> {
    val pedidas = t?.navegacion?.pestanas ?: return PESTANAS_DE_LA_APP
    val enInicio = PiezaNavegacion.INICIO in pedidas && SeccionDeInicio.ENCABEZADO in seccionesDeInicio(t) && PiezaEncabezado.AJUSTES in encabezadoDeInicio(t)
    return if (PiezaNavegacion.AJUSTES in pedidas || enInicio) pedidas else pedidas + PiezaNavegacion.AJUSTES
}

// Las que el tema quitó de la barra: siguen en Ajustes, para que esconder no sea perder
fun pestanasEscondidas(t: TemaPropio?): List<Pestana> = pestanasDeTema(t).mapNotNull { it.pestana }.let { a -> Pestana.entries.filter { it !in a && it != Pestana.AJUSTES } }

// Con cuál se abre la app, y a cuál lleva Atrás antes de salir
fun primeraPestana(t: TemaPropio?): Pestana = pestanasDeTema(t).mapNotNull { it.pestana }.let { p -> if (Pestana.INICIO in p) Pestana.INICIO else p.firstOrNull() ?: Pestana.AJUSTES }
fun pestanaDeCasa(t: TemaPropio?): Pestana = if (PiezaNavegacion.BIBLIOTECA in pestanasDeTema(t)) Pestana.BIBLIOTECA else primeraPestana(t)

// También es el título de su pantalla: con otro arriba, parecería que se abrió algo distinto
fun nombreDePestana(t: TemaPropio?, p: PiezaNavegacion): String = t?.navegacion?.nombres?.get(p) ?: p.titulo

// Dónde va cada botón de la notificación. Android deja dos lugares a los lados de reproducir y dos más. A los lados, `anterior` y `siguiente` son los
// del sistema: no se mandan (null)
data class LugaresDeAviso(val antes: BotonDeAviso?, val despues: BotonDeAviso?, val otros: List<BotonDeAviso>)

fun lugaresDeAviso(botones: List<BotonDeAviso>?): LugaresDeAviso {
    if (botones == null) return LugaresDeAviso(null, null, emptyList())
    val delSistema = setOf(BotonDeAviso.ANTERIOR, BotonDeAviso.REPRODUCIR, BotonDeAviso.SIGUIENTE)
    val i = botones.indexOf(BotonDeAviso.REPRODUCIR)
    val antes = if (i > 0) botones[i - 1].takeIf { it !in delSistema } else null
    val despues = if (i >= 0) botones.getOrNull(i + 1)?.takeIf { it !in delSistema } else null
    return LugaresDeAviso(antes, despues, botones.filter { it !in delSistema && it != antes && it != despues }.take(2))
}

// ---------- Cambiarlo pieza por pieza, en el editor ----------
//
// `r` y `i`: el renglón y el lugar. Todas devuelven otro acomodo sin renglones vacíos

data class LugarDePieza(val r: Int, val i: Int)

fun <P> Renglones<P>.sinPieza(l: LugarDePieza): Renglones<P> = mapIndexed { r, renglon -> if (r == l.r) renglon.filterIndexed { i, _ -> i != l.i } else renglon }.filter { it.isNotEmpty() }

// Detrás de la elegida; sin ninguna elegida, o si en su renglón ya no cabe, en uno nuevo al final. null: ya no cabe en ningún lado
fun <P> Renglones<P>.conPieza(pieza: P, detrasDe: LugarDePieza?, unRenglon: Boolean): Pair<Renglones<P>, LugarDePieza>? {
    val nueva = PiezaPuesta(pieza)
    val r = if (unRenglon) 0 else detrasDe?.r
    val renglon = r?.let { getOrNull(it) }
    if (renglon != null && renglon.size < MAXIMO_PIEZAS) {
        val i = if (detrasDe != null) detrasDe.i + 1 else renglon.size
        return mapIndexed { n, x -> if (n == r) x.take(i) + nueva + x.drop(i) else x } to LugarDePieza(r, i)
    }
    if (size >= if (unRenglon) 1 else MAXIMO_RENGLONES) return null
    return (this + listOf(listOf(nueva))) to LugarDePieza(size, 0)
}

// Un lugar antes o después. En la orilla de su renglón pasa al de junto, y en la última orilla abre uno nuevo. null: no se puede
fun <P> Renglones<P>.moviendo(l: LugarDePieza, haciaDelante: Boolean, unRenglon: Boolean): Pair<Renglones<P>, LugarDePieza>? {
    val renglon = getOrNull(l.r) ?: return null
    val pieza = renglon.getOrNull(l.i) ?: return null
    val i = l.i + if (haciaDelante) 1 else -1
    if (i in renglon.indices) {
        val nuevo = renglon.toMutableList().apply { removeAt(l.i); add(i, pieza) }
        return mapIndexed { r, x -> if (r == l.r) nuevo else x } to LugarDePieza(l.r, i)
    }
    if (unRenglon) return null
    val r = l.r + if (haciaDelante) 1 else -1
    val destino = getOrNull(r)
    if (destino != null) {
        if (destino.size >= MAXIMO_PIEZAS) return null
        val j = if (haciaDelante) 0 else destino.size
        val todos = mapIndexed { n, x -> when (n) { l.r -> x.filterIndexed { k, _ -> k != l.i }; r -> x.take(j) + pieza + x.drop(j); else -> x } }
        val quitado = todos[l.r].isEmpty()
        return todos.filter { it.isNotEmpty() } to LugarDePieza(if (quitado && l.r < r) r - 1 else r, j)
    }
    // Sola en su renglón ya está en la orilla
    if (renglon.size == 1 || size >= MAXIMO_RENGLONES) return null
    val sin = mapIndexed { n, x -> if (n == l.r) x.filterIndexed { k, _ -> k != l.i } else x }
    return if (haciaDelante) (sin + listOf(listOf(pieza))) to LugarDePieza(size, 0) else (listOf(listOf(pieza)) + sin) to LugarDePieza(0, 0)
}

// Los de Nepantla Expresive, para empezar a cambiar desde ahí. El reproductor sin tema tiene su propio dibujo: esto es lo más cercano
private fun <P> renglones(vararg r: List<P>): Renglones<P> = r.map { l -> l.map { PiezaPuesta(it) } }
val ENCABEZADO_DE_REPRODUCTOR = listOf(PiezaReproductor.CERRAR, PiezaReproductor.CONTEXTO, PiezaReproductor.FILA, PiezaReproductor.MAS)
val ACOMODO_DE_REPRODUCTOR: Renglones<PiezaReproductor> = renglones(
    listOf(PiezaReproductor.TITULOS, PiezaReproductor.INSIGNIA), listOf(PiezaReproductor.BARRA),
    listOf(PiezaReproductor.TRANSCURRIDO, PiezaReproductor.CALIDAD, PiezaReproductor.DURACION),
    listOf(PiezaReproductor.ANTERIOR, PiezaReproductor.REPRODUCIR, PiezaReproductor.SIGUIENTE), listOf(PiezaReproductor.VOLUMEN),
    listOf(PiezaReproductor.LETRA, PiezaReproductor.ALEATORIO, PiezaReproductor.REPETIR, PiezaReproductor.SALIDA)
)
val PIEZAS_DE_MINI = listOf(PiezaMini.PORTADA, PiezaMini.TEXTOS, PiezaMini.REPRODUCIR, PiezaMini.SIGUIENTE)
val BOTONES_DE_AVISO = listOf(BotonDeAviso.ANTERIOR, BotonDeAviso.REPRODUCIR, BotonDeAviso.SIGUIENTE)
