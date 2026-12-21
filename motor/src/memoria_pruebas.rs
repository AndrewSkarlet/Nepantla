//! Solo en las pruebas: un asignador que anota la mayor reserva de memoria de cada hilo, para
//! comprobar que un archivo hostil se rechaza SIN reservar memoria absurda.

use std::alloc::{GlobalAlloc, Layout, System};
use std::cell::Cell;

thread_local! {
    /// Mayor reserva (bytes) de este hilo desde el último `mayor_reserva`
    static MAYOR: Cell<usize> = const { Cell::new(0) };
}

struct Contador;

fn anotar(n: usize) {
    // try_with: durante el cierre de un hilo su variable puede ya no existir
    let _ = MAYOR.try_with(|m| if n > m.get() { m.set(n) });
}

// SAFETY: delega todo en el asignador del sistema; solo anota el tamaño pedido
unsafe impl GlobalAlloc for Contador {
    unsafe fn alloc(&self, l: Layout) -> *mut u8 {
        anotar(l.size());
        unsafe { System.alloc(l) }
    }
    unsafe fn alloc_zeroed(&self, l: Layout) -> *mut u8 {
        anotar(l.size());
        unsafe { System.alloc_zeroed(l) }
    }
    unsafe fn realloc(&self, p: *mut u8, l: Layout, nuevo: usize) -> *mut u8 {
        anotar(nuevo);
        unsafe { System.realloc(p, l, nuevo) }
    }
    unsafe fn dealloc(&self, p: *mut u8, l: Layout) {
        unsafe { System.dealloc(p, l) }
    }
}

#[global_allocator]
static CONTADOR: Contador = Contador;

/// Corre `f` y devuelve su resultado y la mayor reserva (bytes) que hizo este hilo
pub fn mayor_reserva<T>(f: impl FnOnce() -> T) -> (T, usize) {
    MAYOR.with(|m| m.set(0));
    let r = f();
    (r, MAYOR.with(|m| m.get()))
}
