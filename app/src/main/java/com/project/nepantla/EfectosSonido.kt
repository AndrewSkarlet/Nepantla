package com.project.nepantla

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.abs

// ---------- Efectos de sonido (app 0.23.0) ----------
//
// Los hace Core (motor/src/efectos.rs). Fundido, balance y mono van en Sonido (Cambio de canción y Audífonos); el compresor, el sonido más abierto y la
// reverberación, debajo del ecualizador. Con BitPerfect no rige ninguno, y lo elegido se queda guardado.

// Cuánto tarda en bajar al pausar y en volver al seguir. De fábrica, corto (Andrew, 27 dic 2026)
enum class FundidoPausa(val titulo: String, val ms: Int, val ayuda: String) {
    APAGADO("Apagado", 0, "La música se corta y vuelve de golpe."),
    CORTO("Corto", 250, "Al pausar, el volumen baja suave, y al seguir vuelve igual."),
    LARGO("Largo", 800, "Al pausar, la música se va apagando poco a poco, y al seguir vuelve igual.");

    companion object { fun desdeClave(clave: String?) = entries.firstOrNull { it.name == clave } ?: CORTO }
}

// El orden de estas dos es el número que lee Core
enum class NivelCompresor(val titulo: String, val ayuda: String) {
    APAGADO("Apagado", "Lo que suena bajito sigue bajito, y lo fuerte, fuerte."),
    SUAVE("Suave", "Casi no se nota: sube un poco lo que apenas se oía."),
    MEDIO("Medio", "Para oír de noche o con el volumen bajo: las partes calladas ya no se pierden."),
    FUERTE("Fuerte", "Para el coche o la calle: todo suena casi igual de fuerte. La música pierde contraste.");

    companion object { fun desdeClave(clave: String?) = entries.firstOrNull { it.name == clave } ?: APAGADO }
}

enum class TipoSala(val titulo: String, val ayuda: String) {
    APAGADA("Apagada", "Agrega eco, como si la música sonara en un lugar. Empieza con poco."),
    CUARTO("Cuarto", "Un cuarto pequeño: apenas un poco de aire."),
    SALA("Sala", "Una sala de conciertos."),
    CATEDRAL("Catedral", "Un lugar enorme: el eco tarda en irse.");

    companion object { fun desdeClave(clave: String?) = entries.firstOrNull { it.name == clave } ?: APAGADA }
}

const val REVERBERACION_DE_FABRICA = 30

data class EfectosSonido(
    val fundidoPausa: FundidoPausa = FundidoPausa.CORTO,
    // De −100 (solo el izquierdo) a 100 (solo el derecho)
    val balance: Int = 0,
    val mono: Boolean = false,
    val compresor: NivelCompresor = NivelCompresor.APAGADO,
    // De 0 a 100
    val ancho: Int = 0,
    val sala: TipoSala = TipoSala.APAGADA,
    val reverberacion: Int = REVERBERACION_DE_FABRICA,
    // En décimas de dB. Solo en BitperfectXMixed, y no se guarda: sale del volumen que lleve (VolumenDelDac.kt)
    val extraDecimas: Int = 0
) {
    fun acotado() = copy(balance = balance.coerceIn(-100, 100), ancho = ancho.coerceIn(0, 100), reverberacion = reverberacion.coerceIn(0, 100))
}

// Con BitPerfect no se toca nada, tampoco al pausar
fun efectosVigentes(e: EfectosSonido, bitPerfect: Boolean, extraDecimas: Int = 0): EfectosSonido =
    if (bitPerfect) EfectosSonido(fundidoPausa = FundidoPausa.APAGADO) else e.copy(extraDecimas = extraDecimas)

fun textoBalance(balance: Int): String = when {
    balance == 0 -> "Al centro"
    balance < 0 -> "${-balance} % izquierda"
    else -> "$balance % derecha"
}

// De 5 en 5, y cerca del centro se queda en el centro: a mano es difícil atinarle al 0
fun pasoDeBalance(valor: Float): Int = if (abs(valor) < 8f) 0 else Math.round(valor / 5f) * 5

private const val SIN_EFECTOS = "No se usa mientras esté encendido BitPerfect."

private fun ayudaConBitPerfect(ayuda: String) = if (AjustesAudio.bitPerfect) "$SIN_EFECTOS $ayuda" else ayuda

// ---------- En las páginas de Sonido ----------

@Composable
fun FundidoAlPausar() {
    val e = AjustesAudio.efectos
    TituloSeccion("Al pausar")
    GrupoConectado(
        FundidoPausa.entries.map { it.titulo }, e.fundidoPausa.ordinal, { AjustesAudio.cambiarEfectos(e.copy(fundidoPausa = FundidoPausa.entries[it])) },
        Modifier.padding(horizontal = 16.dp), fondoSinElegir = colorTarjeta()
    )
    NotaDeSeccion("Fundido al pausar. " + ayudaConBitPerfect(e.fundidoPausa.ayuda))
}

@Composable
fun BalanceYMono() {
    val e = AjustesAudio.efectos
    SeccionDeFilas("Balance") {
        fila("balance") {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                ControlDeSonido("Izquierda y derecha", textoBalance(e.balance), e.balance.toFloat(), -100f..100f, pasos = 39) { v ->
                    val nuevo = pasoDeBalance(v)
                    if (nuevo != e.balance) AjustesAudio.cambiarEfectos(e.copy(balance = nuevo))
                }
            }
        }
        fila("mono") { FilaInterruptor("Sonido mono", "Los dos lados suenan igual: sirve con un solo audífono", e.mono) { AjustesAudio.cambiarEfectos(e.copy(mono = it)) } }
    }
    NotaDeSeccion(ayudaConBitPerfect("Muévelo si de un lado oyes menos."))
}

// ---------- Debajo del ecualizador ----------

@Composable
fun EfectosDelEcualizador() {
    val e = AjustesAudio.efectos
    Column {
        TarjetaFuncion(
            "Compresor",
            ayudaConBitPerfect("${e.compresor.ayuda} Un compresor acerca lo bajito y lo fuerte de una misma canción; no hace más pequeños tus archivos."), lados = 0.dp
        ) {
            GrupoConectado(
                NivelCompresor.entries.map { it.titulo }, e.compresor.ordinal, { AjustesAudio.cambiarEfectos(e.copy(compresor = NivelCompresor.entries[it])) },
                fondoSinElegir = colorSobreTarjeta()
            )
        }
        TarjetaFuncion(
            "Sonido más abierto", ayudaConBitPerfect("Separa más los dos lados, para que la música se sienta más amplia. La voz y los graves se quedan al centro."),
            lados = 0.dp
        ) {
            ControlDeSonido("Cuánto", if (e.ancho == 0) "Apagado" else "${e.ancho} %", e.ancho.toFloat(), 0f..100f) { v ->
                val nuevo = Math.round(v / 5f) * 5
                if (nuevo != e.ancho) AjustesAudio.cambiarEfectos(e.copy(ancho = nuevo))
            }
        }
        TarjetaFuncion("Reverberación", ayudaConBitPerfect(e.sala.ayuda), lados = 0.dp) {
            GrupoConectado(
                TipoSala.entries.map { it.titulo }, e.sala.ordinal, { AjustesAudio.cambiarEfectos(e.copy(sala = TipoSala.entries[it])) }, fondoSinElegir = colorSobreTarjeta()
            )
            if (e.sala != TipoSala.APAGADA) ControlDeSonido("Cuánta", "${e.reverberacion} %", e.reverberacion.toFloat(), 5f..100f, pasos = 18) { v ->
                val nuevo = Math.round(v / 5f) * 5
                if (nuevo != e.reverberacion) AjustesAudio.cambiarEfectos(e.copy(reverberacion = nuevo))
            }
        }
    }
}

@Composable
internal fun ControlDeSonido(titulo: String, valor: String, posicion: Float, rango: ClosedFloatingPointRange<Float>, pasos: Int = 19, onCambio: (Float) -> Unit) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(titulo, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            ValorEnPastilla(valor)
        }
        Slider(posicion.coerceIn(rango), onCambio, Modifier.semantics { contentDescription = "$titulo: $valor" }, valueRange = rango, steps = pasos)
    }
}
