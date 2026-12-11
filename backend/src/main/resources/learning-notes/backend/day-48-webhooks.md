# Backend Day 48: Webhooks (signing with HMAC-SHA256 over "timestamp.body", checked against the raw bytes with a constant-time compare and a 5-minute window; retries where 12 attempts every 60 s gave up on all 1,000 events during a one-hour outage and backoff without jitter lost 400, while equal jitter delivered all 1,000; duplicate and out-of-order deliveries that left 198 of 500 subscriptions in the wrong state until sequence numbers fixed it; and one slow customer that made every other customer wait 174.2–184.9 ms at the median until each endpoint got its own queue)

**Goal:**
- Send events from your service to your customers' servers ("webhooks") so that every event arrives, nobody can fake or replay one, and one broken customer can't delay the rest.
- Receive webhooks from others (payments, Git hosting, messaging services) safely: check the signature correctly, handle duplicates and events that arrive out of order, and answer quickly.
- Ready for: "Design a webhook delivery system", "How do you secure webhooks?", "What happens when the customer's endpoint is down for a day?", "Why add jitter to retries?", "How do you make a webhook receiver idempotent?", "Events arrive out of order; what do you do?", "One customer's endpoint is slow; why are all customers late?"

**How this was verified, honestly:**
- All four programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, using only the JDK. No real HTTP was sent: the sender, the network and the endpoints are simulated in Java (a simulated clock in `RetrySchedule` and `OrderingDedupe`, `Thread.sleep` as the endpoint in `HeadOfLine`). Header formats of real providers are described as I know them, not run.
- The HMAC in `WebhookSigning` was checked against Python's `hmac` module: the same 64 hex digits (`4d74e1cc…0fc156`).
- Three programs print the same output every run: `WebhookSigning`, `RetrySchedule` (seeded random) and `OrderingDedupe` (seeded random). Each gave the same md5 on 3 runs.
- `HeadOfLine` uses real threads and real sleeps; its ranges come from 7 runs (6 before the build plus the one pasted).
- **Three things a run showed me:**
  - **Full jitter wasn't the winner in my setup.** It spread the retries best (busiest second 3–4 requests, over 6 seeds), but it gave up on 11–23 events: some retries fired almost at once, so 12 attempts ran out during the outage. Equal jitter (half fixed, half random) delivered all 1,000 with a busiest second of 5.
  - **Skipping duplicate ids alone barely helped the final state.** It stopped every double email, but 159 of 500 subscriptions still ended in the wrong status (against 198 with no protection), because the real problem was order, not repeats.
  - **My first head-of-line test showed nothing.** With 2% of webhooks going to the slow endpoint, its work fitted in the 8 workers and nobody waited. The problem appears once one endpoint alone needs more workers than the pool has (10% at 100 ms each here). Then a shared queue made all other customers wait.
- Builds on backend [Day 20](day-20-microservices-messaging.md) (messaging, at-least-once), [Day 29](day-29-resilience-patterns.md) (retries, bulkheads), [Day 41](day-41-java-httpclient-timeouts-retries.md) (HTTP timeouts and retries), [Day 43](day-43-applied-cryptography.md) (HMAC), [Day 47](day-47-multi-tenancy-tenant-isolation.md) (noisy neighbours).

---

## 1. Simple explanation
> **In one line:** a webhook is your server phoning the customer's server to say "something happened"; it must prove it's you, keep calling politely until answered, and never let one customer who doesn't pick up hold up the queue.
>
> **Picture:** a courier company. Each parcel carries a wax seal only the sender can make (the signature) and a date stamp (so an old parcel can't be delivered again). If nobody is home, the courier comes back later, waiting longer each time and not all couriers at the same minute (backoff with jitter). The recipient writes down every parcel number it has opened (deduplication) and ignores a letter older than the one it already read (sequence numbers). And a house where nobody answers gets its own pile of parcels, so the couriers keep delivering to the rest of the street (a queue per endpoint).

- **Why webhooks:** the customer doesn't have to ask you every few seconds ("anything new?"); you tell them when it happens.
- **What can go wrong:** a fake or replayed request, a customer server that's down or slow, duplicates (you retried after a lost "OK"), and events arriving in a different order than they happened.
- **The deal:** delivery is **at least once**, not exactly once. The receiver must cope with repeats and with order.

## 2. Key definitions
> **In one line:** the words in every webhook design.
>
> **Picture:** the courier's handbook glossary.

| Term | Meaning |
|---|---|
| Webhook | an HTTP POST from the sender to a URL the receiver registered, carrying an event |
| Event | a JSON object with an id, a type (`payment.succeeded`), a time and data |
| Endpoint | the receiver's URL, per customer (and sometimes per event type) |
| HMAC | a keyed hash: only someone with the shared secret can compute it; HMAC-SHA256 gives 64 hex digits |
| Signature header | e.g. `t=<seconds>,v1=<hmac hex>`: the timestamp and the HMAC of `t.body` |
| Replay | sending a captured genuine request again later |
| Tolerance window | how far the timestamp may be from the receiver's clock (5 minutes here) |
| Raw body | the exact bytes received, before any JSON parsing |
| Backoff | waiting longer after each failed attempt |
| Jitter | randomness in the wait, so retries don't arrive in waves |
| Dead letter | an event given up on, kept for inspection and manual replay |
| Idempotent receiver | one that gives the same result if the same event arrives twice |
| Sequence number | a per-object counter on each event, so a receiver can ignore older ones |
| Head-of-line blocking | work for a slow endpoint occupying the workers that everyone else needs |

## 3. Signing: HMAC over the timestamp and the raw body
> **In one line:** sign `timestamp.body` with a shared secret, and check it on the exact bytes received, within a window, comparing in constant time.
>
> **Picture:** a wax seal pressed over both the letter and its date stamp.

```java
import javax.crypto.Mac; import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets; import java.security.MessageDigest; import java.util.*;

// Signing webhooks: HMAC-SHA256 over "timestamp.body", checked against the raw bytes, with a 5-minute window
public class WebhookSigning {
    static String hmac(String secret, String msg) throws Exception {
        Mac m = Mac.getInstance("HmacSHA256"); m.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(m.doFinal(msg.getBytes(StandardCharsets.UTF_8)));
    }
    static String header(String secret, long t, String body) throws Exception { return "t=" + t + ",v1=" + hmac(secret, t + "." + body); }

    // the receiver: accept if any v1 matches any current secret and the timestamp is within the window
    static String verify(String header, String rawBody, long now, List<String> secrets) throws Exception {
        Long t = null; List<String> sigs = new ArrayList<>();
        for (String part : header.split(",")) {
            int eq = part.indexOf('='); if (eq < 0) return "REJECT malformed header";
            String k = part.substring(0, eq), v = part.substring(eq + 1);
            if (k.equals("t")) { try { t = Long.parseLong(v); } catch (NumberFormatException e) { return "REJECT malformed header"; } }
            else if (k.equals("v1")) sigs.add(v);
        }
        if (t == null || sigs.isEmpty()) return "REJECT malformed header";
        if (Math.abs(now - t) > 300) return "REJECT timestamp " + (now - t) + " s away (window 300 s)";
        for (String s : secrets) {
            byte[] want = hmac(s, t + "." + rawBody).getBytes(StandardCharsets.US_ASCII);
            for (String sig : sigs) if (MessageDigest.isEqual(want, sig.getBytes(StandardCharsets.US_ASCII))) return "ACCEPT";   // constant-time compare
        }
        return "REJECT bad signature";
    }
    // a weaker receiver: signs the body only, no timestamp
    static String verifyBodyOnly(String sig, String rawBody, String secret) throws Exception {
        return MessageDigest.isEqual(hmac(secret, rawBody).getBytes(), sig.getBytes()) ? "ACCEPT" : "REJECT bad signature";
    }

    public static void main(String[] a) throws Exception {
        String secret = "whsec_demo_2026", newSecret = "whsec_rotated_2027";
        long sent = 1_796_000_000L;                                           // seconds since 1970
        String body = "{\"id\":\"evt_1001\",\"type\":\"payment.succeeded\",\"amount\":100}";
        String h = header(secret, sent, body);
        System.out.println("body:   " + body);
        System.out.println("header: " + h);
        System.out.println();
        Object[][] cases = {
            {"genuine delivery, 2 s later", h, body, sent + 2, List.of(secret)},
            {"amount changed to 900 on the way", h, body.replace("100", "900"), sent + 2, List.of(secret)},
            {"same request replayed 10 minutes later", h, body, sent + 600, List.of(secret)},
            {"replayed with t changed to now", h.replace("t=" + sent, "t=" + (sent + 600)), body, sent + 600, List.of(secret)},
            {"receiver re-serialised the JSON (spaces)", h, body.replace(",", ", ").replace(":", ": "), sent + 2, List.of(secret)},
            {"receiver re-serialised the JSON (key order)", h, "{\"type\":\"payment.succeeded\",\"id\":\"evt_1001\",\"amount\":100}", sent + 2, List.of(secret)},
            {"receiver's clock 4 minutes behind", h, body, sent - 240, List.of(secret)},
            {"wrong secret configured", h, body, sent + 2, List.of("whsec_typo")},
            {"header without v1", "t=" + sent, body, sent + 2, List.of(secret)},
            {"rotation: signed with both, receiver has old", h + ",v1=" + hmac(newSecret, sent + "." + body), body, sent + 2, List.of(secret)},
            {"rotation: signed with both, receiver has new", h + ",v1=" + hmac(newSecret, sent + "." + body), body, sent + 2, List.of(newSecret)},
            {"rotation: signed with new only, receiver has old", header(newSecret, sent, body), body, sent + 2, List.of(secret)},
        };
        for (Object[] c : cases) {
            @SuppressWarnings("unchecked") List<String> s = (List<String>) c[4];
            System.out.printf("  %-48s -> %s%n", c[0], verify((String) c[1], (String) c[2], (Long) c[3], s));
        }
        System.out.println();
        String bodySig = hmac(secret, body);
        System.out.println("a receiver that signs the body only (no timestamp):");
        System.out.printf("  %-48s -> %s%n", "genuine delivery", verifyBodyOnly(bodySig, body, secret));
        System.out.printf("  %-48s -> %s%n", "same request replayed a month later", verifyBodyOnly(bodySig, body, secret));
        System.out.println();
        int differ = 0;                                                       // one changed character changes about half the signature
        for (int i = 0; i < 64; i++) differ += h.substring(h.indexOf("v1=") + 3).charAt(i) != hmac(secret, sent + "." + body.replace("100", "101")).charAt(i) ? 1 : 0;
        System.out.println("hex digits that differ between the signatures of amount 100 and amount 101: " + differ + " of 64");
    }
}
```

Real output (JDK 21):

```text
body:   {"id":"evt_1001","type":"payment.succeeded","amount":100}
header: t=1796000000,v1=4d74e1cc7bb78d1c203ef59886050e8eceb087235a686897c87be4a01e0fc156

  genuine delivery, 2 s later                      -> ACCEPT
  amount changed to 900 on the way                 -> REJECT bad signature
  same request replayed 10 minutes later           -> REJECT timestamp 600 s away (window 300 s)
  replayed with t changed to now                   -> REJECT bad signature
  receiver re-serialised the JSON (spaces)         -> REJECT bad signature
  receiver re-serialised the JSON (key order)      -> REJECT bad signature
  receiver's clock 4 minutes behind                -> ACCEPT
  wrong secret configured                          -> REJECT bad signature
  header without v1                                -> REJECT malformed header
  rotation: signed with both, receiver has old     -> ACCEPT
  rotation: signed with both, receiver has new     -> ACCEPT
  rotation: signed with new only, receiver has old -> REJECT bad signature

a receiver that signs the body only (no timestamp):
  genuine delivery                                 -> ACCEPT
  same request replayed a month later              -> ACCEPT

hex digits that differ between the signatures of amount 100 and amount 101: 60 of 64
```

- **A changed body or a changed timestamp breaks the signature.** The timestamp is inside the signed text, so an attacker can't refresh an old request ("replayed with t changed to now": rejected).
- **The window stops late replays.** The same request 10 minutes later was rejected. A replay **within** the 5 minutes still passes the signature check, which is why the receiver also skips repeated event ids (§5).
- **Check the raw bytes.** Re-serialising the JSON, even only adding spaces or reordering keys, gave "bad signature" both times, with the same data. In frameworks this is the classic bug: the body is parsed into an object before the signature filter sees it. Read the raw bytes first (in Spring, as I know it, take the body as a `String` or `byte[]`, not as a parsed object).
- **Compare in constant time.** `MessageDigest.isEqual` looks at every byte; `String.equals` stops at the first difference, which in theory lets an attacker learn the signature byte by byte by timing the answers. I didn't measure this; it's the standard advice.
- **Rotation:** for a while the sender signs with both secrets (two `v1` values), and receivers holding either secret accept. Signed with the new secret only, a receiver still holding the old one rejected it, so the order is: send both, update receivers, drop the old.
- **Without a timestamp,** a body-only signature accepted the same request "a month later": any captured request works forever.
- **One character changes almost everything.** Amount 100 vs 101 changed 60 of 64 hex digits, close to the 60 expected by chance (each digit differs with probability 15/16).
- **Clock skew:** a receiver 4 minutes behind still accepted; with more skew it would reject genuine requests. Keep servers on NTP and don't make the window tiny.

## 4. Retries: backoff, jitter and when to give up
> **In one line:** retry with growing waits and randomness, keep going for hours, and protect the endpoint when it comes back.
>
> **Picture:** a thousand couriers who found nobody home: if they all come back at the same minute, the door is mobbed again.

```java
import java.util.*;

// 1,000 webhooks created in a 10-second burst while the customer's endpoint is down for an hour.
// After it comes back it can answer 20 requests a second; extra requests in that second get 429 and count as failed attempts.
public class RetrySchedule {
    interface Policy { long delay(int attempt, Random r); }                   // seconds to wait after failed attempt number `attempt` (1-based)
    static final int N = 1000, DOWN_UNTIL = 3600, CAPACITY = 20, MAX_ATTEMPTS = 12, GIVE_UP_AFTER = 24 * 3600;

    static void run(String name, Policy p, long seed) { run(name, p, seed, MAX_ATTEMPTS); }
    static void run(String name, Policy p, long seed, int maxAttempts) {
        Random r = new Random(seed);
        PriorityQueue<long[]> q = new PriorityQueue<>(Comparator.<long[]>comparingLong(x -> x[0]).thenComparingLong(x -> x[1]));   // {time, id, attempt}
        long[] created = new long[N];
        for (int i = 0; i < N; i++) { created[i] = r.nextInt(10); q.add(new long[]{created[i], i, 1}); }
        Map<Long, Integer> perSecond = new HashMap<>(); long attempts = 0, lateAttempts = 0; int delivered = 0, gaveUp = 0, peak = 0; long peakAt = 0;
        List<Long> doneAt = new ArrayList<>();
        while (!q.isEmpty()) {
            long[] e = q.poll(); long t = e[0]; int id = (int) e[1], n = (int) e[2];
            attempts++; int c = perSecond.merge(t, 1, Integer::sum);
            if (t >= DOWN_UNTIL && c > peak) { peak = c; peakAt = t; }
            if (t >= DOWN_UNTIL) lateAttempts++;
            boolean ok = t >= DOWN_UNTIL && c <= CAPACITY;
            if (ok) { delivered++; doneAt.add(t); continue; }
            long next = t + p.delay(n, r);
            if (n >= maxAttempts || next - created[id] > GIVE_UP_AFTER) { gaveUp++; continue; }
            q.add(new long[]{next, id, n + 1});
        }
        Collections.sort(doneAt);
        String lastDone = doneAt.isEmpty() ? "-" : String.format("%,d s", doneAt.get(doneAt.size() - 1) - DOWN_UNTIL);
        String median = doneAt.isEmpty() ? "-" : String.format("%,d s", doneAt.get(doneAt.size() / 2) - DOWN_UNTIL);
        String busiest = lateAttempts == 0 ? "-" : String.format("%,d requests (at +%,d s)", peak, peakAt - DOWN_UNTIL);
        System.out.printf("  %-36s %,7d attempts (%,5d after recovery) | delivered %,5d, gave up %,5d | busiest second after recovery %s | median %s, last %s after recovery%n",
                name, attempts, lateAttempts, delivered, gaveUp, busiest, median, lastDone);
    }
    static long expo(int n) { return Math.min(10L << (n - 1), 3 * 3600); }          // 10 s, 20 s, 40 s, ... capped at 3 hours

    public static void main(String[] a) {
        System.out.printf("%,d events created in the first 10 s; endpoint down until %,d s, then %d requests/s; at most %d attempts within 24 h:%n", N, DOWN_UNTIL, CAPACITY, MAX_ATTEMPTS);
        run("every 60 s", (n, r) -> 60, 1);
        run("every 60 s, no attempt limit", (n, r) -> 60, 1, Integer.MAX_VALUE);
        run("exponential, no jitter", (n, r) -> expo(n), 1);
        run("exponential, full jitter", (n, r) -> 1 + (long) (r.nextDouble() * expo(n)), 1);
        run("exponential, equal jitter", (n, r) -> expo(n) / 2 + (long) (r.nextDouble() * (expo(n) / 2)), 1);
        System.out.println();
        System.out.println("full jitter with 5 different seeds (busiest second and last delivery):");
        for (long s = 2; s <= 6; s++) run("exponential, full jitter, seed " + s, (n, r) -> 1 + (long) (r.nextDouble() * expo(n)), s);
        System.out.println();
        System.out.println("the no-jitter schedule for one event (seconds after its first attempt):");
        long t = 0; StringJoiner j = new StringJoiner(", ");
        for (int n = 1; n <= MAX_ATTEMPTS; n++) { j.add(String.format("%,d", t)); t += expo(n); }
        System.out.println("  " + j);
    }
}
```

Real output (JDK 21):

```text
1,000 events created in the first 10 s; endpoint down until 3,600 s, then 20 requests/s; at most 12 attempts within 24 h:
  every 60 s                            12,000 attempts (    0 after recovery) | delivered     0, gave up 1,000 | busiest second after recovery - | median -, last - after recovery
  every 60 s, no attempt limit          63,063 attempts (3,063 after recovery) | delivered 1,000, gave up     0 | busiest second after recovery 126 requests (at +9 s) | median 125 s, last 369 s after recovery
  exponential, no jitter                11,400 attempts (2,400 after recovery) | delivered   600, gave up   400 | busiest second after recovery 126 requests (at +1,519 s) | median 6,635 s, last 16,879 s after recovery
  exponential, full jitter              11,070 attempts (  989 after recovery) | delivered   989, gave up    11 | busiest second after recovery 3 requests (at +826 s) | median 1,871 s, last 10,026 s after recovery
  exponential, equal jitter             10,319 attempts (1,000 after recovery) | delivered 1,000, gave up     0 | busiest second after recovery 5 requests (at +373 s) | median 652 s, last 5,036 s after recovery

full jitter with 5 different seeds (busiest second and last delivery):
  exponential, full jitter, seed 2      11,091 attempts (  978 after recovery) | delivered   978, gave up    22 | busiest second after recovery 4 requests (at +2,127 s) | median 1,955 s, last 9,916 s after recovery
  exponential, full jitter, seed 3      11,048 attempts (  982 after recovery) | delivered   982, gave up    18 | busiest second after recovery 3 requests (at +15 s) | median 1,934 s, last 9,654 s after recovery
  exponential, full jitter, seed 4      11,095 attempts (  977 after recovery) | delivered   977, gave up    23 | busiest second after recovery 4 requests (at +558 s) | median 1,971 s, last 10,076 s after recovery
  exponential, full jitter, seed 5      11,064 attempts (  987 after recovery) | delivered   987, gave up    13 | busiest second after recovery 3 requests (at +59 s) | median 1,790 s, last 9,882 s after recovery
  exponential, full jitter, seed 6      11,090 attempts (  980 after recovery) | delivered   980, gave up    20 | busiest second after recovery 4 requests (at +96 s) | median 1,809 s, last 9,925 s after recovery

the no-jitter schedule for one event (seconds after its first attempt):
  0, 10, 30, 70, 150, 310, 630, 1,270, 2,550, 5,110, 10,230, 20,470
```

- **Fixed retries every 60 s with a cap of 12** gave up on all 1,000 events: 12 attempts last 11 minutes, and the outage lasted an hour.
- **Fixed retries with no cap** delivered everything, but sent 63,063 requests (60,000 of them during the outage, at a server already down) and hit it with 126 in one second when it came back.
- **Exponential backoff without jitter** keeps the 1,000 events in step, because they were created within the same 10 s. Every retry wave arrives together (busiest second 126 against a capacity of 20). Most of each wave got 429, backed off again, and 400 events used up their 12 attempts. The schedule: 0, 10, 30, 70, … 20,470 s, so 12 attempts span about 5.7 hours.
- **Full jitter** (wait a random time between 0 and the backoff) spread the load best (busiest second 3–4 over 6 seeds), but some waits were close to 0, so 11–23 events ran out of attempts during the outage.
- **Equal jitter** (half the backoff fixed, plus a random half) spread the load almost as well (busiest second 5) and delivered all 1,000; the median event arrived 652 s after recovery.
- **What this means:** the cap on attempts and the backoff shape must be chosen together, to cover the outages you expect (many providers, as I know it, retry for one to three days). Count a time limit, not just attempts. After giving up, store the event as a dead letter, alert the customer, and let them replay it.
- **Respect the receiver:** honour `Retry-After` on 429 and 503; treat 4xx other than 408 and 429 as permanent (retrying a 400 won't fix it); disable an endpoint that has failed for days, and email its owner.

## 5. Duplicates and order at the receiver
> **In one line:** skip event ids you've already handled, and never let an older event overwrite a newer state.
>
> **Picture:** a reader who ticks off every letter number and ignores a letter dated before the last one they acted on.

```java
import java.util.*;

// 500 subscriptions change status 2-6 times each. Webhooks arrive at least once (10% twice), each after a random delay, so out of order.
// Four receivers. Each keeps the subscription's status and sends one email per event it acts on ("your payment failed").
public class OrderingDedupe {
    record Event(String id, int sub, int seq, String status, long sentAt) {}
    record Delivery(Event e, long arriveAt) {}
    static final String[] FLOW = {"active", "past_due", "active", "past_due", "cancelled", "active"};

    public static void main(String[] a) {
        Random r = new Random(48);
        int subs = 500; List<Event> events = new ArrayList<>(); String[] truth = new String[subs];
        long clock = 0;
        for (int s = 0; s < subs; s++) {
            int changes = 2 + r.nextInt(5);
            for (int k = 0; k < changes; k++) { clock += 1 + r.nextInt(3); events.add(new Event("evt_" + events.size(), s, k + 1, FLOW[k], clock + r.nextInt(5))); truth[s] = FLOW[k]; }
        }
        events.sort(Comparator.comparingLong(Event::sentAt));
        List<Delivery> ds = new ArrayList<>();
        for (Event e : events) {
            ds.add(new Delivery(e, e.sentAt() + r.nextInt(8)));                  // network and retry delays: 0-7 time units
            if (r.nextDouble() < 0.10) ds.add(new Delivery(e, e.sentAt() + 8 + r.nextInt(30)));   // a retry after a lost acknowledgement
        }
        ds.sort(Comparator.comparingLong(Delivery::arriveAt));
        int outOfOrder = 0; Map<Integer, Integer> seenSeq = new HashMap<>();
        for (Delivery d : ds) { int prev = seenSeq.getOrDefault(d.e().sub(), 0); if (d.e().seq() < prev) outOfOrder++; seenSeq.merge(d.e().sub(), d.e().seq(), Math::max); }
        System.out.printf("%,d events for %d subscriptions, %,d deliveries (%,d duplicates), %,d arrived after a newer event for the same subscription%n%n",
                events.size(), subs, ds.size(), ds.size() - events.size(), outOfOrder);

        for (String receiver : List.of("apply every delivery", "skip repeated event ids", "skip ids, ignore older sequence numbers", "skip ids, fetch the current status from the API")) {
            String[] state = new String[subs]; int[] lastSeq = new int[subs]; Set<String> seen = new HashSet<>(); Map<String, Integer> acted = new HashMap<>(); long apiCalls = 0;
            for (Delivery d : ds) {
                Event e = d.e();
                if (!receiver.equals("apply every delivery") && !seen.add(e.id())) continue;     // a repeated id: already handled
                if (receiver.startsWith("skip ids, ignore")) { if (e.seq() <= lastSeq[e.sub()]) continue; lastSeq[e.sub()] = e.seq(); state[e.sub()] = e.status(); }
                else if (receiver.startsWith("skip ids, fetch")) { apiCalls++; state[e.sub()] = statusAt(events, e.sub(), d.arriveAt()); }
                else state[e.sub()] = e.status();
                acted.merge(e.id(), 1, Integer::sum);                                          // the email for this event
            }
            int wrong = 0; for (int s = 0; s < subs; s++) if (!truth[s].equals(state[s])) wrong++;
            long twice = acted.values().stream().filter(c -> c > 1).count(), never = events.size() - acted.size();
            System.out.printf("  %-48s final status wrong %3d of %d | events acted on twice %3d | events skipped %3d | API calls %,d%n", receiver, wrong, subs, twice, never, apiCalls);
        }
    }
    // what the sender's API would answer at time t: the latest event already sent
    static String statusAt(List<Event> events, int sub, long t) {
        String s = null; int seq = 0;
        for (Event e : events) if (e.sub() == sub && e.sentAt() <= t && e.seq() > seq) { seq = e.seq(); s = e.status(); }
        return s;
    }
}
```

Real output (JDK 21):

```text
2,062 events for 500 subscriptions, 2,290 deliveries (228 duplicates), 667 arrived after a newer event for the same subscription

  apply every delivery                             final status wrong 198 of 500 | events acted on twice 228 | events skipped   0 | API calls 0
  skip repeated event ids                          final status wrong 159 of 500 | events acted on twice   0 | events skipped   0 | API calls 0
  skip ids, ignore older sequence numbers          final status wrong   0 of 500 | events acted on twice   0 | events skipped 501 | API calls 0
  skip ids, fetch the current status from the API  final status wrong   0 of 500 | events acted on twice   0 | events skipped   0 | API calls 2,062
```

- **Why duplicates happen:** the receiver processed the event but its "200 OK" was lost or too slow, so the sender retried (228 duplicates out of 2,290 deliveries here).
- **Why order breaks:** each delivery has its own delay and retries, so a later event can overtake an earlier one (667 deliveries arrived after a newer event for the same subscription).
- **Applying everything** sent 228 duplicate emails and left 198 of 500 subscriptions in the wrong final state.
- **Skipping repeated ids** stopped the duplicate emails, but 159 subscriptions were still wrong: order is a separate problem.
- **Ignoring older sequence numbers** fixed every final state, at a price: 501 events were skipped as stale. If a stale event still needs its own action (a receipt for each payment), separate per-event actions (deduplicated by id) from state updates (ordered by sequence).
- **Fetching the current state from the sender's API** on every event also fixed every state and skipped nothing, at the cost of 2,062 API calls (one per event). The webhook becomes just a hint to look. This is common advice from payment providers, as I know it.
- **Store the ids durably,** in the same transaction as the effect (a unique key on `event_id`), and keep them longer than the sender's retry period.
- **Answer fast:** verify, store the event, return 200, and process it in the background. A slow handler causes timeouts, which cause retries, which cause duplicates.

## 6. One slow customer must not delay the others (timed)
> **In one line:** give every endpoint its own queue and a small limit of calls in flight, so a slow endpoint can't take all the workers.
>
> **Picture:** one house where nobody answers the door gets its own pile; the couriers keep delivering to the rest of the street.

```java
import java.util.*; import java.util.concurrent.*; import java.util.concurrent.atomic.*;

// 8 delivery workers, 20 customer endpoints. Endpoint 0 is slow (each call takes 100 ms); the others answer in 2 ms.
// 1,500 webhooks arrive about one per millisecond; 10% go to the slow endpoint, which alone needs more than 8 workers to keep up. The calls are simulated with Thread.sleep.
public class HeadOfLine {
    static final int WORKERS = 8, ENDPOINTS = 20, EVENTS = 1500;
    static final long SLOW_MS = 100, FAST_MS = 2;

    record Job(int endpoint) {}

    static void report(String name, List<Long> fastWaitsNs, long slowLastMs, long allDoneMs) {
        long[] w = fastWaitsNs.stream().mapToLong(Long::longValue).sorted().toArray();
        System.out.printf("  %-44s fast endpoints: median wait %7.1f ms, p99 %7.1f ms, max %7.1f ms | slow endpoint's last delivery at %,6d ms | all done at %,6d ms%n",
                name, w[w.length / 2] / 1e6, w[(int) (w.length * 0.99)] / 1e6, w[w.length - 1] / 1e6, slowLastMs, allDoneMs);
    }
    static List<Job> arrivals() {
        List<Job> js = new ArrayList<>(); Random r = new Random(7);
        for (int i = 0; i < EVENTS; i++) js.add(new Job(r.nextDouble() < 0.10 ? 0 : 1 + r.nextInt(ENDPOINTS - 1)));
        return js;
    }
    static void call(int endpoint) { try { Thread.sleep(endpoint == 0 ? SLOW_MS : FAST_MS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } }

    // design 1: every delivery goes into one shared queue in front of the pool
    static void shared() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(WORKERS); List<Long> waits = Collections.synchronizedList(new ArrayList<>());
        AtomicLong slowLast = new AtomicLong(); long t0 = System.nanoTime(); CountDownLatch done = new CountDownLatch(EVENTS);
        for (Job j0 : arrivals()) {
            long arrived = System.nanoTime(); int ep = j0.endpoint();
            pool.execute(() -> { long start = System.nanoTime(); if (ep != 0) waits.add(start - arrived); call(ep);
                if (ep == 0) slowLast.set((System.nanoTime() - t0) / 1_000_000); done.countDown(); });
            Thread.sleep(1);                                                   // about one webhook per millisecond
        }
        done.await(); long all = (System.nanoTime() - t0) / 1_000_000; pool.shutdown();
        report("one shared queue", waits, slowLast.get(), all);
    }

    // design 2: a queue per endpoint, and at most `cap` calls in flight per endpoint; the pool only sees runnable work
    static void perEndpoint(int cap) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(WORKERS); List<Long> waits = Collections.synchronizedList(new ArrayList<>());
        AtomicLong slowLast = new AtomicLong(); long t0 = System.nanoTime(); CountDownLatch done = new CountDownLatch(EVENTS);
        Object lock = new Object(); int[] inFlight = new int[ENDPOINTS]; List<ArrayDeque<Long>> waiting = new ArrayList<>();
        for (int i = 0; i < ENDPOINTS; i++) waiting.add(new ArrayDeque<>());
        class Runner { void start(int ep, long arrived) {
            pool.execute(() -> {
                long start = System.nanoTime(); if (ep != 0) waits.add(start - arrived); call(ep);
                if (ep == 0) slowLast.set((System.nanoTime() - t0) / 1_000_000); done.countDown();
                Long next; synchronized (lock) { next = waiting.get(ep).poll(); if (next == null) inFlight[ep]--; }
                if (next != null) start(ep, next);                             // keep this endpoint's slot: run its next webhook
            }); } }
        Runner run = new Runner();
        for (Job j0 : arrivals()) {
            long arrived = System.nanoTime(); int ep = j0.endpoint(); boolean go;
            synchronized (lock) { go = inFlight[ep] < cap; if (go) inFlight[ep]++; else waiting.get(ep).add(arrived); }
            if (go) run.start(ep, arrived);
            Thread.sleep(1);
        }
        done.await(); long all = (System.nanoTime() - t0) / 1_000_000; pool.shutdown();
        report("a queue per endpoint, at most " + cap + " in flight each", waits, slowLast.get(), all);
    }

    public static void main(String[] a) throws Exception {
        long slow = arrivals().stream().filter(j -> j.endpoint() == 0).count();
        System.out.printf("%d workers, %,d webhooks about 1 per ms, %d to the slow endpoint (%d ms each), the rest %d ms each:%n", WORKERS, EVENTS, slow, SLOW_MS, FAST_MS);
        shared();
        perEndpoint(2);
        perEndpoint(4);
    }
}
```

Real output (JDK 21):

```text
8 workers, 1,500 webhooks about 1 per ms, 143 to the slow endpoint (100 ms each), the rest 2 ms each:
  one shared queue                             fast endpoints: median wait   174.2 ms, p99   499.3 ms, max   501.4 ms | slow endpoint's last delivery at  2,241 ms | all done at  2,241 ms
  a queue per endpoint, at most 2 in flight each fast endpoints: median wait     0.1 ms, p99     0.3 ms, max     1.8 ms | slow endpoint's last delivery at  7,216 ms | all done at  7,216 ms
  a queue per endpoint, at most 4 in flight each fast endpoints: median wait     0.1 ms, p99     0.3 ms, max     2.3 ms | slow endpoint's last delivery at  3,634 ms | all done at  3,634 ms
```

Over 7 runs:

| Design | Fast endpoints' median wait | p99 wait | Slow endpoint's last delivery |
|---|---|---|---|
| One shared queue | 174.2–184.9 ms | 491.6–513.4 ms | 2,237–2,242 ms |
| Per endpoint, at most 2 in flight | 0.1 ms | 0.3 ms (max 1.8–3.2 ms) | 7,213–7,216 ms |
| Per endpoint, at most 4 in flight | 0.1 ms | 0.3 ms (max 0.6–2.3 ms) | 3,634–3,636 ms |

- **Shared queue:** the slow endpoint needed more than the 8 workers on its own (143 calls × 100 ms = 14.3 worker-seconds, arriving within the first 2 s), so the queue grew and every fast customer's webhook waited behind it; all work finished at about 2.2 s.
- **A queue per endpoint:** the slow endpoint holds at most 2 (or 4) workers; the rest keep serving fast endpoints: their median wait stayed at 0.1 ms and the worst wait in any run was 3.2 ms.
- **The trade-off:** the slow customer itself waits longer (its last delivery at about 7.2 s with 2 in flight, about 3.6 s with 4, against about 2.2 s when it could take every worker). That's the fair outcome: its slowness costs it, not everyone.
- **In production,** also set short timeouts (a few seconds; the slow endpoint here is a 100 ms stand-in), use a separate pool or circuit breaker for endpoints that keep timing out ([Day 29](day-29-resilience-patterns.md)), and keep per-endpoint queues in durable storage, not memory.

## 7. A delivery system, end to end
> **In one line:** an outbox in your database, a dispatcher, per-endpoint queues, signed attempts, a log of every attempt, and a way to replay.
>
> **Picture:** the courier depot's floor plan.

```text
 business transaction ── writes ──► outbox table (event id, type, data, created)      same DB transaction
                                       │
 dispatcher ── reads new rows ──► per-endpoint queues (subscription filter: which endpoints want this type)
                                       │
 delivery workers ── sign, POST, timeout ──► customer endpoint
          │ 2xx: done   │ 429/5xx/timeout: schedule retry with backoff + jitter   │ other 4xx or too old: dead letter
          ▼
 attempts log (endpoint, event, status, latency, response snippet) ──► customer dashboard: see and replay
```

- **Outbox:** writing the event in the same transaction as the business change means no event is lost if the process crashes between "commit" and "send" ([Day 31](day-31-event-sourcing-cqrs.md)).
- **Per-endpoint ordering:** if you promise order, deliver one event at a time per endpoint and object, and accept the throughput cost; most providers don't promise order, as I know it, and send sequence numbers or ask receivers to fetch.
- **Security on the sending side:** customers type URLs, so block private and local addresses (`127.0.0.1`, `169.254.169.254`, `10.x`) to prevent server-side request forgery, and re-check after DNS resolution.
- **Payloads:** small (ids plus key fields), versioned (`api_version`), with the event id and time inside the signed body.

## 8. Real systems (as I know them, not run)
> **In one line:** the same ideas in the providers you'll integrate with.
>
> **Picture:** other couriers' handbooks.

| Provider or tool | What it does |
|---|---|
| Stripe | `Stripe-Signature: t=…,v1=…` HMAC-SHA256 over `t.payload`, default tolerance 5 minutes; retries for up to about 3 days |
| GitHub | `X-Hub-Signature-256: sha256=…` HMAC of the body; a delivery id header; no timestamp in the signature, so receivers rely on the id to deduplicate |
| Slack | `X-Slack-Signature` over `v0:timestamp:body`, rejecting requests older than 5 minutes |
| Standard Webhooks (an open spec) | `webhook-id`, `webhook-timestamp`, `webhook-signature` headers, signing `id.timestamp.body` |
| Svix, Hookdeck | hosted webhook sending or receiving: retries, logs, replay |
| Spring | a `@PostMapping` that takes the raw body as `String` or `byte[]`, verifies, stores and returns 200 |

Exact header names and limits change; check each provider's current documentation.

## 9. Java built-ins used today, explained
> **In one line:** the JDK parts behind the four programs.
>
> **Picture:** the toolbox.

| Built-in | What it does | Used for |
|---|---|---|
| `Mac.getInstance("HmacSHA256")`, `SecretKeySpec` | keyed hash with a secret | signatures (§3) |
| `HexFormat.of().formatHex` (Java 17+) | bytes to lower-case hex | the `v1` value |
| `MessageDigest.isEqual` | compares byte arrays without stopping early | constant-time signature check |
| `StandardCharsets.UTF_8` | explicit encoding of the signed text | the same bytes on both sides |
| `PriorityQueue` with a `Comparator` | the next event by time | the simulated clock (§4) |
| `Random(seed)` | repeatable random numbers | jitter, delays, duplicates |
| `record` | small immutable data types | `Event`, `Delivery`, `Job` |
| `HashSet.add` returning `false` | "already seen" in one call | skipping duplicate ids |
| `Executors.newFixedThreadPool` | a pool of worker threads with one shared queue | §6 |
| `ArrayDeque` + a lock + an in-flight counter | a queue and a limit per endpoint | §6 |
| `CountDownLatch` | waits until all deliveries are done | §6 |
| `System.nanoTime()` | a clock for measuring intervals | waits |

## 10. Common mistakes
> **In one line:** each of these has caused a real outage, a fake payment or a pile of angry emails somewhere.
>
> **Picture:** the incident board.

1. No signature check, or checking a shared token in the URL that ends up in logs.
2. Verifying the parsed and re-serialised JSON instead of the raw bytes (§3: bad signature for the same data).
3. Comparing signatures with `String.equals`.
4. No timestamp in the signed text, or no window check (§3: accepted a month later).
5. Doing all the work before answering, so the sender times out and retries.
6. Not deduplicating by event id (§5: 228 duplicate emails).
7. Assuming events arrive in order (§5: 159–198 wrong final states).
8. Fixed retry intervals with a small cap (§4: all 1,000 given up), or no cap and no backoff (63,063 requests).
9. Backoff without jitter after a shared outage (§4: 126 requests in one second, 400 lost).
10. One shared delivery queue for all customers (§6).
11. Retrying permanent errors (400, 404) for days.
12. Accepting any customer URL, including internal addresses (SSRF).
13. No attempt log or replay button, so support can't answer "did you send it?"

## 11. Every-corner checklist
> **In one line:** go through this before you ship sending or receiving webhooks.
>
> **Picture:** the pre-flight card.

**Sending:**
- [ ] Events written to an outbox in the same transaction as the change.
- [ ] HMAC-SHA256 over id/timestamp and the body; secrets per endpoint; rotation with two signatures.
- [ ] Timeouts of a few seconds; 2xx means done; 429 and 5xx retried with backoff and jitter; `Retry-After` honoured.
- [ ] Retry for long enough (hours to days); then dead letter, alert, replay.
- [ ] A queue and an in-flight limit per endpoint; endpoints disabled after long failure.
- [ ] Event ids and per-object sequence numbers in the payload; payload versioned.
- [ ] URL checks against internal addresses; HTTPS only.
- [ ] An attempts log the customer can see.

**Receiving:**
- [ ] Raw bytes read before parsing; signature checked in constant time; timestamp within the window.
- [ ] Event ids stored with a unique key; duplicates acknowledged with 200 and skipped.
- [ ] Older sequence numbers ignored, or the current state fetched from the API.
- [ ] Store, return 200 fast, process in the background.
- [ ] Unknown event types acknowledged and ignored (new types appear).

## 12. Interview questions with answers
> **In one line:** short answers you can say out loud.
>
> **Picture:** the interview room.

1. **How do you secure webhooks?** HTTPS, plus an HMAC-SHA256 signature over a timestamp and the raw body with a per-endpoint secret; the receiver checks it in constant time and rejects old timestamps.
2. **Why include the timestamp in the signature?** So a captured request can't be replayed later; the window limits replays to a few minutes, and the event id catches the rest.
3. **Why verify the raw body?** Any re-serialisation changes the bytes (spaces, key order, number formats), so the HMAC no longer matches.
4. **Exactly once?** Not over a network: the sender can't tell "not received" from "received but the OK was lost". Deliver at least once and deduplicate by event id.
5. **Why jitter?** Events that failed together retry together; randomness spreads them so a recovering server isn't knocked down again.
6. **How long do you retry?** Long enough to cover a realistic outage (hours to days), with backoff; then dead letter, notify and allow replay.
7. **Out-of-order events?** Send a per-object sequence number or version and ignore older ones, or treat the webhook as a hint and fetch the current state.
8. **One customer's endpoint is slow. Why is everyone late, and how do you fix it?** Its calls fill the shared workers; use a queue and an in-flight limit per endpoint, short timeouts and circuit breakers.
9. **How does the receiver stay fast?** Verify, store, return 200, process asynchronously.
10. **What do you store per attempt?** Endpoint, event, attempt number, status code, latency, error, and the time; customers need it to debug.

## 13. Scenario-based questions
> **In one line:** symptoms you might see, and the first thing to check.
>
> **Picture:** the on-call phone.

1. **"Signature verification fails for every webhook, but the secret is right."** The framework parsed the JSON before the check; verify the raw bytes (§3).
2. **"Customers got two 'payment received' emails."** A retry after a slow or lost 200; deduplicate by event id and answer faster (§5).
3. **"A cancelled subscription shows as active."** An older `active` event arrived after `cancelled`; use sequence numbers or fetch (§5).
4. **"After yesterday's outage, the customer's server fell over again the moment it came back."** Retries without jitter arrived in waves (§4).
5. **"All customers' webhooks are delayed by minutes."** One endpoint is slow or timing out and fills the shared workers (§6).
6. **"A customer says we never sent the event."** Check the attempts log; if attempts ran out, it's in the dead letters; replay it.
7. **"Webhooks fail on one server only, with 'timestamp too old'."** That server's clock has drifted; fix NTP.
8. **"Someone registered http://169.254.169.254/ as their webhook URL."** An SSRF attempt on the cloud metadata service; validate URLs and resolved addresses.

## 14. Practice tasks and quick revision
> **In one line:** do the problems, then keep the card.
>
> **Picture:** the training ground and the sticky note.

**Practice:** [Day 48 practice problems](day-48-practice-problems.md): 12 problems that implement these rules by hand.

**Quick revision:**
- Sign `timestamp.body` (HMAC-SHA256); verify raw bytes, constant time, 5-minute window; rotate with two signatures.
- At least once: deduplicate by event id, durably.
- Order isn't guaranteed: sequence numbers or fetch the current state.
- Retries: backoff + jitter, a time limit of hours to days, dead letters, replay; honour `Retry-After`.
- A queue and an in-flight limit per endpoint; short timeouts; circuit breakers.
- Outbox for sending; store, 200, process later for receiving.
