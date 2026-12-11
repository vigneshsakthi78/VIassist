# Day 50: Design a Lease Lock with Fencing Tokens (a lock service for "only one worker runs this job": leases that expire so a dead holder can't block everyone, renewals, releases that never free someone else's lock, fencing tokens that only go up, a store that refuses old tokens, a model on 2,000 random scripts, 8 mutants, and real threads showing double grants and lost updates)

**Goal:** design the classes behind "only one instance may run the nightly billing job" or "only one leader may write to this shard". Interviewers ask it as "design a distributed lock", "design a lock with a timeout", or as part of "design a job scheduler". The questions that sink candidates: **what happens when the holder dies** (leases), **what happens when the holder only pauses** (fencing tokens), **who checks the token** (the resource, not the lock), and **how acquiring stays atomic**.

**Run:** `java LeaseLock.java` on JDK 21 (about 1 s) and `java LeaseRace.java` (about 3 s; its numbers change every run). **Practice set:** [Day 50 practice problems](day-50-practice-problems.md). Related: low-level design [Day 26 job scheduler](day-26-job-scheduler.md), [Day 41 connection pool](day-41-connection-pool.md), [Day 46 idempotency keys](day-46-idempotency-keys.md), [Day 5 concurrency](day-05-concurrency-in-lld.md); system design [Day 49 distributed cache](../system-design/day-49-distributed-cache.md) (versioned sets, the same idea as fencing).

**How this was verified:** both programs were compiled and run with JDK 21 on 6 Dec 2026; their real output is pasted under them. `LeaseLock` was run 6 more times with identical output (md5 `4ec19a9f…` each time: 12/12 tests passed, all 8 mutants killed). It uses a hand-moved clock and fixed seeds, so it's deterministic. `LeaseRace` uses real threads on a box with 8 CPUs that other programs may share; its ranges come from 7 runs (6 before the build plus the one pasted). It is in one process: the "lock service" and the "store" are objects, not servers, so network delays are not modelled; a real lock service (ZooKeeper, etcd, a database row) is "as I know it", not run.

**Three things learned while building it:**
- **Check-then-act gives two holders at once, constantly.** With a `ConcurrentHashMap`, `get` then `put` handed the lock to two threads at once 79,108–96,632 times in 0.5 s (out of 243,597–269,296 grants). One atomic `compute`, or a `synchronized` method, gave 0 in all 7 runs.
- **A paused holder does more damage than its one late write.** With a correct lock and 200 µs leases, about 1,900 holders per run paused past their lease. Without fencing, the counter lost 32,568–34,821 increments: each late write put back a value read about 400 µs earlier and rolled back every increment made in between.
- **Fencing has to cover the read too.** Checking tokens only on writes cut the loss to 0–1 (non-zero in 3 of 7 runs): the old holder can still write before the new holder has written anything. Checking tokens on reads as well (a read with token 6 fences off token 5) gave 0 lost in all 7 runs. My first test for "renew after the deadline" expected the wrong string (I had left out the `t1` of the acquire); the design was right, the test was wrong, and I fixed the test.

---

## 1. Words you need today
> **In one line:** a lock that runs out, and a number that proves who is newest.
>
> **Picture:** a library study room booked for one hour. The key card stops working when the hour ends; each booking gets a ticket number, and the room's door only opens for the newest ticket.

| Word | Meaning |
|---|---|
| Lock (mutex) | only one holder at a time may act on a resource |
| Lease | a lock that expires at a deadline unless renewed; a crashed holder can't block others forever |
| TTL | how long a lease lasts |
| Renew (heartbeat) | the holder extends its deadline while it still holds the lease |
| Fencing token | a number that goes up with every grant; the resource refuses anything older than the newest it has seen |
| Stale holder | a holder whose lease ran out (a pause, a slow network) but who doesn't know it yet |
| Check-then-act | reading a state and then changing it in two steps; another thread can act in between |
| Reentrant | the same holder may take the lock again; this design refuses that and asks for `renew` |

## 2. Requirements
> **In one line:** one live holder per resource, expiry and renewal, safe release, and tokens the resource can check.
>
> **Picture:** the booking desk's rules.

**Functional:**
- `tryAcquire(resource, owner, ttl)` returns a lease with a token, or empty if someone else holds a live lease.
- `renew(lease, ttl)` moves the deadline to now + ttl and keeps the token; it fails if the lease is lost.
- `release(lease)` frees the resource only if this lease is still the current one.
- `holder(resource)` shows `owner#token` or `free`.
- Tokens per resource start at 1 and only go up (grants after release, after expiry and to new owners).
- `FencedStore.read(key, token)` and `write(key, token, value)` refuse tokens older than the newest seen.

**Non-functional:**
- Atomic: no two live leases on one resource, even with many threads.
- Deterministic tests: time comes from an injected clock.
- Bad input refused: blank resource or owner, ttl ≤ 0.

## 3. Entities and responsibilities
> **In one line:** a service that grants leases, the leases it hands out, and a store that checks them.
>
> **Picture:** the booking desk, the ticket in your hand, and the door that reads the ticket.

| Class | Responsibility |
|---|---|
| `LockService` | grants, renews and releases leases; keeps the current lease and the last token per resource |
| `Lease(resource, owner, token, expiresAt)` | an immutable record: what you hold and until when |
| `FencedStore` | the protected resource: remembers the highest token per key and refuses older ones |
| `ManualClock` (`LongSupplier`) | the time source; tests move it by hand |
| Mutant subclasses | each overrides one protected step to break one rule |

## 4. The flow of `tryAcquire`
> **In one line:** validate, read the time once, check the current lease, and grant with the next token, all inside one lock.
>
> **Picture:** the desk checks the board, writes the next ticket number and puts your name on the board before serving anyone else.

1. Validate: blank resource or owner, or ttl ≤ 0 → `IllegalArgumentException`.
2. `now = clock.getAsLong()` once.
3. If the current lease is live (`now < expiresAt`): another owner → empty; the same owner → `IllegalStateException("… already holds …; renew instead")`.
4. Otherwise `token = lastToken + 1`, store the new lease and the token, and return it.

`renew` keeps the token and sets `expiresAt = now + ttl`, but only if the lease passed in is the current one and still live. `release` removes the lease only under the same condition and returns whether it did.

## 5. APIs
> **In one line:** five methods on the service, two on the store.
>
> **Picture:** the buttons on the desk and on the door.

| Method | Returns / throws |
|---|---|
| `tryAcquire(String resource, String owner, long ttlMs)` | `Optional<Lease>`; IAE "resource must not be blank", "owner must not be blank", "ttl must be positive"; ISE "… already holds …; renew instead" |
| `renew(Lease lease, long ttlMs)` | the new `Lease`; ISE "lease N on R is lost"; IAE for ttl ≤ 0 |
| `release(Lease lease)` | `true` if it freed the resource, `false` if the lease was already lost or replaced |
| `holder(String resource)` | `owner#token` or `free` |
| `FencedStore.read(key, token)` | `Optional<String>`, empty if the token is older than the newest seen |
| `FencedStore.write(key, token, value)` | `true` if applied, `false` if the token is old |

## 6. The key design decisions
> **In one line:** expiry for crashes, tokens for pauses, the resource checks the token, and one lock around check-and-grant.
>
> **Picture:** four rules on the desk.

- **Leases, not plain locks:** a holder that crashes never calls `release`. A deadline frees the resource without anyone's help.
- **A lease alone isn't safe:** the holder can pause (GC, a slow disk, a laptop lid) past its deadline and then carry on, sure it still holds the lock. The demo shows `a` writing after `b` got the lock.
- **Fencing tokens:** every grant gets the next number. The resource keeps the highest number it has seen and refuses older ones, so the paused holder's write is rejected (`stale`). Renewing keeps the token, so a holder's own writes keep working.
- **The resource checks, not the lock:** the lock service can't stop a paused process; only the thing being written can. If the resource can't check tokens (an email gateway, a payment API), the work needs idempotency instead (Day 46).
- **Check reads too, for read-modify-write:** a newer holder's read raises the floor, so the old holder can't write after it. The race in section 10 shows why.
- **`now < expiresAt`, not `≤`:** at the deadline the lease is gone. Either rule could work, but the service and every client must agree; the test "held at 9, free at 10" pins it.
- **No reentrancy:** asking again while holding is more often a bug (two threads in one process using the same owner name) than intended. The owner should call `renew`.
- **Release only your own lease:** compare tokens, not owner names. After a lease expires and someone else gets the lock, the old holder's `release` must return `false`.
- **One lock around check-and-grant:** `synchronized` here; `ConcurrentHashMap.compute` also works; separate `get` and `put` doesn't.

## 7. The full program
> **In one line:** the service, the store, 8 mutants, a model, 12 tests and a demo, in one file.
>
> **Picture:** the whole machine on the bench, with its test rig.

```java
import java.util.*;
import java.util.function.*;

public class LeaseLock {
    record Lease(String resource, String owner, long token, long expiresAt) {}  // a time-limited right to act on a resource, plus its fencing token
    static final class ManualClock implements LongSupplier {                    // tests move time by hand: no sleeps, no flakiness
        private long now; public long getAsLong() { return now; }
        void advance(long ms) { if (ms < 0) throw new IllegalArgumentException("time can't go back"); now += ms; }
    }

    static class LockService {
        protected final LongSupplier clock;
        private final Map<String, Lease> current = new HashMap<>();             // resource -> latest lease (may have expired)
        private final Map<String, Long> lastToken = new HashMap<>();            // resource -> last token handed out; never goes down
        LockService(LongSupplier clock) { this.clock = clock; }
        public synchronized Optional<Lease> tryAcquire(String resource, String owner, long ttlMs) {
            check(resource, owner, ttlMs); long now = clock.getAsLong();
            Lease cur = current.get(resource);
            if (cur != null && live(cur, now)) {
                if (!cur.owner().equals(owner)) return Optional.empty();       // someone else holds it
                if (refuseReentry()) throw new IllegalStateException(owner + " already holds " + resource + "; renew instead");
            }
            long tok = nextToken(lastToken.getOrDefault(resource, 0L)); lastToken.put(resource, tok);
            Lease l = new Lease(resource, owner, tok, now + ttlMs); current.put(resource, l); return Optional.of(l);
        }
        public synchronized Lease renew(Lease l, long ttlMs) {                  // same token, later deadline; only while the lease is still current
            check(l.resource(), l.owner(), ttlMs); long now = clock.getAsLong();
            Lease cur = current.get(l.resource());
            if (!renewable(cur, l, now)) throw new IllegalStateException("lease " + l.token() + " on " + l.resource() + " is lost");
            Lease n = new Lease(l.resource(), l.owner(), l.token(), renewedExpiry(cur, now, ttlMs)); current.put(l.resource(), n); return n;
        }
        public synchronized boolean release(Lease l) {                          // never frees someone else's newer lease
            Lease cur = current.get(l.resource());
            if (!releasable(cur, l, clock.getAsLong())) return false;
            current.remove(l.resource()); return true;
        }
        public synchronized String holder(String resource) {
            Lease cur = current.get(resource);
            return cur != null && live(cur, clock.getAsLong()) ? cur.owner() + "#" + cur.token() : "free";
        }
        // ---- the steps that the mutants below override
        protected boolean live(Lease l, long now) { return now < l.expiresAt(); }      // at expiresAt the lease is already gone
        protected long nextToken(long last) { return last + 1; }
        protected boolean refuseReentry() { return true; }
        protected boolean renewable(Lease cur, Lease l, long now) { return cur != null && cur.token() == l.token() && live(cur, now); }
        protected long renewedExpiry(Lease cur, long now, long ttl) { return now + ttl; }
        protected boolean releasable(Lease cur, Lease l, long now) { return cur != null && cur.token() == l.token() && live(cur, now); }
        static void check(String resource, String owner, long ttl) {
            if (resource == null || resource.isBlank()) throw new IllegalArgumentException("resource must not be blank");
            if (owner == null || owner.isBlank()) throw new IllegalArgumentException("owner must not be blank");
            if (ttl <= 0) throw new IllegalArgumentException("ttl must be positive");
        }
    }

    static class FencedStore {                                                  // the resource itself checks tokens: the lock alone can't stop a paused holder
        private final Map<String, Long> highest = new HashMap<>(); private final Map<String, String> data = new HashMap<>();
        public synchronized Optional<String> read(String key, long token) {     // a read with a token also fences off older tokens
            long h = highest.getOrDefault(key, 0L);
            if (!accept(token, h)) return Optional.empty();
            highest.put(key, Math.max(h, token)); return Optional.of(data.getOrDefault(key, "-"));
        }
        public synchronized boolean write(String key, long token, String value) {
            long h = highest.getOrDefault(key, 0L);
            if (!accept(token, h)) return false;
            highest.put(key, Math.max(h, token)); data.put(key, value); return true;
        }
        protected boolean accept(long token, long highest) { return token >= highest; }   // the same holder may act many times
    }

    // ---- mutants: each breaks one rule
    static class ExpiryInclusive extends LockService { ExpiryInclusive(LongSupplier c) { super(c); } protected boolean live(Lease l, long now) { return now <= l.expiresAt(); } }
    static class TokenReused extends LockService { TokenReused(LongSupplier c) { super(c); } protected long nextToken(long last) { return Math.max(1, last); } }
    static class Reentrant extends LockService { Reentrant(LongSupplier c) { super(c); } protected boolean refuseReentry() { return false; } }
    static class RenewAfterExpiry extends LockService { RenewAfterExpiry(LongSupplier c) { super(c); } protected boolean renewable(Lease cur, Lease l, long now) { return cur != null && cur.token() == l.token(); } }
    static class RenewFromOldExpiry extends LockService { RenewFromOldExpiry(LongSupplier c) { super(c); } protected long renewedExpiry(Lease cur, long now, long ttl) { return cur.expiresAt() + ttl; } }
    static class ReleaseAnyone extends LockService { ReleaseAnyone(LongSupplier c) { super(c); } protected boolean releasable(Lease cur, Lease l, long now) { return cur != null; } }
    static class StoreNoFence extends FencedStore { protected boolean accept(long token, long highest) { return true; } }
    static class StoreStrict extends FencedStore { protected boolean accept(long token, long highest) { return token > highest; } }
    record Impl(Function<LongSupplier, LockService> service, Supplier<FencedStore> store) {}
    static final Impl REAL = new Impl(LockService::new, FencedStore::new);

    // ---- a scripted run, ops separated by ";": "+5" time, "A r o ttl" acquire, "N r o ttl" renew, "L r o" release,
    //      "G r o" fenced read, "W r o v" fenced write, "H r" holder. Each owner keeps its latest lease per resource.
    static String script(Impl impl, String ops) {
        ManualClock clk = new ManualClock(); LockService s = impl.service().apply(clk); FencedStore st = impl.store().get();
        Map<String, Lease> mine = new HashMap<>(); StringJoiner out = new StringJoiner(" ");
        for (String op : ops.split(";")) {
            String[] p = op.trim().split(" ");
            try {
                switch (p[0].charAt(0)) {
                    case '+' -> { clk.advance(Long.parseLong(p[0].substring(1))); continue; }
                    case 'A' -> { Optional<Lease> l = s.tryAcquire(p[1], p[2], Long.parseLong(p[3]));
                                  if (l.isPresent()) { mine.put(p[2] + "/" + p[1], l.get()); out.add("t" + l.get().token()); } else out.add("busy"); }
                    case 'H' -> out.add(s.holder(p[1]));
                    default -> {
                        Lease l = mine.get(p[2] + "/" + p[1]);
                        if (l == null) { out.add("nolease"); continue; }
                        switch (p[0].charAt(0)) {
                            case 'N' -> { Lease n = s.renew(l, Long.parseLong(p[3])); mine.put(p[2] + "/" + p[1], n); out.add("t" + n.token() + "@" + n.expiresAt()); }
                            case 'L' -> out.add(String.valueOf(s.release(l)));
                            case 'G' -> out.add(st.read(p[1], l.token()).orElse("stale"));
                            default -> out.add(st.write(p[1], l.token(), p[3]) ? "ok" : "stale");
                        }
                    }
                }
            } catch (IllegalArgumentException | IllegalStateException e) { out.add("ERR " + e.getMessage()); }
        }
        return out.toString();
    }

    // the model: no maps of current leases; a history of every grant per resource, and a list of every accepted store operation
    static String model(String ops) {
        long now = 0; Map<String, List<long[]>> grants = new HashMap<>();       // resource -> {token, expiresAt, ownerId, released 0/1}
        List<String> owners = new ArrayList<>(); Map<String, long[]> mine = new HashMap<>(); List<Object[]> acc = new ArrayList<>(); Map<String, String> val = new HashMap<>();
        List<String> out = new ArrayList<>();
        for (String op : ops.split(";")) {
            String[] p = op.trim().split(" "); char c = p[0].charAt(0);
            if (c == '+') { now += Long.parseLong(p[0].substring(1)); continue; }
            String r = p[1];
            if (c == 'H') { long[] g = liveGrant(grants.get(r), now); out.add(g == null ? "free" : owners.get((int) g[2]) + "#" + g[0]); continue; }
            String o = p[2];
            if (c == 'A') {
                long ttl = Long.parseLong(p[3]);
                String bad = r.isBlank() ? "resource must not be blank" : o.isBlank() ? "owner must not be blank" : ttl <= 0 ? "ttl must be positive" : null;
                if (bad != null) { out.add("ERR " + bad); continue; }
                List<long[]> h = grants.computeIfAbsent(r, k -> new ArrayList<>()); long[] g = liveGrant(h, now);
                if (g != null && !owners.get((int) g[2]).equals(o)) { out.add("busy"); continue; }
                if (g != null) { out.add("ERR " + o + " already holds " + r + "; renew instead"); continue; }
                if (!owners.contains(o)) owners.add(o);
                long[] ng = {h.size() + 1, now + ttl, owners.indexOf(o), 0}; h.add(ng); mine.put(o + "/" + r, ng); out.add("t" + ng[0]); continue;
            }
            long[] m = mine.get(o + "/" + r);
            if (m == null) { out.add("nolease"); continue; }
            List<long[]> h = grants.get(r); boolean isLatest = h.get(h.size() - 1) == m, alive = isLatest && m[3] == 0 && now < m[1];
            if (c == 'N') {
                long ttl = Long.parseLong(p[3]);
                if (ttl <= 0) { out.add("ERR ttl must be positive"); continue; }
                if (!alive) { out.add("ERR lease " + m[0] + " on " + r + " is lost"); continue; }
                m[1] = now + ttl; out.add("t" + m[0] + "@" + m[1]); continue;
            }
            if (c == 'L') { if (alive) m[3] = 1; out.add(String.valueOf(alive)); continue; }
            long top = 0; for (Object[] a : acc) if (a[0].equals(r)) top = Math.max(top, (long) a[1]);
            if (m[0] < top) { out.add("stale"); continue; }
            acc.add(new Object[]{r, m[0]});
            if (c == 'G') out.add(val.getOrDefault(r, "-")); else { val.put(r, p[3]); out.add("ok"); }
        }
        return String.join(" ", out);
    }
    static long[] liveGrant(List<long[]> h, long now) {
        if (h == null || h.isEmpty()) return null; long[] g = h.get(h.size() - 1);
        return g[3] == 0 && now < g[1] ? g : null;
    }
    static String randomOps(Random r) {
        List<String> ops = new ArrayList<>(); String[] res = {"x", "y"}, who = {"a", "b", "c"};
        for (int i = 0, n = 5 + r.nextInt(30); i < n; i++) {
            String re = res[r.nextInt(r.nextInt(4) == 0 ? 2 : 1)], o = who[r.nextInt(3)]; int ttl = r.nextInt(15) == 0 ? r.nextInt(2) - 1 : 1 + r.nextInt(10);
            ops.add(switch (r.nextInt(12)) {
                case 0, 1, 2 -> "+" + r.nextInt(7);
                case 3, 4 -> "A " + re + " " + o + " " + ttl;
                case 5 -> "N " + re + " " + o + " " + ttl;
                case 6 -> "L " + re + " " + o;
                case 7 -> "H " + re;
                case 8 -> "G " + re + " " + o;
                default -> "W " + re + " " + o + " v" + r.nextInt(10);
            });
        }
        return String.join(";", ops);
    }
    static boolean randomRun(Impl impl, long seed) {
        String ops = randomOps(new Random(seed)); String got;
        try { got = script(impl, ops); } catch (Throwable t) { got = "THREW " + t; }
        return got.equals(model(ops));
    }

    static int passed = 0, failed = 0; static boolean quiet = false;
    static void check(String name, boolean ok) { if (ok) passed++; else failed++; if (!quiet) System.out.println("  " + (ok ? "PASS " : "FAIL ") + name); }
    static boolean suite(Impl f, boolean loud) {
        quiet = !loud; int f0 = failed;
        check("a free resource gives token 1; another owner is told busy", script(f, "A x a 10;A x b 10;H x").equals("t1 busy a#1"));
        check("a lease ends exactly at its deadline (ttl 10: held at 9, free at 10)", script(f, "A x a 10;+9;H x;A x b 5;+1;H x;A x b 5").equals("t1 a#1 busy free t2"));
        check("tokens only go up: release, expiry and new owners each get the next one", script(f, "A x a 5;L x a;A x b 5;+5;A x c 5;A y a 5").equals("t1 true t2 t3 t1"));
        check("renew counts from now, keeps the token, and holds others off", script(f, "A x a 10;+8;N x a 10;+9;A x b 5;+1;A x b 5").equals("t1 t1@18 busy t2"));
        check("renewing after the deadline fails even if nobody took the lock", script(f, "A x a 5;+5;N x a 5;H x").equals("t1 ERR lease 1 on x is lost free"));
        check("an old holder's release doesn't free the new holder's lock", script(f, "A x a 5;+6;A x b 5;L x a;H x;L x b;H x").equals("t1 t2 false b#2 true free"));
        check("the same owner asking again is told to renew", script(f, "A x a 5;A x a 5;H x").equals("t1 ERR a already holds x; renew instead a#1"));
        check("the store rejects a paused holder after a newer token wrote", script(f, "A x a 5;+50;A x b 5;W x b new;W x a old;G x b").equals("t1 t2 ok stale new"));
        check("a newer holder's read fences off the older one, and the same holder may act twice", script(f, "A x a 5;G x a;+5;A x b 5;G x b;W x a 1;W x b 1;W x b 2;G x b").equals("t1 - t2 - stale ok ok 2"));
        check("bad input is refused: ttl 0, negative ttl on renew, a lease never taken", script(f, "A x a 0;A x a 3;N x a -1;L x b;W x c v").equals("ERR ttl must be positive t1 ERR ttl must be positive nolease nolease"));
        check("blank owner and blank resource are refused", throwsIae(() -> f.service().apply(() -> 0).tryAcquire("x", " ", 5)) && throwsIae(() -> f.service().apply(() -> 0).tryAcquire("", "a", 5)));
        { boolean ok = true; for (long sd = 1; sd <= 2_000 && ok; sd++) ok = randomRun(f, sd);
          check("2,000 random scripts (time, acquire, renew, release, fenced reads and writes, two resources) match the model", ok); }
        quiet = false; return failed == f0;
    }
    static boolean throwsIae(Runnable r) { try { r.run(); return false; } catch (IllegalArgumentException e) { return true; } }

    public static void main(String[] args) {
        System.out.println("demo: worker a takes the lock, then pauses longer than its lease (a GC pause)");
        String story = "A job a 100;G job a;+150;A job b 100;G job b;W job b written-by-b;W job a written-by-a;G job b";
        System.out.println("  with fencing:    " + script(REAL, story));
        System.out.println("  without fencing: " + script(new Impl(LockService::new, StoreNoFence::new), story));
        System.out.println("tests on the real design:");
        boolean ok = suite(REAL, true);
        System.out.println("  " + passed + " passed, " + failed + " failed -> " + (ok ? "ALL PASS" : "BROKEN"));
        System.out.println("mutants (each must be killed):");
        Map<String, Impl> muts = new LinkedHashMap<>();
        muts.put("ExpiryInclusive", new Impl(ExpiryInclusive::new, FencedStore::new)); muts.put("TokenReused", new Impl(TokenReused::new, FencedStore::new));
        muts.put("Reentrant", new Impl(Reentrant::new, FencedStore::new)); muts.put("RenewAfterExpiry", new Impl(RenewAfterExpiry::new, FencedStore::new));
        muts.put("RenewFromOldExpiry", new Impl(RenewFromOldExpiry::new, FencedStore::new)); muts.put("ReleaseAnyone", new Impl(ReleaseAnyone::new, FencedStore::new));
        muts.put("StoreNoFence", new Impl(LockService::new, StoreNoFence::new)); muts.put("StoreStrict", new Impl(LockService::new, StoreStrict::new));
        int killed = 0; StringBuilder alone = new StringBuilder();
        for (var mu : muts.entrySet()) {
            int ps = passed, fl = failed; boolean survived;
            try { survived = suite(mu.getValue(), false); } catch (Throwable e2) { survived = false; }
            int fails = failed - fl; passed = ps; failed = fl; if (!survived) killed++;
            System.out.println("  " + mu.getKey() + ": " + (survived ? "SURVIVED" : "killed (" + fails + " failing test" + (fails == 1 ? "" : "s") + ")"));
            int bad = 0; for (long sd = 1; sd <= 2_000; sd++) if (!randomRun(mu.getValue(), sd)) bad++;
            alone.append(String.format("  %-20s fails %,d of 2,000 random runs%n", mu.getKey(), bad));
        }
        System.out.println("  " + killed + "/" + muts.size() + " mutants killed");
        System.out.println("random runs alone (no hand-written test):"); System.out.print(alone);
        int realBad = 0; for (long sd = 1; sd <= 2_000; sd++) if (!randomRun(REAL, sd)) realBad++;
        System.out.println("  real design          fails " + realBad + " of 2,000 random runs");
    }
}
```

Real output (JDK 21):

```text
demo: worker a takes the lock, then pauses longer than its lease (a GC pause)
  with fencing:    t1 - t2 - ok stale written-by-b
  without fencing: t1 - t2 - ok ok written-by-a
tests on the real design:
  PASS a free resource gives token 1; another owner is told busy
  PASS a lease ends exactly at its deadline (ttl 10: held at 9, free at 10)
  PASS tokens only go up: release, expiry and new owners each get the next one
  PASS renew counts from now, keeps the token, and holds others off
  PASS renewing after the deadline fails even if nobody took the lock
  PASS an old holder's release doesn't free the new holder's lock
  PASS the same owner asking again is told to renew
  PASS the store rejects a paused holder after a newer token wrote
  PASS a newer holder's read fences off the older one, and the same holder may act twice
  PASS bad input is refused: ttl 0, negative ttl on renew, a lease never taken
  PASS blank owner and blank resource are refused
  PASS 2,000 random scripts (time, acquire, renew, release, fenced reads and writes, two resources) match the model
  12 passed, 0 failed -> ALL PASS
mutants (each must be killed):
  ExpiryInclusive: killed (6 failing tests)
  TokenReused: killed (7 failing tests)
  Reentrant: killed (2 failing tests)
  RenewAfterExpiry: killed (2 failing tests)
  RenewFromOldExpiry: killed (2 failing tests)
  ReleaseAnyone: killed (2 failing tests)
  StoreNoFence: killed (3 failing tests)
  StoreStrict: killed (3 failing tests)
  8/8 mutants killed
random runs alone (no hand-written test):
  ExpiryInclusive      fails 194 of 2,000 random runs
  TokenReused          fails 918 of 2,000 random runs
  Reentrant            fails 612 of 2,000 random runs
  RenewAfterExpiry     fails 150 of 2,000 random runs
  RenewFromOldExpiry   fails 365 of 2,000 random runs
  ReleaseAnyone        fails 237 of 2,000 random runs
  StoreNoFence         fails 156 of 2,000 random runs
  StoreStrict          fails 719 of 2,000 random runs
  real design          fails 0 of 2,000 random runs
```

## 8. How the built-in pieces work inside
> **In one line:** the JDK parts the design leans on.
>
> **Picture:** the parts list.

| Built-in | What it does inside | Why here |
|---|---|---|
| `synchronized` methods | one monitor per object; entering waits for the holder to leave; leaving publishes the changes | atomic check-and-grant, renew and release |
| `record Lease` | final fields, `equals`/`hashCode` from all fields | an immutable handle; renew returns a new one |
| `Optional<Lease>` | a value or empty, without `null` | "busy" is an expected answer, not an error |
| `LongSupplier` | a functional interface returning a primitive `long` | an injected clock: manual in tests, `System.nanoTime` in the race |
| `ConcurrentHashMap.compute(k, f)` | runs `f` while holding the lock for that key's bin | atomic acquire without a global lock |
| `ConcurrentHashMap.remove(k, v)` | removes only if the key still maps to `v` | release that can't remove a newer lease |
| `AtomicInteger` / `AtomicLong` | lock-free counters using compare-and-set | counting holders inside, grants, tokens |
| `LockSupport.parkNanos` | parks the thread for about that long | the 400 µs "GC pause" and the back-off |
| `Thread.onSpinWait()` | a hint to the CPU inside a busy-wait loop | short, simulated work |
| `ExecutorService` / `Future.get()` | a thread pool; waits and rethrows a task's exception | running the 8 threads |

## 9. Dry run of the demo and two tests
> **In one line:** follow the GC-pause story on the clock.
>
> **Picture:** two people with tickets 1 and 2 and the door that only opens for 2.

- **Demo with fencing:** at t = 0 `a` gets token 1 (lease to t = 100) and reads the job's state (`-`, empty). It pauses until t = 150. The lease ended at 100, so `b` gets token 2 and reads; the store's floor is now 2. `b` writes (`ok`). `a` wakes up and writes with token 1: `stale`. The value is `written-by-b`.
- **Same story, store without fencing:** `a`'s write is accepted and overwrites `b`'s: the value is `written-by-a`, although `b` held the lock.
- **Test "a lease ends exactly at its deadline":** ttl 10 at t = 0, so `expiresAt` = 10. At t = 9 `holder` is `a#1` and `b` is busy; at t = 10 the lease is gone (`10 < 10` is false), `holder` is `free`, and `b` gets token 2. The `ExpiryInclusive` mutant keeps `a` at t = 10.
- **Test "an old holder's release doesn't free the new holder's lock":** `a` gets t1 (to t = 5); at t = 6 `b` gets t2. `a`'s `release(t1)` compares tokens: 1 ≠ 2, so `false`, and `b#2` still holds it. `b`'s own release returns `true`. The `ReleaseAnyone` mutant frees `b`'s lock.

## 10. Concurrency: atomic grants and paused holders
> **In one line:** make check-and-grant one step, and let the resource refuse old tokens, on reads as well as writes.
>
> **Picture:** two people reading "free" on the board at the same moment and both walking in; and someone who fell asleep in the room coming back after the next booking.

`LeaseRace` part 1 runs 8 threads for 0.5 s with a lease far longer than the run, so two holders at once can only mean a double grant. Part 2 uses the correct (`synchronized`) lock with 200 µs leases: each holder reads a shared counter, works, and writes the counter + 1; 3% of holders pause 400 µs first, past their lease. Ranges over 7 runs:

```java
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.concurrent.locks.LockSupport;

public class LeaseRace {                                                        // real threads: double grants, then paused holders with and without fencing
    record Lease(long token, long expiresAt) {}
    interface Locker { Lease tryAcquire(long now, long ttl); void release(Lease l); }
    static class CheckThenAct implements Locker {                               // get, then put: two threads can both see "free"
        final ConcurrentHashMap<String, Lease> m = new ConcurrentHashMap<>(); final AtomicLong tok = new AtomicLong();
        public Lease tryAcquire(long now, long ttl) { Lease c = m.get("job"); if (c != null && now < c.expiresAt()) return null; Lease l = new Lease(tok.incrementAndGet(), now + ttl); m.put("job", l); return l; }
        public void release(Lease l) { m.remove("job", l); }
    }
    static class Compute implements Locker {                                    // one atomic step per key
        final ConcurrentHashMap<String, Lease> m = new ConcurrentHashMap<>(); final AtomicLong tok = new AtomicLong();
        public Lease tryAcquire(long now, long ttl) {
            Lease[] got = new Lease[1];
            m.compute("job", (k, c) -> { if (c != null && now < c.expiresAt()) return c; got[0] = new Lease(tok.incrementAndGet(), now + ttl); return got[0]; });
            return got[0];
        }
        public void release(Lease l) { m.remove("job", l); }
    }
    static class Synced implements Locker {
        Lease cur; long tok;
        public synchronized Lease tryAcquire(long now, long ttl) { if (cur != null && now < cur.expiresAt()) return null; cur = new Lease(++tok, now + ttl); return cur; }
        public synchronized void release(Lease l) { if (cur == l) cur = null; }
    }
    static long micros() { return System.nanoTime() / 1_000; }

    static String doubleGrants(Locker lk) throws Exception {                    // a long lease, so two holders at once can only be a double grant
        AtomicInteger inside = new AtomicInteger(); AtomicLong grants = new AtomicLong(), overlaps = new AtomicLong();
        long end = System.nanoTime() + 500_000_000L; ExecutorService ex = Executors.newFixedThreadPool(8); List<Future<?>> fs = new ArrayList<>();
        for (int t = 0; t < 8; t++) fs.add(ex.submit(() -> {
            while (System.nanoTime() < end) {
                Lease l = lk.tryAcquire(micros(), 60_000_000L); if (l == null) continue;
                grants.incrementAndGet(); if (inside.incrementAndGet() > 1) overlaps.incrementAndGet();
                for (int i = 0; i < 50; i++) Thread.onSpinWait();
                inside.decrementAndGet(); lk.release(l);
            }
        }));
        for (Future<?> f : fs) f.get(); ex.shutdown();
        return String.format("%,10d grants, %,7d times two holders at once", grants.get(), overlaps.get());
    }

    static class Store {                                                        // a counter that may check fencing tokens
        final int mode; long value, highest; long accepted, rejected;           // mode 0: no checks; 1: writes checked; 2: reads and writes checked
        Store(int mode) { this.mode = mode; }
        synchronized Long read(long token) { if (mode == 2) { if (token < highest) { rejected++; return null; } highest = token; } return value; }
        synchronized void write(long token, long v) { if (mode >= 1) { if (token < highest) { rejected++; return; } highest = token; } value = v; accepted++; }
    }
    static String paused(int mode) throws Exception {                           // 200 us leases; 3% of holders pause 400 us (past the lease) before writing
        Synced lk = new Synced(); Store st = new Store(mode); AtomicLong sections = new AtomicLong(), late = new AtomicLong();
        long end = System.nanoTime() + 500_000_000L; ExecutorService ex = Executors.newFixedThreadPool(8); List<Future<?>> fs = new ArrayList<>();
        for (int t = 0; t < 8; t++) { final int seed = t; fs.add(ex.submit(() -> {
            Random r = new Random(seed);
            while (System.nanoTime() < end) {
                Lease l = lk.tryAcquire(micros(), 200); if (l == null) { LockSupport.parkNanos(5_000); continue; }
                sections.incrementAndGet(); Long v = st.read(l.token());
                if (v == null) { lk.release(l); continue; }
                if (r.nextInt(100) < 3) LockSupport.parkNanos(400_000); else for (int i = 0; i < 100; i++) Thread.onSpinWait();
                if (micros() >= l.expiresAt()) late.incrementAndGet();
                st.write(l.token(), v + 1); lk.release(l);
            }
        })); }
        for (Future<?> f : fs) f.get(); ex.shutdown();
        long lost; synchronized (st) { lost = st.accepted - st.value; }
        return String.format("%,7d sections, %,5d writers past their lease, %,7d increments accepted, %,5d rejected, final value %,7d -> %,5d lost updates", sections.get(), late.get(), st.accepted, st.rejected, st.value, lost);
    }

    public static void main(String[] a) throws Exception {
        System.out.println("1) 8 threads for 0.5 s, a long lease (no expiry during the run):");
        System.out.println("   check-then-act (get, then put)    : " + doubleGrants(new CheckThenAct()));
        System.out.println("   ConcurrentHashMap.compute         : " + doubleGrants(new Compute()));
        System.out.println("   synchronized tryAcquire           : " + doubleGrants(new Synced()));
        System.out.println("2) 8 threads for 0.5 s, a correct lock, 200 us leases, read-add-write a counter; 3% of holders pause 400 us:");
        System.out.println("   no fencing                        : " + paused(0));
        System.out.println("   fencing on writes only            : " + paused(1));
        System.out.println("   fencing on reads and writes       : " + paused(2));
    }
}
```

Real output (JDK 21):

```text
1) 8 threads for 0.5 s, a long lease (no expiry during the run):
   check-then-act (get, then put)    :    247,256 grants,  79,108 times two holders at once
   ConcurrentHashMap.compute         :     47,231 grants,       0 times two holders at once
   synchronized tryAcquire           :     96,670 grants,       0 times two holders at once
2) 8 threads for 0.5 s, a correct lock, 200 us leases, read-add-write a counter; 3% of holders pause 400 us:
   no fencing                        :  62,665 sections, 1,888 writers past their lease,  62,665 increments accepted,     0 rejected, final value  30,097 -> 32,568 lost updates
   fencing on writes only            :  63,043 sections, 1,890 writers past their lease,  61,163 increments accepted, 1,880 rejected, final value  61,162 ->     1 lost updates
   fencing on reads and writes       :  63,421 sections, 1,898 writers past their lease,  61,523 increments accepted, 1,898 rejected, final value  61,523 ->     0 lost updates
```

| Part 1: acquiring (0.5 s, 8 threads) | Grants | Two holders at once |
|---|---|---|
| check-then-act (`get`, then `put`) | 243,597–269,296 | 79,108–96,632 |
| `ConcurrentHashMap.compute` | 37,943–56,877 | 0 |
| `synchronized tryAcquire` | 90,541–102,351 | 0 |

| Part 2: paused holders (0.5 s, 8 threads) | Writers past their lease | Rejected by the store | Lost updates |
|---|---|---|---|
| no fencing | 1,886–1,901 | 0 | 32,568–34,821 |
| fencing on writes only | 1,890–1,903 | 1,880–1,898 | 0–1 |
| fencing on reads and writes | 1,896–1,907 | 1,894–1,907 | 0 |

- **Check-then-act is a real race, not a theory:** two threads both read "free" and both `put`. `ConcurrentHashMap` makes each call safe, not the pair. `compute` runs the check and the grant as one step for that key.
- **Grant counts aren't a speed contest here:** the check-then-act version "granted" the most because it let threads in together. Between the two correct ones, `synchronized` granted more than `compute` in all 7 runs; I didn't dig into why, so I wouldn't generalise it.
- **Without fencing, each late writer rolled back many increments**, not one: it wrote the value it read before its pause, erasing everything written in between. 32,568–34,821 lost out of about 63,000.
- **Fencing on writes only lost 0–1:** if the paused holder (token 5) writes before the new holder (token 6) has written anything, the store has seen only 5, so it accepts; then token 6, which read the old value, writes the same number again. Fencing the read raises the floor to 6 as soon as the new holder reads, and the old write is refused: 0 lost in all 7 runs.
- **The lock itself must still be correct:** fencing protects the resource from stale holders; it doesn't fix a lock that hands out two live leases.

## 11. Extensibility: likely follow-ups
> **In one line:** what interviewers ask next, and where it plugs in.
>
> **Picture:** the extra sockets on the back.

- **Distributed:** put the lease in a store with atomic compare-and-set and a monotonic version, such as a database row (`UPDATE … WHERE holder IS NULL OR expires_at < now()`), etcd leases or ZooKeeper ephemeral nodes (their version numbers can serve as fencing tokens, as I know them). Not run here.
- **Clocks:** the deadline should be judged by the lock service's clock, and the holder should stop well before its own view of the deadline (minus a safety margin for clock drift).
- **Auto-renew:** a background heartbeat renews at about a third of the TTL; if a renew fails, the worker stops at once.
- **Waiting instead of trying:** a `acquire(timeout)` that queues waiters fairly (a FIFO of owners) and wakes the next one on release or expiry.
- **Read-write leases:** many readers or one writer, each with tokens.
- **Leader election:** the lease *is* the leadership; the token is the term or epoch number, checked by every follower.

## 12. Common mistakes
> **In one line:** the slips that give two holders or let a stale one write.
>
> **Picture:** the warning stickers.

- A lock without a timeout: a crashed holder blocks the job forever.
- Check-then-act on a map: 79,108–96,632 double grants in 0.5 s in part 1.
- Trusting the lease alone: a paused holder writes after its lease (the demo's `written-by-a`).
- Checking tokens only on writes for read-modify-write: 0–1 lost updates.
- `release` by owner name instead of token, freeing a newer holder's lock (`ReleaseAnyone`).
- Renewing from the old deadline (`RenewFromOldExpiry`) or after it (`RenewAfterExpiry`): leases that grow or come back to life.
- Reusing tokens across grants (`TokenReused`): the store can't tell old from new.
- A store that wants a strictly larger token on every write (`StoreStrict`): the holder's own second write fails.
- Using wall-clock time that can jump back (NTP); use a monotonic clock for durations.

## 13. Every-corner checklist
> **In one line:** what to check before you say "done".
>
> **Picture:** the pre-flight checklist.

- [ ] Free resource: token 1; busy for others.
- [ ] Deadline boundary agreed (`now < expiresAt` is live).
- [ ] Tokens go up after release, expiry and owner change; separate per resource.
- [ ] Renew: from now, same token, only while live.
- [ ] Release: only the current token; returns false otherwise.
- [ ] Same owner asking twice: refused (or reentrant with a count, by choice).
- [ ] Store: refuses older tokens on reads and writes; allows the same token again.
- [ ] Bad input: blank names, ttl ≤ 0.
- [ ] Atomic check-and-grant under threads.
- [ ] Injected clock; monotonic in production.

## 14. Interview questions with answers
> **In one line:** short answers you can say out loud.
>
> **Picture:** flashcards.

1. **Why a lease and not a plain lock?** A crashed holder never releases; a deadline frees the resource automatically.
2. **Is a lease enough for safety?** No. A holder that pauses past its deadline doesn't know it lost the lock and keeps writing; the demo's `a` overwrote `b`.
3. **What is a fencing token?** A number that goes up with every grant. The resource remembers the highest it has seen and refuses older ones.
4. **Who checks the token?** The resource (database, store, file service). The lock service can't stop a paused process.
5. **Why check reads as well?** In read-modify-write, the new holder's read must raise the floor, or the old holder can write first; write-only fencing lost 0–1 updates in section 10.
6. **How do you make acquire atomic?** One lock around check and grant, `compute` on a concurrent map, or compare-and-set in a database row. Separate get and put gave 79,108–96,632 double grants.
7. **What does renew do?** Moves the deadline to now + ttl and keeps the token, only while the lease is live.
8. **Why compare tokens on release?** After expiry another owner may hold the lock; releasing by name would free their lock.
9. **What if the resource can't check tokens?** Make the work idempotent (an idempotency key) or check a version in the same transaction as the write.
10. **How do you pick the TTL?** Longer than the normal work plus a few renew intervals; short enough that a crash doesn't stall the job for long. Renew at about a third of the TTL.
11. **What about clocks?** Use the lock service's monotonic clock for deadlines; clients stop early by a margin for drift.
12. **How does this relate to leader election?** The leader holds a lease; the token is the epoch, and followers reject messages from older epochs.

## 15. Scenario-based questions
> **In one line:** the "what would you do" round.
>
> **Picture:** a fire drill.

1. **"The nightly job ran twice."** Either two grants (check-then-act, or two lock services) or a paused holder that kept running. Check that acquire is atomic and that the job's writes carry the token.
2. **"After a crash nobody could run the job for an hour."** The lease TTL is an hour, or there is no TTL. Shorten it and add renewals.
3. **"Workers keep losing the lock in the middle of long jobs."** The TTL is shorter than the work and nobody renews. Add a heartbeat at a third of the TTL, and stop the job when a renew fails.
4. **"Counts are lower than the number of runs."** Lost updates from stale holders: fence the read and the write, or do the increment atomically in the store.
5. **"Release sometimes frees another worker's lock."** Release compares owner names, not tokens. Compare the token.
6. **"The clock jumped back an hour and two workers held the lock."** Wall-clock deadlines. Use monotonic time on the lock service, and keep fencing as the final guard.

## 16. Quick revision
> **In one line:** the sticky note.
>
> **Picture:** the note on the monitor.

- Lease = lock + deadline; `now < expiresAt` is live.
- Token goes up on every grant; renew keeps it.
- The resource refuses older tokens, on reads and writes.
- Release and renew only with the current token.
- Atomic acquire: `synchronized`, `compute`, or a CAS row; never get-then-put.
- Injected, monotonic clock; renew at a third of the TTL.
