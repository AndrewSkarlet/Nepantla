package com.project.nepantla

import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

// De uno en uno: el análisis de ReplayGain (Sonoridad) y el de la biblioteca decodifican canciones enteras.
//
// La canción que suena no espera a que la biblioteca acabe con la suya: le pide que la suelte, y la biblioteca la
// repite después. Lo que no dijo cómo soltarse (lo que pidió la persona, lo de Nepantla Red) se espera hasta que acabe
class TurnoDeAnalisis(private val reintentoMs: Long = 200) {
    private class Cedible(val id: Long, val soltar: () -> Unit)

    private val semaforo = Semaphore(1, true)
    // Quién tiene el turno, si puede cederlo. Con candado: así no se cancela al que lo toma después
    private val candado = Any()
    private var cedible: Cedible? = null

    fun <T> tomar(tarea: () -> T): T {
        semaforo.acquire()
        return try { tarea() } finally { semaforo.release() }
    }

    // `soltar` detiene la tarea a medias, y puede llegar más de una vez. La tarea se repite después: eso lo hace quien llama
    fun <T> tomarCediendo(id: Long, soltar: () -> Unit, tarea: () -> T): T = tomar {
        synchronized(candado) { cedible = Cedible(id, soltar) }
        try { tarea() } finally { synchronized(candado) { cedible = null } }
    }

    // `sigueSonando` se mira en cada vuelta: si ya suena otra, se espera como los demás
    fun <T> tomarParaLaQueSuena(id: Long, sigueSonando: () -> Boolean, tarea: () -> T): T {
        while (true) {
            if (sigueSonando()) pedirQueCeda(id)
            // Con plazo: si la tarea aún no había empezado, no se enteró de que la detuvieron, y hay que repetírselo
            if (semaforo.tryAcquire(reintentoMs, TimeUnit.MILLISECONDS)) break
        }
        return try { tarea() } finally { semaforo.release() }
    }

    // Si ya está con esta misma canción no se detiene: su medida también sirve para ReplayGain
    private fun pedirQueCeda(id: Long) = synchronized(candado) { cedible?.takeIf { it.id != id }?.soltar?.invoke() }
}

val turnoDeAnalisis = TurnoDeAnalisis()
