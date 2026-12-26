package com.project.nepantla;

// Lo que corre con el permiso de adb, por Shizuku (ServicioAvisoDac)
interface IAvisoDac {
    // El número con el que Shizuku pide cerrarlo
    void destroy() = 16777114;

    // Primero la salida y luego el micrófono. `ruta`: el archivo del DAC en Linux. null = hecho; si no, qué falló
    String avisar(in int[] tipos, in String[] direcciones, in String[] nombres, String ruta) = 1;
}
