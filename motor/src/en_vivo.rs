//! Una emisión en vivo (radio por internet): un tubo que la app va llenando con lo que manda la estación.
//!
//! No tiene final ni se puede saltar en él. Pero al abrir un formato se miran sus primeros bytes y se vuelve al
//! principio (HE-AAC, el decodificador de Android), así que ese principio se guarda hasta que ya no hace falta.

use std::io::{ErrorKind, Read, Seek, SeekFrom};

use symphonia::core::io::MediaSource;

/// Lo que se guarda del principio. Abrir un AAC lee unas 40 tramas y el búfer de Symphonia, menos de 100 KB; un FLAC
/// de 24 bits, algo más
const PRINCIPIO_MAX: usize = 512 << 10;

pub struct EnVivo<R> {
    interno: R,
    /// Los primeros bytes. None: ya se leyó más que eso, y no se puede volver
    principio: Option<Vec<u8>>,
    pos: u64,
    /// Hasta dónde se ha leído del tubo
    leido: u64,
}

impl<R: Read> EnVivo<R> {
    pub fn nuevo(interno: R) -> Self {
        Self { interno, principio: Some(Vec::new()), pos: 0, leido: 0 }
    }
}

impl<R: Read> Read for EnVivo<R> {
    fn read(&mut self, b: &mut [u8]) -> std::io::Result<usize> {
        if self.pos < self.leido {
            // `seek` solo deja volver si está guardado
            let guardado = self.principio.as_deref().and_then(|p| p.get(self.pos as usize..)).unwrap_or_default();
            let n = guardado.len().min(b.len());
            b[..n].copy_from_slice(&guardado[..n]);
            self.pos += n as u64;
            return Ok(n);
        }
        let n = self.interno.read(b)?;
        if self.principio.as_ref().is_some_and(|p| p.len() + n > PRINCIPIO_MAX) {
            self.principio = None;
        }
        if let Some(p) = self.principio.as_mut() {
            p.extend_from_slice(&b[..n]);
        }
        self.leido += n as u64;
        self.pos = self.leido;
        Ok(n)
    }
}

impl<R> Seek for EnVivo<R> {
    fn seek(&mut self, a: SeekFrom) -> std::io::Result<u64> {
        let pos = match a {
            SeekFrom::Start(p) => p,
            SeekFrom::Current(d) => self.pos.checked_add_signed(d).ok_or(ErrorKind::InvalidInput)?,
            // No hay final
            SeekFrom::End(_) => return Err(ErrorKind::Unsupported.into()),
        };
        if pos != self.pos && (pos > self.leido || self.principio.is_none() && pos != self.leido) {
            return Err(ErrorKind::Unsupported.into());
        }
        self.pos = pos;
        Ok(pos)
    }
}

impl<R: Read + Send + Sync> MediaSource for EnVivo<R> {
    fn is_seekable(&self) -> bool { false }
    fn byte_len(&self) -> Option<u64> { None }
}

/// ¿El descriptor que dio la app es un tubo?
pub fn es_tubo(archivo: &std::fs::File) -> bool {
    #[cfg(unix)]
    {
        use std::os::unix::fs::FileTypeExt;
        archivo.metadata().is_ok_and(|m| m.file_type().is_fifo())
    }
    #[cfg(not(unix))]
    {
        let _ = archivo;
        false
    }
}

#[cfg(test)]
mod pruebas {
    use super::*;

    #[test]
    fn vuelve_al_principio_mientras_lo_tenga() {
        let datos: Vec<u8> = (0..PRINCIPIO_MAX * 2).map(|i| (i % 251) as u8).collect();
        let mut v = EnVivo::nuevo(std::io::Cursor::new(datos.clone()));
        let mut b = vec![0u8; 1000];
        v.read_exact(&mut b).unwrap();
        assert_eq!(v.seek(SeekFrom::Start(10)).unwrap(), 10);
        // Lo que falta de lo guardado, y después lo del tubo
        let mut otra = vec![0u8; 3000];
        v.read_exact(&mut otra).unwrap();
        assert_eq!(otra, datos[10..3010]);
        assert!(v.seek(SeekFrom::Start(5000)).is_err(), "adelante no se puede");
        assert!(v.seek(SeekFrom::End(0)).is_err());
        // Pasado el límite ya no se guarda, y lo que sigue sale entero
        let mut resto = Vec::new();
        v.read_to_end(&mut resto).unwrap();
        assert_eq!(resto, datos[3010..]);
        assert!(v.principio.is_none());
        assert!(v.seek(SeekFrom::Start(0)).is_err());
        assert_eq!(v.stream_position().unwrap(), datos.len() as u64);
    }
}
