# Day 45: Design Search Autocomplete (a trie whose every node caches its top k phrases; counts that only grow, so an update just moves one phrase up each list on its path; blocking that rebuilds each list from its children, deepest first; normalising phrases and prefixes, where a trailing space matters; a model on 2,000 random runs; 8 mutants, one of which random runs caught only 45 times in 2,000; and real threads where an unlocked trie stopped recording searches, one lock starved the readers, and copy-on-write lists served 25–30 times as many suggestions as a read-write lock)

**Goal:** design the class behind a search box's suggestions: as the user types "we", show the k most searched phrases that start with it ("weather", "web series", "wedding ideas"). Interviewers ask it as "design autocomplete / typeahead", "design a trie with top-k", or as the LLD half of [system design Day 18](../system-design/day-18-search-autocomplete.md). The trie is the easy part. The questions that sink candidates are: **what is cached** (top k per node, or a full scan per keystroke?), **how an update moves through the caches**, what happens when a phrase is **removed** (the k-th best must come back), how **ties** break, and what "the same phrase" means (case, spaces).

**Run:** `java AutocompleteLld.java` on JDK 21 (about 2–3 s, mostly random runs; 1.7 s when precompiled) and `java SuggestRace.java` (about 4–5 s; 4.2 s precompiled; its numbers change every run). **Practice set:** [Day 45 practice problems](day-45-practice-problems.md). Related: [Day 10 LRU and LFU caches](day-10-lru-lfu-cache.md) (another cache that must stay correct), [Day 42 leaderboard](day-42-leaderboard.md) (top k with updates), [Day 44 feature flags](day-44-feature-flag-service.md) (immutable snapshots for readers), [Day 5 concurrency](day-05-concurrency-in-lld.md).

**How this was verified:** both programs were compiled and run with JDK 21 on 6 Dec 2026; their real output is pasted under them. `AutocompleteLld` was run 6 more times with identical output (md5 `591bbbbe…` each time: 12/12 tests passed, all 8 mutants killed). Everything in it is deterministic. `SuggestRace` uses real threads; its ranges come from 7 runs. How real search engines build suggestions is described as I know it; nothing here ran against a product.

**Three things learned while building it:**
- **One mutant almost never shows up in random runs.** `UnblockNoRestore` (unblocking forgets to put the phrase back into the cached lists) failed only 45 of 2,000 random runs, because a later search for the same phrase repairs the lists by itself. The hand test that kills it blocks a phrase, searches it while blocked, unblocks it, and asks before any further search.
- **A test that throws hides what's wrong.** The first run reported `NoLowercase` as "0 failing tests, then a test threw": an upper-case phrase was refused with an exception in the middle of a test. Wrapping each call so a refusal becomes a value made it "3 failing tests", which says what broke.
- **Without locks, the trie mostly stopped working instead of just giving wrong answers.** Every search updates the root's list, which all writes share, so the two writers clash almost at once. Most likely that's why the first writer exception came within a few hundred writes (a ConcurrentModificationException in 5 of 7 runs, a NullPointerException in 2). After it, almost every write failed with an exception, so only 171–3,115 searches a second were recorded, against hundreds of thousands with any lock. Some counts were also lost outright (1,126–2,721 per run).

---

## 1. Words you need today
> **In one line:** the vocabulary of autocomplete.
>
> **Picture:** a dictionary where every page also lists the most looked-up words on it.

| Word | Meaning |
|---|---|
| Phrase | what users searched, normalised: "new york" |
| Prefix | what the user has typed so far: "new y" |
| Trie (prefix tree) | a tree with one node per prefix; children by next character |
| Top k | the k best phrases under a node: most searched first, then alphabetical |
| Cached list | the top-k list stored in each node, so a request reads one list |
| Count | how many times a phrase was searched (only grows here) |
| Block list | phrases that must never be suggested (offensive, legal reasons) |
| Normalise | lower-case and squeeze white space, so "  New\tYork " is "new york" |
| Copy-on-write | a writer builds a new list and swaps it in; readers keep the one they hold |

## 2. Requirements
> **In one line:** suggestions in one lookup, correct after every update and every block.
>
> **Picture:** the search box's contract with the user and with the trust-and-safety team.

**Functional:**
- `add(phrase, times)`: record searches. Phrases are normalised; refuse empty phrases, phrases over 50 characters, characters other than a–z, 0–9, apostrophe and space, and `times` outside 1..1,000,000.
- `suggest(prefix)`: up to k phrases starting with the normalised prefix, most searched first, ties alphabetical. The phrase equal to the prefix counts. A trailing space in the prefix is kept ("new " ≠ "new").
- `block(phrase)` / `unblock(phrase)`: a blocked phrase never appears; its count keeps growing; unblocking shows it again with its full count.
- Unknown prefixes and prefixes with odd characters give an empty list, not an error.

**Non-functional:**
- `suggest` costs O(length of prefix + k): no scanning.
- `add` costs O(length × k log k).
- Many readers at once; writes must not give readers a broken list.

**Out of scope (say so):** typo tolerance, personalisation, ranking beyond counts (freshness, location), distributed sharding (system design Day 18).

## 3. Entities and responsibilities
> **In one line:** an engine that owns the counts, the block list and a trie of nodes that each cache a short list.
>
> **Picture:** a librarian (engine) with a card index (trie), where each drawer front shows its best five cards.

| Class | Responsibility |
|---|---|
| `Engine` | validates and normalises input; keeps `counts` and `blocked`; updates the trie; answers `suggest` |
| `Node` | children by character (`TreeMap`), whether a phrase ends here, and the cached top-k list |
| `Suggestion` | an immutable (phrase, count) pair, ordered by `BEST` |
| `Model` (tests only) | a plain map of counts, filtered and sorted on every request: slow and obviously right |
| Mutants (tests only) | subclasses that each break one rule through one hook |

## 4. Class diagram and the data flow
> **In one line:** an add walks one path and updates each list; a block walks the same path upwards and rebuilds each list from below.
>
> **Picture:** a ladder: going up to record a search, coming back down to remove one.

```text
 Engine ─ k, counts: Map<String,Long>, blocked: Set<String>
   │ root
   ▼
 Node ─ kids: TreeMap<Character, Node>, terminal: boolean, top: List<Suggestion> (≤ k, sorted by BEST)

 add("web series", 40):  normalise → counts["web series"] = 52 → for each node on root,w,we,web,...,"web series": offer((web series, 52))
 block("web series"):    for each node on that path, deepest first: remove it from top, then refill top from own phrase + children's tops
 suggest("we"):          normalise prefix → walk w,e → return node.top (a copy)
```

## 5. APIs
> **In one line:** four methods; refusals are exceptions with clear messages.
>
> **Picture:** the four buttons on the librarian's desk.

| Method | Returns | Refuses |
|---|---|---|
| `String add(String phrase, long times)` | `"new york = 5"` or `"... (blocked)"` | empty, too long, bad character, bad `times` |
| `List<Suggestion> suggest(String prefix)` | up to k suggestions | never; odd input gives `[]` |
| `String block(String phrase)` | `"x blocked"` or `"x already blocked"` | bad phrase |
| `String unblock(String phrase)` | `"x unblocked = 57"` or `"x was not blocked"` | bad phrase |

## 6. The key design decisions
> **In one line:** cache the answer in every node, keep the lists exact, and fix them in the right order.
>
> **Picture:** the librarian's rules for keeping drawer fronts honest.

| # | Decision | Why |
|---|---|---|
| 1 | Cache the top k in every node | `suggest` reads one list: O(prefix + k). Scanning a subtree per keystroke is too slow for "a". |
| 2 | Each node's list is the **exact** top k of its subtree | then a parent can be rebuilt from its children's lists alone (decision 5) |
| 3 | Counts only grow in `add` | a phrase can only move up, so `offer` is "replace or insert, sort, cut to k" |
| 4 | Re-sort even when the phrase is already in the list | a climbing phrase must overtake (mutant `NoResort`) |
| 5 | On block, rebuild each list on the path from the node's own phrase plus its children's lists, **deepest first** | removing a phrase must bring back the next best, which isn't in the cached list (mutant `NoRefill`) |
| 6 | Keep counting blocked phrases; on unblock, offer the full count to the lists again | the count is the truth; the lists are only a view of it (mutant `UnblockNoRestore`) |
| 7 | Ties break alphabetically | the same answer on every server and in every test (mutant `TieReversed`) |
| 8 | Normalise phrases (lower case, squeezed and trimmed white space) and prefixes (the same, but keep one trailing space) | "New York" and "new  york" are one phrase; "new " must not match "newton" (mutants `NoLowercase`, `PrefixTrimmed`) |
| 9 | Validate after normalising | the 50-character limit applies to what is stored (mutant `LengthEdge`) |

## 7. The full program
> **In one line:** the engine, its 8 mutants, the model, 12 tests and the kill table, in one file.
>
> **Picture:** the whole librarian's handbook with its exam.

```java
import java.util.*; import java.util.function.*;

public class AutocompleteLld {                                                  // search autocomplete: a trie whose nodes cache their top k phrases
    record Suggestion(String phrase, long count) { public String toString() { return phrase + " (" + count + ")"; } }
    static final Comparator<Suggestion> BEST = Comparator.comparingLong(Suggestion::count).reversed().thenComparing(Suggestion::phrase);
    static final int MAX_LEN = 50; static final long MAX_TIMES = 1_000_000;
    static class Node { final TreeMap<Character, Node> kids = new TreeMap<>(); boolean terminal; List<Suggestion> top = new ArrayList<>(); }

    static class Engine {
        final int k; final Node root = new Node(); final Map<String, Long> counts = new HashMap<>(); final Set<String> blocked = new HashSet<>();
        Engine(int k) { this.k = k; }
        // ---- hooks: one rule each (the tests' mutants override them) ----
        String lower(String s) { return s.toLowerCase(Locale.ROOT); }
        Comparator<Suggestion> order() { return BEST; }                          // more searches first, then alphabetical
        boolean resortWhenPresent() { return true; }
        boolean refillAfterRemove() { return true; }
        boolean includeExact() { return true; }
        boolean tooLong(String p) { return p.length() > MAX_LEN; }
        boolean restoreOnUnblock() { return true; }
        boolean keepTrailingSpace() { return true; }

        String phrase(String raw) {                                             // lower case, runs of white space -> one space, trimmed, checked
            String p = lower(raw).replaceAll("\\s+", " ").strip();
            if (p.isEmpty()) throw new IllegalArgumentException("empty phrase");
            if (tooLong(p)) throw new IllegalArgumentException("longer than " + MAX_LEN);
            if (!p.matches("[a-z0-9' ]+")) throw new IllegalArgumentException("bad character");
            return p;
        }
        String prefix(String raw) {                                             // the same, but a trailing space is meaningful: "new " is not "new"
            String p = lower(raw).replaceAll("\\s+", " ").stripLeading();
            return keepTrailingSpace() ? p : p.stripTrailing();
        }
        List<Node> path(String p, boolean create) {                            // root, then one node per character
            List<Node> l = new ArrayList<>(); Node n = root; l.add(n);
            for (char c : p.toCharArray()) {
                Node nx = n.kids.get(c);
                if (nx == null) { if (!create) return null; nx = new Node(); n.kids.put(c, nx); }
                n = nx; l.add(n);
            }
            return l;
        }
        void offer(Node n, Suggestion s) {                                      // counts only grow, so a phrase can only move up
            for (int i = 0; i < n.top.size(); i++)
                if (n.top.get(i).phrase().equals(s.phrase())) { n.top.set(i, s); if (resortWhenPresent()) n.top.sort(order()); return; }
            n.top.add(s); n.top.sort(order()); if (n.top.size() > k) n.top.remove(n.top.size() - 1);
        }
        void refill(Node n, String own) {                                       // rebuild from this node's own phrase and its children's lists
            List<Suggestion> all = new ArrayList<>();
            if (n.terminal && !blocked.contains(own)) all.add(new Suggestion(own, counts.get(own)));
            for (Node c : n.kids.values()) all.addAll(c.top);
            all.sort(order()); n.top = new ArrayList<>(all.subList(0, Math.min(k, all.size())));
        }
        String add(String raw, long times) {
            String p = phrase(raw);
            if (times < 1 || times > MAX_TIMES) throw new IllegalArgumentException("times must be 1.." + MAX_TIMES);
            long c = counts.merge(p, times, Long::sum);
            List<Node> path = path(p, true); path.get(path.size() - 1).terminal = true;
            if (blocked.contains(p)) return p + " = " + c + " (blocked)";       // keep counting, show nothing
            for (Node n : path) offer(n, new Suggestion(p, c));
            return p + " = " + c;
        }
        String block(String raw) {
            String p = phrase(raw);
            if (!blocked.add(p)) return p + " already blocked";
            List<Node> path = path(p, false);
            if (path != null) for (int i = path.size() - 1; i >= 0; i--) {      // deepest first: parents rebuild from fixed children
                Node n = path.get(i); n.top.removeIf(s -> s.phrase().equals(p));
                if (refillAfterRemove()) refill(n, p.substring(0, i));
            }
            return p + " blocked";
        }
        String unblock(String raw) {
            String p = phrase(raw);
            if (!blocked.remove(p)) return p + " was not blocked";
            Long c = counts.get(p);
            if (c != null && restoreOnUnblock()) for (Node n : path(p, false)) offer(n, new Suggestion(p, c));
            return p + " unblocked" + (c == null ? "" : " = " + c);
        }
        List<Suggestion> suggest(String raw) {
            String pre = prefix(raw); List<Node> path = path(pre, false);
            if (path == null) return List.of();
            List<Suggestion> out = new ArrayList<>();
            for (Suggestion s : path.get(path.size() - 1).top) if (includeExact() || !s.phrase().equals(pre)) out.add(s);
            return out;
        }
    }
    interface Factory { Engine make(int k); }

    // ---- mutants: each breaks one rule ----
    static class TieReversed extends Engine { TieReversed(int k) { super(k); } Comparator<Suggestion> order() { return Comparator.comparingLong(Suggestion::count).reversed().thenComparing(Suggestion::phrase, Comparator.reverseOrder()); } }
    static class NoLowercase extends Engine { NoLowercase(int k) { super(k); } String lower(String s) { return s; } }
    static class NoResort extends Engine { NoResort(int k) { super(k); } boolean resortWhenPresent() { return false; } }
    static class NoRefill extends Engine { NoRefill(int k) { super(k); } boolean refillAfterRemove() { return false; } }
    static class ExcludeExact extends Engine { ExcludeExact(int k) { super(k); } boolean includeExact() { return false; } }
    static class LengthEdge extends Engine { LengthEdge(int k) { super(k); } boolean tooLong(String p) { return p.length() >= MAX_LEN; } }
    static class UnblockNoRestore extends Engine { UnblockNoRestore(int k) { super(k); } boolean restoreOnUnblock() { return false; } }
    static class PrefixTrimmed extends Engine { PrefixTrimmed(int k) { super(k); } boolean keepTrailingSpace() { return false; } }

    // ---- the model: a plain map of counts, filtered and sorted on every request ----
    static final class Model {
        final int k; final Map<String, Long> counts = new HashMap<>(); final Set<String> blocked = new HashSet<>();
        Model(int k) { this.k = k; }
        static boolean ws(char c) { return c == ' ' || c == '\t' || c == '\n' || c == '\u000B' || c == '\f' || c == '\r'; }
        static String squeeze(String raw) {                                     // one space for each run of white space
            StringBuilder b = new StringBuilder(); boolean inWs = false;
            for (char c : raw.toLowerCase(Locale.ROOT).toCharArray()) { if (ws(c)) { if (!inWs) b.append(' '); inWs = true; } else { b.append(c); inWs = false; } }
            return b.toString();
        }
        static String phrase(String raw) {
            String p = squeeze(raw); int a = 0, z = p.length(); while (a < z && p.charAt(a) == ' ') a++; while (z > a && p.charAt(z - 1) == ' ') z--; p = p.substring(a, z);
            if (p.isEmpty()) throw new IllegalArgumentException("empty phrase");
            if (p.length() > MAX_LEN) throw new IllegalArgumentException("longer than " + MAX_LEN);
            for (char c : p.toCharArray()) if (!((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '\'' || c == ' ')) throw new IllegalArgumentException("bad character");
            return p;
        }
        String add(String raw, long times) {
            String p = phrase(raw); if (times < 1 || times > MAX_TIMES) throw new IllegalArgumentException("times must be 1.." + MAX_TIMES);
            long c = counts.merge(p, times, Long::sum); return p + " = " + c + (blocked.contains(p) ? " (blocked)" : "");
        }
        String block(String raw) { String p = phrase(raw); return blocked.add(p) ? p + " blocked" : p + " already blocked"; }
        String unblock(String raw) { String p = phrase(raw); if (!blocked.remove(p)) return p + " was not blocked"; Long c = counts.get(p); return p + " unblocked" + (c == null ? "" : " = " + c); }
        List<Suggestion> suggest(String raw) {
            String pre = squeeze(raw); int a = 0; while (a < pre.length() && pre.charAt(a) == ' ') a++; String q = pre.substring(a);
            List<Suggestion> l = new ArrayList<>();
            for (var e : counts.entrySet()) if (e.getKey().startsWith(q) && !blocked.contains(e.getKey())) l.add(new Suggestion(e.getKey(), e.getValue()));
            l.sort(BEST); return l.subList(0, Math.min(k, l.size()));
        }
    }

    static String err(Supplier<?> s) { try { return String.valueOf(s.get()); } catch (IllegalArgumentException e) { return "ERR " + e.getMessage(); } catch (Throwable e) { return "ERR " + e.getClass().getSimpleName(); } }
    static final String[] WORDS = {"new", "newton", "news", "york", "ne", "n", "apple", "app", "apps", "a", "delhi", "del", "i'm"};
    static String messy(Random r, String p) {                                   // random case and white space around and between words
        StringBuilder b = new StringBuilder(); if (r.nextInt(4) == 0) b.append(r.nextBoolean() ? "  " : "\t");
        for (char c : p.toCharArray()) { if (c == ' ') b.append(r.nextInt(3) == 0 ? " \t " : r.nextInt(3) == 0 ? "  " : " "); else b.append(r.nextInt(5) == 0 ? Character.toUpperCase(c) : c); }
        if (r.nextInt(4) == 0) b.append(r.nextBoolean() ? " " : "\n"); return b.toString();
    }
    static boolean randomRun(Factory fac, long seed) {
        Random r = new Random(seed); int k = 1 + r.nextInt(4); Engine e = fac.make(k); Model m = new Model(k); List<String> known = new ArrayList<>();
        for (int op = 0; op < 40 + r.nextInt(60); op++) {
            String ph;
            int pick = r.nextInt(40);
            if (pick == 0) ph = new String[]{"", "   ", "new-york", "café", "a".repeat(51), "a".repeat(50), "b".repeat(49) + " c"}[r.nextInt(7)];
            else if (pick < 12 && !known.isEmpty()) ph = known.get(r.nextInt(known.size()));
            else { StringBuilder b = new StringBuilder(WORDS[r.nextInt(WORDS.length)]); for (int w = r.nextInt(3); w > 0; w--) b.append(' ').append(WORDS[r.nextInt(WORDS.length)]); ph = b.toString(); known.add(ph); }
            String raw = messy(r, ph); int kind = r.nextInt(100); String a, b;
            if (kind < 50) { long t = r.nextInt(30) == 0 ? (r.nextBoolean() ? 0 : MAX_TIMES + 1) : 1 + r.nextInt(3); a = err(() -> e.add(raw, t)); b = err(() -> m.add(raw, t)); }
            else if (kind < 58) { a = err(() -> e.block(raw)); b = err(() -> m.block(raw)); }
            else if (kind < 66) { a = err(() -> e.unblock(raw)); b = err(() -> m.unblock(raw)); }
            else {
                String pre = r.nextInt(8) == 0 ? new String[]{"", " ", "x?", "zz", "NEW ", "a"}[r.nextInt(6)] : raw.substring(0, r.nextInt(raw.length() + 1)) + (r.nextInt(4) == 0 ? " " : "");
                a = err(() -> e.suggest(pre)); b = err(() -> m.suggest(pre));
            }
            if (!a.equals(b)) return false;
        }
        return true;
    }

    static int passed = 0, failed = 0; static boolean quiet = false;
    static void check(String name, boolean ok) { if (ok) passed++; else failed++; if (!quiet) System.out.println("  " + (ok ? "PASS " : "FAIL ") + name); }
    static String sug(Engine e, String p) { return e.suggest(p).toString(); }
    static boolean suite(Factory fac, boolean loud) {
        quiet = !loud; int f0 = failed;
        { Engine e = fac.make(3); e.add("weather", 50); e.add("web mail", 20); e.add("wedding ideas", 35); e.add("west bengal", 5);
          check("the top 3 for a prefix, most searched first", sug(e, "we").equals("[weather (50), wedding ideas (35), web mail (20)]")); }
        { Engine e = fac.make(2); e.add("cat", 7); e.add("car", 7); e.add("cab", 7);
          check("equal counts are broken alphabetically: cab, car before cat", sug(e, "ca").equals("[cab (7), car (7)]")); }
        { Engine e = fac.make(3); String a = err(() -> e.add("  New\tYork  ", 2)), b = err(() -> e.add("new york", 3));
          check("phrases are lower-cased, white space squeezed and trimmed: '  New\\tYork  ' and 'new york' are one phrase", a.equals("new york = 2") && b.equals("new york = 5") && sug(e, "NEW").equals("[new york (5)]")); }
        { Engine e = fac.make(5); e.add("new york", 9); e.add("new delhi", 8); e.add("newton", 7); e.add("news", 6);
          check("a trailing space in the prefix counts: 'new ' suggests new york and new delhi, not newton or news", sug(e, "new ").equals("[new york (9), new delhi (8)]") && sug(e, "new").equals("[new york (9), new delhi (8), newton (7), news (6)]")); }
        { Engine e = fac.make(3); e.add("app", 4); e.add("apple", 9); e.add("apps", 2);
          check("a phrase equal to the prefix is suggested too: 'app' itself", sug(e, "app").equals("[apple (9), app (4), apps (2)]")); }
        { Engine e = fac.make(3); e.add("pizza", 10); e.add("pasta", 9); e.add("paneer", 8); e.add("pav bhaji", 3); e.add("pav bhaji", 20);
          check("a phrase that climbs moves to the top of every list on its path (pav bhaji 3 -> 23)", sug(e, "p").equals("[pav bhaji (23), pizza (10), pasta (9)]") && sug(e, "pa").equals("[pav bhaji (23), pasta (9), paneer (8)]") && sug(e, "").equals("[pav bhaji (23), pizza (10), pasta (9)]")); }
        { Engine e = fac.make(2); e.add("bomb making", 90); e.add("bombay", 40); e.add("bombay times", 30); String r1 = err(() -> e.block("Bomb Making"));
          check("blocking hides a phrase and refills the list from below: bombay times appears", r1.equals("bomb making blocked") && sug(e, "bom").equals("[bombay (40), bombay times (30)]") && sug(e, "").equals("[bombay (40), bombay times (30)]")); }
        { Engine e = fac.make(2); e.add("ipl live", 10); e.add("ipl score", 5); e.block("ipl live"); String a = e.add("ipl live", 4); String u = e.unblock("ipl live");
          check("counts keep growing while blocked, and unblocking shows the phrase again with its full count", a.equals("ipl live = 14 (blocked)") && u.equals("ipl live unblocked = 14") && sug(e, "ipl").equals("[ipl live (14), ipl score (5)]")); }
        { Engine e = fac.make(2); String a50 = err(() -> e.add("x".repeat(50), 1)), a51 = err(() -> e.add("x".repeat(51), 1)), sp = err(() -> e.add("x".repeat(25) + "   " + "y".repeat(24), 1));
          check("50 characters are allowed, 51 aren't; the limit applies after squeezing spaces", a50.equals("x".repeat(50) + " = 1") && a51.equals("ERR longer than 50") && sp.equals("x".repeat(25) + " " + "y".repeat(24) + " = 1")); }
        { Engine e = fac.make(2); String a = err(() -> e.add("   ", 1)), b = err(() -> e.add("new-york", 1)), c = err(() -> e.add("café", 1)), d = err(() -> e.add("ok", 0)), f = err(() -> e.add("ok", MAX_TIMES + 1));
          check("bad input is refused and changes nothing: empty, a dash, an accent, 0 times, too many times", a.equals("ERR empty phrase") && b.equals("ERR bad character") && c.equals("ERR bad character") && d.equals("ERR times must be 1..1000000") && f.equals(d) && sug(e, "").equals("[]")); }
        { Engine e = fac.make(2); e.add("delhi", 3); e.add("mumbai", 5); e.add("chennai", 1);
          check("an unknown prefix or one with a bad character gives an empty list; the empty prefix gives the overall top k", sug(e, "kol").equals("[]") && sug(e, "de?").equals("[]") && sug(e, "").equals("[mumbai (5), delhi (3)]")); }
        { boolean ok = true; for (long sd = 1; sd <= 2_000 && ok; sd++) ok = randomRun(fac, sd);
          check("2,000 random runs (messy case and spacing, blocks, unblocks, bad input, k from 1 to 4, prefixes cut anywhere) match the model", ok); }
        quiet = false; return failed == f0;
    }

    public static void main(String[] args) {
        System.out.println("demo: a search box with k = 3:");
        Engine e = new Engine(3);
        Object[][] steps = {
            {"add 'weather' x50, 'Weather Today' x30, 'web series' x12, 'webmail' x12", (Supplier<String>) () -> e.add("weather", 50) + "; " + e.add("Weather Today", 30) + "; " + e.add("web series", 12) + "; " + e.add("webmail", 12)},
            {"suggest 'we'", (Supplier<String>) () -> sug(e, "we")},
            {"suggest 'web'  (tie at 12: alphabetical)", (Supplier<String>) () -> sug(e, "web")},
            {"suggest 'weather '  (trailing space)", (Supplier<String>) () -> sug(e, "weather ")},
            {"add 'web series' x40 (it climbs)", (Supplier<String>) () -> e.add("web series", 40)},
            {"suggest 'we'", (Supplier<String>) () -> sug(e, "we")},
            {"block 'web series'", (Supplier<String>) () -> e.block("web series")},
            {"suggest 'we'  (webmail fills the gap)", (Supplier<String>) () -> sug(e, "we")},
            {"add 'web series' x5 while blocked", (Supplier<String>) () -> e.add("web series", 5)},
            {"unblock 'web series'", (Supplier<String>) () -> e.unblock("web series")},
            {"suggest 'w'", (Supplier<String>) () -> sug(e, "w")},
            {"add 'web-series'", (Supplier<String>) () -> err(() -> e.add("web-series", 1))},
            {"suggest 'xyz'", (Supplier<String>) () -> sug(e, "xyz")}};
        for (Object[] st : steps) System.out.printf("  %-62s -> %s%n", st[0], ((Supplier<?>) st[1]).get());
        System.out.println("tests on the real design:");
        boolean ok = suite(Engine::new, true);
        System.out.println("  " + passed + " passed, " + failed + " failed -> " + (ok ? "ALL PASS" : "BROKEN"));
        System.out.println("mutants (each must be killed):");
        Map<String, Factory> muts = new LinkedHashMap<>();
        muts.put("TieReversed", TieReversed::new); muts.put("NoLowercase", NoLowercase::new); muts.put("NoResort", NoResort::new); muts.put("NoRefill", NoRefill::new);
        muts.put("ExcludeExact", ExcludeExact::new); muts.put("LengthEdge", LengthEdge::new); muts.put("UnblockNoRestore", UnblockNoRestore::new); muts.put("PrefixTrimmed", PrefixTrimmed::new);
        int killed = 0; StringBuilder alone = new StringBuilder();
        for (var mu : muts.entrySet()) {
            int ps = passed, fl = failed; boolean survived; String threw = null;
            try { survived = suite(mu.getValue(), false); } catch (Throwable e2) { survived = false; threw = e2.getClass().getSimpleName(); }
            int fails = failed - fl; passed = ps; failed = fl; if (!survived) killed++;
            System.out.println("  " + mu.getKey() + ": " + (survived ? "SURVIVED" : threw != null ? "killed (" + fails + " failing tests, then a test threw " + threw + ")" : "killed (" + fails + " failing tests)"));
            int bad = 0; for (long sd = 1; sd <= 2_000; sd++) { boolean same; try { same = randomRun(mu.getValue(), sd); } catch (Throwable e3) { same = false; } if (!same) bad++; }
            alone.append(String.format("  %-18s fails %,d of 2,000 random runs%n", mu.getKey(), bad));
        }
        System.out.println("  " + killed + "/" + muts.size() + " mutants killed");
        System.out.println("random runs alone (no hand-written test):"); System.out.print(alone);
        int realBad = 0; for (long sd = 1; sd <= 2_000; sd++) if (!randomRun(Engine::new, sd)) realBad++;
        System.out.println("  real design        fails " + realBad + " of 2,000 random runs");
    }
}
```

Real output (JDK 21):

```text
demo: a search box with k = 3:
  add 'weather' x50, 'Weather Today' x30, 'web series' x12, 'webmail' x12 -> weather = 50; weather today = 30; web series = 12; webmail = 12
  suggest 'we'                                                   -> [weather (50), weather today (30), web series (12)]
  suggest 'web'  (tie at 12: alphabetical)                       -> [web series (12), webmail (12)]
  suggest 'weather '  (trailing space)                           -> [weather today (30)]
  add 'web series' x40 (it climbs)                               -> web series = 52
  suggest 'we'                                                   -> [web series (52), weather (50), weather today (30)]
  block 'web series'                                             -> web series blocked
  suggest 'we'  (webmail fills the gap)                          -> [weather (50), weather today (30), webmail (12)]
  add 'web series' x5 while blocked                              -> web series = 57 (blocked)
  unblock 'web series'                                           -> web series unblocked = 57
  suggest 'w'                                                    -> [web series (57), weather (50), weather today (30)]
  add 'web-series'                                               -> ERR bad character
  suggest 'xyz'                                                  -> []
tests on the real design:
  PASS the top 3 for a prefix, most searched first
  PASS equal counts are broken alphabetically: cab, car before cat
  PASS phrases are lower-cased, white space squeezed and trimmed: '  New\tYork  ' and 'new york' are one phrase
  PASS a trailing space in the prefix counts: 'new ' suggests new york and new delhi, not newton or news
  PASS a phrase equal to the prefix is suggested too: 'app' itself
  PASS a phrase that climbs moves to the top of every list on its path (pav bhaji 3 -> 23)
  PASS blocking hides a phrase and refills the list from below: bombay times appears
  PASS counts keep growing while blocked, and unblocking shows the phrase again with its full count
  PASS 50 characters are allowed, 51 aren't; the limit applies after squeezing spaces
  PASS bad input is refused and changes nothing: empty, a dash, an accent, 0 times, too many times
  PASS an unknown prefix or one with a bad character gives an empty list; the empty prefix gives the overall top k
  PASS 2,000 random runs (messy case and spacing, blocks, unblocks, bad input, k from 1 to 4, prefixes cut anywhere) match the model
  12 passed, 0 failed -> ALL PASS
mutants (each must be killed):
  TieReversed: killed (2 failing tests)
  NoLowercase: killed (3 failing tests)
  NoResort: killed (2 failing tests)
  NoRefill: killed (2 failing tests)
  ExcludeExact: killed (2 failing tests)
  LengthEdge: killed (2 failing tests)
  UnblockNoRestore: killed (2 failing tests)
  PrefixTrimmed: killed (2 failing tests)
  8/8 mutants killed
random runs alone (no hand-written test):
  TieReversed        fails 1,935 of 2,000 random runs
  NoLowercase        fails 2,000 of 2,000 random runs
  NoResort           fails 506 of 2,000 random runs
  NoRefill           fails 179 of 2,000 random runs
  ExcludeExact       fails 1,035 of 2,000 random runs
  LengthEdge         fails 219 of 2,000 random runs
  UnblockNoRestore   fails 45 of 2,000 random runs
  PrefixTrimmed      fails 1,773 of 2,000 random runs
  real design        fails 0 of 2,000 random runs
```

## 8. How the built-in pieces work inside
> **In one line:** the JDK parts the design leans on, and what they cost.
>
> **Picture:** what's inside the drawers.

| Built-in | Inside, as I know it | Used for |
|---|---|---|
| `TreeMap<Character, Node>` | a red-black tree: O(log children) get and put; keys in order | children; ordered iteration in `refill` |
| `ArrayList.sort(Comparator)` | TimSort; fast on lists that are nearly sorted, as these are after one change | `offer` and `refill` |
| `Comparator.comparingLong(...).reversed().thenComparing(...)` | chained comparators | `BEST` |
| `String.toLowerCase(Locale.ROOT)` | lower-cases without the user's language rules (the Turkish dotless i problem) | normalising |
| `replaceAll("\\s+", " ")`, `strip()`, `stripLeading()` | regex replacement; trims Unicode white space | squeezing and trimming |
| `HashMap.merge(key, 1L, Long::sum)` | insert or add in one call | counts |
| `List.copyOf` | an unmodifiable copy | safe publishing in the race (§10) |
| `ConcurrentHashMap` | lock-free reads, safe concurrent writes | children in the copy-on-write trie |
| `volatile` field | a write is visible to every later read | the published list |

## 9. Dry run of the demo
> **In one line:** follow three node lists through the demo.
>
> **Picture:** the drawer fronts for "w", "we" and "web" after each step.

With k = 3:

| Step | Printed by the demo | `we` list (worked out) | `web` list (worked out) | Why |
|---|---|---|---|---|
| after the 4 adds | `we`: weather 50, weather today 30, web series 12; `web`: web series 12, webmail 12 | as printed | as printed | webmail ties web series at 12 and loses alphabetically at `we` |
| add web series ×40 | `we`: web series 52, weather 50, weather today 30 | as printed | web series 52, webmail 12 | the phrase is already in both lists: replaced, then re-sorted |
| block web series | `we`: weather 50, weather today 30, webmail 12 | as printed | webmail 12 | removed, then each list rebuilt from below: `web` first, then `we` takes webmail from `web` |
| add ×5 while blocked | "web series = 57 (blocked)" | unchanged | unchanged | the count grows; nothing is offered to the lists |
| unblock | `w`: web series 57, weather 50, weather today 30 | web series 57, weather 50, weather today 30 | web series 57, webmail 12 | offered again with its full count |

The worked-out columns follow from the rules; the demo prints only the lists in the second column.

- **`suggest("weather ")`** returned only "weather today": the trailing space excludes "weather" itself.
- **`suggest("xyz")`** returned `[]`: no node for `x`.

## 10. Concurrency: suggestions under real threads
> **In one line:** readers must see whole lists; without a lock the trie breaks, one lock lets the writers starve the readers, and copy-on-write lists let readers run without any lock.
>
> **Picture:** reading the drawer fronts while the librarian replaces them: a glass case you can look through while a new card is printed and swapped in.

```java
import java.util.*; import java.util.concurrent.*; import java.util.concurrent.atomic.*; import java.util.concurrent.locks.*;

// Real threads: 6 readers ask for suggestions while 2 writers record searches. A good answer is sorted, has no duplicates and at most k entries.
public class SuggestRace {
    record S(String phrase, long count) {}
    static final Comparator<S> BEST = Comparator.comparingLong(S::count).reversed().thenComparing(S::phrase);
    static final int K = 5, READERS = 6, WRITERS = 2; static final long RUN_MS = 1_000;
    interface Ac { void add(String p); List<S> suggest(String pre); long total(); }

    static class Plain implements Ac {                                         // the lesson's design, no locking at all
        static class Node { TreeMap<Character, Node> kids = new TreeMap<>(); List<S> top = new ArrayList<>(); }
        final Node root = new Node(); final Map<String, Long> counts = new HashMap<>();
        public void add(String p) {
            long c = counts.merge(p, 1L, Long::sum); Node n = root; offer(n, new S(p, c));
            for (char ch : p.toCharArray()) { n = n.kids.computeIfAbsent(ch, x -> new Node()); offer(n, new S(p, c)); }
        }
        void offer(Node n, S s) {
            for (int i = 0; i < n.top.size(); i++) if (n.top.get(i).phrase().equals(s.phrase())) { n.top.set(i, s); n.top.sort(BEST); return; }
            n.top.add(s); n.top.sort(BEST); if (n.top.size() > K) n.top.remove(n.top.size() - 1);
        }
        public List<S> suggest(String pre) { Node n = root; for (char ch : pre.toCharArray()) { n = n.kids.get(ch); if (n == null) return List.of(); } return new ArrayList<>(n.top); }
        public long total() { long t = 0; for (long v : counts.values()) t += v; return t; }
    }
    static class OneLock implements Ac {
        final Plain p = new Plain();
        public synchronized void add(String s) { p.add(s); }
        public synchronized List<S> suggest(String pre) { return p.suggest(pre); }
        public long total() { return p.total(); }
    }
    static class RwLock implements Ac {
        final Plain p = new Plain(); final ReentrantReadWriteLock l = new ReentrantReadWriteLock();
        public void add(String s) { l.writeLock().lock(); try { p.add(s); } finally { l.writeLock().unlock(); } }
        public List<S> suggest(String pre) { l.readLock().lock(); try { return p.suggest(pre); } finally { l.readLock().unlock(); } }
        public long total() { return p.total(); }
    }
    static class CopyOnWrite implements Ac {                                   // writers take a lock and publish new immutable lists; readers take no lock
        static class Node { final ConcurrentHashMap<Character, Node> kids = new ConcurrentHashMap<>(); volatile List<S> top = List.of(); }
        final Node root = new Node(); final Map<String, Long> counts = new HashMap<>(); final Object writeLock = new Object();
        public void add(String p) {
            synchronized (writeLock) {
                long c = counts.merge(p, 1L, Long::sum); Node n = root; offer(n, new S(p, c));
                for (char ch : p.toCharArray()) { n = n.kids.computeIfAbsent(ch, x -> new Node()); offer(n, new S(p, c)); }
            }
        }
        void offer(Node n, S s) {
            List<S> l = new ArrayList<>(n.top); l.removeIf(x -> x.phrase().equals(s.phrase())); l.add(s); l.sort(BEST);
            n.top = List.copyOf(l.subList(0, Math.min(K, l.size())));               // one volatile write: readers see the old list or the new one
        }
        public List<S> suggest(String pre) { Node n = root; for (char ch : pre.toCharArray()) { n = n.kids.get(ch); if (n == null) return List.of(); } return n.top; }
        public long total() { synchronized (writeLock) { long t = 0; for (long v : counts.values()) t += v; return t; } }
    }

    static String[] phrases = new String[5_000];
    static void race(String name, Ac ac) throws Exception {
        Random seed = new Random(45); for (int i = 0; i < phrases.length; i++) ac.add(phrases[i]);   // every phrase once before the race
        AtomicBoolean stop = new AtomicBoolean(); AtomicReference<String> firstW = new AtomicReference<>("-"); AtomicLong firstAt = new AtomicLong(-1); LongAdder reads = new LongAdder(), writes = new LongAdder(), bad = new LongAdder(), threwR = new LongAdder(), threwW = new LongAdder();
        List<Thread> ts = new ArrayList<>();
        for (int w = 0; w < WRITERS; w++) { long sd = seed.nextLong(); ts.add(new Thread(() -> {
            SplittableRandom r = new SplittableRandom(sd); long n = 0;
            while (!stop.get()) { int i = (int) Math.min(phrases.length - 1, Math.floor(Math.pow(r.nextDouble(), 3) * phrases.length)); try { ac.add(phrases[i]); n++; } catch (RuntimeException e) { threwW.increment(); if (firstW.compareAndSet("-", e.getClass().getSimpleName())) firstAt.set(n); } }   // skewed: a few hot phrases
            writes.add(n); })); }
        for (int q = 0; q < READERS; q++) { long sd = seed.nextLong(); ts.add(new Thread(() -> {
            SplittableRandom r = new SplittableRandom(sd); long n = 0, b = 0;
            while (!stop.get()) {
                String p = phrases[r.nextInt(phrases.length)]; String pre = p.substring(0, 1 + r.nextInt(Math.min(4, p.length())));
                try {
                    List<S> l = ac.suggest(pre); Set<String> seen = new HashSet<>(); boolean ok = l.size() <= K;
                    for (int i = 0; i < l.size(); i++) { ok &= seen.add(l.get(i).phrase()) && l.get(i).phrase().startsWith(pre); if (i > 0) ok &= BEST.compare(l.get(i - 1), l.get(i)) < 0; }
                    if (!ok) b++;
                } catch (RuntimeException e) { threwR.increment(); }
                n++;
            }
            reads.add(n); bad.add(b); })); }
        ts.forEach(Thread::start); Thread.sleep(RUN_MS); stop.set(true); for (Thread t : ts) t.join();
        long lost = phrases.length + writes.sum() + threwW.sum() - ac.total();   // every attempted add, finished or not, should have counted once
        System.out.printf("  %-34s %,10d suggestions/s, %,8d searches recorded/s | wrong answers %,7d (%.3f%%), exceptions: readers %,d, writers %,d | counts lost %,d%s%n",
                name, reads.sum() * 1000 / RUN_MS, writes.sum() * 1000 / RUN_MS, bad.sum(), 100.0 * bad.sum() / Math.max(1, reads.sum()), threwR.sum(), threwW.sum(), lost, firstW.get().equals("-") ? "" : " | first writer exception " + firstW.get() + " after " + firstAt.get() + " good writes by that thread");
    }
    public static void main(String[] a) throws Exception {
        Random r = new Random(4545); String[] syl = {"ma", "na", "pa", "ra", "sa", "ta", "ka", "la", "di", "ri", "mo", "ne"};
        for (int i = 0; i < phrases.length; i++) { StringBuilder b = new StringBuilder(); for (int s = 2 + r.nextInt(4); s > 0; s--) b.append(syl[r.nextInt(syl.length)]); phrases[i] = b + " " + i % 97; }
        System.out.println(READERS + " readers and " + WRITERS + " writers for " + RUN_MS + " ms each; 5,000 phrases, k = " + K + "; a wrong answer is unsorted, has a duplicate or a wrong phrase, or has more than k entries:");
        race("no locking", new Plain());
        race("one lock (synchronized)", new OneLock());
        race("read-write lock", new RwLock());
        race("copy-on-write lists, no read lock", new CopyOnWrite());
    }
}
```

Real output (JDK 21):

```text
6 readers and 2 writers for 1000 ms each; 5,000 phrases, k = 5; a wrong answer is unsorted, has a duplicate or a wrong phrase, or has more than k entries:
  no locking                          7,142,886 suggestions/s,    2,702 searches recorded/s | wrong answers       3 (0.000%), exceptions: readers 0, writers 3,068,431 | counts lost 1,126 | first writer exception ConcurrentModificationException after 19 good writes by that thread
  one lock (synchronized)               152,651 suggestions/s,  783,327 searches recorded/s | wrong answers       0 (0.000%), exceptions: readers 0, writers 0 | counts lost 0
  read-write lock                       760,580 suggestions/s,  433,391 searches recorded/s | wrong answers       0 (0.000%), exceptions: readers 0, writers 0 | counts lost 0
  copy-on-write lists, no read lock  22,783,324 suggestions/s,  297,689 searches recorded/s | wrong answers       0 (0.000%), exceptions: readers 0, writers 0 | counts lost 0
```

Over 7 runs:

| Design | Suggestions/s | Searches recorded/s | Wrong answers | Counts lost |
|---|---|---|---|---|
| No locking | 6.3–13.2 M | 171–3,115 | 0–236,975 | 1,126–2,721 |
| One lock (`synchronized`) | 95k–178k | 531k–829k | 0 | 0 |
| Read-write lock | 600k–850k | 268k–434k | 0 | 0 |
| Copy-on-write lists, no read lock | 14.9–23.1 M | 171k–310k | 0 | 0 |

- **No locking:** every add sorts the root's list, and both writers do it at once; that's my best explanation, not something the program proves. Writers failed with exceptions (2.1–4.0 M a second), so almost no searches were recorded, and 1,126–2,721 counts were lost per run. Readers got wrong answers (unsorted lists, duplicates, wrong phrases) in up to 2.2% of requests. How bad it got varied hugely from run to run, which is why such bugs pass tests.
- **One lock:** correct, but the two writers kept re-taking the lock, so the six readers got only 95k–178k suggestions a second. `synchronized` isn't fair: a thread that releases the lock can take it again before a waiting thread wakes, as I know it.
- **Read-write lock:** readers share the lock, so 600k–850k suggestions a second; writes wait for readers and are slower.
- **Copy-on-write lists:** a writer (one at a time, under a lock) builds a new list for each node on the path and publishes it with one `volatile` write. Readers take no lock and always get a whole list. They got 14.9–23.1 M suggestions a second, 25–30 times the read-write lock. The price is a new small list for each node on the path, on every write. For a search box, with far more reads than writes, that's the right trade.
- **What a reader can still see:** two lists from the same moment aren't guaranteed (one reader reads one node, so it doesn't matter here). Counts in a suggestion may be a few searches old, which is fine for autocomplete.
- **In production,** as I know it, suggestions are often rebuilt offline from search logs (every few minutes or hours) and shipped as an immutable structure. That's copy-on-write for the whole trie.

## 11. Extensibility: likely follow-ups
> **In one line:** each follow-up changes one part; the rest stays.
>
> **Picture:** new requests from the product manager.

| Follow-up | Change |
|---|---|
| Recent searches matter more | store a decayed score instead of a count (multiply all by 0.99 per hour, or add time-weighted points); a decrease means lists must be rebuilt, like `block` |
| Personal suggestions | merge the global top k with the user's own recent phrases at request time |
| Typo tolerance ("wether") | search the trie allowing one edit (a bounded walk), or index common misspellings |
| Many languages | normalise with Unicode NFC and language-aware lower-casing; per-language tries |
| Huge vocabularies | compress chains of single-child nodes (a radix tree); store the lists for top nodes only and compute deep ones on demand |
| Sharding | split by first characters, or replicate the whole small structure to every server (system design Day 18) |
| Remove a phrase completely | like `block`, plus delete its count and prune empty nodes |

## 12. Common mistakes
> **In one line:** each of these shows the wrong suggestion to millions of people.
>
> **Picture:** the drawer fronts that lied.

1. Scanning the subtree on every keystroke (fine for 1,000 phrases, not for 100 million).
2. Not re-sorting when a phrase already in the list climbs (`NoResort`).
3. Removing a phrase from the cached lists without refilling them (`NoRefill`): lists shrink, and the 4th best never comes back.
4. Refilling parents before children: the parent rebuilds from stale lists.
5. Resetting the count on block, or forgetting to restore on unblock (`UnblockNoRestore`).
6. No tie-break, so the order depends on insertion order or the hash map.
7. Not normalising, so "New York" and "new york" compete with each other (`NoLowercase`).
8. Trimming the prefix: "new " then suggests "newton" (`PrefixTrimmed`).
9. Excluding the phrase equal to the prefix (`ExcludeExact`).
10. Off-by-one limits (`LengthEdge`).
11. Sharing the trie between threads without a plan (§10).

## 13. Every-corner checklist
> **In one line:** go through this before you say "done".
>
> **Picture:** the pre-flight card.

- [ ] Normalisation rules written down: case, white space, allowed characters, length after normalising.
- [ ] Prefix rules: leading spaces dropped, one trailing space kept, odd characters give `[]`.
- [ ] Ordering: count, then alphabetical.
- [ ] Every node's list is the exact top k of its subtree, after every operation.
- [ ] Add: re-sort when present; insert and cut to k when not.
- [ ] Block: remove and refill, deepest first. Unblock: offer the full count again.
- [ ] Counts keep growing while blocked.
- [ ] k = 1 works; the empty prefix gives the overall top k.
- [ ] A model test on random operations; a hand test for each rule.
- [ ] A concurrency plan: copy-on-write lists or an offline-built snapshot.

## 14. Interview questions with answers
> **In one line:** short answers you can say out loud.
>
> **Picture:** the interview room.

1. **Why a trie?** All phrases with a prefix live under one node, so the prefix lookup is O(prefix length).
2. **Why cache the top k in every node?** So a request reads one short list instead of scanning a subtree; the cost moves to writes, which are rarer.
3. **How does an update work?** Walk the path; in each list replace or insert the phrase with its new count, sort, cut to k.
4. **What about removing or lowering a phrase?** The next best may not be in the cached list, so rebuild each list on the path from its node's own phrase and children's lists, from the deepest node up.
5. **Memory?** Nodes × k suggestions: with a million nodes and k = 10, ten million references. Cap the depth of cached lists or compress chains if that's too much.
6. **How do ties break?** Alphabetically, so every server gives the same answer.
7. **What is "the same phrase"?** After normalising: lower case, one space between words, trimmed.
8. **How do you make it thread-safe?** Copy-on-write lists published with a volatile write (readers take no lock), or a read-write lock; never unlocked (§10).
9. **How would you test it?** A slow model (filter and sort a map) on thousands of random operations, plus hand tests for each rule; mutants to check the tests.
10. **How does it scale to billions of searches?** Count in a stream (Kafka, aggregation), rebuild the trie offline every few minutes, ship it to servers; system design Day 18.

## 15. Scenario-based questions
> **In one line:** symptoms and the first thing to check.
>
> **Picture:** the support queue.

1. **"After we blocked a phrase, 'b' shows only two suggestions instead of five."** No refill after removal (`NoRefill`).
2. **"A trending phrase has the highest count but shows third."** The list wasn't re-sorted when the phrase was already in it (`NoResort`).
3. **"'New York' and 'new york' appear as two suggestions."** Missing normalisation.
4. **"Typing 'new ' suggests 'newton'."** The prefix was trimmed (`PrefixTrimmed`).
5. **"We unblocked a phrase but it only came back days later."** Unblock didn't restore the lists; the next search did (`UnblockNoRestore`).
6. **"Suggestions are random-looking for equal counts, and differ between servers."** No tie-break.
7. **"Under load the suggestion service throws ConcurrentModificationException."** Shared lists without a concurrency plan (§10).

## 16. Quick revision
> **In one line:** the sticky note.
>
> **Picture:** the card in your pocket.

- Trie + the exact top k in every node; `suggest` = walk + one list.
- Add: replace or insert, sort, cut to k, along the path. Counts only grow.
- Block: remove, refill from own phrase + children's lists, deepest first. Unblock: offer again. Keep counting.
- Order: count desc, phrase asc. Normalise: lower, squeeze, trim; prefixes keep one trailing space.
- Threads: copy-on-write lists with a volatile publish (25–30 times a read-write lock's reads here); never unlocked.
