# Backend Day 111: How `java.net.URI` Works Inside (a URI is split into **five parts**: scheme, authority, path, query, fragment; a relative reference like `../x?y` is turned into a full URI by a fixed **resolution algorithm** that merges paths and removes `.` and `..` segments; `java.net.URI` implements the older **RFC 2396** rules, so on some inputs it gives different answers from **RFC 3986**, which browsers and Python follow more closely)

**Goal:**
- Split any URI into its parts by hand, and know which getters return **raw** (still percent-encoded) and which return **decoded** text.
- Resolve a relative reference against a base exactly as RFC 3986 section 5.2 says: the transform, the path merge, `remove_dot_segments`, and recomposition.
- Know where `URI.resolve`, `normalize` and `relativize` differ from RFC 3986, from this run: 6 of the RFC's 42 examples, and 2,007 of 6,000 random pairs.
- Know `URI.equals` rules (case-insensitive scheme and host and `%xx` hex, case-sensitive path, no default ports) and the quoting rules of the multi-argument constructors versus `URLEncoder`.
- Know the costs on this box: about 477–504 ns to parse a 69-character URL, 97–105 ns for `URI.resolve`, 111–116 ns for `URLEncoder.encode` of a short value.
- Ready for: "What are the parts of a URL?", "How does a browser resolve `../img.png`?", "Why did `URI.resolve("")` drop my query?", "getPath or getRawPath?", "URLEncoder or URI for a query parameter?", "Are these two URLs equal?".

**Run:** `javac URILab.java && java URILab` on JDK 21 (under a second: one URL parsed by my parser and by `URI`, the 42 RFC 3986 examples, 6,000 random pairs, `normalize`/`relativize`/`equals`/quoting, and 9 planted resolver bugs). `java URILab DIR` also writes the pairs, the RFC table and each bug's outputs for `xcheck.py`. The timed part uses the lab's resolver: `javac URILab.java URITimed.java && java URITimed` (about 7 s).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- **The source of the rules:** RFC 3986 (2005) sections 3, 5.2, 5.3 and the examples in 5.4, written here **from my knowledge of them, without opening the RFC on this run**; `java.net.URI`'s Javadoc says it follows RFC 2396 with some RFC 2732/3986 changes, which is also from memory. What makes the table trustworthy here: my resolver gives all 42 expected answers, an independent Python resolver gives all 42, and Python's `urljoin` gives 41 (the one difference is its documented non-strict handling of `http:g`).
- `URILab` printed the same output on 6 runs (md5 `7a71f026`), and the pasted output is a 7th.
- **Checks inside the lab:** my resolver must give all 42 RFC answers; on 6,000 random (base, reference) pairs every result must be absolute, contain no `.` or `..` segment, and come back unchanged when resolved again (against its own base and against an unrelated one); every difference from `URI.resolve` is counted and explained by a rule. **9 planted bugs** in my resolver must each break an RFC example or change random results.
- **Checked by a separate program:** `xcheck.py` resolves the same 42 examples and 6,000 pairs with Python's `urllib.parse.urljoin` and with its own resolver (paths as lists of segments on a stack, not the RFC's string loop): 0 differences from my Java results; it groups `urljoin`'s 859 differences by cause; and it re-implements the 9 planted bugs, whose outputs equal the lab's dumped outputs on all 6,000 lines each (section 3).
- `URITimed`'s numbers are ranges over 7 runs (6 plus the one pasted).
- **What I changed after a run:** the lab's first run had one catch-all "other" group of 383 `URI.resolve` differences; I added the "empty segments collapsed" rule, which explains 351 of them (the remaining 32 are an empty segment next to `..`), and I dropped a needless condition from the dot-segment check (still 0). In `xcheck.py`, my first Python models of two planted bugs were wrong, not the lab: `MERGE_EMPTY_BASE_NO_SLASH` matched 5,940 of 6,000 lines (my stack version didn't reproduce that the RFC loop leaves a `/` when `..` removes a relative path's first segment) and `TRAILING_DOT_DROPS_SLASH` matched 5,993 (wrong on `//.`); after fixing both models they match 6,000/6,000. I also split `urljoin`'s differences into named causes after looking at examples. In the timed program I corrected two labels (the URL is 69 characters, the encoded value 19) and re-ran all 6 runs.

**What you'll be able to do after this:**
- Write a URI splitter and the RFC 3986 resolver (about 60 lines) from memory.
- Predict `URI.resolve`, `normalize`, `relativize` and `equals` on tricky input.
- Choose the right encoding call for paths, query values and form bodies.

---

## 1. Simple explanation
A URI is like a **postal address with optional notes**:

```text
  http :// user@example.com:8080 /a/b/../c;p%20q ? x=1&y=%C3%A9 # top
  \__/     \__________________/ \_____________/   \___________/   \_/
 scheme         authority            path             query      fragment
          (userinfo @ host : port)
```

1. **Splitting** (RFC 3986 appendix B) never needs to know the scheme: everything after the first `#` is the fragment, then everything after the first `?` is the query, then a scheme is the part before the first `:` **if** it comes before any `/` and looks like a scheme, then `//` starts an authority that ends at the next `/`, and the rest is the path. Each part is either **undefined** (absent) or a string, possibly empty: `http://a/b?` has an **empty** query, `http://a/b` has **none**, and the difference matters.
2. **Percent-encoding:** characters that can't appear literally are written as `%` and two hex digits of each UTF-8 byte: space is `%20`, `é` is `%C3%A9`. `URI.getRawPath()` returns the text as written; `getPath()` returns it **decoded** (`;p q`). Decoding too early breaks things: a `%2F` inside a path segment is data, not a separator.
3. **Resolution** (RFC 3986 section 5.2) turns a reference into a full URI, given the base (the page's own URI):
   - The reference has a scheme: it's already absolute; just remove dot segments.
   - It starts with `//`: take only the base's scheme.
   - It is empty or only `?query`: keep the base's path (and its query, unless the reference brings one).
   - It starts with `/`: keep the base's scheme and authority, use this path.
   - Otherwise **merge**: the base path up to and including its last `/`, then the reference (`d;p` is dropped from `/b/c/d;p` and `g` is appended: `/b/c/g`).
   - Then **remove dot segments**: `.` means "here", `..` means "go up one", never above the root. The fragment always comes from the reference.
4. **`java.net.URI` is older:** it implements RFC 2396 (1998). On the RFC 3986 examples it differed on 6 of 42: `""` gave `http://a/b/c/` (the RFC: the base itself), `?y` gave `http://a/b/c/?y` (the RFC: `http://a/b/c/d;p?y`), and `..` above the root and dot segments in absolute paths were **kept** (`http://a/../g` instead of `http://a/g`). On 6,000 random pairs it differed 2,007 times. Python's `urljoin` also differs (859 times), for other reasons. If two services must agree on a link, they must use the same rules.
5. **`normalize()`** removes `.` and `..` but keeps a leading `..` it can't resolve (`a/b/../../../c` → `../c`, and also `http://h/a/../../b` → `http://h/../b`); **`relativize()`** only strips a prefix: it never produces `..`, so `http://h/a/x` against `http://h/a/b/` comes back unchanged.

## 2. Key definitions
| Term | Meaning |
|---|---|
| **URI / URL** | A URI identifies a resource; a URL is a URI that also says how to reach it (`http:`, `ftp:`). `java.net.URL` is a different, older class that can open connections |
| **Scheme** | `http`, `mailto`, `urn`, …: letters, digits, `+`, `-`, `.`, starting with a letter; case-insensitive |
| **Authority** | `userinfo@host:port` after `//`; `URI` tries to read it as a **server-based** authority (a valid host name) and falls back to **registry-based** (host `null`) if it can't, as with `my_host` |
| **Path / query / fragment** | The hierarchical part; the part after `?`; the part after `#`, which never goes to the server |
| **Opaque URI** | Absolute with no `/` after the scheme's colon, like `mailto:ann@example.com`: no path or query of its own in `URI`'s view |
| **Relative reference** | A URI without a scheme (`../g`, `?y`, `//host/p`), meaningful only with a base |
| **Dot segment** | A path segment that is exactly `.` or `..` (`.g` and `g..` are normal names) |
| **Percent-encoding** | `%HH` for each byte of a character's UTF-8 encoding; hex is case-insensitive |
| **Raw vs decoded** | `getRawPath()` keeps `%HH`; `getPath()` decodes it |
| **RFC 2396 / RFC 3986** | The 1998 and 2005 URI standards; RFC 3986 rewrote resolution (and fixed `""`, `?y` and `..` above the root) |

## 3. The program: an RFC 3986 parser and resolver next to `java.net.URI`
```java
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

// How java.net.URI works inside, next to a small RFC 3986 parser and resolver written from the RFC's algorithm.
// java.net.URI follows the older RFC 2396 (with a few RFC 3986 touches); the lab shows where the two give different answers.
public class URILab {
    enum Bug { NONE, NO_DOTS_ON_ABSOLUTE_PATH, MERGE_KEEPS_LAST_SEGMENT, MERGE_EMPTY_BASE_NO_SLASH, EMPTY_PATH_IGNORES_QUERY,
               QUERY_INHERITED_WITH_PATH, FRAGMENT_INHERITED, DOTDOT_ABOVE_ROOT_KEPT, TRAILING_DOT_DROPS_SLASH, AUTHORITY_REF_KEEPS_PATH }
    static Bug bug = Bug.NONE;

    // the five parts; null = undefined (absent), "" = present but empty (a "?" with nothing after it is a defined, empty query)
    record Ref(String scheme, String authority, String path, String query, String fragment) {}

    // RFC 3986 appendix B, written as index arithmetic instead of the regular expression
    static Ref parse(String s) {
        String frag = null, query = null, scheme = null, auth = null;
        int h = s.indexOf('#'); if (h >= 0) { frag = s.substring(h + 1); s = s.substring(0, h); }
        int q = s.indexOf('?'); if (q >= 0) { query = s.substring(q + 1); s = s.substring(0, q); }
        int c = s.indexOf(':');
        if (c > 0 && s.indexOf('/') < 0 | s.indexOf('/') > c && validScheme(s.substring(0, c))) { scheme = s.substring(0, c); s = s.substring(c + 1); }
        if (s.startsWith("//")) { int e = s.indexOf('/', 2); if (e < 0) e = s.length(); auth = s.substring(2, e); s = s.substring(e); }
        return new Ref(scheme, auth, s, query, frag);
    }
    static boolean validScheme(String s) {
        if (s.isEmpty() || !Character.isLetter(s.charAt(0)) || s.charAt(0) > 127) return false;
        for (char ch : s.toCharArray()) if (!(ch < 128 && (Character.isLetterOrDigit(ch) || ch == '+' || ch == '-' || ch == '.'))) return false;
        return true;
    }
    static String recompose(Ref r) {                                          // RFC 3986 section 5.3
        StringBuilder sb = new StringBuilder();
        if (r.scheme() != null) sb.append(r.scheme()).append(':');
        if (r.authority() != null) sb.append("//").append(r.authority());
        sb.append(r.path());
        if (r.query() != null) sb.append('?').append(r.query());
        if (r.fragment() != null) sb.append('#').append(r.fragment());
        return sb.toString();
    }
    // RFC 3986 section 5.2.4: walk the input, moving segments to the output and undoing them on ".."
    static String removeDots(String in) {
        StringBuilder out = new StringBuilder();
        while (!in.isEmpty()) {
            if (in.startsWith("../")) in = in.substring(3);
            else if (in.startsWith("./")) in = in.substring(2);
            else if (in.startsWith("/./")) in = in.substring(2);
            else if (in.equals("/.")) in = bug == Bug.TRAILING_DOT_DROPS_SLASH ? "" : "/";
            else if (in.startsWith("/../") || in.equals("/..")) {
                in = in.length() == 3 ? "/" : in.substring(3);
                int cut = out.lastIndexOf("/");
                if (bug == Bug.DOTDOT_ABOVE_ROOT_KEPT && out.length() == 0) out.append("/..");
                else out.setLength(Math.max(cut, 0));                          // drop the last segment and its "/"
            }
            else if (in.equals(".") || in.equals("..")) in = "";
            else { int e = in.indexOf('/', in.startsWith("/") ? 1 : 0); if (e < 0) e = in.length(); out.append(in, 0, e); in = in.substring(e); }
        }
        return out.toString();
    }
    static String merge(Ref base, String path) {                              // RFC 3986 section 5.2.3
        if (base.authority() != null && base.path().isEmpty()) return (bug == Bug.MERGE_EMPTY_BASE_NO_SLASH ? "" : "/") + path;
        if (bug == Bug.MERGE_KEEPS_LAST_SEGMENT) return base.path() + "/" + path;
        int i = base.path().lastIndexOf('/');
        return i < 0 ? path : base.path().substring(0, i + 1) + path;
    }
    static String resolve(String baseS, String refS) {                        // RFC 3986 section 5.2.2, strict (a scheme in the reference wins)
        Ref b = parse(baseS), r = parse(refS);
        String sc, au, pa, qu;
        if (r.scheme() != null) { sc = r.scheme(); au = r.authority(); pa = removeDots(r.path()); qu = r.query(); }
        else {
            if (r.authority() != null) { au = r.authority(); pa = bug == Bug.AUTHORITY_REF_KEEPS_PATH && r.path().isEmpty() ? b.path() : removeDots(r.path()); qu = r.query(); }
            else {
                if (r.path().isEmpty()) { pa = b.path(); qu = r.query() != null && bug != Bug.EMPTY_PATH_IGNORES_QUERY ? r.query() : b.query(); }
                else {
                    if (r.path().startsWith("/")) pa = bug == Bug.NO_DOTS_ON_ABSOLUTE_PATH ? r.path() : removeDots(r.path());
                    else pa = removeDots(merge(b, r.path()));
                    qu = r.query() == null && bug == Bug.QUERY_INHERITED_WITH_PATH ? b.query() : r.query();
                }
                au = b.authority();
            }
            sc = b.scheme();
        }
        String fr = r.fragment() == null && bug == Bug.FRAGMENT_INHERITED ? b.fragment() : r.fragment();
        return recompose(new Ref(sc, au, pa, qu, fr));
    }

    static final String BASE = "http://a/b/c/d;p?q";
    static final String[][] RFC = {                                           // RFC 3986 section 5.4.1 (normal) and 5.4.2 (abnormal)
        {"g:h", "g:h"}, {"g", "http://a/b/c/g"}, {"./g", "http://a/b/c/g"}, {"g/", "http://a/b/c/g/"}, {"/g", "http://a/g"}, {"//g", "http://g"},
        {"?y", "http://a/b/c/d;p?y"}, {"g?y", "http://a/b/c/g?y"}, {"#s", "http://a/b/c/d;p?q#s"}, {"g#s", "http://a/b/c/g#s"},
        {"g?y#s", "http://a/b/c/g?y#s"}, {";x", "http://a/b/c/;x"}, {"g;x", "http://a/b/c/g;x"}, {"g;x?y#s", "http://a/b/c/g;x?y#s"},
        {"", "http://a/b/c/d;p?q"}, {".", "http://a/b/c/"}, {"./", "http://a/b/c/"}, {"..", "http://a/b/"}, {"../", "http://a/b/"},
        {"../g", "http://a/b/g"}, {"../..", "http://a/"}, {"../../", "http://a/"}, {"../../g", "http://a/g"},
        {"../../../g", "http://a/g"}, {"../../../../g", "http://a/g"}, {"/./g", "http://a/g"}, {"/../g", "http://a/g"}, {"g.", "http://a/b/c/g."},
        {".g", "http://a/b/c/.g"}, {"g..", "http://a/b/c/g.."}, {"..g", "http://a/b/c/..g"}, {"./../g", "http://a/b/g"}, {"./g/.", "http://a/b/c/g/"},
        {"g/./h", "http://a/b/c/g/h"}, {"g/../h", "http://a/b/c/h"}, {"g;x=1/./y", "http://a/b/c/g;x=1/y"}, {"g;x=1/../y", "http://a/b/c/y"},
        {"g?y/./x", "http://a/b/c/g?y/./x"}, {"g?y/../x", "http://a/b/c/g?y/../x"}, {"g#s/./x", "http://a/b/c/g#s/./x"},
        {"g#s/../x", "http://a/b/c/g#s/../x"}, {"http:g", "http:g"} };

    static String jdkResolve(String base, String ref) { try { return new URI(base).resolve(new URI(ref)).toString(); } catch (Exception e) { return "error: " + e.getClass().getSimpleName(); } }

    // random (base, reference) pairs: bases are absolute http URIs without dot segments, references mix every form
    static final String[] SEG = { "g", "h", "..", ".", "", "x;y", "b", "e.f" };
    static String segs(Random r, int max) { int n = r.nextInt(max + 1); StringJoiner j = new StringJoiner("/"); for (int i = 0; i < n; i++) j.add(SEG[r.nextInt(SEG.length)]); return j.toString(); }
    static String randBase(Random r) {
        String[] au = { "a", "a:8080", "u@a", "a.example" }; StringBuilder sb = new StringBuilder("http://").append(au[r.nextInt(au.length)]);
        int n = r.nextInt(4); String[] bs = { "b", "c", "d;p", "e", "f.g" };
        for (int i = 0; i < n; i++) sb.append('/').append(bs[r.nextInt(bs.length)]);
        if (n > 0 && r.nextInt(4) == 0) sb.append('/');
        if (r.nextInt(2) == 0) sb.append("?q"); if (r.nextInt(5) == 0) sb.append("#f");
        return sb.toString();
    }
    static String randRef(Random r) {
        int k = r.nextInt(10); String s;
        if (k == 0) s = "";
        else if (k == 1) s = "/" + segs(r, 4);
        else if (k == 2) s = "//g" + (r.nextBoolean() ? "" : "/" + segs(r, 3));
        else if (k == 3) s = "ftp://h/" + segs(r, 3);
        else s = segs(r, 5);
        if (s.startsWith("//") && k != 2) s = "." + s;                        // a path starting with // would read as an authority
        if (k >= 4 && s.contains(":")) s = "./" + s;
        if (r.nextInt(3) == 0) s += "?y"; if (r.nextInt(4) == 0) s += "#s";
        return s;
    }
    static boolean hasDotSegment(String path) { for (String seg : path.split("/", -1)) if (seg.equals(".") || seg.equals("..")) return true; return false; }
    static String kind(String base, String ref, String mine, String jdk) {     // why URI.resolve differs, by the first rule that explains it
        Ref r = parse(ref);
        if (jdk.startsWith("error")) return "URI.resolve threw";
        if (r.scheme() == null && r.authority() == null && r.path().isEmpty() && r.query() == null) return "empty reference (or fragment only)";
        if (r.scheme() == null && r.authority() == null && r.path().isEmpty()) return "query-only reference";
        if (parse(jdk).path().startsWith("/..") || parse(jdk).path().equals("..")) return "'..' above the root kept";
        if (hasDotSegment(parse(jdk).path())) return "other dot segments kept";
        if (parse(mine).path().contains("//") && !parse(jdk).path().contains("//")) return "empty segments (//) collapsed";
        return "other (an empty segment next to '..')";
    }

    public static void main(String[] args) throws Exception {
        String dumpDir = args.length > 0 ? args[0] : null;
        System.out.println("1. Parsing http://user@example.com:8080/a/b/../c;p%20q?x=1&y=%C3%A9#top");
        String s = "http://user@example.com:8080/a/b/../c;p%20q?x=1&y=%C3%A9#top"; URI u = new URI(s); Ref m = parse(s);
        System.out.printf("   mine: scheme %s | authority %s | path %s | query %s | fragment %s%n", m.scheme(), m.authority(), m.path(), m.query(), m.fragment());
        System.out.printf("   URI : scheme %s | authority %s | userInfo %s | host %s | port %d | rawPath %s | rawQuery %s | fragment %s%n", u.getScheme(), u.getRawAuthority(), u.getUserInfo(), u.getHost(), u.getPort(), u.getRawPath(), u.getRawQuery(), u.getRawFragment());
        System.out.printf("   decoded getters: getPath %s | getQuery %s; isAbsolute %b, isOpaque %b; normalize() -> %s%n", u.getPath(), u.getQuery(), u.isAbsolute(), u.isOpaque(), u.normalize());
        URI op = new URI("mailto:ann@example.com?subject=hi");
        System.out.printf("   mailto:ann@example.com?subject=hi -> opaque %b, schemeSpecificPart %s, path %s, query %s%n", op.isOpaque(), op.getSchemeSpecificPart(), op.getPath(), op.getQuery());
        URI nohost = new URI("http://my_host:80/x");
        System.out.printf("   http://my_host:80/x -> host %s, authority %s (an underscore isn't allowed in a hostname, so URI falls back to a registry-based authority)%n", nohost.getHost(), nohost.getAuthority());
        for (String bad : new String[] { "http://a b/c", "http://a/%zz", "http://a/[x]" })
            try { new URI(bad); System.out.println("   " + bad + " -> accepted"); } catch (URISyntaxException e) { System.out.printf("   %-14s -> URISyntaxException at index %d: %s%n", bad, e.getIndex(), e.getReason()); }

        System.out.println("2. The 42 examples of RFC 3986 section 5.4, base " + BASE);
        int mineOk = 0, jdkOk = 0; List<String> diff = new ArrayList<>();
        for (String[] e : RFC) { String a = resolve(BASE, e[0]), j = jdkResolve(BASE, e[0]); if (a.equals(e[1])) mineOk++; if (j.equals(e[1])) jdkOk++; else diff.add(String.format("\"%s\" -> %s (RFC 3986: %s)", e[0], j, e[1])); }
        System.out.printf("   mine equal to the RFC: %d/42; URI.resolve equal: %d/42; where URI.resolve differs:%n", mineOk, jdkOk);
        for (String d : diff) System.out.println("     " + d);

        System.out.println("3. 6,000 random (base, reference) pairs");
        Random r = new Random(11100); String[][] pairs = new String[6000][]; for (int i = 0; i < 6000; i++) pairs[i] = new String[] { randBase(r), randRef(r) };
        String[] correct = new String[6000]; int notAbs = 0, dots = 0, notIdem = 0, jdkDiff = 0; Map<String, Integer> kinds = new TreeMap<>(); Map<String, String> ex = new TreeMap<>();
        for (int i = 0; i < 6000; i++) {
            String t = correct[i] = resolve(pairs[i][0], pairs[i][1]); Ref tr = parse(t);
            if (tr.scheme() == null) notAbs++;
            if (hasDotSegment(tr.path())) dots++;
            if (!resolve(pairs[i][0], t).equals(t) || !resolve("http://zz/yy?w", t).equals(t)) notIdem++;
            String j = jdkResolve(pairs[i][0], pairs[i][1]);
            if (!j.equals(t)) { jdkDiff++; String k = kind(pairs[i][0], pairs[i][1], t, j); kinds.merge(k, 1, Integer::sum); ex.putIfAbsent(k, pairs[i][0] + " + \"" + pairs[i][1] + "\": URI " + j + ", RFC 3986 " + t); }
        }
        System.out.printf("   mine: results not absolute %d, dot segments left %d, resolving the result again changes it %d%n", notAbs, dots, notIdem);
        System.out.printf("   URI.resolve differs on %,d of 6,000:%n", jdkDiff);
        for (var e : kinds.entrySet()) System.out.printf("     %-36s %,5d  e.g. %s%n", e.getKey(), e.getValue(), ex.get(e.getKey()));
        if (dumpDir != null) try (PrintWriter pw = new PrintWriter(new FileWriter(dumpDir + "/rfc.txt"))) { for (String[] e : RFC) pw.println(e[0] + "\t" + e[1]); }
        if (dumpDir != null) try (PrintWriter pw = new PrintWriter(new FileWriter(dumpDir + "/pairs.txt"))) { for (int i = 0; i < 6000; i++) pw.println(pairs[i][0] + "\t" + pairs[i][1] + "\t" + correct[i]); }

        System.out.println("4. normalize, relativize, equality, quoting");
        for (String n : new String[] { "a/b/../../../c", "/a/./b/../c/", "http://h/a/../../b", "a:b/../c", "./a:b" }) System.out.printf("   normalize %-20s -> %s%n", n, new URI(n).normalize());
        String[][] rel = { { "http://h/a/b/", "http://h/a/b/c/d" }, { "http://h/a/b/", "http://h/a/x" }, { "http://h/a/b", "http://h/a/b/c" }, { "http://h/a/", "http://H/a/c" } };
        for (String[] p : rel) System.out.printf("   relativize %s against %s -> %s%n", p[1], p[0], new URI(p[0]).relativize(new URI(p[1])));
        String[][] eq = { { "HTTP://Example.COM/a", "http://example.com/a" }, { "http://h/A", "http://h/a" }, { "http://h/%7e", "http://h/%7E" }, { "http://h/%7E", "http://h/~" }, { "http://h:80/", "http://h/" } };
        for (String[] p : eq) System.out.printf("   %-22s equals %-22s %-5b (same hashCode %b)%n", p[0], p[1], new URI(p[0]).equals(new URI(p[1])), new URI(p[0]).hashCode() == new URI(p[1]).hashCode());
        URI q = new URI("http", "h", "/a b/é?#", "k=v w&ü", "f g");
        System.out.println("   new URI(\"http\", \"h\", \"/a b/é?#\", \"k=v w&ü\", \"f g\") -> " + q + " ; toASCIIString " + q.toASCIIString() + " ; getPath " + q.getPath());
        System.out.println("   URLEncoder.encode(\"a b/é?&=+\", UTF_8) -> " + URLEncoder.encode("a b/é?&=+", StandardCharsets.UTF_8) + " ; URLDecoder.decode(\"a+b%20c\") -> " + URLDecoder.decode("a+b%20c", StandardCharsets.UTF_8));

        System.out.println("5. Planted bugs in my resolver (each must break an RFC example or change random results):");
        int caught = 0;
        for (Bug b : Bug.values()) {
            if (b == Bug.NONE) continue; bug = b;
            int rfcBad = 0; for (String[] e : RFC) if (!resolve(BASE, e[0]).equals(e[1])) rfcBad++;
            int rnd = 0; String[] outB = new String[6000]; for (int i = 0; i < 6000; i++) { outB[i] = resolve(pairs[i][0], pairs[i][1]); if (!outB[i].equals(correct[i])) rnd++; }
            if (dumpDir != null) try (PrintWriter pw = new PrintWriter(new FileWriter(dumpDir + "/" + b + ".txt"))) { for (String o : outB) pw.println(o); }
            boolean got = rfcBad + rnd > 0; caught += got ? 1 : 0;
            System.out.printf("   %-26s RFC examples wrong %2d/42; random results changed %,5d%s%n", b, rfcBad, rnd, got ? "" : "  NOT CAUGHT");
        }
        bug = Bug.NONE;
        System.out.println("   " + caught + "/" + (Bug.values().length - 1) + " planted bugs caught");
    }
}
```

Real output (JDK 21):

```text
1. Parsing http://user@example.com:8080/a/b/../c;p%20q?x=1&y=%C3%A9#top
   mine: scheme http | authority user@example.com:8080 | path /a/b/../c;p%20q | query x=1&y=%C3%A9 | fragment top
   URI : scheme http | authority user@example.com:8080 | userInfo user | host example.com | port 8080 | rawPath /a/b/../c;p%20q | rawQuery x=1&y=%C3%A9 | fragment top
   decoded getters: getPath /a/b/../c;p q | getQuery x=1&y=é; isAbsolute true, isOpaque false; normalize() -> http://user@example.com:8080/a/c;p%20q?x=1&y=%C3%A9#top
   mailto:ann@example.com?subject=hi -> opaque true, schemeSpecificPart ann@example.com?subject=hi, path null, query null
   http://my_host:80/x -> host null, authority my_host:80 (an underscore isn't allowed in a hostname, so URI falls back to a registry-based authority)
   http://a b/c   -> URISyntaxException at index 8: Illegal character in authority
   http://a/%zz   -> URISyntaxException at index 9: Malformed escape pair
   http://a/[x]   -> URISyntaxException at index 9: Illegal character in path
2. The 42 examples of RFC 3986 section 5.4, base http://a/b/c/d;p?q
   mine equal to the RFC: 42/42; URI.resolve equal: 36/42; where URI.resolve differs:
     "?y" -> http://a/b/c/?y (RFC 3986: http://a/b/c/d;p?y)
     "" -> http://a/b/c/ (RFC 3986: http://a/b/c/d;p?q)
     "../../../g" -> http://a/../g (RFC 3986: http://a/g)
     "../../../../g" -> http://a/../../g (RFC 3986: http://a/g)
     "/./g" -> http://a/./g (RFC 3986: http://a/g)
     "/../g" -> http://a/../g (RFC 3986: http://a/g)
3. 6,000 random (base, reference) pairs
   mine: results not absolute 0, dot segments left 0, resolving the result again changes it 0
   URI.resolve differs on 2,007 of 6,000:
     '..' above the root kept               402  e.g. http://a:8080/c/c?q#f + "/..#s": URI http://a:8080/..#s, RFC 3986 http://a:8080/#s
     empty reference (or fragment only)     501  e.g. http://a/b/c/b?q + "": URI http://a/b/c/, RFC 3986 http://a/b/c/b?q
     empty segments (//) collapsed          351  e.g. http://a:8080/d;p?q + ".//x;y?y": URI http://a:8080/x;y?y, RFC 3986 http://a:8080//x;y?y
     other (an empty segment next to '..')    32  e.g. http://a.example/f.g/f.g + "x;y/g//../e.f": URI http://a.example/f.g/x;y/e.f, RFC 3986 http://a.example/f.g/x;y/g/e.f
     other dot segments kept                448  e.g. http://a.example/f.g/f.g#f + "/x;y/./b/h": URI http://a.example/x;y/./b/h, RFC 3986 http://a.example/x;y/b/h
     query-only reference                   273  e.g. http://a.example/b/e?q#f + "?y": URI http://a.example/b/?y, RFC 3986 http://a.example/b/e?y
4. normalize, relativize, equality, quoting
   normalize a/b/../../../c       -> ../c
   normalize /a/./b/../c/         -> /a/c/
   normalize http://h/a/../../b   -> http://h/../b
   normalize a:b/../c             -> a:b/../c
   normalize ./a:b                -> ./a:b
   relativize http://h/a/b/c/d against http://h/a/b/ -> c/d
   relativize http://h/a/x against http://h/a/b/ -> http://h/a/x
   relativize http://h/a/b/c against http://h/a/b -> c
   relativize http://H/a/c against http://h/a/ -> http://H/a/c
   HTTP://Example.COM/a   equals http://example.com/a   true  (same hashCode true)
   http://h/A             equals http://h/a             false (same hashCode false)
   http://h/%7e           equals http://h/%7E           true  (same hashCode true)
   http://h/%7E           equals http://h/~             false (same hashCode false)
   http://h:80/           equals http://h/              false (same hashCode false)
   new URI("http", "h", "/a b/é?#", "k=v w&ü", "f g") -> http://h/a%20b/é%3F%23?k=v%20w&ü#f%20g ; toASCIIString http://h/a%20b/%C3%A9%3F%23?k=v%20w&%C3%BC#f%20g ; getPath /a b/é?#
   URLEncoder.encode("a b/é?&=+", UTF_8) -> a+b%2F%C3%A9%3F%26%3D%2B ; URLDecoder.decode("a+b%20c") -> a b c
5. Planted bugs in my resolver (each must break an RFC example or change random results):
   NO_DOTS_ON_ABSOLUTE_PATH   RFC examples wrong  2/42; random results changed   312
   MERGE_KEEPS_LAST_SEGMENT   RFC examples wrong 31/42; random results changed 1,917
   MERGE_EMPTY_BASE_NO_SLASH  RFC examples wrong  0/42; random results changed   587
   EMPTY_PATH_IGNORES_QUERY   RFC examples wrong  1/42; random results changed   463
   QUERY_INHERITED_WITH_PATH  RFC examples wrong 31/42; random results changed 1,130
   FRAGMENT_INHERITED         RFC examples wrong  0/42; random results changed   889
   DOTDOT_ABOVE_ROOT_KEPT     RFC examples wrong  2/42; random results changed   391
   TRAILING_DOT_DROPS_SLASH   RFC examples wrong  2/42; random results changed   487
   AUTHORITY_REF_KEEPS_PATH   RFC examples wrong  1/42; random results changed   241
   9/9 planted bugs caught
```

**The Python re-check** (`xcheck.py`): `java URILab DIR` writes the RFC table, the 6,000 pairs with my results, and each planted bug's 6,000 outputs; Python resolves everything twice (with `urljoin` and with its own resolver) and models every bug:

```python
# Independent check of URILab (java URILab DIR): Python's urllib.parse.urljoin and my own Python resolver (paths as
# lists of segments, not the RFC's string-walking loop) resolve the same 6,000 random pairs and the RFC's 42 examples;
# then the 9 planted bugs are re-implemented here and must produce the lab's dumped outputs line for line.
import sys, os
from urllib.parse import urljoin
d = sys.argv[1]
def split(s):                                   # -> scheme, authority, path, query, fragment (None = undefined)
    sc = au = q = f = None
    if '#' in s: s, f = s.split('#', 1)
    if '?' in s: s, q = s.split('?', 1)
    head = s.split('/', 1)[0]
    if ':' in head and head[0].isalpha() and all(c.isalnum() or c in '+-.' for c in head.split(':', 1)[0]): sc, s = s.split(':', 1)
    if s.startswith('//'): rest = s[2:]; au, s = (rest.split('/', 1)[0], '/' + rest.split('/', 1)[1]) if '/' in rest else (rest, '')
    return sc, au, s, q, f
def dots(path, bug=None):                       # segments on a stack
    if path == '': return ''
    absolute = path.startswith('/'); segs = path.split('/')[1:] if absolute else path.split('/'); out = []
    for i, g in enumerate(segs):
        last = i == len(segs) - 1
        if g == '.':
            if last: out.append('')
        elif g == '..':
            if out:
                out.pop()
                if not out and not absolute: absolute = True     # the RFC loop: popping a relative path's first segment leaves "/..." behind
            elif bug == 'DOTDOT_ABOVE_ROOT_KEPT' and absolute: out.append('..')
            if last: out.append('')
        else: out.append(g)
    res = ('/' if absolute else '') + '/'.join(out)
    if bug == 'TRAILING_DOT_DROPS_SLASH' and absolute and segs[-1] == '.': res = res[:-1]   # the "/" a final "." leaves is dropped
    return res
def resolve(base, ref, bug=None):
    B, R = split(base), split(ref)
    if R[0] is not None: T = [R[0], R[1], dots(R[2], bug), R[3]]
    elif R[1] is not None: T = [B[0], R[1], B[2] if bug == 'AUTHORITY_REF_KEEPS_PATH' and R[2] == '' else dots(R[2], bug), R[3]]
    elif R[2] == '': T = [B[0], B[1], B[2], B[3] if R[3] is None or bug == 'EMPTY_PATH_IGNORES_QUERY' else R[3]]
    else:
        if R[2].startswith('/'): p = R[2] if bug == 'NO_DOTS_ON_ABSOLUTE_PATH' else dots(R[2], bug)
        else:
            if B[1] is not None and B[2] == '': m = ('' if bug == 'MERGE_EMPTY_BASE_NO_SLASH' else '/') + R[2]
            elif bug == 'MERGE_KEEPS_LAST_SEGMENT': m = B[2] + '/' + R[2]
            else: m = B[2].rsplit('/', 1)[0] + '/' + R[2] if '/' in B[2] else R[2]
            p = dots(m, bug)
        T = [B[0], B[1], p, B[3] if R[3] is None and bug == 'QUERY_INHERITED_WITH_PATH' else R[3]]
    f = B[4] if R[4] is None and bug == 'FRAGMENT_INHERITED' else R[4]
    return (T[0] + ':' if T[0] is not None else '') + ('//' + T[1] if T[1] is not None else '') + T[2] + ('?' + T[3] if T[3] is not None else '') + ('#' + f if f is not None else '')
RFC = open(os.path.join(d, 'rfc.txt')).read().split('\n')[:-1]
base = 'http://a/b/c/d;p?q'
mine = sum(resolve(base, r) == e for r, e in (l.split('\t') for l in RFC)); py = [(r, urljoin(base, r), e) for r, e in (l.split('\t') for l in RFC)]
print(f'RFC 3986 section 5.4: my Python resolver {mine}/42, urljoin {sum(a == e for _, a, e in py)}/42', *[f'  urljoin("{r}") -> {a} (RFC: {e})' for r, a, e in py if a != e], sep='\n')
P = [l.split('\t') for l in open(os.path.join(d, 'pairs.txt')).read().split('\n')[:-1]]
m1 = sum(resolve(b, r) != t for b, r, t in P); diffs = [(b, r, t, urljoin(b, r)) for b, r, t in P if urljoin(b, r) != t]
print(f'6,000 random pairs: my Python resolver differs from the lab on {m1}; urljoin differs on {len(diffs)}')
kinds = {}
for b, r, t, u in diffs:
    R = split(r)
    if R[0] is not None and R[0] != 'http': k = 'a reference with another scheme is returned unchanged (no dot removal)'
    elif R[1] is not None and R[0] is None: k = 'a //authority reference keeps its dot segments'
    elif r == '': k = "an empty reference keeps the base's fragment"
    elif '//' in split(t)[2] or '//' in split(u)[2]: k = 'empty segments (//) handled differently'
    else: k = "an empty segment next to '..'"
    kinds.setdefault(k, []).append((b, r, t, u))
for k, v in sorted(kinds.items()): print(f'  {k}: {len(v)}, e.g. {v[0][0]} + "{v[0][1]}": urljoin {v[0][3]}, lab {v[0][2]}')
for bug in ['NO_DOTS_ON_ABSOLUTE_PATH', 'MERGE_KEEPS_LAST_SEGMENT', 'MERGE_EMPTY_BASE_NO_SLASH', 'EMPTY_PATH_IGNORES_QUERY', 'QUERY_INHERITED_WITH_PATH',
            'FRAGMENT_INHERITED', 'DOTDOT_ABOVE_ROOT_KEPT', 'TRAILING_DOT_DROPS_SLASH', 'AUTHORITY_REF_KEEPS_PATH']:
    lab = open(os.path.join(d, bug + '.txt')).read().split('\n')[:-1]
    mod = [resolve(b, r, bug) for b, r, _ in P]
    print(f'{bug:26s} model equals the lab line for line: {sum(a == b for a, b in zip(lab, mod)):,}/6,000; changed vs correct: lab {sum(a != t for a, (_, _, t) in zip(lab, P)):,}, model {sum(a != t for a, (_, _, t) in zip(mod, P)):,}')
```

```text
RFC 3986 section 5.4: my Python resolver 42/42, urljoin 41/42
  urljoin("http:g") -> http://a/b/c/g (RFC: http:g)
6,000 random pairs: my Python resolver differs from the lab on 0; urljoin differs on 859
  a //authority reference keeps its dot segments: 119, e.g. http://a:8080/b/c/e + "//g/./h": urljoin http://g/./h, lab http://g/h
  a reference with another scheme is returned unchanged (no dot removal): 198, e.g. http://a:8080/b/e?q + "ftp://h/./..": urljoin ftp://h/./.., lab ftp://h/
  an empty reference keeps the base's fragment: 135, e.g. http://a.example?q#f + "": urljoin http://a.example?q#f, lab http://a.example?q
  an empty segment next to '..': 32, e.g. http://a.example/f.g/f.g + "x;y/g//../e.f": urljoin http://a.example/f.g/x;y/e.f, lab http://a.example/f.g/x;y/g/e.f
  empty segments (//) handled differently: 375, e.g. http://a:8080/d;p?q + ".//x;y?y": urljoin http://a:8080/x;y?y, lab http://a:8080//x;y?y
NO_DOTS_ON_ABSOLUTE_PATH   model equals the lab line for line: 6,000/6,000; changed vs correct: lab 312, model 312
MERGE_KEEPS_LAST_SEGMENT   model equals the lab line for line: 6,000/6,000; changed vs correct: lab 1,917, model 1,917
MERGE_EMPTY_BASE_NO_SLASH  model equals the lab line for line: 6,000/6,000; changed vs correct: lab 587, model 587
EMPTY_PATH_IGNORES_QUERY   model equals the lab line for line: 6,000/6,000; changed vs correct: lab 463, model 463
QUERY_INHERITED_WITH_PATH  model equals the lab line for line: 6,000/6,000; changed vs correct: lab 1,130, model 1,130
FRAGMENT_INHERITED         model equals the lab line for line: 6,000/6,000; changed vs correct: lab 889, model 889
DOTDOT_ABOVE_ROOT_KEPT     model equals the lab line for line: 6,000/6,000; changed vs correct: lab 391, model 391
TRAILING_DOT_DROPS_SLASH   model equals the lab line for line: 6,000/6,000; changed vs correct: lab 487, model 487
AUTHORITY_REF_KEEPS_PATH   model equals the lab line for line: 6,000/6,000; changed vs correct: lab 241, model 241
```

**What the numbers say:**
- **My resolver is right on all 42 RFC examples**, and on the random pairs every result is absolute, has no dot segments and resolves to itself again. Python's own resolver, written differently (a stack of segments), gives the same 6,000 answers.
- **`URI.resolve` follows RFC 2396:** an empty reference gives the base's "directory" (501 random cases), a query-only reference drops the last segment (273), `..` above the root is kept (402), other dot segments in an absolute or network path are kept (448), and empty segments (`//`) get collapsed (351, plus 32 where an empty segment sits next to `..`).
- **`urljoin` has its own differences:** a reference with another scheme comes back unchanged (198: `ftp://h/./..` keeps its dots), a `//authority` reference keeps its dot segments (119), an empty reference returns the base **with its fragment** (135), and it also skips empty segments (375 + 32). It's right on 41 of the 42 RFC examples.
- **Planted bugs:** all 9 change random results; two of them (`MERGE_EMPTY_BASE_NO_SLASH`, `FRAGMENT_INHERITED`) pass all 42 RFC examples, because the RFC's base has a non-empty path and no fragment. **The RFC table alone is not a sufficient test.**
- **Parsing:** `URI` rejects a space (`index 8: Illegal character in authority`), a bad escape (`%zz`) and `[` in a path, with the index of the bad character; `URI.create` throws the same problem as an unchecked `IllegalArgumentException`.

## 4. Timed: what URI work costs
```java
import java.net.*;
import java.nio.charset.StandardCharsets;

// Timings for java.net.URI next to URILab's resolver (times change on every run). Run: javac URILab.java URITimed.java && java URITimed
public class URITimed {
    static long sink;
    interface Job { long run(int i) throws Exception; }
    static double ns(Job j, int n) throws Exception {
        double best = Double.MAX_VALUE;
        for (int rep = 0; rep < 5; rep++) { long t0 = System.nanoTime(); for (int i = 0; i < n; i++) sink += j.run(i); best = Math.min(best, (System.nanoTime() - t0) / (double) n); }
        return best;
    }
    public static void main(String[] args) throws Exception {
        String s = "https://api.example.com:8443/v1/orders/12345/items?page=2&size=50#top";
        String[] refs = { "../customers/7", "?page=3", "/health", "items/9", "./a/./b/../c" };
        URI base = new URI(s); URI[] rr = new URI[refs.length]; for (int i = 0; i < refs.length; i++) rr[i] = new URI(refs[i]);
        URI dotty = new URI("https://h/a/./b/../c/./d/../../e");
        URI esc = new URI("https://h/caf%C3%A9/a%20b/%E2%82%AC");
        int n = 1_000_000;
        System.out.printf("new URI(s) for a 69-character URL: %.0f ns%n", ns(i -> new URI(s).hashCode(), n));
        System.out.printf("URI.getPath() with escapes, called again on the same URI: %.0f ns%n", ns(i -> esc.getPath().length(), n));
        System.out.printf("URI.resolve(relative): %.0f ns%n", ns(i -> base.resolve(rr[i % rr.length]).hashCode(), n));
        System.out.printf("my RFC 3986 resolve (strings in, string out): %.0f ns%n", ns(i -> URILab.resolve(s, refs[i % refs.length]).length(), n));
        System.out.printf("URI.normalize() with dot segments: %.0f ns%n", ns(i -> dotty.normalize().hashCode(), n));
        System.out.printf("URLEncoder.encode of \"café au lait & more\" (19 characters): %.0f ns%n", ns(i -> URLEncoder.encode("café au lait & more", StandardCharsets.UTF_8).length(), n));
        System.out.printf("URLDecoder.decode of the same, encoded: %.0f ns%n", ns(i -> URLDecoder.decode("caf%C3%A9+au+lait+%26+more", StandardCharsets.UTF_8).length(), n));
        System.out.println("(sink " + (sink != 0) + ")");
    }
}
```

Real output (JDK 21):

```text
new URI(s) for a 69-character URL: 504 ns
URI.getPath() with escapes, called again on the same URI: 1 ns
URI.resolve(relative): 105 ns
my RFC 3986 resolve (strings in, string out): 326 ns
URI.normalize() with dot segments: 117 ns
URLEncoder.encode of "café au lait & more" (19 characters): 113 ns
URLDecoder.decode of the same, encoded: 121 ns
(sink true)
```

- **Parsing** a 69-character URL with `new URI(s)` costs 477–504 ns: one pass over the characters, checking each against the allowed set for its part, plus the strings for each part.
- **`getPath()` on a URI with escapes** costs about 1 ns when called again: `URI` decodes once and keeps the decoded string in a field (as I know its source; the measurement agrees).
- **`URI.resolve`** costs 97–105 ns on already-parsed URIs; my string-in, string-out resolver 316–329 ns, because it parses both strings first. **`normalize()`** with several dot segments costs 111–117 ns.
- **`URLEncoder.encode`** of "café au lait & more" costs 111–116 ns and **`URLDecoder.decode`** 118–123 ns: cheap enough to never cache.
- None of this matters next to a network call; what matters is getting the rules right.

## 5. Patterns in production practice
1. **Build URLs with a builder, not string concatenation:** Spring's `UriComponentsBuilder` (or `new URI(scheme, authority, path, query, fragment)`) quotes each part by its own rules. Concatenating user input into a URL is how `?` and `#` in a value cut the URL short.
2. **Encode query values with `URLEncoder.encode(v, UTF_8)`**, which is `application/x-www-form-urlencoded` (space → `+`, `/` → `%2F`); encode **path segments** differently (space → `%20`, `+` stays a literal plus). Mixing them turns `a+b` into `a b` on the other side.
3. **Resolve links the way the consumer will:** a crawler or an HTML rewriter should follow RFC 3986 (what browsers do, per the WHATWG URL standard, as I know it), not `URI.resolve`; for `""` and `?y`, write the RFC branch yourself (the lab's 30 lines) or use a library that follows RFC 3986.
4. **Compare URLs by a canonical form you define:** lower-case scheme and host, remove the default port, decode unreserved `%7E` → `~`, remove dot segments, and decide whether a trailing `/` matters. `URI.equals` does only part of this (section 3: `http://h:80/` and `http://h/` are not equal).
5. **Security checks run after decoding and normalising:** an allow-list check on `/admin` is bypassed by `/x/../admin`, `/%61dmin` or `//admin` if the check sees the raw string and the server sees the normalised one. Check the same form the server routes on.
6. **Open redirects:** a `?next=` parameter must be a **path** you produce or an allow-listed host; `//evil.com` is a network-path reference that resolves to another host.

## 6. Java built-ins used today, explained
- **`new URI(String)`**: parses with the RFC 2396 grammar, throws the checked `URISyntaxException` (`getIndex()`, `getReason()`); **`URI.create(String)`** wraps it in `IllegalArgumentException` for constants.
- **The multi-argument constructors** (`new URI(scheme, authority, path, query, fragment)`, and the one with `userInfo, host, port`) **quote** illegal characters in each part (space → `%20`, `?` and `#` in a path → `%3F`, `%23`) but leave non-ASCII characters as they are; **`toASCIIString()`** encodes those as UTF-8 escapes. They don't quote `&` or `=` in a query: they can't know your parameter boundaries.
- **Getters:** `getScheme`, `getRawAuthority`/`getAuthority`, `getUserInfo`, `getHost` (`null` for registry-based authorities), `getPort` (`-1` if none), `getRawPath`/`getPath`, `getRawQuery`/`getQuery`, `getRawFragment`/`getFragment`, `getSchemeSpecificPart`; `isAbsolute()` (has a scheme), `isOpaque()`.
- **`resolve(URI)`**, **`normalize()`**, **`relativize(URI)`**: RFC 2396 behaviour as shown in section 3; `resolve` returns the argument itself if it is absolute or opaque.
- **`equals` / `hashCode` / `compareTo`:** scheme and host case-insensitive, `%HH` compared case-insensitively, everything else exact; no default-port or `%7E`/`~` normalisation.
- **`URLEncoder.encode(s, UTF_8)` / `URLDecoder.decode(s, UTF_8)`:** the HTML form format; the `Charset` overloads (JDK 10+) avoid the checked `UnsupportedEncodingException` of the `String` overloads.
- **`java.net.URL`:** avoid it for identity: its `equals` and `hashCode` may resolve host names over DNS (a blocking network call); its constructors are deprecated since JDK 20 in favour of `URI.toURL()`.

## 7. Common mistakes
1. **Expecting `URI.resolve("")` or `resolve("?q=2")` to keep the base's last segment:** it follows RFC 2396 (section 3: 501 and 273 random cases differ).
2. **Expecting `normalize()` or `resolve` to remove `..` above the root:** `URI` keeps it (`http://a/../g`).
3. **Using `relativize` to compute `../` links:** it only strips prefixes.
4. **Calling `getPath()` and then splitting on `/`:** a `%2F` inside a segment becomes a separator; split the **raw** path, then decode each segment.
5. **Encoding a path with `URLEncoder`:** spaces become `+`, which a path doesn't decode.
6. **Dropping the difference between "no query" and "empty query"** (`EMPTY_PATH_IGNORES_QUERY` in the lab's bugs).
7. **Merging by appending to the whole base path** (`MERGE_KEEPS_LAST_SEGMENT`: 31 of 42 RFC examples wrong).
8. **Inheriting the base's query or fragment** (`QUERY_INHERITED_WITH_PATH`, `FRAGMENT_INHERITED`).
9. **Comparing URLs with `String.equals`** or with `URL.equals` (DNS lookups).
10. **Checking security rules on the raw string** while the server routes on the normalised path.

## 8. Every-corner checklist
- [ ] Empty reference; fragment-only; query-only; `?` with an empty query; `#` with an empty fragment.
- [ ] `..` above the root; `.` and `..` at the end (trailing `/` kept); `.g`, `g.`, `..g` are ordinary names.
- [ ] A base with an authority and an empty path (`http://a` + `g` → `http://a/g`).
- [ ] Network-path references (`//host/p`) and references with their own scheme.
- [ ] Empty segments (`a//b`): RFC 3986 keeps them; `URI` and `urljoin` collapsed some.
- [ ] A colon in the first segment of a relative path (`./a:b`, so it isn't read as a scheme).
- [ ] Percent escapes: `%2F` in a segment, `%7e` vs `%7E` vs `~`, invalid `%zz`.
- [ ] Non-ASCII characters: `toString` vs `toASCIIString`.
- [ ] Hosts with `_` (registry-based authority, `getHost()` = null), IPv6 literals in `[...]`, ports.
- [ ] Opaque URIs (`mailto:`, `urn:`): no path, `resolve` returns them unchanged.

## 9. Interview questions with answers
1. **What are the parts of a URI?** Scheme, authority (userinfo, host, port), path, query, fragment; the fragment is never sent to the server.
2. **How is a relative URL resolved?** RFC 3986 5.2: by the reference's form (scheme / `//` / empty / absolute path / relative path), merge with the base directory, remove dot segments, fragment from the reference.
3. **What does `remove_dot_segments` do?** Walks the path: `.` is dropped, `..` removes the previous segment, never going above the root; a final `.` or `..` leaves a trailing `/`.
4. **Does `java.net.URI` follow RFC 3986?** Mostly RFC 2396: in this run it differed on 6 of 42 RFC 3986 examples (`""`, `?y`, `..` above root, dot segments in absolute paths).
5. **getPath or getRawPath?** Raw for structure (splitting, re-encoding, signing); decoded only for showing or for a single segment's value.
6. **URLEncoder or URI?** `URLEncoder` for form/query values (`+` for space); URI quoting for paths (`%20`). Never `URLEncoder` for a whole URL.
7. **When are two URIs equal in Java?** Same parts, with case-insensitive scheme, host and `%HH` hex; `http://h:80/` ≠ `http://h/`, `%7E` ≠ `~`.
8. **Why avoid `URL.equals`?** It may do DNS lookups and treats different host names with the same IP as equal.
9. **What is an open redirect, and how does `//evil.com` cause one?** A redirect target taken from input; `//evil.com` is a network-path reference to another host. Allow-list hosts or accept paths only.
10. **How would you test a resolver?** The RFC's 42 examples, random pairs against an independent implementation, invariants (absolute, no dot segments, idempotent), and planted bugs; the RFC table alone missed 2 of the 9 here.

## 10. Scenario-based questions
1. **"Our crawler fetched `http://site/../x` and got 400s."** `URI.resolve`/`normalize` kept `..` above the root; strip leading `..` segments after resolving (RFC 3986 does), or use an RFC 3986 resolver.
2. **"Pagination links lose the page path: `?page=2` goes to `/products/` instead of `/products/list`."** `URI.resolve("?page=2")` drops the last segment (RFC 2396); resolve query-only references yourself.
3. **"A file named `a+b.pdf` downloads as `a b.pdf`."** The path was encoded with `URLEncoder` or decoded with `URLDecoder`; use path encoding (`%2B` or literal `+`) and a path decoder.
4. **"The security filter blocks `/admin` but `/static/../admin` gets through."** The filter checks the raw path; the server normalises. Normalise (and decode) before the check, or check in the same component that routes.
5. **"Cache keys for the same page differ."** `HTTP://Example.com:80/a` vs `http://example.com/a`; define a canonical form (lower case, default port removed, dot segments removed) and key on it.
6. **"After login, users land on a phishing site."** `?next=//evil.example` was used as a redirect target; accept only paths starting with a single `/` and not `//`, or allow-list hosts.

## 11. Practice tasks and quick revision
**Practice:** [day-111-practice-problems.md](day-111-practice-problems.md) has 12 problems: splitting a URI into its five parts, `remove_dot_segments`, the path merge, full RFC 3986 resolution, recomposition, percent-encoding a path segment, strict percent-decoding, form encoding, query-string parsing, authority parsing, a canonical form for comparison, and a safe-redirect check, each with a Java solution checked against Python on 500 inputs.

**Tasks:**
1. Add IPv6 literals (`[2001:db8::1]:8080`) and percent-encoded host names to the lab's parser and compare with `URI.getHost`.
2. Write `relativize` the RFC way (with `../`), and test that resolving its output gives the target back on the 6,000 random pairs.
3. Wrap `URI.resolve` so it gives RFC 3986 answers for `""`, `?y` and `..` above the root, and measure how many of the 2,007 differences remain.
4. Write a URL canonicaliser for cache keys (section 5, point 4) and check it on 10,000 random spellings of the same URL.
5. Compare the lab's resolver with the WHATWG URL rules on backslashes and tabs (browsers treat `\` as `/` in http URLs, as I know them).

**Quick revision:**
- Split: `#` fragment, `?` query, `scheme:`, `//authority`, path; undefined ≠ empty.
- Resolve: scheme → as is; `//` → base scheme; empty → base path (+ base query if none); `/` → base authority; else merge (base up to last `/`) + reference; then remove dot segments; fragment from the reference.
- `URI.resolve` = RFC 2396: `""` and `?y` drop the last segment; `..` above root kept.
- `normalize` keeps leading `..`; `relativize` only strips prefixes.
- Raw for structure, decoded for display; `URLEncoder` for form values only.
- `equals`: scheme/host/`%HH` case-insensitive, path exact, no default ports.
