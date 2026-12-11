# System Design Day 12: Design a chat app (requirements, estimates, WebSocket and REST APIs, data model, gateways and routing, message ids and ordering, delivery acks and deduplication, multi-device sync, group fan-out, storage partitions, presence, push notifications, media, end-to-end encryption, failures)

**Goal:**
- Design a WhatsApp/Messenger-style chat service: one-to-one and group messages delivered in about a second, in order, exactly once as the user sees it, on every device, even after being offline.
- Work through the parts that make chat different from request-response systems: millions of long-lived connections, routing a message to whichever server holds the recipient, acknowledgements and retries, per-conversation ordering, and fan-out to groups.
- Size it with real numbers and know what breaks first.

**How this was verified, honestly:**
- Every program is plain Java run with JDK 21 on fixed inputs, with real outputs pasted under it; the estimates, id layouts, fan-out and partition numbers were recomputed in Python.
- Facts were read on 5 Dec 2026 (IST) from **WhatsApp's blog post "1 million is so 2011" (January 2012)** (one FreeBSD server holding 2,277,845 TCP connections with 41.9% CPU idle, 24 cores and about 100 GB of RAM, running Erlang), **Rick Reed's Erlang Factory 2014 talk** (about 550 servers, about 150 of them chat servers, a peak of about 150 million concurrent connections, so about a million phones per chat server, run lower than before for headroom) and **Discord's engineering blog, "How Discord Stores Trillions of Messages" (March 2023)** (message ids are Snowflakes, so they sort by time; messages are partitioned by channel plus a static time bucket; hot partitions hurt latency; moving from 177 Cassandra nodes to 72 ScyllaDB nodes; p99 history reads went from 40–125 ms to 15 ms and inserts from 5–70 ms to 5 ms; data services coalesce identical reads and route by channel id). Twitter's Snowflake layout (41 bits of milliseconds, 10 bits of machine id, 12 bits of sequence) is from its public repository's README.

---

## 1. The problem
> **In one line:** let people send text and media to one person or a group, deliver it within about a second to every device of every recipient (or as soon as they come online), keep each conversation in order, never lose or duplicate a message, and show delivered, read, online and typing states.
>
> **Picture:** a postal service with a permanent pneumatic tube to every home: letters shoot straight in if the house is connected, wait at the sorting office if not, and every letter carries a number so nothing is lost, doubled or read out of order.

Web services answer requests; a chat server must **push** to clients at any moment, so every online device keeps a connection open. The hard parts are keeping hundreds of millions of connections, finding which server holds a recipient, making delivery reliable over flaky mobile networks, ordering, groups, and syncing several devices per user.

## 2. Key definitions
> **In one line:** the vocabulary for this design.
>
> **Picture:** the sorting office's glossary pinned by the door.

| Term | Meaning in plain words |
|---|---|
| Conversation | A one-to-one chat or a group; messages belong to exactly one. |
| Gateway (connection server) | A stateful server holding clients' WebSocket/TCP connections. |
| Session registry | Which gateway holds each online device right now (`user → [(device, gateway)]`). |
| Sequence number (seq) | A per-conversation counter: message 41, 42, 43… in order. |
| Client message id | A random id the sender's app attaches so retries can be recognised as duplicates. |
| Ack | "I have it": server → sender (sent, ✓), recipient device → server (delivered, ✓✓), read receipt (read). |
| Cursor | The last seq a device has received in a conversation; on reconnect it asks for everything after it. |
| Fan-out | Copying or notifying one message to every member (and device) of a conversation. |
| Presence | Online / last seen, kept alive by heartbeats. |
| Push notification | A message via Apple (APNs) or Google (FCM) to wake an app that has no open connection. |

## 3. Step 1: requirements
> **In one line:** one-to-one and group text and media, delivery in about a second, ordered per conversation, at-least-once delivery shown exactly once, multi-device sync, offline delivery, receipts and presence; hundreds of millions of daily users.
>
> **Picture:** the postal service's promise card: fast, in order, nothing lost or doubled, and waiting for you when you get home.

**Functional:**
1. Send and receive one-to-one and group messages (groups up to, say, 1,024 members).
2. Media (images, video, voice, files) up to 100 MB.
3. Delivered and read receipts; typing indicators; online / last seen.
4. Offline users get messages when they reconnect, plus a push notification.
5. Several devices per user (phone, laptop, tablet), all in sync; history on a new device.
6. Message history search on the device (server search out of scope).

**Non-functional:**
- **Latency:** p99 under 1 second sender-to-recipient when both are online (same continent).
- **Ordering:** messages in a conversation appear in the same order for everyone.
- **Reliability:** an acknowledged message is never lost; retries never show a message twice.
- **Availability:** 99.99% for sending; degraded features (presence, typing) may fail first.
- **Scale:** 500 million daily active users; mostly mobile, flaky networks.
- **Privacy:** end-to-end encryption for content (the server sees only metadata).

**Out of scope:** voice and video calls, stories, payments, spam detection internals.

## 4. Step 2: estimates
> **In one line:** about 230,000 messages per second on average and 700,000 at peak, about 2 million deliveries per second, 150 million open connections on about 300 gateways, and 6 TB of messages a day if the server keeps history; heartbeats alone are 5 million small packets per second.
>
> **Picture:** counting letters, houses with a tube, and the little "still here" knocks each house makes.

Assumptions: 500 million daily active users; 40 messages sent per user per day; peak 3 × average; 3 delivered copies per message on average (most chats are one-to-one, but recipients have several devices and some messages go to groups); 300 bytes stored per message (text, ids, metadata); 30% of daily users connected at peak; a gateway holds 500,000 connections (WhatsApp ran about a million per chat server in 2014, with headroom); a heartbeat every 30 seconds; 500 bytes on the wire per delivery.

```java
public class Estimate {                                                         // chat app sizing
    public static void main(String[] args) {                                    // assumptions in the text above
        double dau = 500e6, perUser = 40, peakX = 3, copies = 3;                // users, messages each, peak factor, deliveries per message
        double perDay = dau * perUser, avg = perDay / 86_400, peak = avg * peakX; // messages per day and per second
        System.out.printf("messages: %,.0f/day = %,.0f/s average, %,.0f/s peak%n", perDay, avg, peak); // traffic
        System.out.printf("deliveries at peak: %,.0f/s; bandwidth at 500 B each: %.2f GB/s%n", peak * copies, peak * copies * 500 / 1e9); // fan-out
        System.out.printf("storage if history is kept: %.1f TB/day, %.2f PB/year (x3 replicas %.2f PB)%n", perDay * 300 / 1e12, perDay * 300 * 365 / 1e15, perDay * 300 * 365 * 3 / 1e15); // storage
        double conns = dau * 0.30;                                              // connections open at peak
        System.out.printf("connections: %,.0f -> %,.0f gateways at 500,000 each; heartbeats every 30 s: %,.0f/s%n", conns, Math.ceil(conns / 500_000), conns / 30); // gateways
    }                                                                           // end main
}                                                                               // end class
```

```text
messages: 20,000,000,000/day = 231,481/s average, 694,444/s peak
deliveries at peak: 2,083,333/s; bandwidth at 500 B each: 1.04 GB/s
storage if history is kept: 6.0 TB/day, 2.19 PB/year (x3 replicas 6.57 PB)
connections: 150,000,000 -> 300 gateways at 500,000 each; heartbeats every 30 s: 5,000,000/s
```

What the numbers decide: the message rate is high but each message is tiny; **connections** (150 million) and **fan-out** (2 million deliveries a second) shape the design. Keeping all history server-side is petabytes a year, so either budget for it (Messenger, Discord, Slack) or delete messages once every device has them (WhatsApp's original model), which shrinks storage to the undelivered backlog. Heartbeats are a real load: send them only over idle connections, and never fan presence out to everyone.

## 5. Step 3: the API
> **In one line:** a persistent WebSocket (or MQTT/TCP) connection carries small frames both ways (send, ack, push, receipt, typing); plain HTTPS handles history, groups and media uploads.
>
> **Picture:** the tube carries letters and receipts in both directions; the post office counter handles parcels and paperwork.

```text
Connection   wss://chat.example/v1/connect   (auth token, device id; heartbeats when idle)

Client -> server frames
  send     {client_msg_id: "c-7f3a", conv_id: "g42", body: <encrypted>, type: "text"}
  ack      {conv_id: "g42", seq: 1093}             delivered up to seq 1093 on this device
  read     {conv_id: "g42", seq: 1093}             read up to seq 1093
  typing   {conv_id: "g42"}
Server -> client frames
  sent     {client_msg_id: "c-7f3a", conv_id: "g42", seq: 1094, msg_id: "1849...", ts}
  message  {conv_id: "g42", seq: 1094, msg_id, sender, body, ts}
  receipt  {conv_id: "g42", user: "ben", delivered_seq: 1094, read_seq: 1090}
  presence {user: "ben", online: false, last_seen: ts}

HTTPS
  GET  /v1/sync?cursors=g42:1093,d17:88              everything after each cursor (paged)
  GET  /v1/conversations/{id}/messages?before_seq=1000&limit=50   older history
  POST /v1/conversations {type: "group", members: [...]}           create a group
  POST /v1/media -> {upload_url, media_id}           pre-signed upload to object storage
```

The server answers `sent` only after the message is durably stored, so the ✓ means "safe". Acks are cumulative ("up to seq 1093"), so one frame covers a burst of messages.

## 6. Step 4: the data model
> **In one line:** messages are stored by conversation and time bucket, ordered by seq; each user has a list of conversations with read and delivery positions; sessions live in a fast in-memory registry; media lives in object storage.
>
> **Picture:** one ledger per conversation split into monthly volumes, a card per person listing their conversations and where they stopped reading, and a whiteboard showing who is home right now.

| Data | Store | Key and shape | Notes |
|---|---|---|---|
| Messages | Wide-column store (Cassandra/ScyllaDB-like) | partition `(conv_id, bucket)`, clustered by `seq`; `{msg_id, sender, type, body, media_id, ts}` | Append-only; read newest-first by range |
| Conversations | Key-value / SQL | `conv_id → {type, members, last_seq, created_at}` | `last_seq` is the sequence counter |
| User's conversations | Key-value | `user_id → [{conv_id, last_read_seq, muted, …}]` | Builds the chat list |
| Device cursors | Key-value | `(user, device, conv_id) → delivered_seq` | Drives sync and ✓✓ |
| Sessions | Redis-like, with TTL | `user_id → [(device, gateway, since)]` | Lost on crash; rebuilt on reconnect |
| Dedup keys | Redis-like, TTL a day | `(sender_device, client_msg_id) → seq` | Makes retries safe |
| Media | Object storage + CDN | `media_id → encrypted blob` | Referenced from messages |

## 7. Step 5: the high-level design
> **In one line:** clients hold a connection to a gateway; a stateless chat service assigns the sequence number, stores the message, and fans it out: to recipients' gateways (found through the session registry) if online, or to push notifications if not; history and sync are plain reads.
>
> **Picture:** houses connected by tubes to local stations, a central sorting office that numbers and files every letter, and a directory saying which station each house is on today.

```text
 phone/laptop ══ WebSocket ══► Gateway (stateful, ~500k connections each)
                                  │ send frame
                                  ▼
                           Chat service (stateless)
                             1. dedupe (client_msg_id)
                             2. seq = next for conv_id (one owner per conversation)
                             3. write to message store ──► Messages (conv_id, bucket, seq)
                             4. reply "sent" to sender
                             5. fan-out: members → devices → session registry
                                  ├─ online: forward to their gateways ══► push frame to device
                                  └─ offline: push notification service ──► APNs / FCM
 Gateways ──► session registry (who is where), presence service (heartbeats)
 Media: client ─► pre-signed upload ─► object storage ─► CDN ─► recipients download by media_id
```

**Why separate gateways from the chat service?** Gateways are stateful and hold connections for hours, so deploying them means draining connections slowly; the chat logic changes often and stays stateless. Gateways do only framing, auth and heartbeats.

## 8. Deep dive: gateways, the session registry and routing
> **In one line:** each device connects to some gateway; the session registry records which one; to deliver, the chat service looks up every device of every member and forwards the message to those gateways, falling back to a push notification for users with no live connection.
>
> **Picture:** the sorting office checks the directory to see which local station each house is on today, sends the letter there, and posts a card through the door of anyone not connected.

A load balancer spreads new connections over gateways (by least connections; a reconnect may land anywhere). On connect, the gateway writes `user → (device, gateway)` into the registry with a TTL it refreshes; on disconnect it deletes it. A gateway can crash without cleaning up, so entries can be **stale** for up to the TTL: forwarding to a dead gateway fails, and the message simply waits in the store until the device reconnects and syncs.

```java
import java.util.*;                                                             // maps, lists, sets

public class Routing {                                                          // where does one group message go?
    public static void main(String[] args) {                                    // one message from asha's phone
        Map<String, List<String[]>> sessions = new LinkedHashMap<>();           // registry: user -> [device, gateway]
        sessions.put("asha", List.of(new String[]{"phone", "gw1"}, new String[]{"laptop", "gw2"})); // the sender, on two devices
        sessions.put("ben", List.<String[]>of(new String[]{"phone", "gw3"}));   // ben is on gw3, which has just crashed
        sessions.put("chen", List.of());                                        // chen has no live connection
        sessions.put("dev", List.of(new String[]{"phone", "gw1"}, new String[]{"tablet", "gw4"})); // dev on two devices
        Set<String> up = Set.of("gw1", "gw2", "gw4");                           // gw3 is down; its registry entries are stale
        String fromUser = "asha", fromDevice = "phone";                         // who sent it
        Map<String, Integer> perGateway = new TreeMap<>();                      // frames sent to each gateway
        for (String m : List.of("asha", "ben", "chen", "dev")) {                // every member of the group
            boolean reached = false;                                            // did any device of m get it live?
            for (String[] d : sessions.get(m)) {                                // every device of m
                if (m.equals(fromUser) && d[0].equals(fromDevice)) continue;    // the sending device already has it
                if (up.contains(d[1])) {                                        // gateway alive: forward
                    System.out.printf("%-5s %-7s -> %s%n", m, d[0], d[1]);      // live delivery
                    perGateway.merge(d[1], 1, Integer::sum); reached = true;    // count it
                } else System.out.printf("%-5s %-7s -> %s is down: will sync on reconnect%n", m, d[0], d[1]); // stale entry
            }                                                                   // end devices
            if (!reached && !m.equals(fromUser)) System.out.printf("%-5s %-7s -> push notification (APNs/FCM)%n", m, "-"); // wake the app
        }                                                                       // end members
        System.out.println("frames per gateway: " + perGateway);                // load on each gateway
    }                                                                           // end main
}                                                                               // end class
```

```text
asha  laptop  -> gw2
ben   phone   -> gw3 is down: will sync on reconnect
ben   -       -> push notification (APNs/FCM)
chen  -       -> push notification (APNs/FCM)
dev   phone   -> gw1
dev   tablet  -> gw4
frames per gateway: {gw1=1, gw2=1, gw4=1}
```

**Dry run (ben):**

| Step | Looks at | Result |
|---|---|---|
| 1 | registry: ben → (phone, gw3) | one device |
| 2 | is gw3 up? | no (crashed, entry stale) |
| 3 | any device reached? | no → push notification |
| 4 | ben's phone reconnects (to any gateway) | it syncs from its cursor and gets the message |

Notes:
- The message is **stored before** any forwarding, so a failed forward never loses it; live delivery is only a fast path.
- At 150 million connections the registry gets about 150 million entries and a write on every connect; a sharded Redis-like store handles that easily.
- Gateways subscribe to the chat service through direct RPC (look up, then call) or a pub/sub topic per gateway; per-user topics are simpler but mean millions of topics.
- Deploys: drain a gateway slowly (tell clients to reconnect over minutes), or a reconnect storm hits the others.

## 9. Deep dive: message ids and ordering
> **In one line:** time-based ids such as Snowflakes are unique and roughly sorted, but servers' clocks disagree by milliseconds, so a reply can sort before the question; a sequence number per conversation, assigned by one owner, gives everyone the same order.
>
> **Picture:** stamping letters with each sorting office's wall clock vs one clerk per conversation numbering letters as they arrive.

A Snowflake id packs `milliseconds since an epoch` (41 bits), a machine id (10 bits) and a per-millisecond sequence (12 bits) into one 64-bit number. Three messages in one group, in their real order; server 2's clock runs 40 ms slow:

```java
import java.util.*;                                                             // lists

public class Ordering {                                                         // snowflake ids vs a per-conversation sequence
    static long snowflake(long ms, long machine, long seq) {                    // pack the three parts into 64 bits
        return (ms << 22) | (machine << 12) | seq;                              // 41 bits time, 10 bits machine, 12 bits sequence
    }                                                                           // end snowflake

    public static void main(String[] args) {                                    // three messages in real order
        String[] text = {"asha: lunch?", "ben: yes!", "asha: 1 pm"};            // the conversation
        long[] trueMs = {1_000, 1_030, 1_060};                                  // when each was really sent (ms after the epoch)
        int[] server = {1, 2, 1};                                               // which chat server handled it
        long[] skew = {0, 0, -40};                                              // clock error per server: server 2 runs 40 ms slow
        List<long[]> rows = new ArrayList<>();                                  // {id, index}
        for (int i = 0; i < 3; i++) {                                           // each message
            long clock = trueMs[i] + skew[server[i]];                           // what that server's clock says
            long id = snowflake(clock, server[i], 0);                           // its id
            rows.add(new long[]{id, i});                                        // remember
            System.out.printf("%-13s server %d clock %,d ms -> id %,d (ms %d, machine %d, seq %d)%n", text[i], server[i], clock, id, id >> 22, (id >> 12) & 1023, id & 4095); // unpack again
        }                                                                       // end messages
        rows.sort(Comparator.comparingLong(r -> r[0]));                         // order by id
        StringJoiner byId = new StringJoiner(" | ");                            // the order clients would show
        for (long[] r : rows) byId.add(text[(int) r[1]]);                       // in id order
        System.out.println("sorted by snowflake id: " + byId);                  // the reply jumps ahead
        System.out.println("per-conversation seq:   1 " + text[0] + " | 2 " + text[1] + " | 3 " + text[2]); // one owner numbers them on arrival
        System.out.printf("snowflake limits: %,d ids per ms per machine, %,d machines, %.1f years of milliseconds%n", 1 << 12, 1 << 10, Math.pow(2, 41) / (1000.0 * 86_400 * 365.25)); // capacity
    }                                                                           // end main
}                                                                               // end class
```

```text
asha: lunch?  server 1 clock 1,000 ms -> id 4,194,308,096 (ms 1000, machine 1, seq 0)
ben: yes!     server 2 clock 990 ms -> id 4,152,369,152 (ms 990, machine 2, seq 0)
asha: 1 pm    server 1 clock 1,060 ms -> id 4,445,966,336 (ms 1060, machine 1, seq 0)
sorted by snowflake id: ben: yes! | asha: lunch? | asha: 1 pm
per-conversation seq:   1 asha: lunch? | 2 ben: yes! | 3 asha: 1 pm
snowflake limits: 4,096 ids per ms per machine, 1,024 machines, 69.7 years of milliseconds
```

**How to get one order per conversation:**
- **One owner per conversation:** route every send for `conv_id` to the same chat-service instance (consistent hashing, Day 4), which increments `last_seq` in memory and writes it with the message; or use an atomic increment on the conversation's counter (`INCR` in Redis, a conditional update in the database).
- The order is **arrival order at the owner**: if two people press send at the same moment, whoever reaches the owner first is first, and everyone sees that same order. That's "server order", which is what users expect.
- Snowflakes are still useful as globally unique **message ids** (Discord uses them for every id, so they sort by time), just not as the ordering guarantee inside a busy conversation.
- Sequence numbers make **gaps visible**: a device holding seq 43 that receives 45 knows 44 is missing and fetches it (section 11).

## 10. Deep dive: delivery, acks and exactly-once on screen
> **In one line:** every hop retries until it gets an ack (at-least-once), and duplicates are dropped by id at each receiver: the server by the sender's client message id, the device by sequence number; the user sees each message once.
>
> **Picture:** a registered letter: the post office keeps resending until it gets a signature, and the receiver throws away a second copy with a number already in the book.

Mobile networks drop packets in both directions. The sender can't tell "my message was lost" from "the ✓ was lost", so it must resend, and the server must recognise a resend. Four messages; attempt 2's ack is lost, attempt 4's ack is lost and attempt 5 never reaches the server:

```java
import java.util.*;                                                             // sets, maps, lists

public class Delivery {                                                         // retries with and without deduplication
    static String run(boolean dedupe) {                                         // replay the same losses
        Set<Integer> lostAcks = Set.of(2, 4), lostSends = Set.of(5);            // attempts whose ack, or whose send, is lost
        Map<String, Integer> seen = new HashMap<>();                            // client_msg_id -> seq (the dedup table)
        List<String> stored = new ArrayList<>();                                // what the conversation now contains
        int attempt = 0, seq = 0;                                               // global attempt counter, conversation seq
        for (int m = 1; m <= 4; m++) {                                          // four messages, one at a time
            String id = "c" + m;                                                // the client message id, reused on retries
            boolean acked = false;                                              // has the sender seen "sent"?
            while (!acked) {                                                    // retry until acknowledged
                attempt++;                                                      // one more try
                if (lostSends.contains(attempt)) continue;                      // never arrived: timeout, retry
                if (!dedupe || !seen.containsKey(id)) { seq++; seen.put(id, seq); stored.add(seq + ":" + id); } // store (once, if deduping)
                if (lostAcks.contains(attempt)) continue;                       // stored, but the ack was lost: timeout, retry
                acked = true;                                                   // "sent" reached the phone
            }                                                                   // end retries
        }                                                                       // end messages
        return "attempts " + attempt + ", stored " + stored;                    // result
    }                                                                           // end run

    public static void main(String[] args) {                                    // compare
        System.out.println("with dedupe:    " + run(true));                     // each message once
        System.out.println("without dedupe: " + run(false));                    // duplicates on everyone's screen
    }                                                                           // end main
}                                                                               // end class
```

```text
with dedupe:    attempts 7, stored [1:c1, 2:c2, 3:c3, 4:c4]
without dedupe: attempts 7, stored [1:c1, 2:c2, 3:c2, 4:c3, 5:c3, 6:c4]
```

**Dry run (with dedupe):**

| Attempt | Message | Reaches server? | Already in dedup table? | Stored as | Ack reaches phone? |
|---|---|---|---|---|---|
| 1 | c1 | yes | no | seq 1 | yes |
| 2 | c2 | yes | no | seq 2 | **no** |
| 3 | c2 (retry) | yes | yes → seq 2 | – | yes (`sent`, seq 2) |
| 4 | c3 | yes | no | seq 3 | **no** |
| 5 | c3 (retry) | **no** | – | – | – |
| 6 | c3 (retry) | yes | yes → seq 3 | – | yes |
| 7 | c4 | yes | no | seq 4 | yes |

**The recipient side** works the same way in reverse: the gateway pushes `message` frames; the device acks cumulatively (`ack seq 1094`); anything unacked is re-sent after reconnect (from the store, via sync); the device ignores any seq it already has. The dedup table needs a TTL longer than the longest retry window (a day is plenty) and must be written in the same step as the message, or a crash between the two reopens the duplicate window.

**The ticks:** ✓ = stored by the server (`sent`), ✓✓ = every recipient device acked (delivered), blue = read receipt. In a group, ✓✓ means *all* members; the server tracks the minimum delivered seq per member.

## 11. Deep dive: multi-device sync, offline and gaps
> **In one line:** each device remembers the last seq it has per conversation; on reconnect it asks for everything after its cursors, in pages; live pushes that arrive out of order are held until the gap is filled, and duplicates are dropped.
>
> **Picture:** a bookmark in each copy of the ledger: open it, read on from the bookmark, and if page 10 is missing, wait for it before reading page 11.

A conversation holds messages 1–12. The laptop went offline after seq 3; the phone is online at seq 8 and receives live pushes, one of them duplicated and one delayed; a new tablet is added.

```java
import java.util.*;                                                             // lists, sorted sets

public class SyncCursor {                                                       // cursors, pages, gaps and duplicates
    static List<Integer> after(int cursor, int limit) {                         // the server's sync query
        List<Integer> page = new ArrayList<>();                                 // messages with seq > cursor
        for (int s = cursor + 1; s <= 12 && page.size() < limit; s++) page.add(s); // the conversation holds seq 1..12
        return page;                                                            // at most limit of them
    }                                                                           // end after

    static List<Integer> before(int seq, int limit) {                           // the history query: newest first, shown oldest first
        List<Integer> page = new ArrayList<>();                                 // messages with seq < the given one
        for (int s = seq - 1; s >= 1 && page.size() < limit; s--) page.add(0, s); // walk backwards, keep display order
        return page;                                                            // at most limit of them
    }                                                                           // end before

    public static void main(String[] args) {                                    // three devices
        int laptop = 3;                                                         // the laptop's cursor when it reconnects
        for (int p = 1; ; p++) {                                                // page through
            List<Integer> got = after(laptop, 3);                               // three per page
            if (got.isEmpty()) { System.out.println("laptop page " + p + ": [] (up to date)"); break; } // done
            laptop = got.get(got.size() - 1);                                   // move the cursor to the last one received
            System.out.println("laptop page " + p + ": " + got + " cursor " + laptop); // progress
        }                                                                       // end paging
        int phone = 8; TreeSet<Integer> held = new TreeSet<>();                 // the phone's cursor and out-of-order buffer
        for (int s : new int[]{9, 11, 9, 10, 12}) {                             // live pushes as they arrive
            if (s <= phone || held.contains(s)) { System.out.println("phone got " + s + ": duplicate, ignored"); continue; } // already have it
            if (s > phone + 1) { held.add(s); System.out.println("phone got " + s + ": gap (" + (phone + 1) + " missing), held"); continue; } // wait for the gap
            StringJoiner shown = new StringJoiner(" "); shown.add(String.valueOf(s)); phone = s; // the next one: show it
            while (held.contains(phone + 1)) { phone++; held.remove(phone); shown.add(String.valueOf(phone)); } // and anything it unblocks
            System.out.println("phone got " + s + ": shown " + shown + ", cursor " + phone); // progress
        }                                                                       // end pushes
        List<Integer> newest = before(13, 3);                                   // a new device starts from the newest page
        System.out.println("tablet (new) newest page: " + newest + "; older pages on scroll with before_seq=" + newest.get(0)); // history is loaded backwards
    }                                                                           // end main
}                                                                               // end class
```

```text
laptop page 1: [4, 5, 6] cursor 6
laptop page 2: [7, 8, 9] cursor 9
laptop page 3: [10, 11, 12] cursor 12
laptop page 4: [] (up to date)
phone got 9: shown 9, cursor 9
phone got 11: gap (10 missing), held
phone got 9: duplicate, ignored
phone got 10: shown 10 11, cursor 11
phone got 12: shown 12, cursor 12
tablet (new) newest page: [10, 11, 12]; older pages on scroll with before_seq=10
```

**Dry run (phone):**

| Push | Cursor before | Held before | Action | Cursor after |
|---|---|---|---|---|
| 9 | 8 | – | next in line: show | 9 |
| 11 | 9 | – | 10 missing: hold 11 | 9 |
| 9 | 9 | {11} | already have it: ignore | 9 |
| 10 | 9 | {11} | show 10, then 11 from the buffer | 11 |
| 12 | 11 | – | show | 12 |

In a real app the phone doesn't just wait: if a gap isn't filled within a second or two, it calls `sync` with its cursor. The `sync` call carries cursors for **all** conversations (`g42:1093,d17:88,…`), so the server can answer "these 3 conversations have news" quickly by comparing with each conversation's `last_seq`. With end-to-end encryption each device has its own keys, so the sender encrypts a copy per device (or uses a shared group key, section 15).

## 12. Deep dive: groups and fan-out
> **In one line:** small groups can copy each message into every member's inbox (fan-out on write); big groups and channels store one log per conversation and let members read from it with their cursors, sending live frames only to members who are online and pushes only to those who want them.
>
> **Picture:** photocopying a memo into every pigeonhole for a team of five, vs pinning one copy on the noticeboard for a whole school and ringing a bell only for people in the room.

Per message, assuming 30% of members online with 1.5 devices each, and 20% of offline members with notifications on:

```java
public class GroupFanout {                                                      // cost of one message by group size
    public static void main(String[] args) {                                    // per-message work
        int[] sizes = {2, 50, 1_024, 100_000};                                  // a chat, a group, a max-size group, a big channel
        double online = 0.30, devices = 1.5, unmuted = 0.20, bytes = 300;       // assumptions above
        System.out.println(" members | inbox copies |  inbox bytes | log writes | live frames (avg) | pushes (avg)"); // header
        for (int n : sizes) {                                                   // each size
            double live = (n - 1) * online * devices;                           // frames to online devices (not the sender)
            double pushes = (n - 1) * (1 - online) * unmuted;                   // notifications to offline, unmuted members
            System.out.printf("%,8d | %,12d | %,12.0f | %10d | %,16.1f | %,12.1f%n", n, n, n * bytes, 1, live, pushes); // one row
        }                                                                       // end sizes
    }                                                                           // end main
}                                                                               // end class
```

```text
 members | inbox copies |  inbox bytes | log writes | live frames (avg) | pushes (avg)
       2 |            2 |          600 |          1 |              0.4 |          0.1
      50 |           50 |       15,000 |          1 |             22.0 |          6.9
   1,024 |        1,024 |      307,200 |          1 |            460.3 |        143.2
 100,000 |      100,000 |   30,000,000 |          1 |         44,999.5 |     13,999.9
```

**Choosing:**
- **One-to-one and small groups (WhatsApp-style, up to ~1,000):** either model works; a per-conversation log plus per-device cursors keeps storage at one copy, and live delivery is the same either way.
- **Big channels (Discord, Slack, Telegram channels):** one log per channel, never per-member copies (100,000 copies is 30 MB of writes for one 300-byte message). Clients load the channel when they open it; live frames go only to members currently connected (and ideally only those viewing the server or channel); unread counts come from comparing the channel's `last_seq` with the member's `last_read_seq`.
- **Pushes for big groups:** only for mentions and direct replies, or a summary ("12 new messages"); a push per message to 14,000 phones is spam and costs money.
- **Membership changes:** a new member's cursor starts at the current `last_seq` (they don't see old messages unless allowed); a removed member stops receiving immediately, and with end-to-end encryption the group key is rotated (section 15).

## 13. Deep dive: storing messages without hot partitions
> **In one line:** partition messages by conversation and a fixed time bucket so a busy conversation spreads over many partitions while a quiet one still reads its recent history from one or two; pick bucket sizes so partitions stay small, and shield the store from read storms with caching and request coalescing.
>
> **Picture:** one ledger per conversation split into volumes by month for a quiet family, but by the hour for a stadium's announcement board.

Discord partitions by `(channel_id, bucket)`, where the bucket is a static time window, and orders messages by Snowflake id. The program shows partition sizes (at 300 bytes per message) and how many buckets must be read to show the latest 50 messages, for three conversations and four bucket sizes; a rule of thumb for wide-column stores is to keep partitions well under about 100 MB.

```java
public class Buckets {                                                          // partition size vs read fan-out
    public static void main(String[] args) {                                    // three conversations, four bucket sizes
        String[] names = {"two friends", "family group", "busy community"};     // conversations
        double[] perDay = {50, 2_000, 2_000_000};                               // messages per day in each
        double[] days = {1.0 / 24, 1, 10, 30};                                  // bucket lengths in days
        System.out.println("conversation     1 hour            1 day             10 days           30 days"); // header
        for (int i = 0; i < names.length; i++) {                                // each conversation
            StringBuilder row = new StringBuilder(String.format("%-16s", names[i])); // its name
            for (double d : days) {                                             // each bucket length
                double perBucket = perDay[i] * d, mb = perBucket * 300 / 1e6;   // messages and MB in one partition
                long reads = (long) Math.ceil(50 / perBucket - 1e-9);           // buckets to read for the latest 50 (minus a hair for rounding)
                row.append(String.format(" %8.1f MB %3d%s", mb, Math.max(1, reads), mb > 100 ? "!" : " ")); // ! = too big
            }                                                                   // end buckets
            System.out.println(row);                                            // one row
        }                                                                       // end conversations
    }                                                                           // end main
}                                                                               // end class
```

```text
conversation     1 hour            1 day             10 days           30 days
two friends           0.0 MB  24       0.0 MB   1       0.2 MB   1       0.5 MB   1 
family group          0.0 MB   1       0.6 MB   1       6.0 MB   1      18.0 MB   1 
busy community       25.0 MB   1     600.0 MB   1!   6000.0 MB   1!  18000.0 MB   1!
```

Each cell is the partition size and the number of buckets read for the latest 50 messages; `!` marks partitions over 100 MB. No single bucket size fits all: one hour is right for the busy community (25 MB) but makes the two friends read 24 buckets; 30 days suits the friends but gives the community an 18 GB partition. Fixes:
- **Bucket size per conversation**, chosen when it's created and changed as it grows (store the bucket length with the conversation), or a small index of non-empty buckets so reads skip empty ones.
- **Read storms:** a big announcement makes thousands of members read the same newest page at once. Discord's data services **coalesce** identical concurrent reads into one database query and route requests by channel id so the coalescing works; a cache of each conversation's newest page does the same.
- **Store choice:** an append-heavy, range-read workload fits wide-column stores (Cassandra/ScyllaDB, HBase). Discord moved trillions of messages from 177 Cassandra nodes to 72 ScyllaDB nodes, with p99 history reads falling from 40–125 ms to 15 ms.
- **Retention:** if the server deletes messages once all devices have them, the store holds only the undelivered backlog (with a limit such as 30 days), which is far smaller.

## 14. Deep dive: presence, last seen and typing
> **In one line:** a device is online while its heartbeats keep arriving, and offline after a timeout; presence changes are sent only to people who are looking (an open chat or a visible contact list), never broadcast to every contact; typing indicators are fire-and-forget.
>
> **Picture:** a porch light that stays on while someone keeps flicking the switch every 30 seconds, visible only to neighbours who happen to look out of the window.

```java
public class Presence {                                                         // heartbeats with a timeout, and fan-out cost
    public static void main(String[] args) {                                    // one phone, then the whole user base
        int[] beats = {0, 30, 60, 90, 200, 230};                                // heartbeat times (s): a tunnel between 90 and 200
        int timeout = 60, last = -1; String state = "";                         // offline after 60 s of silence
        for (int t = 0; t <= 240; t += 10) {                                    // the presence service checks every 10 s
            for (int b : beats) if (b <= t) last = b;                           // the latest heartbeat so far
            String now = t - last > timeout ? "offline (last seen " + last + " s)" : "online"; // the rule
            if (!now.equals(state)) System.out.println("t=" + t + " s: " + now); // print changes only
            state = now;                                                        // remember
        }                                                                       // end checks
        double users = 500e6, changes = 20, contacts = 200;                     // users, online/offline changes per day, contacts each
        double toAll = users * changes * contacts / 86_400;                     // pushing every change to every contact
        System.out.printf("presence to all contacts: %,.0f events/s; only to the 2%% watching: %,.0f events/s%n", toAll, toAll * 0.02); // fan-out
    }                                                                           // end main
}                                                                               // end class
```

```text
t=0 s: online
t=160 s: offline (last seen 90 s)
t=200 s: online
presence to all contacts: 23,148,148 events/s; only to the 2% watching: 462,963 events/s
```

The timeout trades accuracy for noise: shorter means users flicker offline in every lift; longer means "online" for a minute after they've gone. Phones also go quiet when the operating system suspends the app, so "last seen" is approximate by design. Design rules:
- **Subscribe, don't broadcast:** a client subscribes to presence for the chats it has open (and the visible part of the contact list); the presence service pushes only to subscribers. That turns 23 million events per second into about half a million.
- **Store presence in memory** (a sharded Redis-like store with TTLs equal to the timeout); it doesn't need to be durable.
- **Typing:** a `typing` frame forwarded to the conversation's online members, expiring after a few seconds; never stored, never retried.
- **Privacy settings** (hide last seen, read receipts off) are checked before sending.
- **Degrade first:** under load, shed presence and typing before messages.

## 15. Deep dive: push notifications, media, end-to-end encryption, failures
> **In one line:** offline devices are woken through Apple's and Google's push services; media goes to object storage through pre-signed uploads and is referenced from messages; end-to-end encryption means the server routes ciphertext it can't read; and every failure is survivable because messages are stored before delivery and clients sync from cursors.
>
> **Picture:** a doorbell for sleeping houses, a parcel locker for big items, sealed envelopes only the recipient can open, and a ledger that lets anyone catch up after a storm.

**Push notifications:** each device registers a push token (APNs on iOS, FCM on Android) with the server. For an offline device the notification service sends a push; with end-to-end encryption the push says only "new message" (or carries the ciphertext for the app to decrypt in a notification extension). Collapse several messages into one notification, respect mute settings, and remove tokens the push service reports as invalid.

**Media:** the sender asks for an upload URL, uploads the (encrypted) file straight to object storage, then sends a normal message with `media_id`, size, a small inline thumbnail and the decryption key (inside the encrypted message). Recipients download through a CDN. Big files resume in chunks. Without end-to-end encryption the server can deduplicate identical files by hash; with it, each upload is unique.

**End-to-end encryption (Signal protocol, used by WhatsApp and Signal):** every device has identity keys and uploads public "prekeys" to the server. A sender fetches the recipient device's prekeys to agree a shared secret without the recipient being online (X3DH), then the Double Ratchet derives a new key for every message, so stealing one key doesn't reveal past or future messages. Groups use **sender keys**: each member shares a sender key with the group once (pairwise encrypted), then encrypts each message once instead of once per member; when someone leaves, keys are rotated. With several devices per user, each device is a separate recipient. The server still sees metadata (who talks to whom, when, sizes).

**Failure modes:**

| Failure | Effect | Response |
|---|---|---|
| A gateway crashes | 500,000 devices disconnect at once | Clients reconnect with exponential backoff and jitter (Day 9) to other gateways, then sync from cursors; registry entries expire |
| Gateway deploy | Same, if done abruptly | Drain slowly: ask clients to reconnect in batches over many minutes |
| The owner of a conversation's seq fails | Sends for it stall | Another instance takes over; it reads `last_seq` and uses a conditional write (`seq = last_seq + 1 only if unchanged`) so two owners can't issue the same seq |
| Message store partition slow | Sends fail or slow down | Replicas (quorum writes), retries with the same client message id, coalesced reads |
| Session registry lost | Live forwarding misses | Clients re-register on heartbeat; messages are stored anyway and arrive on sync |
| Push service outage | Offline users not woken | Messages wait; they arrive when the app opens |
| A region fails | Users there disconnect | Users are homed to a region; they reconnect to another region, which reads their conversations from replicated storage |

**Multi-region:** users connect to the nearest region; each conversation has a **home region** that owns its sequence numbers (usually where its members are). A message between continents goes sender → nearest gateway → the conversation's home region (seq, store) → recipients' regions. Replicate message storage across regions asynchronously for reads and disaster recovery.

## 16. Common mistakes
> **In one line:** the usual slips are polling instead of persistent connections, forwarding before storing, trusting timestamps for order, no deduplication of retries, per-member copies for huge groups, and broadcasting presence.
>
> **Picture:** a postal service that phones every house each minute, hands letters over before writing them in the ledger, and photocopies every school notice for each pupil.

1. **HTTP polling** for new messages: millions of empty requests and seconds of delay; use persistent connections.
2. **Forwarding before storing**: a crash after forwarding but before storing loses an acknowledged message, or shows one that never existed.
3. **Ordering by timestamps** from different servers or phones (a 40 ms clock skew put the reply before the question).
4. **No client message id**, so a retry after a lost ack shows the message twice (6 stored instead of 4 in `Delivery`).
5. **No cursors**: reconnecting devices download everything again or miss messages.
6. **Ignoring gaps and duplicates** in live pushes.
7. **Per-member copies for big channels** (30 MB of writes for one message to 100,000 members).
8. **One bucket size for every conversation**: huge hot partitions or many empty reads.
9. **Broadcasting presence** to every contact (23 million events per second instead of about half a million).
10. **Pushes for every message in big groups.**
11. **Restarting gateways all at once**, causing a reconnect storm.
12. **Forgetting multi-device**: one cursor per user instead of per device, or encrypting only for the phone.

## 17. Every-corner checklist
> **In one line:** questions to answer before you call the chat app designed.
>
> **Picture:** the sorting office's opening checklist.

- [ ] Requirements: one-to-one, groups (max size), channels, media, receipts, presence, typing, multi-device, history, end-to-end encryption?
- [ ] Estimates: messages per second (peak), deliveries, connections and gateways, storage (kept or deleted after delivery), heartbeat load?
- [ ] API: persistent connection frames (send, sent, message, ack, read, typing, presence), sync with cursors, history paging, media upload?
- [ ] Data model: messages by (conversation, bucket, seq), conversations with `last_seq`, per-user lists, per-device cursors, sessions, dedup keys, media?
- [ ] Routing: session registry with TTLs, stale entries, gateway-to-service messaging, push fallback?
- [ ] Ordering: per-conversation seq from one owner, conditional writes on failover, Snowflakes for ids?
- [ ] Delivery: store before ack, client message id dedupe, cumulative acks, resend on reconnect, ✓ / ✓✓ / read semantics in groups?
- [ ] Sync: per-device cursors for all conversations, paging, gap detection, new-device history?
- [ ] Groups: fan-out model by size, live frames only to online members, pushes only for mentions in big groups, membership changes?
- [ ] Storage: bucket size per conversation, hot partitions, coalesced reads, retention?
- [ ] Presence: heartbeat interval and timeout, subscriptions instead of broadcast, privacy settings, shed first?
- [ ] Failures and regions: gateway crash and drain, owner failover, registry loss, push outage, home regions?

## 18. Interview questions with answers
> **In one line:** short, spoken-style answers to the questions asked most.
>
> **Picture:** flashcards you can say out loud in 30 seconds each.

**Q1. How do clients receive messages in real time?**
A persistent WebSocket (or MQTT/TCP) connection to a gateway; the server pushes frames down it. Polling wastes requests and adds delay; long polling and server-sent events are fallbacks.

**Q2. How does a message find the recipient's connection?**
A session registry maps each user to their devices' gateways; the chat service looks up every member's devices and forwards to those gateways. No live connection means a push notification, and the message waits in the store.

**Q3. How do you guarantee ordering?**
A sequence number per conversation, assigned by a single owner (consistent hashing of `conv_id`, or an atomic counter) in arrival order. Clients sort by seq and detect gaps. Timestamps from different machines can't be trusted for order.

**Q4. How do you avoid losing or duplicating messages?**
Store before acknowledging; the sender retries until it gets `sent`, with the same client message id, which the server deduplicates; devices ack cumulatively and drop seqs they already have. At-least-once delivery plus deduplication looks exactly-once to users.

**Q5. How does multi-device sync work?**
Each device keeps a cursor (last seq) per conversation; on reconnect it calls sync with all its cursors and pages through what's new; live pushes fill in afterwards. Each device is a separate recipient for delivery and encryption.

**Q6. Fan-out on write or on read for groups?**
Small groups: either (copies are cheap). Big channels: one log per channel, read with cursors; live frames only to online members; pushes only for mentions.

**Q7. Which database for messages?**
A wide-column store (Cassandra, ScyllaDB, HBase) partitioned by conversation and time bucket, clustered by seq: fast appends and range reads of recent history. Discord stores trillions of messages this way.

**Q8. How many connections can a server hold?**
Hundreds of thousands to millions with an event-driven server: WhatsApp showed 2.28 million on one box in 2012 and ran about a million per chat server in 2014. Plan ~500,000 with headroom: about 300 gateways for 150 million connections.

**Q9. How do you implement presence?**
Heartbeats over the connection, offline after a timeout, stored in memory with a TTL; changes pushed only to subscribers who are looking at that user, not to all contacts.

**Q10. How do read receipts work in groups?**
Each member's device sends `read seq N`; the server stores the member's `last_read_seq` and sends receipts to the sender; "read by all" is the minimum across members.

**Q11. How does end-to-end encryption change the design?**
The server routes ciphertext and can't read, search or deduplicate content; devices exchange keys via prekeys stored on the server (Signal protocol); groups use sender keys; every device is encrypted for separately; pushes carry no plaintext.

**Q12. What happens when a gateway dies?**
Its devices reconnect elsewhere with jittered backoff and sync from their cursors; nothing is lost because messages were stored before delivery; stale registry entries expire.

## 19. Scenario-based questions
> **In one line:** realistic situations an interviewer describes, with what you'd do.
>
> **Picture:** a flight simulator for chat trouble.

1. **Users see some messages twice after a network blip.** Missing or expired deduplication; dedupe by client message id (stored with the message) and drop seqs the device already has.
2. **A reply sometimes appears above the question.** Ordering by timestamps; switch to per-conversation sequence numbers from one owner.
3. **After a deploy, half the users can't connect for ten minutes.** Gateways were restarted together; drain slowly, and make clients reconnect with exponential backoff and jitter.
4. **A big community channel's announcement slows the whole database.** A hot partition and a read storm; coalesce identical reads, cache the newest page, route by channel id; smaller buckets for that channel.
5. **Laptop users miss messages that phone users see.** Cursors kept per user instead of per device, or messages encrypted only for the phone.
6. **Messages to users on a crashed gateway vanish.** Forwarding happened before storing, or the client never syncs; store first, sync from cursors on reconnect.
7. **Presence traffic is bigger than message traffic.** Broadcasting to all contacts; subscribe-on-view, longer heartbeat intervals on idle connections, shed presence under load.
8. **Phones in big groups buzz constantly and users uninstall.** Push only mentions and replies in big groups, collapse notifications, respect mute.
9. **Two chat-service instances both think they own a conversation.** After a failover, both issue seqs; use a conditional write on `last_seq` (or a lease with fencing tokens, Day 5) so only one succeeds.
10. **Storage costs grow by petabytes a year.** Delete messages from the server once all devices have them (with a cap on how long undelivered ones wait), or move old buckets to cheaper storage.
11. **A user adds a new laptop and wants their history.** Without server history: transfer from the phone (encrypted, device to device); with server history: page backwards with `before_seq`, newest first.
12. **Users in India chat with users in the US with high latency.** Route through the conversation's home region; place it near most members; keep gateways local.
13. **The push provider rejects many tokens.** Remove invalid tokens it reports, refresh tokens on app start, and don't retry them blindly.
14. **Legal asks what you can hand over for an end-to-end encrypted chat.** Only metadata you store (who, when, sizes); minimise it and set retention limits.

## 20. Practice tasks
> **In one line:** small changes to today's programs that build real understanding.
>
> **Picture:** a gym session for the ideas you just read.

1. In `Estimate`, change to 2 billion daily users and 60 messages each. How many gateways and how much storage per year?
2. In `Routing`, bring gw3 back and take chen online on gw2. What changes?
3. In `Ordering`, make server 2's clock 40 ms fast instead of slow. Is the order still wrong?
4. In `Delivery`, lose acks 1, 2 and 3. How many attempts are needed, and how many duplicates appear without deduplication?
5. In `SyncCursor`, push 9, 12, 11, 10 to the phone. Trace the buffer.
6. In `GroupFanout`, make 80% of members online. How many live frames for 100,000 members?
7. In `Buckets`, add a "school group" with 20,000 messages a day. Which bucket size fits?
8. In `Presence`, set the timeout to 120 s. Does the phone ever look offline?
9. Practice set: `day-12-practice-problems.md`.

## 21. Quick revision
> **In one line:** the whole design in a few lines.
>
> **Picture:** the back of a postcard.

- Requirements: one-to-one and groups, media, receipts, presence, multi-device, offline; under a second; ordered; nothing lost or doubled.
- Estimates: 20 billion messages a day (231,481/s, 694,444/s peak), ~2 million deliveries/s, 150 million connections on ~300 gateways, 6 TB/day if history is kept, 5 million heartbeats/s.
- Design: gateways hold connections; a stateless chat service dedupes, assigns seq, stores, then fans out via the session registry; offline → push.
- Ordering: per-conversation seq from one owner; Snowflakes as ids only (clock skew reorders).
- Delivery: store before `sent`; retries with client message ids; cumulative acks; ✓ / ✓✓ / read.
- Sync: per-device cursors, paging, gap detection; new devices page backwards.
- Groups: one log plus cursors for big channels; live frames to online members only; pushes for mentions.
- Storage: partitions by (conversation, bucket); bucket size per conversation; coalesced reads.
- Presence: heartbeats and timeouts, in memory, subscribers only.
- End-to-end encryption: Signal protocol, sender keys for groups, per-device encryption.

---

**Next:** [Day 13: design a news feed](day-13-news-feed.md): fan-out on write vs read, ranking and celebrity accounts.
