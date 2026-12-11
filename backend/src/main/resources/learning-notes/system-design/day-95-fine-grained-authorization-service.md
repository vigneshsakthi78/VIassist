# System Design Day 95: A Fine-Grained Authorization Service, like Google Zanzibar, SpiceDB, OpenFGA or Ory Keto (store every permission as a small **relation tuple** such as `doc:roadmap#viewer@group:eng#member`, answer "can this user do this to this object?" by following tuples and rewrite rules through nested groups and folders in a few milliseconds, millions of times a second; and never let a user see new content just because the replica that checked their access was a little behind, the **new-enemy problem**: in a seeded run with 30 ms of average replica lag a naive check leaked in 14.17% of trials and checks with consistency tokens in none)

**Goal:**
- Design a central **authorization service** that many products share (documents, photos, calendars, cloud resources): `check(object, relation, user)`, `write(tuples)`, `read(tuples)`, `expand(object, relation)` and `lookup` ("which objects can this user see?").
- Get the model right: relation tuples, **userset rewrites** (owner implies editor implies viewer, a folder's viewers can view what's inside), nested groups (with cycles in the data), public access (`user:*`), and **exclusion** (banned users).
- Know the trade-offs: a top-down check that reads tuples on demand against a precomputed (flattened) group index; caching against freshness; one global store against per-product ACLs; strict snapshot ordering (consistency tokens) against latency.
- Know the numbers: tuples and storage, checks per second, tuple reads per check, how fan-out grows with group depth, and what snapshot rounding does to the cache hit rate.
- Ready for: "Design Google Drive sharing / permissions", "Design an authorization service", "How does Zanzibar work?", "How do you check access through nested groups?", "What is the new-enemy problem?", "How do you list all documents a user can see?", "How do you make checks fast?", "RBAC vs ReBAC vs ABAC?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. No real authorization system or its data was involved: the sizes and rates are my assumptions, the simulations are seeded models, and what I say about Google's Zanzibar paper (USENIX ATC 2019), SpiceDB, OpenFGA, Ory Keto, Spanner and other products is as I know it, not measured.
- `AuthzEstimates` and `AuthzSim` print the same output every run: the same md5 on 6 runs (`dfe072ed` and `4da01cd4`), and the pasted outputs are a 7th.
- `AuthzBench` times 100,000 checks two ways; its numbers are ranges over 7 runs (6 before the build plus the one pasted). It stops if the two ways ever give different answers.
- **The simulations (`AuthzSim`):**
  - **A, the check (seeds 95,000 to 96,999, spread by a large odd multiplier):** each random world has 8 users, 6 groups whose members are users or other groups (so cycles happen), 4 folders in a forest, and 4 documents with an owner, editors, viewers (sometimes `user:*`), maybe a parent folder and maybe banned users or groups. For every relation of every object and every user, the top-down check must equal a **bottom-up closure**: a different algorithm that computes every group's full member set, then every folder's, then every document's, by repeating until nothing changes. 22 object-relation pairs × 8 users = 176 questions per world. 10 hand-written tests pin the rules, and 10 planted bugs must each fail something.
  - **B, fan-out:** one document shared with one group that contains a tree of nested groups (depth 1–6, breadth 2–8, 2 users in each bottom group). It counts the tuple lists the check reads for every member and for a stranger, and the size of a flattened index (user → every group they are in).
  - **C, the new enemy (seed 951):** 100,000 trials of "Alice removes Bob from a document (t = 0), adds a secret to it (t uniform in 0–50 ms), and Bob opens it (uniform 0–100 ms after the secret)". Bob's check runs on a replica whose data lags by an exponential amount with mean 30 ms. A leak is a check evaluated at a snapshot older than the removal. With tokens, the check must use a snapshot at least as new as the content's write.
  - **D, the check cache (seed 952):** 300,000 checks arriving at 5,000 a second over 50,000 (document, user) pairs with Zipf popularity; a check is a cache hit if the same pair was already checked **at the same snapshot**, where snapshots are rounded down to a quantum of 0, 100 ms, 1 s, 5 s or 10 s.
- **What I changed after a run:**
  - **A planted bug caught nothing at first.** "Memoize sub-results, including ones cut short by a cycle" was harmless inside a single check: every branch is an OR that stops at the first `true`, so whenever a wrongly cut sub-result could matter, the node it depended on had already returned `true` all the way up. It only goes wrong when the memo is **shared between checks**, as a real sub-result cache would be. I changed the bug to share the memo between checks, and test 10 now runs two checks on the same data; it's caught by 1 test and 107 worlds.
  - The md5 of `AuthzSim` above is from after this change. Nothing else changed.
- **What the runs showed:**
  - **Sizing:** 110 billion tuples, 7.0 TB raw and 63.4 TB with two indexes and three replicas; 6 million checks a second at the peak, 48 million tuple reads a second without a cache and 4.8 million with a 90% hit rate; a flattened index of 960 GB per copy.
  - **A:** 0 of 2,000 worlds disagreed with the closure; all 10 planted bugs were caught (the rarest, the shared memo, in 107 worlds).
  - **B:** at depth 4 and breadth 4 (341 groups, 512 users) a member's check read 175 tuple lists on average and a stranger's 346; the flattened index answered every check with 2 reads at the cost of 2,560 entries.
  - **C:** without tokens Bob saw the secret in **14,167 of 100,000** trials (14.17%); with tokens in **0**, while 28.9% of checks had to wait for (or move to) a fresher replica, about 30 ms on average when they did.
  - **D:** exact snapshots gave 0.0% cache hits; rounding to 100 ms gave 34.5%, 1 s 54.7%, 5 s 68.7%, 10 s 74.5%.
  - **Timed:** the recursive check over 341 nested groups ran 35–39 thousand checks a second (with all tuples in memory); the flattened index 8.2–11.1 million, 216–316 times faster.
- It builds on Day 77 (authentication: who the user is; today is what they may do), Day 8 (API gateway and auth), Day 49 (distributed cache), Day 73 (distributed SQL: snapshots and commit timestamps), Day 59 (change data capture: the changelog that feeds indexes) and Day 35 (social graph: following edges at scale).

---

## 1. The problem
> **In one line:** one service that answers "may user U do R on object O?" for every product, correctly through groups and folders, in milliseconds, at millions of checks a second, and never with a stale "yes" after access was taken away.
>
> **Picture:** a huge building with millions of rooms. On every door is a short list: "the owner", "anyone in team Eng", "anyone who may enter the floor this room is on". A guard at each door must decide in a blink, by following those lists, and must never use an old list after someone was struck off.

- **Products ask, the service decides:** Drive, Photos, Calendar, YouTube, Cloud all call `check`; ACLs live in one place with one meaning.
- **What makes it hard:** permissions are a **graph** (groups contain groups, folders contain folders), the check rate is huge, and the answer must respect the order of changes (remove access, *then* add the secret).

## 2. Key definitions
> **In one line:** object, relation, subject, relation tuple, userset, rewrite rule, check, expand, lookup, namespace configuration, snapshot, consistency token (zookie), new-enemy problem.
>
> **Picture:** the door lists and the guard's rule book.

- **Object:** a typed thing, `doc:roadmap`, `folder:plans`, `group:eng`.
- **Relation:** a named role on an object type: `owner`, `editor`, `viewer`, `member`, `parent`, `banned`.
- **Subject:** a user (`user:ann`), everyone (`user:*`), or a **userset**: "everyone with relation R on object O", written `group:eng#member`.
- **Relation tuple:** `object#relation@subject`, e.g. `doc:roadmap#viewer@group:eng#member`. The whole ACL database is a set of these.
- **Rewrite rule (userset rewrite):** derived relations, per object type, defined in the **namespace configuration**: `editor = direct editors ∪ owner`; `viewer = (direct viewers ∪ editor ∪ parent's viewer) − banned`.
- **Check:** is the user in the userset `object#relation`? **Expand:** the tree of who is in it. **Lookup (reverse index):** which objects can this user reach with this relation?
- **Snapshot:** the state of the tuple store as of one commit timestamp.
- **Consistency token ("zookie" in the Zanzibar paper):** an opaque value a client gets when it writes content; passing it to `check` asks for a snapshot at least that new.
- **New-enemy problem:** a user who was just removed (the "enemy") sees content added after the removal, because the check ran on data that didn't yet include the removal.
- **RBAC / ReBAC / ABAC:** role-based (users get roles), relationship-based (access follows relations between objects, today's model), attribute-based (rules on attributes like department or time).

## 3. Step 1: requirements
> **In one line:** correct, fast, ordered, and shared by many products.
>
> **Picture:** the guard's job description.

- **Functional:** check, write (add/remove tuples, with optional preconditions), read, expand, lookup objects for a user (for search and listing pages), watch (a stream of tuple changes for products that keep their own indexes).
- **Model:** typed objects, relations, usersets, rewrites (union, intersection, exclusion, following a relation to another object), cycles in group data allowed.
- **Non-functional:**
  - **Latency:** p50 a few ms, p99 under 10–20 ms, because a page may make many checks.
  - **Availability:** higher than the products that depend on it (if it's down, everything is).
  - **Consistency:** never apply an old ACL to new content (external consistency for the ACL → content order); slightly stale answers are fine otherwise.
  - **Scale:** hundreds of billions of tuples, millions of checks a second (section 4's assumptions).
- **Out of scope today:** authentication (Day 77), policy languages with attributes (mentioned in section 12), auditing UIs.

## 4. Step 2: estimates
> **In one line:** the store is tens of terabytes; the check rate, multiplied by reads per check, is what needs caching and indexing.
>
> **Picture:** counting the doors, the lists and the guards.

```java
public class AuthzEstimates {                                                   // System Design Day 95: back-of-the-envelope numbers for a Zanzibar-style authorization service
    static String b(double bytes) { String[] u = {"B", "KB", "MB", "GB", "TB", "PB"}; int i = 0; while (bytes >= 1000 && i < u.length - 1) { bytes /= 1000; i++; } return String.format("%.1f %s", bytes, u[i]); }
    public static void main(String[] a) {
        long users = 2_000_000_000L, objects = 20_000_000_000L; int tuplesPerObject = 5; long groups = 500_000_000L; int membershipsPerGroup = 20;
        long objTuples = objects * tuplesPerObject, groupTuples = groups * membershipsPerGroup, tuples = objTuples + groupTuples;
        int bytesPerTuple = 64, indexes = 2, replicas = 3;
        System.out.println("== 1. Relation tuples ==");
        System.out.printf("  %,d objects x %d tuples = %,d; %,d groups x %d members = %,d; total %,d tuples%n", objects, tuplesPerObject, objTuples, groups, membershipsPerGroup, groupTuples, tuples);
        double raw = (double) tuples * bytesPerTuple, stored = raw * (1 + indexes) * replicas;
        System.out.printf("  %d bytes each: %s raw; with %d secondary indexes and %d replicas: %s%n", bytesPerTuple, b(raw), indexes, replicas, b(stored));
        System.out.println("== 2. Checks ==");
        long avgChecks = 2_000_000, peak = avgChecks * 3; int readsPerCheck = 8; double hit = 0.9;
        System.out.printf("  %,d checks/s on average, %,d at peak (3x)%n", avgChecks, peak);
        System.out.printf("  %d tuple reads per check without a cache: %,d reads/s at peak; with a %.0f%% check-cache hit rate: %,d reads/s%n", readsPerCheck, peak * readsPerCheck, hit * 100, Math.round(peak * readsPerCheck * (1 - hit)));
        int servers = (int) Math.ceil(peak / 20_000.0);
        System.out.printf("  at 20,000 checks/s per server: %,d servers at peak (before redundancy)%n", servers);
        System.out.println("== 3. Latency budget ==");
        double rtt = 0.5, p99Budget = 10; int depth = 4;
        System.out.printf("  a check that follows %d levels of nesting one after another: %d x %.1f ms = %.1f ms of storage round trips (budget %.0f ms at p99)%n", depth, depth, rtt, depth * rtt, p99Budget);
        System.out.printf("  levels in parallel where possible: siblings at one level cost one round trip, so depth, not breadth, sets the latency%n");
        System.out.println("== 4. Writes and the changelog ==");
        long writes = 20_000; System.out.printf("  %,d tuple writes/s = %,d a day; at %d bytes each the changelog grows %s a day%n", writes, writes * 86_400, bytesPerTuple, b((double) writes * 86_400 * bytesPerTuple));
        System.out.println("== 5. A flattened group index (user -> every group they are in, directly or nested) ==");
        int avgGroupsPerUser = 30; double idx = (double) users * avgGroupsPerUser * 16;
        System.out.printf("  %,d users x %d groups x 16 bytes = %s per copy; small enough to keep in memory across a cluster%n", users, avgGroupsPerUser, b(idx));
    }
}
```

Real output (JDK 21):

```text
== 1. Relation tuples ==
  20,000,000,000 objects x 5 tuples = 100,000,000,000; 500,000,000 groups x 20 members = 10,000,000,000; total 110,000,000,000 tuples
  64 bytes each: 7.0 TB raw; with 2 secondary indexes and 3 replicas: 63.4 TB
== 2. Checks ==
  2,000,000 checks/s on average, 6,000,000 at peak (3x)
  8 tuple reads per check without a cache: 48,000,000 reads/s at peak; with a 90% check-cache hit rate: 4,800,000 reads/s
  at 20,000 checks/s per server: 300 servers at peak (before redundancy)
== 3. Latency budget ==
  a check that follows 4 levels of nesting one after another: 4 x 0.5 ms = 2.0 ms of storage round trips (budget 10 ms at p99)
  levels in parallel where possible: siblings at one level cost one round trip, so depth, not breadth, sets the latency
== 4. Writes and the changelog ==
  20,000 tuple writes/s = 1,728,000,000 a day; at 64 bytes each the changelog grows 110.6 GB a day
== 5. A flattened group index (user -> every group they are in, directly or nested) ==
  2,000,000,000 users x 30 groups x 16 bytes = 960.0 GB per copy; small enough to keep in memory across a cluster
```

- The assumptions (2 billion users, 20 billion objects, 5 tuples each, 500 million groups, 64 bytes per tuple, 2 million checks a second on average) are round numbers for a very large company, not figures from any product.
- **Reads per check** is the multiplier that matters: 8 reads per check turns 6 million checks into 48 million reads a second. Section 10 shows that nested groups can need hundreds.
- **Depth, not breadth, sets latency** if sibling branches are read in parallel: each level of nesting is one more round trip after the previous one.

## 5. Step 3: the API
> **In one line:** check, write, read, expand, lookup, watch; every call can carry a snapshot requirement.
>
> **Picture:** the guard's counter.

- `Check(object, relation, user, consistency) → allowed, token`. `consistency` is one of: **any** recent snapshot (fastest), **at least as new as token T**, or **fully fresh** (slowest).
- `Write(updates[], preconditions[]) → token`. Updates are `TOUCH`/`DELETE` of tuples; a precondition ("only if this tuple still exists") makes read-modify-write safe.
- `Read(filter, consistency) → tuples`. `Expand(object, relation) → userset tree`.
- `LookupResources(user, relation, type) → objects` (paged) and `LookupSubjects(object, relation) → users`.
- `Watch(types, from_token) → stream of changes`.
- **How products use tokens:** when Drive saves a new version of a document, it asks the authz service for a token *at that moment* (a content-change check) and stores it with the version; later checks for that version pass the token. That's what puts the ACL removal before the content in time (section 12).

## 6. Step 4: the data model
> **In one line:** one table of tuples, keyed for both directions, with a commit timestamp on every row and a namespace configuration per object type.
>
> **Picture:** one huge ledger of door-list lines, with the date of every line.

- **Tuples table:** `(namespace, object_id, relation, subject_type, subject_id, subject_relation, commit_ts)`. Primary key by object (for check: "who is on this door?"); a secondary index by subject (for lookup and for "which groups contain this group?").
- **MVCC:** deletes are tombstones with a timestamp, so any recent snapshot can be read (garbage-collected after, say, a few days); this is what makes snapshot reads and tokens possible.
- **Namespace configuration:** the rewrite rules per type, versioned like code.
- **Changelog:** every write appended in commit order; feeds caches, the flattened group index and `Watch`.
- **Storage choice:** a globally distributed database with snapshot reads and commit timestamps (Zanzibar uses Spanner; SpiceDB can use CockroachDB, Spanner or Postgres, as I know it), sharded by object id.

## 7. Step 5: the high-level design
> **In one line:** stateless check servers, a sub-result cache spread by consistent hashing, the tuple store with snapshot reads, a flattened group index fed by the changelog, and a watch service.
>
> **Picture:** guards at every door, a shared notebook of recent answers, the ledger, and a pre-sorted phone book of who is in which team.

1. **Client → check server** (any one; stateless).
2. The server picks a **snapshot**: the newest one that is "safe" everywhere (a few seconds old), or one at least as new as the client's token.
3. It evaluates the rewrite rules top-down, reading tuple lists at that snapshot. Sub-problems (`group:eng#member@ann at snapshot S`) are sent to the server that owns them by **consistent hashing**, so the same sub-problem is computed once and cached; concurrent identical requests are merged.
4. For deep group trees, the **flattened group index** (Zanzibar calls its version Leopard) answers "is ann in any of these groups?" with set lookups instead of walking the tree.
5. **Writes** go to the tuple store; the changelog updates the index and invalidates nothing explicitly: because cache keys include the snapshot, old entries simply stop being asked for.

## 8. Deep dive: the check algorithm
> **In one line:** follow the rewrite rules top-down, OR across every way in, stop at the first yes, apply exclusion before granting, and cut cycles; checked against a bottom-up closure on 2,000 random worlds.
>
> **Picture:** the guard following the door list, then the team lists, then the floor's list, with a pencil mark on every list already being read so a loop of teams doesn't trap him.

```java
import java.util.*;

public class AuthzSim {                                                         // System Design Day 95: a Zanzibar-style check, checked against a bottom-up closure; fan-out; the new-enemy problem; the check cache
    static final Set<String> BUGS = new HashSet<>();
    static boolean bug(String b) { return BUGS.contains(b); }

    // ---------- the data: relation tuples "object#relation@subject", subject = user:x, user:* or group:g#member / folder:f ----------
    record Tuple(String object, String relation, String subject) {}
    static final class Store {
        final Map<String, List<String>> byObjRel = new HashMap<>(); int reads;  // "doc:d1#viewer" -> subjects; reads counts lookups
        final Map<String, Boolean> shared = new HashMap<>();                   // planted bug MEMOCUT only: sub-results shared between checks
        void add(String obj, String rel, String subj) { byObjRel.computeIfAbsent(obj + "#" + rel, k -> new ArrayList<>()).add(subj); }
        List<String> read(String obj, String rel) { reads++; return byObjRel.getOrDefault(obj + "#" + rel, List.of()); }
    }

    // ---------- the check: top-down, following the rewrite rules ----------
    //   group#member  = direct users  ∪  members of nested groups
    //   folder#viewer = direct (users, groups)  ∪  parent folder's viewers
    //   doc#editor    = direct editors  ∪  owner
    //   doc#viewer    = (direct viewers (users, groups, user:*)  ∪  editors  ∪  parent folder's viewers)  minus  banned
    static final class Checker {
        final Store s; final Deque<String> path = new ArrayDeque<>(); final Map<String, Boolean> memo;
        Checker(Store s) { this.s = s; memo = s.shared; }
        boolean check(String obj, String rel, String user) {
            String key = obj + "#" + rel;
            if (bug("MEMOCUT") && memo.containsKey(key + "@" + user)) return memo.get(key + "@" + user);
            if (!bug("NOCYCLE") && path.contains(key)) return false;               // a cycle: this branch can't add anything new
            path.push(key);
            try { boolean r = eval(obj, rel, user); if (bug("MEMOCUT")) memo.put(key + "@" + user, r); return r; } finally { path.pop(); }   // the bug also keeps results cut short by a cycle
        }
        boolean subjects(String obj, String rel, String user) {                     // direct subjects of obj#rel
            for (String sub : s.read(obj, rel)) {
                if (sub.equals("user:" + user)) return true;
                if (sub.equals("user:*") && !bug("NOWILDCARD")) return true;
                if (sub.startsWith("group:")) {
                    String g = sub.substring(0, sub.indexOf('#'));
                    if (bug("NESTONCE") && obj.startsWith("group:")) { if (s.read(g, "member").contains("user:" + user)) return true; }
                    else if (check(g, "member", user)) return true;
                }
            }
            return false;
        }
        boolean eval(String obj, String rel, String user) {
            if (obj.startsWith("group:")) return subjects(obj, "member", user);
            if (obj.startsWith("folder:")) {
                if (subjects(obj, "viewer", user)) return true;
                for (String p : s.read(obj, "parent")) if (bug("FOLDERONE") ? subjects(p, "viewer", user) : check(p, "viewer", user)) return true;
                return false;
            }
            switch (rel) {
                case "owner": return subjects(obj, "owner", user);
                case "editor": return subjects(obj, "editor", user) || (!bug("OWNERNOTEDITOR") && check(obj, "owner", user));
                default: {                                                              // viewer
                    boolean banned = !bug("BANIGNORED") && subjects(obj, "banned", user);
                    if (bug("BANDIRECTONLY")) {
                        if (subjects(obj, "viewer", user) && !banned) return true;
                        if (!bug("EDITORNOTVIEWER") && check(obj, "editor", user)) return true;
                        for (String p : s.read(obj, "parent")) if (check(p, "viewer", user)) return true;
                        return false;
                    }
                    if (banned) return false;                                           // exclusion wins over every way in
                    if (subjects(obj, "viewer", user)) return true;
                    if (!bug("EDITORNOTVIEWER") && check(obj, "editor", user)) return true;
                    if (!bug("NOPARENT")) for (String p : s.read(obj, "parent")) if (check(p, "viewer", user)) return true;
                    return false;
                }
            }
        }
    }

    // ---------- the reference: compute every set bottom-up until nothing changes ----------
    static Map<String, Set<String>> closure(Store s, List<String> users, int G, int F, int D) {
        Map<String, Set<String>> m = new HashMap<>();
        java.util.function.Function<String, Set<String>> direct = k -> {
            Set<String> out = new HashSet<>();
            for (String sub : s.byObjRel.getOrDefault(k, List.of())) {
                if (sub.equals("user:*")) out.addAll(users);
                else if (sub.startsWith("user:")) out.add(sub.substring(5));
                else out.addAll(m.getOrDefault(sub.substring(0, sub.indexOf('#')) + "#member", Set.of()));
            }
            return out;
        };
        boolean changed = true;
        while (changed) {
            changed = false;
            for (int g = 0; g < G; g++) { String k = "group:g" + g + "#member"; Set<String> n = direct.apply(k); if (!n.equals(m.getOrDefault(k, Set.of()))) { m.put(k, n); changed = true; } }
            for (int f = 0; f < F; f++) {
                String k = "folder:f" + f + "#viewer"; Set<String> n = direct.apply(k);
                for (String p : s.byObjRel.getOrDefault("folder:f" + f + "#parent", List.of())) n.addAll(m.getOrDefault(p + "#viewer", Set.of()));
                if (!n.equals(m.getOrDefault(k, Set.of()))) { m.put(k, n); changed = true; }
            }
        }
        for (int d = 0; d < D; d++) {
            String o = "doc:d" + d; Set<String> owner = direct.apply(o + "#owner"), editor = direct.apply(o + "#editor"); editor.addAll(owner);
            Set<String> viewer = direct.apply(o + "#viewer"); viewer.addAll(editor);
            for (String p : s.byObjRel.getOrDefault(o + "#parent", List.of())) viewer.addAll(m.getOrDefault(p + "#viewer", Set.of()));
            viewer.removeAll(direct.apply(o + "#banned"));
            m.put(o + "#owner", owner); m.put(o + "#editor", editor); m.put(o + "#viewer", viewer);
        }
        return m;
    }

    static final int U = 8, G = 6, F = 4, D = 4;
    static Store world(Random r) {
        Store s = new Store(); java.util.function.Supplier<String> who = () -> r.nextInt(3) == 0 ? "group:g" + r.nextInt(G) + "#member" : "user:u" + r.nextInt(U);
        for (int g = 0; g < G; g++) for (int i = r.nextInt(4); i > 0; i--) s.add("group:g" + g, "member", who.get());           // nested groups, cycles allowed
        for (int f = 1; f < F; f++) if (r.nextInt(3) > 0) s.add("folder:f" + f, "parent", "folder:f" + r.nextInt(f));             // a forest of folders
        for (int f = 0; f < F; f++) for (int i = r.nextInt(3); i > 0; i--) s.add("folder:f" + f, "viewer", who.get());
        for (int d = 0; d < D; d++) {
            String o = "doc:d" + d; s.add(o, "owner", "user:u" + r.nextInt(U));
            for (int i = r.nextInt(3); i > 0; i--) s.add(o, "editor", who.get());
            for (int i = r.nextInt(3); i > 0; i--) s.add(o, "viewer", r.nextInt(8) == 0 ? "user:*" : who.get());
            if (r.nextBoolean()) s.add(o, "parent", "folder:f" + r.nextInt(F));
            if (r.nextInt(3) == 0) s.add(o, "banned", who.get());
        }
        return s;
    }
    static String randomRun(long seed) {
        Store s = world(new Random(seed * 0x9E3779B97F4A7C15L)); List<String> users = new ArrayList<>(); for (int u = 0; u < U; u++) users.add("u" + u);
        Map<String, Set<String>> ref = closure(s, users, G, F, D);
        List<String[]> qs = new ArrayList<>();
        for (int g = 0; g < G; g++) qs.add(new String[]{"group:g" + g, "member"});
        for (int f = 0; f < F; f++) qs.add(new String[]{"folder:f" + f, "viewer"});
        for (int d = 0; d < D; d++) for (String rel : new String[]{"owner", "editor", "viewer"}) qs.add(new String[]{"doc:d" + d, rel});
        for (String[] q : qs) for (String u : users) {
            boolean got = new Checker(s).check(q[0], q[1], u), want = ref.getOrDefault(q[0] + "#" + q[1], Set.of()).contains(u);
            if (got != want) return q[0] + "#" + q[1] + "@" + u + " got " + got;
        }
        return null;
    }
    static int randomFailures() { int f = 0; for (int s = 0; s < 2_000; s++) { String e; try { e = randomRun(95_000 + s); } catch (Throwable x) { e = x.getClass().getSimpleName(); } if (e != null) f++; } return f; }

    // ---------- B: fan-out ----------
    static int[] fanout(int depth, int breadth) {
        Store s = new Store(); int[] next = {1}; List<String> leafUsers = new ArrayList<>(); Map<String, List<String>> parentOf = new HashMap<>();
        Deque<int[]> q = new ArrayDeque<>(); q.add(new int[]{0, 0});
        while (!q.isEmpty()) {
            int[] g = q.poll();
            if (g[1] == depth) { for (int i = 0; i < 2; i++) { String u = "u" + g[0] + "_" + i; s.add("group:g" + g[0], "member", "user:" + u); leafUsers.add(u); parentOf.put(u, List.of("g" + g[0])); } continue; }
            for (int c = 0; c < breadth; c++) { int id = next[0]++; s.add("group:g" + g[0], "member", "group:g" + id + "#member"); parentOf.put("g" + id, List.of("g" + g[0])); q.add(new int[]{id, g[1] + 1}); }
        }
        s.add("doc:d", "viewer", "group:g0#member");
        long memberReads = 0; for (String u : leafUsers) { s.reads = 0; if (!new Checker(s).check("doc:d", "viewer", u)) throw new AssertionError(); memberReads += s.reads; }
        s.reads = 0; if (new Checker(s).check("doc:d", "viewer", "stranger")) throw new AssertionError(); int strangerReads = s.reads;
        int indexEntries = 0; for (String u : leafUsers) { String x = parentOf.get(u).get(0); indexEntries++; while (parentOf.containsKey(x)) { x = parentOf.get(x).get(0); indexEntries++; } }
        return new int[]{next[0], leafUsers.size(), (int) Math.round(memberReads / (double) leafUsers.size()), strangerReads, indexEntries};
    }

    // ---------- C: the new-enemy problem ----------
    static long[] newEnemy(boolean tokens, long seed) {
        Random r = new Random(seed); long leaks = 0, waited = 0; double waitMs = 0; int N = 100_000;
        for (int i = 0; i < N; i++) {
            double tAcl = 0, tContent = r.nextDouble() * 50, tRead = tContent + r.nextDouble() * 100;        // remove Bob, then add the secret, then Bob reads (ms)
            double lag = -Math.log(1 - r.nextDouble()) * 30;                                                 // how far behind the replica that evaluates Bob's check is
            double snapshot = tRead - lag;                                                                   // the newest data that replica has applied
            if (tokens) { double token = tContent; if (snapshot < token) { waited++; waitMs += token - snapshot; snapshot = token; } }   // evaluate at least as new as the content's token
            if (snapshot < tAcl) leaks++;                                                                    // the removal isn't visible: Bob sees the secret
        }
        return new long[]{leaks, waited, Math.round(waitMs / Math.max(1, waited) * 10)};
    }

    // ---------- D: the check cache and snapshot rounding ----------
    static double cacheHit(double quantumMs, long seed) {
        Random r = new Random(seed); int keys = 50_000; double[] cdf = new double[keys]; double sum = 0;
        for (int k = 0; k < keys; k++) { sum += 1.0 / (k + 1); cdf[k] = sum; }
        Set<String> cache = new HashSet<>(); int hits = 0, N = 300_000; double t = 0;
        for (int i = 0; i < N; i++) {
            t += -Math.log(1 - r.nextDouble()) * 0.2;                                // 5,000 checks a second
            int k = Arrays.binarySearch(cdf, r.nextDouble() * sum); if (k < 0) k = -k - 1;
            long snap = quantumMs == 0 ? Double.doubleToLongBits(t) : (long) Math.floor(t / quantumMs);   // the snapshot the check is evaluated at
            if (!cache.add(k + "@" + snap)) hits++;
        }
        return 100.0 * hits / N;
    }

    // ---------- tests ----------
    interface T { boolean ok(); }
    static Store of(String... ts) { Store s = new Store(); for (String t : ts) { String[] p = t.split("[#@]"); s.add(p[0], p[1], p.length > 3 ? p[2] + "#" + p[3] : p[2]); } return s; }
    static boolean ck(Store s, String q, String u) { String[] p = q.split("#"); return new Checker(s).check(p[0], p[1], u); }
    static final T[] TESTS = {
        () -> ck(of("doc:d#viewer@user:ann"), "doc:d#viewer", "ann") && !ck(of("doc:d#viewer@user:ann"), "doc:d#viewer", "bob"),                         // 1: a direct tuple
        () -> ck(of("doc:d#owner@user:ann"), "doc:d#editor", "ann"),                                                                                      // 2: owner implies editor
        () -> ck(of("doc:d#editor@user:ann"), "doc:d#viewer", "ann"),                                                                                     // 3: editor implies viewer
        () -> ck(of("group:a#member@group:b#member", "group:b#member@group:c#member", "group:c#member@user:ann", "doc:d#viewer@group:a#member"), "doc:d#viewer", "ann"),   // 4: nested groups
        () -> !ck(of("group:a#member@group:b#member", "group:b#member@group:a#member", "doc:d#viewer@group:a#member"), "doc:d#viewer", "ann"),             // 5: a cycle ends
        () -> ck(of("folder:f1#parent@folder:f0", "folder:f2#parent@folder:f1", "folder:f0#viewer@user:ann", "doc:d#parent@folder:f2"), "doc:d#viewer", "ann"),          // 6: inherited through two folders
        () -> ck(of("doc:d#viewer@user:*"), "doc:d#viewer", "zed"),                                                                                       // 7: public
        () -> !ck(of("doc:d#viewer@user:*", "doc:d#banned@user:zed"), "doc:d#viewer", "zed"),                                                              // 8: banned beats public
        () -> !ck(of("doc:d#editor@user:ann", "doc:d#banned@user:ann"), "doc:d#viewer", "ann"),                                                            // 9: banned beats editor
        () -> { Store s = of("group:a#member@group:b#member", "group:a#member@group:c#member", "group:b#member@group:a#member", "group:c#member@user:ann");
                return ck(s, "group:a#member", "ann") && ck(s, "group:b#member", "ann"); },                                                             // 10: a cycle on the way doesn't hide a real path, in a later check either
    };
    static int tests() { int f = 0; for (T t : TESTS) { boolean ok; try { ok = t.ok(); } catch (Throwable e) { ok = false; } if (!ok) f++; } return f; }

    public static void main(String[] a) {
        System.out.println("== A. The check against a bottom-up closure ==");
        Store demo = of("group:eng#member@user:ann", "group:eng#member@group:interns#member", "group:interns#member@user:bob", "folder:plans#viewer@group:eng#member",
                        "doc:roadmap#parent@folder:plans", "doc:roadmap#owner@user:cat", "doc:roadmap#banned@user:bob");
        for (String u : new String[]{"ann", "bob", "cat", "dan"}) { demo.reads = 0; System.out.printf("  doc:roadmap#viewer@%s: %-5s (%d tuple reads)%n", u, ck(demo, "doc:roadmap#viewer", u), demo.reads); }
        System.out.println("  " + (TESTS.length - tests()) + "/" + TESTS.length + " tests pass");
        System.out.println("  real check: " + randomFailures() + " of 2,000 random worlds disagree with the closure (8 users, 6 groups with cycles allowed, 4 folders, 4 docs; every relation for every user)");
        String[] bugs = {"NOCYCLE", "MEMOCUT", "NESTONCE", "FOLDERONE", "NOPARENT", "OWNERNOTEDITOR", "EDITORNOTVIEWER", "NOWILDCARD", "BANIGNORED", "BANDIRECTONLY"};
        int caught = 0;
        for (String b : bugs) { BUGS.add(b); int tf = tests(), rf = randomFailures(); BUGS.clear(); if (tf > 0 || rf > 0) caught++; System.out.printf("  planted bug %-16s %2d tests failed, %,5d of 2,000 worlds%n", b, tf, rf); }
        System.out.println("  " + caught + "/" + bugs.length + " planted bugs caught");

        System.out.println("\n== B. Fan-out: one doc shared with a tree of nested groups (2 users in each bottom group) ==");
        for (int[] db : new int[][]{{1, 4}, {2, 4}, {3, 4}, {4, 4}, {3, 8}, {6, 2}}) {
            int[] f = fanout(db[0], db[1]);
            System.out.printf("  depth %d, breadth %d: %,6d groups, %,6d users | tuple reads per check: member %,5d on average, non-member %,6d | flattened index: %,6d entries, 2 reads per check%n", db[0], db[1], f[0], f[1], f[2], f[3], f[4]);
        }

        System.out.println("\n== C. The new-enemy problem: remove Bob, add a secret, Bob reads (100,000 trials, replica lag exponential, mean 30 ms) ==");
        long[] no = newEnemy(false, 951), yes = newEnemy(true, 951);
        System.out.printf("  without consistency tokens: Bob saw the secret in %,d of 100,000 (%.2f%%)%n", no[0], no[0] / 1000.0);
        System.out.printf("  with tokens (check at a snapshot at least as new as the content): %,d leaks; %,d checks (%.1f%%) had to wait or go to a fresher replica, %.1f ms on average when they did%n", yes[0], yes[1], yes[1] / 1000.0, yes[2] / 10.0);

        System.out.println("\n== D. Check cache: 300,000 checks at 5,000/s over 50,000 (doc, user) pairs, Zipf popularity ==");
        for (double q : new double[]{0, 100, 1_000, 5_000, 10_000}) System.out.printf("  snapshot rounded to %-8s cache hit rate %5.1f%% (answers up to that much out of date unless a token asks for newer)%n", q == 0 ? "exact:" : (q >= 1000 ? (int) (q / 1000) + " s:" : (int) q + " ms:"), cacheHit(q, 952));
    }
}
```

Real output (JDK 21):

```text
== A. The check against a bottom-up closure ==
  doc:roadmap#viewer@ann: true  (7 tuple reads)
  doc:roadmap#viewer@bob: false (1 tuple reads)
  doc:roadmap#viewer@cat: true  (4 tuple reads)
  doc:roadmap#viewer@dan: false (9 tuple reads)
  10/10 tests pass
  real check: 0 of 2,000 random worlds disagree with the closure (8 users, 6 groups with cycles allowed, 4 folders, 4 docs; every relation for every user)
  planted bug NOCYCLE           2 tests failed,   953 of 2,000 worlds
  planted bug MEMOCUT           1 tests failed,   107 of 2,000 worlds
  planted bug NESTONCE          2 tests failed,   541 of 2,000 worlds
  planted bug FOLDERONE         1 tests failed,   481 of 2,000 worlds
  planted bug NOPARENT          1 tests failed, 1,332 of 2,000 worlds
  planted bug OWNERNOTEDITOR    1 tests failed, 1,999 of 2,000 worlds
  planted bug EDITORNOTVIEWER   1 tests failed, 1,994 of 2,000 worlds
  planted bug NOWILDCARD        1 tests failed,   768 of 2,000 worlds
  planted bug BANIGNORED        2 tests failed, 1,009 of 2,000 worlds
  planted bug BANDIRECTONLY     1 tests failed,   774 of 2,000 worlds
  10/10 planted bugs caught

== B. Fan-out: one doc shared with a tree of nested groups (2 users in each bottom group) ==
  depth 1, breadth 4:      5 groups,      8 users | tuple reads per check: member     6 on average, non-member     10 | flattened index:     16 entries, 2 reads per check
  depth 2, breadth 4:     21 groups,     32 users | tuple reads per check: member    14 on average, non-member     26 | flattened index:     96 entries, 2 reads per check
  depth 3, breadth 4:     85 groups,    128 users | tuple reads per check: member    47 on average, non-member     90 | flattened index:    512 entries, 2 reads per check
  depth 4, breadth 4:    341 groups,    512 users | tuple reads per check: member   175 on average, non-member    346 | flattened index:  2,560 entries, 2 reads per check
  depth 3, breadth 8:    585 groups,  1,024 users | tuple reads per check: member   297 on average, non-member    590 | flattened index:  4,096 entries, 2 reads per check
  depth 6, breadth 2:    127 groups,    128 users | tuple reads per check: member    69 on average, non-member    132 | flattened index:    896 entries, 2 reads per check

== C. The new-enemy problem: remove Bob, add a secret, Bob reads (100,000 trials, replica lag exponential, mean 30 ms) ==
  without consistency tokens: Bob saw the secret in 14,167 of 100,000 (14.17%)
  with tokens (check at a snapshot at least as new as the content): 0 leaks; 28,947 checks (28.9%) had to wait or go to a fresher replica, 30.1 ms on average when they did

== D. Check cache: 300,000 checks at 5,000/s over 50,000 (doc, user) pairs, Zipf popularity ==
  snapshot rounded to exact:   cache hit rate   0.0% (answers up to that much out of date unless a token asks for newer)
  snapshot rounded to 100 ms:  cache hit rate  34.5% (answers up to that much out of date unless a token asks for newer)
  snapshot rounded to 1 s:     cache hit rate  54.7% (answers up to that much out of date unless a token asks for newer)
  snapshot rounded to 5 s:     cache hit rate  68.7% (answers up to that much out of date unless a token asks for newer)
  snapshot rounded to 10 s:    cache hit rate  74.5% (answers up to that much out of date unless a token asks for newer)
```

**Part A:**
- **The demo:** ann views `doc:roadmap` because she's in `group:eng`, which is a viewer of `folder:plans`, the document's parent (7 tuple reads). bob is in `group:interns`, which is inside `eng`, but he's **banned** on the document, so the first read (the banned list) decides (1 read). cat is the owner, which implies editor, which implies viewer (4 reads). dan is nobody: 9 reads to be sure.
- **The rules each planted bug breaks:**
  - **Cycles (NOCYCLE):** group data can contain cycles (`a` contains `b`, `b` contains `a`); without the "already on this path" check the search recurses until `StackOverflowError` (953 worlds).
  - **Sharing cut results (MEMOCUT):** a sub-result computed while a cycle was cut short can be wrongly `false`; sharing it with later checks makes them wrong (107 worlds). Real caches either don't store results that hit a cut or key them so they're not reused.
  - **Nesting, folders, parents (NESTONCE, FOLDERONE, NOPARENT):** following only one level of groups or folders, or not inheriting from the parent folder at all.
  - **Implications (OWNERNOTEDITOR, EDITORNOTVIEWER):** the rewrites that make roles nest; nearly every world notices.
  - **Public and banned (NOWILDCARD, BANIGNORED, BANDIRECTONLY):** `user:*` must count; exclusion must apply to **every** way in (the direct list, editors, folders), not only the direct viewer list.
- **Why exclusion is checked first here:** with `(A ∪ B ∪ C) − banned`, checking `banned` once and returning `false` is the same as subtracting it from the union, and it's usually cheaper. Exclusion is not monotone, so it must not sit *inside* a cycle; real systems restrict where it can appear.

## 9. Deep dive: making checks fast
> **In one line:** cache sub-results keyed by snapshot, round snapshots so many requests share keys, merge identical in-flight requests, read sibling branches in parallel, and flatten deep groups.
>
> **Picture:** guards sharing a notebook of answers dated by the ledger's version.

- **Part D:** with exact timestamps no two checks share a snapshot, so the cache never hits; rounding to 1 s gave 54.7% hits and to 10 s 74.5%, in this workload. The price is staleness up to the quantum, which tokens bound where it matters (section 12).
- **Request hedging:** send a slow tuple read to a second replica after a delay (the p95 latency, say) and use the first answer; cuts tail latency at a small cost in extra reads.
- **Hot spots:** a group shared by millions of documents (`group:all-employees`) is read by everyone; its sub-results are cached on the server that owns them, and very hot tuple lists can be kept in memory.
- **Lookup ("show me my documents"):** checking every document is impossible; use the reverse index (subject → objects) plus the flattened group index, then filter with checks.

## 10. Deep dive: fan-out and the flattened group index
> **In one line:** the number of tuple reads grows with the size of the group tree; a precomputed "user → all groups" index turns that into a set intersection.
>
> **Picture:** walking down the whole org chart to find one person, against looking them up in a phone book that lists every team they belong to.

- **Part B:** the member's average reads roughly double with each level at breadth 4 (6, 14, 47, 175), and a stranger's check reads every group (346 at depth 4). At 0.5 ms per storage round trip and depth 4, even with siblings in parallel, that's several round trips and hundreds of reads per check.
- **The index:** for each user, every group they're in, directly or through nesting (2,560 entries for 512 users at depth 4: each user is in 5 groups). A check becomes "does the document's list of groups intersect the user's set?": 2 reads.
- **Keeping it fresh:** the index is built from a snapshot and then updated from the changelog in commit order; it answers at its own timestamp, so the check server uses it only when that timestamp is new enough for the request.
- **Cost:** a change to a big group's membership (adding a subgroup with 10,000 people) updates 10,000 index entries; the index trades write work for read speed, which is right when checks outnumber membership changes by orders of magnitude.

## 11. Deep dive: the flattened index, timed
> **In one line:** the same answers, but set lookups instead of a recursive walk.
>
> **Picture:** the phone book against the org chart walk, with a stopwatch.

```java
import java.util.*;

public class AuthzBench {                                                       // System Design Day 95, timed: a recursive check against a flattened group index
    public static void main(String[] a) {
        int depth = 4, breadth = 4; AuthzSim.Store s = new AuthzSim.Store(); List<String> users = new ArrayList<>(); Map<String, Set<String>> groupsOf = new HashMap<>();
        Map<Integer, Integer> parent = new HashMap<>(); int next = 1; Deque<int[]> q = new ArrayDeque<>(); q.add(new int[]{0, 0});
        while (!q.isEmpty()) {
            int[] g = q.poll();
            if (g[1] == depth) { for (int i = 0; i < 2; i++) { String u = "u" + g[0] + "_" + i; s.add("group:g" + g[0], "member", "user:" + u); users.add(u);
                Set<String> gs = new HashSet<>(); for (Integer x = g[0]; x != null; x = parent.get(x)) gs.add("group:g" + x); groupsOf.put(u, gs); } continue; }
            for (int c = 0; c < breadth; c++) { int id = next++; s.add("group:g" + g[0], "member", "group:g" + id + "#member"); parent.put(id, g[0]); q.add(new int[]{id, g[1] + 1}); }
        }
        s.add("doc:d", "viewer", "group:g0#member");
        List<String> ask = new ArrayList<>(); Random r = new Random(953); for (int i = 0; i < 20_000; i++) ask.add(r.nextBoolean() ? users.get(r.nextInt(users.size())) : "stranger" + i);
        long yes = 0, t0;
        for (int rep = 0; rep < 3; rep++) { yes = 0; for (String u : ask) if (new AuthzSim.Checker(s).check("doc:d", "viewer", u)) yes++; }   // warm-up
        t0 = System.nanoTime(); long yes1 = 0; for (int rep = 0; rep < 5; rep++) for (String u : ask) if (new AuthzSim.Checker(s).check("doc:d", "viewer", u)) yes1++;
        double rec = 100_000 / ((System.nanoTime() - t0) / 1e9);
        java.util.function.Predicate<String> flat = u -> { for (String sub : s.byObjRel.get("doc:d#viewer")) { if (sub.equals("user:" + u)) return true;
            if (sub.startsWith("group:") && groupsOf.getOrDefault(u, Set.of()).contains(sub.substring(0, sub.indexOf('#')))) return true; } return false; };
        for (int rep = 0; rep < 3; rep++) for (String u : ask) flat.test(u);
        t0 = System.nanoTime(); long yes2 = 0; for (int rep = 0; rep < 5; rep++) for (String u : ask) if (flat.test(u)) yes2++;
        double fl = 100_000 / ((System.nanoTime() - t0) / 1e9);
        if (yes1 != yes2 || yes1 != 5 * yes) throw new AssertionError("answers differ");
        System.out.printf("== One doc shared with 341 nested groups (depth 4, breadth 4), 512 members; 100,000 checks, half members, half strangers ==%n");
        System.out.printf("  recursive check (tuple lists in memory): %,.0f checks/s | flattened group index: %,.0f checks/s | same answers (%,d allowed)%n", rec, fl, yes1);
    }
}
```

Real output (JDK 21):

```text
== One doc shared with 341 nested groups (depth 4, breadth 4), 512 members; 100,000 checks, half members, half strangers ==
  recursive check (tuple lists in memory): 35,069 checks/s | flattened group index: 11,052,418 checks/s | same answers (50,560 allowed)
```

- **Reading it (ranges over 7 runs):** the recursive check ran 35–39 thousand checks a second and the flattened index 8.2–11.1 million (216–316 times faster), with the same 50,560 allowed answers.
- Both had every tuple in memory. In a real deployment each recursive read can be a storage round trip, so the real gap is far larger; my recursive check also keeps its path in an `ArrayDeque` searched linearly and builds strings, which a production check wouldn't.

## 12. Deep dive: the new-enemy problem and consistency tokens
> **In one line:** order matters: if the removal of Bob happened before the secret was added, Bob's check for that content must see the removal; tokens make the check use a snapshot at least as new as the content.
>
> **Picture:** the guard must not use yesterday's door list for a room that was redecorated this morning.

- **Part C:** without tokens, 14.17% of Bob's reads leaked, because the replica checking him hadn't applied the removal yet. With tokens, 0 leaks; 28.9% of checks had to wait or move to a fresher replica, about 30 ms on average when they did (with exponential lag, the remaining wait has the same mean as the lag itself).
- **The two cases from the Zanzibar paper (as I know it):**
  - **Neglecting ACL update order:** Alice removes Bob from a folder's ACL, then asks Charlie to move new documents into the folder. If the two ACL changes are seen out of order, Bob can see the new documents.
  - **Misapplying an old ACL to new content:** Alice removes Bob from a document's ACL, then asks Charlie to add new content to it. If Bob's check is evaluated at a snapshot from before the removal, Bob sees the new content. Part C models this second case.
- **How tokens work:** the content service asks for a token when it writes content; the token encodes a commit timestamp at least as new as every ACL change before it (Spanner's TrueTime gives commit timestamps that respect real-time order). A check with that token is evaluated at a snapshot no older. Without a token, the server may use any recent "safe" snapshot, which is what makes caching work.
- **Cost:** only checks that need freshness pay; most checks use the default snapshot and hit the cache.

## 13. Failures
> **In one line:** fail closed, keep serving from replicas and caches, and protect the store from stampedes.
>
> **Picture:** what the guard does when the ledger room is closed.

1. **The store is slow or a region is down:** serve checks from replicas at a slightly older snapshot (still bounded by tokens); hedge reads.
2. **The authz service is down:** callers must **deny** by default (fail closed); products may keep a very short local cache of recent "allow" answers for read-only paths, by explicit choice.
3. **A cache server dies:** consistent hashing moves its keys to neighbours; a burst of misses hits the store; merging identical requests limits the stampede.
4. **The changelog consumer for the index falls behind:** the index's timestamp ages; checks needing fresher data fall back to the recursive path.
5. **A bad namespace configuration** (e.g. removing `editor` from `viewer`): version and test configurations like code, with dry runs that compare old and new answers on sampled checks before rollout.
6. **A huge write** (sharing a folder with 100,000 people through a group, rather than 100,000 tuples): prefer groups; cap tuples per write.

## 14. Java built-ins used today, explained
> **In one line:** maps of lists for tuples, a deque as the search path, sets for closures and the index, `Random` for the worlds, and a binary search over a cumulative sum for Zipf.
>
> **Picture:** the tools on the guard's desk.

| Built-in | What it does here | Cost | Note |
|---|---|---|---|
| `HashMap<String, List<String>>` | tuples by `object#relation` | O(1) per read | the in-memory stand-in for the primary key |
| `ArrayDeque<String>` with `push`/`pop`/`contains` | the current search path, for cycle detection | `contains` is O(depth) | a `HashSet` beside it makes it O(1) |
| `HashSet<String>` + `equals` | closure sets, the flattened index, cache keys | O(1) average | `Set.equals` compares contents: the fixpoint's "nothing changed" test |
| `computeIfAbsent(k, x -> new ArrayList<>())` | append a tuple to its list | O(1) | |
| `Arrays.binarySearch(cdf, x)` | pick a Zipf key from a cumulative sum | O(log n) | returns `-(insertion point) - 1` when not found |
| `-Math.log(1 - r.nextDouble()) * mean` | an exponential random number (lag, arrival gaps) | O(1) | `1 - x` avoids `log(0)` |
| `Random(seed * 0x9E3779B97F4A7C15L)` | spreads consecutive seeds | O(1) | consecutive seeds give correlated first values (L95's lesson) |

## 15. Common mistakes
> **In one line:** ACLs copied into every product, stale checks after removal, unbounded walks, and exclusion in the wrong place.
>
> **Picture:** the classic ways the guard lets the wrong person in.

- Each product keeping its own ACL copy with its own meaning of "viewer": inconsistent answers and no way to share across products.
- Checking at "latest" for everything (no cache can help) or at "any" for everything (new-enemy leaks).
- No cycle handling in group expansion (section 8, NOCYCLE).
- Caching sub-results that were cut short by a cycle and reusing them (MEMOCUT).
- Applying `banned` only to the direct viewer list (BANDIRECTONLY): banned editors and folder viewers still get in.
- Listing a user's documents by running `check` on every document.
- Failing open when the authz service times out.

## 16. Every-corner checklist
> **In one line:** the data shapes and timings that change the answer.
>
> **Picture:** the corners of the building.

- [ ] Direct user, group member, nested groups 3+ deep, cycles in groups.
- [ ] Owner ⊂ editor ⊂ viewer; inheritance through 2+ folders.
- [ ] `user:*` and a banned user on the same document; banned via a group.
- [ ] A user who is both banned and the owner (exclusion wins in this model; decide explicitly).
- [ ] Removal followed by content change (tokens); content without a token (default snapshot).
- [ ] A group used by millions of documents (hot key); a group with millions of members (huge index updates).
- [ ] Empty results for lookup; paging through lookup results.

## 17. Interview questions with answers
> **In one line:** short answers you can say out loud.
>
> **Picture:** the whiteboard.

1. **How do you model permissions?** As relation tuples `object#relation@subject` plus per-type rewrite rules (owner ⊂ editor ⊂ viewer, inherit from parent). Groups are just objects with a `member` relation.
2. **How does a check work?** Top-down: read the tuple list for `object#relation`, test the user directly, recurse into usersets (groups, parent folders) and rewrites, OR the results, stop at the first yes, cut cycles, apply exclusion.
3. **What's the new-enemy problem and how do you fix it?** A removed user sees new content because the check used a snapshot from before the removal. Content writes get a consistency token; checks for that content use a snapshot at least that new.
4. **How do you make it fast?** Cache sub-results keyed by snapshot, round snapshots so requests share them, consistent hashing so one server owns each sub-problem, merge duplicate requests, hedge slow reads, and a flattened group index for deep nesting.
5. **How do you list a user's documents?** A reverse index from subjects to objects, combined with the user's flattened groups; filter with checks; page.
6. **Why not put roles in the JWT?** Fine for a few coarse roles; impossible for per-document sharing (millions of objects) and it goes stale until the token expires.
7. **How do you shard?** Tuples by object id; sub-result caches by consistent hashing of the sub-problem; the flattened index by user.
8. **What happens on a timeout?** Deny (fail closed), with hedged reads to make timeouts rare.
9. **RBAC vs ReBAC vs ABAC?** RBAC is ReBAC with one level (user → role → permission); ReBAC follows arbitrary relations (folders, groups); ABAC evaluates attributes (time, location) and is often combined with ReBAC as conditions.
10. **How do you change the rules safely?** Version namespace configurations, replay sampled checks against old and new rules, and roll out gradually.

## 18. Scenario-based questions
> **In one line:** symptoms and what they point to.
>
> **Picture:** the pager.

1. **"A user removed from a shared folder could still open a document added after the removal."** New-enemy: the document's content isn't carrying a token, or checks ignore it.
2. **"Checks for one big customer take 200 ms."** Deeply nested groups; turn on the flattened index for those groups, or flatten at write time.
3. **"The authz cluster melts every morning at 9."** Cache keys don't share snapshots (exact timestamps) or a hot group's sub-result isn't owned by one server; round snapshots, use consistent hashing and request merging.
4. **"Some checks never return."** A cycle in group data and no cycle detection (section 8).
5. **"Banned users can still see documents through a shared folder."** Exclusion applied only to direct viewers (BANDIRECTONLY).
6. **"Search results show documents the user can't open."** The search index's ACL copy is stale; filter results with checks, or feed the search index from `Watch`.

## 19. Practice tasks and quick revision
> **In one line:** do the practice set, then read the summary.

- **Practice:** [day-95-practice-problems.md](day-95-practice-problems.md): estimates (A1–A3), design changes (B1–B3) and six Java problems (C1–C6) on nested groups with cycles, rewrites, exclusion, expand, choosing a snapshot for a token, and cache hits with snapshot rounding.
- **Quick revision:**
  - Tuples `object#relation@subject`; usersets `group:g#member`; rewrites per type.
  - Check = top-down OR with cycle cuts and exclusion; tested against a bottom-up closure.
  - New enemy: content carries a token; the check uses a snapshot at least that new (seeded model: 14.17% leaks without, 0 with).
  - Speed: snapshot-keyed sub-result cache, rounding (1 s → 54.7% hits here), consistent hashing, hedging, flattened group index (2 reads instead of hundreds).
  - Fail closed.
