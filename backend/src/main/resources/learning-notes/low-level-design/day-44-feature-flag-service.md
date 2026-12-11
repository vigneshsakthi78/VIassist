# Day 44: Design a Feature Flag Service (LaunchDarkly-style evaluation: off switch, prerequisites, individual targets, ordered rules with AND-ed clauses, and a percentage rollout; stable salted SHA-1 buckets where raising 10% to 30% kept all 997 early users on; numeric version compare; missing attributes that match nothing; configs validated whole, with cycle detection, and swapped in one step; a model on 2,000 random runs; 8 mutants, one of which random runs caught only 2 times in 2,000; and real threads where a key-by-key reload showed a half-released feature to about 1 request in 5)

**Goal:** design the small library and service that decides, for each user and each flag, which variant they get ("new checkout on or off?"). Interviewers ask it as "design a feature flag system", "design A/B testing assignment", or "how do you roll a feature out to 10% of users safely?". Products such as LaunchDarkly, Unleash, Flagsmith and Split do this, as I know them. The data model is easy; the questions that sink candidates are the **exact rules**: what's checked first, how a user stays in the same bucket, why two experiments must not pick the same users, how "2.10" compares with "2.9", what a missing attribute means, and what readers see while the config is being replaced.

**Run:** `java FeatureFlagsLld.java` on JDK 21 (about 3 s, mostly random runs) and `java FlagRace.java` (about 4 s; its numbers change every run). **Practice set:** [Day 44 practice problems](day-44-practice-problems.md). Related: [Day 23 coupon engine](day-23-coupon-discount-engine.md) (rules in order), [Day 43 circuit breaker](day-43-circuit-breaker.md) (another kill switch), [Day 5 concurrency](day-05-concurrency-in-lld.md).

**How this was verified:** both programs were compiled and run with JDK 21 on 6 Dec 2026; their real output is pasted under them. `FeatureFlagsLld` was run 6 more times with identical output (md5 `e79ef140…` each time: 12/12 tests passed, all 8 mutants killed). Hashing and every test are deterministic, so every run is the same. `FlagRace` uses real threads; its ranges come from 7 runs. The evaluation order follows LaunchDarkly's documented order as I know it (off → prerequisites → individual targets → rules → default rule); I didn't run any product, so treat the comparisons as "as I know it".

**Three things learned while building it:**
- **One mutant almost never shows up in random runs.** `BucketEdge` (`bucket <= cum` instead of `<`) moves exactly one bucket out of 10,000 at each boundary. It failed only 2 of 2,000 random runs. The hand test that kills it first **searches** for users whose bucket is exactly 999 and exactly 1,000 (user-2852 and user-12409), then checks both sides of the edge.
- **An atomic swap is not enough on its own.** Swapping an immutable snapshot with an `AtomicReference` is correct only if a request takes the snapshot **once**. Code that looked it up again for the second flag saw a half-released feature in 0.189–0.249% of requests. That's rare enough to pass most tests and, in this stress test, still happened tens of thousands of times a second (61,938–77,973 requests in each 1-second run).
- **Hashing is close to, not exactly, the percentage.** A 10% rollout put 997 of 10,000 test users on, and a 30% rollout 2,934. With real traffic that's fine; in a test, assert a range, not an exact count.

---

## 1. Words you need today
> **In one line:** the vocabulary of feature flags.
>
> **Picture:** a light switch for every new feature, with a dimmer that lets 10% of the house see the light.

| Word | Meaning |
|---|---|
| Flag | a named decision in code: `if (flags.variant("new-checkout", user) == "on")` |
| Variant | one possible answer of a flag: "on"/"off", or "blue"/"green" for an experiment |
| Off variant | what the flag serves when it's switched off (the kill switch) |
| Targeting | serving a variant to particular users (individual targets) or groups (rules) |
| Rule | a list of clauses that must all match, and what to serve when they do |
| Clause | one test on a user attribute: `country IN [IN, LK]`, `app VERSION_GTE 2.10.0` |
| Fallthrough (default rule) | what to serve when no target or rule matched |
| Rollout | serving variants by percentage, e.g. 10% "on", 90% "off" |
| Bucket | a number 0–9,999 computed from the user's key and the flag's salt; it decides the rollout |
| Salt | a per-flag string mixed into the hash, so different flags pick different users |
| Prerequisite | another flag that must serve a given variant before this flag is evaluated |
| Snapshot | an immutable copy of all flags at one version |
| Evaluation reason | why the user got that variant (OFF, TARGET, RULE 2, FALLTHROUGH, ...): essential for support |

## 2. Requirements
> **In one line:** what the interviewer usually expects, and what to leave out.
>
> **Picture:** the release manager's rule card.

**Functional:**
- `eval(flagKey, user, default)` returns a variant and a reason. Order: unknown flag → the caller's default; flag off → off variant; any prerequisite not serving its required variant → off variant; an individual target → that variant; the first rule whose clauses all match → its serve; otherwise the fallthrough.
- Serves are weights per variant summing to 10,000 (so 0.01% steps); a fixed variant is 10,000 on one.
- The same user gets the same answer for the same config, on every server, without storing anything per user.
- Raising a rollout percentage never turns anyone off who was already on.
- Different flags pick independent sets of users.
- Clauses: IN, NOT_IN, STARTS_WITH, VERSION_GTE (numeric, part by part). A missing attribute matches no clause.
- `load(version, flags)`: validate the whole config; reject it whole on any error (unknown variant, weights not 10,000, bad version string, unknown prerequisite, a prerequisite cycle, duplicate key); ignore an older version; otherwise swap it in at once.

**Non-functional:** evaluation is in-process and fast (no network call per flag, millions a second); the answers are the same on every run and every server; safe while the config changes under threads (§10).

**Out of scope (say so):** the admin UI and audit log, the streaming connection from the flag server to the SDKs (§11), analytics of experiment results, and per-user stickiness storage.

## 3. Entities and responsibilities
> **In one line:** immutable records for the config, one store that validates and swaps, and an evaluator.
>
> **Picture:** a printed rule book (the snapshot), a librarian who checks every page before replacing the book on the shelf (load), and a clerk who reads one book from cover to cover for each question (eval).

| Class | Owns | Doesn't own |
|---|---|---|
| `Flag` (record) | key, on, variants, off variant, prerequisites, targets, rules, fallthrough weights, salt | validation |
| `Rule`, `Clause`, `Prereq`, `User` (records) | their fields | behaviour |
| `Snapshot` (record) | a version number and an unmodifiable map of flags | anything mutable |
| `Store` | the `AtomicReference<Snapshot>`; `load` (validate, then swap); `eval`, `bucket`, `pick`, `matches` | fetching configs over the network, storing per-user state |
| `Model` (tests only) | the same rules written differently: Kahn's algorithm for cycles, `BigInteger` buckets, weights subtracted instead of summed | anything in production |

## 4. Class diagram and the data flow
> **In one line:** load checks everything and swaps one reference; eval reads that reference once and walks a fixed order.
>
> **Picture:** a checklist that is read top to bottom, stopping at the first line that answers.

```text
Store ──owns──► AtomicReference<Snapshot(version, Map<key, Flag>)>
Flag(key, on, variants, offVariant, prereqs[], targets{user→variant}, rules[], fallthrough weights[], salt)
Rule(clauses[], weights[])      Clause(attr, op IN|NOT_IN|STARTS_WITH|VERSION_GTE, values[])

load(version, flags):  version ≤ current → "ignored: stale"
                       per flag: duplicate? variants? off variant? targets? versions? weights = 10,000?
                       all flags: prerequisites known? their variants known?
                       cycle check (depth-first search)   → any error: "rejected: ..." (old snapshot keeps serving)
                       ref.set(new Snapshot)               → "loaded vN"
eval(key, user, dflt): s = ref.get()  ← once
   no flag → dflt (FLAG_NOT_FOUND) → off → offVariant (OFF)
   → each prereq: evalIn(s, prereq) ≠ required → offVariant (PREREQUISITE_FAILED x)
   → targets[user] → (TARGET) → first rule with all clauses true → pick(weights) (RULE i)
   → pick(fallthrough) (FALLTHROUGH)
pick(weights): b = SHA-1(salt + "." + userKey) first 4 bytes mod 10,000; first variant whose running total > b
```

## 5. APIs
> **In one line:** one call to ask, one call to replace the rules.
>
> **Picture:** ask the clerk; hand the librarian a new book.

```java
Result eval(String flagKey, User user, String dflt)   // "on (RULE 0)", "off (OFF)", "dflt (FLAG_NOT_FOUND)", "off (PREREQUISITE_FAILED payments-v2)"
String load(long version, List<Flag> flags)           // "loaded v3 (2 flags)" / "rejected: cycle through a,b" / "ignored: stale version 2 (have 3)"
int    bucket(Flag f, String userKey)                 // 0..9,999, for support and tests
long   version()
```

**Why does `eval` take a default?** The code that asks must work when the flag doesn't exist yet (deployed before the flag was created) or was deleted; the caller knows the safe answer. **Why return a reason?** "Why does this customer see the old checkout?" is the most common support question about flags; the reason answers it without a debugger.

## 6. The key design decisions
> **In one line:** a fixed evaluation order, a stable salted bucket, numbers compared as numbers, and a config that is checked whole and swapped whole.
>
> **Picture:** a bouncer with a list: first "is the club open?", then "is the DJ here?", then the guest list, then the dress code, then a coin toss that always lands the same way for the same person.

1. **The order is part of the contract.** Off beats everything (a kill switch must work even for targeted users); prerequisites come next; individual targets beat rules (a VIP stays on the old checkout even if they live in India, test 2); rules are tried in order and the first match wins (test 3). The `RulesBeforeTargets` and `LastRuleWins` mutants each fail their test and the random runs.
2. **Prerequisites chain flags.** `new-checkout` needs `payments-v2` serving "on". When `payments-v2` is turned off, `new-checkout` serves its off variant to everyone, even targeted QA users (test 7, and the demo's "kill switch" step). The `NoPrereqs` mutant skips the check.
3. **Stable, salted buckets.** The bucket is a hash of `salt + "." + userKey`, so the same user gets the same bucket on every server and every day, with nothing stored. The salt (the flag key by default) makes each flag pick its own users: two 50% experiments overlapped in 2,457 of 10,000 users, close to the 2,500 that independence predicts (test 10). Without the salt (`Unsalted`) both experiments pick exactly the same users, so every result of experiment A is mixed up with B. As I know it, LaunchDarkly hashes `flagKey.salt.userKey` with SHA-1 the same way.
4. **Raising a percentage keeps earlier users.** Variants own fixed ranges of buckets in variant order: with weights `on 1,000 / off 9,000`, "on" is buckets 0–999. Raising it to 3,000 makes "on" 0–2,999, which contains the old range, so all 997 early users stayed on (test 9). This only holds if the "on" range grows from a fixed end; reordering the variants of a live flag, or growing a middle variant of three, moves users (that follows from the code; not run).
5. **Boundaries are exact.** 10% means buckets 0–999, so the test is `bucket < running total`. Bucket 999 is off and 1,000 is on with `off 1,000 / on 9,000` (test 8). `BucketEdge` uses `≤`: one user in 10,000 at each edge gets the wrong variant, which random runs caught only twice in 2,000.
6. **Versions compare as numbers.** "2.10.0" is newer than "2.9.9", but as text "2.1…" sorts before "2.9…". The clause splits on dots and compares part by part, padding with zeros, so "2.10" equals "2.10.0" (test 6). A malformed attribute ("2.x") matches nothing; a malformed version in the config is rejected at load. `StringVersions` compares text.
7. **A missing attribute matches nothing, not even NOT_IN.** A user without a country isn't "not in the US"; we simply don't know, so rules about country don't apply to them (test 5). That's the rule as I know it from LaunchDarkly too. `MissingNotIn` makes NOT_IN match missing attributes, which would, for example, send every logged-out visitor down the "outside the US" path.
8. **Validate the whole config, then swap it in one step.** A config is checked completely before anyone sees it; any error rejects all of it and the old snapshot keeps serving (test 11). Prerequisite cycles (`a` needs `b`, `b` needs `a`) are found with a depth-first search; without that check (`NoCycleCheck`) the config loads, and evaluating either flag recursed until it threw `StackOverflowError` (checked in a separate run on a copy of the program). Older versions are ignored, so a delayed message can't roll the config back. The swap is one `AtomicReference.set`, and `eval` reads the reference once (§10).

## 7. The full program
> **In one line:** the whole design, a demo, 12 tests, 8 mutants and the random-run counts in one file.
>
> **Picture:** the working switchboard with its test bench.

```java
import java.math.BigInteger; import java.nio.charset.StandardCharsets; import java.security.MessageDigest;
import java.util.*; import java.util.concurrent.atomic.AtomicReference; import java.util.function.Supplier;
public class FeatureFlagsLld {                                                  // a feature flag service (LaunchDarkly-style evaluation order), in memory
    enum Op { IN, NOT_IN, STARTS_WITH, VERSION_GTE }
    record Clause(String attr, Op op, List<String> values) {}
    record Rule(List<Clause> clauses, int[] weights) {}                         // weights line up with the flag's variants and sum to 10,000
    record Prereq(String flag, String variant) {}
    record Flag(String key, boolean on, List<String> variants, String offVariant, List<Prereq> prereqs, Map<String, String> targets, List<Rule> rules, int[] fallthrough, String salt) {}
    record User(String key, Map<String, String> attrs) {}
    record Result(String variant, String reason) { public String toString() { return variant + " (" + reason + ")"; } }
    record Snapshot(long version, Map<String, Flag> flags) {}
    interface Factory { Store make(); }

    static class Store {
        final AtomicReference<Snapshot> ref = new AtomicReference<>(new Snapshot(0, Map.of()));

        // ---- hooks: one rule each (the tests' mutants override them) ----
        boolean versionGte(int[] a, int[] b) { for (int i = 0; i < Math.max(a.length, b.length); i++) { int x = i < a.length ? a[i] : 0, y = i < b.length ? b[i] : 0; if (x != y) return x > y; } return true; }   // number by number
        boolean missingMatches(Op op) { return false; }                         // a missing attribute matches no clause, not even NOT_IN
        String hashInput(Flag f, String userKey) { return f.salt() + "." + userKey; }   // salted per flag: experiments are independent
        boolean targetsFirst() { return true; }                                  // individual targets beat rules
        boolean checksPrereqs() { return true; }
        boolean firstRuleWins() { return true; }
        boolean inBucket(int bucket, int cum) { return bucket < cum; }            // buckets 0..9,999; 10% = buckets 0..999
        boolean checksCycles() { return true; }

        String load(long version, List<Flag> flags) {                           // validate everything, then swap in one step
            Snapshot cur = ref.get();
            if (version <= cur.version()) return "ignored: stale version " + version + " (have " + cur.version() + ")";
            Map<String, Flag> m = new LinkedHashMap<>();
            for (Flag f : flags) {
                if (m.put(f.key(), f) != null) return "rejected: duplicate flag " + f.key();
                if (f.variants().isEmpty() || new HashSet<>(f.variants()).size() != f.variants().size()) return "rejected: bad variants in " + f.key();
                if (!f.variants().contains(f.offVariant())) return "rejected: unknown variant " + f.offVariant() + " in " + f.key();
                for (String v : new TreeMap<>(f.targets()).values()) if (!f.variants().contains(v)) return "rejected: unknown variant " + v + " in " + f.key();
                for (Rule r : f.rules()) {
                    for (Clause c : r.clauses()) if (c.op() == Op.VERSION_GTE) for (String v : c.values()) if (parse(v) == null) return "rejected: bad version " + v + " in " + f.key();
                    String w = checkWeights(f, r.weights()); if (w != null) return w;
                }
                String w = checkWeights(f, f.fallthrough()); if (w != null) return w;
            }
            for (Flag f : flags) for (Prereq p : f.prereqs()) {
                Flag q = m.get(p.flag()); if (q == null) return "rejected: " + f.key() + " needs unknown flag " + p.flag();
                if (!q.variants().contains(p.variant())) return "rejected: unknown variant " + p.variant() + " of " + p.flag() + " in " + f.key();
            }
            if (checksCycles()) { List<String> bad = reachesCycle(m); if (!bad.isEmpty()) return "rejected: cycle through " + String.join(",", bad); }
            ref.set(new Snapshot(version, Collections.unmodifiableMap(m)));      // readers see the old snapshot or the new one, never a mix
            return "loaded v" + version + " (" + m.size() + " flags)";
        }
        static String checkWeights(Flag f, int[] w) {
            if (w.length != f.variants().size()) return "rejected: weights in " + f.key() + " must match its variants";
            int s = 0; for (int x : w) { if (x < 0) return "rejected: negative weight in " + f.key(); s += x; }
            return s == 10_000 ? null : "rejected: weights in " + f.key() + " sum to " + s + ", not 10000";
        }
        static List<String> reachesCycle(Map<String, Flag> m) {                  // depth-first search with three colours
            Map<String, Integer> colour = new HashMap<>(); Map<String, Boolean> bad = new HashMap<>();
            for (String k : m.keySet()) dfs(k, m, colour, bad);
            List<String> out = new ArrayList<>(); for (String k : m.keySet()) if (bad.get(k)) out.add(k); Collections.sort(out); return out;
        }
        static boolean dfs(String k, Map<String, Flag> m, Map<String, Integer> colour, Map<String, Boolean> bad) {
            Integer c = colour.get(k); if (c != null) return c == 1 || bad.get(k);  // grey = on the current path = a cycle
            colour.put(k, 1); boolean b = false;
            for (Prereq p : m.get(k).prereqs()) b |= dfs(p.flag(), m, colour, bad);
            colour.put(k, 2); bad.put(k, b); return b;
        }
        static int[] parse(String v) {
            String[] p = v.split("\\.", -1); int[] r = new int[p.length];
            for (int i = 0; i < p.length; i++) { if (p[i].isEmpty() || p[i].length() > 6 || !p[i].chars().allMatch(Character::isDigit)) return null; r[i] = Integer.parseInt(p[i]); }
            return r;
        }
        int bucket(Flag f, String userKey) {
            try { byte[] d = MessageDigest.getInstance("SHA-1").digest(hashInput(f, userKey).getBytes(StandardCharsets.UTF_8));
                  long x = ((d[0] & 0xffL) << 24) | ((d[1] & 0xffL) << 16) | ((d[2] & 0xffL) << 8) | (d[3] & 0xffL); return (int) (x % 10_000); }
            catch (Exception e) { throw new IllegalStateException(e); }
        }
        String pick(Flag f, int[] w, String userKey) {
            int b = bucket(f, userKey), cum = 0;
            for (int i = 0; i < w.length; i++) { cum += w[i]; if (w[i] > 0 && inBucket(b, cum)) return f.variants().get(i); }
            for (int i = w.length - 1; i >= 0; i--) if (w[i] > 0) return f.variants().get(i);   // only reachable through a mutant's boundary
            throw new IllegalStateException("no weight");
        }
        boolean matches(Clause c, User u) {
            String a = u.attrs().get(c.attr());
            if (a == null) return missingMatches(c.op()) && c.op() == Op.NOT_IN;
            return switch (c.op()) {
                case IN -> c.values().contains(a);
                case NOT_IN -> !c.values().contains(a);
                case STARTS_WITH -> c.values().stream().anyMatch(a::startsWith);
                case VERSION_GTE -> { int[] x = parse(a); yield x != null && c.values().stream().anyMatch(v -> versionGte(x, parse(v))); }
            };
        }
        Result eval(String key, User u, String dflt) { return evalIn(ref.get(), key, u, dflt); }   // one snapshot for the whole evaluation
        Result evalIn(Snapshot s, String key, User u, String dflt) {
            Flag f = s.flags().get(key);
            if (f == null) return new Result(dflt, "FLAG_NOT_FOUND");
            if (!f.on()) return new Result(f.offVariant(), "OFF");
            if (checksPrereqs()) for (Prereq p : f.prereqs()) if (!evalIn(s, p.flag(), u, null).variant().equals(p.variant())) return new Result(f.offVariant(), "PREREQUISITE_FAILED " + p.flag());
            String t = f.targets().get(u.key());
            if (t != null && targetsFirst()) return new Result(t, "TARGET");
            Result hit = null;
            for (int i = 0; i < f.rules().size(); i++) {
                Rule r = f.rules().get(i);
                if (r.clauses().stream().allMatch(c -> matches(c, u))) { hit = new Result(pick(f, r.weights(), u.key()), "RULE " + i); if (firstRuleWins()) break; }
            }
            if (hit != null) return hit;
            if (t != null) return new Result(t, "TARGET");
            return new Result(pick(f, f.fallthrough(), u.key()), "FALLTHROUGH");
        }
        long version() { return ref.get().version(); }
    }

    // ---- mutants: each breaks one rule ----
    static class StringVersions extends Store { boolean versionGte(int[] a, int[] b) { return Arrays.toString(a).compareTo(Arrays.toString(b)) >= 0; } }   // "2.10" < "2.9" as text
    static class MissingNotIn extends Store { boolean missingMatches(Op op) { return true; } }
    static class Unsalted extends Store { String hashInput(Flag f, String userKey) { return userKey; } }
    static class RulesBeforeTargets extends Store { boolean targetsFirst() { return false; } }
    static class NoPrereqs extends Store { boolean checksPrereqs() { return false; } }
    static class LastRuleWins extends Store { boolean firstRuleWins() { return false; } }
    static class BucketEdge extends Store { boolean inBucket(int b, int cum) { return b <= cum; } }
    static class NoCycleCheck extends Store { boolean checksCycles() { return false; } }

    // ---- the model: written differently (Kahn's algorithm for cycles, BigInteger buckets, weights subtracted) ----
    static final class Model {
        long version = 0; Map<String, Flag> flags = Map.of();
        String load(long v, List<Flag> fs) {
            if (v <= version) return "ignored: stale version " + v + " (have " + version + ")";
            Map<String, Flag> m = new HashMap<>(); List<String> order = new ArrayList<>();
            for (Flag f : fs) {
                if (m.containsKey(f.key())) return "rejected: duplicate flag " + f.key();
                m.put(f.key(), f); order.add(f.key());
                if (f.variants().size() == 0 || f.variants().stream().distinct().count() < f.variants().size()) return "rejected: bad variants in " + f.key();
                if (f.variants().indexOf(f.offVariant()) < 0) return "rejected: unknown variant " + f.offVariant() + " in " + f.key();
                List<String> tk = new ArrayList<>(f.targets().keySet()); Collections.sort(tk);
                for (String k : tk) if (f.variants().indexOf(f.targets().get(k)) < 0) return "rejected: unknown variant " + f.targets().get(k) + " in " + f.key();
                for (Rule r : f.rules()) {
                    for (Clause c : r.clauses()) if (c.op() == Op.VERSION_GTE) for (String x : c.values()) if (!x.matches("\\d{1,6}(\\.\\d{1,6})*")) return "rejected: bad version " + x + " in " + f.key();
                    String e = weights(f, r.weights()); if (e != null) return e;
                }
                String e = weights(f, f.fallthrough()); if (e != null) return e;
            }
            for (Flag f : fs) for (Prereq p : f.prereqs()) {
                if (!m.containsKey(p.flag())) return "rejected: " + f.key() + " needs unknown flag " + p.flag();
                if (!m.get(p.flag()).variants().contains(p.variant())) return "rejected: unknown variant " + p.variant() + " of " + p.flag() + " in " + f.key();
            }
            Set<String> left = new TreeSet<>(order); boolean moved = true;   // peel off flags whose prerequisites are all peeled
            while (moved) { moved = false; for (Iterator<String> it = left.iterator(); it.hasNext(); ) { String k = it.next(); if (m.get(k).prereqs().stream().noneMatch(p -> left.contains(p.flag()))) { it.remove(); moved = true; } } }
            if (!left.isEmpty()) return "rejected: cycle through " + String.join(",", left);
            version = v; flags = m; return "loaded v" + v + " (" + m.size() + " flags)";
        }
        static String weights(Flag f, int[] w) {
            if (w.length != f.variants().size()) return "rejected: weights in " + f.key() + " must match its variants";
            for (int x : w) if (x < 0) return "rejected: negative weight in " + f.key();
            int s = Arrays.stream(w).sum(); return s != 10_000 ? "rejected: weights in " + f.key() + " sum to " + s + ", not 10000" : null;
        }
        static int bucket(Flag f, String user) {
            try { byte[] d = MessageDigest.getInstance("SHA-1").digest((f.salt() + "." + user).getBytes(StandardCharsets.UTF_8));
                  return new BigInteger(1, Arrays.copyOf(d, 4)).mod(BigInteger.valueOf(10_000)).intValue(); }
            catch (Exception e) { throw new IllegalStateException(e); }
        }
        static String pick(Flag f, int[] w, String user) { int b = bucket(f, user); for (int i = 0; ; i++) { b -= w[i]; if (b < 0) return f.variants().get(i); } }
        static int cmp(String a, String b) {
            String[] x = a.split("\\."), y = b.split("\\.");
            for (int i = 0; i < Math.max(x.length, y.length); i++) { int p = i < x.length ? Integer.parseInt(x[i]) : 0, q = i < y.length ? Integer.parseInt(y[i]) : 0; if (p != q) return Integer.compare(p, q); }
            return 0;
        }
        static boolean clause(Clause c, User u) {
            if (!u.attrs().containsKey(c.attr())) return false;
            String a = u.attrs().get(c.attr());
            if (c.op() == Op.IN) return c.values().contains(a);
            if (c.op() == Op.NOT_IN) return !c.values().contains(a);
            if (c.op() == Op.STARTS_WITH) { for (String v : c.values()) if (a.startsWith(v)) return true; return false; }
            if (!a.matches("\\d{1,6}(\\.\\d{1,6})*")) return false;
            for (String v : c.values()) if (cmp(a, v) >= 0) return true; return false;
        }
        Result eval(String key, User u, String dflt) {
            Flag f = flags.get(key); if (f == null) return new Result(dflt, "FLAG_NOT_FOUND");
            if (!f.on()) return new Result(f.offVariant(), "OFF");
            for (Prereq p : f.prereqs()) { Result r = eval(p.flag(), u, null); if (!r.variant().equals(p.variant())) return new Result(f.offVariant(), "PREREQUISITE_FAILED " + p.flag()); }
            if (f.targets().containsKey(u.key())) return new Result(f.targets().get(u.key()), "TARGET");
            int i = 0; for (Rule r : f.rules()) { boolean all = true; for (Clause c : r.clauses()) all &= clause(c, u); if (all) return new Result(pick(f, r.weights(), u.key()), "RULE " + i); i++; }
            return new Result(pick(f, f.fallthrough(), u.key()), "FALLTHROUGH");
        }
    }

    // ---- helpers to build flags ----
    static Flag flag(String key, boolean on, String vars, String off, int[] fall) { return new Flag(key, on, List.of(vars.split(",")), off, List.of(), Map.of(), List.of(), fall, key); }
    static Flag with(Flag f, List<Prereq> p, Map<String, String> t, List<Rule> r) { return new Flag(f.key(), f.on(), f.variants(), f.offVariant(), p, t, r, f.fallthrough(), f.salt()); }
    static Flag onOff(Flag f, boolean on) { return new Flag(f.key(), on, f.variants(), f.offVariant(), f.prereqs(), f.targets(), f.rules(), f.fallthrough(), f.salt()); }
    static Flag fall(Flag f, int[] w) { return new Flag(f.key(), f.on(), f.variants(), f.offVariant(), f.prereqs(), f.targets(), f.rules(), w, f.salt()); }
    static Clause cl(String attr, Op op, String vals) { return new Clause(attr, op, List.of(vals.split(","))); }
    static Rule rule(int[] w, Clause... cs) { return new Rule(List.of(cs), w); }
    static User user(String key, String... kv) { Map<String, String> m = new HashMap<>(); for (int i = 0; i < kv.length; i += 2) m.put(kv[i], kv[i + 1]); return new User(key, m); }
    static int[] w(int... x) { return x; }
    static String err(Supplier<String> s) { try { return s.get(); } catch (Throwable e) { return "ERR " + e.getClass().getSimpleName(); } }
    static String userWithBucket(Store s, Flag f, int b) { for (int i = 0; ; i++) if (s.bucket(f, "user-" + i) == b) return "user-" + i; }

    static boolean randomRun(Factory fac, long seed) {
        Random r = new Random(seed); Store s = fac.make(); Model m = new Model(); long v = 0;
        String[] pool = {"off", "on", "blue", "green"}; String[] countries = {"IN", "LK", "US", "SG"}; String[] versions = {"2.9.0", "2.10.0", "2.10", "3", "2.9.10"};
        for (int op = 0; op < 30 + r.nextInt(40); op++) {
            if (op == 0 || r.nextInt(6) == 0) {
                int n = 1 + r.nextInt(4); List<Flag> fs = new ArrayList<>();
                for (int i = 0; i < n; i++) {
                    List<String> vs = new ArrayList<>(List.of(pool)); Collections.shuffle(vs, r); vs = vs.subList(0, 2 + r.nextInt(2));
                    int[] fw = randW(r, vs.size()); List<Prereq> pr = new ArrayList<>(); Map<String, String> tg = new HashMap<>(); List<Rule> rl = new ArrayList<>();
                    if (r.nextInt(3) == 0) { int to = r.nextInt(n + (r.nextInt(10) == 0 ? 1 : 0)); if (to != i || r.nextInt(4) == 0) pr.add(new Prereq("f" + to, pool[r.nextInt(2)])); }   // sometimes a cycle or an unknown flag
                    for (int u = 0; u < 3; u++) if (r.nextInt(4) == 0) tg.put("u" + r.nextInt(8), r.nextInt(20) == 0 ? "purple" : vs.get(r.nextInt(vs.size())));
                    for (int k = r.nextInt(3); k > 0; k--) {
                        List<Clause> cs = new ArrayList<>();
                        for (int c = 1 + r.nextInt(2); c > 0; c--) switch (r.nextInt(4)) {
                            case 0 -> cs.add(cl("country", Op.IN, countries[r.nextInt(4)] + "," + countries[r.nextInt(4)]));
                            case 1 -> cs.add(cl("country", Op.NOT_IN, countries[r.nextInt(4)]));
                            case 2 -> cs.add(cl("plan", Op.STARTS_WITH, r.nextBoolean() ? "pro" : "free,team"));
                            default -> cs.add(cl("app", Op.VERSION_GTE, r.nextInt(15) == 0 ? "2.x" : versions[r.nextInt(versions.length)]));
                        }
                        rl.add(new Rule(cs, r.nextInt(12) == 0 ? new int[vs.size()] : randW(r, vs.size())));   // now and then all zeros: sums to 0
                    }
                    fs.add(new Flag("f" + i, r.nextInt(5) > 0, vs, r.nextInt(25) == 0 ? "purple" : vs.get(0), pr, tg, rl, fw, "f" + i + (r.nextBoolean() ? "" : "-salt")));
                }
                if (r.nextInt(25) == 0 && n > 1) fs.add(fs.get(0));
                long nv = r.nextInt(8) == 0 ? Math.max(0, v - r.nextInt(2)) : v + 1 + r.nextInt(2);
                String a = err(() -> s.load(nv, fs)), b = err(() -> m.load(nv, fs)); if (!a.equals(b)) return false; if (a.startsWith("loaded")) v = nv;
            } else {
                String[] kv = new String[0]; List<String> l = new ArrayList<>(List.of("u" + r.nextInt(12)));
                if (r.nextInt(4) > 0) { l.add("country"); l.add(countries[r.nextInt(4)]); }
                if (r.nextInt(3) > 0) { l.add("plan"); l.add(new String[]{"pro-annual", "free", "team", "pr"}[r.nextInt(4)]); }
                if (r.nextInt(3) > 0) { l.add("app"); l.add(new String[]{"2.9.3", "2.10.0", "2.10", "2.9", "3.0.1", "2.x", ""}[r.nextInt(7)]); }
                User u = user(l.get(0), l.subList(1, l.size()).toArray(kv)); String key = "f" + r.nextInt(5);
                String a = err(() -> s.eval(key, u, "dflt").toString()), b = err(() -> m.eval(key, u, "dflt").toString()); if (!a.equals(b)) return false;
            }
            if (s.version() != m.version) return false;
        }
        return true;
    }
    static int[] randW(Random r, int n) {
        int[] w = new int[n]; int left = 10_000;
        for (int i = 0; i < n - 1; i++) { w[i] = r.nextInt(4) == 0 ? 0 : r.nextInt(4) == 0 ? left : r.nextInt(left + 1); left -= w[i]; }
        w[n - 1] = left; if (r.nextInt(30) == 0) w[0] += 1;                    // now and then a sum of 10,001
        return w;
    }

    static int passed = 0, failed = 0; static boolean quiet = false;
    static void check(String name, boolean ok) { if (ok) passed++; else failed++; if (!quiet) System.out.println("  " + (ok ? "PASS " : "FAIL ") + name); }
    static boolean suite(Factory fac, boolean loud) {
        quiet = !loud; int f0 = failed;
        Flag base = flag("checkout", true, "off,on", "off", w(10_000, 0));
        { Store s = fac.make(); s.load(1, List.of(onOff(base, false))); Result a = s.eval("checkout", user("u1"), "off"), b = s.eval("nope", user("u1"), "fallback");
          check("a flag that is off serves its off variant; an unknown flag serves the caller's default", a.toString().equals("off (OFF)") && b.toString().equals("fallback (FLAG_NOT_FOUND)")); }
        { Store s = fac.make(); s.load(1, List.of(with(base, List.of(), Map.of("qa-asha", "on", "vip-ravi", "off"), List.of(rule(w(0, 10_000), cl("country", Op.IN, "IN"))))));
          Result a = s.eval("checkout", user("vip-ravi", "country", "IN"), "x"), b = s.eval("checkout", user("qa-asha"), "x"), c = s.eval("checkout", user("u9", "country", "IN"), "x");
          check("an individual target beats a matching rule (vip-ravi in India still gets off); rules apply to everyone else", a.toString().equals("off (TARGET)") && b.toString().equals("on (TARGET)") && c.toString().equals("on (RULE 0)")); }
        { Store s = fac.make(); s.load(1, List.of(with(base, List.of(), Map.of(), List.of(rule(w(10_000, 0), cl("country", Op.IN, "IN")), rule(w(0, 10_000), cl("plan", Op.STARTS_WITH, "pro"))))));
          check("rules are tried in order and the first match wins: an Indian pro user hits rule 0", s.eval("checkout", user("u1", "country", "IN", "plan", "pro-annual"), "x").toString().equals("off (RULE 0)")
              && s.eval("checkout", user("u1", "country", "US", "plan", "pro-annual"), "x").toString().equals("on (RULE 1)")); }
        { Store s = fac.make(); s.load(1, List.of(with(base, List.of(), Map.of(), List.of(rule(w(0, 10_000), cl("country", Op.IN, "IN,LK"), cl("plan", Op.STARTS_WITH, "pro,team"))))));
          check("clauses in a rule must all match (AND); values in one clause are alternatives (OR)", s.eval("checkout", user("a", "country", "LK", "plan", "team-5"), "x").variant().equals("on")
              && s.eval("checkout", user("b", "country", "LK", "plan", "free"), "x").variant().equals("off") && s.eval("checkout", user("c", "country", "US", "plan", "pro"), "x").variant().equals("off")); }
        { Store s = fac.make(); s.load(1, List.of(with(base, List.of(), Map.of(), List.of(rule(w(0, 10_000), cl("country", Op.NOT_IN, "US"))))));
          check("a missing attribute matches no clause, not even NOT_IN: a user with no country isn't treated as 'not in the US'",
              s.eval("checkout", user("u1"), "x").toString().equals("off (FALLTHROUGH)") && s.eval("checkout", user("u2", "country", "IN"), "x").toString().equals("on (RULE 0)")); }
        { Store s = fac.make(); s.load(1, List.of(with(base, List.of(), Map.of(), List.of(rule(w(0, 10_000), cl("app", Op.VERSION_GTE, "2.10.0"))))));
          String[] apps = {"2.10.0", "2.10", "2.11.1", "2.9.9", "10.0", "2.x"}; StringBuilder got = new StringBuilder();
          for (String ap : apps) got.append(s.eval("checkout", user("u", "app", ap), "x").variant().equals("on") ? 'Y' : 'n');
          check("versions compare number by number: 2.10.0, 2.10 and 2.11.1 and 10.0 are at least 2.10.0; 2.9.9 isn't; '2.x' matches nothing (got " + got + ")", got.toString().equals("YYYnYn")); }
        { Store s = fac.make(); Flag pay = flag("payments-v2", true, "off,on", "off", w(0, 10_000));
          s.load(1, List.of(onOff(pay, false), with(fall(base, w(0, 10_000)), List.of(new Prereq("payments-v2", "on")), Map.of("qa-asha", "on"), List.of())));
          Result a = s.eval("checkout", user("qa-asha"), "x"); s.load(2, List.of(pay, with(fall(base, w(0, 10_000)), List.of(new Prereq("payments-v2", "on")), Map.of(), List.of()))); Result b = s.eval("checkout", user("u7"), "x");
          check("a prerequisite that isn't serving 'on' turns the flag off, even for targeted users; once it is on, evaluation continues",
              a.toString().equals("off (PREREQUISITE_FAILED payments-v2)") && b.toString().equals("on (FALLTHROUGH)")); }
        { Store s = fac.make(); Flag f = fall(base, w(1_000, 9_000)); Store ref = new Store(); String at999 = userWithBucket(ref, f, 999), at1000 = userWithBucket(ref, f, 1_000);
          s.load(1, List.of(f)); Result a = s.eval("checkout", user(at999), "x"), b = s.eval("checkout", user(at1000), "x");
          check("bucket edges: with weights off 1,000 / on 9,000, bucket 999 (" + at999 + ") is off and bucket 1,000 (" + at1000 + ") is on", a.variant().equals("off") && b.variant().equals("on")); }
        { Store s = fac.make(); Flag f10 = fall(flag("checkout", true, "on,off", "off", w(1_000, 9_000)), w(1_000, 9_000)), f30 = fall(f10, w(3_000, 7_000)); s.load(1, List.of(f10));
          Set<String> on10 = new HashSet<>(); for (int i = 0; i < 10_000; i++) if (s.eval("checkout", user("user-" + i), "x").variant().equals("on")) on10.add("user-" + i);
          s.load(2, List.of(f30)); int on30 = 0, kept = 0; for (int i = 0; i < 10_000; i++) if (s.eval("checkout", user("user-" + i), "x").variant().equals("on")) { on30++; if (on10.contains("user-" + i)) kept++; }
          if (loud) System.out.println("        (10% rollout: " + on10.size() + " of 10,000 users on; 30%: " + on30 + " on, and " + kept + " of the first " + on10.size() + " still on)");
          check("percentage rollout: about 10% then 30% of 10,000 users get 'on', and raising the percentage never turns anyone off", Math.abs(on10.size() - 1_000) < 100 && Math.abs(on30 - 3_000) < 150 && kept == on10.size()); }
        { Store s = fac.make(); s.load(1, List.of(fall(flag("exp-a", true, "on,off", "off", w(5_000, 5_000)), w(5_000, 5_000)), fall(flag("exp-b", true, "on,off", "off", w(5_000, 5_000)), w(5_000, 5_000))));
          int a = 0, both = 0; for (int i = 0; i < 10_000; i++) { boolean x = s.eval("exp-a", user("user-" + i), "x").variant().equals("on"), y = s.eval("exp-b", user("user-" + i), "x").variant().equals("on"); if (x) a++; if (x && y) both++; }
          if (loud) System.out.println("        (two 50% experiments: " + a + " users in A, " + both + " in both; independent would be about 2,500)");
          check("each flag salts the hash with its own key, so two 50% experiments overlap in about a quarter of users, not all of them", Math.abs(both - 2_500) < 150); }
        { Store s = fac.make(); Flag a = flag("a", true, "off,on", "off", w(10_000, 0)); s.load(3, List.of(a));
          String c1 = err(() -> s.load(4, List.of(with(a, List.of(new Prereq("b", "on")), Map.of(), List.of()), with(flag("b", true, "off,on", "off", w(10_000, 0)), List.of(new Prereq("a", "on")), Map.of(), List.of()))));
          String c2 = s.load(4, List.of(with(a, List.of(new Prereq("zzz", "on")), Map.of(), List.of()))), c3 = s.load(4, List.of(fall(a, w(5_000, 5_001)))), c4 = s.load(4, List.of(with(a, List.of(), Map.of("u1", "maybe"), List.of())));
          String c5 = s.load(4, List.of(with(a, List.of(), Map.of(), List.of(rule(w(0, 10_000), cl("app", Op.VERSION_GTE, "2.x")))))), c6 = s.load(2, List.of(onOff(a, false)));
          check("bad configs are rejected whole and the old one keeps serving: a cycle, an unknown prerequisite, weights that don't add up, an unknown variant, a bad version, a stale version number",
              c1.equals("rejected: cycle through a,b") && c2.equals("rejected: a needs unknown flag zzz") && c3.equals("rejected: weights in a sum to 10001, not 10000") && c4.equals("rejected: unknown variant maybe in a")
              && c5.equals("rejected: bad version 2.x in a") && c6.equals("ignored: stale version 2 (have 3)") && s.version() == 3 && s.eval("a", user("u1"), "x").toString().equals("off (FALLTHROUGH)")); }
        { boolean ok = true; for (long sd = 1; sd <= 2_000 && ok; sd++) ok = randomRun(fac, sd);
          check("2,000 random runs (random flags, rules, targets, prerequisites, weights, cycles, stale and bad loads, users with missing attributes) match the model", ok); }
        quiet = false; return failed == f0;
    }

    public static void main(String[] args) {
        System.out.println("demo: a food app releasing a new checkout behind a flag:");
        Store s = new Store();
        Flag pay = flag("payments-v2", true, "off,on", "off", w(0, 10_000));
        Flag co = with(flag("new-checkout", true, "off,on", "off", w(9_000, 1_000)), List.of(new Prereq("payments-v2", "on")), Map.of("qa-asha", "on"),
            List.of(rule(w(0, 10_000), cl("country", Op.IN, "IN"), cl("app", Op.VERSION_GTE, "2.10.0"))));
        User asha = user("qa-asha", "country", "SG", "app", "2.9.0"), ravi = user("ravi", "country", "IN", "app", "2.10.3"), old = user("meena", "country", "IN", "app", "2.9.9"), noApp = user("john", "country", "US");
        Object[][] steps = {
            {"load v1: payments-v2 on, new-checkout (10% + India on app >= 2.10.0)", (Supplier<String>) () -> s.load(1, List.of(pay, co))},
            {"qa-asha (targeted)", (Supplier<String>) () -> s.eval("new-checkout", asha, "off").toString()},
            {"ravi (India, app 2.10.3)", (Supplier<String>) () -> s.eval("new-checkout", ravi, "off").toString()},
            {"meena (India, app 2.9.9)", (Supplier<String>) () -> s.eval("new-checkout", old, "off").toString() + ", bucket " + s.bucket(co, "meena")},
            {"john (US, no app attribute)", (Supplier<String>) () -> s.eval("new-checkout", noApp, "off").toString() + ", bucket " + s.bucket(co, "john")},
            {"load v2: payments-v2 turned off (kill switch)", (Supplier<String>) () -> s.load(2, List.of(onOff(pay, false), co))},
            {"ravi again", (Supplier<String>) () -> s.eval("new-checkout", ravi, "off").toString()},
            {"load v3: payments back, rollout 10% -> 50%", (Supplier<String>) () -> s.load(3, List.of(pay, fall(co, w(5_000, 5_000))))},
            {"meena and john", (Supplier<String>) () -> s.eval("new-checkout", old, "off") + ", " + s.eval("new-checkout", noApp, "off")},
            {"load v4 with a cycle (payments-v2 needs new-checkout)", (Supplier<String>) () -> s.load(4, List.of(with(pay, List.of(new Prereq("new-checkout", "on")), Map.of(), List.of()), co))},
            {"load v2 again (a delayed message)", (Supplier<String>) () -> s.load(2, List.of(pay, co))},
            {"still serving", (Supplier<String>) () -> "v" + s.version() + ": meena " + s.eval("new-checkout", old, "off")},
            {"a flag nobody created", (Supplier<String>) () -> s.eval("dark-mode", ravi, "off").toString()}};
        for (Object[] st : steps) System.out.printf("  %-62s -> %s%n", st[0], ((Supplier<?>) st[1]).get());
        System.out.println("tests on the real design:");
        boolean ok = suite(Store::new, true);
        System.out.println("  " + passed + " passed, " + failed + " failed -> " + (ok ? "ALL PASS" : "BROKEN"));
        System.out.println("mutants (each must be killed):");
        Map<String, Factory> muts = new LinkedHashMap<>();
        muts.put("StringVersions", StringVersions::new); muts.put("MissingNotIn", MissingNotIn::new); muts.put("Unsalted", Unsalted::new); muts.put("RulesBeforeTargets", RulesBeforeTargets::new);
        muts.put("NoPrereqs", NoPrereqs::new); muts.put("LastRuleWins", LastRuleWins::new); muts.put("BucketEdge", BucketEdge::new); muts.put("NoCycleCheck", NoCycleCheck::new);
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
        int realBad = 0; for (long sd = 1; sd <= 2_000; sd++) if (!randomRun(Store::new, sd)) realBad++;
        System.out.println("  real design        fails " + realBad + " of 2,000 random runs");
    }
}
```

Real output (JDK 21):

```text
demo: a food app releasing a new checkout behind a flag:
  load v1: payments-v2 on, new-checkout (10% + India on app >= 2.10.0) -> loaded v1 (2 flags)
  qa-asha (targeted)                                             -> on (TARGET)
  ravi (India, app 2.10.3)                                       -> on (RULE 0)
  meena (India, app 2.9.9)                                       -> off (FALLTHROUGH), bucket 8391
  john (US, no app attribute)                                    -> off (FALLTHROUGH), bucket 4252
  load v2: payments-v2 turned off (kill switch)                  -> loaded v2 (2 flags)
  ravi again                                                     -> off (PREREQUISITE_FAILED payments-v2)
  load v3: payments back, rollout 10% -> 50%                     -> loaded v3 (2 flags)
  meena and john                                                 -> on (FALLTHROUGH), off (FALLTHROUGH)
  load v4 with a cycle (payments-v2 needs new-checkout)          -> rejected: cycle through new-checkout,payments-v2
  load v2 again (a delayed message)                              -> ignored: stale version 2 (have 3)
  still serving                                                  -> v3: meena on (FALLTHROUGH)
  a flag nobody created                                          -> off (FLAG_NOT_FOUND)
tests on the real design:
  PASS a flag that is off serves its off variant; an unknown flag serves the caller's default
  PASS an individual target beats a matching rule (vip-ravi in India still gets off); rules apply to everyone else
  PASS rules are tried in order and the first match wins: an Indian pro user hits rule 0
  PASS clauses in a rule must all match (AND); values in one clause are alternatives (OR)
  PASS a missing attribute matches no clause, not even NOT_IN: a user with no country isn't treated as 'not in the US'
  PASS versions compare number by number: 2.10.0, 2.10 and 2.11.1 and 10.0 are at least 2.10.0; 2.9.9 isn't; '2.x' matches nothing (got YYYnYn)
  PASS a prerequisite that isn't serving 'on' turns the flag off, even for targeted users; once it is on, evaluation continues
  PASS bucket edges: with weights off 1,000 / on 9,000, bucket 999 (user-2852) is off and bucket 1,000 (user-12409) is on
        (10% rollout: 997 of 10,000 users on; 30%: 2934 on, and 997 of the first 997 still on)
  PASS percentage rollout: about 10% then 30% of 10,000 users get 'on', and raising the percentage never turns anyone off
        (two 50% experiments: 4958 users in A, 2457 in both; independent would be about 2,500)
  PASS each flag salts the hash with its own key, so two 50% experiments overlap in about a quarter of users, not all of them
  PASS bad configs are rejected whole and the old one keeps serving: a cycle, an unknown prerequisite, weights that don't add up, an unknown variant, a bad version, a stale version number
  PASS 2,000 random runs (random flags, rules, targets, prerequisites, weights, cycles, stale and bad loads, users with missing attributes) match the model
  12 passed, 0 failed -> ALL PASS
mutants (each must be killed):
  StringVersions: killed (2 failing tests)
  MissingNotIn: killed (2 failing tests)
  Unsalted: killed (3 failing tests)
  RulesBeforeTargets: killed (2 failing tests)
  NoPrereqs: killed (2 failing tests)
  LastRuleWins: killed (2 failing tests)
  BucketEdge: killed (2 failing tests)
  NoCycleCheck: killed (2 failing tests)
  8/8 mutants killed
random runs alone (no hand-written test):
  StringVersions     fails 372 of 2,000 random runs
  MissingNotIn       fails 349 of 2,000 random runs
  Unsalted           fails 1,199 of 2,000 random runs
  RulesBeforeTargets fails 146 of 2,000 random runs
  NoPrereqs          fails 354 of 2,000 random runs
  LastRuleWins       fails 245 of 2,000 random runs
  BucketEdge         fails 2 of 2,000 random runs
  NoCycleCheck       fails 321 of 2,000 random runs
  real design        fails 0 of 2,000 random runs
```

## 8. How the built-in pieces work inside
> **In one line:** what the Java pieces used here do, with equivalent code and cost.
>
> **Picture:** the parts inside the switchboard.

| Built-in | What it does inside | Equivalent idea | Cost |
|---|---|---|---|
| `record Flag(...)` | an immutable class with final fields, `equals`, `hashCode` and `toString` | a final class with getters | O(1) |
| `AtomicReference<Snapshot>` | holds one reference; `get` and `set` are volatile reads and writes, so a new snapshot is fully visible to readers once set | a `volatile` field | O(1) |
| `Collections.unmodifiableMap(m)` | a read-only view; writes throw | copying into an immutable map | O(1) to wrap |
| `Map.copyOf(m)` (§10) | an immutable copy | the same | O(n) |
| `MessageDigest.getInstance("SHA-1")` | a cryptographic hash, 20 bytes; the same input gives the same bytes on every JVM | any stable hash (MurmurHash) | about a microsecond for short keys, as I know it; not measured here |
| `(d[0] & 0xffL) << 24 \| ...` | builds an unsigned 32-bit number from 4 bytes (`& 0xff` stops sign extension) | `new BigInteger(1, bytes)` (the model) | O(1) |
| `x % 10_000` | the bucket; 2³² isn't a multiple of 10,000, so the lowest 7,296 buckets get one extra value out of 429,497: a bias of about 0.0002% | taking more bits | O(1) |
| `String.split("\\.", -1)` | splits on a literal dot; `-1` keeps empty parts, so "2..1" and "2." are seen as malformed | a manual loop | O(n) |
| `switch (c.op()) { case IN -> ... }` with `yield` | a switch expression; `yield` returns a value from a block | if-else | O(1) |
| `Stream.allMatch` / `anyMatch` | stops at the first false / true | a loop with `break` | O(clauses) |
| `ReentrantReadWriteLock` (§10) | many readers or one writer; readers still update a shared counter, which costs a contended write per request | `synchronized` | see §10 |

## 9. Dry run of the demo
> **In one line:** the demo's story, line by line.
>
> **Picture:** a release day at a food app.

| Step | What's checked | Result |
|---|---|---|
| load v1 | everything valid | 2 flags live |
| qa-asha | on → prerequisite payments-v2 serves on → individual target | **on (TARGET)**, though she's in Singapore on an old app |
| ravi (India, 2.10.3) | not targeted → rule 0: country IN [IN] and app ≥ 2.10.0 | **on (RULE 0)** |
| meena (India, 2.9.9) | rule 0 fails on the version → fallthrough off 9,000 / on 1,000; bucket 8,391 < 9,000 | off (FALLTHROUGH) |
| john (US, no app) | rule 0 fails (no app attribute) → bucket 4,252 | off (FALLTHROUGH) |
| load v2 | payments-v2 switched off | |
| ravi again | prerequisite payments-v2 now serves off ≠ on | **off (PREREQUISITE_FAILED payments-v2)** |
| load v3 | payments back; fallthrough off 5,000 / on 5,000 | |
| meena, john | 8,391 ≥ 5,000 → on; 4,252 < 5,000 → off | on, off. meena stays on at any higher percentage |
| load v4 | payments-v2 needs new-checkout, which needs payments-v2 | rejected: cycle; v3 keeps serving |
| load v2 again | 2 ≤ 3 | ignored: stale |
| dark-mode | no such flag | the caller's default, off (FLAG_NOT_FOUND) |

## 10. Concurrency: reloading the config under real threads
> **In one line:** updating a shared map key by key shows readers a half-released feature; a read-write lock is correct but slow; an atomic snapshot is correct and fast, but only if each request takes it once.
>
> **Picture:** replacing the pages of a rule book one at a time while people are reading it, versus putting a whole new book on the shelf.

`FlagRace` keeps 500 flags. Two of them, `new-checkout` and `new-pricing`, are released together: in every version both are on or both are off. One writer reloads the whole config as fast as it can (a stress test; real configs change a few times a minute). Six reader threads serve "requests": read `new-checkout`, do a little work, read `new-pricing`, and count requests where the two disagree.

```java
import java.util.*; import java.util.concurrent.*; import java.util.concurrent.atomic.*; import java.util.concurrent.locks.*;
public class FlagRace {                                                         // real threads: readers check two flags that must agree while a writer reloads the config
    static final int FLAGS = 500, READERS = 6; static final long RUN_MS = 1_000;
    static volatile long sink;
    interface Config { void publish(int version); boolean[] request(); }     // a request reads new-checkout, does some work, then reads new-pricing
    static void work() { long x = sink; for (int i = 0; i < 50; i++) x = x * 6364136223846793005L + 1; sink = x; }   // a little request work between the two reads
    static Map<String, Boolean> build(int v) { boolean on = v % 2 == 1; Map<String, Boolean> m = new HashMap<>(); m.put("new-checkout", on); for (int i = 0; i < FLAGS - 2; i++) m.put("flag-" + i, on); m.put("new-pricing", on); return m; }
    static class InPlace implements Config {                                    // reload by updating each key of a shared ConcurrentHashMap
        final ConcurrentHashMap<String, Boolean> m = new ConcurrentHashMap<>(build(0));
        public void publish(int v) { m.putAll(build(v)); }                     // putAll is key by key, not one atomic step
        public boolean[] request() { boolean a = m.get("new-checkout"); work(); return new boolean[]{a, m.get("new-pricing")}; }
    }
    static class RwLock implements Config {                                     // one read-write lock; a request holds the read lock for both reads
        final Map<String, Boolean> m = new HashMap<>(build(0)); final ReentrantReadWriteLock l = new ReentrantReadWriteLock();
        public void publish(int v) { Map<String, Boolean> n = build(v); l.writeLock().lock(); try { m.putAll(n); } finally { l.writeLock().unlock(); } }
        public boolean[] request() { l.readLock().lock(); try { boolean a = m.get("new-checkout"); work(); return new boolean[]{a, m.get("new-pricing")}; } finally { l.readLock().unlock(); } }
    }
    static class SnapshotTwice implements Config {                              // an immutable snapshot swapped atomically, but looked up again for the second flag
        final AtomicReference<Map<String, Boolean>> ref = new AtomicReference<>(Map.copyOf(build(0)));
        public void publish(int v) { ref.set(Map.copyOf(build(v))); }
        public boolean[] request() { boolean a = ref.get().get("new-checkout"); work(); return new boolean[]{a, ref.get().get("new-pricing")}; }
    }
    static class SnapshotOnce implements Config {                               // the same snapshot, taken once per request
        final AtomicReference<Map<String, Boolean>> ref = new AtomicReference<>(Map.copyOf(build(0)));
        public void publish(int v) { ref.set(Map.copyOf(build(v))); }
        public boolean[] request() { Map<String, Boolean> s = ref.get(); boolean a = s.get("new-checkout"); work(); return new boolean[]{a, s.get("new-pricing")}; }
    }
    static void race(String name, Config c) throws Exception {
        AtomicBoolean stop = new AtomicBoolean(); LongAdder reqs = new LongAdder(), bad = new LongAdder(); AtomicInteger versions = new AtomicInteger();
        Thread w = new Thread(() -> { int v = 0; while (!stop.get()) c.publish(++v); versions.set(v); });
        List<Thread> rs = new ArrayList<>();
        for (int i = 0; i < READERS; i++) rs.add(new Thread(() -> { long n = 0, b = 0; while (!stop.get()) { boolean[] x = c.request(); n++; if (x[0] != x[1]) b++; } reqs.add(n); bad.add(b); }));
        w.start(); rs.forEach(Thread::start); Thread.sleep(RUN_MS); stop.set(true); w.join(); for (Thread t : rs) t.join();
        System.out.printf("  %-38s %,11d requests/s, %,9d saw checkout and pricing disagree (%.3f%%), %,7d reloads/s%n", name, reqs.sum() * 1000 / RUN_MS, bad.sum(), 100.0 * bad.sum() / reqs.sum(), versions.get() * 1000L / RUN_MS);
    }
    public static void main(String[] a) throws Exception {
        System.out.println(READERS + " reader threads, 1 writer reloading a " + FLAGS + "-flag config as fast as it can, " + RUN_MS + " ms each (new-checkout and new-pricing are always both on or both off):");
        race("ConcurrentHashMap, updated key by key", new InPlace());
        race("read-write lock around each request", new RwLock());
        race("atomic snapshot, looked up twice", new SnapshotTwice());
        race("atomic snapshot, once per request", new SnapshotOnce());
    }
}
```

Real output (JDK 21):

```text
6 reader threads, 1 writer reloading a 500-flag config as fast as it can, 1000 ms each (new-checkout and new-pricing are always both on or both off):
  ConcurrentHashMap, updated key by key   30,649,633 requests/s, 6,269,485 saw checkout and pricing disagree (20.455%),  35,551 reloads/s
  read-write lock around each request      4,405,550 requests/s,         0 saw checkout and pricing disagree (0.000%),  20,708 reloads/s
  atomic snapshot, looked up twice        31,105,772 requests/s,    77,551 saw checkout and pricing disagree (0.249%),  13,286 reloads/s
  atomic snapshot, once per request       33,005,059 requests/s,         0 saw checkout and pricing disagree (0.000%),  13,702 reloads/s
```

Ranges over 7 runs (6 before the build plus the one pasted above):

| Design | Requests/s (6 readers) | Requests that saw the two flags disagree | Reloads/s |
|---|---|---|---|
| `ConcurrentHashMap`, updated key by key (`putAll`) | 28.0–32.1 million | 19.025–20.455% | 32,034–35,551 |
| `ReentrantReadWriteLock` held for each request | 4.1–4.4 million | 0 in all 7 | 18,482–20,708 |
| `AtomicReference` snapshot, looked up for each flag | 30.4–32.8 million | 0.189–0.249% | 10,628–13,406 |
| `AtomicReference` snapshot, taken once per request | 29.6–34.8 million | 0 in all 7 | 9,861–14,280 |

- **Key by key is wrong about a fifth of the time here.** `ConcurrentHashMap` makes each `put` safe, but `putAll` is 500 separate puts. A reader that comes between the put of `new-checkout` and the put of `new-pricing` sees one new and one old: the new checkout with the old prices. Thread-safe pieces don't make a thread-safe whole.
- **The read-write lock is correct and much slower.** It was 7.0–8.2 times slower for readers than the snapshot read once. Every `readLock().lock()` updates a shared counter inside the lock (as I know its implementation, a compare-and-set on one state field), so six readers fight over one cache line, and they also wait for each reload. For a value read on every request, that cost is paid millions of times a second.
- **The snapshot looked up twice is the subtle one.** Each lookup is a consistent snapshot, but two lookups can be two different snapshots. It disagreed in 0.189–0.249% of requests. In a web app this is "read the flag in the controller, read it again in the template".
- **Take the snapshot once per request.** Readers never wait and never see a mix: 0 disagreements in all 7 runs, as fast as the unsafe version. Building a new 500-entry map costs the writer (fewer reloads a second than key by key), which is the right trade for data that is read millions of times for each write.
- **In the main program**, `load` builds a new `Snapshot` and `set`s it once, and `eval` calls `ref.get()` once and passes that snapshot through every prerequisite. A web request that asks several flags should get one snapshot at the start (or evaluate all flags it needs at once).

## 11. Extensibility: likely follow-ups
> **In one line:** where the next requirement plugs in.
>
> **Picture:** spare switches on the board.

- **Delivering configs to SDKs:** each server keeps the snapshot in memory and receives changes over a streaming connection (server-sent events), with polling as a fallback; a new snapshot replaces the old in one step. Evaluation never makes a network call. As I know it, that's how LaunchDarkly's server SDKs work.
- **Experiments and exposure events:** record "user X saw variant Y of flag Z" when evaluated (sampled and batched) so the analytics side can compare variants; the evaluation reason tells whether the user was in the experiment (rollout) or targeted.
- **Segments:** reusable user lists or rules ("beta testers", "employees") referenced from many flags; a clause `segment IN [beta]`.
- **More operators:** numbers (`>=`), regular expressions, dates ("after 1 March"), semantic versions with pre-release tags ("2.10.0-beta" < "2.10.0").
- **Scheduled changes:** "turn on at 09:00 IST Monday" as a planned config change applied by the server (Day 26 job scheduler).
- **Stale flag clean-up:** a flag serving the same variant to everyone for 30 days is dead code; report it.
- **Audit and approvals:** every change logged with who and why; production changes need a second person.

## 12. Common mistakes
> **In one line:** the bugs that show up in real flag systems.
>
> **Picture:** a light switch wired so that it turns on the neighbour's lights.

1. **Random instead of hashing:** a user sees the new checkout on one page and the old one on the next.
2. **No salt:** every 10% experiment picks the same 10% of users.
3. **Versions compared as strings:** app 2.10 is treated as older than 2.9.
4. **NOT_IN matching missing attributes.**
5. **Rules before individual targets**, or the last rule winning.
6. **A kill switch that doesn't beat targets**, so QA users keep the broken feature.
7. **`≤` at a bucket boundary:** off by one user in 10,000; tests rarely catch it.
8. **Applying a config without validating it**, or applying the parts that were valid.
9. **No cycle check on prerequisites:** a stack overflow in production.
10. **Accepting an older version** from a delayed message: the config rolls back.
11. **Updating a shared map key by key** while requests read it (§10).
12. **Reading the snapshot twice in one request** (§10).
13. **A network call per evaluation**: flags become a latency and availability dependency.

## 13. Every-corner checklist
> **In one line:** tick these before you say "done".
>
> **Picture:** the release manager's checklist.

- [ ] Order: unknown → off → prerequisites → targets → rules (first match) → fallthrough.
- [ ] Every result has a reason.
- [ ] Buckets: hash of salt + user key, 0–9,999; weights sum to 10,000; `bucket < running total`.
- [ ] Raising a percentage only extends the variant's range.
- [ ] Clauses: AND across clauses, OR across values; missing attribute matches nothing.
- [ ] Versions compared number by number; malformed versions rejected at load and unmatched at eval.
- [ ] Load: validate everything, reject whole, ignore older versions, swap once.
- [ ] Prerequisite cycles and unknown prerequisites rejected.
- [ ] One snapshot per request; no network call per evaluation.
- [ ] A default for unknown flags supplied by the caller.

## 14. Interview questions with answers
> **In one line:** short, honest answers.
>
> **Picture:** flash cards.

1. **How does a user stay in the same bucket?** Hash the flag's salt and the user key (SHA-1 or MurmurHash) to a number 0–9,999; nothing is stored, and every server computes the same number.
2. **Why salt per flag?** So experiments are independent; without it, every experiment's 10% is the same users.
3. **How do you raise a rollout without flipping users?** Give each variant a fixed range of buckets; raising "on" from 10% to 30% extends its range, which keeps the earlier users.
4. **What's the evaluation order?** Off, prerequisites, individual targets, rules in order, fallthrough.
5. **What's a prerequisite for?** Releasing features that depend on each other: the new checkout needs the new payments; turning off payments turns off checkout.
6. **How do you avoid a network call per flag?** The SDK keeps the whole config in memory, streams changes, and evaluates locally.
7. **How do you change the config safely while serving?** Validate a complete new snapshot, swap one reference, and have each request read it once.
8. **How do you compare app versions?** Split on dots and compare numbers, padding with zeros; never as strings.
9. **What if the user has no country?** Clauses on country don't match; the rule doesn't apply.
10. **How do you test it?** Hand tests per rule (including users found at exact bucket edges), a model on random configs and users, mutants, and a thread race for reloads.
11. **What's the difference between a flag and a config value?** A flag is meant to be temporary and per user (rollout, experiment, kill switch); a config value is a setting for everyone. Both can live in the same system.
12. **What's the biggest operational risk?** Flags that are never removed: code paths nobody tests, and a config so large that a wrong edit breaks production.

## 15. Scenario-based questions
> **In one line:** real complaints and what you'd do.
>
> **Picture:** the support channel after a release.

1. **"Some users see the new checkout on one page and the old one on the next."** Random assignment, or two snapshots per request (§10), or two servers on different config versions; check the reason and version in both evaluations.
2. **"We raised the rollout from 10% to 20% and some early users lost the feature."** The variants were reordered or a middle variant was resized; keep the "on" range growing from a fixed end.
3. **"Our two experiments show the same uplift."** The same users are in both: no salt, or the same salt.
4. **"Users on app 2.10 don't get the feature for 2.9 and later."** String version comparison.
5. **"A config change took production down."** Invalid config applied partially, or a prerequisite cycle; validate whole, reject whole.
6. **"After the incident we turned the feature off, but QA accounts still see it."** Targets checked before the off switch; off must beat everything.
7. **"The flag service had an outage and checkout went down."** A network call per evaluation; keep the last snapshot in memory and serve it (and the caller's default when there's none).

## 16. Quick revision
> **In one line:** the card to keep.
>
> **Picture:** the sticky note on the release board.

- Order: off → prerequisites → targets → rules (first) → fallthrough; always a reason.
- Bucket = hash(salt.user) mod 10,000; `bucket < running total`; ranges only grow.
- Versions as numbers; missing attributes match nothing.
- Load: validate all, reject all, ignore old versions, swap once.
- Threads: one snapshot per request; no key-by-key updates, no re-reading.
