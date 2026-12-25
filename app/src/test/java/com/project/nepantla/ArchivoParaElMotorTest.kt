package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

// El archivo que se le da al motor: o se lo queda él, o se cierra
class ArchivoParaElMotorTest {
    private class Archivo : java.io.Closeable {
        var suelto = false
        var cerrado = false
        override fun close() { if (!suelto) cerrado = true }
    }

    @Test
    fun lo_que_puede_fallar_va_antes_de_abrir() {
        var abierto = false
        assertThrows(IllegalStateException::class.java) {
            MotorNepantla.soltarA({ error("Android no dice el tipo") }, { abierto = true; Archivo() }, { 7 }) { _, _: String -> 1 }
        }
        assertEquals(false, abierto)
    }

    @Test
    fun si_no_se_llega_a_soltar_se_cierra() {
        val a = Archivo()
        assertThrows(IllegalStateException::class.java) {
            MotorNepantla.soltarA({ "flac" }, { a }, { error("no se pudo soltar") }) { _, _ -> 1 }
        }
        assertEquals(true, a.cerrado)
    }

    @Test
    fun una_vez_suelto_es_del_motor() {
        val a = Archivo()
        val r = MotorNepantla.soltarA({ "flac" }, { a }, { it.suelto = true; 7 }) { fd, extension -> "$fd $extension" }
        assertEquals("7 flac" to false, r to a.cerrado)
        assertNull(MotorNepantla.soltarA({ "flac" }, { null as Archivo? }, { 7 }) { _, _ -> 1 })
    }
}
