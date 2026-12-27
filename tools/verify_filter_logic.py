#!/usr/bin/env python3
"""Mirror verification harness for the Rust filter engine.

WHY THIS EXISTS: some development sandboxes have no Rust toolchain or
Android SDK, so `cargo test` / Gradle cannot run there. This script is a
line-by-line Python port of the *algorithm* in rust-core/src/{rule,engine,
url_utils}.rs plus the same test vectors, so the matching logic can be
executed and checked anywhere Python 3.11+ runs.

WHAT THIS IS NOT: it is not the shipped engine, and passing it does NOT
mean `cargo test` passes. The authoritative checks are:
  - cd rust-core && cargo test
  - ./gradlew testDebugUnitTest
CI runs both. See docs/TESTING.md.

Exit code 0 iff every check passes.
"""

import sys

# --------------------------------------------------------------------------
# Port of url_utils.rs
# --------------------------------------------------------------------------

MULTI_PART_SUFFIXES = {
    "co.uk", "org.uk", "ac.uk", "gov.uk", "com.au", "net.au", "org.au", "co.nz",
    "com.br", "com.cn", "com.tw", "com.hk", "com.sg", "co.jp", "co.kr", "com.mx",
    "co.in", "com.ar", "com.tr", "co.za", "com.pl", "com.es",
}


def host_range(url):
    chars = list(url)
    start = 0
    idx = "".join(chars).find("://")
    if idx >= 0:
        start = idx + 3
    elif len(chars) >= 2 and chars[0] == "/" and chars[1] == "/":
        start = 2
    else:
        return None  # no authority marker: "about:blank", "data:...", etc. have no host
    end = len(chars)
    for i in range(start, len(chars)):
        if chars[i] in "/?#":
            end = i
            break
    if end <= start:
        return None
    host_start = start
    at = None
    for i in range(start, end):
        if chars[i] == "@":
            at = i
    if at is not None:
        host_start = at + 1
    if host_start >= end:
        return None
    if chars[host_start] == "[":
        for i in range(host_start, end):
            if chars[i] == "]":
                return (host_start + 1, i) if i > host_start + 1 else None
        return None
    host_end = end
    for i in range(host_start, end):
        if chars[i] == ":":
            host_end = i
            break
    if host_end <= host_start:
        return None
    return (host_start, host_end)


def host_of(url):
    r = host_range(url)
    if r is None:
        return None
    s, e = r
    host = "".join(url[s:e]).lower().rstrip(".")
    return host or None


def is_ipv4(host):
    parts = host.split(".")
    return len(parts) == 4 and all(p.isdigit() and 0 <= int(p) <= 255 for p in parts)


def registrable_domain(host):
    host = host.rstrip(".").lower()
    if not host or is_ipv4(host) or ":" in host:
        return host
    labels = [l for l in host.split(".") if l]
    if len(labels) <= 2:
        return host
    last_two = ".".join(labels[-2:])
    if last_two in MULTI_PART_SUFFIXES:
        return ".".join(labels[-3:])
    return ".".join(labels[-2:])


def is_third_party(url, source_url):
    target = host_of(url)
    source = host_of(source_url or "")
    if target is None or source is None:
        return False
    if target == source:
        return False
    return registrable_domain(target) != registrable_domain(source)


# --------------------------------------------------------------------------
# Port of rule.rs matcher
# --------------------------------------------------------------------------

def is_separator(c):
    return not (c.isalnum() and c.isascii() or c in "_%-.")


def match_at(tokens, text, start, require_end):
    ti, si, star = 0, start, None
    while si < len(text):
        if ti < len(tokens):
            tok = tokens[ti]
            if tok == "*":
                star = (ti, si)
                ti += 1
                continue
            if tok == "^":
                if is_separator(text[si]):
                    ti += 1
                    si += 1
                    continue
            elif tok == text[si]:
                ti += 1
                si += 1
                continue
        elif not require_end:
            return True
        if star is not None:
            sti, ssi = star
            ti, si = sti + 1, ssi + 1
            star = (sti, ssi + 1)
        else:
            return False
    while ti < len(tokens):
        if tokens[ti] in ("*", "^"):
            ti += 1
        else:
            return False
    return True


def pattern_matches(pattern, url, match_case=False):
    if match_case:
        p = list(pattern)
        # lowercase pattern host segment
        text = "".join(p)
        start = 2 if text.startswith("||") else (text.find("://") + 3 if "://" in text else text.find("|") + 1 if "|" in text else 0)
        for i in range(start, len(p)):
            if p[i] in "/^*|":
                break
            p[i] = p[i].lower()
        u = list(url)
        r = host_range(url)
        if r:
            s, e = r
            for i in range(s, min(e, len(u))):
                u[i] = u[i].lower()
        pattern_chars, url_chars = p, u
    else:
        pattern_chars, url_chars = list(pattern.lower()), list(url.lower())

    body_start, left = 0, "none"
    if pattern_chars[:2] == ["|", "|"]:
        body_start, left = 2, "host"
    elif pattern_chars[:1] == ["|"]:
        body_start, left = 1, "start"
    body_end = len(pattern_chars)
    require_end = body_end > body_start and pattern_chars[body_end - 1] == "|"
    if require_end:
        body_end -= 1
    tokens = ["*" if c == "*" else "^" if c == "^" else c for c in pattern_chars[body_start:body_end]]

    if left == "start":
        candidates = [0]
    elif left == "host":
        candidates = []
        r = host_range(url)
        if r:
            hs, he = r
            candidates.append(hs)
            for i in range(hs, min(he, len(url_chars))):
                if url_chars[i] == ".":
                    candidates.append(i + 1)
    else:
        candidates = list(range(len(url_chars) + 1))
    return any(match_at(tokens, url_chars, s, require_end) for s in candidates)


# --------------------------------------------------------------------------
# Minimal engine port (used only for the vectors below)
# --------------------------------------------------------------------------

TYPE_NAMES = {0: "document", 1: "stylesheet", 2: "image", 3: "media", 4: "font",
              5: "script", 6: "object", 7: "xmlhttprequest", 8: "ping",
              9: "websocket", 10: "subdocument", 11: "other"}


class Rule:
    def __init__(self, pattern, is_exception, options):
        self.pattern, self.is_exception, self.options = pattern, is_exception, options

    def matches(self, url, source, rtype):
        o = self.options
        if o.get("pos_types") and rtype not in o["pos_types"]:
            return False
        if rtype in o.get("neg_types", []):
            return False
        if "third_party" in o and is_third_party(url, source) != o["third_party"]:
            return False
        if o.get("domains"):
            sh = host_of(source) or ""
            has_pos, pos_match = False, False
            for neg, dom in o["domains"]:
                hit = bool(sh) and (sh == dom or sh.endswith("." + dom))
                if neg:
                    if hit:
                        return False
                else:
                    has_pos = True
                    pos_match = pos_match or hit
            if has_pos and not pos_match:
                return False
        return pattern_matches(self.pattern, url, o.get("match_case", False))


def parse_rule(line):
    is_exc = line.startswith("@@")
    rest = line[2:] if is_exc else line
    if "$" in rest:
        pattern, opt_str = rest.split("$", 1)
    else:
        pattern, opt_str = rest, ""
    o = {"pos_types": [], "neg_types": [], "domains": []}
    for tok in opt_str.split(",") if opt_str else []:
        tok = tok.strip().lower()
        if not tok:
            continue
        if tok == "match-case":
            o["match_case"] = True
        elif tok == "third-party":
            o["third_party"] = True
        elif tok == "~third-party":
            o["third_party"] = False
        elif tok.startswith("domain="):
            for v in tok[7:].split("|"):
                if v.startswith("~"):
                    o["domains"].append((True, v[1:]))
                else:
                    o["domains"].append((False, v))
        else:
            neg = tok.startswith("~")
            name = tok[1:] if neg else tok
            if name in TYPE_NAMES.values():
                (o["neg_types"] if neg else o["pos_types"]).append(name)
            else:
                return None  # unsupported (mirrors Rust exclusion)
    return Rule(pattern, is_exc, o)


class Engine:
    def __init__(self, text):
        self.rules = [r for r in (parse_rule(l.strip()) for l in text.splitlines()
                                  if l.strip() and not l.startswith(("!", "#", "[")) and "##" not in l) if r]

    def check(self, url, source, rtype):
        for r in self.rules:
            if r.is_exception and r.matches(url, source, rtype):
                return "exception"
        for r in self.rules:
            if not r.is_exception and r.matches(url, source, rtype):
                return "block"
        return "allow"


# --------------------------------------------------------------------------
# Test vectors (kept in sync with rust-core tests)
# --------------------------------------------------------------------------

PASS = FAIL = 0
FAILURES = []


def check(label, actual, expected):
    global PASS, FAIL
    if actual == expected:
        PASS += 1
    else:
        FAIL += 1
        FAILURES.append(f"{label}: expected {expected!r}, got {actual!r}")


def m(pat, url):
    return pattern_matches(pat, url)


def main():
    # url_utils vectors
    check("host basic", host_of("https://Example.COM:8443/a?b=c"), "example.com")
    check("host userinfo", host_of("https://user:pass@sub.example.com/"), "sub.example.com")
    check("host ipv6", host_of("https://[2001:db8::1]:443/x"), "2001:db8::1")
    check("host prot-relative", host_of("//cdn.example.net/lib.js"), "cdn.example.net")
    check("host none", host_of("about:blank"), None)
    check("registrable uk", registrable_domain("a.b.example.co.uk"), "example.co.uk")
    check("registrable au", registrable_domain("deep.a.b.example.com.au"), "example.com.au")
    check("third-party ads", is_third_party("https://ads.tracker.com/x.js", "https://news.site/a"), True)
    check("first-party cdn", is_third_party("https://cdn.news.site/lib.js", "https://www.news.site/"), False)
    check("no source first-party", is_third_party("https://news.site/lib.js", ""), False)

    # matcher vectors
    check("domain anchor sub", m("||ads.example.com^", "https://sub.ads.example.com/x.js"), True)
    check("domain anchor end", m("||ads.example.com^", "https://ads.example.com"), True)
    check("domain anchor port", m("||ads.example.com^", "https://ads.example.com:8443/x"), True)
    check("domain anchor query trap", m("||ads.example.com^", "https://example.com/?u=ads.example.com"), False)
    check("domain anchor suffix trap", m("||ads.example.com^", "https://ads.example.com.evil.com/x"), False)
    check("domain anchor prefix trap", m("||ads.example.com^", "https://notads.example.com/x"), False)
    check("wildcard gif", m("banner*.gif", "http://x.com/a/banner123.gif"), True)
    check("wildcard png miss", m("banner*.gif", "http://x.com/banner.png"), False)
    check("left anchor ok", m("|http://example.com/", "http://example.com/page"), True)
    check("left anchor scheme", m("|http://example.com/", "https://example.com/page"), False)
    check("right anchor ok", m("example.com/|", "http://example.com/"), True)
    check("right anchor miss", m("example.com/|", "http://example.com/page"), False)
    check("separator slash", m("example.com^", "http://example.com/"), True)
    check("separator dot no", m("adserv^", "http://x.com/adserv.html"), False)
    check("separator underscore no", m("adserv^", "http://x.com/adserv_2.js"), False)
    check("separator dash no", m("adserv^", "http://x.com/adserv-2.js"), False)
    check("star edges", m("a*c*e", "https://x.com/abcde"), True)
    check("star miss", m("a*c*e", "https://x.com/abd"), False)
    check("match-case miss", pattern_matches("/Ads.js", "https://x.com/ads.js", True), False)
    check("match-case host ci", pattern_matches("||ADS.EXAMPLE.COM^", "https://ads.example.com/x", True), True)
    check("ci default", m("/Ads.js", "https://x.com/ads.js"), True)

    # engine vectors
    e = Engine("||ads.example.com^\n@@||ads.example.com^$document\n")
    check("block script", e.check("https://ads.example.com/b.js", "https://news.site/", "script"), "block")
    check("exception document", e.check("https://ads.example.com/", "https://news.site/", "document"), "exception")

    e = Engine("||tracker.example.com^$third-party\n")
    check("3p block", e.check("https://tracker.example.com/p.js", "https://other.site/", "script"), "block")
    check("1p allow", e.check("https://tracker.example.com/p.js", "https://sub.tracker.example.com/", "script"), "allow")

    e = Engine("||ads.example.com^$domain=news.example|~sports.example\n")
    u = "https://ads.example.com/b.js"
    check("domain hit", e.check(u, "https://news.example/story", "script"), "block")
    check("domain sub hit", e.check(u, "https://m.news.example/story", "script"), "block")
    check("domain negated", e.check(u, "https://sports.example/", "script"), "allow")
    check("domain no match", e.check(u, "https://elsewhere.example/", "script"), "allow")
    check("domain no source", e.check(u, "", "script"), "allow")

    e = Engine("||ads.example.com^$script\n||img.example.com^$image\n")
    check("type script block", e.check("https://ads.example.com/a.js", "https://n.site/", "script"), "block")
    check("type script vs image", e.check("https://ads.example.com/a.js", "https://n.site/", "image"), "allow")
    check("type image block", e.check("https://img.example.com/a.png", "https://n.site/", "image"), "block")

    e = Engine("||x.example.com^$~script\n||y.example.com^$~third-party\n")
    check("neg type block img", e.check("https://x.example.com/a.png", "https://site.example/", "image"), "block")
    check("neg type allow js", e.check("https://x.example.com/a.js", "https://site.example/", "script"), "allow")
    check("neg 3p 1p block", e.check("https://y.example.com/a.js", "https://a.y.example.com/", "script"), "block")
    check("neg 3p 3p allow", e.check("https://y.example.com/a.js", "https://other.example/", "script"), "allow")

    snippet = (
        "||doubleclick.net^\n"
        "||ads.example.com^$script\n"
        "@@||ads.example.com^$script,domain=video.example.com\n"
        "/tracker.js$third-party\n"
        "||beacon.example.org^$ping\n"
        "example.com##.sponsored\n"
    )
    e = Engine(snippet)
    check("snippet dc", e.check("https://doubleclick.net/ad.js", "https://news.example/", "script"), "block")
    check("snippet exc", e.check("https://ads.example.com/player.js", "https://video.example.com/watch", "script"), "exception")
    check("snippet ping vs script", e.check("https://beacon.example.org/p.gif", "https://news.example/", "script"), "allow")
    check("snippet ping block", e.check("https://beacon.example.org/p.gif", "https://news.example/", "ping"), "block")

    print(f"verify_filter_logic: {PASS} passed, {FAIL} failed")
    for f in FAILURES:
        print("  FAIL:", f)
    return 1 if FAIL else 0


if __name__ == "__main__":
    sys.exit(main())
