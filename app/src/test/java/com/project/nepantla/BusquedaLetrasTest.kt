package com.project.nepantla

import com.project.nepantla.busqueda.Acceso
import com.project.nepantla.busqueda.Consulta
import com.project.nepantla.busqueda.RespuestaProveedor
import com.project.nepantla.busqueda.Resultado
import com.project.nepantla.busqueda.TipoContenido
import com.project.nepantla.busqueda.local.IndiceLetras
import com.project.nepantla.busqueda.local.IndiceLocal
import com.project.nepantla.busqueda.local.LetraIndexable
import com.project.nepantla.busqueda.local.LetrasBuscables
import com.project.nepantla.busqueda.local.ProveedorLocal
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// 0.27.0: buscar por la letra con el mismo buscador, de la base a los resultados
class BusquedaLetrasTest {
    private val base = BaseSqlPrueba()
    private val tablas = TablasBiblioteca(base)

    @After fun cerrar() = base.close()

    private val lrc = """
        [ti:Tímida]
        [00:10.50]Quédate esta noche, corazón
        [00:15.00]
        [00:20.00]<00:20.00>Que <00:20.50>el <00:21.00>mañana no
        [00:25.00]llegará jamás sin ti
        [01:30.00]Quédate esta noche, corazón
    """.trimIndent()
    private val plana = "Yo no sé mañana\nsi estaremos juntos\nsi se acaba el mundo"

    private fun poner(id: Long, texto: String, fuente: FuenteLetra = FuenteLetra.INCRUSTADA) =
        tablas.ponerLetra(id, fuente, letraParaGuardar(id, interpretarLetra(texto)!!), "f")

    private val canciones = listOf(cancion(1, "Tímida", "Ana", "Uno", 1), cancion(2, "Mañana", "Beto", "Dos", 2), cancion(3, "Otra", "Carla", "Tres", 3))

    private fun buscar(texto: String, tipos: Set<TipoContenido> = setOf(TipoContenido.LETRA)): List<Resultado> = runBlocking {
        val indice = IndiceLetras.construir(tablas.letras().asSequence().map { l -> LetraIndexable(l.id, lineasGuardadas(l.lineas).map { it.second }) })
        val letras = LetrasBuscables(indice) { aciertos ->
            val porId = tablas.letras(aciertos.map { it.id }).associateBy { it.id }
            aciertos.mapNotNull { a -> lineaEncontrada(porId.getValue(a.id), a.linea, a.lineas)?.let { a.id to it } }.toMap()
        }
        val p = ProveedorLocal(IndiceLocal.construir(canciones, agruparAlbumes(canciones), emptyList()), letras = { letras })
        (p.buscar(Consulta(texto, tipos = tipos)) as RespuestaProveedor.Exito).resultados
    }

    @Test
    fun encuentra_la_linea_sin_acentos_ni_mayusculas_y_dice_cuando_se_canta() {
        poner(1, lrc)
        val r = buscar("QUEDATE ESTA NOCHE corazon").single()
        assertEquals("Quédate esta noche, corazón", r.detalle)
        assertEquals("la primera vez que se canta", 10_500L, r.posicionMs)
        assertEquals("Tímida" to "Ana", r.titulo to r.artista)
        assertEquals("se reproduce la canción", Acceso.Local(TipoContenido.CANCION, "1"), r.acceso)
        // Las palabras con tiempo propio se leen seguidas, y vale a medio escribir o con una errata
        assertEquals("Que el mañana no" to 20_000L, buscar("que el manana").single().let { it.detalle to it.posicionMs })
        assertEquals(1, buscar("quedate esta noc").size)
        assertEquals(1, buscar("quedte esta noche").size)
    }

    @Test
    fun los_tiempos_y_las_etiquetas_no_cuentan() {
        poner(1, lrc)
        for (q in listOf("00:10", "10.50", "0010", "10500", "20000", "ti:")) assertTrue(q, buscar(q).isEmpty())
    }

    @Test
    fun una_frase_partida_en_dos_lineas_si_y_repartida_por_la_cancion_no() {
        poner(1, lrc)
        val r = buscar("mañana no llegará").single()
        assertEquals("Que el mañana no / llegará jamás sin ti", r.detalle)
        assertEquals(20_000L, r.posicionMs)
        poner(2, plana)
        assertTrue("«mañana» y «mundo» están, pero lejos", buscar("manana mundo").isEmpty())
        assertTrue("falta una palabra", buscar("quedate esta tarde").isEmpty())
        assertTrue("con dos letras no se busca", buscar("yo").isEmpty())
    }

    @Test
    fun sin_sincronizar_no_dice_cuando() {
        poner(2, plana)
        val r = buscar("yo no se manana").single()
        assertEquals("Yo no sé mañana", r.detalle)
        assertNull(r.posicionMs)
    }

    @Test
    fun va_aparte_de_las_canciones_y_solo_de_la_biblioteca() {
        poner(1, lrc); poner(2, plana)
        poner(99, "mañana no hay canción con este id")
        val r = buscar("mañana", TipoContenido.entries.toSet())
        assertEquals(listOf("2"), r.filter { it.tipo == TipoContenido.CANCION }.map { it.idOriginal })
        assertEquals(setOf("1", "2"), r.filter { it.tipo == TipoContenido.LETRA }.map { it.idOriginal }.toSet())
        // La frase exacta va antes que las palabras sueltas
        poner(3, "el mundo se acaba")
        assertEquals(listOf("2", "3"), buscar("acaba el mundo").map { it.idOriginal })
    }

    // ----- De dónde sale la letra -----

    @Test
    fun la_del_archivo_manda_y_si_se_quita_vuelve_la_incrustada() {
        tablas.aplicar(CambiosBiblioteca(poner = listOf(fila(1, "a"))))
        poner(1, plana)
        poner(1, lrc, FuenteLetra.ARCHIVO)
        assertEquals(1, buscar("quedate esta noche").size)
        assertTrue(buscar("estaremos juntos").isEmpty())
        // Un .lrc que no se entiende no tapa a la incrustada, y no se vuelve a abrir
        tablas.guardarLetrasDeArchivo(listOf(Triple(1L, null, "x")))
        assertEquals(1, buscar("estaremos juntos").size)
        assertEquals(mapOf(1L to "x"), tablas.firmasDeLetra())
        tablas.guardarLetrasDeArchivo(listOf(Triple(1L, null, null)))
        assertTrue(tablas.firmasDeLetra().isEmpty())
        // Al abrir la letra en el reproductor: solo escribe si es otra
        val letra = letraParaGuardar(1, interpretarLetra(lrc)!!)
        assertTrue(tablas.corregirLetraDeArchivo(1, letra))
        assertFalse(tablas.corregirLetraDeArchivo(1, letra))
        assertFalse("no está en la biblioteca", tablas.corregirLetraDeArchivo(50, letra))
        assertTrue(tablas.corregirLetraDeArchivo(1, null))
    }

    private fun fila(id: Long, nombre: String) = FilaArchivo(
        id, OrigenArchivo.MEDIASTORE, null, "/storage/emulated/0/Music/$nombre.flac", "external_primary", "Music/", null, "$nombre.flac", 1, 1, 1, true, false,
        nombre, "x", "x", null, 0, 0, 0, null, 0
    )
    private fun archivo(nombre: String, modificado: Long = 1, arbol: String = "primary:Music") =
        ArchivoEncontrado("content://$arbol/$nombre", nombre, 10, modificado, arbol, "primary:Music/$nombre")

    @Test
    fun solo_se_vuelve_a_leer_la_cancion_cuyo_archivo_de_letra_cambio() {
        val canciones = listOf(fila(1, "a"), fila(2, "b"), fila(3, "c"))
        val arboles = listOf("primary:Music")
        fun cambios(archivos: List<ArchivoEncontrado>, firmas: Map<Long, String>, incompletos: Set<String> = emptySet()) =
            letrasQueCambiaron(canciones, archivos, arboles, firmas, incompletos)
        val antes = listOf(archivo("a.lrc"), archivo("a.ttml"), archivo("b.LRC"), archivo("a.flac"), archivo("suelta.lrc"))
        val primera = cambios(antes, emptyMap())
        // El .ttml se prueba antes que el .lrc, como al mostrarla
        assertEquals(mapOf(1L to listOf("a.ttml", "a.lrc"), 2L to listOf("b.LRC")), primera.associate { l -> l.id to l.archivos.map { it.substringAfterLast('/') } })
        val firmas = primera.associate { it.id to it.firma!! }
        assertTrue("nada cambió", cambios(antes, firmas).isEmpty())
        assertEquals(listOf(2L), cambios(antes.map { if (it.nombre == "b.LRC") archivo("b.LRC", modificado = 2) else it }, firmas).map { it.id })
        // Se borró el de la 2; la 1 pierde el .ttml y pasa al .lrc
        val despues = cambios(listOf(archivo("a.lrc")), firmas)
        assertEquals(listOf(LetraPorLeer(2, emptyList(), null)), despues.filter { it.firma == null })
        assertEquals(listOf("a.lrc"), despues.single { it.id == 1L }.archivos.map { it.substringAfterLast('/') })
        // Una carpeta que no se pudo leer no borra ninguna letra
        assertTrue(cambios(emptyList(), firmas, incompletos = setOf("primary:Music")).isEmpty())
    }

    @Test
    fun los_coros_tambien_se_buscan() {
        poner(3, "[00:05.00]Dime que sí\n[bg:<00:06.00>(otra <00:06.50>vez)]\n[00:09.00]Fin")
        assertEquals("(otra vez)" to 5_000L, buscar("otra vez").single().let { it.detalle to it.posicionMs })
    }

    // ----- El índice en un archivo -----

    private fun indexables(vararg l: Pair<Long, String>) = l.map { (id, t) -> LetraIndexable(id, t.split('/')) }
    private fun IndiceLetras.hallar(q: String) = buscar(q).map { Triple(it.id, it.linea, it.relevancia) }

    @Test
    fun el_indice_guardado_es_el_mismo_y_uno_ajeno_o_danado_no_se_usa() {
        val indice = IndiceLetras.construir(indexables(1L to "Quédate esta noche/mañana no llegará", 2L to "Кино и ночь/これは歌です", 3L to "", 4L to "noche de ronda").asSequence())
        val bytes = indice.aBytes("firma-1")
        val leido = IndiceLetras.deBytes(bytes, "firma-1")!!
        assertEquals(indice.cantidad, leido.cantidad)
        for (q in listOf("noche", "quedate esta", "ночь", "これは歌です", "llegara", "nohce de ronda", "zzz")) assertEquals(q, indice.hallar(q), leido.hallar(q))
        assertEquals(setOf(1L, 4L), leido.buscar("noche").map { it.id }.toSet())
        assertNull("otras letras", IndiceLetras.deBytes(bytes, "firma-2"))
        assertNull("cortado", IndiceLetras.deBytes(bytes.copyOf(bytes.size - 9), "firma-1"))
        assertNull(IndiceLetras.deBytes(ByteArray(0), "firma-1"))
        for (i in 0 until 60) IndiceLetras.deBytes(bytes.copyOf().also { it[i] = 0x7F }, "firma-1") // dañado: nunca truena
        val vacio = IndiceLetras.construir(emptySequence())
        assertEquals(0, IndiceLetras.deBytes(vacio.aBytes("x"), "x")!!.cantidad)
    }

    @Test
    fun cambiar_una_letra_da_lo_mismo_que_hacer_el_indice_entero() {
        val a = IndiceLetras.construir(indexables(1L to "uno solo", 2L to "dos amores", 3L to "tres tristes tigres").asSequence())
        val b = a.con(indexables(2L to "otra letra/con amores nuevos", 4L to "cuatro amores"), quitar = setOf(2, 3, 4))
        val entero = IndiceLetras.construir(indexables(1L to "uno solo", 2L to "otra letra/con amores nuevos", 4L to "cuatro amores").asSequence())
        for (q in listOf("amores", "uno solo", "tigres", "dos amores", "otra letra")) assertEquals(q, entero.hallar(q), b.hallar(q))
        assertTrue(b.buscar("tigres").isEmpty())
    }
}
