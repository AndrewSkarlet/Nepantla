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
import java.util.concurrent.TimeUnit

// 0.27.0: al abrir se publica lo guardado, y después solo si algo cambió
class RepositorioConBaseTest {
    private val alcance = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After fun cerrar() = alcance.cancel()

    private val a1 = cancion(1, "Uno", "Ana", "Primero", albumId = 10)
    private val a2 = cancion(2, "Dos", "Ana", "Primero", albumId = 10)
    private val b1 = cancion(3, "Tres", "Beto", "Segundo", albumId = 20)

    private fun correcta(vararg c: Cancion) = LecturaBiblioteca.Correcta(c.toList(), emptyList())
    private fun esperar(job: Job?) = runBlocking { withTimeout(5_000) { job?.join() } }

    private class FuenteConBase(val guardado: LecturaBiblioteca?, var respuesta: () -> LecturaBiblioteca) : FuenteBiblioteca {
        val alcances = java.util.Collections.synchronizedList(mutableListOf<AlcanceLectura>())
        val compuerta = CountDownLatch(1)
        val entro = CountDownLatch(1)
        override fun leer() = error("se pide con su alcance")
        override fun guardada() = guardado
        override fun leer(alcance: AlcanceLectura): LecturaBiblioteca {
            alcances += alcance
            entro.countDown(); compuerta.await(5, TimeUnit.SECONDS)
            return respuesta()
        }
    }

    @Test
    fun lo_guardado_se_ve_mientras_se_busca_que_cambio() {
        val fuente = FuenteConBase(correcta(a1, a2)) { LecturaBiblioteca.SinCambios }
        val repo = RepositorioBiblioteca(alcance, fuente)
        val job = repo.cargarSiHaceFalta()
        assertTrue(fuente.entro.await(5, TimeUnit.SECONDS))
        val alAbrir = repo.estado.value
        assertTrue(alAbrir.cargada && alAbrir.cargando)
        assertEquals(listOf(a1, a2), alAbrir.datos.canciones)
        fuente.compuerta.countDown(); esperar(job)
        // Nada cambió: los mismos datos (la misma instancia: las pantallas no se rehacen)
        val e = repo.estado.value
        assertFalse(e.cargando)
        assertNull(e.problema)
        assertSame(alAbrir.datos, e.datos)
        assertEquals(alAbrir.version, e.version)
        // Con cambios sí se publica
        fuente.respuesta = { correcta(a1, a2, b1) }
        esperar(repo.actualizar(AlcanceLectura.ANDROID))
        assertEquals(listOf(a1, a2, b1), repo.estado.value.datos.canciones)
        assertEquals(listOf(AlcanceLectura.COMPLETO, AlcanceLectura.ANDROID), fuente.alcances)
    }

    @Test
    fun si_se_piden_varias_mientras_lee_se_hace_la_mas_completa() {
        val fuente = FuenteConBase(null) { correcta(a1) }
        val repo = RepositorioBiblioteca(alcance, fuente)
        val job = repo.actualizar(AlcanceLectura.BASE)
        assertTrue(fuente.entro.await(5, TimeUnit.SECONDS))
        repo.actualizar(AlcanceLectura.COMPLETO); repo.actualizar(AlcanceLectura.BASE); repo.actualizar(AlcanceLectura.ANDROID)
        fuente.compuerta.countDown(); esperar(job)
        assertEquals(listOf(AlcanceLectura.BASE, AlcanceLectura.COMPLETO), fuente.alcances)
    }
}
