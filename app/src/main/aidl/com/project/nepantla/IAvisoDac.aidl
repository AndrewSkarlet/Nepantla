package com.project.nepantla;

// Lo que corre con el permiso de adb, por Shizuku (ServicioAvisoDac)
interface IAvisoDac {
    // El número con el que Shizuku pide cerrarlo
    void destroy() = 16777114;

    // Primero la salida y luego el micrófono. `ruta`: el archivo del DAC en Linux. `espera`: los ms entre que se va y vuelve. null = hecho; si no, qué falló
    String avisar(in int[] tipos, in String[] direcciones, in String[] nombres, String ruta, long espera) = 1;

    // Escribe `marca` en el registro de Android: lo que salga detrás es de después
    void marcar(String marca) = 2;

    // Del registro de Android, solo la marca y lo que dice el camino de audio USB de MediaTek
    String registro() = 3;

    // Lo que le sirve a quien haga el teléfono: tarjetas de sonido, propiedades y registro, solo del audio USB
    String datos() = 4;
}
