# Day 112: Design a Package Resolver With Semantic-Version Ranges (given "my app needs `web ^2.0.0` and `db ^1.0.0`", pick **one version of every package** so that **every** range of **every** chosen package is satisfied, prefer the **newest**, **backtrack** when a choice leads to a dead end, and get versions right: `1.10.0` is newer than `1.9.0`, `1.0.0-beta.11` is newer than `1.0.0-beta.2`, a pre-release is older than its release, and `^0.2.3` does **not** allow `0.3.0`)

**Goal:**
- Design the core of a package manager's version resolver (the part of npm, Cargo, pip, Maven or Gradle that turns "what I asked for" into a lock file):
  - **Versions** parsed strictly by **SemVer 2.0.0** (`MAJOR.MINOR.PATCH`, optional `-pre.release` and `+build`), with the spec's **precedence** rules.
  - **Ranges** like npm's: `^1.2.3`, `~1.2.3`, `>=1.0.0 <2.0.0`, `=1.2.3`, `1.2.3`, `*`, and alternatives with `||`, with npm's rule that a range doesn't match **pre-releases** unless it names one of the same `MAJOR.MINOR.PATCH`.
  - A **resolver** that keeps one version per package, decides packages in a fixed order, tries the newest version first, checks new requirements against packages already chosen, and **backtracks** (undoes the last choice and tries the next version) on a dead end.
  - A **truth** written a different way (a second precedence function on the raw strings and ranges as intervals) and a **brute force** over every possible selection, to check it all.
- Get the edge cases right: numbers compare as numbers, not text; numeric pre-release identifiers are lower than alphanumeric ones; build metadata never changes precedence; leading zeros are invalid; the upper bound of `^` and `~` is **exclusive**; `^0.x` is narrower than `^1.x`.
- Know what interviewers probe: why resolution is hard (it's NP-complete in general, from memory), why lock files exist, what "newest first" means, and why real resolvers (Cargo's, pub's PubGrub, pip's resolvelib) learn from conflicts instead of retrying blindly.
- Ready for: "Design a dependency resolver", "Implement semantic version comparison", "What does `^1.2.3` mean?", "How does npm/Maven pick versions?", "What is dependency hell and how do lock files help?".

**Run:** `javac PkgLab.java && java PkgLab` on JDK 21 (about 25 s: a demo with a backtracking trace, the spec's precedence list, parse corners and range examples, 3,000 random mini registries brute-forced, then 10 planted bugs each re-run on all of them). The timed part uses the lab's classes: `javac PkgLab.java PkgTimed.java && java PkgTimed`.

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. What I say about SemVer is from the SemVer 2.0.0 specification as I remember it (the precedence example list in the lab is the spec's); what I say about npm's range rules, Cargo, pip, Maven, Gradle and PubGrub is from memory, not checked on the box.
- `PkgLab` printed the same output on 6 runs (md5 `c1ed1815`), and the pasted output is a 7th.
- **Checks inside the lab:**
  - **Parsing:** 8 valid versions must parse and 12 invalid ones must be rejected (**bad parse**).
  - **Precedence:** every pair of 38 versions (the mini-world pool, the spec's list and the valid parse examples) must compare the same way in the main code and the truth (**wrong order**), and the spec's list, shuffled and sorted, must come back in the spec's order.
  - **Ranges:** every range used in every mini world, against every version of the pool, must match in the main code exactly when it matches in the truth (**wrong match**).
  - **3,000 mini worlds:** 5 packages with 2–5 versions each, 0–2 dependencies per version, 1–3 root requirements. A brute force tries **every** selection (each package absent or one of its versions) with the truth's rules. The resolver's answer must be valid (**invalid answer**), it may say "no solution" only when the brute force finds none (**missed solution**), and the version it picks for the first package it decides must be the newest version of that package that appears in **any** valid selection (**first pick not newest**).
  - **10 planted bugs** must each fail at least one check.
- **Checked by a separate program:** `java PkgLab FILE` dumps every mini world and the resolver's answer; `xcheck.py` turns versions into Python tuples (a different formulation), expands ranges with its own code, resolves every world with its own recursive search, and runs its own brute force with `itertools.product`.
- **What I changed after a run:**
  - In the first run the generator picked range bounds from the whole pool, and **2,349 of 3,000 worlds had no solution**: too few tests of the resolver itself. I made 70% of bounds come from versions the target package really has; now 1,314 worlds have a solution and 1,686 don't. Every check passed in both runs and all 10 bugs were caught in both.
  - The first `PkgTimed` resolved a 300-package registry whose dependencies mixed `^1` and `^2` ranges; it ran for over a minute without finishing (plain backtracking on many conflicts) and I stopped it. I changed that registry to one without conflicts (all ranges `^1.k.0`) and added a separate, small worst case that shows the exponential growth on purpose (section 10).
  - I added thousands separators to the bug report's counts after the first run.
  - `xcheck.py` agreed on its first run.

**What you'll be able to do after this:**
- Write SemVer precedence and npm-style ranges from memory, with the edge cases.
- Write a backtracking resolver and explain why its worst case is exponential, and what real resolvers do about it.
- Test a resolver against a brute force and know which checks catch which bug.

---

## 1. Words you need today
- **Package:** a named library (`web`, `db`, `log`) published in many **versions**.
- **Registry:** the catalogue of all packages, their versions, and each version's **dependencies** (other packages with a range each).
- **SemVer (Semantic Versioning):** `MAJOR.MINOR.PATCH`. MAJOR changes break users, MINOR adds features compatibly, PATCH fixes bugs.
- **Pre-release:** `1.0.0-beta.2`: a version before `1.0.0`, made of dot-separated **identifiers** (`beta`, `2`).
- **Build metadata:** `1.0.0+sha.5114f85`: a label that **doesn't** change precedence.
- **Precedence:** which of two versions is newer.
- **Range (version requirement):** a rule saying which versions are acceptable, like `^1.2.3`.
- **Comparator:** one condition such as `>=1.2.3` or `<2.0.0`. A **comparator set** is several joined by spaces (all must hold). `||` joins alternative sets.
- **Caret `^`:** "compatible with": changes that don't touch the leftmost non-zero number. `^1.2.3` = `>=1.2.3 <2.0.0`; `^0.2.3` = `>=0.2.3 <0.3.0`; `^0.0.3` = `>=0.0.3 <0.0.4`.
- **Tilde `~`:** "patch updates only": `~1.2.3` = `>=1.2.3 <1.3.0`.
- **Resolution:** choosing a version for every package needed so that all ranges are satisfied.
- **Backtracking:** a search that makes a choice, goes on, and on a dead end **undoes** the most recent choice and tries the next option.
- **Lock file:** the resolver's answer saved (`package-lock.json`, `Cargo.lock`, `poetry.lock`) so every machine installs exactly the same versions.
- **Diamond dependency:** two packages both depend on a third, with different ranges; one version must satisfy both.
- **Brute force:** checking every possible answer; only possible for tiny worlds, which is why it's a good truth for tests.

## 2. Requirements
> **In one line:** parse versions and ranges strictly, compare correctly, and find a valid selection preferring the newest, or say clearly that none exists.

**Functional:**
- `Ver.parse(s)`: strict SemVer 2.0.0; reject `1.2`, `01.2.3`, `v1.2.3`, `1.2.3-`, `1.2.3-01`, `1.2.3+`.
- `compareTo`: SemVer precedence (build ignored).
- `Range(text).test(v)`: npm-style ranges with the pre-release rule.
- `resolve(root)`: a map from package to version, or `null` if no selection satisfies everything.

**Non-functional:**
- **Correct:** never a selection that breaks a range; never "no solution" when one exists.
- **Predictable:** the same registry and request give the same answer (a fixed decision order, newest first).
- **Fast enough:** real projects have hundreds to thousands of packages; ordinary resolutions take milliseconds, and the bad cases need smarter search, not more hardware.

## 3. Entities and responsibilities
> **In one line:** a version, a comparator, a range, a registry, a resolver, and a truth that checks them.

| Class / method | Responsibility |
|---|---|
| `Ver` (record) | parse strictly; `compareTo` by SemVer precedence; `sameTuple` for the pre-release rule |
| `Cmp` (record) | one comparator: `>=`, `>`, `<=`, `<`, `=` and a version |
| `Range` | parse `^`, `~`, operators, exact versions, `*`, `||` into comparator sets; `test(v)` |
| `Registry` | versions per package (sorted ascending) and the dependencies of each `name@version` |
| `Resolver` | the backtracking search: `next()`, `solve(depth)`, `chosen`, `need`, `tried` |
| `Truth` | a second precedence on raw strings, ranges as intervals, `valid(selection)` |
| `brute(world, first)` | every selection: does one exist, and the newest first-package version among them |

## 4. The flow
> **In one line:** pick the alphabetically first package that is needed but not chosen; try its versions newest first; keep one only if it fits every range on it and its own requirements fit what's already chosen; recurse; undo on failure.

```text
resolve(root):     need[p] += range for every root requirement
solve():           p = smallest name in need that is not chosen        (none left: success)
                   for v in versions(p), newest first:
                       skip v unless every range in need[p] matches v
                       tried++
                       skip v if one of v's dependencies is already chosen at a version its range rejects
                       choose p = v; add v's dependency ranges to need
                       if solve(): return success
                       undo: un-choose p, remove the ranges v added
                   return failure                                     (the caller tries its next version)

Ver.compareTo:     major, minor, patch as numbers
                   then: no pre-release > has a pre-release
                   then identifier by identifier: both numeric -> as numbers; numeric < alphanumeric; else ASCII text
                   then: the shorter list is lower when all shared identifiers are equal

Range.test(v):     some set where every comparator holds, and (v has no pre-release, or a comparator in that set names a
                   pre-release with the same MAJOR.MINOR.PATCH as v)
```

**Why the first pick is the newest possible:** the resolver tries the first package's versions newest first and backtracks fully, so it returns with the first (newest) version for which **some** complete selection exists. Later packages are newest **given** earlier choices, which is a property of the decision order, not a global optimum (section 11).

## 5. APIs
```java
record Ver(long major, long minor, long patch, List<String> pre, String build, String text) implements Comparable<Ver> {
    static Ver parse(String s);          // IllegalArgumentException with the reason
}
final class Range { Range(String text); boolean test(Ver v); }
final class Registry { void add(String name, String version, String... depAndRange); }
final class Resolver { Resolver(Registry r, boolean trace); Map<String, Ver> resolve(Map<String, Range> root); }   // null: no solution
```
- **Parse once:** a `Ver` keeps its parsed parts; comparators never re-parse strings (section 10 measures why).
- **`resolve` returns `null`** for "no solution"; a real tool would return the **reason** (the chain of conflicting requirements), which is what users need most (section 11).

## 6. The key design decisions
1. **Numbers are numbers.** `STRING_COMPARE` compared `1.9.0` and `1.10.0` as text: 60 pairs in the wrong order, **17,724** wrong range matches, **134** invalid answers and **48** missed solutions.
2. **A pre-release is older than its release.** `1.0.0-rc.1 < 1.0.0`. `PRERELEASE_AFTER_RELEASE` reversed it: 76 pairs wrong, 29 invalid answers, 39 missed.
3. **Numeric identifiers compare as numbers and sort before text.** `beta.11` is newer than `beta.2`; `alpha.1 < alpha.beta`. `PRERELEASE_NUMERIC_AS_TEXT` compared them as text: 8 pairs wrong, the weakest ordering catch but still 19 invalid answers.
4. **`^` keeps the leftmost non-zero number.** `^0.2.3` stops before `0.3.0` because in `0.x` the minor number is the breaking one. `CARET_ZERO_LIKE_ONE` let `^0.2.3` reach `<1.0.0`: **1,883** wrong matches, 27 invalid answers.
5. **`~` only allows patches.** `TILDE_AS_CARET`: **11,071** wrong matches, 136 invalid answers.
6. **Ranges don't match pre-releases unless they ask for one** of the same `MAJOR.MINOR.PATCH`. Without the rule (`RANGE_MATCHES_PRERELEASE`) `*` and `^1.0.0` pulled in betas: **43,986** wrong matches and **330** invalid answers, the loudest bug.
7. **Upper bounds are exclusive.** `UPPER_BOUND_INCLUSIVE` let `^1.2.3` accept `2.0.0`: **11,922** wrong matches.
8. **Backtrack.** `NO_BACKTRACK` gave up after the first dead end: **250 worlds** reported "no solution" although the brute force found one. Range and order checks can't see this bug; only the brute force can.
9. **Check new requirements against packages already chosen.** `IGNORE_CHOSEN_CONSTRAINT` added a version whose dependency range rejected an already chosen version: **342 invalid answers**.
10. **Newest first.** `OLDEST_FIRST` gave valid answers every time and never missed a solution, so validity checks alone would pass it. Only the "first pick not newest" check caught it (**381 worlds**).

## 7. The full program
```java
import java.util.*;
import java.io.*;

// A package resolver with semantic-version ranges: strict SemVer 2.0.0 versions, npm-style ranges (^ ~ >= > <= < = exact * ||),
// one version per package, newest first with backtracking. Checked against a second implementation and a brute force.
public class PkgLab {
    static String BUG = "";                                   // the planted bug for this run, "" when correct
    static boolean bug(String b) { return BUG.equals(b); }

    // ---------- versions ----------
    record Ver(long major, long minor, long patch, List<String> pre, String build, String text) implements Comparable<Ver> {
        static Ver parse(String s) {
            String core = s, build = "", pre = null;
            int plus = core.indexOf('+'); if (plus >= 0) { build = core.substring(plus + 1); core = core.substring(0, plus); ids(build, false); }
            int dash = core.indexOf('-'); if (dash >= 0) { pre = core.substring(dash + 1); core = core.substring(0, dash); }
            String[] n = core.split("\\.", -1);
            if (n.length != 3) throw new IllegalArgumentException("need MAJOR.MINOR.PATCH: " + s);
            long[] v = new long[3];
            for (int i = 0; i < 3; i++) { if (!num(n[i])) throw new IllegalArgumentException("bad number '" + n[i] + "' in " + s); v[i] = Long.parseLong(n[i]); }
            return new Ver(v[0], v[1], v[2], pre == null ? List.of() : ids(pre, true), build, s);
        }
        static boolean num(String x) { return !x.isEmpty() && x.length() <= 18 && x.chars().allMatch(Character::isDigit) && (x.length() == 1 || x.charAt(0) != '0'); }
        static List<String> ids(String p, boolean pre) {
            String[] a = p.split("\\.", -1);
            for (String x : a) {
                if (x.isEmpty() || !x.chars().allMatch(c -> c == '-' || c >= '0' && c <= '9' || c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z')) throw new IllegalArgumentException("bad identifier '" + x + "'");
                if (pre && x.chars().allMatch(Character::isDigit) && x.length() > 1 && x.charAt(0) == '0') throw new IllegalArgumentException("leading zero in '" + x + "'");
            }
            return List.of(a);
        }
        public int compareTo(Ver o) {
            int c;
            if (bug("STRING_COMPARE")) { c = (major + "." + minor + "." + patch).compareTo(o.major + "." + o.minor + "." + o.patch); if (c != 0) return c; }
            else {
                if ((c = Long.compare(major, o.major)) != 0) return c;
                if ((c = Long.compare(minor, o.minor)) != 0) return c;
                if ((c = Long.compare(patch, o.patch)) != 0) return c;
            }
            if (pre.isEmpty() || o.pre.isEmpty()) {
                int r = Boolean.compare(pre.isEmpty(), o.pre.isEmpty());          // a release is higher than its pre-releases
                return bug("PRERELEASE_AFTER_RELEASE") ? -r : r;
            }
            for (int i = 0; i < Math.min(pre.size(), o.pre.size()); i++) {
                String a = pre.get(i), b = o.pre.get(i); boolean na = isNum(a), nb = isNum(b);
                if (na && nb && !bug("PRERELEASE_NUMERIC_AS_TEXT")) c = Long.compare(Long.parseLong(a), Long.parseLong(b));
                else if (na != nb && !bug("PRERELEASE_NUMERIC_AS_TEXT")) c = na ? -1 : 1;  // numeric identifiers are lower
                else c = a.compareTo(b);
                if (c != 0) return c;
            }
            return Integer.compare(pre.size(), o.pre.size());
        }
        static boolean isNum(String x) { return x.chars().allMatch(Character::isDigit); }
        boolean sameTuple(Ver o) { return major == o.major && minor == o.minor && patch == o.patch; }
        public String toString() { return text; }
    }

    // ---------- ranges ----------
    record Cmp(String op, Ver v) {
        boolean ok(Ver x) {
            int c = x.compareTo(v);
            return switch (op) {
                case ">=" -> c >= 0; case ">" -> c > 0; case "<=" -> c <= 0; case "=" -> c == 0;
                case "<" -> bug("UPPER_BOUND_INCLUSIVE") ? c <= 0 : c < 0;
                default -> throw new IllegalStateException(op);
            };
        }
    }
    static Ver plain(long a, long b, long c) { return new Ver(a, b, c, List.of(), "", a + "." + b + "." + c); }
    static final class Range {
        final String text; final List<List<Cmp>> sets = new ArrayList<>();
        Range(String text) {
            this.text = text;
            for (String part : text.split("\\|\\|")) {
                List<Cmp> set = new ArrayList<>();
                for (String t : part.trim().split("\\s+")) {
                    if (t.isEmpty() || t.equals("*")) continue;
                    if (t.startsWith("^")) {
                        Ver v = Ver.parse(t.substring(1)); set.add(new Cmp(">=", v));
                        Ver hi = v.major() > 0 || bug("CARET_ZERO_LIKE_ONE") ? plain(v.major() + 1, 0, 0) : v.minor() > 0 ? plain(0, v.minor() + 1, 0) : plain(0, 0, v.patch() + 1);
                        set.add(new Cmp("<", hi));
                    } else if (t.startsWith("~")) {
                        Ver v = Ver.parse(t.substring(1)); set.add(new Cmp(">=", v));
                        set.add(new Cmp("<", bug("TILDE_AS_CARET") && v.major() > 0 ? plain(v.major() + 1, 0, 0) : plain(v.major(), v.minor() + 1, 0)));
                    } else {
                        String op = t.startsWith(">=") || t.startsWith("<=") ? t.substring(0, 2) : t.startsWith(">") || t.startsWith("<") || t.startsWith("=") ? t.substring(0, 1) : "=";
                        set.add(new Cmp(op, Ver.parse(t.substring(op.equals("=") && !t.startsWith("=") ? 0 : op.length()))));
                    }
                }
                sets.add(set);
            }
        }
        // npm's rule: a pre-release matches only if some comparator of the same set names a pre-release of the same MAJOR.MINOR.PATCH
        boolean test(Ver x) {
            for (List<Cmp> set : sets) {
                boolean all = true; for (Cmp c : set) all &= c.ok(x);
                if (!all) continue;
                if (x.pre().isEmpty() || bug("RANGE_MATCHES_PRERELEASE")) return true;
                for (Cmp c : set) if (!c.v().pre().isEmpty() && c.v().sameTuple(x)) return true;
            }
            return false;
        }
        public String toString() { return text; }
    }

    // ---------- registry and resolver ----------
    static final class Registry {
        final TreeMap<String, List<Ver>> versions = new TreeMap<>();                 // ascending
        final Map<String, LinkedHashMap<String, Range>> deps = new HashMap<>();       // "name@ver" -> dependency -> range
        void add(String name, String ver, String... dr) {
            Ver v = Ver.parse(ver); List<Ver> l = versions.computeIfAbsent(name, k -> new ArrayList<>()); l.add(v); l.sort(null);
            LinkedHashMap<String, Range> d = new LinkedHashMap<>(); for (int i = 0; i < dr.length; i += 2) d.put(dr[i], new Range(dr[i + 1]));
            deps.put(name + "@" + v, d);
        }
        Map<String, Range> depsOf(String name, Ver v) { return deps.getOrDefault(name + "@" + v, new LinkedHashMap<>()); }
    }
    static final class Resolver {
        final Registry reg; final boolean trace; int tried;
        final TreeMap<String, Ver> chosen = new TreeMap<>();
        final Map<String, List<Range>> need = new HashMap<>();
        Resolver(Registry reg, boolean trace) { this.reg = reg; this.trace = trace; }
        Map<String, Ver> resolve(Map<String, Range> root) {
            for (var e : root.entrySet()) need.computeIfAbsent(e.getKey(), k -> new ArrayList<>()).add(e.getValue());
            return solve(0) ? new TreeMap<>(chosen) : null;
        }
        String next() { for (String n : new TreeSet<>(need.keySet())) if (!chosen.containsKey(n)) return n; return null; }
        boolean solve(int depth) {
            String name = next(); if (name == null) return true;
            List<Ver> vs = new ArrayList<>(reg.versions.getOrDefault(name, List.of()));
            if (!bug("OLDEST_FIRST")) Collections.reverse(vs);
            for (Ver v : vs) {
                boolean fits = true; for (Range r : need.get(name)) fits &= r.test(v);
                if (!fits) continue;
                tried++;
                Map<String, Range> d = reg.depsOf(name, v); String clash = null;
                if (!bug("IGNORE_CHOSEN_CONSTRAINT")) for (var e : d.entrySet()) if (chosen.containsKey(e.getKey()) && !e.getValue().test(chosen.get(e.getKey()))) { clash = e.getKey(); break; }
                if (clash != null) { if (trace) say(depth, "try " + name + " " + v + ": needs " + clash + " " + d.get(clash) + " but " + clash + " " + chosen.get(clash) + " is chosen"); continue; }
                if (trace) say(depth, "choose " + name + " " + v + (d.isEmpty() ? "" : " (needs " + fmt(d) + ")"));
                chosen.put(name, v); for (var e : d.entrySet()) need.computeIfAbsent(e.getKey(), k -> new ArrayList<>()).add(e.getValue());
                if (solve(depth + 1)) return true;
                chosen.remove(name); for (var e : d.entrySet()) { List<Range> l = need.get(e.getKey()); l.remove(l.size() - 1); if (l.isEmpty()) need.remove(e.getKey()); }
                if (trace) say(depth, "undo " + name + " " + v);
                if (bug("NO_BACKTRACK")) return false;
            }
            if (trace) say(depth, "no version of " + name + " fits " + need.get(name));
            return false;
        }
        static String fmt(Map<String, Range> d) { StringJoiner j = new StringJoiner(", "); d.forEach((k, r) -> j.add(k + " " + r)); return j.toString(); }
        static void say(int depth, String s) { System.out.println("  ".repeat(depth + 1) + s); }
    }

    // ---------- the truth: written separately, never bugged ----------
    static final class Truth {
        // precedence by building a comparable key: [major, minor, patch, release flag, then per identifier (kind, number or text)]
        static int cmp(String a, String b) {
            String[] x = core(a), y = core(b);
            for (int i = 0; i < 3; i++) { int c = new java.math.BigInteger(x[i]).compareTo(new java.math.BigInteger(y[i])); if (c != 0) return c; }
            String pa = x[3], pb = y[3];
            if (pa == null || pb == null) return pa == null ? (pb == null ? 0 : 1) : -1;
            String[] ia = pa.split("\\."), ib = pb.split("\\.");
            for (int i = 0; ; i++) {
                if (i == ia.length || i == ib.length) return Integer.compare(ia.length, ib.length);
                boolean da = ia[i].matches("[0-9]+"), db = ib[i].matches("[0-9]+"); int c;
                if (da && db) c = new java.math.BigInteger(ia[i]).compareTo(new java.math.BigInteger(ib[i]));
                else if (da || db) c = da ? -1 : 1;
                else c = ia[i].compareTo(ib[i]);
                if (c != 0) return c;
            }
        }
        static String[] core(String s) {                       // {major, minor, patch, pre-release or null}
            String t = s.split("\\+", 2)[0]; int d = t.indexOf('-'); String[] n = (d < 0 ? t : t.substring(0, d)).split("\\.");
            return new String[] { n[0], n[1], n[2], d < 0 ? null : t.substring(d + 1) };
        }
        // a range as alternatives; each alternative is {low, low inclusive, high, high inclusive, pre-release tuples allowed}
        static boolean sat(String range, String v) {
            for (String alt : range.split("\\|\\|")) {
                String lo = null, hi = null; boolean loIn = true, hiIn = true, ok = true; Set<String> preTuples = new HashSet<>();
                for (String t : alt.trim().split(" +")) {
                    if (t.isEmpty() || t.equals("*")) continue;
                    String op = t.replaceAll("[0-9].*$", ""), w = t.substring(op.length()); String[] c = core(w);
                    if (c[3] != null) preTuples.add(c[0] + "." + c[1] + "." + c[2]);
                    long M = Long.parseLong(c[0]), m = Long.parseLong(c[1]), p = Long.parseLong(c[2]);
                    String l2 = null, h2 = null; boolean li = true, hii = false;
                    switch (op) {
                        case "^" -> { l2 = w; h2 = M != 0 ? (M + 1) + ".0.0" : m != 0 ? "0." + (m + 1) + ".0" : "0.0." + (p + 1); }
                        case "~" -> { l2 = w; h2 = M + "." + (m + 1) + ".0"; }
                        case ">=" -> l2 = w;
                        case ">" -> { l2 = w; li = false; }
                        case "<=" -> { h2 = w; hii = true; }
                        case "<" -> h2 = w;
                        default -> { l2 = w; h2 = w; hii = true; }          // "=" or a bare version
                    }
                    if (l2 != null && (lo == null || cmp(l2, lo) > 0 || cmp(l2, lo) == 0 && !li)) { lo = l2; loIn = li; }
                    if (h2 != null && (hi == null || cmp(h2, hi) < 0 || cmp(h2, hi) == 0 && !hii)) { hi = h2; hiIn = hii; }
                }
                if (lo != null) { int c = cmp(v, lo); ok &= loIn ? c >= 0 : c > 0; }
                if (hi != null) { int c = cmp(v, hi); ok &= hiIn ? c <= 0 : c < 0; }
                String[] cv = core(v);
                if (ok && (cv[3] == null || preTuples.contains(cv[0] + "." + cv[1] + "." + cv[2]))) return true;
            }
            return false;
        }
        static boolean valid(Map<String, String> sel, Map<String, String> root, Map<String, Map<String, String>> deps) {
            for (var e : root.entrySet()) if (!sel.containsKey(e.getKey()) || !sat(e.getValue(), sel.get(e.getKey()))) return false;
            for (var s : sel.entrySet()) for (var d : deps.getOrDefault(s.getKey() + "@" + s.getValue(), Map.of()).entrySet())
                if (!sel.containsKey(d.getKey()) || !sat(d.getValue(), sel.get(d.getKey()))) return false;
            return true;
        }
    }

    // ---------- the mini worlds ----------
    static final String[] POOL = { "0.1.0", "0.1.5", "0.2.0", "0.2.3", "1.0.0-alpha", "1.0.0-alpha.1", "1.0.0-beta.2", "1.0.0-beta.11", "1.0.0-rc.1",
                                   "1.0.0", "1.2.0", "1.2.3", "1.9.0", "1.10.0", "2.0.0-rc.1", "2.0.0", "2.1.0", "10.0.0" };
    static String randRange(Random r, List<String> target) {    // bounds are mostly versions the target package really has
        String v = r.nextInt(10) < 7 ? target.get(r.nextInt(target.size())) : POOL[r.nextInt(POOL.length)], w = POOL[r.nextInt(POOL.length)];
        return switch (r.nextInt(10)) {
            case 0 -> "^" + v; case 1 -> "~" + v; case 2 -> ">=" + v; case 3 -> ">" + v + " <" + w; case 4 -> "<=" + v;
            case 5 -> "=" + v; case 6 -> v; case 7 -> "*"; case 8 -> "^" + v + " || ~" + w; default -> ">=" + v + " <" + w;
        };
    }
    record World(Map<String, String> root, TreeMap<String, List<String>> vers, Map<String, Map<String, String>> deps) {
        Registry registry() {
            Registry g = new Registry();
            vers.forEach((n, vs) -> { for (String v : vs) { List<String> dr = new ArrayList<>(); deps.getOrDefault(n + "@" + v, Map.of()).forEach((k, x) -> { dr.add(k); dr.add(x); }); g.add(n, v, dr.toArray(new String[0])); } });
            return g;
        }
        Map<String, Range> rootRanges() { Map<String, Range> m = new LinkedHashMap<>(); root.forEach((k, v) -> m.put(k, new Range(v))); return m; }
    }
    static World world(Random r) {
        String[] names = { "a", "b", "c", "d", "e" }; TreeMap<String, List<String>> vers = new TreeMap<>(); Map<String, Map<String, String>> deps = new HashMap<>();
        for (String n : names) { List<String> pool = new ArrayList<>(List.of(POOL)); Collections.shuffle(pool, r); vers.put(n, new ArrayList<>(pool.subList(0, 2 + r.nextInt(4)))); }
        for (String n : names) for (String v : vers.get(n)) {
            Map<String, String> d = new LinkedHashMap<>(); int k = r.nextInt(3);
            for (int i = 0; i < k; i++) { String t = names[r.nextInt(5)]; if (!t.equals(n)) d.put(t, randRange(r, vers.get(t))); }
            deps.put(n + "@" + v, d);
        }
        Map<String, String> root = new LinkedHashMap<>(); int k = 1 + r.nextInt(3); for (int i = 0; i < k; i++) { String t = names[r.nextInt(5)]; root.put(t, randRange(r, vers.get(t))); }
        return new World(root, vers, deps);
    }
    // brute force over every selection (each package absent or one of its versions); returns {exists, best version of the first decision}
    static String[] brute(World w, String first) {
        List<String> names = new ArrayList<>(w.vers().keySet()); int[] idx = new int[names.size()]; String best = null; boolean any = false;
        while (true) {
            Map<String, String> sel = new HashMap<>();
            for (int i = 0; i < idx.length; i++) if (idx[i] > 0) sel.put(names.get(i), w.vers().get(names.get(i)).get(idx[i] - 1));
            if (Truth.valid(sel, w.root(), w.deps())) { any = true; String f = sel.get(first); if (best == null || Truth.cmp(f, best) > 0) best = f; }
            int i = 0; while (i < idx.length && ++idx[i] > w.vers().get(names.get(i)).size()) idx[i++] = 0;
            if (i == idx.length) break;
        }
        return new String[] { any ? "yes" : "no", best };
    }

    static final String[] GOOD = { "1.2.3", "0.0.0", "1.2.3-0", "1.2.3-alpha-1", "1.2.3-x.7.z.92", "1.2.3+build.01", "1.2.3-rc.1+exp.sha.5114f85", "18446744.0.1" };
    static final String[] BAD = { "1.2", "1.2.3.4", "01.2.3", "1.02.3", "1.2.3-", "1.2.3-01", "1.2.3+", "v1.2.3", "1.2.3-a..b", "1.2.3-a_b", "-1.2.3", "" };
    static final String[] ORDER = { "1.0.0-alpha", "1.0.0-alpha.1", "1.0.0-alpha.beta", "1.0.0-beta", "1.0.0-beta.2", "1.0.0-beta.11", "1.0.0-rc.1", "1.0.0", "1.2.0", "1.9.0", "1.10.0", "2.0.0" };

    record Report(int badParse, int wrongOrder, int wrongMatch, int invalid, int missed, int notNewest, long tried, int solved, int worlds) {
        boolean pass() { return badParse + wrongOrder + wrongMatch + invalid + missed + notNewest == 0; }
        public String toString() {
            return String.format("bad parse %d, wrong order %,d pairs, wrong match %,d, invalid answer %,d, missed solution %,d, first pick not newest %,d -> %s",
                badParse, wrongOrder, wrongMatch, invalid, missed, notNewest, pass() ? "pass" : "FAIL");
        }
    }
    static Report check(List<World> worlds, List<String[]> truth, PrintWriter dump) {
        int badParse = 0, wrongOrder = 0, wrongMatch = 0, invalid = 0, missed = 0, notNewest = 0, solved = 0; long tried = 0;
        for (String g : GOOD) try { Ver.parse(g); } catch (IllegalArgumentException e) { badParse++; }
        for (String b : BAD) try { Ver.parse(b); badParse++; } catch (IllegalArgumentException e) { }
        List<String> vs = new ArrayList<>(List.of(POOL)); vs.addAll(List.of(ORDER)); vs.addAll(List.of(GOOD));
        for (String a : vs) for (String b : vs) if (Integer.signum(Ver.parse(a).compareTo(Ver.parse(b))) != Integer.signum(Truth.cmp(a, b))) wrongOrder++;
        for (int i = 0; i < worlds.size(); i++) {
            World w = worlds.get(i);
            Set<String> ranges = new LinkedHashSet<>(w.root().values()); w.deps().values().forEach(m -> ranges.addAll(m.values()));
            for (String rg : ranges) { Range R = new Range(rg); for (String v : POOL) if (R.test(Ver.parse(v)) != Truth.sat(rg, v)) wrongMatch++; }
            Resolver res = new Resolver(w.registry(), false); Map<String, Ver> got = res.resolve(w.rootRanges()); tried += res.tried;
            String[] t = truth.get(i); String first = new TreeSet<>(w.root().keySet()).first();
            if (got == null) { if (t[0].equals("yes")) missed++; }
            else {
                solved++; Map<String, String> sel = new HashMap<>(); got.forEach((k, v) -> sel.put(k, v.text()));
                if (!Truth.valid(sel, w.root(), w.deps())) invalid++;
                else if (Truth.cmp(sel.get(first), t[1]) != 0) notNewest++;
            }
            if (dump != null) {
                dump.println("W " + i); w.root().forEach((k, v) -> dump.println("R\t" + k + "\t" + v));
                w.vers().forEach((n, l) -> { for (String v : l) { dump.print("V\t" + n + "\t" + v); w.deps().get(n + "@" + v).forEach((k, x) -> dump.print("\t" + k + "\t" + x)); dump.println(); } });
                dump.println("A\t" + (got == null ? "none" : String.join(" ", got.entrySet().stream().map(e -> e.getKey() + "=" + e.getValue()).toList())) + "\t" + res.tried + "\t" + t[0]);
            }
        }
        return new Report(badParse, wrongOrder, wrongMatch, invalid, missed, notNewest, tried, solved, worlds.size());
    }

    static void demo() {
        System.out.println("Demo: app needs db ^1.0.0 and web ^2.0.0");
        Registry g = new Registry();
        g.add("db", "1.3.0", "log", "^1.0.0"); g.add("db", "1.4.0", "log", "~1.2.3");
        g.add("web", "2.0.0", "log", "^1.3.0"); g.add("web", "2.1.0", "log", "^1.3.0");
        for (String v : new String[] { "1.2.3", "1.2.9", "1.3.0", "1.10.0-beta.1", "2.0.0" }) g.add("log", v);
        Map<String, Range> root = new LinkedHashMap<>(); root.put("web", new Range("^2.0.0")); root.put("db", new Range("^1.0.0"));
        Resolver r = new Resolver(g, true); Map<String, Ver> got = r.resolve(root);
        System.out.println("  result: " + got + " after trying " + r.tried + " versions");
        System.out.println("  log versions newest first: " + new ArrayList<>(g.versions.get("log")).reversed() + " (1.10.0-beta.1 is skipped: ^1.0.0 doesn't match pre-releases)");
    }

    public static void main(String[] args) throws IOException {
        demo();
        List<String> sorted = new ArrayList<>(List.of(ORDER)); Collections.shuffle(sorted, new Random(1)); sorted.sort(Comparator.comparing(Ver::parse));
        System.out.println("\nprecedence (SemVer 2.0.0 example list, shuffled then sorted): " + String.join(" < ", sorted) + "; equals the spec's order: " + sorted.equals(List.of(ORDER)));
        System.out.println("1.0.0+build.1 vs 1.0.0+build.2: compareTo = " + Ver.parse("1.0.0+build.1").compareTo(Ver.parse("1.0.0+build.2")) + " (build metadata is ignored)");
        for (String b : BAD) try { Ver.parse(b); System.out.println("ACCEPTED " + b); } catch (IllegalArgumentException e) { System.out.println("rejected '" + b + "': " + e.getMessage()); }
        String[][] rs = { { "^1.2.3", "1.9.0" }, { "^1.2.3", "2.0.0" }, { "^0.2.3", "0.2.9" }, { "^0.2.3", "0.3.0" }, { "^0.0.3", "0.0.4" }, { "~1.2.3", "1.2.9" }, { "~1.2.3", "1.3.0" },
                          { ">=1.0.0 <2.0.0", "2.0.0-rc.1" }, { "^1.0.0-beta.2", "1.0.0-beta.11" }, { "^1.0.0-beta.2", "1.2.0-alpha" }, { "*", "1.0.0-rc.1" }, { "<2.0.0", "2.0.0" }, { "^1.2.3 || ~0.1.0", "0.1.5" } };
        for (String[] x : rs) System.out.printf("  %-22s %-14s %s%n", x[0], x[1], new Range(x[0]).test(Ver.parse(x[1])) ? "matches" : "no");
        Random rnd = new Random(11200); List<World> worlds = new ArrayList<>(); List<String[]> truth = new ArrayList<>();
        for (int i = 0; i < 3000; i++) { World w = world(rnd); worlds.add(w); truth.add(brute(w, new TreeSet<>(w.root().keySet()).first())); }
        long yes = truth.stream().filter(t -> t[0].equals("yes")).count();
        PrintWriter dump = args.length > 0 ? new PrintWriter(new FileWriter(args[0])) : null;
        Report ok = check(worlds, truth, dump); if (dump != null) dump.close();
        System.out.printf("%nmini worlds: %,d (5 packages, 2-5 versions each, 0-2 dependencies per version, 1-3 root requirements); brute force: %,d have a solution, %,d don't%n", worlds.size(), yes, worlds.size() - yes);
        System.out.printf("resolver: solved %,d, versions tried %,d (%.2f per world); %s%n", ok.solved(), ok.tried(), ok.tried() / (double) worlds.size(), ok);
        String[] bugs = { "STRING_COMPARE", "PRERELEASE_AFTER_RELEASE", "PRERELEASE_NUMERIC_AS_TEXT", "CARET_ZERO_LIKE_ONE", "TILDE_AS_CARET",
                          "RANGE_MATCHES_PRERELEASE", "UPPER_BOUND_INCLUSIVE", "NO_BACKTRACK", "IGNORE_CHOSEN_CONSTRAINT", "OLDEST_FIRST" };
        System.out.println("\nplanted bugs:"); int caught = 0;
        for (String b : bugs) { BUG = b; Report r = check(worlds, truth, null); if (!r.pass()) caught++; System.out.printf("  %-27s %s%n", b, r); }
        BUG = ""; System.out.printf("%d/%d planted bugs caught%n", caught, bugs.length);
    }
}
```

Real output (JDK 21):

```text
Demo: app needs db ^1.0.0 and web ^2.0.0
  choose db 1.4.0 (needs log ~1.2.3)
    choose log 1.2.9
      try web 2.1.0: needs log ^1.3.0 but log 1.2.9 is chosen
      try web 2.0.0: needs log ^1.3.0 but log 1.2.9 is chosen
      no version of web fits [^2.0.0]
    undo log 1.2.9
    choose log 1.2.3
      try web 2.1.0: needs log ^1.3.0 but log 1.2.3 is chosen
      try web 2.0.0: needs log ^1.3.0 but log 1.2.3 is chosen
      no version of web fits [^2.0.0]
    undo log 1.2.3
    no version of log fits [~1.2.3]
  undo db 1.4.0
  choose db 1.3.0 (needs log ^1.0.0)
    choose log 1.3.0
      choose web 2.1.0 (needs log ^1.3.0)
  result: {db=1.3.0, log=1.3.0, web=2.1.0} after trying 10 versions
  log versions newest first: [2.0.0, 1.10.0-beta.1, 1.3.0, 1.2.9, 1.2.3] (1.10.0-beta.1 is skipped: ^1.0.0 doesn't match pre-releases)

precedence (SemVer 2.0.0 example list, shuffled then sorted): 1.0.0-alpha < 1.0.0-alpha.1 < 1.0.0-alpha.beta < 1.0.0-beta < 1.0.0-beta.2 < 1.0.0-beta.11 < 1.0.0-rc.1 < 1.0.0 < 1.2.0 < 1.9.0 < 1.10.0 < 2.0.0; equals the spec's order: true
1.0.0+build.1 vs 1.0.0+build.2: compareTo = 0 (build metadata is ignored)
rejected '1.2': need MAJOR.MINOR.PATCH: 1.2
rejected '1.2.3.4': need MAJOR.MINOR.PATCH: 1.2.3.4
rejected '01.2.3': bad number '01' in 01.2.3
rejected '1.02.3': bad number '02' in 1.02.3
rejected '1.2.3-': bad identifier ''
rejected '1.2.3-01': leading zero in '01'
rejected '1.2.3+': bad identifier ''
rejected 'v1.2.3': bad number 'v1' in v1.2.3
rejected '1.2.3-a..b': bad identifier ''
rejected '1.2.3-a_b': bad identifier 'a_b'
rejected '-1.2.3': need MAJOR.MINOR.PATCH: -1.2.3
rejected '': need MAJOR.MINOR.PATCH: 
  ^1.2.3                 1.9.0          matches
  ^1.2.3                 2.0.0          no
  ^0.2.3                 0.2.9          matches
  ^0.2.3                 0.3.0          no
  ^0.0.3                 0.0.4          no
  ~1.2.3                 1.2.9          matches
  ~1.2.3                 1.3.0          no
  >=1.0.0 <2.0.0         2.0.0-rc.1     no
  ^1.0.0-beta.2          1.0.0-beta.11  matches
  ^1.0.0-beta.2          1.2.0-alpha    no
  *                      1.0.0-rc.1     no
  <2.0.0                 2.0.0          no
  ^1.2.3 || ~0.1.0       0.1.5          matches

mini worlds: 3,000 (5 packages, 2-5 versions each, 0-2 dependencies per version, 1-3 root requirements); brute force: 1,314 have a solution, 1,686 don't
resolver: solved 1,314, versions tried 6,772 (2.26 per world); bad parse 0, wrong order 0 pairs, wrong match 0, invalid answer 0, missed solution 0, first pick not newest 0 -> pass

planted bugs:
  STRING_COMPARE              bad parse 0, wrong order 60 pairs, wrong match 17,724, invalid answer 134, missed solution 48, first pick not newest 42 -> FAIL
  PRERELEASE_AFTER_RELEASE    bad parse 0, wrong order 76 pairs, wrong match 10,807, invalid answer 29, missed solution 39, first pick not newest 20 -> FAIL
  PRERELEASE_NUMERIC_AS_TEXT  bad parse 0, wrong order 8 pairs, wrong match 3,512, invalid answer 19, missed solution 7, first pick not newest 3 -> FAIL
  CARET_ZERO_LIKE_ONE         bad parse 0, wrong order 0 pairs, wrong match 1,883, invalid answer 27, missed solution 0, first pick not newest 0 -> FAIL
  TILDE_AS_CARET              bad parse 0, wrong order 0 pairs, wrong match 11,071, invalid answer 136, missed solution 0, first pick not newest 0 -> FAIL
  RANGE_MATCHES_PRERELEASE    bad parse 0, wrong order 0 pairs, wrong match 43,986, invalid answer 330, missed solution 0, first pick not newest 0 -> FAIL
  UPPER_BOUND_INCLUSIVE       bad parse 0, wrong order 0 pairs, wrong match 11,922, invalid answer 158, missed solution 0, first pick not newest 0 -> FAIL
  NO_BACKTRACK                bad parse 0, wrong order 0 pairs, wrong match 0, invalid answer 0, missed solution 250, first pick not newest 0 -> FAIL
  IGNORE_CHOSEN_CONSTRAINT    bad parse 0, wrong order 0 pairs, wrong match 0, invalid answer 342, missed solution 0, first pick not newest 0 -> FAIL
  OLDEST_FIRST                bad parse 0, wrong order 0 pairs, wrong match 0, invalid answer 0, missed solution 0, first pick not newest 381 -> FAIL
10/10 planted bugs caught
```

**The independent check (`xcheck.py`):**

```python
# Independent check of PkgLab's mini worlds in Python: versions become sort keys (tuples), ranges are expanded into lists of
# (op, key) tests by its own code, the resolver is its own recursive search, and a brute force (itertools.product) re-checks
# whether a solution exists. Every world's answer and "versions tried" count must equal what Java dumped.
import sys, itertools, re
def key(v):
    v = v.split('+')[0]; core, _, pre = v.partition('-'); M, m, p = map(int, core.split('.'))
    if not pre: return (M, m, p, 1, ())
    return (M, m, p, 0, tuple((0, int(x), '') if x.isdigit() else (1, 0, x) for x in pre.split('.')))
def tup(v): return v.split('+')[0].partition('-')[0]
def tests(rng):
    alts = []
    for alt in rng.split('||'):
        ts, pres = [], set()
        for t in alt.split():
            if t == '*': continue
            op = re.match(r'[\^~<>=]*', t).group(); w = t[len(op):]; M, m, p = map(int, tup(w).split('.'))
            if '-' in w.split('+')[0]: pres.add(tup(w))
            if op == '^': ts += [('>=', key(w)), ('<', key('%d.0.0' % (M + 1) if M else '0.%d.0' % (m + 1) if m else '0.0.%d' % (p + 1)))]
            elif op == '~': ts += [('>=', key(w)), ('<', key('%d.%d.0' % (M, m + 1)))]
            else: ts.append((op or '=', key(w)))
        alts.append((ts, pres))
    return alts
OPS = {'>=': lambda a, b: a >= b, '>': lambda a, b: a > b, '<=': lambda a, b: a <= b, '<': lambda a, b: a < b, '=': lambda a, b: a == b}
CACHE = {}
def sat(rng, v):
    if rng not in CACHE: CACHE[rng] = tests(rng)
    k = key(v)
    return any(all(OPS[o](k, b) for o, b in ts) and ('-' not in v.split('+')[0] or tup(v) in pres) for ts, pres in CACHE[rng])
def resolve(root, vers, deps):
    chosen, need, tried = {}, {}, [0]
    for n, r in root.items(): need.setdefault(n, []).append(r)
    def go():
        todo = sorted(n for n in need if n not in chosen)
        if not todo: return True
        n = todo[0]
        for v in sorted(vers.get(n, []), key=key, reverse=True):
            if not all(sat(r, v) for r in need[n]): continue
            tried[0] += 1; d = deps[(n, v)]
            if any(x in chosen and not sat(r, chosen[x]) for x, r in d): continue
            chosen[n] = v
            for x, r in d: need.setdefault(x, []).append(r)
            if go(): return True
            del chosen[n]
            for x, r in d:
                need[x].pop()
                if not need[x]: del need[x]
        return False
    return (dict(chosen) if go() else None), tried[0]
def exists(root, vers, deps):
    names = sorted(vers)
    for pick in itertools.product(*[[None] + vers[n] for n in names]):
        sel = {n: v for n, v in zip(names, pick) if v}
        if all(n in sel and sat(r, sel[n]) for n, r in root.items()) and all(x in sel and sat(r, sel[x]) for n, v in sel.items() for x, r in deps[(n, v)]): return True
    return False
lines = open(sys.argv[1]).read().split('\n'); worlds = []; cur = None
for l in lines:
    if l.startswith('W '): cur = dict(root={}, vers={}, deps={}); worlds.append(cur)
    elif l.startswith('R\t'): _, n, r = l.split('\t'); cur['root'][n] = r
    elif l.startswith('V\t'):
        f = l.split('\t'); cur['vers'].setdefault(f[1], []).append(f[2]); cur['deps'][(f[1], f[2])] = list(zip(f[3::2], f[4::2]))
    elif l.startswith('A\t'): _, a, t, y = l.split('\t'); cur['java'] = (a, int(t), y)
same = tried_same = brute_same = 0; NB = len(worlds)
for i, w in enumerate(worlds):
    got, tried = resolve(w['root'], w['vers'], w['deps'])
    mine = 'none' if got is None else ' '.join(f'{k}={got[k]}' for k in sorted(got))
    same += mine == w['java'][0]; tried_same += tried == w['java'][1]
    if i < NB: brute_same += ('yes' if exists(w['root'], w['vers'], w['deps']) else 'no') == w['java'][2]
print(f'worlds {len(worlds)}: answers equal {same}, versions-tried counts equal {tried_same}; Python brute force on all {NB}: existence equal {brute_same}')
print('all equal:', same == tried_same == len(worlds) and brute_same == NB)
```

```text
worlds 3000: answers equal 3000, versions-tried counts equal 3000; Python brute force on all 3000: existence equal 3000
all equal: True
```

- Python's answer equals Java's in **all 3,000** worlds, including the exact number of versions tried (so the two searches visit the same choices in the same order), and its own brute force agrees on which worlds have a solution in all 3,000. It agreed on its first run.

## 8. How the built-in pieces work inside
| Built-in | What it does inside | Cost |
|---|---|---|
| `String.split("\\.", -1)` | A one-character pattern takes `String`'s fast path (no regex engine); `-1` keeps trailing empty strings, so `1.2.` gives 3 parts (Backend Day 114) | O(length) |
| `String.compareTo` | Compares UTF-16 code units one by one, then lengths: ASCII order for SemVer identifiers | O(length) |
| `Long.compare` / `Long.parseLong` | Sign-safe comparison; parse with overflow check (the lab caps numbers at 18 digits) | O(1) / O(digits) |
| `Comparator.comparing(Ver::parse)` | Calls `parse` on **both** sides of **every** comparison | O(n log n) parses |
| `List.sort(null)` | TimSort using `compareTo` (stable, about n log n comparisons) | O(n log n) |
| `TreeMap` / `TreeSet` | Red-black tree; `new TreeSet<>(keys)` copies and sorts | O(n log n) to build |
| `Collections.reverse` | Swaps from both ends | O(n) |
| `LinkedHashMap` | Hash map plus a linked list in insertion order: dependencies print in the order they were declared | O(1) average |
| `record` with a `List` field | `equals`/`hashCode` include the list's contents | O(fields) |
| `java.math.BigInteger` (in the truth) | Arbitrary-size integers: the truth compares numbers of any length without overflow | O(digits) |

## 9. Dry run: the demo
1. **The request:** the app needs `db ^1.0.0` and `web ^2.0.0`. `db 1.4.0` needs `log ~1.2.3`; `db 1.3.0` needs `log ^1.0.0`; both versions of `web` need `log ^1.3.0`. `log` has 1.2.3, 1.2.9, 1.3.0, 1.10.0-beta.1 and 2.0.0.
2. **Decide `db` first** (alphabetical): newest is 1.4.0; it adds `log ~1.2.3`.
3. **Decide `log`** (`log` < `web`): newest under `~1.2.3` is **1.2.9** (1.3.0 is outside: `~` allows patches only).
4. **Decide `web`:** 2.1.0 needs `log ^1.3.0`, but log 1.2.9 is chosen → skip; 2.0.0, the same → skip. Dead end.
5. **Backtrack `log`:** try 1.2.3: the same dead end. No more `log` versions under `~1.2.3`.
6. **Backtrack `db`:** try **1.3.0**, which adds `log ^1.0.0`. Newest `log` under `^1.0.0`: 2.0.0 is outside (`<2.0.0`), 1.10.0-beta.1 is a pre-release (not matched), so **1.3.0**.
7. **Decide `web`:** 2.1.0 needs `log ^1.3.0`, and 1.3.0 fits → done: **db 1.3.0, log 1.3.0, web 2.1.0**, after trying 10 versions.
8. **Corners shown after the demo:** the spec's list sorts back into its own order; `1.0.0+build.1` and `+build.2` compare equal; the 12 bad strings are rejected with a reason; `^0.0.3` doesn't match `0.0.4`; `>=1.0.0 <2.0.0` doesn't match `2.0.0-rc.1`, but `^1.0.0-beta.2` matches `1.0.0-beta.11`.

## 10. Sizes and speed, measured
```java
import java.util.*;

// Times PkgLab's pieces: sorting versions (parse once vs parse inside the comparator), resolving a 300-package registry,
// (a registry with no conflicts: an earlier version with ^1 and ^2 ranges mixed ran for over a minute without finishing),
// and the worst case of plain backtracking: a conflict that has nothing to do with the packages being retried.
public class PkgTimed {
    public static void main(String[] args) {
        Random r = new Random(5); List<String> vs = new ArrayList<>();
        for (int i = 0; i < 200_000; i++) vs.add(r.nextInt(20) + "." + r.nextInt(30) + "." + r.nextInt(50) + (r.nextInt(5) == 0 ? "-rc." + r.nextInt(12) : ""));
        double tParsed = 1e18, tInside = 1e18; boolean same = true;
        for (int rep = 0; rep < 5; rep++) {
            long t0 = System.nanoTime();
            List<PkgLab.Ver> parsed = new ArrayList<>(); for (String s : vs) parsed.add(PkgLab.Ver.parse(s)); parsed.sort(null);
            long t1 = System.nanoTime();
            List<String> b = new ArrayList<>(vs); b.sort(Comparator.comparing(PkgLab.Ver::parse));
            long t2 = System.nanoTime();
            for (int i = 0; i < b.size(); i++) same &= parsed.get(i).compareTo(PkgLab.Ver.parse(b.get(i))) == 0;
            if (rep >= 1) { tParsed = Math.min(tParsed, (t1 - t0) / 1e6); tInside = Math.min(tInside, (t2 - t1) / 1e6); }
        }
        System.out.printf("sort 200,000 versions: parse once then sort %.0f ms; parse inside the comparator %.0f ms; same order: %b%n", tParsed, tInside, same);

        PkgLab.Registry g = new PkgLab.Registry(); int N = 300; Random q = new Random(6);
        for (int p = 0; p < N; p++) for (int v = 0; v < 10; v++) {
            List<String> dr = new ArrayList<>();
            for (int k = 0; k < 3 && p + 1 < N; k++) { int t = p + 1 + q.nextInt(Math.min(20, N - p - 1)); dr.add(String.format("p%03d", t)); dr.add("^1." + q.nextInt(5) + ".0"); }   // every range is ^1.k.0, so 1.4.0 fits all: no conflicts
            g.add(String.format("p%03d", p), (1 + v / 5) + "." + (v % 5) + ".0", dr.toArray(new String[0]));
        }
        double tRes = 1e18; int tried = 0, size = 0;
        for (int rep = 0; rep < 7; rep++) {
            Map<String, PkgLab.Range> root = new LinkedHashMap<>(); for (int p = 0; p < 5; p++) root.put(String.format("p%03d", p), new PkgLab.Range("*"));
            long t0 = System.nanoTime(); PkgLab.Resolver res = new PkgLab.Resolver(g, false); Map<String, PkgLab.Ver> got = res.resolve(root); long t1 = System.nanoTime();
            if (rep >= 2) tRes = Math.min(tRes, (t1 - t0) / 1e6); tried = res.tried; size = got == null ? -1 : got.size();
        }
        System.out.printf("resolve a %d-package registry (10 versions each, up to 3 dependencies, no conflicts): %d packages chosen, %d versions tried, %.1f ms%n", N, size, tried, tRes);

        for (int n = 4; n <= 10; n += 2) {
            PkgLab.Registry h = new PkgLab.Registry(); Map<String, PkgLab.Range> root = new LinkedHashMap<>();
            for (int p = 0; p < n; p++) { for (String v : new String[] { "1.0.0", "1.1.0", "1.2.0" }) h.add("p" + p, v); root.put("p" + p, new PkgLab.Range("*")); }
            h.add("x", "1.0.0", "y", "^2.0.0"); h.add("y", "1.0.0"); root.put("x", new PkgLab.Range("^1.0.0"));
            long t0 = System.nanoTime(); PkgLab.Resolver res = new PkgLab.Resolver(h, false); Map<String, PkgLab.Ver> got = res.resolve(root); long t1 = System.nanoTime();
            System.out.printf("unrelated conflict after %2d free packages: %s, %,d versions tried (3^%d = %,d combinations retried), %.1f ms%n", n, got == null ? "no solution" : "solved", res.tried, n, (long) Math.pow(3, n), (t1 - t0) / 1e6);
        }
    }
}
```

Real output (JDK 21):

```text
sort 200,000 versions: parse once then sort 119 ms; parse inside the comparator 1139 ms; same order: true
resolve a 300-package registry (10 versions each, up to 3 dependencies, no conflicts): 284 packages chosen, 284 versions tried, 13.0 ms
unrelated conflict after  4 free packages: no solution, 201 versions tried (3^4 = 81 combinations retried), 1.0 ms
unrelated conflict after  6 free packages: no solution, 1,821 versions tried (3^6 = 729 combinations retried), 3.9 ms
unrelated conflict after  8 free packages: no solution, 16,401 versions tried (3^8 = 6,561 combinations retried), 35.1 ms
unrelated conflict after 10 free packages: no solution, 147,621 versions tried (3^10 = 59,049 combinations retried), 143.4 ms
```

- **Parse once:** sorting 200,000 version strings took **102–127 ms** when each was parsed once into a `Ver`, and **1,128–1,184 ms** with `Comparator.comparing(Ver::parse)`, which parses both sides of every comparison (up to about n log₂ n ≈ 3.5 million comparisons, so about 7 million parses). Same order either way.
- **Ordinary resolution is quick:** a 300-package registry with no conflicts resolved in **12.8–13.0 ms**, trying exactly one version per package chosen (284; 16 packages are never needed). Much of that is my `next()`, which copies the needed names into a new `TreeSet` at every step (O(n log n) per decision); a priority queue of pending names would make it O(log n).
- **Plain backtracking is exponential:** with 10 free packages (3 versions each, all acceptable) decided before an **unrelated** package with no possible version, the resolver retried every one of the 3^10 = 59,049 combinations: **147,621 versions tried** (125–143 ms), and each 2 more free packages multiplied it by 9. The failure had nothing to do with those packages, but chronological backtracking can't know that.
- **What real resolvers do (from memory):** PubGrub (Dart's pub, also used by uv, a Python installer) and Cargo **learn** from a conflict: they record "x 1.0.0 needs y ^2.0.0, which doesn't exist" as a fact and jump straight back to the decision that caused it (conflict-driven clause learning, as in SAT solvers). They also decide the most constrained package first. npm avoids most conflicts differently: it allows **several versions** of one package in nested `node_modules` folders.

## 11. Extensibility: likely follow-ups
- **Explain failures:** keep, for each rejected version, which requirement rejected it, and print the chain: "web 2.x needs log ^1.3.0; db 1.4.0 needs log ~1.2.3; they don't overlap".
- **Lock files:** resolve once, save the selection; later installs read the lock and only re-resolve the packages whose requirements changed.
- **Prefer the locked version:** try the locked version first instead of the newest, so an update changes as little as possible.
- **Several versions per package (npm style):** resolve per subtree; the "one version" check becomes "one version per path", and the installed tree can hold duplicates.
- **Optional and platform-specific dependencies, peer dependencies** (a plugin that must use the host's version).
- **Yanked versions** (Cargo): never chosen for new resolutions, still allowed when already in a lock file.
- **Partial versions in ranges** (`1.x`, `1.2`, `>=1`) and hyphen ranges (`1.2.3 - 2.3.4`): desugar into comparators when parsing.
- **A better global choice:** "newest first in alphabetical order" is greedy per decision. A resolver can instead minimise "how old is the whole selection" or "how many packages changed since the lock", at more cost.

## 12. Common mistakes
- Comparing versions as strings, or splitting on `.` and comparing text.
- Forgetting that `1.0.0-rc.1 < 1.0.0`, or that `beta.11 > beta.2`.
- Letting build metadata change precedence, or rejecting build identifiers with leading zeros (they're allowed in build, not in pre-release numbers).
- `^0.2.3` treated like `^1.2.3`; `~` treated like `^`; inclusive upper bounds.
- Ranges silently matching pre-releases, so a user asking for `^1.0.0` gets `1.5.0-alpha`.
- Greedy resolution without backtracking: "no solution" when one exists.
- Checking a new version's ranges only against packages decided **later**, not those already chosen.
- Comparators that re-parse version strings on every comparison.
- No lock file, so two builds on two days install different versions.

## 13. Every-corner checklist
- [ ] Strict parse: exactly three numbers, no leading zeros, non-empty identifiers, `[0-9A-Za-z-]` only, no leading zeros in numeric pre-release identifiers.
- [ ] Precedence: numbers numerically; release > pre-release; numeric < alphanumeric; ASCII text; shorter is lower; build ignored.
- [ ] `^`: leftmost non-zero part fixed (three cases: major > 0, major 0 and minor > 0, both 0).
- [ ] `~`: `<MAJOR.(MINOR+1).0`.
- [ ] Upper bounds exclusive; `*` = any release.
- [ ] Pre-release rule: same `MAJOR.MINOR.PATCH` in a comparator of the same set.
- [ ] `||` = any set.
- [ ] Resolver: one version per package, fixed decision order, newest first, check against chosen, undo exactly what was added.
- [ ] Tests: precedence and ranges against a second implementation; resolutions against a brute force (valid, complete, newest first pick).

## 14. Interview questions with answers
1. **What does `^1.2.3` mean?** `>=1.2.3 <2.0.0`: anything compatible (no major change). For `0.x`, the minor is breaking: `^0.2.3` = `>=0.2.3 <0.3.0`.
2. **And `~1.2.3`?** `>=1.2.3 <1.3.0`: patches only.
3. **How do you compare `1.0.0-alpha.1` and `1.0.0-alpha.beta`?** Identifier by identifier: `alpha` = `alpha`; `1` is numeric and `beta` isn't, and numeric is lower, so `alpha.1` comes first.
4. **Why is dependency resolution hard?** Each choice adds requirements; with one version per package, satisfying all ranges is NP-complete in general (from memory: you can encode SAT in it), so worst cases are exponential.
5. **How does your resolver work?** Backtracking: the next needed package in a fixed order, newest version that fits all ranges and whose own ranges fit what's chosen, recurse, undo on failure.
6. **How do you test it?** Generate thousands of tiny registries, brute-force every selection, and check that answers are valid, that "no solution" is only said when none exists, and that the first pick is the newest possible.
7. **What's a lock file for?** Reproducible installs: the exact resolution is stored and reused; updates are explicit.
8. **How does npm avoid conflicts?** It can install several versions of the same package in nested folders, so two dependents with incompatible ranges each get their own copy (from memory; peer dependencies are the exception).
9. **Why don't ranges match pre-releases?** Users asking for `^1.0.0` want stable versions; pre-releases are opt-in, and only for the exact version line they named.
10. **How would you speed up a slow resolution?** Decide the most constrained package first, learn from conflicts and backjump (PubGrub), cache the registry metadata, and start from the lock file.

## 15. Scenario-based questions
1. **"CI broke overnight without a code change."** A dependency published a new version that the ranges allowed; with no lock file, CI picked it. Commit the lock file; update deliberately.
2. **"A user gets 2.0.0-beta.3 when asking for `>=1.5.0`."** The range code matches pre-releases; apply the pre-release rule.
3. **"Resolution takes 10 minutes."** Probably exponential backtracking on a conflict deep in the graph; switch to conflict learning or decide the most constrained package first, and print the conflict so the user can fix their ranges.
4. **"Two libraries need `log ^1` and `log ^2`."** With one version per package there is no solution: explain the conflict, upgrade one library, or (if the ecosystem allows) install both versions in separate scopes.
5. **"A security fix is in log 1.2.10; we're on 1.2.9."** `~1.2.9` or `^1.2.9` allow it: update the lock for that package only.
6. **"Someone published `1.2.3+build.5` after `1.2.3+build.4`."** Same precedence: registries should refuse a second publish of the same version, whatever the build label.

## 16. Quick revision
- `MAJOR.MINOR.PATCH[-pre][+build]`: numbers numerically; pre-release < release; numeric ids < text ids; shorter is lower; build ignored.
- `^` fixes the leftmost non-zero part; `~` allows patches; upper bounds exclusive; `*` = any release.
- Pre-releases match only when a comparator names one with the same `M.m.p`.
- Resolver: next needed package, newest fitting version, check against chosen, recurse, undo on failure.
- Test with a brute force; real resolvers learn from conflicts; lock files make installs repeatable.
