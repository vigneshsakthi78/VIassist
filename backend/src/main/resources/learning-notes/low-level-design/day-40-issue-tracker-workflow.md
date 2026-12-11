# Day 40: Design an Issue Tracker with Configurable Workflows (like Jira: issues and sub-tasks; a workflow kept as data, with states, named transitions, allowed roles and required fields; a resolution set on close and cleared on reopen; "four eyes" so nobody approves their own work; sub-tasks that block closing the parent; an SLA clock that pauses while waiting for the customer; history; watchers told about every change except the person who made it; optimistic versions so a stale screen can't overwrite a newer change; an if/else model on 2,000 random runs; 8 threads letting two moves out of OPEN both "win" up to 38,038 times a round with check-then-write; and 8 mutants)

**Goal:** design the core of an issue tracker the way LLD rounds ask for it ("design Jira", "design a ticketing system with a workflow engine"): the **workflow as configuration** instead of `if` statements spread through the code, **guards** that decide whether a transition may happen (role, fields, sub-tasks, four eyes), **effects** that run when it does (resolution, assignee, history, notifications), a **clock** for SLAs and **versions** for concurrent edits. Proved with 12 tests (including 2,000 random runs against an independently written model) and 8 mutants.

**Run:** `java IssueTrackerLld.java` on JDK 21 (a second or two, mostly the random runs; the time varies by machine). **Practice set:** [Day 40 practice problems](day-40-practice-problems.md). Related: [Day 12 vending machine](day-12-vending-machine.md) and [Day 18 ATM](day-18-atm.md) (state machines), [Day 30 notification service](day-30-notification-service.md), [Day 34 Q&A site](day-34-qa-site-stack-overflow.md) (roles and permissions) and [Day 5 concurrency](day-05-concurrency-in-lld.md).

**How this was verified:** the full program below was compiled and run with JDK 21 on 6 Dec 2026; its real output is pasted under it (it was also run 6 more times with identical output, the same md5 each time: 12/12 tests passed, all 8 mutants killed). Times are plain minute numbers, not the real clock, so every run is the same. The `TransitionRace` program in §10 was run too; its counts **change every run**. How Jira itself stores workflows, validators and post-functions is described **as I know it, not run here**.

**Two things learned while building it:**
- **A hand-written test found a real bug that 2,000 random runs had missed.** `slaMinutes(id, now)` summed every state segment, even ones after `now`, so asking "what was the SLA at minute 100?" for an issue closed at minute 320 returned 80 instead of 50. The random runs only ever asked about the latest time. The segments are now clipped at `now`, and the random runs also ask about a time in the past.
- **Every mutant was also caught by the random runs alone**, from 15 runs of 2,000 (`SelfApprove`: it needs the lead to be the assignee of an issue that is in review, the only case where four eyes matters) to 1,385 (`NotifyActor`). One mutant (`AnyRole`) first "died" only because a later step in a test threw an exception; that test now wraps its follow-up steps, so the mutant fails 3 tests cleanly.

---

## 1. Words you need today
> **In one line:** the vocabulary of ticket workflows.
>
> **Picture:** a board with columns (To do, Doing, Done) and rules about who may move a card and when.

| Word | Meaning |
|---|---|
| Issue (ticket) | one unit of work: title, reporter, assignee, state, fields |
| Sub-task | an issue under a parent issue; here only one level deep |
| Workflow | the states an issue can be in and the transitions between them |
| State (status) | OPEN, IN_PROGRESS, WAITING_CUSTOMER, IN_REVIEW, DONE, REJECTED |
| Terminal state | a state that closes the issue: DONE or REJECTED |
| Transition | a named move such as `start` or `approve`: from-states, to-state, rules |
| Guard (condition, validator) | a check that must pass before a transition: role, required field, open sub-tasks, four eyes |
| Effect (post-function) | something done after a transition: set resolution, auto-assign, history, notify |
| Resolution | why a closed issue is closed: FIXED, WONT_DO; empty while open |
| Four eyes | a second person must approve; the assignee can't approve their own work |
| SLA clock | minutes an issue spent in states that count (not while waiting for the customer, not after closing) |
| Watcher | a user who asked to be told about changes |
| Outbox | the list of notifications produced, sent later by a separate service |
| Optimistic version | a number that goes up on every change; a write that names an old version is refused |
| Role | REPORTER, DEV, LEAD; each transition lists which roles may use it |

## 2. Requirements
> **In one line:** what the interviewer usually expects, and what to leave out.
>
> **Picture:** the admin page where a team edits its workflow.

**Functional:**
- Create issues and one level of sub-tasks; a sub-task can't be created under a closed parent or under another sub-task.
- A workflow made of named transitions, each with from-states, a to-state, allowed roles and required fields; changing the workflow must not need code changes.
- Required fields of two kinds: **"needed now"** (a comment must be typed in this transition) and **"needed anywhere"** (a fix version may already be on the issue).
- Closing (DONE or REJECTED) is blocked while any sub-task is open.
- Approve sets resolution FIXED, reject sets WONT_DO, reopen clears it. The assignee can't approve their own issue.
- `start` assigns the person starting if nobody is assigned, and keeps an existing assignee.
- Assign rules: a lead can assign any developer or lead; a developer only themselves; reporters can't be assignees.
- History of every transition; notifications to reporter, assignee and watchers, de-duplicated, never to the actor.
- SLA minutes as of any time; paused in WAITING_CUSTOMER and stopped when closed.
- Optimistic versions on writes.

**Non-functional:** clear errors in a fixed order (unknown issue, stale version, no such transition from this state, role, fields, sub-tasks, four eyes), so the UI can show the first problem; the same answers whatever order unrelated issues were created in; safe when two people move the same issue at once.

**Out of scope (say so):** a workflow editor UI, custom field types, boards, sprints, search (JQL), permissions per project, email sending, comments threads and attachments.

## 3. Entities and responsibilities
> **In one line:** a small set of classes, each owning one thing.
>
> **Picture:** the rule book, the card, and the clerk who moves cards.

| Class | Owns | Doesn't own |
|---|---|---|
| `Transition` (record) | name, from-states, to-state, roles, needNow, needAny, resolution effect | when it is used |
| `Workflow` (record) | the transitions by name; `standard()` builds the default one | issues |
| `Issue` | id, reporter, parent, sub-tasks, state, assignee, resolution, fields, watchers, version, history, state-change times | rules |
| `Tracker` | issues, users' roles, the outbox, the clock; enforces guards in a fixed order and runs effects | the workflow's content |
| `Model` (tests only) | the same rules as hand-written `if/else` per transition name, and an SLA counted minute by minute | anything in production |

## 4. Class diagram and the data flow
> **In one line:** the tracker reads the workflow, checks the guards, changes the issue, then writes history and the outbox.
>
> **Picture:** a clerk with a rule book: check the rules top to bottom, stamp the card, write it in the ledger, put letters in the outbox.

```text
Workflow ──has many──► Transition(name, from, to, roles, needNow, needAny, resolution)
   ▲
   │ reads
Tracker ──owns──► Issue ──has──► sub-task ids, watchers, fields, history, changes[(minute, state)]
   │                 ▲
   │ appends         │ parent id
   ▼
Outbox (List<String>)         hooks: canUse, checkRequired, subtasksBlockClose, fourEyes,
                                     reopenClearsResolution, slaCounts, autoAssign, notifyActor

transition(id, actor, name, input, now, expectedVersion):
  issue? -> version? -> transition from this state? -> role? -> fields? -> sub-tasks? -> four eyes?
  -> state, version+1, fields, resolution, auto-assign -> history, state-change time -> outbox
```

## 5. APIs
> **In one line:** a handful of methods; every write takes the time, and transitions take the version the user saw.
>
> **Picture:** the clerk's counter: forms in, stamped cards out.

```java
String create(String reporter, String title, String parentIdOrNull, long now)      // "ISS-1"
void   watch(String id, String user)
void   setField(String id, String by, String key, String value, long now)         // DEV or LEAD; version+1
void   assign(String id, String by, String to, long now)                          // version+1
State  transition(String id, String actor, String name, Map<String,String> input, long now, long expectedVersion) // -1 = don't check
long   slaMinutes(String id, long now)
String view(String id)                                                             // "ISS-1 IN_REVIEW assignee=raj res=- v4 subs=[ISS-2]"
```

Errors are `IllegalStateException` with a message the UI can show (`not allowed`, `missing field comment`, `open subtasks`, `stale version 1 (now 2)` …).

## 6. The key design decisions
> **In one line:** keep the workflow as data, check guards in one place and in a fixed order, and record time per state change.
>
> **Picture:** one rule book everyone reads, instead of rules scribbled on every desk.

1. **Workflow as data.** Adding a state `QA` or letting reporters `approve` is a change to `Workflow.standard()` (or a config file), not to `Tracker`. The tracker only knows the generic guards and effects.
2. **Two kinds of required fields.** "Needed now" stops an old comment from satisfying "ask the customer"; "needed anywhere" lets a fix version set earlier count. The test in the output covers both.
3. **Guards in a fixed order.** The first failing guard is reported; tests and the model rely on that order.
4. **Close means terminal.** Sub-tasks block any move into DONE **or** REJECTED; both DONE and REJECTED sub-tasks count as closed.
5. **Resolution is an effect of the transition,** not a field anyone can edit, so a reopened issue can't keep "FIXED".
6. **Store state-change times, compute SLA on demand.** The SLA rule (which states count) is a hook; a query "as of" any time clips the segments at that time.
7. **Notifications go to an outbox,** not straight to email, so a slow mail server never blocks a transition, and the outbox can be retried (Day 30).
8. **Optimistic versions** instead of locks for the UI: the screen sends the version it showed; a newer change makes the write fail with a clear message.

## 7. The full program
> **In one line:** the whole design, a demo, 12 tests and 8 mutants in one file.
>
> **Picture:** the working tracker.

```java
import java.util.*; import java.util.concurrent.Callable;

// LLD: a Jira-like issue tracker with a configurable workflow.
// The workflow is data (states, transitions, roles, required fields); the tracker enforces it,
// keeps history, an SLA clock that pauses while waiting for the customer, sub-task rules,
// optimistic versions and watcher notifications. Times are minutes since the start of the demo.
public class IssueTrackerLld {
    enum Role { REPORTER, DEV, LEAD }
    enum State { OPEN, IN_PROGRESS, WAITING_CUSTOMER, IN_REVIEW, DONE, REJECTED; boolean terminal() { return this == DONE || this == REJECTED; } }
    record Transition(String name, Set<State> from, State to, Set<Role> roles, List<String> needNow, List<String> needAny, String resolution) {}
    record Workflow(Map<String, Transition> byName) {
        static Workflow standard() {
            Map<String, Transition> m = new LinkedHashMap<>();
            Set<Role> devs = EnumSet.of(Role.DEV, Role.LEAD), lead = EnumSet.of(Role.LEAD);
            m.put("start", new Transition("start", EnumSet.of(State.OPEN), State.IN_PROGRESS, devs, List.of(), List.of(), null));
            m.put("askCustomer", new Transition("askCustomer", EnumSet.of(State.IN_PROGRESS), State.WAITING_CUSTOMER, devs, List.of("comment"), List.of(), null));
            m.put("customerReplied", new Transition("customerReplied", EnumSet.of(State.WAITING_CUSTOMER), State.IN_PROGRESS, EnumSet.allOf(Role.class), List.of("comment"), List.of(), null));
            m.put("review", new Transition("review", EnumSet.of(State.IN_PROGRESS), State.IN_REVIEW, devs, List.of(), List.of("fixVersion"), null));
            m.put("approve", new Transition("approve", EnumSet.of(State.IN_REVIEW), State.DONE, lead, List.of(), List.of(), "FIXED"));
            m.put("sendBack", new Transition("sendBack", EnumSet.of(State.IN_REVIEW), State.IN_PROGRESS, lead, List.of("comment"), List.of(), null));
            m.put("reject", new Transition("reject", EnumSet.of(State.OPEN, State.IN_PROGRESS), State.REJECTED, lead, List.of("comment"), List.of(), "WONT_DO"));
            m.put("reopen", new Transition("reopen", EnumSet.of(State.DONE, State.REJECTED), State.OPEN, EnumSet.of(Role.REPORTER, Role.LEAD), List.of(), List.of(), "CLEAR"));
            return new Workflow(Collections.unmodifiableMap(m));
        }
    }
    static final class Issue {
        final String id, title, reporter, parent; final long created; final List<String> subtasks = new ArrayList<>();
        State state = State.OPEN; String assignee, resolution; long version = 1;
        final Map<String, String> fields = new TreeMap<>(); final Set<String> watchers = new TreeSet<>();
        final List<String> history = new ArrayList<>(); final List<long[]> changes = new ArrayList<>();   // {minute, state ordinal}
        Issue(String id, String title, String reporter, String parent, long now) { this.id = id; this.title = title; this.reporter = reporter; this.parent = parent; created = now; changes.add(new long[]{now, State.OPEN.ordinal()}); }
    }

    static class Tracker {
        final Workflow wf; final Map<String, Role> roles; final Map<String, Issue> issues = new LinkedHashMap<>(); final List<String> outbox = new ArrayList<>(); int next = 1; long clock = 0;
        Tracker(Workflow wf, Map<String, Role> roles) { this.wf = wf; this.roles = roles; }

        // ---- hooks: one business rule each (the tests' mutants override them) ----
        boolean canUse(Transition t, Role r) { return t.roles().contains(r); }
        boolean checkRequired() { return true; }
        boolean subtasksBlockClose() { return true; }
        boolean fourEyes() { return true; }
        boolean reopenClearsResolution() { return true; }
        boolean slaCounts(State s) { return s != State.WAITING_CUSTOMER && !s.terminal(); }
        String autoAssign(String current, String actor) { return current == null ? actor : current; }
        boolean notifyActor() { return false; }

        Issue get(String id) { Issue i = issues.get(id); if (i == null) throw new IllegalStateException("no issue " + id); return i; }
        Role role(String u) { Role r = roles.get(u); if (r == null) throw new IllegalStateException("unknown user " + u); return r; }
        void tick(long now) { if (now < clock) throw new IllegalArgumentException("time went backwards"); clock = now; }

        String create(String reporter, String title, String parentId, long now) {
            tick(now); role(reporter);
            if (parentId != null) {
                Issue p = get(parentId);
                if (p.parent != null) throw new IllegalStateException("subtask of a subtask");
                if (p.state.terminal()) throw new IllegalStateException("parent closed");
            }
            String id = "ISS-" + next++; Issue i = new Issue(id, title, reporter, parentId, now); issues.put(id, i);
            if (parentId != null) issues.get(parentId).subtasks.add(id);
            return id;
        }
        void watch(String id, String user) { role(user); get(id).watchers.add(user); }
        void setField(String id, String by, String key, String value, long now) {
            tick(now); Issue i = get(id); if (role(by) == Role.REPORTER) throw new IllegalStateException("not allowed");
            i.fields.put(key, value); i.version++;
        }
        void assign(String id, String by, String to, long now) {
            tick(now); Issue i = get(id); Role r = role(by);
            if (r == Role.REPORTER || (r == Role.DEV && !to.equals(by))) throw new IllegalStateException("not allowed");
            if (role(to) == Role.REPORTER) throw new IllegalStateException("not assignable");
            i.assignee = to; i.version++;
        }
        // expectedVersion -1 means "don't check" (a script); a UI always sends the version it showed
        State transition(String id, String actor, String name, Map<String, String> input, long now, long expectedVersion) {
            tick(now); Issue i = get(id); Role r = role(actor);
            if (expectedVersion >= 0 && expectedVersion != i.version) throw new IllegalStateException("stale version " + expectedVersion + " (now " + i.version + ")");
            Transition t = wf.byName().get(name);
            if (t == null || !t.from().contains(i.state)) throw new IllegalStateException("no transition '" + name + "' from " + i.state);
            if (!canUse(t, r)) throw new IllegalStateException("not allowed");
            if (checkRequired()) {
                for (String f : t.needNow()) if (blank(input.get(f))) throw new IllegalStateException("missing field " + f);
                for (String f : t.needAny()) if (blank(input.get(f)) && blank(i.fields.get(f))) throw new IllegalStateException("missing field " + f);
            }
            if (t.to().terminal() && subtasksBlockClose())
                for (String s : i.subtasks) if (!issues.get(s).state.terminal()) throw new IllegalStateException("open subtasks");
            if (t.name().equals("approve") && fourEyes() && actor.equals(i.assignee)) throw new IllegalStateException("four eyes: the assignee can't approve");
            State from = i.state; i.state = t.to(); i.version++; i.fields.putAll(input);
            if ("CLEAR".equals(t.resolution())) { if (reopenClearsResolution()) i.resolution = null; } else if (t.resolution() != null) i.resolution = t.resolution();
            if (t.name().equals("start")) i.assignee = autoAssign(i.assignee, actor);
            i.history.add(now + ":" + actor + ":" + from + ">" + t.to()); i.changes.add(new long[]{now, t.to().ordinal()});
            Set<String> to = new TreeSet<>(i.watchers); to.add(i.reporter); if (i.assignee != null) to.add(i.assignee); if (!notifyActor()) to.remove(actor);
            for (String u : to) outbox.add(u + "<-" + id + " " + from + ">" + t.to() + " by " + actor);
            return i.state;
        }
        long slaMinutes(String id, long now) {
            Issue i = get(id); long total = 0;
            for (int k = 0; k < i.changes.size(); k++) {
                long s = i.changes.get(k)[0], e = Math.min(now, k + 1 < i.changes.size() ? i.changes.get(k + 1)[0] : now);   // clip at now: "as of" queries
                if (slaCounts(State.values()[(int) i.changes.get(k)[1]])) total += Math.max(0, e - s);
            }
            return total;
        }
        String view(String id) { Issue i = get(id); return id + " " + i.state + " assignee=" + (i.assignee == null ? "-" : i.assignee) + " res=" + (i.resolution == null ? "-" : i.resolution) + " v" + i.version + (i.subtasks.isEmpty() ? "" : " subs=" + i.subtasks); }
        static boolean blank(String s) { return s == null || s.isBlank(); }
    }

    // ---- an independent model: the same rules written as plain if/else per transition, SLA counted minute by minute ----
    static final class Model {
        static final class I { String id, rep, parent, st = "OPEN", asg, res; long v = 1, created; List<String> subs = new ArrayList<>(); Map<String, String> f = new HashMap<>(); TreeSet<String> w = new TreeSet<>(); TreeMap<Long, String> at = new TreeMap<>(); List<String> hist = new ArrayList<>(); }
        final Map<String, String> roles; final Map<String, I> is = new HashMap<>(); final List<String> out = new ArrayList<>(); int n = 1;
        Model(Map<String, String> roles) { this.roles = roles; }
        static boolean closed(String s) { return s.equals("DONE") || s.equals("REJECTED"); }
        static boolean empty(String s) { return s == null || s.trim().isEmpty(); }
        I need(String id) { I x = is.get(id); if (x == null) throw new IllegalStateException("no issue " + id); return x; }
        String create(String rep, String title, String parent, long now) {
            if (parent != null) { I p = need(parent); if (p.parent != null) throw new IllegalStateException("subtask of a subtask"); if (closed(p.st)) throw new IllegalStateException("parent closed"); }
            I x = new I(); x.id = "ISS-" + n++; x.rep = rep; x.parent = parent; x.created = now; x.at.put(now, "OPEN"); is.put(x.id, x); if (parent != null) is.get(parent).subs.add(x.id); return x.id;
        }
        void watch(String id, String u) { need(id).w.add(u); }
        void setField(String id, String by, String k, String v) { I x = need(id); if (roles.get(by).equals("REPORTER")) throw new IllegalStateException("not allowed"); x.f.put(k, v); x.v++; }
        void assign(String id, String by, String to) {
            I x = need(id); String r = roles.get(by);
            if (r.equals("REPORTER")) throw new IllegalStateException("not allowed");
            if (r.equals("DEV") && !by.equals(to)) throw new IllegalStateException("not allowed");
            if (roles.get(to).equals("REPORTER")) throw new IllegalStateException("not assignable");
            x.asg = to; x.v++;
        }
        String transition(String id, String actor, String name, Map<String, String> in, long now, long ev) {
            I x = need(id); String r = roles.get(actor);
            if (ev >= 0 && ev != x.v) throw new IllegalStateException("stale version " + ev + " (now " + x.v + ")");
            String to; boolean okRole; String nowF = null, anyF = null;
            switch (name) {
                case "start" -> { to = x.st.equals("OPEN") ? "IN_PROGRESS" : null; okRole = !r.equals("REPORTER"); }
                case "askCustomer" -> { to = x.st.equals("IN_PROGRESS") ? "WAITING_CUSTOMER" : null; okRole = !r.equals("REPORTER"); nowF = "comment"; }
                case "customerReplied" -> { to = x.st.equals("WAITING_CUSTOMER") ? "IN_PROGRESS" : null; okRole = true; nowF = "comment"; }
                case "review" -> { to = x.st.equals("IN_PROGRESS") ? "IN_REVIEW" : null; okRole = !r.equals("REPORTER"); anyF = "fixVersion"; }
                case "approve" -> { to = x.st.equals("IN_REVIEW") ? "DONE" : null; okRole = r.equals("LEAD"); }
                case "sendBack" -> { to = x.st.equals("IN_REVIEW") ? "IN_PROGRESS" : null; okRole = r.equals("LEAD"); nowF = "comment"; }
                case "reject" -> { to = (x.st.equals("OPEN") || x.st.equals("IN_PROGRESS")) ? "REJECTED" : null; okRole = r.equals("LEAD"); nowF = "comment"; }
                case "reopen" -> { to = closed(x.st) ? "OPEN" : null; okRole = !r.equals("DEV"); }
                default -> { to = null; okRole = false; }
            }
            if (to == null) throw new IllegalStateException("no transition '" + name + "' from " + x.st);
            if (!okRole) throw new IllegalStateException("not allowed");
            if (nowF != null && empty(in.get(nowF))) throw new IllegalStateException("missing field " + nowF);
            if (anyF != null && empty(in.get(anyF)) && empty(x.f.get(anyF))) throw new IllegalStateException("missing field " + anyF);
            if (closed(to)) for (String s : x.subs) if (!closed(is.get(s).st)) throw new IllegalStateException("open subtasks");
            if (name.equals("approve") && actor.equals(x.asg)) throw new IllegalStateException("four eyes: the assignee can't approve");
            String from = x.st; x.st = to; x.v++; x.f.putAll(in);
            if (name.equals("approve")) x.res = "FIXED"; if (name.equals("reject")) x.res = "WONT_DO"; if (name.equals("reopen")) x.res = null;
            if (name.equals("start") && x.asg == null) x.asg = actor;
            x.hist.add(now + ":" + actor + ":" + from + ">" + to); x.at.put(now, to);
            TreeSet<String> rc = new TreeSet<>(x.w); rc.add(x.rep); if (x.asg != null) rc.add(x.asg); rc.remove(actor);
            for (String u : rc) out.add(u + "<-" + id + " " + from + ">" + to + " by " + actor);
            return to;
        }
        long sla(String id, long now) {
            I x = need(id); long c = 0;
            for (long m = x.created; m < now; m++) { String s = x.at.floorEntry(m).getValue(); if (s.equals("OPEN") || s.equals("IN_PROGRESS") || s.equals("IN_REVIEW")) c++; }
            return c;
        }
        String view(String id) { I x = need(id); return id + " " + x.st + " assignee=" + (x.asg == null ? "-" : x.asg) + " res=" + (x.res == null ? "-" : x.res) + " v" + x.v + (x.subs.isEmpty() ? "" : " subs=" + x.subs); }
    }

    // ---- mutants: each breaks one rule ----
    static class AnyRole extends Tracker { AnyRole(Workflow w, Map<String, Role> r) { super(w, r); } boolean canUse(Transition t, Role r) { return true; } }
    static class SkipRequired extends Tracker { SkipRequired(Workflow w, Map<String, Role> r) { super(w, r); } boolean checkRequired() { return false; } }
    static class SubtasksDontBlock extends Tracker { SubtasksDontBlock(Workflow w, Map<String, Role> r) { super(w, r); } boolean subtasksBlockClose() { return false; } }
    static class SelfApprove extends Tracker { SelfApprove(Workflow w, Map<String, Role> r) { super(w, r); } boolean fourEyes() { return false; } }
    static class ReopenKeepsResolution extends Tracker { ReopenKeepsResolution(Workflow w, Map<String, Role> r) { super(w, r); } boolean reopenClearsResolution() { return false; } }
    static class SlaNeverPauses extends Tracker { SlaNeverPauses(Workflow w, Map<String, Role> r) { super(w, r); } boolean slaCounts(State s) { return !s.terminal(); } }
    static class StartOverwritesAssignee extends Tracker { StartOverwritesAssignee(Workflow w, Map<String, Role> r) { super(w, r); } String autoAssign(String c, String a) { return a; } }
    static class NotifyActor extends Tracker { NotifyActor(Workflow w, Map<String, Role> r) { super(w, r); } boolean notifyActor() { return true; } }

    interface Factory { Tracker make(Workflow w, Map<String, Role> r); }
    static final Map<String, Role> ROLES = new LinkedHashMap<>(); static { ROLES.put("ann", Role.LEAD); ROLES.put("raj", Role.DEV); ROLES.put("li", Role.DEV); ROLES.put("cust", Role.REPORTER); ROLES.put("bob", Role.REPORTER); }
    static Map<String, String> modelRoles() { Map<String, String> m = new HashMap<>(); ROLES.forEach((k, v) -> m.put(k, v.name())); return m; }
    static int passed, failed; static boolean quiet;
    static void check(String name, boolean ok) { if (ok) passed++; else { failed++; if (!quiet) System.out.println("  FAIL " + name); } }
    static String err(Callable<?> c) { try { return "ok " + c.call(); } catch (IllegalStateException e) { return "ERR " + e.getMessage(); } catch (Exception e) { return "EXC " + e; } }
    static Map<String, String> m(String... kv) { Map<String, String> x = new HashMap<>(); for (int i = 0; i < kv.length; i += 2) x.put(kv[i], kv[i + 1]); return x; }

    static boolean randomRun(Factory f, long seed) {
        Random r = new Random(seed); Tracker t = f.make(Workflow.standard(), ROLES); Model md = new Model(modelRoles());
        String[] users = ROLES.keySet().toArray(new String[0]); String[] names = {"start", "askCustomer", "customerReplied", "review", "approve", "sendBack", "reject", "reopen", "start", "review", "approve"};
        long now = 0; List<String> ids = new ArrayList<>();
        int ops = 5 + r.nextInt(40);
        for (int k = 0; k < ops; k++) {
            now += r.nextInt(4) == 0 ? 0 : r.nextInt(120); final long nw = now; double x = r.nextDouble(); String a, b;
            if (ids.isEmpty() || x < .15) {
                String rep = users[r.nextInt(users.length)], par = (!ids.isEmpty() && r.nextInt(3) == 0) ? ids.get(r.nextInt(ids.size())) : null;
                a = err(() -> t.create(rep, "T", par, nw)); b = err(() -> md.create(rep, "T", par, nw));
                if (a.startsWith("ok ")) ids.add(a.substring(3));
            } else {
                String id = r.nextInt(25) == 0 ? "ISS-99" : ids.get(r.nextInt(ids.size())); String u = users[r.nextInt(users.length)];
                if (x < .22) { a = err(() -> { t.watch(id, u); return ""; }); b = err(() -> { md.watch(id, u); return ""; }); }
                else if (x < .30) { String val = r.nextBoolean() ? "2.1" : " "; a = err(() -> { t.setField(id, u, "fixVersion", val, nw); return ""; }); b = err(() -> { md.setField(id, u, "fixVersion", val); return ""; }); }
                else if (x < .40) { String to = users[r.nextInt(users.length)]; a = err(() -> { t.assign(id, u, to, nw); return ""; }); b = err(() -> { md.assign(id, u, to); return ""; }); }
                else {
                    String nm = names[r.nextInt(names.length)]; Map<String, String> in = new HashMap<>();
                    if (r.nextInt(3) > 0) in.put("comment", r.nextInt(6) == 0 ? "" : "c" + k); if (r.nextInt(3) == 0) in.put("fixVersion", "3.0");
                    String actor = r.nextInt(3) == 0 && md.is.containsKey(id) ? (md.is.get(id).asg == null ? "ann" : md.is.get(id).asg) : u;
                    long ev = !md.is.containsKey(id) ? -1 : switch (r.nextInt(4)) { case 0 -> -1; case 1 -> md.is.get(id).v - 1; default -> md.is.get(id).v; };
                    a = err(() -> t.transition(id, actor, nm, in, nw, ev).toString()); b = err(() -> md.transition(id, actor, nm, in, nw, ev));
                }
            }
            if (!a.equals(b)) return false;
            for (String id : ids) if (!t.view(id).equals(md.view(id)) || t.slaMinutes(id, nw + 7) != md.sla(id, nw + 7) || t.slaMinutes(id, nw / 2) != md.sla(id, nw / 2) || !t.issues.get(id).history.equals(md.is.get(id).hist)) return false;
            if (!t.outbox.equals(md.out)) return false;
        }
        return true;
    }

    static boolean suite(Factory f, boolean loud) {
        quiet = !loud; int f0 = failed;
        { Tracker t = f.make(Workflow.standard(), ROLES); String id = t.create("cust", "Login fails", null, 0);
          t.transition(id, "raj", "start", m(), 10, 1); t.transition(id, "raj", "review", m("fixVersion", "2.1"), 70, 2); t.transition(id, "ann", "approve", m(), 100, 3);
          check("happy path: start (auto-assigns raj), review with fixVersion, lead approves -> DONE, FIXED, v4, 3 history lines",
              t.view(id).equals("ISS-1 DONE assignee=raj res=FIXED v4") && t.issues.get(id).history.equals(List.of("10:raj:OPEN>IN_PROGRESS", "70:raj:IN_PROGRESS>IN_REVIEW", "100:ann:IN_REVIEW>DONE"))); }
        { Tracker t = f.make(Workflow.standard(), ROLES); String id = t.create("cust", "X", null, 0);
          String a = err(() -> t.transition(id, "cust", "start", m(), 1, -1)); err(() -> t.transition(id, "li", "start", m(), 2, -1)); err(() -> t.transition(id, "li", "review", m("fixVersion", "1"), 3, -1));
          String b = err(() -> t.transition(id, "raj", "approve", m(), 4, -1));
          check("roles: a reporter can't start, a developer can't approve", a.equals("ERR not allowed") && b.equals("ERR not allowed") && t.issues.get(id).state == State.IN_REVIEW); }
        { Tracker t = f.make(Workflow.standard(), ROLES); String id = t.create("cust", "X", null, 0); t.transition(id, "raj", "start", m(), 1, -1);
          String a = err(() -> t.transition(id, "raj", "review", m(), 2, -1)); t.setField(id, "raj", "fixVersion", "2.2", 3); String b = err(() -> t.transition(id, "raj", "review", m(), 4, -1));
          t.transition(id, "ann", "sendBack", m("comment", "add tests"), 5, -1); String c = err(() -> t.transition(id, "raj", "askCustomer", m(), 6, -1));
          check("required fields: review needs fixVersion (from the input or already set); askCustomer needs a comment NOW, an old one doesn't count",
              a.equals("ERR missing field fixVersion") && b.equals("ok IN_REVIEW") && c.equals("ERR missing field comment")); }
        { Tracker t = f.make(Workflow.standard(), ROLES); String p = t.create("cust", "Epic", null, 0), s1 = t.create("raj", "part 1", p, 0), s2 = t.create("raj", "part 2", p, 0);
          t.transition(p, "raj", "start", m(), 1, -1); t.transition(p, "raj", "review", m("fixVersion", "3"), 2, -1);
          String a = err(() -> t.transition(p, "ann", "approve", m(), 3, -1)); t.transition(s1, "ann", "reject", m("comment", "dup"), 4, -1);
          String b = err(() -> t.transition(p, "ann", "approve", m(), 5, -1)); t.transition(s2, "li", "start", m(), 6, -1); t.transition(s2, "li", "review", m("fixVersion", "3"), 7, -1); t.transition(s2, "ann", "approve", m(), 8, -1);
          String c = err(() -> t.transition(p, "ann", "approve", m(), 9, -1));
          check("a parent can't close while a subtask is open; rejected and done subtasks both count as closed", a.equals("ERR open subtasks") && b.equals("ERR open subtasks") && c.equals("ok DONE")); }
        { Tracker t = f.make(Workflow.standard(), ROLES); String id = t.create("cust", "X", null, 0); t.transition(id, "ann", "start", m(), 1, -1); t.transition(id, "ann", "review", m("fixVersion", "1"), 2, -1);
          String a = err(() -> t.transition(id, "ann", "approve", m(), 3, -1));
          check("four eyes: the lead can't approve an issue assigned to herself", a.startsWith("ERR four eyes") && t.issues.get(id).state == State.IN_REVIEW); }
        { Tracker t = f.make(Workflow.standard(), ROLES); String id = t.create("cust", "X", null, 0); t.transition(id, "ann", "reject", m("comment", "not a bug"), 5, -1);
          String a = err(() -> t.transition(id, "raj", "reopen", m(), 6, -1)); String b = err(() -> t.transition(id, "cust", "reopen", m(), 7, -1));
          check("reject sets WONT_DO; a developer can't reopen; the reporter can, and the resolution is cleared", a.equals("ERR not allowed") && b.equals("ok OPEN") && t.view(id).equals("ISS-1 OPEN assignee=- res=- v3")); }
        { Tracker t = f.make(Workflow.standard(), ROLES); String id = t.create("cust", "X", null, 0); t.transition(id, "raj", "start", m(), 30, -1);
          t.transition(id, "raj", "askCustomer", m("comment", "logs?"), 50, -1); t.transition(id, "cust", "customerReplied", m("comment", "attached"), 290, -1);
          t.transition(id, "raj", "review", m("fixVersion", "1"), 300, -1); t.transition(id, "ann", "approve", m(), 320, -1);
          check("SLA: 0-50 counts (50), 50-290 waiting for the customer is paused, 290-320 counts (30), stopped after DONE: 80 min at t=1000",
              t.slaMinutes(id, 1000) == 80 && t.slaMinutes(id, 100) == 50); }
        { Tracker t = f.make(Workflow.standard(), ROLES); String id = t.create("cust", "X", null, 0); t.assign(id, "ann", "li", 1); t.transition(id, "raj", "start", m(), 2, -1);
          check("start keeps an existing assignee (li), it only fills an empty one", t.issues.get(id).assignee.equals("li")); }
        { Tracker t = f.make(Workflow.standard(), ROLES); String id = t.create("cust", "X", null, 0); t.watch(id, "bob"); t.watch(id, "raj"); t.watch(id, "bob");
          t.transition(id, "raj", "start", m(), 1, -1);
          check("notifications: reporter, assignee and watchers, de-duplicated, never the person who acted", t.outbox.equals(List.of("bob<-ISS-1 OPEN>IN_PROGRESS by raj", "cust<-ISS-1 OPEN>IN_PROGRESS by raj"))); }
        { Tracker t = f.make(Workflow.standard(), ROLES); String id = t.create("cust", "X", null, 0); long v = t.issues.get(id).version;
          t.assign(id, "raj", "raj", 1); String a = err(() -> t.transition(id, "ann", "reject", m("comment", "no"), 2, v));
          check("optimistic version: a screen opened before the assignment (v1) can't reject at v2", a.equals("ERR stale version 1 (now 2)") && t.issues.get(id).state == State.OPEN); }
        { boolean ok = true; for (long sd = 1; sd <= 2_000 && ok; sd++) ok = randomRun(f, sd); check("2,000 random runs (creates, subtasks, watchers, fields, assigns, transitions, versions) match the if/else model", ok); }
        { Tracker t = f.make(Workflow.standard(), ROLES); String p = t.create("cust", "X", null, 0), s = t.create("cust", "Y", p, 0);
          boolean ok = err(() -> t.transition("ISS-9", "ann", "start", m(), 1, -1)).equals("ERR no issue ISS-9") && err(() -> t.transition(p, "ann", "approve", m(), 1, -1)).equals("ERR no transition 'approve' from OPEN")
              && err(() -> t.create("cust", "Z", s, 1)).equals("ERR subtask of a subtask") && err(() -> { t.assign(p, "ann", "bob", 1); return ""; }).equals("ERR not assignable")
              && err(() -> { t.assign(p, "li", "raj", 1); return ""; }).equals("ERR not allowed") && err(() -> t.transition(p, "ann", "fly", m(), 1, -1)).equals("ERR no transition 'fly' from OPEN");
          t.transition(s, "ann", "reject", m("comment", "x"), 2, -1); t.transition(p, "ann", "reject", m("comment", "x"), 3, -1);
          check("unknown issues and transitions, a subtask of a subtask, a subtask under a closed parent, bad assignments are refused", ok && err(() -> t.create("cust", "W", p, 4)).equals("ERR parent closed")); }
        quiet = false; return failed == f0;
    }

    public static void main(String[] args) {
        System.out.println("demo (minutes since 09:00):");
        Tracker g = new Tracker(Workflow.standard(), ROLES); String[] id = new String[3];
        Object[][] steps = {
            {"cust reports 'Payment page 500' at 0", (Callable<String>) () -> { id[0] = g.create("cust", "Payment page 500", null, 0); g.watch(id[0], "bob"); return g.view(id[0]); }},
            {"ann splits it: 2 subtasks", (Callable<String>) () -> { id[1] = g.create("ann", "fix gateway timeout", id[0], 5); id[2] = g.create("ann", "add alert", id[0], 5); return g.view(id[0]); }},
            {"raj starts the parent at 15", (Callable<String>) () -> g.transition(id[0], "raj", "start", m(), 15, 1) + " / " + g.view(id[0])},
            {"raj asks the customer for logs at 40", (Callable<String>) () -> g.transition(id[0], "raj", "askCustomer", m("comment", "send HAR file"), 40, 2).toString()},
            {"cust replies at 220", (Callable<String>) () -> g.transition(id[0], "cust", "customerReplied", m("comment", "attached"), 220, 3).toString()},
            {"raj sends to review without fixVersion", (Callable<String>) () -> err(() -> g.transition(id[0], "raj", "review", m(), 230, 4))},
            {"... with fixVersion 4.2", (Callable<String>) () -> g.transition(id[0], "raj", "review", m("fixVersion", "4.2"), 231, 4).toString()},
            {"ann approves (subtasks still open)", (Callable<String>) () -> err(() -> g.transition(id[0], "ann", "approve", m(), 240, 5))},
            {"subtasks: li fixes one, ann rejects one", (Callable<String>) () -> { g.transition(id[1], "li", "start", m(), 241, -1); g.transition(id[1], "li", "review", m("fixVersion", "4.2"), 250, -1); g.transition(id[1], "ann", "approve", m(), 255, -1); g.transition(id[2], "ann", "reject", m("comment", "covered by monitoring"), 256, -1); return g.view(id[1]) + " | " + g.view(id[2]); }},
            {"ann approves with the version she saw (v5)", (Callable<String>) () -> g.transition(id[0], "ann", "approve", m(), 260, 5) + " / " + g.view(id[0])},
            {"SLA minutes at 300 (waiting paused)", (Callable<String>) () -> g.slaMinutes(id[0], 300) + " (0-40 and 220-260)"},
            {"raj tries to reopen", (Callable<String>) () -> err(() -> g.transition(id[0], "raj", "reopen", m(), 400, -1))},
            {"cust reopens at 400", (Callable<String>) () -> g.transition(id[0], "cust", "reopen", m(), 400, 6) + " / " + g.view(id[0])},
            {"history of the parent", (Callable<String>) () -> g.issues.get(id[0]).history.toString()},
            {"outbox (who was told)", (Callable<String>) () -> g.outbox.size() + " messages, first 3: " + g.outbox.subList(0, 3)}};
        for (Object[] s : steps) { try { System.out.printf("  %-44s -> %s%n", s[0], ((Callable<?>) s[1]).call()); } catch (Exception e) { throw new RuntimeException(e); } }
        System.out.println("tests on the real design:");
        boolean ok = suite(Tracker::new, true);
        System.out.println("  " + passed + " passed, " + failed + " failed -> " + (ok ? "ALL PASS" : "BROKEN"));
        System.out.println("mutants (each must be killed):");
        Map<String, Factory> muts = new LinkedHashMap<>();
        muts.put("AnyRole", AnyRole::new); muts.put("SkipRequired", SkipRequired::new); muts.put("SubtasksDontBlock", SubtasksDontBlock::new); muts.put("SelfApprove", SelfApprove::new);
        muts.put("ReopenKeepsResolution", ReopenKeepsResolution::new); muts.put("SlaNeverPauses", SlaNeverPauses::new); muts.put("StartOverwritesAssignee", StartOverwritesAssignee::new); muts.put("NotifyActor", NotifyActor::new);
        int killed = 0;
        for (var mu : muts.entrySet()) {
            int p = passed, fl = failed; boolean survived;
            String threw = null; try { survived = suite(mu.getValue(), false); } catch (RuntimeException e2) { survived = false; threw = e2.getMessage(); }
            int fails = failed - fl; passed = p; failed = fl; if (!survived) killed++;
            System.out.println("  " + mu.getKey() + ": " + (survived ? "SURVIVED" : threw != null ? "killed (" + fails + " failing tests, then a test threw: " + threw + ")" : "killed (" + fails + " failing tests)"));
        }
        System.out.println("  " + killed + "/" + muts.size() + " mutants killed");
    }
}
```

Real output (JDK 21):

```text
demo (minutes since 09:00):
  cust reports 'Payment page 500' at 0         -> ISS-1 OPEN assignee=- res=- v1
  ann splits it: 2 subtasks                    -> ISS-1 OPEN assignee=- res=- v1 subs=[ISS-2, ISS-3]
  raj starts the parent at 15                  -> IN_PROGRESS / ISS-1 IN_PROGRESS assignee=raj res=- v2 subs=[ISS-2, ISS-3]
  raj asks the customer for logs at 40         -> WAITING_CUSTOMER
  cust replies at 220                          -> IN_PROGRESS
  raj sends to review without fixVersion       -> ERR missing field fixVersion
  ... with fixVersion 4.2                      -> IN_REVIEW
  ann approves (subtasks still open)           -> ERR open subtasks
  subtasks: li fixes one, ann rejects one      -> ISS-2 DONE assignee=li res=FIXED v4 | ISS-3 REJECTED assignee=- res=WONT_DO v2
  ann approves with the version she saw (v5)   -> DONE / ISS-1 DONE assignee=raj res=FIXED v6 subs=[ISS-2, ISS-3]
  SLA minutes at 300 (waiting paused)          -> 80 (0-40 and 220-260)
  raj tries to reopen                          -> ERR not allowed
  cust reopens at 400                          -> OPEN / ISS-1 OPEN assignee=raj res=- v7 subs=[ISS-2, ISS-3]
  history of the parent                        -> [15:raj:OPEN>IN_PROGRESS, 40:raj:IN_PROGRESS>WAITING_CUSTOMER, 220:cust:WAITING_CUSTOMER>IN_PROGRESS, 231:raj:IN_PROGRESS>IN_REVIEW, 260:ann:IN_REVIEW>DONE, 400:cust:DONE>OPEN]
  outbox (who was told)                        -> 16 messages, first 3: [bob<-ISS-1 OPEN>IN_PROGRESS by raj, cust<-ISS-1 OPEN>IN_PROGRESS by raj, bob<-ISS-1 IN_PROGRESS>WAITING_CUSTOMER by raj]
tests on the real design:
  12 passed, 0 failed -> ALL PASS
mutants (each must be killed):
  AnyRole: killed (3 failing tests)
  SkipRequired: killed (2 failing tests)
  SubtasksDontBlock: killed (2 failing tests)
  SelfApprove: killed (2 failing tests)
  ReopenKeepsResolution: killed (2 failing tests)
  SlaNeverPauses: killed (2 failing tests)
  StartOverwritesAssignee: killed (2 failing tests)
  NotifyActor: killed (2 failing tests)
  8/8 mutants killed
```

## 8. How the built-in pieces work inside
> **In one line:** what the Java pieces used here do, with equivalent code and cost.
>
> **Picture:** the gears behind the clerk's counter.

| Built-in | What it does inside | Equivalent idea | Cost |
|---|---|---|---|
| `record Transition(...)` | a final class with final fields, a constructor, `equals`, `hashCode`, `toString` | a hand-written immutable class | O(1) |
| `EnumSet.of(...)` | a bit set over the enum's ordinals (one `long` for up to 64 constants) | `boolean[]` indexed by ordinal | O(1) `contains` |
| `EnumSet.allOf(Role.class)` | all bits set | every role | O(1) |
| `LinkedHashMap` (issues, workflow) | hash map + a linked list in insertion order | map + list | O(1) |
| `TreeMap` / `TreeSet` (fields, watchers, model's state-at-minute) | red-black tree, sorted keys; `floorEntry(m)` = latest change at or before m | sorted list + binary search | O(log n) |
| `Collections.unmodifiableMap` | a read-only view; writes throw | defensive copy | O(1) |
| `Map.putAll(input)` | copies every entry | a loop of `put` | O(k) |
| `switch` on strings (the model) | `hashCode` switch, then `equals` | if/else chain | O(length) |
| `AtomicIntegerArray.compareAndSet` (§10) | one CPU compare-and-swap on one array slot | lock, check, write, unlock | O(1), no blocking |

## 9. Dry run of the demo
> **In one line:** the parent issue's story, line by line.
>
> **Picture:** following one card across the board.

| Minute | Action | Guards checked | Result |
|---|---|---|---|
| 0 | cust reports ISS-1; bob watches | – | OPEN, v1 |
| 5 | ann creates ISS-2 and ISS-3 under it | parent exists, isn't a sub-task, isn't closed | subs=[ISS-2, ISS-3] |
| 15 | raj `start`, version 1 | version 1 = 1, OPEN→IN_PROGRESS exists, DEV allowed | IN_PROGRESS, assignee raj (was empty), v2 |
| 40 | raj `askCustomer` with a comment | comment needed now: given | WAITING_CUSTOMER, v3; SLA pauses |
| 220 | cust `customerReplied` with a comment | every role allowed | IN_PROGRESS, v4; SLA runs again |
| 230 | raj `review` without fixVersion | needed anywhere: not in input, not on the issue | **missing field fixVersion**, nothing changes |
| 231 | raj `review` with 4.2 | – | IN_REVIEW, v5 |
| 240 | ann `approve` | sub-tasks ISS-2, ISS-3 open | **open subtasks** |
| 241–256 | li finishes ISS-2 (FIXED); ann rejects ISS-3 (WONT_DO) | – | both closed |
| 260 | ann `approve`, version 5 | LEAD, sub-tasks closed, ann ≠ raj | DONE, FIXED, v6 |
| 300 | SLA | counts 0–40 (40) and 220–260 (40) | **80** |
| 400 | raj `reopen` | DEV not allowed | **not allowed** |
| 400 | cust `reopen`, version 6 | REPORTER allowed | OPEN, resolution cleared, assignee kept, v7 |

The outbox holds 16 messages: every transition tells reporter, assignee and watchers, minus whoever acted.

## 10. Concurrency: two people move the same issue
> **In one line:** "read the state, check it, write it" lets two moves out of OPEN both succeed; one atomic step (a lock or compare-and-set) lets exactly one win.
>
> **Picture:** two people grab the same card at the same moment; only one can put it in a column.

```java
import java.util.concurrent.*; import java.util.concurrent.atomic.*;

// Two people click at the same moment: 8 threads race to move each of 20,000 OPEN issues,
// half trying "start" (-> IN_PROGRESS), half "reject" (-> REJECTED). Only ONE move out of OPEN may win per issue.
// Check-then-set lets several win (two history lines from OPEN, a notification for each);
// a per-issue lock or a compare-and-set on the state lets exactly one win. Timing differs every run.
public class TransitionRace {
    interface Mover { boolean move(int issue, int to); }      // returns true if this call performed the move
    static int run(Mover m, int issues, int threads) throws Exception {
        AtomicIntegerArray wins = new AtomicIntegerArray(issues); ExecutorService ex = Executors.newFixedThreadPool(threads); CountDownLatch go = new CountDownLatch(1);
        for (int t = 0; t < threads; t++) { int to = 1 + t % 2; ex.submit(() -> { go.await(); for (int i = 0; i < issues; i++) if (m.move(i, to)) wins.incrementAndGet(i); return null; }); }
        go.countDown(); ex.shutdown(); ex.awaitTermination(1, TimeUnit.MINUTES);
        int extra = 0; for (int i = 0; i < issues; i++) { if (wins.get(i) == 0) throw new IllegalStateException("nobody moved issue " + i); extra += wins.get(i) - 1; }
        return extra;
    }
    public static void main(String[] a) throws Exception {
        int issues = 20_000, threads = 8, rounds = 20;
        String[] names = {"read state, check, then write (volatile array)", "synchronized per issue", "compareAndSet(OPEN, to) on the state"};
        for (int k = 0; k < 3; k++) {
            int min = Integer.MAX_VALUE, max = 0; long total = 0;
            for (int r = 0; r < rounds; r++) {
                AtomicIntegerArray state = new AtomicIntegerArray(issues); Object[] locks = new Object[issues]; for (int i = 0; i < issues; i++) locks[i] = new Object();
                Mover m = switch (k) {
                    case 0 -> (i, to) -> { if (state.get(i) != 0) return false; Thread.onSpinWait(); state.set(i, to); return true; };
                    case 1 -> (i, to) -> { synchronized (locks[i]) { if (state.get(i) != 0) return false; state.set(i, to); return true; } };
                    default -> (i, to) -> state.compareAndSet(i, 0, to);
                };
                int d = run(m, issues, threads); min = Math.min(min, d); max = Math.max(max, d); total += d;
            }
            System.out.printf("%-48s extra wins per round: min %,d  max %,d  (total %,d over %d rounds of %,d issues x %d threads)%n", names[k], min, max, total, rounds, issues, threads);
        }
    }
}
```

Real output (JDK 21):

```text
read state, check, then write (volatile array)   extra wins per round: min 0  max 38,038  (total 606,842 over 20 rounds of 20,000 issues x 8 threads)
synchronized per issue                           extra wins per round: min 0  max 0  (total 0 over 20 rounds of 20,000 issues x 8 threads)
compareAndSet(OPEN, to) on the state             extra wins per round: min 0  max 0  (total 0 over 20 rounds of 20,000 issues x 8 threads)
```

- **Check-then-write is a race.** Two threads both read OPEN, both pass the check, and both write: the issue ends in whichever wrote last, but both callers were told "done", both wrote history and both sent notifications. Over 8 runs of 20 rounds (each round 20,000 issues, 8 threads), check-then-write produced 527,373–611,193 extra wins per 20 rounds, between 0 and 38,038 in a single round.
- **To make the race easy to see**, the program waits briefly (`Thread.onSpinWait()`) between the check and the write. Without it the window is smaller, and the count would be lower but not zero, as I know such races.
- **A lock per issue** and **`compareAndSet(OPEN, to)`** both gave 0 extra wins in every round of every run.
- **The main design is not thread-safe by itself.** In a service, put a lock per issue around `transition`, or (with a database) use the version as the guard: `UPDATE issue SET state=?, version=version+1 WHERE id=? AND version=?` and treat "0 rows updated" as a stale version, as I know the usual pattern. That's the same `expectedVersion` rule the UI already uses.

## 11. Extensibility: likely follow-ups
> **In one line:** where the next requirement plugs in.
>
> **Picture:** spare hooks on the rule board.

- **A new state or transition:** add a `Transition` to the workflow; no tracker change.
- **Different workflows per project or issue type:** a `Map<projectKey, Workflow>`; the issue remembers which one it uses (and which version of it, so editing the workflow doesn't strand issues in a deleted state).
- **Custom guards** ("only if story points are set", "only if all linked PRs are merged"): a `List<Guard>` on each transition, where `Guard` is an interface `String check(Issue, actor, input)` returning null or an error. The built-in guards become instances of it.
- **Custom effects** ("set due date", "post to Slack"): a `List<Effect>` run after the state change; slow ones only write to the outbox.
- **SLA with business hours:** `slaCounts` per minute becomes a calendar check (Day 39); targets per priority; breach events when the clock passes the target (a scheduler, Day 26).
- **Permissions per project:** `role(user, project)` instead of one global role.
- **Bulk transitions:** run each issue's transition separately and report per-issue results; never half-apply one issue.

## 12. Common mistakes
> **In one line:** the bugs that show up in real trackers.
>
> **Picture:** the support queue for the tracker itself.

1. **Hard-coding the workflow** in `if (state == ...)` across many methods.
2. **Letting an old comment satisfy "comment required".**
3. **Allowing a parent to close with open sub-tasks**, or counting only DONE (not REJECTED) as closed.
4. **Letting the assignee approve their own work.**
5. **Keeping the resolution after reopen**, so reports count reopened bugs as fixed.
6. **An SLA clock that runs while waiting for the customer**, or after closing, or that ignores the "as of" time.
7. **`start` overwriting an existing assignee.**
8. **Notifying the person who just made the change**, or the same person twice.
9. **No version check**, so a screen opened an hour ago silently overwrites newer changes.
10. **Check-then-write in concurrent code** (§10).
11. **Sending email inside the transition**, so a slow mail server blocks users.
12. **Errors in random order**, so the UI shows a different problem each time.

## 13. Every-corner checklist
> **In one line:** tick these before you say "done".
>
> **Picture:** the release checklist taped to the board.

- [ ] Workflow is data; transitions have from, to, roles, needNow, needAny, resolution.
- [ ] Guards in a fixed, documented order; first failure reported.
- [ ] Required "now" vs "anywhere" fields; blank counts as missing.
- [ ] Closing blocked by open sub-tasks; DONE and REJECTED both count as closed.
- [ ] Sub-task rules: one level, no new sub-task under a closed parent.
- [ ] Resolution set by approve/reject, cleared by reopen.
- [ ] Four eyes on approve.
- [ ] `start` fills an empty assignee only; assign rules per role.
- [ ] History line per transition with time, actor, from, to.
- [ ] Notifications: reporter, assignee, watchers; de-duplicated; never the actor; written to an outbox.
- [ ] SLA from state-change times, paused and stopped as specified, clipped at the "as of" time.
- [ ] Version on every write; stale writes refused with the current version in the message.
- [ ] One atomic step per transition under concurrency (lock, CAS or a conditional UPDATE).

## 14. Interview questions with answers
> **In one line:** short, honest answers.
>
> **Picture:** flash cards.

1. **How do you make the workflow configurable?** Store transitions as data (from, to, roles, guards, effects); the engine only interprets them.
2. **Guards vs effects?** Guards decide whether a transition may happen and change nothing; effects run after it happens.
3. **Why a fixed order for guards?** Predictable errors for the UI and for tests; cheaper checks (state, role) before expensive ones (sub-tasks).
4. **How do you stop a parent closing too early?** A guard on every move into a terminal state that checks all sub-tasks are closed.
5. **What is four eyes?** The approver must not be the assignee; a guard on `approve`.
6. **Why clear the resolution on reopen?** Otherwise reopened issues still count as fixed in reports.
7. **How do you compute an SLA that pauses?** Store (time, state) changes; sum the segments in counting states, clipped at the asked time.
8. **How do you avoid lost updates from two browser tabs?** Optimistic versions: the write names the version it saw; a mismatch is refused.
9. **What if two threads transition the same issue at once?** One atomic step: a per-issue lock or compare-and-set; in a database, a conditional UPDATE on the version.
10. **Why an outbox for notifications?** Transitions stay fast and reliable; a separate sender retries emails and chat messages.
11. **How do you test a workflow engine?** Hand cases for each rule, plus a separately written model compared on thousands of random operation sequences, plus mutants to prove the tests catch broken rules.
12. **How would you support different workflows per project?** A workflow per project and issue type, versioned; issues keep the workflow version they were created with or are migrated explicitly.

## 15. Scenario-based questions
> **In one line:** real bug reports and what you'd do.
>
> **Picture:** the tracker's own support inbox.

1. **"Reopened bugs still show as Fixed in the release report."** Reopen didn't clear the resolution; make it an effect of `reopen`, and fix old data.
2. **"Our SLA report says we breached, but we were waiting on the customer for two days."** The clock didn't pause in WAITING_CUSTOMER; make counting states a rule, recompute from history.
3. **"A developer approved their own change."** No four-eyes guard on approve.
4. **"The epic was closed but half its tasks are still open."** No sub-task guard, or REJECTED/DONE handled differently from each other.
5. **"I changed the assignee, and a minute later my change vanished."** Someone saved from an old screen; add optimistic versions.
6. **"Everyone got two emails, and the issue history shows two moves out of Open at the same second."** Concurrent transitions with check-then-write; make the transition atomic.
7. **"Moving a ticket takes 10 seconds sometimes."** Emails are sent inside the transition; write to an outbox and send asynchronously.

## 16. Quick revision
> **In one line:** the card to keep.
>
> **Picture:** the sticky note on the board.

- Workflow = data: transitions with from, to, roles, needNow, needAny, resolution.
- Guards in order: issue, version, transition, role, fields, sub-tasks, four eyes.
- Effects: state, version+1, fields, resolution, auto-assign, history, outbox.
- Sub-tasks block any close; DONE and REJECTED both count as closed.
- SLA from change times; pause in waiting; stop when closed; clip at "as of".
- Notify reporter + assignee + watchers − actor.
- Versions for screens; one atomic step for threads.
