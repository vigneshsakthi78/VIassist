# System Design Day 56: An Experimentation (A/B Testing) Platform (assigning 50M users a day to hundreds of experiments by hashing, so assignment is sticky, uniform and independent; sizing a test, where a 1% lift on a 5% conversion needs 3.0M users per arm; 2,000 simulated A/A tests where checking daily and stopping at the first p < 0.05 declared 21.3% "winners" against 5.3% for one look at the end; CUPED cutting the variance of the estimate to 36.3%; a crash that hid 4% of treatment users and produced a fake +2.48% lift that a sample ratio check caught; the exposure-to-metric join, timed)

**Goal:**
- Design the platform a product company runs every change through: define an experiment, assign users to variants, log who saw what, compute metrics per variant, and say whether the difference is real.
- Know the choices that matter: **assignment by hashing** (sticky, no storage, independent across experiments), **exposure logging** (analyse who actually saw the change), **sample size and power** (decide before you start), **peeking** (looking every day inflates false positives), **variance reduction** (CUPED), **sample ratio mismatch** (the check that catches broken pipelines), **layers and holdouts** (many experiments on the same users), and **guardrails** (stop a change that breaks something else).
- Ready for: "Design an A/B testing platform", "How do you assign users to variants?", "How many users do you need?", "Why can't we stop the test as soon as it is significant?", "Our treatment has 2% fewer users than control: does it matter?", "How do you run 300 experiments at once?".

**How this was verified, honestly:**
- All four programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, using only the JDK, on a box with 8 CPUs that other programs may share. User counts, rates and conversion rates are assumptions. The users and outcomes are synthetic, drawn from seeded random numbers, so the numbers show how the methods behave, not what any real product gets. What I say about real platforms and papers (Optimizely, Statsig, Microsoft's ExP, Google's layered experiments and others) is as I know them; none of them was run.
- `ExpEstimates`, `Assignment` and `Stats` print the same output every run; each gave the same md5 on 6 runs, and the pasted output is a 7th.
- `ExpCost` measures real time; its ranges come from 7 runs (6 before the build plus the one pasted). Its counts were the same in all 7 runs.
- **Things I changed after a run:**
  - My first `ExpEstimates` turned sample sizes into days by dividing by daily active users, as if 50M new people arrived every day. Most of them are the same people each day, so I divided by an assumed 500k new users a day reaching the tested page instead.
  - My first `Assignment` compared a ramp from "hash mod 10 == 0" to "hash mod 2 == 0" and found it kept every user. That is only because 10 is a multiple of 2, so it proved nothing. I replaced it with two realistic mistakes: re-hashing with a new salt to ramp, and "hash mod number of variants" when adding a variant.
  - In the first `Assignment` run, the uniformity test for one salt came out at 17.3, just above the 5% line of 16.9. A fair hash does that about 1 time in 20, so I added the same test for 20 more salts: none crossed the line.
  - My first `Stats` took 59 s because the CUPED loop recomputed a mean inside its inner loop. I moved it out; the output stayed the same and it runs in about 4 s.
- **Three things a run showed me:**
  - **Peeking quadruples false positives:** of 2,000 A/A tests (no real difference), 5.3% were significant at the planned end, but 21.3% crossed p < 0.05 on some day if you looked every day, most of them in the first days.
  - **Early winners exaggerate:** with a true +5% lift, the tests that were significant on day 14 measured +5.4% on average, but the ones that crossed the line by day 3 measured +12.0%.
  - **A small logging bug produces a confident fake result:** a crash that stopped 20% of old-device users in treatment from logging exposure gave a "lift" of +2.48% with p = 5.25e-05 for a change that did nothing. The sample ratio check (51.04% against 48.96%, chi-square 851) caught it.
- Builds on system design [Day 6](day-06-message-queues-event-driven.md) (event streams), [Day 26](day-26-ad-click-aggregation.md) (click aggregation), [Day 28](day-28-metrics-monitoring.md) (metrics), [Day 37](day-37-feature-flags-remote-config.md) (feature flags, where assignment lives), [Day 47](day-47-like-and-view-counters.md) (counters) and [Day 55](day-55-recommendation-system.md) (online evaluation).

---

## 1. The problem
> **In one line:** let hundreds of teams try changes on real users at the same time, and tell each team truthfully whether its change helped, hurt or did nothing.
>
> **Picture:** a clinical trial run on a website: patients picked at random get the new pill or the old one, and a statistician who doesn't care which one wins reads the results.

- **Define:** an experiment has variants (control, treatment), a traffic share, a target audience, a primary metric and guardrail metrics, decided before it starts.
- **Assign:** every eligible user gets one variant, the same one every time, without a database lookup on the request path.
- **Log exposure:** record that this user actually reached the changed screen, in this variant.
- **Compute:** join exposures with the behaviour events, aggregate per user, then per variant.
- **Decide:** an estimate of the difference with a confidence interval, plus checks that the experiment itself is healthy.

## 2. Key definitions
> **In one line:** the words used in every experimentation design.
>
> **Picture:** the trial's protocol sheet.

- **Variant (arm):** one version being compared. **Control** is the current product.
- **Unit of randomisation:** what is assigned: usually a user id; sometimes a device, a session, a city or a time window.
- **Exposure:** the moment a user is actually shown the part of the product that differs. Users assigned but never exposed add only noise.
- **Metric:** a number per user (converted or not, revenue, sessions), averaged per variant. **Primary metric:** the one the decision rests on. **Guardrail:** a metric that must not get worse (crashes, latency, unsubscribes).
- **p-value:** if there were no real difference, the chance of a difference at least this big. **Significance level (α):** the p-value below which you call it real, usually 5%; it is the false-positive rate you accept.
- **Power:** the chance of detecting an effect of a given size if it is real, usually 80%. **MDE (minimum detectable effect):** the smallest effect the test is sized to detect.
- **A/A test:** both arms get the same product; it should come out significant only α of the time.
- **Peeking:** checking significance repeatedly and stopping when it crosses the line.
- **SRM (sample ratio mismatch):** the arms' user counts differ from the planned split by more than chance allows.
- **CUPED:** subtracting the part of each user's metric predicted by their behaviour before the experiment, which cuts noise without bias.
- **Layer:** a set of mutually exclusive experiments; different layers overlap, each with its own hash salt. **Holdout:** a share of users kept out of all launches, to measure their combined effect.

## 3. Step 1: requirements
> **In one line:** sticky, fast assignment for everyone, honest results within a day, and safety for the users in the experiment.
>
> **Picture:** the trial's rules: random, blinded, monitored, and stopped if patients get hurt.

**Functional:**
- Create an experiment: variants, split, targeting (country, platform, app version, new users), metrics, planned duration or sample size.
- Assign in the client and on servers, consistently, for logged-in and anonymous users.
- Ramp: 1% → 10% → 50% without moving users who are already in.
- Results: per-metric estimate, confidence interval and p-value, refreshed daily (and hourly for guardrails).
- Health checks: SRM, exposure counts, pre-experiment balance.
- Stop and roll back immediately; auto-stop when a guardrail breaks.

**Non-functional:**
- Assignment adds microseconds, not a network call: 75 billion evaluations a day (section 4).
- The same user gets the same variant on every device and request, for the life of the experiment.
- Results correct, reproducible, and computed the same way for every team.
- Exposure logs never silently lose data in one variant more than the other (section 9).
- Hundreds of experiments at once on the same users without interfering (section 11).

## 4. Step 2: estimates
> **In one line:** assignment is huge but free; the event join is the real pipeline; and sample size, not traffic, limits how many experiments you can run.
>
> **Picture:** the trial's budget: how many patients, for how long.

```java
public class ExpEstimates {                                                     // sizing an experimentation platform: every input below is an assumption
    static void row(String what, String value, String how) { System.out.printf("%-50s %-18s %s%n", what, value, how); }
    static double perArm(double p, double relLift, double zA, double zB) {      // two-proportion test, equal arms
        double p2 = p * (1 + relLift), d = p2 - p; return Math.pow(zA + zB, 2) * (p * (1 - p) + p2 * (1 - p2)) / (d * d);
    }
    public static void main(String[] a) {
        double dau = 50e6, experiments = 300, perUser = 40, eventBytes = 150, sessions = 5;
        System.out.println("assumptions: 50M daily active users; 300 experiments running at once; a user is in about 30% of them;");
        System.out.println("             5 sessions per user per day, flags evaluated once per session in the client; 40 events per user per day, 150 bytes each;");
        System.out.println("             a test at 5% significance (two-sided, z = 1.960) and 80% power (z = 0.842); a 5% baseline conversion rate;");
        System.out.println("             500k users who were not in the experiment yet reach the tested page each day");
        System.out.println();
        row("assignment evaluations/day", String.format("%,.0f B", dau * sessions * experiments / 1e9), "50M x 5 sessions x 300 experiments (local, in the SDK)");
        row("exposure events/day (one per user per experiment)", String.format("%,.0f M", dau * experiments * 0.3 / 1e6), "50M x 300 x 30%");
        row("exposure events/s (average)", String.format("%,.0f", dau * experiments * 0.3 / 86_400), "the exposure log's load");
        row("all events/day", String.format("%,.0f B", dau * perUser / 1e9), "50M x 40");
        row("event log per day", String.format("%.1f TB", dau * perUser * eventBytes / 1e12), "2 B x 150 bytes");
        row("per-user-per-experiment-per-day rows", String.format("%,.0f M", dau * experiments * 0.3 / 1e6), "the daily aggregate the statistics read");
        double zA = 1.95996, zB = 0.84162;
        for (double lift : new double[]{0.10, 0.05, 0.02, 0.01}) {
            double n = perArm(0.05, lift, zA, zB);
            row(String.format("users per arm to detect a %.0f%% relative lift", lift * 100), String.format("%,.0f", n), String.format("%.2f%% -> %.3f%%; at 500k new users a day: %.1f days", 5.0, 5 * (1 + lift), 2 * n / 500_000));
        }
        row("experiments that fit at once at 1% lift, 2 weeks", String.format("%.1f", dau / (2 * perArm(0.05, 0.01, zA, zB))), "if each needs 2 x 3.0M distinct users out of 50M (non-overlapping)");
        row("false positives among 300 A/A tests at 5%", String.format("%.0f", 300 * 0.05), "why 'one metric moved' is weak evidence");
        row("false positives among 300 tests x 20 metrics", String.format("%,.0f", 300 * 20 * 0.05), "multiple comparisons: pick primary metrics in advance");
    }
}
```

Real output (JDK 21):

```text
assumptions: 50M daily active users; 300 experiments running at once; a user is in about 30% of them;
             5 sessions per user per day, flags evaluated once per session in the client; 40 events per user per day, 150 bytes each;
             a test at 5% significance (two-sided, z = 1.960) and 80% power (z = 0.842); a 5% baseline conversion rate;
             500k users who were not in the experiment yet reach the tested page each day

assignment evaluations/day                         75 B               50M x 5 sessions x 300 experiments (local, in the SDK)
exposure events/day (one per user per experiment)  4,500 M            50M x 300 x 30%
exposure events/s (average)                        52,083             the exposure log's load
all events/day                                     2 B                50M x 40
event log per day                                  0.3 TB             2 B x 150 bytes
per-user-per-experiment-per-day rows               4,500 M            the daily aggregate the statistics read
users per arm to detect a 10% relative lift        31,231             5.00% -> 5.500%; at 500k new users a day: 0.1 days
users per arm to detect a 5% relative lift         122,120            5.00% -> 5.250%; at 500k new users a day: 0.5 days
users per arm to detect a 2% relative lift         752,697            5.00% -> 5.100%; at 500k new users a day: 3.0 days
users per arm to detect a 1% relative lift         2,996,683          5.00% -> 5.050%; at 500k new users a day: 12.0 days
experiments that fit at once at 1% lift, 2 weeks   8.3                if each needs 2 x 3.0M distinct users out of 50M (non-overlapping)
false positives among 300 A/A tests at 5%          15                 why 'one metric moved' is weak evidence
false positives among 300 tests x 20 metrics       300                multiple comparisons: pick primary metrics in advance
```

**What they mean:**
- **Assignment can't be a service call:** 75 billion evaluations a day is 870,000 a second. The SDK holds the experiment configuration and computes a hash locally; `ExpCost` measured about 2.6–2.9 ns per assignment.
- **Exposure logging is a stream of its own:** 52,000 events/s, plus the 2 billion behaviour events a day it is joined with.
- **Sample size grows with 1 / effect²:** halving the effect you want to detect needs 4x the users. A 10% lift needs 31,231 users per arm; a 1% lift needs 2,996,683.
- **Small effects are the expensive ones**, and mature products mostly have small effects: 12 days at 500k new users a day for a 1% lift on a 5% conversion.
- **Multiple comparisons:** 300 experiments with 20 metrics each produce about 300 "significant" results by chance every time. Pick one primary metric per experiment in advance.

## 5. Step 3: the API
> **In one line:** a control plane for defining experiments, an SDK call for assignment, and a results API.
>
> **Picture:** the protocol office, the pill dispenser and the statistician's report.

```
POST /experiments              {key, layer, variants: [{name, weight}], targeting, primary_metric, guardrails, planned_users}
POST /experiments/{key}/ramp   {treatment_percent: 50}           -- widens bucket ranges; never re-hashes
POST /experiments/{key}/stop   {reason}                           -- everyone gets control at the next config refresh

SDK:  variant = client.getVariant("checkout-v2", user)           -- local hash, no network call
      client.logExposure("checkout-v2", user, variant)            -- only when the changed screen is shown

GET  /experiments/{key}/results?metric=conversion
     -> {control: {users, mean}, treatment: {users, mean}, lift, ci95, p_value, srm_p_value, cuped: true, as_of}
```

- **Config is pushed, not fetched per call:** the SDK keeps the current experiment definitions (salts, bucket ranges, targeting) and refreshes them every few seconds to a minute, as in [Day 37](day-37-feature-flags-remote-config.md).
- **`getVariant` and `logExposure` are separate:** assignment may be evaluated early (to prefetch), but exposure is logged only where the user sees the difference.
- **Exposure events carry** experiment key, variant, user id, timestamp, platform and app version, so health checks can be split by segment.

## 6. Step 4: the data model
> **In one line:** experiment definitions are small and versioned; exposures and events are huge, append-only logs; results are daily aggregates.
>
> **Picture:** the protocol binder, the dispenser's log, and the statistician's tables.

| Table | Key | Fields | Size |
|---|---|---|---|
| experiments | key | layer, salt, variants and bucket ranges, targeting, metrics, status, version | thousands of rows |
| config_history | key, version | full definition, who changed it, when | small, audit |
| exposures | date, experiment, user | variant, first_seen, platform, app_version | 4.5 B rows/day (section 4) |
| events | date, user | type, value, timestamp | 2 B rows/day, 0.3 TB |
| user_day_metrics | date, experiment, user | variant, each metric's value, pre-period covariates | 4.5 B rows/day |
| results | experiment, metric, date | per-variant n, sum, sum of squares, estimates, p-values | small |

- **No assignment table:** the variant is a pure function of (salt, user id, bucket ranges), so it never needs storing; the exposures log records what happened.
- **Store sums and sums of squares per variant:** means, variances and z-tests come from three numbers per variant, so daily aggregates can be added up across days. (CUPED also needs the sums of the covariate and of covariate × metric.)
- **Keep config versions:** a result is only interpretable with the definition that was live, including every ramp.

## 7. Step 5: the high-level design
> **In one line:** a control plane pushes definitions to SDKs that assign locally; exposures and events flow into a log; a daily (and hourly) pipeline joins them and runs the statistics.
>
> **Picture:** the protocol office sends sealed envelopes to every clinic; clinics hand out pills and write down who got what; at night the statistician collects the notebooks.

```
  experimenter --> Control plane (UI + API) --> experiments DB (versioned)
                         |
                         | config snapshot (salts, ranges, targeting), pushed via CDN / config service
                         v
  app / server SDK:  getVariant() = hash(salt, user) -> bucket -> variant      (local, ~ns)
                     logExposure() ----------------+
  product events (clicks, orders) ---------------+ |
                                                 v v
                                          event log (Kafka-like)
                                         /                    \
                     streaming job (minutes)              daily batch job
                     guardrails, SRM, exposure counts      join exposures x events -> user_day_metrics
                              |                            CUPED covariates, per-variant sums
                              v                                   |
                     alerts / auto-stop                     statistics engine -> results DB -> results UI
```

- **The request path never waits for the platform:** if the config service is down, SDKs keep the last snapshot; if it never arrived, they return control.
- **Two speeds of analysis:** guardrails and SRM hourly or faster, because they protect users; the decision metrics daily, because they need whole days (weekday and weekend behaviour differ).
- **One statistics engine for everyone:** teams pick metrics from a shared catalogue with one definition each, so "conversion" means the same thing in every result.

## 8. Deep dive: assignment by hashing
> **In one line:** bucket = hash(experiment salt, user id) mod 1,000, and a variant owns a range of buckets; that makes assignment sticky, stateless, uniform and independent across experiments.
>
> **Picture:** every patient has a fixed lottery number per trial; the trial says "numbers 0 to 499 get the new pill", and widening it to 0–799 adds patients without moving anyone.

`Assignment` hashes user ids 1 to 1,000,000 (the salt's string hash, XORed with the id, through SplitMix64's mixing function) into 1,000 buckets; B owns buckets 0–499.

```java
import java.util.*;
public class Assignment {                                                       // assigning users to variants by hashing: uniform, sticky, independent across experiments
    static long mix(long z) { z = (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9L; z = (z ^ (z >>> 27)) * 0x94d049bb133111ebL; return z ^ (z >>> 31); }   // SplitMix64's finaliser
    static long saltHash(String s) { long h = 1125899906842597L; for (char c : s.toCharArray()) h = 31 * h + c; return mix(h); }
    static int bucket(long user, String salt) { return (int) Long.remainderUnsigned(mix(user ^ saltHash(salt)), 1000); }   // 0..999
    static double chi2(long[] obs, double[] expShare, long n) { double c = 0; for (int i = 0; i < obs.length; i++) { double e = n * expShare[i]; c += (obs[i] - e) * (obs[i] - e) / e; } return c; }
    public static void main(String[] a) {
        int N = 1_000_000;
        System.out.println("1,000,000 users (ids 1..1,000,000), 1,000 buckets per experiment, variant B = buckets 0..499");
        long[] cnt = new long[10]; for (long u = 1; u <= N; u++) cnt[bucket(u, "checkout-v2") / 100]++;
        System.out.println("uniformity: users per 100-bucket slice " + Arrays.toString(cnt) + String.format("; chi-square %.1f (9 degrees of freedom; 16.9 is the 5%% line)", chi2(cnt, fill(10, 0.1), N)));
        int over = 0; StringBuilder all = new StringBuilder();
        for (int e = 0; e < 20; e++) { long[] c = new long[10]; for (long u = 1; u <= N; u++) c[bucket(u, "exp-" + e) / 100]++; double x = chi2(c, fill(10, 0.1), N); all.append(String.format(" %.1f", x)); if (x > 16.9) over++; }
        System.out.println("the same test for 20 other salts:" + all + "; above 16.9: " + over + " of 20 (a fair hash crosses the 5% line about 1 time in 20)");
        long[] same = new long[4], salted = new long[4];
        for (long u = 1; u <= N; u++) {
            boolean b1 = bucket(u, "checkout-v2") < 500;
            same[(b1 ? 2 : 0) + (bucket(u, "checkout-v2") < 500 ? 1 : 0)]++;          // a second experiment reusing the same salt
            salted[(b1 ? 2 : 0) + (bucket(u, "search-ranking") < 500 ? 1 : 0)]++;    // a second experiment with its own salt
        }
        System.out.println("two experiments, same salt:  AA " + same[0] + "  AB " + same[1] + "  BA " + same[2] + "  BB " + same[3] + "  (every B user of one is B in the other)");
        System.out.println("two experiments, own salts:  AA " + salted[0] + "  AB " + salted[1] + "  BA " + salted[2] + "  BB " + salted[3] + String.format("  chi-square for independence %.1f (3 df; 7.8 at 5%%)", chi2(salted, fill(4, 0.25), N)));
        int wasB = 0, keptRange = 0, keptResalt = 0;
        for (long u = 1; u <= N; u++) {
            int b = bucket(u, "checkout-v2");
            if (b < 100) { wasB++; if (b < 500) keptRange++; if (bucket(u, "checkout-v2-50pct") < 500) keptResalt++; }   // ramp 10% -> 50%
        }
        System.out.printf("ramp B from 10%% to 50%%: widening the bucket range kept %,d of %,d B users in B (%.1f%%); re-hashing with a new salt kept %,d (%.1f%%)%n",
            keptRange, wasB, 100.0 * keptRange / wasB, keptResalt, 100.0 * keptResalt / wasB);
        int abSwapRange = 0, abSwapMod = 0;
        for (long u = 1; u <= N; u++) {
            int b = bucket(u, "checkout-v2");
            int before = b < 500 ? 0 : 1, after = b < 334 ? 0 : b < 500 ? 2 : b < 834 ? 1 : 2;   // add C by taking the top third of each range
            if (before != after && after != 2) abSwapRange++;
            long h = mix(u ^ saltHash("checkout-v2"));
            int mBefore = (int) Long.remainderUnsigned(h, 2), mAfter = (int) Long.remainderUnsigned(h, 3);   // "hash % number of variants"
            if (mBefore != mAfter && mAfter != 2) abSwapMod++;
        }
        System.out.printf("adding a variant C: bucket ranges moved %,d users between A and B; 'hash %% variants' moved %,d (%.1f%%)%n", abSwapRange, abSwapMod, 100.0 * abSwapMod / N);
        int moved = 0; for (long u = 1; u <= N; u++) if ((bucket(u, "checkout-v2") < 500) != (bucket(u, "checkout-v2-fixed") < 500)) moved++;
        System.out.printf("renaming the salt (restarting the experiment): %,d of %,d users (%.1f%%) change variant%n", moved, N, 100.0 * moved / N);
    }
    static double[] fill(int n, double v) { double[] x = new double[n]; Arrays.fill(x, v); return x; }
}
```

Real output (JDK 21):

```text
1,000,000 users (ids 1..1,000,000), 1,000 buckets per experiment, variant B = buckets 0..499
uniformity: users per 100-bucket slice [100506, 99431, 100060, 99365, 100006, 99950, 100375, 99996, 100679, 99632]; chi-square 17.3 (9 degrees of freedom; 16.9 is the 5% line)
the same test for 20 other salts: 10.3 9.8 10.2 3.8 7.3 15.6 9.3 4.5 4.9 6.0 9.8 8.4 7.7 10.2 9.6 8.1 13.1 4.0 10.8 8.3; above 16.9: 0 of 20 (a fair hash crosses the 5% line about 1 time in 20)
two experiments, same salt:  AA 500632  AB 0  BA 0  BB 499368  (every B user of one is B in the other)
two experiments, own salts:  AA 250358  AB 250274  BA 249573  BB 249795  chi-square for independence 1.7 (3 df; 7.8 at 5%)
ramp B from 10% to 50%: widening the bucket range kept 100,506 of 100,506 B users in B (100.0%); re-hashing with a new salt kept 50,120 (49.9%)
adding a variant C: bucket ranges moved 0 users between A and B; 'hash % variants' moved 333,805 (33.4%)
renaming the salt (restarting the experiment): 500,554 of 1,000,000 users (50.1%) change variant
```

**What it shows:**
- **Uniform:** each tenth of the buckets got 99,365–100,679 users. The chi-square for the first salt was 17.3, just over the 5% line (16.9); 20 other salts gave 3.8–15.6, none over. A fair hash crosses the line about 1 time in 20, so one test means little; a broken hash would cross it every time.
- **Independent only with separate salts:** two experiments with the same salt put every B user of one into B of the other (AB = BA = 0), so their effects can't be separated. With their own salts the four combinations were 249,573–250,358 each (chi-square 1.7, well under 7.8).
- **Ramp by widening ranges:** going from 10% to 50% kept all 100,506 B users in B. Re-hashing with a new salt kept only 49.9% of them, so half of the people who had the new checkout lose it, which both confuses users and mixes two populations in the data.
- **Add a variant by carving ranges:** taking the top third of each range for C moved nobody between A and B. "hash mod number of variants" moved 33.4% of all users between A and B.
- **A new salt is a new experiment:** 50.1% of users change variant. Do that on purpose when restarting after a bug, so users who saw the broken version are re-randomised, and never by accident.
- **Sticky across devices** requires the same id: a logged-in user id everywhere, or a device id for anonymous users, with the known problem that logging in mid-session can change the id and the variant. Platforms either assign anonymous ids and keep them after login, or pick the unit per experiment, as I know them.
- **Targeting before hashing:** "only Android, version ≥ 5.2" filters users first; the hash then splits only eligible users, so both arms have the same mix.

## 9. Deep dive: the statistics that go wrong
> **In one line:** a fixed test on a planned sample is honest; looking every day, trusting early winners, or analysing a biased log is not, and each of those happens by default unless the platform prevents it.
>
> **Picture:** a trial where the doctor checks results every morning and stops on the first good day, or where some sick patients in the new-pill group quietly drop out.

`Stats` has three parts, all simulated from seed 5656:
- **Part 1:** 2,000 experiments of 14 days, with 10,000 new users per arm per day and a 5.00% conversion, first with no difference (A/A), then with a true +5% lift. A two-proportion z-test is run every day.
- **Part 2:** CUPED on a revenue metric that is correlated (about 0.8) with each user's revenue last month; 1,000 experiments of 5,000 users per arm.
- **Part 3:** a sample ratio mismatch caused by a crash before the exposure is logged.

```java
import java.util.*;
public class Stats {                                                            // the statistics an experimentation platform must get right, simulated with a fixed seed
    static double phi(double x) {                                               // standard normal CDF via erf (Abramowitz-Stegun 7.1.26, error < 1.5e-7)
        double t = 1 / (1 + 0.3275911 * Math.abs(x) / Math.sqrt(2));
        double e = 1 - t * (0.254829592 + t * (-0.284496736 + t * (1.421413741 + t * (-1.453152027 + t * 1.061405429)))) * Math.exp(-x * x / 2);
        return x >= 0 ? 0.5 * (1 + e) : 0.5 * (1 - e);
    }
    static double pTwo(double z) { return 2 * (1 - phi(Math.abs(z))); }
    static double zProp(long ca, long na, long cb, long nb) {                   // two-proportion z-test, pooled variance
        double pa = (double) ca / na, pb = (double) cb / nb, p = (double) (ca + cb) / (na + nb);
        return (pb - pa) / Math.sqrt(p * (1 - p) * (1.0 / na + 1.0 / nb));
    }
    static long binom(SplittableRandom r, int n, double p) { long c = 0; for (int i = 0; i < n; i++) if (r.nextDouble() < p) c++; return c; }
    static String pct(double x) { return String.format("%.1f%%", 100 * x); }
    public static void main(String[] args) {
        SplittableRandom r = new SplittableRandom(5656);
        int EXPS = 2_000, DAYS = 14, PER_DAY = 10_000;
        System.out.println("PART 1: 2,000 simulated experiments, 14 days, 10,000 new users per arm per day, baseline conversion 5.00%");
        for (double lift : new double[]{0.0, 0.05}) {
            int fixed = 0, peek = 0; double sumEarly = 0; int nEarly = 0; double sumFixedWin = 0; int nFixedWin = 0; int[] stopDay = new int[DAYS + 1];
            for (int e = 0; e < EXPS; e++) {
                long ca = 0, cb = 0, n = 0; boolean stopped = false;
                for (int d = 1; d <= DAYS; d++) {
                    ca += binom(r, PER_DAY, 0.05); cb += binom(r, PER_DAY, 0.05 * (1 + lift)); n += PER_DAY;
                    double z = zProp(ca, n, cb, n);
                    if (!stopped && pTwo(z) < 0.05) { stopped = true; peek++; stopDay[d]++; if (z > 0 && d <= 3) { sumEarly += (double) cb / ca - 1; nEarly++; } }
                    if (d == DAYS && pTwo(z) < 0.05) { fixed++; if (z > 0) { sumFixedWin += (double) cb / ca - 1; nFixedWin++; } }
                }
            }
            String what = lift == 0 ? "A/A (no real difference)" : "A/B (true lift +5%)";
            System.out.printf("  %-26s significant at day 14 only: %s   checking daily, stopping at the first p < 0.05: %s%n", what, pct((double) fixed / EXPS), pct((double) peek / EXPS));
            if (lift > 0) System.out.printf("  %-26s mean measured lift of the day-14 winners: +%.1f%%; of the ones stopped as winners by day 3: +%.1f%% (%d of them)%n", "", 100 * sumFixedWin / nFixedWin, 100 * sumEarly / nEarly, nEarly);
            else System.out.printf("  %-26s A/A experiments first 'significant' on day 1..14: %s%n", "", Arrays.toString(Arrays.copyOfRange(stopDay, 1, DAYS + 1)));
        }
        System.out.println();
        System.out.println("PART 2: CUPED on revenue per user; 1,000 experiments, 5,000 users per arm; true effect +1.00 on a mean near 100");
        System.out.println("        last month's revenue X ~ N(100, 30); this month's Y = 0.8 X + 20 + N(0, 18) (+1 for treatment), so corr(X, Y) is about 0.8");
        int E2 = 1_000, N2 = 5_000; double[] plain = new double[E2], cuped = new double[E2]; int sigPlain = 0, sigCuped = 0;
        for (int e = 0; e < E2; e++) {
            double[] xa = new double[N2], ya = new double[N2], xb = new double[N2], yb = new double[N2];
            for (int i = 0; i < N2; i++) { xa[i] = 100 + 30 * r.nextGaussian(); ya[i] = 0.8 * xa[i] + 20 + 18 * r.nextGaussian(); }
            for (int i = 0; i < N2; i++) { xb[i] = 100 + 30 * r.nextGaussian(); yb[i] = 0.8 * xb[i] + 20 + 18 * r.nextGaussian() + 1; }
            double mx = (mean(xa) + mean(xb)) / 2, my = mean2(ya, yb), cov = 0, vx = 0;
            for (int i = 0; i < N2; i++) { cov += (xa[i] - mx) * (ya[i] - my) + (xb[i] - mx) * (yb[i] - my); vx += (xa[i] - mx) * (xa[i] - mx) + (xb[i] - mx) * (xb[i] - mx); }
            double theta = cov / vx;
            double[] aa = new double[N2], bb = new double[N2];
            for (int i = 0; i < N2; i++) { aa[i] = ya[i] - theta * (xa[i] - mx); bb[i] = yb[i] - theta * (xb[i] - mx); }
            plain[e] = mean(yb) - mean(ya); cuped[e] = mean(bb) - mean(aa);
            if (Math.abs(plain[e] / Math.sqrt(var(ya) / N2 + var(yb) / N2)) > 1.95996) sigPlain++;
            if (Math.abs(cuped[e] / Math.sqrt(var(aa) / N2 + var(bb) / N2)) > 1.95996) sigCuped++;
        }
        System.out.printf("  plain difference of means: average estimate %.3f, spread (sd) %.3f, significant in %s%n", mean(plain), Math.sqrt(var(plain)), pct((double) sigPlain / E2));
        System.out.printf("  CUPED-adjusted:            average estimate %.3f, spread (sd) %.3f, significant in %s%n", mean(cuped), Math.sqrt(var(cuped)), pct((double) sigCuped / E2));
        System.out.printf("  variance of the estimate cut to %s of plain (theory: 1 - corr^2)%n", pct(var(cuped) / var(plain)));
        System.out.println();
        System.out.println("PART 3: a sample ratio mismatch. 2,000,000 users split 50/50; the change does nothing.");
        System.out.println("        20% of users are on old devices (convert at 2%), the rest convert at 6%; the treatment build crashes before logging exposure for 20% of old-device users");
        long[] logged = new long[2], conv = new long[2], all = new long[2], convAll = new long[2];
        for (int u = 0; u < 2_000_000; u++) {
            int arm = r.nextInt(2); boolean old = r.nextDouble() < 0.2; boolean c = r.nextDouble() < (old ? 0.02 : 0.06);
            all[arm]++; if (c) convAll[arm]++;
            boolean crashed = arm == 1 && old && r.nextDouble() < 0.2;
            if (!crashed) { logged[arm]++; if (c) conv[arm]++; }
        }
        double chi = 0, tot = logged[0] + logged[1]; for (int i = 0; i < 2; i++) chi += Math.pow(logged[i] - tot / 2, 2) / (tot / 2);
        double z = zProp(conv[0], logged[0], conv[1], logged[1]);
        System.out.printf("  exposure log: control %,d users, treatment %,d (%.2f%% / %.2f%%); SRM chi-square %.0f, p %s%n", logged[0], logged[1], 100 * logged[0] / tot, 100 * logged[1] / tot, chi, chi > 30 ? "< 1e-6" : String.format("%.3g", pTwo(Math.sqrt(chi))));
        System.out.printf("  analysed by exposure: control %.3f%%, treatment %.3f%%, 'lift' %+.2f%%, z %.2f, p %s%n", 100.0 * conv[0] / logged[0], 100.0 * conv[1] / logged[1], 100 * ((double) conv[1] / logged[1] / ((double) conv[0] / logged[0]) - 1), z, pTwo(z) < 1e-6 ? "< 1e-6" : String.format("%.3g", pTwo(z)));
        double z2 = zProp(convAll[0], all[0], convAll[1], all[1]);
        System.out.printf("  analysed by assignment, outcome from the server log: control %.3f%%, treatment %.3f%%, z %.2f, p %.3g%n", 100.0 * convAll[0] / all[0], 100.0 * convAll[1] / all[1], z2, pTwo(z2));
    }
    static double mean(double[] x) { double s = 0; for (double v : x) s += v; return s / x.length; }
    static double mean2(double[] a, double[] b) { return (mean(a) + mean(b)) / 2; }
    static double var(double[] x) { double m = mean(x), s = 0; for (double v : x) s += (v - m) * (v - m); return s / (x.length - 1); }
}
```

Real output (JDK 21):

```text
PART 1: 2,000 simulated experiments, 14 days, 10,000 new users per arm per day, baseline conversion 5.00%
  A/A (no real difference)   significant at day 14 only: 5.3%   checking daily, stopping at the first p < 0.05: 21.3%
                             A/A experiments first 'significant' on day 1..14: [91, 71, 36, 39, 27, 25, 31, 18, 17, 16, 18, 13, 13, 11]
  A/B (true lift +5%)        significant at day 14 only: 86.3%   checking daily, stopping at the first p < 0.05: 92.2%
                             mean measured lift of the day-14 winners: +5.4%; of the ones stopped as winners by day 3: +12.0% (693 of them)

PART 2: CUPED on revenue per user; 1,000 experiments, 5,000 users per arm; true effect +1.00 on a mean near 100
        last month's revenue X ~ N(100, 30); this month's Y = 0.8 X + 20 + N(0, 18) (+1 for treatment), so corr(X, Y) is about 0.8
  plain difference of means: average estimate 1.023, spread (sd) 0.606, significant in 40.9%
  CUPED-adjusted:            average estimate 1.011, spread (sd) 0.365, significant in 79.9%
  variance of the estimate cut to 36.3% of plain (theory: 1 - corr^2)

PART 3: a sample ratio mismatch. 2,000,000 users split 50/50; the change does nothing.
        20% of users are on old devices (convert at 2%), the rest convert at 6%; the treatment build crashes before logging exposure for 20% of old-device users
  exposure log: control 1,000,453 users, treatment 959,605 (51.04% / 48.96%); SRM chi-square 851, p < 1e-6
  analysed by exposure: control 5.187%, treatment 5.316%, 'lift' +2.48%, z 4.04, p 5.25e-05
  analysed by assignment, outcome from the server log: control 5.187%, treatment 5.185%, z -0.06, p 0.952
```

**What it shows:**
- **One look at the planned end is honest:** 5.3% of A/A tests were significant at day 14, close to the 5% promised.
- **Peeking is not:** stopping at the first day with p < 0.05 declared 21.3% of A/A tests winners or losers. 91 crossed on day 1 and 71 on day 2, when samples are small and noisy. Every extra look is another chance for noise to cross the line.
- **The fixes, as I know them:** fix the sample size in advance and look only at the end (the "peek" button shows data but no decision); or use a method built for continuous monitoring, such as sequential tests (always-valid p-values or group-sequential boundaries that spend α across planned looks), which some commercial platforms use for exactly this reason. Guardrails can still be checked continuously, because stopping a harmful change early is the right kind of error.
- **Power matches the plan:** with 140,000 users per arm, a true +5% lift was found 86.3% of the time; section 4 said 122,120 per arm gives 80%.
- **Early winners exaggerate (the winner's curse):** day-14 winners measured +5.4% on average for a true +5%; tests that crossed the line by day 3 measured +12.0%. Only a large measured lift can be significant on a small sample, so stopping early selects overestimates. Report the full-length estimate, not the first significant one.
- **CUPED cut the variance of the estimate to 36.3%,** close to the theory of 1 − 0.8² = 36%. The estimate stayed unbiased (1.011 against a true 1.00), and the share of experiments that found the +1 effect went from 40.9% to 79.9%. That is the same as having 2.75x more users (1 ÷ 0.363). It needs a pre-experiment value for each user, so it helps least for new users.
- **SRM catches a bug the result can't show:** treatment had 959,605 users against 1,000,453 (48.96%). A 50/50 split that far off has p < 1e-6. The missing users were old-device users who convert less, so treatment looked better: +2.48%, p = 5.25e-05, for a change that did nothing. Analysed by assignment with the outcome from a server log, the difference vanished (z −0.06, p 0.952).
- **The rule:** when SRM fails, don't read the result; find the bug. Common causes, as I know them: a crash or slow load in one variant, redirects that lose users, bots filtered differently, exposure logged in different places per variant, or a ramp that changed the split mid-way.

## 10. Deep dive: the metrics pipeline (timed)
> **In one line:** assignment is a few nanoseconds once salts are cached; the cost is the daily join of exposures with events, which should be a sort or partitioned join, not a giant hash map of boxed objects.
>
> **Picture:** handing out pills is instant; reading every clinic's notebook at night is the real work.

`ExpCost` times 30 million assignments (100,000 users × 300 experiments) with the salt hashed on every call and with it hashed once, then joins 2,000,000 exposed users with 20,000,000 events (1% are conversions) to count converted users per variant, once with `HashMap<Long,Integer>` and `HashSet<Long>`, and once with a sorted `long[]` and binary search. Both joins must give the same counts.

```java
import java.util.*;
public class ExpCost {                                                          // what assignment and the exposure-to-metric join cost on one core (timed; numbers vary run to run)
    static long mix(long z) { z = (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9L; z = (z ^ (z >>> 27)) * 0x94d049bb133111ebL; return z ^ (z >>> 31); }
    static long saltHash(String s) { long h = 1125899906842597L; for (int i = 0; i < s.length(); i++) h = 31 * h + s.charAt(i); return mix(h); }
    public static void main(String[] a) {
        String[] salts = new String[300]; long[] pre = new long[300];
        for (int i = 0; i < 300; i++) { salts[i] = "experiment-number-" + i + "-checkout-flow"; pre[i] = saltHash(salts[i]); }
        long sink = 0;
        for (int rep = 0; rep < 3; rep++) {                                     // the last repetition is reported; the first two warm up the JIT
            long t0 = System.nanoTime(); long s1 = 0;
            for (long u = 1; u <= 100_000; u++) for (int e = 0; e < 300; e++) s1 += Long.remainderUnsigned(mix(u ^ saltHash(salts[e])), 1000) < 500 ? 1 : 0;
            long t1 = System.nanoTime(); long s2 = 0;
            for (long u = 1; u <= 100_000; u++) for (int e = 0; e < 300; e++) s2 += Long.remainderUnsigned(mix(u ^ pre[e]), 1000) < 500 ? 1 : 0;
            long t2 = System.nanoTime(); sink += s1 + s2;
            if (rep == 2) {
                if (s1 != s2) throw new AssertionError();
                System.out.printf("30M assignments (100,000 users x 300 experiments): hashing the salt each time %.1f ns each, salt hash cached %.1f ns each%n", (t1 - t0) / 30e6, (t2 - t1) / 30e6);
                System.out.printf("  one user's 300 assignments with the cached salt: %.1f us%n", (t2 - t1) / 1e5 / 1e3);
            }
        }
        SplittableRandom r = new SplittableRandom(56);
        int users = 2_000_000, events = 20_000_000; long[] uid = new long[users];
        for (int i = 0; i < users; i++) uid[i] = mix(i + 1L) & Long.MAX_VALUE;
        long[] evUser = new long[events]; for (int i = 0; i < events; i++) evUser[i] = uid[r.nextInt(users)];
        boolean[] evConv = new boolean[events]; for (int i = 0; i < events; i++) evConv[i] = r.nextDouble() < 0.01;
        for (int rep = 0; rep < 3; rep++) {
            long t0 = System.nanoTime();
            HashMap<Long, Integer> arm = new HashMap<>(); for (int i = 0; i < users; i++) arm.put(uid[i], (int) (mix(uid[i] ^ pre[7]) & 1));
            HashSet<Long> converted = new HashSet<>(); for (int i = 0; i < events; i++) if (evConv[i] && arm.containsKey(evUser[i])) converted.add(evUser[i]);
            long[] c = new long[2]; for (long u : converted) c[arm.get(u)]++;
            long t1 = System.nanoTime();
            long[] su = uid.clone(); Arrays.sort(su); int[] ar = new int[users]; for (int i = 0; i < users; i++) ar[i] = (int) (mix(su[i] ^ pre[7]) & 1);
            boolean[] conv = new boolean[users]; for (int i = 0; i < events; i++) if (evConv[i]) { int k = Arrays.binarySearch(su, evUser[i]); if (k >= 0) conv[k] = true; }
            long[] d = new long[2]; for (int i = 0; i < users; i++) if (conv[i]) d[ar[i]]++;
            long t2 = System.nanoTime(); sink += c[0] + d[1];
            if (rep == 2) {
                if (c[0] != d[0] || c[1] != d[1]) throw new AssertionError();
                System.out.printf("join 2M exposures with 20M events (users converted: %,d control, %,d treatment):%n", c[0], c[1]);
                System.out.printf("  HashMap<Long,Integer> + HashSet<Long>: %.2f s;  sorted long[] + binary search: %.2f s%n", (t1 - t0) / 1e9, (t2 - t1) / 1e9);
            }
        }
        System.out.println("(checksum " + (sink & 0xffff) + ")");
    }
}
```

Real output (JDK 21):

```text
30M assignments (100,000 users x 300 experiments): hashing the salt each time 27.5 ns each, salt hash cached 2.7 ns each
  one user's 300 assignments with the cached salt: 0.8 us
join 2M exposures with 20M events (users converted: 94,778 control, 94,620 treatment):
  HashMap<Long,Integer> + HashSet<Long>: 0.47 s;  sorted long[] + binary search: 0.23 s
(checksum 56390)
```

**Over 7 runs:**
- **Assignment:** 25.9–27.5 ns each when the salt string is hashed every call, 2.6–2.9 ns with the salt's hash cached in the config (9.2–10.2x faster). One user's 300 assignments took 0.8–0.9 µs. Cache whatever the configuration lets you precompute.
- **The join:** 0.43–0.49 s with boxed hash maps against 0.23–0.28 s with a sorted primitive array (1.6–2.0x). Both counted 94,778 and 94,620 converted users. At 4.5 billion exposure rows a day this is a distributed job, but the same lesson holds: partition by user id, sort or hash within each partition on primitive data, and aggregate before shuffling.
- **Pre-aggregate per user-day:** the statistics need only per-variant n, sum and sum of squares (plus covariate sums for CUPED), so the expensive join runs once a day and every metric and every date range reads the small table.

## 11. Many experiments at once: layers, holdouts and interference
> **In one line:** experiments that can clash share a layer and split its buckets; experiments that can't clash sit in different layers with their own salts and overlap freely; a holdout measures everything together.
>
> **Picture:** a hospital where two trials on the same drug class never share patients, but a diet trial and a sleep trial can.

- **Overlapping is the default:** with independent salts, each experiment's other-experiment mix is the same in both arms (section 8: 249,573–250,358 per combination), so effects don't leak into each other's estimates on average. Without overlap, section 4 says only about 8 experiments needing 1% sensitivity fit into 50M users.
- **Layers for conflicts:** two experiments that change the same button colour, or whose combination breaks the page, go in one layer; the layer's 1,000 buckets are divided between them, so a user is in at most one. Google described this layered design in a 2010 paper on overlapping experiments, as I know it.
- **Interactions are real but usually small:** when two overlapping changes interact strongly, a factorial analysis (AA/AB/BA/BB cells) shows it; most platforms check for it rather than prevent it.
- **Holdouts:** keep 1–5% of users on the product as it was months ago; comparing them with everyone else measures the combined effect of all launches, which is often smaller than the sum of the individual wins (winner's curse, novelty effects wearing off).
- **Interference breaks the unit:** in a marketplace (riders and drivers, buyers and sellers) or a social network, treating some users changes what control users experience: treated riders take the cars control riders would have had. Randomise bigger units instead, as I know it is done: whole cities or regions (cluster randomisation), alternating time windows for everyone (switchback tests), or clusters of a social graph.
- **Novelty and learning effects:** a new design gets clicks because it is new, or loses them until people learn it. Look at the effect by days since first exposure, and run long enough to see it settle.

## 12. Guardrails, ramps and the decision
> **In one line:** start small to catch breakage, ramp when guardrails are clean, run to the planned size, then decide with the primary metric and the guardrails together.
>
> **Picture:** a new pill given to a few patients first, then more, with a safety board that can stop the trial at any time.

- **Ramp plan:** 1% for a day (crashes, errors, latency), then 10%, then 50/50 for the planned duration. Analyse only the period at the final split, or weight periods properly; a ramp mid-way mixes populations that arrived at different times.
- **Guardrails, checked continuously:** crash rate, error rate, page latency, unsubscribes, revenue. A clear breach auto-stops the experiment; this is where early stopping is right.
- **Decision rules written in advance:** "ship if the primary metric improves with p < 0.05 and no guardrail is worse beyond its threshold". Without them, teams find a metric that moved.
- **Report intervals, not just p-values:** "+1.8% (95% interval +0.3% to +3.3%)" says both whether it is real and whether it is worth it.
- **Long-term and indirect effects:** a change that raises clicks this week may lower retention next quarter; holdouts and long-running experiments catch that, and proxy metrics chosen from past experiments help.

## 13. Failures
> **In one line:** most bad experiment results are pipeline bugs, not statistics; check health before reading the numbers.
>
> **Picture:** the trial's audit: were the right pills given, and were all patients counted?

| Failure | Symptom | Response |
|---|---|---|
| Crash or slow load in one variant | SRM; fewer exposures in that arm | stop reading; fix; restart with a new salt (section 9) |
| Exposure logged in different places per variant | SRM, or exposure rates differ by segment | log exposure at the same point for all variants |
| Config service down | SDKs can't refresh | keep the last snapshot; default to control if none |
| Ramp done by re-hashing | half the treatment users lose the change | widen bucket ranges only (section 8) |
| Bots counted in one arm more | SRM by segment, odd metric spikes | filter bots identically, before assignment if possible |
| Late events | yesterday's result changes today | process by event time with a cut-off; mark days as final |
| Peeking and stopping early | many winners that don't hold up | fixed horizon or sequential tests (section 9) |
| Pre-existing differences between arms | arms differ before the experiment started | check pre-period balance (an A/A on last month's data); re-salt |
| Results job fails | stale dashboards | results carry `as_of`; alert when stale |

## 14. Java built-ins used today, explained
> **In one line:** the few JDK pieces the four programs use.
>
> **Picture:** the statistician's desk tools.

- **`Long.remainderUnsigned`** to turn a 64-bit hash into a bucket without the negative values that `%` gives for negative longs.
- **SplitMix64's finaliser** (two multiply-xorshift rounds), written out by hand: a fast, well-mixed 64-bit hash for assignment. It is not cryptographic, which assignment doesn't need.
- **`SplittableRandom`** with a fixed seed for the simulations: fast, and the same numbers every run, which is why `Stats` prints the same output each time.
- **`SplittableRandom.nextGaussian`** (available since JDK 17, through the `RandomGenerator` interface) for CUPED's normally distributed revenue numbers.
- **An erf approximation** (Abramowitz and Stegun 7.1.26, error below 1.5e-7) for the normal CDF behind p-values; the JDK has no statistics library.
- **`HashMap<Long,Integer>` against a sorted `long[]` with `Arrays.binarySearch`** in `ExpCost`: boxed keys cost memory and time.

## 15. Common mistakes
> **In one line:** experiment designs that produce confident wrong answers.
>
> **Picture:** a trial where the doctor knows who got the pill and stops when he likes the numbers.

- Calling an assignment service on every request instead of hashing locally.
- Reusing a salt across experiments, or ramping by re-hashing (section 8).
- Logging exposure at assignment time instead of when the user sees the change, which dilutes the effect with unexposed users.
- Checking every day and stopping at the first significant result (21.3% false positives here).
- Not checking SRM (a +2.48% "win" from a crash here).
- Deciding which metric matters after seeing the results; 20 metrics give one false "win" each on average.
- Running too short to cover a full week, or too small to detect the effect you care about.
- Randomising users when users affect each other (marketplaces, social features).

## 16. Every-corner checklist
> **In one line:** what to cover before the interviewer asks.
>
> **Picture:** the trial's checklist before the first patient.

- Unit of randomisation: user, device, session, cluster, or time window; and what happens at login.
- Targeting before hashing; the same eligibility in both arms.
- Sample size from the MDE, baseline and variance; duration of whole weeks.
- Exposure logging point; triggered analysis (only exposed users).
- Health checks: SRM, pre-period balance, exposure rates by platform and version.
- Peeking policy: fixed horizon or sequential.
- Variance reduction: CUPED with pre-period data.
- Layers for conflicting experiments; holdouts for cumulative effects.
- Guardrails with auto-stop; ramp plan; rollback in one config push.
- Interference and novelty; long-term effects.
- Privacy: exposure and event logs hold user ids; retention limits and deletion requests.

## 17. Interview questions with answers
> **In one line:** short answers, with today's numbers.
>
> **Picture:** flash cards.

1. **How do you assign users to variants?** bucket = hash(salt, user id) mod 1,000, with a range of buckets per variant: no storage, the same answer every time, uniform (99,365–100,679 users per tenth here).
2. **Why a salt per experiment?** With the same salt, two experiments put the same users in B (AB = BA = 0); with their own salts the combinations were balanced, so overlapping experiments don't bias each other.
3. **How do you ramp from 10% to 50%?** Widen the bucket range: all 100,506 B users stayed in B. Re-hashing kept only 49.9%.
4. **How many users do you need?** n per arm ≈ (z for α + z for power)² × (variance of both arms) ÷ effect²; 31,231 per arm for a 10% lift on 5% conversion, 2,996,683 for 1%.
5. **Why not stop as soon as it's significant?** Each look is another chance for noise: daily checks made 21.3% of A/A tests "significant" against 5.3% for one look; and early winners exaggerate (+12.0% for a true +5%).
6. **How do you get results faster without more users?** CUPED: use pre-period behaviour to remove noise; variance fell to 36.3%, like 2.75x the users. Also choose more sensitive metrics and trigger on exposure.
7. **Treatment has 2% fewer users than control. Does it matter?** Yes: it is a sample ratio mismatch, and the missing users are rarely random. Here it produced a fake +2.48% lift with p = 5.25e-05. Find the cause before reading any result.
8. **How do 300 experiments run at once?** Overlap in different layers with independent salts; experiments that conflict share a layer and split its buckets.
9. **How do you test a change in a ride-sharing marketplace?** Users interfere with each other, so randomise cities or time windows (switchback) instead of riders.
10. **What does the pipeline compute per day?** Join exposures with events into per-user-day metrics, then per-variant n, sum and sum of squares, from which every mean, interval and test follows.

## 18. Scenario-based questions
> **In one line:** short production stories; say what you would check first.
>
> **Picture:** the Monday experiment review.

1. **A team reports a 4% revenue win after three days and wants to ship.** Check SRM and guardrails, then ask whether three days was the plan: early significant results overestimate (+12.0% against a true +5% here). Run to the planned size, covering full weeks.
2. **An A/A test came out significant.** One in 20 will, at α = 5%. If many A/A tests fail, or SRM fails, suspect assignment, logging or bot filtering.
3. **The new checkout wins on mobile web, loses on iOS.** Check SRM per platform first (an iOS crash would look like this), then whether the split by platform was planned or is one of many segments looked at after the fact.
4. **The holdout shows half the gain the launched experiments added up to.** Normal: winner's curse and fading novelty. Use the holdout number for planning, and make small wins prove themselves with longer tests.
5. **Ramping from 10% to 50% made the treatment effect drop.** The ramp may have re-hashed (half the early users lost the change), or the early 10% were different users (time of day, enthusiasts); analyse only the 50% period.
6. **The config service had a 20-minute outage.** SDKs kept their last snapshot, so assignment didn't change; check that no experiment launched or stopped during the outage and that exposure counts show no gap in one arm.

## 19. Quick revision
- Assign by hash(salt, user) mod 1,000 with bucket ranges: sticky, stateless, uniform.
- A salt per experiment for independence; ramp by widening ranges, never re-hashing.
- Size before you start: 1% lift on 5% needs 3.0M per arm; effect halves, users x4.
- Peeking: 21.3% false positives against 5.3%; use a fixed horizon or sequential tests.
- Early winners exaggerate: +12.0% measured for a true +5%.
- CUPED: variance to 36.3% with a 0.8-correlated pre-period metric.
- SRM first: a hidden crash made a +2.48% fake win.
- Layers, holdouts, guardrails; cluster or switchback tests when users interfere.

**Practice:** [Day 56 practice problems](day-56-practice-problems.md): 3 estimates, 3 design questions with model answers, and 6 Java problems checked against independent Python versions.
