//! AMediaCodec, el decodificador de Android, con libmediandk en crudo (ver aac_sistema.rs).

use std::ffi::CStr;
use std::ptr::{null, null_mut, NonNull};

use ndk_sys as ffi;

use crate::aac_sistema::{DecodificadorDelSistema, Entrada, Salida};

pub struct CodecAndroid {
    codec: NonNull<ffi::AMediaCodec>,
    formato: Option<Formato>,
    /// El último bloque traía audio y la marca del final: no hay más que pedir
    acabado: bool,
}

#[derive(Clone, Copy)]
struct Formato {
    frecuencia: u32,
    canales: u16,
    /// Entrega float de 32 bits; si no, enteros de 16
    flotante: bool,
}

// AMediaCodec se puede usar desde cualquier hilo, uno a la vez: el motor lo prepara en uno y lo usa en otro
unsafe impl Send for CodecAndroid {}

impl Drop for CodecAndroid {
    fn drop(&mut self) {
        unsafe {
            ffi::AMediaCodec_stop(self.codec.as_ptr());
            ffi::AMediaCodec_delete(self.codec.as_ptr());
        }
    }
}

/// Lo que se le pide además de decodificar: todos los canales, y el volumen y la dinámica como están. Por defecto
/// Android los ajusta a −16 LKFS y comprime si el archivo trae esos datos; en Core eso lo decide ReplayGain. (Las
/// claves son las de MediaFormat; un Android que no conozca alguna la ignora)
const AJUSTES: [(&CStr, i32); 7] = [
    (c"aac-max-output-channel_count", 99),
    (c"aac-target-ref-level", -1),
    (c"aac-encoded-target-level", -1),
    (c"aac-drc-effect-type", -1),
    (c"aac-drc-cut-level", 0),
    (c"aac-drc-boost-level", 0),
    (c"aac-drc-heavy-compression", 0),
];

const MIME: &CStr = c"audio/mp4a-latm";
const FIN: u32 = ffi::AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM as u32;

fn bien(r: ffi::media_status_t, que: &str) -> Result<(), String> {
    if r == ffi::media_status_t::AMEDIA_OK { Ok(()) } else { Err(format!("{que}: {}", r.0)) }
}

impl CodecAndroid {
    pub fn crear(configuracion: &[u8], frecuencia: u32, canales: u16) -> Option<Self> {
        // Los de Google por su nombre: son los mismos en todos los teléfonos. Si no están, el que haya
        let codec = [c"c2.android.aac.decoder", c"OMX.google.aac.decoder"].into_iter()
            .find_map(|n| NonNull::new(unsafe { ffi::AMediaCodec_createCodecByName(n.as_ptr()) }))
            .or_else(|| NonNull::new(unsafe { ffi::AMediaCodec_createDecoderByType(MIME.as_ptr()) }))?;
        let este = Self { codec, formato: None, acabado: false };
        match este.preparar(configuracion, frecuencia, canales) {
            Ok(()) => Some(este),
            Err(e) => {
                log::warn!("AMediaCodec no aceptó el AAC: {e}");
                None
            }
        }
    }

    fn preparar(&self, configuracion: &[u8], frecuencia: u32, canales: u16) -> Result<(), String> {
        unsafe {
            let f = NonNull::new(ffi::AMediaFormat_new()).ok_or("sin memoria")?.as_ptr();
            ffi::AMediaFormat_setString(f, c"mime".as_ptr(), MIME.as_ptr());
            ffi::AMediaFormat_setInt32(f, c"sample-rate".as_ptr(), frecuencia as i32);
            ffi::AMediaFormat_setInt32(f, c"channel-count".as_ptr(), canales as i32);
            ffi::AMediaFormat_setBuffer(f, c"csd-0".as_ptr(), configuracion.as_ptr().cast(), configuracion.len() as _);
            for (clave, valor) in AJUSTES {
                ffi::AMediaFormat_setInt32(f, clave.as_ptr(), valor);
            }
            let r = ffi::AMediaCodec_configure(self.codec.as_ptr(), f, null_mut(), null_mut(), 0);
            ffi::AMediaFormat_delete(f);
            bien(r, "configurar")?;
            bien(ffi::AMediaCodec_start(self.codec.as_ptr()), "arrancar")
        }
    }

    fn leer_formato(&mut self) {
        unsafe {
            let f = ffi::AMediaCodec_getOutputFormat(self.codec.as_ptr());
            if f.is_null() {
                return;
            }
            let entero = |clave: &CStr| {
                let mut v = 0;
                ffi::AMediaFormat_getInt32(f, clave.as_ptr(), &mut v).then_some(v)
            };
            // pcm-encoding: 2 = 16 bits (lo normal, y puede no decirlo), 4 = float
            if let (Some(frecuencia @ 1..), Some(canales @ 1..=32)) = (entero(c"sample-rate"), entero(c"channel-count")) {
                self.formato = Some(Formato { frecuencia: frecuencia as u32, canales: canales as u16, flotante: entero(c"pcm-encoding") == Some(4) });
            }
            ffi::AMediaFormat_delete(f);
        }
    }
}

impl DecodificadorDelSistema for CodecAndroid {
    fn meter(&mut self, paquete: Option<&[u8]>, us: i64) -> Result<Entrada, String> {
        let codec = self.codec.as_ptr();
        unsafe {
            let i = ffi::AMediaCodec_dequeueInputBuffer(codec, 0);
            if i == ffi::AMEDIACODEC_INFO_TRY_AGAIN_LATER as isize {
                return Ok(Entrada::Lleno);
            }
            let i = usize::try_from(i).map_err(|_| format!("entrada: {i}"))?;
            let datos = paquete.unwrap_or(&[]);
            let mut cabe = 0;
            let bufer = ffi::AMediaCodec_getInputBuffer(codec, i, &mut cabe);
            // El búfer se devuelve siempre, aunque sea vacío: si no, Android se queda sin él
            let cabe = !bufer.is_null() && datos.len() <= cabe as usize;
            if cabe {
                std::ptr::copy_nonoverlapping(datos.as_ptr(), bufer, datos.len());
            }
            let banderas = if paquete.is_none() { FIN } else { 0 };
            bien(ffi::AMediaCodec_queueInputBuffer(codec, i, 0, if cabe { datos.len() as _ } else { 0 }, us.max(0) as u64, banderas), "meter")?;
            Ok(if cabe || paquete.is_none() { Entrada::Dentro } else { Entrada::Descartado })
        }
    }

    fn sacar(&mut self, salida: &mut Vec<f32>, espera_us: i64) -> Result<Salida, String> {
        if self.acabado {
            return Ok(Salida::Fin);
        }
        let codec = self.codec.as_ptr();
        let mut info = ffi::AMediaCodecBufferInfo { offset: 0, size: 0, presentationTimeUs: 0, flags: 0 };
        loop {
            let i = unsafe { ffi::AMediaCodec_dequeueOutputBuffer(codec, &mut info, espera_us) };
            if i == ffi::AMEDIACODEC_INFO_TRY_AGAIN_LATER as isize {
                return Ok(Salida::Nada);
            }
            if i == ffi::AMEDIACODEC_INFO_OUTPUT_FORMAT_CHANGED as isize {
                self.leer_formato();
                continue;
            }
            if i == ffi::AMEDIACODEC_INFO_OUTPUT_BUFFERS_CHANGED as isize {
                continue;
            }
            let i = usize::try_from(i).map_err(|_| format!("salida: {i}"))?;
            if self.formato.is_none() {
                self.leer_formato();
            }
            let flotante = self.formato.is_some_and(|f| f.flotante);
            unsafe {
                let mut cabe = 0;
                let bufer = ffi::AMediaCodec_getOutputBuffer(codec, i, &mut cabe).cast_const();
                let (desde, largo) = (info.offset.max(0) as usize, info.size.max(0) as usize);
                if bufer != null() && desde + largo <= cabe as usize {
                    let datos = std::slice::from_raw_parts(bufer.add(desde), largo);
                    if flotante {
                        salida.extend(datos.chunks_exact(4).map(|b| f32::from_ne_bytes([b[0], b[1], b[2], b[3]])));
                    } else {
                        salida.extend(datos.chunks_exact(2).map(|b| i16::from_ne_bytes([b[0], b[1]]) as f32 / 32_768.0));
                    }
                }
                ffi::AMediaCodec_releaseOutputBuffer(codec, i, false);
            }
            // El último puede venir vacío, solo con la marca del final
            self.acabado = info.flags & FIN != 0;
            return Ok(if self.acabado && salida.is_empty() { Salida::Fin } else { Salida::Audio { us: info.presentationTimeUs } });
        }
    }

    fn formato(&self) -> Option<(u32, u16)> {
        self.formato.map(|f| (f.frecuencia, f.canales))
    }

    fn vaciar(&mut self) -> Result<(), String> {
        self.acabado = false;
        bien(unsafe { ffi::AMediaCodec_flush(self.codec.as_ptr()) }, "vaciar")
    }
}
