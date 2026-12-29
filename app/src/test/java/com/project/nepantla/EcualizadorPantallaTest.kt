package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Interfaz 1.2.0 #19: textos y posiciones de la pantalla del ecualizador
class EcualizadorPantallaTest {
    @Test
    fun los_deslizadores_cubren_los_rangos_de_core() {
        assertEquals(20.0, hzDeLugar(0f), 0.0)
        assertEquals(20_000.0, hzDeLugar(1f), 0.0)
        assertEquals(1000.0, hzDeLugar(lugarDeHz(1000.0)), 1.0)
        for (t in TipoFiltroEq.entries) {
            assertEquals(Q_MIN_EQ, qDeLugar(0f, t.qMax), 0.0)
            assertEquals(t.qMax, qDeLugar(1f, t.qMax), 0.0)
            assertEquals(0.71, qDeLugar(lugarDeQ(0.71, t.qMax), t.qMax), 0.011)
        }
    }

    @Test
    fun los_numeros_se_leen_cortos() {
        assertEquals(listOf("80", "1k", "12.5k", "62.5"), listOf(80.0, 1000.0, 12_500.0, 62.5).map(::textoHzCorto))
        assertEquals(listOf("+4.5", "−3", "0", "+12"), listOf(4.5, -3.0, 0.0, 12.0).map(::textoDbCorto))
        assertEquals("100", textoHzCorto(100.0))
    }

    @Test
    fun la_curva_crece_si_no_cabe() {
        assertEquals(12.0, escalaDeCurva(listOf(0.0, -12.0)), 0.0)
        assertEquals(24.0, escalaDeCurva(listOf(20.0)), 0.0)
    }

    @Test
    fun avisa_si_otro_ecualizador_manda_mas() {
        fun nota(fuente: FuenteEq, nombre: String) = notaDeNivel(null, EqDePista(fuente, 1, nombre, "{}"))
        assertTrue("«Rock» (playlist)" in nota(FuenteEq.PLAYLIST, "Rock").orEmpty())
        assertTrue("«Graves» (dispositivo)" in nota(FuenteEq.DISPOSITIVO, "Graves").orEmpty())
        // El global suena, o no hay nada sonando: nada que advertir
        assertNull(nota(FuenteEq.GLOBAL, "Mío"))
        assertNull(notaDeNivel(null, null))
        assertEquals("Audífonos USB · fiio ka3", nombreDeClaveSalida("USB|fiio ka3"))
        assertEquals("Altavoz", nombreDeClaveSalida("ALTAVOZ"))
    }

    @Test
    fun el_nombre_dice_de_donde_sale() {
        val g = PerfilGuardado(1, "Mío", PerfilEq(), 0, 0)
        assertEquals("Mío", nombreDelEq(null, g, null))
        assertEquals("Personalizado", nombreDelEq(BorradorEq(PerfilEq()), g, null))
        assertEquals("Global", nombreDelEq(null, null, EqDePista(FuenteEq.GLOBAL, 1, "Global", "{}")))
        assertEquals("Sin ecualizador", nombreDelEq(null, null, EqDePista.NINGUNO))
    }

    // Andrew, 28 dic 2026: a una canción o a un álbum se le asigna; a una lista se le ajusta
    @Test
    fun arriba_dice_que_se_esta_ajustando() {
        fun destino(nivel: FuenteEq) = DestinoEq(ObjetivoEq(nivel, "x"), "X")
        assertEquals(
            listOf("Ajustando para la lista", "Asignando EQ a la pista", "Asignando EQ al álbum", "Ajustando para el dispositivo"),
            listOf(FuenteEq.PLAYLIST, FuenteEq.CANCION, FuenteEq.ALBUM, FuenteEq.DISPOSITIVO).map { destino(it).aviso }
        )
        assertEquals("este álbum", destino(FuenteEq.ALBUM).estaCosa)
        assertTrue("manda el de la lista" in notaDeNivel(destino(FuenteEq.CANCION), null).orEmpty())
    }

    // La curva se dibuja sobre las barras: a la frecuencia de cada una tiene que caer en su centro
    @Test
    fun la_curva_pasa_por_el_centro_de_cada_barra() {
        CENTROS_GRAFICO_EQ.forEachIndexed { i, hz -> assertEquals((i + 0.5f) / CENTROS_GRAFICO_EQ.size, lugarEntreBarras(hz), 1e-4f) }
        val lugares = listOf(20.0, 30.0, 100.0, 999.0, 5_000.0, 14_000.0, 20_000.0).map(::lugarEntreBarras)
        assertEquals(lugares.sorted(), lugares)
        assertTrue(lugares.all { it in 0f..1f })
        assertEquals(100f, altoDeDb(0.0, 200f, 8f), 1e-3f)
        assertEquals("lo que se sale se queda en la orilla", 8f, altoDeDb(30.0, 200f, 8f), 1e-3f)
    }
}
