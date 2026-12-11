//! DSD (DSF / DFF) → PCM en Core (bloque 5a, paso 3)

use symphonia::core::io::MediaSource;

use crate::contratos::ErrorMotor;
use crate::propios::{Descripcion, FuentePropia, Tipo};

pub fn abrir(_tipo: Tipo, _fuente: Box<dyn MediaSource>) -> Result<(Box<dyn FuentePropia>, Descripcion), ErrorMotor> {
    Err(ErrorMotor::fatal("CODEC_NO_SOPORTADO", "DSD todavía no se convierte a PCM"))
}
