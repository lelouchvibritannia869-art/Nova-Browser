//! Shared, platform-neutral browser policy primitives.

use std::ffi::{c_char, CStr, CString};
use std::ptr;
use url::Url;

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum NavigationTarget { Web(Url), Search(String) }

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum HandoffDecision { Allowed { url: Url }, Blocked(&'static str) }

fn is_search_operator_query(value: &str) -> bool {
    const OPERATORS: [&str; 9] = [
        "site:", "filetype:", "inurl:", "intitle:", "allintitle:",
        "intext:", "allintext:", "before:", "after:",
    ];
    let lower = value.to_ascii_lowercase();
    OPERATORS.iter().any(|operator| lower.starts_with(operator))
}

fn looks_like_host_port(value: &str) -> bool {
    let Some((host, remainder)) = value.split_once(':') else { return false; };
    if host.is_empty() || !(host.contains('.') || host.eq_ignore_ascii_case("localhost")) {
        return false;
    }
    let port = remainder.split(['/', '?', '#']).next().unwrap_or(remainder);
    !port.is_empty() && port.chars().all(|character| character.is_ascii_digit())
}

pub fn resolve_navigation(input: &str, _search_base: &str) -> Result<NavigationTarget, &'static str> {
    let value = input.trim();
    if value.is_empty() { return Err("empty input"); }

    // Search operators such as `site:example.com` are queries, not URL schemes.
    if is_search_operator_query(value) {
        return Ok(NavigationTarget::Search(value.to_owned()));
    }

    // `url::Url` interprets `example.com:8443/path` as a custom scheme unless
    // the HTTPS scheme is supplied explicitly.
    if looks_like_host_port(value) {
        let url = Url::parse(&format!("https://{value}")).map_err(|_| "invalid address")?;
        if url.host_str().is_none() { return Err("missing host"); }
        return Ok(NavigationTarget::Web(url));
    }

    if let Ok(url) = Url::parse(value) {
        return match url.scheme() {
            "http" | "https" => Ok(NavigationTarget::Web(url)),
            _ => Err("unsupported URL scheme"),
        };
    }
    if value.chars().any(char::is_whitespace) || !value.contains('.') {
        return Ok(NavigationTarget::Search(value.to_owned()));
    }
    let url = Url::parse(&format!("https://{value}")).map_err(|_| "invalid address")?;
    if url.host_str().is_none() { return Err("missing host"); }
    Ok(NavigationTarget::Web(url))
}

/// Only safe top-level HTTP GET navigations can be handed between engines.
pub fn validate_engine_handoff(method: &str, raw_url: &str) -> HandoffDecision {
    if !method.eq_ignore_ascii_case("GET") {
        return HandoffDecision::Blocked("only GET requests can be handed off");
    }
    let url = match Url::parse(raw_url) {
        Ok(url) => url,
        Err(_) => return HandoffDecision::Blocked("invalid URL"),
    };
    if !matches!(url.scheme(), "http" | "https") {
        return HandoffDecision::Blocked("only HTTP(S) URLs can be handed off");
    }
    if !url.username().is_empty() || url.password().is_some() {
        return HandoffDecision::Blocked("credential-bearing URLs cannot be handed off");
    }
    HandoffDecision::Allowed { url }
}

#[no_mangle]
pub extern "C" fn nova_core_version() -> *mut c_char {
    CString::new(env!("CARGO_PKG_VERSION")).unwrap().into_raw()
}

#[no_mangle]
pub unsafe extern "C" fn nova_resolve_navigation(input: *const c_char) -> *mut c_char {
    if input.is_null() { return ptr::null_mut(); }
    let value = match CStr::from_ptr(input).to_str() {
        Ok(value) => value,
        Err(_) => return ptr::null_mut(),
    };
    let output = match resolve_navigation(value, "https://www.google.com/search") {
        Ok(NavigationTarget::Web(url)) => url.to_string(),
        Ok(NavigationTarget::Search(query)) => format!("SEARCH:{query}"),
        Err(_) => return ptr::null_mut(),
    };
    CString::new(output).map(CString::into_raw).unwrap_or(ptr::null_mut())
}

#[no_mangle]
pub unsafe extern "C" fn nova_string_free(value: *mut c_char) {
    if !value.is_null() { drop(CString::from_raw(value)); }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test] fn resolves_web_addresses() {
        assert_eq!(resolve_navigation("example.com", "").unwrap(),
            NavigationTarget::Web(Url::parse("https://example.com/").unwrap()));
    }
    #[test] fn plain_terms_become_searches() {
        assert_eq!(resolve_navigation("nova browser", "").unwrap(),
            NavigationTarget::Search("nova browser".into()));
    }
    #[test] fn host_with_port_is_a_web_address() {
        assert_eq!(resolve_navigation("example.com:8443/path", "").unwrap(),
            NavigationTarget::Web(Url::parse("https://example.com:8443/path").unwrap()));
    }
    #[test] fn site_operator_is_a_search_query() {
        assert_eq!(resolve_navigation("site:example.com", "").unwrap(),
            NavigationTarget::Search("site:example.com".into()));
    }
    #[test] fn rejects_javascript_scheme() {
        assert_eq!(resolve_navigation("javascript:alert(1)", ""), Err("unsupported URL scheme"));
    }
    #[test] fn permits_get_handoff() {
        assert!(matches!(validate_engine_handoff("GET", "https://example.com"), HandoffDecision::Allowed { .. }));
    }
    #[test] fn blocks_post_handoff() {
        assert_eq!(validate_engine_handoff("POST", "https://example.com"),
            HandoffDecision::Blocked("only GET requests can be handed off"));
    }
    #[test] fn blocks_credential_urls() {
        assert_eq!(validate_engine_handoff("GET", "https://user:pass@example.com"),
            HandoffDecision::Blocked("credential-bearing URLs cannot be handed off"));
    }

    #[test]
    fn shared_navigation_fixtures_match_rust_reference() {
        const FIXTURES: &str = include_str!("../../../native/tests/fixtures/navigation.tsv");
        let mut count = 0;
        for line in FIXTURES.lines().filter(|line| !line.is_empty() && !line.starts_with('#')) {
            let (input, expected) = line.split_once('\\t').expect("navigation fixture must have two columns");
            let actual = match resolve_navigation(input, "https://www.google.com/search") {
                Ok(NavigationTarget::Web(url)) => url.to_string(),
                Ok(NavigationTarget::Search(query)) => format!("SEARCH:{query}"),
                Err(_) => "ERR".to_owned(),
            };
            assert_eq!(actual, expected, "navigation fixture input: {input:?}");
            count += 1;
        }
        assert!(count >= 20, "shared navigation fixture set unexpectedly shrank");
    }

    #[test]
    fn shared_handoff_fixtures_match_rust_reference() {
        const FIXTURES: &str = include_str!("../../../native/tests/fixtures/handoff.tsv");
        let mut count = 0;
        for line in FIXTURES.lines().filter(|line| !line.is_empty() && !line.starts_with('#')) {
            let mut columns = line.splitn(3, '\\t');
            let method = columns.next().expect("method column");
            let input = columns.next().expect("URL column");
            let expected = columns.next().expect("expected-result column");
            let actual = match validate_engine_handoff(method, input) {
                HandoffDecision::Allowed { url } => url.to_string(),
                HandoffDecision::Blocked(reason) => reason.to_owned(),
            };
            assert_eq!(actual, expected, "handoff fixture method={method:?} URL={input:?}");
            count += 1;
        }
        assert!(count >= 7, "shared handoff fixture set unexpectedly shrank");
    }
}
