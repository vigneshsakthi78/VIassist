# Backend Day 62: Feature Flags and Dynamic Configuration (who gets a flag: stable hash buckets, per-flag salts and what `hashCode` gets wrong; ramps that never take a feature away; a rule engine with targets, rules, rollouts, prerequisites and cycles; a sample ratio check for A/B tests; and changing a running service's config without readers seeing half of it, in memory and on disk, with events or polling)

**Goal:**
- Decide who sees a feature with a **stable, independent, uniform** bucket per user and per flag, and ramp it from 1% to 100% without taking it away from anyone on the way.
- Evaluate flags in a fixed, explainable order (off, prerequisites, targets, rules, rollout, fallthrough), and return a reason with every answer.
- Know when an A/B test's numbers can't be trusted (a **sample ratio mismatch**).
- Change configuration while the service runs: publish a whole new snapshot at once, write files atomically, validate before applying, and react to changes in milliseconds rather than seconds.
- Ready for: "How would you build a feature flag system?", "How do you do a percentage rollout?", "Why not `random() < 0.1`?", "Why not `userId.hashCode() % 100`?", "How do you reload config without a restart?", "Two config values must change together. How?", "Our A/B test shows 50/30/20 users as 50.2/29.4/20.4. Is that a problem?".

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, using only the JDK, on a box with 8 CPUs that other programs may share.
- `Rollouts` is deterministic (SHA-256 buckets and seeded random numbers, no threads): it printed the same output on 6 runs (md5 `dfb2cd9f`); the pasted output is a 7th.
- `ConfigSwap` uses real threads, real files in a temporary directory (deleted at the end) and real time. Its ranges come from 7 runs (6 before the build plus the one pasted). Each part of section 5A runs twice and the second round is printed.
- What I say about LaunchDarkly, Unleash, OpenFeature, Spring Cloud and Kubernetes is as I know them; none of them was run today.
- This builds on [Day 11](day-11-spring-boot-config.md) (Spring Boot's configuration at startup), [Day 34](day-34-java-memory-model-concurrency.md) (why `volatile` and safe publication work) and [Day 40](day-40-java-io-nio.md) (files and `Files.move`). Experiment analysis beyond the sample ratio check is a system design topic ([Day 56](../system-design/day-56-experimentation-ab-testing-platform.md)).
- **Things I changed after a run:**
  - My first `Rollouts` showed `hashCode`'s chi-square over 100 buckets as 1 (a fair hash averages 99), which isn't "unfair" but **too even**: consecutive ids walk through consecutive buckets. A chi-square can't show that, so I added the measurement that does (how often an enabled user's next id is also enabled) and the first enabled ids.
  - My first rule-engine sample had no user inside the 20% rollout, so the `ROLLOUT` branch never printed; I looked up the buckets of user-1 to user-79 with a throwaway program and added user-27 (bucket 184). The prerequisite reason also hid the cycle (it printed only `PREREQUISITE_FAILED loop-b`); it now carries the inner reason, so the chain ends in `PREREQUISITE_CYCLE`.
  - My first `ConfigSwap` read the two fields back to back. Two separate `synchronized` getters then showed **0** torn reads in all 6 runs (and once 214,678, in a version that wrote to a shared `volatile` between the reads), because the writer rarely got the lock in that tiny window. Real code does something between two reads, so the readers now do a fixed amount of arithmetic between them (20 and then 300 multiply steps). With that, the two getters tore in every run; the 0 was luck of timing, not safety.
  - My first polling measurement averaged only the versions the poller happened to load (6 of 20), which made polling look faster than it is. It now measures, for every version, when that version **or a newer one** was live.
- **What the runs showed:**
  - **`hashCode() % 100` hands a 10% rollout to blocks of neighbouring ids:** 81.0% of enabled users had their next id enabled too, against 10.0% with SHA-256 of `flag:user`; and without a per-flag salt, two different 10% flags went to exactly the same 99,940 users, against 9,829 (0.98%) with salts. `Math.abs("polygenelubricants".hashCode()) % 100` is −48.
  - **`random() < 0.1` on each request is not a rollout:** 18.01% of users saw the flag change between two requests.
  - **A stable bucket never takes a feature away:** ramping 10% → 20% → 50% → 100% lost 0 users at each step; re-salting on each edit took it away from 80.0% and then 50.0% of the users who had it.
  - **A sample ratio check catches a logging bug:** a 50/30/20 split assigned 500,046 / 299,583 / 200,371 users (chi-square 1.27, fine); when variant B failed to log 2% of its exposures, chi-square was 101.61 against 13.82 for p = 0.001.
  - **Two fields changed one after the other tear:** with 4 readers for 1 s, two `volatile` fields gave 569,778–10,356,931 torn reads (20 steps between the reads) and 178,841–5,519,746 (300 steps); two `synchronized` getters 175,442–278,147 and 371,590–477,748; one `AtomicReference` to an immutable record and one `synchronized` getter returning both gave 0 in every run.
  - **Rewriting a file in place is read half-written:** 81–90% of the reloads saw a partial file; writing a temporary file and renaming it with `ATOMIC_MOVE` gave 0 in every run.
  - **Events are a thousand times faster than polling:** with `WatchService`, each version was live 0.4–0.6 ms after the write on average (worst 0.8–1.2 ms); polling the modified time every second took 547.0–548.1 ms on average (worst 998.3–999.6 ms) and loaded only 6 of the 20 versions.

---

## 1. Simple explanation
> **In one line:** a feature flag is a question the code asks at run time ("should this user get the new checkout?"), answered from rules you can change without deploying; dynamic configuration is the same idea for numbers and settings.
>
> **Picture:** a light switch panel in the corridor, wired to the rooms. You can switch a room on for one guest, for every guest from Germany, or for one guest in ten, and the guest who had the light on yesterday still has it today.

| Need | Use | Watch out for |
|---|---|---|
| Ship code dark, switch it on later | a release flag, default off | flags that live forever |
| Turn a feature off in an emergency | a kill switch, checked first | the off path must be tested too |
| Give a feature to 1%, then 10%, then everyone | a percentage rollout on a stable bucket | `random()`, `hashCode`, re-salting |
| Compare two versions | an experiment with fixed weights | sample ratio mismatch |
| Change a timeout without a restart | dynamic config with a snapshot | half-applied changes, invalid values |

## 2. Key definitions
> **In one line:** the words a flag system uses.
>
> **Picture:** the labels on the switch panel.

- **Flag (toggle):** a named decision with **variants** (often `on`/`off`, or `A`/`B`/`C`) and rules choosing between them. **Release, ops (kill switch), experiment and permission flags** differ mainly in how long they live, as Martin Fowler's article on toggles describes them, as I know it.
- **Context:** what is known about the caller: user id, country, plan, app version.
- **Targeting:** rules that pick a variant from the context: a list of user ids, "country in (IN, US)", "plan = internal".
- **Percentage rollout:** a variant for a fraction of contexts, decided by a **bucket**: a number from 0 to 9,999 computed by hashing the flag's key (the **salt**) together with the user id. The same user always gets the same bucket for the same flag (**sticky**), and buckets for different flags are independent.
- **Prerequisite:** a flag that applies only if another flag returned a given variant.
- **Fallthrough:** the variant when no rule matched. **Off variant:** the variant when the flag is switched off.
- **Sample ratio mismatch (SRM):** the observed split of an experiment differs from the configured split by more than chance allows; a chi-square test with (variants − 1) degrees of freedom checks it.
- **Snapshot:** an immutable object holding a complete, validated configuration; publishing a new snapshot replaces all values at once.
- **Atomic rename:** `rename(2)` on the same filesystem replaces a file name in one step; a reader opens either the old file or the new one, never a mix.

## 3. Who gets a flag: buckets and ramps
> **In one line:** hash the flag key and the user id with a good hash, and compare the bucket with the percentage.
>
> **Picture:** every guest draws a numbered ticket for each room's light; raising the percentage only lights more tickets.

`Rollouts` takes 1,000,000 user ids `user-0` to `user-999999` (sequential, as many systems issue them). Part A compares bucketing schemes, B ramps a flag, C evaluates a small rule engine (section 4) and D runs an A/B split with a sample ratio check.

```java
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

public class Rollouts {                                                         // who gets a flag: bucketing, ramps, a small rule engine, and a sample ratio check
    static final MessageDigest SHA; static { try { SHA = MessageDigest.getInstance("SHA-256"); } catch (Exception e) { throw new RuntimeException(e); } }
    static int bucket(String salt, String user) {                               // 0..9999, stable for (salt, user)
        byte[] h = SHA.digest((salt + ":" + user).getBytes(StandardCharsets.UTF_8));
        long v = ((h[0] & 0xFFL) << 24) | ((h[1] & 0xFFL) << 16) | ((h[2] & 0xFFL) << 8) | (h[3] & 0xFFL);
        return (int) (v % 10_000);
    }
    static int naive(String user) { return Math.abs(user.hashCode()) % 100; }  // 0..99, the same for every flag
    static double chi(long[] counts) { long n = 0; for (long c : counts) n += c; double e = (double) n / counts.length, s = 0; for (long c : counts) s += (c - e) * (c - e) / e; return s; }

    record Rule(String attr, Set<String> values, String variant) {}
    record Flag(String key, boolean on, String offVariant, Map<String, String> targets, List<Rule> rules, int rolloutPct, String rolloutVariant, String fallthrough, String prereq, String prereqVariant) {}
    record Result(String variant, String reason) {}
    static Result eval(Map<String, Flag> flags, String key, Map<String, String> ctx, Set<String> seen) {
        Flag f = flags.get(key);
        if (f == null) return new Result("default", "FLAG_NOT_FOUND");
        if (!seen.add(key)) return new Result(f.offVariant, "PREREQUISITE_CYCLE");
        if (!f.on) return new Result(f.offVariant, "OFF");
        if (f.prereq != null) { Result p = eval(flags, f.prereq, ctx, seen); if (!p.variant.equals(f.prereqVariant)) return new Result(f.offVariant, "PREREQUISITE_FAILED " + f.prereq + " <- " + p.reason); }
        String t = f.targets.get(ctx.get("user")); if (t != null) return new Result(t, "TARGET_MATCH");
        for (int i = 0; i < f.rules.size(); i++) { Rule r = f.rules.get(i); if (r.values.contains(ctx.get(r.attr))) return new Result(r.variant, "RULE_MATCH " + i); }
        if (f.rolloutPct > 0 && bucket(f.key, ctx.get("user")) < f.rolloutPct * 100) return new Result(f.rolloutVariant, "ROLLOUT");
        return new Result(f.fallthrough, "FALLTHROUGH");
    }

    public static void main(String[] args) {
        int N = 1_000_000; String[] users = new String[N]; for (int i = 0; i < N; i++) users[i] = "user-" + i;

        System.out.println("A. A 10% rollout over 1,000,000 sequential user ids (user-0 ... user-999999)");
        long[] nb = new long[100], sb = new long[100]; int nIn = 0, sIn = 0, both = 0, bothSalted = 0;
        for (String u : users) {
            int a = naive(u); nb[a]++; boolean na = a < 10; if (na) nIn++;
            int b1 = bucket("flag-a", u), b2 = bucket("flag-b", u); sb[b1 / 100]++; boolean s1 = b1 < 1000, s2 = b2 < 1000; if (s1) sIn++;
            if (na) both++;                                                     // unsalted: flag b uses the same bucket, so it is on for exactly the same users
            if (s1 && s2) bothSalted++;
        }
        System.out.printf("  abs(hashCode) %% 100 < 10           %,7d users (%.3f%%); chi-square over 100 buckets %,.0f%n", nIn, 100.0 * nIn / N, chi(nb));
        System.out.printf("  SHA-256(flag:user) %% 10000 < 1000  %,7d users (%.3f%%); chi-square over 100 buckets %,.0f%n", sIn, 100.0 * sIn / N, chi(sb));
        System.out.println("  (for a fair split into 100 buckets, chi-square averages 99 with a standard deviation of 14)");
        int nNb = 0, sNb = 0;                                                   // an enabled user whose next id is enabled too
        for (int i = 0; i + 1 < N; i++) { if (naive(users[i]) < 10 && naive(users[i + 1]) < 10) nNb++; if (bucket("flag-a", users[i]) < 1000 && bucket("flag-a", users[i + 1]) < 1000) sNb++; }
        System.out.printf("  enabled users whose next id is enabled too: hashCode %,d of %,d (%.1f%%), SHA-256 %,d of %,d (%.1f%%)%n", nNb, nIn, 100.0 * nNb / nIn, sNb, sIn, 100.0 * sNb / sIn);
        StringBuilder first = new StringBuilder(); for (int i = 0; i < 100; i++) if (naive(users[i]) < 10) first.append(i).append(' ');
        System.out.println("  hashCode enables, among user-0 ... user-99: " + first.toString().trim());
        String odd = "polygenelubricants"; System.out.printf("  \"%s\".hashCode() = %,d; Math.abs of it = %,d; %% 100 = %d (a negative bucket); Math.floorMod(h, 100) = %d%n", odd, odd.hashCode(), Math.abs(odd.hashCode()), Math.abs(odd.hashCode()) % 100, Math.floorMod(odd.hashCode(), 100));
        System.out.printf("  two different 10%% flags: users who got both, unsalted %,d (%.2f%%), salted with the flag key %,d (%.2f%%)%n", both, 100.0 * both / N, bothSalted, 100.0 * bothSalted / N);
        Random rnd = new Random(62); int flips = 0; for (int i = 0; i < N; i++) if ((rnd.nextInt(100) < 10) != (rnd.nextInt(100) < 10)) flips++;
        System.out.printf("  random() < 10%% on each request: %,d users (%.2f%%) saw the flag change between two requests%n", flips, 100.0 * flips / N);

        System.out.println("B. Ramping one flag 10% -> 20% -> 50% -> 100%");
        int[] steps = {10, 20, 50, 100}; int[] bk = new int[N], bv = new int[N]; for (int i = 0; i < N; i++) bk[i] = bucket("flag-a", users[i]);
        for (int k = 1; k < steps.length; k++) {
            int lost = 0, gained = 0, lostV = 0, had = 0;
            for (int i = 0; i < N; i++) {
                boolean before = bk[i] < steps[k - 1] * 100, after = bk[i] < steps[k] * 100; if (before && !after) lost++; if (!before && after) gained++;
                boolean bV = bucket("flag-a-v" + k, users[i]) < steps[k - 1] * 100, aV = bucket("flag-a-v" + (k + 1), users[i]) < steps[k] * 100;  // salt includes the rule version
                if (bV) had++; if (bV && !aV) lostV++;
            }
            System.out.printf("  %3d%% -> %3d%%: stable bucket: %,d lost it, %,d gained it | salt changes with each edit: %,d of %,d (%.1f%%) lost it%n", steps[k - 1], steps[k], lost, gained, lostV, had, 100.0 * lostV / had);
        }

        System.out.println("C. One rule engine, evaluated for seven contexts");
        Map<String, Flag> flags = new LinkedHashMap<>();
        flags.put("new-checkout", new Flag("new-checkout", true, "old", Map.of("user-7", "new"), List.of(new Rule("plan", Set.of("internal"), "new"), new Rule("country", Set.of("DE"), "old")), 20, "new", "old", "payments-v2", "on"));
        flags.put("payments-v2", new Flag("payments-v2", true, "off", Map.of(), List.of(new Rule("country", Set.of("IN", "US", "DE"), "on")), 0, "on", "off", null, null));
        flags.put("dark-mode", new Flag("dark-mode", false, "off", Map.of("user-7", "on"), List.of(), 100, "on", "off", null, null));
        flags.put("loop-a", new Flag("loop-a", true, "off", Map.of(), List.of(), 100, "on", "off", "loop-b", "on"));
        flags.put("loop-b", new Flag("loop-b", true, "off", Map.of(), List.of(), 100, "on", "off", "loop-a", "on"));
        String[][] ctxs = {{"user-7", "BR", "free"}, {"user-7", "IN", "free"}, {"user-12", "IN", "internal"}, {"user-12", "DE", "pro"}, {"user-12", "IN", "pro"}, {"user-27", "IN", "pro"}, {"user-31", "FR", "pro"}};
        for (String[] c : ctxs) {
            Map<String, String> ctx = Map.of("user", c[0], "country", c[1], "plan", c[2]); StringBuilder line = new StringBuilder(String.format("  %-8s %s %-8s", c[0], c[1], c[2]));
            for (String k : List.of("new-checkout", "dark-mode")) { Result r = eval(flags, k, ctx, new HashSet<>()); line.append(String.format(" | %s=%s (%s)", k, r.variant, r.reason)); }
            System.out.println(line);
        }
        System.out.printf("  bucket(new-checkout, user-12) = %d, bucket(new-checkout, user-27) = %d; the 20%% rollout takes buckets below 2000%n", bucket("new-checkout", "user-12"), bucket("new-checkout", "user-27"));
        Result loop = eval(flags, "loop-a", Map.of("user", "user-1"), new HashSet<>()); System.out.println("  loop-a needs loop-b, which needs loop-a: " + loop.variant + " (" + loop.reason + ")");
        Result missing = eval(flags, "no-such-flag", Map.of("user", "user-1"), new HashSet<>()); System.out.println("  a flag that doesn't exist: " + missing.variant + " (" + missing.reason + "); the caller's own default should win");

        System.out.println("D. An A/B test split 50/30/20, and a sample ratio check");
        long[] seen = new long[3], logged = new long[3]; Random crash = new Random(620);
        for (String u : users) { int b = bucket("exp-pricing", u), v = b < 5000 ? 0 : b < 8000 ? 1 : 2; seen[v]++; if (!(v == 1 && crash.nextInt(100) < 2)) logged[v]++; }  // variant B fails to log 2% of exposures
        double crit = 2 * Math.log(1000);                                       // chi-square with 2 degrees of freedom: P(X > x) = e^(-x/2), so p = 0.001 at x = 2 ln 1000
        for (long[] cnt : new long[][]{seen, logged}) {
            long n = cnt[0] + cnt[1] + cnt[2]; double[] w = {0.5, 0.3, 0.2}; double s = 0; for (int i = 0; i < 3; i++) { double e = n * w[i]; s += (cnt[i] - e) * (cnt[i] - e) / e; }
            System.out.printf("  %-28s A %,d  B %,d  C %,d  chi-square %.2f against %.2f (p = 0.001): %s%n", cnt == seen ? "assigned" : "logged (B loses 2% of logs)", cnt[0], cnt[1], cnt[2], s, crit, s > crit ? "MISMATCH, don't trust the results" : "ok");
        }
    }
}
```

Real output (JDK 21):

```text
A. A 10% rollout over 1,000,000 sequential user ids (user-0 ... user-999999)
  abs(hashCode) % 100 < 10            99,940 users (9.994%); chi-square over 100 buckets 1
  SHA-256(flag:user) % 10000 < 1000   99,916 users (9.992%); chi-square over 100 buckets 95
  (for a fair split into 100 buckets, chi-square averages 99 with a standard deviation of 14)
  enabled users whose next id is enabled too: hashCode 80,959 of 99,940 (81.0%), SHA-256 10,036 of 99,916 (10.0%)
  hashCode enables, among user-0 ... user-99: 90 91 92 93
  "polygenelubricants".hashCode() = -2,147,483,648; Math.abs of it = -2,147,483,648; % 100 = -48 (a negative bucket); Math.floorMod(h, 100) = 52
  two different 10% flags: users who got both, unsalted 99,940 (9.99%), salted with the flag key 9,829 (0.98%)
  random() < 10% on each request: 180,129 users (18.01%) saw the flag change between two requests
B. Ramping one flag 10% -> 20% -> 50% -> 100%
   10% ->  20%: stable bucket: 0 lost it, 100,510 gained it | salt changes with each edit: 79,423 of 99,327 (80.0%) lost it
   20% ->  50%: stable bucket: 0 lost it, 300,730 gained it | salt changes with each edit: 99,800 of 199,503 (50.0%) lost it
   50% -> 100%: stable bucket: 0 lost it, 498,844 gained it | salt changes with each edit: 0 of 499,755 (0.0%) lost it
C. One rule engine, evaluated for seven contexts
  user-7   BR free     | new-checkout=old (PREREQUISITE_FAILED payments-v2 <- FALLTHROUGH) | dark-mode=off (OFF)
  user-7   IN free     | new-checkout=new (TARGET_MATCH) | dark-mode=off (OFF)
  user-12  IN internal | new-checkout=new (RULE_MATCH 0) | dark-mode=off (OFF)
  user-12  DE pro      | new-checkout=old (RULE_MATCH 1) | dark-mode=off (OFF)
  user-12  IN pro      | new-checkout=old (FALLTHROUGH) | dark-mode=off (OFF)
  user-27  IN pro      | new-checkout=new (ROLLOUT) | dark-mode=off (OFF)
  user-31  FR pro      | new-checkout=old (PREREQUISITE_FAILED payments-v2 <- FALLTHROUGH) | dark-mode=off (OFF)
  bucket(new-checkout, user-12) = 7412, bucket(new-checkout, user-27) = 184; the 20% rollout takes buckets below 2000
  loop-a needs loop-b, which needs loop-a: off (PREREQUISITE_FAILED loop-b <- PREREQUISITE_FAILED loop-a <- PREREQUISITE_CYCLE)
  a flag that doesn't exist: default (FLAG_NOT_FOUND); the caller's own default should win
D. An A/B test split 50/30/20, and a sample ratio check
  assigned                     A 500,046  B 299,583  C 200,371  chi-square 1.27 against 13.82 (p = 0.001): ok
  logged (B loses 2% of logs)  A 500,046  B 293,614  C 200,371  chi-square 101.61 against 13.82 (p = 0.001): MISMATCH, don't trust the results
```

**What it shows:**
- **Both schemes hit 10% overall** (9.994% and 9.992%), so the share alone proves nothing. `String.hashCode` of `"user-N"` changes by 1 when the last digit does, so consecutive ids fall in consecutive buckets: the chi-square of 1 is far below the 99 a fair hash gives on average, which means **too regular**, and 81.0% of enabled users have an enabled neighbour. Among `user-0` to `user-99`, it enabled 90, 91, 92 and 93. If ids are issued in signup order, a `hashCode` rollout goes to signup cohorts: a biased experiment.
- **`Math.abs` doesn't make a hash non-negative:** `Integer.MIN_VALUE` has no positive counterpart, so `Math.abs` returns it unchanged and the bucket is −48. `Math.floorMod(h, 100)` returns 52.
- **Without a salt, every 10% flag goes to the same 10% of users:** 99,940 users got both flags. Those users test every new feature at once, and a bug in one experiment shows up in all of them. With the flag key as salt, the overlap is 0.98%, the 1% that independence predicts.
- **`random()` per request flips 18.01% of users** between two requests (the arithmetic is 2 × 0.1 × 0.9 = 18%): the button appears and disappears.
- **Ramps:** with a stable bucket, a user enabled at 10% has a bucket below 1,000, which is also below 2,000, so nobody loses it: 0 at every step. A system that mixes the rule's version into the salt re-draws everyone on every edit: 80.0% of the users who had it at 10% lost it at 20% (only 20% of them land below the new line).
- **SHA-256 is plenty fast for this:** the whole program computes about 12 million SHA-256 buckets and took 1.5–1.9 s per run, JVM start included (3 runs timed from the shell, not inside the program), so well under a microsecond per bucket. As I know them, LaunchDarkly uses SHA-1 of the flag key, a salt and the user key, and Unleash uses MurmurHash3 normalised to 1–100; any well-mixed hash works, `hashCode` doesn't.

## 4. Rules, prerequisites and experiments
> **In one line:** evaluate in a fixed order, return a reason, stop cycles, and check the split before trusting an experiment.
>
> **Picture:** the switch panel's wiring diagram, and a meter that tells you when a wire is loose.

The engine in `Rollouts` part C checks, in this order:
1. **Unknown flag:** `FLAG_NOT_FOUND`; the caller's own default should be used.
2. **Off:** the off variant (`OFF`), even for targeted users: `dark-mode` is off, so `user-7`'s target doesn't apply. A kill switch must win over everything.
3. **Prerequisite:** `new-checkout` requires `payments-v2 = on`, which is on only in IN, US and DE. For `user-7` in BR, the prerequisite fails **before** targeting, so even a targeted user gets `old`; in IN the same user gets `new` (`TARGET_MATCH`). Whether targets should beat prerequisites is a design choice; as I know it, LaunchDarkly also checks prerequisites first.
4. **Targets, then rules in order:** `user-12` with plan `internal` matches rule 0 (`new`); in DE, rule 1 (`old`).
5. **Rollout:** `user-27`'s bucket for `new-checkout` is 184, below 2,000: `ROLLOUT` → `new`. `user-12`'s is 7,412: `FALLTHROUGH` → `old`.
6. **Cycles:** `loop-a` needs `loop-b`, which needs `loop-a`. The `seen` set stops the recursion, and the reason shows the chain: `PREREQUISITE_FAILED loop-b <- PREREQUISITE_FAILED loop-a <- PREREQUISITE_CYCLE`. Better still, reject the cycle when the flag is saved.

**Part D, the sample ratio check:** with weights 50/30/20, the assigned counts were within chance (chi-square 1.27; for 2 degrees of freedom, p = 0.001 at 2 ln 1000 = 13.82). Losing 2% of B's exposure logs moved B from 299,583 to 293,614, a change of 2.0%, and chi-square to 101.61. A mismatch like that means the groups are no longer comparable (here, B's missing users are exactly the ones whose page crashed), so the experiment's results shouldn't be read until the cause is found.

## 5. Changing configuration while the service runs (timed)
> **In one line:** publish one immutable snapshot through one reference, write files with a rename, and listen for changes instead of polling.
>
> **Picture:** replacing the whole switch panel in one move, instead of rewiring it switch by switch while the guests are flipping switches.

`ConfigSwap` part A has a writer flip a rate limit between (100 per second, burst 1,000) and (200, 2,000) as fast as it can, while 4 readers read both values and check that the burst is 10 times the rate. Part B rewrites a 2,002-line properties file in a loop while a reader reloads it; a reload is good if it has 2,002 lines and its first and last lines carry the same version. Part C makes 20 updates 300 ms apart and measures how soon each one is live.

```java
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public class ConfigSwap {                                                       // timed: swapping a live config without readers seeing half of it
    record Limits(int perSecond, int burst) {}                                  // invariant: burst == 10 x perSecond
    static volatile int vPer = 100, vBurst = 1000;                              // variant 1: two volatile fields
    static int sPer = 100, sBurst = 1000;                                       // variants 2 and 4: guarded by ConfigSwap.class
    static synchronized void sSet(int p, int b) { sPer = p; sBurst = b; }
    static synchronized int sGetPer() { return sPer; }
    static synchronized int sGetBurst() { return sBurst; }
    static synchronized Limits sGetBoth() { return new Limits(sPer, sBurst); }
    static final AtomicReference<Limits> ref = new AtomicReference<>(new Limits(100, 1000));   // variant 3: one reference to an immutable value

    static final LongAdder sink = new LongAdder();                            // keeps the work from being optimised away
    static int gap;
    static long work(int p) { long x = p; for (int i = 0; i < gap; i++) x = x * 31 + i; return x; }   // a little work between the two reads, as real code has
    static long[] torn(int mode, long millis) throws Exception {
        AtomicBoolean stop = new AtomicBoolean(); LongAdder reads = new LongAdder(), bad = new LongAdder();
        Thread w = new Thread(() -> { int k = 0; while (!stop.get()) { int p = (k++ & 1) == 0 ? 200 : 100;
            switch (mode) { case 1 -> { vPer = p; vBurst = p * 10; } case 2, 4 -> sSet(p, p * 10); default -> ref.set(new Limits(p, p * 10)); } } });
        List<Thread> rs = new ArrayList<>();
        for (int i = 0; i < 4; i++) rs.add(new Thread(() -> { long n = 0, b = 0, acc = 0; while (!stop.get()) { int p, q;
                switch (mode) { case 1 -> { p = vPer; acc += work(p); q = vBurst; } case 2 -> { p = sGetPer(); acc += work(p); q = sGetBurst(); }
                    case 4 -> { Limits l = sGetBoth(); p = l.perSecond(); acc += work(p); q = l.burst(); } default -> { Limits l = ref.get(); p = l.perSecond(); acc += work(p); q = l.burst(); } }
                n++; if (q != p * 10) b++; } reads.add(n); bad.add(b); sink.add(acc); }));
        w.start(); rs.forEach(Thread::start); Thread.sleep(millis); stop.set(true); w.join(); for (Thread t : rs) t.join();
        return new long[]{reads.sum(), bad.sum()};
    }

    static String body(int version) { StringBuilder b = new StringBuilder("begin=" + version + "\n"); for (int i = 0; i < 2000; i++) b.append("key.").append(i).append('=').append(version).append('\n'); return b.append("end=").append(version).append('\n').toString(); }
    static boolean whole(String s) {                                            // 2,002 lines, and the first and last carry the same version
        String[] l = s.split("\n"); if (l.length != 2002 || !l[0].startsWith("begin=") || !l[2001].startsWith("end=")) return false;
        return l[0].substring(6).equals(l[2001].substring(4));
    }
    static long[] files(Path dir, boolean atomic, long millis) throws Exception {
        Path f = dir.resolve(atomic ? "atomic.properties" : "inplace.properties"); Files.writeString(f, body(0));
        AtomicBoolean stop = new AtomicBoolean(); long[] out = new long[3];
        Thread w = new Thread(() -> { try { for (int v = 1; !stop.get(); v++) {
            if (atomic) { Path tmp = dir.resolve("atomic.tmp"); Files.writeString(tmp, body(v)); Files.move(tmp, f, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            else Files.writeString(f, body(v));                                // truncates, then writes
            out[2]++; } } catch (IOException e) { throw new RuntimeException(e); } });
        w.start(); long end = System.nanoTime() + millis * 1_000_000;
        while (System.nanoTime() < end) { try { String s = Files.readString(f); out[0]++; if (!whole(s)) out[1]++; } catch (NoSuchFileException e) { out[0]++; out[1]++; } }
        stop.set(true); w.join(); return out;
    }

    static int seenCount; static final AtomicInteger loads = new AtomicInteger();
    static double[] latency(Path dir, boolean watch, int updates, long gapMs) throws Exception {
        Path f = dir.resolve(watch ? "watched.properties" : "polled.properties"); Files.writeString(f, "v=0\n"); loads.set(0);
        AtomicInteger seen = new AtomicInteger(); long[] writtenAt = new long[updates + 1], seenAt = new long[updates + 1]; AtomicBoolean stop = new AtomicBoolean();
        Thread r;
        if (watch) {
            WatchService ws = FileSystems.getDefault().newWatchService(); dir.register(ws, StandardWatchEventKinds.ENTRY_CREATE, StandardWatchEventKinds.ENTRY_MODIFY);
            r = new Thread(() -> { try { while (!stop.get()) { WatchKey k = ws.poll(50, TimeUnit.MILLISECONDS); if (k == null) continue;
                for (WatchEvent<?> e : k.pollEvents()) if (f.getFileName().equals(e.context())) reload(f, seen, seenAt);
                k.reset(); } ws.close(); } catch (Exception e) { throw new RuntimeException(e); } });
        } else {
            r = new Thread(() -> { try { FileTime last = Files.getLastModifiedTime(f); while (!stop.get()) { Thread.sleep(1000);
                FileTime t = Files.getLastModifiedTime(f); if (!t.equals(last)) { last = t; reload(f, seen, seenAt); } } } catch (Exception e) { throw new RuntimeException(e); } });
        }
        r.start(); Thread.sleep(200);
        for (int v = 1; v <= updates; v++) { Path tmp = dir.resolve("next.tmp"); Files.writeString(tmp, "v=" + v + "\n"); writtenAt[v] = System.nanoTime();
            Files.move(tmp, f, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); Thread.sleep(gapMs); }
        Thread.sleep(1200); stop.set(true); r.join();
        double sum = 0, max = 0; int got = 0; for (int v = 1; v <= updates; v++) if (seenAt[v] > 0) { double ms = (seenAt[v] - writtenAt[v]) / 1e6; sum += ms; max = Math.max(max, ms); got++; }
        seenCount = loads.get(); return new double[]{got, sum / got, max};
    }
    static void reload(Path f, AtomicInteger seen, long[] seenAt) throws IOException {
        String s = Files.readString(f).trim(); if (!s.startsWith("v=")) return; int v = Integer.parseInt(s.substring(2)); if (v != seen.get()) loads.incrementAndGet();
        long now = System.nanoTime(); for (int u = 1; u <= v && u < seenAt.length; u++) if (seenAt[u] == 0) seenAt[u] = now; seen.set(v);   // version u is now "this or newer"
    }

    public static void main(String[] args) throws Exception {
        System.out.println("A. A writer flips the limits between (100, 1,000) and (200, 2,000); 4 readers check burst == 10 x perSecond for 1 s");
        String[] names = {"", "two volatile fields", "two synchronized getters", "AtomicReference<record>", "one synchronized getter"};
        for (int g : new int[]{20, 300}) { gap = g; System.out.println("  with " + g + " multiply steps between the two reads:");
            for (int round = 0; round < 2; round++) for (int m = 1; m <= 4; m++) { long[] r = torn(m, 1000); if (round == 1) System.out.printf("    %-26s %,13d reads, %,11d saw half a change%n", names[m], r[0], r[1]); } }

        Path dir = Files.createTempDirectory("b62-config");
        try {
            System.out.println("B. A 2,002-line config file rewritten in a loop while a reader reloads it, for 2 s each");
            for (boolean atomic : new boolean[]{false, true}) { long[] r = files(dir, atomic, 2000);
                System.out.printf("  %-40s %,6d writes, %,6d reloads, %,6d reloads saw a partial or mixed file%n", atomic ? "write a temp file, then ATOMIC_MOVE" : "rewrite in place (Files.writeString)", r[2], r[0], r[1]); }
            System.out.println("C. 20 updates 300 ms apart (each an atomic rename): time from the write to the reload");
            for (boolean watch : new boolean[]{true, false}) { double[] r = latency(dir, watch, 20, 300);
                System.out.printf("  %-34s loaded %2d of 20 versions; this version or a newer one was live after %,.1f ms on average, %,.1f ms at worst%n", watch ? "WatchService (events)" : "poll the modified time every 1 s", seenCount, r[1], r[2]); }
        } finally { try (var s = Files.list(dir)) { for (Path p : s.toList()) Files.delete(p); } Files.delete(dir); }
    }
}
```

Real output (JDK 21):

```text
A. A writer flips the limits between (100, 1,000) and (200, 2,000); 4 readers check burst == 10 x perSecond for 1 s
  with 20 multiply steps between the two reads:
    two volatile fields           52,986,233 reads,   7,110,985 saw half a change
    two synchronized getters       2,118,788 reads,     260,051 saw half a change
    AtomicReference<record>       42,067,294 reads,           0 saw half a change
    one synchronized getter        3,532,881 reads,           0 saw half a change
  with 300 multiply steps between the two reads:
    two volatile fields           10,657,892 reads,   5,225,332 saw half a change
    two synchronized getters       1,396,548 reads,     371,590 saw half a change
    AtomicReference<record>        9,414,764 reads,           0 saw half a change
    one synchronized getter        2,126,187 reads,           0 saw half a change
B. A 2,002-line config file rewritten in a loop while a reader reloads it, for 2 s each
  rewrite in place (Files.writeString)     19,647 writes, 139,500 reloads, 112,435 reloads saw a partial or mixed file
  write a temp file, then ATOMIC_MOVE      16,727 writes, 36,437 reloads,      0 reloads saw a partial or mixed file
C. 20 updates 300 ms apart (each an atomic rename): time from the write to the reload
  WatchService (events)              loaded 20 of 20 versions; this version or a newer one was live after 0.5 ms on average, 1.0 ms at worst
  poll the modified time every 1 s   loaded  6 of 20 versions; this version or a newer one was live after 547.2 ms on average, 998.6 ms at worst
```

What 7 runs showed:
- **Two `volatile` fields:** 569,778–10,356,931 torn reads with 20 steps between the two reads, 178,841–5,519,746 with 300. `volatile` makes each write visible; it doesn't make two writes one.
- **Two `synchronized` getters:** 175,442–278,147 and 371,590–477,748 torn. Each getter is safe; the pair isn't, because the writer can run between them. In my first version, with nothing between the reads, this showed 0 in all 6 runs, which is exactly why this bug passes tests.
- **One reference to an immutable record:** 0 in every run, and the cheapest correct option (32,045,950–49,033,461 reads at 20 steps, against 3,338,683–5,330,227 for one `synchronized` getter that returns both). Readers take the snapshot once per request and use only it.
- **In-place rewrite:** `Files.writeString` truncates the file and then writes it, so a reader in between sees an empty, short or (with buffering) mixed file: 81–90% of the reloads in 2 s were partial. **Write a temp file in the same directory, then `Files.move(tmp, target, ATOMIC_MOVE)`:** 0 in every run. As I know it, Kubernetes updates a mounted ConfigMap the same way, by switching a symlink to a new directory in one step (and a `subPath` mount never sees updates).
- **`WatchService`:** every version was live 0.4–0.6 ms after the write on average, worst 0.8–1.2 ms; on Linux the JDK uses inotify, as I know it (on some other systems it falls back to polling). **Polling the modified time every second:** 547.0–548.1 ms on average, worst 998.3–999.6 ms, as expected for a 1 s poll (about half the interval on average), and it skipped 14 of the 20 versions, which matters only if every version must be seen. Polling is still a good fallback: events can be lost or overflow, and remote stores (a config service, a database row) don't send them.

## 6. Flags and configuration in production
> **In one line:** flags are code paths with an expiry date; config changes are deployments without a build.
>
> **Picture:** the switch panel gets an inspector, a logbook and a date by which each temporary switch is removed.

- **Evaluate locally:** SDKs (LaunchDarkly, Unleash, as I know them) keep the rules in memory and evaluate in-process, streaming updates; a flag check must cost microseconds and must work when the flag service is down (last known rules, then code defaults).
- **Defaults in code:** every `isEnabled("x", ctx, default)` names a safe default; `FLAG_NOT_FOUND` uses it.
- **Log the reason and the variant** with each decision, at least for experiments (the exposure event); experiment analysis needs exposures, not assignments.
- **One evaluation per request:** evaluate once at the edge and pass the result down, so one request doesn't see two variants.
- **Validate before applying** (types, ranges, related values) and keep the last good config if validation fails; a bad push should change nothing.
- **Audit and roll back:** who changed which flag when, and a one-click revert; a config change caused many large outages, as I know the public post-mortems.
- **Clean up:** a release flag that has served 100% for weeks is dead code with a risk (someone flips it); give flags owners and expiry dates.
- **Standard APIs:** OpenFeature is a vendor-neutral flag API (a CNCF project, as I know it); Spring Cloud Config with `@RefreshScope` re-creates beans when config changes, and `@ConfigurationProperties` rebinding is the snapshot pattern, as I know them.

## 7. Java built-ins used today, explained
> **In one line:** every JDK class and method in today's programs.
>
> **Picture:** the labels on the panel's switches.

- `MessageDigest.getInstance("SHA-256")`, `digest(bytes)`: a 32-byte hash; the first 4 bytes, read as an unsigned number, give the bucket. A `MessageDigest` is not thread-safe; `Rollouts` is single-threaded.
- `String.getBytes(StandardCharsets.UTF_8)`: bytes to hash, the same on every JVM.
- `String.hashCode()`: `s[0]·31^(n−1) + … + s[n−1]`, documented in its Javadoc; fine for hash tables, wrong for buckets.
- `Math.abs(int)`: returns `Integer.MIN_VALUE` for `Integer.MIN_VALUE`. `Math.floorMod(a, b)`: a result with the sign of b, so never negative for b > 0.
- `record`: an immutable carrier (`Rule`, `Flag`, `Result`, `Limits`) with final fields, which is what makes the snapshot safe to share after publication.
- `AtomicReference.get/set`: a volatile reference, so a reader sees a fully built record ([Day 34](day-34-java-memory-model-concurrency.md)).
- `LongAdder`: a counter with low contention, for the reads.
- `Files.writeString`, `Files.readString`: whole-file write (truncating) and read. `Files.move(..., ATOMIC_MOVE, REPLACE_EXISTING)`: rename in one step, or throw if the filesystem can't.
- `Files.createTempDirectory`, `Files.list`, `Files.delete`: the scratch directory, cleaned up in `finally`.
- `WatchService`, `Path.register(ws, ENTRY_CREATE, ENTRY_MODIFY)`, `poll(timeout)`, `pollEvents()`, `reset()`: directory events; a rename into the directory arrives as `ENTRY_CREATE`. Forgetting `reset()` stops further events for that key.
- `Files.getLastModifiedTime`, `FileTime`: the poller's check.

## 8. Common mistakes
> **In one line:** the flag and config bugs that reach production.
>
> **Picture:** the switch panel's "known issues" sheet.

- `random() < p` on each request.
- `hashCode() % 100`, unsalted, or with `Math.abs`.
- The same salt for every flag, so the same users get every experiment.
- Re-salting (or re-hashing with a version) when a percentage changes.
- A kill switch evaluated after targets, so targeted users can't be switched off.
- Prerequisite cycles saved without a check.
- Trusting experiment results without a sample ratio check.
- Two related settings in two fields, or read with two calls.
- Rewriting a config file in place; editing it with a tool that writes in place.
- Applying config before validating it; no last-known-good.
- Flags that are never removed.

## 9. Every-corner checklist
> **In one line:** what to test before trusting a flag system.
>
> **Picture:** the inspector's list for the panel.

- 0% and 100% rollouts; a bucket exactly at the line (bucket 1,999 at 20% is in, 2,000 is out).
- A user id that is empty, missing or very long; a hash that is `Integer.MIN_VALUE`.
- Ramping up and down: who loses it when the percentage drops (only those above the new line).
- A flag that is off but has targets; a prerequisite that is missing, off, or in a cycle.
- A flag the server doesn't know (an old client, a typo).
- Weights that don't add to 100; one variant with weight 0.
- A config with a missing key, a wrong type, a value out of range, two values that conflict.
- A config file that is empty, half-written or deleted; a burst of changes; a change while the watcher is down.

## 10. Interview questions with answers
> **In one line:** short, honest answers.
>
> **Picture:** explaining the panel to a new electrician.

1. **How do you do a percentage rollout?** Bucket = hash(flag key + user id) mod 10,000 with a well-mixed hash; enabled if bucket < percent × 100. Sticky, independent across flags, and monotonic when the percentage grows.
2. **Why not `random()`?** It's not sticky: 18% of users flipped between two requests.
3. **Why not `userId.hashCode() % 100`?** It's not salted (every flag gets the same users), it clusters neighbours (81% here), and `Math.abs` can leave it negative.
4. **How do you evaluate a flag?** Off → prerequisites → targets → rules in order → rollout → fallthrough, returning the variant and the reason.
5. **What is a sample ratio mismatch?** The observed split differs from the configured one beyond chance; check with chi-square. It means assignment or logging is broken, so the results can't be trusted.
6. **How do you change two settings together?** Put them in one immutable object and replace the reference; readers take the reference once.
7. **How do you reload a config file safely?** Write a temp file in the same directory and rename it atomically; watch the directory (events) with a periodic check as a backup; validate, then swap the snapshot; keep the last good one.
8. **Where should flag rules be evaluated?** In the service's process, from rules streamed from the flag service, with code defaults when nothing has arrived.

## 11. Scenario-based questions
> **In one line:** what you would do.
>
> **Picture:** calls to the electrician at night.

- **Users report the new button "comes and goes".** Look for per-request randomness, a bucket on a value that changes (session id, request id), or two services evaluating with different rules or salts.
- **A 5% rollout went to almost all of one region.** The bucket was computed on an id that encodes the region or the signup order (`hashCode`, or the id's last digits); switch to a salted cryptographic hash.
- **After raising a rollout from 10% to 20%, support gets complaints that the feature disappeared.** The system re-drew buckets (a version in the salt, or a new hash); keep the bucket stable.
- **An experiment shows variant B winning by 3%, with a 50/50 split that came out 50.6/49.4 over a million users.** Run the SRM check (that split gives a chi-square of 144, far above 10.83 for p = 0.001 with 1 degree of freedom, by my arithmetic); find the cause (crashes, redirects, bots, caching) before reading the result.
- **A config push made every instance fail health checks.** Validation was missing or ran after applying; roll back to last-known-good, then add validation and a staged rollout of config (one canary instance first).
- **Two pods disagree on a limit for up to a minute after a change.** Pollers on different schedules; use push (watch or stream) and log the config version with each decision.

## 12. Practice tasks and quick revision
> **In one line:** the practice set has 12 Java problems on buckets, rules, experiments and safe config changes; the revision list is six lines.
>
> **Picture:** a cue card to read on the way to the interview.

Practice: [day-62-practice-problems.md](day-62-practice-problems.md).

Quick revision:
- Bucket = good hash of (flag key, user) mod 10,000; compare with the percentage.
- Never `random()`, never `hashCode`, never re-salt on a ramp.
- Off first, then prerequisites, targets, rules, rollout, fallthrough; return a reason; reject cycles.
- Check the sample ratio before reading an experiment.
- One immutable snapshot through one reference; validate first; keep the last good one.
- Write temp + atomic rename; watch for events, poll as a backup.
