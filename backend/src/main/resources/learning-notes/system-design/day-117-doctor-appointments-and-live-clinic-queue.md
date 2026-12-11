# System Design Day 117: Doctor Appointments and a Live Clinic Queue, like Practo (a doctor's morning is cut into **15-minute slots**; a slot is taken with a **conditional write** ("only if still free"), so two patients who tap the same slot at the same moment can't both get it; every request carries an **idempotency key**, so a phone that retries after a timeout gets **the same answer** and not a second booking; a **cancellation frees the slot**; at the clinic, **on-time booked patients** are seen in slot order and **walk-ins and late patients** in order of **when they actually checked in** (the event time, not when the server heard of it); after **3 booked patients in a row** a waiting walk-in goes next; a patient who came **early** is seen early only when nobody else is waiting; check-ins from the reception tablet may arrive **late or twice**, so they are deduplicated by event id)

**Goal:**
- Design the system end to end: patients search doctors and free slots in an **app**, book or cancel; the **reception** checks patients in on a tablet; the **doctor's screen** calls the next patient; every waiting patient sees their **place and an estimated time**.
- Understand the core rules: a booking is `if slot is free then take it`, done as **one** atomic step; a repeated idempotency key returns the stored answer; a booked patient is **on time** if they checked in at most 15 minutes after their slot started; the next patient is chosen by the rule in section 8, which the program checks against a from-scratch truth at **every** call.
- Know the trade-offs: a conditional write against a lock; storing answers for retries against "just try again"; strict appointment order against fairness to walk-ins; polling the queue against pushing changes.
- Know the numbers: 200,000 doctors make **1,920,000 bookings a day**, about **44 writes a second** on average and **444** at a 10× morning peak; patients polling every 30 s make **2,704 requests a second**, pushes on change only **270** (10× fewer); picking the next patient from 1,000 waiting costs about 104–123 ns with two ordered sets, against 56,239–75,091 ns if you sort everyone at every call.
- Ready for: "Design Practo / a doctor appointment system", "How do you stop two people booking the same slot?", "What if the app retries?", "How do you order a clinic queue with walk-ins?", "How do you show a waiting time?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK. The box has 8 CPUs and may be shared with other programs.
- No real clinic, app or hospital system was involved:
  - The 16 slots of 15 minutes (9:00 to 13:00), the 15-minute lateness grace, the "a walk-in after 3 booked" rule, the consult times of 5 to 25 minutes, and the no-show and lateness rates are **my own example rules**. What I say about real apps (Practo and others), real clinics and real databases is from memory, not checked on the box.
  - The sizes in the estimates are my assumptions (200,000 doctors, 60% of slots booked, 5 walk-ins a doctor a day, a 30 s poll); I didn't check any of them.
  - The patients, requests, races, retries, offline windows and duplicates come from seeds.
- `QEst` and `QueueSim` print the same output every run: the same md5 on 6 runs (`3f8bb247` and `dff54733`), and the pasted outputs are a 7th run.
- `QBench` times two ways to pick the next patient. Its timings are ranges over 7 runs (6 before the build plus the one pasted).
- **The simulation (`QueueSim`), with its checks:** one clinic with **4 doctors for 20 working days**, in two worlds.
  - **Booking:** each doctor-day gets 14 (normal) or 18 (busy) booking requests for random slots (half of them leaning to the morning). 15% (busy: 30%) of them are a **race**: two patients for the same slot at the same moment, where both read "free" before either writes. 15% (25%) of requests are **retried** with the same key a little later, and 10% (15%) are **cancelled** later.
  - **The clinic day:** every kept booking becomes a visit: 8% never come, 10% come more than 15 minutes late, the rest come between 20 minutes early and 10 minutes late. Walk-ins (4–8 a doctor-day; busy 7–12) come at random until 12:30. A consult takes 5 to 25 minutes. Doctors start at 9:00 and keep going until nobody is left.
  - **The tablet:** check-ins normally reach the server within 5 s; while the tablet is **offline** (normal: 0 or 1 window a day of 5–20 minutes; busy: 1 to 3 windows of 10–40 minutes) they are buffered and sent when it reconnects. 8% (busy: 25%) are **sent twice**, up to 15 minutes later.
  - **The checks:**
    - **Every booking answer** ("booked" or "taken") against a truth that replays the requests one at a time, in commit order, with plain maps.
    - **Double-booked slots:** at the end of booking, no slot may have two live bookings.
    - **Every call** of the next patient against a truth that, at that second, collects everyone the server has heard of, takes away everyone already called, sorts them, and counts the booked run from the call history (not from a counter).
    - **Nobody called twice, nobody left uncalled.**
  - **An independent check:** `xcheck.py` reads the dump and redoes, in Python, every booking answer and **every doctor's whole day** of calls, times included (section 9).
  - **10 planted bugs** must each fail at least one check.
- **What I changed after a run:**
  - Nothing in the rules or the checks: the first full run passed in both worlds and caught all 10 bugs. I only renamed the worlds ("normal week" became "normal month": it is 20 working days) and changed the bench's wording from "both pick the same patients" to "same sum of picked ids in both", because a sum of ids is what it really compares.
  - Writing practice C5 showed that my "latest finish" figure took the doctor's clock **after the loop**, which could be moved forward by a duplicate check-in arriving after the last patient had been seen. I changed it to the end of the last consult (`finish`). The printed numbers didn't change: no doctor's latest finish had been set by a late duplicate.
  - Two bugs are caught only weakly, and I left them so, because that is the truth about them: `LATE_BY_RECEIPT` (deciding lateness from when the server heard of the check-in) is caught **only in the busy world** (64 wrong calls), because on normal days no on-time patient checked in during an offline window near their grace; `ARRIVAL_BY_RECEIPT` (walk-ins ordered by when the server heard of them) is caught **once** on normal days and 18 times in the busy world, for the same reason.
  - `xcheck.py` agreed on its first run. To make sure it can disagree, I also ran it with three wrong rules (section 9): walk-ins ordered by receipt time put 2 and 36 calls in a different place, no fairness rule 53 and 90, late patients keeping their priority 112 and 226.

**What you'll be able to do after this:**
- Design any "book a slot, then serve in order" system: clinics, bank branches, vehicle service centres, government offices with tokens.
- Explain why a booking must be a single conditional write, and why idempotency keys store the **answer**, not just "seen".
- Design a fair live queue that mixes appointments and walk-ins, survives a reception tablet going offline, and test it against a from-scratch truth.

---

## 1. The problem
Dr. Rao sees patients from 9:00 to 13:00 in 15-minute slots. At 8:00 the app opens bookings for the day, and Asha and Ravi both tap "10:00" at the same moment. Only one can have it. Asha's phone is on a weak signal, its request times out, and it sends the request again: she must not end up with two bookings, or with a message saying "taken" for the slot she actually holds. At the clinic, the receptionist checks people in on a tablet whose Wi-Fi keeps dropping. Asha (10:00) comes at 9:50; Sita walked in at 8:55 without a booking; Arun (9:00) arrives at 9:25, late. When Dr. Rao presses "next", who should come in, and what time should the app show to everyone still waiting?

**In one line:** one patient per slot even when people tap at once, the same answer for a retried request, a free slot again after a cancellation, and a queue that is fair to booked patients, walk-ins and late-comers, whatever order the check-ins reach the server in.

**Picture:** a cinema with numbered seats and a ticket window. The seat chart is the slot list: a seat can be sold once, and if your ticket is lost in the post the window prints you a copy, not a second seat. Inside the hall, people with seat numbers sit in their seats; people without tickets wait in a line in the order they came, and the usher lets one of them in after every three ticket holders, so the line keeps moving.

## 2. Key definitions
- **Slot:** a 15-minute piece of a doctor's day; slot 0 is 9:00–9:15, slot 15 is 12:45–13:00. Here one slot holds one booked patient.
- **Booking (appointment):** a slot held for one patient, with a booking id.
- **Conditional write (compare-and-set, CAS):** "set the slot's owner to me **only if** it is still empty"; the database checks and writes as one step. In SQL, `UPDATE slots SET owner = ? WHERE id = ? AND owner IS NULL` and look at the number of rows changed (from memory, standard SQL).
- **Race:** two requests that both read "free" before either writes. With a plain "read, then write" both succeed; with a conditional write only the first does.
- **Idempotency key:** a random id the app makes **once per booking attempt** and sends with every retry of it. The server stores `key → answer` and returns the stored answer for a repeat.
- **Retry:** the same request sent again because the first answer never arrived (timeout, lost connection).
- **Cancellation:** the patient gives the slot back; it must become free for others.
- **Check-in:** the receptionist marks a patient as arrived. It is an **event** with an id, the **event time** (when the patient really arrived, from the tablet's clock) and the **receipt time** (when the server got it).
- **On time:** a booked patient whose check-in time is at most 15 minutes (the **grace**) after their slot's start.
- **Late:** a booked patient who checked in later than that; they lose their slot's priority and join the walk-in line at their check-in time.
- **Walk-in:** a patient without a booking.
- **Booked lane / walk-in lane:** the two lines in the queue: the booked lane in slot order, the walk-in lane (walk-ins and late patients) in check-in order.
- **Ready:** an on-time booked patient whose slot has started.
- **Early:** an on-time booked patient whose slot has not started yet.
- **Fairness rule:** after 3 booked patients in a row, a waiting walk-in goes next.
- **Booked run:** how many patients from the booked lane were called in a row just now (it resets when a walk-in is called).
- **Deduplication:** keeping each check-in event once, by its id, however many times it arrives.
- **ETA (estimated time):** when a waiting patient should be called, from their place in the line and the average consult time.

## 3. Step 1: requirements
**Functional:**
- Patients find a doctor, see free slots, book with one tap, cancel or move a booking.
- Reception checks patients in (booked or walk-in), also while the tablet is offline.
- The doctor calls the next patient; the system decides who.
- Every waiting patient sees their place and an ETA, updated as the queue moves; the app sends a reminder when it's nearly their turn.

**Non-functional:**
- **Never two patients in one slot,** whatever the timing of requests.
- **Retries are safe:** the same request any number of times gives the same answer and at most one booking.
- **The queue order is the published rule,** exactly, and doesn't depend on network delays.
- **Fast:** booking answers in well under a second, also at the morning rush; the next patient chosen instantly.
- **Available:** if the server can't be reached, the clinic still works from the tablet (section 12).

**Out of scope today:** payments and refunds for consultations (Days 17 and 88), video consultations, prescriptions and medical records (with their privacy laws), doctor search ranking (Day 18 covers search autocomplete), and SMS sending (Day 93 covers OTP and SMS).

## 4. Step 2: estimates
```java
// Back-of-the-envelope numbers for a doctor-appointment app with live clinic queues (all inputs are my assumptions)
public class QEst {
    public static void main(String[] args) {
        long doctors = 200_000, slotsPerDay = 16, bookedPct = 60, walkinsPerDoctor = 5, bookingRow = 400, peakFactor = 10;
        long slots = doctors * slotsPerDay, bookings = slots * bookedPct / 100, patients = bookings + doctors * walkinsPerDoctor;
        double avgBook = bookings / (12 * 3600.0);
        System.out.printf("doctors %,d x %d slots = %,d slots a day; %d%% booked = %,d bookings a day%n", doctors, slotsPerDay, slots, bookedPct, bookings);
        System.out.printf("booking writes over a 12-hour day: %,.0f a second on average, %,.0f at a %dx peak (9 a.m. rush for the same day)%n", avgBook, avgBook * peakFactor, peakFactor);
        System.out.printf("booking rows: %,.2f GB a day, %,.0f GB a year at %d bytes each%n", bookings * bookingRow / 1e9, bookings * bookingRow * 365 / 1e9, bookingRow);
        long waitMin = 40, pollSec = 30, aheadPerCall = 8;
        long polls = patients * (waitMin * 60 / pollSec);
        System.out.printf("patients in queues: %,d a day; polling every %d s for %d min: %,d polls a day = %,.0f a second%n", patients, pollSec, waitMin, polls, polls / 86_400.0);
        long pushes = patients * aheadPerCall;
        System.out.printf("push instead: each call changes the ETA of about %d people behind: %,d pushes a day = %,.0f a second (%.0fx fewer)%n", aheadPerCall, pushes, pushes / 86_400.0, polls / (double) pushes);
        long searchesPerBooking = 15;
        System.out.printf("slot searches at %d per booking: %,d a day = %,.0f a second on average (read-heavy: cache the free-slot lists)%n", searchesPerBooking, bookings * searchesPerBooking, bookings * searchesPerBooking / (12 * 3600.0));
        System.out.printf("one clinic: 16 slots x 15 min = 4 h; at an average consult of 12 min a doctor sees %d patients in 4 h%n", 4 * 60 / 12);
    }
}
```

Real output (JDK 21):

```text
doctors 200,000 x 16 slots = 3,200,000 slots a day; 60% booked = 1,920,000 bookings a day
booking writes over a 12-hour day: 44 a second on average, 444 at a 10x peak (9 a.m. rush for the same day)
booking rows: 0.77 GB a day, 280 GB a year at 400 bytes each
patients in queues: 2,920,000 a day; polling every 30 s for 40 min: 233,600,000 polls a day = 2,704 a second
push instead: each call changes the ETA of about 8 people behind: 23,360,000 pushes a day = 270 a second (10x fewer)
slot searches at 15 per booking: 28,800,000 a day = 667 a second on average (read-heavy: cache the free-slot lists)
one clinic: 16 slots x 15 min = 4 h; at an average consult of 12 min a doctor sees 20 patients in 4 h
```

- **Booking writes are modest:** a few hundred a second at the peak, spread over 200,000 doctors. A database partitioned by doctor handles it easily; the hard part is **correctness** of each write, not volume.
- **Reads dominate:** people look at many slots before booking (667 searches a second on average here). Cache each doctor's free-slot list and update it when a booking or cancellation commits; the booking itself always goes to the database.
- **Queue updates are the busy path:** polling every 30 s costs 2,704 requests a second; pushing only when a patient's ETA changes costs 270. Push is better, with a slow poll as a safety net.
- **A clinic is tiny:** one doctor's queue is at most a few dozen people; all of it fits in memory on one server, and one writer per doctor keeps decisions simple.

## 5. Step 3: the API
| Call | Who | What |
|---|---|---|
| `GET /doctors/{id}/slots?date=` | app | free slots for the day (from the cache) |
| `POST /bookings` | app | `{doctor, date, slot, patient, idempotencyKey}` → `{bookingId}` or `409 slot taken`; a repeat key returns the stored answer |
| `DELETE /bookings/{id}` | app | cancel; the slot is free again |
| `POST /bookings/{id}/move` | app | `{newSlot, idempotencyKey}`: take the new slot and free the old one in **one** transaction |
| `POST /checkins` | tablet | `{eventId, doctor, patient or "walk-in", eventTime}`; a repeat event id is ignored |
| `POST /doctors/{id}/next` | doctor's screen | → the patient to call now |
| `GET /queue/{doctor}/me` + a push channel | app | place in line and ETA; pushed when the ETA moves by 5 minutes or more |

- **The tablet makes the event id** (tablet id + a counter it never reuses) and stamps the **event time** from its own clock; the server adds the receipt time.
- **The app makes the idempotency key** when the patient taps "Book" and keeps it until it gets an answer.

## 6. Step 4: the data model
- **slots:** `(doctor, date, slot)` primary key, `owner_booking` (empty when free), `version`. The conditional write is on this row.
- **bookings:** `booking_id`, `doctor`, `date`, `slot`, `patient`, `status` (`active`, `cancelled`), `created_at`.
- **idempotency:** `key` (primary key), `answer` (booking id or "taken"), `created_at`; kept for a day or two, then deleted. It is written **in the same transaction** as the slot.
- **checkins** (append-only): `event_id` (primary key: deduplication), `doctor`, `patient`, `booking_id` or empty, `event_time`, `received_at`.
- **calls:** `doctor`, `date`, `called_at`, `patient`, `lane`: the history the queue truth and audits replay.
- **queue state** (in memory on the doctor's queue server, rebuilt from `checkins` and `calls` after a restart): the two ordered lanes and the booked run.

## 7. Step 5: the high-level design
```text
 app --search--> [slot cache] <--invalidate-- [booking service] --conditional write + idempotency row, one transaction--> [DB, by doctor]
 app --book / cancel / move--> [booking service]
 reception tablet --check-ins (buffered when offline, event id + event time)--> [queue service: one owner per doctor]
                                                                                    | two lanes + booked run, in memory
 doctor's screen --"next"--> [queue service] --who to call--> doctor's screen      | calls appended to [DB]
                                    |
                                    +--ETA changes--> [notification service] --push--> waiting patients' apps
```
- **One owner per doctor's queue:** all of a doctor's check-ins and "next" presses go to one queue server (by hashing the doctor id), so decisions for one doctor happen one at a time and never race.
- **The booking service is stateless:** correctness lives in the database's conditional write and the idempotency row, so any number of booking servers can run.

## 8. Deep dive: the rules
**Booking** (one transaction):
1. If `key` is in the idempotency table, return the stored answer. Stop.
2. `UPDATE slots SET owner = new booking WHERE slot = s AND owner IS NULL`. One row changed: insert the booking; answer = its id. No row changed: answer = "taken".
3. Store `key → answer`. Commit.

**Cancel:** mark the booking cancelled and clear the slot's owner **only if it is still this booking** (`WHERE owner = this id`).

**Check-in:** ignore an event id already seen. A booked patient is **on time** if `event time ≤ slot start + 15 min`; then they go into the booked lane, ordered by slot start. Otherwise (walk-in or late) into the walk-in lane, ordered by **event time**. Ties by patient id.

**Next patient at time `t`:**
1. `ready` = the first of the booked lane, **if** its slot has started (`slot start ≤ t`).
2. If `ready` and a walk-in are both there: the walk-in if the booked run is 3 or more, else `ready`.
3. Else `ready` if there is one; else the first walk-in; else the first of the booked lane (an **early** patient, only because nobody else is waiting).
4. A booked-lane call adds 1 to the booked run; a walk-in call sets it to 0.

**Dry run** (the demo in section 9; every consult 15 minutes; Asha 9:00 came 8:50, Ravi 9:15 came 9:05, Meena 9:30 came 9:20, Kiran 9:45 came 9:40, Divya 10:00 came 9:50, Arun 9:00 came 9:25 so he is late, walk-ins Sita 8:55 and Gopal 9:02):
1. 9:00: Asha is ready, Sita waits, run 0 → **Asha** (run 1).
2. 9:15: Ravi ready → **Ravi** (run 2). 9:30: Meena ready → **Meena** (run 3).
3. 9:45: Kiran is ready, but the run is 3 and Sita waits → **Sita** (run 0).
4. 10:00: **Kiran** (run 1). 10:15: **Divya** (run 2).
5. 10:30: nobody in the booked lane; the walk-in lane holds Gopal (9:02) and Arun (9:25) → **Gopal**, then 10:45 **Arun**.

**Edge cases:**
- **A retry after a cancel:** the stored answer is returned, even though the slot is free now. The patient asked once; a new attempt needs a new key.
- **A retry that arrives before the first request finishes:** the idempotency row is written in the same transaction, so the second one waits on the key's row (or fails on its primary key) and then reads the stored answer (how a database blocks here is from memory; it depends on the database and isolation level).
- **Late by event time, not receipt time:** a patient who checked in at 10:10 for 10:00 while the tablet was offline until 10:30 is on time.
- **An early patient with nobody else waiting** is seen early, rather than leaving the doctor idle; the moment anyone else is waiting, slot order rules again.
- **The doctor runs over 13:00:** the queue simply continues; no new bookings exist after 12:45.

## 9. The simulation: two worlds and ten planted bugs
`QueueSim` runs both worlds, checks every answer and every call, then reruns both worlds with each planted bug. `java QueueSim /tmp/s117dump.txt` also writes the requests, answers, visits, check-ins and calls for `xcheck.py`.

```java
import java.io.*;
import java.util.*;
// One clinic, 4 doctors x 20 days: booking requests with races, retries and cancellations, then the live queue of each day,
// every answer and every call checked against a truth worked out a different way; 10 planted bugs must each be caught
public class QueueSim {
    enum Bug { NONE, NO_IDEMPOTENCY, CHECK_THEN_WRITE, CANCEL_NOT_FREEING, LATE_KEEPS_PRIORITY, LATE_BY_RECEIPT, NO_FAIRNESS, COUNTER_NOT_RESET, EARLY_BOOKED_FIRST, ARRIVAL_BY_RECEIPT, NO_DEDUP }
    static Bug BUG = Bug.NONE;
    static PrintWriter dump;
    static final int SLOTS = 16, SLOT = 900, GRACE = 900, FAIR = 3, CLOSE = SLOTS * SLOT;

    // ---------- booking ----------
    record Op(char kind, int key, int key2, int slot) {}             // B = book, R = race of key and key2, T = retry of key, X = cancel key
    record Patient(int id, boolean booked, int slot, int arrival, int dur) {} // arrival < -100000 means a no-show
    record Delivery(int eventId, int patient, int eventTime, int receipt) {}
    static final class DoctorDay {
        List<Op> ops = new ArrayList<>(); Map<Integer, Integer> slotOf = new HashMap<>();
        Map<Integer, int[]> visit = new HashMap<>();                  // per request key: {arrival, dur}
        List<Patient> walkins = new ArrayList<>(); int[][] windows; double dupP; long seed;
    }
    static final class Booking { int id, key, slot; boolean active = true; Booking(int i, int k, int s) { id = i; key = k; slot = s; } }
    static final class Server {
        int[] owner = new int[SLOTS]; List<Booking> all = new ArrayList<>(); Map<Integer, Integer> idem = new HashMap<>(); // key -> booking id, or -1 for "rejected"
        Server() { Arrays.fill(owner, -1); }
        int read(int slot) { return owner[slot]; }
        boolean cas(int slot, int expect, int value) { if (owner[slot] != expect) return false; owner[slot] = value; return true; }
        // answers a booking id, or -1 for "slot taken"; a race runs the two reads first, then the two writes
        int[] book(int[] keys, int slot) {
            int n = keys.length; int[] ans = new int[n]; boolean[] cached = new boolean[n]; int[] seen = new int[n];
            for (int i = 0; i < n; i++) { Integer c = BUG == Bug.NO_IDEMPOTENCY ? null : idem.get(keys[i]); if (c != null) { ans[i] = c; cached[i] = true; } else seen[i] = read(slot); }
            for (int i = 0; i < n; i++) {
                if (cached[i]) continue;
                if (seen[i] != -1) ans[i] = -1;
                else {
                    Booking b = new Booking(all.size(), keys[i], slot);
                    boolean ok = BUG == Bug.CHECK_THEN_WRITE ? (owner[slot] = b.id) >= 0 : cas(slot, -1, b.id);
                    if (ok) { all.add(b); ans[i] = b.id; } else ans[i] = -1;
                }
                idem.put(keys[i], ans[i]);
            }
            return ans;
        }
        void cancel(int key) {
            for (Booking b : all) if (b.key == key && b.active) { b.active = false; if (BUG != Bug.CANCEL_NOT_FREEING && owner[b.slot] == b.id) owner[b.slot] = -1; }
        }
    }
    // the booking truth: one request at a time, in commit order, with plain maps
    static final class Truth {
        Integer[] holder = new Integer[SLOTS]; Map<Integer, Boolean> answer = new HashMap<>(); Map<Integer, Integer> held = new HashMap<>();
        boolean book(int key, int slot) {
            if (answer.containsKey(key)) return answer.get(key);
            boolean ok = holder[slot] == null; if (ok) { holder[slot] = key; held.put(key, slot); } answer.put(key, ok); return ok;
        }
        void cancel(int key) { Integer s = held.remove(key); if (s != null && holder[s] == key) holder[s] = null; }
    }

    // ---------- the queue ----------
    static final class Waiting { int id, slotStart, key; boolean bookedLane; Waiting(int i, boolean b, int s, int k) { id = i; bookedLane = b; slotStart = s; key = k; } }
    static final class Queue {                                         // production: two ordered sets kept up to date as check-ins arrive
        TreeSet<Waiting> booked = new TreeSet<>(Comparator.comparingInt((Waiting w) -> w.slotStart).thenComparingInt(w -> w.id));
        TreeSet<Waiting> walk = new TreeSet<>(Comparator.comparingInt((Waiting w) -> w.key).thenComparingInt(w -> w.id));
        Set<Integer> seenEvents = new HashSet<>(); int consecutive = 0;
        void checkIn(Delivery d, Patient p) {
            if (BUG != Bug.NO_DEDUP && !seenEvents.add(d.eventId())) return;
            int when = BUG == Bug.LATE_BY_RECEIPT ? d.receipt() : d.eventTime();
            boolean onTime = p.booked() && (BUG == Bug.LATE_KEEPS_PRIORITY || when <= p.slot() * SLOT + GRACE);
            if (onTime) booked.add(new Waiting(p.id(), true, p.slot() * SLOT, 0));
            else walk.add(new Waiting(p.id(), false, 0, BUG == Bug.ARRIVAL_BY_RECEIPT ? d.receipt() : d.eventTime()));
        }
        Waiting next(int t) {
            Waiting b = booked.isEmpty() ? null : booked.first(), w = walk.isEmpty() ? null : walk.first();
            Waiting ready = b != null && (BUG == Bug.EARLY_BOOKED_FIRST || b.slotStart <= t) ? b : null, pick;
            if (ready != null && w != null) pick = consecutive >= FAIR && BUG != Bug.NO_FAIRNESS ? w : ready;
            else if (ready != null) pick = ready; else if (w != null) pick = w; else pick = b;  // an early patient only when nobody else waits
            if (pick == null) return null;
            if (pick.bookedLane) { booked.remove(pick); consecutive++; } else { walk.remove(pick); if (BUG != Bug.COUNTER_NOT_RESET) consecutive = 0; }
            return pick;
        }
    }
    // the queue truth: from scratch at every call, from all deliveries and the call history, by sorting everyone known
    static int truthNext(int t, List<Delivery> dl, Map<Integer, Patient> pat, List<Integer> history) {
        Map<Integer, Delivery> first = new HashMap<>();
        for (Delivery d : dl) if (d.receipt() <= t) first.merge(d.patient(), d, (a, c) -> a.receipt() <= c.receipt() ? a : c);
        Set<Integer> called = new HashSet<>(history);
        List<int[]> bl = new ArrayList<>(), wl = new ArrayList<>();       // {slotStart or arrival, id}
        for (Delivery d : first.values()) {
            if (called.contains(d.patient())) continue; Patient p = pat.get(d.patient());
            if (onTimeTruth(p)) bl.add(new int[]{p.slot() * SLOT, p.id()}); else wl.add(new int[]{p.arrival(), p.id()});
        }
        Comparator<int[]> c = (x, y) -> x[0] != y[0] ? Integer.compare(x[0], y[0]) : Integer.compare(x[1], y[1]);
        bl.sort(c); wl.sort(c);
        int run = 0; for (int i = history.size() - 1; i >= 0 && onTimeTruth(pat.get(history.get(i))); i--) run++;
        boolean ready = !bl.isEmpty() && bl.get(0)[0] <= t;
        if (ready && !wl.isEmpty()) return run >= FAIR ? wl.get(0)[1] : bl.get(0)[1];
        if (ready) return bl.get(0)[1];
        if (!wl.isEmpty()) return wl.get(0)[1];
        return bl.isEmpty() ? -1 : bl.get(0)[1];
    }
    static boolean onTimeTruth(Patient p) { return p.booked() && p.arrival() - p.slot() * SLOT <= GRACE; }

    // ---------- the worlds ----------
    record World(String name, List<List<DoctorDay>> days) {}
    static World make(String name, long seed, boolean busy) {
        Random r = new Random(seed); List<List<DoctorDay>> days = new ArrayList<>();
        int nreq = busy ? 18 : 14; double raceP = busy ? .30 : .15, retryP = busy ? .25 : .15, cancelP = busy ? .15 : .10;
        for (int day = 0; day < 20; day++) {
            int nw = busy ? 1 + r.nextInt(3) : r.nextInt(2); int[][] win = new int[nw][];
            for (int i = 0; i < nw; i++) { int s = r.nextInt(CLOSE); win[i] = new int[]{s, s + (busy ? 600 + r.nextInt(1801) : 300 + r.nextInt(901))}; }
            List<DoctorDay> docs = new ArrayList<>();
            for (int doc = 0; doc < 4; doc++) {
                DoctorDay dd = new DoctorDay(); dd.windows = win; dd.dupP = busy ? .25 : .08; dd.seed = r.nextLong();
                int key = 0; List<int[]> later = new ArrayList<>();          // {due, kind, key}
                for (int i = 0; i < nreq; i++) {
                    for (Iterator<int[]> it = later.iterator(); it.hasNext(); ) { int[] l = it.next(); if (l[0] <= i) { dd.ops.add(new Op((char) l[1], l[2], -1, dd.slotOf.get(l[2]))); it.remove(); } }
                    int slot = r.nextBoolean() ? r.nextInt(SLOTS) : Math.min(r.nextInt(SLOTS), r.nextInt(SLOTS));
                    int[] keys = r.nextDouble() < raceP ? new int[]{key++, key++} : new int[]{key++};
                    dd.ops.add(keys.length == 2 ? new Op('R', keys[0], keys[1], slot) : new Op('B', keys[0], -1, slot));
                    for (int k : keys) {
                        dd.slotOf.put(k, slot);
                        if (r.nextDouble() < retryP) later.add(new int[]{i + 1 + r.nextInt(3), 'T', k});
                        if (r.nextDouble() < cancelP) later.add(new int[]{i + 2 + r.nextInt(5), 'X', k});
                        int u = r.nextInt(100), arr = u < 8 ? Integer.MIN_VALUE : u < 18 ? slot * SLOT + GRACE + 1 + r.nextInt(2700) : slot * SLOT - 1200 + r.nextInt(1801);
                        dd.visit.put(k, new int[]{arr, 300 + r.nextInt(1201)});
                    }
                }
                later.sort(Comparator.comparingInt((int[] l) -> l[0]));
                for (int[] l : later) dd.ops.add(new Op((char) l[1], l[2], -1, dd.slotOf.get(l[2])));
                int walk = busy ? 7 + r.nextInt(6) : 4 + r.nextInt(5);
                for (int i = 0; i < walk; i++) dd.walkins.add(new Patient(1000 + i, false, -1, r.nextInt(12_601), 300 + r.nextInt(1201)));
                docs.add(dd);
            }
            days.add(docs);
        }
        return new World(name, days);
    }

    static long[] stats;                                                 // filled by the correct run, for the printout
    // returns {wrong booking answers, double-booked slots, wrong calls, called twice, never called}
    static long[] run(World w, boolean print) {
        long[] bad = new long[5]; stats = new long[16]; long bookedWaitSum = 0, walkWaitSum = 0;
        for (int day = 0; day < w.days().size(); day++) for (int doc = 0; doc < 4; doc++) {
            DoctorDay dd = w.days().get(day).get(doc); Server s = new Server(); Truth tr = new Truth();
            if (dump != null) dump.println("DAY " + day + " " + doc);
            for (Op op : dd.ops) {
                if (op.kind() == 'X') { s.cancel(op.key()); tr.cancel(op.key()); stats[3]++; if (dump != null) dump.println("X " + op.key()); continue; }
                int[] keys = op.kind() == 'R' ? new int[]{op.key(), op.key2()} : new int[]{op.key()};
                int[] ans = s.book(keys, op.slot());
                if (op.kind() == 'R') stats[1]++; if (op.kind() == 'T') stats[2]++; else stats[0] += keys.length;
                for (int i = 0; i < keys.length; i++) {
                    boolean want = tr.book(keys[i], op.slot()); if (want != (ans[i] >= 0)) bad[0]++;
                    if (dump != null) dump.println("K " + op.kind() + " " + keys[i] + " " + op.slot() + " " + ans[i]);
                }
            }
            int[] perSlot = new int[SLOTS]; Map<Integer, Patient> pat = new HashMap<>(); List<Patient> came = new ArrayList<>();
            for (Booking b : s.all) if (b.active) { perSlot[b.slot]++; stats[4]++; int[] v = dd.visit.get(b.key); Patient p = new Patient(b.key, true, b.slot, v[0], v[1]); pat.put(p.id(), p); if (v[0] != Integer.MIN_VALUE) came.add(p); else stats[5]++; }
            for (int c : perSlot) if (c > 1) bad[1] += c - 1;
            for (Patient p : dd.walkins) { pat.put(p.id(), p); came.add(p); }
            stats[7] += dd.walkins.size();
            Random r = new Random(dd.seed); List<Delivery> dl = new ArrayList<>(); int ev = 0;
            came.sort(Comparator.comparingInt(Patient::id));
            for (Patient p : came) {
                if (p.booked() && !onTimeTruth(p)) stats[6]++;
                int rc = p.arrival() + r.nextInt(6);
                for (int[] wi : dd.windows) if (p.arrival() >= wi[0] && p.arrival() < wi[1]) { rc = wi[1] + r.nextInt(30); stats[8]++; }
                dl.add(new Delivery(ev, p.id(), p.arrival(), rc));
                if (r.nextDouble() < dd.dupP) { dl.add(new Delivery(ev, p.id(), p.arrival(), rc + 1 + r.nextInt(900))); stats[9]++; }
                ev++;
            }
            dl.sort(Comparator.comparingInt(Delivery::receipt).thenComparingInt(Delivery::eventId));
            if (dump != null) { for (Patient p : came) dump.println("P " + p.id() + " " + (p.booked() ? p.slot() : -1) + " " + p.arrival() + " " + p.dur()); for (Delivery d : dl) dump.println("V " + d.eventId() + " " + d.patient() + " " + d.eventTime() + " " + d.receipt()); }
            Queue q = new Queue(); List<Integer> history = new ArrayList<>(); int t = 0, i = 0, finish = 0; Map<Integer, Integer> calls = new HashMap<>();
            while (true) {
                while (i < dl.size() && dl.get(i).receipt() <= t) { q.checkIn(dl.get(i), pat.get(dl.get(i).patient())); i++; }
                int want = truthNext(t, dl, pat, history);
                Waiting x = q.next(t);
                if (x == null) { if (want != -1) bad[2]++; if (i == dl.size()) break; t = Math.max(t, dl.get(i).receipt()); continue; }
                if (x.id != want) bad[2]++;
                Patient p = pat.get(x.id); history.add(x.id); calls.merge(x.id, 1, Integer::sum);
                if (dump != null) dump.println("C " + t + " " + x.id);
                if (p.booked() && onTimeTruth(p)) { bookedWaitSum += t - Math.max(p.arrival(), p.slot() * SLOT); stats[10] = Math.max(stats[10], t - Math.max(p.arrival(), p.slot() * SLOT)); stats[12]++; if (t < p.slot() * SLOT) stats[14]++; }
                else { walkWaitSum += t - p.arrival(); stats[11] = Math.max(stats[11], t - p.arrival()); stats[13]++; }
                t += p.dur(); finish = t;
            }
            stats[15] = Math.max(stats[15], finish - CLOSE);              // when the last consult ended (not a late duplicate's arrival)
            for (int c : calls.values()) if (c > 1) bad[3] += c - 1;
            for (Patient p : came) if (!calls.containsKey(p.id())) bad[4]++;
        }
        if (print) {
            System.out.printf("%s: booking requests %,d (%,d races, %,d retries, %,d cancellations), %,d bookings kept, %,d no-shows%n", w.name(), stats[0], stats[1], stats[2], stats[3], stats[4], stats[5]);
            System.out.printf("  %,d walk-ins, %,d late booked patients; %,d check-ins sent while the tablet was offline, %,d sent twice%n", stats[7], stats[6], stats[8], stats[9]);
            System.out.printf("  on-time booked: %,d seen (%,d early), wait %.1f min on average, %d min at most; walk-ins and late: %,d seen, wait %.1f min on average, %d min at most; latest finish %d min after 13:00%n",
                stats[12], stats[14], bookedWaitSum / 60.0 / stats[12], stats[10] / 60, stats[13], walkWaitSum / 60.0 / stats[13], stats[11] / 60, stats[15] / 60);
        }
        return bad;
    }

    static String hm(int t) { int m = Math.floorDiv(t, 60) + 9 * 60; return String.format("%02d:%02d", m / 60, m % 60); }
    public static void main(String[] args) throws IOException {
        System.out.println("== booking one slot: a race and a retry ==");
        for (Bug b : new Bug[]{Bug.NONE, Bug.CHECK_THEN_WRITE, Bug.NO_IDEMPOTENCY}) {
            BUG = b; Server s = new Server(); int[] race = s.book(new int[]{1, 2}, 4); int[] retry = s.book(new int[]{1}, 4);
            System.out.printf("  %-16s Asha and Ravi both ask for 10:00 at once -> Asha %s, Ravi %s; Asha's phone retries -> %s; bookings for 10:00: %d%n", b == Bug.NONE ? "correct:" : b + ":",
                race[0] >= 0 ? "booked #" + race[0] : "taken", race[1] >= 0 ? "booked #" + race[1] : "taken", retry[0] >= 0 ? "booked #" + retry[0] : "taken",
                s.all.stream().filter(x -> x.slot == 4).count());
        }
        BUG = Bug.NONE;
        System.out.println("== the queue rule, by hand (15-minute consults) ==");
        Patient[] ps = {new Patient(1, true, 0, -600, 900), new Patient(2, true, 1, 300, 900), new Patient(3, true, 2, 1200, 900), new Patient(4, true, 3, 2400, 900),
            new Patient(5, true, 4, 3000, 900), new Patient(6, true, 0, 1500, 900), new Patient(1000, false, -1, -300, 900), new Patient(1001, false, -1, 120, 900)};
        String[] nm = {"", "Asha (9:00)", "Ravi (9:15)", "Meena (9:30)", "Kiran (9:45)", "Divya (10:00)", "Late Arun (9:00, came 9:25)"};
        Map<Integer, Patient> pat = new HashMap<>(); List<Delivery> dl = new ArrayList<>(); int e = 0;
        for (Patient p : ps) { pat.put(p.id(), p); dl.add(new Delivery(e++, p.id(), p.arrival(), p.arrival())); }
        dl.sort(Comparator.comparingInt(Delivery::receipt));
        Queue q = new Queue(); List<Integer> hist = new ArrayList<>(); int t = 0, i = 0; StringBuilder order = new StringBuilder();
        while (true) {
            while (i < dl.size() && dl.get(i).receipt() <= t) { q.checkIn(dl.get(i), pat.get(dl.get(i).patient())); i++; }
            int want = truthNext(t, dl, pat, hist); Waiting x = q.next(t);
            if (x == null) { if (i == dl.size()) break; t = dl.get(i).receipt(); continue; }
            String who = x.id >= 1000 ? (x.id == 1000 ? "walk-in Sita (8:55)" : "walk-in Gopal (9:02)") : nm[x.id];
            System.out.printf("  %s call %-28s (truth agrees: %b)%n", hm(t), who, want == x.id); hist.add(x.id); t += pat.get(x.id).dur();
        }
        World[] ws = {make("normal month", 117_001, false), make("busy month, flaky tablet", 117_002, true)};
        String[] names = {"wrong booking answers", "double-booked slots", "wrong calls", "called twice", "never called"};
        if (args.length > 0) dump = new PrintWriter(new FileWriter(args[0]));
        for (World w : ws) {
            if (dump != null) dump.println("WORLD " + w.name());
            long[] r = run(w, true); StringBuilder sb = new StringBuilder("  checks:");
            for (int k = 0; k < r.length; k++) sb.append(k == 0 ? " " : ", ").append(names[k]).append(' ').append(r[k]);
            System.out.println(sb);
        }
        if (dump != null) { dump.close(); dump = null; }
        System.out.println("== planted bugs (normal / busy-flaky; only the checks that failed) ==");
        int caught = 0;
        for (Bug b : Bug.values()) {
            if (b == Bug.NONE) continue; BUG = b; StringBuilder sb = new StringBuilder(); boolean any = false;
            for (World w : ws) {
                long[] r = run(w, false); StringBuilder p = new StringBuilder();
                for (int k = 0; k < r.length; k++) if (r[k] != 0) { p.append(p.length() > 0 ? ", " : "").append(names[k]).append(' ').append(r[k]); any = true; }
                sb.append(sb.length() > 0 ? " / " : "").append(p.length() > 0 ? p : "nothing");
            }
            if (any) caught++;
            System.out.println("  " + b + ": " + sb);
        }
        BUG = Bug.NONE;
        System.out.println("caught " + caught + " of " + (Bug.values().length - 1));
    }
}
```

Real output (JDK 21):

```text
== booking one slot: a race and a retry ==
  correct:         Asha and Ravi both ask for 10:00 at once -> Asha booked #0, Ravi taken; Asha's phone retries -> booked #0; bookings for 10:00: 1
  CHECK_THEN_WRITE: Asha and Ravi both ask for 10:00 at once -> Asha booked #0, Ravi booked #1; Asha's phone retries -> booked #0; bookings for 10:00: 2
  NO_IDEMPOTENCY:  Asha and Ravi both ask for 10:00 at once -> Asha booked #0, Ravi taken; Asha's phone retries -> taken; bookings for 10:00: 1
== the queue rule, by hand (15-minute consults) ==
  09:00 call Asha (9:00)                  (truth agrees: true)
  09:15 call Ravi (9:15)                  (truth agrees: true)
  09:30 call Meena (9:30)                 (truth agrees: true)
  09:45 call walk-in Sita (8:55)          (truth agrees: true)
  10:00 call Kiran (9:45)                 (truth agrees: true)
  10:15 call Divya (10:00)                (truth agrees: true)
  10:30 call walk-in Gopal (9:02)         (truth agrees: true)
  10:45 call Late Arun (9:00, came 9:25)  (truth agrees: true)
normal month: booking requests 1,264 (144 races, 185 retries, 124 cancellations), 692 bookings kept, 55 no-shows
  487 walk-ins, 64 late booked patients; 32 check-ins sent while the tablet was offline, 88 sent twice
  on-time booked: 573 seen (120 early), wait 5.8 min on average, 52 min at most; walk-ins and late: 551 seen, wait 28.5 min on average, 162 min at most; latest finish 66 min after 13:00
  checks: wrong booking answers 0, double-booked slots 0, wrong calls 0, called twice 0, never called 0
busy month, flaky tablet: booking requests 1,895 (455 races, 470 retries, 284 cancellations), 776 bookings kept, 60 no-shows
  733 walk-ins, 77 late booked patients; 225 check-ins sent while the tablet was offline, 379 sent twice
  on-time booked: 639 seen (53 early), wait 10.3 min on average, 52 min at most; walk-ins and late: 810 seen, wait 55.9 min on average, 202 min at most; latest finish 122 min after 13:00
  checks: wrong booking answers 0, double-booked slots 0, wrong calls 0, called twice 0, never called 0
== planted bugs (normal / busy-flaky; only the checks that failed) ==
  NO_IDEMPOTENCY: wrong booking answers 114 / wrong booking answers 216
  CHECK_THEN_WRITE: wrong booking answers 118, double-booked slots 81 / wrong booking answers 397, double-booked slots 197
  CANCEL_NOT_FREEING: wrong booking answers 27 / wrong booking answers 58
  LATE_KEEPS_PRIORITY: wrong calls 45 / wrong calls 74
  LATE_BY_RECEIPT: nothing / wrong calls 64
  NO_FAIRNESS: wrong calls 31 / wrong calls 58
  COUNTER_NOT_RESET: wrong calls 219 / wrong calls 491
  EARLY_BOOKED_FIRST: wrong calls 52 / wrong calls 84
  ARRIVAL_BY_RECEIPT: wrong calls 1 / wrong calls 18
  NO_DEDUP: wrong calls 35, called twice 35 / wrong calls 79, called twice 79
caught 10 of 10
```

**Reading the output:**
- **The booking demo:** with the conditional write, the race gives the slot to Asha and "taken" to Ravi, and Asha's retry gets **the same booking #0**. With `CHECK_THEN_WRITE` both are told "booked": two bookings for one slot (and Ravi's write overwrote Asha's owner). With `NO_IDEMPOTENCY` Asha holds booking #0 but her retry says **"taken"**: her own booking blocks her, and the app shows her a failure.
- **The queue demo** is the dry run of section 8, and the truth agrees at every call.
- **Normal month:** 1,264 booking requests (144 races, 185 retries, 124 cancellations), 692 bookings kept, 55 no-shows; 487 walk-ins and 64 late patients. On-time booked patients waited **5.8 minutes** on average (52 at most); walk-ins and late patients **28.5 minutes** (162 at most). The latest doctor finished 66 minutes after 13:00. **0** wrong answers, 0 double-booked slots, 0 wrong calls, nobody called twice, nobody forgotten.
- **Busy month with a flaky tablet:** 455 races and 470 retries, 225 check-ins delivered after an offline window and 379 delivered twice: still **0** everywhere. Walk-ins waited 55.9 minutes on average (202 at most): the fairness rule keeps them moving, but a full appointment book still makes walk-ins wait. The fix is capacity (fewer slots for booking, a second doctor), not the queue rule.
- **The bugs:**
  - `NO_IDEMPOTENCY` (114 / 216 wrong answers): retries are answered "taken".
  - `CHECK_THEN_WRITE` (118 / 397 wrong answers, 81 / 197 double-booked slots): the race lets both through.
  - `CANCEL_NOT_FREEING` (27 / 58): cancelled slots stay blocked, later requests are wrongly refused.
  - `LATE_KEEPS_PRIORITY` (45 / 74 wrong calls), `NO_FAIRNESS` (31 / 58), `COUNTER_NOT_RESET` (219 / 491), `EARLY_BOOKED_FIRST` (52 / 84): the order is wrong.
  - `LATE_BY_RECEIPT` (nothing / 64) and `ARRIVAL_BY_RECEIPT` (1 / 18): only show when check-ins are delayed, so mostly in the flaky world. A test with a perfect network would miss them.
  - `NO_DEDUP` (35 / 79 wrong calls and the same number called twice): a duplicate check-in that arrives after the patient was seen puts them back in the queue.

**The independent check, `xcheck.py`:**

```python
# Independent check of QueueSim's dump, in Python: redo every booking answer and every doctor's whole day of calls
import sys
SLOT, GRACE, FAIR, SLOTS = 900, 900, 3, 16
def plan(pats, dels, variant=None):
    # pats: id -> (slot or -1, arrival, dur); dels: list of (eventId, patient, eventTime, receipt) in receipt order
    first = {}
    for ev, p, et, rc in dels:
        if p not in first: first[p] = rc
    def lane(p):
        slot, arr, _ = pats[p]
        return 'B' if slot >= 0 and (variant == 'late keeps priority' or arr - slot * SLOT <= GRACE) else 'W'
    calls, called, t, run = [], set(), 0, 0
    while True:
        wait = [p for p, rc in first.items() if rc <= t and p not in called]
        if not wait:
            later = [rc for rc in first.values() if rc > t]
            if not later: return calls
            t = min(later); continue
        bs = sorted((pats[p][0] * SLOT, p) for p in wait if lane(p) == 'B')
        key = (lambda p: first[p]) if variant == 'walk-ins by receipt' else (lambda p: pats[p][1])
        ws = sorted((key(p), p) for p in wait if lane(p) == 'W')
        ready = bool(bs) and bs[0][0] <= t
        if ready and ws: pick = ws[0][1] if run >= FAIR and variant != 'no fairness' else bs[0][1]
        elif ready: pick = bs[0][1]
        elif ws: pick = ws[0][1]
        else: pick = bs[0][1]
        run = run + 1 if lane(pick) == 'B' else 0
        calls.append((t, pick)); called.add(pick); t += pats[pick][2]
def main(path):
    worlds = []; cur = None; day = None
    for line in open(path):
        f = line.split()
        if f[0] == 'WORLD': cur = {'name': ' '.join(f[1:]), 'days': []}; worlds.append(cur)
        elif f[0] == 'DAY': day = {'K': [], 'P': {}, 'V': [], 'C': []}; cur['days'].append(day)
        elif f[0] == 'K': day['K'].append(('K', f[1], int(f[2]), int(f[3]), int(f[4])))
        elif f[0] == 'X': day['K'].append(('X', None, int(f[1]), None, None))
        elif f[0] == 'P': day['P'][int(f[1])] = (int(f[2]), int(f[3]), int(f[4]))
        elif f[0] == 'V': day['V'].append(tuple(map(int, f[1:])))
        elif f[0] == 'C': day['C'].append((int(f[1]), int(f[2])))
    for w in worlds:
        n_ans = bad_ans = dbl = n_calls = bad_days = 0; diff = {v: 0 for v in ['walk-ins by receipt', 'no fairness', 'late keeps priority']}
        for d in w['days']:
            holder, answer, held, active = {}, {}, {}, {}
            for kind, k2, key, slot, ans in d['K']:
                if kind == 'X':
                    s = held.pop(key, None)
                    if s is not None and holder.get(s) == key: del holder[s]
                    for b in active:
                        if active[b][0] == key: active[b] = (key, None)
                    continue
                n_ans += 1
                if key in answer: want = answer[key]
                else:
                    want = slot not in holder
                    if want: holder[slot] = key; held[key] = slot
                    answer[key] = want
                if want != (ans >= 0): bad_ans += 1
                if ans >= 0 and ans not in active: active[ans] = (key, slot)
            per = {}
            for key, slot in active.values():
                if slot is not None: per[slot] = per.get(slot, 0) + 1
            dbl += sum(c - 1 for c in per.values() if c > 1)
            mine = plan(d['P'], d['V']); n_calls += len(d['C'])
            if mine != d['C']: bad_days += 1
            for v in diff: diff[v] += sum(1 for a, b in zip(plan(d['P'], d['V'], v), d['C']) if a[1] != b[1])
        print(f"{w['name']}: booking answers {n_ans:,}, differing {bad_ans}; double-booked slots {dbl}; calls {n_calls:,} on {len(w['days'])} doctor-days, days differing {bad_days}")
        for v, c in diff.items(): print(f"  [if {v}] calls in a different place: {c}")
main(sys.argv[1])
```

Output on the dump of the same run:

```text
normal month: booking answers 1,449, differing 0; double-booked slots 0; calls 1,124 on 80 doctor-days, days differing 0
  [if walk-ins by receipt] calls in a different place: 2
  [if no fairness] calls in a different place: 53
  [if late keeps priority] calls in a different place: 112
busy month, flaky tablet: booking answers 2,365, differing 0; double-booked slots 0; calls 1,449 on 80 doctor-days, days differing 0
  [if walk-ins by receipt] calls in a different place: 36
  [if no fairness] calls in a different place: 90
  [if late keeps priority] calls in a different place: 226
```

- Every booking answer (1,449 and 2,365, including retries) and every doctor's **whole day of calls with their times** (1,124 and 1,449 calls on 80 doctor-days each) agree with the Python replay.
- The three "if" lines rerun the Python plan with a wrong rule and count calls that land in a different place: the check would notice each of them.

## 10. Deep dive: why the booking is one conditional write, and what idempotency really stores
- **Read-then-write is two steps:** between "is it free?" and "make it mine", another request can do the same. Every time two requests overlap like that, both win (`CHECK_THEN_WRITE`: 81 and 197 double-booked slots). Rare in testing, common at a 9 a.m. rush.
- **The fix is to let the database decide:** a conditional `UPDATE ... WHERE owner IS NULL`, a unique index on `(doctor, date, slot)` for active bookings, or a row lock (`SELECT ... FOR UPDATE`). All three make "check and take" one step (from memory, standard SQL). The conditional update is the simplest and holds no lock while the app waits.
- **Why not a lock in the app server?** There are many booking servers; a lock in one of them doesn't stop another. A distributed lock (Day 38) works but adds a service that can fail; the database row is already the single place of truth.
- **What the idempotency row stores:** the **answer**, not just "seen". If it stored only "seen", the retry couldn't say which booking you have. If it stored nothing, a retry would read its own booking as "taken" (`NO_IDEMPOTENCY`: 114 and 216 wrong answers), or, if the slot had been freed in between, book a **second** slot.
- **Same transaction:** if the booking committed but the idempotency row didn't, the retry books again. Writing both in one transaction removes that gap.
- **Rejections are stored too:** a retry of a refused request is refused again, even if the slot became free later. The patient sees one consistent answer; "try again" in the app makes a new key.
- **Cancel only your own owner:** `WHERE owner = this booking` stops a cancel from freeing a slot someone else holds now (and `CANCEL_NOT_FREEING` shows the opposite mistake: 27 and 58 refused requests for slots that were free).

## 11. Deep dive: picking the next patient, timed
Two ways to pick: sort everyone at every call (what the truth does), or keep the two lanes in ordered sets as check-ins arrive (what the server does):

```java
import java.util.*;
// Picking the next patient with n people waiting, timed: sort everyone at every call, versus two ordered sets kept up to date
public class QBench {
    // a waiting patient: {lane 0 = booked on time / 1 = walk-in or late, key = slot start or arrival, id}
    static int[] sortPick(List<int[]> wait, int t, int run) {
        List<int[]> b = new ArrayList<>(), w = new ArrayList<>();
        for (int[] p : wait) (p[0] == 0 ? b : w).add(p);
        Comparator<int[]> c = (x, y) -> x[1] != y[1] ? Integer.compare(x[1], y[1]) : Integer.compare(x[2], y[2]);
        b.sort(c); w.sort(c);
        boolean ready = !b.isEmpty() && b.get(0)[1] <= t;
        int[] pick = ready && !w.isEmpty() ? (run >= 3 ? w.get(0) : b.get(0)) : ready ? b.get(0) : !w.isEmpty() ? w.get(0) : b.get(0);
        wait.remove(pick); return pick;
    }
    static final Comparator<int[]> C = (x, y) -> x[1] != y[1] ? Integer.compare(x[1], y[1]) : Integer.compare(x[2], y[2]);
    static int[] setPick(TreeSet<int[]> b, TreeSet<int[]> w, int t, int run) {
        boolean ready = !b.isEmpty() && b.first()[1] <= t;
        int[] pick = ready && !w.isEmpty() ? (run >= 3 ? w.first() : b.first()) : ready ? b.first() : !w.isEmpty() ? w.first() : b.first();
        (pick[0] == 0 ? b : w).remove(pick); return pick;
    }
    public static void main(String[] args) {
        for (int n : new int[]{10, 100, 1000}) {
            Random r = new Random(117); int calls = 200_000 / n * 10 + 2_000;
            int[][] arrivals = new int[n + calls][]; for (int i = 0; i < arrivals.length; i++) arrivals[i] = new int[]{r.nextInt(3) == 0 ? 1 : 0, r.nextInt(1_000_000), i};
            long[] best = {Long.MAX_VALUE, Long.MAX_VALUE}; long checksum0 = 0, checksum1 = 0;
            for (int round = 0; round < 6; round++) {                       // round 0 warms the JIT up; the best of rounds 1-5 is printed
                List<int[]> wait = new ArrayList<>(); for (int i = 0; i < n; i++) wait.add(arrivals[i]);
                long t0 = System.nanoTime(), cs = 0; int run = 0;
                for (int k = 0; k < calls; k++) { int[] p = sortPick(wait, 500_000, run); run = p[0] == 0 ? run + 1 : 0; cs += p[2]; wait.add(arrivals[n + k]); }
                long el = System.nanoTime() - t0; if (round > 0) best[0] = Math.min(best[0], el / calls); checksum0 = cs;
                TreeSet<int[]> b = new TreeSet<>(C), w = new TreeSet<>(C); for (int i = 0; i < n; i++) (arrivals[i][0] == 0 ? b : w).add(arrivals[i]);
                t0 = System.nanoTime(); cs = 0; run = 0;
                for (int k = 0; k < calls; k++) { int[] p = setPick(b, w, 500_000, run); run = p[0] == 0 ? run + 1 : 0; cs += p[2]; int[] a = arrivals[n + k]; (a[0] == 0 ? b : w).add(a); }
                el = System.nanoTime() - t0; if (round > 0) best[1] = Math.min(best[1], el / calls); checksum1 = cs;
            }
            System.out.printf("n = %,d waiting (%,d calls; same sum of picked ids in both: %b)%n", n, calls, checksum0 == checksum1);
            System.out.printf("  sort everyone at every call: %,d ns per call%n", best[0]);
            System.out.printf("  two ordered sets:            %,d ns per call%n", best[1]);
        }
    }
}
```

Real output (JDK 21):

```text
n = 10 waiting (202,000 calls; same sum of picked ids in both: true)
  sort everyone at every call: 210 ns per call
  two ordered sets:            47 ns per call
n = 100 waiting (22,000 calls; same sum of picked ids in both: true)
  sort everyone at every call: 2,776 ns per call
  two ordered sets:            48 ns per call
n = 1,000 waiting (4,000 calls; same sum of picked ids in both: true)
  sort everyone at every call: 75,091 ns per call
  two ordered sets:            123 ns per call
```

**Reading the output:**
- **Sort everyone** (205–224 / 2,664–3,015 / 56,239–75,091 ns for 10 / 100 / 1,000 waiting): O(n log n) per call; fine for a clinic, slow for a big hospital's single queue.
- **Two ordered sets** (38–50 / 42–48 / 104–123 ns): O(log n) per call and per check-in.
- **For one doctor (a few dozen people)** both take at most a few microseconds: the choice is about clarity. The program uses the sets on the server and the slow sort as the truth, so a mistake in one doesn't hide in the other.

## 12. Deep dive: check-ins from a flaky tablet, and the ETA
- **The tablet keeps working offline:** it stores check-ins with an event id and the event time, and sends them when it reconnects, possibly twice (it can't know if the first send landed).
- **Event time decides:** lateness and walk-in order come from when the patient really arrived. Using the receipt time makes a patient who arrived at 10:10 for 10:00 "late" just because the Wi-Fi was down (`LATE_BY_RECEIPT`), or puts a walk-in behind people who came after them (`ARRIVAL_BY_RECEIPT`).
- **Deduplicate by event id, forever (for the day):** a duplicate that arrives after the patient was seen must not add them again (`NO_DEDUP`: 35 and 79 patients called twice). "Is this patient already waiting?" is not enough.
- **The tablet's clock:** event times are only as good as the tablet's clock. Keep it synced (NTP, from memory), and have the server reject event times in the future or before the clinic opened.
- **If the server is unreachable for long:** the receptionist can run the queue from the tablet with the same rule (it has every check-in); calls made there are uploaded later. Then the server only records, it doesn't decide, until the tablet is back.
- **ETA:** the server keeps the last 10 consult times of the doctor (starting at 12 minutes before there are any). For a patient with `a` people ahead, `ETA = now + max(0, average − time the current consult has run) + a × average`. It is an estimate: walk-ins added ahead by the fairness rule and long consults move it.
- **Push, not poll:** recompute everyone's ETA after each call or check-in, and push only to patients whose ETA moved by 5 minutes or more, plus a "you're next" message. The app polls slowly (every few minutes) as a safety net.

## 13. Failures
| Failure | What happens | What saves you |
|---|---|---|
| Two patients tap one slot at once | both could get it | one conditional write; the second gets "taken" |
| The app times out and retries | a second booking, or "taken" for your own slot | the idempotency key returns the stored answer |
| Booking committed, answer lost | the patient doesn't know they booked | the retry with the same key returns the booking id |
| A cancel races with a new booking | the new owner's slot freed by mistake | clear the owner only `WHERE owner = this booking` |
| The tablet goes offline | check-ins arrive late | buffered with event times; order and lateness from event time |
| A check-in is sent twice | the patient queued twice | deduplicate by event id for the whole day |
| The queue server crashes | the lanes in memory are lost | rebuild from `checkins` and `calls`: the same rule gives the same lanes |
| Two queue servers think they own a doctor | two "next" answers | one owner per doctor with a lease, and calls written with a version check |
| The doctor is very late or leaves | ETAs are wrong; people wait | push a delay message; offer to move bookings |
| The slot cache is stale | a patient taps a slot that's gone | the booking still goes to the database and answers "taken"; refresh the list |

## 14. Java built-ins used today, explained
| API | What it does here |
|---|---|
| `TreeSet` with `Comparator.comparingInt(...).thenComparingInt(...)` | each lane in order (slot start or arrival, ties by patient id); `first()` and `remove()` are O(log n) |
| `HashSet<Integer>.add` | `false` for an event id already handled: deduplication |
| `HashMap.merge(key, d, (a, c) -> ...)` | the truth keeps each patient's earliest delivery |
| `HashMap<Integer, Integer>` `idem` | idempotency key → booking id, or −1 for "taken" |
| `record Op(...)`, `record Patient(...)`, `record Delivery(...)` | small immutable values with `equals`, `hashCode` and getters made for you |
| `Integer[] holder` in the truth | `null` means free; a different representation from the server's `int[] owner` with −1 |
| `Math.floorDiv(t, 60)` | minutes for times before 9:00 (negative seconds) without rounding the wrong way |
| `Random(seed)` | the same world every run; each doctor-day has its own seed, so a bug can't shift later days' random numbers |

## 15. Common mistakes
1. **Read, then write** for a booking (`CHECK_THEN_WRITE`).
2. **No idempotency key,** or storing "seen" without the answer (`NO_IDEMPOTENCY`).
3. **Cancels that don't free the slot** (`CANCEL_NOT_FREEING`), or that free someone else's.
4. **Late patients keeping their slot's priority** (`LATE_KEEPS_PRIORITY`): punctual patients pay for it.
5. **Lateness or walk-in order from the receipt time** (`LATE_BY_RECEIPT`, `ARRIVAL_BY_RECEIPT`).
6. **No fairness for walk-ins** (`NO_FAIRNESS`), or a run counter that never resets (`COUNTER_NOT_RESET`).
7. **Seeing early patients before their slot** while walk-ins wait (`EARLY_BOOKED_FIRST`).
8. **Deduplicating by "already waiting"** instead of by event id (`NO_DEDUP`).
9. **Testing with a perfect network:** two of the ten bugs barely show without offline windows.
10. **Polling the queue every few seconds** from every phone, instead of pushing changes.

## 16. Every-corner checklist
- [ ] Booking = one conditional write (or unique index), plus the idempotency row, in one transaction.
- [ ] Stored answers for retries, including "taken"; a new attempt gets a new key.
- [ ] Cancel frees the slot only if this booking still owns it; move = take new + free old in one transaction.
- [ ] On time = event time ≤ slot start + grace; late joins the walk-in lane at its event time.
- [ ] Next: ready booked vs walk-in; a walk-in after 3 booked in a row; early patients only when nobody else waits.
- [ ] Check-ins deduplicated by event id for the whole day; times from the event.
- [ ] Queue state rebuildable from check-ins and calls; one owner per doctor.
- [ ] ETA from a moving average; push on a 5-minute change; slow poll as a backup.
- [ ] Tests: every answer and call against a separate truth, races, retries, offline windows and duplicates turned on.

## 17. Interview questions with answers
1. **How do you stop double booking?** Make "check and take" one atomic step in the database: a conditional update `WHERE owner IS NULL`, or a unique index on the slot, or a row lock. Not a check in application code.
2. **The app retried and the patient got two bookings. Why, and the fix?** The server treated the retry as a new request. Send an idempotency key per attempt; store `key → answer` in the same transaction as the booking; return the stored answer for a repeat.
3. **Why store the answer and not just the key?** So the retry can return the same booking id (or the same "taken"); otherwise the patient's own booking makes the retry say "taken".
4. **How do you order a clinic queue?** On-time booked patients by slot, once their slot has started; walk-ins and late patients by check-in time; a walk-in after every 3 booked in a row; early patients only when nobody else waits.
5. **Why event time and not receipt time?** Network delays would change who is late and who is first; the event time is when the patient really arrived.
6. **A check-in arrives twice. What happens?** It is ignored by event id, even after the patient was seen.
7. **How do you show waiting times?** A moving average of recent consult times times the people ahead, minus what the current consult has used; push when it moves by 5 minutes or more.
8. **Poll or push?** Push: 10× fewer requests in the estimate (270 against 2,704 a second), and quicker updates; keep a slow poll as a backup.
9. **Where does the queue state live?** In memory on one owner per doctor, rebuilt from the check-in and call tables after a crash.
10. **How would you test it?** Simulate many days with races, retries, cancels, late and early patients, offline tablets and duplicates; check every answer and every call against a separate truth; plant bugs and make sure each is caught.

## 18. Scenario-based questions
1. **"Two patients turned up for the same 10:00 slot."** Look for a read-then-write path (an old app version, an admin tool) that skips the conditional write; add a unique index on active bookings so the database refuses it whatever the code does.
2. **"Patients complain the app said 'slot taken', but they have the booking."** Retries are not idempotent, or the idempotency row is written outside the booking transaction.
3. **"Walk-ins waited three hours on Monday."** The fairness rule only helps if there are gaps; the doctor was fully booked and overran. Keep some slots unbookable for walk-ins, or show walk-ins an honest ETA at check-in.
4. **"A patient who was on time was treated as late."** The tablet was offline; lateness was taken from the receipt time. Use the event time (and check the tablet's clock).
5. **"After the Wi-Fi came back, a patient was called a second time."** Duplicate check-in not deduplicated by event id.
6. **"The hospital wants priority for emergencies and the elderly."** Add a third lane above the others (or a priority number in the booked lane's order), and decide whether the fairness count includes it; test it against the truth like the rest.

## 19. Practice tasks and quick revision
**Practice:** [Day 117 practice problems](day-117-practice-problems.md): 3 estimates, 3 design questions with model answers, and 6 Java problems (booking with races, retries and cancels, which patient is next, check-ins into lanes, the ETA, a doctor's whole day of calls, and moving a booking in one step).

**Tasks:**
1. Let a slot hold **2** patients (overbooking for expected no-shows). What changes in the conditional write, and in the queue's order?
2. Add a **"running late"** button in the app: a patient who says they'll be 20 minutes late. Should they keep their place?
3. Two doctors share one waiting room: a walk-in can see **either**. How do you choose, and how does the ETA change?

**Quick revision:**
- Book: `UPDATE ... WHERE owner IS NULL` + idempotency row, one transaction; repeat key → stored answer.
- Cancel frees only your own owner; move = one transaction.
- On time = event time ≤ slot start + 15 min; late → walk-in lane at event time.
- Next: ready booked first; a walk-in after 3 booked; early only when nobody else waits.
- Check-ins deduplicated by event id; ETA by moving average; push on change.
