use nova_core::{resolve_navigation, validate_engine_handoff, HandoffDecision, NavigationTarget};

const NAVIGATION_VECTORS: &str = include_str!("../../../native/tests/fixtures/navigation.tsv");
const HANDOFF_VECTORS: &str = include_str!("../../../native/tests/fixtures/handoff.tsv");

#[test]
fn navigation_matches_shared_native_vectors() {
    for line in NAVIGATION_VECTORS.lines().filter(|line| !line.is_empty()) {
        let (input, expected) = line.split_once('\t').expect("navigation vector must have two columns");
        let actual = match resolve_navigation(input, "") {
            Ok(NavigationTarget::Web(url)) => url.to_string(),
            Ok(NavigationTarget::Search(query)) => format!("SEARCH:{query}"),
            Err(_) => "ERR".to_owned(),
        };
        assert_eq!(actual, expected, "navigation input: {input:?}");
    }
}

#[test]
fn engine_handoff_matches_shared_native_vectors() {
    for line in HANDOFF_VECTORS.lines().filter(|line| !line.is_empty()) {
        let mut columns = line.splitn(3, '\t');
        let method = columns.next().expect("method");
        let raw_url = columns.next().expect("URL");
        let expected = columns.next().expect("expected decision");
        let actual = match validate_engine_handoff(method, raw_url) {
            HandoffDecision::Allowed { url } => url.to_string(),
            HandoffDecision::Blocked(reason) => reason.to_owned(),
        };
        assert_eq!(actual, expected, "handoff input: {method} {raw_url}");
    }
}
