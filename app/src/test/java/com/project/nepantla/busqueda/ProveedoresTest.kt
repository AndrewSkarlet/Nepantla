package com.project.nepantla.busqueda

import com.project.nepantla.agruparAlbumes
import com.project.nepantla.busqueda.local.IndiceLocal
import com.project.nepantla.busqueda.local.ListaBuscable
import com.project.nepantla.busqueda.local.ProveedorLocal
import com.project.nepantla.cancion
import com.project.nepantla.ExtrasCancion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// Un proveedor de mentira: hace lo que se le diga
private class ProveedorFalso(
    override val id: String,
    estadoInicial: EstadoProveedor = EstadoProveedor.DISPONIBLE,
    private val accion: suspend () -> RespuestaProveedor
) : SearchProvider {
    override val nombre = "Falso $id"
    override val procedencia: Procedencia = Procedencia.Remota("Falso")
    override val tiposSoportados = setOf(TipoContenido.CANCION)
    override val capacidades = setOf(Capacidad.REPRODUCIR)
    override val estado: StateFlow<EstadoProveedor> = MutableStateFlow(estadoInicial)
    var llamadas = 0
    override suspend fun buscar(consulta: Consulta): RespuestaProveedor { llamadas++; return accion() }
}

private fun resultadoRemoto(id: String, titulo: String) = Resultado(
    proveedorId = "falso", idOriginal = id, tipo = TipoContenido.CANCION, titulo = titulo,
    procedencia = Procedencia.Remota("Falso"), relevancia = 1.0,
    acceso = Acceso.Remoto("https://ejemplo/$id"), capacidades = setOf(Capacidad.REPRODUCIR)
)

class ProveedoresTest {

    private val consulta = Consulta("algo")

    // ----- Aislamiento: lo que haga un proveedor no afecta a quien lo consulta ni a los demás -----

    @Test
    fun un_proveedor_que_lanza_una_excepcion_devuelve_fallo() = runBlocking {
        val roto = ProveedorFalso("roto") { throw IllegalStateException("boom") }
        val r = roto.buscarSeguro(consulta, 1_000)
        assertTrue(r is RespuestaProveedor.Fallo)
        val error = (r as RespuestaProveedor.Fallo).error as ErrorBusqueda.Interno
        assertEquals("boom", error.causa?.message)
    }

    @Test
    fun un_proveedor_lento_se_corta_con_su_propio_tiempo() = runBlocking {
        val colgado = ProveedorFalso("colgado") { delay(60_000); RespuestaProveedor.Exito(emptyList()) }
        val t0 = System.nanoTime()
        val r = colgado.buscarSeguro(consulta, 150)
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertEquals(RespuestaProveedor.Fallo(ErrorBusqueda.TiempoAgotado), r)
        assertTrue("tardó $ms ms", ms < 2_000)
    }

    @Test
    fun un_proveedor_no_disponible_ni_se_consulta() = runBlocking {
        val caido = ProveedorFalso("caido", EstadoProveedor.NO_DISPONIBLE) { RespuestaProveedor.Exito(emptyList()) }
        val r = caido.buscarSeguro(consulta, 1_000)
        assertTrue((r as RespuestaProveedor.Fallo).error is ErrorBusqueda.NoDisponible)
        assertEquals(0, caido.llamadas)
    }

    @Test
    fun una_cancelacion_propia_del_proveedor_es_un_fallo_suyo_y_no_cancela_a_quien_llama() = runBlocking {
        val raro = ProveedorFalso("raro") { throw CancellationException("me cancelé solo") }
        val r = raro.buscarSeguro(consulta, 1_000)
        assertTrue((r as RespuestaProveedor.Fallo).error is ErrorBusqueda.Interno)
    }

    @Test
    fun la_cancelacion_de_quien_llama_si_se_respeta() = runBlocking {
        val empezo = CompletableDeferred<Unit>()
        val lento = ProveedorFalso("lento") { empezo.complete(Unit); delay(60_000); RespuestaProveedor.Exito(emptyList()) }
        val trabajo: Job = launch { lento.buscarSeguro(consulta, 120_000) }
        empezo.await()
        trabajo.cancel()
        withTimeout(2_000) { trabajo.join() }
        assertTrue(trabajo.isCancelled)
    }

    @Test
    fun consultados_a_la_vez_cada_uno_responde_lo_suyo() = runBlocking {
        val sano = ProveedorFalso("sano") { RespuestaProveedor.Exito(listOf(resultadoRemoto("1", "Uno"))) }
        val roto = ProveedorFalso("roto") { throw RuntimeException("x") }
        val colgado = ProveedorFalso("colgado") { delay(60_000); RespuestaProveedor.Exito(emptyList()) }
        val t0 = System.nanoTime()
        val respuestas = coroutineScope {
            listOf(sano, roto, colgado).map { p -> async { p.buscarSeguro(consulta, 200) } }.awaitAll()
        }
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertTrue(respuestas[0] is RespuestaProveedor.Exito)
        assertTrue((respuestas[1] as RespuestaProveedor.Fallo).error is ErrorBusqueda.Interno)
        assertEquals(RespuestaProveedor.Fallo(ErrorBusqueda.TiempoAgotado), respuestas[2])
        assertTrue("las consultas deben ser simultáneas, tardó $ms ms", ms < 1_500)
    }

    @Test
    fun el_resultado_remoto_conserva_su_procedencia_y_su_identificador() {
        val r = resultadoRemoto("abc123", "Algo")
        assertEquals("abc123", r.idOriginal)
        assertEquals(Procedencia.Remota("Falso"), r.procedencia)
        assertEquals(Acceso.Remoto("https://ejemplo/abc123"), r.acceso)
        assertEquals(Procedencia.Local.nombre, "En tu teléfono")
    }

    // ----- Proveedor local -----

    private val c1 = cancion(1, "TÍMIDA SANTA Y PELIGROSA", "Cachirula", "Desma", albumId = 10)
    private val c2 = cancion(2, "Bohemian Rhapsody", "Queen", "A Night at the Opera", albumId = 20)
    private val c3 = cancion(3, "Love of My Life", "Queen", "A Night at the Opera", albumId = 20)
    private val c4 = cancion(4, "Queen of Hearts", "Juice Newton", "Juice", albumId = 30)
    private val canciones = listOf(c1, c2, c3, c4)
    private val albumes = agruparAlbumes(canciones)
    private val artistas = canciones.groupBy { it.artista }.toList().sortedBy { it.first.lowercase() }
    private val listas = listOf(
        ListaBuscable("Rock clásico", "Rock clásico", cantidad = 2),
        ListaBuscable("auto:favoritas", "Favoritas", automatica = true)
    )
    private fun local() = ProveedorLocal(IndiceLocal.construir(canciones, albumes, artistas), { listas })

    private suspend fun resultados(p: SearchProvider, texto: String, tipos: Set<TipoContenido> = TipoContenido.entries.toSet()) =
        (p.buscar(Consulta(texto, tipos = tipos)) as RespuestaProveedor.Exito).resultados

    @Test
    fun el_local_encuentra_canciones_albumes_artistas_y_listas() = runBlocking {
        val p = local()
        val queen = resultados(p, "queen")
        assertEquals(setOf(TipoContenido.CANCION, TipoContenido.ALBUM, TipoContenido.ARTISTA), queen.map { it.tipo }.toSet())
        assertEquals(setOf("2", "3", "4"), queen.filter { it.tipo == TipoContenido.CANCION }.map { it.idOriginal }.toSet())
        assertEquals(listOf("Queen"), queen.filter { it.tipo == TipoContenido.ARTISTA }.map { it.titulo })

        val rock = resultados(p, "rock clasico")
        assertEquals(listOf("Rock clásico"), rock.filter { it.tipo == TipoContenido.LISTA }.map { it.titulo })
        val fav = resultados(p, "favoritas", setOf(TipoContenido.LISTA))
        assertEquals(listOf("auto:favoritas"), fav.map { it.idOriginal })
    }

    @Test
    fun el_local_encuentra_la_cancion_con_las_consultas_del_encargo() = runBlocking {
        val p = local()
        for (q in listOf("timida santa", "santa peligrosa", "timda santa", "peligrosa timida", "timida sant")) {
            val r = resultados(p, q, setOf(TipoContenido.CANCION))
            assertEquals("«$q»", "1", r.firstOrNull()?.idOriginal)
        }
    }

    @Test
    fun cada_resultado_local_conserva_proveedor_id_tipo_y_procedencia() = runBlocking {
        val p = local()
        val r = resultados(p, "bohemian", setOf(TipoContenido.CANCION)).single()
        assertEquals("local", r.proveedorId)
        assertEquals("2", r.idOriginal)
        assertEquals("Bohemian Rhapsody", r.titulo)
        assertEquals("Queen", r.artista)
        assertEquals("A Night at the Opera", r.album)
        assertEquals(Procedencia.Local, r.procedencia)
        assertEquals(Acceso.Local(TipoContenido.CANCION, "2"), r.acceso)
        assertTrue(Capacidad.REPRODUCIR in r.capacidades)
        assertTrue(r.relevancia > 0)
    }

    @Test
    fun se_puede_pedir_solo_un_tipo_y_acotar_el_limite() = runBlocking {
        val p = local()
        val soloArtistas = resultados(p, "queen", setOf(TipoContenido.ARTISTA))
        assertTrue(soloArtistas.all { it.tipo == TipoContenido.ARTISTA })
        val una = (p.buscar(Consulta("queen", limite = 1, tipos = setOf(TipoContenido.CANCION))) as RespuestaProveedor.Exito).resultados
        assertEquals(1, una.size)
    }

    @Test
    fun el_local_no_inventa_resultados_ni_falla_con_consultas_raras() = runBlocking {
        val p = local()
        assertTrue(resultados(p, "zzzzzz").isEmpty())
        assertTrue(resultados(p, "").isEmpty())
        assertTrue(resultados(p, "  ¿¡?!  ").isEmpty())
        assertEquals(EstadoProveedor.DISPONIBLE, p.estado.value)
    }

    @Test
    fun los_metadatos_secundarios_llegan_despues_y_no_se_necesitan_para_buscar() = runBlocking {
        val indice = IndiceLocal.construir(canciones, albumes, artistas)
        val p = ProveedorLocal(indice, { emptyList() })
        // Antes de que lleguen: busca por lo de MediaStore y no encuentra por género
        assertTrue(resultados(p, "reggaeton", setOf(TipoContenido.CANCION)).isEmpty())
        assertTrue(resultados(p, "timida", setOf(TipoContenido.CANCION)).isNotEmpty())
        assertFalse(indice.tieneMetadatosSecundarios)

        indice.agregarSecundarios(
            mapOf(1L to IndiceLocal.textosSecundarios(ExtrasCancion(anio = 2023, genero = "Reggaeton", archivo = "01 - timida.flac", carpeta = "/m/Cachirula")))
        )
        assertTrue(indice.tieneMetadatosSecundarios)
        val porGenero = resultados(p, "reggaeton", setOf(TipoContenido.CANCION))
        assertEquals(listOf("1"), porGenero.map { it.idOriginal })
        assertEquals(listOf("1"), resultados(p, "2023", setOf(TipoContenido.CANCION)).map { it.idOriginal })
        // Lo principal sigue encabezando
        assertEquals("1", resultados(p, "timida", setOf(TipoContenido.CANCION)).first().idOriginal)
    }

    @Test
    fun los_textos_secundarios_salen_de_los_extras() {
        val t = IndiceLocal.textosSecundarios(
            ExtrasCancion(anio = 1999, genero = "Rock", compositor = "Mercury", archivo = "02 - Song.flac", carpeta = "/storage/emulated/0/Music/Queen")
        )
        assertEquals(listOf("Rock", "Mercury", "1999", "02 - Song", "Queen"), t)
        assertTrue(IndiceLocal.textosSecundarios(ExtrasCancion()).isEmpty())
    }

    @Test
    fun el_local_funciona_sin_ningun_otro_proveedor_ni_red() = runBlocking {
        // El local no consulta a nadie más: aunque otro proveedor esté caído, él responde
        val caido = ProveedorFalso("caido", EstadoProveedor.NO_DISPONIBLE) { RespuestaProveedor.Exito(emptyList()) }
        val respuestas = listOf(caido, local()).map { it.buscarSeguro(Consulta("queen"), 1_000) }
        assertTrue(respuestas[0] is RespuestaProveedor.Fallo)
        assertTrue(respuestas[1] is RespuestaProveedor.Exito)
    }
}
