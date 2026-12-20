package com.project.nepantla

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// 0.16.0 #4D: el EQ de cada canción en la app (perfil efectivo, petición, caché, edición en vivo,
// migración del global temporal, playlist renombrada o borrada)
class EqPorPistaTest {
    private val base = BaseSqlPrueba()
    private var cambios = 0
    private val perfiles = PerfilesEq(base, alCambiar = { cambios++ })
    private val asignaciones = AsignacionesEqSql(base, alCambiar = { cambios++ })

    @After
    fun cerrar() = base.close()

    private val graves = PerfilEq.desdeJson("""{"version":1,"modo":"PARAMETRICO","parametrico":{"bandas":[{"tipo":"SHELF_BAJO","frecuencia_hz":120,"q":0.7071,"ganancia_db":6}]}}""").valor!!
    private val medios = PerfilEq.desdeJson("""{"version":1,"modo":"PARAMETRICO","parametrico":{"bandas":[{"tipo":"PICO","frecuencia_hz":1500,"q":1,"ganancia_db":-9}]}}""").valor!!
    private val textoTemporal = """{"version":1,"activo":true,"modo":"GRAFICO","preamp":{"modo":"AUTOMATICO"},"grafico":{"ganancias_db":[3,0,0,0,0,0,0,0,0,-2]}}"""

    private fun eqDe(c: ContextoEq): EqDePista {
        val e = asignaciones.efectivo(c)
        return EqDePista.de(e, e.perfilId?.let(perfiles::obtener))
    }

    // ----- Lo que viaja a Core -----

    @Test
    fun el_eq_de_la_pista_lleva_el_texto_y_su_hash() {
        val g = perfiles.crear("Graves", graves).valor!!
        val eq = EqDePista.de(EqEfectivo(FuenteEq.ALBUM, g.id), g)
        assertEquals(graves.aJson(), eq.texto)
        assertEquals(MemoriaAdaptativo.hashPerfil(graves.aJson()), eq.hash)
        // A Core va con su nombre y nivel (para sus eventos); el hash es el del perfil sin ellos
        val motor = JSONObject(eq.textoMotor)
        assertEquals("Graves", motor.getString("nombre"))
        assertEquals("ALBUM", motor.getString("nivel"))
        assertEquals(graves, PerfilEq.desdeJson(eq.textoMotor).valor)
        assertEquals(MotorNepantla.EQ_PISTA_SIN_EQ, "null")
        assertEquals(MotorNepantla.EQ_PISTA_GLOBAL, "")
        assertEquals("«Graves» (álbum)", eq.descripcion())
        val j = eq.aJson()
        assertEquals("ALBUM", j.getString("nivel"))
        assertEquals("Graves", j.getString("perfil"))
        // Sin perfil: "null" para fijarEcualizadorPista
        assertEquals(EqDePista.NINGUNO, EqDePista.de(EqEfectivo(FuenteEq.NINGUNO, null), null))
        assertEquals("null", EqDePista.NINGUNO.textoMotor)
        assertNull(EqDePista.NINGUNO.hash)
        assertEquals("ninguno", NOMBRES_NIVEL_EQ[FuenteEq.NINGUNO])
    }

    @Test
    fun la_peticion_lleva_el_campo_eq_y_la_memoria_de_ese_perfil() {
        val rg = """{"modo":"PISTA","preamp_db":0,"eq_adaptativo_db":-1.0,"eq_perfil":"viejo"}"""
        val g = perfiles.crear("Graves", graves).valor!!
        val eq = EqDePista.de(EqEfectivo(FuenteEq.GLOBAL, g.id), g)
        val con = JSONObject(peticionConEq(rg, eq, -2.5))
        assertEquals("PISTA", con.getString("modo"))
        assertEquals("SHELF_BAJO", con.getJSONObject("eq").getJSONObject("parametrico").getJSONArray("bandas").getJSONObject(0).getString("tipo"))
        assertEquals(eq.hash, con.getString("eq_perfil"))
        assertEquals("Graves", con.getJSONObject("eq").getString("nombre"))
        assertEquals("GLOBAL", con.getJSONObject("eq").getString("nivel"))
        assertEquals(-2.5, con.getDouble("eq_adaptativo_db"), 0.0)
        // Sin memoria: ni la del perfil anterior
        val sin = JSONObject(peticionConEq(rg, eq, null))
        assertFalse(sin.has("eq_adaptativo_db"))
        assertEquals(eq.hash, sin.getString("eq_perfil"))
        // Sin EQ: eq = null (no ausente: ausente sería «el global de Core»)
        val ninguno = JSONObject(peticionConEq(rg, EqDePista.NINGUNO, -3.0))
        assertTrue(ninguno.has("eq") && ninguno.isNull("eq"))
        assertFalse(ninguno.has("eq_perfil"))
        assertFalse(ninguno.has("eq_adaptativo_db"))
    }

    @Test
    fun el_contexto_sale_del_media_item() {
        val c = contextoEqDe("42", "Abbey Road", "The Beatles", "Paul", "Rock")
        assertEquals(42L, c.mediaId)
        assertEquals(claveAlbumEq("Abbey Road", "The Beatles", "Paul"), c.album)
        assertEquals("Rock", c.playlist)
        // Igual que la clave de la biblioteca (la que guarda la interfaz)
        assertEquals("nombre:abbey road|the beatles", c.album)
        // Un archivo abierto de fuera (id negativo o no numérico) no es una canción de MediaStore
        assertNull(contextoEqDe("-3", null, null, null, null).mediaId)
        assertNull(contextoEqDe("content://x", null, null, null, null).mediaId)
    }

    @Test
    fun solo_se_avisa_a_core_si_cambia_el_sonido() {
        val a = perfiles.crear("A", graves).valor!!
        val b = perfiles.crear("B", graves).valor!!
        val c = perfiles.crear("C", medios).valor!!
        val ea = EqDePista.de(EqEfectivo(FuenteEq.CANCION, a.id), a)
        assertTrue(cambiaElSonido(null, ea))
        // Otro nivel u otro nombre con el mismo contenido: mismo hash, nada que mandar
        assertFalse(cambiaElSonido(ea, EqDePista.de(EqEfectivo(FuenteEq.GLOBAL, b.id), b)))
        assertTrue(cambiaElSonido(ea, EqDePista.de(EqEfectivo(FuenteEq.CANCION, c.id), c)))
        assertTrue(cambiaElSonido(ea, EqDePista.NINGUNO))
        assertFalse(cambiaElSonido(EqDePista.NINGUNO, EqDePista.NINGUNO))
    }

    // ----- Caché y generación -----

    @Test
    fun la_cache_se_vacia_al_cambiar_la_generacion() {
        var generacion = 0L
        val cache = CacheEqPistas({ generacion }) { eqDe(it) }
        val c = ContextoEq(mediaId = 1, album = "nombre:x|y")
        assertEquals(EqDePista.NINGUNO, cache.de(c))
        assertEquals(EqDePista.NINGUNO, cache.de(c))
        assertEquals(1, cache.calculos)
        // La canción recibe un perfil: la base avisa (generación) y se recalcula
        val g = perfiles.crear("Graves", graves).valor!!
        asignaciones.fijarCancion(1, g.id)
        assertEquals(EqDePista.NINGUNO, cache.de(c)) // sin aviso, la caché manda
        generacion++
        val eq = cache.de(c)
        assertEquals(FuenteEq.CANCION, eq.fuente)
        assertEquals("Graves", eq.nombre)
        assertEquals(2, cache.calculos)
        // Otro contexto se calcula aparte
        assertEquals(EqDePista.NINGUNO, cache.de(ContextoEq(mediaId = 2)))
        assertEquals(3, cache.calculos)
    }

    @Test
    fun la_cache_tiene_tope() {
        val cache = CacheEqPistas({ 0L }, maximo = 4) { EqDePista.NINGUNO }
        repeat(10) { cache.de(ContextoEq(mediaId = it.toLong())) }
        assertEquals(10, cache.calculos)
        cache.de(ContextoEq(mediaId = 9))
        assertEquals(10, cache.calculos)
    }

    @Test
    fun cada_cambio_de_perfiles_o_asignaciones_avisa() {
        val antes = cambios
        val g = perfiles.crear("Graves", graves).valor!!
        perfiles.guardar(g.id, medios)
        perfiles.renombrar(g.id, "Medios")
        val d = perfiles.duplicar(g.id).valor!!
        asignaciones.fijarGlobal(g.id)
        asignaciones.fijarCancion(1, g.id)
        asignaciones.fijarAlbum("nombre:x|y", g.id)
        asignaciones.fijarPlaylist("Rock", g.id)
        asignaciones.renombrarPlaylist("Rock", "Roca")
        asignaciones.borrarPlaylist("Roca")
        perfiles.borrar(d.id)
        // 11 cambios (duplicar avisa también por el crear de dentro)
        assertTrue(cambios - antes >= 11)
        // Leer no avisa
        val leidos = cambios
        perfiles.listar(); asignaciones.efectivo(ContextoEq(1)); asignaciones.usosDe(g.id)
        assertEquals(leidos, cambios)
    }

    // ----- Edición en vivo (lo que recalcula el reproductor) -----

    @Test
    fun editar_un_perfil_cambia_el_hash_de_quien_lo_usa() {
        val g = perfiles.crear("Graves", graves).valor!!
        asignaciones.fijarGlobal(g.id)
        val c = ContextoEq(mediaId = 1, album = "nombre:x|y", playlist = "Rock")
        val antes = eqDe(c)
        assertEquals(FuenteEq.GLOBAL, antes.fuente)
        perfiles.guardar(g.id, medios)
        val despues = eqDe(c)
        assertTrue(cambiaElSonido(antes, despues))
        // La playlist de origen recibe otro: gana
        val m = perfiles.crear("Medios", graves).valor!!
        asignaciones.fijarPlaylist("Rock", m.id)
        assertEquals(FuenteEq.PLAYLIST, eqDe(c).fuente)
        // Borrar el perfil: vuelve al global
        perfiles.borrar(m.id)
        assertEquals(FuenteEq.GLOBAL, eqDe(c).fuente)
    }

    @Test
    fun playlist_renombrada_conserva_su_eq_y_borrada_lo_pierde() {
        val g = perfiles.crear("Graves", graves).valor!!
        asignaciones.fijarPlaylist("Rock", g.id)
        val antes = eqDe(ContextoEq(mediaId = 1, playlist = "Rock"))
        assertEquals(FuenteEq.PLAYLIST, antes.fuente)
        asignaciones.renombrarPlaylist("Rock", "Roca")
        // La cola sigue el nombre nuevo: mismo EQ, mismo hash (Core no cambia nada)
        val despues = eqDe(ContextoEq(mediaId = 1, playlist = "Roca"))
        assertFalse(cambiaElSonido(antes, despues))
        assertEquals(FuenteEq.NINGUNO, eqDe(ContextoEq(mediaId = 1, playlist = "Rock")).fuente)
        asignaciones.borrarPlaylist("Roca")
        assertEquals(FuenteEq.NINGUNO, eqDe(ContextoEq(mediaId = 1, playlist = "Roca")).fuente)
    }

    @Test
    fun la_cola_guardada_sigue_a_la_playlist() {
        val t = TablasCola(base)
        TablasCola.crear(base)
        val filas = listOf(FilaCola(1, null, 0, "Rock"), FilaCola(2, null, 1, null), FilaCola(3, null, 2, "Rock"), FilaCola(4, null, 3, "Jazz"))
        t.escribir(filas, EstadoCola(VERSION_COLA_GUARDADA, 0, 1, 0, 0, false), 1, 0)
        assertEquals(2, t.renombrarPlaylist("Rock", "Roca"))
        assertEquals(listOf("Roca", null, "Roca", "Jazz"), t.leer().first.map { it.playlist })
        // Borrada: dejan de venir de una playlist
        assertEquals(1, t.renombrarPlaylist("Jazz", null))
        assertEquals(listOf("Roca", null, "Roca", null), t.leer().first.map { it.playlist })
        assertEquals(0, t.renombrarPlaylist("Nada", "Otra"))
    }

    // ----- Migración del EQ global temporal -----

    private fun migrar(texto: String) = migrarGlobalTemporal(base, perfiles, asignaciones, texto)

    @Test
    fun migracion_crea_global_una_sola_vez() {
        assertEquals(ResultadoMigracionEq.CREADO, migrar(textoTemporal))
        val global = perfiles.obtener(asignaciones.global()!!)!!
        assertEquals("Global", global.nombre)
        assertEquals(PerfilEq.desdeJson(textoTemporal).valor, global.perfil)
        // No se repite: ni con otro texto, ni si el usuario cambió el global después
        perfiles.guardar(global.id, graves)
        assertEquals(ResultadoMigracionEq.YA_HECHA, migrar(textoTemporal))
        assertEquals(ResultadoMigracionEq.YA_HECHA, migrar(""))
        assertEquals(graves, perfiles.obtener(global.id)!!.perfil)
        assertEquals(1, perfiles.listar().size)
    }

    @Test
    fun migracion_no_sobrescribe_un_global_que_ya_existe() {
        val existente = perfiles.crear("global", graves).valor!!
        assertEquals(ResultadoMigracionEq.CREADO_COPIA, migrar(textoTemporal))
        assertEquals(graves, perfiles.obtener(existente.id)!!.perfil)
        val asignado = perfiles.obtener(asignaciones.global()!!)!!
        assertEquals("Global (copia)", asignado.nombre)
        assertEquals(PerfilEq.desdeJson(textoTemporal).valor, asignado.perfil)
    }

    @Test
    fun migracion_con_un_global_igual_lo_asigna() {
        val existente = perfiles.crear("Global", PerfilEq.desdeJson(textoTemporal).valor!!).valor!!
        assertEquals(ResultadoMigracionEq.EXISTENTE_IGUAL, migrar(textoTemporal))
        assertEquals(existente.id, asignaciones.global())
        assertEquals(1, perfiles.listar().size)
    }

    @Test
    fun migracion_sin_nada_que_migrar_queda_marcada() {
        assertEquals(ResultadoMigracionEq.SIN_PERFIL, migrar(""))
        assertEquals(ResultadoMigracionEq.YA_HECHA, migrar(textoTemporal))
        assertNull(asignaciones.global())
    }

    @Test
    fun migracion_respeta_un_global_ya_elegido_y_un_texto_invalido() {
        val g = perfiles.crear("Mío", graves).valor!!
        asignaciones.fijarGlobal(g.id)
        assertEquals(ResultadoMigracionEq.GLOBAL_YA_ASIGNADO, migrar(textoTemporal))
        assertEquals(g.id, asignaciones.global())
        val otra = BaseSqlPrueba()
        try {
            assertEquals(ResultadoMigracionEq.INVALIDO, migrarGlobalTemporal(otra, PerfilesEq(otra), AsignacionesEqSql(otra), "{no es json"))
            assertEquals(ResultadoMigracionEq.YA_HECHA, migrarGlobalTemporal(otra, PerfilesEq(otra), AsignacionesEqSql(otra), textoTemporal))
        } finally { otra.close() }
    }

    @Test
    fun el_esquema_4_agrega_las_migraciones_sin_tocar_lo_guardado() {
        val vieja = BaseSqlPrueba()
        try {
            // Una base v3 (sin eq_migraciones) con un perfil
            vieja.ejecutar("CREATE TABLE perfiles_eq (id INTEGER PRIMARY KEY AUTOINCREMENT, nombre TEXT NOT NULL, nombre_clave TEXT NOT NULL UNIQUE, perfil TEXT NOT NULL, creado INTEGER NOT NULL, modificado INTEGER NOT NULL)")
            vieja.ejecutar("INSERT INTO perfiles_eq (nombre, nombre_clave, perfil, creado, modificado) VALUES ('Rock', 'rock', ?, 1, 1)", graves.aJson())
            EsquemaEq.migrar(vieja, 3)
            assertEquals(4, EsquemaEq.VERSION)
            assertTrue(vieja.consultar("SELECT name FROM sqlite_master WHERE name = 'eq_migraciones'").isNotEmpty())
            assertEquals(listOf("Rock"), PerfilesEq(vieja).listar().map { it.nombre })
        } finally { vieja.close() }
    }

    // ----- La pantalla temporal edita el perfil global -----

    @Test
    fun la_pantalla_temporal_edita_el_global() {
        // Sin global: crea «Global» y lo asigna
        val id = guardarComoGlobal(base, perfiles, asignaciones, textoTemporal)!!
        assertEquals(id, asignaciones.global())
        assertEquals("Global", perfiles.obtener(id)!!.nombre)
        // Con un global elegido (otro perfil): edita ESE
        val mio = perfiles.crear("Mío", graves).valor!!
        asignaciones.fijarGlobal(mio.id)
        assertEquals(mio.id, guardarComoGlobal(base, perfiles, asignaciones, medios.aJson()))
        assertEquals(medios, perfiles.obtener(mio.id)!!.perfil)
        assertNotEquals(medios, perfiles.obtener(id)!!.perfil)
        // Mismo contenido: no se reescribe
        val antes = perfiles.obtener(mio.id)!!.modificado
        guardarComoGlobal(base, perfiles, asignaciones, medios.aJson())
        assertEquals(antes, perfiles.obtener(mio.id)!!.modificado)
        // Inválido: nada cambia
        assertEquals(mio.id, guardarComoGlobal(base, perfiles, asignaciones, "{x"))
        // «Sin EQ»: sin global
        assertNull(guardarComoGlobal(base, perfiles, asignaciones, ""))
        assertNull(asignaciones.global())
        assertEquals(FuenteEq.NINGUNO, eqDe(ContextoEq(1)).fuente)
    }
}
