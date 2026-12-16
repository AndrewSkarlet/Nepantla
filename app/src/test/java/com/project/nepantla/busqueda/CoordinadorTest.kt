package com.project.nepantla.busqueda

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private class Falso(
    override val id: String,
    override val procedencia: Procedencia,
    estadoInicial: EstadoProveedor = EstadoProveedor.DISPONIBLE,
    val accion: suspend () -> RespuestaProveedor
) : SearchProvider {
    override val nombre = "Proveedor $id"
    override val tiposSoportados = setOf(TipoContenido.CANCION)
    override val capacidades = setOf(Capacidad.REPRODUCIR)
    override val estado: StateFlow<EstadoProveedor> = MutableStateFlow(estadoInicial)
    override suspend fun buscar(consulta: Consulta) = accion()
}

private fun res(proveedor: String, id: String, titulo: String, rel: Double, procedencia: Procedencia) = Resultado(
    proveedorId = proveedor, idOriginal = id, tipo = TipoContenido.CANCION, titulo = titulo,
    procedencia = procedencia, relevancia = rel
)

class CoordinadorTest {
    private val remota = Procedencia.Remota("Otra fuente")
    private val consulta = Consulta("algo")

    private fun local(vararg r: Resultado) = Falso("local", Procedencia.Local) { RespuestaProveedor.Exito(r.toList()) }
    private fun remoto(vararg r: Resultado) = Falso("remoto", remota) { RespuestaProveedor.Exito(r.toList()) }

    @Test
    fun con_solo_el_local_conectado_el_orden_es_el_suyo() = runBlocking {
        val l = local(res("local", "1", "A", 3.0, Procedencia.Local), res("local", "2", "B", 2.0, Procedencia.Local))
        val r = CoordinadorBusqueda(l).buscar(consulta)
        assertEquals(listOf("1", "2"), r.resultados.map { it.idOriginal })
        assertTrue(r.completa)
        assertFalse(r.parcial)
        assertTrue(r.estados.single() is EstadoConsulta.Respondio)
    }

    @Test
    fun consulta_a_los_proveedores_a_la_vez() = runBlocking {
        val a = Falso("a", Procedencia.Local) { delay(300); RespuestaProveedor.Exito(emptyList()) }
        val b = Falso("b", remota) { delay(300); RespuestaProveedor.Exito(emptyList()) }
        val t0 = System.nanoTime()
        CoordinadorBusqueda(a, b).buscar(consulta)
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertTrue("debía tardar ~300 ms y no 600; tardó $ms", ms < 550)
    }

    @Test
    fun si_uno_falla_los_demas_responden_y_el_resultado_es_parcial() = runBlocking {
        val roto = Falso("roto", remota) { throw IllegalStateException("sin red") }
        val sano = local(res("local", "1", "A", 1.0, Procedencia.Local))
        val r = CoordinadorBusqueda(roto, sano).buscar(consulta)
        assertEquals(listOf("1"), r.resultados.map { it.idOriginal })
        assertTrue(r.parcial)
        val fallo = r.estados.first { it.proveedorId == "roto" } as EstadoConsulta.Fallo
        assertTrue(fallo.error is ErrorBusqueda.Interno)
    }

    @Test
    fun cada_proveedor_tiene_su_propio_tiempo_de_espera() = runBlocking {
        val lento = Falso("lento", remota) { delay(60_000); RespuestaProveedor.Exito(emptyList()) }
        val sano = local(res("local", "1", "A", 1.0, Procedencia.Local))
        val coordinador = CoordinadorBusqueda({ listOf(lento, sano) }, { if (it.id == "lento") 150L else 5_000L })
        val t0 = System.nanoTime()
        val r = coordinador.buscar(consulta)
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertTrue("tardó $ms ms", ms < 1_500)
        assertEquals(1, r.resultados.size)
        assertEquals(ErrorBusqueda.TiempoAgotado, (r.estados.first { it.proveedorId == "lento" } as EstadoConsulta.Fallo).error)
    }

    @Test
    fun un_proveedor_caido_no_se_consulta_y_el_local_sigue() = runBlocking {
        val caido = Falso("caido", remota, EstadoProveedor.NO_DISPONIBLE) { error("no debía llamarse") }
        val sano = local(res("local", "1", "A", 1.0, Procedencia.Local))
        val r = CoordinadorBusqueda(caido, sano).buscar(consulta)
        assertEquals(1, r.resultados.size)
        assertTrue((r.estados.first { it.proveedorId == "caido" } as EstadoConsulta.Fallo).error is ErrorBusqueda.NoDisponible)
    }

    @Test
    fun el_ranking_global_normaliza_cada_proveedor_y_a_igualdad_gana_lo_local() = runBlocking {
        // Escalas distintas: lo local da 3.2 de mejor, lo remoto 0.9
        val l = local(res("local", "l1", "L1", 3.2, Procedencia.Local), res("local", "l2", "L2", 1.6, Procedencia.Local))
        val r = remoto(res("remoto", "r1", "R1", 0.9, remota), res("remoto", "r2", "R2", 0.9 * 0.7, remota))
        val salida = CoordinadorBusqueda(r, l).buscar(consulta)
        // l1 y r1 valen 1.0 (empate: primero el local); r2 = 0.7; l2 = 0.5
        assertEquals(listOf("l1", "r1", "r2", "l2"), salida.resultados.map { it.idOriginal })
    }

    @Test
    fun no_fusiona_ni_deduplica_y_conserva_procedencia_e_identificadores() = runBlocking {
        val l = local(res("local", "42", "Misma canción", 1.0, Procedencia.Local))
        val r = remoto(res("remoto", "yt-abc", "Misma canción", 1.0, remota))
        val salida = CoordinadorBusqueda(l, r).buscar(consulta)
        assertEquals(2, salida.resultados.size)
        assertEquals(setOf("local" to "42", "remoto" to "yt-abc"), salida.resultados.map { it.proveedorId to it.idOriginal }.toSet())
        assertEquals(setOf<Procedencia>(Procedencia.Local, remota), salida.resultados.map { it.procedencia }.toSet())
    }

    @Test
    fun el_flujo_progresivo_muestra_lo_rapido_sin_esperar_a_lo_lento() = runBlocking {
        val lento = Falso("lento", remota) { delay(400); RespuestaProveedor.Exito(listOf(res("lento", "r", "R", 1.0, remota))) }
        val rapido = local(res("local", "1", "A", 1.0, Procedencia.Local))
        val emisiones = CoordinadorBusqueda(lento, rapido).buscarProgresivo(consulta).toList()
        // Primero «sin nada todavía», luego el local solo, y al final todo
        assertTrue(emisiones.first().resultados.isEmpty() && !emisiones.first().completa)
        val soloLocal = emisiones.first { it.resultados.size == 1 }
        assertEquals("local", soloLocal.resultados.single().proveedorId)
        assertFalse(soloLocal.completa)
        assertTrue(soloLocal.estados.any { it is EstadoConsulta.Pendiente })
        val ultima = emisiones.last()
        assertTrue(ultima.completa)
        assertEquals(2, ultima.resultados.size)
    }

    @Test
    fun sin_proveedores_no_hay_resultados_ni_falla() = runBlocking {
        val r = CoordinadorBusqueda({ emptyList() }).buscar(consulta)
        assertTrue(r.resultados.isEmpty())
        assertTrue(r.completa)
    }
}
