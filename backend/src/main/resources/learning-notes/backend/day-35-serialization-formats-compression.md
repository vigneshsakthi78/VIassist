# Backend Day 35: Serialization, data formats and compression (the same 10,000 orders as Java serialization, JSON, CSV, a fixed binary layout and a protobuf-style tagged binary with sizes raw and gzipped and verified round trips, varints and zigzag byte by byte, schema evolution with old and new readers, a fixed layout that silently reads garbage, a changed serialVersionUID, ObjectInputFilter blocking a gadget class, deflate levels, random data that grows, CRC32 catching one flipped bit, and the JSON traps: big ids, money, time zones, Base64, UTF-8 lengths)

**Goal:**
- Understand **what actually goes over the wire or onto disk** when a Java service sends or stores an object, and pick a format on purpose: JSON for public APIs, a schema'd binary (Protobuf/Avro) for high-volume internal traffic, never raw Java serialization across trust boundaries.
- Know how formats **evolve** safely (field numbers, defaults, never reusing a tag), how **compression** behaves, and the **traps** that corrupt data quietly (big numbers, money, time zones, character counts).
- Be ready for the usual interview questions: "JSON vs Protobuf?", "How do you add a field without breaking clients?", "Why is Java serialization dangerous?", "Should we gzip responses?", "How do you send a 64-bit id to a browser?".

**How this was verified, honestly:**
- Everything below was run with JDK 21 (21.0.13.1) on 6 Dec 2026 on this machine, nothing installed and **no libraries**: the JSON writer and reader, the CSV code and the protobuf-style encoder are hand-written so you can see every byte. Real Jackson, Protobuf and Avro behave the same way in the parts shown (as I know them), but they were **not run** here; their configuration snippets are marked "not run".
- Sizes and checksums don't depend on timing, and every program printed the same output on repeated runs (same md5). I deliberately print **no compression speeds**: they depend on the machine and vary between runs.
- Builds on [Day 7](day-07-mini-rest-api.md) (REST), [Day 25](day-25-kafka-in-depth.md) (Kafka messages), [Day 27](day-27-redis-in-depth.md) (Redis values), [Day 32](day-32-api-design-in-depth.md) (API design) and [Day 16](day-16-security.md) (security).

---

## 1. Simple explanation
> **In one line:** serialization turns an object in memory into bytes that another program (or a later version of yours) can turn back into the same object; the format decides the size, the speed, and what happens when the two sides don't agree exactly.
>
> **Picture:** packing a toy into a box with instructions: JSON writes the instructions in plain words on every box, binary formats use a short numbered code both sides agreed on, and compression squeezes the air out of the box.

- **Text formats** (JSON, CSV, XML): readable, self-describing (JSON carries field names), bigger, slower to parse, and numbers are text.
- **Binary formats** (Protobuf, Avro, Java serialization): compact and fast, but you need the schema (or the class) to read them.
- **Evolution:** the writer and reader are often different versions. A good format lets an old reader skip new fields and a new reader fill in defaults for missing ones.
- **Compression** removes repetition; it can't shrink data that has none, and it costs CPU.
- **Trust:** reading bytes from outside is input handling: a format that can create arbitrary classes (Java serialization) can be turned into remote code execution.

## 2. Key definitions
> **In one line:** the words of a serialization interview.
>
> **Picture:** the labels on the packing station.

| Term | Meaning |
|---|---|
| Serialize / deserialize (marshal / unmarshal) | object → bytes / bytes → object |
| Schema | the agreed description of the fields: names, numbers, types, defaults |
| Self-describing | the data carries its field names (JSON) vs needs the schema (Protobuf) |
| Varint | an integer stored in 7-bit groups, small numbers in fewer bytes |
| ZigZag | maps signed to unsigned (0, −1, 1, −2 → 0, 1, 2, 3) so small negatives stay small |
| Tag / field number | Protobuf's id for a field on the wire; names are not sent |
| Wire type | how to read (or skip) the value: varint, 64-bit, length-delimited, 32-bit |
| Backward compatible | **new** code can read **old** data |
| Forward compatible | **old** code can read **new** data |
| `serialVersionUID` | Java serialization's class version stamp; a mismatch refuses to read |
| Deserialization filter | `ObjectInputFilter`: an allow-list of classes and limits for Java serialization |
| Deflate / gzip | LZ77 + Huffman compression / deflate with a header and a CRC32 trailer |
| Checksum (CRC32) | a short value computed from the bytes to detect accidental corruption |

## 3. The same data, five formats
> **In one line:** for 10,000 small orders, the tagged binary was 19 bytes an order, CSV 23.8, the fixed binary 27, Java serialization 32 and JSON 73.3; after gzip they were all between 60 and 79 KB.
>
> **Picture:** the same toys packed by five different packers: some write long labels, some use codes.

```java
import java.io.*; import java.nio.charset.StandardCharsets; import java.util.*; import java.util.zip.*;

// The same 10,000 orders written five ways: Java serialization, JSON (hand-written, no library), CSV, a fixed-width
// binary layout (DataOutputStream) and a protobuf-style tagged binary with varints. Sizes raw and gzipped, and a
// round trip for each so we know every format really holds the data.
public class Formats {
    record Order(long id, String customer, int qty, long pricePaise, boolean paid) implements Serializable {}
    static List<Order> orders() { Random r = new Random(35); List<Order> l = new ArrayList<>(); String[] names = {"ana", "ben", "chitra", "dev", "esha", "farid"};
        for (int i = 0; i < 10_000; i++) l.add(new Order(1_000_000 + i, names[r.nextInt(names.length)], 1 + r.nextInt(5), 100 * (10 + r.nextInt(5000)), r.nextBoolean())); return l; }

    static byte[] javaSer(List<Order> l) throws IOException { ByteArrayOutputStream b = new ByteArrayOutputStream(); try (ObjectOutputStream o = new ObjectOutputStream(b)) { o.writeObject(new ArrayList<>(l)); } return b.toByteArray(); }
    @SuppressWarnings("unchecked") static List<Order> javaDe(byte[] d) throws Exception { try (ObjectInputStream i = new ObjectInputStream(new ByteArrayInputStream(d))) { return (List<Order>) i.readObject(); } }

    static byte[] json(List<Order> l) { StringBuilder s = new StringBuilder("[");
        for (int i = 0; i < l.size(); i++) { Order o = l.get(i); if (i > 0) s.append(',');
            s.append("{\"id\":").append(o.id()).append(",\"customer\":\"").append(o.customer()).append("\",\"qty\":").append(o.qty()).append(",\"pricePaise\":").append(o.pricePaise()).append(",\"paid\":").append(o.paid()).append('}'); }
        return s.append(']').toString().getBytes(StandardCharsets.UTF_8); }
    static List<Order> jsonDe(byte[] d) { List<Order> l = new ArrayList<>(); String s = new String(d, StandardCharsets.UTF_8);
        for (String obj : s.substring(2, s.length() - 2).split("\\},\\{")) { Map<String, String> m = new HashMap<>();
            for (String kv : obj.split(",")) { String[] p = kv.split(":", 2); m.put(p[0].replace("\"", ""), p[1].replace("\"", "")); }
            l.add(new Order(Long.parseLong(m.get("id")), m.get("customer"), Integer.parseInt(m.get("qty")), Long.parseLong(m.get("pricePaise")), Boolean.parseBoolean(m.get("paid")))); }
        return l; }

    static byte[] csv(List<Order> l) { StringBuilder s = new StringBuilder("id,customer,qty,pricePaise,paid\n");
        for (Order o : l) s.append(o.id()).append(',').append(o.customer()).append(',').append(o.qty()).append(',').append(o.pricePaise()).append(',').append(o.paid() ? 1 : 0).append('\n');
        return s.toString().getBytes(StandardCharsets.UTF_8); }
    static List<Order> csvDe(byte[] d) { List<Order> l = new ArrayList<>(); String[] lines = new String(d, StandardCharsets.UTF_8).split("\n");
        for (int i = 1; i < lines.length; i++) { String[] p = lines[i].split(","); l.add(new Order(Long.parseLong(p[0]), p[1], Integer.parseInt(p[2]), Long.parseLong(p[3]), p[4].equals("1"))); } return l; }

    static byte[] fixed(List<Order> l) throws IOException { ByteArrayOutputStream b = new ByteArrayOutputStream(); DataOutputStream o = new DataOutputStream(b); o.writeInt(l.size());
        for (Order x : l) { o.writeLong(x.id()); o.writeUTF(x.customer()); o.writeInt(x.qty()); o.writeLong(x.pricePaise()); o.writeBoolean(x.paid()); } return b.toByteArray(); }
    static List<Order> fixedDe(byte[] d) throws IOException { DataInputStream i = new DataInputStream(new ByteArrayInputStream(d)); int n = i.readInt(); List<Order> l = new ArrayList<>();
        for (int k = 0; k < n; k++) l.add(new Order(i.readLong(), i.readUTF(), i.readInt(), i.readLong(), i.readBoolean())); return l; }

    // protobuf-style: each field = tag (field number << 3 | wire type) as a varint, then a varint or length-delimited bytes
    static void varint(ByteArrayOutputStream b, long v) { while ((v & ~0x7FL) != 0) { b.write((int) ((v & 0x7F) | 0x80)); v >>>= 7; } b.write((int) v); }
    static long readVarint(byte[] d, int[] pos) { long v = 0; int shift = 0; while (true) { int x = d[pos[0]++] & 0xFF; v |= (long) (x & 0x7F) << shift; if ((x & 0x80) == 0) return v; shift += 7; } }
    static byte[] tagged(List<Order> l) { ByteArrayOutputStream b = new ByteArrayOutputStream();
        for (Order o : l) { ByteArrayOutputStream m = new ByteArrayOutputStream(); byte[] c = o.customer().getBytes(StandardCharsets.UTF_8);
            varint(m, 1 << 3); varint(m, o.id()); varint(m, 2 << 3 | 2); varint(m, c.length); m.writeBytes(c); varint(m, 3 << 3); varint(m, o.qty()); varint(m, 4 << 3); varint(m, o.pricePaise());
            if (o.paid()) { varint(m, 5 << 3); varint(m, 1); }                    // false is the default: not written at all
            varint(b, 1 << 3 | 2); varint(b, m.size()); b.writeBytes(m.toByteArray()); }   // a repeated field 1 of the outer message
        return b.toByteArray(); }
    static List<Order> taggedDe(byte[] d) { List<Order> l = new ArrayList<>(); int[] p = {0};
        while (p[0] < d.length) { readVarint(d, p); int len = (int) readVarint(d, p), end = p[0] + len; long id = 0, price = 0; int qty = 0; String cust = ""; boolean paid = false;
            while (p[0] < end) { long tag = readVarint(d, p); int field = (int) (tag >>> 3);
                if ((tag & 7) == 2) { int n = (int) readVarint(d, p); String s = new String(d, p[0], n, StandardCharsets.UTF_8); p[0] += n; if (field == 2) cust = s; }
                else { long v = readVarint(d, p); switch (field) { case 1 -> id = v; case 3 -> qty = (int) v; case 4 -> price = v; case 5 -> paid = v != 0; default -> { } } } }
            l.add(new Order(id, cust, qty, price, paid)); }
        return l; }
    static int gz(byte[] d) throws IOException { ByteArrayOutputStream b = new ByteArrayOutputStream(); try (GZIPOutputStream g = new GZIPOutputStream(b)) { g.write(d); } return b.size(); }

    public static void main(String[] a) throws Exception {
        List<Order> l = orders();
        Object[][] f = {{"Java serialization", javaSer(l)}, {"JSON", json(l)}, {"CSV", csv(l)}, {"fixed-width binary", fixed(l)}, {"tagged binary (varints)", tagged(l)}};
        List<List<Order>> back = List.of(javaDe((byte[]) f[0][1]), jsonDe((byte[]) f[1][1]), csvDe((byte[]) f[2][1]), fixedDe((byte[]) f[3][1]), taggedDe((byte[]) f[4][1]));
        System.out.println("10,000 orders {id, customer, qty, pricePaise, paid}:");
        for (int i = 0; i < f.length; i++) { byte[] d = (byte[]) f[i][1];
            System.out.printf("  %-24s %,9d bytes (%5.1f per order), gzipped %,8d; round trip equal: %s%n", f[i][0], d.length, d.length / 10_000.0, gz(d), back.get(i).equals(l)); }
        String one = new String(json(l.subList(0, 1)), StandardCharsets.UTF_8);
        System.out.println("one order as JSON: " + one + " (" + one.length() + " bytes)");
        byte[] t = tagged(l.subList(0, 1)); StringBuilder hx = new StringBuilder(); for (byte x : t) hx.append(String.format("%02x ", x));
        System.out.println("the same order tagged: " + hx.toString().trim() + " (" + t.length + " bytes)");
    }
}
```

Real output (JDK 21):

```text
10,000 orders {id, customer, qty, pricePaise, paid}:
  Java serialization         320,157 bytes ( 32.0 per order), gzipped   78,226; round trip equal: true
  JSON                       732,890 bytes ( 73.3 per order), gzipped   75,871; round trip equal: true
  CSV                        237,892 bytes ( 23.8 per order), gzipped   60,438; round trip equal: true
  fixed-width binary         270,040 bytes ( 27.0 per order), gzipped   72,464; round trip equal: true
  tagged binary (varints)    189,649 bytes ( 19.0 per order), gzipped   73,498; round trip equal: true
one order as JSON: [{"id":1000000,"customer":"chitra","qty":4,"pricePaise":317600,"paid":false}] (77 bytes)
the same order tagged: 0a 12 08 c0 84 3d 12 06 63 68 69 74 72 61 18 04 20 a0 b1 13 (20 bytes)
```

- **JSON is the biggest raw (73 bytes an order)** because every record repeats the field names (`"customer":`, `"pricePaise":`...) and numbers are written as text.
- **The tagged binary (protobuf-style) is the smallest raw (19 bytes):** no names, just a one-byte tag per field, and varints so `qty = 4` takes one byte; `paid = false` is the default and isn't written at all.
- **Java serialization was 32 bytes an order, smaller than I expected.** As I understand the stream format, the class description is written once and every **repeated object** (here the six customer `String`s, shared by all orders) is written once and then referenced by a handle. With 10,000 distinct names it would be much bigger. It's also Java-only and dangerous to read from untrusted sources (section 6).
- **After gzip the gap mostly closes (60–79 KB):** compression removes the repeated field names. JSON + gzip is often good enough for APIs; binary formats still win on CPU (no text parsing) and on schemas.
- **Every format round-tripped:** reading the bytes back gave exactly the original 10,000 orders. Always test that; "it serializes" isn't the same as "it comes back equal".

**Dry run: decoding the tagged bytes of the first order** (`0a 12 08 c0 84 3d 12 06 63 68 69 74 72 61 18 04 20 a0 b1 13`):

| Bytes | Meaning |
|---|---|
| `0a` | tag 0x0a = field 1, wire type 2 (length-delimited): one order message follows |
| `12` | its length: 18 bytes |
| `08` | field 1 (id), wire type 0 (varint) |
| `c0 84 3d` | varint: 0x40 + 0x04·128 + 0x3d·128² = 64 + 512 + 999,424 = **1,000,000** |
| `12 06` | field 2 (customer), length-delimited, 6 bytes |
| `63 68 69 74 72 61` | UTF-8 "chitra" |
| `18 04` | field 3 (qty) = 4 |
| `20 a0 b1 13` | field 4 (pricePaise): 0x20 + 0x31·128 + 0x13·128² = 32 + 6,272 + 311,296 = **317,600** |
| (nothing) | field 5 (paid) is false, the default, so it isn't written |

## 4. Varints and zigzag
> **In one line:** a varint stores 7 bits per byte with a "more bytes follow" flag, so values below 128 take 1 byte and a million takes 3, but a negative number takes 10 bytes unless you zigzag it first.
>
> **Picture:** writing a number on as many small cards as it needs, with a tick on every card except the last.

```java
import java.io.ByteArrayOutputStream;

// How many bytes a number takes: fixed 8-byte longs, plain varints (7 bits per byte), and zigzag varints for negatives.
public class Varints {
    static byte[] varint(long v) { ByteArrayOutputStream b = new ByteArrayOutputStream(); while ((v & ~0x7FL) != 0) { b.write((int) ((v & 0x7F) | 0x80)); v >>>= 7; } b.write((int) v); return b.toByteArray(); }
    static long zigzag(long v) { return (v << 1) ^ (v >> 63); }                // 0,-1,1,-2,2 -> 0,1,2,3,4
    static String hex(byte[] d) { StringBuilder s = new StringBuilder(); for (byte x : d) s.append(String.format("%02x ", x)); return s.toString().trim(); }
    public static void main(String[] a) {
        System.out.printf("%-20s %-8s %-22s %s%n", "value", "fixed64", "varint bytes", "zigzag varint bytes");
        for (long v : new long[]{0, 1, 127, 128, 300, 16_383, 16_384, 1_000_000, 4_294_967_295L, Long.MAX_VALUE, -1, -64, -65}) {
            byte[] p = varint(v), z = varint(zigzag(v));
            System.out.printf("%-20d %-8d %-22s %s%n", v, 8, p.length + " (" + (p.length <= 3 ? hex(p) : "...") + ")", z.length + " (" + (z.length <= 3 ? hex(z) : "...") + ")");
        }
    }
}
```

Real output (JDK 21):

```text
value                fixed64  varint bytes           zigzag varint bytes
0                    8        1 (00)                 1 (00)
1                    8        1 (01)                 1 (02)
127                  8        1 (7f)                 2 (fe 01)
128                  8        2 (80 01)              2 (80 02)
300                  8        2 (ac 02)              2 (d8 04)
16383                8        2 (ff 7f)              3 (fe ff 01)
16384                8        3 (80 80 01)           3 (80 80 02)
1000000              8        3 (c0 84 3d)           3 (80 89 7a)
4294967295           8        5 (...)                5 (...)
9223372036854775807  8        9 (...)                10 (...)
-1                   8        10 (...)               1 (01)
-64                  8        10 (...)               1 (7f)
-65                  8        10 (...)               2 (81 01)
```

- **Unsigned small numbers win:** 0–127 in 1 byte, up to 16,383 in 2, up to ~2 million in 3. Ids, counts and enum values are usually small.
- **Negative numbers are the trap:** −1 as a two's-complement 64-bit value has all bits set, so a plain varint needs **10 bytes**. ZigZag maps −1 → 1, −64 → 127, so they take 1 byte. That's why, as I know it, Protobuf has `sint32/sint64` (zigzag) besides `int32/int64`.
- **Large values cost more than fixed width:** `Long.MAX_VALUE` takes 9 bytes as a varint vs 8 fixed (Protobuf's `fixed64` exists for hashes and random ids).

## 5. Schema evolution: adding and removing fields
> **In one line:** with tagged fields, old and new readers both work (each skips what it doesn't know and uses defaults for what's missing); with a fixed layout, an old reader silently reads garbage.
>
> **Picture:** a form with numbered boxes: you can add box 4 and stop using box 3, and everyone still finds their boxes; a form without numbers where you squeeze in a new line shifts every answer below it.

```java
import java.io.*; import java.nio.charset.StandardCharsets; import java.util.*;

// Changing a message's shape: tagged fields survive old and new readers; a fixed layout doesn't; Java serialization
// refuses a changed serialVersionUID; and ObjectInputFilter blocks classes and sizes you didn't allow.
public class Evolution {
    // ----- tagged messages: v1 = {1 id, 2 customer, 3 qty}; v2 = {1 id, 2 customer, 4 currency} (qty removed, field 3 never reused)
    static void varint(ByteArrayOutputStream b, long v) { while ((v & ~0x7FL) != 0) { b.write((int) ((v & 0x7F) | 0x80)); v >>>= 7; } b.write((int) v); }
    static long rv(byte[] d, int[] p) { long v = 0; int s = 0; while (true) { int x = d[p[0]++] & 0xFF; v |= (long) (x & 0x7F) << s; if ((x & 0x80) == 0) return v; s += 7; } }
    static void str(ByteArrayOutputStream b, int field, String s) { byte[] c = s.getBytes(StandardCharsets.UTF_8); varint(b, field << 3 | 2); varint(b, c.length); b.writeBytes(c); }
    static byte[] writeV1(long id, String c, int qty) { ByteArrayOutputStream b = new ByteArrayOutputStream(); varint(b, 1 << 3); varint(b, id); str(b, 2, c); varint(b, 3 << 3); varint(b, qty); return b.toByteArray(); }
    static byte[] writeV2(long id, String c, String cur) { ByteArrayOutputStream b = new ByteArrayOutputStream(); varint(b, 1 << 3); varint(b, id); str(b, 2, c); str(b, 4, cur); return b.toByteArray(); }
    static Map<Integer, Object> read(byte[] d, Set<Integer> known, List<Integer> skipped) {   // unknown fields are skipped by wire type
        Map<Integer, Object> m = new TreeMap<>(); int[] p = {0};
        while (p[0] < d.length) { long tag = rv(d, p); int f = (int) (tag >>> 3); Object v;
            if ((tag & 7) == 2) { int n = (int) rv(d, p); v = new String(d, p[0], n, StandardCharsets.UTF_8); p[0] += n; } else v = rv(d, p);
            if (known.contains(f)) m.put(f, v); else skipped.add(f); }
        return m; }

    static class Customer implements Serializable { private static final long serialVersionUID = 1L; String name = "ana"; int tier = 2; }
    static class Gadget implements Serializable { private static final long serialVersionUID = 1L; String cmd = "rm -rf /"; }   // a class nobody meant to accept
    static byte[] ser(Object o) throws IOException { ByteArrayOutputStream b = new ByteArrayOutputStream(); try (ObjectOutputStream s = new ObjectOutputStream(b)) { s.writeObject(o); } return b.toByteArray(); }
    static Object de(byte[] d, ObjectInputFilter f) throws Exception { try (ObjectInputStream i = new ObjectInputStream(new ByteArrayInputStream(d))) { if (f != null) i.setObjectInputFilter(f); return i.readObject(); } }

    public static void main(String[] a) throws Exception {
        List<Integer> sk = new ArrayList<>();
        Map<Integer, Object> r1 = read(writeV1(7, "ana", 3), Set.of(1, 2, 4), sk);
        System.out.println("tagged: v2 code reads v1 data -> " + r1 + ", skipped fields " + sk + ", currency missing so the default \"INR\" applies");
        sk.clear(); Map<Integer, Object> r2 = read(writeV2(8, "ben", "USD"), Set.of(1, 2, 3), sk);
        System.out.println("tagged: v1 code reads v2 data -> " + r2 + ", skipped fields " + sk + ", qty missing so it reads as 0");

        ByteArrayOutputStream b = new ByteArrayOutputStream(); DataOutputStream o = new DataOutputStream(b);
        for (int i = 0; i < 3; i++) { o.writeLong(100 + i); o.writeUTF("cust" + i); o.writeInt(i + 1); o.writeUTF("INR"); }   // v2 appended a currency
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(b.toByteArray())); StringBuilder got = new StringBuilder();
        try { for (int i = 0; i < 3; i++) { long id = in.readLong(); String c = in.readUTF(); int q = in.readInt(); got.append("{").append(id).append(",").append(esc(c)).append(",").append(q).append("} "); } }   // v1 layout
        catch (IOException e) { got.append("then ").append(e.getClass().getSimpleName()); }
        System.out.println("fixed layout: v1 code reads v2 data -> " + got.toString().trim());

        byte[] d = ser(new Customer()); byte[] name = Customer.class.getName().getBytes(StandardCharsets.UTF_8); int at = -1;
        for (int i = 0; i + name.length <= d.length && at < 0; i++) if (Arrays.equals(Arrays.copyOfRange(d, i, i + name.length), name)) at = i + name.length;
        d[at + 7] = 2;                                                          // pretend the writer had serialVersionUID = 2
        try { de(d, null); System.out.println("serialVersionUID changed: read anyway?!"); }
        catch (InvalidClassException e) { System.out.println("serialVersionUID changed: InvalidClassException: " + e.getMessage().replace("Evolution$", "")); }

        ObjectInputFilter allow = ObjectInputFilter.Config.createFilter("Evolution$Customer;java.base/*;maxarray=1000;!*");
        System.out.println("filter allows Customer: " + ((Customer) de(ser(new Customer()), allow)).name);
        try { de(ser(new Gadget()), allow); System.out.println("Gadget accepted?!"); } catch (InvalidClassException e) { System.out.println("filter blocks Gadget: " + e.getMessage()); }
        try { de(ser(new int[5_000]), allow); System.out.println("big array accepted?!"); } catch (InvalidClassException e) { System.out.println("filter blocks int[5000]: " + e.getMessage()); }
    }
    static String esc(String c) { StringBuilder b = new StringBuilder(); for (char ch : c.toCharArray()) b.append(ch < 32 ? String.format("\\x%02x", (int) ch) : String.valueOf(ch)); return b.toString(); }
}
```

Real output (JDK 21):

```text
tagged: v2 code reads v1 data -> {1=7, 2=ana}, skipped fields [3], currency missing so the default "INR" applies
tagged: v1 code reads v2 data -> {1=8, 2=ben}, skipped fields [4], qty missing so it reads as 0
fixed layout: v1 code reads v2 data -> {100,cust0,1} {925025662140416,,25856} {388283131615051776,\x00\x03,1229869568}
serialVersionUID changed: InvalidClassException: Customer; local class incompatible: stream classdesc serialVersionUID = 2, local class serialVersionUID = 1
filter allows Customer: ana
filter blocks Gadget: filter status: REJECTED
filter blocks int[5000]: filter status: REJECTED
```

- **Tagged (v1 = id, customer, qty; v2 = id, customer, currency):** v2 code reading v1 data skipped field 3 and used the default currency; v1 code reading v2 data skipped field 4 and saw qty as 0. Both **backward and forward compatible**, because every value carries its tag and wire type, so unknown ones can be skipped.
- **The rules (as I know them for Protobuf):** never change a field's number or type; never **reuse** a removed number (mark it `reserved`), or old data will be read as the wrong field; new fields must be optional with a sensible default; renaming is free (names aren't on the wire). Avro does it differently: the reader is given the writer's schema and resolves by **field name**, with defaults required for added fields.
- **The fixed layout broke silently:** the first record was right, then every value was shifted: ids like 925,025,662,140,416, an empty name and a name made of control bytes (`\x00\x03`), **no exception**. Silent corruption is worse than a crash. If you must use a fixed layout, put a version number first.
- **Java serialization refused the changed class:** a different `serialVersionUID` threw `InvalidClassException: local class incompatible`. Declaring a fixed `serialVersionUID` and adding fields carefully lets you evolve, but you're tied to Java and to class names.

## 6. Java serialization is a security risk
> **In one line:** `ObjectInputStream.readObject` builds whatever classes the bytes name, so attacker-controlled bytes can trigger code in classes on your classpath; use an `ObjectInputFilter` allow-list, or better, don't accept Java serialization from outside.
>
> **Picture:** a box that says "build whatever the instructions inside say": fine from your own workshop, dangerous from a stranger.

- **Deserialization gadgets (as I know it):** some library classes run code in `readObject`, `readResolve`, `hashCode` or `equals`; chains of them ("gadget chains") have given remote code execution in real systems through Java serialization endpoints, RMI, JMX and caches.
- **The filter worked:** `Evolution$Customer;java.base/*;maxarray=1000;!*` let `Customer` through, rejected `Gadget` (`filter status: REJECTED`) **before it was built**, and rejected an `int[5000]` because of `maxarray`. Limits also stop "billion laughs"-style memory bombs.
- **JVM-wide filter:** `-Djdk.serialFilter=...` or `jdk.serialFilter` in the security properties (as I know it; not run here).
- **Better:** JSON or Protobuf into plain data classes (no behaviour runs during parsing), and never deserialize session, cache or message data you didn't write yourself. The same care applies to JSON libraries' "polymorphic typing" features (a type name inside the JSON), which have had similar bugs, as I know it.

## 7. Compression
> **In one line:** deflate cut a 931 KB JSON payload to 18.7 % at level 1, 14.1 % at level 6 and 13.8 % at level 9; random bytes got bigger; an 11-byte body became 31 bytes.
>
> **Picture:** squeezing air out of a box: a box full of air shrinks a lot, a box full of sand doesn't shrink at all, and a tiny box ends up bigger because of the wrapping.

```java
import java.io.*; import java.nio.charset.StandardCharsets; import java.util.*; import java.util.zip.*;

// Compression levels on a JSON payload, what happens to random bytes, and checksums that catch a flipped bit.
// Sizes only: compression speed depends on the machine and varies between runs.
public class Compression {
    static byte[] deflate(byte[] d, int level) { Deflater z = new Deflater(level); z.setInput(d); z.finish(); ByteArrayOutputStream b = new ByteArrayOutputStream(); byte[] buf = new byte[8192];
        while (!z.finished()) b.write(buf, 0, z.deflate(buf)); z.end(); return b.toByteArray(); }
    public static void main(String[] a) throws Exception {
        Random r = new Random(35); StringBuilder s = new StringBuilder("["); String[] st = {"NEW", "PAID", "SHIPPED"};
        for (int i = 0; i < 20_000; i++) s.append(i > 0 ? "," : "").append("{\"id\":").append(5_000_000 + i).append(",\"status\":\"").append(st[r.nextInt(3)]).append("\",\"amount\":").append(r.nextInt(100_000)).append('}');
        byte[] json = s.append(']').toString().getBytes(StandardCharsets.UTF_8);
        System.out.printf("JSON payload: %,d bytes%n", json.length);
        for (int lv : new int[]{0, 1, 6, 9}) { byte[] c = deflate(json, lv); System.out.printf("  deflate level %d: %,9d bytes (%.1f%% of the original)%n", lv, c.length, 100.0 * c.length / json.length); }
        byte[] rnd = new byte[100_000]; r.nextBytes(rnd); byte[] cr = deflate(rnd, 9);
        System.out.printf("random bytes: %,d -> %,d after deflate level 9 (%s)%n", rnd.length, cr.length, cr.length > rnd.length ? "bigger: there is nothing to find" : "smaller");
        byte[] tiny = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8); ByteArrayOutputStream gb = new ByteArrayOutputStream(); try (GZIPOutputStream g = new GZIPOutputStream(gb)) { g.write(tiny); }
        System.out.printf("a tiny body: %d bytes -> %d gzipped (a 10-byte header and an 8-byte trailer, plus deflate framing)%n", tiny.length, gb.size());

        CRC32 c1 = new CRC32(); c1.update(json); long sum = c1.getValue(); json[12_345] ^= 0x01;
        CRC32 c2 = new CRC32(); c2.update(json); System.out.printf("CRC32 before %08x, after flipping one bit %08x: corruption %s%n", sum, c2.getValue(), sum != c2.getValue() ? "detected" : "missed");
        json[12_345] ^= 0x01;
        ByteArrayOutputStream z = new ByteArrayOutputStream(); try (GZIPOutputStream g = new GZIPOutputStream(z)) { g.write(json); } byte[] gzBytes = z.toByteArray(); gzBytes[gzBytes.length / 2] ^= 0x10;
        try (GZIPInputStream g = new GZIPInputStream(new ByteArrayInputStream(gzBytes))) { g.readAllBytes(); System.out.println("a corrupted gzip stream read without error?!"); }
        catch (IOException e) { System.out.println("a corrupted gzip stream (one bit flipped in the middle): " + e.getClass().getSimpleName() + ": " + e.getMessage()); }
    }
}
```

Real output (JDK 21):

```text
JSON payload: 931,162 bytes
  deflate level 0:   931,308 bytes (100.0% of the original)
  deflate level 1:   173,764 bytes (18.7% of the original)
  deflate level 6:   131,526 bytes (14.1% of the original)
  deflate level 9:   128,631 bytes (13.8% of the original)
random bytes: 100,000 -> 100,041 after deflate level 9 (bigger: there is nothing to find)
a tiny body: 11 bytes -> 31 gzipped (a 10-byte header and an 8-byte trailer, plus deflate framing)
CRC32 before f812ff9f, after flipping one bit af5eefd0: corruption detected
a corrupted gzip stream (one bit flipped in the middle): ZipException: Corrupt GZIP trailer
```

- **Diminishing returns:** level 1 → 6 saved another 4.6 points, 6 → 9 only 0.3; higher levels cost more CPU (I didn't time it here; it varies). Level 6 is the usual default.
- **Don't compress what's already compressed or random:** JPEG, MP4, ZIP and encrypted data; here 100,000 random bytes grew to 100,041.
- **Don't compress tiny bodies:** the gzip header (10 bytes) and trailer (8 bytes) made an 11-byte body 31 bytes. Servers use a minimum size (Spring Boot's `server.compression.min-response-size`, 2 KB by default as I know it; not run).
- **Checksums:** CRC32 changed completely after one flipped bit, and gzip's own CRC in the trailer caught a flipped bit in the middle of the stream (`ZipException: Corrupt GZIP trailer`). TCP has a weaker checksum; storage and message systems add their own CRCs (Kafka record batches carry a CRC, as I know it).
- **Security:** compression + secrets + attacker-controlled text in one response leaks the secret through sizes (the CRIME/BREACH attacks, as I know them); don't compress responses that mix tokens with reflected user input.

## 8. Traps at format boundaries
> **In one line:** a 64-bit id changed when read as a double, `0.1 + 0.2` isn't `0.3`, a timestamp without a zone is ambiguous, Base64 adds 33 %, and a string's length isn't its byte count.
>
> **Picture:** things that fall out of the box when it's opened in another country.

```java
import java.math.BigDecimal; import java.nio.charset.StandardCharsets; import java.time.*; import java.util.Base64;

// Traps at format boundaries: big ids through a JavaScript client (JSON numbers become doubles there), money as
// double, time zones in timestamps, Base64 size, and string length vs UTF-8 bytes.
public class JsonTraps {
    public static void main(String[] a) {
        long id = 9_007_199_254_740_993L;                                       // 2^53 + 1, e.g. a snowflake-style id
        System.out.println("id " + id + " read as a double (what JavaScript's JSON.parse does) -> " + (long) (double) id + (id != (long) (double) id ? "  (changed!)" : ""));
        System.out.println("JavaScript's largest safe integer (Number.MAX_SAFE_INTEGER) is 2^53 - 1 = " + ((1L << 53) - 1) + "; send bigger ids as strings");
        System.out.println("0.1 + 0.2 as double = " + (0.1 + 0.2) + "; as BigDecimal = " + new BigDecimal("0.1").add(new BigDecimal("0.2")) + "; or use integer paise: 10 + 20 = " + (10 + 20));
        Instant t = Instant.parse("2026-12-06T04:30:00Z");
        System.out.println("one instant, ISO-8601 UTC: " + t + "; in Kolkata: " + t.atZone(ZoneId.of("Asia/Kolkata")).toOffsetDateTime() + "; a bare \"2026-12-06 10:00\" has no zone and is ambiguous");
        byte[] img = new byte[30_000]; String b64 = Base64.getEncoder().encodeToString(img);
        System.out.printf("Base64 of %,d bytes = %,d characters (+%.1f%%)%n", img.length, b64.length(), 100.0 * (b64.length() - img.length) / img.length);
        String name = "Vignesh ☕ சென்னை";
        System.out.println("\"" + name + "\": " + name.length() + " Java chars, " + name.getBytes(StandardCharsets.UTF_8).length + " UTF-8 bytes (limit bytes, not chars, for column sizes and headers)");
    }
}
```

Real output (JDK 21):

```text
id 9007199254740993 read as a double (what JavaScript's JSON.parse does) -> 9007199254740992  (changed!)
JavaScript's largest safe integer (Number.MAX_SAFE_INTEGER) is 2^53 - 1 = 9007199254740991; send bigger ids as strings
0.1 + 0.2 as double = 0.30000000000000004; as BigDecimal = 0.3; or use integer paise: 10 + 20 = 30
one instant, ISO-8601 UTC: 2026-12-06T04:30:00Z; in Kolkata: 2026-12-06T10:00+05:30; a bare "2026-12-06 10:00" has no zone and is ambiguous
Base64 of 30,000 bytes = 40,000 characters (+33.3%)
"Vignesh ☕ சென்னை": 16 Java chars, 30 UTF-8 bytes (limit bytes, not chars, for column sizes and headers)
```

- **Big ids:** JSON itself allows any number, but JavaScript (and many JSON parsers) read numbers as 64-bit doubles: **9007199254740993 became 9007199254740992**. Send ids above 2^53 − 1 as **strings** (Twitter-style snowflake ids are a classic case, as I know it).
- **Money:** never `double`; use integer minor units (paise, cents) or `BigDecimal` serialized as a string, plus a currency code.
- **Time:** send instants as ISO-8601 in UTC (`2026-12-06T04:30:00Z`) or with an explicit offset; convert to the user's zone only for display. A bare local time is a bug waiting for a server in another zone.
- **Base64** turns 3 bytes into 4 characters: **+33.3 %**. For big files, upload the bytes (multipart or a pre-signed URL) instead of Base64 in JSON.
- **Length:** the name had 16 Java `char`s but **30 UTF-8 bytes**. Database column limits, Kafka message limits and HTTP header limits are in bytes.

## 9. Choosing a format, and Spring settings (not run)
> **In one line:** JSON for public and browser APIs; Protobuf (gRPC) or Avro (with a schema registry) for internal high-volume traffic; never Java serialization across services.
>
> **Picture:** plain-language labels for customers, short codes inside the factory.

| Need | Choice | Why |
|---|---|---|
| Public REST API, browsers | JSON (+ gzip for big bodies) | readable, universal, self-describing |
| Service-to-service RPC | Protobuf via gRPC | small, fast, typed contracts, generated code |
| Kafka events, data lakes | Avro or Protobuf + a schema registry | compatibility checks on every schema change |
| Analytics files | Parquet (columnar) | compresses columns, reads only needed columns |
| Config files | YAML/JSON/TOML | human-edited |
| Caching objects in Redis | JSON or Protobuf | language-neutral, evolvable, safe to read |

Jackson settings in Spring Boot that matter (from memory; **not run** here):

```yaml
spring:
  jackson:
    serialization:
      write-dates-as-timestamps: false      # ISO-8601 strings, not epoch numbers
    deserialization:
      fail-on-unknown-properties: false     # Boot's default, as I know it: tolerate new fields (forward compatibility)
    default-property-inclusion: non_null    # don't send nulls
server:
  compression:
    enabled: true
    min-response-size: 2KB
    mime-types: application/json
```

- `@JsonFormat(shape = STRING)` on a `long` id (or a global `ToStringSerializer`) sends it as a string for JavaScript clients.
- Avoid `@JsonTypeInfo(use = Id.CLASS)` / default typing on untrusted input (section 6).

## 10. Java built-ins used today, explained
> **In one line:** what the library calls in today's programs do inside, with equivalent code and cost.
>
> **Picture:** opening the back of the packing machine.

| Built-in | What it does inside | Equivalent idea | Cost |
|---|---|---|---|
| `ObjectOutputStream.writeObject` | writes a class descriptor once, fields by reflection, and back-references (handles) for objects already written | a hand-written writer | O(object graph) |
| `ObjectInputStream.readObject` + `setObjectInputFilter` | reads descriptors, asks the filter for each class/array/depth, then creates objects | an allow-list check | O(graph) |
| `ObjectInputFilter.Config.createFilter("A;pkg/*;maxarray=N;!*")` | patterns tried in order: allow, allow a module, a limit, reject all others | a custom `checkInput` | O(patterns) |
| `DataOutputStream.writeLong/writeUTF` | big-endian 8 bytes / a 2-byte length + modified UTF-8 | `ByteBuffer.putLong` | O(1) / O(len) |
| `ByteArrayOutputStream` | a growable byte array (doubles when full) | `ByteBuffer` | amortised O(1) |
| `Deflater(level)` / `GZIPOutputStream` | LZ77 matches + Huffman codes / plus a 10-byte header and a CRC32 + length trailer | zlib | O(n), level-dependent constant |
| `CRC32.update/getValue` | a 32-bit cyclic redundancy check (table or CPU instruction, as I know it) | `Adler32` (faster, weaker) | O(n) |
| `Base64.getEncoder()` | 3 bytes → 4 characters from a 64-character alphabet | hex (2 chars per byte) | O(n) |
| `String.getBytes(UTF_8)` | 1–4 bytes per code point | `CharsetEncoder` | O(n) |
| `Instant.parse` / `atZone(ZoneId)` | ISO-8601 parsing / applying a zone's rules (from the tz database) | `OffsetDateTime` | O(1) |
| `BigDecimal.add` | exact decimal arithmetic on an unscaled integer + scale | integer minor units | O(digits) |

## 11. Common mistakes
> **In one line:** what goes wrong in interviews and in production.
>
> **Picture:** the boxes that arrived broken.

1. Java serialization between services, or from any untrusted source.
2. Reusing a removed Protobuf field number.
3. A required new field that old writers don't send.
4. Fixed binary layouts with no version number.
5. 64-bit ids as JSON numbers to JavaScript.
6. Money as `double`; dates without a zone.
7. Gzipping images, encrypted data or tiny responses.
8. `fail-on-unknown-properties: true` on clients of an evolving API (every new field breaks them).
9. Base64-encoding big files inside JSON.
10. Limiting strings by `length()` when the limit is in bytes.
11. Not testing round trips (and old-data-with-new-code) in CI.
12. Changing a class used in Redis/Kafka payloads without thinking about the data already stored.

## 12. Every-corner checklist
> **In one line:** questions to ask before choosing or changing a format.
>
> **Picture:** the packing station's checklist.

- Who reads this data, in which languages, and for how long will old data exist?
- Is there a schema and a compatibility check (schema registry, Protobuf `reserved`, contract tests)?
- Can old readers read new data and new readers read old data? Tested?
- Untrusted input? No Java serialization; filters, size limits and depth limits on every parser.
- Ids above 2^53, money, time zones, character encodings handled?
- Compression on for big text bodies only; checksums where data is stored or forwarded?
- Size limits (Kafka message size, HTTP body limits) in bytes?

## 13. Interview questions with answers
> **In one line:** short answers for the serialization round.
>
> **Picture:** the whiteboard round.

1. **JSON vs Protobuf?** JSON: readable, self-describing, universal, bigger and slower. Protobuf: compact, fast, typed, needs the schema; best internally (gRPC).
2. **How does Protobuf stay compatible?** Field numbers on the wire, unknown fields skipped by wire type, defaults for missing ones; never reuse or retype a number.
3. **Backward vs forward compatibility?** New code reads old data / old code reads new data.
4. **Why is Java serialization dangerous?** It instantiates classes named in the bytes; gadget chains in libraries can run code. Use filters or avoid it.
5. **What is `serialVersionUID`?** The class's version stamp; a mismatch throws `InvalidClassException`.
6. **What's a varint, and why zigzag?** 7 bits per byte for small numbers; zigzag keeps small negatives small.
7. **Should you gzip API responses?** Yes for large text bodies; not for tiny, already-compressed or secret-plus-reflected-input responses.
8. **How do you send a 64-bit id to a browser?** As a string.
9. **How do you represent money?** Integer minor units or a decimal string, plus currency.
10. **How do you send timestamps?** ISO-8601 with `Z` or an offset; UTC instants.
11. **Avro vs Protobuf?** Avro resolves by field name using the writer's schema (good for Kafka with a registry); Protobuf uses field numbers and generated classes.
12. **What does a CRC catch?** Accidental corruption (flipped bits); not tampering (use an HMAC or signature).
13. **Why can a fixed binary layout be dangerous?** Adding a field shifts everything after it; old readers misread silently.
14. **Why is JSON + gzip often fine?** Gzip removes repeated keys; for most APIs the CPU cost is acceptable.

## 14. Scenario-based questions
> **In one line:** production stories and the fix.
>
> **Picture:** the packing station's incident notebook.

1. **After a deploy, the mobile app crashes parsing the order response.** A new field or a type change with a strict client parser: additive changes only, tolerant readers.
2. **Order ids shown in the web app end in different digits than in the database.** 64-bit ids parsed as doubles: send them as strings.
3. **Kafka consumers fail after a producer change.** An incompatible schema change: a schema registry with compatibility checks, and consumers upgraded first for forward-incompatible changes.
4. **A security scan finds an endpoint accepting `application/x-java-serialized-object`.** Remove it or add a strict `ObjectInputFilter`.
5. **Redis cache reads fail after a class rename.** Java-serialized values tied to class names: switch to JSON, version keys, or flush on deploy.
6. **The API's p99 latency went up after enabling gzip on everything.** Compressing already-compressed images and tiny bodies: use mime types and a minimum size.
7. **Totals in reports are off by a paisa.** `double` money: integer paise or `BigDecimal`.
8. **A batch file from a partner reads as garbage after their "small" format change.** A fixed layout without a version: agree on a versioned, tagged format.

## 15. Practice tasks
> **In one line:** the 12-problem set is [day-35-practice-problems.md](day-35-practice-problems.md).
>
> **Picture:** the gym after the lecture.

- Varint encode/decode, zigzag, a tagged-message decoder with skipping, a schema compatibility checker, a minimal JSON value parser, CSV with quotes, run-length encoding, an LZ77-style back-reference expander, CRC-style checksums (Adler-32), Base64 by hand, UTF-8 byte lengths and truncation, and safe JSON numbers.

## 16. Quick revision
> **In one line:** serialization on one card.
>
> **Picture:** the sticky note on the packing station.

- JSON (public, readable, big), Protobuf/Avro (internal, compact, schema'd), never Java serialization across trust boundaries (filters if you must).
- Varints: small numbers small; zigzag for negatives; tags + wire types make skipping possible.
- Evolution: add optional fields with defaults, never reuse numbers, test old ↔ new; fixed layouts break silently.
- Gzip big text only; checksums detect corruption, not tampering.
- Ids > 2^53 as strings, money as integers or decimal strings, instants in UTC ISO-8601, limits in bytes.
