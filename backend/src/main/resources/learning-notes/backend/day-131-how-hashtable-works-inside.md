# Backend Day 131: How `java.util.Hashtable` Works Inside (an array of chains with the full hash stored in each entry; index = `(hash & 0x7FFFFFFF) % length` with **no** spreading and **no** power of two; default length 11 and load factor 0.75, growing to `2n + 1` when `count >= threshold`, checked **before** adding; new entries go to the **head** of a chain and a rehash **reverses** chains; iteration runs from the **last** bucket down; `null` keys and values refused; every public method `synchronized`; an `Enumeration` that is not fail-fast and keeps reading the **old** array after a rehash; and a `hashCode` that flips the load factor negative so a table that contains itself doesn't overflow the stack)

**Goal:**
- Know how `Hashtable` works inside on JDK 21, with a simple equivalent and its cost: the fields (`table`, `count`, `threshold`, `loadFactor`, `modCount`), the constructors, `get`, `put`, `addEntry`, `rehash`, `remove`, `putIfAbsent`, `contains`, `clear`, `toString`, `hashCode`, and the `Enumerator` class that serves both `keys()` and `keySet().iterator()`.
- Know the corners, each shown on the installed JDK: why `{10=…, 9=…, …, 0=…}` comes out backwards, why `Math.abs(hash) % n` would crash where `hash & 0x7FFFFFFF` doesn't, why an `Enumeration` never throws `ConcurrentModificationException` (and what it sees instead), why `put` of an **existing** key mid-iteration is allowed, why 2,000 colliding keys cost 1,999,000 `equals` calls here and about 35,000 in `HashMap`, and why "every method is synchronized" still loses updates.
- Ready for: "Hashtable vs HashMap vs ConcurrentHashMap?", "Why doesn't Hashtable allow null?", "Is Hashtable thread-safe?", "Why is the default capacity 11?", "What is fail-fast?", "What changes if I replace Hashtable with HashMap in legacy code?".

**Run:** `javac HtLab.java && java --add-opens java.base/java.util=ALL-UNNAMED HtLab` on JDK 21 (about 1 s; the flag lets the program read the private `table` and `threshold` fields). `java HtTimed.java` (about 3 s) gives the timings in Section 4.

**How this was verified, honestly:**
- All programs ran on JDK 21 (21.0.13.1) on Linux x86-64 on 9 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- **The source:** this box's `lib/src.zip` is a broken link, so I read `java/util/Hashtable.java` from the OpenJDK **jdk21u** repository on GitHub. Section 1 quotes the methods (comments removed). Because that is not byte for byte the installed JDK, **every rule was checked against the installed JDK**: my rebuild `MyHashtable`, written from those rules, ran next to the real `Hashtable` on **2,000 random sequences of 60 steps** (puts, gets, removes, `putIfAbsent`, `containsKey`, `contains`, iterator removes, `clear`; table lengths 0–16, load factors 0.1–2.0, hashes that collide on purpose, negative hashes, `Integer.MIN_VALUE`). After **every** step it compared the answer, `size`, `toString` (so the exact order), `hashCode`, and the private table length and threshold (read by reflection): **0 of 120,000 steps differ**.
- **10 planted bugs** in the rebuild must each make some step differ; all 10 do.
- `HtLab` printed the same output on 6 runs (md5 `09da8f58`), and the pasted output is a 7th. `HtTimed`'s numbers vary; Section 4 shows 3 runs.
- **Checked by a separate program:** `java … HtLab FILE` dumps 1,000 more sequences (60,000 steps) with the JDK's answers; `xcheck.py` (Python 3) replays them on its own model (buckets as Python lists, `insert(0, …)` for the head, `struct` for the `float` threshold). **0 of 60,000 steps differ** on the first run; a test of the test (100 sizes changed in a copy) flags **100 of 100**.
- **From memory, not checked on the box:** the history (Hashtable in JDK 1.0, made a `Map` in 1.2), the object sizes in Section 1.8, the reason usually given for 11 (an odd/prime length spreads keys that `%` sees), and the legacy APIs that still take a `Hashtable` in Section 5 (JNDI's `InitialContext`, Swing's `UIDefaults`).
- **What I changed after a run, disclosed:**
  - My first tour caught only `RuntimeException`, so the `HashMap` self-reference line (`StackOverflowError`, an `Error`) crashed the program; the helper now catches that error too.
  - My first planted bug `THRESHOLD_STALE` (never update the threshold) made the rebuild rehash on **every** put, so the table length doubled each time and the run never finished. I replaced it with `THRESHOLD_THREE_QUARTERS` (`n * 3 / 4`, ignoring the load factor), which is a realistic mistake and finishes.
  - I widened one column of the bug table. The rebuild, the comparison and the Python model were not changed after their first run.

**What you'll be able to do after this:**
- Predict the exact iteration order of a small `Hashtable` with pencil and paper, and the length after any number of puts.
- Choose between `Hashtable`, `HashMap`, `Collections.synchronizedMap` and `ConcurrentHashMap`, and migrate legacy code without surprises.

---

## 1. Simple explanation
**In one line:** a `Hashtable` is an array of linked chains; a key goes to chain `(hash & 0x7FFFFFFF) % length`, new entries go to the front, and one lock guards everything.

**Real-life analogy:** a post office with 11 pigeonholes. A letter's PIN code (the hash) decides its pigeonhole: drop the sign, divide by 11, keep the remainder. A new letter is put **on top** of the pile in its hole. When the holes get 75% full, the post office builds a new rack with 23 holes and moves the piles one letter at a time, so each pile comes out **upside down**. The clerk reads the holes from the **last** one back to the first. And there is **one** clerk with **one** key to the room: only one person can be inside at a time (that is `synchronized`).

### 1.1 The fields and the constructors
```java
private transient Entry<?,?>[] table;   // the chains
private transient int count;            // number of mappings
private int threshold;                  // rehash when count reaches this
private float loadFactor;
private transient int modCount = 0;     // structural changes, for fail-fast iterators

public Hashtable(int initialCapacity, float loadFactor) {
    if (initialCapacity < 0) throw new IllegalArgumentException("Illegal Capacity: "+ initialCapacity);
    if (loadFactor <= 0 || Float.isNaN(loadFactor)) throw new IllegalArgumentException("Illegal Load: "+loadFactor);
    if (initialCapacity==0) initialCapacity = 1;
    this.loadFactor = loadFactor;
    table = new Entry<?,?>[initialCapacity];
    threshold = (int)Math.min(initialCapacity * loadFactor, MAX_ARRAY_SIZE + 1);
}
public Hashtable(int initialCapacity) { this(initialCapacity, 0.75f); }
public Hashtable() { this(11, 0.75f); }
public Hashtable(Map<? extends K, ? extends V> t) { this(Math.max(2*t.size(), 11), 0.75f); putAll(t); }
```
- **The table is made at once** (`HashMap` waits for the first put). `new Hashtable<>()` already holds an 11-slot array. Threshold = `(int) (11 × 0.75f)` = `(int) 8.25` = **8**.
- **The product is a `float`:** `initialCapacity * loadFactor` is `int × float`, so it is computed in `float`, then `Math.min` with `MAX_ARRAY_SIZE + 1` (also turned into a `float`), then cut to `int`. With a load factor like `0.1f` (not exactly 0.1 in binary) the result can sit just above or below a whole number; my rebuild and the Python check both copy the `float` rule, and they agree with the JDK on load factor 0.1.
- **Length 0 becomes 1.** A negative length or a load factor ≤ 0 or `NaN` throws `IllegalArgumentException`. A load factor **above 1** is allowed: `new Hashtable<>(11, 2.0f)` lets chains average 2 before growing.
- **The copy constructor** picks `max(2 × size, 11)`: a map of 30 gets length **60** (shown in Section 3), so `putAll` never rehashes (threshold 45 > 30).
- **Entry:** `final int hash; final K key; V value; Entry<K,V> next;`. The **full** 32-bit hash is stored, so a rehash never calls `hashCode` again, and lookups compare `e.hash == hash` (cheap) before `e.key.equals(key)` (maybe expensive).

### 1.2 `get` and the index
```java
public synchronized V get(Object key) {
    Entry<?,?> tab[] = table;
    int hash = key.hashCode();
    int index = (hash & 0x7FFFFFFF) % tab.length;
    for (Entry<?,?> e = tab[index] ; e != null ; e = e.next) {
        if ((e.hash == hash) && e.key.equals(key)) {
            return (V)e.value;
        }
    }
    return null;
}
```
- **`hash & 0x7FFFFFFF`** clears the sign bit, so the number is 0 or positive, and `%` gives 0 … length − 1. Section 3 shows why the obvious alternatives are wrong: `-1 % 11` is **−1** (Java's `%` keeps the sign), and `Math.abs(Integer.MIN_VALUE)` is still **negative** (−2147483648 has no positive twin in an `int`), so `Math.abs(h) % 11` gives **−2** and the array access would throw. The mask gives 0 for `MIN_VALUE` and 1 for −1.
- **No spreading:** `HashMap` mixes the top bits in (`h ^ (h >>> 16)`) because it uses `& (n − 1)` on a power of two, which looks only at the low bits. `Hashtable` uses `%` on an **odd** length (11, 23, 47, …), which looks at all the bits, so it doesn't need the mix. The price: `%` is a division, slower than `&` (from memory: tens of cycles vs one).
- **`key.hashCode()` on a `null` key throws `NullPointerException`.** That is the whole "no null keys" rule: there is no `if (key == null)` anywhere; the first method call on the key fails.

### 1.3 `put`, `addEntry` and `rehash`
```java
public synchronized V put(K key, V value) {
    if (value == null) { throw new NullPointerException(); }
    Entry<?,?> tab[] = table;
    int hash = key.hashCode();
    int index = (hash & 0x7FFFFFFF) % tab.length;
    Entry<K,V> entry = (Entry<K,V>)tab[index];
    for(; entry != null ; entry = entry.next) {
        if ((entry.hash == hash) && entry.key.equals(key)) {
            V old = entry.value; entry.value = value; return old;     // replace: NOT a structural change
        }
    }
    addEntry(hash, key, value, index);
    return null;
}
private void addEntry(int hash, K key, V value, int index) {
    Entry<?,?> tab[] = table;
    if (count >= threshold) {
        rehash();                                                    // grow first ...
        tab = table;
        hash = key.hashCode();
        index = (hash & 0x7FFFFFFF) % tab.length;                    // ... then find the new index
    }
    Entry<K,V> e = (Entry<K,V>) tab[index];
    tab[index] = new Entry<>(hash, key, value, e);                   // the new entry becomes the head
    count++;
    modCount++;
}
protected void rehash() {
    int oldCapacity = table.length;
    Entry<?,?>[] oldMap = table;
    int newCapacity = (oldCapacity << 1) + 1;                        // 2n + 1
    if (newCapacity - MAX_ARRAY_SIZE > 0) {
        if (oldCapacity == MAX_ARRAY_SIZE) return;
        newCapacity = MAX_ARRAY_SIZE;
    }
    Entry<?,?>[] newMap = new Entry<?,?>[newCapacity];
    modCount++;
    threshold = (int)Math.min(newCapacity * loadFactor, MAX_ARRAY_SIZE + 1);
    table = newMap;
    for (int i = oldCapacity ; i-- > 0 ;) {                          // old buckets from the last one down
        for (Entry<K,V> old = (Entry<K,V>)oldMap[i] ; old != null ; ) {
            Entry<K,V> e = old;
            old = old.next;
            int index = (e.hash & 0x7FFFFFFF) % newCapacity;
            e.next = (Entry<K,V>)newMap[index];                      // head insertion again
            newMap[index] = e;
        }
    }
}
```
- **"Grow when full" is checked before adding, with `>=`.** With the defaults (threshold 8) the 9th **new** key triggers the rehash: at that moment `count` is 8. Section 3: 11 → 23 at put #9, 23 → 47 at put #18, then #36, #72, #144, #288. Each new threshold is `(int)(newLength × 0.75f)`: 17, 35, 71, 143, 287, 575.
- **2n + 1 keeps the length odd:** 11, 23, 47, 95, 191, 383, 767. Not all are prime (95 = 5 × 19), but none is even (the usual reason given for odd lengths: keys that are all even, or multiples of 16, don't pile into a few buckets; from memory).
- **Head insertion, then reversal.** A chain lists the newest key first. The rehash walks each old chain head to tail and pushes each entry onto the **head** of its new chain, so two keys that land together again come out **reversed**. Dry run (Section 3 runs it): `new Hashtable<>(3, 1.0f)`, threshold 3.
  1. put 0, 21, 42: all `% 3 = 0`, each to the head of bucket 0 → chain **[42, 21, 0]**.
  2. put 63: it is new and `count = 3 >= 3`, so rehash first to length 7. Walk bucket 0: 42 → new bucket `42 % 7 = 0`, chain [42]; 21 → bucket 0, head → [21, 42]; 0 → [0, 21, 42]. **Reversed.**
  3. Now add 63 at index `63 % 7 = 0`, head → **[63, 0, 21, 42]**, exactly what the JDK prints.
- **The rehash never calls `hashCode` or `equals`:** it reuses the stored `hash` and moves the existing `Entry` objects (no new entries, just new `next` links).
- **Replacing a value** (the key is already there) does **not** add, does **not** grow, and does **not** change `modCount`. That matters for iterators (Section 1.5).

### 1.4 `remove`, `putIfAbsent`, `contains`, `clear`
```java
public synchronized V remove(Object key) {
    Entry<?,?> tab[] = table;
    int hash = key.hashCode();
    int index = (hash & 0x7FFFFFFF) % tab.length;
    Entry<K,V> e = (Entry<K,V>)tab[index];
    for(Entry<K,V> prev = null ; e != null ; prev = e, e = e.next) {
        if ((e.hash == hash) && e.key.equals(key)) {
            if (prev != null) { prev.next = e.next; } else { tab[index] = e.next; }
            modCount++; count--;
            V oldValue = e.value; e.value = null; return oldValue;
        }
    }
    return null;
}
public synchronized V putIfAbsent(K key, V value) {
    Objects.requireNonNull(value);
    // ... the same search as put; if found: if (old == null) entry.value = value; return old;
    // otherwise addEntry(hash, key, value, index); return null;
}
public synchronized boolean contains(Object value) {      // = containsValue
    if (value == null) { throw new NullPointerException(); }
    Entry<?,?> tab[] = table;
    for (int i = tab.length ; i-- > 0 ;) {
        for (Entry<?,?> e = tab[i] ; e != null ; e = e.next) {
            if (e.value.equals(value)) { return true; }
        }
    }
    return false;
}
public synchronized void clear() {
    Entry<?,?> tab[] = table;
    for (int index = tab.length; --index >= 0; ) tab[index] = null;
    modCount++; count = 0;
}
```
- **The table never shrinks.** `remove` and `clear` leave the length as it is: a table that once held 1 million keys keeps its big array after `clear()`.
- **`putIfAbsent` checks the value first:** `putIfAbsent(k, null)` throws even if `k` is already present. Its "if old == null" branch can't happen in a `Hashtable` (no null values), it is there because the method follows the `Map` contract.
- **`contains(value)` scans everything**, O(length + n), from the last bucket down. `containsValue` just calls it.
- **No shrinking, no treeification:** unlike `HashMap` (Day 76), a long chain stays a list. 2,000 keys with the same hash cost **1,999,000** `equals` calls to insert (each new key is compared with every older one); `HashMap` turned the bin into a tree (the keys are `Comparable`) and needed **34,937**.

### 1.5 Iteration: the `Enumerator`, `Enumeration` vs `Iterator`
```java
private class Enumerator<T> implements Enumeration<T>, Iterator<T> {
    final Entry<?,?>[] table = Hashtable.this.table;   // the array AT CREATION TIME
    int index = table.length;
    Entry<?,?> entry;
    Entry<?,?> lastReturned;
    final int type;
    final boolean iterator;                             // false for keys()/elements(), true for iterators
    protected int expectedModCount = Hashtable.this.modCount;

    public boolean hasMoreElements() {
        Entry<?,?> e = entry; int i = index; Entry<?,?>[] t = table;
        while (e == null && i > 0) { e = t[--i]; }      // walk DOWN to the next non-empty bucket
        entry = e; index = i;
        return e != null;
    }
    public T nextElement() {
        // the same walk; then lastReturned = entry; entry = entry.next; return key, value or entry
        // if nothing is left: throw new NoSuchElementException("Hashtable Enumerator");
    }
    public boolean hasNext() { return hasMoreElements(); }
    public T next() {
        if (Hashtable.this.modCount != expectedModCount) throw new ConcurrentModificationException();
        return nextElement();
    }
    public void remove() {
        if (!iterator) throw new UnsupportedOperationException();
        if (lastReturned == null) throw new IllegalStateException("Hashtable Enumerator");
        if (modCount != expectedModCount) throw new ConcurrentModificationException();
        synchronized(Hashtable.this) {
            // find lastReturned in its chain of the CURRENT table, unlink it,
            // expectedModCount++; lastReturned = null; modCount++; count--;
        }
    }
}
```
- **One class, two behaviours.** `keys()` and `elements()` return it with `iterator = false`; `keySet().iterator()`, `values().iterator()` and `entrySet().iterator()` with `true`. An empty table returns `Collections.emptyEnumeration()` / `emptyIterator()` instead.
- **Order:** the walk starts at `index = table.length` and goes **down**, each chain head to tail. So keys 0..10 in a default table (each alone in bucket = itself) print **`[10, 9, …, 0]`**, while `HashMap` prints `[0, 1, …, 10]` (Section 3). Never rely on either order; but when legacy tests compare `toString()` output, this is why switching to `HashMap` breaks them.
- **Fail-fast only for `Iterator`:** only `next()` checks `modCount`. An `Enumeration` never throws `ConcurrentModificationException`; it just keeps walking. And `hasNext()` doesn't check either: the exception comes from the next `next()`.
- **A value replacement is not a modification:** `put` of an existing key doesn't touch `modCount`, so an iterator happily continues (Section 3: `next()` gives 4). A **new** key does, and the next `next()` throws.
- **The `Enumeration` keeps the old array.** `table` is copied into the enumerator when it is made. If a `put` rehashes, the enumerator keeps walking the **old** array, whose slots still point at the moved entries, whose `next` links now belong to the **new** chains. Section 3: keys 0..7, read 7, 6, 5, then `put(100)` rehashes to 23; the enumeration then sees 4, 3, 2, 1, 0 and **never sees 100**. With crowded chains it can also see a key twice or skip one (practice P12). That is the price of "not fail-fast".
- **`Iterator.remove`** finds `lastReturned` in the **current** table by its stored hash and unlinks it; the iterator stays valid because it bumps its own `expectedModCount`.

### 1.6 `equals`, `hashCode`, `toString`: the self-reference guards
```java
public synchronized int hashCode() {
    int h = 0;
    if (count == 0 || loadFactor < 0) return h;  // Returns zero
    loadFactor = -loadFactor;  // Mark hashCode computation in progress
    Entry<?,?>[] tab = table;
    for (Entry<?,?> entry : tab) {
        while (entry != null) { h += entry.hashCode(); entry = entry.next; }
    }
    loadFactor = -loadFactor;  // Mark hashCode computation complete
    return h;
}
// Entry.hashCode(): return hash ^ Objects.hashCode(value);
public synchronized String toString() {
    // "{}" if empty; otherwise "{" + key=value pairs in iteration order, ", " between, "}"
    // a key or value that IS this table prints as "(this Map)"
}
```
- **The map hash is the `Map` contract's:** the sum (with `int` overflow) of `keyHash ^ valueHash` over all entries, so a `Hashtable` and a `HashMap` with the same contents have the same `hashCode` and are `equals` (both ways).
- **The negative load factor trick:** while the sum runs, `loadFactor` is made negative. If a value is the table itself, its `hashCode()` is entered again (the lock is re-entrant, so the same thread gets in), sees `loadFactor < 0` and returns **0** instead of recursing forever. Section 3: `{me=(this Map)}` hashes to `"me".hashCode() ^ 0` = **3480**. The same with `HashMap` throws `StackOverflowError`. (`toString` handles self-reference in both classes: `(this Map)`.)
- **`equals`** returns `false` (not an exception) when the other map has a different size, or a `ClassCastException` or `NullPointerException` happens during the comparison.

### 1.7 `synchronized` on every method, and what it does not give you
- Every public method (and `toString`, `hashCode`, `equals`, `clone`, the views' methods) locks **the table object itself**. So each call is atomic and threads see each other's writes. You can also lock it yourself: `synchronized (table) { … }` holds out every other call (useful to iterate safely).
- **It doesn't make your two calls one.** `table.put(k, table.get(k) + 1)` is two locked calls with a gap between them; another thread can sneak in. Section 4: 4 threads × 100,000 such increments lost about **245,000–257,000 of 400,000**. The same with `merge(k, 1, Integer::sum)` (one locked call) lost **0**.
- **One lock for everything** means readers wait for each other too: with 4 threads only reading, `Hashtable` and `synchronizedMap` took about 96–140 ns per get, `ConcurrentHashMap` (Day 79: lock-free reads) about 2–4 ns.

### 1.8 A simple equivalent and its cost
`MyHashtable` in Section 3 is the whole class in about 70 lines: the array of `E` (hash, key, value, next), `index`, `get`, `put` + `addEntry` + `rehash`, `remove`, `putIfAbsent`, `contains`, `clear`, the order (last bucket down), `toString`, `hashCode` with the guard, and the iterator's remove.

| Operation | Time | Extra space |
|---|---|---|
| `get`, `put`, `remove`, `containsKey` | O(1) on average, **O(n)** if all keys collide (no trees) | O(1) |
| `put` that triggers a rehash | O(n + length) once; O(1) amortised (the length about doubles) | a new array of 2n + 1 slots |
| `contains(value)`, iteration, `toString`, `hashCode` | O(length + n) | O(1) (O(n) for the string) |
| `clear` | O(length) (it nulls every slot; the length stays) | O(1) |

- **Memory (from memory, 64-bit JVM with compressed pointers):** each mapping is one `Entry` of about 32 bytes (a 12-byte header + hash + 3 references), plus 4 bytes per array slot; the table object itself about 48 bytes. Same order as `HashMap`'s `Node`.
- **Why it is slower than `HashMap` on one thread** (Section 4: about 20 vs 7–10 ns per call): the lock on every call (cheap when nobody else holds it, but not free) and a division for `%`.

---

## 2. Key definitions
- **Bucket (slot):** one place in the array; it holds the head of a chain or `null`.
- **Chain:** a linked list of entries whose indexes are equal, linked by `next`.
- **Load factor:** the average chain length allowed before growing (0.75 by default).
- **Threshold:** `(int)(length × loadFactor)`; when `count` reaches it, the next new key causes a rehash.
- **Rehash:** making a bigger array (2n + 1) and moving every entry to its new index.
- **Structural modification:** a change in the set of keys (add, remove, clear, rehash); counted in `modCount`. Replacing a value is not one.
- **Fail-fast:** an iterator that throws `ConcurrentModificationException` as soon as it notices a structural change it didn't make. A best-effort check, not a guarantee.
- **`Enumeration`:** the pre-1.2 iteration interface (`hasMoreElements`, `nextElement`), without `remove` and without the fail-fast check.
- **`synchronized` method:** a method that takes the object's lock (its monitor) on entry and releases it on exit; re-entrant: the same thread can enter again.
- **`Dictionary`:** the abstract class `Hashtable` extends, older than `Map`.

## 3. The program: the rebuild, next to the JDK
```java
import java.io.*; import java.lang.reflect.*; import java.nio.charset.StandardCharsets; import java.util.*;

public class HtLab {                                   // run: java --add-opens java.base/java.util=ALL-UNNAMED HtLab [dumpfile]
    static String BUG = "";
    static boolean bug(String b) { return BUG.equals(b); }
    static final int MAX = Integer.MAX_VALUE - 8;

    // ---------- the rebuild: the same rules as Hashtable.java, written plainly ----------
    static final class MyHashtable<K, V> {
        static final class E<K, V> { final int hash; final K key; V value; E<K, V> next;
            E(int h, K k, V v, E<K, V> n) { hash = h; key = k; value = v; next = n; } }
        E<K, V>[] table; int count, threshold, modCount; float loadFactor;
        @SuppressWarnings("unchecked") MyHashtable(int cap, float lf) {
            if (cap < 0) throw new IllegalArgumentException("Illegal Capacity: " + cap);
            if (lf <= 0 || Float.isNaN(lf)) throw new IllegalArgumentException("Illegal Load: " + lf);
            if (cap == 0) cap = 1;
            loadFactor = lf; table = (E<K, V>[]) new E[cap]; threshold = (int) Math.min(cap * lf, MAX + 1);
        }
        int index(int h, int n) { return bug("ABS_NOT_MASK") ? Math.abs(h) % n : (h & 0x7FFFFFFF) % n; }
        V get(Object k) { int h = k.hashCode();
            for (E<K, V> e = table[index(h, table.length)]; e != null; e = e.next) if (e.hash == h && e.key.equals(k)) return e.value;
            return null; }
        boolean containsKey(Object k) { int h = k.hashCode();
            for (E<K, V> e = table[index(h, table.length)]; e != null; e = e.next) if (e.hash == h && e.key.equals(k)) return true;
            return false; }
        boolean contains(Object v) { if (v == null) throw new NullPointerException();
            for (int i = table.length; i-- > 0; ) for (E<K, V> e = table[i]; e != null; e = e.next) if (e.value.equals(v)) return true;
            return false; }
        @SuppressWarnings("unchecked") void rehash() {
            int oc = table.length; E<K, V>[] old = table;
            int nc = bug("CAP_2X") ? oc << 1 : (oc << 1) + 1;
            if (nc - MAX > 0) { if (oc == MAX) return; nc = MAX; }
            E<K, V>[] nm = (E<K, V>[]) new E[nc]; modCount++;
            threshold = bug("THRESHOLD_THREE_QUARTERS") ? nc * 3 / 4 : (int) Math.min(nc * loadFactor, MAX + 1);
            table = nm;
            for (int i = oc; i-- > 0; )
                for (E<K, V> o = old[i]; o != null; ) { E<K, V> e = o; o = o.next; int j = index(e.hash, nc);
                    if (bug("REHASH_AT_TAIL")) { e.next = null; if (nm[j] == null) nm[j] = e; else { E<K, V> t = nm[j]; while (t.next != null) t = t.next; t.next = e; } }
                    else { e.next = nm[j]; nm[j] = e; } }
        }
        void addEntry(int h, K k, V v, int i) {
            if (bug("REHASH_GT") ? count > threshold : count >= threshold) { rehash(); h = k.hashCode(); i = index(h, table.length); }
            if (bug("TAIL_INSERT") && table[i] != null) { E<K, V> t = table[i]; while (t.next != null) t = t.next; t.next = new E<>(h, k, v, null); }
            else table[i] = new E<>(h, k, v, table[i]);
            count++; modCount++;
        }
        V put(K k, V v) { if (v == null) throw new NullPointerException();
            int h = k.hashCode(), i = index(h, table.length);
            for (E<K, V> e = table[i]; e != null; e = e.next) if (e.hash == h && e.key.equals(k)) { V o = e.value; e.value = v; return o; }
            addEntry(h, k, v, i); return null; }
        V putIfAbsent(K k, V v) { Objects.requireNonNull(v);
            int h = k.hashCode(), i = index(h, table.length);
            for (E<K, V> e = table[i]; e != null; e = e.next) if (e.hash == h && e.key.equals(k)) { V o = e.value; if (o == null || bug("PUTIFABSENT_REPLACES")) e.value = v; return o; }
            addEntry(h, k, v, i); return null; }
        V remove(Object k) { int h = k.hashCode(), i = index(h, table.length);
            for (E<K, V> e = table[i], p = null; e != null; p = e, e = e.next)
                if (e.hash == h && e.key.equals(k)) { if (p != null) p.next = e.next; else table[i] = e.next;
                    modCount++; if (!bug("REMOVE_NO_COUNT")) count--; V o = e.value; e.value = null; return o; }
            return null; }
        void clear() { Arrays.fill(table, null); modCount++; count = 0; }
        List<E<K, V>> order() { List<E<K, V>> l = new ArrayList<>();      // the Enumerator's order: last bucket first, each chain head to tail
            if (bug("ASC_ITERATION")) { for (int i = 0; i < table.length; i++) for (E<K, V> e = table[i]; e != null; e = e.next) l.add(e); }
            else for (int i = table.length; i-- > 0; ) for (E<K, V> e = table[i]; e != null; e = e.next) l.add(e);
            return l; }
        int size() { return count; }
        public String toString() { if (count == 0) return "{}"; StringBuilder sb = new StringBuilder("{");
            List<E<K, V>> l = order(); for (int i = 0; i < l.size(); i++) { if (i > 0) sb.append(", "); E<K, V> e = l.get(i);
                sb.append(e.key == this ? "(this Map)" : e.key.toString()).append('=').append(e.value == this ? "(this Map)" : e.value.toString()); }
            return sb.append('}').toString(); }
        public int hashCode() { int h = 0; if (count == 0 || loadFactor < 0) return h;
            loadFactor = -loadFactor;
            for (E<K, V> e : table) for (; e != null; e = e.next) h += bug("HASH_PLUS") ? e.hash + Objects.hashCode(e.value) : e.hash ^ Objects.hashCode(e.value);
            loadFactor = -loadFactor; return h; }
        void removeIf(java.util.function.Predicate<K> p) {            // what Iterator.remove does for each returned entry
            for (E<K, V> x : order()) if (p.test(x.key)) { int i = index(x.hash, table.length);
                for (E<K, V> e = table[i], q = null; e != null; q = e, e = e.next) if (e == x) { if (q == null) table[i] = e.next; else q.next = e.next; modCount++; count--; break; } } }
    }

    // a key whose hash we choose, equal by id only
    static final class Key { final int id, h; Key(int id, int h) { this.id = id; this.h = h; }
        public int hashCode() { return h; } public boolean equals(Object o) { return o instanceof Key k && k.id == id; } public String toString() { return "k" + id; } }

    static Field TABLE, THRESHOLD;
    static int cap(Hashtable<?, ?> t) throws Exception { return ((Object[]) TABLE.get(t)).length; }
    static int thr(Hashtable<?, ?> t) throws Exception { return THRESHOLD.getInt(t); }

    static final int[] CAPS = {0, 1, 2, 3, 5, 11, 16}; static final float[] LFS = {0.75f, 0.5f, 1.0f, 0.1f, 2.0f, 0.3f};
    static final int[] SPECIAL = {Integer.MIN_VALUE, Integer.MAX_VALUE, -1, 0, 1, 11, 23, 253};
    static PrintWriter DUMP;

    static String err(Throwable e) { return "error: " + e.getClass().getSimpleName(); }
    // one random sequence on both tables; returns the number of steps whose answer or state differs
    static int sequence(Random r, int ops) throws Exception {
        int c = CAPS[r.nextInt(CAPS.length)]; float lf = LFS[r.nextInt(LFS.length)]; int pool = 1 + r.nextInt(40);
        int mode = r.nextInt(4); int[] hs = new int[pool];
        for (int i = 0; i < pool; i++) hs[i] = switch (mode) { case 0 -> i; case 1 -> r.nextInt(5) * 253; case 2 -> r.nextInt(); default -> r.nextInt(4) == 0 ? SPECIAL[r.nextInt(SPECIAL.length)] : r.nextInt(100) - 50; };
        Hashtable<Key, Integer> j = new Hashtable<>(c, lf); MyHashtable<Key, Integer> m = new MyHashtable<>(c, lf);
        if (DUMP != null) { StringBuilder sb = new StringBuilder("S " + c + " " + lf); for (int x : hs) sb.append(' ').append(x); DUMP.println(sb); }
        int bad = 0;
        for (int s = 0; s < ops; s++) {
            int op = r.nextInt(100), id = r.nextInt(pool), v = r.nextInt(7) - 1; Key k = new Key(id, hs[id]); Integer val = v < 0 ? null : v;
            String a, b, line;
            if (op < 40) { line = "put " + id + " " + val; a = res(() -> j.put(k, val)); b = res(() -> m.put(k, val)); }
            else if (op < 50) { line = "get " + id; a = res(() -> j.get(k)); b = res(() -> m.get(k)); }
            else if (op < 65) { line = "remove " + id; a = res(() -> j.remove(k)); b = res(() -> m.remove(k)); }
            else if (op < 75) { line = "putIfAbsent " + id + " " + val; a = res(() -> j.putIfAbsent(k, val)); b = res(() -> m.putIfAbsent(k, val)); }
            else if (op < 82) { line = "containsKey " + id; a = res(() -> j.containsKey(k)); b = res(() -> m.containsKey(k)); }
            else if (op < 89) { line = "contains " + val; a = res(() -> j.contains(val)); b = res(() -> m.contains(val)); }
            else if (op < 97) { int mod = 2 + r.nextInt(3); line = "itrem " + mod;
                a = res(() -> { for (Iterator<Key> it = j.keySet().iterator(); it.hasNext(); ) if (it.next().id % mod == 0) it.remove(); return "ok"; });
                b = res(() -> { m.removeIf(x -> x.id % mod == 0); return "ok"; }); }
            else { line = "clear"; a = res(() -> { j.clear(); return "ok"; }); b = res(() -> { m.clear(); return "ok"; }); }
            String sa = a + " | " + j.size() + " | " + j + " | " + j.hashCode() + " | " + cap(j) + " | " + thr(j);
            String sb = b + " | " + m.size() + " | " + safe(m) + " | " + m.hashCode() + " | " + m.table.length + " | " + m.threshold;
            if (!sa.equals(sb)) bad++;
            if (DUMP != null) DUMP.println(line + " => " + sa);
        }
        return bad;
    }
    static String safe(MyHashtable<Key, Integer> m) { try { return m.toString(); } catch (RuntimeException e) { return err(e); } }
    interface Op { Object go(); }
    static String res(Op o) { try { return String.valueOf(o.go()); } catch (RuntimeException | StackOverflowError e) { return err(e); } }

    static int compare(long seed, int seqs, int ops) throws Exception { Random r = new Random(seed); int bad = 0; for (int i = 0; i < seqs; i++) bad += sequence(r, ops); return bad; }

    static int EQ = 0;
    static final class Same implements Comparable<Same> { final int id; Same(int id) { this.id = id; }
        public int hashCode() { return 42; } public boolean equals(Object o) { EQ++; return o instanceof Same s && s.id == id; }
        public int compareTo(Same o) { return Integer.compare(id, o.id); } }

    public static void main(String[] args) throws Exception {
        TABLE = Hashtable.class.getDeclaredField("table"); TABLE.setAccessible(true);
        THRESHOLD = Hashtable.class.getDeclaredField("threshold"); THRESHOLD.setAccessible(true);
        System.out.println("== 1. Tour on the real Hashtable (JDK " + System.getProperty("java.version") + ") ==");
        Hashtable<Integer, Integer> g = new Hashtable<>(); System.out.println("new Hashtable(): table length " + cap(g) + ", threshold " + thr(g));
        StringBuilder grow = new StringBuilder(); int last = cap(g);
        for (int i = 0; i < 400; i++) { g.put(i, i); if (cap(g) != last) { grow.append("  put #" + (i + 1) + ": " + last + " -> " + cap(g) + " (threshold " + thr(g) + ")\n"); last = cap(g); } }
        System.out.print("growth while putting 0..399:\n" + grow);
        Hashtable<Integer, String> t = new Hashtable<>(); Map<Integer, String> hm = new HashMap<>();
        for (int i = 0; i <= 10; i++) { t.put(i, "v"); hm.put(i, "v"); }
        System.out.println("keys 0..10, Hashtable: " + t.keySet() + "\nkeys 0..10, HashMap:   " + hm.keySet());
        Hashtable<Integer, String> rv = new Hashtable<>(3, 1.0f); for (int k : new int[]{0, 21, 42}) rv.put(k, "v");
        System.out.println("Hashtable(3, 1.0f) after 0, 21, 42 (all in bucket 0): " + rv.keySet() + ", length " + cap(rv));
        rv.put(63, "v"); System.out.println("after put 63 (count 3 >= threshold 3, so rehash first): " + rv.keySet() + ", length " + cap(rv));
        Hashtable<String, String> n = new Hashtable<>(); Map<String, String> nh = new HashMap<>();
        String[] names = {"put(null, v)", "put(k, null)", "get(null)", "containsKey(null)", "contains(null)", "putIfAbsent(k, null)", "getOrDefault(null, d)"};
        Op[] on = {() -> n.put(null, "v"), () -> n.put("k", null), () -> n.get(null), () -> n.containsKey(null), () -> n.contains(null), () -> n.putIfAbsent("k", null), () -> n.getOrDefault(null, "d")};
        Op[] oh = {() -> nh.put(null, "v"), () -> nh.put("k", null), () -> nh.get(null), () -> nh.containsKey(null), () -> nh.containsValue(null), () -> nh.putIfAbsent("k", null), () -> nh.getOrDefault(null, "d")};
        System.out.println("nulls:              Hashtable            | HashMap");
        for (int i = 0; i < names.length; i++) System.out.printf("  %-22s %-20s | %s%n", names[i], res(on[i]), res(oh[i]));
        for (int h : new int[]{-1, Integer.MIN_VALUE, -12345})
            System.out.println("hash " + h + ": (h & 0x7FFFFFFF) % 11 = " + ((h & 0x7FFFFFFF) % 11) + ", Math.abs(h) % 11 = " + (Math.abs(h) % 11) + ", h % 11 = " + (h % 11));
        Hashtable<String, Object> self = new Hashtable<>(); self.put("me", self);
        System.out.println("self as value: toString " + self + ", hashCode " + self.hashCode() + " (= \"me\".hashCode() ^ 0 = " + ("me".hashCode() ^ 0) + ")");
        Map<String, Object> selfM = new HashMap<>(); selfM.put("me", selfM);
        System.out.println("same with HashMap: toString " + selfM + ", hashCode " + res(() -> selfM.hashCode()));
        Hashtable<Integer, String> en = new Hashtable<>(); for (int i = 0; i < 6; i++) en.put(i, "v");
        Enumeration<Integer> ke = en.keys(); StringBuilder seen = new StringBuilder(); seen.append(ke.nextElement()).append(' ');
        en.put(99, "new"); while (ke.hasMoreElements()) seen.append(ke.nextElement()).append(' ');
        System.out.println("keys() Enumeration, put(99) after the first key: no exception, saw " + seen.toString().trim());
        Iterator<Integer> it = en.keySet().iterator(); it.next(); en.put(5, "changed");
        System.out.println("Iterator, put of an EXISTING key mid-way: next() gives " + res(it::next));
        it = en.keySet().iterator(); it.next(); en.put(100, "new"); System.out.println("Iterator, put of a NEW key mid-way: next() gives " + res(it::next));
        Hashtable<Integer, String> er = new Hashtable<>(); for (int i = 0; i < 8; i++) er.put(i, "v");
        Enumeration<Integer> e2 = er.keys(); StringBuilder s2 = new StringBuilder(); for (int i = 0; i < 3; i++) s2.append(e2.nextElement()).append(' ');
        er.put(100, "v"); while (e2.hasMoreElements()) s2.append(e2.nextElement()).append(' ');
        System.out.println("keys 0..7 (length 11), Enumeration reads 3, then put(100) rehashes to " + cap(er) + ": saw " + s2.toString().trim() + " (now " + er.keySet() + ")");
        Map<Integer, Integer> src = new HashMap<>(); for (int i = 0; i < 30; i++) src.put(i, i);
        System.out.println("new Hashtable(map of 30): length " + cap(new Hashtable<>(src)) + " = max(2 x 30, 11); of 3: " + cap(new Hashtable<>(Map.of(1, 1, 2, 2, 3, 3))));
        Hashtable<Same, Integer> ch = new Hashtable<>(); EQ = 0; for (int i = 0; i < 2000; i++) ch.put(new Same(i), i); int eqT = EQ;
        Map<Same, Integer> cm = new HashMap<>(); EQ = 0; for (int i = 0; i < 2000; i++) cm.put(new Same(i), i);
        System.out.println("2,000 keys, all hash 42: equals calls while putting: Hashtable " + eqT + " (= 2000 x 1999 / 2), HashMap " + EQ + " (its bins become trees)");
        System.out.println("Properties is a Hashtable: " + (new Properties() instanceof Hashtable) + "; Hashtable is a Dictionary: " + (new Hashtable<>() instanceof Dictionary));

        System.out.println("\n== 2. MyHashtable = JDK on random sequences ==");
        int bad = compare(13100, 2000, 60);
        System.out.println("2,000 sequences x 60 steps = 120,000 steps (each step: answer, size, toString, hashCode, table length, threshold): differ " + bad);
        System.out.println("\n== 3. Planted bugs (300 sequences each) ==");
        String[] bugs = {"ABS_NOT_MASK", "CAP_2X", "THRESHOLD_THREE_QUARTERS", "REHASH_AT_TAIL", "REHASH_GT", "TAIL_INSERT", "PUTIFABSENT_REPLACES", "REMOVE_NO_COUNT", "ASC_ITERATION", "HASH_PLUS"};
        int caught = 0;
        for (String b : bugs) { BUG = b; int k = compare(7, 300, 60); BUG = ""; caught += k > 0 ? 1 : 0; System.out.printf("  %-25s steps that differ: %,d%n", b, k); }
        System.out.println("caught " + caught + " of " + bugs.length);
        if (args.length > 0) { try (PrintWriter w = new PrintWriter(args[0], StandardCharsets.UTF_8)) { DUMP = w; compare(99, 1000, 60); } DUMP = null; System.out.println("dumped 1,000 sequences to " + args[0]); }
    }
}
```

Real output (JDK 21):

```text
== 1. Tour on the real Hashtable (JDK 21.0.13.1) ==
new Hashtable(): table length 11, threshold 8
growth while putting 0..399:
  put #9: 11 -> 23 (threshold 17)
  put #18: 23 -> 47 (threshold 35)
  put #36: 47 -> 95 (threshold 71)
  put #72: 95 -> 191 (threshold 143)
  put #144: 191 -> 383 (threshold 287)
  put #288: 383 -> 767 (threshold 575)
keys 0..10, Hashtable: [10, 9, 8, 7, 6, 5, 4, 3, 2, 1, 0]
keys 0..10, HashMap:   [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10]
Hashtable(3, 1.0f) after 0, 21, 42 (all in bucket 0): [42, 21, 0], length 3
after put 63 (count 3 >= threshold 3, so rehash first): [63, 0, 21, 42], length 7
nulls:              Hashtable            | HashMap
  put(null, v)           error: NullPointerException | null
  put(k, null)           error: NullPointerException | null
  get(null)              error: NullPointerException | v
  containsKey(null)      error: NullPointerException | true
  contains(null)         error: NullPointerException | true
  putIfAbsent(k, null)   error: NullPointerException | null
  getOrDefault(null, d)  error: NullPointerException | v
hash -1: (h & 0x7FFFFFFF) % 11 = 1, Math.abs(h) % 11 = 1, h % 11 = -1
hash -2147483648: (h & 0x7FFFFFFF) % 11 = 0, Math.abs(h) % 11 = -2, h % 11 = -2
hash -12345: (h & 0x7FFFFFFF) % 11 = 10, Math.abs(h) % 11 = 3, h % 11 = -3
self as value: toString {me=(this Map)}, hashCode 3480 (= "me".hashCode() ^ 0 = 3480)
same with HashMap: toString {me=(this Map)}, hashCode error: StackOverflowError
keys() Enumeration, put(99) after the first key: no exception, saw 5 4 3 2 1 99 0
Iterator, put of an EXISTING key mid-way: next() gives 4
Iterator, put of a NEW key mid-way: next() gives error: ConcurrentModificationException
keys 0..7 (length 11), Enumeration reads 3, then put(100) rehashes to 23: saw 7 6 5 4 3 2 1 0 (now [100, 7, 6, 5, 4, 3, 2, 1, 0])
new Hashtable(map of 30): length 60 = max(2 x 30, 11); of 3: 11
2,000 keys, all hash 42: equals calls while putting: Hashtable 1999000 (= 2000 x 1999 / 2), HashMap 34937 (its bins become trees)
Properties is a Hashtable: true; Hashtable is a Dictionary: true

== 2. MyHashtable = JDK on random sequences ==
2,000 sequences x 60 steps = 120,000 steps (each step: answer, size, toString, hashCode, table length, threshold): differ 0

== 3. Planted bugs (300 sequences each) ==
  ABS_NOT_MASK              steps that differ: 4,549
  CAP_2X                    steps that differ: 12,916
  THRESHOLD_THREE_QUARTERS  steps that differ: 10,707
  REHASH_AT_TAIL            steps that differ: 1,767
  REHASH_GT                 steps that differ: 5,658
  TAIL_INSERT               steps that differ: 6,249
  PUTIFABSENT_REPLACES      steps that differ: 2,095
  REMOVE_NO_COUNT           steps that differ: 6,746
  ASC_ITERATION             steps that differ: 11,742
  HASH_PLUS                 steps that differ: 13,028
caught 10 of 10
```

**What the output shows:**
- **The tour:** a new table has length 11 and threshold 8, and grows at puts #9, #18, #36, #72, #144, #288 to 23, 47, 95, 191, 383, 767. Keys 0..10 come out backwards, `HashMap` forwards. The 3-slot dry run of Section 1.3: `[42, 21, 0]`, then `[63, 0, 21, 42]` after the rehash.
- **Nulls:** every null key or value throws in `Hashtable` and is fine in `HashMap` (its `get(null)` found the `"v"` stored by its own `put(null, "v")` one line up).
- **Negative hashes:** the mask gives 1, 0 and 10; `h % 11` gives negative indexes, and `Math.abs(MIN_VALUE) % 11` is −2.
- **Self-reference:** `Hashtable.hashCode` survives (3480), `HashMap.hashCode` overflows the stack.
- **Iteration under changes:** the `Enumeration` saw the new key 99 (it went to bucket 0, not yet visited) without any exception; the `Iterator` was fine with a replaced value and threw for a new key; the `Enumeration` across a rehash saw 4, 3, 2, 1, 0 from the old array and missed 100.
- **Collisions:** 1,999,000 `equals` calls vs 34,937 in `HashMap`.
- **Section 2:** 120,000 steps, 0 differ, including the private length and threshold. **Section 3:** each planted bug is caught. The weakest, `REHASH_AT_TAIL` (1,767 steps), needs two keys that share a bucket both before and after a rehash; `PUTIFABSENT_REPLACES` (2,095) needs `putIfAbsent` on a present key with a different value.

**The independent check** (`xcheck.py`, run on the dump of `java … HtLab dump.txt`):

```python
# independent check of HtLab's dump: a Python model of Hashtable (buckets as Python lists, head of chain = position 0)
import sys, struct
MAX = 2**31 - 1 - 8
def f32(x): return struct.unpack('f', struct.pack('f', x))[0]
def i32(x): x &= 0xffffffff; return x - (1 << 32) if x >> 31 else x
class HT:
    def __init__(s, cap, lf):
        s.lf = f32(lf); cap = cap or 1; s.b = [[] for _ in range(cap)]; s.n = 0; s.thr = int(min(f32(cap * s.lf), float(MAX + 1)))
    def idx(s, h, n): return (h & 0x7FFFFFFF) % n
    def find(s, k):
        for e in s.b[s.idx(H[k], len(s.b))]:
            if e[0] == k: return e
    def rehash(s):
        nc = 2 * len(s.b) + 1; nb = [[] for _ in range(nc)]
        for chain in reversed(s.b):
            for e in chain: nb[s.idx(H[e[0]], nc)].insert(0, e)
        s.b = nb; s.thr = int(min(f32(nc * s.lf), float(MAX + 1)))
    def add(s, k, v):
        if s.n >= s.thr: s.rehash()
        s.b[s.idx(H[k], len(s.b))].insert(0, [k, v]); s.n += 1
    def order(s): return [e for chain in reversed(s.b) for e in chain]
    def text(s): return '{' + ', '.join(f'k{k}={v}' for k, v in s.order()) + '}'
    def hcode(s): return i32(sum(H[k] ^ v for k, v in s.order()))
NPE = 'error: NullPointerException'
def step(t, op, a):
    if op == 'put':
        if a[1] == 'null': return NPE
        e = t.find(int(a[0])); v = int(a[1])
        if e: o = e[1]; e[1] = v; return str(o)
        t.add(int(a[0]), v); return 'null'
    if op == 'putIfAbsent':
        if a[1] == 'null': return NPE
        e = t.find(int(a[0]))
        if e: return str(e[1])
        t.add(int(a[0]), int(a[1])); return 'null'
    if op == 'get': e = t.find(int(a[0])); return str(e[1]) if e else 'null'
    if op == 'containsKey': return 'true' if t.find(int(a[0])) else 'false'
    if op == 'contains':
        if a[0] == 'null': return NPE
        return 'true' if any(v == int(a[0]) for _, v in t.order()) else 'false'
    if op == 'remove':
        k = int(a[0]); ch = t.b[t.idx(H[k], len(t.b))]
        for i, e in enumerate(ch):
            if e[0] == k: del ch[i]; t.n -= 1; return str(e[1])
        return 'null'
    if op == 'itrem':
        m = int(a[0])
        for ch in t.b: ch[:] = [e for e in ch if e[0] % m]
        t.n = sum(map(len, t.b)); return 'ok'
    if op == 'clear': t.b = [[] for _ in t.b]; t.n = 0; return 'ok'
seqs = steps = bad = 0; ex = []
for line in open(sys.argv[1], encoding='utf-8'):
    line = line.rstrip('\n')
    if line.startswith('S '):
        p = line.split(); t = HT(int(p[1]), float(p[2])); H = list(map(int, p[3:])); seqs += 1; continue
    lhs, rhs = line.split(' => '); op, *a = lhs.split()
    r = step(t, op, a); mine = f'{r} | {t.n} | {t.text()} | {t.hcode()} | {len(t.b)} | {t.thr}'
    steps += 1
    if mine != rhs: bad += 1; ex.append((line, mine))
print(f'sequences {seqs:,}, steps {steps:,}; the Python model differs from the JDK on {bad} steps')
for l, m in ex[:3]: print('  JDK ', l[:150], '\n  mine', m[:150])
if len(sys.argv) > 2:   # test of the test: change 100 random JDK answers in a copy and count how many the model flags
    import random; R = random.Random(5); L = open(sys.argv[1]).read().split('\n'); ops = [i for i, l in enumerate(L) if ' => ' in l]
    for i in R.sample(ops, 100): l, r = L[i].split(' => '); f = r.split(' | '); f[1] = str(int(f[1]) + 1); L[i] = l + ' => ' + ' | '.join(f)
    open(sys.argv[2], 'w').write('\n'.join(L))
```

```text
sequences 1,000, steps 60,000; the Python model differs from the JDK on 0 steps
sequences 1,000, steps 60,000; the Python model differs from the JDK on 100 steps
```

## 4. Timed: what each call costs
The second of two rounds, 3 runs (nanoseconds per call; times vary by machine and run):

| What | Run 1 | Run 2 | Run 3 |
|---|---|---|---|
| one thread, put + get, `Hashtable` | 20.0 | 19.9 | 24.3 |
| one thread, put + get, `HashMap` | 7.1 | 7.6 | 10.5 |
| one thread, put + get, `Collections.synchronizedMap(new HashMap<>())` | 20.0 | 20.8 | 20.4 |
| one thread, put + get, `ConcurrentHashMap` | 20.8 | 18.0 | 17.1 |
| 4 threads reading, `Hashtable` (wall clock per get) | 96.2 | 136.8 | 104.6 |
| 4 threads reading, `synchronizedMap` | 120.4 | 135.1 | 139.9 |
| 4 threads reading, `ConcurrentHashMap` | 3.0 | 3.9 | 2.3 |
| lost increments of 400,000, `put(k, get(k) + 1)` | 245,119 | 256,505 | 244,630 |
| lost increments of 400,000, `merge(k, 1, Integer::sum)` | 0 | 0 | 0 |

- **On one thread** the lock roughly triples the cost versus `HashMap`; `Hashtable` and `synchronizedMap` cost the same (both are "a `HashMap`-like table behind one lock").
- **With 4 readers** the single lock makes `Hashtable` about **30–50 times** slower than `ConcurrentHashMap`, whose `get` takes no lock at all.
- **The lost updates** are the real lesson: thread-safe methods don't make a thread-safe program. Use one atomic call (`merge`, `compute`, `putIfAbsent`) or hold the lock yourself.

```java
import java.util.*; import java.util.concurrent.*;

public class HtTimed {                                  // timings vary by machine and run; java HtTimed.java
    static long sink;
    static double oneThread(Map<Integer, Integer> m) {            // 1,000,000 puts then 1,000,000 gets over 10,000 keys, ns per call
        long t = System.nanoTime();
        for (int i = 0; i < 1_000_000; i++) m.put(i % 10_000, i);
        for (int i = 0; i < 1_000_000; i++) sink += m.get(i % 10_000);
        return (System.nanoTime() - t) / 2_000_000.0;
    }
    static double fourThreads(Map<Integer, Integer> m) throws Exception {   // 4 threads x 1,000,000 gets, wall-clock ns per get
        for (int i = 0; i < 10_000; i++) m.put(i, i);
        ExecutorService ex = Executors.newFixedThreadPool(4); long t = System.nanoTime(); List<Future<Long>> fs = new ArrayList<>();
        for (int k = 0; k < 4; k++) fs.add(ex.submit(() -> { long s = 0; for (int i = 0; i < 1_000_000; i++) s += m.get(i % 10_000); return s; }));
        for (Future<Long> f : fs) sink += f.get(); double r = (System.nanoTime() - t) / 4_000_000.0; ex.shutdown(); return r;
    }
    static int lost(Map<String, Integer> m, boolean atomic) throws Exception {  // 4 threads x 100,000 increments of one counter
        m.put("hits", 0); ExecutorService ex = Executors.newFixedThreadPool(4); List<Future<?>> fs = new ArrayList<>();
        for (int k = 0; k < 4; k++) fs.add(ex.submit(() -> { for (int i = 0; i < 100_000; i++)
            if (atomic) m.merge("hits", 1, Integer::sum); else m.put("hits", m.get("hits") + 1); }));
        for (Future<?> f : fs) f.get(); ex.shutdown(); return 400_000 - m.get("hits");
    }
    public static void main(String[] a) throws Exception {
        for (int round = 1; round <= 2; round++) {
            String r = String.format("round %d: one thread put+get ns: Hashtable %.1f, HashMap %.1f, synchronizedMap %.1f, ConcurrentHashMap %.1f%n",
                round, oneThread(new Hashtable<>()), oneThread(new HashMap<>()), oneThread(Collections.synchronizedMap(new HashMap<>())), oneThread(new ConcurrentHashMap<>()));
            r += String.format("round %d: 4 threads get ns: Hashtable %.1f, synchronizedMap %.1f, ConcurrentHashMap %.1f%n",
                round, fourThreads(new Hashtable<>()), fourThreads(Collections.synchronizedMap(new HashMap<>())), fourThreads(new ConcurrentHashMap<>()));
            r += String.format("round %d: lost increments of 400,000: Hashtable get-then-put %,d, Hashtable merge %,d%n", round, lost(new Hashtable<>(), false), lost(new Hashtable<>(), true));
            if (round == 2) System.out.print(r);
        }
    }
}
```

## 5. Patterns in production practice
- **New code: don't use `Hashtable`.** One thread: `HashMap`. Shared between threads: `ConcurrentHashMap`. A sorted map: `TreeMap` / `ConcurrentSkipListMap`.
- **Where you still meet it:** `java.util.Properties` extends `Hashtable<Object, Object>` (Backend Day 112, and `HtLab` checks `instanceof`); old APIs that take a `Hashtable` for their settings (JNDI's `InitialContext(Hashtable<?,?> env)`, Swing's `UIDefaults`; from memory); and old code written before 1998.
- **Migrating `Hashtable` → `HashMap`/`ConcurrentHashMap`, check these:** (1) iteration and `toString` order changes (tests that compare printed maps break); (2) `HashMap` accepts `null`, so code that relied on the `NullPointerException` to catch bugs goes quiet (`ConcurrentHashMap` still refuses nulls); (3) code that loops over `keys()` while another thread writes now gets `ConcurrentModificationException` from `HashMap` iterators; (4) `synchronized (table)` blocks around compound actions lose their meaning with `ConcurrentHashMap` (it doesn't use that lock): rewrite them with `compute`/`merge`.
- **Compound actions on a shared map** (count, cache-fill, check-then-put) must be a single call: `merge`, `compute`, `computeIfAbsent`, `putIfAbsent`. Section 4 shows the difference: 0 vs about 250,000 lost.
- **Keys with poor `hashCode`s** hurt `Hashtable` more than `HashMap` because chains never become trees: one bad key class can make a lookup O(n). Make keys immutable, with a good `hashCode`.

## 6. Java built-ins used today, explained
- **`Hashtable(int, float)`, `put`, `get`, `remove`, `putIfAbsent`, `contains`/`containsValue`, `containsKey`, `clear`, `keys()`, `elements()`, `keySet()`:** as rebuilt above; all `synchronized`.
- **`Enumeration<E>`:** `hasMoreElements()`, `nextElement()`; since Java 9 also `asIterator()` (from memory).
- **`Collections.synchronizedMap(m)`:** wraps any map; each method locks a mutex (the wrapper itself by default, from memory). Iterating still needs `synchronized (wrapper) { … }`, as its documentation says.
- **`ConcurrentHashMap`:** the modern shared map (Day 79): lock-free reads, locks per bin for writes, nulls refused.
- **`Map.merge(k, v, f)`:** put `v` if absent, else put `f(old, v)`; one call, so atomic in `Hashtable` and `ConcurrentHashMap`.
- **`Objects.hashCode(o)`:** `o == null ? 0 : o.hashCode()`, used by `Entry.hashCode`.
- **`Math.abs(int)`:** `Math.abs(Integer.MIN_VALUE)` is `Integer.MIN_VALUE` (negative); the reason for the mask.
- **`Field.setAccessible(true)` with `--add-opens java.base/java.util=ALL-UNNAMED`:** reads a JDK class's private field; only for experiments like this one, never in production.

## 7. Common mistakes
- **"`Hashtable` is thread-safe, so my code is."** Each call is; your sequence of calls isn't (Section 4: about 250,000 lost increments).
- **Using `Math.abs(hash) % n` in your own hash table:** it fails for `Integer.MIN_VALUE`; use `(h & 0x7FFFFFFF) % n` or `Math.floorMod(h, n)`.
- **Expecting insertion order or sorted order** from `Hashtable.toString()` or its iteration: it is "last bucket first, newest first in each chain" and changes after every rehash.
- **Looping over `keys()` and modifying the table** "because Enumeration doesn't throw": it may skip keys or see one twice (Section 3 missed 100).
- **Thinking an `Iterator` throws on any change:** replacing a value is allowed; and `hasNext()` never throws, only `next()`.
- **Putting `null` to mean "no value":** `NullPointerException`, also from `putIfAbsent(k, null)` and `contains(null)`.
- **Expecting `remove`/`clear` to free the array:** the length never shrinks; build a new table instead.
- **A mutable key** whose `hashCode` changes after `put`: the entry stays at the old index with the old stored hash and can't be found again.

## 8. Every-corner checklist
- [ ] Default length 11, threshold 8; the 9th new key rehashes to 23 (threshold 17).
- [ ] Growth is `2n + 1`; threshold `(int) min(length × lf as float, MAX_ARRAY_SIZE + 1)`.
- [ ] The rehash check is `count >= threshold`, **before** adding, then the index is recomputed.
- [ ] Index `(hash & 0x7FFFFFFF) % length`: `MIN_VALUE` → 0, −1 → 2147483647 % length.
- [ ] New entries go to the head; a rehash reverses keys that stay together.
- [ ] Iteration: last bucket down, each chain head to tail.
- [ ] Null key: `NullPointerException` from `key.hashCode()`; null value: explicit check (also in `putIfAbsent`, `contains`, `Entry.setValue`).
- [ ] Replacing a value: no `modCount` change, no growth.
- [ ] `Enumeration`: no fail-fast, no remove, keeps the old array. `Iterator`: fail-fast in `next()`, supports `remove()`.
- [ ] `hashCode` = Σ (keyHash ^ valueHash) with overflow; self-reference guarded by a negative load factor; `toString` prints `(this Map)`.
- [ ] `Hashtable(Map)` length `max(2n, 11)`; length 0 → 1; negative length or load ≤ 0 / NaN → `IllegalArgumentException`.
- [ ] No treeification: n colliding keys cost n(n−1)/2 `equals` calls to insert.
- [ ] The array never shrinks.

## 9. Interview questions with answers
1. **Hashtable vs HashMap?** `Hashtable`: every method synchronized, no nulls, length 11 growing 2n + 1, `%` index, no trees, `Enumeration`s, extends `Dictionary`. `HashMap`: unsynchronized, one null key and null values, power-of-two lengths with `&` and hash spreading, trees for long bins.
2. **Why no null keys or values?** The key's `hashCode()` and `equals()` are called directly, so a null key throws; a null value is refused explicitly, so `get` returning `null` always means "absent" (no `containsKey` needed). The original reason is from memory: it predates the `Map` contract.
3. **Is Hashtable thread-safe?** Each method is atomic and visible to other threads; compound actions aren't. Use `merge`/`compute` or lock the table yourself; better, use `ConcurrentHashMap`.
4. **Why 11 and 2n + 1?** `%` with an odd (often prime) length uses all bits of the hash, so poor hashes like multiples of 16 still spread; it costs a division. (The "prime" reason is the usual explanation, from memory.)
5. **What happens on rehash?** A new array of 2n + 1; entries are moved (not copied) using their stored hash, last old bucket first, each pushed onto the head of its new chain, so keys that stay together are reversed.
6. **What is fail-fast, and is Hashtable's?** Its iterators are (checked in `next()`); its `Enumeration`s aren't. Fail-fast is best-effort, used to find bugs, not to make code correct.
7. **Why does iteration print 10, 9, …, 0?** The enumerator starts at the last bucket and walks down; small integer keys are their own index.
8. **How does Hashtable.hashCode avoid infinite recursion when it contains itself?** It flips `loadFactor` negative during the sum; a re-entrant call sees it and returns 0.
9. **Hashtable vs Collections.synchronizedMap(new HashMap<>())?** Both one lock per call; the wrapper accepts nulls, keeps `HashMap`'s order and trees, and locks the wrapper object.
10. **When would you still use Hashtable?** Only when an API demands one (`Properties`, JNDI's environment); otherwise never.

## 10. Scenario-based questions
1. **A legacy test compares `config.toString()` with `"{b=2, a=1}"` and breaks after you switch `Hashtable` to `HashMap`.** The order came from the bucket layout, not from the data. Fix the test to compare maps (`assertEquals(Map.of(...), config)`), not strings.
2. **A request counter in a shared `Hashtable` is lower than the access log.** `counts.put(k, counts.get(k) + 1)` loses updates between the two calls. Use `counts.merge(k, 1, Integer::sum)` (atomic in `Hashtable` too), or a `ConcurrentHashMap<String, LongAdder>` (Day 86).
3. **A cache thread loops over `cache.keys()` while request threads add entries; sometimes an entry is never expired.** The `Enumeration` isn't fail-fast and keeps walking the old array after a rehash, so new or moved keys can be missed. Take a snapshot under the lock (`synchronized (cache) { keys = new ArrayList<>(cache.keySet()); }`) or move to `ConcurrentHashMap`, whose iterators are weakly consistent but never skip keys that were there the whole time (from memory, the documented guarantee).
4. **After migrating to `HashMap`, a bug report says "a null customer id was saved silently".** `Hashtable` used to throw. Add `Objects.requireNonNull` at the boundary, or use `ConcurrentHashMap`, which also refuses nulls.
5. **A `Hashtable` with keys of class `OrderId` is slow after a release that changed `hashCode()` to return the region code (8 values).** Every key is in one of 8 chains, and chains never become trees: each lookup walks thousands of entries. Fix the hash (use all fields: `Objects.hash(region, number)`).

## 11. Practice tasks and quick revision
**Practice:** [12 problems](day-131-practice-problems.md): the bucket index, growth with the `float` threshold, the iteration order, the rehash reversal, `put`/`putIfAbsent`/`remove` answers, the map `hashCode`, `contains` cost, `equals` calls in a chain, fail-fast or not, the copy constructor's order, `HashMap` vs `Hashtable` buckets, and what an `Enumeration` sees across a rehash.

**Related days:** `HashMap` in [Backend Day 76](day-76-how-hashmap-works-inside.md); `ConcurrentHashMap` in [Backend Day 79](day-79-how-concurrenthashmap-works-inside.md); `LinkedHashMap` (the order you can rely on) in [Backend Day 80](day-80-how-linkedhashmap-works-inside.md); `Properties` (a `Hashtable` underneath) in [Backend Day 112](day-112-how-java-util-properties-works-inside.md); `LongAdder` in [Backend Day 86](day-86-how-longadder-and-longaccumulator-work-inside.md).

**Quick revision:**
- Array of chains; index `(h & 0x7FFFFFFF) % length`; length 11 → 2n + 1 at `count >= (int)(length × 0.75f)`, checked before adding.
- Head insertion; rehash reverses; iteration from the last bucket down.
- No nulls; every method synchronized; compound actions still race; `merge` doesn't.
- `Iterator` fail-fast (new keys only, in `next()`); `Enumeration` not, and reads the old array.
- `hashCode` guarded by a negative load factor; no trees; never shrinks.

**Revision plan:**
1. Today: predict the order of keys 0, 11, 22, 33 in `new Hashtable<>()` on paper, then run it.
2. Tomorrow: rewrite `MyHashtable.rehash` from memory and compare with Section 1.3.
3. In 3 days: practice problems P04, P09 and P12 again.
4. Re-read the Every-corner checklist and add any trap you fell into to the weak spots.
5. Next morning: the day's flashcards.
