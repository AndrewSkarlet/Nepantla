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
    println!("cargo:rerun-if-changed={dir}/soxr-config.h");
    c.compile("soxr");
    if std::env::var("CARGO_CFG_TARGET_OS").map(|o| o != "windows").unwrap_or(true) {
        println!("cargo:rustc-link-lib=m");
    }
}
