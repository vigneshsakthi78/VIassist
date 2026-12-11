# Day 131: Design a JSON Patch Engine on JSON Pointer: `add`, `remove`, `replace`, `move`, `copy` and `test`, the `~0` and `~1` Escapes, Array Indexes and `-`, All-or-Nothing Apply, Deep Copies, JSON Equality, and a Diff That Writes Patches (RFC 6902 and RFC 6901)

**Goal:**
- Build the engine behind an HTTP `PATCH` request with `Content-Type: application/json-patch+json`: the client sends a **list of small operations** instead of the whole object, and the server applies them **all or nothing**.
  - **JSON Pointer (RFC 6901):** a path like `/orders/0/items/-` that names one place inside a JSON document. `""` is the whole document, `/` is the key `""` (the empty key), `~1` means `/` and `~0` means `~` inside a key.
  - **JSON Patch (RFC 6902):** six operations: `add`, `remove`, `replace`, `move`, `copy`, `test`. Each names a `path` (and `from` for move and copy).
  - **Deciding:** operations run in order, each sees the result of the ones before; if **any** fails, the caller's document is unchanged and the whole patch is an error.
  - **Diff:** given two documents `a` and `b`, write a patch that turns `a` into `b`.
- Get every corner right: `~01` (the key `~1`, never `/`), `/a/` (the empty key inside `a`), `01` `+1` `-0` (not array indexes), `-` (after the last element, for `add` only), `add` at index = size (append) vs size + 1 (error), `add` over an existing key (replace, same place), `move` into its own child, `/a` vs `/ab/x` (not a parent!), `copy` must be deep, `test` with `1` vs `true` and `{x,y}` vs `{y,x}`.
- Know the numbers: **54 hand rows** (the RFC's Appendix A examples as I remember them, plus my corner rows) and **3,000 random patches** with 7,329 operations give the **same result in an independent Python version: 0 differences**; 3,000 of 3,000 diffs round-trip.
- Ready for: "Implement JSON Patch", "Design a PATCH endpoint", "Why is `PUT` with the whole object risky?", "How do collaborative editors send changes?", "Write a JSON diff".

**Run:** `javac JsonPatchLab.java && java JsonPatchLab` on JDK 21 (about 0.5 s: 54 hand rows, 3,000 random patches with four properties, then 11 planted bugs). `java JsonPatchLab FILE` also writes the dump for `xcheck.py`. `javac BuiltIns.java && java BuiltIns` shows the JDK pieces in Section 8.

**How this was verified, honestly:**
- `JsonPatchLab` ran on JDK 21 (21.0.13.1) on Linux on 9 Dec 2026 (IST), using only the JDK. It printed the same output on 6 runs (md5 `0a756885`), and the pasted output is a 7th. `BuiltIns` too (md5 `44e24a6e`, 3 runs).
- **From memory:** the rules of RFC 6901 and RFC 6902 and the examples of RFC 6902's Appendix A (the hand rows named `A.1`…`A.16`; I skipped A.13, an invalid document with two `op` members, because my reader keeps the last one). There is no JSON Patch library on this box to compare with, so the rules were not checked against another implementation.
- **One choice is mine, not the RFC's:** `remove` with the path `""` (the whole document) is refused (`bad op`); libraries differ here.
- **What was checked on the box:**
  - 54 hand rows give exactly the expected result.
  - **3,000 random documents and patches** (keys like `~`, `/`, `a/b`, `~1`, `""`, `a` and `ab`; tokens like `-`, `01`, `+1`, `-0`, `~2`): four properties hold every time (apply never changes its input; `test` of the whole result against itself passes; `apply(a, diff(a, b))` equals `b`; escaping and parsing a pointer gives the keys back). **9,565 checks, 0 failed.**
  - **11 planted bugs:** each fails at least one check (Section 7's last block).
- **An independent check:** `xcheck.py` is a Python version written the other way round (a regular expression unescapes the pointer in one pass, a recursive walk returns the parent, equality is type-strict). **0 of 3,000 results differ**, Python turns every Java diff into `b` (0 failures), and all 54 hand rows give the same result. A test of the test flips 100 results in a copy: it reports exactly 100.
- **What I changed after a run, disclosed:**
  - The first lab run crashed with `StackOverflowError` while it re-ran the planted bug `COPY_SHALLOW`: a shallow `copy` from `/a` into `/a/x` puts a container **inside itself**, and the writer recursed for ever. I added a `catch` so that the bug is counted (a real lesson: Section 12). The correct program never builds a cycle.
  - While adding that `catch`, my edit pushed the "apply never changes its input" check into a comment; the next run showed 6,565 checks and `NOT_ATOMIC` as MISSED. I put the check back (9,565 checks; `NOT_ATOMIC` fails 384). The numbers here are from after both fixes.
  - In `BuiltIns` I fixed two confusing output lines (a `TreeMap` comparison that compared different values, and a stray bracket) before the md5 above.

---

## 1. Words you need today
- **JSON document:** one JSON value: an object `{}`, an array `[]`, a string, a number, `true`, `false` or `null`.
- **Member:** one key-value pair of an object (`"foo": "bar"`).
- **JSON Pointer:** a string naming one place in a document: `/` then a token, `/` then a token, and so on. `""` = the whole document.
- **Reference token (token):** one piece between slashes after unescaping, e.g. `orders`, `0`, `-`.
- **Escape:** `~0` stands for `~` and `~1` for `/` inside a token, because a raw `/` would end the token.
- **Array index:** a token that is `0` or a positive number with no leading zero (`01`, `+1`, `-0` are not indexes).
- **`-` (dash):** the place **after the last element** of an array; only `add` can use it (append).
- **Operation:** one object of the patch: `{"op": "add", "path": "/a", "value": 1}`.
- **Atomic (all or nothing):** either every operation succeeds or the document stays exactly as it was.
- **Deep copy:** a copy of a value and of every container inside it, so nothing is shared.
- **JSON equality:** objects are equal when they have the same members (any order); arrays when they have the same elements in the same order; `1` is never equal to `true` or to `"1"`.
- **Diff:** a patch computed from two documents that turns the first into the second.
- **Merge Patch (RFC 7396):** the simpler "send a partial object" format from [Backend Day 15](../backend/day-15-rest-best-practices.md); it can't add into an array, move or test.

**Real-life analogy:** a teacher correcting a class register over the phone. Instead of reading out all 40 names again (a `PUT` of the whole object), she says: "Row 3: change the marks to 78 (replace). Insert a new student after row 5 (add). Strike off row 12 (remove). But first, check that row 3 is still Vignesh (test)." The clerk does **all** the changes or none, because a half-corrected register is worse than an old one.

## 2. Requirements
**Functional:**
- `pointer(String)`: tokens, with `~1` → `/` and `~0` → `~`, rejecting `~` followed by anything else and a pointer that doesn't start with `/` (except `""`).
- `apply(doc, patch)`: run the operations in order on a **copy**; return the new document or an error (`bad op`, `bad pointer`, `bad index`, `no such path`, `test failed`, `move into child`).
- The six operations exactly:
  - `add`: an object member is created or **replaced**; in an array the value is **inserted** at the index (0 … size) or appended at `-`; `""` replaces the whole document.
  - `remove`: the target must exist; array elements after it shift left.
  - `replace`: the target must exist (it's `remove` + `add`, but keeps the member's place).
  - `move`: `from` must exist and must not be a proper parent of `path`; then remove from `from`, add at `path`.
  - `copy`: `from` must exist; add a deep copy at `path`.
  - `test`: the value at `path` must be JSON-equal to `value`.
- Members other than `op`, `path`, `from`, `value` are ignored (A.11).
- `diff(a, b)`: a patch with `apply(a, diff(a, b))` JSON-equal to `b`.

**Non-functional:**
- No sharing: after `copy`, changing one copy never changes the other; the caller's document is never changed.
- Linear cost per operation in the size of the touched path (plus the array shift for insert or remove).
- Clear error kinds, so an API can answer `400` (a bad patch) vs `409`/`422` (a patch that doesn't fit the document; see Section 11).

**Out of scope (Section 11):** numbers with fractions and exponents (`1.0` vs `1`), very large documents (streaming), concurrent patches, JSON Patch for XML.

## 3. Entities and responsibilities
| Piece | Responsibility | Lab name |
|---|---|---|
| JSON reader/writer | text ↔ `LinkedHashMap` / `ArrayList` / `String` / `Long` / `Boolean` / `NULL` | `parse`, `json` |
| Pointer parser | split on `/`, check and unescape `~0` `~1` | `pointer`, `esc` |
| Index rule | `-`, digits, no leading zero, range | `index` |
| Navigator | one step down; the whole path | `child`, `get` |
| Operations | add, remove, replace (move, copy and test are built from them) | `add`, `remove`, `replace`, `step` |
| Patch runner | copy first, run in order, all or nothing | `apply`, `result` |
| Equality | JSON equality for `test` | `same` |
| Copier | deep copies for `add`, `copy` and the start of `apply` | `copy` |
| Differ | writes a patch from two documents | `diff` |

## 4. The flow
**`{"foo":["all","grass","cows","eat"]}` with `[{"op":"move","from":"/foo/1","path":"/foo/3"}]` (A.7):**
1. `apply` deep-copies the document; all work happens on the copy.
2. `from` = `/foo/1` → tokens `["foo", "1"]`; the value there is `"grass"`.
3. Is `["foo","1"]` a proper prefix of `["foo","3"]`? No (the second tokens differ), so it's not "into its own child".
4. `remove` `/foo/1`: the array becomes `["all","cows","eat"]` (the elements after index 1 shift left).
5. `add` `/foo/3` with `"grass"`: index 3 = the new size, allowed, so it's appended → `["all","cows","eat","grass"]`.
6. No more operations: the copy becomes the result. (Note step 5 uses the index **after** the removal; that is how the RFC defines `move`.)

**A failing patch, `[{"op":"add","path":"/b","value":2},{"op":"remove","path":"/zz"}]` on `{"a":1}`:** the `add` changes the copy to `{"a":1,"b":2}`; the `remove` finds no `zz` → error. The copy is thrown away; the caller still holds `{"a":1}`.

## 5. APIs
```java
List<String> pointer(String p);                 // "" -> [], "/a~1b/0" -> ["a/b", "0"]; throws "bad pointer"
String esc(String key);                         // "a/b~" -> "a~1b~0"
Object get(Object doc, List<String> tokens);    // the value there, or "no such path" / "bad index"
Object apply(Object doc, Object patch);         // a new document; the input is never changed; throws PatchError(kind)
void diff(Object a, Object b, String path, List<Object> out);   // appends operations that turn a into b
```
- A Spring controller would take `@RequestBody JsonNode patch` with `consumes = "application/json-patch+json"`, load the entity, convert it to a tree, apply, validate, convert back and save (from memory: libraries such as `zjsonpatch` or `json-patch` for Jackson do the apply step).
- Errors carry a **kind** and the **index of the failing operation**, so the response can say "operation 2: no such path `/zz`".

## 6. The key design decisions
1. **Work on a deep copy, swap at the end.** That makes the patch atomic for free (`NOT_ATOMIC` fails 384 checks: the caller's document changed).
2. **Split with limit -1.** `"/a/".substring(1).split("/")` drops the trailing empty token, so `/a/` (the empty key inside `a`) silently becomes `/a` (`SPLIT_DROPS_EMPTY` fails 341 checks and changes 1,701 of 3,000 results).
3. **Unescape `~1` before `~0`.** Otherwise `~01` turns into `~1` and then into `/` (`UNESCAPE_ORDER` fails 709 checks).
4. **Check array tokens yourself; don't trust `Integer.parseInt`.** It accepts `+1`, `-0`, `01` and even Arabic-Indic digits (`PARSEINT_INDEX` fails 3 checks, 26 results differ; `LEADING_ZERO_OK` fails 1 check, 8 results differ).
5. **`add` inserts into arrays, it doesn't overwrite** (`ADD_SETS_IN_ARRAY` fails 2 checks, 37 results), and index = size is allowed (`INDEX_EQ_SIZE_REJECTED` fails 2 checks, 6 results).
6. **`replace` and `remove` need the target to exist** (`REPLACE_CREATES` fails 1 check, 33 results).
7. **Compare pointers by tokens, not by string prefix,** for "move into its own child": `/a` is a string prefix of `/ab/x` but not a parent (`MOVE_PREFIX_BY_STRING` fails 1 hand row; my random patches never hit it, which is why the row exists).
8. **Deep-copy every value you insert** (`COPY_SHALLOW` fails 19 checks: shared subtrees, and sometimes a container inside itself).
9. **JSON equality, not text equality, for `test`** (`TEST_ORDERED_OBJECTS` fails 37 checks: `{"x":1,"y":2}` vs `{"y":2,"x":1}`).
10. **Represent JSON `null` with its own object (`NULL`),** so "the member is `null`" and "there is no member" stay different (`containsKey`, never `get(...) == null`).
11. **`LinkedHashMap` for objects:** key order is kept (it doesn't matter for equality, but people read the output), and `put` on an existing key keeps its place, so `add` and `replace` on a member don't move it.

## 7. The full program
```java
import java.io.*; import java.util.*;
public class JsonPatchLab {   // LLD Day 131: JSON Pointer (RFC 6901) + JSON Patch (RFC 6902): add, remove, replace, move, copy, test; all or nothing; a diff that makes patches
    enum Bug { NONE, UNESCAPE_ORDER, SPLIT_DROPS_EMPTY, LEADING_ZERO_OK, PARSEINT_INDEX, ADD_SETS_IN_ARRAY, INDEX_EQ_SIZE_REJECTED, NOT_ATOMIC, MOVE_PREFIX_BY_STRING, COPY_SHALLOW, REPLACE_CREATES, TEST_ORDERED_OBJECTS }
    static Bug bug = Bug.NONE;
    static final Object NULL = new Object() { public String toString() { return "null"; } };   // JSON null (Java null would mix up "missing" and "null")
    static class PatchError extends RuntimeException { PatchError(String m) { super(m, null, false, false); } }

    // ---------- a small JSON reader and writer (LLD Day 100 does this fully; here: objects, arrays, strings, integers, true/false/null)
    static String src; static int at;
    static Object parse(String s) { src = s; at = 0; Object v = value(); ws(); if (at != src.length()) throw new IllegalArgumentException("text after the value at " + at); return v; }
    static void ws() { while (at < src.length() && " \t\n\r".indexOf(src.charAt(at)) >= 0) at++; }
    static void expect(char c) { ws(); if (src.charAt(at) != c) throw new IllegalArgumentException("expected " + c + " at " + at); at++; }
    static Object value() { ws(); char c = src.charAt(at);
        if (c == '{') { at++; Map<String, Object> m = new LinkedHashMap<>(); ws(); if (src.charAt(at) == '}') { at++; return m; }
            while (true) { ws(); String k = str(); expect(':'); m.put(k, value()); ws(); if (src.charAt(at) == ',') { at++; continue; } expect('}'); return m; } }
        if (c == '[') { at++; List<Object> l = new ArrayList<>(); ws(); if (src.charAt(at) == ']') { at++; return l; }
            while (true) { l.add(value()); ws(); if (src.charAt(at) == ',') { at++; continue; } expect(']'); return l; } }
        if (c == '"') return str();
        if (src.startsWith("true", at)) { at += 4; return Boolean.TRUE; }
        if (src.startsWith("false", at)) { at += 5; return Boolean.FALSE; }
        if (src.startsWith("null", at)) { at += 4; return NULL; }
        int b = at; if (c == '-') at++; while (at < src.length() && src.charAt(at) >= '0' && src.charAt(at) <= '9') at++;
        return Long.parseLong(src.substring(b, at)); }
    static String str() { expect('"'); StringBuilder sb = new StringBuilder();
        while (true) { char c = src.charAt(at++); if (c == '"') return sb.toString(); if (c != '\\') { sb.append(c); continue; }
            char e = src.charAt(at++);
            switch (e) { case 'n' -> sb.append('\n'); case 't' -> sb.append('\t'); case 'r' -> sb.append('\r'); case 'b' -> sb.append('\b'); case 'f' -> sb.append('\f');
                case 'u' -> { sb.append((char) Integer.parseInt(src.substring(at, at + 4), 16)); at += 4; } default -> sb.append(e); } } }
    static String json(Object v) { StringBuilder sb = new StringBuilder(); write(v, sb); return sb.toString(); }
    static void write(Object v, StringBuilder sb) {
        if (v instanceof Map<?, ?> m) { sb.append('{'); boolean first = true; for (var e : m.entrySet()) { if (!first) sb.append(','); first = false; quote((String) e.getKey(), sb); sb.append(':'); write(e.getValue(), sb); } sb.append('}'); }
        else if (v instanceof List<?> l) { sb.append('['); for (int i = 0; i < l.size(); i++) { if (i > 0) sb.append(','); write(l.get(i), sb); } sb.append(']'); }
        else if (v instanceof String s) quote(s, sb); else sb.append(v); }
    static void quote(String s, StringBuilder sb) { sb.append('"');
        for (char c : s.toCharArray()) switch (c) { case '"' -> sb.append("\\\""); case '\\' -> sb.append("\\\\"); case '\n' -> sb.append("\\n"); case '\t' -> sb.append("\\t");
            case '\r' -> sb.append("\\r"); case '\b' -> sb.append("\\b"); case '\f' -> sb.append("\\f"); default -> { if (c < 0x20) sb.append(String.format("\\u%04x", (int) c)); else sb.append(c); } }
        sb.append('"'); }
    @SuppressWarnings("unchecked") static Object copy(Object v) {   // deep copy, so a copied or added value never shares a container with anything else
        if (v instanceof Map<?, ?> m) { Map<String, Object> r = new LinkedHashMap<>(); for (var e : m.entrySet()) r.put((String) e.getKey(), copy(e.getValue())); return r; }
        if (v instanceof List<?> l) { List<Object> r = new ArrayList<>(); for (Object x : l) r.add(copy(x)); return r; }
        return v; }
    static boolean same(Object a, Object b) {   // JSON equality: objects ignore key order, arrays keep it; 1 is not true
        if (bug == Bug.TEST_ORDERED_OBJECTS) return json(a).equals(json(b));
        return Objects.equals(a, b); }        // LinkedHashMap.equals is the Map contract (same entries, any order); ArrayList.equals is in order; Long.equals(Boolean) is false

    // ---------- JSON Pointer
    static List<String> pointer(String p) {
        if (p.isEmpty()) return List.of();                                   // "" is the whole document
        if (p.charAt(0) != '/') throw new PatchError("bad pointer");
        String body = p.substring(1); String[] parts = bug == Bug.SPLIT_DROPS_EMPTY ? body.split("/") : body.split("/", -1);   // limit -1 keeps "" tokens: "/a/" is ["a", ""]
        List<String> out = new ArrayList<>();
        for (String t : parts) {
            for (int i = 0; i < t.length(); i++) if (t.charAt(i) == '~' && (i + 1 == t.length() || "01".indexOf(t.charAt(i + 1)) < 0)) throw new PatchError("bad pointer");
            out.add(bug == Bug.UNESCAPE_ORDER ? t.replace("~0", "~").replace("~1", "/") : t.replace("~1", "/").replace("~0", "~")); }   // ~1 first, then ~0
        return out; }
    static String esc(String key) { return key.replace("~", "~0").replace("/", "~1"); }   // ~ first, then /
    static int index(String t, int size, boolean forAdd) {   // an array token: "-" (only for add), or digits without a leading zero
        if (t.equals("-")) { if (forAdd) return size; throw new PatchError("no such path"); }
        int i;
        if (bug == Bug.PARSEINT_INDEX) { try { i = Integer.parseInt(t); } catch (NumberFormatException e) { throw new PatchError("bad index"); } if (i < 0) throw new PatchError("bad index"); }
        else { if (t.isEmpty() || !t.chars().allMatch(c -> c >= '0' && c <= '9')) throw new PatchError("bad index");
            if (t.length() > 1 && t.charAt(0) == '0' && bug != Bug.LEADING_ZERO_OK) throw new PatchError("bad index");
            if (t.length() > 9) throw new PatchError("no such path");
            i = Integer.parseInt(t); }
        int limit = forAdd && bug != Bug.INDEX_EQ_SIZE_REJECTED ? size : size - 1;
        if (i > limit) throw new PatchError("no such path");
        return i; }
    static Object child(Object c, String t) {
        if (c instanceof Map<?, ?> m) { if (!m.containsKey(t)) throw new PatchError("no such path"); return m.get(t); }
        if (c instanceof List<?> l) return l.get(index(t, l.size(), false));
        throw new PatchError("no such path"); }                               // a string, number, true/false/null has no children
    static Object get(Object doc, List<String> ts) { Object c = doc; for (String t : ts) c = child(c, t); return c; }

    // ---------- JSON Patch
    static final Set<String> OPS = Set.of("add", "remove", "replace", "move", "copy", "test");
    static Object apply(Object doc, Object patch) {
        if (!(patch instanceof List<?> ops)) throw new PatchError("bad op");
        Object[] root = { bug == Bug.NOT_ATOMIC ? doc : copy(doc) };       // work on a copy: if any operation fails, the caller's document is untouched
        for (Object o : ops) step(root, o);
        return root[0]; }
    static Object need(Map<?, ?> m, String k) { if (!m.containsKey(k)) throw new PatchError("bad op"); return m.get(k); }
    static String from(Map<?, ?> m) { if (!(m.get("from") instanceof String f)) throw new PatchError("bad op"); return f; }
    static void step(Object[] root, Object o) {
        if (!(o instanceof Map<?, ?> m) || !(m.get("op") instanceof String op) || !OPS.contains(op) || !(m.get("path") instanceof String ps)) throw new PatchError("bad op");
        List<String> path = pointer(ps);                                      // other members ("xyz": 123) are ignored
        switch (op) {
            case "add" -> add(root, path, copy(need(m, "value")));
            case "remove" -> remove(root, path);
            case "replace" -> replace(root, path, copy(need(m, "value")));
            case "move" -> { String fs = from(m); List<String> f = pointer(fs); Object v = get(root[0], f);
                boolean intoChild = bug == Bug.MOVE_PREFIX_BY_STRING ? ps.startsWith(fs) && !ps.equals(fs) : f.size() < path.size() && path.subList(0, f.size()).equals(f);
                if (intoChild) throw new PatchError("move into child");
                remove(root, f); add(root, path, v); }
            case "copy" -> { Object v = get(root[0], pointer(from(m))); add(root, path, bug == Bug.COPY_SHALLOW ? v : copy(v)); }
            default -> { Object v = need(m, "value"); if (!same(get(root[0], path), v)) throw new PatchError("test failed"); } } }
    @SuppressWarnings("unchecked") static void add(Object[] root, List<String> path, Object v) {
        if (path.isEmpty()) { root[0] = v; return; }
        Object parent = get(root[0], path.subList(0, path.size() - 1)); String last = path.get(path.size() - 1);
        if (parent instanceof Map<?, ?> m) ((Map<String, Object>) m).put(last, v);   // an existing member is replaced (it keeps its place)
        else if (parent instanceof List<?> l0) { List<Object> l = (List<Object>) l0; int i = index(last, l.size(), true);
            if (bug == Bug.ADD_SETS_IN_ARRAY && i < l.size()) l.set(i, v); else l.add(i, v); }   // insert: the elements from i move right
        else throw new PatchError("no such path"); }
    static void remove(Object[] root, List<String> path) {
        if (path.isEmpty()) throw new PatchError("bad op");                   // my choice: removing the whole document is refused
        Object parent = get(root[0], path.subList(0, path.size() - 1)); String last = path.get(path.size() - 1);
        if (parent instanceof Map<?, ?> m) { if (!m.containsKey(last)) throw new PatchError("no such path"); m.remove(last); }
        else if (parent instanceof List<?> l) l.remove(index(last, l.size(), false));
        else throw new PatchError("no such path"); }
    @SuppressWarnings("unchecked") static void replace(Object[] root, List<String> path, Object v) {
        if (path.isEmpty()) { root[0] = v; return; }
        Object parent = get(root[0], path.subList(0, path.size() - 1)); String last = path.get(path.size() - 1);
        if (parent instanceof Map<?, ?> m) { if (!m.containsKey(last) && bug != Bug.REPLACE_CREATES) throw new PatchError("no such path"); ((Map<String, Object>) m).put(last, v); }
        else if (parent instanceof List<?> l) ((List<Object>) l).set(index(last, l.size(), false), v);
        else throw new PatchError("no such path"); }
    static String result(Object doc, Object patch) { try { return json(apply(doc, patch)); } catch (PatchError e) { return "error: " + e.getMessage(); } }

    // ---------- diff: a patch that turns a into b
    static Map<String, Object> op(String op, String path, Object v) { Map<String, Object> m = new LinkedHashMap<>(); m.put("op", op); m.put("path", path); if (v != null) m.put("value", copy(v)); return m; }
    static void diff(Object a, Object b, String p, List<Object> out) {
        if (a instanceof Map<?, ?> x && b instanceof Map<?, ?> y) {
            for (Object k : x.keySet()) if (!y.containsKey(k)) out.add(op("remove", p + "/" + esc((String) k), null));
            for (Object k : x.keySet()) if (y.containsKey(k)) diff(x.get(k), y.get(k), p + "/" + esc((String) k), out);
            for (Object k : y.keySet()) if (!x.containsKey(k)) out.add(op("add", p + "/" + esc((String) k), y.get(k)));
        } else if (a instanceof List<?> x && b instanceof List<?> y) {
            int n = Math.min(x.size(), y.size());
            for (int i = 0; i < n; i++) diff(x.get(i), y.get(i), p + "/" + i, out);
            for (int i = x.size() - 1; i >= n; i--) out.add(op("remove", p + "/" + i, null));   // from the end, so the indexes don't shift
            for (int i = n; i < y.size(); i++) out.add(op("add", p + "/-", y.get(i)));
        } else if (!same(a, b)) out.add(op("replace", p, b)); }

    // ---------- the checks
    static final String[][] ROWS = {   // name, document, patch, expected
        {"A.1 add a member", "{\"foo\":\"bar\"}", "[{\"op\":\"add\",\"path\":\"/baz\",\"value\":\"qux\"}]", "{\"foo\":\"bar\",\"baz\":\"qux\"}"},
        {"A.2 add into an array", "{\"foo\":[\"bar\",\"baz\"]}", "[{\"op\":\"add\",\"path\":\"/foo/1\",\"value\":\"qux\"}]", "{\"foo\":[\"bar\",\"qux\",\"baz\"]}"},
        {"A.3 remove a member", "{\"baz\":\"qux\",\"foo\":\"bar\"}", "[{\"op\":\"remove\",\"path\":\"/baz\"}]", "{\"foo\":\"bar\"}"},
        {"A.4 remove from an array", "{\"foo\":[\"bar\",\"qux\",\"baz\"]}", "[{\"op\":\"remove\",\"path\":\"/foo/1\"}]", "{\"foo\":[\"bar\",\"baz\"]}"},
        {"A.5 replace", "{\"baz\":\"qux\",\"foo\":\"bar\"}", "[{\"op\":\"replace\",\"path\":\"/baz\",\"value\":\"boo\"}]", "{\"baz\":\"boo\",\"foo\":\"bar\"}"},
        {"A.6 move a member", "{\"foo\":{\"bar\":\"baz\",\"waldo\":\"fred\"},\"qux\":{\"corge\":\"grault\"}}", "[{\"op\":\"move\",\"from\":\"/foo/waldo\",\"path\":\"/qux/thud\"}]", "{\"foo\":{\"bar\":\"baz\"},\"qux\":{\"corge\":\"grault\",\"thud\":\"fred\"}}"},
        {"A.7 move in an array", "{\"foo\":[\"all\",\"grass\",\"cows\",\"eat\"]}", "[{\"op\":\"move\",\"from\":\"/foo/1\",\"path\":\"/foo/3\"}]", "{\"foo\":[\"all\",\"cows\",\"eat\",\"grass\"]}"},
        {"A.8 tests that pass", "{\"baz\":\"qux\",\"foo\":[\"a\",2,\"c\"]}", "[{\"op\":\"test\",\"path\":\"/baz\",\"value\":\"qux\"},{\"op\":\"test\",\"path\":\"/foo/1\",\"value\":2}]", "{\"baz\":\"qux\",\"foo\":[\"a\",2,\"c\"]}"},
        {"A.9 a test that fails", "{\"baz\":\"qux\"}", "[{\"op\":\"test\",\"path\":\"/baz\",\"value\":\"bar\"}]", "error: test failed"},
        {"A.10 add a nested object", "{\"foo\":\"bar\"}", "[{\"op\":\"add\",\"path\":\"/child\",\"value\":{\"grandchild\":{}}}]", "{\"foo\":\"bar\",\"child\":{\"grandchild\":{}}}"},
        {"A.11 unknown members ignored", "{\"foo\":\"bar\"}", "[{\"op\":\"add\",\"path\":\"/baz\",\"value\":\"qux\",\"xyz\":123}]", "{\"foo\":\"bar\",\"baz\":\"qux\"}"},
        {"A.12 add under a missing parent", "{\"foo\":\"bar\"}", "[{\"op\":\"add\",\"path\":\"/baz/bat\",\"value\":\"qux\"}]", "error: no such path"},
        {"A.14 ~01 means the key ~1", "{\"/\":9,\"~1\":10}", "[{\"op\":\"test\",\"path\":\"/~01\",\"value\":10}]", "{\"/\":9,\"~1\":10}"},
        {"A.15 10 is not \"10\"", "{\"/\":9,\"~1\":10}", "[{\"op\":\"test\",\"path\":\"/~01\",\"value\":\"10\"}]", "error: test failed"},
        {"A.16 add an array with -", "{\"foo\":[\"bar\"]}", "[{\"op\":\"add\",\"path\":\"/foo/-\",\"value\":[\"abc\",\"def\"]}]", "{\"foo\":[\"bar\",[\"abc\",\"def\"]]}"},
        {"~1 is a slash in a key", "{\"a/b\":1}", "[{\"op\":\"replace\",\"path\":\"/a~1b\",\"value\":2}]", "{\"a/b\":2}"},
        {"add at index = size appends", "{\"a\":[1,2]}", "[{\"op\":\"add\",\"path\":\"/a/2\",\"value\":3}]", "{\"a\":[1,2,3]}"},
        {"add at size + 1", "{\"a\":[1,2]}", "[{\"op\":\"add\",\"path\":\"/a/3\",\"value\":3}]", "error: no such path"},
        {"leading zero 01", "{\"a\":[1,2]}", "[{\"op\":\"add\",\"path\":\"/a/01\",\"value\":3}]", "error: bad index"},
        {"a plus sign +1", "{\"a\":[1,2]}", "[{\"op\":\"replace\",\"path\":\"/a/+1\",\"value\":3}]", "error: bad index"},
        {"minus zero -0", "{\"a\":[1,2]}", "[{\"op\":\"remove\",\"path\":\"/a/-0\"}]", "error: bad index"},
        {"remove /a/- (no element there)", "{\"a\":[1]}", "[{\"op\":\"remove\",\"path\":\"/a/-\"}]", "error: no such path"},
        {"remove a missing member", "{\"a\":1}", "[{\"op\":\"remove\",\"path\":\"/b\"}]", "error: no such path"},
        {"replace a missing member", "{\"a\":1}", "[{\"op\":\"replace\",\"path\":\"/b\",\"value\":2}]", "error: no such path"},
        {"add over a member keeps its place", "{\"a\":1,\"b\":2}", "[{\"op\":\"add\",\"path\":\"/a\",\"value\":9}]", "{\"a\":9,\"b\":2}"},
        {"add at \"\" replaces the document", "{\"a\":1}", "[{\"op\":\"add\",\"path\":\"\",\"value\":[1]}]", "[1]"},
        {"replace the document", "[1,2]", "[{\"op\":\"replace\",\"path\":\"\",\"value\":{\"x\":true}}]", "{\"x\":true}"},
        {"remove the document (refused)", "{\"a\":1}", "[{\"op\":\"remove\",\"path\":\"\"}]", "error: bad op"},
        {"a pointer without /", "{\"a\":1}", "[{\"op\":\"remove\",\"path\":\"a\"}]", "error: bad pointer"},
        {"~2 is not an escape", "{\"a\":1}", "[{\"op\":\"test\",\"path\":\"/~2\",\"value\":1}]", "error: bad pointer"},
        {"a lone ~ at the end", "{\"a~\":1}", "[{\"op\":\"remove\",\"path\":\"/a~\"}]", "error: bad pointer"},
        {"\"/\" is the empty key", "{\"\":1,\"a\":2}", "[{\"op\":\"test\",\"path\":\"/\",\"value\":1}]", "{\"\":1,\"a\":2}"},
        {"\"/a/\" is the empty key inside a", "{\"a\":{\"\":2,\"b\":3}}", "[{\"op\":\"remove\",\"path\":\"/a/\"}]", "{\"a\":{\"b\":3}}"},
        {"move into its own child", "{\"a\":{\"b\":1}}", "[{\"op\":\"move\",\"from\":\"/a\",\"path\":\"/a/c\"}]", "error: move into child"},
        {"/a is not a parent of /ab/x", "{\"a\":1,\"ab\":{}}", "[{\"op\":\"move\",\"from\":\"/a\",\"path\":\"/ab/x\"}]", "{\"ab\":{\"x\":1}}"},
        {"move to the same path", "{\"a\":1,\"b\":2}", "[{\"op\":\"move\",\"from\":\"/a\",\"path\":\"/a\"}]", "{\"b\":2,\"a\":1}"},
        {"move from a missing path", "{\"a\":1}", "[{\"op\":\"move\",\"from\":\"/z\",\"path\":\"/b\"}]", "error: no such path"},
        {"copy is deep", "{\"a\":{\"x\":1}}", "[{\"op\":\"copy\",\"from\":\"/a\",\"path\":\"/b\"},{\"op\":\"replace\",\"path\":\"/b/x\",\"value\":2}]", "{\"a\":{\"x\":1},\"b\":{\"x\":2}}"},
        {"all or nothing", "{\"a\":1}", "[{\"op\":\"add\",\"path\":\"/b\",\"value\":2},{\"op\":\"remove\",\"path\":\"/zz\"}]", "error: no such path"},
        {"test ignores key order", "{\"a\":{\"x\":1,\"y\":2}}", "[{\"op\":\"test\",\"path\":\"/a\",\"value\":{\"y\":2,\"x\":1}}]", "{\"a\":{\"x\":1,\"y\":2}}"},
        {"test keeps array order", "{\"a\":[1,2]}", "[{\"op\":\"test\",\"path\":\"/a\",\"value\":[2,1]}]", "error: test failed"},
        {"test null at a member", "{\"a\":null}", "[{\"op\":\"test\",\"path\":\"/a\",\"value\":null}]", "{\"a\":null}"},
        {"test null at a missing member", "{}", "[{\"op\":\"test\",\"path\":\"/a\",\"value\":null}]", "error: no such path"},
        {"1 is not true", "{\"a\":1}", "[{\"op\":\"test\",\"path\":\"/a\",\"value\":true}]", "error: test failed"},
        {"an unknown op", "{}", "[{\"op\":\"frob\",\"path\":\"/a\"}]", "error: bad op"},
        {"add without value", "{}", "[{\"op\":\"add\",\"path\":\"/a\"}]", "error: bad op"},
        {"add with value null", "{}", "[{\"op\":\"add\",\"path\":\"/a\",\"value\":null}]", "{\"a\":null}"},
        {"move without from", "{\"a\":1}", "[{\"op\":\"move\",\"path\":\"/b\"}]", "error: bad op"},
        {"a child of a number", "{\"a\":5}", "[{\"op\":\"add\",\"path\":\"/a/b\",\"value\":1}]", "error: no such path"},
        {"through an array", "{\"a\":[{\"b\":1}]}", "[{\"op\":\"replace\",\"path\":\"/a/0/b\",\"value\":2}]", "{\"a\":[{\"b\":2}]}"},
        {"- in the middle", "{\"a\":[1]}", "[{\"op\":\"add\",\"path\":\"/a/-/x\",\"value\":1}]", "error: no such path"},
        {"an empty patch", "{\"a\":1}", "[]", "{\"a\":1}"},
        {"a patch that is not an array", "{\"a\":1}", "{\"op\":\"remove\",\"path\":\"/a\"}", "error: bad op"},
        {"later ops see earlier ones", "{\"a\":[]}", "[{\"op\":\"add\",\"path\":\"/a/-\",\"value\":1},{\"op\":\"add\",\"path\":\"/a/0\",\"value\":0},{\"op\":\"test\",\"path\":\"/a\",\"value\":[0,1]}]", "{\"a\":[0,1]}"},
    };
    static int checks, failed; static StringBuilder firstFail = new StringBuilder();
    static void ok(boolean c, String what) { checks++; if (!c) { failed++; if (firstFail.length() == 0) firstFail.append(what); } }
    static final String[] KEYS = {"a", "ab", "b", "~", "/", "a/b", "~1", "0", ""};
    static final Object[] SCALARS = {0L, 1L, 2L, "x", "y", Boolean.TRUE, Boolean.FALSE, NULL};
    static Object rv(Random R, int d) { int c = R.nextInt(10);
        if (c < 3 && d < 3) { Map<String, Object> m = new LinkedHashMap<>(); int n = R.nextInt(4); for (int i = 0; i < n; i++) m.put(KEYS[R.nextInt(KEYS.length)], rv(R, d + 1)); return m; }
        if (c < 5 && d < 3) { List<Object> l = new ArrayList<>(); int n = R.nextInt(4); for (int i = 0; i < n; i++) l.add(rv(R, d + 1)); return l; }
        return SCALARS[R.nextInt(SCALARS.length)]; }
    static void paths(Object v, String p, List<String> out) { out.add(p);
        if (v instanceof Map<?, ?> m) for (Object k : m.keySet()) paths(m.get(k), p + "/" + esc((String) k), out);
        if (v instanceof List<?> l) for (int i = 0; i < l.size(); i++) paths(l.get(i), p + "/" + i, out); }
    static final String[] ODD = {"-", "01", "+1", "-0", "~2", "~", "3", "0", "1", "zz", ""};
    static String rp(Random R, List<String> ps) { int c = R.nextInt(20);
        if (c == 0) return "a";                                               // no leading slash
        String p = ps.get(R.nextInt(ps.size()));
        if (c < 8) p += "/" + (R.nextBoolean() ? ODD[R.nextInt(ODD.length)] : esc(KEYS[R.nextInt(KEYS.length)]));
        return p; }
    static Object rpatch(Random R, Object doc) { List<String> ps = new ArrayList<>(); paths(doc, "", ps); List<Object> ops = new ArrayList<>(); int n = 1 + R.nextInt(4);
        String[] names = {"add", "add", "remove", "replace", "move", "copy", "test", "test"};
        for (int i = 0; i < n; i++) { Map<String, Object> m = new LinkedHashMap<>(); String op = R.nextInt(40) == 0 ? "frob" : names[R.nextInt(names.length)];
            m.put("op", op); String path = rp(R, ps); m.put("path", path);
            if ((op.equals("move") || op.equals("copy")) && R.nextInt(30) > 0) m.put("from", R.nextInt(4) == 0 ? path.substring(0, path.lastIndexOf('/') < 0 ? 0 : path.lastIndexOf('/')) : rp(R, ps));
            if (!op.equals("remove") && !op.equals("move") && !op.equals("copy") && R.nextInt(30) > 0) {
                Object v = rv(R, 1); if (op.equals("test") && R.nextInt(3) > 0) try { v = copy(get(doc, pointer(path))); if (v instanceof Map<?, ?> mm && R.nextBoolean()) v = shuffled(mm, R); } catch (PatchError e) { }
                m.put("value", v); }
            ops.add(m); }
        return ops; }
    static Map<String, Object> shuffled(Map<?, ?> m, Random R) { List<Object> ks = new ArrayList<>(m.keySet()); Collections.reverse(ks); Map<String, Object> r = new LinkedHashMap<>(); for (Object k : ks) r.put((String) k, m.get(k)); return r; }

    static String[] lab(PrintWriter dump, boolean print) {   // returns the random results (to compare a planted bug with the correct program)
        checks = failed = 0; firstFail.setLength(0);
        for (String[] r : ROWS) { String got = result(parse(r[1]), parse(r[2])); ok(got.equals(r[3]), r[0] + " got " + got);
            if (print) System.out.printf("  %-34s -> %s%n", r[0], got); }
        Random R = new Random(13101); int n = 3000; String[] out = new String[n]; Map<String, Integer> kinds = new TreeMap<>(); int roundTrips = 0, opsTotal = 0;
        for (int i = 0; i < n; i++) {
            Object doc = R.nextInt(5) == 0 ? rv(R, 2) : rv(R, 0); Object patch = rpatch(R, doc); String before = json(doc);
            try { out[i] = result(doc, patch); json(doc); } catch (StackOverflowError e) { out[i] = "error: a cycle"; ok(false, "a container inside itself"); doc = parse(before); }   // only a planted bug can build one
            ok(json(doc).equals(before), "apply changed its input " + before);   // property 1: the caller's document is never changed
            kinds.merge(out[i].startsWith("error") ? out[i] : "applied", 1, Integer::sum); opsTotal += ((List<?>) patch).size();
            if (!out[i].startsWith("error")) {                               // property 2: "test" of the whole result against itself passes
                Object res = parse(out[i]); List<Object> t = new ArrayList<>(); t.add(op("test", "", res)); ok(result(res, t).equals(out[i]), "test of the whole result failed " + out[i]); }
            Object b = rv(R, 0); List<Object> d = new ArrayList<>(); diff(doc, b, "", d);   // property 3: apply(a, diff(a, b)) equals b
            String dr = result(doc, d); boolean rt = !dr.startsWith("error") && same(parse(dr), b); ok(rt, "diff round trip " + before + " -> " + json(b) + " got " + dr); if (rt) roundTrips++;
            for (String p : List.of("/" + esc(KEYS[i % KEYS.length]) + "/" + esc(KEYS[(i / 9) % KEYS.length]))) ok(pointer(p).equals(List.of(KEYS[i % KEYS.length], KEYS[(i / 9) % KEYS.length])), "escape round trip " + p);   // property 4
            if (dump != null) { dump.println("P\t" + before + "\t" + json(patch) + "\t" + out[i]); dump.println("D\t" + before + "\t" + json(b) + "\t" + json(d)); } }
        if (print) { System.out.printf("== %,d random documents, %,d patches with %,d operations:%n", n, n, opsTotal);
            for (var e : kinds.entrySet()) System.out.printf("  %-24s %,d%n", e.getKey(), e.getValue());
            System.out.printf("  diff round trips that came back equal: %,d of %,d%n", roundTrips, n); }
        return out; }
    public static void main(String[] a) throws Exception {
        System.out.println("== hand rows (RFC 6902 Appendix A examples as I remember them, then my corner rows): name -> result");
        PrintWriter dump = a.length > 0 ? new PrintWriter(a[0]) : null;
        String[] good = lab(dump, true); if (dump != null) dump.close();
        System.out.printf("== %,d checks, %d failed%s%n", checks, failed, failed > 0 ? " (first: " + firstFail + ")" : "");
        System.out.println("== planted bugs: hand rows + properties that fail, and random results that differ from the correct program");
        for (Bug b : Bug.values()) { if (b == Bug.NONE) continue; bug = b; String[] got = lab(null, false); int diff = 0; for (int i = 0; i < got.length; i++) if (!got[i].equals(good[i])) diff++;
            System.out.printf("  %-24s %4d checks fail, %4d of 3,000 results differ%s%n", b, failed, diff, failed + diff == 0 ? "  MISSED" : ""); }
        bug = Bug.NONE;
    }
}
```

Real output (JDK 21):

```text
== hand rows (RFC 6902 Appendix A examples as I remember them, then my corner rows): name -> result
  A.1 add a member                   -> {"foo":"bar","baz":"qux"}
  A.2 add into an array              -> {"foo":["bar","qux","baz"]}
  A.3 remove a member                -> {"foo":"bar"}
  A.4 remove from an array           -> {"foo":["bar","baz"]}
  A.5 replace                        -> {"baz":"boo","foo":"bar"}
  A.6 move a member                  -> {"foo":{"bar":"baz"},"qux":{"corge":"grault","thud":"fred"}}
  A.7 move in an array               -> {"foo":["all","cows","eat","grass"]}
  A.8 tests that pass                -> {"baz":"qux","foo":["a",2,"c"]}
  A.9 a test that fails              -> error: test failed
  A.10 add a nested object           -> {"foo":"bar","child":{"grandchild":{}}}
  A.11 unknown members ignored       -> {"foo":"bar","baz":"qux"}
  A.12 add under a missing parent    -> error: no such path
  A.14 ~01 means the key ~1          -> {"/":9,"~1":10}
  A.15 10 is not "10"                -> error: test failed
  A.16 add an array with -           -> {"foo":["bar",["abc","def"]]}
  ~1 is a slash in a key             -> {"a/b":2}
  add at index = size appends        -> {"a":[1,2,3]}
  add at size + 1                    -> error: no such path
  leading zero 01                    -> error: bad index
  a plus sign +1                     -> error: bad index
  minus zero -0                      -> error: bad index
  remove /a/- (no element there)     -> error: no such path
  remove a missing member            -> error: no such path
  replace a missing member           -> error: no such path
  add over a member keeps its place  -> {"a":9,"b":2}
  add at "" replaces the document    -> [1]
  replace the document               -> {"x":true}
  remove the document (refused)      -> error: bad op
  a pointer without /                -> error: bad pointer
  ~2 is not an escape                -> error: bad pointer
  a lone ~ at the end                -> error: bad pointer
  "/" is the empty key               -> {"":1,"a":2}
  "/a/" is the empty key inside a    -> {"a":{"b":3}}
  move into its own child            -> error: move into child
  /a is not a parent of /ab/x        -> {"ab":{"x":1}}
  move to the same path              -> {"b":2,"a":1}
  move from a missing path           -> error: no such path
  copy is deep                       -> {"a":{"x":1},"b":{"x":2}}
  all or nothing                     -> error: no such path
  test ignores key order             -> {"a":{"x":1,"y":2}}
  test keeps array order             -> error: test failed
  test null at a member              -> {"a":null}
  test null at a missing member      -> error: no such path
  1 is not true                      -> error: test failed
  an unknown op                      -> error: bad op
  add without value                  -> error: bad op
  add with value null                -> {"a":null}
  move without from                  -> error: bad op
  a child of a number                -> error: no such path
  through an array                   -> {"a":[{"b":2}]}
  - in the middle                    -> error: no such path
  an empty patch                     -> {"a":1}
  a patch that is not an array       -> error: bad op
  later ops see earlier ones         -> {"a":[0,1]}
== 3,000 random documents, 3,000 patches with 7,329 operations:
  applied                  511
  error: bad index         125
  error: bad op            561
  error: bad pointer       374
  error: move into child   138
  error: no such path      1,016
  error: test failed       275
  diff round trips that came back equal: 3,000 of 3,000
== 9,565 checks, 0 failed
== planted bugs: hand rows + properties that fail, and random results that differ from the correct program
  UNESCAPE_ORDER            709 checks fail, 1308 of 3,000 results differ
  SPLIT_DROPS_EMPTY         341 checks fail, 1701 of 3,000 results differ
  LEADING_ZERO_OK             1 checks fail,    8 of 3,000 results differ
  PARSEINT_INDEX              3 checks fail,   26 of 3,000 results differ
  ADD_SETS_IN_ARRAY           2 checks fail,   37 of 3,000 results differ
  INDEX_EQ_SIZE_REJECTED      2 checks fail,    6 of 3,000 results differ
  NOT_ATOMIC                384 checks fail,    0 of 3,000 results differ
  MOVE_PREFIX_BY_STRING       1 checks fail,    0 of 3,000 results differ
  COPY_SHALLOW               19 checks fail,   18 of 3,000 results differ
  REPLACE_CREATES             1 checks fail,   33 of 3,000 results differ
  TEST_ORDERED_OBJECTS       37 checks fail,    6 of 3,000 results differ
```

**The independent check (`xcheck.py`, Python 3):**

```python
# Independent check for LLD Day 131: a Python JSON Patch written the other way round (regex pointer unescape in one pass,
# recursion that returns the parent container, type-strict equality because Python says True == 1) against Java's dump
import json, re, sys, random
class Err(Exception): pass
def tokens(p):
    if p == '': return []
    if not p.startswith('/'): raise Err('bad pointer')
    out = []
    for t in p[1:].split('/'):                          # Python's split keeps empty pieces
        if re.search(r'~(?![01])', t): raise Err('bad pointer')
        out.append(re.sub(r'~([01])', lambda m: '~' if m.group(1) == '0' else '/', t))   # one pass: ~01 -> ~1, never /
    return out
def idx(t, n, add):
    if t == '-':
        if add: return n
        raise Err('no such path')
    if not re.fullmatch(r'[0-9]+', t) or re.fullmatch(r'0[0-9]+', t): raise Err('bad index')
    i = int(t)
    if i > n or (i == n and not add): raise Err('no such path')
    return i
def walk(doc, ts):
    if not ts: return doc
    c = walk(doc, ts[:-1]); t = ts[-1]
    if isinstance(c, dict):
        if t not in c: raise Err('no such path')
        return c[t]
    if isinstance(c, list): return c[idx(t, len(c), False)]
    raise Err('no such path')
def eq(a, b):
    if type(a) is not type(b): return False
    if isinstance(a, dict): return a.keys() == b.keys() and all(eq(a[k], b[k]) for k in a)
    if isinstance(a, list): return len(a) == len(b) and all(eq(x, y) for x, y in zip(a, b))
    return a == b
def deep(v): return json.loads(json.dumps(v))
def put(box, ts, v, mode):                              # mode: add / replace / remove
    if not ts:
        if mode == 'remove': raise Err('bad op')
        box[0] = v; return
    par = walk(box[0], ts[:-1]); t = ts[-1]
    if isinstance(par, dict):
        if mode != 'add' and t not in par: raise Err('no such path')
        if mode == 'remove': del par[t]
        else: par[t] = v
    elif isinstance(par, list):
        if mode == 'add': par.insert(idx(t, len(par), True), v)
        elif mode == 'replace': par[idx(t, len(par), False)] = v
        else: par.pop(idx(t, len(par), False))
    else: raise Err('no such path')
def apply(doc, patch):
    if not isinstance(patch, list): raise Err('bad op')
    box = [deep(doc)]
    for o in patch:
        if not isinstance(o, dict) or not isinstance(o.get('op'), str) or o['op'] not in ('add', 'remove', 'replace', 'move', 'copy', 'test') or not isinstance(o.get('path'), str): raise Err('bad op')
        op, ts = o['op'], tokens(o['path'])
        def val():
            if 'value' not in o: raise Err('bad op')
            return deep(o['value'])
        def frm():
            if not isinstance(o.get('from'), str): raise Err('bad op')
            return tokens(o['from'])
        if op in ('add', 'replace'): put(box, ts, val(), op)
        elif op == 'remove': put(box, ts, None, 'remove')
        elif op == 'move':
            f = frm(); v = walk(box[0], f)
            if len(f) < len(ts) and ts[:len(f)] == f: raise Err('move into child')
            put(box, f, None, 'remove'); put(box, ts, v, 'add')
        elif op == 'copy':
            f = frm(); put(box, ts, deep(walk(box[0], f)), 'add')
        else:
            v = val()
            if not eq(walk(box[0], ts), v): raise Err('test failed')
    return box[0]
dumps = lambda v: json.dumps(v, separators=(',', ':'), ensure_ascii=False)
def res(doc, patch):
    try: return dumps(apply(doc, patch))
    except Err as e: return 'error: ' + str(e)
def run(lines):
    bad = rt = n = 0
    for l in lines:
        k, a, b, c = l.rstrip('\n').split('\t')
        if k == 'P':
            n += 1
            if res(json.loads(a), json.loads(b)) != c: bad += 1
        else:
            r = res(json.loads(a), json.loads(c)); rt += r.startswith('error') or not eq(json.loads(r), json.loads(b))
    return n, bad, rt
L = open(sys.argv[1]).readlines(); n, bad, rt = run(L)
print(f'patches: {bad} of {n:,} results differ from Java; Java diff patches that Python does not turn into b: {rt}')
random.seed(13101); F = list(L); ps = [i for i, l in enumerate(F) if l.startswith('P')]
for i in random.sample(ps, 100): k, a, b, c = F[i].rstrip('\n').split('\t'); F[i] = '\t'.join([k, a, b, c + ' (flipped)']) + '\n'
print('test of the test: 100 flipped results ->', run(F)[1], 'reported')
# the hand rows of JsonPatchLab.java, read from its source (Java and JSON escape \" and \\ the same way)
src = open(sys.argv[2]).read(); body = src[src.index('ROWS = {'):src.index('};', src.index('ROWS = {'))]
rows = [[json.loads('"' + s + '"') for s in re.findall(r'"((?:[^"\\]|\\.)*)"', l)] for l in body.split('\n') if l.strip().startswith('{"')]
print('hand rows:', sum(res(json.loads(d), json.loads(p)) == e for _, d, p, e in rows), 'of', len(rows), 'give the same result in Python')
eq_strict = eq; eq = lambda a, b: a == b                # what if the Python checker used plain ==?
print('with plain == instead of the strict eq:', run(L)[1], 'random results and', sum(res(json.loads(d), json.loads(p)) != e for _, d, p, e in rows), 'hand rows would differ')
```

Real output (`python3 xcheck.py dump.txt JsonPatchLab.java`):

```text
patches: 0 of 3,000 results differ from Java; Java diff patches that Python does not turn into b: 0
test of the test: 100 flipped results -> 100 reported
hand rows: 54 of 54 give the same result in Python
with plain == instead of the strict eq: 6 random results and 1 hand rows would differ
```

- The last line is a reminder of a Python trap: `True == 1` and `{"a": 1} == {"a": True}` are both `True` in Python, so a checker written with plain `==` would wrongly agree with a broken `test` on 6 random patches and 1 hand row.

## 8. How the built-in pieces work inside
```java
import java.util.*;
public class BuiltIns {   // the JDK pieces behind today's patcher, and the traps in them
    public static void main(String[] a) {
        System.out.println("\"a/\".split(\"/\")      = " + Arrays.toString("a/".split("/")) + "   (trailing empty token lost: /a/ would mean /a)");
        System.out.println("\"a/\".split(\"/\", -1)  = " + Arrays.toString("a/".split("/", -1)) + "  (limit -1 keeps it)");
        System.out.println("\"\".split(\"/\", -1)    = " + Arrays.toString("".split("/", -1)) + " (one empty string: length " + "".split("/", -1).length + "), so \"/\" is one empty key");
        for (String t : new String[]{"+1", "-0", "01", "١"}) System.out.println("Integer.parseInt(\"" + t + "\") = " + Integer.parseInt(t) + "   (accepted, but not a JSON Pointer index)");
        System.out.println("\"~01\": replace ~1 then ~0 -> " + "~01".replace("~1", "/").replace("~0", "~") + ",  ~0 then ~1 -> " + "~01".replace("~0", "~").replace("~1", "/"));
        Map<String, Integer> m = new LinkedHashMap<>(); m.put("a", 1); m.put("b", 2); m.put("a", 9);
        System.out.println("LinkedHashMap put a,b then a again: " + m + "  (an existing key keeps its place)");
        m.remove("a"); m.put("a", 1); System.out.println("remove a, put a:                   " + m + "  (now it is last)");
        Map<String, Integer> lh = new LinkedHashMap<>(); lh.put("b", 2); lh.put("a", 9); Map<String, Integer> t = new TreeMap<>(lh);
        System.out.println("LinkedHashMap " + lh + " equals TreeMap " + t + ": " + lh.equals(t) + "  (Map.equals ignores order and class)");
        System.out.println("List.of(1, 2).equals(List.of(2, 1)) = " + List.of(1, 2).equals(List.of(2, 1)) + ",  ArrayList [1,2] equals List.of(1,2) = " + new ArrayList<>(List.of(1, 2)).equals(List.of(1, 2)));
        System.out.println("Long.valueOf(1).equals(Integer.valueOf(1)) = " + Long.valueOf(1).equals(Integer.valueOf(1)) + ",  Long 1 equals Boolean true = " + Long.valueOf(1).equals(Boolean.TRUE));
        List<Integer> l = new ArrayList<>(List.of(1, 2)); l.add(2, 3); System.out.print("ArrayList [1,2].add(2, 3) = " + l);
        try { l.add(5, 0); } catch (IndexOutOfBoundsException e) { System.out.println(";  add(5, 0) throws " + e.getClass().getSimpleName() + ": " + e.getMessage()); }
        System.out.println("\"/ab/x\".startsWith(\"/a\") = " + "/ab/x".startsWith("/a") + "  but List.of(\"ab\",\"x\").subList(0,1).equals(List.of(\"a\")) = " + List.of("ab", "x").subList(0, 1).equals(List.of("a")));
        List<Object> self = new ArrayList<>(); Map<String, Object> box = new LinkedHashMap<>(); box.put("me", self); self.add(box);
        try { System.out.println(box.toString().length()); } catch (StackOverflowError e) { System.out.println("a map that contains itself (through a list): toString() -> StackOverflowError"); }
        Map<String, Object> mm = new HashMap<>(); mm.put("v", null); System.out.println("HashMap {v=null}: get(\"v\") = " + mm.get("v") + ", get(\"w\") = " + mm.get("w") + ", containsKey: " + mm.containsKey("v") + "/" + mm.containsKey("w"));
    }
}
```

Real output (JDK 21):

```text
"a/".split("/")      = [a]   (trailing empty token lost: /a/ would mean /a)
"a/".split("/", -1)  = [a, ]  (limit -1 keeps it)
"".split("/", -1)    = [] (one empty string: length 1), so "/" is one empty key
Integer.parseInt("+1") = 1   (accepted, but not a JSON Pointer index)
Integer.parseInt("-0") = 0   (accepted, but not a JSON Pointer index)
Integer.parseInt("01") = 1   (accepted, but not a JSON Pointer index)
Integer.parseInt("١") = 1   (accepted, but not a JSON Pointer index)
"~01": replace ~1 then ~0 -> ~1,  ~0 then ~1 -> /
LinkedHashMap put a,b then a again: {a=9, b=2}  (an existing key keeps its place)
remove a, put a:                   {b=2, a=1}  (now it is last)
LinkedHashMap {b=2, a=9} equals TreeMap {a=9, b=2}: true  (Map.equals ignores order and class)
List.of(1, 2).equals(List.of(2, 1)) = false,  ArrayList [1,2] equals List.of(1,2) = true
Long.valueOf(1).equals(Integer.valueOf(1)) = false,  Long 1 equals Boolean true = false
ArrayList [1,2].add(2, 3) = [1, 2, 3];  add(5, 0) throws IndexOutOfBoundsException: Index: 5, Size: 3
"/ab/x".startsWith("/a") = true  but List.of("ab","x").subList(0,1).equals(List.of("a")) = false
a map that contains itself (through a list): toString() -> StackOverflowError
HashMap {v=null}: get("v") = null, get("w") = null, containsKey: true/false
```

- **`String.split(regex)`** uses a limit of 0, which **drops trailing empty strings**; `split("/", -1)` keeps them. A one-character separator like `"/"` takes a fast path without compiling a regex ([Backend Day 114](../backend/day-114-how-string-split-and-stringtokenizer-work-inside.md)). `"".split("/", -1)` is one empty string, which is why the pointer `/` is the empty key. Time O(n), space O(n).
- **`Integer.parseInt`** accepts a leading `+` or `-` and any Unicode decimal digit (it uses `Character.digit`), so `+1`, `-0`, `01` and `١` all parse. A pointer index must match `0|[1-9][0-9]*` in ASCII; check the characters yourself. Simple equivalent: loop over the chars, reject anything outside `'0'..'9'` and a leading `'0'` when the length is more than 1. O(n).
- **`String.replace(CharSequence, CharSequence)`** replaces every non-overlapping match from left to right in one pass, so the **order of two replaces** matters (`~01`). Simple equivalent: `indexOf` in a loop, copying the pieces into a `StringBuilder`. O(n).
- **`LinkedHashMap.put`** on an existing key changes the value only; the entry stays in its place in the before/after linked list. `remove` then `put` puts it last ([Backend Day 80](../backend/day-80-how-linkedhashmap-works-inside.md)). O(1) on average.
- **`Map.equals`** (from `AbstractMap`) is "same size and every entry of one is in the other": any order, any `Map` class. **`List.equals`** compares element by element, in order. So `Objects.equals` on the lab's trees is exactly JSON equality, as long as numbers are all `Long` (`Long.equals(Integer)` is `false`). O(size of the tree).
- **`ArrayList.add(index, e)`** shifts the tail right with `System.arraycopy` (O(n − index)); `index` may be `size` (append) but not more (`IndexOutOfBoundsException`) ([Backend Day 77](../backend/day-77-how-arraylist-arraydeque-priorityqueue-work-inside.md)). `remove(int)` shifts left.
- **`List.subList(0, k).equals(other)`** compares the first k tokens without copying: the right test for "is `from` a parent of `path`".
- **A container inside itself:** `AbstractMap.toString` prints `(this Map)` only when a map contains **itself directly** (from memory of the JDK source); through a list the recursion never ends → `StackOverflowError`. Deep copies avoid this.
- **`HashMap.get` returns `null` both for "no key" and "key mapped to `null`"**; `containsKey` tells them apart.

## 9. Dry run
**`pointer("/a~1b/~01/")`:**
1. Not `""`, starts with `/`, so take `a~1b/~01/` and split on `/` with limit -1 → `["a~1b", "~01", ""]`.
2. Check each `~`: `~1`, `~0` are followed by `1` and `0` → fine.
3. Unescape `~1` then `~0`: `a~1b` → `a/b`; `~01` → (`~1`? no: the text is `~`, `0`, `1`, and `~1` doesn't occur) → `~0` becomes `~` → `~1`; `""` stays `""`.
4. Tokens: `["a/b", "~1", ""]`: three keys, the last one empty.

**`apply({"a":[1,2]}, [add /a/01 3])`:** copy; tokens `["a", "01"]`; the parent `/a` is an array; `index("01", 2, add)`: not `-`, all digits, but a leading zero → **`bad index`**. The copy is dropped. (With `Integer.parseInt` it would have been index 1 → `[1,3,2]`.)

## 10. Sizes and speed, measured
- The whole lab (9,565 checks, then all 11 planted bugs re-running everything) took about 0.5 s of wall time on this box (one measurement with `time`; other programs may share the CPUs).
- **One operation** at depth d: d map lookups or array reads (O(d)), plus O(n) for an array insert or remove (the shift), plus the size of the value for its deep copy.
- **A whole patch:** the first deep copy is O(document size); that is the price of atomicity. A big document with tiny patches would rather keep an **undo log** (the inverse of every applied operation) and roll back on error: O(patch size) instead of O(document size).
- **Diff:** O(size of a + size of b) for objects and same-length arrays; this simple diff is not minimal for arrays (inserting at the front of an array becomes a `replace` for every element plus an `add`). A minimal array diff needs an LCS (O(n × m)).
- `xcheck.py` re-applied all 3,000 patches and 3,000 diffs in Python in under a second.

## 11. Extensibility: likely follow-ups
- **HTTP:** `PATCH` with `application/json-patch+json`; answer `400` for a malformed patch (`bad op`, `bad pointer`), `409 Conflict` or `422` when the document doesn't fit (`no such path`, `test failed`); RFC 5789 suggests these from memory. Combine with `If-Match` (an ETag) for optimistic locking.
- **`test` as a guard:** clients put `{"op":"test","path":"/version","value":7}` first, so a stale patch fails instead of overwriting someone's change.
- **Numbers with fractions:** keep `BigDecimal` and compare with `compareTo` (so `1.0` equals `1`, from memory the RFC says numbers are equal when their values are equal).
- **Security:** limit the patch length, the path depth and the value size; never let a patch touch fields like `/id` or `/role` (an allow-list of paths, checked before apply).
- **Inverse patches (undo):** record what each operation replaced or removed; the inverse of `add` at an existing member is a `replace` with the old value.
- **Collaborative editing:** two users' patches made on the same version need **operational transformation** or CRDTs; JSON Patch alone just fails the second `test`.

## 12. Common mistakes
- **`split("/")` without `-1`:** the empty last key disappears.
- **Unescaping `~0` before `~1`.**
- **Using `Integer.parseInt` for array tokens** (`+1`, `-0`, `01`).
- **`add` overwriting an array element** instead of inserting.
- **Forgetting the deep copy:** a `copy` shares a subtree, and a `copy` into its own child builds a cycle that crashes the writer with `StackOverflowError` (exactly what my lab did under `COPY_SHALLOW`).
- **Applying in place** and failing half-way: the caller sees half a patch.
- **Comparing pointers as strings** for the "move into child" rule.
- **`test` comparing JSON text**, so key order matters; or, in Python, using `==`, so `1` equals `true`.
- **`get(k) == null` to mean "missing"** when JSON `null` is a legal value.
- **Confusing JSON Patch with Merge Patch:** in Merge Patch `null` deletes; in JSON Patch `{"op":"add","value":null}` stores a `null`.

## 13. Every-corner checklist
- [ ] `""` = the document; `/` = the empty key; `/a/` = the empty key inside `a`.
- [ ] `~1` → `/` first, then `~0` → `~`; `~2` and a trailing `~` are errors; no leading `/` is an error.
- [ ] Array tokens: `0` or `[1-9][0-9]*`; `-` only for `add`; `add` allows index = size.
- [ ] `add` on a member replaces in place; on an array inserts; at `""` replaces the document.
- [ ] `remove` and `replace` need the target; `remove ""` is refused (my choice).
- [ ] `move`: `from` exists, not a proper token-prefix of `path`; same path is fine.
- [ ] `copy` and every inserted value are deep copies.
- [ ] `test`: JSON equality (objects any order, arrays in order, `1` ≠ `true` ≠ `"1"`).
- [ ] Unknown members ignored; unknown `op`, missing `value` or `from` → `bad op`.
- [ ] All or nothing; the input is never changed.
- [ ] Diff round-trips; removals from the end of an array.

## 14. Interview questions with answers
1. **Why JSON Patch instead of `PUT` with the whole object?** Smaller requests, no lost updates on fields the client didn't touch, and it can express array inserts, moves and guards (`test`) that a whole-object `PUT` or a Merge Patch can't.
2. **How do you make a patch atomic?** Apply it to a deep copy and swap at the end, or keep an undo log and roll back; never apply in place without one.
3. **What does `/a~01b` point to?** The key `a~1b` inside the root object: `~0` is `~`, and `1b` is plain text.
4. **What is `-` in a pointer?** The position after the last element of an array; `add` appends there; any other use is an error.
5. **Why can't you move `/a` to `/a/b`?** After removing `/a`, the parent of the target no longer exists; the RFC forbids `from` being a proper prefix of `path`, compared token by token.
6. **How does `test` compare?** By JSON value: objects as unordered maps, arrays in order, numbers by value, strings exactly; never by the text of the JSON.
7. **JSON Patch vs Merge Patch?** Merge Patch is a partial document (`null` = delete, arrays replaced whole); JSON Patch is a list of operations with paths and can address array elements.
8. **How did you check your engine with no library to compare against?** 54 hand rows (RFC examples and corners), four properties on 3,000 random patches, an independent Python version (0 of 3,000 differ), and 11 planted bugs that each failed at least one check.

## 15. Scenario-based questions
1. **Two support agents edit the same customer's addresses; the second save wipes the first agent's new address.** Use `PATCH` with JSON Patch and an `If-Match` ETag (or a `test` on `/version`); the second patch fails with `412`/`409`, and the client reloads and re-applies.
2. **A mobile app sends `{"op":"replace","path":"/role","value":"ADMIN"}`.** Validate paths against an allow-list before applying, and run the normal bean validation on the result.
3. **The patch endpoint got slow for 5 MB documents with one-line patches.** The deep copy dominates; switch to an undo log (apply in place, record inverses, roll back on error) or patch the database fields directly.
4. **A customer's key contains a slash (`"size/colour"`) and their patch fails.** The client must escape it as `size~1colour`; add `esc` to the client SDK and a hand row to the tests.
5. **The diff tool sends a `replace` for every element when one item is added at the front of a list.** That's the simple diff; use an LCS-based array diff, or identify elements by an `id` and emit `move`s.

## 16. Quick revision
- Pointer: `""` whole, `/` empty key, split with -1, `~1` then `~0`, indexes without leading zeros, `-` = append (add only).
- Six ops: add (insert / create-or-replace), remove, replace (must exist), move (not into its own child, token-wise), copy (deep), test (JSON equality).
- Deep copy, run in order, all or nothing.
- Diff: object keys removed / recursed / added; arrays from the end; anything else replaced.

**Practice:** [12 problems](day-131-practice-problems.md): A1–A3 estimates, B1–B3 design questions, C1–C6 Java problems (parse a pointer, walk a pointer, one operation, a whole patch with all or nothing, JSON equality for `test`, the diff).

**Related days:** the JSON parser and writer in [LLD Day 100](day-100-json-parser-and-serializer-recursive-descent.md); JSON Merge Patch and `PATCH` in [Backend Day 15](../backend/day-15-rest-best-practices.md); `String.split` in [Backend Day 114](../backend/day-114-how-string-split-and-stringtokenizer-work-inside.md); `LinkedHashMap` in [Backend Day 80](../backend/day-80-how-linkedhashmap-works-inside.md); `ArrayList` in [Backend Day 77](../backend/day-77-how-arraylist-arraydeque-priorityqueue-work-inside.md).

**Revision plan:**
1. Today: redo the two dry runs by hand.
2. Tomorrow: write `pointer` and `index` from memory and test them on `~01`, `/a/`, `01`, `-`.
3. In 3 days: practice C4 and C6 again.
4. Re-read the Every-corner checklist and add any trap you fell into to the weak spots.
5. Next morning: the day's flashcards.
