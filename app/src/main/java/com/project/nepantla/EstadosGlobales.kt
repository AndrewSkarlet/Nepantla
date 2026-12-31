package com.project.nepantla

// Los objetos con estado de Compose se crean aquí, antes de pintar nada. Kotlin los crea la primera vez que alguien los usa: si es otro hilo (el que
// lee los archivos, por ejemplo) mientras la pantalla se compone, Compose no puede leer un estado más nuevo que su cuadro y la app se cierra.
// Salía 1 de cada 20 veces al abrir con un tema que empieza en Biblioteca. Uno nuevo se agrega aquí: lo comprueba EstadosGlobalesTest
internal object EstadosGlobales {
    @Volatile private var creados: List<Any> = emptyList()

    fun crear() {
        creados = listOf(
            AjustesArtistas, AjustesAudio, AjustesVisual, AnalisisArchivos, AnalizadorBiblioteca, Audifonos, AvisoDac, CambioDeTema, Caratulas, Consumo,
            Depuracion, DiagnosticoReproduccion, EstadoUI, Extensiones, FichasInternet, FiestaUI, Historial, ImagenVisual, ImagenesArtistaPropias,
            LetrasBiblioteca, LibrosEnCurso, MarcasAudiolibro, PerfilUsuario, PlaylistsAutomaticas, PortadasListas, PreferenciasBiblioteca,
            PreferenciasVisuales, Radio, RutaSalidaActual, TemasUsuario, Temporizador, UsbDac, Vibracion, VideosPortada
        )
    }
}
