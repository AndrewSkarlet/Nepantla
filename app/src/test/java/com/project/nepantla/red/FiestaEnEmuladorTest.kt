package com.project.nepantla.red

import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.net.InetAddress

// La fiesta contra la app de verdad en un emulador: la corre .github/scripts/fiesta.sh, y sin él no hace nada. Se ponen de acuerdo
// dejando archivos en la carpeta NEPANTLA_FIESTA
class FiestaEnEmuladorTest {
    private val carpeta = System.getenv("NEPANTLA_FIESTA")?.let(::File)
    private fun ya(que: String) { File(carpeta, que).createNewFile() }
    private fun aviso(que: String, s: Long = 300) = esperar("«$que» del guion", s * 1000) { File(carpeta, que).exists() }

    private inner class Invitado(red: RedDePrueba, val nombre: String) {
        val t = TelefonoDePrueba(red, nombre)
        @Volatile var estado = EstadoFiesta()
        init { t.nodo.alAvisar = { _, que, d -> if (que == "fiesta.estado") estado = EstadoFiesta.de(d) } }
        lateinit var c: ClienteFiesta
        fun entra(codigo: String) {
            assertEquals(Resultado.Listo::class, t.nodo.emparejar(Destino.En(Direccion(LOCAL, PUERTO_RED)), Permiso.FIESTA, codigo).also { println("Fiesta: $nombre $it") }::class)
            esperar("$nombre dentro") { t.foto.conectados.values.any { Permiso.FIESTA in it.deja } }
            val id = t.foto.conectados.keys.first()
            c = ClienteFiesta { que, d -> t.nodo.pedir(id, que, d) }
            c.hola(nombre)
        }
    }

    @Test fun laFiestaDeVerdad() {
        assumeTrue(carpeta != null)
        val red = RedDePrueba().apply { funciona = false }
        ya("listo"); aviso("codigo")
        val codigo = File(carpeta, "codigo").readText().trim()
        val ana = Invitado(red, "Ana"); val luis = Invitado(red, "Luis")
        ana.entra(codigo); luis.entra(codigo)
        val (l, total) = ana.c.buscar("cancion numero", 0)
        println("Fiesta: $total canciones, ${l.take(3).map { it.titulo }}")
        assertEquals(12, total)
        assertTrue(ana.c.portada(l[0].id!!, 192)!!.size > 100)
        assertTrue(ana.c.poner(l.first { it.titulo == "Canción número 5" })); assertTrue(ana.c.poner(l.first { it.titulo == "Canción número 7" }))
        // Luis manda una que allá no está
        val f = File(carpeta, "prestada.mp3")
        val suya = Ficha("77", "La que manda Luis", "Luis", "Mi disco", null, 40_000)
        val ficha = FichaBiblioteca(suya, formato = "MP3", tamano = f.length(), modificado = 5, extension = "mp3")
        luis.t.nodo.presta = { true }
        var leidos = 0L
        luis.t.nodo.alPedirArchivo = { _, p ->
            assertEquals(ficha.pedido, p)
            object : ArchivoAbierto {
                val r = RandomAccessFile(f, "r")
                override val tamano = f.length()
                override val vale = true
                override fun leer(posicion: Long, destino: ByteArray, n: Int): Int { r.seek(posicion); return r.read(destino, 0, n).also { leidos += it } }
                override fun close() = r.close()
            }
        }
        assertTrue(luis.c.poner(suya.copy(id = null, presta = ficha)))
        esperar("la fila con turnos", 15_000) { luis.estado.total == 3 }
        println("Fiesta: fila ${luis.estado.fila.map { it.de + ": " + it.titulo }}")
        assertEquals(listOf("Canción número 5", "La que manda Luis", "Canción número 7"), luis.estado.fila.map { it.titulo })
        esperar("la de Luis, entera allá", 30_000) { leidos >= f.length() }
        assertEquals("invitados", 2, ana.estado.gente)
        ya("pedidas")
        esperar("que suene la de Luis", 60_000) { ana.estado.sonando?.titulo == "La que manda Luis" }
        println("Fiesta: suena la de Luis")
        aviso("terminada")
        esperar("que los olviden", 20_000) { ana.t.foto.datos.emparejados.isEmpty() && luis.t.foto.datos.emparejados.isEmpty() }
        ana.t.close(); luis.t.close()
        // El QR de la invitación animada se lee, en el primer cuadro
        File(carpeta, "invitacion.gif").takeIf { it.exists() }?.let { g ->
            val i = javax.imageio.ImageIO.read(g)
            val texto = QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(i.width, i.height, i.getRGB(0, 0, i.width, i.height, null, 0, i.width))))).text
            println("Fiesta: GIF de ${g.length() / 1024} KB, ${i.width}x${i.height}, QR legible")
            assertEquals(Permiso.FIESTA, EnlaceQr.de(texto)?.permiso)
        }
        ya("olvidados")
        alReves(red)
    }

    // Esta PC toca, y el emulador entra
    private fun alReves(red: RedDePrueba) {
        val sala = TelefonoDePrueba(red, "Sala")
        val mias = (1L..80).map { Ficha("$it", "Canción $it de la sala", "Los de la sala", "Fiesta", null, 180_000) }
        val fila = FilaFiesta()
        val prestadas = java.util.concurrent.ConcurrentHashMap<Long, FichaBiblioteca>()
        val musica = object : MusicaDeFiesta {
            override fun buscar(texto: String, desde: Int, cuantas: Int) = mias.filter { texto.lowercase() in it.titulo.lowercase() }.let { it.drop(desde).take(cuantas) to it.size }
            override fun aqui(f: Ficha) = if (f.presta != null) null else mias.firstOrNull { it.id == f.id }?.let { it.id!!.toLong() to it }
            override fun tomar(de: String, presta: FichaBiblioteca) = (-presta.id.toLong() to presta.ficha).also { prestadas[it.first] = presta }
            override fun portada(id: String, lado: Int): ByteArray? = null
        }
        fun suena() = EnFiesta(0, "80", "Canción 80 de la sala", "Los de la sala")
        lateinit var a: AnfitrionFiesta
        a = AnfitrionFiesta(fila, musica, { "Sala" }, { id, que, d -> sala.nodo.avisar(id, que, d) }, { a.contar(suena()) })
        sala.nodo.alPedir = { id, permisos, que, d -> if (Permiso.FIESTA in permisos) a.atender(id, que, d) else throw ErrorRemoto("SIN_PERMISO") }
        sala.nodo.empezarFiesta()
        esperar("enlace") { Permiso.FIESTA in sala.foto.enlaces }
        val e = sala.foto.enlaces.getValue(Permiso.FIESTA)
        // Así ve el emulador a esta PC
        val enlace = e.copy(direcciones = listOf(Direccion(InetAddress.getByName("10.0.2.2"), e.direcciones.first().puerto))).texto()
        File(carpeta, "enlace.tmp").apply { writeText(enlace.replace("&", "\\&")) }.renameTo(File(carpeta, "enlace"))
        esperar("que entre", 120_000) { a.gente().isNotEmpty() }
        println("Fiesta: entró ${a.gente().values}")
        fila.pedir("otro", 40, mias[39]); a.contar(suena())
        ya("entro")
        esperar("una de aquí y una suya", 120_000) { prestadas.isNotEmpty() && fila.orden().size >= 3 }
        val (id, p) = prestadas.entries.first()
        println("Fiesta: mandó ${p.ficha.titulo} ($id)")
        val quien = a.gente().keys.first()
        val b = ByteArray(p.tamano.toInt())
        sala.nodo.abrirCanal(quien).use { c -> var en = 0; c.pedir(p.pedido!!, 0, p.tamano) { it.copyInto(b, en); en += it.size } }
        assertEquals("ID3", String(b, 0, 3))
        ya("recibida"); aviso("acabar", 120)
        sala.nodo.terminarFiesta(); Thread.sleep(3_000); sala.close()
    }
}
