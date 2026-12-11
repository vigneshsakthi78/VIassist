# Backend Day 40: Java I/O and NIO (streams vs readers, why buffering is 10x+ faster, `Files` helpers and which ones load everything into memory, replacing a file safely with a temp file + `force` + `ATOMIC_MOVE`, truncate vs append, unflushed data, reading a file in the wrong charset, `ByteBuffer` position/limit/flip, `FileChannel` positional reads, `transferTo`, memory-mapped files, direct buffers, leaked file handles, try-with-resources and suppressed exceptions)

**Goal:**
- Read and write files and streams in a backend service without the classic bugs: slow byte-at-a-time I/O, `OutOfMemoryError` on a big upload, half-written config files after a crash, "Too many open files", lost exceptions, `?` and `�` in imported text.
- Know what the `ByteBuffer` methods actually do, because Netty, NIO channels, Kafka clients and many serializers use them.
- Ready for: "Why wrap a stream in a `BufferedInputStream`?", "What is the difference between `Files.lines` and `Files.readAllLines`?", "How do you write a file so readers never see half of it?", "What does `flip()` do?", "What is a memory-mapped file?", "What does try-with-resources do with an exception thrown by `close()`?".

**How this was verified, honestly:**
- All four programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, no libraries. They write only inside a temp folder (`/tmp/b40c`) and delete what they create.
- `SafeWrite`, `Channels` and `Leaks` printed the same output on 3 repeated runs (same md5). `Leaks` counts open files through Linux's `/proc/self/fd`, so it runs on Linux only; the "Max open files" line and the native byte order are specific to this machine.
- `Buffering` measures time, so **its numbers change on every run** and depend on the machine, the disk and the operating system's file cache. The ranges over 9 runs, including the run pasted below, are given in §3; read the ratios, not the milliseconds.
- A "power cut" is **simulated** by throwing an exception halfway through a write. A real power cut can also lose data that sat in the operating system's cache, which an exception cannot show; how disks and file systems behave then is **as I know it**, not tested here. Spring, servlet and Netty notes are **as I know them, not run**.
- Builds on backend [Day 26](day-26-performance-pools-virtual-threads.md) (performance), [Day 33](day-33-jvm-memory-garbage-collection.md) (heap and off-heap memory), [Day 35](day-35-serialization-formats-compression.md) (bytes on the wire) and [Day 39](day-39-text-encodings-unicode-utf8.md) (charsets).

---

## 1. Simple explanation
> **In one line:** a program talks to files and sockets in bytes; doing it in big chunks is fast, doing it one byte at a time is slow, and every file you open must be closed and every write can be interrupted halfway.
>
> **Picture:** filling a water tank from a well. Carrying one cup per trip (unbuffered) takes all day; carrying a full bucket (a buffer) takes a few trips. And if you stop halfway, the tank is half full, so you fill a second tank and swap them when it's full (the atomic replace).

- **Streams carry bytes, readers and writers carry chars.** `InputStream`/`OutputStream` move bytes; `Reader`/`Writer` turn them into text **with a charset**. `InputStreamReader` is the bridge.
- **Buffering** groups many small reads or writes into one call to the operating system. Each such call (a "system call") has a fixed cost, so one call per byte is very slow.
- **`java.nio.file.Files`** has one-line helpers (`readString`, `readAllLines`, `lines`, `write`, `copy`, `move`). Some load the whole file into memory; some stream it and must be closed.
- **NIO channels and buffers** (`FileChannel`, `ByteBuffer`) let you read at any position, copy file to file, and map a file into memory.
- **Open files are limited;** a leaked stream stays open until the garbage collector maybe cleans it, so always use try-with-resources.

## 2. Key definitions
> **In one line:** the vocabulary of I/O.
>
> **Picture:** the labels on the pipes in a building's basement.

| Term | Meaning |
|---|---|
| Stream (`InputStream`/`OutputStream`) | reads or writes bytes, one or many at a time; not to be confused with `java.util.stream.Stream` |
| Reader / Writer | reads or writes chars; needs a charset to turn bytes into chars |
| Decorator | a stream wrapping another to add a feature: `new BufferedReader(new InputStreamReader(in, UTF_8))` |
| Buffer (`BufferedInputStream` etc.) | an in-memory array (8 KB by default, as I know it) that collects small reads/writes into big ones |
| System call | a request from the program to the operating system, such as "write these bytes to file 7"; each one has a fixed overhead |
| Flush | push what's in the buffer down to the next layer (the OS); does **not** mean it's on the disk |
| `force` / fsync | ask the OS to put the file's bytes on the physical disk before returning |
| Page cache | memory where the OS keeps recently read or written file data; a reread is often served from here, which is why timings vary |
| File descriptor (fd) | the number the OS gives an open file or socket; each process has a limit |
| Atomic move / rename | replacing a file in one step, so readers see the old or the new file, never half of one |
| `Path`, `Files` | NIO.2 (Java 7+) file names and helpers, replacing most uses of `java.io.File` |
| `ByteBuffer` | a fixed-size byte container with a **position** (next index), a **limit** (end of valid data) and a **capacity** (size) |
| `flip()` | switch a buffer from "being written" to "being read": limit = position, position = 0 |
| `FileChannel` | a connection to a file that can read and write at any position, copy (`transferTo`) and map |
| Memory-mapped file | a file shown as memory (`MappedByteBuffer`); the OS loads pages as you touch them |
| Direct buffer | a `ByteBuffer` whose memory is outside the Java heap (`allocateDirect`) |
| Try-with-resources | `try (Res r = ...) { }`: closes `r` at the end, in reverse order, even on exceptions |
| Suppressed exception | an exception from `close()` attached to the main exception instead of replacing it |

## 3. Buffering: why one byte at a time is slow
> **In one line:** every unbuffered `read()` or `write(int)` is a trip to the operating system; a buffer turns thousands of trips into one.
>
> **Picture:** posting a letter one word per envelope vs one envelope for the whole letter.

```java
import java.io.*; import java.nio.charset.StandardCharsets; import java.nio.file.*; import java.util.*; import java.util.stream.*;

// Why buffering matters: the same bytes written and read in different ways. TIMES CHANGE EVERY RUN and depend on the machine and disk cache;
// read the ratios, not the numbers.
public class Buffering {
    static final Path DIR = Paths.get(System.getProperty("b40.dir", "/tmp/b40c"));
    static long ms(long t0) { return (System.nanoTime() - t0) / 1_000_000; }
    public static void main(String[] a) throws Exception {
        Files.createDirectories(DIR); Path f = DIR.resolve("bytes.bin"); int small = 2_000_000, big = 50_000_000;
        long t = System.nanoTime();
        try (OutputStream o = new FileOutputStream(f.toFile())) { for (int i = 0; i < small; i++) o.write(i); }                      // one system call per byte
        long unbuf = ms(t);
        t = System.nanoTime();
        try (OutputStream o = new BufferedOutputStream(new FileOutputStream(f.toFile()))) { for (int i = 0; i < small; i++) o.write(i); }   // 8 KB buffer
        long buf = ms(t);
        System.out.printf("write %,d bytes one at a time: unbuffered %,d ms, BufferedOutputStream %,d ms (about %,dx faster)%n", small, unbuf, buf, unbuf / Math.max(1, buf));
        byte[] chunk = new byte[64 * 1024]; t = System.nanoTime();
        try (OutputStream o = Files.newOutputStream(f)) { for (int done = 0; done < big; done += chunk.length) o.write(chunk, 0, Math.min(chunk.length, big - done)); }
        System.out.printf("write %,d bytes in 64 KB chunks: %,d ms%n", big, ms(t));
        t = System.nanoTime(); long sum = 0;
        try (InputStream in = new FileInputStream(f.toFile())) { int b; int n = 0; while ((b = in.read()) != -1 && n++ < small) sum += b; }
        long rUnbuf = ms(t); t = System.nanoTime();
        try (InputStream in = new BufferedInputStream(new FileInputStream(f.toFile()))) { int b; int n = 0; while ((b = in.read()) != -1 && n++ < small) sum += b; }
        System.out.printf("read %,d bytes one at a time: unbuffered %,d ms, BufferedInputStream %,d ms%n", small, rUnbuf, ms(t));

        Path lines = DIR.resolve("lines.txt");
        try (BufferedWriter w = Files.newBufferedWriter(lines, StandardCharsets.UTF_8)) { for (int i = 0; i < 1_000_000; i++) { w.write("line " + i + ",user" + (i % 977) + ",42.50"); w.newLine(); } }
        System.out.printf("%nwrote 1,000,000 lines, %,d bytes%n", Files.size(lines));
        Runtime rt = Runtime.getRuntime();
        for (int round = 0; round < 2; round++) {
            System.gc(); long before = rt.totalMemory() - rt.freeMemory(); t = System.nanoTime();
            long n1; try (BufferedReader r = Files.newBufferedReader(lines)) { n1 = 0; String l; while ((l = r.readLine()) != null) if (l.endsWith("user7,42.50")) n1++; }
            long a1 = ms(t); t = System.nanoTime();
            long n2; try (Stream<String> s = Files.lines(lines)) { n2 = s.filter(l -> l.endsWith("user7,42.50")).count(); }
            long a2 = ms(t); System.gc(); before = rt.totalMemory() - rt.freeMemory(); t = System.nanoTime();
            List<String> all = Files.readAllLines(lines); long n3 = all.stream().filter(l -> l.endsWith("user7,42.50")).count();
            long a3 = ms(t), m3 = (rt.totalMemory() - rt.freeMemory() - before) >> 20;
            System.out.printf("round %d: readLine loop %,d ms (%d matches) | Files.lines %,d ms (%d) | readAllLines %,d ms (%d, ~%d MB extra heap while the list is alive: %,d lines)%n", round + 1, a1, n1, a2, n2, a3, n3, m3, all.size());
        }
        Files.delete(f); Files.delete(lines);
    }
}
```

Real output (JDK 21):

```text
write 2,000,000 bytes one at a time: unbuffered 628 ms, BufferedOutputStream 43 ms (about 14x faster)
write 50,000,000 bytes in 64 KB chunks: 96 ms
read 2,000,000 bytes one at a time: unbuffered 433 ms, BufferedInputStream 36 ms

wrote 1,000,000 lines, 25,776,250 bytes
round 1: readLine loop 90 ms (1024 matches) | Files.lines 65 ms (1024) | readAllLines 190 ms (1024, ~82 MB extra heap while the list is alive: 1,000,000 lines)
round 2: readLine loop 74 ms (1024 matches) | Files.lines 44 ms (1024) | readAllLines 124 ms (1024, ~87 MB extra heap while the list is alive: 1,000,000 lines)
```

**Ranges over 9 runs, including the pasted one (times vary by machine and run; yours will differ):**

| Measurement | Range |
|---|---|
| write 2,000,000 bytes one at a time, unbuffered | 573–665 ms |
| the same through `BufferedOutputStream` | 39–44 ms (about 13–17 x faster) |
| write 50,000,000 bytes in 64 KB chunks | 57–136 ms |
| read 2,000,000 bytes one at a time: unbuffered vs buffered | 400–465 ms vs 35–39 ms |
| 1,000,000 lines (25,776,250 bytes): `readLine` loop | 48–93 ms |
| `Files.lines` | 34–84 ms |
| `Files.readAllLines` | 124–225 ms, holding about 79–88 MB of heap while the list is alive |

- **Unbuffered byte-at-a-time I/O was more than 10x slower in every run.** `FileOutputStream.write(int)` makes one system call per byte. The buffered version made roughly one per 8 KB. Writing 25 times more data in 64 KB chunks still took far less time than the unbuffered 2 MB.
- **The rule:** wrap raw file and socket streams in a buffered stream, or read and write arrays (`read(byte[])`, `write(byte[], off, len)`), or use `Files` helpers and `transferTo`, which already work in chunks.
- **`readAllLines` used more time and held about 80–90 MB of heap** for a 25 MB file: each line is a `String` object with its own header and array, plus the list. A 2 GB file read this way can throw `OutOfMemoryError`. `readLine` and `Files.lines` keep only one line at a time.
- **Round 2 was usually faster than round 1** for the line readers: the JIT compiler had warmed up and the file was in the OS page cache. This is why one timing proves little ([Day 26](day-26-performance-pools-virtual-threads.md)).
- All three line readers found the same 1,024 matches; they differ in memory, not in results.

## 4. Writing files safely: atomic replace, truncate vs append, flush, charsets
> **In one line:** writing straight into the real file can leave half a file; write a temp file, force it to disk, then rename it over the old one.
>
> **Picture:** repainting a shop sign. Painting over the old sign leaves a half-painted mess if it rains; painting a new board in the back and swapping it in one move never shows a half sign.

```java
import java.io.*; import java.nio.ByteBuffer; import java.nio.channels.FileChannel; import java.nio.charset.StandardCharsets; import java.nio.file.*;
import static java.nio.file.StandardOpenOption.*;

// Replacing a file safely. A "crash" halfway through a write is simulated by throwing; what is left on disk afterwards?
public class SafeWrite {
    static final Path DIR = Paths.get(System.getProperty("b40.dir", "/tmp/b40c")).resolve("safe");
    static void writeConfig(Path p, String text, boolean crash) throws IOException {      // the naive way: open the real file and write into it
        try (Writer w = Files.newBufferedWriter(p, StandardCharsets.UTF_8, CREATE, TRUNCATE_EXISTING, WRITE)) {
            w.write(text, 0, text.length() / 2); w.flush();
            if (crash) throw new IOException("power cut (simulated) after half the file");
            w.write(text, text.length() / 2, text.length() - text.length() / 2);
        }
    }
    static void writeAtomically(Path p, String text, boolean crash) throws IOException {  // write a temp file next to it, force it to disk, then rename over
        Path tmp = Files.createTempFile(p.getParent(), p.getFileName() + ".", ".tmp");
        try (FileChannel ch = FileChannel.open(tmp, WRITE, TRUNCATE_EXISTING)) {
            byte[] b = text.getBytes(StandardCharsets.UTF_8);
            ch.write(ByteBuffer.wrap(b, 0, b.length / 2));
            if (crash) throw new IOException("power cut (simulated) after half the temp file");
            ch.write(ByteBuffer.wrap(b, b.length / 2, b.length - b.length / 2));
            ch.force(true);                                                       // the bytes reach the disk before the rename makes them visible
        } catch (IOException e) { Files.deleteIfExists(tmp); throw e; }
        Files.move(tmp, p, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }
    public static void main(String[] a) throws Exception {
        Files.createDirectories(DIR);
        String v1 = "{\"version\": 1, \"timeoutMs\": 2000, \"retries\": 3}", v2 = "{\"version\": 2, \"timeoutMs\": 5000, \"retries\": 5}";
        Path naive = DIR.resolve("naive.json"), safe = DIR.resolve("safe.json");
        Files.writeString(naive, v1); Files.writeString(safe, v1);
        try { writeConfig(naive, v2, true); } catch (IOException e) { System.out.println("naive write failed: " + e.getMessage()); }
        System.out.println("  naive.json now: " + Files.readString(naive) + "   <- neither version 1 nor 2: half a JSON document");
        try { writeAtomically(safe, v2, true); } catch (IOException e) { System.out.println("atomic write failed: " + e.getMessage()); }
        System.out.println("  safe.json now:  " + Files.readString(safe) + "   <- still the whole old version");
        writeAtomically(safe, v2, false);
        System.out.println("atomic write succeeded: safe.json = " + Files.readString(safe));
        try (var ls = Files.list(DIR)) { System.out.println("files left in the folder (no stray temp file): " + ls.map(p -> p.getFileName().toString()).sorted().toList()); }

        Path log = DIR.resolve("app.log");
        try (BufferedWriter w = Files.newBufferedWriter(log)) { w.write("line one\n"); }
        try (BufferedWriter w = Files.newBufferedWriter(log)) { w.write("line two\n"); }
        System.out.println("\nnewBufferedWriter twice with default options: " + Files.readAllLines(log) + " (the default truncates)");
        try (BufferedWriter w = Files.newBufferedWriter(log, CREATE, APPEND)) { w.write("line three\n"); }
        System.out.println("with CREATE, APPEND: " + Files.readAllLines(log));
        BufferedWriter leaky = Files.newBufferedWriter(DIR.resolve("unflushed.txt")); leaky.write("written but never flushed or closed");
        System.out.println("size of a file written without flush/close: " + Files.size(DIR.resolve("unflushed.txt")) + " bytes (the text is still in the 8 KB buffer)");
        leaky.close();
        System.out.println("after close(): " + Files.size(DIR.resolve("unflushed.txt")) + " bytes");
        try { Files.createFile(log); } catch (FileAlreadyExistsException e) { System.out.println("Files.createFile on an existing file: FileAlreadyExistsException (use CREATE_NEW semantics for lock or marker files)"); }
        Path bad = DIR.resolve("latin1.txt"); Files.write(bad, new byte[]{'c', 'a', 'f', (byte) 0xE9, '\n'});     // "café" saved as Latin-1: E9 is not valid UTF-8
        try { Files.readAllLines(bad); } catch (java.nio.charset.MalformedInputException e) { System.out.println("\nFiles.readAllLines on a Latin-1 file: MalformedInputException (input length = " + e.getInputLength() + ")"); }
        try { Files.readString(bad); } catch (java.nio.charset.CharacterCodingException e) { System.out.println("Files.readString on it: " + e.getClass().getSimpleName()); }
        System.out.println("new String(Files.readAllBytes(..), UTF_8): " + new String(Files.readAllBytes(bad), java.nio.charset.StandardCharsets.UTF_8).strip().codePoints().mapToObj(c -> String.format("U+%04X", c)).toList() + "  (silently U+FFFD)");
        try (BufferedReader r = new BufferedReader(new InputStreamReader(Files.newInputStream(bad), java.nio.charset.StandardCharsets.ISO_8859_1))) { System.out.println("read with the right charset (ISO-8859-1): " + r.readLine().codePoints().mapToObj(c -> String.format("U+%04X", c)).toList()); }
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(DIR)) { for (Path p : ds) Files.delete(p); } Files.delete(DIR);
    }
}
```

Real output (JDK 21):

```text
naive write failed: power cut (simulated) after half the file
  naive.json now: {"version": 2, "timeout   <- neither version 1 nor 2: half a JSON document
atomic write failed: power cut (simulated) after half the temp file
  safe.json now:  {"version": 1, "timeoutMs": 2000, "retries": 3}   <- still the whole old version
atomic write succeeded: safe.json = {"version": 2, "timeoutMs": 5000, "retries": 5}
files left in the folder (no stray temp file): [naive.json, safe.json]

newBufferedWriter twice with default options: [line two] (the default truncates)
with CREATE, APPEND: [line two, line three]
size of a file written without flush/close: 0 bytes (the text is still in the 8 KB buffer)
after close(): 35 bytes
Files.createFile on an existing file: FileAlreadyExistsException (use CREATE_NEW semantics for lock or marker files)

Files.readAllLines on a Latin-1 file: MalformedInputException (input length = 1)
Files.readString on it: MalformedInputException
new String(Files.readAllBytes(..), UTF_8): [U+0063, U+0061, U+0066, U+FFFD]  (silently U+FFFD)
read with the right charset (ISO-8859-1): [U+0063, U+0061, U+0066, U+00E9]
```

- **The naive write left `{"version": 2, "timeout`,** neither the old nor the new config. A service starting now cannot parse it. Note that try-with-resources still closed the writer and flushed the half that had been written.
- **The atomic version wrote to a temp file in the same folder,** called `force(true)`, then `Files.move(tmp, target, ATOMIC_MOVE, REPLACE_EXISTING)`. When it "crashed", the temp file was deleted and `safe.json` still held the whole version 1; the next try replaced it completely, and no temp file was left behind.
- **Why the same folder:** as I know it, a rename is atomic only within one file system; across file systems `ATOMIC_MOVE` throws `AtomicMoveNotSupportedException`. Whether an existing target is replaced with `ATOMIC_MOVE` is implementation-specific per the Javadoc, as I know it; on Linux it replaced it here.
- **Why `force`:** without it, as I know it, a real power cut after the rename could leave the new name pointing at a file whose bytes never reached the disk. Fully durable code also syncs the folder after the rename; Java has no portable call for that (not run here).
- **`newBufferedWriter` truncates by default** (`CREATE, TRUNCATE_EXISTING, WRITE`): the second write replaced "line one". Pass `CREATE, APPEND` to add to the end.
- **An unflushed writer holds the data in memory:** the file was 0 bytes until `close()`. If the JVM is killed before closing, those bytes are gone. Flush is not `force`: after flush the data is in the OS, not necessarily on the disk.
- **`createFile` fails if the file exists,** which makes it a simple "only one process wins" marker file (the `CREATE_NEW` option does the same for streams).
- **Charsets:** `Files.readAllLines` and `Files.readString` default to UTF-8 and **threw `MalformedInputException`** on a Latin-1 byte, while `new String(bytes, UTF_8)` silently made U+FFFD ([Day 39](day-39-text-encodings-unicode-utf8.md)). Reading with the right charset gave `é` (U+00E9). The exception is better than silent damage; catch it and report the file.

## 5. NIO buffers and channels: flip, positional reads, mapping, transferTo
> **In one line:** a `ByteBuffer` is an array with three pointers, and most bugs come from forgetting to `flip()` between writing and reading.
>
> **Picture:** a notebook with a bookmark (position) and a line marking where the writing stops (limit). After writing, you move the bookmark back to the first page and draw the stop line where you finished: that's `flip()`.

```java
import java.nio.*; import java.nio.channels.*; import java.nio.charset.StandardCharsets; import java.nio.file.*;
import static java.nio.file.StandardOpenOption.*;

// ByteBuffer's position/limit dance, FileChannel reads at a position, transferTo, and a memory-mapped file. No timings: same output every run.
public class Channels {
    static final Path DIR = Paths.get(System.getProperty("b40.dir", "/tmp/b40c")).resolve("ch");
    static String st(ByteBuffer b) { return "pos=" + b.position() + " lim=" + b.limit() + " cap=" + b.capacity() + " remaining=" + b.remaining(); }
    public static void main(String[] a) throws Exception {
        Files.createDirectories(DIR);
        ByteBuffer b = ByteBuffer.allocate(16); System.out.println("new buffer:          " + st(b));
        b.put("hello".getBytes(StandardCharsets.US_ASCII)); System.out.println("after put(\"hello\"): " + st(b));
        System.out.println("reading without flip() gets " + b.remaining() + " bytes, all zeros: " + java.util.Arrays.toString(java.util.Arrays.copyOfRange(b.array(), b.position(), b.position() + 3)) + "...");
        b.flip(); System.out.println("after flip():        " + st(b) + "  -> ready to read 5 bytes");
        byte[] two = new byte[2]; b.get(two); System.out.println("after get(2 bytes):  " + st(b) + " read \"" + new String(two, StandardCharsets.US_ASCII) + "\"");
        b.compact(); System.out.println("after compact():     " + st(b) + "  -> the unread \"llo\" moved to the front, ready to write more");
        b.clear(); System.out.println("after clear():       " + st(b) + "  -> nothing is erased, the marks are just reset");
        ByteBuffer order = ByteBuffer.allocate(4); order.putInt(1); System.out.println("putInt(1) big-endian (default): " + java.util.HexFormat.ofDelimiter(" ").formatHex(order.array()));
        order.clear(); order.order(ByteOrder.LITTLE_ENDIAN).putInt(1); System.out.println("putInt(1) little-endian:        " + java.util.HexFormat.ofDelimiter(" ").formatHex(order.array()) + "   (native order here: " + ByteOrder.nativeOrder() + ")");

        Path f = DIR.resolve("records.bin"); int rec = 16, n = 10_000;                           // fixed-size records: id (long) + amount (long)
        try (FileChannel ch = FileChannel.open(f, CREATE, WRITE, TRUNCATE_EXISTING)) {
            ByteBuffer w = ByteBuffer.allocate(rec * 1000);
            for (int i = 0; i < n; i++) { w.putLong(i).putLong(i * 3L); if (!w.hasRemaining()) { w.flip(); while (w.hasRemaining()) ch.write(w); w.clear(); } }
            w.flip(); while (w.hasRemaining()) ch.write(w);
        }
        System.out.println("\nwrote " + n + " records of " + rec + " bytes: file size " + Files.size(f));
        try (FileChannel ch = FileChannel.open(f, READ)) {
            ByteBuffer r = ByteBuffer.allocate(rec); ch.read(r, 7_777L * rec); r.flip();
            System.out.println("positional read of record 7,777 without reading the rest: id=" + r.getLong() + " amount=" + r.getLong() + "; channel position still " + ch.position());
            ByteBuffer tail = ByteBuffer.allocate(64); int got = ch.read(tail, Files.size(f) - 20); int eof = ch.read(ByteBuffer.allocate(8), Files.size(f));
            System.out.println("a read near the end returns only what's there: " + got + " bytes; a read at the end returns " + eof + " (end of file)");
        }
        long sum = 0;
        try (FileChannel ch = FileChannel.open(f, READ)) {
            MappedByteBuffer m = ch.map(FileChannel.MapMode.READ_ONLY, 0, ch.size());
            for (int i = 0; i < n; i++) sum += m.getLong(i * rec + 8);
        }
        System.out.println("sum of amounts through a memory-mapped buffer: " + sum + " (expected " + 3L * n * (n - 1) / 2 + ")");
        Path copy = DIR.resolve("copy.bin"); long moved;
        try (FileChannel src = FileChannel.open(f, READ); FileChannel dst = FileChannel.open(copy, CREATE, WRITE, TRUNCATE_EXISTING)) {
            moved = 0; while (moved < src.size()) moved += src.transferTo(moved, src.size() - moved, dst);   // may move less than asked: loop
        }
        System.out.println("transferTo copied " + moved + " bytes; files equal: " + (Files.mismatch(f, copy) == -1));
        Files.writeString(copy, "x", APPEND);
        System.out.println("after appending one byte, Files.mismatch says the first difference is at byte " + Files.mismatch(f, copy));
        ByteBuffer direct = ByteBuffer.allocateDirect(1024), heap = ByteBuffer.allocate(1024);
        System.out.println("allocateDirect: isDirect=" + direct.isDirect() + ", hasArray=" + direct.hasArray() + "; allocate: isDirect=" + heap.isDirect() + ", hasArray=" + heap.hasArray());
        Files.delete(f); Files.delete(copy); Files.delete(DIR);
    }
}
```

Real output (JDK 21):

```text
new buffer:          pos=0 lim=16 cap=16 remaining=16
after put("hello"): pos=5 lim=16 cap=16 remaining=11
reading without flip() gets 11 bytes, all zeros: [0, 0, 0]...
after flip():        pos=0 lim=5 cap=16 remaining=5  -> ready to read 5 bytes
after get(2 bytes):  pos=2 lim=5 cap=16 remaining=3 read "he"
after compact():     pos=3 lim=16 cap=16 remaining=13  -> the unread "llo" moved to the front, ready to write more
after clear():       pos=0 lim=16 cap=16 remaining=16  -> nothing is erased, the marks are just reset
putInt(1) big-endian (default): 00 00 00 01
putInt(1) little-endian:        01 00 00 00   (native order here: LITTLE_ENDIAN)

wrote 10000 records of 16 bytes: file size 160000
positional read of record 7,777 without reading the rest: id=7777 amount=23331; channel position still 0
a read near the end returns only what's there: 20 bytes; a read at the end returns -1 (end of file)
sum of amounts through a memory-mapped buffer: 149985000 (expected 149985000)
transferTo copied 160000 bytes; files equal: true
after appending one byte, Files.mismatch says the first difference is at byte 160000
allocateDirect: isDirect=true, hasArray=false; allocate: isDirect=false, hasArray=true
```

- **After `put("hello")` the position is 5;** reading now starts at index 5 and finds 11 bytes of zeros. `flip()` set limit 5 and position 0, so exactly "hello" can be read. Forgetting `flip()` before `channel.write(buf)` writes garbage or nothing.
- **`compact()` keeps unread bytes** ("llo" moved to the front) and gets ready for more writing: the right call in a read-process-read loop. **`clear()` erases nothing;** it just resets position and limit.
- **Byte order:** `ByteBuffer` is big-endian by default (`00 00 00 01`), whatever the CPU. This machine's CPU is little-endian. Files and network protocols must say which order they use.
- **`ch.read(buf, position)` reads record 7,777 directly** (id 7777, amount 23,331) without reading the 7,776 records before it, and doesn't move the channel's own position. This is how fixed-size record files and database pages are read.
- **A read can return fewer bytes than asked** (20 near the end) and returns −1 at the end. **Always loop** on `read`, `write` and `transferTo`; the program's `transferTo` loop does exactly that.
- **The memory-mapped sum matched the formula** (149,985,000). Mapping lets the OS load pages on demand. As I know it, a mapping is released only when the buffer is garbage-collected, and on Windows a mapped file can't be deleted until then.
- **`transferTo` copied 160,000 bytes;** as I know it, on Linux it can use the kernel's `sendfile`, so the bytes don't pass through the Java heap ("zero-copy"). `Files.mismatch` returned −1 for equal files and 160,000 after one byte was appended.
- **Direct buffers have no backing array** (`hasArray=false`): their memory is outside the heap, which the OS can use for I/O without an extra copy. As I know it, they are limited by `-XX:MaxDirectMemorySize` and are slower to allocate, so pools reuse them (Netty does).

**Dry run of the buffer above (capacity 16), matching the real output:**

| Step | position | limit | What can be read or written next |
|---|---|---|---|
| `allocate(16)` | 0 | 16 | write 16 bytes |
| `put("hello")` | 5 | 16 | write 11 more; a read now would see indexes 5–15 (zeros) |
| `flip()` | 0 | 5 | read "hello" |
| `get(2 bytes)` → "he" | 2 | 5 | read "llo" |
| `compact()` | 3 | 16 | "llo" is now at 0–2; write 13 more after it |
| `clear()` | 0 | 16 | write 16; old bytes are still in the array until overwritten |

## 6. Leaks, limits and try-with-resources
> **In one line:** every open file holds an operating-system slot until closed; try-with-resources closes it even on errors and keeps the first exception.
>
> **Picture:** library books: borrow 200 and never return them, and the library stops lending to you.

```java
import java.io.*; import java.nio.file.*; import java.util.*; import java.util.stream.*;

// Open files are a limited resource. Counts open file descriptors through Linux's /proc/self/fd before and after leaking and closing,
// and shows how try-with-resources closes things and keeps the first exception.
public class Leaks {
    static final Path DIR = Paths.get(System.getProperty("b40.dir", "/tmp/b40c")).resolve("leaks");
    static long fds() throws IOException { try (Stream<Path> s = Files.list(Paths.get("/proc/self/fd"))) { return s.count(); } }
    static class Res implements AutoCloseable {
        final String name; final boolean failClose; static final List<String> log = new ArrayList<>();
        Res(String n, boolean f) { name = n; failClose = f; log.add("open " + n); }
        public void close() throws IOException { log.add("close " + name); if (failClose) throw new IOException("close of " + name + " failed"); }
    }
    public static void main(String[] a) throws Exception {
        Files.createDirectories(DIR); Path f = DIR.resolve("data.txt"); Files.write(f, List.of("a", "b", "c"));
        long base = fds(); List<Stream<String>> leaked = new ArrayList<>();
        for (int i = 0; i < 200; i++) { Stream<String> s = Files.lines(f); s.count(); leaked.add(s); }        // count() finished, but nobody called close()
        System.out.println("after 200 Files.lines(...).count() without close: +" + (fds() - base) + " open files");
        for (Stream<String> s : leaked) s.close();
        System.out.println("after closing them:                               +" + (fds() - base) + " open files");
        for (int i = 0; i < 200; i++) try (Stream<String> s = Files.lines(f)) { s.count(); }
        System.out.println("200 times with try-with-resources:                +" + (fds() - base) + " open files");
        List<String> all = Files.readAllLines(f);
        System.out.println("Files.readAllLines opens and closes for you:      +" + (fds() - base) + " open files (" + all.size() + " lines)");
        String limit; try (Stream<String> s = Files.lines(Paths.get("/proc/self/limits"))) { limit = s.filter(l -> l.startsWith("Max open files")).findFirst().orElse("?").replaceAll("\\s+", " "); }
        System.out.println("this process's limit (machine-specific): " + limit);

        System.out.println();
        try (Res x = new Res("db", false); Res y = new Res("file", true)) { Res.log.add("work"); throw new IllegalStateException("work failed"); }
        catch (Exception e) {
            System.out.println("order: " + Res.log);
            System.out.println("caught: " + e.getMessage() + "; suppressed: " + Arrays.stream(e.getSuppressed()).map(Throwable::getMessage).toList());
        }
        Res.log.clear();
        try { Res x = new Res("old-style", true); try { throw new IllegalStateException("work failed"); } finally { x.close(); } }
        catch (Exception e) { System.out.println("try/finally without try-with-resources: caught \"" + e.getMessage() + "\" (the original \"work failed\" is LOST)"); }
        try (BufferedReader r = new BufferedReader(new FileReader(f.toFile()))) { System.out.println("closing the outer BufferedReader closes the FileReader inside too: first line " + r.readLine()); }
        Files.delete(f); Files.delete(DIR);
    }
}
```

Real output (JDK 21):

```text
after 200 Files.lines(...).count() without close: +200 open files
after closing them:                               +0 open files
200 times with try-with-resources:                +0 open files
Files.readAllLines opens and closes for you:      +0 open files (3 lines)
this process's limit (machine-specific): Max open files 524288 524288 files 

order: [open db, open file, work, close file, close db]
caught: work failed; suppressed: [close of file failed]
try/finally without try-with-resources: caught "close of old-style failed" (the original "work failed" is LOST)
closing the outer BufferedReader closes the FileReader inside too: first line a
```

- **`Files.lines(f).count()` finished reading but kept the file open:** 200 calls left 200 extra open descriptors. The stream must be closed, or wrapped in try-with-resources. `Files.list`, `Files.walk`, `Files.find` and `Files.newDirectoryStream` behave the same.
- **`readAllLines`, `readString`, `write` and `readAllBytes` open and close for you;** they left nothing open.
- **This process's limit was 524,288;** many servers and containers use much lower limits (1,024 is a common default, as I know it). When it's reached, every `open` and every new socket fails with "Too many open files", which looks like a network outage.
- **Try-with-resources closed in reverse order** (`file`, then `db`) and kept the real error "work failed", with the failed close attached as **suppressed**. A hand-written `try/finally` **lost the original exception**: the exception from `close()` replaced it.
- **Closing the outer decorator closes the inner stream,** so only the outermost needs to be in the try. Declare each stream separately in the try header if creating the outer one can fail.
- **Request/response bodies** (as I know it, not run): in a servlet or Spring controller, don't close the response stream you didn't open; for big downloads stream with `StreamingResponseBody` or `InputStream.transferTo(out)` instead of building a `byte[]`.

## 7. Spring, servlets and production (as I know them, not run)
> **In one line:** the same rules applied to uploads, downloads and logs in a web service.
>
> **Picture:** a loading dock: trucks (requests) bring boxes (bytes); you move them with a trolley (stream), not by carrying the whole truck at once.

- **Uploads:** `MultipartFile.getBytes()` loads the whole file into memory; `getInputStream()` or `transferTo(Path)` streams it. Set `spring.servlet.multipart.max-file-size` and `max-request-size` (not run).
- **Downloads:** return a `Resource` or `StreamingResponseBody`; don't `Files.readAllBytes` a 1 GB file per request.
- **Temp files:** `Files.createTempFile` in a known folder; delete in `finally`; containers often have a small `/tmp`.
- **Watch for changes:** `WatchService` reports file changes in a folder; events can be lost or merged ("OVERFLOW"), so treat them as hints and rescan (as I know it).
- **Blocking:** file I/O blocks a thread. With virtual threads ([Day 26](day-26-performance-pools-virtual-threads.md)) many blocked readers are fine; in a reactive stack, file reads belong on a separate scheduler.
- **Paths from users:** `base.resolve(userInput).normalize()` must still `startsWith(base)`, or `../../etc/passwd` escapes the folder ([Day 16](day-16-security.md)).

## 8. Java built-ins used today, explained
> **In one line:** the classes and methods from today's programs.
>
> **Picture:** the toolbox, each tool with its label.

| Built-in | What it does | Watch out |
|---|---|---|
| `BufferedInputStream` / `BufferedOutputStream` | batch byte reads/writes through an 8 KB array | close or flush the output one, or data stays in memory |
| `BufferedReader.readLine()` | one line at a time without the line ending | returns `null` at the end |
| `Files.newBufferedReader/Writer(path)` | buffered text, UTF-8 by default | writer truncates unless `APPEND` |
| `Files.lines(path)` | lazy `Stream<String>` of lines | must be closed |
| `Files.readAllLines`, `readString`, `readAllBytes` | load the whole file | memory = file size several times over; throw on bad UTF-8 |
| `Files.write`, `writeString` | write all at once, closes for you | truncates by default |
| `Files.move(a, b, ATOMIC_MOVE)` | rename in one step | same file system only |
| `Files.createFile`, `CREATE_NEW` | create, fail if it exists | good for marker/lock files |
| `Files.mismatch(a, b)` | first differing byte, or −1 | Java 12+ |
| `Files.list`, `walk`, `newDirectoryStream` | folder contents | must be closed |
| `FileChannel.open(path, options)` | random-access reads/writes | loop on `read`/`write` |
| `ch.read(buf, pos)` | read at a position without moving the channel | may read less than asked |
| `ch.force(true)` | put data and metadata on disk | slow; use for important writes |
| `ch.map(READ_ONLY, 0, size)` | memory-mapped `MappedByteBuffer` | released only by GC |
| `ch.transferTo(pos, n, dst)` | copy channel to channel | may copy less than asked: loop |
| `ByteBuffer.allocate` / `allocateDirect` | heap / off-heap buffer | direct has no `array()` |
| `flip`, `compact`, `clear` | switch between writing and reading | forgetting `flip` is the classic bug |
| `order(ByteOrder.LITTLE_ENDIAN)` | change byte order | default is big-endian |
| `InputStream.transferTo(out)` | copy a stream in chunks | Java 9+ |
| `Throwable.getSuppressed()` | exceptions from `close()` | log them too |

## 9. Common mistakes
> **In one line:** the bugs that page you at night.
>
> **Picture:** the potholes on your daily road, marked.

1. Reading or writing a byte at a time on a raw `FileInputStream`/`FileOutputStream` or socket stream.
2. `Files.readAllLines`/`readAllBytes`/`getBytes()` on files or uploads of unknown size.
3. `Files.lines`, `Files.list`, `Files.walk` without try-with-resources.
4. Writing straight into the live config/state file; no temp file + rename.
5. Assuming `flush()` means "on disk".
6. Forgetting `APPEND` and wiping a log or ledger file.
7. Not looping on `read`, `write`, `transferTo`.
8. Forgetting `flip()`; using `clear()` when unread bytes must be kept (`compact()`).
9. Ignoring byte order when reading a binary format.
10. `try/finally` with `close()` that throws and hides the real error.
11. Relying on the default charset; `FileReader` without a charset on old JDKs.
12. Building file paths from user input without checking they stay inside the base folder.

## 10. Every-corner checklist
> **In one line:** test these before saying "done".
>
> **Picture:** a pre-flight checklist.

- Empty file, one-line file without a final newline, a file with `\r\n`, a file bigger than the heap.
- A file in the wrong charset (Latin-1, a BOM, Day 39).
- The JVM killed in the middle of a write: is the old file still whole? Is a temp file left behind?
- Two processes writing the same file at once; append vs truncate.
- The open-files count before and after 10,000 requests (`/proc/<pid>/fd`, `lsof`).
- A read that returns fewer bytes than asked (sockets do this often).
- A disk that's full: does the write fail loudly and leave the old file?
- Paths with spaces, non-ASCII names and `..`.
- Mapped and direct buffers: memory outside the heap in container limits.

## 11. Interview questions with answers
> **In one line:** short answers for the round.
>
> **Picture:** flashcards.

1. **Streams vs readers?** Streams move bytes; readers/writers move chars and need a charset; `InputStreamReader` bridges them.
2. **Why buffer?** Each unbuffered `read()`/`write(int)` is a system call; buffering batches them. Here it was 10x+ faster for byte-at-a-time I/O.
3. **`Files.lines` vs `readAllLines`?** `lines` is lazy and holds one line at a time but must be closed; `readAllLines` loads everything (about 80–90 MB of heap for a 25 MB file here).
4. **How do you write a file so readers never see half?** Write a temp file in the same folder, `force` it, then `Files.move` with `ATOMIC_MOVE`; delete the temp on failure.
5. **Does `flush()` put data on the disk?** No, only into the OS; `FileChannel.force` / `FileDescriptor.sync` asks for the disk.
6. **What does `flip()` do?** limit = position, position = 0: switch from writing into the buffer to reading from it.
7. **`clear()` vs `compact()`?** `clear` resets marks and forgets unread data; `compact` moves unread bytes to the front and keeps them.
8. **What's a memory-mapped file?** A file shown as a `ByteBuffer`; the OS loads pages on demand; good for big read-mostly files; released only when garbage-collected.
9. **Heap vs direct buffer?** Direct memory is outside the heap and avoids an extra copy for I/O but costs more to allocate; reuse it.
10. **What happens to an exception thrown by `close()` in try-with-resources?** It's added as a suppressed exception to the main one; resources close in reverse order.
11. **What does "Too many open files" mean?** The process hit its file-descriptor limit, usually because streams, sockets or directory listings weren't closed.
12. **Why loop on `read`?** A read may return fewer bytes than asked; only −1 means the end.

## 12. Scenario-based questions
> **In one line:** real incidents and what you'd do.
>
> **Picture:** a fire drill.

1. **After a deploy the service won't start: "Unexpected end of JSON input" in its state file.** The process was killed mid-write. Switch to temp file + `force` + atomic move; on start, ignore leftover temp files.
2. **CSV export of 3 million rows makes pods restart with OOM.** It builds the whole file in a `StringBuilder`/`byte[]`. Stream rows to the response with a buffered writer.
3. **After a few hours: "Too many open files" and HTTP calls fail.** Count `/proc/<pid>/fd`; find `Files.list`/`lines` or HTTP response bodies not closed; add try-with-resources.
4. **A nightly import is very slow.** A profiler shows time in `FileInputStream.read()`: wrap in `BufferedInputStream` or read arrays.
5. **The audit log file is empty after a restart.** Someone used `Files.newBufferedWriter` without `APPEND`, so each start truncated it.
6. **A binary file from a C program gives huge wrong numbers.** It's little-endian; set `order(ByteOrder.LITTLE_ENDIAN)`.
7. **Logs show only "close failed", not the real error.** A `try/finally` closed a stream whose `close()` threw; use try-with-resources and log suppressed exceptions.

## 13. Practice tasks and quick revision
> **In one line:** do the practice set, then keep this card.
>
> **Picture:** the label on the water tank.

**Practice:** [Day 40 practice problems](day-40-practice-problems.md): 12 problems that implement I/O behaviour by hand (a `ByteBuffer` simulator, a buffered writer that counts system calls, a line splitter for `\n`/`\r\n` across chunk boundaries, fixed-size records, atomic replace, try-with-resources order, and more), each checked against an independent Python reference.

**Quick revision:**
- Bytes = streams, chars = readers with a charset. Always buffer or use arrays.
- `Files.lines`/`list`/`walk` must be closed; `readAllLines` loads everything.
- Safe replace: temp file in the same folder → `force` → `ATOMIC_MOVE`; delete temp on failure.
- `flush` ≠ disk. Writers truncate unless `APPEND`.
- `ByteBuffer`: put → `flip` → get → `compact`/`clear`. Big-endian by default.
- Loop on `read`/`write`/`transferTo`; −1 = end.
- Try-with-resources: reverse close order, suppressed exceptions; `try/finally` can lose the real error.
