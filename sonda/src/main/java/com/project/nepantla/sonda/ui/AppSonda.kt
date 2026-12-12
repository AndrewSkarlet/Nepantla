package com.project.nepantla.sonda.ui

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.project.nepantla.sonda.BuildConfig

/** Raíz de la interfaz de la Sonda. */
@Composable
fun AppSonda() {
    Scaffold { relleno ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(relleno)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Nepantla Sonda ${BuildConfig.VERSION_SONDA}", style = MaterialTheme.typography.headlineSmall)
            Text(
                "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                "Mapea el audio del teléfono y genera un informe. No reproduce sonido audible: " +
                    "todo lo que se escribe en un stream es silencio y no se cambia el volumen.",
                style = MaterialTheme.typography.bodySmall,
            )
            TarjetaAcceso()
        }
    }
}
