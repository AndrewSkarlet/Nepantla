package com.project.nepantla.sonda.acceso

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.ParcelFileDescriptor
import com.project.nepantla.sonda.BuildConfig
import rikka.shizuku.Shizuku
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Estado de Shizuku en el teléfono. */
enum class EstadoShizuku(val texto: String) {
    NO_INSTALADO("No instalado"),
    DETENIDO("Instalado, pero no está corriendo"),
    VERSION_ANTIGUA("Versión demasiado antigua (se necesita la 11 o más nueva)"),
    SIN_PERMISO("Corriendo, sin permiso para la Sonda"),
    DENEGADO("Permiso denegado"),
    CONECTANDO("Conectando con el servicio…"),
    LISTO("Listo"),
    ERROR("Error al conectar"),
}

/**
 * Nivel 2: Shizuku. Comprueba si está instalado y corriendo, pide el permiso y conecta el
 * [ServicioShell] (UserService) para correr comandos como shell.
 */
class AccesoShizuku(private val alCambiar: () -> Unit) : EjecutorShell {
    override val nivel = NivelAcceso.SHIZUKU

    @Volatile var estado = EstadoShizuku.NO_INSTALADO
        private set
    @Volatile var uid: Int = -1
        private set
    @Volatile var detalleError: String? = null
        private set
    @Volatile private var servicio: IServicioShell? = null
    private var conectadoLatch = CountDownLatch(1)

    private val argumentos by lazy {
        Shizuku.UserServiceArgs(ComponentName(BuildConfig.APPLICATION_ID, ServicioShell::class.java.name))
            .daemon(false)
            .processNameSuffix("shell")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)
    }

    private val conexion = object : ServiceConnection {
        override fun onServiceConnected(nombre: ComponentName?, binder: IBinder?) {
            if (binder != null && binder.pingBinder()) {
                servicio = IServicioShell.Stub.asInterface(binder)
                estado = EstadoShizuku.LISTO
            } else {
                estado = EstadoShizuku.ERROR
                detalleError = "El servicio no respondió"
            }
            conectadoLatch.countDown()
            alCambiar()
        }

        override fun onServiceDisconnected(nombre: ComponentName?) {
            servicio = null
            if (estado == EstadoShizuku.LISTO) estado = EstadoShizuku.SIN_PERMISO
            alCambiar()
        }
    }

    private val alRecibirBinder = Shizuku.OnBinderReceivedListener { revisar(contextoGuardado ?: return@OnBinderReceivedListener) }
    private val alMorirBinder = Shizuku.OnBinderDeadListener {
        servicio = null
        estado = EstadoShizuku.DETENIDO
        alCambiar()
    }
    private val alResponderPermiso = Shizuku.OnRequestPermissionResultListener { codigo, resultado ->
        if (codigo != CODIGO_PERMISO) return@OnRequestPermissionResultListener
        if (resultado == PackageManager.PERMISSION_GRANTED) conectar()
        else {
            estado = EstadoShizuku.DENEGADO
            alCambiar()
        }
    }
    private var contextoGuardado: Context? = null

    fun iniciar(contexto: Context) {
        contextoGuardado = contexto.applicationContext
        Shizuku.addBinderReceivedListenerSticky(alRecibirBinder)
        Shizuku.addBinderDeadListener(alMorirBinder)
        Shizuku.addRequestPermissionResultListener(alResponderPermiso)
        revisar(contexto)
    }

    /** Vuelve a leer el estado y conecta el servicio si ya hay permiso. */
    fun revisar(contexto: Context) {
        estado = when {
            !instalado(contexto) && !pingSeguro() -> EstadoShizuku.NO_INSTALADO
            !pingSeguro() -> EstadoShizuku.DETENIDO
            Shizuku.isPreV11() || Shizuku.getVersion() < 11 -> EstadoShizuku.VERSION_ANTIGUA
            Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED ->
                if (estado == EstadoShizuku.DENEGADO) EstadoShizuku.DENEGADO else EstadoShizuku.SIN_PERMISO
            servicio != null -> EstadoShizuku.LISTO
            else -> EstadoShizuku.CONECTANDO
        }
        if (estado == EstadoShizuku.CONECTANDO) conectar() else alCambiar()
    }

    /** Pide el permiso de Shizuku (o conecta si ya lo tiene). */
    fun pedirPermiso() {
        if (!pingSeguro()) return
        if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) conectar()
        else Shizuku.requestPermission(CODIGO_PERMISO)
    }

    private fun conectar() {
        runCatching {
            uid = Shizuku.getUid()
            estado = EstadoShizuku.CONECTANDO
            conectadoLatch = CountDownLatch(1)
            alCambiar()
            Shizuku.bindUserService(argumentos, conexion)
        }.onFailure {
            estado = EstadoShizuku.ERROR
            detalleError = it.message
            alCambiar()
        }
    }

    /** Espera a que el servicio esté conectado (hasta [topeMs]). */
    fun esperarServicio(topeMs: Long): Boolean =
        servicio != null || conectadoLatch.await(topeMs, TimeUnit.MILLISECONDS) && servicio != null

    override fun ejecutar(comando: String, topeMs: Long): ResultadoComando {
        val inicio = System.nanoTime()
        val s = servicio ?: return ResultadoComando("", 0, false, "Servicio de Shizuku no conectado")
        return try {
            val tubo = s.ejecutar(comando)
            val (texto, completo) = ParcelFileDescriptor.AutoCloseInputStream(tubo).use { leerConTope(it, topeMs) }
            ResultadoComando(texto, (System.nanoTime() - inicio) / 1_000_000, completo)
        } catch (e: Exception) {
            ResultadoComando("", (System.nanoTime() - inicio) / 1_000_000, false, e.toString())
        }
    }

    fun cerrar() {
        runCatching { Shizuku.unbindUserService(argumentos, conexion, true) }
        Shizuku.removeBinderReceivedListener(alRecibirBinder)
        Shizuku.removeBinderDeadListener(alMorirBinder)
        Shizuku.removeRequestPermissionResultListener(alResponderPermiso)
    }

    private fun pingSeguro(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    private fun instalado(contexto: Context): Boolean = runCatching {
        contexto.packageManager.getPackageInfo(PAQUETE_SHIZUKU, 0); true
    }.getOrDefault(false)

    companion object {
        const val PAQUETE_SHIZUKU = "moe.shizuku.privileged.api"
        private const val CODIGO_PERMISO = 4807
    }
}
