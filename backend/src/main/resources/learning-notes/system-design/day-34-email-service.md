# System Design Day 34: Design an Email Service Like Gmail (requirements, estimates for 40 billion messages a day and 2,190 PB a year, SMTP in and out, the mailbox data model with metadata apart from blobs, conversation threading by headers vs subjects on 6,000 synthetic messages, attachments stored once per content hash, a retry queue where plain exponential backoff sends 20,000 retries in one minute and full jitter 589, a toy naive Bayes spam filter's threshold trade-off, search per mailbox, security, failures)

**Goal:**
- Design a large email service end to end: receiving mail from the internet, storing billions of mailboxes, showing conversations, searching, sending out reliably, and keeping spam out.
- Be able to explain the hard parts: **the data model** (small metadata in a database, big bodies and attachments in blob storage), **threading**, **deduplicating attachments**, **outbound delivery with retries**, **spam filtering** and **per-user search**.
- Ready for: "Design Gmail/Outlook", "Design an email delivery service (like SES/SendGrid)", "How do you thread conversations?", "How do you retry deliveries without hammering a recovering server?".

**How this was verified, honestly:**
- All five programs ran on JDK 21 (21.0.13.1) on 6 Dec 2026, no libraries. They are **simulations with fixed seeds** on **synthetic data** (made-up messages, threads, attachments and vocabularies), so their numbers are exact and repeatable (the same md5 on 3 runs each) but describe the toy data, not real mail. Simulated minutes are counted, nothing waits.
- SMTP, DNS records (MX, SPF, DKIM, DMARC), IMAP and real spam systems in sections 6, 8 and 13 are **as I know them, not run here**.
- Builds on [Day 6](day-06-message-queues-event-driven.md) (queues), [Day 14](day-14-notification-system.md) (sending at scale), [Day 15](day-15-file-storage.md) (blob storage), [Day 18](day-18-search-autocomplete.md) (search) and backend [Day 29](../backend/day-29-resilience-patterns.md) (retries and backoff).

---

## 1. The problem
> **In one line:** accept mail from anywhere, keep every user's mailbox safe for years, show it as conversations instantly, and send mail out reliably, while stopping spam.
>
> **Picture:** a giant post office with a sorting room for incoming letters, a locker for every person, a clerk who staples replies together, and a van that keeps trying until a closed shop opens again.

- Email is an old, open protocol (SMTP): anyone can send to anyone, so the service must accept huge volumes from unknown senders, judge them, and never lose a real message.
- The interviewer wants: requirements, estimates, the flows (receive, read, send), the data model, and deep dives on threading, attachments, delivery, spam and search.

## 2. Key definitions
> **In one line:** the vocabulary of the email round.
>
> **Picture:** labels on the post office's doors.

| Term | Meaning |
|---|---|
| SMTP | the protocol servers use to send mail to each other (port 25) and clients use to submit mail (587) |
| MX record | the DNS entry naming the servers that accept mail for a domain |
| IMAP / POP3 | protocols for mail clients to read mailboxes (most web clients use a private HTTP API instead) |
| MTA | mail transfer agent: a server that relays mail (inbound or outbound) |
| Message-ID | a unique id in each message's header, like `<abc@mail>` |
| In-Reply-To / References | headers naming the message(s) a reply answers; the basis of threading |
| MIME | the format for bodies with parts (text, HTML, attachments) |
| SPF / DKIM / DMARC | DNS-based checks that a sender is allowed to send for a domain / a signature on the message / the domain's policy for failures |
| Bounce | a "could not deliver" report sent back to the sender |
| Label / folder | a tag on a message (Gmail labels can be many per message; folders hold one) |
| Content hash | a hash of a file's bytes (e.g. SHA-256), used to store identical attachments once |
| Backoff with jitter | waiting longer after each failure, with a random part so retries don't line up |

## 3. Step 1: requirements
> **In one line:** decide what users do, how much, and what must never happen.
>
> **Picture:** the post office's rule board.

**Functional:**
- Receive mail from the internet for our users; send mail to anyone.
- List the inbox and labels, newest first; open a message; mark read, star, label, archive, delete.
- Show conversations (threads).
- Attachments (up to 25 MB each, as many services use, as I know it).
- Search within your own mailbox.
- Spam and phishing filtering; a spam folder; "not spam" feedback.

**Non-functional:**
- **Durability above everything:** an accepted message is never lost (replicate before acknowledging to the sender).
- Availability: reading and sending keep working during partial failures.
- Low latency for the inbox list (it's the most common request).
- Scale: about a billion users, tens of billions of messages a day.
- Privacy and security: mailboxes are private; encryption in transit and at rest.

**Out of scope today:** calendar, chat, contacts sync, end-to-end encryption, the mail client UI.

## 4. Step 2: estimates
> **In one line:** storage dominates; metadata is small next to bodies and attachments.
>
> **Picture:** counting letters and parcels before building lockers.

```java
// Back-of-envelope numbers for a Gmail-scale email service. Every input is an assumption, printed with the result.
public class EmailEstimates {
    public static void main(String[] a) {
        double users = 1e9, dau = 0.5, recvPerDay = 40, sentPerDay = 10, bodyKb = 50, attachShare = 0.2, attachKb = 500, sec = 86_400;
        double recv = users * recvPerDay, sent = users * sentPerDay;
        System.out.printf("mail received: %,.0f users x %.0f = %,.0f a day = %,.0f per second on average, %,.0f at a 3x peak%n", users, recvPerDay, recv, recv / sec, 3 * recv / sec);
        System.out.printf("mail sent: %,.0f a day = %,.0f per second (each send also lands in recipients' inboxes)%n", sent, sent / sec);
        double bodyTb = recv * bodyKb * 1e3 / 1e12, attTb = recv * attachShare * attachKb * 1e3 / 1e12;
        System.out.printf("new storage a day: bodies %,.0f TB + attachments %,.0f TB = %,.0f TB; a year: %,.1f PB (before replication and dedup)%n", bodyTb, attTb, bodyTb + attTb, (bodyTb + attTb) * 365 / 1000);
        System.out.printf("with 3 replicas: %,.1f PB a year; per user a year: %.1f GB%n", 3 * (bodyTb + attTb) * 365 / 1000, (bodyTb + attTb) * 365 * 1e12 / users / 1e9);
        double metaB = 500;
        System.out.printf("metadata (headers, labels, flags) at %.0f B per message: %,.0f TB a year: about 300x less than the content, so it can live on SSD-backed databases while bodies and attachments go to cheaper blob storage%n", metaB, recv * 365 * metaB / 1e12);
        double opens = users * dau * 20;
        System.out.printf("reads: %,.0f daily users x 20 list/open requests = %,.0f per second on average; reads mostly hit the newest messages%n", users * dau, opens / sec);
        System.out.printf("search: if 1 in 10 daily users searches 3 times: %,.0f searches per second, each within one user's mailbox%n", users * dau * 0.1 * 3 / sec);
    }
}
```

Real output (JDK 21):

```text
mail received: 1,000,000,000 users x 40 = 40,000,000,000 a day = 462,963 per second on average, 1,388,889 at a 3x peak
mail sent: 10,000,000,000 a day = 115,741 per second (each send also lands in recipients' inboxes)
new storage a day: bodies 2,000 TB + attachments 4,000 TB = 6,000 TB; a year: 2,190.0 PB (before replication and dedup)
with 3 replicas: 6,570.0 PB a year; per user a year: 2.2 GB
metadata (headers, labels, flags) at 500 B per message: 7,300 TB a year: about 300x less than the content, so it can live on SSD-backed databases while bodies and attachments go to cheaper blob storage
reads: 500,000,000 daily users x 20 list/open requests = 115,741 per second on average; reads mostly hit the newest messages
search: if 1 in 10 daily users searches 3 times: 1,736 searches per second, each within one user's mailbox
```

- **Write rate:** 40 billion messages received a day is about 463,000 a second, 1.4 million at a 3× peak; each message is stored once per recipient mailbox (or shared, section 10).
- **Storage:** about 6,000 TB a day, **2,190 PB a year** before replication; attachments are two thirds of it. This is why attachments get deduplicated and old mail moves to colder, cheaper storage.
- **Metadata** (headers, labels, flags, thread ids) is about 300× smaller: 7.3 PB a year. Keep it in a database built for many small rows; keep bodies and attachments in blob storage.
- **Reads:** about 116,000 list/open requests a second on average, mostly for the newest page of the inbox, so a cache of each active user's first page pays off.
- **Search** is rarer (about 1,700 a second here) and always within **one** mailbox, which shapes the index (section 13).

## 5. Step 3: the API
> **In one line:** a private HTTP API for the web and mobile apps, plus standard protocols at the edges.
>
> **Picture:** the counter for customers, and the loading docks for other post offices.

```text
GET    /v1/messages?label=INBOX&pageToken=...&limit=50     -> [{id, threadId, from, subject, snippet, date, flags, labels}]
GET    /v1/threads/{threadId}                               -> messages of the conversation
GET    /v1/messages/{id}                                    -> headers, body parts, attachment ids
GET    /v1/attachments/{id}                                 -> a short-lived signed URL to the blob
POST   /v1/messages:send   {to, cc, bcc, subject, body, attachmentIds, inReplyTo}   (Idempotency-Key header)
POST   /v1/attachments     (upload first, returns attachmentId)
PATCH  /v1/messages/{id}   {addLabels, removeLabels, read}
GET    /v1/search?q=from:ana invoice after:2026/11/01

Edges (as I know them): SMTP in on port 25 (MX), SMTP submission on 587, IMAP on 993 for desktop clients.
```

## 6. Step 4: the data model
> **In one line:** partition everything by user; small rows in a database, big bytes in blob storage.
>
> **Picture:** each person's locker holds index cards; the parcels sit in a shared warehouse, referenced by number.

| Data | Store | Key / shape |
|---|---|---|
| Message metadata | wide-column or sharded SQL (e.g. Bigtable/Cassandra-like, as I know Gmail uses Bigtable-family storage) | partition `user_id`, sort by `(label, date desc, message_id)`: the inbox page is one range read |
| Thread | same store | `(user_id, thread_id)` → message ids, subject, last date |
| Body | blob storage | `blob_id` → MIME body (compressed) |
| Attachment | blob storage, deduplicated | `sha256` → bytes, plus a reference count |
| Labels and counters | same store | `(user_id, label)` → unread count, total |
| Search index | per-user inverted index | section 13 |
| Outbound queue | durable queue | message id, recipient domain, attempt count, next attempt time |

- **Why partition by user:** nearly every request is about one user's mailbox, so one partition answers it; users are spread evenly over shards (hash of user id), with very large mailboxes split further.
- **Labels instead of folders:** a message row per (user, label) or a label set on the message; listing a label must stay one range read, so the label-first sort key is common.

## 7. Step 5: the high-level design
> **In one line:** inbound MTAs check and store, the web service reads, outbound MTAs send with retries; filtering and indexing run asynchronously.
>
> **Picture:** incoming dock, sorting room, lockers, counter, outgoing vans.

```text
 internet ──SMTP──> inbound MTAs ──> checks (SPF/DKIM/DMARC, rate limits, virus) ──> spam classifier
                                                                                     │
                                                         write body/attachments to blob storage
                                                         write metadata to the user's partition (replicated) ──> ACK "250 OK" to the sender
                                                         events ──> search indexer, push notifications, thread updater

 apps ──HTTPS──> API servers ──> metadata store (+ cache of inbox first pages) ──> blob storage (signed URLs)

 send: API ──> store in Sent ──> outbound queue ──> outbound MTAs ──SMTP──> recipient's MX
                                                   (retries with backoff + jitter; bounce after days)
```

1. **Receive:** accept the SMTP connection, check the sender (reputation, SPF/DKIM/DMARC), scan, classify spam, then **store durably before replying 250 OK**: once we say OK, the sender deletes its copy.
2. **Read:** the inbox list is a range read in the user's partition; bodies and attachments are fetched on open.
3. **Send:** store in Sent first, then enqueue per recipient domain; local recipients are delivered internally without SMTP.

## 8. Deep dive: receiving mail safely (as I know it, not run)
> **In one line:** decide early whether to accept, and never acknowledge before the message is stored durably.
>
> **Picture:** the incoming dock checks the sender's ID before signing for the parcel.

- **During the SMTP conversation:** check the connecting IP's reputation and rate, the recipient exists (reject unknown users early, or attackers learn which addresses exist from the replies: a trade-off), and message size.
- **Authentication results:** SPF (is this IP allowed for the envelope domain?), DKIM (does the signature match the domain's public key?), DMARC (does the visible From domain align, and what does it ask us to do on failure: none, quarantine, reject?).
- **Durability:** write to at least two replicas (often in two zones) before `250 OK`. If storage is slow, answer with a temporary error (`4xx`): the sender's server will retry later, which is SMTP's built-in back-pressure.
- **Duplicates:** senders retry after timeouts, so the same Message-ID can arrive twice; deduplicate per mailbox by (Message-ID, hash) within a window.

## 9. Deep dive: threading conversations
> **In one line:** follow reply headers first; use the subject only as a careful fallback.
>
> **Picture:** stapling a reply to the letter it answers, using the reference number on it, not just the title.

```java
import java.util.*;

// Grouping 6,000 synthetic messages into conversations: by Message-ID headers (In-Reply-To / References), by normalised
// subject only, and headers first with a subject fallback. The synthetic data knows the true thread of every message.
public class Threading {
    record Msg(String id, String inReplyTo, String subject, int truth, String from) {}
    static String norm(String s) { String t = s.trim(); while (true) { String l = t.toLowerCase(); if (l.startsWith("re:") || l.startsWith("fw:")) t = t.substring(3).trim(); else if (l.startsWith("fwd:")) t = t.substring(4).trim(); else return t.toLowerCase(); } }
    static int find(int[] p, int x) { while (p[x] != x) { p[x] = p[p[x]]; x = p[x]; } return x; }
    public static void main(String[] a) {
        Random r = new Random(34); List<Msg> ms = new ArrayList<>(); String[] common = {"Hello", "Meeting", "Question", "Invoice", "Update", "Lunch?"};
        int thread = 0;
        while (ms.size() < 6_000) {
            String subj = r.nextInt(3) == 0 ? common[r.nextInt(common.length)] : "Project " + thread + " plan";   // a third of threads reuse a common subject
            int len = 1 + r.nextInt(8); List<String> ids = new ArrayList<>();
            for (int k = 0; k < len; k++) {
                String id = "<" + thread + "." + k + "@mail>", parent = k == 0 ? null : ids.get(r.nextInt(ids.size()));
                boolean lostHeader = k > 0 && r.nextInt(20) == 0;                // 5 % of replies come from clients that drop In-Reply-To
                String s = k == 0 ? subj : (r.nextBoolean() ? "Re: " : r.nextInt(4) == 0 ? "Fwd: " : "RE: Re: ") + subj;
                if (k > 0 && r.nextInt(25) == 0) s = "Re: " + subj + " (changed topic)";   // 4 % edit the subject
                ms.add(new Msg(id, lostHeader ? null : parent, s, thread, "u" + r.nextInt(500))); ids.add(id);
            }
            thread++;
        }
        int n = ms.size(); Map<String, Integer> byId = new HashMap<>(); for (int i = 0; i < n; i++) byId.put(ms.get(i).id(), i);
        for (String mode : new String[]{"headers only", "subject only", "headers, then subject"}) {
            int[] p = new int[n]; for (int i = 0; i < n; i++) p[i] = i;
            Map<String, Integer> firstBySubject = new HashMap<>();
            for (int i = 0; i < n; i++) {
                Msg m = ms.get(i); Integer par = m.inReplyTo() == null ? null : byId.get(m.inReplyTo());
                if (!mode.equals("subject only") && par != null) { p[find(p, i)] = find(p, par); continue; }
                if (mode.equals("headers only")) continue;
                if (mode.startsWith("headers") && m.inReplyTo() == null && !m.subject().toLowerCase().startsWith("re") && !m.subject().toLowerCase().startsWith("fw")) { firstBySubject.putIfAbsent(norm(m.subject()), i); continue; }  // a new message starts its own thread
                Integer f = firstBySubject.putIfAbsent(norm(m.subject()), i); if (f != null) p[find(p, i)] = find(p, f);
            }
            Map<Integer, Set<Integer>> groups = new HashMap<>(); for (int i = 0; i < n; i++) groups.computeIfAbsent(find(p, i), k -> new HashSet<>()).add(ms.get(i).truth());
            long mixed = groups.values().stream().filter(s -> s.size() > 1).count();
            Map<Integer, Set<Integer>> split = new HashMap<>(); for (int i = 0; i < n; i++) split.computeIfAbsent(ms.get(i).truth(), k -> new HashSet<>()).add(find(p, i));
            long broken = split.values().stream().filter(s -> s.size() > 1).count();
            System.out.printf("%-22s: %,d conversations shown for %,d real threads; %,d shown conversations mix different threads, %,d real threads are split%n", mode, groups.size(), thread, mixed, broken);
        }
    }
}
```

Real output (JDK 21):

```text
headers only          : 1,559 conversations shown for 1,323 real threads; 0 shown conversations mix different threads, 218 real threads are split
subject only          : 978 conversations shown for 1,323 real threads; 12 shown conversations mix different threads, 155 real threads are split
headers, then subject : 1,327 conversations shown for 1,323 real threads; 6 shown conversations mix different threads, 67 real threads are split
```

- **Headers only** never mixed two conversations (0 mixed), but split 218 of 1,323 threads, because 5 % of synthetic replies came from clients that dropped `In-Reply-To`.
- **Subject only** merged unrelated threads that share subjects like "Hello" or "Meeting" (12 mixed conversations) and still split 155 (in this mode only an edited subject can split a thread: the 4 % of replies that changed it started a group of their own).
- **Headers, then subject** for replies that lost their headers: 6 mixed and 67 split: by far the fewest splits, at the price of 6 mixed conversations that headers alone avoided. Real systems add more guards (as I know them): only match subjects among the same participants and within a time window, which would cut the "Hello" merges further.
- **Data model:** store `thread_id` on each message when it's received (computed once), not at read time; when a late message joins two threads, merge them by updating thread ids (a union-find, as in the program).

## 10. Deep dive: attachments stored once
> **In one line:** hash the bytes; store each distinct file once with a reference count; mailboxes point at the hash.
>
> **Picture:** one copy of a newsletter's poster in the warehouse, with a ticket in every locker that received it.

```java
import java.util.*;

// Storing attachments once per content hash instead of once per recipient. 200,000 deliveries of messages with attachments;
// attachments are reused across messages with Zipf popularity (newsletters, forwarded files), and each message has 1-50 recipients.
public class AttachmentDedup {
    public static void main(String[] a) {
        Random r = new Random(341); int files = 50_000; double[] cdf = new double[files]; double s = 0;
        for (int i = 0; i < files; i++) { s += 1 / Math.pow(i + 1, 1.1); cdf[i] = s; }
        long[] size = new long[files]; for (int i = 0; i < files; i++) size[i] = 20_000 + (long) (r.nextDouble() * r.nextDouble() * 5_000_000);   // 20 KB to ~5 MB, mostly small
        long perRecipient = 0, perMessage = 0, deliveries = 0, messages = 0; Map<Integer, Integer> refs = new HashMap<>();
        while (deliveries < 200_000) {
            double u = r.nextDouble() * s; int lo = 0, hi = files - 1; while (lo < hi) { int m = (lo + hi) >>> 1; if (cdf[m] < u) lo = m + 1; else hi = m; }
            int rcpt = r.nextInt(10) == 0 ? 10 + r.nextInt(41) : 1 + r.nextInt(3); messages++; deliveries += rcpt;
            perRecipient += size[lo] * rcpt; perMessage += size[lo]; refs.merge(lo, rcpt, Integer::sum);
        }
        long unique = 0; for (int f : refs.keySet()) unique += size[f];
        System.out.printf("%,d messages with an attachment, %,d deliveries, %,d distinct files%n", messages, deliveries, refs.size());
        System.out.printf("one copy per recipient : %,8.1f GB%n", perRecipient / 1e9);
        System.out.printf("one copy per message   : %,8.1f GB (%.1fx less)%n", perMessage / 1e9, (double) perRecipient / perMessage);
        System.out.printf("one copy per content   : %,8.1f GB (%.1fx less than per recipient)%n", unique / 1e9, (double) perRecipient / unique);
        int maxRefs = Collections.max(refs.values());
        System.out.printf("the most shared file has %,d references: deleting one user's message must only decrement a counter, and the bytes go when it reaches 0%n", maxRefs);
    }
}
```

Real output (JDK 21):

```text
42,318 messages with an attachment, 200,042 deliveries, 8,254 distinct files
one copy per recipient :    311.0 GB
one copy per message   :     66.8 GB (4.7x less)
one copy per content   :     10.6 GB (29.5x less than per recipient)
the most shared file has 26,089 references: deleting one user's message must only decrement a counter, and the bytes go when it reaches 0
```

- **Per recipient** would store 311 GB for this synthetic traffic; **per message** 66.8 GB (4.7× less: a message to 30 people is stored once); **per content hash** 10.6 GB (29.5× less): popular files (newsletters, forwarded documents) are stored once in total.
- **Reference counting:** the most shared file had 26,089 references. Deleting a message only decrements the count; the bytes are deleted when it reaches 0 (with a delay, so an undo or a racing new reference is safe).
- **Privacy concern:** cross-user deduplication can leak whether a file already exists (upload timing), so some systems deduplicate only within a user or encrypt per user (as I know it). Mention the trade-off.
- **Bodies too:** newsletters sent to millions have identical bodies apart from a few personal fields, which compress well, but exact deduplication helps less there.

## 11. Deep dive: sending mail out reliably
> **In one line:** a durable queue per destination, retries with exponential backoff **and jitter**, and a bounce after a few days.
>
> **Picture:** the van driver who finds a shop closed and comes back later, not every minute, and not at the same moment as every other van.

```java
import java.util.*;

// Outbound delivery to one remote mail server that is down from minute 0 to minute 60. 20,000 messages either arrive evenly
// during the outage, or all at minute 0 (a newsletter sent at once). Retry schedules: every 1 minute, exponential backoff (1, 2, 4 ... min, capped at 60), and backoff with full jitter.
// We count delivery attempts and the busiest minute after recovery. Minutes are simulated; nothing waits.
public class DeliveryRetry {
    public static void main(String[] a) {
        int msgs = 20_000, outage = 60, horizon = 600;
        for (boolean burst : new boolean[]{false, true}) { System.out.println(burst ? "all 20,000 queued at minute 0:" : "arriving evenly during the outage:");
        for (String mode : new String[]{"fixed 1 min", "exponential", "exponential + jitter"}) {
            Random r = new Random(342); long[] perMin = new long[horizon + 1]; long attempts = 0, delivered = 0; double totalDelay = 0; long worst = 0;
            for (int i = 0; i < msgs; i++) {
                double arrive = burst ? 0 : outage * (double) i / msgs, t = arrive; int k = 0;
                while (true) {
                    int minute = (int) t; if (minute > horizon) break; perMin[minute]++; attempts++;
                    if (t >= outage) { delivered++; totalDelay += t - arrive; worst = Math.max(worst, (long) (t - arrive)); break; }
                    double wait = mode.startsWith("fixed") ? 1 : Math.min(60, Math.pow(2, k)); if (mode.endsWith("jitter")) wait = r.nextDouble() * wait;
                    t += Math.max(wait, 1.0 / 60); k++;                            // at least one second between attempts
                }
            }
            long peak = 0; int at = 0; for (int m = outage; m <= horizon; m++) if (perMin[m] > peak) { peak = perMin[m]; at = m; }
            System.out.printf("  %-21s attempts %,7d (%.1f per message); delivered %,d; average delay %.1f min, worst %d min; busiest minute after recovery: %,d attempts at minute %d%n",
                mode, attempts, (double) attempts / msgs, delivered, totalDelay / delivered, worst, peak, at);
        } }
    }
}
```

Real output (JDK 21):

```text
arriving evenly during the outage:
  fixed 1 min           attempts 630,020 (31.5 per message); delivered 20,000; average delay 30.5 min, worst 60 min; busiest minute after recovery: 20,000 attempts at minute 60
  exponential           attempts 121,001 (6.1 per message); delivered 20,000; average delay 41.3 min, worst 63 min; busiest minute after recovery: 1,667 attempts at minute 60
  exponential + jitter  attempts 143,091 (7.2 per message); delivered 20,000; average delay 45.1 min, worst 116 min; busiest minute after recovery: 1,871 attempts at minute 60
all 20,000 queued at minute 0:
  fixed 1 min           attempts 1,220,000 (61.0 per message); delivered 20,000; average delay 60.0 min, worst 60 min; busiest minute after recovery: 20,000 attempts at minute 60
  exponential           attempts 140,000 (7.0 per message); delivered 20,000; average delay 63.0 min, worst 63 min; busiest minute after recovery: 20,000 attempts at minute 63
  exponential + jitter  attempts 172,582 (8.6 per message); delivered 20,000; average delay 80.5 min, worst 119 min; busiest minute after recovery: 589 attempts at minute 70
```

- **Retrying every minute** cost 31.5–61 attempts per message and hit the recovered server with all 20,000 at once (minute 60).
- **Exponential backoff** cut attempts to 6.1–7.0 per message, but in the burst case (a newsletter queued at once) every message retried at the same moments, so **all 20,000 arrived in minute 63** together.
- **Full jitter** (wait a random time between 0 and the backoff) spread the burst: the busiest minute had **589** attempts instead of 20,000. When arrivals were already spread out, jitter didn't lower the peak (1,871 vs 1,667) and it made the worst delay longer (116 vs 63 minutes): the price of spreading.
- **Real outbound systems (as I know them):** queues per recipient domain with concurrency limits per domain (big providers throttle senders), honouring `4xx` (retry) vs `5xx` (permanent: bounce now), retrying for up to a few days before bouncing, and warming up new sending IPs slowly to build reputation.

## 12. Deep dive: spam filtering
> **In one line:** combine sender reputation, authentication results and a content classifier, and set the threshold knowing that losing real mail is worse than letting some spam through.
>
> **Picture:** a guard who checks the badge, the signature and what the letter says, and only throws away what he's sure about.

```java
import java.util.*;

// A tiny naive Bayes spam filter on SYNTHETIC mail (words drawn from made-up spam and ham vocabularies with overlap).
// Trained on 4,000 messages, tested on 2,000 others. Shows the precision/recall trade-off of the decision threshold,
// and why a false positive (real mail in spam) is the costly error. The numbers describe this toy data only.
public class SpamBayes {
    static List<String> msg(Random r, boolean spam) {
        String[] spamW = {"free", "winner", "prize", "click", "offer", "cash", "urgent", "deal", "bonus", "limited"};
        String[] hamW = {"meeting", "project", "report", "lunch", "invoice", "schedule", "review", "team", "update", "deadline"};
        String[] both = {"hello", "today", "please", "thanks", "account", "order", "now", "time", "new", "link"};
        List<String> w = new ArrayList<>(); int len = 8 + r.nextInt(12);
        for (int i = 0; i < len; i++) { double x = r.nextDouble(); String[] src = x < 0.5 ? both : x < (spam ? 0.85 : 0.95) ? (spam ? spamW : hamW) : (spam ? hamW : spamW); w.add(src[r.nextInt(src.length)]); }
        return w;
    }
    public static void main(String[] a) {
        Random r = new Random(343); Map<String, int[]> count = new HashMap<>(); int[] docs = new int[2]; int[] words = new int[2];
        for (int i = 0; i < 4_000; i++) { boolean sp = r.nextInt(10) < 3; int c = sp ? 1 : 0; docs[c]++; for (String w : msg(r, sp)) { count.computeIfAbsent(w, k -> new int[2])[c]++; words[c]++; } }
        int vocab = count.size(); List<double[]> test = new ArrayList<>();                   // {log-odds of spam, is spam}
        for (int i = 0; i < 2_000; i++) {
            boolean sp = r.nextInt(10) < 3; double lo = Math.log((double) docs[1] / docs[0]);
            for (String w : msg(r, sp)) { int[] c = count.getOrDefault(w, new int[2]); lo += Math.log((c[1] + 1.0) / (words[1] + vocab)) - Math.log((c[0] + 1.0) / (words[0] + vocab)); }   // Laplace smoothing
            test.add(new double[]{lo, sp ? 1 : 0});
        }
        System.out.printf("trained on %,d messages (%,d spam), vocabulary %d words; tested on %,d new messages%n", docs[0] + docs[1], docs[1], vocab, test.size());
        System.out.println("threshold (log-odds)   spam caught (recall)   real mail sent to spam (false positives)   precision");
        for (double th : new double[]{-2, 0, 2, 4, 6}) {
            int tp = 0, fp = 0, fn = 0, ham = 0; for (double[] t : test) { boolean pred = t[0] > th; if (t[1] == 1) { if (pred) tp++; else fn++; } else { ham++; if (pred) fp++; } }
            System.out.printf("   %4.0f                %5.1f%%                   %4d of %,d (%.2f%%)                    %5.1f%%%n", th, 100.0 * tp / (tp + fn), fp, ham, 100.0 * fp / ham, tp + fp == 0 ? 0 : 100.0 * tp / (tp + fp));
        }
    }
}
```

Real output (JDK 21):

```text
trained on 4,000 messages (1,154 spam), vocabulary 30 words; tested on 2,000 new messages
threshold (log-odds)   spam caught (recall)   real mail sent to spam (false positives)   precision
     -2                 97.9%                    100 of 1,393 (7.18%)                     85.6%
      0                 89.6%                     32 of 1,393 (2.30%)                     94.4%
      2                 78.6%                      2 of 1,393 (0.14%)                     99.6%
      4                 61.1%                      1 of 1,393 (0.07%)                     99.7%
      6                 44.6%                      0 of 1,393 (0.00%)                    100.0%
```

- **This is toy data:** 30 made-up words, so the numbers only show the shape of the trade-off. Real filters use many signals and much bigger models (as I know them: reputation of IPs and domains, authentication, links, user reports, and machine-learned models).
- **The threshold trade-off:** at 0 the filter caught 89.6 % of spam but sent 32 real messages (2.30 %) to the spam folder; at 2 it caught 78.6 % and misfiled only 2; at 6 it misfiled none but caught only 44.6 %.
- **Pick the threshold by cost:** a real message in spam can mean a missed job offer or invoice; spam in the inbox is an annoyance. Services choose high precision and add a "probably spam" warning band in between.
- **Feedback loop:** "report spam" / "not spam" clicks retrain the model, and per-user preferences adjust it.
- **Laplace smoothing** (the +1 in the program) stops one unseen word from making a probability zero.

## 13. Search within a mailbox (as I know it, not run)
> **In one line:** one small inverted index per user, updated asynchronously, sharded with the mailbox.
>
> **Picture:** a personal card index inside each locker, instead of one giant index of everyone's letters.

- Every query is within one mailbox, so a per-user index (or a global index whose shards are keyed by user id) means a search touches one shard and never leaks other users' mail.
- Index the headers (from, to, subject, date), the text body and attachment names (text extracted from attachments optionally); support operators like `from:`, `has:attachment`, `after:`.
- Update from the "message stored" event; newly received mail may take seconds to become searchable (say so).
- Cold users' indexes can be built lazily when they first search; backend Day 36 covers the inverted index itself.

## 14. Security and privacy
> **In one line:** encrypt everything, authenticate senders, protect accounts, and treat every attachment as hostile.
>
> **Picture:** locks on the lockers, ID checks at the dock, and an X-ray machine for parcels.

- TLS for SMTP between servers (opportunistic, or enforced with MTA-STS, as I know it) and HTTPS for apps; encryption at rest with per-tenant keys.
- Publish SPF, DKIM and DMARC for our own domains so others can trust mail from us; sign outgoing mail with DKIM.
- Account protection: 2-step verification, alerts on new logins; rate limits on sending to stop hijacked accounts from spamming.
- Attachments: virus scanning, blocking executable types, opening documents in a sandboxed viewer; links rewritten for phishing checks.
- Signed, short-lived URLs for attachment downloads.

## 15. Failures
> **In one line:** never lose accepted mail; degrade by delaying, not dropping.
>
> **Picture:** the post office's plan for storms and strikes.

| Failure | Effect | Handling |
|---|---|---|
| Metadata store slow or down in one zone | inbound can't store | reply `4xx` so senders retry; fail over to replicas |
| Blob storage slow | bodies/attachments unavailable | show the list from metadata; retry blob reads; replicas |
| Recipient's server down | outbound piles up | per-domain queues, backoff with jitter, bounce after days |
| Spam classifier down | can't judge mail | accept with reputation-only checks and re-scan later, or temporarily slow intake |
| Indexer behind | new mail not searchable yet | queue lag alerts; search shows a "may be incomplete" hint |
| A hot mailbox (a shared support inbox) | one partition overloaded | split large mailboxes further; rate-limit per mailbox |
| Our sending IP gets blocklisted | mail to big providers rejected | separate IP pools for bulk vs personal mail, reputation monitoring |
| Duplicate inbound after a sender retry | the same mail twice | dedupe by Message-ID + hash per mailbox |

## 16. Java built-ins used today, explained
> **In one line:** the library pieces in today's programs, what they do inside, and their cost.
>
> **Picture:** the tools in the sorting room.

| Built-in | What it does inside | Equivalent idea | Cost |
|---|---|---|---|
| `record Msg(...)` | an immutable data class with generated accessors | a hand-written class | - |
| union-find with path halving (`find`) | each message points to a parent; roots name the thread | `Map<id, threadId>` with relabelling | nearly O(1) per operation |
| `Map.putIfAbsent(subject, i)` | returns the existing value or stores the new one in one lookup | `containsKey` + `put` | O(1) average |
| `computeIfAbsent(k, ...).add(v)` | groups values by key | `getOrDefault` + `put` | O(1) average |
| `Random(seed)` | repeatable pseudo-random numbers | `SplittableRandom` | O(1) |
| binary search over a CDF array | Zipf sampling | the alias method | O(log n) per sample |
| `Math.log` sums | adds log-probabilities instead of multiplying tiny probabilities (no underflow) | multiplying `double`s | O(words) |
| `Collections.max(map.values())` | one pass for the maximum | a stream `max` | O(n) |

## 17. Common mistakes
> **In one line:** what loses points in the round.
>
> **Picture:** letters lost in the sorting room.

1. Acknowledging inbound mail before it's stored durably.
2. Storing bodies and attachments in the same database rows as the inbox metadata.
3. Partitioning by anything other than the user (cross-shard reads for every inbox page).
4. Threading by subject alone.
5. Storing every attachment once per recipient.
6. Retrying deliveries on a fixed short interval, or with backoff but no jitter.
7. Treating `4xx` and `5xx` replies the same.
8. A spam threshold chosen for accuracy instead of the cost of false positives.
9. A global search index without user-keyed sharding.
10. Forgetting SPF/DKIM/DMARC, both checking them and publishing them.

## 18. Every-corner checklist
> **In one line:** questions to settle before you finish.
>
> **Picture:** the post office inspector's list.

- When exactly do we say `250 OK`? How many replicas first?
- Partition key, sort key for the inbox, label listing, very large mailboxes.
- Where bodies, attachments and metadata live; dedup scope (per message, per user, global) and its privacy risk.
- Threading rules and late merges.
- Outbound: per-domain queues, backoff + jitter, `4xx` vs `5xx`, bounce timing, IP reputation.
- Spam: signals, threshold, warning band, feedback.
- Search: per-user index, freshness, operators.
- Duplicates on inbound retries; idempotent send from the apps.
- Encryption, account protection, attachment scanning.

## 19. Interview questions with answers
> **In one line:** short answers for the round.
>
> **Picture:** the whiteboard after the round.

1. **How does mail reach our servers?** The sender's server looks up our MX record and connects with SMTP; we check, store durably, then reply `250 OK`.
2. **How do you store mailboxes?** Metadata partitioned by user id, sorted by label and date, in a wide-column/sharded store; bodies and attachments in blob storage.
3. **How do you show conversations?** Thread by `In-Reply-To`/`References`, with a guarded subject fallback; store the thread id at receive time.
4. **How do you save storage on attachments?** Content-hash deduplication with reference counts, plus compression and cold tiers for old mail.
5. **How do you send reliably?** Store in Sent, queue per destination domain, retry `4xx` with exponential backoff and jitter for days, bounce on `5xx` or timeout.
6. **Why jitter?** Without it, messages that failed together retry together and hit the recovering server at the same moment.
7. **How do you filter spam?** Reputation, SPF/DKIM/DMARC, content models, user feedback; threshold set to keep false positives very low.
8. **How do you search?** A per-user inverted index updated from receive events.
9. **What if storage is down when mail arrives?** Reply with a temporary error; the sender retries later.
10. **How do you make sending idempotent?** An idempotency key from the client; the Sent record is created once.
11. **How do you handle a mailbox with millions of messages?** Split its partition by time ranges; paginate with tokens; cache the first page.
12. **What is DMARC for?** It tells receivers what to do when mail claiming a domain fails SPF/DKIM alignment, and sends reports to the domain owner.

## 20. Scenario-based questions
> **In one line:** production stories and what to do.
>
> **Picture:** the post office's incident log.

1. **A recipient domain recovered from an outage and immediately went down again.** All queued retries arrived at once: add jitter and per-domain concurrency limits.
2. **Users say replies from one mail app appear as separate conversations.** That client drops `In-Reply-To`: use the guarded subject fallback.
3. **Storage cost jumped after a marketing campaign with a 5 MB PDF to 10 million users.** Attachments stored per recipient: deduplicate by content hash.
4. **An important customer's invoices go to spam.** Threshold too aggressive or their DKIM broken: check authentication results; tune the threshold; use the warning band.
5. **Senders report our servers time out and they resend, so users see duplicates.** We're slow to store: fix storage latency, deduplicate by Message-ID, reply `4xx` early when overloaded.
6. **Search can't find a message received 2 seconds ago.** The indexer is asynchronous: expected lag; show a hint, or search the newest messages directly.
7. **Our mail to a big provider started bouncing.** Our IP or domain reputation dropped (a compromised account spamming): rate-limit senders, separate bulk pools, check blocklists.

## 21. Practice tasks
> **In one line:** estimates, designs and six Java problems are in [day-34-practice-problems.md](day-34-practice-problems.md).
>
> **Picture:** the gym after the lecture.

- Part A estimates, Part B designs (a transactional email API like SES, a shared support inbox, mail retention and legal hold), Part C Java problems on subject normalisation, threading with union-find, attachment reference counts, a retry schedule with `4xx`/`5xx`, an SPF-style IP check and the inbox page with labels and tokens.

## 22. Quick revision
> **In one line:** the email design on one card.
>
> **Picture:** the sticky note on the post office counter.

- MX + SMTP in; check reputation, SPF/DKIM/DMARC, spam; **store on replicas before `250 OK`**; `4xx` when overloaded.
- Metadata by user id (label, date) in a wide-column store; bodies and attachments in blob storage (2,190 PB a year vs 7.3 PB of metadata).
- Threads: headers first, guarded subject fallback (6 mixed / 67 split vs 12 / 155 subject-only in the toy run).
- Attachments once per content hash with reference counts (29.5× less than per recipient in the toy run).
- Outbound: per-domain queues, exponential backoff **with jitter** (burst peak 20,000 → 589), `5xx` bounces now, `4xx` retries for days.
- Spam: threshold by the cost of false positives; feedback loop.
- Search: per-user index from receive events.
