# Estado de Nepantla Red (biblioteca compartida y control remoto)

Rama `red/biblioteca-compartida`. El protocolo está en `PROTOCOLO_RED.md`.

| # | Bloque | Lógica | Interfaz |
|---|---|---|---|
| 1 | Encontrarse, emparejar y conectar | Lista, **sin probar en teléfonos** | Pantalla que ya había: conectada. Lo nuevo: falta |
| 2 | Control remoto | — | — |
| 3 | Biblioteca compartida | — | — |
| 4 | Streaming y caché | — | — |
| 5 | Envío de canciones y álbumes | — | — |
| 6 | Repetidas | — | — |
| 7 | Temporales en modo control | — | — |

## Decisiones de Andrew (23 dic 2026)

- Solo por la red local, con seis dígitos o QR. Sin Bluetooth: se quitó de la pantalla.
- TLS 1.3, con la llave de cada teléfono en Android Keystore y fijada al emparejar. Intentos limitados. Todo lo recibido se valida,
  aunque venga de un emparejado.
- Emparejar la biblioteca comparte en los dos sentidos. Opción «Solo compartir».
- Repetidas: suena siempre la local. La más ligera se elige solo entre copias remotas; si no hay ligera, la que exista, avisando
  que puede tardar.
- Caché interna amplia y configurable, con opción de vaciarla. Exponer el estado y el avance del envío, para mostrar ahí la mascota.
- Se envía `cover.mp4` o `canvas.mp4`, el que exista.
- Bouncy Castle (MIT) y ZXing (Apache 2.0), con su crédito en Acerca de.

## Qué debes conectar

Todo está en `Telefonos.conexion` (`ConectarTelefonos.kt`): datos en `estado`, órdenes en `ConexionTelefonos`.

### 1 · Conexión

- [ ] **Escribir la IP** si el teléfono no aparece: `escucharEn(direccion, codigo)` y `controlarEn(direccion, codigo)`. Devuelven
      `false` si está mal escrita. Mostrar en el otro teléfono `estado.direccion`.
- [ ] **Mostrar el QR**: `estado.qrParaCompartir` y `estado.qrParaControlar` son su texto; `CuadrosQr.de(texto)` da los cuadros para
      dibujarlo. Va siempre oscuro sobre blanco, también en modo noche. Cambia junto con los seis dígitos.
- [ ] **Leer el QR**: es un enlace `nepantla://`, que algunas cámaras abren y otras solo muestran como texto. Para no depender de
      eso, conviene un lector propio, que pide permiso de cámara: lo leído va a `recibirEnlace(texto)`.
- [ ] **Preguntar antes de aceptar un QR**: con `estado.enlacePendiente`, mostrar «¿Conectar con <nombre>?» y llamar a
      `responderEnlace(true o false)`. Sin esto, abrir un QR no hace nada: cualquier página web podría abrir uno.
- [ ] **Olvidar**: `estado.emparejados` y `olvidar(telefono)`. `estado.conectados` dice cuáles están ahora.
- [ ] **«Solo compartir»**: `estado.soloCompartir` y `fijarSoloCompartir(si)`.
- [ ] **Interruptor de todo**: `estado.encendida` y `encender(si)`. Recuerda el papel de cada teléfono.
- [ ] Opcional: `estado.emparejando` (esperando al otro) y `estado.esperaSegundos` (tras muchos códigos malos). Hoy el resultado sale
      en un aviso corto.

## Cómo probar

Los dos teléfonos en el mismo Wi-Fi común, con esta misma APK. Todavía no hay música compartida ni control: solo la conexión.

### 1 · Conexión

1. En los dos: Ajustes › Conectar teléfonos. Android 17 pide permiso de dispositivos cercanos.
2. En A, encender «Compartir mi música». Sale un código y una notificación.
3. En B, A aparece en la lista. Tocar «Conectar» y escribir el código. En los dos debe decir que están conectados.
4. Código malo: avisa, y A muestra otro. Al quinto, hay que esperar un minuto.
5. Apagar el Wi-Fi de B y encenderlo: vuelve solo, en unos segundos.
6. Cerrar la app en B y abrirla: vuelve sin código.
7. Pantallas apagadas 10 minutos: al volver, siguen conectados.
8. Apagar todo en los dos: desaparece la notificación.
9. En «Control remoto», lo mismo. Va a decir «Controlando…», pero los botones siguen manejando el teléfono propio hasta el #2.
10. Si hay una VPN, repetir el 3 con ella encendida.

**Con el AP de uno de los dos** (sin router): encender el AP en A y conectar B a él. Después, lo mismo desde el paso 1, y también al
revés: que comparta B y escuche A. Si no aparece en la lista, «Con un código» en B llama a A directamente.

Si algo falla, el aviso lo distingue: «No aparece» (no se llega al otro teléfono) o «contestó, pero la conexión se cortó (motivo)».

## Límites

- **Android 10 o posterior**: antes no hay TLS 1.3. En Android 8 y 9 la pantalla lo avisa.
- **Al reiniciar el teléfono, o si Android cierra la app**, hay que abrirla una vez: desde el fondo no podría hacer sonar nada.
- **Con alguien conectado**, la CPU y el Wi-Fi no se duermen. Falta medir la batería.
- **Un teléfono ya emparejado que se soltó** aparece en la lista: al tocarlo la pantalla pide el código, pero entra con cualquiera,
  porque ya se conoce su llave. Para quitarle el paso está «Olvidar».
- **AP de un teléfono**: Andrew lo probó el 23 dic 2026 y no conectó. Se agregó una búsqueda propia, además de la de Android; falta volver a
  probarlo.
- **Redes de invitados**, y algunas mesh, no dejan que dos aparatos se vean: ahí no conecta ni con la IP.
- **El anuncio en la red** lleva el nombre del teléfono: lo ve quien esté en el mismo Wi-Fi, solo mientras está encendido.
