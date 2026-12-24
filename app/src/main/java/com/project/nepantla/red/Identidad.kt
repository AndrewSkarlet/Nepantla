package com.project.nepantla.red

import java.net.Socket
import java.security.MessageDigest
import java.security.Principal
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.security.interfaces.ECPublicKey
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509ExtendedTrustManager

// ---------- Quién es cada teléfono ----------
//
// Cada uno tiene una llave que no sale de él (en Android, en Keystore) y su certificado, firmado por él mismo. Su id es la
// huella de la llave pública: no lo da nadie, y no se puede usar el de otro sin tener su llave.
//
// Las conexiones son solo TLS 1.3, y los dos lados enseñan su certificado. Al llamar a un teléfono ya emparejado se exige
// su llave exacta dentro del propio saludo de TLS. A uno desconocido se le deja llegar hasta emparejar y nada más (Nodo).

const val VERSION_TLS = "TLSv1.3"

// Base64 para direcciones web, sin relleno
fun aBase64(d: ByteArray): String = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(d)

fun idDeLlave(llave: PublicKey): String = aBase64(MessageDigest.getInstance("SHA-256").digest(llave.encoded))

class Identidad(val llave: PrivateKey, val certificado: X509Certificate) {
    val id: String = idDeLlave(certificado.publicKey)

    private val gestor = object : X509ExtendedKeyManager() {
        override fun getClientAliases(tipo: String?, emisores: Array<Principal>?) = arrayOf(ALIAS)
        override fun getServerAliases(tipo: String?, emisores: Array<Principal>?) = arrayOf(ALIAS)
        override fun chooseClientAlias(tipos: Array<String>?, emisores: Array<Principal>?, s: Socket?) = ALIAS
        override fun chooseEngineClientAlias(tipos: Array<String>?, emisores: Array<Principal>?, m: SSLEngine?) = ALIAS
        // La llave es EC: con otro tipo no hay nada que ofrecer
        override fun chooseServerAlias(tipo: String?, emisores: Array<Principal>?, s: Socket?) = ALIAS.takeIf { esEc(tipo) }
        override fun chooseEngineServerAlias(tipo: String?, emisores: Array<Principal>?, m: SSLEngine?) = ALIAS.takeIf { esEc(tipo) }
        override fun getCertificateChain(alias: String?) = arrayOf(certificado)
        override fun getPrivateKey(alias: String?) = llave
    }

    // `esperado`: el id que tiene que tener el otro; null = cualquiera (quien llama lo comprueba después)
    fun contexto(esperado: String?): SSLContext =
        SSLContext.getInstance(VERSION_TLS).apply { init(arrayOf(gestor), arrayOf(SoloEsaLlave(esperado)), SecureRandom()) }

    private companion object {
        const val ALIAS = "nepantla"
        fun esEc(tipo: String?) = tipo == null || tipo.startsWith("EC") || tipo == "GENERIC"
    }
}

private class SoloEsaLlave(private val esperado: String?) : X509ExtendedTrustManager() {
    private fun mirar(cadena: Array<X509Certificate>?) {
        val c = cadena?.firstOrNull() ?: throw CertificateException("Sin certificado")
        // Las fechas no se miran: lo que vale es la llave, y un reloj mal puesto no debe separar dos teléfonos
        val llave = c.publicKey as? ECPublicKey ?: throw CertificateException("Llave de otro tipo")
        if (llave.params.order.bitLength() != 256) throw CertificateException("Llave de otro tamaño")
        if (esperado != null && !iguales(idDeLlave(llave), esperado)) throw CertificateException("No es el teléfono emparejado")
    }

    override fun checkClientTrusted(c: Array<X509Certificate>?, t: String?) = mirar(c)
    override fun checkServerTrusted(c: Array<X509Certificate>?, t: String?) = mirar(c)
    override fun checkClientTrusted(c: Array<X509Certificate>?, t: String?, s: Socket?) = mirar(c)
    override fun checkServerTrusted(c: Array<X509Certificate>?, t: String?, s: Socket?) = mirar(c)
    override fun checkClientTrusted(c: Array<X509Certificate>?, t: String?, m: SSLEngine?) = mirar(c)
    override fun checkServerTrusted(c: Array<X509Certificate>?, t: String?, m: SSLEngine?) = mirar(c)
    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}

fun iguales(a: String, b: String): Boolean = MessageDigest.isEqual(a.toByteArray(), b.toByteArray())

// Solo TLS 1.3, y los dos con certificado
fun SSLSocket.exigirTls13(comoServidor: Boolean) {
    enabledProtocols = arrayOf(VERSION_TLS)
    useClientMode = !comoServidor
    if (comoServidor) needClientAuth = true
}

// Tras el saludo: el id del otro, por su certificado
fun SSLSocket.idDelOtro(): String {
    val s = session
    if (s.protocol != VERSION_TLS) throw ErrorDeProtocolo("Conexión sin $VERSION_TLS")
    val c = runCatching { s.peerCertificates }.getOrNull()?.firstOrNull() as? X509Certificate ?: throw ErrorDeProtocolo("Sin certificado")
    return idDeLlave(c.publicKey)
}
