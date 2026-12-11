# System Design Day 112: A 24-Hour Stories Service, like WhatsApp Status or Instagram Stories (keep each story's **audience** fixed when it is posted, hide it the moment it is **24 hours old** whether or not the cleanup job has run, build every person's **tray** of friends with stories from a small **inbox** filled at post time, but **pull** celebrities at read time, show an **unseen ring** using a per-friend **watermark** on the story id, count **view receipts** once per viewer, and delete the photos and videos within a deadline)

**Goal:**
- Design the system end to end: posting (media to object storage, metadata with an expiry time), **fan-out on write** into followers' inboxes for ordinary people, **fan-out on read** for celebrities, the **tray** query (who has stories, unseen first), **opening** a friend's stories from the first unseen one, **view receipts**, privacy (close friends, blocks), deletion and the **cleanup job** with a deadline.
- Understand the core rules: a story is visible to a viewer only if **all** of these hold at the moment of reading: younger than 24 h, not deleted, the viewer follows the author, the author has not blocked the viewer, and the viewer was in the story's audience **when it was posted**. Everything stored for speed (inboxes, caches) is only a **hint**; the rules are checked again at read time.
- Know the trade-off between pushing every story into every follower's inbox (cheap reads, huge writes for celebrities) and pulling at read time (no writes, a read per followee), and why big apps mix both.
- Know the numbers: 300 million stories a day is about **3,500 posts a second** (10 times that at New Year's midnight), **520,000 inbox writes a second**, **145,000 view receipts a second**, and about **180 TB** of live media, which stays small only because everything is deleted after a day.
- Ready for: "Design Instagram Stories", "Design WhatsApp Status", "How do you expire content after 24 hours?", "How do you show which stories are unseen?", "Fan-out on write or read?", "What happens when someone blocks a viewer after posting?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK. The box has 8 CPUs and may be shared with other programs.
- No real stories service was involved:
  - The sizes and rates in the estimates are my assumptions (500 million daily users, 30% posting, 150 followers per story, 555 KB per story); I didn't check any of them.
  - The users, their follows, posts, views, blocks and deletes come from seeds.
  - What I say about how WhatsApp, Instagram or Snapchat behave is from memory, not checked on the box. The code is my model, not theirs.
- `StoryEstimates` and `StorySim` print the same output every run: the same md5 on 6 runs (`d58e06ed` and `2ea81662`), and the pasted outputs are a 7th run.
- `StoryBench` times building one tray two ways. Its timings are ranges over 7 runs (6 before the build plus the one pasted).
- **The simulation (`StorySim`), with its checks:** 400 users (8 of them celebrities followed by about 60% of everyone), **3 days, minute by minute**. People post (sometimes 2 to 5 stories in the same minute), some stories are for close friends only, people follow, unfollow, block, unblock, delete stories and change their close-friends lists; people load their tray, open a friend's stories and watch some of them; authors look at their view counts; a cleanup job runs every hour. Two worlds: **normal** and **festival** (Diwali night: 4 times the posts, bigger bursts, more deletes).
  - **The checks, after every query:** the service's answer is compared with a **brute-force truth** computed from scratch from the full list of stories and a log of every (viewer, story) view, with no inbox and no watermark: **tray wrong**, **stories wrong** (the list shown when a friend's stories are opened), **receipts wrong** (view counts), **expired/deleted shown**, **blocked viewer saw**, and **media past SLA** (a photo or video still stored 2 hours after its story expired or was deleted).
  - Each world ran in three modes: **push-all** (every story into every follower's inbox), **hybrid** (celebrities pulled at read time) and **pull-all** (no inboxes).
  - **An independent check:** `xcheck.py` replays the dumped operations of both hybrid runs in Python, computes every tray, story list and view count from scratch, and compares them with the Java service's answers (section 9).
  - **11 planted bugs** must each fail at least one check.
- **What I changed after a run:**
  - In the first run `BLOCK_CHECKED_AT_POST` was caught only in the festival world, and `CF_AUDIENCE_AT_READ` by only 2 and 3 tray loads: blocks and close-friends changes hit **random pairs** of users, who mostly did not follow each other, so they changed nothing anyone could see. I made both pick a **follower** of the author (a block between strangers is rare in real life anyway) and re-ran everything; the service code did not change. Both bugs now fail in both worlds (45 and 398 wrong trays; 18 and 22).
  - In the same edit I changed the demo to print story lists instead of trays in two lines, where the tray could not show the point.
  - `StoryBench`'s first version gave each viewer's followees live stories viewer by viewer; because followees overlap, 120 of 300 followees had stories instead of the intended 40. I made each author have stories with the same chance (40 in 300); the timings in section 11 are from that version.
  - Every correct run passed every check on the first run, and `xcheck.py` agreed on its first run.

**What you'll be able to do after this:**
- Design any feature with content that expires (stories, disappearing messages, temporary links, flash offers) so that nothing is shown late, whatever the cleanup job does.
- Explain fan-out on write, fan-out on read and the hybrid, with the numbers.
- Explain seen state with watermarks, audience snapshots, and why a cache may only be cleaned for reasons that cannot reverse.

---

## 1. The problem
At 11:58 pm on Diwali, Priya posts three photos of her rangoli in the same minute, the third only for close friends. Her 300 contacts open WhatsApp; each one's **status tray** must show Priya with a green **unseen ring**, above the friends they have already watched. Ravi watches the first photo, gets a call, and comes back: Priya must still have a ring, and opening her stories must start at the **second** photo. Her cousin, whom she **blocked** at midnight, must not see anything from 12:00, even though the photos were "delivered" to his tray at 11:58. At 11:58 pm the next day the photos must vanish from every phone, and by 2 am the files must be gone from the servers. Priya meanwhile wants to know **how many people** saw each photo, counting Ravi once even though he watched twice.

## 2. Key definitions
- **Story:** a photo or short video that is visible for 24 hours after it is posted. Its **metadata** (author, time, audience, expiry) is small; its **media** is large and lives in object storage behind a CDN.
- **Expiry:** the moment a story stops being visible: posted time + 24 h. **Expired** means now ≥ expiry.
- **Tray:** the row of friends at the top of the app who have at least one story you may see, each with a ring if you have **unseen** ones.
- **Audience:** who may see a story: everyone who follows the author, or only the author's **close friends** list. The audience is a **snapshot**: the list as it was when the story was posted.
- **Fan-out on write (push):** at post time, write a pointer into the **inbox** of every follower. **Fan-out on read (pull):** at read time, look at every followee's stories.
- **Inbox:** per viewer, a small map "author → newest story id pushed". It is a **hint** for building the tray, not the truth.
- **Hybrid fan-out:** push for ordinary authors, pull for **celebrities** (authors with very many followers).
- **Backfill:** when you follow someone, copy their live stories into your inbox, because the push for those stories happened before you followed.
- **Watermark:** per (viewer, author), the id of the newest story the viewer has watched. Stories with a larger id are **unseen**.
- **View receipt:** the record "viewer v watched story s", used for the author's view list and count. Counted **once** per viewer.
- **Tombstone / deleted flag:** marks a story as deleted at once, before the files are removed.
- **Cleanup job:** a background task that removes expired and deleted stories and their media. **Deletion SLA:** the promised deadline for that (here 2 hours).
- **TTL (time to live):** a storage feature that deletes rows automatically after a time. Useful for cleaning, never for hiding: TTL deletes are late by minutes to days (from memory, for systems like Cassandra or DynamoDB).
- **Lazy filtering:** checking the rules at read time and skipping what fails, instead of trusting stored lists.

## 3. Step 1: requirements
**Functional:**
- Post a photo or video story, to everyone or to close friends; delete it at any time.
- See the tray: friends with visible stories, unseen first, then newest first.
- Open a friend's stories: start at the first unseen one, in posting order; mark them seen as you watch.
- The author sees who viewed each story and how many.
- Blocking someone hides your stories from them at once; unfollowing removes the author from your tray.

**Non-functional:**
- **Never late:** no story visible at or after its 24 h mark, or after it was deleted, not even for a minute.
- **Privacy rules exact:** blocks apply immediately; an audience can never grow after posting.
- **Fast tray:** the tray loads in well under a second; it is the first screen of the app.
- **Huge, spiky writes:** thousands of posts a second, ten times more at New Year's midnight.
- **Short-lived storage:** media deleted within the SLA; storage stays a rolling 24 h window.

**Out of scope today:** media upload and transcoding (Day 81 covers photo upload; Day 20 video), replies and reactions (Day 12's chat), ranking the tray by closeness (Day 13's feed ranking).

## 4. Step 2: estimates
```java
// Back-of-the-envelope numbers for a 24-hour stories service (WhatsApp Status / Instagram Stories size). Every input is an assumption.
public class StoryEstimates {
    public static void main(String[] args) {
        double dau = 500e6;                 // people who open stories on a day (assumption)
        double posterShare = 0.30, storiesPerPoster = 2.0;   // 30% post, 2 stories each (assumption)
        double audience = 150;              // contacts or followers who may see one story (assumption)
        double trayOpens = 10, viewsPerUser = 25;            // tray loads and story views per user per day (assumption)
        double photoKB = 150, videoKB = 1_500, videoShare = 0.3;  // after compression (assumption)
        double peak = 3, midnightPeak = 10;                  // daily peak / New Year's midnight against the average (assumption)
        double day = 86_400;
        double posts = dau * posterShare * storiesPerPoster;
        System.out.printf("stories posted: %,.0f per day = %,.0f per second (peak x%.0f: %,.0f/s, New Year's midnight x%.0f: %,.0f/s)%n",
            posts, posts / day, peak, posts / day * peak, midnightPeak, posts / day * midnightPeak);
        System.out.printf("fan-out on write: %,.0f inbox writes per second (%.0f per story)%n", posts / day * audience, audience);
        double trays = dau * trayOpens;
        System.out.printf("tray loads: %,.0f per second; story views: %,.0f per second = view receipts to write%n", trays / day, dau * viewsPerUser / day);
        double avgKB = photoKB * (1 - videoShare) + videoKB * videoShare;
        double perDayTB = posts * avgKB / 1e9;
        System.out.printf("media: %.0f KB per story on average, %,.0f TB per day; kept 24 h plus 2 h for deletion: %,.0f TB live, x3 replicas %,.0f TB%n",
            avgKB, perDayTB, perDayTB * 26 / 24, perDayTB * 26 / 24 * 3);
        System.out.printf("one year of stories if they were never deleted: %,.0f PB (x3)%n", perDayTB * 365 * 3 / 1e3);
        double egressGB = dau * viewsPerUser * avgKB / 1e6;
        System.out.printf("CDN egress: %,.0f TB per day = %,.0f Gbit/s on average%n", egressGB / 1e3, egressGB * 8 / day);
        double seenEntries = dau * 20;      // a watermark per (viewer, followed author with live stories), about 20 each (assumption)
        System.out.printf("seen watermarks: %,.0f entries x 16 bytes = %,.0f GB; view receipts: %,.0f rows a day x 16 bytes = %,.0f GB, deleted with their stories%n",
            seenEntries, seenEntries * 16 / 1e9, dau * viewsPerUser, dau * viewsPerUser * 16 / 1e9);
        double celebFollowers = 300e6;      // one very famous account (assumption)
        System.out.printf("one celebrity story pushed to %,.0f followers: %,.0f inbox writes; pulled instead: 0 writes, one cached read per tray load%n", celebFollowers, celebFollowers);
    }
}
```

Real output (JDK 21):

```text
stories posted: 300,000,000 per day = 3,472 per second (peak x3: 10,417/s, New Year's midnight x10: 34,722/s)
fan-out on write: 520,833 inbox writes per second (150 per story)
tray loads: 57,870 per second; story views: 144,676 per second = view receipts to write
media: 555 KB per story on average, 167 TB per day; kept 24 h plus 2 h for deletion: 180 TB live, x3 replicas 541 TB
one year of stories if they were never deleted: 182 PB (x3)
CDN egress: 6,938 TB per day = 642 Gbit/s on average
seen watermarks: 10,000,000,000 entries x 16 bytes = 160 GB; view receipts: 12,500,000,000 rows a day x 16 bytes = 200 GB, deleted with their stories
one celebrity story pushed to 300,000,000 followers: 300,000,000 inbox writes; pulled instead: 0 writes, one cached read per tray load
```

- **Writes dominate the metadata side:** 3,472 posts a second become **520,833 inbox writes a second** with push. A celebrity with 300 million followers would add 300 million writes **per story**, which is why celebrities are pulled.
- **Tray loads** (57,870 a second) are fewer than inbox writes; push makes each of them cheap.
- **View receipts** are the biggest write stream after inboxes: about 145,000 a second, each tiny; batch them.
- **Media** is the cost: 167 TB a day, 642 Gbit/s of CDN egress on average. The rolling window keeps storage at about 180 TB (541 TB with 3 copies) instead of growing by 182 PB a year.
- **Seen state** is small with watermarks (one 16-byte entry per viewer and followed author with stories: 160 GB), much smaller than the receipts themselves.

## 5. Step 3: the API
```text
POST   /stories                    {media_id, audience: "all" | "close_friends"}   -> {story_id, expires_at}
DELETE /stories/{id}
GET    /tray                       -> [{author, has_unseen, newest_story_id}], unseen first, newest first
GET    /users/{author}/stories     -> [{story_id, media_url, posted_at}] from the first unseen (or all if all seen)
POST   /stories/{id}/views         (the app reports each story it played; idempotent)
GET    /stories/{id}/viewers       -> {count, viewers[]}   (only for the author)
PUT    /me/close_friends           {add: [...], remove: [...]}   (affects future stories only)
POST   /me/blocks/{user}           (affects all live stories at once)
```
- The **server's clock** decides expiry; the app's clock is never trusted.
- `media_url` is a signed CDN URL that itself expires shortly after the story (from memory, the usual practice; not run).

## 6. Step 4: the data model
| Table | Key | Columns | Notes |
|---|---|---|---|
| `stories` | (author, story_id) | posted_at, expires_at, audience, cf_snapshot_id, deleted | story ids increase; partition by author |
| `cf_snapshots` | snapshot_id | member ids | one per close-friends story (or per list version) |
| `inbox` | (viewer, author) | newest_story_id | a hint; row expires with a storage TTL as a backstop |
| `seen` | (viewer, author) | watermark story_id | one row per pair, not per story |
| `receipts` | (story_id, viewer) | first_seen_at | a set: inserting again does nothing |
| `follows`, `blocks`, `close_friends` | (user, other) | - | the social graph (Day 35) |
| object storage | media_id | the file | deleted by the cleanup job within the SLA |

## 7. Step 5: the high-level design
```text
 app --POST /stories--> Story service --(1) metadata--> stories DB (partitioned by author)
                            |            (2) media ----> object storage --> CDN
                            +--(3) event "story posted"--> Fan-out workers --inbox writes--> inbox store
                                                               (skip celebrities)
 app --GET /tray--> Tray service: inbox(viewer) ∪ celebrities followed --> for each author: live stories
                                     --> apply the rules --> unseen? (watermark) --> sort --> answer
 app --POST views--> Receipts service --> receipts set + seen watermark (batched)
 Cleanup job (hourly) --> remove expired + deleted metadata and media, before the SLA
```
- **Posting** writes the metadata first (the story exists), then the event; fan-out is asynchronous, so a follower may see the story a few seconds later. That is fine for stories.
- **The tray service** never shows anything just because it is in the inbox: it reads each candidate author's live stories and applies the five rules.
- **Celebrities** (here: a fixed list of 8; in reality a follower-count threshold) are never pushed; the tray service adds the celebrities a viewer follows and reads their stories, which are cached heavily because millions read the same few lists.

## 8. Deep dive: the rules at read time
A story s by author a is visible to viewer v **now** if:
1. `now < s.posted_at + 24 h` (**the clock, not the cleanup job**)
2. `s` is not deleted
3. v follows a **now**
4. a has not blocked v **now**
5. `s` is for everyone, or v was in a's close-friends list **when s was posted**

Rules 1–4 use the present; rule 5 uses the past. Why the past for audiences: if you post something for close friends and later add a new person to the list, that person should not suddenly see the old story (WhatsApp documents a similar rule for status privacy changes, from memory). Blocks are the opposite: they must work at once, also for stories already in an inbox.

**The tray:** candidates = inbox keys ∪ followed celebrities; for each, the visible stories; skip authors with none; ring = any visible story with id > watermark; sort by (unseen first, newest visible story first, author id).

**Cleaning the inbox:** the tray service removes an inbox entry only when the viewer no longer follows the author or the author has **no live story at all**. It must not remove an entry just because **this viewer** cannot see anything right now (a block, or close-friends-only stories): a block can be undone, and then the entry would be missing until the author posts again. Clean only for reasons that cannot reverse by themselves (an unfollow is undone by a follow, which backfills).

**The watermark:** a viewer always watches a friend's stories in order from the first unseen one, so "seen" is a prefix, and one number per (viewer, author) replaces a set of story ids. It must be the **story id**, not the posting time: two stories posted in the same minute have the same time, and a time watermark would mark the second as seen after watching the first (the `WATERMARK_BY_TIME` bug).

## 9. The simulation: three modes, two worlds
> **In one line:** a scripted demo first, then 400 users for 3 simulated days in two worlds and three fan-out modes, with every answer compared with a brute-force truth, an independent Python replay, and 11 planted bugs.
>
> **Picture:** a school notice board where every student keeps a copy of the notices meant for them, and an inspector who, every time a student reads their copy, rebuilds the right list from the original notices and compares.

```java
import java.io.*;
import java.util.*;

// A 24-hour stories service (tray with seen rings, story lists, view receipts) checked against a brute-force truth after every query.
public class StorySim {
    static final int DAY = 1440, JOB_EVERY = 60, SLA = 120, CAP = 20;
    static final class Story { int id, author, t; boolean cfOnly; BitSet cf; boolean deleted; int deletedAt = -1; boolean media = true, late; }
    record World(String name, long seed, int users, int celebs, double postP, int burstMax, double trayP, double followP, double blockP, double delP, double cfP, double cfShare) {}
    enum Mode { PUSH_ALL, HYBRID, PULL_ALL }

    static final class Sim {
        final World w; final Mode mode; final String bug; final PrintWriter dump; final int U;
        final boolean[][] follows, blocked;               // blocked[a][v]: a has blocked v
        final BitSet[] cfNow;
        final List<Story> all = new ArrayList<>();
        final List<List<Story>> truthBy = new ArrayList<>(), svcBy = new ArrayList<>();
        final Set<Long> viewed = new HashSet<>();         // truth: (viewer, story) pairs, one per story view
        final Map<Integer, Set<Integer>> recvTruth = new HashMap<>();
        final List<LinkedHashMap<Integer, Integer>> inbox = new ArrayList<>();   // service: viewer -> (author -> newest story id pushed)
        final int[][] wm, wmTime;                          // service: newest story id (or time) the viewer has seen, per author
        final Map<Integer, Collection<Integer>> receipts = new HashMap<>();
        long inboxWrites, readWork, trays, opens, rq, views;
        int trayWrong, storiesWrong, receiptsWrong, expiredShown, blockedSaw, slaBroken, maxInbox;
        int now;
        Sim(World w, Mode mode, String bug, PrintWriter dump) {
            this.w = w; this.mode = mode; this.bug = bug; this.dump = dump; U = w.users();
            follows = new boolean[U][U]; blocked = new boolean[U][U]; cfNow = new BitSet[U]; wm = new int[U][U]; wmTime = new int[U][U];
            for (int i = 0; i < U; i++) { cfNow[i] = new BitSet(); truthBy.add(new ArrayList<>()); svcBy.add(new ArrayList<>()); inbox.add(new LinkedHashMap<>()); Arrays.fill(wm[i], -1); Arrays.fill(wmTime[i], -1); }
        }
        boolean is(String b) { return bug.equals(b); }
        boolean celeb(int a) { return a < w.celebs(); }
        void log(String s) { if (dump != null) dump.println(s); }

        // ---- writes ----
        void push(int f, int a, int id) {
            LinkedHashMap<Integer, Integer> in = inbox.get(f);
            in.remove(a); in.put(a, id); inboxWrites++;
            if (is("INBOX_CAP_20") && in.size() > CAP) in.remove(in.keySet().iterator().next());
            maxInbox = Math.max(maxInbox, in.size());
        }
        boolean fansOut(int a) { return mode == Mode.PUSH_ALL || (mode == Mode.HYBRID && !celeb(a)); }
        Story post(int a, boolean cfOnly) {
            Story s = new Story(); s.id = all.size(); s.author = a; s.t = now; s.cfOnly = cfOnly; s.cf = (BitSet) cfNow[a].clone();
            all.add(s); truthBy.get(a).add(s); svcBy.get(a).add(s);
            log("P " + now + " " + s.id + " " + a + " " + (cfOnly ? s.cf.toString().replace(" ", "") : "-"));
            if (fansOut(a)) for (int f = 0; f < U; f++) if (follows[f][a] && !blocked[a][f]) push(f, a, s.id);
            return s;
        }
        boolean liveSvc(Story s) { return !s.deleted && (is("EXPIRY_BY_JOB_ONLY") || now < s.t + DAY); }
        void follow(int v, int a) {
            follows[v][a] = true; log("F " + now + " " + v + " " + a);
            if (fansOut(a) && !is("NO_BACKFILL_ON_FOLLOW")) {
                int latest = -1; for (Story s : svcBy.get(a)) if (liveSvc(s)) latest = s.id;
                if (latest >= 0) push(v, a, latest);         // backfill the author's live stories
            }
        }
        void unfollow(int v, int a) { follows[v][a] = false; log("N " + now + " " + v + " " + a); }
        void block(int a, int v, boolean on) { blocked[a][v] = on; log((on ? "B " : "K ") + now + " " + a + " " + v); }
        void delete(Story s) { s.deleted = true; s.deletedAt = now; log("D " + now + " " + s.id); }
        void job() {                                         // hourly: drop expired and deleted stories and their media
            for (List<Story> l : svcBy)
                l.removeIf(s -> { boolean gone = now >= s.t + DAY || (s.deleted && !is("MEDIA_DELETE_ONLY_EXPIRED")); if (gone) s.media = false; return gone; });
        }
        void slaCheck() {
            for (Story s : all) if (s.media && !s.late && ((s.deleted && now - s.deletedAt > SLA) || now - (s.t + DAY) > SLA)) { s.late = true; slaBroken++; }
        }

        // ---- the service's reads ----
        boolean visSvc(int v, Story s) {
            if (v == s.author || !liveSvc(s)) return false;
            if (!is("UNFOLLOW_NOT_FILTERED") && !follows[v][s.author]) return false;
            if (!is("BLOCK_CHECKED_AT_POST") && blocked[s.author][v]) return false;
            if (s.cfOnly && !(is("CF_AUDIENCE_AT_READ") ? cfNow[s.author].get(v) : s.cf.get(v))) return false;
            return true;
        }
        boolean unseenSvc(int v, Story s) { return is("WATERMARK_BY_TIME") ? s.t > wmTime[v][s.author] : s.id > wm[v][s.author]; }
        List<Story> visList(int v, int a) { List<Story> o = new ArrayList<>(); for (Story s : svcBy.get(a)) { readWork++; if (visSvc(v, s)) o.add(s); } return o; }
        String traySvc(int v) {
            TreeSet<Integer> cand = new TreeSet<>();
            if (mode != Mode.PULL_ALL) cand.addAll(inbox.get(v).keySet());
            for (int a = 0; a < U; a++) if (follows[v][a] && (mode == Mode.PULL_ALL || (mode == Mode.HYBRID && celeb(a) && !is("CELEB_NOT_MERGED")))) cand.add(a);
            List<int[]> e = new ArrayList<>();
            for (int a : cand) {
                readWork++;
                List<Story> vis = visList(v, a);
                boolean anyLive = false; for (Story s : svcBy.get(a)) if (liveSvc(s)) anyLive = true;
                if (!follows[v][a] || !anyLive) inbox.get(v).remove(a);   // clean only for reasons that cannot reverse by themselves
                if (vis.isEmpty()) continue;
                boolean un = false; for (Story s : vis) if (unseenSvc(v, s)) un = true;
                e.add(new int[] {a, un ? 1 : 0, vis.get(vis.size() - 1).id});
            }
            return show(e, is("UNSEEN_NOT_FIRST"));
        }
        List<Integer> openSvc(int v, int a) {
            List<Story> vis = visList(v, a); int st = 0;
            while (st < vis.size() && !unseenSvc(v, vis.get(st))) st++;
            if (st == vis.size()) st = 0;
            List<Integer> o = new ArrayList<>(); for (int i = st; i < vis.size(); i++) o.add(vis.get(i).id); return o;
        }
        void viewSvc(int v, Story s) {
            wm[v][s.author] = Math.max(wm[v][s.author], s.id); wmTime[v][s.author] = Math.max(wmTime[v][s.author], s.t);
            receipts.computeIfAbsent(s.id, k -> is("RECEIPT_NOT_DEDUPED") ? new ArrayList<>() : new HashSet<>()).add(v);
        }
        String receiptsSvc(int a) {
            StringJoiner j = new StringJoiner(",");
            for (Story s : svcBy.get(a)) if (liveSvc(s)) j.add(s.id + ":" + receipts.getOrDefault(s.id, List.of()).size());
            return j.toString();
        }

        // ---- the truth, from scratch ----
        boolean visTruth(int v, Story s) {
            return v != s.author && now < s.t + DAY && !s.deleted && follows[v][s.author] && !blocked[s.author][v] && (!s.cfOnly || s.cf.get(v));
        }
        boolean seen(int v, Story s) { return viewed.contains((long) v << 32 | s.id); }
        List<Story> visTruthList(int v, int a) { List<Story> o = new ArrayList<>(); for (Story s : truthBy.get(a)) if (visTruth(v, s)) o.add(s); return o; }
        String trayTruth(int v) {
            List<int[]> e = new ArrayList<>();
            for (int a = 0; a < U; a++) {
                if (!follows[v][a]) continue;
                List<Story> vis = visTruthList(v, a); if (vis.isEmpty()) continue;
                boolean un = false; for (Story s : vis) if (!seen(v, s)) un = true;
                e.add(new int[] {a, un ? 1 : 0, vis.get(vis.size() - 1).id});
            }
            return show(e, false);
        }
        List<Story> openTruth(int v, int a) {
            List<Story> vis = visTruthList(v, a); int st = 0;
            while (st < vis.size() && seen(v, vis.get(st))) st++;
            if (st == vis.size()) st = 0;
            return vis.subList(st, vis.size());
        }
        String receiptsTruth(int a) {
            StringJoiner j = new StringJoiner(",");
            for (Story s : truthBy.get(a)) if (!s.deleted && now < s.t + DAY) j.add(s.id + ":" + recvTruth.getOrDefault(s.id, Set.of()).size());
            return j.toString();
        }
        static String show(List<int[]> e, boolean latestOnly) {
            e.sort((x, y) -> latestOnly ? (y[2] != x[2] ? Integer.compare(y[2], x[2]) : Integer.compare(x[0], y[0]))
                    : y[1] != x[1] ? Integer.compare(y[1], x[1]) : y[2] != x[2] ? Integer.compare(y[2], x[2]) : Integer.compare(x[0], y[0]));
            StringJoiner j = new StringJoiner(","); for (int[] x : e) j.add(x[0] + (x[1] == 1 ? "*" : "")); return j.toString();
        }

        // ---- queries with checks ----
        String trayQuery(int v) {
            trays++; String s = traySvc(v), t = trayTruth(v); log("T " + now + " " + v + " " + s);
            if (!s.equals(t)) trayWrong++;
            if (!s.isEmpty()) for (String x : s.split(",")) {
                int a = Integer.parseInt(x.replace("*", ""));
                if (blocked[a][v]) blockedSaw++;
                boolean any = false; for (Story st : truthBy.get(a)) if (v != a && !st.deleted && now < st.t + DAY) any = true;
                if (!any) expiredShown++;
            }
            return t;
        }
        List<Story> openQuery(int v, int a) {
            opens++; List<Integer> s = openSvc(v, a); List<Story> t = openTruth(v, a);
            List<Integer> tid = new ArrayList<>(); for (Story x : t) tid.add(x.id);
            log("O " + now + " " + v + " " + a + " " + s.toString().replace(" ", ""));
            if (!s.equals(tid)) storiesWrong++;
            for (int id : s) { Story x = all.get(id); if (x.deleted || now >= x.t + DAY) expiredShown++; if (blocked[a][v]) blockedSaw++; }
            return t;
        }
        void view(int v, List<Story> ss) {
            StringJoiner j = new StringJoiner(",");
            for (Story s : ss) { views++; viewed.add((long) v << 32 | s.id); recvTruth.computeIfAbsent(s.id, k -> new HashSet<>()).add(v); viewSvc(v, s); j.add(String.valueOf(s.id)); }
            log("V " + now + " " + v + " " + j);
        }
        void receiptQuery(int a) {
            rq++; String s = receiptsSvc(a), t = receiptsTruth(a); log("R " + now + " " + a + " " + s);
            if (!s.equals(t)) receiptsWrong++;
        }
        int failures() { return trayWrong + storiesWrong + receiptsWrong + expiredShown + blockedSaw + slaBroken; }
        String checks() {
            return String.format("tray wrong %,d, stories wrong %,d, receipts wrong %,d, expired/deleted shown %,d, blocked viewer saw %,d, media past SLA %,d",
                trayWrong, storiesWrong, receiptsWrong, expiredShown, blockedSaw, slaBroken);
        }
    }

    static Sim run(World w, Mode mode, String bug, PrintWriter dump) {
        Sim m = new Sim(w, mode, bug, dump); Random r = new Random(w.seed()); int U = w.users();
        for (int v = 0; v < U; v++) {
            int k = v < w.celebs() ? 5 : 5 + r.nextInt(66);
            for (int i = 0; i < k; i++) { int a = r.nextInt(U); if (a != v) m.follows[v][a] = true; }
            for (int c = 0; c < w.celebs(); c++) if (c != v && r.nextDouble() < 0.6) m.follows[v][c] = true;
            for (int i = r.nextInt(9); i > 0; i--) m.cfNow[v].set(r.nextInt(U));
        }
        if (dump != null) for (int v = 0; v < U; v++) for (int a = 0; a < U; a++) if (m.follows[v][a]) dump.println("F -1 " + v + " " + a);
        for (m.now = 0; m.now < 3 * DAY; m.now++) {
            for (int a = 0; a < U; a++) if (r.nextDouble() < w.postP()) {
                int burst = 1 + (r.nextDouble() < 0.3 ? r.nextInt(w.burstMax()) : 0);
                for (int i = 0; i < burst; i++) m.post(a, r.nextDouble() < w.cfShare());
            }
            if (r.nextDouble() < w.followP()) { int v = r.nextInt(U), a = r.nextInt(U); if (v != a && !m.follows[v][a]) m.follow(v, a); }
            if (r.nextDouble() < w.followP()) { int v = r.nextInt(U), a = r.nextInt(U); if (m.follows[v][a]) m.unfollow(v, a); }
            if (r.nextDouble() < w.blockP()) { int a = r.nextInt(U), v = follower(m, a, r); if (v >= 0) m.block(a, v, !m.blocked[a][v]); }
            if (r.nextDouble() < w.delP()) {
                int a = r.nextInt(U); List<Story> live = new ArrayList<>();
                for (Story s : m.truthBy.get(a)) if (!s.deleted && m.now < s.t + DAY) live.add(s);
                if (!live.isEmpty()) m.delete(live.get(r.nextInt(live.size())));
            }
            if (r.nextDouble() < w.cfP()) { int a = r.nextInt(U), v = follower(m, a, r); if (v >= 0) m.cfNow[a].flip(v); }
            for (int v = 0; v < U; v++) if (r.nextDouble() < w.trayP()) {
                String t = m.trayQuery(v);
                if (!t.isEmpty() && r.nextDouble() < 0.7) {
                    String[] e = t.split(","); int a = Integer.parseInt(e[r.nextInt(Math.min(3, e.length))].replace("*", ""));
                    List<Story> ss = m.openQuery(v, a);
                    if (!ss.isEmpty()) m.view(v, new ArrayList<>(ss.subList(0, 1 + r.nextInt(ss.size()))));
                }
            }
            if (r.nextDouble() < 0.3) m.receiptQuery(r.nextInt(U));
            if (m.now % JOB_EVERY == JOB_EVERY - 1) m.job();
            m.slaCheck();
        }
        return m;
    }

    static int follower(Sim m, int a, Random r) {      // a random follower of a, or -1
        List<Integer> f = new ArrayList<>(); for (int v = 0; v < m.U; v++) if (m.follows[v][a]) f.add(v);
        return f.isEmpty() ? -1 : f.get(r.nextInt(f.size()));
    }
    static void demo() {
        World w = new World("demo", 1, 4, 1, 0, 1, 0, 0, 0, 0, 0, 0);
        Sim m = new Sim(w, Mode.HYBRID, "NONE", null);
        m.follows[1][2] = m.follows[1][0] = m.follows[3][2] = true; m.cfNow[2].set(3);
        System.out.println("users 0 (a celebrity: pulled, not pushed), 1, 2, 3; user 1 follows 0 and 2; user 3 follows 2 and is 2's close friend");
        m.now = 0; m.post(2, false); m.post(2, false); m.post(0, false);
        System.out.println("t=0     2 posts #0 and #1 in the same minute, celebrity 0 posts #2; inbox of 1 = " + m.inbox.get(1) + " (no entry for 0: pulled at read)");
        System.out.println("t=1     tray of 1: " + m.traySvc(1) + "   (* = unseen ring; unseen first, newest first)");
        m.now = 1; List<Integer> o = m.openSvc(1, 2); m.viewSvc(1, m.all.get(0));
        System.out.println("t=1     1 opens 2: " + o + ", watches only #0; watermark(1, 2) = #" + m.wm[1][2] + "; tray of 1: " + m.traySvc(1) + "  (#1 is still unseen)");
        System.out.println("        a watermark on the TIME would say " + (m.all.get(1).t > m.wmTime[1][2] ? "unseen" : "seen") + " for #1: both were posted at t=0");
        m.now = 5; m.post(2, true);
        System.out.println("t=5     2 posts #3 for close friends only: open 2 for 1 = " + m.openSvc(1, 2) + ", for 3 = " + m.openSvc(3, 2));
        m.cfNow[2].set(1); System.out.println("t=5     2 adds 1 to close friends afterwards: open 2 for 1 = " + m.openSvc(1, 2) + "  (#3's audience was fixed when posted)");
        m.now = 6; m.block(2, 1, true); System.out.println("t=6     2 blocks 1: tray of 1 = " + m.traySvc(1) + "; open 2 = " + m.openSvc(1, 2));
        m.block(2, 1, false); m.now = 7; m.delete(m.all.get(0)); System.out.println("t=7     2 unblocks 1 and deletes #0: open 2 = " + m.openSvc(1, 2));
        m.now = DAY; System.out.println("t=1440  24 h after t=0: tray of 1 = \"" + m.traySvc(1) + "\", tray of 3 = " + m.traySvc(3) + "  (#1, #2 expired; #3 still live until t=1445)");
        m.now = DAY + 5; System.out.println("t=1445  tray of 3 = \"" + m.traySvc(3) + "\"; receipts of 2 = \"" + m.receiptsSvc(2) + "\"");
        m.job(); System.out.println("t=1445  cleanup job: stories of 2 kept by the service = " + m.svcBy.get(2).size() + ", media present = " + m.all.stream().filter(s -> s.media).count());
    }

    public static void main(String[] args) throws IOException {
        System.out.println("== demo (one minute = one tick) ==");
        demo();
        World[] worlds = {
            new World("normal", 11201, 400, 8, 0.0006, 3, 0.004, 0.08, 0.01, 0.02, 0.02, 0.15),
            new World("festival", 11202, 400, 8, 0.0025, 5, 0.008, 0.08, 0.01, 0.06, 0.02, 0.25)};
        PrintWriter dump = args.length > 0 ? new PrintWriter(new FileWriter(args[0])) : null;
        System.out.println();
        System.out.println("== worlds: 400 users, 3 days by the minute, every answer checked against a brute-force truth ==");
        for (World w : worlds) {
            for (Mode mode : Mode.values()) {
                if (dump != null && mode == Mode.HYBRID) dump.println("W " + w.name());
                Sim m = run(w, mode, "NONE", mode == Mode.HYBRID ? dump : null);
                System.out.printf("%-8s %-8s stories %,d, tray loads %,d, opens %,d, views %,d, receipt queries %,d%n", w.name(), mode, m.all.size(), m.trays, m.opens, m.views, m.rq);
                System.out.printf("         %s -> %s%n", m.checks(), m.failures() == 0 ? "pass" : "FAIL");
                System.out.printf("         inbox writes %,d (%.1f per story), read work %.1f per tray load, largest inbox %d%n", m.inboxWrites, (double) m.inboxWrites / m.all.size(), (double) m.readWork / m.trays, m.maxInbox);
            }
        }
        if (dump != null) dump.close();
        System.out.println();
        System.out.println("== planted bugs (hybrid mode, both worlds) ==");
        String[] bugs = {"EXPIRY_BY_JOB_ONLY", "NO_BACKFILL_ON_FOLLOW", "UNFOLLOW_NOT_FILTERED", "BLOCK_CHECKED_AT_POST", "WATERMARK_BY_TIME", "RECEIPT_NOT_DEDUPED",
            "CELEB_NOT_MERGED", "UNSEEN_NOT_FIRST", "CF_AUDIENCE_AT_READ", "INBOX_CAP_20", "MEDIA_DELETE_ONLY_EXPIRED"};
        int caught = 0;
        for (String b : bugs) {
            int fails = 0; StringBuilder sb = new StringBuilder();
            for (World w : worlds) { Sim m = run(w, Mode.HYBRID, b, null); if (m.failures() > 0) fails++; sb.append("\n    ").append(w.name()).append(": ").append(m.checks()); }
            if (fails > 0) caught++;
            System.out.println(b + ": worlds failing " + fails + " of 2" + sb);
        }
        System.out.println(caught + "/" + bugs.length + " planted bugs caught");
    }
}
```

Real output (JDK 21):

```text
== demo (one minute = one tick) ==
users 0 (a celebrity: pulled, not pushed), 1, 2, 3; user 1 follows 0 and 2; user 3 follows 2 and is 2's close friend
t=0     2 posts #0 and #1 in the same minute, celebrity 0 posts #2; inbox of 1 = {2=1} (no entry for 0: pulled at read)
t=1     tray of 1: 0*,2*   (* = unseen ring; unseen first, newest first)
t=1     1 opens 2: [0, 1], watches only #0; watermark(1, 2) = #0; tray of 1: 0*,2*  (#1 is still unseen)
        a watermark on the TIME would say seen for #1: both were posted at t=0
t=5     2 posts #3 for close friends only: open 2 for 1 = [1], for 3 = [0, 1, 3]
t=5     2 adds 1 to close friends afterwards: open 2 for 1 = [1]  (#3's audience was fixed when posted)
t=6     2 blocks 1: tray of 1 = 0*; open 2 = []
t=7     2 unblocks 1 and deletes #0: open 2 = [1]
t=1440  24 h after t=0: tray of 1 = "", tray of 3 = 2*  (#1, #2 expired; #3 still live until t=1445)
t=1445  tray of 3 = ""; receipts of 2 = ""
t=1445  cleanup job: stories of 2 kept by the service = 0, media present = 0

== worlds: 400 users, 3 days by the minute, every answer checked against a brute-force truth ==
normal   PUSH_ALL stories 1,345, tray loads 6,885, opens 4,817, views 6,806, receipt queries 1,354
         tray wrong 0, stories wrong 0, receipts wrong 0, expired/deleted shown 0, blocked viewer saw 0, media past SLA 0 -> pass
         inbox writes 50,900 (37.8 per story), read work 56.1 per tray load, largest inbox 59
normal   HYBRID   stories 1,345, tray loads 6,885, opens 4,817, views 6,806, receipt queries 1,354
         tray wrong 0, stories wrong 0, receipts wrong 0, expired/deleted shown 0, blocked viewer saw 0, media past SLA 0 -> pass
         inbox writes 46,114 (34.3 per story), read work 59.2 per tray load, largest inbox 54
normal   PULL_ALL stories 1,345, tray loads 6,885, opens 4,817, views 6,806, receipt queries 1,354
         tray wrong 0, stories wrong 0, receipts wrong 0, expired/deleted shown 0, blocked viewer saw 0, media past SLA 0 -> pass
         inbox writes 0 (0.0 per story), read work 75.1 per tray load, largest inbox 0
festival PUSH_ALL stories 7,014, tray loads 13,838, opens 9,614, views 26,814, receipt queries 1,276
         tray wrong 0, stories wrong 0, receipts wrong 0, expired/deleted shown 0, blocked viewer saw 0, media past SLA 0 -> pass
         inbox writes 278,633 (39.7 per story), read work 234.8 per tray load, largest inbox 73
festival HYBRID   stories 7,014, tray loads 13,838, opens 9,614, views 26,814, receipt queries 1,276
         tray wrong 0, stories wrong 0, receipts wrong 0, expired/deleted shown 0, blocked viewer saw 0, media past SLA 0 -> pass
         inbox writes 246,942 (35.2 per story), read work 235.2 per tray load, largest inbox 68
festival PULL_ALL stories 7,014, tray loads 13,838, opens 9,614, views 26,814, receipt queries 1,276
         tray wrong 0, stories wrong 0, receipts wrong 0, expired/deleted shown 0, blocked viewer saw 0, media past SLA 0 -> pass
         inbox writes 0 (0.0 per story), read work 238.8 per tray load, largest inbox 0

== planted bugs (hybrid mode, both worlds) ==
EXPIRY_BY_JOB_ONLY: worlds failing 2 of 2
    normal: tray wrong 1,116, stories wrong 38, receipts wrong 16, expired/deleted shown 1,326, blocked viewer saw 0, media past SLA 0
    festival: tray wrong 884, stories wrong 260, receipts wrong 52, expired/deleted shown 834, blocked viewer saw 0, media past SLA 0
NO_BACKFILL_ON_FOLLOW: worlds failing 2 of 2
    normal: tray wrong 279, stories wrong 0, receipts wrong 0, expired/deleted shown 0, blocked viewer saw 0, media past SLA 0
    festival: tray wrong 748, stories wrong 0, receipts wrong 0, expired/deleted shown 0, blocked viewer saw 0, media past SLA 0
UNFOLLOW_NOT_FILTERED: worlds failing 2 of 2
    normal: tray wrong 9, stories wrong 0, receipts wrong 0, expired/deleted shown 0, blocked viewer saw 0, media past SLA 0
    festival: tray wrong 24, stories wrong 0, receipts wrong 0, expired/deleted shown 0, blocked viewer saw 0, media past SLA 0
BLOCK_CHECKED_AT_POST: worlds failing 2 of 2
    normal: tray wrong 45, stories wrong 0, receipts wrong 0, expired/deleted shown 0, blocked viewer saw 45, media past SLA 0
    festival: tray wrong 398, stories wrong 0, receipts wrong 0, expired/deleted shown 0, blocked viewer saw 410, media past SLA 0
WATERMARK_BY_TIME: worlds failing 2 of 2
    normal: tray wrong 1,216, stories wrong 114, receipts wrong 0, expired/deleted shown 0, blocked viewer saw 0, media past SLA 0
    festival: tray wrong 2,205, stories wrong 340, receipts wrong 0, expired/deleted shown 0, blocked viewer saw 0, media past SLA 0
RECEIPT_NOT_DEDUPED: worlds failing 2 of 2
    normal: tray wrong 0, stories wrong 0, receipts wrong 39, expired/deleted shown 0, blocked viewer saw 0, media past SLA 0
    festival: tray wrong 0, stories wrong 0, receipts wrong 5, expired/deleted shown 0, blocked viewer saw 0, media past SLA 0
CELEB_NOT_MERGED: worlds failing 2 of 2
    normal: tray wrong 5,985, stories wrong 0, receipts wrong 0, expired/deleted shown 0, blocked viewer saw 0, media past SLA 0
    festival: tray wrong 13,682, stories wrong 0, receipts wrong 0, expired/deleted shown 0, blocked viewer saw 0, media past SLA 0
UNSEEN_NOT_FIRST: worlds failing 2 of 2
    normal: tray wrong 4,821, stories wrong 0, receipts wrong 0, expired/deleted shown 0, blocked viewer saw 0, media past SLA 0
    festival: tray wrong 7,389, stories wrong 0, receipts wrong 0, expired/deleted shown 0, blocked viewer saw 0, media past SLA 0
CF_AUDIENCE_AT_READ: worlds failing 2 of 2
    normal: tray wrong 18, stories wrong 2, receipts wrong 0, expired/deleted shown 0, blocked viewer saw 0, media past SLA 0
    festival: tray wrong 22, stories wrong 2, receipts wrong 0, expired/deleted shown 0, blocked viewer saw 0, media past SLA 0
INBOX_CAP_20: worlds failing 2 of 2
    normal: tray wrong 2,599, stories wrong 0, receipts wrong 0, expired/deleted shown 0, blocked viewer saw 0, media past SLA 0
    festival: tray wrong 9,407, stories wrong 0, receipts wrong 0, expired/deleted shown 0, blocked viewer saw 0, media past SLA 0
MEDIA_DELETE_ONLY_EXPIRED: worlds failing 2 of 2
    normal: tray wrong 0, stories wrong 0, receipts wrong 0, expired/deleted shown 0, blocked viewer saw 0, media past SLA 34
    festival: tray wrong 0, stories wrong 0, receipts wrong 0, expired/deleted shown 0, blocked viewer saw 0, media past SLA 210
11/11 planted bugs caught
```

**Reading the demo:**
- User 2's two stories posted in the same minute are #0 and #1; user 1's inbox has only `2=1` (the newest id). Celebrity 0's story #2 is **not** in the inbox: it is pulled.
- User 1 watched #0 only: watermark #0, so #1 is still unseen and the ring stays. A watermark on the time (t=0) would have marked #1 seen too.
- #3 was for close friends only: user 3 (a close friend) gets `[0, 1, 3]`, user 1 gets `[1]`. Adding user 1 to close friends **after** posting does not change that.
- The block hides user 2 from user 1's tray at once, and the unblock brings the stories back (the inbox entry was kept). Deleting #0 removes it immediately, long before the job.
- At t=1440 stories #0–#2 are 24 h old and gone, without any job having run; #3 lives until t=1445. Then the job removes everything and the media.

**Reading the worlds:**
- **All six correct runs pass every check** at every one of the 6,885 and 13,838 tray loads, 4,817 and 9,614 opens and 1,354 and 1,276 receipt queries.
- **Push costs writes:** push-all made 50,900 inbox writes in the normal world (37.8 per story); hybrid made 46,114 (34.3), because the 8 celebrities' stories were not pushed. In a real network one celebrity has millions of followers, so the saving is far bigger than here.
- **Pull costs reads:** pull-all read 75.1 items per tray load in the normal world, against 59.2 for hybrid and 56.1 for push-all. In the festival world nearly every followee had a story, so the three were close (234.8 to 238.8): pull costs extra mostly for followees **without** stories, which push never looks at.
- The largest inbox held 54 to 73 authors: an inbox is small because it only holds authors with live stories.

**Reading the planted bugs:**
- `EXPIRY_BY_JOB_ONLY` (trust the hourly job to hide stories): expired stories shown 1,326 and 834 times, up to an hour late.
- `NO_BACKFILL_ON_FOLLOW`: a new follower's tray misses stories posted before the follow (279 and 748 wrong trays).
- `UNFOLLOW_NOT_FILTERED`: the tray trusts the inbox after an unfollow (9 and 24).
- `BLOCK_CHECKED_AT_POST`: the block is applied at fan-out only, so a story pushed before the block stays visible (blocked viewer saw it 45 and 410 times).
- `WATERMARK_BY_TIME`: same-minute stories marked seen together (1,216 and 2,205 wrong trays, 114 and 340 wrong story lists).
- `RECEIPT_NOT_DEDUPED`: a list instead of a set, so a re-watch counts twice (39 and 5 wrong counts).
- `CELEB_NOT_MERGED`: the hybrid forgets to pull celebrities (5,985 and 13,682 wrong trays).
- `UNSEEN_NOT_FIRST`: newest first only (4,821 and 7,389).
- `CF_AUDIENCE_AT_READ`: the close-friends list of today used for old stories (18 and 22 wrong trays).
- `INBOX_CAP_20`: the inbox keeps only the 20 most recent authors (2,599 and 9,407).
- `MEDIA_DELETE_ONLY_EXPIRED`: deleted stories' media kept until expiry (34 and 210 past the 2 h SLA). No viewer can see it, which is exactly why it needs its own check.

**The independent Python check (`xcheck.py`)** replays the dumped operations of both hybrid runs (posts with their audience snapshots, follows, blocks, deletes, views) and computes every answer from scratch with sets:

```python
# Independent check of StorySim's hybrid runs: replay the dumped operations in Python, compute every answer from scratch
# (no inboxes, no watermarks: a set of (viewer, story) views), and compare with what the Java service answered.
import sys
DAY = 1440
def worlds(path):
    name, ops = None, []
    for line in open(path):
        p = line.split()
        if p[0] == 'W':
            if name: yield name, ops
            name, ops = p[1], []
        else: ops.append(p)
    yield name, ops
for name, ops in worlds(sys.argv[1]):
    follows, blocked, stories, by, viewed, recv = set(), set(), {}, {}, set(), {}
    n = {'T': 0, 'O': 0, 'V': 0, 'R': 0}; bad = {'T': 0, 'O': 0, 'R': 0}; posts = 0
    def visible(v, sid, now):
        a, t, cf, dele = stories[sid]
        return v != a and now < t + DAY and not dele[0] and (v, a) in follows and (a, v) not in blocked and (cf is None or v in cf)
    for p in ops:
        k, now = p[0], int(p[1])
        if k == 'F': follows.add((int(p[2]), int(p[3])))
        elif k == 'N': follows.discard((int(p[2]), int(p[3])))
        elif k == 'B': blocked.add((int(p[2]), int(p[3])))
        elif k == 'K': blocked.discard((int(p[2]), int(p[3])))
        elif k == 'P':
            sid, a = int(p[2]), int(p[3]); cf = None if p[4] == '-' else {int(x) for x in p[4].strip('{}').split(',') if x}
            stories[sid] = (a, now, cf, [False]); by.setdefault(a, []).append(sid); posts += 1
        elif k == 'D': stories[int(p[2])][3][0] = True
        elif k == 'T':
            v = int(p[2]); got = p[3] if len(p) > 3 else ''; rows = []
            for a, ids in by.items():
                vis = [s for s in ids if visible(v, s, now)]
                if vis: rows.append((0 if any((v, s) not in viewed for s in vis) else 1, -max(vis), a, any((v, s) not in viewed for s in vis)))
            want = ','.join(f"{a}{'*' if un else ''}" for _, _, a, un in sorted(rows))
            n['T'] += 1; bad['T'] += got != want
        elif k == 'O':
            v, a = int(p[2]), int(p[3]); vis = [s for s in by.get(a, []) if visible(v, s, now)]
            unseen = [i for i, s in enumerate(vis) if (v, s) not in viewed]
            want = '[' + ','.join(map(str, vis[unseen[0] if unseen else 0:])) + ']'
            n['O'] += 1; bad['O'] += p[4] != want
        elif k == 'V':
            v = int(p[2])
            for s in p[3].split(','): viewed.add((v, int(s))); recv.setdefault(int(s), set()).add(v); n['V'] += 1
        elif k == 'R':
            a = int(p[2]); got = p[3] if len(p) > 3 else ''
            want = ','.join(f"{s}:{len(recv.get(s, ()))}" for s in by.get(a, []) if not stories[s][3][0] and now < stories[s][1] + DAY)
            n['R'] += 1; bad['R'] += got != want
    print(f"{name:8s} stories {posts:,}, tray loads {n['T']:,}, opens {n['O']:,}, views {n['V']:,}, receipt queries {n['R']:,}: "
          f"Java answers differing from Python: trays {bad['T']}, story lists {bad['O']}, receipts {bad['R']}")
```

```text
normal   stories 1,345, tray loads 6,885, opens 4,817, views 6,806, receipt queries 1,354: Java answers differing from Python: trays 0, story lists 0, receipts 0
festival stories 7,014, tray loads 13,838, opens 9,614, views 26,814, receipt queries 1,276: Java answers differing from Python: trays 0, story lists 0, receipts 0
```

- Every one of the 20,723 tray loads, 14,431 story lists and 2,630 view-count queries that the Java service answered equals the Python answer. It agreed on its first run.

## 10. Deep dive: expiry and deletion
- **Hide by the clock, delete by the job.** Visibility checks `now < expires_at` on every read; the cleanup job only frees space. With that split, a late job costs storage, never privacy.
- **The deletion SLA** is a separate promise: deleted stories must disappear from storage within a deadline (2 hours here), and expired ones too. Check it with its own monitor (oldest undeleted media past its expiry), because no viewer would notice.
- **Storage TTLs** are a cheap backstop for inbox and receipt rows, never the visibility rule: they fire late.
- **CDN caches** may keep a copy of the media after deletion; signed URLs that expire with the story and a purge on delete close that gap (from memory; not run).
- **Clocks:** one service clock decides; a phone with a wrong clock cannot make a story live longer.

## 11. Deep dive: building the tray, timed
```java
import java.util.*;

// Building one tray: from an inbox (fan-out on write) against merging every followee's story list (fan-out on read).
public class StoryBench {
    static final int AUTHORS = 100_000, FOLLOWS = 300, LIVE = 40, VIEWERS = 1_000;
    static int[][] storyIds = new int[AUTHORS][];            // live story ids per author (most have none)
    static int[][] followees = new int[VIEWERS][];
    static int[][] inbox = new int[VIEWERS][];               // authors with live stories, pushed at post time
    static long sink;
    static long tray(int[] authors) {                        // newest live story per author with any; a checksum stands for the sorted tray
        long h = 0; int n = 0;
        for (int a : authors) { int[] s = storyIds[a]; if (s.length == 0) continue; n++; h = h * 31 + a * 1_000_003L + s[s.length - 1]; }
        return h * 131 + n;
    }
    public static void main(String[] args) {
        Random r = new Random(11203);
        for (int a = 0; a < AUTHORS; a++) storyIds[a] = new int[0];
        int id = 0;
        for (int v = 0; v < VIEWERS; v++) {
            int[] f = new int[FOLLOWS]; for (int i = 0; i < FOLLOWS; i++) f[i] = r.nextInt(AUTHORS);
            Arrays.sort(f); followees[v] = f;
        }
        for (int a = 0; a < AUTHORS; a++)                   // an author has 1 to 3 live stories with chance LIVE / FOLLOWS
            if (r.nextDouble() < (double) LIVE / FOLLOWS) { int k = 1 + r.nextInt(3); storyIds[a] = new int[k]; for (int j = 0; j < k; j++) storyIds[a][j] = id++; }
        long inboxSize = 0;
        for (int v = 0; v < VIEWERS; v++) { inbox[v] = Arrays.stream(followees[v]).filter(a -> storyIds[a].length > 0).toArray(); inboxSize += inbox[v].length; }
        boolean same = true; for (int v = 0; v < VIEWERS; v++) same &= tray(inbox[v]) == tray(followees[v]);
        System.out.printf("%,d viewers following %d of %,d authors; %.1f followees with live stories on average; same trays both ways: %b%n", VIEWERS, FOLLOWS, AUTHORS, (double) inboxSize / VIEWERS, same);
        for (int round = 0; round < 3; round++) { for (int v = 0; v < VIEWERS; v++) sink += tray(inbox[v]) + tray(followees[v]); }
        long bestIn = Long.MAX_VALUE, bestPull = Long.MAX_VALUE;
        for (int round = 0; round < 5; round++) {
            long t0 = System.nanoTime(); for (int rep = 0; rep < 200; rep++) for (int v = 0; v < VIEWERS; v++) sink += tray(inbox[v]);
            long t1 = System.nanoTime(); for (int rep = 0; rep < 200; rep++) for (int v = 0; v < VIEWERS; v++) sink += tray(followees[v]);
            long t2 = System.nanoTime(); bestIn = Math.min(bestIn, t1 - t0); bestPull = Math.min(bestPull, t2 - t1);
        }
        System.out.printf("tray from the inbox: %.0f ns per tray (%.1f story lists read)%n", bestIn / 200_000.0, (double) inboxSize / VIEWERS);
        System.out.printf("tray by pulling every followee: %.0f ns per tray (%d story lists read)%n", bestPull / 200_000.0, FOLLOWS);
        System.out.println("(checksum " + (sink != 42) + ")");
    }
}
```

Real output (JDK 21):

```text
1,000 viewers following 300 of 100,000 authors; 39.5 followees with live stories on average; same trays both ways: true
tray from the inbox: 75 ns per tray (39.5 story lists read)
tray by pulling every followee: 909 ns per tray (300 story lists read)
(checksum true)
```

Ranges over 7 runs:

| Way | ns per tray | story lists read |
|---|---|---|
| from the inbox (fan-out on write) | 75–79 | 39.5 |
| pulling all 300 followees (fan-out on read) | 909–950 | 300 |

- In memory the inbox is about 12 times faster, because it reads only the 40 authors who have stories instead of all 300 followees. In a real system each "story list read" is a cache or database lookup costing microseconds to milliseconds, so the gap is far larger, which is why the tray is built from an inbox for most authors.
- For celebrities the trade turns around: one list read by millions of viewers is one hot cache entry, while pushing it means millions of writes.

## 12. Deep dive: push, pull, or both
| | Push (fan-out on write) | Pull (fan-out on read) | Hybrid |
|---|---|---|---|
| Post cost | one write per follower | one write | one write per follower of an ordinary author |
| Tray cost | read the inbox (authors with stories only) | read every followee | inbox + followed celebrities |
| Celebrity with 300 M followers | 300 M writes per story | cheap | cheap |
| Freshness | after the fan-out (seconds) | immediate | mixed |
| Follow | needs a backfill | nothing | backfill for ordinary authors |

The same choice appears in the news feed (Day 13); stories make it easier because inbox entries are tiny and live for one day.

## 13. Failures
- **Fan-out workers fall behind (New Year's midnight):** stories reach inboxes minutes late. The story itself is saved; the author's own profile shows it at once; scale workers on queue length.
- **Inbox store loses a partition:** rebuild trays by pulling for the affected viewers (slower, correct), then refill.
- **Cleanup job stops:** nothing is shown late (the clock rule), but the deletion SLA breaks and storage grows; alert on the oldest overdue item.
- **Receipts service down:** the app keeps view reports and retries; inserts are idempotent (a set), so retries never double-count.
- **A celebrity's list is hot:** cache it at the edge for a few seconds; it is the same for everyone apart from the per-viewer rules applied after.
- **A user blocks someone during an outage of the inbox store:** blocks are checked from the social graph at read time, so the inbox does not matter.

## 14. Java built-ins used today, explained
| API | What it does |
|---|---|
| `LinkedHashMap` | A map that remembers insertion order; `remove` then `put` moves a key to the end (used for the inbox, and for the capped-inbox bug) |
| `BitSet` | A compact set of small ints; `clone()` snapshots a close-friends list at post time |
| `TreeSet<Integer>` | A sorted set: candidate authors in a fixed order |
| `List.removeIf` | The cleanup job: remove every story that is expired or deleted |
| `HashSet<Long>` with `(long) v << 32 \| id` | One `long` key for a (viewer, story) pair in the truth's view log |
| `Map.computeIfAbsent` | Create a receipts set on the first view |
| `String.format("%,d")` | Thousands separators in the report |
| `record` | The world settings in one line |

## 15. Common mistakes
- Hiding expired stories with the cleanup job or a storage TTL.
- Trusting the inbox at read time (unfollows, blocks, deletes).
- Applying blocks only at fan-out.
- Using today's close-friends list for yesterday's story.
- Forgetting the backfill when someone follows.
- Seen state as a timestamp (same-minute stories) or as one bit per story (huge).
- Counting a re-watch as a new view.
- Pushing celebrity stories to every follower.
- Capping the inbox by count instead of by time.
- Deleting the metadata but not the media (or the CDN copy).

## 16. Every-corner checklist
- [ ] Story ids increase per author; the watermark is an id.
- [ ] Five visibility rules on every read; the server clock decides expiry.
- [ ] Audience snapshot at post time; blocks and unfollows apply at once.
- [ ] Inbox = hint; backfill on follow; clean entries only for irreversible reasons.
- [ ] Celebrities pulled; their lists cached.
- [ ] Open from the first unseen story; all seen → from the start.
- [ ] Receipts as a set; reports idempotent and batched.
- [ ] Delete = flag at once; media removed by the job within the SLA; a monitor for the SLA.
- [ ] Same-minute bursts, close-friends stories, blocked-then-unblocked, follow-after-post, re-watch.
- [ ] Tests compare every answer with a brute-force truth, not only the final state.

## 17. Interview questions with answers
1. **How do stories expire?** Each has `expires_at`; every read filters `now < expires_at`; a job deletes later. Never rely on the job or a TTL for hiding.
2. **Fan-out on write or read?** Hybrid: push to inboxes for ordinary authors (cheap trays), pull for celebrities (no write storms), merge at read time.
3. **How do you know which stories are unseen?** A watermark per (viewer, author): the newest story id watched. Unseen = id > watermark. It works because stories are watched in order.
4. **Why the id and not the time?** Two stories can share a timestamp; ids are unique and increasing.
5. **What happens when someone follows a person with live stories?** Backfill: put the author's newest live story id into the follower's inbox.
6. **What if the author blocks a viewer after posting?** Blocks are checked at read time, so the story disappears from the viewer's tray and list immediately, even if it is in their inbox.
7. **If I add someone to close friends, do they see my older close-friends story?** In this design no: the audience is the snapshot taken at posting.
8. **How do you count views?** A set of (story, viewer); count = set size; the app's reports are idempotent.
9. **How big is the storage?** About one day of media (180 TB live here), because everything expires; without deletion it would be 182 PB a year.
10. **How do you prove deletion?** Delete media within an SLA, purge CDN copies, and monitor the oldest item past its deadline.

## 18. Scenario-based questions
1. **"People see stories from 25 hours ago."** Visibility depends on the cleanup job; add the `now < expires_at` check to every read path, including caches.
2. **"After New Year's midnight, stories took 5 minutes to appear in trays."** Fan-out lag; scale workers, treat very-high-follower authors as celebrities earlier, show the author's own stories from the stories table.
3. **"A blocked ex still saw a story."** The block was applied at fan-out only; check blocks at read time.
4. **"A user added to close friends saw an old private story."** The audience was evaluated with today's list; store a snapshot per story.
5. **"View counts are higher than the number of viewers."** Retries or re-watches appended to a list; make receipts a set.
6. **"Storage grows every week."** Deleted stories' media are kept until expiry or the job fails silently; add the SLA monitor.

## 19. Practice tasks and quick revision
**Practice:** [day-112-practice-problems.md](day-112-practice-problems.md) has 3 estimates, 3 design questions with model answers, and 6 Java problems: the five visibility rules, the tray order with unseen rings, opening from the first unseen story with a watermark, idempotent view counts, fan-out cost of push against hybrid, and the cleanup job against a deletion SLA.

**Tasks:**
1. Add replies to stories (a chat message tied to a story id) and check that replies to expired stories are refused.
2. Make the celebrity threshold a follower count that can be crossed in the middle of the run, and handle the switch (stop pushing, keep the old inbox entries valid).
3. Add a "mute" (hide a friend from your tray without unfollowing) and its rule.
4. Add an edge cache for celebrity story lists with a TTL and show that expiry is still exact.
5. Model fan-out lag (stories reach inboxes 0–3 minutes late) and measure how often a tray misses a just-posted story.

**Quick revision:**
- Visible = young, not deleted, followed, not blocked, in the audience at post time.
- Hide by the clock, delete by the job, within an SLA.
- Inbox for ordinary authors, pull for celebrities, rules re-checked at read.
- Backfill on follow; clean inbox entries only for reasons that cannot reverse.
- Watermark on the story id; open from the first unseen; receipts are a set.
