package com.project.nepantla

import com.project.nepantla.busqueda.Normalizacion

// La búsqueda propia de la sección Audiolibros (sin Android): cada palabra tiene que aparecer
// en el título, el autor o el libro; sin importar mayúsculas ni acentos.
fun buscarAudiolibros(audiolibros: List<Cancion>, consulta: String): List<Cancion> {
    val palabras = Normalizacion.normalizar(consulta).split(' ').filter { it.isNotBlank() }
    if (palabras.isEmpty()) return audiolibros
    return audiolibros.filter { c ->
        val texto = Normalizacion.normalizar("${c.titulo} ${c.artista} ${c.album}")
        palabras.all { it in texto }
    }
}
