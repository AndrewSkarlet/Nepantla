package com.project.nepantla.red

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FiestaTest {
    private fun f(n: Long) = Ficha("$n", "Canción $n", "Artista", "Álbum", null, 200_000)
    private fun FilaFiesta.pide(de: String, n: Long, prestada: Boolean = false) = pedir(de, n, f(n), prestada)
    private fun FilaFiesta.canciones() = orden().map { it.cancion }
    private fun error(que: () -> Unit): String? = try { que(); null } catch (e: ErrorRemoto) { e.clave }

    // ---------- La fila ----------

    @Test fun porTurnosNadieAcapara() {
        val q = FilaFiesta().apply { ajustes = AjustesFiesta(tope = 0) }
        q.pide("ana", 1); q.pide("ana", 2); q.pide("ana", 3); q.pide("luis", 4); q.pide("mar", 5); q.pide("luis", 6)
        assertEquals(listOf(1L, 4L, 5L, 2L, 6L, 3L), q.canciones())
        // Suena la de Ana: ya tuvo su turno, y las suyas esperan a los demás
        q.suena(q.orden().first())
        assertEquals(listOf(4L, 5L, 2L, 6L, 3L), q.canciones())
        q.ajustes = q.ajustes.copy(turnos = false)
        assertEquals(listOf(2L, 3L, 4L, 5L, 6L), q.canciones())
    }

    @Test fun enLaAbiertaNoHayTopeYVanComoLlegan() {
        val q = FilaFiesta().apply { ajustes = AjustesFiesta(tope = 1, turnos = false) }
        q.pide("ana", 1); q.pide("ana", 2); q.pide("luis", 3); q.pide("ana", 4)
        assertNull(q.quedan("ana")); assertEquals(listOf(1L, 2L, 3L, 4L), q.canciones())
        // Al volver a los turnos cuenta otra vez, sin tirar las que ya estaban
        q.ajustes = q.ajustes.copy(turnos = true)
        assertEquals(0, q.quedan("ana")); assertEquals(listOf(1L, 3L, 2L, 4L), q.canciones())
    }

    @Test fun loQueAcomodaElAnfitrionNoLoMuevenLosTurnos() {
        for (turnos in listOf(true, false)) {
            val q = FilaFiesta().apply { ajustes = AjustesFiesta(tope = 0, turnos = turnos) }
            q.pide("ana", 1); q.pide("luis", 2); q.pide("ana", 3)
            assertFalse(q.acomodada)
            fun uid(c: Long) = q.orden().first { it.cancion == c }.uid
            assertTrue(q.mover(uid(3), uid(1))); assertTrue(q.acomodada)
            assertEquals(listOf(3L, 1L, 2L), q.canciones())
            // Las que llegan van detrás; por turnos, Mar antes que otra de Ana, que ya tiene dos
            q.pide("ana", 4); q.pide("mar", 5)
            assertEquals(if (turnos) listOf(3L, 1L, 2L, 5L, 4L) else listOf(3L, 1L, 2L, 4L, 5L), q.canciones())
            assertTrue(q.mover(uid(3), null)); assertEquals(3L, q.canciones().last())
            // Ya no está: no mueve nada
            val antes = q.canciones()
            assertFalse(q.mover(999, null)); assertFalse(q.mover(uid(1), 999)); assertEquals(antes, q.canciones())
            q.desacomodar(); assertFalse(q.acomodada)
            assertEquals(if (turnos) listOf(1L, 2L, 5L, 3L, 4L) else listOf(1L, 2L, 3L, 4L, 5L), q.canciones())
        }
    }

    @Test fun alAcomodarCambiaLaQueSigueYUnInvitadoNoPuede() {
        val q = FilaFiesta(); val r = Rep(mutableListOf("a", "b"), q)
        q.pide("ana", 1); q.pide("luis", 2); r.revisar()
        q.mover(2, 1); r.revisar()
        assertEquals(listOf("a", "fiesta:2", "b"), r.lista)
        val a = AnfitrionFiesta(q, musica, { "Sala" }, { _, _, _ -> }, {})
        assertEquals("DESCONOCIDO", error { a.atender("ana", "fiesta.mover", JSONObject().put("u", 1)) })
    }

    @Test fun elTopeCuentaLasQueEsperanYSeLiberaAlSonar() {
        val q = FilaFiesta().apply { ajustes = AjustesFiesta(tope = 2) }
        q.pide("ana", 1); q.pide("ana", 2)
        assertEquals(0, q.quedan("ana"))
        assertEquals("TOPE", error { q.pide("ana", 3) })
        assertEquals(2, q.quedan("luis"))
        q.suena(q.orden().first())
        assertEquals(1, q.quedan("ana"))
        q.pide("ana", 3)
        q.ajustes = q.ajustes.copy(tope = 0)
        assertNull(q.quedan("ana"))
    }

    @Test fun aprobarAntesDePoner() {
        val q = FilaFiesta().apply { ajustes = AjustesFiesta(aprobar = true) }
        assertFalse(q.pide("ana", 1)); assertFalse(q.pide("luis", 2)); assertFalse(q.pide("luis", 3))
        assertTrue(q.orden().isEmpty())
        assertEquals(2, q.esperandoDe("luis"))
        assertTrue(q.aprobar(q.porAprobar().first { it.cancion == 2L }.uid))
        assertEquals(listOf(2L), q.canciones())
        assertTrue(q.quitar(q.porAprobar().first { it.cancion == 1L }.uid))
        assertFalse(q.aprobar(999))
        // Al apagarlo no se queda ninguna esperando
        q.ajustes = q.ajustes.copy(aprobar = false)
        assertEquals(listOf(2L, 3L), q.canciones())
        assertTrue(q.porAprobar().isEmpty())
    }

    @Test fun laMismaNoEstaDosVecesYHayUnMaximoAunqueSeaLibre() {
        val q = FilaFiesta().apply { ajustes = AjustesFiesta(tope = 0) }
        q.pide("ana", 1)
        assertEquals("REPETIDA", error { q.pide("luis", 1) })
        for (i in 2L..FilaFiesta.MAXIMO_POR_PERSONA) q.pide("ana", i)
        assertEquals("LLENA", error { q.pide("ana", 1_000) })
    }

    @Test fun quienSeVaSeLlevaLoQueMando() {
        val q = FilaFiesta().apply { ajustes = AjustesFiesta(tope = 0) }
        q.pide("ana", 1); q.pide("ana", -2, prestada = true); q.pide("luis", 3)
        q.seFue("ana")
        assertEquals(listOf(1L, 3L), q.canciones())
        q.sacar("ana")
        assertEquals(listOf(3L), q.canciones())
    }

    // ---------- La que sigue en el reproductor ----------

    // Un reproductor de mentira, que obedece los pasos
    private class Rep(val lista: MutableList<String>, val fila: FilaFiesta) {
        val s = SiguienteDeFiesta(fila); var i = 0
        fun revisar() { repeat(5) { when (val p = s.revisar(lista, i)) {
            null -> return
            is SiguienteDeFiesta.Paso.Quitar -> lista.remove(p.clave)
            is SiguienteDeFiesta.Paso.Poner -> { lista.add((i + 1).coerceAtMost(lista.size), clavePedida(p.pedida.uid)); s.puse(p.pedida) }
        } }; throw AssertionError("No acaba") }
        fun avanza() { i++; revisar() }
    }

    @Test fun soloUnaDetrasDeLaQueSuenaYLaFilaDelAnfitrionEspera() {
        val q = FilaFiesta(10); val r = Rep(mutableListOf("a", "b"), q)
        r.revisar(); assertEquals(listOf("a", "b"), r.lista)
        q.pide("ana", 1); q.pide("ana", 2); q.pide("luis", 3); r.revisar()
        assertEquals(listOf("a", "fiesta:11", "b"), r.lista)
        r.avanza()
        assertEquals(1L, q.sonando?.cancion)
        // Luis antes que la segunda de Ana
        assertEquals(listOf("a", "fiesta:11", "fiesta:13", "b"), r.lista)
        r.avanza(); r.avanza()
        assertEquals(2L, q.sonando?.cancion)
        assertEquals(listOf("a", "fiesta:11", "fiesta:13", "fiesta:12", "b"), r.lista)
        r.avanza()
        assertNull(q.sonando); assertEquals("b", r.lista[r.i])
    }

    @Test fun siCambiaElTurnoCambiaLaPuesta() {
        val q = FilaFiesta(); val r = Rep(mutableListOf("a"), q)
        q.pide("ana", 1); q.pide("luis", 2); r.revisar()
        assertEquals(listOf("a", "fiesta:1"), r.lista)
        q.sacar("ana"); r.revisar()
        assertEquals(listOf("a", "fiesta:2"), r.lista)
        q.sacar("luis"); r.revisar()
        assertEquals(listOf("a"), r.lista)
    }

    @Test fun quitadaAManoNoVuelvePeroConOtraFilaSi() {
        val q = FilaFiesta(); val r = Rep(mutableListOf("a", "b"), q)
        q.pide("ana", 1); r.revisar()
        r.lista.remove("fiesta:1"); r.revisar()
        assertTrue(q.orden().isEmpty()); assertEquals(listOf("a", "b"), r.lista)
        q.pide("ana", 2); r.revisar()
        // El anfitrión puso otro álbum
        r.lista.clear(); r.lista += listOf("x", "y"); r.revisar()
        assertEquals(listOf("x", "fiesta:2", "y"), r.lista)
        assertEquals("fiesta:2", r.s.soltar())
    }

    @Test fun conElReproductorVacioEmpieza() {
        val q = FilaFiesta(); val r = Rep(mutableListOf(), q)
        q.pide("ana", 1); r.revisar()
        assertEquals(1L, q.sonando?.cancion)
    }

    // ---------- Lo que se dicen ----------

    private val aqui = (1L..150).associateWith(::f)
    private val musica = object : MusicaDeFiesta {
        override fun buscar(texto: String, desde: Int, cuantas: Int) = aqui.values.filter { texto in it.titulo }.let { it.drop(desde).take(cuantas) to it.size }
        override fun aqui(f: Ficha) = f.id?.toLongOrNull()?.let { n -> aqui[n]?.let { n to it } }
        override fun tomar(de: String, presta: FichaBiblioteca) = -presta.id.toLong() to presta.ficha
        override fun portada(id: String, lado: Int): ByteArray? = null
    }

    @Test fun pedirBuscarYQuitarSoloLoSuyo() {
        val q = FilaFiesta(); val avisos = ArrayList<Pair<String, EstadoFiesta>>()
        val a = AnfitrionFiesta(q, musica, { "Andrew" }, { id, que, d -> assertEquals("fiesta.estado", que); avisos += id to EstadoFiesta.de(JSONObject(d.toString())) }, {})
        fun cliente(id: String) = ClienteFiesta { que, d -> JSONObject(a.atender(id, que, JSONObject(d.toString())).toString()) }
        val ana = cliente("ana"); val luis = cliente("luis")
        ana.hola("Ana"); luis.hola("Luis\u202E")
        assertEquals(mapOf("ana" to "Ana", "luis" to "Luis"), a.gente())
        val (l, total) = ana.buscar("Canción", 0)
        assertEquals(60, l.size); assertEquals(150, total)
        assertEquals(30, ana.buscar("Canción", 120).first.size)
        assertTrue(ana.poner(l[4]))
        // Una de Luis, que aquí no está
        val suya = Ficha(null, "Solo de Luis", "X", "Y", null, 1_000)
        assertEquals("NO_ESTA", error { luis.poner(suya) })
        assertTrue(luis.poner(suya.copy(presta = FichaBiblioteca(suya.copy(id = "77"), tamano = 500))))
        assertEquals(listOf(5L, -77L), q.canciones())
        assertEquals("NO_ESTA", error { luis.quitar(q.orden()[0].uid) })
        a.contar(EnFiesta(0, "9", "Suena", "Z"))
        val e = avisos.first { it.first == "luis" }.second
        assertEquals("Andrew", e.anfitrion); assertEquals("Suena", e.sonando?.titulo); assertEquals(2, e.quedan); assertEquals(2, e.gente)
        assertEquals(listOf("Ana" to false, "Luis" to true), e.fila.map { it.de to it.mia })
        a.seFue("luis")
        assertEquals(listOf(5L), q.canciones())
    }

    @Test fun elEstadoAguantaCualquierCosa() {
        val e = EstadoFiesta.de(JSONObject("""{"fila":[{"id":"a"},{"id":"5","u":"x"},7,null],"quedan":-4,"total":99999999,"sonando":[]}"""))
        assertEquals(1, e.fila.size); assertEquals(0, e.quedan); assertNull(e.sonando); assertEquals(FilaFiesta.MAXIMO, e.total)
        assertNull(EstadoFiesta.de(JSONObject()).quedan)
    }

    // ---------- La conexión, con sockets de verdad ----------

    private val red = RedDePrueba()
    private val abiertos = ArrayList<TelefonoDePrueba>()
    private fun telefono(n: String, d: DatosRed = DatosRed()) = TelefonoDePrueba(red, n, guardado = d).also { abiertos += it }
    @After fun cerrar() = abiertos.forEach { it.close() }

    private fun TelefonoDePrueba.entraA(t: TelefonoDePrueba) =
        nodo.emparejar(Destino.Qr(t.foto.enlaces.getValue(Permiso.FIESTA)), Permiso.FIESTA, t.foto.enlaces.getValue(Permiso.FIESTA).secreto)

    // Con el teléfono lento, la foto que lo dice puede llegar después de su saludo: quien pregunta por él pregunta al Nodo
    @Test fun elQueSaludaYaEstaEnLaFiestaAunqueLaFotoSeRetrase() {
        val sala = telefono("Sala"); val ana = telefono("Ana")
        sala.nodo.empezarFiesta(); esperar("invitación") { Permiso.FIESTA in sala.foto.enlaces }
        var alSaludar: Set<Permiso>? = null
        sala.nodo.alPedir = { id, _, _, _ -> alSaludar = sala.nodo.leDejo(id); JSONObject() }
        assertEquals(Resultado.Listo("Sala"), ana.entraA(sala))
        ClienteFiesta { que, d -> ana.nodo.pedir(sala.id, que, d) }.hola("Ana")
        assertEquals(setOf(Permiso.FIESTA), alSaludar)
    }

    @Test fun variosEntranConLaMismaInvitacionYAlTerminarSeOlvidan() {
        val sala = telefono("Sala"); val ana = telefono("Ana"); val luis = telefono("Luis")
        sala.nodo.empezarFiesta()
        esperar("invitación") { Permiso.FIESTA in sala.foto.enlaces }
        val codigo = sala.foto.codigos[Permiso.FIESTA]
        assertEquals(Resultado.Listo("Sala"), ana.entraA(sala))
        assertEquals(codigo, sala.foto.codigos[Permiso.FIESTA])
        val d = Direccion(LOCAL, sala.foto.direcciones.first().puerto)
        assertEquals(Resultado.Listo("Sala"), luis.nodo.emparejar(Destino.En(d), Permiso.FIESTA, codigo!!))
        esperar("los dos dentro") { sala.foto.conectados.size == 2 && sala.foto.conectados.values.all { Permiso.FIESTA in it.quiere } }
        // Solo la fiesta: ni la biblioteca ni el control
        assertEquals(setOf(Permiso.FIESTA), sala.nodo.leDejo(ana.id))
        assertTrue(ana.nodo.leDejo(sala.id).isEmpty())
        sala.nodo.terminarFiesta()
        esperar("todos fuera") { listOf(sala, ana, luis).all { it.foto.datos.emparejados.isEmpty() && it.foto.conectados.isEmpty() } }
        assertFalse(sala.foto.datos.activo); assertNull(sala.foto.codigos[Permiso.FIESTA])
    }

    @Test fun alQueSacaronNoVuelve() {
        val sala = telefono("Sala"); val ana = telefono("Ana")
        sala.nodo.empezarFiesta(); esperar("invitación") { Permiso.FIESTA in sala.foto.enlaces }
        val invitacion = sala.foto.enlaces.getValue(Permiso.FIESTA)
        ana.entraA(sala); esperar("dentro") { sala.conectadoA(ana) }
        sala.nodo.sacarDeFiesta(ana.id)
        esperar("fuera") { ana.foto.datos.emparejados.isEmpty() && sala.foto.datos.emparejados.isEmpty() }
        assertEquals(Resultado.Cerrado, ana.nodo.emparejar(Destino.Qr(invitacion), Permiso.FIESTA, invitacion.secreto))
        // En otra fiesta, sí
        sala.nodo.terminarFiesta(); sala.nodo.empezarFiesta(); esperar("otra") { sala.foto.enlaces[Permiso.FIESTA].let { it != null && it.secreto != invitacion.secreto } }
        assertEquals(Resultado.Listo("Sala"), ana.entraA(sala))
    }

    @Test fun elInvitadoSeVaYLosEmparejadosDeAntesSiguen() {
        val sala = telefono("Sala"); val ana = telefono("Ana")
        sala.nodo.compartir(true); esperar("código") { Permiso.BIBLIOTECA in sala.foto.enlaces }
        val b = sala.foto.enlaces.getValue(Permiso.BIBLIOTECA)
        ana.nodo.emparejar(Destino.Qr(b), Permiso.BIBLIOTECA, b.secreto)
        sala.nodo.empezarFiesta(); esperar("invitación") { Permiso.FIESTA in sala.foto.enlaces }
        ana.entraA(sala); esperar("en la fiesta") { sala.foto.conectados[ana.id]?.quiere?.contains(Permiso.FIESTA) == true }
        ana.nodo.salirDeFiesta()
        esperar("solo biblioteca") { sala.foto.datos[ana.id]?.leDejo == setOf(Permiso.BIBLIOTECA) && ana.foto.datos[sala.id]?.quiero == setOf(Permiso.BIBLIOTECA) }
        assertTrue(sala.foto.datos.fiesta)
    }

    @Test fun siElAnfitrionSeCerroElInvitadoLoOlvidaAlVolver() {
        val sala = telefono("Sala"); val ana = telefono("Ana")
        sala.nodo.empezarFiesta(); esperar("invitación") { Permiso.FIESTA in sala.foto.enlaces }
        ana.entraA(sala); esperar("dentro") { sala.conectadoA(ana) }
        val guardado = DatosRed.de(sala.guardado.aJson().toString())
        assertFalse(guardado.fiesta); assertTrue(guardado.emparejados.isEmpty())
        sala.close()
        val otra = TelefonoDePrueba(red, "Sala", sala.identidad, guardado).also { abiertos += it }
        otra.nodo.compartir(true)
        esperar("olvidado", 20_000) { ana.foto.datos.emparejados.isEmpty() }
    }

    @Test fun loPrestadoAguantaAunqueSeDuermaElInvitado() {
        val e = Emparejado("a".repeat(32), "Ana", leDejo = setOf(Permiso.FIESTA))
        val d = DatosRed(emparejados = listOf(e), fiesta = true)
        assertEquals(true, sigueControlando(FotoRed(d), e.id))
        assertEquals(false, sigueControlando(FotoRed(d.sinInvitados()), e.id))
        assertNotNull(Permiso.de("fiesta"))
    }
}
