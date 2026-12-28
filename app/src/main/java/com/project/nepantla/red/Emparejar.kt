package com.project.nepantla.red

import org.bouncycastle.crypto.CryptoException
import org.bouncycastle.crypto.agreement.jpake.JPAKEParticipant
import org.bouncycastle.crypto.agreement.jpake.JPAKEPrimeOrderGroups
import org.bouncycastle.crypto.agreement.jpake.JPAKERound1Payload
import org.bouncycastle.crypto.agreement.jpake.JPAKERound2Payload
import org.bouncycastle.crypto.agreement.jpake.JPAKERound3Payload
import org.bouncycastle.crypto.digests.SHA256Digest
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigInteger
import java.security.SecureRandom

// ---------- Emparejar con un código corto ----------
//
// Seis dígitos son un millón de posibilidades: si se mandara el código, o algo calculado con él, quien esté en la red
// podría probarlos todos en un segundo. J-PAKE (RFC 8236, el de Bouncy Castle) deja comprobar que los dos saben lo mismo
// sin dar nada con qué probar: cada intento cuesta una conexión y permite un solo código, y los intentos están contados.
//
// Los nombres de los dos participantes son las huellas de sus llaves, tomadas del saludo de TLS. Si alguien se pone en
// medio, las llaves que ve cada lado son otras y la cuenta no cuadra aunque el código sea el bueno.

private val GRUPO = JPAKEPrimeOrderGroups.NIST_3072
private const val DIGITOS_HEX = 768 // 3072 bits

class CodigoIncorrecto : Exception("El código no coincide")

// Un lado del intercambio. Sirve para una sola vez
class IntercambioJpake(private val yo: String, private val otro: String, secreto: String) {
    private val p = JPAKEParticipant(yo, secreto.toCharArray(), GRUPO, SHA256Digest(), SecureRandom())
    private var clave: BigInteger? = null
    private var mia3: BigInteger? = null

    fun ronda1(): JSONObject = p.createRound1PayloadToSend().let {
        JSONObject().put("gx1", hex(it.gx1)).put("gx2", hex(it.gx2)).put("p1", prueba(it.knowledgeProofForX1)).put("p2", prueba(it.knowledgeProofForX2))
    }

    fun recibir1(j: JSONObject) = comprobar {
        p.validateRound1PayloadReceived(JPAKERound1Payload(otro, numero(j, "gx1"), numero(j, "gx2"), prueba(j, "p1"), prueba(j, "p2")))
    }

    fun ronda2(): JSONObject = p.createRound2PayloadToSend().let { JSONObject().put("a", hex(it.a)).put("p", prueba(it.knowledgeProofForX2s)) }

    fun recibir2(j: JSONObject) = comprobar {
        p.validateRound2PayloadReceived(JPAKERound2Payload(otro, numero(j, "a"), prueba(j, "p")))
        clave = p.calculateKeyingMaterial()
        // La librería pide hacerla antes de comprobar la del otro. Quién la manda primero lo decide Nodo
        mia3 = p.createRound3PayloadToSend(clave!!).macTag
    }

    fun ronda3(): JSONObject = JSONObject().put("m", comprobante(mia3!!))

    // Aquí se sabe si el código era el mismo
    fun recibir3(j: JSONObject) = comprobar { p.validateRound3PayloadReceived(JPAKERound3Payload(otro, comprobante(j.opt("m") as? String)), clave!!) }

    private fun comprobar(que: () -> Unit) = try { que() } catch (e: CryptoException) { throw CodigoIncorrecto() }

    private companion object {
        fun hex(n: BigInteger): String = n.toString(16)
        // Es un HMAC-SHA256: sus 32 bytes tal cual. Bouncy Castle lo da como número con signo
        fun comprobante(n: BigInteger): String = (n and MASCARA).toString(16).padStart(64, '0')
        fun comprobante(t: String?): BigInteger =
            if (t?.length == 64) numero(t).let { if (it.testBit(255)) it - MASCARA - BigInteger.ONE else it } else throw ErrorDeProtocolo("Comprobante mal escrito")
        val MASCARA: BigInteger = BigInteger.ONE.shiftLeft(256) - BigInteger.ONE
        fun numero(t: String?): BigInteger =
            if (t != null && t.length in 1..DIGITOS_HEX && t.all { it in '0'..'9' || it in 'a'..'f' }) BigInteger(t, 16) else throw ErrorDeProtocolo("Número mal escrito")
        fun numero(j: JSONObject, clave: String) = numero(j.opt(clave) as? String)
        fun prueba(p: Array<BigInteger>): JSONArray = JSONArray().put(hex(p[0])).put(hex(p[1]))
        fun prueba(j: JSONObject, clave: String): Array<BigInteger> {
            val a = j.optJSONArray(clave)?.takeIf { it.length() == 2 } ?: throw ErrorDeProtocolo("Falta una prueba")
            return arrayOf(numero(a.opt(0) as? String), numero(a.opt(1) as? String))
        }
    }
}

// ---------- El código que se muestra ----------

enum class Permiso(val clave: String) {
    BIBLIOTECA("biblioteca"), CONTROL("control"),
    // Invitado a una fiesta: pide canciones y ve la fila, y nada más (Fiesta.kt). Se acaba con ella
    FIESTA("fiesta");

    companion object { fun de(clave: String?): Permiso? = entries.firstOrNull { it.clave == clave } }
}

enum class Metodo(val clave: String) {
    CODIGO("codigo"), QR("qr");

    companion object { fun de(clave: String?): Metodo? = entries.firstOrNull { it.clave == clave } }
}

// Los seis dígitos para escribir y el secreto largo que va en el QR. Se cambian juntos
class CodigoEmparejar(azar: SecureRandom = SecureRandom()) {
    val digitos: String = azar.nextInt(1_000_000).toString().padStart(6, '0')
    val secretoQr: String = aBase64(ByteArray(16).also(azar::nextBytes))
    fun secreto(m: Metodo) = if (m == Metodo.QR) secretoQr else digitos
}

// Cuenta los intentos que fallan, de quien sean: cambiar de teléfono (o de llave) no da intentos nuevos. A los 5 hay que
// esperar un minuto, y cada fallo más dobla la espera, hasta una hora. Así, con un código distinto en cada intento, probar
// a ciegas tiene una posibilidad en un millón cada vez y no pasa de unas decenas al día
class LimiteDeIntentos(private val reloj: () -> Long) {
    private var fallos = 0
    private var hasta = 0L
    private var ultimo = 0L

    @Synchronized fun esperaMs(): Long = (hasta - reloj()).coerceAtLeast(0)

    @Synchronized fun fallo() {
        val ahora = reloj()
        // Un día sin fallos: se empieza de nuevo
        if (ahora - ultimo > 24 * 3_600_000L) fallos = 0
        ultimo = ahora
        fallos++
        if (fallos >= LIBRES) hasta = ahora + (60_000L shl (fallos - LIBRES).coerceAtMost(6)).coerceAtMost(3_600_000L)
    }

    @Synchronized fun acierto() { fallos = 0; hasta = 0 }

    companion object { const val LIBRES = 5 }
}
