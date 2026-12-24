package com.project.nepantla

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

// 0.16.0 #1: perfiles paramétricos (modelo, validación y edición)
class PerfilEqTest {
    // Los mismos archivos que prueba el motor (ecualizador::pruebas::archivos_de_ejemplo_de_perfiles)
    private val ejemplos = File("../motor/pruebas/ecualizador/perfiles")

    @Test
    fun valida_igual_que_el_motor_los_archivos_de_ejemplo() {
        val archivos = ejemplos.listFiles { f -> f.name.endsWith(".json") }!!.sortedBy { it.name }
        assertTrue("faltan ejemplos: ${archivos.size}", archivos.size >= 25)
        for (f in archivos) {
            val r = PerfilEq.desdeJson(f.readText())
            if (f.name.startsWith("valido_")) {
                assertTrue("${f.name}: ${r.errores}", r.ok)
            } else {
                val codigo = f.name.removePrefix("error_").removeSuffix(".json")
                assertFalse("${f.name} debía fallar", r.ok)
                assertTrue("${f.name}: dio ${r.errores}", r.errores.any { codigo.startsWith(it.codigo) })
            }
        }
    }

    @Test
    fun ida_y_vuelta_conserva_todo() {
        val p = PerfilEq(
            activo = false, modo = ModoEq.PARAMETRICO, preampAutomatico = false, preampDb = -4.5,
            graficoDb = List(12) { it - 5.0 },
            bandas = listOf(
                BandaEq(TipoFiltroEq.SHELF_BAJO, 105.0, 0.7, pendiente = 0.8, gananciaDb = 5.5),
                BandaEq(TipoFiltroEq.NOTCH, 60.0, 25.0),
                BandaEq(TipoFiltroEq.PICO, 3000.0, 2.0, gananciaDb = -3.0, activa = false)
            )
        )
        assertEquals(p, PerfilEq.desdeJson(p.aJson()).valor)
        // El nombre viaja como dato extra (Core lo ignora)
        assertEquals("Mis audífonos", JSONObject(p.aJson("Mis audífonos")).getString("nombre"))
        assertEquals(p, PerfilEq.desdeJson(p.aJson("Mis audífonos")).valor)
        // Sin ganancia en los tipos que no la usan
        assertFalse(JSONObject(p.aJson()).getJSONObject("parametrico").getJSONArray("bandas").getJSONObject(1).has("ganancia_db"))
    }

    @Test
    fun valida_todos_los_errores_y_dice_la_banda() {
        val p = PerfilEq(bandas = listOf(
            BandaEq(TipoFiltroEq.PICO, 10.0, 1.0),
            BandaEq(TipoFiltroEq.PICO, 1000.0, 20.0, gananciaDb = 16.0),
            BandaEq(TipoFiltroEq.PICO, 1000.0, pendiente = 0.5)
        ))
        val e = validarPerfilEq(p)
        assertEquals(listOf(0 to "frecuencia_hz", 1 to "q", 1 to "ganancia_db", 2 to "pendiente"), e.map { it.banda to it.campo })
        assertTrue(e.all { it.codigo == "FUERA_DE_RANGO" })
        // Ganancia ignorada en tipos sin ganancia; Q hasta 30 en notch
        assertTrue(validarPerfilEq(PerfilEq(bandas = listOf(BandaEq(TipoFiltroEq.PASO_ALTO, 30.0, gananciaDb = 99.0), BandaEq(TipoFiltroEq.NOTCH, 50.0, 30.0)))).isEmpty())
        // Solo cuenta la sección del modo
        assertTrue(validarPerfilEq(PerfilEq(modo = ModoEq.GRAFICO, bandas = listOf(BandaEq(frecuenciaHz = 5.0)))).isEmpty())
        assertEquals("FUERA_DE_RANGO", validarPerfilEq(PerfilEq(modo = ModoEq.GRAFICO, graficoDb = List(12) { if (it == 3) 12.5 else 0.0 })).single().codigo)
    }

    @Test
    fun editor_hasta_16_bandas_y_nunca_a_medias() {
        var p = PerfilEq()
        repeat(MAX_BANDAS_EQ) { i -> p = EditorEq.agregarBanda(p, BandaEq(frecuenciaHz = 100.0 + i)).valor!! }
        assertEquals(16, p.bandas.size)
        val r = EditorEq.agregarBanda(p)
        assertNull(r.valor)
        assertEquals("DEMASIADAS_BANDAS", r.errores.single().codigo)
        // Un cambio inválido no cambia nada y dice por qué
        val mala = EditorEq.cambiarBanda(p, 3, BandaEq(frecuenciaHz = 30_000.0))
        assertNull(mala.valor)
        assertEquals(3, mala.errores.single().banda)
        p = EditorEq.quitarBanda(p, 0).valor!!
        assertEquals(15, p.bandas.size)
        assertEquals(101.0, p.bandas[0].frecuenciaHz, 0.0)
        assertEquals("BANDA_INEXISTENTE", EditorEq.quitarBanda(p, 99).errores.single().codigo)
    }

    @Test
    fun cambiar_de_tipo_conserva_lo_que_se_puede() {
        val p = PerfilEq(bandas = listOf(BandaEq(TipoFiltroEq.NOTCH, 60.0, 25.0), BandaEq(TipoFiltroEq.SHELF_ALTO, 8000.0, 0.7, pendiente = 0.5, gananciaDb = 3.0)))
        val a = EditorEq.cambiarTipo(p, 0, TipoFiltroEq.PICO).valor!!.bandas[0]
        assertEquals(Q_MAX_EQ, a.q, 0.0) // la Q de notch (25) no cabe en un pico: 10
        val b = EditorEq.cambiarTipo(p, 1, TipoFiltroEq.PICO).valor!!.bandas[1]
        assertNull("la pendiente es solo de los shelves", b.pendiente)
        assertEquals(3.0, b.gananciaDb, 0.0)
        val c = EditorEq.cambiarTipo(p, 1, TipoFiltroEq.SHELF_BAJO).valor!!.bandas[1]
        assertEquals(0.5, c.pendiente!!, 0.0)
    }

    @Test
    fun mover_ordenar_modo_y_preamp() {
        val p = PerfilEq(bandas = listOf(BandaEq(frecuenciaHz = 3000.0), BandaEq(frecuenciaHz = 100.0), BandaEq(frecuenciaHz = 500.0)))
        assertEquals(listOf(100.0, 3000.0, 500.0), EditorEq.moverBanda(p, 1, 0).valor!!.bandas.map { it.frecuenciaHz })
        assertEquals(listOf(100.0, 500.0, 3000.0), EditorEq.ordenarPorFrecuencia(p).bandas.map { it.frecuenciaHz })
        // Cambiar de modo no pierde la otra sección
        val g = EditorEq.cambiarModo(p, ModoEq.GRAFICO).valor!!
        assertEquals(3, g.bandas.size)
        assertEquals(ModoEq.PARAMETRICO, EditorEq.cambiarModo(g, ModoEq.PARAMETRICO).valor!!.modo)
        assertEquals("FUERA_DE_RANGO", EditorEq.preampManual(p, -30.0).errores.single().codigo)
        assertEquals(-6.0, EditorEq.preampManual(p, -6.0).valor!!.preampDb, 0.0)
        assertTrue(EditorEq.preampAutomatico(EditorEq.preampManual(p, -6.0).valor!!).preampAutomatico)
        assertEquals(5.0, EditorEq.cambiarGrafico(p, 11, 5.0).valor!!.graficoDb[11], 0.0)
        // Como en Core, solo se revisan los rangos de la sección del modo
        assertTrue(EditorEq.cambiarGrafico(p, 9, 13.0).ok)
        assertEquals("FUERA_DE_RANGO", EditorEq.cambiarGrafico(p.copy(modo = ModoEq.GRAFICO), 9, 13.0).errores.single().codigo)
    }

    // 0.16.0 #2b: la curva que manda Core (formato de ecualizador::curva_respuesta)
    @Test
    fun lee_la_curva_del_motor() {
        val j = JSONObject("""{"frecuencia_referencia":48000,"frecuencias_hz":[20.0,1000.0,20000.0],
            "por_banda_db":[[0.0,6.0,0.0],[-3.0,0.0,0.0]],"bandas_db":[-3.0,6.0,0.0],"preamp_db":-6.0,"pico_db":6.0,
            "total_db":[-9.0,0.0,-6.0],"suena":true,"activo":true,"modo":"PARAMETRICO","bandas":2}""")
        val c = CurvaEq.desdeJson(j).valor!!
        assertEquals(48_000, c.frecuenciaReferencia)
        assertEquals(listOf(20.0, 1000.0, 20000.0), c.frecuenciasHz)
        assertEquals(2, c.porBandaDb.size)
        assertEquals(listOf(-9.0, 0.0, -6.0), c.totalDb)
        assertEquals(-6.0, c.preampDb, 0.0)
        assertTrue(c.suena)
        val e = CurvaEq.desdeJson(JSONObject("""{"error":{"codigo":"FUERA_DE_RANGO","mensaje":"q"}}"""))
        assertEquals("FUERA_DE_RANGO", e.errores.single().codigo)
        assertNull(e.valor)
    }

    @Test
    fun ocho_tipos_con_sus_codigos_apo() {
        assertEquals(listOf("PK", "LSC", "HSC", "LPQ", "HPQ", "BP", "NO", "AP"), TipoFiltroEq.entries.map { it.codigoApo })
        assertEquals(listOf(31.25, 62.5, 125.0, 250.0, 500.0, 1000.0, 2000.0, 4000.0, 8000.0, 16000.0), CENTROS_10_BANDAS_EQ)
        // Los mismos que Core: con otros, los deslizadores dirían una frecuencia y sonaría otra
        val motor = java.io.File("../motor/src/ecualizador.rs").readText()
        val centros = Regex("CENTROS_GRAFICO: \\[f64; 12\\] = \\[([^\\]]+)]").find(motor)!!.groupValues[1].split(',').map { it.trim().replace("_", "").toDouble() }
        assertEquals(centros, CENTROS_GRAFICO_EQ)
        assertEquals(Regex("Q_GRAFICO: f64 = ([0-9.]+);").find(motor)!!.groupValues[1].toDouble(), Q_GRAFICO_EQ, 0.0)
    }

    @Test
    fun los_perfiles_de_10_bandas_pasan_a_12() {
        assertEquals("parejo sigue parejo", List(12) { 6.0 }, aDoceBandas(List(10) { 6.0 }))
        assertEquals(listOf(5.5, 5.0, 4.5, 2.5, 1.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0), aDoceBandas(listOf(5.5, 5.0, 3.0, 1.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)))
        assertEquals("250 Hz y 8 kHz están en las dos", listOf(4.0, -3.0), aDoceBandas(listOf(0.0, 0.0, 0.0, 4.0, 0.0, 0.0, 0.0, 0.0, -3.0, 0.0)).let { listOf(it[4], it[10]) })
        // Al leer un perfil guardado, con sus filtros paramétricos intactos
        val viejo = """{"version":1,"modo":"GRAFICO","grafico":{"ganancias_db":[3,0,0,0,0,0,0,0,0,-2]},"parametrico":{"bandas":[{"tipo":"PICO","frecuencia_hz":1000}]}}"""
        val p = PerfilEq.desdeJson(viejo).valor!!
        assertEquals(12, p.graficoDb.size)
        assertEquals(1, p.bandas.size)
        assertEquals("lo que va a Core ya es de 12", p, PerfilEq.desdeJson(p.aJson()).valor)
        assertEquals("BANDAS_NO_ADMITIDAS", PerfilEq.desdeJson("""{"version":1,"modo":"GRAFICO","grafico":{"ganancias_db":[0,0,0]}}""").errores.single().codigo)
    }
}
