package com.project.nepantla

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.widget.RemoteViews
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.media3.session.MediaButtonReceiver
import com.project.nepantla.ui.theme.esquemaBase
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---------- El widget de la pantalla de inicio (Andrew, 28 dic 2026) ----------
//
// Lo que suena y sus botones, con los colores del tema puesto. No lleva la barra de avance: habría que despertar al teléfono cada segundo.

// `id` null: la radio, o nada. `titulo` null: no hay nada puesto
data class EstadoWidget(val titulo: String? = null, val artista: String? = null, val id: Long? = null, val sonando: Boolean = false)

enum class OrdenWidget { ANTERIOR, ALTERNAR, SIGUIENTE }

object WidgetEnUso {
    private const val ARCHIVO = "nepantla_widget"
    // Al saltar de canción llegan varios avisos juntos
    private const val JUNTAR_MS = 150L
    private val alcance = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var estado: EstadoWidget? = null
    private var trabajo: Job? = null

    // Lo último que se supo, también con la app cerrada. Al abrirse el proceso nada suena todavía
    fun leer(context: Context): EstadoWidget = estado ?: context.getSharedPreferences(ARCHIVO, Context.MODE_PRIVATE).let { p ->
        EstadoWidget(p.getString("titulo", null), p.getString("artista", null), p.getLong("id", -1L).takeIf { it != -1L })
    }.also { estado = it }

    // En el hilo principal
    fun publicar(context: Context, nuevo: EstadoWidget) {
        val antes = leer(context)
        if (nuevo == antes) return
        estado = nuevo
        if (nuevo.copy(sonando = false) != antes.copy(sonando = false)) context.getSharedPreferences(ARCHIVO, Context.MODE_PRIVATE).edit()
            .putString("titulo", nuevo.titulo).putString("artista", nuevo.artista).putLong("id", nuevo.id ?: -1L).apply()
        pedir(context)
    }

    fun pedir(context: Context) {
        val app = context.applicationContext
        trabajo?.cancel()
        trabajo = alcance.launch { delay(JUNTAR_MS); dibujarTodos(app) }
    }

    // `alTerminar`: Android puede cerrar el proceso en cuanto se le avise
    internal fun dibujar(context: Context, ids: IntArray, alTerminar: () -> Unit) {
        val app = context.applicationContext
        alcance.launch { try { dibujarEstos(app, ids) } finally { alTerminar() } }
    }

    private suspend fun dibujarTodos(app: Context) {
        val ids = runCatching { AppWidgetManager.getInstance(app)?.getAppWidgetIds(ComponentName(app, WidgetNepantla::class.java)) }.getOrNull()
        if (ids != null && ids.isNotEmpty()) dibujarEstos(app, ids)
    }

    private suspend fun dibujarEstos(app: Context, ids: IntArray) {
        PreferenciasVisuales.iniciar(app)
        val e = leer(app)
        val portada = e.id?.let { if (MotorNepantla.disponible) PortadaWidget.deLaApp(app, it).also { p -> PortadaWidget.guardar(app, e.id, p) } else PortadaWidget.guardada(app, it) }
        for (id in ids) try {
            val manejador = AppWidgetManager.getInstance(app) ?: return
            val o = manejador.getAppWidgetOptions(id)
            // Con el teléfono parado, el widget mide lo mínimo de ancho y lo máximo de alto. Alguna pantalla de inicio no lo dice
            val ancho = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH).takeIf { it > 0 } ?: 250
            val alto = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT).takeIf { it > 0 } ?: 110
            val vistas = armarWidget(app, e, portada, TemasUsuario.elegido, ancho, alto)
            ponerToques(app, vistas, e)
            manejador.updateAppWidget(id, vistas)
        } catch (c: CancellationException) {
            throw c
        } catch (x: Exception) {
            RegistroErrores.anotar(app, "No se pudo dibujar el widget: $x")
        }
    }

    private fun ponerToques(app: Context, v: RemoteViews, e: EstadoWidget) {
        val banderas = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val abrir = PendingIntent.getActivity(
            app, 2, Intent(app, MainActivity::class.java).apply { if (e.id != null) action = MainActivity.ACCION_ABRIR_REPRODUCTOR }
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP), banderas
        )
        fun orden(o: OrdenWidget) = PendingIntent.getBroadcast(app, o.ordinal, Intent(app, WidgetNepantla::class.java).setAction(WidgetNepantla.ACCION + o.name), banderas)
        v.setOnClickPendingIntent(android.R.id.background, abrir)
        // Sin nada puesto no hay qué reproducir: lleva a la app a escogerlo
        v.setOnClickPendingIntent(R.id.widget_principal, if (e.titulo == null) abrir else orden(OrdenWidget.ALTERNAR))
        v.setOnClickPendingIntent(R.id.widget_anterior, if (e.titulo == null) abrir else orden(OrdenWidget.ANTERIOR))
        v.setOnClickPendingIntent(R.id.widget_siguiente, if (e.titulo == null) abrir else orden(OrdenWidget.SIGUIENTE))
    }

    // Mientras la app está abierta: cambiar el tema o los colores también cambia el widget. La primera vez, al abrirla, lo pone al día. No termina
    suspend fun seguirElAspecto(context: Context) = snapshotFlow {
        val v = PreferenciasVisuales
        listOf(TemasUsuario.elegido, TemasUsuario.claro, v.tema, v.color, v.intensidad, v.amoled, v.fondoConPortada, Caratulas.version)
    }.collect { pedir(context) }

    fun sePuedePedir(context: Context): Boolean = runCatching { AppWidgetManager.getInstance(context)?.isRequestPinAppWidgetSupported == true }.getOrDefault(false)

    // Android pregunta dónde ponerlo
    fun ponerEnInicio(context: Context): Boolean =
        runCatching { AppWidgetManager.getInstance(context).requestPinAppWidget(ComponentName(context, WidgetNepantla::class.java), null, null) }.getOrDefault(false)
}

// `chica`: la que va difuminada detrás. `tono`: el color que se le saca
class PortadaWidget(val imagen: Bitmap, val chica: Bitmap, val tono: Color?) {
    companion object {
        private const val LADO_CHICA = 80

        suspend fun deLaApp(context: Context, id: Long): PortadaWidget? {
            val imagen = Caratulas.cargar(context, id, 512)?.asAndroidBitmap() ?: return null
            return PortadaWidget(imagen, Caratulas.cargarMiniatura(context, id)?.asAndroidBitmap() ?: imagen, semillaDePortada(context, id))
        }

        // Con la app cerrada (al encender el teléfono, al cambiar el widget de tamaño) no están ni Core ni la lista de archivos propios: buscarla
        // ahí fallaría, y la app se quedaría creyendo que la canción no tiene. Se usa la última que se vio
        private fun archivo(context: Context) = File(context.filesDir, "portada_widget.jpg")
        private fun datos(context: Context) = context.getSharedPreferences("nepantla_widget", Context.MODE_PRIVATE)

        suspend fun guardar(context: Context, id: Long, p: PortadaWidget?) = withContext(Dispatchers.IO) {
            val d = datos(context)
            if (d.getLong("portada_id", -1L) == id && d.getBoolean("portada_hay", false) == (p != null)) return@withContext
            runCatching {
                val a = archivo(context)
                if (p == null) a.delete() else a.outputStream().use { legible(p.imagen).compress(Bitmap.CompressFormat.JPEG, 90, it) }
                d.edit().putLong("portada_id", id).putBoolean("portada_hay", p != null).putInt("portada_tono", p?.tono?.toArgb() ?: 0).apply()
            }
        }

        suspend fun guardada(context: Context, id: Long): PortadaWidget? = withContext(Dispatchers.IO) {
            val d = datos(context)
            if (d.getLong("portada_id", -1L) != id || !d.getBoolean("portada_hay", false)) return@withContext null
            val imagen = BitmapFactory.decodeFile(archivo(context).path) ?: return@withContext null
            val alto = (imagen.height * LADO_CHICA / imagen.width).coerceAtLeast(1)
            PortadaWidget(imagen, Bitmap.createScaledBitmap(imagen, LADO_CHICA, alto, true), d.getInt("portada_tono", 0).takeIf { it != 0 }?.let(::Color))
        }
    }
}

// El mismo dibujo para la pantalla de inicio y para la vista previa de los temas
suspend fun armarWidget(context: Context, e: EstadoWidget, portada: PortadaWidget?, tema: TemaPropio?, ancho: Int, alto: Int): RemoteViews {
    val visuales = PreferenciasVisuales
    val aspecto = aspectoDeWidget(tema, visuales.fondoConPortada)
    val desenfoque = tema?.desenfoque ?: 60
    val tono = portada?.tono

    fun colores(oscuro: Boolean): ColoresWidget {
        val esquema = esquemaConPortada(esquemaBase(context, oscuro, tema), oscuro, tema, tono, context)
        val negro = oscuro && visuales.amoled
        val delTema = tema?.paleta(oscuro)?.fondo.orEmpty().takeUnless { negro }
        val base = BaseWidget(
            delTema?.ifEmpty { null } ?: listOf(esquema.background.toArgb()), (if (oscuro) esquema.surfaceContainerHighest else esquema.surfaceContainerHigh).toArgb(),
            esquema.onSurface.toArgb(), esquema.primary.toArgb()
        )
        val propios = tema?.widget?.let { if (oscuro) it.noche else it.dia } ?: PaletaTema()
        // El negro AMOLED manda sobre el fondo del tema, como en la app
        return coloresDeWidget(aspecto, base, if (negro) propios.copy(fondo = emptyList()) else propios, (tema?.velo ?: 55) / 100f, oscuro)
    }

    val modo = modoConTema(visuales.tema, tema, TemasUsuario.claro)
    val pares = if (modo == ModoTema.AUTOMATICO && Build.VERSION.SDK_INT >= 31) Par(colores(true), colores(false)) else {
        val noche = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        colores(modo.oscuro(noche)).let { Par(it, it) }
    }
    val titulo = e.titulo ?: "Nepantla"
    return withContext(Dispatchers.Default) {
        dibujarWidget(
            context, DatosWidget(titulo, if (e.titulo == null) "Toca para escoger tu música" else e.artista.orEmpty(), e.sonando, aspecto,
                portada?.imagen ?: imagenSinPortada(titulo, 256).asAndroidBitmap(),
                if (desenfoque < 5) portada?.imagen else portada?.chica, desenfoque, tono?.toArgb()), pares, ancho, alto
        )
    }
}

class WidgetNepantla : AppWidgetProvider() {
    override fun onUpdate(context: Context, manejador: AppWidgetManager, ids: IntArray) = dibujar(context, ids)

    override fun onAppWidgetOptionsChanged(context: Context, manejador: AppWidgetManager, id: Int, opciones: Bundle?) = dibujar(context, intArrayOf(id))

    private fun dibujar(context: Context, ids: IntArray) {
        // Leer la portada tarda más de lo que dura este aviso
        val pendiente = goAsync()
        WidgetEnUso.dibujar(context, ids) { pendiente?.finish() }
    }

    override fun onReceive(context: Context, intent: Intent) {
        val orden = intent.action?.removePrefix(ACCION)?.let { n -> OrdenWidget.entries.firstOrNull { it.name == n } } ?: return super.onReceive(context, intent)
        if (PlaybackService.ordenDelWidget(orden)) return
        // Con la app cerrada, como el botón de los audífonos: se abre el servicio y suena la fila guardada. El receptor de Media3 solo deja empezar,
        // no saltar, así que los tres botones siguen donde se quedó
        context.sendBroadcast(
            Intent(Intent.ACTION_MEDIA_BUTTON).setComponent(ComponentName(context, MediaButtonReceiver::class.java))
                .putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY))
        )
    }

    companion object { const val ACCION = "com.project.nepantla.widget." }
}
