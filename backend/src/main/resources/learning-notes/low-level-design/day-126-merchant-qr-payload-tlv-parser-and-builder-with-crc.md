# Day 126: Design a Merchant QR Payload Library: an EMV-Style Tag-Length-Value Parser and Builder with Nested Templates, Field Rules and a CRC-16 Check, like the UPI and Bharat QR Stickers at Shops (the sticker at a tea stall is a text string like `000201010211 26…  5204 5812 5303 356 … 6304 1B87`; design the library that **builds** it, **reads** it into a tree, **checks** every field, and **catches** a damaged or edited code)

**Goal:**
- Build the pieces:
  - a **TLV reader**: 2-digit tag, 2-digit length, then exactly that many characters of value, again and again
  - **nested templates**: some values (tags 26–51 and 62) are themselves TLV lists, read with the same reader
  - **field rules**: what must be present, in what format, and in what order
  - a **builder** that writes fields in tag order with zero-padded lengths and appends the CRC
  - **CRC-16/CCITT-FALSE** over everything up to and including `6304`, table-driven, checked against a bit-by-bit version and the published check value
- Get every corner right: a length that runs past the end, a length of `00`, a truncated header, a duplicate tag, `00` not first, `63` not last, a lowercase CRC, an amount with 3 decimals or of zero, a 26-character name, a non-ASCII letter, a dynamic code without an amount, a broken inner template.
- Know the limits: measure what a CRC-16 catches (every single-character change and every swap of neighbours, on 300 payloads) and what it misses (about 1 in 65,536 random damages that keep the structure intact).
- Ready for: "Parse a TLV string", "Design a QR code payment payload", "What does the CRC protect against, and what not?", "Why are lengths fixed-width?", "Why is the CRC computed over its own tag and length?", "How would you add a new field without breaking old readers?".

**Run:** `javac QrLab.java && java QrLab` on JDK 21 (about 8 s: the CRC checks, one payload as a tree, 18 hand-made rows, 20,000 random round trips, about 3.7 million single-character changes, 300,000 random damages, then 10 planted bugs). `java QrLab FILE` also writes the dump for `xcheck.py`. `java BuiltIns.java` shows the JDK traps in Section 8.

**How this was verified, honestly:**
- `QrLab` ran on JDK 21 (21.0.13.1) on Linux on 9 Dec 2026 (IST), using only the JDK. It printed the same output on 6 runs (md5 `406555ec`), and the pasted output is a 7th. `BuiltIns` too (md5 `2f21aff4`).
- **The rules are my own lab rules,** a simplification of the EMVCo merchant-presented QR format as I remember it (from memory): the tag numbers (00 format, 01 static/dynamic, 26–51 merchant accounts, 52 category code, 53 currency 356 for rupees, 54 amount, 58 country, 59 name up to 25, 60 city up to 15, 62 additional data, 63 CRC) and the CRC-16 with polynomial 0x1021 and start value 0xFFFF. The real specification has more fields, more rules, and allows some non-ASCII text. The account template contents (`in.example.upi`, `ravitiffin@okbank`) are **made-up example values**, not the real identifiers used by UPI or Bharat QR.
- **What was checked on the box, not from memory:**
  - The CRC's check value: `"123456789"` gives `29B1`, and with start value 0 (the XMODEM variant) `31C3`. Both values are the published ones I remember, and **Python's `binascii.crc_hqx` independently gives `29B1`** (in `xcheck.py`).
  - The table-driven CRC equals the bit-by-bit one on 20,000 random strings.
  - 18 hand-made payloads give exactly the expected verdict.
  - 20,000 random valid payloads: build, validate, read back into a flat map, compare with what went in; and the last 4 characters equal the slow CRC over everything before them.
  - Damage: every single-character change (to every other printable character) and every swap of two different neighbours, on 300 payloads; and 300,000 payloads with 3 positions changed to other digits.
  - **0 failed checks.** **10 planted bugs** each fail at least one check.
- **An independent check:** `xcheck.py` re-reads every dumped payload with its own reader written from the rules (no regular expressions, `str.partition` for the amount, `binascii.crc_hqx` for the CRC). It compares the 18 hand-made verdicts, the 20,000 read-back maps, and the verdicts on 20,000 randomly damaged payloads (Section 7). A **test of the test** changes 100 of Java's answers in a copy, and the check must find exactly 100.
- **What I changed after a run, disclosed:**
  - **Three of my hand-made rows were wrong, not the code:**
    - I wrote the broken inner template as `2615…` with a 14-character value, so the outer reader ate one character of the next field and failed elsewhere ("value of tag 20 runs past the end"). It is now `2614`, and the inner `00` really runs past its end.
    - My "3 decimals" amount was `100.50`, which has 2 decimals and is valid. It is now `100.505`.
    - A row I meant as valid had `5400`, a length of zero; it now expects "empty value for tag 54", which is what the code said.
  - **The planted-bug section was missing in the first run;** I added it and the `quick` checks it uses.
  - **Six of the ten planted bugs are caught by just one hand-made row each** (duplicates, 3 decimals, the 26-character name, a lowercase CRC, `00` not first, a dynamic code without an amount). Random valid payloads never contain those mistakes, which is exactly why hand-made rows exist. It also means each of those rules has a single test. In real code, write several.

---

## 1. Words you need today
- **QR code:** a square picture that stores a **text string**. The picture part (squares, error correction) is done by a QR library. **This lesson is about the text inside.**
- **Merchant-presented QR:** the shop shows a code, the customer's app scans it and pays. (The other kind, where the customer shows a code, is not covered.)
- **TLV:** tag, length, value. Here the tag is 2 digits, the length is 2 digits, and the value is that many characters. `5303356` = tag 53, length 03, value `356`.
- **Template:** a value that is itself a TLV list. Tag 26 holding `0014in.example.upi0117ravitiffin@okbank` has two inner fields: 00 and 01.
- **Static vs dynamic:** `010211` is a printed sticker used for many payments (the customer types the amount); `010212` is made for one bill (the amount is inside).
- **MCC:** merchant category code, 4 digits (5812 = eating places, as I remember it, from memory).
- **CRC (cyclic redundancy check):** a 16-bit number computed from the text. Change the text and the number almost surely changes. It catches **accidents**, not attackers: anyone can recompute it.
- **Check value:** the CRC of `"123456789"`, published for each CRC variant so implementations can be compared. `29B1` for CRC-16/CCITT-FALSE.
- **Canonical:** the one way the builder would write a set of fields: tags in order, lengths zero-padded, CRC uppercase.

## 2. Requirements
**Functional:**
1. `build(fields, templates)` → payload string, with tags in order and the CRC appended.
2. `validate(payload)` → `OK` or the **first** reason, always in the same order (characters, structure, CRC, `00` first, duplicates, inner templates, field rules).
3. `parse(payload)` → a tree: top-level fields, and inner fields for templates.
4. Reasons must be exact and stable, because support staff and logs use them.

**Non-functional:**
- **Never crash on bad input:** every substring is bounds-checked before it is taken.
- **No silent fixing:** a lowercase CRC or an extra decimal is rejected, not repaired. A payment amount is never guessed.
- **Deterministic:** the same fields always build the same string, so the same CRC.
- **Small and fast:** payloads are 84–208 characters here; validation is linear in the length.

## 3. Entities and responsibilities
| Piece | Responsibility | Lab name |
|---|---|---|
| CRC | 16-bit checksum, table-driven, with a bit-by-bit slow truth | `crc`, `crcBitwise`, `TABLE` |
| TLV node | one tag, its value, and its children if it is a template | `record Tlv` |
| Level reader | reads one TLV level, with exact error messages | `parseLevel` |
| Validator | characters → structure → CRC → order and duplicates → templates → field rules | `parseAndCheck`, `validate` |
| Field rules | format of each known tag; the amount rule | inside `parseAndCheck`, `amountOk` |
| Builder | sorts, pads, nests, appends `6304` and the CRC | `field`, `build` |
| Test support | random valid specs, flat maps for comparison, hand-made rows | `randomSpec`, `flat`, `REJECTS`, `withCrc` |

## 4. The flow
**Reading** `…5303356…6304 1B87`:
1. Every character must be printable ASCII (0x20–0x7E).
2. Read the top level: at position i, take 2 characters as the tag and 2 as the length; both must be digits; the length must be 1–99; the value must fit. Move to i + 4 + length.
3. The last field must be `63` with 4 characters, in uppercase hex.
4. Compute the CRC over **everything before those 4 characters**, which ends in `6304`. Compare.
5. `00` must be first; no tag twice.
6. For tags 26–51 and 62, read the value as another level. Inner errors are reported as `in tag 26: …`. Account templates must start with their own `00` (the id of the scheme).
7. Field rules: `00` = `01`; `01` is 11 or 12; at least one account (02–51); 52 is 4 digits; 53 is 3 digits; 54, if present, is a valid amount; a dynamic code needs 54; 58 is 2 capital letters; 59 has 1–25 characters; 60 has 1–15.

**Building:** put every field and template in one sorted map (2-digit tags sort as numbers), write `tag + %02d length + value` for each, append `6304`, compute the CRC of the whole string so far, append it as 4 uppercase hex digits.

## 5. APIs
```java
String build(SortedMap<String, String> top, Map<String, SortedMap<String, String>> templates);   // throws on a value of length 0 or > 99
String validate(String payload);            // "OK" or the first reason
List<Tlv> parseAndCheck(String payload) throws Bad;   // the tree, after every check
int crc(String s);                          // CRC-16/CCITT-FALSE of the characters (all < 256 after the character check)
```
- `validate` returns text instead of throwing, so a scanner app can show it. `parseAndCheck` throws, so code that needs the tree can't forget to check.
- A real library would return a typed result (`sealed interface Result permits Ok, Rejected`) instead of strings.

## 6. The key design decisions
1. **Fixed-width tags and lengths.** Two digits each means no separators, no escaping, and any character can be in a value. The cost: a value can't be longer than 99.
2. **The CRC covers its own tag and length (`6304`).** So changing `63` or `04` is also caught, and the builder and the reader agree on exactly which characters are covered: everything except the last 4.
3. **Check the CRC before the field rules.** A damaged code should say "damaged", not "bad amount", because the amount is probably fine and the damage is somewhere else.
4. **One reader for both levels.** Templates are read by the same `parseLevel`, so inner and outer structure errors are the same messages, prefixed with the tag.
5. **Reject, don't repair.** `1b87` vs `1B87`, `100.505`, a 26-character name: all rejected. Repairing payment data hides bugs in the code that made it.
6. **The order of checks is part of the API.** Tests and support depend on the first reason being stable.
7. **ASCII only in the lab.** Lengths then count characters and bytes alike (Section 8 shows why that matters).

## 7. The full program
```java
import java.io.*; import java.util.*;
// Low-Level Design Day 126: a merchant QR payload library (EMV-style TLV with nested templates and a CRC-16 check).
// The lab rules are my own simplification of the EMVCo merchant-presented QR format, from memory. Run: java QrLab [dumpFile]
public class QrLab {
    static String BUG = "";
    static boolean bug(String b) { return BUG.equals(b); }

    // ---------- CRC-16/CCITT-FALSE: poly 0x1021, init 0xFFFF, no reflection, no final XOR ----------
    static final int[] TABLE = new int[256];
    static { for (int i = 0; i < 256; i++) { int c = i << 8; for (int k = 0; k < 8; k++) c = (c & 0x8000) != 0 ? (c << 1) ^ 0x1021 : c << 1; TABLE[i] = c & 0xFFFF; } }
    static int crc(String s) {                                            // table-driven: one lookup per byte
        int c = bug("CRC_INIT_ZERO") ? 0 : 0xFFFF;
        for (int i = 0; i < s.length(); i++) c = ((c << 8) ^ TABLE[((c >>> 8) ^ s.charAt(i)) & 0xFF]) & 0xFFFF;
        return c;
    }
    static int crcBitwise(String s, int init) {                           // the slow truth: one bit at a time
        int c = init;
        for (int i = 0; i < s.length(); i++) { c ^= s.charAt(i) << 8; for (int k = 0; k < 8; k++) c = (c & 0x8000) != 0 ? ((c << 1) ^ 0x1021) & 0xFFFF : (c << 1) & 0xFFFF; }
        return c;
    }
    static String hex4(int v) { return String.format("%04X", v); }

    // ---------- the tree ----------
    record Tlv(String tag, String value, List<Tlv> kids) {}
    static boolean isTemplate(String tag) { int t = Integer.parseInt(tag); return (t >= 26 && t <= 51) || t == 62; }
    static class Bad extends Exception { Bad(String m) { super(m); } }

    static List<Tlv> parseLevel(String s) throws Bad {                    // one level: tag(2) length(2) value(length)
        List<Tlv> out = new ArrayList<>(); int i = 0;
        while (i < s.length()) {
            if (i + 4 > s.length()) throw new Bad("truncated header at " + i);
            String tag = s.substring(i, i + 2), len = s.substring(i + 2, i + 4);
            if (!digits(tag) || !digits(len)) throw new Bad("bad tag or length at " + i);
            int n = Integer.parseInt(len);
            if (n == 0) throw new Bad("empty value for tag " + tag);
            if (i + 4 + n > s.length()) throw new Bad("value of tag " + tag + " runs past the end");
            out.add(new Tlv(tag, s.substring(i + 4, i + 4 + n), new ArrayList<>())); i += 4 + n;
        }
        return out;
    }
    static boolean digits(String s) { if (s.isEmpty()) return false; for (char c : s.toCharArray()) if (c < '0' || c > '9') return false; return true; }

    // validate: "OK" or the first reason, in a fixed order
    static String validate(String s) {
        try { parseAndCheck(s); return "OK"; } catch (Bad b) { return b.getMessage(); }
    }
    static List<Tlv> parseAndCheck(String s) throws Bad {
        for (char c : s.toCharArray()) if (c < 0x20 || c > 0x7E) throw new Bad("bad character");
        List<Tlv> top = parseLevel(s);
        if (top.isEmpty()) throw new Bad("empty payload");
        Tlv last = top.get(top.size() - 1);
        if (!last.tag().equals("63") || last.value().length() != 4) throw new Bad("63 must be last with 4 characters");
        if (!last.value().matches(bug("LOWERCASE_CRC_ACCEPTED") ? "[0-9A-Fa-f]{4}" : "[0-9A-F]{4}")) throw new Bad("bad CRC format");
        String covered = s.substring(0, s.length() - 4);
        if (bug("CRC_WITHOUT_6304")) covered = covered.substring(0, covered.length() - 4);
        if (Integer.parseInt(last.value(), 16) != crc(covered)) throw new Bad("CRC mismatch");
        if (!bug("TAG_00_ANYWHERE") && !top.get(0).tag().equals("00")) throw new Bad("00 must come first");
        checkDup(top, "");
        Map<String, String> f = new HashMap<>();
        for (Tlv t : top) {
            f.put(t.tag(), t.value());
            if (isTemplate(t.tag()) && !bug("NESTED_NOT_PARSED")) {
                try { t.kids().addAll(parseLevel(t.value())); checkDup(t.kids(), ""); }
                catch (Bad b) { throw new Bad("in tag " + t.tag() + ": " + b.getMessage()); }
                if (!t.tag().equals("62") && (t.kids().isEmpty() || !t.kids().get(0).tag().equals("00"))) throw new Bad("in tag " + t.tag() + ": 00 (the id) must come first");
            }
        }
        if (!"01".equals(f.get("00"))) throw new Bad("bad payload format indicator");
        if (f.containsKey("01") && !f.get("01").matches("1[12]")) throw new Bad("01 must be 11 or 12");
        boolean account = false; for (String k : f.keySet()) { int t = Integer.parseInt(k); if (t >= 2 && t <= 51) account = true; }
        if (!account) throw new Bad("no merchant account (02-51)");
        if (!f.getOrDefault("52", "").matches("[0-9]{4}")) throw new Bad("52 must be 4 digits");
        if (!f.getOrDefault("53", "").matches("[0-9]{3}")) throw new Bad("53 must be 3 digits");
        if (f.containsKey("54") && !amountOk(f.get("54"))) throw new Bad("bad amount");
        if ("12".equals(f.get("01")) && !f.containsKey("54") && !bug("DYNAMIC_WITHOUT_AMOUNT")) throw new Bad("dynamic QR needs an amount");
        if (!f.getOrDefault("58", "").matches("[A-Z]{2}")) throw new Bad("58 must be 2 capital letters");
        int nameMax = bug("NAME_LIMIT_26") ? 26 : 25;
        if (!f.containsKey("59") || f.get("59").length() > nameMax) throw new Bad("59 must be 1-25 characters");
        if (!f.containsKey("60") || f.get("60").length() > 15) throw new Bad("60 must be 1-15 characters");
        return top;
    }
    static void checkDup(List<Tlv> l, String where) throws Bad {
        if (bug("DUP_ALLOWED")) return;
        Set<String> seen = new HashSet<>(); for (Tlv t : l) if (!seen.add(t.tag())) throw new Bad("duplicate tag " + t.tag());
    }
    static boolean amountOk(String a) {
        if (a.length() > 13) return false;
        String re = bug("AMOUNT_3_DECIMALS") ? "[0-9]+(\\.[0-9]{1,3})?" : "[0-9]+(\\.[0-9]{1,2})?";
        if (!a.matches(re)) return false;
        for (char c : a.toCharArray()) if (c >= '1' && c <= '9') return true;   // greater than zero
        return false;
    }

    // ---------- the builder ----------
    static String field(String tag, String v) {
        if (v.isEmpty() || v.length() > 99) throw new IllegalArgumentException("tag " + tag + ": length " + v.length() + " not in 1-99");
        return tag + (bug("LEN_NOT_PADDED") ? Integer.toString(v.length()) : String.format("%02d", v.length())) + v;
    }
    static String build(SortedMap<String, String> top, Map<String, SortedMap<String, String>> templates) {
        StringBuilder sb = new StringBuilder();
        SortedMap<String, String> all = new TreeMap<>(top);
        for (var e : templates.entrySet()) { StringBuilder in = new StringBuilder(); e.getValue().forEach((k, v) -> in.append(field(k, v))); all.put(e.getKey(), in.toString()); }
        all.forEach((k, v) -> sb.append(field(k, v)));
        sb.append("6304");
        String covered = bug("CRC_WITHOUT_6304") ? sb.substring(0, sb.length() - 4) : sb.toString();
        return sb.append(hex4(crc(covered))).toString();
    }
    static String withCrc(String body) { String s = body + "6304"; return s + hex4(crcBitwise(s, 0xFFFF)); }   // for hand-made rows: the slow CRC

    // ---------- random valid payloads ----------
    static final String LET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ abcdefghijklmnopqrstuvwxyz";
    static String word(Random r, int min, int max, String al) { int n = min + r.nextInt(max - min + 1); StringBuilder b = new StringBuilder(); for (int i = 0; i < n; i++) b.append(al.charAt(r.nextInt(al.length()))); return b.toString(); }
    record Spec(SortedMap<String, String> top, Map<String, SortedMap<String, String>> tpl) {}
    static Spec randomSpec(Random r) {
        SortedMap<String, String> top = new TreeMap<>(); Map<String, SortedMap<String, String>> tpl = new TreeMap<>();
        top.put("00", "01"); boolean dyn = r.nextBoolean(); top.put("01", dyn ? "12" : "11");
        SortedMap<String, String> acc = new TreeMap<>(); acc.put("00", "in.example.upi"); acc.put("01", word(r, 3, 12, "abcdefghij0123456789.") + "@" + word(r, 2, 8, "abcdxyz"));
        if (r.nextInt(3) == 0) acc.put("02", word(r, 1, 30, LET + "0123456789-/"));
        tpl.put(String.valueOf(26 + r.nextInt(3)), acc);
        top.put("52", String.format("%04d", r.nextInt(10000))); top.put("53", "356");
        if (dyn || r.nextInt(4) == 0) top.put("54", (1 + r.nextInt(99999)) + (r.nextBoolean() ? "" : "." + word(r, 1, 2, "0123456789")));
        top.put("58", "IN"); top.put("59", word(r, 1, 25, LET).replace(' ', 'x')); top.put("60", word(r, 1, 15, LET).replace(' ', 'y'));
        if (r.nextBoolean()) { SortedMap<String, String> add = new TreeMap<>(); add.put("05", word(r, 1, 25, "ABCDEF0123456789")); if (r.nextBoolean()) add.put("07", word(r, 1, 8, "0123456789")); tpl.put("62", add); }
        return new Spec(top, tpl);
    }
    // an independent reading of a built payload into one flat map "tag" / "tag.sub" -> value (for round trips)
    static Map<String, String> flat(String s) throws Bad {
        Map<String, String> m = new TreeMap<>();
        for (Tlv t : parseAndCheck(s)) { if (t.kids().isEmpty()) m.put(t.tag(), t.value()); else for (Tlv k : t.kids()) m.put(t.tag() + "." + k.tag(), k.value()); }
        m.remove("63"); return m;
    }
    static Map<String, String> flat(Spec sp) { Map<String, String> m = new TreeMap<>(sp.top()); sp.tpl().forEach((k, v) -> v.forEach((a, b) -> m.put(k + "." + a, b))); return m; }

    static String[][] REJECTS() {
        String acc = "26260014in.example.upi0104a@bk", tail = "5204581253033565802IN5904Ravi6007Chennai", good = withCrc("000201" + acc + tail);
        String lower = good.substring(0, good.length() - 4) + good.substring(good.length() - 4).toLowerCase();
        return new String[][] {
        {good, "OK"},
        {withCrc("000201010212" + acc + "52045812530335654061250.55802IN5904Ravi6007Chennai"), "OK"},
        {"000201" + acc + tail + "6304" + "ABCD", "CRC mismatch"},
        {lower, "bad CRC format"},
        {good.substring(0, 10), "value of tag 26 runs past the end"},
        {withCrc(acc + "000201" + tail), "00 must come first"},
        {withCrc("000201" + acc + tail + "5904Anil"), "duplicate tag 59"},
        {withCrc("000201" + "26140014in.example" + tail), "in tag 26: value of tag 00 runs past the end"},
        {withCrc("000201" + "26140110a@bk.co.in" + tail), "in tag 26: 00 (the id) must come first"},
        {withCrc("000201010212" + acc + tail), "dynamic QR needs an amount"},
        {withCrc("000201" + acc + "5204581253033565407100.5055802IN5904Ravi6007Chennai"), "bad amount"},
        {withCrc("000201" + acc + "520458125303356540500.005802IN5904Ravi6007Chennai"), "bad amount"},
        {withCrc("000201" + acc + "5204581253033565802IN5926ABCDEFGHIJKLMNOPQRSTUVWXYZ6007Chennai"), "59 must be 1-25 characters"},
        {withCrc("000201" + acc + "5204581253033565802in5904Ravi6007Chennai"), "58 must be 2 capital letters"},
        {withCrc("000201" + tail), "no merchant account (02-51)"},
        {withCrc("000202" + acc + tail), "bad payload format indicator"},
        {good.replace("Ravi", "R\u00e4vi"), "bad character"},
        {withCrc("000201" + acc + "52045812530335654005802IN5904Ravi6007Chennai"), "empty value for tag 54"},
    }; }
    // the checks the planted bugs must fail: CRC table vs bitwise, the hand-made rows, and random round trips
    static long quick(int n) {
        long f = 0; Random r = new Random(126);
        for (int i = 0; i < n; i++) { String s = word(r, 0, 120, LET + "0123456789.@-/"); if (crc(s) != crcBitwise(s, 0xFFFF)) f++; }
        for (String[] row : REJECTS()) if (!validate(row[0]).equals(row[1])) f++;
        Random g = new Random(12600);
        for (int i = 0; i < n; i++) { Spec sp = randomSpec(g); String p = build(sp.top(), sp.tpl());
            try { if (!flat(p).equals(flat(sp)) || !p.substring(p.length() - 4).equals(hex4(crcBitwise(p.substring(0, p.length() - 4), 0xFFFF)))) f++; } catch (Bad b) { f++; } }
        return f;
    }

    public static void main(String[] args) throws Exception {
        long fails = 0;
        System.out.println("== 1. CRC-16/CCITT-FALSE: table vs bit by bit, and the published check values ==");
        System.out.println("  \"123456789\": table " + hex4(crc("123456789")) + ", bitwise " + hex4(crcBitwise("123456789", 0xFFFF)) + " (check value 29B1); with init 0 (XMODEM): " + hex4(crcBitwise("123456789", 0)) + " (check value 31C3)");
        Random r = new Random(126); int agree = 0;
        for (int i = 0; i < 20000; i++) { String s = word(r, 0, 120, LET + "0123456789.@-/"); if (crc(s) == crcBitwise(s, 0xFFFF)) agree++; else fails++; }
        System.out.println("  table = bitwise on " + agree + " of 20000 random strings");
        if (!hex4(crcBitwise("123456789", 0xFFFF)).equals("29B1") || !hex4(crcBitwise("123456789", 0)).equals("31C3")) fails++;

        System.out.println("\n== 2. One payload, built and read back as a tree ==");
        SortedMap<String, String> top = new TreeMap<>(Map.of("00", "01", "01", "12", "52", "5812", "53", "356", "54", "250.00", "58", "IN", "59", "Ravi Tiffin Centre", "60", "Chennai"));
        SortedMap<String, String> acc = new TreeMap<>(Map.of("00", "in.example.upi", "01", "ravitiffin@okbank")), add = new TreeMap<>(Map.of("05", "BILL0042"));
        String ex = build(top, new TreeMap<>(Map.of("26", acc, "62", add)));
        System.out.println("  " + ex + "  (" + ex.length() + " characters)");
        for (Tlv t : parseAndCheck(ex)) {
            System.out.printf("  %s %02d %s%n", t.tag(), t.value().length(), t.kids().isEmpty() ? t.value() : "(template)");
            for (Tlv k : t.kids()) System.out.printf("      %s %02d %s%n", k.tag(), k.value().length(), k.value());
        }
        System.out.println("  CRC over the first " + (ex.length() - 4) + " characters (ending in \"6304\"): " + hex4(crcBitwise(ex.substring(0, ex.length() - 4), 0xFFFF)) + "; validate: " + validate(ex));

        System.out.println("\n== 3. Hand-made payloads: expected vs got ==");
        int rows = 0;
        for (String[] row : REJECTS()) { String got = validate(row[0]); rows++; boolean ok = got.equals(row[1]); if (!ok) fails++;
            if (!BUG.isEmpty()) continue;
            System.out.printf("  %-4s %-45s <- %s%n", ok ? "ok" : "FAIL", got, row[0].length() > 70 ? row[0].substring(0, 34) + "..." + row[0].substring(row[0].length() - 30) : row[0]); }

        System.out.println("\n== 4. 20,000 random valid payloads: build, validate, read back, compare ==");
        Random g = new Random(12600); int rt = 0, minLen = 999, maxLen = 0; List<String> keep = new ArrayList<>();
        for (int i = 0; i < 20000; i++) {
            Spec sp = randomSpec(g); String p = build(sp.top(), sp.tpl()); minLen = Math.min(minLen, p.length()); maxLen = Math.max(maxLen, p.length());
            boolean ok;
            try { ok = flat(p).equals(flat(sp)) && p.substring(p.length() - 4).equals(hex4(crcBitwise(p.substring(0, p.length() - 4), 0xFFFF))); } catch (Bad b) { ok = false; }
            if (ok) rt++; else fails++;
            if (i < 300) keep.add(p);
        }
        System.out.println("  round trips equal (and the CRC equals the slow CRC over everything before it): " + rt + " of 20000; lengths " + minLen + "-" + maxLen + " characters");

        System.out.println("\n== 5. Damage: what the checks catch ==");
        Map<String, Integer> why1 = new TreeMap<>(); long singles = 0, swaps = 0; Map<String, Integer> why2 = new TreeMap<>();
        for (String p : keep) for (int i = 0; i < p.length(); i++) {
            for (char c = 0x20; c <= 0x7E; c++) if (c != p.charAt(i)) { singles++; why1.merge(kind(validate(p.substring(0, i) + c + p.substring(i + 1))), 1, Integer::sum); }
            if (i + 1 < p.length() && p.charAt(i) != p.charAt(i + 1)) { swaps++; why2.merge(kind(validate(p.substring(0, i) + p.charAt(i + 1) + p.charAt(i) + p.substring(i + 2))), 1, Integer::sum); }
        }
        System.out.printf("  every single-character change on 300 payloads: %,d changes -> %s%n", singles, why1);
        System.out.printf("  every swap of two different neighbours: %,d swaps -> %s%n", swaps, why2);
        if (why1.containsKey("accepted") || why2.containsKey("accepted")) fails++;
        Random d = new Random(31); Map<String, Integer> why3 = new TreeMap<>(); int n3 = 300000;
        for (int k = 0; k < n3; k++) { char[] a = keep.get(d.nextInt(keep.size())).toCharArray(); Set<Integer> at = new HashSet<>();
            while (at.size() < 3) at.add(d.nextInt(a.length));
            for (int i : at) { char c; do c = (char) (0x30 + d.nextInt(10)); while (c == a[i]); a[i] = c; }      // three digits changed to other digits
            why3.merge(kind(validate(new String(a))), 1, Integer::sum); }
        System.out.printf("  %,d payloads with 3 random positions changed to other digits -> %s (1 in 65,536 of those reaching the CRC is %.1f)%n", n3, why3, (n3 - why3.getOrDefault("structure", 0)) / 65536.0);

        System.out.println("\n== checks failed in sections 1-5: " + fails + " ==");
        if (args.length > 0 && BUG.isEmpty()) try (PrintWriter w = new PrintWriter(args[0])) {
            for (String[] row : REJECTS()) w.println("R\t" + row[0] + "\t" + validate(row[0]));
            Random g2 = new Random(12600); for (int i = 0; i < 20000; i++) { Spec sp = randomSpec(g2); String p = build(sp.top(), sp.tpl()); w.println("V\t" + p + "\t" + flat(sp)); }
            Random d2 = new Random(77); for (int k = 0; k < 20000; k++) { char[] a = keep.get(d2.nextInt(keep.size())).toCharArray(); int i = d2.nextInt(a.length); a[i] = (char) (0x20 + d2.nextInt(95)); String s = new String(a); w.println("D\t" + s + "\t" + validate(s)); }
        }
        System.out.println("\n== 6. Planted bugs (each must fail the CRC comparison, a hand-made row or a round trip) ==");
        int caught = 0; String[] bugs = {"CRC_INIT_ZERO", "CRC_WITHOUT_6304", "LEN_NOT_PADDED", "NESTED_NOT_PARSED", "DUP_ALLOWED", "AMOUNT_3_DECIMALS", "NAME_LIMIT_26", "LOWERCASE_CRC_ACCEPTED", "TAG_00_ANYWHERE", "DYNAMIC_WITHOUT_AMOUNT"};
        for (String b : bugs) { BUG = b; long n = quick(2000); BUG = ""; if (n > 0) caught++; System.out.printf("  %-24s failed checks: %,d%s%n", b, n, n > 0 ? "" : "  NOT CAUGHT"); }
        System.out.println("caught " + caught + " of " + bugs.length + "; without a bug: " + quick(2000) + " failed");
    }
    static String kind(String v) { return v.equals("OK") ? "accepted" : v.equals("CRC mismatch") ? "CRC" : v.startsWith("truncated") || v.startsWith("bad tag") || v.startsWith("empty") || v.contains("runs past") || v.startsWith("63 must") ? "structure" : v.equals("bad CRC format") ? "CRC format" : "rules"; }
}
```

Real output (JDK 21):

```text
== 1. CRC-16/CCITT-FALSE: table vs bit by bit, and the published check values ==
  "123456789": table 29B1, bitwise 29B1 (check value 29B1); with init 0 (XMODEM): 31C3 (check value 31C3)
  table = bitwise on 20000 of 20000 random strings

== 2. One payload, built and read back as a tree ==
  00020101021226390014in.example.upi0117ravitiffin@okbank5204581253033565406250.005802IN5918Ravi Tiffin Centre6007Chennai62120508BILL004263041B87  (143 characters)
  00 02 01
  01 02 12
  26 39 (template)
      00 14 in.example.upi
      01 17 ravitiffin@okbank
  52 04 5812
  53 03 356
  54 06 250.00
  58 02 IN
  59 18 Ravi Tiffin Centre
  60 07 Chennai
  62 12 (template)
      05 08 BILL0042
  63 04 1B87
  CRC over the first 139 characters (ending in "6304"): 1B87; validate: OK

== 3. Hand-made payloads: expected vs got ==
  ok   OK                                            <- 00020126260014in.example.upi0104a@...2IN5904Ravi6007Chennai6304AC91
  ok   OK                                            <- 00020101021226260014in.example.upi...2IN5904Ravi6007Chennai630417AC
  ok   CRC mismatch                                  <- 00020126260014in.example.upi0104a@...2IN5904Ravi6007Chennai6304ABCD
  ok   bad CRC format                                <- 00020126260014in.example.upi0104a@...2IN5904Ravi6007Chennai6304ac91
  ok   value of tag 26 runs past the end             <- 0002012626
  ok   00 must come first                            <- 26260014in.example.upi0104a@bk0002...2IN5904Ravi6007Chennai6304AC7C
  ok   duplicate tag 59                              <- 00020126260014in.example.upi0104a@...avi6007Chennai5904Anil6304E544
  ok   in tag 26: value of tag 00 runs past the end  <- 00020126140014in.example5204581253...2IN5904Ravi6007Chennai6304C40E
  ok   in tag 26: 00 (the id) must come first        <- 00020126140110a@bk.co.in5204581253...2IN5904Ravi6007Chennai63044C0A
  ok   dynamic QR needs an amount                    <- 00020101021226260014in.example.upi...2IN5904Ravi6007Chennai63043C49
  ok   bad amount                                    <- 00020126260014in.example.upi0104a@...2IN5904Ravi6007Chennai6304A261
  ok   bad amount                                    <- 00020126260014in.example.upi0104a@...2IN5904Ravi6007Chennai6304C900
  ok   59 must be 1-25 characters                    <- 00020126260014in.example.upi0104a@...PQRSTUVWXYZ6007Chennai6304B0F1
  ok   58 must be 2 capital letters                  <- 00020126260014in.example.upi0104a@...2in5904Ravi6007Chennai63041BBF
  ok   no merchant account (02-51)                   <- 0002015204581253033565802IN5904Ravi6007Chennai630458C9
  ok   bad payload format indicator                  <- 00020226260014in.example.upi0104a@...2IN5904Ravi6007Chennai6304A9F2
  ok   bad character                                 <- 00020126260014in.example.upi0104a@...2IN5904Rävi6007Chennai6304AC91
  ok   empty value for tag 54                        <- 00020126260014in.example.upi0104a@...2IN5904Ravi6007Chennai63047086

== 4. 20,000 random valid payloads: build, validate, read back, compare ==
  round trips equal (and the CRC equals the slow CRC over everything before it): 20000 of 20000; lengths 84-208 characters

== 5. Damage: what the checks catch ==
  every single-character change on 300 payloads: 3,717,794 changes -> {CRC=2537386, CRC format=94800, structure=1085608}
  every swap of two different neighbours: 36,081 swaps -> {CRC=26686, structure=9395}
  300,000 payloads with 3 random positions changed to other digits -> {CRC=175255, accepted=1, rules=2, structure=124742} (1 in 65,536 of those reaching the CRC is 2.7)

== checks failed in sections 1-5: 0 ==

== 6. Planted bugs (each must fail the CRC comparison, a hand-made row or a round trip) ==
  CRC_INIT_ZERO            failed checks: 4,013
  CRC_WITHOUT_6304         failed checks: 2,013
  LEN_NOT_PADDED           failed checks: 2,000
  NESTED_NOT_PARSED        failed checks: 2,002
  DUP_ALLOWED              failed checks: 1
  AMOUNT_3_DECIMALS        failed checks: 1
  NAME_LIMIT_26            failed checks: 1
  LOWERCASE_CRC_ACCEPTED   failed checks: 1
  TAG_00_ANYWHERE          failed checks: 1
  DYNAMIC_WITHOUT_AMOUNT   failed checks: 1
caught 10 of 10; without a bug: 0 failed
```

**What the output shows:**
- **Section 1:** the table and the bit-by-bit CRC agree, and both match the published check values.
- **Section 2:** the example has **143 characters**; the tree shows the two templates (26 and 62) with their inner fields.
- **Section 3:** 18 hand-made rows, each with exactly the expected verdict.
- **Section 4:** 20,000 of 20,000 random payloads read back to exactly what went in.
- **Section 5, the CRC's power, measured:**
  - **Every one** of 3,717,794 single-character changes was rejected: 1,085,608 broke the structure, 94,800 made the CRC field non-hex, and the other 2,537,386 were caught by the CRC. None reached the field rules. (A CRC-16 catches every error burst of 16 bits or less, from memory; one changed byte is 8 bits.)
  - **Every one** of 36,081 neighbour swaps was rejected.
  - 300,000 payloads with 3 digits changed: 124,742 broke the structure; of the rest, **1 was accepted** and 2 passed the CRC but failed a field rule. 1 in 65,536 of 175,258 is 2.7, and 3 got past the CRC: about what a 16-bit check promises. **A CRC is not a signature.**

**The independent Python check** (run on the dump of the same run):

```python
# Independent check for Low-Level Design Day 126: binascii.crc_hqx for the CRC and a Python reader written from the rules, on the dumped payloads
import sys, binascii
def crc(s): return binascii.crc_hqx(s.encode('latin-1'), 0xFFFF)       # CRC-CCITT with init 0xFFFF = CRC-16/CCITT-FALSE
def level(s):
    out, i = [], 0
    while i < len(s):
        if len(s) - i < 4: raise ValueError(f'truncated header at {i}')
        tag, ln = s[i:i + 2], s[i + 2:i + 4]
        if not (tag.isdigit() and ln.isdigit() and tag.isascii() and ln.isascii()): raise ValueError(f'bad tag or length at {i}')
        n = int(ln)
        if n == 0: raise ValueError(f'empty value for tag {tag}')
        if i + 4 + n > len(s): raise ValueError(f'value of tag {tag} runs past the end')
        out.append((tag, s[i + 4:i + 4 + n])); i += 4 + n
    return out
def only(s, chars, n=None): return (n is None or len(s) == n) and len(s) > 0 and all(c in chars for c in s)
D, H = '0123456789', '0123456789ABCDEF'
def amount_ok(a):
    if len(a) > 13: return False
    whole, dot, frac = a.partition('.')
    if not only(whole, D) or (dot and not (1 <= len(frac) <= 2 and only(frac, D))): return False
    return any(c in '123456789' for c in a)
def verdict(s):
    try: return read(s)[0]
    except ValueError as e: return str(e)
def read(s):
    if any(not (32 <= ord(c) <= 126) for c in s): raise ValueError('bad character')
    top = level(s)
    if not top: raise ValueError('empty payload')
    if top[-1][0] != '63' or len(top[-1][1]) != 4: raise ValueError('63 must be last with 4 characters')
    if not only(top[-1][1], H, 4): raise ValueError('bad CRC format')
    if int(top[-1][1], 16) != crc(s[:-4]): raise ValueError('CRC mismatch')
    if top[0][0] != '00': raise ValueError('00 must come first')
    tags = [t for t, _ in top]
    for t in tags:
        if tags.count(t) > 1: raise ValueError(f'duplicate tag {t}')
    flat, f = {}, dict(top)
    for t, v in top:
        if 26 <= int(t) <= 51 or t == '62':
            try:
                kids = level(v); kt = [k for k, _ in kids]
                for k in kt:
                    if kt.count(k) > 1: raise ValueError(f'duplicate tag {k}')
            except ValueError as e: raise ValueError(f'in tag {t}: {e}')
            if t != '62' and (not kids or kids[0][0] != '00'): raise ValueError(f'in tag {t}: 00 (the id) must come first')
            for k, kv in kids: flat[f'{t}.{k}'] = kv
        elif t != '63': flat[t] = v
    if f.get('00') != '01': raise ValueError('bad payload format indicator')
    if '01' in f and f['01'] not in ('11', '12'): raise ValueError('01 must be 11 or 12')
    if not any(2 <= int(t) <= 51 for t in f): raise ValueError('no merchant account (02-51)')
    if not only(f.get('52', ''), D, 4): raise ValueError('52 must be 4 digits')
    if not only(f.get('53', ''), D, 3): raise ValueError('53 must be 3 digits')
    if '54' in f and not amount_ok(f['54']): raise ValueError('bad amount')
    if f.get('01') == '12' and '54' not in f: raise ValueError('dynamic QR needs an amount')
    if not only(f.get('58', ''), 'ABCDEFGHIJKLMNOPQRSTUVWXYZ', 2): raise ValueError('58 must be 2 capital letters')
    if '59' not in f or len(f['59']) > 25: raise ValueError('59 must be 1-25 characters')
    if '60' not in f or len(f['60']) > 15: raise ValueError('60 must be 1-15 characters')
    return 'OK', flat
diff = {'R': 0, 'V': 0, 'D': 0}; cnt = {'R': 0, 'V': 0, 'D': 0}
for line in open(sys.argv[1], encoding='utf-8'):
    k, p, j = line.rstrip('\n').split('\t'); cnt[k] += 1
    if k == 'V':
        try: got = '{' + ', '.join(f'{a}={b}' for a, b in sorted(read(p)[1].items())) + '}'
        except ValueError as e: got = str(e)
    else: got = verdict(p)
    diff[k] += got != j
print(f"hand-made rows: {cnt['R']}, {diff['R']} differ; valid payloads read back: {cnt['V']}, {diff['V']} differ; damaged payloads: {cnt['D']}, {diff['D']} differ")
print('check value "123456789":', format(crc('123456789'), '04X'), '| total differ:', sum(diff.values()))
```

Real output:

```text
hand-made rows: 18, 0 differ; valid payloads read back: 20000, 0 differ; damaged payloads: 20000, 0 differ
check value "123456789": 29B1 | total differ: 0
test of the test (100 Java answers changed in a copy): total differ: 100
```

## 8. How the built-in pieces work inside
```java
import java.nio.charset.StandardCharsets; import java.util.*;
// The JDK behaviours Day 126's code depends on, printed on the box's JDK 21
public class BuiltIns {
    public static void main(String[] a) {
        System.out.println("1. String.format(\"%04X\", 0x1B7) = " + String.format("%04X", 0x1B7) + "   String.format(\"%04x\", 0x1B7) = " + String.format("%04x", 0x1B7));
        System.out.println("2. Integer.parseInt(\"1b87\", 16) = " + Integer.parseInt("1b87", 16) + "   Integer.parseInt(\"+1B8\", 16) = " + Integer.parseInt("+1B8", 16) + "   (both accepted: the regex [0-9A-F]{4} must run first)");
        System.out.println("3. Character.isDigit('\u0663') = " + Character.isDigit('\u0663') + " (ARABIC-INDIC DIGIT THREE); Integer.parseInt(\"0\u0663\") = " + Integer.parseInt("0\u0663") + "   ('0' <= c && c <= '9' is false for it)");
        System.out.println("4. \"R\u00e4vi\".length() = " + "R\u00e4vi".length() + ", UTF-8 bytes = " + "R\u00e4vi".getBytes(StandardCharsets.UTF_8).length + "   (a length field must say which one it counts)");
        System.out.println("5. new TreeMap of \"9\", \"10\", \"62\", \"26\": " + new TreeMap<>(Map.of("9", 1, "10", 1, "62", 1, "26", 1)).keySet() + "   2-digit tags: " + new TreeMap<>(Map.of("09", 1, "10", 1, "62", 1, "26", 1)).keySet());
        System.out.println("6. Integer.toString(5) = \"" + Integer.toString(5) + "\"   String.format(\"%02d\", 5) = \"" + String.format("%02d", 5) + "\"");
        System.out.println("7. \"0002AB\".substring(4, 6) = \"" + "0002AB".substring(4, 6) + "\"   \"0002AB\".substring(4, 9) throws " + tryIt(() -> "0002AB".substring(4, 9)));
        char c = 'A'; System.out.println("8. (c << 8) for 'A' = 0x" + Integer.toHexString(c << 8) + "   ((0xFFFF << 1) & 0xFFFF) = 0x" + Integer.toHexString((0xFFFF << 1) & 0xFFFF) + "   (int keeps 32 bits: mask back to 16)");
    }
    static String tryIt(Runnable r) { try { r.run(); return "nothing"; } catch (RuntimeException e) { return e.getClass().getSimpleName(); } }
}
```

Real output (JDK 21):

```text
1. String.format("%04X", 0x1B7) = 01B7   String.format("%04x", 0x1B7) = 01b7
2. Integer.parseInt("1b87", 16) = 7047   Integer.parseInt("+1B8", 16) = 440   (both accepted: the regex [0-9A-F]{4} must run first)
3. Character.isDigit('٣') = true (ARABIC-INDIC DIGIT THREE); Integer.parseInt("0٣") = 3   ('0' <= c && c <= '9' is false for it)
4. "Rävi".length() = 4, UTF-8 bytes = 5   (a length field must say which one it counts)
5. new TreeMap of "9", "10", "62", "26": [10, 26, 62, 9]   2-digit tags: [09, 10, 26, 62]
6. Integer.toString(5) = "5"   String.format("%02d", 5) = "05"
7. "0002AB".substring(4, 6) = "AB"   "0002AB".substring(4, 9) throws StringIndexOutOfBoundsException
8. (c << 8) for 'A' = 0x4100   ((0xFFFF << 1) & 0xFFFF) = 0xfffe   (int keeps 32 bits: mask back to 16)
```

- **(1) `%04X`:** uppercase hex, padded to 4. `%04x` would write `01b7`, which the lab's reader rejects.
- **(2) `Integer.parseInt(s, 16)`** accepts lowercase **and a leading `+`**. `"+1B8"` is 4 characters and parses to 440. That is why `parseAndCheck` matches `[0-9A-F]{4}` **before** parsing.
- **(3) `Character.isDigit`** is true for Arabic-Indic digits, and `parseInt` accepts them. The lab's `digits` compares with `'0'` and `'9'`, and the character check rejects non-ASCII first anyway.
- **(4) Characters vs bytes:** `"Rävi"` is 4 characters but 5 UTF-8 bytes. A length field must say which it counts; the lab avoids the question by allowing ASCII only.
- **(5) `TreeMap<String, …>`** sorts text, so `"10" < "9"`. With fixed 2-digit tags (`"09"`), text order is number order, so the builder can sort strings.
- **(6) `Integer.toString(5)`** is `"5"`; a length must be `"05"`. The planted bug `LEN_NOT_PADDED` failed all 2,000 round trips.
- **(7) `substring(4, 9)`** on a short string throws. `parseLevel` checks `i + 4 + n > s.length()` first, so bad input gives a message, not an exception.
- **(8) CRC arithmetic in `int`:** shifting left keeps the high bits, so the code masks with `& 0xFFFF` after each step.

## 9. Dry run
**Reading `5303356` at position 0:** tag `53`, length `03`, value `356` (positions 4–6), next field at 7.

**Reading the broken template `26140014in.example`:** the outer level reads tag 26 with 14 characters: `0014in.example`. The inner level reads tag `00` with length `14`, but only 10 characters (`in.example`) are left: "in tag 26: value of tag 00 runs past the end".

**The CRC of one character `A` (0x41)**, from 0xFFFF:
- XOR the byte into the high half: 0xFFFF ^ 0x4100 = **0xBEFF**.
- 8 steps: if the top bit is 1, shift left and XOR 0x1021; else just shift (all kept to 16 bits):

| step | top bit | result |
|---|---|---|
| 1 | 1 | 6DDF |
| 2 | 0 | DBBE |
| 3 | 1 | A75D |
| 4 | 1 | 5E9B |
| 5 | 0 | BD36 |
| 6 | 1 | 6A4D |
| 7 | 0 | D49A |
| 8 | 1 | **B915** |

The table version does the 8 steps at once: `TABLE[0xBE]` holds what 8 steps do to `0xBE00`. (Computed with Python; `binascii.crc_hqx(b'A', 0xFFFF)` also gives B915.) Why tables work, and the faster "slicing" versions, are in [Backend Day 105](../backend/day-105-how-crc32-and-crc32c-work-inside.md) for CRC-32.

**Building `54` for 250.00:** value `250.00` has 6 characters, so `54` + `06` + `250.00` = `5406250.00`.

## 10. Sizes and speed, measured
- **Payload lengths:** 84–208 characters over 20,000 random payloads; the example is 143. Names up to 25 and cities up to 15 keep the code small enough for a sticker that is easy to scan (the QR "version" a length needs is a QR-library question, not covered).
- **Lengths of 99 at most:** a template holds at most 99 characters including its inner tags and lengths, so the builder throws on a longer value instead of writing a wrong length.
- **Speed:** not timed. Validation reads each character a constant number of times (the character check, one TLV pass per level, one CRC pass), so it is linear; for 200 characters that is far below anything a phone notices.
- **What a CRC-16 misses (Section 7):** about 1 in 65,536 random damages that keep the structure. A shop with 1,000 scans a day of badly damaged codes would see one silently wrong decode every couple of months, if damage were that random. In practice the QR picture's own error correction fixes most damage before this text is read (from memory), and the payment app shows the payee's name before paying.

## 11. Extensibility: likely follow-ups
1. **A new field:** give it an unused tag and a rule. Old readers that ignore unknown tags keep working, because TLV lets them skip by length. (The lab ignores unknown top-level tags already.)
2. **Non-ASCII names:** decide that lengths count characters (or bytes), and check the CRC over the UTF-8 bytes. Then `crc` must take bytes, not `char`s.
3. **A signed payload:** a CRC stops accidents, not fraud. A signature field (over everything before it) needs keys and a trust list; this is how you stop a fake sticker being pasted over a real one (otherwise the app shows the payee name, and the customer must read it).
4. **Typed results:** `sealed interface Result permits Ok, Rejected` with the reason as an enum plus the position.
5. **A streaming reader** for long TLV (as in card chips' BER-TLV, from memory) where lengths can be longer than one byte.

## 12. Common mistakes
1. **Computing the CRC without `6304`,** or over the whole string including the CRC. Builder and reader then disagree with every other library. (`CRC_WITHOUT_6304` failed 2,013 checks: the bit-by-bit comparison caught it, because a builder and reader with the **same** mistake still agree with each other.)
2. **Starting the CRC at 0** instead of 0xFFFF (that is the XMODEM variant). `CRC_INIT_ZERO` failed 4,013 checks.
3. **Writing lengths without zero padding.**
4. **Taking a substring before checking the length fits.**
5. **Trusting `parseInt` to validate:** it accepts `+`, lowercase hex and non-ASCII digits.
6. **Not reading templates,** so a broken inner field passes (`NESTED_NOT_PARSED`).
7. **Allowing duplicate tags:** which one wins is then up to each reader. Two readers paying two different amounts is the worst kind of bug.
8. **Rounding an amount with 3 decimals** instead of rejecting it.
9. **Off-by-one limits** (`NAME_LIMIT_26`).
10. **Treating a CRC as security.**

## 13. Every-corner checklist
- [ ] Printable ASCII only; lengths are 2 digits, 01–99; tags are 2 digits.
- [ ] Every value fits before it is taken; a truncated header is its own error.
- [ ] `63` last with 4 uppercase hex characters; CRC over everything before them, `6304` included.
- [ ] `00` = `01` and first; no duplicate tags at either level.
- [ ] Templates 26–51 and 62 read with the same reader; account templates start with `00`.
- [ ] 52 four digits, 53 three digits, 58 two capitals, 59 1–25, 60 1–15.
- [ ] Amount: digits, optional `.` and 1–2 decimals, more than zero, at most 13 characters; required when `01` = 12.
- [ ] The builder sorts 2-digit tags, pads lengths, and refuses values of length 0 or over 99.
- [ ] The CRC is tested against the published check value, not only against itself.

## 14. Interview questions with answers
1. **Why TLV and not JSON?** It is compact, needs no escaping, and readers can skip unknown fields by length. JSON in a QR would be bigger and need a JSON parser on every device.
2. **Why is the CRC computed over `6304` too?** So the CRC's own tag and length are protected, and there is one exact rule for which characters count: all but the last 4.
3. **What does a CRC-16 catch?** Every single-character change and every neighbour swap (measured), and every burst of up to 16 bits (from memory). About 1 in 65,536 random larger damages gets through.
4. **Is the CRC a security feature?** No. Anyone can recompute it. A fake sticker has a valid CRC. Security comes from showing the payee's verified name, or from signatures.
5. **Why reject a lowercase CRC?** The format says uppercase; accepting variants means two strings for one payment, and different readers disagreeing.
6. **How do you parse nested templates?** With the same level reader, called again on the template's value; report inner errors with the outer tag.
7. **Why check the CRC before the field rules?** A damaged code should be reported as damaged, not as a misleading field error.
8. **What happens with a length longer than what is left?** "Runs past the end", never an exception.
9. **Static vs dynamic codes?** Static is printed once, the payer types the amount; dynamic is per bill and must carry the amount.
10. **How do you test a CRC?** Against the published check value, against a bit-by-bit version, and against an independent implementation (Python's `binascii.crc_hqx`).

## 15. Scenario-based questions
1. **"Some phones say 'invalid QR' for our new stickers."** Build one payload, and compute its CRC with an independent tool. Most likely the CRC excludes `6304`, starts at 0, or is lowercase.
2. **"Customers paid the wrong amount."** Check for duplicate `54` fields, or a builder that writes an amount with 3 decimals that one app rounds and another rejects.
3. **"A shop's sticker was replaced with a fraudster's."** The CRC can't help. The app must show the verified payee name, and the shop owner should check stickers; signed payloads are the real fix.
4. **"We want to add a loyalty id."** Put it in the additional-data template 62 under an unused inner tag; old readers ignore it.
5. **"The merchant's name is in Tamil."** Decide characters vs bytes for lengths, compute the CRC over UTF-8 bytes, and test with a non-ASCII check value.

## 16. Quick revision
- TLV: 2-digit tag, 2-digit length, value; templates are TLV inside a value.
- Order: characters → structure → `63` last and uppercase hex → CRC → `00` first → duplicates → templates → field rules.
- CRC-16/CCITT-FALSE: poly 0x1021, start 0xFFFF; `"123456789"` → `29B1`; over everything before the last 4 characters, `6304` included.
- Builder: sorted 2-digit tags, `%02d` lengths, `%04X` CRC.
- Measured: every single change and neighbour swap caught; about 1 in 65,536 random bigger damages slips through. Not security.
- Related: check digits (Luhn, Verhoeff, IBAN) in [Low-Level Design Day 123](day-123-check-digit-validation-library.md); CRC internals in [Backend Day 105](../backend/day-105-how-crc32-and-crc32c-work-inside.md); amounts as exact decimals in [Backend Day 42](../backend/day-42-money-bigdecimal-rounding.md).

**Practice:** [day-126-practice-problems.md](day-126-practice-problems.md): 3 estimates, 3 design questions and 6 Java problems.
