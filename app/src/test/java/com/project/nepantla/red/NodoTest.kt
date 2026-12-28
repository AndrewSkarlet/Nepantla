package com.project.nepantla.red

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.ssl.SSLSocket

// Nepantla Red #1: dos teléfonos que se encuentran, se emparejan y se vuelven a conectar. TLS y sockets de verdad
class NodoTest {
    private val red = RedDePrueba()
    private val abiertos = ArrayList<TelefonoDePrueba>()
    private fun telefono(nombre: String, identidad: Identidad = identidadDePrueba(), guardado: DatosRed = DatosRed()) =
        TelefonoDePrueba(red, nombre, identidad, guardado).also { abiertos += it }

    @After fun cerrar() = abiertos.forEach { it.close() }

    private fun TelefonoDePrueba.codigo(p: Permiso) = foto.codigos.getValue(p)
    private fun TelefonoDePrueba.sitio() = Destino.En(foto.direcciones.single())
    private fun pareja(p: Permiso = Permiso.BIBLIOTECA): Pair<TelefonoDePrueba, TelefonoDePrueba> {
        val (a, b) = telefono("Sala") to telefono("Cocina")
        if (p == Permiso.CONTROL) a.nodo.dejarControlar(true) else a.nodo.compartir(true)
        assertEquals(Resultado.Listo("Sala"), b.nodo.emparejar(a.sitio(), p, a.codigo(p)))
        esperar("se conectan") { a.conectadoA(b) && b.conectadoA(a) }
        return a to b
    }

    private fun TelefonoDePrueba.permisos(t: TelefonoDePrueba) = foto.conectados[t.id]?.let { it.quiere to it.deja }

    @Test
    fun apagado_no_hay_nada_escuchando() {
        val a = telefono("Sala")
        assertFalse(a.foto.escuchando || a.descubridor.anunciando || a.descubridor.buscando)
        a.nodo.mirar(true)
        assertTrue("con la pantalla abierta solo se busca", a.descubridor.buscando && !a.foto.escuchando && !a.descubridor.anunciando)
        a.nodo.mirar(false)
        a.nodo.compartir(true)
        val puerto = a.foto.direcciones.single().puerto
        assertTrue(a.foto.escuchando && a.descubridor.anunciando)
        a.nodo.compartir(false)
        assertFalse(a.foto.escuchando || a.descubridor.anunciando || a.descubridor.buscando)
        assertTrue(a.foto.codigos.isEmpty() && a.foto.enlaces.isEmpty())
        esperar("el puerto queda libre") { runCatching { java.net.ServerSocket().use { it.bind(InetSocketAddress(puerto)) } }.isSuccess }
    }

    @Test
    fun emparejar_la_biblioteca_es_en_los_dos_sentidos() {
        val (a, b) = pareja()
        val ambos = setOf(Permiso.BIBLIOTECA) to setOf(Permiso.BIBLIOTECA)
        esperar("los dos la ven y la dejan") { a.permisos(b) == ambos && b.permisos(a) == ambos }
        assertEquals("Cocina", a.foto.conectados[b.id]?.nombre)
        assertTrue(b.foto.datos.compartir)
        // Cada quien apaga la suya
        b.nodo.compartir(false)
        esperar("la de Cocina ya no") { a.permisos(b) == setOf(Permiso.BIBLIOTECA) to emptySet<Permiso>() }
        assertTrue("pero sigue oyendo la de Sala", b.conectadoA(a))
        a.nodo.compartir(false)
        esperar("sin nada que hacer juntos, se cierra") { a.foto.conectados.isEmpty() && b.foto.conectados.isEmpty() }
    }

    @Test
    fun solo_compartir_no_pide_la_del_otro() {
        val (a, b) = telefono("Sala") to telefono("Cocina")
        a.nodo.soloCompartir(true); a.nodo.compartir(true)
        b.nodo.emparejar(a.sitio(), Permiso.BIBLIOTECA, a.codigo(Permiso.BIBLIOTECA))
        esperar("Cocina la usa y Sala no") { a.permisos(b)?.first == setOf(Permiso.BIBLIOTECA) && b.permisos(a) == emptySet<Permiso>() to setOf(Permiso.BIBLIOTECA) }
        a.nodo.soloCompartir(false)
        esperar("al quitarlo, sí") { b.permisos(a)?.first == setOf(Permiso.BIBLIOTECA) }
    }

    @Test
    fun el_control_es_en_un_solo_sentido() {
        val (a, b) = pareja(Permiso.CONTROL)
        // Quien manda ve también la música del que suena; el que suena no ve la suya
        val mandar = setOf(Permiso.CONTROL, Permiso.BIBLIOTECA)
        esperar("Cocina manda") { a.permisos(b) == mandar to emptySet<Permiso>() && b.permisos(a) == emptySet<Permiso>() to mandar }
        assertFalse("nadie le pidió compartir", b.foto.datos.compartir)
        // Los pedidos llegan con lo que ese teléfono puede hacer
        a.nodo.alPedir = { id, permisos, que, d -> if (Permiso.CONTROL in permisos) JSONObject().put("de", id).put("que", que).put("x", d.getInt("x") + 1) else throw ErrorRemoto("SIN_PERMISO") }
        val r = b.nodo.pedir(a.id, "suma", JSONObject().put("x", 4))
        assertEquals(listOf(b.id, "suma", 5), listOf(r.getString("de"), r.getString("que"), r.getInt("x")))
        a.nodo.compartir(true) // para que la conexión siga
        a.nodo.dejarControlar(false)
        assertTrue(runCatching { b.nodo.pedir(a.id, "suma", JSONObject().put("x", 4)) }.exceptionOrNull() is Exception)
    }

    @Test
    fun un_codigo_malo_no_entra_y_se_acaban_los_intentos() {
        val (a, b) = telefono("Sala") to telefono("Cocina")
        a.nodo.compartir(true)
        val vistos = HashSet<String>()
        repeat(LimiteDeIntentos.LIBRES) {
            val bueno = a.codigo(Permiso.BIBLIOTECA).also { vistos += it }
            val malo = ((bueno.toInt() + 1) % 1_000_000).toString().padStart(6, '0')
            assertEquals(Resultado.CodigoMal, b.nodo.emparejar(a.sitio(), Permiso.BIBLIOTECA, malo))
            esperar("cada intento gasta el código") { a.codigo(Permiso.BIBLIOTECA) != bueno }
        }
        val c = telefono("Otro")
        val r = c.nodo.emparejar(a.sitio(), Permiso.BIBLIOTECA, a.codigo(Permiso.BIBLIOTECA))
        assertTrue("ni con el bueno, ni desde otro: $r", r is Resultado.Espera && r.segundos in 1..61)
        assertTrue(a.guardado.emparejados.isEmpty() && b.guardado.emparejados.isEmpty() && c.guardado.emparejados.isEmpty())
        a.adelanto += 61_000
        assertEquals(Resultado.Listo("Sala"), c.nodo.emparejar(a.sitio(), Permiso.BIBLIOTECA, a.codigo(Permiso.BIBLIOTECA)))
    }

    @Test
    fun el_codigo_de_compartir_no_sirve_para_controlar() {
        val (a, b) = telefono("Sala") to telefono("Cocina")
        a.nodo.compartir(true)
        assertEquals(Resultado.Cerrado, b.nodo.emparejar(a.sitio(), Permiso.CONTROL, a.codigo(Permiso.BIBLIOTECA)))
        a.nodo.dejarControlar(true)
        assertEquals(Resultado.CodigoMal, b.nodo.emparejar(a.sitio(), Permiso.CONTROL, a.codigo(Permiso.BIBLIOTECA)))
    }

    @Test
    fun con_el_qr_aunque_la_busqueda_no_encuentre_nada() {
        red.funciona = false
        val (a, b) = telefono("Sala") to telefono("Cocina")
        a.nodo.compartir(true)
        assertEquals("solo con el código no aparece", Resultado.NoAparece, b.nodo.emparejar(Destino.Cualquiera, Permiso.BIBLIOTECA, a.codigo(Permiso.BIBLIOTECA)))
        val e = a.foto.enlaces.getValue(Permiso.BIBLIOTECA)
        // La llave del QR es de otro: no se le llega a decir nada
        assertTrue(b.nodo.emparejar(Destino.Qr(e.copy(id = b.id.reversed())), e.permiso, e.secreto) is Resultado.Fallo)
        assertEquals(Resultado.Listo("Sala"), b.nodo.emparejar(Destino.Qr(e), e.permiso, e.secreto))
        esperar("conectados") { a.conectadoA(b) && b.conectadoA(a) }
        assertTrue("sirve una vez", a.foto.enlaces.getValue(Permiso.BIBLIOTECA).secreto != e.secreto)
    }

    @Test
    fun solo_con_el_codigo_encuentra_a_cual_es() {
        val (a, b) = telefono("Sala") to telefono("Cocina")
        val apagado = telefono("Baño") // compartía antes; no está en la lista de los que se pueden emparejar
        a.nodo.compartir(true); b.nodo.mirar(true)
        esperar("lo ve") { b.foto.cercanos.map { it.nombre } == listOf("Sala") }
        assertEquals(Resultado.Listo("Sala"), b.nodo.emparejar(Destino.Cualquiera, Permiso.BIBLIOTECA, a.codigo(Permiso.BIBLIOTECA)))
        esperar("ya conectado, no sale como cercano") { b.foto.cercanos.isEmpty() }
        assertTrue(apagado.foto.conectados.isEmpty())
    }

    @Test
    fun se_vuelve_a_conectar_solo() {
        val (a, b) = pareja()
        // Se corta de golpe
        a.conRed = false; a.nodo.cambioLaRed()
        esperar("se nota el corte") { a.foto.conectados.isEmpty() && b.foto.conectados.isEmpty() }
        a.conRed = true; a.nodo.cambioLaRed()
        esperar("vuelve", 15_000) { a.conectadoA(b) && b.conectadoA(a) }
        // Se cierra la app de uno y se abre otra vez, en otro puerto
        a.close()
        esperar("se fue") { b.foto.conectados.isEmpty() }
        val otra = telefono("Sala", a.identidad, a.guardado)
        esperar("sin código", 15_000) { otra.conectadoA(b) && b.conectadoA(otra) }
    }

    @Test
    fun el_que_se_calla_se_da_por_perdido() {
        val (a, b) = pareja(Permiso.CONTROL)
        // Otra vez en cada vuelta: algo que ya venía en camino cuenta como señal de vida
        esperar("se corta") { b.adelanto += Conexion.SILENCIO_MS + 1_000; Thread.sleep(100); b.cortes > 0 }
        esperar("vuelve", 15_000) { a.conectadoA(b) && b.conectadoA(a) }
    }

    // Se quedaba buscando para siempre, con su notificación
    @Test
    fun sin_nadie_un_rato_descansa_y_al_abrir_la_app_vuelve() {
        val (a, b) = pareja()
        a.adelanto += Nodo.SIN_NADIE_MS - 10_000
        Thread.sleep(2_500)
        assertTrue("con alguien conectado no descansa", a.foto.escuchando && a.conectadoA(b))
        val g = b.guardado
        b.close()
        esperar("se fue") { a.foto.conectados.isEmpty() }
        Thread.sleep(2_500)
        assertTrue("un corte se espera, contando desde que se fue", a.foto.escuchando && a.descubridor.buscando)
        a.nodo.mirar(true)
        a.adelanto += Nodo.SIN_NADIE_MS + 1_000
        Thread.sleep(2_500)
        assertTrue("con la pantalla de conectar a la vista, tampoco", a.foto.escuchando)
        a.nodo.mirar(false)
        a.adelanto += Nodo.SIN_NADIE_MS + 1_000
        esperar("descansa") { a.enReposo }
        assertTrue("queda el puerto, pero sin códigos: nadie nuevo puede emparejarse", a.foto.escuchando && a.foto.codigos.isEmpty())
        assertTrue("sin olvidar nada", a.foto.datos.encendida && a.foto.datos.compartir && a.foto.datos.emparejados.size == 1)
        val otra = telefono("Cocina", b.identidad, g)
        a.nodo.despertar()
        esperar("sin código", 15_000) { a.conectadoA(otra) && otra.conectadoA(a) }
    }

    @Test
    fun si_se_despide_descansa_enseguida() {
        val (a, b) = pareja(Permiso.CONTROL)
        b.nodo.dejar(Permiso.CONTROL)
        esperar("se suelta") { a.foto.conectados.isEmpty() }
        assertTrue("todavía no", a.foto.escuchando)
        a.adelanto += Nodo.TRAS_DESPEDIRSE_MS + 1_000
        esperar("descansa") { a.enReposo }
        // Encenderlo otra vez a mano también lo despierta
        a.nodo.dejarControlar(true)
        assertTrue(a.foto.escuchando && !a.foto.enReposo)
        assertTrue(b.nodo.retomar(a.id, Permiso.CONTROL))
        esperar("otra vez", 15_000) { b.conectadoA(a) }
    }

    // Nadie toca el que descansa: basta con abrir la app en el otro, aunque los dos descansen y sin que la búsqueda ayude
    private fun despierta_al_llamarlo(p: Permiso, abre: (TelefonoDePrueba, TelefonoDePrueba) -> TelefonoDePrueba) {
        val (a, b) = pareja(p)
        // Cada uno dice su puerto justo después de conectarse, y sin mDNS es lo único que queda para llamarlo
        esperar("saben dónde está el otro") { listOf(a, b).all { it.guardado.emparejados.single().direcciones.isNotEmpty() } }
        red.funciona = false
        listOf(a, b).forEach { it.conRed = false; it.nodo.cambioLaRed() }
        esperar("se cortan") { a.foto.conectados.isEmpty() && b.foto.conectados.isEmpty() }
        a.dormir(); b.dormir()
        listOf(a, b).forEach { it.conRed = true }
        val quien = abre(a, b)
        val otro = if (quien === a) b else a
        Thread.sleep(2_500)
        assertTrue("solos no se llaman", a.enReposo && b.enReposo && otro.ratos == 0)
        quien.nodo.despertar()
        esperar("se conectan") { a.conectadoA(b) && b.conectadoA(a) }
        assertTrue("el que dormía pidió tiempo para contestar, y ya no descansa", otro.ratos > 0 && !otro.foto.enReposo)
    }

    @Test
    fun en_reposo_lo_despierta_el_otro_al_compartir_biblioteca() = despierta_al_llamarlo(Permiso.BIBLIOTECA) { a, _ -> a }

    @Test
    fun en_reposo_lo_despierta_el_que_controla() = despierta_al_llamarlo(Permiso.CONTROL) { _, b -> b }

    // El controlado no llama nunca: al abrirlo, toca a quien lo controlaba
    @Test
    fun en_reposo_lo_despierta_el_controlado() = despierta_al_llamarlo(Permiso.CONTROL) { a, _ -> a }

    @Test
    fun en_reposo_un_desconocido_no_entra() {
        val (a, b) = pareja()
        val c = telefono("Vecino")
        b.close()
        esperar("se fue") { a.foto.conectados.isEmpty() }
        val sitio = a.sitio()
        a.dormir()
        assertEquals(Resultado.Cerrado, c.nodo.emparejar(sitio, Permiso.BIBLIOTECA, "123456"))
        assertTrue("sigue en reposo", a.enReposo && a.guardado.emparejados.size == 1)
    }

    @Test
    fun en_reposo_otra_red_lo_despierta_un_momento() {
        val (a, b) = pareja()
        b.close()
        esperar("se fue") { a.foto.conectados.isEmpty() }
        a.dormir()
        a.nodo.cambioLaRed()
        assertTrue("la misma red no", a.enReposo)
        a.otraRed = listOf(java.net.InetAddress.getByName("127.0.0.2")); a.nodo.cambioLaRed()
        assertTrue("busca y se anuncia", !a.foto.enReposo && a.descubridor.anunciando && a.descubridor.buscando && a.ratos > 0)
        a.adelanto += Nodo.TRAS_CAMBIAR_DE_RED_MS + 1_000
        esperar("y vuelve a descansar enseguida") { a.enReposo }
    }

    // Quien hace la fiesta espera a sus invitados aunque tarden
    @Test
    fun el_anfitrion_de_una_fiesta_no_descansa() {
        val a = telefono("Sala")
        a.nodo.empezarFiesta()
        a.adelanto += Nodo.SIN_NADIE_MS * 3
        Thread.sleep(2_500)
        assertTrue(!a.foto.enReposo && a.descubridor.anunciando && Permiso.FIESTA in a.foto.codigos)
        a.nodo.terminarFiesta()
        esperar("al terminar, sí") { !a.descubridor.anunciando && !a.descubridor.buscando }
    }

    @Test
    fun sin_nadie_emparejado_no_queda_ni_el_puerto() {
        val a = telefono("Sala")
        a.nodo.compartir(true)
        a.adelanto += Nodo.SIN_NADIE_MS + 1_000
        esperar("cerrado") { !a.foto.escuchando && !a.foto.enReposo && !a.descubridor.anunciando }
    }

    @Test
    fun tras_un_corte_pedir_una_cancion_lo_llama_ya() {
        val (a, b) = pareja(Permiso.CONTROL)
        a.nodo.alPedirArchivo = { _, _ -> throw ErrorRemoto("NO_ESTA") }
        // El otro no contesta durante varios intentos: el siguiente queda lejos
        b.sinSalida = true
        a.nodo.cortar(b.id)
        esperar("se nota el corte") { b.foto.conectados.isEmpty() }
        esperar("varios intentos", 12_000) { b.intentosDeSalir >= 2 }
        b.sinSalida = false
        val antes = System.nanoTime()
        b.nodo.abrirCanal(a.id).close()
        assertTrue("sin esperar al siguiente intento", System.nanoTime() - antes < 3_000_000_000)
    }

    @Test
    fun apagar_todo_y_encender_recuerda_el_papel_de_cada_uno() {
        val (a, b) = pareja(Permiso.CONTROL)
        a.nodo.encender(false)
        esperar("apagado") { a.foto.conectados.isEmpty() && !a.foto.escuchando && !a.descubridor.anunciando && b.foto.conectados.isEmpty() }
        assertTrue(a.foto.codigos.isEmpty())
        a.nodo.encender(true)
        esperar("Cocina vuelve a mandar", 15_000) { Permiso.CONTROL in b.permisos(a)?.second.orEmpty() }
    }

    @Test
    fun dejar_y_retomar_sin_codigo() {
        val (a, b) = pareja(Permiso.CONTROL)
        b.nodo.dejar(Permiso.CONTROL)
        esperar("se suelta") { a.foto.conectados.isEmpty() && b.foto.conectados.isEmpty() }
        assertFalse("sin nada que usar, no queda nada encendido", b.foto.escuchando || b.descubridor.buscando)
        assertTrue(b.nodo.retomar(a.id, Permiso.CONTROL))
        esperar("otra vez") { b.conectadoA(a) }
    }

    @Test
    fun la_musica_que_se_ve_por_el_control_se_va_con_el() {
        val (a, b) = pareja(Permiso.CONTROL)
        esperar("la ve sin otro código") { Permiso.BIBLIOTECA in b.permisos(a)?.second.orEmpty() }
        assertFalse("sin encender «Compartir mi música»", a.foto.datos.compartir)
        a.nodo.dejarControlar(false)
        assertTrue("al apagarlo, al instante", a.nodo.leDejo(b.id).isEmpty())
        a.nodo.dejarControlar(true)
        assertEquals(setOf(Permiso.CONTROL, Permiso.BIBLIOTECA), a.nodo.leDejo(b.id))
        // «Solo compartir» sigue mandando
        assertEquals(setOf(Permiso.CONTROL), b.foto.datos.copy(soloCompartir = true).let { it.quieroDe(it[a.id]!!) })
    }

    // Antes, ya conectados por el control, el otro no salía en ninguna lista
    @Test
    fun primero_el_control_y_despues_la_biblioteca() {
        val (a, b) = pareja(Permiso.CONTROL)
        b.nodo.compartir(true)
        a.nodo.mirar(true)
        assertTrue(a.foto.cercanos.isEmpty())
        assertEquals(Resultado.Listo("Cocina"), a.nodo.emparejar(Destino.Cercano(b.id), Permiso.BIBLIOTECA, b.codigo(Permiso.BIBLIOTECA)))
        val ambos = setOf(Permiso.CONTROL, Permiso.BIBLIOTECA)
        esperar("los dos ven la del otro, y Cocina sigue mandando") { a.permisos(b) == ambos to setOf(Permiso.BIBLIOTECA) && b.permisos(a) == setOf(Permiso.BIBLIOTECA) to ambos }
    }

    @Test
    fun recibir_archivos_lo_decide_este_telefono() {
        // El control recibe del que suena, y al revés no, aunque el otro diga que comparte
        val (sala, cocina) = pareja(Permiso.CONTROL)
        esperar("el control sí recibe") { cocina.nodo.recibeDe(sala.id) }
        assertFalse(sala.nodo.recibeDe(cocina.id))
        val g = cocina.guardado
        cocina.close()
        esperar("se fue") { sala.foto.conectados.isEmpty() }
        val otra = telefono("Cocina", cocina.identidad, g.copy(compartir = true, emparejados = g.emparejados.map { it.copy(leDejo = setOf(Permiso.BIBLIOTECA)) }))
        esperar("dice que comparte", 15_000) { Permiso.BIBLIOTECA in sala.nodo.meDeja(otra.id) }
        assertFalse(sala.nodo.recibeDe(otra.id))
        esperar("vuelve a controlar") { otra.nodo.recibeDe(sala.id) }
        otra.nodo.dejar(Permiso.CONTROL)
        assertFalse("ya no lo controla", otra.nodo.recibeDe(sala.id))
        // Los que se comparten la música, los dos; cada uno lo puede dejar por su lado
        val dejarlo = listOf<(TelefonoDePrueba, String) -> Unit>(
            { t, id -> t.nodo.quitar(id, Permiso.BIBLIOTECA) }, { t, _ -> t.nodo.dejar(Permiso.BIBLIOTECA) }, { t, _ -> t.nodo.soloCompartir(true) }, { t, _ -> t.nodo.compartir(false) }
        )
        for (dejar in dejarlo) {
            val (a, b) = pareja()
            esperar("los dos reciben") { a.nodo.recibeDe(b.id) && b.nodo.recibeDe(a.id) }
            dejar(a, b.id)
            assertFalse(a.nodo.recibeDe(b.id))
            assertFalse("lo que ya bajaba se cancela", a.guardado.aceptoDe(a.guardado[b.id]!!))
        }
        // Apagar la conexión no olvida nada: lo que esperaba sigue al volver
        val (a, b) = pareja()
        esperar("se conectan") { a.nodo.recibeDe(b.id) }
        a.nodo.encender(false)
        assertTrue(!a.nodo.recibeDe(b.id) && a.guardado.aceptoDe(a.guardado[b.id]!!))
    }

    @Test
    fun olvidar_lo_quita_de_los_dos() {
        val (a, b) = pareja()
        val codigo = a.codigo(Permiso.BIBLIOTECA)
        b.nodo.olvidar(a.id)
        esperar("los dos") { a.guardado.emparejados.isEmpty() && b.guardado.emparejados.isEmpty() && a.foto.conectados.isEmpty() }
        assertEquals(codigo, a.codigo(Permiso.BIBLIOTECA))
        // Estaba apagado cuando lo olvidaron: se entera al llamar
        val (c, d) = pareja()
        val viejo = d.guardado
        d.close()
        esperar("se fue") { c.foto.conectados.isEmpty() }
        c.nodo.olvidar(d.id)
        val otra = telefono("Cocina", d.identidad, viejo)
        esperar("se entera", 15_000) { otra.guardado.emparejados.isEmpty() }
        assertTrue(c.guardado.emparejados.isEmpty())
    }

    // ----- Con el AP de uno de los dos -----

    @Test
    fun en_el_ap_del_otro_basta_el_codigo_aunque_no_aparezca() {
        red.funciona = false
        val (a, b) = telefono("Sala") to telefono("Cocina")
        a.nodo.compartir(true)
        // La puerta de enlace se llama siempre en el puerto de siempre
        org.junit.Assume.assumeTrue(a.foto.direcciones.single().puerto == PUERTO_RED)
        assertEquals(Resultado.NoAparece, b.nodo.emparejar(Destino.Cualquiera, Permiso.BIBLIOTECA, a.codigo(Permiso.BIBLIOTECA)))
        b.puertas = listOf(LOCAL)
        assertEquals(Resultado.Listo("Sala"), b.nodo.emparejar(Destino.Cualquiera, Permiso.BIBLIOTECA, a.codigo(Permiso.BIBLIOTECA)))
        esperar("conectados") { a.conectadoA(b) && b.conectadoA(a) }
    }

    @Test
    fun se_nota_el_ap_al_encenderlo() {
        val a = telefono("Sala").apply { conRed = false; nodo.compartir(true) }
        assertTrue(a.foto.direcciones.isEmpty() && a.foto.enlaces.isEmpty())
        Thread.sleep(2_500) // Una revisión sin red
        a.conRed = true
        esperar("sin que nadie avise") { a.foto.direcciones.isNotEmpty() && a.foto.enlaces.isNotEmpty() }
    }

    @Test
    fun la_busqueda_propia_encuentra_sin_mdns_en_los_dos_sentidos() {
        val libre = java.net.DatagramSocket(0).use { it.localPort }
        val entorno = object : Entorno {
            override fun nombre() = "x"
            override fun permitida(a: java.net.InetAddress) = a.isLoopbackAddress
            override fun aQuienPreguntar() = listOf(LOCAL)
        }
        red.funciona = false
        val (ea, eb) = Eco(entorno, libre, 100) to Eco(entorno, libre, 100)
        val a = TelefonoDePrueba(red, "Sala", otro = ea).also { abiertos += it }
        val b = TelefonoDePrueba(red, "Cocina", otro = VariosDescubridores(red.UnoDeLaRed("b"), eb)).also { abiertos += it }
        b.nodo.mirar(true)
        Thread.sleep(300)
        assertTrue("apagado no contesta", b.foto.cercanos.isEmpty())
        a.nodo.compartir(true)
        esperar("aparece") { b.foto.cercanos.map { it.nombre to it.id } == listOf("Sala" to a.id) }
        assertEquals(a.foto.direcciones, b.foto.cercanos.single().direcciones)
        a.nodo.compartir(false)
        esperar("y se va") { b.foto.cercanos.isEmpty() }
        a.nodo.compartir(true)
        esperar("vuelve") { b.foto.cercanos.isNotEmpty() }
        assertEquals(Resultado.Listo("Sala"), b.nodo.emparejar(Destino.Cercano(b.foto.cercanos.single().clave), Permiso.BIBLIOTECA, a.codigo(Permiso.BIBLIOTECA)))
        // Preguntas raras: ni contesta ni se cae
        java.net.DatagramSocket().use { s ->
            s.soTimeout = 300
            for (m in listOf("", "x", """{"nepantla":1,"hacer":"buscar"}""", "[".repeat(900), """{"nepantla":2,"hacer":"buscar"}""".padEnd(512))) s.send(java.net.DatagramPacket(m.toByteArray(), m.length, LOCAL, libre))
            assertTrue(runCatching { s.receive(java.net.DatagramPacket(ByteArray(600), 600)) }.isFailure)
            val bien = """{"nepantla":1,"hacer":"buscar"}""".padEnd(512)
            s.send(java.net.DatagramPacket(bien.toByteArray(), bien.length, LOCAL, libre))
            val p = java.net.DatagramPacket(ByteArray(600), 600).also { s.receive(it) }
            assertTrue("la respuesta no es más larga que la pregunta", p.length < 512)
        }
    }

    // ----- Quien no debe -----

    private fun conectar(a: TelefonoDePrueba, quien: Identidad, esperado: String? = null, protocolo: String = VERSION_TLS): SSLSocket {
        val crudo = Socket(LOCAL, a.foto.direcciones.single().puerto).apply { soTimeout = 5_000 }
        return (quien.contexto(esperado).socketFactory.createSocket(crudo, "x", 1, true) as SSLSocket).apply { useClientMode = true; enabledProtocols = arrayOf(protocolo); startHandshake() }
    }

    @Test
    fun a_un_desconocido_solo_se_le_atiende_emparejar() {
        val (a, _) = pareja()
        val intruso = identidadDePrueba()
        for ((mensaje, error) in listOf(
            """{"hacer":"seguir","version":1}""" to "SIN_EMPAREJAR", """{"hacer":"borrar","version":1}""" to "DESCONOCIDO", """{"hacer":"seguir"}""" to "VERSION",
            """{"hacer":"emparejar","version":1,"permiso":"todo","metodo":"codigo"}""" to "CERRADO", """{"t":"pedido","n":1,"q":"canciones","version":1}""" to "DESCONOCIDO"
        )) conectar(a, intruso).use { s ->
            Tramas.escribir(s.outputStream, JSONObject(mensaje))
            assertEquals(mensaje, error, Tramas.leerMensaje(s.inputStream).getString("error"))
            assertTrue("y se corta", runCatching { s.inputStream.read() }.getOrDefault(-1) == -1)
        }
        // Basura en lugar de TLS, y una trama enorme
        Socket(LOCAL, a.foto.direcciones.single().puerto).use { it.getOutputStream().write(ByteArray(2_000) { 7 }) }
        conectar(a, intruso).use { s ->
            runCatching { s.outputStream.write(byteArrayOf(0x7F, -1, -1, -1, 1)); s.outputStream.flush() }
            assertTrue(runCatching { s.inputStream.read() }.getOrDefault(-1) == -1)
        }
        assertEquals("lo demás sigue igual", 1, a.foto.conectados.size)
    }

    @Test
    fun a_quien_pide_y_no_lee_se_le_corta_sin_juntar_memoria() {
        val (a, b) = pareja()
        val imagen = "A".repeat(590 * 1024 * 4 / 3)
        val hechas = java.util.concurrent.atomic.AtomicInteger()
        a.nodo.alPedir = { _, _, _, _ -> hechas.incrementAndGet(); JSONObject().put("imagen", imagen) }
        val falso = conectar(a, b.identidad)
        b.nodo.encender(false)
        esperar("solo queda la que no lee") { a.foto.conectados.isEmpty() }
        Tramas.escribir(falso.outputStream, JSONObject("""{"hacer":"seguir","version":1}"""))
        assertTrue(Tramas.leerMensaje(falso.inputStream).getBoolean("ok"))
        esperar("entra") { a.foto.conectados.containsKey(b.id) }
        // De a pocos: más de 16 a la vez se contestan con OCUPADO, que no pesa
        for (n in 1..120) {
            if (a.foto.conectados.isEmpty() || runCatching { Tramas.escribir(falso.outputStream, JSONObject("""{"t":"pedido","n":$n,"q":"biblioteca.portada","d":{}}""")) }.isFailure) break
            Thread.sleep(20)
        }
        esperar("se corta") { a.foto.conectados.isEmpty() }
        assertTrue("con unas 21 imágenes sin leer ya es demasiado, y salieron ${hechas.get()}", hechas.get() < 60)
        falso.close()
    }

    @Test
    fun el_limite_de_intentos_es_solo_para_el_codigo() {
        val (a, b) = telefono("Sala") to telefono("Cocina")
        a.nodo.compartir(true)
        val antes = a.codigo(Permiso.BIBLIOTECA)
        fun enlace() = a.foto.enlaces.getValue(Permiso.BIBLIOTECA)
        repeat(6) { assertEquals(Resultado.CodigoMal, b.nodo.emparejar(Destino.Qr(enlace()), Permiso.BIBLIOTECA, "A".repeat(22))) }
        assertEquals("un QR equivocado no cambia el código", antes, a.codigo(Permiso.BIBLIOTECA))
        assertEquals("ni hace esperar", 0L, a.foto.esperaMs)
        repeat(5) {
            val c = a.codigo(Permiso.BIBLIOTECA)
            assertEquals(Resultado.CodigoMal, b.nodo.emparejar(a.sitio(), Permiso.BIBLIOTECA, ((c.toInt() + 1) % 1_000_000).toString().padStart(6, '0')))
            esperar("sale otro") { a.codigo(Permiso.BIBLIOTECA) != c }
        }
        assertTrue(b.nodo.emparejar(a.sitio(), Permiso.BIBLIOTECA, a.codigo(Permiso.BIBLIOTECA)) is Resultado.Espera)
        assertEquals(Resultado.Listo("Sala"), b.nodo.emparejar(Destino.Qr(enlace()), Permiso.BIBLIOTECA, enlace().secreto))
        assertTrue("conectar con el QR no perdona los códigos malos", a.foto.esperaMs > 0)
    }

    @Test
    fun un_aparato_no_ocupa_todos_los_lugares() {
        val (a, b) = pareja(Permiso.CONTROL) // Así solo llama uno
        b.nodo.encender(false)
        esperar("se va") { a.foto.conectados.isEmpty() }
        val puerto = a.foto.direcciones.single().puerto
        val mudas = List(30) { Socket().apply { bind(InetSocketAddress("127.0.0.9", 0)); connect(InetSocketAddress(LOCAL, puerto), 2_000) } }
        try {
            Thread.sleep(300)
            b.nodo.encender(true)
            esperar("el emparejado entra") { a.conectadoA(b) }
        } finally { mudas.forEach { it.close() } }
    }

    @Test
    fun solo_tls_13_y_con_la_llave_fijada() {
        val a = telefono("Sala").apply { nodo.compartir(true) }
        val yo = identidadDePrueba()
        conectar(a, yo, a.id).close()
        assertThrows(java.io.IOException::class.java) { conectar(a, yo, yo.id) }
        val doce = Socket(LOCAL, a.foto.direcciones.single().puerto).apply { soTimeout = 5_000 }
        val s = (javax.net.ssl.SSLContext.getInstance("TLSv1.2").apply { init(null, null, null) }.socketFactory.createSocket(doce, "x", 1, true) as SSLSocket)
        s.enabledProtocols = arrayOf("TLSv1.2")
        assertThrows(java.io.IOException::class.java) { s.startHandshake() }
    }

    @Test
    fun un_emparejado_que_manda_basura_solo_pierde_su_conexion() {
        val (a, b) = pareja()
        val falso = conectar(a, b.identidad) // el mismo teléfono, con la app rota
        b.nodo.encender(false)
        esperar("solo queda la rota") { b.foto.conectados.isEmpty() }
        Tramas.escribir(falso.outputStream, JSONObject("""{"hacer":"seguir","version":1}"""))
        assertTrue(Tramas.leerMensaje(falso.inputStream).getBoolean("ok"))
        esperar("entra") { a.foto.conectados.containsKey(b.id) }
        for (m in listOf("""{"t":"aviso","q":"estado","d":{"nombre":5,"puerto":"x","quiero":"todo","dejo":[7,null,"biblioteca"]}}""", """{"t":"aviso"}""", """{"t":"respuesta","n":99}""", """{"t":"pedido","n":3,"q":"nada"}"""))
            Tramas.escribir(falso.outputStream, JSONObject(m))
        runCatching { falso.outputStream.apply { write(byteArrayOf(0, 0, 0, 1, 1, 'x'.code.toByte())); flush() } }
        esperar("se corta") { a.foto.conectados.isEmpty() }
        assertEquals("Cocina", a.guardado[b.id]?.nombre)
        assertNull(a.guardado.emparejados.firstOrNull { e -> e.direcciones.any { direccionDeTexto(it) { true } == null } })
        b.nodo.encender(true)
        esperar("el bueno vuelve", 15_000) { a.conectadoA(b) }
    }
}
