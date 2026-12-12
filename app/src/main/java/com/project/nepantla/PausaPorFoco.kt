package com.project.nepantla

// ---------- Reanudar tras una pérdida transitoria de foco (0.13.0, bloque 1) ----------
//
// Una llamada breve o el aviso de otra app quitan el foco «un momento»: Core pausa y, cuando
// el foco vuelve (AUDIOFOCUS_GAIN), reanuda. Solo si la pausa la causó esa pérdida:
// - si el usuario pausó a mano (antes, durante o después), no se reanuda;
// - una pérdida permanente (otra app de música) no se reanuda;
// - si se desconectaron los audífonos, no se reanuda sola (la reconexión es de ReconexionSalida);
// - detener, cola nueva, fin de cola, error o liberar también lo cancelan.
class PausaPorFoco {
    // Core está en pausa por una pérdida transitoria (y por nada más)
    var activa = false
        private set

    // Se perdió el foco un momento. `sonaba`: estaba sonando justo antes (si ya estaba en
    // pausa, la pausa no es del foco). Una segunda pérdida transitoria no cambia nada.
    fun perdidaTransitoria(sonaba: Boolean) {
        if (sonaba) activa = true
    }

    // Se perdió el foco para siempre: la pausa es definitiva hasta que el usuario dé play
    fun perdidaPermanente() {
        activa = false
    }

    // Cualquier otra orden o causa de pausa: usuario (play o pausa), audífonos desconectados,
    // detener, cola nueva, fin de cola, error, liberar
    fun cancelar() {
        activa = false
    }

    // Volvió el foco: ¿hay que reanudar? Lo consume (solo una vez)
    fun foco(): Boolean = activa.also { activa = false }
}
