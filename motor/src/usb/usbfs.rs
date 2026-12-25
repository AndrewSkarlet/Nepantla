//! El USB de Linux (usbfs), con el descriptor que da Android al abrir el aparato. Quien lo abre y lo cierra es la app.

use super::consulta::Control;

/// `struct usbdevfs_ctrltransfer` de linux/usbdevice_fs.h
#[repr(C)]
struct PedidoControl { tipo: u8, pedido: u8, valor: u16, indice: u16, largo: u16, espera_ms: u32, datos: *mut libc::c_void }

/// _IOWR('U', 0, struct usbdevfs_ctrltransfer)
const USBDEVFS_CONTROL: u32 = 3 << 30 | (std::mem::size_of::<PedidoControl>() as u32) << 16 | (b'U' as u32) << 8;
// El número de Linux en 64 bits: si la estructura no quedó igual, no compila
const _: () = assert!(USBDEVFS_CONTROL == 0xC018_5500);
const ESPERA_MS: u32 = 1_000;

/// No se queda con el descriptor: vale mientras la app no cierre su conexión
pub struct Usbfs(pub i32);

impl Control for Usbfs {
    fn leer(&mut self, tipo: u8, pedido: u8, valor: u16, indice: u16, donde: &mut [u8]) -> Result<usize, String> {
        // Solo lecturas: el bit alto dice que los datos vienen del DAC
        if tipo & 0x80 == 0 { return Err("no es una lectura".into()); }
        let largo = donde.len().min(u16::MAX as usize) as u16;
        let mut p = PedidoControl { tipo, pedido, valor, indice, largo, espera_ms: ESPERA_MS, datos: donde.as_mut_ptr().cast() };
        // SAFETY: `p` y `donde` viven durante la llamada, y el núcleo escribe `largo` bytes como mucho
        let n = unsafe { libc::ioctl(self.0, USBDEVFS_CONTROL as _, &mut p) };
        if n < 0 { Err(std::io::Error::last_os_error().to_string()) } else { Ok(n as usize) }
    }
}
