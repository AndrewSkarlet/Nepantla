# Cómo hacer una extensión para Nepantla

Una extensión es **una app aparte**, con su propia APK. Nepantla la encuentra si está instalada, la enseña en Ajustes › Extensiones y la abre al tocarla.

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

## Qué puede hacer

Lo que Android le permita a tu app, con los permisos que pida la tuya. Nepantla no le presta los suyos, ni le da la biblioteca, el historial o las listas.

**Agregar música:** guarda el archivo en `Music/` con `MediaStore`, y Android se lo enseña a Nepantla como cualquier otra canción.

## Qué no hay todavía

Un visualizador hecho por otra app, o cambiar el sonido desde una extensión: hoy eso solo lo hace lo que viene dentro de Nepantla.
