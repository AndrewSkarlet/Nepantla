package com.project.nepantla

// ---------- Candado de la fila (0.30.0 #1) ----------
//
// Al cerrarlo, las canciones que siguen a la que suena quedan fijas: mismo orden y sin huecos.
//
// - Aleatorio: se baraja todo menos ellas.
// - «Reproducir siguiente» y «Agregar a la fila»: lo nuevo va detrás.
// - Tocar otra canción: suena ya y después siguen ellas; lo demás de esa lista va detrás.
// - Arrastrar o quitar: no se mueven, y nada se mete en medio.
// - Cerrar el reproductor vacía la fila y abre el candado.
//
// Se abre solo al llegar a la última bloqueada. Saltar dentro de la fila es avanzar: no lo abre.
//
// Lógica pura (sin Android). Basta recordar la última: lo fijo va de la que suena hasta ella. Los elementos se
// comparan por identidad, como en OrdenMezcla.
class CandadoFila<T : Any> {
    private var ultima: T? = null

    // Bloquea las `cuantas` siguientes (todas, si no se dice). false = no hay ninguna
    fun cerrar(lista: List<T>, indice: Int, cuantas: Int = lista.size): Boolean {
        ultima = lista.drop(indice + 1).take(cuantas).lastOrNull()
        return ultima != null
    }

    fun abrir() { ultima = null }

    // Cuántas siguientes están bloqueadas; 0 = abierto
    fun fijas(lista: List<T>, indice: Int): Int {
        val u = ultima ?: return 0
        return (lista.indexOfLast { it === u } - indice).coerceAtLeast(0)
    }

    fun bloqueadas(lista: List<T>, indice: Int): List<T> = lista.drop(indice + 1).take(fijas(lista, indice))

    // Ya sonaron todas, o ya no están: se abre
    fun revisar(lista: List<T>, indice: Int) { if (fijas(lista, indice) == 0) abrir() }

    // Dónde entra lo nuevo que se pidió en `pedido`
    fun lugarPara(lista: List<T>, indice: Int, pedido: Int): Int {
        val fin = indice + fijas(lista, indice)
        return if (pedido in indice + 1..fin) fin + 1 else pedido
    }

    // ¿Tras un cambio, a la que suena la siguen las mismas?
    fun respeta(antes: List<T>, indice: Int, despues: List<T>, indiceNuevo: Int): Boolean {
        val fijas = bloqueadas(antes, indice)
        val ahora = despues.drop(indiceNuevo + 1).take(fijas.size)
        return ahora.size == fijas.size && ahora.indices.all { ahora[it] === fijas[it] }
    }
}

// Hasta dónde se puede arrastrar la canción `i` de la fila; un solo lugar = no se mueve
fun lugaresAlArrastrar(i: Int, indice: Int, bloqueadas: Int, total: Int): IntRange = when {
    bloqueadas <= 0 -> 0..total - 1
    i < indice -> 0..indice - 1
    i <= indice + bloqueadas -> i..i
    else -> (indice + bloqueadas + 1).coerceAtMost(total - 1)..total - 1
}

fun avisoDeCandado(antes: Int, ahora: Int): String = when {
    ahora == 1 -> "La siguiente quedó bloqueada"
    ahora > 1 -> "Las $ahora siguientes quedaron bloqueadas"
    antes > 0 -> "Las siguientes ya se pueden cambiar"
    else -> "No hay siguientes que bloquear"
}

// Lo que dice «Reproducir siguiente»: con candado, lo nuevo va detrás de las bloqueadas
fun avisoDeSiguiente(varias: Boolean, bloqueadas: Int): String =
    (if (varias) "Sonarán" else "Sonará") + if (bloqueadas > 0) " después de las bloqueadas" else " después de la canción actual"
