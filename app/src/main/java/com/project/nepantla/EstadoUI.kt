package com.project.nepantla

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

// Pedidos de una pantalla a la estructura general de la app (NepantlaApp)
object EstadoUI {
    // true mientras Biblioteca está en modo selección: se esconden el mini
    // reproductor y la barra de pestañas para dar lugar al panel de acciones
    var seleccionActiva by mutableStateOf(false)

    // Íconos de la barra de notificaciones que pide la pantalla actual
    // (true = claros, false = oscuros, null = los del tema)
    var iconosClarosPedidos by mutableStateOf<Boolean?>(null)
}
