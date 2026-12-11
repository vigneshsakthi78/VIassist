# Day 30: Design a Notification Service (templates with placeholders, channels as strategies, per-category opt-outs with SECURITY exempt, quiet hours in the user's own time zone, a deferred queue, a sliding-window rate limit, idempotency keys with a 24-hour window, retries with backoff and fallback channels, audit listeners, an injected clock, checked against a slow history-scanning model on 2,000 random sequences, which found a real bug)

**Goal:** design the low-level core of a notification service the way LLD rounds ask for it ("design a notification system that sends email, SMS and push"). A request names a user, a **template** and variables; the service **renders** the text (a missing variable is an error, never `{{name}}` in a customer's inbox), drops **duplicates** (same idempotency key within 24 hours), respects **opt-outs** per category and channel (security messages can't be opted out), holds non-urgent messages during **quiet hours** (22:00–07:00 in the user's time zone) and delivers them at 07:00, applies a **rate limit** (3 normal/low messages per user per rolling hour), and **delivers** through the template's channels in order, retrying transient failures with backoff and falling back to the next channel. Proved with 12 tests (including 2,000 random sequences compared with a slow model and an 8-thread test) and 8 mutants.

**Run:** `java NotificationLld.java` on JDK 21 (about a second). **Practice set:** [Day 30 practice problems](day-30-practice-problems.md). Related: [Day 11 rate limiter](day-11-rate-limiter.md), [Day 16 logger](day-16-logger-framework.md) (sinks), [Day 17 pub-sub](day-17-pub-sub-message-queue.md), [Day 26 job scheduler](day-26-job-scheduler.md) (delayed work), and the system-level view in [System Design Day 14](../system-design/day-14-notification-system.md).

**How this was verified:** the full program below was compiled and run with JDK 21 on 6 Dec 2026; its real output is pasted under it (it was also run 6 more times with identical output, the same md5 each time: 12/12 tests passed, all 8 mutants killed). The `Windows` program in §8 was run too (its numbers don't depend on timing). **Nothing is really sent:** channels are fakes that follow a script ("ok", "transient", "permanent"), and time comes from a fake clock in minutes, so every run is the same. Real providers (an SMTP relay, an SMS gateway, APNs/FCM for push) are behind the `Sender` interface and are described as I know them, not called.

**A real bug, found by the random test:** the first version ordered the deferred queue with `x[0] != y[0]` on boxed `Long` due times. `!=` compares object identity, not value, so two messages due at the same minute came out in arbitrary order; every hand-written test passed, and only the comparison with the slow model on random sequences caught it (seed 2: two deferred messages for one user were sent in the wrong order). §8 shows the trap.

---

## 1. Words you need today
> **In one line:** the vocabulary of notification design.
>
> **Picture:** a school office that sends messages to parents by text, email and the school app.

| Word | Meaning |
|---|---|
| template | the message text with placeholders (`Hi {{name}}, order {{order}} has shipped`), a category and channels to try |
| render | fill the placeholders with variables |
| channel | a way to reach someone: push, SMS, email |
| category | what kind of message: `SECURITY`, `ORDERS`, `MARKETING` |
| priority | `HIGH` (codes, alerts: never delayed or limited), `NORMAL`, `LOW` |
| opt-out | "don't send me MARKETING by push" |
| quiet hours | a time window (here 22:00–07:00 local) when non-urgent messages wait |
| idempotency key | a caller-chosen id; the same key twice is the same message |
| rate limit | at most N messages per user per time window |
| transient / permanent failure | "try again later" (a timeout, 503) / "this will never work" (no phone number, bounced address) |
| fallback | trying the next channel after one fails |
| deferred queue | messages waiting for a time (the end of quiet hours) |

## 2. Requirements
> **In one line:** agree on the rules before the classes.
>
> **Picture:** the rules pinned up in the school office.

Functional:
- `send(Request(user, template, vars, priority, key))` returns an outcome: `DELIVERED <channel> after n attempt(s), waited m min`, `DEFERRED until t`, `DUPLICATE`, `SKIPPED opted out`, `RATE_LIMITED`, `REJECTED missing <var>`, or `FAILED after n attempt(s)`.
- Rendering fails on a missing variable; the same (user, key) within 24 hours is a duplicate.
- Opt-outs per (category, channel); `SECURITY` can't be opted out.
- Quiet hours 22:00–07:00 in the user's time zone defer `NORMAL` and `LOW`; `tick()` delivers deferred messages when due.
- At most 3 `NORMAL`/`LOW` deliveries per user in any rolling 60 minutes; `HIGH` is never limited.
- Channels are tried in the template's order; up to 3 attempts per channel for transient failures (waiting 1 then 2 minutes); a permanent failure moves to the next channel at once.
- Listeners receive an audit line for every outcome.

Non-functional:
- Deterministic and testable: time and sending are injected.
- Safe to call from many threads.

Out of scope (say so): the real providers, delivery receipts and bounces, digests (batching many low-priority messages into one), localisation, a distributed queue (all in §11 and [System Design Day 14](../system-design/day-14-notification-system.md)).

## 3. Entities and responsibilities
> **In one line:** each class has one job.
>
> **Picture:** the office clerk, the message book, the parents' contact cards and the phone, post and app.

| Class | Responsibility |
|---|---|
| `NotificationService` | the pipeline: render → dedupe → opt-outs → quiet hours → rate limit → deliver with retries and fallback; the deferred queue; listeners |
| `Template` (record) | id, category, body with placeholders, channels in order |
| `User` | id, time-zone offset, opt-outs, which channels have an address |
| `Request` (record) | user, template, variables, priority, idempotency key |
| `Sender` (interface) | sends one message on one channel and reports ok / transient / permanent (Strategy; real providers live behind it) |
| `Clock` (interface) | the current time, injected (a fake in tests) |
| listeners (`Consumer<String>`) | audit, metrics (Observer) |

## 4. Class diagram
> **In one line:** one service, three collaborators injected, three small stores inside.
>
> **Picture:** the clerk's desk with a clock, a phone and a ledger.

```text
NotificationService ──► Clock (now)            ──► Sender (send(user, channel, text) -> ok | transient | permanent)
   │ users: Map<id, User>      templates: Map<id, Template>          listeners: List<Consumer<String>>
   │ seenKeys: Map<user|key, acceptedAt>        (dedupe, 24 h)
   │ sentLog: Map<user, Deque<time>>            (sliding window for the rate limit)
   │ deferred: PriorityQueue<(due, seq, user, template, text, priority)>   (quiet hours)
Template(id, category, body, channels)   User(id, tz, optOut{"CATEGORY:CHANNEL"}, hasAddress{channels})
Request(user, template, vars, priority HIGH|NORMAL|LOW, key)
```

## 5. APIs
> **In one line:** two calls and a listener hook.
>
> **Picture:** the clerk's two trays: "send now" and "send what's due".

```text
String       send(Request r)    -> outcome text (see §2)
List<String> tick()             -> outcomes of deferred messages that are now due, in due order
listeners.add(Consumer<String>) -> receives "[time] user/template: outcome" for every outcome
```

## 6. The key design decisions
> **In one line:** eight rules, each guarded by a test and a mutant.
>
> **Picture:** the eight lines on the office wall.

1. **Render strictly.** A missing variable is `REJECTED missing <name>`; nothing is sent (mutant `RenderLeavesPlaceholder` would send `{{order}}` to customers).
2. **Dedupe by (user, key) for 24 hours.** A retry from the caller doesn't send twice; after the window the key can be reused (mutant `DedupeForever` blocks it forever).
3. **Opt-outs per category and channel.** Opting out of marketing push doesn't stop order emails (mutant `OptOutAllCategories`), and `SECURITY` messages ignore opt-outs (mutant `SecurityCanOptOut`).
4. **Quiet hours in the user's time zone, wrapping past midnight.** `local >= 22:00 || local < 07:00` (mutant `QuietOnlyEvening` forgets the morning part). `HIGH` bypasses them (mutant `HighRespectsQuiet`). Deferred messages wait in a priority queue ordered by due time, then arrival.
5. **A sliding-window rate limit.** A deque of delivery times per user; drop entries older than 60 minutes, refuse if 3 remain. `HIGH` is never limited (mutant `LimitHighToo`); §8 shows why a fixed clock-hour counter isn't enough.
6. **Retry transient failures, then fall back.** Up to 3 attempts per channel with 1- and 2-minute waits (mutant `NoRetry` gives up after one); a permanent failure (including no address) moves on at once.
7. **Inject the clock and the sender.** Tests control time and failures exactly; real providers plug in without changing the service (Strategy, dependency inversion).
8. **One lock per service, listeners for side effects.** `send` and `tick` are `synchronized`, so the dedupe check-and-record and the rate-limit check-and-record are atomic; audit and metrics subscribe instead of being hard-coded.

## 7. The full program
> **In one line:** the whole design, a demo, 12 tests and 8 mutants in one file.
>
> **Picture:** the working office.

```java
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import java.util.regex.*;

public class NotificationLld {
    enum Channel { PUSH, SMS, EMAIL }
    enum Priority { HIGH, NORMAL, LOW }
    record Template(String id, String category, String body, List<Channel> channels) {}
    static final class User {
        final String id; final int tz;                                          // minutes east of UTC (IST = 330)
        final Set<String> optOut = new HashSet<>();                             // "CATEGORY:CHANNEL"
        final Set<Channel> hasAddress = EnumSet.allOf(Channel.class);
        User(String id, int tz) { this.id = id; this.tz = tz; }
    }
    interface Sender { String send(User u, Channel c, String text); }           // "ok", "transient" or "permanent"
    interface Clock { long now(); }                                             // minutes since the epoch, UTC
    record Request(String user, String template, Map<String, String> vars, Priority priority, String key) {}

    static class NotificationService {
        static final long DEDUPE_WINDOW = 24 * 60, RATE_WINDOW = 60; static final int RATE_LIMIT = 3; static final long[] BACKOFF = {1, 2};
        final Map<String, User> users; final Map<String, Template> templates; final Sender sender; final Clock clock;
        final Map<String, Long> seenKeys = new HashMap<>();                     // user|key -> when accepted
        final Map<String, Deque<Long>> sentLog = new HashMap<>();               // user -> delivery times of NORMAL/LOW messages
        final PriorityQueue<Object[]> deferred = new PriorityQueue<>(Comparator.comparingLong((Object[] x) -> (Long) x[0]).thenComparingLong(x -> (Long) x[1]));   // due time, then arrival order
        final List<Consumer<String>> listeners = new ArrayList<>(); long seq;
        NotificationService(Map<String, User> users, Map<String, Template> templates, Sender sender, Clock clock) { this.users = users; this.templates = templates; this.sender = sender; this.clock = clock; }

        // hooks (the mutants override one each)
        boolean quiet(int localMin) { return localMin >= 22 * 60 || localMin < 7 * 60; }        // 22:00-07:00 wraps past midnight
        boolean bypassQuiet(Priority p) { return p == Priority.HIGH; }
        boolean duplicate(Long seenAt, long now) { return seenAt != null && now - seenAt < DEDUPE_WINDOW; }
        boolean limited(Priority p) { return p != Priority.HIGH; }
        int maxAttempts() { return 3; }
        boolean optedOut(User u, String category, Channel c) { return !category.equals("SECURITY") && u.optOut.contains(category + ":" + c); }
        String render(String body, Map<String, String> vars) {
            Matcher m = Pattern.compile("\\{\\{(\\w+)}}").matcher(body); StringBuilder sb = new StringBuilder();
            while (m.find()) { String v = vars.get(m.group(1)); if (v == null) throw new IllegalArgumentException("missing " + m.group(1)); m.appendReplacement(sb, Matcher.quoteReplacement(v)); }
            m.appendTail(sb); return sb.toString();
        }

        String out(String who, String what) { String e = "[" + clock.now() + "] " + who + ": " + what; for (Consumer<String> l : listeners) l.accept(e); return what; }
        synchronized String send(Request r) {
            long now = clock.now(); User u = users.get(r.user()); Template t = templates.get(r.template()); String who = r.user() + "/" + r.template();
            String text;
            try { text = render(t.body(), r.vars()); } catch (IllegalArgumentException e) { return out(who, "REJECTED " + e.getMessage()); }
            String dk = r.user() + "|" + r.key();
            if (duplicate(seenKeys.get(dk), now)) return out(who, "DUPLICATE");
            seenKeys.put(dk, now);
            return attempt(u, t, text, r.priority(), now, who);
        }
        String attempt(User u, Template t, String text, Priority p, long now, String who) {
            List<Channel> chans = new ArrayList<>(); for (Channel c : t.channels()) if (!optedOut(u, t.category(), c)) chans.add(c);
            if (chans.isEmpty()) return out(who, "SKIPPED opted out");
            int local = (int) Math.floorMod(now + u.tz, 1440L);
            if (quiet(local) && !bypassQuiet(p)) {
                long due = now + (local >= 7 * 60 ? 1440 - local + 7 * 60 : 7 * 60 - local);   // the user's next 07:00
                deferred.add(new Object[]{due, ++seq, u, t, text, p, who}); return out(who, "DEFERRED until " + due);
            }
            Deque<Long> log = sentLog.computeIfAbsent(u.id, k -> new ArrayDeque<>());
            if (limited(p)) { while (!log.isEmpty() && log.peekFirst() <= now - RATE_WINDOW) log.pollFirst(); if (log.size() >= RATE_LIMIT) return out(who, "RATE_LIMITED"); }
            int attempts = 0; long waited = 0;
            for (Channel c : chans) {
                for (int k = 0; k < maxAttempts(); k++) {
                    attempts++;
                    String res = u.hasAddress.contains(c) ? sender.send(u, c, text) : "permanent";
                    if (res.equals("ok")) { if (limited(p)) log.addLast(now); return out(who, "DELIVERED " + c + " after " + attempts + " attempt(s), waited " + waited + " min"); }
                    if (res.equals("permanent")) break;                         // no point retrying: try the next channel
                    if (k < maxAttempts() - 1) waited += BACKOFF[k];
                }
            }
            return out(who, "FAILED after " + attempts + " attempt(s)");
        }
        synchronized List<String> tick() {                                      // deliver deferred messages that are due
            List<String> res = new ArrayList<>(); long now = clock.now();
            while (!deferred.isEmpty() && (Long) deferred.peek()[0] <= now) {
                Object[] d = deferred.poll();
                res.add(attempt((User) d[2], (Template) d[3], (String) d[4], (Priority) d[5], now, (String) d[6]));
            }
            return res;
        }
    }

    // ---------- mutants: each breaks one rule ----------
    static class QuietOnlyEvening extends NotificationService { QuietOnlyEvening(Map<String, User> u, Map<String, Template> t, Sender s, Clock c) { super(u, t, s, c); } boolean quiet(int m) { return m >= 22 * 60; } }
    static class HighRespectsQuiet extends NotificationService { HighRespectsQuiet(Map<String, User> u, Map<String, Template> t, Sender s, Clock c) { super(u, t, s, c); } boolean bypassQuiet(Priority p) { return false; } }
    static class DedupeForever extends NotificationService { DedupeForever(Map<String, User> u, Map<String, Template> t, Sender s, Clock c) { super(u, t, s, c); } boolean duplicate(Long seen, long now) { return seen != null; } }
    static class LimitHighToo extends NotificationService { LimitHighToo(Map<String, User> u, Map<String, Template> t, Sender s, Clock c) { super(u, t, s, c); } boolean limited(Priority p) { return true; } }
    static class NoRetry extends NotificationService { NoRetry(Map<String, User> u, Map<String, Template> t, Sender s, Clock c) { super(u, t, s, c); } int maxAttempts() { return 1; } }
    static class OptOutAllCategories extends NotificationService { OptOutAllCategories(Map<String, User> u, Map<String, Template> t, Sender s, Clock c) { super(u, t, s, c); }
        boolean optedOut(User u, String cat, Channel c) { return !cat.equals("SECURITY") && u.optOut.stream().anyMatch(x -> x.endsWith(":" + c)); } }
    static class SecurityCanOptOut extends NotificationService { SecurityCanOptOut(Map<String, User> u, Map<String, Template> t, Sender s, Clock c) { super(u, t, s, c); }
        boolean optedOut(User u, String cat, Channel c) { return u.optOut.contains(cat + ":" + c); } }
    static class RenderLeavesPlaceholder extends NotificationService { RenderLeavesPlaceholder(Map<String, User> u, Map<String, Template> t, Sender s, Clock c) { super(u, t, s, c); }
        String render(String body, Map<String, String> vars) { String r = body; for (var e : vars.entrySet()) r = r.replace("{{" + e.getKey() + "}}", e.getValue()); return r; } }
    interface Factory { NotificationService make(Map<String, User> u, Map<String, Template> t, Sender s, Clock c); }

    // ---------- fakes ----------
    static final class FakeClock implements Clock { long t; public long now() { return t; } }
    static final class ScriptedSender implements Sender {
        final Map<String, Deque<String>> script = new HashMap<>(); final List<String> sent = new ArrayList<>();
        public synchronized String send(User u, Channel c, String text) {
            Deque<String> d = script.get(u.id + ":" + c); String r = d == null || d.isEmpty() ? "ok" : d.pollFirst();
            if (r.equals("ok")) sent.add(u.id + " " + c + " " + text); return r;
        }
        void plan(String user, Channel c, String... results) { script.computeIfAbsent(user + ":" + c, k -> new ArrayDeque<>()).addAll(Arrays.asList(results)); }
    }
    static Map<String, Template> templates() {
        Map<String, Template> m = new LinkedHashMap<>();
        m.put("otp", new Template("otp", "SECURITY", "Your code is {{code}}", List.of(Channel.SMS, Channel.EMAIL)));
        m.put("shipped", new Template("shipped", "ORDERS", "Hi {{name}}, order {{order}} has shipped", List.of(Channel.PUSH, Channel.EMAIL)));
        m.put("promo", new Template("promo", "MARKETING", "{{name}}, 20% off this weekend", List.of(Channel.PUSH, Channel.EMAIL)));
        return m;
    }

    // ---------- a slow, independent model: full history lists, scanned for every decision ----------
    static final class Model {
        final Map<String, User> users; final Map<String, Template> tpl; final ScriptedSender sender; final FakeClock clock;
        final List<Object[]> accepted = new ArrayList<>();                     // {user|key, time}
        final List<Object[]> deliveries = new ArrayList<>();                   // {user, time} for NORMAL/LOW
        final List<Object[]> waiting = new ArrayList<>();                      // {due, order, user, template, text, priority, who}
        long order;
        Model(Map<String, User> u, Map<String, Template> t, ScriptedSender s, FakeClock c) { users = u; tpl = t; sender = s; clock = c; }
        String send(Request r) {
            Template t = tpl.get(r.template()); String text = t.body();
            for (String name : List.of("code", "name", "order")) if (text.contains("{{" + name + "}}")) { if (!r.vars().containsKey(name)) return "REJECTED missing " + firstMissing(t.body(), r.vars()); text = text.replace("{{" + name + "}}", r.vars().get(name)); }
            String dk = r.user() + "|" + r.key(); long now = clock.t;
            for (int i = accepted.size() - 1; i >= 0; i--) if (accepted.get(i)[0].equals(dk)) { if (now - (Long) accepted.get(i)[1] < 1440) return "DUPLICATE"; break; }
            accepted.add(new Object[]{dk, now});
            return attempt(users.get(r.user()), t, text, r.priority(), r.user() + "/" + r.template());
        }
        static String firstMissing(String body, Map<String, String> vars) {
            int i = 0; while ((i = body.indexOf("{{", i)) >= 0) { int j = body.indexOf("}}", i); String n = body.substring(i + 2, j); if (!vars.containsKey(n)) return n; i = j; } return "?";
        }
        String attempt(User u, Template t, String text, Priority p, String who) {
            long now = clock.t; List<Channel> ch = new ArrayList<>();
            for (Channel c : t.channels()) if (t.category().equals("SECURITY") || !u.optOut.contains(t.category() + ":" + c)) ch.add(c);
            if (ch.isEmpty()) return "SKIPPED opted out";
            long local = ((now + u.tz) % 1440 + 1440) % 1440;
            if (p != Priority.HIGH && (local < 420 || local >= 1320)) {
                long due = now; while (((due + u.tz) % 1440 + 1440) % 1440 != 420) due++;           // step minute by minute to 07:00
                if (due == now) due += 1440;
                waiting.add(new Object[]{due, ++order, u, t, text, p, who}); return "DEFERRED until " + due;
            }
            if (p != Priority.HIGH) { int recent = 0; for (Object[] d : deliveries) if (d[0].equals(u.id) && (Long) d[1] > now - 60) recent++; if (recent >= 3) return "RATE_LIMITED"; }
            int attempts = 0; long waited = 0;
            for (Channel c : ch) for (int k = 0; k < 3; k++) {
                attempts++; String res = u.hasAddress.contains(c) ? sender.send(u, c, text) : "permanent";
                if (res.equals("ok")) { if (p != Priority.HIGH) deliveries.add(new Object[]{u.id, now}); return "DELIVERED " + c + " after " + attempts + " attempt(s), waited " + waited + " min"; }
                if (res.equals("permanent")) break;
                if (k < 2) waited += k + 1;
            }
            return "FAILED after " + attempts + " attempt(s)";
        }
        List<String> tick() {
            List<String> res = new ArrayList<>();
            while (true) {
                Object[] best = null; for (Object[] w : waiting) if ((Long) w[0] <= clock.t && (best == null || (Long) w[0] < (Long) best[0] || ((Long) w[0]).equals(best[0]) && (Long) w[1] < (Long) best[1])) best = w;
                if (best == null) return res;
                waiting.remove(best); res.add(attempt((User) best[2], (Template) best[3], (String) best[4], (Priority) best[5], (String) best[6]));
            }
        }
    }
    static Map<String, User> randomUsers(Random r) {
        Map<String, User> m = new LinkedHashMap<>();
        for (String id : List.of("ana", "ben")) {
            User u = new User(id, new int[]{330, 0, -300, 345}[r.nextInt(4)]);
            for (String cat : List.of("ORDERS", "MARKETING", "SECURITY")) for (Channel c : Channel.values()) if (r.nextInt(5) == 0) u.optOut.add(cat + ":" + c);
            if (r.nextInt(4) == 0) u.hasAddress.remove(Channel.values()[r.nextInt(3)]);
            m.put(id, u);
        }
        return m;
    }
    static boolean randomRun(Factory f, long seed) {
        Random r = new Random(seed);
        long start = 29_000_000L + r.nextInt(1440);
        Map<String, User> u1 = randomUsers(new Random(seed * 7)), u2 = randomUsers(new Random(seed * 7));
        FakeClock c1 = new FakeClock(), c2 = new FakeClock(); c1.t = c2.t = start;
        ScriptedSender s1 = new ScriptedSender(), s2 = new ScriptedSender();
        NotificationService svc = f.make(u1, templates(), s1, c1); Model m = new Model(u2, templates(), s2, c2);
        String[] tids = {"otp", "shipped", "promo"}; String[] results = {"ok", "transient", "transient", "permanent"};
        for (int step = 0; step < 40; step++) {
            int what = r.nextInt(10);
            if (what < 6) {
                String user = r.nextBoolean() ? "ana" : "ben", tid = tids[r.nextInt(3)];
                Map<String, String> vars = new HashMap<>(); if (r.nextInt(8) != 0) vars.put("code", "4821"); if (r.nextInt(8) != 0) vars.put("name", user); if (r.nextInt(8) != 0) vars.put("order", "#" + r.nextInt(99));
                Priority p = tid.equals("otp") ? Priority.HIGH : Priority.values()[1 + r.nextInt(2)];
                if (r.nextInt(6) == 0) p = Priority.HIGH;
                Request q = new Request(user, tid, vars, p, "k" + r.nextInt(6));
                if (!svc.send(q).equals(m.send(q))) return false;
            } else if (what < 8) {
                long adv = new long[]{0, 1, 30, 59, 60, 61, 300, 600, 1439, 1440}[r.nextInt(10)]; c1.t += adv; c2.t += adv;
                if (!svc.tick().equals(m.tick())) return false;
            } else {
                String user = r.nextBoolean() ? "ana" : "ben"; Channel ch = Channel.values()[r.nextInt(3)]; String res = results[r.nextInt(4)];
                s1.plan(user, ch, res); s2.plan(user, ch, res);
            }
        }
        return s1.sent.equals(s2.sent);
    }

    // ---------- tests ----------
    static int passed = 0, failed = 0; static boolean quiet = false;
    static void check(String name, boolean ok) { if (ok) passed++; else { failed++; if (!quiet) System.out.println("  FAIL " + name); } }
    static final long DAY = 29_000_160L;                                        // a UTC midnight (minutes since the epoch: divisible by 1,440)
    static Object[] world(Factory f) {
        Map<String, User> users = new LinkedHashMap<>(); users.put("ana", new User("ana", 330)); users.put("ben", new User("ben", 0));
        FakeClock c = new FakeClock(); c.t = DAY + 8 * 60; ScriptedSender s = new ScriptedSender();   // 08:00 UTC = 13:30 for ana (IST)
        return new Object[]{f.make(users, templates(), s, c), c, s, users};
    }
    static Request req(String u, String t, Priority p, String key) { return new Request(u, t, Map.of("code", "4821", "name", u, "order", "#7"), p, key); }
    static boolean suite(Factory f, boolean verbose) {
        int p0 = passed, f0 = failed; quiet = !verbose;
        { Object[] w = world(f); NotificationService s = (NotificationService) w[0]; ScriptedSender sd = (ScriptedSender) w[2];
          check("render fills placeholders; a missing variable is REJECTED, not sent with {{...}}",
              s.send(req("ana", "shipped", Priority.NORMAL, "a")).startsWith("DELIVERED PUSH") && sd.sent.get(0).equals("ana PUSH Hi ana, order #7 has shipped")
              && s.send(new Request("ana", "shipped", Map.of("name", "ana"), Priority.NORMAL, "b")).equals("REJECTED missing order") && sd.sent.size() == 1); }
        { Object[] w = world(f); NotificationService s = (NotificationService) w[0]; FakeClock c = (FakeClock) w[1];
          String a = s.send(req("ana", "shipped", Priority.NORMAL, "k1")), b = s.send(req("ana", "shipped", Priority.NORMAL, "k1"));
          c.t += 1439; String d = s.send(req("ana", "shipped", Priority.NORMAL, "k1")); c.t += 1; String e = s.send(req("ana", "shipped", Priority.NORMAL, "k1"));
          check("the same key within 24 hours is a DUPLICATE; after 24 hours it is new", a.startsWith("DELIVERED") && b.equals("DUPLICATE") && d.equals("DUPLICATE") && e.startsWith("DELIVERED")); }
        { Object[] w = world(f); NotificationService s = (NotificationService) w[0]; @SuppressWarnings("unchecked") Map<String, User> us = (Map<String, User>) w[3];
          us.get("ana").optOut.add("MARKETING:PUSH"); us.get("ana").optOut.add("MARKETING:EMAIL"); us.get("ana").optOut.add("SECURITY:SMS");
          check("opt-outs are per category and channel; SECURITY messages can't be opted out",
              s.send(req("ana", "promo", Priority.LOW, "p")).equals("SKIPPED opted out") && s.send(req("ana", "shipped", Priority.NORMAL, "s")).startsWith("DELIVERED PUSH")
              && s.send(req("ana", "otp", Priority.HIGH, "o")).startsWith("DELIVERED SMS")); }
        { Object[] w = world(f); NotificationService s = (NotificationService) w[0]; FakeClock c = (FakeClock) w[1];
          c.t = DAY + 17 * 60;                                                  // 17:00 UTC = 22:30 IST for ana, 17:00 for ben
          String a = s.send(req("ana", "shipped", Priority.NORMAL, "q1")), b = s.send(req("ben", "shipped", Priority.NORMAL, "q2")), o = s.send(req("ana", "otp", Priority.HIGH, "q3"));
          c.t = DAY + 20 * 60; String a2 = s.send(req("ana", "promo", Priority.LOW, "q4"));   // 01:30 IST: after midnight, still quiet
          check("quiet hours 22:00-07:00 in the user's own time zone (wrapping past midnight); HIGH goes through",
              a.equals("DEFERRED until " + (DAY + 1440 + 90)) && b.startsWith("DELIVERED") && o.startsWith("DELIVERED SMS") && a2.equals("DEFERRED until " + (DAY + 1440 + 90))); }
        { Object[] w = world(f); NotificationService s = (NotificationService) w[0]; FakeClock c = (FakeClock) w[1];
          c.t = DAY + 17 * 60; s.send(req("ana", "shipped", Priority.NORMAL, "d1")); s.send(req("ana", "promo", Priority.LOW, "d2"));
          c.t = DAY + 1440 + 89; boolean early = s.tick().isEmpty(); c.t = DAY + 1440 + 90; List<String> due = s.tick();
          check("tick() delivers deferred messages at the user's 07:00, in order", early && due.size() == 2 && due.get(0).startsWith("DELIVERED PUSH") && due.get(1).startsWith("DELIVERED PUSH")); }
        { Object[] w = world(f); NotificationService s = (NotificationService) w[0]; FakeClock c = (FakeClock) w[1];
          List<String> r = new ArrayList<>(); for (int i = 0; i < 4; i++) r.add(s.send(req("ben", "promo", Priority.LOW, "r" + i)));
          String high = s.send(req("ben", "otp", Priority.HIGH, "r9")); c.t += 59; String still = s.send(req("ben", "promo", Priority.LOW, "r5")); c.t += 1; String ok = s.send(req("ben", "promo", Priority.LOW, "r6"));
          check("at most 3 NORMAL/LOW deliveries per user per rolling hour; HIGH is never limited",
              r.get(2).startsWith("DELIVERED") && r.get(3).equals("RATE_LIMITED") && high.startsWith("DELIVERED") && still.equals("RATE_LIMITED") && ok.startsWith("DELIVERED")); }
        { Object[] w = world(f); NotificationService s = (NotificationService) w[0]; ScriptedSender sd = (ScriptedSender) w[2];
          sd.plan("ben", Channel.PUSH, "transient", "transient");
          check("transient failures are retried with backoff on the same channel", s.send(req("ben", "shipped", Priority.NORMAL, "t1")).equals("DELIVERED PUSH after 3 attempt(s), waited 3 min")); }
        { Object[] w = world(f); NotificationService s = (NotificationService) w[0]; ScriptedSender sd = (ScriptedSender) w[2];
          sd.plan("ben", Channel.PUSH, "transient", "transient", "transient"); sd.plan("ben", Channel.EMAIL, "permanent");
          String a = s.send(req("ben", "shipped", Priority.NORMAL, "f1"));
          sd.plan("ben", Channel.PUSH, "permanent");
          String b = s.send(req("ben", "shipped", Priority.NORMAL, "f2"));
          check("after 3 transient failures, or one permanent failure, fall back to the next channel",
              a.equals("FAILED after 4 attempt(s)") && b.equals("DELIVERED EMAIL after 2 attempt(s), waited 0 min")); }
        { Object[] w = world(f); NotificationService s = (NotificationService) w[0]; @SuppressWarnings("unchecked") Map<String, User> us = (Map<String, User>) w[3];
          us.get("ben").hasAddress.remove(Channel.SMS);
          check("a channel without an address counts as a permanent failure", s.send(req("ben", "otp", Priority.HIGH, "n1")).equals("DELIVERED EMAIL after 2 attempt(s), waited 0 min")); }
        { Object[] w = world(f); NotificationService s = (NotificationService) w[0]; List<String> audit = new ArrayList<>(); s.listeners.add(audit::add);
          s.send(req("ana", "otp", Priority.HIGH, "x")); s.send(req("ana", "otp", Priority.HIGH, "x"));
          check("listeners get one audit line per outcome", audit.size() == 2 && audit.get(1).endsWith("ana/otp: DUPLICATE") && audit.get(0).startsWith("[" + (DAY + 480) + "]")); }
        { boolean ok = true; for (long seed = 1; seed <= 2_000 && ok; seed++) ok = randomRun(f, seed);
          check("2,000 random sequences of 40 steps match the slow model (outcomes and the exact messages sent)", ok); }
        { Object[] w = world(f); NotificationService s = (NotificationService) w[0]; ScriptedSender sd = (ScriptedSender) w[2]; ExecutorService ex = Executors.newFixedThreadPool(8); List<Future<String>> fu = new ArrayList<>();
          for (int t = 0; t < 8; t++) { int id = t; for (int i = 0; i < 100; i++) { int n = i; fu.add(ex.submit(() -> s.send(req("ben", "otp", Priority.HIGH, id + "-" + n)))); } fu.add(ex.submit(() -> s.send(req("ana", "otp", Priority.HIGH, "same")))); }
          int delivered = 0, dup = 0; for (Future<String> x : fu) try { String r = x.get(); if (r.startsWith("DELIVERED")) delivered++; else if (r.equals("DUPLICATE")) dup++; } catch (Exception e) { } ex.shutdown();
          check("8 threads: 800 distinct keys all delivered; the same key from 8 threads delivered once", delivered == 801 && dup == 7 && sd.sent.size() == 801); }
        quiet = false;
        return failed - f0 == 0 && passed - p0 == 12;
    }

    public static void main(String[] args) {
        Object[] w = world(NotificationService::new); NotificationService s = (NotificationService) w[0]; FakeClock c = (FakeClock) w[1]; ScriptedSender sd = (ScriptedSender) w[2];
        @SuppressWarnings("unchecked") Map<String, User> us = (Map<String, User>) w[3]; us.get("ana").optOut.add("MARKETING:PUSH");
        List<String> audit = new ArrayList<>(); s.listeners.add(audit::add);
        System.out.println("demo (times are minutes since the epoch; ana is in IST, UTC+5:30; ben in UTC):");
        System.out.println("  08:00 UTC ana shipped    -> " + s.send(req("ana", "shipped", Priority.NORMAL, "ord-7")));
        System.out.println("  08:00 UTC ana shipped    -> " + s.send(req("ana", "shipped", Priority.NORMAL, "ord-7")) + " (a retry with the same key)");
        System.out.println("  08:00 UTC ana promo      -> " + s.send(req("ana", "promo", Priority.LOW, "promo-1")) + " (push opted out for MARKETING)");
        sd.plan("ben", Channel.SMS, "transient", "permanent");
        System.out.println("  08:00 UTC ben otp        -> " + s.send(req("ben", "otp", Priority.HIGH, "otp-1")));
        System.out.println("  08:00 UTC ben shipped    -> " + s.send(new Request("ben", "shipped", Map.of("name", "ben"), Priority.NORMAL, "ord-8")));
        c.t = DAY + 17 * 60;
        System.out.println("  17:00 UTC ana shipped    -> " + s.send(req("ana", "shipped", Priority.NORMAL, "ord-9")) + " (22:30 for ana)");
        System.out.println("  17:00 UTC ana otp        -> " + s.send(req("ana", "otp", Priority.HIGH, "otp-2")));
        c.t = DAY + 1440 + 90;
        System.out.println("  next day 01:30 UTC tick  -> " + s.tick() + " (07:00 for ana)");
        System.out.println("  audit lines: " + audit.size() + ", last: " + audit.get(audit.size() - 1));
        System.out.println("tests on the real design:");
        boolean ok = suite(NotificationService::new, true);
        System.out.println("  " + passed + " passed, " + failed + " failed -> " + (ok ? "ALL PASS" : "BROKEN"));
        System.out.println("mutants (each must be killed):");
        Map<String, Factory> muts = new LinkedHashMap<>();
        muts.put("QuietOnlyEvening", QuietOnlyEvening::new); muts.put("HighRespectsQuiet", HighRespectsQuiet::new); muts.put("DedupeForever", DedupeForever::new); muts.put("LimitHighToo", LimitHighToo::new);
        muts.put("NoRetry", NoRetry::new); muts.put("OptOutAllCategories", OptOutAllCategories::new); muts.put("SecurityCanOptOut", SecurityCanOptOut::new); muts.put("RenderLeavesPlaceholder", RenderLeavesPlaceholder::new);
        int killed = 0;
        for (var m : muts.entrySet()) {
            int p = passed, fl = failed; boolean survived;
            try { survived = suite(m.getValue(), false); } catch (RuntimeException e2) { survived = false; }
            int fails = failed - fl; passed = p; failed = fl; if (!survived) killed++;
            System.out.println("  " + m.getKey() + ": " + (survived ? "SURVIVED" : "killed (" + fails + " failing tests)"));
        }
        System.out.println("  " + killed + "/" + muts.size() + " mutants killed");
    }
}
```

Real output (JDK 21):

```text
demo (times are minutes since the epoch; ana is in IST, UTC+5:30; ben in UTC):
  08:00 UTC ana shipped    -> DELIVERED PUSH after 1 attempt(s), waited 0 min
  08:00 UTC ana shipped    -> DUPLICATE (a retry with the same key)
  08:00 UTC ana promo      -> DELIVERED EMAIL after 1 attempt(s), waited 0 min (push opted out for MARKETING)
  08:00 UTC ben otp        -> DELIVERED EMAIL after 3 attempt(s), waited 1 min
  08:00 UTC ben shipped    -> REJECTED missing order
  17:00 UTC ana shipped    -> DEFERRED until 29001690 (22:30 for ana)
  17:00 UTC ana otp        -> DELIVERED SMS after 1 attempt(s), waited 0 min
  next day 01:30 UTC tick  -> [DELIVERED PUSH after 1 attempt(s), waited 0 min] (07:00 for ana)
  audit lines: 8, last: [29001690] ana/shipped: DELIVERED PUSH after 1 attempt(s), waited 0 min
tests on the real design:
  12 passed, 0 failed -> ALL PASS
mutants (each must be killed):
  QuietOnlyEvening: killed (2 failing tests)
  HighRespectsQuiet: killed (2 failing tests)
  DedupeForever: killed (2 failing tests)
  LimitHighToo: killed (3 failing tests)
  NoRetry: killed (3 failing tests)
  OptOutAllCategories: killed (2 failing tests)
  SecurityCanOptOut: killed (2 failing tests)
  RenderLeavesPlaceholder: killed (2 failing tests)
  8/8 mutants killed
```

## 8. How the built-in pieces work inside
> **In one line:** what the library calls used here do inside, with equivalent code and cost.
>
> **Picture:** opening the back of the office machines.

| Built-in | What it does inside | Equivalent idea | Cost |
|---|---|---|---|
| `Pattern.compile("\\{\\{(\\w+)}}")` + `Matcher.find` / `appendReplacement` / `appendTail` | finds each placeholder in order and copies the text between matches into a builder | `indexOf("{{")` in a loop (the model does this) | O(length) |
| `Matcher.quoteReplacement(v)` | escapes `$` and `\` so a value like `$5` isn't read as a group reference | - | O(length) |
| `PriorityQueue` with `Comparator.comparingLong(...).thenComparingLong(...)` | a binary heap; ties broken by the second key | a sorted list | O(log n) add/poll |
| `ArrayDeque` as the sliding window | a circular array; `peekFirst` / `pollFirst` / `addLast` | a linked list | O(1) |
| `Math.floorMod(now + tz, 1440L)` | the minute of the local day, never negative (west-of-UTC offsets are negative) | `((x % n) + n) % n` | O(1) |
| `EnumSet.allOf(Channel.class)` | a bit set over the enum's ordinals | `HashSet<Channel>` | O(1) |
| `synchronized` methods | one monitor per service; check-then-record steps can't interleave | a `ReentrantLock` | uncontended: cheap |
| `Long` boxing and `!=` | `!=` on boxed values compares **references**; autoboxing reuses cached objects only for -128..127 | `Long.compare`, `equals`, or primitive `long` | - |

Two things measured (`Windows`): the same 542 requests from a chatty sender over 3 days, limited to 3 per hour by a **fixed clock-hour counter** and by the **sliding log** used in the service; and the boxed-`Long` trap behind the bug described at the top:

```java
import java.util.*;

// 1. Rate limiting 3 messages per hour: a fixed clock-hour counter vs a sliding log, on the same requests.
// 2. The bug the random test found: comparing boxed Longs with != .
public class Windows {
    public static void main(String[] a) {
        Random r = new Random(30); List<Long> times = new ArrayList<>(); long t = 0;
        while (t < 3 * 24 * 60) { t += 1 + r.nextInt(15); times.add(t); }   // a chatty sender: a request every 1-15 minutes for 3 days
        for (String mode : new String[]{"fixed clock hour", "sliding 60 min"}) {
            List<Long> sent = new ArrayList<>(); long hour = -1; int inHour = 0; Deque<Long> log = new ArrayDeque<>();
            for (long x : times) {
                boolean ok;
                if (mode.startsWith("fixed")) { if (x / 60 != hour) { hour = x / 60; inHour = 0; } ok = inHour < 3; if (ok) inHour++; }
                else { while (!log.isEmpty() && log.peekFirst() <= x - 60) log.pollFirst(); ok = log.size() < 3; if (ok) log.addLast(x); }
                if (ok) sent.add(x);
            }
            int worst = 0; for (int i = 0; i < sent.size(); i++) { int j = i; while (j < sent.size() && sent.get(j) < sent.get(i) + 60) j++; worst = Math.max(worst, j - i); }
            System.out.printf("%-17s: %,d of %,d requests delivered; most in any 60 minutes: %d%n", mode, sent.size(), times.size(), worst);
        }
        Long x1 = 100L, y1 = 100L, x2 = 29_001_690L, y2 = 29_001_690L;
        System.out.println("boxed Long, 100 == 100 with != : " + (x1 != y1) + "   (small values come from a cache, so they are the same object)");
        System.out.println("boxed Long, 29001690 != 29001690: " + (x2 != y2) + "   (two different objects: != compares identity, not value)");
        System.out.println("Long.compare / equals            : " + (Long.compare(x2, y2) == 0) + " / " + x2.equals(y2));
    }
}
```

Real output (JDK 21):

```text
fixed clock hour : 217 of 542 requests delivered; most in any 60 minutes: 6
sliding 60 min   : 199 of 542 requests delivered; most in any 60 minutes: 3
boxed Long, 100 == 100 with != : false   (small values come from a cache, so they are the same object)
boxed Long, 29001690 != 29001690: true   (two different objects: != compares identity, not value)
Long.compare / equals            : true / true
```

- The fixed counter delivered more messages (217 vs 199) because it allows **6 within 60 minutes** across an hour boundary (3 at 08:59, 3 at 09:00); the sliding log never exceeded **3**. That's the difference between "3 per clock hour" and "3 per hour".
- `100L != 100L` was false (both from the cache) but `29001690L != 29001690L` was **true** here: two different objects. Small test values hide the bug; real timestamps expose it. Use primitives, `Long.compare` or `equals`.

## 9. Dry run of the demo
> **In one line:** follow the demo, line by line.
>
> **Picture:** the clerk's notebook for one day.

1. 08:00 UTC (13:30 for ana in IST): `shipped` renders, isn't a duplicate, ana hasn't opted out of `ORDERS`, it's not quiet, the rate log is empty → PUSH succeeds on the first attempt.
2. The same key again → `DUPLICATE` (within 24 hours).
3. `promo` for ana: she opted out of `MARKETING:PUSH`, so only EMAIL is left → delivered by EMAIL.
4. `otp` for ben (HIGH, `SECURITY`): SMS answers "transient" (wait 1 minute), then "permanent" → move to EMAIL, which works: **3 attempts, waited 1 minute**.
5. `shipped` for ben without `order` → `REJECTED missing order`.
6. 17:00 UTC is 22:30 for ana: `shipped` (NORMAL) is **deferred** until her 07:00, which is 01:30 UTC the next day (minute 29,001,690); the `otp` (HIGH) goes out at once by SMS.
7. Next day 01:30 UTC, `tick()` finds the deferred message due and delivers it by PUSH.
8. The audit listener received 8 lines, one per outcome.

## 10. Concurrency
> **In one line:** the check-and-record steps must be atomic; one lock is simplest, per-user locks scale better.
>
> **Picture:** one clerk with one ledger: two parents can't both be told "you're first".

- **What must be atomic:** "is this key new? record it" and "is the user under the limit? record the delivery". Done separately from two threads, both could pass. Here `send` and `tick` are `synchronized`; the 8-thread test (800 distinct HIGH codes for ben plus the same key for ana sent from all 8 threads) got **801 deliveries** and **7 duplicates** in all 7 runs I did.
- **Holding the lock while calling providers is the weak spot:** a slow SMS gateway would block every other user. Better (say it, don't build it): lock **per user** (a `ConcurrentHashMap<String, Object>` of locks, or route each user to one worker thread), and do the network call **outside** the lock after reserving the slot.
- **At scale:** a queue partitioned by user id ([System Design Day 29](../system-design/day-29-distributed-message-queue.md)), so each user's messages are handled in order by one worker, and dedupe/rate state in Redis with atomic operations, as I know it's usually done.

## 11. Extensibility: likely follow-ups
> **In one line:** how the design grows when the interviewer adds rules.
>
> **Picture:** new trays on the clerk's desk.

- **A new channel (WhatsApp):** add an enum value and a `Sender` case; templates list it; nothing else changes.
- **Digests:** LOW messages in the same category within a window are collected and rendered as one ("5 new offers"); a `tick` flushes them.
- **User-chosen quiet hours and time zones from the device:** store per user; DST handled by real time-zone ids (`ZoneId`) instead of fixed offsets.
- **Delivery receipts and bounces:** providers call back; a bounce marks the address invalid (future sends treat it as permanent).
- **Localisation:** templates per language; pick by user locale with a fallback language.
- **Priorities with separate queues and limits per channel:** e.g. at most 1 SMS per day for marketing (SMS costs money).
- **Persistence:** deferred messages and dedupe keys in a database or Redis so a restart loses nothing.

## 12. Common mistakes
> **In one line:** what goes wrong in interviews and in production.
>
> **Picture:** the complaints pinned on the office board.

1. Sending `{{name}}` because rendering ignores missing variables.
2. No idempotency key: caller retries send duplicates.
3. Opt-outs that block security codes, or a single global opt-out.
4. Quiet hours in server time, or `22:00 <= t <= 07:00` that is never true.
5. Rate limits that also block one-time codes and alerts.
6. A fixed clock-hour counter allowing double bursts at the boundary.
7. Retrying permanent failures (bounced addresses) forever, or not retrying transient ones.
8. No fallback channel when the first one fails.
9. Calling providers while holding a global lock.
10. Comparing boxed `Long`/`Integer` values with `==`/`!=`.

## 13. Every-corner checklist
> **In one line:** questions to ask before you say "done".
>
> **Picture:** the inspector's clipboard in the office.

- Missing and extra variables; values with `$` or `\`?
- Duplicate keys inside and just outside the window?
- Opt-outs per category and channel; categories that can't be opted out?
- Quiet hours across midnight; positive and negative time-zone offsets; HIGH bypass?
- Rate-limit window edges (exactly 60 minutes); HIGH exempt?
- Transient vs permanent failures; missing addresses; all channels failing?
- Deferred messages due at the same minute; `tick` order?
- Thread safety of dedupe and rate limits; provider calls outside locks?

## 14. Interview questions with answers
> **In one line:** short answers for the notification round.
>
> **Picture:** the whiteboard round.

1. **What patterns fit?** Strategy for channels (`Sender`), Template for messages, Observer for audit/metrics, Chain-of-responsibility-like pipeline for the checks.
2. **How do you avoid duplicates?** Idempotency keys per user with a time window, checked and recorded atomically.
3. **How do you handle quiet hours?** Compute the user's local time from their time zone; defer non-urgent messages to the end of the window in a priority queue.
4. **How do you rate-limit?** A sliding window per user (a log or counters); exempt critical messages.
5. **What if a channel fails?** Retry transient failures with backoff, then fall back to the next channel; permanent failures skip straight to fallback.
6. **How do you test time-based behaviour?** Inject a clock and use a fake that tests move forward.
7. **How do you make it thread-safe?** Atomic check-and-record (a lock per user or atomic store operations); don't hold locks during network calls.
8. **How do you add a channel?** A new `Sender` implementation and template entries; no change to the pipeline.
9. **How do you support digests?** Buffer low-priority messages per user and category; flush on a schedule as one rendered message.
10. **Why can't security messages be opted out?** They protect the account (login codes, password changes); opting out would lock users out or hide attacks.
11. **How would you scale it?** Partitioned queues by user, stateless workers, shared state for dedupe and limits, provider-specific rate limits.
12. **How did you test it?** Rule-by-rule tests, a slow model on random sequences (it found a real ordering bug), mutants, and a thread test.

## 15. Scenario-based questions
> **In one line:** production stories and the fix.
>
> **Picture:** the office's incident notebook.

1. **Customers got "Hi {{name}}".** Rendering ignored missing variables; reject instead.
2. **Users in the US got promotions at 3 a.m.** Quiet hours used server time; use the user's zone.
3. **A user got the same OTP five times.** The client retried without an idempotency key.
4. **Users who opted out of marketing stopped getting order updates.** Opt-out was global, not per category.
5. **Login codes were delayed until morning.** HIGH priority wasn't exempt from quiet hours.
6. **Someone got six promos in two minutes.** A fixed clock-hour limit; use a sliding window.
7. **One slow SMS provider stalled all notifications.** Provider calls under a global lock; move them outside and lock per user.
8. **Two reminders due at the same time arrived in random order.** Boxed `Long` comparison with `!=` in the queue comparator.

## 16. Quick revision
> **In one line:** the notification service on one card.
>
> **Picture:** the sticky note on the clerk's desk.

- Pipeline: render (strict) → dedupe (user, key, 24 h) → opt-outs (category × channel, SECURITY exempt) → quiet hours (local, wraps midnight, HIGH exempt) → rate limit (sliding 60 min, HIGH exempt) → deliver.
- Deliver: channels in order; transient → retry with backoff (3 attempts); permanent → next channel.
- Deferred queue ordered by due time then arrival; `tick()` delivers.
- Inject `Clock` and `Sender`; listeners for audit; atomic check-and-record.
- Never compare boxed numbers with `!=`.
