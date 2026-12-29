package com.project.nepantla

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// El widget: qué aspecto le toca con cada tema, que se lea siempre, y que un .neptema pueda traer el suyo
class WidgetTest {
    private fun bien(t: String) = leerTema(t) as LecturaTema.Bien
    private fun c(hex: String) = colorDeHex(hex)!!
    private val cabeza = "tema { version: 1; nombre: \"X\" }\n"
    private fun de(nombre: String) = TEMAS_INCLUIDOS.first { it.nombre == nombre }

    // Lo que saldría de una portada clara, una oscura y una de color, sin tema
    private fun base(oscuro: Boolean, acento: Int) =
        if (oscuro) BaseWidget(listOf(c("#111114")), c("#2B2633"), c("#EFEAF7"), acento) else BaseWidget(listOf(c("#F6F5F8")), c("#E4E1EA"), c("#1C1824"), acento)

    private fun baseDe(t: TemaPropio, oscuro: Boolean, acento: Int): BaseWidget {
        val b = base(oscuro, acento)
        val p = t.paleta(oscuro)
        val s = superficiesDe(p, b.fondo.first(), b.texto, oscuro) ?: return b
        return BaseWidget(s.fondo, if (oscuro) s.masAlta else s.alta, s.texto, p.acento ?: acento)
    }

    @Test
    fun sin_tema_es_el_de_nepantla() {
        val a = aspectoDeWidget(null, conPortada = true)
        assertEquals(AcomodoWidgetTema.LADO, a.acomodo)
        assertEquals(FondoReproductorTema.PORTADA, a.fondo)
        assertEquals(28, a.esquinas)
        assertFalse(a.sueltos || a.centrado || a.botonSolo || a.botonDeTexto)
        assertTrue(a.conPortada && a.artista && a.anterior && a.siguiente)
        assertNull(a.familia)
        // «Portada de fondo» apagada en Apariencia: también aquí
        assertEquals(FondoReproductorTema.LISO, aspectoDeWidget(null, conPortada = false).fondo)
    }

    @Test
    fun uno_que_no_dice_nada_del_widget_se_lo_da_el_resto_del_tema() {
        val terminal = aspectoDeWidget(de("Terminal"), true)
        assertEquals(0 to "monospace", terminal.esquinas to terminal.familia)
        assertEquals(0, terminal.esquinasPortada)
        assertEquals("serif", aspectoDeWidget(de("Talavera"), true).familia)
        val fy = aspectoDeWidget(de("NepantlaFy"), true)
        assertEquals(FondoReproductorTema.DEGRADADO, fy.fondo)
        assertTrue(fy.sueltos && fy.botonDeTexto && !fy.botonSolo && !fy.centrado)
        assertTrue(aspectoDeWidget(de("NepantlaBuz"), true).centrado)
        assertTrue(aspectoDeWidget(de("NepantlaMusic"), true).botonSolo)
        // Entre los nueve que vienen, y el de siempre, no hay dos iguales
        val vistos = TEMAS_INCLUIDOS.map { t ->
            val a = aspectoDeWidget(t, true)
            val x = coloresDeWidget(a, baseDe(t, true, c("#D0A080")), t.widget.noche, (t.velo ?: 55) / 100f, true)
            listOf(a.fondo, a.esquinas, a.sueltos, x.fondo, x.principal)
        }
        assertEquals(TEMAS_INCLUIDOS.size, vistos.toSet().size)
    }

    @Test
    fun un_neptema_trae_el_suyo() {
        val l = bien(
            cabeza + """widget { acomodo: Llena; fondo: liso; esquinas: 99; portada: no; esquinas-portada: 4; título: centro; artista: no;
                controles: sueltos; boton: solo; color-boton: texto; anterior: no; siguiente: sí }
                widget-noche { fondo: degradado(#102030, #000); acento: #f80; tarjetas: #223344; texto: #fff } widget-día { fondo: #FFFFFF }"""
        )
        assertEquals(emptyList<String>(), l.saltado)
        assertEquals(
            WidgetTema(
                AcomodoWidgetTema.LLENA, FondoReproductorTema.LISO, 40, false, 4, TituloTema.CENTRO, false, ControlesTema.SUELTOS, BotonTema.SOLO, TintaTema.TEXTO, false, true,
                PaletaTema(acento = c("#FF8800"), fondo = listOf(c("#102030"), c("#000000")), tarjetas = c("#223344"), texto = BLANCO), PaletaTema(fondo = listOf(BLANCO))
            ), l.tema.widget
        )
        assertEquals(l.tema, bien(l.tema.aTexto()).tema)
        // Lo suyo manda sobre lo que saldría del tema
        val t = de("NepantlaFy").copy(widget = WidgetTema(fondo = FondoReproductorTema.LISO, controles = ControlesTema.BLOQUES, esquinas = 30))
        val a = aspectoDeWidget(t, true)
        assertEquals(Triple(FondoReproductorTema.LISO, false, 30), Triple(a.fondo, a.sueltos, a.esquinas))
        // Y lo que no se conoce se salta y se dice
        val malo = bien(cabeza + "widget { acomodo: url(x); enlace: \"http://x\"; esquinas: 10 } widget-noche { secundario: #fff; texto: rojo }")
        assertEquals(listOf("widget › acomodo", "widget › enlace", "widget-noche › secundario", "widget-noche › texto"), malo.saltado)
        assertEquals(WidgetTema(esquinas = 10), malo.tema.widget)
    }

    @Test
    fun siempre_se_lee() {
        val azar = kotlin.random.Random(7)
        fun color() = azar.nextInt() or NEGRO
        val raros = List(150) {
            TemaPropio("Raro", widget = WidgetTema(
                acomodo = AcomodoWidgetTema.entries.random(azar), fondo = FondoReproductorTema.entries.random(azar), controles = ControlesTema.entries.random(azar), colorBoton = TintaTema.entries.random(azar),
                noche = PaletaTema(color(), fondo = List(azar.nextInt(4)) { color() }, tarjetas = color(), texto = color()), dia = PaletaTema(color(), fondo = List(azar.nextInt(4)) { color() }, texto = color())
            ), velo = azar.nextInt(40, 101))
        }
        for (t in TEMAS_INCLUIDOS + raros) for (oscuro in listOf(true, false)) for (acento in listOf(BLANCO, NEGRO, c("#808080"), c("#FFE000"), c("#1010C0"))) {
            val a = aspectoDeWidget(t, true)
            val x = coloresDeWidget(a, baseDe(t, oscuro, acento), if (oscuro) t.widget.noche else t.widget.dia, (t.velo ?: 55) / 100f, oscuro)
            // Con una portada blanca de noche, o negra de día, detrás
            val detras = x.fondo + x.fondo.map { mezclar(if (oscuro) BLANCO else NEGRO, it, x.velo.toDouble()) }
            for (f in detras) {
                assertTrue("${t.nombre} título", contraste(x.texto, f) >= CONTRASTE_TEXTO - 0.01)
                assertTrue("${t.nombre} artista", contraste(x.textoSuave, f) >= CONTRASTE_TEXTO - 0.01)
                if (a.botonSolo || f in x.fondo) assertTrue("${t.nombre} botón", contraste(x.principal, f) >= CONTRASTE_ACENTO - 0.01)
            }
            assertTrue(contraste(x.sobrePrincipal, x.principal) >= CONTRASTE_TEXTO)
            assertTrue(contraste(x.sobreBoton, x.boton) >= CONTRASTE_TEXTO)
        }
    }

    @Test
    fun cada_medida_tiene_un_diseno_que_cabe() {
        assertEquals(FormaWidget.CHICA, formaDeWidget(130, 56, AcomodoWidgetTema.LLENA))
        assertEquals(FormaWidget.BARRA, formaDeWidget(276, 56, AcomodoWidgetTema.CENTRO))
        assertEquals(FormaWidget.CUADRO, formaDeWidget(130, 130, AcomodoWidgetTema.LADO))
        assertEquals(FormaWidget.ALTA, formaDeWidget(276, 130, AcomodoWidgetTema.CENTRO))
        assertEquals(FormaWidget.CENTRO, formaDeWidget(276, 240, AcomodoWidgetTema.CENTRO))
        assertEquals(FormaWidget.LLENA, formaDeWidget(130, 130, AcomodoWidgetTema.LLENA))
        for (acomodo in AcomodoWidgetTema.entries) for (ancho in 0..800 step 10) for (alto in 0..800 step 10) {
            val lado = ladoDePortada(formaDeWidget(ancho, alto, acomodo), ancho, alto)
            assertTrue("$ancho × $alto: $lado", lado == 0 || lado <= alto && lado <= ancho || alto < 100)
            val (w, h) = medidaDeFondo(ancho, alto, 3.5f, 500_000)
            assertTrue(w >= 1 && h >= 1 && w.toLong() * h <= 500_000)
        }
    }

    // Un id que falte en un diseño hace que Android no muestre el widget, y solo se vería en el teléfono
    @Test
    fun los_disenos_solo_usan_lo_que_un_widget_acepta() {
        val carpeta = File("src/main/res/layout")
        val textos = File(carpeta, "widget_textos.xml").readText()
        val botones = File(carpeta, "widget_botones.xml").readText()
        for (f in FormaWidget.entries) {
            val x = File(carpeta, "widget_${f.name.lowercase()}.xml").readText()
            assertEquals(f.name, setOf("FrameLayout", "LinearLayout", "ImageView", "TextView", "include"), Regex("<([A-Za-z.]+)").findAll(x + textos + botones).map { it.groupValues[1] }.toSet())
            assertTrue("$f: fondo y botones", "@+id/widget_fondo" in x && "@layout/widget_botones" in x && "android:clipToOutline=\"true\"" in x)
            assertEquals("$f: portada", f != FormaWidget.LLENA, "@+id/widget_portada" in x)
            assertEquals("$f: textos", f != FormaWidget.CHICA, "@layout/widget_textos" in x)
            assertEquals("$f: columna", f == FormaWidget.ALTA || f == FormaWidget.LLENA, "@+id/widget_columna" in x)
        }
        assertNotEquals("", textos)
    }
}
