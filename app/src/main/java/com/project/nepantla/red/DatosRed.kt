package com.project.nepantla.red

import org.json.JSONArray
import org.json.JSONObject
import java.net.InetAddress

// ---------- Lo que se recuerda entre una vez y otra ----------

data class Emparejado(
    val id: String,
    val nombre: String,
    val leDejo: Set<Permiso> = emptySet(),   // lo que puede hacer con este teléfono (si además está encendido)
    val meDeja: Set<Permiso> = emptySet(),   // lo que dijo la última vez que me deja
    val quiero: Set<Permiso> = emptySet(),   // lo que uso de él: con algo aquí, se vuelve a conectar solo
    val direcciones: List<String> = emptyList() // donde estaba, por si la búsqueda no lo encuentra
)

data class DatosRed(
    // El interruptor de todo
    val encendida: Boolean = true,
    val compartir: Boolean = false,
    val controlable: Boolean = false,
    // Paso mis canciones pero no quiero ver las del otro
    val soloCompartir: Boolean = false,
    val emparejados: List<Emparejado> = emptyList(),
    // Hay una fiesta en este teléfono. No se guarda: si la app se cierra, se acabó
    val fiesta: Boolean = false
) {
    // Con esto en false no hay nada escuchando, ni buscando, ni servicio
    val activo: Boolean get() = encendida && (compartir || controlable || fiesta || emparejados.any { quieroDe(it).isNotEmpty() })

    // Controlar incluye ver la música del que suena, para ponerla ahí (Andrew, 24 dic 2026). Se calcula y no se guarda: al dejar el control se va con
    // él. En un solo sentido: el que suena no ve la del control
    fun quieroDe(e: Emparejado): Set<Permiso> = conBiblioteca(e.quiero).let { if (soloCompartir) it - Permiso.BIBLIOTECA else it }
    fun dejoA(e: Emparejado): Set<Permiso> = conBiblioteca(e.leDejo.filterTo(HashSet()) { encendida && when (it) { Permiso.BIBLIOTECA -> compartir; Permiso.CONTROL -> controlable; Permiso.FIESTA -> fiesta } })
    private fun conBiblioteca(p: Set<Permiso>) = if (Permiso.CONTROL in p) p + Permiso.BIBLIOTECA else p

    // ¿Se reciben los archivos que manda? Lo decide lo que se eligió aquí: se le controla (ver su música va con eso), o los dos se comparten la
    // biblioteca. Quien solo controla este no manda archivos, salvo las canciones prestadas (EnviosRed)
    fun aceptoDe(e: Emparejado): Boolean =
        !soloCompartir && (Permiso.CONTROL in e.quiero || compartir && Permiso.BIBLIOTECA in e.quiero && Permiso.BIBLIOTECA in e.leDejo)
    fun recibeDe(e: Emparejado): Boolean = activo && aceptoDe(e)

    operator fun get(id: String): Emparejado? = emparejados.firstOrNull { it.id == id }
    fun con(e: Emparejado) = copy(emparejados = if (get(e.id) == null) emparejados + e else emparejados.map { if (it.id == e.id) e else it })
    fun sin(id: String) = copy(emparejados = emparejados.filter { it.id != id })
    fun cambiar(id: String, que: (Emparejado) -> Emparejado): DatosRed = get(id)?.let { con(que(it)) } ?: this

    // Los de la fiesta se olvidan al terminar, salvo los que ya estaban emparejados para otra cosa. `sinInvitados`: los de la de aquí;
    // `sinAnfitriones`: la de otro, a la que se fue
    fun sinInvitados(cual: (Emparejado) -> Boolean = { true }) = sinFiesta({ Permiso.FIESTA in it.leDejo && cual(it) }) { it.copy(leDejo = it.leDejo - Permiso.FIESTA) }
    fun sinAnfitriones(cual: (Emparejado) -> Boolean = { true }) =
        sinFiesta({ (Permiso.FIESTA in it.quiero || Permiso.FIESTA in it.meDeja) && cual(it) }) { it.copy(quiero = it.quiero - Permiso.FIESTA, meDeja = it.meDeja - Permiso.FIESTA) }
    private fun sinFiesta(cual: (Emparejado) -> Boolean, que: (Emparejado) -> Emparejado) =
        copy(emparejados = emparejados.mapNotNull { e -> if (!cual(e)) e else que(e).takeIf { it.leDejo.isNotEmpty() || it.meDeja.isNotEmpty() || it.quiero.isNotEmpty() } })

    fun aJson(): JSONObject = JSONObject().put("encendida", encendida).put("compartir", compartir).put("controlable", controlable).put("solo_compartir", soloCompartir)
        .put("emparejados", JSONArray(emparejados.map { e ->
            JSONObject().put("id", e.id).put("nombre", e.nombre).put("le_dejo", aJson(e.leDejo)).put("me_deja", aJson(e.meDeja)).put("quiero", aJson(e.quiero))
                .put("direcciones", JSONArray(e.direcciones))
        }))

    companion object {
        const val MAXIMO_EMPAREJADOS = 20

        fun de(texto: String?): DatosRed {
            val j = runCatching { JSONObject(texto!!) }.getOrNull() ?: return DatosRed()
            return DatosRed(j.optBoolean("encendida", true), j.optBoolean("compartir"), j.optBoolean("controlable"), j.optBoolean("solo_compartir"), j.optJSONArray("emparejados").objetos().mapNotNull { e ->
                e.optString("id").takeIf(::esIdDeTelefono)?.let { id ->
                    Emparejado(id, limpiarNombre(e.optString("nombre")), permisos(e, "le_dejo"), permisos(e, "me_deja"), permisos(e, "quiero"), e.optJSONArray("direcciones").textos())
                }
            }.distinctBy { it.id }.take(MAXIMO_EMPAREJADOS)).sinInvitados()
        }

        fun aJson(p: Set<Permiso>) = JSONArray(p.map { it.clave })
        fun permisos(j: JSONObject, clave: String): Set<Permiso> = j.optJSONArray(clave).textos().mapNotNullTo(HashSet()) { Permiso.de(it) }
    }
}

internal fun JSONArray?.objetos(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
internal fun JSONArray?.textos(): List<String> = if (this == null) emptyList() else (0 until length()).mapNotNull { opt(it) as? String }

interface AlmacenRed {
    fun leer(): DatosRed
    fun guardar(d: DatosRed)
}

// ---------- Encontrarse en la red ----------

// Lo que se anuncia por mDNS: lo ve cualquiera que esté en el Wi-Fi
data class Anuncio(val id: String, val nombre: String, val puerto: Int, val abierto: Boolean)

// Un anuncio de otro. Nada de esto es de fiar: el id solo sirve para saber a cuál llamar, y al llamar se comprueba su llave
data class Visto(val clave: String, val id: String?, val nombre: String, val direcciones: List<Direccion>, val abierto: Boolean)

interface Descubridor {
    fun anunciar(a: Anuncio)
    fun dejarDeAnunciar()
    fun buscar(alVer: (Visto) -> Unit, alPerder: (String) -> Unit)
    fun dejarDeBuscar()
    // Alguien está mirando: buscar seguido otra vez
    fun insistir() = Unit
}

// Lo que cambia entre Android y una PC
interface Entorno {
    fun nombre(): String
    // Las de este aparato en la red local; vacía = sin Wi-Fi
    fun direcciones(): List<InetAddress> = direccionesPropias()
    // Sin conectar todavía. En Android sale por la red donde está `destino`, aunque haya una VPN o datos móviles
    fun socket(destino: InetAddress): java.net.Socket = java.net.Socket()
    fun datagrama(destino: InetAddress): java.net.DatagramSocket = java.net.DatagramSocket()
    // La puerta de enlace del Wi-Fi: si es el AP de un teléfono, es ese teléfono
    fun puertas(): List<InetAddress> = emptyList()
    fun aQuienPreguntar(): List<InetAddress> = (puertas() + direccionesParaTodos()).distinct()
    fun permitida(a: InetAddress): Boolean = esDeRedLocal(a)
    // Que el teléfono no se duerma durante ese tiempo. Se suelta solo
    fun despiertoUnRato(ms: Long) = Unit
}
