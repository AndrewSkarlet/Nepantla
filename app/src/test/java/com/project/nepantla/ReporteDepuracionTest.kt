package com.project.nepantla

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReporteDepuracionTest {
    private val linea = LineaConsola(0, FuenteConsola.APP, true, "SALTO_AUTOMATICO_POR_ERROR", "RECUPERACION: Se salta la pista", "Canción Secreta")

    private fun reporte(motor: Any = JSONObject.NULL) = JSONObject().put("schema_version", InformeDiagnostico.VERSION_ESQUEMA)
        .put("privacidad", JSONObject()).put("motor", motor).put("cancion", JSONObject().put("titulo", "Canción Secreta").put("artista", "Alguien"))
        .put("sistema", JSONObject().put("ahorro_de_energia", true).put("bateria_porcentaje", 41).put("bateria_grados", JSONObject.NULL).put("app_abierta_ms", 60_000))
        .put("cierres_anteriores", JSONArray().put(JSONObject().put("fecha", "2026-12-26").put("motivo", nombreCierre(5)).put("estado", 11).put("segundo_plano", true).put("descripcion", JSONObject.NULL)))
        .put("ultimo_error", "Nepantla · hoy\n\nMotor Nepantla no pudo abrir «Canción Secreta»: /storage/emulated/0/Music/Canción Secreta.flac: open failed")
        .put("biblioteca", JSONObject().put("canciones", 3).put("problema", JSONObject.NULL)
            .put("formatos", JSONArray().put(JSONObject().put("extension", "wma").put("cantidad", 2).put("soportado", false))))
        .put("secciones", JSONArray().put(JSONObject().put("titulo", "DAC USB").put("lineas", JSONArray(listOf("EarPods", "24 bits")))))
        .put("paradas", JSONArray().put(lineaDeParada(0, "Otra app tomó el audio", pantallaApagada = true)))
        .put("consola", JSONArray().put(linea.aJson()))

    private fun exportar(j: JSONObject, nombres: Boolean) = InformeDiagnostico.paraCompartir(InformeDiagnostico.Informe(j, "", "x"), nombres)

    @Test fun `sin musica tambien hay reporte`() {
        val texto = exportar(reporte(), true).texto
        for (parte in listOf(
            "Sin datos del motor", "Ahorro de energía: sí", "Batería 41 % · — · cargando: —", "Error nativo (motor o librerías) · en segundo plano · estado 11",
            "wma: 2 (Core no lo lee)", "== Por qué se detuvo la música ==\n", "pantalla apagada · Otra app tomó el audio", "== DAC USB ==\nEarPods\n24 bits\n", "Se salta la pista · «Canción Secreta»", "== Consola (1) =="
        )) assertTrue("falta «$parte» en:\n$texto", parte in texto)
    }

    @Test fun `sin titulos no queda ninguno, tampoco en la consola ni en el ultimo error`() {
        val e = exportar(reporte(), false)
        for (salida in listOf(e.json.toString(), e.texto)) assertFalse(salida, "Secreta" in salida)
        assertTrue(e.texto, "Motor Nepantla no pudo abrir (no incluido al exportar): (ruta): open failed" in e.texto)
        assertTrue("el original no cambia", "Secreta" in reporte().toString())
    }

    @Test fun `las rutas no salen nunca`() {
        val e = exportar(reporte(), true)
        for (salida in listOf(e.json.toString(), e.texto)) assertFalse(salida, "storage" in salida || "emulated" in salida)
        assertEquals("No abrió (ruta)", sinRutas("No abrió content://com.android.externalstorage.documents/tree/primary%3AMusic"))
        assertEquals("(ruta): open failed: ENOENT", sinRutas("/storage/0A1B-2C3D/Mi música/a b.flac: open failed: ENOENT"))
        assertEquals("falló (dirección) al leer", sinRutas("falló http://radio.ejemplo:8000/vivo al leer"))
        val normal = "AAUDIO · 44.1 kHz / 16 bits · app/data · S16 → F64"
        assertEquals(normal, sinRutas(normal))
    }

    // Las grabaciones de antes de la 0.9.1 llevan el título dentro de la descripción
    @Test fun `una grabacion vieja sin titulos ya no los lleva`() {
        fun evento(codigo: String, texto: String) = JSONObject().put("codigo", codigo).put("descripcion", texto).put("datos", JSONObject().put("playlist_origen", "Fiesta de Ana"))
        val vieja = JSONObject().put("schema_version", InformeReproduccion.VERSION_ESQUEMA).put("eventos", JSONArray()
            .put(evento("EQ_PISTA_APLICADO", "«Canción «Secreta»»: «Graves» (álbum)")).put(evento("SALTO_AUTOMATICO_POR_ERROR", "Se salta «Canción Secreta» (ARCHIVO_CORRUPTO)"))
            .put(evento("HILO_PRINCIPAL_LENTO", "El hilo principal tardó 40 ms en «cola_nueva»")))
        val sin = InformeReproduccion.paraCompartir(vieja, incluirNombres = false).toString()
        assertFalse(sin, "Secreta" in sin || "Ana" in sin)
        assertTrue(sin, "ARCHIVO_CORRUPTO" in sin && "cola_nueva" in sin)
        val con = InformeReproduccion.paraCompartir(vieja, incluirNombres = true).toString()
        assertTrue(con, "Secreta" in con && "Fiesta de Ana" in con)
    }

    // Con la consola, los eventos del motor no se repiten; sin ella (informes de antes), siguen ahí
    @Test fun `los eventos del motor salen una vez`() {
        fun motor() = JSONObject().put("eventos", JSONArray().put(JSONObject().put("t_ms", 5).put("codigo", "ABRE").put("descripcion", "abre")))
        assertFalse("== Eventos" in exportar(reporte(motor()), true).texto)
        assertTrue("== Eventos (1) ==" in InformeDiagnostico.aTexto(JSONObject().put("schema_version", 4).put("motor", motor())))
    }

    @Test fun `el titulo va aparte del texto`() {
        assertEquals("RECUPERACION: Se salta la pista · «Canción Secreta»", linea.conCancion)
        assertEquals("abre", LineaConsola(0, FuenteConsola.MOTOR, false, "A", "abre").conCancion)
        assertEquals("Otro (99)", nombreCierre(99))
    }
}
