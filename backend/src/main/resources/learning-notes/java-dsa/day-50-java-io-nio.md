# Day 50: Java I/O and NIO (byte vs character streams, buffering internals, the Files API, try-with-resources, reading big log files)

## 1. Simple explanation
> **In one line:** Java I/O moves data between your program and the outside world (files, sockets, the console) as a flow of bytes; character streams turn those bytes into text using a charset, buffers make the flow fast, and the newer `java.nio.file.Files` API does the common jobs in one line.
>
> **Picture:** water pipes. A **byte stream** is a raw pipe of water drops (bytes). A **reader** is a filter that turns the drops into drinkable water (characters) and must know the water's type (the charset). A **buffer** is a bucket: instead of walking to the well for every drop, you fill a bucket of 8,192 drops at a time. **NIO channels** are wide industrial pipes you can pump in big blocks, and **`Files`** is the tap on the wall: turn it and you get what you need.

```java
Path log = Path.of("/opt/wildfly/standalone/log/server.log");   // a file path (java.nio.file)
try (BufferedReader in = Files.newBufferedReader(log)) {         // bytes -> UTF-8 chars -> buffered lines; closed automatically
    long errors = in.lines().filter(l -> l.contains(" ERROR ")).count(); // one line in memory at a time
    System.out.println(errors + " ERROR lines");                 // works for a 10 GB file
}
List<String> small = Files.readAllLines(Path.of("config.txt"));  // fine for SMALL files only: everything in memory
Files.writeString(Path.of("out.txt"), "done\n");                 // create or overwrite, UTF-8
```

| Idea | What it is | Example |
|---|---|---|
| **Byte stream** | Reads/writes raw bytes (`int` 0–255, or −1 at the end) | `InputStream`, `FileOutputStream` |
| **Character stream** | Reads/writes text (`char`s), decoding bytes with a charset | `Reader`, `BufferedWriter` |
| **Charset** | The rule that maps characters to bytes | UTF-8: `é` = 2 bytes; ISO-8859-1: 1 byte |
| **Buffer** | A block of memory filled in one system call, then served from memory | `BufferedReader`'s 8,192-char array |
| **Decorator** | A stream that wraps another to add a feature | `new BufferedReader(new InputStreamReader(in, UTF_8))` |
| **`Path` / `Files`** | The modern (Java 7+) way to name files and do file operations | `Files.lines(path)` |
| **Channel + ByteBuffer** | NIO's block-oriented I/O | `FileChannel.read(buffer)` |

Where you meet it at work: reading and rotating `server.log` files, parsing CSV and fixed-width exports, writing reports, uploading and downloading files over HTTP, reading configuration, scanning gigabytes of logs during an incident, and the classic bugs: garbled characters (`Ã©`), a forgotten `flush()`, a file handle leak ("Too many open files"), or an `OutOfMemoryError` from `readAllLines` on a huge file.

## 2. Key definitions
> **In one line:** the words used when talking about Java I/O, each with a plain meaning and an example.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning | Example |
|------|---------------|---------|
| **System call** | A request from the program to the operating system (slow compared with a method call: it crosses into the kernel) | each unbuffered `read()` on a file |
| **EOF** | End of file: `read()` returns −1, `readLine()` returns null | `while ((line = in.readLine()) != null)` |
| **Flush** | Push buffered output to the destination now | `writer.flush()`; `close()` flushes too |
| **Encoding / decoding** | chars → bytes / bytes → chars, using a charset | `"é".getBytes(UTF_8)` = 2 bytes |
| **Default charset** | The charset used when you don't name one; **UTF-8 since Java 18** (before: the OS setting, often Windows-1252) | `Charset.defaultCharset()` |
| **Mojibake** | Garbled text from decoding with the wrong charset | `é` written as UTF-8, read as Latin-1 → `Ã©` |
| **`Path`** | An immutable file-system path (it doesn't have to exist) | `Path.of("logs", "app.log")` |
| **Blocking I/O** | The thread waits until data arrives | `InputStream.read()` |
| **Non-blocking I/O** | A call returns at once with whatever is available; a `Selector` watches many channels | NIO network servers (Netty, Undertow) |
| **ByteBuffer** | A fixed-size byte container with `position`, `limit`, `capacity` | `ByteBuffer.allocate(8192)` |
| **Direct buffer** | A ByteBuffer outside the heap, so the OS can use it without a copy | `ByteBuffer.allocateDirect(1 << 20)` |
| **Memory-mapped file** | A file mapped into memory, so reading it is reading an array | `FileChannel.map(READ_ONLY, 0, size)` |
| **File descriptor / handle** | The OS resource behind an open file or socket; limited per process | "Too many open files" when leaked |
| **Log rotation** | The logger closes `server.log`, renames it (`server.log.2026-12-03`) and starts a new one | WildFly's periodic rotating file handler |

## 2a. More new words, in plain language
> **In one line:** every other word this note uses, explained as if to a ten-year-old, with a tiny example.
>
> **Picture:** sticky notes on the fridge: one word and one short meaning on each.

| Word | Plain meaning | Tiny example |
|---|---|---|
| **Byte** | A number from 0 to 255; files and networks are just long rows of them | the letter `A` is byte 65 (hex 41) |
| **Hex** | Writing numbers in base 16, two digits per byte | `C3 A9` is how `é` looks in UTF-8 |
| **Code point** | The number Unicode gives to one character | `é` is U+00E9, `😀` is U+1F600 |
| **Surrogate pair** | Two `char`s that together store one character above U+FFFF | `"😀".length()` is 2 |
| **BOM (byte order mark)** | Invisible bytes at the very start of a file that say "this is UTF-8/UTF-16" | `EF BB BF` before the first letter |
| **Big-endian / little-endian** | Which byte of a number comes first: the big end or the little end | 258 as big-endian int: `00 00 01 02` |
| **Stream (I/O)** | A one-way flow of data you read or write in order, not a `java.util.stream.Stream` | `FileInputStream` |
| **Wrap / decorator chain** | Putting one stream inside another to add a feature | `new BufferedReader(new InputStreamReader(in))` |
| **Resource** | Anything that holds something from the OS and must be closed | a file, a socket, `Files.lines(...)` |
| **`AutoCloseable`** | The interface that lets try-with-resources close an object | `BufferedReader` implements it |
| **Suppressed exception** | A second exception (often from `close()`) attached to the first one instead of hiding it | `e.getSuppressed()` |
| **Strict / lenient decoding** | On a bad byte: stop with an error / put `�` and carry on | `Files.readString` vs `new String(b, UTF_8)` |
| **Replacement character (`�`)** | U+FFFD, what lenient decoders write for broken bytes | `caf�` |
| **Partial read** | A read that returns fewer bytes than you asked for | `read(buf)` returning 3 of 10 |
| **Position / limit / capacity** | A ByteBuffer's next slot / where to stop / total size | after `flip()`: position 0, limit = what was written |
| **Normalize (a path)** | Remove `.` and cancel `name/..` pairs | `/srv/uploads/../../etc` → `/etc` |
| **Path traversal** | Using `..` in a file name to escape the folder you were allowed | `../../etc/passwd` |
| **Atomic move** | A rename that happens all at once: readers see the old file or the new one, never half | `Files.move(tmp, dst, ATOMIC_MOVE)` |
| **Spliterator** | The object a stream uses to walk its source and to split it for parallel work | `Files.lines(p).spliterator()` |
| **Magic bytes** | Fixed bytes at the start of a file format that identify it | gzip starts with `1F 8B` |
| **Modified UTF-8** | Java's own variant used by `writeUTF`: NUL is 2 bytes, characters above U+FFFF are 6 bytes | `\0` → `C0 80` |

## 3. Byte streams vs character streams
> **In one line:** `InputStream`/`OutputStream` move bytes and are right for images, zips and binary protocols; `Reader`/`Writer` move characters and are right for text, but only if the charset is right.
>
> **Picture:** a letter. The envelope's weight in grams is the bytes; the words you read are the characters. Reading a French letter with an English alphabet card (the wrong charset) gives you nonsense symbols.

| | Bytes | Characters |
|---|---|---|
| Read | `InputStream` → `FileInputStream`, `ByteArrayInputStream`, `BufferedInputStream`, `GZIPInputStream`, socket streams | `Reader` → `InputStreamReader`, `FileReader`, `BufferedReader`, `StringReader` |
| Write | `OutputStream` → `FileOutputStream`, `BufferedOutputStream`, `ByteArrayOutputStream`, `PrintStream` (`System.out`) | `Writer` → `OutputStreamWriter`, `FileWriter`, `BufferedWriter`, `PrintWriter`, `StringWriter` |
| Unit | `int read()` returns 0–255 or −1 | `int read()` returns a char 0–65535 or −1 |
| The bridge | `InputStreamReader(in, charset)` turns bytes into chars; `OutputStreamWriter(out, charset)` turns chars into bytes | |

**Dry run: the character `é` (U+00E9) written in UTF-8, read with two charsets**

| Step | UTF-8 reader | ISO-8859-1 (Latin-1) reader |
|---|---|---|
| bytes on disk | `C3 A9` (2 bytes: printed as −61, −87 in Java's signed `byte`) | the same 2 bytes |
| decoding rule | `C3` starts a 2-byte sequence; with `A9` → U+00E9 | every byte is one character: `C3` → `Ã`, `A9` → `©` |
| result | `é` (1 char) | `Ã©` (2 chars: mojibake) |
| a lone byte `E9` (Latin-1 `é`) | invalid in UTF-8: `Files.readAllLines` throws `MalformedInputException`; `FileReader` silently puts `�` (U+FFFD, 65533) | `é` |

**Corners:**
- **Always name the charset** at the boundary: `Files.newBufferedReader(p, UTF_8)`, `new InputStreamReader(in, UTF_8)`, `getBytes(UTF_8)`. Code that relied on the default changed behaviour on Java 18 (JEP 400 made UTF-8 the default everywhere except the console).
- **Strict vs lenient decoding:** the `Files` methods throw `MalformedInputException` on bad bytes (verified for `readAllLines`, `readString`, and `lines`, which wraps it in `UncheckedIOException`); `InputStreamReader`/`FileReader` replace them with `�`. For logs from many sources, decode leniently or as ISO-8859-1 (which never fails, since every byte is a valid character).
- **`char` is not a character** for emoji and other symbols outside the Basic Multilingual Plane: they take two `char`s (a surrogate pair). `String.length()` counts chars, not what the user sees.
- **A BOM** (`EF BB BF` at the start of a UTF-8 file, typical of Windows tools) is read as the character `\uFEFF` and breaks "first column equals X" checks. Strip it explicitly.
- **`Scanner`** is convenient for parsing, but slow for big inputs (regex per token); use `BufferedReader` + `split`/`StringTokenizer` for large files (Day 4).

## 4. Buffering internals: why one byte at a time is slow
> **In one line:** every unbuffered `read()` on a file is a system call into the operating system, which costs far more than reading from an array; a buffered stream makes one system call for 8,192 bytes (or chars) and then serves the next 8,191 reads from memory.
>
> **Picture:** buying eggs. Unbuffered: drive to the shop for each egg. Buffered: buy a tray of 8,192 eggs once and take them from the fridge.

How `BufferedReader` works (simplified from the JDK source):
- It holds a `char[] cb` of **8,192** chars plus two indexes: `nextChar` (the next char to hand out) and `nChars` (how many valid chars are in the array).
- `read()` returns `cb[nextChar++]` while `nextChar < nChars`. When the array is used up, `fill()` asks the wrapped `Reader` for up to 8,192 more chars in **one** call. For an `InputStreamReader`, that in turn reads a block of bytes from the file and decodes them.
- `readLine()` scans the array for `\n` or `\r`, builds the line from that slice, and strips the terminator (`\n`, `\r` or `\r\n`).
- `BufferedWriter` and `BufferedOutputStream` do the reverse: they collect output in an array and write it in one call when it's full, on `flush()`, or on `close()`.

**Dry run: reading a 20-byte file through a buffer of 8 (instead of 8,192)**

| Call # | Buffer before | Action | System calls so far |
|---|---|---|---|
| 1 | empty | `fill()`: OS read of bytes 0–7, return byte 0 | 1 |
| 2–8 | bytes 0–7 | served from memory (bytes 1–7) | 1 |
| 9 | used up | `fill()`: bytes 8–15, return byte 8 | 2 |
| 10–16 | bytes 8–15 | from memory | 2 |
| 17 | used up | `fill()`: bytes 16–19 (only 4 left), return byte 16 | 3 |
| 18–20 | bytes 16–19 | from memory | 3 |
| 21 | used up | `fill()`: the OS says EOF → return −1 | 4 |

Unbuffered, the same 21 calls would be **21** system calls. With the real 8,192-byte buffer, a 100 MB file needs about 12,800 system calls instead of 100 million. Section 10 measures the difference.

**Corners:**
- **Buffer once, at the outermost level that does small reads.** `new BufferedReader(new InputStreamReader(new BufferedInputStream(in)))` mostly double-buffers; `InputStreamReader` already reads bytes in blocks.
- **Bulk reads don't need a buffer:** `in.read(byte[] buf)` with a big array, `InputStream.transferTo(out)` (Java 9) and `Files.copy` already move blocks.
- **Output must be flushed.** Data in a `BufferedWriter` that's never flushed or closed is **lost** when the program ends (no exception). `PrintWriter(out, true)` flushes on `println`, which is safe but slower.
- **`PrintWriter` and `PrintStream` swallow `IOException`s** (a full disk!). Check `checkError()`, or use `BufferedWriter`, which throws.
- **Bigger buffers help only up to a point:** 64 KB can be a little faster than 8 KB for huge sequential files; above that the gain is usually small. Measure.
- **Many `System.out.println` calls in a loop are slow** (each one locks the stream and may flush). For big outputs, build a `StringBuilder` or use a `PrintWriter` over a `BufferedWriter` and print once (Day 4).

## 5. try-with-resources and closing decorator chains
> **In one line:** every stream, reader, channel and `Files.lines` stream holds an operating-system handle that must be closed; try-with-resources closes it for you, in reverse order, even when an exception is thrown.
>
> **Picture:** borrowing library books: try-with-resources is a librarian who takes every book back when you leave the room, whether you leave calmly or run out because of a fire alarm.

```java
try (BufferedReader in = Files.newBufferedReader(src, UTF_8);    // opened first
     BufferedWriter out = Files.newBufferedWriter(dst, UTF_8)) { // opened second
    String line;                                                 // the current line
    while ((line = in.readLine()) != null) {                     // null = end of file
        if (line.contains(" ERROR ")) { out.write(line); out.newLine(); } // copy only errors
    }
}                                                                // out is closed (and flushed) first, then in
```

**Rules:**
- **Closing the outer decorator closes the inner stream** (`BufferedReader.close()` closes the `InputStreamReader`, which closes the `FileInputStream`). Close only the outermost one.
- **Declare each resource that can fail to open separately**, so the ones that did open are still closed: `try (FileInputStream fin = ...; BufferedReader r = new BufferedReader(new InputStreamReader(fin, UTF_8)))`.
- **`close()` of a buffered writer flushes first.** If the flush fails (disk full), the exception from `close()` is thrown or, if the body already threw, added as a **suppressed** exception (Day 42).
- **Don't close `System.in` / `System.out`** by wrapping them in try-with-resources: you can't reopen them later.
- **A leak looks like this:** "java.io.IOException: Too many open files" after hours of uptime, and `ls /proc/<pid>/fd | wc -l` keeps rising. Always use try-with-resources, including for `Files.lines`, `Files.list`, `Files.walk` and `DirectoryStream`.

## 6. The Files API (java.nio.file): the everyday toolbox
> **In one line:** `Path` names a file and `Files` has static methods for almost everything: read and write in one call, stream lines lazily, list and walk directories, copy, move, delete and inspect attributes, with clear exceptions such as `NoSuchFileException`.
>
> **Picture:** a Swiss army knife: one handle (`Files`), many blades, each for one job.

| Job | Method | Notes |
|---|---|---|
| read a **small** text file | `Files.readString(p)`, `Files.readAllLines(p)` | everything in memory; UTF-8 by default, strict decoding |
| read a **big** text file | `Files.newBufferedReader(p, cs)`, `Files.lines(p, cs)` | lazy, one line at a time; **close the stream** |
| read bytes | `Files.readAllBytes(p)`, `Files.newInputStream(p)` | `readAllBytes` is capped at about 2 GB (array size) |
| write text | `Files.writeString(p, s)`, `Files.write(p, lines)`, `Files.newBufferedWriter(p, cs, opts...)` | defaults: CREATE, TRUNCATE_EXISTING, WRITE |
| append | `Files.writeString(p, s, CREATE, APPEND)` | `StandardOpenOption` |
| list a directory | `Files.list(dir)` | one level; close it |
| walk a tree | `Files.walk(dir)`, `Files.find(dir, depth, matcher)` | recursive; close it; follows no symlinks by default |
| copy / move | `Files.copy(a, b, REPLACE_EXISTING)`, `Files.move(a, b, ATOMIC_MOVE)` | without REPLACE_EXISTING: `FileAlreadyExistsException` |
| delete | `Files.delete(p)` / `Files.deleteIfExists(p)` | `delete` throws `NoSuchFileException`; a non-empty directory throws `DirectoryNotEmptyException` |
| inspect | `Files.exists`, `isDirectory`, `size`, `getLastModifiedTime`, `Files.mismatch(a, b)` (Java 12) | `exists` can race with other processes: just try and catch |
| temporary files | `Files.createTempFile("app", ".tmp")`, `createTempDirectory` | delete them when done |

**Corners:**
- **`Path.of("a", "b")`** (Java 11) joins with the right separator; `p.resolve("x.log")`, `p.getParent()`, `p.getFileName()`, `p.normalize()` (removes `..`), `p.toAbsolutePath()`.
- **`java.io.File`** is the old API: its methods return `false` instead of throwing (`file.delete()` fails silently). Convert with `file.toPath()` and `path.toFile()`.
- **Writing safely:** write to `report.tmp` in the same folder, close it, then `Files.move(tmp, target, ATOMIC_MOVE)`, so readers never see a half-written file. With `ATOMIC_MOVE` the other options are ignored, and whether an existing target is replaced is up to the OS: on Linux and macOS the rename replaces it (section 15b, trace 6), on other systems it may throw an `IOException`. An atomic move between two different disks is impossible and throws `AtomicMoveNotSupportedException`.
- **Path traversal:** never resolve user input directly (`base.resolve("../../etc/passwd")`). Normalise and check `resolved.startsWith(base)`.
- **Watching a directory:** `WatchService` reports create, modify and delete events (used for hot-deploy folders like WildFly's `deployments/`).

## 7. NIO: channels and ByteBuffers
> **In one line:** NIO reads and writes blocks of bytes through channels into ByteBuffers that track a position and a limit; it adds memory-mapped files, zero-copy transfers, and non-blocking sockets for servers.
>
> **Picture:** a conveyor belt (channel) that drops items into a tray (ByteBuffer). The tray has a marker for "next free slot" (position) and a line saying "stop here" (limit). `flip()` turns the tray around so you can unload what you just loaded.

**Dry run: a ByteBuffer of capacity 8**

| Call | position | limit | capacity | Contents (`_` = unused) |
|---|---|---|---|---|
| `allocate(8)` | 0 | 8 | 8 | `________` |
| `put("abc")` (3 bytes) | 3 | 8 | 8 | `abc_____` |
| `flip()` (switch to reading) | 0 | 3 | 8 | `abc_____` |
| `get()` twice → `a`, `b` | 2 | 3 | 8 | `abc_____` |
| `compact()` (keep the unread `c`, switch back to writing) | 1 | 8 | 8 | `c_______` (the old bytes are still there but will be overwritten) |
| `clear()` | 0 | 8 | 8 | nothing erased: only position and limit reset |

| Feature | What it gives you | Example |
|---|---|---|
| `FileChannel.read/write(ByteBuffer)` | block I/O with explicit buffers | custom binary file formats |
| `FileChannel.map(...)` | a memory-mapped file: the OS pages it in on demand | scanning a 2 GB file as if it were an array |
| `transferTo` / `transferFrom` | zero-copy file → socket (the kernel moves the data) | serving static files |
| `Selector` + non-blocking `SocketChannel` | one thread watches thousands of connections | Netty, Undertow (WildFly's web server), Kafka |
| `AsynchronousFileChannel` | callbacks or Futures for file I/O | rarely needed with virtual threads |

**Corners:**
- **Forgetting `flip()`** is the classic NIO bug: you read from the current position up to capacity and get zeros or nothing.
- **A single `read` may return fewer bytes than asked** (or 0 for non-blocking channels); loop until the buffer is full or `read` returns −1. The same is true for `InputStream.read(byte[])`.
- **Direct buffers** avoid a copy between the Java heap and the OS but are costly to allocate and live outside the heap (Day 49's `direct buffer memory` OOM). Allocate once and reuse.
- **A mapped file stays mapped until the buffer is garbage collected:** on Windows you can't delete it before then. Map only what you need.
- **For ordinary business code, `Files` + buffered streams are enough.** NIO channels matter for servers, very large files and binary protocols.

## 8. Reading big log files efficiently
> **In one line:** stream the file one line (or one block) at a time with a buffered reader, never load it all, filter as early as possible, handle multi-line stack traces and rotated or gzipped files, and read only the end when you just need the latest entries.
>
> **Picture:** checking a 2 km freight train for one damaged wagon. You don't lift the whole train into a hangar (readAllLines); you walk along it once (streaming), look only at what matters (filter early), and if you only care about the last wagons, you start at the end (seek).

| Need | Best tool | Why |
|---|---|---|
| count or filter lines in a huge file | `Files.newBufferedReader` + `readLine()` loop, or `Files.lines(p).filter(...)` in try-with-resources | constant memory, one pass |
| the last N lines (`tail -n`) | `RandomAccessFile` / `FileChannel`: seek near the end, read blocks backwards | reads kilobytes, not gigabytes |
| follow a growing file (`tail -f`) | remember the byte offset; poll `size()`; read from the offset; if the size **shrank**, the file was rotated: start again at 0 | survives rotation |
| rotated `.gz` files | `new GZIPInputStream(Files.newInputStream(p))` wrapped in a reader | no need to unzip to disk |
| raw speed on a multi-GB file | a large buffer (64 KB), byte-level scanning, or a memory-mapped `FileChannel`; split by byte ranges across threads, aligning each chunk to the next `\n` | avoids decoding and object creation |
| one value per line, many lines | avoid regex and `split` in the hot loop; `indexOf`/`startsWith` are much cheaper | see the [split/contains/indexOf internals note](internals/split-contains-indexof.md) |

**WildFly `server.log` entries span several lines.** An entry starts with a timestamp; the stack-trace lines after it (starting with a tab + `at`, `Caused by:` or `...`) belong to the same entry. Group them before counting "errors", or one exception with 80 frames counts as 81 lines.

**Dry run: grouping lines into entries (an entry starts with a date like `2026-12-04`)**

| Line | Starts with a date? | Action | Current entry |
|---|---|---|---|
| `2026-12-04 10:41:07,113 INFO  [org.jboss.as] WFLYSRV0025: started` | yes | start entry 1 (INFO) | 1 line |
| `2026-12-04 10:41:09,020 ERROR [io.undertow.request] UT005023: ...` | yes | close entry 1; start entry 2 (ERROR) | 1 line |
| `java.lang.NullPointerException: null` | no | append to entry 2 | 2 lines |
| `	at com.acme.OrderService.total(OrderService.java:42)` | no | append to entry 2 | 3 lines |
| `Caused by: java.sql.SQLException: timeout` | no | append to entry 2 | 4 lines |
| `2026-12-04 10:41:10,001 WARN  [com.arjuna] ...` | yes | close entry 2 (1 ERROR entry, 4 lines); start entry 3 | 1 line |
| end of file | | close entry 3 | |

**Corners:**
- **`Files.readAllLines` on a 3 GB log** needs several times 3 GB of heap (a String per line plus the list): `OutOfMemoryError: Java heap space`. This is the most common I/O mistake in incident scripts.
- **`Files.lines` without try-with-resources** leaks a file handle each time it's called.
- **Rotation while reading:** with a reader opened on `server.log`, a rename keeps your handle on the **old** file (on Linux). Re-open by name when the size goes down or the file's identity (`Files.readAttributes(p, BasicFileAttributes.class).fileKey()`) changes.
- **Mixed or broken encodings** in logs (a stack trace from a Latin-1 system, a binary blob): use a lenient decoder (`InputStreamReader`, which replaces bad bytes) or ISO-8859-1, so one bad byte doesn't stop the whole scan with `MalformedInputException`.
- **Windows line endings** (`\r\n`): `readLine()` strips both; a byte-level scanner must handle a `\r` before `\n`.
- **Parallel streams over `Files.lines`** depend on the charset. Since JDK 9, `Files.lines` on a normal file in UTF-8, US-ASCII or ISO-8859-1 maps the file and splits it in half at a line break, so it parallelises well. With any other charset (UTF-16, Windows-1252), and always for `BufferedReader.lines()`, the source is a plain iterator of unknown size that hands out batches of 1,024 lines, which splits poorly (section 15b, trace 8). Splitting by byte ranges yourself works for any file (problem 10 in the practice set does this).

## 9. Other streams worth knowing: Data, Object, GZIP and the console
> **In one line:** a few more decorators come up in interviews: `DataInputStream`/`DataOutputStream` for binary primitives, `ObjectInputStream`/`ObjectOutputStream` for Java serialization (avoid it for untrusted data), `GZIPInputStream`/`GZIPOutputStream` for compression, and `Console`/`System.in` for user input.
>
> **Picture:** attachments for a power drill: each adds one ability to the same motor (the underlying stream).

| Stream | What it adds | Watch out for |
|---|---|---|
| `DataOutputStream.writeInt/writeLong/writeUTF` | binary primitives in big-endian order | the reader must use the exact same order and types |
| `ObjectOutputStream.writeObject` | Java serialization of whole object graphs (`implements Serializable`) | **deserializing untrusted data can run attacker code** (gadget chains); change `serialVersionUID` → `InvalidClassException`; prefer JSON or protobuf |
| `GZIPOutputStream` / `GZIPInputStream` | gzip compression on the fly | call `finish()` or `close()`, or the file is truncated |
| `ByteArrayOutputStream` | collect bytes in memory; `toByteArray()`, `toString(UTF_8)` | grows without limit |
| `PushbackReader` / `mark()` + `reset()` | look ahead and un-read | `mark` needs a read-ahead limit |
| `Console` / `System.console()` | read passwords without echo (`readPassword`) | on JDK 21, `null` when not run in a terminal (IDEs, services, piped input); from JDK 22 it may return a `Console` even then, so check `isTerminal()` there |

**Corners:**
- **`transient` fields** are skipped by serialization; static fields are never serialized.
- **Records serialize through their canonical constructor**, so validation runs on deserialization too: a reason to prefer records for serializable value types (Day 47).
- **`ObjectInputFilter`** (Java 9+) can allow-list the classes a stream may create, if you must deserialize.

## 10. How it works inside: measuring buffering, charsets, flushing and big-file techniques on the real JVM
> **In one line:** the program below writes a 40 MB WildFly-style log into a temporary folder and measures what sections 3 to 9 claim: unbuffered vs buffered reads, strict vs lenient decoding, lost output without `flush()`, ByteBuffer positions, streaming vs memory-mapped counting, reading the last lines from the end, multi-line entries, and gzip; then it deletes everything.
>
> **Picture:** a test track: instead of reading the car's brochure, you drive it with a stopwatch.

What happens underneath:
- **`FileInputStream.read()`** is a native method: each call is one `read(2)` system call into the Linux kernel.
- **`BufferedInputStream`** calls the same native method with an 8,192-byte array, then serves bytes from that array.
- **`InputStreamReader`** uses a `StreamDecoder` that reads bytes in blocks and runs the charset's decoder; its error action decides between "replace with �" and "throw".
- **`FileChannel.map`** asks the OS to map the file into the process's address space; reading the buffer triggers page faults that load 4 KB pages on demand.

```java
import java.io.*;                                                // streams, readers, RandomAccessFile
import java.nio.*;                                               // ByteBuffer, MappedByteBuffer
import java.nio.channels.*;                                      // FileChannel
import java.nio.charset.*;                                       // StandardCharsets, MalformedInputException
import java.nio.file.*;                                          // Files, Path
import java.util.*;                                              // List, Arrays
import java.util.stream.*;                                       // Stream
import java.util.zip.*;                                          // GZIPInputStream, GZIPOutputStream

public class IoInside {  // measures buffering, charsets, flushing and big-file tricks on the real JVM
    static long ms(long t0) { return (System.nanoTime() - t0) / 1_000_000; } // elapsed milliseconds

    public static void main(String[] args) throws Exception {  // the program starts here; file calls may throw IOException
        Path dir = Files.createTempDirectory("io-inside");       // a private scratch folder
        Path log = dir.resolve("server.log");                    // the big test file
        try (BufferedWriter w = Files.newBufferedWriter(log, StandardCharsets.UTF_8)) { // buffered, UTF-8
            for (int i = 0; i < 400_000; i++) {                  // 400,000 entries
                String level = i % 100 == 0 ? "ERROR" : "INFO "; // 1 % errors
                w.write("2026-12-04 10:41:" + String.format("%02d", i % 60) + ",113 " + level + " [io.undertow.request] (default task-" + (i % 64) + ") request " + i + " handled in 12 ms"); // one entry
                w.newLine();                                     // \n on Linux
                if (level.equals("ERROR")) { w.write("\tat com.acme.OrderService.total(OrderService.java:42)"); w.newLine(); } // a stack-trace line
            }
        }                                                        // close() flushes the last buffer
        System.out.println("1. wrote " + Files.size(log) / (1 << 20) + " MB, " + countLines(log) + " lines"); // file size

        long t0 = System.nanoTime(); long n = 0;                 // unbuffered: one system call per byte
        try (InputStream in = new FileInputStream(log.toFile())) { for (int i = 0; i < 2_000_000 && in.read() != -1; i++) n++; } // first 2 MB only (it's slow)
        long slow = ms(t0);                                      // time for 2 MB
        t0 = System.nanoTime(); long m = 0;                      // buffered: one system call per 8 KB
        try (InputStream in = new BufferedInputStream(new FileInputStream(log.toFile()))) { while (in.read() != -1) m++; } // the WHOLE file
        System.out.println("2. read() byte by byte: unbuffered " + n / 1_000_000 + " MB in " + slow + " ms; buffered " + m / (1 << 20) + " MB in " + ms(t0) + " ms"); // the buffer wins hugely

        t0 = System.nanoTime(); long errors = 0;                 // streaming line by line
        try (BufferedReader r = Files.newBufferedReader(log)) { String line; while ((line = r.readLine()) != null) if (line.contains(" ERROR ")) errors++; } // constant memory
        System.out.println("3. BufferedReader.readLine: " + errors + " ERROR lines in " + ms(t0) + " ms"); // one pass
        t0 = System.nanoTime();                                  // the same with Files.lines
        try (Stream<String> s = Files.lines(log)) { errors = s.filter(l -> l.contains(" ERROR ")).count(); } // lazy, must be closed
        System.out.println("   Files.lines + filter:   " + errors + " ERROR lines in " + ms(t0) + " ms"); // similar speed
        t0 = System.nanoTime(); long nl = 0;                     // memory-mapped: count '\n' bytes without decoding
        try (FileChannel ch = FileChannel.open(log, StandardOpenOption.READ)) { // a channel on the file
            MappedByteBuffer mb = ch.map(FileChannel.MapMode.READ_ONLY, 0, ch.size()); // the whole file as memory
            while (mb.hasRemaining()) if (mb.get() == '\n') nl++; // scan bytes
        }
        System.out.println("   memory-mapped newline count: " + nl + " in " + ms(t0) + " ms"); // no Strings created

        int entries = 0, errorEntries = 0; String current = null; // group multi-line entries (section 8)
        try (BufferedReader r = Files.newBufferedReader(log)) {   // stream again
            String line;                                         // current line
            while ((line = r.readLine()) != null) {              // each line
                if (line.startsWith("2026-")) { entries++; current = line; if (line.contains(" ERROR ")) errorEntries++; } // a new entry starts with a date
            }                                                    // other lines (stack frames) belong to `current`
        }
        System.out.println("4. entries " + entries + " (error entries " + errorEntries + "), lines " + nl + ": stack-trace lines are not entries"); // 400,000 vs 404,000

        try (RandomAccessFile raf = new RandomAccessFile(log.toFile(), "r")) { // tail -n 2: read only the end
            long pos = raf.length() - 1, found = 0;              // start at the last byte
            while (pos > 0) { raf.seek(--pos); if (raf.read() == '\n' && ++found == 2) break; } // walk back to the 2nd-last newline
            byte[] tail = new byte[(int) (raf.length() - pos - 1)]; raf.readFully(tail); // read from there to the end
            System.out.print("5. last 2 lines (read " + tail.length + " bytes of " + raf.length() + "):\n   " + new String(tail, StandardCharsets.UTF_8).replace("\n", "\n   ").stripTrailing() + "\n"); // the tail
        }

        Path bad = dir.resolve("latin1.log");                    // a file with one Latin-1 byte
        Files.write(bad, new byte[]{'c', 'a', 'f', (byte) 0xE9, '\n'}); // "café" in ISO-8859-1
        try { Files.readAllLines(bad); } catch (MalformedInputException e) { System.out.println("6. Files.readAllLines (strict UTF-8): " + e); } // throws
        try (BufferedReader r = new BufferedReader(new InputStreamReader(Files.newInputStream(bad), StandardCharsets.UTF_8))) { String l = r.readLine(); System.out.println("   InputStreamReader (lenient): " + l + " (last char code " + (int) l.charAt(l.length() - 1) + " = U+FFFD)"); } // replaces
        System.out.println("   decoded as ISO-8859-1: " + Files.readString(bad, StandardCharsets.ISO_8859_1).strip()); // the right charset
        System.out.println("   'é' as UTF-8 bytes read back as Latin-1: " + new String("é".getBytes(StandardCharsets.UTF_8), StandardCharsets.ISO_8859_1)); // mojibake

        Path lost = dir.resolve("lost.txt");                     // forgetting flush/close
        BufferedWriter leaky = Files.newBufferedWriter(lost);    // NOT in try-with-resources
        leaky.write("important report line");                    // sits in the 8 KB buffer
        System.out.println("7. bytes on disk before close: " + Files.size(lost)); // 0: nothing written yet
        leaky.close();                                           // flushes
        System.out.println("   bytes on disk after close: " + Files.size(lost)); // 21

        ByteBuffer bb = ByteBuffer.allocate(8);                  // the dry run of section 7
        bb.put("abc".getBytes(StandardCharsets.US_ASCII)); String s1 = state(bb); // after put
        bb.flip(); String s2 = state(bb);                        // ready to read
        bb.get(); bb.get(); String s3 = state(bb);               // read 2
        bb.compact(); String s4 = state(bb);                     // keep the unread byte
        System.out.println("8. ByteBuffer put " + s1 + ", flip " + s2 + ", get x2 " + s3 + ", compact " + s4); // position/limit pairs

        Path gz = dir.resolve("server.log.gz");                  // compress the log
        try (InputStream in = Files.newInputStream(log); OutputStream out = new GZIPOutputStream(Files.newOutputStream(gz))) { in.transferTo(out); } // close() finishes the gzip stream
        long gzErrors;                                           // count errors straight from the .gz
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new GZIPInputStream(Files.newInputStream(gz)), StandardCharsets.UTF_8))) { gzErrors = r.lines().filter(l -> l.contains(" ERROR ")).count(); } // decorators stacked
        System.out.println("9. gzip: " + Files.size(log) / 1024 + " KB -> " + Files.size(gz) / 1024 + " KB; ERROR lines read from the .gz: " + gzErrors); // logs compress well

        try (Stream<Path> files = Files.list(dir)) { for (Path p : files.toList()) Files.delete(p); } // clean up (Files.list must be closed too)
        Files.delete(dir);                                       // the folder itself
        System.out.println("10. cleaned up: " + !Files.exists(dir)); // true
    }

    static long countLines(Path p) throws IOException { try (Stream<String> s = Files.lines(p)) { return s.count(); } } // closed stream
    static String state(ByteBuffer b) { return "(pos " + b.position() + ", lim " + b.limit() + ")"; } // position and limit
}
```
Output (JDK 21, run on 4 Dec 2026):
```
1. wrote 38 MB, 404000 lines
2. read() byte by byte: unbuffered 2 MB in 401 ms; buffered 38 MB in 605 ms
3. BufferedReader.readLine: 4000 ERROR lines in 50 ms
   Files.lines + filter:   4000 ERROR lines in 45 ms
   memory-mapped newline count: 404000 in 48 ms
4. entries 400000 (error entries 4000), lines 404000: stack-trace lines are not entries
5. last 2 lines (read 204 bytes of 40842390):
   2026-12-04 10:41:38,113 INFO  [io.undertow.request] (default task-62) request 399998 handled in 12 ms
   2026-12-04 10:41:39,113 INFO  [io.undertow.request] (default task-63) request 399999 handled in 12 ms
6. Files.readAllLines (strict UTF-8): java.nio.charset.MalformedInputException: Input length = 1
   InputStreamReader (lenient): caf� (last char code 65533 = U+FFFD)
   decoded as ISO-8859-1: café
   'é' as UTF-8 bytes read back as Latin-1: Ã©
7. bytes on disk before close: 0
   bytes on disk after close: 21
8. ByteBuffer put (pos 3, lim 8), flip (pos 0, lim 3), get x2 (pos 2, lim 3), compact (pos 1, lim 8)
9. gzip: 39885 KB -> 1910 KB; ERROR lines read from the .gz: 4000
10. cleaned up: true
```

What the output shows:
- **Part 2:** unbuffered `read()` managed only 2 MB in about 400 ms (one system call per byte); buffered `read()` went through the whole 38 MB in about 600 ms, **more than 10 times faster per byte** (about 12× in this run). Buffered byte-by-byte reading is still slowish because each `read()` call takes a lock; line or block reads (part 3) are faster again.
- **Part 3:** streaming 38 MB line by line took about 50 ms with either style, in constant memory. The memory-mapped byte scan was *slower* here (each `get()` is bounds-checked and the file was already in the OS cache): mapping is not magic, so measure.
- **Part 4:** 404,000 physical lines but 400,000 log entries: counting lines would overcount every exception by its stack-trace length.
- **Part 5:** the last two lines came from reading 204 bytes of a 40 MB file.
- **Part 6:** strict `Files` decoding threw on one Latin-1 byte, the lenient reader replaced it with U+FFFD (65533), the right charset read `café`, and the classic mojibake `Ã©` appeared when UTF-8 bytes were decoded as Latin-1.
- **Part 7:** before `close()`, the "written" line was still only in the buffer: **0 bytes** on disk. A crash at that moment loses it.
- **Part 8:** the positions and limits match the dry run in section 7 exactly.
- **Part 9:** the repetitive log compressed about 20:1, and the errors were counted straight from the `.gz` by stacking decorators.

## 11. Cost summary
> **In one line:** the costs that decide whether file code takes milliseconds or minutes.
>
> **Picture:** a price list on the wall: you don't need to ask the cost of every item when the common ones are printed.

| Operation | Cost |
|---|---|
| one unbuffered `read()` / `write()` of a byte | one system call: on the order of a microsecond or more |
| buffered single-byte or single-char read | an array access plus a lock: tens of nanoseconds |
| `readLine()` | O(line length) plus one String per line |
| `Files.readAllLines` / `readString` | O(file size) time **and memory** (roughly 2 to 5× the file size in heap) |
| `Files.lines` / `BufferedReader` loop | O(file size) time, O(longest line) memory |
| reading the last N lines with seek | O(bytes in those lines) |
| `Files.copy`, `transferTo` | block copies; `FileChannel.transferTo` can be zero-copy in the kernel |
| gzip | about 20:1 on repetitive logs (measured), costs CPU on both sides |
| an open file handle | a limited OS resource (often 1,024 to 65,536 per process): leaks end in "Too many open files" |

## 12. Common mistakes
> **In one line:** the I/O mistakes that cause garbled text, lost data, leaks and out-of-memory crashes.
>
> **Picture:** the "wet floor" signs of the file room: each marks a spot where someone already slipped.

1. **`Files.readAllLines` (or `readString`) on a huge log:** OutOfMemoryError. Stream it.
2. **Unbuffered single-byte reads** (`FileInputStream.read()` in a loop): more than 10× slower in section 10.
3. **Not naming the charset:** different results on different machines and Java versions (UTF-8 default only since Java 18).
4. **Strict decoding on messy input:** one bad byte aborts the whole scan with `MalformedInputException`.
5. **Forgetting `flush()`/`close()`** on a buffered writer: the data never reaches the disk (0 bytes in section 10).
6. **Not closing streams**, including `Files.lines`, `Files.list`, `Files.walk`: file-handle leaks.
7. **Ignoring the return value of `read(byte[])`:** it may fill only part of the array.
8. **Forgetting `flip()`** on a ByteBuffer before reading it.
9. **Using `PrintWriter` for important files** without checking `checkError()`: write failures are silent.
10. **Counting log lines instead of log entries:** stack traces inflate the count.
11. **Building paths with string concatenation** (`dir + "/" + name`) and resolving user input without normalising: wrong separators and path traversal.
12. **`file.delete()` / `file.mkdir()` from `java.io.File`** without checking the boolean result: silent failures. Use `Files.delete`/`createDirectories`.
13. **Writing directly to the final file name** that other processes read: they may see a half-written file. Write a temp file and move it atomically.
14. **Deserializing untrusted data with `ObjectInputStream`:** remote code execution risk.

## 13. Every-corner checklist (run through it before you say "done")
> **In one line:** run through these corners whenever you write or review code that reads or writes files or streams.
>
> **Picture:** a pilot's pre-landing checklist: short, boring, and it prevents crashes.

| Corner | What to check | Example |
|---|---|---|
| **File size** | Could the file be bigger than the heap? | stream, never `readAllLines` for logs |
| **Charset** | Named explicitly at every bytes ↔ chars boundary | `UTF_8` in readers, writers, `getBytes` |
| **Bad bytes** | Strict (fail fast) or lenient (replace) decoding, chosen on purpose | config: strict; logs: lenient |
| **Closing** | Every stream, reader, channel, `Files.lines/list/walk` in try-with-resources | `try (Stream<String> s = Files.lines(p))` |
| **Flushing** | Writers closed or flushed before anyone reads the file | close before `Files.move` |
| **Partial reads** | Loops handle `read` returning fewer bytes, 0 or −1 | `readFully`, `readNBytes` |
| **Empty input** | An empty file, a file without a final newline, only a BOM | `readLine()` returns null immediately |
| **Line endings** | `\n` vs `\r\n` | `readLine()` handles both |
| **Missing / existing files** | `NoSuchFileException`, `FileAlreadyExistsException`, permissions | `REPLACE_EXISTING`, `deleteIfExists` |
| **Atomic replacement** | temp file + `ATOMIC_MOVE` | report generation |
| **Paths from users** | normalise, then check `startsWith(base)` | upload and download endpoints |
| **Rotation** | Tailing code re-opens when the file shrinks or is replaced | `server.log` at midnight |
| **Multi-line records** | Stack traces, quoted CSV fields with newlines | group by "starts with a date" |
| **Performance** | Buffered, no regex per line in hot loops, one pass | `indexOf` over `split` |

### More corners (checked in the runnable sections below)
- **`Files.lines` can throw on the very first line** if a bad byte sits within the first block (about 8 KB) that the reader decodes; the error is an `UncheckedIOException` wrapping `MalformedInputException` (15b, trace 3).
- **A BOM survives `Files.readAllLines`:** the first line starts with `\uFEFF`, so `"id,n".equals(first)` is false. Strip it yourself (15b, trace 2).
- **UTF-16 output starts with a BOM** (`FE FF`); `UTF_16BE`/`UTF_16LE` do not write one (15b, trace 1).
- **ISO-8859-1 turns unknown characters into `?`** when encoding (`€` → `3F`), silently (15b, trace 1).
- **ISO-8859-1 round-trips every byte value; UTF-8 does not** (bad bytes become U+FFFD and are lost) (15b, trace 3).
- **When both the body and `close()` throw, you get the body's exception with the close exception suppressed;** when only `close()` throws, its exception is the one you see (15b, trace 5).
- **`Path.startsWith` compares whole names:** `/srv/uploads2` does not start with `/srv/uploads`, though the String check says it does. Always normalise first (15b, trace 6).
- **`flip()` twice sets the limit to 0,** so nothing can be read (15b, trace 7).
- **`duplicate()`, `slice()` and `wrap()` share the bytes,** only the position and limit are separate (15b, trace 7).
- **A gzip stream that was flushed but never finished** cannot be read back: `EOFException` (15b, trace 8).
- **The JDK's lenient UTF-8 decoder** turns a broken sequence starting with `ED` into one `�` for up to 3 bytes; other broken pieces become one `�` each (15c, check 3).
- **The tail loop in section 10 assumes at least three lines.** On a shorter file it stops at position 0 and would skip the first byte; start reading at 0 when the walk reaches the start.

## 14. Interview questions with answers
> **In one line:** the Java I/O questions interviewers ask most, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **Byte streams vs character streams?** Byte streams (`InputStream`/`OutputStream`) move raw bytes for any data; character streams (`Reader`/`Writer`) move text and convert bytes ↔ chars with a charset. `InputStreamReader`/`OutputStreamWriter` bridge the two.
2. **Why use `BufferedReader`?** It reads 8,192 chars per call to the underlying reader and serves later reads from memory, cutting system calls dramatically; it also adds `readLine()`.
3. **What happens if you forget to close a `BufferedWriter`?** The last buffer is never flushed, so data is lost, and the file handle leaks until GC (if ever).
4. **What is try-with-resources, and in which order are resources closed?** A `try` that closes every `AutoCloseable` declared in its header, in reverse order of opening, even on exceptions; close exceptions after a body exception become suppressed exceptions.
5. **How do you read a 10 GB log file?** Stream it with `Files.newBufferedReader` (or `Files.lines` in try-with-resources), filter line by line, keep only aggregates; never `readAllLines`. For speed, use a bigger buffer, byte-level scanning or memory mapping, or split by byte ranges across threads.
6. **`Files.readAllLines` vs `Files.lines`?** The first loads everything into a `List` (simple, small files); the second is a lazy `Stream` that reads as you consume it and must be closed.
7. **What is the Java default charset?** UTF-8 since Java 18 (JEP 400); before that it came from the OS locale. Always pass a charset explicitly anyway.
8. **`java.io.File` vs `java.nio.file.Path`/`Files`?** `File` is the old API with boolean error results and few features; `Path`/`Files` throw meaningful exceptions and support symlinks, attributes, walking, watching, atomic moves and streams.
9. **What is NIO?** Block-oriented I/O with channels and buffers, plus selectors for non-blocking sockets (one thread for many connections), memory-mapped files and zero-copy transfers.
10. **Explain `flip()` on a ByteBuffer.** It sets the limit to the current position and the position to 0, switching the buffer from being filled to being drained.
11. **What is Java serialization, and why is it risky?** Writing object graphs with `ObjectOutputStream`; deserializing untrusted bytes can instantiate attacker-chosen classes (gadget chains). Prefer JSON or protobuf, or use `ObjectInputFilter`.
12. **How do you write a file so readers never see it half-written?** Write to a temporary file in the same directory, close it, then `Files.move(tmp, target, ATOMIC_MOVE)`. With `ATOMIC_MOVE`, other options such as `REPLACE_EXISTING` are ignored; on Linux the rename replaces an existing target, while on some other systems it may fail, so test on the real target OS.

13. **Why can `Files.lines(p).findFirst()` throw `MalformedInputException` when only line 2 is broken?** The reader decodes bytes a block (about 8 KB) at a time, so a bad byte anywhere in that first block fails even the first line (15b, trace 3).
14. **What does `"😀".length()` return, and why?** 2: the emoji is above U+FFFF, so Java stores it as a surrogate pair of two `char`s. `codePointCount` gives 1 (15b, trace 1).
15. **How many bytes is `"€"` in UTF-8, UTF-16 and ISO-8859-1?** 3 (`E2 82 AC`); 4 with `UTF_16` (a 2-byte BOM plus `20 AC`); and in ISO-8859-1 it can't be stored at all, so it becomes `?` (15b, trace 1).
16. **Which charset never fails to decode, and why does that matter for logs?** ISO-8859-1: every byte maps to one character, so any file can be read and written back unchanged (15b, trace 3).
17. **If both the try body and `close()` throw, which exception do you catch?** The body's; the close exception is attached with `addSuppressed`. If only `close()` throws, that exception is thrown (15b, trace 5).
18. **Why must `read(byte[])` be called in a loop?** It may return fewer bytes than asked (a slow socket or pipe). Use `readNBytes`, `readFully` or `readAllBytes`, which loop for you (15b, trace 4).
19. **How do you stop path traversal in a download endpoint?** `base.resolve(name).normalize()`, then check `startsWith(base)` (on `Path`, which compares whole names, not characters) (15b, trace 6).
20. **What is the default byte order of a ByteBuffer?** Big-endian, whatever the CPU; call `order(ByteOrder.LITTLE_ENDIAN)` for formats that need it (15b, trace 7).
21. **What does `writeUTF` actually write?** A 2-byte big-endian length, then *modified* UTF-8: NUL as `C0 80` and characters above U+FFFF as two 3-byte halves. That's why it is not plain UTF-8 (15b, trace 7; 15c, check 6).
22. **Does `Files.lines(p).parallel()` speed anything up?** For UTF-8, US-ASCII and ISO-8859-1 files, yes: since JDK 9 the source maps the file and splits it in halves at line breaks. For other charsets (and `BufferedReader.lines()`) it hands out batches of 1,024 lines, which splits poorly (15b, trace 8).
23. **Does `ATOMIC_MOVE` replace an existing target?** The Javadoc says that is up to the OS, and other options are ignored. On Linux `rename` replaces it (15b, trace 6).
24. **What does `Path.of("a", "..", "..", "b").normalize()` give?** `../b`: the first `..` cancels `a`; the second has nothing to cancel in a relative path, so it stays (15b, trace 6; 15c, check 5).

## 15. Scenario-based questions
> **In one line:** real work situations where I/O causes a bug, and the fix you'd explain in an interview.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **An incident script that counts errors in `server.log` dies with `OutOfMemoryError` on the 4 GB production log, but works on the test log.** It uses `Files.readAllLines`. Stream with `Files.newBufferedReader` and a `readLine()` loop (or `Files.lines` in try-with-resources), keeping only counters.
2. **Customer names show up as `Ã©` and `Ã¼` in a generated CSV.** UTF-8 bytes are being decoded as ISO-8859-1/Windows-1252 somewhere: in the reader, the writer, or the program that opens the file (Excel expects a BOM or a declared encoding). Name `UTF_8` on both sides and, for Excel, write a BOM or use its import wizard.
3. **After a few days, the service fails with "Too many open files".** A stream isn't closed on some path: `Files.lines` without try-with-resources, or a `FileInputStream` closed only on success. Check `ls /proc/<pid>/fd`, fix with try-with-resources, and consider raising the limit only after fixing the leak.
4. **A nightly report is sometimes empty or truncated when another system picks it up.** The other system reads while the file is still being written, or the writer wasn't flushed. Write to `report.csv.tmp`, close it, then move it atomically to `report.csv`.
5. **A log-tailing tool stops seeing new lines every night at midnight.** WildFly rotated `server.log` (renamed it and created a new one), and the tool kept reading the old file through its open handle. Detect rotation (size decreased or file key changed) and re-open by name.
6. **A batch job processing a 2 GB file with `Scanner` takes 20 minutes.** `Scanner` uses regex for every token. Use `BufferedReader` with `indexOf`/`substring` or a hand-written parser; measure again (often 10× faster).
7. **The error count from a log scan is ten times what the monitoring system reports.** The scan counts every line containing `ERROR` or `Exception`, including stack-trace lines and `Caused by:` lines. Group lines into entries (an entry starts with a timestamp) and count entries.
8. **A file upload endpoint lets a user download `/etc/passwd`.** The code did `baseDir.resolve(userFileName)` with `../../etc/passwd`. Normalise the resolved path and reject it unless `resolved.startsWith(baseDir)`; better, store uploads under generated ids.

9. **A CSV import says the first column `id` is missing, though the file clearly starts with `id,name`.** The file was saved by Excel with a UTF-8 BOM, so the first header is `\uFEFFid`. Strip a leading `\uFEFF` from the first line (15b, trace 2).
10. **An incident script reading a log with `Files.lines` dies with `UncheckedIOException: MalformedInputException` before printing anything.** A Latin-1 byte sits early in the file. Read it with `Files.newBufferedReader(p, ISO_8859_1)` or a lenient `InputStreamReader`, so one bad byte doesn't stop the scan (15b, trace 3).
11. **A file receiver sometimes gets corrupted data, but only over the network, never from local tests.** The code calls `in.read(buf)` once and assumes it got the whole message. Over a network, reads return what has arrived. Use `readNBytes`/`readFully`, or loop until you have the length you need (15b, trace 4).
12. **A security review finds that `/files?name=../../etc/passwd` works, although the code "checks the prefix".** It checked `fullPath.toString().startsWith(base.toString())` before normalising. Normalise first, then compare with `Path.startsWith` (15b, trace 6).
13. **A nightly export to `.gz` produces files that `gunzip` calls "unexpected end of file".** The code flushes the `GZIPOutputStream` but never calls `finish()` or `close()`, so the gzip trailer is missing. Use try-with-resources (15b, trace 8).
14. **A Java service reads a binary file written by a C program on x86, and every int comes out wrong (like 16777216 instead of 1).** The C program wrote little-endian ints; `DataInputStream` and `ByteBuffer` read big-endian by default. Wrap the bytes in a `ByteBuffer` with `order(ByteOrder.LITTLE_ENDIAN)` (15b, trace 7).

## 15b. Step-by-step traces you can run (JDK 21)
> **In one line:** eight small runs that make charsets, line endings, decoding errors, partial reads, closing order, Files exceptions, ByteBuffer rules and stream splitting visible on the real JVM.
>
> **Picture:** a science lab: instead of trusting the textbook, you do the experiment and look at the result.

Eight small runs that check this note's claims on the real JDK 21. The program makes its own scratch folder inside the current folder, writes only there, and deletes it at the end (even if a trace fails). The output was the same in two runs.

```java
import java.io.*;                                              // streams and readers
import java.nio.*;                                             // ByteBuffer, ByteOrder
import java.nio.charset.*;                                     // charsets and decoders
import java.nio.file.*;                                        // Files, Path
import java.util.*;                                            // collections
import java.util.stream.*;                                     // Stream
import java.util.zip.*;                                        // gzip

public class Day50Trace {                                      // eight small runs that check this note's claims
    static String hex(byte[] b) { StringBuilder s = new StringBuilder(); for (byte x : b) s.append(String.format("%02X ", x)); return s.toString().trim(); } // bytes as hex
    static class Noisy implements AutoCloseable {              // a resource that reports its close
        final String name; final boolean failClose; final List<String> log; // its name, whether close fails, the shared log
        Noisy(String name, boolean failClose, List<String> log) { this.name = name; this.failClose = failClose; this.log = log; log.add("open " + name); } // opening is logged
        @Override public void close() throws IOException { log.add("close " + name); if (failClose) throw new IOException("close " + name + " failed"); } } // closing too
    static class Trickle extends InputStream {                 // a stream that gives at most 3 bytes per read, like a slow socket
        final byte[] data; int pos = 0; Trickle(byte[] d) { data = d; } // the bytes to hand out
        @Override public int read() { return pos < data.length ? data[pos++] & 0xFF : -1; } // one byte
        @Override public int read(byte[] b, int off, int len) { if (pos >= data.length) return -1; int n = Math.min(Math.min(len, 3), data.length - pos); System.arraycopy(data, pos, b, off, n); pos += n; return n; } } // at most 3

    public static void main(String[] args) throws Exception {  // runs the traces in order
        Path dir = Files.createTempDirectory(Path.of(""), "day50-trace-"); // a scratch folder inside the current folder
        try {                                                  // always clean up at the end
        System.out.println("== 1. the same text as bytes in different charsets"); // section 3
        for (String s : List.of("A", "é", "€", "😀")) System.out.printf("  %-2s length %d, code points %d | UTF-8 %-11s | UTF-16 %-17s | UTF-16BE %-11s | ISO-8859-1 %s%n", s, s.length(), s.codePointCount(0, s.length()), hex(s.getBytes(StandardCharsets.UTF_8)), hex(s.getBytes(StandardCharsets.UTF_16)), hex(s.getBytes(StandardCharsets.UTF_16BE)), hex(s.getBytes(StandardCharsets.ISO_8859_1))); // byte views
        System.out.println("  default charset: " + Charset.defaultCharset() + "; ISO-8859-1 turns characters it can't store into '?' (3F)"); // UTF-8 since 18

        System.out.println("== 2. readLine() and line endings");  // sections 4 and 13
        BufferedReader r = new BufferedReader(new StringReader("a\r\nb\rc\n\nd")); List<String> got = new ArrayList<>(); for (String l; (l = r.readLine()) != null; ) got.add("[" + l + "]"); // \r\n, \r, \n, empty line, no final newline
        System.out.println("  \"a\\r\\nb\\rc\\n\\nd\" -> " + got + " (5 lines; the last has no newline but still counts)"); // all three endings
        System.out.println("  empty input: first readLine() = " + new BufferedReader(new StringReader("")).readLine() + "; \"x\\n\" gives " + new BufferedReader(new StringReader("x\n")).lines().count() + " line"); // null at once
        Path bom = dir.resolve("bom.csv"); Files.write(bom, new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF, 'i', 'd', ',', 'n', '\n'}); String first = Files.readAllLines(bom).get(0); // a UTF-8 file with a BOM
        System.out.println("  file with a BOM: first line length " + first.length() + ", starts with \\uFEFF " + (first.charAt(0) == '\uFEFF') + ", equals \"id,n\" " + first.equals("id,n")); // the BOM stays

        System.out.println("== 3. strict and lenient decoding");     // section 3
        Path bad = dir.resolve("bad.log"); Files.write(bad, new byte[]{'o', 'k', '\n', 'c', 'a', 'f', (byte) 0xE9, '\n'}); // line 2 has a Latin-1 byte
        try { Files.readString(bad); } catch (MalformedInputException e) { System.out.println("  Files.readString: " + e.getClass().getSimpleName()); } // strict
        try (Stream<String> s = Files.lines(bad)) { s.findFirst(); } catch (UncheckedIOException e) { System.out.println("  Files.lines(...).findFirst(), bad byte on line 2: UncheckedIOException wrapping " + e.getCause().getClass().getSimpleName() + " (bytes are decoded a block at a time)"); } // even line 1 fails
        Path far = dir.resolve("far.log"); ByteArrayOutputStream fb = new ByteArrayOutputStream(); for (int i = 0; i < 2_000; i++) fb.write(("good line " + i + "\n").getBytes(StandardCharsets.US_ASCII)); fb.write(0xE9); fb.write('\n'); Files.write(far, fb.toByteArray()); // the bad byte after about 24 KB
        try (Stream<String> s = Files.lines(far)) { System.out.println("  same, but the bad byte is about 24 KB later: first line = '" + s.findFirst().get() + "'"); } // lazy: line 1 is fine now
        try (Stream<String> s = Files.lines(far)) { s.count(); } catch (UncheckedIOException e) { System.out.println("  ...and count() fails only when it reaches it: " + e.getCause().getClass().getSimpleName()); } // fails when it gets there
        System.out.println("  new String(bytes, UTF_8): " + new String(Files.readAllBytes(bad), StandardCharsets.UTF_8).replace("\n", "|") + " (no exception, U+FFFD instead)"); // lenient
        CharsetDecoder strict = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT); // choose strict yourself
        try { strict.decode(ByteBuffer.wrap(Files.readAllBytes(bad))); } catch (CharacterCodingException e) { System.out.println("  a decoder set to REPORT: " + e.getClass().getSimpleName() + " (" + e.getMessage() + ")"); } // strict on demand
        byte[] all = new byte[256]; for (int i = 0; i < 256; i++) all[i] = (byte) i; System.out.println("  all 256 byte values survive ISO-8859-1 decode + encode: " + Arrays.equals(all, new String(all, StandardCharsets.ISO_8859_1).getBytes(StandardCharsets.ISO_8859_1)) + "; through UTF-8: " + Arrays.equals(all, new String(all, StandardCharsets.UTF_8).getBytes(StandardCharsets.UTF_8))); // Latin-1 never fails

        System.out.println("== 4. partial reads");                 // sections 7 and 13
        byte[] ten = "0123456789".getBytes(StandardCharsets.US_ASCII); byte[] buf = new byte[10]; // ten bytes, a ten-byte array
        System.out.println("  read(buf) on a slow stream returned " + new Trickle(ten).read(buf) + " bytes, not 10"); // partial
        System.out.println("  readNBytes(buf, 0, 10) loops: " + new Trickle(ten).readNBytes(buf, 0, 10) + "; readAllBytes: " + new Trickle(ten).readAllBytes().length + "; readFully filled all 10: " + fully(ten)); // the safe ways
        try { new DataInputStream(new Trickle("abc".getBytes())).readFully(new byte[5]); } catch (EOFException e) { System.out.println("  readFully when only 3 bytes exist: EOFException"); } // too short

        System.out.println("== 5. try-with-resources order and suppressed exceptions"); // section 5
        List<String> log = new ArrayList<>(); try (Noisy a = new Noisy("A", true, log); Noisy b = new Noisy("B", false, log)) { log.add("body throws"); throw new IllegalStateException("body"); } catch (IllegalStateException e) { log.add("caught " + e.getMessage() + ", suppressed " + Arrays.stream(e.getSuppressed()).map(Throwable::getMessage).toList()); } // body + close both fail
        System.out.println("  " + String.join(" -> ", log));   // reverse order, suppressed
        List<String> log2 = new ArrayList<>(); try (Noisy a = new Noisy("A", true, log2)) { log2.add("body ok"); } catch (IOException e) { log2.add("caught " + e.getMessage()); } // only close fails
        System.out.println("  " + String.join(" -> ", log2) + " (with no body exception, the close exception is thrown itself)"); // close exception thrown
        boolean[] innerClosed = {false}; Reader inner = new StringReader("x") { @Override public void close() { innerClosed[0] = true; } }; new BufferedReader(inner).close(); // close only the outer one
        System.out.println("  closing a BufferedReader closed the reader inside: " + innerClosed[0]); // true

        System.out.println("== 6. Files API: exceptions and paths");    // section 6
        Path a = dir.resolve("a.txt"), b = dir.resolve("b.txt"), sub = dir.resolve("sub"); Files.writeString(a, "new"); Files.writeString(b, "old"); Files.createDirectory(sub); Files.writeString(sub.resolve("x"), "x"); // test files
        System.out.println("  " + tryIt(() -> Files.delete(dir.resolve("missing.txt"))) + "; deleteIfExists(missing) = " + Files.deleteIfExists(dir.resolve("missing.txt"))); // NoSuchFileException vs false
        System.out.println("  " + tryIt(() -> Files.copy(a, b)) + "; " + tryIt(() -> Files.delete(sub))); // without REPLACE_EXISTING; non-empty folder
        System.out.println("  Files.mismatch(a, b) = " + Files.mismatch(a, b) + " (first different byte), with itself = " + Files.mismatch(a, a)); // -1 = same
        Files.move(a, b, StandardCopyOption.ATOMIC_MOVE); System.out.println("  ATOMIC_MOVE onto an existing file on Linux: replaced, b.txt now says '" + Files.readString(b) + "'"); // rename(2) replaces
        Path base = Path.of("/srv/uploads"); Path evil = base.resolve("../../etc/passwd"), evilN = evil.normalize(); // a traversal attempt
        System.out.println("  " + evil + " -> normalize -> " + evilN + "; inside the base? before normalize " + evil.startsWith(base) + ", after " + evilN.startsWith(base)); // check AFTER normalising
        System.out.println("  Path.of(\"a\", \"..\", \"..\", \"b\").normalize() = " + Path.of("a", "..", "..", "b").normalize() + "; startsWith works on whole names: /srv/uploads2 inside /srv/uploads? " + Path.of("/srv/uploads2").startsWith(base) + " (but the String check says " + "/srv/uploads2".startsWith("/srv/uploads") + ")"); // names, not characters

        System.out.println("== 7. ByteBuffer details");              // section 7
        ByteBuffer bb = ByteBuffer.allocate(8); bb.putInt(0x01020304); System.out.println("  putInt(0x01020304) default order " + bb.order() + ": " + hex(Arrays.copyOf(bb.array(), 4)) + "; little-endian: " + hex(Arrays.copyOf(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(0x01020304).array(), 4))); // byte order
        ByteBuffer twice = ByteBuffer.allocate(8).put((byte) 1).put((byte) 2); twice.flip(); twice.flip(); System.out.println("  flip() called twice: position " + twice.position() + ", limit " + twice.limit() + " (nothing left to read: the classic bug)"); // limit 0
        ByteBuffer full = ByteBuffer.allocate(2); full.put((byte) 1).put((byte) 2); System.out.println("  put into a full buffer: " + tryIt(() -> full.put((byte) 3)) + "; get from an empty one: " + tryIt(() -> ByteBuffer.allocate(0).get())); // overflow / underflow
        ByteBuffer orig = ByteBuffer.wrap("hello".getBytes()); ByteBuffer dup = orig.duplicate(); dup.put(0, (byte) 'J'); System.out.println("  duplicate() shares the bytes: original now " + new String(orig.array()) + "; wrap() shares the array too"); // shared content
        ByteArrayOutputStream bo = new ByteArrayOutputStream(); DataOutputStream dos = new DataOutputStream(bo); dos.writeInt(258); dos.writeUTF("é\0"); System.out.println("  DataOutputStream writeInt(258) + writeUTF(\"é\\0\"): " + hex(bo.toByteArray()) + " (big-endian; 2-byte length; NUL as C0 80)"); // modified UTF-8

        System.out.println("== 8. does Files.lines split for parallel streams?"); // section 8 corner
        Path big = dir.resolve("lines.txt"); StringBuilder sb = new StringBuilder(); for (int i = 0; i < 10_000; i++) sb.append("line ").append(i).append('\n'); // 10,000 lines
        for (Charset cs : List.of(StandardCharsets.UTF_8, StandardCharsets.ISO_8859_1, StandardCharsets.UTF_16)) { Files.writeString(big, sb, cs); // the same text in three charsets
            try (Stream<String> s = Files.lines(big, cs)) { Spliterator<String> sp = s.spliterator(); Spliterator<String> half = sp.trySplit(); long[] n = {0, 0}; half.forEachRemaining(x -> n[0]++); sp.forEachRemaining(x -> n[1]++); // split once, then count both parts
                System.out.printf("  %-10s source %-28s first split %5d lines, rest %5d%n", cs, sp.getClass().getSimpleName().isEmpty() ? sp.getClass().getName() : sp.getClass().getSimpleName(), n[0], n[1]); } } // halves or a batch
        try (BufferedReader br = Files.newBufferedReader(big, StandardCharsets.UTF_16)) { Spliterator<String> sp = br.lines().spliterator(); long[] n = {0}; sp.trySplit().forEachRemaining(x -> n[0]++); System.out.println("  BufferedReader.lines(): first split " + n[0] + " lines (a batch)"); } // batches of 1,024
        Path gz = dir.resolve("x.gz"); ByteArrayOutputStream raw = new ByteArrayOutputStream(); GZIPOutputStream gout = new GZIPOutputStream(raw); gout.write(sb.toString().getBytes(StandardCharsets.UTF_8)); gout.flush(); Files.write(gz, raw.toByteArray()); // forgot finish()/close()
        System.out.println("  gzip magic bytes " + hex(Arrays.copyOf(raw.toByteArray(), 2)) + "; reading a gzip whose stream was never finished: " + tryIt(() -> { try (InputStream in = new GZIPInputStream(Files.newInputStream(gz))) { in.readAllBytes(); } })); // truncated
        } finally {                                            // clean up our own folder
            try (Stream<Path> w = Files.walk(dir)) { for (Path p : w.sorted(Comparator.reverseOrder()).toList()) Files.delete(p); } // children before parents
            System.out.println("== cleaned up our scratch folder: " + !Files.exists(dir)); } // true
    }
    interface IoAction { void run() throws Exception; }        // a call that may throw
    static String tryIt(IoAction a) { try { a.run(); return "no exception"; } catch (Exception e) { return e.getClass().getSimpleName(); } } // the exception's name
    static boolean fully(byte[] d) throws IOException { byte[] b = new byte[10]; new DataInputStream(new Trickle(d)).readFully(b); return Arrays.equals(b, d); } // readFully loops
}
```
```text
== 1. the same text as bytes in different charsets
  A  length 1, code points 1 | UTF-8 41          | UTF-16 FE FF 00 41       | UTF-16BE 00 41       | ISO-8859-1 41
  é  length 1, code points 1 | UTF-8 C3 A9       | UTF-16 FE FF 00 E9       | UTF-16BE 00 E9       | ISO-8859-1 E9
  €  length 1, code points 1 | UTF-8 E2 82 AC    | UTF-16 FE FF 20 AC       | UTF-16BE 20 AC       | ISO-8859-1 3F
  😀 length 2, code points 1 | UTF-8 F0 9F 98 80 | UTF-16 FE FF D8 3D DE 00 | UTF-16BE D8 3D DE 00 | ISO-8859-1 3F
  default charset: UTF-8; ISO-8859-1 turns characters it can't store into '?' (3F)
== 2. readLine() and line endings
  "a\r\nb\rc\n\nd" -> [[a], [b], [c], [], [d]] (5 lines; the last has no newline but still counts)
  empty input: first readLine() = null; "x\n" gives 1 line
  file with a BOM: first line length 5, starts with \uFEFF true, equals "id,n" false
== 3. strict and lenient decoding
  Files.readString: MalformedInputException
  Files.lines(...).findFirst(), bad byte on line 2: UncheckedIOException wrapping MalformedInputException (bytes are decoded a block at a time)
  same, but the bad byte is about 24 KB later: first line = 'good line 0'
  ...and count() fails only when it reaches it: MalformedInputException
  new String(bytes, UTF_8): ok|caf�| (no exception, U+FFFD instead)
  a decoder set to REPORT: MalformedInputException (Input length = 1)
  all 256 byte values survive ISO-8859-1 decode + encode: true; through UTF-8: false
== 4. partial reads
  read(buf) on a slow stream returned 3 bytes, not 10
  readNBytes(buf, 0, 10) loops: 10; readAllBytes: 10; readFully filled all 10: true
  readFully when only 3 bytes exist: EOFException
== 5. try-with-resources order and suppressed exceptions
  open A -> open B -> body throws -> close B -> close A -> caught body, suppressed [close A failed]
  open A -> body ok -> close A -> caught close A failed (with no body exception, the close exception is thrown itself)
  closing a BufferedReader closed the reader inside: true
== 6. Files API: exceptions and paths
  NoSuchFileException; deleteIfExists(missing) = false
  FileAlreadyExistsException; DirectoryNotEmptyException
  Files.mismatch(a, b) = 0 (first different byte), with itself = -1
  ATOMIC_MOVE onto an existing file on Linux: replaced, b.txt now says 'new'
  /srv/uploads/../../etc/passwd -> normalize -> /etc/passwd; inside the base? before normalize true, after false
  Path.of("a", "..", "..", "b").normalize() = ../b; startsWith works on whole names: /srv/uploads2 inside /srv/uploads? false (but the String check says true)
== 7. ByteBuffer details
  putInt(0x01020304) default order BIG_ENDIAN: 01 02 03 04; little-endian: 04 03 02 01
  flip() called twice: position 0, limit 0 (nothing left to read: the classic bug)
  put into a full buffer: BufferOverflowException; get from an empty one: BufferUnderflowException
  duplicate() shares the bytes: original now Jello; wrap() shares the array too
  DataOutputStream writeInt(258) + writeUTF("é\0"): 00 00 01 02 00 04 C3 A9 C0 80 (big-endian; 2-byte length; NUL as C0 80)
== 8. does Files.lines split for parallel streams?
  UTF-8      source FileChannelLinesSpliterator  first split  5056 lines, rest  4944
  ISO-8859-1 source FileChannelLinesSpliterator  first split  5056 lines, rest  4944
  UTF-16     source IteratorSpliterator          first split  1024 lines, rest  8976
  BufferedReader.lines(): first split 1024 lines (a batch)
  gzip magic bytes 1F 8B; reading a gzip whose stream was never finished: EOFException
== cleaned up our scratch folder: true
```
**What to notice:**
- Trace 1: `😀` is 2 `char`s but 1 code point, and 4 bytes in UTF-8. `UTF_16` writes a BOM (`FE FF`), `UTF_16BE` doesn't. ISO-8859-1 has no `€` or emoji, so it wrote `3F` (`?`) without any error.
- Trace 2: `readLine()` accepts all three line endings, and an empty line between two `\n`s is a real (empty) line. The BOM came back as a hidden first character, so the header comparison failed.
- Trace 3: `Files.lines` failed even on `findFirst()` when the bad byte was on line 2, because decoding happens a block at a time; with the bad byte 24 KB later, line 1 was fine and only `count()` failed. `new String(..., UTF_8)` never throws. Only ISO-8859-1 brought all 256 byte values back unchanged.
- Trace 4: a stream that hands out 3 bytes at a time made `read(buf)` return 3. `readNBytes`, `readAllBytes` and `readFully` loop until they have everything (or throw `EOFException`).
- Trace 5: resources closed in reverse order (B, then A); A's close failure became a suppressed exception of the body's exception. Closing the outer `BufferedReader` also closed the reader inside.
- Trace 6: each `Files` call failed with its own clear exception. `ATOMIC_MOVE` replaced the existing `b.txt` on this Linux box. The traversal path looked "inside" the base until it was normalised.
- Trace 7: buffers are big-endian unless you say otherwise; flipping twice left nothing to read; `duplicate()` changed the original's bytes. `writeUTF` wrote the length `00 04`, then `é` as `C3 A9` and NUL as `C0 80`.
- Trace 8: for UTF-8 and ISO-8859-1, `Files.lines` used `FileChannelLinesSpliterator` and split 10,000 lines into two halves of about 5,000. For UTF-16, and for `BufferedReader.lines()`, the first split was just a batch of 1,024 lines. The gzip that was never finished could not be read back.

## 15c. Built-ins rebuilt in plain code, checked 500 times each
> **In one line:** six I/O built-ins written as simple Java and compared with the JDK on 500 random cases each.
>
> **Picture:** taking a clock apart and rebuilding it with your own hands: if it ticks the same, you understood it.

Sections 3 to 7 described what these classes do inside. Here are six of them written as plain code and compared with the JDK on 500 random cases each: line splitting with buffers as small as 1 char (so `\r\n` can be split across two fills), UTF-8 encoding of every range including lone surrogates, lenient decoding of deliberately broken bytes, ByteBuffer calls in random order (including the ones that throw), path normalisation, and `writeUTF`.

```java
import java.io.*;                                              // readers and data streams
import java.nio.*;                                             // ByteBuffer
import java.nio.charset.*;                                     // charsets
import java.nio.file.*;                                        // Path
import java.util.*;                                            // collections

public class Day50Builtins {                                   // six I/O built-ins rebuilt in plain code, each checked on 500 random cases
    static List<String> myLines(String s) {                    // readLine rule: a line ends at \n, \r or \r\n; a last piece without an ending still counts
        List<String> out = new ArrayList<>(); StringBuilder cur = new StringBuilder(); int i = 0; // the result and the line being built
        while (i < s.length()) { char c = s.charAt(i++); if (c == '\n' || c == '\r') { out.add(cur.toString()); cur.setLength(0); if (c == '\r' && i < s.length() && s.charAt(i) == '\n') i++; } else cur.append(c); } // split
        if (cur.length() > 0) out.add(cur.toString()); return out; } // the unfinished last line
    static byte[] myUtf8(String s) {                           // the UTF-8 encoder by hand
        ByteArrayOutputStream o = new ByteArrayOutputStream(); // output bytes
        for (int i = 0; i < s.length(); i++) { char c = s.charAt(i); int cp = c; // one char at a time
            if (Character.isHighSurrogate(c) && i + 1 < s.length() && Character.isLowSurrogate(s.charAt(i + 1))) cp = Character.toCodePoint(c, s.charAt(++i)); // a surrogate pair is one code point
            else if (Character.isSurrogate(c)) { o.write('?'); continue; } // a lone half cannot be encoded: '?'
            if (cp < 0x80) o.write(cp);                        // 1 byte: 0xxxxxxx
            else if (cp < 0x800) { o.write(0xC0 | cp >> 6); o.write(0x80 | cp & 0x3F); } // 2 bytes
            else if (cp < 0x10000) { o.write(0xE0 | cp >> 12); o.write(0x80 | cp >> 6 & 0x3F); o.write(0x80 | cp & 0x3F); } // 3 bytes
            else { o.write(0xF0 | cp >> 18); o.write(0x80 | cp >> 12 & 0x3F); o.write(0x80 | cp >> 6 & 0x3F); o.write(0x80 | cp & 0x3F); } } // 4 bytes
        return o.toByteArray(); }                              // done
    static String myDecode(byte[] b) {                         // lenient UTF-8 decoding: each broken piece becomes one U+FFFD
        StringBuilder sb = new StringBuilder(); int i = 0;     // output and position
        while (i < b.length) { int x = b[i] & 0xFF;            // the lead byte
            if (x < 0x80) { sb.append((char) x); i++; continue; } // ASCII
            int need, min, lo = 0x80, hi = 0xBF;               // continuation count, smallest value, allowed range of the 2nd byte
            if (x >= 0xC2 && x <= 0xDF) { need = 1; min = 0x80; } else if (x >= 0xE0 && x <= 0xEF) { need = 2; min = 0x800; if (x == 0xE0) lo = 0xA0; } // 2 or 3 bytes (no overlongs; the JDK lets ED take any 2nd byte and rejects the surrogate afterwards)
            else if (x >= 0xF0 && x <= 0xF4) { need = 3; min = 0x10000; if (x == 0xF0) lo = 0x90; if (x == 0xF4) hi = 0x8F; } else { sb.append('\uFFFD'); i++; continue; } // 4 bytes, or an impossible lead byte
            int cp = x & (0x3F >> need), j = 1;                // the payload bits of the lead byte
            for (; j <= need && i + j < b.length; j++) { int y = b[i + j] & 0xFF; if (j == 1 ? y < lo || y > hi : y < 0x80 || y > 0xBF) break; cp = cp << 6 | y & 0x3F; } // take valid continuation bytes
            if (j <= need) { sb.append('\uFFFD'); i += j; continue; } // stopped early: the valid prefix becomes one U+FFFD
            sb.appendCodePoint(cp >= 0xD800 && cp <= 0xDFFF ? 0xFFFD : cp); i += need + 1; if (cp < min) throw new AssertionError(); } // a whole character (an encoded surrogate becomes one U+FFFD)
        return sb.toString(); }                                // done
    static class MyBuf {                                       // ByteBuffer's four numbers and its rules
        int pos = 0, lim, cap, mark = -1; MyBuf(int c) { cap = lim = c; } // a new buffer
        String put() { if (pos >= lim) return "BufferOverflowException"; pos++; return "ok"; } // relative put
        String get() { if (pos >= lim) return "BufferUnderflowException"; pos++; return "ok"; } // relative get
        void flip() { lim = pos; pos = 0; mark = -1; }        // switch to reading
        void clear() { pos = 0; lim = cap; mark = -1; }       // switch to writing, nothing erased
        void rewind() { pos = 0; mark = -1; }                 // read again
        void compact() { int rem = lim - pos; pos = rem; lim = cap; mark = -1; } // keep the unread bytes
        void markIt() { mark = pos; }                          // remember the position
        String reset() { if (mark < 0) return "InvalidMarkException"; pos = mark; return "ok"; } // go back to the mark
        String limit(int l) { if (l < 0 || l > cap) return "IllegalArgumentException"; lim = l; if (pos > l) pos = l; if (mark > l) mark = -1; return "ok"; } // move the limit
        String state() { return pos + "/" + lim + "/" + cap; } } // for comparing
    static String myNormalize(boolean abs, List<String> parts) { // Path.normalize: drop ".", a name followed by ".." cancels; ".." at the start stays (dropped at the root)
        Deque<String> st = new ArrayDeque<>(); for (String p : parts) { if (p.equals(".")) continue; if (p.equals("..")) { if (!st.isEmpty() && !st.peekLast().equals("..")) { st.pollLast(); continue; } if (abs) continue; } st.addLast(p); } // a stack of names
        return (abs ? "/" : "") + String.join("/", st); }      // join back
    static byte[] myWriteUTF(String s) {                       // DataOutputStream.writeUTF: modified UTF-8 with a 2-byte length
        ByteArrayOutputStream o = new ByteArrayOutputStream(); // body bytes
        for (char c : s.toCharArray()) { if (c >= 1 && c < 0x80) o.write(c); else if (c < 0x800) { o.write(0xC0 | c >> 6); o.write(0x80 | c & 0x3F); } else { o.write(0xE0 | c >> 12); o.write(0x80 | c >> 6 & 0x3F); o.write(0x80 | c & 0x3F); } } // NUL takes 2 bytes; each surrogate half takes 3
        byte[] body = o.toByteArray(); byte[] out = new byte[body.length + 2]; out[0] = (byte) (body.length >> 8); out[1] = (byte) body.length; System.arraycopy(body, 0, out, 2, body.length); return out; } // length first, big-endian
    static String randText(Random r, int n, String alphabet) { StringBuilder sb = new StringBuilder(); for (int i = 0; i < n; i++) sb.append(alphabet.charAt(r.nextInt(alphabet.length()))); return sb.toString(); } // random text from an alphabet

    public static void main(String[] args) throws Exception {  // runs all six checks
        Random rnd = new Random(50); int[] pass = new int[7];  // fixed seed, pass counters
        for (int t = 0; t < 500; t++) {                        // check 1: BufferedReader.readLine
            String s = randText(rnd, rnd.nextInt(30), "ab\r\n "); List<String> real = new ArrayList<>(); BufferedReader br = new BufferedReader(new StringReader(s), 1 + rnd.nextInt(4)); for (String l; (l = br.readLine()) != null; ) real.add(l); // tiny buffers: \r\n may be split across fills
            if (real.equals(myLines(s))) pass[1]++; }          // compare
        for (int t = 0; t < 500; t++) {                        // check 2: String.getBytes(UTF_8)
            StringBuilder sb = new StringBuilder(); for (int i = 0, n = rnd.nextInt(12); i < n; i++) { int k = rnd.nextInt(6); if (k == 0) sb.append((char) rnd.nextInt(0x80)); else if (k == 1) sb.append((char) (0x80 + rnd.nextInt(0x780))); else if (k == 2) sb.append((char) (0x800 + rnd.nextInt(0xD000))); else if (k == 3) sb.appendCodePoint(0x10000 + rnd.nextInt(0x100000)); else if (k == 4) sb.append((char) (0xD800 + rnd.nextInt(0x800))); else sb.append((char) (0xE000 + rnd.nextInt(0x2000))); } // every range, lone surrogates too
            if (Arrays.equals(sb.toString().getBytes(StandardCharsets.UTF_8), myUtf8(sb.toString()))) pass[2]++; } // compare
        for (int t = 0; t < 500; t++) {                        // check 3: new String(bytes, UTF_8) on broken input
            byte[] b = new byte[rnd.nextInt(12)]; int[] picks = {0x41, 0x7F, 0x80, 0xBF, 0xC0, 0xC1, 0xC2, 0xDF, 0xE0, 0xA0, 0x9F, 0xED, 0xEF, 0xF0, 0x90, 0x8F, 0xF4, 0xF5, 0xFF}; // lead, continuation and impossible bytes
            for (int i = 0; i < b.length; i++) b[i] = (byte) (rnd.nextInt(3) == 0 ? rnd.nextInt(256) : picks[rnd.nextInt(picks.length)]); // mostly tricky bytes
            if (new String(b, StandardCharsets.UTF_8).equals(myDecode(b))) pass[3]++; } // compare
        for (int t = 0; t < 500; t++) {                        // check 4: ByteBuffer position/limit/mark rules
            int cap = rnd.nextInt(6); ByteBuffer real = ByteBuffer.allocate(cap); MyBuf mine = new MyBuf(cap); boolean ok = true; // a pair
            for (int op = 0; op < 15; op++) { int k = rnd.nextInt(9); String a, b; // a random call
                if (k == 0) { a = run(() -> real.put((byte) 1)); b = mine.put(); } else if (k == 1) { a = run(real::get); b = mine.get(); } else if (k == 2) { real.flip(); mine.flip(); a = b = "ok"; } // put, get, flip
                else if (k == 3) { real.clear(); mine.clear(); a = b = "ok"; } else if (k == 4) { real.rewind(); mine.rewind(); a = b = "ok"; } else if (k == 5) { real.compact(); mine.compact(); a = b = "ok"; } // clear, rewind, compact
                else if (k == 6) { real.mark(); mine.markIt(); a = b = "ok"; } else if (k == 7) { a = run(real::reset); b = mine.reset(); } else { int l = rnd.nextInt(cap + 2) - (rnd.nextInt(5) == 0 ? 1 : 0); a = run(() -> real.limit(l)); b = mine.limit(l); } // mark, reset, limit
                ok &= a.equals(b) && (real.position() + "/" + real.limit() + "/" + real.capacity()).equals(mine.state()); } // same result and numbers
            if (ok) pass[4]++; }                                // all 15 steps agreed
        for (int t = 0; t < 500; t++) {                        // check 5: Path.normalize
            boolean abs = rnd.nextBoolean(); List<String> parts = new ArrayList<>(); for (int i = 0, n = 1 + rnd.nextInt(7); i < n; i++) parts.add(new String[]{"a", "b", "c", ".", "..", ".."}[rnd.nextInt(6)]); // random names
            Path p = abs ? Path.of("/", parts.toArray(new String[0])) : Path.of(parts.get(0), parts.subList(1, parts.size()).toArray(new String[0])); // the real Path
            if (p.normalize().toString().equals(myNormalize(abs, parts))) pass[5]++; } // compare
        for (int t = 0; t < 500; t++) {                        // check 6: DataOutputStream.writeUTF (modified UTF-8)
            StringBuilder sb = new StringBuilder(); for (int i = 0, n = rnd.nextInt(10); i < n; i++) { int k = rnd.nextInt(4); sb.append(k == 0 ? (char) 0 : k == 1 ? (char) rnd.nextInt(0x80) : k == 2 ? (char) (0x80 + rnd.nextInt(0x780)) : (char) (0x800 + rnd.nextInt(0xF7FF))); } // NUL, ASCII, 2-byte, 3-byte (incl. surrogates)
            ByteArrayOutputStream bo = new ByteArrayOutputStream(); new DataOutputStream(bo).writeUTF(sb.toString()); // the real bytes
            if (Arrays.equals(bo.toByteArray(), myWriteUTF(sb.toString()))) pass[6]++; } // compare
        String[] names = {"", "BufferedReader.readLine (\\n, \\r, \\r\\n; tiny buffers)", "String.getBytes(UTF_8) (all ranges, lone surrogates)", "new String(bytes, UTF_8) on broken bytes", "ByteBuffer position/limit/mark rules", "Path.normalize", "DataOutputStream.writeUTF (modified UTF-8)"}; // labels
        int total = 0; for (int c = 1; c <= 6; c++) { System.out.println("check " + c + " " + names[c] + ": " + pass[c] + "/500"); total += pass[c]; } // results
        System.out.println("all checks: " + total + "/3000");  // total
    }
    interface Call { Object call() throws Exception; }         // a call that may throw
    static String run(Call c) { try { c.call(); return "ok"; } catch (Exception e) { return e.getClass().getSimpleName(); } } // "ok" or the exception name
}
```
```text
check 1 BufferedReader.readLine (\n, \r, \r\n; tiny buffers): 500/500
check 2 String.getBytes(UTF_8) (all ranges, lone surrogates): 500/500
check 3 new String(bytes, UTF_8) on broken bytes: 500/500
check 4 ByteBuffer position/limit/mark rules: 500/500
check 5 Path.normalize: 500/500
check 6 DataOutputStream.writeUTF (modified UTF-8): 500/500
all checks: 3000/3000
```
| Built-in | The plain code inside | Time | Extra space |
|---|---|---|---|
| `BufferedReader.readLine()` | collect chars until `\n` or `\r`; after `\r`, skip one `\n` (remembered even across buffer refills); the last piece counts even without an ending | O(line length) | one String per line |
| `String.getBytes(UTF_8)` | 1 to 4 bytes per code point by its size; a surrogate pair is one code point; a lone surrogate becomes `?` | O(n) | O(bytes) |
| `new String(bytes, UTF_8)` | read a lead byte, take valid continuation bytes; a broken piece becomes one U+FFFD (the JDK lets an `ED` lead take any second byte, then rejects the surrogate) | O(n) | O(chars) |
| `ByteBuffer` | four numbers: mark ≤ position ≤ limit ≤ capacity; `flip` = (limit = position, position = 0), `compact` keeps the unread bytes, `clear` erases nothing | O(1), `compact` O(remaining) | the array |
| `Path.normalize()` | a stack of names: skip `.`, let `..` pop a name; a leading `..` stays in a relative path and vanishes at the root | O(names) | O(names) |
| `DataOutputStream.writeUTF` | modified UTF-8: NUL and U+0080–U+07FF take 2 bytes, everything else 3 (surrogates one by one), after a 2-byte length | O(n) | O(bytes); throws `UTFDataFormatException` above 65,535 bytes |

**Worth remembering:** "UTF-8" in Java means three slightly different things: strict in `Files`, lenient in `new String`, and *modified* in `writeUTF`/class files. Knowing which one you are using explains most encoding surprises.

## 16. Practice tasks (LeetCode-style and coding exercises)
> **In one line:** exercises that turn the I/O API into muscle memory.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

1. Write `tail -n N file` with `RandomAccessFile` that reads backwards in 4 KB blocks (not byte by byte), and test it on a file without a final newline.
2. Write `tail -f` that survives rotation: poll every second, compare the size and `fileKey()`, re-open when the file changes.
3. Copy a 1 GB file four ways (byte by byte buffered, 8 KB array, `Files.copy`, `FileChannel.transferTo`) and time them.
4. Parse a WildFly `server.log` into entries (timestamp, level, category, thread, message, stack trace) and print the top 5 exception classes.
5. LeetCode 157/158 (Read N Characters Given read4): exactly the "partial read" loop of section 7.
6. The [Day 50 practice set](day-50-practice-problems.md): 10 problems on buffering, decoding, ByteBuffers, log entries, tailing and chunking.

## 17. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- **Streams:** bytes (`InputStream`/`OutputStream`) vs chars (`Reader`/`Writer`); bridge with `InputStreamReader(in, UTF_8)`; decorators stack; close the outermost.
- **Charsets:** name them; UTF-8 default since Java 18; `Files.*` decodes strictly (MalformedInputException), `InputStreamReader` replaces with �; `Ã©` = UTF-8 read as Latin-1.
- **Buffering:** 8,192-element buffers turn many system calls into few (more than 10× in section 10); flush/close writers or lose data.
- **try-with-resources:** reverse close order, suppressed exceptions, also for `Files.lines/list/walk`.
- **Files:** `readString`/`readAllLines` small files only; `newBufferedReader`/`lines` for big ones; `write`, `copy(REPLACE_EXISTING)`, `move(ATOMIC_MOVE)`, `delete` vs `deleteIfExists`; temp + atomic move.
- **NIO:** channels + ByteBuffer (position, limit, capacity; `flip`, `compact`, `clear`); memory mapping; selectors for servers.
- **Big logs:** stream, filter early, group multi-line entries, seek for the tail, handle rotation and `.gz`, split by byte ranges for parallelism.

---

**Next:** [Day 50 practice problems](day-50-practice-problems.md), then [Day 51: SOLID and design patterns](day-51-solid-design-patterns.md).
