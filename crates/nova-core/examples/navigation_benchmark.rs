use nova_core::{resolve_navigation, NavigationTarget};
use std::hint::black_box;
use std::time::Instant;

fn main() {
    let inputs = [
        "https://example.com/path?q=1", "example.com:8443/path", "site:example.com",
        "Nova Browser", "bücher.de", "http://127.0.0.1:8080", "javascript:alert(1)",
    ];
    const ITERATIONS: usize = 20_000;
    println!("Rust reference resolver; iterations per input={ITERATIONS}");
    for input in inputs {
        let start = Instant::now();
        for _ in 0..ITERATIONS {
            let output = match resolve_navigation(input, "") {
                Ok(NavigationTarget::Web(url)) => url.to_string(),
                Ok(NavigationTarget::Search(query)) => format!("SEARCH:{query}"),
                Err(_) => String::from("ERR"),
            };
            black_box(output);
        }
        println!("{input} ns/op={}", start.elapsed().as_nanos() / ITERATIONS as u128);
    }
}
