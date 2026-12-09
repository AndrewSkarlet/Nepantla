package com.project.nepantla

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

// Bloque 0.11.0 P0: instrumentación de portadas (solo depuración).
// Ejercita DiagnosticoPortadas tal como lo llama Caratulas, con un reloj y un hilo
// simulados (en la PC no hay BitmapFactory real). Las líneas producidas aquí son las
// mismas que se ven en logcat con la etiqueta NepantlaPortadas.
class DiagnosticoPortadasTest {
    private val lineas = mutableListOf<String>()
    private var ahoraNs = 0L
    private var principal = false

    @Before
    fun preparar() {
        DiagnosticoPortadas.reiniciar()
        DiagnosticoPortadas.salida = { lineas += it }
        DiagnosticoPortadas.reloj = { ahoraNs }
        DiagnosticoPortadas.esHiloPrincipal = { principal }
        DiagnosticoPortadas.estadoCaches = { "principal_kb=100/32768 sin_caratula=0" }
    }

    @After
    fun limpiar() = DiagnosticoPortadas.reiniciar()

    private val portadaA = ByteArray(5000) { (it % 251).toByte() }
    private val portadaB = ByteArray(5000) { (it % 241).toByte() }

    // Lo que hace Caratulas.leer() con una portada incrustada
    private fun lecturaIncrustada(via: String, id: Long, pedido: Int, bytes: ByteArray, lado: Int) {
        val m = DiagnosticoPortadas.empezar(via, id, pedido)
        val t = m.ahora()
        ahoraNs += 12_000_000
        m.archivoLeido(bytes)
        m.msArchivo = m.ms(t)
        val td = m.ahora()
        ahoraNs += 30_000_000
        m.original = "${lado * 2}x${lado * 2}"
        m.muestra = 2
        m.msDecodificacion = m.ms(td)
        m.fuente = "incrustada"
        DiagnosticoPortadas.terminar(m, lado, lado, lado * lado * 4)
    }

    @Test
    fun una_lectura_registra_dimensiones_bytes_tiempos_y_hash() {
        lecturaIncrustada(DiagnosticoPortadas.VIA_GRANDE, 42, 1440, portadaA, 1500)
        val l = lineas.single()
        assertTrue(l, l.startsWith("LECTURA via=grande id=42 pedido=1440 fuente=incrustada original=3000x3000 muestra=2 resultado=1500x1500 bytes=9000000 comprimidos=5000"))
        assertTrue(l, l.contains("ms_total=42 ms_archivo=12 ms_decodificacion=30 ms_miniatura=0"))
        assertTrue(l, Regex("hash=[0-9a-f]{8} redundante=no duplicada_en_curso=no hilo=fondo").containsMatchIn(l))
    }

    @Test
    fun la_misma_imagen_en_varias_canciones_se_cuenta_como_redundante() {
        // M3: dos pistas del mismo álbum (misma imagen) piden 512 (p. ej. la notificación)
        lecturaIncrustada(DiagnosticoPortadas.VIA_CARGAR, 1, 512, portadaA, 512)
        lecturaIncrustada(DiagnosticoPortadas.VIA_CARGAR, 2, 512, portadaA, 512)
        lecturaIncrustada(DiagnosticoPortadas.VIA_CARGAR, 3, 512, portadaB, 512)
        // Mismo contenido pero otro tamaño (p. ej. la portada grande): no es redundante
        lecturaIncrustada(DiagnosticoPortadas.VIA_GRANDE, 1, 1440, portadaA, 1440)
        assertTrue(lineas[1].contains("redundante=si"))
        assertTrue(lineas[2].contains("redundante=no"))
        assertTrue(lineas[3].contains("redundante=no"))

        DiagnosticoPortadas.resumen("prueba")
        val r = lineas.last()
        assertTrue(r, r.contains("decodificaciones=4 "))
        assertTrue(r, r.contains("redundantes_mismo_contenido=1 "))
        assertTrue(r, r.contains("imagenes_distintas=2 imagenes_compartidas=1 max_canciones_por_imagen=2"))
        assertTrue(r, r.contains("lecturas_archivo=4 miniaturas_sistema=0"))
    }

    @Test
    fun aciertos_fallos_y_sin_caratula_por_cache_y_cubeta() {
        DiagnosticoPortadas.acierto(DiagnosticoPortadas.VIA_CARGAR, 256)
        DiagnosticoPortadas.acierto(DiagnosticoPortadas.VIA_CARGAR, 256)
        DiagnosticoPortadas.acierto(DiagnosticoPortadas.VIA_MINI, 80)
        DiagnosticoPortadas.fallo(DiagnosticoPortadas.VIA_CARGAR, 1024)
        DiagnosticoPortadas.fallo(DiagnosticoPortadas.VIA_GRANDE, 1440)
        DiagnosticoPortadas.consultaSinCaratula(DiagnosticoPortadas.VIA_MINI)
        DiagnosticoPortadas.resumen("prueba")
        val r = lineas.last()
        assertTrue(r, r.contains("aciertos={cargar:256=2,mini=1}"))
        assertTrue(r, r.contains("fallos={cargar:1024=1,grande=1}"))
        assertTrue(r, r.contains("consultas_sin_caratula={mini=1}"))
        assertTrue(r, r.endsWith("principal_kb=100/32768 sin_caratula=0"))
    }

    @Test
    fun detecta_lecturas_duplicadas_en_curso_y_miniaturas_sin_resultado() {
        // M2.4: dos consumidores piden lo mismo a la vez
        val a = DiagnosticoPortadas.empezar(DiagnosticoPortadas.VIA_CARGAR, 7, 256)
        val b = DiagnosticoPortadas.empezar(DiagnosticoPortadas.VIA_CARGAR, 7, 256)
        a.miniaturaPedida(); b.miniaturaPedida()
        a.fuente = "miniatura"
        DiagnosticoPortadas.terminar(a, 256, 256, 262_144)
        DiagnosticoPortadas.terminar(b, null, null, null) // sin portada
        assertTrue(lineas[1].contains("resultado=- bytes=0"))
        assertTrue(lineas[1].contains("duplicada_en_curso=si"))
        DiagnosticoPortadas.resumen("prueba")
        val r = lineas.last()
        assertTrue(r, r.contains("duplicadas_en_curso=1 "))
        assertTrue(r, r.contains("sin_resultado=1 "))
        assertTrue(r, r.contains("miniaturas_sistema=2 "))
        // Ya terminadas: una nueva petición igual no cuenta como duplicada
        val c = DiagnosticoPortadas.empezar(DiagnosticoPortadas.VIA_CARGAR, 7, 256)
        DiagnosticoPortadas.terminar(c, 256, 256, 262_144)
        assertTrue(lineas.last().contains("duplicada_en_curso=no"))
    }

    @Test
    fun cuenta_lecturas_en_el_hilo_principal() {
        principal = true
        lecturaIncrustada(DiagnosticoPortadas.VIA_CARGAR, 1, 512, portadaA, 512)
        DiagnosticoPortadas.resumen("prueba")
        assertTrue(lineas.first().endsWith("hilo=principal"))
        assertTrue(lineas.last().contains("en_hilo_principal=1 "))
    }

    @Test
    fun publica_un_resumen_cada_20_lecturas() {
        repeat(20) { lecturaIncrustada(DiagnosticoPortadas.VIA_MINI, it.toLong(), 80, portadaB, 80) }
        assertEquals(1, lineas.count { it.startsWith("RESUMEN motivo=cada_20 ") })
    }

    @Test
    fun las_lineas_solo_contienen_numeros_y_etiquetas_fijas() {
        // Privacidad: ningún título, nombre de archivo ni ruta. Cada campo es clave=valor
        // con una clave conocida y un valor numérico, de dimensiones, hash o palabra fija.
        lecturaIncrustada(DiagnosticoPortadas.VIA_CARGAR, 123, 512, portadaA, 600)
        val m = DiagnosticoPortadas.empezar(DiagnosticoPortadas.VIA_MINI, 9, 80)
        m.miniaturaPedida(); m.fuente = "miniatura"
        DiagnosticoPortadas.terminar(m, 96, 96, 36_864)
        DiagnosticoPortadas.acierto(DiagnosticoPortadas.VIA_CARGAR, 144)
        DiagnosticoPortadas.estadoCaches = { "principal_kb=1/2 principal_entradas=1 mini_entradas=1/60 mini_bytes=3 grande_entradas=0/3 grande_bytes=0 sin_caratula=0" }
        DiagnosticoPortadas.resumen("app_en_segundo_plano")

        val valorPermitido = Regex("^([0-9]+|[0-9]+x[0-9]+|[0-9]+/[0-9]+|-|[0-9a-f]{8}|si|no|fondo|principal|incrustada|miniatura|ninguna|cargar|mini|grande|cada_20|app_en_segundo_plano|prueba|\\{[a-z:0-9=,]*\\})$")
        for (l in lineas) {
            val campos = l.split(" ")
            assertTrue(l, campos[0] == "LECTURA" || campos[0] == "RESUMEN")
            for (c in campos.drop(1)) {
                val partes = c.split("=", limit = 2)
                assertEquals(c, 2, partes.size)
                assertTrue("clave rara: $c", Regex("^[a-z_]+$").matches(partes[0]))
                assertTrue("valor no permitido: $c", valorPermitido.matches(partes[1]))
            }
            assertTrue(l, !l.contains("\\") && !l.contains(".mp3") && !l.contains(".flac") && !l.contains("storage"))
        }
    }
}
