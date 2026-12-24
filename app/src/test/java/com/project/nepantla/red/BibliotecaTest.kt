package com.project.nepantla.red

import com.project.nepantla.BaseSqlPrueba
import com.project.nepantla.DatosBiblioteca
import com.project.nepantla.FuenteBiblioteca
import com.project.nepantla.LecturaBiblioteca
import com.project.nepantla.RepositorioBiblioteca
import com.project.nepantla.cancion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

// Nepantla Red #3: la biblioteca de un teléfono, copiada en otro
class BibliotecaTest {
    private fun ficha(n: Int, titulo: String = "Canción $n") =
        FichaBiblioteca(Ficha("$n", titulo, "Ana", "Luz", null, 200_000L + n, n), album = "77", genero = "Rock", agregada = 1_700_000_000, formato = "FLAC", frecuencia = 96_000, bits = 24, tamano = 50_000_000)

    private var epocas = 0
    private fun tablas() = TablasRed(BaseSqlPrueba()) { "epoca${++epocas}" }
    private val pedidos = ArrayList<JSONObject>()
    private fun unir(de: () -> TablasRed, a: TablasRed) = ClienteBiblioteca(a) { _, que, d -> pedidos += d; JSONObject(DuenoBiblioteca({ de() }) { _, _ -> null }.atender(que, d).toString()) }
    private fun TablasRed.titulos() = suyas("sala").associate { it.id to it.ficha.titulo }

    @Test
    fun primero_toda_y_despues_solo_los_cambios() {
        val (sala, cocina) = tablas() to tablas()
        val todas = (1..1_234).map { ficha(it) }
        assertTrue(sala.actualizarMias(todas))
        val avance = ArrayList<Float>()
        val c = unir({ sala }, cocina)
        assertTrue(c.ponerAlDia("sala") { avance += it })
        assertEquals(todas.toSet(), cocina.suyas("sala").toSet())
        assertEquals("en tres partes, y sube hasta el final", 3 to 1f, avance.size to avance.last())
        assertEquals(avance.sorted(), avance)
        // Sin cambios: una pregunta y nada más
        pedidos.clear()
        assertFalse(sala.actualizarMias(todas))
        assertFalse(c.ponerAlDia("sala"))
        assertEquals(1, pedidos.size)
        // Una nueva, una cambiada y una borrada
        val nuevas = todas.drop(1).map { if (it.id == "9") ficha(9, "Otro nombre") else it } + ficha(5_000)
        assertTrue(sala.actualizarMias(nuevas))
        assertEquals(3, sala.cuantasDesde(1_234))
        assertTrue(c.ponerAlDia("sala"))
        assertEquals(nuevas.associate { it.id to it.ficha.titulo }, cocina.titulos())
        // La que se borró vuelve
        sala.actualizarMias(nuevas + ficha(1)); c.ponerAlDia("sala")
        assertEquals("Canción 1", cocina.titulos()["1"])
        assertTrue(sala.esMia("1") && !sala.esMia("7777") && !sala.esMia("1 OR 1=1"))
        sala.actualizarMias(emptyList()); c.ponerAlDia("sala")
        assertTrue(cocina.titulos().isEmpty() && !sala.esMia("1"))
    }

    @Test
    fun si_se_corta_sigue_donde_iba() {
        val (sala, cocina) = tablas() to tablas()
        sala.actualizarMias((1..1_200).map { ficha(it) })
        var quedan = 2
        val c = ClienteBiblioteca(cocina) { _, que, d -> if (quedan-- == 0) throw ErrorDeProtocolo("Se cortó") else DuenoBiblioteca({ sala }) { _, _ -> null }.atender(que, d) }
        assertThrows(ErrorDeProtocolo::class.java) { c.ponerAlDia("sala") }
        assertEquals("lo que llegó vale", 1_000, cocina.cuantas("sala"))
        quedan = 1
        c.ponerAlDia("sala")
        assertEquals("con una sola parte más", 1_200, cocina.cuantas("sala"))
    }

    @Test
    fun si_se_rehace_la_base_se_copia_entera() {
        val cocina = tablas()
        var sala = tablas().apply { actualizarMias((1..30).map { ficha(it) }) }
        val c = unir({ sala }, cocina)
        c.ponerAlDia("sala")
        sala = tablas().apply { actualizarMias((20..25).map { ficha(it) }) }
        c.ponerAlDia("sala")
        assertEquals((20..25).map { "$it" }.toSet(), cocina.titulos().keys)
        // Con la base nueva todavía vacía
        sala = tablas()
        c.ponerAlDia("sala")
        assertTrue(cocina.titulos().isEmpty())
        assertFalse("y no cambia en cada vuelta", c.ponerAlDia("sala"))
    }

    @Test
    fun al_actualizar_la_app_se_copia_otra_vez_lo_que_la_anterior_no_guardaba() {
        // Lo que pasó del Motorola al LG: la versión de antes copió, tiró la fecha del archivo y anotó que estaba al día
        val sala = tablas().apply { actualizarMias((1..700).map { ficha(it).copy(modificado = 5, extension = "flac") }) }
        val base = BaseSqlPrueba()
        TablasRed(base) { "x" }.let { vieja ->
            vieja.aplicar("sala", sala.epoca, sala.revision, true, (1..700).map { ficha(it) }, emptyList())
            base.ejecutar("DELETE FROM estado WHERE clave = 'lector'")
        }
        val nueva = TablasRed(base) { "x" }
        assertEquals("mientras, se sigue viendo", 700, nueva.cuantas("sala"))
        assertTrue(unir({ sala }, nueva).ponerAlDia("sala"))
        assertTrue(nueva.suyas("sala").all { it.pedido == sala.mia(it.id)!!.pedido && it.extension == "flac" } && nueva.cuantas("sala") == 700)
        // La próxima vez que se abre, ya no
        assertFalse(unir({ sala }, TablasRed(base) { "x" }).ponerAlDia("sala"))
        // Y si aun así no coincide, se puede pedir entera
        nueva.olvidarMarca("sala")
        assertTrue(unir({ sala }, nueva).ponerAlDia("sala"))
        nueva.olvidarMarca("sala"); nueva.quedarseCon(emptySet())
        assertEquals("olvidar el teléfono borra también lo que quedó sin marca", 0, nueva.cuantas("sala"))
    }

    @Test
    fun la_de_cada_telefono_va_aparte_y_se_olvida_con_el() {
        val cocina = tablas()
        for (t in listOf("sala", "baño")) cocina.aplicar(t, "e", 1, true, listOf(ficha(1, t)), emptyList())
        cocina.aplicar("baño", "e", 2, false, listOf(ficha(2)), listOf("1"))
        assertEquals(listOf("sala") to listOf("Canción 2"), cocina.suyas("sala").map { it.ficha.titulo } to cocina.suyas("baño").map { it.ficha.titulo })
        cocina.quedarseCon(setOf("baño"))
        assertNull(cocina.marca("sala"))
        assertEquals(0 to 1, cocina.cuantas("sala") to cocina.cuantas("baño"))
    }

    @Test
    fun lo_que_llega_mal_no_rompe_nada() {
        val cocina = tablas()
        fun con(r: String) = ClienteBiblioteca(cocina) { _, _, _ -> JSONObject(r) }
        assertThrows(ErrorDeProtocolo::class.java) { con("{}").ponerAlDia("sala") }
        // Dice siempre que falta más, sin avanzar: no se queda dando vueltas
        con("""{"epoca":"x","entera":false,"hasta":0,"faltan":9,"canciones":[{"ti":"sin id"},7,{"id":"a/b"}],"borradas":[3]}""").ponerAlDia("sala")
        assertEquals(0, cocina.cuantas("sala"))
        var n = 0L
        assertThrows("ni llena el teléfono", ErrorDeProtocolo::class.java) {
            ClienteBiblioteca(object : CopiaDeBibliotecas by cocina {
                override fun cuantas(telefono: String) = (n * 1_000).toInt()
                override fun aplicar(telefono: String, epoca: String, hasta: Long, vaciarAntes: Boolean, poner: List<FichaBiblioteca>, quitar: List<String>) = Unit
                override fun marca(telefono: String) = "x" to n
            }) { _, _, _ -> n++; JSONObject().put("epoca", "x").put("hasta", n + 1).put("faltan", 9).put("canciones", JSONArray().put(ficha(1).aJson())) }.ponerAlDia("sala")
        }
        val f = ficha(3)
        assertEquals(f, FichaBiblioteca.de(JSONObject(f.aJson().toString())))
        assertTrue("sin rutas", listOf("/", "storage", "uri").none { it in f.aJson().toString() })
        val d = DuenoBiblioteca({ cocina }) { id, lado -> if (id == "1") ByteArray(lado) else null }
        assertEquals(64, pedirImagen { d.atender("biblioteca.portada", JSONObject("""{"id":"1","lado":-5}""")) }!!.size)
        assertEquals("no tiene", 0, pedirImagen { d.atender("biblioteca.portada", JSONObject("""{"id":"2"}""")) }!!.size)
        assertNull("no contestó", pedirImagen { throw ErrorDeProtocolo("x") })
        assertThrows(ErrorRemoto::class.java) { d.atender("biblioteca.archivo", JSONObject()) }
    }

    @Test
    fun las_huellas_se_piden_validan_y_guardan() {
        val buena = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(byteArrayOf(0, 0, 0, 1, 1))
        val dueno = DuenoBiblioteca({ tablas() }, { ids -> ids.associateWith { if (it == "3") "@@ no es" else buena } + ("99" to buena) }) { _, _ -> null }
        val cocina = tablas()
        val c = ClienteBiblioteca(cocina) { _, q, d -> JSONObject(dueno.atender(q, d).toString()) }
        assertEquals("ni la rota ni una que no se pidió", mapOf("1" to buena, "2" to buena), c.huellas("sala", listOf("1", "2", "3")))
        cocina.ponerHuella("sala", "1", "5", buena); cocina.ponerHuella("bar", "1", "5", buena)
        assertEquals(mapOf(("1" to "5") to buena), cocina.huellas("sala"))
        cocina.quedarseCon(setOf("bar"))
        assertTrue("al olvidar el teléfono, se van", cocina.huellas("sala").isEmpty() && cocina.huellas("bar").size == 1)
    }

    @Test
    fun una_base_de_antes_recibe_la_tabla_nueva() {
        val base = BaseSqlPrueba()
        TablasRed.crear(base); base.ejecutar("DROP TABLE huellas") // como la dejó la versión 1
        TablasRed.crear(base) // lo que hace onUpgrade
        TablasRed(base) { "e" }.let { it.ponerHuella("t", "1", "1", "x"); assertEquals(1, it.huellas("t").size) }
        assertEquals("con una tabla nueva hay que subirla", 2, TablasRed.VERSION)
    }

    @Test
    fun una_lista_encuentra_la_repetida_sin_que_salga_dos_veces() = runBlocking<Unit> {
        val r = RepositorioBiblioteca(CoroutineScope(Dispatchers.Default), FuenteBiblioteca { LecturaBiblioteca.Correcta(listOf(cancion(1, "a", "x", "L")), emptyList()) })
        r.cargarSiHaceFalta()!!.join()
        r.fijarRemotas(emptyList(), mapOf(-5L to cancion(-5, "a", "x", "L")))
        r.fijarAjenas("temporales", mapOf(-7L to cancion(-7, "t", "x", "L"))); r.fijarAjenas("control", mapOf(-8L to cancion(-8, "u", "x", "L")))
        r.fijarAjenas("control", emptyMap())
        val d = r.estado.value.datos
        assertEquals("cada una quita solo las suyas", setOf(1L, -5L, -7L), d.porId.keys)
        assertEquals("en las listas, una vez", listOf(1L), d.canciones.map { it.id })
        assertTrue("cada id lleva a sí mismo", d.porId.all { (k, v) -> v.id == k })
        r.fijarRemotas(emptyList()); r.fijarAjenas("temporales", emptyMap())
        assertEquals(setOf(1L), r.estado.value.datos.porId.keys)
    }

    @Test
    fun se_mezclan_con_las_de_aqui_y_se_van_sin_dejar_rastro() = runBlocking<Unit> {
        var mias = listOf(cancion(1, "a", "x", "L"), cancion(2, "c", "x", "L"))
        val r = RepositorioBiblioteca(CoroutineScope(Dispatchers.Default), FuenteBiblioteca { LecturaBiblioteca.Correcta(mias, emptyList()) })
        val suyas = listOf(cancion(-5, "b", "z", "M"))
        r.fijarRemotas(suyas)
        assertFalse("sin la primera lectura, no hay nada que mostrar", r.estado.value.cargada)
        r.cargarSiHaceFalta()!!.join()
        fun titulos(d: DatosBiblioteca = r.estado.value.datos) = d.canciones.map { it.titulo }
        assertEquals(listOf("a", "b", "c"), titulos())
        assertEquals(setOf(-5L), r.estado.value.datos.remotas)
        assertEquals(2, r.estado.value.datos.albumes.size)
        assertEquals("para compartir, solo las propias", mias, r.propia.value!!.canciones)
        // Una lectura nueva no las pierde
        mias = mias + cancion(3, "d", "x", "L")
        r.actualizar().join()
        assertEquals(listOf("a", "b", "c", "d"), titulos())
        r.fijarRemotas(emptyList())
        assertEquals(listOf("a", "c", "d"), titulos())
        assertTrue(r.estado.value.datos.let { it.remotas.isEmpty() && -5L !in it.porId && it.albumes.size == 1 })
    }

    @Test
    fun la_carpeta_con_tope_borra_lo_mas_viejo() {
        val dir = File.createTempFile("cache", "").apply { delete(); mkdirs() }
        try {
            var tope = 1_000L
            val c = CacheDeArchivos(dir) { tope }
            for (i in 1..5) { c.guardar("../../$i", ByteArray(190) { i.toByte() }); dir.listFiles()!!.forEach { if (it.lastModified() > 1_000_000) it.setLastModified(i * 1_000L) } }
            assertEquals(950, c.usado())
            assertEquals(1.toByte(), c.leer("../../1")!![0]) // se usó: ya no es la más vieja
            c.guardar("6", ByteArray(190))
            assertTrue("${c.usado()}", c.usado() <= 900)
            assertNull(c.leer("../../2"))
            assertEquals(190, c.leer("../../1")!!.size)
            assertEquals("al abrir otra vez, cuenta lo mismo", c.usado(), CacheDeArchivos(dir) { tope }.usado())
            tope = 0; c.recortar()
            assertEquals(0, c.usado())
            assertTrue("nada fuera de su carpeta", dir.parentFile!!.listFiles()!!.none { it.name in listOf("1", "2") })
        } finally { dir.deleteRecursively() }
    }
}
