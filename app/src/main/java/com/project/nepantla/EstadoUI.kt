package com.project.nepantla

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

// Pedidos de una pantalla a la estructura general de la app (NepantlaApp)
object EstadoUI {
    // true mientras se eligen varias canciones. Al cambiar de pestaña se pone en false, y Biblioteca deja de elegir
    var seleccionActiva by mutableStateOf(false)

    // El panel de lo elegido (DesdeAbajo): cuántos hay, si enseña sus opciones y cuánto mide, en pixeles
    var panelesAbiertos by mutableIntStateOf(0)
    var panelExpandido by mutableStateOf(true)
    var altoDelPanel by mutableIntStateOf(0)

    // Íconos de la barra de notificaciones que pide la pantalla actual
    // (true = claros, false = oscuros, null = los del tema)
    var iconosClarosPedidos by mutableStateOf<Boolean?>(null)

    // El reproductor muestra letras sobre fondo claro (íconos del sistema oscuros)
    var reproductorIconosOscuros by mutableStateOf(false)

    // Se tocó en la barra la pestaña en la que ya se está (volver a su inicio o subir)
    var reseleccion by mutableStateOf(0)

    // Íconos que tiene en este momento la ventana principal (las hojas los copian)
    var iconosClarosActuales by mutableStateOf(true)

    // Se incrementa cuando hay que volver a leer la biblioteca (p. ej. tras eliminar)
    var versionBiblioteca by mutableStateOf(0)

    // Último pedido de lectura ya atendido. Vive con el proceso, no con la Activity: si
    // Android recrea la pantalla, el pedido que ya se atendió no se repite.
    private var versionAtendida = 0

    // true (una sola vez por pedido) si hay un pedido de lectura sin atender
    fun tomarPedidoBiblioteca(): Boolean {
        if (versionBiblioteca <= versionAtendida) return false
        versionAtendida = versionBiblioteca
        return true
    }

    // Actualización pedida con el gesto de arrastrar (muestra el indicador y el resultado)
    var actualizandoBiblioteca by mutableStateOf(false)
        private set
    var actualizacionPedida = false
        private set

    // Gesto de arrastrar: reutiliza el mismo escaneo (versionBiblioteca). Si ya se está
    // actualizando, no lanza otro.
    fun pedirActualizacion() {
        if (actualizandoBiblioteca) return
        actualizandoBiblioteca = true
        actualizacionPedida = true
        versionBiblioteca++
    }

    fun terminarActualizacion() {
        actualizandoBiblioteca = false
        actualizacionPedida = false
    }

    // La notificación pidió abrir el reproductor principal (NepantlaApp lo abre y lo baja)
    var abrirReproductorPedido by mutableStateOf(false)

    // La estación cuyo reproductor está abierto (Radio)
    var estacionAbierta by mutableStateOf<Estacion?>(null)

    // Se tocó reproducir sin motor (sin la librería nativa): NepantlaApp muestra el diálogo
    var avisoMotorNoDisponible by mutableStateOf(false)

    // Identidad del álbum que Biblioteca debe abrir (lo pide "Ir al álbum" del reproductor)
    var albumPorAbrir by mutableStateOf<String?>(null)

    // Lo que se acaba de quitar y se puede devolver (AvisoDeshacer.kt)
    var avisoDeshacer by mutableStateOf<AvisoDeshacer?>(null)

    // Una página de Sonido (PaginaSonido) que pidió la lupa de Ajustes
    var paginaDeSonidoPedida by mutableStateOf<String?>(null)

    // Una pestaña que el tema puesto no lleva en la barra, pedida desde Ajustes
    var pestanaPedida by mutableStateOf<Pestana?>(null)

    // La lupa de Inicio: Biblioteca abre su búsqueda al aparecer
    var buscarPedido by mutableStateOf(false)
}
