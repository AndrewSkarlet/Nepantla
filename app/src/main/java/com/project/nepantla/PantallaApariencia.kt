package com.project.nepantla

import androidx.compose.ui.platform.LocalContext
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import android.widget.Toast
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp

// ---------- Ajustes › Apariencia (Interfaz 1.2.0 #15) ----------

@Composable
internal fun AjustesApariencia(onTemas: () -> Unit) {
    val visuales = PreferenciasVisuales

    val context = LocalContext.current
    var eligiendoLetra by remember { mutableStateOf(false) }
    val c = MaterialTheme.colorScheme
    val fondo = LocalFondoBase.current ?: c.background
    val estado = LocalEstadoReproductor.current
    // Los colores de verdad: cambia al momento con lo que se elige abajo
    MuestraDelReproductor(c.copy(background = fondo), "Vista previa de los colores", Modifier.padding(horizontal = 16.dp, vertical = MARGEN_DE_BLOQUE)) {
        FondoDifuminado(estado?.let { it.idPortada ?: it.idActual }, fondo, c.onSurface.luminance() > 0.5f)
    }

    TituloSeccion("Tema")
    // El puesto primero, y unos cuantos más. Todos, en su página
    val elegido = TemasUsuario.elegido
    val algunos = remember(elegido, TemasUsuario.guardados) { (listOfNotNull(elegido) + null + TemasUsuario.todos()).distinctBy { it?.clave }.take(7) }
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(algunos, key = { it?.clave ?: "ninguno" }) { t -> MiniaturaDeTema(t, Modifier.width(112.dp)) { ponerTema(context, t) } }
    }
    GrupoDeFilas { fila("temas") { FilaQueAbre("Ver todos los temas", "Crear, abrir y compartir", R.drawable.ic_sparkle, onTemas) } }

    TituloSeccion("Luz")
    val soloNoche = elegido?.modo == ModoDeTema.NOCHE
    // Con un tema que es siempre de noche, esto se ve pero no responde: manda «Modo claro»
    GrupoConectado(
        opciones = ModoTema.entries.map { it.titulo }, seleccion = modoEnUso().ordinal,
        deshabilitadas = if (soloNoche) ModoTema.entries.indices.toSet() else emptySet(),
        onSeleccion = { visuales.cambiarTema(ModoTema.entries[it]) }, modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = MARGEN_DE_BLOQUE)
    )
    GrupoDeFilas {
        // De día no cambia nada
        if (soloNoche) fila("claro") { InterruptorModoClaro() }
        if (modoEnUso() != ModoTema.DIA) fila("negro") {
            FilaInterruptor("Negro AMOLED", detalleNegroAmoled(visuales.fondoConPortada), visuales.amoled, icono = R.drawable.ic_moon) { visuales.cambiarAmoled(it) }
        }
    }

    TituloSeccion("Color")
    // Los colores los pone el tema: esto se ve, pero no responde hasta quitarlo
    Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = MARGEN_DE_BLOQUE), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        GrupoConectado(
            opciones = ColorApp.entries.map { it.titulo }, seleccion = visuales.color.ordinal,
            deshabilitadas = if (elegido != null) ColorApp.entries.indices.toSet() else coloresNoDisponibles(Build.VERSION.SDK_INT),
            onSeleccion = { visuales.cambiarColor(ColorApp.entries[it]) }
        )
        if (visuales.color != ColorApp.SISTEMA) GrupoConectado(
            opciones = IntensidadColor.entries.map { it.titulo }, seleccion = visuales.intensidad.ordinal,
            deshabilitadas = if (elegido != null) IntensidadColor.entries.indices.toSet() else emptySet(),
            onSeleccion = { visuales.cambiarIntensidad(IntensidadColor.entries[it]) }
        )
        Text(
            if (elegido != null) "Los colores los pone el tema «${elegido.nombre}»." else visuales.color.ayuda,
            style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp)
        )
        if (elegido != null) BotonTonal("Quitar el tema") { ponerTema(context, null) }
    }

    SeccionDeFilas("Detalles") {
        fila("letra") {
            FilaAjuste("Letra", if (elegido != null && (elegido.letra != null || elegido.fuente != null)) "Ahora manda la del tema «${elegido.nombre}»" else visuales.letra.titulo, icono = R.drawable.ic_edit, onClick = { eligiendoLetra = true }) {
                Icon(painterResource(R.drawable.ic_chevron_right), null, tint = c.onSurfaceVariant)
            }
        }
        fila("fondo") {
            FilaInterruptor(
                "Portada de fondo",
                if (visuales.fondoConPortada) "La portada de lo que suena, difuminada detrás de la app" else "Apagada: un fondo liso",
                visuales.fondoConPortada, icono = R.drawable.ic_image
            ) { visuales.cambiarFondoConPortada(it) }
        }
        fila("animaciones") {
            FilaInterruptor("Animaciones", "Formas, barras y portadas. Apágalas para ahorrar batería", visuales.animaciones, icono = R.drawable.ic_sparkle) { visuales.cambiarAnimaciones(it) }
        }
        fila("ligera") {
            FilaInterruptor("Portada ligera", "En el reproductor, una sola imagen con degradados, sin desenfoque. Para teléfonos modestos", AjustesAudio.portadaLigera, icono = R.drawable.ic_speed) {
                AjustesAudio.cambiarPortadaLigera(it)
            }
        }
        fila("ajolote") {
            FilaInterruptor("Mostrar al ajolote", "En avisos, en Ajustes y en pantallas vacías", visuales.ajolote, icono = R.drawable.ic_ajolote) { visuales.cambiarAjolote(it) }
        }
    }
    if (eligiendoLetra) HojaConTitulo("Letra", "La de toda la app", onCerrar = { eligiendoLetra = false }) {
        GrupoConectado(LetraApp.entries.map { it.titulo }, visuales.letra.ordinal, { visuales.cambiarLetra(LetraApp.entries[it]) })
        Text(
            if (elegido != null && (elegido.letra != null || elegido.fuente != null)) "El tema «${elegido.nombre}» trae su propia letra: esta se verá al quitarlo."
            else if (visuales.letra == LetraApp.GOOGLE_SANS) "Los alfabetos que no tiene, como el japonés o el árabe, se ven con la letra de tu teléfono."
            else "La letra que tenga tu teléfono.",
            style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant, modifier = Modifier.padding(start = 8.dp, top = 10.dp)
        )
    }
}

// null: Nepantla Expresive
internal fun ponerTema(context: android.content.Context, t: TemaPropio?) { if (t?.clave != TemasUsuario.elegido?.clave) CambioDeTema.con(context) { TemasUsuario.elegir(t) } }

// Cómo pedir el permiso de ver videos, o null si ya está
@Composable
internal fun rememberPermisoDeVideo(): (() -> Unit)? {
    val context = LocalContext.current
    var falta by remember(VideosPortada.version) { mutableStateOf(faltaPermisoDeVideo(context)) }
    val pedir = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        VideosPortada.alAbrir(context)
        falta = faltaPermisoDeVideo(context)
        if (falta) Toast.makeText(context, "Sin el permiso se verá la portada normal", Toast.LENGTH_SHORT).show()
    }
    return if (falta) ({ pedir.launch(android.Manifest.permission.READ_MEDIA_VIDEO) }) else null
}
