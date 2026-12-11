# Day 110: Design a Load Balancer's Backend Picker on Maglev Hashing (send every packet of a connection to the same backend on **every load balancer at once, with no shared state**, spread load within **one slot** of perfect, look up a backend in **a few nanoseconds**, and move almost nothing when a backend dies)

**Goal:**
- Design the core of a software load balancer's picker:
  - **The lookup table:** a prime number m of slots (65,537 here). Each backend gets an **offset** and a **skip** from two hashes of its name, which define its **preference list** `(offset + j × skip) mod m` for j = 0, 1, 2, …; the backends take turns claiming their next preferred **free** slot until every slot is taken. A lookup is `table[hash(flow) mod m]`.
  - **Weights:** a backend with weight w takes w turns per round.
  - **Connection tracking** on top: a flow that already has a backend keeps it while that backend is alive, even when the table changes.
  - **Rendezvous hashing** and **modulo hashing** next to it, to compare disruption and speed.
- Get the edge cases right: m must be prime and skip must never be 0, every load balancer must sort the backend names the same way, overwriting a taken slot breaks the balance, filling one backend at a time breaks it too, and connection-tracking entries for dead backends must go.
- Know what interviewers probe: why every load balancer computes the same table without talking to the others, why Maglev isn't perfectly "minimal disruption" and why that's fine, how much it moves compared with a hash ring, rendezvous and `key mod n`, and why the table is a prime size.
- Ready for: "Design a layer-4 load balancer", "How do you keep a TCP connection on the same server across many load balancers?", "Consistent hashing vs Maglev vs rendezvous", "What happens to connections when a server is added?", "How do you weight backends?".

**Run:** `javac MaglevLab.java && java MaglevLab` on JDK 21 (about 2 s: a worked example, an exhaustive test of 491 small tables, big tables for 10, 100 and 1,000 backends, weights, a connection-tracking world, then 9 planted bugs each re-run). The timed part uses the lab's classes: `javac MaglevLab.java MaglevTimed.java && java MaglevTimed`.

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. The table algorithm is Maglev's (Eisenbud et al., "Maglev: A Fast and Reliable Software Network Load Balancer", NSDI 2016) as I know it; my hash is FNV-1a with the splitmix64 finaliser, not the paper's. What I say about other products (Envoy's Maglev and ring-hash policies, Katran, GitHub's GLB, Cloudflare's Unimog) is as I know it from public documentation and talks; check current docs before quoting details.
- `MaglevLab` printed the same output on 6 runs (md5 `c3fdc364`), and the pasted output is a 7th.
- **Checks inside the lab:**
  - **Exhaustive:** every prime m from 7 to 61 and every number of backends n from 1 to m (491 tables): every slot filled, slot counts per backend differ by **at most 1**, every skip coprime with m (so every preference list visits every slot), and a second balancer given the same backends **in a shuffled order** builds the same table.
  - **Big tables** (m = 65,537; n = 10, 100, 1,000): balance, no empty slot, and **disruption** when one backend is removed, measured on 200,000 keys: the keys that had to move (they were on the removed backend) and the **other** keys that moved anyway. The check allows other moves below 1% + 2/n of the other keys; I chose that bound before the first run as "a small fraction, shrinking with n" (Maglev promises near-minimal, not minimal, disruption).
  - **Weights:** 12 backends with weights 1, 2, 3, 1, 2, 3, …: every backend within 3 slots of its weighted share.
  - **Connection tracking:** 20 backends, 300,000 packets from 30,000 flows; a backend added at packet 100,000 and one failing at 200,000. No flow may change backend while its backend is alive, and no packet may go to a dead backend.
  - **9 planted bugs** must each break a check.
- **Checked by a separate program:** `java MaglevLab FILE` dumps every small table, the big-table numbers, the weighted counts, the conntrack numbers and the rendezvous numbers; `xcheck.py` has its own hash, builds the tables its own way (whole preference lists written out first, as in the paper's pseudocode), computes rendezvous with numpy, and replays the conntrack world with its own copy of `java.util.Random`'s generator (section 7).
- **What I changed after a run:** nothing in the algorithm or the checks. After the first run I tidied the weighted check's code (an unused variable), made the modulo comparison readable, and added the dump lines for xcheck; the printed numbers didn't change.

**What you'll be able to do after this:**
- Write the Maglev table builder and its lookup from memory, with weights.
- Explain why it balances to within one slot, why m is prime, why names are sorted, and how much it disrupts.
- Design connection tracking on top, and choose between Maglev, a hash ring and rendezvous hashing.

---

## 1. Words you need today
> **In one line:** Maglev turns "which backend for this flow?" into one array read: every backend takes turns claiming slots of a big prime-sized table in its own pseudo-random order, so the table is balanced and changes little when a backend comes or goes.
>
> **Picture:** a class of children choosing seats in a hall of 13 seats. Each child has their own written order of favourite seats (start at seat 1, then every 9th seat, wrapping round). They take turns: on your turn you sit in your next favourite seat that is still free. When the hall is full, every child has 4 or 5 seats. If one child stays home tomorrow, the others mostly get the same seats as today, because their lists haven't changed.

| Word | Meaning |
|---|---|
| **Load balancer (L4)** | A server that receives packets for one public address (a VIP) and forwards each connection to one of many backends |
| **Backend** | One server that actually handles connections |
| **Flow** | One connection, identified by its 5-tuple (source IP, source port, destination IP, destination port, protocol) |
| **Lookup table** | An array of m slots, each naming a backend; `table[hash(flow) mod m]` picks the backend |
| **Offset, skip** | Two numbers from two hashes of a backend's name: where its preference list starts and how far it jumps |
| **Preference list (permutation)** | The backend's order of favourite slots: offset, offset + skip, offset + 2·skip, … mod m |
| **Coprime** | Two numbers with no common factor but 1; a skip coprime with m visits every slot before repeating |
| **Disruption** | How many flows change backend when the set of backends changes |
| **Minimal disruption** | Only the flows that had to move (those on a removed backend) move |
| **Connection tracking (conntrack)** | A map from flow to its backend, so a known flow keeps its backend whatever the table says |
| **Rendezvous hashing (HRW)** | Pick the backend with the highest hash(flow, backend); minimal disruption, but O(n) per lookup |
| **Weight** | How many turns a backend takes per round, so it gets that many times the slots |

## 2. Requirements
> **In one line:** pick a backend per flow in nanoseconds, the same on every load balancer without coordination, balanced, weighted, and stable when backends change.

**Functional:**
- `Maglev(backends, weights, m)`: build the table.
- `lookup(flowHash)`: the backend for a flow.
- `Balancer.setBackends(list)`: rebuild after a change; drop tracked flows of removed backends.
- `Balancer.route(flow)`: tracked backend if known and alive, else the table's choice (then track it).

**Non-functional:**
- **Consistency across balancers:** any two balancers with the same backend set build the same table, whatever order their configs list them in, so ECMP (the router spreading packets over balancers) can move a flow between balancers without breaking it.
- **Balance:** each backend within one slot of m/n (or of its weighted share).
- **Low disruption:** a change moves the flows that must move and few others.
- **Speed:** a lookup is an array read; a rebuild takes milliseconds.
- **Memory:** 65,537 × 4 bytes = 256 KB per service.

## 3. Entities and responsibilities
> **In one line:** a hash, the table, a balancer with conntrack, rendezvous for comparison, and the checks.

| Class / method | Responsibility |
|---|---|
| `hash(name, seed)`, `mix(z)` | 64-bit FNV-1a over the bytes, then the splitmix64 finaliser |
| `Maglev` | sort names, compute offset/skip, fill the table, `lookup`, `counts`, `unfilled`, `permutationsFull` |
| `Balancer` | the table plus a conntrack `HashMap<Long, String>` and the live set |
| `hrw(backends, key)` | rendezvous hashing |
| `disruption(...)` | keys that had to move vs other keys that moved, for Maglev or rendezvous |
| `runAll` | every check; the same code runs for the correct version and each planted bug |

## 4. The flow
> **In one line:** sort the names, give each backend an offset and a skip, then go round the backends giving each its next free preferred slot until the table is full.

```text
build(names, weights, m):                    (m prime)
  sort names
  for each backend i: offset[i] = h1(name) mod m;  skip[i] = h2(name) mod (m - 1) + 1     (1..m-1: never 0)
  table = [-1] * m;  next = [0] * n;  filled = 0
  while filled < m:
    for i in 0..n-1:
      repeat weight[i] times (stop when filled == m):
        c = (offset[i] + next[i] * skip[i]) mod m
        while table[c] != -1: next[i]++; c = (offset[i] + next[i] * skip[i]) mod m      (skip taken slots)
        table[c] = i; next[i]++; filled++

lookup(key) = names[table[key mod m]]

route(flow):  if conn has flow (and its backend is alive): return it
              b = lookup(hash(flow)); conn[flow] = b; return b
setBackends(list): rebuild the table; remove conn entries whose backend is gone
```

**Why the counts differ by at most 1 (unweighted):** each round, every backend claims exactly one slot (its preference list always contains a free slot while the table isn't full, because the list visits **every** slot). So after k full rounds every backend has k slots, and the last, partial round gives some backends one more. That's why skip must be coprime with m: with m prime, any skip from 1 to m − 1 is.

**Why disruption is small:** removing a backend doesn't change anyone else's preference list. In the new table, each remaining backend walks the same list; it gets the same slots as before until the point where a slot the removed backend used to hold is free, and from then on a few choices shift. In the lab, 0.52–0.58% of the other keys moved, against 99% for `key mod n`.

## 5. APIs
```java
final class Maglev {
    Maglev(List<String> backends, List<Integer> weights, int m);   // weights may be null (all 1); m must be prime
    String lookup(long flowHash);
    int[] counts();                                                 // slots per backend, in sorted-name order
}
final class Balancer {
    void setBackends(List<String> backends, int m);                 // rebuild; drop conntrack entries of removed backends
    String route(long flowHash);
}
static String hrw(List<String> backends, long key);                 // rendezvous, for comparison
```
- **The flow hash comes from the 5-tuple,** hashed the same way on every balancer.
- **Backends are names (or addresses),** and the table depends only on the set: sorting makes the order irrelevant.
- **A rebuild is cheap (milliseconds)** but not free; batch health-check changes over a second rather than rebuilding per flap.

## 6. The key design decisions
> **In one line:** a prime m, a skip that is never 0, sorted names, skip taken slots, one turn per round (w for weights), and conntrack that forgets dead backends.

1. **m prime and large.** With m = 65,537 and n = 100 every backend has 655 or 656 slots: within 0.2% of each other. `TABLE_NOT_PRIME` (m = p + 1, and 65,536) made skips share factors with m, so preference lists cycle without visiting every slot and the builder got **stuck** on 426 of 491 small tables. The paper suggests m much larger than n (it uses 65,537 for its default).
2. **skip = h2 mod (m − 1) + 1.** `SKIP_MOD_M` let skip be 0 for some backends, a preference list of one slot: **145 stuck builds** and 38 tables with a skip not coprime with m.
3. **Sort the names.** `BACKEND_ORDER_FROM_INPUT` built from the config order: two balancers with the same backends listed in a different order disagreed on **460 of 491** tables, so a flow moved by ECMP to the other balancer would land on a different backend.
4. **Skip taken slots, don't overwrite them.** `OVERWRITE_TAKEN_SLOTS` let a backend take a slot that someone already had: counts differing by more than 1 on **449 tables**.
5. **One turn per backend per round.** `FILL_ONE_BACKEND_AT_A_TIME` let backend 0 take ⌈m/n⌉ slots before backend 1 started: the last backends got leftovers, unbalanced on **391 tables**.
6. **Use the table.** `LOOKUP_MOD_N` (`key mod n`) is perfectly balanced but moved **88.74%** of the other keys when one of 10 backends was removed.
7. **Weights as turns.** `WEIGHT_IGNORED` gave every backend the same share: **2,731 slots** away from the weighted share.
8. **Conntrack keeps established flows.** `NO_CONNTRACK` moved **1,507 flows** whose backend was alive when the table changed: each of those is a TCP connection reset.
9. **Conntrack must forget dead backends.** `CONNTRACK_KEEPS_DEAD` kept routing to the failed backend: **4,898 packets** into a black hole.

## 7. The full program
```java
import java.io.*;
import java.util.*;

// Maglev hashing for a load balancer's backend picker (Eisenbud et al., NSDI 2016), next to rendezvous and modulo hashing,
// with a connection-tracking table on top. Deterministic: the same output on every run.
public class MaglevLab {
    enum Bug { NONE, SKIP_MOD_M, TABLE_NOT_PRIME, OVERWRITE_TAKEN_SLOTS, BACKEND_ORDER_FROM_INPUT, LOOKUP_MOD_N, FILL_ONE_BACKEND_AT_A_TIME,
               WEIGHT_IGNORED, NO_CONNTRACK, CONNTRACK_KEEPS_DEAD }
    static Bug bug = Bug.NONE;

    // 64-bit FNV-1a over the UTF-8 bytes and a seed byte, then the splitmix64 finaliser so nearby names spread out
    static long hash(String s, int seed) {
        long h = 0xcbf29ce484222325L ^ seed;
        for (byte b : s.getBytes(java.nio.charset.StandardCharsets.UTF_8)) { h ^= (b & 0xff); h *= 0x100000001b3L; }
        return mix(h);
    }
    static long mix(long z) { z = (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9L; z = (z ^ (z >>> 27)) * 0x94d049bb133111ebL; return z ^ (z >>> 31); }

    static final class Maglev {
        final int m; final String[] names; final int[] weight; final int[] entry; final long[] offset, skip; boolean stuck;
        // names are sorted first, so every load balancer that is given the same set builds the same table, whatever the order of its config file
        Maglev(List<String> backends, List<Integer> weights, int m) {
            Integer[] idx = new Integer[backends.size()]; for (int i = 0; i < idx.length; i++) idx[i] = i;
            if (bug != Bug.BACKEND_ORDER_FROM_INPUT) Arrays.sort(idx, Comparator.comparing(backends::get));
            int n = idx.length; this.m = m; names = new String[n]; weight = new int[n];
            for (int i = 0; i < n; i++) { names[i] = backends.get(idx[i]); weight[i] = weights == null || bug == Bug.WEIGHT_IGNORED ? 1 : weights.get(idx[i]); }
            offset = new long[n]; skip = new long[n];
            for (int i = 0; i < n; i++) {
                offset[i] = Long.remainderUnsigned(hash(names[i], 1), m);
                skip[i] = bug == Bug.SKIP_MOD_M ? Long.remainderUnsigned(hash(names[i], 2), m) : Long.remainderUnsigned(hash(names[i], 2), m - 1) + 1;
            }
            entry = new int[m]; Arrays.fill(entry, -1); if (n == 0) return;
            long[] next = new long[n]; int filled = 0;
            while (filled < m) {
                for (int i = 0; i < n && filled < m; i++) {
                    int turns = bug == Bug.FILL_ONE_BACKEND_AT_A_TIME ? (m + n - 1) / n : weight[i];
                    for (int t = 0; t < turns && filled < m; t++) {
                        int c = slot(i, next[i]);
                        if (bug != Bug.OVERWRITE_TAKEN_SLOTS) while (entry[c] >= 0) { next[i]++; if (next[i] > m) { stuck = true; return; } c = slot(i, next[i]); }
                        else if (entry[c] >= 0) filled--;       // the bug: take the slot anyway (the old owner loses it)
                        entry[c] = i; next[i]++; filled++;
                        if (next[i] > 3L * m) { stuck = true; return; }
                    }
                }
            }
        }
        int slot(int i, long j) { return (int) ((offset[i] + j * skip[i]) % m); }          // the i-th backend's j-th preferred slot
        String lookup(long key) {
            if (bug == Bug.LOOKUP_MOD_N) return names[(int) Long.remainderUnsigned(key, names.length)];
            return names[entry[(int) Long.remainderUnsigned(key, m)]];
        }
        int[] counts() { int[] c = new int[names.length]; for (int e : entry) if (e >= 0) c[e]++; return c; }
        boolean permutationsFull() { for (int i = 0; i < names.length; i++) if (gcd(skip[i], m) != 1) return false; return true; }
        int unfilled() { int u = 0; for (int e : entry) if (e < 0) u++; return u; }
    }
    static long gcd(long a, long b) { return b == 0 ? a : gcd(b, a % b); }

    // rendezvous (highest random weight) hashing: the backend with the largest hash(key, name) wins
    static String hrw(List<String> backends, long key) {
        String best = null; long bv = 0;
        for (String b : backends) { long v = mix(key ^ hash(b, 3)); if (best == null || Long.compareUnsigned(v, bv) > 0) { best = b; bv = v; } }
        return best;
    }

    static List<String> names(String prefix, int n) { List<String> l = new ArrayList<>(); for (int i = 0; i < n; i++) l.add(prefix + i); return l; }

    // keys that moved when one backend was removed, but were not on that backend: minimal disruption says 0
    static long[] disruption(List<String> before, String removed, int m, int keys, boolean useHrw) {
        List<String> after = new ArrayList<>(before); after.remove(removed);
        Maglev a = useHrw ? null : new Maglev(before, null, m), b = useHrw ? null : new Maglev(after, null, m);
        long moved = 0, needed = 0;
        for (int k = 0; k < keys; k++) {
            long key = mix(k * 0x9E3779B97F4A7C15L + 7);
            String x = useHrw ? hrw(before, key) : a.lookup(key), y = useHrw ? hrw(after, key) : b.lookup(key);
            if (x.equals(removed)) needed++; else if (!x.equals(y)) moved++;
        }
        return new long[] { needed, moved };
    }

    // a load balancer with connection tracking: a known flow keeps its backend while that backend is alive
    static final class Balancer {
        Maglev table; final Map<Long, String> conn = new HashMap<>(); Set<String> alive;
        Balancer(List<String> b, int m) { setBackends(b, m); }
        void setBackends(List<String> b, int m) {
            table = new Maglev(b, null, m); alive = new HashSet<>(b);
            if (bug != Bug.CONNTRACK_KEEPS_DEAD) conn.values().removeIf(x -> !alive.contains(x));
        }
        String route(long flow) {
            if (bug != Bug.NO_CONNTRACK) { String s = conn.get(flow); if (s != null) return s; }
            String s = table.lookup(flow); conn.put(flow, s); return s;
        }
    }

    static String counts(int[] c) { IntSummaryStatistics s = Arrays.stream(c).summaryStatistics(); return "min " + s.getMin() + " max " + s.getMax(); }

    static PrintWriter dump;
    // all checks for the current bug setting; returns the list of failures (empty = pass)
    static List<String> runAll(boolean print) {
        List<String> fail = new ArrayList<>();
        // 1. exhaustive small tables: every prime m from 7 to 61, every n from 1 to m, names from a seeded shuffle
        int tables = 0, unbalanced = 0, unfilled = 0, notPerm = 0, stuck = 0, disagree = 0;
        int[] primes = { 7, 11, 13, 17, 19, 23, 29, 31, 37, 41, 43, 47, 53, 59, 61 };
        Random r = new Random(110);
        for (int p : primes) for (int n = 1; n <= p; n++) {
            int m = bug == Bug.TABLE_NOT_PRIME ? p + 1 : p;
            List<String> b = names("b" + p + "-" + n + "-", n); Maglev t = new Maglev(b, null, m); tables++;
            if (t.stuck) { stuck++; continue; }
            int[] c = t.counts(); IntSummaryStatistics s = Arrays.stream(c).summaryStatistics();
            if (s.getMax() - s.getMin() > 1) unbalanced++;
            if (t.unfilled() > 0) unfilled++;
            if (!t.permutationsFull()) notPerm++;
            List<String> sh = new ArrayList<>(b); Collections.shuffle(sh, r); Maglev u = new Maglev(sh, null, m);
            if (u.stuck || !Arrays.equals(t.counts(), u.counts()) || !tableNames(t).equals(tableNames(u))) disagree++;
            if (dump != null && bug == Bug.NONE) dump.println("T " + m + " " + String.join(",", b) + " " + tableNames(t));
        }
        String ex = String.format("exhaustive: %d tables (m prime 7..61, n 1..m): stuck %d, unfilled %d, counts differing by more than 1: %d, skips not coprime with m: %d, two balancers disagree: %d",
            tables, stuck, unfilled, unbalanced, notPerm, disagree);
        if (print) System.out.println("  " + ex);
        if (stuck + unfilled + unbalanced + notPerm + disagree > 0) fail.add(ex);
        // 2. big tables: balance and disruption on removing one backend, against rendezvous hashing
        int bigM = bug == Bug.TABLE_NOT_PRIME ? 65536 : 65537;
        for (int n : new int[] { 10, 100, 1000 }) {
            List<String> b = names("10.0." + n + ".", n); Maglev t = new Maglev(b, null, bigM);
            if (t.stuck) { String s = "n " + n + ": table build stuck"; fail.add(s); if (print) System.out.println("  " + s); continue; }
            int[] c = t.counts(); IntSummaryStatistics st = Arrays.stream(c).summaryStatistics();
            long[] d = disruption(b, b.get(n / 2), bigM, 200_000, false);
            String line = String.format("n %,d, m %,d: slots per backend %s (ideal %.1f), unfilled %d; remove %s: keys that had to move %,d, other keys moved %,d (%.2f%% of the others)",
                n, bigM, counts(c), bigM / (double) n, t.unfilled(), b.get(n / 2), d[0], d[1], 100.0 * d[1] / (200_000 - d[0]));
            if (print) System.out.println("  " + line);
            if (dump != null && bug == Bug.NONE) dump.println("D " + bug + " " + n + " " + d[0] + " " + d[1] + " " + st.getMin() + " " + st.getMax() + " " + t.unfilled());
            double bound = 2.0 * 100 / n + 1.0;        // the check: other keys moved stays below 1% + 2/n of them
            if (st.getMax() - st.getMin() > 1 || t.unfilled() > 0 || 100.0 * d[1] / (200_000 - d[0]) > bound) fail.add(line);
        }
        // 3. weighted backends: a backend with weight w gets w turns per round
        List<String> wb = names("w", 12); List<Integer> ww = new ArrayList<>(); for (int i = 0; i < 12; i++) ww.add(1 + i % 3);
        Maglev wt = new Maglev(wb, ww, 65537); int W = 24; int worst = 0;
        if (!wt.stuck) { int[] c = wt.counts();
            for (int i = 0; i < 12; i++) worst = Math.max(worst, (int) Math.abs(c[i] - 65537.0 * ww.get(wb.indexOf(wt.names[i])) / W));   // the share its configured weight asks for
            if (dump != null && bug == Bug.NONE) dump.println("W " + Arrays.toString(c).replaceAll("[\\[\\] ]", ""));
            String line = String.format("weighted: 12 backends with weights 1,2,3,...: largest distance from the weighted share %,d slots (allowed: 3)", worst);
            if (print) System.out.println("  " + line); if (worst > 3) fail.add(line); }
        else fail.add("weighted build stuck");
        // 4. connection tracking under churn: 20 backends, 300,000 packets of 30,000 flows, a backend added, one failed, one drained
        Random fr = new Random(1101); List<String> live = names("app-", 20); Balancer lb = new Balancer(live, 65537);
        Map<Long, String> first = new HashMap<>(); long packets = 0, broken = 0, toDead = 0, newFlows = 0, rerouted = 0;
        for (int step = 0; step < 300_000; step++) {
            if (step == 100_000) { live = new ArrayList<>(live); live.add("app-20"); lb.setBackends(live, 65537); }
            if (step == 200_000) { live = new ArrayList<>(live); live.remove("app-7"); lb.setBackends(live, 65537); }
            long flow = fr.nextInt(30_000); String s = lb.route(mix(flow + 1)); packets++;
            String was = first.get(flow);
            if (was == null) { first.put(flow, s); newFlows++; }
            else if (!was.equals(s)) { if (live.contains(was)) broken++; else rerouted++; first.put(flow, s); }
            if (!live.contains(s)) toDead++;
        }
        String ct = String.format("conntrack: %,d packets, %,d flows; flows moved while their backend was alive %,d, moved because it died %,d, packets sent to a dead backend %,d",
            packets, newFlows, broken, rerouted, toDead);
        if (print) System.out.println("  " + ct);
        if (dump != null && bug == Bug.NONE) dump.println("C " + packets + " " + newFlows + " " + broken + " " + rerouted + " " + toDead);
        if (broken + toDead > 0) fail.add(ct);
        return fail;
    }
    static String tableNames(Maglev t) { StringBuilder sb = new StringBuilder(); for (int e : t.entry) sb.append(e < 0 ? "-" : t.names[e].substring(t.names[e].lastIndexOf('-') + 1)).append(' '); return sb.toString().trim().replace(' ', '.'); }

    static void demo() {
        System.out.println("== Demo: m = 13, backends b0, b1, b2 (the paper's size, my hash)");
        List<String> b = List.of("b0", "b1", "b2"); Maglev t = new Maglev(b, null, 13);
        for (int i = 0; i < 3; i++) { StringBuilder p = new StringBuilder(); for (int j = 0; j < 13; j++) p.append(t.slot(i, j)).append(j < 12 ? " " : "");
            System.out.printf("  %s: offset %2d, skip %2d, preference list %s%n", t.names[i], t.offset[i], t.skip[i], p); }
        System.out.println("  table: " + Arrays.toString(t.entry) + "  counts " + Arrays.toString(t.counts()));
        Maglev u = new Maglev(List.of("b0", "b2"), null, 13);
        System.out.println("  without b1: " + Arrays.toString(Arrays.stream(u.entry).map(e -> e == 0 ? 0 : 2).toArray()) + "  (b2 was index 2 above)");
        int moved = 0, needed = 0; for (int s = 0; s < 13; s++) { int x = t.entry[s], y = u.entry[s] == 0 ? 0 : 2; if (x == 1) needed++; else if (x != y) moved++; }
        System.out.println("  slots that had to move (were b1): " + needed + ", other slots moved: " + moved);
        long key = mix(42); System.out.printf("  key 42 -> hash mod 13 = %d -> %s; rendezvous picks %s%n", Long.remainderUnsigned(key, 13), t.lookup(key), hrw(b, key));
    }

    public static void main(String[] args) throws IOException {
        demo();
        if (args.length > 0) dump = new PrintWriter(new FileWriter(args[0]));
        System.out.println("\n== The checks on the correct code");
        List<String> f = runAll(true); System.out.println("  checks: " + (f.isEmpty() ? "all pass" : "FAIL " + f.size()));
        List<String> b = names("10.0.100.", 100); long[] h = disruption(b, b.get(50), 0, 200_000, true);
        System.out.printf("  rendezvous, n 100, remove 10.0.100.50: keys that had to move %,d, other keys moved %,d%n", h[0], h[1]);
        if (dump != null) dump.println("H " + h[0] + " " + h[1]);
        long mm = 0;                                   // modulo: backend list index key mod n; after removing index 50 the list closes up
        for (int k = 0; k < 200_000; k++) { long key = mix(k * 0x9E3779B97F4A7C15L + 7); long before = Long.remainderUnsigned(key, 100), i = Long.remainderUnsigned(key, 99), after = i < 50 ? i : i + 1;
            if (before != after) mm++; }
        System.out.printf("  modulo (key mod n), n 100 -> 99: keys whose backend changed %,d of 200,000 (%.1f%%)%n", mm, mm / 2000.0);
        System.out.println("\n== Planted bugs (each must fail a check)");
        int caught = 0;
        for (Bug x : Bug.values()) { if (x == Bug.NONE) continue; bug = x; List<String> g = runAll(false); bug = Bug.NONE; if (!g.isEmpty()) caught++;
            System.out.printf("  %-27s %s%n", x, g.isEmpty() ? "NOT CAUGHT" : "failed " + g.size() + "; first: " + g.get(0)); }
        System.out.println("  " + caught + "/9 planted bugs caught");
        if (dump != null) dump.close();
    }
}
```

Real output (JDK 21):

```text
== Demo: m = 13, backends b0, b1, b2 (the paper's size, my hash)
  b0: offset  1, skip  9, preference list 1 10 6 2 11 7 3 12 8 4 0 9 5
  b1: offset 11, skip  8, preference list 11 6 1 9 4 12 7 2 10 5 0 8 3
  b2: offset  5, skip  9, preference list 5 1 10 6 2 11 7 3 12 8 4 0 9
  table: [0, 0, 2, 2, 1, 2, 1, 0, 2, 1, 0, 1, 0]  counts [5, 4, 4]
  without b1: [2, 0, 0, 2, 0, 2, 2, 0, 2, 0, 0, 2, 0]  (b2 was index 2 above)
  slots that had to move (were b1): 4, other slots moved: 2
  key 42 -> hash mod 13 = 5 -> b2; rendezvous picks b1

== The checks on the correct code
  exhaustive: 491 tables (m prime 7..61, n 1..m): stuck 0, unfilled 0, counts differing by more than 1: 0, skips not coprime with m: 0, two balancers disagree: 0
  n 10, m 65,537: slots per backend min 6553 max 6554 (ideal 6553.7), unfilled 0; remove 10.0.10.5: keys that had to move 20,080, other keys moved 941 (0.52% of the others)
  n 100, m 65,537: slots per backend min 655 max 656 (ideal 655.4), unfilled 0; remove 10.0.100.50: keys that had to move 1,943, other keys moved 1,111 (0.56% of the others)
  n 1,000, m 65,537: slots per backend min 65 max 66 (ideal 65.5), unfilled 0; remove 10.0.1000.500: keys that had to move 211, other keys moved 1,149 (0.58% of the others)
  weighted: 12 backends with weights 1,2,3,...: largest distance from the weighted share 2 slots (allowed: 3)
  conntrack: 300,000 packets, 29,999 flows; flows moved while their backend was alive 0, moved because it died 1,425, packets sent to a dead backend 0
  checks: all pass
  rendezvous, n 100, remove 10.0.100.50: keys that had to move 1,971, other keys moved 0
  modulo (key mod n), n 100 -> 99: keys whose backend changed 198,017 of 200,000 (99.0%)

== Planted bugs (each must fail a check)
  SKIP_MOD_M                  failed 1; first: exhaustive: 491 tables (m prime 7..61, n 1..m): stuck 145, unfilled 0, counts differing by more than 1: 0, skips not coprime with m: 38, two balancers disagree: 0
  TABLE_NOT_PRIME             failed 4; first: exhaustive: 491 tables (m prime 7..61, n 1..m): stuck 426, unfilled 0, counts differing by more than 1: 0, skips not coprime with m: 58, two balancers disagree: 0
  OVERWRITE_TAKEN_SLOTS       failed 5; first: exhaustive: 491 tables (m prime 7..61, n 1..m): stuck 0, unfilled 0, counts differing by more than 1: 449, skips not coprime with m: 0, two balancers disagree: 0
  BACKEND_ORDER_FROM_INPUT    failed 1; first: exhaustive: 491 tables (m prime 7..61, n 1..m): stuck 0, unfilled 0, counts differing by more than 1: 0, skips not coprime with m: 0, two balancers disagree: 460
  LOOKUP_MOD_N                failed 3; first: n 10, m 65,537: slots per backend min 6553 max 6554 (ideal 6553.7), unfilled 0; remove 10.0.10.5: keys that had to move 19,860, other keys moved 159,852 (88.74% of the others)
  FILL_ONE_BACKEND_AT_A_TIME  failed 5; first: exhaustive: 491 tables (m prime 7..61, n 1..m): stuck 0, unfilled 0, counts differing by more than 1: 391, skips not coprime with m: 0, two balancers disagree: 0
  WEIGHT_IGNORED              failed 1; first: weighted: 12 backends with weights 1,2,3,...: largest distance from the weighted share 2,731 slots (allowed: 3)
  NO_CONNTRACK                failed 1; first: conntrack: 300,000 packets, 29,999 flows; flows moved while their backend was alive 1,507, moved because it died 1,369, packets sent to a dead backend 0
  CONNTRACK_KEEPS_DEAD        failed 1; first: conntrack: 300,000 packets, 29,999 flows; flows moved while their backend was alive 0, moved because it died 0, packets sent to a dead backend 4,898
  9/9 planted bugs caught
```

**The independent check in Python (`xcheck.py`):**
```python
# Independent check of MaglevLab's dump in Python: its own FNV-1a + splitmix64 hash, its own Maglev table builder written from
# the paper's pseudocode (preference lists made in full, then filled turn by turn), rendezvous hashing with numpy, and a
# replay of the connection-tracking world with its own copy of java.util.Random's 48-bit generator.
import sys, numpy as np
M64 = (1 << 64) - 1
def mix(z):
    z = ((z ^ (z >> 30)) * 0xbf58476d1ce4e5b9) & M64; z = ((z ^ (z >> 27)) * 0x94d049bb133111eb) & M64; return z ^ (z >> 31)
def h(s, seed):
    x = 0xcbf29ce484222325 ^ seed
    for b in s.encode(): x = ((x ^ b) * 0x100000001b3) & M64
    return mix(x)
def maglev(names, m, weights=None):
    order = sorted(range(len(names)), key=lambda i: names[i]); nm = [names[i] for i in order]
    w = [1] * len(nm) if weights is None else [weights[i] for i in order]
    pref = [[(h(x, 1) % m + j * (h(x, 2) % (m - 1) + 1)) % m for j in range(m)] for x in nm]   # whole preference lists
    table = [None] * m; nxt = [0] * len(nm); filled = 0
    while filled < m:
        for i in range(len(nm)):
            for _ in range(w[i]):
                if filled == m: break
                while table[pref[i][nxt[i]]] is not None: nxt[i] += 1
                table[pref[i][nxt[i]]] = nm[i]; nxt[i] += 1; filled += 1
    return table
def maglev_big(names, m):        # the same algorithm without storing whole preference lists (m = 65,537 would be too big for 1,000 lists)
    nm = sorted(names); off = [h(x, 1) % m for x in nm]; sk = [h(x, 2) % (m - 1) + 1 for x in nm]
    table = [None] * m; nxt = [0] * len(nm); filled = 0
    while filled < m:
        for i in range(len(nm)):
            if filled == m: break
            c = (off[i] + nxt[i] * sk[i]) % m
            while table[c] is not None: nxt[i] += 1; c = (off[i] + nxt[i] * sk[i]) % m
            table[c] = nm[i]; nxt[i] += 1; filled += 1
    return table
KEYS = [mix((k * 0x9E3779B97F4A7C15 + 7) & M64) for k in range(200_000)]
out = []; ok = True
lines = open(sys.argv[1]).read().split('\n')
t_ok = t_n = 0
for l in lines:
    if l.startswith('T '):
        _, m, names, tab = l.split(' '); names = names.split(','); m = int(m)
        mine = '.'.join(x[x.rindex('-') + 1:] for x in maglev(names, m)); t_n += 1; t_ok += mine == tab
out.append(f'small tables rebuilt from whole preference lists: {t_ok}/{t_n} equal'); ok &= t_ok == t_n
for l in lines:
    if l.startswith('D '):
        _, _, n, need, moved, mn, mx, unf = l.split(' '); n = int(n)
        b = [f'10.0.{n}.{i}' for i in range(n)]; gone = b[n // 2]; t1 = maglev_big(b, 65537); t2 = maglev_big([x for x in b if x != gone], 65537)
        cnt = {}; [cnt.__setitem__(x, cnt.get(x, 0) + 1) for x in t1]
        nd = sum(1 for k in KEYS if t1[k % 65537] == gone); mv = sum(1 for k in KEYS if t1[k % 65537] != gone and t1[k % 65537] != t2[k % 65537])
        mine = [nd, mv, min(cnt.values()), max(cnt.values()), sum(1 for x in t1 if x is None)]
        same = mine == [int(need), int(moved), int(mn), int(mx), int(unf)]; ok &= same
        out.append(f'n {n}: had to move {nd:,}, others moved {mv:,}, slots {min(cnt.values())}..{max(cnt.values())}: {"equal" if same else "DIFFERENT"}')
    if l.startswith('W '):
        wn = [f'w{i}' for i in range(12)]
        # weighted build with incremental preference (same algorithm as maglev(), without whole lists)
        nm = sorted(wn); w = [1 + int(x[1:]) % 3 for x in nm]; off = [h(x, 1) % 65537 for x in nm]; sk = [h(x, 2) % 65536 + 1 for x in nm]
        table = [None] * 65537; nxt = [0] * 12; filled = 0
        while filled < 65537:
            for i in range(12):
                for _ in range(w[i]):
                    if filled == 65537: break
                    c = (off[i] + nxt[i] * sk[i]) % 65537
                    while table[c] is not None: nxt[i] += 1; c = (off[i] + nxt[i] * sk[i]) % 65537
                    table[c] = i; nxt[i] += 1; filled += 1
        mine = ','.join(str(table.count(i)) for i in range(12)); same = mine == l[2:]; ok &= same
        out.append(f'weighted counts {mine}: {"equal" if same else "DIFFERENT"}')
    if l.startswith('H '):
        b = [f'10.0.100.{i}' for i in range(100)]; hb = np.array([h(x, 3) for x in b], dtype=np.uint64); keys = np.array(KEYS, dtype=np.uint64)
        def mixv(z):
            z = (z ^ (z >> np.uint64(30))) * np.uint64(0xbf58476d1ce4e5b9); z = (z ^ (z >> np.uint64(27))) * np.uint64(0x94d049bb133111eb); return z ^ (z >> np.uint64(31))
        with np.errstate(over='ignore'): v = mixv(keys[:, None] ^ hb[None, :])
        before = v.argmax(axis=1); v2 = v.copy(); v2[:, 50] = 0; after = v2.argmax(axis=1)
        nd = int((before == 50).sum()); mv = int(((before != 50) & (before != after)).sum())
        same = [nd, mv] == [int(x) for x in l.split()[1:]]; ok &= same
        out.append(f'rendezvous n 100: had to move {nd:,}, others moved {mv}: {"equal" if same else "DIFFERENT"}')
    if l.startswith('C '):
        seed = (1101 ^ 0x5DEECE66D) & ((1 << 48) - 1)
        def next_int(bound):              # java.util.Random.nextInt(bound) for a bound that is not a power of 2
            global seed
            while True:
                seed = (seed * 0x5DEECE66D + 0xB) & ((1 << 48) - 1); bits = seed >> 17; val = bits % bound
                if bits - val + (bound - 1) < (1 << 31): return val
        live = [f'app-{i}' for i in range(20)]; tab = maglev_big(live, 65537); conn = {}; first = {}; pk = nf = br = rr = dead = 0
        for step in range(300_000):
            if step == 100_000: live = live + ['app-20']; tab = maglev_big(live, 65537)
            if step == 200_000: live = [x for x in live if x != 'app-7']; tab = maglev_big(live, 65537); conn = {f: s for f, s in conn.items() if s in live}
            flow = next_int(30_000); key = mix(flow + 1)
            s = conn.get(key)
            if s is None: s = tab[key % 65537]; conn[key] = s
            pk += 1; was = first.get(flow)
            if was is None: first[flow] = s; nf += 1
            elif was != s:
                if was in live: br += 1
                else: rr += 1
                first[flow] = s
            if s not in live: dead += 1
        same = [pk, nf, br, rr, dead] == [int(x) for x in l.split()[1:]]; ok &= same
        out.append(f'conntrack replay: packets {pk:,}, flows {nf:,}, moved while alive {br}, moved because dead {rr:,}, to dead {dead}: {"equal" if same else "DIFFERENT"}')
print('\n'.join(out)); print('all equal to the lab:', ok)
```

Its output on the lab's dump:

```text
small tables rebuilt from whole preference lists: 491/491 equal
n 10: had to move 20,080, others moved 941, slots 6553..6554: equal
n 100: had to move 1,943, others moved 1,111, slots 655..656: equal
n 1000: had to move 211, others moved 1,149, slots 65..66: equal
weighted counts 2731,5462,5462,8193,8193,2731,5462,8193,2730,5460,8190,2730: equal
conntrack replay: packets 300,000, flows 29,999, moved while alive 0, moved because dead 1,425, to dead 0: equal
rendezvous n 100: had to move 1,971, others moved 0: equal
all equal to the lab: True
```

## 8. How the built-in pieces work inside
> **In one line:** unsigned remainders for 64-bit hashes, `String.getBytes(UTF_8)`, a comparator on names, `HashMap` for conntrack, and `Collections.shuffle` for the second balancer.

- **`Long.remainderUnsigned(h, m)`** treats the 64-bit hash as unsigned (0 to 2^64 − 1). `h % m` on a negative `long` gives a negative remainder, which would be an `ArrayIndexOutOfBoundsException` in `table[...]`; `Math.floorMod` would avoid that but gives a different (still valid) slot than the unsigned value Python computes.
- **`String.getBytes(StandardCharsets.UTF_8)`** encodes the name the same way on every machine; `getBytes()` without a charset uses the platform default, which could differ between balancers.
- **`Arrays.sort(idx, Comparator.comparing(backends::get))`** sorts indices by name with `String.compareTo` (UTF-16 code units, lexicographic): `10.0.1.10` sorts before `10.0.1.2`. That's fine: all that matters is that every balancer sorts the same way.
- **`HashMap<Long, String>`** for conntrack: boxed keys, O(1) average; `values().removeIf(...)` walks the whole map once per change, which is fine for changes that happen a few times a minute. Real balancers use a fixed-size, per-CPU, LRU-evicting table.
- **`Collections.shuffle(list, rnd)`** (Fisher–Yates) builds the second balancer's config order.
- **`gcd`** by Euclid's algorithm checks that every skip is coprime with m.

## 9. Dry run: the demo
> **In one line:** m = 13 and 3 backends: three preference lists, five rounds of turns, a 5/4/4 table, and what happens without b1.

1. **Offsets and skips:** b0 starts at 1 and jumps 9 (1, 10, 6, 2, 11, …); b1 starts at 11 and jumps 8 (11, 6, 1, 9, 4, …); b2 starts at 5 and jumps 9 (5, 1, 10, 6, 2, …). Each list visits all 13 slots.
2. **Round 1:** b0 takes 1, b1 takes 11, b2 takes 5.
3. **Round 2:** b0 takes 10; b1 takes 6; b2's next choices 1, 10 and 6 are taken, so it takes 2.
4. **Round 3:** b0 skips 6, 2, 11 and takes 7; b1 skips 1, takes 9; b2 skips 11, 7, takes 3.
5. **Round 4:** b0 takes 12; b1 takes 4; b2 takes 8.
6. **Round 5:** b0 takes 0, the last free slot. Table `[0, 0, 2, 2, 1, 2, 1, 0, 2, 1, 0, 1, 0]`: b0 has 5 slots, b1 and b2 have 4.
7. **Without b1:** b0 and b2 alternate turns on the same lists; b1's 4 slots had to move, and **2 other slots** (0 and 2) changed too, because b2 now reaches slot 0 before b0 does and b0 takes slot 2 earlier. That's Maglev's small, non-zero extra disruption.
8. **Key 42:** its hash mod 13 is 5, and slot 5 is b2. Rendezvous picks b1 for the same key: the two schemes are different functions; what matters is that each is the same on every balancer.

## 10. Sizes and speed, measured
```java
import java.util.*;

// Times MaglevLab's pieces on JDK 21 (best of several rounds inside one run; times change on every run, counts don't).
public class MaglevTimed {
    public static void main(String[] args) {
        int m = 65537;
        for (int n : new int[] { 100, 1000 }) {
            List<String> b = MaglevLab.names("10.1." + n + ".", n); double best = Double.MAX_VALUE; MaglevLab.Maglev t = null;
            for (int round = 0; round < 7; round++) { long s = System.nanoTime(); t = new MaglevLab.Maglev(b, null, m); best = Math.min(best, (System.nanoTime() - s) / 1e6); }
            System.out.printf("build m %,d with %,d backends: %.2f ms (unfilled %d)%n", m, n, best, t.unfilled());
        }
        List<String> b = MaglevLab.names("10.1.100.", 100); MaglevLab.Maglev t = new MaglevLab.Maglev(b, null, m);
        long[] keys = new long[1_000_000]; for (int i = 0; i < keys.length; i++) keys[i] = MaglevLab.mix(i + 12345);
        double tl = Double.MAX_VALUE, th = Double.MAX_VALUE, tc = Double.MAX_VALUE; long sink = 0;
        for (int round = 0; round < 7; round++) { long s = System.nanoTime(); for (long k : keys) sink += t.lookup(k).length(); tl = Math.min(tl, (System.nanoTime() - s) / (double) keys.length); }
        for (int round = 0; round < 3; round++) { long s = System.nanoTime(); for (int i = 0; i < 100_000; i++) sink += MaglevLab.hrw(b, keys[i]).length(); th = Math.min(th, (System.nanoTime() - s) / 100_000.0); }
        HashMap<Long, String> conn = new HashMap<>(); for (int i = 0; i < 100_000; i++) conn.put(keys[i], t.lookup(keys[i]));
        for (int round = 0; round < 7; round++) { long s = System.nanoTime(); for (int i = 0; i < 1_000_000; i++) sink += conn.get(keys[i % 100_000]).length(); tc = Math.min(tc, (System.nanoTime() - s) / 1e6); }
        System.out.printf("lookup in the table: %.1f ns; rendezvous over 100 backends: %.0f ns; conntrack HashMap hit (100,000 flows): %.1f ns%n", tl, th, tc);
        System.out.println("table memory: " + m + " ints = " + (4L * m / 1024) + " KB per load balancer (checksum " + (sink % 7 >= 0) + ")");
    }
}
```

Real output (JDK 21):

```text
build m 65,537 with 100 backends: 3.67 ms (unfilled 0)
build m 65,537 with 1,000 backends: 2.84 ms (unfilled 0)
lookup in the table: 2.5 ns; rendezvous over 100 backends: 2828 ns; conntrack HashMap hit (100,000 flows): 15.5 ns
table memory: 65537 ints = 256 KB per load balancer (checksum true)
```

- **Building** the 65,537-slot table took 2.99–4.27 ms for 100 backends and 2.83–3.06 ms for 1,000 (the 100-backend build is measured first, so its best round also carries some JIT warm-up). A rebuild per health change is cheap.
- **A lookup** in the table: **2.5–2.6 ns**, an array read after a remainder. **Rendezvous** over 100 backends: **2,680–2,828 ns**, because my `hrw` hashes each backend's name again for every key; with the name hashes precomputed it would be about 100 cheap mixes, still O(n) per lookup.
- **A conntrack hit** in a `HashMap` of 100,000 flows: **15.3–16.1 ns**, more than the table read itself, which is why some designs skip conntrack for most traffic and rely on the table's stability.
- **Memory:** 256 KB per table, small enough to keep one per service on every balancer.
- **Disruption** (section 7): Maglev moved 0.52–0.58% of the other keys when one backend went away; rendezvous moved 0; `key mod n` moved 99.0%.

## 11. Extensibility: likely follow-ups
- **Hash ring instead (Day 49):** also near-minimal disruption, but lookups are a binary search over virtual nodes and balance needs many virtual nodes; Maglev trades a little disruption for perfect balance and O(1) lookups.
- **Draining a backend:** set its weight to 0 for new flows (it takes no turns) while conntrack keeps existing ones; remove it when its connections end.
- **Health-check flapping:** rebuild at most every second, with the set of backends healthy for a few checks in a row.
- **Bigger m for very many backends:** keep m ≥ 100 × n so each backend has enough slots for weights to be precise.
- **Consistent conntrack across balancers:** not needed for most flows because every balancer computes the same table; GitHub's GLB and Cloudflare's Unimog go further and store a second-choice backend so a flow can be forwarded to its old backend after a change.
- **IPv6 and QUIC:** hash a connection id instead of the 5-tuple when the client's address can change.

## 12. Common mistakes
- A table size that isn't prime, or a skip that can be 0.
- Building from the config order instead of sorting names.
- Using `h % m` on a signed `long`: negative indices.
- `getBytes()` without a charset: different hashes on balancers with different default charsets.
- Overwriting taken slots or filling one backend at a time.
- Expecting minimal disruption from Maglev: it is small, not zero.
- Forgetting that conntrack must drop dead backends' flows.
- Rebuilding on every health-check flap.

## 13. Every-corner checklist
- [ ] m prime and ≥ 100 × n.
- [ ] skip in 1..m − 1; offset in 0..m − 1.
- [ ] Names sorted (or otherwise canonically ordered) before building.
- [ ] Skip taken slots; one turn per round (w for weight w).
- [ ] Unsigned remainder for 64-bit hashes; UTF-8 bytes.
- [ ] Every slot filled; counts within 1 (or within max weight of the weighted share).
- [ ] Conntrack: hit returns the tracked backend; entries for removed backends dropped.
- [ ] Rebuilds batched; draining by weight 0.
- [ ] Tested: exhaustive small tables, shuffled configs, disruption measured, conntrack under churn.

## 14. Interview questions with answers
1. **Why can many load balancers agree without talking?** Each builds the table from the same sorted backend set with the same hashes, so the tables are identical; a flow hashes to the same slot everywhere.
2. **Why is m prime?** So every skip from 1 to m − 1 is coprime with m and every preference list visits every slot; that guarantees the build finishes and the balance is within 1.
3. **How balanced is it?** Unweighted: each backend has ⌊m/n⌋ or ⌈m/n⌉ slots.
4. **Is Maglev minimal-disruption?** No: a few other slots shift (0.5% of other keys in the lab), but much less than modulo hashing (99%).
5. **Maglev vs rendezvous?** Rendezvous is minimal-disruption but O(n) per lookup; Maglev is O(1) with near-minimal disruption.
6. **Maglev vs a hash ring?** A ring needs many virtual nodes to balance and a binary search per lookup; Maglev balances perfectly with an array read.
7. **What protects existing connections when the table changes?** Conntrack; and the table's stability for flows that move between balancers.
8. **How do you weight backends?** Give a backend w turns per round; it gets about w times the slots.
9. **How do you drain a backend?** Weight 0 for new flows, keep conntrack entries until connections end.
10. **What's the cost of a rebuild?** About O(m log m) on average (each slot is claimed once; skipping taken slots grows near the end, as in coupon collecting): a few milliseconds for 65,537 slots (section 10).

## 15. Scenario-based questions
1. **"After a deploy, 1% of connections reset whenever a backend is added."** Conntrack missing or too small (evicting live flows), or flows moving between balancers that have different tables (config order not sorted, or a rollout where balancers have different backend sets for a while).
2. **"One backend gets twice the traffic of the others."** Check m (too small, so slots are coarse), weights, and whether the flow hash spreads (a bad 5-tuple hash concentrates keys).
3. **"A backend is failing health checks every few seconds."** Damp it: require several consecutive results before changing the set; rebuild at most once a second.
4. **"We have 5,000 backends."** Raise m to a prime around 500,000 or more; the table is 2 MB, still fine.
5. **"Packets still reach a backend we removed."** Conntrack entries weren't dropped, or one balancer didn't get the update; check the config version on every balancer.

## 16. Quick revision
- offset = h1 mod m, skip = h2 mod (m − 1) + 1, m prime; preference = offset + j·skip mod m.
- Sort names; take turns claiming the next free preferred slot; weights = turns.
- Lookup = table[hash mod m]: one array read.
- Balance within 1; disruption small (0.5%), not zero; modulo moves 99%, rendezvous 0.
- Conntrack keeps live flows, forgets dead backends.
