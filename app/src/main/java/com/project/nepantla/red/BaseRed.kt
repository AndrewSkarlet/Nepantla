package com.project.nepantla.red

import com.project.nepantla.BaseSql
import org.json.JSONObject

// ---------- `nepantla_red.db` ----------
//
//   mias       cada canción que se comparte, con el número de su último cambio. `ficha` null = se borró
//   suyas      las de los otros teléfonos. Se guardan aunque no estén: al volver, se ven enseguida
//   telefonos  hasta dónde se tiene la biblioteca de cada uno
//   estado     la época de la propia, y su último número
//
// Todo se puede volver a hacer: no va en las copias de seguridad.
class TablasRed(private val base: BaseSql, nuevaEpoca: () -> String) : RegistroDeCambios, CopiaDeBibliotecas {
    companion object {
        // Sube con cada tabla nueva: crear() solo agrega las que falten
        const val VERSION = 2
        fun crear(base: BaseSql) {
            base.ejecutar("CREATE TABLE IF NOT EXISTS mias (id TEXT PRIMARY KEY, revision INTEGER NOT NULL, ficha TEXT)")
            base.ejecutar("CREATE INDEX IF NOT EXISTS mias_revision ON mias (revision)")
            base.ejecutar("CREATE TABLE IF NOT EXISTS suyas (telefono TEXT NOT NULL, id TEXT NOT NULL, ficha TEXT NOT NULL, PRIMARY KEY (telefono, id))")
            base.ejecutar("CREATE TABLE IF NOT EXISTS telefonos (telefono TEXT PRIMARY KEY, epoca TEXT NOT NULL, revision INTEGER NOT NULL)")
            // La huella de audio de las que se parecen a una de aquí; `version`: de qué archivo
            base.ejecutar("CREATE TABLE IF NOT EXISTS huellas (telefono TEXT NOT NULL, id TEXT NOT NULL, version TEXT NOT NULL, huella TEXT NOT NULL, PRIMARY KEY (telefono, id))")
            base.ejecutar("CREATE TABLE IF NOT EXISTS estado (clave TEXT PRIMARY KEY, valor TEXT NOT NULL)")
        }
        // Sube cada vez que FichaBiblioteca guarda un dato más. Una versión anterior tira lo que no conoce y aun así anota que está
        // al día: sin esto, al actualizar la app ese dato no llegaría nunca. 2: fecha del archivo y extensión (#4)
        const val LECTOR = 2
        private const val CLAVE_LECTOR = "lector"
        private const val EPOCA = "epoca"
        private const val REVISION = "revision"
        private fun Any?.largo() = (this as Number).toLong()
    }

    init { crear(base) }

    private fun estado(clave: String): String? = base.consultar("SELECT valor FROM estado WHERE clave = ?", clave).firstOrNull()?.get(0) as String?
    private fun ponerEstado(clave: String, valor: String) = base.ejecutar("INSERT OR REPLACE INTO estado (clave, valor) VALUES (?, ?)", clave, valor)

    // Lo copiado se sigue viendo mientras llega otra vez
    init { if (estado(CLAVE_LECTOR) != "$LECTOR") { base.ejecutar("DELETE FROM telefonos"); ponerEstado(CLAVE_LECTOR, "$LECTOR") } }

    // La próxima vez, entera
    @Synchronized fun olvidarMarca(telefono: String) = base.ejecutar("DELETE FROM telefonos WHERE telefono = ?", telefono)

    // ----- La propia -----

    override val epoca: String = estado(EPOCA) ?: nuevaEpoca().also { ponerEstado(EPOCA, it) }
    override var revision: Long = estado(REVISION)?.toLongOrNull() ?: 0
        private set

    // La biblioteca como está ahora: solo lo distinto recibe un número nuevo. true = algo cambió
    @Synchronized fun actualizarMias(ahora: List<FichaBiblioteca>): Boolean = base.transaccion {
        val antes = HashMap<String, String?>()
        for (f in base.consultar("SELECT id, ficha FROM mias")) antes[f[0] as String] = f[1] as String?
        var n = revision
        val vistas = HashSet<String>()
        fun poner(id: String, ficha: String?) = base.ejecutar("INSERT OR REPLACE INTO mias (id, revision, ficha) VALUES (?, ?, ?)", id, ++n, ficha)
        for (f in ahora) {
            if (!vistas.add(f.id)) continue
            val t = f.aJson().toString()
            if (antes[f.id] != t) poner(f.id, t)
        }
        for ((id, ficha) in antes) if (ficha != null && id !in vistas) poner(id, null)
        (n != revision).also { if (it) { ponerEstado(REVISION, n.toString()); revision = n } }
    }

    @Synchronized override fun cambios(desde: Long, maximo: Int): List<CambioBiblioteca> =
        base.consultar("SELECT revision, id, ficha FROM mias WHERE revision > ? ORDER BY revision LIMIT $maximo", desde)
            .map { CambioBiblioteca(it[0].largo(), it[1] as String, (it[2] as String?)?.let(::JSONObject)) }

    @Synchronized override fun cuantasDesde(desde: Long): Int = base.consultar("SELECT COUNT(*) FROM mias WHERE revision > ?", desde).single()[0].largo().toInt()

    // ¿Es una canción que se comparte? (y no una borrada, ni un id inventado)
    @Synchronized fun esMia(id: String): Boolean = base.consultar("SELECT 1 FROM mias WHERE id = ? AND ficha IS NOT NULL", id).isNotEmpty()

    // ----- Las de otros -----

    @Synchronized override fun marca(telefono: String): Pair<String, Long>? =
        base.consultar("SELECT epoca, revision FROM telefonos WHERE telefono = ?", telefono).firstOrNull()?.let { it[0] as String to it[1].largo() }

    @Synchronized override fun aplicar(telefono: String, epoca: String, hasta: Long, vaciarAntes: Boolean, poner: List<FichaBiblioteca>, quitar: List<String>) = base.transaccion {
        if (vaciarAntes) base.ejecutar("DELETE FROM suyas WHERE telefono = ?", telefono)
        for (f in poner) base.ejecutar("INSERT OR REPLACE INTO suyas (telefono, id, ficha) VALUES (?, ?, ?)", telefono, f.id, f.aJson().toString())
        for (id in quitar) base.ejecutar("DELETE FROM suyas WHERE telefono = ? AND id = ?", telefono, id)
        base.ejecutar("INSERT OR REPLACE INTO telefonos (telefono, epoca, revision) VALUES (?, ?, ?)", telefono, epoca, hasta)
    }

    @Synchronized override fun cuantas(telefono: String): Int = base.consultar("SELECT COUNT(*) FROM suyas WHERE telefono = ?", telefono).single()[0].largo().toInt()

    @Synchronized fun suyas(telefono: String): List<FichaBiblioteca> =
        base.consultar("SELECT ficha FROM suyas WHERE telefono = ? ORDER BY id", telefono).mapNotNull { f -> runCatching { FichaBiblioteca.de(JSONObject(f[0] as String)) }.getOrNull() }

    @Synchronized fun suya(telefono: String, id: String): FichaBiblioteca? =
        base.consultar("SELECT ficha FROM suyas WHERE telefono = ? AND id = ?", telefono, id).firstOrNull()?.let { f -> runCatching { FichaBiblioteca.de(JSONObject(f[0] as String)) }.getOrNull() }

    @Synchronized fun huellas(telefono: String): Map<Pair<String, String>, String> =
        base.consultar("SELECT id, version, huella FROM huellas WHERE telefono = ?", telefono).associate { (it[0] as String to it[1] as String) to it[2] as String }

    @Synchronized fun ponerHuella(telefono: String, id: String, version: String, huella: String) =
        base.ejecutar("INSERT OR REPLACE INTO huellas (telefono, id, version, huella) VALUES (?, ?, ?, ?)", telefono, id, version, huella)

    // La propia, como se contó
    @Synchronized fun mia(id: String): FichaBiblioteca? =
        base.consultar("SELECT ficha FROM mias WHERE id = ? AND ficha IS NOT NULL", id).firstOrNull()?.let { f -> FichaBiblioteca.de(JSONObject(f[0] as String)) }

    // De los teléfonos que ya no están emparejados no queda nada
    @Synchronized fun quedarseCon(telefonos: Set<String>) {
        for (t in base.consultar("SELECT telefono FROM telefonos UNION SELECT DISTINCT telefono FROM suyas UNION SELECT DISTINCT telefono FROM huellas").map { it[0] as String }) if (t !in telefonos) base.transaccion {
            base.ejecutar("DELETE FROM suyas WHERE telefono = ?", t)
            base.ejecutar("DELETE FROM telefonos WHERE telefono = ?", t)
            base.ejecutar("DELETE FROM huellas WHERE telefono = ?", t)
        }
    }
}
