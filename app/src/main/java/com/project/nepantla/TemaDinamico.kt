package com.project.nepantla

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.os.Build
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.lerp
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
// esquema de colores -> se aplica según el modo elegido en Ajustes.

enum class ModoColor(val titulo: String, val descripcion: String) {
    DIFUMINADA("Portada difuminada", "Botones con el color de la portada y la portada borrosa de fondo"),
    SUTIL("Sutil", "Solo botones, píldora y mini reproductor toman el color de la portada"),
    DEGRADADO("Degradado", "El color de la portada baja desde arriba y se desvanece"),
    COMPLETO("Completo", "Toda la interfaz se tiñe con el color de la portada"),
    APAGADO("Apagado", "Solo los colores de Material You de tu fondo de pantalla")
}

// Motor y estilo con el que se arma el esquema a partir de la portada
enum class EstiloColor(val titulo: String, val descripcion: String) {
    CLASICO("Clásico", "El de siempre: un color de la portada, ajustado para que todo se lea bien"),
    TONAL("HCT · Tonal", "Material You: tonos suaves y parejos del color principal de la portada"),
    FIEL("HCT · Fiel", "Respeta el color exacto de la portada en botones y contenedores"),
    CONTENIDO("HCT · Contenido", "Como Fiel, pero también lleva los colores secundarios de la portada"),
    VIBRANTE("HCT · Vibrante", "Más saturado y llamativo"),
    EXPRESIVO("HCT · Expresivo", "Gira el tono: acentos que contrastan con la portada")
}

// Ajustes visuales; el modo se guarda en el teléfono
object PreferenciasVisuales {
    var modo by mutableStateOf(ModoColor.DIFUMINADA)
        private set
    var estilo by mutableStateOf(EstiloColor.CLASICO)
        private set
    var duracionTransicionMs = 450

    private var prefs: SharedPreferences? = null

    fun iniciar(context: Context) {
        if (prefs != null) return
        val p = context.getSharedPreferences("nepantla_ajustes", Context.MODE_PRIVATE)
        prefs = p
        p.getString("modoColor", null)
            ?.let { nombre -> ModoColor.entries.firstOrNull { it.name == nombre } }
            ?.let { modo = it }
        p.getString("estiloColor", null)
            ?.let { nombre -> EstiloColor.entries.firstOrNull { it.name == nombre } }
            ?.let { estilo = it }
    }

    fun cambiarEstilo(nuevo: EstiloColor) {
        // El motor HCT elige la semilla de otra forma: se recalculan las portadas
        if ((nuevo == EstiloColor.CLASICO) != (estilo == EstiloColor.CLASICO)) semillasCalculadas.clear()
        estilo = nuevo
        prefs?.edit()?.putString("estiloColor", nuevo.name)?.apply()
    }

    fun cambiarModo(nuevo: ModoColor) {
        modo = nuevo
        prefs?.edit()?.putString("modoColor", nuevo.name)?.apply()
    }
}

// Colores ya calculados por canción, para no volver a analizar la misma portada
private val semillasCalculadas = java.util.concurrent.ConcurrentHashMap<Long, Int>()
private const val SIN_COLOR = 0

@Composable
fun TemaDesdePortada(idCancion: Long?, contenido: @Composable () -> Unit) {
    val context = LocalContext.current
    remember { PreferenciasVisuales.iniciar(context) }
    val modo = PreferenciasVisuales.modo
    val base = MaterialTheme.colorScheme
    val oscuro = base.background.luminance() < 0.5f

    // Color "semilla" de la portada; null = usar los colores normales del tema
    val estilo = PreferenciasVisuales.estilo
    val semilla by produceState<Color?>(initialValue = null, idCancion, modo, estilo) {
        value = if (modo != ModoColor.APAGADO && idCancion != null) {
            val guardado = semillasCalculadas[idCancion]
            if (guardado != null) {
                if (guardado == SIN_COLOR) null else Color(guardado)
            } else {
                val calculado = colorDePortada(context, idCancion)
                semillasCalculadas[idCancion] = calculado?.toArgb() ?: SIN_COLOR
                calculado
            }
        } else null
    }

    // El tema cambia UNA sola vez por canción (animar los colores del tema cuadro por
    // cuadro reconstruía toda la app y la trababa).
    val esquema = remember(semilla, base, modo, estilo) {
        val s = semilla
        when {
            s == null || modo == ModoColor.APAGADO -> base
            modo == ModoColor.COMPLETO -> esquemaDesdeSemilla(s, base, oscuro)
            modo == ModoColor.DIFUMINADA -> superficiesTranslucidas(soloAcentos(s, base, oscuro))
            else -> soloAcentos(s, base, oscuro) // SUTIL y DEGRADADO
        }
    }

    // Color que se anima en el fondo (solo en la etapa de dibujo: muy barato)
    val colorFondo = when (modo) {
        ModoColor.COMPLETO -> esquema.background
        ModoColor.DEGRADADO -> semilla?.let { acentoDeFondo(it, oscuro) } ?: base.background
        else -> base.background
    }
    var fondoAnterior by remember { mutableStateOf(colorFondo) }
    var fondoNuevo by remember { mutableStateOf(colorFondo) }
    val avance = remember { Animatable(1f) }

    LaunchedEffect(colorFondo) {
        if (colorFondo == fondoNuevo) return@LaunchedEffect
        // Si llega un cambio a media transición, parte del color que se ve ahora
        fondoAnterior = lerp(fondoAnterior, fondoNuevo, avance.value)
        fondoNuevo = colorFondo
        avance.snapTo(0f)
        avance.animateTo(1f, tween(PreferenciasVisuales.duracionTransicionMs))
    }

    val fondoBase = base.background
    MaterialTheme(
        colorScheme = esquema.copy(background = Color.Transparent),
        typography = MaterialTheme.typography,
        shapes = MaterialTheme.shapes
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .drawBehind {
                    val actual = lerp(fondoAnterior, fondoNuevo, avance.value)
                    when (modo) {
                        ModoColor.DEGRADADO -> {
                            drawRect(fondoBase)
                            drawRect(
                                Brush.verticalGradient(
                                    0f to actual,
                                    0.55f to fondoBase
                                )
                            )
                        }
                        else -> drawRect(if (modo == ModoColor.COMPLETO) actual else fondoBase)
                    }
                }
        ) {
            if (modo == ModoColor.DIFUMINADA) {
                FondoDifuminado(idCancion, fondoBase, oscuro)
            }
            contenido()
        }
    }
}

// Portada actual muy borrosa y oscurecida, con fundido al cambiar de canción
@Composable
private fun FondoDifuminado(idCancion: Long?, fondoBase: Color, oscuro: Boolean) {
    val context = LocalContext.current
    // Se conserva la portada anterior hasta que cargue la nueva (evita parpadeos)
    var portada by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(idCancion) {
        portada = idCancion?.let { Caratulas.cargarMiniatura(context, it) }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(fondoBase)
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
                        .blur(60.dp)
                )
            }
        }
        val veloBase = if (Build.VERSION.SDK_INT >= 31) 0.55f else 0.75f
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    if (oscuro) Color.Black.copy(alpha = veloBase)
                    else Color.White.copy(alpha = veloBase)
                )
        )
    }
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
            if (PreferenciasVisuales.estilo != EstiloColor.CLASICO) {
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

// Color de la parte alta del degradado
private fun acentoDeFondo(semilla: Color, oscuro: Boolean): Color {
    val hsl = hslDe(semilla)
    val s = hsl[1].coerceIn(0.35f, 0.85f)
    return if (oscuro) tono(hsl, s * 0.8f, 0.22f) else tono(hsl, s * 0.6f, 0.85f)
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
fun esquemaDesdeSemilla(semilla: Color, base: ColorScheme, oscuro: Boolean): ColorScheme {
    val estilo = PreferenciasVisuales.estilo
    if (estilo != EstiloColor.CLASICO) return esquemaHct(semilla, base, oscuro, estilo)
    val hsl = hslDe(semilla)
    val s = hsl[1].coerceIn(0.35f, 0.85f) // Evita colores muy grises o muy chillones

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
fun rememberSemillaPortada(id: Long?): Color? {
    val context = LocalContext.current
    val semilla by produceState<Color?>(initialValue = id?.let { semillasCalculadas[it] }?.takeIf { it != SIN_COLOR }?.let { Color(it) }, id, PreferenciasVisuales.estilo) {
        value = if (id == null) null else {
            val guardado = semillasCalculadas[id]
            if (guardado != null) {
                if (guardado == SIN_COLOR) null else Color(guardado)
            } else {
                val calculado = colorDePortada(context, id)
                semillasCalculadas[id] = calculado?.toArgb() ?: SIN_COLOR
                calculado
            }
        }
    }
    return semilla
}
