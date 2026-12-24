package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

// 0.16.0 #3: importar y exportar Equalizer APO / AutoEq
class ApoEqTest {
    private val autoeq = File("src/test/resources/autoeq")
    private fun leer(nombre: String) = File(autoeq, nombre).readText()
    private fun ok(texto: String) = ApoEq.importar(texto).also { assertTrue("${it.errores}", it.ok) }.valor!!
    private fun errores(texto: String) = ApoEq.importar(texto).also { assertNull(it.valor) }.errores

    // ----- AutoEq reales -----

    @Test
    fun importa_los_archivos_reales_de_autoeq() {
        val archivos = autoeq.listFiles { f -> f.name.endsWith("ParametricEQ.txt") }!!
        assertEquals(4, archivos.size)
        for (f in archivos) {
            val r = ApoEq.importar(f.readText())
            assertTrue("${f.name}: ${r.errores}", r.ok)
            val p = r.valor!!.perfil
            assertEquals(f.name, ModoEq.PARAMETRICO, p.modo)
            assertFalse("${f.name}: AutoEq trae Preamp", p.preampAutomatico)
            assertEquals(f.name, 10, p.bandas.size)
            assertTrue(p.bandas.all { it.activa })
            assertTrue(validarPerfilEq(p).isEmpty())
            assertNull("AutoEq no trae nombre", r.valor!!.nombre)
            assertTrue(r.valor!!.avisos.isEmpty())
        }
    }

    @Test
    fun hd_600_valor_por_valor() {
        val p = ok(leer("Sennheiser_HD_600_ParametricEQ.txt")).perfil
        assertEquals(-6.3, p.preampDb, 0.0)
        assertEquals(BandaEq(TipoFiltroEq.SHELF_BAJO, 105.0, 0.70, null, 6.5), p.bandas[0])
        assertEquals(BandaEq(TipoFiltroEq.PICO, 125.0, 0.55, null, -2.7), p.bandas[1])
        assertEquals(BandaEq(TipoFiltroEq.SHELF_ALTO, 10_000.0, 0.70, null, -3.1), p.bandas[5])
        assertEquals(BandaEq(TipoFiltroEq.PICO, 5433.0, 5.70, null, -1.2), p.bandas.last())
    }

    @Test
    fun los_reales_van_y_vuelven_iguales() {
        for (f in autoeq.listFiles { f -> f.name.endsWith("ParametricEQ.txt") }!!) {
            val p = ok(f.readText()).perfil
            val de_vuelta = ok(ApoEq.exportar(p, "AutoEq ${f.name}"))
            assertEquals(f.name, p, de_vuelta.perfil)
            assertEquals("AutoEq ${f.name}", de_vuelta.nombre)
        }
    }

    @Test
    fun rechaza_el_graphiceq_de_autoeq() {
        assertEquals("GRAFICO_APO_NO_ADMITIDO", errores(leer("Sennheiser_HD_600_GraphicEQ.txt")).single().codigo)
    }

    // ----- Ida y vuelta de perfiles de Nepantla -----

    @Test
    fun ida_y_vuelta_de_los_ocho_tipos() {
        val p = PerfilEq(
            preampAutomatico = false, preampDb = -7.25,
            bandas = listOf(
                BandaEq(TipoFiltroEq.PICO, 1000.0, 1.41, null, -3.5),
                BandaEq(TipoFiltroEq.SHELF_BAJO, 105.0, 0.7071067811865476, null, 4.0),
                BandaEq(TipoFiltroEq.SHELF_ALTO, 9500.0, 0.5, null, -2.0, activa = false),
                BandaEq(TipoFiltroEq.PASO_BAJO, 18000.0, 0.7071067811865476),
                BandaEq(TipoFiltroEq.PASO_ALTO, 25.0, 0.9),
                BandaEq(TipoFiltroEq.PASO_BANDA, 2500.0, 2.0),
                BandaEq(TipoFiltroEq.NOTCH, 60.0, 30.0),
                BandaEq(TipoFiltroEq.PASO_TODO, 300.0, 0.6)
            )
        )
        val texto = ApoEq.exportar(p, "Mis audífonos")
        assertTrue(texto, "Filter 3: OFF HSC Fc 9500 Hz Gain -2 dB Q 0.5" in texto)
        assertTrue(texto, "Filter 7: ON NO Fc 60 Hz Q 30" in texto)
        assertTrue(texto, "Preamp: -7.25 dB" in texto)
        val r = ok(texto)
        assertEquals(p, r.perfil)
        assertEquals("Mis audífonos", r.nombre)
    }

    @Test
    fun ida_y_vuelta_del_grafico_apagado_y_automatico() {
        val p = PerfilEq(activo = false, modo = ModoEq.GRAFICO, graficoDb = listOf(1.0, -2.5, 3.0, 0.0, 12.0, -12.0, 0.5, 0.0, 0.0, 0.0, 0.0, 4.0))
        val texto = ApoEq.exportar(p)
        assertFalse("automático: sin línea Preamp", texto.lines().any { it.startsWith("Preamp") })
        assertTrue(texto, "Filter 12: ON PK Fc 14000 Hz Gain 4 dB Q 1.71" in texto)
        val r = ok(texto)
        assertEquals(p, r.perfil)
        assertTrue(r.avisos.single().contains("automático"))
    }

    @Test
    fun un_grafico_de_10_bandas_exportado_antes_vuelve_como_grafico() {
        val db = listOf(6.0, 6.0, 6.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, -3.0)
        val texto = "# Nepantla-modo: GRAFICO\n" + db.mapIndexed { i, g -> "Filter ${i + 1}: ON PK Fc ${CENTROS_10_BANDAS_EQ[i]} Hz Gain $g dB Q $Q_10_BANDAS_EQ" }.joinToString("\n")
        val p = ok(texto).perfil
        assertEquals(ModoEq.GRAFICO, p.modo)
        assertEquals(aDoceBandas(db), p.graficoDb)
        assertTrue(p.bandas.isEmpty())
    }

    @Test
    fun ida_y_vuelta_de_un_shelf_con_pendiente() {
        val p = PerfilEq(bandas = listOf(BandaEq(TipoFiltroEq.SHELF_BAJO, 120.0, 0.7071067811865476, pendiente = 0.5, gananciaDb = 6.0)))
        val texto = ApoEq.exportar(p)
        // APO recibe la Q equivalente; la pendiente vuelve por la pista de Nepantla
        val q = ApoEq.qDePendiente(0.5, 6.0)
        assertTrue(texto, "Q ${java.math.BigDecimal(q.toString()).toPlainString()}" in texto)
        assertEquals(p, ok(texto).perfil)
        // Sin la pista (p. ej. editado en APO): el mismo filtro, expresado con Q
        val sinPista = texto.lines().filterNot { it.startsWith("# Nepantla-banda") }.joinToString("\n")
        val b = ok(sinPista).perfil.bandas.single()
        assertNull(b.pendiente)
        assertEquals(q, b.q, 1e-12)
    }

    // ----- Variantes del formato -----

    @Test
    fun variantes_que_se_aceptan() {
        val r = ok("""
            # comentario
            Device: Realtek Speakers
            Channel: all
            preamp: -3 dB
            Preamp: -1.5
            Filter: ON PK Fc 1000 Hz Gain 2 dB BW Oct 1
            Filter2: on peq fc 200 gain -1 q 2
            Filter 3: OFF LP Fc 15000 Hz
            Filter 4: ON HP Fc 30 Hz
            Filter 5: ON LSC Fc 100 Hz Gain 3 dB
        """.trimIndent())
        val p = r.perfil
        assertEquals("los Preamp se suman, como en APO", -4.5, p.preampDb, 0.0)
        assertEquals(ApoEq.qDeOctavas(1.0), p.bandas[0].q, 0.0)
        assertEquals(1.4142135623730951, p.bandas[0].q, 1e-12)
        assertEquals(BandaEq(TipoFiltroEq.PICO, 200.0, 2.0, null, -1.0), p.bandas[1])
        assertEquals(BandaEq(TipoFiltroEq.PASO_BAJO, 15000.0, Q_BUTTERWORTH, activa = false), p.bandas[2])
        assertEquals(TipoFiltroEq.PASO_ALTO, p.bandas[3].tipo)
        assertEquals("shelf sin Q: 0.7071", Q_BUTTERWORTH, p.bandas[4].q, 0.0)
        assertEquals(2, r.avisos.size)
        // Fin de línea de Windows y BOM
        assertEquals(1, ok("\uFEFFPreamp: -1 dB\r\nFilter 1: ON PK Fc 100 Hz Gain 1 dB Q 1\r\n").perfil.bandas.size)
    }

    // ----- Mal formados: error claro con su línea y nada a medias -----

    @Test
    fun errores_con_su_linea() {
        fun uno(texto: String, codigo: String, linea: Int) {
            val e = errores(texto)
            assertTrue("$texto → $e", e.any { it.codigo == codigo && it.linea == linea })
            assertTrue(e.first().mensaje.startsWith("Línea"))
        }
        uno("Filter 1: ON XYZ Fc 100 Hz Gain 1 dB Q 1", "TIPO_DESCONOCIDO", 1)
        uno("Preamp: -1 dB\nFilter 1: ON LS Fc 100 Hz Gain 1 dB", "TIPO_NO_ADMITIDO", 2)
        uno("Filter 1: ON HS 12dB Fc 8000 Hz Gain 1 dB", "TIPO_NO_ADMITIDO", 1)
        uno("Filter 1: ON PK Gain 1 dB Q 1", "FALTA_PARAMETRO", 1)
        uno("Filter 1: ON PK Fc 100 Hz Q 1", "FALTA_PARAMETRO", 1)
        uno("Filter 1: ON NO Fc 60 Hz", "FALTA_PARAMETRO", 1)
        uno("Filter 1: ON PK Fc 1,5k Hz Gain 1 dB Q 1", "NUMERO_INVALIDO", 1)
        uno("Filter 1: ON PK Fc 100 Hz Gain 1 dB Q 1 Foo 2", "LINEA_INVALIDA", 1)
        uno("Filter 1: MAYBE PK Fc 100 Hz", "LINEA_INVALIDA", 1)
        uno("Preamp: mucho", "NUMERO_INVALIDO", 1)
        uno("hola mundo", "LINEA_INVALIDA", 1)
        uno("Channel: L", "CANALES_NO_ADMITIDOS", 1)
        uno("Include: otro.txt", "COMANDO_NO_ADMITIDO", 1)
        uno("Volumen: 3", "LINEA_INVALIDA", 1)
        uno("Filter 1: ON PK Fc 100 Hz Gain 1 dB BW Oct 0", "FUERA_DE_RANGO", 1)
    }

    @Test
    fun junta_todos_los_errores_del_archivo() {
        val e = errores("Filter 1: ON XYZ Fc 1 Hz\nFilter 2: ON PK Fc 100 Hz Gain 40 dB Q 1\nbasura")
        assertEquals(listOf(1, 3, 2), e.map { it.linea })
        assertEquals(listOf("TIPO_DESCONOCIDO", "LINEA_INVALIDA", "FUERA_DE_RANGO"), e.map { it.codigo })
    }

    @Test
    fun vacio_o_sin_filtros() {
        assertEquals("SIN_FILTROS", errores("").single().codigo)
        assertEquals("SIN_FILTROS", errores("# solo un comentario\n\nDevice: x").single().codigo)
        // Solo Preamp: un perfil válido (sin bandas)
        assertEquals(-3.0, ok("Preamp: -3 dB").perfil.preampDb, 0.0)
    }

    // ----- Límites -----

    @Test
    fun hasta_16_filtros() {
        val linea = { n: Int -> "Filter $n: ON PK Fc ${100 * n} Hz Gain 1 dB Q 1" }
        assertEquals(16, ok((1..16).joinToString("\n") { linea(it) }).perfil.bandas.size)
        val e = errores((1..17).joinToString("\n") { linea(it) })
        assertEquals("DEMASIADAS_BANDAS", e.single().codigo)
        assertTrue(e.single().mensaje.contains("17"))
        // Los apagados también cuentan (se conservan como bandas inactivas)
        assertEquals("DEMASIADAS_BANDAS", errores((1..17).joinToString("\n") { linea(it).replace("ON", "OFF") }).single().codigo)
    }

    @Test
    fun rangos_iguales_que_el_motor() {
        assertTrue(ApoEq.importar("Filter 1: ON PK Fc 20 Hz Gain -15 dB Q 0.1\nFilter 2: ON PK Fc 20000 Hz Gain 15 dB Q 10\nFilter 3: ON NO Fc 50 Hz Q 30\nPreamp: -24 dB").ok)
        assertEquals("FUERA_DE_RANGO", errores("Filter 1: ON PK Fc 19.9 Hz Gain 1 dB Q 1").single().codigo)
        assertEquals("FUERA_DE_RANGO", errores("Filter 1: ON PK Fc 20001 Hz Gain 1 dB Q 1").single().codigo)
        assertEquals("FUERA_DE_RANGO", errores("Filter 1: ON PK Fc 100 Hz Gain 15.1 dB Q 1").single().codigo)
        assertEquals("FUERA_DE_RANGO", errores("Filter 1: ON PK Fc 100 Hz Gain 1 dB Q 30").single().codigo)
        assertEquals("FUERA_DE_RANGO", errores("Preamp: -24.5 dB").single().codigo)
        // Un apagado fuera de rango también es un error (se guardaría inválido)
        assertEquals("FUERA_DE_RANGO", errores("Filter 1: OFF PK Fc 100 Hz Gain 40 dB Q 1").single().codigo)
        // La ganancia de un tipo sin ganancia se ignora
        assertEquals(0.0, ok("Filter 1: ON HP Fc 30 Hz Gain 50 dB Q 0.7").perfil.bandas.single().gananciaDb, 0.0)
    }

    @Test
    fun octavas_a_q() {
        assertEquals(1.4142135623730951, ApoEq.qDeOctavas(1.0), 1e-12)
        assertEquals(2.8709999455101496, ApoEq.qDeOctavas(0.5), 1e-12)
    }
}
