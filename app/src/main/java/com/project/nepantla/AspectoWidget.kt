package com.project.nepantla

// ---------- El widget: qué aspecto le toca con cada tema ----------
//
// Lo que no toca Android (con pruebas en WidgetTest). Un tema que no dice nada de su widget también tiene el suyo: sale de cómo pone el
// reproductor, el mini, las esquinas y la letra. Se dibuja en DibujoWidget.kt.

class AspectoWidget(
    val acomodo: AcomodoWidgetTema, val fondo: FondoReproductorTema, val esquinas: Int, val conPortada: Boolean, val esquinasPortada: Int,
    val centrado: Boolean, val artista: Boolean, val sueltos: Boolean, val botonSolo: Boolean, val botonDeTexto: Boolean,
    val anterior: Boolean, val siguiente: Boolean,
    // El nombre de una letra que ya trae Android: a un widget no se le puede dar una propia, porque lo dibuja la pantalla de inicio
    val familia: String?, val escala: Float
)

private const val ESQUINAS_SIN_TEMA = 28

// `conPortada`: «Portada de fondo», de Apariencia. Apagada, el fondo va liso, menos si el tema pide otro para su widget
fun aspectoDeWidget(t: TemaPropio?, conPortada: Boolean): AspectoWidget {
    val w = t?.widget ?: WidgetTema()
    val r = t?.reproductor ?: ReproductorTema()
    val esquinas = w.esquinas ?: t?.esquinas ?: ESQUINAS_SIN_TEMA
    val sueltos = (w.controles ?: r.controles ?: t?.mini?.botones) == ControlesTema.SUELTOS
    return AspectoWidget(
        acomodo = w.acomodo ?: AcomodoWidgetTema.LADO,
        fondo = w.fondo ?: if (conPortada) r.fondo ?: FondoReproductorTema.PORTADA else FondoReproductorTema.LISO,
        esquinas = esquinas, conPortada = w.portada != false, esquinasPortada = w.esquinasPortada ?: (esquinas * 2 / 3),
        centrado = (w.titulo ?: r.titulo) == TituloTema.CENTRO, artista = w.artista != false,
        sueltos = sueltos, botonSolo = sueltos && (w.boton ?: r.boton) == BotonTema.SOLO, botonDeTexto = (w.colorBoton ?: r.colorBoton) == TintaTema.TEXTO,
        anterior = w.anterior != false, siguiente = w.siguiente != false,
        familia = when (t?.letra) {
            LetraTema.SERIFA -> "serif"
            LetraTema.MAQUINA -> "monospace"
            LetraTema.CURSIVA -> "cursive"
            else -> null
        },
        escala = (t?.tamano ?: 100) / 100f
    )
}

// Los colores que tendría la app con ese tema y esa portada: de ahí se parte
class BaseWidget(val fondo: List<Int>, val tarjeta: Int, val texto: Int, val acento: Int)

// `velo`: qué tan tapada va la portada, de 0 a 1
class ColoresWidget(
    val fondo: List<Int>, val velo: Float, val texto: Int, val textoSuave: Int,
    val principal: Int, val sobrePrincipal: Int, val boton: Int, val sobreBoton: Int
)

// `propios`: los de `widget-noche` o `widget-dia`. Todo se vuelve a revisar para que se lea, también con una portada blanca detrás
fun coloresDeWidget(a: AspectoWidget, base: BaseWidget, propios: PaletaTema, veloPedido: Float, oscuro: Boolean): ColoresWidget {
    val fondo = propios.fondo.ifEmpty { base.fondo }.map { superficieLegible(it, oscuro) }
    val pedido = propios.texto ?: base.texto
    val texto = legibleSobre(pedido, fondo, oscuro, CONTRASTE_TEXTO)
    val conImagen = a.fondo == FondoReproductorTema.PORTADA || a.acomodo == AcomodoWidgetTema.LLENA
    val velo = if (conImagen) veloLegible(veloPedido, fondo, texto, oscuro) else 1f
    val planos = if (conImagen) fondo + fondo.map { mezclar(if (oscuro) BLANCO else NEGRO, it, velo.toDouble()) } else fondo
    val boton = superficieLegible(propios.tarjetas ?: base.tarjeta, oscuro)
    // En su círculo lo que se lee es el ícono de adentro: el acento del tema se queda como es
    val acento = legibleSobre(propios.acento ?: base.acento, if (a.botonSolo) planos else fondo, oscuro, CONTRASTE_ACENTO)
    val principal = if (a.botonDeTexto) texto else acento
    return ColoresWidget(
        fondo, velo, texto, legibleSobre(mezclar(texto, fondo.first(), 0.25), planos, oscuro, CONTRASTE_TEXTO),
        principal, textoSobre(principal), boton, legibleSobre(texto, listOf(boton), oscuro, CONTRASTE_TEXTO)
    )
}

// ---------- Cuál cabe ----------

enum class FormaWidget { CHICA, BARRA, CUADRO, ALTA, CENTRO, LLENA }

// En dp. El acomodo del tema se respeta mientras quepa: en un renglón de íconos solo hay lugar para la barra
fun formaDeWidget(ancho: Int, alto: Int, acomodo: AcomodoWidgetTema): FormaWidget = when {
    alto < 100 -> if (ancho < 200) FormaWidget.CHICA else FormaWidget.BARRA
    acomodo == AcomodoWidgetTema.LLENA -> FormaWidget.LLENA
    acomodo == AcomodoWidgetTema.CENTRO && alto >= 190 -> FormaWidget.CENTRO
    ancho < 220 -> FormaWidget.CUADRO
    else -> FormaWidget.ALTA
}

// El lado de la portada, en dp, con el margen de cada diseño (res/layout/widget_*.xml)
fun ladoDePortada(f: FormaWidget, ancho: Int, alto: Int): Int = when (f) {
    FormaWidget.CHICA, FormaWidget.BARRA -> alto - 16
    FormaWidget.CUADRO -> minOf(alto - 90, ancho - 92)
    // Que quede lugar para los tres botones
    FormaWidget.ALTA -> minOf(alto - 28, ancho - 200)
    FormaWidget.CENTRO -> minOf(alto - 132, ancho - 32)
    FormaWidget.LLENA -> 0
}.coerceIn(0, 260)

// La medida del fondo en píxeles, sin pasarse de `tope`: Android rechaza un widget con imágenes muy grandes
fun medidaDeFondo(ancho: Int, alto: Int, densidad: Float, tope: Int): Pair<Int, Int> {
    val (w, h) = (ancho * densidad).coerceAtLeast(1f) to (alto * densidad).coerceAtLeast(1f)
    val escala = minOf(1f, kotlin.math.sqrt(tope / (w * h)))
    return (w * escala).toInt().coerceAtLeast(1) to (h * escala).toInt().coerceAtLeast(1)
}
