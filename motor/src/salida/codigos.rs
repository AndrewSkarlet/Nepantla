//! Constantes de AAudio (aaudio/AAudio.h) que usa el motor.
//! Puras: también se usan en las pruebas de la PC.

pub const FORMATO_I16: i32 = 1;
pub const FORMATO_FLOTANTE: i32 = 2;
/// Entero de 24 bits en 3 bytes (Android 12 en adelante, como el de 32)
pub const FORMATO_I24: i32 = 3;
pub const FORMATO_I32: i32 = 4;
pub const RENDIMIENTO_NINGUNO: i32 = 10;
pub const RENDIMIENTO_AHORRO: i32 = 11;
pub const RENDIMIENTO_BAJA_LATENCIA: i32 = 12;
pub const COMPARTIDO_EXCLUSIVO: i32 = 0;
pub const COMPARTIDO_COMPARTIDO: i32 = 1;
pub const USO_MEDIA: i32 = 1;
pub const CONTENIDO_MUSICA: i32 = 2;
pub const ERROR_DESCONECTADO: i32 = -899;

pub fn texto_formato(f: i32) -> String {
    match f {
        FORMATO_I16 => "ENTERO_16".into(),
        FORMATO_FLOTANTE => "FLOTANTE_32".into(),
        FORMATO_I24 => "ENTERO_24_EMPACADO".into(),
        FORMATO_I32 => "ENTERO_32".into(),
        5 => "IEC61937".into(),
        0 => "SIN_ESPECIFICAR".into(),
        otro => format!("DESCONOCIDO_{otro}"),
    }
}

/// 0.25.0: formato del hardware (AAudioStream_getHardwareFormat). AAudio dice lo mismo para 24
/// empacado que para 8.24, y −1 para los que no tiene (p. ej. comprimido).
pub fn texto_formato_hardware(f: i32) -> Option<String> {
    match f {
        0 => None,
        -1 => Some("NO_RECONOCIDO_POR_AAUDIO".into()),
        FORMATO_I24 => Some("ENTERO_24_O_8_24".into()),
        otro => Some(texto_formato(otro)),
    }
}

/// Bytes de cada muestra en el búfer de AAudio
pub fn bytes_por_muestra(formato: i32) -> usize {
    match formato {
        FORMATO_I16 => 2,
        FORMATO_I24 => 3,
        _ => 4,
    }
}

pub fn texto_rendimiento(p: i32) -> String {
    match p {
        RENDIMIENTO_NINGUNO => "NINGUNO".into(),
        RENDIMIENTO_AHORRO => "AHORRO_DE_ENERGIA".into(),
        RENDIMIENTO_BAJA_LATENCIA => "BAJA_LATENCIA".into(),
        otro => format!("DESCONOCIDO_{otro}"),
    }
}

pub fn texto_compartido(m: i32) -> String {
    match m {
        COMPARTIDO_EXCLUSIVO => "EXCLUSIVO".into(),
        COMPARTIDO_COMPARTIDO => "COMPARTIDO".into(),
        otro => format!("DESCONOCIDO_{otro}"),
    }
}

/// Nombre de AAUDIO_USAGE_* (los que importan aquí; el resto, con su número)
pub fn texto_uso(u: i32) -> String {
    match u {
        USO_MEDIA => "MEDIA".into(),
        14 => "GAME".into(),
        0 => "SIN_ESPECIFICAR".into(),
        otro => format!("USO_{otro}"),
    }
}

pub fn texto_contenido(c: i32) -> String {
    match c {
        1 => "VOZ".into(),
        CONTENIDO_MUSICA => "MUSICA".into(),
        3 => "PELICULA".into(),
        4 => "SONIFICACION".into(),
        0 => "SIN_ESPECIFICAR".into(),
        otro => format!("CONTENIDO_{otro}"),
    }
}
