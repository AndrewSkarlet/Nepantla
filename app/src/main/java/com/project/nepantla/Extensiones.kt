package com.project.nepantla

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

// ---------- Extensiones ----------
//
// Pedido de Andrew, 27 de diciembre de 2026. Hay de dos clases:
//  · Las que trae la app: visualizadores. Se encienden y se apagan, y de fábrica están apagadas.
//  · Las de otras apps: cada una es una APK aparte con una pantalla que responde a ACCION_EXTENSION. Nepantla la enseña y la
//    abre, y no le da ningún permiso: solo puede hacer lo que Android le deje a ella. Cómo se hace una: docs/EXTENSIONES.md.
//    Está apagada hasta que la persona la acepta viendo quién la firmó y qué pide (FirmaDeExtension.kt).

const val ACCION_EXTENSION = "com.project.nepantla.EXTENSION"

enum class Visualizador(val clave: String, val titulo: String, val detalle: String, @param:DrawableRes val icono: Int) {
    IMAGEN("imagen", "Tu imagen", "La portada, o una imagen tuya, que crece con la música, con un VU por canal, la letra y partículas", R.drawable.ic_image),
    AGUJERO("agujero", "Agujero negro", "Avanza según la velocidad de la música, y lanza sus chorros cuando sube", R.drawable.ic_vinyl),
    BANDAS("bandas", "Bandas", "Barras que suben y bajan, de los graves a los agudos", R.drawable.ic_equalizer)
}

// `firma` null = no se pudo leer: así no se puede aceptar
// `deNepantla`: lleva la misma firma que esta app. El nombre no cuenta, porque lo escribe cualquiera
class ExtensionExterna(
    val nombre: String, val detalle: String?, val componente: ComponentName, val firma: FirmaDeExtension?, val permisos: List<PermisoPedido>, val deNepantla: Boolean
)

object Extensiones {
    const val CLAVE = "extensiones_encendidas"
    const val CLAVE_ACEPTADAS = "extensiones_aceptadas"

    private var encendidas by mutableStateOf(emptySet<String>())
    // Las de otras apps: paquete → la huella de la firma que se aceptó
    private var aceptadas by mutableStateOf(emptyMap<String, String>())
    private var prefs: SharedPreferences? = null

    // En el orden de la app, no en el que se encendieron
    val visualizadores: List<Visualizador> get() = Visualizador.entries.filter { it.clave in encendidas }

    fun iniciar(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences("nepantla_ajustes", Context.MODE_PRIVATE)
        prefs = p
        encendidas = p.getStringSet(CLAVE, null)?.toSet().orEmpty()
        aceptadas = leerAceptadas(p.getStringSet(CLAVE_ACEPTADAS, null).orEmpty())
    }

    fun encendida(v: Visualizador): Boolean = v.clave in encendidas

    fun cambiar(v: Visualizador, si: Boolean) {
        encendidas = if (si) encendidas + v.clave else encendidas - v.clave
        prefs?.edit()?.putStringSet(CLAVE, encendidas)?.apply()
    }

    fun confianza(e: ExtensionExterna): Confianza = confianzaEn(aceptadas[e.componente.packageName], e.firma?.huella)

    fun aceptar(e: ExtensionExterna) { e.firma?.let { guardarAceptadas(aceptadas + (e.componente.packageName to it.huella)) } }

    fun apagar(e: ExtensionExterna) = guardarAceptadas(aceptadas - e.componente.packageName)

    private fun guardarAceptadas(nuevas: Map<String, String>) {
        aceptadas = nuevas
        prefs?.edit()?.putStringSet(CLAVE_ACEPTADAS, nuevas.map { (paquete, huella) -> "$paquete=$huella" }.toSet())?.apply()
    }

    // Las instaladas que se anuncian como extensión. Bloqueante
    fun externas(context: Context): List<ExtensionExterna> {
        val pm = context.packageManager
        val nuestra = firmaDe(pm, context.packageName)
        return runCatching {
            pm.queryIntentActivities(Intent(ACCION_EXTENSION), PackageManager.GET_META_DATA)
                // Una pantalla no exportada no se puede abrir desde aquí
                .filter { it.activityInfo.exported && it.activityInfo.packageName != context.packageName }
                .map { r ->
                    val a = r.activityInfo
                    val firma = firmaDe(pm, a.packageName)
                    val detalle = if (a.descriptionRes != 0) pm.getText(a.packageName, a.descriptionRes, a.applicationInfo)?.toString() else null
                    ExtensionExterna(
                        recortar(r.loadLabel(pm).toString(), 60), detalle?.let { recortar(it, 160) }, ComponentName(a.packageName, a.name),
                        firma, permisosDe(pm, a.packageName), mismaFirma(firma?.huella, nuestra?.huella)
                    )
                }.sortedBy { it.nombre.lowercase() }
        }.getOrDefault(emptyList())
    }

    // El nombre lo pone otra app: ni varios renglones ni uno larguísimo
    internal fun recortar(texto: String, maximo: Int): String = texto.replace(Regex("""\s+"""), " ").trim().let { if (it.length <= maximo) it else it.take(maximo - 1) + "…" }

    // La firma se mira otra vez: pudieron cambiar la app con esta lista a la vista
    fun abrir(context: Context, e: ExtensionExterna): Boolean =
        confianzaEn(aceptadas[e.componente.packageName], firmaDe(context.packageManager, e.componente.packageName)?.huella) == Confianza.ACEPTADA &&
            runCatching { context.startActivity(Intent(ACCION_EXTENSION).setComponent(e.componente)) }.isSuccess
}

// La imagen del visualizador: una copia, para no depender de que la original siga en su lugar
object ImagenVisual {
    // Cambia al guardar otra, para volver a leerla
    var version by mutableIntStateOf(0)
        private set

    // Aparte de cualquier pantalla: la que abrió las fotos puede irse antes de que se guarde la imagen, y se quedaba la anterior
    private val alcance = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    fun escoger(c: Context, uri: Uri) {
        val app = c.applicationContext
        alcance.launch { if (!guardar(app, uri)) Toast.makeText(app, "No se pudo leer esa imagen", Toast.LENGTH_LONG).show() }
    }

    fun hay(c: Context): Boolean = archivo(c).isFile

    // De vuelta a la portada de cada canción
    fun quitar(c: Context) { archivo(c).delete(); version++ }

    private const val LADO = 1600
    private fun archivo(c: Context) = File(c.filesDir, "visualizador.jpg")

    private suspend fun guardar(c: Context, uri: Uri): Boolean {
        val bien = withContext(Dispatchers.IO) {
            runCatching {
                val b = leerImagenOrientada(c, uri, LADO) ?: return@runCatching false
                val nueva = File(c.filesDir, "visualizador.tmp")
                nueva.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 92, it) } && nueva.renameTo(archivo(c))
            }.getOrDefault(false)
        }
        if (bien) version++
        return bien
    }

    // null = no ha escogido ninguna. Bloqueante
    fun leer(c: Context): Bitmap? = archivo(c).takeIf { it.isFile }?.let { BitmapFactory.decodeFile(it.path) }
}
