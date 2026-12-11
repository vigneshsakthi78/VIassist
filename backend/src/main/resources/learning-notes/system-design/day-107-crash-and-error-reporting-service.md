# System Design Day 107: A Crash and Error Reporting Service, like Sentry, Firebase Crashlytics or Bugsnag (take in **billions of crash reports a day** from apps and websites, turn them into a short list of **issues** a developer can act on, and keep the counts, the alerts and the "fixed in release X" status right even when one bad release sends 300 times the usual traffic)

**Goal:**
- Design the system end to end: **SDKs** that capture a crash and send it (with retries), an **ingest edge** that authenticates, applies **quotas, rate limits and sampling** and drops duplicates, a **processing pipeline** that **symbolicates** native frames and minified code, **normalises** the stack trace and computes a **fingerprint**, an **issue store** that groups events by fingerprint, an **event store** for search, and **alerting** for new issues, regressions and spikes.
- Understand **grouping**, the heart of the product: which parts of a stack trace go into the fingerprint (the app's own frames, function names) and which must stay out (line numbers, messages with ids, framework frames, raw addresses, recursion depth). In the simulation each wrong choice either split 60 real bugs into up to **106,999 issues** or merged different bugs into one.
- Understand the counting: with sampling, every stored event carries a **weight** (1 / sampling rate) so counts stay right; resolving an issue **"in the next release"** must ignore crashes from devices still on old versions.
- Know the numbers: 2 billion events a day is 23,000 a second (69,000 at peak), 6 TB a day of compressed ingress, about 216 TB for 90 days in a columnar store, and what normalising, hashing, symbol lookups and deduplication cost in Java.
- Ready for: "Design Sentry / Crashlytics", "How do you group errors?", "How do you handle a customer whose app suddenly sends 100 times more errors?", "How does symbolication work?", "How do you know a bug came back?", "Why do I have 10,000 issues for one bug?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK. The box has 8 CPUs and may be shared with other programs.
- No real crash-reporting service, SDK or app was involved:
  - The sizes and rates in the estimates are my assumptions.
  - The app, its functions, its bugs, the devices, the releases and every crash in the simulation are generated from seeds.
  - What I say about named systems (Sentry's SDKs, its Relay ingest proxy, grouping by in-app frames, fingerprint rules and stack-trace rules, "resolve in next release", regressions, spike protection and dynamic sampling, Snuba on ClickHouse; Firebase Crashlytics' grouping and velocity alerts; Bugsnag's grouping; Android's ProGuard/R8 mapping files, Apple's dSYM files and JavaScript source maps) is as I know it from their public documentation and talks. I didn't run any of them here; check current documentation before quoting details.
- `CrashEstimates` and `CrashSim` print the same output every run: the same md5 on 6 runs (`858b9a07` and `ca0aa5d2`), and the pasted outputs are a 7th run.
- `CrashBench` times the pipeline's pieces (best of 5 or 7 rounds inside each run). Its numbers are ranges over 7 runs (6 before the build plus the one pasted).
- **The simulation (`CrashSim`), with its checks:** one app with 400 functions and a native library of 5,000 symbols, 50,000 devices, 7 days, and releases r0–r3 shipped on days 0, 2, 4 and 6 (each device upgrades after a random delay, 1 day on average). It has **60 bugs**: 6 native crashes, 4 pairs of bugs sharing an exception type and top app frame, 3 with a recursive frame whose depth varies, 13 fixed in a later release, 2 of which come back in r3. Each crash is sent once, and 3% are sent again by the client's retry. Two worlds:
  1. **Steady:** a normal week.
  2. **Spike:** the same, but one bug crashes **300 times** as often for two hours on day 3.
  - The pipeline does what the design below says: drop events whose id it has seen, sample to a target of 60 events a minute with a hard cap of 100 (weights 1 / rate), symbolicate native frames, normalise, fingerprint with SHA-1, group into issues, resolve issues whose bug was fixed when that release ships, reopen on a crash **from the fixed release or later**, and alert on new issues, regressions and spikes.
  - **The checks:** each bug ends up in exactly one issue (no **splits**) and each issue holds one bug (no **merges**); no duplicate is stored; every bug with 1,000+ crashes has an estimated count within 10% of the truth; no issue is reopened by a crash from an old release; both regressions are detected; exactly one spike alert, on the right bug, in the spike world only.
  - **An independent check:** `xcheck.py` reads every arrival from a dump mode of the same program and **re-runs the whole pipeline in Python** (its own deduplication, sampling, symbol lookup with `bisect`, normalisation and `hashlib` fingerprints) and compares every counter, every issue with its fingerprint and counts, every estimated count as an exact double, and every alert with its minute (section 9).
  - **10 planted bugs** must each fail at least one check.
- **What I changed after a run:** in the first run the exception messages were not tied to the exception type (a `NullPointerException` said `For input string: "77064px"`) and the class names were one letter plus a role (`CService`); messages now follow the type and classes have readable names. Separately, I removed a second, identical run of the spike world that only fed one printed number. The checks and the planted bugs' verdicts were the same before and after.

**What you'll be able to do after this:**
- Design an error-tracking service and explain exactly what goes into a fingerprint and why.
- Explain why one bug became 10,000 issues (or ten bugs became one) and fix the grouping.
- Size ingest, storage and symbolication, and keep one customer's bad release from hurting everyone else.

---

## 1. The problem
An app with 50 million users crashes somewhere every second. Each crash report is a stack trace plus context: the device, the OS, the app version, the user's last actions. A developer can't read 100,000 reports a day; they need **"these 60 problems, sorted by how many users they hurt, with a new one flagged the minute it appears"**. The service must turn a flood of slightly different reports into one entry per real bug, count it right, and notice when a bug that was fixed comes back.

> **Picture:** a hospital triage desk receiving thousands of patient notes, each written differently. The desk must recognise that "pain in left arm, 3 pm" and "left arm pain, 4:10 pm" are the same condition, but "pain in left arm after a fall" is a different one, and ring a bell when a condition everyone thought was gone shows up again.

**How it works in one paragraph:** an **SDK** inside the app catches the unhandled exception (or a native signal), writes the report to disk, and sends it on the next launch or right away, with a unique **event id**. The **ingest edge** checks the project's key, applies the customer's quota and rate limits, may **sample**, and puts the event on a queue. **Processing** turns machine addresses and obfuscated names back into function names (**symbolication** with dSYMs, ProGuard/R8 mapping files or source maps), keeps the frames that belong to the app, strips what changes between crashes of the same bug, and hashes the rest into a **fingerprint**. Events with the same fingerprint form an **issue**. Counters per issue per hour drive the issue list and alerts; full events go to a searchable store.

## 2. Key definitions
| Term | Meaning |
|---|---|
| **Event** | One crash or error report: exception type, message, stack trace, context, an id |
| **Issue (group)** | All events with the same fingerprint; what developers triage, assign and resolve |
| **Fingerprint** | A hash of the normalised parts of an event that identify the bug |
| **Frame** | One line of a stack trace: function, file, line (or an address for native code) |
| **In-app frame** | A frame from the app's own code (by package or module), as opposed to the framework or libraries |
| **Symbolication** | Turning addresses (native) or obfuscated names (R8, minified JavaScript) into real function names using debug files uploaded at build time |
| **Split** | One bug spread over several issues (noise, duplicate work, wrong counts) |
| **Merge** | Several bugs in one issue (one gets hidden behind the other; resolving one "resolves" both) |
| **Regression** | A resolved issue receiving events from the release it was fixed in, or a later one |
| **Sampling weight** | 1 / the probability an event was kept; summed, it estimates the true count |
| **Spike protection** | Limiting how much of a quota one burst may use, so a bad release doesn't drop everything else |

## 3. Step 1: requirements
**Functional:**
- Accept events from SDKs (mobile, web, backend) over HTTPS; accept debug-file uploads (dSYM, mapping files, source maps) from build pipelines.
- Group events into issues; show issues by count, users affected, first and last seen, releases.
- Resolve, ignore, assign and merge issues; "resolve in next release"; detect regressions.
- Alert on a new issue, a regression, a spike, or a rule ("more than 100 users in an hour"); send to email, Slack, PagerDuty.
- Search events by tag (release, device, OS, user); show a single event in full.

**Non-functional:**
- **Ingest never blocks the app:** SDKs send in the background, store and retry; the edge answers fast and sheds load with clear "rate limited" responses.
- **Isolation between customers:** one project's spike must not delay or drop another's events.
- **Grouping is stable:** the same bug keeps the same issue across releases and SDK versions (a grouping change re-creates every issue, which customers hate).
- **Counts are honest:** sampled or rate-limited data is reported as such, with estimates from weights.
- **Freshness:** a new issue alert within a minute or two of the first event.
- **Privacy:** scrub passwords, tokens and personal data before storage; data residency per region; retention limits.

**Out of scope:** logs (Day 52), traces (Day 44), metrics dashboards (Day 28), session replay.

## 4. Step 2: estimates
> **In one line:** 2 billion events a day is 23,000 a second (69,000 at peak) and 6 TB of compressed ingress; keeping 40% for 90 days is about 216 TB in a columnar store; the CPU for normalising and hashing is small next to parsing and writing, and symbol files are the expensive part of symbolication.
>
> **Picture:** the capacity spreadsheet, with each assumption in its own cell.

```java
// Back-of-the-envelope sizing for a multi-tenant crash and error reporting service. Every input is an assumption.
public class CrashEstimates {
    public static void main(String[] args) {
        double perDay = 2e9, peak = 3, rawKB = 15, wireKB = 3, keep = 0.40, days = 90, columnar = 5;
        double avg = perDay / 86_400;
        System.out.printf("events sent by SDKs: %,.0f a day = %,.0f/s on average, %,.0f/s at a %.0fx peak%n", perDay, avg, avg * peak, peak);
        System.out.printf("ingress at %.0f KB compressed per event: %.1f TB a day, %.0f MB/s on average%n", wireKB, perDay * wireKB / 1e9, avg * wireKB / 1e3);
        double stored = perDay * keep;
        System.out.printf("stored after quotas, rate limits and sampling (%.0f%%): %,.0f a day; at %.0f KB each %.1f TB a day%n", keep * 100, stored, rawKB, stored * rawKB / 1e9);
        System.out.printf("%.0f days of events: %.2f PB raw, %.0f TB in a columnar store at %.0fx compression%n", days, stored * rawKB * days / 1e12, stored * rawKB * days / 1e9 / columnar, columnar);
        double ingestMs = 0.5;
        System.out.printf("ingest CPU at %.1f ms per event (parse, normalise, fingerprint, write): %,.0f CPU-seconds a day = %.0f cores on average, %.0f at peak%n", ingestMs, perDay * ingestMs / 1e3, perDay * ingestMs / 1e3 / 86_400, perDay * ingestMs / 1e3 / 86_400 * peak);
        double natShare = 0.2, frames = 30, lookupUs = 2;
        System.out.printf("symbolication: %.0f%% of events, %.0f frames each, %.0f us per frame with the symbol table loaded: %.1f CPU-hours a day%n", natShare * 100, frames, lookupUs, perDay * natShare * frames * lookupUs / 1e6 / 3600);
        double files = 200_000, loadS = 0.5;
        System.out.printf("loading symbol files: %,.0f distinct debug files a day at %.1f s each: %.0f CPU-hours a day (cache them)%n", files, loadS, files * loadS / 3600);
        double uploads = 50_000, uploadMB = 100;
        System.out.printf("symbol and source-map uploads: %,.0f a day at %.0f MB = %.0f TB a day%n", uploads, uploadMB, uploads * uploadMB / 1e6);
        double issues = 5e6;
        System.out.printf("new issues: %,.0f a day; one hourly counter row per active issue: %,.0f rows a day if 10%% of the %,.0f issues created in 30 days are active%n", issues, 0.1 * issues * 30 * 24, issues * 30);
        double spikeX = 300, tenant = 1e6;
        System.out.printf("one customer's bad release at %.0fx: %,.0f events a day instead of %,.0f; with a quota of %,.0f a day the rest is sampled with weights%n", spikeX, tenant * spikeX, tenant, tenant * 3);
    }
}
```

Real output (JDK 21):

```text
events sent by SDKs: 2,000,000,000 a day = 23,148/s on average, 69,444/s at a 3x peak
ingress at 3 KB compressed per event: 6.0 TB a day, 69 MB/s on average
stored after quotas, rate limits and sampling (40%): 800,000,000 a day; at 15 KB each 12.0 TB a day
90 days of events: 1.08 PB raw, 216 TB in a columnar store at 5x compression
ingest CPU at 0.5 ms per event (parse, normalise, fingerprint, write): 1,000,000 CPU-seconds a day = 12 cores on average, 35 at peak
symbolication: 20% of events, 30 frames each, 2 us per frame with the symbol table loaded: 6.7 CPU-hours a day
loading symbol files: 200,000 distinct debug files a day at 0.5 s each: 28 CPU-hours a day (cache them)
symbol and source-map uploads: 50,000 a day at 100 MB = 5 TB a day
new issues: 5,000,000 a day; one hourly counter row per active issue: 360,000,000 rows a day if 10% of the 150,000,000 issues created in 30 days are active
one customer's bad release at 300x: 300,000,000 events a day instead of 1,000,000; with a quota of 3,000,000 a day the rest is sampled with weights
```

- **Traffic:** 2 billion events a day across all customers is 23,148 a second on average; with a 3× daily peak, plan for about 70,000 a second at the edge.
- **Bytes:** at 3 KB compressed per event the edge takes in 6 TB a day (69 MB/s); stored events at 15 KB each are 12 TB a day.
- **Storage:** 90 days is 1.08 PB raw, about 216 TB in a columnar store (ClickHouse-style compression of repetitive JSON-like data); issue metadata is small by comparison.
- **CPU:** at 0.5 ms per event for parse, normalise, fingerprint and write, ingest needs about 12 cores on average and 35 at peak; normalising and hashing alone cost about a microsecond (section 11).
- **Symbolication:** the lookups are cheap (6.7 CPU-hours a day); **loading** debug files is what costs (28 CPU-hours a day for 200,000 files), so symbolicators cache parsed files and route events of the same release to the same machine.
- **Spikes:** one customer's bad release can multiply their volume by 300. A quota with sampling keeps them at a planned size and keeps their counts right through weights.

## 5. Step 3: the API
```text
POST /api/{project_id}/envelope/            SDK -> edge; header X-Sentry-Auth-style key; body: event + attachments
     -> 200 {id} | 429 Retry-After: 60 (rate limited) | 413 (too large)
POST /api/0/projects/{org}/{project}/files/difs/     upload dSYM / mapping / source map, keyed by debug id or release
GET  /api/0/projects/{org}/{project}/issues/?query=is:unresolved release:2.3.0&sort=freq
PUT  /api/0/issues/{issue_id}/  {"status": "resolved", "statusDetails": {"inNextRelease": true}}
GET  /api/0/issues/{issue_id}/events/latest/
POST /api/0/projects/{org}/{project}/rules/  {"conditions": [first_seen | regression | count > N in 1h], "actions": [slack, email]}
```

- **The event id is chosen by the SDK** (a UUID), so a retry of the same report carries the same id and the server can drop it. In the simulation 3% of reports were sent twice; dropping by id removed exactly those (3,433 in the steady world).
- **429 with `Retry-After`** tells the SDK to back off; good SDKs also record what they dropped and report the counts later, so the dashboard can show "N events dropped by rate limits".
- **Debug files** are keyed by a **debug id** (build UUID of the binary, or a release plus file name for source maps), uploaded by CI at build time; without them native frames are only addresses.

## 6. Step 4: the data model
| Store | Key | Value | Size and notes |
|---|---|---|---|
| Event store | (project, timestamp, event id) | the normalised event, tags, fingerprint, issue id | columnar (ClickHouse in Sentry's Snuba, as I know it); 90-day TTL; queried by tags and time |
| Issue table | issue id; unique (project, fingerprint) | title, culprit, status, resolved-in release, first/last seen, assignee | relational (Postgres); millions of rows per big customer |
| Fingerprint → issue | (project, fingerprint hash) | issue id | the lookup on every event; cached; merges add more hashes to one issue |
| Counters | (issue, hour) | weighted count, users (HyperLogLog sketch) | drive lists, graphs and spike alerts |
| Releases | (project, version) | ship time, commits, deploys | for "resolve in next release" and "suspect commits" |
| Debug files | debug id | the file in object storage, plus a parsed cache | GBs per release for big native apps |
| Quotas | (org, project, window) | events used, limits, sampling rate | read on every event at the edge, so in memory with periodic sync |

- **Issue creation must be idempotent:** two workers seeing the first two events of a new bug at the same moment must create one issue. A unique constraint on (project, fingerprint) with insert-or-get does it.
- **Counters are pre-aggregated:** the issue list never scans events; it reads per-hour counters (or a materialised view over the event store).

## 7. Step 5: the high-level design
```text
 apps and sites (SDK: catch, write to disk, send with event id, back off on 429)
            | HTTPS
            v
 edge / ingest proxy (stateless, many regions): auth by project key, size limits,
   quotas + rate limits + spike protection, sampling with weights, PII scrubbing, -> Kafka
            v
 Kafka topic "events" (partitioned by project)
            v
 processing workers: dedup by event id -> symbolicate (symbolicator + debug-file cache)
   -> normalise frames -> fingerprint -> get-or-create issue -> regression check
            |                        |                         |
            v                        v                         v
 event store (columnar)     issue DB + fingerprint map     counters per issue per hour
                                     |                         |
                                     +------> alerting <-------+   (new issue, regression, spike, rules)
                                                 v
                                     email, Slack, PagerDuty, webhooks
 web UI / API: issue lists, search, single events, resolve / assign / merge
```

- **The edge** is where protection happens: it is cheap, close to users, and sees every event before anything expensive. Sentry's Relay does this job (as I know it): it validates, normalises, scrubs and rate-limits before Kafka.
- **Kafka** decouples bursty ingest from processing; partitioning by project keeps one project's events in order and lets a slow project fall behind without blocking others (with care for very large projects, which need several partitions).
- **Processing** is stateless apart from caches: the debug-file cache (route by release so a symbolicator keeps the right files hot), the fingerprint → issue cache, and a recent-event-id set for deduplication.
- **Alerting** reads the same stream: a new issue is known the moment get-or-create creates it; regressions at the moment a resolved issue gets an event; spikes from the hourly counters.

## 8. Deep dive: grouping (what goes into a fingerprint)
> **In one line:** hash the exception type and the app's own function names, in order, with repeats collapsed; leave out line numbers, messages, framework frames and raw addresses.

**The steps the simulation's pipeline follows** (a simplified version of the default grouping in tools like Sentry, as I know it):
1. **Symbolicate:** for each native frame, subtract the library's **load address** from the program counter to get an offset, and look the offset up in the library's symbol table (binary search over start addresses). For R8/ProGuard and minified JavaScript, map obfuscated names back with the mapping file or source map.
2. **Keep in-app frames:** frames from the app's packages (`com.acme.shop.*`) or the app's native library. `ArrayList.get` or `Looper.loop` appear in thousands of unrelated bugs; they say how the app was entered, not what is wrong.
3. **Collapse recursion:** consecutive identical frames become one; recursion depth changes from crash to crash.
4. **Use function names, not line numbers:** a line number changes whenever anyone edits the file above it, so the same bug would get a new issue in every release.
5. **Leave the message out** when there is a stack trace: messages carry ids (`Order 48213 not found`, `Index 7 out of bounds for length 3`). Use it only when there is nothing else (a `logger.error("…")` with no exception), after replacing numbers and ids with placeholders.
6. **Hash** `type + frames` (SHA-1 in the simulation; anything stable works). If no frame is in-app, fall back to all frames.

**What each mistake did in the simulation** (60 real bugs, the correct pipeline makes exactly 60 issues):

| Planted bug | What it changes | Issues | Effect |
|---|---|---|---|
| `FINGERPRINT_LINENOS` | line numbers in the hash | 158 | 98 splits: a new issue per release for every bug whose file changed; both regressions missed (the "back" crash is a new issue) |
| `FINGERPRINT_MESSAGE` | the message in the hash | 106,999 | nearly one issue per crash: every order id makes a new issue |
| `INCLUDE_FRAMEWORK_FRAMES` | framework frames kept | 168 | 108 splits: the same bug reached through a click, a LiveData update or a thread pool is three issues |
| `NO_RECURSION_COLLAPSE` | repeats kept | 75 | 15 splits: one issue per recursion depth for the 3 recursive bugs |
| `TOP_APP_FRAME_ONLY` | only the first app frame | 56 | 4 merges: bugs sharing a helper (`parse`, `validate`) become one issue; one merge also hid a regression and caused a false reopen |
| `SYMBOLICATE_ABSOLUTE_PC` | address not made relative to the load address | 56 | 4 merges: every native frame is "unknown", so the 6 native bugs collapse into 2 issues (one per signal) |

- **Splits are noise; merges are dangerous.** A split makes 3 issues for one bug: annoying, counts look smaller than they are. A merge hides a bug behind another: the developer fixes one, resolves the issue, and the other bug's crashes reopen it as a "regression" that isn't one (the false reopen above), or never alert at all.
- **Customers need overrides:** fingerprint rules ("group all `DatabaseTimeout` errors together", "split by the `tenant` tag") and stack-trace rules ("this package is not in-app", "this frame is a helper, skip it"). Real products ship them because no default fits everyone.
- **Changing the grouping algorithm** changes fingerprints for existing bugs. Version the algorithm, keep old issues on the old one, or compute both hashes during a transition and map the new hash to the existing issue.

## 9. The simulation: a steady week and a spike
> **In one line:** the correct pipeline made exactly one issue per bug, counted the spike to within 1.2% through sampling weights, found both regressions without false ones, and raised one spike alert; each of the 10 planted bugs fails a check.
>
> **Picture:** a week of an app's crash inbox, replayed with a stopwatch: the right pipeline shows 60 tidy rows; the broken ones show 158, 106,999 or 56.

```java
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

// A crash-reporting pipeline on one simulated app: dedup, dynamic sampling, symbolication, fingerprints, issues, regressions, alerts.
public class CrashSim {
    static final int APP_FN = 400, DEVICES = 50_000, DAYS = 7, MIN = DAYS * 1440, BUGS = 60, NSYM = 5_000;
    static final int TARGET = 60, CAP = 100;                         // sampling target and hard cap, events per minute
    static final int[] REL_MIN = {0, 2 * 1440, 4 * 1440, 6 * 1440};  // release r0..r3 ship times
    static final String[] TOP = {"java.util.Objects.requireNonNull", "java.util.ArrayList.get", "java.lang.Integer.parseInt", "com.google.gson.Gson.fromJson"};
    static final String[][] ENTRY = {
        {"android.view.View.performClick", "android.os.Handler.dispatchMessage", "android.os.Looper.loop", "com.android.internal.os.ZygoteInit.main"},
        {"androidx.lifecycle.LiveData.setValue", "android.os.Handler.handleCallback", "android.os.Looper.loop", "com.android.internal.os.ZygoteInit.main"},
        {"java.util.concurrent.ThreadPoolExecutor.runWorker", "java.util.concurrent.ThreadPoolExecutor$Worker.run", "java.lang.Thread.run"}};
    static final String[] TYPES = {"java.lang.NullPointerException", "java.lang.IndexOutOfBoundsException", "java.lang.IllegalStateException", "java.lang.NumberFormatException", "com.google.gson.JsonSyntaxException"};
    static final String[] MSG = {"order %d: cart is null", "Index %d out of bounds for length %d", "Cart %d is not active", "For input string: \"%dpx\"", "Expected BEGIN_OBJECT but was STRING at path $.items[%d]"};   // one per type

    static String[] fn = new String[APP_FN + 64]; static int nfn;
    static long[] symStart = new long[NSYM]; static String[] symName = new String[NSYM]; static long modSize;
    static int[][] line = new int[4][APP_FN];

    static class Bug { int id, type, top = -1, rec = -1, intro, fixed = 99, reintro = 99; int[] path; boolean nat; long[] off; double perDay; }
    static Bug[] bugs = new Bug[BUGS];
    static int[][] lag = new int[4][DEVICES];
    record Event(long id, int minute, int rel, int dev, int bug, String type, String msg, int[] fns, int[] lines, long base, long[] pcs) {}
    record Arrival(Event e, double u) {}

    static String cap(String s) { return Character.toUpperCase(s.charAt(0)) + s.substring(1); }
    static boolean active(Bug b, int rel) { return (rel >= b.intro && rel < b.fixed) || rel >= b.reintro; }
    static int relOf(int dev, int minute) { int r = 0; for (int k = 1; k < 4; k++) if (minute >= REL_MIN[k] + lag[k][dev]) r = k; return r; }

    static void buildWorld() {
        SplittableRandom r = new SplittableRandom(107);
        String[] pk = {"cart", "checkout", "catalog", "search", "account", "orders", "payments", "util"};
        String[] cl = {"Service", "Repository", "ViewModel", "Mapper", "Client", "Fragment", "Adapter", "Validator"};
        String[] me = {"load", "total", "apply", "bind", "parse", "submit", "refresh", "render", "map", "validate"};
        Set<String> used = new HashSet<>();
        for (int i = 0; i < APP_FN; ) {
            String s = "com.acme.shop." + pk[r.nextInt(pk.length)] + "." + cap(pk[r.nextInt(pk.length)]) + cl[r.nextInt(cl.length)] + "." + me[r.nextInt(me.length)] + (r.nextInt(5) == 0 ? "Async" : "");
            if (used.add(s)) fn[i++] = s;
        }
        nfn = APP_FN;
        for (String s : TOP) fn[nfn++] = s;
        for (String[] e : ENTRY) for (String s : e) if (!Arrays.asList(fn).subList(0, nfn).contains(s)) fn[nfn++] = s;
        long at = 0;
        for (int i = 0; i < NSYM; i++) { symStart[i] = at; symName[i] = "game::Mod" + i / 100 + "::fn" + i % 100; at += 64 + r.nextInt(4033); }
        modSize = at;
        for (int f = 0; f < APP_FN; f++) line[0][f] = 20 + r.nextInt(380);
        for (int k = 1; k < 4; k++) for (int f = 0; f < APP_FN; f++) line[k][f] = r.nextInt(10) < 3 ? 20 + r.nextInt(380) : line[k - 1][f];
        for (int k = 1; k < 4; k++) for (int d = 0; d < DEVICES; d++) lag[k][d] = (int) (-Math.log(1 - r.nextDouble()) * 1440);
        for (int b = 0; b < BUGS; b++) {
            Bug g = new Bug(); g.id = b; bugs[b] = g; g.perDay = 4000.0 / (b + 1);
            if (b >= 50 && b < 56) {                                                  // native crashes in libgame.so
                g.nat = true; g.type = -1; g.off = new long[3 + r.nextInt(4)];
                for (int i = 0; i < g.off.length; i++) { int s = r.nextInt(NSYM); long size = (s + 1 < NSYM ? symStart[s + 1] : modSize) - symStart[s]; g.off[i] = symStart[s] + r.nextLong(size); }
            } else {
                g.type = r.nextInt(TYPES.length); g.top = r.nextInt(3) == 0 ? -1 : APP_FN + r.nextInt(TOP.length);
                g.path = new int[4 + r.nextInt(7)]; Set<Integer> in = new HashSet<>();
                for (int i = 0; i < g.path.length; i++) { int f; do f = r.nextInt(APP_FN); while (!in.add(f)); g.path[i] = f; }
                if (b < 8 && b % 2 == 1) { g.type = bugs[b - 1].type; g.path[0] = bugs[b - 1].path[0]; }   // pairs share type and top app frame
                if (b == 8 || b == 15 || b == 23) g.rec = 1;                            // recursive frame, depth varies per event
            }
            g.intro = b < 40 ? 0 : 1 + (b - 40) % 3;
            if (b % 4 == 3 && g.intro < 2) g.fixed = g.intro + 1 + b % 2;
        }
        bugs[4].fixed = 1; bugs[4].reintro = 3; bugs[11].fixed = 1; bugs[11].reintro = 3;       // two regressions
        Set<String> keys = new HashSet<>();
        for (Bug g : bugs) if (!g.nat && !keys.add(g.type + Arrays.toString(g.path))) throw new IllegalStateException("duplicate bug");
    }

    static int poisson(SplittableRandom r, double lam) { double L = Math.exp(-lam), p = 1; int k = 0; do { k++; p *= r.nextDouble(); } while (p > L); return k - 1; }

    static List<Arrival>[] generate(boolean spike, long seed, int[] trueCount) {
        SplittableRandom r = new SplittableRandom(seed);
        @SuppressWarnings("unchecked") List<Arrival>[] at = new List[MIN + 10];
        for (int m = 0; m < at.length; m++) at[m] = new ArrayList<>();
        double[][] share = new double[DAYS * 24][4];
        for (int h = 0; h < DAYS * 24; h++) { for (int d = 0; d < DEVICES; d++) share[h][relOf(d, h * 60 + 30)]++; for (int k = 0; k < 4; k++) share[h][k] /= DEVICES; }
        long nextId = 1;
        for (int m = 0; m < MIN; m++) {
            double di = 1 + 0.6 * Math.sin(2 * Math.PI * (m / 1440.0 - 0.3));
            for (Bug g : bugs) {
                double sh = 0; for (int k = 0; k < 4; k++) if (active(g, k)) sh += share[m / 60][k];
                if (sh == 0) continue;
                double lam = g.perDay / 1440 * di * sh;
                if (spike && g.id == 9 && m >= 3 * 1440 + 600 && m < 3 * 1440 + 720) lam *= 300;
                int n = poisson(r, lam);
                for (int i = 0; i < n; i++) {
                    int dev, rel; do { dev = r.nextInt(DEVICES); rel = relOf(dev, m); } while (!active(g, rel));
                    Event e = make(r, g, nextId++, m, rel, dev); trueCount[g.id]++;
                    at[m].add(new Arrival(e, r.nextDouble()));
                    if (r.nextInt(100) < 3) at[m + 1 + r.nextInt(5)].add(new Arrival(e, r.nextDouble()));   // the client retries after a timeout
                }
            }
        }
        return at;
    }

    static Event make(SplittableRandom r, Bug g, long id, int m, int rel, int dev) {
        long base = 0x7000000000L + (long) (dev * 7919L % 1_000_003) * 4096;
        if (g.nat) { long[] pcs = new long[g.off.length]; for (int i = 0; i < pcs.length; i++) pcs[i] = base + g.off[i]; return new Event(id, m, rel, dev, g.id, g.id % 2 == 0 ? "SIGSEGV" : "SIGABRT", "", new int[0], new int[0], base, pcs); }
        List<Integer> f = new ArrayList<>();
        if (g.top >= 0) f.add(g.top);
        for (int i = 0; i < g.path.length; i++) { int rep = i == g.rec ? 1 + r.nextInt(6) : 1; for (int k = 0; k < rep; k++) f.add(g.path[i]); }
        for (String s : ENTRY[r.nextInt(ENTRY.length)]) f.add(Arrays.asList(fn).indexOf(s));
        int[] fns = f.stream().mapToInt(Integer::intValue).toArray(), lines = new int[fns.length];
        for (int i = 0; i < fns.length; i++) lines[i] = fns[i] < APP_FN ? line[rel][fns[i]] : 100 + fns[i];
        String msg = String.format(MSG[g.type], r.nextInt(100_000), r.nextInt(50));
        return new Event(id, m, rel, dev, g.id, TYPES[g.type], msg, fns, lines, base, new long[0]);
    }

    enum V { CORRECT, FINGERPRINT_LINENOS, FINGERPRINT_MESSAGE, TOP_APP_FRAME_ONLY, INCLUDE_FRAMEWORK_FRAMES, NO_RECURSION_COLLAPSE, SYMBOLICATE_ABSOLUTE_PC, NO_DEDUP, NO_SAMPLE_WEIGHTS, NO_REOPEN, REOPEN_ON_ANY_RELEASE }

    static String symbolicate(long off) {
        if (off < 0 || off >= modSize) return "<unknown>";
        int lo = 0, hi = NSYM - 1; while (lo < hi) { int mid = (lo + hi + 1) >>> 1; if (symStart[mid] <= off) lo = mid; else hi = mid - 1; }
        return symName[lo];
    }

    static List<String> frames(Event e, V v) {
        List<String> all = new ArrayList<>(), app = new ArrayList<>();
        if (e.pcs.length > 0) for (long pc : e.pcs) { String s = symbolicate(v == V.SYMBOLICATE_ABSOLUTE_PC ? pc : pc - e.base); all.add(s); app.add(s); }
        else for (int i = 0; i < e.fns.length; i++) {
            String s = fn[e.fns[i]] + (v == V.FINGERPRINT_LINENOS ? ":" + e.lines[i] : ""); all.add(s);
            if (e.fns[i] < APP_FN || v == V.INCLUDE_FRAMEWORK_FRAMES) app.add(s);
        }
        List<String> use = app.isEmpty() ? all : app, out = new ArrayList<>();
        for (String s : use) if (v == V.NO_RECURSION_COLLAPSE || out.isEmpty() || !out.get(out.size() - 1).equals(s)) out.add(s);
        return v == V.TOP_APP_FRAME_ONLY ? out.subList(0, 1) : out;
    }

    static String sha1(String s) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(s.getBytes(StandardCharsets.UTF_8))); } catch (Exception x) { throw new RuntimeException(x); }
    }
    static String fingerprint(Event e, V v) { return sha1(e.type + "\n" + String.join("\n", frames(e, v)) + (v == V.FINGERPRINT_MESSAGE ? "\n" + e.msg : "")); }

    static class Issue { String fp; int n, created, resolvedIn = -1, lastSpike = -100_000; TreeMap<Integer, Integer> bugs = new TreeMap<>(); double[] hourly = new double[DAYS * 24]; double weighted;
        int major() { int best = -1, c = -1; for (var x : bugs.entrySet()) if (x.getValue() > c) { c = x.getValue(); best = x.getKey(); } return best; } }

    static class Result { int groups, splits, merges, dupStored, dupDropped, stored, sampledOut, capped, countErr, falseReopen, missedReg, regAlerts, newAlerts, spikeRight, spikeWrong; double worstErr; List<String> alerts = new ArrayList<>(); double[] est = new double[BUGS]; LinkedHashMap<String, Issue> issues = new LinkedHashMap<>(); }

    static Result ingest(List<Arrival>[] at, int[] trueCount, V v, boolean spikeWorld) {
        Result res = new Result(); Set<Long> seen = new HashSet<>(); int prev = 0; int nextRel = 1;
        for (int m = 0; m < at.length; m++) {
            if (nextRel < 4 && m == REL_MIN[nextRel]) {                                 // the developers resolve fixed issues "in the next release"
                for (Issue is : res.issues.values()) if (is.resolvedIn < 0 && bugs[is.major()].fixed == nextRel) is.resolvedIn = nextRel;
                nextRel++;
            }
            int arrived = 0, accepted = 0; double p = prev == 0 ? 1.0 : Math.min(1.0, (double) TARGET / prev);
            for (Arrival a : at[m]) {
                Event e = a.e();
                boolean dup = !seen.add(e.id());
                if (dup && v != V.NO_DEDUP) { res.dupDropped++; continue; }
                arrived++;
                if (a.u() >= p) { res.sampledOut++; continue; }
                if (accepted >= CAP) { res.capped++; continue; }
                accepted++; res.stored++; if (dup) res.dupStored++;
                double w = v == V.NO_SAMPLE_WEIGHTS ? 1.0 : 1.0 / p;
                res.est[e.bug()] += w;
                String fp = fingerprint(e, v); Issue is = res.issues.get(fp);
                if (is == null) { is = new Issue(); is.fp = fp; is.created = m; res.issues.put(fp, is); res.newAlerts++; res.alerts.add(m + " new " + fp.substring(0, 8) + " bug " + e.bug()); }
                is.n++; is.weighted += w; is.bugs.merge(e.bug(), 1, Integer::sum); if (m < MIN) is.hourly[m / 60] += w;
                if (is.resolvedIn >= 0 && v != V.NO_REOPEN && (e.rel() >= is.resolvedIn || v == V.REOPEN_ON_ANY_RELEASE)) {
                    is.resolvedIn = -1; res.regAlerts++; res.alerts.add(m + " regression " + fp.substring(0, 8) + " bug " + e.bug() + " r" + e.rel());
                    if (!(bugs[e.bug()].reintro <= e.rel())) res.falseReopen++;
                }
            }
            prev = arrived;
            if (m % 60 == 59 && m < MIN) {                                              // hourly spike check
                int h = m / 60;
                for (Issue is : res.issues.values()) {
                    if (h - is.created / 60 < 24 || h - is.lastSpike < 24) continue;
                    double avg = 0; for (int k = h - 24; k < h; k++) avg += is.hourly[k]; avg /= 24;
                    if (is.hourly[h] >= 100 && is.hourly[h] > 10 * avg) {
                        is.lastSpike = h; res.alerts.add(m + " spike " + is.fp.substring(0, 8) + " bug " + is.major() + String.format(" %.0f/h vs %.1f/h", is.hourly[h], avg));
                        if (spikeWorld && is.major() == 9 && m >= 3 * 1440 + 600 && m < 3 * 1440 + 780) res.spikeRight++; else res.spikeWrong++;
                    }
                }
            }
        }
        res.groups = res.issues.size();
        Map<Integer, Integer> perBug = new TreeMap<>();
        for (Issue is : res.issues.values()) { res.merges += is.bugs.size() - 1; for (int b : is.bugs.keySet()) perBug.merge(b, 1, Integer::sum); }
        for (int c : perBug.values()) res.splits += c - 1;
        for (int b = 0; b < BUGS; b++) if (trueCount[b] >= 1000) { double err = Math.abs(res.est[b] - trueCount[b]) / trueCount[b]; res.worstErr = Math.max(res.worstErr, err); if (err > 0.10) res.countErr++; }
        for (Bug g : bugs) if (g.reintro < 99) { boolean found = false; for (String a : res.alerts) if (a.contains(" regression ") && a.contains(" bug " + g.id + " r")) found = true; if (!found) res.missedReg++; }
        return res;
    }

    static String row(Result r) { return String.format("groups %,d | splits %,d | merges %,d | duplicates stored %,d | count errors %d | false reopens %d | missed regressions %d | spike alerts right %d wrong %d", r.groups, r.splits, r.merges, r.dupStored, r.countErr, r.falseReopen, r.missedReg, r.spikeRight, r.spikeWrong); }
    static boolean ok(Result r, boolean spikeWorld) { return r.splits == 0 && r.merges == 0 && r.dupStored == 0 && r.countErr == 0 && r.falseReopen == 0 && r.missedReg == 0 && r.spikeWrong == 0 && r.spikeRight == (spikeWorld ? 1 : 0); }

    public static void main(String[] args) throws Exception {
        buildWorld();
        int[][] tc = new int[2][BUGS]; String[] wn = {"steady", "spike"};
        List<Arrival>[][] at = new List[][]{generate(false, 1071, tc[0]), generate(true, 1072, tc[1])};
        int nat = 0, pairs = 0; for (Bug g : bugs) { if (g.nat) nat++; }
        System.out.printf("one app: %,d devices, %d days, releases r0..r3 at days 0, 2, 4, 6 (devices upgrade with a mean lag of 1 day); %d app functions, libgame.so with %,d symbols (%,d bytes)%n", DEVICES, DAYS, APP_FN, NSYM, modSize);
        System.out.printf("%d bugs: %d native, 4 pairs sharing an exception type and top app frame, 3 recursive, %d fixed in a later release, 2 of them reintroduced in r3%n", BUGS, nat, Arrays.stream(bugs).filter(g -> g.fixed < 99).count());
        Event ex = null; for (Arrival a : at[0][3000]) if (bugs[a.e().bug()].rec >= 0 || ex == null) ex = a.e();
        for (int m = 2000; ex == null || bugs[ex.bug()].rec < 0; m++) for (Arrival a : at[0][m]) if (bugs[a.e().bug()].rec >= 0) { ex = a.e(); break; }
        System.out.println("\none raw event (bug " + ex.bug() + ", release r" + ex.rel() + "): " + ex.type() + ": " + ex.msg());
        for (int i = 0; i < ex.fns().length; i++) System.out.println("    at " + fn[ex.fns()[i]] + ":" + ex.lines()[i] + (ex.fns()[i] < APP_FN ? "" : "   (framework)"));
        System.out.println("  normalised: " + String.join(" > ", frames(ex, V.CORRECT)));
        System.out.println("  fingerprint " + fingerprint(ex, V.CORRECT));
        Event nx = null; for (int m = 0; nx == null; m++) for (Arrival a : at[0][m]) if (a.e().pcs().length > 0) { nx = a.e(); break; }
        System.out.printf("one native event (bug %d): %s, libgame.so loaded at 0x%x%n", nx.bug(), nx.type(), nx.base());
        for (long pc : nx.pcs()) System.out.printf("    pc 0x%x -> offset 0x%x -> %s%n", pc, pc - nx.base(), symbolicate(pc - nx.base()));
        Result[] base = new Result[2]; boolean all = true;
        for (int w = 0; w < 2; w++) {
            int arr = 0; for (List<Arrival> l : at[w]) arr += l.size();
            Result r = base[w] = ingest(at[w], tc[w], V.CORRECT, w == 1); all &= ok(r, w == 1);
            System.out.printf("%nworld %s: %,d crashes, %,d arrivals (%,d client retries)%n", wn[w], Arrays.stream(tc[w]).sum(), arr, arr - Arrays.stream(tc[w]).sum());
            System.out.printf("  ingest: %,d duplicates dropped, %,d sampled out, %,d over the hard cap, %,d stored; estimated crashes %,.0f%n", r.dupDropped, r.sampledOut, r.capped, r.stored, Arrays.stream(r.est).sum());
            System.out.printf("  issues %d, new-issue alerts %d, regression alerts %d, worst count error %.1f%% (bugs with 1,000+ crashes)%n", r.groups, r.newAlerts, r.regAlerts, 100 * r.worstErr);
            System.out.println("  " + row(r));
            for (String a : r.alerts) if (!a.contains(" new ")) System.out.println("  alert minute " + a);
            List<Issue> top = new ArrayList<>(r.issues.values()); top.sort((a, b) -> Double.compare(b.weighted, a.weighted));
            System.out.print("  top issues:"); for (int i = 0; i < 3; i++) System.out.printf(" %s bug %d %,.0f (true %,d)%s", top.get(i).fp.substring(0, 8), top.get(i).major(), top.get(i).weighted, tc[w][top.get(i).major()], i < 2 ? " |" : "\n");
        }
        System.out.printf("%nwithout sampling the spike world would store %,d events instead of %,d%n", base[1].stored + base[1].sampledOut + base[1].capped, base[1].stored);
        System.out.println("all checks pass: " + all);
        int caught = 0;
        for (V v : V.values()) {
            if (v == V.CORRECT) continue;
            Result a = ingest(at[0], tc[0], v, false), b = ingest(at[1], tc[1], v, true); boolean c = !ok(a, false) || !ok(b, true); if (c) caught++;
            System.out.printf("bug %s%n  steady: %s%n  spike:  %s%n", v, row(a), row(b));
        }
        System.out.println("caught " + caught + " of " + (V.values().length - 1));
        if (args.length > 0) dump(args[0], at, tc, base);
    }

    static void dump(String file, List<Arrival>[][] at, int[][] tc, Result[] base) throws IOException {
        try (PrintWriter o = new PrintWriter(new BufferedWriter(new FileWriter(file)))) {
            o.println("C " + APP_FN + " " + TARGET + " " + CAP + " " + MIN + " " + modSize);
            for (int i = 0; i < nfn; i++) o.println("F " + i + " " + fn[i]);
            for (int i = 0; i < NSYM; i++) o.println("S " + symStart[i] + " " + symName[i]);
            for (Bug g : bugs) o.println("B " + g.id + " " + g.fixed + " " + g.reintro);
            o.println("R " + REL_MIN[0] + " " + REL_MIN[1] + " " + REL_MIN[2] + " " + REL_MIN[3]);
            for (int w = 0; w < 2; w++) {
                o.println("W " + w);
                for (int b = 0; b < BUGS; b++) o.println("T " + b + " " + tc[w][b]);
                for (int m = 0; m < at[w].length; m++) for (Arrival a : at[w][m]) {
                    Event e = a.e(); StringBuilder fr = new StringBuilder();
                    if (e.pcs().length > 0) { fr.append("N ").append(e.base()); for (long pc : e.pcs()) fr.append(' ').append(pc); }
                    else for (int i = 0; i < e.fns().length; i++) fr.append(i == 0 ? "" : " ").append(e.fns()[i]).append(':').append(e.lines()[i]);
                    o.println("E " + m + " " + e.id() + " " + e.rel() + " " + e.bug() + " " + a.u() + " " + e.type() + " | " + fr);
                }
                Result r = base[w];
                o.println("J " + r.groups + " " + r.dupDropped + " " + r.sampledOut + " " + r.capped + " " + r.stored);
                for (Issue is : r.issues.values()) o.println("I " + is.fp + " " + is.n + " " + is.weighted + " " + is.bugs);
                for (int b = 0; b < BUGS; b++) o.println("X " + b + " " + r.est[b]);
                for (String a : r.alerts) o.println("A " + a);
            }
        }
    }
}
```

Real output (JDK 21):

```text
one app: 50,000 devices, 7 days, releases r0..r3 at days 0, 2, 4, 6 (devices upgrade with a mean lag of 1 day); 400 app functions, libgame.so with 5,000 symbols (10,323,562 bytes)
60 bugs: 6 native, 4 pairs sharing an exception type and top app frame, 3 recursive, 13 fixed in a later release, 2 of them reintroduced in r3

one raw event (bug 15, release r0): java.lang.IndexOutOfBoundsException: Index 77064 out of bounds for length 48
    at com.acme.shop.cart.PaymentsValidator.validateAsync:307
    at com.acme.shop.catalog.CatalogAdapter.load:139
    at com.acme.shop.catalog.CatalogAdapter.load:139
    at com.acme.shop.catalog.CatalogAdapter.load:139
    at com.acme.shop.catalog.CatalogAdapter.load:139
    at com.acme.shop.catalog.CatalogAdapter.load:139
    at com.acme.shop.catalog.CatalogAdapter.load:139
    at com.acme.shop.search.AccountValidator.map:291
    at com.acme.shop.catalog.PaymentsViewModel.render:183
    at com.acme.shop.orders.CartService.total:384
    at androidx.lifecycle.LiveData.setValue:508   (framework)
    at android.os.Handler.handleCallback:509   (framework)
    at android.os.Looper.loop:506   (framework)
    at com.android.internal.os.ZygoteInit.main:507   (framework)
  normalised: com.acme.shop.cart.PaymentsValidator.validateAsync > com.acme.shop.catalog.CatalogAdapter.load > com.acme.shop.search.AccountValidator.map > com.acme.shop.catalog.PaymentsViewModel.render > com.acme.shop.orders.CartService.total
  fingerprint 89e2ea984bb30fd511abd6bb69bb56a65b2cd793
one native event (bug 52): SIGSEGV, libgame.so loaded at 0x7051403000
    pc 0x70515f5ccd -> offset 0x1f2ccd -> game::Mod9::fn79
    pc 0x70514ce847 -> offset 0xcb847 -> game::Mod3::fn95
    pc 0x7051d21eb6 -> offset 0x91eeb6 -> game::Mod46::fn45
    pc 0x7051cf9c78 -> offset 0x8f6c78 -> game::Mod45::fn77
    pc 0x70517d4e12 -> offset 0x3d1e12 -> game::Mod19::fn61
    pc 0x70516227a0 -> offset 0x21f7a0 -> game::Mod10::fn73

world steady: 113,252 crashes, 116,685 arrivals (3,433 client retries)
  ingest: 3,433 duplicates dropped, 0 sampled out, 0 over the hard cap, 113,252 stored; estimated crashes 113,252
  issues 60, new-issue alerts 60, regression alerts 2, worst count error 0.0% (bugs with 1,000+ crashes)
  groups 60 | splits 0 | merges 0 | duplicates stored 0 | count errors 0 | false reopens 0 | missed regressions 0 | spike alerts right 0 wrong 0
  alert minute 8719 regression f75c3322 bug 11 r3
  alert minute 8845 regression 419e46e4 bug 4 r3
  top issues: 09807626 bug 0 27,926 (true 27,926) | 0713931b bug 1 13,987 (true 13,987) | 0f25f108 bug 2 9,310 (true 9,310)

world spike: 129,344 crashes, 133,084 arrivals (3,740 client retries)
  ingest: 3,740 duplicates dropped, 9,810 sampled out, 27 over the hard cap, 119,507 stored; estimated crashes 129,435
  issues 60, new-issue alerts 60, regression alerts 2, worst count error 1.2% (bugs with 1,000+ crashes)
  groups 60 | splits 0 | merges 0 | duplicates stored 0 | count errors 0 | false reopens 0 | missed regressions 0 | spike alerts right 1 wrong 0
  alert minute 4979 spike c7d0a886 bug 9 7544/h vs 17.4/h
  alert minute 8668 regression 419e46e4 bug 4 r3
  alert minute 8837 regression f75c3322 bug 11 r3
  top issues: 09807626 bug 0 28,218 (true 28,208) | c7d0a886 bug 9 18,005 (true 17,908) | 0713931b bug 1 13,890 (true 13,889)

without sampling the spike world would store 129,344 events instead of 119,507
all checks pass: true
bug FINGERPRINT_LINENOS
  steady: groups 158 | splits 98 | merges 0 | duplicates stored 0 | count errors 0 | false reopens 0 | missed regressions 2 | spike alerts right 0 wrong 0
  spike:  groups 158 | splits 98 | merges 0 | duplicates stored 0 | count errors 0 | false reopens 0 | missed regressions 2 | spike alerts right 2 wrong 0
bug FINGERPRINT_MESSAGE
  steady: groups 106,999 | splits 106,939 | merges 0 | duplicates stored 0 | count errors 0 | false reopens 0 | missed regressions 0 | spike alerts right 0 wrong 0
  spike:  groups 112,653 | splits 112,593 | merges 0 | duplicates stored 0 | count errors 0 | false reopens 0 | missed regressions 0 | spike alerts right 0 wrong 0
bug TOP_APP_FRAME_ONLY
  steady: groups 56 | splits 0 | merges 4 | duplicates stored 0 | count errors 0 | false reopens 1 | missed regressions 1 | spike alerts right 0 wrong 0
  spike:  groups 56 | splits 0 | merges 4 | duplicates stored 0 | count errors 0 | false reopens 1 | missed regressions 1 | spike alerts right 1 wrong 0
bug INCLUDE_FRAMEWORK_FRAMES
  steady: groups 168 | splits 108 | merges 0 | duplicates stored 0 | count errors 0 | false reopens 0 | missed regressions 0 | spike alerts right 0 wrong 0
  spike:  groups 168 | splits 108 | merges 0 | duplicates stored 0 | count errors 0 | false reopens 0 | missed regressions 0 | spike alerts right 3 wrong 0
bug NO_RECURSION_COLLAPSE
  steady: groups 75 | splits 15 | merges 0 | duplicates stored 0 | count errors 0 | false reopens 0 | missed regressions 0 | spike alerts right 0 wrong 0
  spike:  groups 75 | splits 15 | merges 0 | duplicates stored 0 | count errors 0 | false reopens 0 | missed regressions 0 | spike alerts right 1 wrong 0
bug SYMBOLICATE_ABSOLUTE_PC
  steady: groups 56 | splits 0 | merges 4 | duplicates stored 0 | count errors 0 | false reopens 1 | missed regressions 0 | spike alerts right 0 wrong 0
  spike:  groups 56 | splits 0 | merges 4 | duplicates stored 0 | count errors 0 | false reopens 1 | missed regressions 0 | spike alerts right 1 wrong 0
bug NO_DEDUP
  steady: groups 60 | splits 0 | merges 0 | duplicates stored 3,433 | count errors 0 | false reopens 0 | missed regressions 0 | spike alerts right 0 wrong 0
  spike:  groups 60 | splits 0 | merges 0 | duplicates stored 3,465 | count errors 0 | false reopens 0 | missed regressions 0 | spike alerts right 1 wrong 0
bug NO_SAMPLE_WEIGHTS
  steady: groups 60 | splits 0 | merges 0 | duplicates stored 0 | count errors 0 | false reopens 0 | missed regressions 0 | spike alerts right 0 wrong 0
  spike:  groups 60 | splits 0 | merges 0 | duplicates stored 0 | count errors 1 | false reopens 0 | missed regressions 0 | spike alerts right 1 wrong 0
bug NO_REOPEN
  steady: groups 60 | splits 0 | merges 0 | duplicates stored 0 | count errors 0 | false reopens 0 | missed regressions 2 | spike alerts right 0 wrong 0
  spike:  groups 60 | splits 0 | merges 0 | duplicates stored 0 | count errors 0 | false reopens 0 | missed regressions 2 | spike alerts right 1 wrong 0
bug REOPEN_ON_ANY_RELEASE
  steady: groups 60 | splits 0 | merges 0 | duplicates stored 0 | count errors 0 | false reopens 13 | missed regressions 0 | spike alerts right 0 wrong 0
  spike:  groups 60 | splits 0 | merges 0 | duplicates stored 0 | count errors 0 | false reopens 13 | missed regressions 0 | spike alerts right 1 wrong 0
caught 10 of 10
```

**What the output shows:**
- **One raw event (top):** 14 frames: 10 from the app (one function repeated 6 times by recursion) and 4 from the framework. The normalised trace has 5 frames; the line numbers, the message (`Index 77064 out of bounds…`), the recursion depth and the entry path are gone.
- **One native event:** the same code sits at a different address on every device, because the library is loaded at a random address; subtracting the load address gives offsets that are the same on every device, and the symbol table turns them into names.
- **Steady world:**
  - 113,252 crashes and 116,685 arrivals: the 3,433 client retries were all dropped by event id.
  - Nothing was sampled: the app stays under the target of 60 events a minute.
  - **60 issues for 60 bugs**, with counts exactly equal to the truth.
  - **2 regression alerts**, both from devices that had installed r3, the release where the two bugs came back. The 13 bugs fixed in r1–r3 kept crashing on devices that hadn't upgraded yet, and none of those crashes reopened anything.
- **Spike world:**
  - Bug 9 went from about 17 to **7,544 crashes an hour** for two hours. The sampler kept about 60 events a minute (9,810 sampled out, 27 over the hard cap in the first minute, before the rate estimate caught up).
  - Thanks to the weights, the estimate is **129,435 for 129,344 real crashes**, and the worst per-bug error is 1.2%.
  - **One spike alert, at minute 4979** (the end of the spike's first hour), on bug 9.
  - Without sampling the spike world stores 129,344 events instead of 119,507: the spike's two hours alone would have taken about 15,000 slots instead of about 7,000.
- **The planted bugs, all caught:**
  - The six grouping bugs are in the table in section 8.
  - `NO_DEDUP` stored the 3,433 retries as crashes. Counts are 3% high, which is under the 10% count check, but the "duplicates stored" check catches it.
  - `NO_SAMPLE_WEIGHTS` counts stored events instead of weighted ones: bug 9's count in the spike world is off by more than 10% (the check counts 1 such bug).
  - `NO_REOPEN` missed both regressions; `REOPEN_ON_ANY_RELEASE` reopened **13 issues** because devices still on the old release kept crashing after the fix shipped. This is the classic false regression.

**The independent check with Python** (`xcheck.py`, run on 8 Dec 2026):

```python
# Independent re-run of CrashSim's correct pipeline in Python, from the dump: dedup, sampling, cap, symbolication (bisect),
# normalisation, SHA-1 fingerprints (hashlib), issues, resolve-in-release, regressions, spike alerts. Compares everything with Java.
import sys, hashlib, bisect
from collections import defaultdict
L = open(sys.argv[1]).read().split('\n')
fn, syms, names, fixed, reintro, worlds = {}, [], [], {}, {}, []
for l in L:
    t = l.split(' ', 1)
    if t[0] == 'C': APP, TARGET, CAP, MIN, MOD = map(int, t[1].split())
    elif t[0] == 'F': i, n = t[1].split(' ', 1); fn[int(i)] = n
    elif t[0] == 'S': a, n = t[1].split(' ', 1); syms.append(int(a)); names.append(n)
    elif t[0] == 'B': b, f, r = map(int, t[1].split()); fixed[b], reintro[b] = f, r
    elif t[0] == 'R': REL = list(map(int, t[1].split()))
    elif t[0] == 'W': worlds.append(dict(T={}, E=[], I=[], X={}, A=[]))
    elif t[0] == 'T': b, c = map(int, t[1].split()); worlds[-1]['T'][b] = c
    elif t[0] == 'E': worlds[-1]['E'].append(t[1])
    elif t[0] == 'J': worlds[-1]['J'] = list(map(int, t[1].split()))
    elif t[0] == 'I': worlds[-1]['I'].append(t[1])
    elif t[0] == 'X': b, v = t[1].split(); worlds[-1]['X'][int(b)] = float(v)
    elif t[0] == 'A': worlds[-1]['A'].append(t[1])

def sym(off): return '<unknown>' if off < 0 or off >= MOD else names[bisect.bisect_right(syms, off) - 1]
def fingerprint(typ, fr):
    p = fr.split()
    if p and p[0] == 'N':
        base = int(p[1]); seq = [sym(int(x) - base) for x in p[2:]]; app = seq
    else:
        seq = [(int(a), b) for a, b in (x.split(':') for x in p)]; app = [fn[a] for a, _ in seq if a < APP]; seq = [fn[a] for a, _ in seq]
    use = app or seq; out = [x for i, x in enumerate(use) if i == 0 or use[i - 1] != x]
    return hashlib.sha1((typ + '\n' + '\n'.join(out)).encode()).hexdigest()

ok = True
for w, W in enumerate(worlds):
    seen = set(); by_min = defaultdict(list)
    for e in W['E']:
        head, fr = e.split(' | '); m, eid, rel, bug, u, typ = head.split(' '); by_min[int(m)].append((int(eid), int(rel), int(bug), float(u), typ, fr))
    issues = {}; order = []; alerts = []; est = defaultdict(float); dup = samp = cap = stored = 0; prev = 0; nr = 1
    for m in range(max(by_min) + 1):
        if nr < 4 and m == REL[nr]:
            for fp in order:
                I = issues[fp]
                maj = min(I['bugs'], key=lambda b: (-I['bugs'][b], b))
                if I['res'] < 0 and fixed[maj] == nr: I['res'] = nr
            nr += 1
        p = 1.0 if prev == 0 else min(1.0, TARGET / prev); arrived = acc = 0
        for eid, rel, bug, u, typ, fr in by_min.get(m, []):
            if eid in seen: dup += 1; continue
            seen.add(eid); arrived += 1
            if not u < p: samp += 1; continue
            if acc >= CAP: cap += 1; continue
            acc += 1; stored += 1; wt = 1.0 / p; est[bug] += wt
            fp = fingerprint(typ, fr)
            if fp not in issues:
                issues[fp] = dict(n=0, wt=0.0, bugs={}, res=-1, created=m, spike=-100000, hourly=[0.0] * (MIN // 60)); order.append(fp); alerts.append(f'{m} new {fp[:8]} bug {bug}')
            I = issues[fp]; I['n'] += 1; I['wt'] += wt; I['bugs'][bug] = I['bugs'].get(bug, 0) + 1
            if m < MIN: I['hourly'][m // 60] += wt
            if I['res'] >= 0 and rel >= I['res']: I['res'] = -1; alerts.append(f'{m} regression {fp[:8]} bug {bug} r{rel}')
        prev = arrived
        if m % 60 == 59 and m < MIN:
            h = m // 60
            for fp in order:
                I = issues[fp]
                if h - I['created'] // 60 < 24 or h - I['spike'] < 24: continue
                avg = sum(I['hourly'][h - 24:h]) / 24
                if I['hourly'][h] >= 100 and I['hourly'][h] > 10 * avg:
                    I['spike'] = h; maj = min(I['bugs'], key=lambda b: (-I['bugs'][b], b)); alerts.append(f'{m} spike {fp[:8]} bug {maj} {I["hourly"][h]:.0f}/h vs {avg:.1f}/h')
    print(f'world {w}:')
    def cmp(name, a, b):
        global ok; good = a == b; ok &= good; print(f'  {name}: {"equal" if good else "DIFFER"}', '' if good else (a, b))
    cmp('counters (issues, duplicates, sampled out, capped, stored)', [len(issues), dup, samp, cap, stored], W['J'])
    jis = [x.split(' ', 3) for x in W['I']]
    cmp(f'issues in creation order ({len(order)}): fingerprint, events, weighted count, events per bug',
        [(fp, issues[fp]['n'], issues[fp]['wt'], dict(sorted(issues[fp]['bugs'].items()))) for fp in order],
        [(a, int(b), float(c), {int(k): int(v) for k, v in (kv.split('=') for kv in d.strip('{}').split(', '))}) for a, b, c, d in jis])
    cmp('estimated crashes per bug (60, exact doubles)', [est[b] for b in range(60)], [W['X'][b] for b in range(60)])
    cmp(f'alerts ({len(alerts)}: new, regression, spike, with minutes)', alerts, W['A'])
    groups_of = defaultdict(set)
    for fp in order:
        for b in issues[fp]['bugs']: groups_of[b].add(fp)
    print(f'  bugs seen {len(groups_of)}, each in exactly one issue: {all(len(s) == 1 for s in groups_of.values())}; issues holding one bug: {sum(len(issues[f]["bugs"]) == 1 for f in order)}/{len(order)}')
    print(f'  estimated total {sum(est.values()):,.0f} vs true {sum(W["T"].values()):,}')
print('ALL EQUAL' if ok else 'SOMETHING DIFFERS')
```

Output:

```text
world 0:
  counters (issues, duplicates, sampled out, capped, stored): equal 
  issues in creation order (60): fingerprint, events, weighted count, events per bug: equal 
  estimated crashes per bug (60, exact doubles): equal 
  alerts (62: new, regression, spike, with minutes): equal 
  bugs seen 60, each in exactly one issue: True; issues holding one bug: 60/60
  estimated total 113,252 vs true 113,252
world 1:
  counters (issues, duplicates, sampled out, capped, stored): equal 
  issues in creation order (60): fingerprint, events, weighted count, events per bug: equal 
  estimated crashes per bug (60, exact doubles): equal 
  alerts (63: new, regression, spike, with minutes): equal 
  bugs seen 60, each in exactly one issue: True; issues holding one bug: 60/60
  estimated total 129,435 vs true 129,344
ALL EQUAL
```

- A second implementation, reading only the raw arrivals (with the random number each arrival drew for sampling) from the dump, got **the same 60 issues with the same fingerprints**, the same events and weighted counts per issue, the same estimated count per bug as an exact double, and **the same 62 and 63 alerts at the same minutes** in both worlds.
- It uses `bisect` for symbols and `hashlib` for SHA-1, so the native symbol lookup and the hashing were checked by different code, not only the grouping logic.

## 10. Deep dive: ingest, quotas, sampling and spike protection
> **In one line:** protect the system and every customer at the edge: fixed quotas per plan, rate limits per project and key, and when a burst comes, sample with weights so the counts stay right and the rest of the month's quota survives.

- **Quotas** (events per month per plan) and **rate limits** (events per minute per project or key) are checked at the edge from in-memory counters, synced across edge nodes every few seconds. An exact global counter on every event would be the bottleneck.
- **What to do with the excess:**
  - Reject with 429 and `Retry-After`: simple, but the customer loses visibility exactly when their app is on fire.
  - **Sample:** keep a fraction p, store each kept event with weight 1/p. The simulation sets p for each minute from the previous minute's arrivals (`p = min(1, 60 / previous)`), and a hard cap of 100 a minute catches the first minute of a burst before the estimate catches up (27 events).
  - **Spike protection:** in hosted products, a cap on how much of the monthly quota a single burst may use; without it, one bad release eats the whole month in an hour and every later error is dropped.
- **Weights must reach every count.** Issue counts, graphs, alert thresholds and "users affected" must all use weights; one place that counts rows instead (`NO_SAMPLE_WEIGHTS`) makes the spike look half as big as it was.
- **Sample by issue, not only by project:** a new issue's first events should always be kept (an unknown bug matters more than the 10,000th copy of a known one). Dynamic sampling in some products keeps rare and new events at higher rates for that reason.
- **Deduplication** by event id needs only a recent window (retries arrive within minutes): a set per partition with a TTL, or a Bloom filter with a small false-positive rate. In Java a `HashSet` took about 100–140 ns per id (section 11).
- **SDK side:** write the crash to disk first (the process is dying), send on the next launch, cap the queue, back off on 429, and send the counts of what was dropped.

## 11. Deep dive: the costs, timed
```java
import java.util.*;

// Times the pieces of CrashSim's pipeline on JDK 21 (best of several rounds inside one run).
public class CrashBench {
    public static void main(String[] args) {
        CrashSim.buildWorld();
        int[] tc = new int[CrashSim.BUGS];
        List<CrashSim.Arrival>[] at = CrashSim.generate(false, 1071, tc);
        List<CrashSim.Event> ev = new ArrayList<>();
        for (List<CrashSim.Arrival> l : at) for (CrashSim.Arrival a : l) if (ev.size() < 20_000) ev.add(a.e());
        long sink = 0;
        double fp = Double.MAX_VALUE;
        for (int round = 0; round < 7; round++) {
            long t = System.nanoTime();
            for (CrashSim.Event e : ev) sink += CrashSim.fingerprint(e, CrashSim.V.CORRECT).charAt(0);
            fp = Math.min(fp, (System.nanoTime() - t) / 1e3 / ev.size());
        }
        String s = "java.lang.IndexOutOfBoundsException\n" + "com.acme.shop.cart.CartService.total\n".repeat(10);
        double sh = Double.MAX_VALUE;
        for (int round = 0; round < 7; round++) {
            long t = System.nanoTime();
            for (int i = 0; i < 20_000; i++) sink += CrashSim.sha1(s).charAt(1);
            sh = Math.min(sh, (System.nanoTime() - t) / 1e3 / 20_000);
        }
        SplittableRandom r = new SplittableRandom(1);
        long[] offs = new long[1_000_000]; for (int i = 0; i < offs.length; i++) offs[i] = r.nextLong(CrashSim.modSize);
        double sy = Double.MAX_VALUE;
        for (int round = 0; round < 7; round++) {
            long t = System.nanoTime();
            for (long o : offs) sink += CrashSim.symbolicate(o).length();
            sy = Math.min(sy, (System.nanoTime() - t) / (double) offs.length);
        }
        double dd = Double.MAX_VALUE;
        for (int round = 0; round < 7; round++) {
            HashSet<Long> seen = new HashSet<>(); long t = System.nanoTime();
            for (int i = 0; i < 1_000_000; i++) if (!seen.add((long) i * 2_654_435_761L)) sink++;
            dd = Math.min(dd, (System.nanoTime() - t) / 1e6);
        }
        int arrivals = 0; for (List<CrashSim.Arrival> l : at) arrivals += l.size();
        double in = Double.MAX_VALUE;
        for (int round = 0; round < 5; round++) {
            long t = System.nanoTime(); CrashSim.Result res = CrashSim.ingest(at, tc, CrashSim.V.CORRECT, false); sink += res.stored;
            in = Math.min(in, (System.nanoTime() - t) / 1e6);
        }
        System.out.printf("normalise + fingerprint one event (avg over %,d events): %.2f us%n", ev.size(), fp);
        System.out.printf("SHA-1 of a %d-character key: %.2f us%n", s.length(), sh);
        System.out.printf("symbolicate one native frame (binary search over %,d symbols): %.0f ns%n", CrashSim.NSYM, sy);
        System.out.printf("dedup: 1,000,000 new event ids into a HashSet: %.0f ms (%.0f ns each)%n", dd, dd * 1e6 / 1e6);
        System.out.printf("whole steady week through the pipeline (%,d arrivals): %.0f ms (%.1f us per arrival)%n", arrivals, in, in * 1e3 / arrivals);
        System.out.println("(checksum " + (sink % 7) + ")");
    }
}
```

Real output (JDK 21):

```text
normalise + fingerprint one event (avg over 20,000 events): 0.69 us
SHA-1 of a 406-character key: 0.33 us
symbolicate one native frame (binary search over 5,000 symbols): 58 ns
dedup: 1,000,000 new event ids into a HashSet: 104 ms (104 ns each)
whole steady week through the pipeline (116,685 arrivals): 182 ms (1.6 us per arrival)
(checksum 2)
```

- Normalising and fingerprinting one event takes **0.69–0.82 µs**; SHA-1 of a 406-character key alone takes **0.32–0.36 µs**. At 23,000 events a second that is a few percent of one core: the real cost is parsing the JSON and writing the event, not grouping.
- One symbol lookup takes **58–61 ns** once the table is in memory. Loading and parsing a debug file takes far longer (hundreds of milliseconds for a big one, my estimate), which is why symbolicators cache parsed files.
- Deduplicating a million ids in a `HashSet<Long>` took **100–138 ms**. Boxed `Long`s cost memory too; a production set would use a primitive set or a Bloom filter, with a time window.
- The whole steady week (116,685 arrivals) went through the in-memory pipeline in **107–207 ms**, **0.90–1.80 µs per arrival**: one core could group roughly half a million to a million events a second, once they are parsed.

## 12. Deep dive: regressions, releases and "resolved"
- **"Resolve in next release"** records the release the fix ships in. The issue becomes a regression only if an event comes **from that release or a later one**. Releases must be ordered (semantic versions or the order they were created), so the system must know each release.
- **Old devices keep crashing:** mobile users upgrade over days or weeks. In the simulation, after each release the old versions kept sending crashes for the bugs that release fixed; reopening on any new event (`REOPEN_ON_ANY_RELEASE`) raised **13 false regressions**. Web apps upgrade almost at once, so the problem is mostly mobile and desktop.
- **"Resolved" without a release** (just "it's fixed now") has to fall back to time: reopen on events after the resolve time, which suffers the same false alarms. Prefer releases.
- **Merges break resolution:** with `TOP_APP_FRAME_ONLY`, the merged issue was resolved because its majority bug was fixed, and the other bug's crashes reopened it.
- **Suspect commits:** with commits attached to releases, the frames' files can be matched to recent commits to suggest who broke it.

## 13. Failures
| Failure | What happens | Mitigation |
|---|---|---|
| Edge overloaded by one customer | 429s for everyone if limits are global | per-project limits at the edge, sampling, spike protection |
| Kafka lag | alerts late, issue list stale | autoscale workers by lag; alert on lag; keep new-issue detection on a fast path |
| Symbolicator slow or debug file missing | frames stay as addresses: grouping by address splits or merges | group by module + offset when names are missing; reprocess events when the file arrives |
| Issue DB down | can't get-or-create issues | buffer in Kafka; workers retry; the fingerprint cache serves known issues |
| Duplicate processing after a worker crash | double counts | dedup by event id (idempotent consumers) |
| Grouping algorithm change | every bug gets a new issue | versioned grouping; map new hashes to old issues during transition |
| PII in events | compliance incident | scrub at the edge (and in the SDK) with default rules for passwords, tokens, cards |
| A region down | events from that region lost | SDKs retry from disk; edges in several regions; data-residency regions for EU customers |

## 14. Java built-ins used today, explained
| Built-in | What it does | Used for |
|---|---|---|
| `MessageDigest.getInstance("SHA-1")` | a thread-unsafe digest object; `digest(bytes)` returns 20 bytes | fingerprints |
| `HexFormat.of().formatHex(bytes)` | bytes to lowercase hex (Java 17+) | printing fingerprints |
| `SplittableRandom(seed)` | a fast seeded generator; same seed, same sequence | every random choice, so runs are identical |
| `LinkedHashMap` | a map that iterates in insertion order | issues in creation order, so output is deterministic |
| `TreeMap` | a sorted map; `toString` prints `{k=v, …}` in key order | events per bug in an issue |
| `HashSet<Long>` | hash set of boxed longs | the dedup set |
| `record` | an immutable data class with `equals`, `hashCode` and accessors | `Event`, `Arrival` |
| `String.format("%,d")` | thousands separators | readable output |

## 15. Common mistakes
- Line numbers, file paths with build directories, memory addresses or object ids in the fingerprint.
- The exception message in the fingerprint without stripping ids and numbers.
- Treating framework frames as part of the bug; or the opposite, a helper that's in every stack trace kept as the only frame.
- Symbolicating absolute addresses instead of offsets from the library's load address, or with the wrong build's debug file.
- Counting stored rows instead of weights after sampling; showing sampled numbers without saying so.
- Reopening resolved issues because devices on old versions still crash.
- No deduplication by event id, so retries count twice.
- One global rate limit, so one customer's spike drops everyone's events.
- Changing the grouping algorithm in place, creating a new issue for every known bug.

## 16. Every-corner checklist
- [ ] Event id from the SDK; dedup window longer than the SDK's retry window.
- [ ] Fingerprint: type + in-app function names; recursion collapsed; no lines, no message, no addresses; fallback when nothing is in-app.
- [ ] Symbolication: relative offsets, the right debug file by debug id; reprocessing when files arrive late.
- [ ] Get-or-create issue idempotent (unique constraint).
- [ ] Sampling weights in every count, graph and alert threshold; dropped counts reported.
- [ ] Quotas, rate limits and spike protection per project at the edge.
- [ ] "Resolved in release" reopens only for that release or later; releases ordered.
- [ ] Alerts: new issue once, regression once per reopen, spikes against a baseline with a minimum count and a cool-down.
- [ ] PII scrubbing in SDK and edge; retention and residency.
- [ ] Grouping version stored on each issue.

## 17. Interview questions with answers
1. **How do you group errors?** Fingerprint the exception type plus the in-app frames' function names, collapse recursion, ignore line numbers and messages; fall back to all frames or the normalised message. Allow custom fingerprint rules.
2. **Why not include line numbers?** They change with unrelated edits, so every release splits every bug into a new issue; in the simulation that made 158 issues for 60 bugs and lost both regressions.
3. **How does symbolication work?** CI uploads debug files keyed by build id; at processing time each address minus the library's load address is looked up in the symbol table (binary search); minified JS and R8 use source maps and mapping files.
4. **One customer sends 300× their usual volume. What happens?** The edge rate-limits that project and samples with weights; other projects are untouched; counts stay right because each kept event carries 1/p; spike protection keeps the monthly quota from being used up.
5. **How do you avoid double counting?** The SDK assigns an event id and retries with the same id; the pipeline drops ids seen in a recent window.
6. **How do you detect regressions?** Store the release an issue was resolved in; an event from that release or later reopens it; older releases don't.
7. **How do you alert on spikes?** Compare the last hour's weighted count with the trailing 24-hour average, with a minimum count and a cool-down; the simulation alerted once, at 7,544 an hour against 17.4.
8. **Where do events live?** A columnar store partitioned by project and time for search and aggregation; issue metadata in a relational DB; hourly counters for lists and graphs.
9. **What if the debug file arrives after the crashes?** Store the raw event, group by module + offset meanwhile, and reprocess when the file arrives (which may move events to the right issue).
10. **What breaks when you change the grouping algorithm?** Every fingerprint; version it and map new hashes to existing issues.

## 18. Scenario-based questions
1. **"After our last release, every crash shows up as a new issue."** Something release-specific entered the fingerprint: line numbers, a build path, or obfuscated names because the new mapping file wasn't uploaded. Check which frames differ between an old and a new event of the same bug.
2. **"We have 40,000 issues and most have one event."** The message (with ids) or addresses are in the fingerprint, or nothing is marked in-app so each unique framework path groups separately. Fix the rules and merge.
3. **"Two very different crashes are in one issue."** A shared helper or a too-short in-app trace: mark the helper as not grouping-relevant, or add a frame; split the issue.
4. **"Our dashboards show half the crashes the store shows."** Some query counts rows instead of weights, or rate-limited events are not reported. Make every aggregation use weights and show the dropped counts.
5. **"We resolved 30 issues in 5.2.0 and got 30 regression alerts the next day."** The regression check isn't release-aware, or the issues were resolved without a release; the alerts come from users still on 5.1.
6. **"A customer's app went into a crash loop and our ingest latency rose for everyone."** Their traffic wasn't limited before the expensive steps; move limits and sampling to the edge, per project, and give big projects their own Kafka partitions.

## 19. Practice tasks and quick revision
**Practice:** [day-107-practice-problems.md](day-107-practice-problems.md) has 3 estimates, 3 design questions with model answers, and 6 Java problems: normalising and fingerprinting a stack trace, native symbolication, deduplication with a time window, weighted sampling with a cap, release-aware regressions, and spike alerts.

**Tasks:**
1. Add "users affected" per issue with a HyperLogLog and compare it with the exact count.
2. Add a message-only event type (no stack) and group it by the message with numbers and ids replaced by placeholders.
3. Keep every event of a new issue for its first hour regardless of sampling, and measure the effect on count error.
4. Add a missing debug file for release r2 that arrives a day late, and reprocess the affected events.
5. Add fingerprint rules: a list of (match, fingerprint) pairs applied before the default.

**Quick revision:**
- Fingerprint = hash(type + in-app function names, recursion collapsed); no lines, messages, addresses or framework frames.
- Symbolicate with offsets from the load address; debug files keyed by build id.
- Splits are noise; merges hide bugs and make false regressions.
- Event ids from the SDK make retries harmless.
- Sample with weights at the edge, per project; every count uses weights.
- Reopen only for crashes from the fixed release or later.
