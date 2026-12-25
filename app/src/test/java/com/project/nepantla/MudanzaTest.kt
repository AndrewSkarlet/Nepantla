package com.project.nepantla

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// Un archivo que cambia de id conserva sus favoritos, listas, historial y EQ. Con el SQL real y lecturas simuladas:
// cómo se comporta el Android de cada teléfono hay que verlo en el teléfono
class MudanzaTest {
    private val base = BaseSqlPrueba()
    private val tablas = TablasBiblioteca(base)
    private val colecciones = Colecciones(PrefsEnMemoria())
    private var historial: Map<String, Any?> = emptyMap()

    @After fun cerrar() = base.close()

    private fun fila(id: Long, nombre: String, carpeta: String = "Music", fecha: Long = 5, tamano: Long = 1_000L + nombre.hashCode() % 500, duracion: Long = 60_000, titulo: String = "T $nombre") =
        FilaArchivo(
            id, OrigenArchivo.MEDIASTORE, null, "/storage/emulated/0/$carpeta/$nombre", "external_primary", "$carpeta/", null, nombre, tamano, fecha, 9,
            true, false, titulo, "Ana", "Álbum", null, 7, 1, 0, null, duracion
        )

    // Lo que hace una lectura de MediaStore: comparar con lo guardado, aplicar y pasar lo tuyo
    private fun leer(vararg hay: FilaArchivo, rehecha: Boolean = false) {
        val guardadas = tablas.archivos().filter { it.origen == OrigenArchivo.MEDIASTORE }
        tablas.aplicar(compararBiblioteca(guardadas, hay.toList(), hay.mapTo(HashSet()) { it.id }) { true }, rehecha)
        mudarLoTuyo()
    }

    private fun mudarLoTuyo() {
        for ((lote, ids) in tablas.mudanzasPendientes()) {
            colecciones.mudar(ids)
            historial = (historial + Historial.cambiosAlMudar(historial, ids)).filterValues { it != null }
            tablas.mudanzaHecha(lote)
        }
    }

    private fun elegir(vararg ids: Long) {
        colecciones.fijarFavoritos(ids.toList(), true)
        colecciones.crearLista("Mía")
        colecciones.agregarALista("Mía", ids.toList())
        historial = mapOf("recientes" to ids.joinToString(","), "mes_2026-12" to Historial.escribirMes(ids.associateWith { Escucha(3, 90) })) + ids.associate { "veces_$it" to 3 }
    }

    private fun comprobar(vararg ids: Long) {
        assertEquals("favoritos", ids.toSet(), colecciones.favoritos)
        assertEquals("lista, en su orden", ids.toList(), colecciones.listas["Mía"])
        assertEquals("recientes", ids.joinToString(","), historial["recientes"])
        assertEquals("mes", ids.associateWith { Escucha(3, 90) }, Historial.leerMes(historial["mes_2026-12"] as String))
        assertEquals("veces", ids.associate { "veces_$it" to 3 }, historial.filterKeys { it.startsWith("veces_") })
    }

    @Test
    fun al_mover_un_archivo_lo_tuyo_lo_sigue() {
        leer(fila(1, "a"), fila(2, "b"))
        elegir(2, 1)
        leer(fila(2, "b"), fila(9, "a", "Otra"))
        comprobar(2, 9)
    }

    @Test
    fun tambien_si_falta_en_una_lectura_y_aparece_en_otra() {
        leer(fila(1, "a"), fila(2, "b"))
        elegir(1, 2)
        leer(fila(2, "b"))
        comprobar(1, 2)
        leer(fila(2, "b"), fila(3, "c"))
        leer(fila(2, "b"), fila(3, "c"), fila(9, "a", "Otra"))
        comprobar(9, 2)
        assertTrue(tablas.desaparecidos().isEmpty())
    }

    // Pasar a la tarjeta es copiar y después borrar, y la copia puede llevar otra fecha
    @Test
    fun copiar_y_despues_borrar_es_mover() {
        leer(fila(1, "a"), fila(2, "b"))
        elegir(1, 2)
        leer(fila(1, "a"), fila(2, "b"), fila(9, "a", "Otra", fecha = 70))
        comprobar(1, 2)
        leer(fila(2, "b"), fila(9, "a", "Otra", fecha = 70))
        comprobar(9, 2)
    }

    @Test
    fun si_hay_duda_no_se_adivina() {
        leer(fila(1, "a"))
        elegir(1)
        leer(fila(8, "a", "Uno", fecha = 70), fila(9, "a", "Dos", fecha = 71))
        comprobar(1)
        assertEquals("se sigue esperando", listOf(1L), tablas.desaparecidos().map { it.id })
        // Mismo nombre, otra canción
        leer(fila(12, "a", "Uno", tamano = 7, fecha = 70))
        comprobar(1)
    }

    @Test
    fun dos_copias_que_se_mueven_siguen_siendo_dos() {
        leer(fila(1, "a", "Uno"), fila(2, "a", "Dos"))
        elegir(1, 2)
        leer(fila(8, "a", "Tres"), fila(9, "a", "Cuatro"))
        assertEquals(setOf(8L, 9L), colecciones.favoritos)
    }

    // Android empieza su base de cero y la va llenando: los ids pasan a otras canciones
    @Test
    fun con_la_base_de_android_rehecha_no_queda_favorita_otra_cancion() {
        leer(fila(1, "a"), fila(2, "b"), fila(3, "c"))
        elegir(1, 3)
        leer(fila(1, "c"), rehecha = true)
        assertEquals("el 1 ya es la c", 2, colecciones.favoritos.size)
        assertTrue(1L in colecciones.favoritos && colecciones.favoritos.none { it == 2L || it == 3L })
        // El 3 vuelve siendo otra, y después llega la que faltaba
        leer(fila(1, "c"), fila(3, "b"))
        assertFalse(3L in colecciones.favoritos)
        leer(fila(1, "c"), fila(3, "b"), fila(4, "a"))
        comprobar(4, 1)
        assertTrue(tablas.desaparecidos().isEmpty())
    }

    @Test
    fun ids_cruzados() {
        leer(fila(1, "a"), fila(2, "b"), fila(3, "c"))
        elegir(1, 3)
        leer(fila(1, "b"), fila(2, "a"), fila(3, "c"), rehecha = true)
        comprobar(2, 3)
    }

    @Test
    fun editar_o_renombrar_sin_cambiar_de_id_no_toca_nada() {
        leer(fila(1, "a"), fila(2, "b"))
        elegir(1, 2)
        leer(fila(1, "a", tamano = 9, fecha = 8, titulo = "Otro"), fila(2, "b nueva", "Otra", tamano = 1_000L + "b".hashCode() % 500))
        comprobar(1, 2)
        // Movida y con otras etiquetas a la vez: el id manda si Android no rehízo su base
        leer(fila(1, "z", "Otra", tamano = 11, fecha = 12, titulo = "Más"), fila(2, "b nueva", "Otra", tamano = 1_000L + "b".hashCode() % 500))
        comprobar(1, 2)
        assertTrue(tablas.desaparecidos().isEmpty())
    }

    @Test
    fun reconstruir_y_volver_con_otros_ids() {
        leer(fila(1, "a"), fila(2, "b"))
        elegir(1, 2)
        tablas.vaciar()
        leer(fila(2, "b"), fila(9, "a"))
        comprobar(9, 2)
        assertTrue(tablas.desaparecidos().isEmpty())
    }

    // Un archivo de una carpeta que Android empieza a indexar: primero aparece el de Android y luego se va el otro
    @Test
    fun de_una_carpeta_a_mediastore() {
        val propia = filaPropia(ArchivoEncontrado("content://x/a.flac", "a.flac", 50, 5_999, "primary:Hi", "primary:Hi/a.flac"), null)
        tablas.aplicar(CambiosBiblioteca(poner = listOf(propia)))
        elegir(propia.id)
        tablas.aplicar(CambiosBiblioteca(poner = listOf(fila(4, "a.flac", tamano = 50, fecha = 5))))
        tablas.aplicar(CambiosBiblioteca(borrar = setOf(propia.id)))
        mudarLoTuyo()
        comprobar(4)
    }

    @Test
    fun si_la_app_se_cierra_antes_se_hace_despues_y_en_orden() {
        tablas.aplicar(CambiosBiblioteca(poner = listOf(fila(1, "a"))))
        elegir(1)
        tablas.aplicar(CambiosBiblioteca(poner = listOf(fila(5, "a", "Uno")), borrar = setOf(1)))
        tablas.aplicar(CambiosBiblioteca(poner = listOf(fila(7, "a", "Dos")), borrar = setOf(5)))
        comprobar(1)
        mudarLoTuyo()
        comprobar(7)
        assertTrue(tablas.mudanzasPendientes().isEmpty())
    }

    @Test
    fun si_las_dos_tenian_historial_se_suma() {
        val antes = mapOf("recientes" to "4,1,3", "veces_1" to 2, "veces_4" to 5, "veces_3" to 1, "mes_2026-12" to "1:2:10;4:5:20;3:1:1", "otra" to true)
        assertEquals(
            mapOf("recientes" to "4,3", "veces_1" to null, "veces_4" to 7), Historial.cambiosAlMudar(antes, mapOf(1L to 4L)).filterKeys { !it.startsWith("mes_") }
        )
        assertEquals(mapOf(4L to Escucha(7, 30), 3L to Escucha(1, 1)), Historial.leerMes(Historial.cambiosAlMudar(antes, mapOf(1L to 4L))["mes_2026-12"] as String))
        // Cruzadas
        assertEquals(mapOf("veces_1" to 5, "veces_4" to 2), Historial.cambiosAlMudar(mapOf("veces_1" to 2, "veces_4" to 5), mapOf(1L to 4L, 4L to 1L)))
        assertTrue(Historial.cambiosAlMudar(antes, mapOf(8L to 9L)).isEmpty())
    }

    @Test
    fun el_eq_de_la_cancion_la_sigue() {
        val perfiles = PerfilesEq(base) { 1L }
        val eq = AsignacionesEqSql(base)
        val (rock, jazz) = listOf("Rock", "Jazz").map { perfiles.crear(it, PerfilEq()).valor!!.id }
        eq.fijarCancion(1, rock); eq.fijarCancion(2, jazz); eq.fijarCancion(3, jazz)
        BorradoresEqSql(base).poner(ObjetivoEq.cancion(1), BorradorEq(PerfilEq(), "x", rock, true))
        eq.mudarCanciones(mapOf(1L to 2L, 2L to 9L))
        assertEquals(listOf(null, rock, jazz, jazz), listOf(1L, 2L, 3L, 9L).map(eq::deCancion))
        assertEquals(setOf(ObjetivoEq.cancion(2)), BorradoresEqSql(base).todos().keys)
    }

    // Mover, borrar, volver a poner, rehacer la base a medias y reconstruir, al azar: un favorito nunca pasa a otra canción,
    // y cuando están todas, son las elegidas
    @Test
    fun al_azar_nunca_se_cambia_una_cancion_por_otra() {
        repeat(150) { semilla ->
            val azar = kotlin.random.Random(semilla)
            BaseSqlPrueba().use { b ->
                val t = TablasBiblioteca(b)
                val c = Colecciones(PrefsEnMemoria())
                var siguiente = 1L
                val idDe = HashMap<String, Long>()
                val sitio = HashMap<String, String>()
                val todas = (1..12).map { "n$it" }
                fun leer(rehecha: Boolean = false) {
                    val hay = idDe.map { (n, id) -> fila(id, n, sitio.getValue(n)) }
                    t.aplicar(compararBiblioteca(t.archivos(), hay, hay.mapTo(HashSet()) { it.id }) { true }, rehecha)
                    for ((lote, ids) in t.mudanzasPendientes()) { c.mudar(ids); t.mudanzaHecha(lote) }
                }
                fun poner(n: String) { idDe[n] = siguiente++; sitio[n] = "c${azar.nextInt(5)}" }
                todas.forEach(::poner); leer()
                val elegidas = todas.filter { azar.nextBoolean() }.toSet()
                c.fijarFavoritos(elegidas.map { idDe.getValue(it) }, true)
                repeat(25) {
                    var rehecha = false
                    when (azar.nextInt(10)) {
                        in 0..3 -> idDe.keys.toList().randomOrNull(azar)?.let(::poner)
                        in 4..5 -> idDe.keys.toList().randomOrNull(azar)?.let { idDe.remove(it) }
                        in 6..7 -> todas.filter { it !in idDe }.randomOrNull(azar)?.let(::poner)
                        8 -> { idDe.clear(); siguiente = 1; todas.shuffled(azar).take(azar.nextInt(1, 12)).forEach(::poner); rehecha = true }
                        9 -> t.vaciar()
                    }
                    leer(rehecha)
                    for ((n, id) in idDe) assertEquals("semilla $semilla, $n", n in elegidas, id in c.favoritos)
                }
                todas.filter { it !in idDe }.forEach(::poner); leer()
                assertEquals("semilla $semilla", elegidas.mapTo(HashSet()) { idDe.getValue(it) }, c.favoritos)
            }
        }
    }
}
