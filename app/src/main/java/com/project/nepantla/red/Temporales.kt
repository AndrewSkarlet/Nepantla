package com.project.nepantla.red

// ---------- Canciones prestadas mientras se controla (docs/PROTOCOLO_RED.md, sección 10) ----------
//
// El control pone en la fila una canción que el anfitrión no tiene: junto con su ficha va lo que hace falta para pedirla. El
// anfitrión la baja como cualquier otra de la red, aunque no se compartan la biblioteca, y al terminar la borra.
//
// Los dos lados llevan esta cuenta: quien presta, qué puede pedir cada teléfono; quien recibe, qué le ofreció cada uno.
class Prestadas(private val maximo: Int = 2 * MAXIMO_FILA) {
    private val porTelefono = HashMap<String, LinkedHashMap<String, FichaBiblioteca>>()

    // false = no se puede pedir (no se sabe cuánto mide), o ya son demasiadas
    @Synchronized fun poner(telefono: String, f: FichaBiblioteca): Boolean {
        if (f.pedido == null) return false
        val suyas = porTelefono.getOrPut(telefono) { LinkedHashMap() }
        if (f.id !in suyas && suyas.size >= maximo) return false
        suyas[f.id] = f
        return true
    }

    @Synchronized fun una(telefono: String, id: String): FichaBiblioteca? = porTelefono[telefono]?.get(id)
    @Synchronized fun hay(telefono: String): Boolean = !porTelefono[telefono].isNullOrEmpty()
    @Synchronized fun telefonos(): Set<String> = porTelefono.filterValues { it.isNotEmpty() }.keys.toSet()
    @Synchronized fun de(telefono: String): List<FichaBiblioteca> = porTelefono[telefono]?.values?.toList().orEmpty()
    @Synchronized fun quitar(telefono: String, id: String) { porTelefono[telefono]?.remove(id) }
    @Synchronized fun quitar(telefono: String) { porTelefono.remove(telefono) }
}

// ¿Sigue controlando ese teléfono a este? null = no se sabe: se cortó, o acaba de volver y aún no lo dice
fun sigueControlando(f: FotoRed, id: String): Boolean? {
    val e = f.datos[id] ?: return false
    // Un invitado de la fiesta sigue en ella aunque se le apague la pantalla: lo que mandó se queda hasta que termine o se vaya
    if (f.datos.activo && Permiso.FIESTA in f.datos.dejoA(e)) return true
    if (!f.datos.activo || Permiso.CONTROL !in f.datos.dejoA(e)) return false
    val c = f.conectados[id]?.takeIf { it.dicho } ?: return null
    return Permiso.CONTROL in c.quiere
}
