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

// ---------- Para sonar (exclusivo.rs) ----------

use super::descriptores::Extremo;
use super::exclusivo::{Isocrono, Perdido, Puerto};

#[repr(C)]
struct PedidoAlterno { interfaz: u32, alterno: u32 }

/// `struct usbdevfs_urb`, sin los paquetes, que van detrás
#[repr(C)]
struct Urb {
    tipo: u8, extremo: u8, estado: i32, banderas: u32, datos: *mut libc::c_void, largo: i32, real: i32, inicio: i32, paquetes: i32, errores: i32, senal: u32, usuario: *mut libc::c_void,
}
/// `struct usbdevfs_iso_packet_desc`
#[repr(C)]
#[derive(Clone, Copy)]
struct Paquete { largo: u32, real: u32, estado: u32 }

const USBDEVFS_SETINTERFACE: u32 = 2 << 30 | 8 << 16 | (b'U' as u32) << 8 | 4;
const USBDEVFS_SUBMITURB: u32 = 2 << 30 | 56 << 16 | (b'U' as u32) << 8 | 10;
const USBDEVFS_DISCARDURB: u32 = (b'U' as u32) << 8 | 11;
const USBDEVFS_REAPURBNDELAY: u32 = 1 << 30 | 8 << 16 | (b'U' as u32) << 8 | 13;
const USBDEVFS_GET_SPEED: u32 = (b'U' as u32) << 8 | 31;
const _: () = assert!(std::mem::size_of::<PedidoAlterno>() == 8 && std::mem::size_of::<Urb>() == 56 && std::mem::size_of::<Paquete>() == 12);
const USBDEVFS_RESET: u32 = (b'U' as u32) << 8 | 20;
const URB_ISO: u8 = 0;
/// Lo antes posible, detrás del anterior
const URB_YA: u32 = 2;
const ESPERA_ESCRIBIR_MS: u32 = 1_000;

fn ultimo() -> String { std::io::Error::last_os_error().to_string() }

/// Reinicia el DAC, con sus interfaces ya sueltas: casi como desconectarlo y conectarlo. El núcleo le vuelve a poner su controlador.
/// Err con ENODEV: el núcleo lo trató como a otro aparato, y Android lo ve llegar de nuevo
pub fn reiniciar(fd: i32) -> Result<(), String> {
    // SAFETY: RESET no lleva datos
    if unsafe { libc::ioctl(fd, USBDEVFS_RESET as _) } < 0 { Err(ultimo()) } else { Ok(()) }
}

impl Puerto for Usbfs {
    fn leer(&self, tipo: u8, pedido: u8, valor: u16, indice: u16, donde: &mut [u8]) -> Result<usize, String> { Control::leer(&mut Usbfs(self.0), tipo, pedido, valor, indice, donde) }

    fn escribir(&self, tipo: u8, pedido: u8, valor: u16, indice: u16, datos: &[u8]) -> Result<(), String> {
        if tipo & 0x80 != 0 { return Err("no es una escritura".into()); }
        // El núcleo pide un puntero que se pueda escribir, aunque aquí solo lea
        let mut copia = datos.to_vec();
        let mut p = PedidoControl { tipo, pedido, valor, indice, largo: copia.len() as u16, espera_ms: ESPERA_ESCRIBIR_MS, datos: copia.as_mut_ptr().cast() };
        // SAFETY: `p` y `copia` viven durante la llamada
        let n = unsafe { libc::ioctl(self.0, USBDEVFS_CONTROL as _, &mut p) };
        if n < 0 { Err(ultimo()) } else if n as usize == datos.len() { Ok(()) } else { Err(format!("recibió {n} bytes de {}", datos.len())) }
    }

    fn alterno(&self, interfaz: u8, alterno: u8) -> Result<(), String> {
        let mut p = PedidoAlterno { interfaz: interfaz as u32, alterno: alterno as u32 };
        // SAFETY: `p` vive durante la llamada
        if unsafe { libc::ioctl(self.0, USBDEVFS_SETINTERFACE as _, &mut p) } < 0 { Err(format!("Alterno {interfaz}.{alterno}: {}", ultimo())) } else { Ok(()) }
    }

    fn ritmo(&self, e: &Extremo) -> Result<u32, String> {
        // Alta velocidad y más: 8000 microtramas por segundo, una de cada 2^(intervalo − 1)
        let rapido = 8_000u32 >> (e.intervalo.clamp(1, 16) - 1);
        // SAFETY: GET_SPEED no lleva datos
        match unsafe { libc::ioctl(self.0, USBDEVFS_GET_SPEED as _) } {
            2 => return Ok(1_000),
            3..=6 => return Ok(rapido),
            _ => {}
        }
        // Un núcleo de antes no lo dice: se mide con paquetes vacíos, que no suenan
        let mut f = Envios::nuevo(self.0, e.direccion);
        let vacios = [0u32; 64];
        let ini = std::time::Instant::now();
        for _ in 0..2 { f.enviar(&vacios, &[]).map_err(|p| p.0)?; }
        for _ in 0..2 { if f.esperar(500).map_err(|p| p.0)?.is_none() { return Err("El DAC no contesta".into()); } }
        // 128 paquetes: 128 ms a velocidad completa, 16 a alta
        Ok(if ini.elapsed().as_millis() > 70 { 1_000 } else { rapido })
    }

    fn sigue(&self) -> bool {
        // SAFETY: GET_SPEED no lleva datos. Un núcleo que no lo conoce contesta otro error, y con el aparato ido es siempre ENODEV
        unsafe { libc::ioctl(self.0, USBDEVFS_GET_SPEED as _) >= 0 || std::io::Error::last_os_error().raw_os_error() != Some(libc::ENODEV) }
    }

    fn flujo(&self, e: &Extremo) -> Box<dyn Isocrono> { Box::new(Envios::nuevo(self.0, e.direccion)) }
}

/// Un envío: su URB con los paquetes detrás, y sus datos. No se mueven mientras el núcleo los tenga
struct Envio { urb: Vec<u64>, datos: Vec<u8> }
impl Envio {
    fn cabeza(&mut self) -> *mut Urb { self.urb.as_mut_ptr().cast() }
}

struct Envios { fd: i32, extremo: u8, fuera: std::collections::VecDeque<Envio>, libres: Vec<Envio> }
// SAFETY: los punteros de cada URB apuntan a la memoria de su propio Envio
unsafe impl Send for Envios {}

impl Envios {
    fn nuevo(fd: i32, extremo: u8) -> Self { Self { fd, extremo, fuera: Default::default(), libres: Vec::new() } }

    /// El más viejo, si ya terminó. Los isócronos de un mismo extremo terminan en orden
    fn recoger(&mut self) -> Result<Option<Envio>, String> {
        loop {
            let mut u: *mut Urb = std::ptr::null_mut();
            // SAFETY: el núcleo escribe un puntero en `u`
            if unsafe { libc::ioctl(self.fd, USBDEVFS_REAPURBNDELAY as _, &mut u) } < 0 {
                let e = std::io::Error::last_os_error();
                return if e.raw_os_error() == Some(libc::EAGAIN) { Ok(None) } else { Err(format!("recoger: {e}")) };
            }
            // Uno que dejó sin recoger el flujo anterior: ya terminó, y no es un error. Antes se tomaba por una desconexión
            if let Some(i) = self.fuera.iter_mut().position(|x| x.cabeza() == u) { return Ok(self.fuera.remove(i)); }
        }
    }
}

impl Isocrono for Envios {
    fn enviar(&mut self, paquetes: &[u32], datos: &[u8]) -> Result<(), Perdido> {
        let mut e = self.libres.pop().unwrap_or(Envio { urb: Vec::new(), datos: Vec::new() });
        e.urb.clear();
        e.urb.resize((56 + 12 * paquetes.len()).div_ceil(8), 0);
        e.datos.clear();
        e.datos.extend_from_slice(datos);
        let punteros = (e.datos.as_mut_ptr(), e.cabeza());
        // SAFETY: `urb` tiene sitio para la cabeza y sus paquetes, alineado a 8
        unsafe {
            punteros.1.write(Urb { tipo: URB_ISO, extremo: self.extremo, estado: 0, banderas: URB_YA, datos: punteros.0.cast(), largo: datos.len() as i32, real: 0, inicio: 0,
                paquetes: paquetes.len() as i32, errores: 0, senal: 0, usuario: std::ptr::null_mut() });
            let detras = punteros.1.add(1).cast::<Paquete>();
            for (i, l) in paquetes.iter().enumerate() { detras.add(i).write(Paquete { largo: *l, real: 0, estado: 0 }); }
            if libc::ioctl(self.fd, USBDEVFS_SUBMITURB as _, punteros.1) < 0 { return Err(Perdido(format!("enviar: {}", ultimo()))); }
        }
        self.fuera.push_back(e);
        Ok(())
    }

    fn esperar(&mut self, ms: u32) -> Result<Option<u32>, Perdido> {
        let ini = std::time::Instant::now();
        loop {
            if let Some(mut e) = self.recoger().map_err(Perdido)? {
                let u = e.cabeza();
                // SAFETY: ya es nuestro otra vez
                let (estado, n) = unsafe { ((*u).estado, (*u).paquetes as usize) };
                if matches!(-estado, libc::ENODEV | libc::ESHUTDOWN) { return Err(Perdido(format!("un envío volvió con error {}", -estado))); }
                // SAFETY: `n` paquetes detrás de la cabeza
                let fallidos = unsafe { std::slice::from_raw_parts(u.add(1).cast::<Paquete>(), n) }.iter().filter(|p| p.estado != 0).count() as u32;
                self.libres.push(e);
                return Ok(Some(fallidos));
            }
            let quedan = (ms as i32) - ini.elapsed().as_millis() as i32;
            if quedan <= 0 { return Ok(None); }
            let mut p = libc::pollfd { fd: self.fd, events: libc::POLLOUT, revents: 0 };
            // SAFETY: un solo pollfd, que vive durante la llamada
            unsafe { libc::poll(&mut p, 1, quedan); }
            if p.revents & (libc::POLLHUP | libc::POLLERR) != 0 && p.revents & libc::POLLOUT == 0 { return Err(Perdido("el USB se cerró".into())); }
        }
    }
}

impl Drop for Envios {
    fn drop(&mut self) {
        // Si algo sigue fuera, se cancela y se espera: el núcleo todavía usa esa memoria
        for i in 0..self.fuera.len() {
            let u = self.fuera[i].cabeza();
            // SAFETY: el URB sigue vivo en `fuera`
            unsafe { libc::ioctl(self.fd, USBDEVFS_DISCARDURB as _, u); }
        }
        let ini = std::time::Instant::now();
        while !self.fuera.is_empty() && ini.elapsed().as_millis() < 1_000 {
            match self.recoger() { Ok(Some(_)) => {} Ok(None) => std::thread::sleep(std::time::Duration::from_millis(2)), Err(_) => break }
        }
        // Lo que no volvió no se libera: mejor perder unos KB que darle al núcleo memoria de otro
        std::mem::forget(std::mem::take(&mut self.fuera));
    }
}
