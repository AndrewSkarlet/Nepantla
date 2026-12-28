package com.project.nepantla

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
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

    SeccionDeFilas("Archivo .nep") {
        fila("guardar") {
            FilaAjuste("Guardar un respaldo", ocupado ?: "Tú eliges dónde se guarda", icono = R.drawable.ic_file_upload, habilitada = ocupado == null, onClick = {
                guardar.launch("Nepantla ${SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())}$EXTENSION_NEP")
            })
        }
        fila("restaurar") {
            FilaAjuste("Restaurar un respaldo", "Antes de cambiar nada te digo qué trae", icono = R.drawable.ic_file_download, habilitada = ocupado == null, onClick = {
                // Ninguna app de archivos conoce el tipo de un .nep
                elegir.launch(arrayOf("*/*"))
            })
        }
        if (antes != null) fila("deshacer") {
            FilaAjuste(
                "Deshacer la última restauración", "Vuelve a como estaba todo el ${fecha(antes)}", icono = R.drawable.ic_restablecer, habilitada = ocupado == null,
                onClick = { abrir { RespaldosNep.abrirAntes(context) } }
            )
        }
    }
    TarjetaFuncion("Qué guarda") {
        Parrafo("Tus ajustes, ecualizadores, favoritos, puntuaciones, velocidades por canción, listas, historial, estaciones de radio, audiolibros marcados, y el BPM y la tonalidad que corregiste a mano.")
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
