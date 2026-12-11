# Backend Day 110: How `ZipOutputStream`, `ZipInputStream` and `ZipFile` Work Inside (a ZIP file is a row of entries, each a **local header**, the stored or DEFLATE-compressed bytes and sometimes a **data descriptor**, followed by a **central directory** with one header per entry and its offset, and an **end record** that says where the directory starts; **ZIP64** records take over when counts or offsets don't fit in 16 or 32 bits)

**Goal:**
- Read a ZIP file by hand: the 30-byte local header, the data, the data descriptor, the 46-byte central header, the 22-byte end-of-central-directory record, and the ZIP64 end record and locator.
- Know why a reader starts **from the end** (the end record, then the central directory) and why `ZipFile` and `ZipInputStream` can see **different files** in the same archive.
- Know what `ZipOutputStream` writes: data descriptors for deflated entries, sizes and CRC up front for stored ones, the UTF-8 flag, MS-DOS times with 2-second resolution.
- Know the security traps: zip slip (`../` in names), entries hidden from one reader, CRCs not checked, decompression bombs.
- Know the costs on this box: about 2.5–3.4 µs per stored entry and 9.9–13.1 µs per deflated 1 KiB entry when writing, 3.2–4.0 ms to open a 70,000-entry archive with `ZipFile`, and 58–92 µs versus 18.5–23.1 ms to reach the last of 5,000 entries by name versus by scanning.
- Ready for: "What is inside a .zip/.jar file?", "Why can a ZIP be appended to?", "ZipFile or ZipInputStream?", "What is zip slip?", "What does ZIP64 change?", "Why are times in a ZIP off by a second?".

**Run:** `javac ZipLab.java && java ZipLab` on JDK 21 (about 3 s: one small archive dumped field by field, 9 archives read by my reader, by `ZipFile` and by `ZipInputStream`, a corrupted archive, an archive that two readers see differently, a zip-slip check and 9 planted reader bugs). `java ZipLab DIR` writes the archives and listings to DIR for `xcheck.py`, and `java ZipLab read FILE` lists one file with my reader. The timed part uses the lab's classes: `javac ZipLab.java ZipTimed.java && java ZipTimed` (a few seconds).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- **The source of the format:** PKWARE's APPNOTE.TXT specification, written here **from my knowledge of it, without opening it on this run**. What makes the layout trustworthy here: my reader, written from that layout, reads every one of the 110,023 entries `ZipOutputStream` and my writer produced, exactly as `ZipFile` and `ZipInputStream` do; Python's `zipfile` agrees with every field; and my reader reads the archives Python wrote, including ZIP64 and data descriptors.
- `ZipLab` printed the same output on 6 runs (md5 `03f978e3`), and the pasted output is a 7th.
- **Checks inside the lab:** for each of 9 archives (5 kinds written by `ZipOutputStream`: plain, with comments, with Unicode names, at levels 0, 1 and 9, with 40,000 and 70,000 entries; one written by my own writer with padding in the local headers only): my reader's names, methods, contents, times and archive comment must equal what was written; `ZipFile` must report the same name, CRC, sizes, method, time and bytes for every entry; `ZipInputStream` the same names and bytes. A copy of the first archive with one byte flipped must be rejected. **9 planted reader bugs** must each break at least one archive.
- **Checked by a separate program:** `xcheck.py` reads every archive with Python's `zipfile` and with its own parser (`struct`, a different language and code), compares every field and offset with the lab's listing, has Python write three archives (mixed methods and a comment, 70,000 entries, streamed with data descriptors) for the lab's reader, and re-implements the 9 planted bugs to check that each breaks the same archives (section 3).
- `ZipTimed`'s numbers are ranges over 7 runs (6 plus the one pasted).
- **What I changed after a run:** nothing; the lab, `xcheck.py` and the timed program passed on their first runs. What `ZipOutputStream` writes (flags, versions, data descriptors) and how `ZipFile` treats a corrupted stored entry are what these runs showed, not things I assumed.

**What you'll be able to do after this:**
- Draw a ZIP file's layout from memory and find any entry's bytes with a hex viewer.
- Write a small ZIP reader and writer (the lab's reader is about 60 lines, its writer about 25).
- Pick `ZipFile` or `ZipInputStream` deliberately, and unpack untrusted archives safely.

---

## 1. Simple explanation
A ZIP file is like a **filing cabinet with the index card at the back**:

```text
[local header 1][data 1][descriptor 1] [local header 2][data 2] ... [central header 1][central header 2] ... [end record]
 ^ offset 0                              ^ offset 66                  ^ central directory            ^ last 22+ bytes
```

1. **Each entry** is written as it comes: a **local header** (signature `PK\3\4`, version, flags, method, time, date, CRC-32, compressed and uncompressed size, the name), then the bytes: **stored** (method 0, as they are) or **deflated** (method 8, raw DEFLATE from [Backend Day 109](day-109-how-deflater-and-inflater-work-inside.md), no zlib header).
2. **If the writer doesn't know the sizes and CRC yet** (it is streaming), it sets flag bit 3, writes zeros in the local header and puts a **data descriptor** after the data: optional signature `PK\7\8`, CRC, compressed size, size. `ZipOutputStream` does exactly this for deflated entries; in the trace, `hello.txt`'s local header says `crc 00000000, sizes 0/0`.
3. **At the end** comes the **central directory**: one header per entry (signature `PK\1\2`) with the real CRC and sizes, the name again, an optional comment, and the **offset of its local header**. Then the **end record** (`PK\5\6`): the number of entries, the directory's size and offset, and an archive comment of up to 65,535 bytes.
4. **A reader starts at the end:** it searches backwards for `PK\5\6` (the comment makes the record's position variable), reads the directory, and jumps to each local header. That is why `ZipFile` can open a 70,000-entry archive in milliseconds and read any entry without touching the others, why you can **append** to a ZIP (write new entries over the old directory and a new directory after them), and why a self-extracting `.exe` or a JAR with a shell script in front still works (offsets in the directory are what count).
5. **ZIP64:** 16-bit counts and 32-bit sizes and offsets top out at 65,535 entries and 4 GiB. When they overflow, the writer puts `0xFFFF` / `0xFFFFFFFF` in the old fields and adds a **ZIP64 end record** (`PK\6\6`, 64-bit counts and offsets) and a **locator** (`PK\6\7`, 20 bytes just before the end record, pointing at it); sizes over 4 GiB go into a ZIP64 extra field (id `0x0001`) in the headers. In the lab, 40,000 entries didn't need it; 70,000 did, and `ZipOutputStream` wrote it.
6. **Times are MS-DOS times:** 16 bits of time (hour 5 bits, minute 6, **seconds / 2** in 5) and 16 bits of date (year − 1980 in 7 bits, month 4, day 5): two-second resolution, local time without a zone, years 1980–2107. The trace's 10:30:15 was stored as 10:30:14. (Writers can add an "extended timestamp" extra field with Unix seconds; the JDK uses one when a time doesn't fit, as I know it.)
7. **Names** are bytes; flag bit 11 says they are UTF-8. `ZipOutputStream` set it on **every** entry in these runs, even ASCII ones; old tools wrote names in the PC code page 437, which is why non-ASCII names from old archives come out garbled.

**Two readers, two views.** `ZipFile` believes the central directory; `ZipInputStream` reads local headers from the front and never looks at the directory (it can't: it reads a stream). An archive can make them disagree: in section 3 of the lab, an entry with a local header but no central header is invisible to `ZipFile` and visible to `ZipInputStream`. Attacks on signature checks and scanners have used exactly this kind of mismatch, as I know the history (Android's "Master Key" bugs in 2013 were about two parsers disagreeing).

## 2. Key definitions
| Term | Meaning |
|---|---|
| **Local file header** | 30 bytes + name + extra, before each entry's data: `PK\3\4`, version needed, flags, method, time, date, CRC-32, compressed size, size, name length, extra length |
| **Data descriptor** | After the data when flag bit 3 is set: optional `PK\7\8`, CRC-32, compressed size, size (8-byte sizes in ZIP64) |
| **Central directory header** | 46 bytes + name + extra + comment: `PK\1\2`, version made by, the same fields as the local header, comment length, disk number, attributes, **offset of the local header** |
| **End of central directory (EOCD)** | 22 bytes + comment: `PK\5\6`, disk numbers, entry counts, directory size and offset, comment length |
| **ZIP64 end record / locator** | `PK\6\6` with 64-bit counts and offsets; `PK\6\7`, 20 bytes just before the EOCD, gives its offset |
| **Extra field** | A list of (id, length, data) blocks in a header: ZIP64 sizes (`0x0001`), extended timestamps, Unix owners, alignment padding; local and central extras may differ |
| **Method** | 0 = stored, 8 = deflated (others exist: 12 bzip2, 93 zstd, 99 AES; the JDK reads only 0 and 8) |
| **General-purpose flags** | Bit 0 encrypted, bit 3 data descriptor, bit 11 UTF-8 names |
| **MS-DOS date/time** | Two 16-bit fields, 2-second resolution, local time, 1980–2107 |
| **Zip slip** | An entry name like `../../etc/x` that escapes the destination folder when unpacked naively |

## 3. The program: a ZIP reader and writer checked against `java.util.zip` and Python
> **In one line:** my reader (end record, ZIP64, central directory, local headers, stored and deflated data, CRC, DOS time) reads every archive exactly as `ZipFile` and `ZipInputStream` do, and each of 9 classic reader bugs breaks between 1 and 9 of the 10 archives.
>
> **Picture:** a librarian who walks to the back of the cabinet first, reads the index cards, then opens only the drawers she needs.

```java
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.*;
import java.util.zip.*;
import static java.nio.charset.StandardCharsets.*;

// How ZipOutputStream, ZipInputStream and ZipFile work inside: the ZIP container. Each entry is a local header, the
// (stored or DEFLATE-compressed) bytes and sometimes a data descriptor; at the end come the central directory (one header
// per entry, with its offset) and the end-of-central-directory record, plus ZIP64 records when counts or offsets overflow.
public class ZipLab {
    enum Bug { NONE, EOCD_AT_END_ONLY, IGNORE_ZIP64, SIGNED_U16, NAME_LATIN1, CENTRAL_EXTRA_LEN, METHOD_IGNORED, SIZES_FROM_LOCAL,
               CRC_NOT_CHECKED, DOS_SECONDS_NOT_DOUBLED }
    static Bug bug = Bug.NONE;

    // ---------- little-endian reading ----------
    static int u16(byte[] b, int o) { int v = (b[o] & 0xff) | (b[o + 1] & 0xff) << 8; return bug == Bug.SIGNED_U16 ? (short) v : v; }
    static long u32(byte[] b, int o) { return (b[o] & 0xffL) | (b[o + 1] & 0xffL) << 8 | (b[o + 2] & 0xffL) << 16 | (b[o + 3] & 0xffL) << 24; }
    static long u64(byte[] b, int o) { return u32(b, o) | u32(b, o + 4) << 32; }
    static final class ZipError extends Exception { ZipError(String m) { super(m); } }

    // ---------- my reader: from the end, like ZipFile ----------
    record Entry(String name, int flags, int method, long crc, long csize, long size, LocalDateTime time, long localOff, long dataOff, int localExtra, int centralExtra, byte[] data) {}
    record Archive(List<Entry> entries, boolean zip64, String comment, long eocdOff, long cdOff) {}

    static LocalDateTime dos(int time, int date) {
        int sec = (time & 31) * (bug == Bug.DOS_SECONDS_NOT_DOUBLED ? 1 : 2);
        return LocalDateTime.of(1980 + (date >> 9 & 127), date >> 5 & 15, date & 31, time >> 11 & 31, time >> 5 & 63, sec);
    }
    static Archive read(byte[] z) throws ZipError {
        int last = z.length - 22, e = -1;
        if (last < 0) throw new ZipError("shorter than an end record");
        int lowest = bug == Bug.EOCD_AT_END_ONLY ? last : Math.max(0, last - 65535);       // the comment can be up to 65,535 bytes
        for (int i = last; i >= lowest; i--) if (u32(z, i) == 0x06054b50L) { e = i; break; }
        if (e < 0) throw new ZipError("no end of central directory record");
        long count = u16(z, e + 10), cdSize = u32(z, e + 12), cdOff = u32(z, e + 16); int clen = u16(z, e + 20);
        String comment = new String(z, e + 22, Math.min(clen, z.length - e - 22), UTF_8);
        boolean z64 = false;
        if (bug != Bug.IGNORE_ZIP64 && (count == 0xFFFF || cdSize == 0xFFFFFFFFL || cdOff == 0xFFFFFFFFL) && e >= 20 && u32(z, e - 20) == 0x07064b50L) {
            int r = (int) u64(z, e - 20 + 8);                                                // the ZIP64 locator points at the ZIP64 end record
            if (u32(z, r) != 0x06064b50L) throw new ZipError("bad ZIP64 end record");
            count = u64(z, r + 32); cdSize = u64(z, r + 40); cdOff = u64(z, r + 48); z64 = true;
        }
        List<Entry> out = new ArrayList<>(); int p = (int) cdOff;
        for (long k = 0; k < count; k++) {
            if (u32(z, p) != 0x02014b50L) throw new ZipError("bad central header at " + p);
            int flags = u16(z, p + 8), method = u16(z, p + 10), time = u16(z, p + 12), date = u16(z, p + 14);
            long crc = u32(z, p + 16), csize = u32(z, p + 20), size = u32(z, p + 24);
            int nlen = u16(z, p + 28), xlen = u16(z, p + 30), cmlen = u16(z, p + 32); long loc = u32(z, p + 42);
            String name = new String(z, p + 46, nlen, bug == Bug.NAME_LATIN1 ? ISO_8859_1 : UTF_8);
            int L = (int) loc;
            if (u32(z, L) != 0x04034b50L) throw new ZipError("bad local header for " + name);
            int lnlen = u16(z, L + 26), lxlen = u16(z, L + 28);
            long dataOff = L + 30 + lnlen + (bug == Bug.CENTRAL_EXTRA_LEN ? xlen : lxlen);   // the two extra fields may differ
            if (bug == Bug.SIZES_FROM_LOCAL) { csize = u32(z, L + 18); size = u32(z, L + 22); }
            byte[] data = extract(z, (int) dataOff, csize, size, method, name);
            if (bug != Bug.CRC_NOT_CHECKED) { CRC32 c = new CRC32(); c.update(data); if (c.getValue() != crc) throw new ZipError("CRC mismatch in " + name); }
            out.add(new Entry(name, flags, method, crc, csize, size, dos(time, date), loc, dataOff, lxlen, xlen, data));
            p += 46 + nlen + xlen + cmlen;
        }
        return new Archive(out, z64, comment, e, cdOff);
    }
    static byte[] extract(byte[] z, int off, long csize, long size, int method, String name) throws ZipError {
        if (method == 0 && bug != Bug.METHOD_IGNORED) {
            if (csize != size) throw new ZipError("stored entry with different sizes: " + name);
            return Arrays.copyOfRange(z, off, (int) (off + csize));
        }
        if (method != 8 && bug != Bug.METHOD_IGNORED) throw new ZipError("unsupported method " + method);
        Inflater inf = new Inflater(true);                                                    // raw DEFLATE: no zlib header
        try {
            inf.setInput(z, off, (int) Math.min(csize + 1, z.length - off));                  // one spare byte, as ZipFile gives
            byte[] out = new byte[(int) size]; int n = 0;
            while (n < out.length && !inf.finished()) { int k = inf.inflate(out, n, out.length - n); if (k == 0 && (inf.needsInput() || inf.needsDictionary())) break; n += k; }
            if (n != size || (size > 0 && !inf.finished() && inf.inflate(new byte[1]) != 0)) throw new ZipError("bad compressed data in " + name);
            if (size == 0 && !inf.finished() && inf.inflate(new byte[1]) != 0) throw new ZipError("bad compressed data in " + name);
            return out;
        } catch (DataFormatException ex) { throw new ZipError("bad compressed data in " + name); }
        finally { inf.end(); }
    }

    // ---------- writing: with ZipOutputStream, and by hand ----------
    record Src(String name, byte[] data, int method, String comment, LocalDateTime time) {}
    static byte[] jdkZip(List<Src> es, String comment, int level) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        try (ZipOutputStream zo = new ZipOutputStream(bo)) {
            zo.setLevel(level); if (comment != null) zo.setComment(comment);
            for (Src s : es) {
                ZipEntry e = new ZipEntry(s.name); e.setTimeLocal(s.time); if (s.comment != null) e.setComment(s.comment);
                if (s.method == 0) { e.setMethod(ZipEntry.STORED); e.setSize(s.data.length); e.setCompressedSize(s.data.length); e.setCrc(crc(s.data)); }
                zo.putNextEntry(e); zo.write(s.data); zo.closeEntry();
            }
        }
        return bo.toByteArray();
    }
    static long crc(byte[] d) { CRC32 c = new CRC32(); c.update(d); return c.getValue(); }
    static final class Out extends ByteArrayOutputStream {
        void u16(int v) { write(v & 0xff); write(v >> 8 & 0xff); }
        void u32(long v) { u16((int) (v & 0xffff)); u16((int) (v >>> 16 & 0xffff)); }
        void bytes(byte[] b) { write(b, 0, b.length); }
    }
    static int dosTime(LocalDateTime t) { return t.getHour() << 11 | t.getMinute() << 5 | t.getSecond() / 2; }
    static int dosDate(LocalDateTime t) { return (t.getYear() - 1980) << 9 | t.getMonthValue() << 5 | t.getDayOfMonth(); }
    static byte[] deflateRaw(byte[] d) {
        Deflater df = new Deflater(6, true); df.setInput(d); df.finish(); ByteArrayOutputStream bo = new ByteArrayOutputStream(); byte[] buf = new byte[8192];
        while (!df.finished()) bo.write(buf, 0, df.deflate(buf)); df.end(); return bo.toByteArray();
    }
    // sizes known up front (no data descriptor); 'pad' bytes of extra field in each local header only; 'hidden' entries get a
    // local header and data but no central header
    static byte[] myZip(List<Src> es, String comment, int pad, Set<String> hidden) {
        Out o = new Out(); Out cd = new Out(); int n = 0;
        for (Src s : es) {
            byte[] name = s.name.getBytes(UTF_8), body = s.method == 0 ? s.data : deflateRaw(s.data); long off = o.size(), c = crc(s.data);
            o.u32(0x04034b50L); o.u16(20); o.u16(0x0800); o.u16(s.method); o.u16(dosTime(s.time)); o.u16(dosDate(s.time));
            o.u32(c); o.u32(body.length); o.u32(s.data.length); o.u16(name.length); o.u16(pad); o.bytes(name);
            if (pad > 0) { o.u16(0xD935); o.u16(pad - 4); o.bytes(new byte[pad - 4]); }          // an alignment-style padding field
            o.bytes(body);
            if (hidden.contains(s.name)) continue;
            byte[] cm = s.comment == null ? new byte[0] : s.comment.getBytes(UTF_8);
            cd.u32(0x02014b50L); cd.u16(20); cd.u16(20); cd.u16(0x0800); cd.u16(s.method); cd.u16(dosTime(s.time)); cd.u16(dosDate(s.time));
            cd.u32(c); cd.u32(body.length); cd.u32(s.data.length); cd.u16(name.length); cd.u16(0); cd.u16(cm.length);
            cd.u16(0); cd.u16(0); cd.u32(0); cd.u32(off); cd.bytes(name); cd.bytes(cm); n++;
        }
        long cdOff = o.size(); byte[] cdb = cd.toByteArray(); o.bytes(cdb); byte[] cm = comment == null ? new byte[0] : comment.getBytes(UTF_8);
        o.u32(0x06054b50L); o.u16(0); o.u16(0); o.u16(n); o.u16(n); o.u32(cdb.length); o.u32(cdOff); o.u16(cm.length); o.bytes(cm);
        return o.toByteArray();
    }

    // ---------- the corpus ----------
    record Case(String label, byte[] zip, List<Src> expect, boolean reject, String archiveComment) {}
    static final LocalDateTime T0 = LocalDateTime.of(2026, 12, 8, 10, 30, 15);
    static Src src(String name, byte[] d, int method, String comment, int k) { return new Src(name, d, method, comment, T0.plusSeconds(37L * k)); }
    static byte[] text(int n, long seed) {
        String[] w = {"the", "zip", "central", "directory", "entry", "header", "local", "data", "of", "and", "a", "file", "is", "to", "in"};
        Random r = new Random(seed); StringBuilder sb = new StringBuilder();
        while (sb.length() < n) sb.append(w[r.nextInt(w.length)]).append(r.nextInt(12) == 0 ? ".\n" : " ");
        return sb.substring(0, n).getBytes(UTF_8);
    }
    static byte[] rnd(int n, long seed) { byte[] b = new byte[n]; new Random(seed).nextBytes(b); return b; }
    static List<Case> corpus() throws IOException {
        List<Case> cs = new ArrayList<>();
        List<Src> basic = List.of(src("hello.txt", "hello hello hello\n".getBytes(UTF_8), 8, null, 0), src("notes/", new byte[0], 8, null, 1),
            src("notes/empty.txt", new byte[0], 8, null, 2), src("stored.bin", rnd(300, 1), 0, null, 3), src("text.txt", text(20_000, 2), 8, null, 4));
        cs.add(new Case("basic (ZipOutputStream)", jdkZip(basic, null, -1), basic, false, ""));
        List<Src> com = List.of(src("readme.txt", text(500, 3), 8, "the readme", 5), src("data.bin", rnd(1000, 4), 0, "raw bytes", 6));
        cs.add(new Case("with comments (ZipOutputStream)", jdkZip(com, "built by ZipLab on JDK 21", -1), com, false, "built by ZipLab on JDK 21"));
        List<Src> uni = List.of(src("naïve café.txt", text(300, 5), 8, null, 7), src("日本語/メモ.txt", text(300, 6), 8, null, 8), src("emoji-🙂.txt", "🙂\n".getBytes(UTF_8), 0, null, 9));
        cs.add(new Case("unicode names (ZipOutputStream)", jdkZip(uni, null, -1), uni, false, ""));
        List<Src> mix = List.of(src("text.txt", text(50_000, 7), 8, null, 10), src("random.bin", rnd(20_000, 8), 8, null, 11), src("zeros.bin", new byte[100_000], 8, null, 12));
        for (int lv : new int[] {0, 1, 9}) cs.add(new Case("level " + lv + " (ZipOutputStream)", jdkZip(mix, null, lv), mix, false, ""));
        for (int n : new int[] {40_000, 70_000}) {
            List<Src> many = new ArrayList<>(); for (int i = 0; i < n; i++) many.add(new Src(String.format("f%05d", i), new byte[0], 0, null, T0));
            cs.add(new Case(String.format("%,d empty entries (ZipOutputStream)", n), jdkZip(many, null, -1), many, false, ""));
        }
        List<Src> mine = List.of(src("a.txt", text(2_000, 9), 8, null, 13), src("b.bin", rnd(500, 10), 0, "stored", 14), src("ü/ß.txt", text(100, 11), 8, null, 15), src("empty", new byte[0], 0, null, 16));
        cs.add(new Case("my writer (12 bytes of local padding)", myZip(mine, "hand-made", 12, Set.of()), mine, false, "hand-made"));
        byte[] bad = cs.get(0).zip.clone(); Archive a; try { a = read(bad); } catch (ZipError ex) { throw new IOException(ex); }
        for (Entry e : a.entries) if (e.name.equals("stored.bin")) bad[(int) e.dataOff + 100] ^= 0x10;
        cs.add(new Case("basic with one byte of stored.bin flipped", bad, basic, true, ""));
        return cs;
    }
    static LocalDateTime even(LocalDateTime t) { return t.withSecond(t.getSecond() / 2 * 2); }
    static boolean matches(Archive a, Case c) {
        if (a.entries.size() != c.expect.size() || !a.comment.equals(c.archiveComment)) return false;
        for (int i = 0; i < a.entries.size(); i++) {
            Entry e = a.entries.get(i); Src s = c.expect.get(i);
            if (!e.name.equals(s.name) || e.method != s.method || !Arrays.equals(e.data, s.data) || !e.time.equals(even(s.time))) return false;
        }
        return true;
    }
    static boolean ok(Case c) { try { Archive a = read(c.zip); return !c.reject && matches(a, c); } catch (ZipError | RuntimeException ex) { return c.reject; } }

    // ---------- what the JDK readers say ----------
    static String zipFileView(byte[] z, Archive mine) throws IOException {
        Path f = Files.createTempFile("ziplab", ".zip"); Files.write(f, z);
        try (ZipFile zf = new ZipFile(f.toFile())) {
            List<? extends ZipEntry> es = Collections.list(zf.entries());
            if (es.size() != mine.entries.size()) return "count " + es.size();
            for (int i = 0; i < es.size(); i++) {
                ZipEntry e = es.get(i); Entry m = mine.entries.get(i);
                byte[] d; try (InputStream in = zf.getInputStream(e)) { d = in.readAllBytes(); }
                if (!e.getName().equals(m.name) || e.getCrc() != m.crc || e.getSize() != m.size || e.getCompressedSize() != m.csize || e.getMethod() != m.method
                    || !e.getTimeLocal().equals(m.time) || !Arrays.equals(d, m.data)) return "differs at " + e.getName();
            }
            return "agrees";
        } finally { Files.delete(f); }
    }
    static List<String> streamNames(byte[] z, List<byte[]> datas) throws IOException {
        List<String> names = new ArrayList<>();
        try (ZipInputStream zi = new ZipInputStream(new ByteArrayInputStream(z))) {
            for (ZipEntry e; (e = zi.getNextEntry()) != null; ) { names.add(e.getName()); byte[] d = zi.readAllBytes(); if (datas != null) datas.add(d); }
        }
        return names;
    }
    static String streamView(byte[] z, Archive mine) {
        try {
            List<byte[]> ds = new ArrayList<>(); List<String> ns = streamNames(z, ds);
            if (ns.size() != mine.entries.size()) return "count " + ns.size();
            for (int i = 0; i < ns.size(); i++) if (!ns.get(i).equals(mine.entries.get(i).name) || !Arrays.equals(ds.get(i), mine.entries.get(i).data)) return "differs at " + ns.get(i);
            return "agrees";
        } catch (IOException ex) { return "throws " + ex.getMessage(); }
    }

    // ---------- 1. the trace ----------
    static String hex(byte[] z, int o, int n) { StringBuilder sb = new StringBuilder(); for (int i = 0; i < n; i++) sb.append(String.format("%02x ", z[o + i])); return sb.toString().trim(); }
    static void trace() throws IOException {
        List<Src> es = List.of(new Src("hello.txt", "hello hello hello\n".getBytes(UTF_8), 8, null, T0), new Src("s.txt", "hi\n".getBytes(UTF_8), 0, null, T0));
        byte[] z = jdkZip(es, "c", -1);
        System.out.printf("1. A ZipOutputStream archive with hello.txt (deflated, 18 bytes) and s.txt (stored, 3 bytes), archive comment \"c\": %d bytes%n", z.length);
        int p = 0;
        for (int k = 0; k < 2; k++) {
            int flags = u16(z, p + 6), method = u16(z, p + 8), nlen = u16(z, p + 26), xlen = u16(z, p + 28);
            System.out.printf("   %04x local header  %s | version %d, flags 0x%04x, method %d, time 0x%04x, date 0x%04x, crc %08x, sizes %d/%d, name %d bytes, extra %d bytes: %s%n",
                p, hex(z, p, 4), u16(z, p + 4), flags, method, u16(z, p + 10), u16(z, p + 12), u32(z, p + 14), u32(z, p + 18), u32(z, p + 22), nlen, xlen, new String(z, p + 30, nlen, UTF_8));
            int d = p + 30 + nlen + xlen; Archive a; try { a = read(z); } catch (ZipError ex) { throw new IOException(ex); }
            Entry e = a.entries.get(k);
            System.out.printf("   %04x data          %d bytes: %s%n", d, e.csize, hex(z, d, (int) e.csize));
            p = d + (int) e.csize;
            if ((flags & 8) != 0) {
                boolean sig = u32(z, p) == 0x08074b50L; int q = sig ? p + 4 : p;
                System.out.printf("   %04x data descriptor %s| crc %08x, compressed %d, size %d%n", p, sig ? "(signature 50 4b 07 08) " : "", u32(z, q), u32(z, q + 4), u32(z, q + 8));
                p = q + 12;
            }
        }
        for (int k = 0; k < 2; k++) {
            int nlen = u16(z, p + 28), xlen = u16(z, p + 30), cm = u16(z, p + 32);
            System.out.printf("   %04x central header %s | made by 0x%04x, needs %d, flags 0x%04x, method %d, crc %08x, sizes %d/%d, extra %d, comment %d, local header at %d: %s%n",
                p, hex(z, p, 4), u16(z, p + 4), u16(z, p + 6), u16(z, p + 8), u16(z, p + 10), u32(z, p + 16), u32(z, p + 20), u32(z, p + 24), xlen, cm, u32(z, p + 42), new String(z, p + 46, nlen, UTF_8));
            p += 46 + nlen + xlen + cm;
        }
        System.out.printf("   %04x end record     %s | entries %d, central directory %d bytes at %d, comment %d byte(s): \"%s\"%n", p, hex(z, p, 4), u16(z, p + 10), u32(z, p + 12), u32(z, p + 16), u16(z, p + 20), new String(z, p + 22, u16(z, p + 20), UTF_8));
        System.out.printf("   time 0x%04x = %02d:%02d:%02d (seconds stored halved); date 0x%04x = %d-%02d-%02d; the entry was set to %s%n", dosTime(T0), dosTime(T0) >> 11, dosTime(T0) >> 5 & 63, (dosTime(T0) & 31) * 2,
            dosDate(T0), 1980 + (dosDate(T0) >> 9), dosDate(T0) >> 5 & 15, dosDate(T0) & 31, T0);
    }

    // ---------- main ----------
    static void listing(StringBuilder sb, String file, Archive a) throws Exception {
        sb.append("A ").append(file).append(' ').append(a.zip64 ? 1 : 0).append(' ').append(a.eocdOff).append(' ').append(a.cdOff).append('\n');
        MessageDigest md = MessageDigest.getInstance("MD5");
        for (Entry e : a.entries) sb.append("L ").append(HexFormat.of().formatHex(e.name.getBytes(UTF_8))).append(' ').append(e.flags).append(' ').append(e.method).append(' ').append(e.crc).append(' ').append(e.csize).append(' ')
            .append(e.size).append(' ').append(e.localOff).append(' ').append(e.dataOff).append(' ').append(e.time).append(' ').append(HexFormat.of().formatHex(md.digest(e.data))).append('\n');
    }
    public static void main(String[] args) throws Exception {
        if (args.length == 2 && args[0].equals("read")) {                  // java ZipLab read FILE: my reader's listing of one file
            StringBuilder sb = new StringBuilder();
            try { listing(sb, args[1], read(Files.readAllBytes(Path.of(args[1])))); } catch (ZipError ex) { sb.append("ERROR ").append(ex.getMessage()).append('\n'); }
            System.out.print(sb); return;
        }
        List<Case> cs = corpus();
        if (args.length == 1) {                                            // java ZipLab DIR: the corpus for xcheck.py
            Path dir = Path.of(args[0]); Files.createDirectories(dir); StringBuilder man = new StringBuilder(), lst = new StringBuilder(), bugs = new StringBuilder();
            MessageDigest md = MessageDigest.getInstance("MD5");
            for (int i = 0; i < cs.size(); i++) {
                Case c = cs.get(i); String f = String.format("%02d.zip", i); Files.write(dir.resolve(f), c.zip);
                man.append("A ").append(f).append(' ').append(c.reject ? 1 : 0).append(' ').append(HexFormat.of().formatHex(c.archiveComment.getBytes(UTF_8))).append('\n');
                for (Src s : c.expect) man.append("E ").append(HexFormat.of().formatHex(s.name.getBytes(UTF_8))).append(' ').append(s.method).append(' ').append(HexFormat.of().formatHex(md.digest(s.data))).append(' ').append(even(s.time)).append('\n');
                if (!c.reject) listing(lst, f, read(c.zip));
            }
            for (Bug b : Bug.values()) { bug = b; int broken = 0; for (Case c : cs) if (!ok(c)) broken++; bugs.append(b).append(' ').append(broken).append('\n'); }
            bug = Bug.NONE;
            Files.writeString(dir.resolve("manifest.txt"), man); Files.writeString(dir.resolve("java-listing.txt"), lst); Files.writeString(dir.resolve("bugs.txt"), bugs);
            return;
        }
        trace();
        System.out.println("2. Every archive read by my reader, by ZipFile and by ZipInputStream:");
        boolean pass = true;
        for (Case c : cs) {
            if (c.reject) continue;
            Archive a = read(c.zip); boolean me = matches(a, c); String zf = zipFileView(c.zip, a), zs = streamView(c.zip, a);
            int dd = 0, ext = 0, diffExtra = 0, utf = 0; for (Entry e : a.entries) { if ((e.flags & 8) != 0) dd++; if (e.localExtra > 0 || e.centralExtra > 0) ext++; if (e.localExtra != e.centralExtra) diffExtra++; if ((e.flags & 0x800) != 0) utf++; }
            System.out.printf("   %-38s %,9d bytes, %,6d entries, data descriptors %,6d, UTF-8 flag %,6d, extra fields %d (local != central %d), ZIP64 %s | mine = expected %s, ZipFile %s, ZipInputStream %s%n",
                c.label, c.zip.length, a.entries.size(), dd, utf, ext, diffExtra, a.zip64 ? "yes" : "no", me ? "yes" : "NO", zf, zs);
            if (!me || !zf.equals("agrees") || !zs.equals("agrees")) pass = false;
        }
        Case bad = cs.get(cs.size() - 1); String mine;
        try { read(bad.zip); mine = "accepted"; } catch (ZipError ex) { mine = "rejected (" + ex.getMessage() + ")"; }
        String zf; Path f = Files.createTempFile("ziplab", ".zip"); Files.write(f, bad.zip);
        try (ZipFile z = new ZipFile(f.toFile())) { byte[] d; try (InputStream in = z.getInputStream(z.getEntry("stored.bin"))) { d = in.readAllBytes(); } zf = "returned " + d.length + " bytes, " + (Arrays.equals(d, bad.expect.get(3).data) ? "the original" : "not the original"); }
        catch (IOException ex) { zf = "threw " + ex.getClass().getSimpleName() + ": " + ex.getMessage(); } finally { Files.delete(f); }
        String zs; try { streamNames(bad.zip, null); zs = "read it without complaint"; } catch (IOException ex) { zs = "threw " + ex.getClass().getSimpleName() + ": " + ex.getMessage(); }
        System.out.printf("   %s: mine %s; ZipFile's stream for stored.bin %s; ZipInputStream %s%n", bad.label, mine, zf, zs);
        if (!mine.startsWith("rejected")) pass = false;
        System.out.println("   checks: " + (pass ? "all pass" : "FAILED"));
        System.out.println("3. Two readers, two answers: a hand-made archive whose second entry has a local header but no central header:");
        List<Src> hs = List.of(src("invoice.pdf", text(200, 12), 8, null, 0), src("payload.sh", "echo hidden\n".getBytes(UTF_8), 0, null, 1));
        byte[] hz = myZip(hs, null, 0, Set.of("payload.sh")); List<String> zfn = new ArrayList<>();
        Path hf = Files.createTempFile("ziplab", ".zip"); Files.write(hf, hz);
        try (ZipFile z = new ZipFile(hf.toFile())) { for (ZipEntry e : Collections.list(z.entries())) zfn.add(e.getName()); } finally { Files.delete(hf); }
        System.out.printf("   ZipFile (central directory) sees %s; ZipInputStream (local headers, front to back) sees %s; my reader sees %s%n", zfn, streamNames(hz, null), read(hz).entries.stream().map(Entry::name).toList());
        System.out.println("4. Zip slip: is dest.resolve(name).normalize() still inside dest = /srv/out?");
        Path dest = Path.of("/srv/out");
        for (String n : new String[] {"a.txt", "dir/../b.txt", "../evil.txt", "dir/../../evil.txt", "/etc/cron.d/evil", "..\\evil.txt", "./ok/./c.txt"}) {
            Path t = dest.resolve(n).normalize();
            System.out.printf("   %-20s -> %-22s %s%n", n, t, t.startsWith(dest) ? "inside" : "OUTSIDE: reject");
        }
        System.out.println("5. Planted reader bugs (each must break at least one of the " + cs.size() + " archives, or accept the corrupted one):");
        int caught = 0; Bug[] bugs = Arrays.copyOfRange(Bug.values(), 1, Bug.values().length);
        for (Bug b : bugs) {
            bug = b; List<String> broken = new ArrayList<>(); for (int i = 0; i < cs.size(); i++) if (!ok(cs.get(i))) broken.add(String.valueOf(i + 1)); bug = Bug.NONE;
            if (!broken.isEmpty()) caught++;
            System.out.printf("   %-24s archives broken %d: %s%s%n", b, broken.size(), broken, broken.isEmpty() ? " NOT CAUGHT" : "");
        }
        System.out.printf("   %d/%d planted bugs caught (archives numbered 1-%d in the order of section 2, the corrupted one last)%n", caught, bugs.length, cs.size());
    }
}
```

Real output (JDK 21):

```text
1. A ZipOutputStream archive with hello.txt (deflated, 18 bytes) and s.txt (stored, 3 bytes), archive comment "c": 233 bytes
   0000 local header  50 4b 03 04 | version 20, flags 0x0808, method 8, time 0x53c7, date 0x5d88, crc 00000000, sizes 0/0, name 9 bytes, extra 0 bytes: hello.txt
   0027 data          11 bytes: cb 48 cd c9 c9 57 c8 40 90 5c 00
   0032 data descriptor (signature 50 4b 07 08) | crc df8a7c3b, compressed 11, size 18
   0042 local header  50 4b 03 04 | version 10, flags 0x0800, method 0, time 0x53c7, date 0x5d88, crc ed6f7a7a, sizes 3/3, name 5 bytes, extra 0 bytes: s.txt
   0065 data          3 bytes: 68 69 0a
   0068 central header 50 4b 01 02 | made by 0x0014, needs 20, flags 0x0808, method 8, crc df8a7c3b, sizes 11/18, extra 0, comment 0, local header at 0: hello.txt
   009f central header 50 4b 01 02 | made by 0x000a, needs 10, flags 0x0800, method 0, crc ed6f7a7a, sizes 3/3, extra 0, comment 0, local header at 66: s.txt
   00d2 end record     50 4b 05 06 | entries 2, central directory 106 bytes at 104, comment 1 byte(s): "c"
   time 0x53c7 = 10:30:14 (seconds stored halved); date 0x5d88 = 2026-12-08; the entry was set to 2026-12-08T10:30:15
2. Every archive read by my reader, by ZipFile and by ZipInputStream:
   basic (ZipOutputStream)                    4,981 bytes,      5 entries, data descriptors      4, UTF-8 flag      5, extra fields 0 (local != central 0), ZIP64 no | mine = expected yes, ZipFile agrees, ZipInputStream agrees
   with comments (ZipOutputStream)            1,462 bytes,      2 entries, data descriptors      1, UTF-8 flag      2, extra fields 0 (local != central 0), ZIP64 no | mine = expected yes, ZipFile agrees, ZipInputStream agrees
   unicode names (ZipOutputStream)              648 bytes,      3 entries, data descriptors      2, UTF-8 flag      3, extra fields 0 (local != central 0), ZIP64 no | mine = expected yes, ZipFile agrees, ZipInputStream agrees
   level 0 (ZipOutputStream)                170,382 bytes,      3 entries, data descriptors      3, UTF-8 flag      3, extra fields 0 (local != central 0), ZIP64 no | mine = expected yes, ZipFile agrees, ZipInputStream agrees
   level 1 (ZipOutputStream)                 33,983 bytes,      3 entries, data descriptors      3, UTF-8 flag      3, extra fields 0 (local != central 0), ZIP64 no | mine = expected yes, ZipFile agrees, ZipInputStream agrees
   level 9 (ZipOutputStream)                 30,079 bytes,      3 entries, data descriptors      3, UTF-8 flag      3, extra fields 0 (local != central 0), ZIP64 no | mine = expected yes, ZipFile agrees, ZipInputStream agrees
   40,000 empty entries (ZipOutputStream) 3,520,022 bytes, 40,000 entries, data descriptors      0, UTF-8 flag 40,000, extra fields 0 (local != central 0), ZIP64 no | mine = expected yes, ZipFile agrees, ZipInputStream agrees
   70,000 empty entries (ZipOutputStream) 6,160,098 bytes, 70,000 entries, data descriptors      0, UTF-8 flag 70,000, extra fields 0 (local != central 0), ZIP64 yes | mine = expected yes, ZipFile agrees, ZipInputStream agrees
   my writer (12 bytes of local padding)      1,543 bytes,      4 entries, data descriptors      0, UTF-8 flag      4, extra fields 4 (local != central 4), ZIP64 no | mine = expected yes, ZipFile agrees, ZipInputStream agrees
   basic with one byte of stored.bin flipped: mine rejected (CRC mismatch in stored.bin); ZipFile's stream for stored.bin returned 300 bytes, not the original; ZipInputStream threw ZipException: invalid entry CRC (expected 0x458d46d9 but got 0x3539848b)
   checks: all pass
3. Two readers, two answers: a hand-made archive whose second entry has a local header but no central header:
   ZipFile (central directory) sees [invoice.pdf]; ZipInputStream (local headers, front to back) sees [invoice.pdf, payload.sh]; my reader sees [invoice.pdf]
4. Zip slip: is dest.resolve(name).normalize() still inside dest = /srv/out?
   a.txt                -> /srv/out/a.txt         inside
   dir/../b.txt         -> /srv/out/b.txt         inside
   ../evil.txt          -> /srv/evil.txt          OUTSIDE: reject
   dir/../../evil.txt   -> /srv/evil.txt          OUTSIDE: reject
   /etc/cron.d/evil     -> /etc/cron.d/evil       OUTSIDE: reject
   ..\evil.txt          -> /srv/out/..\evil.txt   inside
   ./ok/./c.txt         -> /srv/out/ok/c.txt      inside
5. Planted reader bugs (each must break at least one of the 10 archives, or accept the corrupted one):
   EOCD_AT_END_ONLY         archives broken 2: [2, 9]
   IGNORE_ZIP64             archives broken 1: [8]
   SIGNED_U16               archives broken 2: [7, 8]
   NAME_LATIN1              archives broken 2: [3, 9]
   CENTRAL_EXTRA_LEN        archives broken 1: [9]
   METHOD_IGNORED           archives broken 4: [1, 2, 3, 9]
   SIZES_FROM_LOCAL         archives broken 6: [1, 2, 3, 4, 5, 6]
   CRC_NOT_CHECKED          archives broken 1: [10]
   DOS_SECONDS_NOT_DOUBLED  archives broken 9: [1, 2, 3, 4, 5, 6, 7, 8, 9]
   9/9 planted bugs caught (archives numbered 1-10 in the order of section 2, the corrupted one last)
```

**What the output shows:**
- **The trace (section 1):** `hello.txt` (deflated) has flags `0x0808` (bit 3 data descriptor, bit 11 UTF-8), zeros for CRC and sizes in its local header, 11 bytes of DEFLATE for 18 bytes of text, then a descriptor with the signature. `s.txt` (stored) has its CRC and sizes in the local header, "version needed" 10 instead of 20, and no descriptor. The two central headers repeat everything with the real values and the local offsets 0 and 66; the end record says 2 entries, a 106-byte directory at offset 104, and the 1-byte comment.
- **ZipOutputStream wrote a data descriptor for every deflated entry and none for stored ones** (stored entries need size and CRC before `putNextEntry`; without them it throws a `ZipException`, as I know it). It wrote no extra fields at all, and the UTF-8 flag on all 110,019 of its entries.
- **ZIP64 appeared at 70,000 entries** and not at 40,000.
- **The corrupted archive** (one byte of the stored entry flipped): my reader rejects it (CRC mismatch); `ZipInputStream` throws `invalid entry CRC`; but **`ZipFile`'s stream returned the 300 wrong bytes without complaint**. So in these runs `ZipFile` did not verify the CRC of a stored entry; if integrity matters, check `getCrc()` yourself, or use a signed or hashed archive.
- **Two readers, two answers (section 3):** `payload.sh` has a local header and data but no central header: `ZipFile` and my reader list only `invoice.pdf`, `ZipInputStream` lists both. Validate and extract with the **same** reader.
- **Zip slip (section 4):** `normalize()` then `startsWith(dest)` rejects `../evil.txt`, `dir/../../evil.txt` and the absolute `/etc/cron.d/evil`. `..\evil.txt` stays inside **on Linux**, where a backslash is just a character in a name; on Windows it would be a separator, so reject backslashes (and drive letters) as well.
- **The planted bugs (section 5):**
  - `EOCD_AT_END_ONLY` (look for the end record only at length − 22) broke the 2 archives with an archive comment.
  - `IGNORE_ZIP64` broke the 70,000-entry archive (only 65,535 entries listed); `SIGNED_U16` (16-bit fields read as signed `short`) broke both big archives (40,000 reads as −25,536).
  - `NAME_LATIN1` broke the archives with non-ASCII names.
  - `CENTRAL_EXTRA_LEN` (finding the data with the central header's extra length) broke only my writer's archive, the only one whose local and central extras differ: a bug that passes every test made with `ZipOutputStream` and fails on files from other tools (Android's `zipalign` pads local headers this way, as I know it).
  - `METHOD_IGNORED` (inflate everything) broke the 4 archives with non-empty stored entries.
  - `SIZES_FROM_LOCAL` broke the 6 archives with data descriptors (the local sizes are 0).
  - `CRC_NOT_CHECKED` broke only the corrupted archive; `DOS_SECONDS_NOT_DOUBLED` broke all 9 others.

**The Python re-check** (`xcheck.py`): it reads the dumped archives with `zipfile` and with its own `struct` parser, has Python write three archives for `java ZipLab read`, and models the planted bugs:

```python
# Independent check of ZipLab: Python's zipfile module and my own struct-based parser read every archive the lab wrote;
# Python writes archives of its own for the lab's reader; the 9 planted bugs are modelled in the Python parser.
import sys, os, struct, zipfile, zlib, hashlib, subprocess, io, datetime
d, cp = sys.argv[1], sys.argv[2]
md5 = lambda b: hashlib.md5(b).hexdigest()

def manifest():
    cur = None
    for line in open(os.path.join(d, 'manifest.txt')):
        f = line.split()
        if f[0] == 'A': cur = {'file': f[1], 'reject': f[2] == '1', 'comment': bytes.fromhex(f[3]).decode() if len(f) > 3 else '', 'e': []}; yield_list.append(cur)
        else: cur['e'].append((bytes.fromhex(f[1]).decode(), int(f[2]), f[3], f[4]))
yield_list = []; manifest()
def listing(text):
    out, cur = {}, None
    for line in text.splitlines():
        f = line.split()
        if f[0] == 'A': cur = out.setdefault(os.path.basename(f[1]), {'zip64': f[2] == '1', 'eocd': int(f[3]), 'cd': int(f[4]), 'e': []})
        elif f[0] == 'L': cur['e'].append((bytes.fromhex(f[1]).decode(), *map(int, f[2:9]), f[9], f[10]))
    return out
java = listing(open(os.path.join(d, 'java-listing.txt')).read())

# ---- my own parser, with the planted bugs as switches ----
class Bad(Exception): pass
def parse(z, bug=None):
    def u16(o):
        v = z[o] | z[o + 1] << 8
        return v - 65536 if bug == 'SIGNED_U16' and v >= 32768 else v
    u32 = lambda o: struct.unpack_from('<I', z, o)[0]; u64 = lambda o: struct.unpack_from('<Q', z, o)[0]
    last = len(z) - 22
    lo = last if bug == 'EOCD_AT_END_ONLY' else max(0, last - 65535)
    e = next((i for i in range(last, lo - 1, -1) if z[i:i + 4] == b'PK\x05\x06'), None)
    if e is None: raise Bad('no end record')
    count, cdsize, cdoff, clen = u16(e + 10), u32(e + 12), u32(e + 16), u16(e + 20)
    if clen < 0: raise Bad('negative comment length')
    comment = z[e + 22:e + 22 + clen].decode(); z64 = False
    if bug != 'IGNORE_ZIP64' and (count == 0xFFFF or cdsize == 0xFFFFFFFF or cdoff == 0xFFFFFFFF) and z[e - 20:e - 16] == b'PK\x06\x07':
        r = u64(e - 12)
        if z[r:r + 4] != b'PK\x06\x06': raise Bad('bad zip64 end')
        count, cdsize, cdoff = u64(r + 32), u64(r + 40), u64(r + 48); z64 = True
    p, out = cdoff, []
    for _ in range(max(count, 0)):
        if z[p:p + 4] != b'PK\x01\x02': raise Bad('bad central header')
        flags, method, tm, dt = u16(p + 8), u16(p + 10), u16(p + 12), u16(p + 14)
        crc, cs, us = u32(p + 16), u32(p + 20), u32(p + 24); nl, xl, cl = u16(p + 28), u16(p + 30), u16(p + 32); loc = u32(p + 42)
        if min(nl, xl, cl) < 0: raise Bad('negative length')
        name = z[p + 46:p + 46 + nl].decode('latin-1' if bug == 'NAME_LATIN1' else 'utf-8')
        if z[loc:loc + 4] != b'PK\x03\x04': raise Bad('bad local header')
        lnl, lxl = u16(loc + 26), u16(loc + 28)
        off = loc + 30 + lnl + (xl if bug == 'CENTRAL_EXTRA_LEN' else lxl)
        if bug == 'SIZES_FROM_LOCAL': cs, us = u32(loc + 18), u32(loc + 22)
        if method == 0 and bug != 'METHOD_IGNORED':
            if cs != us: raise Bad('stored sizes differ')
            data = bytes(z[off:off + cs])
        elif method == 8 or bug == 'METHOD_IGNORED':
            try: data = zlib.decompressobj(-15).decompress(bytes(z[off:off + cs + 1]), us + 1)
            except zlib.error: raise Bad('bad deflate')
            if len(data) != us: raise Bad('wrong size')
        else: raise Bad('method')
        if bug != 'CRC_NOT_CHECKED' and zlib.crc32(data) != crc: raise Bad('crc')
        sec = (tm & 31) * (1 if bug == 'DOS_SECONDS_NOT_DOUBLED' else 2)
        try: t = datetime.datetime(1980 + (dt >> 9 & 127), dt >> 5 & 15, dt & 31, tm >> 11 & 31, tm >> 5 & 63, sec)
        except ValueError: raise Bad('bad time')
        out.append((name, flags, method, crc, cs, us, loc, off, t.isoformat(), md5(data)))
        p += 46 + nl + xl + cl
    return {'zip64': z64, 'eocd': e, 'cd': cdoff, 'comment': comment, 'e': out}

def good(a, m):
    if len(a['e']) != len(m['e']) or a['comment'] != m['comment']: return False
    return all(x[0] == y[0] and x[2] == y[1] and x[9] == y[2] and x[8] == y[3] for x, y in zip(a['e'], m['e']))

# ---- 1. every archive the lab wrote ----
n_arch = n_ent = 0; same_java = same_py = 0
for m in yield_list:
    z = open(os.path.join(d, m['file']), 'rb').read()
    if m['reject']:
        try: parse(z); mine = 'accepted'
        except Bad as ex: mine = f'rejected ({ex})'
        try:
            with zipfile.ZipFile(io.BytesIO(z)) as zf: [zf.read(i) for i in zf.infolist()]
            py = 'zipfile read it without complaint'
        except zipfile.BadZipFile as ex: py = f'zipfile: BadZipFile: {ex}'
        print(f'{m["file"]} (corrupted): my parser {mine}; {py}'); continue
    a = parse(z); j = java[m['file']]; n_arch += 1; n_ent += len(a['e'])
    assert good(a, m), m['file']
    if a['e'] == [tuple(x) for x in j['e']] and (a['zip64'], a['eocd'], a['cd']) == (j['zip64'], j['eocd'], j['cd']): same_java += 1
    with zipfile.ZipFile(io.BytesIO(z)) as zf:
        il = zf.infolist(); ok = len(il) == len(a['e']) and zf.comment.decode() == m['comment']
        for i, x in zip(il, a['e']):
            ok &= (i.filename, i.flag_bits, i.compress_type, i.CRC, i.compress_size, i.file_size, i.header_offset) == x[:7]
            ok &= datetime.datetime(*i.date_time).isoformat() == x[8] and md5(zf.read(i)) == x[9]
    same_py += ok
print(f'lab archives: {n_arch} archives, {n_ent:,} entries; my Python parser = the lab\'s listing (names, flags, methods, CRCs, sizes, offsets, times, content md5, end-record and central-directory offsets, ZIP64) in {same_java}/{n_arch}; Python zipfile agrees in {same_py}/{n_arch}')

# ---- 2. archives written by Python, read by the lab's reader ----
class NoSeek(io.RawIOBase):
    def __init__(s): s.b = bytearray()
    def writable(s): return True
    def write(s, x): s.b += x; return len(x)
t = (2026, 12, 8, 11, 0, 30); results = []
def py_zip(path, entries, comment=b'', stream=False):
    buf = NoSeek() if stream else io.BytesIO()
    with zipfile.ZipFile(buf, 'w') as zf:
        zf.comment = comment
        for name, data, method in entries:
            if stream:
                with zf.open(zipfile.ZipInfo(name, t), 'w') as w: w.write(data)
            else:
                zi = zipfile.ZipInfo(name, t); zi.compress_type = method; zf.writestr(zi, data)
    open(path, 'wb').write(bytes(buf.b) if stream else buf.getvalue())
txt = (b'python wrote this line. ' * 400)
py_zip(os.path.join(d, 'py1.zip'), [('a.txt', txt, zipfile.ZIP_DEFLATED), ('b.bin', bytes(range(256)) * 4, zipfile.ZIP_STORED), ('dir/', b'', zipfile.ZIP_STORED), ('ünï/çödé.txt', 'ü'.encode() * 50, zipfile.ZIP_DEFLATED)], b'python comment')
py_zip(os.path.join(d, 'py2.zip'), [(f'g{i:05d}', b'', zipfile.ZIP_STORED) for i in range(70_000)])
py_zip(os.path.join(d, 'py3.zip'), [('s1.txt', txt, None), ('s2.txt', b'short', None)], stream=True)
for f in ['py1.zip', 'py2.zip', 'py3.zip']:
    path = os.path.join(d, f); out = subprocess.run(['java', '-cp', cp, 'ZipLab', 'read', path], capture_output=True, text=True).stdout
    if out.startswith('ERROR'): print(f'{f}: the lab\'s reader failed: {out.strip()}'); continue
    j = listing(out)[f]
    with zipfile.ZipFile(path) as zf:
        il = zf.infolist(); dd = sum(1 for i in il if i.flag_bits & 8)
        ok = len(il) == len(j['e']) and all(i.filename == x[0] and i.CRC == x[3] and i.file_size == x[5] and md5(zf.read(i)) == x[9] for i, x in zip(il, j['e']))
    print(f'{f}: {len(il):,} entries ({dd:,} with data descriptors), ZIP64 {"yes" if j["zip64"] else "no"}: the lab\'s reader {"agrees with" if ok else "DIFFERS from"} Python zipfile (names, CRCs, sizes, content md5)')

# ---- 3. the planted bugs, modelled here ----
lab = dict(l.split() for l in open(os.path.join(d, 'bugs.txt')))
for b in lab:
    broken = 0
    for m in yield_list:
        z = open(os.path.join(d, m['file']), 'rb').read()
        try: a = parse(z, None if b == 'NONE' else b); broken += m['reject'] or not good(a, m)
        except (Bad, UnicodeDecodeError, IndexError, struct.error): broken += not m['reject']
    print(f'{b:24s} archives broken: Python {broken}, lab {lab[b]}{"" if str(broken) == lab[b] else "  DIFFERENT"}')
```

```text
09.zip (corrupted): my parser rejected (crc); zipfile: BadZipFile: Bad CRC-32 for file 'stored.bin'
lab archives: 9 archives, 110,023 entries; my Python parser = the lab's listing (names, flags, methods, CRCs, sizes, offsets, times, content md5, end-record and central-directory offsets, ZIP64) in 9/9; Python zipfile agrees in 9/9
py1.zip: 4 entries (0 with data descriptors), ZIP64 no: the lab's reader agrees with Python zipfile (names, CRCs, sizes, content md5)
py2.zip: 70,000 entries (0 with data descriptors), ZIP64 yes: the lab's reader agrees with Python zipfile (names, CRCs, sizes, content md5)
py3.zip: 2 entries (2 with data descriptors), ZIP64 no: the lab's reader agrees with Python zipfile (names, CRCs, sizes, content md5)
NONE                     archives broken: Python 0, lab 0
EOCD_AT_END_ONLY         archives broken: Python 2, lab 2
IGNORE_ZIP64             archives broken: Python 1, lab 1
SIGNED_U16               archives broken: Python 2, lab 2
NAME_LATIN1              archives broken: Python 2, lab 2
CENTRAL_EXTRA_LEN        archives broken: Python 1, lab 1
METHOD_IGNORED           archives broken: Python 4, lab 4
SIZES_FROM_LOCAL         archives broken: Python 6, lab 6
CRC_NOT_CHECKED          archives broken: Python 1, lab 1
DOS_SECONDS_NOT_DOUBLED  archives broken: Python 9, lab 9
```

- Python's own parser reproduces the lab's listing exactly (names, flags, methods, CRCs, sizes, local and data offsets, times, content md5, end-record and directory offsets, ZIP64) for all 9 archives, and `zipfile` agrees with every field.
- Python's `zipfile` **does** check the CRC on read: it raised `Bad CRC-32 for file 'stored.bin'`, like `ZipInputStream` and unlike `ZipFile`'s stream in these runs.
- The lab's reader reads Python's archives: 4 mixed entries with a comment, 70,000 entries with ZIP64, and 2 entries streamed with data descriptors.
- Every planted bug, written again in Python, breaks exactly as many archives as in Java.

## 4. Timed: what ZIP costs
> **In one line:** writing costs a few microseconds per entry plus the compression; opening reads only the directory (milliseconds even for 70,000 entries); random access by name is microseconds, scanning a stream is milliseconds.
>
> **Picture:** finding a book with the catalogue versus walking every shelf.

```java
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

// Timings for ZIP archives (times change on every run). Run: javac ZipLab.java ZipTimed.java && java ZipTimed
public class ZipTimed {
    static long sink;
    static byte[] write(int n, int method, byte[] body) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        try (ZipOutputStream zo = new ZipOutputStream(bo)) {
            for (int i = 0; i < n; i++) {
                ZipEntry e = new ZipEntry(String.format("dir/file%05d.json", i));
                if (method == 0) { e.setMethod(ZipEntry.STORED); e.setSize(body.length); e.setCompressedSize(body.length); e.setCrc(ZipLab.crc(body)); }
                zo.putNextEntry(e); zo.write(body); zo.closeEntry();
            }
        }
        return bo.toByteArray();
    }
    public static void main(String[] a) throws Exception {
        byte[] body = ZipLab.text(1024, 5); int n = 5_000;
        double[] best = {1e18, 1e18};
        for (int r = 0; r < 6; r++) for (int m = 0; m < 2; m++) { long t0 = System.nanoTime(); sink += write(n, m == 0 ? 0 : 8, body).length; best[m] = Math.min(best[m], (System.nanoTime() - t0) / (double) n); }
        System.out.printf("ZipOutputStream, 5,000 entries of 1 KiB text: stored %.1f us per entry, deflated %.1f us per entry%n", best[0] / 1000, best[1] / 1000);
        byte[] big = write(70_000, 0, new byte[0]); Path f = Files.createTempFile("ziptimed", ".zip"); Files.write(f, big);
        byte[] docs = write(n, 8, body); Path g = Files.createTempFile("ziptimed", ".zip"); Files.write(g, docs);
        try {
            long bo = Long.MAX_VALUE, bm = Long.MAX_VALUE, br = Long.MAX_VALUE, bs = Long.MAX_VALUE;
            for (int r = 0; r < 6; r++) {
                long t0 = System.nanoTime(); try (ZipFile z = new ZipFile(f.toFile())) { sink += z.size(); } bo = Math.min(bo, System.nanoTime() - t0);
                t0 = System.nanoTime(); sink += ZipLab.read(big).entries().size(); bm = Math.min(bm, System.nanoTime() - t0);
                try (ZipFile z = new ZipFile(g.toFile())) {
                    t0 = System.nanoTime(); ZipEntry e = z.getEntry(String.format("dir/file%05d.json", n - 1)); try (InputStream in = z.getInputStream(e)) { sink += in.readAllBytes().length; } br = Math.min(br, System.nanoTime() - t0);
                }
                t0 = System.nanoTime();
                try (ZipInputStream zi = new ZipInputStream(new ByteArrayInputStream(docs))) { for (ZipEntry e; (e = zi.getNextEntry()) != null; ) if (e.getName().endsWith(String.format("%05d.json", n - 1))) sink += zi.readAllBytes().length; }
                bs = Math.min(bs, System.nanoTime() - t0);
            }
            System.out.printf("opening the 70,000-entry archive: ZipFile %.1f ms, my reader (whole file in memory, every entry) %.1f ms%n", bo / 1e6, bm / 1e6);
            System.out.printf("the last of 5,000 deflated entries: ZipFile.getEntry + read %.1f us, ZipInputStream scanning from the start %.1f ms%n", br / 1e3, bs / 1e6);
        } finally { Files.delete(f); Files.delete(g); }
        System.out.println("(sink " + (sink != 0) + ")");
    }
}
```

Real output (JDK 21):

```text
ZipOutputStream, 5,000 entries of 1 KiB text: stored 2.5 us per entry, deflated 9.9 us per entry
opening the 70,000-entry archive: ZipFile 3.2 ms, my reader (whole file in memory, every entry) 4.4 ms
the last of 5,000 deflated entries: ZipFile.getEntry + read 58.3 us, ZipInputStream scanning from the start 18.5 ms
(sink true)
```

- **Writing:** 2.5–3.4 µs per stored 1 KiB entry and 9.9–13.1 µs per deflated one: the headers are cheap; DEFLATE is most of the cost. A ZIP of many tiny files pays 30 + 46 bytes of headers plus the name twice per entry.
- **Opening the 70,000-entry archive:** `ZipFile` 3.2–4.0 ms (it reads the central directory once and builds a hash table of names, as I know its implementation); my reader 4.3–5.2 ms with the whole file in memory and every entry checked. Opening never reads the data.
- **Reaching the last of 5,000 entries:** `ZipFile.getEntry` + read 58–92 µs; `ZipInputStream` must read and inflate everything before it: 18.5–23.1 ms. For files on disk, use `ZipFile` (or the zip `FileSystem`); use `ZipInputStream` only for streams you can't seek (an HTTP upload being read as it arrives).

## 5. Patterns in production practice
1. **Unpacking uploads:** use `ZipFile` on a temp file (one reader, the directory's view), check every name (normalize, `startsWith(dest)`, no absolute paths, no backslashes, no drive letters), cap the number of entries, the total uncompressed bytes **counted while inflating** (not the declared sizes, which can lie), and the compression ratio; don't follow nested archives without a depth limit.
2. **Integrity:** the CRC-32 catches accidents, not attackers. For tamper evidence, sign or hash the archive (JAR signing, a detached SHA-256), and validate with the same parser that extracts.
3. **Producing downloads:** stream a ZIP to the response with `ZipOutputStream` (data descriptors make that possible without knowing sizes); store already-compressed files (images, video) with method 0 to save CPU; consider level 1 for big exports.
4. **Reproducible builds:** fix entry times (for example `SOURCE_DATE_EPOCH`) and sort entries; otherwise every build's JAR differs (System Design Day 106's remote cache misses on exactly this).
5. **JARs are ZIPs:** `META-INF/MANIFEST.MF` first, classes as entries; the JVM reads JARs through the central directory, which is why a corrupt directory makes a JAR unusable and a shell-script prefix is harmless.
6. **The zip file system:** `FileSystems.newFileSystem(path)` lets you treat an archive as a directory tree with `Files` methods, and add or replace entries (it rewrites the archive on close).

## 6. Java built-ins used today, explained
- **`ZipOutputStream`**: `putNextEntry(e)` writes the local header (with zeros and flag bit 3 for deflated entries), `write` compresses through a `Deflater(level, true)`, `closeEntry()` writes the descriptor, `finish()`/`close()` writes the central directory and end record (ZIP64 records when needed). `setLevel`, `setMethod`, `setComment`.
- **`ZipEntry`**: name, method, CRC, sizes, time (`setTimeLocal(LocalDateTime)` / `getTimeLocal()` for the DOS local time; `setLastModifiedTime(FileTime)` for an exact instant via an extra field), comment, extra. For `STORED` you must set size, compressed size and CRC before `putNextEntry`.
- **`ZipFile`**: opens the file, reads the end record and the central directory, and gives `entries()`, `getEntry(name)`, `getInputStream(e)` (a raw slice for stored entries, an `InflaterInputStream` for deflated ones). Keep one open and share it for reads (it is meant to be used from several threads, as I know it); close it when done, which closes the streams it handed out.
- **`ZipInputStream`**: reads local headers in order; `getNextEntry()` then read until -1; handles data descriptors; checks the CRC at the end of each entry (`invalid entry CRC`).
- **`CRC32`**: [Backend Day 105](day-105-how-crc32-and-crc32c-work-inside.md); **`Inflater(true)`** / **`Deflater(level, true)`**: raw DEFLATE, [Backend Day 109](day-109-how-deflater-and-inflater-work-inside.md).
- **`Path.normalize()` and `startsWith(Path)`**: lexical, element by element (`/srv/outside` doesn't start with `/srv/out`); they don't follow symbolic links, so also refuse to write through existing links if the destination may contain them.
- **`HexFormat`** (JDK 17+) for the dump's hex names; **`MessageDigest`** for the content md5s.

## 7. Common mistakes
1. **Looking for the end record only at length − 22** (`EOCD_AT_END_ONLY`): any archive comment breaks it.
2. **Ignoring ZIP64** (`IGNORE_ZIP64`): more than 65,535 entries or files over 4 GiB come out wrong or truncated.
3. **Reading 16-bit fields as signed `short`** (`SIGNED_U16`): counts and lengths over 32,767 go negative.
4. **Ignoring the UTF-8 flag** (`NAME_LATIN1`), or assuming UTF-8 for old archives that used code page 437.
5. **Finding the data with the central header's extra length** (`CENTRAL_EXTRA_LEN`): local and central extras may differ.
6. **Ignoring the method** (`METHOD_IGNORED`) or the sizes in the descriptor (`SIZES_FROM_LOCAL`).
7. **Not checking the CRC** (`CRC_NOT_CHECKED`), and assuming `ZipFile` does it for stored entries.
8. **Forgetting that DOS seconds are halved** (`DOS_SECONDS_NOT_DOUBLED`), and that times are local without a zone.
9. **Extracting names without checking them** (zip slip), or trusting declared sizes when limiting output (zip bombs).
10. **Validating with one parser and extracting with another** (`ZipFile` versus `ZipInputStream` saw different entries).

## 8. Every-corner checklist
- [ ] Empty archive (22 bytes: just an end record); empty entries; directory entries (`name/`).
- [ ] An archive comment of 0 and of 65,535 bytes.
- [ ] More than 65,535 entries; entries over 4 GiB; offsets over 4 GiB (ZIP64).
- [ ] Deflated entries with data descriptors (with and without the `PK\7\8` signature); stored entries without.
- [ ] Non-ASCII names with and without the UTF-8 flag.
- [ ] Local extra length different from the central one.
- [ ] Unsupported method or encrypted flag: a clear error, not garbage.
- [ ] CRC mismatch: rejected.
- [ ] Names with `..`, absolute paths, backslashes, drive letters, duplicates.
- [ ] Entries the directory doesn't list (only `ZipInputStream` sees them), and data before the first entry (a script or `.exe` stub).
- [ ] Output limits while inflating: total bytes, ratio, entry count, nesting.

## 9. Interview questions with answers
1. **What is inside a ZIP file?** Entries (local header, data, optional data descriptor), then a central directory with one header per entry and its offset, then the end record with the directory's offset and an optional comment.
2. **Why does a reader start from the end?** The central directory, with every entry's final sizes and offsets, is at the end; the end record tells where it is. That gives random access without reading the data.
3. **What is a data descriptor for?** Streaming: the writer doesn't know the CRC and compressed size until the data is written, so it puts them after the data (flag bit 3).
4. **ZipFile or ZipInputStream?** `ZipFile` for files: random access, fast, uses the directory. `ZipInputStream` for non-seekable streams: sequential, reads local headers, can't see the directory. They can disagree on malicious archives.
5. **What does ZIP64 change?** 64-bit counts, sizes and offsets: a ZIP64 end record and locator, and ZIP64 extra fields; the old fields hold `0xFFFF`/`0xFFFFFFFF`.
6. **Why are times off by a second?** MS-DOS times store seconds / 2; and they are local times without a zone.
7. **What is zip slip and how do you prevent it?** Names with `..` or absolute paths escape the destination. Resolve, normalize, check `startsWith(dest)`, and reject absolute paths, backslashes and drive letters.
8. **What is a zip bomb?** A small archive that inflates to an enormous size (high-ratio DEFLATE, many entries, nested or overlapping entries). Count real bytes while inflating and stop at limits.
9. **How is a JAR different from a ZIP?** It isn't, structurally: a ZIP with a manifest and conventions (`META-INF/`); signatures are extra files in `META-INF`.
10. **Can you append to a ZIP?** Yes: overwrite the old directory with new entries and write a new directory and end record; tools also add files at the end and leave old data unreferenced.

## 10. Scenario-based questions
1. **"Our upload service extracted a file to `/etc/cron.d`."** Zip slip. Normalize and check every name against the destination; reject absolute paths; run extraction with a low-privilege user in a dedicated directory.
2. **"The virus scanner said the archive was clean, but the app installed malware from it."** The scanner and the app used different parsers (local headers versus central directory). Use one parser for both, and reject archives with entries outside the directory, duplicate names or overlapping data.
3. **"Opening a 2 GB ZIP export over HTTP is slow on the client."** Clients with random access read the directory at the end with a range request; if the server can't serve ranges, or the client uses a streaming reader, it must download everything first.
4. **"Archives from a partner's tool fail with 'invalid stored block lengths' in our reader."** Our reader computes the data offset from the central extra length, and the partner's tool pads local headers. Use the local header's lengths.
5. **"Our nightly backup ZIP stopped at 65,535 files."** A tool without ZIP64 support, either writing or reading. Check that both sides support ZIP64.
6. **"Every build's JAR has a different hash although nothing changed."** Entry times (and order). Fix the timestamps and sort entries for reproducible builds.

## 11. Practice tasks and quick revision
**Practice:** [day-110-practice-problems.md](day-110-practice-problems.md) has 12 problems: little-endian fields, the local header, MS-DOS times, finding the end record, the central directory, the data offset, data descriptors, ZIP64 overflow, the UTF-8 flag, zip slip, a bomb budget, and the hidden-entry check, each with a Java solution checked against Python on 500 inputs.

**Tasks:**
1. Add ZIP64 extra fields (id `0x0001`) to the lab's reader and writer, and test with a 5 GB sparse entry written by `ZipOutputStream`.
2. Write a "safe extract" method with all of section 5's limits and test it with zip slip names, a 10 GB-of-zeros bomb and an archive with 1,000,000 empty entries.
3. Make the lab's writer append: open an existing archive, write new entries over its directory, and write a combined directory.
4. Write a validator that rejects archives where the local and central headers disagree (name, method, sizes), entries overlap, or bytes are not covered by any entry.
5. Read the central directory of a remote ZIP with HTTP range requests (the last 64 KiB first) and list it without downloading the data.

**Quick revision:**
- Layout: [local header + data + descriptor]×n, central directory, end record (+ ZIP64 record and locator).
- Signatures: `PK\3\4` local, `PK\7\8` descriptor, `PK\1\2` central, `PK\5\6` end, `PK\6\6` / `PK\6\7` ZIP64.
- Read from the end: scan back for the end record (comment up to 65,535 bytes), read the directory, jump to local headers; data offset uses the **local** extra length.
- Flags: bit 3 descriptor, bit 11 UTF-8; methods 0 and 8.
- DOS time: seconds / 2, local time, 1980–2107.
- `ZipFile` = directory, random access; `ZipInputStream` = local headers, sequential; they can disagree.
- Check names (zip slip), count bytes while inflating (bombs), and don't rely on `ZipFile` to check a stored entry's CRC.
