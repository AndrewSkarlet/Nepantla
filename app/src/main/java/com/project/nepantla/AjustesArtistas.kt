package com.project.nepantla

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

// ---------- Ajustes → Biblioteca → Artistas ----------
//
// Tres opciones INDEPENDIENTES:
//  · Usar portadas de álbumes como imagen de artista: todo local, sin Internet.
//  · Enriquecer con MusicBrainz: servicio externo opcional, apagado de fábrica.
//  · Fotos y descripciones: también de internet (Wikipedia y otros), apagado de fábrica. FichasInternet.kt
// Más «permitir datos móviles» para lo que sale a internet (por defecto solo Wi-Fi).
object AjustesArtistas {
    var usarPortadasDeAlbum by mutableStateOf(true)
        private set
    var enriquecerMusicBrainz by mutableStateOf(false)
        private set
    var fotosDeInternet by mutableStateOf(false)
        private set
    var permitirDatosMoviles by mutableStateOf(false)
        private set
    // El aviso de privacidad ya se mostró y se aceptó (se vuelve a pedir si se apaga y enciende)
    private var prefs: SharedPreferences? = null

    fun iniciar(context: Context) {
        if (prefs != null) return
        val p = context.getSharedPreferences("nepantla_artistas", Context.MODE_PRIVATE)
        prefs = p
        usarPortadasDeAlbum = p.getBoolean("portadasDeAlbum", true)
        enriquecerMusicBrainz = p.getBoolean("musicbrainz", false)
        fotosDeInternet = p.getBoolean("fotosDeInternet", false)
        permitirDatosMoviles = p.getBoolean("datosMoviles", false)
    }

    fun cambiarPortadasDeAlbum(valor: Boolean) {
        usarPortadasDeAlbum = valor
        prefs?.edit()?.putBoolean("portadasDeAlbum", valor)?.apply()
    }

    fun cambiarMusicBrainz(valor: Boolean) {
        enriquecerMusicBrainz = valor
        prefs?.edit()?.putBoolean("musicbrainz", valor)?.apply()
    }

    fun cambiarFotosDeInternet(valor: Boolean) {
        fotosDeInternet = valor
        prefs?.edit()?.putBoolean("fotosDeInternet", valor)?.apply()
    }

    fun cambiarDatosMoviles(valor: Boolean) {
        permitirDatosMoviles = valor
        prefs?.edit()?.putBoolean("datosMoviles", valor)?.apply()
    }
}
