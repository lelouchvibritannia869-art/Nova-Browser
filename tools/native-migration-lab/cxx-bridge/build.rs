fn main() {
    cxx_build::bridge("src/lib.rs")
        .include("src")
        .file("src/bridge.cc")
        .flag_if_supported("-std=c++20")
        .compile("nova_migration_cxx_smoke");
    println!("cargo:rerun-if-changed=src/lib.rs");
    println!("cargo:rerun-if-changed=src/bridge.cc");
    println!("cargo:rerun-if-changed=src/bridge.h");
}
