package com.project.nepantla

import androidx.media3.common.Player
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// Crossfade (0.23.0): entre qué canciones va y cuánto
class CrossfadeTest {
    private fun lugar(album: String?, pista: Int) = LugarEnAlbum(album, pista)

    @Test
    fun conBitPerfectNoHay() {
        assertEquals(6_000, crossfadeVigenteMs(6, bitPerfect = false))
        assertEquals(0, crossfadeVigenteMs(6, bitPerfect = true))
        assertEquals(0, crossfadeVigenteMs(0, bitPerfect = false))
        assertEquals("de 0 a 12 s", 12_000, crossfadeVigenteMs(40, bitPerfect = false))
        assertEquals(0, crossfadeVigenteMs(-3, bitPerfect = false))
    }

    @Test
    fun entrePistasSeguidasDeUnAlbumEsGapless() {
        val (a, b) = lugar("id:7", 1003) to lugar("id:7", 1004)
        assertEquals(0, crossfadeAutomaticoMs(6_000, false, respetarAlbumes = true, a, b))
        assertEquals("si no se respetan", 6_000, crossfadeAutomaticoMs(6_000, false, respetarAlbumes = false, a, b))
        assertEquals("al revés", 6_000, crossfadeAutomaticoMs(6_000, false, true, b, a))
        assertEquals("salteadas", 6_000, crossfadeAutomaticoMs(6_000, false, true, a, lugar("id:7", 1006)))
        assertEquals("otro álbum", 6_000, crossfadeAutomaticoMs(6_000, false, true, a, lugar("id:8", 1004)))
        assertEquals("sin número no se sabe", 6_000, crossfadeAutomaticoMs(6_000, false, true, lugar("id:7", 0), lugar("id:7", 1)))
        assertEquals("sin álbum", 6_000, crossfadeAutomaticoMs(6_000, false, true, lugar(null, 1), lugar(null, 2)))
        assertEquals(6_000, crossfadeAutomaticoMs(6_000, false, true, null, b))
    }

    @Test
    fun alRepetirUnaEsGapless() {
        val a = lugar("id:7", 1003)
        assertEquals(0, crossfadeAutomaticoMs(6_000, laMisma = true, respetarAlbumes = false, a, a))
    }

    @Test
    fun soloSiguienteYAnterior() {
        for (c in listOf(Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM))
            assertTrue(esOrdenDeSalto(c))
        for (c in listOf(Player.COMMAND_SEEK_TO_MEDIA_ITEM, Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM, Player.COMMAND_SEEK_TO_DEFAULT_POSITION))
            assertFalse(esOrdenDeSalto(c))
    }

    @Test
    fun laPeticionLlevaLosMs() {
        assertEquals("sin crossfade la petición no cambia", "{\"modo\":\"PISTA\"}", peticionConCrossfade("{\"modo\":\"PISTA\"}", 0))
        val j = JSONObject(peticionConCrossfade("{\"modo\":\"PISTA\",\"eq\":null}", 4_000))
        assertEquals(4_000, j.getInt("crossfade_ms"))
        assertEquals("PISTA", j.getString("modo"))
        assertTrue(j.isNull("eq") && j.has("eq"))
        assertEquals(4_000, JSONObject(peticionConCrossfade("", 4_000)).getInt("crossfade_ms"))
    }

    // Informe del Motorola: las búsquedas hechas justo después de «siguiente» salían como automáticas
    @Test
    fun buscarDespuesDeSaltarEsDelUsuario() {
        assertEquals("la interfaz ya estaba en ella: nada que marcar", null, marcaDelMotor(cambiaDeIndice = false, esLaMisma = false))
        val marca = marcaDelMotor(cambiaDeIndice = false, esLaMisma = false)?.let { (m, c) -> TransicionInterna(m, c, OrigenDiag.AUTOMATICO) }
        assertEquals(Atribucion("SEEK_USUARIO", OrigenDiag.USUARIO, "USUARIO"), AtribucionEventos.busqueda(1, true, marca))
        assertEquals("y el salto que sigue, también", Atribucion("CAMBIO_PISTA_USUARIO", OrigenDiag.USUARIO, "SALTO_PEDIDO"), AtribucionEventos.cambioDePista(2, marca))
        // Lo que hace el motor solo sigue marcándose
        assertEquals("TRANSICION_DEL_MOTOR" to "CAMBIO_PISTA_AUTOMATICO", marcaDelMotor(cambiaDeIndice = true, esLaMisma = false))
        assertEquals("REPETICION_GAPLESS" to "REPETICION_AUTOMATICA", marcaDelMotor(cambiaDeIndice = false, esLaMisma = true))
    }

    @Test
    fun mientrasSeEsperaElSalto() {
        fun paso(oida: Long = 3, estado: String? = "REPRODUCIENDO", error: Boolean = false, sinSalida: Boolean = false, ms: Long = 200) =
            pasoDelSalto(pedido = 4, oida, estado, error, sinSalida, ms)
        assertEquals(PasoSalto.ESPERAR, paso())
        assertEquals(PasoSalto.YA_SUENA, paso(oida = 4))
        assertEquals("dañada: se salta", PasoSalto.FALLO_LA_PISTA, paso(error = true))
        assertEquals("la otra se acabó antes", PasoSalto.ABRIR_DE_NUEVO, paso(estado = "COMPLETADO"))
        assertEquals(PasoSalto.ABRIR_DE_NUEVO, paso(estado = "ERROR_FATAL"))
        assertEquals("audífonos fuera", PasoSalto.ABRIR_DE_NUEVO, paso(sinSalida = true))
        assertEquals("nunca se queda esperando", PasoSalto.ABRIR_DE_NUEVO, paso(ms = ESPERA_SALTO_MS + 1))
        assertEquals("oírla manda sobre lo demás", PasoSalto.YA_SUENA, paso(oida = 4, estado = "COMPLETADO", ms = 9_000))
    }

    // 0.24.0: se salta a la última pista y falla. Ya no se abre ninguna otra sesión: si no se cierra la que
    // había, la anterior seguía sonando con la cola terminada
    @Test
    fun siElSaltoFallaLaAnteriorDejaDeSonar() {
        for (paso in listOf(PasoSalto.FALLO_LA_PISTA, PasoSalto.ABRIR_DE_NUEVO)) {
            var suena: String? = "la anterior"
            val hecho = mutableListOf<String>()
            // Android no da el archivo: MotorNepantla.reproducirUri regresa sin llamar al motor
            val arrancarSinArchivo = { hecho += "arrancar" }
            trasElSaltoFallido(paso, cerrar = { suena = null; hecho += "cerrar" }, decidirTrasFallar = { hecho += "detenerCola"; true }, abrir = arrancarSinArchivo)
            assertEquals("$paso: el motor queda detenido", null, suena)
            assertEquals(listOf("cerrar", if (paso == PasoSalto.FALLO_LA_PISTA) "detenerCola" else "arrancar"), hecho)
        }
        // Si no se sabe qué falló, se abre como sin crossfade
        val hecho = mutableListOf<String>()
        trasElSaltoFallido(PasoSalto.FALLO_LA_PISTA, { hecho += "cerrar" }, { false }, { hecho += "arrancar" })
        assertEquals(listOf("cerrar", "arrancar"), hecho)
    }

    // 0.24.0: con el temporizador en «Fin de la canción», la que sigue entra sin crossfade: si no, se paraba al
    // empezar el fundido, con el final sin oír
    @Test
    fun conElTemporizadorAlFinalNoHayCrossfade() {
        val (a, b) = lugar("id:7", 1003) to lugar("id:9", 1001)
        assertEquals(0, crossfadeAutomaticoMs(6_000, false, true, a, b, terminaAqui = true))
        assertEquals(6_000, crossfadeAutomaticoMs(6_000, false, true, a, b, terminaAqui = false))
        // Al ponerlo y al quitarlo se vuelve a pedir la siguiente, una vez cada cambio
        val vistos = mutableListOf<Long?>()
        Temporizador.alCambiarFinal = { vistos += Temporizador.alTerminarCancion }
        try {
            Temporizador.alFinal(7)
            Temporizador.alFinal(7)
            Temporizador.alFinal(8)
            Temporizador.cancelar()
            Temporizador.cancelar()
        } finally { Temporizador.alCambiarFinal = null }
        assertEquals(listOf(7L, 8L, null), vistos)
    }

    // 0.24.0: el panel de diagnóstico decía «Salida reabierta» tras un crossfade
    @Test
    fun elPanelDiceCrossfade() {
        fun texto(j: String) = textoUltimaTransicion(JSONObject(j))
        assertEquals("Crossfade de 6 s", texto("""{"ultima_tipo":"CROSSFADE","ultima_crossfade_ms":6000}"""))
        assertEquals("Crossfade de 2.5 s", texto("""{"ultima_tipo":"CROSSFADE","ultima_crossfade_ms":2499}"""))
        assertEquals("Crossfade", texto("""{"ultima_tipo":"CROSSFADE","ultima_crossfade_ms":null}"""))
        assertEquals("Gapless, sin cortes", texto("""{"ultima_tipo":"GAPLESS","ultima_continuidad":"CONTINUA"}"""))
        assertEquals("Salida reabierta (corte ≈ 80 ms)", texto("""{"ultima_tipo":"REINICIALIZACION_BACKEND","ultima_corte_ms":80}"""))
        assertEquals(null, textoUltimaTransicion(JSONObject()))
        // Del motor (la foto) a la instantánea
        val foto = JSONObject("""{"transiciones":[{"tipo":"CROSSFADE","crossfade":{"ms":4000,"salto":false}}]}""")
        assertEquals("Crossfade de 4 s", textoUltimaTransicion(InstantaneaAudio.desdeNepantla(foto, "1.0.0", null).getJSONObject("transiciones")))
    }

    // 0.24.0: abrir un DSD o un APE puede tardar más de 4 s, y se abría de nuevo desde cero
    @Test
    fun laEsperaDelSaltoCuentaDesdeQueLaPistaEstaLista() {
        assertTrue(cuentaLaEsperaDelSalto(sonando = true, preparando = false, desdeElPedidoMs = 0))
        assertFalse("abriéndose", cuentaLaEsperaDelSalto(sonando = true, preparando = true, desdeElPedidoMs = 9_000))
        assertTrue("pero no para siempre", cuentaLaEsperaDelSalto(sonando = true, preparando = true, desdeElPedidoMs = ESPERA_PREPARACION_MS + 1))
        assertFalse("en pausa", cuentaLaEsperaDelSalto(sonando = false, preparando = false, desdeElPedidoMs = 99_000))
        assertTrue(sigueEnPreparacion(JSONObject("""{"siguiente":{"estado":"PREPARANDO","token":4}}"""), 4))
        assertFalse("otra", sigueEnPreparacion(JSONObject("""{"siguiente":{"estado":"PREPARANDO","token":5}}"""), 4))
        assertFalse(sigueEnPreparacion(JSONObject("""{"siguiente":{"estado":"LISTA","token":4}}"""), 4))
        assertFalse(sigueEnPreparacion(JSONObject("{}"), 4))
    }

    // 0.24.0: se quita de la cola la que suena y Android no da el archivo de la siguiente
    @Test
    fun siLaNuevaNoArrancaLaQueSonabaSeDetiene() {
        var detenida = 0
        assertEquals(-1L, sesionTrasArrancar("Android no pudo abrir el archivo", nueva = 7) { detenida++ })
        assertEquals(1, detenida)
        assertEquals("arrancó: la vieja ya la detuvo el motor", 8L, sesionTrasArrancar(null, nueva = 8) { detenida++ })
        assertEquals(1, detenida)
    }
}
