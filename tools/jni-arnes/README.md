# Arnés JNI del motor (prueba opcional)

Llama a las funciones nativas del motor (`motor/src/lib.rs`, `Java_com_project_nepantla_…`)
con una JVM real en la PC y `-Xcheck:jni`, sin teléfono. Comprueba que:

- ningún pánico ni excepción de Java cruce la frontera JNI;
- un texto `null` o ilegible devuelva `{"error": {"codigo": "ARGUMENTO_INVALIDO"}}`
  (el `perfil` del EQ con su mensaje propio; el `hash` del EQ por pista es opcional);
- los descriptores de archivo se cierren aunque la función regrese antes;
- las funciones de estado, eventos y formatos respondan.

No forma parte de `cargo test` del motor ni del CI: es un proyecto de Cargo aparte.

## Requisitos

- Linux (revisa `/proc/self/fd` para saber si un descriptor quedó abierto).
- Rust y un JDK 21 o más nuevo, con `JAVA_HOME` apuntando a él.

## Correrlo

```bash
cd tools/jni-arnes
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 cargo run --release
```

Imprime una línea `[OK]` o `[FALLA]` por caso y al final `fallos: N`.
Código de salida: 0 si todo pasa, 1 si algún caso falla, 2 si la JVM no arranca.

Córrelo después de tocar la capa JNI (`lib.rs`) o de cambiar la versión del crate `jni`.
Si se agrega o cambia una función nativa, agrega su caso en `src/main.rs`.
