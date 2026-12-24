Guía de la interfaz 1.2.0
PRIMERO, antes de cualquier otra cosa: guarda este mensaje completo en docs/diseno/PENDIENTE.md y haz commit. Después aplica las dos correcciones, prueba, instala, haz push y detente. No empieces el bloque B hasta que yo lo pida.
Estado

* Rama interfaz/1.2.0. Bloque A (pasos 0 a 11) terminado, 728 pruebas en verde, subido e instalado en el LG G8. Sin merge ni PR.
* Bloques B y C (pasos 12 a 18) hechos; falta el OK de Andrew. El resumen está en REPORTE.md. No hacer merge ni PR sin su autorización.
* Diseño en docs/diseno/ (GUIA.md y maquetas).

Correcciones al bloque A (ahora)

1. Separadores de disco: alineados a la DERECHA, pequeños, con icono de disco. En vinilos, con icono de vinilo.
2. Negro AMOLED: debe mantener el fondo con la foto de la portada como los demás modos (hoy pinta negro liso). Revisa TemaDesdePortada, FondoDifuminado y lo que use "negro" (Álbum, Artista, Reproductor, mini reproductor, Editar lista). En Apariencia agrega la opción de mantener el fondo sin portada (por defecto, con portada). Sin portada + AMOLED = negro puro. Ajusta el texto de "Negro AMOLED". El paso 15 debe conservar esta opción.

Reglas

* Un commit por función, con pruebas. No borres pruebas existentes.
* Sin merge ni PR. No toques el ecualizador ni el motor Rust sin preguntar.
* Teléfono por adb: no desinstales la app ni borres datos o música. Respalda ajustes, historial, listas y cola antes de probar y restáuralos.
* Al terminar cada bloque: pruebas, instala, push, dime qué probar y espera mi OK.
* Estas decisiones mandan sobre PROMPT.txt y GUIA.md. Lo dibujado se ve como en el diseño. Lo que no exista avisa "Próximamente", sin datos inventados.

Bloque B (pasos 12 a 16)

12. Conectar teléfonos: compartir y control remoto visibles con "Próximamente"; contrato en el código sin red ni lógica; código de 6 dígitos; grupo "Origen" en los filtros; etiqueta "De <teléfono>" (vista mezclada); "Enviar a este teléfono"; aviso "Controlando <nombre>". (La opción Bluetooth se quitó el 23 dic 2026: solo red local.)
13. Radio: quitar FM. Las estaciones que ya muestra la app se quedan marcadas "ejemplo". Reproductor en "Detenida" y "Próximamente" al dar play. En vivo: sin barra, aleatorio ni repetir; sin título, ocultar "Está sonando"; si no conecta, "No se pudo conectar" con reintentar.
14. Listas: etiqueta Estándar/Personalizada; Editar lista Simple/Avanzada. Solo conecta el EQ por lista que ya existe; velocidad y tono, cambio de canción y volumen parejo quedan en "Próximamente".
15. Apariencia según la maqueta: vista previa, Día/Noche/Automático, Negro AMOLED, color, intensidad, Portada ligera, Animaciones, Mostrar al ajolote.
16. cover.mp4 en Álbum y Reproductor: en bucle, sin audio, un solo video compartido, respeta "Animaciones". Si no existe, portada normal.

Bloque C (pasos 17 y 18)

17. Ajustes era provisional: rediséñalo completo según las maquetas, un commit por pantalla. No pierdas ninguna opción que hoy funcione; si no está dibujada, acomódala con el mismo estilo. No toques la pantalla del ecualizador.

* Inicio de Ajustes: secciones nuevas, Simple/Avanzado y ajolote.
* Audio: Simple / A tu gusto / Avanzado. "Cálido" usa fase mínima: cambia en ModosAudio.kt la regla que fuerza lineal, solo para Cálido.
* "Sonido" pasa a "Motor y mezcla".
* Biblioteca: progreso, y "Analizar mi música" en lugar de la sección temporal.
* Analizador: pausar/seguir, "solo mientras carga", corregir BPM y tonalidad, ver dañados; BPM y tonalidad detectados se muestran como dudosos.
* Perfil: Mis dispositivos y "Ver top 5".
* Acerca de: novedades, creador, ayuda, Signalsmith Stretch en créditos; "Reportar un problema" usa los informes actuales; privacidad en "Próximamente".
* Extensiones y temas: "Próximamente".

18. Icono: usa iconoapp/nepantla_provisional.jpeg sin cambiar el dibujo, en su propio commit.

Ya decidido

* "Single" en portadas y "Sencillo" en filtros y Artista. La pestaña sigue llamándose "Playlist".
* "Una y parar" deja lista la siguiente canción en pausa.
