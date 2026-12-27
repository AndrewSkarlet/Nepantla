package com.project.nepantla.red

import com.project.nepantla.SinBiblioteca
import com.project.nepantla.Sincronizacion
import com.project.nepantla.textoAlConectar
import com.project.nepantla.textoSinBiblioteca
import com.project.nepantla.textoSincronizacion
import com.project.nepantla.EstadoTelefonos
import com.project.nepantla.Telefono
import com.project.nepantla.codigoCompleto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.InetAddress

// Nepantla Red #1: lo que ve la pantalla «Conectar teléfonos»
class ConexionRedTest {
    private val sala = "s".repeat(43)
    private val bib = setOf(Permiso.BIBLIOTECA)
    private val con = setOf(Permiso.CONTROL)
    private fun foto(d: DatosRed, vararg c: Pair<String, FotoRed.Conectado>, codigos: Map<Permiso, String> = emptyMap(), direcciones: List<Direccion> = emptyList()) =
        FotoRed(datos = d, conectados = c.toMap(), codigos = codigos, direcciones = direcciones)
    private fun estado(f: FotoRed) = estadoDe(f, EstadoTelefonos(disponible = true))

    @Test
    fun cada_teléfono_sale_en_su_sitio() {
        val d = DatosRed(compartir = true, controlable = true, emparejados = listOf(Emparejado(sala, "Sala", leDejo = bib, meDeja = bib + con, quiero = bib + con)))
        val t = Telefono(sala, "Sala")
        val lejos = estado(foto(d))
        assertEquals(listOf(t), lejos.emparejados)
        assertTrue("emparejado no es conectado", lejos.invitados.isEmpty() && lejos.biblioteca == null && lejos.controlando == null)
        val cerca = estado(foto(d, sala to FotoRed.Conectado("Sala", quiere = bib, deja = bib + con)))
        assertEquals(listOf(listOf(t), t, t, setOf(sala)), listOf(cerca.invitados, cerca.biblioteca, cerca.controlando, cerca.conectados))
        // Dejó de compartir y de dejarse controlar, pero sigue oyendo
        val menos = estado(foto(d, sala to FotoRed.Conectado("Sala", quiere = bib, deja = emptySet())))
        assertEquals(listOf(t), menos.invitados)
        assertTrue(menos.biblioteca == null && menos.controlando == null)
        // Solo control: su música se ve, y el que suena no lo cuenta entre los que escuchan la suya
        val manda = estado(foto(DatosRed(emparejados = listOf(Emparejado(sala, "Sala", meDeja = bib + con, quiero = con))), sala to FotoRed.Conectado("Sala", emptySet(), bib + con)))
        assertTrue(manda.biblioteca == t && manda.bibliotecaPorControl && !cerca.bibliotecaPorControl)
        assertTrue(estado(foto(DatosRed(compartir = true, controlable = true, emparejados = listOf(Emparejado(sala, "Sala", leDejo = con))), sala to FotoRed.Conectado("Sala", bib + con, emptySet()))).invitados.isEmpty())
        // «Solo compartir»
        assertNull(estado(foto(d.copy(soloCompartir = true), sala to FotoRed.Conectado("Sala", bib, bib))).biblioteca)
    }

    // El volumen funcionaba con la versión nueva solo en el que controla, pero la biblioteca la pide en los dos, y no se decía nada
    @Test
    fun si_al_controlar_no_llega_su_musica_se_dice_por_que() {
        val d = DatosRed(emparejados = listOf(Emparejado(sala, "Sala", meDeja = con, quiero = con)))
        fun falta(d: DatosRed, deja: Set<Permiso>, dicho: Boolean = true) = estado(foto(d, sala to FotoRed.Conectado("Sala", emptySet(), deja, dicho))).sinBiblioteca
        assertEquals("una versión anterior solo deja controlar", SinBiblioteca.OTRA_VERSION, falta(d, con))
        assertNull("la nueva", falta(d, bib + con))
        assertEquals(SinBiblioteca.SOLO_COMPARTIR, falta(d.copy(soloCompartir = true), bib + con))
        assertNull("recién conectado: aún no lo dice", falta(d, con, dicho = false))
        assertNull("sin controlar a nadie", falta(DatosRed(), con))
        assertTrue("Sala" in textoSinBiblioteca(SinBiblioteca.OTRA_VERSION, "Sala"))
    }

    @Test
    fun la_sincronizacion_se_cuenta() {
        fun t(p: Sincronizacion.Paso, avance: Float = 0f, n: Int = 0) = textoSincronizacion(Sincronizacion("Sala", p, avance, n))
        assertEquals("Sincronizando la música de Sala", t(Sincronizacion.Paso.COPIANDO))
        assertEquals("Sincronizando la música de Sala · 42\u00A0%", t(Sincronizacion.Paso.COPIANDO, 0.42f))
        assertEquals("Música de Sala al día · 1200 pistas", t(Sincronizacion.Paso.AL_DIA, n = 1200))
        assertTrue("otra vez" in t(Sincronizacion.Paso.REINTENTANDO))
    }

    @Test
    fun los_interruptores_siguen_al_codigo() {
        val e = estado(foto(DatosRed(compartir = true), codigos = mapOf(Permiso.BIBLIOTECA to "048219")))
        assertTrue(codigoCompleto(e.codigoParaCompartir!!) && e.codigoParaControlar == null && e.disponible)
        fun en(puerto: Int) = estado(foto(DatosRed(), direcciones = listOf(Direccion(InetAddress.getByName("192.168.1.5"), puerto)))).direccion
        assertEquals("con el puerto de siempre basta la IP", listOf("192.168.1.5", "192.168.1.5:5000"), listOf(en(PUERTO_RED), en(5000)))
        assertEquals(PUERTO_RED, direccionDeTexto(en(PUERTO_RED))?.puerto)
    }

    @Test
    fun los_avisos_dicen_que_hacer() {
        assertEquals("Conectado con Sala", textoDe(Resultado.Listo("Sala")))
        assertTrue("30 s" in textoDe(Resultado.Espera(30)))
        assertTrue("2 min" in textoDe(Resultado.Espera(61)))
    }

    @Test
    fun las_canciones_del_otro_se_ven_en_la_fila_pero_no_en_las_listas() {
        val mia = com.project.nepantla.cancion(1, "a", "x", "y"); val suya = com.project.nepantla.cancion(-7, "b", "x", "z")
        val d = com.project.nepantla.DatosBiblioteca.desde(listOf(mia), emptyList())
        val con = d.conAjenas(mapOf(-7L to suya))
        assertEquals(suya, con.porId[-7L])
        assertEquals(listOf(listOf(mia), 1, setOf(1L)), listOf(con.canciones, con.albumes.size, con.porIdPropias.keys))
        assertEquals("al dejar de controlar, se van", setOf(1L), con.conAjenas(emptyMap()).porId.keys)
        assertTrue(d.conAjenas(emptyMap()) === d)
    }

    @Test
    fun la_calidad_de_una_cancion_de_otro_telefono_sale_de_su_ficha() {
        fun info(formato: String, bits: Int?, hz: Int?) = com.project.nepantla.infoDe(formato, bits, hz).let { "${it.formato} ${it.detalle} ${it.categoria}" }
        assertEquals("FLAC 24-bit · 96 kHz HR", info("FLAC", 24, 96_000))
        assertEquals("FLAC 16-bit · 44.1 kHz SQ", info("FLAC", 16, 44_100))
        assertEquals("Opus 48 kHz LOSSY", info("Opus", 16, 48_000))
        assertEquals("DSD  DSD", info("DSD", null, null))
    }

    @Test
    fun el_nucleo_no_usa_android() {
        // Para que una versión de PC pueda usarlo tal cual
        val deAndroid = setOf("PiezasAndroid.kt", "ConexionRed.kt", "ServicioRed.kt", "TocadorAndroid.kt", "ReproductorRemoto.kt", "ControlRemoto.kt", "BaseRed.kt", "BibliotecaRemota.kt", "ProveedorRemoto.kt", "EnviosRed.kt", "TemporalesRed.kt", "FiestaRed.kt")
        for (f in File("src/main/java/com/project/nepantla/red").listFiles()!!.filter { it.name !in deAndroid })
            assertTrue(f.name, f.readLines().none { it.startsWith("import android") || it.startsWith("import com.project") })
    }

    @Test
    fun lo_emparejado_no_va_en_las_copias_de_seguridad() {
        for (f in listOf("backup_rules", "data_extraction_rules")) assertTrue(f, "exclude domain=\"sharedpref\" path=\"nepantla_red.xml\"" in File("src/main/res/xml/$f.xml").readText())
    }

    @Test
    fun el_aviso_dice_lo_que_va_a_pasar_al_conectar() {
        val ambos = textoAlConectar(Permiso.BIBLIOTECA, soloCompartir = false)
        assertTrue(ambos.startsWith("Verás su música") && "bajar la tuya" in ambos)
        // Con «Solo compartir» la suya no se ve: no se promete
        val solo = textoAlConectar(Permiso.BIBLIOTECA, soloCompartir = true)
        assertTrue("Tú no verás la suya" in solo && "bajar tu música" in solo)
        assertEquals("Podrás ver su música y controlar lo que suena en ese teléfono.", textoAlConectar(Permiso.CONTROL, false))
        assertTrue("ver su música" !in textoAlConectar(Permiso.CONTROL, true))
    }
}
