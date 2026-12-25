package com.project.nepantla

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DepuracionTest {
    private fun foto(sesion: Long = 1, tiempo: Long = 1_000, lectura: Long = 0, dec: Long = 0, rem: Long = 0, estado: String = "REPRODUCIENDO") = JSONObject(
        """{"sesion":$sesion,"estado":"$estado","tiempo_sesion_ms":$tiempo,"decodificador":{"nombre":"Symphonia","version":"0.6"},
        "origen":{"codec":"flac","bits":16,"frecuencia":44100,"duracion_frames":9000000},
        "dsp":{"activo":true,"modulos":["Ecualizador v1 (gráfico, 12 bandas)","ReplayGain −3.20 dB"]},"remuestreo":{"estado":"ACTIVO","motor":"libsoxr","salida_hz":48000},
        "salida":{"backend":"AAUDIO","formato_solicitado":"FLOTANTE_32","formato_aceptado":"ENTERO_16","latencia_estimada_ms":8.0,"frecuencia_solicitada":48000,"frecuencia_aceptada":48000},
        "metricas":{"lectura":{"ms":$lectura,"errores":2},"decodificacion":{"ms":$dec,"factor_tiempo_real_ventana":19.4,"frames_decodificados":1234567},
        "bufer":{"ocupado_frames":36000,"ocupacion_porcentaje":75.0,"capacidad_frames":48000,"audio_ms":750},
        "salida":{"callbacks":10,"frames_por_callback_promedio":192.0,"subdesbordamientos_motor":1},
        "backend":{"subdesbordamientos":{"valor":2,"tipo":"MEDIDO"}},"remuestreo":{"activo":true,"ms":$rem}}}"""
    )

    @Test fun `los avisos de los 7 toques`() {
        assertEquals(listOf(null, null, "Te faltan 4 toques", "Te faltan 3 toques", "Te faltan 2 toques", "Te falta 1 toque", "Nepantla Depuración activada"),
            (1..7).map { avisoDeToques(it) })
    }

    @Test fun `la carga es el trabajo entre dos fotos de la misma sesion`() {
        val a = foto(tiempo = 1_000, lectura = 10, dec = 100, rem = 40)
        assertEquals(7.0, cargaDelMotor(a, foto(tiempo = 11_000, lectura = 60, dec = 600, rem = 190))!!, 1e-9)
        assertNull("otra sesión", cargaDelMotor(a, foto(sesion = 2, tiempo = 11_000)))
        assertNull("la misma foto", cargaDelMotor(a, a))
        assertNull(cargaDelMotor(null, a))
    }

    @Test fun `en pausa el bufer sigue y la decodificacion no, y detenido no hay nada`() {
        assertEquals(19.4, velocidadDecodificacion(foto())!!, 0.0)
        val pausa = foto(estado = "EN_PAUSA")
        assertEquals(MomentoMotor.EN_PAUSA, momentoDelMotor(pausa))
        assertNull("la última ventana no es de ahora", velocidadDecodificacion(pausa))
        assertEquals(75.0, ocupacionBufer(pausa)!!, 0.0)
        assertEquals(8.0, latenciaDelMotor(pausa)!!, 0.0)
        assertEquals("quieto es 0, y se midió", 0.0, cargaDelMotor(pausa, foto(tiempo = 2_000, estado = "EN_PAUSA"))!!, 0.0)
        for (e in listOf("DETENIDO", "COMPLETADO", "ERROR_FATAL", "DETENIENDO", "INACTIVO")) {
            val f = foto(tiempo = 2_000, estado = e)
            assertEquals(e, MomentoMotor.NADA, momentoDelMotor(f))
            assertNull(e, velocidadDecodificacion(f))
            assertNull(e, ocupacionBufer(f))
            assertNull(e, latenciaDelMotor(f))
            assertNull(e, cargaDelMotor(foto(), f))
        }
        assertNull("ya no queda qué decodificar", velocidadDecodificacion(foto(estado = "VACIANDO")))
        assertEquals(75.0, ocupacionBufer(foto(estado = "VACIANDO"))!!, 0.0)
        assertEquals(MomentoMotor.NADA, momentoDelMotor(JSONObject("""{"estado":"INACTIVO"}""")))
        assertEquals(MomentoMotor.NADA, momentoDelMotor(null))
    }

    @Test fun `las etapas y lo pedido`() {
        val t = tuberia(foto()).toMap()
        assertEquals("FLAC · 16 bits · 44.1 kHz", t["Archivo"])
        assertEquals("Ecualizador v1 (gráfico, 12 bandas) · ReplayGain −3.20 dB", t["Procesado"])
        assertEquals("libsoxr · 48 kHz", t["Remuestreador"])
        assertEquals("AAUDIO · 16 bits · 48 kHz", t["Salida"])
        val p = pedidoYObtenido(foto()).associateBy { it.nombre }
        assertFalse(p.getValue("Frecuencia").distinto)
        assertTrue("32 float pedido, 16 bits dados", p.getValue("Formato").distinto)
        assertFalse("lo que no se sabe no difiere", p.getValue("Canales").distinto)
    }

    @Test fun `sin sesion todo es una raya, nunca cero`() {
        assertTrue(tuberia(JSONObject("""{"estado":"INACTIVO"}""")).all { it.second == SIN_MEDIDA })
        assertTrue(contadores(null).isEmpty())
        assertNull(subdesbordamientos(null))
        assertNull(ocupacionBufer(JSONObject()))
        val filas = contadores(foto()).flatMap { it.filas }.toMap()
        assertEquals("36,000 · 75 % · 750 ms", filas["Ocupado"])
        assertEquals("prom 192 (4.0 ms)", filas["Frames por callback"])
        assertEquals("2", filas["Subdesbordamientos de Android"])
        assertEquals("2", filas["De lectura"])
        assertEquals(SIN_MEDIDA, filas["De salida"])
        assertEquals(3L, subdesbordamientos(foto()))
        assertEquals(19.4, velocidadDecodificacion(foto())!!, 0.0)
    }

    @Test fun `la consola y sus filtros`() {
        val motor = lineasDelMotor(JSONArray("""[{"id":1,"t_ms":500,"nivel":"INFO","codigo":"A","descripcion":"abre"},{"id":2,"t_ms":900,"nivel":"ADVERTENCIA","codigo":"B","descripcion":"falta"}]"""), 1_000)
        assertEquals(listOf(1_500L, 1_900L), motor.map { it.ms })
        ConsolaDepuracion.encendida = false
        ConsolaDepuracion.anotar("X", NivelDiag.INFO, "N", "no se guarda")
        ConsolaDepuracion.encendida = true
        ConsolaDepuracion.anotar("COLA", NivelDiag.INFO, "C", "sigue")
        ConsolaDepuracion.encendida = false
        val app = ConsolaDepuracion.deLaApp()
        assertEquals(listOf("COLA: sigue"), app.map { it.texto })
        val todo = motor + app
        assertEquals(3, todo.count(FiltroConsola.TODO::deja))
        assertEquals(motor, todo.filter(FiltroConsola.MOTOR::deja))
        assertEquals(app, todo.filter(FiltroConsola.APP::deja))
        assertEquals(listOf("falta"), todo.filter(FiltroConsola.AVISOS::deja).map { it.texto })
    }

    @Test fun `la grafica guarda los ultimos`() {
        val s = SerieMotor(3)
        listOf(1.0, null, 2.0, 3.0, 4.0).forEach(s::agregar)
        assertEquals(listOf(2.0, 3.0, 4.0), s.lista())
        s.agregar(null)
        assertEquals("sin medida es un hueco: la gráfica avanza", listOf(3.0, 4.0, null), s.lista())
        s.vaciar(); assertTrue(s.lista().isEmpty())
    }
}
