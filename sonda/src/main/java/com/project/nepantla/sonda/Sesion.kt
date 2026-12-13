package com.project.nepantla.sonda

import android.content.Context
import android.media.AudioDeviceInfo
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.project.nepantla.sonda.acceso.Acceso
import com.project.nepantla.sonda.acceso.NivelAcceso
import com.project.nepantla.sonda.informe.InformeGuardado
import com.project.nepantla.sonda.informe.Resumen
import com.project.nepantla.sonda.mapeo.ArchivosPolitica
import com.project.nepantla.sonda.mapeo.DispositivosSalida
import com.project.nepantla.sonda.mapeo.InfoSistema
import com.project.nepantla.sonda.mapeo.PoliticaFabricante
import com.project.nepantla.sonda.mapeo.Sistema
import com.project.nepantla.sonda.pruebas.CapturaCompleta
import com.project.nepantla.sonda.pruebas.Capturas
import com.project.nepantla.sonda.pruebas.Combinaciones
import com.project.nepantla.sonda.pruebas.EstadoEss
import com.project.nepantla.sonda.pruebas.MezcladorEss
import com.project.nepantla.sonda.pruebas.Modo
import com.project.nepantla.sonda.pruebas.AppObservada
import com.project.nepantla.sonda.pruebas.Observacion
import com.project.nepantla.sonda.pruebas.Observador
import com.project.nepantla.sonda.pruebas.PruebasApertura
import com.project.nepantla.sonda.pruebas.ResultadoPrueba
import org.json.JSONObject
import java.time.OffsetDateTime
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** Tipo de escenario que elige el usuario. [tiposSugeridos] son AudioDeviceInfo.TYPE_* que le corresponden. */
enum class TipoEscenario(val clave: String, val nombre: String, val tiposSugeridos: List<Int>) {
    ALTAVOZ("altavoz", "Altavoz", listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)),
    AUDIFONOS_CABLE("audifonos_cable", "Audífonos de cable", listOf(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET)),
    BLUETOOTH("bluetooth", "Bluetooth", listOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, 26 /* BLE_HEADSET */, 27 /* BLE_SPEAKER */, AudioDeviceInfo.TYPE_HEARING_AID)),
    USB_DAC("usb_dac", "USB DAC", listOf(AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET)),
    OTRO("otro", "Otro", emptyList()),
    /** «Observar otra app»: no se abren streams, se mira lo que abre otra app. */
    OBSERVACION("observacion", "Observación", emptyList()),
}

data class ConfigEscenario(
    val tipo: TipoEscenario,
    val etiqueta: String,
    val codec: String,
    val dispositivoId: Int,
    val modo: Modo,
)

/** Un escenario corrido: C (lo que dice Android) y D (pruebas de apertura). */
class Escenario(
    val id: Int,
    val config: ConfigEscenario,
    val nivel: NivelAcceso,
    /** true si el nivel se forzó a mano en Inicio. */
    val nivelForzado: Boolean,
    val inicio: OffsetDateTime,
    val duracionMs: Long,
    val dispositivo: JSONObject,
    val android: JSONObject,
    /** Propiedades de audio (getprop) al empezar este escenario: cambian con los ajustes del DAC. */
    val propiedades: Map<String, String>,
    val fuentePropiedades: String,
    /** Controles del ESS en reposo al empezar este escenario (nivel 3), o null. */
    val essReposo: EstadoEss?,
    val pruebas: List<ResultadoPrueba>,
    val completo: Boolean,
    /** Solo en «Observar otra app» (las pruebas quedan vacías). */
    val observacion: Observacion? = null,
) {
    val resumen: Resumen by lazy { Resumen.de(pruebas) }
}

sealed interface EstadoCorrida {
    data object Inactivo : EstadoCorrida
    data class Corriendo(val paso: String, val indice: Int = 0, val total: Int = 0, val detalle: String = "") : EstadoCorrida
    data class Fallo(val mensaje: String) : EstadoCorrida
}

/**
 * Estado del informe en curso. Sobrevive a la rotación (es un objeto); se pierde si Android
 * cierra la app. B y E se capturan una sola vez; C y D en cada escenario.
 */
object Sesion {
    var estado by mutableStateOf<EstadoCorrida>(EstadoCorrida.Inactivo)
        private set
    val escenarios = mutableStateListOf<Escenario>()

    var fecha: OffsetDateTime = OffsetDateTime.now()
        private set
    var sistema: InfoSistema? = null
        private set
    var politica: PoliticaFabricante? = null
        private set
    var capturas: List<CapturaCompleta>? = null
        private set
    /** Nivel con el que se hicieron las capturas E. */
    var nivelCapturas: NivelAcceso? = null
        private set

    /** Corridas del experimento con android::AudioTrack nativo (vía directa), en orden. */
    val directo = mutableStateListOf<com.project.nepantla.sonda.directo.CorridaDirecta>()

    /** Último informe guardado (JSON y ZIP), o null si todavía no se guarda. */
    var guardado by mutableStateOf<InformeGuardado?>(null)

    private val cancelado = AtomicBoolean(false)

    val corriendo: Boolean get() = estado is EstadoCorrida.Corriendo

    /** Nivel más alto usado en el informe. */
    val nivelUsado: NivelAcceso
        get() = escenarios.maxByOrNull { it.nivel.numero }?.nivel ?: Acceso.nivel

    fun nuevoInforme() {
        if (corriendo) return
        escenarios.clear()
        sistema = null
        politica = null
        capturas = null
        nivelCapturas = null
        guardado = null
        fecha = OffsetDateTime.now()
        estado = EstadoCorrida.Inactivo
    }

    fun cancelar() = cancelado.set(true)

    fun correr(contexto: Context, config: ConfigEscenario) = enHilo(contexto) { correrEnHilo(it, config) }

    /** «Observar otra app» (nivel 2 o 3, solo lectura): 20 capturas, una por segundo. */
    fun observar(contexto: Context, appObservada: AppObservada) = enHilo(contexto) { observarEnHilo(it, appObservada) }

    private fun enHilo(contexto: Context, trabajo: (Context) -> Escenario?) {
        if (corriendo) return
        val app = contexto.applicationContext
        cancelado.set(false)
        estado = EstadoCorrida.Corriendo("Preparando…")
        thread(name = "sonda-escenario") {
            val final: () -> Unit = try {
                val escenario = trabajo(app)
                ({
                    if (escenario != null) escenarios += escenario
                    estado = EstadoCorrida.Inactivo
                })
            } catch (e: Throwable) {
                Log.e("Sonda", "La corrida falló", e)
                val causa = generateSequence(e) { it.cause }.last()
                ({ estado = EstadoCorrida.Fallo(if (causa === e) e.toString() else "$e ← $causa") })
            }
            // La lista que observa la interfaz solo cambia en el hilo principal
            Handler(Looper.getMainLooper()).post(final)
        }
    }

    private fun observarEnHilo(app: Context, observada: AppObservada): Escenario? {
        val nivel = Acceso.nivel
        val forzado = Acceso.esForzado
        val ejecutor = Acceso.ejecutor
            ?: throw IllegalStateException("Observar otra app necesita nivel 2 (Shizuku) o 3 (root)")
        if (escenarios.isEmpty()) fecha = OffsetDateTime.now()
        // A y B una vez por informe. E no: con la otra app sonando no sería «en reposo».
        if (sistema == null || sistema?.fuentePropiedades == "app") {
            estado = EstadoCorrida.Corriendo("A · Sistema y propiedades")
            sistema = Sistema.leer(ejecutor)
        }
        if (politica == null) {
            estado = EstadoCorrida.Corriendo("B · Política de audio del fabricante")
            politica = ArchivosPolitica.mapear(ejecutor)
        }
        estado = EstadoCorrida.Corriendo("Propiedades y dispositivos")
        val inicio = OffsetDateTime.now()
        val t0 = System.nanoTime()
        val propiedades = Sistema.leer(ejecutor)
        val android = DispositivosSalida.mapear(app)
        val dispositivo = DispositivosSalida.salidaMedia(app)
        val observacion = Observador.observar(
            ejecutor, observada, leerEss = nivel == NivelAcceso.ROOT,
            alAvanzar = { i, total, n ->
                estado = EstadoCorrida.Corriendo("Observando ${observada.nombre}", i, total, "$n tracks de la app en la última captura")
            },
            cancelado = { cancelado.get() },
        )
        return Escenario(
            id = (escenarios.maxOfOrNull { it.id } ?: 0) + 1,
            config = ConfigEscenario(TipoEscenario.OBSERVACION, "Observación: ${observada.nombre}", "",
                dispositivo?.id ?: 0, Modo.RAPIDO),
            nivel = nivel,
            nivelForzado = forzado,
            inicio = inicio,
            duracionMs = (System.nanoTime() - t0) / 1_000_000,
            dispositivo = dispositivo?.let { DispositivosSalida.resumen(it) } ?: org.json.JSONObject(),
            android = android,
            propiedades = propiedades.propiedades,
            fuentePropiedades = propiedades.fuentePropiedades,
            essReposo = null,
            pruebas = emptyList(),
            completo = !cancelado.get(),
            observacion = observacion,
        )
    }

    private fun correrEnHilo(app: Context, config: ConfigEscenario): Escenario? {
        val nivel = Acceso.nivel
        val forzado = Acceso.esForzado
        val ejecutor = Acceso.ejecutor
        if (escenarios.isEmpty()) fecha = OffsetDateTime.now()

        // A) una vez por informe (se vuelve a leer si ahora hay más acceso)
        if (sistema == null || (ejecutor != null && sistema?.fuentePropiedades == "app")) {
            estado = EstadoCorrida.Corriendo("A · Sistema y propiedades")
            sistema = Sistema.leer(ejecutor)
        }
        // B) una vez por informe
        if (politica == null) {
            estado = EstadoCorrida.Corriendo("B · Política de audio del fabricante")
            politica = ArchivosPolitica.mapear(ejecutor)
        }
        // E) una vez, en reposo (antes de abrir streams)
        if (capturas == null && ejecutor != null) {
            estado = EstadoCorrida.Corriendo("E · Captura completa de dumpsys (en reposo)")
            capturas = Capturas.capturar(ejecutor)
            nivelCapturas = nivel
        }
        if (cancelado.get()) return null

        // Propiedades de audio y ESS en reposo de este escenario (los ajustes del DAC cambian entre escenarios)
        estado = EstadoCorrida.Corriendo("Propiedades y estado del DAC")
        val propiedades = Sistema.leer(ejecutor)
        val essReposo = if (nivel == NivelAcceso.ROOT && ejecutor != null) MezcladorEss.leer(ejecutor) else null

        // C) lo que dice Android en este escenario
        estado = EstadoCorrida.Corriendo("C · Dispositivos de salida")
        val inicio = OffsetDateTime.now()
        val t0 = System.nanoTime()
        val android = DispositivosSalida.mapear(app)
        val dispositivo = DispositivosSalida.salidas(app).firstOrNull { it.id == config.dispositivoId }
            ?: throw IllegalStateException("El dispositivo elegido (id ${config.dispositivoId}) ya no está conectado")

        // D) pruebas de apertura
        val combinaciones = Combinaciones.de(config.modo)
        val resultados = PruebasApertura(dispositivo, ejecutor, leerEss = nivel == NivelAcceso.ROOT).correr(
            combinaciones,
            alAvanzar = { i, total, c -> estado = EstadoCorrida.Corriendo("D · Pruebas de apertura", i + 1, total, c.etiqueta) },
            cancelado = { cancelado.get() },
        )
        return Escenario(
            id = (escenarios.maxOfOrNull { it.id } ?: 0) + 1,
            config = config,
            nivel = nivel,
            nivelForzado = forzado,
            inicio = inicio,
            duracionMs = (System.nanoTime() - t0) / 1_000_000,
            dispositivo = DispositivosSalida.resumen(dispositivo),
            android = android,
            propiedades = propiedades.propiedades,
            fuentePropiedades = propiedades.fuentePropiedades,
            essReposo = essReposo,
            pruebas = resultados,
            completo = resultados.size == combinaciones.size,
        )
    }
}
