package com.project.nepantla

import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import android.os.Build
import androidx.core.content.pm.PermissionInfoCompat
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate

// ---------- Quién firmó una extensión, y qué permisos pide ----------
//
// Pedido de Andrew, 27 de diciembre de 2026. Ayuda a decidir; no busca virus. Android ya impide actualizar una app con otra firma, pero no
// desinstalarla y poner otra con el mismo nombre de paquete: por eso se guarda la huella que se aceptó.

// `autor` lo escribe quien hizo la llave, así que no prueba nada: lo que no se puede imitar es la huella
class FirmaDeExtension(val huella: String, val autor: String?)

// `pregunta`: Android se lo pide a la persona; si no, lo tiene desde que se instala
class PermisoPedido(val nombre: String, val pregunta: Boolean)

enum class Confianza { NUEVA, ACEPTADA, OTRA_FIRMA }

fun confianzaEn(aceptada: String?, actual: String?): Confianza = when (aceptada) {
    null -> Confianza.NUEVA
    actual -> Confianza.ACEPTADA
    else -> Confianza.OTRA_FIRMA
}

// Sin poder leer alguna de las dos, no
internal fun mismaFirma(una: String?, otra: String?): Boolean = una != null && una == otra

internal fun leerAceptadas(guardadas: Set<String>): Map<String, String> =
    guardadas.filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }

// Bloqueante. null = no se pudo leer
internal fun firmaDe(pm: PackageManager, paquete: String): FirmaDeExtension? = runCatching {
    @Suppress("DEPRECATION")
    val firmas = if (Build.VERSION.SDK_INT >= 28) pm.getPackageInfo(paquete, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo?.apkContentsSigners
    else pm.getPackageInfo(paquete, PackageManager.GET_SIGNATURES).signatures
    val certificados = firmas.orEmpty().map { it.toByteArray() }
    if (certificados.isEmpty()) return null
    // Una app puede llevar varias firmas, y no siempre en el mismo orden
    val huella = certificados.map(::huellaDeFirma).sorted().joinToString("+")
    val sujeto = runCatching {
        (CertificateFactory.getInstance("X.509").generateCertificate(certificados.first().inputStream()) as X509Certificate).subjectX500Principal.name
    }.getOrNull()
    FirmaDeExtension(huella, sujeto?.let(::autorDe))
}.getOrNull()

internal fun huellaDeFirma(certificado: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(certificado).joinToString("") { "%02X".format(it) }

// Lo que cabe leer y comparar de un vistazo: los primeros 10 bytes
internal fun huellaCorta(huella: String): String = huella.take(20).chunked(4).joinToString(" ")

// De «CN=Ana,O=Taller\, S.A.,C=MX», «Ana (Taller, S.A.)». null = la llave no dice nada
internal fun autorDe(sujeto: String): String? {
    fun parte(clave: String) = Regex("""(?:^|,)$clave=((?:\\.|[^,\\])+)""").find(sujeto)?.groupValues?.get(1)?.replace(Regex("""\\(.)"""), "$1")
        ?.let { Extensiones.recortar(it, 60) }?.takeIf { it.isNotEmpty() && !it.equals("Unknown", ignoreCase = true) }
    val nombre = parte("CN")
    val taller = parte("O")
    return when {
        nombre == null -> taller
        taller == null || taller == nombre -> nombre
        else -> "$nombre ($taller)"
    }
}

// Los que Android le puede dar, con el nombre que Android les pone. Bloqueante
internal fun permisosDe(pm: PackageManager, paquete: String): List<PermisoPedido> = runCatching {
    pm.getPackageInfo(paquete, PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty().toSet().mapNotNull { permiso ->
        val info = runCatching { pm.getPermissionInfo(permiso, 0) }.getOrNull() ?: return@mapNotNull null
        // Los que inventa la propia app para ella misma no le dan nada
        if (info.packageName == paquete) return@mapNotNull null
        val especial = PermissionInfoCompat.getProtectionFlags(info) and PermissionInfo.PROTECTION_FLAG_APPOP != 0
        val pregunta = when (PermissionInfoCompat.getProtection(info)) {
            PermissionInfo.PROTECTION_DANGEROUS -> true
            PermissionInfo.PROTECTION_NORMAL -> false
            // Solo para apps del sistema, menos los que se dan en una pantalla aparte de Android, como instalar otras apps
            else -> if (especial) true else return@mapNotNull null
        }
        val nombre = info.loadLabel(pm).toString().takeIf { it != permiso } ?: permiso.substringAfterLast('.').replace('_', ' ').lowercase()
        PermisoPedido(Extensiones.recortar(nombre, 100).replaceFirstChar { it.uppercase() }, pregunta)
    }.distinctBy { it.nombre }.sortedBy { it.nombre }
}.getOrDefault(emptyList())
