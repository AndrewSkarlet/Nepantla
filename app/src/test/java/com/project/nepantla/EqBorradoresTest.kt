package com.project.nepantla

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Interfaz 1.2.0 #19: ajustar sin tocar el perfil, guardar y establecer
class EqBorradoresTest {
    private val base = BaseSqlPrueba()
    private val perfiles = PerfilesEq(base)
    private val asignaciones = AsignacionesEqSql(base)
    private val edicion = EdicionEq(base, perfiles, asignaciones)
    private val borradores = BorradoresEqSql(base)

    private val graves = PerfilEq(modo = ModoEq.GRAFICO, graficoDb = AJUSTES_RAPIDOS_EQ[1].second)
    private val voz = PerfilEq(modo = ModoEq.GRAFICO, graficoDb = AJUSTES_RAPIDOS_EQ[3].second)
    private val filtros = PerfilEq(bandas = listOf(BandaEq(TipoFiltroEq.NOTCH, 60.0, 30.0), BandaEq(TipoFiltroEq.SHELF_BAJO, 105.0, pendiente = 0.8, gananciaDb = 5.5)))
    private val lista = ObjetivoEq.playlist("Rock")

    @After
    fun cerrar() = base.close()

    private fun crear(nombre: String, p: PerfilEq) = perfiles.crear(nombre, p).valor!!
    private fun suena(c: ContextoEq, b: Map<ObjetivoEq, BorradorEq> = emptyMap()) = eqConBorradores(c, asignaciones.asignaciones(c), b::get, perfiles::obtener)

    @Test
    fun lo_que_se_mueve_suena_pero_el_perfil_no_cambia() {
        val g = crear("Mío", graves)
        asignaciones.fijarGlobal(g.id)
        val movido = mapOf(ObjetivoEq.GLOBAL to BorradorEq(voz, "Mío", g.id))
        assertEquals(voz.aJson(), suena(ContextoEq(1), movido).texto)
        assertEquals("Mío (sin guardar)", suena(ContextoEq(1), movido).nombre)
        assertEquals(graves, perfiles.obtener(g.id)!!.perfil)
        assertEquals("al descartarlo vuelve", graves.aJson(), suena(ContextoEq(1)).texto)
    }

    @Test
    fun un_borrador_respeta_la_precedencia_y_el_de_una_lista_sin_establecer_no_suena() {
        val g = crear("Global", graves)
        asignaciones.fijarGlobal(g.id)
        asignaciones.fijarCancion(1, crear("De la canción", voz).id)
        val c = ContextoEq(1, "nombre:a|b", "Rock")
        assertEquals("el global movido no le gana a la canción", FuenteEq.CANCION, suena(c, mapOf(ObjetivoEq.GLOBAL to BorradorEq(filtros))).fuente)
        assertEquals(FuenteEq.CANCION, suena(c, mapOf(lista to BorradorEq(filtros, suena = false))).fuente)
        assertEquals(FuenteEq.PLAYLIST, suena(c, mapOf(lista to BorradorEq(filtros))).fuente)
        assertEquals(FuenteEq.ALBUM, suena(ContextoEq(2, "nombre:a|b"), mapOf(ObjetivoEq.album("nombre:a|b") to BorradorEq(filtros))).fuente)
    }

    @Test
    fun lo_no_guardado_sigue_al_volver_a_abrir_la_app() {
        val b = BorradorEq(filtros.copy(graficoDb = graves.graficoDb), "Mis audífonos", 7, suena = false)
        borradores.poner(lista, b)
        borradores.poner(ObjetivoEq.GLOBAL, BorradorEq(voz))
        borradores.poner(ObjetivoEq.GLOBAL, BorradorEq(graves))
        assertEquals(mapOf(lista to b, ObjetivoEq.GLOBAL to BorradorEq(graves)), BorradoresEqSql(base).todos())
        borradores.quitar(lista)
        assertEquals(setOf(ObjetivoEq.GLOBAL), borradores.todos().keys)
    }

    @Test
    fun guardar_con_el_mismo_nombre_actualiza_y_con_otro_crea() {
        val g = crear("Mío", graves)
        assertEquals(g.id, edicion.guardar(ObjetivoEq.GLOBAL, voz, " mío ", g.id).valor!!.id)
        assertEquals(voz, perfiles.obtener(g.id)!!.perfil)
        val otro = edicion.guardar(ObjetivoEq.cancion(5), filtros, "Otro", g.id).valor!!
        assertEquals(otro.id, asignaciones.deCancion(5))
        assertEquals("el primero se queda como estaba", voz, perfiles.obtener(g.id)!!.perfil)
        // Un nombre de otro perfil no lo pisa
        assertEquals("NOMBRE_REPETIDO", edicion.guardar(ObjetivoEq.GLOBAL, graves, "Otro", g.id).errores.single().codigo)
        assertEquals(filtros, perfiles.obtener(otro.id)!!.perfil)
    }

    @Test
    fun establecer_guarda_un_perfil_con_el_nombre_de_la_lista_y_despues_actualiza_ese() {
        val suyo = edicion.establecer(lista, graves, "Rock", "lista", null).valor!!
        assertEquals("Rock", suyo.nombre)
        assertEquals(suyo.id, asignaciones.dePlaylist("Rock"))
        assertEquals(suyo.id, edicion.establecer(lista, voz, "Rock", "lista", suyo.id).valor!!.id)
        assertEquals("sin duplicar", 1, perfiles.listar().size)
        assertEquals(voz, perfiles.obtener(suyo.id)!!.perfil)
    }

    @Test
    fun usar_el_general_no_borra_perfiles_y_al_volver_a_establecer_usa_el_mismo() {
        val suyo = edicion.establecer(lista, graves, "Rock", "lista", null).valor!!
        edicion.asignar(lista, null)
        assertNull(asignaciones.dePlaylist("Rock"))
        assertEquals(graves, perfiles.obtener(suyo.id)!!.perfil)
        assertEquals(suyo.id, edicion.establecer(lista, voz, "Rock", "lista", null).valor!!.id)
        assertEquals(1, perfiles.listar().size)
    }

    @Test
    fun establecer_no_altera_un_perfil_que_ya_tenias() {
        val mio = crear("Rock", graves)
        // Elegido sin cambios: se usa ese, sin copiarlo
        assertEquals(mio.id, edicion.establecer(lista, graves, "Rock", "lista", mio.id).valor!!.id)
        edicion.asignar(lista, null)
        // Con cambios, uno nuevo: el nombre de la lista ya está ocupado
        val suyo = edicion.establecer(lista, voz, "Rock", "lista", mio.id).valor!!
        assertEquals("Rock (lista)", suyo.nombre)
        assertEquals(graves, perfiles.obtener(mio.id)!!.perfil)
        // Dos canciones que se llaman igual
        assertEquals("Intro", edicion.establecer(ObjetivoEq.cancion(1), graves, "Intro", "Uno", null).valor!!.nombre)
        assertEquals("Intro (Dos)", edicion.establecer(ObjetivoEq.cancion(-9), graves, "Intro", "Dos", null).valor!!.nombre)
        assertEquals("Intro (Dos 2)", edicion.establecer(ObjetivoEq.cancion(3), graves, "Intro", "Dos", null).valor!!.nombre)
    }

    @Test
    fun la_lista_renombrada_conserva_su_perfil_y_borrada_no_lo_borra() {
        val suyo = edicion.establecer(lista, graves, "Rock", "lista", null).valor!!
        asignaciones.renombrarPlaylist("Rock", "Metal")
        assertEquals("Metal", perfiles.obtener(suyo.id)!!.nombre)
        assertEquals(suyo.id, edicion.establecer(ObjetivoEq.playlist("Metal"), voz, "Metal", "lista", suyo.id).valor!!.id)
        // Si el nombre nuevo es de otro perfil, el suyo conserva el que tenía
        crear("Jazz", graves)
        asignaciones.renombrarPlaylist("Metal", "Jazz")
        assertEquals("Metal", perfiles.obtener(suyo.id)!!.nombre)
        assertEquals(suyo.id, asignaciones.dePlaylist("Jazz"))
        asignaciones.borrarPlaylist("Jazz")
        assertNull(edicion.propio(ObjetivoEq.playlist("Jazz")))
        assertEquals(2, perfiles.listar().size)
    }

    @Test
    fun cuantos_hay_y_restablecer_todos_conserva_los_perfiles() {
        val g = crear("Mío", graves)
        asignaciones.fijarGlobal(g.id)
        asignaciones.fijarCancion(1, g.id); asignaciones.fijarCancion(-2, g.id); asignaciones.fijarAlbum("nombre:a|b", g.id)
        edicion.establecer(lista, voz, "Rock", "lista", null)
        borradores.poner(ObjetivoEq.GLOBAL, BorradorEq(voz))
        val r = edicion.resumen()
        assertEquals(listOf(2, 1, 1), listOf(FuenteEq.CANCION, FuenteEq.ALBUM, FuenteEq.PLAYLIST).map(r::cuantos))
        assertEquals("Global · 2 canciones · 1 álbum", r.usosDe(g.id))
        assertEquals(EqDePista.NINGUNO.fuente, run { edicion.restablecerTodo(); suena(ContextoEq(1, "nombre:a|b", "Rock")).fuente })
        assertTrue(edicion.resumen().usos.isEmpty() && borradores.todos().isEmpty())
        assertEquals(listOf("Mío", "Rock"), perfiles.listar().map { it.nombre })
        assertEquals("Sin usar", edicion.resumen().usosDe(g.id))
    }

    @Test
    fun cada_dispositivo_tiene_el_suyo_y_el_global_no_cambia() {
        val g = crear("Mío", graves)
        asignaciones.fijarGlobal(g.id)
        val audifonos = ObjetivoEq.dispositivo("8|audífonos")
        val suyo = edicion.establecer(audifonos, voz, "Bluetooth · Audífonos", "dispositivo", null).valor!!
        val conAudifonos = ContextoEq(1, dispositivo = "8|audífonos")
        assertEquals(voz.aJson(), suena(conAudifonos).texto)
        assertEquals(FuenteEq.DISPOSITIVO, suena(conAudifonos).fuente)
        assertEquals("en otra salida suena el global", graves.aJson(), suena(ContextoEq(1, dispositivo = "ALTAVOZ")).texto)
        assertEquals("1 dispositivo", edicion.resumen().usosDe(suyo.id))
        assertEquals(listOf("8|audífonos"), asignaciones.usosDe(suyo.id).dispositivos)
        // Lo movido sin guardar en el global no le gana
        assertEquals(FuenteEq.DISPOSITIVO, suena(conAudifonos, mapOf(ObjetivoEq.GLOBAL to BorradorEq(filtros))).fuente)
        edicion.asignar(audifonos, null)
        assertEquals("«Usar el general»", graves.aJson(), suena(conAudifonos).texto)
        // Borrar el perfil, o restablecer todo, también lo quita
        edicion.asignar(audifonos, suyo.id)
        perfiles.borrar(suyo.id)
        assertNull(asignaciones.deDispositivo("8|audífonos"))
        edicion.asignar(audifonos, g.id)
        edicion.restablecerTodo()
        assertEquals(FuenteEq.NINGUNO, suena(conAudifonos).fuente)
    }

    @Test
    fun guardar_para_un_dispositivo_no_toca_el_global() {
        val g = crear("Mío", graves)
        asignaciones.fijarGlobal(g.id)
        val nuevo = edicion.guardar(ObjetivoEq.dispositivo("CABLE"), voz, "Para los de cable", g.id).valor!!
        assertEquals(g.id, asignaciones.global())
        assertEquals(graves, perfiles.obtener(g.id)!!.perfil)
        assertEquals(nuevo.id, asignaciones.deDispositivo("CABLE"))
    }

    @Test
    fun el_modo_grafico_no_borra_el_parametrico() {
        val enGrafico = EditorEq.cambiarGrafico(filtros.copy(modo = ModoEq.GRAFICO), 0, 4.0).valor!!
        assertEquals(filtros.bandas, enGrafico.bandas)
        assertEquals("también después de guardarlo", filtros.bandas, crear("x", enGrafico).let { perfiles.obtener(it.id)!!.perfil.bandas })
        assertEquals(filtros.bandas, aplanar(enGrafico).bandas)
        assertEquals(filtros.bandas, conImportado(filtros, graves).bandas)
        assertEquals(graves.graficoDb, conImportado(graves, filtros).graficoDb)
    }

    @Test
    fun restablecer_en_parametrico_apaga_lo_que_no_tiene_ganancia() {
        val p = aplanar(filtros.copy(preampAutomatico = false, preampDb = -6.0))
        assertTrue(p.preampAutomatico)
        assertFalse(p.bandas[0].activa)
        assertEquals(0.0, p.bandas[1].gananciaDb, 0.0)
        assertTrue(p.bandas[1].activa)
    }

    @Test
    fun las_canciones_de_las_carpetas_elegidas_tambien_pueden_tener_su_eq() {
        val id = idArchivoPropio("content://x/Música/a.dsf")
        assertNull("aún no está en la biblioteca", contextoEqDe("$id", null, null, null, null).mediaId)
        // android.net.Uri no se puede crear en la JVM de pruebas; aquí solo importa que esté registrada
        @Suppress("UNCHECKED_CAST")
        val propios = UrisCanciones::class.java.getDeclaredField("propios").apply { isAccessible = true }.get(UrisCanciones) as MutableMap<Long, Any>
        propios[id] = Any()
        try { assertEquals(id, contextoEqDe("$id", null, null, null, null).mediaId) } finally { propios.remove(id) }
    }
}
