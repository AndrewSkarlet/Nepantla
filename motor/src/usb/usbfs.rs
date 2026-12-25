//! El USB de Linux (usbfs), con el descriptor que da Android al abrir el aparato. Quien lo abre y lo cierra es la app.

use super::consulta::Control;
use super::devolucion::{Nucleo, Reinicio};

/// `struct usbdevfs_ctrltransfer` de linux/usbdevice_fs.h
#[repr(C)]
struct PedidoControl { tipo: u8, pedido: u8, valor: u16, indice: u16, largo: u16, espera_ms: u32, datos: *mut libc::c_void }

/// `struct usbdevfs_getdriver`
#[repr(C)]
struct PedidoControlador { interfaz: u32, nombre: [u8; 256] }

/// `struct usbdevfs_ioctl`
#[repr(C)]
struct PedidoInterfaz { interfaz: i32, codigo: i32, datos: *mut libc::c_void }

const fn ioctl(sentido: u32, numero: u32, largo: usize) -> u32 { sentido << 30 | (largo as u32) << 16 | (b'U' as u32) << 8 | numero }
const USBDEVFS_CONTROL: u32 = ioctl(3, 0, std::mem::size_of::<PedidoControl>());
const USBDEVFS_GETDRIVER: u32 = ioctl(1, 8, std::mem::size_of::<PedidoControlador>());
const USBDEVFS_IOCTL: u32 = ioctl(3, 18, std::mem::size_of::<PedidoInterfaz>());
const USBDEVFS_RESET: u32 = ioctl(0, 20, 0);
const USBDEVFS_CONNECT: u32 = ioctl(0, 23, 0);
// Los números de Linux en 64 bits: si una estructura no quedó igual, no compila
const _: () = assert!(USBDEVFS_RESET == 0x5514 && USBDEVFS_CONTROL == 0xC018_5500 && USBDEVFS_GETDRIVER == 0x4104_5508 && USBDEVFS_IOCTL == 0xC010_5512 && USBDEVFS_CONNECT == 0x5517);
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

impl Nucleo for Usbfs {
    fn reiniciar(&self) -> Reinicio {
        // SAFETY: RESET no lleva datos
        if unsafe { libc::ioctl(self.0, USBDEVFS_RESET as _) } >= 0 { return Reinicio::Hecho; }
        let e = std::io::Error::last_os_error();
        // ENODEV: al volver no era igual, y el núcleo lo dio de baja para verlo llegar otra vez
        if e.raw_os_error() == Some(libc::ENODEV) { Reinicio::Reconectado } else { Reinicio::Fallo(e.to_string()) }
    }

    fn controlador(&self, interfaz: u8) -> Option<String> {
        let mut p = PedidoControlador { interfaz: interfaz as u32, nombre: [0; 256] };
        // SAFETY: `p` vive durante la llamada y tiene el tamaño que espera el núcleo
        if unsafe { libc::ioctl(self.0, USBDEVFS_GETDRIVER as _, &mut p) } < 0 { return None; }
        let largo = p.nombre.iter().position(|b| *b == 0).unwrap_or(p.nombre.len());
        Some(String::from_utf8_lossy(&p.nombre[..largo]).into_owned())
    }

    fn conectar(&self, interfaz: u8) -> Result<(), String> {
        let mut p = PedidoInterfaz { interfaz: interfaz as i32, codigo: USBDEVFS_CONNECT as i32, datos: std::ptr::null_mut() };
        // SAFETY: igual; CONNECT no usa `datos`
        if unsafe { libc::ioctl(self.0, USBDEVFS_IOCTL as _, &mut p) } < 0 { Err(std::io::Error::last_os_error().to_string()) } else { Ok(()) }
    }
}
