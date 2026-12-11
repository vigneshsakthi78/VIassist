# Day 46: Design an Idempotency-Key Service (a payments API where a retried request must never charge twice: replaying the stored answer, refusing a key reused for a different request, a 30-second lease so two workers can't run the same key, a recovery point so a crashed request is finished without charging again, storing 402 but not 503, keys scoped per account that live exactly 24 hours; a model on 2,000 random runs; 8 mutants; and real threads where "check, then act" charged 1,686–2,698 extra times for 10,000 keys while a putIfAbsent claim charged each exactly once at 6–7 times the speed of one big lock)

**Goal:** design the component behind the `Idempotency-Key` header of a payments API: the client sends a unique key with `POST /charges`; however often the request arrives (timeouts, retries, double clicks, a worker crash), the customer is charged once and the client always gets the same answer. Interviewers ask it as "design idempotent payments", "how do you make a POST safe to retry?", or inside a payment-system design ([system design Day 17](../system-design/day-17-payment-system.md)). The questions that sink candidates: **what if the same key arrives twice at the same moment**, what if the worker **dies after charging**, which **errors** are final, and what if the key comes back with a **different body**.

**Run:** `java IdempotencyLld.java` on JDK 21 (about 1–2 s) and `java DoubleChargeRace.java` (about 1–2 s; its numbers change every run). **Practice set:** [Day 46 practice problems](day-46-practice-problems.md). Related: [Day 21 digital wallet](day-21-digital-wallet.md) (balances and ledgers), [Day 43 circuit breaker](day-43-circuit-breaker.md) (failures), [Day 5 concurrency](day-05-concurrency-in-lld.md); backend [Day 48 webhooks](../backend/day-48-webhooks.md) (at-least-once delivery, where the receiver needs exactly this).

**How this was verified:** both programs were compiled and run with JDK 21 on 6 Dec 2026; their real output is pasted under them. `IdempotencyLld` was run 6 more times with identical output (md5 `d0913d48…` each time: 12/12 tests passed, all 8 mutants killed). Everything in it is deterministic, with a simulated clock and injected faults; no real payment gateway or database was used. `DoubleChargeRace` uses real threads; its ranges come from 7 runs. How real providers implement idempotency keys is described as I know it, not run.

**Three things learned while building it:**
- **Taking over after a crash is the rule random runs found least often.** `ChargeAgain` (on takeover, charge again even though the first worker already charged) failed only 132 of 2,000 random runs, because it needs a crash after the charge, then a retry after the lease, with the same body. The hand test does exactly that.
- **A `ConcurrentHashMap` doesn't make "check, then act" safe.** Looking up the key with `get` and then claiming it with `put` charged 1,686–2,698 extra times for 10,000 keys, close to the plain unlocked `HashMap` (1,154–5,302). Each call is thread-safe; the pair isn't. One `putIfAbsent` charged every key exactly once.
- **The safe designs differ in what the duplicate sees.** One big lock made every duplicate wait and then get a replay (0 conflicts), but serialised all the charges: 220–244 ms. The claim answered most duplicates "409, in progress" at once and finished in 32–37 ms. A client must therefore be ready to retry a 409.

---

## 1. Words you need today
> **In one line:** the vocabulary of safe retries.
>
> **Picture:** a cloakroom: you hand in your coat with a numbered ticket; show the same ticket again and you get the same coat, never a second one.

| Word | Meaning |
|---|---|
| Idempotent | doing it twice has the same effect as doing it once |
| Idempotency key | a unique string the client sends with a request (often a UUID) |
| Fingerprint | what the request was (here the body); the same key must come with the same request |
| Replay | answering a repeated request with the stored answer, without doing the work again |
| Lease | a time-limited claim: "I'm working on this key until 10:00:30" |
| Recovery point | a saved step ("already charged") so a retry can continue instead of starting over |
| Final answer | a result worth storing (success, insufficient funds), as opposed to a temporary failure (gateway down) |
| Scope | whose keys these are (per account), so two merchants can both send `k1` |
| TTL | how long a key is remembered (24 hours here) |

## 2. Requirements
> **In one line:** one charge per key, the same answer every time, and no request stuck forever.
>
> **Picture:** the cloakroom's rules on the wall.

**Functional:**
- `post(account, key, body)`: validate; if the key is new, claim it and charge; if it's known, replay, refuse, or wait.
- Same key + same body after completion: replay the stored answer (marked "replayed").
- Same key + different body: `422`.
- Same key while another worker holds the lease: `409`, retry later.
- After the lease expires (worker died): the next retry takes over and finishes from the recovery point.
- `402 insufficient funds` is stored and replayed; `503 gateway down` isn't stored, so the same key can be retried.
- A missing or malformed key, or a bad amount: `400`, and nothing is reserved.
- Keys are per account and expire exactly 24 hours after they were first used.

**Non-functional:**
- Correct under concurrent duplicates (many threads, many servers).
- The check costs one atomic store operation on the hot path.

**Out of scope (say so):** distributed storage of the keys (one process here; §11), refunds, the gateway's own idempotency.

## 3. Entities and responsibilities
> **In one line:** a service that owns key records, and a bank (the gateway) that holds balances and a ledger.
>
> **Picture:** the cloakroom clerk (service), the ticket stubs (records), and the coat racks (the bank).

| Class | Responsibility |
|---|---|
| `Service` | validates, scopes keys, decides replay / 422 / 409 / take over / new, runs the charge in steps |
| `Rec` | one key: fingerprint, created time, lease, phase (STARTED or CHARGED), charge id, stored response |
| `Bank` | balances and the ledger; in tests, an injected fault for the next call |
| `Response` | status and body |
| `Model` (tests only) | the same rules as a table of string states, written differently |
| Mutants (tests only) | subclasses that each break one rule through one hook |

## 4. Class diagram and the flow of one request
> **In one line:** look up the record, decide, then run the steps, saving the phase after the charge.
>
> **Picture:** a flowchart taped to the clerk's desk.

```text
 post(account, key, body)
   ├─ bad key / bad amount ────────────────────────────────► 400 (nothing reserved)
   ├─ id = account + "/" + key ; rec = recs[id] ; drop rec if older than 24 h
   ├─ rec exists:
   │    ├─ rec.body ≠ body ────────────────────────────────► 422
   │    ├─ rec.response stored ────────────────────────────► replay "(replayed)"
   │    ├─ now < rec.leaseUntil ───────────────────────────► 409
   │    └─ lease over: take over (new lease), continue at rec.phase
   └─ new: rec = {body, now, lease = now + 30 s, phase = STARTED}
 execute:
   phase STARTED: call bank ── down ─► remove rec, 503   ── no money ─► store 402
                             └─ charge, phase = CHARGED (the recovery point)
   phase CHARGED: store 201 "charged … as ch_N"
```

## 5. APIs
> **In one line:** one method, many outcomes.
>
> **Picture:** the clerk's possible replies.

| Situation | Status | Stored? |
|---|---|---|
| New key, charged | 201 `charged 300 as ch_1` | yes |
| Same key and body, finished | the stored status, body + ` (replayed)` | already |
| Same key, different body | 422 | no (the original stays) |
| Same key, lease held | 409 | no |
| Insufficient funds | 402 | yes |
| Gateway down | 503 | no: the record is removed |
| Missing/bad key, bad amount | 400 | no record created |
| Worker crashed (simulated) | 0 (no answer reaches the client) | the record stays, with its phase |

## 6. The key design decisions
> **In one line:** claim atomically, compare the request, save progress, and decide which answers are final.
>
> **Picture:** the clerk's rules, each with the reason.

| # | Decision | Why |
|---|---|---|
| 1 | Scope keys per account | clients generate keys independently; `k1` from two merchants are different requests (mutant `GlobalKeys`) |
| 2 | Store the request's fingerprint and compare it | a client bug that reuses a key for a different amount must fail loudly, not get someone else's answer (`NoFingerprint`) |
| 3 | Claim the key with a lease before doing work | two copies arriving together must not both charge (`IgnoreLease`; §10) |
| 4 | Take over after the lease | a crashed worker must not block the key forever (`NoTakeOver`) |
| 5 | Save the phase right after the charge | a retry after a crash finishes without charging again (`ChargeAgain`) |
| 6 | Store final answers (2xx, 402), not temporary ones (503) | a 503 must be retryable with the same key; a 402 must not quietly succeed later when money arrives (`ForgetClientErrors`, `KeepServerErrors`) |
| 7 | Validate before reserving | a malformed request shouldn't burn the key; the fixed request can use it |
| 8 | Expire after exactly 24 h | memory isn't infinite; clients are told to retry within 24 h (`TtlEdge`) |

## 7. The full program
> **In one line:** the service, its 8 mutants, the model, 12 tests and the kill table, in one file.
>
> **Picture:** the whole clerk's handbook with its exam.

```java
import java.util.*; import java.util.function.*;

public class IdempotencyLld {                                                   // idempotency keys for a payments API: one charge per key, whatever the retries
    record Response(int status, String body) { public String toString() { return status + " " + body; } }
    enum Fault { NONE, GATEWAY_DOWN, CRASH_BEFORE_CHARGE, CRASH_AFTER_CHARGE }
    enum Phase { STARTED, CHARGED }
    static final long LEASE = 30, TTL = 86_400;                                  // seconds

    static class Bank {                                                          // the payment gateway we call: balances and a ledger of charges
        final Map<String, Long> balance = new TreeMap<>(); final List<String> ledger = new ArrayList<>(); Fault next = Fault.NONE;
        Fault take() { Fault f = next; next = Fault.NONE; return f; }
    }
    static class Rec { final String fingerprint; final long created; long leaseUntil; Phase phase = Phase.STARTED; String chargeId; Response resp;
        Rec(String fp, long now) { fingerprint = fp; created = now; leaseUntil = now + LEASE; } }

    static class Service {
        final Bank bank; final Map<String, Rec> recs = new HashMap<>(); long now = 0;
        Service(Bank b) { bank = b; }
        // ---- hooks: one rule each (the tests' mutants override them) ----
        String scope(String account, String key) { return account + "/" + key; }  // keys belong to an account
        boolean checkFingerprint() { return true; }                              // same key, different request -> 422
        boolean respectLease() { return true; }                                  // someone is working on it -> 409
        boolean takeOverAfterLease() { return true; }                            // the worker died -> another may finish
        boolean resumeFromPhase() { return true; }                               // already charged -> don't charge again
        boolean storeClientErrors() { return true; }                             // a 402 is a final answer
        boolean releaseOnServerError() { return true; }                          // a 503 is not: let the client retry
        boolean expired(Rec r) { return now - r.created >= TTL; }

        Response post(String account, String key, String body) {
            if (key == null || !key.matches("[A-Za-z0-9_-]{1,64}")) return new Response(400, "missing or bad Idempotency-Key");
            if (!body.matches("amount=[1-9][0-9]{0,6}")) return new Response(400, "bad amount");   // invalid requests don't reserve the key
            long amount = Long.parseLong(body.substring(7));
            String id = scope(account, key); Rec r = recs.get(id);
            if (r != null && expired(r)) { recs.remove(id); r = null; }
            if (r != null) {
                if (checkFingerprint() && !r.fingerprint.equals(body)) return new Response(422, "key already used for a different request");
                if (r.resp != null) return new Response(r.resp.status(), r.resp.body() + " (replayed)");
                if (respectLease() && now < r.leaseUntil) return new Response(409, "request in progress, retry later");
                if (!takeOverAfterLease()) return new Response(409, "request in progress, retry later");
                r.leaseUntil = now + LEASE;                                      // take over the dead worker's request
            } else { r = new Rec(body, now); recs.put(id, r); }
            return execute(id, r, account, amount);
        }
        Response execute(String id, Rec r, String account, long amount) {
            if (r.phase == Phase.STARTED || !resumeFromPhase()) {
                Fault f = bank.take();
                if (f == Fault.GATEWAY_DOWN) { Response x = new Response(503, "gateway unavailable, retry"); if (releaseOnServerError()) recs.remove(id); else r.resp = x; return x; }
                if (f == Fault.CRASH_BEFORE_CHARGE) return new Response(0, "worker crashed before charging");
                long bal = bank.balance.getOrDefault(account, 0L);
                if (bal < amount) { Response x = new Response(402, "insufficient funds"); if (storeClientErrors()) r.resp = x; else recs.remove(id); return x; }
                bank.balance.put(account, bal - amount); r.chargeId = "ch_" + (bank.ledger.size() + 1); bank.ledger.add(r.chargeId + " " + account + " " + amount);
                r.phase = Phase.CHARGED;                                         // the recovery point: written before anything else can fail
                if (f == Fault.CRASH_AFTER_CHARGE) return new Response(0, "worker crashed after charging");
            }
            r.resp = new Response(201, "charged " + amount + " as " + r.chargeId);
            return r.resp;
        }
    }

    // ---- mutants: each breaks one rule ----
    static class GlobalKeys extends Service { GlobalKeys(Bank b) { super(b); } String scope(String a, String k) { return k; } }
    static class NoFingerprint extends Service { NoFingerprint(Bank b) { super(b); } boolean checkFingerprint() { return false; } }
    static class IgnoreLease extends Service { IgnoreLease(Bank b) { super(b); } boolean respectLease() { return false; } }
    static class NoTakeOver extends Service { NoTakeOver(Bank b) { super(b); } boolean takeOverAfterLease() { return false; } }
    static class ChargeAgain extends Service { ChargeAgain(Bank b) { super(b); } boolean resumeFromPhase() { return false; } }
    static class ForgetClientErrors extends Service { ForgetClientErrors(Bank b) { super(b); } boolean storeClientErrors() { return false; } }
    static class KeepServerErrors extends Service { KeepServerErrors(Bank b) { super(b); } boolean releaseOnServerError() { return false; } }
    static class TtlEdge extends Service { TtlEdge(Bank b) { super(b); } boolean expired(Rec r) { return now - r.created > TTL; } }
    interface Factory { Service make(Bank b); }

    // ---- the model: the same rules written as a table of states, slow and obvious ----
    static class Model {
        final Bank bank; long now = 0; final Map<String, String[]> st = new HashMap<>();   // id -> {state, body, created, leaseUntil, chargeId, status, text}
        Model(Bank b) { bank = b; }
        String post(String account, String key, String body) {
            if (key == null || key.isEmpty() || key.length() > 64 || !key.chars().allMatch(c -> Character.isLetterOrDigit(c) && c < 128 || c == '_' || c == '-')) return "400 missing or bad Idempotency-Key";
            if (!body.startsWith("amount=") || body.length() < 8 || body.length() > 14 || body.charAt(7) == '0' || !body.substring(7).chars().allMatch(c -> c >= '0' && c <= '9')) return "400 bad amount";
            long amount = Long.parseLong(body.substring(7)); String id = account + "/" + key; String[] s = st.get(id);
            if (s != null && now >= Long.parseLong(s[2]) + TTL) { st.remove(id); s = null; }
            if (s == null) { s = new String[]{"started", body, "" + now, "" + (now + LEASE), null, null, null}; st.put(id, s); }
            else {
                if (!s[1].equals(body)) return "422 key already used for a different request";
                if (s[0].equals("done")) return s[5] + " " + s[6] + " (replayed)";
                if (now < Long.parseLong(s[3])) return "409 request in progress, retry later";
                s[3] = "" + (now + LEASE);
            }
            switch (s[0]) {
                case "started": {
                    Fault f = bank.take();
                    if (f == Fault.GATEWAY_DOWN) { st.remove(id); return "503 gateway unavailable, retry"; }
                    if (f == Fault.CRASH_BEFORE_CHARGE) return "0 worker crashed before charging";
                    if (bank.balance.getOrDefault(account, 0L) < amount) { s[0] = "done"; s[5] = "402"; s[6] = "insufficient funds"; return "402 insufficient funds"; }
                    bank.balance.merge(account, -amount, Long::sum); s[4] = "ch_" + (bank.ledger.size() + 1); bank.ledger.add(s[4] + " " + account + " " + amount); s[0] = "charged";
                    if (f == Fault.CRASH_AFTER_CHARGE) return "0 worker crashed after charging";
                }                                                                // no break: a fresh charge finishes like a taken-over one
                case "charged": s[0] = "done"; s[5] = "201"; s[6] = "charged " + amount + " as " + s[4]; return s[5] + " " + s[6];
                default: throw new IllegalStateException();
            }
        }
    }

    static boolean randomRun(Factory fac, long seed) {
        Random r = new Random(seed); Bank b1 = new Bank(), b2 = new Bank(); Service s = fac.make(b1); Model m = new Model(b2);
        String[] accts = {"acme", "zeta"}; for (String a : accts) { long v = 200L * r.nextInt(6); b1.balance.put(a, v); b2.balance.put(a, v); }
        String[] keys = {"k1", "k2", "k3", "order-7", "", "bad key"}; String[] bodies = {"amount=100", "amount=100", "amount=250", "amount=900", "amount=0", "amount=x"};
        for (int op = 0; op < 30 + r.nextInt(40); op++) {
            int kind = r.nextInt(100);
            if (kind < 15) { long dt = new long[]{1, 5, LEASE - 1, LEASE, TTL - 31, TTL, 3}[r.nextInt(7)]; s.now += dt; m.now += dt; continue; }
            if (kind < 22) { String a = accts[r.nextInt(2)]; long v = 100L * (1 + r.nextInt(5)); b1.balance.merge(a, v, Long::sum); b2.balance.merge(a, v, Long::sum); continue; }
            String a = accts[r.nextInt(2)], k = r.nextInt(30) == 0 ? keys[4 + r.nextInt(2)] : keys[r.nextInt(4)], body = r.nextInt(30) == 0 ? bodies[4 + r.nextInt(2)] : bodies[r.nextInt(4)];
            Fault f = r.nextInt(5) == 0 ? Fault.values()[1 + r.nextInt(3)] : Fault.NONE; b1.next = f; b2.next = f;
            String x = s.post(a, k, body).toString(), y = m.post(a, k, body);
            b1.next = Fault.NONE; b2.next = Fault.NONE;
            if (!x.equals(y) || !b1.balance.equals(b2.balance) || !b1.ledger.equals(b2.ledger)) return false;
        }
        return true;
    }

    static int passed = 0, failed = 0; static boolean quiet = false;
    static void check(String name, boolean ok) { if (ok) passed++; else failed++; if (!quiet) System.out.println("  " + (ok ? "PASS " : "FAIL ") + name); }
    static Bank bank(long acme) { Bank b = new Bank(); b.balance.put("acme", acme); b.balance.put("zeta", 1000L); return b; }
    static boolean suite(Factory fac, boolean loud) {
        quiet = !loud; int f0 = failed;
        { Bank b = bank(1000); Service s = fac.make(b); String r1 = s.post("acme", "k1", "amount=300").toString();
          check("the first request charges once and answers 201", r1.equals("201 charged 300 as ch_1") && b.ledger.size() == 1 && b.balance.get("acme") == 700); }
        { Bank b = bank(1000); Service s = fac.make(b); s.post("acme", "k1", "amount=300"); s.now += 5; String r2 = s.post("acme", "k1", "amount=300").toString();
          check("a retry with the same key and body replays the answer and doesn't charge again", r2.equals("201 charged 300 as ch_1 (replayed)") && b.ledger.size() == 1); }
        { Bank b = bank(1000); Service s = fac.make(b); s.post("acme", "k1", "amount=300"); String r2 = s.post("acme", "k1", "amount=900").toString();
          check("the same key with a different body is refused with 422", r2.equals("422 key already used for a different request") && b.ledger.size() == 1); }
        { Bank b = bank(1000); Service s = fac.make(b); b.next = Fault.CRASH_BEFORE_CHARGE; s.post("acme", "k1", "amount=300"); s.now += 10; String r2 = s.post("acme", "k1", "amount=300").toString();
          check("while the first attempt holds its 30 s lease, a retry gets 409", r2.equals("409 request in progress, retry later") && b.ledger.isEmpty()); }
        { Bank b = bank(1000); Service s = fac.make(b); b.next = Fault.CRASH_AFTER_CHARGE; String r1 = s.post("acme", "k1", "amount=300").toString(); s.now += LEASE; String r2 = s.post("acme", "k1", "amount=300").toString();
          check("after the lease, a retry takes over a request that already charged, and finishes without charging again", r1.equals("0 worker crashed after charging") && r2.equals("201 charged 300 as ch_1") && b.ledger.size() == 1 && b.balance.get("acme") == 700); }
        { Bank b = bank(1000); Service s = fac.make(b); b.next = Fault.CRASH_BEFORE_CHARGE; s.post("acme", "k1", "amount=300"); s.now += LEASE; String r2 = s.post("acme", "k1", "amount=300").toString();
          check("after the lease, a request that crashed before charging is charged exactly once", r2.equals("201 charged 300 as ch_1") && b.ledger.size() == 1); }
        { Bank b = bank(100); Service s = fac.make(b); String r1 = s.post("acme", "k1", "amount=300").toString(); b.balance.put("acme", 5000L); String r2 = s.post("acme", "k1", "amount=300").toString();
          check("402 insufficient funds is a final answer: replayed even after a top-up", r1.equals("402 insufficient funds") && r2.equals("402 insufficient funds (replayed)") && b.ledger.isEmpty()); }
        { Bank b = bank(1000); Service s = fac.make(b); b.next = Fault.GATEWAY_DOWN; String r1 = s.post("acme", "k1", "amount=300").toString(); String r2 = s.post("acme", "k1", "amount=300").toString();
          check("503 gateway unavailable isn't stored: the same key works on retry", r1.equals("503 gateway unavailable, retry") && r2.equals("201 charged 300 as ch_1") && b.ledger.size() == 1); }
        { Bank b = bank(1000); Service s = fac.make(b); String r1 = s.post("acme", "k1", "amount=300").toString(), r2 = s.post("zeta", "k1", "amount=300").toString();
          check("keys are scoped per account: two merchants may both use 'k1'", r1.equals("201 charged 300 as ch_1") && r2.equals("201 charged 300 as ch_2") && b.ledger.size() == 2); }
        { Bank b = bank(1000); Service s = fac.make(b); s.post("acme", "k1", "amount=300"); s.now = TTL - 1; String r2 = s.post("acme", "k1", "amount=300").toString(); s.now = TTL; String r3 = s.post("acme", "k1", "amount=300").toString();
          check("a key lives exactly 24 h: replayed at 86,399 s, a new charge at 86,400 s", r2.endsWith("(replayed)") && r3.equals("201 charged 300 as ch_2") && b.ledger.size() == 2); }
        { Bank b = bank(1000); Service s = fac.make(b); String a = s.post("acme", null, "amount=300").toString(), c = s.post("acme", "a b", "amount=300").toString(), d = s.post("acme", "k".repeat(65), "amount=300").toString(), e = s.post("acme", "k1", "amount=0").toString(), f = s.post("acme", "k1", "amount=300").toString();
          check("a missing or bad key and a bad amount are refused before anything is reserved", a.equals("400 missing or bad Idempotency-Key") && c.equals(a) && d.equals(a) && e.equals("400 bad amount") && f.equals("201 charged 300 as ch_1")); }
        { boolean ok = true; for (long sd = 1; sd <= 2_000 && ok; sd++) ok = randomRun(fac, sd);
          check("2,000 random runs (two accounts, retries, faults, lease and 24 h edges, top-ups, bad input) match the model", ok); }
        quiet = false; return failed == f0;
    }

    public static void main(String[] args) {
        System.out.println("demo: acme has 1,000; each line is one POST /charges with an Idempotency-Key:");
        Bank b = bank(1000); Service s = new Service(b);
        Object[][] steps = {
            {"t=0     k1 amount=300", (Supplier<Object>) () -> s.post("acme", "k1", "amount=300")},
            {"t=2     k1 amount=300 (the client didn't see the answer)", (Supplier<Object>) () -> { s.now = 2; return s.post("acme", "k1", "amount=300"); }},
            {"t=3     k1 amount=500 (a bug reuses the key)", (Supplier<Object>) () -> { s.now = 3; return s.post("acme", "k1", "amount=500"); }},
            {"t=10    k2 amount=200, worker dies after charging", (Supplier<Object>) () -> { s.now = 10; b.next = Fault.CRASH_AFTER_CHARGE; return s.post("acme", "k2", "amount=200"); }},
            {"t=20    k2 amount=200 (retry within the lease)", (Supplier<Object>) () -> { s.now = 20; return s.post("acme", "k2", "amount=200"); }},
            {"t=40    k2 amount=200 (lease over: take over)", (Supplier<Object>) () -> { s.now = 40; return s.post("acme", "k2", "amount=200"); }},
            {"t=50    k3 amount=900", (Supplier<Object>) () -> { s.now = 50; return s.post("acme", "k3", "amount=900"); }},
            {"t=60    k4 amount=100, gateway down", (Supplier<Object>) () -> { s.now = 60; b.next = Fault.GATEWAY_DOWN; return s.post("acme", "k4", "amount=100"); }},
            {"t=61    k4 amount=100 (retry)", (Supplier<Object>) () -> { s.now = 61; return s.post("acme", "k4", "amount=100"); }},
            {"t=62    no key", (Supplier<Object>) () -> { s.now = 62; return s.post("acme", null, "amount=100"); }},
            {"balance and ledger", (Supplier<Object>) () -> b.balance.get("acme") + " | " + b.ledger}};
        for (Object[] st : steps) System.out.printf("  %-56s -> %s%n", st[0], ((Supplier<?>) st[1]).get());
        System.out.println("tests on the real design:");
        boolean ok = suite(Service::new, true);
        System.out.println("  " + passed + " passed, " + failed + " failed -> " + (ok ? "ALL PASS" : "BROKEN"));
        System.out.println("mutants (each must be killed):");
        Map<String, Factory> muts = new LinkedHashMap<>();
        muts.put("GlobalKeys", GlobalKeys::new); muts.put("NoFingerprint", NoFingerprint::new); muts.put("IgnoreLease", IgnoreLease::new); muts.put("NoTakeOver", NoTakeOver::new);
        muts.put("ChargeAgain", ChargeAgain::new); muts.put("ForgetClientErrors", ForgetClientErrors::new); muts.put("KeepServerErrors", KeepServerErrors::new); muts.put("TtlEdge", TtlEdge::new);
        int killed = 0; StringBuilder alone = new StringBuilder();
        for (var mu : muts.entrySet()) {
            int ps = passed, fl = failed; boolean survived; String threw = null;
            try { survived = suite(mu.getValue(), false); } catch (Throwable e2) { survived = false; threw = e2.getClass().getSimpleName(); }
            int fails = failed - fl; passed = ps; failed = fl; if (!survived) killed++;
            System.out.println("  " + mu.getKey() + ": " + (survived ? "SURVIVED" : threw != null ? "killed (" + fails + " failing tests, then a test threw " + threw + ")" : "killed (" + fails + " failing tests)"));
            int bad = 0; for (long sd = 1; sd <= 2_000; sd++) { boolean same; try { same = randomRun(mu.getValue(), sd); } catch (Throwable e3) { same = false; } if (!same) bad++; }
            alone.append(String.format("  %-20s fails %,d of 2,000 random runs%n", mu.getKey(), bad));
        }
        System.out.println("  " + killed + "/" + muts.size() + " mutants killed");
        System.out.println("random runs alone (no hand-written test):"); System.out.print(alone);
        int realBad = 0; for (long sd = 1; sd <= 2_000; sd++) if (!randomRun(Service::new, sd)) realBad++;
        System.out.println("  real design          fails " + realBad + " of 2,000 random runs");
    }
}
```

Real output (JDK 21):

```text
demo: acme has 1,000; each line is one POST /charges with an Idempotency-Key:
  t=0     k1 amount=300                                    -> 201 charged 300 as ch_1
  t=2     k1 amount=300 (the client didn't see the answer) -> 201 charged 300 as ch_1 (replayed)
  t=3     k1 amount=500 (a bug reuses the key)             -> 422 key already used for a different request
  t=10    k2 amount=200, worker dies after charging        -> 0 worker crashed after charging
  t=20    k2 amount=200 (retry within the lease)           -> 409 request in progress, retry later
  t=40    k2 amount=200 (lease over: take over)            -> 201 charged 200 as ch_2
  t=50    k3 amount=900                                    -> 402 insufficient funds
  t=60    k4 amount=100, gateway down                      -> 503 gateway unavailable, retry
  t=61    k4 amount=100 (retry)                            -> 201 charged 100 as ch_3
  t=62    no key                                           -> 400 missing or bad Idempotency-Key
  balance and ledger                                       -> 400 | [ch_1 acme 300, ch_2 acme 200, ch_3 acme 100]
tests on the real design:
  PASS the first request charges once and answers 201
  PASS a retry with the same key and body replays the answer and doesn't charge again
  PASS the same key with a different body is refused with 422
  PASS while the first attempt holds its 30 s lease, a retry gets 409
  PASS after the lease, a retry takes over a request that already charged, and finishes without charging again
  PASS after the lease, a request that crashed before charging is charged exactly once
  PASS 402 insufficient funds is a final answer: replayed even after a top-up
  PASS 503 gateway unavailable isn't stored: the same key works on retry
  PASS keys are scoped per account: two merchants may both use 'k1'
  PASS a key lives exactly 24 h: replayed at 86,399 s, a new charge at 86,400 s
  PASS a missing or bad key and a bad amount are refused before anything is reserved
  PASS 2,000 random runs (two accounts, retries, faults, lease and 24 h edges, top-ups, bad input) match the model
  12 passed, 0 failed -> ALL PASS
mutants (each must be killed):
  GlobalKeys: killed (2 failing tests)
  NoFingerprint: killed (2 failing tests)
  IgnoreLease: killed (2 failing tests)
  NoTakeOver: killed (3 failing tests)
  ChargeAgain: killed (2 failing tests)
  ForgetClientErrors: killed (2 failing tests)
  KeepServerErrors: killed (2 failing tests)
  TtlEdge: killed (2 failing tests)
  8/8 mutants killed
random runs alone (no hand-written test):
  GlobalKeys           fails 1,999 of 2,000 random runs
  NoFingerprint        fails 2,000 of 2,000 random runs
  IgnoreLease          fails 542 of 2,000 random runs
  NoTakeOver           fails 338 of 2,000 random runs
  ChargeAgain          fails 132 of 2,000 random runs
  ForgetClientErrors   fails 1,868 of 2,000 random runs
  KeepServerErrors     fails 769 of 2,000 random runs
  TtlEdge              fails 526 of 2,000 random runs
  real design          fails 0 of 2,000 random runs
```

## 8. How the built-in pieces work inside
> **In one line:** the JDK parts the design leans on.
>
> **Picture:** what's inside the cloakroom's cabinet.

| Built-in | Inside, as I know it | Used for |
|---|---|---|
| `HashMap` | an array of buckets; not safe for concurrent writers | the single-threaded service and the model |
| `ConcurrentHashMap.putIfAbsent` | an atomic check-and-insert for one key (it locks only that bucket) | claiming a key (§10) |
| `ConcurrentHashMap.get` then `put` | two separate atomic steps: another thread can run in between | the broken design in §10 |
| `synchronized` | one lock; every other thread waits | the "one lock" design |
| `String.matches` | a full-string regular expression match | key and amount validation |
| `enum` | a closed set of values | `Fault`, `Phase` |
| `record` | an immutable value with `equals` | `Response` |
| `CyclicBarrier` | starts all threads at the same moment | §10 |
| `AtomicLong` | a counter safe for many threads | counting charges and conflicts |

## 9. Dry run of the demo
> **In one line:** follow the records through the demo.
>
> **Picture:** the ticket stubs after each line.

| t | Request | What the service saw | Answer |
|---|---|---|---|
| 0 | k1, 300 | new | charged, 201, stored |
| 2 | k1, 300 | same body, response stored | replay |
| 3 | k1, 500 | different body | 422; the record is unchanged |
| 10 | k2, 200, crash after charge | new; charged (ch_2); phase CHARGED; no response stored | no answer |
| 20 | k2, 200 | lease until 40, not over | 409 |
| 40 | k2, 200 | lease over: take over at phase CHARGED | 201 with the same ch_2, no new charge |
| 50 | k3, 900 | new; balance 500 < 900 | 402, stored |
| 60 | k4, 100, gateway down | new; 503 | record removed |
| 61 | k4, 100 | new again | charged ch_3 |
| 62 | no key | invalid | 400 |

The ledger has exactly three charges (300, 200, 100) and the balance is 400.

## 10. Concurrency: duplicates at the same moment
> **In one line:** "is this key new?" and "it's mine now" must be one atomic step.
>
> **Picture:** eight people handing in the same ticket at eight windows at once; only one window may fetch the coat.

```java
import java.util.*; import java.util.concurrent.*; import java.util.concurrent.atomic.*; import java.util.concurrent.locks.*;

// 8 client threads send the same 10,000 idempotency keys in the same order, as if every request were sent 8 times at the same moment (a retry storm).
// A charge costs about 20 microseconds of work. Four ways to guard "is this key new?".
public class DoubleChargeRace {
    static final int THREADS = 8, KEYS = 10_000;
    static void work() { long end = System.nanoTime() + 20_000; while (System.nanoTime() < end) { } }
    interface Store { String post(String key); }

    static final class Counters { final AtomicLong charges = new AtomicLong(), conflicts = new AtomicLong(), replays = new AtomicLong(), errors = new AtomicLong(); }

    static Store plainMap(Counters c) {                                          // HashMap, no lock: check, then act
        Map<String, String> m = new HashMap<>();
        return k -> { String v = m.get(k); if (v != null) { if (v.equals("running")) { c.conflicts.incrementAndGet(); return "409"; } c.replays.incrementAndGet(); return v; }
                      m.put(k, "running"); work(); c.charges.incrementAndGet(); m.put(k, "done"); return "done"; };
    }
    static Store checkThenAct(Counters c) {                                      // ConcurrentHashMap, but get and put are two steps
        ConcurrentHashMap<String, String> m = new ConcurrentHashMap<>();
        return k -> { String v = m.get(k); if (v != null) { if (v.equals("running")) { c.conflicts.incrementAndGet(); return "409"; } c.replays.incrementAndGet(); return v; }
                      m.put(k, "running"); work(); c.charges.incrementAndGet(); m.put(k, "done"); return "done"; };
    }
    static Store oneLock(Counters c) {                                           // everything, the charge included, under one lock
        Map<String, String> m = new HashMap<>(); Object lock = new Object();
        return k -> { synchronized (lock) { String v = m.get(k); if (v != null) { c.replays.incrementAndGet(); return v; }
                      work(); c.charges.incrementAndGet(); m.put(k, "done"); return "done"; } };
    }
    static Store claim(Counters c) {                                             // putIfAbsent claims the key atomically; the charge runs outside any lock
        ConcurrentHashMap<String, String> m = new ConcurrentHashMap<>();
        return k -> { String v = m.putIfAbsent(k, "running");
                      if (v != null) { if (v.equals("running")) { c.conflicts.incrementAndGet(); return "409"; } c.replays.incrementAndGet(); return v; }
                      work(); c.charges.incrementAndGet(); m.put(k, "done"); return "done"; };
    }

    static void run(String name, java.util.function.Function<Counters, Store> make) throws Exception {
        Counters c = new Counters(); Store s = make.apply(c); List<String> keys = new ArrayList<>(); for (int i = 0; i < KEYS; i++) keys.add("order-" + i);
        CyclicBarrier start = new CyclicBarrier(THREADS); ExecutorService pool = Executors.newFixedThreadPool(THREADS); List<Future<?>> fs = new ArrayList<>();
        long[] t0 = new long[1];
        for (int t = 0; t < THREADS; t++) { final int seed = t; fs.add(pool.submit(() -> {
            List<String> mine = keys;
            start.await(); if (seed == 0) t0[0] = System.nanoTime();
            for (String k : mine) { try { s.post(k); } catch (RuntimeException e) { c.errors.incrementAndGet(); } }
            return null; })); }
        for (Future<?> f : fs) f.get(); long ms = (System.nanoTime() - t0[0]) / 1_000_000; pool.shutdown();
        long requests = (long) THREADS * KEYS;
        System.out.printf("  %-44s %,6d charges for %,d keys (%,5d extra) | 409 in progress %,6d | replays %,6d | exceptions %,d | %,4d ms, %,7.0f requests/s%n",
                name, c.charges.get(), KEYS, c.charges.get() - KEYS, c.conflicts.get(), c.replays.get(), c.errors.get(), ms, requests * 1000.0 / Math.max(ms, 1));
    }

    public static void main(String[] a) throws Exception {
        System.out.printf("%d threads x %,d keys = %,d requests, every key sent by every thread in the same order; a charge takes about 20 us:%n", THREADS, KEYS, THREADS * KEYS);
        run("HashMap, no lock (check, then act)", DoubleChargeRace::plainMap);
        run("ConcurrentHashMap get, then put", DoubleChargeRace::checkThenAct);
        run("one lock around everything", DoubleChargeRace::oneLock);
        run("putIfAbsent claim, charge outside the lock", DoubleChargeRace::claim);
    }
}
```

Real output (JDK 21):

```text
8 threads x 10,000 keys = 80,000 requests, every key sent by every thread in the same order; a charge takes about 20 us:
  HashMap, no lock (check, then act)           11,154 charges for 10,000 keys (1,154 extra) | 409 in progress 49,474 | replays 19,372 | exceptions 0 |   42 ms, 1,904,762 requests/s
  ConcurrentHashMap get, then put              11,686 charges for 10,000 keys (1,686 extra) | 409 in progress 46,750 | replays 21,564 | exceptions 0 |   50 ms, 1,600,000 requests/s
  one lock around everything                   10,000 charges for 10,000 keys (    0 extra) | 409 in progress      0 | replays 70,000 | exceptions 0 |  220 ms, 363,636 requests/s
  putIfAbsent claim, charge outside the lock   10,000 charges for 10,000 keys (    0 extra) | 409 in progress 54,453 | replays 15,547 | exceptions 0 |   37 ms, 2,162,162 requests/s
```

Over 7 runs:

| Design | Extra charges (of 10,000 keys) | 409 answers | Time | Requests/s |
|---|---|---|---|---|
| `HashMap`, no lock | 1,154–5,302 | 48,109–53,629 | 42–76 ms | about 1.05M–1.90M |
| `ConcurrentHashMap` `get`, then `put` | 1,686–2,698 | 46,750–51,655 | 50–60 ms | about 1.33M–1.60M |
| One lock around everything | 0 | 0 | 220–244 ms | about 328k–364k |
| `putIfAbsent` claim, charge outside the lock | 0 | 54,453–63,659 | 32–37 ms | about 2.16M–2.50M |

- **Check, then act** lets two threads both see "no record" before either writes one; both charge. A thread-safe map doesn't help, because the problem is the gap between two calls.
- **One lock** is correct, but it holds the lock during the 20 µs charge, so the 10,000 charges run one after another (10,000 × 20 µs = 200 ms, plus overhead). Duplicates wait and then get a replay.
- **`putIfAbsent`** claims the key in one atomic step; only the winner charges, outside any lock, so different keys run in parallel. Duplicates that arrive while it's running get 409 and retry; later ones get the replay.
- **Across servers** the same rule applies to the shared store: an `INSERT` that fails on a unique key (`ON CONFLICT DO NOTHING`), a Redis `SET key value NX PX 30000`, or a conditional write in DynamoDB, as I know them. Not run here.
- **The lease** in the real design (§7) is what makes the claim safe against crashes: a claim without an expiry would block the key forever if the winner died.

## 11. Extensibility: likely follow-ups
> **In one line:** each follow-up changes one part.
>
> **Picture:** new requests from the payments team.

| Follow-up | Change |
|---|---|
| Many servers | records in a shared store with an atomic claim (unique insert, `SET NX`); the lease as a column with the owner's id; take over with a conditional update on `leaseUntil` |
| Multi-step flows (charge, then email, then ledger) | more phases as recovery points; each step idempotent itself (pass the key to the gateway too) |
| Responses with large bodies | store the status and a pointer, or recompute from the stored charge id |
| A key for every write endpoint | a filter or interceptor that wraps every POST; the fingerprint includes the path |
| Proving what happened | an audit log of every attempt with the key, phase and outcome |
| Clients without keys | derive one from the request (account + order id), or refuse POSTs without a key |

## 12. Common mistakes
> **In one line:** each of these has charged someone twice.
>
> **Picture:** the cloakroom's incident board.

1. "Check, then act" with any map, thread-safe or not (§10).
2. Global keys instead of per account (`GlobalKeys`).
3. Not comparing the request body (`NoFingerprint`): a reused key returns someone else's answer.
4. Claims without a lease: one crash blocks the key forever (`NoTakeOver`), or no claim at all (`IgnoreLease`).
5. No recovery point: the retry charges again (`ChargeAgain`).
6. Storing 5xx answers (`KeepServerErrors`): the client can never succeed with that key.
7. Not storing 4xx answers like 402 (`ForgetClientErrors`): the retry succeeds later, after the client already showed "payment failed".
8. Reserving the key before validating, so a fixed request can't use it.
9. Off-by-one expiry (`TtlEdge`), or a TTL shorter than the clients' retry window.
10. Holding a lock while calling the gateway (§10: everything serialised).

## 13. Every-corner checklist
> **In one line:** go through this before you say "done".
>
> **Picture:** the pre-flight card.

- [ ] Key format and scope (per account, per endpoint) written down.
- [ ] Fingerprint: what's compared (body, path, amount, currency).
- [ ] Atomic claim with a lease; owner id in the lease.
- [ ] Phases saved after each external side effect.
- [ ] Which statuses are final (stored) and which are temporary (released).
- [ ] Replays marked so clients and logs can tell them apart.
- [ ] 409 handling documented for clients (retry with backoff).
- [ ] TTL longer than the clients' retry window; cleanup job for expired keys.
- [ ] Tests: concurrent duplicates, crash before and after the side effect, lease edge, TTL edge, 402 vs 503, two accounts.

## 14. Interview questions with answers
> **In one line:** short answers you can say out loud.
>
> **Picture:** the interview room.

1. **What is an idempotency key?** A unique id the client sends so the server can recognise a retry and return the first answer instead of doing the work again.
2. **Two identical requests arrive together. What happens?** One claims the key atomically and runs; the other gets 409 (or waits) and later gets the replay.
3. **The worker dies after charging. What happens on retry?** After the lease expires, the retry takes over, sees phase CHARGED, and finishes without charging.
4. **The same key comes with a different amount?** 422: the key is bound to the first request.
5. **Which responses do you store?** Final ones: successes and business errors like 402. Not 5xx or timeouts, which must stay retryable.
6. **How long do you keep keys?** Longer than the clients retry, e.g. 24 hours; then a cleanup job deletes them.
7. **Why not just a unique constraint on the order id?** That works when the request has a natural unique id; a key generalises it to any POST and also gives you replayable responses.
8. **How does this work across servers?** A shared store with an atomic insert-if-absent and a lease column; take over with a conditional update.
9. **Is the gateway call itself idempotent?** It should be: pass your key (or charge id) to the gateway too, so a timeout between you and the gateway can't double-charge either.
10. **How do you test it?** A model on random sequences with faults, hand tests for crashes before and after the charge and for the lease and TTL edges, and a thread race.

## 15. Scenario-based questions
> **In one line:** symptoms and the first thing to check.
>
> **Picture:** the support queue.

1. **"A customer was charged twice after the app showed a spinner."** The client retried; the server checked then acted, or the claim had no atomic step (§10).
2. **"A customer was charged twice after a deploy."** A worker died after charging and the retry had no recovery point (`ChargeAgain`).
3. **"One merchant's payment returned another merchant's response."** Keys weren't scoped per account.
4. **"After a gateway outage, retries keep returning 503 for hours."** 503 responses were stored (`KeepServerErrors`).
5. **"The app said 'payment failed', but the money was taken an hour later."** The 402 wasn't stored, and a later retry succeeded after a top-up (`ForgetClientErrors`).
6. **"Retries return 409 forever."** A claim without a lease, or no takeover after the lease.
7. **"Clients get 422 on legitimate retries."** The fingerprint includes something that changes between retries (a timestamp in the body); fingerprint only the meaningful fields.

## 16. Quick revision
> **In one line:** the sticky note.
>
> **Picture:** the card in your pocket.

- Per-account key + fingerprint; validate before reserving.
- Claim atomically with a lease (`putIfAbsent`, unique insert, `SET NX`); never check-then-act.
- Phases after each side effect; take over after the lease; continue from the phase.
- Store final answers (2xx, 402); release temporary ones (5xx).
- Replay marked; 409 means retry; keys live 24 h exactly.
