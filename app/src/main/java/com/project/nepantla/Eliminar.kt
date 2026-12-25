package com.project.nepantla

import android.app.Activity
import android.app.RecoverableSecurityException
import android.os.Build
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext

// Devuelve una función para eliminar canciones del teléfono. Nunca borra sin
// confirmación: en Android 11+ aparece el aviso del sistema ("¿Permitir que
// Nepantla elimine…?"); en versiones anteriores, un aviso propio.
@Composable
fun rememberEliminador(onListo: () -> Unit = {}): (List<Cancion>) -> Unit {
    val context = LocalContext.current
    val onListoActual by rememberUpdatedState(onListo)
    var pendientes by remember { mutableStateOf<List<Cancion>?>(null) }

    fun terminado(cuantas: Int) {
        EstadoUI.versionBiblioteca++
        onListoActual()
        Toast.makeText(
            context,
            if (cuantas == 1) "Se eliminó 1 pista" else "Se eliminaron $cuantas pistas",
            Toast.LENGTH_SHORT
        ).show()
    }

    var cuantasPedidas by remember { mutableStateOf(0) }
    val lanzador = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) terminado(cuantasPedidas)
    }

    // Android 10 o menos: confirmación propia antes de borrar
    pendientes?.let { lista ->
        DialogoPregunta(
            if (lista.size == 1) "¿Eliminar 1 pista?" else "¿Eliminar ${lista.size} pistas?",
            "Los archivos se borrarán del teléfono. Esto no se puede deshacer.",
            "Eliminar", "Cancelar", peligro = true, onRechazar = { pendientes = null }
        ) {
            pendientes = null
            try {
                lista.forEach { context.contentResolver.delete(it.uri, null, null) }
                terminado(lista.size)
            } catch (e: Exception) {
                if (Build.VERSION.SDK_INT >= 29 && e is RecoverableSecurityException) {
                    cuantasPedidas = lista.size
                    lanzador.launch(IntentSenderRequest.Builder(e.userAction.actionIntent.intentSender).build())
                } else {
                    Toast.makeText(context, "No se pudieron eliminar los archivos", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    return { pedidas ->
        // Las de otro teléfono se borran allá: el panel ya no lo ofrece, salvo que vayan mezcladas con las de aquí
        val deAqui = pedidas.filterNot { com.project.nepantla.red.esUriRemota(it.uri) }
        if (deAqui.size < pedidas.size) Toast.makeText(context, "Las canciones de otro teléfono no se borran desde aquí", Toast.LENGTH_LONG).show()
        // Una pista de un disco en un solo archivo no se puede borrar sola, y borrar el archivo se llevaría las demás
        val todas = deAqui.filter { it.tramo == null }
        if (todas.size < deAqui.size) {
            Toast.makeText(context, "Esa música es parte de un disco guardado en un solo archivo: no se borra por pistas", Toast.LENGTH_LONG).show()
        }
        // Las de carpetas elegidas (fuera de MediaStore) se leen con permiso de solo lectura
        val canciones = todas.filterNot { UrisCanciones.esPropia(it.id) }
        if (canciones.size < todas.size) {
            Toast.makeText(context, "Los archivos de las carpetas elegidas (APE, WavPack, DSD…) no se borran desde Nepantla", Toast.LENGTH_LONG).show()
        }
        if (canciones.isNotEmpty()) {
            if (Build.VERSION.SDK_INT >= 30) {
                try {
                    val pedido = MediaStore.createDeleteRequest(context.contentResolver, canciones.map { it.uri })
                    cuantasPedidas = canciones.size
                    lanzador.launch(IntentSenderRequest.Builder(pedido.intentSender).build())
                } catch (e: Exception) {
                    Toast.makeText(context, "No se pudieron eliminar los archivos", Toast.LENGTH_SHORT).show()
                }
            } else {
                pendientes = canciones
            }
        }
    }
}
