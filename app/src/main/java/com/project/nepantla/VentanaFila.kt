package com.project.nepantla

// ---------- La fila en mezclado e infinito: 8 por venir y 8 anteriores (0.35.1) ----------
//
// Pedido de Andrew, 30 de diciembre de 2026: mezclar la biblioteca llenaba la fila con miles de canciones, y cada cambio de
// pista las recorría todas. Ahora `lista` lleva solo la que suena y las de alrededor; las demás esperan aquí, en su orden,
// y no se pierden: la cola guardada, apagar el aleatorio y «Repetir lista» usan la fila entera (`completa`).
//
// - Al avanzar entra una por el final y sale la más vieja. Al regresar, al revés: «anterior» no se queda trabado a las 8.
// - Lo que puso la persona no se esconde, ni lo que va antes de ello, ni lo que tiene candado.
// - Con «Repetir lista», cuando ya no hay por venir siguen las más viejas.
//
// Lógica pura (sin Android). Los elementos se comparan por identidad.
const val CANCIONES_ALREDEDOR = 8

class VentanaFila<T : Any>(private val alrededor: Int = CANCIONES_ALREDEDOR) {
    private val antes = ArrayDeque<T>()
    private val despues = ArrayDeque<T>()

    val ocultasAntes: Int get() = antes.size
    val ocultasDespues: Int get() = despues.size

    // La fila entera, en el orden en que suena
    fun completa(lista: List<T>): List<T> = if (antes.isEmpty() && despues.isEmpty()) lista else antes + lista + despues

    fun olvidar() { antes.clear(); despues.clear() }

    // Devuelve todo a `lista`. Entrega el índice nuevo de la que suena
    fun abrir(lista: MutableList<T>, indice: Int): Int {
        val corrido = indice + antes.size
        lista.addAll(0, antes)
        lista.addAll(despues)
        olvidar()
        return corrido
    }

    // Deja `alrededor` a cada lado de la que suena. Entrega su índice nuevo.
    // `fijas`: las siguientes con candado; `seQueda`: la puso la persona; `cuenta`: se puede tocar (una que falló no ocupa
    // lugar: con ocho malas seguidas la fila se acabaría); `vuelve`: al terminar empieza otra vez
    fun acomodar(lista: MutableList<T>, indice: Int, fijas: Int, vuelve: Boolean, seQueda: (T) -> Boolean, cuenta: (T) -> Boolean = { true }): Int {
        if (indice !in lista.indices) return indice
        var i = indice
        if (i > alrededor) {
            val sobran = lista.subList(0, i - alrededor)
            antes.addAll(sobran)
            sobran.clear()
            i = alrededor
        } else if (i < alrededor && antes.isNotEmpty()) {
            val faltan = minOf(alrededor - i, antes.size)
            lista.addAll(0, List(faltan) { antes.removeLast() }.asReversed())
            i += faltan
        }
        // Hasta dónde llega lo que no se esconde
        val minimo = maxOf(i + fijas, (lista.lastIndex downTo i + 1).firstOrNull { seQueda(lista[it]) } ?: i)
        var porVenir = 0
        var fin = i
        while (fin < lista.lastIndex && (fin < minimo || porVenir < alrededor)) if (cuenta(lista[++fin])) porVenir++
        if (fin < lista.lastIndex) {
            val sobran = lista.subList(fin + 1, lista.size)
            despues.addAll(0, sobran.toList())
            sobran.clear()
        }
        while (porVenir < alrededor) {
            val otra = despues.removeFirstOrNull() ?: (if (vuelve) antes.removeFirstOrNull() else null) ?: break
            lista += otra
            if (cuenta(otra)) porVenir++
        }
        return i
    }
}
