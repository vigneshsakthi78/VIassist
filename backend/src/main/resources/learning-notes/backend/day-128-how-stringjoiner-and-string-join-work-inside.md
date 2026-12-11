# Backend Day 128: How `StringJoiner`, `String.join` and `Collectors.joining` Work Inside (a `String[]` that starts at 8 and doubles, a length kept exact with a `long` overflow check, the empty value used only when **nothing** was added, `merge` that squeezes the other joiner into **one** element with **its** delimiter, and one pass that measures first and copies each piece exactly once; then a rebuild checked against the JDK and a slow truth on 20,000 random operation sequences, and the timings that show why `+=` in a loop is 1,000 times slower)

**Goal:**
- Know how these work inside on JDK 21, with a simple equivalent and its cost: `StringJoiner` (`add`, `setEmptyValue`, `merge`, `length`, `toString`), the package-private `String.join(prefix, suffix, delimiter, elements, size)` that does the real work, the public `String.join` overloads, and the three `Collectors.joining` collectors.
- Know the corners: `add(null)` adds `"null"`; a `StringBuilder` is copied when added; `setEmptyValue` wins only when **no** element was added (not even `""`); `merge` drops the other joiner's prefix and suffix but keeps its delimiter, and **changes** the other joiner inside; merging a joiner with itself; one non-Latin-1 piece makes the whole result 2 bytes per character; the length limits throw `OutOfMemoryError` **before** allocating.
- Ready for: "Why is `+=` in a loop slow?", "StringBuilder or String.join?", "What does `Collectors.joining` use?", "What does `StringJoiner.merge` do?", "What happens when you join `null`?".

**Run:** `javac JoinLab.java && java --add-opens java.base/java.util=ALL-UNNAMED --add-opens java.base/java.lang=ALL-UNNAMED JoinLab` on JDK 21 (about 2 s; the two `--add-opens` are only for the reflection peeks at private fields in Section 1 of the output). `java -Xmx1g JoinBig.java` (about 1 s, uses up to 1 GB) shows the length limits; `JoinTimed` (Section 4) times six ways of joining.

**How this was verified, honestly:**
- All programs ran on JDK 21 (21.0.13.1) on Linux x86-64 on 9 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- **The source:** this box's `lib/src.zip` is a broken link, so I read `java/util/StringJoiner.java`, the `join` methods of `java/lang/String.java`, `StringConcatHelper.newArray` and the three `joining` methods of `java/util/stream/Collectors.java` from the OpenJDK **jdk21u** repository on GitHub. Section 1 quotes them (comments removed). Because that is not byte for byte the installed JDK, **every rule was checked against the installed JDK**: the growth 8 → 16 → 32 and the other joiner's size after `merge` by reflection, the coder and byte length of a joined `String` by reflection, the messages by running them.
- **Three ways for every sequence:** (1) my rebuild `MyJoiner` + `myJoin`, written from the source; (2) the real `StringJoiner`; (3) a slow **truth**: a `List<String>` and a `StringBuilder` loop. 20,000 random sequences of 1–14 operations on two joiners (add a `String`, a `StringBuilder` that is changed afterwards, or `null`; `setEmptyValue`; `merge` the other joiner or **itself**; `toString` and `length` compared at random points and at the end), with delimiters, prefixes and suffixes from 9 pieces including `""`, Tamil and an emoji; plus 20,000 `String.join` calls with `null` elements and `StringBuilder`s, also compared with `String.join(Iterable)` and `Collectors.joining`. **360,504 checks, 0 failed.**
- **10 planted bugs** in the rebuild must each make a check fail; all 10 did.
- `JoinLab` printed the same output on 6 runs (md5 `e062d9d9`), and the pasted output is a 7th. `JoinBig` printed the same output on 6 runs (md5 `e52643cb`). `JoinTimed`'s numbers vary between runs; Section 4 shows 4 runs.
- **Checked by a separate program:** `java JoinLab FILE` dumps 3,000 more operation sequences and 3,000 `String.join` calls; `xcheck.py` (Python 3) replays every sequence with a Python **list** and `str.join` and recomputes every join. **0 of 6,000 differ**; as a test of the test, changing the last value on 100 random lines of a copy is reported exactly 100 times.
- **From memory, not checked on the box:** that `StringJoiner` arrived in Java 8 with `String.join`, that JDK 17 (JDK-8265237, from memory) replaced the older `StringBuilder`-based `toString` with the one-pass join, and what the JIT does with `@ForceInline`.
- **What I changed after a run, disclosed:**
  - **A planted bug that couldn't fail:** my first `JOIN_TRAILING` (write one more delimiter after the last element) was guarded by "only if there is room in the array", and since the array is always exactly the right size, there never was: **0 failed checks**. A bug that can't happen is not a test. I replaced it with `TOSTRING_CACHED` (keep the first `toString` result and return it forever), a real temptation that 27,064 checks catch.
  - **Honest weak spot:** `EMPTY_BY_LENGTH` (use the empty value when the **length** is 0 instead of when **no element** was added) is caught by 327 checks: only sequences that add `""` to a joiner with an empty value and no prefix or suffix reach it.

**What you'll be able to do after this:**
- Explain and write a joiner from memory: the array, the exact length, the empty value, merge, and the one-pass build.
- Choose between `+=`, `StringBuilder`, `StringJoiner`, `String.join` and `Collectors.joining`, with measured numbers.
- Avoid the traps: `null` elements, mutable `CharSequence`s, `merge` side effects, the empty value, and memory doubling from one non-Latin-1 piece.

---

## 1. Simple explanation
> **In one line:** a `StringJoiner` only **collects** the pieces (as `String`s in an array) and keeps their total length; when you ask for the result, it measures everything once, makes **one** array of exactly the right size and copies each piece into it once.
>
> **Picture:** making a garland. You don't tie a flower on, untie, re-tie the whole garland each time (that is `+=`). You line all the flowers up on the table, measure the thread once, cut it to the exact length, and string them in one go.

### 1.1 The fields and `add`
From the jdk21u source:

```java
public final class StringJoiner {
    private static final String[] EMPTY_STRING_ARRAY = new String[0];
    private final String prefix;
    private final String delimiter;
    private final String suffix;
    private String[] elts;
    private int size;
    private int len;
    private String emptyValue;

    public StringJoiner(CharSequence delimiter, CharSequence prefix, CharSequence suffix) {
        Objects.requireNonNull(prefix, "The prefix must not be null");
        Objects.requireNonNull(delimiter, "The delimiter must not be null");
        Objects.requireNonNull(suffix, "The suffix must not be null");
        // make defensive copies of arguments
        this.prefix = prefix.toString();
        this.delimiter = delimiter.toString();
        this.suffix = suffix.toString();
        checkAddLength(0, 0);
    }
    public StringJoiner add(CharSequence newElement) {
        final String elt = String.valueOf(newElement);
        if (elts == null) {
            elts = new String[8];
        } else {
            if (size == elts.length)
                elts = Arrays.copyOf(elts, 2 * size);
            len = checkAddLength(len, delimiter.length());
        }
        len = checkAddLength(len, elt.length());
        elts[size++] = elt;
        return this;
    }
    private int checkAddLength(int oldLen, int inc) {
        long newLen = (long)oldLen + (long)inc;
        long tmpLen = newLen + (long)prefix.length() + (long)suffix.length();
        if (tmpLen != (int)tmpLen) {
            throw new OutOfMemoryError("Requested array size exceeds VM limit");
        }
        return (int)newLen;
    }
```

- **`String.valueOf(newElement)`:** the piece becomes a `String` **now**. For a `String` that is the same object (no copy); for a `StringBuilder` it is a copy of its current contents, so changing the builder later doesn't change the joiner (the lab: `add(sb)`, then `sb.append("y")` → still `x`); for `null` it is the four letters `"null"`.
- **The array is created on the first `add`** (8 slots; `null` before, checked by reflection) and **doubles** when full: the lab saw lengths 8 (adds 1–8), 16 (9–16), 32 (17–20). Doubling makes `add` amortised O(1): n adds copy fewer than 2n slots in total.
- **`len`** is the length of the elements and the delimiters between them, **without** prefix and suffix. The delimiter is counted from the **second** element on (the `else` branch). `DELIM_ON_FIRST` (count it on the first add too) is the most-caught bug: 56,615 failed checks.
- **`checkAddLength`** adds in `long` and asks "does `len` + prefix + suffix still fit in an `int`?". If not, it throws `OutOfMemoryError("Requested array size exceeds VM limit")` **at the add**, not later. `JoinBig` adds one 2^28-character string 8 times: add #8 is refused, `length()` stays 1,879,048,192 (7 × 2^28). Adding the same `String` 8 times costs no memory beyond the one string, because only the reference is stored.
- **The constructor's defensive copies:** a `StringBuilder` prefix is copied, so changing it later doesn't matter; `null` throws `NullPointerException` with a message naming which argument.

**Simple equivalent:** `List<String> items; int len; add(x): s = String.valueOf(x); if (!items.isEmpty()) len += d.length(); len += s.length(); items.add(s);`. Cost: amortised O(1) per add (plus the copy for a non-`String` `CharSequence`), O(n) references of space.

### 1.2 `setEmptyValue`, `length` and `toString`
```java
public StringJoiner setEmptyValue(CharSequence emptyValue) {
    this.emptyValue = Objects.requireNonNull(emptyValue,
        "The empty value must not be null").toString();
    return this;
}
public String toString() {
    final int size = this.size;
    var elts = this.elts;
    if (size == 0) {
        if (emptyValue != null) {
            return emptyValue;
        }
        elts = EMPTY_STRING_ARRAY;
    }
    return JLA.join(prefix, suffix, delimiter, elts, size);
}
public int length() {
    return (size == 0 && emptyValue != null) ? emptyValue.length() :
        len + prefix.length() + suffix.length();
}
```

- **The empty value is about the number of elements, not the length.** With `"[", "]"` and an empty value `EMPTY`: no elements → `EMPTY`; after `add("")` → `[]` (one element, which happens to be empty). `EMPTY_BY_LENGTH` gets this wrong (327 checks).
- **Without an empty value**, no elements gives prefix + suffix (`[]`, length 2).
- **`length()` never builds the string:** it is `len` + prefix + suffix, or the empty value's length. The lab checked `length() == toString().length()` at every comparison point; `LENGTH_FORGETS_EMPTY` (ignore the empty value in `length`) fails 2,885 checks.
- **`toString` builds a new string every time** (the lab: two calls are `equals` but not `==`), except that the empty value is returned as the same object. It doesn't cache: `TOSTRING_CACHED` (keep the first result) returns stale text after the next add (27,064 checks).
- **`JLA.join`:** `JLA` is `SharedSecrets.getJavaLangAccess()`, the JDK's internal door into package-private methods of `java.lang`; here it reaches `String.join(prefix, suffix, delimiter, elts, size)` (Section 1.4).

**Simple equivalent:** `toString(): if (items.isEmpty() && empty != null) return empty; return prefix + String.join(d, items) + suffix;`. Cost: O(total length) time and space per call.

### 1.3 `merge`
```java
public StringJoiner merge(StringJoiner other) {
    Objects.requireNonNull(other);
    if (other.size == 0) {
        return this;
    }
    other.compactElts();
    return add(other.elts[0]);
}
private void compactElts() {
    int sz = size;
    if (sz > 1) {
        elts[0] = JLA.join("", "", delimiter, elts, sz);
        Arrays.fill(elts, 1, sz, null);
        size = 1;
    }
}
```

- **The other joiner becomes one element:** its elements are joined with **its own** delimiter, **without** its prefix and suffix, and that one string is added here with **this** delimiter: `[a, b]`.merge(`{x-y}`) → `[a, b, x-y]`.
- **The other joiner is changed inside:** after the merge its `size` is 1 and `elts[0]` is `"x-y"` (reflection), and the rest of its array is cleared for the garbage collector. Its `toString` still prints `{x-y}`, so you only notice this through cost (the next merge of it is O(1)) or reflection. It matters for thread safety: `merge` **writes** to the other joiner.
- **An empty other joiner adds nothing**, not even its empty value: `p`.merge(an empty joiner with empty value `E`) → `p`. `MERGE_EMPTY_ADDS` (add `""` instead) fails 17,320 checks; `MERGE_WHOLE_STRING` (add `other.toString()`, with its prefix, suffix or empty value) 20,110; `MERGE_EACH_ELEMENT` (add the other's elements one by one, with **this** delimiter) 8,661.
- **Merging with itself works:** `p,q`.merge(itself) → `p,q,p,q`: it compacts itself to `p,q`, then adds that.
- **Why it exists:** `Collectors.joining(d, p, s)` combines the partial results of a parallel stream with `StringJoiner::merge` (Section 1.5).

**Simple equivalent:** `merge(o): if (o.items.isEmpty()) return; String one = String.join(o.d, o.items); o.items = List.of(one); add(one);`. Cost: O(length of the other joiner's elements) the first time, O(1) when it is already compact.

### 1.4 The one-pass join: `String.join(prefix, suffix, delimiter, elements, size)`
```java
@ForceInline
static String join(String prefix, String suffix, String delimiter, String[] elements, int size) {
    int icoder = prefix.coder() | suffix.coder();
    long len = (long) prefix.length() + suffix.length();
    if (size > 1) { // when there are more than one element, size - 1 delimiters will be emitted
        len += (long) (size - 1) * delimiter.length();
        icoder |= delimiter.coder();
    }
    for (int i = 0; i < size; i++) {
        var el = elements[i];
        len += el.length();
        icoder |= el.coder();
    }
    byte coder = (byte) icoder;
    // long len overflow check, char -> byte length, int len overflow check
    if (len < 0L || (len <<= coder) != (int) len) {
        throw new OutOfMemoryError("Requested string length exceeds VM limit");
    }
    byte[] value = StringConcatHelper.newArray(len);

    int off = 0;
    prefix.getBytes(value, off, coder); off += prefix.length();
    if (size > 0) {
        var el = elements[0];
        el.getBytes(value, off, coder); off += el.length();
        for (int i = 1; i < size; i++) {
            delimiter.getBytes(value, off, coder); off += delimiter.length();
            el = elements[i];
            el.getBytes(value, off, coder); off += el.length();
        }
    }
    suffix.getBytes(value, off, coder);
    return new String(value, coder);
}
```

- **Two passes over the pieces, one over the characters:** pass 1 adds up the lengths (in a `long`) and ORs the **coders**; pass 2 copies each piece's bytes exactly once into one array of exactly the right size. No resizing, no copying of a half-built result.
- **The coder (Backend Day 93):** a `String` stores Latin-1 text as 1 byte per char (coder 0) and anything else as UTF-16, 2 bytes per char (coder 1). OR-ing the coders means **one** non-Latin-1 piece makes the result UTF-16: the lab joined `"Vicky","Chennai"` → coder 0, 13 bytes for 13 chars; `"Vicky","சென்னை"` → coder 1, **24 bytes for 12 chars**. Joining a million English names with one Tamil name doubles the memory of the result.
- **`len <<= coder`** turns chars into bytes; the check `!= (int) len` catches a result longer than an `int` can count. `JoinBig`: 8 copies of a 2^28-char string = 2,147,483,648 chars → `OutOfMemoryError: Requested string length exceeds VM limit`, thrown **before** any array is made; 7 copies with commas (1,879,048,198 chars) pass the check and then fail with `Java heap space` in a 1 GB heap: a different `OutOfMemoryError` for a different reason.
- **`size - 1` delimiters:** `JOIN_COUNT_DELIMS_SIZE` (count `size`) makes the array one delimiter too long, and the extra characters stay `\0` at the end: 56,056 checks. In the rebuild that shows up as wrong text; nothing crashes, which is why it needs a check.
- **`StringConcatHelper.newArray(len)`** allocates the `byte[]` without zeroing it first (`allocateUninitializedArray`), which is safe only because every byte is written right after. (Its parameter packs a coder in the high 32 bits; here those bits are 0.)

**Simple equivalent:** `long n = p.length() + s.length() + max(0, size - 1) * d.length() + sum(lengths); check n fits; char[] out = new char[n]; copy p, e0, d, e1, ..., s with getChars; return new String(out);` (my `myJoin`, which uses `char[]` and so always 2 bytes per char while building). Cost: O(total length) time, the result's size in space, and **one** allocation.

### 1.5 The public `String.join` methods and `Collectors.joining`
```java
public static String join(CharSequence delimiter, CharSequence... elements) {
    var delim = delimiter.toString();
    var elems = new String[elements.length];
    for (int i = 0; i < elements.length; i++) {
        elems[i] = String.valueOf(elements[i]);
    }
    return join("", "", delim, elems, elems.length);
}
public static String join(CharSequence delimiter, Iterable<? extends CharSequence> elements) {
    Objects.requireNonNull(delimiter);
    Objects.requireNonNull(elements);
    var delim = delimiter.toString();
    var elems = new String[8];
    int size = 0;
    for (CharSequence cs: elements) {
        if (size >= elems.length) {
            elems = Arrays.copyOf(elems, elems.length << 1);
        }
        elems[size++] = String.valueOf(cs);
    }
    return join("", "", delim, elems, size);
}
// java.util.stream.Collectors
public static Collector<CharSequence, ?, String> joining() {
    return new CollectorImpl<CharSequence, StringBuilder, String>(
            StringBuilder::new, StringBuilder::append,
            (r1, r2) -> { r1.append(r2); return r1; },
            StringBuilder::toString, CH_NOID);
}
public static Collector<CharSequence, ?, String> joining(CharSequence delimiter) {
    return joining(delimiter, "", "");
}
public static Collector<CharSequence, ?, String> joining(CharSequence delimiter, CharSequence prefix, CharSequence suffix) {
    return new CollectorImpl<>(
            () -> new StringJoiner(delimiter, prefix, suffix),
            StringJoiner::add, StringJoiner::merge,
            StringJoiner::toString, CH_NOID);
}
```

- **Both `String.join`s convert first, then call the same one-pass join.** `null` elements become `"null"` (`String.join(",", "a", null)` → `a,null`); a `null` array or a `null` delimiter throws `NullPointerException` (the varargs one when it calls `delimiter.toString()` or reads `elements.length`, the `Iterable` one in `requireNonNull`).
- **The `Iterable` version has its own 8-and-double array** (the same idea as `StringJoiner`), because it doesn't know the size in advance.
- **No elements:** `String.join("-")` and `String.join(",", List.of())` both give `""`.
- **`Collectors.joining()` (no delimiter) uses a `StringBuilder`**, with `append` as the combiner; the two other versions use a `StringJoiner` per thread and `merge` to combine. In an ordered parallel stream the result is the same as sequentially (checked on 20 numbers): the framework merges the partial results in order (Backend Day 89).
- **`CH_NOID`** = no characteristics: not `CONCURRENT`, not `UNORDERED` (the order of the pieces matters), and the finisher (`toString`) is not the identity.

**Simple equivalent:** `join(d, xs): String[] e = map xs with String::valueOf; return onePassJoin("", "", d, e)`. Cost: O(n) to convert + O(total length) to build.

## 2. Key definitions
- **Delimiter / prefix / suffix:** what goes **between** pieces / **before** all / **after** all.
- **Empty value:** what `toString` returns when **no element** was added (default: prefix + suffix).
- **Amortised O(1):** an operation that is sometimes expensive (copying the array when it doubles) but O(1) on average over many calls.
- **Coder:** the `String` field that says Latin-1 (0, 1 byte per char) or UTF-16 (1, 2 bytes per char); "compact strings" since Java 9.
- **Compaction (in `merge`):** turning many elements into one string so later work is cheaper.
- **Defensive copy:** copying an argument so later changes by the caller can't affect you.
- **`SharedSecrets` / `JavaLangAccess`:** the JDK's internal way for `java.util` to call package-private methods of `java.lang`; not for application code.
- **Collector:** the four functions a stream needs to collect: make a container (**supplier**), add one element (**accumulator**), combine two containers (**combiner**, used in parallel), and produce the result (**finisher**).

## 3. The program: the rebuild, next to the JDK and a slow truth
```java
import java.io.*;
import java.lang.reflect.*;
import java.util.*;
import java.util.stream.*;

// Backend Day 128: StringJoiner, String.join and Collectors.joining on JDK 21: a behaviour tour, a rebuild (MyJoiner, myJoin)
// checked against the JDK and a slow truth on random operation sequences, and 10 planted bugs. "java JoinLab FILE" writes a dump.
// Run with: --add-opens java.base/java.util=ALL-UNNAMED --add-opens java.base/java.lang=ALL-UNNAMED (only for the reflection peeks)
public class JoinLab {
    static String BUG = "";
    static boolean bug(String b) { return BUG.equals(b); }

    // ---------- 1. The rebuild: the same fields and steps as java.util.StringJoiner ----------
    static final class MyJoiner {
        final String prefix, delimiter, suffix;
        String[] elts; int size; int len; String emptyValue;       // len = the elements and delimiters, without prefix and suffix
        CharSequence[] raw;                                          // used only by the NO_COPY bug
        String cache;                                                // used only by the TOSTRING_CACHED bug
        MyJoiner(CharSequence d, CharSequence p, CharSequence s) {
            prefix = p.toString(); delimiter = d.toString(); suffix = s.toString();   // defensive copies (NPE if null)
            checkAddLength(0, 0);
        }
        MyJoiner setEmptyValue(CharSequence e) { emptyValue = Objects.requireNonNull(e, "The empty value must not be null").toString(); return this; }
        MyJoiner add(CharSequence x) {
            String e = bug("NULL_SKIPPED") && x == null ? "" : String.valueOf(x);   // null becomes "null"
            if (elts == null) { elts = new String[8]; raw = new CharSequence[8]; }
            else {
                if (size == elts.length) { elts = Arrays.copyOf(elts, 2 * size); raw = Arrays.copyOf(raw, 2 * size); }
                len = checkAddLength(len, delimiter.length());       // a delimiter only before the 2nd, 3rd, ... element
            }
            if (bug("DELIM_ON_FIRST") && size == 0) len += delimiter.length();
            len = checkAddLength(len, e.length());
            raw[size] = x; elts[size++] = e;
            return this;
        }
        int checkAddLength(int oldLen, int inc) {
            long n = (long) oldLen + inc, t = n + prefix.length() + suffix.length();
            if (t != (int) t) throw new OutOfMemoryError("Requested array size exceeds VM limit");
            return (int) n;
        }
        MyJoiner merge(MyJoiner o) {
            Objects.requireNonNull(o);
            if (o.size == 0) { if (bug("MERGE_EMPTY_ADDS")) add(""); return this; }
            if (bug("MERGE_WHOLE_STRING")) return add(o.toString());
            if (bug("MERGE_EACH_ELEMENT")) { int n = o.size; String[] c = Arrays.copyOf(o.elts, n); for (int i = 0; i < n; i++) add(c[i]); return this; }
            o.compact();                                             // the other joiner becomes ONE element, joined with ITS delimiter
            return add(o.elts[0]);
        }
        void compact() {
            if (size > 1) { elts[0] = myJoin("", "", delimiter, elts, size); Arrays.fill(elts, 1, size, null); raw[0] = elts[0]; size = 1; }
        }
        int length() { return size == 0 && emptyValue != null && !bug("LENGTH_FORGETS_EMPTY") ? emptyValue.length() : len + prefix.length() + suffix.length(); }
        public String toString() {
            if (bug("TOSTRING_CACHED") && cache != null) return cache;   // a tempting "optimisation": stale after the next add
            String[] e = elts;
            if (bug("EMPTY_BY_LENGTH") ? len == 0 : size == 0) { if (emptyValue != null) return emptyValue; }
            if (size == 0) e = new String[0];
            if (bug("NO_COPY")) { e = new String[size]; for (int i = 0; i < size; i++) e[i] = String.valueOf(raw[i]); }
            return cache = myJoin(prefix, suffix, delimiter, e, size);
        }
    }
    // the one-pass join: total length first (as a long), one array, each piece copied once
    static String myJoin(String prefix, String suffix, String delim, String[] el, int size) {
        long len = (long) prefix.length() + suffix.length();
        if (size > 1) len += (long) (bug("JOIN_COUNT_DELIMS_SIZE") ? size : size - 1) * delim.length();
        for (int i = 0; i < size; i++) len += el[i].length();
        if (len != (int) len) throw new OutOfMemoryError("Requested string length exceeds VM limit");
        char[] out = new char[(int) len]; int off = 0;
        prefix.getChars(0, prefix.length(), out, off); off += prefix.length();
        for (int i = 0; i < size; i++) {
            if (i > 0) { delim.getChars(0, delim.length(), out, off); off += delim.length(); }
            el[i].getChars(0, el[i].length(), out, off); off += el[i].length();
        }
        suffix.getChars(0, suffix.length(), out, off);
        return new String(out);
    }
    static String myStringJoin(CharSequence d, CharSequence... xs) {
        String[] e = new String[xs.length];
        for (int i = 0; i < xs.length; i++) e[i] = String.valueOf(xs[i]);
        return myJoin("", "", d.toString(), e, e.length);
    }

    // ---------- 2. The slow truth: a list of strings and a StringBuilder ----------
    static final class Slow {
        final String p, d, s; final List<String> items = new ArrayList<>(); String empty;
        Slow(String d, String p, String s) { this.p = p; this.d = d; this.s = s; }
        String body() { StringBuilder b = new StringBuilder(); for (int i = 0; i < items.size(); i++) { if (i > 0) b.append(d); b.append(items.get(i)); } return b.toString(); }
        String str() { return items.isEmpty() && empty != null ? empty : p + body() + s; }
    }

    // ---------- 3. Random operation sequences: JDK vs rebuild vs slow truth ----------
    static final String[] PIECES = {"", "a", "bb", "ccc", "Tamil தமிழ்", "😀", ", ", "-", "null"};
    static Random rnd;
    static String piece() { return PIECES[rnd.nextInt(PIECES.length)] + (rnd.nextInt(4) == 0 ? rnd.nextInt(100) : ""); }
    static long fails, cases; static boolean show; static PrintWriter dump;
    static void expect(String what, Object got, Object exp) {
        cases++;
        if (!Objects.equals(got, exp)) { fails++; if (show && fails <= 6) System.out.println("  FAIL " + what + ": got " + got + ", expected " + exp); }
    }
    static long checks(boolean print, int n) {
        fails = 0; cases = 0; show = print; rnd = new Random(128);
        for (int c = 0; c < n; c++) {
            String d = piece(), p = rnd.nextBoolean() ? "" : piece(), s = rnd.nextBoolean() ? "" : piece();
            StringJoiner[] jdk = {new StringJoiner(d, p, s), new StringJoiner("|", "<", ">")};
            MyJoiner[] my = {new MyJoiner(d, p, s), new MyJoiner("|", "<", ">")};
            Slow[] sl = {new Slow(d, p, s), new Slow("|", "<", ">")};
            StringBuilder log = new StringBuilder(); int ops = 1 + rnd.nextInt(14);
            for (int k = 0; k < ops; k++) {
                int w = rnd.nextInt(2), op = rnd.nextInt(10);
                if (op < 5) {                                            // add a String, a StringBuilder (changed afterwards) or null
                    int kind = rnd.nextInt(6); String x = piece();
                    if (kind == 0) { jdk[w].add(null); my[w].add(null); sl[w].items.add("null"); log.append(w).append("N;"); }
                    else if (kind == 1) {
                        StringBuilder a = new StringBuilder(x), b = new StringBuilder(x);
                        jdk[w].add(a); my[w].add(b); sl[w].items.add(x); a.append("!"); b.append("!"); log.append(w).append("B").append(x).append(';');
                    } else { jdk[w].add(x); my[w].add(x); sl[w].items.add(x); log.append(w).append("A").append(x).append(';'); }
                } else if (op == 5) { String e = piece(); jdk[w].setEmptyValue(e); my[w].setEmptyValue(e); sl[w].empty = e; log.append(w).append("E").append(e).append(';'); }
                else if (op == 6) {                                      // merge the other joiner into this one (or itself)
                    int o = rnd.nextInt(4) == 0 ? w : 1 - w;
                    if (!sl[o].items.isEmpty()) sl[w].items.add(String.join(sl[o].d, new ArrayList<>(sl[o].items)));
                    jdk[w].merge(jdk[o]); my[w].merge(my[o]); log.append(w).append("M").append(o).append(';');
                } else {
                    String what = "case " + c + " op " + k;
                    expect(what + " toString", my[w].toString(), jdk[w].toString()); expect(what + " slow", jdk[w].toString(), sl[w].str());
                    expect(what + " length", my[w].length(), jdk[w].length()); expect(what + " length=toString", jdk[w].length(), jdk[w].toString().length());
                    log.append(w).append("T;");
                }
            }
            for (int w = 0; w < 2; w++) { expect("end " + c, my[w].toString(), jdk[w].toString()); expect("end slow " + c, jdk[w].toString(), sl[w].str()); expect("end length " + c, my[w].length(), jdk[w].length()); }
            if (dump != null) dump.println("J\t" + esc(d) + "\t" + esc(p) + "\t" + esc(s) + "\t" + esc(log.toString()) + "\t" + esc(jdk[0].toString()) + "\t" + esc(jdk[1].toString()));
        }
        for (int c = 0; c < n; c++) {                                // String.join on arrays with null and non-Latin pieces
            int m = rnd.nextInt(7); String d = piece(); CharSequence[] xs = new CharSequence[m]; List<String> asStr = new ArrayList<>();
            for (int i = 0; i < m; i++) { xs[i] = rnd.nextInt(8) == 0 ? null : rnd.nextBoolean() ? piece() : new StringBuilder(piece()); asStr.add(String.valueOf(xs[i])); }
            String j = String.join(d, xs);
            expect("String.join " + c, myStringJoin(d, xs), j);
            expect("String.join(Iterable) " + c, String.join(d, asStr), j);
            expect("joining " + c, asStr.stream().collect(Collectors.joining(d)), j);
            if (dump != null) dump.println("S\t" + esc(d) + "\t" + esc(String.join("\u0001", asStr)) + "\t" + m + "\t" + esc(j));
        }
        return fails;
    }
    static String esc(String s) { return s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n"); }

    static Object field(Object o, Class<?> c, String name) throws Exception { Field f = c.getDeclaredField(name); f.setAccessible(true); return f.get(o); }

    public static void main(String[] args) throws Exception {
        System.out.println("== 1. Behaviour tour (JDK 21) ==");
        StringJoiner sj = new StringJoiner(", ", "[", "]");
        System.out.println("no elements: \"" + sj + "\", length " + sj.length());
        sj.setEmptyValue("EMPTY");
        System.out.println("setEmptyValue(\"EMPTY\"): \"" + sj + "\", length " + sj.length() + "; same object each time: " + (sj.toString() == sj.toString()));
        sj.add("");
        System.out.println("after add(\"\"): \"" + sj + "\" (size 1, so not EMPTY), length " + sj.length());
        sj = new StringJoiner(", ", "[", "]"); sj.add("a").add(null).add("c");
        System.out.println("add(\"a\"), add(null), add(\"c\"): " + sj + "; two toString() calls are equal but not the same object: " + (sj.toString() == sj.toString()));
        StringBuilder sb = new StringBuilder("x"); StringJoiner c1 = new StringJoiner("+"); c1.add(sb); sb.append("y");
        System.out.println("add(StringBuilder \"x\"), then append \"y\" to the builder: " + c1 + " (copied at add time)");
        StringJoiner a = new StringJoiner(", ", "[", "]").add("a").add("b"), b = new StringJoiner("-", "{", "}").add("x").add("y");
        System.out.println("[a, b].merge({x-y}): " + a.merge(b) + " (the other's prefix and suffix dropped, its own delimiter kept); the other still prints " + b);
        System.out.println("the other's size after the merge (reflection): " + field(b, StringJoiner.class, "size") + ", its elts[0] = \"" + ((String[]) field(b, StringJoiner.class, "elts"))[0] + "\"");
        StringJoiner self = new StringJoiner(",").add("p").add("q");
        System.out.println("merge with itself: " + self.merge(self) + "; merging an empty joiner that has an empty value: " + new StringJoiner(",").add("p").merge(new StringJoiner("/").setEmptyValue("E")));
        StringJoiner g = new StringJoiner(","); StringBuilder caps = new StringBuilder("elts.length after 1..20 adds:");
        for (int i = 1; i <= 20; i++) { g.add("e"); caps.append(' ').append(((String[]) field(g, StringJoiner.class, "elts")).length); }
        System.out.println(caps + " (null before the first add: " + (field(new StringJoiner(","), StringJoiner.class, "elts") == null) + ")");
        String latin = String.join(",", "Vicky", "Chennai"), mixed = String.join(",", "Vicky", "சென்னை");
        System.out.printf("coder: \"%s\" coder %s, %d bytes for %d chars; \"%s\" coder %s, %d bytes for %d chars (one Tamil piece makes every char 2 bytes)%n",
            latin, field(latin, String.class, "coder"), ((byte[]) field(latin, String.class, "value")).length, latin.length(),
            mixed, field(mixed, String.class, "coder"), ((byte[]) field(mixed, String.class, "value")).length, mixed.length());
        System.out.println("String.join(\"-\") with no elements: \"" + String.join("-") + "\"; String.join(\",\", (Iterable) List.of()): \"" + String.join(",", List.of()) + "\"");
        try { String.join(",", (CharSequence[]) null); } catch (NullPointerException e) { System.out.println("String.join(\",\", (CharSequence[]) null): NullPointerException"); }
        try { String.join(null, "a"); } catch (NullPointerException e) { System.out.println("String.join(null, \"a\"): NullPointerException"); }
        try { new StringJoiner(",").setEmptyValue(null); } catch (NullPointerException e) { System.out.println("setEmptyValue(null): " + e.getMessage()); }
        List<String> nums = IntStream.range(0, 20).mapToObj(Integer::toString).toList();
        System.out.println("Collectors.joining(\",\") parallel == sequential: " + nums.parallelStream().collect(Collectors.joining(",")).equals(nums.stream().collect(Collectors.joining(","))) + "; joining() with no arguments uses a StringBuilder: " + nums.stream().limit(5).collect(Collectors.joining()));

        System.out.println("\n== 2. Rebuild vs JDK vs slow truth: 20,000 random operation sequences on two joiners (add String / StringBuilder / null, setEmptyValue, merge incl. itself, toString, length) + 20,000 String.join calls ==");
        long f = checks(true, 20_000);
        System.out.printf("checks: %,d, failed: %d%n", cases, f);

        System.out.println("\n== 3. Planted bugs (each must make a check fail) ==");
        String[] bugs = {"EMPTY_BY_LENGTH", "LENGTH_FORGETS_EMPTY", "DELIM_ON_FIRST", "MERGE_WHOLE_STRING", "MERGE_EACH_ELEMENT", "MERGE_EMPTY_ADDS", "NO_COPY", "NULL_SKIPPED", "TOSTRING_CACHED", "JOIN_COUNT_DELIMS_SIZE"};
        int caught = 0;
        for (String bg : bugs) { BUG = bg; long k; try { k = checks(false, 20_000); } catch (RuntimeException e) { k = -1; } BUG = ""; if (k != 0) caught++; System.out.printf("  %-24s failed checks: %s%n", bg, k < 0 ? "crashed" : String.format("%,d", k)); }
        System.out.println("caught " + caught + " of " + bugs.length);
        if (args.length > 0) try (PrintWriter pw = new PrintWriter(args[0], "UTF-8")) { dump = pw; checks(false, 3000); dump = null; }
    }
}
```

Real output (JDK 21):

```text
== 1. Behaviour tour (JDK 21) ==
no elements: "[]", length 2
setEmptyValue("EMPTY"): "EMPTY", length 5; same object each time: true
after add(""): "[]" (size 1, so not EMPTY), length 2
add("a"), add(null), add("c"): [a, null, c]; two toString() calls are equal but not the same object: false
add(StringBuilder "x"), then append "y" to the builder: x (copied at add time)
[a, b].merge({x-y}): [a, b, x-y] (the other's prefix and suffix dropped, its own delimiter kept); the other still prints {x-y}
the other's size after the merge (reflection): 1, its elts[0] = "x-y"
merge with itself: p,q,p,q; merging an empty joiner that has an empty value: p
elts.length after 1..20 adds: 8 8 8 8 8 8 8 8 16 16 16 16 16 16 16 16 32 32 32 32 (null before the first add: true)
coder: "Vicky,Chennai" coder 0, 13 bytes for 13 chars; "Vicky,சென்னை" coder 1, 24 bytes for 12 chars (one Tamil piece makes every char 2 bytes)
String.join("-") with no elements: ""; String.join(",", (Iterable) List.of()): ""
String.join(",", (CharSequence[]) null): NullPointerException
String.join(null, "a"): NullPointerException
setEmptyValue(null): The empty value must not be null
Collectors.joining(",") parallel == sequential: true; joining() with no arguments uses a StringBuilder: 01234

== 2. Rebuild vs JDK vs slow truth: 20,000 random operation sequences on two joiners (add String / StringBuilder / null, setEmptyValue, merge incl. itself, toString, length) + 20,000 String.join calls ==
checks: 360,504, failed: 0

== 3. Planted bugs (each must make a check fail) ==
  EMPTY_BY_LENGTH          failed checks: 327
  LENGTH_FORGETS_EMPTY     failed checks: 2,885
  DELIM_ON_FIRST           failed checks: 56,615
  MERGE_WHOLE_STRING       failed checks: 20,110
  MERGE_EACH_ELEMENT       failed checks: 8,661
  MERGE_EMPTY_ADDS         failed checks: 17,320
  NO_COPY                  failed checks: 15,659
  NULL_SKIPPED             failed checks: 38,806
  TOSTRING_CACHED          failed checks: 27,064
  JOIN_COUNT_DELIMS_SIZE   failed checks: 56,056
caught 10 of 10
```

**What the output shows:**
- Section 1 is the tour: every rule of Section 1 of this lesson, run on the installed JDK, including the private fields seen by reflection (`elts` 8 → 16 → 32, the other joiner's `size` = 1 after `merge`, the coder and byte length).
- Section 2: 360,504 comparisons between my rebuild, the JDK and the slow truth, 0 failed.
- Section 3: each planted bug is caught; the smallest count is `EMPTY_BY_LENGTH` (327), the largest `DELIM_ON_FIRST` (56,615).

**The length limits** (`JoinBig`, run with `-Xmx1g`):

```java
import java.util.*;

// Backend Day 128: the length checks, with ONE 2^28-character string (256 MB) added 8 times. Run with -Xmx1g.
public class JoinBig {
    public static void main(String[] args) {
        String s = "a".repeat(1 << 28);                          // 268,435,456 Latin-1 chars = 256 MB
        StringJoiner sj = new StringJoiner("");
        int added = 0;
        try { for (int i = 0; i < 8; i++) { sj.add(s); added++; } }
        catch (OutOfMemoryError e) { System.out.println("StringJoiner: add #" + (added + 1) + " refused: " + e.getMessage() + " (length() was " + sj.length() + ", 7 x 2^28 = " + 7L * (1 << 28) + ")"); }
        String[] eight = new String[8]; Arrays.fill(eight, s);
        try { String.join("", eight); } catch (OutOfMemoryError e) { System.out.println("String.join of 8 copies (" + 8L * (1 << 28) + " chars): " + e.getMessage() + " (thrown before any array is made)"); }
        String[] seven = new String[7]; Arrays.fill(seven, s);
        try { String.join(",", seven); System.out.println("String.join of 7 copies with ',': " + (7L * (1 << 28) + 6) + " chars fits"); } catch (OutOfMemoryError e) { System.out.println("String.join of 7 copies: " + e.getMessage() + " (the heap, not the length check)"); }
    }
}
```

Real output (JDK 21):

```text
StringJoiner: add #8 refused: Requested array size exceeds VM limit (length() was 1879048192, 7 x 2^28 = 1879048192)
String.join of 8 copies (2147483648 chars): Requested string length exceeds VM limit (thrown before any array is made)
String.join of 7 copies: Java heap space (the heap, not the length check)
```

**The independent check** (`xcheck.py`, run on the dump of `java ... JoinLab dump.txt`):

```python
# Independent check for Backend Day 128: replay every dumped StringJoiner operation sequence and String.join call with Python lists and str.join
import sys, re
def unesc(s): return re.sub(r'\\(.)', lambda m: {'t': '\t', 'n': '\n', '\\': '\\'}[m.group(1)], s)
class J:
    def __init__(self, d, p, s): self.d, self.p, self.s, self.items, self.empty = d, p, s, [], None
    def text(self): return self.empty if not self.items and self.empty is not None else self.p + self.d.join(self.items) + self.s
counts = {'J': [0, 0], 'S': [0, 0]}; shown = 0
for line in open(sys.argv[1], encoding='utf-8'):
    f = [unesc(x) for x in line.rstrip('\n').split('\t')]
    if f[0] == 'J':
        d, p, s, log, want0, want1 = f[1:]
        js = [J(d, p, s), J('|', '<', '>')]
        for op in filter(None, log.split(';')):
            w, kind, arg = int(op[0]), op[1], op[2:]
            if kind == 'N': js[w].items.append('null')
            elif kind in 'AB': js[w].items.append(arg)          # a StringBuilder is read once, at add time
            elif kind == 'E': js[w].empty = arg
            elif kind == 'M':
                o = js[int(arg)]
                if o.items: o.items = [o.d.join(o.items)]; js[w].items.append(o.items[0])
        got = [js[0].text(), js[1].text()]; ok = got == [want0, want1]
    else:
        d, elems, m, want = f[1:]
        parts = elems.split('\x01') if int(m) else []
        ok = d.join(parts) == want and len(parts) == int(m)
    c = counts[f[0]]; c[0] += 1; c[1] += not ok
    if not ok and shown < 3: shown += 1; print('DIFFER', line[:150])
print(f"joiner sequences: {counts['J'][0]} replayed, {counts['J'][1]} differ (both joiners' final text)")
print(f"String.join calls: {counts['S'][0]} recomputed, {counts['S'][1]} differ")
print('total differ:', counts['J'][1] + counts['S'][1], 'of', counts['J'][0] + counts['S'][0])
```

```text
joiner sequences: 3000 replayed, 0 differ (both joiners' final text)
String.join calls: 3000 recomputed, 0 differ
total differ: 0 of 6000
test of the test (the last value changed on 100 random lines of a copy): total differ: 100 of 6000
```

## 4. Timed: what each way costs
Joining 20,000 pieces of 8 characters with `", "` (the result is 199,998 characters), the third of three rounds, 4 runs (microseconds; times vary by machine and run):

| Way | Run 1 | Run 2 | Run 3 | Run 4 |
|---|---|---|---|---|
| `s = s + ", " + p` in a loop | 238,284 | 254,807 | 258,988 | 291,358 |
| `StringBuilder` (default capacity) | 536 | 496 | 513 | 562 |
| `StringJoiner` | 481 | 541 | 402 | 496 |
| `String.join(", ", list)` | 181 | 211 | 190 | 233 |
| `stream().collect(Collectors.joining(", "))` | 838 | 1,381 | 897 | 1,446 |

- **`+=` is about 1,000 times slower:** every step copies the whole string built so far, so 20,000 steps copy about 20,000² × 10 / 2 = 2 × 10^9 characters: O(n²).
- **`String.join` is the fastest here (2–3 times `StringBuilder`):** it measures once and copies once, while `StringBuilder` grows (copying as it doubles) and `toString` copies the whole result once more.
- **`StringJoiner` is about as fast as `StringBuilder`**; use it when the pieces come one by one and you want the delimiter logic done for you. **`Collectors.joining`** adds the stream's overhead; fine for readability, not for a hot loop.

```java
import java.util.*;
import java.util.stream.*;

// Backend Day 128: joining 20,000 pieces of 8 characters with ", " in six ways (times vary by machine and run)
public class JoinTimed {
    public static void main(String[] args) {
        List<String> parts = IntStream.range(0, 20_000).mapToObj(i -> String.format("%08d", i)).toList();
        long sink = 0;
        for (int round = 0; round < 3; round++) {
            long t0 = System.nanoTime(); String s = ""; for (int i = 0; i < parts.size(); i++) s = i == 0 ? parts.get(i) : s + ", " + parts.get(i); sink += s.length();
            long t1 = System.nanoTime(); StringBuilder b = new StringBuilder(); for (int i = 0; i < parts.size(); i++) { if (i > 0) b.append(", "); b.append(parts.get(i)); } sink += b.toString().length();
            long t2 = System.nanoTime(); StringJoiner j = new StringJoiner(", "); for (String p : parts) j.add(p); sink += j.toString().length();
            long t3 = System.nanoTime(); sink += String.join(", ", parts).length();
            long t4 = System.nanoTime(); sink += parts.stream().collect(Collectors.joining(", ")).length();
            long t5 = System.nanoTime();
            System.out.printf("round %d (us): += %,d | StringBuilder %,d | StringJoiner %,d | String.join %,d | Collectors.joining %,d%n", round, (t1 - t0) / 1000, (t2 - t1) / 1000, (t3 - t2) / 1000, (t4 - t3) / 1000, (t5 - t4) / 1000);
        }
        System.out.println(sink > 0 ? "" : "!");
    }
}
```

## 5. Patterns in production practice
- **Building SQL `IN` lists, CSV lines and log messages:** `String.join(",", values)` or `Collectors.joining(",", "(", ")")`. (For SQL, the values must still be bind parameters: join `"?"` placeholders, never the values themselves; Backend SQL days.)
- **A "none" message:** `new StringJoiner(", ").setEmptyValue("none")` instead of an `if (list.isEmpty())` around the loop.
- **Parallel collection:** `Collectors.joining` works in parallel streams because of `merge`; each thread has its own joiner, so no locking is needed.
- **Watch memory with mixed scripts:** a big report that is mostly English but has one Tamil or emoji piece becomes UTF-16 entirely; for very large outputs, stream to a `Writer` instead of joining into one `String`.
- **Very large joins:** a `String` holds at most about 2^31 − 1 chars (fewer for UTF-16 by bytes); past that you get `OutOfMemoryError` with a "VM limit" message even if the heap is huge. Write to a file or a stream instead.

## 6. Java built-ins used today, explained
- **`String.valueOf(Object)`:** `"null"` for `null`, else `toString()`; for a `CharSequence` it makes a `String` snapshot.
- **`Arrays.copyOf(array, newLength)`:** a new array, the old contents copied, the rest `null` (`System.arraycopy` does the copy, Backend Day 118).
- **`Objects.requireNonNull(x, message)`:** throws `NullPointerException(message)` if `x` is `null`, else returns `x`.
- **`String.getChars(srcBegin, srcEnd, dst, dstBegin)`:** copies characters into a `char[]` (the rebuild's way to fill the result; the JDK's internal `getBytes(value, off, coder)` is the byte version).
- **`Field.setAccessible(true)`** on JDK classes needs `--add-opens java.base/java.util=ALL-UNNAMED` (and `java.lang` for `String`); without it you get `InaccessibleObjectException`. Only the tour needs it.
- **`IntStream.range(0, n).mapToObj(...)`, `parallelStream()`:** a stream of numbers and the parallel version of a list's stream.

## 7. Common mistakes
- **`+=` in a loop** for more than a handful of pieces: O(n²).
- **Writing the delimiter logic by hand** (`if (i > 0) sb.append(",")`) and getting the first or last one wrong; `StringJoiner` and `String.join` do it right.
- **Expecting `null` to be skipped:** it becomes `"null"`; filter first (`.filter(Objects::nonNull)`).
- **Expecting the empty value after adding `""`:** it is used only when nothing was added.
- **Expecting `merge` to keep the other joiner's prefix and suffix**, or to leave the other joiner untouched inside.
- **Sharing a `StringJoiner` between threads:** it is not thread-safe (plain fields, no locks).
- **Caching `toString()` of a joiner that can still change.**
- **Joining huge data into one `String`:** the "VM limit" `OutOfMemoryError`, or memory doubled by one non-Latin-1 piece.

## 8. Every-corner checklist
- No elements: prefix + suffix, or the empty value.
- `add("")` with an empty value set: prefix + suffix, not the empty value.
- `add(null)`: `"null"`; `String.join` with `null` elements: `"null"`; `null` array, `null` delimiter, `null` prefix or suffix, `setEmptyValue(null)`: `NullPointerException`.
- A `StringBuilder` element changed after `add`: no effect.
- `merge`: the other's delimiter kept, its prefix, suffix and empty value dropped; an empty other adds nothing; the other compacted; merging with itself.
- Growth: 8, 16, 32 …; `length()` = `toString().length()` always.
- Coder: one non-Latin-1 piece → 2 bytes per char for the whole result.
- Limits: `add` refuses past `Integer.MAX_VALUE` (counting prefix and suffix); `String.join` refuses before allocating; the heap can fail earlier.
- `Collectors.joining()` (no arguments) uses `StringBuilder`; with a delimiter, `StringJoiner`.

## 9. Interview questions with answers
1. **Why is `s += x` in a loop slow?** Each step builds a new `String` and copies everything so far: O(n²) characters. Measured: 20,000 pieces took about 250 ms vs 0.2–0.5 ms.
2. **How does `StringJoiner` work?** It stores the pieces as `String`s in an array (8, doubling) and keeps the total length; `toString` makes one array of the exact size and copies each piece once.
3. **StringBuilder or String.join?** If you have the pieces in a collection, `String.join` (or `Collectors.joining`): it measures first and copies once, and handles delimiters. `StringBuilder` for mixed appends.
4. **What does `Collectors.joining` use?** With a delimiter, a `StringJoiner` per thread, combined with `merge`; without, a `StringBuilder`.
5. **What does `merge` do?** Adds the other joiner's elements, joined with its delimiter and without its prefix and suffix, as **one** element; an empty other adds nothing; the other is compacted inside.
6. **When is the empty value used?** Only when no element was added, not when the result is just empty.
7. **What happens with `null`?** `add(null)` and `String.join` turn it into `"null"`; `null` arguments that aren't elements throw `NullPointerException`.
8. **Is `StringJoiner` thread-safe?** No; and `merge` writes to the other joiner too.
9. **Why might a joined string use twice the memory you expect?** Compact strings: one piece outside Latin-1 makes the whole result UTF-16.
10. **What is the longest string you can join?** About 2^31 − 1 chars (bytes for UTF-16 count double); the length check throws `OutOfMemoryError` before allocating.

## 10. Scenario-based questions
1. **"Building a CSV export of 2 lakh rows takes minutes."** Look for `+=` in a loop; use `String.join` per row and write rows to a `BufferedWriter`.
2. **"The report says 'null, null, Chennai'."** `null` elements: filter them or map them to `""` before joining.
3. **"Our 'no items' text never appears."** Someone adds `""` for missing items, so the joiner isn't empty; filter blanks or check `isEmpty()` of the source.
4. **"The joined report suddenly uses twice the heap."** A customer name in Tamil or an emoji made the result UTF-16; it's correct, plan memory for it or stream the output.
5. **"A shared StringJoiner sometimes loses pieces."** Two threads add at once; use one per thread and merge, or `Collectors.joining` on a parallel stream.

## 11. Practice tasks and quick revision
**Practice:** [day-128-practice-problems.md](day-128-practice-problems.md): 12 problems.

**Tasks:**
1. Write your own `StringJoiner` with prefix, suffix, empty value and merge, and compare it with the JDK on 10,000 random operation sequences.
2. Time `+=`, `StringBuilder` and `String.join` for 1,000, 10,000 and 100,000 pieces, and check that `+=` grows about 100 times for 10 times more pieces.
3. Join 1,000 English words with and without one Tamil word, and measure the result's byte length with reflection.

**Quick revision:**
- `add`: `String.valueOf` (snapshot, `null` → `"null"`), array 8 → doubling, `len` += delimiter (not before the first) + piece, `long` check.
- `toString`: no elements → empty value or prefix + suffix; else the one-pass join; a new `String` each call.
- `length`: never builds; empty value only when no elements.
- `merge`: other empty → nothing; else compact the other (its delimiter, no prefix/suffix) and add it as one element.
- One-pass join: sum lengths in `long`, OR the coders, one exact `byte[]`, copy each piece once; one non-Latin-1 piece → UTF-16.
- `Collectors.joining()` → `StringBuilder`; with a delimiter → `StringJoiner` + `merge`.
- Measured: `+=` about 1,000 times slower than `String.join` for 20,000 pieces.
