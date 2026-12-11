# Backend Day 46: File uploads and downloads in depth (multipart/form-data on the wire and a streaming parser checked on 2,000 random splits; what decoding binary as UTF-8 and a boundary inside the content do; Range requests with 206, 416 and If-Range on a real server, and the order bug the run found in my own range parser; a 100 MB upload to a server with a 64 MB heap, buffered vs streamed; size limits and `Expect: 100-continue`; a resumable upload that survives three dropped connections, next to a naive one that corrupts the file; and file names and types you must not trust)

**Goal:**
- Accept and serve files the way production systems must: stream instead of buffering, check sizes before reading, resume instead of starting over, and never trust the name or the claimed type.
- Know the wire formats well enough to debug them: a multipart body line by line, a `Range` header and its `Content-Range` answer.
- Ready for: "How do you handle a 2 GB upload?", "What does a multipart request look like?", "How does resuming a download work?", "Our server runs out of memory on uploads; why?", "How do you upload over a flaky mobile connection?", "What can go wrong with the uploaded file's name?".

**How this was verified, honestly:**
- All five programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, using only the JDK: `com.sun.net.httpserver.HttpServer` as the server and `java.net.http.HttpClient` as the client, on 127.0.0.1. No browser, no Spring, no proxy, no object store was involved, so what browsers, Spring's `MultipartFile`, nginx or S3 do is described "as I know it", not run.
- Four programs print the same output every run: `Multipart`, `RangeServer`, `Resumable` and `SafeNames`. Each gave the same md5 on 3 runs.
- `BigUpload` starts a separate JVM with `-Xmx64m` for each server and measures real times; its ranges come from 7 runs (6 before the build plus the one pasted). The outcome of each mode (OutOfMemoryError, 200 with a matching SHA-256, 413, client error) was the same in all 7 runs.
- **Three things a run showed me:**
  - **My range parser answered `bytes=1000000-` with the whole file instead of 416.** With an open end, `last` defaults to size − 1 = 999,999, which is less than `first`, so my "last before first means invalid, ignore the header" rule fired before the "starts past the end means 416" rule. Swapping the two checks fixed it (§5).
  - **The client never saw the server's out-of-memory answer.** The buffering server caught `OutOfMemoryError` and sent a 500 with a 57-byte body, but the client reported `fixed content-length: 57, bytes received: 0`: the server stopped reading a request it couldn't hold, and the answer was lost with the connection. The size check that refuses by `Content-Length` before reading reached the client as a clean 413 (§6).
  - **Adding `Expect: 100-continue` made it worse here, not better.** The server sent its 413 and the JDK client reported `HTTP/1.1 header parser received no bytes`, in all 7 runs. I didn't find the cause; the lesson is to test the exact client and server pair you run, not the header's promise (§6).
- Builds on backend [Day 6](day-06-how-the-web-works.md) (HTTP), [Day 39](day-39-text-encodings-unicode-utf8.md) (UTF-8 and normalization), [Day 40](day-40-java-io-nio.md) (streams), [Day 41](day-41-java-httpclient-timeouts-retries.md) (HttpClient), [Day 43](day-43-applied-cryptography.md) (SHA-256); system design [Day 33](../system-design/day-33-content-delivery-network.md) (CDNs serve ranges at scale).

---

## 1. Simple explanation
> **In one line:** a file upload is a long stream of bytes with a few labels; a download is the same in reverse; everything that goes wrong comes from holding it all in memory, losing your place, or believing the labels.
>
> **Picture:** moving house. You carry boxes one at a time instead of lifting the whole house (streaming); you write on each box what's in it, but the movers still check (sniffing); if the van breaks down you note how many boxes arrived and continue from there (resuming); and you never let a box's label decide which room it goes into (file names).

- **Upload from a form:** the browser sends `multipart/form-data`: parts separated by a boundary line, each with small headers and then raw bytes.
- **Big files:** read in small buffers and write to disk or object storage as you go; check the declared size first and count while reading.
- **Downloads:** `Range` lets a client ask for part of a file (resume, video seeking); the server answers 206 with `Content-Range`, or 416 if the range is past the end.
- **Flaky networks:** upload in chunks to an upload id; after a failure, ask the server how much it has and continue from there.
- **Trust nothing:** the file name can contain paths and strange characters; the declared type can lie. Store under your own key; check the first bytes.

## 2. Key definitions
> **In one line:** the words in every upload code review.
>
> **Picture:** the labels on a moving box.

| Term | Meaning |
|---|---|
| `multipart/form-data` | the request body format for HTML forms with files: parts separated by `--boundary` lines |
| Boundary | a string chosen by the sender that must not appear in any part's data; given in `Content-Type: multipart/form-data; boundary=...` |
| Delimiter | `CRLF--boundary`: the CRLF before the boundary belongs to the delimiter, not to the data |
| Close delimiter | `--boundary--` after the last part |
| `Content-Disposition: form-data; name="photo"; filename="cat.png"` | each part's field name and, for files, the name the user's file had |
| Streaming | handling data in small pieces as it arrives, with memory that doesn't grow with the file size |
| `Range: bytes=a-b` | ask for bytes a to b (both included); `bytes=a-` to the end; `bytes=-n` the last n |
| 206 Partial Content | the answer to a satisfiable range, with `Content-Range: bytes a-b/size` |
| 416 Range Not Satisfiable | the range starts past the end; `Content-Range: bytes */size` tells the real size |
| `Accept-Ranges: bytes` | the server says it supports ranges |
| ETag, `If-None-Match` | a version tag for the content; "send it only if it changed", answered with 304 Not Modified |
| `If-Range` | "send this range only if the ETag still matches, else send the whole file", so a resumed download never mixes two versions |
| 413 Content Too Large | the body is over the server's limit |
| `Expect: 100-continue` | the client asks for permission before sending the body; the server answers `100 Continue` or an error |
| Resumable upload | an upload id plus an offset; each chunk says where it starts; the server says how much it has (the tus protocol works like this, as I know it) |
| Magic bytes | the first bytes that identify a format: PNG starts `89 50 4E 47 0D 0A 1A 0A`, PDF `%PDF-`, JPEG `FF D8 FF` |
| NFC / NFD | two Unicode forms: "é" as one code point or as "e" plus a combining accent |

## 3. Multipart: the wire format and a streaming parser
> **In one line:** a part is headers, a blank line, raw bytes, and a CRLF that belongs to the next delimiter; a streaming parser holds back only enough bytes to recognise a delimiter split across two reads.
>
> **Picture:** a train of wagons with a coupling between each: you can unload a wagon while the next is still arriving, but you wait at each coupling until you're sure it's a coupling.

```java
import java.io.*; import java.nio.charset.StandardCharsets; import java.util.*;
public class Multipart {                                                        // multipart/form-data: an encoder and a streaming parser fed in pieces
    record Part(String name, String filename, String type, byte[] data) {
        String show() { return name + (filename != null ? " file=" + filename : "") + (type != null ? " type=" + type : "") + " " + data.length + " bytes"; }
    }
    static byte[] encode(List<Part> parts, String boundary) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (Part p : parts) {
            w(o, "--" + boundary + "\r\n");
            w(o, "Content-Disposition: form-data; name=\"" + p.name() + "\"" + (p.filename() != null ? "; filename=\"" + p.filename().replace("\"", "%22") + "\"" : "") + "\r\n");
            if (p.type() != null) w(o, "Content-Type: " + p.type() + "\r\n");
            w(o, "\r\n"); o.writeBytes(p.data()); w(o, "\r\n");             // the CRLF before the next boundary belongs to the delimiter, not the data
        }
        w(o, "--" + boundary + "--\r\n"); return o.toByteArray();
    }
    static void w(ByteArrayOutputStream o, String s) { o.writeBytes(s.getBytes(StandardCharsets.UTF_8)); }

    static final class Parser {                                                 // keeps only a small tail in memory while inside a part
        final byte[] first, delim; byte[] buf = new byte[0]; int state = 0;     // 0 preamble, 1 headers, 2 body, 3 after delimiter, 4 done
        Map<String, String> head; ByteArrayOutputStream body; final List<Part> parts = new ArrayList<>(); int maxPending = 0;
        Parser(String boundary) { first = ("--" + boundary).getBytes(StandardCharsets.US_ASCII); delim = ("\r\n--" + boundary).getBytes(StandardCharsets.US_ASCII); }
        static int find(byte[] h, byte[] n, int from) { outer: for (int i = from; i + n.length <= h.length; i++) { for (int j = 0; j < n.length; j++) if (h[i + j] != n[j]) continue outer; return i; } return -1; }
        void feed(byte[] chunk) {
            byte[] nb = Arrays.copyOf(buf, buf.length + chunk.length); System.arraycopy(chunk, 0, nb, buf.length, chunk.length); buf = nb;
            boolean progress = true;
            while (progress && state != 4) {
                progress = false;
                if (state == 0) { int i = find(buf, first, 0); if (i >= 0) { buf = Arrays.copyOfRange(buf, i + first.length, buf.length); state = 3; progress = true; } }
                else if (state == 3) {
                    if (buf.length >= 2) {
                        if (buf[0] == '-' && buf[1] == '-') { state = 4; buf = new byte[0]; }
                        else if (buf[0] == '\r' && buf[1] == '\n') { buf = Arrays.copyOfRange(buf, 2, buf.length); state = 1; head = new LinkedHashMap<>(); }
                        else throw new IllegalStateException("bad bytes after boundary");
                        progress = true;
                    }
                } else if (state == 1) {
                    int i = find(buf, "\r\n\r\n".getBytes(StandardCharsets.US_ASCII), 0);
                    if (i >= 0) {
                        for (String line : new String(buf, 0, i, StandardCharsets.UTF_8).split("\r\n")) { int c = line.indexOf(':'); head.put(line.substring(0, c).trim().toLowerCase(), line.substring(c + 1).trim()); }
                        buf = Arrays.copyOfRange(buf, i + 4, buf.length); body = new ByteArrayOutputStream(); state = 2; progress = true;
                    }
                } else if (state == 2) {
                    int i = find(buf, delim, 0);
                    if (i >= 0) { body.write(buf, 0, i); buf = Arrays.copyOfRange(buf, i + delim.length, buf.length); finishPart(); state = 3; progress = true; }
                    else { int keep = Math.min(buf.length, delim.length - 1); body.write(buf, 0, buf.length - keep); buf = Arrays.copyOfRange(buf, buf.length - keep, buf.length); }   // the tail could be the start of a delimiter
                }
            }
            maxPending = Math.max(maxPending, buf.length);
        }
        void finishPart() {
            String cd = head.getOrDefault("content-disposition", "");
            parts.add(new Part(param(cd, "name"), param(cd, "filename"), head.get("content-type"), body.toByteArray()));
        }
        static String param(String h, String key) { for (String s : h.split(";")) { s = s.trim(); if (s.startsWith(key + "=\"")) return s.substring(key.length() + 2, s.length() - 1).replace("%22", "\""); } return null; }
        List<Part> finish() { if (state != 4) throw new IllegalStateException("body ended inside " + new String[]{"the preamble", "headers", "a part", "a delimiter"}[state]); return parts; }
    }
    static String hex(byte[] b, int n) { StringBuilder s = new StringBuilder(); for (int i = 0; i < Math.min(n, b.length); i++) s.append(String.format("%02x", b[i])); return s.toString(); }

    public static void main(String[] a) throws Exception {
        byte[] bin = new byte[256]; for (int i = 0; i < 256; i++) bin[i] = (byte) i;
        String b = "----b46Xq7Lm2";
        List<Part> parts = List.of(
            new Part("title", null, null, "naïve ₹ price".getBytes(StandardCharsets.UTF_8)),
            new Part("photo", "my \"best\" pic.bin", "application/octet-stream", bin),
            new Part("notes", "notes.txt", "text/plain", ("line1\r\n--" + b.substring(0, 8) + " looks like a boundary\r\n--not-it").getBytes(StandardCharsets.UTF_8)),
            new Part("empty", "empty.txt", "text/plain", new byte[0]));
        byte[] body = encode(parts, b);
        System.out.println("encoded body: " + body.length + " bytes for " + parts.size() + " parts; first lines:");
        String txt = new String(body, StandardCharsets.ISO_8859_1); for (String l : txt.substring(0, txt.indexOf("\r\n\r\n") + 2).split("\r\n")) System.out.println("  " + l);
        Parser p = new Parser(b); p.feed(body); List<Part> got = p.finish();
        System.out.println("parsed in one piece:"); for (Part x : got) System.out.println("  " + x.show());
        boolean same = true; for (int i = 0; i < parts.size(); i++) same &= Arrays.equals(parts.get(i).data(), got.get(i).data()) && Objects.equals(parts.get(i).filename(), got.get(i).filename());
        System.out.println("  every part's bytes and filename equal to what was sent: " + same + "; title = " + new String(got.get(0).data(), StandardCharsets.UTF_8));
        Random r = new Random(46); int bad = 0, maxPend = 0, pieces = 0;
        for (int run = 0; run < 2_000; run++) {
            Parser q = new Parser(b); int pos = 0;
            while (pos < body.length) { int n = 1 + r.nextInt(run % 3 == 0 ? 3 : 64); n = Math.min(n, body.length - pos); q.feed(Arrays.copyOfRange(body, pos, pos + n)); pos += n; pieces++; }
            List<Part> g = q.finish(); boolean ok = g.size() == parts.size();
            for (int i = 0; ok && i < parts.size(); i++) ok = Arrays.equals(parts.get(i).data(), g.get(i).data());
            if (!ok) bad++; maxPend = Math.max(maxPend, q.maxPending);
        }
        System.out.printf("fed in random pieces of 1-64 bytes, 2,000 times (%,d pieces): %d wrong; the most bytes held back at once: %d%n", pieces, bad, maxPend);
        String asUtf8 = new String(bin, StandardCharsets.UTF_8); byte[] back = asUtf8.getBytes(StandardCharsets.UTF_8); int diff = 0;
        for (int i = 0; i < Math.min(256, back.length); i++) if (back[i] != bin[i]) diff++;
        System.out.println("bug 1, the body read as a UTF-8 String and written back: 256 bytes became " + back.length + " bytes; the first 128 survive; of positions 128-255, " + diff + " of 128 now hold different bytes (each invalid byte became U+FFFD = ef bf bd: " + hex(Arrays.copyOfRange(back, 128, 134), 6) + "...)");
        String clash = "----b46";                                               // a boundary that appears inside the notes part
        Parser c = new Parser(clash); String res;
        try { c.feed(encode(parts, clash)); List<Part> g = c.finish(); StringBuilder sb = new StringBuilder(); for (Part x : g) sb.append(sb.length() > 0 ? "; " : "").append(x.show()); res = g.size() + " parts: " + sb; } catch (Exception e) { res = "parser failed with \"" + e.getMessage() + "\" after " + c.parts.size() + " parts; the notes part kept " + (c.parts.size() > 2 ? c.parts.get(2).data().length : -1) + " of " + parts.get(2).data().length + " bytes, cut at the fake boundary"; }
        System.out.println("bug 2, boundary \"" + clash + "\" also appears inside the notes text: " + res);
        System.out.println("  contains check before sending: " + new String(parts.get(2).data(), StandardCharsets.UTF_8).contains("--" + clash) + " (so the encoder must pick another boundary)");
        Parser cut = new Parser(b); cut.feed(Arrays.copyOf(body, body.length - 30)); String ce; try { cut.finish(); ce = "accepted"; } catch (Exception e) { ce = "refused: " + e.getMessage(); }
        System.out.println("an upload cut off 30 bytes before the end: " + ce + " (" + cut.parts.size() + " complete parts were seen before the cut)");
    }
}
```

Real output (JDK 21):

```text
encoded body: 778 bytes for 4 parts; first lines:
  ------b46Xq7Lm2
  Content-Disposition: form-data; name="title"
parsed in one piece:
  title 16 bytes
  photo file=my "best" pic.bin type=application/octet-stream 256 bytes
  notes file=notes.txt type=text/plain 49 bytes
  empty file=empty.txt type=text/plain 0 bytes
  every part's bytes and filename equal to what was sent: true; title = naïve ₹ price
fed in random pieces of 1-64 bytes, 2,000 times (292,642 pieces): 0 wrong; the most bytes held back at once: 121
bug 1, the body read as a UTF-8 String and written back: 256 bytes became 512 bytes; the first 128 survive; of positions 128-255, 127 of 128 now hold different bytes (each invalid byte became U+FFFD = ef bf bd: efbfbdefbfbd...)
bug 2, boundary "----b46" also appears inside the notes text: parser failed with "bad bytes after boundary" after 3 parts; the notes part kept 5 of 49 bytes, cut at the fake boundary
  contains check before sending: true (so the encoder must pick another boundary)
an upload cut off 30 bytes before the end: refused: body ended inside headers (3 complete parts were seen before the cut)
```

- **The format.** Each part starts with `--boundary` CRLF, then headers, a blank line, the raw bytes, then CRLF before the next `--boundary`. The body ends with `--boundary--`. The data is raw bytes: the photo's 256 bytes went through untouched, and the title's UTF-8 (`naïve ₹ price`, 16 bytes for 13 characters) too.
- **Streaming.** The parser never needs the whole body. Inside a part it writes out everything except the last `delimiter length − 1` bytes, which might be the start of a delimiter split across two reads. Over 2,000 runs with random pieces of 1–64 bytes it was never wrong, and it held back at most 121 bytes at once (while waiting for a part's complete headers). Real parsers stream the part to disk the same way, as I know them.
- **The file name with quotes.** `my "best" pic.bin` was sent with `%22` for each quote, which is what browsers do as far as I know, and decoded back.
- **Bug 1: binary read as text.** Turning the 256 bytes into a Java `String` as UTF-8 and back gave 512 bytes: every byte from 128 up isn't valid UTF-8 on its own and became U+FFFD (`ef bf bd`). Never decode a body to a `String` before you know it's text.
- **Bug 2: the boundary inside the data.** With the short boundary `----b46`, the notes text contained `\r\n------b46X`, which is the delimiter followed by junk. The parser cut the notes after 5 of 49 bytes and then failed. A sender must choose a long random boundary and (ideally) check it doesn't occur; browsers use long random strings, as I know it.
- **A cut-off body is refused**, not accepted with the parts seen so far: 3 complete parts had arrived, but the body ended inside the 4th part's headers. Treat an upload as complete only after the close delimiter.

## 4. Do you need multipart at all?
> **In one line:** multipart is for HTML forms; APIs can send the raw file as the body, or upload straight to storage with a pre-signed URL.
>
> **Picture:** sending a parcel inside an envelope with a letter, vs sending just the parcel.

| Way | Body | Good for | Watch out |
|---|---|---|---|
| `multipart/form-data` | parts with headers | browser forms, file plus fields | parsing, the boundary, temp files |
| Raw body (`PUT /files/{id}`, `Content-Type: image/png`) | just the bytes | APIs, mobile apps | metadata goes in headers or a separate call |
| Pre-signed URL to object storage | the client uploads straight to S3/GCS | big files: your servers never see the bytes | the URL is a short-lived secret; confirm the upload afterwards (as I know these services, not run) |
| Chunked resumable (§7) | one chunk per request | mobile, huge files | you keep the upload state |
| Base64 in JSON | text | tiny files only | 33% bigger, and the whole thing in memory |

## 5. Downloads: Range, 206, 416, ETag and If-Range on a real server
> **In one line:** a range is "give me bytes a to b"; the answer says exactly which bytes it gives and how big the file is; the ETag makes sure a resumed download doesn't mix two versions.
>
> **Picture:** asking the library for pages 200 to 250 of a book, and checking it's the same edition you started.

```java
import com.sun.net.httpserver.*; import java.net.*; import java.net.http.*; import java.security.MessageDigest; import java.util.*; import java.util.regex.*;
public class RangeServer {                                                      // downloads: Range, 206, 416, ETag, If-None-Match, If-Range
    static final byte[] FILE = new byte[1_000_000]; static String ETAG;
    static String sha(byte[] b, int from, int to) throws Exception { MessageDigest d = MessageDigest.getInstance("SHA-256"); d.update(b, from, to - from); return HexFormat.of().formatHex(d.digest()); }
    static final Pattern ONE = Pattern.compile("bytes=(\\d*)-(\\d*)");
    static long[] range(String h, long size) {                                  // null = ignore the header (serve 200); {-1} = 416; else {first, last}
        if (h == null) return null; Matcher m = ONE.matcher(h.trim()); if (!m.matches()) return null;   // several ranges or bad syntax: allowed to ignore
        String a = m.group(1), b = m.group(2);
        if (a.isEmpty()) { if (b.isEmpty()) return null; long n = Long.parseLong(b); if (n == 0) return new long[]{-1}; return new long[]{Math.max(0, size - n), size - 1}; }   // suffix: the last n bytes
        long first = Long.parseLong(a), last = b.isEmpty() ? size - 1 : Long.parseLong(b);
        if (first >= size) return new long[]{-1};                                // nothing to send (checked first: with an open end, last = size - 1 < first)
        if (last < first) return null;                                           // invalid: ignore it
        return new long[]{first, Math.min(last, size - 1)};                      // a last byte past the end is cut to the end
    }
    static void handle(HttpExchange x) throws java.io.IOException {
        Headers in = x.getRequestHeaders(), out = x.getResponseHeaders(); boolean head = x.getRequestMethod().equals("HEAD");
        out.set("Accept-Ranges", "bytes"); out.set("ETag", ETAG);
        String inm = in.getFirst("If-None-Match");
        if (inm != null && (inm.equals(ETAG) || inm.equals("*"))) { x.sendResponseHeaders(304, -1); x.close(); return; }
        long[] r = range(in.getFirst("Range"), FILE.length);
        String ifr = in.getFirst("If-Range"); if (r != null && ifr != null && !ifr.equals(ETAG)) r = null;   // the file changed since: send all of it
        if (r != null && r[0] == -1) { out.set("Content-Range", "bytes */" + FILE.length); x.sendResponseHeaders(416, -1); x.close(); return; }
        int from = r == null ? 0 : (int) r[0], to = r == null ? FILE.length : (int) r[1] + 1;
        if (r != null) out.set("Content-Range", "bytes " + from + "-" + (to - 1) + "/" + FILE.length);
        int code = r == null ? 200 : 206;
        if (head) { out.set("Content-Length", String.valueOf(to - from)); x.sendResponseHeaders(code, -1); x.close(); return; }
        x.sendResponseHeaders(code, to - from); try (var os = x.getResponseBody()) { os.write(FILE, from, to - from); }
    }
    public static void main(String[] a) throws Exception {
        for (int i = 0; i < FILE.length; i++) FILE[i] = (byte) (i * 31 % 251); ETAG = "\"" + sha(FILE, 0, FILE.length).substring(0, 16) + "\"";
        HttpServer s = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0); s.createContext("/file", RangeServer::handle); s.start();
        HttpClient c = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build(); URI u = URI.create("http://127.0.0.1:" + s.getAddress().getPort() + "/file");
        System.out.println("file: 1,000,000 bytes, ETag " + ETAG);
        String[][] cases = {
            {"plain GET", null}, {"first 100 bytes", "Range: bytes=0-99"}, {"from 999,990 to the end", "Range: bytes=999990-"}, {"the last 500 bytes", "Range: bytes=-500"},
            {"last byte past the end", "Range: bytes=999999-2000000"}, {"starts past the end", "Range: bytes=1000000-"}, {"last before first", "Range: bytes=500-100"},
            {"two ranges", "Range: bytes=0-9,20-29"}, {"a suffix of 0 bytes", "Range: bytes=-0"}, {"cached copy is current", "If-None-Match: " + ETAG},
            {"resume, file unchanged", "Range: bytes=600000-|If-Range: " + ETAG}, {"resume, file changed", "Range: bytes=600000-|If-Range: \"0000000000000000\""},
            {"HEAD with a range", "HEAD|Range: bytes=10-19"}};
        for (String[] k : cases) {
            HttpRequest.Builder b = HttpRequest.newBuilder(u); boolean head = false;
            if (k[1] != null) for (String h : k[1].split("\\|")) { if (h.equals("HEAD")) { head = true; continue; } int i = h.indexOf(": "); b.header(h.substring(0, i), h.substring(i + 2)); }
            if (head) b.method("HEAD", HttpRequest.BodyPublishers.noBody());
            HttpResponse<byte[]> r = c.send(b.build(), HttpResponse.BodyHandlers.ofByteArray());
            String cr = r.headers().firstValue("Content-Range").orElse("-"), cl = r.headers().firstValue("Content-Length").orElse("-");
            String check = "";
            if (r.statusCode() == 206 && !head) { Matcher m = Pattern.compile("bytes (\\d+)-(\\d+)/").matcher(cr); m.find(); int f = Integer.parseInt(m.group(1)), l = Integer.parseInt(m.group(2));
                check = Arrays.equals(r.body(), Arrays.copyOfRange(FILE, f, l + 1)) ? ", bytes match" : ", BYTES DIFFER"; }
            if (r.statusCode() == 200) check = Arrays.equals(r.body(), FILE) ? ", whole file" : ", WRONG BODY";
            System.out.printf("  %-24s %-40s -> %d, Content-Range %s, Content-Length %s, body %,d bytes%s%n", k[0], k[1] == null ? "" : k[1].replace("|", " + "), r.statusCode(), cr, cl, r.body().length, check);
        }
        java.io.ByteArrayOutputStream got = new java.io.ByteArrayOutputStream(); int parts = 0;
        for (int from = 0; from < FILE.length; from += 300_000) {                  // a download that stops and resumes, 300,000 bytes at a time
            HttpResponse<byte[]> r = c.send(HttpRequest.newBuilder(u).header("Range", "bytes=" + from + "-" + (from + 299_999)).header("If-Range", ETAG).build(), HttpResponse.BodyHandlers.ofByteArray());
            got.writeBytes(r.body()); parts++;
        }
        System.out.println("download in " + parts + " pieces of up to 300,000 bytes: " + got.size() + " bytes, SHA-256 equal to the file: " + sha(got.toByteArray(), 0, got.size()).equals(sha(FILE, 0, FILE.length)));
        s.stop(0);
    }
}
```

Real output (JDK 21):

```text
file: 1,000,000 bytes, ETag "5bbd0a747cc6a968"
  plain GET                                                         -> 200, Content-Range -, Content-Length 1000000, body 1,000,000 bytes, whole file
  first 100 bytes          Range: bytes=0-99                        -> 206, Content-Range bytes 0-99/1000000, Content-Length 100, body 100 bytes, bytes match
  from 999,990 to the end  Range: bytes=999990-                     -> 206, Content-Range bytes 999990-999999/1000000, Content-Length 10, body 10 bytes, bytes match
  the last 500 bytes       Range: bytes=-500                        -> 206, Content-Range bytes 999500-999999/1000000, Content-Length 500, body 500 bytes, bytes match
  last byte past the end   Range: bytes=999999-2000000              -> 206, Content-Range bytes 999999-999999/1000000, Content-Length 1, body 1 bytes, bytes match
  starts past the end      Range: bytes=1000000-                    -> 416, Content-Range bytes */1000000, Content-Length 0, body 0 bytes
  last before first        Range: bytes=500-100                     -> 200, Content-Range -, Content-Length 1000000, body 1,000,000 bytes, whole file
  two ranges               Range: bytes=0-9,20-29                   -> 200, Content-Range -, Content-Length 1000000, body 1,000,000 bytes, whole file
  a suffix of 0 bytes      Range: bytes=-0                          -> 416, Content-Range bytes */1000000, Content-Length 0, body 0 bytes
  cached copy is current   If-None-Match: "5bbd0a747cc6a968"        -> 304, Content-Range -, Content-Length -, body 0 bytes
  resume, file unchanged   Range: bytes=600000- + If-Range: "5bbd0a747cc6a968" -> 206, Content-Range bytes 600000-999999/1000000, Content-Length 400000, body 400,000 bytes, bytes match
  resume, file changed     Range: bytes=600000- + If-Range: "0000000000000000" -> 200, Content-Range -, Content-Length 1000000, body 1,000,000 bytes, whole file
  HEAD with a range        HEAD + Range: bytes=10-19                -> 206, Content-Range bytes 10-19/1000000, Content-Length 10, body 0 bytes
download in 4 pieces of up to 300,000 bytes: 1000000 bytes, SHA-256 equal to the file: true
```

| Request | Rule | Answer |
|---|---|---|
| `bytes=0-99` | both ends included | 206, 100 bytes |
| `bytes=999990-` | open end: to the last byte | 206, 10 bytes |
| `bytes=-500` | suffix: the last 500 | 206, `999500-999999` |
| `bytes=999999-2000000` | an end past the file is cut to the end | 206, 1 byte |
| `bytes=1000000-` | starts at or past the end | 416, `Content-Range: bytes */1000000` |
| `bytes=-0` | a suffix of zero bytes | 416 |
| `bytes=500-100` | last before first: invalid | header ignored, 200 whole file |
| `bytes=0-9,20-29` | several ranges | allowed to ignore: 200 (or answer `multipart/byteranges`; this server doesn't) |
| `If-None-Match: <current ETag>` | client's copy is current | 304, no body |
| `If-Range` with the current ETag | resume | 206 |
| `If-Range` with an old ETag | file changed since the first part | 200, whole file, so nothing gets mixed |
| `HEAD` with a range | headers only | 206 headers, `Content-Length: 10`, no body |

- **The bug the run found.** The order of the checks matters: "starts past the end" must come before "last before first", because an open-ended range gets `last = size − 1`, which is smaller than a `first` past the end. My first version sent the whole 1 MB file for `bytes=1000000-`. A client resuming a download that was already complete would then append the whole file again.
- **The resume.** Four requests of up to 300,000 bytes with `If-Range` rebuilt the file exactly (SHA-256 equal). Download managers and video players do this; CDNs cache and serve ranges (system design Day 33).
- **The rules come from RFC 9110 as I know it:** a syntactically invalid range is ignored, an unsatisfiable one gets 416, and a server may ignore `Range` entirely.

## 6. A 100 MB upload to a server with a 64 MB heap (timed)
> **In one line:** reading the whole body into memory fails as soon as the file is bigger than the heap; streaming through a 64 KB buffer handles any size with about the same memory; and refusing by size before reading is the cheapest answer of all.
>
> **Picture:** filling a bathtub from a fire hose vs letting the water run down the drain as it arrives.

```java
import com.sun.net.httpserver.*; import java.io.*; import java.lang.management.*; import java.net.*; import java.net.http.*; import java.nio.file.*; import java.security.MessageDigest; import java.util.*;
public class BigUpload {                                                        // a 100 MB upload to a server with a 64 MB heap: buffer it, or stream it
    static final long SIZE = 100L * 1024 * 1024, LIMIT = 10L * 1024 * 1024;
    static class Gen extends InputStream {                                      // 100 MB of made-up bytes without holding them
        long pos = 0; final long n; Gen(long n) { this.n = n; }
        public int read() { return pos < n ? (int) (pos++ * 31 % 251) : -1; }
        public int read(byte[] b, int off, int len) { if (pos >= n) return -1; int k = (int) Math.min(len, n - pos); for (int i = 0; i < k; i++) b[off + i] = (byte) ((pos + i) * 31 % 251); pos += k; return k; }
    }
    static String hex(byte[] d) { return HexFormat.of().formatHex(d).substring(0, 16); }
    static long peakHeapMb() { long s = 0; for (MemoryPoolMXBean p : ManagementFactory.getMemoryPoolMXBeans()) if (p.getType() == MemoryType.HEAP) s += p.getPeakUsage().getUsed(); return s >> 20; }
    static void child(String mode, Path dir) throws Exception {
        HttpServer s = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        Object done = new Object();
        s.createContext("/up", x -> {
            for (MemoryPoolMXBean p : ManagementFactory.getMemoryPoolMXBeans()) p.resetPeakUsage();
            String msg; int code = 200;
            try {
                MessageDigest d = MessageDigest.getInstance("SHA-256"); InputStream in = x.getRequestBody();
                long declared = Long.parseLong(Optional.ofNullable(x.getRequestHeaders().getFirst("Content-Length")).orElse("-1"));
                if (mode.startsWith("limit") && declared > LIMIT) { code = 413; msg = "refused: Content-Length " + declared + " is over the " + (LIMIT >> 20) + " MB limit, body not read"; }
                else if (mode.equals("buffer")) {
                    byte[] all = in.readAllBytes(); d.update(all); msg = "read " + all.length + " bytes into one array, sha256 " + hex(d.digest());
                } else {
                    Path f = Files.createTempFile(dir, "up", ".part"); long n = 0; byte[] buf = new byte[64 * 1024];
                    try (OutputStream o = Files.newOutputStream(f)) { for (int k; (k = in.read(buf)) > 0; ) { o.write(buf, 0, k); d.update(buf, 0, k); n += k; } }
                    msg = "streamed " + n + " bytes to disk (" + Files.size(f) + " on disk), sha256 " + hex(d.digest()); Files.delete(f);
                }
            } catch (OutOfMemoryError e) { code = 500; msg = "OutOfMemoryError: " + e.getMessage(); }
              catch (Exception e) { code = 500; msg = e.toString(); }
            msg += "; server peak heap " + peakHeapMb() + " MB"; System.out.println("SERVER " + code + " " + msg); System.out.flush();
            byte[] b = msg.getBytes(); x.sendResponseHeaders(code, b.length); try (OutputStream o = x.getResponseBody()) { o.write(b); }
            synchronized (done) { done.notifyAll(); }
        });
        s.start(); System.out.println("PORT " + s.getAddress().getPort()); System.out.flush();
        synchronized (done) { done.wait(120_000); } Thread.sleep(200); s.stop(0); System.exit(0);
    }
    public static void main(String[] a) throws Exception {
        if (a.length > 0) { child(a[1], Path.of(a[2])); return; }
        MessageDigest d = MessageDigest.getInstance("SHA-256"); byte[] buf = new byte[1 << 16]; Gen g = new Gen(SIZE); for (int k; (k = g.read(buf, 0, buf.length)) > 0; ) d.update(buf, 0, k);
        String want = hex(d.digest()); Path dir = Files.createTempDirectory("b46up");
        System.out.println("upload: " + (SIZE >> 20) + " MB, sha256 " + want + "; each server runs in its own JVM with -Xmx64m");
        String cp = System.getProperty("java.class.path", ""), jvm = ProcessHandle.current().info().command().orElse("java");
        String[][] modes = {{"buffer", "readAllBytes() into memory"}, {"stream", "64 KB buffer to a temp file"}, {"limit", "check Content-Length first"}, {"limit100", "same, client sends Expect: 100-continue"}};
        try {
            for (String[] m : modes) {
                List<String> cmd = new ArrayList<>(List.of(jvm, "-Xmx64m"));
                if (!cp.isEmpty() && new File(cp.split(File.pathSeparator)[0], "BigUpload.class").exists()) cmd.addAll(List.of("-cp", cp, "BigUpload")); else cmd.add("BigUpload.java");
                cmd.addAll(List.of("child", m[0], dir.toString()));
                Process pr = new ProcessBuilder(cmd).redirectErrorStream(true).start(); BufferedReader rd = new BufferedReader(new InputStreamReader(pr.getInputStream()));
                String line = rd.readLine(); int port = Integer.parseInt(line.substring(5));
                HttpClient c = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
                HttpRequest.Builder rb = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/up")).timeout(java.time.Duration.ofSeconds(60))
                    .POST(HttpRequest.BodyPublishers.fromPublisher(HttpRequest.BodyPublishers.ofInputStream(() -> new Gen(SIZE)), SIZE));
                if (m[0].equals("limit100")) rb.expectContinue(true);
                long t0 = System.nanoTime(); String res;
                try { HttpResponse<String> r = c.send(rb.build(), HttpResponse.BodyHandlers.ofString()); res = r.statusCode() + " " + r.body(); }
                catch (IOException e) { res = "client error: " + e.getClass().getSimpleName() + (e.getMessage() != null ? ": " + e.getMessage() : ""); }
                long ms = (System.nanoTime() - t0) / 1_000_000;
                if (!pr.waitFor(20, java.util.concurrent.TimeUnit.SECONDS)) pr.destroyForcibly();
                String srv = "(no line)"; for (String l; (l = rd.readLine()) != null; ) if (l.startsWith("SERVER ")) srv = l.substring(7);
                System.out.printf("  %-8s (%s): %,6d ms%n      client saw: %s%s%n      server did: %s%n", m[0], m[1], ms, res.length() > 160 ? res.substring(0, 160) + "..." : res, res.contains(want) ? " [sha matches]" : "", srv);
            }
        } finally { try (var st = Files.list(dir)) { st.forEach(p -> p.toFile().delete()); } Files.delete(dir); }
    }
}
```

Real output (JDK 21):

```text
upload: 100 MB, sha256 a1d4ef41d853374e; each server runs in its own JVM with -Xmx64m
  buffer   (readAllBytes() into memory):    278 ms
      client saw: client error: IOException: fixed content-length: 57, bytes received: 0
      server did: 500 OutOfMemoryError: Java heap space; server peak heap 88 MB
  stream   (64 KB buffer to a temp file):    367 ms
      client saw: 200 streamed 104857600 bytes to disk (104857600 on disk), sha256 a1d4ef41d853374e; server peak heap 4 MB [sha matches]
      server did: 200 streamed 104857600 bytes to disk (104857600 on disk), sha256 a1d4ef41d853374e; server peak heap 4 MB
  limit    (check Content-Length first):     62 ms
      client saw: 413 refused: Content-Length 104857600 is over the 10 MB limit, body not read; server peak heap 4 MB
      server did: 413 refused: Content-Length 104857600 is over the 10 MB limit, body not read; server peak heap 4 MB
  limit100 (same, client sends Expect: 100-continue):     67 ms
      client saw: client error: IOException: HTTP/1.1 header parser received no bytes
      server did: 413 refused: Content-Length 104857600 is over the 10 MB limit, body not read; server peak heap 4 MB
```

Results over 7 runs (6 before the build plus the one pasted above):

| Server | Outcome (same in all 7 runs) | Time | Server heap (sum of per-pool peaks) |
|---|---|---|---|
| `readAllBytes()` | **OutOfMemoryError**; client saw only an IOException | 242–278 ms | 88 MB |
| stream, 64 KB buffer to a temp file | 200, all 104,857,600 bytes, SHA-256 matches | 324–373 ms | 4 MB |
| refuse by `Content-Length` before reading | 413 reached the client | 60–64 ms | 3–4 MB |
| same, client sends `Expect: 100-continue` | server sent 413; client error "header parser received no bytes" | 59–67 ms | 3–4 MB |

- **Why buffering dies.** `readAllBytes()` grows an array by doubling and copying, so near the end it holds the old and the new array at once: a 100 MB body needs well over 100 MB, and the heap was 64 MB. Under load, ten 10 MB uploads at once do the same to a bigger heap.
- **About the heap column:** it adds up each memory pool's highest use, and pools peak at different moments, so it can exceed `-Xmx` (the buffer row does). Read it as "a lot" vs "a little", not as an exact figure. Started from the source file (`java BigUpload.java`), each child JVM also compiles the program first, and my first runs that way showed 23–24 MB for streaming and 95 MB for buffering; the table is from compiled classes.
- **Streaming** used about the same memory as doing nothing (compare the 413 row), for a 100 MB file; it would for 100 GB too. It wrote to a temp file and computed the SHA-256 on the way; in production you'd stream to object storage and keep the hash to check integrity.
- **Refuse early.** Check `Content-Length` against the limit before reading. A chunked upload has no `Content-Length`, so also count bytes while streaming and stop at the limit. Spring Boot's `spring.servlet.multipart.max-file-size` and `max-request-size` are the usual settings, as I know them (not run here; config "not run").
- **The client didn't see the 500.** When a server answers without reading the body and closes, the client may get an error instead of the answer. Give the client a way to know the limit beforehand (documentation, a pre-check endpoint), and test what your actual client sees.
- **`Expect: 100-continue`** is meant to avoid sending a huge body that will be refused. With this JDK client and JDK server it produced a client error in all 7 runs, even though the server sent 413. I didn't find the cause; don't assume a header works in your stack until you've seen it work.

## 7. Resumable uploads: offsets, HEAD, and why the server's number wins
> **In one line:** each chunk says the offset it starts at; the server refuses a chunk that doesn't start where its data ends; after any failure the client asks the server for its offset and continues from there.
>
> **Picture:** filling a numbered photo album; after an interruption you look at the last filled page instead of guessing.

```java
import com.sun.net.httpserver.*; import java.io.*; import java.net.*; import java.net.http.*; import java.security.MessageDigest; import java.util.*;
public class Resumable {                                                        // a resumable upload (tus-style): create, PATCH at an offset, HEAD to resume
    static final Map<String, ByteArrayOutputStream> store = new HashMap<>(); static final Map<String, Long> length = new HashMap<>();
    static int patches = 0; static final Map<Integer, Integer> faults = Map.of(2, 100_000, 5, 0, 6, 37_123);   // PATCH number -> bytes kept before the "connection drops"
    static final List<String> log = new ArrayList<>(); static boolean checkOffset = true;
    static synchronized void handle(HttpExchange x) throws IOException {
        String m = x.getRequestMethod(), path = x.getRequestURI().getPath(); Headers in = x.getRequestHeaders(), out = x.getResponseHeaders();
        byte[] body = x.getRequestBody().readAllBytes(); int code; String note = "";
        if (m.equals("POST") && path.equals("/uploads")) {
            String id = "u" + (store.size() + 1); store.put(id, new ByteArrayOutputStream()); length.put(id, Long.parseLong(in.getFirst("Upload-Length")));
            out.set("Location", "/uploads/" + id); code = 201;
        } else {
            String id = path.substring("/uploads/".length()); ByteArrayOutputStream f = store.get(id);
            if (f == null) code = 404;
            else if (m.equals("HEAD")) { out.set("Upload-Offset", String.valueOf(f.size())); out.set("Upload-Length", String.valueOf(length.get(id))); code = 200; }
            else if (m.equals("PATCH")) {
                long off = Long.parseLong(in.getFirst("Upload-Offset")); patches++;
                if (checkOffset && off != f.size()) { code = 409; note = " (server has " + f.size() + ")"; }   // the client's idea of the offset is wrong: refuse, don't guess
                else if (f.size() + body.length > length.get(id)) code = 413;
                else if (faults.containsKey(patches)) { int keep = Math.min(faults.get(patches), body.length); f.write(body, 0, keep); code = 500; note = " (kept " + keep + " of " + body.length + ", then the connection dropped)"; }
                else { f.write(body, 0, body.length); code = 204; }
                out.set("Upload-Offset", String.valueOf(f.size()));
            } else code = 405;
        }
        log.add(m + " " + path + (in.getFirst("Upload-Offset") != null ? " @" + in.getFirst("Upload-Offset") : "") + (body.length > 0 ? " " + body.length + " bytes" : "") + " -> " + code + note);
        x.sendResponseHeaders(code, -1); x.close();
    }
    static String sha(byte[] b) throws Exception { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b)).substring(0, 16); }
    public static void main(String[] a) throws Exception {
        byte[] file = new byte[1_000_000]; for (int i = 0; i < file.length; i++) file[i] = (byte) (i * 131 % 257);
        HttpServer s = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0); s.createContext("/uploads", Resumable::handle); s.start();
        String base = "http://127.0.0.1:" + s.getAddress().getPort(); HttpClient c = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
        HttpResponse<Void> r = c.send(HttpRequest.newBuilder(URI.create(base + "/uploads")).header("Upload-Length", "" + file.length).POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.discarding());
        URI up = URI.create(base + r.headers().firstValue("Location").get()); int chunk = 256 * 1024; long off = 0; int sent = 0, resumes = 0; long resent = 0;
        while (off < file.length) {
            int n = (int) Math.min(chunk, file.length - off);
            HttpResponse<Void> p = c.send(HttpRequest.newBuilder(up).header("Upload-Offset", "" + off).method("PATCH", HttpRequest.BodyPublishers.ofByteArray(file, (int) off, n)).build(), HttpResponse.BodyHandlers.discarding());
            sent += n;
            if (p.statusCode() == 204) { off += n; continue; }
            HttpResponse<Void> h = c.send(HttpRequest.newBuilder(up).method("HEAD", HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.discarding());
            long server = Long.parseLong(h.headers().firstValue("Upload-Offset").get()); resent += off + n - server; off = server; resumes++;   // continue from what the server really has
        }
        HttpResponse<Void> stale = c.send(HttpRequest.newBuilder(up).header("Upload-Offset", "262144").method("PATCH", HttpRequest.BodyPublishers.ofByteArray(file, 262144, 1000)).build(), HttpResponse.BodyHandlers.discarding());
        System.out.println("server log:"); for (String l : log) System.out.println("  " + l);
        byte[] got = store.get("u1").toByteArray();
        System.out.printf("client: %,d bytes sent for a %,d-byte file (%,d sent twice), %d resumes, a late duplicate PATCH got %d%n", sent, file.length, resent, resumes, stale.statusCode());
        System.out.println("stored " + got.length + " bytes, sha256 " + sha(got) + ", file sha256 " + sha(file) + ", equal: " + Arrays.equals(got, file));
        store.clear(); length.clear(); log.clear(); patches = 0; checkOffset = false;   // the naive pair: the server appends whatever comes, the client resends the failed chunk
        r = c.send(HttpRequest.newBuilder(URI.create(base + "/uploads")).header("Upload-Length", "" + (2 * file.length)).POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.discarding());
        up = URI.create(base + r.headers().firstValue("Location").get()); off = 0; int retries = 0;
        while (off < file.length) {
            int n = (int) Math.min(chunk, file.length - off);
            HttpResponse<Void> p = c.send(HttpRequest.newBuilder(up).header("Upload-Offset", "" + off).method("PATCH", HttpRequest.BodyPublishers.ofByteArray(file, (int) off, n)).build(), HttpResponse.BodyHandlers.discarding());
            if (p.statusCode() == 204) off += n; else retries++;                    // just try the same chunk again
        }
        byte[] bad = store.get("u1").toByteArray(); int firstDiff = -1; for (int i = 0; i < Math.min(bad.length, file.length); i++) if (bad[i] != file[i]) { firstDiff = i; break; }
        System.out.printf("naive (no offset check, resend the chunk): %d retries, stored %,d bytes, equal: %s, first wrong byte at %,d%n", retries, bad.length, Arrays.equals(bad, file), firstDiff);
        s.stop(0);
    }
}
```

Real output (JDK 21):

```text
server log:
  POST /uploads -> 201
  PATCH /uploads/u1 @0 262144 bytes -> 204
  PATCH /uploads/u1 @262144 262144 bytes -> 500 (kept 100000 of 262144, then the connection dropped)
  HEAD /uploads/u1 -> 200
  PATCH /uploads/u1 @362144 262144 bytes -> 204
  PATCH /uploads/u1 @624288 262144 bytes -> 204
  PATCH /uploads/u1 @886432 113568 bytes -> 500 (kept 0 of 113568, then the connection dropped)
  HEAD /uploads/u1 -> 200
  PATCH /uploads/u1 @886432 113568 bytes -> 500 (kept 37123 of 113568, then the connection dropped)
  HEAD /uploads/u1 -> 200
  PATCH /uploads/u1 @923555 76445 bytes -> 204
  PATCH /uploads/u1 @262144 1000 bytes -> 409 (server has 1000000)
client: 1,352,157 bytes sent for a 1,000,000-byte file (352,157 sent twice), 3 resumes, a late duplicate PATCH got 409
stored 1000000 bytes, sha256 2e5f3bec64a0237a, file sha256 2e5f3bec64a0237a, equal: true
naive (no offset check, resend the chunk): 3 retries, stored 1,137,123 bytes, equal: false, first wrong byte at 362,144
```

- **The protocol** (tus-like, as I know tus): `POST /uploads` with `Upload-Length` creates an upload and returns its URL; `PATCH` with `Upload-Offset` appends a chunk; `HEAD` returns the current `Upload-Offset`.
- **Partial writes are the normal case.** The "connection drops" here kept 100,000 bytes of a chunk, 0 bytes of another, and 37,123 bytes of a retry. The client can't know how much arrived, so after each failure it asks with `HEAD` and continues from the server's offset: 3 resumes, 352,157 bytes sent twice, and the stored file equals the original.
- **The offset check protects the file.** A late duplicate `PATCH` at offset 262,144 got 409 (the server already had 1,000,000). Without the check, the naive pair (the server appends whatever comes, the client resends the failed chunk) stored 1,137,123 bytes: the kept pieces of the failed chunks stayed in the file, and it is wrong from byte 362,144, exactly where the first partial chunk ended.
- **Finish with a checksum.** The client sends the SHA-256 (or the server returns it) and both compare; S3 multipart uploads do this per part with ETags, as I know them.
- **Chunk size:** small chunks waste requests; big chunks lose more on each failure. A few MB is common for mobile; S3 multipart requires at least 5 MB per part except the last, as I know it.

## 8. File names and types you must not trust
> **In one line:** the uploaded name is user input; clean it for display, never use it as a path, and decide the type from the bytes, not the extension or the `Content-Type` header.
>
> **Picture:** a parcel labelled "books" that ticks.

```java
import java.nio.charset.StandardCharsets; import java.text.Normalizer; import java.util.*;
public class SafeNames {                                                        // never trust an uploaded file's name or its claimed type
    static final Set<String> RESERVED = new HashSet<>(List.of("CON", "PRN", "AUX", "NUL", "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9", "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9"));
    static String clean(String raw) {                                           // a name that is safe to SHOW and to put in Content-Disposition; never used as a path
        String s = Normalizer.normalize(raw, Normalizer.Form.NFC);
        s = s.substring(Math.max(s.lastIndexOf('/'), s.lastIndexOf('\\')) + 1);  // keep only the last path segment
        StringBuilder b = new StringBuilder();
        s.codePoints().forEach(cp -> { if (cp < 0x20 || cp == 0x7f) return; b.appendCodePoint("<>:\"|?*".indexOf(cp) >= 0 ? '_' : cp); });
        s = b.toString().strip(); while (s.endsWith(".") || s.endsWith(" ")) s = s.substring(0, s.length() - 1);
        if (s.isEmpty()) return "file";
        int dot = s.lastIndexOf('.'); String stem = dot > 0 ? s.substring(0, dot) : s, ext = dot > 0 ? s.substring(dot) : "";
        if (RESERVED.contains(stem.toUpperCase())) stem = "_" + stem;
        while ((stem + ext).getBytes(StandardCharsets.UTF_8).length > 255) stem = stem.substring(0, stem.offsetByCodePoints(stem.length(), -1));   // cut whole characters, keep the extension
        return stem + ext;
    }
    static String sniff(byte[] b) {
        String head = new String(b, 0, Math.min(b.length, 64), StandardCharsets.ISO_8859_1);
        if (b.length >= 8 && (b[0] & 0xff) == 0x89 && head.startsWith("PNG", 1) && b[4] == 0x0d && b[5] == 0x0a && b[6] == 0x1a && b[7] == 0x0a) return "png";
        if (b.length >= 3 && (b[0] & 0xff) == 0xff && (b[1] & 0xff) == 0xd8 && (b[2] & 0xff) == 0xff) return "jpeg";
        if (head.startsWith("%PDF-")) return "pdf";
        if (head.startsWith("PK\u0003\u0004")) return "zip";
        if (head.startsWith("GIF87a") || head.startsWith("GIF89a")) return "gif";
        String low = head.stripLeading().toLowerCase();
        if (low.startsWith("<svg") || low.startsWith("<?xml")) return "svg/xml";
        if (low.startsWith("<!doctype html") || low.startsWith("<html") || low.startsWith("<script")) return "html";
        if (head.startsWith("MZ")) return "windows exe";
        return "unknown";
    }
    static final Map<String, String> EXT = Map.of(".png", "png", ".jpg", "jpeg", ".jpeg", "jpeg", ".pdf", "pdf");   // the only types this service accepts
    static String decide(String name, byte[] data) {
        String c = clean(name), ext = c.contains(".") ? c.substring(c.lastIndexOf('.')).toLowerCase() : "", kind = sniff(data), want = EXT.get(ext);
        if (want == null) return "reject: extension \"" + ext + "\" not allowed";
        if (!kind.equals(want)) return "reject: content is " + kind + ", name says " + want;
        return "accept as " + kind;
    }
    static byte[] bytes(int... v) { byte[] b = new byte[v.length]; for (int i = 0; i < v.length; i++) b[i] = (byte) v[i]; return b; }
    public static void main(String[] a) {
        byte[] png = bytes(0x89, 'P', 'N', 'G', 0x0d, 0x0a, 0x1a, 0x0a, 0, 0, 0, 13), jpg = bytes(0xff, 0xd8, 0xff, 0xe0, 0, 16), pdf = "%PDF-1.7\n".getBytes(StandardCharsets.ISO_8859_1);
        byte[] html = "<html><script>alert(1)</script></html>".getBytes(StandardCharsets.UTF_8), svg = "<svg xmlns=\"http://www.w3.org/2000/svg\" onload=\"alert(1)\"/>".getBytes(StandardCharsets.UTF_8), exe = bytes('M', 'Z', 0x90, 0);
        String nfd = "re\u0301sume\u0301.pdf", longName = "a".repeat(300) + ".png", longUtf = "₹".repeat(100) + ".pdf";
        Object[][] cases = {{"report.pdf", pdf}, {"../../etc/passwd", pdf}, {"..\\..\\boot.ini.pdf", pdf}, {"photo.jpg.exe", exe}, {"CON.png", png}, {"inv\u0000oice.pdf", pdf},
            {"what?.jpg", jpg}, {"trailing dots... ", png}, {nfd, pdf}, {longName, png}, {longUtf, pdf}, {"invoice.pdf", png}, {"cat.png", html}, {"logo.svg", svg}, {"..", png}};
        System.out.printf("%-26s %-28s %-12s %s%n", "uploaded name (escaped)", "cleaned display name", "sniffed", "decision");
        for (Object[] k : cases) {
            String n = (String) k[0], esc = n.replace("\u0000", "\\0").replace("\u0301", "\\u0301"); String c = clean(n);
            String shown = c.length() > 26 ? c.substring(0, 10) + "…(" + c.length() + " chars, " + c.getBytes(StandardCharsets.UTF_8).length + " bytes)" : c;
            System.out.printf("%-26s %-28s %-12s %s%n", esc.length() > 26 ? esc.substring(0, 12) + "…(" + esc.length() + ")" : esc, shown, sniff((byte[]) k[1]), decide(n, (byte[]) k[1]));
        }
        System.out.println("résumé.pdf typed two ways: NFD " + nfd.getBytes(StandardCharsets.UTF_8).length + " bytes, NFC " + clean(nfd).getBytes(StandardCharsets.UTF_8).length + " bytes; equal as Java strings before cleaning: " + nfd.equals("résumé.pdf") + ", after: " + clean(nfd).equals("résumé.pdf"));
        System.out.println("store under a generated key, never the name: uploads/2026/12/" + UUID.nameUUIDFromBytes("report.pdf#1".getBytes()) + " (UUID from fixed bytes here so the output repeats; use a random one)");
    }
}
```

Real output (JDK 21):

```text
uploaded name (escaped)    cleaned display name         sniffed      decision
report.pdf                 report.pdf                   pdf          accept as pdf
../../etc/passwd           passwd                       pdf          reject: extension "" not allowed
..\..\boot.ini.pdf         boot.ini.pdf                 pdf          accept as pdf
photo.jpg.exe              photo.jpg.exe                windows exe  reject: extension ".exe" not allowed
CON.png                    _CON.png                     png          accept as png
inv\0oice.pdf              invoice.pdf                  pdf          accept as pdf
what?.jpg                  what_.jpg                    jpeg         accept as jpeg
trailing dots...           trailing dots                png          reject: extension "" not allowed
re\u0301sume\u0301.pdf     résumé.pdf                   pdf          accept as pdf
aaaaaaaaaaaa…(304)         aaaaaaaaaa…(255 chars, 255 bytes) png          accept as png
₹₹₹₹₹₹₹₹₹₹₹₹…(104)         ₹₹₹₹₹₹₹₹₹₹…(87 chars, 253 bytes) pdf          accept as pdf
invoice.pdf                invoice.pdf                  png          reject: content is png, name says pdf
cat.png                    cat.png                      html         reject: content is html, name says png
logo.svg                   logo.svg                     svg/xml      reject: extension ".svg" not allowed
..                         file                         png          reject: extension "" not allowed
résumé.pdf typed two ways: NFD 14 bytes, NFC 12 bytes; equal as Java strings before cleaning: false, after: true
store under a generated key, never the name: uploads/2026/12/d89ae31f-4d41-3b0c-ad72-e044a9f49441 (UUID from fixed bytes here so the output repeats; use a random one)
```

- **Path tricks:** `../../etc/passwd` and `..\..\boot.ini.pdf` became `passwd` and `boot.ini.pdf`: only the last segment is kept, for both kinds of slash. But the real defence is not using the name in a path at all: store under a generated key (the last line) and keep the cleaned name only to show and to send back in `Content-Disposition`.
- **Characters:** control characters (here a NUL inside the name) are removed; `<>:"|?*` become `_`; trailing dots and spaces go (Windows drops them, as I know it); Windows device names like `CON` get a prefix.
- **Unicode:** `résumé.pdf` typed on a Mac may arrive as NFD (14 bytes) and on Windows as NFC (12 bytes); they look the same and aren't equal as strings until normalized. Normalize to NFC before comparing or de-duplicating names.
- **Length:** cut to 255 UTF-8 **bytes** (the usual file system limit, as I know it), keeping the extension and whole characters: 100 rupee signs (3 bytes each) became 83 plus `.pdf`, 253 bytes.
- **Type:** the service accepts PNG, JPEG and PDF. `photo.jpg.exe` is rejected by its real (last) extension; `invoice.pdf` that is really a PNG and `cat.png` that is really HTML with a script are rejected by their first bytes. SVG is rejected because it can contain scripts and runs them when opened from your domain. Serving user files from a separate domain and with `Content-Disposition: attachment` limits the damage of anything you missed.
- **Viruses:** scanning (for example with ClamAV) happens after upload and before the file is made available, as I know it; not run here.

## 9. Real systems (as I know them, not run)
> **In one line:** what the common stacks do with these rules.
>
> **Picture:** other people's moving vans.

- **Spring Boot:** `MultipartFile` with `max-file-size` (1 MB by default, as I know it) and `max-request-size`; files above a threshold are written to a temp directory. For really big files, read the raw request stream instead.
- **nginx in front:** `client_max_body_size` (1 MB by default, as I know it) returns 413 before your app sees anything; `proxy_request_buffering off` streams to the app instead of buffering to disk.
- **S3:** pre-signed PUT URLs for single uploads; multipart upload (parts of 5 MB to 5 GB, up to 10,000 parts) for big ones, with a complete call that lists the part ETags; `Range` on GET.
- **tus:** an open protocol for resumable uploads with the `Upload-Offset` and `HEAD` design of §7.
- **Browsers:** `<input type=file>` plus `FormData` sends multipart; `fetch` with a `File` body sends it raw.

## 10. Java built-ins used today, explained
> **In one line:** what each JDK piece does inside, with an equivalent and its cost.
>
> **Picture:** the tools in the moving van.

| Built-in | What it does inside | Equivalent idea | Cost |
|---|---|---|---|
| `InputStream.readAllBytes()` | reads into a buffer that grows by doubling, then copies to an exact-size array | a `ByteArrayOutputStream` loop | O(n) memory, briefly about 2n |
| `in.read(buf)` loop with a 64 KB `byte[]` | each call returns 1..64 KB (or −1 at the end), not necessarily a full buffer | — | O(1) memory |
| `Files.newOutputStream` / `Files.createTempFile` | an unbuffered channel-backed stream; a uniquely named file | `FileOutputStream` | one system call per write |
| `MessageDigest.update(buf, 0, k)` | feeds bytes into SHA-256 without keeping them | hashing at the end | O(1) memory |
| `HttpRequest.BodyPublishers.fromPublisher(ofInputStream(...), length)` | streams an `InputStream` and sends a `Content-Length` | `ofByteArray` (all in memory) | O(buffer) memory |
| `HttpRequest.Builder.expectContinue(true)` | sends `Expect: 100-continue` and waits for `100` before the body | — | one extra round trip |
| `HttpExchange.sendResponseHeaders(code, -1)` | `-1` means no body; `0` would mean chunked of unknown length | — | — |
| `Normalizer.normalize(s, Form.NFC)` | composes "e" + U+0301 into "é" | — | O(n) |
| `String.offsetByCodePoints(i, -1)` | steps back one whole code point, never into the middle of a surrogate pair | `i - 1` (wrong for emoji) | O(1) |
| `UUID.randomUUID()` / `nameUUIDFromBytes` | 122 random bits / an MD5-based UUID from fixed bytes | a counter | O(1) |
| `HexFormat.of().formatHex(bytes)` | bytes to lowercase hex (JDK 17+) | `String.format("%02x")` loop | O(n) |
| `ProcessBuilder` + `ProcessHandle.current().info().command()` | starts a child JVM with the same `java` binary | `Runtime.exec` | a new process |

## 11. Common mistakes
> **In one line:** the upload bugs that reach production.
>
> **Picture:** a moving day that went wrong.

1. **`readAllBytes()` or `getBytes()` on an upload:** memory grows with the file; one big upload (or ten medium ones) takes the server down (§6).
2. **No size limit, or a limit checked only after reading.**
3. **Decoding the body as a String** before you know it's text: binary files corrupted (§3).
4. **A short or fixed boundary** in a hand-written multipart sender (§3).
5. **Using the uploaded file name as a path:** path traversal, overwrites, odd characters (§8).
6. **Trusting the extension or the `Content-Type` header** for the type (§8).
7. **Serving uploads from your main domain inline:** an uploaded HTML or SVG file runs scripts as your site.
8. **Range bugs:** "last" treated as exclusive, 200 instead of 416, or check order wrong (§5).
9. **Resuming without `If-Range`:** a file that changed in between is stitched from two versions.
10. **Resumable uploads that trust the client's offset**, or retry by resending the chunk: a corrupted file (§7).
11. **Temp files never deleted** after a failed or aborted upload: the disk fills over weeks.
12. **No checksum at the end:** a corrupted upload is stored and served as if it were fine.

## 12. Every-corner checklist
> **In one line:** tick these before you say "done".
>
> **Picture:** the checklist on the van door.

- [ ] Uploads are streamed with a fixed buffer, to disk or object storage.
- [ ] `Content-Length` checked before reading; bytes counted while reading (chunked bodies); 413 on both.
- [ ] Multipart parsed by a streaming parser; complete only after the close delimiter; temp files cleaned on failure.
- [ ] Stored under a generated key; the cleaned name only for display and `Content-Disposition`.
- [ ] Name: last segment, NFC, no control characters, reserved names handled, 255-byte limit.
- [ ] Type from magic bytes against an allow list; SVG and HTML refused or served as attachments from another domain.
- [ ] Downloads: `Accept-Ranges`, 206 with `Content-Range`, 416 with `bytes */size`, invalid ranges ignored, `If-Range` honoured, ETag + 304.
- [ ] Resumable uploads: the server's offset is the truth; mismatched offsets get 409; `HEAD` to resume; checksum at the end.
- [ ] Tested with the real client: what does it see when the server refuses early?

## 13. Interview questions with answers
> **In one line:** short, honest answers.
>
> **Picture:** flash cards.

1. **How do you handle a 2 GB upload?** Stream it in small buffers to object storage (or a temp file), never into memory; better, give the client a pre-signed URL so the bytes don't pass through your servers; for flaky networks, chunked resumable uploads.
2. **What does a multipart request look like?** `Content-Type: multipart/form-data; boundary=X`; parts that start with `--X`, have headers like `Content-Disposition: form-data; name="f"; filename="a.png"`, a blank line, the raw bytes; the body ends with `--X--`.
3. **Why can't the boundary appear in the data?** The parser would end the part there. Senders pick a long random boundary.
4. **How does resuming a download work?** `Range: bytes=N-` with `If-Range: <ETag>`; the server answers 206 with `Content-Range`, or 200 with the whole file if it changed.
5. **When does a server answer 416?** When the range starts at or after the end of the file (or a zero-length suffix); it sends `Content-Range: bytes */size`.
6. **Our server runs out of memory on uploads; why?** Something reads the whole body: `readAllBytes`, `getBytes()`, a JSON body with base64, or a framework setting that buffers in memory. Stream instead and set size limits.
7. **How do you do uploads on a flaky mobile connection?** Create an upload, send chunks with offsets, ask the server for its offset after any failure, finish with a checksum (tus, S3 multipart).
8. **What can go wrong with the uploaded file name?** Paths (`../`), control characters, reserved names, very long names, Unicode forms, and scripts disguised by extension. Never use it as a path.
9. **How do you check a file's type?** By its first bytes against an allow list; the extension and `Content-Type` are hints from the client.
10. **What is a pre-signed URL?** A URL to object storage with a signature that allows one operation (PUT or GET) on one key until it expires; the client uploads directly.
11. **What does `Expect: 100-continue` do?** The client waits for the server's `100 Continue` before sending the body, so a refused upload costs one round trip instead of the whole body. Test it with your stack (§6).
12. **How do you know the upload isn't corrupted?** A checksum (SHA-256, or per-part ETags) computed on both sides and compared at the end.

## 14. Scenario-based questions
> **In one line:** real complaints and what you'd do.
>
> **Picture:** the support inbox after a release.

1. **"Uploads over 1 MB fail with 413."** nginx's `client_max_body_size` or Spring's `max-file-size` default; raise it deliberately, with a real limit.
2. **"The server's memory jumps on every upload."** The body is buffered in memory; stream it.
3. **"Uploaded PDFs open as garbage."** The body was decoded as text somewhere, or base64 was double-encoded.
4. **"Resumed downloads sometimes give corrupt files."** No `If-Range`: the file changed between the first part and the rest.
5. **"Users on trains can't upload videos."** One request per file; switch to chunked resumable uploads.
6. **"Someone uploaded `cat.png` and it showed a login form from our domain."** HTML disguised as an image, served inline from the main domain; sniff the type and serve user files from a separate domain as attachments.
7. **"The disk on the upload servers fills up every few weeks."** Temp files of failed uploads are never deleted; clean up in `finally` and with a periodic sweep.

## 15. Practice tasks and quick revision
> **In one line:** do the problems, then keep the card.
>
> **Picture:** the training ground and the sticky note.

**Practice:** [Day 46 practice problems](day-46-practice-problems.md): 12 problems that implement these rules by hand.

**Quick revision:**
- Multipart: `--b` CRLF, headers, blank line, raw bytes, CRLF belongs to the next `--b`; end `--b--`; long random boundary.
- Stream with a fixed buffer; check `Content-Length` first and count while reading; 413.
- Range: inclusive ends; `a-`, `-n`; past the end → 416 `bytes */size`; invalid → ignore; `If-Range` + ETag; 304 for `If-None-Match`.
- Resumable: offset per chunk; the server's offset wins; 409 on mismatch; HEAD to resume; checksum at the end.
- Names: last segment, NFC, no controls, reserved names, 255 bytes; store under a generated key.
- Types: magic bytes against an allow list; no inline HTML/SVG from your domain.
