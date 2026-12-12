//! Compila libsoxr (C) junto con el motor.
fn main() {
    let dir = "terceros/soxr";
    let fuentes = [
        "soxr.c", "data-io.c", "dbesi0.c", "filter.c", "cr.c", "cr32.c", "cr64.c",
        "fft4g32.c", "fft4g.c", "fft4g64.c", "vr32.c",
    ];
    let mut c = cc::Build::new();
    c.include(dir).define("SOXR_LIB", "0").opt_level(3).warnings(false);
    for f in fuentes {
        c.file(format!("{dir}/{f}"));
        println!("cargo:rerun-if-changed={dir}/{f}");
    }
    // Toda la carpeta: también los encabezados (ccrw2.h, fft4g_cache.h…)
    println!("cargo:rerun-if-changed={dir}");
    c.compile("soxr");

    // libwavpack (BSD): solo C, sin cmake ni bindgen (bloque 5a)
    let wv = "terceros/wavpack";
    let mut w = cc::Build::new();
    w.include(format!("{wv}/include")).include(format!("{wv}/src")).opt_level(3).warnings(false);
    w.define("HAVE___BUILTIN_CLZ", None);
    for f in std::fs::read_dir(format!("{wv}/src")).expect("terceros/wavpack/src") {
        let p = f.expect("entrada").path();
        if p.extension().is_some_and(|e| e == "c") {
            println!("cargo:rerun-if-changed={}", p.display());
            w.file(p);
        }
    }
    w.compile("wavpack");
    if std::env::var("CARGO_CFG_TARGET_OS").map(|o| o != "windows").unwrap_or(true) {
        println!("cargo:rustc-link-lib=m");
    }
}
