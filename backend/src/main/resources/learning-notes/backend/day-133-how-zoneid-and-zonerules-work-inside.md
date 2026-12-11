# Backend Day 133: How `ZoneId` and `ZoneRules` Work Inside (the JDK ships every time zone in one 104 KB file, `lib/tzdb.dat`: 604 zone ids pointing at 349 shared rule blobs, each kept as raw bytes until first use; a zone's rules are **sorted arrays** of transition instants and wall offsets, searched with `Arrays.binarySearch`, plus up to 15 **recurring rules** like "Sunday on or after 8 March at 02:00 wall time" for the years after the history ends, computed per year and cached up to 2100; a local date-time can fall in a **gap** (no valid offset) or an **overlap** (two), so `ZonedDateTime.of(2026-03-08T02:30, New_York)` becomes 03:30, `getOffset` in 2200 costs 6 times more than in 2030, and Asia/Calcutta is literally the same bytes as Asia/Kolkata)

**Goal:**
- Know how `java.time` answers "what is the offset here, at this moment?" on JDK 21, with a simple equivalent and its cost: `ZoneId.of` (offset, prefixed offset or region), `ZoneRulesProvider` and `TzdbZoneRulesProvider` loading `tzdb.dat`, the compact `Ser` encodings, the five arrays of `ZoneRules` (`standardTransitions`, `standardOffsets`, `savingsInstantTransitions`, `wallOffsets`, `savingsLocalTransitions`) and the `lastRules`, and the methods built on them: `getOffset(Instant)`, `getStandardOffset`, `isDaylightSavings`, `getValidOffsets(LocalDateTime)`, `getTransition`, `nextTransition`, `ZoneOffsetTransitionRule.createTransition`.
- Know the corners, each shown on the installed JDK: `"IST"` is not a zone id; `UTC+05:30` is a region, not an offset; a gap gives an **empty** list of valid offsets; an overlap gives **two**, and `ZonedDateTime` takes the earlier; zones whose history runs past today (Havana) use the history, not the rules; rules with no history are ignored; India had 7 transitions, the last in 1945.
- Ready for: "How does Java know the offset of Asia/Kolkata in 1942?", "What happens with `ZonedDateTime.of` at 02:30 on a spring-forward night?", "Why store `Asia/Kolkata` and not `+05:30` for a user?", "How would you store time-zone history compactly?".

**Run:** `javac ZoneLab.java && java ZoneLab` on JDK 21 (about 25 s; no flags, it reads `tzdb.dat` with a plain `DataInputStream`). `java ZoneTimed.java` (about 5 s) gives the timings in Section 4.

**How this was verified, honestly:**
- All programs ran on JDK 21 (21.0.13.1, tz data version **2026f**) on Linux x86-64 on 9 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- **The source:** this box's `lib/src.zip` is a broken link, so I read `ZoneRules.java`, `ZoneOffsetTransitionRule.java`, `ZoneOffsetTransition.java`, `Ser.java`, `TzdbZoneRulesProvider.java`, `ZoneId.java`, `ZoneRegion.java` and `ZoneOffset.java` from the OpenJDK **jdk21u** repository on GitHub, only the methods shown here. Every rule was then checked on the installed JDK:
  - `ZoneLab` reads the JDK's own `lib/tzdb.dat` with **my** decoder (no reflection), rebuilds each zone's arrays and rules, and answers `getOffset`, `getStandardOffset`, `getValidOffsets` and `getTransition` itself. Against the real `ZoneRules` of **all 604 zone ids**, at every transition and one second either side, every recurring-rule transition to 2110 and random moments from 1811 to 2381: **1,093,516 checks, 0 failed**.
  - The real data never uses some corners (Section 3 counts them), so `ZoneLab` also builds **3,000 made-up zones** through the public `ZoneRules.of` and 18,000 random rules: **4,555,834 more checks, 0 failed**.
  - **9 planted bugs** each fail thousands of checks; 3 of them fail **only** in the made-up zones, which is why those are there.
- `ZoneLab` printed the same output on 6 runs (md5 `f306b1d5`), and the pasted output is a 7th. `ZoneTimed`'s numbers vary; Section 4 shows 3 runs.
- **Checked by a separate program:** `java ZoneLab dump FILE` writes the JDK's offset at 146,492 moments (every transition and the second before it, rule transitions to 2060, random moments); `xcheck.py` asks **Python's `zoneinfo`**, which reads the system's own compiled files in `/usr/share/zoneinfo` (Debian tzdata 2026f) with different code. **After 1 January 1970, 0 differ.** 1,940 differ before 1968, in 104 zones that Java's data treats as **links** (Europe/Amsterdam has exactly Europe/Brussels's rules in Java; checked for 3 of them), while Debian's files keep each place's own old history. Section 3 shows the numbers. A test of the test (100 offsets changed) flags 100 of 100.
- **From memory, not checked on the box:** that Java's `tzdb.dat` is compiled at JDK build time from the IANA source files by a build tool (`TzdbZoneRulesCompiler`) and that updates come with JDK updates or the `tzupdater` tool; that Debian's tzdata keeps the "backzone" history; the history of India's offsets (Howrah and Madras mean time, war time 1941–1945) as told in the IANA file's comments; the history of `java.time` (JSR 310, JDK 8).
- **What I changed after a run, disclosed:** (1) my first comparison of recurring rules started every zone at 2026, but America/Havana's **history** in this data runs to 2029, so 628 checks compared a rule year the JDK never uses; the comparison now starts in the first year after the history ends. (2) My first made-up zones included some with rules but **no** history: the JDK ignores such rules entirely (`nextTransition` returns `null`, `getOffset` is always the first offset), and my check expected transitions; the check now expects exactly that, and that corner is in Section 1.5. (3) Failure messages for made-up zones were shortened. The decoder and the rules code were not changed.

**What you'll be able to do after this:**
- Explain what `zone.getRules().getOffset(instant)` does in three steps (lazy load, binary search or rule year, offset) and what it costs.
- Handle a local time that doesn't exist or exists twice, on purpose, instead of by accident.

---

## 1. Simple explanation
**In one line:** a zone is a sorted list of "from this second on, the clock is +X", plus a couple of "every year on this Sunday" rules for the future; finding the offset is a binary search.

**Real-life analogy:** a railway station's notice board of timetable changes. The board lists every change ever made ("from 1 Oct 1941 trains run on war time, +1 hour"), oldest first. To know what clock a train used on a date, you find the last notice before that date. For the future, the board says "every year, second Sunday of March, clocks go forward", so nobody has to print a notice for every future year; you work it out when asked, and keep the answer for the years people ask about often.

### 1.1 `ZoneId.of`: three kinds of id
```java
static ZoneId of(String zoneId, boolean checkAvailable) {
    Objects.requireNonNull(zoneId, "zoneId");
    if (zoneId.length() <= 1 || zoneId.startsWith("+") || zoneId.startsWith("-")) {
        return ZoneOffset.of(zoneId);
    } else if (zoneId.startsWith("UTC") || zoneId.startsWith("GMT")) {
        return ofWithPrefix(zoneId, 3, checkAvailable);
    } else if (zoneId.startsWith("UT")) {
        return ofWithPrefix(zoneId, 2, checkAvailable);
    }
    return ZoneRegion.ofId(zoneId, checkAvailable);
}
```
- **`"Z"`, `"+05:30"`, `"-3"`** become a `ZoneOffset`: a fixed offset, no history, never a gap.
- **`"UTC+05:30"`, `"GMT"`, `"UT-3"`** become a `ZoneRegion` with a fixed offset's rules; the id keeps the prefix (`UT-03:00`).
- **Everything else** is a region: `ZoneRegion.ofId` checks the characters (letters first, then letters, digits, `/ ~ . _ + -`) and asks `ZoneRulesProvider.getRules(id, true)`, which finds the provider for the id in a `ConcurrentHashMap` and asks it for the rules. An unknown id (`"IST"`) throws `ZoneRulesException`. The three-letter names live only in the map `ZoneId.SHORT_IDS` (`IST` → `Asia/Kolkata`), used only when you pass it.

### 1.2 `tzdb.dat`: ids, shared blobs, loaded lazily
```java
private void load(DataInputStream dis) throws Exception {
    if (dis.readByte() != 1) throw new StreamCorruptedException("File format not recognised");
    String groupId = dis.readUTF();                       // "TZDB"
    int versionCount = dis.readShort();
    for (int i = 0; i < versionCount; i++) versionId = dis.readUTF();      // "2026f"
    int regionCount = dis.readShort(); String[] regionArray = new String[regionCount];
    for (int i = 0; i < regionCount; i++) regionArray[i] = dis.readUTF();  // the zone ids
    int ruleCount = dis.readShort(); Object[] ruleArray = new Object[ruleCount];
    for (int i = 0; i < ruleCount; i++) {
        byte[] bytes = new byte[dis.readShort()];
        dis.readFully(bytes);
        ruleArray[i] = bytes;                            // kept as bytes, not decoded yet
    }
    for (int i = 0; i < versionCount; i++) {
        int versionRegionCount = dis.readShort(); regionToRules.clear();
        for (int j = 0; j < versionRegionCount; j++) {
            String region = regionArray[dis.readShort()];
            Object rule = ruleArray[dis.readShort() & 0xffff];
            regionToRules.put(region, rule);               // many ids -> one blob
        }
    }
}
protected ZoneRules provideRules(String zoneId, boolean forCaching) {
    Object obj = regionToRules.get(zoneId);
    if (obj == null) throw new ZoneRulesException("Unknown time-zone ID: " + zoneId);
    if (obj instanceof byte[] bytes) {                     // first use: decode, then keep the object
        obj = Ser.read(new DataInputStream(new ByteArrayInputStream(bytes)));
        regionToRules.put(zoneId, obj);
    }
    return (ZoneRules) obj;
}
```
(Comments mine, error handling shortened.) The file is read once, at the first time-zone lookup. Each zone's rules stay a `byte[]` until someone asks for that zone, so a program that only uses Asia/Kolkata decodes one of the 349 blobs.

### 1.3 The compact encodings (`Ser`)
```java
static long readEpochSec(DataInput in) throws IOException {
    int hiByte = in.readByte() & 255;
    if (hiByte == 255) return in.readLong();                    // rare: any second, 1 + 8 bytes
    int midByte = in.readByte() & 255, loByte = in.readByte() & 255;
    long tot = ((hiByte << 16) + (midByte << 8) + loByte);
    return (tot * 900) - 4575744000L;                           // quarter hours since 1825, 3 bytes
}
static ZoneOffset readOffset(DataInput in) throws IOException {
    int offsetByte = in.readByte();                              // signed: -72..72 quarter hours
    return (offsetByte == 127 ? ZoneOffset.ofTotalSeconds(in.readInt()) : ZoneOffset.ofTotalSeconds(offsetByte * 900));
}
```
- A transition that happens on a quarter hour between 1825 and 2300 takes **3 bytes**; anything else (old local mean times like `+05:53:28`) takes 9. In 2026f, 18,285 transitions use 3 bytes and 854 use 9 (Section 3).
- An offset that is a whole quarter hour takes **1 byte**; others take 5.
- A recurring rule is **one 32-bit int** (month 4 bits, day-of-month + 32 in 6, day-of-week 3, hour 5, time definition 2, standard offset in quarter hours + 128 in 8, and two 2-bit fields "before/after = standard + 0, 30 or 60 minutes"), with extra ints only for unusual values (practice problem P04).

### 1.4 `getOffset(Instant)`: binary search, or the rules
```java
public ZoneOffset getOffset(Instant instant) {
    if (savingsInstantTransitions.length == 0) {
        return wallOffsets[0];                               // a fixed zone
    }
    long epochSec = instant.getEpochSecond();
    if (lastRules.length > 0 &&
            epochSec > savingsInstantTransitions[savingsInstantTransitions.length - 1]) {
        int year = findYear(epochSec, wallOffsets[wallOffsets.length - 1]);
        ZoneOffsetTransition[] transArray = findTransitionArray(year);
        ZoneOffsetTransition trans = null;
        for (int i = 0; i < transArray.length; i++) {
            trans = transArray[i];
            if (epochSec < trans.toEpochSecond()) {
                return trans.getOffsetBefore();
            }
        }
        return trans.getOffsetAfter();
    }
    int index  = Arrays.binarySearch(savingsInstantTransitions, epochSec);
    if (index < 0) {
        index = -index - 2;                                   // the last transition before epochSec
    }
    return wallOffsets[index + 1];
}
private ZoneOffsetTransition[] findTransitionArray(int year) {
    Integer yearObj = year;
    ZoneOffsetTransition[] transArray = lastRulesCache.get(yearObj);
    if (transArray != null) return transArray;
    ZoneOffsetTransitionRule[] ruleArray = lastRules;
    transArray  = new ZoneOffsetTransition[ruleArray.length];
    for (int i = 0; i < ruleArray.length; i++) transArray[i] = ruleArray[i].createTransition(year);
    if (year < LAST_CACHED_YEAR) {                            // 2100
        lastRulesCache.putIfAbsent(yearObj, transArray);
    }
    return transArray;
}
```
- **`wallOffsets` has one more entry than the transitions:** `wallOffsets[0]` is before the first transition, `wallOffsets[i + 1]` after transition `i`. A miss in `binarySearch` returns `-(insertion point) - 1`, so `-index - 2` is "the transition just before". An exact hit means the transition has **just happened**: the new offset.
- **After the history:** the year is found from the second using the last wall offset (`findYear` is plain calendar arithmetic, as in [Backend Day 104](day-104-how-localdate-works-inside.md)), the year's transitions are made from the rules, and the first one still in the future gives "the offset before it".
- **The cache:** a `ConcurrentHashMap<Integer, ZoneOffsetTransition[]>` per zone, only for years before 2100. For 2200 every call builds two transitions again, which Section 4 measures.
- `getStandardOffset` is the same binary search over `standardTransitions` and `standardOffsets` (no rules: the standard offset after the history never changes), and `isDaylightSavings(i)` is just `!getStandardOffset(i).equals(getOffset(i))`.

### 1.5 Local date-times: gap, overlap, normal
The constructor turns each instant transition into **two local date-times**: for a gap, (wall clock just before, just after); for an overlap, (after, before). So `savingsLocalTransitions` is sorted, and every even index starts a "strange window".
```java
private Object getOffsetInfo(LocalDateTime dt) {
    if (savingsLocalTransitions.length == 0) return wallOffsets[0];
    if (lastRules.length > 0 && dt.isAfter(savingsLocalTransitions[savingsLocalTransitions.length - 1])) {
        ZoneOffsetTransition[] transArray = findTransitionArray(dt.getYear());
        Object info = null;
        for (ZoneOffsetTransition trans : transArray) {
            info = findOffsetInfo(dt, trans);
            if (info instanceof ZoneOffsetTransition || info.equals(trans.getOffsetBefore())) return info;
        }
        return info;
    }
    int index  = Arrays.binarySearch(savingsLocalTransitions, dt);
    if (index == -1) return wallOffsets[0];                     // before the first transition
    if (index < 0) {
        index = -index - 2;
    } else if (index < savingsLocalTransitions.length - 1 &&
            savingsLocalTransitions[index].equals(savingsLocalTransitions[index + 1])) {
        index++;                                                 // an overlap right after a gap
    }
    if ((index & 1) == 0) {                                      // inside a window: gap or overlap
        LocalDateTime dtBefore = savingsLocalTransitions[index], dtAfter = savingsLocalTransitions[index + 1];
        ZoneOffset offsetBefore = wallOffsets[index / 2], offsetAfter = wallOffsets[index / 2 + 1];
        if (offsetAfter.getTotalSeconds() > offsetBefore.getTotalSeconds()) {
            return new ZoneOffsetTransition(dtBefore, offsetBefore, offsetAfter);   // gap
        } else {
            return new ZoneOffsetTransition(dtAfter, offsetBefore, offsetAfter);    // overlap
        }
    } else {
        return wallOffsets[index / 2 + 1];                       // normal
    }
}
```
(Comments mine.) The public methods read this one answer: `getValidOffsets` gives `[offset]`, `[]` for a gap or `[before, after]` for an overlap; `getTransition` gives the transition or `null`. `ZonedDateTime.of` then moves a gap time later by the gap's length and keeps the earlier offset in an overlap.

**A corner found while testing:** `ZoneRules.of(..., lastRules)` with recurring rules but **no** transitions gives rules that are never used: `getOffset` returns the first offset forever and `nextTransition` returns `null`, because every method starts with `if (savingsInstantTransitions.length == 0)`. The real data has no such zone (Section 3).

### 1.6 A simple equivalent and its cost
`MyRules` in Section 3 is the whole thing in about 60 lines: four arrays (`long[] stdTrans`, `int[] stdOff`, `long[] savTrans`, `int[] wallOff`), the rules as plain ints, and local transitions as `long` local seconds instead of `LocalDateTime` objects. `Rule.transition(year)` is `createTransition` with plain day arithmetic: the day-of-month (or counting back from the month end), move to the wanted weekday, add the time, convert UTC or standard time to wall time, subtract the offset.

| Question | How | Time |
|---|---|---|
| offset at an instant, inside the history | binary search over n transitions (n ≤ 311 in 2026f) | O(log n), about 10 ns |
| offset at an instant, after the history | year arithmetic + k ≤ 15 rules (k = 2 in practice), cached until 2100 | O(k), about 13 ns; about 75 ns after 2100 |
| valid offsets of a local date-time | binary search over 2n local values, or the year's rules | O(log n) / O(k) |
| first use of a zone | decode its blob (a few hundred bytes) | O(n) once |

- **Space:** the file is 103,988 bytes for 604 ids; a decoded zone is about 5 arrays of n entries (`ZoneOffset` objects are cached and shared, from memory) plus the cache of at most one array per year asked.

---

## 2. Key definitions
- **Offset:** the difference between local clock time and UTC, like `+05:30`. `ZoneOffset` in Java.
- **Time zone (region):** a place's whole history of offsets, like `Asia/Kolkata`. `ZoneRegion` in Java.
- **Transition:** the instant where the offset changes. **Gap:** the clock jumps forward; the skipped local times don't exist. **Overlap:** the clock goes back; some local times happen twice.
- **Wall offset vs standard offset:** the offset the clocks actually show, and the "normal" offset without daylight saving. Daylight saving = wall ≠ standard.
- **Recurring rule (`ZoneOffsetTransitionRule`):** "on this kind of day each year, at this time, change from offset A to B". **Time definition:** whether the rule's time is UTC, wall time or standard time.
- **LMT (local mean time):** the sun-based local time places used before standard zones, like `+05:53:28` for Kolkata before 1854.
- **tz database (IANA, "Olson"):** the shared, volunteer-maintained list of every zone's history; `2026f` is its version.
- **Link (alias):** an id that is just another name for a zone (`Asia/Calcutta` → `Asia/Kolkata`).
- **Epoch second:** seconds since 1970-01-01T00:00Z.

## 3. The program: my own reader of the JDK's time-zone file, checked against `ZoneRules`
```java
import java.io.*; import java.nio.file.*; import java.time.*; import java.time.zone.*; import java.util.*;
// Backend Day 133: how ZoneId and ZoneRules work inside. Part 1 shows the JDK's answers, part 2 reads the JDK's own lib/tzdb.dat with a
// plain DataInputStream (no reflection), part 3 rebuilds getOffset, getStandardOffset and getValidOffsets/getTransition from the decoded
// arrays and rules and compares them with the real ZoneRules for every zone, part 4 plants bugs. Run: java ZoneLab [dump FILE]
public class ZoneLab {
    static String BUG = ""; static boolean bug(String b) { return BUG.equals(b); }

    // ---- part 2: the file format (TzdbZoneRulesProvider.load + Ser + ZoneRules/ZoneOffsetTransitionRule.readExternal) ----
    static long readEpochSec(DataInput in) throws IOException {
        int hi = in.readByte() & 255;
        if (hi == 255) return in.readLong();                               // 1 marker byte + 8 bytes: any second
        int mid = in.readByte() & 255, lo = in.readByte() & 255;          // 3 bytes: quarter hours since 1825
        long tot = (hi << 16) + (mid << 8) + lo; return tot * 900 - 4575744000L;
    }
    static int readOffset(DataInput in) throws IOException {
        int b = bug("offset-unsigned") ? in.readByte() & 255 : in.readByte(); // signed byte: -72..72 quarter hours
        return b == 127 ? in.readInt() : b * 900;                          // 127 = "exact seconds follow"
    }
    static final class Rule {   // one recurring rule, e.g. "last Sunday in March at 01:00 UTC, +00:00 -> +01:00"
        int month, dom, dow, secOfDay, defn, std, before, after; boolean endOfDay;
        long transition(int year) {                                        // createTransition(year).toEpochSecond()
            int day; long days;
            if (dom < 0) { day = monthLen(year, month) + (bug("dom-neg") ? 0 : 1) + dom; days = daysFromCivil(year, month, day); if (dow != 0) days -= Math.floorMod(dayOfWeek(days) - dow, 7); }
            else { days = daysFromCivil(year, month, dom); if (dow != 0) days += Math.floorMod(dow - dayOfWeek(days), 7); }
            if (endOfDay && !bug("endofday")) days++;
            long local = days * 86400 + secOfDay;                          // the rule's own clock
            if (defn == 0 && !bug("utc-as-wall")) local += before;         // UTC: convert to wall-before
            else if (defn == 2) local += before - std;                     // STANDARD
            return local - before;                                         // wall-before local -> epoch second
        }
    }
    static Rule readRule(DataInput in) throws IOException {
        int d = in.readInt(); Rule r = new Rule();
        r.month = d >>> 28; r.dom = ((d & (63 << 22)) >>> 22) - 32; r.dow = (d & (7 << 19)) >>> 19;
        int time = (d & (31 << 14)) >>> 14; r.defn = (d & (3 << 12)) >>> 12; int std = (d & (255 << 4)) >>> 4, bef = (d & (3 << 2)) >>> 2, aft = d & 3;
        r.secOfDay = time == 31 ? in.readInt() : (time % 24) * 3600; r.endOfDay = time == 24;
        r.std = std == 255 ? in.readInt() : (std - 128) * 900;
        r.before = bef == 3 ? in.readInt() : r.std + bef * 1800; r.after = aft == 3 ? in.readInt() : r.std + aft * 1800;
        return r;
    }
    static final class MyRules {
        long[] stdTrans; int[] stdOff; long[] savTrans; int[] wallOff; Rule[] last; long[] local; // local: two local seconds per transition
        Map<Integer, long[]> cache = new HashMap<>();
        MyRules(DataInput in) throws IOException {
            if (in.readByte() != 1) throw new IOException("not ZRULES");
            int n = in.readInt(); stdTrans = new long[n]; for (int i = 0; i < n; i++) stdTrans[i] = readEpochSec(in);
            stdOff = new int[n + 1]; for (int i = 0; i <= n; i++) stdOff[i] = readOffset(in);
            n = in.readInt(); savTrans = new long[n]; for (int i = 0; i < n; i++) savTrans[i] = readEpochSec(in);
            wallOff = new int[n + 1]; for (int i = 0; i <= n; i++) wallOff[i] = readOffset(in);
            last = new Rule[in.readByte()]; for (int i = 0; i < last.length; i++) last[i] = readRule(in);
            buildLocal();
        }
        MyRules(long[] st, int[] so, long[] sv, int[] wo, Rule[] l) { stdTrans = st; stdOff = so; savTrans = sv; wallOff = wo; last = l; buildLocal(); }
        void buildLocal() {
            int n = savTrans.length; local = new long[2 * n];
            for (int i = 0; i < n; i++) {                                  // gap: (before, after); overlap: (after, before), as the constructor does
                long b = savTrans[i] + wallOff[i], a = savTrans[i] + wallOff[i + 1];
                boolean gap = wallOff[i + 1] > wallOff[i]; local[2 * i] = gap ? b : a; local[2 * i + 1] = gap ? a : b;
            }
        }
        long[] yearTransitions(int y) { return cache.computeIfAbsent(y, k -> { long[] t = new long[last.length]; for (int i = 0; i < t.length; i++) t[i] = last[i].transition(y); return t; }); }
        int offset(long e) {                                               // getOffset(Instant)
            if (savTrans.length == 0) return wallOff[0];
            if (last.length > 0 && e > savTrans[savTrans.length - 1]) {
                int lastWall = wallOff[wallOff.length - 1]; long[] t = yearTransitions(yearOf(Math.floorDiv(e + lastWall, 86400)));
                for (int i = 0; i < t.length; i++) if (bug("last-le") ? e <= t[i] : e < t[i]) return last[i].before;
                return last[t.length - 1].after;
            }
            int i = Arrays.binarySearch(savTrans, e); if (i < 0) i = bug("search-1") ? -i - 1 : -i - 2;
            return wallOff[Math.min(i + 1, wallOff.length - 1)];
        }
        int stdOffset(long e) {                                            // getStandardOffset(Instant)
            if (stdTrans.length == 0) return stdOff[0];
            int i = Arrays.binarySearch(stdTrans, e); if (i < 0) i = -i - 2; return stdOff[bug("std-index") ? Math.max(i, 0) : i + 1];
        }
        // getOffsetInfo(LocalDateTime) as a local second: {offset} normal, {before, after, epochSecond, 0} gap, {before, after, epochSecond, 1} overlap
        long[] info(long L) {
            if (savTrans.length == 0) return new long[]{wallOff[0]};
            if (last.length > 0 && L > local[local.length - 1]) {
                long[] t = yearTransitions(yearOf(Math.floorDiv(L, 86400))); long[] inf = null;
                for (int i = 0; i < t.length; i++) { Rule r = last[i]; inf = find(L, t[i], r.before, r.after); if (inf.length > 1 || inf[0] == r.before) return inf; }
                return inf;
            }
            int i = Arrays.binarySearch(local, L);
            if (i == -1) return new long[]{wallOff[0]};
            if (i < 0) i = -i - 2; else if (!bug("dup-local") && i < local.length - 1 && local[i] == local[i + 1]) i++;
            if ((i & 1) == 0) { int b = wallOff[i / 2], a = wallOff[i / 2 + 1]; long e = savTrans[i / 2];
                return a > b ? new long[]{b, a, bug("gap-start") ? local[i + 1] - b : e, 0} : new long[]{b, a, e, 1}; }
            return new long[]{wallOff[i / 2 + 1]};
        }
        static long[] find(long L, long e, long b, long a) {               // findOffsetInfo
            long lb = e + b, la = e + a;
            if (a > b) return L < lb ? new long[]{b} : L < la ? new long[]{b, a, e, 0} : new long[]{a};
            return L >= lb ? new long[]{a} : L < la ? new long[]{b} : new long[]{b, a, e, 1};
        }
    }
    // ---- plain calendar arithmetic (Howard Hinnant's days_from_civil), so the rule code doesn't lean on LocalDate ----
    static long daysFromCivil(long y, int m, int d) { y -= m <= 2 ? 1 : 0; long era = Math.floorDiv(y, 400); long yoe = y - era * 400; long doy = (153 * (m + (m > 2 ? -3 : 9)) + 2) / 5 + d - 1; return era * 146097 + yoe * 365 + yoe / 4 - yoe / 100 + doy - 719468; }
    static int yearOf(long days) { long z = days + 719468, era = Math.floorDiv(z, 146097), doe = z - era * 146097, yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365, doy = doe - (365 * yoe + yoe / 4 - yoe / 100), mp = (5 * doy + 2) / 153; return (int) (yoe + era * 400 + (mp >= 10 ? 1 : 0)); }
    static int dayOfWeek(long days) { return (int) Math.floorMod(days + 3, 7) + 1; }  // 1970-01-01 was a Thursday (4); Monday = 1
    static int monthLen(int y, int m) { return m == 2 ? (y % 4 == 0 && (y % 100 != 0 || y % 400 == 0) ? 29 : 28) : (m == 4 || m == 6 || m == 9 || m == 11) ? 30 : 31; }

    static String[] regions; static byte[][] blobs; static int[] blobOf; static String version; static int fileBytes;
    static void load() throws IOException {
        byte[] all = Files.readAllBytes(Path.of(System.getProperty("java.home"), "lib", "tzdb.dat")); fileBytes = all.length;
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(all));
        if (in.readByte() != 1 || !in.readUTF().equals("TZDB")) throw new IOException("format");
        int vc = in.readShort(); for (int i = 0; i < vc; i++) version = in.readUTF();
        regions = new String[in.readShort()]; for (int i = 0; i < regions.length; i++) regions[i] = in.readUTF();
        blobs = new byte[in.readShort()][]; for (int i = 0; i < blobs.length; i++) { blobs[i] = new byte[in.readShort()]; in.readFully(blobs[i]); }
        blobOf = new int[regions.length]; Arrays.fill(blobOf, -1);
        for (int v = 0; v < vc; v++) { int n = in.readShort(); for (int j = 0; j < n; j++) { int r = in.readShort(); blobOf[r] = in.readShort() & 0xffff; } }
    }
    static MyRules mine(int r) throws IOException { return new MyRules(new DataInputStream(new ByteArrayInputStream(blobs[blobOf[r]]))); }

    static long checks, failed; static List<String> fails = new ArrayList<>();
    static void ok(boolean c, String what) { checks++; if (!c) { failed++; if (fails.size() < 3) fails.add(what); if (System.getenv("SHOWF") != null && failed < 40) System.err.println(what); } }
    static String off(long s) { return Math.abs(s) <= 64800 ? ZoneOffset.ofTotalSeconds((int) s).getId() : s + " s"; }

    // ---- part 3: compare my rules with the JDK's for one zone ----
    static void compare(String id, ZoneRules z, MyRules m, Random rnd) {
        List<ZoneOffsetTransition> tr = z.getTransitions();
        ok(tr.size() == m.savTrans.length && z.getTransitionRules().size() == m.last.length, id + " sizes");
        List<Long> inst = new ArrayList<>(), loc = new ArrayList<>();
        for (int i = 0; i < Math.min(tr.size(), m.savTrans.length); i++) {
            ZoneOffsetTransition t = tr.get(i);
            ok(t.toEpochSecond() == m.savTrans[i] && t.getOffsetBefore().getTotalSeconds() == m.wallOff[i] && t.getOffsetAfter().getTotalSeconds() == m.wallOff[i + 1], id + " transition " + i);
        }
        for (long e : m.savTrans) for (long d = -1; d <= 1; d++) inst.add(e + d);
        for (long L : m.local) for (long d = -1; d <= 1; d++) loc.add(L + d);
        for (long e : m.stdTrans) for (long d = -1; d <= 1; d++) inst.add(e + d);
        if (m.last.length > 0 && m.savTrans.length == 0) ok(z.nextTransition(Instant.EPOCH) == null && z.getOffset(Instant.parse("2030-07-01T00:00:00Z")).getTotalSeconds() == m.wallOff[0], id + " rules without transitions are ignored");
        else if (m.last.length > 0) {                                      // every rule transition 2026-2110 against nextTransition
            int y0 = Math.max(2026, m.savTrans.length == 0 ? 0 : yearOf(Math.floorDiv(m.savTrans[m.savTrans.length - 1], 86400)) + 1);  // the first year the rules alone decide
            ZoneOffsetTransition t = z.nextTransition(Instant.ofEpochSecond(daysFromCivil(y0, 1, 1) * 86400 - 86400 * 2));
            for (int y = y0; y <= 2110; y++) for (int k = 0; k < m.last.length; k++) {
                long e = m.yearTransitions(y)[k]; ok(t != null && t.toEpochSecond() == e, id + " rule " + y + "/" + k);
                for (long d = -1; d <= 1; d++) { inst.add(e + d); loc.add(e + m.last[k].before + d); loc.add(e + m.last[k].after + d); }
                if (t != null) t = z.nextTransition(t.getInstant());
            }
        }
        for (int i = 0; i < 150; i++) { inst.add(-5_000_000_000L + (long) (rnd.nextDouble() * 18_000_000_000L)); loc.add(-5_000_000_000L + (long) (rnd.nextDouble() * 18_000_000_000L)); }
        for (long e : inst) {
            Instant I = Instant.ofEpochSecond(e);
            ok(z.getOffset(I).getTotalSeconds() == m.offset(e), id + " offset at " + I + ": JDK " + z.getOffset(I) + ", mine " + off(m.offset(e)));
            ok(z.getStandardOffset(I).getTotalSeconds() == m.stdOffset(e), id + " standard at " + I);
        }
        for (long L : loc) {
            LocalDateTime ldt = LocalDateTime.ofEpochSecond(L, 0, ZoneOffset.UTC); long[] inf = m.info(L);
            List<ZoneOffset> v = z.getValidOffsets(ldt); ZoneOffsetTransition t = z.getTransition(ldt);
            boolean same = inf.length == 1 ? v.size() == 1 && v.get(0).getTotalSeconds() == inf[0] && t == null
                : t != null && t.toEpochSecond() == inf[2] && t.getOffsetBefore().getTotalSeconds() == inf[0] && t.getOffsetAfter().getTotalSeconds() == inf[1] && v.size() == (int) inf[3] * 2;
            ok(same, id + " local " + ldt + ": JDK " + v + ", mine " + Arrays.toString(inf));
        }
    }
    static void runAll(String label) throws IOException {
        checks = 0; failed = 0; fails.clear(); Random rnd = new Random(13300);
        for (int r = 0; r < regions.length; r++) compare(regions[r], ZoneId.of(regions[r]).getRules(), mine(r), rnd);
        long realChecks = checks, realFailed = failed;
        for (int i = 0; i < 3000; i++) synthetic(rnd);                     // made-up zones: the corners the real data never uses
        System.out.println(label + ": real zones " + String.format("%,d", realChecks) + " checks, " + String.format("%,d", realFailed) + " failed; made-up zones and rules " + String.format("%,d", checks - realChecks) + " checks, " + String.format("%,d", failed - realFailed) + " failed" + (fails.isEmpty() ? "" : "  e.g. " + fails.get(0)));
        if (true) return;
        System.out.println(label + ": " + String.format("%,d", checks) + " checks, " + String.format("%,d", failed) + " failed" + (fails.isEmpty() ? "" : "  e.g. " + fails.get(0)));
    }

    static Rule myRule(ZoneOffsetTransitionRule j) {
        Rule r = new Rule(); r.month = j.getMonth().getValue(); r.dom = j.getDayOfMonthIndicator(); r.dow = j.getDayOfWeek() == null ? 0 : j.getDayOfWeek().getValue();
        r.secOfDay = j.getLocalTime().toSecondOfDay(); r.endOfDay = j.isMidnightEndOfDay(); r.defn = j.getTimeDefinition().ordinal();
        r.std = j.getStandardOffset().getTotalSeconds(); r.before = j.getOffsetBefore().getTotalSeconds(); r.after = j.getOffsetAfter().getTotalSeconds(); return r;
    }
    static ZoneOffsetTransitionRule randomRule(Random rnd, int month, int std, int before, int after) {
        int dom = rnd.nextBoolean() ? -1 - rnd.nextInt(28) : 1 + rnd.nextInt(month == 2 ? 28 : 30);
        boolean eod = rnd.nextInt(5) == 0; LocalTime t = eod ? LocalTime.MIDNIGHT : rnd.nextBoolean() ? LocalTime.of(rnd.nextInt(24), 0) : LocalTime.ofSecondOfDay(rnd.nextInt(86400));
        return ZoneOffsetTransitionRule.of(Month.of(month), dom, rnd.nextInt(3) == 0 ? null : DayOfWeek.of(1 + rnd.nextInt(7)), t, eod,
            ZoneOffsetTransitionRule.TimeDefinition.values()[rnd.nextInt(3)], ZoneOffset.ofTotalSeconds(std), ZoneOffset.ofTotalSeconds(before), ZoneOffset.ofTotalSeconds(after));
    }
    static void synthetic(Random rnd) {
        int std = (rnd.nextInt(105) - 48) * 900, wall = std; long t = -3_000_000_000L + rnd.nextInt(1_000_000_000);
        List<ZoneOffsetTransition> tr = new ArrayList<>(); List<ZoneOffsetTransition> st = new ArrayList<>(); List<Long> sv = new ArrayList<>(), stl = new ArrayList<>(); List<Integer> wo = new ArrayList<>(List.of(wall)), so = new ArrayList<>(List.of(std));
        int n = rnd.nextInt(9);
        for (int i = 0; i < n; i++) {
            int d = (rnd.nextBoolean() ? 1 : -1) * 900 * (1 + rnd.nextInt(rnd.nextBoolean() ? 4 : 20)); int w2 = Math.max(-64800, Math.min(64800, wall + d)); if (w2 == wall) continue;
            tr.add(ZoneOffsetTransition.of(LocalDateTime.ofEpochSecond(t + wall, 0, ZoneOffset.UTC), ZoneOffset.ofTotalSeconds(wall), ZoneOffset.ofTotalSeconds(w2)));
            sv.add(t); wo.add(w2); int prev = wall; wall = w2;
            t += rnd.nextInt(3) == 0 ? Math.abs(w2 - prev) : rnd.nextInt(3) == 0 ? 1 + rnd.nextInt(7200) : 1 + rnd.nextInt(300_000_000);   // sometimes exactly the jump: a gap's end meets the next overlap
        }
        if (rnd.nextBoolean() && !sv.isEmpty()) { long e = sv.get(0) + 1; int s2 = (rnd.nextInt(105) - 48) * 900; if (s2 != std) { st.add(ZoneOffsetTransition.of(LocalDateTime.ofEpochSecond(e + std, 0, ZoneOffset.UTC), ZoneOffset.ofTotalSeconds(std), ZoneOffset.ofTotalSeconds(s2))); stl.add(e); so.add(s2); std = s2; } }
        List<ZoneOffsetTransitionRule> last = new ArrayList<>();
        if (rnd.nextBoolean() && wall <= 61200) { last.add(randomRule(rnd, 3, std, wall, wall + 3600)); last.add(randomRule(rnd, 10, std, wall + 3600, wall)); }
        ZoneRules z = ZoneRules.of(ZoneOffset.ofTotalSeconds(so.get(0)), ZoneOffset.ofTotalSeconds(wo.get(0)), st, tr, last);
        Rule[] mr = last.stream().map(ZoneLab::myRule).toArray(Rule[]::new);
        MyRules m = new MyRules(stl.stream().mapToLong(x -> x).toArray(), so.stream().mapToInt(x -> x).toArray(), sv.stream().mapToLong(x -> x).toArray(), wo.stream().mapToInt(x -> x).toArray(), mr);
        compare("made-up zone (" + tr.size() + " transitions, " + last.size() + " rules)", z, m, rnd);
        for (int i = 0; i < 6; i++) {                                      // a random rule's createTransition in a random year
            int mo = 1 + rnd.nextInt(12), s0 = (rnd.nextInt(97) - 48) * 900; ZoneOffsetTransitionRule j = randomRule(rnd, mo, s0, s0, s0 + 1800 * (1 + rnd.nextInt(2))); int y = 1800 + rnd.nextInt(500);
            ok(j.createTransition(y).toEpochSecond() == myRule(j).transition(y), "rule " + j + " in " + y);
        }
    }

    public static void main(String[] a) throws Exception {
        if (a.length == 2 && a[0].equals("dump")) { dump(a[1]); return; }
        System.out.println("== 1. The JDK's answers ==");
        for (String s : new String[]{"Asia/Kolkata", "Asia/Calcutta", "+05:30", "UTC+05:30", "GMT", "Z", "UT-3", "IST"}) {
            try { ZoneId z = ZoneId.of(s); System.out.printf("ZoneId.of(%-14s -> %-15s %-10s fixed %-5s now %s%n", "\"" + s + "\")", z.getId(), z.getClass().getSimpleName(), z.getRules().isFixedOffset(), z.getRules().getOffset(Instant.parse("2026-12-09T00:00:00Z"))); }
            catch (DateTimeException e) { System.out.println("ZoneId.of(\"" + s + "\") -> " + e.getClass().getSimpleName() + ": " + e.getMessage()); }
        }
        System.out.println("ZoneId.SHORT_IDS.get(\"IST\") = " + ZoneId.SHORT_IDS.get("IST") + "; ZoneId.of(\"IST\", SHORT_IDS) = " + ZoneId.of("IST", ZoneId.SHORT_IDS));
        ZoneRules k = ZoneId.of("Asia/Kolkata").getRules();
        System.out.println("Asia/Kolkata transitions (" + k.getTransitions().size() + "), recurring rules " + k.getTransitionRules().size() + ":");
        for (ZoneOffsetTransition t : k.getTransitions()) System.out.println("  " + t.getInstant() + "  " + t.getOffsetBefore() + " -> " + t.getOffsetAfter() + (t.isGap() ? "  gap" : "  overlap") + " (local " + t.getDateTimeBefore() + ")");
        ZoneRules ny = ZoneId.of("America/New_York").getRules();
        System.out.println("America/New_York: " + ny.getTransitions().size() + " transitions up to " + ny.getTransitions().get(ny.getTransitions().size() - 1).getInstant() + ", then rules:");
        for (ZoneOffsetTransitionRule r : ny.getTransitionRules()) System.out.println("  " + r);
        for (String s : new String[]{"2026-03-08T02:30", "2026-11-01T01:30", "2026-07-01T12:00"}) {
            LocalDateTime l = LocalDateTime.parse(s); System.out.println("  " + s + ": valid offsets " + ny.getValidOffsets(l) + ", transition " + ny.getTransition(l) + ", ZonedDateTime.of -> " + ZonedDateTime.of(l, ZoneId.of("America/New_York")).toOffsetDateTime());
        }
        for (String s : new String[]{"Australia/Lord_Howe", "Asia/Kathmandu", "Pacific/Kiritimati", "Europe/Dublin", "Africa/Casablanca"}) {
            ZoneRules z = ZoneId.of(s).getRules(); Instant j = Instant.parse("2026-01-15T00:00:00Z"), u = Instant.parse("2026-07-15T00:00:00Z");
            System.out.printf("  %-20s Jan %s (std %s, dst %s)  Jul %s (std %s, dst %s)  rules %d%n", s, z.getOffset(j), z.getStandardOffset(j), z.isDaylightSavings(j), z.getOffset(u), z.getStandardOffset(u), z.isDaylightSavings(u), z.getTransitionRules().size());
        }
        System.out.println("LMT: Asia/Kolkata in 1850 is " + k.getOffset(Instant.parse("1850-01-01T00:00:00Z")) + ", America/New_York " + ny.getOffset(Instant.parse("1850-01-01T00:00:00Z")));

        System.out.println("\n== 2. Reading lib/tzdb.dat myself ==");
        load(); Set<Integer> used = new HashSet<>(); for (int b : blobOf) used.add(b);
        long rulesBytes = 0; int withLast = 0, maxSav = 0, fixed = 0, e3 = 0, e9 = 0, o1 = 0, o5 = 0; String maxId = "";
        for (byte[] b : blobs) rulesBytes += b.length;
        for (int r = 0; r < regions.length; r++) {
            MyRules m = mine(r); if (m.last.length > 0) withLast++; if (m.savTrans.length == 0) fixed++; if (m.savTrans.length > maxSav) { maxSav = m.savTrans.length; maxId = regions[r]; }
        }
        for (byte[] b : blobs) {   // count the two encodings inside each blob by re-reading it with counters
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(b)); in.readByte();
            for (int part = 0; part < 2; part++) { int n = in.readInt(); for (int i = 0; i < n; i++) { int h = in.readUnsignedByte(); if (h == 255) { in.readLong(); e9++; } else { in.readShort(); e3++; } }
                for (int i = 0; i <= n; i++) { if (in.readByte() == 127) { in.readInt(); o5++; } else o1++; } }
        }
        System.out.println("version " + version + ", file " + String.format("%,d", fileBytes) + " bytes, " + regions.length + " region ids, " + blobs.length + " distinct rule blobs (" + String.format("%,d", rulesBytes) + " bytes), every blob used: " + (used.size() == blobs.length));
        System.out.println("ids sharing a blob with another id: " + (regions.length - blobs.length) + " more ids than blobs; Asia/Calcutta and Asia/Kolkata share blob " + blobOf[Arrays.asList(regions).indexOf("Asia/Calcutta")] + " = " + blobOf[Arrays.asList(regions).indexOf("Asia/Kolkata")]);
        System.out.println("zones with recurring rules " + withLast + ", fixed (no savings transitions) " + fixed + ", most transitions " + maxSav + " (" + maxId + ")");
        System.out.println("epoch seconds stored in 3 bytes " + String.format("%,d", e3) + ", in 9 bytes " + e9 + "; offsets in 1 byte " + String.format("%,d", o1) + ", in 5 bytes " + o5);
        int domNeg = 0, eod = 0, dupLocal = 0, nRules = 0; int[] defs = new int[3];
        for (int r = 0; r < regions.length; r++) { MyRules m = mine(r);
            for (Rule x : m.last) { nRules++; if (x.dom < 0) domNeg++; if (x.endOfDay) eod++; defs[x.defn]++; }
            for (int i = 0; i + 1 < m.local.length; i++) if (m.local[i] == m.local[i + 1] && i % 2 == 1) dupLocal++; }
        System.out.println("recurring rules in all zones " + nRules + ": UTC " + defs[0] + ", WALL " + defs[1] + ", STANDARD " + defs[2] + "; counted back from the month end " + domNeg + ", at 24:00 " + eod + "; an overlap starting exactly where a gap ends " + dupLocal);
        MyRules km = mine(Arrays.asList(regions).indexOf("Asia/Kolkata"));
        System.out.println("Asia/Kolkata decoded: stdTrans " + km.stdTrans.length + ", savTrans " + km.savTrans.length + ", wall offsets " + Arrays.toString(Arrays.stream(km.wallOff).mapToObj(ZoneLab::off).toArray()) + ", blob " + blobs[blobOf[Arrays.asList(regions).indexOf("Asia/Kolkata")]].length + " bytes");
        MyRules nm = mine(Arrays.asList(regions).indexOf("America/New_York")); Rule r0 = nm.last[0];
        System.out.println("New_York rule 0 decoded: month " + r0.month + ", dom " + r0.dom + ", dow " + r0.dow + ", time " + r0.secOfDay + " s, defn " + r0.defn + ", std " + off(r0.std) + ", " + off(r0.before) + " -> " + off(r0.after) + "; 2026 at " + Instant.ofEpochSecond(r0.transition(2026)));

        System.out.println("\n== 3. My rules against the JDK's, every zone ==");
        runAll("correct");
        if (System.getenv("ONLYCORRECT") != null) return;
        System.out.println("\n== 4. Planted bugs ==");
        for (String b : new String[]{"offset-unsigned", "dom-neg", "endofday", "utc-as-wall", "last-le", "search-1", "std-index", "dup-local", "gap-start"}) { BUG = b; runAll(String.format("%-16s", b)); }
        BUG = "";
    }
    static void dump(String file) throws Exception {   // for xcheck.py: zone, epoch second, offset seconds
        load(); Random rnd = new Random(13301);
        try (PrintWriter w = new PrintWriter(file)) {
            for (int r = 0; r < regions.length; r++) { MyRules m = mine(r); ZoneRules z = ZoneId.of(regions[r]).getRules(); List<Long> es = new ArrayList<>();
                for (long e : m.savTrans) { es.add(e - 1); es.add(e); }
                for (int y = 2026; y <= 2060 && m.last.length > 0; y++) for (long e : m.yearTransitions(y)) { es.add(e - 1); es.add(e); }
                for (int i = 0; i < 100; i++) es.add(-2_000_000_000L + (long) (rnd.nextDouble() * 6_000_000_000L));
                for (long e : es) w.println(regions[r] + " " + e + " " + z.getOffset(Instant.ofEpochSecond(e)).getTotalSeconds());
            }
        }
    }
}
```

Real output (JDK 21):

```text
== 1. The JDK's answers ==
ZoneId.of("Asia/Kolkata") -> Asia/Kolkata    ZoneRegion fixed false now +05:30
ZoneId.of("Asia/Calcutta") -> Asia/Calcutta   ZoneRegion fixed false now +05:30
ZoneId.of("+05:30")      -> +05:30          ZoneOffset fixed true  now +05:30
ZoneId.of("UTC+05:30")   -> UTC+05:30       ZoneRegion fixed true  now +05:30
ZoneId.of("GMT")         -> GMT             ZoneRegion fixed true  now Z
ZoneId.of("Z")           -> Z               ZoneOffset fixed true  now Z
ZoneId.of("UT-3")        -> UT-03:00        ZoneRegion fixed true  now -03:00
ZoneId.of("IST") -> ZoneRulesException: Unknown time-zone ID: IST
ZoneId.SHORT_IDS.get("IST") = Asia/Kolkata; ZoneId.of("IST", SHORT_IDS) = Asia/Kolkata
Asia/Kolkata transitions (7), recurring rules 0:
  1854-06-27T18:06:32Z  +05:53:28 -> +05:53:20  overlap (local 1854-06-28T00:00)
  1869-12-31T18:06:40Z  +05:53:20 -> +05:21:10  overlap (local 1870-01-01T00:00)
  1905-12-31T18:38:50Z  +05:21:10 -> +05:30  gap (local 1906-01-01T00:00)
  1941-09-30T18:30:00Z  +05:30 -> +06:30  gap (local 1941-10-01T00:00)
  1942-05-14T17:30:00Z  +06:30 -> +05:30  overlap (local 1942-05-15T00:00)
  1942-08-31T18:30:00Z  +05:30 -> +06:30  gap (local 1942-09-01T00:00)
  1945-10-14T17:30:00Z  +06:30 -> +05:30  overlap (local 1945-10-15T00:00)
America/New_York: 177 transitions up to 2008-11-02T06:00:00Z, then rules:
  TransitionRule[Gap -05:00 to -04:00, SUNDAY on or after MARCH 8 at 02:00 WALL, standard offset -05:00]
  TransitionRule[Overlap -04:00 to -05:00, SUNDAY on or after NOVEMBER 1 at 02:00 WALL, standard offset -05:00]
  2026-03-08T02:30: valid offsets [], transition Transition[Gap at 2026-03-08T02:00-05:00 to -04:00], ZonedDateTime.of -> 2026-03-08T03:30-04:00
  2026-11-01T01:30: valid offsets [-04:00, -05:00], transition Transition[Overlap at 2026-11-01T02:00-04:00 to -05:00], ZonedDateTime.of -> 2026-11-01T01:30-04:00
  2026-07-01T12:00: valid offsets [-04:00], transition null, ZonedDateTime.of -> 2026-07-01T12:00-04:00
  Australia/Lord_Howe  Jan +11:00 (std +10:30, dst true)  Jul +10:30 (std +10:30, dst false)  rules 2
  Asia/Kathmandu       Jan +05:45 (std +05:45, dst false)  Jul +05:45 (std +05:45, dst false)  rules 0
  Pacific/Kiritimati   Jan +14:00 (std +14:00, dst false)  Jul +14:00 (std +14:00, dst false)  rules 0
  Europe/Dublin        Jan Z (std Z, dst false)  Jul +01:00 (std Z, dst true)  rules 2
  Africa/Casablanca    Jan +01:00 (std Z, dst true)  Jul +01:00 (std Z, dst true)  rules 0
LMT: Asia/Kolkata in 1850 is +05:53:28, America/New_York -04:56:02

== 2. Reading lib/tzdb.dat myself ==
version 2026f, file 103,988 bytes, 604 region ids, 349 distinct rule blobs (90,004 bytes), every blob used: true
ids sharing a blob with another id: 255 more ids than blobs; Asia/Calcutta and Asia/Kolkata share blob 167 = 167
zones with recurring rules 196, fixed (no savings transitions) 49, most transitions 311 (Asia/Hebron)
epoch seconds stored in 3 bytes 18,285, in 9 bytes 854; offsets in 1 byte 19,029, in 5 bytes 808
recurring rules in all zones 392: UTC 160, WALL 186, STANDARD 46; counted back from the month end 0, at 24:00 0; an overlap starting exactly where a gap ends 0
Asia/Kolkata decoded: stdTrans 3, savTrans 7, wall offsets [+05:53:28, +05:53:20, +05:21:10, +05:30, +06:30, +05:30, +06:30, +05:30], blob 112 bytes
New_York rule 0 decoded: month 3, dom 8, dow 7, time 7200 s, defn 1, std -05:00, -05:00 -> -04:00; 2026 at 2026-03-08T07:00:00Z

== 3. My rules against the JDK's, every zone ==
correct: real zones 1,093,516 checks, 0 failed; made-up zones and rules 4,555,834 checks, 0 failed

== 4. Planted bugs ==
offset-unsigned : real zones 1,093,516 checks, 325,715 failed; made-up zones and rules 4,555,834 checks, 0 failed  e.g. Africa/Bissau transition 0
dom-neg         : real zones 1,093,516 checks, 0 failed; made-up zones and rules 4,555,834 checks, 394,962 failed  e.g. made-up zone (3 transitions, 2 rules) rule 2027/1
endofday        : real zones 1,093,516 checks, 0 failed; made-up zones and rules 4,555,834 checks, 375,940 failed  e.g. rule TransitionRule[Gap +05:45 to +06:45, SUNDAY on or before last day minus 25 of JUNE at 24:00 STANDARD, standard offset +05:45] in 2086
utc-as-wall     : real zones 1,093,516 checks, 94,027 failed; made-up zones and rules 4,555,834 checks, 533,219 failed  e.g. Africa/Ceuta rule 2026/0
last-le         : real zones 1,093,516 checks, 33,056 failed; made-up zones and rules 4,555,834 checks, 232,390 failed  e.g. Africa/Cairo offset at 2026-04-23T22:00:00Z: JDK +03:00, mine +02:00
search-1        : real zones 1,093,516 checks, 87,243 failed; made-up zones and rules 4,555,834 checks, 84,005 failed  e.g. Africa/Abidjan offset at 1912-01-01T00:16:07Z: JDK -00:16:08, mine Z
std-index       : real zones 1,093,516 checks, 249,626 failed; made-up zones and rules 4,555,834 checks, 549,596 failed  e.g. Africa/Abidjan standard at 1912-01-01T00:16:08Z
dup-local       : real zones 1,093,516 checks, 0 failed; made-up zones and rules 4,555,834 checks, 994 failed  e.g. made-up zone (8 transitions, 0 rules) local 1884-08-18T07:19:03: JDK [], mine [26100]
gap-start       : real zones 1,093,516 checks, 44,487 failed; made-up zones and rules 4,555,834 checks, 20,076 failed  e.g. Africa/Abidjan local 1912-01-01T00:00: JDK [], mine [-968, 0, -1830382064, 0]
```

What the output shows:
- **Part 1:** India's 7 transitions are all history: LMT `+05:53:28` until 1854, then `+05:53:20` and `+05:21:10` (from memory: Howrah and then Madras mean time, per the tz file's comments), IST `+05:30` from 1906, and war time `+06:30` twice between 1941 and 1945. No recurring rules. New York's history ends in November 2008 and two rules take over; at 02:30 on 8 March 2026 there is no valid offset, and at 01:30 on 1 November there are two. Lord Howe Island moves its clocks by 30 minutes; Dublin's "standard" is winter time; Casablanca shows `+01:00` with daylight saving "on" in both January and July (its standard offset here is `Z`) and has no recurring rules: this data lists its changes year by year instead.
- **Part 2:** 604 ids share 349 blobs. Every recurring rule in the real data counts forward from a day ("Sunday on or after the 25th"), never back from the month end, never at 24:00, and no overlap starts where a gap ends. Those three code paths only run in the made-up zones.
- **Parts 3 and 4:** 0 differences from the real `ZoneRules`; each planted bug is caught. Three are caught **only** by the made-up zones (counting back from the month end, 24:00, an overlap right after a gap), so a test of real zones alone would have missed them. The unsigned-offset bug fails 0 made-up checks because those zones are built through `ZoneRules.of`, not decoded from bytes.

**The independent check** (`java ZoneLab dump /tmp/dump.txt && python3 xcheck.py /tmp/dump.txt`):
```python
# Independent check for Backend Day 133: the JDK's ZoneRules.getOffset (dumped by `java ZoneLab dump FILE`) against Python's zoneinfo,
# which reads the system's compiled TZif files (/usr/share/zoneinfo, tzdata 2026f) with its own code. Usage: python3 xcheck.py FILE
import sys, collections, datetime, zoneinfo
from zoneinfo import ZoneInfo
py = zoneinfo.available_timezones(); rows = [l.split() for l in open(sys.argv[1])]
same = diff = skipped = 0; byzone = collections.Counter(); ex = {}; zones = set()
for z, e, off in rows:
    if z not in py: skipped += 1; zones.add(z); continue
    e = int(e); o = \
        int(datetime.datetime.fromtimestamp(e, datetime.timezone.utc).astimezone(ZoneInfo(z)).utcoffset().total_seconds())
    if o == int(off): same += 1
    else: diff += 1; byzone[z] += 1; ex.setdefault(z, (e, off, o))
print(f'rows {len(rows):,}: equal {same:,}, differ {diff:,}, zone not in Python {skipped} rows ({len(zones)} ids: {" ".join(sorted(zones))})')
for z, c in byzone.most_common(12):
    e, j, p = ex[z]; print(f'  {z}: {c} differ, e.g. {datetime.datetime.fromtimestamp(e, datetime.timezone.utc):%Y-%m-%d %H:%M:%S}Z Java {j} s, Python {p} s')
# test of the test: change 100 Java offsets in a copy, all must be flagged
import random; R = random.Random(13302); idx = set(); good = [i for i, r in enumerate(rows) if r[0] in py]
while len(idx) < 100: idx.add(R.choice(good))
flag = sum(int(datetime.datetime.fromtimestamp(int(rows[i][1]), datetime.timezone.utc).astimezone(ZoneInfo(rows[i][0])).utcoffset().total_seconds()) != int(rows[i][2]) + 900 for i in idx)
print('test of the test: 100 offsets changed by 15 minutes in a copy, flagged', flag, 'of 100')
# where do the differences lie in time, and are the differing zones links in Java's data (sharing another id's rules)?
late = [(z, e) for z, e, off in rows if z in py and int(datetime.datetime.fromtimestamp(int(e), datetime.timezone.utc).astimezone(ZoneInfo(z)).utcoffset().total_seconds()) != int(off) and int(e) >= 0]
print(f'differences at or after 1970-01-01: {len(late)}', sorted(set(z for z, e in late))[:10])
first = {}
for z, e, off in rows:
    if z in py and int(datetime.datetime.fromtimestamp(int(e), datetime.timezone.utc).astimezone(ZoneInfo(z)).utcoffset().total_seconds()) != int(off): first[z] = max(first.get(z, -10**12), int(e))
print('zones with any difference:', len(first), '| latest difference:', max(((datetime.datetime.fromtimestamp(e, datetime.timezone.utc).strftime('%Y-%m-%d'), z) for z, e in first.items())))
```

Real output:

```text
rows 146,492: equal 140,540, differ 1,940, zone not in Python 4012 rows (13 ids: SystemV/AST4 SystemV/AST4ADT SystemV/CST6 SystemV/CST6CDT SystemV/EST5 SystemV/EST5EDT SystemV/HST10 SystemV/MST7 SystemV/MST7MDT SystemV/PST8 SystemV/PST8PDT SystemV/YST9 SystemV/YST9YDT)
  Europe/Amsterdam: 117 differ, e.g. 1892-04-30 23:59:59Z Java 1050 s, Python 1172 s
  America/Nassau: 97 differ, e.g. 1895-01-01 05:17:31Z Java -19052 s, Python -18570 s
  Antarctica/McMurdo: 82 differ, e.g. 1868-11-01 12:20:55Z Java 41944 s, Python 0 s
  Indian/Mayotte: 43 differ, e.g. 1908-04-30 21:32:43Z Java 8836 s, Python 10856 s
  America/Curacao: 42 differ, e.g. 1899-03-28 16:24:24Z Java -15865 s, Python -16547 s
  America/Aruba: 41 differ, e.g. 1899-03-28 16:24:24Z Java -15865 s, Python -16824 s
  Africa/Malabo: 40 differ, e.g. 1905-06-30 23:46:24Z Java 815 s, Python 2108 s
  Africa/Dar_es_Salaam: 39 differ, e.g. 1908-04-30 21:32:43Z Java 8836 s, Python 9428 s
  America/Kralendijk: 39 differ, e.g. 1899-03-28 16:24:24Z Java -15865 s, Python -16547 s
  Africa/Mogadishu: 36 differ, e.g. 1908-04-30 21:32:43Z Java 8836 s, Python 10800 s
  Europe/Stockholm: 34 differ, e.g. 1893-03-31 23:06:31Z Java 3208 s, Python 3614 s
  Africa/Kampala: 33 differ, e.g. 1908-04-30 21:32:43Z Java 8836 s, Python 7780 s
test of the test: 100 offsets changed by 15 minutes in a copy, flagged 100 of 100
differences at or after 1970-01-01: 0 []
zones with any difference: 104 | latest difference: ('1967-12-29', 'Pacific/Majuro')
```

- **0 differences after 1970.** The 13 `SystemV/...` ids are old Java aliases that Python doesn't list.
- **Before 1968**, 104 zones differ: Java's data makes them links (Amsterdam = Brussels, Mayotte = Nairobi, McMurdo = Auckland: checked with `getRules().equals`), while the system files keep each place's own old local times (Amsterdam's LMT `+00:19:32`, shown as 1,172 s). For dates before 1970, two correct programs can disagree; tzdb only promises agreement from 1970.

## 4. Timed: what an offset lookup costs
The fourth pass of each of 3 runs (nanoseconds per call, 2 million calls each; times vary by machine and run):

| What | Run 1 | Run 2 | Run 3 |
|---|---|---|---|
| `getOffset`, New York 1990 (binary search) | 9.2 | 12.3 | 10.0 |
| `getOffset`, New York 2030 (rules, cached year) | 12.2 | 14.1 | 15.1 |
| `getOffset`, New York 2200 (rules, not cached) | 74.9 | 67.3 | 83.3 |
| `ZoneId.of("Asia/Kolkata")` / `"Europe/London"` | 25.0 | 25.5 | 27.4 |

- **The history and the cached rules cost about the same**, 10–15 ns: a binary search over 177 values, or a year calculation and two comparisons.
- **After 2100 a call costs 5–7 times more**, because `LAST_CACHED_YEAR` stops the cache and each call creates two `ZoneOffsetTransition` objects (dates, a weekday adjustment). Nobody notices one call; a loop over far-future dates would.
- **`ZoneId.of` is not free** (a character check, a map lookup and a new `ZoneRegion`): keep the `ZoneId` in a field instead of parsing it per request.

```java
import java.time.*; import java.time.zone.*;
// Backend Day 133, timed: ZoneRules.getOffset(Instant) for America/New_York in 1990 (binary search of the history), 2030 (recurring rules,
// cached per year) and 2200 (past LAST_CACHED_YEAR 2100: two transitions computed on every call), and ZoneId.of("Asia/Kolkata")
public class ZoneTimed {
    public static void main(String[] a) {
        ZoneRules ny = ZoneId.of("America/New_York").getRules(); long sink = 0; int N = 2_000_000;
        long[] base = {Instant.parse("1990-01-01T00:00:00Z").getEpochSecond(), Instant.parse("2030-01-01T00:00:00Z").getEpochSecond(), Instant.parse("2200-01-01T00:00:00Z").getEpochSecond()};
        for (int run = 0; run < 4; run++) {
            double[] ns = new double[4];
            for (int k = 0; k < 3; k++) { long t0 = System.nanoTime(); for (int i = 0; i < N; i++) sink += ny.getOffset(Instant.ofEpochSecond(base[k] + (i * 7919L) % 31_536_000)).getTotalSeconds(); ns[k] = (System.nanoTime() - t0) / (double) N; }
            long t0 = System.nanoTime(); for (int i = 0; i < N; i++) sink += ZoneId.of((i & 1) == 0 ? "Asia/Kolkata" : "Europe/London").hashCode(); ns[3] = (System.nanoTime() - t0) / (double) N;
            System.out.printf("pass %d: getOffset 1990 %.1f ns, 2030 %.1f ns, 2200 %.1f ns; ZoneId.of %.1f ns%n", run + 1, ns[0], ns[1], ns[2], ns[3]);
        }
        System.out.println("(sink " + (sink % 7) + ")");
    }
}
```

## 5. Patterns in production practice
1. **Store the zone id, not the offset**, for anything in the future: a meeting at 09:00 `America/New_York` every week. An offset (`-05:00`) is right only until the next transition. For past events, store the instant (UTC) and, if needed, the zone id.
2. **Decide gaps and overlaps on purpose.** For a daily job at 02:30 in a DST zone, choose: skip, run at 03:30, or run at 02:30 standard time. `ZonedDateTime.of` silently picks "later by the gap"; `withEarlierOffsetAtOverlap` / `withLaterOffsetAtOverlap` pick in an overlap. Asia/Kolkata has had none since 1945, but your users abroad have them.
3. **Keep the tz data fresh.** Governments change rules at short notice; the JDK's data changes only with a JDK update (or Oracle's `tzupdater`, from memory). Log `ZoneRulesProvider.getVersions("UTC")` at startup so you know which version a server uses.
4. **Database and JVM must agree:** PostgreSQL, MySQL and the OS have their own copies of the tz data. Convert in one place.
5. **Validate ids:** `ZoneId.getAvailableZoneIds()` for a drop-down; never accept `"IST"` (India, Israel or Irish?) without `SHORT_IDS` and a decision.

## 6. Java built-ins used today, explained
- **`ZoneId.of(String)`**, **`ZoneId.of(String, Map)`** with **`ZoneId.SHORT_IDS`:** parse an id; the map turns old three-letter names into region ids.
- **`ZoneRules.getOffset(Instant)`**, **`getStandardOffset`**, **`isDaylightSavings`:** the offset at a moment.
- **`ZoneRules.getValidOffsets(LocalDateTime)`** (0, 1 or 2 offsets), **`getTransition(LocalDateTime)`** (the gap or overlap, or `null`).
- **`ZoneRules.getTransitions()`** and **`getTransitionRules()`:** the history and the recurring rules, as lists.
- **`ZoneRules.nextTransition(Instant)`** / **`previousTransition`:** walk through changes.
- **`ZoneRules.of(...)`:** build rules yourself (tests, made-up zones).
- **`ZoneOffsetTransitionRule.of(...)`** and **`createTransition(int year)`:** a rule and its transition in one year.
- **`ZoneRulesProvider.getVersions(id)`:** which tz data version is loaded.
- **`DataInputStream.readUTF/readShort/readByte/readInt/readLong`:** big-endian reads; `readUTF` reads a 2-byte length then modified UTF-8.

## 7. Common mistakes
1. **Storing `+05:30` instead of `Asia/Kolkata`** for future local events: right for India today, wrong for any zone with DST.
2. **`ZoneId.of("IST")`** throws; `TimeZone.getTimeZone("IST")` in old code quietly gives India, and an unknown name gives GMT (from memory). Don't use three-letter names.
3. **Assuming every local time exists once:** a reminder for 02:30 on 8 March 2026 in New York fires at 03:30; one for 01:30 on 1 November could fire twice if you compute instants by hand.
4. **Adding 24 hours instead of one day:** `zdt.plusHours(24)` and `zdt.plusDays(1)` differ on transition days (practice P10).
5. **Testing only with Asia/Kolkata:** no DST since 1945, so gap and overlap bugs never show. Test with New York, London, Lord Howe and Havana.
6. **Old JDK, new rules:** the JVM's tz data is only as new as the JDK build.
7. **Comparing with another system before 1970** and calling the difference a bug.

## 8. Every-corner checklist
- [ ] `ZoneId.of`: offset (`Z`, `+`, `-`), prefixed (`UTC`, `GMT`, `UT`), or region (checked name, provider lookup).
- [ ] `tzdb.dat`: ids → shared blobs, decoded on first use; 3-byte instants, 1-byte offsets, 1-int rules.
- [ ] `getOffset`: `binarySearch`, miss → `-index - 2`, `wallOffsets[index + 1]`; after the history, the year's rule transitions.
- [ ] Cache of rule years only below 2100.
- [ ] Local: two local values per transition; even index = gap or overlap window; equal neighbours → `index++`.
- [ ] Gap → `[]`, `ZonedDateTime` shifts later; overlap → `[before, after]`, `ZonedDateTime` takes the earlier.
- [ ] Rules without history are ignored; a history that runs past today wins over the rules.

## 9. Interview questions with answers
1. **How does Java find the offset of a zone at an instant?** The zone's rules hold a sorted array of transition instants and the offsets between them; a binary search finds the last transition before the instant. After the last listed transition, it computes that year's transitions from up to 15 recurring rules (cached per year until 2100).
2. **Where does the data come from?** From the IANA tz database, compiled into `lib/tzdb.dat` when the JDK is built (from memory); the version is in the file (`2026f` here). Updating it means updating the JDK.
3. **What does `getValidOffsets` return at 02:30 on 8 March 2026 in New York?** An empty list: it's in the spring-forward gap. At 01:30 on 1 November, two offsets: `-04:00` and `-05:00`.
4. **What does `ZonedDateTime.of` do with those?** Gap: moves the time later by the gap's length (03:30 `-04:00`). Overlap: the earlier offset (`-04:00`), unless you call `withLaterOffsetAtOverlap`.
5. **`ZoneOffset` vs `ZoneRegion`?** A fixed offset with no rules vs a named zone with a history. `ZoneId.of("+05:30")` is an offset; `ZoneId.of("UTC+05:30")` is a region with fixed rules.
6. **How does the JDK keep 604 zones small?** Ids share blobs (255 more ids than blobs), blobs stay bytes until used, instants are 3 bytes on quarter hours, offsets 1 byte, rules 1 int: 104 KB in all.
7. **Why can Java and another system disagree about 1930 in Amsterdam?** Different builds of the tz data treat it as a link to Brussels or keep its own history; tzdb only promises agreement from 1970.
8. **What's the cost of `getOffset`?** O(log n) in the history (n ≤ 311), O(1) with rules; about 10–15 ns here, about 75 ns after 2100 (no cache).

## 10. Scenario-based questions
1. **"A nightly job set for 02:30 New York time didn't run on 8 March, and ran twice on 1 November."** That time doesn't exist once a year and repeats once a year. Schedule in UTC, or pick an explicit rule for gaps and overlaps (Section 5).
2. **"A user in Chennai sees meetings shifted by an hour after their colleague in London moved them."** The meeting was stored with London's offset, not the zone id, and London changed to summer time. Store `Europe/London` with the local time.
3. **"After a government changed its DST rule, our servers show the wrong time there."** The JDK's tz data is old. Check `ZoneRulesProvider.getVersions`, update the JDK (or the tz data), and restart.
4. **"Our report counts 23 hours of orders on one day in March for the US store."** That local day really has 23 hours (P10); sum per instant range, not 24 × 3600.
5. **"An API client sends `IST`."** Reject it, or map it with an explicit table you own; `IST` means different things in different places.

## 11. Practice tasks and quick revision
**Practice:** [12 problems](day-133-practice-problems.md): reading a stored instant and offset, writing an instant, decoding a rule's 32-bit word, a rule's transition in a year, `getOffset` by binary search, valid offsets at a local time, resolving a gap or overlap like `ZonedDateTime.of`, `ZoneOffset.of` by hand, the length of a local day, ids that share rules, and the local year of an instant.

**Related days:** dates, times and time zones in use in [Backend Day 37](day-37-dates-times-time-zones.md); `LocalDate`'s day arithmetic in [Backend Day 104](day-104-how-localdate-works-inside.md); binary search in [Backend Day 117](day-117-how-arrays-binarysearch-and-collections-binarysearch-work-inside.md); `Duration` in [Backend Day 122](day-122-how-java-time-duration-works-inside.md); recurring events across DST in [LLD Day 39](../low-level-design/day-39-calendar-recurring-events.md) and next fire times in [LLD Day 101](../low-level-design/day-101-cron-expression-parser-and-next-fire-time.md); streaks across time zones in [HLD Day 120](../system-design/day-120-daily-streaks-with-time-zones-and-freezes.md).

**Quick revision:**
- `ZoneId.of`: offset / prefixed / region; `"IST"` is not an id.
- `tzdb.dat`: 604 ids → 349 blobs, decoded lazily; 3-byte instants, 1-byte offsets, 1-int rules.
- `getOffset` = `binarySearch` + `wallOffsets[index + 1]`, then rules per year (cached until 2100).
- Local time: normal, gap (`[]`, shifted later), overlap (two, earlier chosen).
- Store zone ids for future events, instants for past ones; keep the tz data current.

**Revision plan:**
1. Today: on paper, find Kolkata's offset on 1 June 1942 from the 7 transitions in Section 3, then New York's at 02:30 and 01:30 on the two 2026 transition days.
2. Tomorrow: rewrite `MyRules.offset` and `Rule.transition` from memory.
3. In 3 days: practice problems P05, P07 and P10 again.
4. Re-read the Every-corner checklist and add any trap you fell into to the weak spots.
5. Next morning: the day's flashcards.
