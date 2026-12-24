package com.project.nepantla.red

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.text.Normalizer

// ---------- Nada de lo que llega se usa sin mirarlo ----------

const val PUERTO_RED = 47815          // El de siempre, para poder escribir solo la IP; si está ocupado, uno de los siguientes
const val PUERTOS_A_PROBAR = 10
private const val MAXIMO_NOMBRE = 40
private const val MAXIMAS_DIRECCIONES = 8

// Un nombre para mostrar: sin caracteres de control ni de dirección (con ellos un nombre se puede hacer pasar por otro)
fun limpiarNombre(texto: String?, siVacio: String = "Teléfono"): String {
    val sinRaros = Normalizer.normalize(texto.orEmpty().take(MAXIMO_NOMBRE * 4), Normalizer.Form.NFC).map { c ->
        when (Character.getType(c).toByte()) {
            Character.CONTROL, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR -> ' '
            Character.FORMAT, Character.PRIVATE_USE, Character.UNASSIGNED -> null
            else -> c
        }
    }.filterNotNull().joinToString("").trim().replace(Regex("\\s+"), " ")
    val corto = sinRaros.take(MAXIMO_NOMBRE)
    // Sin medio emoji al final
    return (if (corto.lastOrNull()?.isHighSurrogate() == true) corto.dropLast(1) else corto).trim().ifEmpty { siVacio }
}

// SHA-256 de su llave pública, en base64 para direcciones web: 43 letras
private val FORMA_ID = Regex("[A-Za-z0-9_-]{43}")
fun esIdDeTelefono(texto: String?): Boolean = texto != null && FORMA_ID.matches(texto)

fun esPuerto(n: Int): Boolean = n in 1024..65535

// Solo la red de casa: ni internet, ni la red de datos. Así, un error de configuración tampoco abre la app al mundo
fun esDeRedLocal(a: InetAddress): Boolean = when (a) {
    is Inet4Address -> a.isSiteLocalAddress || a.isLinkLocalAddress
    is Inet6Address -> a.isLinkLocalAddress || (a.address[0].toInt() and 0xFE) == 0xFC
    else -> false
}

// Una IP escrita con números, sin preguntar a ningún DNS (un nombre sí preguntaría, y a internet)
private val FORMA_IP4 = Regex("""\d{1,3}(\.\d{1,3}){3}""")
fun ipDeTexto(texto: String): InetAddress? {
    if (!FORMA_IP4.matches(texto)) return null
    val partes = texto.split('.').map { it.toInt() }
    return if (partes.any { it > 255 }) null else InetAddress.getByAddress(ByteArray(4) { partes[it].toByte() })
}

data class Direccion(val ip: InetAddress, val puerto: Int) {
    fun texto(): String = "${ip.hostAddress}:$puerto"
}

// Lo que escribe la persona o llega de otro teléfono: «192.168.1.20» o «192.168.1.20:47816»
fun direccionDeTexto(texto: String?, permitida: (InetAddress) -> Boolean = ::esDeRedLocal): Direccion? {
    val t = texto?.trim()?.takeIf { it.length <= 21 } ?: return null
    val ip = ipDeTexto(t.substringBefore(':'))?.takeIf(permitida) ?: return null
    val puerto = if (':' in t) t.substringAfter(':').takeIf { p -> p.length in 4..5 && p.all { it in '0'..'9' } }?.toInt() ?: return null else PUERTO_RED
    return if (esPuerto(puerto)) Direccion(ip, puerto) else null
}

fun direccionesDeTextos(textos: List<String>, permitida: (InetAddress) -> Boolean = ::esDeRedLocal): List<Direccion> =
    textos.take(MAXIMAS_DIRECCIONES).mapNotNull { direccionDeTexto(it, permitida) }.distinct()

// Las de este teléfono en el Wi-Fi, un cable o su propia zona Wi-Fi; no las de los datos móviles ni las de una VPN
private val NO_LOCALES = listOf("rmnet", "ccmni", "pdp", "ppp", "tun", "tap", "wg", "ipsec", "clat", "v4-", "dummy", "lo")
fun esInterfazLocal(nombre: String): Boolean = NO_LOCALES.none { nombre.lowercase().startsWith(it) }

// Si no dice si está activa, se cuenta: su dirección lo dirá
internal fun esLocalYActiva(i: NetworkInterface) = runCatching { i.isUp && !i.isLoopback }.getOrDefault(true) && esInterfazLocal(i.name)

fun direccionesPropias(): List<InetAddress> = runCatching {
    NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().filter(::esLocalYActiva)
        .flatMap { it.inetAddresses.toList() }.filter { it is Inet4Address && it.isSiteLocalAddress }.distinct()
}.getOrDefault(emptyList())
