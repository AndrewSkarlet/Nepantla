package com.project.nepantla.red

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.Socket
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import javax.security.auth.x500.X500Principal

private const val TAG = "NepantlaRed"

// ---------- La llave de este teléfono ----------
//
// La hace y la guarda Android Keystore: ni la app puede leerla, solo pedirle que firme. Se pierde al desinstalar o al borrar
// los datos; los demás teléfonos verán entonces uno nuevo, y habrá que emparejar otra vez.
object LlaveAndroid {
    private const val ALMACEN = "AndroidKeyStore"
    private const val ALIAS = "nepantla_red"

    fun identidad(): Identidad {
        val almacen = KeyStore.getInstance(ALMACEN).apply { load(null) }
        leer(almacen)?.let { return it }
        // Algo quedó a medias: se hace otra
        if (almacen.containsAlias(ALIAS)) almacen.deleteEntry(ALIAS)
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, ALMACEN).apply {
            initialize(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
                    .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                    // NONE: en TLS, el resumen ya viene hecho
                    .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256)
                    .setCertificateSubject(X500Principal("CN=Nepantla")) // Sin nada de la persona ni del teléfono
                    .build()
            )
        }.generateKeyPair()
        return leer(almacen) ?: error("Android no guardó la llave")
    }

    private fun leer(a: KeyStore): Identidad? = runCatching {
        val llave = a.getKey(ALIAS, null) as? PrivateKey ?: return null
        Identidad(llave, a.getCertificate(ALIAS) as X509Certificate)
    }.getOrNull()
}

class AlmacenRedAndroid(context: Context) : AlmacenRed {
    private val prefs = context.getSharedPreferences("nepantla_red", Context.MODE_PRIVATE) // Fuera de las copias de seguridad
    private var ultimo: String? = null
    override fun leer(): DatosRed = DatosRed.de(prefs.getString("datos", null))
    override fun guardar(d: DatosRed) {
        val t = d.aJson().toString()
        if (t != ultimo) prefs.edit().putString("datos", t).apply()
        ultimo = t
    }
}

// El tope de la caché de canciones
const val CACHE_PREDETERMINADA = 2L * 1024 * 1024 * 1024
class AjustesRed(context: Context) {
    private val prefs = context.getSharedPreferences("nepantla_red", Context.MODE_PRIVATE)
    var cache: Long
        get() = prefs.getLong("cache", CACHE_PREDETERMINADA)
        set(v) = prefs.edit().putLong("cache", v.coerceAtLeast(0)).apply()
    // «Preferir siempre la mejor disponible»
    var preferirMejor: Boolean
        get() = prefs.getBoolean("preferir_mejor", false)
        set(v) = prefs.edit().putBoolean("preferir_mejor", v).apply()
}

// ---------- La red de este teléfono ----------

class EntornoAndroid(private val app: Context) : Entorno {
    private val conectividad = app.getSystemService(ConnectivityManager::class.java)
    @Volatile private var wifi: Network? = null
    @Volatile private var direcciones: List<InetAddress> = emptyList()
    @Volatile private var leidas = 0L
    private var vigia: ConnectivityManager.NetworkCallback? = null

    override fun nombre(): String =
        runCatching { Settings.Global.getString(app.contentResolver, Settings.Global.DEVICE_NAME) }.getOrNull()?.takeIf { it.isNotBlank() } ?: Build.MODEL

    // Preguntar cuesta unos milisegundos y se pregunta a menudo. Si este teléfono es la zona Wi-Fi, Android no avisa de los cambios
    override fun direcciones(): List<InetAddress> {
        val ahora = SystemClock.elapsedRealtime()
        if (leidas == 0L || ahora - leidas > 5_000) { direcciones = direccionesPropias(); leidas = ahora }
        return direcciones
    }

    // Con una VPN, o si el Wi-Fi no tiene internet, Android lo mandaría por otra red y el otro teléfono no estaría ahí. Pero solo
    // si está en ese Wi-Fi: el AP de este teléfono es otra red, y a esa se llega sin elegir ninguna
    private fun redDe(destino: InetAddress): Network? = wifi?.takeIf { w ->
        runCatching { conectividad?.getLinkProperties(w)?.routes?.any { !it.isDefaultRoute && it.matches(destino) } }.getOrNull() == true
    }
    override fun socket(destino: InetAddress): Socket = Socket().also { s -> redDe(destino)?.let { runCatching { it.bindSocket(s) } } }
    override fun datagrama(destino: InetAddress): DatagramSocket = DatagramSocket().also { s -> redDe(destino)?.let { runCatching { it.bindSocket(s) } } }

    override fun puertas(): List<InetAddress> = runCatching {
        val p = wifi?.let { conectividad?.getLinkProperties(it) } ?: return emptyList()
        (p.routes.filter { it.isDefaultRoute }.map { it.gateway } + (if (Build.VERSION.SDK_INT >= 30) p.dhcpServerAddress else null))
            .filterIsInstance<java.net.Inet4Address>().filter { !it.isAnyLocalAddress }.distinct()
    }.getOrDefault(emptyList())

    // Muchos teléfonos tiran lo que se manda «para todos» si nadie lo pide
    private val paraTodos = app.applicationContext.getSystemService(android.net.wifi.WifiManager::class.java)
        ?.createMulticastLock("Nepantla:red")?.apply { setReferenceCounted(false) }
    fun oirParaTodos(si: Boolean) { runCatching { if (si) paraTodos?.acquire() else if (paraTodos?.isHeld == true) paraTodos.release() } }

    private val rato = app.getSystemService(android.os.PowerManager::class.java)
        ?.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "Nepantla:red-rato")?.apply { setReferenceCounted(false) }
    override fun despiertoUnRato(ms: Long) { runCatching { rato?.acquire(ms) } }

    @Synchronized fun vigilar(si: Boolean, alCambiar: () -> Unit) {
        val c = conectividad ?: return
        if (si == (vigia != null)) return
        if (!si) { vigia?.let { v -> runCatching { c.unregisterNetworkCallback(v) } }; vigia = null; wifi = null; return }
        val v = object : ConnectivityManager.NetworkCallback() {
            private var antes: Set<InetAddress>? = null
            private fun mirar() {
                leidas = 0
                // Android avisa por muchas cosas; aquí solo importa si cambió la dirección
                val ahora = direcciones().toSet()
                if (antes != null && ahora != antes) alCambiar()
                antes = ahora
            }
            override fun onAvailable(n: Network) { wifi = n; mirar() }
            override fun onLost(n: Network) { if (wifi == n) wifi = null; mirar() }
            override fun onLinkPropertiesChanged(n: Network, p: LinkProperties) = mirar()
        }
        val pedido = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build() // Un Wi-Fi sin internet también vale
        runCatching { c.registerNetworkCallback(pedido, v); vigia = v }.onFailure { Log.w(TAG, "Sin avisos de la red", it) }
    }
}

// ---------- mDNS ----------
//
// Todo en el hilo principal: son órdenes cortas a un servicio de Android, que contesta después.
@SuppressLint("MissingPermission") // El permiso se comprueba antes de crear el Nodo; si se quita, NSD contesta con un error
class DescubridorNsd(app: Context) : Descubridor {
    private val nsd = app.getSystemService(NsdManager::class.java)
    private val hilo = Handler(Looper.getMainLooper())

    // ----- Anunciar -----
    private var deseado: Anuncio? = null
    private var puesto: Anuncio? = null
    private var registro: NsdManager.RegistrationListener? = null
    private var ocupado = false
    private var vez = 0

    override fun anunciar(a: Anuncio) { hilo.post { deseado = a; ponerAnuncio() } }
    override fun dejarDeAnunciar() { hilo.post { deseado = null; ponerAnuncio() } }

    // Quitar y poner tardan y no se pueden mezclar: se hace uno, y al terminar se mira qué falta
    private fun ponerAnuncio() {
        if (ocupado) return
        val r = registro
        val a = deseado
        if (r != null && puesto != a) { ocupado = true; intentar { nsd?.unregisterService(r) }; return }
        if (r != null || a == null) return
        val oyente = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(i: NsdServiceInfo) = listo { registro = this; puesto = a }
            override fun onServiceUnregistered(i: NsdServiceInfo) = listo { registro = null }
            override fun onUnregistrationFailed(i: NsdServiceInfo, e: Int) = listo { registro = null }
            override fun onRegistrationFailed(i: NsdServiceInfo, e: Int) {
                Log.w(TAG, "No se pudo anunciar: $e")
                hilo.post { ocupado = false }
                hilo.postDelayed(::ponerAnuncio, 30_000)
            }
            private fun listo(que: () -> Unit) { hilo.post { que(); ocupado = false; ponerAnuncio() } }
        }
        ocupado = true
        intentar {
            nsd?.registerService(NsdServiceInfo().apply {
                // Otro nombre cada vez: si se repite, algunos teléfonos siguen mostrando los datos de antes
                serviceName = "Nepantla-${a.id.take(6)}-${vez++}"
                serviceType = SERVICIO
                port = a.puerto
                setAttribute("v", VERSION_PROTOCOLO.toString()); setAttribute("id", a.id); setAttribute("n", a.nombre); setAttribute("e", if (a.abierto) "1" else "0")
            }, NsdManager.PROTOCOL_DNS_SD, oyente)
        }
    }

    private fun intentar(que: () -> Unit) {
        runCatching(que).onFailure { Log.w(TAG, "mDNS", it); ocupado = false }
    }

    // ----- Buscar -----
    private var busqueda: Busqueda? = null

    override fun buscar(alVer: (Visto) -> Unit, alPerder: (String) -> Unit) {
        hilo.post {
            busqueda?.parar()
            busqueda = Busqueda(alVer, alPerder).also { b -> runCatching { nsd?.discoverServices(SERVICIO, NsdManager.PROTOCOL_DNS_SD, b) }.onFailure { Log.w(TAG, "No se pudo buscar", it) } }
        }
    }

    override fun dejarDeBuscar() { hilo.post { busqueda?.parar(); busqueda = null } }

    private inner class Busqueda(val alVer: (Visto) -> Unit, val alPerder: (String) -> Unit) : NsdManager.DiscoveryListener {
        private val porResolver = ArrayDeque<NsdServiceInfo>()
        private var resolviendo: Any? = null
        private var parada = false

        fun parar() { parada = true; runCatching { nsd?.stopServiceDiscovery(this) } }

        override fun onDiscoveryStarted(t: String) = Unit
        override fun onDiscoveryStopped(t: String) = Unit
        override fun onStartDiscoveryFailed(t: String, e: Int) { Log.w(TAG, "No se pudo buscar: $e") }
        override fun onStopDiscoveryFailed(t: String, e: Int) = Unit
        override fun onServiceFound(i: NsdServiceInfo) { hilo.post { if (!parada && porResolver.size < 50) { porResolver += i; siguiente() } } }
        override fun onServiceLost(i: NsdServiceInfo) { hilo.post { porResolver.removeAll { it.serviceName == i.serviceName }; if (!parada) alPerder(i.serviceName) } }

        // Hasta Android 13 solo se puede preguntar por uno a la vez, y a veces no contesta nunca
        private fun siguiente() {
            if (parada || resolviendo != null) return
            val i = porResolver.removeFirstOrNull() ?: return
            val turno = Any().also { resolviendo = it }
            fun sigue(r: NsdServiceInfo?) = hilo.post {
                if (resolviendo === turno) { resolviendo = null; r?.let(::visto)?.takeIf { !parada }?.let(alVer); siguiente() }
            }
            hilo.postDelayed({ if (resolviendo === turno) { resolviendo = null; siguiente() } }, 10_000)
            @Suppress("DEPRECATION")
            runCatching {
                nsd?.resolveService(i, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(i: NsdServiceInfo, e: Int) { sigue(null) }
                    override fun onServiceResolved(r: NsdServiceInfo) { sigue(r) }
                })
            }.onFailure { sigue(null) }
        }
    }

    // Lo que llega se limpia en Nodo.visto
    @Suppress("DEPRECATION")
    private fun visto(i: NsdServiceInfo): Visto? {
        fun dato(k: String) = i.attributes[k]?.let { String(it, Charsets.UTF_8) }
        if (dato("v") != VERSION_PROTOCOLO.toString()) return null
        val ips = if (Build.VERSION.SDK_INT >= 34) i.hostAddresses else listOfNotNull(i.host)
        return Visto(i.serviceName, dato("id"), dato("n").orEmpty(), ips.filterIsInstance<java.net.Inet4Address>().map { Direccion(it, i.port) }, dato("e") == "1")
    }

    private companion object { const val SERVICIO = "_nepantla._tcp" }
}
