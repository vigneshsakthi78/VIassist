# System Design Day 15: Design file storage and sync, like Dropbox or Google Drive (requirements, estimates, API, data model, chunking and deduplication, content-defined chunking, resumable uploads, the sync journal and cursors, conflicts, sharing and permissions, storage cost with erasure coding, change notifications, versions, failures)

**Goal:**
- Design a service where people keep files in the cloud, see the same folder on every device within seconds, share folders with others, and never lose a byte.
- Work through what makes it hard: huge files on flaky connections, sending only what changed, storing each piece of data once, telling every device what changed, two people editing the same file, permissions on folder trees, and storing exabytes cheaply but safely.
- Size it and know what fails first.

**How this was verified, honestly:**
- Every program is plain Java run with JDK 21 on fixed inputs, with real outputs pasted under it; the estimates, chunk lists, deduplication savings, journal replays, conflict decisions, permission checks and storage costs were recomputed in Python.
- Facts were read on 5 Dec 2026 (IST) from **Dropbox's content-hash reference** (files are split into blocks of 4 MB, 4,194,304 bytes, the last one possibly smaller; each block is hashed with SHA-256, and the file's content hash is the SHA-256 of the concatenated block hashes), **Dropbox's public API specification** (a single upload request should carry at most 150 MB; an upload session accepts files up to 350 GB and can be used for at most 48 hours; `list_folder/longpoll` waits 30 to 480 seconds for changes on a cursor, then `list_folder/continue` returns them) and **Amazon S3's multipart upload limits** (up to 10,000 parts, each 5 MiB to 5 GiB except the last, objects up to 48.8 TiB).

---

## 1. The problem
> **In one line:** let users upload, download, edit, delete and share files and folders from any device, keep every device's copy in sync within seconds, upload and download efficiently over bad networks, keep old versions, and store everything durably and cheaply.
>
> **Picture:** a magic filing cabinet with a twin in every room of your house and your friends' houses: put a page in one, and it appears in all the twins; tear a page, and every twin knows which version came first.

Without a careful design, a one-byte edit re-uploads a 2 GB video, a dropped connection restarts the upload from zero, two laptops overwrite each other's work, and the storage bill grows with every copy of the same holiday photo. The hard parts are moving and storing bytes efficiently (blocks), keeping a consistent picture of the tree (metadata and a journal), and handling concurrent edits.

## 2. Key definitions
> **In one line:** the vocabulary for this design.
>
> **Picture:** the filing office's glossary.

| Term | Meaning in plain words |
|---|---|
| Block (chunk) | A piece of a file, here 4 MB; stored and transferred independently. |
| Block hash | SHA-256 of the block's bytes; the block's name and its fingerprint. |
| Blocklist | The ordered list of block hashes that makes up one version of a file. |
| Deduplication | Storing a block once even if many files (or users) contain it. |
| Metadata | Everything except the bytes: names, folders, sizes, versions, blocklists, owners, permissions. |
| Namespace | A tree of files with one owner or one shared folder; the unit of sharing and of metadata sharding. |
| Journal | An append-only, numbered list of changes in a namespace; devices sync by reading it from their last position. |
| Cursor | A device's position in the journal(s): "I have seen everything up to change 1,042". |
| Conflict | Two edits to the same file made from the same starting version; one becomes a "conflicted copy". |
| Erasure coding | Splitting data into k pieces plus m parity pieces, so any k of the k + m rebuild it (cheaper than copies). |

## 3. Step 1: requirements
> **In one line:** upload, download, sync across devices, share, versions and restore, offline edits, big files; changes visible on other devices within seconds; never lose data; storage cost per byte kept low; hundreds of millions of users.
>
> **Picture:** the filing office's service promise: every twin cabinet up to date in seconds, nothing ever lost, and the warehouse rent kept low.

**Functional:**
1. Upload and download files of any size (up to hundreds of GB), resumable.
2. Folders: create, move, rename, delete (to trash), restore.
3. Sync: a desktop or phone client mirrors the user's tree; offline edits sync later.
4. Sharing: share a folder or file with people (view or edit) or by link; shared folders appear in each member's tree.
5. Versions: keep previous versions for a period (say 30 days) and restore them.
6. Notifications of changes to all devices and collaborators.

**Non-functional:**
- **Durability:** never lose a committed file (designs aim for 11 nines or more per year).
- **Availability:** reading and uploading work even if a data centre fails.
- **Sync latency:** other devices see a change within a few seconds.
- **Efficiency:** transfer only changed blocks; store identical blocks once; cheap storage for cold data.
- **Consistency:** each namespace has one clear order of changes; no silent overwrites.
- **Scale:** 500 million users, 100 million daily, exabytes of data.

**Out of scope:** real-time co-editing inside documents (Google Docs style operational transforms), full-text search, previews and thumbnails (mention only).

## 4. Step 2: estimates
> **In one line:** about 5 EB of user data (4 EB after deduplication), which costs 12 EB of disk with three copies but 6 EB with erasure coding; about 400 TB of new bytes a day (37 Gbit/s average, 111 at peak); 5,787 file changes per second; a trillion blocks with a 64 TB block index; tens of millions of open change-notification connections.
>
> **Picture:** the warehouse floor plan and the number of delivery vans per hour.

Assumptions: 500 million users storing 10 GB each on average; deduplication saves 20% (assumed); 100 million daily users each change 5 files a day, average file 2 MB, and block-level sync uploads only 40% of the bytes (only changed blocks); peak 3 × average; 4 MB blocks with 64 bytes of index each (hash plus location); metadata 500 bytes per file and 3,000 files per user; 50 million devices connected at peak, 100,000 connections per server.

```java
public class Estimate {                                                         // file storage sizing
    public static void main(String[] args) {                                    // assumptions in the text above
        double logical = 500e6 * 10e9, stored = logical * 0.8;                  // bytes users think they have; after dedupe
        System.out.printf("data: %.0f EB logical, %.0f EB after dedupe; disk with 3 copies %.0f EB, with erasure coding (1.5x) %.0f EB%n", logical / 1e18, stored / 1e18, stored * 3 / 1e18, stored * 1.5 / 1e18); // storage
        double changes = 100e6 * 5, upBytes = changes * 2e6 * 0.4;              // file changes per day; new bytes per day
        System.out.printf("uploads: %,.0f changes/day = %,.0f/s; %.0f TB/day = %.0f Gbit/s average, %.0f Gbit/s peak%n", changes, changes / 86_400, upBytes / 1e12, upBytes * 8 / 86_400 / 1e9, upBytes * 8 * 3 / 86_400 / 1e9); // write load
        double blocks = stored / 4e6;                                           // blocks at 4 MB
        System.out.printf("blocks: %.1f trillion, index %.0f TB; metadata %.0f TB for %.1f trillion files%n", blocks / 1e12, blocks * 64 / 1e12, 500e6 * 3_000 * 500 / 1e12, 500e6 * 3_000 / 1e12); // indexes
        System.out.printf("notification connections: 50,000,000 at peak = %,d servers at 100,000 each%n", 50_000_000 / 100_000); // long-polls
    }                                                                           // end main
}                                                                               // end class
```

```text
data: 5 EB logical, 4 EB after dedupe; disk with 3 copies 12 EB, with erasure coding (1.5x) 6 EB
uploads: 500,000,000 changes/day = 5,787/s; 400 TB/day = 37 Gbit/s average, 111 Gbit/s peak
blocks: 1.0 trillion, index 64 TB; metadata 750 TB for 1.5 trillion files
notification connections: 50,000,000 at peak = 500 servers at 100,000 each
```

What the numbers decide: the bytes are enormous but simple (immutable blocks named by hash: perfect for a blob store with erasure coding); the metadata is much smaller but complex and transactional (sharded relational databases); the per-second rates are moderate. **Erasure coding halves the disk bill compared with three copies**, which at exabyte scale is the biggest cost decision in the whole design. Block-level sync cuts the upload bandwidth by more than half.

## 5. Step 3: the API
> **In one line:** clients ask which blocks the server lacks, upload only those, then commit a new file version as a blocklist with the version they started from; they sync by asking for changes since their cursor and long-polling for news.
>
> **Picture:** the clerk checks which pages the warehouse already has, you hand over only the missing pages, then you sign the index card that says which pages make up the file.

```text
POST /v1/blocks/check   {hashes: ["h1","h2","h3"]}          -> {missing: ["h3"]}
PUT  /v1/blocks/{hash}  <4 MB of bytes>                     (server re-hashes and rejects a mismatch)
POST /v1/files/commit   {namespace, path, blocklist: ["h1","h2","h3"], size, base_rev: 17}
  -> 200 {rev: 18}   or   409 {conflict, current_rev: 19}   (someone else changed it first)
GET  /v1/files/{id}?rev=18  -> {blocklist, size}           then GET /v1/blocks/{hash} (via CDN, signed URLs)

GET  /v1/changes?cursor=c-1042   -> {entries: [...], cursor: "c-1050", has_more: false}
GET  /v1/changes/longpoll?cursor=c-1050&timeout=60 -> {changes: true} (or false after the timeout)
POST /v1/shares {namespace, user or link, role: viewer|editor}
POST /v1/files/move | delete | restore {rev}
```

Big uploads use **upload sessions** (Dropbox: up to 150 MB per request, 350 GB per file, a session lasts 48 hours; S3 multipart: up to 10,000 parts of 5 MiB to 5 GiB): the session id and the list of received parts let a client resume after a dropped connection.

## 6. Step 4: the data model
> **In one line:** an immutable block store keyed by hash; per-namespace metadata (files, folders, versions with blocklists, a journal) in sharded SQL; sharing and permissions per namespace; per-device cursors kept by the clients.
>
> **Picture:** a warehouse of numbered pages that never change, and a card catalogue per cabinet saying which pages make which document, plus a logbook of every change.

| Data | Store | Key and shape | Notes |
|---|---|---|---|
| Blocks | Blob store (erasure-coded) | `sha256 → 4 MB bytes` | Immutable; written once; reference-counted or garbage-collected |
| Block index | Distributed key-value | `sha256 → {location, size, refcount}` | 1 trillion entries, 64 TB |
| Files and folders | Sharded SQL, by namespace | `(namespace, file_id) → {parent_id, name, latest_rev, size, deleted}` | Path lookups via parent and name |
| Versions | Same shard | `(namespace, file_id, rev) → {blocklist, size, modified_by, time}` | Old versions kept 30 days or more |
| Journal | Same shard | `(namespace, seq) → {file_id, op, rev}` | Strictly increasing per namespace |
| Namespaces and shares | SQL | `namespace → owner`; `(namespace, user) → role, mount path` | A shared folder is its own namespace |
| Devices | SQL / key-value | `device → user, last cursor seen (for diagnostics)` | The client stores its own cursor |

Putting a namespace's files, versions and journal on **one shard** means a commit (new version + journal entry + latest pointer) is a single local transaction.

## 7. Step 5: the high-level design
> **In one line:** clients hash files into blocks and talk to a metadata service (commits, journal, sharing) and a block service (upload and download of missing blocks, behind a CDN for downloads); a notification service holds long-polls and wakes devices when a namespace they follow changes.
>
> **Picture:** a reception desk for the card catalogue, a loading dock for pages, and a bell-ringer who rings every twin cabinet's bell when its catalogue changes.

```text
  desktop / phone client (watches local files, hashes 4 MB blocks, keeps a local database and cursor)
      │ 1. check & upload missing blocks              │ 3. commit blocklist (base_rev)       │ 5. long-poll
      ▼                                               ▼                                      ▼
  Block service ─► blob store (erasure-coded,     Metadata service ─► sharded SQL          Notification service
  (verify hashes)   multi-region)  ◄── CDN for       (namespaces: files, versions,          (holds connections;
      ▲             downloads                         journal, shares)                       subscribed namespaces)
      │                                               │ 4. journal append ──► change bus (Kafka) ──┘
      └──── 6. other devices: GET /changes since cursor ─► download missing blocks ◄──────────────┘
  Background: garbage collection of unreferenced blocks, version expiry, thumbnails, virus scan, search indexing
```

The upload path writes blocks **before** the commit, so a committed blocklist never points at missing data. The metadata commit is the moment a change becomes real; everything after it (notifications, other devices' downloads) is asynchronous and can be retried.

## 8. Deep dive: blocks, hashes and deduplication
> **In one line:** split each file into fixed-size blocks, name each block by its SHA-256 hash, and describe a file version as its list of hashes; then an edit uploads only the blocks whose hashes are new, and identical blocks anywhere (another version, another user) are stored once.
>
> **Picture:** a book stored as numbered pages in a warehouse; a new edition with one page changed needs only that one new page, and two people owning the same book share the same pages.

Real systems use 4 MB blocks; to see the idea, this program uses 8-character blocks and shows the first 6 hex digits of each SHA-256:

```java
import java.security.MessageDigest;                                             // SHA-256
import java.util.*;                                                             // lists, sets

public class Chunker {                                                          // fixed-size blocks and dedupe
    static String sha(String s) throws Exception {                              // short SHA-256 of a block
        byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes("UTF-8")); // full hash
        return String.format("%02x%02x%02x", d[0], d[1], d[2]);                 // first 3 bytes as hex
    }                                                                           // end sha

    public static void main(String[] args) throws Exception {                   // three uploads
        int B = 8;                                                              // block size (4 MB in real life)
        String[] name = {"asha/report.txt v1", "asha/report.txt v2", "ben/copy.txt"}; // what is uploaded, in order
        String[] text = {"Sales rose in March and April; costs fell in May.",   // version 1
                         "Sales rose in March and April; costs rose in May.",   // one word changed
                         "Sales rose in March and April; costs fell in May."};  // Ben has the same file as v1
        Set<String> store = new HashSet<>(); int logical = 0, uploaded = 0;     // blocks the server has; byte counters
        for (int f = 0; f < text.length; f++) {                                 // each upload
            List<String> list = new ArrayList<>(); int sent = 0, newBlocks = 0; // blocklist and upload counters
            for (int i = 0; i < text[f].length(); i += B) {                     // each block
                String block = text[f].substring(i, Math.min(i + B, text[f].length())); // last block may be shorter
                String h = sha(block); list.add(h);                             // name it by its hash
                if (store.add(h)) { sent += block.length(); newBlocks++; }      // server lacked it: upload
            }                                                                   // end blocks
            logical += text[f].length(); uploaded += sent;                      // totals
            System.out.printf("%-19s %d blocks %s -> upload %d new (%d of %d bytes)%n", name[f], list.size(), list, newBlocks, sent, text[f].length()); // one file
        }                                                                       // end uploads
        System.out.printf("users hold %d bytes; stored once: %d bytes (%.0f%% saved)%n", logical, uploaded, 100.0 * (logical - uploaded) / logical); // dedupe
    }                                                                           // end main
}                                                                               // end class
```

```text
asha/report.txt v1  7 blocks [c0fa6e, 8e0464, cd66d5, c76ea0, 5c6c5f, 869dc9, cdb4ee] -> upload 7 new (49 of 49 bytes)
asha/report.txt v2  7 blocks [c0fa6e, 8e0464, cd66d5, c76ea0, 191e38, 1dee02, cdb4ee] -> upload 2 new (16 of 49 bytes)
ben/copy.txt        7 blocks [c0fa6e, 8e0464, cd66d5, c76ea0, 5c6c5f, 869dc9, cdb4ee] -> upload 0 new (0 of 49 bytes)
users hold 147 bytes; stored once: 65 bytes (56% saved)
```

**Dry run (version 2 against version 1):**

| Block | v1 text | v2 text | Same hash? | Upload? |
|---|---|---|---|---|
| 1–4 | `Sales ro`, `se in Ma`, `rch and `, `April; c` | same | yes | no |
| 5 | `osts fel` | `osts ros` | **no** | **yes (8 bytes)** |
| 6 | `l in May` | `e in May` | **no** | **yes (8 bytes)** |
| 7 | `.` | `.` | yes | no |

The changed word straddles the boundary between blocks 5 and 6, so two blocks are new: an edit costs one block per block it touches. With 4 MB blocks, a small edit usually touches one block (4 MB uploaded instead of the whole file).

Notes:
- **The server re-hashes every uploaded block** and rejects a mismatch, so a buggy or malicious client can't store wrong bytes under someone else's hash.
- **Cross-user deduplication leaks information**: if uploading a block is instant, a user learns that someone already has that file. Services limit dedupe to one user's or one team's data, or always make the client upload, to avoid this.
- **Deleting is reference counting:** a block can be removed only when no version of any file references it; this is done by a background garbage collector that marks blocks still referenced and sweeps the rest after a grace period (uploads in progress may reference blocks not yet committed).
- **Blocks also travel in parallel:** a client uploads several blocks at once, and a download can fetch blocks from a CDN, or even from another device on the same network (Dropbox's LAN sync).

## 9. Deep dive: content-defined chunking
> **In one line:** with fixed-size blocks, inserting one byte at the start shifts every block boundary, so every block looks new; cutting blocks where the content itself has a certain pattern (a rolling hash hitting a target) keeps the boundaries attached to the content, so only the blocks near the edit change.
>
> **Picture:** cutting a scroll every 30 cm means one added word moves every cut; cutting after every full stop means one added word changes only one piece.

The same text, before and after inserting one word at the front. Fixed blocks of 16 characters vs content-defined cuts (cut after a character when the sum of the last 4 characters' codes is divisible by 8, with blocks of 6 to 24 characters):

```java
import java.util.*;                                                             // lists, sets

public class ContentChunks {                                                    // fixed vs content-defined cuts
    static List<String> fixed(String s, int size) {                             // cut every `size` characters
        List<String> out = new ArrayList<>();                                   // the blocks
        for (int i = 0; i < s.length(); i += size) out.add(s.substring(i, Math.min(i + size, s.length()))); // cut
        return out;                                                             // done
    }                                                                           // end fixed

    static List<String> cdc(String s, int w, int div, int min, int max) {       // cut where the content says
        List<String> out = new ArrayList<>(); int start = 0;                    // blocks and current start
        for (int i = 0; i < s.length(); i++) {                                  // each character
            int len = i - start + 1, sum = 0;                                   // block length so far; rolling sum
            for (int j = Math.max(start, i - w + 1); j <= i; j++) sum += s.charAt(j); // last w characters of this block
            if ((len >= min && sum % div == 0) || len == max) { out.add(s.substring(start, i + 1)); start = i + 1; } // cut here
        }                                                                       // end characters
        if (start < s.length()) out.add(s.substring(start));                    // the tail
        return out;                                                             // done
    }                                                                           // end cdc

    static void compare(String label, List<String> a, List<String> b) {         // how many blocks are new after the edit
        Set<String> old = new HashSet<>(a); int fresh = 0;                      // blocks already stored
        for (String x : b) if (!old.contains(x)) fresh++;                       // count new ones
        System.out.printf("%-15s before %2d blocks, after %2d blocks, new after edit: %2d%n", label, a.size(), b.size(), fresh); // result
    }                                                                           // end compare

    public static void main(String[] args) {                                    // one small insertion
        String v1 = "Minutes of the weekly meeting. Budget approved for the new office. Hiring two engineers in January. Next meeting on Friday at ten."; // original
        String v2 = "Draft. " + v1;                                             // seven characters inserted at the front
        compare("fixed 16", fixed(v1, 16), fixed(v2, 16));                      // every boundary shifts
        compare("content-defined", cdc(v1, 4, 8, 6, 24), cdc(v2, 4, 8, 6, 24)); // boundaries follow the content
    }                                                                           // end main
}                                                                               // end class
```

```text
fixed 16        before  9 blocks, after  9 blocks, new after edit:  9
content-defined before 11 blocks, after 12 blocks, new after edit:  1
```

- **Fixed blocks** are simple and fast and work well for files edited in place (databases, VM images, many binary formats), which is why Dropbox uses 4 MB fixed blocks for its block store.
- **Content-defined chunking** (rsync's rolling checksum, and the Rabin fingerprints used by backup tools) wins when bytes are inserted or deleted (text, archives); the cost is variable block sizes and more CPU.
- **Delta sync** goes further: within a changed 4 MB block, rsync-style comparison sends only the changed bytes.

## 10. Deep dive: resumable uploads
> **In one line:** upload a big file as numbered blocks in an upload session; after a dropped connection the client asks which blocks arrived and sends only the rest, losing at most the block that was in flight.
>
> **Picture:** moving house box by box with a checklist; if the van breaks down, the new van takes only the unchecked boxes.

A 1,000 MiB video in 4 MiB blocks (250 blocks) over a 20 Mbit/s uplink; the connection drops three times, each time in the middle of a block (after blocks 60, 140 and 210 have arrived):

```java
public class ResumeUpload {                                                     // restart vs resume
    public static void main(String[] args) {                                    // three drops
        int blocks = 250; double mib = 4, mbps = 20;                            // file in blocks, block size, uplink
        int[] dropAfter = {60, 140, 210};                                       // blocks received before each drop
        double restart = 0, resume = 0;                                         // MiB sent by each strategy
        for (int d : dropAfter) { restart += (d + 0.5) * mib; resume += 0.5 * mib; } // restart re-sends everything; resume loses half a block
        restart += blocks * mib; resume += blocks * mib;                        // the final, successful pass (resume: total of all blocks)
        double secPerMiB = 8 * 1.048576 / mbps;                                 // seconds per MiB at 20 Mbit/s
        System.out.printf("restart from zero: %,.0f MiB sent, %,.0f s (%.1f min)%n", restart, restart * secPerMiB, restart * secPerMiB / 60); // naive
        System.out.printf("resume by block:   %,.0f MiB sent, %,.0f s (%.1f min)%n", resume, resume * secPerMiB, resume * secPerMiB / 60); // with a session
        System.out.printf("one more drop at 99%%: restart re-sends %,.0f MiB; resume re-sends %.0f MiB%n", 247.5 * mib, 0.5 * mib); // the painful case
    }                                                                           // end main
}                                                                               // end class
```

```text
restart from zero: 2,646 MiB sent, 1,110 s (18.5 min)
resume by block:   1,006 MiB sent, 422 s (7.0 min)
one more drop at 99%: restart re-sends 990 MiB; resume re-sends 2 MiB
```

- **Session state** lives on the server: session id, file size, received block numbers (or byte offset), expiry (Dropbox: 48 hours). The client keeps the session id in its local database, so it can even resume after a reboot.
- **Parallel blocks** make better use of fast links; the commit names the blocks in order, so they can arrive in any order.
- **Integrity:** each block's hash is checked on arrival, and the final commit checks the whole blocklist (and the file's content hash) before the file version becomes visible.
- **Mobile:** smaller blocks on poor networks (less lost per drop), pause on metered connections, upload in the background.

## 11. Deep dive: the sync journal and cursors
> **In one line:** every committed change in a namespace gets the next sequence number in that namespace's journal; each device remembers the last number it applied (its cursor) and asks for everything after it, in pages; a cursor that's too old (the journal was trimmed) forces a full re-list.
>
> **Picture:** a numbered logbook beside each cabinet; each twin cabinet notes the last line it copied and next time reads from the line after.

```java
import java.util.*;                                                             // lists, maps

public class SyncJournal {                                                      // pull changes since a cursor
    static String[] journal = {"1 /a.txt add r1", "2 /b.txt add r1", "3 /a.txt edit r2", "4 /c.txt add r1", // seq path op rev
                               "5 /b.txt delete r2", "6 /a.txt edit r3", "7 /d.txt add r1"}; // later changes
    static int oldestKept = 3;                                                  // entries 1-2 were trimmed

    static void sync(String device, int cursor, int pageSize) {                 // one device catches up
        if (cursor < oldestKept - 1) { System.out.printf("%s cursor %d: too old (journal starts at %d) -> reset: full re-list%n", device, cursor, oldestKept); return; } // can't replay
        Map<String, String> latest = new LinkedHashMap<>();                     // the final state per path, in first-seen order
        int pages = 0, entries = 0;                                             // counters
        while (true) {                                                          // page by page
            List<String> page = new ArrayList<>();                              // this page
            for (String e : journal) {                                          // scan the journal
                int seq = Integer.parseInt(e.split(" ")[0]);                    // its number
                if (seq > cursor && page.size() < pageSize) page.add(e);        // after the cursor, up to a page
            }                                                                   // end scan
            if (page.isEmpty()) break;                                          // caught up
            pages++; entries += page.size();                                    // count
            for (String e : page) { String[] p = e.split(" "); latest.put(p[1], p[2] + " " + p[3]); cursor = Integer.parseInt(p[0]); } // apply in order
            boolean more = cursor < journal.length;                             // anything after this page?
            System.out.printf("%s page %d: %s -> cursor %d, has_more %b%n", device, pages, page, cursor, more); // one page
            if (!more) break;                                                   // done
        }                                                                       // end pages
        System.out.printf("%s applied %d change(s); final state: %s%n", device, entries, latest); // summary
    }                                                                           // end sync

    public static void main(String[] args) {                                    // three devices
        sync("laptop", 2, 3);                                                   // was offline since change 2
        sync("phone", 6, 3);                                                    // nearly up to date
        sync("old tablet", 1, 3);                                               // offline too long
    }                                                                           // end main
}                                                                               // end class
```

```text
laptop page 1: [3 /a.txt edit r2, 4 /c.txt add r1, 5 /b.txt delete r2] -> cursor 5, has_more true
laptop page 2: [6 /a.txt edit r3, 7 /d.txt add r1] -> cursor 7, has_more false
laptop applied 5 change(s); final state: {/a.txt=edit r3, /c.txt=add r1, /b.txt=delete r2, /d.txt=add r1}
phone page 1: [7 /d.txt add r1] -> cursor 7, has_more false
phone applied 1 change(s); final state: {/d.txt=add r1}
old tablet cursor 1: too old (journal starts at 3) -> reset: full re-list
```

**Dry run (the laptop, cursor 2, pages of 3):**

| Page | Entries | Laptop applies | New cursor | has_more |
|---|---|---|---|---|
| 1 | 3, 4, 5 | a.txt → r2, c.txt added, b.txt deleted | 5 | yes |
| 2 | 6, 7 | a.txt → r3, d.txt added | 7 | no |

- **Order is per namespace**, not global: one counter per namespace is easy (a column in the namespace's shard) and is all a client needs. A user with shared folders has one cursor that combines a position per namespace (an opaque string to the client).
- **Applying:** for each entry the client downloads only the blocks it lacks (it has most of a.txt r2's blocks already when r3 arrives), writes to a temporary file and renames it into place, so the user never sees half a file.
- **Final state, not history:** the server can compress a long stretch of journal into "the latest state of each changed path" (a.txt r3, b.txt deleted…), which Dropbox's `list_folder/continue` returns; the client doesn't need every intermediate version.
- **Reset:** journals are trimmed after a while; a device behind the trimmed part gets a "reset" and re-lists the whole tree, comparing with its local database.

## 12. Deep dive: conflicts
> **In one line:** every commit says which version it started from; the server accepts it only if that is still the latest version (a compare-and-set), and otherwise keeps both: the newer server version stays, and the late edit is saved as a "conflicted copy" next to it, so nobody's work is lost silently.
>
> **Picture:** two people edit photocopies of page 5; the archivist files the first returned copy as the new page 5 and staples the second one beside it, labelled with who made it.

File `plan.txt` is at revision 5. The phone, the laptop (which edited offline) and a tablet all started from revision 5:

```java
import java.util.*;                                                             // lists

public class ConflictCheck {                                                    // compare-and-set on commit
    public static void main(String[] args) {                                    // five commits in arrival order
        int rev = 5; String content = "A"; boolean exists = true;               // the server's current state
        String[] commits = {"phone|5|B", "laptop|5|C", "tablet|5|B", "laptop|6|D", "phone|6|DELETE"}; // device|base rev|new content
        for (String c : commits) {                                              // each commit
            String[] p = c.split("\\|"); int base = Integer.parseInt(p[1]);     // who, based on what, what
            String result;                                                      // the server's answer
            if (base == rev) {                                                  // started from the latest version
                if (p[2].equals("DELETE")) { exists = false; rev++; result = "deleted (rev " + rev + ")"; } // a delete is a version too
                else { rev++; content = p[2]; result = "accepted as rev " + rev; } // normal edit
            } else if (p[2].equals(content)) result = "already the latest content: nothing to do"; // same change made twice
            else if (p[2].equals("DELETE")) result = "rejected: file changed since rev " + base + "; it stays (rev " + rev + ")"; // don't delete newer work
            else result = "conflict: base " + base + " but latest is " + rev + " -> saved as \"plan (" + p[0] + "'s conflicted copy).txt\""; // keep both
            System.out.printf("%-6s base %d, content %-6s -> %s%n", p[0], base, p[2], result); // one commit
        }                                                                       // end commits
        System.out.printf("final: plan.txt rev %d, content %s, exists %b%n", rev, content, exists); // the end state
    }                                                                           // end main
}                                                                               // end class
```

```text
phone  base 5, content B      -> accepted as rev 6
laptop base 5, content C      -> conflict: base 5 but latest is 6 -> saved as "plan (laptop's conflicted copy).txt"
tablet base 5, content B      -> already the latest content: nothing to do
laptop base 6, content D      -> accepted as rev 7
phone  base 6, content DELETE -> rejected: file changed since rev 6; it stays (rev 7)
final: plan.txt rev 7, content D, exists true
```

**Dry run:**

| Commit | Base | Latest before | Decision | Latest after |
|---|---|---|---|---|
| phone B | 5 | 5 | accept | 6 (B) |
| laptop C | 5 | 6 | conflict: conflicted copy | 6 |
| tablet B | 5 | 6 | same content as latest: no-op | 6 |
| laptop D | 6 | 6 | accept (the laptop had synced rev 6 first) | 7 (D) |
| phone delete | 6 | 7 | reject the delete; file stays | 7 |

- **Why not "last writer wins"?** It silently throws away the laptop's offline work; for files people care about, a visible conflicted copy is better.
- **Clocks don't decide:** the base revision does; device clocks are wrong too often.
- **Folders:** moving a folder while another device adds a file inside it, or two devices renaming the same folder, are handled with the same compare-and-set on the folder's entry; the journal's per-namespace order makes the outcome identical on every device.
- **Real-time co-editing** (Google Docs) is a different design: operations merged character by character (operational transforms or CRDTs), not whole-file versions.

## 13. Deep dive: sharing and permissions
> **In one line:** permissions are granted on folders and files and inherited by everything inside; a check walks from the item up to the root and takes the strongest grant it finds (or a valid share link); moving an item changes what it inherits.
>
> **Picture:** a key to the building opens every room; a key to one room opens only that room; moving a cupboard to another room changes which keys open it.

Asha owns `/team`. Ben may edit `/team`; Chen may view `/team/finance`; Dev may view only `/team/finance/q3.xlsx`; a view link exists for `/team/roadmap.doc`:

```java
import java.util.*;                                                             // maps

public class PermissionCheck {                                                  // inherited grants
    static Map<String, String> grants = new HashMap<>();                        // "user|path" -> role
    static Map<String, String> links = Map.of("tok-77", "/team/roadmap.doc");   // share link -> item (view only)

    static String check(String user, String path, String want) {                // may user do `want` on path?
        int need = want.equals("edit") ? 2 : 1, best = 0; String from = "-";    // 1 = view, 2 = edit
        for (String p = path; p != null; p = p.lastIndexOf('/') > 0 ? p.substring(0, p.lastIndexOf('/')) : null) { // the item, then each parent
            String g = grants.get(user + "|" + p);                              // a grant at this level?
            int r = g == null ? 0 : g.equals("owner") || g.equals("editor") ? 2 : 1; // its strength
            if (r > best) { best = r; from = g + " on " + p; }                  // strongest so far
        }                                                                       // end walk
        if (best == 0 && path.equals(links.get(user))) { best = 1; from = "share link"; } // a link holder (user = token)
        return String.format("%-6s %-4s %-24s -> %s (%s)", user, want, path, best >= need ? "ALLOW" : "DENY", from); // the answer
    }                                                                           // end check

    public static void main(String[] args) {                                    // seven checks and a move
        grants.put("asha|/team", "owner"); grants.put("ben|/team", "editor");   // the folder owner and an editor
        grants.put("chen|/team/finance", "viewer"); grants.put("dev|/team/finance/q3.xlsx", "viewer"); // narrower grants
        System.out.println(check("ben", "/team/finance/q3.xlsx", "edit"));      // inherited from /team
        System.out.println(check("chen", "/team/finance/q3.xlsx", "view"));     // inherited from /team/finance
        System.out.println(check("chen", "/team/finance/q3.xlsx", "edit"));     // viewer can't edit
        System.out.println(check("chen", "/team/roadmap.doc", "view"));         // outside chen's folder
        System.out.println(check("dev", "/team/finance", "view"));              // only the one file
        System.out.println(check("tok-77", "/team/roadmap.doc", "view"));       // anyone with the link
        System.out.println(check("tok-77", "/team/roadmap.doc", "edit"));       // links here are view-only
        System.out.println(check("ben", "/asha/private/q3.xlsx", "view"));      // after Asha moves q3.xlsx out of /team
    }                                                                           // end main
}                                                                               // end class
```

```text
ben    edit /team/finance/q3.xlsx    -> ALLOW (editor on /team)
chen   view /team/finance/q3.xlsx    -> ALLOW (viewer on /team/finance)
chen   edit /team/finance/q3.xlsx    -> DENY (viewer on /team/finance)
chen   view /team/roadmap.doc        -> DENY (-)
dev    view /team/finance            -> DENY (-)
tok-77 view /team/roadmap.doc        -> ALLOW (share link)
tok-77 edit /team/roadmap.doc        -> DENY (share link)
ben    view /asha/private/q3.xlsx    -> DENY (-)
```

- **Shared folders are namespaces:** sharing `/team` makes it a namespace mounted into each member's tree (at a path they choose); the check for most operations is then "is this user a member of the namespace, with which role?", which is one lookup instead of a tree walk.
- **Cache the answer** per (user, namespace) and invalidate on any grant change; removing someone's access must take effect quickly (also revoke their sync cursor for that namespace).
- **Links:** an unguessable token (128 random bits), optional password and expiry, view or edit, revocable; downloads through links are rate-limited to stop the service being used as free hosting.
- **Moves across namespaces** are really copy-then-delete at the metadata level (the blocks don't move), and they change who can see the file.

## 14. Deep dive: storing exabytes cheaply and safely
> **In one line:** three full copies survive two lost disks at 3 × the space; erasure coding (Reed–Solomon k data + m parity pieces) survives m lost pieces at (k + m) ÷ k the space, at the price of reading k pieces to rebuild one; put recent, hot data on faster storage and move cold data to denser, cheaper tiers.
>
> **Picture:** instead of photocopying every page three times, write each chapter in 6 parts plus 3 clever summary parts; any 6 of the 9 rebuild the chapter.

4 EB of deduplicated data at an assumed $5 per TB-month of raw disk (including servers, power and space; real costs vary widely):

```java
public class StorageCost {                                                      // copies vs erasure coding
    public static void main(String[] args) {                                    // three schemes
        String[] name = {"3 copies", "RS(6,3)", "RS(10,4)"};                    // scheme names
        int[] k = {1, 6, 10}, m = {2, 3, 4};                                    // data pieces and extra pieces
        double dataTB = 4e6, price = 5;                                         // 4 EB in TB; dollars per TB-month
        for (int i = 0; i < name.length; i++) {                                 // each scheme
            double overhead = (k[i] + m[i]) / (double) k[i];                    // raw bytes per user byte
            System.out.printf("%-9s overhead %.2fx, survives %d lost pieces, rebuild reads %2d pieces, disk %.1f EB, $%,.0f per month%n", name[i], overhead, m[i], k[i], dataTB * overhead / 1e6, dataTB * overhead * price); // one row
        }                                                                       // end schemes
        double saved = dataTB * (3 - 1.5) * price * 12;                         // yearly saving of RS(6,3) vs 3 copies
        System.out.printf("RS(6,3) instead of 3 copies saves $%,.0f a year%n", saved); // the decision
    }                                                                           // end main
}                                                                               // end class
```

```text
3 copies  overhead 3.00x, survives 2 lost pieces, rebuild reads  1 pieces, disk 12.0 EB, $60,000,000 per month
RS(6,3)   overhead 1.50x, survives 3 lost pieces, rebuild reads  6 pieces, disk 6.0 EB, $30,000,000 per month
RS(10,4)  overhead 1.40x, survives 4 lost pieces, rebuild reads 10 pieces, disk 5.6 EB, $28,000,000 per month
RS(6,3) instead of 3 copies saves $360,000,000 a year
```

- **Place pieces in different failure domains:** the 9 pieces of RS(6,3) go to different disks, servers and racks (and copies or pieces across regions for disaster recovery), so one rack fire loses at most a piece or two.
- **Hot data stays replicated:** new uploads are written as replicas first (fast writes and reads) and erasure-coded later in the background, when they've cooled down. Large file services run their own erasure-coded block stores (Dropbox's is called Magic Pocket).
- **Repair continuously:** with millions of disks, several fail every day; background repair rebuilds missing pieces fast, because the risk is losing m + 1 pieces of the same stripe before repair finishes.
- **Verify continuously:** scrubbers re-read data and compare checksums to catch silent corruption (bit rot) before a second failure makes it unrecoverable.

## 15. Deep dive: notifications, versions, trash, regions and failures
> **In one line:** devices hold a long-poll (or a push channel on phones) per user and wake up to pull changes when a subscribed namespace's journal advances; versions and trash are just old revisions kept for a while; metadata is the part that needs careful multi-region design, while blocks are easy to replicate because they never change.
>
> **Picture:** a bell in every twin cabinet, a back room with old editions, and two warehouses in different towns.

- **Notification service:** a desktop client keeps a long-poll open (Dropbox: `list_folder/longpoll`, 30 to 480 seconds, then call again); when a commit appends to a namespace's journal, the change bus tells the notification servers, which answer the waiting long-polls of every device subscribed to that namespace with "something changed"; the device then calls `/changes` with its cursor. The notification carries no data, so losing one is harmless: the next poll or the periodic re-check catches up. Phones use push notifications or sync when opened (battery).
- **Shared folders with many members** fan out like Day 13's feed: one commit wakes every member's devices; a folder shared with 50,000 people (a company-wide folder) needs batched, rate-limited fan-out.
- **Versions and trash:** every commit is a new revision; deleting marks the file deleted in the latest revision; restore = commit an old blocklist as a new revision. Old revisions expire after the plan's retention (for example 30 or 180 days), and only then can their blocks be garbage-collected.
- **Quotas:** count the logical size per user (what they think they store), not the deduplicated size, so quotas are predictable.
- **Multiple regions:** blocks are immutable and named by hash, so replicating them is easy and safe (copying twice is harmless). Metadata shards have one primary region each (usually near the namespace's owner) with synchronous or quick asynchronous replicas elsewhere; if a region fails, its shards fail over, and the journal sequence must stay unique (the new primary continues from the last replicated number).
- **Failure order:** if blocks are slow, uploads queue on clients (they retry); if the metadata service is down, nothing can commit, but clients keep working offline and sync later; if notifications are down, devices fall back to periodic polling.
- **Abuse and safety:** virus scanning and known-illegal-content matching by block or file hash, rate limits on link downloads, ransomware detection (a sudden mass rewrite of a user's files) with one-click restore of a whole folder to a point in time.

## 16. Common mistakes
> **In one line:** the usual slips are uploading whole files for small edits, restarting failed uploads, letting the last writer win, storing every copy of the same data, and three-way replication of cold exabytes.
>
> **Picture:** a removal company that re-moves the whole house to deliver one new chair.

1. **Whole-file uploads** for every change instead of blocks (a one-word edit re-sends the file).
2. **No resumable sessions**, so a drop at 99% re-sends everything (990 MiB vs 2 MiB in section 10).
3. **Committing metadata before the blocks are stored**, so a version can point at missing data.
4. **Last writer wins**, silently discarding offline edits; use a base revision and conflicted copies.
5. **Trusting the client's hash** without re-hashing on the server.
6. **Deduplicating across users without thinking about leaks** (an instant upload reveals that someone has the file).
7. **Deleting blocks without reference tracking**, or garbage-collecting blocks of uploads still in progress.
8. **One global sequence number** for all changes instead of one per namespace.
9. **Polling every few seconds** from 50 million devices instead of long-polls that wake on change.
10. **Checking permissions only at share time**; moves and revocations must take effect on every later read and sync.
11. **Three copies of everything forever** instead of erasure coding cold data (12 EB vs 6 EB of disk in section 14).
12. **Using device clocks** to order edits or resolve conflicts.

## 17. Every-corner checklist
> **In one line:** questions to answer before you call file storage and sync designed.
>
> **Picture:** the warehouse manager's checklist.

- [ ] Requirements: file sizes, devices, offline edits, sharing roles and links, versions and retention, sync latency, durability target?
- [ ] Estimates: logical and stored bytes, dedupe, disk with replication vs erasure coding, upload bandwidth, file changes per second, block index and metadata size, open connections?
- [ ] API: check blocks, upload block, commit with base revision, download, changes since cursor, long-poll, share, move, restore?
- [ ] Data model: blocks by hash, block index, files, versions with blocklists, per-namespace journal, shares, one shard per namespace?
- [ ] Chunking: block size, hashing, server re-hash, fixed vs content-defined, delta sync?
- [ ] Uploads: sessions, resume, parallel blocks, integrity checks, mobile behaviour?
- [ ] Sync: per-namespace journal, cursors, paging, final-state compression, reset for old cursors, temp file then rename?
- [ ] Conflicts: compare-and-set on base revision, conflicted copies, same-content no-ops, deletes vs edits, folder moves?
- [ ] Sharing: inherited grants, shared folders as namespaces, links with tokens and expiry, cached checks, revocation, moves?
- [ ] Storage: erasure coding, failure domains, hot vs cold tiers, repair, scrubbing, garbage collection?
- [ ] Notifications: long-polls, fan-out for big shared folders, phones?
- [ ] Failures and regions: block replication, metadata failover with unique sequence numbers, offline clients, abuse and ransomware restore?

## 18. Interview questions with answers
> **In one line:** short, spoken-style answers to the questions asked most.
>
> **Picture:** flashcards you can say out loud in 30 seconds each.

**Q1. How does an upload work?**
The client splits the file into 4 MB blocks and hashes each with SHA-256, asks the server which hashes it lacks, uploads only those (the server re-hashes them), then commits the new version as the ordered blocklist with the revision it started from. The commit is what makes the change visible.

**Q2. Why split files into blocks?**
Small edits upload only the changed blocks, uploads can resume and run in parallel, identical blocks are stored once, and downloads fetch only the blocks a device lacks.

**Q3. Fixed-size or content-defined chunks?**
Fixed blocks are simple and fine for in-place edits, which is what Dropbox uses (4 MB). Content-defined chunking keeps boundaries attached to the content, so inserting bytes changes only nearby chunks (1 new chunk instead of 9 in the note's example); it costs CPU and gives variable sizes.

**Q4. How do other devices learn about a change?**
Every commit appends to the namespace's journal; the notification service wakes long-polls of subscribed devices; each device asks for changes since its cursor, in pages, and downloads the blocks it lacks.

**Q5. How are conflicts handled?**
Each commit carries its base revision; the server accepts it only if that's still the latest (compare-and-set). Otherwise it keeps the server version and saves the late edit as a conflicted copy. Identical content is a no-op, and a delete based on an old version is rejected.

**Q6. How do you store metadata?**
Sharded SQL by namespace: files, folders, versions with blocklists, and the journal live on one shard, so a commit is a single local transaction and the journal has one clear order.

**Q7. How does sharing work?**
A shared folder becomes its own namespace mounted into each member's tree, with a role per member; permissions are inherited down the tree; links are unguessable revocable tokens. Checks are cached per user and namespace and invalidated on changes.

**Q8. How do you make storage cheap but durable?**
Deduplicate by block hash, erasure-code cold data (RS(6,3) is 1.5× space and survives 3 lost pieces, vs 3× for three copies), spread pieces across failure domains, repair and scrub continuously, keep hot data replicated.

**Q9. How do you delete data safely?**
Deletes create a new revision (trash); old revisions expire after the retention period; a garbage collector deletes blocks no longer referenced by any revision, after a grace period that protects in-progress uploads.

**Q10. How do you upload a 50 GB file over a bad connection?**
An upload session: blocks numbered and verified individually, sent in parallel, resumable after drops (the client asks which blocks arrived), committed at the end; the session survives for a limited time (Dropbox: 48 hours, up to 350 GB).

**Q11. What happens when a device was offline for months?**
If its cursor is older than the trimmed journal, it gets a reset and re-lists the whole tree, comparing with its local database; local offline edits are committed with their base revisions, so conflicts become conflicted copies.

**Q12. How do you go multi-region?**
Blocks are immutable and replicate easily; metadata shards have a primary region with replicas; failover continues the journal's sequence; clients keep working offline during outages and sync afterwards.

## 19. Scenario-based questions
> **In one line:** real situations and the fix to reach for.
>
> **Picture:** the warehouse's incident log.

1. **Users on hotel Wi-Fi can never finish uploading big videos.** No resumable sessions; add sessions with per-block resume and smaller blocks on poor networks.
2. **Editing one slide re-uploads a 300 MB presentation.** Whole-file uploads, or a format that rewrites the whole file; block-level sync, and content-defined chunking or delta sync for formats that shift bytes.
3. **A user's offline edits vanished after reconnecting.** Last writer wins; switch to base revisions and conflicted copies.
4. **A file shows up but won't open on other devices.** Metadata committed before blocks were stored, or a block lost; commit only after all blocks are verified; repair from parity.
5. **The storage bill grows faster than users.** No deduplication or erasure coding, or old versions never expire; dedupe, erasure-code cold data, enforce retention, garbage-collect.
6. **Sync takes minutes to notice changes.** Clients poll on a long interval; long-poll with wake-on-commit.
7. **A company folder shared with 40,000 people overloads the notification servers on every edit.** Fan-out per commit; batch and rate-limit, coalesce several commits into one wake-up per device.
8. **Someone removed from a shared folder can still sync it.** Cached permissions or cursor not revoked; invalidate on change and check on every changes call.
9. **Ransomware encrypts a user's files and they sync everywhere.** Detect mass rewrites, pause sync, and offer a point-in-time restore of the folder from old revisions.
10. **Shared links are used to host pirated movies.** Rate-limit link downloads, cap bandwidth per link, hash-match known content, revoke abusive links.
11. **A disk-heavy rack fails.** Pieces were spread across racks, so stripes lose at most a piece; background repair rebuilds them; check repair speed against the next failure's odds.
12. **A device was offline for a year.** Its cursor is too old; reset and full re-list, with offline edits committed against their base revisions.
13. **Uploads are instant for one file but slow for another of the same size.** Dedupe: the first already existed on the server; expected behaviour (but watch for cross-user leakage).
14. **The metadata shard for a huge team is hot.** One namespace per shard can outgrow a machine; split very large namespaces into sub-namespaces per top-level folder, or give them a dedicated shard.

## 20. Practice tasks
> **In one line:** change the programs and predict the output before running.
>
> **Picture:** the warehouse training drills.

1. In `Estimate`, make deduplication save 30%. How much disk do you need with RS(6,3)?
2. In `Chunker`, use blocks of 4 characters. How many bytes does version 2 upload?
3. In `ContentChunks`, insert "Draft. " in the middle of the text instead. How many blocks are new in each scheme?
4. In `ResumeUpload`, use 16 MiB blocks (63 of them, the last one partial is fine to ignore). What does resume save now?
5. In `SyncJournal`, set the page size to 2. How many pages does the laptop need?
6. In `ConflictCheck`, let the tablet commit content E from base 5. What happens?
7. In `PermissionCheck`, also give Chen editor on `/team/finance/q3.xlsx`. Which answers change?
8. In `StorageCost`, add RS(12,4). What's its overhead and monthly cost?
9. Practice set: `day-15-practice-problems.md`.

## 21. Quick revision
> **In one line:** the whole day on one screen.
>
> **Picture:** the warehouse manager's pocket card.

- Requirements: upload, download, sync across devices, share, versions, offline edits, big files; sync in seconds; never lose data; low cost.
- Estimates: 5 EB logical, 4 EB after dedupe; 12 EB disk with 3 copies vs 6 EB with erasure coding; 400 TB/day uploaded (37 Gbit/s average); 5,787 changes/s; 1 trillion blocks (64 TB index); 750 TB metadata.
- Blocks: 4 MB, SHA-256 names, blocklists; upload only missing blocks; the server re-hashes; dedupe with care about leaks.
- Content-defined chunking: boundaries follow content; an insertion changes 1 chunk instead of all.
- Uploads: sessions (Dropbox: 150 MB per request, 350 GB per file, 48 hours; S3: up to 10,000 parts of 5 MiB to 5 GiB), resume by block, blocks before commit.
- Sync: per-namespace journal with sequence numbers, cursors, paging, final-state compression, reset for old cursors, long-poll to wake devices.
- Conflicts: base revision compare-and-set; conflicted copies; same-content no-op; stale delete rejected.
- Sharing: inherited grants, shared folders as namespaces, link tokens, cached checks, quick revocation.
- Storage: RS(6,3) at 1.5× vs 3 copies at 3× ($360 million a year saved in the example), failure domains, repair, scrubbing, garbage collection.
- Regions and failures: blocks replicate easily, metadata fails over with unique sequence numbers, clients work offline.

---

**Next:** [Day 16: design a ride-sharing service](day-16-ride-sharing.md): drivers' live locations, matching riders to nearby drivers, trip state and surge pricing, like Uber.
