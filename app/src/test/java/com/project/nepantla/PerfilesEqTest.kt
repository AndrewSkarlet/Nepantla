package com.project.nepantla

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// 0.16.0 #1: perfiles con nombre guardados en SQLite (el SQL real, por JDBC)
class PerfilesEqTest {
    private var t = 1_000L
    private val base = BaseSqlPrueba()
    private val perfiles = PerfilesEq(base) { t++ }
    private val bajos = PerfilEq(bandas = listOf(BandaEq(TipoFiltroEq.SHELF_BAJO, 105.0, 0.7, gananciaDb = 4.0)))

    @After fun cerrar() = base.close()

    @Test
    fun crear_listar_y_obtener() {
        val b = perfiles.crear("  Bajos   fuertes ", bajos).valor!!
        assertEquals("Bajos fuertes", b.nombre)
        perfiles.crear("audífonos", PerfilEq())
        perfiles.crear("Altavoz", PerfilEq(modo = ModoEq.GRAFICO))
        // Por nombre, sin distinguir mayúsculas
        assertEquals(listOf("Altavoz", "audífonos", "Bajos fuertes"), perfiles.listar().map { it.nombre })
        assertEquals(bajos, perfiles.obtener(b.id)!!.perfil)
        assertNull(perfiles.obtener(999))
    }

    @Test
    fun el_nombre_es_unico_sin_mayusculas_ni_espacios() {
        perfiles.crear("Rock", bajos)
        assertEquals("NOMBRE_REPETIDO", perfiles.crear(" rock ", bajos).errores.single().codigo)
        assertEquals("NOMBRE_VACIO", perfiles.crear("   ", bajos).errores.single().codigo)
        assertEquals("NOMBRE_LARGO", perfiles.crear("x".repeat(61), bajos).errores.single().codigo)
        assertEquals(1, perfiles.listar().size)
    }

    @Test
    fun no_guarda_un_perfil_invalido() {
        val malo = PerfilEq(bandas = listOf(BandaEq(frecuenciaHz = 5.0)))
        val r = perfiles.crear("Malo", malo)
        assertEquals("FUERA_DE_RANGO", r.errores.single().codigo)
        assertTrue(perfiles.listar().isEmpty())
        val b = perfiles.crear("Bueno", bajos).valor!!
        assertFalse(perfiles.guardar(b.id, malo).ok)
        assertEquals(bajos, perfiles.obtener(b.id)!!.perfil)
    }

    @Test
    fun guardar_cambia_el_contenido_y_la_fecha() {
        val b = perfiles.crear("Bajos", bajos).valor!!
        val nuevo = EditorEq.agregarBanda(bajos, BandaEq(TipoFiltroEq.PICO, 3000.0, 2.0, gananciaDb = -2.0)).valor!!
        val g = perfiles.guardar(b.id, nuevo).valor!!
        assertEquals(nuevo, perfiles.obtener(b.id)!!.perfil)
        assertTrue(g.modificado > b.modificado)
        assertEquals(b.creado, perfiles.obtener(b.id)!!.creado)
        assertEquals("PERFIL_INEXISTENTE", perfiles.guardar(999, nuevo).errores.single().codigo)
    }

    @Test
    fun duplicar_pone_copia_y_numera() {
        val b = perfiles.crear("Rock", bajos).valor!!
        assertEquals("Rock (copia)", perfiles.duplicar(b.id).valor!!.nombre)
        assertEquals("Rock (copia 2)", perfiles.duplicar(b.id).valor!!.nombre)
        // La copia de una copia no acumula sufijos
        val c = perfiles.listar().first { it.nombre == "Rock (copia)" }
        assertEquals("Rock (copia 3)", perfiles.duplicar(c.id).valor!!.nombre)
        assertEquals("Mío", perfiles.duplicar(b.id, "Mío").valor!!.nombre)
        assertEquals("NOMBRE_REPETIDO", perfiles.duplicar(b.id, "rock").errores.single().codigo)
        assertTrue(perfiles.listar().all { it.perfil == bajos })
        assertEquals("PERFIL_INEXISTENTE", perfiles.duplicar(999).errores.single().codigo)
    }

    @Test
    fun renombrar_y_borrar() {
        val a = perfiles.crear("A", bajos).valor!!
        perfiles.crear("B", bajos)
        assertEquals("NOMBRE_REPETIDO", perfiles.renombrar(a.id, "b").errores.single().codigo)
        // Cambiar solo mayúsculas del propio nombre sí se puede
        assertEquals("a", perfiles.renombrar(a.id, "a").valor!!.nombre)
        assertEquals("Nuevo", perfiles.renombrar(a.id, " Nuevo ").valor!!.nombre)
        assertTrue(perfiles.borrar(a.id))
        assertFalse(perfiles.borrar(a.id))
        assertEquals(listOf("B"), perfiles.listar().map { it.nombre })
        // El nombre borrado queda libre
        assertTrue(perfiles.crear("Nuevo", bajos).ok)
    }

    @Test
    fun nombre_de_copia_respeta_el_largo() {
        val largo = "x".repeat(NOMBRE_EQ_MAX)
        val c = nombreDeCopia(largo) { false }
        assertTrue(c.length <= NOMBRE_EQ_MAX)
        assertTrue(c.endsWith(" (copia)"))
    }
}
