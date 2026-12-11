# Day 111: Design an IP Routing Table With Longest-Prefix Match (given a destination address, find the **most specific** route among a million prefixes like `10.1.2.0/24`, in **tens of nanoseconds**, with routes added and removed all the time, and never be wrong at the edges: `/0`, `/32`, host bits, and addresses above `128.0.0.0`)

**Goal:**
- Design the core of a router's or a cloud VPC's forwarding table:
  - **CIDR prefixes** (`address/length`), parsed and **normalised** (host bits cleared), with a next hop each.
  - **Longest-prefix match (LPM):** among all prefixes that contain the address, the one with the largest length wins.
  - Four structures behind one `Table` interface, so you can compare them: a **linear** list, a **binary trie** (one node per bit), a **multibit trie** with strides 8-8-8-8 and **controlled prefix expansion**, and **one hash map per prefix length**.
  - A **truth** written a different way (unsigned address ranges in `long` arithmetic) to check them all.
- Get the edge cases right: Java's `-1 << 32` is `-1`, not `0`; addresses above `127.255.255.255` are negative `int`s; a route given with host bits set (`10.1.2.77/24`) must be stored as `10.1.2.0/24`; adding the same prefix twice replaces it; removing a prefix must not remove the longer ones under it; in an expanded table a shorter prefix must never overwrite a longer one, and a removal must hand the slots back to the next-longest prefix.
- Know what interviewers probe: why longest wins, why a trie, how many memory reads a lookup costs, what controlled prefix expansion trades, and how real routers do it (DIR-24-8, LC-tries, TCAM).
- Ready for: "Implement longest-prefix match", "Design a routing table", "Design the route lookup in a VPC / API gateway / firewall", "Binary trie vs multibit trie vs hashing", "How do you match an IP against a list of CIDR blocks quickly?".

**Run:** `javac RouteLab.java && java RouteLab` on JDK 21 (about 25 s: a worked example, a mini world of 6,000 random add/remove operations checked after every one, a big world of 10,000 internet-like prefixes, then 9 planted bugs each re-run). The timed part uses the lab's classes: `javac RouteLab.java RouteTimed.java && java RouteTimed`.

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. What I say about real routers and the internet routing table (about a million IPv4 prefixes, `/24` as the longest prefix most networks accept, DIR-24-8, Linux's LC-trie, TCAM chips) is as I know it from papers and public documentation, not checked on the box.
- `RouteLab` printed the same output on 6 runs (md5 `7f1afae8`), and the pasted output is a 7th.
- **Checks inside the lab:**
  - **The truth:** every route kept as an unsigned range `[lo, hi]` in `long` arithmetic (host bits cleared with `%`, not with masks), scanned longest first. It shares no code with the four structures and has no planted bugs.
  - **Mini world:** 20 random sequences of 300 operations each (65% add with a random next hop, 35% remove, often of a prefix that isn't there) over 60 prefixes of length 0 to 12 per sequence, half of them written with host bits set. After **every** operation, the prefix's first and last address and the addresses just outside it are looked up, plus 16 random ones; every 25 operations, all 4,096 values of the top 12 bits. Every structure's answer must equal the truth.
  - **Big world:** a default route plus 10,000 prefixes shaped like the internet table (half `/24`, 30% `/17`–`/23`, 10% `/16`, a few shorter and longer) inside 40 random first bytes; 10,000 lookups (half random, half inside a known prefix) plus the edges of 1,000 prefixes; then 4,000 removals and 500 removals of prefixes that mostly don't exist, and the same lookups again.
  - **9 planted bugs** must each produce wrong lookups.
- **Checked by a separate program:** `java RouteLab FILE` dumps the big world's routes and every lookup with the truth's answer, before and after the removals; `xcheck.py` parses every route with Python's `ipaddress` module in strict mode (a route with host bits set would raise), takes the netmasks from `ipaddress` rather than from shifts, and recomputes every lookup.
- **What I changed after a run:**
  - The first full run stopped with an `ArrayIndexOutOfBoundsException` inside the multibit trie during the `NO_NORMALIZE` bug run: a prefix with host bits set expanded past slot 255. The correct code was fine (all four structures agreed with the truth); I made the router count an exception in `add` or `remove` as a failure of that structure, so a crashing bug is reported instead of stopping the lab.
  - That run took 70 s, and the next 98 s, mostly in the truth's scan; I changed the truth from "scan all, keep the longest" to "sorted longest first, stop at the first match" (still a separate formulation), halved the big world (20,000 → 10,000 prefixes, 8,000 → 4,000 removals, lookups halved), and stopped comparing bug names with `equals` in the hottest loop. The numbers in this note are from the smaller world.
  - `xcheck.py` agreed on its first run.

**What you'll be able to do after this:**
- Write longest-prefix match three ways from memory, with the edge cases.
- Explain controlled prefix expansion, why a slot remembers its owner's length, and how removal restores the next-longest prefix.
- Choose a structure from the numbers: memory reads per lookup, memory size, and update cost.

---

## 1. Words you need today
> **In one line:** a routing table maps address ranges written as `prefix/length` to next hops, and a lookup picks the matching range with the longest prefix, because a longer prefix is a more specific, smaller range.
>
> **Picture:** delivering a letter. The post office has rules: "anything for India → Mumbai hub", "Tamil Nadu → Chennai hub", "Chennai 600042 → Velachery branch". A letter to 600042 matches all three; the most specific rule wins. The default rule "everything else → international desk" is the `/0` route.

| Word | Meaning |
|---|---|
| **IPv4 address** | A 32-bit number written as four bytes, like `10.1.2.3` |
| **Prefix (CIDR block)** | `address/length`: all addresses whose first `length` bits equal the address's first `length` bits; `10.1.0.0/16` is 10.1.0.0 to 10.1.255.255 |
| **Netmask** | A 32-bit number with `length` ones then zeros (`/16` → 255.255.0.0); `a & mask == prefix` tests membership |
| **Host bits** | The bits after the prefix length; in a stored prefix they must be 0 |
| **Normalise** | Clear the host bits: `10.1.2.77/24` → `10.1.2.0/24` |
| **Next hop** | Where to send the packet: a neighbour router or an interface (a small int here) |
| **Default route** | `0.0.0.0/0`: matches every address, the last resort |
| **Longest-prefix match (LPM)** | Among all matching prefixes, choose the one with the largest length |
| **Binary trie** | A tree where each level tests one bit; a prefix of length L ends at depth L |
| **Multibit trie, stride** | A trie that tests several bits per level (8 here, so 256 children per node) |
| **Controlled prefix expansion** | Writing a prefix whose length isn't a multiple of the stride into every slot it covers (`/12` in the second byte covers 16 slots) |
| **Owner length** | For each expanded slot, the length of the prefix that wrote it, so longer ones win and removals can restore |
| **TCAM** | Ternary content-addressable memory: router hardware that compares an address against all prefixes at once |

## 2. Requirements
> **In one line:** add, remove and look up routes; always the longest match; fast lookups; correct at every edge.

**Functional:**
- `add(cidr, nextHop)`: insert or replace (same prefix = replace the next hop). Host bits are cleared first.
- `remove(cidr)`: delete exactly that prefix; longer and shorter prefixes stay. Removing a missing prefix does nothing.
- `lookup(address)`: the next hop of the longest matching prefix, or "none" (−1) when nothing matches and there's no default.

**Non-functional:**
- **Correct at the edges:** `/0`, `/32`, the first and last address of a range, addresses ≥ 128.0.0.0 (negative as Java `int`s).
- **Fast lookups:** a router forwards millions of packets a second; lookups should take a handful of memory reads.
- **Updates while serving:** internet routes change many times a second; an update shouldn't rebuild the table.
- **Memory:** about a million IPv4 prefixes in the global table (from memory); the structure should fit comfortably.

## 3. Entities and responsibilities
> **In one line:** a mask helper, four tables behind one interface, a truth, and a router facade that normalises and keeps them in step.

| Class / method | Responsibility |
|---|---|
| `mask(len)`, `ip(a)`, `parseIp(s)` | netmask with the `len == 0` case; print and parse dotted addresses |
| `Table` | `add`, `remove`, `lookup`, `name` |
| `Linear` | a list of `{addr, len, hop}`; lookup scans all |
| `BinaryTrie` | one node per bit; route stored where its prefix ends; prunes empty nodes on remove |
| `Multibit` | 8-8-8-8 nodes with `hop[256]`, `own[256]`, `child[256]` and a map of the routes stored at the node; the default route separately |
| `HashPerLength` | 33 `HashMap`s; lookup from the longest non-empty length down |
| `Truth` | unsigned ranges in `long`, sorted longest first |
| `Router` | parse, normalise, apply to all four and the truth; `check(a)` counts wrong answers and crashes |

## 4. The flow
> **In one line:** normalise on the way in; at lookup, walk from the top bits down and remember the last route you passed.

```text
add(addr, len, hop):     addr = addr & mask(len)            mask(0) = 0  (not -1 << 32, which is -1 in Java)
                         linear:  replace if (addr, len) exists, else append
                         trie:    walk len bits from the top, creating nodes; mark the node (has = true, hop)
                         multibit: level = (len - 1) / 8; bits in that node k = len - 8*level (1..8)
                                   base = byte at that level; the prefix covers slots base .. base + 2^(8-k) - 1
                                   for each slot: if own[slot] <= k: own[slot] = k, hop[slot] = hop   (never overwrite a longer one)
                         hash:    maps[len].put(addr, hop)

lookup(a):               trie:     best = root's route; for each bit: go down; if the node has a route, best = it
                         multibit: best = default; for level 0..3: c = byte(a, level); if own[c] >= 0: best = hop[c]; go to child[c]
                         hash:     for len = 32 down to 0 (skipping empty maps): if maps[len] has (a & mask(len)): return it

remove(addr, len):       trie:     unmark; then delete nodes upward while they have no route and no children
                         multibit: for each covered slot whose own == k: hand it to the longest remaining route at this node that covers it
```

**Why a trie gives the longest match:** every prefix that contains `a` lies on the single path from the root following `a`'s bits, at depth equal to its length. Walking down and remembering the **last** route seen gives the deepest one, which is the longest.

**Why controlled prefix expansion works:** with 8 bits per node, a `/12` route fixes the first byte and 4 bits of the second. Every second-byte value that starts with those 4 bits (16 values) must lead to that route unless a longer route says otherwise; writing it into all 16 slots means a lookup reads one slot per level, at most 4 reads in total.

## 5. APIs
```java
interface Table {
    void add(int addr, int len, int hop);        // addr already normalised; same (addr, len) replaces
    boolean remove(int addr, int len);           // true if it was there
    int lookup(int a);                           // next hop, or -1
}
final class Router {
    void add(String cidr, int hop);              // "10.1.2.77/24" is stored as 10.1.2.0/24
    void remove(String cidr);
}
```
- **Addresses are `int`s** (4 bytes, no objects); print them with `>>>` so the top byte is 0..255.
- **Normalise in one place** (the router), so no structure ever sees host bits.
- **A real API would validate** the length (0..32) and the dotted form; the lab's inputs are generated, so it only normalises.

## 6. The key design decisions
> **In one line:** special-case `/0`, normalise once, replace duplicates, remember the deepest match, prune carefully, use unsigned shifts, never let a shorter prefix overwrite a longer one, restore on removal, and search lengths from the longest down.

1. **`mask(0)` must be 0.** Java shifts an `int` by the low 5 bits of the count, so `-1 << 32` is `-1 << 0` = `-1`, a `/32` mask. `MASK_SHIFT_32` used `-1 << (32 - len)` for every length: the default route matched only `0.0.0.0`, and the linear list and the hash maps gave **7,225** wrong answers in the mini world and **9,718** in the big world (both tries don't use masks and stayed right).
2. **Normalise.** `NO_NORMALIZE` stored `10.1.2.77/24` with its host bits: the linear list and the hash maps never matched it (**504,697** wrong lookups in the mini world), and the multibit trie expanded it from the wrong slot (**343,031**, including crashes). The big world's prefixes were generated already normalised, so it saw nothing: one reason the mini world writes half its prefixes with host bits set.
3. **The same prefix twice replaces it.** `DUPLICATE_ADD_APPENDS` kept both copies in the linear list: lookups returned the older next hop, and a remove deleted only one copy (**930,969** wrong).
4. **Remember the deepest match, don't stop at the first.** `FIRST_MATCH_NOT_LONGEST` returned the first route on the trie path (the shortest): **1,038,460** wrong, every lookup where a longer route existed.
5. **Prune only empty leaves.** `REMOVE_PRUNES_SHARED` cut the removed node off its parent even when longer routes hung below it: **872,840** wrong in the mini world, **5,694** in the big one.
6. **Unsigned shifts for indexes.** `SIGNED_SHIFT` took the first byte with `a >> 24`: for addresses from 128.0.0.0 up that is negative, and the multibit trie threw `ArrayIndexOutOfBoundsException` (**554,024** failures). Bit tests like `a >> (31 - i) & 1` happen to work with either shift because of the `& 1`; indexes don't.
7. **A shorter prefix never overwrites a longer one in an expanded node.** `EXPANSION_OVERWRITES_LONGER` let a `/9` added after a `/12` take back the `/12`'s 16 slots: **839,153** wrong.
8. **A removal restores the next-longest prefix.** `REMOVE_EXPANSION_CLEARS` emptied the slots of a removed `/12` even where a `/10` at the same node still covered them: **105,631** wrong in the mini world and **655** in the big world (the weakest catch, because it needs two nested prefixes ending in the same node).
9. **Hash per length: from the longest length down.** `HASH_ORDER_SHORT_FIRST` returned the shortest match: as wrong as bug 4.

## 7. The full program
```java
import java.util.*;
import java.io.*;

// An IP routing table with longest-prefix match: four structures behind one interface, checked against a "truth" written
// a different way (address ranges in long arithmetic). IPv4 only; next hops are small ints, -1 means "no route".
public class RouteLab {
    static String BUG = "";
    static boolean bug(String b) { return BUG == b; }                         // the names are string literals, so == is enough and costs nothing in hot loops

    // the netmask for a prefix length; Java shifts an int by (n mod 32), so -1 << 32 is -1, not 0: length 0 needs its own case
    static boolean maskBug;                                                    // set with BUG; read in the hottest loop
    static int mask(int len) { return maskBug ? -1 << (32 - len) : len == 0 ? 0 : -1 << (32 - len); }
    static String ip(int a) { return (a >>> 24) + "." + (a >>> 16 & 255) + "." + (a >>> 8 & 255) + "." + (a & 255); }
    static int parseIp(String s) { String[] p = s.split("\\."); int a = 0; for (String x : p) a = a << 8 | Integer.parseInt(x); return a; }

    interface Table { void add(int addr, int len, int hop); boolean remove(int addr, int len); int lookup(int a); String name(); }

    // 1. Linear: a list of (addr, len, hop); lookup scans everything and keeps the longest match
    static final class Linear implements Table {
        final List<int[]> e = new ArrayList<>();
        public String name() { return "linear"; }
        public void add(int addr, int len, int hop) {
            if (!bug("DUPLICATE_ADD_APPENDS")) for (int[] x : e) if (x[0] == addr && x[1] == len) { x[2] = hop; return; }
            e.add(new int[] { addr, len, hop });
        }
        public boolean remove(int addr, int len) {
            for (Iterator<int[]> it = e.iterator(); it.hasNext();) { int[] x = it.next(); if (x[0] == addr && x[1] == len) { it.remove(); return true; } }
            return false;
        }
        public int lookup(int a) {
            int best = -1, bestLen = -1;
            for (int[] x : e) if ((a & mask(x[1])) == x[0] && x[1] > bestLen) { best = x[2]; bestLen = x[1]; }
            return best;
        }
    }

    // 2. Binary trie: one node per bit, a route stored at the node where its prefix ends
    static final class BinaryTrie implements Table {
        static final class Node { final Node[] c = new Node[2]; boolean has; int hop; }
        final Node root = new Node(); int nodes = 1;
        public String name() { return "binary trie"; }
        static int bit(int a, int i) { return a >>> (31 - i) & 1; }              // bit i counted from the left (i = 0 is the top bit)
        public void add(int addr, int len, int hop) {
            Node n = root;
            for (int i = 0; i < len; i++) { int b = bit(addr, i); if (n.c[b] == null) { n.c[b] = new Node(); nodes++; } n = n.c[b]; }
            n.has = true; n.hop = hop;
        }
        public boolean remove(int addr, int len) {
            Node[] path = new Node[len + 1]; Node n = root; path[0] = n;
            for (int i = 0; i < len; i++) { n = n.c[bit(addr, i)]; if (n == null) return false; path[i + 1] = n; }
            if (!n.has) return false;
            n.has = false;
            for (int i = len; i > 0; i--) {                                    // prune nodes that hold nothing and lead nowhere
                Node x = path[i];
                if (!bug("REMOVE_PRUNES_SHARED") && (x.has || x.c[0] != null || x.c[1] != null)) break;
                if (bug("REMOVE_PRUNES_SHARED") && x.has) break;
                path[i - 1].c[bit(addr, i - 1)] = null; nodes--;
                if (bug("REMOVE_PRUNES_SHARED")) break;
            }
            return true;
        }
        public int lookup(int a) {
            Node n = root; int best = n.has ? n.hop : -1;
            for (int i = 0; i < 32 && n != null; i++) {
                if (bug("FIRST_MATCH_NOT_LONGEST") && best >= 0) return best;
                n = n.c[bit(a, i)];
                if (n != null && n.has) best = n.hop;
            }
            return best;
        }
    }

    // 3. Multibit trie, strides 8-8-8-8: each node has 256 slots; a prefix whose length isn't a multiple of 8 is expanded
    //    to every slot it covers (controlled prefix expansion). A slot remembers the length of the prefix that owns it, so a
    //    shorter prefix never overwrites a longer one, and a removal hands the slot to the next-longest prefix at that node.
    static final class Multibit implements Table {
        static final class Node { final int[] hop = new int[256], own = new int[256]; final Node[] child = new Node[256]; final Map<Long, Integer> routes = new HashMap<>();
            Node() { Arrays.fill(own, -1); } }
        final Node root = new Node(); int nodes = 1; boolean hasDef; int defHop;
        public String name() { return "multibit 8-8-8-8"; }
        int top(int a) { return bug("SIGNED_SHIFT") ? a >> 24 : a >>> 24; }    // the first byte as 0..255
        int chunk(int a, int level) { return level == 0 ? top(a) : a >>> (24 - 8 * level) & 255; }
        Node nodeFor(int addr, int level, boolean create) {
            Node n = root;
            for (int l = 0; l < level; l++) {
                int c = chunk(addr, l);
                if (n.child[c] == null) { if (!create) return null; n.child[c] = new Node(); nodes++; }
                n = n.child[c];
            }
            return n;
        }
        public void add(int addr, int len, int hop) {
            if (len == 0) { hasDef = true; defHop = hop; return; }
            int level = (len - 1) / 8, inNode = len - 8 * level;                // inNode = 1..8 bits of the prefix inside this node
            Node n = nodeFor(addr, level, true);
            int base = chunk(addr, level), span = 1 << (8 - inNode);
            n.routes.put((long) base << 8 | inNode, hop);
            for (int s = base; s < base + span; s++)
                if (bug("EXPANSION_OVERWRITES_LONGER") || n.own[s] <= inNode) { n.own[s] = inNode; n.hop[s] = hop; }
        }
        public boolean remove(int addr, int len) {
            if (len == 0) { boolean had = hasDef; hasDef = false; return had; }
            int level = (len - 1) / 8, inNode = len - 8 * level;
            Node n = nodeFor(addr, level, false); if (n == null) return false;
            int base = chunk(addr, level), span = 1 << (8 - inNode);
            if (n.routes.remove((long) base << 8 | inNode) == null) return false;
            for (int s = base; s < base + span; s++) {
                if (n.own[s] != inNode) continue;                                // a longer prefix owns this slot: leave it
                n.own[s] = -1; n.hop[s] = 0;
                if (bug("REMOVE_EXPANSION_CLEARS")) continue;
                for (int l = inNode - 1; l >= 1; l--) {                         // the next-longest prefix at this node that covers s
                    Integer h = n.routes.get((long) (s & (-1 << (8 - l)) & 255) << 8 | l);
                    if (h != null) { n.own[s] = l; n.hop[s] = h; break; }
                }
            }
            return true;
        }
        public int lookup(int a) {
            int best = hasDef ? defHop : -1; Node n = root;
            for (int level = 0; level < 4 && n != null; level++) {
                int c = chunk(a, level);
                if (n.own[c] >= 0) best = n.hop[c];
                n = n.child[c];
            }
            return best;
        }
    }

    // 4. One hash map per length: look up a & mask(len) from the longest non-empty length down
    static final class HashPerLength implements Table {
        @SuppressWarnings("unchecked") final HashMap<Integer, Integer>[] m = new HashMap[33];
        HashPerLength() { for (int i = 0; i <= 32; i++) m[i] = new HashMap<>(); }
        public String name() { return "hash per length"; }
        public void add(int addr, int len, int hop) { m[len].put(addr, hop); }
        public boolean remove(int addr, int len) { return m[len].remove(addr) != null; }
        public int lookup(int a) {
            for (int k = 0; k <= 32; k++) {
                int len = bug("HASH_ORDER_SHORT_FIRST") ? k : 32 - k;
                if (m[len].isEmpty()) continue;
                Integer h = m[len].get(a & mask(len)); if (h != null) return h;
            }
            return -1;
        }
    }

    // the truth: each route as an unsigned range [lo, hi] in long arithmetic, scanned longest first; never has a planted bug
    static final class Truth {
        final Map<Long, Integer> routes = new HashMap<>();                     // key: lo << 6 | len
        long[] lo = new long[0], hi = new long[0]; int[] hop = new int[0]; boolean dirty;
        void add(long start, int len, int h) { routes.put(start << 6 | len, h); dirty = true; }
        void remove(long start, int len) { if (routes.remove(start << 6 | len) != null) dirty = true; }
        void rebuild() {
            List<Map.Entry<Long, Integer>> es = new ArrayList<>(routes.entrySet());
            es.sort((x, y) -> Long.compare(y.getKey() & 63, x.getKey() & 63));   // longest prefix first
            int n = es.size(); lo = new long[n]; hi = new long[n]; hop = new int[n];
            for (int i = 0; i < n; i++) { long k = es.get(i).getKey(); int len = (int) (k & 63); lo[i] = k >>> 6; hi[i] = lo[i] + (1L << (32 - len)) - 1; hop[i] = es.get(i).getValue(); }
            dirty = false;
        }
        int lookup(int addr) {
            if (dirty) rebuild();
            long a = addr & 0xFFFFFFFFL;
            for (int i = 0; i < lo.length; i++) if (lo[i] <= a && a <= hi[i]) return hop[i];
            return -1;
        }
    }
    static long rangeStart(int addr, int len) { long a = addr & 0xFFFFFFFFL; return a - a % (1L << (32 - len)); }   // host bits cleared, the long way

    // the router facade: parse "a.b.c.d/len", clear the host bits, and keep every structure in step
    static final class Router {
        final List<Table> tables = List.of(new Linear(), new BinaryTrie(), new Multibit(), new HashPerLength()); final Truth truth = new Truth();
        void add(int addr, int len, int hop) {
            int a = bug("NO_NORMALIZE") ? addr : addr & mask(len);
            for (int i = 0; i < 4; i++) try { tables.get(i).add(a, len, hop); } catch (RuntimeException e) { crashed[i]++; }
            truth.add(rangeStart(addr, len), len, hop);
        }
        void remove(int addr, int len) {
            int a = bug("NO_NORMALIZE") ? addr : addr & mask(len);
            for (int i = 0; i < 4; i++) try { tables.get(i).remove(a, len); } catch (RuntimeException e) { crashed[i]++; }
            truth.remove(rangeStart(addr, len), len);
        }
        void add(String cidr, int hop) { String[] p = cidr.split("/"); add(parseIp(p[0]), Integer.parseInt(p[1]), hop); }
        void remove(String cidr) { String[] p = cidr.split("/"); remove(parseIp(p[0]), Integer.parseInt(p[1])); }
        int[] wrong = new int[4], crashed = new int[4]; long checked;   // crashed: add/remove threw (counted with the wrong lookups)
        void check(int a) {
            int want = truth.lookup(a); checked++;
            for (int i = 0; i < 4; i++) { int got; try { got = tables.get(i).lookup(a); } catch (RuntimeException e) { got = -2; } if (got != want) wrong[i]++; }
        }
    }

    static void demo() {
        Router r = new Router(); String[] hopName = { "A", "B", "C", "D", "E", "F", "G", "H" };
        String[][] routes = { { "0.0.0.0/0", "0" }, { "10.0.0.0/8", "1" }, { "10.1.0.0/16", "2" }, { "10.1.2.0/24", "3" }, { "10.1.2.3/32", "4" }, { "192.168.0.0/16", "5" }, { "172.16.0.0/12", "7" } };
        System.out.println("demo routes: 0.0.0.0/0 -> A, 10.0.0.0/8 -> B, 10.1.0.0/16 -> C, 10.1.2.0/24 -> D, 10.1.2.3/32 -> E, 192.168.0.0/16 -> F, 172.16.0.0/12 -> H");
        for (String[] x : routes) r.add(x[0], Integer.parseInt(x[1]));
        String[] probes = { "10.1.2.3", "10.1.2.4", "10.1.3.1", "10.2.0.1", "11.0.0.1", "172.31.255.255", "172.32.0.0", "192.168.255.255", "200.1.1.1" };
        Runnable show = () -> {
            StringBuilder sb = new StringBuilder("  ");
            for (String p : probes) {
                int a = parseIp(p), want = r.truth.lookup(a); StringBuilder all = new StringBuilder();
                for (Table t : r.tables) if (t.lookup(a) != want) all.append(" (").append(t.name()).append(" disagrees!)");
                sb.append(p).append(" -> ").append(want < 0 ? "none" : hopName[want]).append(all).append(";  ");
            }
            System.out.println(sb.toString().trim());
        };
        show.run();
        Multibit mb = (Multibit) r.tables.get(2); int slots = 0; for (int s = 0; s < 256; s++) if (mb.root.child[172] != null && mb.root.child[172].own[s] >= 0) slots++;
        System.out.printf("multibit: 172.16.0.0/12 is 4 bits into the second byte, so it fills %d of 256 slots in node [172] (172.16 to 172.31); nodes in use %d; binary trie nodes %d%n",
            slots, mb.nodes, ((BinaryTrie) r.tables.get(1)).nodes);
        System.out.println("remove 10.1.0.0/16, add 10.1.2.77/24 -> G (host bits set: stored as 10.1.2.0/24, replacing D), remove 0.0.0.0/0:");
        r.remove("10.1.0.0/16"); r.add("10.1.2.77/24", 6); r.remove("0.0.0.0/0");
        show.run();
        System.out.printf("mask(0) = %d, mask(8) = %s, mask(32) = %s; but -1 << 32 = %d (Java shifts an int by n mod 32)%n", mask(0), ip(mask(8)), ip(mask(32)), -1 << (32 - 0) );
    }

    // mini world: prefixes of length 0..12 (often with host bits set), random add/remove sequences, checked after every operation
    static void mini(Router r, long seed) {
        Random rnd = new Random(seed); int[][] pool = new int[60][];
        for (int i = 0; i < pool.length; i++) { int len = rnd.nextInt(13); int a = rnd.nextInt(); if (rnd.nextDouble() < 0.5) a &= len == 0 ? 0 : -1 << (32 - len); pool[i] = new int[] { a, len }; }
        for (int op = 1; op <= 300; op++) {
            int[] p = pool[rnd.nextInt(pool.length)];
            if (rnd.nextDouble() < 0.65) r.add(p[0], p[1], rnd.nextInt(64)); else r.remove(p[0], p[1]);
            long lo = rangeStart(p[0], p[1]), hi = lo + (1L << (32 - p[1])) - 1;
            for (long x : new long[] { lo, hi, lo - 1, hi + 1 }) r.check((int) x);
            for (int k = 0; k < 16; k++) r.check(rnd.nextInt());
            if (op % 25 == 0) for (int v = 0; v < 4096; v++) r.check(v << 20 | (int) ((v * 2654435761L) & 0xFFFFF));
        }
    }

    // big world: 10,000 BGP-like prefixes, then 4,000 removed
    static int[] bgpPrefix(Random rnd, int[] tops) {
        double x = rnd.nextDouble();
        int len = x < 0.01 ? 8 : x < 0.05 ? 9 + rnd.nextInt(7) : x < 0.15 ? 16 : x < 0.45 ? 17 + rnd.nextInt(7) : x < 0.95 ? 24 : 25 + rnd.nextInt(8);
        int a = tops[rnd.nextInt(tops.length)] << 24 | rnd.nextInt(1 << 24);
        return new int[] { a & mask(len), len };
    }
    static List<int[]> big(Router r, long seed, PrintWriter dump) {
        Random rnd = new Random(seed); int[] tops = new int[40]; for (int i = 0; i < 40; i++) tops[i] = 1 + rnd.nextInt(223);
        List<int[]> added = new ArrayList<>(); r.add(0, 0, 63);
        while (added.size() < 10_000) { int[] p = bgpPrefix(rnd, tops); int hop = rnd.nextInt(63); r.add(p[0], p[1], hop); added.add(new int[] { p[0], p[1], hop }); }
        int[] phase = new int[2];
        for (int ph = 0; ph < 2; ph++) {
            if (ph == 1) {
                for (int k = 0; k < 4_000; k++) { int[] p = added.get(rnd.nextInt(added.size())); r.remove(p[0], p[1]); }
                for (int k = 0; k < 500; k++) { int[] p = bgpPrefix(rnd, tops); r.remove(p[0], p[1]); }           // most of these were never added
            }
            if (dump != null) { dump.println("ROUTES " + r.truth.routes.size()); for (Map.Entry<Long, Integer> e : r.truth.routes.entrySet()) dump.println((e.getKey() >>> 6) + "/" + (e.getKey() & 63) + " " + e.getValue()); }
            for (int k = 0; k < 10_000; k++) {
                int a = k % 2 == 0 ? rnd.nextInt() : added.get(rnd.nextInt(added.size()))[0] | rnd.nextInt(256);
                r.check(a); phase[ph]++;
                if (dump != null) dump.println("Q " + (a & 0xFFFFFFFFL) + " " + r.truth.lookup(a));
            }
            for (int[] p : added.subList(0, 1_000)) { long lo = rangeStart(p[0], p[1]); r.check((int) lo); r.check((int) (lo + (1L << (32 - p[1])) - 1)); r.check((int) (lo - 1)); }
        }
        return added;
    }

    static String row(String label, Router r) {
        StringBuilder sb = new StringBuilder(String.format("%s: %,d lookups checked; wrong:", label, r.checked));
        for (int i = 0; i < 4; i++) sb.append(String.format(" %s %,d%s", r.tables.get(i).name(), r.wrong[i] + r.crashed[i], i < 3 ? "," : ""));
        return sb.toString();
    }
    static int[] runAll(boolean print, PrintWriter dump) {
        Router m = new Router(); for (int s = 0; s < 20; s++) mini(m, 11100 + s);
        Router b = new Router(); big(b, 11199, dump);
        if (print) {
            System.out.println(row("mini world (20 sequences x 300 operations, prefixes /0 to /12)", m));
            System.out.println(row("big world (10,000 prefixes, then 4,000 removals)", b));
            BinaryTrie bt = (BinaryTrie) b.tables.get(1); Multibit mb = (Multibit) b.tables.get(2); HashPerLength hp = (HashPerLength) b.tables.get(3);
            int entries = 0, used = 0; for (HashMap<Integer, Integer> x : hp.m) { entries += x.size(); if (!x.isEmpty()) used++; }
            System.out.printf("big world sizes after the removals: %,d routes; binary trie %,d nodes; multibit %,d nodes x 256 slots; hash per length %,d entries in %d non-empty lengths%n",
                b.truth.routes.size(), bt.nodes, mb.nodes, entries, used);
        }
        int[] w = new int[8]; for (int i = 0; i < 4; i++) { w[i] = m.wrong[i] + m.crashed[i]; w[4 + i] = b.wrong[i] + b.crashed[i]; }
        return w;
    }

    public static void main(String[] args) throws IOException {
        demo();
        System.out.println();
        PrintWriter dump = args.length > 0 ? new PrintWriter(new FileWriter(args[0])) : null;
        int[] ok = runAll(true, dump);
        if (dump != null) dump.close();
        boolean pass = Arrays.stream(ok).allMatch(x -> x == 0);
        System.out.println("all structures agree with the truth: " + (pass ? "yes" : "NO"));
        String[] bugs = { "MASK_SHIFT_32", "NO_NORMALIZE", "DUPLICATE_ADD_APPENDS", "FIRST_MATCH_NOT_LONGEST", "REMOVE_PRUNES_SHARED", "SIGNED_SHIFT",
                          "EXPANSION_OVERWRITES_LONGER", "REMOVE_EXPANSION_CLEARS", "HASH_ORDER_SHORT_FIRST" };
        String[] names = { "linear", "binary trie", "multibit", "hash/len" };
        System.out.println("\nplanted bugs (wrong lookups per structure, mini world | big world):");
        int caught = 0;
        for (String bg : bugs) {
            BUG = bg; maskBug = bg == "MASK_SHIFT_32"; int[] w = runAll(false, null); BUG = ""; maskBug = false;
            StringBuilder sb = new StringBuilder(); boolean any = false;
            for (int i = 0; i < 4; i++) { if (w[i] + w[4 + i] > 0) any = true; sb.append(String.format("%s %,d | %,d; ", names[i], w[i], w[4 + i])); }
            if (any) caught++;
            System.out.printf("  %-28s %s-> %s%n", bg, sb, any ? "caught" : "NOT CAUGHT");
        }
        System.out.printf("%d/%d planted bugs caught%n", caught, bugs.length);
    }
}
```

Real output (JDK 21):

```text
demo routes: 0.0.0.0/0 -> A, 10.0.0.0/8 -> B, 10.1.0.0/16 -> C, 10.1.2.0/24 -> D, 10.1.2.3/32 -> E, 192.168.0.0/16 -> F, 172.16.0.0/12 -> H
10.1.2.3 -> E;  10.1.2.4 -> D;  10.1.3.1 -> C;  10.2.0.1 -> B;  11.0.0.1 -> A;  172.31.255.255 -> H;  172.32.0.0 -> A;  192.168.255.255 -> F;  200.1.1.1 -> A;
multibit: 172.16.0.0/12 is 4 bits into the second byte, so it fills 16 of 256 slots in node [172] (172.16 to 172.31); nodes in use 6; binary trie nodes 60
remove 10.1.0.0/16, add 10.1.2.77/24 -> G (host bits set: stored as 10.1.2.0/24, replacing D), remove 0.0.0.0/0:
10.1.2.3 -> E;  10.1.2.4 -> G;  10.1.3.1 -> B;  10.2.0.1 -> B;  11.0.0.1 -> none;  172.31.255.255 -> H;  172.32.0.0 -> none;  192.168.255.255 -> F;  200.1.1.1 -> none;
mask(0) = 0, mask(8) = 255.0.0.0, mask(32) = 255.255.255.255; but -1 << 32 = -1 (Java shifts an int by n mod 32)

mini world (20 sequences x 300 operations, prefixes /0 to /12): 1,103,040 lookups checked; wrong: linear 0, binary trie 0, multibit 8-8-8-8 0, hash per length 0
big world (10,000 prefixes, then 4,000 removals): 26,000 lookups checked; wrong: linear 0, binary trie 0, multibit 8-8-8-8 0, hash per length 0
big world sizes after the removals: 6,552 routes; binary trie 50,368 nodes; multibit 6,235 nodes x 256 slots; hash per length 6,552 entries in 26 non-empty lengths
all structures agree with the truth: yes

planted bugs (wrong lookups per structure, mini world | big world):
  MASK_SHIFT_32                linear 7,225 | 9,718; binary trie 0 | 0; multibit 0 | 0; hash/len 7,225 | 9,718; -> caught
  NO_NORMALIZE                 linear 504,697 | 0; binary trie 0 | 0; multibit 343,031 | 0; hash/len 504,697 | 0; -> caught
  DUPLICATE_ADD_APPENDS        linear 930,969 | 2,155; binary trie 0 | 0; multibit 0 | 0; hash/len 0 | 0; -> caught
  FIRST_MATCH_NOT_LONGEST      linear 0 | 0; binary trie 1,038,460 | 16,282; multibit 0 | 0; hash/len 0 | 0; -> caught
  REMOVE_PRUNES_SHARED         linear 0 | 0; binary trie 872,840 | 5,694; multibit 0 | 0; hash/len 0 | 0; -> caught
  SIGNED_SHIFT                 linear 0 | 0; binary trie 0 | 0; multibit 554,024 | 14,845; hash/len 0 | 0; -> caught
  EXPANSION_OVERWRITES_LONGER  linear 0 | 0; binary trie 0 | 0; multibit 839,153 | 2,272; hash/len 0 | 0; -> caught
  REMOVE_EXPANSION_CLEARS      linear 0 | 0; binary trie 0 | 0; multibit 105,631 | 655; hash/len 0 | 0; -> caught
  HASH_ORDER_SHORT_FIRST       linear 0 | 0; binary trie 0 | 0; multibit 0 | 0; hash/len 1,038,460 | 16,282; -> caught
9/9 planted bugs caught
```

**The independent check:**

```python
# Independent check of RouteLab's big world in Python: every dumped route is parsed by the ipaddress module with strict=True
# (so a route with host bits set would raise), netmasks come from ipaddress too (not from shifts), and each dumped lookup is
# recomputed as "the matching network with the largest prefixlen" and compared with the answer Java printed.
import ipaddress, sys
nm = [int(ipaddress.IPv4Network(f'0.0.0.0/{p}').netmask) for p in range(33)]
phase = -1; tables = []; qs = []
for line in open(sys.argv[1]):
    w = line.split()
    if w[0] == 'ROUTES': phase += 1; tables.append({}); qs.append([]); continue
    if w[0] == 'Q': qs[phase].append((int(w[1]), int(w[2]))); continue
    net = ipaddress.IPv4Network((int(w[0].split('/')[0]), int(w[0].split('/')[1])), strict=True)
    tables[phase].setdefault(net.prefixlen, {})[int(net.network_address)] = int(w[1])
allok = True
for ph in range(len(tables)):
    t = tables[ph]; lens = sorted(t, reverse=True); bad = 0; hits = {}
    for a, want in qs[ph]:
        got = -1
        for p in lens:
            h = t[p].get(a & nm[p])
            if h is not None: got = h; hits[p] = hits.get(p, 0) + 1; break
        bad += got != want
    allok &= bad == 0
    n = sum(len(v) for v in t.values())
    print(f'phase {ph}: {n:,} routes (all strict networks), {len(qs[ph]):,} lookups, differences {bad}; answered by /0: {hits.get(0, 0):,}, by /24: {hits.get(24, 0):,}, by longer than /24: {sum(v for k, v in hits.items() if k > 24):,}')
print('all equal:', allok)
```

```text
phase 0: 9,840 routes (all strict networks), 10,000 lookups, differences 0; answered by /0: 4,230, by /24: 2,462, by longer than /24: 71
phase 1: 6,552 routes (all strict networks), 10,000 lookups, differences 0; answered by /0: 4,987, by /24: 1,699, by longer than /24: 44
all equal: True
```

- All 20,000 dumped lookups agree with Python, and every dumped route is a strict network (no host bits).
- The default route answered 4,230 and then 4,987 of the 10,000 lookups in each phase: most of the random half, because 40 first bytes cover only a small part of the address space.

## 8. How the built-in pieces work inside
| Built-in | What it does inside | Cost |
|---|---|---|
| `a << n`, `a >> n`, `a >>> n` on `int` | The CPU shifts by `n & 31` (JLS 15.19); `>>` copies the sign bit, `>>>` fills with zeros | 1 instruction |
| `a & 0xFFFFFFFFL` | Widens to `long` without the sign: the unsigned value 0..4,294,967,295 | 1–2 instructions |
| `Integer.toUnsignedLong(a)` / `Integer.compareUnsigned` | The library versions of the same trick | O(1) |
| `HashMap<Integer, Integer>.get` | Boxes the key (`Integer.valueOf`, cached only for −128..127), hashes, follows the bucket | O(1) average, plus an allocation |
| `Arrays.fill(own, -1)` | A simple loop (often vectorised by the JIT) | O(n) |
| `ArrayList.iterator().remove()` | Shifts the tail left with `System.arraycopy` | O(n) |
| `new Node[256]` | An array object: 16-byte header + 4 bytes per reference (compressed oops) | about 1 KB |
| `List.sort` with a comparator | TimSort (stable) | O(n log n) |

## 9. Dry run: the demo
1. **The table:** `/0` → A, `10/8` → B, `10.1/16` → C, `10.1.2/24` → D, `10.1.2.3/32` → E, `192.168/16` → F, `172.16/12` → H.
2. **`10.1.2.3`** matches `/0`, `/8`, `/16`, `/24` and `/32`: the trie walk passes all five and keeps the last, **E**.
3. **`10.1.2.4`** matches up to the `/24`: **D**. **`10.1.3.1`**: **C**. **`10.2.0.1`**: **B**. **`11.0.0.1`**: only the default, **A**.
4. **`172.31.255.255`** is the last address of `172.16.0.0/12` (172.16.0.0 to 172.31.255.255): **H**. One address later, **`172.32.0.0`**, falls outside: **A**. In the multibit trie the `/12` filled **16 of 256 slots** in the node under 172 (second bytes 16 to 31).
5. **`192.168.255.255`** → **F**; **`200.1.1.1`** (a negative `int` in Java) → **A**, with every structure agreeing.
6. **Changes:** remove `10.1/16`; add `10.1.2.77/24` → G (host bits cleared, so it **replaces** D); remove the default.
7. **After:** `10.1.2.4` → **G**; `10.1.3.1` falls back to **B** (the `/16` is gone, the `/8` is still there); `11.0.0.1`, `172.32.0.0` and `200.1.1.1` → **none**.
8. **The shift trap:** `mask(0)` prints 0 but `-1 << 32` prints −1.

## 10. Sizes and speed, measured
```java
import java.util.*;

// Times lookups in each structure on a BGP-like table of 100,000 prefixes (linear on 1,000, because it scans them all).
public class RouteTimed {
    public static void main(String[] args) {
        Random rnd = new Random(42); int[] tops = new int[40]; for (int i = 0; i < 40; i++) tops[i] = 1 + rnd.nextInt(223);
        List<int[]> ps = new ArrayList<>(); while (ps.size() < 100_000) ps.add(RouteLab.bgpPrefix(rnd, tops));
        int Q = 1 << 20; int[] q = new int[Q]; for (int i = 0; i < Q; i++) q[i] = i % 2 == 0 ? rnd.nextInt() : ps.get(rnd.nextInt(ps.size()))[0] | rnd.nextInt(256);
        RouteLab.Table[] t = { new RouteLab.BinaryTrie(), new RouteLab.Multibit(), new RouteLab.HashPerLength(), new RouteLab.Linear() };
        double[] build = new double[4];
        for (int k = 0; k < 4; k++) {
            long t0 = System.nanoTime(); int n = k == 3 ? 1_000 : ps.size();
            for (int i = 0; i < n; i++) t[k].add(ps.get(i)[0], ps.get(i)[1], i & 63);
            build[k] = (System.nanoTime() - t0) / 1e6;
        }
        long sink = 0; double[] ns = new double[4];
        for (int rep = 0; rep < 6; rep++) for (int k = 0; k < 4; k++) {
            int n = k == 3 ? Q / 64 : Q; long t0 = System.nanoTime();
            for (int i = 0; i < n; i++) sink += t[k].lookup(q[i]);
            if (rep >= 2) ns[k] += (System.nanoTime() - t0) / (double) n / 4;
        }
        int same = 0; for (int i = 0; i < 4096; i++) if (t[0].lookup(q[i]) == t[1].lookup(q[i]) && t[1].lookup(q[i]) == t[2].lookup(q[i])) same++;
        System.out.printf("tries and hash agree on %d of 4096 sampled lookups%n", same);
        System.out.printf("build 100,000 prefixes: binary trie %.0f ms, multibit %.0f ms, hash per length %.0f ms (linear: 1,000 prefixes %.1f ms)%n", build[0], build[1], build[2], build[3]);
        System.out.printf("lookup: binary trie %.0f ns, multibit 8-8-8-8 %.0f ns, hash per length %.0f ns, linear over 1,000 routes %.0f ns%n", ns[0], ns[1], ns[2], ns[3]);
        System.out.printf("nodes: binary trie %,d, multibit %,d (x 256 slots)%n", ((RouteLab.BinaryTrie) t[0]).nodes, ((RouteLab.Multibit) t[1]).nodes);
        if (sink == 42) System.out.println();
    }
}
```

Real output (JDK 21):

```text
tries and hash agree on 4096 of 4096 sampled lookups
build 100,000 prefixes: binary trie 46 ms, multibit 78 ms, hash per length 14 ms (linear: 1,000 prefixes 5.6 ms)
lookup: binary trie 273 ns, multibit 8-8-8-8 59 ns, hash per length 379 ns, linear over 1,000 routes 852 ns
nodes: binary trie 431,615, multibit 14,647 (x 256 slots)
```

- **Multibit is the fastest:** **59–74 ns** per lookup on 100,000 prefixes, because it reads at most 4 slots. The binary trie took **258–372 ns** (up to 32 node hops, each a likely cache miss), and the hash maps **372–397 ns** (up to 26 non-empty lengths, each a boxed `Integer` and a hash). Linear over only 1,000 routes took **814–987 ns**; over a million it would be about a thousand times worse.
- **Builds:** 100,000 prefixes in **46–62 ms** (binary trie), **78–110 ms** (multibit, which writes expanded slots) and **14–22 ms** (hash maps).
- **Memory, estimated from the object layout (not measured):** the binary trie had **431,615 nodes**, each about 24 bytes plus a 24-byte child array: about 20 MB. The multibit trie had **14,647 nodes**, each three 256-entry arrays (`hop`, `own`, `child`: about 3 KB) plus its map: about 45–50 MB. Multibit spends memory to save reads; real designs shrink it with bitmaps (Tree Bitmap, Poptrie, from memory).
- **DIR-24-8 (from memory):** one table of 2^24 entries indexed by the top 24 bits (32 MB with 2-byte entries), plus small second-level tables for the few longer prefixes; most lookups are **one memory read**. It's the multibit idea with strides 24-8.

## 11. Extensibility: likely follow-ups
- **IPv6:** 128-bit addresses (two `long`s); the same structures, with strides like 16-16-8-8-… and far more nodes; the hash-per-length approach suffers most (129 lengths), so tries win.
- **Path compression (Patricia / LC-trie):** skip chains of single-child nodes in the binary trie; Linux's IPv4 table uses an LC-trie (from memory).
- **Lock-free reads during updates:** build the changed nodes as copies and swap one pointer (copy-on-write), so lookups never see a half-written node (Backend Day 84's `CopyOnWriteArrayList` idea, at node level).
- **Several next hops per prefix (ECMP):** store a small array and pick by a hash of the flow (Day 110's Maglev for the pick).
- **Firewall / security-group matching:** the same LPM for "which rule applies to this address", often with ports too (a 2-D problem).
- **Route aggregation:** merge `10.0.0.0/24` and `10.0.1.0/24` with the same next hop into `10.0.0.0/23` to shrink the table (practice C6).

## 12. Common mistakes
- `-1 << 32` for the `/0` mask (it's −1 in Java).
- Forgetting to clear host bits, or clearing them with a wrong mask.
- `a >> 24` as an array index for the first byte.
- Returning the first match on the trie path instead of the last.
- Removing a prefix by deleting its node with everything under it.
- Expanding a short prefix over slots a longer one owns, or clearing slots on removal instead of restoring the covering prefix.
- Hash per length starting from `/0`.
- Comparing addresses as signed `int`s (`200.1.1.1 < 10.0.0.0` is true for signed ints).
- Printing addresses with `>>` (a negative first byte).

## 13. Every-corner checklist
- [ ] `mask(len)`: `len == 0 ? 0 : -1 << (32 - len)`.
- [ ] Normalise once at the entrance; same prefix twice replaces.
- [ ] Trie lookup remembers the last route on the path; `/0` lives at the root.
- [ ] Trie removal prunes only nodes with no route and no children.
- [ ] `>>>` for indexes and printing; unsigned compares via `long` or `Integer.compareUnsigned`.
- [ ] Multibit: level = (len − 1) / 8, k = len − 8 × level, 2^(8 − k) slots from the base.
- [ ] A slot keeps its owner's length; shorter never overwrites longer.
- [ ] Removal: only slots owned by the removed prefix, handed to the longest remaining prefix at that node.
- [ ] Hash per length: longest first, skip empty lengths.
- [ ] Test the first, last and just-outside addresses of every prefix, `/0`, `/32` and addresses ≥ 128.0.0.0.

## 14. Interview questions with answers
1. **Why does the longest prefix win?** A longer prefix is a smaller, more specific range; routing a customer's `/24` differently from their ISP's `/16` is the whole point.
2. **How does a binary trie find the longest match?** All matching prefixes lie on one root-to-leaf path at depths equal to their lengths; walk the address's bits and keep the last route seen. O(32) steps.
3. **Why use a multibit trie?** Fewer levels: with 8-bit strides at most 4 memory reads instead of 32. The cost is memory (256 slots per node) and expansion on update.
4. **What is controlled prefix expansion?** Writing a prefix into every slot it covers at the node where it ends; each slot remembers the owner's length so longer prefixes win and removals can restore the next-longest.
5. **How would you do it with hash maps?** One map per length, looked up from 32 down (or a binary search over lengths with markers, Waldvogel's scheme, from memory). Simple, but up to 33 probes.
6. **What's DIR-24-8?** A 2^24-entry first table indexed by the top 24 bits plus small second tables for longer prefixes: usually one memory read; the table is big but cheap in DRAM.
7. **What do hardware routers use?** TCAM, which compares all prefixes in parallel and returns the highest-priority (longest) match in one cycle, at a high power and cost (from memory).
8. **How do you handle updates without stopping lookups?** Copy-on-write nodes and an atomic pointer swap, or two tables swapped after a batch.
9. **What edge cases do you test?** `/0`, `/32`, the range ends and just outside, host bits set, duplicates, removal of a missing prefix, nested removals, addresses ≥ 128.0.0.0.
10. **How big is the internet table?** About a million IPv4 prefixes, most of them `/24` (from memory); at 8 bytes a route a list is small, but lookups need a trie or DIR-24-8.

## 15. Scenario-based questions
1. **"Traffic to 200.x addresses is dropped, everything else works."** Look for a signed shift or a signed compare: addresses from 128.0.0.0 up are negative `int`s.
2. **"After deleting a customer's /22, their /24s stopped working."** The removal pruned shared nodes, or cleared expanded slots instead of restoring; test nested removals.
3. **"The default route doesn't work."** Check `mask(0)`.
4. **"A /12 announced after a /9 sometimes routes wrong."** Expansion order: the /9 overwrote the /12's slots, or the /12 never got written because the check compared the wrong lengths.
5. **"We need to match 50,000 CIDR allow-list entries per HTTP request in an API gateway."** A binary or multibit trie built at config load and swapped atomically; one lookup per request in under a microsecond.
6. **"Memory is tight on a small router."** Binary trie with path compression, or a multibit trie with bitmaps instead of full 256-slot arrays.

## 16. Quick revision
- LPM: the matching prefix with the largest length; `/0` is the default.
- `mask(0) = 0` (Java shifts mod 32); normalise once; duplicates replace.
- Binary trie: walk bits, keep the last route; prune only empty leaves.
- Multibit 8-8-8-8: expand into 2^(8 − k) slots, slots remember the owner length, removal restores the next-longest.
- Hash per length: from 32 down. `>>>` for indexes; unsigned compares.
- Speed here: multibit 59–74 ns, binary trie 258–372 ns, hash per length 372–397 ns on 100,000 prefixes.

**Practice:** [day-111-practice-problems.md](day-111-practice-problems.md): 6 change requests with model answers and 6 Java problems (parse and normalise CIDR, longest match on a list, a binary trie with removal, expansion with owner lengths, range to CIDR blocks, and aggregation of sibling prefixes).
