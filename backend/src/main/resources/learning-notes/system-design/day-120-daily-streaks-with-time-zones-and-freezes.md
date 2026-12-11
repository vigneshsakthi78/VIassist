# System Design Day 120: Daily Streaks with Time Zones, Freezes and Late Offline Lessons, like Duolingo, LeetCode or a Fitness App (a "day" is the user's **local date**, taken from the time zone the phone stamped on the lesson; a lesson done offline and synced hours later still counts for the day it was done, so the service must **re-decide past dates** when it arrives; a missed day eats a **streak freeze** if the user has one; duplicates are dropped by **event id**, and lessons stamped in the future or arriving more than 72 hours late are refused; a **rollover job** wakes every 15 minutes and closes the day only for the **time-zone buckets** whose midnight just passed, and "today" never moves backwards when a user flies west)

**Goal:**
- Design the system end to end: the **app** sends "lesson done" messages (sometimes late, sometimes twice); the **streak service** turns them into active dates and a streak; a **rollover job** decides each finished day per time zone; the app shows "🔥 37" and a **reminder** goes out at 8 PM local time if today's lesson isn't done.
- Understand the core rules: a streak is a **pure function** of two things, the set of active local dates and "today"; the service keeps a fast incremental copy of it, and the program checks that copy against a from-scratch recomputation for **every user every 6 hours** (section 9).
- Know the trade-offs: the phone's time zone vs the profile's vs UTC; repairing past days vs "late is lost"; a job per time-zone bucket vs scanning everyone vs deciding lazily on read; how long to accept late lessons.
- Know the numbers: 100,000,000 users, 40,000,000 active a day, **100 million lesson messages a day** (9,259 a second at peak); **30 million users** cross midnight at the same moment when India's day ends (18:30 UTC); a bucket index reads **96× fewer rows** than scanning everyone every 15 minutes; a year of active days is **46 bytes a user** as a bitmap.
- Ready for: "Design Duolingo streaks", "Whose day is it? Time zones and midnight", "A lesson done offline on a flight: does it count?", "How do you send a reminder at 8 PM local time to 14 million people?", "What if a user changes time zone?".

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK. The box has 8 CPUs and may be shared with other programs.
- No real streak product was involved:
  - The rules (one lesson makes a day, a freeze earned every 7th streak day with at most 2 held, the 72-hour and 5-minute limits, "today never goes back") are **my own example rules**. What I say about real apps (Duolingo, LeetCode, fitness apps), push services and databases is **from memory**, not checked on the box.
  - The sizes in the estimates are my assumptions (100,000,000 users, 40% active, 30% of users in India, 5,000 writes a second per shard); I didn't check any of them.
- `StrEst` and `StrSim` print the same output every run: the same md5 on 6 runs (`bd2ee1de` and `af19065b`), and the pasted outputs are a 7th run.
- **The simulation (`StrSim`), with its checks:** **2,000 users** over **120 days**, with 11 home time zones (India +5:30, New York −5:00, Los Angeles −8:00, London 0:00, Paris +1:00, Tokyo +9:00, Kathmandu +5:45, Newfoundland −3:30, Sydney +10:00, Hawaii −10:00, Singapore +8:00; India fills 4 of the 14 slots a user is drawn from, so it is the biggest bucket), in two worlds:
  - **Normal:** 90% of messages arrive within 2 minutes, 8% within 10 hours, 2% between 10 hours and 4 days (some too late); 3% are sent twice; 1% of phones have a clock that is 6 minutes to 10 hours fast; 5% of users travel once (out and back, 3–15 days, to another of the 14 zones).
  - **Messy:** 70% / 20% / 10% (up to about 5 days late), 10% sent twice, 3% fast clocks, 25% of users travel.
  - **The check:** every 6 hours (every user, 992,000 readings per world) the app's reading `(streak, freezes)` must equal a **truth** that never looks at the system: it takes every message that has arrived and passes the two clock rules, builds the set of active dates, works out "today", and walks every date from the start (section 8's rules), from scratch.
  - **An independent check:** `xcheck.py` reads the dumped messages and every daily reading, and recomputes them in Python with a **different method** (runs of active dates, and gaps that eat freezes), section 9.
  - **10 planted bugs** must each fail the check.
- **What I changed after a run:**
  - The first full run passed in both worlds (0 mismatches), but one planted bug was poor: `LATE_NO_REPAIR` (mark the late date active but don't re-decide anything) gave **exactly** the same counts as `LATE_DROPPED`, because with no re-deciding the late mark changes nothing, so it tested nothing new. I replaced it with `REPAIR_ONE_DAY` (re-decide only the late date, not the dates after it), which fails differently.
  - I improved the **demo** only: Ravi now does a lesson on day 10 before his flight, so the demo shows a streak surviving a time-zone change (in the first version it showed a reset that had nothing to do with the flight).
  - **The checker:** I made sure `xcheck.py` can fail: with its freeze cap set to 3 instead of 2 it reports 25,248 and 20,338 differing readings; with the real rule, 0.
  - **Honest weak spots:** `TODAY_GOES_BACK` is caught **only in the messy world, on 2 readings**: it matters only when a user did today's lesson and then flew west on the same day, which is rare. `PROFILE_TZ_FOR_EVENTS` is caught on only 82 readings (1 user) in the normal world, where only 83 users travel.

**What you'll be able to do after this:**
- Design any "did the user do it today?" feature: streaks, daily goals, attendance, habit trackers, "log in 7 days in a row" rewards, daily step targets.
- Explain exactly whose "day" counts, and why UTC dates and server arrival times are both wrong.
- Build a job that runs "at midnight" for users in 38 time zones, and a read path that is right even if the job is late.

---

## 1. The problem
Ravi lives in New York. He does a Spanish lesson at **11:30 PM** on Tuesday. In UTC that is already **04:30 on Wednesday**, so a server that uses UTC dates says he did nothing on Tuesday, two lessons on Wednesday, and breaks his streak. The next week he does a lesson on a flight with no internet at 10 PM; the phone syncs it at 9 AM the next morning, after the server has already decided that "yesterday was missed" and reset his streak to 0. Then he flies to Chennai, and his "today" jumps 10½ hours forward. Each of these is a real complaint pattern for streak apps (from memory). Users care a lot: a 400-day streak lost to a time-zone bug is a support ticket, a bad review and sometimes a lost subscriber.

**The job:** count a day exactly when the user did a lesson on that day **in their own life**, decide days in 38 time zones at the right moment, accept honest late lessons, refuse cheats, and do it for 100 million users.

## 2. Key definitions
| Word | Meaning |
|---|---|
| **Streak** | how many days in a row (counting frozen days as kept) the user has done at least one lesson |
| **Instant** | one moment in time, the same everywhere; here, minutes since day 0 00:00 UTC (Java: `Instant`) |
| **Offset** | how far a time zone is ahead of UTC, in minutes: India `+330`, New York `−300` (Java: `ZoneOffset`) |
| **Local date** | the calendar date on the user's wall clock: `floorDiv(instant + offset, 1440)` |
| **Stamp** | the instant and offset the **phone** writes on a lesson when it is done (not when it is sent) |
| **Arrival** | the instant the server receives the message |
| **Active date** | a local date with at least one accepted lesson |
| **Decide (close) a date** | the date is over: if active, streak + 1; if not, use a freeze or reset to 0 |
| **Streak freeze** | a token that covers one missed day; here earned on every 7th streak day, at most 2 held (my rule) |
| **Today** | the highest local date the user has reached in their **profile** time zone; it never goes back |
| **Late lesson** | a lesson whose date has already been decided; it **repairs** that date and every date after it |
| **Rollover job** | runs every 15 minutes and decides yesterday for every user whose local midnight just passed |
| **Time-zone bucket** | the users grouped by their current offset, so the job finds "whose midnight is now" without scanning everyone |
| **Event id** | a unique id the phone gives each lesson, so a re-sent copy is dropped |

## 3. Step 1: requirements
**Functional:**
- Record lessons; show the streak, the freezes, and whether today is done.
- A day counts if at least one lesson was done on that local date, in the time zone the phone was in.
- Missed day: use a freeze (streak kept), else reset to 0.
- Late lessons (offline, bad network) up to 72 hours old still count and repair the streak. Older ones are refused (an anti-cheat rule; my choice).
- Lessons stamped more than 5 minutes in the future are refused (a fast phone clock or a cheat).
- Time-zone changes (travel) must never steal a day; "today" never goes back.
- An 8 PM local "your streak is at risk" reminder, once per user per date.

**Non-functional:**
- 100,000,000 users; reading the streak is on every app open, so fast (one row).
- Correct to the day for every user; the same answer from the app, the reminder and the leaderboard.
- Safe against duplicates, retries and a rollover job that runs late, twice, or not at all.

**Out of scope:** leaderboards and friends' streaks (they read the same number), payments for freezes, the lesson content itself.

## 4. Step 2: estimates
```java
// Back-of-the-envelope numbers for a daily-streak service (all inputs are my assumptions, printed first)
public class StrEst {
    public static void main(String[] args) {
        long users = 100_000_000L; double dauShare = 0.40, lessonsPerActive = 2.5, peakX = 8, india = 0.30, streakShare = 0.35, doneBy8pm = 0.60, lateShare = 0.03;
        long perShard = 5_000, evBytes = 200;
        System.out.printf("Inputs: %,d users, %.0f%% active a day, %.1f lessons each, peak %.0fx, biggest zone (India) %.0f%% of users, %d writes/s per shard%n", users, dauShare * 100, lessonsPerActive, peakX, india * 100, perShard);
        long dau = Math.round(users * dauShare), lessons = Math.round(dau * lessonsPerActive);
        System.out.printf("Lessons: %,d active users, %,d lesson messages a day = %,d/s average, %,d/s at peak; %,d GB a day of raw messages at %d bytes%n", dau, lessons, lessons / 86_400, Math.round(lessons / 86_400.0 * peakX), lessons * evBytes / 1_000_000_000L, evBytes);
        long rowsYear = dau * 365, rowBytes = 16, bitmap = (366 + 7) / 8;
        System.out.printf("Active days: one row per (user, date) = %,d rows a year (%,d GB at %d bytes); one 366-bit bitmap per user per year = %d bytes, %,d MB for all users%n", rowsYear, rowsYear * rowBytes / 1_000_000_000L, rowBytes, bitmap, users * bitmap / 1_000_000L);
        long stateBytes = 64;
        System.out.printf("Streak state (streak, freezes, last decided date, zone, today): %,d MB at %d bytes a user%n", users * stateBytes / 1_000_000L, stateBytes);
        long bucketUsers = Math.round(users * india); long oneShard = bucketUsers / perShard; long shards10 = (long) Math.ceil(bucketUsers / (perShard * 600.0));
        System.out.printf("Rollover at India's midnight (18:30 UTC): %,d users to decide; one shard %,d s (%.1f h); shards to finish in 10 minutes: %d%n", bucketUsers, oneShard, oneShard / 3600.0, shards10);
        long scanAll = users * 96, viaBuckets = users;
        System.out.printf("Finding whose midnight it is: scan every user every 15 minutes = %,d row reads a day; a zone-bucket index = %,d (%dx fewer)%n", scanAll, viaBuckets, scanAll / viaBuckets);
        long atRisk = Math.round(users * streakShare * (1 - doneBy8pm)), indiaHour = Math.round(atRisk * india);
        System.out.printf("8 PM 'streak at risk' pushes: %,d a day; India's hour alone %,d = %,d/s if sent within that hour%n", atRisk, indiaHour, indiaHour / 3600);
        long late = Math.round(lessons * lateShare);
        System.out.printf("Late lessons (date already decided, %.0f%%): %,d a day; each re-decides at most 4 dates (72 h limit) = at most %,d state rewrites%n", lateShare * 100, late, late * 4);
    }
}
```

Real output (JDK 21):

```text
Inputs: 100,000,000 users, 40% active a day, 2.5 lessons each, peak 8x, biggest zone (India) 30% of users, 5000 writes/s per shard
Lessons: 40,000,000 active users, 100,000,000 lesson messages a day = 1,157/s average, 9,259/s at peak; 20 GB a day of raw messages at 200 bytes
Active days: one row per (user, date) = 14,600,000,000 rows a year (233 GB at 16 bytes); one 366-bit bitmap per user per year = 46 bytes, 4,600 MB for all users
Streak state (streak, freezes, last decided date, zone, today): 6,400 MB at 64 bytes a user
Rollover at India's midnight (18:30 UTC): 30,000,000 users to decide; one shard 6,000 s (1.7 h); shards to finish in 10 minutes: 10
Finding whose midnight it is: scan every user every 15 minutes = 9,600,000,000 row reads a day; a zone-bucket index = 100,000,000 (96x fewer)
8 PM 'streak at risk' pushes: 14,000,000 a day; India's hour alone 4,200,000 = 1,166/s if sent within that hour
Late lessons (date already decided, 3%): 3,000,000 a day; each re-decides at most 4 dates (72 h limit) = at most 12,000,000 state rewrites
```

- **Lesson traffic is small:** about 1,200 a second on average and 9,300 at peak. Any key-value or SQL store sharded by user can take it.
- **The bursts are at midnight:** 30 million users finish their day at the same instant when India's midnight comes. Ten shards at 5,000 writes a second finish that in 10 minutes. But the read path never waits for the job (section 12), so a slow job only delays reminders and emails.
- **Finding whose midnight it is:** a bucket per offset turns a 100-million-row scan every 15 minutes into reading only the users whose midnight it is: 96× fewer rows a day.
- **Storage is tiny:** a year of active days fits in a 46-byte bitmap per user (4.6 GB for everyone). Row-per-day would be 233 GB a year; still fine, but the bitmap makes "walk the last N days" one read.
- **Late lessons are cheap:** 3 million a day, each re-deciding at most about 4 dates, because of the 72-hour limit. Without a limit, one lesson from last year could force re-deciding 365 dates.

## 5. Step 3: the API
| Call | Who | What |
|---|---|---|
| `POST /users/{id}/lessons` | app | `{eventId, doneAt (instant), offset}` → the new reading; the event id makes a re-send harmless |
| `GET /users/{id}/streak` | app | `{streak, freezes, todayDone, today}`; decides any undecided past dates first |
| `PUT /users/{id}/zone` | app | `{offset or zone id}`: the profile zone, sent when the phone's zone changes |
| `POST /internal/rollover?at=` | scheduler | decide yesterday for the buckets whose midnight is `at`; safe to run any number of times |
| `POST /internal/reminders?at=` | scheduler | buckets where it is 20:00: users with a streak, today not done, no reminder yet for this date |

- **The phone sends `doneAt` and `offset`, not a date.** The server computes the date with one rule, so a buggy phone can't invent dates, and the rule can be changed in one place.
- **`eventId` is made by the phone once** when the lesson finishes, and reused on every retry.

## 6. Step 4: the data model
- **users:** `id`, `profile_offset` (or a zone id like `Asia/Kolkata`), `today` (the high-water local date), `decided_through` (last decided date), `streak` and `freezes` **as of** `decided_through`, `bucket` (indexed).
- **active_days:** a bitmap per user per year (or rows `(user, date)`), plus a lesson count per date if the product wants "3 lessons today".
- **day_results** (for repairs): `(user, date) → (streak, freezes)` after deciding that date, kept for the last few days only (the 72-hour window plus a margin); a repair starts from the day before the late date.
- **seen_events:** `event_id` unique, kept a little longer than the 72-hour window (older copies are refused by the age rule anyway).
- **reminders_sent:** `(user, date)` unique, so a job that runs twice sends once.

## 7. Step 5: the high-level design
```text
 app --lesson {eventId, doneAt, offset}--> [API] --> [streak service] --dedup by eventId, age rules, date = floorDiv(doneAt+offset)-->
        active_days (set bit) ; if date <= decided_through: re-decide date..decided_through from day_results  (all in one row lock)
 app --GET streak--> [streak service] --decide any dates before today (lazy) --> users row
 scheduler every 15 min --> [rollover workers] --buckets with (t + offset) mod 1440 == 0--> decide yesterday --> users / day_results
 scheduler every 15 min --> [reminder workers] --buckets where it is 20:00, today not done--> reminders_sent (unique) --> push service
```
- **One user at a time:** every change for a user (lesson, decide, repair, zone change) takes that user's row lock or uses a version check, so a late lesson and the rollover job can't overwrite each other.
- **The job is a helper, not the source of truth:** reads decide any missing dates themselves. If the job stops for an hour, readings are still right; only reminders are late.
- **Partition by user id;** the bucket index is per partition, so each rollover worker reads only its own users.

## 8. Deep dive: the rules
**A lesson message `(eventId, stamp, offset)` arriving at `arrival`:**
1. If `arrival − stamp > 72 h`: refuse (too old). If `stamp − arrival > 5 min`: refuse (future stamp).
2. If `eventId` was seen: drop it (a duplicate). Only accepted messages are remembered, so a copy that arrives later and passes the rules still counts.
3. `date = floorDiv(stamp + offset, 1440)` using the **phone's** offset at the time of the lesson.
4. Mark `date` active. If `date <= decided_through`, the date was already decided: **re-decide every date from `date` to `decided_through`**, starting from the stored result of `date − 1`.

**Deciding date `d`,** from the result `(s, f)` of `d − 1`:
- active: `s = s + 1`; if `s % 7 == 0` and `f < 2`: `f = f + 1` (a freeze earned);
- not active and `f > 0`: `f = f − 1` (frozen; `s` kept);
- otherwise: `s = 0`.

**Today:** `today = max(today, floorDiv(now + profileOffset, 1440))`. It never goes back, so flying west can't re-open a decided date or make a date count twice.

**The reading:** decide every date before `today` (lazily), then `streak = s(decided_through) + (today is active ? 1 : 0)`, `freezes = f(decided_through)`. Today never breaks a streak: it isn't over yet.

**Why this is a pure function:** given the set of active dates and `today`, the reading is fixed. That is what makes late lessons and reruns safe: re-deciding gives the same answer every time, and the truth in the simulation can recompute it from scratch.

## 9. The simulation: two worlds and ten planted bugs
`StrSim` runs the demo, both worlds with every check, then reruns both worlds with each planted bug. `java StrSim /tmp/s120dump.txt` also writes every message, every zone change and every daily reading for `xcheck.py`.

```java
import java.io.*;
import java.util.*;
// Daily streaks: lessons stamped with the device's time zone, late offline syncs, duplicates, bad clocks, travel, freezes,
// a rollover job per time-zone bucket every 15 minutes; checked against a truth recomputed from scratch at every check
public class StrSim {
    enum Bug { NONE, UTC_DAY, PROFILE_TZ_FOR_EVENTS, STREAK_PER_LESSON, LATE_DROPPED, REPAIR_ONE_DAY, NO_AGE_LIMIT, FUTURE_ACCEPTED, ROLLOVER_UTC, FREEZE_NO_CAP, TODAY_GOES_BACK }
    static Bug BUG = Bug.NONE;
    static final int DAYS = 120, MAXAGE = 72 * 60, SKEW = 5, CAP = 2, B = 8;          // dates are stored at index date + B
    static final int[] HOME = {330, 330, 330, 330, -300, -480, 0, 60, 540, 345, -210, 600, -600, 480};
    // ---------- the system ----------
    static class U { int off, hw, ct, start; BitSet act = new BitSet(); int[] cnt = new int[DAYS + 3 * B]; int[] sAfter = new int[DAYS + 3 * B], fAfter = new int[DAYS + 3 * B]; }
    static U[] us; static Set<Long> seen; static Map<Integer, List<Integer>> bucket; static long dupes, old, fut, late, repairDays;
    static int day(long t, int off) { return (int) Math.floorDiv(t + off, 1440); }
    static void newUser(int u, int off) { U x = new U(); x.off = off; x.hw = day(0, off); x.ct = x.hw - 1; x.start = x.ct; us[u] = x; bucket.computeIfAbsent(off, k -> new ArrayList<>()).add(u); }
    static void close(U x, int d) {                               // decide date d from the state after d - 1
        int s = d - 1 <= x.start ? 0 : x.sAfter[d - 1 + B], f = d - 1 <= x.start ? 0 : x.fAfter[d - 1 + B];
        if (x.act.get(d + B)) { s += BUG == Bug.STREAK_PER_LESSON ? x.cnt[d + B] : 1; if (s % 7 == 0 && (f < CAP || BUG == Bug.FREEZE_NO_CAP)) f++; }
        else if (f > 0) f--; else s = 0;
        x.sAfter[d + B] = s; x.fAfter[d + B] = f;
    }
    static void closeUpTo(U x, int last) { while (x.ct < last) { x.ct++; close(x, x.ct); } }
    static void lesson(int u, long id, long arrival, long stamp, int devOff) {
        U x = us[u];
        if (arrival - stamp > MAXAGE && BUG != Bug.NO_AGE_LIMIT) { old++; return; }
        if (stamp - arrival > SKEW && BUG != Bug.FUTURE_ACCEPTED) { fut++; return; }
        if (!seen.add(id)) { dupes++; return; }
        int d = BUG == Bug.UTC_DAY ? day(stamp, 0) : day(stamp, BUG == Bug.PROFILE_TZ_FOR_EVENTS ? x.off : devOff);
        if (d + B < 0) return;
        x.cnt[d + B]++;
        if (d <= x.ct) {                                         // late: that date was already decided
            if (BUG == Bug.LATE_DROPPED) return;
            late++; boolean was = x.act.get(d + B); x.act.set(d + B);
            if (was && BUG != Bug.STREAK_PER_LESSON) return;                 // that date already counted: nothing changes
            int last = BUG == Bug.REPAIR_ONE_DAY ? d : x.ct;
            for (int e = d; e <= last; e++) { close(x, e); repairDays++; }   // repair from d to the last closed date
        } else x.act.set(d + B);
    }
    static void today(U x, long t) { int td = day(t, x.off); x.hw = BUG == Bug.TODAY_GOES_BACK ? td : Math.max(x.hw, td); }
    static void tzChange(int u, long t, int off) { U x = us[u]; today(x, t); bucket.get(x.off).remove((Integer) u); x.off = off; bucket.computeIfAbsent(off, k -> new ArrayList<>()).add(u); today(x, t); }
    static void job(long t) {                                    // every 15 min: the buckets whose local midnight is now
        if (BUG == Bug.ROLLOVER_UTC) { if (t % 1440 == 0) for (U x : us) { today(x, t); closeUpTo(x, (int) (t / 1440) - 1); } return; }
        for (var e : bucket.entrySet()) if (Math.floorMod(t + e.getKey(), 1440) == 0) for (int u : e.getValue()) { today(us[u], t); closeUpTo(us[u], us[u].hw - 1); }
    }
    static int[] read(int u, long t) {                           // the app's view: lazy close, then yesterday's streak + today
        U x = us[u]; today(x, t); closeUpTo(x, x.hw - 1);
        int s = x.ct <= x.start ? 0 : x.sAfter[x.ct + B], f = x.ct <= x.start ? 0 : x.fAfter[x.ct + B];
        return new int[]{s + (x.hw > x.ct && x.act.get(x.hw + B) ? 1 : 0), f};
    }
    // ---------- the world ----------
    record Ev(long arrival, int seq, int user, long id, long stamp, int off, boolean tz) {}
    static List<Ev> world(boolean messy, long seed, int users) {
        Random r = new Random(seed); List<Ev> ev = new ArrayList<>(); int seq = 0; long id = 0;
        for (int u = 0; u < users; u++) {
            int home = HOME[r.nextInt(HOME.length)]; double p = 0.3 + 0.67 * r.nextDouble();
            long a = -1, b = -1; int away = home;
            if (r.nextDouble() < (messy ? 0.25 : 0.05)) { a = (10 + r.nextInt(90)) * 1440L + r.nextInt(1440); b = a + (3 + r.nextInt(13)) * 1440L + r.nextInt(1440); do away = HOME[r.nextInt(HOME.length)]; while (away == home); }
            ev.add(new Ev(-1, seq++, u, -1, 0, home, true));
            if (a >= 0) { ev.add(new Ev(a, seq++, u, -1, a, away, true)); ev.add(new Ev(b, seq++, u, -1, b, home, true)); }
            for (int d = 0; d < DAYS; d++) {
                if (r.nextDouble() >= p) continue;
                int k = 1 + r.nextInt(3);
                for (int j = 0; j < k; j++) {
                    long lt = 360 + r.nextInt(1080), real = d * 1440L + lt - home; final long A = a, Bb = b; final int AW = away;
                    int off = (A >= 0 && real >= A && real < Bb) ? AW : home; real = d * 1440L + lt - off; off = (A >= 0 && real >= A && real < Bb) ? AW : home;
                    if (real < 0) continue;
                    double q = r.nextDouble(); long delay = q < (messy ? 0.70 : 0.90) ? r.nextInt(3) : q < (messy ? 0.90 : 0.98) ? 2 + r.nextInt(600) : 600 + r.nextInt(messy ? 7400 : 5400);
                    long stamp = real + (r.nextDouble() < (messy ? 0.03 : 0.01) ? 6 + r.nextInt(600) : 0);
                    ev.add(new Ev(real + delay, seq++, u, id, stamp, off, false));
                    if (r.nextDouble() < (messy ? 0.10 : 0.03)) ev.add(new Ev(real + delay + r.nextInt(3000), seq++, u, id, stamp, off, false));
                    id++;
                }
            }
        }
        ev.sort(Comparator.comparingLong(Ev::arrival).thenComparingInt(Ev::seq)); return ev;
    }
    // ---------- the truth: recomputed from scratch at each check, never looks at the system ----------
    static int[] truth(boolean[] act, int hw) {
        int s = 0, f = 0;
        for (int d = -B; d < hw; d++) { if (act[d + B]) { s++; if (s % 7 == 0 && f < CAP) f++; } else if (f > 0) f--; else s = 0; }
        return new int[]{s + (act[hw + B] ? 1 : 0), f};
    }
    static long[] run(List<Ev> ev, int users, PrintWriter dump) {
        us = new U[users]; seen = new HashSet<>(); bucket = new TreeMap<>(); dupes = old = fut = late = repairDays = 0;
        boolean[][] act = new boolean[users][DAYS + 3 * B]; int[] hwT = new int[users], offT = new int[users];
        List<List<Ev>> les = new ArrayList<>(); for (int u = 0; u < users; u++) les.add(new ArrayList<>());
        int i = 0; long checks = 0, bad = 0, badUsers = 0; boolean[] ub = new boolean[users]; long cs = 0;
        for (; i < ev.size() && ev.get(i).arrival() < 0; i++) { Ev e = ev.get(i); newUser(e.user(), e.off()); offT[e.user()] = e.off(); hwT[e.user()] = day(0, e.off()); }
        int[] ptr = new int[users]; List<List<Ev>> pend = les;
        for (Ev e : ev) if (!e.tz()) pend.get(e.user()).add(e);
        int[] tzp = new int[users]; List<List<Ev>> tzs = new ArrayList<>(); for (int u = 0; u < users; u++) tzs.add(new ArrayList<>());
        for (Ev e : ev) if (e.tz() && e.arrival() >= 0) tzs.get(e.user()).add(e);
        for (long t = 0; t <= (DAYS + 4) * 1440L; t += 15) {
            for (; i < ev.size() && ev.get(i).arrival() <= t; i++) { Ev e = ev.get(i); if (e.tz()) tzChange(e.user(), e.arrival(), e.off()); else lesson(e.user(), e.id(), e.arrival(), e.stamp(), e.off()); }
            job(t);
            if (t % 360 != 0 || t == 0) continue;
            for (int u = 0; u < users; u++) {
                List<Ev> L = pend.get(u);                       // truth inputs: every copy arrived by t that passes the two clock rules
                for (; ptr[u] < L.size() && L.get(ptr[u]).arrival() <= t; ptr[u]++) { Ev e = L.get(ptr[u]); if (e.arrival() - e.stamp() <= MAXAGE && e.stamp() - e.arrival() <= SKEW) { int d = day(e.stamp(), e.off()); if (d + B >= 0) act[u][d + B] = true; } }
                List<Ev> Z = tzs.get(u);
                for (; tzp[u] < Z.size() && Z.get(tzp[u]).arrival() <= t; tzp[u]++) { Ev z = Z.get(tzp[u]); hwT[u] = Math.max(hwT[u], day(z.arrival(), offT[u])); offT[u] = z.off(); }
                int hw = Math.max(hwT[u], day(t, offT[u]));
                int[] want = truth(act[u], hw), got = read(u, t); checks++;
                if (want[0] != got[0] || want[1] != got[1]) { bad++; if (!ub[u]) { ub[u] = true; badUsers++; } }
                if (dump != null && t % 1440 == 0) dump.println("C " + t + " " + u + " " + got[0] + " " + got[1]);
                cs = cs * 31 + got[0] * 7 + got[1];
            }
        }
        return new long[]{checks, bad, badUsers, cs};
    }
    static void demo() {
        us = new U[1]; seen = new HashSet<>(); bucket = new TreeMap<>(); late = repairDays = 0; newUser(0, -300);
        String[] names = {"day0 20:00", "day1 23:30", "day2 08:00", "day3 21:00", "day4 07:15", "day5 22:00", "day6 12:00"};
        System.out.println("Ravi lives in New York (UTC-5:00). Times are his local times; 'day' = his local date.");
        long id = 1;
        for (int d = 0; d <= 6; d++) { long lt = new long[]{1200, 1410, 480, 1260, 435, 1320, 720}[d], t = d * 1440L + lt + 300;
            lesson(0, id++, t, t, -300); int[] v = read(0, t);
            System.out.printf("  %s lesson (UTC date %d)  -> streak %d, freezes %d%n", names[d], day(t, 0), v[0], v[1]); }
        long t8 = 8 * 1440L + 300 + 600; int[] v = read(0, t8); System.out.printf("  day8 10:00 (no lesson on day 7)    -> streak %d, freezes %d (a freeze covered day 7)%n", v[0], v[1]);
        long st = 8 * 1440L + 300 + 1320, ar = 9 * 1440L + 300 + 540;
        v = read(0, ar - 1); System.out.printf("  day9 08:59 (day 8 looks missed)    -> streak %d, freezes %d (no freeze left: reset)%n", v[0], v[1]);
        lesson(0, id, ar, st, -300); v = read(0, ar); System.out.printf("  day9 09:00 the phone syncs a lesson done offline on day8 22:00 -> late, repaired %d day(s): streak %d, freezes %d%n", repairDays, v[0], v[1]);
        lesson(0, id++, ar + 5, st, -300); System.out.println("  day9 09:05 the same lesson is sent again (same id) -> ignored, duplicates " + dupes);
        long t9 = 9 * 1440L + 300 + 1200; lesson(0, id++, t9, t9, -300); v = read(0, t9); System.out.printf("  day9 20:00 lesson                  -> streak %d, freezes %d%n", v[0], v[1]);
        long t10 = 10 * 1440L + 300 + 540; lesson(0, id++, t10, t10, -300); v = read(0, t10); System.out.printf("  day10 09:00 lesson                 -> streak %d, freezes %d%n", v[0], v[1]);
        long dep = 10 * 1440L + 300 + 1080; tzChange(0, dep, 330); System.out.println("  day10 18:00 New York: flies to Chennai; profile zone becomes UTC+5:30 (it is now day11 04:30 there)");
        v = read(0, dep); System.out.printf("  right after landing (Chennai date 11, no lesson yet) -> streak %d, freezes %d%n", v[0], v[1]);
        long tc = 11 * 1440L - 330 + 1290; lesson(0, id++, tc, tc, 330); v = read(0, tc); System.out.printf("  day11 21:30 Chennai lesson         -> streak %d, freezes %d%n", v[0], v[1]);
        long tf = 12 * 1440L - 330 + 600; lesson(0, id++, tf, tf + 120, 330); v = read(0, tf); System.out.printf("  day12 10:00 a phone clock 2 h fast -> rejected (future stamp), future rejects %d; streak %d%n", fut, v[0]);
        long to = 13 * 1440L - 330 + 600; lesson(0, id++, to, 9 * 1440L + 300 + 700, -300); System.out.printf("  day13 10:00 a lesson from day9 synced 4 days late -> rejected (older than 72 h), old rejects %d%n", old);
    }
    public static void main(String[] a) throws Exception {
        demo(); int users = 2000; PrintWriter dump = a.length > 0 ? new PrintWriter(new BufferedWriter(new FileWriter(a[0]))) : null;
        for (int w = 0; w < 2; w++) {
            boolean messy = w == 1; List<Ev> ev = world(messy, 12000 + w, users);
            if (dump != null) for (Ev e : ev) dump.println(e.tz() ? "Z " + w + " " + e.arrival() + " " + e.user() + " " + e.off() : "E " + w + " " + e.arrival() + " " + e.user() + " " + e.id() + " " + e.stamp() + " " + e.off());
            if (dump != null) dump.println("W " + w);
            BUG = Bug.NONE; long[] r = run(ev, users, dump);
            long les = ev.stream().filter(e -> !e.tz()).count(), trav = ev.stream().filter(e -> e.tz() && e.arrival() >= 0).count() / 2;
            System.out.printf("%n%s world: %d users, %d days, %,d lesson messages (%,d duplicates, %,d too old, %,d future-stamped), %d travellers%n", messy ? "Messy" : "Normal", users, DAYS, les, dupes, old, fut, trav);
            System.out.printf("  late lessons for an already-decided date %,d, days re-decided by repairs %,d%n", late, repairDays);
            System.out.printf("  checks (every user every 6 h) %,d: mismatches vs truth %d%n", r[0], r[1]);
            for (Bug bg : Bug.values()) { if (bg == Bug.NONE) continue; BUG = bg; long[] m = run(ev, users, null);
                System.out.printf("  bug %-22s %s: %,d user-checks wrong, %d users%n", bg, m[1] > 0 ? "CAUGHT" : "missed", m[1], m[2]); }
            BUG = Bug.NONE;
        }
        if (dump != null) dump.close();
    }
}
```

Real output (JDK 21):

```text
Ravi lives in New York (UTC-5:00). Times are his local times; 'day' = his local date.
  day0 20:00 lesson (UTC date 1)  -> streak 1, freezes 0
  day1 23:30 lesson (UTC date 2)  -> streak 2, freezes 0
  day2 08:00 lesson (UTC date 2)  -> streak 3, freezes 0
  day3 21:00 lesson (UTC date 4)  -> streak 4, freezes 0
  day4 07:15 lesson (UTC date 4)  -> streak 5, freezes 0
  day5 22:00 lesson (UTC date 6)  -> streak 6, freezes 0
  day6 12:00 lesson (UTC date 6)  -> streak 7, freezes 0
  day8 10:00 (no lesson on day 7)    -> streak 7, freezes 0 (a freeze covered day 7)
  day9 08:59 (day 8 looks missed)    -> streak 0, freezes 0 (no freeze left: reset)
  day9 09:00 the phone syncs a lesson done offline on day8 22:00 -> late, repaired 1 day(s): streak 8, freezes 0
  day9 09:05 the same lesson is sent again (same id) -> ignored, duplicates 1
  day9 20:00 lesson                  -> streak 9, freezes 0
  day10 09:00 lesson                 -> streak 10, freezes 0
  day10 18:00 New York: flies to Chennai; profile zone becomes UTC+5:30 (it is now day11 04:30 there)
  right after landing (Chennai date 11, no lesson yet) -> streak 10, freezes 0
  day11 21:30 Chennai lesson         -> streak 11, freezes 0
  day12 10:00 a phone clock 2 h fast -> rejected (future stamp), future rejects 1; streak 11
  day13 10:00 a lesson from day9 synced 4 days late -> rejected (older than 72 h), old rejects 1

Normal world: 2000 users, 120 days, 311,562 lesson messages (8,787 duplicates, 2,000 too old, 2,854 future-stamped), 83 travellers
  late lessons for an already-decided date 11,181, days re-decided by repairs 2,746
  checks (every user every 6 h) 992,000: mismatches vs truth 0
  bug UTC_DAY                CAUGHT: 234,009 user-checks wrong, 1020 users
  bug PROFILE_TZ_FOR_EVENTS  CAUGHT: 82 user-checks wrong, 1 users
  bug STREAK_PER_LESSON      CAUGHT: 581,250 user-checks wrong, 2000 users
  bug LATE_DROPPED           CAUGHT: 78,701 user-checks wrong, 1154 users
  bug REPAIR_ONE_DAY         CAUGHT: 22,860 user-checks wrong, 309 users
  bug NO_AGE_LIMIT           CAUGHT: 15,145 user-checks wrong, 151 users
  bug FUTURE_ACCEPTED        CAUGHT: 29,864 user-checks wrong, 1186 users
  bug ROLLOVER_UTC           CAUGHT: 32,734 user-checks wrong, 593 users
  bug FREEZE_NO_CAP          CAUGHT: 106,553 user-checks wrong, 416 users
  bug TODAY_GOES_BACK        missed: 0 user-checks wrong, 0 users

Messy world: 2000 users, 120 days, 332,834 lesson messages (27,288 duplicates, 17,005 too old, 7,398 future-stamped), 498 travellers
  late lessons for an already-decided date 31,560, days re-decided by repairs 9,617
  checks (every user every 6 h) 992,000: mismatches vs truth 0
  bug UTC_DAY                CAUGHT: 230,975 user-checks wrong, 1221 users
  bug PROFILE_TZ_FOR_EVENTS  CAUGHT: 1,209 user-checks wrong, 21 users
  bug STREAK_PER_LESSON      CAUGHT: 547,631 user-checks wrong, 2000 users
  bug LATE_DROPPED           CAUGHT: 156,481 user-checks wrong, 1858 users
  bug REPAIR_ONE_DAY         CAUGHT: 65,590 user-checks wrong, 837 users
  bug NO_AGE_LIMIT           CAUGHT: 79,772 user-checks wrong, 729 users
  bug FUTURE_ACCEPTED        CAUGHT: 63,196 user-checks wrong, 1776 users
  bug ROLLOVER_UTC           CAUGHT: 35,149 user-checks wrong, 698 users
  bug FREEZE_NO_CAP          CAUGHT: 86,185 user-checks wrong, 361 users
  bug TODAY_GOES_BACK        CAUGHT: 2 user-checks wrong, 2 users
```

**How to read it:**
- **The demo** shows each trap once: Tuesday 11:30 PM is UTC Wednesday, but it counts for Tuesday (`day1 23:30`, UTC date 2). On day 6 the streak reaches 7, and closing day 6 earns a freeze; day 7 is missed and the freeze covers it. Day 8 looks missed at 08:59 the next morning (reset to 0), until the phone syncs the offline lesson at 09:00 and the repair puts the streak back to **8**. The re-sent copy is dropped. After the flight to Chennai, the streak survives (10, then 11 after a Chennai lesson). A 2-hour-fast clock and a 4-day-old sync are refused.
- **Both worlds:** 0 mismatches over 992,000 readings each. The messy world has 31,560 late lessons for decided dates, and 9,617 dates were re-decided by repairs (the rest were late lessons for dates that were already active, which change nothing).
- **The bugs:**

| Bug | What it does | Caught (normal / messy readings wrong) |
|---|---|---|
| `UTC_DAY` | date from the UTC clock, no offset | 234,009 / 230,975 |
| `PROFILE_TZ_FOR_EVENTS` | date from the profile zone, not the phone's zone at the time | 82 / 1,209 (only travellers) |
| `STREAK_PER_LESSON` | adds the number of lessons, not 1 per day | 581,250 / 547,631 |
| `LATE_DROPPED` | late lessons for decided dates are thrown away | 78,701 / 156,481 |
| `REPAIR_ONE_DAY` | re-decides the late date but not the dates after it | 22,860 / 65,590 |
| `NO_AGE_LIMIT` | accepts lessons arriving after 72 hours | 15,145 / 79,772 |
| `FUTURE_ACCEPTED` | accepts stamps in the future | 29,864 / 63,196 |
| `ROLLOVER_UTC` | the job decides everyone's day at UTC midnight | 32,734 / 35,149 |
| `FREEZE_NO_CAP` | no limit of 2 freezes | 106,553 / 86,185 |
| `TODAY_GOES_BACK` | today follows the clock back after flying west | 0 / 2 (the weak one) |

- **`ROLLOVER_UTC` is caught even though reads decide dates lazily:** at UTC midnight it decides "yesterday" for a New York user whose day still has 5 hours to go, and resets their streak; the readings are wrong until a lesson arrives and repairs the day.

**The independent check in Python** (a different method: the active dates are walked as runs, and each gap between runs eats freezes):

```python
# Independent Python re-run of the StrSim worlds from the dumped messages.
# Different method: dates grouped into runs, gaps between runs eat freezes; compared with every daily app reading the Java dumped.
import sys
from collections import defaultdict
MAXAGE, SKEW, CAP = 72 * 60, 5, 2
def streak(dates, hw):
    s = f = 0; prev = None
    for d in sorted(x for x in dates if x < hw):
        gap = 0 if prev is None else d - prev - 1
        if gap: used = min(gap, f); f -= used; s = s if gap == used else 0
        s += 1
        if s % 7 == 0 and f < CAP: f += 1
        prev = d
    if prev is not None:
        gap = hw - prev - 1
        if gap: used = min(gap, f); f -= used; s = s if gap == used else 0
    return s + (1 if hw in dates else 0), f
ev = defaultdict(lambda: defaultdict(list)); tz = defaultdict(lambda: defaultdict(list)); got = defaultdict(dict); w = 0
for line in open(sys.argv[1]):
    p = line.split()
    if p[0] == 'E': ev[int(p[1])][int(p[3])].append((int(p[2]), int(p[5]), int(p[6])))
    elif p[0] == 'Z': tz[int(p[1])][int(p[3])].append((int(p[2]), int(p[4])))
    elif p[0] == 'W': w = int(p[1])
    else: got[w][(int(p[1]), int(p[2]))] = (int(p[3]), int(p[4]))
for w in sorted(got):
    bad = n = 0; times = sorted({t for t, u in got[w]})
    for u in sorted(tz[w]):
        zs = sorted(tz[w][u]); home = zs[0][1]; changes = [z for z in zs if z[0] >= 0]
        for T in times:
            dates = {(st + off) // 1440 for a, st, off in ev[w][u] if a <= T and a - st <= MAXAGE and st - a <= SKEW}
            off, hw = home, home // 1440                      # the local date at minute 0
            for t, o in changes:
                if t <= T: hw = max(hw, (t + off) // 1440); off = o
            hw = max(hw, (T + off) // 1440)
            n += 1; bad += streak(dates, hw) != got[w][(T, u)]
    print(f'world {w}: {n:,} daily readings compared, {bad} differ')
```

Real output (run on the dump of the same run):

```text
world 0: 248,000 daily readings compared, 0 differ
world 1: 248,000 daily readings compared, 0 differ
```

## 10. Deep dive: whose day is it?
Three clocks could define "the day", and two are wrong:
- **UTC date:** wrong for everyone not at offset 0. `UTC_DAY` broke 234,009 readings and more than half of all users.
- **Server arrival date:** wrong for every late lesson; a lesson done on the plane would count for the landing day.
- **The phone's local date at the moment of the lesson:** right. It is what the user saw on their clock.

**The profile zone is not enough:** the profile is updated when the app next opens in the new zone, so lessons right after landing (or done offline abroad) would be dated with the old zone. `PROFILE_TZ_FOR_EVENTS` shows this: wrong only for travellers, but wrong.

**Half-hour and 45-minute zones:** India (+5:30), Kathmandu (+5:45) and Newfoundland (−3:30) are real offsets (from memory, and in Java's zone data). This is why the job wakes every **15 minutes**, not every hour.

**Daylight saving time** (from memory): New York is −5:00 in winter and −4:00 in summer. Store a **zone id** (`America/New_York`) in the profile, not a fixed offset, and let `ZoneId.getRules()` give the offset for each instant; the phone sends the offset it actually used. The simulation uses fixed offsets only, so DST is not tested here.

## 11. Deep dive: midnight in 38 time zones
- **The bucket rule:** at minute `t` (UTC), a bucket with offset `o` is at local midnight when `floorMod(t + o, 1440) == 0`. `floorMod`, not `%`: in Java `%` keeps the sign, so `(−300) % 1440` is `−300`, not `1140`.
- **Each wake-up reads only those buckets.** With 11 zones in the simulation, each wake-up touches 0 or 1 bucket; with real zones (from memory, about 38 offsets in use), most quarter hours touch 0–2.
- **Moving a user between buckets:** a zone change removes the user from the old bucket and adds them to the new one, under the user's lock. Before moving, the code first updates `today` with the old zone, so the date the user had already reached isn't lost.
- **What if a wake-up is missed?** The next one doesn't decide that bucket again, but the read path decides lazily, and the next midnight decides both days. A missed job delays only reminders.
- **DST buckets** (from memory): with zone ids, a bucket is "users whose midnight is at this UTC minute today"; recompute the bucket of each zone twice a year when its offset changes.

## 12. Deep dive: late lessons and repairs
- **Why not just add 1 when a late lesson arrives?** Because the missed day may have **used a freeze** or **reset** the streak, and the dates after it were decided from that wrong state. The only safe way is to re-decide from the late date forward. `REPAIR_ONE_DAY` (fix the one date, not the ones after it) broke 22,860 readings.
- **Where does the repair start?** From the stored result of the day before, so it needs `day_results` for the last few days. The 72-hour limit bounds both the stored days and the work (at most about 4 dates).
- **Why limit at all?** Without a limit, a cheat can set the phone's date back and "repair" a lost 400-day streak; `NO_AGE_LIMIT` changed 79,772 readings in the messy world. 72 hours is a product choice; a longer window is kinder, a shorter one is harder to cheat. Fast clocks are the other cheat: `FUTURE_ACCEPTED` let lessons count for tomorrow.
- **Does the reminder or the push get "unsent"?** No; a reminder sent at 8 PM for a day later repaired is harmless. A leaderboard or a "streak lost" email must read the repaired value, so send "streak lost" emails only after the 72-hour window has passed (my suggestion).

## 13. Failures
| Failure | What happens | Defence |
|---|---|---|
| Rollover job stops for 2 hours | days not decided by the job | reads decide lazily; the next run catches up; alarm on lag |
| Rollover job runs twice | — | deciding is "from the stored result of `d − 1`", so a rerun writes the same values |
| Phone re-sends a lesson 5 times | — | `seen_events` unique on `eventId` |
| Lesson arrives 2 days late | streak shows 0 until then | repair from the late date; the reading becomes right the moment it arrives |
| Phone clock set forward to farm days | — | refuse stamps more than 5 minutes ahead of arrival |
| User flies west | local date goes back | `today` never goes back; the old date stays decided |
| Two requests for one user at once | lost update | a row lock or version per user |
| Push service down at 8 PM | reminders late | retry within the hour, else skip (a late "streak at risk" at 3 AM is worse than none) |

## 14. Java built-ins used today, explained
- **`Math.floorDiv(a, b)` / `Math.floorMod(a, b)`:** division and remainder that round toward minus infinity, so `floorDiv(−1, 1440) = −1` (the day before day 0) and `floorMod(−300, 1440) = 1140`. Plain `/` and `%` round toward zero (`−1 / 1440 = 0`), which puts minute −1 on day 0: the classic negative-time bug. Equivalent: `q = a / b; if ((a % b != 0) && ((a < 0) != (b < 0))) q--;` O(1).
- **`BitSet`:** a growable array of `long` words, one bit per date; `set(i)` is `words[i >> 6] |= 1L << i`, `get(i)` tests the same bit. O(1) each; space n/8 bytes. This is the "bitmap of active days" from the estimates.
- **`HashSet.add`** returns `false` if the id is already there: one call does "check and remember". Average O(1).
- **`TreeMap`** for the buckets: sorted keys, so the job visits buckets in the same order every run (a deterministic program); O(log n) per lookup.
- **`record Ev(...)`:** a small immutable class with `equals`, `hashCode` and `toString` generated; used for the messages.
- **`Comparator.comparingLong(Ev::arrival).thenComparingInt(Ev::seq)`:** sort by arrival, ties by creation order, so equal arrivals are processed in a fixed order. O(n log n).
- **In real code** (from memory): `Instant`, `ZoneId.of("Asia/Kolkata")`, `LocalDate.ofInstant(instant, zone)`, and `ZonedDateTime` do all of this with DST rules; the simulation uses minutes and fixed offsets so the truth is easy to check.

## 15. Common mistakes
1. Using the UTC date or the server's date for "the day".
2. Using the profile zone for a lesson done before the profile was updated.
3. `instant / 1440` instead of `floorDiv`: wrong for any minute before day 0 or any negative local time.
4. Treating a late lesson as "+1" instead of re-deciding the dates after it.
5. No limit on late lessons: an open door for cheats and unbounded repairs.
6. Trusting the phone's clock without a future check.
7. Running the rollover once an hour (misses +5:30 and +5:45) or once a day at UTC midnight.
8. Making the read depend on the job having run.
9. Letting "today" follow the clock backwards.
10. Counting lessons instead of days, or counting a duplicate.
11. Sending "you lost your streak" before the late window has closed.

## 16. Every-corner checklist
- [ ] First day ever: streak 0 before, 1 after the first lesson; no freeze used for days before the user existed.
- [ ] A lesson at 23:59 and one at 00:01: two dates.
- [ ] Negative offsets and minutes before day 0 (`floorDiv`).
- [ ] +5:30 and +5:45 zones: the job wakes every 15 minutes.
- [ ] A 7th day earns a freeze only if fewer than 2 are held.
- [ ] Two missed days with one freeze: the second one resets.
- [ ] A late lesson for a date already active: nothing changes.
- [ ] A late lesson that turns a reset back into a streak: every date after it re-decided.
- [ ] A copy of a refused message that arrives later and passes the rules: counted.
- [ ] Exactly 72 h old: accepted; 72 h + 1 min: refused. Exactly 5 min ahead: accepted.
- [ ] Flying east skips part of a date; flying west repeats hours; "today" never goes back.
- [ ] The job runs twice, late, or not at all: readings unchanged.

## 17. Interview questions with answers
1. **Whose "day" counts?** The user's local date when the lesson was done, using the offset the phone stamped; not UTC, not arrival.
2. **How do you decide days at midnight for everyone?** A job every 15 minutes reads only the time-zone buckets where `(t + offset) mod 1440 == 0`; reads also decide lazily, so the job is not required for correctness.
3. **A lesson done offline arrives the next morning: what happens?** If within 72 hours, mark the date active and re-decide from that date to the last decided date, starting from the stored result of the day before.
4. **How do you stop a re-sent lesson counting twice?** A phone-made event id, unique in `seen_events`; and days are a set, so a second lesson on one date adds nothing anyway.
5. **How do freezes work?** Deciding a missed date uses one if held; earned every 7th streak day here, at most 2; they are part of the pure function, so repairs give them back correctly.
6. **What about time-zone changes?** Lessons carry their own offset; the profile zone moves the user's bucket; "today" never goes back.
7. **How do you test it?** Make the reading a pure function of (active dates, today), recompute it from scratch in a test for every user at many moments, and plant bugs to prove the test can fail.
8. **How do you send 8 PM reminders?** The same buckets at 20:00 local; a unique `(user, date)` row so a rerun sends once; skip if today is done.
9. **Storage for active days?** A 366-bit bitmap per user per year (46 bytes), or rows per date; keep recent `day_results` for repairs.
10. **Why refuse future stamps?** Fast clocks and cheats; allow a few minutes of honest drift.

## 18. Scenario-based questions
1. **"A user in India says yesterday's lesson didn't count."** Check the lesson's stamp and offset, the `seen_events` row, the arrival time (more than 72 h late?), and whether the stamp was in the future of arrival (a fast clock). Then re-run the pure function for that user.
2. **"Marketing wants a 'weekend amulet' that protects Saturday and Sunday."** Add it as another rule inside the decide step (missed Saturday/Sunday kept if the amulet is active); because the reading is a pure function, repairs and tests still work. Add it to the truth too.
3. **"The job was down from 18:00 to 19:00 UTC."** India's midnight (18:30) was skipped by the job; readings were still right (lazy decide), reminders unaffected (20:00 local is later). Run the job once for the missed buckets, or let the next midnight catch up.
4. **"Users in New Zealand (+13:00 in summer) say the streak breaks at 1 PM."** Someone used UTC midnight or a fixed +12 offset; store zone ids and test DST switches.
5. **"We want streak-lost emails."** Send only after the 72-hour late window for that date has passed, and only if the repaired reading is still 0.

## 19. Practice tasks and quick revision
**Practice:** [day-120-practice-problems.md](day-120-practice-problems.md): 3 estimates, 3 design questions, and 6 Java problems (local dates, accepting messages, a streak with freezes, repairs after late lessons, today with travel, the rollover buckets).

**Quick revision:**
- A streak is a pure function of **the set of active local dates** and **today**.
- Local date = `floorDiv(stamp + phone offset, 1440)`; never UTC, never arrival.
- Decide a date: active → +1 (every 7th day earns a freeze, max 2); missed → use a freeze, else 0.
- Late lesson (≤ 72 h): mark active and **re-decide from that date forward**; refuse older and future-stamped ones; drop duplicates by event id.
- Rollover every 15 minutes for buckets with `floorMod(t + offset, 1440) == 0`; reads decide lazily, so the job is a helper.
- "Today" never goes back.
- Numbers: 100 M lessons a day, 9,259/s peak; 30 M users at India's midnight; bucket index 96× fewer reads; 46 bytes a user-year as a bitmap.
