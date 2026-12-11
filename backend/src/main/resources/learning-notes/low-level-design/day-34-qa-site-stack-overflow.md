# Day 34: Design a Q&A Site Like Stack Overflow (questions and answers, up/down votes that toggle and switch, reputation with a floor of 1 and a daily cap of 200, privileges by reputation, accepting an answer, bounties that expire after 7 days, answer ordering, a ledger of applied amounts so every undo is exact, checked against a slow model on 2,000 random sequences, a 400-vote race on 8 threads, two classic voting races shown live, and 8 mutants)

**Goal:** design the core of a Q&A site the way LLD rounds ask for it ("design Stack Overflow", "design a voting and reputation system", "design Quora/Reddit votes"): users post **questions** and **answers**; other users **vote** them up or down (voting the same way again **retracts**, the other way **switches**); votes move the author's **reputation** (+10 up, −2 down, and the voter pays 1 to downvote an answer); reputation **never drops below 1** and **upvotes add at most 200 a day**; reputation unlocks **privileges** (upvote at 15, downvote at 125, bounty at 75); the asker can **accept** one answer (+15 to the answerer, +2 to the asker, nothing for accepting your own); the asker can offer a **bounty** of 50–500 that is paid up front and must be awarded within 7 days; answers are listed **accepted first, then by score, then oldest first**. Proved with 12 tests (including 2,000 random sequences against a slow model and a 400-vote race on 8 threads) and 8 mutants.

**Run:** `java QaLld.java` on JDK 21 (well under a second of work; the time varies by machine). **Practice set:** [Day 34 practice problems](day-34-practice-problems.md). Related: [Day 8 Splitwise](day-08-splitwise.md) (balances from a ledger), [Day 21 digital wallet](day-21-digital-wallet.md) (money moves that must undo exactly), [Day 25 auction](day-25-online-auction-system.md) (deadlines, inclusive or not) and [System Design Day 13](../system-design/day-13-news-feed.md) (ranking at scale).

**How this was verified:** the full program below was compiled and run with JDK 21 on 6 Dec 2026; its real output is pasted under it (it was also run 6 more times with identical output, the same md5 each time: 12/12 tests passed, all 8 mutants killed). The `VoteRace` program in §10 was run too; its counts **change every run**. Days are whole numbers passed in, so every run of the main program is the same. The numbers (+10, −2, 200, 15, 125, 75, 50–500, 7 days) are **inspired by Stack Overflow's rules as I know them, simplified**; the real site has more rules (for example, separate caps, bounty minimums that grow, and a grace period) and changes them over time, so treat these as the interview's assumptions, not as facts about the site.

**One thing learned while building it:** after the tests passed, I ran the 8 mutants against the random test **alone**. It caught six of them, but caught `CapIgnored` and `BountyInclusive` in **0 of 2,000** sequences: with only 4 users, one post can gain at most 30 reputation a day, so the 200 cap is never reached, and a bounty award on exactly its last day almost never comes up. The dedicated tests catch both. A random test only checks the states its inputs can reach.

---

## 1. Words you need today
> **In one line:** the vocabulary of a Q&A site.
>
> **Picture:** a school notice board where pupils pin questions, others pin answers under them, and everyone has a star chart.

| Word | Meaning |
|---|---|
| Post | a question or an answer; both can be voted on |
| Score | upvotes − downvotes on one post |
| Reputation | a user's points, earned from votes, accepts and bounties |
| Vote toggle | voting the same way again removes your vote |
| Vote switch | voting the other way replaces your vote |
| Floor | reputation never goes below 1 |
| Daily cap | at most 200 reputation a day from upvotes (accepts and bounties don't count) |
| Privilege | an action allowed only above some reputation (upvote 15, downvote 125, bounty 75) |
| Accept | the asker marks one answer as the one that solved it |
| Bounty | reputation the asker pays up front to attract answers, awarded to one answer within 7 days |
| Applied amount | the change actually made after the floor or the cap; undoing uses this, not the nominal +10/−2 |
| Ledger | the remembered record of applied changes that makes undo exact |

## 2. Requirements
> **In one line:** what the interviewer usually expects, and what to leave out.
>
> **Picture:** the notice board's rules, pinned in the corner.

**Functional:**
- Users ask questions and post answers.
- Up and down votes on any post except your own; one vote per user per post; the same vote again retracts, the other one switches.
- Reputation: +10 per upvote, −2 per downvote, −1 to the voter for downvoting an answer; floor 1; at most +200 a day from upvotes.
- Privileges: upvote needs 15, downvote 125, offering a bounty 75.
- The asker accepts one answer (+15 / +2; none for your own answer); accepting another moves it; accepting the same one again un-accepts.
- Bounty: 50–500, paid when offered, at least 1 reputation left, one active per question, awarded within 7 days to someone else's answer, unawarded bounties are lost.
- List a question's answers: accepted first, then higher score, then older.

**Non-functional:** every undo restores exactly what was changed; concurrent votes never lose updates or count twice; deterministic output (no hidden clock).

**Out of scope (say so):** search and tags, comments, edits and history, closing and duplicates, moderation and spam, badges, serial-voting detection, notifications.

## 3. Entities and responsibilities
> **In one line:** a service owning users, posts and votes, with each rule as an overridable hook.
>
> **Picture:** the notice board, the star chart and the teacher's rule card.

| Class | Responsibility |
|---|---|
| `Service` | the operations; users and posts by id; votes by `voter:post`; the rule hooks |
| `User` | id, name, reputation, capped gains per day |
| `Post` | id, author, question or answer (and its question), score, the accepted answer with the two amounts it paid, a bounty, the answer ids |
| `Vote` (record) | direction plus the **applied** amounts for the author and the voter |
| `Bounty` | amount, start day, awarded or not |
| rule hooks (`selfVoteAllowed`, `downvoteCost`, `floor`, `dailyCap`, `undoAmount`, `ownAcceptGivesRep`, `answerOrder`, `bountyActive`) | one rule each, so a variant (or a mutant) changes exactly one |

## 4. Class diagram
> **In one line:** one service, three maps, three small classes and a record.
>
> **Picture:** the board, the chart and the box of vote slips.

```text
Service
 │ users: TreeMap<id, User>    posts: TreeMap<id, Post>    votes: HashMap<"voter:post", Vote>
 │ hooks: selfVoteAllowed · downvoteCost · floor · dailyCap · undoAmount · ownAcceptGivesRep · answerOrder · bountyActive
 ├── User(id, name, rep, gained: day -> capped gain)
 ├── Post(id, author, question?, qid, score, accepted, accA, accQ, bounty, answers)
 ├── record Vote(dir, authorDelta, voterDelta)          // what was applied
 └── Bounty(amount, start, awarded)
```

One user's vote on one post:

```text
            up                     up again (retract)
 (none) ─────────► UP ─────────────────────────► (none)
   │                │  ▲
   │ down      down │  │ up      (switch = undo old + apply new)
   ▼                ▼  │
  DOWN ◄────────────┘──┘   down again (retract) ──► (none)
```

## 5. APIs
> **In one line:** ten calls.
>
> **Picture:** the buttons under each post.

```text
int    user(String name)                         void bonus(int user, long n)          long rep(int user)
String ask(int user)                             answer(int user, int questionId)      // "Q1" / "A2"
String vote(int voter, int postId, int dir, long day)      // dir +1 / -1 -> "OK score=N", "RETRACTED score=N", errors
String accept(int user, int answerId)                      // "ACCEPTED A2" / "UNACCEPTED A2" / errors
String bounty(int user, int questionId, long amount, long day)    award(int user, int questionId, int answerId, long day)
String answers(int questionId)                             // "A2:1:acc,A3:0"
```

## 6. The key design decisions
> **In one line:** eight rules, each guarded by a test and a mutant.
>
> **Picture:** eight lines on the teacher's rule card.

1. **No self-votes** (mutant `SelfVoteAllowed` lets users farm their own reputation).
2. **Downvoting an answer costs the voter 1** (mutant `NoDownvoteCost`), so downvotes are used with care; downvoting a question is free.
3. **Floor of 1** (mutant `NoFloor` lets reputation go to 0 and below).
4. **Daily cap of 200 from upvotes** (mutant `CapIgnored`); the cap is per user per day, and accepts and bounties are not capped.
5. **Undo what was applied, not the nominal amount** (mutant `UndoNominal`). A downvote on a user at 1 applied 0; undoing it must give back 0, not +2. An upvote that hit the cap applied 0; retracting it removes 0. This is the heart of the design: every change records its applied amount.
6. **Accepting your own answer earns nothing** (mutant `OwnAcceptGivesRep`), or users would answer themselves for +15.
7. **Answer order: accepted, then score, then id** (mutant `SortScoreOnly` ignores the accepted answer).
8. **The bounty's window is exclusive at the end:** started on day 3, it can be awarded up to day 9, not on day 10 (mutant `BountyInclusive` allows day 10). Same idea as hold expiry in Day 33.

## 7. The full program
> **In one line:** the whole design, a demo, 12 tests and 8 mutants in one file.
>
> **Picture:** the working notice board.

```java
import java.util.*; import java.util.concurrent.*;

// A Stack Overflow-style Q&A site (rules simplified, inspired by Stack Overflow's as I know them): questions and answers,
// up/down votes with toggling and switching, reputation (+10 per upvote, -2 per downvote, -1 to the voter for downvoting an
// answer), a floor of 1, a daily cap of 200 from upvotes, privileges (upvote at 15, downvote at 125, bounty at 75),
// accepting an answer (+15 / +2, none for your own answer), bounties (50-500, 7 days) and answer ordering.
// Every reputation change remembers the amount actually applied, so undoing it is exact. "day" is passed in.
public class QaLld {
    static final class User { final int id; final String name; long rep = 1; final Map<Long, Long> gained = new HashMap<>();   // day -> capped gain so far
        User(int id, String name) { this.id = id; this.name = name; } }
    static final class Bounty { final long amount, start; boolean awarded; Bounty(long amount, long start) { this.amount = amount; this.start = start; } }
    static final class Post { final int id, author, qid; final boolean question; int score; Integer accepted; long accA, accQ; Bounty bounty; final List<Integer> answers = new ArrayList<>();
        Post(int id, int author, boolean question, int qid) { this.id = id; this.author = author; this.question = question; this.qid = qid; } }
    record Vote(int dir, long authorDelta, long voterDelta) {}

    static class Service {
        static final long UP = 10, DOWN = 2, CAP = 200, ACC_A = 15, ACC_Q = 2, PRIV_UP = 15, PRIV_DOWN = 125, PRIV_BOUNTY = 75, BOUNTY_DAYS = 7;
        final Map<Integer, User> users = new TreeMap<>(); final Map<Integer, Post> posts = new TreeMap<>(); final Map<String, Vote> votes = new HashMap<>(); int nextUser = 1, nextPost = 1;

        // ----- hooks (each mutant overrides one) -----
        boolean selfVoteAllowed() { return false; }
        long downvoteCost() { return 1; }                                              // the voter pays 1 to downvote an answer
        long floor() { return 1; }                                                     // reputation never goes below 1
        long dailyCap() { return CAP; }                                                // upvote gains per user per day
        long undoAmount(Vote v, boolean author) { return author ? v.authorDelta() : v.voterDelta(); }   // undo what was applied, not the nominal amount
        boolean ownAcceptGivesRep() { return false; }
        Comparator<Post> answerOrder(Post q) { return Comparator.comparing((Post a) -> !Objects.equals(q.accepted, a.id)).thenComparing(a -> -a.score).thenComparing(a -> a.id); }
        boolean bountyActive(Bounty b, long day) { return b != null && !b.awarded && day < b.start + BOUNTY_DAYS; }   // started on day 3: last day is 9

        long floorAdd(User u, long d) { long applied = d >= 0 ? d : Math.max(d, Math.min(0, floor() - u.rep)); u.rep += applied; return applied; }
        long capAdd(User u, long d, long day) { long room = Math.max(0, dailyCap() - u.gained.getOrDefault(day, 0L)), applied = Math.min(d, room); u.gained.merge(day, applied, Long::sum); u.rep += applied; return applied; }
        void undo(Post p, int voter, Vote v) { p.score -= v.dir(); floorAdd(users.get(p.author), -undoAmount(v, true)); floorAdd(users.get(voter), -undoAmount(v, false)); }

        synchronized int user(String name) { int id = nextUser++; users.put(id, new User(id, name)); return id; }
        synchronized void bonus(int u, long n) { users.get(u).rep += n; }               // e.g. an association bonus: not capped
        synchronized long rep(int u) { return users.get(u).rep; }
        synchronized String ask(int u) { Post p = new Post(nextPost++, u, true, 0); posts.put(p.id, p); return "Q" + p.id; }
        synchronized String answer(int u, int qid) {
            Post q = posts.get(qid); if (q == null || !q.question) return "NO_SUCH";
            Post a = new Post(nextPost++, u, false, qid); posts.put(a.id, a); q.answers.add(a.id); return "A" + a.id;
        }
        synchronized String vote(int voter, int pid, int dir, long day) {
            Post p = posts.get(pid); if (p == null) return "NO_SUCH";
            if (p.author == voter && !selfVoteAllowed()) return "SELF_VOTE";
            String key = voter + ":" + pid; Vote old = votes.get(key);
            if (old != null && old.dir() == dir) { undo(p, voter, old); votes.remove(key); return "RETRACTED score=" + p.score; }
            User v = users.get(voter), au = users.get(p.author);
            if (v.rep < (dir > 0 ? PRIV_UP : PRIV_DOWN)) return "NO_PRIVILEGE";
            if (old != null) undo(p, voter, old);                                      // switching: undo the old vote first
            long ad = dir > 0 ? capAdd(au, UP, day) : floorAdd(au, -DOWN);
            long vd = dir < 0 && !p.question ? floorAdd(v, -downvoteCost()) : 0;
            p.score += dir; votes.put(key, new Vote(dir, ad, vd)); return "OK score=" + p.score;
        }
        synchronized String accept(int u, int aid) {
            Post a = posts.get(aid); if (a == null || a.question) return "NO_SUCH";
            Post q = posts.get(a.qid); if (q.author != u) return "NOT_OWNER";
            boolean same = Objects.equals(q.accepted, aid);
            if (q.accepted != null) { floorAdd(users.get(posts.get(q.accepted).author), -q.accA); floorAdd(users.get(q.author), -q.accQ); q.accepted = null; q.accA = q.accQ = 0; }
            if (same) return "UNACCEPTED A" + aid;
            boolean own = a.author == u;
            q.accA = own && !ownAcceptGivesRep() ? 0 : ACC_A; q.accQ = own ? 0 : ACC_Q;   // accepts are not capped
            users.get(a.author).rep += q.accA; users.get(u).rep += q.accQ; q.accepted = aid; return "ACCEPTED A" + aid;
        }
        synchronized String bounty(int u, int qid, long amount, long day) {
            Post q = posts.get(qid); if (q == null || !q.question) return "NO_SUCH";
            if (q.author != u) return "NOT_OWNER";
            if (bountyActive(q.bounty, day)) return "ACTIVE";
            User us = users.get(u);
            if (us.rep < PRIV_BOUNTY) return "NO_PRIVILEGE";
            if (amount < 50 || amount > 500) return "BAD_AMOUNT";
            if (us.rep - amount < 1) return "NOT_ENOUGH";
            us.rep -= amount; q.bounty = new Bounty(amount, day); return "BOUNTY Q" + qid + " " + amount + " until=" + (day + BOUNTY_DAYS - 1);
        }
        synchronized String award(int u, int qid, int aid, long day) {
            Post q = posts.get(qid); if (q == null || !q.question) return "NO_SUCH";
            if (q.author != u) return "NOT_OWNER";
            if (!bountyActive(q.bounty, day)) return "NO_BOUNTY";
            Post a = posts.get(aid); if (a == null || a.question || a.qid != qid) return "NO_SUCH";
            if (a.author == u) return "OWN_ANSWER";
            users.get(a.author).rep += q.bounty.amount; q.bounty.awarded = true; return "AWARDED " + q.bounty.amount + " to " + users.get(a.author).name;
        }
        synchronized String answers(int qid) {
            Post q = posts.get(qid); List<Post> as = new ArrayList<>(); for (int id : q.answers) as.add(posts.get(id)); as.sort(answerOrder(q));
            StringJoiner j = new StringJoiner(","); for (Post a : as) j.add("A" + a.id + ":" + a.score + (Objects.equals(q.accepted, a.id) ? ":acc" : "")); return j.toString();
        }
    }

    // ---------- mutants ----------
    static class SelfVoteAllowed extends Service { boolean selfVoteAllowed() { return true; } }
    static class NoDownvoteCost extends Service { long downvoteCost() { return 0; } }
    static class NoFloor extends Service { long floor() { return Long.MIN_VALUE / 4; } }
    static class CapIgnored extends Service { long dailyCap() { return Long.MAX_VALUE / 4; } }
    static class UndoNominal extends Service { long undoAmount(Vote v, boolean author) { return author ? (v.dir() > 0 ? UP : -DOWN) : v.voterDelta(); } }
    static class OwnAcceptGivesRep extends Service { boolean ownAcceptGivesRep() { return true; } }
    static class SortScoreOnly extends Service { Comparator<Post> answerOrder(Post q) { return Comparator.comparing((Post a) -> -a.score).thenComparing(a -> a.id); } }
    static class BountyInclusive extends Service { boolean bountyActive(Bounty b, long day) { return b != null && !b.awarded && day <= b.start + BOUNTY_DAYS; } }

    // ---------- the slow model: an event log of reputation entries, every rule written again ----------
    static final class Model {
        final List<String> names = new ArrayList<>(); final List<long[]> rep = new ArrayList<>();       // rep.get(u-1)[0]
        final List<Object[]> posts = new ArrayList<>();                                                  // {author, qid (0 = question), score[], acceptedId[], accA[], accQ[], bounty long[]{amount,start,awarded} or null}
        final List<Object[]> votes = new ArrayList<>();                                                  // {voter, post, dir, authorApplied, voterApplied}
        final List<long[]> gains = new ArrayList<>();                                                    // {user, day, amount}
        long r(int u) { return rep.get(u - 1)[0]; }
        long down(int u, long d) { long cur = r(u); long nv = Math.max(cur + d, Math.min(cur, 1)); long ap = nv - cur; rep.get(u - 1)[0] = nv; return ap; }   // d <= 0
        void add(int u, long d) { if (d >= 0) rep.get(u - 1)[0] += d; else down(u, d); }
        int user(String n) { names.add(n); rep.add(new long[]{1}); return names.size(); }
        Object[] p(int id) { return id >= 1 && id <= posts.size() ? posts.get(id - 1) : null; }
        String ask(int u) { posts.add(new Object[]{u, 0, new int[1], new int[1], new long[1], new long[1], null}); return "Q" + posts.size(); }
        String answer(int u, int q) { Object[] x = p(q); if (x == null || (int) x[1] != 0) return "NO_SUCH"; posts.add(new Object[]{u, q, new int[1], new int[1], new long[1], new long[1], null}); return "A" + posts.size(); }
        Object[] findVote(int v, int pid) { for (Object[] o : votes) if ((int) o[0] == v && (int) o[1] == pid) return o; return null; }
        void undoVote(Object[] o) { Object[] x = p((int) o[1]); ((int[]) x[2])[0] -= (int) o[2]; add((int) x[0], -(long) o[3]); add((int) o[0], -(long) o[4]); votes.remove(o); }
        String vote(int v, int pid, int dir, long day) {
            Object[] x = p(pid); if (x == null) return "NO_SUCH";
            int author = (int) x[0]; if (author == v) return "SELF_VOTE";
            Object[] o = findVote(v, pid);
            if (o != null && (int) o[2] == dir) { undoVote(o); return "RETRACTED score=" + ((int[]) x[2])[0]; }
            if (r(v) < (dir > 0 ? 15 : 125)) return "NO_PRIVILEGE";
            if (o != null) undoVote(o);
            long ad;
            if (dir > 0) { long used = 0; for (long[] g : gains) if (g[0] == author && g[1] == day) used += g[2]; ad = Math.max(0, Math.min(10, 200 - used)); gains.add(new long[]{author, day, ad}); rep.get(author - 1)[0] += ad; }
            else ad = down(author, -2);
            long vd = dir < 0 && (int) x[1] != 0 ? down(v, -1) : 0;
            ((int[]) x[2])[0] += dir; votes.add(new Object[]{v, pid, dir, ad, vd}); return "OK score=" + ((int[]) x[2])[0];
        }
        String accept(int u, int aid) {
            Object[] a = p(aid); if (a == null || (int) a[1] == 0) return "NO_SUCH";
            Object[] q = p((int) a[1]); if ((int) q[0] != u) return "NOT_OWNER";
            int cur = ((int[]) q[3])[0];
            if (cur != 0) { add((int) p(cur)[0], -((long[]) q[4])[0]); add(u, -((long[]) q[5])[0]); ((int[]) q[3])[0] = 0; ((long[]) q[4])[0] = 0; ((long[]) q[5])[0] = 0; }
            if (cur == aid) return "UNACCEPTED A" + aid;
            boolean own = (int) a[0] == u; long ga = own ? 0 : 15, gq = own ? 0 : 2;
            rep.get((int) a[0] - 1)[0] += ga; rep.get(u - 1)[0] += gq; ((int[]) q[3])[0] = aid; ((long[]) q[4])[0] = ga; ((long[]) q[5])[0] = gq; return "ACCEPTED A" + aid;
        }
        boolean live(Object[] q, long day) { long[] b = (long[]) q[6]; return b != null && b[2] == 0 && day - b[1] < 7; }
        String bounty(int u, int qid, long amt, long day) {
            Object[] q = p(qid); if (q == null || (int) q[1] != 0) return "NO_SUCH";
            if ((int) q[0] != u) return "NOT_OWNER";
            if (live(q, day)) return "ACTIVE";
            if (r(u) < 75) return "NO_PRIVILEGE";
            if (amt < 50 || amt > 500) return "BAD_AMOUNT";
            if (r(u) <= amt) return "NOT_ENOUGH";
            rep.get(u - 1)[0] -= amt; q[6] = new long[]{amt, day, 0}; return "BOUNTY Q" + qid + " " + amt + " until=" + (day + 6);
        }
        String award(int u, int qid, int aid, long day) {
            Object[] q = p(qid); if (q == null || (int) q[1] != 0) return "NO_SUCH";
            if ((int) q[0] != u) return "NOT_OWNER";
            if (!live(q, day)) return "NO_BOUNTY";
            Object[] a = p(aid); if (a == null || (int) a[1] != qid) return "NO_SUCH";
            if ((int) a[0] == u) return "OWN_ANSWER";
            long[] b = (long[]) q[6]; rep.get((int) a[0] - 1)[0] += b[0]; b[2] = 1; return "AWARDED " + b[0] + " to " + names.get((int) a[0] - 1);
        }
        String answers(int qid) {
            Object[] q = p(qid); int acc = ((int[]) q[3])[0]; List<Integer> ids = new ArrayList<>();
            for (int i = 1; i <= posts.size(); i++) if ((int) p(i)[1] == qid) ids.add(i);
            List<String> out = new ArrayList<>(); if (ids.contains(acc)) out.add("A" + acc + ":" + ((int[]) p(acc)[2])[0] + ":acc");
            List<Integer> rest = new ArrayList<>(ids); rest.remove(Integer.valueOf(acc));
            while (!rest.isEmpty()) { int best = rest.get(0); for (int i : rest) if (((int[]) p(i)[2])[0] > ((int[]) p(best)[2])[0]) best = i; out.add("A" + best + ":" + ((int[]) p(best)[2])[0]); rest.remove(Integer.valueOf(best)); }
            return String.join(",", out);
        }
    }

    interface Factory { Service make(); }
    static int passed, failed; static boolean quiet;
    static void check(String name, boolean ok) { if (ok) passed++; else { failed++; if (!quiet) System.out.println("  FAIL " + name); } }

    static boolean randomRun(Factory f, long seed) {
        Random r = new Random(seed); Service s = f.make(); Model m = new Model(); long day = 0;
        for (int i = 0; i < 4; i++) { s.user("u" + i); m.user("u" + i); }
        for (int op = 0; op < 40; op++) {
            if (r.nextInt(4) == 0) day++;
            int k = r.nextInt(20), u = 1 + r.nextInt(4), np = m.posts.size(), pid = 1 + r.nextInt(np + 1); String a, b;
            if (k < 2) { long n = r.nextInt(3) == 0 ? 120 : 1 + r.nextInt(20); s.bonus(u, n); m.rep.get(u - 1)[0] += n; a = b = "ok"; }
            else if (k < 4) { a = s.ask(u); b = m.ask(u); }
            else if (k < 7) { a = s.answer(u, pid); b = m.answer(u, pid); }
            else if (k < 14) { int dir = r.nextInt(3) == 0 ? -1 : 1; a = s.vote(u, pid, dir, day); b = m.vote(u, pid, dir, day); }
            else if (k < 16) { a = s.accept(u, pid); b = m.accept(u, pid); }
            else if (k < 18) { long amt = new long[]{30, 50, 100, 500, 600}[r.nextInt(5)]; a = s.bounty(u, pid, amt, day); b = m.bounty(u, pid, amt, day); }
            else { int aid = 1 + r.nextInt(np + 1); a = s.award(u, pid, aid, day); b = m.award(u, pid, aid, day); }
            if (!a.equals(b)) return false;
        }
        for (int u = 1; u <= 4; u++) if (s.rep(u) != m.r(u)) return false;
        for (int i = 1; i <= m.posts.size(); i++) if ((int) m.p(i)[1] == 0 && !s.answers(i).equals(m.answers(i))) return false;
        return true;
    }

    static Service site(Factory f) {                                                   // users 1..4 = ana, ben, chi, dev
        Service s = f.make(); for (String n : new String[]{"ana", "ben", "chi", "dev"}) s.user(n); return s;
    }
    static boolean suite(Factory f, boolean loud) {
        quiet = !loud; int p0 = passed, f0 = failed;
        { Service s = site(f); s.bonus(2, 14); s.ask(1); s.answer(3, 1);
          check("an upvote gives the author +10 on questions and answers", s.vote(2, 1, 1, 0).equals("OK score=1") && s.vote(2, 2, 1, 0).equals("OK score=1") && s.rep(1) == 11 && s.rep(3) == 11); }
        { Service s = site(f); s.bonus(1, 500); s.ask(1); s.bonus(2, 13); s.answer(3, 1);
          boolean a = s.vote(1, 1, 1, 0).equals("SELF_VOTE") && s.vote(2, 1, 1, 0).equals("NO_PRIVILEGE") && s.rep(1) == 501; s.bonus(2, 1);
          check("no self-votes; upvote needs 15, downvote 125", a && s.vote(2, 1, 1, 0).equals("OK score=1") && s.vote(2, 2, -1, 0).equals("NO_PRIVILEGE")); }
        { Service s = site(f); s.bonus(1, 200); s.bonus(2, 200); s.bonus(3, 200); s.ask(1); s.answer(3, 1);
          s.vote(2, 2, -1, 0); s.vote(2, 1, -1, 0);
          check("a downvote costs the author 2; the voter pays 1 only on answers", s.rep(3) == 199 && s.rep(1) == 199 && s.rep(2) == 200); }
        { Service s = site(f); s.bonus(2, 200); s.bonus(3, 50); s.ask(1); s.answer(3, 1);
          boolean up = s.vote(2, 2, 1, 0).equals("OK score=1") && s.rep(3) == 61, again = s.vote(2, 2, 1, 0).equals("RETRACTED score=0") && s.rep(3) == 51;
          s.vote(2, 2, 1, 0); boolean sw = s.vote(2, 2, -1, 0).equals("OK score=-1") && s.rep(3) == 49 && s.rep(2) == 200;
          check("the same vote again retracts it; the opposite vote switches it", up && again && sw); }
        { Service s = site(f); s.bonus(2, 200); s.ask(1); s.answer(3, 1);
          boolean d = s.vote(2, 2, -1, 0).equals("OK score=-1") && s.rep(3) == 1 && s.rep(2) == 200;
          check("reputation never drops below 1, and retracting doesn't hand out a free +2", d && s.vote(2, 2, -1, 1).equals("RETRACTED score=0") && s.rep(3) == 1 && s.rep(2) == 201); }
        { Service s = site(f); int[] v = new int[25]; for (int i = 0; i < 25; i++) { v[i] = s.user("v" + i); s.bonus(v[i], 20); } s.ask(1);
          for (int i = 0; i < 25; i++) s.vote(v[i], 1, 1, 3);
          boolean capped = s.rep(1) == 201; s.vote(v[24], 1, 1, 3); boolean free = s.rep(1) == 201; s.vote(v[24], 1, 1, 4);
          check("upvotes add at most 200 a day; retracting a vote that added nothing removes nothing; a new day has room", capped && free && s.rep(1) == 211); }
        { Service s = site(f); s.ask(1); s.answer(2, 1); s.answer(3, 1); s.answer(1, 1);
          boolean a = s.accept(2, 2).equals("NOT_OWNER") && s.accept(1, 2).equals("ACCEPTED A2") && s.rep(2) == 16 && s.rep(1) == 3;
          boolean b = s.accept(1, 3).equals("ACCEPTED A3") && s.rep(2) == 1 && s.rep(3) == 16 && s.rep(1) == 3;
          boolean c = s.accept(1, 3).equals("UNACCEPTED A3") && s.rep(3) == 1 && s.rep(1) == 1 && s.accept(1, 4).equals("ACCEPTED A4") && s.rep(1) == 1;
          check("accept: +15 / +2, moving it moves the +15, accepting again un-accepts, your own answer earns nothing", a && b && c); }
        { Service s = site(f); s.bonus(1, 199); s.ask(1); s.answer(2, 1); s.answer(1, 1);
          boolean st = s.bounty(1, 1, 100, 3).equals("BOUNTY Q1 100 until=9") && s.rep(1) == 100 && s.bounty(1, 1, 50, 5).equals("ACTIVE");
          boolean own = s.award(1, 1, 3, 9).equals("OWN_ANSWER") && s.award(2, 1, 2, 9).equals("NOT_OWNER");
          Service t = site(f); t.bonus(1, 199); t.ask(1); t.answer(2, 1); t.bounty(1, 1, 100, 3);
          check("a bounty is paid up front, one at a time, ends after 7 days and can't go to your own answer",
              st && own && s.award(1, 1, 2, 9).equals("AWARDED 100 to ben") && s.rep(2) == 101 && t.award(1, 1, 2, 10).equals("NO_BOUNTY") && t.rep(2) == 1); }
        { Service s = site(f); s.ask(1); s.bonus(1, 73);
          boolean a = s.bounty(1, 1, 50, 0).equals("NO_PRIVILEGE"); s.bonus(1, 1);
          check("bounty checks: 75 reputation, 50-500, and at least 1 left after paying", a && s.bounty(1, 1, 40, 0).equals("BAD_AMOUNT") && s.bounty(1, 1, 501, 0).equals("BAD_AMOUNT")
              && s.bounty(1, 1, 75, 0).equals("NOT_ENOUGH") && s.bounty(1, 1, 74, 0).equals("BOUNTY Q1 74 until=6") && s.rep(1) == 1); }
        { Service s = site(f); s.bonus(4, 100); s.ask(1); s.answer(2, 1); s.answer(3, 1); s.answer(2, 1); s.vote(4, 3, 1, 0); s.vote(4, 4, 1, 0); s.accept(1, 2);
          check("answers: accepted first, then higher score, then older", s.answers(1).equals("A2:0:acc,A3:1,A4:1")); }
        { boolean ok = true; for (long sd = 1; sd <= 2_000 && ok; sd++) ok = randomRun(f, sd); check("2,000 random sequences of 40 operations match the slow model", ok); }
        { Service s = site(f); s.ask(1); int[] v = new int[400]; for (int i = 0; i < 400; i++) { v[i] = s.user("v" + i); s.bonus(v[i], 14); }
          ExecutorService ex = Executors.newFixedThreadPool(8); List<Future<String>> fu = new ArrayList<>();
          for (int i = 0; i < 400; i++) { int n = i; fu.add(ex.submit(() -> s.vote(v[n], 1, 1, 0))); }
          int ok = 0; for (Future<String> x : fu) try { if (x.get().startsWith("OK")) ok++; } catch (Exception e) { }
          ex.shutdown(); check("400 upvotes on 8 threads: 400 OK, score 400, author capped at 1 + 200", ok == 400 && s.posts.get(1).score == 400 && s.rep(1) == 201); }
        quiet = false; return failed - f0 == 0 && passed - p0 == 12;
    }

    public static void main(String[] args) {
        Service s = site(Service::new); s.bonus(2, 200); s.bonus(4, 30);
        System.out.println("demo (ana 1, ben 201 after a bonus, chi 1, dev 31 after a bonus; days are whole numbers):");
        System.out.println("  ana asks                              -> " + s.ask(1));
        System.out.println("  chi answers, ben answers              -> " + s.answer(3, 1) + ", " + s.answer(2, 1));
        System.out.println("  ana upvotes her own question          -> " + s.vote(1, 1, 1, 0));
        System.out.println("  chi (rep 1) upvotes the question      -> " + s.vote(3, 1, 1, 0) + "  (upvoting needs 15)");
        System.out.println("  dev upvotes the question and A2       -> " + s.vote(4, 1, 1, 0) + ", " + s.vote(4, 2, 1, 0) + "  (ana " + s.rep(1) + ", chi " + s.rep(3) + ")");
        System.out.println("  dev downvotes A3                      -> " + s.vote(4, 3, -1, 0) + "  (downvoting needs 125)");
        System.out.println("  ben downvotes A2                      -> " + s.vote(2, 2, -1, 0) + "  (chi " + s.rep(3) + ", ben " + s.rep(2) + ": the voter pays 1)");
        System.out.println("  ben changes his mind: downvote again  -> " + s.vote(2, 2, -1, 1) + "  (chi " + s.rep(3) + ", ben " + s.rep(2) + ")");
        System.out.println("  ana accepts A3 (ben's)                -> " + s.accept(1, 3) + "  (ben " + s.rep(2) + ", ana " + s.rep(1) + ")");
        System.out.println("  ana switches to A2 (chi's)            -> " + s.accept(1, 2) + "  (ben " + s.rep(2) + ", chi " + s.rep(3) + ", ana " + s.rep(1) + ")");
        System.out.println("  answer order                          -> " + s.answers(1));
        System.out.println("  ben asks, offers 100 bounty on day 2 -> " + s.ask(2) + ", " + s.bounty(2, 4, 100, 2) + "  (ben " + s.rep(2) + ")");
        System.out.println("  chi and dev answer Q4                 -> " + s.answer(3, 4) + ", " + s.answer(4, 4));
        System.out.println("  ben awards dev on day 8               -> " + s.award(2, 4, 6, 8) + "  (dev " + s.rep(4) + ")");
        System.out.println("  ben tries a second award on day 8     -> " + s.award(2, 4, 5, 8));
        System.out.println("  final reputation                      -> ana " + s.rep(1) + ", ben " + s.rep(2) + ", chi " + s.rep(3) + ", dev " + s.rep(4));
        System.out.println("tests on the real design:");
        boolean ok = suite(Service::new, true);
        System.out.println("  " + passed + " passed, " + failed + " failed -> " + (ok ? "ALL PASS" : "BROKEN"));
        System.out.println("mutants (each must be killed):");
        Map<String, Factory> muts = new LinkedHashMap<>();
        muts.put("SelfVoteAllowed", SelfVoteAllowed::new); muts.put("NoDownvoteCost", NoDownvoteCost::new); muts.put("NoFloor", NoFloor::new); muts.put("CapIgnored", CapIgnored::new);
        muts.put("UndoNominal", UndoNominal::new); muts.put("OwnAcceptGivesRep", OwnAcceptGivesRep::new); muts.put("SortScoreOnly", SortScoreOnly::new); muts.put("BountyInclusive", BountyInclusive::new);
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
demo (ana 1, ben 201 after a bonus, chi 1, dev 31 after a bonus; days are whole numbers):
  ana asks                              -> Q1
  chi answers, ben answers              -> A2, A3
  ana upvotes her own question          -> SELF_VOTE
  chi (rep 1) upvotes the question      -> NO_PRIVILEGE  (upvoting needs 15)
  dev upvotes the question and A2       -> OK score=1, OK score=1  (ana 11, chi 11)
  dev downvotes A3                      -> NO_PRIVILEGE  (downvoting needs 125)
  ben downvotes A2                      -> OK score=0  (chi 9, ben 200: the voter pays 1)
  ben changes his mind: downvote again  -> RETRACTED score=1  (chi 11, ben 201)
  ana accepts A3 (ben's)                -> ACCEPTED A3  (ben 216, ana 13)
  ana switches to A2 (chi's)            -> ACCEPTED A2  (ben 201, chi 26, ana 13)
  answer order                          -> A2:1:acc,A3:0
  ben asks, offers 100 bounty on day 2 -> Q4, BOUNTY Q4 100 until=8  (ben 101)
  chi and dev answer Q4                 -> A5, A6
  ben awards dev on day 8               -> AWARDED 100 to dev  (dev 131)
  ben tries a second award on day 8     -> NO_BOUNTY
  final reputation                      -> ana 13, ben 101, chi 26, dev 131
tests on the real design:
  12 passed, 0 failed -> ALL PASS
mutants (each must be killed):
  SelfVoteAllowed: killed (2 failing tests)
  NoDownvoteCost: killed (4 failing tests)
  NoFloor: killed (2 failing tests)
  CapIgnored: killed (2 failing tests)
  UndoNominal: killed (3 failing tests)
  OwnAcceptGivesRep: killed (2 failing tests)
  SortScoreOnly: killed (2 failing tests)
  BountyInclusive: killed (1 failing tests)
  8/8 mutants killed
```

## 8. How the built-in pieces work inside
> **In one line:** what the library calls used here do inside, with equivalent code and cost.
>
> **Picture:** opening the back of the notice board.

| Built-in | What it does inside | Equivalent idea | Cost |
|---|---|---|---|
| `TreeMap<Integer, User/Post>` | red-black tree: iteration in id order | `HashMap` (order not needed for lookups) | O(log n) |
| `HashMap<String, Vote>` with key `voter + ":" + post` | one entry per (voter, post) pair | a `record VoteKey(int voter, int post)` key (no string building) | O(1) average |
| `record Vote(...)` | final fields, constructor, `equals`/`hashCode`/`toString` generated | a hand-written value class | - |
| `Map.merge(day, applied, Long::sum)` | adds to the day's capped gain in one call | `getOrDefault` + `put` | O(1) |
| `Objects.equals(q.accepted, a.id)` | null-safe comparison of an `Integer` with an `int` (avoids `==` on boxed values) | `q.accepted != null && q.accepted == a.id` | O(1) |
| `Comparator.comparing(...).thenComparing(...)` | accepted (false sorts before true), then −score, then id | a hand-written compare | - |
| `List.sort` | TimSort over the answers | the model picks the best repeatedly | O(a log a) |
| `synchronized` methods | one thread at a time in the service: read-check-write of votes and reputation is atomic | per-post locks; DB transactions | uncontended: cheap |
| `AtomicInteger`, `LongAdder` (§10) | a CPU compare-and-swap loop; `LongAdder` spreads counts over cells and sums on read | a lock around `++` | O(1); `LongAdder` scales better under contention, reads cost more |
| `ConcurrentHashMap.putIfAbsent` (§10) | checks and inserts under the bin's lock in one step | `synchronized` check + put | O(1) average |

## 9. Dry run of the demo
> **In one line:** follow the star chart through the demo, call by call.
>
> **Picture:** the stars moving on the chart after each call.

| Step | Call | What happens | ana | ben | chi | dev |
|---|---|---|---|---|---|---|
| 0 | start | ben gets +200, dev +30 as bonuses | 1 | 201 | 1 | 31 |
| 1 | ana asks Q1; chi answers A2, ben answers A3 | posts share one id counter | 1 | 201 | 1 | 31 |
| 2 | ana upvotes Q1 | her own post → SELF_VOTE | 1 | 201 | 1 | 31 |
| 3 | chi upvotes Q1 | rep 1 < 15 → NO_PRIVILEGE | 1 | 201 | 1 | 31 |
| 4 | dev upvotes Q1 and A2 | +10 to ana, +10 to chi; voters pay nothing for upvotes | 11 | 201 | 11 | 31 |
| 5 | dev downvotes A3 | 31 < 125 → NO_PRIVILEGE | 11 | 201 | 11 | 31 |
| 6 | ben downvotes A2 | chi −2, ben pays 1; A2 score 0 | 11 | 200 | 9 | 31 |
| 7 | ben downvotes A2 again | same direction → retract: both applied amounts are undone; A2 score back to 1 | 11 | 201 | 11 | 31 |
| 8 | ana accepts A3 | ben +15, ana +2 | 13 | 216 | 11 | 31 |
| 9 | ana accepts A2 instead | undo the old pair (ben −15, ana −2), apply the new one (chi +15, ana +2) | 13 | 201 | 26 | 31 |
| 10 | answers of Q1 | A2 accepted first, then A3 | | | | |
| 11 | ben asks Q4, bounty 100 on day 2 | paid up front; can be awarded up to day 8 (2 + 7 − 1) | 13 | 101 | 26 | 31 |
| 12 | chi A5, dev A6; ben awards A6 on day 8 | last valid day; dev +100 (not capped) | 13 | 101 | 26 | 131 |
| 13 | ben awards again | the bounty is spent → NO_BOUNTY | 13 | 101 | 26 | 131 |

## 10. Concurrency: lost votes and double votes
> **In one line:** "read the score, add one, write it back" and "check whether the user voted, then record the vote" must each be one atomic step.
>
> **Picture:** two teachers both read 7 stars on the chart, both write 8, and one star is lost; or both see "no vote yet" for the same pupil and both count it.

```java
import java.util.*; import java.util.concurrent.*; import java.util.concurrent.atomic.*;

// Two races in a voting system. (1) A score counter: 8 threads add 1 each, 200,000 times in total: a plain int++ loses updates,
// AtomicInteger and LongAdder don't. (2) One vote per user: 8 threads each try to record a vote for the same 20,000 users;
// "containsKey then put" accepts some users twice, putIfAbsent never does. Counts vary by run.
public class VoteRace {
    static int plain;
    static long run(String mode) throws Exception {
        plain = 0; AtomicInteger at = new AtomicInteger(); LongAdder ad = new LongAdder(); ConcurrentHashMap<Integer, Integer> m = new ConcurrentHashMap<>(); AtomicInteger accepted = new AtomicInteger();
        CountDownLatch go = new CountDownLatch(1); ExecutorService ex = Executors.newFixedThreadPool(8);
        for (int t = 0; t < 8; t++) { int me = t; ex.submit(() -> { go.await();
            switch (mode) {
                case "int++" -> { for (int i = 0; i < 25_000; i++) plain++; }
                case "AtomicInteger" -> { for (int i = 0; i < 25_000; i++) at.incrementAndGet(); }
                case "LongAdder" -> { for (int i = 0; i < 25_000; i++) ad.increment(); }
                case "containsKey+put" -> { for (int u = 0; u < 20_000; u++) if (!m.containsKey(u)) { Thread.onSpinWait(); m.put(u, me); accepted.incrementAndGet(); } }
                default -> { for (int u = 0; u < 20_000; u++) if (m.putIfAbsent(u, me) == null) accepted.incrementAndGet(); }
            } return null; }); }
        go.countDown(); ex.shutdown(); ex.awaitTermination(1, TimeUnit.MINUTES);
        return switch (mode) { case "int++" -> plain; case "AtomicInteger" -> at.get(); case "LongAdder" -> ad.sum(); default -> accepted.get(); };
    }
    public static void main(String[] a) throws Exception {
        for (String mode : new String[]{"int++", "AtomicInteger", "LongAdder", "containsKey+put", "putIfAbsent"}) {
            long want = mode.contains("ut") || mode.contains("Key") ? 20_000 : 200_000; StringJoiner j = new StringJoiner(", "); int wrong = 0;
            for (int r = 0; r < 5; r++) { long v = run(mode); j.add(String.format("%,d", v)); if (v != want) wrong++; }
            System.out.printf("%-16s expected %,7d, got: %s  (wrong in %d of 5 runs)%n", mode, want, j, wrong);
        }
    }
}
```

Real output (JDK 21):

```text
int++            expected 200,000, got: 27,731, 41,292, 35,180, 33,534, 90,806  (wrong in 5 of 5 runs)
AtomicInteger    expected 200,000, got: 200,000, 200,000, 200,000, 200,000, 200,000  (wrong in 0 of 5 runs)
LongAdder        expected 200,000, got: 200,000, 200,000, 200,000, 200,000, 200,000  (wrong in 0 of 5 runs)
containsKey+put  expected  20,000, got: 54,441, 31,709, 66,906, 38,136, 25,876  (wrong in 5 of 5 runs)
putIfAbsent      expected  20,000, got: 20,000, 20,000, 20,000, 20,000, 20,000  (wrong in 0 of 5 runs)
```

- **`int++` lost updates in most runs, and by how much changes every run.** Across the four batches of 5 runs I made while writing this (the pasted one included), totals ranged from 27,731 to exactly 200,000. A run can come out right, which is why a passing test proves nothing. Part of the loss here is probably the JIT keeping the counter in a register for many iterations (as I know it), which makes the loss larger than plain interleaving would.
- **`AtomicInteger` and `LongAdder` were exact every time.** `LongAdder` keeps several cells and adds them up when read, so it scales better when many threads count the same thing (a hot post's score), as I know it.
- **"containsKey then put" counted some users two or more times in every run** (22,867–66,906 accepted votes for 20,000 users across the four batches), even though the map itself is thread-safe: each call is atomic, the pair isn't. `putIfAbsent` was exact every time.
- **The main design uses `synchronized` methods.** Its race test (400 users upvoting one question on 8 threads) gives score 400 and the author exactly 1 + 200 (the cap).
- **In a database (as I know it; not run here):** a unique key on `(voter_id, post_id)` makes double votes impossible; `UPDATE posts SET score = score + 1 WHERE id = ?` is atomic; the reputation change goes in the same transaction as the vote row. For hot posts, count votes in an append-only table and update the score in batches.

## 11. Extensibility: likely follow-ups
> **In one line:** how the design bends for common follow-up questions.
>
> **Picture:** extra pins and sections added to the board.

- **Reputation as an event log:** store every applied change (`user, amount, reason, post, day`) and compute reputation as the sum; undo becomes "append the opposite entry". It gives an audit trail and makes recounts possible (Splitwise and wallet days use the same idea).
- **Rules as configuration:** a `ReputationPolicy` object (amounts, caps, thresholds) instead of constants, so a "Stack Exchange site" can have its own numbers; the hooks become its methods.
- **Badges and notifications:** publish events (`VoteCast`, `AnswerAccepted`, `BountyAwarded`) and let badge and notification listeners react (Observer, or the outbox pattern from backend Day 31).
- **Serial-voting detection:** a nightly job looks for one voter giving many votes to one author and reverses them through the same undo path.
- **Tags and search:** a tag index (`tag → question ids`) and a ranking (score, recency, answers); see backend Day 36 for the full-text side.
- **Bounty expiry with a grace period:** state `ACTIVE → GRACE → EXPIRED`; automatic award to the top answer in the grace period.

## 12. Common mistakes
> **In one line:** what interviewers mark down.
>
> **Picture:** the pins that fall off the board.

1. Storing only the score and the reputation, so a retract can't know what to undo.
2. Undoing the nominal amount (+2 back after a downvote that applied 0 at the floor).
3. Letting reputation go below 1, or applying the cap to accepts and bounties.
4. Allowing self-votes or self-accept rewards.
5. Treating "vote again" as a second vote instead of a retract.
6. Checking privileges on retract (anyone may take back their own vote).
7. A bounty that doesn't take the reputation up front (users offer bounties they can't pay).
8. Inclusive deadlines without saying so (day 10 vs day 9).
9. `==` on `Integer` ids (works for small values only, because of the cache of boxed values from −128 to 127).
10. Check-then-act on votes without a lock or a unique key.

## 13. Every-corner checklist
> **In one line:** corners to test before saying "done".
>
> **Picture:** the board inspector's list.

- Vote on own post; vote on a missing post; vote with too little reputation; retract with too little reputation (allowed).
- Up → up (retract), up → down (switch), down → down (retract), down → up (switch).
- Author at 1 being downvoted; voter at 1 downvoting an answer; the reversal of each.
- The 200th point of the day, a vote that would cross 200, a vote after the cap, the next day.
- Accept, move the accept, un-accept, accept your own answer, accept by a non-owner.
- Bounty with 74 reputation, 49 and 501, leaving exactly 0 or exactly 1, a second bounty while active, a new bounty after the old one ended.
- Award on the last day and the day after; award to your own answer; to an answer on another question; twice.
- Answers with equal scores; the accepted answer with the lowest score.
- Many threads voting on the same post.

## 14. Interview questions with answers
> **In one line:** short answers for the round.
>
> **Picture:** the whiteboard after the round.

1. **How do you store votes?** One record per (voter, post) with the direction and the applied amounts; a unique key on the pair.
2. **What happens when a user votes the same way twice?** The second call retracts: undo the applied amounts and delete the record.
3. **Why remember the applied amount?** The floor and the cap change what a vote actually did; undoing the nominal amount would create or destroy reputation.
4. **How does the daily cap work?** Per user per day, sum the capped gains; grant `min(10, 200 − used)`; accepts and bounties bypass it.
5. **Where do privileges get checked?** On new votes and switches, using the voter's current reputation; not on retracts.
6. **How do you sort answers?** Accepted first, then score descending, then creation order.
7. **How do you make the bounty safe?** Deduct at offer time, require reputation − amount ≥ 1, one active bounty per question, award only to others' answers, before the end day.
8. **How do you handle concurrent votes?** A lock (or a transaction) around read-check-write; in a database, a unique key plus atomic `UPDATE score = score + 1`.
9. **How do you recompute reputation if a rule changes?** Keep an event log of votes and accepts, and replay it with the new rules.
10. **How would you detect vote fraud?** Look for voting rings: many votes from one voter to one author, or new accounts voting together; reverse through the normal undo.
11. **What design patterns fit?** Strategy (reputation policy, answer ranking), Observer (badges, notifications), Command (votes as undoable actions).
12. **Score of a post vs reputation of a user?** The score counts votes; reputation is what the votes paid after rules. They can disagree (the cap, the floor).

## 15. Scenario-based questions
> **In one line:** production stories and what to do.
>
> **Picture:** the board's incident log.

1. **A user's reputation went to −3.** The floor wasn't applied on a reversal or a bounty: apply the floor in one helper used by every change.
2. **After a mass vote reversal, some users ended with more reputation than before.** Reversals used +2 per downvote instead of the applied amount: store applied amounts.
3. **A viral question's score is lower than the number of vote rows.** Lost updates on `score++`: atomic update, or recompute from the vote rows.
4. **One user has two votes on the same answer.** Check-then-insert without a unique key: add the key, deduplicate, recompute.
5. **Users answer their own questions and accept for +15.** Own-answer accepts must pay nothing.
6. **A bounty was awarded a day late, and the user complains when another was refused on the same day.** Define the window precisely (exclusive end) and use the same check everywhere.
7. **Reputation dashboards disagree with users' profiles.** Two code paths compute reputation; keep one ledger and derive both.

## 16. Quick revision
> **In one line:** the Q&A design on one card.
>
> **Picture:** the sticky note on the board.

- Posts (questions and answers), votes per (voter, post), reputation per user; each rule as one hook.
- +10 up, −2 down, −1 to the voter on answer downvotes; floor 1; 200 a day from upvotes; accepts +15/+2 and bounties not capped.
- Same vote again = retract; other vote = switch (undo, then apply); privileges checked on new votes only.
- **Every change records its applied amount; undo uses it.**
- Accept: the asker only; moving it moves the +15; own answer pays nothing.
- Bounty: 75 rep, 50–500, paid up front, ≥ 1 left, one at a time, 7 days with an exclusive end, never to yourself.
- Answers: accepted, score, oldest.
- Concurrency: `synchronized`/transactions; unique key on (voter, post); `putIfAbsent`, not `containsKey` + `put`; `int++` loses updates.
- Tests: 12 including 2,000 random sequences against a slow model; the random test alone missed the cap and the bounty's last day, so dedicated tests cover them.
