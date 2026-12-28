package com.project.nepantla

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

// Orden y tamaño de cuadrícula de cada sección de Biblioteca (se recuerdan)
object PreferenciasBiblioteca {
    private var prefs: SharedPreferences? = null

    private var ordenAlbumes by mutableStateOf(OrdenBiblioteca())
    private var ordenCanciones by mutableStateOf(OrdenBiblioteca())
    private var ordenArtistas by mutableStateOf(OrdenBiblioteca())
    private var colAlbumes by mutableIntStateOf(2)
    private var colCanciones by mutableIntStateOf(3)
    private var colArtistas by mutableIntStateOf(3)

    fun iniciar(context: Context) {
        if (prefs != null) return
        val p = context.getSharedPreferences("nepantla_biblioteca", Context.MODE_PRIVATE)
        prefs = p
        ordenAlbumes = OrdenBiblioteca.deTexto(p.getString("orden_albumes", null))
        ordenCanciones = OrdenBiblioteca.deTexto(p.getString("orden_canciones", null))
        ordenArtistas = OrdenBiblioteca.deTexto(p.getString("orden_artistas", null))
        colAlbumes = p.getInt("col_albumes", 2).coerceIn(COLUMNAS_MIN, COLUMNAS_MAX_ALBUMES)
        colCanciones = p.getInt("col_canciones", 3).coerceIn(COLUMNAS_MIN, COLUMNAS_MAX)
        colArtistas = p.getInt("col_artistas", 3).coerceIn(COLUMNAS_MIN, COLUMNAS_MAX)
    }

    fun orden(s: SeccionBiblioteca) = when (s) {
        SeccionBiblioteca.ALBUMES -> ordenAlbumes
        SeccionBiblioteca.CANCIONES -> ordenCanciones
        SeccionBiblioteca.ARTISTAS -> ordenArtistas
        SeccionBiblioteca.LISTAS -> OrdenBiblioteca() // Siempre por nombre: no se elige
    }

    fun fijarOrden(s: SeccionBiblioteca, o: OrdenBiblioteca) {
        when (s) {
            SeccionBiblioteca.ALBUMES -> ordenAlbumes = o
            SeccionBiblioteca.CANCIONES -> ordenCanciones = o
            SeccionBiblioteca.ARTISTAS -> ordenArtistas = o
            SeccionBiblioteca.LISTAS -> return
        }
        prefs?.edit()?.putString("orden_" + s.name.lowercase(), o.serializar())?.apply()
    }

    fun columnas(s: SeccionBiblioteca) = when (s) {
        SeccionBiblioteca.ALBUMES -> colAlbumes
        SeccionBiblioteca.CANCIONES -> colCanciones
        SeccionBiblioteca.ARTISTAS -> colArtistas
        SeccionBiblioteca.LISTAS -> COLUMNAS_MIN
    }

    fun fijarColumnas(s: SeccionBiblioteca, n: Int) {
        val v = n.coerceIn(COLUMNAS_MIN, if (s == SeccionBiblioteca.ALBUMES) COLUMNAS_MAX_ALBUMES else COLUMNAS_MAX)
        when (s) {
            SeccionBiblioteca.ALBUMES -> colAlbumes = v
            SeccionBiblioteca.CANCIONES -> colCanciones = v
            SeccionBiblioteca.ARTISTAS -> colArtistas = v
            SeccionBiblioteca.LISTAS -> return
        }
        prefs?.edit()?.putInt("col_" + s.name.lowercase(), v)?.apply()
    }
}
