package com.project.nepantla

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.CompositionLocalProvider
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.os.Build
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import androidx.palette.graphics.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// ---------- Colores de la interfaz tomados de la portada ----------
//
// Flujo: canción actual -> su portada -> color principal (Palette) ->
// esquema de colores -> botones con su color y la portada borrosa de fondo.


// La primera viene de fábrica (Andrew, 27 dic 2026)
enum class LetraApp(val titulo: String) { GOOGLE_SANS("Google Sans"), SISTEMA("Del sistema") }

// Ajustes visuales; el modo se guarda en el teléfono
object PreferenciasVisuales {
    var color by mutableStateOf(ColorApp.CLASICO)
        private set
    // De Clásico y de Vibrante. Los del sistema ya traen la suya
    var intensidad by mutableStateOf(IntensidadColor.FIEL)
        private set
    var duracionTransicionMs = 450
    var tema by mutableStateOf(ModoTema.AUTOMATICO)
        private set
    // Solo cambia algo con el tema oscuro
    var amoled by mutableStateOf(false)
        private set
    // La portada difuminada detrás de la app; sin ella, un fondo liso
    var fondoConPortada by mutableStateOf(true)
        private set

    var animaciones by mutableStateOf(true)
        private set
    // Un tema con su propia letra manda sobre esta
    var letra by mutableStateOf(LetraApp.GOOGLE_SANS)
        private set
    // La mascota
    var ajolote by mutableStateOf(true)
        private set
    // El video de la canción que suena, en el reproductor (VideoCancion.kt)
    var videoCancion by mutableStateOf(true)
        private set

    private var prefs: SharedPreferences? = null

    fun iniciar(context: Context) {
        if (prefs != null) return
        val p = context.getSharedPreferences("nepantla_ajustes", Context.MODE_PRIVATE)
        prefs = p
        TemasUsuario.iniciar(context)
        color = ColorApp.entries.firstOrNull { it.name == p.getString("color_app", null) && it.ordinal !in coloresNoDisponibles(Build.VERSION.SDK_INT) } ?: ColorApp.CLASICO
        intensidad = IntensidadColor.entries.firstOrNull { it.name == p.getString("intensidad_color", null) } ?: IntensidadColor.FIEL
        tema = ModoTema.entries.firstOrNull { it.name == p.getString("tema", null) } ?: ModoTema.AUTOMATICO
        amoled = p.getBoolean("negro_amoled", false)
        fondoConPortada = p.getBoolean("fondo_con_portada", true)
        animaciones = p.getBoolean("animaciones", true)
        ajolote = p.getBoolean("mostrar_ajolote", true)
        videoCancion = p.getBoolean("video_cancion", true)
        letra = LetraApp.entries.firstOrNull { it.name == p.getString("letra_app", null) } ?: LetraApp.GOOGLE_SANS
        aceptoAvanzado = p.getBoolean("acepto_avanzado", false)
    }

    fun cambiarColor(nuevo: ColorApp) {
        // Clásico elige el color de la portada de otra forma: se vuelven a calcular
        if ((nuevo == ColorApp.CLASICO) != (color == ColorApp.CLASICO)) semillasCalculadas.clear()
        color = nuevo
        prefs?.edit()?.putString("color_app", nuevo.name)?.apply()
    }

    fun cambiarIntensidad(nueva: IntensidadColor) {
        intensidad = nueva
        prefs?.edit()?.putString("intensidad_color", nueva.name)?.apply()
    }

    fun cambiarAnimaciones(si: Boolean) {
        animaciones = si
        prefs?.edit()?.putBoolean("animaciones", si)?.apply()
    }

    // Ya leyó el aviso del modo Avanzado: no se repite
    var aceptoAvanzado = false
        private set

    fun aceptarAvanzado(context: Context) {
        aceptoAvanzado = true
        context.getSharedPreferences("nepantla_ajustes", Context.MODE_PRIVATE).edit().putBoolean("acepto_avanzado", true).apply()
    }

    fun cambiarLetra(nueva: LetraApp) {
        letra = nueva
        prefs?.edit()?.putString("letra_app", nueva.name)?.apply()
    }

    fun cambiarAjolote(si: Boolean) {
        ajolote = si
        prefs?.edit()?.putBoolean("mostrar_ajolote", si)?.apply()
    }

    fun cambiarVideoCancion(si: Boolean) {
        videoCancion = si
        prefs?.edit()?.putBoolean("video_cancion", si)?.apply()
    }

    fun cambiarTema(nuevo: ModoTema) {
        tema = nuevo
        prefs?.edit()?.putString("tema", nuevo.name)?.apply()
    }

    fun cambiarAmoled(si: Boolean) {
        amoled = si
        prefs?.edit()?.putBoolean("negro_amoled", si)?.apply()
    }

    fun cambiarFondoConPortada(si: Boolean) {
        fondoConPortada = si
        prefs?.edit()?.putBoolean("fondo_con_portada", si)?.apply()
    }

}

// Colores ya calculados por canción, para no volver a analizar la misma portada
private val semillasCalculadas = java.util.concurrent.ConcurrentHashMap<Long, Int>()
private const val SIN_COLOR = 0

// `todas` = false: solo las que no tenían portada
internal fun olvidarSemillas(todas: Boolean) { if (todas) semillasCalculadas.clear() else semillasCalculadas.values.removeAll { it == SIN_COLOR } }

@Composable
fun TemaDesdePortada(idCancion: Long?, contenido: @Composable () -> Unit) {
    val context = LocalContext.current
    remember { PreferenciasVisuales.iniciar(context) }
    val base = MaterialTheme.colorScheme
    val oscuro = base.background.luminance() < 0.5f

    // Color "semilla" de la portada; null = usar los colores normales del tema
    val color = PreferenciasVisuales.color
    val intensidad = PreferenciasVisuales.intensidad
    val tema = TemasUsuario.elegido
    val deTema = acentoDeTema(oscuro)
    val dePortada by produceState<Color?>(initialValue = null, idCancion, color, deTema == null, Caratulas.version) {
        value = if (idCancion != null && color != ColorApp.SISTEMA && deTema == null) {
            semillaDePortada(context, idCancion)
        } else null
    }

    val semilla = deTema ?: if (color == ColorApp.SISTEMA) semillaDelSistema(context) else dePortada

    // El tema cambia UNA sola vez por canción (animar los colores del tema cuadro por
    // cuadro reconstruía toda la app y la trababa).
    // Botones con el color de la portada y, detrás, la portada borrosa. Sin ella las superficies van sólidas.
    // `base` ya trae las superficies negras si toca (NepantlaTheme)
    val conPortada = PreferenciasVisuales.fondoConPortada
    val esquema = remember(semilla, base, color, intensidad, conPortada, tema) {
        val s = semilla
        if (s == null) base else soloAcentos(s, base, oscuro).let { if (conPortada) superficiesTranslucidas(it) else it }
    }

    val fondoBase = base.background
    CompositionLocalProvider(LocalFondoBase provides fondoBase) {
    MaterialTheme(
        colorScheme = esquema.copy(background = Color.Transparent),
        typography = MaterialTheme.typography,
        shapes = MaterialTheme.shapes
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .drawBehind { drawRect(fondoBase) }
        ) {
            FondoDifuminado(idCancion, fondoBase, oscuro)
            contenido()
        }
    }
    }
}

// Color de fondo real de la app (dentro de TemaDesdePortada el del tema es transparente).
// Las pantallas que abren su propia ventana lo usan para pintar el mismo fondo difuminado.
val LocalFondoBase = compositionLocalOf<Color?> { null }

// Portada actual muy borrosa y oscurecida, con fundido al cambiar de canción
@Composable
internal fun FondoDifuminado(idCancion: Long?, fondoBase: Color, oscuro: Boolean) {
    // Liso: el del tema, que con negro AMOLED es negro puro
    if (!PreferenciasVisuales.fondoConPortada) {
        Box(Modifier.fillMaxSize().background(fondoBase).then(fondoDeTemaEnUso(oscuro, 1f)?.let { Modifier.background(it.fondo) } ?: Modifier))
        return
    }
    val context = LocalContext.current
    val veloBase = if (Build.VERSION.SDK_INT >= 31) 0.55f else 0.75f
    val deTema = fondoDeTemaEnUso(oscuro, veloBase)
    // Se conserva la portada anterior hasta que cargue la nueva (evita parpadeos)
    var portada by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(idCancion) {
        portada = idCancion?.let { Caratulas.cargarMiniatura(context, it) }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(fondoBase)
            .then(deTema?.let { Modifier.background(it.fondo) } ?: Modifier)
    ) {
        Crossfade(
            targetState = portada,
            animationSpec = tween(PreferenciasVisuales.duracionTransicionMs + 200),
            label = "fondoPortada"
        ) { imagen ->
            if (imagen != null) {
                Image(
                    bitmap = imagen,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        // El desenfoque real existe desde Android 12; antes se ve nítida
                        // pero el velo de abajo la oscurece más para que no distraiga.
                        .blur(deTema?.desenfoque ?: 60.dp)
                )
            }
        }
        Box(
            Modifier
                .fillMaxSize()
                .then(
                    if (deTema != null) Modifier.background(deTema.velo)
                    else Modifier.background(if (oscuro) Color.Black.copy(alpha = veloBase) else Color.White.copy(alpha = veloBase))
                )
        )
    }
}

// El negro AMOLED manda sobre el fondo del tema
@Composable
private fun fondoDeTemaEnUso(oscuro: Boolean, velo: Float): FondoTema? {
    val tema = TemasUsuario.elegido
    val texto = MaterialTheme.colorScheme.onSurface
    val negro = oscuro && PreferenciasVisuales.amoled
    return remember(tema, oscuro, texto, velo, negro) { if (negro) null else fondoCompletoDeTema(tema, oscuro, texto, velo) }
}

// El color de la portada de una canción; null = no tiene. Cada una se analiza una sola vez
internal suspend fun semillaDePortada(context: Context, id: Long): Color? {
    val guardado = semillasCalculadas[id]
    if (guardado != null) return if (guardado == SIN_COLOR) null else Color(guardado)
    val calculado = colorDePortada(context, id)
    semillasCalculadas[id] = calculado?.toArgb() ?: SIN_COLOR
    return calculado
}

// Los de TemaDesdePortada, para lo que se dibuja fuera de la app (el widget) o con un tema que no está puesto
internal fun esquemaConPortada(base: ColorScheme, oscuro: Boolean, tema: TemaPropio?, dePortada: Color?, context: Context): ColorScheme {
    val semilla = tema?.paleta(oscuro)?.acento?.let(::Color) ?: (if (PreferenciasVisuales.color == ColorApp.SISTEMA) semillaDelSistema(context) else dePortada) ?: return base
    val conColor = conTema(esquemaDeColor(semilla, base, oscuro), oscuro, tema, semilla) { esquemaDeColor(it, base, oscuro) }
    return base.copy(primary = conColor.primary, onPrimary = conColor.onPrimary)
}

// Saca el color más representativo de la portada
private suspend fun colorDePortada(context: Context, id: Long): Color? {
    // Entrada cromática: cargar() con su tamaño por defecto (320 -> cubeta 512, o la de 1024
    // si ya está en memoria). No cambiar sin revisar muestraSinBajarDe() (M1, Musica.kt).
    val imagen = Caratulas.cargar(context, id) ?: return null
    return withContext(Dispatchers.Default) {
        try {
            var bitmap = imagen.asAndroidBitmap()
            // Palette necesita leer los píxeles; los bitmaps "de hardware" no lo permiten
            if (bitmap.config == Bitmap.Config.HARDWARE) {
                bitmap = bitmap.copy(Bitmap.Config.ARGB_8888, false)
            }
            val paleta = Palette.from(bitmap).maximumColorCount(16).generate()

            // ¿Portada negra, blanca o gris? Se mide el croma real (max − min de RGB) de
            // los colores que ocupan al menos 5 % de la imagen. No se usa la saturación
            // HSV porque en píxeles casi negros el ruido de compresión JPEG (verdoso)
            // da saturaciones altas engañosas.
            // Además: ¿qué PORCENTAJE de la imagen tiene color de verdad? (croma >= 0.18
            // y ni casi negro ni casi blanco). Las imágenes descargadas con compresión
            // suelen dejar un tinte amarillento en una parte chica: si el color real
            // ocupa menos del 10 %, la portada se trata como blanco y negro.
            val total = paleta.swatches.sumOf { it.population }.coerceAtLeast(1)
            val significativos = paleta.swatches.filter { it.population >= total * 0.05 }
            val cromaMax = significativos.maxOfOrNull { croma(it.rgb) } ?: 0f
            val conColor = paleta.swatches
                .filter { croma(it.rgb) >= 0.18f && it.hsl[2] in 0.12f..0.92f }
                .sumOf { it.population }.toFloat() / total
            if (cromaMax < 0.12f || conColor < 0.10f) {
                // Semilla gris pura: el esquema sale monocromático (carbón, grises, hueso)
                val luz = paleta.dominantSwatch?.hsl?.get(2) ?: 0.5f
                return@withContext Color(ColorUtils.HSLToColor(floatArrayOf(0f, 0f, luz)))
            }

            // Motor HCT: la semilla la elige el algoritmo de Material You (Score), que
            // pondera cuánto ocupa cada color y qué tan "usable" es
            if (PreferenciasVisuales.color != ColorApp.CLASICO) {
                semillaHct(bitmap)?.let { return@withContext Color(it) }
            }

            val muestra = paleta.vibrantSwatch
                ?: paleta.lightVibrantSwatch
                ?: paleta.dominantSwatch
                ?: paleta.mutedSwatch
            muestra?.rgb?.let { Color(it) }
        } catch (e: Exception) {
            null
        }
    }
}

// Crea un color con el mismo tono (hue) de la semilla, pero con la
// saturación y luminosidad que se le pidan.
private fun tono(hsl: FloatArray, saturacion: Float, luz: Float, girar: Float = 0f): Color {
    val h = (hsl[0] + girar + 360f) % 360f
    // Semilla neutra (gris): todo el esquema en grises puros, sin inventar color
    val sat = if (hsl[1] < 0.06f) 0f else saturacion
    return Color(ColorUtils.HSLToColor(floatArrayOf(h, sat.coerceIn(0f, 1f), luz.coerceIn(0f, 1f))))
}

// Croma de un color (0 = gris puro, 1 = color puro): diferencia entre el canal mayor y el menor
private fun croma(rgb: Int): Float {
    val r = (rgb shr 16) and 0xFF
    val g = (rgb shr 8) and 0xFF
    val b = rgb and 0xFF
    return (maxOf(r, g, b) - minOf(r, g, b)) / 255f
}

private fun hslDe(semilla: Color): FloatArray {
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(semilla.toArgb(), hsl)
    return hsl
}


// Solo los colores de acento (botones, píldora, mini reproductor); superficies normales
fun soloAcentos(semilla: Color, base: ColorScheme, oscuro: Boolean): ColorScheme {
    val c = esquemaDesdeSemilla(semilla, base, oscuro)
    return base.copy(
        primary = c.primary,
        onPrimary = c.onPrimary,
        primaryContainer = c.primaryContainer,
        onPrimaryContainer = c.onPrimaryContainer,
        secondary = c.secondary,
        onSecondary = c.onSecondary,
        secondaryContainer = c.secondaryContainer,
        onSecondaryContainer = c.onSecondaryContainer,
        tertiary = c.tertiary,
        onTertiary = c.onTertiary,
        tertiaryContainer = c.tertiaryContainer,
        onTertiaryContainer = c.onTertiaryContainer
    )
}

// Superficies semitransparentes para que se vea la portada difuminada detrás.
// Las de diálogos y menús quedan casi sólidas para que se lean bien.
private fun superficiesTranslucidas(e: ColorScheme): ColorScheme = e.copy(
    surface = e.surface.copy(alpha = 0.0f),
    surfaceContainerLowest = e.surfaceContainerLowest.copy(alpha = 0.45f),
    surfaceContainer = e.surfaceContainer.copy(alpha = 0.55f),
    surfaceContainerHighest = e.surfaceContainerHighest.copy(alpha = 0.75f)
)

// Construye un esquema completo a partir de un solo color
fun esquemaDesdeSemilla(semilla: Color, base: ColorScheme, oscuro: Boolean): ColorScheme =
    conNegro(
        conTema(esquemaDeColor(semilla, base, oscuro), oscuro, TemasUsuario.elegido, semilla) { esquemaDeColor(it, base, oscuro) },
        oscuro, PreferenciasVisuales.amoled
    )

internal fun esquemaDeColor(semilla: Color, base: ColorScheme, oscuro: Boolean): ColorScheme {
    val intensidad = PreferenciasVisuales.intensidad
    when (PreferenciasVisuales.color) {
        // La suave es la que usa Android con estos colores
        ColorApp.SISTEMA -> return esquemaHct(semilla, base, oscuro, IntensidadColor.SUAVE)
        ColorApp.VIBRANTE -> return esquemaHct(semilla, base, oscuro, intensidad)
        ColorApp.CLASICO -> {}
    }
    val hsl = hslDe(semilla)
    val s = saturacionClasica(hsl[1], intensidad)

    return if (oscuro) {
        base.copy(
            primary = tono(hsl, s, 0.72f),
            onPrimary = tono(hsl, s, 0.15f),
            primaryContainer = tono(hsl, s * 0.8f, 0.24f),
            onPrimaryContainer = tono(hsl, s, 0.88f),
            secondary = tono(hsl, s * 0.45f, 0.72f),
            onSecondary = tono(hsl, s * 0.45f, 0.15f),
            secondaryContainer = tono(hsl, s * 0.4f, 0.22f),
            onSecondaryContainer = tono(hsl, s * 0.4f, 0.88f),
            tertiary = tono(hsl, s * 0.6f, 0.72f, girar = 60f),
            onTertiary = tono(hsl, s * 0.6f, 0.15f, girar = 60f),
            tertiaryContainer = tono(hsl, s * 0.5f, 0.24f, girar = 60f),
            onTertiaryContainer = tono(hsl, s * 0.5f, 0.88f, girar = 60f),
            background = tono(hsl, 0.15f, 0.06f),
            surface = tono(hsl, 0.15f, 0.06f),
            surfaceContainerLowest = tono(hsl, 0.15f, 0.04f),
            surfaceContainerLow = tono(hsl, 0.15f, 0.08f),
            surfaceContainer = tono(hsl, 0.15f, 0.10f),
            surfaceContainerHigh = tono(hsl, 0.15f, 0.13f),
            surfaceContainerHighest = tono(hsl, 0.15f, 0.16f),
            surfaceVariant = tono(hsl, 0.15f, 0.18f),
            onSurfaceVariant = tono(hsl, 0.12f, 0.78f)
        )
    } else {
        base.copy(
            primary = tono(hsl, s, 0.38f),
            onPrimary = Color.White,
            primaryContainer = tono(hsl, s * 0.8f, 0.86f),
            onPrimaryContainer = tono(hsl, s, 0.12f),
            secondary = tono(hsl, s * 0.45f, 0.40f),
            onSecondary = Color.White,
            secondaryContainer = tono(hsl, s * 0.4f, 0.88f),
            onSecondaryContainer = tono(hsl, s * 0.4f, 0.12f),
            tertiary = tono(hsl, s * 0.6f, 0.40f, girar = 60f),
            onTertiary = Color.White,
            tertiaryContainer = tono(hsl, s * 0.5f, 0.88f, girar = 60f),
            onTertiaryContainer = tono(hsl, s * 0.5f, 0.12f, girar = 60f),
            background = tono(hsl, 0.2f, 0.98f),
            surface = tono(hsl, 0.2f, 0.98f),
            surfaceContainerLowest = Color.White,
            surfaceContainerLow = tono(hsl, 0.2f, 0.96f),
            surfaceContainer = tono(hsl, 0.2f, 0.94f),
            surfaceContainerHigh = tono(hsl, 0.2f, 0.92f),
            surfaceContainerHighest = tono(hsl, 0.2f, 0.90f),
            surfaceVariant = tono(hsl, 0.2f, 0.88f),
            onSurfaceVariant = tono(hsl, 0.15f, 0.30f)
        )
    }
}

// Color principal de la portada de una canción, para pintar una pantalla o unos
// íconos con ella (null mientras carga o si no tiene portada). Usa la misma memoria
// que el tema, así que cada portada se analiza una sola vez.
@Composable
fun rememberSemillaPortada(id: Long?, siempreLaSuya: Boolean = false): Color? {
    val context = LocalContext.current
    // Con los colores del sistema, todas las pantallas llevan el mismo
    if (!siempreLaSuya) acentoDeTema(MaterialTheme.colorScheme.onSurface.luminance() > 0.5f)?.let { return it }
    if (!siempreLaSuya && PreferenciasVisuales.color == ColorApp.SISTEMA) return semillaDelSistema(context)
    val semilla by produceState<Color?>(initialValue = id?.let { semillasCalculadas[it] }?.takeIf { it != SIN_COLOR }?.let { Color(it) }, id, PreferenciasVisuales.color, Caratulas.version) {
        value = if (id == null) null else semillaDePortada(context, id)
    }
    return semilla
}
