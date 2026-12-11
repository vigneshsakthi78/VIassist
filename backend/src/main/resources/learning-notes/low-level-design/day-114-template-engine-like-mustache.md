# Day 114: Design a Template Engine, like Mustache or Handlebars (you write `Hi {{customer.name}}, {{#items}}{{qty}} x {{name}}{{/items}}` once; the engine turns the text into a **tree** one time, finds **every** wrongly nested or unclosed tag **with its position** before anything is sent, then fills the tree with data again and again: looking names up through a **stack** of contexts, repeating sections for lists, **escaping** HTML so `<script>` arrives as text, inserting **partials** without recursing for ever, and never serving a stale compiled copy)

**Goal:**
- Design the core of a logic-less template engine, the part of Mustache, Handlebars or JMustache that turns a template and some data into text:
  - **Tags:** `{{name}}` (escaped), `{{{name}}}` and `{{& name}}` (not escaped), `{{#name}}…{{/name}}` (a section: repeat for a list, show once for a true value, skip for a false one), `{{^name}}…{{/name}}` (an inverted section: show only when false), `{{! comment}}`, `{{> partial}}` (insert another template).
  - **A lexer and parser** that build a tree and report the **first** error with its position: an unclosed tag, an empty tag, a close that doesn't match, a close with nothing open, a section never closed.
  - **A renderer** with a **context stack**: a name is looked up from the innermost section outwards; a dotted name `a.b` looks up `a` that way and then only inside it.
  - **Escaping** of `& < > " '`, ampersand first.
  - **Partials** with a nesting limit, and a **cache** of compiled templates that a re-registration replaces.
- Get the edge cases right: what counts as false (missing, `null`, `false`, `""`, an empty list; here `0` and an empty map are true), `{{.}}` for the current item, a list of plain values, missing names print nothing, a recursive partial for a tree, and the stack trap where a leaf without a key finds its parent's.
- Know what interviewers probe: why compile once, why logic-less, how escaping prevents cross-site scripting, how lookups walk the stack, and why `ArrayDeque` is a bad stack when data contains `null`.
- Ready for: "Design a template engine", "Implement Mustache", "How would you render an email from a template?", "Why escape output?", "How do you avoid infinite recursion in partials?".

**Run:** `javac TplLab.java && java TplLab` on JDK 21 (about 1 s: the demo, the error demos, 3,000 random worlds checked against a second implementation, then 11 planted bugs each re-run on all of them). The timed part uses the lab's classes: `javac TplLab.java TplTimed.java && java TplTimed`.

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. What I say about Mustache, Handlebars, JMustache, Thymeleaf or other engines is **from memory**, not checked on the box; the rules here are my own small subset (for example, no "standalone line" trimming and no custom delimiters).
- `TplLab` printed the same output on 6 runs (md5 `286e1d24`), and the pasted output is a 7th.
- **Checks inside the lab, on 3,000 random worlds** (three partials `p0`–`p2` and a `main` built from random text, tags, comments and nested sections over 9 names such as `a`, `a.b` and `.`; 15% of the mains broken on purpose; partials that may include each other or themselves; random nested data with strings like `<b>` and `Tom & Jerry`, numbers, booleans, `null`, empty strings, maps and lists, some holding `null`):
  - Every registration's error (or none) and every render's output must equal a **second implementation** (`Truth`) that builds **no tree**: it checks the raw text with its own scan, then renders by walking the raw text, finding each section's matching close by counting nesting (**wrong error**, **wrong output**). Nothing may throw anything but a template error (**crashed**).
  - Between the two renders, one partial is **registered again** with new text, so a stale cache shows.
  - **11 planted bugs** must each fail at least one check.
- **Checked by a separate program:** `java TplLab FILE` dumps every world (texts, data as JSON, the engine's results); `xcheck.py` recomputes everything in Python with a third formulation (a token list, a table from each section's open token to its close, recursion over token ranges) and compares.
- **What I changed after a run:**
  - The first run's correct engine **crashed 8 renders** with `NullPointerException`: I used `ArrayDeque` as the context stack, and `ArrayDeque` refuses `null` elements, so a list like `[null, {...}]` blew up at `push`. I changed the stack to an `ArrayList` (top = last element), and re-ran everything.
  - In the same run my **test harness** counted 194 failed re-registrations as crashes: the random partial text can itself be broken (a text piece `{` next to a tag makes `{{{`), and the harness caught the template error as "any exception". I made it compare that error with `Truth`'s like every other registration.
  - The demo's tree first used a leaf without a `kids` key and stopped at the depth limit; that is the stack trap of section 8, so I kept it as its own demo line and gave the real tree's leaves `kids: []`.
  - `xcheck.py`'s first version disagreed on **18 broken templates**: it tokenized the whole text before matching sections, so it reported a later "unclosed tag" instead of an earlier mismatched close. The rule (in both Java implementations) is the first error from the left; I fixed the Python to report nesting errors that come before the lexing error, and it then agreed on everything. Run with a depth limit of 19 instead of 20 it disagreed on 55 renders, and without escaping `"` on 13, so it can tell.

**What you'll be able to do after this:**
- Write a small template engine from memory: lexer, parser to a tree, renderer with a context stack, escaping, partials, cache.
- Explain the stack lookup rules and the traps they create.
- Explain why output escaping belongs in the engine, not in the data.

---

## 1. Words you need today
- **Template:** text with **tags** in it, like a form letter with blanks: `Dear {{name}},`.
- **Context (data, model, view):** the values that fill the blanks, here nested maps and lists: `{"name": "Priya", "items": [...]}`.
- **Tag:** anything between `{{` and `}}`. The first character after `{{` says what kind it is (`#`, `^`, `/`, `!`, `>`, `&`), or it is a plain variable.
- **Variable:** `{{name}}`: print the value, HTML-escaped. **Triple mustache** `{{{name}}}` or `{{& name}}`: print it raw.
- **Section:** `{{#items}}…{{/items}}`: for a list, render the inside once per item; for a true value, once; for a false value, never. **Inverted section** `{{^items}}…{{/items}}`: render once only if the value is false.
- **False (falsy):** missing, `null`, `false`, `""`, an empty list. Everything else is true (truthy), including `0` and an empty map here (in JavaScript Mustache `0` is false, from memory).
- **Partial:** `{{> footer}}`: insert another registered template, using the same data.
- **Context stack:** a pile of contexts; each section pushes its value (or the current list item) on top. Names are searched from the top down.
- **Dotted name:** `customer.address.city`: find `customer` on the stack, then go **into** it for `address`, then `city`.
- **Implicit iterator** `{{.}}`: the top of the stack itself, used for lists of plain values.
- **Lexer:** cuts the text into pieces (text and tags). **Parser:** turns the pieces into a **tree** (a section node holds its children). **Compile** = lex + parse.
- **Escaping:** replacing `& < > " '` with `&amp; &lt; &gt; &quot; &#39;` so the browser shows them as characters instead of reading them as HTML.
- **XSS (cross-site scripting):** an attack where user data like `<script>…</script>` gets into a page unescaped and runs in someone else's browser.
- **Logic-less:** the template has no `if x > 3` or loops with counters; all decisions are in the data. That keeps templates safe to hand to designers.

## 2. Requirements
**Functional:**
1. `register(name, text)` compiles the text and stores the tree; an error names the template and the position; registering a name again replaces the old tree.
2. `render(name, context)` returns the text, or a template error.
3. Variables, triple mustache, `&`, sections over lists and values, inverted sections, comments, partials, dotted names, `{{.}}`.
4. Compile errors: unclosed tag, empty tag, close that does not match the open section, close with nothing open, section never closed; the **first** one from the left is reported.
5. Partials nested deeper than 20 stop with an error, not a `StackOverflowError`; a missing partial renders as nothing.
6. Missing names render as nothing; maps and lists printed as variables render as nothing.

**Non-functional:** compile once, render many times (measured: rendering a 50-line invoice takes 15,435–18,190 ns from the cached tree); output escaped by default; single-threaded here (section 11 covers threads).

## 3. Entities and responsibilities
| Class | Responsibility |
|---|---|
| `Node` (sealed) with `Text`, `Var`, `Section`, `Partial` | the tree; records, so they are immutable and print well |
| `compile(where, text)` | the lexer and parser in one left-to-right pass, with a stack of open sections |
| `TemplateError` | "error in `<template>` at `<position>`: `<what>`" |
| `lookup(name, stack)` | the stack walk and dotted names |
| `falsy`, `str`, `escape` | the value rules |
| `Engine` | the registry (name → compiled tree), `register`, `render`, the recursive `run` with the partial depth |
| `Truth` | the second implementation, used only by the tests |

## 4. The flow
1. **Register:** `compile` scans for `{{`. Text before it becomes a `Text` node. It finds the end (`}}}` for a triple, else `}}`), reads the sigil, strips spaces from the name, and:
   - `#` or `^`: pushes an "open section" (name, position, the list it belongs to) and starts collecting its children.
   - `/`: checks something is open and that the names match, pops it, adds the finished `Section` to its parent.
   - `>`: a `Partial` node (with its position, for errors later). `{`, `&`: a raw `Var`. `!`: nothing. Otherwise an escaped `Var`.
   - At the end, anything still open is an error at its open tag. The tree replaces any old one under that name.
2. **Render:** a new stack holding the context; `run` walks the nodes:
   - `Text` → append. `Var` → look up, turn into text, escape if needed, append.
   - `Section` → look up; inverted: render the children if false. A list: push each item, render, pop. A true value: push it, render, pop.
   - `Partial` → find its tree; if the depth would go past 20, throw; else render it with the **same** stack and depth + 1.
3. **Errors** are thrown as `TemplateError`; nothing half-rendered is returned.

## 5. APIs
```java
Engine e = new Engine();
e.register("item", "{{qty}} x {{name}}{{#veg}} (veg){{/veg}}: Rs {{price}}\n");
e.register("main", "Hi {{customer.name}}\n{{#items}}{{>item}}{{/items}}{{^items}}(no items){{/items}}");
String out = e.render("main", Map.of("customer", Map.of("name", "Priya"), "items", List.of(...)));
// a broken template fails at register: "error in main at 6: close b but a is open"
```

## 6. The key design decisions
| Decision | Choice | Why | Alternative |
|---|---|---|---|
| When to parse | once, at `register` | errors show at deploy time; rendering skips all scanning | parse on every render (section 10: the tree is 1.7 to 1.9 times faster than walking the raw text) |
| Errors | the first one, with a position | the position points at the exact tag; after the first nesting error the rest is guesswork | collect all (fine for lexing, confusing for nesting) |
| Escaping | on by default, opt out with `{{{ }}}` | forgetting to escape is a security hole; forgetting to unescape is only ugly | escape nothing and trust callers |
| Lookup | walk the stack, dotted parts only inside | inner sections can use outer names (`{{shop}}` inside `{{#items}}`), and `a.b` is exact | only the top frame (breaks the common case: 105 wrong outputs in the planted bug) |
| False values | missing, null, false, "", empty list | what people expect from "show if there is something" | the spec's narrower set (from memory: false and empty lists) |
| Partial recursion | depth limit 20 | trees need recursion; a mistake must not crash the JVM | forbid recursion (no tree menus) |
| Stack type | `ArrayList` | data may contain `null`; `ArrayDeque` refuses it | `ArrayDeque` (crashed 8 renders in the first run) |
| Cache | name → tree, replaced on register | templates change during development and with deploys | compile once for ever (the `STALE_CACHE` bug: 75 wrong outputs) |

## 7. The full program
```java
import java.io.*;
import java.util.*;

// A small Mustache-like template engine: tags -> a tree -> rendering with a context stack, checked against a second implementation.
public class TplLab {
    static String BUG = "";
    static boolean bug(String b) { return BUG.equals(b); }
    static final int MAX_DEPTH = 20;

    static final class TemplateError extends RuntimeException {
        TemplateError(String where, int pos, String msg) { super("error in " + where + " at " + pos + ": " + msg); }
    }

    // ---------------- the tree ----------------
    sealed interface Node permits Text, Var, Section, Partial {}
    record Text(String s) implements Node {}
    record Var(String name, boolean escape) implements Node {}
    record Section(String name, boolean inverted, List<Node> body) implements Node {}
    record Partial(String name, int pos) implements Node {}

    // ---------------- lexer + parser ----------------
    static List<Node> compile(String where, String t) {
        record Open(String name, boolean inverted, int pos, List<Node> parentBody, List<Node> body) {}
        Deque<Open> open = new ArrayDeque<>();
        List<Node> root = new ArrayList<>(), cur = root;
        int i = 0;
        while (i < t.length()) {
            int at = t.indexOf("{{", i);
            if (at < 0) { cur.add(new Text(t.substring(i))); break; }
            if (at > i) cur.add(new Text(t.substring(i, at)));
            boolean triple = t.startsWith("{{{", at);
            String endMark = triple ? "}}}" : "}}"; int from = at + (triple ? 3 : 2);
            int end = t.indexOf(endMark, from);
            if (end < 0) throw new TemplateError(where, at, "unclosed tag");
            String inner = t.substring(from, end); i = end + endMark.length();
            char sigil = triple ? '{' : !inner.isEmpty() && "#^/!>&".indexOf(inner.charAt(0)) >= 0 ? inner.charAt(0) : ' ';
            if (sigil != '{' && sigil != ' ') inner = inner.substring(1);
            if (sigil == '!') continue;                                  // a comment: nothing at all
            String name = inner.strip();
            if (name.isEmpty()) throw new TemplateError(where, at, "empty tag");
            switch (sigil) {
                case '#', '^' -> { List<Node> body = new ArrayList<>(); open.push(new Open(name, sigil == '^', at, cur, body)); cur = body; }
                case '/' -> {
                    if (open.isEmpty()) throw new TemplateError(where, at, "close " + name + " but nothing is open");
                    Open o = open.peek();
                    if (!o.name().equals(name) && !bug("CLOSE_NOT_MATCHED")) throw new TemplateError(where, at, "close " + name + " but " + o.name() + " is open");
                    open.pop(); o.parentBody().add(new Section(o.name(), o.inverted(), o.body())); cur = o.parentBody();
                }
                case '>' -> cur.add(new Partial(name, at));
                case '{', '&' -> cur.add(new Var(name, bug("TRIPLE_ESCAPED")));
                default -> cur.add(new Var(name, true));
            }
        }
        if (!open.isEmpty() && !bug("UNCLOSED_SECTION_IGNORED")) { Open o = open.getLast(); throw new TemplateError(where, o.pos(), "section " + o.name() + " is never closed"); }
        while (!open.isEmpty()) { Open o = open.pop(); o.parentBody().add(new Section(o.name(), o.inverted(), o.body())); }
        return root;
    }

    // ---------------- values ----------------
    static boolean falsy(Object v) {
        return v == null || Boolean.FALSE.equals(v) || "".equals(v) || (v instanceof List<?> l && l.isEmpty() && !bug("EMPTY_LIST_TRUTHY"));
    }
    static String str(Object v) {
        return v instanceof String s ? s : v instanceof Integer || v instanceof Long || v instanceof Boolean ? String.valueOf(v) : "";   // null, maps, lists: nothing
    }
    static String escape(String s) {
        if (bug("NO_ESCAPE")) return s;
        if (bug("ESCAPE_AMP_LAST")) return s.replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;").replace("&", "&amp;");
        StringBuilder b = new StringBuilder(s.length() + 8);
        for (int k = 0; k < s.length(); k++) {
            char c = s.charAt(k);
            switch (c) {
                case '&' -> b.append("&amp;"); case '<' -> b.append("&lt;"); case '>' -> b.append("&gt;");
                case '"' -> b.append("&quot;"); case '\'' -> b.append("&#39;"); default -> b.append(c);
            }
        }
        return b.toString();
    }
    static Object lookup(String name, List<Object> stack) {        // the stack is a list: the last element is the top
        if (name.equals(".")) return stack.get(stack.size() - 1);
        String[] parts = name.split("\\.", -1);
        Object v = null; boolean found = false;
        for (int k = stack.size() - 1; k >= 0; k--) {                    // top of the stack first
            Object frame = stack.get(k);
            if (frame instanceof Map<?, ?> m && m.containsKey(parts[0])) { v = m.get(parts[0]); found = true; break; }
            if (bug("NO_STACK_WALK")) break;
        }
        if (!found) return null;
        for (int k = 1; k < parts.length; k++) {
            Object next = v instanceof Map<?, ?> m ? m.get(parts[k]) : null;
            if (next == null && bug("DOTTED_FALLBACK")) next = lookup(parts[k], stack);   // wrong: a.b must not look for b anywhere else
            v = next;
        }
        return v;
    }

    // ---------------- the engine ----------------
    static final class Engine {
        final Map<String, List<Node>> compiled = new HashMap<>();
        long compiles;
        void register(String name, String text) {
            if (bug("STALE_CACHE") && compiled.containsKey(name)) return;
            compiled.put(name, compile(name, text)); compiles++;
        }
        String render(String name, Map<String, Object> ctx) {
            List<Node> t = compiled.get(name);
            if (t == null) throw new TemplateError(name, 0, "no such template");
            StringBuilder out = new StringBuilder(); List<Object> stack = new ArrayList<>(); stack.add(ctx);   // not ArrayDeque: it refuses null items
            run(name, t, stack, out, 0);
            return out.toString();
        }
        void run(String where, List<Node> nodes, List<Object> stack, StringBuilder out, int depth) {
            for (Node n : nodes) {
                switch (n) {
                    case Text x -> out.append(x.s());
                    case Var x -> { String s = str(lookup(x.name(), stack)); out.append(x.escape() ? escape(s) : s); }
                    case Section x -> {
                        Object v = lookup(x.name(), stack);
                        if (x.inverted()) { if (falsy(v)) run(where, x.body(), stack, out, depth); }
                        else if (v instanceof List<?> l) for (Object item : l) { stack.add(item); run(where, x.body(), stack, out, depth); stack.remove(stack.size() - 1); }
                        else if (!falsy(v)) {
                            boolean push = !(bug("SECTION_NO_PUSH") && v instanceof Map);
                            if (push) stack.add(v);
                            run(where, x.body(), stack, out, depth);
                            if (push) stack.remove(stack.size() - 1);
                        }
                    }
                    case Partial x -> {
                        List<Node> p = compiled.get(x.name());
                        if (p == null) continue;                                         // a missing partial renders as nothing
                        if (depth + 1 > MAX_DEPTH && !bug("NO_DEPTH_LIMIT")) throw new TemplateError(where, x.pos(), "partials nested deeper than " + MAX_DEPTH);
                        run(x.name(), p, stack, out, depth + 1);
                    }
                }
            }
        }
    }

    // ---------------- the second implementation: interpret the raw text, no tree ----------------
    static final class Truth {
        final Map<String, String> texts = new HashMap<>();
        record Tag(int at, int after, char kind, String name) {}
        static Tag tagAt(String t, int at) {
            boolean triple = t.startsWith("{{{", at);
            int end = t.indexOf(triple ? "}}}" : "}}", at + (triple ? 3 : 2));
            if (end < 0) return null;
            String in = t.substring(at + (triple ? 3 : 2), end);
            char k = triple ? '&' : in.isEmpty() ? 'v' : switch (in.charAt(0)) { case '#', '^', '/', '!', '>', '&' -> in.charAt(0); default -> 'v'; };
            if (!triple && k != 'v') in = in.substring(1);
            return new Tag(at, end + (triple ? 3 : 2), k, in.strip());
        }
        static String check(String where, String t) {          // null if fine, else the first error, scanning left to right
            List<Tag> open = new ArrayList<>();
            for (int i = t.indexOf("{{"); i >= 0; i = t.indexOf("{{", i)) {
                Tag g = tagAt(t, i);
                if (g == null) return "error in " + where + " at " + i + ": unclosed tag";
                i = g.after();
                if (g.kind() == '!') continue;
                if (g.name().isEmpty()) return "error in " + where + " at " + g.at() + ": empty tag";
                if (g.kind() == '#' || g.kind() == '^') open.add(g);
                else if (g.kind() == '/') {
                    if (open.isEmpty()) return "error in " + where + " at " + g.at() + ": close " + g.name() + " but nothing is open";
                    Tag o = open.remove(open.size() - 1);
                    if (!o.name().equals(g.name())) return "error in " + where + " at " + g.at() + ": close " + g.name() + " but " + o.name() + " is open";
                }
            }
            return open.isEmpty() ? null : "error in " + where + " at " + open.get(0).at() + ": section " + open.get(0).name() + " is never closed";
        }
        String register(String name, String text) { String e = check(name, text); if (e == null) texts.put(name, text); return e; }
        static Object find(String name, List<Object> stack) {     // stack: index 0 = bottom
            if (name.equals(".")) return stack.get(stack.size() - 1);
            String[] p = name.split("\\.", -1); Object v = null; int k = stack.size() - 1;
            while (k >= 0 && !(stack.get(k) instanceof Map<?, ?> m && m.containsKey(p[0]))) k--;
            if (k < 0) return null;
            v = ((Map<?, ?>) stack.get(k)).get(p[0]);
            for (int j = 1; j < p.length; j++) v = v instanceof Map<?, ?> m ? m.get(p[j]) : null;
            return v;
        }
        static boolean truthy(Object v) {
            if (v == null || v.equals(Boolean.FALSE) || v.equals("")) return false;
            return !(v instanceof List<?> l) || l.size() > 0;
        }
        static String html(String s) { return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;"); }
        // render t[from, to) and return the output; sections find their matching close by counting nesting
        void interp(String where, String t, int from, int to, List<Object> stack, StringBuilder out, int depth) {
            int i = from;
            while (i < to) {
                int at = t.indexOf("{{", i);
                if (at < 0 || at >= to) { out.append(t, i, to); return; }
                out.append(t, i, at);
                Tag g = tagAt(t, at); i = g.after();
                switch (g.kind()) {
                    case '!' -> {}
                    case 'v' -> { Object v = find(g.name(), stack); out.append(html(str(v))); }
                    case '&' -> out.append(str(find(g.name(), stack)));
                    case '>' -> {
                        String p = texts.get(g.name());
                        if (p == null) break;
                        if (depth >= MAX_DEPTH) throw new TemplateError(where, g.at(), "partials nested deeper than " + MAX_DEPTH);
                        interp(g.name(), p, 0, p.length(), stack, out, depth + 1);
                    }
                    case '#', '^' -> {
                        int nest = 1, j = i, bodyEnd = -1, after = -1;
                        while (nest > 0) {
                            int a = t.indexOf("{{", j); Tag h = tagAt(t, a); j = h.after();
                            if (h.kind() == '#' || h.kind() == '^') nest++;
                            else if (h.kind() == '/') { nest--; if (nest == 0) { bodyEnd = a; after = j; } }
                        }
                        Object v = find(g.name(), stack);
                        if (g.kind() == '^') { if (!truthy(v)) interp(where, t, i, bodyEnd, stack, out, depth); }
                        else if (v instanceof List<?> l) for (Object item : l) { stack.add(item); interp(where, t, i, bodyEnd, stack, out, depth); stack.remove(stack.size() - 1); }
                        else if (truthy(v)) { stack.add(v); interp(where, t, i, bodyEnd, stack, out, depth); stack.remove(stack.size() - 1); }
                        i = after;
                    }
                    default -> throw new IllegalStateException("stray close");
                }
            }
        }
        String render(String name, Map<String, Object> ctx) {
            String t = texts.get(name); StringBuilder out = new StringBuilder(); List<Object> stack = new ArrayList<>(); stack.add(ctx);
            interp(name, t, 0, t.length(), stack, out, 0); return out.toString();
        }
    }

    // ---------------- random worlds ----------------
    static final String[] NAMES = {"a", "b", "c", "d", "a.b", "b.c", "c.a", ".", "x"}, SEC = {"a", "b", "c", "d", "a.b", "b.c"};
    static final String[] TEXT = {"Hi ", "<", "&", " ", "x", "-", "\n", "}", "{", "!"}, STRS = {"Ravi", "<b>", "Tom & Jerry", "\"q\"", "it's", "", "x>y", "&lt;"};
    static String gen(Random r, int depth, int partialP) {
        StringBuilder b = new StringBuilder(); int n = 1 + r.nextInt(4);
        for (int k = 0; k < n; k++) {
            int c = r.nextInt(100);
            if (c < 25) b.append(TEXT[r.nextInt(TEXT.length)]);
            else if (c < 45) b.append("{{").append(r.nextBoolean() ? "" : " ").append(NAMES[r.nextInt(NAMES.length)]).append("}}");
            else if (c < 52) b.append("{{{").append(NAMES[r.nextInt(NAMES.length)]).append("}}}");
            else if (c < 57) b.append("{{&").append(NAMES[r.nextInt(NAMES.length)]).append("}}");
            else if (c < 60) b.append("{{! note ").append(r.nextInt(9)).append("}}");
            else if (c < 60 + partialP) b.append("{{>p").append(r.nextInt(3)).append("}}");
            else if (depth > 0) {
                String s = SEC[r.nextInt(SEC.length)]; char k2 = r.nextInt(3) == 0 ? '^' : '#';
                b.append("{{").append(k2).append(s).append("}}").append(gen(r, depth - 1, partialP)).append("{{/").append(s).append("}}");
            } else b.append("{{").append(NAMES[r.nextInt(NAMES.length)]).append("}}");
        }
        return b.toString();
    }
    static String corrupt(Random r, String t) {
        int c = r.nextInt(5);
        List<Integer> closes = new ArrayList<>();
        for (int i = t.indexOf("{{/"); i >= 0; i = t.indexOf("{{/", i + 1)) closes.add(i);
        if (c == 0 && !closes.isEmpty()) { int at = closes.get(r.nextInt(closes.size())); return t.substring(0, at) + t.substring(t.indexOf("}}", at) + 2); }
        if (c == 1 && !closes.isEmpty()) { int at = closes.get(r.nextInt(closes.size())); return t.substring(0, at + 3) + "z" + t.substring(t.indexOf("}}", at)); }
        if (c == 2) return t + "{{" + NAMES[r.nextInt(4)];
        if (c == 3) return "{{ }}" + t;
        return t + "{{/a}}";
    }
    static Object genVal(Random r, int depth) {
        int c = r.nextInt(depth > 0 ? 10 : 6);
        return switch (c) {
            case 0, 1 -> STRS[r.nextInt(STRS.length)];
            case 2 -> r.nextInt(100);
            case 3 -> r.nextBoolean();
            case 4 -> null;
            case 5 -> "";
            case 6, 7 -> genMap(r, depth - 1);
            default -> { List<Object> l = new ArrayList<>(); int n = r.nextInt(4); for (int k = 0; k < n; k++) l.add(r.nextInt(3) == 0 ? genVal(r, 0) : genMap(r, depth - 1)); yield l; }
        };
    }
    static Map<String, Object> genMap(Random r, int depth) {
        Map<String, Object> m = new LinkedHashMap<>(); int n = r.nextInt(4);
        for (int k = 0; k < n; k++) m.put(String.valueOf("abcd".charAt(r.nextInt(4))), genVal(r, depth));
        return m;
    }
    static String json(Object v) {
        if (v == null) return "null";
        if (v instanceof String s) {
            StringBuilder b = new StringBuilder("\"");
            for (char c : s.toCharArray()) { if (c == '"' || c == '\\') b.append('\\').append(c); else if (c == '\n') b.append("\\n"); else b.append(c); }
            return b.append('"').toString();
        }
        if (v instanceof Map<?, ?> m) { StringJoiner j = new StringJoiner(",", "{", "}"); m.forEach((k, x) -> j.add(json(k) + ":" + json(x))); return j.toString(); }
        if (v instanceof List<?> l) { StringJoiner j = new StringJoiner(",", "[", "]"); l.forEach(x -> j.add(json(x))); return j.toString(); }
        return String.valueOf(v);
    }

    // one world: register 3 partials and main, render, re-register one partial, render again
    static final class Score {
        int worlds, ops, renders, renderErrors, errors, wrongOut, wrongErr, crashed; long chars;
        boolean pass() { return wrongOut + wrongErr + crashed == 0; }
        public String toString() { return String.format("wrong output %,d, wrong error %,d, crashed %,d -> %s", wrongOut, wrongErr, crashed, pass() ? "pass" : "FAIL"); }
    }
    static Score check(int n, long seed, PrintWriter dump) {
        Score s = new Score(); Random r = new Random(seed);
        for (int w = 0; w < n; w++) {
            s.worlds++;
            Engine e = new Engine(); Truth t = new Truth(); List<String> ops = new ArrayList<>();
            int pp = r.nextInt(3) == 0 ? 12 : 3;
            List<String[]> regs = new ArrayList<>();
            for (int k = 0; k < 3; k++) regs.add(new String[]{"p" + k, gen(r, 2, pp)});
            String main = gen(r, 3, 4); if (r.nextInt(100) < 15) main = corrupt(r, main);
            regs.add(new String[]{"main", main});
            List<Map<String, Object>> ctxs = List.of(genMap(r, 3), genMap(r, 3));
            String[] again = {"p" + r.nextInt(3), gen(r, 2, pp)};
            boolean mainOk = true;
            for (String[] g : regs) {
                String mine, truth = t.register(g[0], g[1]);
                try { e.register(g[0], g[1]); mine = null; } catch (TemplateError x) { mine = x.getMessage(); } catch (Throwable x) { mine = "crash " + x.getClass().getSimpleName(); s.crashed++; }
                s.ops++; if (truth != null) s.errors++;
                if (!Objects.equals(mine, truth)) s.wrongErr++;
                if (g[0].equals("main") && truth != null) mainOk = false;
                ops.add("[\"reg\"," + json(g[0]) + "," + json(g[1]) + "," + json(mine) + "]");
            }
            for (int round = 0; round < 2 && mainOk; round++) {
                if (round == 1) {
                    String mine2, truth2 = t.register(again[0], again[1]);
                    try { e.register(again[0], again[1]); mine2 = null; } catch (TemplateError x) { mine2 = x.getMessage(); } catch (Throwable x) { mine2 = "crash " + x.getClass().getSimpleName(); s.crashed++; }
                    s.ops++; if (truth2 != null) s.errors++;
                    if (!Objects.equals(mine2, truth2)) s.wrongErr++;
                    ops.add("[\"reg\"," + json(again[0]) + "," + json(again[1]) + "," + json(mine2) + "]");
                }
                String mine, truth;
                try { truth = t.render("main", ctxs.get(round)); } catch (TemplateError x) { truth = x.getMessage(); }
                try { mine = e.render("main", ctxs.get(round)); } catch (TemplateError x) { mine = x.getMessage(); } catch (Throwable x) { mine = "crash " + x.getClass().getSimpleName(); s.crashed++; }
                s.renders++; s.chars += mine.length(); if (truth.startsWith("error in ")) s.renderErrors++;
                if (!mine.equals(truth)) { if (truth.startsWith("error in ") || mine.startsWith("error in ")) s.wrongErr++; else s.wrongOut++; }
                ops.add("[\"render\",\"main\"," + json(ctxs.get(round)) + "," + json(mine) + "]");
            }
            if (dump != null) dump.println("[" + String.join(",", ops) + "]");
        }
        return s;
    }

    // ---------------- demo ----------------
    static Map<String, Object> map(Object... kv) { Map<String, Object> m = new LinkedHashMap<>(); for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]); return m; }
    static void demo() {
        Engine e = new Engine();
        e.register("footer", "-- {{shop}} ({{city}})");
        e.register("item", "{{qty}} x {{name}}{{#veg}} (veg){{/veg}}: Rs {{price}}\n");
        e.register("main", """
            Hi {{customer.name}}, {{! the greeting }}your order #{{id}} from {{shop}}:
            {{#items}}{{>item}}{{/items}}{{^items}}(no items){{/items}}
            Note: {{note}} | raw: {{{note}}} | also raw: {{& note}}
            Deliver to {{customer.address.city}}{{^customer.address.pin}} (pin missing){{/customer.address.pin}}
            {{>footer}}""");
        Map<String, Object> ctx = map("id", 4471, "shop", "Saravana Bhavan", "city", "Chennai", "note", "Less spicy <please> & \"quick\"",
            "customer", map("name", "Priya", "address", map("city", "Adyar", "pin", "")),
            "items", List.of(map("qty", 2, "name", "Masala dosa", "veg", true, "price", 120), map("qty", 1, "name", "Filter coffee", "price", 40, "shop", "-")));
        System.out.println("== demo ==");
        System.out.println(e.render("main", ctx));
        System.out.println("-- the same template, no items:");
        ctx.put("items", List.of());
        String[] lines = e.render("main", ctx).split("\n"); System.out.println(lines[1]);
        System.out.println("-- dotted names do not fall back: {{customer.shop}} gives \"" + render1("{{customer.shop}}", ctx) + "\", while {{shop}} inside {{#customer}} gives \"" + render1("{{#customer}}{{shop}}{{/customer}}", ctx) + "\"");
        System.out.println("-- what counts as false: " + render1("{{#f}}F{{/f}}{{#e}}E{{/e}}{{#z}}Z{{/z}}{{#l}}L{{/l}}{{#n}}N{{/n}}{{#m}}M{{/m}}", map("f", false, "e", "", "z", 0, "l", List.of(), "m", map())) +
            " (only 0 and the empty map are true here; false, \"\", [], and missing are not)");
        System.out.println("-- {{.}} in a list of plain values: " + render1("{{#tags}}[{{.}}]{{/tags}}", map("tags", List.of("veg", "<hot>", 3))));
        System.out.println("-- escaping & first matters: " + render1("{{s}}", map("s", "&lt; is <")));
        System.out.println();
        System.out.println("== errors ==");
        for (String bad : new String[]{"Hi {{name", "{{#items}}{{name}}", "{{#a}}{{/b}}", "{{/a}}", "Hi {{  }}", "{{#a}}{{#b}}{{/b}}"}) {
            try { compile("t", bad); System.out.println("  " + bad + " -> ok?!"); } catch (TemplateError x) { System.out.println("  " + bad.replace("\n", "\\n") + "  ->  " + x.getMessage()); }
        }
        Engine loop = new Engine(); loop.register("tree", "{{name}}({{#kids}}{{>tree}}{{/kids}})"); loop.register("self", "x{{>self}}");
        System.out.println("  a tree rendered by a recursive partial: " + loop.render("tree", map("name", "root", "kids", List.of(map("name", "a", "kids", List.of(map("name", "a1", "kids", List.of()))), map("name", "b", "kids", List.of())))));
        try { loop.render("tree", map("name", "root", "kids", List.of(map("name", "leaf")))); }
        catch (TemplateError x) { System.out.println("  the same tree where the leaf has no \"kids\" key: " + x.getMessage() + " (the leaf's {{#kids}} finds root's kids on the stack)"); }
        try { loop.render("self", map()); } catch (TemplateError x) { System.out.println("  a partial that includes itself unconditionally: " + x.getMessage()); }
        Engine cache = new Engine(); cache.register("p", "old"); cache.register("m", "[{{>p}}]"); String before = cache.render("m", map());
        cache.register("p", "new"); System.out.println("  re-registering partial p: " + before + " then " + cache.render("m", map()) + " (" + cache.compiles + " compiles)");
    }
    static String render1(String t, Map<String, Object> ctx) { Engine e = new Engine(); e.register("t", t); return e.render("t", ctx); }

    public static void main(String[] args) throws IOException {
        demo();
        System.out.println("\n== 3,000 random worlds (3 partials + main, 15% of mains broken on purpose, 2 renders, one partial re-registered between them) ==");
        PrintWriter dump = args.length > 0 ? new PrintWriter(new BufferedWriter(new FileWriter(args[0]))) : null;
        Score ok = check(3000, 114, dump); if (dump != null) dump.close();
        System.out.printf("  registrations %,d (template errors %,d), renders %,d (stopped by the partial depth limit %,d), output chars %,d%n", ok.ops, ok.errors, ok.renders, ok.renderErrors, ok.chars);
        System.out.println("  correct engine: " + ok);
        String[] bugs = {"NO_ESCAPE", "ESCAPE_AMP_LAST", "TRIPLE_ESCAPED", "NO_STACK_WALK", "DOTTED_FALLBACK", "EMPTY_LIST_TRUTHY", "SECTION_NO_PUSH",
            "CLOSE_NOT_MATCHED", "UNCLOSED_SECTION_IGNORED", "NO_DEPTH_LIMIT", "STALE_CACHE"};
        System.out.println("\nplanted bugs:"); int caught = 0;
        for (String b : bugs) { BUG = b; Score s = check(3000, 114, null); if (!s.pass()) caught++; System.out.printf("  %-25s %s%n", b, s); }
        BUG = ""; System.out.printf("%d/%d planted bugs caught%n", caught, bugs.length);
    }
}
```

Real output (JDK 21):

```text
== demo ==
Hi Priya, your order #4471 from Saravana Bhavan:
2 x Masala dosa (veg): Rs 120
1 x Filter coffee: Rs 40

Note: Less spicy &lt;please&gt; &amp; &quot;quick&quot; | raw: Less spicy <please> & "quick" | also raw: Less spicy <please> & "quick"
Deliver to Adyar (pin missing)
-- Saravana Bhavan (Chennai)
-- the same template, no items:
(no items)
-- dotted names do not fall back: {{customer.shop}} gives "", while {{shop}} inside {{#customer}} gives "Saravana Bhavan"
-- what counts as false: ZM (only 0 and the empty map are true here; false, "", [], and missing are not)
-- {{.}} in a list of plain values: [veg][&lt;hot&gt;][3]
-- escaping & first matters: &amp;lt; is &lt;

== errors ==
  Hi {{name  ->  error in t at 3: unclosed tag
  {{#items}}{{name}}  ->  error in t at 0: section items is never closed
  {{#a}}{{/b}}  ->  error in t at 6: close b but a is open
  {{/a}}  ->  error in t at 0: close a but nothing is open
  Hi {{  }}  ->  error in t at 3: empty tag
  {{#a}}{{#b}}{{/b}}  ->  error in t at 0: section a is never closed
  a tree rendered by a recursive partial: root(a(a1())b())
  the same tree where the leaf has no "kids" key: error in tree at 18: partials nested deeper than 20 (the leaf's {{#kids}} finds root's kids on the stack)
  a partial that includes itself unconditionally: error in self at 1: partials nested deeper than 20
  re-registering partial p: [old] then [new] (3 compiles)

== 3,000 random worlds (3 partials + main, 15% of mains broken on purpose, 2 renders, one partial re-registered between them) ==
  registrations 14,201 (template errors 1,856), renders 4,402 (stopped by the partial depth limit 55), output chars 10,207
  correct engine: wrong output 0, wrong error 0, crashed 0 -> pass

planted bugs:
  NO_ESCAPE                 wrong output 82, wrong error 0, crashed 0 -> FAIL
  ESCAPE_AMP_LAST           wrong output 51, wrong error 0, crashed 0 -> FAIL
  TRIPLE_ESCAPED            wrong output 50, wrong error 0, crashed 0 -> FAIL
  NO_STACK_WALK             wrong output 105, wrong error 3, crashed 0 -> FAIL
  DOTTED_FALLBACK           wrong output 129, wrong error 4, crashed 0 -> FAIL
  EMPTY_LIST_TRUTHY         wrong output 9, wrong error 0, crashed 0 -> FAIL
  SECTION_NO_PUSH           wrong output 25, wrong error 1, crashed 0 -> FAIL
  CLOSE_NOT_MATCHED         wrong output 8, wrong error 304, crashed 0 -> FAIL
  UNCLOSED_SECTION_IGNORED  wrong output 5, wrong error 143, crashed 0 -> FAIL
  NO_DEPTH_LIMIT            wrong output 0, wrong error 55, crashed 55 -> FAIL
  STALE_CACHE               wrong output 75, wrong error 196, crashed 0 -> FAIL
11/11 planted bugs caught
```

**The independent Python check** (`xcheck.py`, run on the dump of the 3,000 worlds) builds a token list, a table from each section's open token to its close, and renders by recursion over token ranges:

```python
# Independent check: replay TplLab's dumped worlds with a third implementation (a token list, a matching-close table, recursion).
import json, sys
MAX = 20
class Err(Exception): pass

def tokens(where, t):          # ([(kind, name, at)], the first lexing error or None); kind in 'text', 'v', '&', '#', '^', '/', '>'
    out, i = [], 0
    while True:
        at = t.find('{{', i)
        if at < 0: out.append(('text', t[i:], i)); return out, None
        out.append(('text', t[i:at], i))
        tri = t.startswith('{{{', at); close = '}}}' if tri else '}}'
        end = t.find(close, at + len(close))
        if end < 0: return out, Err(f'error in {where} at {at}: unclosed tag')
        inner = t[at + len(close):end]; i = end + len(close)
        kind = '&' if tri else (inner[0] if inner and inner[0] in '#^/!>&' else 'v')
        if not tri and kind != 'v': inner = inner[1:]
        if kind == '!': continue
        if not inner.strip(): return out, Err(f'error in {where} at {at}: empty tag')
        out.append((kind, inner.strip(), at))

def compile_(where, t):
    toks, lex_err = tokens(where, t); match, st = {}, []   # nesting errors among the tokens before a lexing error come first
    for k, (kind, name, at) in enumerate(toks):
        if kind in ('#', '^'): st.append(k)
        elif kind == '/':
            if not st: raise Err(f'error in {where} at {at}: close {name} but nothing is open')
            o = st.pop()
            if toks[o][1] != name: raise Err(f'error in {where} at {at}: close {name} but {toks[o][1]} is open')
            match[o] = k
    if lex_err: raise lex_err
    if st: raise Err(f'error in {where} at {toks[st[0]][2]}: section {toks[st[0]][1]} is never closed')
    return toks, match

def text(v):
    if isinstance(v, bool): return 'true' if v else 'false'
    if isinstance(v, (str, int)): return str(v)
    return ''
def esc(s): return ''.join({'&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'}.get(c, c) for c in s)
def false(v): return v is None or v is False or v == '' or v == []
def get(name, stack):
    if name == '.': return stack[-1]
    head, *rest = name.split('.')
    for f in reversed(stack):
        if isinstance(f, dict) and head in f: v = f[head]; break
    else: return None
    for p in rest: v = v.get(p) if isinstance(v, dict) else None
    return v

def render(reg, where, lo, hi, stack, depth, out):
    toks, match = reg[where]; k = lo
    while k < hi:
        kind, name, at = toks[k]
        if kind == 'text': out.append(name)
        elif kind == 'v': out.append(esc(text(get(name, stack))))
        elif kind == '&': out.append(text(get(name, stack)))
        elif kind == '>':
            if name in reg:
                if depth + 1 > MAX: raise Err(f'error in {where} at {at}: partials nested deeper than {MAX}')
                render(reg, name, 0, len(reg[name][0]), stack, depth + 1, out)
        elif kind in '#^':
            v, e = get(name, stack), match[k]
            if kind == '^':
                if false(v): render(reg, where, k + 1, e, stack, depth, out)
            elif isinstance(v, list):
                for item in v: render(reg, where, k + 1, e, stack + [item], depth, out)
            elif not false(v): render(reg, where, k + 1, e, stack + [v], depth, out)
            k = e
        k += 1

worlds = bad_reg = bad_out = regs = renders = 0
sys.setrecursionlimit(10000)
for line in open(sys.argv[1]):
    reg = {}; worlds += 1
    for op in json.loads(line):
        if op[0] == 'reg':
            regs += 1
            try: reg[op[1]] = compile_(op[1], op[2]); mine = None
            except Err as x: mine = str(x)
            bad_reg += mine != op[3]
        else:
            renders += 1; out = []
            try: render(reg, 'main', 0, len(reg['main'][0]), [op[2]], 0, out); got = ''.join(out)
            except Err as x: got = str(x)
            bad_out += got != op[3]
print(f'worlds {worlds:,}, registrations {regs:,}, renders {renders:,}; Python disagrees with Java on: registrations {bad_reg}, renders {bad_out}')
```

```text
worlds 3,000, registrations 14,201, renders 4,402; Python disagrees with Java on: registrations 0, renders 0
```

## 8. How the built-in pieces work inside
- **`String.indexOf(String, from)`** finds the next `{{` or `}}`; for short patterns the JDK uses a simple scan (an intrinsic on some CPUs, from memory), so a template is lexed in one pass: O(length).
- **`String.startsWith("{{{", at)`** checks the triple form without making a substring.
- **`strip()`** removes Unicode whitespace at both ends (`trim()` only removes characters ≤ space); names like `{{ name }}` work either way.
- **`sealed interface Node permits …`** with **records**, and **`switch (n) { case Text x -> … }`** (pattern matching for switch, final in JDK 21): the compiler knows every kind of node, so a forgotten case is a compile error, not a runtime surprise.
- **`ArrayDeque` refuses `null`** (`push(null)` throws `NullPointerException`), because it uses `null` internally to mark empty slots. `ArrayList` allows `null`, so the lab's stack is an `ArrayList` with the top at the end.
- **`Map.containsKey` vs `get`:** a key present with value `null` must **stop** the stack walk (the inner context says "nothing here, on purpose"); `get` alone could not tell that from a missing key.
- **`String.split("\\.", -1)`:** the `-1` keeps empty parts, so `a..b` has an empty middle part and finds nothing, instead of quietly becoming `a.b`.
- **`StringBuilder`**: one growing buffer for the whole output; `String +=` in a loop would copy the text again for every piece (O(n²)).
- **`LinkedHashMap`** in the tests keeps insertion order, so the JSON dump and the output are the same on every run.

| Operation | Time | Space |
|---|---|---|
| `register` (compile) | O(length of the text) | O(nodes) |
| `render` | O(output + nodes visited × stack depth for lookups) | O(stack depth + partial depth) |
| a lookup | O(stack depth + dotted parts) | none |
| `escape` | O(length) | O(length) |

## 9. Dry run: the demo
1. **Register `main`:** text `Hi `, an escaped `Var(customer.name)`, a comment (dropped), text, `Var(id)`, …, `Section(items)` holding `Partial(item)`, an inverted `Section(items)` holding `Text("(no items)")`, and so on; `Partial(footer)` at the end.
2. **`{{customer.name}}`:** the stack is `[ctx]`; `customer` is in `ctx`; then `name` inside it: `Priya`.
3. **`{{#items}}`:** a list of 2 maps. Item 1 is pushed: the stack is `[ctx, item1]`; the partial `item` renders with that stack: `{{qty}}` is found in `item1` (2), `{{#veg}}` is true, so ` (veg)`; `{{price}}` 120. Item 2 has no `veg`: the walk goes down to `ctx`, which has no `veg` either: missing, false, skipped. Item 2 also has a key `shop`, which would hide the outer `shop` for any `{{shop}}` inside the loop (there is none).
4. **`{{^items}}`:** the list is not empty, so nothing. The newline after it is ordinary text: real Mustache would drop a line that holds only section tags ("standalone" lines, from memory); this engine keeps it, hence the empty line.
5. **`{{note}}`** is escaped, `{{{note}}}` and `{{& note}}` are not.
6. **`{{^customer.address.pin}}`:** the pin is `""`, which is false, so "(pin missing)".
7. **No items:** an empty list: the section renders nothing, the inverted one "(no items)".
8. **Dotted names do not fall back:** `customer.shop` finds `customer`, then looks **only** inside it: nothing. A plain `{{shop}}` inside `{{#customer}}` walks the stack and finds the outer one.
9. **False values:** only `0` and the empty map printed (`ZM`).
10. **Escaping & first:** the text `&lt; is <` becomes `&amp;lt; is &lt;`: the reader sees exactly `&lt; is <`. Escaping `&` last would turn the new `&lt;` into `&amp;lt;` (the `ESCAPE_AMP_LAST` bug).
11. **Errors:** each with its position: `Hi {{name` at 3 (where the tag started), `{{#a}}{{/b}}` at 6 (the close), never-closed sections at their open tag; with two open, the outermost one is named.
12. **Partials:** the tree `root(a(a1())b())` renders through a recursive partial. When the leaf has no `kids` key, its `{{#kids}}` walks down the stack and finds **root's** `kids`: the recursion never ends, and the depth limit stops it at the partial tag (position 18). A partial that includes itself with no section around it stops the same way. Re-registering `p` replaces its tree: `[old]` then `[new]`.

## 10. Sizes and speed, measured
```java
import java.util.*;

// Rendering an invoice with 50 lines: compile once and reuse, compile on every render, or interpret the raw text (TplLab.Truth).
public class TplTimed {
    public static void main(String[] args) {
        String main = "Invoice {{id}} for {{customer.name}}\n{{#items}}{{>line}}{{/items}}{{^items}}(empty){{/items}}Total: Rs {{total}}\n{{>footer}}";
        String line = "{{n}}. {{name}}{{#veg}} (veg){{/veg}} x {{qty}} = Rs {{price}}\n", footer = "-- {{shop}}, {{city}} <thank you>";
        List<Object> items = new ArrayList<>(); int total = 0;
        for (int i = 1; i <= 50; i++) { items.add(TplLab.map("n", i, "name", "Item <" + i + "> & co", "veg", i % 3 == 0, "qty", 1 + i % 4, "price", 10 * i)); total += 10 * i * (1 + i % 4); }
        Map<String, Object> ctx = TplLab.map("id", 9001, "customer", TplLab.map("name", "Karthik"), "items", items, "total", total, "shop", "Adyar Ananda Bhavan", "city", "Chennai");
        TplLab.Engine e = new TplLab.Engine(); e.register("line", line); e.register("footer", footer); e.register("main", main);
        TplLab.Truth t = new TplLab.Truth(); t.register("line", line); t.register("footer", footer); t.register("main", main);
        String a = e.render("main", ctx), b = t.render("main", ctx);
        e.register("main", main); String c = e.render("main", ctx);
        System.out.printf("output %,d chars, %d lines; same output all three ways: %b%n", a.length(), a.split("\n").length, a.equals(b) && a.equals(c));
        String[] names = {"compiled once, rendered", "compiled on every render", "raw text interpreted (no tree)"};
        long sink = 0; double[][] ns = new double[3][5];
        for (int round = 0; round < 5; round++)
            for (int k = 0; k < 3; k++) {
                int n = 20_000; long t0 = System.nanoTime();
                for (int i = 0; i < n; i++) {
                    if (k == 1) e.register("main", main);
                    sink += (k == 2 ? t.render("main", ctx) : e.render("main", ctx)).length();
                }
                ns[k][round] = (System.nanoTime() - t0) / (double) n;
            }
        for (int k = 0; k < 3; k++) { double[] m = Arrays.copyOfRange(ns[k], 2, 5); Arrays.sort(m); System.out.printf("%-32s %,8.0f ns per render (median of rounds 3-5)%n", names[k] + ":", m[1]); }
        long t0 = System.nanoTime(); int n = 200_000; for (int i = 0; i < n; i++) sink += TplLab.compile("main", main).size();
        System.out.printf("compiling the main template alone: %,.0f ns (it has %d top-level nodes)%n", (System.nanoTime() - t0) / (double) n, TplLab.compile("main", main).size());
        if (sink == 42) System.out.println();
    }
}
```

Real output (JDK 21):

```text
output 2,253 chars, 53 lines; same output all three ways: true
compiled once, rendered:           17,438 ns per render (median of rounds 3-5)
compiled on every render:          18,563 ns per render (median of rounds 3-5)
raw text interpreted (no tree):    31,433 ns per render (median of rounds 3-5)
compiling the main template alone: 481 ns (it has 11 top-level nodes)
```

Across 6 more runs (t1–t6) plus the pasted one:
- **From the cached tree:** 15,435–18,190 ns per render of a 2,253-character invoice with 50 lines (about 7 ns per output character).
- **Compiling `main` again before every render:** 16,087–19,502 ns: only 4% to 12% more in each run, because compiling the small main template costs about 449–485 ns; the partial `line` stays compiled. Compiling is cheap for small templates; the cache matters for big ones and for catching errors at deploy time.
- **Walking the raw text (no tree):** 28,771–31,433 ns, about 1.7 to 1.9 times slower: it re-scans the `line` partial's text for each of the 50 items and searches for each section's close by counting nesting, every time.
- The JIT may optimise these loops differently from a real server; treat the ratios, not the nanoseconds, as the result.

## 11. Extensibility: likely follow-ups
1. **Thread safety:** compiled trees are immutable records, so many threads can render the same tree at once; the registry needs a `ConcurrentHashMap` (and `register` replacing the entry atomically).
2. **Standalone lines:** remove a line that holds only section, comment or partial tags (and indent partials by the tag's indent), as the Mustache spec does (from memory).
3. **Lambdas / helpers:** a value that is a function gets the raw section text (Mustache) or arguments (Handlebars helpers like `{{formatDate d}}`, from memory).
4. **Custom delimiters:** `{{=<% %>=}}` switches tag markers, useful when the output itself contains `{{`.
5. **Context-aware escaping:** HTML attribute, URL and JavaScript contexts need different escaping; engines like Thymeleaf or Go's `html/template` know where a value lands (from memory).
6. **Compile to code:** generate Java source or bytecode from the tree (as some engines do, from memory) for speed.
7. **Errors with line and column**, and a list of unknown names (a "lint" pass over the tree and a sample context).

## 12. Common mistakes
1. **Escaping `&` last:** already-escaped entities get escaped again (`&lt;` → `&amp;lt;`).
2. **Not escaping by default**, or escaping triple mustaches too.
3. **Looking only at the top of the stack:** `{{shop}}` inside `{{#items}}` becomes empty.
4. **Letting dotted parts fall back** to the stack: `customer.shop` finds the outer `shop` and lies.
5. **Treating an empty list as true** in inverted sections: "(no items)" never shows.
6. **Not pushing a section's map:** names inside `{{#customer}}` are looked up in the wrong place.
7. **Not checking that a close matches its open:** `{{#a}}…{{/b}}` silently accepted, and the output depends on luck.
8. **Forgetting the end-of-text check** for sections never closed.
9. **No depth limit for partials:** one typo, and the server dies with `StackOverflowError`.
10. **A cache that never updates:** a fixed template still renders the old text.
11. **`ArrayDeque` with nullable data:** `NullPointerException` on a list holding `null`.
12. **Building output with `String +=`:** quadratic in the output size.

## 13. Every-corner checklist
- [ ] `{{{x}}}` needs `}}}`; `{{x` with no end is an error at the `{{`.
- [ ] Spaces inside tags are ignored; `{{ }}` is an empty-tag error; `{{!}}` is a fine empty comment.
- [ ] Close names must match; a close with nothing open is an error; a section never closed is an error at its open tag.
- [ ] The first error from the left wins.
- [ ] Lookups walk the stack from the top; a key present with `null` stops the walk.
- [ ] Dotted parts after the first look only inside the previous value.
- [ ] `{{.}}` is the top of the stack.
- [ ] False: missing, `null`, `false`, `""`, `[]`; `0` and `{}` are true.
- [ ] Lists push each item (even `null` items); true values push themselves.
- [ ] Maps and lists printed as variables give nothing; numbers and booleans print as text.
- [ ] Escape `&` first, then `< > " '`; raw tags not escaped.
- [ ] A missing partial renders nothing; deeper than 20 is an error at the partial tag.
- [ ] Re-registering replaces the compiled tree.

## 14. Interview questions with answers
1. **Why compile to a tree?** Errors are found once, at deploy time, with positions; rendering just walks nodes instead of searching for tags and matching closes (1.7 to 1.9 times faster here).
2. **How are names looked up?** From the innermost section outwards through a stack of contexts; a dotted name finds its first part that way and then goes only inside.
3. **What is a section?** One tag pair that is an `if` for true values, a `for each` for lists and nothing for false ones; the inverted section is the `else`.
4. **Why escape in the engine?** Every value is escaped unless the template says otherwise, so a forgotten escape cannot open an XSS hole; and escaping `&` first avoids double escaping.
5. **How do you stop infinite recursion in partials?** Count the depth and fail at a limit with the template name and position; recursion itself is allowed for trees.
6. **What is the stack trap with recursive partials?** A node without the key finds its parent's key on the stack and recurses for ever; give leaves an explicit empty value.
7. **Why logic-less?** Templates stay simple and safe; designers can edit them; the logic lives in code where it can be tested.
8. **How would you make it thread-safe?** Immutable trees, a concurrent map for the registry, and a new stack and buffer per render.
9. **What would you test?** Every tag kind, each error with its position, the value rules, escaping, stack lookups and dotted names, partial depth and cache replacement, ideally against a second implementation on random inputs, as here.

## 15. Scenario-based questions
1. **"Some emails show `&amp;lt;` instead of `<`."** Double escaping: `&` escaped last, or the data was escaped before reaching the template. Escape once, in the engine, `&` first.
2. **"A customer's name `<img onerror=…>` ran script in our admin panel."** A raw `{{{ }}}` tag or a missing escape; use the escaped tag for user data.
3. **"The menu template brought the server down."** A recursive partial whose leaves have no `children` key; the walk finds the parent's list. Add the depth limit and empty lists at leaves.
4. **"We fixed a typo in the template but production still sends it."** The compiled cache was never replaced; re-register on deploy, or key the cache by the template's content hash.
5. **"Inside the items loop, `{{shop}}` prints the item's shop instead of ours."** The item map has its own `shop` key, which shadows the outer one; use a dotted name from a unique root (`{{order.shop}}`).
6. **"A list with a `null` crashed rendering."** A stack type that refuses `null` (`ArrayDeque`); use one that allows it.

## 16. Quick revision
- Compile once: text and tags into a tree; the first error from the left, with its position.
- Look up from the top of the stack; dotted parts only inside; `{{.}}` is the top.
- False: missing, null, false, "", []; lists repeat, true values push, inverted is the else.
- Escape `& < > " '` with `&` first; `{{{ }}}` and `{{& }}` are raw.
- Partials share the stack; limit their depth; re-register replaces the tree.

**Practice:** [day-114-practice-problems.md](day-114-practice-problems.md) has 3 estimates, 3 design questions with model answers, and 6 Java problems: the lexer's tags and errors, HTML escaping, a stack lookup with dotted names, sections over values and lists, the nesting checker with positions, and partials with a depth limit.
