package com.project.nepantla

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

// ---------- Lo leído de los archivos, para los filtros avanzados ----------
//
// MediaStore no da el formato real, la frecuencia de muestreo ni si hay portada. Desde 0.27.0 los lee Core
// con el resto de las etiquetas (FuenteBaseDatos) y salen de la base: un archivo que cambia se vuelve a leer.
object AnalisisArchivos {
    @Volatile private var perfiles: Map<Long, PerfilArchivo> = emptyMap()

    // Cambia cada tanto mientras se lee: las pantallas vuelven a filtrar
    var version by mutableIntStateOf(0)
        private set

    // (hechos, total) mientras se leen los archivos; null si no queda ninguno
    var progreso by mutableStateOf<Pair<Int, Int>?>(null)

    fun perfiles(): Map<Long, PerfilArchivo> = perfiles

    fun publicar(nuevos: Map<Long, PerfilArchivo>) {
        perfiles = nuevos
        version++
    }
}
