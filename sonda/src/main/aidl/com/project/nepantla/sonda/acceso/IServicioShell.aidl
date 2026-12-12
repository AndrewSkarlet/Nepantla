// Servicio que Shizuku corre como shell (UserService). Devuelve la salida por un tubo
// porque los dumps pasan de 1 MB y no caben en una transacción de binder.
package com.project.nepantla.sonda.acceso;

interface IServicioShell {
    // Código reservado por Shizuku para cerrar el servicio
    void destroy() = 16777114;

    // Corre "sh -c comando" (stdout y stderr juntos); el lado de lectura del tubo
    ParcelFileDescriptor ejecutar(String comando) = 1;
}
