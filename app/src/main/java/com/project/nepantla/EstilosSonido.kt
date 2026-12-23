package com.project.nepantla

// ---------- Ajustes › Audio › Simple: cómo suena, sin tecnicismos (Interfaz 1.2.0 #17) ----------
//
// Cada estilo es una forma de remuestrear. Exacto es el modo Automático; los otros dos, el Manual con lo suyo puesto.
// Si la canción ya viene a la frecuencia de la salida, no se remuestrea y los tres suenan igual.

enum class EstiloSonido(val titulo: String, val ayuda: String, val remuestreo: MotorNepantla.ConfigRemuestreo) {
    EXACTO("Exacto", "Escucha la canción tal como es, sin cambiar su sonido.", REMUESTREO_PREDETERMINADO),
    CALIDO("Cálido", "Un sonido más suave y agradable, con pequeños cambios.", REMUESTREO_PREDETERMINADO.copy(fase = MotorNepantla.FaseSoxr.MINIMA)),
    FLEXIBLE(
        "Flexible", "Para escuchar música a tu propio ritmo y ajustar cómo suena.",
        REMUESTREO_PREDETERMINADO.copy(tipo = MotorNepantla.TipoRemuestreo.RUBATO_SINC)
    );

    val modo: ModoAudio get() = if (this == EXACTO) ModoAudio.AUTOMATICO else ModoAudio.MANUAL

    companion object {
        // El que está puesto, según lo que de verdad usa el motor; null: algo elegido en «A tu gusto»
        fun de(efectivo: MotorNepantla.ConfigRemuestreo): EstiloSonido? = when {
            esCalido(efectivo) -> CALIDO
            efectivo.tipo == MotorNepantla.TipoRemuestreo.RUBATO_SINC && efectivo.calidad == MotorNepantla.CalidadSoxr.MUY_ALTA -> FLEXIBLE
            efectivo == REMUESTREO_PREDETERMINADO -> EXACTO
            else -> null
        }
    }
}

// «Canción en calidad CD», «Canción en MP3»; null si no se sabe
fun textoCalidadSimple(info: InfoAudio?): String? = when (info?.categoria) {
    null -> null
    CategoriaCalidad.SQ -> "Canción en calidad CD"
    CategoriaCalidad.HR -> "Canción en alta resolución"
    CategoriaCalidad.DSD -> "Canción en DSD"
    CategoriaCalidad.LOSSY, CategoriaCalidad.WV -> "Canción en ${info.formato}"
}

// Core ya convirtió a la frecuencia pedida, pero el mezclador de Android va a otra: se convierte dos veces
fun conversionDoble(pedidaHz: Int, entregadaHz: Int?, mezcladorHz: Int?): Boolean =
    pedidaHz > 0 && entregadaHz == pedidaHz && (mezcladorHz ?: 0) > 0 && mezcladorHz != pedidaHz

// Al encender «Mezclar» sin una duración elegida
const val MEZCLA_PREDETERMINADA_S = 6
