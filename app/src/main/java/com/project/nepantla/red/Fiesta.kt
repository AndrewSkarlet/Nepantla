package com.project.nepantla.red

import org.json.JSONArray
import org.json.JSONObject

// ---------- Modo fiesta: las reglas y lo que se dicen (docs/PROTOCOLO_RED.md, sección 11) ----------
//
// Un teléfono toca (el anfitrión) y otros piden canciones por un rato: de la música de él, o de la suya, que se manda prestada.
// Los invitados no controlan nada más ni ven la biblioteca entera: la buscan. La verdad es la del anfitrión; un invitado solo
// enseña lo que él cuenta.
//
// Aquí no hay Android: el reproductor y la biblioteca están en FiestaRed.kt.

// `turnos`: true = por turnos, una de cada quien por vuelta; false = abierta: cada quien pone las que quiera y van como llegan.
// `tope`: por turnos, cuántas puede tener cada quien esperando a la vez; 0 = las que quiera. En la abierta no cuenta, pero se recuerda
data class AjustesFiesta(val tope: Int = 3, val turnos: Boolean = true, val aprobar: Boolean = false)

// Una canción pedida. `de`: el id del teléfono; `prestada`: vino del invitado, y se va con él
data class Pedida(val uid: Int, val de: String, val cancion: Long, val ficha: Ficha, val prestada: Boolean = false)

// `inicio`: para que un número de esta fiesta no sea el de otra anterior
class FilaFiesta(inicio: Int = 0) {
    var ajustes = AjustesFiesta()
        @Synchronized get
        @Synchronized set(v) {
            field = v
            // Al dejar de aprobar, lo que esperaba entra: si no, se quedaría ahí para siempre
            if (!v.aprobar) { cola += esperando; esperando.clear() }
        }
    private val cola = ArrayList<Pedida>()      // en el orden en que llegaron
    private val esperando = ArrayList<Pedida>() // por aprobar
    // Las que acomodó el anfitrión: van primero en `cola`, en ese orden, y los turnos no las mueven
    private val fijas = HashSet<Int>()
    private var ultimo = inicio

    // La que suena, si la pidió alguien
    @get:Synchronized var sonando: Pedida? = null
        private set

    @Synchronized fun porAprobar(): List<Pedida> = esperando.toList()
    @Synchronized fun una(uid: Int): Pedida? = (cola + esperando).firstOrNull { it.uid == uid }

    // Las que siguen, como van a sonar. Por turnos: una de cada quien por vuelta. Quien pidió la que suena ya tuvo su turno
    @Synchronized fun orden(): List<Pedida> {
        if (!ajustes.turnos) return cola.toList()
        val vueltas = HashMap<String, Int>()
        sonando?.let { vueltas[it.de] = 1 }
        val (acomodadas, demas) = cola.partition { it.uid in fijas }
        for (p in acomodadas) vueltas.merge(p.de, 1, Int::plus)
        // sortedBy conserva el orden de llegada entre las de la misma vuelta
        return acomodadas + demas.map { p -> p to (vueltas[p.de] ?: 0).also { vueltas[p.de] = it + 1 } }.sortedBy { it.second }.map { it.first }
    }

    // ¿Hay alguna donde la puso el anfitrión, y no donde le tocaba?
    @get:Synchronized val acomodada: Boolean get() = cola.any { it.uid in fijas }

    // El anfitrión la pone delante de `antesDe` (null = al final). Las que ya estaban se quedan como se ven; las que lleguen, detrás.
    // Se dice con cuál y no en qué lugar: mientras arrastraba pudo sonar o llegar otra
    @Synchronized fun mover(uid: Int, antesDe: Int?): Boolean {
        val l = orden().toMutableList()
        val p = l.firstOrNull { it.uid == uid } ?: return false
        if (antesDe == uid) return false
        l -= p
        val donde = if (antesDe == null) l.size else l.indexOfFirst { it.uid == antesDe }.also { if (it < 0) return false }
        l.add(donde, p)
        cola.clear(); cola += l
        fijas.clear(); l.mapTo(fijas) { it.uid }
        return true
    }

    // Otra vez como les toca: por turnos, o como llegaron
    @Synchronized fun desacomodar() { fijas.clear(); cola.sortBy { it.uid } }

    @Synchronized fun esperandoDe(de: String): Int = cola.count { it.de == de } + esperando.count { it.de == de }

    // null = sin límite
    @Synchronized fun quedan(de: String): Int? = if (ajustes.tope == 0 || !ajustes.turnos) null else (ajustes.tope - esperandoDe(de)).coerceAtLeast(0)

    // Antes de bajar nada: ¿puede pedir otra?
    @Synchronized fun revisar(de: String) {
        if (quedan(de) == 0) throw ErrorRemoto("TOPE")
        if (cola.size + esperando.size >= MAXIMO || esperandoDe(de) >= MAXIMO_POR_PERSONA) throw ErrorRemoto("LLENA")
    }

    // true = ya está en la fila; false = la tiene que aprobar el anfitrión
    @Synchronized fun pedir(de: String, cancion: Long, ficha: Ficha, prestada: Boolean = false): Boolean {
        revisar(de)
        if ((cola + esperando).any { it.cancion == cancion }) throw ErrorRemoto("REPETIDA")
        val p = Pedida(++ultimo, de, cancion, ficha, prestada)
        (if (ajustes.aprobar) esperando else cola) += p
        return !ajustes.aprobar
    }

    @Synchronized fun aprobar(uid: Int): Boolean = esperando.firstOrNull { it.uid == uid }?.let { esperando -= it; cola += it; true } == true
    @Synchronized fun quitar(uid: Int): Boolean = cola.removeAll { it.uid == uid } or esperando.removeAll { it.uid == uid }

    // Empezó a sonar una de la fila; null = suena otra cosa
    @Synchronized fun suena(p: Pedida?) {
        if (p != null) cola.removeAll { it.uid == p.uid }
        sonando = p
    }

    // Salió de la fiesta. Lo que mandó se va con él (el archivo es suyo); lo que pidió de aquí, se queda
    @Synchronized fun seFue(de: String) { cola.removeAll { it.de == de && it.prestada }; esperando.removeAll { it.de == de } }

    // Lo sacó el anfitrión: con todo
    @Synchronized fun sacar(de: String) { cola.removeAll { it.de == de }; esperando.removeAll { it.de == de } }

    companion object {
        const val MAXIMO = 500
        const val MAXIMO_POR_PERSONA = 50
    }
}

// ---------- Lo que ve cada quien ----------

// `id`: el de la canción en el teléfono que toca, para pedir su portada. `de`: el nombre de quien la pidió; vacío = la puso el anfitrión
data class EnFiesta(
    val uid: Int, val id: String, val titulo: String, val artista: String, val de: String = "", val mia: Boolean = false, val esperando: Boolean = false
) {
    fun aJson(): JSONObject = JSONObject().put("u", uid).put("id", id).put("ti", titulo).put("ar", artista).put("de", de)
        .apply { if (mia) put("mia", true); if (esperando) put("espera", true) }

    companion object {
        private val FORMA_ID = Regex("-?[0-9]{1,19}")
        fun de(j: JSONObject): EnFiesta? = (j.opt("id") as? String)?.takeIf(FORMA_ID::matches)?.let { id ->
            EnFiesta(j.optInt("u"), id, limpiarTexto(j.opt("ti") as? String), limpiarTexto(j.opt("ar") as? String), limpiarTexto(j.opt("de") as? String), j.optBoolean("mia"), j.optBoolean("espera"))
        }
    }
}

// Lo que se le cuenta a un invitado. `quedan` null = sin límite; `gente`: cuántos invitados hay
data class EstadoFiesta(
    val anfitrion: String = "", val sonando: EnFiesta? = null, val fila: List<EnFiesta> = emptyList(), val total: Int = 0, val quedan: Int? = null, val turnos: Boolean = true, val gente: Int = 0
) {
    fun aJson(): JSONObject = JSONObject().put("anfitrion", anfitrion).put("fila", JSONArray(fila.map { it.aJson() })).put("total", total).put("turnos", turnos).put("gente", gente)
        .apply { sonando?.let { put("sonando", it.aJson()) }; quedan?.let { put("quedan", it) } }

    companion object {
        const val FILA_VISIBLE = 100
        fun de(j: JSONObject) = EstadoFiesta(
            limpiarNombre(j.opt("anfitrion") as? String), j.optJSONObject("sonando")?.let(EnFiesta::de),
            j.optJSONArray("fila").objetos().take(FILA_VISIBLE).mapNotNull(EnFiesta::de).distinctBy { it.uid }, j.optInt("total").coerceIn(0, FilaFiesta.MAXIMO),
            if (j.has("quedan")) j.optInt("quedan").coerceIn(0, FilaFiesta.MAXIMO) else null, j.optBoolean("turnos", true), j.optInt("gente").coerceIn(0, 1_000)
        )
    }
}

// ---------- El que toca ----------

// La biblioteca y los archivos del anfitrión. Bloqueante; se llama desde hilos de la red
interface MusicaDeFiesta {
    // Las que coinciden, desde la número `desde`, y cuántas son en total
    fun buscar(texto: String, desde: Int, cuantas: Int): Pair<List<Ficha>, Int>
    // La canción de aquí que se pidió: por su id o, si viene prestada, la misma que ya esté aquí. null = no está
    fun aqui(f: Ficha): Pair<Long, Ficha>?
    // Se queda con lo prestado y lo empieza a bajar. null = no se puede
    fun tomar(de: String, presta: FichaBiblioteca): Pair<Long, Ficha>?
    fun portada(id: String, lado: Int): ByteArray?
}

class AnfitrionFiesta(
    private val fila: FilaFiesta, private val musica: MusicaDeFiesta, private val nombre: () -> String, private val avisar: (id: String, que: String, datos: JSONObject) -> Unit,
    private val alCambiar: () -> Unit
) {
    // Los que saludaron: id → nombre, en el orden en que entraron
    private val gente = LinkedHashMap<String, String>()
    fun gente(): Map<String, String> = synchronized(gente) { gente.toMap() }
    fun nombreDe(id: String): String = synchronized(gente) { gente[id] }.orEmpty()

    // Un pedido de alguien con permiso de fiesta
    fun atender(id: String, que: String, d: JSONObject): JSONObject = when (que) {
        "fiesta.hola" -> { synchronized(gente) { gente[id] = limpiarNombre(d.opt("nombre") as? String) }; alCambiar(); JSONObject() }
        "fiesta.buscar" -> {
            val desde = d.optInt("desde").coerceIn(0, 1_000_000)
            val (l, total) = musica.buscar(limpiarTexto(d.opt("texto") as? String), desde, POR_BUSQUEDA)
            JSONObject().put("total", total).put("canciones", JSONArray(l.map { it.aJson() }))
        }
        "fiesta.pedir" -> { val enFila = pedir(id, Ficha.de(d.optJSONObject("cancion") ?: throw ErrorRemoto("MAL_ESCRITO"))); alCambiar(); JSONObject().put("en_fila", enFila) }
        "fiesta.quitar" -> {
            // Solo las suyas
            val p = fila.una(d.optInt("u"))?.takeIf { it.de == id } ?: throw ErrorRemoto("NO_ESTA")
            fila.quitar(p.uid); alCambiar(); JSONObject()
        }
        "fiesta.portada" -> imagenAJson(musica.portada((d.opt("id") as? String)?.takeIf { it.length <= 20 } ?: throw ErrorRemoto("MAL_ESCRITO"), d.optInt("lado", 192).coerceIn(48, 512)))
        else -> throw ErrorRemoto("DESCONOCIDO")
    }

    private fun pedir(id: String, f: Ficha): Boolean {
        // Antes de aceptar un archivo que no va a sonar
        fila.revisar(id)
        musica.aqui(f)?.let { (cancion, ficha) -> return fila.pedir(id, cancion, ficha) }
        val (cancion, ficha) = f.presta?.let { musica.tomar(id, it) } ?: throw ErrorRemoto("NO_ESTA")
        return fila.pedir(id, cancion, ficha, prestada = true)
    }

    fun seFue(id: String, sacado: Boolean = false) {
        if (synchronized(gente) { gente.remove(id) } == null) return
        if (sacado) fila.sacar(id) else fila.seFue(id)
        alCambiar()
    }

    fun vaciar() = synchronized(gente) { gente.clear() }

    // `suena`: lo que se oye, aunque no lo haya pedido nadie
    fun estadoPara(id: String, suena: EnFiesta?): EstadoFiesta {
        val todas = fila.porAprobar().filter { it.de == id }.map { mostrar(it, id, esperando = true) } + fila.orden().map { mostrar(it, id) }
        return EstadoFiesta(nombre(), suena?.copy(mia = fila.sonando?.de == id), todas.take(EstadoFiesta.FILA_VISIBLE), fila.orden().size, fila.quedan(id), fila.ajustes.turnos, gente().size)
    }

    fun mostrar(p: Pedida, para: String? = null, esperando: Boolean = false) =
        EnFiesta(p.uid, p.cancion.toString(), p.ficha.titulo, p.ficha.artista, nombreDe(p.de), p.de == para, esperando)

    // A todos, cómo va
    fun contar(suena: EnFiesta?) { for (id in gente().keys) avisar(id, "fiesta.estado", estadoPara(id, suena).aJson()) }

    companion object { const val POR_BUSQUEDA = 60 }
}

// ---------- El invitado ----------

class ClienteFiesta(private val pedir: (que: String, datos: JSONObject) -> JSONObject) {
    fun hola(nombre: String) { pedir("fiesta.hola", JSONObject().put("nombre", nombre)) }

    fun buscar(texto: String, desde: Int): Pair<List<Ficha>, Int> =
        pedir("fiesta.buscar", JSONObject().put("texto", texto).put("desde", desde)).let { Ficha.de(it.optJSONArray("canciones")) to it.optInt("total").coerceAtLeast(0) }

    // true = ya está en la fila; false = falta que la aprueben. ErrorRemoto con el motivo
    fun poner(f: Ficha): Boolean = pedir("fiesta.pedir", JSONObject().put("cancion", f.aJson())).optBoolean("en_fila")
    fun quitar(uid: Int) { pedir("fiesta.quitar", JSONObject().put("u", uid)) }
    fun portada(id: String, lado: Int): ByteArray? = pedirImagen { pedir("fiesta.portada", JSONObject().put("id", id).put("lado", lado)) }
}

fun textoErrorFiesta(clave: String): String = when (clave) {
    "TOPE" -> "Ya pusiste las tuyas. Vuelves a pedir cuando suenen."
    "REPETIDA" -> "Esa canción ya está en la fila."
    "LLENA" -> "La fila está llena."
    "NO_ESTA" -> "Esa canción ya no está disponible."
    "SIN_PERMISO" -> "La fiesta terminó."
    else -> "No se pudo poner la canción."
}

// ---------- Qué hacer con la fila del reproductor ----------
//
// Las pedidas no se meten todas en la fila del reproductor: solo la que sigue, justo detrás de la que suena. Así los turnos
// pueden cambiar hasta el último momento y la fila que tenía el anfitrión espera intacta.
//
// Los elementos de la fila se nombran con un texto: el de una pedida, clavePedida(uid); el de otra, su id. Así no se confunde la
// canción que pidió alguien con la misma que ya estaba
fun clavePedida(uid: Int) = "fiesta:$uid"

class SiguienteDeFiesta(private val fila: FilaFiesta) {
    private var puesta: Pedida? = null
    private var antes: String? = null // lo que sonaba la última vez
    private var suena: String? = null // lo que suena y pidió alguien

    sealed interface Paso {
        data class Quitar(val clave: String) : Paso
        data class Poner(val pedida: Pedida) : Paso
    }

    // Se llama cada vez que algo cambia, hasta que da null
    fun revisar(lista: List<String>, indice: Int): Paso? {
        val actual = lista.getOrNull(indice)
        puesta?.let { p ->
            val en = lista.indexOf(clavePedida(p.uid))
            when {
                en >= 0 && en == indice -> { fila.suena(p); suena = actual; puesta = null }
                en in 0 until indice -> { fila.quitar(p.uid); puesta = null } // Se saltó, o no se pudo abrir
                // Ya no está y sigue sonando lo mismo: la quitaron a mano. Si suena otra cosa, se puso otra fila: esta va otra vez detrás
                en < 0 -> { if (actual != null && actual == antes) fila.quitar(p.uid); puesta = null }
                else -> Unit
            }
        }
        antes = actual
        if (suena != null && suena != actual) { suena = null; fila.suena(null) }
        val sigue = fila.orden().firstOrNull()
        val p = puesta ?: return sigue?.let { Paso.Poner(it) }
        if (p.uid == sigue?.uid) return null
        puesta = null
        return Paso.Quitar(clavePedida(p.uid))
    }

    fun puse(p: Pedida) { puesta = p }

    // Al terminar la fiesta: la que esperaba detrás de la que suena
    fun soltar(): String? = puesta?.let { clavePedida(it.uid) }.also { puesta = null; suena = null; antes = null }
}
