package com.project.nepantla

import java.util.Collections
import java.util.IdentityHashMap
import kotlin.random.Random

// ---------- Reproducción mixta: orden aleatorio de verdad (0.14.0 #4a) ----------
//
// SimpleBasePlayer de Media3 1.11.1 no tiene orden aleatorio: su Timeline avanza de uno en uno
// aunque el aleatorio esté encendido («TODO: Support shuffle order», SimpleBasePlayer.java). Por
// eso Core baraja la cola misma: con el aleatorio encendido, la lista del reproductor es el orden
// en que suena (la que ven Media3, la notificación y la fila) y aquí se recuerda el orden
// original para volver a él al apagarlo.
//
// - Encender: la canción actual queda primero y el resto se baraja.
// - Apagar: vuelve el orden original, con la actual donde estaba.
// - Agregar: en la lista donde se pidió; en el original, al final si se agregó al final o justo
//   después de la que la precede en la lista («Reproducir siguiente» queda tras la actual).
// - Quitar: de las dos.
// - Mover: solo cambia el orden en que suena; el original no se toca.
// - Cola nueva con el aleatorio encendido: es el orden original y se baraja (la que empieza, primero).
//
// - `fijas` (0.30.0 #1): las siguientes que el candado no deja mover; van siempre detrás de la actual.
//
// Lógica pura (sin Android). Los elementos se comparan por identidad: una canción repetida en la
// cola son dos elementos distintos.
class OrdenMezcla<T : Any>(private val azar: Random = Random.Default) {
    private var original: MutableList<T>? = null

    // ¿Aleatorio encendido?
    val activa: Boolean get() = original != null

    // El orden original (null con el aleatorio apagado)
    fun ordenOriginal(): List<T>? = original?.toList()

    // Enciende el aleatorio sobre `lista` (se reordena ahí mismo). Devuelve el índice nuevo de la actual.
    fun activar(lista: MutableList<T>, indice: Int, fijas: Int = 0): Int {
        if (original != null) return indice
        original = lista.toMutableList()
        return barajar(lista, indice, fijas)
    }

    // Apaga el aleatorio: `lista` vuelve al orden original. Devuelve el índice nuevo de la actual.
    fun desactivar(lista: MutableList<T>, indice: Int, fijas: Int = 0): Int {
        val o = original ?: return indice
        original = null
        // Red de seguridad: si por algo no tuvieran los mismos elementos, se queda el orden que suena
        if (!mismosElementos(o, lista)) return indice
        val actual = lista.getOrNull(indice)
        val bloqueadas = lista.drop(indice + 1).take(fijas)
        lista.clear()
        lista.addAll(o)
        if (bloqueadas.isNotEmpty()) conjuntoPorIdentidad(bloqueadas).let { b -> lista.removeAll { it in b } }
        val i = actual?.let { a -> lista.indexOfFirst { it === a } }?.takeIf { it >= 0 } ?: 0
        lista.addAll((i + 1).coerceAtMost(lista.size), bloqueadas)
        return i
    }

    // Cola nueva (`lista` ya tiene los elementos en el orden pedido). Con el aleatorio encendido
    // ese es el orden original y la lista se baraja con la de `inicio` primero. Devuelve el índice.
    fun alFijar(lista: MutableList<T>, inicio: Int, fijas: Int = 0): Int {
        if (original == null) return inicio
        original = lista.toMutableList()
        return barajar(lista, inicio, fijas)
    }

    // Cola restaurada (0.14.0 #4): `lista` ya está en el orden en que sonaba y `original` es el
    // orden original guardado (null = sin aleatorio). Si no tienen los mismos elementos, sin aleatorio.
    fun restaurar(lista: List<T>, original: List<T>?) {
        this.original = original?.takeIf { mismosElementos(it, lista) }?.toMutableList()
    }

    // Se insertaron `nuevos` en `lista` a partir de `index` (la lista ya los tiene)
    fun alAgregar(lista: List<T>, index: Int, nuevos: List<T>) {
        val o = original ?: return
        if (nuevos.isEmpty()) return
        val alFinal = index + nuevos.size >= lista.size
        val previo = if (index > 0) lista[index - 1] else null
        val pos = when {
            alFinal -> o.size
            previo == null -> 0
            else -> o.indexOfFirst { it === previo }.let { if (it < 0) o.size else it + 1 }
        }
        o.addAll(pos, nuevos)
    }

    // Se quitaron `quitados` de la lista
    fun alQuitar(quitados: Collection<T>) {
        val o = original ?: return
        val fuera = conjuntoPorIdentidad(quitados)
        o.removeAll { it in fuera }
    }

    // La actual primero, las fijas detrás y el resto barajado; sin actual válida, todo barajado. Siempre queda en 0.
    private fun barajar(lista: MutableList<T>, indice: Int, fijas: Int): Int {
        val actual = lista.getOrNull(indice)
        if (actual == null) {
            lista.shuffle(azar)
            return 0
        }
        val bloqueadas = lista.drop(indice + 1).take(fijas)
        val resto = lista.filterIndexed { i, _ -> i !in indice..indice + bloqueadas.size }.shuffled(azar)
        lista.clear()
        lista.add(actual)
        lista.addAll(bloqueadas)
        lista.addAll(resto)
        return 0
    }

    private fun mismosElementos(a: List<T>, b: List<T>): Boolean =
        a.size == b.size && conjuntoPorIdentidad(a).containsAll(conjuntoPorIdentidad(b))

    private fun conjuntoPorIdentidad(c: Collection<T>): MutableSet<T> =
        Collections.newSetFromMap(IdentityHashMap<T, Boolean>()).apply { addAll(c) }
}
