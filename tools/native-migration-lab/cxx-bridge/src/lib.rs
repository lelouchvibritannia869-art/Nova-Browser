#[cxx::bridge]
mod ffi {
    unsafe extern "C++" {
        include!("bridge.h");
        fn cpp_add(left: i32, right: i32) -> i32;
    }
}

#[no_mangle]
pub extern "C" fn rust_calls_cpp(left: i32, right: i32) -> i32 {
    ffi::cpp_add(left, right)
}

#[cfg(test)]
mod tests {
    #[test]
    fn cxx_bridge_calls_cpp() {
        assert_eq!(super::rust_calls_cpp(19, 23), 42);
    }
}
