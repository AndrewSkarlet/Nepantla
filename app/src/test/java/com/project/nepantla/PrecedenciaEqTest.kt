package com.project.nepantla

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// 0.16.0 #2: precedencia de EQ global, de playlist y de canción, guardada en SQLite
class PrecedenciaEqTest {
    // ----- La regla pura -----
    private val todo = AsignacionesEq(global = 1, playlist = 2, cancion = 3)
    private fun ef(c: ContextoEq, a: AsignacionesEq = todo) = perfilEfectivo(c, a)

    @Test
    fun sin_nada_no_hay_ecualizador() {
        for (o in OrigenEq.entries) assertEquals(EqEfectivo(FuenteEq.NINGUNO, null), ef(ContextoEq(o, 10, "Rock"), AsignacionesEq()))
    }

    @Test
    fun solo_global_suena_en_todas_partes() {
        for (o in OrigenEq.entries) assertEquals(EqEfectivo(FuenteEq.GLOBAL, 1), ef(ContextoEq(o, 10, "Rock"), AsignacionesEq(global = 1)))
    }

    @Test
    fun la_cancion_manda_desde_la_biblioteca_y_la_busqueda() {
        assertEquals(EqEfectivo(FuenteEq.CANCION, 3), ef(ContextoEq(OrigenEq.BIBLIOTECA, 10)))
        assertEquals(EqEfectivo(FuenteEq.CANCION, 3), ef(ContextoEq(OrigenEq.BUSQUEDA, 10)))
        // Sin EQ de canción: el global
        assertEquals(EqEfectivo(FuenteEq.GLOBAL, 1), ef(ContextoEq(OrigenEq.BIBLIOTECA, 10), todo.copy(cancion = null)))
    }

    @Test
    fun en_una_playlist_manda_la_playlist_y_no_la_cancion() {
        assertEquals(EqEfectivo(FuenteEq.PLAYLIST, 2), ef(ContextoEq(OrigenEq.PLAYLIST, 10, "Rock")))
        // La playlist sin EQ: el global, aunque la canción tenga el suyo
        assertEquals(EqEfectivo(FuenteEq.GLOBAL, 1), ef(ContextoEq(OrigenEq.PLAYLIST, 10, "Rock"), todo.copy(playlist = null)))
        // Sin global tampoco: nada (el de canción no se aplica dentro de una playlist)
        assertEquals(EqEfectivo(FuenteEq.NINGUNO, null), ef(ContextoEq(OrigenEq.PLAYLIST, 10, "Rock"), AsignacionesEq(cancion = 3)))
    }

    @Test
    fun la_playlist_no_cuenta_fuera_de_la_playlist() {
        // Desde la biblioteca, el EQ de una playlist no se aplica (aunque se haya leído)
        assertEquals(EqEfectivo(FuenteEq.GLOBAL, 1), ef(ContextoEq(OrigenEq.BIBLIOTECA, 10), AsignacionesEq(global = 1, playlist = 2)))
        assertEquals(EqEfectivo(FuenteEq.GLOBAL, 1), ef(ContextoEq(OrigenEq.OTRO, 10, "Rock")))
        // Una playlist sin clave: como sin playlist
        assertEquals(EqEfectivo(FuenteEq.GLOBAL, 1), ef(ContextoEq(OrigenEq.PLAYLIST, 10, null)))
    }

    @Test
    fun sin_origen_conocido_solo_el_global() {
        assertEquals(EqEfectivo(FuenteEq.GLOBAL, 1), ef(ContextoEq(OrigenEq.OTRO, 10)))
        // Canción sin id: no se puede buscar su EQ
        assertEquals(EqEfectivo(FuenteEq.GLOBAL, 1), ef(ContextoEq(OrigenEq.BIBLIOTECA, null)))
    }

    @Test
    fun un_perfil_que_ya_no_existe_se_salta() {
        val existe = { id: Long -> id != 3L && id != 2L }
        assertEquals(EqEfectivo(FuenteEq.GLOBAL, 1), perfilEfectivo(ContextoEq(OrigenEq.BIBLIOTECA, 10), todo, existe))
        assertEquals(EqEfectivo(FuenteEq.GLOBAL, 1), perfilEfectivo(ContextoEq(OrigenEq.PLAYLIST, 10, "Rock"), todo, existe))
    }

    // ----- Guardado en SQLite (el SQL real, por JDBC) -----
    private val base = BaseSqlPrueba()
    private val perfiles = PerfilesEq(base)
    private val asig = AsignacionesEqSql(base)
    private fun nuevo(nombre: String) = perfiles.crear(nombre, PerfilEq()).valor!!.id

    @After fun cerrar() = base.close()

    @Test
    fun cada_caso_desde_la_base() {
        val g = nuevo("Global")
        val p = nuevo("De la playlist")
        val c = nuevo("De la canción")
        val bib = ContextoEq(OrigenEq.BIBLIOTECA, 10)
        val lista = ContextoEq(OrigenEq.PLAYLIST, 10, "Rock")
        assertEquals(FuenteEq.NINGUNO, asig.efectivo(bib).fuente)
        assertTrue(asig.fijarGlobal(g).ok)
        assertEquals(EqEfectivo(FuenteEq.GLOBAL, g), asig.efectivo(bib))
        assertEquals(EqEfectivo(FuenteEq.GLOBAL, g), asig.efectivo(lista))
        assertTrue(asig.fijarPlaylist("Rock", p).ok)
        assertEquals(EqEfectivo(FuenteEq.PLAYLIST, p), asig.efectivo(lista))
        assertEquals(EqEfectivo(FuenteEq.GLOBAL, g), asig.efectivo(ContextoEq(OrigenEq.PLAYLIST, 10, "Jazz")))
        assertEquals(EqEfectivo(FuenteEq.GLOBAL, g), asig.efectivo(bib))
        assertTrue(asig.fijarCancion(10, c).ok)
        assertEquals(EqEfectivo(FuenteEq.CANCION, c), asig.efectivo(bib))
        assertEquals(EqEfectivo(FuenteEq.CANCION, c), asig.efectivo(ContextoEq(OrigenEq.BUSQUEDA, 10)))
        assertEquals(EqEfectivo(FuenteEq.PLAYLIST, p), asig.efectivo(lista), "dentro de la playlist manda la playlist")
        assertEquals(EqEfectivo(FuenteEq.GLOBAL, g), asig.efectivo(ContextoEq(OrigenEq.BIBLIOTECA, 11)), "otra canción")
        // Quitar
        assertTrue(asig.fijarCancion(10, null).ok)
        assertNull(asig.deCancion(10))
        assertTrue(asig.fijarGlobal(null).ok)
        assertEquals(FuenteEq.NINGUNO, asig.efectivo(bib).fuente)
    }

    private fun assertEquals(esperado: Any?, real: Any?, mensaje: String) = org.junit.Assert.assertEquals(mensaje, esperado, real)

    @Test
    fun no_se_asigna_un_perfil_que_no_existe() {
        assertEquals("PERFIL_INEXISTENTE", asig.fijarGlobal(99).errores.single().codigo)
        assertEquals("PERFIL_INEXISTENTE", asig.fijarPlaylist("Rock", 99).errores.single().codigo)
        assertEquals("PERFIL_INEXISTENTE", asig.fijarCancion(10, 99).errores.single().codigo)
        assertNull(asig.global())
    }

    @Test
    fun borrar_el_perfil_quita_sus_asignaciones() {
        val g = nuevo("Global")
        val x = nuevo("X")
        asig.fijarGlobal(g)
        asig.fijarPlaylist("Rock", x)
        asig.fijarCancion(10, x)
        assertEquals(UsosEq(false, listOf("Rock"), listOf(10L)), asig.usosDe(x))
        assertTrue(perfiles.borrar(x))
        assertFalse(asig.usosDe(x).enUso)
        assertEquals(EqEfectivo(FuenteEq.GLOBAL, g), asig.efectivo(ContextoEq(OrigenEq.PLAYLIST, 10, "Rock")))
        assertEquals(EqEfectivo(FuenteEq.GLOBAL, g), asig.efectivo(ContextoEq(OrigenEq.BIBLIOTECA, 10)))
        perfiles.borrar(g)
        assertEquals(FuenteEq.NINGUNO, asig.efectivo(ContextoEq(OrigenEq.BIBLIOTECA, 10)).fuente)
    }

    @Test
    fun la_playlist_renombrada_conserva_su_eq_y_la_borrada_lo_pierde() {
        val p = nuevo("P")
        asig.fijarPlaylist("Rock", p)
        asig.renombrarPlaylist("Rock", "Rock clásico")
        assertNull(asig.dePlaylist("Rock"))
        assertEquals(p, asig.dePlaylist("Rock clásico"))
        asig.borrarPlaylist("Rock clásico")
        assertNull(asig.dePlaylist("Rock clásico"))
    }

    @Test
    fun cambiar_la_asignacion_reemplaza_y_persiste() {
        val a = nuevo("A")
        val b = nuevo("B")
        asig.fijarPlaylist("Rock", a)
        asig.fijarPlaylist("Rock", b)
        assertEquals(b, asig.dePlaylist("Rock"))
        // Otra instancia sobre la misma base ve lo mismo
        assertEquals(b, AsignacionesEqSql(base).dePlaylist("Rock"))
        assertEquals(UsosEq(false, emptyList(), emptyList()), asig.usosDe(a))
    }
}
