package com.project.nepantla

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

// Un objeto con estado de Compose que falte en EstadosGlobales puede cerrar la app al abrirla, y solo a veces: ninguna otra prueba lo nota
class EstadosGlobalesTest {
    private val carpeta = File("src/main/java/com/project/nepantla")

    @Test
    fun todos_los_objetos_con_estado_se_crean_antes_de_pintar() {
        val conEstado = sortedSetOf<String>()
        for (archivo in carpeta.walkTopDown().filter { it.extension == "kt" }) {
            var objeto: String? = null
            for (linea in archivo.readLines()) {
                Regex("""^(?:internal |private )?(?:data )?object (\w+)""").find(linea)?.let { objeto = it.groupValues[1] }
                // Solo lo propio del objeto (cuatro espacios, o en su misma línea): más adentro es de una función
                if (objeto != null && Regex("""^(?:    \S|\w).*\bmutable(?:Int|Long|Float|Double)?State(?:List|Map)?Of\b""").containsMatchIn(linea)) conEstado += objeto!!
                if (linea.startsWith("}") || objeto != null && linea.startsWith("object") && linea.endsWith("}")) objeto = null
            }
        }
        assertTrue("$conEstado", "AnalisisArchivos" in conEstado && conEstado.size > 25)
        val lista = File(carpeta, "EstadosGlobales.kt").readText().substringAfter("creados = listOf(").substringBefore(")")
        val faltan = conEstado - Regex("""\w+""").findAll(lista).map { it.value }.toSet()
        assertTrue("Faltan en EstadosGlobales: $faltan", faltan.isEmpty())
    }

    @Test
    fun se_crean_antes_de_la_primera_pantalla() {
        val actividad = File(carpeta, "MainActivity.kt").readText().substringAfter("override fun onCreate(")
        assertTrue(actividad.indexOf("EstadosGlobales.crear()") in 0 until actividad.indexOf("setContent("))
    }
}
