# Backend Day 124: How a Java `switch` Works Inside (javac turns every `switch` into one of **two JVM instructions**: `tableswitch`, an array with one slot per value from the smallest label to the largest, or `lookupswitch`, a sorted list of (label, jump) pairs searched like a phone book. The choice is one line of arithmetic in javac: **tableswitch when (largest − smallest + 1) ≤ 5 × (number of labels) − 10**, so one or two labels never get a table. A `String` switch becomes **two** switches: one on `hashCode()`, with `equals` checks inside each hash bucket, then one on the case's position. An `enum` switch uses `ordinal()` directly if the enum is in the same file, otherwise a hidden `$SwitchMap` array that keeps working after someone reorders the enum. Testing 4,000 switches compiled by the real javac on this box: my rebuild matched every instruction, every table and all 177,025 answers)

**Goal:**
- Know what javac writes for each kind of switch on JDK 21: `int` / `char` / `short` / `byte`, `String`, `enum`, and (briefly) pattern switches, and how the JVM runs `tableswitch` and `lookupswitch`.
- Know the exact rule javac uses to choose (from `Gen.handleSwitch`), why it computes in `long`, and its corners: an empty switch has **no** instruction, a switch with only `default` is a `lookupswitch` with 0 pairs, `case 1, 2 ->` counts as two labels.
- Know the String-switch details that surprise people: colliding strings (`"Aa"`, `"BB"` and `"C#"` all hash to 2112), the `equals` checks run **last label first**, `switch (null)` throws `NullPointerException`, and the default takes a position too.
- Know the costs on this box: a dense `int` switch about 8.80–10.44 ns per call with unpredictable inputs, a sparse one 10.74–12.91 ns, a 16-word `String` switch 25.53–28.30 ns (slower than `HashMap.get` here, 16.97–19.62 ns).
- Ready for: "Is a switch faster than if-else?", "How does a String switch work?", "What is tableswitch vs lookupswitch?", "What happens if I reorder an enum without recompiling the code that switches on it?".

**Run:** `javac SwLab.java && java SwLab` on JDK 21 (about 4 s: the rule, the corner cases read back with `javap`, the enum recompiling story, then 3,000 random `int` switches and 1,000 random `String` switches compiled by javac and checked three ways, then 10 planted bugs). It needs the full JDK (it calls the compiler and `javap` from inside Java). The timed part: `javac SwTimed.java && java SwTimed` (about 19 s).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- **The source of the rules:** this box's `lib/src.zip` is a broken link, so I read javac's `jvm/Gen.java` (`handleSwitch`) and `comp/Lower.java` (`visitStringSwitch`, `visitEnumSwitch`, the enum mappings) from the OpenJDK **jdk21u** repository on GitHub. Section 1 quotes them (shortened). Because that is not byte-for-byte the installed compiler, **every rule was checked against the installed javac**: the lab compiles real switches, reads the instructions back with the real `javap`, and runs them. What the JVM's interpreter and JIT do inside (binary search, jump tables in machine code) is **from memory**, and so is everything about other Java versions and Spring.
- **Three ways for every switch:** (1) my rebuild of javac's choice and tables, run by a small interpreter; (2) the method javac really compiled, called through reflection; (3) a truth that shares no code with either: a plain `HashMap` from label to answer.
- `SwLab` printed the same output on 6 runs (md5 `2a33fb3c`), and the pasted output is a 7th. `SwTimed`'s numbers are ranges over 7 runs (6 plus the one pasted).
- **Checked by a separate program:** `java SwLab FILE` dumps every switch (labels, javac's instruction, every input with the real answer). `xcheck.py` (Python 3.13.5) recomputes everything with its own `String.hashCode`, the rule in its short form (span ≤ 5n − 10, not javac's four cost variables) and dictionaries: 0 differ. To show it can fail, it also counts two wrong rules (262 and 762 switches differ), and its own models of five planted bugs give exactly the lab's counts (262, 361, 198, 400, 415).
- **What I changed after a run, disclosed:**
  - The first random run did not compile: I wrote `return -1;` after every switch, and javac rejects it as **unreachable** when the switch has a `default` that returns. Now it is added only for switches without `default`. My rebuild was not changed.
  - My `javap` reader first removed every `// ` from the lines it shows, which hid the pair count of a `lookupswitch` (`{ // 3` printed as `{ 3`). Only the display changed; the parsed results were the same.
  - The first compile error message was swallowed; I made the lab print the first lines of javac's errors.

**What you'll be able to do after this:**
- Predict, for any set of `case` labels, which instruction javac writes and what its table looks like, and read `javap -c` output for a switch.
- Explain the String and enum translations, including the hash-collision, `null` and separate-compilation corners.
- Choose between `switch`, if-else, `Map` lookups and enums with real numbers instead of folklore.

---

## 1. Simple explanation
> **In one line:** javac turns a `switch` into either a direct-index table (fast, but one slot for every value in the range) or a sorted list it searches (small, a little slower), and it picks by comparing their size plus three times their search steps.
>
> **Picture:** a hotel with rooms 101–110 has a row of 10 pigeonholes for keys: you go straight to hole "room − 101" (that's `tableswitch`). A hotel with rooms 7, 512 and 90,000 would need 89,994 empty pigeonholes, so instead it keeps a short sorted list and looks the room up (that's `lookupswitch`).

### 1.1 The two JVM instructions
**`tableswitch`** (bytes in the class file): the opcode, 0–3 padding bytes so the numbers start at a multiple of 4, then `default`, `low`, `high`, and **high − low + 1** jump offsets.

```text
run it:  if (x < low || x > high) jump default      // 2 comparisons
         else jump offsets[x - low]                 // 1 array read: same speed for 3 cases or 300
```

**`lookupswitch`:** the opcode, padding, `default`, `npairs`, then `npairs` pairs of (key, offset), **sorted by key** (the JVM specification requires the order; from memory, the verifier rejects unsorted keys).

```text
run it:  find x among the sorted keys (binary search: about log2(n) comparisons; from memory, HotSpot's
         interpreter uses a linear scan for very few pairs) -> its offset, else default
```

- **Offset:** how many bytes forward (or back) from the switch instruction to jump. `javap` shows the target position: in `1: 36`, the `1` is the case value and `36` is where its code starts.
- **Missing values inside a table** point at the `default` code: in the lab's `span5` below (cases 1, 3, 5), the slots for 2 and 4 both say `42`, the default.
- **Complexity:** `tableswitch` O(1) time and O(high − low) space; `lookupswitch` O(log n) time and O(n) space.

### 1.2 javac's choice (from `Gen.handleSwitch`, JDK 21)

```java
long table_space_cost = 4 + ((long) hi - lo + 1); // words
long table_time_cost = 3; // comparisons
long lookup_space_cost = 3 + 2 * (long) nlabels;
long lookup_time_cost = nlabels;
int opcode =
    nlabels > 0 &&
    table_space_cost + 3 * table_time_cost <=
    lookup_space_cost + 3 * lookup_time_cost
    ?
    tableswitch : lookupswitch;
```

- **Read it as a price:** each instruction costs "words of space + 3 × comparisons". A table costs `4 + span` words (default, low, high and the opcode word, plus one per slot) and 3 comparisons. A list costs `3 + 2n` words (two per pair) and javac **charges it n comparisons** (a deliberately pessimistic guess, not log n).
- **The short form:** `span + 4 + 9 ≤ 3 + 2n + 3n` → **span ≤ 5n − 10**. So:

  | labels n | table only if span ≤ | example |
  |---|---|---|
  | 1 | −5 (never) | `case 5` alone → lookupswitch |
  | 2 | 0 (never) | `case 1, case 2` → lookupswitch |
  | 3 | 5 | {1, 3, 5} table; {1, 3, 6} lookup |
  | 4 | 10 | {1, 2, 3, 4} table |
  | 8 | 30 | 8 labels spread over at most 30 values |

- **Why `long`:** with `case Integer.MIN_VALUE` and `case Integer.MAX_VALUE`, `hi - lo + 1` in `int` would wrap around to 0 and make a 4-billion-slot "table" look cheap. The lab's planted bug `COST_INT` does exactly that and is caught in 400 of 3,000 switches.
- **`nlabels > 0`:** a switch with only `default` has `lo = MAX_VALUE` and `hi = MIN_VALUE`; without this test the span would be negative and "win". javac writes `lookupswitch { // 0 }` instead.
- **Each label counts:** `case 1, 2 ->` is split into two labels before this code runs (`Assert.check(l.head.labels.size() == 1)`), so n counts labels, not cases.
- **The choice never changes an answer**, only size and speed: the planted bug `GROUP_COUNTS_ONE` changed javac's choice in 361 switches and the answers in 0.
- **No switch at all:** `switch (x) { }` with no cases compiles to "evaluate x and drop it" (the lab shows no switch instruction).
- **Types:** `char`, `byte`, `short` and `int` (and their boxes, unboxed first) use these instructions directly. `long`, `float`, `double` and `boolean` can't be switched on in Java 21 (a compile error, from memory).

### 1.3 Filling the jump table
- After writing the code for each case, javac stores its position in the table slot `labels[i] - lo` (tableswitch) or in a list it then **sorts** together with the labels (`qsort2`, its own quicksort on two parallel arrays).
- Every slot still empty at the end gets the default's position. If there is no `default`, the "default" is simply the first instruction after the switch.
- **Fall-through** is free: the code of the cases is laid out in source order, and `break` is just a jump to the end. A case without `break` runs straight into the next case's code (practice P12).

### 1.4 String switches: two switches in a row (from `Lower.visitStringSwitch`)
javac rewrites

```java
switch (s) { case "Aa": return 1; case "BB": return 2; case "C#": return 3; case "x": return 4; default: return 0; }
```

into roughly this (the real names are `s$` and `tmp$` with the source position):

```java
String s$ = s; int tmp$ = -1;
switch (s$.hashCode()) {                 // "Aa", "BB", "C#" all hash to 2112; "x" is 120
    case 2112: if (s$.equals("C#")) tmp$ = 2;        // the LAST label of the bucket is tested first
               else if (s$.equals("BB")) tmp$ = 1;
               else if (s$.equals("Aa")) tmp$ = 0;
               break;
    case 120:  if (s$.equals("x")) tmp$ = 3; break;
}
switch (tmp$) { case 0: return 1; case 1: return 2; case 2: return 3; case 3: return 4; default: return 0; }
```

- **Why two switches:** a hash can't decide alone (collisions), and the second switch keeps the original code shape, including fall-through, unchanged. The source comment says a single switch "would be possible" with extra care.
- **Buckets:** a `LinkedHashMap` from hash to the labels with that hash, in first-seen order. The `if`/`else` chain is built by wrapping: `elsepart = If(equals(label), assign, elsepart)` for each label in order, so the **last** label ends up outermost and is tested first. Only one can match, so the order never changes the answer, only which `equals` runs first (the lab reads the order from javap: `C#`, `BB`, `Aa`).
- **Positions count every case, the default too:** `casePosition++` runs for the default as well. With `default` first and cases "a", "b", the second switch has labels 1 and 2, not 0 and 1 (the lab's `strDefaultFirst`).
- **`null`:** `s$.hashCode()` throws `NullPointerException` (unless the switch has `case null`, Java 21, which adds a null test first).
- **The first switch is almost always a `lookupswitch`:** hash codes are spread over the whole `int` range. In the lab's 1,000 random String switches the hash switch was a table **0** times; the position switch was a table 841 times.
- **It trusts `String.hashCode` never changing:** the formula `s[0]·31^(n−1) + … + s[n−1]` is part of the `String` specification, so a class compiled in 2012 still works.

### 1.5 Enum switches: ordinal or `$SwitchMap`
- **Enum in the same top-level class** (`enumNamesFor` finds its definition in the code being compiled): javac switches on `ordinal()` directly, with the ordinals as labels (the lab's `innerEnum`: labels 0 and 2, and no extra class).
- **Enum from another file:** the ordinal might change if someone recompiles only the enum, so javac builds a lookup table at run time. It adds a synthetic class (`Use$1`) with `static final int[] $SwitchMap$Color = new int[Color.values().length]`, filled in its static initializer:

  ```java
  try { $SwitchMap$Color[Color.BLUE.ordinal()] = 1; } catch (NoSuchFieldError e) { }
  try { $SwitchMap$Color[Color.RED.ordinal()] = 2; } catch (NoSuchFieldError e) { }
  ```

  and the switch becomes `switch ($SwitchMap$Color[c.ordinal()]) { case 1: … case 2: … }`. Numbers start at **1** in the order the constants first appear in case labels; 0 (an empty slot) means default.
- **Why it matters:** the lab recompiled only `Color`, reordered and with `PURPLE` added, and the old `Use.class` still answered correctly (`BLUE` → "b", `RED` → "r"). With `RED` deleted it still loaded and ran: the `catch (NoSuchFieldError)` skipped that line. A switch with ordinals baked in would have answered wrongly (practice P10 counts how often).

### 1.6 Pattern switches (Java 21), briefly
`switch (o) { case Integer i -> …; case String t -> …; default -> … }` compiles to an `invokedynamic` call to `typeSwitch` (in `java.lang.runtime.SwitchBootstraps`, from memory), which returns the index of the first matching case; then an ordinary `lookupswitch`/`tableswitch` on that index (the lab's `pattern`).

### 1.7 What happens after javac (from memory)
The interpreter runs the instruction as described. The JIT compilers (C1, C2) re-decide on their own: a dense switch may become a machine-code jump table, a sparse one a balanced tree of comparisons, and C2 can use the profile to test the most common value first. That is why section 4's numbers are much closer together than "O(1) vs O(log n)" suggests.

## 2. Key definitions
| Word | Meaning |
|---|---|
| bytecode | the instructions in a `.class` file that the JVM runs |
| `tableswitch` | a switch instruction with one jump slot per value from low to high |
| `lookupswitch` | a switch instruction with sorted (key, jump) pairs |
| label | one constant after `case` (`case 1, 2` has two) |
| span | high − low + 1: how many slots a table would need |
| offset | the jump distance stored for a label |
| `javap -c` | the JDK tool that prints a class's bytecode in readable form |
| `Lower` | the javac phase that rewrites String, enum and other switches into plain int switches |
| `Gen` | the javac phase that writes the actual bytecode |
| hash collision | two different strings with the same `hashCode()` |
| ordinal | an enum constant's position in its declaration, from 0 |
| `$SwitchMap$X` | the synthetic array javac uses to map enum ordinals to case numbers at run time |
| synthetic | made by the compiler, not written in the source |
| separate compilation | recompiling one class without recompiling the classes that use it |
| `invokedynamic` | a call whose target is chosen at run time by a bootstrap method |

## 3. The program: javac's switch rules rebuilt, next to the real javac

```java
import java.io.*; import java.lang.reflect.*; import java.net.*; import java.nio.file.*; import java.util.*; import java.util.regex.*;

// SwLab: how javac turns a switch into tableswitch / lookupswitch (int, String, enum), rebuilt and checked against real javac output
public class SwLab {
    // ---------- my rebuild of Gen.handleSwitch (choice + jump tables) ----------
    static final int B_NONE = 0;
    static final String[] BUGS = {"", "COST_INT", "LT_NOT_LE", "NO_N_CHECK", "TABLE_INDEX_PLUS_ONE", "NO_HIGH_CHECK",
        "LOOKUP_UNSORTED", "GROUP_COUNTS_ONE", "STR_HASH_ONLY", "STR_EQ_ORDER_NOT_REVERSED", "STR_POS_SKIPS_DEFAULT"};
    static int bug = B_NONE;
    static boolean is(String b) { return BUGS[bug].equals(b); }

    static final class Plan { boolean table; int lo, hi; int[] jump, keys, tg; }

    // labels in source order, tg[i] = what case labels[i] jumps to; cases = number of case groups (for the GROUP bug)
    static Plan plan(int[] labels, int[] tg, int cases) {
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE, nlabels = 0;
        for (int v : labels) { if (v < lo) lo = v; if (hi < v) hi = v; nlabels++; }
        if (is("GROUP_COUNTS_ONE")) nlabels = cases;
        boolean table;
        if (is("COST_INT")) {
            int tsc = 4 + (hi - lo + 1), lsc = 3 + 2 * nlabels;
            table = nlabels > 0 && tsc + 9 <= lsc + 3 * nlabels;
        } else {
            long table_space_cost = 4 + ((long) hi - lo + 1), table_time_cost = 3;
            long lookup_space_cost = 3 + 2 * (long) nlabels, lookup_time_cost = nlabels;
            long a = table_space_cost + 3 * table_time_cost, b = lookup_space_cost + 3 * lookup_time_cost;
            table = (is("NO_N_CHECK") || nlabels > 0) && (is("LT_NOT_LE") ? a < b : a <= b);
        }
        Plan p = new Plan(); p.table = table; p.lo = lo; p.hi = hi;
        if (table) {
            long span = (long) hi - lo + 1;
            if (span <= 0 || span > 10_000_000) return null;              // a table javac could never emit: counted as a failure
            p.jump = new int[(int) span]; Arrays.fill(p.jump, -1);         // unfilled slots -> default
            for (int i = 0; i < labels.length; i++) p.jump[labels[i] - lo] = tg[i];
        } else {
            Integer[] ix = new Integer[labels.length]; for (int i = 0; i < ix.length; i++) ix[i] = i;
            if (!is("LOOKUP_UNSORTED")) Arrays.sort(ix, (x, y) -> Integer.compare(labels[x], labels[y]));
            p.keys = new int[ix.length]; p.tg = new int[ix.length];
            for (int i = 0; i < ix.length; i++) { p.keys[i] = labels[ix[i]]; p.tg[i] = tg[ix[i]]; }
        }
        return p;
    }
    static int exec(Plan p, int x) {                                         // what the JVM does with the finished instruction
        if (p.table) {
            if (x < p.lo || (!is("NO_HIGH_CHECK") && x > p.hi)) return -1;
            return p.jump[x - p.lo + (is("TABLE_INDEX_PLUS_ONE") ? 1 : 0)];
        }
        int l = 0, r = p.keys.length - 1;                                  // keys are sorted, so binary search
        while (l <= r) { int m = (l + r) >>> 1; if (p.keys[m] < x) l = m + 1; else if (p.keys[m] > x) r = m - 1; else return p.tg[m]; }
        return -1;
    }
    static String sig(Plan p) {
        if (p == null) return "impossible";
        StringBuilder b = new StringBuilder(p.table ? "T" : "L");
        if (p.table) for (long v = p.lo; v <= p.hi; v++) b.append(' ').append(v);
        else for (int k : p.keys) b.append(' ').append(k);
        return b.toString();
    }

    // ---------- my rebuild of Lower.visitStringSwitch ----------
    static final class SPlan { Plan first, second; List<List<String>> groups = new ArrayList<>(); Map<String, Integer> pos = new LinkedHashMap<>(); List<String> ldc = new ArrayList<>(); }
    static SPlan splan(String[] labels, int defaultPos) {                   // labels in case order; defaultPos = index of default in the case list or -1
        SPlan s = new SPlan(); Map<Integer, List<String>> h2s = new LinkedHashMap<>(); int casePosition = 0;
        for (int i = 0, li = 0; i < labels.length + (defaultPos >= 0 ? 1 : 0); i++) {
            if (i == defaultPos) { if (!is("STR_POS_SKIPS_DEFAULT")) casePosition++; continue; }
            String l = labels[li++]; s.pos.put(l, casePosition++);
            h2s.computeIfAbsent(l.hashCode(), k -> new ArrayList<>()).add(l);
        }
        int[] hk = new int[h2s.size()], ht = new int[h2s.size()]; int g = 0;
        for (var e : h2s.entrySet()) {
            List<String> order = new ArrayList<>(e.getValue());
            if (!is("STR_EQ_ORDER_NOT_REVERSED")) Collections.reverse(order);   // the if-else chain is built inside-out: last label tested first
            s.groups.add(order); s.ldc.addAll(order); hk[g] = e.getKey(); ht[g] = g; g++;
        }
        s.first = plan(hk, ht, hk.length);
        int[] pk = new int[s.pos.size()], pt = new int[pk.length]; int i = 0;
        for (int v : s.pos.values()) { pk[i] = v; pt[i] = v; i++; }
        s.second = pk.length == 0 ? null : plan(pk, pt, pk.length);
        return s;
    }
    static int sexec(SPlan s, String x) {                                   // returns the case position, or -1 for default
        int g = exec(s.first, x.hashCode()), tmp = -1;
        if (g >= 0) for (String l : s.groups.get(g)) if (is("STR_HASH_ONLY") || x.equals(l)) { tmp = s.pos.get(l); break; }
        return tmp < 0 ? -1 : exec(s.second, tmp);
    }

    // ---------- compiling and reading real javac output ----------
    static Path dir;
    static void compile(Map<String, String> files) throws Exception {
        List<String> args = new ArrayList<>(List.of("-Xlint:none", "-d", dir.toString()));
        for (var e : files.entrySet()) { Path f = dir.resolve(e.getKey() + ".java"); Files.writeString(f, e.getValue()); args.add(f.toString()); }
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int rc = javax.tools.ToolProvider.getSystemJavaCompiler().run(null, null, err, args.toArray(new String[0]));
        if (rc != 0) throw new IllegalStateException("javac failed " + files.keySet() + "\n" + err.toString().lines().limit(6).reduce("", (x, y) -> x + y + "\n"));
    }
    static String javap(String... cls) {
        StringWriter w = new StringWriter(); List<String> a = new ArrayList<>(List.of("-c", "-p", "-cp", dir.toString())); a.addAll(List.of(cls));
        java.util.spi.ToolProvider.findFirst("javap").get().run(new PrintWriter(w), new PrintWriter(w), a.toArray(new String[0]));
        return w.toString();
    }
    // per method: list of switch signatures ("T lo..hi" / "L keys") and the ldc String order
    static final Pattern MH = Pattern.compile("^  (?:static |public |private )*\\S+ (\\w+)\\(.*\\);$"), SW = Pattern.compile("(table|lookup)switch\\s+\\{"),
        KEY = Pattern.compile("^\\s+(-?\\d+): \\d+$"), LDC = Pattern.compile("ldc(?:_w)?\\s+#\\d+\\s+// String ?(.*)$");
    static Map<String, List<String>> sw = new HashMap<>(), ldcs = new HashMap<>();
    static void parse(String text) {
        String m = null; StringBuilder cur = null;
        for (String line : text.split("\n")) {
            Matcher h = MH.matcher(line);
            if (h.matches()) { m = h.group(1); sw.put(m, new ArrayList<>()); ldcs.put(m, new ArrayList<>()); continue; }
            if (m == null) continue;
            Matcher s = SW.matcher(line), l = LDC.matcher(line), k = KEY.matcher(line);
            if (s.find()) cur = new StringBuilder(s.group(1).equals("table") ? "T" : "L");
            else if (cur != null && k.matches()) cur.append(' ').append(k.group(1));
            else if (cur != null && line.trim().startsWith("default:")) { sw.get(m).add(cur.toString()); cur = null; }
            else if (l.find()) ldcs.get(m).add(l.group(1));
        }
    }

    // ---------- random rounds ----------
    static final Random R = new Random(124);
    static final class IR { int[] labels, tg; int cases, defaultPos; String javac; int[] in, real; }
    static final class SR { String[] labels; int defaultPos; String javac1, javac2; List<String> ldc; String[] in; int[] real; }
    static final String[] FAM2 = {"Aa", "BB", "C#"};
    static String fam(int blocks) { StringBuilder b = new StringBuilder(); for (int i = 0; i < blocks; i++) b.append(FAM2[R.nextInt(3)]); return b.toString(); }
    static String rstr() {
        if (R.nextInt(3) == 0) return fam(1 + R.nextInt(3));
        int len = R.nextInt(4); StringBuilder b = new StringBuilder(); for (int i = 0; i < len; i++) b.append((char) ('a' + R.nextInt(26))); return b.toString();
    }
    static String lit(int v) { return v == Integer.MIN_VALUE ? "-2147483648" : Integer.toString(v); }

    static IR genInt() {
        IR r = new IR(); int kind = R.nextInt(10); TreeSet<Integer> s = new TreeSet<>();
        int n = 1 + R.nextInt(kind < 3 ? 12 : 40);
        if (kind < 3 && n >= 3) {                                          // right at the rule's edge: span 5n-11, 5n-10 or 5n-9
            int span = 5 * n - 10 + R.nextInt(3) - 1, lo = R.nextInt(2001) - 1000; s.add(lo); s.add(lo + span - 1);
            while (s.size() < n) s.add(lo + R.nextInt(span));
        } else if (kind < 5) { int span = n + R.nextInt(n + 1), lo = R.nextInt(201) - 100; s.add(lo); while (s.size() < n) s.add(lo + R.nextInt(span)); }
        else if (kind < 7) while (s.size() < n) s.add(R.nextInt(2001) - 1000);
        else if (kind == 7) { s.add(R.nextBoolean() ? Integer.MIN_VALUE : Integer.MAX_VALUE); if (R.nextBoolean()) s.add(Integer.MIN_VALUE); while (s.size() < n) s.add(R.nextInt()); }
        else if (kind == 8) { n = Math.min(n, 41); while (s.size() < n) s.add(R.nextInt(41) - 20); }
        else if (R.nextInt(3) > 0) n = 0; else while (s.size() < n) s.add(R.nextInt());
        List<Integer> ls = new ArrayList<>(s); Collections.shuffle(ls, R);
        r.labels = new int[ls.size()]; r.tg = new int[ls.size()];
        int groups = 0; List<List<Integer>> gs = new ArrayList<>();
        for (int i = 0; i < ls.size(); ) { int g = 1 + (R.nextInt(4) == 0 ? R.nextInt(3) : 0); gs.add(ls.subList(i, Math.min(ls.size(), i + g))); i += g; }
        r.cases = gs.size(); r.defaultPos = R.nextInt(5) == 0 ? -1 : R.nextInt(gs.size() + 1);
        int li = 0;
        for (int c = 0, pos = 0; c < gs.size(); c++) { if (pos == r.defaultPos) pos++; for (int v : gs.get(c)) { r.labels[li] = v; r.tg[li] = pos; li++; } pos++; }
        if (n == 0) r.defaultPos = 0;
        List<Integer> in = new ArrayList<>();
        for (int v : r.labels) { in.add(v); in.add(v - 1); in.add(v + 1); }
        in.addAll(List.of(Integer.MIN_VALUE, Integer.MAX_VALUE, 0, -1));
        for (int i = 0; i < 5; i++) in.add(R.nextInt(2001) - 1000);
        r.in = in.stream().mapToInt(Integer::intValue).toArray(); return r;
    }
    static String intSource(String name, IR r, List<List<Integer>> unused) {
        StringBuilder b = new StringBuilder("    static int " + name + "(int x) { switch (x) {");
        int li = 0, pos = 0, total = r.cases + (r.defaultPos >= 0 ? 1 : 0);
        for (int c = 0; c < total; c++, pos++) {
            if (pos == r.defaultPos) { b.append(" default: return -1;"); continue; }
            b.append(" case "); boolean first = true;
            while (li < r.labels.length && r.tg[li] == pos) { b.append(first ? "" : ", ").append(lit(r.labels[li++])); first = false; }
            b.append(": return ").append(pos).append(';');
        }
        return b.append(r.defaultPos >= 0 ? " } }\n" : " } return -1; }\n").toString();
    }
    static SR genStr() {
        SR r = new SR(); int k = 1 + R.nextInt(12); LinkedHashSet<String> s = new LinkedHashSet<>();
        while (s.size() < k) s.add(rstr());
        r.labels = s.toArray(new String[0]); r.defaultPos = R.nextInt(5) == 0 ? -1 : R.nextInt(k + 1);
        LinkedHashSet<String> in = new LinkedHashSet<>(s); in.add(""); for (String a : FAM2) in.add(a);
        for (int i = 0; i < 6; i++) in.add(rstr());
        r.in = in.toArray(new String[0]); return r;
    }
    static String strSource(String name, SR r) {
        StringBuilder b = new StringBuilder("    static int " + name + "(String x) { switch (x) {");
        for (int i = 0, li = 0; i < r.labels.length + (r.defaultPos >= 0 ? 1 : 0); i++) {
            if (i == r.defaultPos) b.append(" default: return -1;");
            else b.append(" case \"").append(r.labels[li++]).append("\": return ").append(i).append(';');
        }
        return b.append(r.defaultPos >= 0 ? " } }\n" : " } return -1; }\n").toString();
    }

    static List<IR> irs = new ArrayList<>(); static List<SR> srs = new ArrayList<>();
    // one full check of my rebuild (with the current bug) against javac's real code: number of failed rounds
    static int[] checkAll(PrintWriter dump) {
        int sigBad = 0, execBad = 0, truthBad = 0, sBad = 0, ldcBad = 0, sExecBad = 0, calls = 0;
        for (IR r : irs) {
            Plan p; boolean sb = false, eb = false;
            try { p = plan(r.labels, r.tg, r.cases); } catch (RuntimeException e) { p = null; }
            if (!sig(p).equals(r.javac)) sb = true;
            Map<Integer, Integer> truth = new HashMap<>(); for (int i = 0; i < r.labels.length; i++) truth.put(r.labels[i], r.tg[i]);
            for (int i = 0; i < r.in.length; i++) {
                int mine; try { mine = p == null ? -9 : exec(p, r.in[i]); } catch (RuntimeException e) { mine = -9; }
                if (mine != r.real[i]) eb = true;
                if (bug == B_NONE && truth.getOrDefault(r.in[i], -1) != r.real[i]) truthBad++;
                calls++;
            }
            sigBad += sb ? 1 : 0; execBad += eb ? 1 : 0;
            if (dump != null) {
                StringBuilder b = new StringBuilder("I\t");
                for (int i = 0; i < r.labels.length; i++) b.append(i == 0 ? "" : ",").append(r.labels[i]).append(':').append(r.tg[i]);
                b.append('\t').append(r.javac).append('\t');
                for (int i = 0; i < r.in.length; i++) b.append(i == 0 ? "" : ",").append(r.in[i]).append(':').append(r.real[i]);
                dump.println(b);
            }
        }
        for (SR r : srs) {
            SPlan s; boolean sb = false, lb = false, eb = false;
            try { s = splan(r.labels, r.defaultPos); } catch (RuntimeException e) { s = null; }
            if (s == null || !sig(s.first).equals(r.javac1) || !(s.second == null ? "none" : sig(s.second)).equals(r.javac2)) sb = true;
            if (s == null || !s.ldc.equals(r.ldc)) lb = true;
            for (int i = 0; i < r.in.length; i++) {
                int mine; try { mine = s == null ? -9 : sexec(s, r.in[i]); } catch (RuntimeException e) { mine = -9; }
                if (mine != r.real[i]) eb = true; calls++;
                if (bug == B_NONE) { int t = -1, ci = 0; for (int c = 0, li = 0; c < r.labels.length + (r.defaultPos >= 0 ? 1 : 0); c++) { if (c == r.defaultPos) continue; if (r.labels[li++].equals(r.in[i])) t = c; } if (t != r.real[i]) truthBad++; }
            }
            sBad += sb ? 1 : 0; ldcBad += lb ? 1 : 0; sExecBad += eb ? 1 : 0;
            if (dump != null) {
                StringBuilder b = new StringBuilder("S\t" + r.defaultPos + "\t");
                for (int i = 0; i < r.labels.length; i++) b.append(i == 0 ? "" : ",").append(r.labels[i].isEmpty() ? "~" : r.labels[i]);
                b.append('\t').append(r.javac1).append('\t').append(r.javac2).append('\t');
                for (int i = 0; i < r.ldc.size(); i++) b.append(i == 0 ? "" : ",").append(r.ldc.get(i).isEmpty() ? "~" : r.ldc.get(i));
                b.append('\t');
                for (int i = 0; i < r.in.length; i++) b.append(i == 0 ? "" : ",").append(r.in[i].isEmpty() ? "~" : r.in[i]).append(':').append(r.real[i]);
                dump.println(b);
            }
        }
        return new int[]{sigBad, execBad, truthBad, sBad, ldcBad, sExecBad, calls};
    }

    static String grepJavap(String text, String method) {               // the switch-related lines of one method, shortened
        StringBuilder b = new StringBuilder(); boolean in = false;
        for (String line : text.split("\n")) {
            Matcher h = MH.matcher(line);
            if (h.matches()) { in = h.group(1).equals(method); continue; }
            if (!in) continue;
            String t = line.trim();
            if (t.contains("switch") || KEY.matcher(line).matches() || t.startsWith("default:") || t.contains("// String") || t.contains("hashCode") || t.contains("ordinal") || t.contains("SwitchMap") || t.contains("invokedynamic"))
                b.append("    ").append(t.replaceAll("\\s+", " ").replaceAll("#\\d+(:\\d+)?\\s*", "").replaceAll("// (?=(Method|Field|String|InvokeDynamic))", "")).append('\n');
        }
        return b.toString();
    }

    public static void main(String[] a) throws Exception {
        dir = Files.createTempDirectory("swlab");
        try { run(a); } finally { try (var w = Files.walk(dir)) { w.sorted(Comparator.reverseOrder()).forEach(f -> f.toFile().delete()); } }
    }
    static void run(String[] a) throws Exception {
        System.out.println("== 1. the rule: tableswitch if (hi - lo + 1) + 13 <= 5 * n + 3, i.e. span <= 5n - 10 ==");
        for (int n = 1; n <= 8; n++) System.out.printf("n=%d labels: tableswitch only if span <= %d%n", n, 5 * n - 10);
        // ---------- demo class: corners ----------
        String demo = """
            public class Demo {
              static void empty(int x) { switch (x) { } }
              static int onlyDefault(int x) { switch (x) { default: return 7; } }
              static int single(int x) { switch (x) { case 5: return 1; default: return 0; } }
              static int three(int x) { switch (x) { case 1, 2 -> { return 1; } case 6 -> { return 2; } default -> { return 0; } } }
              static int span5(int x) { switch (x) { case 1: return 1; case 3: return 2; case 5: return 3; default: return 0; } }
              static int span6(int x) { switch (x) { case 1: return 1; case 3: return 2; case 6: return 3; default: return 0; } }
              static int extremes(int x) { switch (x) { case -2147483648: return 1; case 0: return 2; case 2147483647: return 3; default: return 0; } }
              static int letters(char c) { return switch (c) { case 'a' -> 1; case 'b' -> 2; case 'c' -> 3; default -> 0; }; }
              static int str(String s) { switch (s) { case "Aa": return 1; case "BB": return 2; case "C#": return 3; case "x": return 4; default: return 0; } }
              static int strDefaultFirst(String s) { switch (s) { default: return 0; case "a": return 1; case "b": return 2; } }
              static String pattern(Object o) { return switch (o) { case Integer i -> "int"; case String t -> "str"; default -> "other"; }; }
              enum Inner { RED, GREEN, BLUE }
              static int innerEnum(Inner c) { switch (c) { case BLUE: return 1; case RED: return 2; default: return 0; } }
            }
            """;
        compile(Map.of("Demo", demo)); String dj = javap(dir.resolve("Demo.class").toString());
        System.out.println("\n== 2. what javac really wrote (javap -c, switch lines only) ==");
        for (String m : List.of("empty", "onlyDefault", "single", "three", "span5", "span6", "extremes", "letters", "str", "strDefaultFirst", "pattern", "innerEnum")) {
            String g = grepJavap(dj, m); System.out.println(m + ":" + (g.isEmpty() ? " (no switch instruction at all)\n" : "\n" + g));
        }
        System.out.println("Demo$1.class exists (a $SwitchMap holder for the inner enum)? " + Files.exists(dir.resolve("Demo$1.class")));
        Class<?> dc = new URLClassLoader(new URL[]{dir.toUri().toURL()}).loadClass("Demo");
        Method str = dc.getDeclaredMethod("str", String.class); str.setAccessible(true);
        for (String s : new String[]{"Aa", "BB", "C#", "x", "Ab", ""}) System.out.printf("str(\"%s\") = %s (hashCode %d)%n", s, str.invoke(null, s), s.hashCode());
        try { str.invoke(null, (Object) null); } catch (InvocationTargetException e) { System.out.println("str(null) throws " + e.getCause().getClass().getSimpleName()); }

        // ---------- enum in another file: $SwitchMap and separate compilation ----------
        System.out.println("\n== 3. enum from another file: the $SwitchMap and recompiling only the enum ==");
        compile(Map.of("Color", "public enum Color { RED, GREEN, BLUE }",
            "Use", "public class Use { public static String f(Color c) { switch (c) { case BLUE: return \"b\"; case RED: return \"r\"; default: return \"other\"; } } }"));
        System.out.print(grepJavap(javap(dir.resolve("Use.class").toString()), "f"));
        String holder = javap(dir.resolve("Use$1.class").toString());
        for (String line : holder.split("\n")) if (line.contains("SwitchMap") && line.contains("int[]")) System.out.println("    holder field: " + line.trim());
        for (String[] variant : new String[][]{{"RED, GREEN, BLUE", "as compiled"}, {"BLUE, PURPLE, GREEN, RED", "reordered + PURPLE added, Use NOT recompiled"}, {"GREEN, BLUE", "RED removed, Use NOT recompiled"}}) {
            compile(Map.of("Color", "public enum Color { " + variant[0] + " }"));
            URLClassLoader cl = new URLClassLoader(new URL[]{dir.toUri().toURL()}, null);
            Class<?> col = cl.loadClass("Color"); Method f = cl.loadClass("Use").getMethod("f", col);
            StringBuilder b = new StringBuilder();
            for (Object c : col.getEnumConstants()) b.append(c).append("(ordinal ").append(((Enum<?>) c).ordinal()).append(")->").append(f.invoke(null, c)).append(' ');
            System.out.println("  " + variant[1] + ": " + b.toString().trim());
        }

        // ---------- random rounds ----------
        int NI = 3000, NS = 1000;
        for (int i = 0; i < NI; i++) irs.add(genInt());
        for (int i = 0; i < NS; i++) srs.add(genStr());
        Map<String, String> files = new LinkedHashMap<>();
        for (int c = 0; c < NI / 500; c++) { StringBuilder b = new StringBuilder("public class I" + c + " {\n"); for (int i = c * 500; i < c * 500 + 500; i++) b.append(intSource("m" + i, irs.get(i), null)); files.put("I" + c, b.append("}\n").toString()); }
        for (int c = 0; c < NS / 500; c++) { StringBuilder b = new StringBuilder("public class S" + c + " {\n"); for (int i = c * 500; i < c * 500 + 500; i++) b.append(strSource("s" + i, srs.get(i))); files.put("S" + c, b.append("}\n").toString()); }
        compile(files);
        List<String> cls = new ArrayList<>(); for (String k : files.keySet()) cls.add(dir.resolve(k + ".class").toString());
        parse(javap(cls.toArray(new String[0])));
        URLClassLoader cl = new URLClassLoader(new URL[]{dir.toUri().toURL()});
        int tables = 0, edge = 0, dflOnly = 0, extreme = 0, grouped = 0;
        for (int i = 0; i < NI; i++) {
            IR r = irs.get(i); Method m = cl.loadClass("I" + (i / 500)).getDeclaredMethod("m" + i, int.class); m.setAccessible(true);
            r.real = new int[r.in.length]; for (int j = 0; j < r.in.length; j++) r.real[j] = (int) m.invoke(null, r.in[j]);
            List<String> s = sw.get("m" + i); r.javac = s.size() == 1 ? s.get(0) : "count " + s.size();
            if (r.javac.startsWith("T")) tables++;
            if (r.labels.length >= 3) { long span = (long) Arrays.stream(r.labels).max().getAsInt() - Arrays.stream(r.labels).min().getAsInt() + 1; if (Math.abs(span - (5L * r.labels.length - 10)) <= 1) edge++; }
            if (r.labels.length == 0) dflOnly++;
            if (Arrays.stream(r.labels).anyMatch(v -> v == Integer.MIN_VALUE || v == Integer.MAX_VALUE)) extreme++;
            if (r.cases < r.labels.length) grouped++;
        }
        int collide = 0, s1t = 0, s2t = 0;
        for (int i = 0; i < NS; i++) {
            SR r = srs.get(i); Method m = cl.loadClass("S" + (i / 500)).getDeclaredMethod("s" + i, String.class); m.setAccessible(true);
            r.real = new int[r.in.length]; for (int j = 0; j < r.in.length; j++) r.real[j] = (int) m.invoke(null, r.in[j]);
            List<String> s = sw.get("s" + i); r.javac1 = s.get(0); r.javac2 = s.size() > 1 ? s.get(1) : "none"; r.ldc = ldcs.get("s" + i);
            if (Arrays.stream(r.labels).map(String::hashCode).distinct().count() < r.labels.length) collide++;
            if (r.javac1.startsWith("T")) s1t++; if (r.javac2.startsWith("T")) s2t++;
        }
        System.out.printf("%n== 4. %,d random int switches + %,d String switches compiled by javac, read back with javap, run ==%n", NI, NS);
        System.out.printf("int: %,d tableswitch / %,d lookupswitch; %,d right at the edge (span within 1 of 5n-10), %,d default-only, %,d with MIN/MAX labels, %,d with case a, b groups%n",
            tables, NI - tables, edge, dflOnly, extreme, grouped);
        System.out.printf("String: %,d with hash collisions among labels; first switch (on hashCode) tableswitch %,d times, second (on position) tableswitch %,d times%n", collide, s1t, s2t);
        PrintWriter dump = a.length > 0 ? new PrintWriter(a[0]) : null;
        int[] c = checkAll(dump); if (dump != null) dump.close();
        System.out.printf("calls compared: %,d%n", c[6]);
        System.out.printf("int: my choice + table vs javac's instruction: %d of %,d differ; my jump vs the compiled method: %d differ; HashMap truth vs compiled (int + String): %d differ%n", c[0], NI, c[1], c[2]);
        System.out.printf("String: both switches vs javac %d of %,d differ; equals order (ldc order) %d differ; results %d differ%n", c[3], NS, c[4], c[5]);
        System.out.println("\n== 5. planted bugs (each rebuild re-checked against everything above): rounds that catch it ==");
        for (bug = 1; bug < BUGS.length; bug++) {
            int[] k = checkAll(null);
            System.out.printf("%-26s int choice %,d, int results %,d, String switches %,d, equals order %,d, String results %,d%n", BUGS[bug], k[0], k[1], k[3], k[4], k[5]);
        }
        bug = 0;
    }
}
```

Real output (JDK 21):

```text
== 1. the rule: tableswitch if (hi - lo + 1) + 13 <= 5 * n + 3, i.e. span <= 5n - 10 ==
n=1 labels: tableswitch only if span <= -5
n=2 labels: tableswitch only if span <= 0
n=3 labels: tableswitch only if span <= 5
n=4 labels: tableswitch only if span <= 10
n=5 labels: tableswitch only if span <= 15
n=6 labels: tableswitch only if span <= 20
n=7 labels: tableswitch only if span <= 25
n=8 labels: tableswitch only if span <= 30

== 2. what javac really wrote (javap -c, switch lines only) ==
empty: (no switch instruction at all)

onlyDefault:
    1: lookupswitch { // 0
    default: 12

single:
    1: lookupswitch { // 1
    5: 20
    default: 22

three:
    1: lookupswitch { // 3
    1: 36
    2: 36
    6: 38
    default: 40

span5:
    1: tableswitch { // 1 to 5
    1: 36
    2: 42
    3: 38
    4: 42
    5: 40
    default: 42

span6:
    1: lookupswitch { // 3
    1: 36
    3: 38
    6: 40
    default: 42

extremes:
    1: lookupswitch { // 3
    -2147483648: 36
    0: 38
    2147483647: 40
    default: 42

letters:
    1: tableswitch { // 97 to 99
    97: 28
    98: 32
    99: 36
    default: 40

str:
    5: invokevirtual Method java/lang/String.hashCode:()I
    8: lookupswitch { // 2
    120: 78
    2112: 36
    default: 89
    37: ldc String C#
    51: ldc String BB
    65: ldc String Aa
    79: ldc String x
    90: tableswitch { // 0 to 3
    0: 120
    1: 122
    2: 124
    3: 126
    default: 128

strDefaultFirst:
    5: invokevirtual Method java/lang/String.hashCode:()I
    8: lookupswitch { // 2
    97: 36
    98: 50
    default: 61
    37: ldc String a
    51: ldc String b
    62: lookupswitch { // 2
    1: 90
    2: 92
    default: 88

pattern:
    11: invokedynamic , 0 InvokeDynamic :typeSwitch:(Ljava/lang/Object;I)I
    16: lookupswitch { // 2
    0: 44
    1: 54
    default: 65
    49: ldc String int
    60: ldc String str
    65: ldc String other

innerEnum:
    1: invokevirtual Method Demo$Inner.ordinal:()I
    4: lookupswitch { // 2
    0: 34
    2: 32
    default: 36

Demo$1.class exists (a $SwitchMap holder for the inner enum)? false
str("Aa") = 1 (hashCode 2112)
str("BB") = 2 (hashCode 2112)
str("C#") = 3 (hashCode 2112)
str("x") = 4 (hashCode 120)
str("Ab") = 0 (hashCode 2113)
str("") = 0 (hashCode 0)
str(null) throws NullPointerException

== 3. enum from another file: the $SwitchMap and recompiling only the enum ==
    0: getstatic Field Use$1.$SwitchMap$Color:[I
    4: invokevirtual Method Color.ordinal:()I
    8: lookupswitch { // 2
    1: 36
    2: 39
    default: 42
    36: ldc String b
    39: ldc String r
    42: ldc String other
    holder field: static final int[] $SwitchMap$Color;
  as compiled: RED(ordinal 0)->r GREEN(ordinal 1)->other BLUE(ordinal 2)->b
  reordered + PURPLE added, Use NOT recompiled: BLUE(ordinal 0)->b PURPLE(ordinal 1)->other GREEN(ordinal 2)->other RED(ordinal 3)->r
  RED removed, Use NOT recompiled: GREEN(ordinal 0)->other BLUE(ordinal 1)->b

== 4. 3,000 random int switches + 1,000 String switches compiled by javac, read back with javap, run ==
int: 1,263 tableswitch / 1,737 lookupswitch; 780 right at the edge (span within 1 of 5n-10), 198 default-only, 307 with MIN/MAX labels, 2,153 with case a, b groups
String: 415 with hash collisions among labels; first switch (on hashCode) tableswitch 0 times, second (on position) tableswitch 841 times
calls compared: 177,025
int: my choice + table vs javac's instruction: 0 of 3,000 differ; my jump vs the compiled method: 0 differ; HashMap truth vs compiled (int + String): 0 differ
String: both switches vs javac 0 of 1,000 differ; equals order (ldc order) 0 differ; results 0 differ

== 5. planted bugs (each rebuild re-checked against everything above): rounds that catch it ==
COST_INT                   int choice 400, int results 400, String switches 0, equals order 0, String results 0
LT_NOT_LE                  int choice 262, int results 0, String switches 0, equals order 0, String results 0
NO_N_CHECK                 int choice 198, int results 198, String switches 0, equals order 0, String results 0
TABLE_INDEX_PLUS_ONE       int choice 0, int results 1,263, String switches 0, equals order 0, String results 841
NO_HIGH_CHECK              int choice 0, int results 1,263, String switches 0, equals order 0, String results 0
LOOKUP_UNSORTED            int choice 1,362, int results 1,362, String switches 858, equals order 0, String results 858
GROUP_COUNTS_ONE           int choice 361, int results 0, String switches 0, equals order 0, String results 0
STR_HASH_ONLY              int choice 0, int results 0, String switches 0, equals order 0, String results 751
STR_EQ_ORDER_NOT_REVERSED  int choice 0, int results 0, String switches 0, equals order 415, String results 0
STR_POS_SKIPS_DEFAULT      int choice 0, int results 0, String switches 654, equals order 0, String results 654
```

**Reading the output:**
- **Section 2** is javac's real output for the corners: `onlyDefault` is a `lookupswitch` with 0 pairs, `single` and the MIN/MAX `extremes` are lists, `span5` (1, 3, 5) is a table but `span6` (1, 3, 6) is not, the String switch hashes first and tests `C#`, `BB`, `Aa` in that order, `strDefaultFirst` uses positions 1 and 2, `innerEnum` switches on the ordinal (0 for `RED`, 2 for `BLUE`), and no `Demo$1` class was made.
- **Section 3** is the separate-compilation story: the `$SwitchMap` keeps answers right when the enum changes under an old class.
- **Section 4:** the random switches lean on the edges: 780 of the 3,000 have a span within 1 of 5n − 10, 198 have only a default, 307 use `MIN_VALUE` or `MAX_VALUE`, 2,153 have `case a, b` groups, and 415 of the String switches have colliding labels. Every instruction, table, `equals` order and answer matched.
- **Section 5:** every planted bug is caught somewhere. Some only change the **shape** (which instruction, which order) and never an answer: `LT_NOT_LE` (262 switches at exactly span = 5n − 10), `GROUP_COUNTS_ONE` (361), `STR_EQ_ORDER_NOT_REVERSED` (415, exactly the switches with collisions). That is why the lab compares javac's real instructions and not only the answers. `NO_HIGH_CHECK` never breaks a String switch: its second switch only ever sees valid positions.

**The independent check** (`xcheck.py`, run on the dump of the same 4,000 switches):

```python
# Independent check of SwLab's dump: Python's own String.hashCode, the rule in its closed form (span <= 5n - 10), dicts for results.
# Also: Python models of five planted bugs (their counts must equal SwLab's), and two wrong rules to show this check can fail.
import sys
def jhash(s):
    h = 0
    for ch in s: h = (31 * h + ord(ch)) & 0xFFFFFFFF
    return h - (1 << 32) if h >= 1 << 31 else h
def wrap(v): v &= 0xFFFFFFFF; return v - (1 << 32) if v >= 1 << 31 else v
def rule(keys, kind='ok', ncount=None):
    n = len(keys) if ncount is None else ncount
    if not keys: return 'T' if kind == 'non' else 'L'          # NO_N_CHECK model: no labels -> negative span -> "table"
    lo, hi = min(keys), max(keys); span = hi - lo + 1
    if kind == 'int': span = wrap(span); t = n > 0 and wrap(4 + span) + 9 <= 3 + 5 * n
    elif kind == 'lt': t = span < 5 * n - 10
    elif kind == 'dense': t = n >= 1 and n * 2 >= span
    else: t = n > 0 and span <= 5 * n - 10
    return 'T' if t else 'L'
def sig(keys, kind='ok', ncount=None):
    k = rule(keys, kind, ncount)
    if k == 'T' and keys: return 'T ' + ' '.join(map(str, range(min(keys), max(keys) + 1)))
    if k == 'T': return 'impossible'
    return 'L' + ''.join(' ' + str(x) for x in sorted(keys))
un = lambda s: '' if s == '~' else s
bad = dict(isig=0, ires=0, ssig=0, sldc=0, sres=0); calls = 0; alt = dict(lt=0, dense=0); model = dict(LT_NOT_LE=0, GROUP_COUNTS_ONE=0, NO_N_CHECK=0, COST_INT=0, STR_EQ_ORDER_NOT_REVERSED=0)
for line in open(sys.argv[1]):
    f = line.rstrip('\n').split('\t')
    if f[0] == 'I':
        pairs = [tuple(map(int, p.split(':'))) for p in f[1].split(',')] if f[1] else []
        keys = [k for k, _ in pairs]; d = dict(pairs); javac = f[2]
        bad['isig'] += sig(keys) != javac
        for p in f[3].split(','):
            x, y = map(int, p.split(':')); calls += 1; bad['ires'] += d.get(x, -1) != y
        for k in alt: alt[k] += sig(keys, k) != javac
        model['LT_NOT_LE'] += sig(keys, 'lt') != javac
        model['GROUP_COUNTS_ONE'] += sig(keys, ncount=len(set(d.values()))) != javac
        model['NO_N_CHECK'] += sig(keys, 'non') != javac
        model['COST_INT'] += (sig(keys, 'int') if rule(keys, 'int') == 'L' or (keys and 0 < max(keys) - min(keys) + 1 <= 10**7) else 'impossible') != javac
    else:
        dp = int(f[1]); labels = [un(s) for s in f[2].split(',')]; javac1, javac2 = f[3], f[4]; ldc = [un(s) for s in f[5].split(',')] if f[5] else []
        pos = {}; c = 0
        for i in range(len(labels) + (dp >= 0)):
            if i == dp: c += 1; continue
            pos[labels[len(pos)]] = c; c += 1
        groups = {}
        for s in labels: groups.setdefault(jhash(s), []).append(s)
        want_ldc = [s for g in groups.values() for s in reversed(g)]
        bad['ssig'] += sig(list(groups)) != javac1 or sig(list(pos.values())) != javac2
        bad['sldc'] += want_ldc != ldc
        model['STR_EQ_ORDER_NOT_REVERSED'] += [s for g in groups.values() for s in g] != ldc
        for p in f[6].split(','):
            x, y = p.rsplit(':', 1); calls += 1; bad['sres'] += pos.get(un(x), -1) != int(y)
print('calls', f'{calls:,}', '| differ:', bad)
print('can it fail? rule "span < 5n-10":', alt['lt'], 'int switches differ; rule "at least half full":', alt['dense'])
print('python bug models (rounds that differ from javac):', model)
```

```text
calls 177,025 | differ: {'isig': 0, 'ires': 0, 'ssig': 0, 'sldc': 0, 'sres': 0}
can it fail? rule "span < 5n-10": 262 int switches differ; rule "at least half full": 762
python bug models (rounds that differ from javac): {'LT_NOT_LE': 262, 'GROUP_COUNTS_ONE': 361, 'NO_N_CHECK': 198, 'COST_INT': 400, 'STR_EQ_ORDER_NOT_REVERSED': 415}
```

## 4. Timed: what a switch costs

```java
import java.util.*;
// SwTimed: what a switch costs once the JIT has compiled it (ns per call, best of 5 rounds of 20,000,000 calls each)
public class SwTimed {
    enum E { A, B, C, D, F, G, H, I, J, K, L, M, N, O, P, Q }
    static int dense(int x) { switch (x) { case 0: return 3; case 1: return 1; case 2: return 4; case 3: return 1; case 4: return 5; case 5: return 9; case 6: return 2; case 7: return 6;
        case 8: return 5; case 9: return 3; case 10: return 5; case 11: return 8; case 12: return 9; case 13: return 7; case 14: return 9; case 15: return 3; default: return 0; } }
    static int sparse(int x) { switch (x) { case 0: return 3; case 1000: return 1; case 2000: return 4; case 3000: return 1; case 4000: return 5; case 5000: return 9; case 6000: return 2; case 7000: return 6;
        case 8000: return 5; case 9000: return 3; case 10000: return 5; case 11000: return 8; case 12000: return 9; case 13000: return 7; case 14000: return 9; case 15000: return 3; default: return 0; } }
    static int chain(int x) { if (x == 0) return 3; if (x == 1000) return 1; if (x == 2000) return 4; if (x == 3000) return 1; if (x == 4000) return 5; if (x == 5000) return 9; if (x == 6000) return 2; if (x == 7000) return 6;
        if (x == 8000) return 5; if (x == 9000) return 3; if (x == 10000) return 5; if (x == 11000) return 8; if (x == 12000) return 9; if (x == 13000) return 7; if (x == 14000) return 9; if (x == 15000) return 3; return 0; }
    static int str(String s) { switch (s) { case "alpha": return 3; case "bravo": return 1; case "charlie": return 4; case "delta": return 1; case "echo": return 5; case "foxtrot": return 9; case "golf": return 2; case "hotel": return 6;
        case "india": return 5; case "juliet": return 3; case "kilo": return 5; case "lima": return 8; case "mike": return 9; case "november": return 7; case "oscar": return 9; case "papa": return 3; default: return 0; } }
    static int en(E e) { switch (e) { case A: return 3; case B: return 1; case C: return 4; case D: return 1; case F: return 5; case G: return 9; case H: return 2; case I: return 6;
        case J: return 5; case K: return 3; case L: return 5; case M: return 8; case N: return 9; case O: return 7; case P: return 9; case Q: return 3; default: return 0; } }
    static final String[] W = {"alpha", "bravo", "charlie", "delta", "echo", "foxtrot", "golf", "hotel", "india", "juliet", "kilo", "lima", "mike", "november", "oscar", "papa"};
    static final Map<String, Integer> MAP = new HashMap<>();
    static { int[] v = {3, 1, 4, 1, 5, 9, 2, 6, 5, 3, 5, 8, 9, 7, 9, 3}; for (int i = 0; i < 16; i++) MAP.put(W[i], v[i]); }
    static int map(String s) { Integer v = MAP.get(s); return v == null ? 0 : v; }
    static final int N = 1 << 16, MASK = N - 1, CALLS = 20_000_000;
    static int[] di = new int[N], si = new int[N]; static String[] ss = new String[N]; static E[] es = new E[N]; static long sink;
    interface Body { long run(); }
    static double time(Body b) { double best = 1e18; for (int r = 0; r < 5; r++) { long t = System.nanoTime(); sink += b.run(); best = Math.min(best, (System.nanoTime() - t) / (double) CALLS); } return best; }
    public static void main(String[] a) {
        Random R = new Random(1240);
        for (int i = 0; i < N; i++) { int k = R.nextInt(17); di[i] = k; si[i] = k * 1000; ss[i] = k < 16 ? new String(W[k].toCharArray()) : "zulu"; es[i] = E.values()[R.nextInt(16)]; }
        Body[] bs = {
            () -> { long s = 0; for (int i = 0; i < CALLS; i++) s += dense(di[i & MASK]); return s; },
            () -> { long s = 0; for (int i = 0; i < CALLS; i++) s += sparse(si[i & MASK]); return s; },
            () -> { long s = 0; for (int i = 0; i < CALLS; i++) s += chain(si[i & MASK]); return s; },
            () -> { long s = 0; for (int i = 0; i < CALLS; i++) s += en(es[i & MASK]); return s; },
            () -> { long s = 0; for (int i = 0; i < CALLS; i++) s += str(ss[i & MASK]); return s; },
            () -> { long s = 0; for (int i = 0; i < CALLS; i++) s += map(ss[i & MASK]); return s; } };
        String[] names = {"int tableswitch (0..15)", "int lookupswitch (0, 1000, .. 15000)", "if-else chain (same 16 values)", "enum switch (16 constants)", "String switch (16 words, fresh copies)", "HashMap<String,Integer>.get (same)"};
        for (Body b : bs) time(b);                                               // warm-up for the JIT
        for (int i = 0; i < bs.length; i++) System.out.printf("%-40s %6.2f ns%n", names[i], time(bs[i]));
        System.out.println(sink == 42 ? "" : "done");
    }
}
```

Real output (JDK 21):

```text
int tableswitch (0..15)                   10.12 ns
int lookupswitch (0, 1000, .. 15000)      12.29 ns
if-else chain (same 16 values)            10.54 ns
enum switch (16 constants)                11.20 ns
String switch (16 words, fresh copies)    26.97 ns
HashMap<String,Integer>.get (same)        17.45 ns
done
```

| Switch (16 cases, random inputs, 7 runs) | ns per call |
|---|---|
| `int`, values 0..15 (`tableswitch`) | 8.80–10.44 |
| `int`, values 0, 1000, …, 15000 (`lookupswitch`) | 10.74–12.91 |
| if-else chain, same 16 values | 9.98–11.72 |
| `enum` (16 constants) | 10.76–12.83 |
| `String` switch, 16 words | 25.53–28.30 |
| `HashMap<String,Integer>.get`, same words | 16.97–19.62 |

- **Each call includes** reading the input from an array, the call itself (likely inlined), and a branch the CPU can't predict (17 random outcomes). That unpredictable jump dominates; it is why even the "O(1)" table costs about 9–10 ns here, not 1.
- **Table vs list vs if-else are within about 2 ns of each other:** after the JIT, all three are a handful of compares or one indirect jump (from memory, see 1.7). Choose a switch for **clarity and exhaustiveness checks**, not speed.
- **The String switch is the slowest here,** slower than `HashMap.get`: it runs `hashCode()` (cached in the String after the first call), a search over 16 hashes, a full `equals` (the inputs are fresh copies, so the "same object" shortcut never helps), and then a **second** unpredictable switch. Measured only on this box with this input mix.
- **Enum switches** pay one extra array read (`$SwitchMap`) and `ordinal()`, and land with the lookupswitch.

## 5. Patterns in production practice
- **Prefer an `enum` + switch over string constants** for states, commands and event types: exhaustiveness checking (switch expressions must cover every constant), no hashing, and no typo-prone literals.
- **Libraries and separate compilation:** the `$SwitchMap` protects code that switches on an enum from another jar when that jar adds or reorders constants. It does **not** protect you when a constant you switch on is **removed**: those inputs can no longer exist, but your `default` must still be safe. Add new constants at the end anyway (ordinals stored in a database break otherwise; JPA `EnumType.ORDINAL` is the classic trap, from memory).
- **Request routing on strings** (`switch (action)`) is fine for a handful of commands; for dozens, or when commands are registered by plugins, a `Map<String, Handler>` is just as fast here and easier to extend.
- **Switch expressions** (`->`) give the same bytecode as `:` with `break`; their benefits are no accidental fall-through and compile-time exhaustiveness.
- **`null` inputs:** a String or enum switch on `null` throws `NullPointerException`. Check first or use Java 21's `case null`.
- **Don't hand-tune labels for speed** ("keep them dense so javac uses a table"): section 4 shows a 1–3 ns difference with unpredictable inputs. Profile first.
- **Hash-flooding:** an attacker can't slow down a String switch with colliding inputs much: each bucket holds only colliding **labels**, so a colliding input costs at most a few extra `equals` calls.

## 6. Java built-ins used today, explained
| API | What it does here |
|---|---|
| `String.hashCode()` | `31 * h + c` over the chars in `int`, cached in the String after the first call; O(n) once, O(1) after |
| `String.equals(Object)` | same object → true; else same length and same bytes; O(n) |
| `Enum.ordinal()` | the constant's declaration index, a stored field; O(1) |
| `Enum.values()` | a fresh copy of the constants array each call; O(n) |
| `javax.tools.ToolProvider.getSystemJavaCompiler().run(…)` | runs javac inside the current JVM, like the command line; returns 0 on success |
| `java.util.spi.ToolProvider.findFirst("javap")` | runs `javap` inside the JVM with your own `PrintWriter` for its output |
| `URLClassLoader` | loads classes from a folder at run time (the lab uses a parent of `null` to see a freshly recompiled `Color`) |
| `Method.invoke` | calls a method found by reflection; exceptions arrive wrapped in `InvocationTargetException` |
| `LinkedHashMap` | a `HashMap` that remembers insertion order (javac uses it so bucket order is stable) |
| `Arrays.sort(T[], Comparator)` | TimSort (backend Day 100) on objects; the lab sorts label indexes by label |

## 7. Common mistakes
1. **"A switch is always a jump table."** One or two labels are always a `lookupswitch`, and so is any set where span > 5n − 10.
2. **"A String switch compares the input to every label."** It hashes once and runs `equals` only for labels in the same hash bucket.
3. **Assuming `switch (s)` handles `null` as `default`:** it throws `NullPointerException`.
4. **Storing enum ordinals** in a database or a file: reordering the enum silently changes the meaning. Store the name.
5. **Removing an enum constant in a library** and assuming switches in other jars "fail fast": they keep running and send that value nowhere (it can't arrive anymore), while serialized old data breaks elsewhere.
6. **Rewriting a clear switch as a `Map` "for speed"** (or the reverse) without measuring: here the difference was a few nanoseconds.
7. **Forgetting `break`** in colon-style cases: execution falls into the next case. Use `->` unless you really want fall-through.
8. **Thinking `case 1, 2` costs one slot:** it's two labels in the rule and two entries in the table.
9. **Writing code after a switch that returns in every branch, including `default`:** javac rejects it as unreachable (the lab's first run hit exactly this).

## 8. Every-corner checklist
- [ ] The rule: table iff n > 0 and span ≤ 5n − 10, computed in `long`; n = 1 or 2 never gets a table.
- [ ] Empty switch: no instruction; only `default`: `lookupswitch` with 0 pairs.
- [ ] Table holes and the missing `default` both jump to the code after the cases.
- [ ] `lookupswitch` keys are sorted; the source order of cases doesn't matter.
- [ ] String: hash switch, bucket `equals` chain last-label-first, position switch where the default counts, NPE on `null`, collisions (`Aa`/`BB`/`C#`).
- [ ] Enum: same file → ordinal labels; other file → `$SwitchMap` with values from 1 in first-use order, `NoSuchFieldError` caught.
- [ ] Pattern switch: `invokedynamic typeSwitch`, then an int switch on the case index.
- [ ] Fall-through and `break`, `->` vs `:` (same bytecode).
- [ ] Tests: compile real code, read it back with `javap`, run it, compare with an independent truth, plant bugs that change only the shape.

## 9. Interview questions with answers
1. **What's the difference between `tableswitch` and `lookupswitch`?** A table indexed by `x − low` (O(1), one slot per value in the range) vs sorted key/offset pairs searched (O(log n), one pair per label).
2. **How does javac choose?** It compares space + 3 × time: table `4 + span` words and 3 comparisons, list `3 + 2n` words and n comparisons; that works out to span ≤ 5n − 10.
3. **How is a switch on a String compiled?** A switch on `hashCode()`, `equals` checks inside each hash bucket setting a position, then a switch on the position.
4. **What happens with hash collisions?** Colliding labels share a bucket and are told apart by `equals`; a colliding non-label input fails all `equals` and goes to default.
5. **What does `switch (null)` do on a String?** Throws `NullPointerException` from `hashCode()`, unless the switch has `case null` (Java 21).
6. **How is an enum switch compiled?** On `ordinal()` directly if the enum is in the same top-level class; otherwise through a synthetic `$SwitchMap` array built at class load from the constants' names.
7. **Why does the `$SwitchMap` exist?** So that recompiling only the enum (reordering or adding constants) doesn't break compiled switches in other classes.
8. **Is a switch faster than if-else?** In bytecode often yes for many cases; after the JIT, here, within about 2 ns for 16 cases. Choose for clarity.
9. **Does `case 1, 2 ->` behave differently from two colon cases?** Same bytecode: two labels jumping to the same code.
10. **What's in a pattern switch's bytecode?** An `invokedynamic` to `SwitchBootstraps.typeSwitch` returning the matching case index, then an int switch.

## 10. Scenario-based questions
1. **"After upgrading a library, our `switch (status)` sends PENDING to the wrong branch."** If the library reordered its enum and your code baked in ordinals (e.g. your own `int` constants or stored ordinals), that's the cause. javac's own enum switches use `$SwitchMap` and survive; stored ordinals don't. Store names.
2. **"A command dispatcher `switch (cmd)` crashed with NullPointerException."** A missing parameter reached the switch as `null`. Validate first or add `case null`.
3. **"Someone says our 300-case String switch is slow."** It's one hash, one search over 300 hashes (log₂ 300 ≈ 9 compares), a few `equals`, one table jump. Measure before changing; a `Map` won't be dramatically faster.
4. **"A code reviewer wants case labels 1, 1000, 2000 renumbered 1, 2, 3 'so it uses a table'."** True in bytecode (3 labels, span 3 ≤ 5), but the measured gain is a couple of nanoseconds; only worth it on a proven hot path.
5. **"We removed `Color.RED` and the service still started, but RED rows in the database now fail to load."** The switch code survived (the `NoSuchFieldError` is caught), but `Enum.valueOf("RED")` and ordinal-based mappings fail. Migrate the data first.
6. **"Two config keys 'Aa' and 'BB' behave differently; are we safe?"** Yes: same hash, but each is matched by `equals`; collisions only cost an extra comparison.

## 11. Practice tasks and quick revision
**Practice:** [day-124-practice-problems.md](day-124-practice-problems.md): 12 problems.

**Tasks:**
1. Write five switches with 3, 4 and 8 labels right at span = 5n − 10 and 5n − 9, compile them, and confirm with `javap -c` which side gets a table.
2. Compile a String switch with `"Aa"`, `"BB"`, `"C#"` and `"AaAa"`, `"BBBB"` and predict the `ldc` order before running `javap`.
3. Put an enum in its own file, switch on it from another class, then reorder the enum and recompile only it; run the old class and check the `$SwitchMap` keeps answers right.

**Quick revision:**
- Two instructions: `tableswitch` (array from low to high, O(1)) and `lookupswitch` (sorted pairs, O(log n)).
- javac: table iff n > 0 and span ≤ 5n − 10, in `long`; one or two labels → always a list; empty switch → nothing; only default → 0 pairs.
- String: hash switch → `equals` chain (last label first) → position switch (default counts); `null` → NPE.
- Enum: same file → ordinals; other file → `$SwitchMap` (1, 2, … in first-use order, `NoSuchFieldError` caught).
- Pattern switch: `invokedynamic typeSwitch` then an int switch.
- After the JIT, table vs list vs if-else differ by a few ns here; choose switches for clarity and exhaustiveness.
