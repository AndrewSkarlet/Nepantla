package com.project.nepantla.red

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.project.nepantla.Cancion
import com.project.nepantla.ConexionTelefonos
import com.project.nepantla.EstadoTelefonos
import com.project.nepantla.SinBiblioteca
import com.project.nepantla.Telefono
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.Executors

private const val TAG = "NepantlaRed"

// ---------- La conexión de verdad detrás de la pantalla «Conectar teléfonos» ----------
//
// Traduce entre la interfaz (ConexionTelefonos) y Nodo, y se ocupa de lo de Android: el permiso, el servicio y los avisos.
// La llave y el Nodo se crean la primera vez que hacen falta: si nunca se usa, no se hace nada.
class ConexionRed(private val app: Context) : ConexionTelefonos {
    private val _estado = MutableStateFlow(EstadoTelefonos(disponible = true))
    override val estado: StateFlow<EstadoTelefonos> = _estado

    private val principal = Handler(Looper.getMainLooper())
    // Las órdenes, de una en una y fuera del hilo principal (Keystore tarda)
    private val orden = Executors.newSingleThreadExecutor { Thread(it, "nepantla-red-orden") }
    private val emparejar = Executors.newSingleThreadExecutor { Thread(it, "nepantla-red-emparejar") }
    private val almacen = AlmacenRedAndroid(app)
    private val entorno = EntornoAndroid(app)
    private var nodo: Nodo? = null
    private val temporales = TemporalesRed(app) { l -> _estado.update { it.copy(temporales = l) } }
    internal val biblioteca = BibliotecaRemota(app, temporales, ::avisar) { origenes, sincronizacion, disponibles -> _estado.update { it.copy(origenes = origenes, sincronizacion = sincronizacion, disponibles = disponibles) } }
    private val control = ControlRemoto(app, biblioteca, temporales, ::avisar) { l -> _estado.update { it.copy(prestadas = l) } }
    internal val envios = EnviosRed(app, biblioteca, temporales, ::avisar) { l -> _estado.update { it.copy(envios = l) }; principal.post { ServicioRed.actualizar() } }
    override val fiesta: FiestaRed = FiestaRed(app, biblioteca, temporales, ::avisar, ::hacer, { que -> conPermiso { pedirNotificaciones(); que() } },
        { t, codigo -> conectar(t, Permiso.FIESTA, codigo) }, { d, codigo -> conectarEn(d, Permiso.FIESTA, codigo) })
    @Volatile private var foto = FotoRed()
    @Volatile private var mirando = false
    private var servicioPuesto = false

    // ---------- Permiso ----------

    private var pedir: ((Array<String>) -> Unit)? = null
    private var alTenerlo: (() -> Unit)? = null
    private var yaPreguntado = false

    // Desde Android 17, sin él no hay red local. Antes viene con el de internet
    private fun tienePermiso() = Build.VERSION.SDK_INT < 37 || tiene(Manifest.permission.ACCESS_LOCAL_NETWORK)
    private fun tiene(p: String) = ContextCompat.checkSelfPermission(app, p) == PackageManager.PERMISSION_GRANTED

    private fun pedirPermisos() {
        val faltan = buildList {
            if (!tienePermiso()) add(Manifest.permission.ACCESS_LOCAL_NETWORK)
            // Solo para ver la notificación: sin él todo funciona igual
            if (Build.VERSION.SDK_INT >= 33 && !tiene(Manifest.permission.POST_NOTIFICATIONS)) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (faltan.isNotEmpty()) pedir?.invoke(faltan.toTypedArray())
    }

    // En el hilo principal
    internal fun alAbrir(pedir: (Array<String>) -> Unit) {
        this.pedir = pedir
        orden.execute {
            if (nodo == null && tienePermiso() && almacen.leer().activo) return@execute conNodo { }
            // Pudo descansar mientras no se veía
            nodo?.let { runCatching { it.despertar() } }
            principal.post {
                ponerServicio(foto)
                // También si ya estaba: empezado desde el fondo no puede cambiar el volumen (Android 17). Con la app a la vista recupera ese permiso
                if (this.pedir != null && debeSeguir(foto)) ServicioRed.empezar(app)
            }
        }
    }

    internal fun alCerrar() { pedir = null }

    internal fun alResponderPermiso() {
        val pendiente = alTenerlo
        alTenerlo = null
        if (tienePermiso()) { if (mirando) hacer { it.mirar(mirando) }; pendiente?.invoke() }
        else avisar("Sin el permiso de dispositivos cercanos, Nepantla no puede encontrar el otro teléfono. Puedes darlo en los ajustes de Android.")
    }

    // ---------- El Nodo ----------

    private fun conNodo(que: (Nodo) -> Unit) {
        val n = nodo ?: runCatching {
            Nodo(LlaveAndroid.identidad(), entorno, almacen, VariosDescubridores(DescubridorNsd(app), Eco(entorno)), SystemClock::elapsedRealtime, ::cambio).also {
                it.alPedir = ::atender
                it.alAvisar = { id, que, d -> if (que.startsWith("control.")) control.recibir(id, que, d) else if (que.startsWith("biblioteca.")) biblioteca.recibir(id, que) else if (que.startsWith("envio.")) envios.recibir(id, que, d) else if (que.startsWith("fiesta.")) fiesta.recibir(id, que, d) }
                it.alPedirArchivo = biblioteca::abrirParaMandar
                temporales.conectar(it)
                control.conectar(it)
                biblioteca.conectar(it)
                envios.conectar(it)
                fiesta.conectar(it)
                nodo = it
                it.empezar()
            }
        }.onFailure { Log.e(TAG, "Sin llave o sin red", it); avisar("Este teléfono no pudo preparar la conexión segura.") }.getOrNull()
        n?.let { runCatching { que(it) }.onFailure { e -> Log.w(TAG, "Orden sin hacer", e) } }
    }

    private fun hacer(que: (Nodo) -> Unit) { orden.execute { conNodo(que) } }

    // Lo que pide la persona: si falta el permiso, se pide y se hace al tenerlo
    private fun conPermiso(que: () -> Unit) {
        if (Build.VERSION.SDK_INT < 29) return avisar("Conectar teléfonos necesita Android 10 o posterior.") // TLS 1.3
        if (tienePermiso()) return que()
        alTenerlo = que
        pedirPermisos()
    }

    // Un pedido de otro teléfono: lo que puede pedir depende de lo que se le deja en este momento
    private fun atender(id: String, permisos: Set<Permiso>, que: String, d: org.json.JSONObject): org.json.JSONObject = when {
        que.startsWith("control.") -> if (Permiso.CONTROL in permisos) control.atender(id, que, d) else throw ErrorRemoto("SIN_PERMISO")
        que.startsWith("fiesta.") -> if (Permiso.FIESTA in permisos) fiesta.atender(id, que, d) else throw ErrorRemoto("SIN_PERMISO")
        que == "biblioteca.portada" && Permiso.BIBLIOTECA !in permisos -> biblioteca.portadaPrestada(id, d)
        que.startsWith("biblioteca.") -> if (Permiso.BIBLIOTECA in permisos) biblioteca.atender(id, que, d) else throw ErrorRemoto("SIN_PERMISO")
        // Cada una mira su permiso: «lista» lo pide quien baja, y «toma» lo dice quien envía
        que.startsWith("envio.") -> envios.atender(id, permisos, que, d)
        else -> throw ErrorRemoto("DESCONOCIDO")
    }

    private fun cambio(f: FotoRed) {
        foto = f
        control.alCambiar(f)
        biblioteca.alCambiar(f)
        envios.alCambiar(f)
        temporales.alCambiar(f)
        fiesta.alCambiar(f)
        _estado.update { estadoDe(f, it) }
        principal.post { ponerServicio(f) }
        entorno.oirParaTodos(f.escuchando && !f.enReposo)
        entorno.vigilar(f.escuchando || mirando) { hacer { it.cambioLaRed() } }
    }

    // Con la app a la vista o a punto: Android no deja empezarlo desde el fondo
    private fun ponerServicio(f: FotoRed) {
        val debe = debeSeguir(f)
        if (debe) { if (!servicioPuesto || pedir != null && !ServicioRed.vivo) ServicioRed.empezar(app) else ServicioRed.actualizar() }
        else if (servicioPuesto) ServicioRed.detener()
        servicioPuesto = debe
    }

    private fun debeSeguir(f: FotoRed) = f.datos.activo && f.escuchando
    internal val debeSeguir: Boolean get() = debeSeguir(foto)
    internal val enReposo: Boolean get() = foto.enReposo
    internal val textoNotificacion: String
        get() = envios.texto ?: textoDeLaFiesta() ?: foto.conectados.values.map { it.nombre }.ifEmpty { null }?.joinToString(prefix = "Conectado con ") ?: if (foto.enReposo) "En reposo: se conecta si el otro abre Nepantla" else "Esperando al otro teléfono"

    private fun textoDeLaFiesta(): String? {
        val f = foto.datos
        if (f.fiesta) return "Tu fiesta está abierta"
        return f.emparejados.firstOrNull { Permiso.FIESTA in it.quiero }?.let { "En la fiesta de ${it.nombre}" }
    }

    // ---------- Lo que pide la interfaz ----------

    override fun mirar(si: Boolean) {
        mirando = si
        if (si) orden.execute { medirCache() }
        if (Build.VERSION.SDK_INT < 29) return
        if (si && !tienePermiso()) {
            // Una vez al entrar; después, solo al tocar algo
            if (!yaPreguntado) { yaPreguntado = true; pedirPermisos() }
            return
        }
        hacer { it.mirar(mirando) }
    }

    override fun compartir(si: Boolean) = if (si) conPermiso { pedirNotificaciones(); hacer { it.compartir(true) } } else hacer { it.compartir(false) }
    override fun permitirControl(si: Boolean) = if (si) conPermiso { pedirNotificaciones(); hacer { it.dejarControlar(true) } } else hacer { it.dejarControlar(false) }
    private fun pedirNotificaciones() { if (Build.VERSION.SDK_INT >= 33 && !tiene(Manifest.permission.POST_NOTIFICATIONS) && !yaPreguntado) { yaPreguntado = true; pedirPermisos() } }

    override fun encender(si: Boolean) = if (si) conPermiso { hacer { it.encender(true) } } else hacer { it.encender(false) }
    override fun fijarSoloCompartir(si: Boolean) = hacer { it.soloCompartir(si) }
    override fun quitarInvitado(telefono: Telefono) = hacer { it.quitar(telefono.id, Permiso.BIBLIOTECA) }
    override fun dejarDeEscuchar() = hacer { it.dejar(Permiso.BIBLIOTECA) }
    override fun dejarDeControlar() = hacer { it.dejar(Permiso.CONTROL) }
    override fun olvidar(telefono: Telefono) = hacer { it.olvidar(telefono.id) }
    override fun enviarAqui() { control.traerAqui() }

    override fun escucharDe(telefono: Telefono?, codigo: String) = conectar(telefono, Permiso.BIBLIOTECA, codigo)
    override fun controlar(telefono: Telefono?, codigo: String) = conectar(telefono, Permiso.CONTROL, codigo)

    override fun volverAEscuchar(telefono: Telefono) = volver(telefono, Permiso.BIBLIOTECA)
    override fun volverAControlar(telefono: Telefono) = volver(telefono, Permiso.CONTROL)
    private fun volver(t: Telefono, p: Permiso) = conPermiso { hacer { if (!it.retomar(t.id, p)) avisar("${t.nombre} ya no lo permite: hace falta el código.") } }

    private fun conectar(telefono: Telefono?, permiso: Permiso, codigo: String) = conPermiso {
        hacer { n ->
            // Uno ya emparejado que me dejaba: vuelve sin código, porque su llave ya se conoce
            val conocido = foto.cercanos.firstOrNull { it.clave == telefono?.id }?.id
            if (conocido == null || !n.retomar(conocido, permiso)) emparejar(n, telefono?.let { Destino.Cercano(it.id) } ?: Destino.Cualquiera, permiso, codigo)
        }
    }

    override fun escucharEn(direccion: String, codigo: String) = conectarEn(direccion, Permiso.BIBLIOTECA, codigo)
    override fun controlarEn(direccion: String, codigo: String) = conectarEn(direccion, Permiso.CONTROL, codigo)

    private fun conectarEn(direccion: String, permiso: Permiso, codigo: String): Boolean {
        val d = direccionDeTexto(direccion) ?: return false
        conPermiso { hacer { emparejar(it, Destino.En(d), permiso, codigo) } }
        return true
    }

    override fun enviar(telefono: Telefono, canciones: List<Cancion>, albumCompleto: Boolean) = envios.enviar(telefono, canciones, albumCompleto)
    override fun guardarAqui(canciones: List<Cancion>, albumCompleto: Boolean) = envios.guardarAqui(canciones, albumCompleto)
    override fun conservar(canciones: List<Cancion>) {
        val e = _estado.value
        envios.guardarAqui(canciones.filter { it.id in e.temporales }, false)
        canciones.filter { it.id in e.prestadas }.takeIf { it.isNotEmpty() }?.let { l -> e.controlando?.let { envios.enviar(it, l, false) } }
    }
    override fun cancelarEnvio(envio: Envio) = envios.cancelar(envio)
    override fun limpiarEnvios() = envios.limpiar()

    override fun fijarPreferirMejor(si: Boolean) { biblioteca.preferirMejor = si; _estado.update { it.copy(preferirMejor = si) } }

    private fun medirCache() { _estado.update { it.copy(preferirMejor = biblioteca.preferirMejor, cacheUsada = biblioteca.cacheUsada(), cacheMaxima = biblioteca.cacheMaxima) } }
    override fun fijarCache(bytes: Long) { orden.execute { runCatching { biblioteca.cacheMaxima = bytes }; medirCache() } }
    override fun vaciarCache() { orden.execute { runCatching { biblioteca.vaciarCache() }; medirCache() } }

    override fun recibirEnlace(texto: String): Boolean {
        val e = EnlaceQr.de(texto) ?: return false
        _estado.update { it.copy(enlacePendiente = e) }
        return true
    }

    override fun responderEnlace(aceptar: Boolean) {
        val e = _estado.value.enlacePendiente ?: return
        _estado.update { it.copy(enlacePendiente = null) }
        if (aceptar) conPermiso { hacer { emparejar(it, Destino.Qr(e), e.permiso, e.secreto) } }
    }

    // Tarda segundos: en su propio hilo, para que apagar o quitar no esperen
    private fun emparejar(n: Nodo, destino: Destino, permiso: Permiso, codigo: String) {
        emparejar.execute {
            fun una() = runCatching { n.emparejar(destino, permiso, codigo) }.getOrDefault(Resultado.NoAparece)
            var r = una()
            // A una fiesta llegan varios a la vez, y el anfitrión los atiende de uno en uno: se espera el turno
            var veces = 0
            while (permiso == Permiso.FIESTA && r is Resultado.Espera && r.segundos <= 5 && veces++ < 8) { Thread.sleep(1_500); r = una() }
            avisar(if (permiso == Permiso.FIESTA) textoDeFiesta(r) else textoDe(r))
        }
    }

    private fun avisar(texto: String) { principal.post { Toast.makeText(app, texto, Toast.LENGTH_LONG).show() } }
}

// ---------- Traducir ----------

internal fun textoDeFiesta(r: Resultado): String = when (r) {
    is Resultado.Listo -> "Ya estás en la fiesta"
    Resultado.NoAparece -> "No aparece la fiesta. Revisa que estés en el mismo Wi-Fi que quien invita."
    Resultado.CodigoMal -> "El código no coincide. Pide que te lo digan otra vez."
    Resultado.Cerrado -> "Esa fiesta ya terminó, o ya no te dejan entrar."
    else -> textoDe(r)
}

internal fun textoDe(r: Resultado): String = when (r) {
    is Resultado.Listo -> "Conectado con ${r.nombre}"
    Resultado.NoAparece -> "No aparece el otro teléfono. Revisa que los dos estén en el mismo Wi-Fi, o uno en el AP del otro."
    is Resultado.Fallo -> "El otro teléfono contestó, pero la conexión se cortó (${r.motivo})."
    Resultado.CodigoMal -> "El código no coincide. El otro teléfono ya muestra uno nuevo."
    Resultado.Cerrado -> "El otro teléfono no lo tiene encendido."
    Resultado.OtraVersion -> "Los dos teléfonos necesitan la misma versión de Nepantla."
    is Resultado.Espera -> if (r.segundos < 60) "El otro teléfono está ocupado. Prueba en ${r.segundos} s."
        else "Demasiados códigos malos. Prueba en ${(r.segundos + 59) / 60} min."
}

// Está de paso: se olvida al terminar la fiesta, así que no va en «Mis teléfonos»
private fun soloDeFiesta(e: Emparejado) = (e.leDejo + e.meDeja + e.quiero).let { it.isNotEmpty() && it.all { p -> p == Permiso.FIESTA } }

internal fun estadoDe(f: FotoRed, antes: EstadoTelefonos): EstadoTelefonos {
    fun con(p: (Emparejado, FotoRed.Conectado) -> Boolean) = f.datos.emparejados.mapNotNull { e -> f.conectados[e.id]?.takeIf { p(e, it) }?.let { Telefono(e.id, e.nombre) } }
    fun uso(p: Permiso) = con { e, c -> p in f.datos.quieroDe(e) && p in c.deja }.firstOrNull()
    return antes.copy(
        cercanos = f.cercanos.map { Telefono(it.clave, it.nombre) },
        codigoParaCompartir = f.codigos[Permiso.BIBLIOTECA], codigoParaControlar = f.codigos[Permiso.CONTROL],
        // Quien solo la ve porque controla no sale aquí: se quita dejando de permitir el control
        invitados = con { e, c -> f.datos.compartir && Permiso.BIBLIOTECA in e.leDejo && Permiso.BIBLIOTECA in f.datos.dejoA(e) && Permiso.BIBLIOTECA in c.quiere },
        bibliotecaPorControl = uso(Permiso.BIBLIOTECA)?.let { t -> f.datos[t.id]?.quiero?.contains(Permiso.BIBLIOTECA) == false } == true,
        biblioteca = uso(Permiso.BIBLIOTECA), controlando = uso(Permiso.CONTROL),
        // Hasta que el otro no dice qué deja, no se sabe
        sinBiblioteca = uso(Permiso.CONTROL)?.takeIf { uso(Permiso.BIBLIOTECA) == null && f.conectados[it.id]?.dicho == true }
            ?.let { if (f.datos.soloCompartir) SinBiblioteca.SOLO_COMPARTIR else SinBiblioteca.OTRA_VERSION },
        encendida = f.datos.encendida, emparejados = f.datos.emparejados.filterNot(::soloDeFiesta).map { Telefono(it.id, it.nombre) }, conectados = f.conectados.keys.toSet(),
        puedoEscuchar = f.datos.emparejados.filter { Permiso.BIBLIOTECA in it.meDeja }.mapTo(HashSet()) { it.id },
        puedoControlar = f.datos.emparejados.filter { Permiso.CONTROL in it.meDeja }.mapTo(HashSet()) { it.id },
        soloCompartir = f.datos.soloCompartir, direccion = f.direcciones.firstOrNull()?.let { if (it.puerto == PUERTO_RED) it.ip.hostAddress else it.texto() },
        qrParaCompartir = f.enlaces[Permiso.BIBLIOTECA]?.texto(), qrParaControlar = f.enlaces[Permiso.CONTROL]?.texto(),
        emparejando = f.emparejando, esperaSegundos = ((f.esperaMs + 999) / 1000).toInt()
    )
}
