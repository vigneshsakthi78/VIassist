# System Design Day 93: Phone Verification and OTP Service, like Twilio Verify or Firebase phone sign-in (30,000,000 verifications a day is only 1,042 a second at the peak, so the hard parts are security, delivery and money; in seeded runs, an attacker with 5 guesses per code but no limit on new codes cracked 340 of 1,000 accounts in a day, sending every code through one SMS provider verified 95.89% of users against 99.43% with a second provider for resends, and fake sign-ups to premium-rate numbers cost Rs 2,484,000 in a month with no defence against Rs 414,000 with a per-prefix conversion breaker; timed, checking a code and deleting it as two steps let it log in more than once in 19,932–19,997 of 20,000 races when a 50 µs round trip sat between them)

**Goal:**
- Design a **phone verification service**: send a one-time code by SMS (or voice or WhatsApp), check what the user types, and say "verified" exactly once, for sign-up, login from a new device and payment confirmation.
- Know the trade-offs: code length, lifetime and attempt limits against how easy it is to guess; one SMS provider against several, and when to fail over; a new code on resend against the same code; per-number, per-IP and per-prefix limits; storing a hash of the code; checking and consuming it in one atomic step.
- Know the money side: SMS costs real money per message, international and premium-rate routes cost 30–45 times a domestic one here, and **SMS pumping** (fake sign-ups that send codes to numbers whose owners share the fee) is a fraud on the sender, not the user.
- Ready for: "Design an OTP service", "Design phone number verification for sign-up", "How do you stop brute-forcing a 6-digit code?", "An SMS provider is down; what happens?", "Why is our SMS bill 10× last month's?", "Why must check-and-delete be atomic?", "SMS OTP vs TOTP vs passkeys?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 7–8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. No real SMS provider, phone or telecom network was involved: traffic, delivery rates, prices and attacker behaviour are assumptions fed to arithmetic or seeded simulations. What I say about real products and rules (Twilio Verify, Firebase, AWS SNS, India's DLT registration, TRAI, RFC 4226/6238, NIST SP 800-63B) is as I know it.
- `VerifyEstimates` and `VerifySim` print the same output every run: the same md5 on 6 runs (`5d3b1a94` and `b74fea0e`), and the pasted outputs are a 7th.
- `VerifyBench` races 8 threads on one code 20,000 times and times making and checking codes; its numbers are ranges over 7 runs (6 before the build plus the one pasted). The atomic versions check themselves: the run stops if `remove(key, value)` ever accepts a code twice or `compute()` ever lets a code get other than exactly 5 guesses.
- **The simulations (`VerifySim`):**
  - **A, guessing (seed 93):** 1,000 accounts, each attacked under four policies. A code is a uniform random number below 1,000,000; an attacker who may try k different codes before it expires hits with probability k ÷ 1,000,000, which the program draws exactly (one random number per code). The expected count is printed beside each result.
  - **B, delivery (seed 93,000,000 + user):** 100,000 users. Provider X can't reach 4% of users at all today (a carrier route down or filtered) and delivers 99% of messages to the rest, with a median delay of 4 s (log-normal, σ = 0.8); provider Y can't reach 6% and delivers 98%, median 6 s. A delivery receipt reaches us 2 s after delivery, and 3% of receipts are lost. A user types a code 8 s after it arrives; with no code after 30 s they ask for a resend (at most 2), and 5% give up at each such moment instead; after the last send they wait 60 s. Each user's broken routes are drawn first, so every strategy sees the same users.
  - **C, SMS pumping (seeds 9393 and 9394):** 30 days, 40 country prefixes; about 20,000 real requests a day (90% domestic at Rs 0.20 a message, the rest spread over 39 international prefixes at Rs 6, three of them premium-rate at Rs 9); 85% of real users finish verification. From day 8, every day at a random hour, a 6-hour burst of 2,000 fake requests an hour goes to the 3 premium prefixes, each with a fresh number, and none of them ever verify. Real users and fakes draw from separate random streams, so every defence sees the same people.
- **What I changed after a run:**
  - **Part B first made every message fail independently** (X delivered 95%, Y 92%). Then resending through the same provider was as good as failing over (99.68% against 99.66% verified), because a second try through X almost always worked. Real failures are correlated: a route to one carrier, or a filter on one sender, fails every message to that user. Each provider now has a share of users it can't reach at all, and the difference appears.
  - **Part C's defences first saw different real users** (598,673 to 599,784 in all), because the fakes and the real users drew from one random stream and a blocked request skipped a draw. They now use separate streams and every draw is made even when the request is blocked, so all four defences see the same 599,877 real requests.
  - **Part 1 of `VerifyBench` first raced check-then-delete with no gap**, and the code was accepted twice in only 34 and 46 of 20,000 races in the first two runs, because inside one JVM the window between `get` and `remove` is a few hundred nanoseconds. In a real service the check and the delete are two calls to Redis or a database, so I added a version with a 50 µs busy wait between them, a small stand-in for a network round trip. Both are reported.
  - The md5s above are from after these changes.
- **What the runs showed:**
  - **Sizing:** 347 verifications a second on average, 1,042 at the peak; 34,500,000 SMS a day; Rs 10,902,000 a day of SMS, 38% of it from the 2% of messages that go abroad; 625,000 live codes take 125 MB.
  - **A:** with no attempt limit, 553 of 1,000 accounts fell in a day; with 5 guesses per code but unlimited new codes, 340 in a day; with at most 5 codes an hour, 14 in 30 days; with at most 3 codes a day, 0 in 30 days (0.4 expected). Over a year the arithmetic gives 19.7% for 5 codes an hour, 0.55% for 3 a day, and 42.2% for a 4-digit code even at 3 a day.
  - **B:** X alone verified 95.89% of users; X with resends through Y 99.43%; adding an automatic switch to Y after 10 s without a receipt 99.68% with p95 time 23.5 s instead of 37.9 s, for 1.179 SMS per user instead of 1.057; sending through both every time 99.74% at 2.015 SMS per user. A new code on every resend made users type an already-replaced code 337 times.
  - **C:** no defence let 276,000 fake SMS through (Rs 2,484,000, five times the real users' Rs 480,000); a per-number limit stopped none of them; a cap of 300 a day per international prefix let 19,593 through but blocked 2,306 real users; a conversion breaker let 46,000 through (the first hour of each burst) and blocked 1,122 real users.
  - **Timed:** check-then-delete accepted one code more than once in 46–82 of 20,000 races with no gap and 19,932–19,997 with a 50 µs gap; `remove(key, value)` in 0. A read-then-write attempt counter let a code get as many as 11–16 guesses instead of 5 (the most in one run, of 16 sent); with the gap, codes got 15.97–16.00 on average. HMAC-SHA256 of a code ran at 3.9–4.5 million a second, so hashing codes costs nothing that matters.
- It builds on Day 7 and Day 11 (rate limiting), Day 14 (notification system), Day 34 (email service), Day 57 (real-time fraud detection), Day 58 (key management), Day 77 (authentication and identity) and backend Day 69 (lock-free programming: why a CAS, not a read then a write).

---

## 1. The problem
> **In one line:** prove that the person in front of the app holds a phone number, by sending a short secret to it and asking for it back, without letting attackers guess it, without losing users to slow or failed SMS, and without paying fraudsters to send it.
>
> **Picture:** a bank that posts a one-time combination to your house and asks you to read it back: the envelope can get lost, a burglar can try combinations at the safe, and someone can order thousands of envelopes to addresses that pay them for every one delivered.

- **What users do:** enter a phone number; receive a 6-digit code by SMS within seconds; type it (or the phone fills it in); maybe ask for a resend or a voice call; get through.
- **What makes it hard:**
  - **Guessing:** a 6-digit code has only 1,000,000 values; without limits on attempts **and** on new codes, attackers get in (part A).
  - **Delivery is outside our control:** SMS passes through aggregators and carriers with no delivery guarantee; whole routes fail for hours, and receipts are late or missing (part B).
  - **Every message costs money,** and attackers can make us send millions (part C).
  - **Races:** two requests with the same code at the same time must not both log in, and parallel wrong guesses must not slip past the attempt limit (section 12).
- **Out of scope today:** passwords, sessions and tokens after verification (Day 77), the notification platform's general fan-out (Day 14), number portability and carrier lookup internals, the telecom network itself.

## 2. Key definitions
> **In one line:** OTP, verification, code lifetime, attempt limit, send limit, HOTP/TOTP, SMS aggregator, delivery receipt, failover, SMS pumping, conversion rate, HMAC, constant-time compare.
>
> **Picture:** the labels on the bank's post room and safe.

- **OTP (one-time password):** a short code valid for one use and a short time. Here, 6 random digits.
- **Verification:** one attempt to prove a number: `pending` → `approved`, `expired`, `canceled` or `max_attempts_reached`. It can have several sends (resends) and several checks.
- **Code lifetime (TTL):** how long a code stays valid, typically 5–10 minutes.
- **Attempt limit:** wrong guesses allowed per code (here 5); after that the code is dead. **Send limit:** new codes allowed per number per hour or day. Both are needed (part A).
- **HOTP / TOTP (RFC 4226 / 6238):** codes computed from a shared secret and a counter or the current 30-second window, as authenticator apps do. No message is sent, so there is nothing to intercept or pay for; but the user must have set up the app first.
- **SMS aggregator (provider):** a company (Twilio, Vonage, MessageBird, Gupshup, Kaleyra and others) that takes an API call and hands the SMS to carriers. Different providers have different routes to each carrier.
- **Delivery receipt (DLR):** a callback from the provider saying a message was delivered to the handset (or failed). It can be late, missing or wrong.
- **Failover:** sending the same code through another provider (or by voice) when the first seems not to have worked.
- **SMS pumping (artificially inflated traffic, toll fraud):** bots request codes to premium-rate or attacker-controlled numbers on routes where someone shares the termination fee; the codes are never used.
- **Conversion rate:** verifications approved ÷ codes sent, per country or prefix. Real users convert at 70–90%; pumping converts at about 0%.
- **HMAC (keyed hash):** `HMAC-SHA256(serverKey, phone:code)`; storing this instead of the code means a leaked database doesn't hand out live codes.
- **Constant-time compare:** `MessageDigest.isEqual` takes the same time however many leading bytes match, so response times can't leak how close a guess was.

## 3. Step 1: requirements
> **In one line:** codes arrive within seconds for nearly everyone, can't be guessed or reused, cost what they should, and the service keeps working when a provider doesn't.
>
> **Picture:** the bank's promises on the post-room wall.

- **Functional:**
  - Start a verification for a phone number and channel (SMS, voice, WhatsApp); resend; switch channel.
  - Check a code: approve once, reject wrong ones with a remaining-attempts count, expire old ones.
  - Rate limits per number, per IP or device, per account and per destination prefix; captcha or a block when they trip.
  - Templates per language with the app name and an autofill hint (`@app.example.com #123456` for the browser's WebOTP API, and the Android SMS Retriever hash).
  - Audit log and reports: sends, deliveries, conversion and cost by country and provider.
- **Non-functional:**
  - **Security:** at most 5 guesses per code, at most a handful of codes per number per day, codes random from a secure generator, stored hashed, consumed atomically.
  - **Delivery:** 99%+ of real users verified; median code arrival a few seconds; no single provider is a single point of failure.
  - **Cost:** fraud detected within an hour; a monthly SMS budget with alerts.
  - **Latency:** start and check answer within 200 ms (sending is asynchronous).
  - **Scale:** 1,042 starts and 1,354 checks a second at the peak (section 4).
  - **Compliance (India, as I know it):** messages from a registered sender id with a registered template (TRAI's DLT system); otherwise carriers drop them.

## 4. Step 2: estimates
> **In one line:** the traffic is small; the money is not, and the arithmetic of guessing decides the limits.
>
> **Picture:** the back of the envelope, and the safe's combination dial.

```java
public class VerifyEstimates {                                                  // System Design Day 93: back-of-the-envelope numbers for a phone verification (OTP) service; every input is an assumption
    static void p(String label, String value) { System.out.printf("  %-78s %s%n", label, value); }
    public static void main(String[] a) {
        double perDay = 30e6, peakX = 3, smsPerVerify = 1.15, attemptsPerVerify = 1.3, smsRs = 0.20, intlShare = 0.02, intlRs = 6.0;
        double ttlS = 600, entryBytes = 200, logBytes = 300, logDays = 90, providerTps = 500;
        double avg = perDay / 86_400, peak = avg * peakX;
        System.out.println("== Traffic (30,000,000 verifications a day: sign-ups, new-device logins, payment checks) ==");
        p("verifications a second", String.format("%.0f average, %,.0f at a 3x peak", avg, peak));
        p("SMS sent a day (1.15 per verification: resends)", String.format("%,.0f", perDay * smsPerVerify));
        p("code checks a second at the peak (1.3 per verification: typos)", String.format("%,.0f", peak * attemptsPerVerify));
        System.out.println("\n== Money ==");
        double domestic = perDay * smsPerVerify * (1 - intlShare) * smsRs, intl = perDay * smsPerVerify * intlShare * intlRs;
        p("SMS cost a day: 98% domestic at Rs 0.20, 2% international at Rs 6", String.format("Rs %,.0f + Rs %,.0f = Rs %,.0f", domestic, intl, domestic + intl));
        p("share of the bill from 2% of messages (international)", String.format("%.0f%%", 100 * intl / (domestic + intl)));
        p("SMS cost a year", String.format("Rs %,.1f crore", (domestic + intl) * 365 / 1e7));
        System.out.println("\n== Storage ==");
        p("live codes at the peak (peak rate x 10-minute lifetime)", String.format("%,.0f codes, %.0f MB at %.0f B each", peak * ttlS, peak * ttlS * entryBytes / 1e6, entryBytes));
        p("audit log: one 300 B record per send and per check, kept 90 days", String.format("%.1f GB a day, %,.0f GB in all", perDay * (smsPerVerify + attemptsPerVerify) * logBytes / 1e9, perDay * (smsPerVerify + attemptsPerVerify) * logBytes * logDays / 1e9));
        p("SMS providers needed at 500 messages a second each (x1.5 headroom)", String.format("%.2f -> %.0f", peak * smsPerVerify / providerTps, Math.ceil(peak * smsPerVerify * 1.5 / providerTps)));
        System.out.println("\n== Guessing a 6-digit code (1,000,000 possible codes) ==");
        double space = 1e6;
        p("no attempt limit, 10 guesses a second, code lives 10 minutes", String.format("%,.0f guesses per code: %.1f%% per code", 10 * ttlS, 100 * 10 * ttlS / space));
        p("5 guesses per code, a new code every second (no send limit), one day", String.format("%,.0f guesses: %.1f%%", 5 * 86_400.0, 100 * (1 - Math.pow(1 - 5 / space, 86_400))));
        p("5 guesses per code, at most 5 codes an hour, one year", String.format("%,.0f guesses: %.1f%%", 25 * 8_760.0, 100 * (1 - Math.pow(1 - 25 / space, 8_760))));
        p("5 guesses per code, at most 3 codes a day, one year", String.format("%,.0f guesses: %.2f%%", 15 * 365.0, 100 * (1 - Math.pow(1 - 15 / space, 365))));
        p("the same with a 4-digit code (10,000 possible)", String.format("%.1f%%", 100 * (1 - Math.pow(1 - 15 / 1e4, 365))));
    }
}
```

Real output (JDK 21):

```text
== Traffic (30,000,000 verifications a day: sign-ups, new-device logins, payment checks) ==
  verifications a second                                                         347 average, 1,042 at a 3x peak
  SMS sent a day (1.15 per verification: resends)                                34,500,000
  code checks a second at the peak (1.3 per verification: typos)                 1,354

== Money ==
  SMS cost a day: 98% domestic at Rs 0.20, 2% international at Rs 6              Rs 6,762,000 + Rs 4,140,000 = Rs 10,902,000
  share of the bill from 2% of messages (international)                          38%
  SMS cost a year                                                                Rs 397.9 crore

== Storage ==
  live codes at the peak (peak rate x 10-minute lifetime)                        625,000 codes, 125 MB at 200 B each
  audit log: one 300 B record per send and per check, kept 90 days               22.1 GB a day, 1,985 GB in all
  SMS providers needed at 500 messages a second each (x1.5 headroom)             2.40 -> 4

== Guessing a 6-digit code (1,000,000 possible codes) ==
  no attempt limit, 10 guesses a second, code lives 10 minutes                   6,000 guesses per code: 0.6% per code
  5 guesses per code, a new code every second (no send limit), one day           432,000 guesses: 35.1%
  5 guesses per code, at most 5 codes an hour, one year                          219,000 guesses: 19.7%
  5 guesses per code, at most 3 codes a day, one year                            5,475 guesses: 0.55%
  the same with a 4-digit code (10,000 possible)                                 42.2%
```

- **Traffic fits on a few machines:** 1,042 starts and 1,354 checks a second; the code store is 125 MB, which fits in one Redis node (with a replica).
- **Money is the real scale problem:** Rs 10.9 million a day. International messages are 2% of the count and 38% of the bill, which is exactly why fraud targets them.
- **Providers:** 1,198 SMS a second at the peak needs 3 providers' worth of capacity at 500 a second each; with 1.5× headroom, 4. In practice you'd use 2–3 providers anyway, for failover (section 9).
- **Guessing:** the per-code limit alone isn't enough, because an attacker who can ask for unlimited new codes gets 5 fresh guesses each time (35.1% in a day). Limit codes per number per hour **and** per day: 5 an hour still allows 19.7% over a year, 3 a day 0.55%. A 4-digit code is too short even with tight limits (42.2% in a year at 3 codes a day).

## 5. Step 3: the API
> **In one line:** start, check, and cancel a verification, keyed by a verification id; sending is asynchronous; answers never reveal whether a number exists.
>
> **Picture:** the post room's counter: "send me a combination", "here it is", "never mind".

- `POST /v1/verifications` `{phone, channel, locale, appId, idempotencyKey}` → `202 {verificationId, status: "pending", resendAfter, expiresAt}`. A repeat with the same key returns the same verification instead of sending again. Rejected with `429` and `retryAfter` when a limit trips, or `{challenge: "captcha"}` when risk is high.
- `POST /v1/verifications/{id}/resend` `{channel}` → `202` with the next `resendAfter`; the **same code** is resent while it's valid (section 9).
- `POST /v1/verifications/{id}/check` `{code}` → `200 {status: "approved"}` once, then `409 already used`; `400 {status: "pending", attemptsLeft: 3}` for a wrong code; `410 expired` or `429 max_attempts_reached`.
- `POST /v1/verifications/{id}/cancel` → `204`.
- `POST /v1/providers/{name}/receipts` (webhook from each provider): delivery receipts, signed by the provider and checked.
- **Answers don't leak:** starting a verification for an unknown number looks the same as for a known one, so the API can't be used to test which numbers have accounts.

## 6. Step 4: the data model
> **In one line:** live codes in a fast key-value store with a TTL; verifications, sends and checks in a durable log; limits in counters.
>
> **Picture:** the safe (codes), the ledger (history) and the tally boards (limits).

- **`codes`** (Redis, TTL = code lifetime): key `otp:<verificationId>` → `{phoneHash, codeHmac, attemptsLeft, sendCount, createdAt}`. Checks and consumption happen inside this one key, atomically (section 11).
- **`verifications`** (relational, durable): `(verification_id, app_id, phone_e164_hash, channel, status, created_at, approved_at, provider, country)`; the phone itself encrypted with a key from the key-management service (Day 58).
- **`sends`:** `(send_id, verification_id, provider, provider_message_id, sent_at, receipt_status, receipt_at, cost)`, the source of delivery and cost reports.
- **`limits`** (Redis counters with expiry): `send:<phone>:hour`, `send:<phone>:day`, `send:<ip>:hour`, `send:<prefix>:hour`, `check:<verificationId>`.
- **`prefix_stats`:** per country or prefix and hour: sends, approvals, cost; the conversion breaker reads it (section 10).
- **Audit log:** every send and check, 22 GB a day, kept 90 days (section 4), in cheap storage.

## 7. Step 5: the high-level design
> **In one line:** an API that checks limits and risk, creates the code and returns at once; a queue and sender workers that pick a provider and send; a receipt handler that triggers failover; and fraud monitoring over conversion and cost.
>
> **Picture:** the counter clerk, the dispatch room with several courier companies, and the security office watching the ledger.

1. **Verification API:** validates and normalises the number (E.164, via a library such as libphonenumber), checks the limits (per number, IP, device, account, prefix), asks the risk check (section 10), generates the code with `SecureRandom`, stores its HMAC with a TTL, and puts a send job on the queue. It returns `202` in milliseconds.
2. **Send queue and workers:** a worker picks the provider for the destination country from a routing table (price, measured delivery rate, health), renders the registered template and calls the provider. The send job is idempotent by `send_id`.
3. **Receipt handler:** records receipts; if no "delivered" receipt arrives within about 10 s, it sends the same code through the next provider (part B), at most once per send.
4. **Check path:** reads the code entry, compares the HMAC of the typed code in constant time, and consumes it or decrements `attemptsLeft`, all in one atomic step (section 11). An approval emits `VerificationApproved` through an outbox to the app.
5. **Fraud monitor:** per prefix and hour, conversion and cost; trips a breaker that requires a captcha or blocks the prefix (part C); alerts on spend.
6. **Provider health:** success rates and delays per provider and country, measured from receipts and from **conversion** (receipts can lie), feed the routing table.

## 8. Deep dive: how many guesses an attacker gets
> **In one line:** an attacker's chance is (guesses allowed) ÷ 1,000,000, summed over every code he can make you send, so limit guesses per code **and** codes per number per day.
>
> **Picture:** a safe that locks after 5 wrong tries is no help if the burglar can order a new safe every second.

```java
import java.util.*;

public class VerifySim {                                                        // System Design Day 93: seeded simulations of a phone verification service (all rates are assumptions)
    // ---------- A. guessing codes under four policies ----------
    static void partA() {
        System.out.println("== A. An attacker guessing 6-digit codes for 1,000 accounts ==");
        Random r = new Random(93);
        record Policy(String name, int guessesPerCode, long codes, String horizon, double expected) {}
        Policy[] ps = {
            new Policy("no attempt limit (10 guesses a second, a new code every 10 minutes)", 6_000, 144, "1 day", 1 - Math.pow(1 - 6_000 / 1e6, 144)),
            new Policy("5 guesses per code, no limit on new codes (one a second)", 5, 86_400, "1 day", 1 - Math.pow(1 - 5 / 1e6, 86_400)),
            new Policy("5 guesses per code, at most 5 codes an hour", 5, 5 * 24 * 30, "30 days", 1 - Math.pow(1 - 5 / 1e6, 5 * 24 * 30)),
            new Policy("5 guesses per code, at most 3 codes a day", 5, 3 * 30, "30 days", 1 - Math.pow(1 - 5 / 1e6, 3 * 30))};
        for (Policy p : ps) {
            int cracked = 0;
            for (int acct = 0; acct < 1_000; acct++)
                for (long c = 0; c < p.codes; c++)
                    if (r.nextInt(1_000_000) < p.guessesPerCode) { cracked++; break; }   // the attacker tries guessesPerCode different codes: a hit if the real one is among them
            System.out.printf("  %-72s over %-7s cracked %,5d of 1,000 (expected %.1f)%n", p.name, p.horizon, cracked, 1_000 * p.expected);
        }
    }

    // ---------- B. getting the SMS to the user ----------
    record Provider(String name, double brokenRoute, double delivered, double medianS) {}   // brokenRoute: share of users this provider can't reach at all today (a carrier route down or filtered)
    static final Provider X = new Provider("X", 0.04, 0.99, 4), Y = new Provider("Y", 0.06, 0.98, 6);
    static final class Result { int users, verified, sms, twoPlus, replacedTyped, gaveUp; List<Double> times = new ArrayList<>(); }
    // strategy: 1 X only; 2 X then resends via Y; 3 = 2 + automatic failover to Y after 10 s without a delivery receipt; 4 X and Y together on every send
    static Result partB(int strategy, boolean newCodeOnResend) {
        Result res = new Result();
        for (int u = 0; u < 100_000; u++) {
            Random r = new Random(93_000_000L + u); res.users++;
            boolean xBroken = r.nextDouble() < X.brokenRoute, yBroken = r.nextDouble() < Y.brokenRoute;   // drawn first, so every strategy sees the same broken routes for this user
            record Ev(double t, int kind, int code, int seq) {}                 // kind 0 arrival, 1 user types a code, 2 resend decision, 3 failover check, 4 give up
            PriorityQueue<Ev> q = new PriorityQueue<>(Comparator.comparingDouble(Ev::t).thenComparingInt(Ev::seq));
            int[] seq = {0}; int code = 0, resendsLeft = 2, arrived = 0; boolean done = false, typing = false;
            List<Integer> untried = new ArrayList<>(); Set<Integer> tried = new HashSet<>();
            Map<Integer, Double> dlrAt = new HashMap<>();                        // send number -> when its delivery receipt came (absent: never)
            int[] sends = {0};
            class S { void send(double t, Provider p, int c) {
                int id = sends[0]++; res.sms++;
                boolean ok = !(p == X ? xBroken : yBroken) && r.nextDouble() < p.delivered; double lat = p.medianS * Math.exp(0.8 * r.nextGaussian());
                if (ok) { q.add(new Ev(t + lat, 0, c, seq[0]++)); if (r.nextDouble() >= 0.03) dlrAt.put(id, t + lat + 2); }
                if (strategy == 3 && p == X) q.add(new Ev(t + 10, 3, id * 1000 + c, seq[0]++));   // check this send's receipt after 10 s
            } }
            S s = new S();
            double lastUser = 0;
            if (strategy == 4) { s.send(0, X, code); s.send(0, Y, code); } else s.send(0, X, code);
            q.add(new Ev(30, 2, 0, seq[0]++));
            while (!q.isEmpty() && !done) {
                Ev e = q.poll();
                switch (e.kind) {
                    case 0 -> { arrived++; if (!typing) { typing = true; q.add(new Ev(e.t + 8, 1, e.code, seq[0]++)); } else untried.add(e.code); }
                    case 1 -> { tried.add(e.code);
                                if (e.code == code) { done = true; res.verified++; res.times.add(e.t); }
                                else { res.replacedTyped++; untried.removeIf(tried::contains); typing = false;
                                       if (!untried.isEmpty()) { int c = untried.stream().max(Integer::compare).get(); untried.remove(Integer.valueOf(c)); typing = true; q.add(new Ev(e.t + 8, 1, c, seq[0]++)); } } }
                    case 2 -> { if (typing || e.t < lastUser + 30 - 1e-9) break;           // has a code in hand, or a newer resend restarted the clock
                                if (resendsLeft == 0 || r.nextDouble() < 0.05) { q.add(new Ev(e.t + (resendsLeft == 0 ? 30 : 0), 4, 0, seq[0]++)); break; }   // the last send gets 60 s in all
                                resendsLeft--; lastUser = e.t; if (newCodeOnResend) code++;
                                Provider p = strategy == 1 ? X : Y;
                                if (strategy == 4) { s.send(e.t, X, code); s.send(e.t, Y, code); } else s.send(e.t, p, code);
                                q.add(new Ev(e.t + 30, 2, 0, seq[0]++)); }
                    case 3 -> { int id = e.code / 1000, c = e.code % 1000; Double d = dlrAt.get(id);
                                if ((d == null || d > e.t) && !typing && c == code) s.send(e.t, Y, c); }   // no receipt yet: send the same code through Y
                    default -> { if (!typing) { done = true; res.gaveUp++; } }
                }
            }
            if (arrived >= 2) res.twoPlus++;
        }
        return res;
    }
    static void printB(String name, Result r) {
        Collections.sort(r.times); double med = r.times.get(r.times.size() / 2), p95 = r.times.get((int) (r.times.size() * 0.95));
        System.out.printf("  %-50s verified %5.2f%%, SMS per user %.3f, got 2+ SMS %5.2f%%, time to verify median %.1f s, p95 %.1f s%s%n", name, 100.0 * r.verified / r.users, (double) r.sms / r.users,
            100.0 * r.twoPlus / r.users, med, p95, r.replacedTyped > 0 ? String.format(", typed a code already replaced %,d times", r.replacedTyped) : "");
    }

    // ---------- C. SMS pumping: fake sign-ups to premium-rate numbers ----------
    static void partC() {
        System.out.println("== C. SMS pumping over 30 days: 20,000 real requests a day, and from day 8 a 6-hour burst of 2,000 fake ones an hour to 3 premium prefixes ==");
        String[] names = {"no defence", "at most 5 codes an hour per phone number", "at most 300 codes a day per international prefix", "conversion breaker per prefix (block 6 h when under 30% over 3 h)"};
        for (int d = 0; d < 4; d++) {
            Random rl = new Random(9393), rf = new Random(9394);              // real users and fakes draw from separate streams, so every defence sees the same people
            int P = 40; int[][] sent = new int[720][P], verified = new int[720][P]; int[] blockedUntil = new int[P]; int[] dayCount = new int[P];
            long fraudSent = 0, legitSent = 0, legitBlocked = 0, legitTotal = 0; double fraudCost = 0, legitCost = 0;
            for (int h = 0; h < 720; h++) {
                int day = h / 24; if (h % 24 == 0) Arrays.fill(dayCount, 0);
                int burstStart = day >= 7 ? new Random(939L * day).nextInt(18) : -1;
                if (d == 3) for (int p = 1; p < P; p++) {                        // review the last 3 hours of every prefix
                    int s = 0, v = 0; for (int k = Math.max(0, h - 3); k < h; k++) { s += sent[k][p]; v += verified[k][p]; }
                    if (s >= 100 && v < 0.3 * s) blockedUntil[p] = h + 6;
                }
                int legit = (int) Math.round(833 + Math.sqrt(833) * rl.nextGaussian());
                int fraud = burstStart >= 0 && h % 24 >= burstStart && h % 24 < burstStart + 6 ? 2_000 : 0;
                for (int i = 0; i < legit + fraud; i++) {
                    boolean isFraud = i >= legit;
                    int p = isFraud ? 37 + rf.nextInt(3) : (rl.nextDouble() < 0.9 ? 0 : 1 + rl.nextInt(39));
                    boolean wouldVerify = !isFraud && rl.nextDouble() < 0.85;     // drawn even if blocked
                    double cost = p == 0 ? 0.2 : p >= 37 ? 9.0 : 6.0;
                    boolean allowed = switch (d) {
                        case 2 -> p == 0 || dayCount[p] < 300;
                        case 3 -> p == 0 || blockedUntil[p] <= h;
                        default -> true;                                         // fraud uses a fresh number each time, so a per-number limit never fires
                    };
                    if (!isFraud) legitTotal++;
                    if (!allowed) { if (!isFraud) legitBlocked++; continue; }
                    dayCount[p]++; sent[h][p]++;
                    if (isFraud) { fraudSent++; fraudCost += cost; } else { legitSent++; legitCost += cost; if (wouldVerify) verified[h][p]++; }
                }
            }
            System.out.printf("  %-68s fake SMS %,7d (Rs %,10.0f), real SMS cost Rs %,8.0f, real users blocked %,6d of %,d%n", names[d], fraudSent, fraudCost, legitCost, legitBlocked, legitTotal);
        }
    }

    public static void main(String[] args) {
        partA();
        System.out.println("\n== B. Delivering the code: 100,000 users; X can't reach 4% of users at all and delivers 99% to the rest (median 4 s), Y 6% and 98% (median 6 s); resend after 30 s, at most 2 ==");
        printB("X only", partB(1, false));
        printB("X, resends through Y", partB(2, false));
        printB("X, Y after 10 s without a receipt, resends via Y", partB(3, false));
        printB("X and Y together on every send", partB(4, false));
        printB("X, resends through Y, a NEW code on every resend", partB(2, true));
        System.out.println();
        partC();
    }
}
```

Real output (JDK 21):

```text
== A. An attacker guessing 6-digit codes for 1,000 accounts ==
  no attempt limit (10 guesses a second, a new code every 10 minutes)      over 1 day   cracked   553 of 1,000 (expected 579.6)
  5 guesses per code, no limit on new codes (one a second)                 over 1 day   cracked   340 of 1,000 (expected 350.8)
  5 guesses per code, at most 5 codes an hour                              over 30 days cracked    14 of 1,000 (expected 17.8)
  5 guesses per code, at most 3 codes a day                                over 30 days cracked     0 of 1,000 (expected 0.4)

== B. Delivering the code: 100,000 users; X can't reach 4% of users at all and delivers 99% to the rest (median 4 s), Y 6% and 98% (median 6 s); resend after 30 s, at most 2 ==
  X only                                             verified 95.89%, SMS per user 1.089, got 2+ SMS  0.34%, time to verify median 12.0 s, p95 24.0 s
  X, resends through Y                               verified 99.43%, SMS per user 1.057, got 2+ SMS  0.34%, time to verify median 12.2 s, p95 37.9 s
  X, Y after 10 s without a receipt, resends via Y   verified 99.68%, SMS per user 1.179, got 2+ SMS  7.93%, time to verify median 12.2 s, p95 23.5 s
  X and Y together on every send                     verified 99.74%, SMS per user 2.015, got 2+ SMS 65.79%, time to verify median 11.2 s, p95 18.1 s
  X, resends through Y, a NEW code on every resend   verified 99.39%, SMS per user 1.057, got 2+ SMS  0.44%, time to verify median 12.2 s, p95 37.4 s, typed a code already replaced 337 times

== C. SMS pumping over 30 days: 20,000 real requests a day, and from day 8 a 6-hour burst of 2,000 fake ones an hour to 3 premium prefixes ==
  no defence                                                           fake SMS 276,000 (Rs  2,484,000), real SMS cost Rs  480,000, real users blocked      0 of 599,877
  at most 5 codes an hour per phone number                             fake SMS 276,000 (Rs  2,484,000), real SMS cost Rs  480,000, real users blocked      0 of 599,877
  at most 300 codes a day per international prefix                     fake SMS  19,593 (Rs    176,337), real SMS cost Rs  459,246, real users blocked  2,306 of 599,877
  conversion breaker per prefix (block 6 h when under 30% over 3 h)    fake SMS  46,000 (Rs    414,000), real SMS cost Rs  469,902, real users blocked  1,122 of 599,877
```

- **No attempt limit:** 10 guesses a second for 10 minutes is 6,000 guesses per code, 0.6% each; 144 codes a day cracked 553 of 1,000 accounts in one day (579.6 expected).
- **5 guesses per code, unlimited new codes:** the limit looks strict, but a new code every second gives 432,000 guesses a day: 340 of 1,000 accounts.
- **5 codes an hour:** 14 of 1,000 in 30 days; still 19.7% over a year, so an hourly limit alone is too loose for a long, patient attack.
- **3 codes a day:** 0 of 1,000 in 30 days (0.4 expected), 0.55% over a year. Add a lock-out after several dead codes, and alert on numbers with many failed checks.
- **Limit by more than the phone number:** an attacker after one account is limited per number; one spraying many accounts is limited per IP, device fingerprint, and globally by failed-check rate. A distributed attack defeats per-IP limits, so watch the global ratio of failed to successful checks.
- **Don't help the attacker:** no "the code was close" timing (constant-time compare), the same answer for known and unknown numbers, and codes from `SecureRandom` (a predictable generator makes the 1,000,000 values far fewer).

## 9. Deep dive: getting the code there
> **In one line:** failures are per route, not per message, so a second provider for resends and an automatic switch when no receipt comes recover most users, at a few percent more messages; resend the same code, not a new one.
>
> **Picture:** if one courier can't reach your street, sending the same courier again doesn't help.

- **One provider (X only):** 95.89% verified. The 4% X can't reach stay unverified however often they press resend (1.089 SMS per user, the extra ones wasted).
- **Resends through Y:** 99.43%. Most of X's unreachable users get the code from Y on the first resend, but only after waiting 30 s, so p95 time to verify was 37.9 s.
- **Automatic switch after 10 s without a receipt:** 99.68%, p95 23.5 s. It costs 1.179 SMS per user instead of 1.057, and 7.93% of users received 2 or more SMS, partly because 3% of receipts are lost or late, so some switches happen for messages that did arrive.
- **Both providers every time:** 99.74% and the fastest (median 11.2 s, p95 18.1 s), at 2.015 SMS per user: double the bill for 0.06 percentage points more than the automatic switch. Worth it only for rare, valuable flows (a large payment), not for every login.
- **A new code on every resend** made users type an already-replaced code 337 times: the first SMS arrives late, after the resend, and its code is no longer valid. Resend the **same** code while it is valid, and let the TTL and the attempt limit protect it.
- **Measure providers by conversion, not only by receipts:** receipts can say "delivered" for a message that never arrived (or never send one). The routing table should prefer the provider whose codes actually get typed, per country and carrier.
- **Other channels:** voice calls for landlines and failed SMS; WhatsApp or RCS where they're common (cheaper in some countries); and the phone's own autofill (WebOTP, SMS Retriever) to cut typing time and typos.

## 10. Deep dive: SMS pumping
> **In one line:** fraudsters make you send codes to numbers that earn them money; per-number limits don't stop them, per-prefix caps hurt real users, and a per-prefix conversion breaker stops most of it within an hour.
>
> **Picture:** someone orders thousands of registered letters to a post box whose owner gets a cut of every stamp.

- **No defence:** 276,000 fake SMS in a month cost Rs 2,484,000, five times the Rs 480,000 spent on real users.
- **5 codes an hour per number:** stopped nothing, by construction of this simulation: every fake request uses a fresh number, as real pumping usually does (attackers have ranges of numbers).
- **A daily cap of 300 per international prefix:** 19,593 fakes got through (Rs 176,337), but once the fakes used up a premium prefix's cap, the real users of those prefixes were refused: 2,306 of them.
- **A conversion breaker:** every hour, for each prefix with at least 100 sends in the last 3 hours, if fewer than 30% were approved, block it (or require a captcha) for 6 hours. Only the first hour of each burst got through: 46,000 fakes (Rs 414,000), and 1,122 real users of the blocked prefixes were refused during the blocks.
- **In practice, combine:** the breaker; a captcha or app-attestation (Play Integrity, App Attest) before sending to risky prefixes; allow-listing the countries you actually serve; a spend alert; and some providers offer their own fraud guard.
- **The signal is conversion:** the fakes never type codes. A sudden rise in sends to one prefix with no approvals is the alarm.

## 11. Deep dive: storing and checking codes
> **In one line:** store an HMAC of the code with its attempts in one key, compare in constant time, and consume or count down in one atomic step.
>
> **Picture:** the safe keeps only a fingerprint of the combination, and the lock and the tally move together.

- **Make the code:** `String.format("%06d", secureRandom.nextInt(1_000_000))`. Leading zeros count; don't use `Random` or `Math.random()`.
- **Store a hash, not the code:** `HMAC-SHA256(pepperKey, verificationId + ":" + code)`, the key in the key-management service. A plain SHA-256 of a 6-digit code is useless: anyone can hash all 1,000,000 codes in well under a second (section 12's rate), so the secret key is what protects it.
- **Check atomically:** in Redis, one Lua script (or a `WATCH`/`MULTI` transaction) that reads the entry, compares, and either deletes it (approved) or decrements `attemptsLeft` (and deletes at 0). In a relational database, `UPDATE codes SET attempts_left = attempts_left - 1 WHERE id = ? AND attempts_left > 0 RETURNING …`, then a conditional delete. In Java, `ConcurrentHashMap.remove(key, value)` and `compute`.
- **Why it matters:** two requests carrying the right code, a double tap or a replay, must give one approval; parallel wrong guesses must not each read "attempts left: 5" and all get checked (section 12).
- **Approve once, return the same answer:** after approval, a repeat check gets `409 already used`; the app should make its own "verified" step idempotent too.

## 12. Deep dive: the races, timed
> **In one line:** split check and delete (or read and write the attempt count) and the race wins as soon as a round trip sits between them; one atomic step never lost.
>
> **Picture:** eight people reach for one key at once.

```java
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public class VerifyBench {                                                      // System Design Day 93, timed: races on one code from 8 threads, and the cost of making and checking codes
    static final int T = 8, TRIALS = 20_000;
    static final ThreadLocal<Mac> MAC = ThreadLocal.withInitial(() -> { try { Mac m = Mac.getInstance("HmacSHA256"); m.init(new SecretKeySpec("server-side-pepper-key-0123456789".getBytes(StandardCharsets.UTF_8), "HmacSHA256")); return m; } catch (GeneralSecurityException e) { throw new IllegalStateException(e); } });
    static String hash(String phone, String code) { return HexFormat.of().formatHex(MAC.get().doFinal((phone + ":" + code).getBytes(StandardCharsets.UTF_8))); }   // store an HMAC of the code, never the code

    static void gap(long ns) { long t0 = System.nanoTime(); while (System.nanoTime() - t0 < ns) Thread.onSpinWait(); }   // a busy wait standing in for a network round trip
    interface Body { void run(int thread); }
    static void trials(Runnable setup, Body body, Runnable after) throws Exception {   // TRIALS rounds; in each, 8 threads run body at the same moment
        CyclicBarrier start = new CyclicBarrier(T + 1), end = new CyclicBarrier(T + 1); Thread[] ts = new Thread[T];
        for (int i = 0; i < T; i++) { int id = i; ts[i] = new Thread(() -> { try { for (int k = 0; k < TRIALS; k++) { start.await(); body.run(id); end.await(); } } catch (Exception e) { throw new RuntimeException(e); } }); ts[i].start(); }
        for (int k = 0; k < TRIALS; k++) { setup.run(); start.await(); end.await(); after.run(); }
        for (Thread t : ts) t.join();
    }
    public static void main(String[] args) throws Exception {
        String phone = "+919800000001", code = "482913";
        System.out.println("== 1. Eight threads submit the right code at the same moment, 20,000 times ==");
        for (int mode = 0; mode < 3; mode++) {
            boolean atomic = mode == 2; long gapNs = mode == 1 ? 50_000 : 0;
            ConcurrentHashMap<String, String> codes = new ConcurrentHashMap<>(); AtomicInteger accepted = new AtomicInteger(); int[] doubles = {0}; long[] extra = {0};
            trials(() -> { codes.put(phone, hash(phone, code)); accepted.set(0); },
                   id -> { String h = hash(phone, code);
                           if (atomic) { if (codes.remove(phone, h)) accepted.incrementAndGet(); }          // one atomic step: remove only if it is still this code
                           else { String stored = codes.get(phone); if (stored != null && stored.equals(h)) { gap(gapNs); codes.remove(phone); accepted.incrementAndGet(); } } },   // check, then delete
                   () -> { int a = accepted.get(); if (a > 1) { doubles[0]++; extra[0] += a - 1; } if (a == 0) throw new AssertionError("nobody accepted"); });
            if (atomic && doubles[0] != 0) throw new AssertionError("atomic remove accepted twice");
            System.out.printf("  %-46s trials where the code was accepted more than once: %,d (extra logins %,d)%n", atomic ? "remove(phone, hash), one atomic step:" : gapNs > 0 ? "the same with 50 us between check and remove:" : "get, compare, then remove:", doubles[0], extra[0]);
        }
        System.out.println("== 2. Eight threads each send 2 wrong guesses at once; the limit is 5 guesses per code ==");
        for (int mode = 0; mode < 3; mode++) {
            boolean atomic = mode == 2; long gapNs = mode == 1 ? 50_000 : 0;
            ConcurrentHashMap<String, Integer> attempts = new ConcurrentHashMap<>(); AtomicInteger checked = new AtomicInteger(); int[] over = {0}; int[] max = {0}; long[] sum = {0};
            trials(() -> { attempts.clear(); checked.set(0); },
                   id -> { for (int g = 0; g < 2; g++) {
                               if (atomic) { boolean[] ok = {false}; attempts.compute(phone, (k, v) -> { int n = v == null ? 0 : v; if (n >= 5) return n; ok[0] = true; return n + 1; }); if (ok[0]) { hash(phone, "00000" + g); checked.incrementAndGet(); } }
                               else { int n = attempts.getOrDefault(phone, 0); if (n < 5) { gap(gapNs); attempts.put(phone, n + 1); hash(phone, "00000" + g); checked.incrementAndGet(); } } } },   // read, then write: two threads can read the same n
                   () -> { int c = checked.get(); sum[0] += c; max[0] = Math.max(max[0], c); if (c > 5) over[0]++; });
            if (atomic && (over[0] != 0 || sum[0] != 5L * TRIALS)) throw new AssertionError("atomic counter let through " + sum[0]);
            System.out.printf("  %-46s guesses checked per code: average %.2f, most %d; codes that got more than 5: %,d%n", atomic ? "compute(), one atomic step:" : gapNs > 0 ? "the same with 50 us between read and write:" : "getOrDefault, then put:", (double) sum[0] / TRIALS, max[0], over[0]);
        }
        System.out.println("== 3. Making and checking codes (one thread, best of 5 rounds of 1,000,000; millions a second) ==");
        SecureRandom sr = new SecureRandom(); byte[] x = MAC.get().doFinal("a".getBytes()), y = x.clone(); long sink = 0;
        String[] names = {"SecureRandom.nextInt(1,000,000)", "HMAC-SHA256 of phone:code", "MessageDigest.isEqual on 32 bytes", "String.equals on 64 hex chars"};
        String hx = HexFormat.of().formatHex(x), hy = new String(hx.toCharArray());
        for (int k = 0; k < names.length; k++) {
            double best = 0;
            for (int round = 0; round < 5; round++) {
                long t0 = System.nanoTime();
                for (int i = 0; i < 1_000_000; i++) switch (k) {
                    case 0 -> sink += sr.nextInt(1_000_000);
                    case 1 -> sink += MAC.get().doFinal(("+9198000" + i).getBytes(StandardCharsets.UTF_8))[0];
                    case 2 -> { y[31] = (byte) i; sink += MessageDigest.isEqual(x, y) ? 1 : 0; }
                    default -> sink += hx.equals(hy) ? 1 : 0;
                }
                best = Math.max(best, 1e3 / ((System.nanoTime() - t0) / 1e6));
            }
            System.out.printf("  %-36s %7.2f%n", names[k], best);
        }
        System.out.println("  (checksum " + (sink != 42 ? "ok" : "?") + ")");
    }
}
```

Real output (JDK 21):

```text
== 1. Eight threads submit the right code at the same moment, 20,000 times ==
  get, compare, then remove:                     trials where the code was accepted more than once: 82 (extra logins 99)
  the same with 50 us between check and remove:  trials where the code was accepted more than once: 19,991 (extra logins 135,892)
  remove(phone, hash), one atomic step:          trials where the code was accepted more than once: 0 (extra logins 0)
== 2. Eight threads each send 2 wrong guesses at once; the limit is 5 guesses per code ==
  getOrDefault, then put:                        guesses checked per code: average 5.02, most 11; codes that got more than 5: 330
  the same with 50 us between read and write:    guesses checked per code: average 15.99, most 16; codes that got more than 5: 20,000
  compute(), one atomic step:                    guesses checked per code: average 5.00, most 5; codes that got more than 5: 0
== 3. Making and checking codes (one thread, best of 5 rounds of 1,000,000; millions a second) ==
  SecureRandom.nextInt(1,000,000)        10.32
  HMAC-SHA256 of phone:code               4.48
  MessageDigest.isEqual on 32 bytes      50.93
  String.equals on 64 hex chars         239.21
  (checksum ok)
```

| 20,000 races, 8 threads (7 runs) | check, then delete | the same, 50 µs between | one atomic step |
|---|---|---|---|
| code accepted more than once | 46–82 races | 19,932–19,997 races (109,041–136,774 extra logins) | 0 |
| guesses checked per code (limit 5) | average 5.00–5.02, most 11–16 | average 15.97–16.00 | exactly 5 |

- **Without a gap the race is rare** (46–82 in 20,000) because inside one JVM the window between `get` and `remove` is tiny. That's why tests pass. **With a 50 µs gap**, like the round trip between a service and Redis, nearly every race was won by several threads.
- **The attempt counter** with read-then-write let as many as 11–16 of the 16 guesses (8 threads × 2) through instead of 5, the most in one run; with the gap, nearly every code got all 16 (average 15.97–16.00). `compute()` gave exactly 5 every time.
- **Cost of the crypto:** `SecureRandom` made 9.9–10.4 million codes a second, HMAC-SHA256 3.9–4.5 million, `MessageDigest.isEqual` 33–51 million compares a second (`String.equals`, which can stop at the first difference, 214–239). At 1,354 checks a second none of this matters; use the safe versions.

## 13. Failures
> **In one line:** a provider down, receipts missing, Redis lost, a fraud wave, a bad deploy of limits: each with a fallback that keeps real users moving and attackers out.
>
> **Picture:** the post room's emergency card.

- **A provider is down or slow for one country:** health checks from receipts and conversion move traffic to the next provider within minutes; the automatic switch covers individual sends meanwhile.
- **Receipts stop arriving:** don't treat "no receipt" as failure everywhere at once (that doubles the bill); fall back to conversion-based health, and cap automatic switches per minute.
- **The code store fails over and loses recent writes:** users with a pending code get "expired" and press resend; that's acceptable. Never fall back to "accept any code".
- **A fraud wave:** the breaker trips per prefix; spend alerts page someone; if needed, require captcha for all international sends for a while.
- **Limits misconfigured (too strict):** real users locked out; keep a support path (voice call, email, or support-verified recovery) and roll limit changes out gradually.
- **The SMS is read by someone else** (SIM swap, malware, an SS7 attack on the network): SMS is not strong authentication. For money and account recovery, prefer TOTP, passkeys or app-based approval, and flag a recent SIM change where a carrier API offers it.

## 14. Java built-ins used today, explained
> **In one line:** the JDK pieces the programs use and what they do inside.
>
> **Picture:** the tools on the bench.

- **`SecureRandom.nextInt(bound)`:** draws from the operating system's or a DRBG's cryptographically strong source; unpredictable even if past codes are known. `Random` is a 48-bit linear congruential generator: a few outputs reveal the rest.
- **`Mac.getInstance("HmacSHA256")` + `init(SecretKeySpec)` + `doFinal(bytes)`:** HMAC = `SHA256((key ⊕ opad) ‖ SHA256((key ⊕ ipad) ‖ message))`; O(message length). A `Mac` isn't thread-safe, hence one per thread (`ThreadLocal`).
- **`MessageDigest.isEqual(a, b)`:** compares every byte and ORs the differences, so its time doesn't depend on where the first difference is. A simple equivalent, O(n):

  ```java
  static boolean isEqual(byte[] a, byte[] b) {
      if (a.length != b.length) return false;
      int diff = 0;
      for (int i = 0; i < a.length; i++) diff |= a[i] ^ b[i];   // no early exit
      return diff == 0;
  }
  ```

- **`ConcurrentHashMap.remove(key, value)`:** locks the key's bin, removes only if the current value equals `value`, returns whether it did: an atomic compare-and-delete. **`compute(key, fn)`:** runs `fn` on the current value under the bin's lock and stores the result: an atomic read-modify-write. Both O(1) on average (backend Day 79).
- **`CyclicBarrier`:** the benchmark's start gate: all 8 threads and the main thread wait until everyone arrives, then go together.
- **`PriorityQueue` with a `Comparator`:** the delivery simulation's event list, ordered by time then by a sequence number so equal times stay deterministic; O(log n) per event.
- **`Random(seed).nextGaussian()`:** normal draws for log-normal delays (`median × e^(0.8 × g)`).
- **`HexFormat.of().formatHex(bytes)`:** bytes to hex text for storing the HMAC.

## 15. Common mistakes
> **In one line:** limits on the wrong thing, codes that aren't random or are reused, non-atomic checks, and paying for fraud.
>
> **Picture:** the post room's list of past incidents.

- Limiting guesses per code but not codes per number per day (part A: 340 of 1,000 accounts in a day).
- 4-digit codes, or codes valid for an hour.
- Codes from `Random`, `Math.random()` or a timestamp.
- Storing codes in plain text, or as an unkeyed hash.
- Check, then delete as two calls; read the attempt count, then write it (section 12).
- A new code on every resend (part B: 337 typed codes already replaced).
- One SMS provider, or failover on receipts alone.
- Per-number limits as the only fraud defence (part C: they stopped none of the fakes).
- No spend alert: discovering pumping from the monthly invoice.
- Telling the caller whether a number has an account, or showing different errors for "wrong code" and "no such verification".
- Treating SMS verification as strong authentication for money movement.

## 16. Every-corner checklist
> **In one line:** what to cover before you say "done".
>
> **Picture:** the post-room supervisor's clipboard.

- [ ] Code: 6 digits, `SecureRandom`, 5–10 minute TTL, stored as an HMAC.
- [ ] Limits: guesses per code, codes per number per hour and per day, per IP/device, per prefix, global failed-check ratio.
- [ ] Atomic check: compare and consume or decrement in one step; approve once.
- [ ] Delivery: two or more providers, routing by country, automatic switch on a missing receipt, resend the same code, voice fallback.
- [ ] Fraud: conversion per prefix, breaker, captcha or attestation, allow-listed countries, spend alerts.
- [ ] Privacy: phone numbers encrypted or hashed, no account enumeration, audit log retention.
- [ ] Compliance: registered sender ids and templates where required (India's DLT).
- [ ] Edge cases: number formats and leading zeros, numbers that moved carriers, landlines, users abroad, delayed SMS, two devices, a code typed after it expired, clock skew between services.

## 17. Interview questions with answers
> **In one line:** short answers worth saying aloud.

1. **How do you design an OTP service?** API checks limits and risk, makes a `SecureRandom` code, stores its HMAC with a TTL and attempt count, queues the send; workers route to providers; receipts trigger failover; checks are atomic; a fraud monitor watches conversion and cost.
2. **How many digits and how long?** 6 digits, 5–10 minutes, 5 guesses per code, a few codes per number per day; with those, a year-long attack succeeded 0.55% of the time in my arithmetic (3 codes a day).
3. **How do you stop brute force?** Limit guesses per code **and** codes per number, IP and device; lock out after repeated dead codes; constant-time compare; watch the global failed-check ratio.
4. **What if the SMS provider is down?** Multiple providers per country with health-based routing; switch a send to the next provider when no delivery receipt arrives in about 10 s; voice as a fallback. In my run one provider verified 95.89%, failover 99.68%.
5. **Same code or a new code on resend?** The same, while valid; a new one invalidates the SMS that's merely late.
6. **Why store a hash?** A leaked store shouldn't give out live codes; use a keyed HMAC because 1,000,000 codes are trivial to hash without a key.
7. **Why must check-and-consume be atomic?** Two requests with the right code would both log in; parallel wrong guesses would bypass the attempt limit. Timed: 19,932–19,997 of 20,000 races double-accepted with a 50 µs gap.
8. **What is SMS pumping and how do you stop it?** Bots trigger codes to premium numbers for a fee share; stop it with per-prefix conversion breakers, captcha/attestation, country allow-lists and spend alerts.
9. **SMS OTP vs TOTP vs passkeys?** SMS: works for anyone with a phone, costs money, interceptable (SIM swap, SS7). TOTP: free, offline, needs setup. Passkeys: phishing-resistant, strongest. Use SMS for sign-up and low-risk login, stronger factors for money.
10. **Where do you keep codes?** Redis with a TTL, one key per verification, replicated; the durable record of verifications and sends in a relational database.

## 18. Scenario-based questions
> **In one line:** symptoms and the first thing to check.

1. **"The SMS bill tripled this month."** Look at sends and conversion by prefix: a burst to a few premium prefixes with near-zero approvals is pumping. Turn on the breaker and captcha for those prefixes.
2. **"Users in one country say codes never arrive."** Check that country's provider health by conversion, not receipts; switch its route; confirm the sender id and template registration there.
3. **"Security found an account logged in twice with one code."** The check and the consume are separate calls; make them one atomic script.
4. **"Users complain the code they typed is invalid, but it's the one they received."** A new code on resend, and the old SMS arrived late; resend the same code.
5. **"A pen-tester got into an account by guessing."** Codes per number weren't limited per day, or the limit was per IP only; add the per-number daily cap and lock-out.
6. **"Login conversion dropped 4% after we moved to a cheaper provider."** That provider can't reach some carriers; route those carriers to another provider and measure by conversion.
7. **"After a Redis failover, everyone with a pending code failed."** Expected if writes were lost; users resend. Make sure the code never falls back to accepting unknown codes.

## 19. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.

- **Practice:** [Day 93 practice problems](day-93-practice-problems.md): 3 estimates (an attacker's odds under limits, the SMS bill and its fraud share, providers and code storage), 3 design questions (OTP by voice and WhatsApp, a payment confirmation step-up, a global launch with country rules), and 6 Java problems (a code store with TTL and attempts, sliding-window send limits, choosing a provider and failing over, a per-prefix conversion breaker, a constant-time check, and HOTP from RFC 4226), each checked against Python with a planted bug.
- **Quick revision:**
  - 6 digits, `SecureRandom`, TTL 5–10 min, HMAC stored, 5 guesses per code, a few codes per number per day.
  - Check and consume atomically (Lua script, conditional update, `remove(k, v)`/`compute`).
  - Several providers, route by country, switch on a missing receipt, resend the same code, voice fallback; judge providers by conversion.
  - Pumping: conversion breaker per prefix, captcha/attestation, allowed countries, spend alerts.
  - Here: unlimited new codes cracked 340 of 1,000 accounts in a day; one provider 95.89% verified against 99.68% with failover; pumping Rs 2,484,000 against Rs 414,000 with a breaker; check-then-delete double-accepted in 19,932–19,997 of 20,000 races with a 50 µs gap.
