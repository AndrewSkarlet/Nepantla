//! Devolverle el DAC a Android, y comprobar que lo tomó.
//!
//! `releaseInterface` de Android dice que sí con solo soltarlo: si después el controlador no volvió, calla. Con los EarPods y el KT
//! la música dejó de oírse así (25 dic 2026). Aquí se mira quién lo tiene, y se insiste mientras la tarjeta anterior termina de cerrarse.
//!
//! En un Motorola con MediaTek el controlador sí volvía, y aun así todo el sistema se quedaba mudo: la música va al DAC por un chip aparte
//! (`usb_offload`) que no volvía a arrancar. Por eso, antes, se reinicia el puerto: para el DAC es casi como desconectarlo y conectarlo.

use serde::Serialize;

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum Reinicio {
    Hecho,
    /// El núcleo lo trató como a otro aparato: esta conexión ya no sirve, y Android lo está viendo llegar
    Reconectado,
    Fallo(String),
}

pub trait Nucleo {
    /// Qué controlador tiene esa interfaz; None = ninguno
    fn controlador(&self, interfaz: u8) -> Option<String>;
    /// Que el núcleo busque uno para ella
    fn conectar(&self, interfaz: u8) -> Result<(), String>;
    /// Reinicia el puerto. Los controladores se sueltan y se vuelven a conectar solos
    fn reiniciar(&self) -> Reinicio;
}

const INTENTOS: u32 = 15;

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct Devolucion {
    pub reinicio: Reinicio,
    /// Quién quedó con la de control: `snd-usb-audio` es Android
    pub controlador: Option<String>,
    /// Interfaces de audio que se quedaron sin controlador
    pub sueltas: Vec<u8>,
    /// Cuántas veces hubo que pedirlo, además de la de Android
    pub intentos: u32,
    pub error: Option<String>,
}

/// Con todo ya soltado. Solo se pide la de control: su controlador toma las demás
pub fn devolver(n: &dyn Nucleo, control: u8, todas: &[u8], esperar: &mut dyn FnMut()) -> Devolucion {
    let reinicio = n.reiniciar();
    // Ya no hay a quién preguntarle: lo que contestara sería de una conexión muerta
    if reinicio == Reinicio::Reconectado { return Devolucion { reinicio, controlador: None, sueltas: vec![], intentos: 0, error: None }; }
    let (mut intentos, mut error) = (0, None);
    while n.controlador(control).is_none() && intentos < INTENTOS {
        if intentos > 0 { esperar(); }
        intentos += 1;
        error = n.conectar(control).err();
    }
    let sueltas = todas.iter().copied().filter(|i| n.controlador(*i).is_none()).collect();
    Devolucion { reinicio, controlador: n.controlador(control), sueltas, intentos, error }
}

#[cfg(test)]
mod pruebas {
    use super::*;
    use std::cell::Cell;

    /// Contesta EIO hasta que la tarjeta anterior se cierra
    struct Falso { cerrada_en: u32, pedidos: Cell<u32>, reinicio: Reinicio }
    impl Nucleo for Falso {
        fn reiniciar(&self) -> Reinicio {
            assert_eq!(self.pedidos.get(), 0, "antes de pedir nada");
            self.reinicio.clone()
        }
        fn controlador(&self, _: u8) -> Option<String> { (self.pedidos.get() >= self.cerrada_en).then(|| "snd-usb-audio".into()) }
        fn conectar(&self, i: u8) -> Result<(), String> {
            assert_eq!(i, 0, "solo la de control");
            self.pedidos.set(self.pedidos.get() + 1);
            if self.pedidos.get() >= self.cerrada_en { Ok(()) } else { Err("EIO".into()) }
        }
    }
    fn con(cerrada_en: u32, reinicio: Reinicio) -> (Devolucion, u32) {
        let mut esperas = 0;
        (devolver(&Falso { cerrada_en, pedidos: Cell::new(0), reinicio }, 0, &[0, 1, 2], &mut || esperas += 1), esperas)
    }
    fn probar(cerrada_en: u32) -> (Devolucion, u32) { con(cerrada_en, Reinicio::Hecho) }

    #[test]
    fn el_reinicio_puede_fallar_o_dar_otro_aparato() {
        let (d, esperas) = con(u32::MAX, Reinicio::Reconectado);
        assert_eq!((d.intentos, d.sueltas.len(), d.error, esperas), (0, 0, None, 0), "a una conexión muerta no se le insiste");
        let (d, _) = con(2, Reinicio::Fallo("EPERM".into()));
        assert_eq!((d.controlador.as_deref(), d.intentos), (Some("snd-usb-audio"), 2), "sin reinicio se devuelve como antes");
        // Lo que lee UsbDac.kt
        assert_eq!(serde_json::to_value(&d).unwrap()["reinicio"]["FALLO"], "EPERM");
        assert_eq!(serde_json::to_value(probar(0).0).unwrap()["reinicio"], "HECHO");
    }

    #[test]
    fn insiste_hasta_que_lo_toma() {
        assert_eq!(probar(0), (Devolucion { reinicio: Reinicio::Hecho, controlador: Some("snd-usb-audio".into()), sueltas: vec![], intentos: 0, error: None }, 0));
        let (d, esperas) = probar(4);
        assert_eq!((d.controlador.as_deref(), d.intentos, d.error, esperas), (Some("snd-usb-audio"), 4, None, 3));
    }

    #[test]
    fn si_no_vuelve_lo_dice_y_no_se_queda_ahi() {
        let (d, _) = probar(u32::MAX);
        assert_eq!((d.controlador, d.sueltas, d.intentos, d.error.as_deref()), (None, vec![0, 1, 2], INTENTOS, Some("EIO")));
    }
}
