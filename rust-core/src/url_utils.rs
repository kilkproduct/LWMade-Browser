//! URL helpers shared by the matcher.
//!
//! `registrable_domain` is intentionally small: it understands the common
//! multi-part public suffixes (e.g. `co.uk`) but is **not** a full Public
//! Suffix List implementation. That is acceptable for third-party detection
//! in milestone 1 and is documented as a known limitation (see docs/PRIVACY.md).
//! The Kotlin side (`UrlUtils.kt`) mirrors this exact behaviour and test
//! vectors so both implementations agree.

/// Multi-part public suffixes we recognise (`registrable = suffix + 1 label`).
const MULTI_PART_SUFFIXES: &[&str] = &[
    "co.uk", "org.uk", "ac.uk", "gov.uk", "com.au", "net.au", "org.au", "co.nz",
    "com.br", "com.cn", "com.tw", "com.hk", "com.sg", "co.jp", "co.kr", "com.mx",
    "co.in", "com.ar", "com.tr", "co.za", "com.pl", "com.es",
];

/// Character-index range `[start, end)` of the host inside `url`, if any.
pub fn host_range(url: &str) -> Option<(usize, usize)> {
    let chars: Vec<char> = url.chars().collect();
    let mut start = 0usize;

    // Strip scheme: "scheme://" or protocol-relative "//".
    // Without an authority marker there is no host ("about:blank", "data:…"),
    // even though a ':' is present.
    if let Some(pos) = find_subslice(&chars, &[':', '/', '/']) {
        start = pos + 3;
    } else if chars.len() >= 2 && chars[0] == '/' && chars[1] == '/' {
        start = 2;
    } else {
        return None;
    }

    // Authority ends at the first '/', '?' or '#'.
    let mut end = chars.len();
    for i in start..chars.len() {
        if matches!(chars[i], '/' | '?' | '#') {
            end = i;
            break;
        }
    }
    if end <= start {
        return None;
    }

    // Strip userinfo ("user:pass@host").
    let mut host_start = start;
    let mut at: Option<usize> = None;
    for i in start..end {
        if chars[i] == '@' {
            at = Some(i);
        }
    }
    if let Some(i) = at {
        host_start = i + 1;
    }
    if host_start >= end {
        return None;
    }

    // IPv6 literal: "[::1]:8080" -> host is "::1".
    if chars[host_start] == '[' {
        let mut close = None;
        for i in host_start..end {
            if chars[i] == ']' {
                close = Some(i);
                break;
            }
        }
        return close.filter(|&c| c > host_start + 1).map(|c| (host_start + 1, c));
    }

    // Strip port.
    let mut host_end = end;
    for i in host_start..end {
        if chars[i] == ':' {
            host_end = i;
            break;
        }
    }
    if host_end <= host_start {
        None
    } else {
        Some((host_start, host_end))
    }
}

fn find_subslice(haystack: &[char], needle: &[char]) -> Option<usize> {
    if needle.is_empty() || haystack.len() < needle.len() {
        return None;
    }
    haystack.windows(needle.len()).position(|w| w == needle)
}

/// Lower-cased host of `url`, trailing dot stripped. `None` if there is no host.
pub fn host_of(url: &str) -> Option<String> {
    let (s, e) = host_range(url)?;
    let host: String = url.chars().skip(s).take(e - s).collect::<String>().to_lowercase();
    let trimmed = host.trim_end_matches('.');
    if trimmed.is_empty() {
        None
    } else {
        Some(trimmed.to_string())
    }
}

/// Scheme of `url` (lower-cased), or empty string if absent.
pub fn scheme_of(url: &str) -> String {
    let chars: Vec<char> = url.chars().collect();
    for i in 0..chars.len() {
        if chars[i] == ':' {
            return chars[..i].iter().collect::<String>().to_lowercase();
        }
        if matches!(chars[i], '/' | '?' | '#') {
            break;
        }
    }
    String::new()
}

fn is_ipv4(host: &str) -> bool {
    let parts: Vec<&str> = host.split('.').collect();
    parts.len() == 4
        && parts
            .iter()
            .all(|p| !p.is_empty() && p.chars().all(|c| c.is_ascii_digit()) && p.parse::<u32>().map_or(false, |v| v <= 255))
}

/// Registrable domain ("eTLD+1") under the simplified suffix rules above.
pub fn registrable_domain(host: &str) -> String {
    let host = host.trim_end_matches('.').to_lowercase();
    if host.is_empty() || is_ipv4(&host) || host.contains(':') {
        return host;
    }
    let labels: Vec<&str> = host.split('.').filter(|l| !l.is_empty()).collect();
    if labels.len() <= 2 {
        return host;
    }
    let last_two = format!("{}.{}", labels[labels.len() - 2], labels[labels.len() - 1]);
    if MULTI_PART_SUFFIXES.contains(&last_two.as_str()) {
        labels[labels.len() - 3..].join(".")
    } else {
        labels[labels.len() - 2..].join(".")
    }
}

/// True when `url` is third-party relative to the page (`source_url`).
/// Requests with no source (typed navigations, browser-initiated) are first-party.
pub fn is_third_party(url: &str, source_url: &str) -> bool {
    let target = match host_of(url) {
        Some(h) => h,
        None => return false,
    };
    let source = match host_of(source_url) {
        Some(h) => h,
        None => return false,
    };
    if target == source {
        return false;
    }
    registrable_domain(&target) != registrable_domain(&source)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn host_extraction() {
        assert_eq!(host_of("https://Example.COM:8443/a?b=c").as_deref(), Some("example.com"));
        assert_eq!(host_of("https://user:pass@sub.example.com/").as_deref(), Some("sub.example.com"));
        assert_eq!(host_of("https://[2001:db8::1]:443/x").as_deref(), Some("2001:db8::1"));
        assert_eq!(host_of("//cdn.example.net/lib.js").as_deref(), Some("cdn.example.net"));
        assert_eq!(host_of("about:blank"), None);
        assert_eq!(host_of(""), None);
        assert_eq!(host_of("https://example.com./x").as_deref(), Some("example.com"));
    }

    #[test]
    fn registrable_domains() {
        assert_eq!(registrable_domain("www.example.com"), "example.com");
        assert_eq!(registrable_domain("a.b.example.co.uk"), "example.co.uk");
        assert_eq!(registrable_domain("example.com"), "example.com");
        assert_eq!(registrable_domain("localhost"), "localhost");
        assert_eq!(registrable_domain("192.168.0.1"), "192.168.0.1");
        assert_eq!(registrable_domain("deep.a.b.example.com.au"), "example.com.au");
    }

    #[test]
    fn third_party_detection() {
        assert!(is_third_party("https://ads.tracker.com/x.js", "https://news.site/article"));
        assert!(!is_third_party("https://cdn.news.site/lib.js", "https://www.news.site/"));
        assert!(!is_third_party("https://news.site/lib.js", ""));
        assert!(!is_third_party("https://news.site/lib.js", "about:blank"));
        assert!(!is_third_party("https://a.example.co.uk/x", "https://b.example.co.uk/"));
        assert!(is_third_party("https://a.other.co.uk/x", "https://b.example.co.uk/"));
    }

    #[test]
    fn schemes() {
        assert_eq!(scheme_of("HTTPS://example.com"), "https");
        assert_eq!(scheme_of("/relative/path"), "");
    }
}
