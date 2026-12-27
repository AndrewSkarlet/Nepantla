# Cómo hacer una extensión para Nepantla

Una extensión es **una app aparte**, con su propia APK. Nepantla la encuentra si está instalada y la enseña en Ajustes › Extensiones, apagada. Cuando la persona la activa, se abre
al tocarla.

## Lo único obligatorio

Una pantalla (`Activity`) que responda a la acción `com.project.nepantla.EXTENSION`:

```xml
<activity
    android:name=".MiPantalla"
    android:exported="true"
    android:label="Mi extensión"
    android:description="@string/que_hace">
    <intent-filter>
        <action android:name="com.project.nepantla.EXTENSION" />
        <category android:name="android.intent.category.DEFAULT" />
    </intent-filter>
</activity>
```

- `android:label` es el nombre que se ve en la lista. Se corta a 60 letras.
- `android:description` dice qué hace, en una frase. Tiene que ser un recurso (`@string/…`); se corta a 160.
- `android:exported="true"`, o Android no deja que Nepantla la abra.

## Lo que ve la persona antes de activarla

Desde Nepantla 0.21.0: el nombre que lleva tu llave (`CN` y `O` del certificado), su huella, y los permisos que pide tu app, con el nombre que les pone Android. **Pon tu nombre al crear
la llave**, y no pidas permisos de más. Si un día firmas con otra llave, Nepantla vuelve a preguntar.
La tuya dirá «De terceros»: «De Nepantla» sale solo en las que llevan la firma de Nepantla.

## Qué puede hacer

Lo que Android le permita a tu app, con los permisos que pida la tuya. Nepantla no le presta los suyos, ni le da la biblioteca, el historial o las listas.

**Agregar música:** guarda el archivo con `MediaStore`, en `Music/` o en `Download/`, y Android se lo enseña a Nepantla como cualquier otra canción.

**Agregar su video:** guárdalo junto a la canción y con su mismo nombre, y Nepantla lo muestra en el reproductor mientras suena:

```
Download/Nepantla/Artista - Título.opus
Download/Nepantla/Artista - Título.mp4
```

Vale `.mp4`, `.webm`, `.mkv` o `.m4v`. El sonido del video no se usa, así que puede ir sin él. Van en `Download/` porque Android no deja guardar videos en `Music/`.

## El ejemplo completo

[Nepantla Downloader](https://github.com/AndrewSkarlet/Nepantla-Downloader-) es una extensión de verdad: baja música con yt-dlp y la deja lista para Nepantla. Es un proyecto aparte, que no usa nada del
código de Nepantla. Lo que conviene mirar:

| Para saber | Mira |
|---|---|
| Cómo se anuncia como extensión | `app/src/main/AndroidManifest.xml` |
| Cómo se guarda la canción con su video | `Guardar.kt` |
| Cómo se sigue trabajando al salir de la app | `Servicio.kt` |
| Cómo se usa Python dentro de una app | `YtDlp.kt` y `app/build.gradle.kts` |

## Hacer la tuya, paso a paso

1. En Android Studio, crea un proyecto vacío, o copia el ejemplo.
2. Pon **tu propio** `applicationId`: Android no deja instalar dos apps con el mismo, y nadie más debe usar `com.project.nepantla`.
3. Agrega a tu pantalla el `intent-filter` de arriba, con su nombre y su descripción.
4. Instálala y ábrela desde Nepantla, en Ajustes › Extensiones: ahí se activa.

## Empaquetarla

1. **Fírmala siempre con la misma llave.** Android solo actualiza una app si la firma es igual: si la pierdes, hay que desinstalar. Se crea en Android Studio, en
   Build › Generate Signed App Bundle or APK. Nunca la subas a un repositorio.
2. Genera una **APK** (no un App Bundle, que solo sirve en Google Play).
3. Sube `versionCode` en cada versión.
4. Compila para `arm64-v8a`, que es el procesador que pide Nepantla, y no agregues los demás si tu app lleva código nativo: pesaría el doble.
5. Di qué permisos pide y para qué, y qué licencia tiene lo que lleva dentro.

## De quién es la responsabilidad

Cada extensión es de su autor, y **quien la instala decide y responde por usarla**. Nepantla la enseña y la abre, pero no la revisa ni responde por lo que haga, lo que descargue o los
datos que recoja.

- **Si la haces tú:** pide solo los permisos que necesites, di para qué es cada uno, y di qué sale del teléfono y a dónde.
- **Si la instalas:** mira quién la hizo y qué permisos pide. Puede hacer lo que tú le permitas en Android, como cualquier app. Se le quitan los permisos, o se desinstala, en los ajustes
  de Android.

## Qué no hay todavía

Un visualizador hecho por otra app, o cambiar el sonido desde una extensión: hoy eso solo lo hace lo que viene dentro de Nepantla.
