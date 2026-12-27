package com.project.nepantla

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import com.project.nepantla.ui.theme.GoogleSans
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import com.project.nepantla.ui.theme.Typography as TipografiaBase

// ---------- El tema elegido y los guardados ----------
//
// Sin ninguno elegido (así viene de fábrica), todo lo de este archivo devuelve lo que ya había.

private const val MAXIMO_TEMAS = 100
private const val MAXIMO_PRUEBAS_FUENTE = 3
private const val FUENTE_YA_ABRIO_MS = 4_000L

object TemasUsuario {
    var elegido by mutableStateOf<TemaPropio?>(null)
        private set
    // Los que hizo o abrió la persona; los de muestra van aparte
    var guardados by mutableStateOf<List<TemaPropio>>(emptyList())
        private set
    // Con un tema puesto se puede volver al color de la portada, del sistema o de Nepantla sin quitar lo demás
    var usarAcento by mutableStateOf(true)
        private set

    private var prefs: SharedPreferences? = null

    fun iniciar(context: Context) {
        if (prefs != null) return
        val p = context.getSharedPreferences("nepantla_temas", Context.MODE_PRIVATE)
        prefs = p
        guardados = leerGuardados(p.getString("guardados", null))
        val clave = p.getString("elegido", null)
        elegido = todos().firstOrNull { it.clave == clave }
        usarAcento = p.getBoolean("usar_acento", true)
        FuentesTema.iniciar(context.applicationContext)
        vigilarFuente(context.applicationContext, p)
        val enUso = guardados.mapNotNullTo(HashSet()) { it.fuente }
        kotlin.concurrent.thread(name = "fuentes-sin-usar") { runCatching { FuentesTema.limpiar(enUso) } }
    }

    // Una fuente que cierre la app la cerraría cada vez que se abre, y no habría cómo quitarla. Si varias veces seguidas no llegó a
    // los cuatro segundos, se vuelve a la de Nepantla
    private fun vigilarFuente(app: Context, p: SharedPreferences) {
        if (elegido?.fuente == null) return
        val pruebas = p.getInt("fuente_pruebas", 0)
        if (pruebas >= MAXIMO_PRUEBAS_FUENTE) {
            val nombre = elegido?.nombre
            elegido = null
            p.edit().putString("elegido", "").remove("fuente_pruebas").apply()
            android.widget.Toast.makeText(app, "La app no abría bien con la fuente de «$nombre»: se quitó ese tema", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        // En el momento: si se cierra enseguida, tiene que haber quedado escrito
        p.edit().putInt("fuente_pruebas", pruebas + 1).commit()
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ p.edit().remove("fuente_pruebas").apply() }, FUENTE_YA_ABRIO_MS)
    }

    // Uno propio con el nombre de uno que ya viene lo tapa
    fun todos(): List<TemaPropio> = guardados + sinTapar(TEMAS_INCLUIDOS)
    fun sinTapar(l: List<TemaPropio>): List<TemaPropio> = l.filter { m -> guardados.none { it.clave == m.clave } }

    // null = como viene Nepantla
    fun elegir(t: TemaPropio?) {
        elegido = t
        usarAcento = true
        prefs?.edit()?.putString("elegido", t?.clave.orEmpty())?.putBoolean("usar_acento", true)?.apply()
    }

    fun cambiarUsarAcento(si: Boolean) {
        usarAcento = si
        prefs?.edit()?.putBoolean("usar_acento", si)?.apply()
    }

    // Lo agrega o cambia el que se llama igual. `antes`: el que se estaba editando, por si le cambiaron el nombre. false = ya no caben
    fun guardar(t: TemaPropio, antes: TemaPropio? = null): Boolean {
        val otros = guardados.filter { it.clave != t.clave && it.clave != antes?.clave }
        if (otros.size >= MAXIMO_TEMAS) return false
        guardados = (otros + t).sortedBy { it.clave }
        escribir()
        return true
    }

    fun borrar(t: TemaPropio) {
        guardados = guardados.filter { it.clave != t.clave }
        escribir()
        if (elegido?.clave == t.clave) elegir(null)
    }

    private fun escribir() { prefs?.edit()?.putString("guardados", JSONArray(guardados.map { it.aTexto() }).toString())?.apply() }

    // También llega de un respaldo .nep, que puede ser de otra persona: cada tema se vuelve a revisar
    internal fun leerGuardados(texto: String?): List<TemaPropio> {
        if (texto == null || !Respaldo.pocoProfundo(texto)) return emptyList()
        return runCatching {
            val l = JSONArray(texto)
            (0 until minOf(l.length(), MAXIMO_TEMAS)).mapNotNull { (leerTema(l.optString(it)) as? LecturaTema.Bien)?.tema }.distinctBy { it.clave }
        }.getOrDefault(emptyList())
    }

    suspend fun abrir(context: Context, uri: Uri): LecturaTema = withContext(Dispatchers.IO) {
        try {
            val paquete = context.contentResolver.openInputStream(uri)!!.use { leerPaquete(it) }
                ?: return@withContext LecturaTema.Mal("Ese archivo no es un tema de Nepantla, o es demasiado grande")
            when (val l = leerTema(paquete.texto)) {
                is LecturaTema.Mal -> l
                is LecturaTema.Bien -> conSuFuente(l, paquete.fuente)
            }
        } catch (e: Exception) { LecturaTema.Mal("No se pudo leer ese archivo") }
    }

    // Vale la fuente que venía en el archivo, no la que diga el texto. Si no sirve, el tema se abre sin ella y se dice
    private fun conSuFuente(l: LecturaTema.Bien, datos: ByteArray?): LecturaTema.Bien {
        if (datos == null) return if (l.tema.fuente == null || FuentesTema.archivo(l.tema.fuente) != null) l
            else LecturaTema.Bien(l.tema.copy(fuente = null), l.saltado + "su fuente, que no viene en el archivo")
        val huella = (revisarFuente(datos) as? LecturaFuente.Bien)?.let { FuentesTema.guardar(it.datos) }
        return LecturaTema.Bien(l.tema.copy(fuente = huella), if (huella == null) l.saltado + "su fuente, que está dañada" else l.saltado)
    }

    private fun archivoDe(t: TemaPropio): ByteArray = java.io.ByteArrayOutputStream().also { s ->
        val fuente = FuentesTema.archivo(t.fuente)?.readBytes()
        escribirPaquete(s, (if (fuente == null) t.copy(fuente = null) else t).aTexto(), fuente)
    }.toByteArray()

    suspend fun exportar(context: Context, t: TemaPropio, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        try { context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(archivoDe(t)) }; true } catch (e: Exception) { false }
    }

    fun compartir(context: Context, t: TemaPropio) = ContextoInforme.compartirArchivos(
        context, listOf(ContextoInforme.copiaTemporal(context, nombreDeArchivoTema(t), archivoDe(t))), "Tema de Nepantla: ${t.nombre}", "Compartir tema"
    )
}

fun nombreDeArchivoTema(t: TemaPropio): String = t.nombre.replace(Regex("""[/:*?<>|]"""), "").trim(' ', '.').ifEmpty { "Tema" } + EXTENSION_TEMA

// ---------- Aplicarlo ----------

fun acentoDeTema(oscuro: Boolean): Color? = if (TemasUsuario.usarAcento) TemasUsuario.elegido?.paleta(oscuro)?.acento?.let(::Color) else null

fun fondoDeTema(oscuro: Boolean): Color? = TemasUsuario.elegido?.paleta(oscuro)?.fondo?.firstOrNull()?.let { Color(superficieLegible(it, oscuro)) }

// `semilla`: el color del que salió `e`. El acento del tema va tal cual en los botones; si no se distinguiría del fondo, se corrige.
// `deSemilla`: arma un esquema con otro color, para el secundario y el terciario
fun conTema(e: ColorScheme, oscuro: Boolean, tema: TemaPropio?, semilla: Color? = null, deSemilla: ((Color) -> ColorScheme)? = null): ColorScheme {
    val p = tema?.paleta(oscuro) ?: return e
    val s = superficiesDe(p, e.background.copy(alpha = 1f).toArgb(), e.onSurface.toArgb(), oscuro)
    val r = if (s == null) e else e.copy(
        background = Color(s.fondo.first()), surface = Color(s.fondo.first()), surfaceDim = Color(s.fondo.first()),
        surfaceContainerLowest = Color(s.hundida), surfaceContainerLow = Color(s.baja), surfaceContainer = Color(s.media),
        surfaceContainerHigh = Color(s.alta), surfaceContainerHighest = Color(s.masAlta), surfaceBright = Color(s.brillante), surfaceVariant = Color(s.masAlta),
        onBackground = Color(s.texto), onSurface = Color(s.texto), onSurfaceVariant = Color(s.textoSuave), outline = Color(s.borde), outlineVariant = Color(s.bordeSuave)
    )
    val planos = s?.todas ?: listOf(e.background, e.surfaceContainerHigh, e.surfaceContainerHighest).map { it.copy(alpha = 1f).toArgb() }
    fun acento(c: Int) = legibleSobre(c, planos, oscuro, CONTRASTE_ACENTO)
    // Los que ya se leen se quedan como estaban, con su texto
    fun par(c: Color, sobre: Color, pedido: Int?): Pair<Color, Color> {
        val n = acento(pedido ?: c.toArgb())
        return if (n == c.toArgb()) c to sobre else Color(n) to Color(textoSobre(n))
    }
    val propio = p.acento?.takeIf { semilla != null && semilla.toArgb() == it }
    val (primario, sobrePrimario) = par(r.primary, r.onPrimary, propio)
    val (segundo, sobreSegundo) = par(r.secondary, r.onSecondary, p.secundario)
    val (tercero, sobreTercero) = par(r.tertiary, r.onTertiary, p.terciario)
    val deSegundo = p.secundario?.let { deSemilla?.invoke(Color(it)) }
    val deTercero = p.terciario?.let { deSemilla?.invoke(Color(it)) }
    return r.copy(
        primary = primario, onPrimary = sobrePrimario, secondary = segundo, onSecondary = sobreSegundo, tertiary = tercero, onTertiary = sobreTercero,
        secondaryContainer = deSegundo?.primaryContainer ?: r.secondaryContainer, onSecondaryContainer = deSegundo?.onPrimaryContainer ?: r.onSecondaryContainer,
        tertiaryContainer = deTercero?.primaryContainer ?: r.tertiaryContainer, onTertiaryContainer = deTercero?.onPrimaryContainer ?: r.onTertiaryContainer
    )
}

// El fondo de la app y lo que va encima de la portada difuminada. null = el tema no los cambia
class FondoTema(val fondo: Brush, val velo: Brush, val desenfoque: Dp)

fun fondoCompletoDeTema(tema: TemaPropio?, oscuro: Boolean, texto: Color, veloNormal: Float): FondoTema? {
    if (tema == null) return null
    val propios = tema.paleta(oscuro).fondo.map { superficieLegible(it, oscuro) }
    if (propios.isEmpty() && tema.velo == null && tema.desenfoque == null) return null
    val velos = propios.ifEmpty { listOf(if (oscuro) NEGRO else BLANCO) }
    val cuanto = veloLegible(tema.velo?.let { it / 100f } ?: veloNormal, velos, texto.toArgb(), oscuro)
    fun pincel(alfa: Float) = velos.map { Color(it).copy(alpha = alfa) }.let { if (it.size > 1) Brush.verticalGradient(it) else SolidColor(it.first()) }
    return FondoTema(if (propios.isEmpty()) SolidColor(Color.Transparent) else pincel(1f), pincel(cuanto), (tema.desenfoque ?: 60).dp)
}

// Las esquinas de la app se dan para una tarjeta de 24; las demás guardan la proporción
fun esquina(normal: Int): Dp = (TemasUsuario.elegido?.esquinas?.let { normal * it / 24f } ?: normal.toFloat()).dp

fun formasDeTema(tema: TemaPropio?, base: Shapes): Shapes {
    val e = tema?.esquinas ?: return base
    fun f(normal: Int) = RoundedCornerShape((normal * e / 24f).dp)
    return base.copy(extraSmall = f(4), small = f(8), medium = f(12), large = f(16), extraLarge = f(28))
}

fun letraDeTema(tema: TemaPropio?, base: Typography): Typography {
    if (tema == null) return base
    val propia = FuentesTema.familia(tema.fuente)
    if (propia == null && tema.letra == null && (tema.tamano ?: 100) == 100) return base
    val familia = propia ?: when (tema.letra) {
        LetraTema.GOOGLE_SANS -> GoogleSans
        LetraTema.SISTEMA -> FontFamily.Default
        LetraTema.SERIFA -> FontFamily.Serif
        LetraTema.MAQUINA -> FontFamily.Monospace
        LetraTema.CURSIVA -> FontFamily.Cursive
        null -> null
    }
    val escala = (tema.tamano ?: 100) / 100f
    return base.cada {
        it.copy(
            fontFamily = familia ?: it.fontFamily, fontSize = if (it.fontSize.isSpecified) it.fontSize * escala else it.fontSize,
            lineHeight = if (it.lineHeight.isSpecified) it.lineHeight * escala else it.lineHeight
        )
    }
}

private val EnGoogleSans by lazy { TipografiaBase.cada { it.copy(fontFamily = GoogleSans) } }

fun letraDeLaApp(): Typography = if (PreferenciasVisuales.letra == LetraApp.GOOGLE_SANS) EnGoogleSans else TipografiaBase

private fun Typography.cada(cambiar: (TextStyle) -> TextStyle): Typography {
    val base = this
    fun TextStyle.de() = cambiar(this)
    return copy(
        displayLarge = base.displayLarge.de(), displayMedium = base.displayMedium.de(), displaySmall = base.displaySmall.de(),
        headlineLarge = base.headlineLarge.de(), headlineMedium = base.headlineMedium.de(), headlineSmall = base.headlineSmall.de(),
        titleLarge = base.titleLarge.de(), titleMedium = base.titleMedium.de(), titleSmall = base.titleSmall.de(),
        bodyLarge = base.bodyLarge.de(), bodyMedium = base.bodyMedium.de(), bodySmall = base.bodySmall.de(),
        labelLarge = base.labelLarge.de(), labelMedium = base.labelMedium.de(), labelSmall = base.labelSmall.de()
    )
}
