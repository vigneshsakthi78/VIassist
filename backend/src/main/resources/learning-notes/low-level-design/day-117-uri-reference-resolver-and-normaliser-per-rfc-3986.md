# Day 117: Design a URI Reference Resolver and Normaliser per RFC 3986 (a page at `http://a/b/c/d;p?q` has links like `../g`, `?y`, `//g` and `#s`; the browser, a crawler or an HTTP client must turn each one into a full address. The rules are short: split the link into **five parts** (scheme, authority, path, query, fragment), take from the base the parts the link **doesn't** have, **merge** a relative path onto the base's folder, then remove `.` and `..` with one small loop. A second job is **normalising**: deciding that `HTTP://Example.com:80/%7euser` and `http://example.com/~user` are the same address)

**Goal:**
- Design the small library every crawler, link checker, redirect follower, HTML sanitiser and API gateway needs:
  - **A parser** that splits any text into the five components and keeps **undefined** (no `?` at all) apart from **empty** (a `?` with nothing after it), so it can put the text back together exactly.
  - **A resolver** that follows RFC 3986 section 5.2 exactly: the transform (5.2.2), the merge (5.2.3), `remove_dot_segments` (5.2.4) and recomposition (5.3).
  - **A normaliser** for comparing addresses: lower-case scheme and host, upper-case `%xx`, decode `%xx` only for "unreserved" characters, remove dot segments, drop a default port, and an empty path becomes `/` for http(s).
- Get the corners right: `?y` keeps the base path but not its query, an empty link keeps everything but the fragment, `..` can never climb above the root, `g;x=1/../y` loses `g;x=1`, `..g` and `g..` are ordinary names, a scheme in the link wins, and `%2F` is **not** the same as `/`.
- Know what interviewers probe: why string concatenation of URLs is wrong, why `java.net.URI` gives different answers (it follows the older RFC 2396), what "same URL" means for a crawler's seen-set, and how to test a parser against a standard.
- Ready for: "Resolve relative links in a crawler", "Deduplicate URLs", "Write `urljoin`", "LeetCode 71 Simplify Path, but for URLs", "Why does my redirect go to the wrong page?".

**Run:** `javac UriLab.java && java UriLab` on JDK 21 (about 2 s: parsing and dot-removal corners, the RFC's 42 examples, 30,000 random pairs, 30,000 random texts, 3,000 normalisation classes, java.net.URI on 30,000 more pairs, then 13 planted bugs each re-run on everything). The timed part uses the lab's classes: `javac UriLab.java UriTimed.java && java UriTimed`.

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- **The rules come from the RFC itself:** RFC 3986's text was fetched from rfc-editor.org on 8 Dec 2026, and the 42 examples of section 5.4 (base `http://a/b/c/d;p?q`) were cut out of it by a script, not typed by hand. What I say about browsers, the WHATWG URL standard, Spring, crawlers and other libraries is **from memory**, not checked on the box.
- `UriLab` printed the same output on 6 runs (md5 `1bceaac6`), and the pasted output is a 7th.
- **Checks inside the lab:**
  - **The RFC's 42 examples:** all must match.
  - **Two resolvers written differently:** the first parses by hand and removes dots with the RFC's two-buffer loop; the second parses with the RFC's Appendix B regular expression, removes dots with a stack of segments, and takes the cases in a different order. On 30,000 random (base, link) pairs built from tricky pieces (`.`, `..`, `.g`, `g..`, `%2e`, `;x`, empty segments, empty `?` and `#`, bases with no authority or an empty one), they must agree, and no result may still contain a `.` or `..` segment.
  - **Round trips:** 30,000 random texts from `a B : / ? # . @ % 2 e ; =`: parse then recompose must give the text back, and the hand parser must agree with the regex.
  - **Normalisation classes:** 3,000 random addresses in normal form; for each, several **equivalent spellings** (upper-case scheme or host, extra `%xx` for plain letters, lower-case hex, a default or empty port, an empty path, a `/./zz/..` detour) must normalise back to it, and **look-alikes that are different** (one letter's case changed in the path, `%2F` turned into `/`, another port) must not.
  - **13 planted bugs** must each make something fail.
- **Checked by a separate program:** `java UriLab FILE` dumps every random pair with my answer, every random text with its five parts, and every spelling with its normal form. `xcheck.py` (Python 3.13.5) checks them with code written from the RFC, not from the Java: its own port of the 5.2 pseudocode (with a list of segments for the dots), Python's `re` with the Appendix B expression, and its own normaliser. On the plain http(s) pairs it also asks Python's `urllib.parse.urljoin`.
- **What I changed after a run, disclosed:**
  - An earlier session wrote `UriLab` and a first `xcheck.py` that compared only with `urljoin`. Because `urljoin` doesn't follow RFC 3986 in six situations, that check could compare only **7,035 of the 30,000** pairs (0 differed); 13,692 were skipped (another scheme, or a link with its own scheme) and the rest were counted apart: `urljoin` differed on 738 of 1,553 links with their own `//authority`, 260 of 1,924 empty links, 1,061 of 1,347 bases like `http:a/b`, 274 of 926 bases like `file:///`, 2,599 of 3,058 with an empty `?` or `#`, and 344 of 465 with an empty segment `a//b`. That's too weak, so today I wrote the Python RFC port above, which checks **all** pairs, and added the parse and normalise lines to the dump. Adding dump lines didn't change the printed output (same md5).
  - To make sure `xcheck.py` can disagree, I fed it dumps made with planted bugs: `PARTIAL_DOT_SEGMENTS` 3,904 pairs differ, `MERGE_EMPTY_BASE_NO_SLASH` 1,952, `FRAGMENT_FROM_BASE` 2,982, `EMPTY_QUERY_LOST` 3,625 pairs and 1,554 parses, `NORM_LOWERCASES_PATH` 5,991 of 21,716 spellings. The four resolver and parse counts equal what the lab itself reports for those bugs; the normaliser count is a different measure (every spelling whose normal form changed, while the lab counts look-alikes that became equal: 2,256).
  - **Honest weak spots, not fixed:**
    - `MERGE_EMPTY_BASE_NO_SLASH` isn't in the RFC's examples (the base there has a path); only the second resolver catches it.
    - `ABSOLUTE_REF_NOT_CLEANED` too: the only example with a scheme is `g:h`, which has no dots.
    - My resolver is **slower** than `java.net.URI` (section 10), because my dot loop copies its buffer into a new `String` each turn. I kept it, because it reads exactly like the RFC; section 10 says how to make it fast.

**What you'll be able to do after this:**
- Split any URI into five parts from memory, keeping "undefined" apart from "empty".
- Resolve any relative link exactly as RFC 3986 says, including the 42 examples, and explain `remove_dot_segments` rule by rule.
- Decide when two URLs are "the same" for a cache or a crawler, and which normalisations are safe.

---

## 1. Words you need today
- **URI (Uniform Resource Identifier):** a text that names a resource, like `https://shop.in/cart?id=7#top` or `urn:isbn:0451450523`. A **URL** is a URI that also says how to reach it (most URIs you meet).
- **RFC 3986:** the 2005 standard that defines URI syntax and how relative links are resolved. It replaced **RFC 2396** (1998), which `java.net.URI` still follows.
- **The five components:** `scheme://authority/path?query#fragment`.
  - **Scheme:** `http`, `https`, `file`, `mailto`, `urn`. Letters before the first `:` (and before any `/ ? #`).
  - **Authority:** after `//`: optional `userinfo@`, a **host**, optional `:port`.
  - **Path:** segments separated by `/`. It's always there, maybe empty.
  - **Query:** after `?`, up to `#`.
  - **Fragment:** after `#`; a place inside the page. It is never sent to the server.
- **Undefined vs empty:** `g` has no query (**undefined**, `null` in the code); `g?` has an **empty** query (`""`). They are different URIs, and a round trip must keep the difference.
- **URI reference:** either a full URI or a **relative reference** (a link without a scheme, like `../g` or `?y`).
- **Base URI:** the address the relative link is read against, usually the page's own address.
- **Resolve:** turn (base, reference) into a full **target URI**.
- **Segment:** one piece of the path between slashes. **Dot segments** are exactly `.` (this folder) and `..` (the parent folder); `.g` and `g..` are normal names.
- **Merge:** glue a relative path onto the base path with the base's **last segment cut off** (`/b/c/d;p` + `g` → `/b/c/g`).
- **Percent-encoding:** writing a byte as `%` and two hex digits (`%20` is a space, `%2F` is `/`).
- **Unreserved characters:** letters, digits, `-` `.` `_` `~`. They never need encoding, so `%7E` and `~` are the same. **Reserved** characters (`/ ? # [ ] @ : ! $ & ' ( ) * + , ; =`) have meanings; `%2F` and `/` are **different**.
- **Normalisation:** rewriting a URI into one standard spelling, so equal URIs compare equal as strings.
- **Default port:** 80 for http, 443 for https; `http://a:80/` is `http://a/`.
- **Idempotent:** doing it twice gives the same as once: `normalize(normalize(x)) == normalize(x)`.

## 2. Requirements
**Functional:**
- `parse(text)` → five components, with `null` for undefined; recomposing gives the text back for **any** input.
- `resolve(base, ref)` → the target, exactly per RFC 3986 5.2 (strict: a scheme in the reference always wins).
- `normalize(uri)` → one spelling per equivalent class (6.2.2 syntax-based and the 6.2.3 scheme rules for http and https).

**Non-functional:**
- **Exact to the standard:** the 42 examples of section 5.4 are the test of record.
- **Total:** never throw on odd input; every string is some URI reference by Appendix B's regex.
- **Fast enough for a crawler:** a few hundred nanoseconds a link (measured in section 10).

**Out of scope:** checking that a host is valid, IPv6 zones, international names (IDNA, punycode), turning non-ASCII text into `%xx` (that's IRI handling), query-parameter sorting, and the browser's WHATWG URL rules (which, from memory, also treat `\` as `/` in http URLs and strip tabs and newlines).

## 3. Entities and responsibilities
| Class / method | Job |
|---|---|
| `Ref` (record) | the five components; `str()` recomposes them (5.3) |
| `parse` | one pass by hand: scheme up to the first `:` if no `/ ? #` comes before it, then `//authority`, path, `?query`, `#fragment` |
| `parseRegex` | the same with the Appendix B regex (only for checking and timing) |
| `removeDots` | the RFC's loop on two buffers, rules A to E (5.2.4) |
| `removeDotsStack` | the same with a stack of segments (for the second resolver) |
| `merge` | 5.2.3: `"/" + ref` if the base has an authority and an empty path; else the base path up to its last `/`, then the ref |
| `resolve` | 5.2.2, the transform |
| `resolve2` | a second resolver written differently, only for checking |
| `normalize` / `pct` | 6.2.2 and 6.2.3 |

## 4. The flow
1. Parse base and reference into five parts each.
2. **Reference has a scheme?** Take all its parts; remove dots from its path. Done.
3. **Else, has an authority (`//g`)?** Take its authority, path (dots removed) and query; the scheme comes from the base.
4. **Else, path empty?** Keep the base path; the query is the reference's if it has one (even empty), else the base's.
5. **Else, path starts with `/`?** Remove its dots. **Otherwise** merge it with the base path, then remove dots. The query is the reference's (maybe undefined). Authority and scheme come from the base.
6. The fragment **always** comes from the reference (undefined if it has none).
7. Recompose: `scheme ":"`, `"//" authority` if defined, path, `"?" query` if defined, `"#" fragment` if defined.

## 5. APIs
```java
Ref r = parse("http://a/b/c/d;p?q");          // Ref[scheme=http, authority=a, path=/b/c/d;p, query=q, fragment=null]
String t = resolve("http://a/b/c/d;p?q", "../g");   // http://a/g
String n = normalize("HTTP://www.EXAMPLE.com:80");  // http://www.example.com/
String p = removeDots("/a/b/c/./../../g");          // /a/g
```

## 6. The key design decisions
- **Parse into parts, never glue strings.** `base + "/" + link` breaks on every case that isn't a plain name: `?y`, `#s`, `//g`, `/g`, `../g`, and a base that ends in a file (`d;p`) rather than a folder.
- **`null` for undefined, `""` for empty.** `g?` and `g` differ; `?#` has an empty query and an empty fragment. The `EMPTY_QUERY_LOST` bug turned `?` into "no query" and broke 1,554 round trips.
- **The transform table (5.2.2):**

| The reference has | Scheme | Authority | Path | Query |
|---|---|---|---|---|
| a scheme | ref's | ref's | ref's, dots removed | ref's |
| no scheme, an authority `//…` | base's | ref's | ref's, dots removed | ref's |
| no scheme or authority, empty path | base's | base's | **base's, unchanged** | ref's if defined, else **base's** |
| ... a path starting with `/` | base's | base's | ref's, dots removed | ref's |
| ... any other path | base's | base's | merge(base, ref), dots removed | ref's |

  The fragment is always the reference's.
- **`remove_dot_segments` (5.2.4)** works on an input buffer and an output buffer, applying the first rule that fits until the input is empty:
  - **A:** input starts with `../` or `./` → drop that prefix.
  - **B:** input starts with `/./` or is `/.` → replace with `/`.
  - **C:** input starts with `/../` or is `/..` → replace with `/`, and **remove the last segment** (and its `/`) from the output.
  - **D:** input is `.` or `..` → drop it.
  - **E:** otherwise move the first segment (with its leading `/`, up to the next `/`) to the output.
  - `..` at the root just disappears: `/../../g` → `/g`. A trailing `.` or `..` leaves a trailing `/`: `/a/b/..` → `/a/`.
- **Dots are removed from the path only**, after the query is split off. `g?y/../x` keeps `y/../x` in the query; the old mistake `DOTS_BEFORE_QUERY_SPLIT` failed 2 RFC examples.
- **Strict, not "backwards compatible":** RFC 3986 allows parsers to treat `http:g` as relative when the base is also `http` (5.4.2, the last example). I chose strict: `http:g` → `http:g`.
- **Normalise only what's safe:**
  - Case: scheme and host to lower case; `%xx` hex to upper case. The path, query and fragment keep their case (`/Bc` and `/bc` can be different files).
  - Decode `%xx` only when it's unreserved: `%7e` → `~`, `%41` → `A`; but `%2F` stays (it's data, not a separator), and so do `%3D` (`=`) and `%20` (a space).
  - Remove dot segments; drop `:80` for http and `:443` for https, and an empty port `h:`; an empty http(s) path is `/`.
  - Not done here: sorting query parameters, removing `index.html`, `www.`, or a trailing `/` (these change meaning on some servers; a crawler may still choose them, from memory).

## 7. The full program
```java
import java.io.*; import java.net.URI; import java.util.*; import java.util.regex.*;

// A URI reference resolver and normaliser per RFC 3986, checked against the RFC's own 42 examples, a second resolver written differently,
// round trips, normalisation equivalence classes, and java.net.URI (which differs on purpose: it follows the older RFC 2396).
public class UriLab {
    enum Bug { NONE, DOTS_BEFORE_QUERY_SPLIT, MERGE_EMPTY_BASE_NO_SLASH, MERGE_KEEPS_LAST_SEGMENT, EMPTY_REF_DROPS_BASE_QUERY, FRAGMENT_FROM_BASE,
               DOTDOT_ABOVE_ROOT_KEPT, PARTIAL_DOT_SEGMENTS, ABSOLUTE_REF_NOT_CLEANED, EMPTY_QUERY_LOST, AUTHORITY_REF_KEEPS_BASE_PATH,
               NORM_DECODES_RESERVED, NORM_LOWERCASES_PATH, NORM_KEEPS_DEFAULT_PORT }
    static Bug BUG = Bug.NONE;

    // the five components; null means "undefined" (no delimiter), "" means "present but empty". The path is never null.
    record Ref(String scheme, String authority, String path, String query, String fragment) {
        String str() {                                                                 // RFC 3986 5.3, recomposition
            StringBuilder sb = new StringBuilder();
            if (scheme != null) sb.append(scheme).append(':');
            if (authority != null) sb.append("//").append(authority);
            sb.append(path);
            if (query != null) sb.append('?').append(query);
            if (fragment != null) sb.append('#').append(fragment);
            return sb.toString();
        }
    }

    // ---------- parsing, by hand: the same splitting as Appendix B's regular expression ----------
    static Ref parse(String s) {
        int i = 0, n = s.length(); String scheme = null, auth = null, query = null, frag = null;
        int colon = -1;
        for (int k = 0; k < n; k++) { char c = s.charAt(k); if (c == ':') { colon = k; break; } if (c == '/' || c == '?' || c == '#') break; }
        if (colon > 0) { scheme = s.substring(0, colon); i = colon + 1; }                // a scheme is at least one character before the first ':'
        if (s.startsWith("//", i)) { int j = i + 2; while (j < n && "/?#".indexOf(s.charAt(j)) < 0) j++; auth = s.substring(i + 2, j); i = j; }
        int j = i; while (j < n && s.charAt(j) != '?' && s.charAt(j) != '#') j++;
        String path = s.substring(i, j); i = j;
        if (i < n && s.charAt(i) == '?') { j = i + 1; while (j < n && s.charAt(j) != '#') j++; query = s.substring(i + 1, j); i = j; if (BUG == Bug.EMPTY_QUERY_LOST && query.isEmpty()) query = null; }
        if (i < n && s.charAt(i) == '#') frag = s.substring(i + 1);
        return new Ref(scheme, auth, path, query, frag);
    }
    static final Pattern APPENDIX_B = Pattern.compile("^(([^:/?#]+):)?(//([^/?#]*))?([^?#]*)(\\?([^#]*))?(#(.*))?", Pattern.DOTALL);
    static Ref parseRegex(String s) {
        Matcher m = APPENDIX_B.matcher(s); if (!m.find()) throw new IllegalStateException(s);
        return new Ref(m.group(2), m.group(4), m.group(5), m.group(7), m.group(9));
    }

    // ---------- remove_dot_segments: the RFC's two string buffers, rule by rule (5.2.4) ----------
    static String removeDots(String path) {
        StringBuilder in = new StringBuilder(path), out = new StringBuilder();
        while (in.length() > 0) {
            String s = in.toString();
            if (s.startsWith("../")) in.delete(0, 3);                                          // A
            else if (s.startsWith("./")) in.delete(0, 2);                                      // A
            else if (s.startsWith("/./")) in.delete(0, 2);                                     // B: "/./" -> "/"
            else if (s.equals("/.")) in.replace(0, 2, "/");                                     // B
            else if (BUG == Bug.PARTIAL_DOT_SEGMENTS && s.startsWith("/.") && !s.startsWith("/..")) in.replace(0, 2, "/");
            else if (s.startsWith("/../") || s.equals("/..")) {                                // C
                in.replace(0, s.startsWith("/../") ? 4 : 3, "/");                                   // "/../" or "/.." becomes "/"
                int cut = out.lastIndexOf("/");
                if (BUG == Bug.DOTDOT_ABOVE_ROOT_KEPT && out.length() == 0) out.append("/..");
                else out.setLength(Math.max(cut, 0));                                           // the last segment and the '/' before it
            }
            else if (s.equals(".") || s.equals("..")) in.setLength(0);                          // D
            else {                                                                              // E: move the first segment
                int k = in.indexOf("/", s.startsWith("/") ? 1 : 0); if (k < 0) k = in.length();
                out.append(in, 0, k); in.delete(0, k);
            }
        }
        return out.toString();
    }
    // ---------- the RFC's other suggestion: a stack of segments ----------
    static String removeDotsStack(String path) {
        String in = path;
        while (true) { if (in.startsWith("../")) in = in.substring(3); else if (in.startsWith("./")) in = in.substring(2); else break; }
        if (in.equals(".") || in.equals("..")) in = "";
        Deque<String> out = new ArrayDeque<>(); int i = 0, n = in.length();
        if (!in.startsWith("/")) { int k = in.indexOf('/'); if (k < 0) k = n; out.addLast(in.substring(0, k)); i = k; }
        while (i < n) {
            int k = in.indexOf('/', i + 1); if (k < 0) k = n; String seg = in.substring(i + 1, k);
            if (seg.equals(".")) { if (k == n) out.addLast("/"); }
            else if (seg.equals("..")) { out.pollLast(); if (k == n) out.addLast("/"); }
            else out.addLast("/" + seg);
            i = k;
        }
        return String.join("", out);
    }

    // ---------- resolution (5.2.2), strict: a scheme in the reference always wins ----------
    static String merge(Ref base, String rpath) {                                              // 5.2.3
        if (base.authority() != null && base.path().isEmpty()) return (BUG == Bug.MERGE_EMPTY_BASE_NO_SLASH ? "" : "/") + rpath;
        if (BUG == Bug.MERGE_KEEPS_LAST_SEGMENT) return base.path() + "/" + rpath;
        int k = base.path().lastIndexOf('/'); return base.path().substring(0, k + 1) + rpath;  // k = -1: the whole base path is dropped
    }
    static String dots(String p) { return removeDots(p); }
    static Ref resolve(Ref base, Ref r) {
        String s, a, p, q;
        if (r.scheme() != null) { s = r.scheme(); a = r.authority(); p = BUG == Bug.ABSOLUTE_REF_NOT_CLEANED ? r.path() : dots(r.path()); q = r.query(); }
        else {
            if (r.authority() != null) { a = r.authority(); p = BUG == Bug.AUTHORITY_REF_KEEPS_BASE_PATH && r.path().isEmpty() ? base.path() : dots(r.path()); q = r.query(); }
            else {
                if (r.path().isEmpty()) { p = base.path(); q = r.query() != null ? r.query() : (BUG == Bug.EMPTY_REF_DROPS_BASE_QUERY ? null : base.query()); }
                else {
                    if (BUG == Bug.DOTS_BEFORE_QUERY_SPLIT && r.query() != null) {             // the old mistake: dots removed from "path?query" in one go
                        String whole = r.path().startsWith("/") ? r.path() + "?" + r.query() : merge(base, r.path() + "?" + r.query());
                        Ref x = parse(dots(whole)); p = x.path(); q = x.query() == null ? "" : x.query();
                    }
                    else { p = r.path().startsWith("/") ? dots(r.path()) : dots(merge(base, r.path())); q = r.query(); }
                }
                a = base.authority();
            }
            s = base.scheme();
        }
        return new Ref(s, a, p, q, BUG == Bug.FRAGMENT_FROM_BASE && r.fragment() == null ? base.fragment() : r.fragment());
    }
    static String resolve(String base, String ref) { return resolve(parse(base), parse(ref)).str(); }

    // ---------- a second resolver, written differently: regex parse, the segment stack, cases in another order ----------
    static String resolve2(String baseS, String refS) {
        Ref b = parseRegex(baseS), r = parseRegex(refS);
        String frag = r.fragment();
        if (r.scheme() != null) return new Ref(r.scheme(), r.authority(), removeDotsStack(r.path()), r.query(), frag).str();
        if (r.authority() != null) return new Ref(b.scheme(), r.authority(), removeDotsStack(r.path()), r.query(), frag).str();
        if (r.path().isEmpty()) return new Ref(b.scheme(), b.authority(), b.path(), r.query() == null ? b.query() : r.query(), frag).str();
        String path;
        if (r.path().charAt(0) == '/') path = r.path();
        else if (b.authority() != null && b.path().isEmpty()) path = "/" + r.path();
        else { String bp = b.path(); path = (bp.contains("/") ? bp.substring(0, bp.lastIndexOf('/') + 1) : "") + r.path(); }
        return new Ref(b.scheme(), b.authority(), removeDotsStack(path), r.query(), frag).str();
    }

    // ---------- normalisation for comparison (6.2.2 and 6.2.3) ----------
    static final String UNRESERVED = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~";
    static boolean hex(char c) { return Character.digit(c, 16) >= 0; }
    static String pct(String s, boolean lower) {                                    // %xx in upper case; an unreserved character decoded
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '%' && i + 2 < s.length() + 0 && i + 2 <= s.length() - 1 && hex(s.charAt(i + 1)) && hex(s.charAt(i + 2))) {
                int v = Integer.parseInt(s.substring(i + 1, i + 3), 16); char d = (char) v;
                if (UNRESERVED.indexOf(d) >= 0 || (BUG == Bug.NORM_DECODES_RESERVED && v < 128)) b.append(lower ? Character.toLowerCase(d) : d);
                else b.append('%').append(s.substring(i + 1, i + 3).toUpperCase(Locale.ROOT));
                i += 2;
            } else b.append(lower ? Character.toLowerCase(c) : c);
        }
        return b.toString();
    }
    static String normalize(String s) {
        Ref r = parse(s); String scheme = r.scheme() == null ? null : r.scheme().toLowerCase(Locale.ROOT), auth = r.authority();
        if (auth != null) {
            int at = auth.lastIndexOf('@'); String ui = at >= 0 ? pct(auth.substring(0, at), false) + "@" : "", hp = auth.substring(at + 1);
            int c = hp.lastIndexOf(':'); if (hp.lastIndexOf(']') > c) c = -1;
            String host = pct(c >= 0 ? hp.substring(0, c) : hp, true), port = c >= 0 ? hp.substring(c + 1) : null;
            String def = "http".equals(scheme) ? "80" : "https".equals(scheme) ? "443" : null;
            if (port != null && (port.isEmpty() || (port.equals(def) && BUG != Bug.NORM_KEEPS_DEFAULT_PORT))) port = null;
            auth = ui + host + (port == null ? "" : ":" + port);
        }
        String path = removeDots(pct(r.path(), false));
        if (BUG == Bug.NORM_LOWERCASES_PATH) path = path.toLowerCase(Locale.ROOT);
        if (auth != null && path.isEmpty() && ("http".equals(scheme) || "https".equals(scheme))) path = "/";
        return new Ref(scheme, auth, path, r.query() == null ? null : pct(r.query(), false), r.fragment() == null ? null : pct(r.fragment(), false)).str();
    }

    // ---------- random inputs ----------
    static final String[] SEGS = {"", ".", "..", "g", "h", ".g", "g.", "..g", "g..", ";x", "%2e", "d;p", "a.b"};
    static final String[] BASES = {"http://a/b/c/d;p?q", "http://a", "http://a/", "http://a/b", "urn:x:y", "file:///", "http://a/b/c/d/e/f/g?q#f",
                                   "foo:a/b/c", "foo:/a", "http://u@A:8080/x/./y", "s:", "http://a/b/../c/./d", "https://h?x", "foo:a"};
    static String randRef(Random r) {
        StringBuilder sb = new StringBuilder(); double u = r.nextDouble();
        if (u < 0.04) sb.append("g:"); else if (u < 0.07) sb.append("http:");
        if (r.nextDouble() < 0.08) sb.append("//").append(r.nextBoolean() ? "g" : "");
        int k = r.nextInt(5); boolean lead = r.nextDouble() < 0.25;
        for (int i = 0; i < k; i++) { if (i > 0 || lead) sb.append('/'); sb.append(SEGS[r.nextInt(SEGS.length)]); }
        if (r.nextDouble() < 0.25) sb.append('?').append(r.nextBoolean() ? "" : r.nextBoolean() ? "y" : "y/../x");
        if (r.nextDouble() < 0.2) sb.append('#').append(r.nextBoolean() ? "" : r.nextBoolean() ? "s" : "s/./x");
        return sb.toString();
    }
    static String randBase(Random r) {
        if (r.nextDouble() < 0.6) return BASES[r.nextInt(BASES.length)];
        String s = r.nextBoolean() ? "http" : "foo"; StringBuilder sb = new StringBuilder(s + ":");
        if (r.nextDouble() < 0.7) sb.append("//a");
        String ref = randRef(r); Ref x = parse(ref);                                  // a base needs a scheme; reuse the reference's path, query, fragment
        if (x.path().isEmpty() || x.path().startsWith("/") || sb.indexOf("//") < 0) sb.append(x.path()); else sb.append('/').append(x.path());
        if (x.query() != null) sb.append('?').append(x.query());
        if (x.fragment() != null) sb.append('#').append(x.fragment());
        return sb.toString();
    }
    static final String CHARS = "aB:/?#.@%2e;=";
    static String randText(Random r) { StringBuilder sb = new StringBuilder(); for (int i = r.nextInt(16); i > 0; i--) sb.append(CHARS.charAt(r.nextInt(CHARS.length()))); return sb.toString(); }

    static String randCanon(Random r) {                                              // a URI, then normalised: the representative of its class
        String sch = new String[]{"http", "https", "foo"}[r.nextInt(3)];
        StringBuilder sb = new StringBuilder(sch).append("://");
        if (r.nextDouble() < 0.2) sb.append("Us%2Fr@");
        sb.append(new String[]{"example.com", "a-b.in", "x1.org"}[r.nextInt(3)]);
        if (r.nextDouble() < 0.3) sb.append(":").append(r.nextBoolean() ? "8080" : "21");
        int k = r.nextInt(4);
        for (int i = 0; i < k; i++) sb.append('/').append(new String[]{"a", "Bc", "c%2Fd", "x.y", "~u", "p%20q", "Z"}[r.nextInt(7)]);
        if (r.nextDouble() < 0.4) sb.append("?q=A%3Db&n=").append(r.nextInt(9));
        if (r.nextDouble() < 0.2) sb.append("#Top");
        return normalize(sb.toString());
    }
    static String encodeOne(Random r, String s) {                                    // percent-encode one unreserved character of the host, path, query or fragment
        Ref x = parse(s); int hs = s.indexOf("//") + 2, he = hs + x.authority().length(), ps = he; String a = x.authority();
        hs += a.lastIndexOf('@') + 1; int c = a.lastIndexOf(':'); if (c > a.lastIndexOf('@')) he = s.indexOf("//") + 2 + c;   // not the port: it is digits only
        List<Integer> at = new ArrayList<>();
        for (int i = 0; i < s.length(); i++) {
            boolean inTriplet = (i >= 1 && s.charAt(i - 1) == '%') || (i >= 2 && s.charAt(i - 2) == '%');   // the two hex digits after a '%'
            if (((i >= hs && i < he) || i >= ps) && UNRESERVED.indexOf(s.charAt(i)) >= 0 && !inTriplet) at.add(i);
        }
        if (at.isEmpty()) return s;
        int i = at.get(r.nextInt(at.size())); String h = String.format("%02x", (int) s.charAt(i)); if (r.nextBoolean()) h = h.toUpperCase(Locale.ROOT);
        return s.substring(0, i) + "%" + h + s.substring(i + 1);
    }
    static List<String> variants(Random r, String c) {
        Ref x = parse(c); List<String> v = new ArrayList<>();
        v.add(new Ref(x.scheme().toUpperCase(Locale.ROOT), x.authority(), x.path(), x.query(), x.fragment()).str());
        String a = x.authority(); int at = a.lastIndexOf('@');
        v.add(new Ref(x.scheme(), a.substring(0, at + 1) + a.substring(at + 1).toUpperCase(Locale.ROOT).replace("%2F", "%2F"), x.path(), x.query(), x.fragment()).str());
        String s = c; for (int i = r.nextInt(3) + 1; i > 0; i--) s = encodeOne(r, s); v.add(s);
        v.add(c.replaceAll("%([0-9A-F])([0-9A-F])", "%$1$2").replace("%2F", "%2f").replace("%3D", "%3d"));
        boolean dflt = x.scheme().equals("http") || x.scheme().equals("https"); String port = x.scheme().equals("http") ? ":80" : x.scheme().equals("https") ? ":443" : ":";
        if (!a.contains(":")) v.add(new Ref(x.scheme(), a + (dflt ? port : ":"), x.path(), x.query(), x.fragment()).str());
        if (dflt && x.path().equals("/")) v.add(new Ref(x.scheme(), a, "", x.query(), x.fragment()).str());
        if (!x.path().isEmpty()) v.add(new Ref(x.scheme(), a, "/./zz/.." + x.path(), x.query(), x.fragment()).str());
        return v;
    }
    static List<String> different(String c) {                                       // look alike, but not the same resource
        Ref x = parse(c); List<String> v = new ArrayList<>();
        String p = x.path(); int k = -1; for (int i = 0; i < p.length(); i++) if (Character.isLetter(p.charAt(i)) && (i < 1 || p.charAt(i - 1) != '%') && (i < 2 || p.charAt(i - 2) != '%')) { k = i; break; }
        if (k >= 0) { char ch = p.charAt(k); char sw = Character.isUpperCase(ch) ? Character.toLowerCase(ch) : Character.toUpperCase(ch); v.add(new Ref(x.scheme(), x.authority(), p.substring(0, k) + sw + p.substring(k + 1), x.query(), x.fragment()).str()); }
        if (p.contains("%2F")) v.add(new Ref(x.scheme(), x.authority(), p.replaceFirst("%2F", "/"), x.query(), x.fragment()).str());
        if (!x.authority().contains(":")) v.add(new Ref(x.scheme(), x.authority() + ":8081", p, x.query(), x.fragment()).str());
        return v;
    }

    // ---------- the checks ----------
    static final String[][] RFC = {
        {"g:h", "g:h"},
        {"g", "http://a/b/c/g"},
        {"./g", "http://a/b/c/g"},
        {"g/", "http://a/b/c/g/"},
        {"/g", "http://a/g"},
        {"//g", "http://g"},
        {"?y", "http://a/b/c/d;p?y"},
        {"g?y", "http://a/b/c/g?y"},
        {"#s", "http://a/b/c/d;p?q#s"},
        {"g#s", "http://a/b/c/g#s"},
        {"g?y#s", "http://a/b/c/g?y#s"},
        {";x", "http://a/b/c/;x"},
        {"g;x", "http://a/b/c/g;x"},
        {"g;x?y#s", "http://a/b/c/g;x?y#s"},
        {"", "http://a/b/c/d;p?q"},
        {".", "http://a/b/c/"},
        {"./", "http://a/b/c/"},
        {"..", "http://a/b/"},
        {"../", "http://a/b/"},
        {"../g", "http://a/b/g"},
        {"../..", "http://a/"},
        {"../../", "http://a/"},
        {"../../g", "http://a/g"},
        {"../../../g", "http://a/g"},
        {"../../../../g", "http://a/g"},
        {"/./g", "http://a/g"},
        {"/../g", "http://a/g"},
        {"g.", "http://a/b/c/g."},
        {".g", "http://a/b/c/.g"},
        {"g..", "http://a/b/c/g.."},
        {"..g", "http://a/b/c/..g"},
        {"./../g", "http://a/b/g"},
        {"./g/.", "http://a/b/c/g/"},
        {"g/./h", "http://a/b/c/g/h"},
        {"g/../h", "http://a/b/c/h"},
        {"g;x=1/./y", "http://a/b/c/g;x=1/y"},
        {"g;x=1/../y", "http://a/b/c/y"},
        {"g?y/./x", "http://a/b/c/g?y/./x"},
        {"g?y/../x", "http://a/b/c/g?y/../x"},
        {"g#s/./x", "http://a/b/c/g#s/./x"},
        {"g#s/../x", "http://a/b/c/g#s/../x"},
        {"http:g", "http:g"}
    };
    static String comp(String x) { return x == null ? "-" : "+" + x; }                // for the dump: "-" undefined, "+..." defined (maybe empty)
    static boolean hasDotSegment(String path) { for (String g : path.split("/", -1)) if (g.equals(".") || g.equals("..")) return true; return false; }
    static long[] checks(boolean print, PrintWriter dump) {
        long rfcWrong = 0, diff = 0, dotsLeft = 0, rtWrong = 0, normWrong = 0, normMerged = 0, notIdem = 0, classes = 0, vars = 0, diffs = 0;
        for (String[] e : RFC) { String got = resolve("http://a/b/c/d;p?q", e[0]); if (!got.equals(e[1])) rfcWrong++; }
        Random r = new Random(117);
        for (int i = 0; i < 30_000; i++) {
            String b = randBase(r), f = randRef(r), x = resolve(b, f), y = resolve2(b, f);
            if (!x.equals(y)) diff++;
            Ref fr = parse(f); if ((!fr.path().isEmpty() || fr.authority() != null || fr.scheme() != null) && hasDotSegment(parse(x).path())) dotsLeft++;   // an empty reference keeps the base path as it is
            if (dump != null) dump.println("R\t" + b + "\t" + f + "\t" + x);
        }
        for (int i = 0; i < 30_000; i++) { String s = randText(r); Ref a = parse(s); if (!a.str().equals(s) || !a.equals(parseRegex(s))) rtWrong++;
            if (dump != null) dump.println("P\t" + s + "\t" + comp(a.scheme()) + "\t" + comp(a.authority()) + "\t" + comp(a.path()) + "\t" + comp(a.query()) + "\t" + comp(a.fragment())); }
        for (int i = 0; i < 3_000; i++) {
            String c = randCanon(r); classes++;
            if (!normalize(c).equals(c)) notIdem++;
            for (String v : variants(r, c)) { vars++; if (!normalize(v).equals(c)) normWrong++; if (dump != null) dump.println("N\t" + v + "\t" + normalize(v)); }
            if (dump != null) for (String v : different(c)) dump.println("N\t" + v + "\t" + normalize(v));
            for (String v : different(c)) { diffs++; if (normalize(v).equals(c)) normMerged++; }
        }
        if (print) {
            System.out.printf("RFC 3986 section 5.4: %d examples, %d wrong%n", RFC.length, rfcWrong);
            System.out.printf("30,000 random (base, reference) pairs: the two resolvers differ on %d; results with a \".\" or \"..\" segment left: %d%n", diff, dotsLeft);
            System.out.printf("30,000 random texts: parse then recompose differs from the text, or from the Appendix B regex, on %d%n", rtWrong);
            System.out.printf("normalisation: %,d URIs, %,d equivalent spellings (wrong %d), %,d look-alikes that are different (wrongly equal %d), not idempotent %d%n", classes, vars, normWrong, diffs, normMerged, notIdem);
        }
        return new long[]{rfcWrong, diff, dotsLeft, rtWrong, normWrong, normMerged, notIdem};
    }

    public static void main(String[] args) throws Exception {
        System.out.println("== parsing: undefined (null) is not the same as empty ==");
        for (String s : new String[]{"http://a/b/c/d;p?q", "g?", "g", "?#", "//g", "urn:isbn:0451450523", "a:b:c", "./this:that", "#"}) System.out.println("  " + s + " -> " + parse(s));
        System.out.println("== remove_dot_segments, the RFC's two traces, and corners ==");
        for (String p : new String[]{"/a/b/c/./../../g", "mid/content=5/../6", "/../../g", "a/..", "/a/b/..", "/.", "g..", "/./.g/..h"}) System.out.println("  " + p + " -> \"" + removeDots(p) + "\" (stack \"" + removeDotsStack(p) + "\")");
        System.out.println("== the 42 examples of RFC 3986 section 5.4, base http://a/b/c/d;p?q (mine, strict) ==");
        int show = 0;
        for (String[] e : RFC) { String got = resolve("http://a/b/c/d;p?q", e[0]); if (show++ % 6 == 0 || !got.equals(e[1])) System.out.println("  \"" + e[0] + "\" -> " + got + (got.equals(e[1]) ? "" : "   WRONG, RFC says " + e[1])); }
        System.out.println("  (every 6th shown; all " + RFC.length + " are checked below)");
        System.out.println("== java.net.URI.resolve on the same 42 (it follows RFC 2396) ==");
        URI jb = new URI("http://a/b/c/d;p?q"); int jd = 0;
        for (String[] e : RFC) { String got = jb.resolve(new URI(e[0])).toString(); if (!got.equals(e[1])) { jd++; System.out.println("  \"" + e[0] + "\" -> " + got + "   (RFC 3986: " + e[1] + ")"); } }
        System.out.println("  java.net.URI differs on " + jd + " of " + RFC.length);
        System.out.println("== normalisation ==");
        for (String s : new String[]{"HTTP://www.EXAMPLE.com:80", "http://example.com/%7euser/a/./b/../c%2fd?Q=%3d#F", "https://U%41@Host:443/p%2E%2e/q", "foo://h:/x"}) System.out.println("  " + s + " -> " + normalize(s));
        PrintWriter dump = args.length > 0 ? new PrintWriter(new FileWriter(args[0])) : null;
        if (args.length > 1) { BUG = Bug.valueOf(args[1]); checks(false, dump); dump.close(); System.out.println("dumped with " + BUG); return; }   // only to test xcheck.py
        long[] ok = checks(true, dump); if (dump != null) dump.close();
        Random r = new Random(118); int jdiff = 0, jerr = 0;
        List<String> jshow = new ArrayList<>();
        for (int i = 0; i < 30_000; i++) {
            String b = randBase(r), f = randRef(r);
            try { String j = new URI(b).resolve(new URI(f)).toString(); if (!j.equals(resolve(b, f))) { jdiff++; if (jshow.size() < 3) jshow.add("  " + b + " + \"" + f + "\": java.net.URI " + j + ", RFC 3986 " + resolve(b, f)); } }
            catch (Exception e) { if (jerr++ == 0) jshow.add("  first exception: " + b + " + \"" + f + "\": " + e.getMessage()); }
        }
        System.out.printf("java.net.URI on 30,000 other random pairs: a different answer on %,d, an exception on %,d%n", jdiff, jerr);
        jshow.forEach(System.out::println);
        String[] names = {"RFC examples wrong", "resolvers differ", "dot segments left", "round trips wrong", "spellings not equal", "look-alikes equal", "not idempotent"};
        System.out.println("== planted bugs (only the checks that failed) ==");
        int caught = 0;
        for (Bug b : Bug.values()) {
            if (b == Bug.NONE) continue; BUG = b; long[] c = checks(false, null); StringBuilder sb = new StringBuilder();
            for (int i = 0; i < c.length; i++) if (c[i] != 0) sb.append(sb.length() > 0 ? ", " : "").append(names[i]).append(' ').append(c[i]);
            if (sb.length() > 0) caught++;
            System.out.println("  " + b + ": " + (sb.length() > 0 ? sb : "nothing"));
        }
        BUG = Bug.NONE; System.out.println("caught " + caught + " of " + (Bug.values().length - 1));
    }
}
```

Real output (JDK 21):

```text
== parsing: undefined (null) is not the same as empty ==
  http://a/b/c/d;p?q -> Ref[scheme=http, authority=a, path=/b/c/d;p, query=q, fragment=null]
  g? -> Ref[scheme=null, authority=null, path=g, query=, fragment=null]
  g -> Ref[scheme=null, authority=null, path=g, query=null, fragment=null]
  ?# -> Ref[scheme=null, authority=null, path=, query=, fragment=]
  //g -> Ref[scheme=null, authority=g, path=, query=null, fragment=null]
  urn:isbn:0451450523 -> Ref[scheme=urn, authority=null, path=isbn:0451450523, query=null, fragment=null]
  a:b:c -> Ref[scheme=a, authority=null, path=b:c, query=null, fragment=null]
  ./this:that -> Ref[scheme=null, authority=null, path=./this:that, query=null, fragment=null]
  # -> Ref[scheme=null, authority=null, path=, query=null, fragment=]
== remove_dot_segments, the RFC's two traces, and corners ==
  /a/b/c/./../../g -> "/a/g" (stack "/a/g")
  mid/content=5/../6 -> "mid/6" (stack "mid/6")
  /../../g -> "/g" (stack "/g")
  a/.. -> "/" (stack "/")
  /a/b/.. -> "/a/" (stack "/a/")
  /. -> "/" (stack "/")
  g.. -> "g.." (stack "g..")
  /./.g/..h -> "/.g/..h" (stack "/.g/..h")
== the 42 examples of RFC 3986 section 5.4, base http://a/b/c/d;p?q (mine, strict) ==
  "g:h" -> g:h
  "?y" -> http://a/b/c/d;p?y
  "g;x" -> http://a/b/c/g;x
  "../" -> http://a/b/
  "../../../../g" -> http://a/g
  "..g" -> http://a/b/c/..g
  "g;x=1/../y" -> http://a/b/c/y
  (every 6th shown; all 42 are checked below)
== java.net.URI.resolve on the same 42 (it follows RFC 2396) ==
  "?y" -> http://a/b/c/?y   (RFC 3986: http://a/b/c/d;p?y)
  "" -> http://a/b/c/   (RFC 3986: http://a/b/c/d;p?q)
  "../../../g" -> http://a/../g   (RFC 3986: http://a/g)
  "../../../../g" -> http://a/../../g   (RFC 3986: http://a/g)
  "/./g" -> http://a/./g   (RFC 3986: http://a/g)
  "/../g" -> http://a/../g   (RFC 3986: http://a/g)
  java.net.URI differs on 6 of 42
== normalisation ==
  HTTP://www.EXAMPLE.com:80 -> http://www.example.com/
  http://example.com/%7euser/a/./b/../c%2fd?Q=%3d#F -> http://example.com/~user/a/c%2Fd?Q=%3D#F
  https://U%41@Host:443/p%2E%2e/q -> https://UA@host/p../q
  foo://h:/x -> foo://h/x
RFC 3986 section 5.4: 42 examples, 0 wrong
30,000 random (base, reference) pairs: the two resolvers differ on 0; results with a "." or ".." segment left: 0
30,000 random texts: parse then recompose differs from the text, or from the Appendix B regex, on 0
normalisation: 3,000 URIs, 17,357 equivalent spellings (wrong 0), 4,940 look-alikes that are different (wrongly equal 0), not idempotent 0
java.net.URI on 30,000 other random pairs: a different answer on 12,954, an exception on 2,190
  file:/// + ";x/d;p/g/;x": java.net.URI file:/;x/d;p/g/;x, RFC 3986 file:///;x/d;p/g/;x
  foo:%2e/.. + "/g.": java.net.URI /g., RFC 3986 foo:/g.
  http:a.b/ + "#s": java.net.URI #s, RFC 3986 http:a.b/#s
  first exception: s: + "//g/./.g#": Expected scheme-specific part at index 2: s:
== planted bugs (only the checks that failed) ==
  DOTS_BEFORE_QUERY_SPLIT: RFC examples wrong 2, resolvers differ 1816, dot segments left 574
  MERGE_EMPTY_BASE_NO_SLASH: resolvers differ 1952
  MERGE_KEEPS_LAST_SEGMENT: RFC examples wrong 31, resolvers differ 11236
  EMPTY_REF_DROPS_BASE_QUERY: RFC examples wrong 2, resolvers differ 938
  FRAGMENT_FROM_BASE: resolvers differ 2982
  DOTDOT_ABOVE_ROOT_KEPT: RFC examples wrong 2, resolvers differ 1457, dot segments left 1457
  PARTIAL_DOT_SEGMENTS: RFC examples wrong 1, resolvers differ 3904
  ABSOLUTE_REF_NOT_CLEANED: resolvers differ 539, dot segments left 539
  EMPTY_QUERY_LOST: resolvers differ 3625, round trips wrong 1554
  AUTHORITY_REF_KEEPS_BASE_PATH: RFC examples wrong 1, resolvers differ 748, dot segments left 177
  NORM_DECODES_RESERVED: spellings not equal 3606, not idempotent 601
  NORM_LOWERCASES_PATH: look-alikes equal 2256
  NORM_KEEPS_DEFAULT_PORT: spellings not equal 1405
caught 13 of 13
```

**The independent Python check** (`xcheck.py`, run on the dump):

```python
# Independent check of UriLab's dump, in Python (3.13.5 on the box), written from the RFC 3986 text, not from the Java:
#  R lines: my own Python port of the RFC's 5.2 pseudocode (a list of segments for the dots), on every pair; and urllib.parse.urljoin on the pairs it can answer.
#  P lines: the five components by Python's re with the RFC's Appendix B expression.   N lines: a Python normaliser (6.2.2 and 6.2.3).
import re, sys
from urllib.parse import urljoin
B = re.compile(r'^(([^:/?#]+):)?(//([^/?#]*))?([^?#]*)(\?([^#]*))?(#(.*))?', re.S)
def split(s): m = B.match(s); return m.group(2), m.group(4), m.group(5), m.group(7), m.group(9)
def dots(p):                                               # segments in a list; "." dropped, ".." pops; keep a trailing "/" when the last was . or ..
    if p == '': return ''
    absolute = p.startswith('/'); segs = p.split('/')
    if absolute: segs = segs[1:]
    out = []
    for i, g in enumerate(segs):
        last = i == len(segs) - 1
        if g == '.': 
            if last: out.append('')
        elif g == '..':
            if out: out.pop()
            if last: out.append('')
        else: out.append(g)
    res = '/'.join(out)
    return ('/' + res) if absolute else (res if not (res.startswith('/')) else res)
def dots_rel(p):                                           # a relative path keeps no leading "/" unless the RFC loop would make one: "a/.." -> "/"
    return dots(p) if p.startswith('/') else rfc_loop(p)
def rfc_loop(p):                                           # the RFC's own loop, for the rare relative paths (a base without an authority and without a "/")
    i, o = p, ''
    while i:
        if i.startswith('../'): i = i[3:]
        elif i.startswith('./'): i = i[2:]
        elif i.startswith('/./'): i = '/' + i[3:]
        elif i == '/.': i = '/'
        elif i.startswith('/../') or i == '/..': i = '/' + i[4 if i.startswith('/../') else 3:]; o = o[:o.rfind('/')] if '/' in o else ''
        elif i in ('.', '..'): i = ''
        else:
            k = i.find('/', 1 if i.startswith('/') else 0); k = len(i) if k < 0 else k; o += i[:k]; i = i[k:]
    return o
def join(base, ref):
    bs, ba, bp, bq, _ = split(base); rs, ra, rp, rq, rf = split(ref)
    if rs is not None: s, a, p, q = rs, ra, dots_rel(rp), rq
    elif ra is not None: s, a, p, q = bs, ra, dots_rel(rp), rq
    elif rp == '': s, a, p, q = bs, ba, bp, (rq if rq is not None else bq)
    else:
        if rp.startswith('/'): p = dots_rel(rp)
        else:
            m = '/' + rp if (ba is not None and bp == '') else bp[:bp.rfind('/') + 1] + rp
            p = dots_rel(m)
        s, a, q = bs, ba, rq
    return (s + ':' if s is not None else '') + ('//' + a if a is not None else '') + p + ('?' + q if q is not None else '') + ('#' + rf if rf is not None else '')
UNRES = set('ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~')
def pct(s, lower):
    out = re.sub(r'%([0-9A-Fa-f]{2})', lambda m: chr(int(m[1], 16)) if chr(int(m[1], 16)) in UNRES else '%' + m[1].upper(), s)
    if not lower: return out
    return re.sub(r'%[0-9A-F]{2}|[^%]+|%', lambda m: m[0] if m[0].startswith('%') and len(m[0]) == 3 else m[0].lower(), out)
def norm(u):
    s, a, p, q, f = split(u); s = s.lower() if s is not None else None
    if a is not None:
        ui, _, hp = a.rpartition('@'); ui = pct(ui, False) + '@' if '@' in a else ''
        host, port = hp, None
        if ':' in hp and hp.rfind(':') > hp.rfind(']'): host, port = hp[:hp.rfind(':')], hp[hp.rfind(':') + 1:]
        if port == '' or port == {'http': '80', 'https': '443'}.get(s): port = None
        a = ui + pct(host, True) + (':' + port if port is not None else '')
    p = rfc_loop(pct(p, False))
    if a is not None and p == '' and s in ('http', 'https'): p = '/'
    return (s + ':' if s is not None else '') + ('//' + a if a is not None else '') + p + ('?' + pct(q, False) if q is not None else '') + ('#' + pct(f, False) if f is not None else '')
c = {'R': 0, 'P': 0, 'N': 0}; bad = {'R': 0, 'P': 0, 'N': 0}; uj = ujbad = 0; shown = []
for line in open(sys.argv[1], encoding='utf-8'):
    k, *x = line.rstrip('\n').split('\t'); c[k] += 1
    if k == 'R':
        b, r, got = x; want = join(b, r)
        if want != got: bad[k] += 1; len(shown) < 4 and shown.append(f'  R {b} + {r!r}: Java {got}, Python {want}')
        head = r.split('/', 1)[0].split('?', 1)[0].split('#', 1)[0]
        if b.split(':', 1)[0] in ('http', 'https') and ':' not in head and b.split(':', 1)[1].startswith('//a') and r and not r.startswith('//') \
           and not any(t.endswith(('?', '#')) or '?#' in t for t in (b, r)) and '//' not in (split(b)[2] + '|' + split(r)[2]):
            uj += 1; ujbad += urljoin(b, r) != got
    elif k == 'P':
        s, *comp = x; want = ['-' if v is None else '+' + v for v in split(s)]
        if want != comp: bad[k] += 1; len(shown) < 4 and shown.append(f'  P {s!r}: Java {comp}, Python {want}')
    else:
        v, got = x
        if norm(v) != got: bad[k] += 1; len(shown) < 4 and shown.append(f'  N {v}: Java {got}, Python {norm(v)}')
print(f'resolve: {c["R"]:,} pairs, my Python RFC port differs on {bad["R"]:,}; urllib.parse.urljoin on the {uj:,} plain http(s) pairs it handles the RFC way differs on {ujbad:,}')
print(f'parse: {c["P"]:,} texts, Appendix B in Python differs on {bad["P"]:,}; normalise: {c["N"]:,} spellings, Python normaliser differs on {bad["N"]:,}')
print('\n'.join(shown))
```

```text
resolve: 30,000 pairs, my Python RFC port differs on 0; urllib.parse.urljoin on the 5,698 plain http(s) pairs it handles the RFC way differs on 0
parse: 30,000 texts, Appendix B in Python differs on 0; normalise: 22,297 spellings, Python normaliser differs on 0
```

## 8. How the built-in pieces work inside
- **`StringBuilder.delete(start, end)` and `replace(start, end, str)`** shift every character after the change, so each is O(length). The RFC loop does one per segment, so `removeDots` is O(n²) in the worst case for a path of n characters; with `in.toString()` each turn, it also allocates. Paths are short, so it's fine, but section 10 shows the cost.
- **`StringBuilder.lastIndexOf("/")`** scans from the end: rule C cuts the output there in O(length).
- **`ArrayDeque`** (the stack version): `addLast` and `pollLast` are O(1) amortised; `pollLast` on an empty deque returns `null` instead of throwing, which is exactly "`..` at the root does nothing".
- **`String.lastIndexOf('/')`** in `merge` returns -1 when there's no `/` (a base like `foo:a`), so `substring(0, 0)` keeps nothing: the whole base path is dropped.
- **`record Ref`**: `equals` compares all five components (with `Objects.equals`, so `null` equals only `null`), which is how the round-trip check compares parsers in one call.
- **`Matcher.group(n)`** returns `null` when the group didn't take part in the match. That is exactly how Appendix B's regex tells undefined from empty: in `g?`, group 7 (the query) is `""`; in `g`, it's `null`.
- **`Character.digit(c, 16)`** returns -1 for a non-hex character, so `%zz` and a `%` at the end are left as they are.
- **`toLowerCase(Locale.ROOT)`**: without `Locale.ROOT`, a Turkish default locale turns `I` into a dotless `ı` (from memory), and `HTTP` would never become `http`.
- **`java.net.URI`** (from Day 111 of the backend track): it parses on construction and throws `URISyntaxException` on characters RFC 2396 doesn't allow (the lab saw 2,190 exceptions in 30,000 random pairs, for example `s:` with an empty scheme-specific part). Its `resolve` follows RFC 2396, so on the 42 examples it differs 6 times: `?y` and `""` drop the last segment, and `..` above the root and `/./g`, `/../g` are kept. Its `normalize()` keeps `HTTP` and `:80` (checked on the box: `HTTP://Ex.COM:80/a/./b/../c` → `HTTP://Ex.COM:80/a/c`), and `a/..` normalises to an empty path where RFC 3986 gives `/`. Its `equals` ignores the case of the scheme, the host and the hex digits of `%xx` (`http://A/x` equals `http://a/x`, and `%7e` equals `%7E`, both `true` on the box), but not `%7E` vs `~`.

## 9. Dry run
**Resolving `../g` against `http://a/b/c/d;p?q`:**
1. The reference has no scheme, no authority, and a path not starting with `/`.
2. Merge: the base path `/b/c/d;p` up to its last `/` is `/b/c/`; plus `../g` → `/b/c/../g`.
3. Remove dots: E moves `/b` (out `/b`), E moves `/c` (out `/b/c`), C sees `/../g`: input becomes `/g`, output loses `/c` → `/b`. E moves `/g` → `/b/g`.
4. Query: the reference has none → undefined. Result: `http://a/b/g`.

**The RFC's own trace, `/a/b/c/./../../g`:** E `/a`, E `/b`, E `/c` → out `/a/b/c`; B `/./` → in `/../../g`; C → out `/a/b`, in `/../g`; C → out `/a`, in `/g`; E → `/a/g`.

**`?y` and the empty reference:** the path is empty, so the base path stays `/b/c/d;p`. `?y` brings its query → `http://a/b/c/d;p?y`. The empty reference has no query → the base's `q` stays → `http://a/b/c/d;p?q` (the base's fragment, if any, is **not** kept).

**`g;x=1/../y`:** merge → `/b/c/g;x=1/../y`; `..` removes `g;x=1` → `http://a/b/c/y`. The `;` and `=` are just characters in a segment.

**`a/..` (no leading slash):** E moves `a` (out `a`); C sees `/..`, input `/`, output loses `a` → empty; E moves `/` → `/`. So a relative path can come out absolute; this only happens with odd bases like `foo:a/..`.

**The planted bugs and what caught them:**
- `DOTS_BEFORE_QUERY_SPLIT`: dots removed from `path?query` as one string, so `g?y/../x` lost `y/..`. Two RFC examples, 1,816 resolver differences, 574 results with dots left.
- `MERGE_EMPTY_BASE_NO_SLASH`: `http://a` + `g` gave `http://ag`. Only the second resolver (1,952).
- `MERGE_KEEPS_LAST_SEGMENT`: the base's last segment kept (`/b/c/d;p/g`). 31 RFC examples.
- `EMPTY_REF_DROPS_BASE_QUERY`: the empty reference lost `?q`. 2 RFC examples.
- `FRAGMENT_FROM_BASE`: the base's fragment kept when the link has none (2,982).
- `DOTDOT_ABOVE_ROOT_KEPT`: `/../g` kept as `/../g`, as `java.net.URI` does (1,457 with dots left).
- `PARTIAL_DOT_SEGMENTS`: any segment starting with `.` treated like `.`, so `/.g` became `/g` (the RFC example `.g` gave `http://a/b/c/g`). 1 RFC example, 3,904 differences.
- `ABSOLUTE_REF_NOT_CLEANED`: dots kept in a link with its own scheme (539).
- `EMPTY_QUERY_LOST`: `g?` parsed as `g` (3,625 resolver differences, 1,554 round trips).
- `AUTHORITY_REF_KEEPS_BASE_PATH`: `//g` took the base's path. 1 RFC example.
- `NORM_DECODES_RESERVED`: `%2F` decoded to `/`, so `c%2Fd` became two segments (3,606 spellings wrong, and 601 normal forms changed on a second pass).
- `NORM_LOWERCASES_PATH`: the path lower-cased, so `/Bc` and `/bc` merged (2,256 look-alikes wrongly equal).
- `NORM_KEEPS_DEFAULT_PORT`: `:80` kept (1,405 spellings).

## 10. Sizes and speed, measured
```java
import java.net.URI; import java.util.*;
// Timing the lab's pieces on the 42 RFC references (base http://a/b/c/d;p?q): my resolver, the second resolver, java.net.URI, the two parsers, the normaliser.
public class UriTimed {
    interface Job { long run(int i); }
    static double time(Job j, int n) { long t0 = System.nanoTime(), s = 0; for (int i = 0; i < n; i++) s += j.run(i); long t1 = System.nanoTime(); sink += s; return (t1 - t0) / (double) n; }
    static long sink;
    public static void main(String[] args) throws Exception {
        String base = "http://a/b/c/d;p?q"; String[] refs = Arrays.stream(UriLab.RFC).map(e -> e[0]).toArray(String[]::new); int m = refs.length;
        URI jb = new URI(base); URI[] jr = new URI[m]; for (int i = 0; i < m; i++) jr[i] = new URI(refs[i]);
        String[] urls = {"HTTP://www.EXAMPLE.com:80", "http://example.com/%7euser/a/./b/../c%2fd?Q=%3d#F", "https://U%41@Host:443/p%2E%2e/q", "foo://h:/x"};
        String[] names = {"mine: parse both + resolve + recompose", "second resolver (regex + segment stack)", "java.net.URI: new URI(ref) + resolve + toString",
            "java.net.URI.resolve only (both already parsed)", "parse by hand (one pass)", "parse by the Appendix B regex", "normalise (6.2.2 + 6.2.3)"};
        Job[] jobs = {
            i -> UriLab.resolve(base, refs[i % m]).length(),
            i -> UriLab.resolve2(base, refs[i % m]).length(),
            i -> { try { return jb.resolve(new URI(refs[i % m])).toString().length(); } catch (Exception e) { return -1; } },
            i -> jb.resolve(jr[i % m]).hashCode() & 1,
            i -> UriLab.parse(refs[i % m]).path().length(),
            i -> UriLab.parseRegex(refs[i % m]).path().length(),
            i -> UriLab.normalize(urls[i & 3]).length() };
        double[] best = new double[jobs.length]; Arrays.fill(best, 1e18); int n = 400_000;
        for (int round = 0; round < 7; round++) for (int k = 0; k < jobs.length; k++) { double t = time(jobs[k], n); if (round >= 2) best[k] = Math.min(best[k], t); }
        for (int k = 0; k < jobs.length; k++) System.out.printf("%-50s %6.0f ns%n", names[k], best[k]);
        System.out.printf("(42 RFC references in turn, %,d calls a round, best of 5 rounds after 2 warm-ups; sink %d)%n", n, sink % 7);
    }
}
```

Real output (JDK 21):

```text
mine: parse both + resolve + recompose                240 ns
second resolver (regex + segment stack)               482 ns
java.net.URI: new URI(ref) + resolve + toString       131 ns
java.net.URI.resolve only (both already parsed)        60 ns
parse by hand (one pass)                               19 ns
parse by the Appendix B regex                         108 ns
normalise (6.2.2 + 6.2.3)                             413 ns
(42 RFC references in turn, 400,000 calls a round, best of 5 rounds after 2 warm-ups; sink 0)
```

Over 7 runs (6 plus the pasted one), per call, on the 42 RFC references in turn:
- **My resolver:** 219–240 ns (it parses the base **every** time, then the link, then runs the RFC dot loop with a `toString()` per step).
- **The second resolver:** 445–482 ns, about twice as slow: the regex parse costs more than the hand parse.
- **`java.net.URI`:** 126–133 ns to parse the link and resolve, 60–63 ns to resolve two already-parsed URIs. It's faster than mine, and wrong on 6 of the 42 examples.
- **Parsing alone:** by hand 19–20 ns, by the Appendix B regex 99–109 ns, about 5x slower.
- **Normalising:** 389–419 ns (it parses, builds several small strings and removes dots).
- **To make mine fast:** parse the base once and reuse it, and remove dots with an index into the input string instead of `toString()` and `delete` each turn (or with the stack version on a hand-parsed path). A crawler resolving 100 links a page at 220 ns spends 22 µs a page: nothing next to the network.

## 11. Extensibility: likely follow-ups
- **The browser's rules (WHATWG URL):** from memory, browsers also accept `\` as `/` for http(s), strip tabs and newlines, and lower-case and IDNA-encode hosts. A crawler that wants the browser's answer needs that standard, not just RFC 3986.
- **International text (IRI, RFC 3987):** turn non-ASCII characters into UTF-8 bytes and `%xx` before resolving (from memory).
- **A seen-set for a crawler:** normalise, then optionally apply riskier rules per site (drop `utm_*` parameters, sort the query, drop the fragment) before hashing into the set.
- **Security checks after resolving:** allow only `http` and `https` (a link `javascript:…` resolves to itself), and compare the **resolved host** with an allow-list, never the raw string (an open redirect to `//evil.example` is a link with its own authority).
- **IPv6 hosts:** `[::1]:8080`; the normaliser already ignores a `:` before `]` when looking for the port.
- **Lenient mode:** the RFC's backwards-compatible rule (`http:g` relative to an http base), behind a flag.

## 12. Common mistakes
1. **Gluing strings** (`base + "/" + link`) instead of resolving.
2. **Treating `?` with nothing after it as no query** (`EMPTY_QUERY_LOST`).
3. **Keeping the base's last segment** when merging (`MERGE_KEEPS_LAST_SEGMENT`).
4. **Forgetting the `/` when the base is `http://a`** (`MERGE_EMPTY_BASE_NO_SLASH`).
5. **Dropping the base query for an empty link**, or keeping the base fragment (`EMPTY_REF_DROPS_BASE_QUERY`, `FRAGMENT_FROM_BASE`).
6. **Removing dots from the query** (`DOTS_BEFORE_QUERY_SPLIT`) or treating `.g` as `.` (`PARTIAL_DOT_SEGMENTS`).
7. **Letting `..` climb above the root** (`DOTDOT_ABOVE_ROOT_KEPT`), or not cleaning a full URI's path.
8. **Decoding `%2F`** or lower-casing the path when normalising.
9. **Trusting `java.net.URI.resolve` to follow RFC 3986:** it follows RFC 2396.
10. **`toLowerCase()` without `Locale.ROOT`.**

## 13. Every-corner checklist
- [ ] `g` vs `g?` vs `g#`: undefined vs empty survives parse and recompose.
- [ ] `?y` keeps the base path, replaces the query; `""` keeps path and query, drops the fragment.
- [ ] `//g` takes only the base's scheme.
- [ ] `g:h` wins over the base (strict).
- [ ] `../../../../g` → `http://a/g`; `/./g` → `http://a/g`; `g.` `.g` `g..` `..g` unchanged.
- [ ] `g?y/../x` and `g#s/../x` keep their dots.
- [ ] `http://a` + `g` → `http://a/g`; `foo:a` + `g` → `foo:g`.
- [ ] Normalise: scheme and host lower-case, hex upper-case, unreserved decoded, `%2F` kept, default and empty port dropped, `/` for an empty http path, idempotent.

## 14. Interview questions with answers
1. **What are the five components?** Scheme, authority, path, query, fragment; only the path is always present.
2. **Why keep undefined apart from empty?** `g?` and `g` are different URIs, and resolving `?` against a base gives an empty query, not the base's.
3. **How do you resolve `?y`?** Keep the base's scheme, authority and path; take the reference's query and fragment.
4. **What does merge do?** Cuts the base path after its last `/` and appends the reference path; if the base has an authority and an empty path, it's `/` + reference.
5. **Walk me through `remove_dot_segments`.** Rules A to E (section 6); `..` pops the last output segment, never above the root.
6. **Is `java.net.URI.resolve` correct?** It follows RFC 2396 and differs from RFC 3986 on 6 of the 42 examples (`?y`, `""`, `..` above the root, `/./g`, `/../g`).
7. **When are two URLs equal?** After syntax normalisation: lower-case scheme and host, upper-case hex, decode unreserved `%xx`, remove dots, drop default ports, `/` for an empty path. Not by decoding `%2F` or lower-casing the path.
8. **How would you test a URL library?** The RFC's examples, a second implementation, random pairs from tricky pieces, round trips, normalisation classes with equal and different spellings, a reference in another language, and planted bugs.
9. **How is this like LeetCode 71 (Simplify Path)?** Same stack idea for `.` and `..`, but URLs keep a trailing `/` after a final `.` or `..`, keep empty segments (`a//b`), and only touch the path.
10. **What's an open redirect, and how does resolving help?** `?next=//evil.example` resolves to another host; resolve first, then check the host.

## 15. Scenario-based questions
1. **"Our crawler fetches `/b/c/d;p/g` and gets 404s."** It kept the base's last segment; merge must cut after the last `/`.
2. **"Two crawl workers both downloaded the same page."** One saw `HTTP://Shop.in:80/a`, the other `http://shop.in/a`; normalise before the seen-set check.
3. **"After normalising, `/files/a%2Fb` and `/files/a/b` collided."** The normaliser decoded `%2F`; decode only unreserved characters.
4. **"Pagination links `?page=2` jumped to the site root."** The code used `java.net.URI.resolve`, which drops the last segment for `?y` (RFC 2396); resolve per RFC 3986.
5. **"A redirect after login went to another site."** The `next` value was `//evil.example`; resolve and compare the host with an allow-list.
6. **"In Istanbul our URL check fails for `HTTP://`."** `toLowerCase()` used the Turkish locale; use `Locale.ROOT`.

## 16. Quick revision
- Five parts; `null` = undefined, `""` = empty.
- Scheme → take all; `//` → keep only the base scheme; empty path → keep base path (and base query unless the link has one); else merge + dots.
- Fragment always from the link.
- Merge: base path up to the last `/` (or `/` if the base is just an authority).
- Dots: rules A–E; never above the root; path only.
- Normalise: case, hex, unreserved, dots, default port, `/`; never `%2F`, never the path's case.

**Practice:** [day-117-practice-problems.md](day-117-practice-problems.md) has 3 estimates, 3 design questions with model answers, and 6 Java problems: the five parts, `remove_dot_segments`, resolving a reference, normalising for comparison, a crawler's seen-set, and checking a redirect target.
