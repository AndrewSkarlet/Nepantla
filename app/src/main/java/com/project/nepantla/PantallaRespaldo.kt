package com.project.nepantla

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ---------- Ajustes › Respaldo ----------

private fun fecha(ms: Long): String = DateFormat.getDateTimeInstance(DateFormat.LONG, DateFormat.SHORT).format(Date(ms))

@Composable
internal fun AjustesRespaldo() {
    val context = LocalContext.current
    val alcance = rememberCoroutineScope()
    // Lo que se está haciendo; mientras tanto no se empieza otra cosa
    var ocupado by remember { mutableStateOf<String?>(null) }
    var listo by remember { mutableStateOf<RespaldoListo?>(null) }
    val antes = remember { RespaldosNep.fechaDeAntes(context) }
    fun avisar(t: String) = Toast.makeText(context, t, Toast.LENGTH_LONG).show()

    fun abrir(leer: suspend () -> Pair<LecturaNep, RespaldoListo?>) {
        if (ocupado != null) return
        ocupado = "Leyendo el respaldo…"
        alcance.launch {
            val (lectura, abierto) = leer()
            ocupado = null
            if (abierto != null) listo = abierto else avisar(textoDeError(lectura))
        }
    }

    // Con un tipo conocido, Android le agregaría otra extensión
    val guardar = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null && ocupado == null) {
            ocupado = "Guardando…"
            alcance.launch {
                val r = RespaldosNep.guardar(context, uri)
                ocupado = null
                avisar(if (r != null) "Respaldo guardado: ${resumenDeRespaldo(r)}" else "No se pudo guardar el respaldo. Si quedó un archivo, no sirve")
            }
        }
    }
    val elegir = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) abrir { RespaldosNep.abrir(context, uri) }
    }

    TarjetaAjolote(AJOLOTE, "Tu Nepantla en un archivo", ocupado ?: "Favoritas, listas, historial, ajustes y temas. No tu música.", enFila = true, anchoDibujo = 104.dp)
    Column(Modifier.padding(horizontal = 16.dp, vertical = MARGEN_DE_BLOQUE), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BotonGrande("Guardar un respaldo", habilitado = ocupado == null) { guardar.launch("Nepantla ${SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())}$EXTENSION_NEP") }
        // Ninguna app de archivos conoce el tipo de un .nep
        BotonTonal("Restaurar un respaldo", habilitado = ocupado == null) { elegir.launch(arrayOf("*/*")) }
    }
    RespaldoSolo()
    if (antes != null) SeccionDeFilas("Por si te arrepientes") {
        fila("deshacer") {
            FilaAjuste(
                "Deshacer la última restauración", "Vuelve a como estaba todo el ${fecha(antes)}", icono = R.drawable.ic_restablecer, habilitada = ocupado == null,
                onClick = { abrir { RespaldosNep.abrirAntes(context) } }
            )
        }
    }
    TarjetaFuncion("Qué guarda") {
        Parrafo("Tus ajustes, ecualizadores, favoritos, puntuaciones, velocidades por canción, listas, historial, estaciones de radio, audiolibros con sus marcas y dónde ibas, y el BPM y la tonalidad que corregiste a mano.")
        Parrafo("También tu nombre y tu foto de perfil, y las imágenes que pusiste a listas y artistas.")
    }
    TarjetaFuncion("Qué no guarda") {
        Parrafo("Tu música, las carpetas elegidas, la fila de reproducción, MusicBrainz y los teléfonos conectados. En otro teléfono, elige primero tus carpetas y después restaura.")
        Parrafo("El archivo no va cifrado: quien lo abra puede ver los nombres y carpetas de esas canciones, tu historial y los nombres de tus audífonos.")
    }

    listo?.let { l ->
        val r = l.respaldo
        DialogoPregunta(
            "¿Restaurar este respaldo?",
            listOf(
                "Del ${fecha(r.creado)}: ${resumenDeRespaldo(r)}.",
                textoDeEmparejadas(r.canciones.size, l.emparejadas.faltan),
                "Reemplaza lo que tienes ahora. La música se detiene y Nepantla se vuelve a abrir. Después podrás deshacerlo aquí."
            ).filter { it.isNotEmpty() }.joinToString("\n\n"),
            "Restaurar", "Cancelar", onRechazar = { listo = null; RespaldosNep.descartar(l) }
        ) {
            listo = null
            ocupado = "Restaurando…"
            alcance.launch {
                // Si sale bien, la app se cierra y se abre: solo se sigue de aquí si falló
                RespaldosNep.restaurar(context, l)
                ocupado = null
                avisar("No se pudo restaurar. No se cambió nada")
            }
        }
    }
}

// Cada cuánto, en qué carpeta y cuántos se quedan. Sin carpeta no se enciende: no habría dónde guardarlo
@Composable
private fun RespaldoSolo() {
    val context = LocalContext.current
    val alcance = rememberCoroutineScope()
    val auto = RespaldoAutomatico
    var cada by remember { mutableStateOf(auto.cada(context)) }
    var conservar by remember { mutableStateOf(auto.conservar(context)) }
    var carpeta by remember { mutableStateOf(auto.carpeta(context)) }
    var ultimo by remember { mutableStateOf(auto.ultimo(context)) }
    var fallo by remember { mutableStateOf(auto.fallo(context)) }
    var haciendo by remember { mutableStateOf(false) }
    // Lo que se tocó antes de tener carpeta: se enciende al elegirla
    var pendiente by rememberSaveable { mutableStateOf<CadaCuanto?>(null) }

    fun hacer(si: suspend () -> Boolean) {
        if (haciendo) return
        haciendo = true
        alcance.launch {
            si()
            haciendo = false
            ultimo = auto.ultimo(context)
            fallo = auto.fallo(context)
        }
    }
    fun poner(nuevo: CadaCuanto?) {
        cada = nuevo
        auto.cambiarCada(context, nuevo)
        if (nuevo != null) hacer { auto.siToca(context.applicationContext) } else fallo = false
    }
    val elegir = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { arbol ->
        if (arbol != null) {
            if (auto.elegirCarpeta(context, arbol)) {
                carpeta = arbol
                (pendiente ?: cada)?.let(::poner)
            } else Toast.makeText(context, "Android no dejó guardar en esa carpeta. Prueba con otra", Toast.LENGTH_LONG).show()
        }
        pendiente = null
    }

    TarjetaFuncion(
        "Respaldo automático",
        when {
            haciendo -> "Guardando…"
            cada == null -> "Nepantla puede guardar uno solo, cada cierto tiempo, en la carpeta que escojas."
            carpeta == null -> "Falta elegir la carpeta."
            fallo -> "El último intento falló. Revisa que la carpeta siga ahí y que haya espacio."
            else -> (ultimo?.let { "El último, el ${fecha(it)}. " } ?: "") + "Android escoge el momento. Si reinicias el teléfono, sigue al abrir Nepantla."
        }
    ) {
        GrupoConDesactivado(CadaCuanto.entries.map { Opcion(it.titulo) }, cada?.ordinal ?: -1) { i ->
            val nuevo = CadaCuanto.entries.getOrNull(i)
            if (nuevo != null && carpeta == null) { pendiente = nuevo; elegir.launch(null) } else poner(nuevo)
        }
    }
    if (cada != null) {
        TarjetaFuncion("Cuántos conservar", "Al pasar de ahí se borra el automático más antiguo. Los que guardas tú no se tocan.") {
            GrupoConectado(CUANTOS_CONSERVAR.map { "$it" }, CUANTOS_CONSERVAR.indexOf(conservar), {
                conservar = CUANTOS_CONSERVAR[it]
                auto.cambiarConservar(context, conservar)
            }, fondoSinElegir = colorSobreTarjeta())
        }
        GrupoDeFilas {
            fila("carpeta") { FilaQueAbre("Carpeta", carpeta?.let(auto::nombreDeCarpeta) ?: "Sin elegir", R.drawable.ic_folder) { elegir.launch(carpeta) } }
            fila("ahora") {
                FilaAjuste("Hacer uno ahora", if (haciendo) "Guardando…" else "Cuenta como el de esta vez", icono = R.drawable.ic_file_download, habilitada = !haciendo && carpeta != null, onClick = { hacer { auto.ahora(context) } })
            }
        }
    }
}
