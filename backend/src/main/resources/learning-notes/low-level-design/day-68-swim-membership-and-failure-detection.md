# Day 68: Design SWIM Membership: Probes, Indirect Probes, Suspicion and Incarnations (how a cluster learns who is alive without a central coordinator: each member pings one other per period in round-robin order, asks k others to ping on its behalf when an ack doesn't come, marks the silent member suspect, and declares it dead only after a timeout in which the member can refute with a higher incarnation number; updates ride on the pings as gossip, and a periodic full-state sync repairs what gossip missed; 12 tests, 13 planted bugs plus three harmless-looking variants, a model check on 2,000 random clusters with up to 30% packet loss and crashes; and, timed, the same cluster at 100 to 1,600 members, where a fixed 5-period timeout declared 2,556 live members dead at 1,600 and a timeout of ⌈4 × log10 n⌉ periods declared none)

**Goal:**
- Design the membership and failure-detection layer behind gossip-based systems (as I know them: Consul and Serf through HashiCorp's memberlist, Cassandra's gossip, many service meshes): **SWIM** (Scalable Weakly-consistent Infection-style process group Membership).
- Know what interviewers probe: why one ping per member per period keeps the load flat as the cluster grows, why **indirect probes** cut false alarms from one bad link, why **suspicion** comes before death, what **incarnation numbers** are and the exact precedence of alive, suspect and dead messages, why updates are **piggybacked** a limited number of times, why the suspicion timeout should grow with log n, and what a **full-state sync** fixes.
- Ready for: "Design a failure detector", "How does a gossip membership protocol work?", "Implement SWIM's update rules", "Why did a healthy node get declared dead?", "Why does detection take longer in a bigger cluster?", "Heartbeats to a central server or gossip?".

**Run:** `java SwimLab.java` on JDK 21 (about 15 s; most of it is the 2,000-run model checks of the 13 mutants, the real design and the three harmless variants). The timed part: `javac SwimLab.java SwimTimed.java && java SwimTimed` (about 10 s; its times change every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. The cluster is a simulation in one process: messages are method calls that are dropped with a given probability, and time moves in whole protocol periods. What I say about memberlist, Consul, Cassandra and the SWIM and Lifeguard papers is as I know them; none of them ran today.
- `SwimLab` printed the same output on 6 runs (md5 `9029bf5b`), and the pasted output is a 7th; every random choice comes from a seeded `Random`. Its 12 tests passed, all 13 planted bugs (mutants) were killed by the tests, and the real design failed 0 of 2,000 random runs.
- **The model check:** each random run picks 4 to 9 members, a packet loss of 0% to 30%, a suspicion timeout of 3 to 6 periods, and 1 or 2 members that crash at periods 5 to 40. It runs 60 periods with loss, then 100 without. It checks three things:
  - **After every period:** no member sees another's incarnation go down, and no member brings a dead entry back to life without a higher incarnation.
  - **2n − 1 periods after a crash,** every live member has the crashed one as suspect or dead (round-robin probing guarantees each member probes it within that time).
  - **At the end,** every live member sees every crashed member as dead, and every live member as alive at its current incarnation.
- `SwimTimed` runs the real design at 100, 400 and 1,600 members with 1% loss and one crash, with a fixed timeout and with a log-scaled one. Its counts (periods to detect, false deaths, messages) are the same in every run; only the milliseconds per simulated period change, and those are ranges over 7 runs (6 before the build plus the one pasted).
- **What I simplified, on purpose:** synchronous periods (every message of a period is delivered or lost within it), a fixed membership list (no joins of new members, only rejoins), no network partitions beyond random loss and the one cut link in test 7, and no Lifeguard extensions (as I know them: local health awareness and buddy suspicion). The full-state sync goes round-robin rather than to a random peer, so that it reaches every member within (n − 1) syncs.
- **Things I changed after a run:**
  - My first model check used losses of 0% to 10%. It produced only 32 false deaths in 2,000 runs, and 8 of the 13 mutants failed no run. At 0% to 30% the real design still failed none, and 5 more mutants fail runs. The 5 that still fail none change *how fast* or *how often* things happen, not what the cluster ends with, so I added a table that measures that (false deaths, time until a crash is known everywhere, messages) for them, for the real design and for the harmless variants.
  - The timed program first used a fixed 5-period timeout only, and at 1,600 members it declared 2,556 live members dead with only 1% loss. I added the log-scaled timeout that real implementations use (as I know memberlist's), which removed every false death at all three sizes.
  - `SwimTimed` first estimated the sync messages to subtract them from the probe messages; it now counts them.

---

## 1. Words you need today
> **In one line:** the vocabulary of a gossip failure detector.
>
> **Picture:** a group of hikers on a long trail with walkie-talkies, each checking on one other hiker every few minutes and passing news along.

- **Member:** a process in the group, with an id and an address.
- **Protocol period:** the fixed interval in which each member probes one other member (in memberlist about a second, as I know it).
- **Ping / ack:** the direct probe and its answer.
- **Ping-req (indirect probe):** "please ping X for me": sent to k other members when the direct ack doesn't arrive; any ack relayed back counts.
- **Suspect:** a member that missed a probe; not yet dead, so it has time to say otherwise.
- **Dead (confirm):** a suspect whose suspicion timed out without a refutation.
- **Incarnation number:** a counter that only the member itself increases, to refute a suspicion about itself: "I am alive at incarnation i + 1" beats "suspect at incarnation i".
- **Gossip / piggybacking:** membership updates ride on the pings and acks that are sent anyway (the "infection-style" dissemination); each update is sent a limited number of times (λ × log n).
- **Full-state sync (push-pull):** two members exchange their whole membership view now and then, which repairs anything gossip missed.
- **Completeness and accuracy:** every crash is eventually detected by everyone; a live member is (rarely) declared dead.

## 2. Requirements
> **In one line:** every member detects every crash within a bounded time, false alarms are rare and self-healing, and the load per member doesn't grow with the cluster.
>
> **Picture:** no hiker should be left behind unnoticed, a hiker whose radio crackled shouldn't be given up for lost, and nobody should have to call everyone every minute.

**Functional:**
- Each member keeps a view: for every other member, a state (alive, suspect, dead) and the incarnation it was learned at.
- A crash is detected and spread to every live member; a member wrongly declared dead can come back with a higher incarnation.
- Updates follow fixed precedence rules, so all members converge on the same view whatever order messages arrive in.

**Non-functional:**
- Per period, each member sends a constant number of messages (about 2 here, whatever the size).
- First detection within 2n − 1 periods per member (round-robin), and usually in the first period somewhere.
- Few false deaths under packet loss; every one undone.

## 3. Entities and responsibilities
> **In one line:** a cluster object holds every member's view, gossip queue and probe order; a factory makes the real design or a mutant.
>
> **Picture:** each hiker's notebook, radio and checking order.

| Entity | Holds | Does |
|---|---|---|
| `Cluster` | per member: `st`/`inc`/`since` (the view), `myInc`, `queue` (gossip), `order`/`pos` (probe order), `rng`; the network's loss and `linkDown`; counters | `period`, `probe`, `send`, `apply`, `accept`, `piggyback`, `timers`, `sync` |
| `Upd` | kind (alive, suspect, dead), member id, incarnation | — |
| `Gossip` | an `Upd`, how many times it has been sent, an arrival sequence | — |
| `Factory` | — | makes the real design or a mutant (a subclass that overrides one hook) |

## 4. The flow
> **In one line:** probe one member, ask others if it is silent, suspect it, and let the timer or a refutation decide.
>
> **Picture:** call the next hiker on your list; if no answer, ask two others to try; if still nothing, tell everyone "I can't reach Sam", and give Sam a few minutes to answer before saying Sam is lost.

```text
each period, for each live member m:
  t = next member in m's shuffled round-robin list (skip members m thinks are dead; reshuffle after each round)
  ping m -> t, ack t -> m                       (each message carries up to 6 gossip updates, least-sent first)
  if no ack: pick k = 2 other members h; ping-req m -> h, ping h -> t, ack t -> h, ack h -> m
  if still no ack and m sees t alive: apply suspect(t, m's incarnation of t)
then, for each live member: every suspect older than the timeout -> apply dead(t, its incarnation)
every 5 periods: each live member exchanges its full view with the next member of its list (push-pull)

apply(m, update about x at incarnation i):
  x == m and (suspect or dead) and i >= my incarnation: my incarnation = i + 1; gossip alive(m, i + 1)  (refute)
  alive:   accept if i > current incarnation                (also brings a dead member back: a rejoin)
  suspect: accept if not dead and (i > current, or i == current and currently alive); start the timer
  dead:    accept if not dead and i >= current
  an accepted update is stored and queued for gossip; each queued update is sent 3 x ceil(log2(n + 1)) times
```

## 5. APIs
> **In one line:** the cluster's surface, as the tests and the model check use it.
>
> **Picture:** what each hiker's radio can do.

```text
Cluster(int n, double loss, long seed, int timeout)
void    period()                       // one protocol period for every live member
boolean apply(int me, Upd u)           // the precedence rules; true if member me's view changed
List<Upd> piggyback(int me)            // the updates on member me's next message
void    timers(int me)                 // suspects past the timeout become dead
boolean[] up; int[][] st, inc; int[] myInc   // who is running, and every member's view
```

## 6. The key design decisions
> **In one line:** flat load, indirect probes, suspicion with incarnations, strict precedence, limited gossip, a log-scaled timeout and a full sync.
>
> **Picture:** the hikers' rules for checking, worrying and giving up.

1. **One probe per member per period.** The load per member is constant (2.13 to 2.15 probe messages a period at 100 to 1,600 members in section 10), unlike all-to-all heartbeats (n − 1 messages each) or a central monitor (n messages into one place).
2. **Round-robin over a shuffled list, not random picks.** Every member is probed once per round, so each member probes a crashed one within 2n − 1 periods. Random targets (a mutant) still detect quickly on average (6.67 periods until known everywhere, the same as the real design) but the worst case grew from 12 to 15 periods in the model check. Reshuffling each round keeps members from probing in lockstep; one fixed order is a harmless variant here (it passed everything).
3. **Indirect probes before suspicion.** One bad link (test 7: the 0–1 link drops everything) shouldn't make 1 suspect while everyone else can reach it. Without ping-req (a mutant) test 7 fails, and 4 model-check runs failed the 2n − 1 check. I traced the first (seed 59, 27% loss): with more false alarms, member 0 had wrongly declared member 3 dead before it crashed; 3's refutation (alive at incarnation 2) reached member 0 only 11 periods after the crash and brought it back, so at the check member 0 saw a crashed member as alive. It was declared dead again three periods later.
4. **Suspect first, dead later, and only the member raises its incarnation.** A suspected member that hears of it gossips alive at incarnation + 1, which beats every suspect at the old incarnation. A refutation that keeps the incarnation (a mutant) can't beat the suspicion: 1,730 runs ended with a live member seen as dead.
5. **The precedence rules are strict:**
   - alive needs a **higher** incarnation, even against a suspect (same incarnation: a mutant; a stale alive from before the crash then clears the suspicion of a crashed member: 1,047 runs);
   - suspect needs a higher incarnation, or the same one over alive (ignoring the incarnation: a mutant whose views went backwards: 1,711 runs);
   - dead needs at least the current incarnation (a stale dead accepted: 155 runs) and is final at that incarnation (revived at the same incarnation: 220 runs).
6. **A suspect dies exactly at the timeout, and a repeated suspicion doesn't restart the clock.** Dying a period early (a mutant) declared 4,021 live members dead against 577; restarting the timer on every repeated suspect (a mutant) declared fewer (91) but made a crash take up to 44 periods to be known everywhere, against 12.
7. **Gossip least-sent first, λ × log n times.** New updates (refutations especially) must go out at once: sending the most-sent first (a mutant) declared 10,337 live members dead, and sending each update only once (a mutant) 87,903.
8. **A full-state sync behind the gossip.** An update that has used up its sends is gone; a member declared dead after the gossip about it ran out never hears it, and never refutes (test 12). Without the sync (a mutant) 8 runs ended with a live member seen as dead.
9. **The suspicion timeout grows with log n.** A refutation needs O(log n) periods to reach everyone; a fixed timeout that is fine at 100 members isn't at 1,600 (section 10).

## 7. The full program
> **In one line:** the cluster, the tests, the mutants, the model check and the harmless variants, in one file.
>
> **Picture:** the hikers' rule book with every rule tried out.

```java
import java.util.*;
import java.util.function.*;

public class SwimLab {                                                          // SWIM-style membership: probes, indirect probes, suspicion with incarnations, gossip, full-state sync; 12 tests, 13 mutants, a model check
    static final int ALIVE = 0, SUSPECT = 1, DEAD = 2;
    record Upd(int kind, int id, int inc) { }
    static final class Gossip { final Upd u; final long seq; int sent; Gossip(Upd u, long seq) { this.u = u; this.seq = seq; } }
    static class Cluster {
        final int n, k = 2, timeout, limit, maxPiggy = 6, syncEvery = 5; double loss; final Random net;
        final boolean[] up; final int[] myInc, pos, syncPos; final int[][] st, inc, since, order; final List<List<Gossip>> queue = new ArrayList<>(); final Random[] rng;
        int now; long seqGen, msgs, syncs, suspicions, refutes, falseDeaths; final List<Integer> probeLog = new ArrayList<>();   // node 0's probe targets, for a test
        BiPredicate<Integer, Integer> linkDown = (a, b) -> false;              // tests cut single links
        Cluster(int n, double loss, long seed, int timeout) {
            this.n = n; this.loss = loss; this.timeout = timeout; limit = 3 * (32 - Integer.numberOfLeadingZeros(n)); net = new Random(seed);
            up = new boolean[n]; Arrays.fill(up, true); myInc = new int[n]; pos = new int[n]; syncPos = new int[n];
            st = new int[n][n]; inc = new int[n][n]; since = new int[n][n]; order = new int[n][]; rng = new Random[n];
            for (int i = 0; i < n; i++) {
                queue.add(new ArrayList<>()); rng[i] = new Random(seed * 1_000 + i); int[] o = new int[n - 1];
                for (int j = 0, x = 0; j < n; j++) if (j != i) o[x++] = j;
                order[i] = o; shuffle(o, rng[i]);
            }
        }
        // ---- hooks the mutants and variants override ----
        boolean aliveNeedsHigherInc() { return true; }
        boolean suspectChecksInc() { return true; }
        boolean refuteBumpsInc() { return true; }
        boolean deadIsFinal() { return true; }
        boolean deadChecksInc() { return true; }
        boolean indirectProbes() { return true; }
        boolean repeatSuspectRestartsTimer() { return false; }
        boolean roundRobin() { return true; }
        int retransmitLimit() { return limit; }
        boolean leastSentFirst() { return true; }
        int deadAfter() { return timeout; }
        boolean refutesDead() { return true; }
        boolean fullStateSync() { return true; }
        boolean probeDead() { return false; }
        boolean supersedeQueued() { return false; }
        boolean reshuffleEachRound() { return true; }
        // ---- the rules ----
        static void shuffle(int[] a, Random r) { for (int i = a.length - 1; i > 0; i--) { int j = r.nextInt(i + 1), t = a[i]; a[i] = a[j]; a[j] = t; } }
        void enqueue(int me, Upd u) {
            if (supersedeQueued()) queue.get(me).removeIf(g -> g.u.id() == u.id());
            queue.get(me).add(new Gossip(u, seqGen++));
        }
        boolean accept(int me, Upd u) {
            int s = st[me][u.id()], i = inc[me][u.id()];
            if (u.kind() == ALIVE) {
                if (s == DEAD) return u.inc() > i || (!deadIsFinal() && u.inc() == i);   // only a higher incarnation rejoins
                return u.inc() > i || (!aliveNeedsHigherInc() && u.inc() == i && s == SUSPECT);
            }
            if (u.kind() == SUSPECT) {
                if (s == DEAD) return false;
                if (!suspectChecksInc()) return s == ALIVE || u.inc() > i;
                return u.inc() > i || (u.inc() == i && s == ALIVE);
            }
            if (s == DEAD) return false;
            return u.inc() >= i || !deadChecksInc();
        }
        boolean apply(int me, Upd u) {
            if (u.id() == me) {                                                 // about myself: refute a suspicion (or a death) of my current incarnation
                boolean claim = u.kind() == SUSPECT || (u.kind() == DEAD && refutesDead());
                if (claim && u.inc() >= myInc[me]) { myInc[me] = refuteBumpsInc() ? u.inc() + 1 : u.inc(); inc[me][me] = myInc[me]; refutes++; enqueue(me, new Upd(ALIVE, me, myInc[me])); }
                return false;
            }
            if (!accept(me, u)) {
                if (repeatSuspectRestartsTimer() && u.kind() == SUSPECT && st[me][u.id()] == SUSPECT && inc[me][u.id()] == u.inc()) since[me][u.id()] = now;
                return false;
            }
            if (u.kind() == DEAD && up[u.id()] && st[me][u.id()] != DEAD) falseDeaths++;
            st[me][u.id()] = u.kind(); inc[me][u.id()] = u.inc(); if (u.kind() == SUSPECT) since[me][u.id()] = now;
            enqueue(me, u); return true;
        }
        List<Upd> piggyback(int me) {                                           // the updates riding on one message: least-sent first
            List<Gossip> q = queue.get(me); List<Gossip> s = new ArrayList<>(q);
            s.sort(leastSentFirst() ? Comparator.comparingInt((Gossip g) -> g.sent).thenComparingLong(g -> g.seq) : Comparator.comparingInt((Gossip g) -> -g.sent).thenComparingLong(g -> g.seq));
            List<Upd> out = new ArrayList<>();
            for (int i = 0; i < Math.min(maxPiggy, s.size()); i++) { s.get(i).sent++; out.add(s.get(i).u); }
            q.removeIf(g -> g.sent >= retransmitLimit());
            return out;
        }
        boolean send(int a, int b) {                                            // one message a -> b with piggybacked gossip; false if lost or b is down
            msgs++; List<Upd> p = piggyback(a); boolean lost = net.nextDouble() < loss;
            if (!up[b] || lost || linkDown.test(a, b)) return false;
            for (Upd u : p) apply(b, u); return true;
        }
        int pickTarget(int me) {
            if (!roundRobin()) { List<Integer> c = new ArrayList<>(); for (int j = 0; j < n; j++) if (j != me && st[me][j] != DEAD) c.add(j); return c.isEmpty() ? -1 : c.get(rng[me].nextInt(c.size())); }
            for (int tries = 0; tries < 2 * n; tries++) {
                if (pos[me] == order[me].length) { pos[me] = 0; if (reshuffleEachRound()) shuffle(order[me], rng[me]); }
                int t = order[me][pos[me]++]; if (st[me][t] != DEAD || probeDead()) return t;
            }
            return -1;
        }
        void probe(int me) {
            int t = pickTarget(me); if (t < 0) return; if (me == 0) probeLog.add(t);
            boolean ok = send(me, t) && send(t, me);                            // ping, ack
            if (!ok && indirectProbes()) {                                      // ping-req through k others
                List<Integer> h = new ArrayList<>(); for (int j = 0; j < n; j++) if (j != me && j != t && st[me][j] != DEAD) h.add(j);
                for (int x = 0; x < k && !h.isEmpty(); x++) { int hh = h.remove(rng[me].nextInt(h.size())); if (send(me, hh) && send(hh, t) && send(t, hh) && send(hh, me)) ok = true; }
            }
            if (!ok && st[me][t] == ALIVE) { suspicions++; apply(me, new Upd(SUSPECT, t, inc[me][t])); }
        }
        void timers(int me) { for (int j = 0; j < n; j++) if (st[me][j] == SUSPECT && now - since[me][j] >= deadAfter()) apply(me, new Upd(DEAD, j, inc[me][j])); }
        void sync(int me) {                                                     // push-pull: exchange full views with the next member in a round-robin list
            int peer = order[me][syncPos[me]++ % order[me].length]; msgs += 2; syncs++;
            if (!up[peer] || net.nextDouble() < loss || linkDown.test(me, peer)) return;
            List<Upd> a = new ArrayList<>(), b = new ArrayList<>();
            for (int j = 0; j < n; j++) { a.add(new Upd(j == me ? ALIVE : st[me][j], j, j == me ? myInc[me] : inc[me][j])); b.add(new Upd(j == peer ? ALIVE : st[peer][j], j, j == peer ? myInc[peer] : inc[peer][j])); }
            for (Upd u : a) apply(peer, u); for (Upd u : b) apply(me, u);
        }
        void period() {
            for (int me = 0; me < n; me++) if (up[me]) probe(me);
            for (int me = 0; me < n; me++) if (up[me]) timers(me);
            if (fullStateSync() && now % syncEvery == syncEvery - 1) for (int me = 0; me < n; me++) if (up[me]) sync(me);
            now++;
        }
    }
    interface Factory { Cluster make(int n, double loss, long seed, int timeout); }
    static final Factory REAL = Cluster::new;
    static final Map<String, Factory> MUTANTS = new LinkedHashMap<>(), HARMLESS = new LinkedHashMap<>();
    static {
        MUTANTS.put("alive at the same inc clears suspect", (n, l, s, t) -> new Cluster(n, l, s, t) { boolean aliveNeedsHigherInc() { return false; } });
        MUTANTS.put("suspect ignores incarnation", (n, l, s, t) -> new Cluster(n, l, s, t) { boolean suspectChecksInc() { return false; } });
        MUTANTS.put("refute keeps the incarnation", (n, l, s, t) -> new Cluster(n, l, s, t) { boolean refuteBumpsInc() { return false; } });
        MUTANTS.put("alive at the same inc revives dead", (n, l, s, t) -> new Cluster(n, l, s, t) { boolean deadIsFinal() { return false; } });
        MUTANTS.put("a stale dead is accepted", (n, l, s, t) -> new Cluster(n, l, s, t) { boolean deadChecksInc() { return false; } });
        MUTANTS.put("no indirect probes", (n, l, s, t) -> new Cluster(n, l, s, t) { boolean indirectProbes() { return false; } });
        MUTANTS.put("repeat suspect restarts timer", (n, l, s, t) -> new Cluster(n, l, s, t) { boolean repeatSuspectRestartsTimer() { return true; } });
        MUTANTS.put("random probe targets", (n, l, s, t) -> new Cluster(n, l, s, t) { boolean roundRobin() { return false; } });
        MUTANTS.put("each update sent once", (n, l, s, t) -> new Cluster(n, l, s, t) { int retransmitLimit() { return 1; } });
        MUTANTS.put("most-sent updates first", (n, l, s, t) -> new Cluster(n, l, s, t) { boolean leastSentFirst() { return false; } });
        MUTANTS.put("dead one period early", (n, l, s, t) -> new Cluster(n, l, s, t) { int deadAfter() { return timeout - 1; } });
        MUTANTS.put("no refuting a death", (n, l, s, t) -> new Cluster(n, l, s, t) { boolean refutesDead() { return false; } });
        MUTANTS.put("no full-state sync", (n, l, s, t) -> new Cluster(n, l, s, t) { boolean fullStateSync() { return false; } });
        HARMLESS.put("dead members still probed", (n, l, s, t) -> new Cluster(n, l, s, t) { boolean probeDead() { return true; } });
        HARMLESS.put("newer update replaces queued", (n, l, s, t) -> new Cluster(n, l, s, t) { boolean supersedeQueued() { return true; } });
        HARMLESS.put("one fixed probe order", (n, l, s, t) -> new Cluster(n, l, s, t) { boolean reshuffleEachRound() { return false; } });
    }
    interface Check { boolean ok(); }
    static int passed, failed; static boolean quiet;
    static void test(String name, Check c) {
        boolean ok; try { ok = c.ok(); } catch (RuntimeException e) { ok = false; }
        if (ok) passed++; else failed++; if (!quiet) System.out.println("  " + (ok ? "PASS " : "FAIL ") + name);
    }
    static boolean is(Cluster c, int me, int id, int state, int inc) { return c.st[me][id] == state && c.inc[me][id] == inc; }
    static boolean suite(Factory f) {
        int before = failed;
        test("1 alive at a higher incarnation clears a suspicion; at the same one it doesn't", () -> { Cluster c = f.make(3, 0, 1, 3); c.apply(0, new Upd(SUSPECT, 1, 0)); c.apply(0, new Upd(ALIVE, 1, 0)); boolean a = is(c, 0, 1, SUSPECT, 0); c.apply(0, new Upd(ALIVE, 1, 1)); return a && is(c, 0, 1, ALIVE, 1); });
        test("2 a suspicion of an older incarnation is ignored", () -> { Cluster c = f.make(3, 0, 1, 3); c.apply(0, new Upd(ALIVE, 1, 2)); c.apply(0, new Upd(SUSPECT, 1, 1)); boolean a = is(c, 0, 1, ALIVE, 2); c.apply(0, new Upd(SUSPECT, 1, 2)); return a && is(c, 0, 1, SUSPECT, 2); });
        test("3 a suspected member refutes with incarnation + 1", () -> { Cluster c = f.make(3, 0, 1, 3); c.apply(1, new Upd(SUSPECT, 1, 0)); return c.myInc[1] == 1 && c.queue.get(1).stream().anyMatch(g -> g.u.equals(new Upd(ALIVE, 1, 1))); });
        test("4 dead is final at the same incarnation; a higher one rejoins", () -> { Cluster c = f.make(3, 0, 1, 3); c.apply(0, new Upd(DEAD, 1, 0)); c.apply(0, new Upd(ALIVE, 1, 0)); boolean a = is(c, 0, 1, DEAD, 0); c.apply(0, new Upd(ALIVE, 1, 1)); return a && is(c, 0, 1, ALIVE, 1); });
        test("5 a death of an older incarnation is ignored", () -> { Cluster c = f.make(3, 0, 1, 3); c.apply(0, new Upd(ALIVE, 1, 2)); c.apply(0, new Upd(DEAD, 1, 1)); return is(c, 0, 1, ALIVE, 2); });
        test("6 a suspect dies exactly at the timeout, and a repeated suspicion doesn't restart it", () -> { Cluster c = f.make(3, 0, 1, 3); c.apply(0, new Upd(SUSPECT, 1, 0)); c.now = 1; c.apply(0, new Upd(SUSPECT, 1, 0)); c.now = 2; c.timers(0); boolean a = is(c, 0, 1, SUSPECT, 0); c.now = 3; c.timers(0); return a && is(c, 0, 1, DEAD, 0); });
        test("7 an indirect probe saves a member whose direct link is down", () -> { Cluster c = f.make(4, 0, 7, 3); c.linkDown = (a, b) -> (a == 0 && b == 1) || (a == 1 && b == 0); for (int p = 0; p < 6; p++) c.period(); return c.probeLog.contains(1) && is(c, 0, 1, ALIVE, 0) && c.suspicions == 0; });
        test("8 probes go round-robin: every member once in each round", () -> { Cluster c = f.make(5, 0, 3, 3); for (int p = 0; p < 12; p++) c.period(); for (int r = 0; r < 3; r++) if (new HashSet<>(c.probeLog.subList(4 * r, 4 * r + 4)).size() != 4) return false; return true; });
        test("9 an update rides on exactly 3 x ceil(log2(n + 1)) messages, then leaves the queue", () -> { Cluster c = f.make(7, 0, 1, 3); c.enqueue(0, new Upd(SUSPECT, 3, 0)); int sent = 0; for (int i = 0; i < 20; i++) sent += c.piggyback(0).size(); return sent == 9 && c.queue.get(0).isEmpty(); });
        test("10 a new update goes out before ones already sent", () -> { Cluster c = f.make(9, 0, 1, 3); for (int j = 1; j <= 6; j++) c.enqueue(0, new Upd(SUSPECT, j, 0)); for (int i = 0; i < 3; i++) c.piggyback(0); c.enqueue(0, new Upd(SUSPECT, 7, 0)); return c.piggyback(0).contains(new Upd(SUSPECT, 7, 0)); });
        test("11 a member told it is dead rejoins with a higher incarnation", () -> { Cluster c = f.make(3, 0, 1, 3); c.apply(1, new Upd(DEAD, 1, 0)); c.apply(0, new Upd(DEAD, 1, 0)); for (Upd u : c.piggyback(1)) c.apply(0, u); return c.myInc[1] == 1 && is(c, 0, 1, ALIVE, 1); });
        test("12 a full-state sync tells a member it was declared dead after the gossip ran out", () -> { Cluster c = f.make(4, 0, 5, 3); c.st[0][1] = DEAD; for (int p = 0; p < 20; p++) c.period(); return c.myInc[1] >= 1 && is(c, 0, 1, ALIVE, c.myInc[1]); });
        return failed == before;
    }
    // ---- the model check: random clusters with packet loss and crashes; invariants after every period ----
    static String randomRun(Factory f, long seed, long[] acc) {               // acc: false deaths, detection sum, detections, max, messages, suspicions, refutations, runs with a false death, member-periods, crashes
        Random r = new Random(seed); int n = 4 + r.nextInt(6), timeout = 3 + r.nextInt(4); double loss = r.nextInt(31) / 100.0;
        Cluster c = f.make(n, loss, seed * 31 + 7, timeout); int crashes = 1 + r.nextInt(2); int[] who = new int[crashes], when = new int[crashes];
        for (int i = 0; i < crashes; i++) { do who[i] = r.nextInt(n); while (i == 1 && who[1] == who[0]); when[i] = 5 + r.nextInt(36); }
        int lossy = 60, total = 160; int[][] prevSt = new int[n][n], prevInc = new int[n][n]; int[] known = new int[crashes]; Arrays.fill(known, -1);
        try {
            for (int p = 0; p < total; p++) {
                if (p == lossy) c.loss = 0;
                for (int i = 0; i < crashes; i++) if (when[i] == p) c.up[who[i]] = false;
                c.period();
                for (int me = 0; me < n; me++) if (c.up[me]) for (int j = 0; j < n; j++) {
                    if (c.inc[me][j] < prevInc[me][j]) return "period " + p + ": member " + me + " saw " + j + "'s incarnation go back from " + prevInc[me][j] + " to " + c.inc[me][j];
                    if (prevSt[me][j] == DEAD && c.st[me][j] != DEAD && c.inc[me][j] <= prevInc[me][j]) return "period " + p + ": member " + me + " revived " + j + " at incarnation " + c.inc[me][j];
                    prevSt[me][j] = c.st[me][j]; prevInc[me][j] = c.inc[me][j];
                }
                for (int i = 0; i < crashes; i++) if (p == when[i] + 2 * n - 2) for (int me = 0; me < n; me++)
                    if (c.up[me] && c.st[me][who[i]] == ALIVE) return "period " + p + ": member " + me + " still thinks crashed " + who[i] + " is alive, " + (2 * n - 1) + " periods after the crash";
                for (int i = 0; i < crashes; i++) if (p >= when[i] && known[i] < 0) {   // the first period after which every live member has the crash as dead
                    boolean all = true; for (int me = 0; me < n; me++) if (c.up[me] && c.st[me][who[i]] != DEAD) all = false;
                    if (all) known[i] = p - when[i] + 1;
                }
            }
        } catch (RuntimeException ex) { return "threw " + ex.getClass().getSimpleName(); }
        for (int me = 0; me < n; me++) if (c.up[me]) for (int j = 0; j < n; j++) if (j != me) {
            int want = c.up[j] ? ALIVE : DEAD;
            if (c.st[me][j] != want) return "end: member " + me + " sees " + j + " as " + new String[]{ "alive", "suspect", "dead" }[c.st[me][j]] + (c.up[j] ? " (it is up)" : " (it crashed)");
            if (c.up[j] && c.inc[me][j] != c.myInc[j]) return "end: member " + me + " has " + j + " at incarnation " + c.inc[me][j] + ", it is at " + c.myInc[j];
        }
        if (acc != null) {
            acc[0] += c.falseDeaths; for (int x : known) { acc[1] += x; acc[2]++; acc[3] = Math.max(acc[3], x); }
            acc[4] += c.msgs; acc[5] += c.suspicions; acc[6] += c.refutes; if (c.falseDeaths > 0) acc[7]++; acc[8] += (long) n * total; acc[9] += crashes;
        }
        return null;
    }
    static String row(String name, long[] a) {
        return String.format("  %-40s live members declared dead %,5d | a crash known dead everywhere after %.2f periods on average, %d at most | %.2f messages a member a period%n", name, a[0], (double) a[1] / a[2], a[3], (double) a[4] / a[8]);
    }
    public static void main(String[] args) {
        System.out.println("12 tests on the real design:");
        suite(REAL); System.out.println("  " + passed + " passed, " + failed + " failed");
        System.out.println("mutants (each must be killed by the 12 tests):");
        int killed = 0; StringBuilder alone = new StringBuilder(), behaviour = new StringBuilder(); quiet = true;
        for (var mu : MUTANTS.entrySet()) {
            int ps = passed, fl = failed; boolean survived = suite(mu.getValue()); int fails = failed - fl; passed = ps; failed = fl; if (!survived) killed++;
            System.out.println("  " + mu.getKey() + ": " + (survived ? "SURVIVED" : "killed (" + fails + " failing test" + (fails == 1 ? "" : "s") + ")"));
            long[] acc = new long[10]; int bad = 0; String first = null; for (long sd = 1; sd <= 2_000; sd++) { String v = randomRun(mu.getValue(), sd, acc); if (v != null) { bad++; if (first == null) first = "seed " + sd + ": " + v; } }
            alone.append(String.format("  %-36s fails %,5d of 2,000 random runs; first: %s%n", mu.getKey(), bad, first == null ? "-" : first.length() > 100 ? first.substring(0, 100) + "..." : first));
            if (bad == 0) behaviour.append(row(mu.getKey(), acc));
        }
        System.out.println("  " + killed + "/" + MUTANTS.size() + " mutants killed");
        System.out.println("random clusters with loss and crashes, invariants after every period (no hand-written test):"); System.out.print(alone);
        long[] stats = new long[10]; int realBad = 0; for (long sd = 1; sd <= 2_000; sd++) { String v = randomRun(REAL, sd, stats); if (v != null) { realBad++; System.out.println("  seed " + sd + ": " + v); } }
        System.out.println("  real design                          fails " + realBad + " of 2,000 random runs");
        System.out.printf("  what the 2,000 runs exercised: %,d member-periods, %,d crashes, %,d messages; %,d suspicions, %,d refutations; %,d times a live member was declared dead (in %,d runs), all undone by the end%n", stats[8], stats[9], stats[4], stats[5], stats[6], stats[0], stats[7]);
        System.out.println("variants that look like bugs but pass everything (so not counted as mutants):");
        for (var mu : HARMLESS.entrySet()) {
            int ps = passed, fl = failed; suite(mu.getValue()); int fails = failed - fl; passed = ps; failed = fl;
            long[] acc = new long[10]; int bad = 0; for (long sd = 1; sd <= 2_000; sd++) if (randomRun(mu.getValue(), sd, acc) != null) bad++;
            System.out.printf("  %-36s %d failing tests, fails %d of 2,000 random runs%n", mu.getKey(), fails, bad); behaviour.append(row(mu.getKey() + " (harmless)", acc));
        }
        System.out.println("what the designs the model check can't fail do differently, over the same 2,000 runs:");
        System.out.print(row("real design", stats)); System.out.print(behaviour);
    }
}
```

Real output (JDK 21):

```text
12 tests on the real design:
  PASS 1 alive at a higher incarnation clears a suspicion; at the same one it doesn't
  PASS 2 a suspicion of an older incarnation is ignored
  PASS 3 a suspected member refutes with incarnation + 1
  PASS 4 dead is final at the same incarnation; a higher one rejoins
  PASS 5 a death of an older incarnation is ignored
  PASS 6 a suspect dies exactly at the timeout, and a repeated suspicion doesn't restart it
  PASS 7 an indirect probe saves a member whose direct link is down
  PASS 8 probes go round-robin: every member once in each round
  PASS 9 an update rides on exactly 3 x ceil(log2(n + 1)) messages, then leaves the queue
  PASS 10 a new update goes out before ones already sent
  PASS 11 a member told it is dead rejoins with a higher incarnation
  PASS 12 a full-state sync tells a member it was declared dead after the gossip ran out
  12 passed, 0 failed
mutants (each must be killed by the 12 tests):
  alive at the same inc clears suspect: killed (1 failing test)
  suspect ignores incarnation: killed (1 failing test)
  refute keeps the incarnation: killed (3 failing tests)
  alive at the same inc revives dead: killed (1 failing test)
  a stale dead is accepted: killed (1 failing test)
  no indirect probes: killed (1 failing test)
  repeat suspect restarts timer: killed (1 failing test)
  random probe targets: killed (2 failing tests)
  each update sent once: killed (1 failing test)
  most-sent updates first: killed (1 failing test)
  dead one period early: killed (1 failing test)
  no refuting a death: killed (2 failing tests)
  no full-state sync: killed (1 failing test)
  13/13 mutants killed
random clusters with loss and crashes, invariants after every period (no hand-written test):
  alive at the same inc clears suspect fails 1,047 of 2,000 random runs; first: seed 1: end: member 0 sees 6 as alive (it crashed)
  suspect ignores incarnation          fails 1,711 of 2,000 random runs; first: seed 1: period 1: member 6 saw 1's incarnation go back from 1 to 0
  refute keeps the incarnation         fails 1,730 of 2,000 random runs; first: seed 1: end: member 0 sees 1 as dead (it is up)
  alive at the same inc revives dead   fails   220 of 2,000 random runs; first: seed 2: period 31: member 0 revived 3 at incarnation 2
  a stale dead is accepted             fails   155 of 2,000 random runs; first: seed 27: period 30: member 4 saw 2's incarnation go back from 3 to 2
  no indirect probes                   fails     4 of 2,000 random runs; first: seed 59: period 27: member 0 still thinks crashed 3 is alive, 13 periods after the crash
  repeat suspect restarts timer        fails     0 of 2,000 random runs; first: -
  random probe targets                 fails     0 of 2,000 random runs; first: -
  each update sent once                fails     0 of 2,000 random runs; first: -
  most-sent updates first              fails     0 of 2,000 random runs; first: -
  dead one period early                fails     0 of 2,000 random runs; first: -
  no refuting a death                  fails    10 of 2,000 random runs; first: seed 64: end: member 0 sees 4 as dead (it is up)
  no full-state sync                   fails     8 of 2,000 random runs; first: seed 144: end: member 0 sees 6 as dead (it is up)
  real design                          fails 0 of 2,000 random runs
  what the 2,000 runs exercised: 2,079,040 member-periods, 2,997 crashes, 4,927,998 messages; 66,557 suspicions, 53,066 refutations; 577 times a live member was declared dead (in 162 runs), all undone by the end
variants that look like bugs but pass everything (so not counted as mutants):
  dead members still probed            0 failing tests, fails 0 of 2,000 random runs
  newer update replaces queued         0 failing tests, fails 0 of 2,000 random runs
  one fixed probe order                0 failing tests, fails 0 of 2,000 random runs
what the designs the model check can't fail do differently, over the same 2,000 runs:
  real design                              live members declared dead   577 | a crash known dead everywhere after 6.67 periods on average, 12 at most | 2.37 messages a member a period
  repeat suspect restarts timer            live members declared dead    91 | a crash known dead everywhere after 11.04 periods on average, 44 at most | 2.37 messages a member a period
  random probe targets                     live members declared dead   447 | a crash known dead everywhere after 6.67 periods on average, 15 at most | 2.37 messages a member a period
  each update sent once                    live members declared dead 87,903 | a crash known dead everywhere after 6.81 periods on average, 17 at most | 2.31 messages a member a period
  most-sent updates first                  live members declared dead 10,337 | a crash known dead everywhere after 6.68 periods on average, 14 at most | 2.37 messages a member a period
  dead one period early                    live members declared dead 4,021 | a crash known dead everywhere after 5.65 periods on average, 11 at most | 2.37 messages a member a period
  dead members still probed (harmless)     live members declared dead   795 | a crash known dead everywhere after 6.74 periods on average, 12 at most | 2.78 messages a member a period
  newer update replaces queued (harmless)  live members declared dead   365 | a crash known dead everywhere after 6.66 periods on average, 12 at most | 2.37 messages a member a period
  one fixed probe order (harmless)         live members declared dead   611 | a crash known dead everywhere after 6.61 periods on average, 11 at most | 2.37 messages a member a period
```

What the output says:
- **Every mutant is killed by the tests.** Eight of them also fail random runs; the first failure names the broken rule (an incarnation going back, a dead member revived, a crashed member still alive after 2n − 1 periods, or a wrong view at the end).
- **The five that fail no random run** change rates, not outcomes, and the last table shows by how much: false deaths (91 to 87,903 against the real 577) and how long a crash takes to be known everywhere (on average 5.65 to 11.04 periods against 6.67; at most 11 to 44 against 12). A fast-but-noisy detector ("dead one period early") and a quiet-but-slow one ("repeat suspect restarts timer") are both wrong in a way only measurements show.
- **The real design fails none** over 2,079,040 member-periods with 2,997 crashes. Loss made 66,557 suspicions and 53,066 refutations; a live member was declared dead 577 times (in 162 of the 2,000 runs), and every one was undone by a rejoin at a higher incarnation by the end.
- **The three harmless variants** passed every test and run. "Dead members still probed" costs more: 2.78 messages a member a period against 2.37, and more false deaths (795), because probes wasted on dead members leave live ones probed less often. Replacing a queued update by a newer one about the same member, and one fixed probe order, behaved about like the real design (365 and 611 false deaths).

## 8. How the built-in pieces work inside
> **In one line:** the JDK pieces the simulation leans on.
>
> **Picture:** the hikers' kit.

- **`java.util.Random(seed)`:** one for the network (losses), one per member (shuffles, helper picks); seeded, so every run prints the same output. A shared `Random` would make the order of calls matter, which is why each member has its own.
- **Fisher–Yates shuffle** (`shuffle`): an unbiased random permutation in O(n), used for each round's probe order.
- **`record Upd`:** an immutable update with `equals`, so a test can ask whether a queue contains `new Upd(ALIVE, 1, 1)`.
- **`Comparator.comparingInt(...).thenComparingLong(...)`:** least-sent first, then oldest first; the mutant flips the first key.
- **`List.removeIf`:** drops updates that have used up their sends.
- **`BiPredicate linkDown`:** lets a test cut one link without touching the rest of the network.

## 9. Dry run of two tests
> **In one line:** a refutation that has to win, and a suspicion timer that must neither fire early nor restart.
>
> **Picture:** Sam answering "I'm here", and the minutes counted from the first worry, not the latest.

**Test 3 (a suspected member refutes with incarnation + 1):** member 1 receives `suspect(1, 0)` about itself. The rule for updates about yourself applies: it's a suspicion at incarnation 0 ≥ my incarnation 0, so `myInc[1]` becomes 1 and `alive(1, 1)` is queued for gossip. Any member holding `suspect(1, 0)` accepts `alive(1, 1)`, because 1 > 0. With the mutant that keeps the incarnation, the queued message is `alive(1, 0)`, which loses to `suspect(1, 0)`; the test looks for `alive(1, 1)` in the queue and fails.

**Test 6 (a suspect dies exactly at the timeout, and a repeated suspicion doesn't restart it):** timeout 3. At time 0 member 0 accepts `suspect(1, 0)`, so its timer starts at 0. At time 1 the same suspicion arrives again: it isn't accepted (same incarnation, already suspect), so the timer stays at 0. At time 2, `timers(0)` sees 2 − 0 < 3: still suspect (the "one period early" mutant declares it dead here and fails). At time 3, 3 − 0 ≥ 3: dead (the "restart" mutant restarted at 1, sees 3 − 1 < 3, keeps it suspect and fails).

## 10. Concurrency and time: scaling the cluster, timed
> **In one line:** messages per member stay flat as the cluster grows; the suspicion timeout must grow with log n or false deaths explode.
>
> **Picture:** each hiker still makes one call every few minutes in a bigger group, but news takes longer to get down the line, so you wait longer before giving someone up.

```java
public class SwimTimed {                                                        // the same cluster at 100, 400 and 1,600 members, with a fixed and a log-scaled suspicion timeout
    public static void main(String[] a) {
        int[] sizes = { 100, 400, 1_600 };
        for (int round = 0; round < 2; round++) {                               // round 0 warms up the JIT; round 1 is printed
            for (boolean scaled : new boolean[]{ false, true }) {
                if (round == 1) System.out.println(scaled ? "suspicion timeout ceil(4 x log10 n) periods:" : "suspicion timeout fixed at 5 periods:");
                for (int n : sizes) {
                    int timeout = scaled ? (int) Math.ceil(4 * Math.log10(n)) : 5;
                    SwimLab.Cluster c = new SwimLab.Cluster(n, 0.01, 68, timeout); int crash = 10, firstSuspect = -1, allDead = -1, periods = 120;
                    long t0 = System.nanoTime();
                    for (int p = 0; p < periods; p++) {
                        if (p == crash) c.up[n - 1] = false;
                        c.period();
                        if (p >= crash) {
                            int sus = 0, dead = 0; for (int me = 0; me < n - 1; me++) { if (c.st[me][n - 1] != SwimLab.ALIVE) sus++; if (c.st[me][n - 1] == SwimLab.DEAD) dead++; }
                            if (firstSuspect < 0 && sus > 0) firstSuspect = p - crash + 1; if (allDead < 0 && dead == n - 1) allDead = p - crash + 1;
                        }
                    }
                    double ms = (System.nanoTime() - t0) / 1e6;
                    if (round == 0) continue;
                    System.out.printf("  n = %,5d, timeout %2d: crash suspected after %d period%s, dead in every view after %2d | live members wrongly declared dead %,5d | probe messages per member per period %.2f | full-state entries per member per period %.0f | %.2f ms per simulated period%n",
                        n, timeout, firstSuspect, firstSuspect == 1 ? "" : "s", allDead, c.falseDeaths, (double) (c.msgs - 2 * c.syncs) / n / periods, 2.0 * n / c.syncEvery, ms / periods);
                }
            }
        }
    }
}
```

Real output (JDK 21):

```text
suspicion timeout fixed at 5 periods:
  n =   100, timeout  5: crash suspected after 1 period, dead in every view after 10 | live members wrongly declared dead     0 | probe messages per member per period 2.13 | full-state entries per member per period 40 | 0.07 ms per simulated period
  n =   400, timeout  5: crash suspected after 1 period, dead in every view after 10 | live members wrongly declared dead    48 | probe messages per member per period 2.14 | full-state entries per member per period 160 | 1.15 ms per simulated period
  n = 1,600, timeout  5: crash suspected after 1 period, dead in every view after 10 | live members wrongly declared dead 2,556 | probe messages per member per period 2.15 | full-state entries per member per period 640 | 18.03 ms per simulated period
suspicion timeout ceil(4 x log10 n) periods:
  n =   100, timeout  8: crash suspected after 1 period, dead in every view after 12 | live members wrongly declared dead     0 | probe messages per member per period 2.13 | full-state entries per member per period 40 | 0.07 ms per simulated period
  n =   400, timeout 11: crash suspected after 1 period, dead in every view after 15 | live members wrongly declared dead     0 | probe messages per member per period 2.14 | full-state entries per member per period 160 | 1.23 ms per simulated period
  n = 1,600, timeout 13: crash suspected after 1 period, dead in every view after 18 | live members wrongly declared dead     0 | probe messages per member per period 2.15 | full-state entries per member per period 640 | 18.84 ms per simulated period
```

Over 7 runs (the counts were the same in every run):
- **Flat load:** 2.13, 2.14 and 2.15 probe messages a member a period at 100, 400 and 1,600 members.
- **Fast first detection:** the crashed member was suspected in the first period at every size: with hundreds of members probing, someone picks it at once.
- **A fixed 5-period timeout breaks at scale:** 0 false deaths at 100 members, 48 at 400, 2,556 at 1,600 with only 1% loss. With more members a refutation takes more periods to reach everyone, and every member runs its own timer.
- **A timeout of ⌈4 × log10 n⌉ (8, 11 and 13 periods) gave 0 false deaths at every size,** for a crash known everywhere after 12, 15 and 18 periods instead of 10. That is the trade: a few periods slower, and no healthy member thrown out.
- **The simulator's cost:** 0.07–0.08 ms per simulated period at 100 members, 1.07–1.43 ms at 400, 16.53–19.67 ms at 1,600 (at least 206 times the 100-member time for 16 times the members). That growth is the simulation's: one process does every member's work, including the full-state syncs (2n / 5 entries per member per period, so O(n²) in total). A real member does only its own share: about 2 probe messages and 640 sync entries a period at 1,600 members here.

**Concurrency in a real member:** probes, acks, ping-reqs and timers arrive concurrently, so a real implementation runs one event loop (or one lock) around the membership view, with the network on its own threads; the precedence rules make the order of arrival matter less, because any order of the same updates ends in the same view. Probe timeouts must be shorter than the period, so that a ping-req still fits in it.

## 11. Extensibility: likely follow-ups
> **In one line:** what changes when the interviewer pushes further.
>
> **Picture:** the hikers' next requests.

- **Joins and leaves:** a new member contacts a seed and does a full sync; a graceful leave gossips "left" (a dead that isn't a failure).
- **Lifeguard-style local health (as I know it):** a member that is itself slow (GC, CPU starvation) misses acks and wrongly suspects others; it should lengthen its own timeouts when its probes keep failing.
- **Suspicion confirmations:** shorten a suspicion's timeout as more members independently suspect the same member.
- **Network partitions:** each side declares the other dead; when the partition heals, the full sync and rejoins at higher incarnations merge the views.
- **Metadata:** members gossip tags (role, version, load) with their alive messages, which service discovery uses.
- **Encryption and authentication** of gossip, so one bad actor can't declare everyone dead.

## 12. Common mistakes
> **In one line:** the mistakes that make a failure detector noisy, slow or wrong.
>
> **Picture:** the hikers' list of lessons learned.

1. Declaring a member dead on one missed ping, with no indirect probe and no suspicion.
2. Letting anyone but the member raise its incarnation.
3. Accepting alive at the same incarnation over suspect: stale messages cancel real suspicions (1,047 runs).
4. Accepting stale suspects or deads from older incarnations (1,711 and 155 runs).
5. Restarting the suspicion timer on duplicate suspicions: detection up to 44 periods.
6. Gossiping each update once, or oldest first: refutations don't spread (87,903 and 10,337 false deaths).
7. A fixed suspicion timeout in a growing cluster: 2,556 false deaths at 1,600 members.
8. Relying on gossip alone, with no full-state sync to repair what it missed.
9. Random probe targets: fine on average, a worse worst case.
10. Probing members already known dead: wasted probes (2.78 against 2.37 messages).
11. Probe timeouts longer than the period, so ping-reqs can't fit.
12. Testing only without packet loss: most of these bugs need loss to show.

## 13. Every-corner checklist
> **In one line:** what to check before saying the design is done.
>
> **Picture:** the hikers' check before setting off.

- Period, probe timeout, k for ping-req, and the suspicion timeout as a function of n.
- The precedence rules for alive, suspect and dead, with incarnations, written down and tested.
- Refutation: only the member bumps its incarnation, on suspect and on dead.
- Gossip: least-sent first, λ × log n sends, a size limit per message.
- Full-state sync interval, and joining through a seed.
- Round-robin probe order, reshuffled each round, skipping dead members.
- Metrics: suspicions, refutations, false deaths, time to detect.
- Tests with packet loss, one-way link failures and slow members.

## 14. Interview questions with answers
> **In one line:** short answers you can say in one breath, each backed by a run above.
>
> **Picture:** flash cards in a hiker's pocket.

1. **Why not heartbeats to a central server?** One place receives n messages a period and becomes a single point of failure; SWIM spreads the work: about 2 messages per member per period at any size here.
2. **What is an indirect probe for?** To tell "the member is down" from "my link to it is bad": k others ping it for you (test 7).
3. **Why suspect before dead?** Packet loss makes probes fail; a suspicion gives the member time to refute.
4. **What's an incarnation number?** A per-member counter only it raises, to refute suspicions: alive at i + 1 beats suspect at i.
5. **The precedence rules?** Alive needs a higher incarnation; suspect a higher one, or the same over alive; dead at least the same, and dead is final at that incarnation.
6. **How does information spread?** Piggybacked on pings and acks, least-sent first, each update about 3 × log2 n times; a periodic full-state sync repairs gaps.
7. **How fast is detection?** Usually the first period somewhere; every member within 2n − 1 periods with round-robin; plus the suspicion timeout before dead.
8. **Why scale the suspicion timeout with log n?** Refutations take O(log n) periods to spread: a fixed 5 periods gave 2,556 false deaths at 1,600 members, ⌈4 log10 n⌉ gave 0.
9. **Can a live member be declared dead?** Yes, under loss (577 times in 2,000 random runs here); it hears of it, rejoins at a higher incarnation, and everyone accepts it.
10. **Random or round-robin probing?** Round-robin over a shuffled list bounds the worst case; random picks had a worse worst case (15 periods against 12).
11. **What happens on a network partition?** Each side declares the other dead; after healing, syncs and rejoins merge the views.
12. **How do you test a failure detector?** Precedence rules as unit tests, plus random clusters with loss and crashes checking invariants, plus measured false-death rates and detection times.

## 15. Scenario-based questions
> **In one line:** a symptom, a cause, and what to do.
>
> **Picture:** the hikers' incident book.

1. **Healthy nodes get declared dead during traffic peaks.** Packet loss or slow members, and a fixed short suspicion timeout; scale the timeout with log n, add local-health awareness, and check that probes use ping-req.
2. **A crashed node keeps appearing alive for minutes.** Alive messages at the same incarnation are clearing suspicions, or the timer restarts on duplicate suspects; fix the precedence rules.
3. **A node that came back is still listed as dead by some members.** It never learned it was declared dead (gossip ran out); add a periodic full-state sync, and refute deaths as well as suspicions.
4. **After growing from 200 to 2,000 nodes, false failures went up tenfold.** The suspicion timeout was tuned for the small cluster; make it a function of n.
5. **One rack's nodes all suspect a node that everyone else reaches.** A one-way or rack-level link problem; indirect probes through other racks should prevent the suspicion: check k and helper selection.
6. **Gossip traffic grows with the cluster.** Full-state syncs are O(n) each; sync less often at large n, or sync deltas; probe traffic itself should stay flat.

## 16. Quick revision
> **In one line:** the design on one card.
>
> **Picture:** the hiker's pocket card.

- Each period: ping one member (round-robin, shuffled); no ack → ping-req via k; still none → suspect.
- Suspect → dead after a timeout that grows with log n, unless refuted.
- Only a member raises its incarnation; alive at i + 1 beats suspect at i.
- Alive needs higher; suspect higher or same over alive; dead ≥ and final at its incarnation.
- Gossip piggybacked, least-sent first, about 3 × log2 n times; full-state sync repairs gaps.
- About 2 messages per member per period at any size.
- **Practice:** [Day 68 practice problems](day-68-practice-problems.md): six change requests with model answers (A1–A6) and six Java problems checked against Python (C1–C6).
