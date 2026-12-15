package com.project.nepantla.artistas.musicbrainz

// Lee las respuestas JSON de MusicBrainz (sin red): búsqueda de artistas y de grupos de lanzamientos.
object ParseadorMB {
    fun artistas(json: String): List<CandidatoMB> {
        val raiz = try { MiniJson.objeto(MiniJson.leer(json)) } catch (e: MiniJson.ErrorJson) {
            throw RespuestaInvalidaMB(e.message ?: "JSON inválido")
        } ?: throw RespuestaInvalidaMB("Se esperaba un objeto")
        return MiniJson.lista(raiz["artists"]).mapNotNull { a ->
            val o = MiniJson.objeto(a) ?: return@mapNotNull null
            val id = o["id"] as? String ?: return@mapNotNull null
            val nombre = o["name"] as? String ?: return@mapNotNull null
            CandidatoMB(
                mbid = id, nombre = nombre,
                puntaje = (o["score"] as? Double)?.toInt() ?: 0,
                tipo = o["type"] as? String,
                pais = o["country"] as? String,
                inicio = MiniJson.objeto(o["life-span"])?.get("begin") as? String,
                alias = MiniJson.lista(o["aliases"]).mapNotNull { MiniJson.objeto(it)?.get("name") as? String }
            )
        }
    }

    // MBID de los artistas acreditados en los grupos de lanzamientos de la respuesta
    fun artistasDeLanzamientos(json: String): Set<String> {
        val raiz = try { MiniJson.objeto(MiniJson.leer(json)) } catch (e: MiniJson.ErrorJson) {
            throw RespuestaInvalidaMB(e.message ?: "JSON inválido")
        } ?: throw RespuestaInvalidaMB("Se esperaba un objeto")
        val ids = LinkedHashSet<String>()
        for (g in MiniJson.lista(raiz["release-groups"])) {
            for (credito in MiniJson.lista(MiniJson.objeto(g)?.get("artist-credit"))) {
                (MiniJson.objeto(MiniJson.objeto(credito)?.get("artist"))?.get("id") as? String)?.let { ids += it }
            }
        }
        return ids
    }
}
