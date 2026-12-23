package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

// 0.30.0 #1: el candado de la fila
class CandadoFilaTest {
    private class E(val id: Int) {
        override fun toString() = "E$id"
    }

    // Lo que hace ReproductorNepantla con cada orden de Media3
    private class Fila(n: Int, var indice: Int) {
        val candado = CandadoFila<E>()
        val mezcla = OrdenMezcla<E>(Random(5))
        val lista = MutableList(n) { E(it) }
        val fijas get() = candado.fijas(lista, indice)
        val siguientes get() = lista.drop(indice + 1)
        val actual get() = lista[indice]

        fun fijar(nuevos: List<E>, inicio: Int) {
            val b = candado.bloqueadas(lista, indice)
            lista.clear(); lista.addAll(nuevos)
            indice = inicio
            lista.addAll(indice + 1, b)
            indice = mezcla.alFijar(lista, indice, fijas)
        }

        fun agregar(index: Int, nuevos: List<E>) {
            val en = candado.lugarPara(lista, indice, index)
            lista.addAll(en, nuevos)
            if (en <= indice) indice += nuevos.size
            mezcla.alAgregar(lista, en, nuevos)
        }

        fun aleatorio(si: Boolean) { indice = if (si) mezcla.activar(lista, indice, fijas) else mezcla.desactivar(lista, indice, fijas) }

        fun mover(desde: Int, a: Int): Boolean {
            val nueva = lista.toMutableList().apply { add(a, removeAt(desde)) }
            val i = nueva.indexOf(actual)
            if (!candado.respeta(lista, indice, nueva, i)) return false
            lista.clear(); lista.addAll(nueva); indice = i
            return true
        }
    }

    private fun nuevos(vararg ids: Int) = ids.map { E(it) }

    @Test
    fun bloquea_las_que_siguen_y_se_abre_al_llegar_a_la_ultima() {
        val f = Fila(5, indice = 1)
        assertEquals(0, f.fijas)
        assertTrue(f.candado.cerrar(f.lista, f.indice))
        assertEquals(3, f.fijas)
        f.indice = 3
        f.candado.revisar(f.lista, f.indice)
        assertEquals("saltar adelante es avanzar", 1, f.fijas)
        f.indice = 4
        f.candado.revisar(f.lista, f.indice)
        f.indice = 1
        assertEquals("al volver atrás ya no está", 0, f.fijas)
        f.indice = 4
        assertFalse("sin siguientes no hay qué bloquear", f.candado.cerrar(f.lista, f.indice))
    }

    @Test
    fun el_aleatorio_no_las_toca_ni_al_encender_ni_al_apagar() {
        val f = Fila(30, indice = 10)
        f.candado.cerrar(f.lista, f.indice, cuantas = 4)
        val fijas = f.siguientes.take(4)
        val suena = f.actual
        val original = f.lista.toList()
        f.aleatorio(true)
        assertSame(suena, f.actual)
        assertEquals(fijas, f.siguientes.take(4))
        assertEquals(original.toSet(), f.lista.toSet())
        assertNotEquals("lo demás sí se baraja", original - fijas.toSet() - suena, f.siguientes.drop(4))
        f.indice += 2
        f.aleatorio(false)
        assertSame(fijas[1], f.actual)
        assertEquals(fijas.drop(2), f.siguientes.take(2))
        assertEquals(30, f.lista.toSet().size)
    }

    @Test
    fun lo_nuevo_va_detras_de_las_bloqueadas() {
        val f = Fila(4, indice = 0)
        f.candado.cerrar(f.lista, f.indice)
        val fijas = f.siguientes
        val siguiente = nuevos(100)
        val final = nuevos(200)
        f.agregar(f.indice + 1, siguiente)   // «Reproducir siguiente»
        f.agregar(f.lista.size, final)       // «Agregar a la fila»
        assertEquals(fijas + siguiente + final, f.siguientes)
        assertEquals("lo agregado no queda bloqueado", 3, f.fijas)
        val abierta = Fila(4, indice = 0)
        abierta.agregar(1, siguiente)
        assertSame("sin candado, como siempre", siguiente[0], abierta.siguientes[0])
    }

    @Test
    fun tocar_otra_cancion_la_pone_a_sonar_y_despues_siguen_las_bloqueadas() {
        val f = Fila(4, indice = 0)
        f.candado.cerrar(f.lista, f.indice)
        val fijas = f.siguientes
        val album = nuevos(10, 11, 12)
        f.fijar(album, 1)
        assertSame(album[1], f.actual)
        assertEquals(fijas + album[2], f.siguientes)
        assertEquals(3, f.fijas)
        // «Mezclar la biblioteca»
        val todas = List(40) { E(50 + it) }
        f.aleatorio(true)
        f.fijar(todas, 7)
        assertSame(todas[7], f.actual)
        assertEquals(fijas, f.siguientes.take(3))
        assertNotEquals(todas.drop(8), f.siguientes.drop(3))
    }

    @Test
    fun arrastrar_no_las_mueve_ni_mete_nada_en_medio() {
        val f = Fila(8, indice = 2)
        f.candado.cerrar(f.lista, f.indice, cuantas = 2) // 3 y 4
        val antes = f.lista.toList()
        for ((desde, a) in listOf(3 to 6, 4 to 3, 6 to 3, 6 to 4, 0 to 3, 2 to 0, 2 to 6, 0 to 2)) assertFalse("$desde a $a", f.mover(desde, a))
        assertEquals(antes, f.lista)
        assertTrue("las de detrás, entre ellas", f.mover(7, 5))
        assertTrue("las que ya sonaron, también", f.mover(0, 1))
        assertEquals(2, f.fijas)
    }

    @Test
    fun la_pantalla_solo_deja_arrastrar_a_donde_se_puede() {
        assertEquals(0..7, lugaresAlArrastrar(5, 2, bloqueadas = 0, total = 8))
        for (i in 0 until 8) for (a in 0 until 8) {
            if (i == a) continue
            val f = Fila(8, indice = 2)
            f.candado.cerrar(f.lista, f.indice, cuantas = 2)
            if (a in lugaresAlArrastrar(i, 2, 2, 8)) assertTrue("$i a $a", f.mover(i, a))
        }
        assertEquals(3..3, lugaresAlArrastrar(3, 2, 2, 8))
        assertEquals(5..7, lugaresAlArrastrar(6, 2, 2, 8))
        assertEquals(0..1, lugaresAlArrastrar(1, 2, 2, 8))
    }

    // ----- La cola guardada -----

    private val filas = (1L..6L).map { FilaCola(it, null, null) }
    private val estado = EstadoCola(VERSION_COLA_GUARDADA, 1, 2, 0, 0, false, bloqueadas = 3) // bloqueadas: 3, 4 y 5

    @Test
    fun se_guarda_y_se_lee_con_la_cola() = BaseSqlPrueba().use { b ->
        TablasCola.crear(b)
        val t = TablasCola(b)
        t.escribir(filas, estado, null, 1)
        assertEquals(estado, t.leer().second)
        t.escribir(null, estado.copy(bloqueadas = 0), null, 2)
        assertEquals(0, t.leer().second!!.bloqueadas)
    }

    @Test
    fun una_base_de_antes_se_abre_sin_candado() = BaseSqlPrueba().use { b ->
        TablasCola.crear(b)
        TablasCola(b).escribir(filas, estado, null, 1)
        b.ejecutar("DROP TABLE extras")
        TablasCola.crear(b) // al abrirla
        assertEquals(estado.copy(bloqueadas = 0), TablasCola(b).leer().second)
    }

    @Test
    fun al_restaurar_siguen_bloqueadas_las_que_quedan() {
        assertEquals(3, planRestauracion(filas, estado) { true }!!.bloqueadas)
        assertEquals("se borró la 4", 2, planRestauracion(filas, estado) { it != 3 }!!.bloqueadas)
        // Se borró la que sonaba: ahora suena la primera bloqueada
        assertEquals(2, planRestauracion(filas, estado) { it != 1 }!!.bloqueadas)
        assertEquals(0, planRestauracion(filas, estado) { it < 2 }!!.bloqueadas)
    }

    @Test
    fun el_aviso_dice_lo_que_paso() {
        assertEquals("Las 3 siguientes quedaron bloqueadas", avisoDeCandado(0, 3))
        assertEquals("La siguiente quedó bloqueada", avisoDeCandado(0, 1))
        assertEquals("Las siguientes ya se pueden cambiar", avisoDeCandado(3, 0))
        assertEquals("No hay siguientes que bloquear", avisoDeCandado(0, 0))
    }

    @Test
    fun reproducir_siguiente_dice_donde_quedan() {
        assertEquals("Sonarán después de las bloqueadas", avisoDeSiguiente(varias = true, bloqueadas = 3))
        assertEquals("Sonará después de las bloqueadas", avisoDeSiguiente(varias = false, bloqueadas = 3))
        assertEquals("Sonarán después de la canción actual", avisoDeSiguiente(varias = true, bloqueadas = 0))
        assertEquals("Sonará después de la canción actual", avisoDeSiguiente(varias = false, bloqueadas = 0))
    }

    // Las vistas de una playlist usan una copia de las acciones: también debe saber del candado
    @Test
    fun el_aviso_vale_tambien_desde_una_playlist() {
        var fijas = 2
        val a = AccionesReproductor({ _, _, _ -> }, { _, _ -> }, {}, {}, {}, {}, { _, _ -> }, { _, _ -> }, {}, {}, {}, {}, {}, { _, _ -> }, bloqueadas = { fijas })
        assertEquals("Sonarán después de las bloqueadas", a.desdePlaylist("x").avisoDeSiguiente(varias = true))
        fijas = 0
        assertEquals("Sonarán después de la canción actual", a.desdePlaylist("x").avisoDeSiguiente(varias = true))
    }
}
