package com.project.nepantla.red

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

// Nepantla Red #7: canciones prestadas mientras se controla
class TemporalesTest {
    private val red = RedDePrueba()
    private val sala = TelefonoDePrueba(red, "Sala")       // suena
    private val mano = TelefonoDePrueba(red, "Mano")       // controla
    private fun ficha(id: String, tamano: Long = 1_000) = FichaBiblioteca(Ficha(id, "Canción $id", "Ana", "Luz", null, 200_000), tamano = tamano, modificado = 3, extension = "flac")

    @After fun cerrar() { sala.close(); mano.close() }

    private fun conectar() {
        sala.nodo.dejarControlar(true)
        assertEquals(Resultado.Listo("Sala"), mano.nodo.emparejar(Destino.En(sala.foto.direcciones.single()), Permiso.CONTROL, sala.foto.codigos.getValue(Permiso.CONTROL)))
        esperar("conectados") { sala.conectadoA(mano) && mano.conectadoA(sala) }
    }

    @Test
    fun quien_suena_puede_pedir_solo_lo_prestado() {
        conectar()
        val datos = ByteArray(1_000) { it.toByte() }
        val prestadas = Prestadas()
        mano.nodo.presta = prestadas::hay
        mano.nodo.alPedirArchivo = { id, p ->
            if (prestadas.una(id, p.id)?.pedido != p) throw ErrorRemoto("NO_ESTA")
            object : ArchivoAbierto {
                override val tamano = 1_000L
                override val vale get() = prestadas.una(id, p.id) != null
                override fun leer(posicion: Long, destino: ByteArray, n: Int): Int { datos.copyInto(destino, 0, posicion.toInt(), posicion.toInt() + n); return n }
                override fun close() = Unit
            }
        }
        assertEquals("controlar no da permiso para nada más", "SIN_PERMISO", assertThrows(ErrorRemoto::class.java) { sala.nodo.abrirCanal(mano.id) }.clave)
        prestadas.poner(sala.id, ficha("7"))
        sala.nodo.abrirCanal(mano.id).use { c ->
            val b = ByteArrayOutputStream(); c.pedir(ficha("7").pedido!!, 0, 1_000) { b.write(it) }
            assertArrayEquals(datos, b.toByteArray())
            assertEquals("otra, no", "NO_ESTA", assertThrows(ErrorRemoto::class.java) { c.pedir(ficha("8").pedido!!, 0, 10) {} }.clave)
            c.pedir(ficha("7").pedido!!, 0, 10) {}
            prestadas.quitar(sala.id)
            assertEquals("al terminar, tampoco esa", "SIN_PERMISO", assertThrows(ErrorRemoto::class.java) { c.pedir(ficha("7").pedido!!, 0, 10) {} }.clave)
        }
    }

    @Test
    fun la_cuenta_de_lo_prestado() {
        val p = Prestadas(maximo = 2)
        assertFalse("sin tamaño no se puede pedir", p.poner("a", ficha("1", tamano = 0)))
        assertTrue(p.poner("a", ficha("1")) && p.poner("a", ficha("2")) && p.poner("a", ficha("1", 5)))
        assertFalse("demasiadas", p.poner("a", ficha("3")))
        assertEquals(5L, p.una("a", "1")!!.tamano)
        assertNull("cada uno, lo suyo", p.una("b", "1"))
        p.quitar("a", "1"); p.quitar("a", "2")
        assertTrue(!p.hay("a") && p.telefonos().isEmpty())
    }

    @Test
    fun cuando_termina() {
        val e = Emparejado("m", "Mano", leDejo = setOf(Permiso.CONTROL, Permiso.BIBLIOTECA))
        fun foto(quiere: Set<Permiso>?, dicho: Boolean = true, controlable: Boolean = true, encendida: Boolean = true) =
            FotoRed(DatosRed(encendida = encendida, controlable = controlable, compartir = true, emparejados = listOf(e)), if (quiere == null) emptyMap() else mapOf("m" to FotoRed.Conectado("Mano", quiere, emptySet(), dicho)))
        assertEquals(true, sigueControlando(foto(setOf(Permiso.CONTROL)), "m"))
        assertEquals("sigue conectado, pero ya no controla", false, sigueControlando(foto(setOf(Permiso.BIBLIOTECA)), "m"))
        assertNull("se cortó: puede volver", sigueControlando(foto(null), "m"))
        assertNull("volvió y aún no lo dice", sigueControlando(foto(emptySet(), dicho = false), "m"))
        assertEquals(false, sigueControlando(foto(setOf(Permiso.CONTROL), controlable = false), "m"))
        assertEquals(false, sigueControlando(foto(setOf(Permiso.CONTROL), encendida = false), "m"))
        assertEquals("ya no está emparejado", false, sigueControlando(foto(null), "otro"))
    }
}
