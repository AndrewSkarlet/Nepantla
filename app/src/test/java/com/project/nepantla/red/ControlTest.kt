package com.project.nepantla.red

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// Nepantla Red #2: un teléfono manda en otro, con la conexión de verdad y un reproductor de mentira
class ControlTest {
    private fun ficha(n: Int, id: String? = "$n", album: String = "Luz", ms: Long = 200_000L + n) = Ficha(id, "Canción $n", "Ana", album, null, ms, n)

    // El anfitrión tiene las canciones 1 a 30_000
    private class Reproductor : Tocador {
        var v = 1; var canciones = List(5) { Ficha("${it + 1}", "Canción ${it + 1}", "Ana", "Luz", null, 200_000L + it + 1, it + 1) }
        var e = EstadoControl(volumen = 5, volumenMaximo = 15, modo = "hasta_el_final", carga = Carga.LISTO)
        val hechas = ArrayList<Orden>()
        override fun estado() = synchronized(this) { e.copy(version = v) }
        override fun fila() = synchronized(this) { v to canciones }
        override fun portada(id: String) = if (id == "1") ByteArray(300_000) { it.toByte() } else null
        private fun poner(f: List<Ficha>) { canciones = f; v++ }
        override fun hacer(o: Orden, de: String): Int = synchronized(this) {
            hechas += o
            fun misma(x: Int) { if (x != v) throw ErrorRemoto("CAMBIO") }
            when (o) {
                Orden.Tocar -> e = e.copy(sonando = true)
                Orden.Pausar -> e = e.copy(sonando = false)
                Orden.Siguiente -> e = e.copy(indice = e.indice + 1, posicionMs = 0)
                is Orden.Ir -> { misma(o.version); e = e.copy(indice = o.indice, posicionMs = o.ms) }
                is Orden.Quitar -> { misma(o.version); poner(canciones.take(o.desde) + canciones.drop(o.hasta)) }
                is Orden.Poner -> {
                    val hay = o.canciones.filter { it.titulo != "No está" }
                    if (o.canciones[o.indice] !in hay) throw ErrorRemoto("NO_ESTA")
                    poner(hay); e = e.copy(indice = hay.indexOf(o.canciones[o.indice]), posicionMs = o.ms)
                    return o.canciones.size - hay.size
                }
                is Orden.Volumen -> e = e.copy(volumen = o.nivel)
                is Orden.Modo -> e = e.copy(modo = o.modo)
                else -> Unit
            }
            0
        }
    }

    private val red = RedDePrueba()
    private val a = TelefonoDePrueba(red, "Sala")
    private val b = TelefonoDePrueba(red, "Cocina")
    private val toca = Reproductor()
    private val anfitrion = AnfitrionControl(toca) { id, q, d -> a.nodo.avisar(id, q, d) }
    private var fotos = 0
    private val cliente = ClienteControl({ q, d, ms -> b.nodo.pedir(a.id, q, d, ms) }, { 7L }) { fotos++ }

    @After fun cerrar() { a.close(); b.close() }

    private fun conectar() {
        a.nodo.alPedir = { id, permisos, que, d -> if (Permiso.CONTROL in permisos) anfitrion.atender(id, que, d) else throw ErrorRemoto("SIN_PERMISO") }
        b.nodo.alAvisar = { id, que, d -> if (id == a.id) cliente.recibir(que, d) }
        a.nodo.dejarControlar(true)
        assertEquals(Resultado.Listo("Sala"), b.nodo.emparejar(Destino.En(a.foto.direcciones.single()), Permiso.CONTROL, a.foto.codigos.getValue(Permiso.CONTROL)))
        esperar("conectados") { a.conectadoA(b) && b.conectadoA(a) }
        cliente.seguir()
    }

    @Test
    fun el_control_ve_y_cambia_lo_que_suena() {
        conectar()
        // Al contestar «seguir», la fila y el estado ya llegaron
        assertEquals(toca.canciones, cliente.foto!!.fila)
        assertEquals(toca.estado(), cliente.foto!!.estado)
        assertEquals(0, cliente.ordenar(Orden.Tocar))
        assertTrue("al volver la orden, ya se ve", cliente.foto!!.estado.sonando)
        cliente.ordenar(Orden.Siguiente)
        assertEquals(1, cliente.foto!!.estado.indice)
        cliente.ordenar(Orden.Ir(3, 90_000, cliente.foto!!.estado.version))
        assertEquals(3 to 90_000L, cliente.foto!!.estado.let { it.indice to it.posicionMs })
        cliente.ordenar(Orden.Volumen(9)); cliente.ordenar(Orden.Modo("bucle"))
        assertEquals(9 to "bucle", cliente.foto!!.estado.let { it.volumen to it.modo })
        // Lo que se toca en el anfitrión también se ve
        synchronized(toca) { toca.e = toca.e.copy(sonando = false) }
        anfitrion.cambio()
        esperar("llega la pausa") { !cliente.foto!!.estado.sonando }
        assertEquals(300_000, cliente.portada("1")!!.size)
        assertEquals("no tiene", 0, cliente.portada("2")!!.size)
    }

    @Test
    fun si_la_fila_cambio_la_orden_no_toca_otra_cancion() {
        conectar()
        val vista = cliente.foto!!.estado.version
        synchronized(toca) { toca.hacer(Orden.Quitar(0, 2, toca.v), "x") } // en el anfitrión, sin que el control lo sepa aún
        assertEquals("CAMBIO", assertThrows(ErrorRemoto::class.java) { cliente.ordenar(Orden.Ir(3, 0, vista)) }.clave)
        anfitrion.cambio()
        esperar("ya la sabe") { cliente.foto!!.fila.size == 3 }
        cliente.ordenar(Orden.Quitar(0, 1, cliente.foto!!.estado.version))
        assertEquals(listOf("4", "5"), cliente.foto!!.fila.map { it.id })
    }

    @Test
    fun una_fila_enorme_va_por_partes_y_dice_cuantas_faltan() {
        conectar()
        val muchas = List(4_000) { if (it % 1_000 == 5) ficha(it).copy(titulo = "No está") else ficha(it) }
        assertEquals(4, cliente.ordenar(Orden.Poner(muchas, 3_000, 1_500)))
        assertEquals(3_996, cliente.foto!!.fila.size)
        assertEquals("Canción 3000", cliente.foto!!.let { it.fila[it.estado.indice].titulo })
        val antes = cliente.foto!!.fila
        assertEquals("NO_ESTA", assertThrows(ErrorRemoto::class.java) { cliente.ordenar(Orden.Poner(muchas, 5, 0)) }.clave)
        assertEquals("lo que sonaba sigue", antes, cliente.foto!!.fila)
    }

    @Test
    fun sin_permiso_o_sin_seguir_no_se_atiende() {
        conectar()
        a.nodo.compartir(true)
        a.nodo.dejarControlar(false)
        assertTrue(runCatching { cliente.ordenar(Orden.Pausar) }.isFailure)
        assertTrue(Orden.Pausar !in toca.hechas)
        fun error(q: String, d: String) = assertThrows(ErrorRemoto::class.java) { anfitrion.atender(b.id, q, JSONObject(d)) }.clave
        assertEquals("SIN_SEGUIR", assertThrows(ErrorRemoto::class.java) { anfitrion.atender("otro", "control.orden", JSONObject("""{"hacer":"tocar"}""")) }.clave)
        for ((d, clave) in listOf("""{"hacer":"borrar"}""" to "DESCONOCIDO", "{}" to "DESCONOCIDO", """{"hacer":"ir","i":-4}""" to "MAL_ESCRITO", """{"hacer":"mixta","si":"no"}""" to "MAL_ESCRITO",
            """{"hacer":"poner","lote":9,"i":0}""" to "MAL_ESCRITO", """{"hacer":"volumen","nivel":-1}""" to "MAL_ESCRITO")) assertEquals(d, clave, error("control.orden", d))
        assertEquals("NO_HAY", error("control.portada", """{"id":"../../etc"}"""))
        assertEquals("DESCONOCIDO", error("control.x", "{}"))
    }

    @Test
    fun tras_un_corte_se_empieza_de_cero() {
        conectar()
        b.nodo.cortar(a.id)
        esperar("se cortó") { b.cortes > 0 }
        anfitrion.seVa(b.id)
        synchronized(toca) { toca.hacer(Orden.Quitar(0, 4, toca.v), "x") }
        esperar("vuelve", 15_000) { b.conectadoA(a) && a.conectadoA(b) }
        cliente.seguir()
        assertEquals(listOf("5"), cliente.foto!!.fila.map { it.id })
    }

    @Test
    fun lo_que_llega_se_limpia() {
        val e = EstadoControl.de(JSONObject("""{"v":3,"i":-5,"ms":-1,"du":"x","carga":"?","velocidad":900,"volumen":99,"volumen_max":15,"modo":7}"""))
        assertEquals(EstadoControl(version = 3, volumen = 15, volumenMaximo = 15), e)
        val f = Ficha.de(JSONObject("""{"id":"1; DROP","ti":"${"a".repeat(5000)}","ar":"x\u202Ey\u0000","du":-3,"pi":-1}"""))
        assertEquals(listOf(null, 200, "xy", 0L, 0), listOf(f.id, f.titulo.length, f.artista, f.duracionMs, f.pista))
        // Las partes en desorden no arman una fila mezclada
        val c = ClienteControl({ _, _, _ -> JSONObject() }, { 0 }) {}
        c.recibir("control.fila", JSONObject("""{"v":1,"desde":200,"total":201,"canciones":[{"ti":"x"}]}"""))
        c.recibir("control.estado", JSONObject("""{"v":1}"""))
        assertNull(c.foto)
        c.recibir("control.fila", JSONObject("""{"v":1,"desde":0,"total":0,"canciones":[]}"""))
        c.recibir("control.estado", JSONObject("""{"v":2}"""))
        assertNull("el estado es de otra fila", c.foto)
        c.recibir("control.estado", JSONObject("""{"v":1,"i":8}"""))
        assertEquals(0, c.foto!!.estado.indice)
    }

    @Test
    fun la_misma_cancion_en_otro_telefono() {
        val m = MismaCancion(listOf(1 to ficha(1), 2 to ficha(1, "2", album = "En vivo"), 3 to ficha(1, "3", ms = 400_000), 4 to ficha(4, "4")))
        assertEquals("la del mismo álbum", 2, m.buscar(ficha(1, null, "en  VIVO", 201_500), conId = false))
        assertEquals("con un álbum que no está, la más parecida", 1, m.buscar(ficha(1, null, "Otro"), conId = false))
        assertEquals("otra duración es otra versión", 3, m.buscar(ficha(1, null, ms = 399_000), conId = false))
        assertNull(m.buscar(ficha(1, null, ms = 300_000), conId = false))
        assertEquals("sin duración, por el nombre", 4, m.buscar(ficha(4, null, ms = 0), conId = false))
        assertEquals("el id manda si es de este teléfono", 4, m.buscar(ficha(1, "4"), conId = true))
        assertEquals("y si es del otro, no", 1, m.buscar(ficha(1, "4"), conId = false))
        assertNull(m.buscar(ficha(9, null), conId = false))
    }

    @Test
    fun cada_orden_viaja_igual() {
        val f = listOf(ficha(1))
        for (o in listOf(Orden.Tocar, Orden.Pausar, Orden.Parar, Orden.Siguiente, Orden.Anterior, Orden.Ir(1, 2, 3), Orden.Poner(f, 0, 5), Orden.Agregar(f, 2, 3), Orden.Mover(1, 2, 3, 4),
            Orden.Quitar(1, 2, 3), Orden.Modo("bucle"), Orden.Mixta(true), Orden.Infinita(false), Orden.Candado(true), Orden.Volumen(4)))
            assertEquals(o, ordenDeJson(JSONObject(ordenAJson(o, 6).toString())) { f })
        assertEquals(f[0], Ficha.de(JSONObject(f[0].aJson().toString())))
        // Con lo necesario para pedirla prestada; el id de aquí no viaja
        val p = f[0].copy(id = null, temporal = true, presta = FichaBiblioteca(f[0].copy(id = "77"), formato = "FLAC", frecuencia = 96_000, bits = 24, tamano = 9_000, modificado = 5, extension = "flac"))
        assertEquals(p, Ficha.de(JSONObject(p.copy(aqui = "77").aJson().toString())))
        for (malo in listOf("""{"id":"../x","ta":5}""", """{"id":"7"}""", """{"ta":5}""")) assertNull(malo, Ficha.de(f[0].aJson().put("pr", JSONObject(malo))).presta)
        assertNull("una extensión rara se queda fuera", Ficha.de(f[0].aJson().put("pr", JSONObject("""{"id":"7","ta":5,"ex":"a/b"}"""))).presta!!.extension)
    }

    // Android puede ignorar el cambio sin avisar: entonces se dice, y no se espera para siempre
    @Test
    fun el_volumen_se_comprueba() {
        var v = 5; var dormido = 0L
        val dormir = { ms: Long -> dormido += ms }
        assertTrue(volumenObedecido(8, { v }, { v = 8 }, dormir))
        assertEquals("si cambia enseguida no se espera", 0L, dormido)
        assertFalse("no hizo caso", volumenObedecido(12, { v }, {}, dormir))
        assertEquals(300L, dormido)
        assertTrue("ya estaba ahí", volumenObedecido(8, { v }, { error("no hace falta") }, dormir))
        assertTrue("se quedó en el límite para audífonos", volumenObedecido(15, { v }, { v = 10 }, dormir))
        var lecturas = 0
        assertTrue("tarda un poco en verse", volumenObedecido(3, { if (++lecturas > 3) 3 else 10 }, {}, dormir))
    }

    @Test
    fun la_fila_que_llega_tiene_tope() {
        val c = ClienteControl({ _, _, _ -> JSONObject() }, { 0L }) {}
        fun parte(desde: Int, total: Int, n: Int = 200) = JSONObject().put("v", 1).put("desde", desde).put("total", total)
            .put("canciones", org.json.JSONArray(List(n) { ficha(desde + it).aJson() }))
        repeat(200) { c.recibir("control.fila", parte(it * 200, Int.MAX_VALUE)) }
        assertEquals(0, c.porCompletar)
        c.recibir("control.fila", parte(0, -1))
        assertEquals(0, c.porCompletar)
        // Una entera llega, de cualquier tamaño permitido
        repeat(MAXIMO_FILA / 200) { c.recibir("control.fila", parte(it * 200, MAXIMO_FILA)) }
        c.recibir("control.estado", EstadoControl(version = 1).aJson())
        assertEquals(MAXIMO_FILA, c.foto?.fila?.size)
        assertEquals(0, c.porCompletar)
    }
}
