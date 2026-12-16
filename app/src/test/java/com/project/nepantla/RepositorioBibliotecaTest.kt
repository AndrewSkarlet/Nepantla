package com.project.nepantla

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

// Bloque 0.11.0 #1: repositorio de la biblioteca (lectura fuera del hilo principal,
// sin lecturas duplicadas y con los datos derivados calculados una sola vez)

// Cancion pide un android.net.Uri, que en la JVM de pruebas no se puede crear (clase
// abstracta con constructor privado). El repositorio nunca usa la URI: se crea la
// canción sin pasar por el constructor y se llenan sus campos.
internal fun cancion(
    id: Long, titulo: String, artista: String, album: String,
    albumId: Long = 0L, artistaAlbum: String? = null
): Cancion {
    val unsafe = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
    val c = unsafe.javaClass.getMethod("allocateInstance", Class::class.java).invoke(unsafe, Cancion::class.java) as Cancion
    fun fijar(nombre: String, valor: Any?) =
        Cancion::class.java.getDeclaredField(nombre).apply { isAccessible = true }.set(c, valor)
    fijar("id", id); fijar("titulo", titulo); fijar("artista", artista); fijar("album", album)
    fijar("fechaAgregada", 0L); fijar("duracionMs", 0L); fijar("pista", 0)
    fijar("albumId", albumId); fijar("artistaAlbum", artistaAlbum)
    return c
}

// Fuente falsa: cuenta lecturas y puede retener la lectura hasta que la prueba la suelte
private class FuenteFalsa(var respuesta: () -> LecturaBiblioteca) : FuenteBiblioteca {
    val lecturas = AtomicInteger(0)
    @Volatile var compuerta: CountDownLatch? = null
    @Volatile var entro: CountDownLatch? = null

    override fun leer(): LecturaBiblioteca {
        lecturas.incrementAndGet()
        entro?.countDown()
        compuerta?.await(5, TimeUnit.SECONDS)
        return respuesta()
    }
}

class RepositorioBibliotecaTest {
    private val alcance = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After
    fun cerrar() = alcance.cancel()

    private val a1 = cancion(1, "Uno", "Ana", "Primero", albumId = 10)
    private val a2 = cancion(2, "Dos", "Ana", "Primero", albumId = 10)
    private val b1 = cancion(3, "Tres", "Beto", "Segundo", albumId = 20)
    private val c1 = cancion(4, "Cuatro", "carla", "Homónimo", albumId = 30)
    private val c2 = cancion(5, "Cinco", "Dani", "Homónimo", albumId = 31)
    private val libro = cancion(9, "Capítulo 1", "Autora", "Libro")

    private fun correcta(vararg c: Cancion, audiolibros: List<Cancion> = emptyList()) =
        LecturaBiblioteca.Correcta(c.toList(), audiolibros)

    private fun esperar(job: Job?) = runBlocking { withTimeout(5_000) { job?.join() } }

    @Test
    fun publica_las_canciones_y_sus_datos_derivados() {
        val fuente = FuenteFalsa { correcta(a1, a2, b1, c1, c2, audiolibros = listOf(libro)) }
        val repo = RepositorioBiblioteca(alcance, fuente)

        esperar(repo.cargarSiHaceFalta())
        val e = repo.estado.value
        assertTrue(e.cargada)
        assertFalse(e.cargando)
        assertNull(e.problema)
        assertEquals(1, e.version)
        assertEquals(listOf(a1, a2, b1, c1, c2), e.datos.canciones)
        assertEquals(listOf(libro), e.datos.audiolibros)
        // Álbumes por identidad: los dos "Homónimo" (ALBUM_ID distinto) no se mezclan
        assertEquals(listOf("Homónimo", "Homónimo", "Primero", "Segundo"), e.datos.albumes.map { it.nombre })
        assertEquals(listOf(a1, a2), e.datos.albumes.first { it.nombre == "Primero" }.pistas)
        // Artistas ordenados sin distinguir mayúsculas
        assertEquals(listOf("Ana", "Beto", "carla", "Dani"), e.datos.artistas.artistas.map { it.nombre })
        assertEquals(listOf(a1, a2), e.datos.artistas.artistas.first { it.nombre == "Ana" }.canciones)
        // Los audiolibros también están en porId (se reproducen y pueden ir en listas), no en canciones
        assertEquals(setOf(1L, 2L, 3L, 4L, 5L, libro.id), e.datos.porId.keys)
        assertSame(b1, e.datos.porId[3L])
    }

    @Test
    fun los_ids_repetidos_se_quitan_y_sin_repetidos_no_se_copia_la_lista() {
        val repetida = cancion(1, "Uno (otra)", "Ana", "Primero", albumId = 10)
        val datos = DatosBiblioteca.desde(listOf(a1, repetida, b1), emptyList())
        assertEquals(listOf(a1, b1), datos.unicas)
        assertEquals(3, datos.canciones.size) // Lo que entregó MediaStore se conserva tal cual
        assertEquals(2, datos.albumes.sumOf { it.pistas.size })

        val sinRepetidos = listOf(a1, b1)
        assertSame(sinRepetidos, DatosBiblioteca.desde(sinRepetidos, emptyList()).unicas)
    }

    @Test
    fun pedidos_simultaneos_hacen_una_sola_lectura() {
        val fuente = FuenteFalsa { correcta(a1, b1) }
        fuente.compuerta = CountDownLatch(1)
        fuente.entro = CountDownLatch(1)
        val repo = RepositorioBiblioteca(alcance, fuente)

        // Ocho hilos piden la carga inicial a la vez (p. ej. callback del permiso + efecto de inicio)
        val hilos = Executors.newFixedThreadPool(8)
        val listos = CountDownLatch(1)
        val trabajos = (1..8).map { hilos.submit<Job?> { listos.await(); repo.cargarSiHaceFalta() } }
        listos.countDown()
        val jobs = trabajos.map { it.get(5, TimeUnit.SECONDS) }
        assertTrue(fuente.entro!!.await(5, TimeUnit.SECONDS))
        assertTrue(repo.estado.value.cargando)
        fuente.compuerta!!.countDown()
        jobs.forEach { esperar(it) }
        hilos.shutdown()

        assertEquals(1, fuente.lecturas.get())
        assertEquals(1, jobs.filterNotNull().distinct().size) // Todos recibieron el mismo trabajo
        assertEquals(listOf(a1, b1), repo.estado.value.datos.canciones)
    }

    @Test
    fun una_activity_nueva_no_vuelve_a_leer_si_ya_hay_datos() {
        val fuente = FuenteFalsa { correcta(a1) }
        val repo = RepositorioBiblioteca(alcance, fuente)
        esperar(repo.cargarSiHaceFalta())

        // Lo que hace NepantlaApp al componerse otra vez tras recrearse la Activity
        assertNull(repo.cargarSiHaceFalta())
        assertNull(repo.cargarSiHaceFalta())
        assertEquals(1, fuente.lecturas.get())
        assertEquals(listOf(a1), repo.estado.value.datos.canciones)
    }

    @Test
    fun la_actualizacion_manual_vuelve_a_leer_y_publica_lo_nuevo() {
        val fuente = FuenteFalsa { correcta(a1) }
        val repo = RepositorioBiblioteca(alcance, fuente)
        esperar(repo.cargarSiHaceFalta())
        val antes = repo.estado.value.datos.canciones.map { it.id }.toSet()

        fuente.respuesta = { correcta(a1, b1) }
        esperar(repo.actualizar())

        assertEquals(2, fuente.lecturas.get())
        assertEquals(2, repo.estado.value.version)
        assertEquals(listOf(a1, b1), repo.estado.value.datos.canciones)
        assertEquals("1 canción nueva", textoResultadoActualizacion(antes, repo.estado.value))
    }

    @Test
    fun actualizar_durante_una_lectura_hace_exactamente_una_vuelta_mas() {
        // Caso real: se eliminan archivos mientras todavía se lee la biblioteca. La
        // lectura en curso puede ser de antes del cambio: hace falta otra, pero solo una.
        val fuente = FuenteFalsa { correcta(a1, b1) }
        fuente.compuerta = CountDownLatch(1)
        fuente.entro = CountDownLatch(1)
        val repo = RepositorioBiblioteca(alcance, fuente)

        val primero = repo.cargarSiHaceFalta()
        assertTrue(fuente.entro!!.await(5, TimeUnit.SECONDS))
        val segundo = repo.actualizar()
        val tercero = repo.actualizar()
        assertSame(primero, segundo)
        assertSame(primero, tercero)

        fuente.respuesta = { correcta(b1) } // Lo que hay después de eliminar
        fuente.compuerta!!.countDown()
        esperar(primero)

        assertEquals(2, fuente.lecturas.get())
        assertEquals(listOf(b1), repo.estado.value.datos.canciones)
        assertFalse(repo.estado.value.cargando)
    }

    @Test
    fun un_error_conserva_la_biblioteca_anterior() {
        val fuente = FuenteFalsa { correcta(a1, b1) }
        val repo = RepositorioBiblioteca(alcance, fuente)
        esperar(repo.cargarSiHaceFalta())
        val antes = repo.estado.value.datos.canciones.map { it.id }.toSet()

        fuente.respuesta = { LecturaBiblioteca.Fallida }
        esperar(repo.actualizar())
        var e = repo.estado.value
        assertEquals(listOf(a1, b1), e.datos.canciones)
        assertEquals(ProblemaBiblioteca.ERROR_LECTURA, e.problema)
        assertTrue(e.cargada)
        assertFalse(e.cargando)
        assertEquals(1, e.version)
        assertEquals("No se pudo leer la biblioteca", textoResultadoActualizacion(antes, e))

        // Una excepción inesperada de la fuente tampoco deja la biblioteca vacía ni "cargando"
        fuente.respuesta = { throw IllegalStateException("cursor roto") }
        esperar(repo.actualizar())
        e = repo.estado.value
        assertEquals(listOf(a1, b1), e.datos.canciones)
        assertEquals(ProblemaBiblioteca.ERROR_LECTURA, e.problema)
        assertFalse(e.cargando)

        // Y se puede volver a actualizar después del error
        fuente.respuesta = { correcta(a1) }
        esperar(repo.actualizar())
        assertEquals(listOf(a1), repo.estado.value.datos.canciones)
        assertNull(repo.estado.value.problema)
    }

    @Test
    fun sin_permiso_no_marca_cargada_y_al_concederlo_se_lee() {
        val fuente = FuenteFalsa { LecturaBiblioteca.SinPermiso }
        val repo = RepositorioBiblioteca(alcance, fuente)
        esperar(repo.cargarSiHaceFalta())
        assertFalse(repo.estado.value.cargada)
        assertEquals(ProblemaBiblioteca.SIN_PERMISO, repo.estado.value.problema)
        assertEquals("Falta el permiso para leer la música", textoResultadoActualizacion(emptySet(), repo.estado.value))

        // El usuario concede el permiso: el callback vuelve a pedir la carga
        fuente.respuesta = { correcta(a1) }
        esperar(repo.cargarSiHaceFalta())
        assertTrue(repo.estado.value.cargada)
        assertEquals(listOf(a1), repo.estado.value.datos.canciones)
        assertEquals(2, fuente.lecturas.get())
    }

    @Test
    fun la_lectura_no_corre_en_el_hilo_que_la_pide() {
        val hiloQuePide = Thread.currentThread()
        var hiloDeLectura: Thread? = null
        val fuente = FuenteFalsa { hiloDeLectura = Thread.currentThread(); correcta(a1) }
        val repo = RepositorioBiblioteca(alcance, fuente)
        val job = repo.cargarSiHaceFalta() // Regresa de inmediato: no espera la lectura
        esperar(job)
        assertTrue(hiloDeLectura != null && hiloDeLectura !== hiloQuePide)
    }
}

// Pedidos de lectura (gesto de actualizar, eliminar) que guarda EstadoUI
class PedidosBibliotecaTest {
    @Test
    fun cada_pedido_se_atiende_una_sola_vez_aunque_la_pantalla_se_recree() {
        // Lo que ya estaba pendiente al empezar la prueba se descarta
        EstadoUI.tomarPedidoBiblioteca()
        assertFalse(EstadoUI.tomarPedidoBiblioteca())

        EstadoUI.versionBiblioteca++ // p. ej. se eliminaron archivos
        assertTrue(EstadoUI.tomarPedidoBiblioteca())
        // La Activity se recrea: el efecto vuelve a correr con la misma versión
        assertFalse(EstadoUI.tomarPedidoBiblioteca())

        EstadoUI.versionBiblioteca++
        assertTrue(EstadoUI.tomarPedidoBiblioteca())
    }
}
