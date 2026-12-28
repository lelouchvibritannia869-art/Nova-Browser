use nova_core::{resolve_navigation, NavigationTarget};
use std::ffi::{CStr, CString};
use std::os::raw::c_char;
use std::ptr;
use std::hint::black_box;
use std::time::Instant;

fn rust_ffi_resolve(input: &str) -> *mut c_char {
    let output = match resolve_navigation(input, "") {
        Ok(NavigationTarget::Web(url)) => url.to_string(),
        Ok(NavigationTarget::Search(query)) => format!("SEARCH:{query}"),
        Err(_) => return ptr::null_mut(),
    };
    CString::new(output).map(CString::into_raw).unwrap_or(ptr::null_mut())
}

fn main() {
    let inputs = [
        "https://example.com/path?q=1", "example.com:8443/path", "site:example.com",
        "Nova Browser", "bücher.de", "http://127.0.0.1:8080", "javascript:alert(1)",
    ];
    const ITERATIONS: usize = 20_000;
    println!("Rust C-ABI-equivalent resolver; iterations per input={ITERATIONS}");
    let mut sink = 0usize;
    for input in inputs {
        let start = Instant::now();
        for _ in 0..ITERATIONS {
            let raw = rust_ffi_resolve(input);
            if !raw.is_null() {
                unsafe {
                    sink += CStr::from_ptr(raw).to_bytes().len();
                    drop(CString::from_raw(raw));
                }
            }
            black_box(sink);
        }
        println!("{input} ns/op={}", start.elapsed().as_nanos() / ITERATIONS as u128);
    }
    println!("sink={sink}");
}
