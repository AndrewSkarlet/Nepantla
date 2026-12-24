package com.project.nepantla

import com.project.nepantla.red.CuadrosQr
import com.project.nepantla.red.Envio
import com.project.nepantla.red.EstadoEnvio
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Interfaz 1.3.0: Nepantla Red en los menús y en su pantalla
class OpcionesRedTest {
    private val sala = Telefono("s", "Sala")
    private val cocina = Telefono("c", "Cocina")
    // En las pruebas no hay Uri (el android.jar es un esqueleto) y una Cancion pide una: se arma sin constructor. Aquí solo cuenta el id
    private val inseguro = sun.misc.Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null) as sun.misc.Unsafe
    private fun c(id: Long) = (inseguro.allocateInstance(Cancion::class.java) as Cancion).also {
        Cancion::class.java.getDeclaredField("id").apply { isAccessible = true }.setLong(it, id)
    }
    private val base = EstadoTelefonos(disponible = true, emparejados = listOf(sala, cocina), conectados = setOf("s"), origenes = mapOf(9L to "Sala"))
    private fun textos(l: List<Cancion>, e: EstadoTelefonos = base) = opcionesDeRed(l, e).map { it.texto to it.detalle }

    @Test fun `solo se envia a los que estan ahora, y sin nadie no hay opciones`() {
        assertEquals(listOf("Enviar a Sala" to null), textos(listOf(c(1))))
        assertTrue(textos(listOf(c(1)), base.copy(conectados = emptySet())).isEmpty())
        assertTrue(textos(emptyList()).isEmpty())
    }

    @Test fun `lo del otro telefono se guarda, y en una mezcla cada parte dice cuantas`() {
        assertEquals(listOf("Guardar en este teléfono" to null), textos(listOf(c(9))))
        val o = opcionesDeRed(listOf(c(1), c(2), c(9)), base)
        assertEquals(listOf("Guardar en este teléfono" to "1 pista", "Enviar a Sala" to "2 pistas"), o.map { it.texto to it.detalle })
        assertEquals(listOf(listOf(9L), listOf(1L, 2L)), o.map { x -> x.canciones.map { it.id } })
    }

    @Test fun `las prestadas se conservan, desde los dos lados, y no se ofrecen dos veces`() {
        assertEquals(listOf("Conservar"), textos(listOf(c(5)), base.copy(temporales = setOf(5))).map { it.first })
        assertEquals(listOf("Conservar"), textos(listOf(c(6)), base.copy(prestadas = setOf(6))).map { it.first })
    }

    @Test fun `la mejor del otro se ofrece solo con una cancion`() {
        val e = base.copy(disponibles = mapOf(1L to Disponible("FLAC 24/96", "Sala", c(9))))
        val o = opcionesDeRed(listOf(c(1)), e).first()
        assertEquals("Disponible en FLAC 24/96", o.texto)
        assertEquals("se guarda la copia del otro", listOf(9L), o.canciones.map { it.id })
        assertEquals(listOf("Enviar a Sala"), textos(listOf(c(1), c(2)), e).map { it.first })
    }

    @Test fun `lo que se dice bajo una cancion`() {
        val marcas = MarcasRed(setOf(5), mapOf(1L to Disponible("FLAC", "Sala", c(9))))
        assertEquals("De Sala", textoDeRed(listOf(9), base.origenes, marcas))
        assertEquals("Temporal", textoDeRed(listOf(5), base.origenes, marcas))
        assertEquals("Disponible en FLAC", textoDeRed(listOf(1), base.origenes, marcas))
        assertNull(textoDeRed(listOf(2), base.origenes, marcas))
        assertNull("un álbum con una de otro no es de otro", textoDeRed(listOf(2, 9), base.origenes, marcas))
        assertNull(textoDeRed(emptyList(), base.origenes, marcas))
    }

    @Test fun `como va un envio`() {
        val e = Envio("x".repeat(8), "Sala", recibo = true, titulo = "Disco", estado = EstadoEnvio.PASANDO, hechos = 3, total = 12, bytes = 45, bytesTotal = 100)
        assertEquals("Llega de Sala · 3 de 12 archivos · 45\u00A0%", textoEnvio(e))
        assertEquals("Esperando a Sala: sigue solo cuando vuelva", textoEnvio(e.copy(estado = EstadoEnvio.ESPERANDO)))
        assertEquals("«Disco» no se pudo recibir: no hay espacio", textoEnvio(e.copy(estado = EstadoEnvio.FALLO, motivo = "SIN_ESPACIO")))
    }

    @Test fun `espacio, topes y espera`() {
        assertEquals(listOf("Nada", "1 GB", "2 GB", "5 GB", "10 GB", "20 GB"), TOPES_CACHE.map(::textoTope))
        assertEquals(listOf("nada", "menos de 1 MB", "350 MB", "1.5 GB"), listOf(0L, 10L, 350L shl 20, 3L shl 29).map(::textoEspacio))
        assertNull(textoEspera(0))
        assertTrue(textoEspera(59)!!.contains("59 s")); assertTrue(textoEspera(61)!!.contains("2 min"))
    }

    @Test fun `un emparejado cercano no sale dos veces`() {
        assertEquals(listOf("Patio"), cercanosNuevos(listOf(Telefono("1", "Sala"), Telefono("2", "Patio")), listOf(sala)).map { it.nombre })
    }

    @Test fun `el volumen del otro telefono`() {
        val pedidos = mutableListOf<Int>()
        val v = VolumenRemoto(5, 15) { pedidos += it }
        v.fijarFraccion(0.5f); v.fijarFraccion(2f); v.fijarFraccion(-1f)
        assertEquals(listOf(8, 15, 0), pedidos)
        assertEquals(0f, VolumenRemoto(3, 0) {}.fraccion)
        assertEquals("la misma cifra no es un cambio", v, VolumenRemoto(5, 15) {})
    }

    // El QR que dibuja un teléfono, visto por la cámara del otro: girado, con relleno en cada fila y con ruido
    @Test fun `el QR que se dibuja se lee`() {
        val texto = "nepantla://emparejar?v=1&id=abc&en=192.168.1.20&para=biblioteca&s=AAAAAAAAAAAAAAAAAAAAAA&n=Sala"
        val q = CuadrosQr.de(texto)
        val (ancho, alto, paso, lado) = listOf(1280, 960, 1344, 9)
        val azar = java.util.Random(7)
        val luz = ByteArray(paso * alto) { 120 }
        for (y in 0 until alto) for (x in 0 until ancho) {
            // De lado, como lo da el sensor con el teléfono en vertical
            val cx = (y - 100) / lado; val cy = (ancho - 1 - x - 200) / lado
            val dentro = y >= 100 && ancho - 1 - x >= 200 && cx < q.lado && cy < q.lado
            luz[y * paso + x] = ((if (!dentro) 120 else if (q[cx, cy]) 40 else 210) + azar.nextInt(21) - 10).toByte()
        }
        assertEquals(texto, leerQr(luz, paso, ancho, alto))
        assertNull(leerQr(ByteArray(paso * alto) { 120 }, paso, ancho, alto))
    }

    @Test fun `el tamano de la camara`() {
        assertEquals(1280 to 960, tamanoParaQr(listOf(4000 to 3000, 1920 to 1080, 1280 to 960, 640 to 480)))
        assertEquals("sin ninguno de 4 a 3, el más parecido", 1280 to 720, tamanoParaQr(listOf(1920 to 1080, 1280 to 720)))
        assertNull(tamanoParaQr(emptyList()))
    }
}
