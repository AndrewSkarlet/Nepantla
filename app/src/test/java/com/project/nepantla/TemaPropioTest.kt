package com.project.nepantla

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import androidx.compose.ui.text.font.FontFamily
import com.project.nepantla.ui.theme.GoogleSans
import kotlin.random.Random

// Temas .neptema: lo que se guarda vuelve igual, uno malo se explica y no tira la app, y con cualquier color se puede leer
class TemaPropioTest {
    private fun bien(t: String) = leerTema(t) as LecturaTema.Bien
    private fun mal(t: String) = (leerTema(t) as LecturaTema.Mal).porQue
    private fun c(hex: String) = colorDeHex(hex)!!
    private val cabeza = "tema { version: 1; nombre: \"X\" }\n"

    @Test
    fun de_fabrica_no_cambia_nada() {
        assertNull(TemasUsuario.elegido)
        for (oscuro in listOf(true, false)) {
            val e = if (oscuro) darkColorScheme() else lightColorScheme()
            assertSame(e, conTema(e, oscuro, null))
            assertNull(acentoDeTema(oscuro))
            assertNull(fondoDeTema(oscuro))
            assertNull(fondoCompletoDeTema(null, oscuro, Color.White, 0.55f))
        }
        assertEquals(24f, esquina(24).value, 0f)
    }

    @Test
    fun se_lee_como_css() {
        val l = bien(
            """/* mío */ TEMA { version: 1; nombre: "Llave { y ; punto"; autor: Ana }
               color { acento: #f80; } noche { fondo: degradado(#112233, #000); tarjetas:#223344 } día { texto: #111 }
               letra { tipo: Serifa; tamaño: 110% } formas { esquinas: 8px } portada { velo: 70%; desenfoque: 0 }"""
        )
        val t = l.tema
        assertEquals(emptyList<String>(), l.saltado)
        assertEquals("Llave { y ; punto" to "Ana", t.nombre to t.autor)
        assertEquals(c("#FF8800"), t.paleta(true).acento)
        assertEquals(listOf(c("#112233"), c("#000000")), t.noche.fondo)
        assertEquals(c("#111111"), t.dia.texto)
        assertEquals(listOf(LetraTema.SERIFA, 110, 8, 70, 0), listOf(t.letra, t.tamano, t.esquinas, t.velo, t.desenfoque))
    }

    @Test
    fun lo_guardado_vuelve_igual() {
        for (t in TEMAS_INCLUIDOS + TemaPropio("Solo nombre") + TemaPropio("Con fuente", fuente = "ab".repeat(32))) assertEquals(t, bien(t.aTexto()).tema)
        val json = org.json.JSONArray(TEMAS_DE_MUESTRA.map { it.aTexto() }).toString()
        assertEquals(TEMAS_DE_MUESTRA, TemasUsuario.leerGuardados(json))
        assertEquals(emptyList<TemaPropio>(), TemasUsuario.leerGuardados("no es json"))
        assertEquals(emptyList<TemaPropio>(), TemasUsuario.leerGuardados("[".repeat(200_000)))
    }

    @Test
    fun las_muestras_estan_todas_y_sin_errores() {
        assertEquals(5, TEMAS_DE_MUESTRA.size)
        assertEquals(listOf("NepantlaFy", "NepantlaBuz", "NepantlaMusic"), VARIANTES.map { it.nombre })
        assertEquals("ZoeTheme", TEMAS_INCLUIDOS.first().nombre)
        // Su fondo es de un color, como en las apps que recuerdan: el de NepantlaFy se veía verdoso o azulado según la portada
        assertTrue(VARIANTES.all { it.velo == 100 })
        assertEquals(9, TEMAS_INCLUIDOS.map { it.clave }.toSet().size)
        // Los sencillos no cambian el reproductor
        assertTrue(TEMAS_DE_MUESTRA.all { it.reproductor == ReproductorTema() && it.mini == MiniTema() && it.navegacion == NavegacionTema() })
        assertEquals(5, TEMAS_DE_MUESTRA.map { it.clave }.toSet().size)
        assertTrue(TEMAS_DE_MUESTRA.any { it.paleta(true).acento == null }) // una deja el color de la portada
    }

    @Test
    fun lo_que_no_se_conoce_se_salta_y_se_dice() {
        val l = bien(cabeza + "@import { url: \"http://x\" } noche { fondo: url(http://x); brillo: 3; texto: rojo } color { fondo: #000 } formas { esquinas: 9999 }")
        assertEquals(listOf("@import › url", "noche › fondo", "noche › brillo", "noche › texto", "color › fondo"), l.saltado)
        assertEquals(32, l.tema.esquinas) // fuera de los límites, el más cercano
        assertFalse(l.tema.noche.tieneSuperficies)
    }

    @Test
    fun el_reproductor_se_puede_cambiar() {
        val l = bien(cabeza + "reproductor { barra: Línea; indicador: punto; grosor: 99; color-barra: texto; insignia: Sí; boton: cuadrado; fondo: url(x) } mini { barra: abajo } navegación { etiquetas: no; estilo: flotante }")
        assertEquals(ReproductorTema(barra = BarraTema.LINEA, indicador = IndicadorTema.PUNTO, grosor = 14, colorBarra = TintaTema.TEXTO, insignia = true), l.tema.reproductor)
        assertEquals(MiniTema(barra = BarraMiniTema.ABAJO), l.tema.mini)
        assertEquals(NavegacionTema(EstiloNavegacionTema.FLOTANTE, etiquetas = false), l.tema.navegacion)
        assertEquals(listOf("reproductor › boton", "reproductor › fondo"), l.saltado)
    }

    @Test
    fun los_albumes_se_pueden_cambiar() {
        val l = bien("tema { version: 1; modo: noche } álbum { portada: 5%; esquinas: 4; fondo: liso; título: izquierda; botones: círculo; filas: líneas; números: no; duración: sí } album { filas: x; color: #fff }")
        assertEquals(AlbumTema(40, 4, FondoReproductorTema.LISO, TituloAlbumTema.IZQUIERDA, BotonesAlbumTema.CIRCULO, FilasAlbumTema.LINEAS, numeros = false, duracion = true), l.tema.album)
        assertEquals(ModoDeTema.NOCHE, l.tema.modo)
        assertEquals(listOf("album › filas", "album › color"), l.saltado)
        // Cada variante, el suyo; los sencillos, como la app
        assertEquals(3, VARIANTES.map { it.album }.filter { it.plano }.toSet().size)
        assertTrue((TEMAS_DE_MUESTRA + TEMA_ZOE).all { it.album == AlbumTema() && it.modo == null })
    }

    @Test
    fun la_fuente_solo_puede_ser_una_huella() {
        for (mala in listOf("../../databases/x", "http://x/f.ttf", "AB".repeat(32), "ab".repeat(31))) assertEquals(listOf("letra › fuente"), bien(cabeza + "letra { fuente: \"$mala\" }").saltado)
        assertEquals("ab".repeat(32), bien(cabeza + "letra { fuente: ${"ab".repeat(32)} }").tema.fuente)
    }

    @Test
    fun el_encabezado_se_lee_sobre_cualquier_portada() {
        val azar = Random(11)
        for (t in TEMAS_INCLUIDOS) for (oscuro in listOf(true, false)) {
            val e = conTema(if (oscuro) darkColorScheme() else lightColorScheme(), oscuro, t)
            val texto = e.onSurface.toArgb()
            repeat(300) {
                val tono = tonoConTexto(azar.nextInt() or (0xFF shl 24), e.background.toArgb(), texto)
                assertTrue("${t.nombre} $oscuro ${hexDe(tono)}", contraste(texto, tono) >= CONTRASTE_TEXTO)
            }
        }
    }

    @Test
    fun la_letra_es_google_sans_y_un_tema_la_cambia() {
        val app = letraDeLaApp() // de fábrica
        fun familia(t: TemaPropio?) = letraDeTema(t, app).let { l -> listOf(l.displayLarge, l.titleMedium, l.bodyLarge, l.labelSmall).map { it.fontFamily }.distinct().single() }
        assertEquals(GoogleSans, familia(null))
        assertEquals(GoogleSans, familia(TemaPropio("Sin letra", tamano = 110)))
        assertEquals(FontFamily.Default, familia(TemaPropio("Sistema", letra = LetraTema.SISTEMA)))
        assertEquals(FontFamily.Serif, familia(TemaPropio("Serifa", letra = LetraTema.SERIFA)))
    }

    @Test
    fun uno_malo_dice_por_que() {
        assertTrue("no es un tema" in mal(""))
        assertTrue("no es un tema" in mal("noche { fondo: #000 }"))
        assertTrue("versión más nueva" in mal("tema { version: 2 }"))
        assertTrue("falta su versión" in mal("tema { nombre: \"X\" }"))
        assertTrue("demasiado grande" in mal(" ".repeat(MAXIMO_TEMA + 1)))
        assertEquals("Línea 2: falta un «}»", mal(cabeza + "noche { fondo: #000;"))
        assertEquals("Línea 2: faltan unas comillas para cerrar", mal(cabeza + "noche { fondo: \"#000;"))
        assertTrue("comentario" in mal(cabeza + "/* sin fin"))
        assertTrue("«:»" in mal(cabeza + "noche { fondo #000 }"))
        assertTrue("sobra" in mal(cabeza + "}"))
    }

    @Test
    fun el_nombre_no_trae_sorpresas() {
        assertEquals("abc", limpiarNombreTema(" a\u202Eb\n\"c\\ "))
        assertEquals(40, limpiarNombreTema("a".repeat(500)).length)
        assertEquals("a".repeat(39), limpiarNombreTema("a".repeat(39) + "🎵"))
        assertEquals("Tema sin nombre", bien("tema { version: 1; nombre: \"\u202E\" }").tema.nombre)
        assertEquals("a$EXTENSION_TEMA", nombreDeArchivoTema(TemaPropio("../../a")))
    }

    @Test(timeout = 60_000)
    fun la_basura_nunca_falla_ni_se_atora() {
        val azar = Random(7)
        val piezas = listOf("tema", "noche", "{", "}", ":", ";", "\"", "/*", "*/", "#", "#fff", "degradado(", ")", ",", "version", "1", "\n", " ", "fondo", "🎵", "-99999999999", "%")
        repeat(20_000) { leerTema((if (azar.nextBoolean()) cabeza else "") + List(azar.nextInt(40)) { piezas.random(azar) }.joinToString("")) }
        val bueno = TEMAS_DE_MUESTRA.first().aTexto()
        repeat(5_000) { val b = StringBuilder(bueno); repeat(3) { b.setCharAt(azar.nextInt(b.length), azar.nextInt(0x250).toChar()) }; leerTema(b.toString()) }
        for (p in listOf("{", "}", "\"", "/*", "a{b:c;", "a:", "\"\"", "x{y:1}", "/**/")) leerTema(cabeza + p.repeat((MAXIMO_TEMA - cabeza.length) / p.length))
        leerTema(cabeza + "a{" + (0 until 9_000).joinToString("") { "p$it:1;" } + "}")
    }

    // ---------- Que se lea ----------

    private fun revisar(que: String, s: SuperficiesTema, oscuro: Boolean) {
        for (f in s.todas) {
            assertTrue("$que: el texto en ${hexDe(f)}", contraste(s.texto, f) >= CONTRASTE_TEXTO)
            assertTrue("$que: el texto suave en ${hexDe(f)}", contraste(s.textoSuave, f) >= CONTRASTE_TEXTO)
        }
        // Así decide toda la app si es de noche
        assertEquals(que, oscuro, Color(s.fondo.first()).luminance() < 0.5f)
        assertEquals(que, oscuro, Color(s.texto).luminance() > 0.5f)
    }

    @Test
    fun con_cualquier_color_se_lee() {
        val azar = Random(3)
        fun color() = azar.nextInt() or (0xFF shl 24)
        repeat(4_000) { n ->
            val oscuro = azar.nextBoolean()
            val p = PaletaTema(fondo = List(azar.nextInt(4)) { color() }, tarjetas = if (azar.nextBoolean()) color() else null, texto = color())
            val s = superficiesDe(p, if (oscuro) NEGRO else BLANCO, if (oscuro) BLANCO else NEGRO, oscuro)!!
            revisar("$n $p $oscuro", s, oscuro)
            val a = legibleSobre(color(), s.todas, oscuro, CONTRASTE_ACENTO)
            assertTrue("$n", s.todas.all { contraste(a, it) >= CONTRASTE_ACENTO } && contraste(a, textoSobre(a)) >= CONTRASTE_TEXTO)
            // Con una portada blanca (de noche) o negra (de día) detrás del velo
            val velo = veloLegible(0.4f, s.fondo, s.texto, oscuro)
            assertTrue("$n velo", s.fondo.all { contraste(s.texto, mezclar(if (oscuro) BLANCO else NEGRO, it, velo.toDouble())) >= CONTRASTE_TEXTO })
        }
    }

    @Test
    fun los_colores_que_ya_se_leen_van_tal_cual() {
        val t = TEMAS_DE_MUESTRA.first { it.nombre == "Talavera" }
        val base = darkColorScheme()
        val e = conTema(base, true, t, Color(t.paleta(true).acento!!))
        assertEquals(c("#0A1633"), e.background.toArgb())
        assertEquals(c("#152752"), e.surfaceContainerHighest.toArgb())
        assertEquals(c("#EAF1FF"), e.onSurface.toArgb())
        assertEquals(c("#8FB8FF"), e.primary.toArgb())
        assertEquals(c("#F2C14E"), e.secondary.toArgb())
        // Una estación de radio lleva su propio color
        assertEquals(base.primary, conTema(base, true, t, Color.Red).primary)
        // Un modo que el tema no describe se queda como estaba
        val soloNoche = bien(cabeza + "noche { fondo: #101010 }").tema
        assertEquals(lightColorScheme().background, conTema(lightColorScheme(), false, soloNoche).background)
    }
}
