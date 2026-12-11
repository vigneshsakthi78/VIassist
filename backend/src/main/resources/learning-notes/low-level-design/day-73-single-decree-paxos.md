# Day 73: Design Single-Decree Paxos: Proposers, Acceptors, a Learner and One Value Chosen Forever (how a group of machines agrees on one value while messages are lost, duplicated and reordered and machines crash and restart: ballots, promises, adopting the highest accepted value, majorities that must overlap, and why two proposers can duel forever without breaking safety; 12 tests, 9 planted bugs plus five harmless-looking variants, a model check of 2,000 random runs, and a dueling experiment with and without random backoff)

**Goal:**
- Design **single-decree Paxos** (as I know it from Lamport's "Paxos Made Simple", 2001): **proposers** suggest values, **acceptors** vote, a **learner** finds out what was chosen. Once a majority of acceptors accepts one value at one ballot, that value is **chosen**, and no later ballot can choose anything else.
- Know the two phases by heart:
  - **Phase 1:** Prepare(b) → Promise(b, the acceptor's last accepted ballot and value), or a refusal.
  - **Phase 2:** Accept(b, v) → Accepted(b, v), or a refusal. The value v is **the value of the highest accepted ballot reported in the promises**, and only if none was reported, the proposer's own.
- Know what interviewers probe:
  - why ballots must be unique and ordered, and what goes wrong without the proposer id in them;
  - why an acceptor must write its promise and acceptance to disk before replying;
  - why a quorum is a majority and not "half";
  - why the learner counts distinct acceptors at one ballot;
  - why Paxos is safe but not guaranteed to finish (duelling proposers), and what fixes that in practice (a leader, random backoff).
- Ready for: "Explain Paxos", "How do replicas agree on one value when messages can be lost?", "Why is Paxos safe even with two leaders?", "What is the difference between Paxos and Raft?", "Two proposers keep pre-empting each other: what do you do?".

**Run:** `java PaxosLab.java` on JDK 21 (about 2 s: the tests, the 9 mutants against the tests and against 2,000 random runs each, the real design, five harmless variants, and the dueling experiment). The timed part: `javac PaxosLab.java PaxosTimed.java && java PaxosTimed` (about 3 s; its times change every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- All roles are objects in one thread. A message waits in one network list until the program delivers it, in an order a test chooses or a seeded `Random` picks, so any message can overtake any other. The network can **drop** or **duplicate** a message. An acceptor can **crash** (it loses messages sent to it) and **restart** (with its promise and acceptance, which stand for what it wrote to disk).
- What I say about Lamport's papers, Multi-Paxos, Raft, Zab, Chubby, Spanner and other products is as I know it; none of them ran today.
- `PaxosLab` printed the same output on 6 runs (md5 `ee6f374f`), and the pasted output is a 7th. Its 12 tests passed, all 9 planted bugs (mutants) were killed by the tests, and the real design failed 0 of 2,000 random runs.
- **The model check:**
  - **Each random run:** 3 or 5 acceptors, 2 or 3 proposers, 40 to 299 steps. A step is a proposer starting a new ballot (10%), the delivery of one random message (65%), a drop (8%), a duplicate (7%), a crash (5%) or a restart (5%) of a random acceptor. Then comes a **calm** ending: every acceptor restarts, the network drains, and proposer 0 retries up to 3 times.
  - **The oracle** (ground truth, which no real node has) records, for every (ballot, value), which acceptors accepted it. A value is **chosen** the moment a majority of acceptors has accepted it at one ballot.
  - **Checked:** at most one value is ever chosen (**safety**); the learner never learns a value that isn't chosen, and never two; every value a proposer sends in an Accept was proposed by someone; and after the calm ending something is learned (**liveness once things are calm**).
- **What I simplified, on purpose:**
  - One decision, not a log of them (Multi-Paxos is in section 11).
  - One learner that hears every Accepted message, and no timeouts: in the random runs a proposer retries only when the run says so.
  - A ballot is `round × 16 + proposer id`, so up to 16 proposers.
- **Things I changed after a run:**
  - **Seeds.** My random runs first used `new Random(seed)` with seeds 1, 2, 3 and so on, and `nextBoolean()` chose 3 acceptors in every one of the 2,000 runs: the first output of `java.util.Random` barely changes between small neighbouring seeds. I now scramble the seed (`seed × 0x9E3779B97F4A7C15`), and 1,028 of the 2,000 runs have 5 acceptors.
  - **A proposer gave up on a ballot that was winning.** In the dueling experiment, a single proposer averaged 1.1 ballots, not 1. Tracing seed 1 showed why: acceptor 1 received the Accept for ballot 16 *before* the Prepare for ballot 16 (the network reorders). It accepted and so promised 16, then refused the late Prepare, since 16 is not above 16. My proposer treated any refusal of its ballot as a defeat and started ballot 32. Now a proposer abandons its ballot only when the refusal reports a **higher** promise. Afterwards: 1.0 ballots for a single proposer, and still 12/12 tests, 9/9 mutants killed, 0 of 2,000 failures. The old behaviour was safe, just wasteful.
  - **Test 8** used `findFirst().get()`, which threw an exception under one mutant instead of failing; it now uses `orElse(null)`.
  - **Two planned mutants turned out safe.** "Ballots without the proposer id" and "an Accept doesn't raise the promise" failed 0 of 2,000 random runs, so they are listed as variants (section 6 explains why each is safe here), and I added the combination that *is* unsafe as a mutant: equal ballots plus promising on an equal ballot.

---

## 1. Words you need today
> **In one line:** a few roles, two phases and one number that orders everything.
>
> **Picture:** a committee choosing a restaurant by phone, where calls get lost and members fall asleep.

- **Proposer:** suggests a value and runs the two phases. **Acceptor:** votes; its memory (promise, last acceptance) must survive a crash. **Learner:** finds out what was chosen. One machine often plays all three.
- **Ballot (proposal number):** a unique, totally ordered number. Here `round × 16 + id`, so proposers never share one.
- **Promise:** "I will not accept anything below ballot b." Sent in reply to Prepare(b), together with the acceptor's last accepted (ballot, value), if any.
- **Accept / Accepted:** "please accept v at ballot b" / "I did".
- **Chosen:** a majority of acceptors accepted the same value at the same ballot. It is a fact about the whole system, which no single node sees directly.
- **Quorum:** any majority, `n / 2 + 1`. Two majorities always share at least one acceptor.
- **Refusal (NACK):** an optional reply saying "I promised a higher ballot, here it is". Paxos is safe without it; it only saves waiting for a timeout.
- **Safety and liveness:** "nothing bad happens" (never two values) and "something good eventually happens" (a value gets chosen). Paxos guarantees the first always and the second only when one proposer runs alone for long enough.

## 2. Requirements
> **In one line:** choose at most one value, only a proposed one, and learn it; survive loss, duplicates, reordering and f crashes out of 2f + 1.
>
> **Picture:** the committee's rules written on the first page of the minutes.

- **Functional:**
  - A proposer can propose a value at any time, any number of times.
  - Only a proposed value can be chosen (no invented values).
  - **At most one** value is chosen, forever, whatever happens.
  - The learner learns a value only if it was chosen.
- **Faults tolerated:**
  - Messages lost, duplicated, delayed and reordered arbitrarily (no corruption: no Byzantine faults).
  - Acceptors crash and restart with what they wrote to disk; with 2f + 1 acceptors, up to f may be down and a value can still be chosen (tests 6 and 7).
  - Any number of proposers, including several at once.
- **Not required:** finishing in bounded time. The FLP result (as I know it: Fischer, Lynch and Paterson, 1985) says no deterministic protocol can guarantee both safety and termination in an asynchronous system with even one crash, so Paxos keeps safety and gives up guaranteed termination.

## 3. Entities and responsibilities
> **In one line:** three records of state and one message type with five kinds.
>
> **Picture:** each committee member's notebook, and the phone line.

- **`Acceptor`:** `promised` (the highest ballot it promised), `accB` and `accV` (its last acceptance), `up`. The first three are its disk; `restart` keeps them.
- **`Proposer`:** `id`, its own `value`, `round` and `ballot`, `maxSeen` (the highest ballot it heard about in a refusal), `phase` (0 idle, 1 collecting promises, 2 Accepts sent), the `promises` received for its current ballot (one per acceptor, in a `TreeMap`), and `proposed`, the value it sent.
- **`Msg(type, from, to, b, ab, v)`:** PREPARE, PROMISE (with `ab`, `v` = the last acceptance), NACK (with `ab` = the higher promise), ACCEPT, ACCEPTED (to the learner).
- **`Sim`:** the network list, the acceptors and proposers, the learner's `heard` map ((ballot, value) → distinct acceptors), and the oracle (`truth`, `chosen`). Its small hook methods are what each mutant overrides.

## 4. The flow
> **In one line:** prepare, promise, adopt, accept, accepted, learn.
>
> **Picture:** "Can I call a vote numbered 17?" "Yes, and last time I voted Thai at 16." "Then vote Thai at 17."

1. **Prepare.** The proposer picks a round above anything it has seen, ballot b = round × 16 + id, and sends Prepare(b) to all acceptors.
2. **Promise.** An acceptor with `b > promised` sets `promised = b` (on disk) and replies Promise(b, accB, accV); otherwise it refuses with its promise.
3. **Adopt.** With promises from a majority, the proposer picks the value of the **highest accB** among them; if none has accepted anything, it uses its own value.
4. **Accept.** It sends Accept(b, v) to all acceptors. An acceptor with `b ≥ promised` sets `promised = accB = b`, `accV = v` (on disk) and tells the learner Accepted(b, v); otherwise it refuses.
5. **Learn.** The learner counts distinct acceptors per (b, v); at a majority, v is learned.
6. **Refused?** A refusal carrying a higher promise ends this ballot; the proposer later starts a new one above it (step 1). With several proposers that retry immediately, this can repeat (section 7's duel).

**Why it is safe, in two sentences** (as I know the proof): if v is chosen at ballot b, a majority accepted it; any later ballot's majority of promises overlaps that majority, and induction over ballots shows the highest acceptance it reports is (b′ ≥ b, v), so it adopts v. Every later ballot therefore proposes only v.

## 5. APIs
> **In one line:** the methods a test drives, and the hooks a mutant replaces.
>
> **Picture:** the buttons on the committee's switchboard.

- **Driving:** `init(n, values...)`, `start(proposer)`, `deliver(index)`, `deliverAll()`, `deliverIf(predicate)`, `crash(acceptor)`, `restart(acceptor)`, `verify()` (null or the first violation).
- **Hooks (the real versions):**
  - `promiseOk`: `b > promised`; `acceptOk`: `b >= promised`; `onAccept`: raise the promise and record the acceptance;
  - `ballotOf`: `round × 16 + id`; `quorum`: `n / 2 + 1`; `pick`: the highest reported acceptance, else our own value;
  - `keepOnRestart`: true; `heardFrom`: a set of acceptors per (ballot, value); `acceptTargets`: all acceptors.
- **In a real service** the API is usually `propose(v) → chosenValue`: a client asks to propose, and is told the value actually chosen, which may be someone else's. That return value is the whole point.

## 6. The key design decisions
> **In one line:** nine decisions; each planted bug undoes one of them, and five tempting changes turn out not to matter.
>
> **Picture:** the committee's rules, each written after a dinner went wrong.

1. **Adopt the highest reported acceptance.** Ignoring it ("the proposer ignores reported acceptances") lets a later ballot choose a second value: 5 tests, 526 of 2,000 runs. Taking the *first* one reported instead of the highest fails only 4 runs and test 9: it is wrong only when two different values were accepted at different ballots and both are reported.
2. **Persist before replying.** An acceptor that forgets its promise and acceptance on restart lets a value be chosen twice (233 runs, test 5): its earlier vote vanishes from the overlap that safety depends on.
3. **A quorum is a majority.** With `n / 2` (2 of 5, 1 of 3), two quorums need not overlap: 932 runs, 4 tests.
4. **Accept at a ballot equal to the promise.** `>` instead of `>=` refuses the very ballot the acceptor promised, so nothing is ever chosen: 11 tests and all 2,000 runs, a pure liveness bug.
5. **Accept must respect the promise.** Accepting regardless lets an old ballot's Accept land after a newer proposer read the acceptor's state, and the newer one picks a different value: 127 runs, 3 tests.
6. **The learner counts distinct acceptors** (a set, not a list): duplicated Accepted messages otherwise reach a fake majority (88 runs, test 8).
7. **The learner counts at one ballot,** keyed by (ballot, value): counting a value's acceptances across ballots can announce a value no majority accepted at any single ballot (78 runs, test 10). In this protocol that value is usually chosen soon after, but "learned before chosen" is still wrong: a client would act on it, and with the right failures it never becomes chosen.
8. **Unique ballots, or strict promises.** Equal ballots for two proposers are dangerous only together with promising on an equal ballot: two proposers then both get a majority of promises at the same ballot and send different values (115 runs, 5 tests).
9. **Abandon a ballot only when outvoted.** A refusal that reports a higher promise means "you lost"; a refusal at your own ballot (a Prepare overtaken by your own Accept) does not. Section "Things I changed" tells how I found this.

**The five harmless-looking variants** (0 of 2,000 runs each):
- **Promise on an equal ballot too (`>=`):** ballots are unique, so only a duplicate of the same Prepare is equal, and promising it again changes nothing.
- **Ties in `pick()` go to the last promise:** two promises with the same accB carry the same value (one ballot proposes one value), so the tie is not a real choice.
- **Ballots without the proposer id:** two proposers can share a ballot, but with strict promises each acceptor promises a given ballot only once, so only one of them can gather a majority. It fails 5 tests, all liveness: the loser is refused where the tests expect it to win or take part. Unsafe only in combination (decision 8).
- **An Accept doesn't raise the promise:** safe in my runs, and I think in general, since the acceptance itself is reported to later Prepares; but I have not proved it and Lamport's description raises the promise, so I keep it.
- **Send Accept only to the acceptors that promised:** allowed, and common; it just gives fewer chances to reach a majority when some promises were lost.

## 7. The full program
> **In one line:** roles, the network, the oracle, tests, mutants, the model check, variants and the duel, in one file.
>
> **Picture:** the committee, run through 2,000 chaotic evenings with an auditor listening to every call.

```java
import java.util.*;
import java.util.function.*;

public class PaxosLab {                                                         // single-decree Paxos: proposers, acceptors, one learner; 12 tests, mutants, a 2,000-seed model check
    record Msg(int type, int from, int to, long b, long ab, String v) {}        // ab: an accepted ballot (PROMISE) or the acceptor's promise (NACK)
    static final int PREPARE = 0, PROMISE = 1, NACK = 2, ACCEPT = 3, ACCEPTED = 4, LEARNER = -1;
    static final String[] TYPE = { "PREPARE", "PROMISE", "NACK", "ACCEPT", "ACCEPTED" };
    static final class Acceptor { long promised = -1, accB = -1; String accV; boolean up = true; }   // promised, accB, accV live on disk
    static final class Proposer {
        final int id; final String value; long round, ballot = -1, maxSeen = -1; int phase;   // phase 0 idle, 1 collecting promises, 2 accepts sent
        final TreeMap<Integer, Msg> promises = new TreeMap<>(); String proposed;
        Proposer(int id, String v) { this.id = id; value = v; }
    }
    static class Sim {
        // ---- hooks the mutants and variants override ----
        boolean promiseOk(Acceptor a, long b) { return b > a.promised; }
        boolean acceptOk(Acceptor a, long b) { return b >= a.promised; }
        void onAccept(Acceptor a, long b, String v) { a.promised = b; a.accB = b; a.accV = v; }
        long ballotOf(Proposer p) { return p.round * 16 + p.id; }               // unique: the proposer id is in the low bits
        int quorum() { return n / 2 + 1; }
        String pick(Proposer p) {                                               // the value of the highest-ballot acceptance reported, else our own
            Msg best = null; for (Msg m : p.promises.values()) if (m.v() != null && (best == null || m.ab() > best.ab())) best = m;
            return best == null ? p.value : best.v();
        }
        boolean keepOnRestart() { return true; }
        Collection<Integer> heardFrom(String key) { return heard.computeIfAbsent(key, k -> new TreeSet<>()); }   // distinct acceptors per (ballot, value)
        Collection<Integer> acceptTargets(Proposer p) { List<Integer> all = new ArrayList<>(); for (int i = 0; i < n; i++) all.add(i); return all; }

        int n; Acceptor[] acc; Proposer[] prop; final List<Msg> net = new ArrayList<>();
        final Map<String, Set<Integer>> truth = new HashMap<>(); final Set<String> chosen = new TreeSet<>(), learned = new TreeSet<>();
        final Map<String, Collection<Integer>> heard = new HashMap<>(); final Set<String> proposedValues = new HashSet<>();
        String bad; long sent, dropped, duplicated, nacks, restarts, rounds;
        Sim init(int n, String... values) {
            this.n = n; acc = new Acceptor[n]; for (int i = 0; i < n; i++) acc[i] = new Acceptor();
            prop = new Proposer[values.length]; for (int i = 0; i < values.length; i++) { prop[i] = new Proposer(i, values[i]); proposedValues.add(values[i]); }
            return this;
        }
        void send(Msg m) { net.add(m); sent++; }
        void start(int pi) {                                                    // phase 1: a ballot above anything this proposer has seen
            Proposer p = prop[pi]; p.round = Math.max(p.round + 1, p.maxSeen / 16 + 1); p.ballot = ballotOf(p); p.phase = 1; p.promises.clear(); rounds++;
            for (int i = 0; i < n; i++) send(new Msg(PREPARE, pi, i, p.ballot, -1, null));
        }
        void deliver(int idx) {
            Msg m = net.remove(idx);
            switch (m.type()) {
                case PREPARE, ACCEPT -> {
                    Acceptor a = acc[m.to()]; if (!a.up) return;                // a crashed acceptor loses the message
                    if (m.type() == PREPARE) {
                        if (promiseOk(a, m.b())) { a.promised = m.b(); send(new Msg(PROMISE, m.to(), m.from(), m.b(), a.accB, a.accV)); }
                        else { send(new Msg(NACK, m.to(), m.from(), m.b(), a.promised, null)); nacks++; }
                    } else if (acceptOk(a, m.b())) {
                        onAccept(a, m.b(), m.v()); String key = m.b() + "|" + m.v();
                        Set<Integer> t = truth.computeIfAbsent(key, k -> new TreeSet<>()); t.add(m.to());
                        if (t.size() >= n / 2 + 1 && chosen.add(m.v()) && chosen.size() > 1 && bad == null) bad = "two values chosen: " + chosen;
                        send(new Msg(ACCEPTED, m.to(), LEARNER, m.b(), -1, m.v()));
                    } else { send(new Msg(NACK, m.to(), m.from(), m.b(), a.promised, null)); nacks++; }
                }
                case PROMISE -> {
                    Proposer p = prop[m.to()]; if (p.phase != 1 || m.b() != p.ballot) return;   // a stale reply
                    p.promises.put(m.from(), m);
                    if (p.promises.size() >= quorum()) {
                        String v = pick(p); p.phase = 2; p.proposed = v;
                        if (!proposedValues.contains(v) && bad == null) bad = "proposed a value nobody asked for: " + v;
                        for (int i : acceptTargets(p)) send(new Msg(ACCEPT, m.to(), i, p.ballot, -1, v));
                    }
                }
                case NACK -> { Proposer p = prop[m.to()]; p.maxSeen = Math.max(p.maxSeen, m.ab()); if (m.b() == p.ballot && m.ab() > p.ballot) p.phase = 0; }   // give up only if someone promised higher
                default -> {
                    String key = m.b() + "|" + m.v(); Collection<Integer> h = heardFrom(key); h.add(m.from());
                    if (h.size() >= quorum() && learned.add(m.v()) && bad == null && !chosen.contains(m.v())) bad = "learned " + m.v() + ", which no majority accepted";
                    if (learned.size() > 1 && bad == null) bad = "learned two values: " + learned;
                }
            }
        }
        void deliverAll() { while (!net.isEmpty()) deliver(0); }
        void deliverIf(Predicate<Msg> f) { for (int i = 0; i < net.size(); ) if (f.test(net.get(i))) deliver(i); else i++; }
        void crash(int i) { acc[i].up = false; }
        void restart(int i) { Acceptor a = acc[i]; if (a.up) return; a.up = true; restarts++; if (!keepOnRestart()) { a.promised = -1; a.accB = -1; a.accV = null; } }
        String verify() {                                                       // safety, then agreement between the learner and the acceptors' history
            if (bad != null) return bad;
            if (chosen.size() > 1) return "two values chosen: " + chosen;
            for (String v : learned) if (!chosen.contains(v)) return "learned " + v + ", which no majority accepted";
            return null;
        }
    }
    static final Map<String, Supplier<Sim>> MUTANTS = new LinkedHashMap<>(), HARMLESS = new LinkedHashMap<>();
    static final Supplier<Sim> REAL = Sim::new;
    static {
        MUTANTS.put("the proposer ignores reported acceptances", () -> new Sim() { String pick(Proposer p) { return p.value; } });
        MUTANTS.put("adopt the first reported value, not the highest", () -> new Sim() { String pick(Proposer p) { for (Msg m : p.promises.values()) if (m.v() != null) return m.v(); return p.value; } });
        MUTANTS.put("an acceptor forgets its state on restart", () -> new Sim() { boolean keepOnRestart() { return false; } });
        MUTANTS.put("a quorum is n / 2, not a majority", () -> new Sim() { int quorum() { return Math.max(1, n / 2); } });
        MUTANTS.put("accept only above the promise (> not >=)", () -> new Sim() { boolean acceptOk(Acceptor a, long b) { return b > a.promised; } });
        MUTANTS.put("accept ignores the promise entirely", () -> new Sim() { boolean acceptOk(Acceptor a, long b) { return true; } });
        MUTANTS.put("the learner counts messages, not acceptors", () -> new Sim() { Collection<Integer> heardFrom(String key) { return heard.computeIfAbsent(key, k -> new ArrayList<>()); } });
        MUTANTS.put("the learner counts by value across ballots", () -> new Sim() { Collection<Integer> heardFrom(String key) { return heard.computeIfAbsent(key.substring(key.indexOf('|')), k -> new TreeSet<>()); } });
        MUTANTS.put("equal ballots for two proposers, promised on >=", () -> new Sim() { long ballotOf(Proposer p) { return p.round * 16; } boolean promiseOk(Acceptor a, long b) { return b >= a.promised; } });
        HARMLESS.put("promise on an equal ballot too (>=)", () -> new Sim() { boolean promiseOk(Acceptor a, long b) { return b >= a.promised; } });
        HARMLESS.put("ties in pick() go to the last promise", () -> new Sim() { String pick(Proposer p) { Msg best = null; for (Msg m : p.promises.values()) if (m.v() != null && (best == null || m.ab() >= best.ab())) best = m; return best == null ? p.value : best.v(); } });
        HARMLESS.put("ballots without the proposer id", () -> new Sim() { long ballotOf(Proposer p) { return p.round * 16; } });
        HARMLESS.put("an Accept doesn't raise the promise", () -> new Sim() { void onAccept(Acceptor a, long b, String v) { a.accB = b; a.accV = v; } });
        HARMLESS.put("Accept only to the acceptors that promised", () -> new Sim() { Collection<Integer> acceptTargets(Proposer p) { return new ArrayList<>(p.promises.keySet()); } });
    }
    static String randomRun(Supplier<Sim> f, long seed, long[] st) {
        Random r = new Random(seed * 0x9E3779B97F4A7C15L); int n = r.nextBoolean() ? 3 : 5, np = 2 + r.nextInt(2), steps = 40 + r.nextInt(260);
        String[] vals = new String[np]; for (int i = 0; i < np; i++) vals[i] = "v" + i;
        Sim s = f.get().init(n, vals);
        for (int i = 0; i < steps && s.bad == null; i++) {
            double op = r.nextDouble();
            if (op < 0.10) s.start(r.nextInt(np));
            else if (op < 0.75) { if (!s.net.isEmpty()) s.deliver(r.nextInt(s.net.size())); }
            else if (op < 0.83) { if (!s.net.isEmpty()) { s.net.remove(r.nextInt(s.net.size())); s.dropped++; } }
            else if (op < 0.90) { if (!s.net.isEmpty()) { s.net.add(s.net.get(r.nextInt(s.net.size()))); s.duplicated++; } }
            else if (op < 0.95) s.crash(r.nextInt(n));
            else s.restart(r.nextInt(n));
        }
        if (s.bad == null) {                                                    // calm: everyone up, the network drains, one proposer retries
            for (int i = 0; i < n; i++) s.restart(i); s.deliverAll();
            for (int t = 0; t < 3 && s.learned.isEmpty() && s.bad == null; t++) { s.start(0); s.deliverAll(); }
            if (s.bad == null && s.learned.isEmpty()) s.bad = "nothing learned after a calm retry";
        }
        String bad = s.verify();
        if (st != null) { st[0] += s.sent; st[1] += s.dropped; st[2] += s.duplicated; st[3] += s.nacks; st[4] += s.restarts; st[5] += s.rounds; st[6] += s.truth.size(); st[7] += n == 5 ? 1 : 0; }
        return bad;
    }
    static int passed, failed; static boolean quiet;
    static void expect(String name, boolean ok, String got) { if (ok) passed++; else failed++; if (!quiet) System.out.println("  " + (ok ? "PASS " : "FAIL ") + name + (ok ? "" : "  got: " + got)); }
    static Predicate<Msg> is(int type, int from, int to) { return m -> m.type() == type && (from < 0 || m.from() == from) && (to < -1 || m.to() == to); }
    static final int ANY = -2;
    static void suite(Supplier<Sim> f) {
        { Sim s = f.get().init(3, "x", "y"); s.start(0); s.deliverAll();
          expect("1. one proposer, no failures: x is chosen and learned", s.learned.equals(Set.of("x")) && s.verify() == null, s.learned + " " + s.verify()); }
        { Sim s = f.get().init(3, "x", "y"); s.start(0); s.deliverAll(); s.start(1); s.deliverAll();
          expect("2. a later proposer adopts the chosen value", s.prop[1].proposed != null && s.prop[1].proposed.equals("x") && s.verify() == null, s.prop[1].proposed + " " + s.verify()); }
        { Sim s = f.get().init(3, "x", "y"); s.start(0); s.deliverIf(is(PREPARE, 0, ANY)); s.deliverIf(is(PROMISE, ANY, 0));   // x's Accepts are in flight
          s.start(1); s.deliverIf(is(PREPARE, 1, ANY)); s.deliverIf(is(ACCEPT, 0, ANY)); s.deliverAll();
          expect("3. dueling proposers: Accepts below a newer promise are refused", s.chosen.equals(Set.of("y")) && s.verify() == null, s.chosen + " " + s.verify()); }
        { Sim s = f.get().init(3, "x", "y"); s.start(1); s.deliverAll(); s.start(0); s.deliverAll(); long first = s.prop[0].ballot; s.start(0); s.deliverAll();
          expect("4. a stale proposer is refused, retries higher and adopts", first < s.prop[1].ballot && s.prop[0].ballot > s.prop[1].ballot && "y".equals(s.prop[0].proposed) && s.verify() == null, first + " " + s.prop[0].ballot + " " + s.prop[0].proposed); }
        { Sim s = f.get().init(3, "x", "y"); s.crash(2); s.start(0); s.deliverAll(); s.crash(0); s.restart(0); s.restart(2); s.crash(1); s.start(1); s.deliverAll();
          expect("5. an acceptor keeps its promise and acceptance across a restart", "x".equals(s.prop[1].proposed) && s.verify() == null, s.prop[1].proposed + " " + s.verify()); }
        { Sim s = f.get().init(5, "x", "y"); s.crash(3); s.crash(4); s.start(0); s.deliverAll();
          expect("6. five acceptors, two down: still chosen", s.learned.equals(Set.of("x")) && s.verify() == null, s.learned + " " + s.verify()); }
        { Sim s = f.get().init(5, "x", "y"); s.crash(2); s.crash(3); s.crash(4); s.start(0); s.deliverAll();
          expect("7. five acceptors, three down: nothing is chosen or learned", s.learned.isEmpty() && s.chosen.isEmpty(), s.learned + " " + s.chosen); }
        { Sim s = f.get().init(3, "x", "y"); s.start(0); s.deliverIf(is(PREPARE, 0, ANY)); s.deliverIf(is(PROMISE, ANY, 0)); s.deliverIf(is(ACCEPT, 0, 0));
          Msg m = s.net.stream().filter(is(ACCEPTED, 0, LEARNER)).findFirst().orElse(null); if (m != null) { s.net.add(m); s.net.add(m); } s.deliverIf(is(ACCEPTED, ANY, LEARNER)); boolean early = !s.learned.isEmpty(); s.deliverAll();
          expect("8. duplicate Accepted messages from one acceptor don't count twice", !early && s.learned.equals(Set.of("x")) && s.verify() == null, early + " " + s.learned + " " + s.verify()); }
        { Sim s = f.get().init(3, "x", "y", "z"); s.start(0); s.deliverIf(is(PREPARE, 0, ANY)); s.deliverIf(is(PROMISE, ANY, 0)); s.deliverIf(is(ACCEPT, 0, 0));
          s.start(1); s.deliverIf(is(PREPARE, 1, 1)); s.deliverIf(is(PREPARE, 1, 2)); s.deliverIf(is(PROMISE, ANY, 1)); s.deliverIf(is(ACCEPT, 1, 1));
          s.start(2); s.deliverIf(is(PREPARE, 2, 0)); s.deliverIf(is(PREPARE, 2, 1)); s.deliverIf(is(PROMISE, ANY, 2)); String v = s.prop[2].proposed; s.deliverAll();
          expect("9. adopt the value of the highest reported ballot (y at 17 over x at 16)", "y".equals(v) && s.chosen.equals(Set.of("y")) && s.verify() == null, v + " " + s.chosen + " " + s.verify()); }
        { Sim s = f.get().init(3, "x", "y"); s.start(0); s.deliverIf(is(PREPARE, 0, ANY)); s.deliverIf(is(PROMISE, ANY, 0)); s.deliverIf(is(ACCEPT, 0, 0));
          s.start(1); s.deliverIf(is(PREPARE, 1, 0)); s.deliverIf(is(PREPARE, 1, 1)); s.deliverIf(is(PROMISE, ANY, 1)); s.deliverIf(is(ACCEPT, 1, 1));
          s.deliverIf(is(ACCEPTED, ANY, LEARNER)); boolean early = !s.learned.isEmpty(); s.deliverAll();
          expect("10. the learner needs a majority at one ballot, not across ballots", !early && s.learned.equals(Set.of("x")) && s.verify() == null, early + " " + s.learned + " " + s.verify()); }
        { Sim s = f.get().init(3, "x", "y"); s.start(0); s.start(1); s.deliverIf(is(PREPARE, ANY, ANY)); s.deliverIf(is(PROMISE, ANY, ANY)); s.deliverAll();
          expect("11. two proposers start at once: exactly one value is chosen", s.chosen.size() == 1 && s.verify() == null, s.chosen + " " + s.verify()); }
        { String bad = randomRun(f, 73_073, null);
          expect("12. a busy run with drops, duplicates and crashes, fixed seed", bad == null, String.valueOf(bad)); }
    }
    static int failsOf(Supplier<Sim> f) { int ps = passed, fl = failed; passed = failed = 0; suite(f); int fails = failed; passed = ps; failed = fl; return fails; }
    static long[] duel(int k, boolean backoff, long seed) {                    // k proposers retry whenever refused; messages delivered in random order
        Random r = new Random(seed * 0x9E3779B97F4A7C15L); String[] v = new String[k]; for (int i = 0; i < k; i++) v[i] = "v" + i;
        Sim s = new Sim().init(5, v); for (int i = 0; i < k; i++) s.start(i); int[] wait = new int[k]; long steps = 0;
        while (s.learned.isEmpty() && steps < 20_000) {
            if (!s.net.isEmpty()) s.deliver(r.nextInt(s.net.size())); steps++;
            for (int i = 0; i < k; i++) if (s.prop[i].phase == 0) {
                if (!backoff) s.start(i); else if (wait[i] == 0) wait[i] = 1 + r.nextInt(60); else if (--wait[i] == 0) s.start(i);
            }
            if (s.net.isEmpty() && s.learned.isEmpty()) for (int i = 0; i < k; i++) if (s.prop[i].phase != 0) s.prop[i].phase = 0;   // all replies lost in a stalemate: treat as a timeout
        }
        return new long[] { s.learned.isEmpty() ? 1 : 0, s.rounds, steps };
    }
    public static void main(String[] a) {
        System.out.println("real design, 12 tests:"); suite(REAL); System.out.println("  " + passed + " passed, " + failed + " failed");
        System.out.println("mutants (each must fail at least one test):"); quiet = true; int killed = 0; StringBuilder alone = new StringBuilder();
        for (var mu : MUTANTS.entrySet()) {
            int fails = failsOf(mu.getValue()); if (fails > 0) killed++;
            System.out.printf("  %-48s %s%n", mu.getKey(), fails > 0 ? "killed by " + fails + " test" + (fails > 1 ? "s" : "") : "SURVIVED");
            int bad = 0; String first = null; for (long sd = 1; sd <= 2_000; sd++) { String v = randomRun(mu.getValue(), sd, null); if (v != null) { bad++; if (first == null) first = "seed " + sd + ": " + v; } }
            alone.append(String.format("  %-48s fails %,5d of 2,000; first: %s%n", mu.getKey(), bad, first == null ? "-" : first));
        }
        System.out.println("  " + killed + "/" + MUTANTS.size() + " mutants killed");
        System.out.println("random runs (3 or 5 acceptors, 2-3 proposers, 40-300 steps: new ballots, deliveries in random order, drops, duplicates, crashes, restarts; then a calm retry):"); System.out.print(alone);
        long[] st = new long[8]; int realBad = 0; for (long sd = 1; sd <= 2_000; sd++) { String v = randomRun(REAL, sd, st); if (v != null) { realBad++; System.out.println("  seed " + sd + ": " + v); } }
        System.out.printf("  %-48s fails %d of 2,000%n", "real design", realBad);
        System.out.printf("  what the 2,000 runs exercised (%,d with 5 acceptors): %,d messages sent, %,d dropped, %,d duplicated, %,d refusals, %,d restarts, %,d ballots, %,d distinct (ballot, value) acceptances%n", st[7], st[0], st[1], st[2], st[3], st[4], st[5], st[6]);
        System.out.println("variants that look like bugs but never broke safety or liveness in the 2,000 runs (not counted as mutants; tests they fail are shown):");
        for (var mu : HARMLESS.entrySet()) { int fails = failsOf(mu.getValue()); int bad = 0; for (long sd = 1; sd <= 2_000; sd++) if (randomRun(mu.getValue(), sd, null) != null) bad++;
            System.out.printf("  %-48s %d failing tests, fails %d of 2,000%n", mu.getKey(), fails, bad); }
        System.out.println("dueling proposers on 5 acceptors, refused proposers retry, 200 seeds each, up to 20,000 deliveries:");
        for (int k : new int[] { 1, 2, 3 }) for (boolean bo : new boolean[] { false, true }) {
            long stuck = 0, rounds = 0, steps = 0; for (long sd = 1; sd <= 200; sd++) { long[] x = duel(k, bo, sd); stuck += x[0]; rounds += x[1]; steps += x[2]; }
            System.out.printf("  %d proposer%s, %-22s | no decision in %3d of 200 | %6.1f ballots and %,8.1f deliveries per run on average%n", k, k > 1 ? "s" : " ", bo ? "random backoff 1-60" : "retry at once", stuck, rounds / 200.0, steps / 200.0);
        }
    }
}
```

Real output (JDK 21):

```text
real design, 12 tests:
  PASS 1. one proposer, no failures: x is chosen and learned
  PASS 2. a later proposer adopts the chosen value
  PASS 3. dueling proposers: Accepts below a newer promise are refused
  PASS 4. a stale proposer is refused, retries higher and adopts
  PASS 5. an acceptor keeps its promise and acceptance across a restart
  PASS 6. five acceptors, two down: still chosen
  PASS 7. five acceptors, three down: nothing is chosen or learned
  PASS 8. duplicate Accepted messages from one acceptor don't count twice
  PASS 9. adopt the value of the highest reported ballot (y at 17 over x at 16)
  PASS 10. the learner needs a majority at one ballot, not across ballots
  PASS 11. two proposers start at once: exactly one value is chosen
  PASS 12. a busy run with drops, duplicates and crashes, fixed seed
  12 passed, 0 failed
mutants (each must fail at least one test):
  the proposer ignores reported acceptances        killed by 5 tests
  adopt the first reported value, not the highest  killed by 1 test
  an acceptor forgets its state on restart         killed by 1 test
  a quorum is n / 2, not a majority                killed by 4 tests
  accept only above the promise (> not >=)         killed by 11 tests
  accept ignores the promise entirely              killed by 3 tests
  the learner counts messages, not acceptors       killed by 1 test
  the learner counts by value across ballots       killed by 1 test
  equal ballots for two proposers, promised on >=  killed by 5 tests
  9/9 mutants killed
random runs (3 or 5 acceptors, 2-3 proposers, 40-300 steps: new ballots, deliveries in random order, drops, duplicates, crashes, restarts; then a calm retry):
  the proposer ignores reported acceptances        fails   526 of 2,000; first: seed 1: two values chosen: [v0, v1]
  adopt the first reported value, not the highest  fails     4 of 2,000; first: seed 171: two values chosen: [v0, v1]
  an acceptor forgets its state on restart         fails   233 of 2,000; first: seed 4: two values chosen: [v0, v1]
  a quorum is n / 2, not a majority                fails   932 of 2,000; first: seed 4: learned v1, which no majority accepted
  accept only above the promise (> not >=)         fails 2,000 of 2,000; first: seed 1: nothing learned after a calm retry
  accept ignores the promise entirely              fails   127 of 2,000; first: seed 32: two values chosen: [v0, v1]
  the learner counts messages, not acceptors       fails    88 of 2,000; first: seed 9: learned v0, which no majority accepted
  the learner counts by value across ballots       fails    78 of 2,000; first: seed 8: learned v0, which no majority accepted
  equal ballots for two proposers, promised on >=  fails   115 of 2,000; first: seed 42: two values chosen: [v0, v1]
  real design                                      fails 0 of 2,000
  what the 2,000 runs exercised (1,028 with 5 acceptors): 264,875 messages sent, 22,279 dropped, 19,656 duplicated, 42,765 refusals, 10,416 restarts, 34,380 ballots, 4,527 distinct (ballot, value) acceptances
variants that look like bugs but never broke safety or liveness in the 2,000 runs (not counted as mutants; tests they fail are shown):
  promise on an equal ballot too (>=)              0 failing tests, fails 0 of 2,000
  ties in pick() go to the last promise            0 failing tests, fails 0 of 2,000
  ballots without the proposer id                  5 failing tests, fails 0 of 2,000
  an Accept doesn't raise the promise              0 failing tests, fails 0 of 2,000
  Accept only to the acceptors that promised       0 failing tests, fails 0 of 2,000
dueling proposers on 5 acceptors, refused proposers retry, 200 seeds each, up to 20,000 deliveries:
  1 proposer , retry at once          | no decision in   0 of 200 |    1.0 ballots and     16.5 deliveries per run on average
  1 proposer , random backoff 1-60    | no decision in   0 of 200 |    1.0 ballots and     16.5 deliveries per run on average
  2 proposers, retry at once          | no decision in   0 of 200 |    4.8 ballots and     61.1 deliveries per run on average
  2 proposers, random backoff 1-60    | no decision in   0 of 200 |    2.3 ballots and     29.4 deliveries per run on average
  3 proposers, retry at once          | no decision in   0 of 200 |   14.2 ballots and    174.7 deliveries per run on average
  3 proposers, random backoff 1-60    | no decision in   0 of 200 |    3.9 ballots and     44.2 deliveries per run on average
```

What it shows:
- **Every mutant is caught by a test and by the random runs,** but the counts range from 4 to 2,000 of 2,000. "Adopt the first reported value" needs two different values accepted at two ballots and both reported in one quorum: 4 runs, so test 9 sets that up directly.
- **The workload is harsh on purpose:** 264,875 messages, of which 22,279 were dropped and 19,656 duplicated, with 10,416 acceptor restarts and 34,380 ballots over 2,000 runs. 42,765 messages were refusals.
- **Duelling:** with one proposer, a decision took 1.0 ballots. With 2 or 3 proposers that retry immediately when refused, 4.8 and 14.2 ballots on average (61 and 175 deliveries). With a random wait of 1 to 60 steps before retrying, 2.3 and 3.9 ballots. Every one of the 1,200 runs eventually decided, but nothing in Paxos promises that; random backoff and a single leader are how real systems make it likely.

## 8. How the built-in pieces work inside
> **In one line:** a list for the network, maps and sets for votes, and records for messages.
>
> **Picture:** the phone line, the tally sheets and the auditor's notes.

- **`ArrayList<Msg>` as the network:** `remove(i)` at a random index is how any message overtakes any other; appending a copy is a duplicate; `remove` without delivering is a drop. `deliverIf` walks the list and skips what doesn't match, so a test can deliver "all Prepares from proposer 1" and keep the rest in flight.
- **`TreeMap<Integer, Msg>` for promises:** one per acceptor (a duplicate Promise overwrites), iterated in acceptor order, so `pick()` is deterministic.
- **`TreeSet<Integer>` per (ballot, value) for the learner:** distinct acceptors; the "counts messages" mutant swaps it for an `ArrayList`.
- **`String` keys `ballot|value`:** simple and readable; a record key would be the typed alternative.
- **`record Msg`:** immutable, so a duplicate is the same object delivered twice, which is exactly what a network duplicate is.
- **`Supplier<Sim>` and anonymous subclasses:** each mutant overrides one hook.

## 9. Dry run of three tests
> **In one line:** trace the tests behind the three subtlest rules.
>
> **Picture:** three evenings, call by call.

**Test 11: two proposers start at once.**
1. Proposer 0 gets ballot 16, proposer 1 gets ballot 17. All six Prepares are delivered, 0's first: each acceptor promises 16, then 17.
2. Both proposers then collect 3 promises each (the promises for 16 were sent before the acceptors moved on), so both send Accepts: x at 16, y at 17.
3. Every acceptor has promised 17, so the three Accepts at 16 are refused (3 refusals, each reporting 17) and proposer 0 goes idle; the Accepts at 17 succeed. Chosen: y, learned: y, 24 messages in all.
- So a promise collected earlier does not let an old ballot win: the Accept check against the *current* promise is what makes the late Accept harmless.

**Test 9: adopt the highest reported ballot.**
1. Proposer 0 (ballot 16) gets promises and acceptor 0 accepts x at 16; its other Accepts stay in flight.
2. Proposer 1 (ballot 17) gets promises from acceptors 1 and 2, neither of which accepted anything, so it proposes its own y; acceptor 1 accepts y at 17.
3. Proposer 2 (ballot 18) hears from acceptors 0 and 1: (16, x) and (17, y). It must pick **y**, the higher one, and does. y is chosen.
- Why the highest: ballot 17 could have been chosen (its majority might have formed), and 17 itself was proposed only after a majority promised, so anything chosen below 17 would already have been adopted by 17. The highest acceptance is the only safe value.

**Test 10: count at one ballot.**
1. Acceptor 0 accepts x at 16. Proposer 1 (ballot 17) hears from acceptors 0 and 1, adopts x, and acceptor 1 accepts x at 17.
2. The learner now has Accepted(16, x) from acceptor 0 and Accepted(17, x) from acceptor 1: two "x" votes, a majority of 3 by value, but at two different ballots. At that moment the oracle shows no ballot with a majority, so learning x would be learning something not yet chosen.
3. The real learner waits; after the rest is delivered, x reaches a majority at both 16 and 17 and is learned.

## 10. Concurrency and time: the cost of a decision, timed
> **In one line:** in one process a decision costs about a microsecond and 4n messages; on a network it costs two round trips, and a duel multiplies both.
>
> **Picture:** how long the committee takes on the phone, alone and with a rival caller.

```java
public class PaxosTimed {                                                       // in-process cost of one Paxos decision: a lone proposer, and two that start together
    public static void main(String[] a) {
        StringBuilder out = new StringBuilder();
        for (int round = 0; round < 2; round++) {
            out.setLength(0);
            for (int n : new int[] { 3, 5, 7 }) {
                int ops = 100_000; long msgs = 0, ballots = 0; boolean ok = true;
                long t0 = System.nanoTime();
                for (int i = 0; i < ops; i++) { PaxosLab.Sim s = new PaxosLab.Sim().init(n, "x"); s.start(0); s.deliverAll(); msgs += s.sent; ok &= s.learned.size() == 1 && s.verify() == null; }
                double solo = (System.nanoTime() - t0) / (double) ops; long soloMsgs = msgs; msgs = 0;
                t0 = System.nanoTime();
                for (int i = 0; i < ops; i++) {                                 // both start, messages delivered oldest first; a refused proposer starts again
                    PaxosLab.Sim s = new PaxosLab.Sim().init(n, "x", "y"); s.start(0); s.start(1);
                    while (s.learned.isEmpty()) { if (s.net.isEmpty()) { s.start(0); continue; } s.deliver(0); for (int p = 0; p < 2; p++) if (s.prop[p].phase == 0) s.start(p); }
                    s.deliverAll(); msgs += s.sent; ballots += s.rounds; ok &= s.learned.size() == 1 && s.verify() == null;
                }
                double duel = (System.nanoTime() - t0) / (double) ops;
                out.append(String.format("%d acceptors: lone proposer %6.0f ns per decision (%d messages); two proposers %6.0f ns (%.1f messages, %.2f ballots); every decision checked: %s%n",
                    n, solo, soloMsgs / ops, duel, msgs / (double) ops, ballots / (double) ops, ok ? "safe" : "VIOLATION"));
            }
        }
        System.out.print(out);
    }
}
```

Real output (JDK 21):

```text
3 acceptors: lone proposer    659 ns per decision (12 messages); two proposers   1524 ns (36.0 messages, 3.00 ballots); every decision checked: safe
5 acceptors: lone proposer   1032 ns per decision (20 messages); two proposers   2465 ns (60.0 messages, 3.00 ballots); every decision checked: safe
7 acceptors: lone proposer   1374 ns per decision (28 messages); two proposers   3416 ns (84.0 messages, 3.00 ballots); every decision checked: safe
```

- **The setup:** 100,000 decisions each, a lone proposer at 3, 5 and 7 acceptors, then two proposers starting together with messages delivered oldest first and a refused proposer starting again. Over 7 runs (the 6 below and the pasted one):
  - **A lone proposer:** 659–782, 973–1101 and 1319–1780 ns per decision at 3, 5 and 7 acceptors, with exactly 4n messages (12, 20, 28): n Prepares, n Promises, n Accepts and n Accepteds.
  - **Two proposers:** 1524–2080, 2373–3936 and 3416–3894 ns, with 3 ballots and 12n messages (36, 60, 84) every time: in this fixed delivery order proposer 1's ballot 17 pre-empts proposer 0's 16 and y is chosen at 17; proposer 0, refused, retries at 32 before the learner has heard, adopts y, and so the third ballot only confirms y (I traced this once outside the program).
  - The duel cost more than the lone proposer in every run and at every size.
- **What this can't show:** on a network, a decision is two round trips (Prepare/Promise, Accept/Accepted) plus a disk write at each acceptor before each reply, so milliseconds, not microseconds. The in-process numbers mostly measure object allocation.
- **Concurrency inside an acceptor:** a real acceptor handles Prepares and Accepts from many proposers at once. The check and the update (`b > promised` then `promised = b`) must be one atomic step under a lock, followed by the disk write, and only then the reply.
- **Multi-Paxos** (section 11) removes Phase 1 from the common case: a stable leader prepares once for all future slots, and each decision is then one round trip.

## 11. Extensibility: likely follow-ups
> **In one line:** a log of decisions, a stable leader, reconfiguration, and the systems built from them.
>
> **Picture:** the committee goes from choosing one dinner to keeping the club's minutes.

- **Multi-Paxos (a replicated log):** one Paxos instance per log slot. A leader that wins Phase 1 for "all slots from k on" then only runs Phase 2 per command. This is, as I know it, the shape of Chubby and Spanner's replication; Raft is a closely related design that makes the leader and the log explicit.
- **Leader election:** use Paxos itself, or leases; the duel experiment is why a single active proposer matters.
- **Learning faster:** acceptors send Accepted to every learner (n × l messages) or to one distinguished learner that broadcasts (n + l).
- **Reconfiguration:** changing the set of acceptors is itself a decision in the log; doing it outside the log breaks quorum overlap.
- **Flexible quorums** (as I know it, Howard et al., 2016): only Phase 1 and Phase 2 quorums must intersect, not all quorums, so you can trade a larger Phase 1 for a smaller Phase 2.
- **Fast Paxos, EPaxos:** fewer round trips by letting clients send to acceptors directly, at the cost of larger quorums and conflict handling.

## 12. Common mistakes
> **In one line:** each of these is a mutant, a variant or a real-world bug.
>
> **Picture:** the ways the committee chose two restaurants.

1. **Proposing your own value when someone else's was already accepted** (mutant 1). Paxos is not "my value wins"; a proposer usually ends up proposing someone else's.
2. **Taking the first reported value, not the highest** (mutant 2; rare, so test it directly).
3. **Keeping acceptor state in memory only** (mutant 3). Write promise and acceptance to disk, and fsync, before replying.
4. **"Quorum = half"** (mutant 4). With an even n, n / 2 quorums can be disjoint.
5. **Refusing an Accept equal to the promise** (mutant 5): nothing is ever chosen.
6. **Not checking the promise on Accept** (mutant 6).
7. **A learner that counts messages or counts by value** (mutants 7 and 8).
8. **Ballots that can collide** combined with `>=` promises (mutant 9); timestamps as ballots collide too.
9. **Giving up on any refusal,** even at your own ballot (my own first version): safe, but wasteful.
10. **Retrying immediately after being pre-empted:** livelock in practice; use randomized backoff or a leader.

## 13. Every-corner checklist
> **In one line:** tick each before you say "done".
>
> **Picture:** the auditor's form.

- [ ] Ballots unique and totally ordered (round, then id).
- [ ] Promise: strictly above; record before reply.
- [ ] Accept: at or above the promise; record ballot, value and raised promise before reply.
- [ ] Promise carries the last acceptance (ballot and value).
- [ ] Proposer: majority of promises for *this* ballot; ignore stale replies.
- [ ] Value = highest reported acceptance, else own.
- [ ] Learner: distinct acceptors, per (ballot, value).
- [ ] Majority = n / 2 + 1, for both phases.
- [ ] Duplicates, reordering, loss: every handler idempotent.
- [ ] A refused proposer retries higher than the reported promise, after a random backoff.
- [ ] Restart keeps acceptor state; a proposer may forget everything but must not reuse a ballot.
- [ ] 2f + 1 acceptors for f failures; with f + 1 down, nothing is chosen.

## 14. Interview questions with answers
> **In one line:** short answers you can say aloud.
>
> **Picture:** the committee's FAQ.

1. **What does Paxos guarantee?** At most one value is chosen, and only a proposed one; and a learner learns only a chosen value. It does not guarantee that a value is ever chosen.
2. **Why two phases?** Phase 1 both locks out older ballots (the promise) and discovers anything that might already be chosen (the reported acceptances). Phase 2 then proposes a value that is safe.
3. **Why must the proposer adopt the highest accepted value?** Something may already be chosen without the proposer knowing; any majority it hears from overlaps the choosing majority, and the highest reported acceptance is the only value that could have been chosen.
4. **Why a majority?** Any two majorities share an acceptor; that shared acceptor carries information from the earlier ballot into the later one.
5. **What breaks if acceptors don't persist?** A restarted acceptor can promise and accept as if it had never voted, so the overlap carries nothing, and two values can be chosen (my mutant 3, 233 of 2,000 runs).
6. **Can Paxos livelock?** Yes: two proposers pre-empting each other forever. Here immediate retries cost 4.8 ballots for 2 proposers and 14.2 for 3; random backoff cut that to 2.3 and 3.9.
7. **Paxos and Raft?** As I know it, Raft is Multi-Paxos with a strong leader, terms instead of ballots, and a log that only flows from leader to followers, designed to be easier to implement and explain.
8. **How many failures does it tolerate?** f out of 2f + 1 acceptors; with more down, no majority forms and nothing is chosen (test 7), which is safe.
9. **Does the proposer's own crash matter?** No: another proposer runs a higher ballot and adopts whatever might be chosen.
10. **Do ballots need to be unique?** For safety here, only together with strict promises; with unique ballots you are safe even if promises use `>=` (variants and mutant 9).

## 15. Scenario-based questions
> **In one line:** symptoms and where to look.
>
> **Picture:** the committee's incident log.

1. **Two replicas report different "chosen" values after a power cut.** Check that acceptor state is fsynced before replying; a write cache that acknowledges before persisting is enough to lose a vote.
2. **The cluster makes no progress during a network partition.** Count the acceptors each side sees; without a majority on one side, waiting is the correct behaviour.
3. **CPU is high and decisions are slow, with many refusals in the logs.** Duelling proposers: add randomized backoff, or elect one leader and let others forward to it.
4. **After adding two acceptors, a decision was "lost".** Membership changed outside the protocol, so old and new majorities didn't overlap; reconfigure through the log.
5. **A client was told "chosen: x" but x isn't in the log.** The learner probably counted across ballots or counted duplicates; key its tally by (ballot, value) and acceptor.
6. **Ballots collide after restoring a node from a snapshot.** A proposer restarted with an old round and the same id; persist the highest round used, or derive ballots from something unique and increasing.

## 16. Quick revision
> **In one line:** the pocket card.
>
> **Picture:** a ballot number, a promise and a majority.

- **Practice:** [Day 73 practice problems](day-73-practice-problems.md): 6 change requests with model answers, and 6 Java problems (an acceptor, a proposer's value choice, a learner, ballot numbering, a full round over a lossy network, and duels with backoff).
- Phase 1: Prepare(b) → Promise(b, last acceptance) if b > promised.
- Phase 2: Accept(b, highest reported value or own) → Accepted if b ≥ promised.
- Chosen = majority at one ballot; learner counts distinct acceptors per (b, v).
- Persist before replying; majorities overlap; ballots unique.
- Safe always; live only with one proposer for long enough: backoff or a leader.
