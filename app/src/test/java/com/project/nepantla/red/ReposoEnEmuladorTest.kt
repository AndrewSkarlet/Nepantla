package com.project.nepantla.red

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.net.InetAddress

// El otro teléfono de .github/scripts/reposo-red.sh; sin ese guion no hace nada. Se ponen de acuerdo dejando archivos en NEPANTLA_REPOSO
class ReposoEnEmuladorTest {
    private val carpeta = System.getenv("NEPANTLA_REPOSO")?.let(::File)
    private fun ya(que: String, texto: String = "") { File(carpeta, "$que.tmp").apply { writeText(texto) }.renameTo(File(carpeta, que)) }
    private fun aviso(que: String, s: Long) = esperar("«$que» del guion", s * 1000) { File(carpeta, que).exists() }

    @Test fun despiertaAlLlamarla() {
        assumeTrue(carpeta != null)
        val red = RedDePrueba().apply { funciona = false }
        val a = TelefonoDePrueba(red, "El otro")
        a.nodo.compartir(true)
        esperar("enlace") { Permiso.BIBLIOTECA in a.foto.enlaces }
        val e = a.foto.enlaces.getValue(Permiso.BIBLIOTECA)
        // Así ve el emulador a esta PC
        ya("enlace", e.copy(direcciones = listOf(Direccion(InetAddress.getByName("10.0.2.2"), e.direcciones.first().puerto))).texto())
        esperar("que se empareje", 300_000) { a.foto.conectados.values.any { it.dicho } }
        ya("conectados"); aviso("vete", 120)
        a.close()
        ya("se-fue"); aviso("vuelve", 900)
        val antes = System.nanoTime()
        val otra = TelefonoDePrueba(red, "El otro", a.identidad, a.guardado)
        esperar("que conteste", 50_000) { otra.foto.conectados.values.any { it.dicho } }
        ya("volvio", "${(System.nanoTime() - antes) / 1_000_000}")
        aviso("acaba", 120)
        otra.close()
    }
}
