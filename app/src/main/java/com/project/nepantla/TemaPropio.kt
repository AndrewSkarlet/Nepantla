package com.project.nepantla

import kotlin.math.pow

// ---------- Temas hechos por cualquiera (.neptema) ----------
//
// Un .neptema es texto con la forma del CSS: partes de la app y sus propiedades. Aquí va lo que no toca Android (con pruebas en
// TemaPropioTest): leerlo, escribirlo y sacar de él colores que se puedan leer. El formato, en docs/FORMATO_NEPTEMA.md.
//
// Cómo se acomodan las pantallas, en AcomodoTema.kt.
//
// El archivo puede venir de cualquiera: solo se aceptan colores, números y nombres de una lista. No hay enlaces, imágenes ni código,
// y lo que no se conoce se salta y se avisa. La fuente va aparte (FuenteTema.kt).

const val EXTENSION_TEMA = ".neptema"
const val VERSION_TEMA = 1
// De sobra para uno escrito a mano; más grande, se eligió otro archivo por error
internal const val MAXIMO_TEMA = 64_000
private const val MAXIMO_NOMBRE_TEMA = 40
private const val MAXIMO_COLORES_DEGRADADO = 4
// Los de abajo son de una palabra o dos: con más, no caben cinco
private const val MAXIMO_NOMBRE_PESTANA = 14

// Lo que se escoge de una lista. `clave` es lo que se escribe; el primero de cada una es el de Nepantla Expresive
interface OpcionTema { val clave: String; val titulo: String }

enum class LetraTema(override val clave: String, override val titulo: String) : OpcionTema {
    GOOGLE_SANS("google-sans", "Google Sans"), SISTEMA("sistema", "Sistema"), SERIFA("serifa", "Serifa"), MAQUINA("maquina", "Máquina"), CURSIVA("cursiva", "Cursiva")
}
enum class BarraTema(override val clave: String, override val titulo: String) : OpcionTema { ONDA("onda", "Onda"), LINEA("linea", "Línea") }
enum class IndicadorTema(override val clave: String, override val titulo: String) : OpcionTema { RAYA("raya", "Raya"), PUNTO("punto", "Punto"), NINGUNO("ninguno", "Ninguno") }
enum class TintaTema(override val clave: String, override val titulo: String) : OpcionTema { ACENTO("acento", "Acento"), TEXTO("texto", "Texto") }
enum class ControlesTema(override val clave: String, override val titulo: String) : OpcionTema { BLOQUES("bloques", "Bloques"), SUELTOS("sueltos", "Sueltos") }
enum class BotonTema(override val clave: String, override val titulo: String) : OpcionTema { CIRCULO("circulo", "Círculo"), SOLO("solo", "Solo el ícono") }
enum class AleatorioTema(override val clave: String, override val titulo: String) : OpcionTema { ABAJO("abajo", "Abajo"), JUNTO("junto", "Junto a los controles") }
enum class PortadaTema(override val clave: String, override val titulo: String) : OpcionTema { COMPLETA("completa", "Completa"), TARJETA("tarjeta", "Tarjeta") }
enum class FondoReproductorTema(override val clave: String, override val titulo: String) : OpcionTema { PORTADA("portada", "Portada"), DEGRADADO("degradado", "Degradado"), LISO("liso", "Liso") }
enum class TituloTema(override val clave: String, override val titulo: String) : OpcionTema { IZQUIERDA("izquierda", "Izquierda"), CENTRO("centro", "Centro") }
enum class PausaTema(override val clave: String, override val titulo: String) : OpcionTema { IGUAL("igual", "Igual"), ENCOGE("encoge", "Se encoge") }
enum class EstiloMiniTema(override val clave: String, override val titulo: String) : OpcionTema { FLOTANTE("flotante", "Flotante"), PEGADO("pegado", "Pegado") }
enum class BarraMiniTema(override val clave: String, override val titulo: String) : OpcionTema { ARRIBA("arriba", "Arriba"), ABAJO("abajo", "Abajo"), OCULTA("oculta", "Oculta") }
enum class EstiloNavegacionTema(override val clave: String, override val titulo: String) : OpcionTema { PEGADA("pegada", "Pegada"), FLOTANTE("flotante", "Flotante") }

// `noche`: el tema se ve de noche aunque el teléfono esté de día, hasta que se encienda «Modo claro» (TemasUsuario.claro)
enum class ModoDeTema(override val clave: String, override val titulo: String) : OpcionTema { AUTOMATICO("automatico", "Noche y día"), NOCHE("noche", "Siempre noche") }
enum class TituloAlbumTema(override val clave: String, override val titulo: String) : OpcionTema { CENTRO("centro", "Centro"), IZQUIERDA("izquierda", "Izquierda") }
enum class BotonesAlbumTema(override val clave: String, override val titulo: String) : OpcionTema { PILDORA("pildora", "Píldora"), CIRCULO("circulo", "Círculo"), PAR("par", "Dos grises"), LLENO("lleno", "Dos") }
enum class AcomodoWidgetTema(override val clave: String, override val titulo: String) : OpcionTema { LADO("lado", "Portada a un lado"), CENTRO("centro", "Portada arriba"), LLENA("llena", "Portada completa") }
enum class FilasAlbumTema(override val clave: String, override val titulo: String) : OpcionTema { TARJETAS("tarjetas", "Tarjetas"), LISAS("lisas", "Lisas"), LINEAS("lineas", "Con líneas") }

// null en cualquiera: como en Nepantla Expresive
data class ReproductorTema(
    val barra: BarraTema? = null, val indicador: IndicadorTema? = null, val grosor: Int? = null, val colorBarra: TintaTema? = null,
    val controles: ControlesTema? = null, val boton: BotonTema? = null, val colorBoton: TintaTema? = null, val aleatorio: AleatorioTema? = null,
    val portada: PortadaTema? = null, val pausa: PausaTema? = null, val fondo: FondoReproductorTema? = null, val titulo: TituloTema? = null, val insignia: Boolean? = null,
    // Las piezas de arriba y las de abajo de la portada (AcomodoTema.kt). `margen`: a los lados; `esquinas`: las de la portada en tarjeta
    val encabezado: List<PiezaPuesta<PiezaReproductor>>? = null, val acomodo: Renglones<PiezaReproductor>? = null, val margen: Int? = null, val esquinas: Int? = null
)
data class MiniTema(
    val estilo: EstiloMiniTema? = null, val esquinas: Int? = null, val barra: BarraMiniTema? = null, val botones: ControlesTema? = null,
    val piezas: List<PiezaMini>? = null, val portada: Int? = null, val fondo: FondoMiniTema? = null
)
// La pantalla de un álbum, y la de una lista
data class AlbumTema(
    val portada: Int? = null, val esquinas: Int? = null, val fondo: FondoReproductorTema? = null, val titulo: TituloAlbumTema? = null,
    val botones: BotonesAlbumTema? = null, val filas: FilasAlbumTema? = null, val numeros: Boolean? = null, val duracion: Boolean? = null
) {
    // Sin la portada difuminada detrás: la lista va directo sobre el fondo, sin su panel
    val plano: Boolean get() = (fondo ?: FondoReproductorTema.PORTADA) != FondoReproductorTema.PORTADA
}
data class NavegacionTema(
    val estilo: EstiloNavegacionTema? = null, val etiquetas: Boolean? = null, val indicador: Boolean? = null, val color: TintaTema? = null,
    // Cuáles y en qué orden, y cómo se llaman las que cambian de nombre
    val pestanas: List<PiezaNavegacion>? = null, val nombres: Map<PiezaNavegacion, String> = emptyMap(), val fondo: FondoBarraTema? = null
)

// El de la pantalla de inicio del teléfono. Lo que falta sale del resto del tema (aspectoDeWidget): uno que no dice nada también tiene el suyo.
// `noche` y `dia`: sus propios colores, solo acento, fondo, tarjetas (los botones sin acento) y texto
data class WidgetTema(
    val acomodo: AcomodoWidgetTema? = null, val fondo: FondoReproductorTema? = null, val esquinas: Int? = null,
    val portada: Boolean? = null, val esquinasPortada: Int? = null, val titulo: TituloTema? = null, val artista: Boolean? = null,
    val controles: ControlesTema? = null, val boton: BotonTema? = null, val colorBoton: TintaTema? = null, val anterior: Boolean? = null, val siguiente: Boolean? = null,
    val noche: PaletaTema = PaletaTema(), val dia: PaletaTema = PaletaTema()
)

// Colores 0xFFRRGGBB; null (o vacío): el que ya tendría la app. `fondo`: uno, o varios de arriba abajo
data class PaletaTema(
    val acento: Int? = null, val secundario: Int? = null, val terciario: Int? = null,
    val fondo: List<Int> = emptyList(), val tarjetas: Int? = null, val texto: Int? = null
) {
    val tieneSuperficies: Boolean get() = fondo.isNotEmpty() || tarjetas != null || texto != null
}

data class TemaPropio(
    val nombre: String, val autor: String = "",
    // Los acentos de los dos modos; `noche` y `dia` mandan sobre él
    val color: PaletaTema = PaletaTema(), val noche: PaletaTema = PaletaTema(), val dia: PaletaTema = PaletaTema(),
    val letra: LetraTema? = null, val tamano: Int? = null, val esquinas: Int? = null, val velo: Int? = null, val desenfoque: Int? = null,
    val reproductor: ReproductorTema = ReproductorTema(), val mini: MiniTema = MiniTema(), val navegacion: NavegacionTema = NavegacionTema(),
    val album: AlbumTema = AlbumTema(), val modo: ModoDeTema? = null, val widget: WidgetTema = WidgetTema(),
    val inicio: InicioTema = InicioTema(), val biblioteca: BibliotecaTema = BibliotecaTema(), val notificacion: NotificacionTema = NotificacionTema(),
    // La huella de su archivo (FuenteTema.kt)
    val fuente: String? = null
) {
    fun paleta(oscuro: Boolean): PaletaTema = (if (oscuro) noche else dia).let {
        it.copy(acento = it.acento ?: color.acento, secundario = it.secundario ?: color.secundario, terciario = it.terciario ?: color.terciario)
    }

    // Dos con el mismo nombre son el mismo: abrir uno otra vez lo actualiza
    val clave: String get() = nombre.lowercase()

    fun aTexto(): String = buildString {
        fun bloque(nombre: String, vararg valores: Pair<String, String?>) {
            val hay = valores.filter { it.second != null }
            if (hay.isNotEmpty()) append(nombre).append(" {\n").append(hay.joinToString("") { (k, v) -> "  $k: $v;\n" }).append("}\n")
        }
        fun paleta(nombre: String, p: PaletaTema) = bloque(
            nombre, "acento" to p.acento?.let(::hexDe), "secundario" to p.secundario?.let(::hexDe), "terciario" to p.terciario?.let(::hexDe),
            "fondo" to p.fondo.map(::hexDe).let { l -> if (l.size > 1) "degradado(${l.joinToString(", ")})" else l.firstOrNull() },
            "tarjetas" to p.tarjetas?.let(::hexDe), "texto" to p.texto?.let(::hexDe)
        )
        bloque("tema", "version" to "$VERSION_TEMA", "nombre" to "\"${limpiarNombreTema(nombre)}\"", "autor" to limpiarNombreTema(autor).ifEmpty { null }?.let { "\"$it\"" }, "modo" to modo?.clave)
        paleta("color", color)
        paleta("noche", noche)
        paleta("dia", dia)
        fun siNo(b: Boolean?) = b?.let { if (it) "si" else "no" }
        bloque("letra", "tipo" to letra?.clave, "tamano" to tamano?.let { "$it%" }, "fuente" to fuente)
        bloque("formas", "esquinas" to esquinas?.toString())
        bloque("portada", "velo" to velo?.let { "$it%" }, "desenfoque" to desenfoque?.toString())
        reproductor.let { r ->
            bloque(
                "reproductor", "barra" to r.barra?.clave, "indicador" to r.indicador?.clave, "grosor" to r.grosor?.toString(), "color-barra" to r.colorBarra?.clave,
                "controles" to r.controles?.clave, "boton" to r.boton?.clave, "color-boton" to r.colorBoton?.clave, "aleatorio" to r.aleatorio?.clave,
                "portada" to r.portada?.clave, "pausa" to r.pausa?.clave, "fondo" to r.fondo?.clave, "titulo" to r.titulo?.clave, "insignia" to siNo(r.insignia),
                "margen" to r.margen?.toString(), "esquinas" to r.esquinas?.toString(),
                "encabezado" to r.encabezado?.let { (if (it.isEmpty()) emptyList() else listOf(it)).enTexto() }, "acomodo" to r.acomodo?.enTexto()
            )
        }
        bloque("mini", "estilo" to mini.estilo?.clave, "esquinas" to mini.esquinas?.toString(), "barra" to mini.barra?.clave, "botones" to mini.botones?.clave,
            "piezas" to mini.piezas?.piezasEnTexto(), "portada" to mini.portada?.toString(), "fondo" to mini.fondo?.clave)
        bloque("navegacion", "estilo" to navegacion.estilo?.clave, "etiquetas" to siNo(navegacion.etiquetas), "indicador" to siNo(navegacion.indicador), "color" to navegacion.color?.clave,
            "fondo" to navegacion.fondo?.clave, "pestanas" to navegacion.pestanas?.piezasEnTexto(),
            *navegacion.nombres.map { (p, n) -> "nombre-${p.clave}" to "\"${limpiarNombreTema(n)}\"" }.toTypedArray())
        inicio.let { i ->
            bloque(
                "inicio", "encabezado" to i.encabezado?.piezasEnTexto(), "secciones" to i.secciones?.piezasEnTexto(), "saludo" to i.saludo?.clave,
                "titulos" to i.titulos?.clave, "portadas" to i.portadas?.toString(), "mezclas" to i.mezclas?.clave
            )
        }
        biblioteca.let { b ->
            bloque(
                "biblioteca", "secciones" to b.secciones?.clave, "filas" to b.filas?.clave, "portada" to b.portada?.toString(),
                "esquinas-portada" to b.esquinasPortada?.toString(), "boton" to siNo(b.boton)
            )
        }
        bloque("notificacion", "botones" to notificacion.botones?.piezasEnTexto(), "tinte" to notificacion.tinte?.let { "$it%" })
        album.let { a ->
            bloque(
                "album", "portada" to a.portada?.let { "$it%" }, "esquinas" to a.esquinas?.toString(), "fondo" to a.fondo?.clave, "titulo" to a.titulo?.clave,
                "botones" to a.botones?.clave, "filas" to a.filas?.clave, "numeros" to siNo(a.numeros), "duracion" to siNo(a.duracion)
            )
        }
        widget.let { w ->
            bloque(
                "widget", "acomodo" to w.acomodo?.clave, "fondo" to w.fondo?.clave, "esquinas" to w.esquinas?.toString(), "portada" to siNo(w.portada),
                "esquinas-portada" to w.esquinasPortada?.toString(), "titulo" to w.titulo?.clave, "artista" to siNo(w.artista), "controles" to w.controles?.clave,
                "boton" to w.boton?.clave, "color-boton" to w.colorBoton?.clave, "anterior" to siNo(w.anterior), "siguiente" to siNo(w.siguiente)
            )
            paleta("widget-noche", w.noche)
            paleta("widget-dia", w.dia)
        }
    }
}

fun hexDe(c: Int): String = "#%06X".format(java.util.Locale.ROOT, c and 0xFFFFFF)

// #RGB o #RRGGBB; null = no es un color
fun colorDeHex(t: String): Int? {
    val h = t.trim().removePrefix("#")
    if (h.any { it !in '0'..'9' && it !in 'a'..'f' && it !in 'A'..'F' }) return null
    val largo = when (h.length) { 3 -> h.map { "$it$it" }.joinToString(""); 6 -> h; else -> return null }
    return largo.toInt(16) or (0xFF shl 24)
}

// Sin saltos, marcas que voltean el texto ni comillas: el nombre sale en la pantalla y en el archivo
fun limpiarNombreTema(t: String): String {
    val limpio = t.filter { c ->
        c != '"' && c != '\\' && c.category !in setOf(CharCategory.CONTROL, CharCategory.FORMAT, CharCategory.LINE_SEPARATOR, CharCategory.PARAGRAPH_SEPARATOR)
    }.trim().take(MAXIMO_NOMBRE_TEMA)
    // Un emoji cortado a la mitad
    return (if (limpio.lastOrNull()?.isHighSurrogate() == true) limpio.dropLast(1) else limpio).trim()
}

// ---------- Leerlo ----------

sealed interface LecturaTema {
    // `saltado`: lo que esta versión no conoce o no entiende
    class Bien(val tema: TemaPropio, val saltado: List<String>) : LecturaTema
    class Mal(val porQue: String) : LecturaTema
}

private class Tropiezo(val linea: Int, mensaje: String) : Exception(mensaje)

fun leerTema(texto: String): LecturaTema {
    if (texto.length > MAXIMO_TEMA) return LecturaTema.Mal("Ese archivo es demasiado grande para ser un tema")
    val bloques = try { bloquesDe(texto.removePrefix("\uFEFF")) } catch (e: Tropiezo) { return LecturaTema.Mal("Línea ${e.linea}: ${e.message}") }
    val datos = bloques.filter { it.first == "tema" }.flatMap { it.second }.toMap()
    if (datos.isEmpty()) return LecturaTema.Mal("Ese archivo no es un tema de Nepantla")
    val version = datos["version"]?.toIntOrNull() ?: return LecturaTema.Mal("Al tema le falta su versión: «version: $VERSION_TEMA;»")
    if (version > VERSION_TEMA) return LecturaTema.Mal("Ese tema es de una versión más nueva de Nepantla. Actualiza la app y vuelve a intentarlo")

    var t = TemaPropio(limpiarNombreTema(datos["nombre"].orEmpty()).ifEmpty { "Tema sin nombre" }, limpiarNombreTema(datos["autor"].orEmpty()))
    val saltado = LinkedHashSet<String>()
    for ((parte, valores) in bloques) for ((propiedad, valor) in valores) {
        val saltar = { que: String -> limpiarNombreTema("$parte › $propiedad › $que").let(saltado::add); Unit }
        val nuevo: TemaPropio? = when (parte) {
            "tema" -> when (propiedad) {
                "version", "nombre", "autor" -> t
                "modo" -> opcion<ModoDeTema>(valor)?.let { t.copy(modo = it) }
                else -> null
            }
            "color" -> if (propiedad in setOf("acento", "secundario", "terciario")) conColor(t.color, propiedad, valor)?.let { t.copy(color = it) } else null
            "noche" -> conColor(t.noche, propiedad, valor)?.let { t.copy(noche = it) }
            "dia" -> conColor(t.dia, propiedad, valor)?.let { t.copy(dia = it) }
            "letra" -> when (propiedad) {
                "tipo" -> opcion<LetraTema>(valor)?.let { t.copy(letra = it) }
                "tamano" -> numero(valor, TAMANOS_TEMA)?.let { t.copy(tamano = it) }
                "fuente" -> valor.takeIf(::esHuella)?.let { t.copy(fuente = it) }
                else -> null
            }
            "formas" -> if (propiedad == "esquinas") numero(valor, ESQUINAS_TEMA)?.let { t.copy(esquinas = it) } else null
            "portada" -> when (propiedad) {
                "velo" -> numero(valor, VELOS_TEMA)?.let { t.copy(velo = it) }
                "desenfoque" -> numero(valor, DESENFOQUES_TEMA)?.let { t.copy(desenfoque = it) }
                else -> null
            }
            "reproductor" -> conReproductor(t.reproductor, propiedad, valor, saltar)?.let { t.copy(reproductor = it) }
            "mini" -> conMini(t.mini, propiedad, valor, saltar)?.let { t.copy(mini = it) }
            "navegacion" -> conNavegacion(t.navegacion, propiedad, valor, saltar)?.let { t.copy(navegacion = it) }
            "album" -> conAlbum(t.album, propiedad, valor)?.let { t.copy(album = it) }
            "inicio" -> conInicio(t.inicio, propiedad, valor, saltar)?.let { t.copy(inicio = it) }
            "biblioteca" -> conBiblioteca(t.biblioteca, propiedad, valor)?.let { t.copy(biblioteca = it) }
            "notificacion" -> when (propiedad) {
                "botones" -> leerPiezas<BotonDeAviso>(valor, saltar)?.let { t.copy(notificacion = t.notificacion.copy(botones = it)) }
                "tinte" -> numero(valor, TINTES_TEMA)?.let { t.copy(notificacion = t.notificacion.copy(tinte = it)) }
                else -> null
            }
            "widget" -> conWidget(t.widget, propiedad, valor)?.let { t.copy(widget = it) }
            "widget-noche" -> if (propiedad in COLORES_WIDGET) conColor(t.widget.noche, propiedad, valor)?.let { t.copy(widget = t.widget.copy(noche = it)) } else null
            "widget-dia" -> if (propiedad in COLORES_WIDGET) conColor(t.widget.dia, propiedad, valor)?.let { t.copy(widget = t.widget.copy(dia = it)) } else null
            else -> null
        }
        if (nuevo != null) t = nuevo else limpiarNombreTema("$parte › $propiedad").let(saltado::add)
    }
    return LecturaTema.Bien(t, saltado.toList())
}

val TAMANOS_TEMA = 90..115
val ESQUINAS_TEMA = 0..32
val VELOS_TEMA = 40..100
val DESENFOQUES_TEMA = 0..100
val GROSORES_TEMA = 2..14
val PORTADAS_ALBUM_TEMA = 40..100
val ESQUINAS_PORTADA_ALBUM_TEMA = 0..48
val ESQUINAS_WIDGET_TEMA = 0..40
private val COLORES_WIDGET = setOf("acento", "fondo", "tarjetas", "texto")

internal fun sinAcentos(t: String) = java.text.Normalizer.normalize(t.trim().lowercase(), java.text.Normalizer.Form.NFD).filter { it.category != CharCategory.NON_SPACING_MARK }

private inline fun <reified E> opcion(v: String): E? where E : Enum<E>, E : OpcionTema = sinAcentos(v).let { c -> enumValues<E>().firstOrNull { it.clave == c } }
private fun siNo(v: String): Boolean? = when (sinAcentos(v)) { "si" -> true; "no" -> false; else -> null }

private fun conReproductor(r: ReproductorTema, propiedad: String, v: String, saltar: (String) -> Unit): ReproductorTema? = when (propiedad) {
    "barra" -> opcion<BarraTema>(v)?.let { r.copy(barra = it) }
    "indicador" -> opcion<IndicadorTema>(v)?.let { r.copy(indicador = it) }
    "grosor" -> numero(v, GROSORES_TEMA)?.let { r.copy(grosor = it) }
    "color-barra" -> opcion<TintaTema>(v)?.let { r.copy(colorBarra = it) }
    "controles" -> opcion<ControlesTema>(v)?.let { r.copy(controles = it) }
    "boton" -> opcion<BotonTema>(v)?.let { r.copy(boton = it) }
    "color-boton" -> opcion<TintaTema>(v)?.let { r.copy(colorBoton = it) }
    "aleatorio" -> opcion<AleatorioTema>(v)?.let { r.copy(aleatorio = it) }
    "portada" -> opcion<PortadaTema>(v)?.let { r.copy(portada = it) }
    "pausa" -> opcion<PausaTema>(v)?.let { r.copy(pausa = it) }
    "fondo" -> opcion<FondoReproductorTema>(v)?.let { r.copy(fondo = it) }
    "titulo" -> opcion<TituloTema>(v)?.let { r.copy(titulo = it) }
    "insignia" -> siNo(v)?.let { r.copy(insignia = it) }
    "margen" -> numero(v, MARGENES_TEMA)?.let { r.copy(margen = it) }
    "esquinas" -> numero(v, ESQUINAS_PORTADA_TEMA)?.let { r.copy(esquinas = it) }
    "encabezado" -> leerRenglones<PiezaReproductor>(v.replace(',', ' '), saltar)?.let { r.copy(encabezado = it.flatten()) }
    "acomodo" -> leerRenglones<PiezaReproductor>(v, saltar)?.let { r.copy(acomodo = it) }
    else -> null
}

private fun conMini(m: MiniTema, propiedad: String, v: String, saltar: (String) -> Unit): MiniTema? = when (propiedad) {
    "estilo" -> opcion<EstiloMiniTema>(v)?.let { m.copy(estilo = it) }
    "esquinas" -> numero(v, ESQUINAS_TEMA)?.let { m.copy(esquinas = it) }
    "barra" -> opcion<BarraMiniTema>(v)?.let { m.copy(barra = it) }
    "botones" -> opcion<ControlesTema>(v)?.let { m.copy(botones = it) }
    "piezas" -> leerPiezas<PiezaMini>(v, saltar)?.takeIf { it.isNotEmpty() }?.let { m.copy(piezas = it) }
    "portada" -> numero(v, PORTADAS_MINI_TEMA)?.let { m.copy(portada = it) }
    "fondo" -> opcion<FondoMiniTema>(v)?.let { m.copy(fondo = it) }
    else -> null
}

private fun conNavegacion(n: NavegacionTema, propiedad: String, v: String, saltar: (String) -> Unit): NavegacionTema? = when (propiedad) {
    "estilo" -> opcion<EstiloNavegacionTema>(v)?.let { n.copy(estilo = it) }
    "etiquetas" -> siNo(v)?.let { n.copy(etiquetas = it) }
    "indicador" -> siNo(v)?.let { n.copy(indicador = it) }
    "color" -> opcion<TintaTema>(v)?.let { n.copy(color = it) }
    "fondo" -> opcion<FondoBarraTema>(v)?.let { n.copy(fondo = it) }
    "pestanas" -> leerPiezas<PiezaNavegacion>(v, saltar)?.takeIf { it.isNotEmpty() }?.let { n.copy(pestanas = it) }
    else -> PiezaNavegacion.entries.firstOrNull { propiedad == "nombre-${it.clave}" }?.let { p ->
        limpiarNombreTema(v).take(MAXIMO_NOMBRE_PESTANA).trim().ifEmpty { null }?.let { n.copy(nombres = n.nombres + (p to it)) }
    }
}

private fun conInicio(i: InicioTema, propiedad: String, v: String, saltar: (String) -> Unit): InicioTema? = when (propiedad) {
    "encabezado" -> leerPiezas<PiezaEncabezado>(v, saltar)?.let { i.copy(encabezado = it) }
    "secciones" -> leerPiezas<SeccionDeInicio>(v, saltar)?.takeIf { it.isNotEmpty() }?.let { i.copy(secciones = it) }
    "saludo" -> opcion<SaludoTema>(v)?.let { i.copy(saludo = it) }
    "titulos" -> opcion<TitulosInicioTema>(v)?.let { i.copy(titulos = it) }
    "portadas" -> numero(v, PORTADAS_INICIO_TEMA)?.let { i.copy(portadas = it) }
    "mezclas" -> opcion<MezclasTema>(v)?.let { i.copy(mezclas = it) }
    else -> null
}

private fun conBiblioteca(b: BibliotecaTema, propiedad: String, v: String): BibliotecaTema? = when (propiedad) {
    "secciones" -> opcion<SeccionesTema>(v)?.let { b.copy(secciones = it) }
    "filas" -> opcion<FilasAlbumTema>(v)?.let { b.copy(filas = it) }
    "portada" -> numero(v, PORTADAS_FILA_TEMA)?.let { b.copy(portada = it) }
    "esquinas-portada" -> numero(v, ESQUINAS_TEMA)?.let { b.copy(esquinasPortada = it) }
    "boton" -> siNo(v)?.let { b.copy(boton = it) }
    else -> null
}

private fun conAlbum(a: AlbumTema, propiedad: String, v: String): AlbumTema? = when (propiedad) {
    "portada" -> numero(v, PORTADAS_ALBUM_TEMA)?.let { a.copy(portada = it) }
    "esquinas" -> numero(v, ESQUINAS_PORTADA_ALBUM_TEMA)?.let { a.copy(esquinas = it) }
    "fondo" -> opcion<FondoReproductorTema>(v)?.let { a.copy(fondo = it) }
    "titulo" -> opcion<TituloAlbumTema>(v)?.let { a.copy(titulo = it) }
    "botones" -> opcion<BotonesAlbumTema>(v)?.let { a.copy(botones = it) }
    "filas" -> opcion<FilasAlbumTema>(v)?.let { a.copy(filas = it) }
    "numeros" -> siNo(v)?.let { a.copy(numeros = it) }
    "duracion" -> siNo(v)?.let { a.copy(duracion = it) }
    else -> null
}

private fun conWidget(w: WidgetTema, propiedad: String, v: String): WidgetTema? = when (propiedad) {
    "acomodo" -> opcion<AcomodoWidgetTema>(v)?.let { w.copy(acomodo = it) }
    "fondo" -> opcion<FondoReproductorTema>(v)?.let { w.copy(fondo = it) }
    "esquinas" -> numero(v, ESQUINAS_WIDGET_TEMA)?.let { w.copy(esquinas = it) }
    "portada" -> siNo(v)?.let { w.copy(portada = it) }
    "esquinas-portada" -> numero(v, ESQUINAS_WIDGET_TEMA)?.let { w.copy(esquinasPortada = it) }
    "titulo" -> opcion<TituloTema>(v)?.let { w.copy(titulo = it) }
    "artista" -> siNo(v)?.let { w.copy(artista = it) }
    "controles" -> opcion<ControlesTema>(v)?.let { w.copy(controles = it) }
    "boton" -> opcion<BotonTema>(v)?.let { w.copy(boton = it) }
    "color-boton" -> opcion<TintaTema>(v)?.let { w.copy(colorBoton = it) }
    "anterior" -> siNo(v)?.let { w.copy(anterior = it) }
    "siguiente" -> siNo(v)?.let { w.copy(siguiente = it) }
    else -> null
}

// Fuera de los límites, el más cercano. Admite «24», «24dp», «24px» y «24%»
private fun numero(v: String, limites: IntRange): Int? =
    Regex("""(-?\d{1,6})(?:\.\d{1,6})?\s*(?:%|dp|px)?""").matchEntire(v.lowercase())?.groupValues?.get(1)?.toInt()?.coerceIn(limites.first, limites.last)

private fun conColor(p: PaletaTema, propiedad: String, valor: String): PaletaTema? {
    if (propiedad == "fondo") {
        val colores = Regex("""(?i)degradado\s*\(([^()]*)\)""").matchEntire(valor)?.groupValues?.get(1)?.split(',') ?: listOf(valor)
        if (colores.size > MAXIMO_COLORES_DEGRADADO) return null
        val leidos = colores.mapNotNull(::colorConGato)
        return if (leidos.size == colores.size) p.copy(fondo = leidos) else null
    }
    val c = colorConGato(valor) ?: return null
    return when (propiedad) {
        "acento" -> p.copy(acento = c)
        "secundario" -> p.copy(secundario = c)
        "terciario" -> p.copy(terciario = c)
        "tarjetas" -> p.copy(tarjetas = c)
        "texto" -> p.copy(texto = c)
        else -> null
    }
}

private fun colorConGato(t: String): Int? = t.trim().takeIf { it.startsWith("#") }?.let(::colorDeHex)

// «parte { propiedad: valor; … }», sin nada dentro de otra cosa. De una pasada: un archivo hecho a propósito no la alarga
private fun bloquesDe(texto: String): List<Pair<String, List<Pair<String, String>>>> {
    var i = 0
    var linea = 1
    fun avanzar(): Char = texto[i++].also { if (it == '\n') linea++ }
    // Hasta uno de `finales`, que también se consume. Los comentarios se saltan y lo que va entre comillas se deja como está
    fun hasta(finales: String): Pair<String, Char?> {
        val s = StringBuilder()
        while (i < texto.length) {
            if (texto.startsWith("/*", i)) {
                val desde = linea
                val fin = texto.indexOf("*/", i + 2)
                if (fin < 0) throw Tropiezo(desde, "un comentario no se cierra con */")
                while (i < fin + 2) avanzar()
                s.append(' ')
                continue
            }
            val c = avanzar()
            if (c == '"') {
                val desde = linea
                while (true) {
                    if (i >= texto.length) throw Tropiezo(desde, "faltan unas comillas para cerrar")
                    val d = avanzar()
                    if (d == '"') break
                    if (d == '\n') throw Tropiezo(desde, "faltan unas comillas para cerrar")
                    s.append(d)
                }
                continue
            }
            if (c in finales) return s.toString().trim() to c
            s.append(c)
        }
        return s.toString().trim() to null
    }

    val bloques = mutableListOf<Pair<String, List<Pair<String, String>>>>()
    while (true) {
        val (parte, abre) = hasta("{}")
        if (abre == null) { if (parte.isEmpty()) return bloques else throw Tropiezo(linea, "falta un «{»") }
        if (abre == '}') throw Tropiezo(linea, "sobra un «}»")
        val valores = mutableListOf<Pair<String, String>>()
        while (true) {
            val (propiedad, dos) = hasta(":;{}")
            if (dos == '}' && propiedad.isEmpty()) break
            if (dos == ';' && propiedad.isEmpty()) continue
            if (dos == null) throw Tropiezo(linea, "falta un «}»")
            if (dos != ':') throw Tropiezo(linea, "falta «:» después de «${limpiarNombreTema(propiedad)}»")
            val (valor, fin) = hasta(";{}")
            if (fin == null) throw Tropiezo(linea, "falta un «}»")
            if (fin == '{') throw Tropiezo(linea, "falta un «;» o un «}» antes de «{»")
            valores += sinAcentos(propiedad) to valor
            if (fin == '}') break
        }
        bloques += sinAcentos(parte) to valores
    }
}

// ---------- Que siempre se pueda leer ----------

private fun canal(c: Int, corrimiento: Int) = c shr corrimiento and 0xFF

internal fun luzDe(c: Int): Double {
    fun lineal(v: Int) = (v / 255.0).let { if (it <= 0.04045) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
    return 0.2126 * lineal(canal(c, 16)) + 0.7152 * lineal(canal(c, 8)) + 0.0722 * lineal(canal(c, 0))
}

// El de WCAG: de 1 (iguales) a 21 (negro y blanco)
internal fun contraste(a: Int, b: Int): Double { val (x, y) = luzDe(a) to luzDe(b); return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05) }

internal fun mezclar(a: Int, b: Int, cuanto: Double): Int {
    fun m(s: Int) = (canal(a, s) + (canal(b, s) - canal(a, s)) * cuanto).toInt().coerceIn(0, 255) shl s
    return (0xFF shl 24) or m(16) or m(8) or m(0)
}

internal const val BLANCO = -1
internal const val NEGRO = 0xFF shl 24
// WCAG: para texto normal, y para lo grande y los íconos
internal const val CONTRASTE_TEXTO = 4.5
internal const val CONTRASTE_ACENTO = 3.0
// La app decide si está de noche por qué tan claro es su fondo: uno que se saliera de aquí la confundiría, y ningún texto se leería
private const val LUZ_MAXIMA_NOCHE = 0.10
private const val LUZ_MINIMA_DIA = 0.70
private const val LUZ_MINIMA_TEXTO_NOCHE = 0.52
private const val LUZ_MAXIMA_TEXTO_DIA = 0.45

private inline fun acercar(c: Int, a: Int, bien: (Int) -> Boolean): Int {
    for (paso in 0..20) { val n = mezclar(c, a, paso / 20.0); if (bien(n)) return n }
    return a
}

internal fun superficieLegible(c: Int, oscuro: Boolean): Int =
    if (oscuro) acercar(c, NEGRO) { luzDe(it) <= LUZ_MAXIMA_NOCHE } else acercar(c, BLANCO) { luzDe(it) >= LUZ_MINIMA_DIA }

// El mismo color, aclarado de noche u oscurecido de día solo hasta que se distinga de todos los fondos
internal fun legibleSobre(c: Int, fondos: List<Int>, oscuro: Boolean, minimo: Double): Int =
    acercar(c, if (oscuro) BLANCO else NEGRO) { n -> fondos.all { contraste(n, it) >= minimo } }

// Un color sacado de la portada, llevado hacia el fondo del tema hasta que el texto se lea encima
internal fun tonoConTexto(c: Int, fondo: Int, texto: Int): Int = acercar(c, fondo) { contraste(texto, it) >= CONTRASTE_TEXTO }

internal fun textoSobre(c: Int): Int = if (contraste(BLANCO, c) >= contraste(NEGRO, c)) BLANCO else NEGRO

// Los colores lisos que salen de la paleta. `sobreTarjeta`: los botones sin elegir dentro de una tarjeta
class SuperficiesTema(
    val fondo: List<Int>, val hundida: Int, val baja: Int, val media: Int, val alta: Int, val masAlta: Int, val brillante: Int,
    val texto: Int, val textoSuave: Int, val borde: Int, val bordeSuave: Int
) {
    val todas: List<Int> get() = fondo + listOf(hundida, baja, media, alta, masAlta, brillante)
}

// `fondoBase` y `textoBase`: los que tendría la app, para lo que el tema no dice. null = no cambia ninguno
fun superficiesDe(p: PaletaTema, fondoBase: Int, textoBase: Int, oscuro: Boolean): SuperficiesTema? {
    if (!p.tieneSuperficies) return null
    val fondos = p.fondo.ifEmpty { listOf(fondoBase) }.map { superficieLegible(it, oscuro) }
    val fondo = fondos.first()
    val pedido = p.texto ?: textoBase
    val tarjeta = superficieLegible(p.tarjetas ?: mezclar(fondo, pedido, 0.09), oscuro)
    // La tarjeta de la app es la superficie más alta de noche, y la penúltima de día (colorTarjeta)
    val alta = if (oscuro) mezclar(tarjeta, fondo, 0.4) else tarjeta
    val masAlta = if (oscuro) tarjeta else mezclar(tarjeta, pedido, 0.04)
    val s = SuperficiesTema(
        fondos, mezclar(fondo, if (oscuro) NEGRO else BLANCO, 0.4), mezclar(tarjeta, fondo, 0.75), mezclar(tarjeta, fondo, 0.6), alta, masAlta,
        mezclar(tarjeta, pedido, 0.08), 0, 0, 0, 0
    )
    // Muchas pantallas deciden si es de noche por el texto: un ámbar medio sobre negro se lee, pero las pintaría de día
    val claro = acercar(pedido, if (oscuro) BLANCO else NEGRO) { if (oscuro) luzDe(it) >= LUZ_MINIMA_TEXTO_NOCHE else luzDe(it) <= LUZ_MAXIMA_TEXTO_DIA }
    val texto = legibleSobre(claro, s.todas, oscuro, CONTRASTE_TEXTO)
    return SuperficiesTema(
        s.fondo, s.hundida, s.baja, s.media, s.alta, s.masAlta, s.brillante, texto,
        legibleSobre(mezclar(texto, tarjeta, 0.25), s.todas, oscuro, CONTRASTE_TEXTO), mezclar(texto, fondo, 0.45), mezclar(texto, fondo, 0.75)
    )
}

// Qué tan tapada va la portada de fondo (0 a 1): lo que pida el tema, y más si con una portada blanca (o negra, de día) no se leería
fun veloLegible(pedido: Float, fondos: List<Int>, texto: Int, oscuro: Boolean): Float {
    val peor = if (oscuro) BLANCO else NEGRO
    var velo = pedido
    while (velo < 1f && fondos.any { contraste(texto, mezclar(peor, it, velo.toDouble())) < CONTRASTE_TEXTO }) velo += 0.05f
    return velo.coerceAtMost(1f)
}

// ---------- De muestra ----------

// Van escritos como los haría cualquiera: también sirven de ejemplo al compartirlos
val TEMAS_DE_MUESTRA: List<TemaPropio> by lazy {
    listOf(
        """tema { version: 1; nombre: "Xochimilco"; autor: "Nepantla" }
           color { acento: #FF9EB5; secundario: #7FD6B8; terciario: #FFD27A }
           noche { fondo: degradado(#0B2A2B, #0A1B1F); tarjetas: #14393A; texto: #E6F5EF }
           dia { acento: #B4235A; secundario: #1F6F5C; terciario: #8A5A00; fondo: degradado(#E3F6EF, #FBEFF3); tarjetas: #D2EBE2; texto: #0F2E2A }""",
        """tema { version: 1; nombre: "Cempasúchil"; autor: "Nepantla" }
           color { acento: #FF9A1F; secundario: #C77DFF; terciario: #FFD166 }
           noche { fondo: degradado(#1F0D2B, #120816); tarjetas: #33183F; texto: #FFEBD2 }
           dia { acento: #B34700; secundario: #7B2FA8; fondo: #FFF3DF; tarjetas: #FFE3B8; texto: #341A05 }""",
        """tema { version: 1; nombre: "Talavera"; autor: "Nepantla" }
           color { acento: #8FB8FF; secundario: #F2C14E }
           noche { fondo: #0A1633; tarjetas: #152752; texto: #EAF1FF }
           dia { acento: #1D4ED8; secundario: #8A6100; fondo: #F7FAFF; tarjetas: #DFEAFF; texto: #0B1B45 }
           letra { tipo: serifa }
           formas { esquinas: 10 }""",
        """tema { version: 1; nombre: "Terminal"; autor: "Nepantla" }
           color { acento: #39FF6A }
           noche { fondo: #000000; tarjetas: #0D140E; texto: #C9F7D3 }
           dia { acento: #006B24; fondo: #F2F6F0; tarjetas: #DDE8DA; texto: #0C1F10 }
           letra { tipo: maquina; tamano: 95% }
           formas { esquinas: 0 }
           portada { velo: 85%; desenfoque: 20 }""",
        // Sin acento: lo sigue poniendo la portada
        """tema { version: 1; nombre: "Obsidiana"; autor: "Nepantla" }
           noche { fondo: degradado(#17141C, #08070A); tarjetas: #231F2B; texto: #EFEAF7 }
           dia { fondo: #F3F1F6; tarjetas: #E3DFEA; texto: #1C1824 }
           formas { esquinas: 30 }"""
    ).mapNotNull(::temaIncluido)
}

// Uno nuestro con algo mal escrito no se ofrece: así lo nota la prueba que los cuenta
private fun temaIncluido(texto: String): TemaPropio? = (leerTema(texto.trimIndent()) as? LecturaTema.Bien)?.takeIf { it.saltado.isEmpty() }?.tema

// El primero de la lista (Andrew, 27 dic 2026)
val TEMA_ZOE: TemaPropio by lazy {
    temaIncluido(
        """tema { version: 1; nombre: "ZoeTheme"; autor: "Nepantla" }
           color { acento: #C9A0FF; secundario: #F0A6E8; terciario: #9DB2FF }
           noche { fondo: degradado(#24123D, #130A24); tarjetas: #38205C; texto: #F5ECFF }
           dia { acento: #7A35C9; secundario: #A3328F; terciario: #4553C4; fondo: degradado(#F3E8FF, #FDF7FF); tarjetas: #E6D3FB; texto: #2A1147 }
           formas { esquinas: 28 }
           reproductor { fondo: degradado }"""
    )!!
}

val TEMAS_INCLUIDOS: List<TemaPropio> by lazy { listOf(TEMA_ZOE) + VARIANTES + TEMAS_DE_MUESTRA }

// Pedidos por Andrew: el aire de otras apps, en colores y acomodo. Sin sus logos, íconos ni tipografías, que son suyos
val VARIANTES: List<TemaPropio> by lazy {
    listOf(
        """tema { version: 1; nombre: "NepantlaFy"; autor: "Nepantla"; modo: noche }
           color { acento: #1ED760 }
           noche { fondo: #121212; tarjetas: #242424; texto: #FFFFFF }
           dia { acento: #11823B; fondo: #FFFFFF; tarjetas: #EDEDED; texto: #121212 }
           formas { esquinas: 10 }
           portada { velo: 100% }
           reproductor {
             barra: linea; indicador: punto; grosor: 4; color-barra: texto;
             controles: sueltos; boton: circulo; color-boton: texto; aleatorio: junto;
             portada: tarjeta; fondo: degradado; titulo: izquierda; insignia: no; margen: 24; esquinas: 8;
             encabezado: cerrar contexto mas;
             acomodo: titulos(24) favorita, barra, transcurrido espacio duracion,
               aleatorio anterior reproducir(72) siguiente repetir, salida letra espacio compartir fila
           }
           mini { estilo: flotante; esquinas: 8; barra: abajo; botones: sueltos; piezas: portada textos salida favorita reproducir; portada: 40; fondo: portada }
           navegacion { fondo: liso; indicador: no; color: texto; pestanas: inicio buscar biblioteca ajustes; nombre-biblioteca: "Tu biblioteca" }
           inicio {
             encabezado: perfil saludo juntos; titulos: grandes; portadas: 148; mezclas: tarjetas;
             secciones: encabezado accesos hechas vuelve nuevas mezclas audiolibros
           }
           biblioteca { secciones: fichas; filas: lisas; portada: 48; esquinas-portada: 4; boton: no }
           notificacion { botones: aleatorio anterior reproducir siguiente favorita }
           album { portada: 62%; esquinas: 4; fondo: degradado; titulo: izquierda; botones: circulo; filas: lisas; numeros: no; duracion: no }""",
        """tema { version: 1; nombre: "NepantlaBuz"; autor: "Nepantla" }
           color { acento: #4AA3FF }
           noche { fondo: #0B0B0D; tarjetas: #1B1B1F; texto: #FFFFFF }
           dia { acento: #0B5FBF; fondo: #FFFFFF; tarjetas: #F0F0F2; texto: #0B0B0D }
           formas { esquinas: 6 }
           portada { velo: 100% }
           reproductor {
             barra: linea; indicador: punto; grosor: 2; color-barra: texto;
             controles: sueltos; boton: circulo; color-boton: texto; aleatorio: junto;
             portada: tarjeta; fondo: liso; titulo: centro; insignia: no; margen: 28; esquinas: 4;
             encabezado: cerrar contexto mas;
             acomodo: titulos(24), calidad, barra, transcurrido espacio duracion,
               aleatorio anterior reproducir(70) siguiente repetir, favorita agregar letra salida fila
           }
           mini { estilo: pegado; esquinas: 0; barra: arriba; botones: sueltos; piezas: portada textos salida favorita agregar reproducir; portada: 44; fondo: liso }
           navegacion { fondo: liso; indicador: no; color: texto; pestanas: inicio radio biblioteca buscar ajustes; nombre-inicio: "Descubrir"; nombre-biblioteca: "Mi música" }
           inicio {
             encabezado: saludo juntos perfil; saludo: nombre; titulos: grandes; portadas: 156; mezclas: tarjetas;
             secciones: encabezado nuevas hechas vuelve mezclas audiolibros
           }
           biblioteca { secciones: texto; filas: lineas; portada: 48; esquinas-portada: 2; boton: no }
           notificacion { botones: favorita anterior reproducir siguiente }
           album { portada: 66%; esquinas: 4; fondo: liso; botones: lleno; filas: lineas }""",
        """tema { version: 1; nombre: "NepantlaMusic"; autor: "Nepantla" }
           color { acento: #FF4E6B }
           noche { fondo: #000000; tarjetas: #1C1C1E; texto: #FFFFFF }
           dia { acento: #E0213F; fondo: #FFFFFF; tarjetas: #F2F2F7; texto: #000000 }
           formas { esquinas: 14 }
           portada { velo: 100% }
           reproductor {
             barra: linea; indicador: ninguno; grosor: 8; color-barra: texto;
             controles: sueltos; boton: solo; color-boton: texto; aleatorio: abajo;
             portada: tarjeta; pausa: encoge; fondo: portada; titulo: izquierda; insignia: no; margen: 28; esquinas: 12;
             encabezado: espacio cerrar espacio;
             acomodo: titulos(22) favorita(44) mas(44), barra, transcurrido calidad restante,
               anterior(72) reproducir(84) siguiente(72), volumen, aleatorio letra salida fila repetir
           }
           mini { estilo: flotante; esquinas: 28; barra: oculta; botones: sueltos; piezas: portada textos reproducir siguiente; portada: 44 }
           navegacion { estilo: flotante; indicador: no; pestanas: inicio radio biblioteca ajustes buscar }
           inicio {
             encabezado: saludo juntos perfil; saludo: nombre; titulos: grandes; portadas: 164; mezclas: tarjetas;
             secciones: encabezado mezclas vuelve nuevas hechas audiolibros
           }
           biblioteca { secciones: texto; filas: lineas; portada: 48; esquinas-portada: 6; boton: no }
           notificacion { botones: anterior reproducir siguiente favorita }
           album { portada: 74%; esquinas: 12; fondo: liso; botones: par; filas: lineas; duracion: no }"""
    ).mapNotNull(::temaIncluido)
}
