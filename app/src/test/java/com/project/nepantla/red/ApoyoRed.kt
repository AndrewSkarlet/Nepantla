package com.project.nepantla.red

import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.math.BigInteger
import java.net.InetAddress
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.util.Date
import java.util.concurrent.ConcurrentHashMap

// Dos teléfonos de mentira en la PC, con TLS y sockets de verdad por la dirección local

fun identidadDePrueba(): Identidad {
    val k = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    val n = X500Name("CN=Nepantla")
    val c = JcaX509v3CertificateBuilder(n, BigInteger.ONE, Date(0), Date(4_000_000_000_000), n, k.public).build(JcaContentSignerBuilder("SHA256withECDSA").build(k.private))
    return Identidad(k.private, JcaX509CertificateConverter().getCertificate(c))
}

val LOCAL: InetAddress = InetAddress.getByName("127.0.0.1")

// El mDNS de la prueba: lo que uno anuncia lo ven los que buscan
class RedDePrueba {
    private val anuncios = ConcurrentHashMap<UnoDeLaRed, Visto>()
    private val buscan = ConcurrentHashMap<UnoDeLaRed, Pair<(Visto) -> Unit, (String) -> Unit>>()
    @Volatile var funciona = true

    inner class UnoDeLaRed(private val clave: String) : Descubridor {
        val anunciando get() = anuncios.containsKey(this)
        val buscando get() = buscan.containsKey(this)
        override fun anunciar(a: Anuncio) {
            val v = Visto(clave, a.id, a.nombre, listOf(Direccion(LOCAL, a.puerto)), a.abierto)
            anuncios[this] = v
            if (funciona) en { buscan.forEach { (quien, b) -> if (quien !== this) b.first(v) } }
        }
        override fun dejarDeAnunciar() { anuncios.remove(this); en { buscan.values.forEach { it.second(clave) } } }
        override fun buscar(alVer: (Visto) -> Unit, alPerder: (String) -> Unit) {
            buscan[this] = alVer to alPerder
            if (funciona) en { anuncios.forEach { (quien, v) -> if (quien !== this) alVer(v) } }
        }
        override fun dejarDeBuscar() { buscan.remove(this) }
    }

    // Como en Android: los avisos llegan en otro hilo
    private fun en(que: () -> Unit) { Thread(que).apply { isDaemon = true }.start() }
}

class TelefonoDePrueba(
    red: RedDePrueba, val nombre: String, val identidad: Identidad = identidadDePrueba(), var guardado: DatosRed = DatosRed(), otro: Descubridor? = null
) : AutoCloseable {
    val descubridor = red.UnoDeLaRed(nombre)
    @Volatile var puertas = emptyList<InetAddress>()
    @Volatile var conRed = true
    @Volatile var otraRed = emptyList<InetAddress>()
    @Volatile var ratos = 0
    @Volatile var foto = FotoRed()
    // Recibe llamadas, pero no puede hacerlas
    @Volatile var sinSalida = false
    @Volatile var intentosDeSalir = 0
    @Volatile var adelanto = 0L
    @Volatile var cortes = 0
    private val almacen = object : AlmacenRed {
        override fun leer() = DatosRed.de(guardado.aJson().toString())
        override fun guardar(d: DatosRed) { guardado = d }
    }
    private val entorno = object : Entorno {
        override fun nombre() = nombre
        override fun direcciones() = if (conRed) listOf(LOCAL) + otraRed else emptyList()
        override fun puertas() = this@TelefonoDePrueba.puertas
        override fun permitida(a: InetAddress) = a.isLoopbackAddress
        override fun despiertoUnRato(ms: Long) { ratos++ }
        override fun socket(destino: InetAddress) = if (!sinSalida) java.net.Socket() else object : java.net.Socket() {
            override fun connect(d: java.net.SocketAddress?, ms: Int) { intentosDeSalir++; throw java.net.ConnectException("tapado") }
        }
    }
    val nodo = Nodo(identidad, entorno, almacen, otro ?: descubridor, { System.nanoTime() / 1_000_000 + adelanto }) { if (foto.conectados.isNotEmpty() && it.conectados.isEmpty()) cortes++; foto = it }.also { it.empezar() }
    val id get() = identidad.id
    fun conectadoA(t: TelefonoDePrueba) = foto.conectados[t.id]?.quiere?.let { true } == true
    val enReposo get() = foto.enReposo && !descubridor.anunciando && !descubridor.buscando
    // Pasa el rato sin nadie, y se comprueba que descansa
    fun dormir() { adelanto += Nodo.SIN_NADIE_MS + 1_000; esperar("$nombre descansa") { enReposo } }
    override fun close() = nodo.cerrar()
}

fun esperar(que: String, ms: Long = 10_000, condicion: () -> Boolean) {
    val fin = System.nanoTime() + ms * 1_000_000
    while (!condicion()) {
        if (System.nanoTime() > fin) throw AssertionError("No pasó: $que")
        Thread.sleep(10)
    }
}
