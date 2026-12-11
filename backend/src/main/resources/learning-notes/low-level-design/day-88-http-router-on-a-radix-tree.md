# Day 88: Design an HTTP Router on a Radix Tree (the part of a web framework that turns `GET /repos/42/stars/7` into the handler `repos.stars.show` with `{id=42, sid=7}`; static text is shared by prefix in a compressed trie, each node has at most one `:param` child and one `*catch-all` child, and lookup tries static text, then the param, then the catch-all, backing up when a branch dead-ends; on 1,104 routes a lookup took 149–166 ns on this box against 21,364–23,852 ns for checking every route in turn)

**Goal:**
- Design the **router** of a web framework, the way Go's httprouter and Gin, Echo, and (in spirit) Spring's `PathPattern` work, as I know them: `add(pattern, handler)` and `find(path)` returning the handler and the bound parameters.
- Get the details right:
  - **Patterns:** static segments (`/users`), **params** that match one whole non-empty segment (`/:id`), and a **catch-all** that matches the non-empty rest including slashes (`/*path`), allowed only at the end.
  - **The tree:** a radix tree (compressed trie) on characters: each node holds a piece of static text; children start with different characters; a node may also have one param child and one catch-all child.
  - **Priority:** static text beats a param, a param beats a catch-all, and lookup **backtracks**: if the static branch dead-ends deeper down, it tries the param at the same place.
  - **Conflicts are rejected at startup:** the same route twice, or two different param names at the same place; bad patterns (a catch-all in the middle, a param that isn't a whole segment, an empty segment, a name used twice) are refused.
  - **Trailing slashes are strict:** `/about` and `/about/` are different paths.
- Know what interviewers probe: why not a list of regexes, how a radix tree differs from a plain trie, how priority and backtracking interact, what makes two routes conflict, how parameters are captured without allocation, and how to swap routes at runtime safely.
- Ready for: "Design the routing layer of a web framework", "Design an API gateway's path matcher", "Implement a trie with wildcards", "How does Spring/Express/Gin decide which handler gets a request?".

**Run:** `javac RouterLab.java && java RouterLab` on JDK 21 (about 2 s: the 12 tests, the 12 planted bugs against the tests and against 2,000 random runs each, the real design's 2,000 random runs, and an experiment). The timed part uses the lab's classes: `javac RouterLab.java RouterTimed.java && java RouterTimed` (about 3 s; its times change on every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- `RouterLab` printed the same output on 6 runs (md5 `78ea86f9`), and the pasted output is a 7th. Its 12 tests passed, all 12 planted bugs were killed by the tests, and the real design failed 0 of 2,000 random runs.
- **The model check:**
  - **The model** knows nothing about trees: it keeps the routes as lists of segments, checks every route against the path segment by segment, and among the matches picks the most specific one: compare the routes' segment kinds left to right, static before param before catch-all. For registration it applies the conflict rules directly to the segment lists.
  - **Each random run** adds 1 to 15 random routes built from a few short words (`a`, `ab`, `abc`, `u`, `us`, `users`, `b`), params named by position (now and then a different name at the same place), catch-alls and trailing slashes, plus about 1 in 25 deliberately bad patterns, and then looks up 40 random paths built from the same words, values like `v0` and empty segments. Router and model must agree on every registration (`ok`, `conflict` or `invalid`) and every lookup (the handler and all bound parameters, or 404).
  - 2,000 runs added 16,051 routes and made 80,000 lookups, 19,107 of which found a route.
- `RouterTimed` checks that the radix tree, the model and a list of regexes give the same handler on all 20,000 paths before timing; its times are ranges over 7 runs (6 before the build plus the one pasted).
- **The planted bugs** are switches in the code (`bug("...")`), each turning one rule off.
- **What I simplified, on purpose:**
  - **No HTTP methods:** a real router keeps one tree per method (`GET`, `POST`, …) and answers 405 with an `Allow` header when the path matches under another method (section 11).
  - **No percent-decoding, no case-insensitivity, no `/a/:id.json` partial segments** (section 11).
  - **Params go into a `TreeMap`** so output is sorted and comparable; a fast router writes them into a reused array (section 8).
- **Things I changed after a run:**
  - **Test 7 first failed in the real design:** I expected 7 nodes for `/search`, `/support`, `/s`, `/sup`, `/searching`, but the tree has 6 (the root, `/s`, `earch`, `ing`, `up`, `port`). I had counted wrong; the test now expects 6.
  - **The first random runs failed 68 of 2,000 in the real design:** patterns such as `/:id/u/:id/…` used the same name twice; a failed inner branch removed `id` and with it the outer binding. Real routers refuse such patterns, so the parser now rejects a name used twice (test 12 checks it), and the random patterns name params by position. The mutant counts below are from the final version.
- **What the runs showed:**
  - **Tree size:** a GitHub-like API of 232 routes made a tree of 384 nodes; a lookup visited 7.9 nodes on average for paths of 18.7 characters; `/repos/new/stars` tried the static `new` first, dead-ended, and found `repos.stars{id=new}` after 8 nodes.
  - **Timed, 1,104 routes:** radix tree 149–166 ns a lookup; checking every route segment by segment 21,364–23,852 ns (130–153 times slower); a list of regexes, most specific first, 28,164–29,573 ns (174–198 times slower); a `HashMap` of the static routes alone 20–27 ns (but it can't match params).
- It builds on Day 45 (the trie behind autocomplete), Day 3 (design patterns: middleware is a chain of responsibility) and Day 5 (concurrency: safe publication).

---

## 1. Words you need today
> **In one line:** route, pattern, segment, static, param, catch-all, trie, radix tree, prefix split, priority, backtracking, conflict, trailing slash.
>
> **Picture:** a building's directory board: floors and rooms by name, some rooms marked "any visitor's name here", and one door marked "everything else on this floor".

- **Route:** a pattern plus its handler: `GET /users/:id` → `users.show`.
- **Segment:** the text between two slashes. `/users/42/` has segments `users`, `42` and an empty last one.
- **Static segment:** must match exactly. **Param (`:id`):** matches any one non-empty segment and records it under its name. **Catch-all (`*path`):** matches the non-empty rest of the path, slashes included; only at the end.
- **Trie:** a tree where each edge is one character; a path from the root spells a string.
- **Radix tree (compressed trie, Patricia tree):** a trie where chains of single children are merged into one node holding a string, so `/users` and `/user` share a node `/user` with a child `s`.
- **Prefix split:** inserting `/sup` under a node `/support` splits it into `/sup` and a child `port`.
- **Priority:** which route wins when several match: static over param over catch-all, decided left to right.
- **Backtracking:** after a branch fails deeper down, going back up and trying the next option at the same place.
- **Conflict:** two routes that the router can't tell apart (the same shape) or that disagree on a param's name at one place.

## 2. Requirements
> **In one line:** register routes at startup, refuse ambiguous or broken ones, and find the right handler and parameters fast for every request.
>
> **Picture:** the directory board is checked when it's put up, and then read by every visitor.

- **Functional:** `add(pattern, handler)` throws on a conflict or a bad pattern; `find(path, params)` returns the handler and fills the params, or `null` (404).
- **Guarantees:**
  - **Static routes, the root and misses** (test 1).
  - **A param binds one whole segment** (test 2) and **never an empty one** (test 9).
  - **Static beats a param** at the same place (test 3), and **a failed static branch backtracks** to the param (test 4).
  - **A catch-all takes the rest, slashes included,** but never nothing (test 5); **a param beats a catch-all** (test 6).
  - **Splits keep every route reachable** (test 7).
  - **A trailing slash is a different path** (test 8).
  - **Duplicates are rejected** and the first handler kept (test 10); **two names for one param place are rejected** (test 11); **bad patterns are refused** (test 12).
- **Not required today:** methods, host-based routing, regex constraints on params, query strings (they aren't part of the path).

## 3. Entities and responsibilities
> **In one line:** a node type, the router that builds and searches the tree, a parser for patterns, the model, and the test machinery.
>
> **Picture:** the board's slots, the clerk who mounts the signs, and the inspector with a printed list.

- **`Node`:** `prefix` (its static text), `kids` (static children by first character), `param` and `wild` (at most one each), `name` (for param and catch-all nodes), `handler`.
- **`Router`:** `add` (walks or splits static text, attaches param and catch-all nodes, checks conflicts), `find` and `match` (the search with priority and backtracking), `tryParam`, `tryWild`; counters `nodes` and `visited`.
- **`parse(pattern)`:** turns `/users/:id/files/*path` into tokens `["/users/", ":id", "/files/", "*path"]` and validates.
- **`Model`:** the brute-force reference (section 7 header).
- **The test machinery:** `suite()` (12 tests), `failsOf(mutant)`, `run(seed)` (one random run against the model), `experiments()`.

## 4. The flow
> **In one line:** adding walks the tokens down the tree, splitting static nodes where texts diverge; finding descends by the next character, tries the param and the catch-all on the way back.
>
> **Picture:** mounting a sign means finding the shared part of the corridor, branching off where the name differs; reading means walking the corridor, and going back to the "any name" door if the named room was a dead end.

1. **`add(pattern, h)`:** parse into tokens. For a static token, `addStatic`: look up the child by the token's first character; none → new child holding the whole token; otherwise compute the common prefix length `l`; if `l` is shorter than the child's prefix, **split**: a new node takes the shared part and the old child keeps the tail; continue with the rest of the token. For `:name` or `*name`, use or create the param or catch-all child; if it exists with another name, conflict. At the end, a handler already there is a duplicate.
2. **`find(path)` = `match(root, path, 0)`:**
   - If the whole path is consumed and this node has a handler, return it.
   - **Static:** the child for the next character, if its whole prefix matches here; recurse; if that found something, return it.
   - **Param:** take the text up to the next `/` (must be non-empty), bind it, recurse from the param node; unbind on failure.
   - **Catch-all:** if anything is left, bind all of it and return the catch-all's handler.
   - Otherwise `null`: the caller backtracks.

## 5. APIs
> **In one line:** two calls and a parser.
>
> **Picture:** the clerk's two buttons.

- `void add(String pattern, String handler)`: `IllegalArgumentException` for a bad pattern, `IllegalStateException` for a conflict.
- `String find(String path, Map<String, String> params)`: the handler or `null`; fills `params`.
- `static List<String> parse(String pattern)`.
- `static String lookup(Router r, String path)`: `handler{params}` or `404`, for tests.

## 6. The key design decisions
> **In one line:** twelve decisions, each with a planted bug that undoes it; the numbers are tests failed and random runs failed (of 2,000).
>
> **Picture:** the clerk's rule card.

1. **Static text is tried before a param.** Otherwise `/users/new` is captured by `/users/:id` with `id=new` (1 test, 463 runs).
2. **A failed static branch backtracks to the param.** With routes `/users/new` and `/users/:id/edit`, the path `/users/new/edit` enters the static `new`, finds nothing after it, and must come back to try `:id` (2 tests, 1,086 runs). httprouter avoids the question by forbidding a static and a param at the same place, as I know it; Gin and Echo allow both with priorities.
3. **A split moves the tail to the old child.** If the child keeps its full prefix after the split, its text is matched twice and every route below it disappears (4 tests, 754 runs).
4. **A param never matches an empty segment.** Otherwise `/users/` matches `/users/:id` with `id=""` (1 test, 1,194 runs).
5. **A param stops at the next slash.** Otherwise `/users/42/posts` binds `id=42/posts` and nothing below the param can match (5 tests, 1,519 runs).
6. **A catch-all needs at least one character.** Otherwise `/files/` matches `/files/*path` with an empty path (1 test, 445 runs).
7. **The catch-all is tried after the param.** Otherwise `/src/a` goes to `/src/*rest` even though `/src/:name` fits exactly (1 test, 309 runs).
8. **A duplicate route is rejected.** Silently replacing the handler means the route registered last wins, depending on the order of configuration (1 test, 372 runs).
9. **One name per param place.** `/u/:id/a` and `/u/:name/b` share the param node; allowing both means one route gets its parameter under the other's name (1 test, 598 runs).
10. **Unbind a param when its branch fails.** Otherwise a param from a dead end leaks into the result of another route (1 test, 498 runs).
11. **A static child is taken only if its whole prefix matches.** Choosing it by the first character alone matches `/userX` against `/users` (5 tests, 1,897 runs).
12. **Trailing slashes are strict.** Stripping them silently makes `/docs` match `/docs/` and breaks relative links; frameworks offer a redirect instead (1 test, 1,365 runs).

**Where the radix tree loses, by design:** patterns are limited to whole-segment params and a final catch-all (no `/:name.json`, no regex constraints without extra work); deep backtracking is possible in adversarial route sets (each level can try static, param and catch-all), though real APIs keep it to a node or two; and the tree is built once, so changing routes at runtime means building a new one (section 10).

## 7. The full program
> **In one line:** the router, the parser, the model, the tests, the random runs and an experiment, in one file.
>
> **Picture:** the board, the clerk, the inspector and the visitor counter.

```java
import java.util.*;
import java.util.function.Supplier;

public class RouterLab {                                                        // Day 88: an HTTP router on a radix tree: static text shared by prefix, one :param child, one *catch-all child
    static String BUG = "";                                                     // the planted bugs: each name turns one rule off
    static boolean bug(String name) { return !BUG.isEmpty() && BUG.equals(name); }
    static final String[] MUTANTS = { "a param is tried before static text", "no backtracking after a failed static branch", "a split leaves the old prefix on the child",
        "a param may match an empty segment", "a param swallows the slash", "a catch-all may match an empty rest", "the catch-all is tried before the param",
        "a duplicate route replaces the old handler", "different param names at one place are allowed", "params bound on a failed branch are kept",
        "a static child is taken without checking its whole prefix", "a trailing slash is ignored" };

    // ---------- the router ----------
    static final class Node {
        String prefix;                                                          // static text this node consumes (empty for the root, param and catch-all nodes)
        final TreeMap<Character, Node> kids = new TreeMap<>();                  // static children by their first character
        Node param, wild; String name;                                          // name: the param or catch-all name of THIS node
        String handler;
        Node(String p) { prefix = p; }
    }
    static final class Router {
        final Node root = new Node(""); int nodes = 1; long visited;
        void add(String pattern, String handler) {
            List<String> toks = parse(pattern); Node n = root;
            for (String t : toks) {
                if (t.charAt(0) == ':' || t.charAt(0) == '*') {
                    boolean w = t.charAt(0) == '*'; Node c = w ? n.wild : n.param; String nm = t.substring(1);
                    if (c == null) { c = new Node(""); c.name = nm; nodes++; if (w) n.wild = c; else n.param = c; }
                    else if (!c.name.equals(nm) && !bug("different param names at one place are allowed"))
                        throw new IllegalStateException("conflict: " + t + " vs " + t.charAt(0) + c.name + " in " + pattern);
                    n = c;
                } else n = addStatic(n, t);
            }
            if (n.handler != null && !bug("a duplicate route replaces the old handler")) throw new IllegalStateException("duplicate route " + pattern);
            n.handler = handler;
        }
        Node addStatic(Node n, String s) {                                       // walk or split static children until s is consumed
            while (!s.isEmpty()) {
                Node c = n.kids.get(s.charAt(0));
                if (c == null) { c = new Node(s); n.kids.put(s.charAt(0), c); nodes++; return c; }
                int l = 0, max = Math.min(s.length(), c.prefix.length()); while (l < max && s.charAt(l) == c.prefix.charAt(l)) l++;
                if (l < c.prefix.length()) {                                     // split: c keeps the tail, a new node holds the shared part
                    Node mid = new Node(c.prefix.substring(0, l)); nodes++;
                    if (!bug("a split leaves the old prefix on the child")) c.prefix = c.prefix.substring(l);
                    mid.kids.put(c.prefix.charAt(0), c); n.kids.put(mid.prefix.charAt(0), mid); c = mid;
                }
                n = c; s = s.substring(l);
            }
            return n;
        }
        String find(String path, Map<String, String> params) {
            if (bug("a trailing slash is ignored") && path.length() > 1 && path.endsWith("/")) path = path.substring(0, path.length() - 1);
            return match(root, path, 0, params);
        }
        String match(Node n, String path, int pos, Map<String, String> ps) {
            visited++;
            if (pos == path.length() && n.handler != null) return n.handler;
            if (bug("the catch-all is tried before the param")) { String r = tryWild(n, path, pos, ps); if (r != null) return r; }
            if (bug("a param is tried before static text")) { String r = tryParam(n, path, pos, ps); if (r != null) return r; }
            if (pos < path.length()) {
                Node c = n.kids.get(path.charAt(pos));
                if (c != null && (bug("a static child is taken without checking its whole prefix") || path.startsWith(c.prefix, pos))) {
                    String r = match(c, path, Math.min(path.length(), pos + c.prefix.length()), ps);
                    if (r != null || bug("no backtracking after a failed static branch")) return r;
                }
            }
            if (!bug("a param is tried before static text")) { String r = tryParam(n, path, pos, ps); if (r != null) return r; }
            if (!bug("the catch-all is tried before the param")) return tryWild(n, path, pos, ps);
            return null;
        }
        String tryParam(Node n, String path, int pos, Map<String, String> ps) {
            if (n.param == null) return null;
            int end = path.indexOf('/', pos); if (end < 0 || bug("a param swallows the slash")) end = path.length();
            if (end == pos && !bug("a param may match an empty segment")) return null;
            ps.put(n.param.name, path.substring(pos, end));
            String r = match(n.param, path, end, ps);
            if (r == null && !bug("params bound on a failed branch are kept")) ps.remove(n.param.name);
            return r;
        }
        String tryWild(Node n, String path, int pos, Map<String, String> ps) {
            if (n.wild == null || (pos == path.length() && !bug("a catch-all may match an empty rest"))) return null;
            ps.put(n.wild.name, path.substring(pos)); visited++; return n.wild.handler;
        }
    }
    static List<String> parse(String p) {                                       // "/users/:id/files/*path" -> ["/users/", ":id", "/files/", "*path"]
        if (!p.startsWith("/")) throw new IllegalArgumentException("must start with /: " + p);
        List<String> out = new ArrayList<>(); String[] seg = p.split("/", -1); StringBuilder st = new StringBuilder(); Set<String> names = new HashSet<>();
        for (int i = 1; i < seg.length; i++) {
            String s = seg[i]; st.append('/');
            if (s.startsWith(":") || s.startsWith("*")) {
                if (s.length() == 1 || s.substring(1).contains(":") || s.substring(1).contains("*")) throw new IllegalArgumentException("bad name in " + p);
                if (s.startsWith("*") && i != seg.length - 1) throw new IllegalArgumentException("catch-all must be last: " + p);
                if (!names.add(s.substring(1))) throw new IllegalArgumentException("a name used twice: " + p);   // a nested failed branch would unbind the outer one
                out.add(st.toString()); st.setLength(0); out.add(s);
            } else {
                if (s.contains(":") || s.contains("*")) throw new IllegalArgumentException("a param must be a whole segment: " + p);
                if (s.isEmpty() && i != seg.length - 1) throw new IllegalArgumentException("empty segment: " + p);
                st.append(s);
            }
        }
        if (st.length() > 0) out.add(st.toString());
        return out;
    }
    static String lookup(Router r, String path) { Map<String, String> ps = new TreeMap<>(); String h = r.find(path, ps); return h == null ? "404" : h + ps; }

    // ---------- the model: every route checked segment by segment; the most specific match wins ----------
    static final class Model {
        final List<String[]> routes = new ArrayList<>(); final List<String> handlers = new ArrayList<>();
        static String kind(String s) { return s.startsWith(":") ? ":" : s.startsWith("*") ? "*" : "=" + s; }
        String add(String pattern, String h) {
            try { parse(pattern); } catch (IllegalArgumentException e) { return "invalid"; }
            String[] seg = pattern.split("/", -1);
            for (String[] q : routes) {
                int i = 0;
                for (; i < Math.min(seg.length, q.length); i++) {
                    if (!kind(seg[i]).equals(kind(q[i]))) break;
                    if ((seg[i].startsWith(":") || seg[i].startsWith("*")) && !seg[i].equals(q[i])) return "conflict";
                }
                if (i == seg.length && i == q.length) return "conflict";
            }
            routes.add(seg); handlers.add(h); return "ok";
        }
        String find(String path) {
            String[] ps = path.split("/", -1); int best = -1; int[] bestK = null; TreeMap<String, String> bestP = null;
            for (int r = 0; r < routes.size(); r++) {
                String[] q = routes.get(r); TreeMap<String, String> bind = new TreeMap<>(); int[] k = new int[q.length]; boolean ok = true;
                for (int i = 0; i < q.length && ok; i++) {
                    if (q[i].startsWith("*")) { String rest = String.join("/", Arrays.copyOfRange(ps, Math.min(i, ps.length), ps.length)); if (i >= ps.length || rest.isEmpty()) ok = false; else { bind.put(q[i].substring(1), rest); k[i] = 2; } }
                    else if (i >= ps.length) ok = false;
                    else if (q[i].startsWith(":")) { if (ps[i].isEmpty()) ok = false; else { bind.put(q[i].substring(1), ps[i]); k[i] = 1; } }
                    else if (!q[i].equals(ps[i])) ok = false;
                }
                if (ok && !q[q.length - 1].startsWith("*") && q.length != ps.length) ok = false;
                if (ok && (best < 0 || Arrays.compare(k, bestK) < 0)) { best = r; bestK = k; bestP = bind; }
            }
            return best < 0 ? "404" : handlers.get(best) + bestP;
        }
    }

    // ---------- the tests ----------
    static int passed, failed; static boolean quiet;
    static void test(String name, Supplier<String> body) {
        String err; try { err = body.get(); } catch (RuntimeException e) { err = e.getClass().getSimpleName() + ": " + e.getMessage(); }
        if (err == null) { passed++; if (!quiet) System.out.println("  PASS " + name); } else { failed++; if (!quiet) System.out.println("  FAIL " + name + ": " + err); }
    }
    static String same(Object got, Object want) { return Objects.equals(got, want) ? null : "got " + got + ", want " + want; }
    static Router of(String... pairs) { Router r = new Router(); for (int i = 0; i < pairs.length; i += 2) r.add(pairs[i], pairs[i + 1]); return r; }
    static String all(Router r, String... paths) { StringJoiner j = new StringJoiner(" "); for (String p : paths) j.add(lookup(r, p)); return j.toString(); }
    static String throwsOn(Router r, String p) { try { r.add(p, "x"); return "accepted"; } catch (IllegalStateException e) { return "conflict"; } catch (IllegalArgumentException e) { return "invalid"; } }
    static void suite() {
        test("1. static routes, the root, and a miss", () -> same(all(of("/", "root", "/users", "list", "/user", "one"), "/", "/users", "/user", "/use", "/userss"), "root{} list{} one{} 404 404"));
        test("2. a param binds one whole segment", () -> same(all(of("/users/:id", "show", "/users/:id/posts/:pid", "post"), "/users/42", "/users/42/posts/7", "/users/42/posts"), "show{id=42} post{id=42, pid=7} 404"));
        test("3. static text beats a param at the same place", () -> same(all(of("/users/:id", "show", "/users/new", "form"), "/users/new", "/users/newer", "/users/ne"), "form{} show{id=newer} show{id=ne}"));
        test("4. a failed static branch backtracks to the param", () -> same(all(of("/users/new", "form", "/users/:id/edit", "edit"), "/users/new/edit", "/users/new"), "edit{id=new} form{}"));
        test("5. a catch-all takes the rest, slashes included", () -> same(all(of("/files/*path", "file"), "/files/a/b/c.txt", "/files/x", "/files/", "/files"), "file{path=a/b/c.txt} file{path=x} 404 404"));
        test("6. a param beats a catch-all; the catch-all takes what the param can't", () -> same(all(of("/src/:name", "one", "/src/*rest", "many"), "/src/a", "/src/a/b"), "one{name=a} many{rest=a/b}"));
        test("7. splits share prefixes, and every route still matches", () -> { Router r = of("/search", "s1", "/support", "s2", "/s", "s3", "/sup", "s4", "/searching", "s5");
            return same(all(r, "/search", "/support", "/s", "/sup", "/searching", "/se") + " nodes=" + r.nodes, "s1{} s2{} s3{} s4{} s5{} 404 nodes=6"); });
        test("8. a trailing slash is a different path", () -> same(all(of("/about", "a", "/docs/", "d"), "/about/", "/docs", "/about", "/docs/"), "404 404 a{} d{}"));
        test("9. a param never matches an empty segment", () -> same(all(of("/users/:id", "show", "/users/:id/x", "x"), "/users/", "/users//x"), "404 404"));
        test("10. a duplicate route is rejected and the first handler kept", () -> { Router r = of("/a/:id", "first"); String t = throwsOn(r, "/a/:id"); return same(t + " " + lookup(r, "/a/1"), "conflict first{id=1}"); });
        test("11. two names for the param at one place are rejected", () -> { Router r = of("/u/:id/a", "first"); String t = throwsOn(r, "/u/:name/b"); return same(t + " " + all(r, "/u/1/a", "/u/1/b"), "conflict first{id=1} 404"); });
        test("12. bad patterns are refused", () -> { Router r = new Router(); return same(throwsOn(r, "/a/*x/b") + " " + throwsOn(r, "/a:b") + " " + throwsOn(r, "a") + " " + throwsOn(r, "/a//b") + " " + throwsOn(r, "/a/:") + " " + throwsOn(r, "/a/:id/b/:id"), "invalid invalid invalid invalid invalid invalid"); });
    }
    static int failsOf(String mutant) { BUG = mutant; int f0 = failed; quiet = true; suite(); quiet = false; BUG = ""; return failed - f0; }

    // ---------- random runs: the router against the model ----------
    static final String[] STAT = { "a", "b", "ab", "abc", "u", "users", "us" };
    static String randPattern(Random r) {
        if (r.nextInt(25) == 0) return new String[]{ "/a/*x/b", "/a:b", "/a//b", "x", "/:i1/:i1" }[r.nextInt(5)];   // a few invalid ones
        int n = 1 + r.nextInt(4); StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) {
            int u = r.nextInt(10); sb.append('/');
            if (u < 6) sb.append(STAT[r.nextInt(STAT.length)]);
            else if (u < 9 || i < n - 1) sb.append(':').append(r.nextInt(8) == 0 ? "j" : "i").append(i);   // named by position; "j" now and then gives two names at one place
            else { sb.append('*').append(r.nextBoolean() ? "rest" : "p"); break; }
        }
        if (r.nextInt(8) == 0) sb.append('/');
        return sb.toString();
    }
    static String randPath(Random r) {
        int n = r.nextInt(5); StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) { sb.append('/'); int u = r.nextInt(10); sb.append(u < 7 ? STAT[r.nextInt(STAT.length)] : u < 9 ? "v" + r.nextInt(3) : ""); }
        if (n == 0 || r.nextInt(6) == 0) sb.append('/');
        return sb.toString();
    }
    static String run(long seed, long[] st) {
        Random r = new Random(seed); Router rt = new Router(); Model m = new Model(); int nr = 1 + r.nextInt(15);
        try {
            for (int i = 0; i < nr; i++) {
                String p = randPattern(r), h = "h" + i, got = throwsOn2(rt, p, h), want = m.add(p, h); st[0]++;
                if (!got.equals(want)) return "add " + p + ": router " + got + ", model " + want;
            }
            for (int i = 0; i < 40; i++) {
                String path = randPath(r), got = lookup(rt, path), want = m.find(path); st[1]++; if (!want.equals("404")) st[2]++;
                if (!got.equals(want)) return "find " + path + ": router " + got + ", model " + want;
            }
        } catch (RuntimeException e) { return e.getClass().getSimpleName() + ": " + e.getMessage(); }
        return null;
    }
    static String throwsOn2(Router r, String p, String h) { try { r.add(p, h); return "ok"; } catch (IllegalStateException e) { return "conflict"; } catch (IllegalArgumentException e) { return "invalid"; } }
    static String[] runs(long[][] st) { String[] res = new String[2_001]; for (int sd = 1; sd <= 2_000; sd++) res[sd] = run(sd, st[sd]); return res; }

    // ---------- experiments ----------
    static void experiments() {
        Router r = new Router(); List<String> paths = new ArrayList<>(); String[] res = { "repos", "users", "orgs", "gists", "issues", "teams", "projects", "apps", "search", "notifications" };
        String[] sub = { "comments", "events", "labels", "members", "hooks", "keys", "stars", "forks", "commits", "branches" };
        int routes = 0;
        for (String a : res) { r.add("/" + a, a + ".list"); r.add("/" + a + "/:id", a + ".show"); routes += 2;
            for (String b : sub) { r.add("/" + a + "/:id/" + b, a + "." + b); r.add("/" + a + "/:id/" + b + "/:sid", a + "." + b + ".show"); routes += 2;
                paths.add("/" + a + "/123/" + b); paths.add("/" + a + "/123/" + b + "/9"); }
            r.add("/" + a + "/:id/files/*path", a + ".files"); routes++; paths.add("/" + a + "/7/files/src/main/App.java"); paths.add("/" + a); paths.add("/" + a + "/7"); }
        r.add("/repos/new", "repos.new"); r.add("/users/me", "users.me"); routes += 2; paths.add("/repos/new"); paths.add("/users/me"); paths.add("/repos/new/stars"); paths.add("/nothing/here");
        int chars = 0; for (String p : paths) chars += p.length();
        r.visited = 0; int hits = 0; for (String p : paths) if (!lookup(r, p).equals("404")) hits++;
        System.out.printf("experiment: a GitHub-like API of %d routes (10 resources x 10 sub-resources, params and a catch-all): %d nodes%n", routes, r.nodes);
        System.out.printf("  %d lookups (%d found): %.1f nodes visited a lookup on average, for paths of %.1f characters%n", paths.size(), hits, (double) r.visited / paths.size(), (double) chars / paths.size());
        Map<String, String> ps = new TreeMap<>(); r.visited = 0; String h = r.find("/repos/new/stars", ps);
        System.out.printf("  /repos/new/stars -> %s%s after visiting %d nodes (static \"new\" first, then back to :id)%n", h, ps, r.visited);
    }

    public static void main(String[] a) {
        System.out.println("real design, 12 tests:"); suite(); System.out.println("  " + passed + " passed, " + failed + " failed");
        System.out.println("mutants (each must fail at least one test), and the same mutants in 2,000 random runs:"); int killed = 0;
        for (String mu : MUTANTS) { int fails = failsOf(mu); if (fails > 0) killed++;
            BUG = mu; String[] res = runs(new long[2_001][3]); BUG = ""; int bad = 0; String first = null; for (int sd = 1; sd <= 2_000; sd++) if (res[sd] != null) { bad++; if (first == null) first = "seed " + sd; }
            System.out.printf("  %-58s %-17s | random runs: fails %,5d of 2,000; first: %s%n", mu, fails > 0 ? "killed by " + fails + " test" + (fails > 1 ? "s" : "") : "SURVIVED", bad, first == null ? "-" : first); }
        System.out.println("  " + killed + "/" + MUTANTS.length + " mutants killed");
        long[][] st = new long[2_001][3]; String[] res = runs(st); long[] stats = new long[3]; int realBad = 0;
        for (int sd = 1; sd <= 2_000; sd++) { for (int j = 0; j < 3; j++) stats[j] += st[sd][j]; if (res[sd] != null) { realBad++; if (realBad <= 5) System.out.println("  seed " + sd + ": " + res[sd]); } }
        System.out.printf("random runs (1 to 15 random routes, then 40 random paths; router vs model): real design fails %d of 2,000%n", realBad);
        System.out.printf("  routes added %,d; lookups %,d (%,d found by the model)%n", stats[0], stats[1], stats[2]);
        experiments();
    }
}
```

Real output (JDK 21):

```text
real design, 12 tests:
  PASS 1. static routes, the root, and a miss
  PASS 2. a param binds one whole segment
  PASS 3. static text beats a param at the same place
  PASS 4. a failed static branch backtracks to the param
  PASS 5. a catch-all takes the rest, slashes included
  PASS 6. a param beats a catch-all; the catch-all takes what the param can't
  PASS 7. splits share prefixes, and every route still matches
  PASS 8. a trailing slash is a different path
  PASS 9. a param never matches an empty segment
  PASS 10. a duplicate route is rejected and the first handler kept
  PASS 11. two names for the param at one place are rejected
  PASS 12. bad patterns are refused
  12 passed, 0 failed
mutants (each must fail at least one test), and the same mutants in 2,000 random runs:
  a param is tried before static text                        killed by 1 test  | random runs: fails   463 of 2,000; first: seed 3
  no backtracking after a failed static branch               killed by 2 tests | random runs: fails 1,086 of 2,000; first: seed 2
  a split leaves the old prefix on the child                 killed by 4 tests | random runs: fails   754 of 2,000; first: seed 3
  a param may match an empty segment                         killed by 1 test  | random runs: fails 1,194 of 2,000; first: seed 2
  a param swallows the slash                                 killed by 5 tests | random runs: fails 1,519 of 2,000; first: seed 2
  a catch-all may match an empty rest                        killed by 1 test  | random runs: fails   445 of 2,000; first: seed 2
  the catch-all is tried before the param                    killed by 1 test  | random runs: fails   309 of 2,000; first: seed 3
  a duplicate route replaces the old handler                 killed by 1 test  | random runs: fails   372 of 2,000; first: seed 9
  different param names at one place are allowed             killed by 1 test  | random runs: fails   598 of 2,000; first: seed 2
  params bound on a failed branch are kept                   killed by 1 test  | random runs: fails   498 of 2,000; first: seed 2
  a static child is taken without checking its whole prefix  killed by 5 tests | random runs: fails 1,897 of 2,000; first: seed 1
  a trailing slash is ignored                                killed by 1 test  | random runs: fails 1,365 of 2,000; first: seed 2
  12/12 mutants killed
random runs (1 to 15 random routes, then 40 random paths; router vs model): real design fails 0 of 2,000
  routes added 16,051; lookups 80,000 (19,107 found by the model)
experiment: a GitHub-like API of 232 routes (10 resources x 10 sub-resources, params and a catch-all): 384 nodes
  234 lookups (233 found): 7.9 nodes visited a lookup on average, for paths of 18.7 characters
  /repos/new/stars -> repos.stars{id=new} after visiting 8 nodes (static "new" first, then back to :id)
```

## 8. How the built-in pieces work inside
> **In one line:** `TreeMap<Character, Node>` for the children, `String.startsWith(prefix, offset)` and `indexOf('/', from)` for matching without copying, `split("/", -1)` in the parser and the model.
>
> **Picture:** the clerk's tools.

- **`TreeMap<Character, Node>` for static children:** a red-black tree, O(log k) for k children, with sorted iteration (handy for printing the tree). Real routers store the children's first characters in a short string and scan it (`indices` in httprouter, as I know it): for the handful of children a node has, a linear scan over a few bytes beats any map.
  ```java
  int i = indices.indexOf(path.charAt(pos));        // "eu" for children "earch" and "up": one tiny scan
  Node c = i < 0 ? null : children[i];
  ```
- **`path.startsWith(c.prefix, pos)`:** compares `c.prefix` with the path starting at `pos`, character by character, without making a substring: O(length of the prefix).
- **`path.indexOf('/', pos)`:** the end of the current segment, O(segment length); −1 means the param runs to the end.
- **`path.substring(pos, end)`:** the param value; since JDK 7u6 it copies the characters (O(length)). A zero-allocation router records `(pos, end)` pairs in a reused array instead and builds strings only if the handler asks.
- **`split("/", -1)`:** the `-1` keeps trailing empty strings, so `/a/` splits into `["", "a", ""]` and trailing slashes stay meaningful; the default limit (0) would drop them.
- **`Arrays.compare(int[], int[])`:** lexicographic comparison, shorter first when one is a prefix; the model uses it to pick the most specific route by its kinds (0 static, 1 param, 2 catch-all).
- **Recursion:** `match` recurses once per node on the path, so the depth is the number of nodes (a few dozen at most); a pathological route set could be made iterative with an explicit stack.

## 9. Dry run of four tests
> **In one line:** follow four tests through the tree by hand.
>
> **Picture:** walking the corridor with a pencil.

1. **Test 3, static beats param:** routes `/users/:id` and `/users/new` give root → `/users/` → kids `new`, param `id`. `/users/new`: the static `new` matches, the path ends at a node with a handler: `form`. `/users/newer`: `new` matches but the path continues and `new` has no children: back up, param takes `newer`: `show{id=newer}`. `/users/ne`: the child `new` doesn't fit (`ne` is shorter), param takes `ne`.
2. **Test 4, backtracking:** routes `/users/new` and `/users/:id/edit`. `/users/new/edit`: static `new`, then `/edit` remains and `new` has no children: fail, unbind nothing, back to `/users/`; the param binds `new`, then the static child `/edit` matches: `edit{id=new}`.
3. **Test 6, param before catch-all:** `/src/:name` and `/src/*rest` under `/src/`. `/src/a`: no static child, param binds `a`, the path ends at the param node with a handler: `one{name=a}`. `/src/a/b`: param binds `a`, the param node has no child for `/`: fail, unbind; catch-all binds `a/b`: `many{rest=a/b}`.
4. **Test 7, splits:** add `/search` (root → `/search`), `/support` (split into `/s` → `earch`, `upport`), `/s` (ends at `/s`, which gets a handler), `/sup` (split `upport` into `up` → `port`), `/searching` (`earch` gets a child `ing`). Six nodes: root, `/s`, `earch`, `ing`, `up`, `port`. `/se` follows `/s`, then needs a child starting with `e` whose whole prefix fits: `earch` doesn't, so 404.

## 10. Concurrency and time: thread-safe routing and what a lookup costs, timed
> **In one line:** build the tree once and only read it afterwards, so any number of request threads can share it without locks; to change routes at runtime, build a new tree and swap one reference; a lookup costs a few hundred nanoseconds, a list of patterns costs tens of microseconds.
>
> **Picture:** the board is printed and mounted before the doors open; to change it, print a new one and swap it in one move.

```java
import java.util.*;
import java.util.regex.*;

public class RouterTimed {                                                      // Day 88: four ways to find the handler for a path, timed (uses RouterLab's Router and Model)
    public static void main(String[] a) {
        List<String> pats = new ArrayList<>(), hs = new ArrayList<>(), paths = new ArrayList<>(); String[] sub = { "comments", "events", "labels", "members", "hooks", "keys", "stars", "forks", "commits", "branches" };
        for (int i = 0; i < 48; i++) { String res = "res" + i;
            pats.add("/" + res); pats.add("/" + res + "/:id");
            for (String b : sub) { pats.add("/" + res + "/:id/" + b); pats.add("/" + res + "/:id/" + b + "/:sid"); }
            pats.add("/" + res + "/:id/files/*path"); }
        for (int i = 0; i < pats.size(); i++) hs.add("h" + i);
        RouterLab.Router rt = new RouterLab.Router(); RouterLab.Model m = new RouterLab.Model(); HashMap<String, String> exact = new HashMap<>();
        for (int i = 0; i < pats.size(); i++) { rt.add(pats.get(i), hs.get(i)); m.add(pats.get(i), hs.get(i)); if (!pats.get(i).contains(":") && !pats.get(i).contains("*")) exact.put(pats.get(i), hs.get(i)); }
        Integer[] order = new Integer[pats.size()]; for (int i = 0; i < order.length; i++) order[i] = i;   // regex list: most specific first, then the first match wins
        int[][] kinds = new int[pats.size()][]; for (int i = 0; i < pats.size(); i++) { String[] s = pats.get(i).split("/", -1); kinds[i] = new int[s.length]; for (int j = 0; j < s.length; j++) kinds[i][j] = s[j].startsWith(":") ? 1 : s[j].startsWith("*") ? 2 : 0; }
        Arrays.sort(order, (x, y) -> Arrays.compare(kinds[x], kinds[y]));
        Pattern[] rx = new Pattern[pats.size()]; for (int k = 0; k < order.length; k++) { StringBuilder sb = new StringBuilder();
            for (String s : pats.get(order[k]).substring(1).split("/", -1)) sb.append("/").append(s.startsWith(":") ? "([^/]+)" : s.startsWith("*") ? "(.+)" : Pattern.quote(s)); rx[k] = Pattern.compile(sb.toString()); }
        Random r = new Random(88);
        for (int i = 0; i < 20_000; i++) { String res = "/res" + r.nextInt(48); int u = r.nextInt(10);
            paths.add(u == 0 ? res : u == 1 ? res + "/" + r.nextInt(1000) : u < 5 ? res + "/" + r.nextInt(1000) + "/" + sub[r.nextInt(10)] : u < 9 ? res + "/" + r.nextInt(1000) + "/" + sub[r.nextInt(10)] + "/" + r.nextInt(99) : res + "/7/files/src/main/A.java"); }
        long agree = 0; for (String p : paths) { String x = RouterLab.lookup(rt, p), y = m.find(p); String z = "404"; for (int k = 0; k < rx.length; k++) { Matcher mm = rx[k].matcher(p); if (mm.matches()) { z = hs.get(order[k]); break; } }
            if (x.split("\\{")[0].equals(z) && x.equals(y)) agree++; }
        System.out.printf("%,d routes (48 resources x 10 sub-resources, params, a catch-all); %,d paths; radix tree, model and regex list agree on %,d%n", pats.size(), paths.size(), agree);
        String[] names = { "radix tree (handler + params)", "linear scan, segment by segment", "linear scan of regexes", "HashMap, static paths only" };
        for (int t = 0; t < 4; t++) {
            long best = Long.MAX_VALUE; int n = t == 0 || t == 3 ? paths.size() : 2_000; long sink = 0;
            for (int rep = 0; rep < 7; rep++) {
                long t0 = System.nanoTime();
                for (int i = 0; i < n; i++) { String p = paths.get(i);
                    if (t == 0) { Map<String, String> ps = new HashMap<>(4); String h = rt.find(p, ps); sink += h == null ? 0 : h.length() + ps.size(); }
                    else if (t == 1) sink += m.find(p).length();
                    else if (t == 2) { for (int k = 0; k < rx.length; k++) if (rx[k].matcher(p).matches()) { sink += k; break; } }
                    else { String h = exact.get(p); sink += h == null ? 0 : h.length(); } }
                long el = System.nanoTime() - t0; if (rep >= 2) best = Math.min(best, el);
            }
            System.out.printf("%-34s %,10.0f ns a lookup (best of 5 timed runs over %,d paths; checksum %d)%n", names[t], (double) best / n, n, sink % 1000);
        }
    }
}
```

Real output (JDK 21):

```text
1,104 routes (48 resources x 10 sub-resources, params, a catch-all); 20,000 paths; radix tree, model and regex list agree on 20,000
radix tree (handler + params)             158 ns a lookup (best of 5 timed runs over 20,000 paths; checksum 923)
linear scan, segment by segment        21,364 ns a lookup (best of 5 timed runs over 2,000 paths; checksum 984)
linear scan of regexes                 28,904 ns a lookup (best of 5 timed runs over 2,000 paths; checksum 311)
HashMap, static paths only                 26 ns a lookup (best of 5 timed runs over 20,000 paths; checksum 336)
```

- **Radix tree 149–166 ns, linear scans 21,364–23,852 ns and 28,164–29,573 ns:** the tree looks at a few nodes whatever the number of routes; the scans test every route until one matches (the regex list in specificity order, the segment scan always all of them to find the most specific). That's 130 to 198 times slower at 1,104 routes, and it grows with every route added.
- **A `HashMap` for static routes, 20–27 ns,** is faster still, so some frameworks check an exact-match map first and fall back to the tree for patterns.
- **Thread safety:** `add` mutates nodes; `find` only reads them. Build the whole tree during startup on one thread, then publish it safely (a `final` field of an object created before the server starts, or a `volatile` reference). After that, request threads read without locks. The `visited` counter in the lab is a test aid and would be a data race on a shared router; real code wouldn't keep it.
- **Changing routes at runtime** (an API gateway reloading its config): build a complete new tree off to the side, then replace `volatile Node root` in one write. Requests in flight finish on the old tree; new ones see the new tree; nobody sees a half-built one. That's copy-on-write at the level of the whole structure.
- **Params without allocation:** keep a small array of `(name, start, end)` per request, reused from a thread-local or pooled context, so a lookup allocates nothing (as Gin does with its context pool, as I know it).

## 11. Extensibility: likely follow-ups
> **In one line:** methods and 405, redirects for trailing slashes, constraints on params, partial segments, host routing, and middleware.
>
> **Picture:** more signs on the same board.

- **HTTP methods:** one tree per method; on a miss, look the path up in the other trees and answer **405 Method Not Allowed** with an `Allow` header listing them.
- **Trailing-slash and case redirects:** on a miss, try the path with the slash added or removed (and lowercased); if that matches, answer 301/308 to it instead of 404.
- **Constraints:** `/:id<\d+>`: keep a validator on the param node; a value that fails it counts as no match, and backtracking continues. Order matters: a node can have several constrained params, tried in a fixed order.
- **Partial segments:** `/files/:name.json` needs params that stop at a character other than `/`; Echo and Spring's `PathPattern` support them, as I know it.
- **Percent-decoding:** decide whether to match the raw path or the decoded one, and decode params after matching, so `%2F` inside a param doesn't become a separator.
- **Middleware per route group:** attach a chain to a node and inherit it down the tree, so `/admin/*` routes all get authentication.

## 12. Common mistakes
> **In one line:** a list of regexes, params before static, no backtracking, empty params, greedy params, silent overwrites, and mutating the tree while serving.

1. **A list of regexes tried in order:** O(routes) per request, and the order of registration decides ties.
2. **Trying the param before static text:** `/users/new` goes to `show`.
3. **No backtracking** when a framework allows static and param at the same place.
4. **Params that match empty segments** or swallow slashes.
5. **Catch-alls in the middle** or matching nothing.
6. **Duplicates or name clashes accepted silently,** so the winner depends on configuration order.
7. **Forgetting to unbind** params from a failed branch.
8. **Matching a static child by its first character only.**
9. **Stripping trailing slashes** instead of redirecting.
10. **Adding routes to a live tree** from another thread.

## 13. Every-corner checklist
> **In one line:** the questions to answer before calling the design done.

- [ ] Static > param > catch-all, with backtracking (or conflicts forbidden).
- [ ] Params: whole segments, non-empty, unique names; catch-all last and non-empty.
- [ ] Splits keep tails on the old child; children found by first character, then the whole prefix checked.
- [ ] Duplicates and name clashes rejected at startup with a clear message.
- [ ] Trailing slash strict, with optional redirects; methods with 405.
- [ ] Built once, published safely, swapped as a whole at runtime.
- [ ] Params captured without per-request allocation where it matters.
- [ ] Percent-decoding decided and documented.

## 14. Interview questions with answers
> **In one line:** short answers worth saying aloud.

1. **Why a radix tree and not a hash map?** A map only finds exact paths; params and catch-alls need prefix matching. The tree shares prefixes, so a lookup touches a few nodes whatever the number of routes.
2. **Trie vs radix tree?** A trie has one character per edge; a radix tree merges single-child chains into strings, so `/repositories` is one node, not 13.
3. **How do you decide between `/users/new` and `/users/:id`?** Static first; if the static branch dead-ends deeper, backtrack and try the param.
4. **What is a route conflict?** The same shape twice, or two param names at the same place; reject at startup.
5. **How do you capture params fast?** Record start and end offsets in a reused array; build strings only when asked.
6. **How do you support methods?** One tree per method, 405 with `Allow` on a method miss.
7. **How do you change routes without downtime?** Build a new tree, swap a volatile reference.
8. **What's the complexity of a lookup?** O(path length) character comparisons plus backtracking, which is bounded by the route set and small in practice.
9. **How would you add `/:id<\d+>`?** A validator on the param node; failing it means no match, so backtracking moves on.

## 15. Scenario-based questions
> **In one line:** symptoms and the first thing to check.

1. **"`/users/new` shows a user called 'new'."** Param tried before static, or the static route was registered under a different method.
2. **"After adding `/users/:id/edit`, `/users/new/edit` returns 404."** No backtracking from the static branch.
3. **"Which handler wins depends on the order of our config files."** Duplicates are silently replaced; reject them.
4. **"`/docs` works but `/docs/` is a 404."** Strict trailing slashes without a redirect; add the redirect or register both.
5. **"Latency grows as we add routes."** A linear list of patterns; move to a tree.
6. **"After a hot reload, a few requests got 404 for routes that exist."** Routes were added to the live tree one by one; build and swap instead.
7. **"`/files/a%2Fb` matched `/files/:dir/:name`."** Decoding before matching; match the raw path and decode params afterwards.

## 16. Quick revision
> **In one line:** the pocket card.

- **Practice:** [Day 88 practice problems](day-88-practice-problems.md): 6 change requests with model answers (A1–A6) and 6 Java problems (C1–C6).
- Radix tree on characters; one param child and one catch-all child per node.
- Static > param > catch-all; backtrack on dead ends; unbind on failure.
- Params whole, non-empty, unique; catch-all last, non-empty.
- Reject duplicates and name clashes; strict trailing slashes.
- Build once, read lock-free, swap whole trees; 149–166 ns vs 21,364–23,852 ns for a linear scan here.
