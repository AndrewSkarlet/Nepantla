package com.project.nepantla

// ---------- Reanudar tras una pérdida transitoria de foco (0.13.0, bloque 1) ----------
//
// Una llamada breve o el aviso de otra app quitan el foco «un momento»: Core pausa y, cuando
// el foco vuelve (AUDIOFOCUS_GAIN), reanuda. Solo si la pausa la causó esa pérdida:
// - si el usuario pausó a mano (antes, durante o después), no se reanuda;
// - una pérdida permanente (otra app de música) no se reanuda;
// - si se desconectaron los audífonos, no se reanuda sola (la reconexión es de ReconexionSalida);
// - detener, cola nueva, fin de cola, error o liberar también lo cancelan.
//
// Mientras se espera, Media3 lo ve como «reproduciendo, pero callado por el foco» y no como una pausa: a los 10 minutos de
// una pausa quita el servicio de primer plano, y al terminar una llamada más larga la música volvía sin él. Android la
// detenía al rato, con la pantalla apagada o en otra app.
class PausaPorFoco {
    // Core está en pausa por una pérdida transitoria (y por nada más)
    var activa = false
        private set

    // Se perdió el foco un momento. `sonaba`: estaba sonando justo antes (si ya estaba en
    // pausa, la pausa no es del foco). Una segunda pérdida transitoria no cambia nada.
    fun perdidaTransitoria(sonaba: Boolean) {
        if (sonaba) activa = true
    }

    // Se perdió para siempre, o cualquier otra orden o causa de pausa: usuario (play o pausa), audífonos desconectados,
    // detener, cola nueva, fin de cola, error, liberar
    fun cancelar() {
        activa = false
    }

    // Volvió el foco: ¿hay que reanudar? Lo consume (solo una vez)
    fun foco(): Boolean = activa.also { activa = false }

    // Al quedar en pausa: ¿se abandona el foco? Sí en toda pausa o parada que no sea una pérdida
    // transitoria (usuario, detener, liberar, fin de cola, audífonos, error): si no, otras apps
    // siguen creyendo que Nepantla lo tiene. En una pérdida transitoria NO: el foco debe seguir
    // pedido para que llegue el AUDIOFOCUS_GAIN que reanuda.
    fun abandonaAlPausar(): Boolean = !activa
}

// Resultado de AudioManager.requestAudioFocus. null = no hay AudioManager (no hay a quién pedir:
// se deja sonar). Cualquier otra cosa que no sea «concedido» (negado por una llamada en curso,
// o diferido, que no se pide) es no reproducir y quedarse en pausa.
internal fun focoConcedido(resultado: Int?): Boolean =
    resultado == null || resultado == android.media.AudioManager.AUDIOFOCUS_REQUEST_GRANTED
