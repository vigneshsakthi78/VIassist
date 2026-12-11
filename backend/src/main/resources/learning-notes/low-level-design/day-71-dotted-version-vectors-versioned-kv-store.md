# Day 71: Design a Versioned Key-Value Store with Dotted Version Vectors (Dynamo-style): Siblings, Causal Contexts and No Lost Updates (how a store that accepts writes on any replica, even during a partition, keeps every write that nobody had read and drops exactly the ones that were overwritten: each version is named by a dot (server, counter) and carries the causal past its writer had read; a get returns every concurrent version plus a context, and a put with that context replaces exactly what was read; anti-entropy merges replicas by dropping only the versions some other version's past covers; 12 tests, 8 planted bugs plus two harmless-looking variants, a model check on 2,000 random runs against each write's true causal history; last writer wins, on the same workloads, silently lost 91.3% of the versions that had to survive; and, timed, 1,000,000 read-modify-writes and key syncs on 3, 5 and 8 servers)

**Goal:**
- Design the **versioning** of a leaderless, multi-writer key-value store (as I know it, Dynamo, Riak and Voldemort work this way): any replica accepts a write, replicas sync later, and the store must never silently lose a write that no one had seen.
- Know what interviewers probe:
  - why timestamps (**last writer wins**) lose writes, even with perfect clocks;
  - what a **version vector** is, and why a vector per *server* that the server increments (the obvious design) creates **false causality** and loses concurrent writes through the same server;
  - why a vector per *client* is correct but grows with the number of clients;
  - what a **dot** adds, and why the **context** a client sends back must be exactly what it read;
  - what **siblings** are, and who resolves them (the application, or a CRDT: Day 66);
  - how **anti-entropy** merges replicas without resurrecting overwritten values.
- Ready for: "Design a shopping cart that never loses an item", "Two users edit the same key on different replicas during a partition; what happens?", "Why not just use timestamps?", "Why did my store resurrect a deleted item?", "How big do the clocks get?".

**Run:** `java VerLab.java` on JDK 21 (about 5 s: the tests, the 8 mutants against the tests and against 2,000 random runs each, the real design, the two harmless variants, and the comparison with last writer wins). The timed part: `javac VerLab.java VerTimed.java && java VerTimed` (about 14 s; its times change every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- The servers are objects in one thread; a "sync" is one server pulling another's versions. There is no network, no hinted handoff, no quorum: those decide *where* a write goes, and this lesson is about *what a replica does with it*.
- What I say about Dynamo, Riak, Voldemort, Cassandra and the dotted-version-vector papers (Preguiça, Baquero and others) is as I know it; none of them ran today.
- `VerLab` printed the same output on 6 runs (md5 `064792b7`), and the pasted output is a 7th; every random choice comes from a seeded `Random`. Its 12 tests passed, all 8 planted bugs (mutants) were killed by the tests, and the real design failed 0 of 2,000 random runs.
- **The model check:**
  - **Each random run:** 2 to 4 servers, 1 or 2 keys, 2 to 6 clients and 20 to 200 steps. A step is a read on its own (15%), a read-modify-write (45%, through the server it read from 4 times in 5), a write with whatever context the client already holds, or none (5%), or a one-way sync between two servers (35%). Then every server syncs with every other, twice round.
  - **The oracle:** every write gets a hidden id, and the oracle records its **true causal past**: every write the client had read (and their pasts) when it wrote. This is ground truth; the store never sees it.
  - **Checked at every read:** no returned version is in another returned version's true past (the store must not show an overwritten value beside the value that overwrote it).
  - **Checked at the end:** every server holds **exactly** the writes that no other write had read: none lost, none resurrected.
- **What I simplified, on purpose:**
  - One thread, so a put or a sync is atomic. A real replica needs a per-key lock or a compare-and-set around read-merge-write.
  - Deletes are not modelled. As I know it, a delete is a put of a tombstone with the context, and tombstones are kept until every replica has seen them.
  - The server's counter per key lives in memory. A real server must persist it (or never reuse a dot after a restart).
- **Things I changed after a run:**
  - **The workload:** in my first random runs, clients wrote with whatever context they held 40% of the time and rarely read first. 2,888 of 3,002 keys ended with siblings, and one read returned 25. That isn't how clients use such a store, so now most writes are read-modify-writes, and those go back to the server they read from 4 times in 5. Every mutant still fails at least 1,846 of the 2,000 runs.
  - **The comparison with last writer wins:** I first divided its losses by the real design's 16,279 surviving versions and got 364.5%. That was wrong: under last writer wins, clients read different things, so the true causal histories differ. Each design is now judged against its own oracle.
  - **The timed program** needed one key's sync on its own, so I split `syncKey` out of `syncFrom`; the output of `VerLab` was the same before and after.

---

## 1. Words you need today
> **In one line:** the vocabulary of keeping every write that nobody had seen.
>
> **Picture:** a family shopping list on the fridge, copied onto three phones that are sometimes offline; two people add items at once, and nobody's item may vanish.

- **Replica (server):** one copy of the data that accepts reads and writes on its own.
- **Concurrent writes:** two writes where neither writer had seen the other's. Neither should win silently.
- **Causal past of a write:** every write its client had read (directly or through what those writes had read) when it wrote.
- **Version vector:** a map server → counter. Vector A covers vector B when every entry of A is at least B's.
- **Dot:** a pair (server, counter) that names one version uniquely; the server that accepted the write picks the next counter.
- **Sibling:** one of several concurrent versions of a key that a replica keeps side by side.
- **Context:** the version vector a get returns; the client sends it back with its next put to say "I have seen exactly this".
- **Anti-entropy:** replicas exchanging versions in the background (and, as I know it, on read: read repair) until they agree.
- **Last writer wins (LWW):** keep only the version with the largest timestamp. Simple, and it loses writes.

## 2. Requirements
> **In one line:** any replica accepts writes; nothing a client didn't see is lost; nothing overwritten comes back.
>
> **Picture:** the fridge list rule: you may cross out only what you read, and every phone ends up with the same list.

**Functional:**
- `get(key)` returns every current version (one, or several siblings) and a context.
- `put(key, context, value)` on any replica replaces exactly the versions covered by the context, and keeps the rest as siblings.
- Replicas merge in the background; after they have all synced, they hold the same versions.
- **No lost update:** a write survives until a write whose client had read it replaces it.
- **No resurrection:** a replaced version never comes back through a merge.

**Non-functional:**
- Available during partitions: a replica never waits for another to accept a write.
- Metadata per version bounded by the number of servers, not clients or writes.
- A put and a merge are O(siblings × servers).

## 3. Entities and responsibilities
> **In one line:** servers hold versions; each version knows its name and what its writer had seen.
>
> **Picture:** each line on the list carries a small stamp: who wrote it down (phone and number) and which earlier lines its writer had in front of them.

| Entity | Responsibility |
|---|---|
| `Sib` | a version: value, dot (`dn`, `dc`), `past` (the context its writer sent), a hidden id and timestamp for the checker |
| `Ctx` | what a get returns: the versions and the context vector (the join of every version's past and dot) |
| `Server` | per key, the list of siblings and a counter; `get`, `put`, `syncFrom`, `syncKey` |
| `covers(vv, s)` | `vv[s.dn] >= s.dc`: the vector has seen the version named by s's dot |
| `Cluster` | servers plus the oracle: each write's true causal past, which client wrote it, and the checks |
| `Factory` | builds a server; mutants and variants override one hook each |

## 4. The flow
> **In one line:** get returns siblings and a context; put drops what the context covers and adds a new dot; merge drops what any version's past covers.
>
> **Picture:** cross out the lines you read, write your line with a fresh stamp; when two phones sync, a line goes only if some other line's stamp says its writer saw it.

```text
get(k) at server S:
    return S's siblings of k, and ctx = join over siblings of (past ∪ dot)
put(k, ctx, value) at server S:
    c   = ++S.counter[k]                       new dot (S, c): unique, never from the context
    drop every sibling whose dot ctx covers    (the client read it)
    add  version(value, dot (S, c), past = ctx)   keep everything else as siblings
S.syncKey(T, k):                                anti-entropy, T's versions into S
    all  = S's siblings ∪ T's siblings, deduplicated by dot
    keep v unless some other w in all has w.past covering v's dot   (w's writer read v)
```

## 5. APIs
> **In one line:** three calls on a server carry the whole design.
>
> **Picture:** read the list, write a line, sync two phones.

```java
Ctx  get(String key)                                        // siblings + context
void put(String key, long[] ctx, String val, int id, long ts) // id and ts are for the checker and for LWW only
void syncFrom(Server other)                                 // merge every key of other into this server
void syncKey(Server other, String key)                      // merge one key
```

## 6. The key design decisions
> **In one line:** the past is what the client read, put and merge drop only covered versions, dots come from the server's own counter, the context is the join, and sync merges.
>
> **Picture:** the fridge-list rules, each learned from an item that vanished or came back.

1. **A new version's past is the client's context, not the server's clock.**
   - The obvious design gives each server a version vector and increments it on every write. That is the same as a past of "everything this server has" (a mutant). Test 3 lost milk: two blind writes through one server, and the second one's clock covered the first, although bob had never seen ann's milk. It also failed tests 6, 10 and 12, and 1,928 of 2,000 random runs.
   - This is **false causality**: the server's history is not the client's. As I know it, early Riak used per-server ("vnode") vector clocks and either lost such writes or, to avoid that, used client ids, which made clocks grow; Riak 2.0 moved to dotted version vectors.
2. **A put drops exactly the versions the client read.** Keeping them (a mutant) failed tests 2, 6 and 12: test 2 returned `[eggs, milk]` after ann overwrote milk with eggs. 1,987 runs failed; the first showed v2 beside v3, which had overwritten it.
3. **Covers is `>=`.** A strict `>` (a mutant) means a context never covers the very version it read. It failed 7 tests and all 2,000 runs: the most damaging one-character bug here.
4. **A merge drops what another version's past covers.** Keeping the union (a mutant) **resurrects** overwritten values: test 7 brought milk back on server 1 after eggs replaced it on server 0. It failed tests 5, 7, 9, 11 and 12, and 1,994 runs.
5. **The dot's counter is the server's own, never the context's + 1.** The subtlest bug (a mutant): it only shows when a client writes through a server with a context that hasn't seen that server's latest write. Then two different versions get the same dot, and the merge (which deduplicates by dot) keeps one. Test 10 lost milk; tests 10 and 12 failed, and 1,846 runs, the fewest of the eight.
6. **The context is the join of every sibling's past and dot.** The first sibling's only (a mutant) means resolving siblings replaces just one of them: tests 5, 9 and 12, and 1,983 runs.
7. **Sync merges; it never replaces.** Copying the other replica's list (a mutant) wipes out this replica's concurrent writes: 6 tests and all 2,000 runs. Test 4 ended with `[milk]` on both servers; eggs was gone.
8. **The new version stores the context as its past.** With an empty past (a mutant) the put still drops the versions it read *on this server*, but nothing tells the other replicas that they were replaced, so they come back on the next sync: tests 5, 7, 9, 11 and 12, and 1,994 runs.
9. **Harmless here: one counter per server for all keys, and a counter of max(own, context) + 1** (section 7). A server's dots for a key only need to be unique and increasing, and a shared counter keeps both. The context never holds a larger entry for a server than that server's own counter, so taking the max changes nothing. In a real server that lost its counter in a crash, the max would help a little, but not enough: it must persist the counter.

## 7. The full program
> **In one line:** versions, servers, the oracle, tests, mutants, model check, harmless variants and the comparison, in one file.
>
> **Picture:** the family's fridge list, replayed through 2,000 chaotic weeks with a referee who knows who saw what.

```java
import java.util.*;

public class VerLab {                                                           // a Dynamo-style replicated store with dotted version vectors; 12 tests, 8 mutants, a model check against true causality
    static final class Sib {                                                    // one version of a key: its value, the dot (server, counter) that names it, and the causal past its writer had read
        final String val; final int id, dn; final long dc; final long[] past; final long ts;
        Sib(String val, int id, int dn, long dc, long[] past, long ts) { this.val = val; this.id = id; this.dn = dn; this.dc = dc; this.past = past; this.ts = ts; }
    }
    record Ctx(long[] vv, List<Sib> sibs) {                                     // what a get returns: the values, and the context to send back with the next put
        List<String> vals() { List<String> v = new ArrayList<>(); for (Sib s : sibs) v.add(s.val); Collections.sort(v); return v; }
    }
    static class Server {
        final int me, n; final Map<String, List<Sib>> data = new TreeMap<>(); final Map<String, Long> counter = new HashMap<>();
        Server(int me, int n) { this.me = me; this.n = n; }
        // ---- hooks the mutants and variants override ----
        boolean covers(long[] vv, Sib s) { return vv[s.dn] >= s.dc; }           // vv has seen the version named by s's dot
        long nextCounter(String k, long[] ctx) { long c = counter.getOrDefault(k, 0L) + 1; counter.put(k, c); return c; }
        long[] pastFor(String k, long[] ctx) { return ctx.clone(); }            // the new version follows exactly what the client read
        boolean pruneOnPut() { return true; }
        boolean pruneOnMerge() { return true; }
        boolean replaceOnSync() { return false; }
        boolean ctxIsJoin() { return true; }
        boolean lww() { return false; }                                         // a comparison design, not a mutant: last writer wins by timestamp
        // ---- the protocol ----
        List<Sib> sibs(String k) { return data.computeIfAbsent(k, x -> new ArrayList<>()); }
        long[] clock(String k) {                                                // everything this server has seen for k: the join of every version's past and dot
            long[] vv = new long[n]; for (Sib s : sibs(k)) { for (int i = 0; i < n; i++) vv[i] = Math.max(vv[i], s.past[i]); vv[s.dn] = Math.max(vv[s.dn], s.dc); } return vv;
        }
        Ctx get(String k) {
            List<Sib> ss = new ArrayList<>(sibs(k));
            if (ctxIsJoin() || ss.isEmpty()) return new Ctx(clock(k), ss);
            Sib f = ss.get(0); long[] vv = f.past.clone(); vv[f.dn] = Math.max(vv[f.dn], f.dc); return new Ctx(vv, ss);
        }
        void put(String k, long[] ctx, String val, int id, long ts) {
            long c = nextCounter(k, ctx); long[] past = pastFor(k, ctx); Sib nw = new Sib(val, id, me, c, past, ts);
            List<Sib> ss = sibs(k);
            if (lww()) { if (ss.isEmpty() || ss.get(0).ts < ts) { ss.clear(); ss.add(nw); } return; }
            if (pruneOnPut()) ss.removeIf(s -> covers(past, s) || covers(ctx, s));   // drop exactly the versions the client had read
            ss.add(nw);
        }
        void syncFrom(Server o) { for (String k : o.data.keySet()) syncKey(o, k); }   // anti-entropy: pull o's versions of every key and merge
        void syncKey(Server o, String k) {
            List<Sib> mine = sibs(k), theirs = o.sibs(k);
            if (replaceOnSync()) { mine.clear(); mine.addAll(theirs); return; }
            if (lww()) { for (Sib s : theirs) if (mine.isEmpty() || mine.get(0).ts < s.ts) { mine.clear(); mine.add(s); } return; }
            Map<String, Sib> all = new LinkedHashMap<>(); for (Sib s : mine) all.put(s.dn + ":" + s.dc, s); for (Sib s : theirs) all.putIfAbsent(s.dn + ":" + s.dc, s);
            List<Sib> res = new ArrayList<>();
            for (Sib s : all.values()) { boolean dead = false; if (pruneOnMerge()) for (Sib t : all.values()) if (t != s && covers(t.past, s)) { dead = true; break; } if (!dead) res.add(s); }
            mine.clear(); mine.addAll(res);
        }
    }
    interface Factory { Server make(int me, int n); }
    static final Factory REAL = Server::new;
    static final Map<String, Factory> MUTANTS = new LinkedHashMap<>(), HARMLESS = new LinkedHashMap<>();
    static {
        MUTANTS.put("server's own clock as the past", (me, n) -> new Server(me, n) { long[] pastFor(String k, long[] ctx) { long[] v = clock(k); for (int i = 0; i < n; i++) v[i] = Math.max(v[i], ctx[i]); return v; } });
        MUTANTS.put("put keeps the versions it read", (me, n) -> new Server(me, n) { boolean pruneOnPut() { return false; } });
        MUTANTS.put("covers uses > instead of >=", (me, n) -> new Server(me, n) { boolean covers(long[] vv, Sib s) { return vv[s.dn] > s.dc; } });
        MUTANTS.put("merge keeps every version", (me, n) -> new Server(me, n) { boolean pruneOnMerge() { return false; } });
        MUTANTS.put("dot counter from the context + 1", (me, n) -> new Server(me, n) { long nextCounter(String k, long[] ctx) { return ctx[me] + 1; } });
        MUTANTS.put("context from the first version only", (me, n) -> new Server(me, n) { boolean ctxIsJoin() { return false; } });
        MUTANTS.put("sync replaces instead of merging", (me, n) -> new Server(me, n) { boolean replaceOnSync() { return true; } });
        MUTANTS.put("new version stores an empty past", (me, n) -> new Server(me, n) { long[] pastFor(String k, long[] ctx) { return new long[n]; } });
        HARMLESS.put("one counter per server for all keys", (me, n) -> new Server(me, n) { long c; long nextCounter(String k, long[] ctx) { return ++c; } });
        HARMLESS.put("counter = max(own, context) + 1", (me, n) -> new Server(me, n) { long nextCounter(String k, long[] ctx) { long c = Math.max(counter.getOrDefault(k, 0L), ctx[me]) + 1; counter.put(k, c); return c; } });
    }
    static final Factory LWW = (me, n) -> new Server(me, n) { boolean lww() { return true; } };
    static class Cluster {                                                      // servers plus an oracle that knows each write's true causal past
        final Server[] s; final int n; final Map<Integer, Set<Integer>> hist = new HashMap<>(); final Map<Integer, String> keyOf = new HashMap<>(), clientOf = new HashMap<>();
        final Map<String, Ctx> ctx = new HashMap<>(); final Map<String, Set<Integer>> known = new HashMap<>(); int nextId; long ts; String bad; int maxSibs; long reads, writes, syncs;
        Cluster(Factory f, int n) { this.n = n; s = new Server[n]; for (int i = 0; i < n; i++) s[i] = f.make(i, n); }
        List<String> read(String client, int at, String k) {
            Ctx c = s[at].get(k); reads++; ctx.put(client + "/" + k, c); Set<Integer> kn = new HashSet<>();
            for (Sib x : c.sibs()) { kn.add(x.id); kn.addAll(hist.get(x.id)); }
            known.put(client + "/" + k, kn); maxSibs = Math.max(maxSibs, c.sibs().size());
            for (Sib a : c.sibs()) for (Sib b : c.sibs()) if (a != b && hist.get(b.id).contains(a.id) && bad == null) bad = "server " + at + " returned " + a.val + " beside " + b.val + ", which overwrote it";
            return c.vals();
        }
        void write(String client, int at, String k, String val) { write(client, at, k, val, false); }
        void write(String client, int at, String k, String val, boolean blind) {
            int id = ++nextId; writes++; Ctx c = blind ? null : ctx.get(client + "/" + k);
            hist.put(id, blind ? new HashSet<>() : new HashSet<>(known.getOrDefault(client + "/" + k, Set.of()))); keyOf.put(id, k); clientOf.put(id, client);
            s[at].put(k, c == null ? new long[n] : c.vv(), val, id, ++ts);
        }
        void sync(int from, int to) { s[to].syncFrom(s[from]); syncs++; }
        void quiesce() { for (int r = 0; r < 2; r++) for (int a = 0; a < n; a++) for (int b = 0; b < n; b++) if (a != b) sync(a, b); }
        Set<Integer> expected(String k) {                                       // the writes to k that no later write had read: these must all survive, and nothing else
            Set<Integer> m = new TreeSet<>(); for (var e : keyOf.entrySet()) if (e.getValue().equals(k)) m.add(e.getKey());
            for (var e : keyOf.entrySet()) if (e.getValue().equals(k)) m.removeAll(hist.get(e.getKey()));
            return m;
        }
        Set<Integer> ids(int at, String k) { Set<Integer> r = new TreeSet<>(); for (Sib x : s[at].sibs(k)) r.add(x.id); return r; }
        String verify() {                                                       // call after quiesce()
            if (bad != null) return bad;
            for (String k : new TreeSet<>(keyOf.values())) { Set<Integer> e = expected(k);
                for (int i = 0; i < n; i++) { Set<Integer> got = ids(i, k); if (!got.equals(e)) return "key " + k + ": server " + i + " has writes " + got + ", expected " + e; } }
            return null;
        }
        int[] lost() { int l = 0, m = 0; for (String k : new TreeSet<>(keyOf.values())) { Set<Integer> e = expected(k); m += e.size(); e.removeAll(ids(0, k)); l += e.size(); } return new int[] { l, m }; }   // writes that had to survive, and how many silently vanished
    }
    static int passed, failed; static boolean quiet;
    static void expect(String name, boolean ok, String got) { if (ok) passed++; else failed++; if (!quiet) System.out.println("  " + (ok ? "PASS " : "FAIL ") + name + (ok ? "" : "  got: " + got)); }
    static void suite(Factory f) {
        { Cluster c = new Cluster(f, 3); c.write("ann", 0, "cart", "milk"); var v = c.read("ann", 0, "cart");
          expect("1. a put, then a get, returns it", v.equals(List.of("milk")), v.toString()); }
        { Cluster c = new Cluster(f, 3); c.read("ann", 0, "cart"); c.write("ann", 0, "cart", "milk"); c.read("ann", 0, "cart"); c.write("ann", 0, "cart", "eggs"); var v = c.read("ann", 0, "cart");
          expect("2. a put with the context it read overwrites", v.equals(List.of("eggs")), v.toString()); }
        { Cluster c = new Cluster(f, 3); c.write("ann", 0, "cart", "milk", true); c.write("bob", 0, "cart", "eggs", true); var v = c.read("ann", 0, "cart");
          expect("3. two blind writes through one server are siblings", v.equals(List.of("eggs", "milk")), v.toString()); }
        { Cluster c = new Cluster(f, 2); c.write("ann", 0, "cart", "milk"); c.write("bob", 1, "cart", "eggs"); c.sync(0, 1); c.sync(1, 0); var v0 = c.read("x", 0, "cart"); var v1 = c.read("x", 1, "cart");
          expect("4. concurrent writes on two servers meet as siblings", v0.equals(List.of("eggs", "milk")) && v1.equals(v0), v0 + " " + v1); }
        { Cluster c = new Cluster(f, 2); c.write("ann", 0, "cart", "milk"); c.write("bob", 1, "cart", "eggs"); c.sync(1, 0); c.read("carol", 0, "cart"); c.write("carol", 0, "cart", "eggs+milk"); c.quiesce();
          var v0 = c.read("x", 0, "cart"); var v1 = c.read("x", 1, "cart"); String bad = c.verify();
          expect("5. one put resolves the siblings, on every server", v0.equals(List.of("eggs+milk")) && v1.equals(v0) && bad == null, v0 + " " + v1 + " " + bad); }
        { Cluster c = new Cluster(f, 1); c.write("ann", 0, "cart", "milk"); c.read("ann", 0, "cart"); c.read("bob", 0, "cart"); c.write("bob", 0, "cart", "eggs"); c.write("ann", 0, "cart", "bread"); var v = c.read("x", 0, "cart");
          expect("6. a stale context makes a sibling, not an overwrite", v.equals(List.of("bread", "eggs")), v.toString()); }
        { Cluster c = new Cluster(f, 2); c.write("ann", 0, "cart", "milk"); c.sync(0, 1); c.read("ann", 0, "cart"); c.write("ann", 0, "cart", "eggs"); c.sync(0, 1); var v = c.read("x", 1, "cart");
          expect("7. sync doesn't bring back an overwritten value", v.equals(List.of("eggs")), v.toString()); }
        { Cluster c = new Cluster(f, 3); c.write("ann", 0, "cart", "milk"); c.write("bob", 1, "cart", "eggs"); c.write("carol", 2, "cart", "tea"); c.quiesce(); String bad = c.verify(); var v = c.read("x", 2, "cart");
          expect("8. three servers converge on the same three siblings", bad == null && v.equals(List.of("eggs", "milk", "tea")), v + " " + bad); }
        { Cluster c = new Cluster(f, 3); c.write("ann", 0, "cart", "milk"); c.write("bob", 1, "cart", "eggs"); c.write("carol", 2, "cart", "tea"); c.quiesce(); c.read("dan", 1, "cart"); c.write("dan", 1, "cart", "all"); c.quiesce();
          String bad = c.verify(); var v = c.read("x", 0, "cart");
          expect("9. one put with the full context resolves three siblings", bad == null && v.equals(List.of("all")), v + " " + bad); }
        { Cluster c = new Cluster(f, 2); c.write("bob", 1, "cart", "eggs"); c.read("ann", 0, "cart"); c.write("ann", 1, "cart", "milk"); c.sync(1, 0); var v = c.read("x", 0, "cart");
          expect("10. a context from another server doesn't reuse a dot", v.equals(List.of("eggs", "milk")), v.toString()); }
        { Cluster c = new Cluster(f, 3); c.write("ann", 0, "cart", "milk"); c.quiesce(); c.read("ann", 1, "cart"); c.write("ann", 2, "cart", "eggs"); c.quiesce(); String bad = c.verify(); var v = c.read("x", 0, "cart");
          expect("11. read through one server, write through another", bad == null && v.equals(List.of("eggs")), v + " " + bad); }
        { String bad = randomRun(f, 71_071, null);
          expect("12. a busy cluster, fixed seed, checked against true causality", bad == null, String.valueOf(bad)); }
    }
    static Cluster last;
    static String randomRun(Factory f, long seed, long[] st) {
        Random r = new Random(seed); int n = 2 + r.nextInt(3), keys = 1 + r.nextInt(2), clients = 2 + r.nextInt(5), steps = 20 + r.nextInt(181);
        Cluster c = new Cluster(f, n); last = c;
        for (int i = 0; i < steps; i++) {
            double op = r.nextDouble(); String cl = "c" + r.nextInt(clients), k = "k" + r.nextInt(keys); int at = r.nextInt(n);
            if (op < 0.15) c.read(cl, at, k);                                   // a read on its own: the client may write later with this context, by then stale
            else if (op < 0.60) { c.read(cl, at, k); c.write(cl, r.nextInt(5) == 0 ? r.nextInt(n) : at, k, "v" + (c.nextId + 1), false); }   // read-modify-write; 1 in 5 through a random server
            else if (op < 0.65) c.write(cl, at, k, "v" + (c.nextId + 1), r.nextInt(3) == 0);   // a write with whatever context the client holds, or none
            else { int b = r.nextInt(n - 1); if (b >= at) b++; c.sync(at, b); }
        }
        c.quiesce(); String bad = c.verify();
        if (st != null) {
            int fin = 0, multi = 0; for (String k : new TreeSet<>(c.keyOf.values())) { int z = c.s[0].sibs(k).size(); fin += z; if (z > 1) multi++; }
            st[0]++; st[1] += n; st[2] += c.writes; st[3] += c.reads; st[4] += c.syncs; st[5] = Math.max(st[5], c.maxSibs); st[6] += fin; st[7] += multi; st[8] += c.keyOf.values().stream().distinct().count();
        }
        return bad;
    }
    static int failsOf(Factory f) { int ps = passed, fl = failed; passed = failed = 0; suite(f); int fails = failed; passed = ps; failed = fl; return fails; }
    public static void main(String[] a) {
        System.out.println("real design, 12 tests:"); suite(REAL); System.out.println("  " + passed + " passed, " + failed + " failed");
        System.out.println("mutants (each must fail at least one test):"); quiet = true; int killed = 0; StringBuilder alone = new StringBuilder();
        for (var mu : MUTANTS.entrySet()) {
            int fails = failsOf(mu.getValue()); if (fails > 0) killed++;
            System.out.printf("  %-38s %s%n", mu.getKey(), fails > 0 ? "killed by " + fails + " test" + (fails > 1 ? "s" : "") : "SURVIVED");
            int bad = 0; String first = null; for (long sd = 1; sd <= 2_000; sd++) { String v = randomRun(mu.getValue(), sd, null); if (v != null) { bad++; if (first == null) first = "seed " + sd + ": " + v; } }
            alone.append(String.format("  %-38s fails %,5d of 2,000 random runs; first: %s%n", mu.getKey(), bad, first == null ? "-" : first));
        }
        System.out.println("  " + killed + "/" + MUTANTS.size() + " mutants killed");
        System.out.println("random runs (2-4 servers, 1-2 keys, 2-6 clients, 20-200 steps: reads, read-modify-writes, writes with a stale or no context, one-way syncs, then full sync), checked against true causality:"); System.out.print(alone);
        long[] st = new long[9]; int realBad = 0; for (long sd = 1; sd <= 2_000; sd++) { String v = randomRun(REAL, sd, st); if (v != null) { realBad++; System.out.println("  seed " + sd + ": " + v); } }
        System.out.println("  real design                            fails " + realBad + " of 2,000 random runs");
        System.out.printf("  what the 2,000 runs exercised: %,d servers, %,d writes, %,d reads, %,d syncs; up to %d siblings in one read; at the end %,d surviving versions, %,d of %,d keys with siblings%n", st[1], st[2], st[3], st[4], st[5], st[6], st[7], st[8]);
        System.out.println("variants that look like bugs but pass everything (so not counted as mutants):");
        for (var mu : HARMLESS.entrySet()) { int fails = failsOf(mu.getValue()); int bad = 0; for (long sd = 1; sd <= 2_000; sd++) if (randomRun(mu.getValue(), sd, null) != null) bad++;
            System.out.printf("  %-38s %d failing tests, fails %d of 2,000 random runs%n", mu.getKey(), fails, bad); }
        System.out.println("the same 2,000 workloads under other designs:");
        long must = 0, lwwLost = 0, lwwMust = 0, lwwRuns = 0, maxE = 0, sumE = 0, cnt = 0, maxD = 0;
        for (long sd = 1; sd <= 2_000; sd++) {
            randomRun(REAL, sd, null); Cluster c = last;
            for (String k : new TreeSet<>(c.keyOf.values())) for (Sib x : c.s[0].sibs(k)) {
                must++; Set<String> cls = new HashSet<>(); cls.add(c.clientOf.get(x.id)); for (int h : c.hist.get(x.id)) cls.add(c.clientOf.get(h));
                maxE = Math.max(maxE, cls.size()); sumE += cls.size(); cnt++; long d = 0; long[] vv = x.past.clone(); vv[x.dn] = Math.max(vv[x.dn], x.dc); for (long e : vv) if (e > 0) d++; maxD = Math.max(maxD, d);
            }
            randomRun(LWW, sd, null); int[] lm = last.lost(); lwwLost += lm[0]; lwwMust += lm[1]; if (lm[0] > 0) lwwRuns++;
        }
        System.out.printf("  last writer wins (timestamps from one perfect clock): %,d of the %,d versions that had to survive were silently lost (%.1f%%), in %,d of 2,000 runs%n", lwwLost, lwwMust, 100.0 * lwwLost / lwwMust, lwwRuns);
        System.out.printf("  a version vector per client: up to %d entries (mean %.2f) per surviving version; the dotted version vector: up to %d (never more than the servers)%n", maxE, (double) sumE / cnt, maxD);
    }
}
```

Real output (JDK 21):

```text
real design, 12 tests:
  PASS 1. a put, then a get, returns it
  PASS 2. a put with the context it read overwrites
  PASS 3. two blind writes through one server are siblings
  PASS 4. concurrent writes on two servers meet as siblings
  PASS 5. one put resolves the siblings, on every server
  PASS 6. a stale context makes a sibling, not an overwrite
  PASS 7. sync doesn't bring back an overwritten value
  PASS 8. three servers converge on the same three siblings
  PASS 9. one put with the full context resolves three siblings
  PASS 10. a context from another server doesn't reuse a dot
  PASS 11. read through one server, write through another
  PASS 12. a busy cluster, fixed seed, checked against true causality
  12 passed, 0 failed
mutants (each must fail at least one test):
  server's own clock as the past         killed by 4 tests
  put keeps the versions it read         killed by 3 tests
  covers uses > instead of >=            killed by 7 tests
  merge keeps every version              killed by 5 tests
  dot counter from the context + 1       killed by 2 tests
  context from the first version only    killed by 3 tests
  sync replaces instead of merging       killed by 6 tests
  new version stores an empty past       killed by 5 tests
  8/8 mutants killed
random runs (2-4 servers, 1-2 keys, 2-6 clients, 20-200 steps: reads, read-modify-writes, writes with a stale or no context, one-way syncs, then full sync), checked against true causality:
  server's own clock as the past         fails 1,928 of 2,000 random runs; first: seed 1: key k0: server 0 has writes [21, 22], expected [3, 12, 21, 22]
  put keeps the versions it read         fails 1,987 of 2,000 random runs; first: seed 1: server 0 returned v2 beside v3, which overwrote it
  covers uses > instead of >=            fails 2,000 of 2,000 random runs; first: seed 1: server 0 returned v2 beside v3, which overwrote it
  merge keeps every version              fails 1,994 of 2,000 random runs; first: seed 1: server 0 returned v3 beside v6, which overwrote it
  dot counter from the context + 1       fails 1,846 of 2,000 random runs; first: seed 2: key k0: server 0 has writes [64, 65], expected [22, 38, 42, 51, 64, 65]
  context from the first version only    fails 1,983 of 2,000 random runs; first: seed 1: server 0 returned v1 beside v3, which overwrote it
  sync replaces instead of merging       fails 2,000 of 2,000 random runs; first: seed 1: key k0: server 0 has writes [21], expected [1, 5, 6, 8, 9, 10, 11, 12, 16, 21, 22]
  new version stores an empty past       fails 1,994 of 2,000 random runs; first: seed 1: server 0 returned v3 beside v6, which overwrote it
  real design                            fails 0 of 2,000 random runs
  what the 2,000 runs exercised: 6,000 servers, 109,165 writes, 131,267 reads, 103,703 syncs; up to 8 siblings in one read; at the end 6,837 surviving versions, 2,219 of 3,001 keys with siblings
variants that look like bugs but pass everything (so not counted as mutants):
  one counter per server for all keys    0 failing tests, fails 0 of 2,000 random runs
  counter = max(own, context) + 1        0 failing tests, fails 0 of 2,000 random runs
the same 2,000 workloads under other designs:
  last writer wins (timestamps from one perfect clock): 31,515 of the 34,516 versions that had to survive were silently lost (91.3%), in 1,999 of 2,000 runs
  a version vector per client: up to 6 entries (mean 3.71) per surviving version; the dotted version vector: up to 4 (never more than the servers)
```

## 8. How the built-in pieces work inside
> **In one line:** a few JDK collections carry the versions, and their costs are the costs in section 10.
>
> **Picture:** the drawers and labels the fridge list is kept in.

- **`long[]` vectors:** one entry per server; `clone()` copies the context into each new version (8 bytes a server). A real store would encode them compactly, and as I know it, drop zero entries.
- **`TreeMap<String, List<Sib>>`** holds a server's keys, sorted so that `syncFrom` visits keys in the same order on every run (that keeps the output stable). A real store would use its storage engine (Day 53's LSM tree, for example).
- **`ArrayList.removeIf`** drops the covered siblings in one pass: O(siblings).
- **`LinkedHashMap` keyed by `"server:counter"`** deduplicates by dot during a merge and keeps the first-seen order; building those strings is a large part of a merge's cost.
- **`record Ctx`** gives an immutable pair of the vector and the versions.
- **Anonymous subclasses** override one hook each, which turns every mutant into a one-line change.
- **The oracle's `HashSet<Integer>`** per write holds its true causal past; it is the expensive part of the model check, and a real store has nothing like it.

## 9. Dry run of two tests
> **In one line:** trace the two tests that catch the two subtlest bugs.
>
> **Picture:** two people at the fridge, step by step.

**Test 3: two blind writes through one server (3 servers, key `cart`).**

| Step | Server 0's siblings | Why |
|---|---|---|
| ann puts milk, no context | milk (0,1) past [0,0,0] | counter 1 |
| bob puts eggs, no context | milk (0,1), eggs (0,2) past [0,0,0] | [0,0,0] doesn't cover (0,1): 0 < 1, so milk stays |
| get | `[eggs, milk]` | two siblings |

With the server's clock as the past (decision 1), eggs gets past [1,0,0], which covers (0,1), so milk is dropped. Bob never saw milk.

**Test 10: a context from another server (2 servers).**

| Step | Server 1's siblings | Server 0 | Why |
|---|---|---|---|
| bob puts eggs on server 1, no context | eggs (1,1) | – | counter 1 |
| ann reads on server 0 | | – | context [0,0]: server 0 has nothing |
| ann puts milk on server 1 with [0,0] | eggs (1,1), milk (1,2) | – | server 1's own counter is 2; [0,0] covers nothing |
| server 0 syncs from server 1 | | eggs (1,1), milk (1,2) | different dots, so both stay |

With the counter taken as the context's + 1 (decision 5), milk is also (1,1). The merge deduplicates by dot and keeps eggs, so ann's milk is gone from server 0.

## 10. Concurrency and time: the cost of versioning, timed
> **In one line:** a read-modify-write and a key's merge each cost about a microsecond here, growing with the servers, and a partition leaves about one sibling per server.
>
> **Picture:** how long the fridge-list stamps take to write, and how cluttered the list gets after every phone was offline for a week.

```java
import java.util.*;

public class VerTimed {                                                         // what dotted version vectors cost per operation, in one process (uses VerLab's Server)
    public static void main(String[] a) {
        int keys = 10_000, ops = 1_000_000; String[] ks = new String[keys]; for (int i = 0; i < keys; i++) ks[i] = "k" + i;
        for (int round = 0; round < 2; round++) {                               // round 0 warms up the JIT; round 1 is printed
            for (int n : new int[]{ 3, 5, 8 }) {
                VerLab.Server[] s = new VerLab.Server[n]; for (int i = 0; i < n; i++) s[i] = new VerLab.Server(i, n);
                Random r = new Random(71); VerLab.Ctx[] stale = new VerLab.Ctx[keys]; int id = 0;
                long t0 = System.nanoTime();
                for (int op = 0; op < ops; op++) {                              // read-modify-write; 1 in 10 writes back an older context instead (a concurrent writer)
                    int k = r.nextInt(keys), at = r.nextInt(n); VerLab.Ctx c = s[at].get(ks[k]);
                    if (r.nextInt(10) == 0 && stale[k] != null) c = stale[k]; else stale[k] = c;
                    s[at].put(ks[k], c.vv(), "v", ++id, op);
                }
                double rmw = (System.nanoTime() - t0) / (double) ops;
                long t1 = System.nanoTime();
                for (int op = 0; op < ops; op++) { int k = r.nextInt(keys), x = r.nextInt(n), y = r.nextInt(n - 1); if (y >= x) y++; s[y].syncKey(s[x], ks[k]); }
                double sync = (System.nanoTime() - t1) / (double) ops;
                long sib = 0; int max = 0; for (String k : ks) { int z = s[0].sibs(k).size(); sib += z; max = Math.max(max, z); }
                if (round == 0) continue;
                System.out.printf("%d servers | %,d read-modify-writes: %4.0f ns each | %,d key syncs: %4.0f ns each | after: %.2f versions per key on server 0, at most %d%n", n, ops, rmw, ops, sync, (double) sib / keys, max);
            }
        }
    }
}
```

Real output (JDK 21):

```text
3 servers | 1,000,000 read-modify-writes: 1014 ns each | 1,000,000 key syncs:  950 ns each | after: 3.34 versions per key on server 0, at most 9
5 servers | 1,000,000 read-modify-writes: 1232 ns each | 1,000,000 key syncs: 1298 ns each | after: 5.56 versions per key on server 0, at most 11
8 servers | 1,000,000 read-modify-writes: 1328 ns each | 1,000,000 key syncs: 1850 ns each | after: 8.90 versions per key on server 0, at most 15
```

- **The setup:** 10,000 keys. **Phase 1:** 1,000,000 read-modify-writes on random servers, with no syncs at all; 1 in 10 writes back an older context for that key (a concurrent writer). **Phase 2:** 1,000,000 one-key syncs between random pairs of servers. Over 7 runs (the 6 below and the pasted one):
  - **A read-modify-write (get + put):** 843–1014, 987–1232 and 1056–1491 ns at 3, 5 and 8 servers.
  - **A key sync:** 796–950, 1141–1339 and 1643–1850 ns.
- **Why it grows with the servers:** every vector is n longs (cloned per version and joined per get), and a merge compares every version with every other: O(siblings²) checks, with more siblings when there are more servers.
- **Why about one sibling per server:** phase 1 had no syncs, so each server's latest version of a key was written without seeing any other server's. Those are truly concurrent, and the merge keeps them all: 3.34, 5.56 and 8.90 versions per key after phase 2, at most 9, 11 and 15. That is what a long partition followed by a heal produces. The application resolves them on its next read-modify-write (one put with the joined context replaces them all, as test 9 shows), or the values are CRDTs that merge themselves (Day 66).
- **What this doesn't measure:** a network, disks, serialising vectors, or locks. A real put pays a round trip and a disk write, which are far more than a microsecond, so the version-vector bookkeeping is small next to them as long as siblings stay few.
- **Concurrency inside a replica:** a put is read-siblings, compute, write-siblings. Two puts on the same key at once must not interleave, or one's prune loses the other's version: use a per-key lock, or a compare-and-set on the stored list.

## 11. Extensibility: likely follow-ups
> **In one line:** deletes, quorums, read repair, sibling limits, CRDT values and pruning are each a small addition.
>
> **Picture:** new rules for the fridge list as the family grows.

- **Deletes:** a put of a tombstone with the context. Keep tombstones until every replica has seen them (or a long grace period, as I know it, Cassandra's `gc_grace_seconds`), or a replica that missed the delete resurrects the value.
- **Quorums (N, R, W):** send each put to W of N replicas and read from R. With R + W > N a read meets the latest acknowledged write, but concurrent writes still produce siblings: quorums don't replace versioning.
- **Read repair:** a coordinator that reads R replicas merges what they return (the same `syncKey` merge) and writes the result back to stale ones.
- **Sibling explosion:** clients that write without reading first (or with a stale context) create a sibling per write. Cap the siblings per key with a warning, and fix the clients; as I know it, Riak warned at 25 by default.
- **CRDT values:** if the value is a set or a counter (Day 66), the store can merge siblings itself instead of returning them.
- **Vector size:** with dots, a vector has an entry per server that ever accepted a write for the key. Moving keys between servers (Day 49's ring) can grow it; as I know it, systems prune old entries by time and by size. That can turn a real conflict into a silent overwrite, or an ordered pair into a false conflict (the practice's C6 shows both), so prune only entries old enough that no live version still needs them.
- **Hinted handoff:** a substitute server that accepts a write for a down replica must issue the dot as *itself*, never as the replica it stands in for, or two servers issue the same dots.

## 12. Common mistakes
> **In one line:** most bugs either lose a concurrent write or resurrect an old one.
>
> **Picture:** the two fridge-list disasters: an item that vanished, and a crossed-out item that came back.

1. **Using timestamps.** Last writer wins lost 31,515 of the 34,516 versions that had to survive on these workloads (91.3%), with one perfect clock. Real clocks skew, which makes it worse: as I know it, a server whose clock runs ahead wins every conflict.
2. **The server's clock as the version.** False causality (decision 1): two clients writing through one server overwrite each other.
3. **A context that isn't what the client read:** too little leaves siblings that should be gone (decision 6); too much (the server's clock) deletes versions the client never saw.
4. **Dots from the context.** Two versions with one name (decision 5).
5. **Merging by union.** Resurrection (decision 4).
6. **Merging by copying.** Lost writes (decision 7).
7. **Storing no past.** Other replicas never learn what was replaced (decision 8).
8. **Not persisting the counter.** After a restart, a server reissues old dots: the same as decision 5.
9. **Hiding siblings from the application.** Returning one sibling "at random" is last writer wins with extra steps.
10. **Per-client vectors without a bound.** Correct, but each version's vector grows with the clients that wrote it: up to 6 entries (mean 3.71) here with only 6 clients, against at most 4 with dots (one per server).

## 13. Every-corner checklist
> **In one line:** the cases to walk through before saying "done".
>
> **Picture:** the fridge-list rule card, ticked off.

- [ ] Two blind writes through one server stay siblings (test 3).
- [ ] A put with the context it read overwrites (test 2); with a stale context it adds a sibling (test 6).
- [ ] Concurrent writes on two servers meet as siblings after sync (test 4), and three servers converge (test 8).
- [ ] One put with the joined context resolves all siblings, on every server after sync (tests 5 and 9).
- [ ] Sync never brings back an overwritten value (test 7).
- [ ] A context read on one server and written through another works (test 11), and never reuses a dot (test 10).
- [ ] Every read: no version beside one that overwrote it. After full sync: exactly the writes no one had read.
- [ ] Counters persisted; tombstones for deletes; a sibling cap with a warning.
- [ ] A per-key lock or compare-and-set around a put.

## 14. Interview questions with answers
> **In one line:** short, precise answers that show you know where writes get lost.
>
> **Picture:** the family asks why the list works.

1. **Why not last writer wins?** It drops every concurrent write but one, silently; even with perfect clocks it lost 91.3% of the versions that had to survive here. It is fine only when overwriting is the intended meaning (a sensor's latest reading).
2. **What does a version vector tell you?** For two versions: one happened before the other (its vector covers the other's), or they are concurrent (neither covers). Concurrent versions are kept as siblings.
3. **Why do per-server version vectors lose writes?** The server increments its own entry for every write, so the second of two concurrent writes through it looks newer than the first: false causality.
4. **What does the dot fix?** It names the new version separately from its past. The past is exactly the client's context, and the dot is fresh, so the version covers only what its client read.
5. **What's in the context, and why must the client send it back?** The join of every sibling's past and dot that the client read. It is the client's statement "I have seen these"; the server replaces exactly those versions.
6. **How does a merge decide what to keep?** Deduplicate by dot; drop a version when some other version's past covers its dot (its writer read it); keep the rest.
7. **How big are the vectors?** One entry per server that accepted writes for the key: at most 4 here, against up to 6 with per-client vectors.
8. **Who resolves siblings?** The application on its next read-modify-write (a shopping cart takes the union), or the store if the values are CRDTs.
9. **How do you delete?** A tombstone version with the context, kept until all replicas have it.
10. **What if a server loses its counter?** It must not reissue dots: persist the counter, or start a new server id after a restart.

## 15. Scenario-based questions
> **In one line:** apply the design to real situations.
>
> **Picture:** the fridge list on a busy week.

1. **A cart item comes back after the user removed it.** Look for a replica that missed the removal and a merge without pruning, or a delete without a tombstone (decision 4, section 11). Check that the removal's put carried the context.
2. **Two phones add items during a flight; after landing, one item is missing.** The store is probably using timestamps or per-server clocks. Switch to dotted version vectors and return siblings; the cart merges them (union).
3. **Keys with hundreds of siblings.** Some client writes without reading first. Find it from the writers' ids, make it read-modify-write, and cap siblings with a warning.
4. **Moving to a new region doubles the servers.** Vectors grow by the servers that accept writes; that is bounded and fine. Make sure substitute servers issue their own dots (hinted handoff).
5. **A replica restored from last night's backup.** Its counters are behind, so it would reissue dots. Give it a new server id, or bump its counters past anything it could have issued.

## 16. Quick revision
> **In one line:** a dot names the version; its past is what its client read; put and merge drop only what some past covers.
>
> **Picture:** the stamped lines on the fridge list.

- **get** → siblings + context (the join).
- **put(ctx)** → new dot from the server's own counter, past = ctx, drop the siblings ctx covers, keep the rest.
- **merge** → union by dot, drop what another version's past covers.
- Last writer wins lost 91.3% of the versions that had to survive; per-server clocks lose concurrent writes through one server; per-client vectors are correct but grow with clients.
- 12 tests, 8/8 mutants killed, 0 of 2,000 random runs failed against true causality; a read-modify-write costs about a microsecond here.
