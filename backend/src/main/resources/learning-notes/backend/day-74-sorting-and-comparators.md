# Backend Day 74: Sorting and Comparators in Java (what `List.sort` and `Arrays.sort` really do: TimSort for objects, which is stable and adaptive, and a dual-pivot quicksort for primitives; why a stable sort lets you sort by one key and then another; why `(a, b) -> a - b` is a bug: it left 87 of 100 random arrays out of order and made the other 13 throw; "Comparison method violates its general contract!" and the comparators that cause it; comparators that aren't consistent with `equals` (a `TreeSet` that drops "apple", and `BigDecimal` 2.0 vs 2.00); nulls; why `.reversed()` at the end of a chain reverses every key; text order: `compareTo`, case-insensitive, `Collator`, and natural order for file names; changing a key inside a `TreeSet`; how many comparisons TimSort makes (99,999 for 100,000 sorted elements, 1,534,978 for random ones); and, timed, sorting 1,000,000 ints, `Integer`s and records)

**Goal:**
- Sort correctly: pick a comparator that obeys the contract, is consistent with `equals` where it matters, handles nulls and text the way users expect, and sorts by several keys without surprises.
- Know what the JDK's sorts do and cost, so you can say why sorting `Integer[]` is slower than `int[]`, why already-sorted input is fast, and when you don't need to sort at all (the top k).
- Ready for: "Is `Collections.sort` stable?", "What's wrong with `return a - b`?", "What does 'Comparison method violates its general contract' mean?", "Why did my `TreeSet` lose an element?", "How do you sort by department, then salary descending?", "How do you sort file names like a human?", "How do you find the 10 largest of a billion values?".

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux (x86_64) on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- `SortLab` printed the same output on 6 runs (md5 `18b88136`), and the pasted output is a 7th. Every input comes from a fixed list or a seeded `Random`, and the comparison counts come from a counting comparator wrapped around the real one.
- `SortBench` runs each case 5 times per round and prints the median of the second round; its times are ranges over 7 runs (6 before the build plus the one pasted).
- What I say about the JDK's internals (TimSort's runs and galloping, the dual-pivot quicksort for primitives, `parallelSort`'s merge, the minimum run lengths) is as I know it from the OpenJDK source and documentation, not something these programs show, except where a count or an output does.
- **What I changed after a run:**
  - The stability demo's first data happened to come out in the same order from my unstable selection sort, so it showed nothing; I reordered the employees so the selection sort's swap visibly moves one past another.
  - The `TreeSet` demo first changed the key of the element at the tree's root, so lookups still found it (they start at the root). It now changes a leaf, and the lookup fails as it does in real bugs.
- **What the runs showed:**
  - **Subtraction comparators:** `MIN_VALUE - 1` overflows to `MAX_VALUE`. Sorting with `a - b` left 87 of 100 random arrays out of order; the other 13 threw.
  - **Broken contracts:** a comparator that answers at random made 61 of 100 sorts throw "Comparison method violates its general contract!". A rock-paper-scissors order (not transitive) made all 100 throw.
  - **Comparisons:** 100,000 random `Integer`s took 1,534,978 comparisons (n log₂ n is 1,660,964); already-sorted took 99,999, reversed 100,038, and sorted-plus-100-random 102,477.
  - **Timed (1,000,000 elements):** `int[]` 65.1–67.5 ms, `parallelSort` 14.7–17.6 ms, `Integer[]` 235.9–276.5 ms, already-sorted `Integer[]` 3.4–7.0 ms; records by a `comparing().thenComparing()` chain 533.2–619.8 ms against 339.7–383.4 ms hand-written; the 10 smallest with a heap 1.1–1.5 ms.
- It builds on backend [Day 51](day-51-collections-and-streams.md) (collections and `Comparator.comparing`), [Day 56](day-56-strings-in-depth.md) (strings), [Day 42](day-42-money-bigdecimal-rounding.md) (`BigDecimal`) and [Day 72](day-72-floating-point-in-java.md) (NaN and `-0.0`).

---

## 1. Simple explanation
> **In one line:** a sort only ever asks "which of these two comes first?", so everything depends on a comparator that answers consistently, and the JDK's sort for objects keeps equal elements in their original order.
>
> **Picture:** a librarian shelving books who can only hold two at a time and ask a rule which goes left; if the rule contradicts itself, the shelf ends up wrong or the librarian gives up.

A comparator returns a negative number, zero or a positive number for "a first", "tie" and "b first". The sort trusts it completely: it never checks the answers against each other unless it happens to notice a contradiction. If the rule is consistent (a total order), the result is sorted. If it isn't, you get a wrong order silently, or, when TimSort's bookkeeping catches the contradiction, an `IllegalArgumentException`.

For objects (`List.sort`, `Collections.sort`, `Arrays.sort(Object[])`), Java uses **TimSort**: it finds runs that are already in order, extends short ones with insertion sort, and merges them. It is **stable** (equal elements keep their order) and **adaptive** (sorted input costs about n comparisons). For primitives (`int[]`, `double[]`) it uses a **dual-pivot quicksort**, as I know it, where stability doesn't matter because equal ints are indistinguishable.

## 2. Key definitions
> **In one line:** the vocabulary of sorting.
>
> **Picture:** the labels on the librarian's rule card.

- **Comparator:** `compare(a, b)` < 0 if a comes first, 0 for a tie, > 0 if b comes first. **Comparable:** the class's own natural order (`compareTo`).
- **The contract:** antisymmetric (`sgn(compare(a, b)) == -sgn(compare(b, a))`), transitive (a < b and b < c imply a < c), and ties are consistent (if a ties b, a and b compare the same way with everything else).
- **Consistent with equals:** `compare(a, b) == 0` exactly when `a.equals(b)`. Sorted sets and maps use the comparator, not `equals`, to decide duplicates.
- **Stable sort:** equal elements stay in their input order.
- **Run:** a stretch of input already in order (ascending, or strictly descending, which TimSort reverses).
- **Total order:** every pair is comparable and the contract holds; `Double.compare` gives one for doubles (−0.0 before 0.0, NaN last).
- **Collation:** language-aware text order (accents and case as a dictionary would treat them): `java.text.Collator`.
- **Natural order (for humans):** digits compared as numbers, so `file2` before `file10`.

## 3. The program: what Java's sorts and comparators do
> **In one line:** every rule above, printed by real code.
>
> **Picture:** the librarian shelving test books, one rule at a time.

```java
import java.math.BigDecimal;
import java.text.Collator;
import java.util.*;

public class SortLab {                                                          // what Java's sorts and comparators really do: stability, contracts, consistency with equals, nulls, text order
    record Emp(String name, String dept, int salary) { public String toString() { return name + "/" + dept + "/" + salary; } }
    static final class Counter<T> implements Comparator<T> { final Comparator<T> c; long n; Counter(Comparator<T> c) { this.c = c; } public int compare(T a, T b) { n++; return c.compare(a, b); } }
    static <T> List<T> selectionSorted(List<T> in, Comparator<T> c) {           // a textbook selection sort: correct order, but not stable
        List<T> a = new ArrayList<>(in);
        for (int i = 0; i < a.size(); i++) { int m = i; for (int j = i + 1; j < a.size(); j++) if (c.compare(a.get(j), a.get(m)) < 0) m = j; Collections.swap(a, i, m); }
        return a;
    }
    static int natural(String a, String b) {                                    // "file2" before "file10": compare digit runs as numbers
        int i = 0, j = 0;
        while (i < a.length() && j < b.length()) {
            char x = a.charAt(i), y = b.charAt(j);
            if (Character.isDigit(x) && Character.isDigit(y)) {
                int si = i, sj = j; while (i < a.length() && Character.isDigit(a.charAt(i))) i++; while (j < b.length() && Character.isDigit(b.charAt(j))) j++;
                String p = a.substring(si, i).replaceFirst("^0+(?=.)", ""), q = b.substring(sj, j).replaceFirst("^0+(?=.)", "");
                int c = p.length() != q.length() ? Integer.compare(p.length(), q.length()) : p.compareTo(q); if (c != 0) return c;
            } else { if (x != y) return Character.compare(x, y); i++; j++; }
        }
        return Integer.compare(a.length() - i, b.length() - j);
    }
    static final class Box { int key; Box(int k) { key = k; } }
    public static void main(String[] args) {
        List<Emp> emps = List.of(new Emp("Esha", "ops", 70), new Emp("Asha", "ops", 70), new Emp("Chitra", "dev", 90), new Emp("Farid", "dev", 90), new Emp("Bala", "ops", 85), new Emp("Dev", "dev", 60));
        System.out.println("1. stability: sort by name, then by department");
        List<Emp> byName = new ArrayList<>(emps); byName.sort(Comparator.comparing(Emp::name));
        List<Emp> stable = new ArrayList<>(byName); stable.sort(Comparator.comparing(Emp::dept));
        System.out.println("  List.sort (stable):     " + stable);
        System.out.println("  selection sort:         " + selectionSorted(byName, Comparator.comparing(Emp::dept)));
        System.out.println("  one comparator instead: " + emps.stream().sorted(Comparator.comparing(Emp::dept).thenComparing(Emp::name)).toList());
        System.out.println("2. comparing ints by subtraction");
        Integer[] vals = { Integer.MAX_VALUE, -1, Integer.MIN_VALUE, 0, 5 };
        Integer[] sub = vals.clone(); Arrays.sort(sub, (a, b) -> a - b); Integer[] ok = vals.clone(); Arrays.sort(ok, Integer::compare);
        System.out.println("  (a, b) -> a - b:   " + Arrays.toString(sub));
        System.out.println("  Integer::compare:  " + Arrays.toString(ok));
        System.out.println("  MIN_VALUE - 1 = " + (Integer.MIN_VALUE - 1) + ", so the subtraction says MIN_VALUE > 1");
        Random r = new Random(74); int thrown = 0, wrong = 0;
        for (int t = 0; t < 100; t++) {
            Integer[] x = new Integer[1000]; for (int i = 0; i < x.length; i++) x[i] = r.nextInt();
            try { Arrays.sort(x, (a, b) -> a - b); for (int i = 1; i < x.length; i++) if (x[i - 1] > x[i]) { wrong++; break; } } catch (IllegalArgumentException e) { thrown++; }
        }
        System.out.println("  100 arrays of 1,000 random ints sorted with a - b: " + wrong + " came back out of order, " + thrown + " threw");
        System.out.println("3. a comparator that breaks the contract");
        Random rr = new Random(7); int threw = 0; String msg = "";
        for (int t = 0; t < 100; t++) {
            Integer[] x = new Integer[2000]; for (int i = 0; i < x.length; i++) x[i] = i;
            Random coin = new Random(t);
            try { Arrays.sort(x, (a, b) -> coin.nextInt(3) - 1); } catch (IllegalArgumentException e) { threw++; msg = e.getMessage(); }
        }
        System.out.println("  a comparator that answers at random, 100 arrays of 2,000: " + threw + " threw \"" + msg + "\"");
        int rpsThrew = 0, rpsSorted = 0;
        for (int t = 0; t < 100; t++) {
            Integer[] x = new Integer[2000]; for (int i = 0; i < x.length; i++) x[i] = rr.nextInt(3);
            Comparator<Integer> rps = (a, b) -> a.equals(b) ? 0 : (a - b + 3) % 3 == 1 ? 1 : -1;   // rock-paper-scissors: 1 beats 0, 2 beats 1, 0 beats 2
            try { Arrays.sort(x, rps); boolean s = true; for (int i = 1; i < x.length; i++) if (rps.compare(x[i - 1], x[i]) > 0) s = false; if (s) rpsSorted++; } catch (IllegalArgumentException e) { rpsThrew++; }
        }
        System.out.println("  rock-paper-scissors order (not transitive), 100 arrays of 2,000: " + rpsThrew + " threw, " + rpsSorted + " came back with every neighbour in order, " + (100 - rpsThrew - rpsSorted) + " silently not");
        System.out.println("4. consistent with equals?");
        List<String> fruit = List.of("Apple", "apple", "APPLE", "banana");
        TreeSet<String> ci = new TreeSet<>(String.CASE_INSENSITIVE_ORDER); ci.addAll(fruit);
        System.out.println("  HashSet " + new HashSet<>(fruit).size() + " elements; TreeSet(CASE_INSENSITIVE_ORDER) " + ci.size() + ": " + ci + "  (keeps the first of each)");
        BigDecimal a = new BigDecimal("2.0"), b = new BigDecimal("2.00");
        System.out.println("  2.0 vs 2.00: equals " + a.equals(b) + ", compareTo " + a.compareTo(b) + "; HashSet " + new HashSet<>(List.of(a, b)).size() + ", TreeSet " + new TreeSet<>(List.of(a, b)).size());
        System.out.println("5. nulls");
        List<String> withNull = new ArrayList<>(Arrays.asList("pear", null, "fig"));
        try { new ArrayList<>(withNull).sort(null); } catch (NullPointerException e) { System.out.println("  natural order with a null: " + e.getClass().getSimpleName()); }
        List<String> nf = new ArrayList<>(withNull); nf.sort(Comparator.nullsFirst(Comparator.naturalOrder())); List<String> nl = new ArrayList<>(withNull); nl.sort(Comparator.nullsLast(Comparator.naturalOrder()));
        System.out.println("  nullsFirst " + nf + ", nullsLast " + nl);
        System.out.println("6. reversed() reverses the whole chain");
        System.out.println("  comparing(dept).thenComparing(salary).reversed():          " + emps.stream().sorted(Comparator.comparing(Emp::dept).thenComparing(Emp::salary).reversed()).toList());
        System.out.println("  comparing(dept).thenComparing(salary, reverseOrder()):     " + emps.stream().sorted(Comparator.comparing(Emp::dept).thenComparing(Emp::salary, Comparator.reverseOrder())).toList());
        System.out.println("7. text order");
        List<String> words = List.of("zebra", "Zebra", "apple", "Éclair", "eclair", "Apple");
        List<String> w1 = new ArrayList<>(words); Collections.sort(w1); List<String> w2 = new ArrayList<>(words); w2.sort(String.CASE_INSENSITIVE_ORDER);
        List<String> w3 = new ArrayList<>(words); w3.sort(Collator.getInstance(Locale.ENGLISH));
        System.out.println("  String.compareTo:      " + w1); System.out.println("  CASE_INSENSITIVE:      " + w2); System.out.println("  Collator (English):    " + w3);
        List<String> files = new ArrayList<>(List.of("file10.txt", "file2.txt", "file1.txt", "file02.txt", "file1a.txt"));
        List<String> f1 = new ArrayList<>(files); Collections.sort(f1); List<String> f2 = new ArrayList<>(files); f2.sort(SortLab::natural);
        System.out.println("  file names, compareTo: " + f1); System.out.println("  file names, natural:   " + f2 + "  (file2 and file02 tie: stable sort keeps input order)");
        System.out.println("8. changing a key inside a sorted set");
        TreeSet<Box> boxes = new TreeSet<>(Comparator.comparingInt((Box x) -> x.key)); Box[] bx = new Box[5]; for (int i = 0; i < 5; i++) boxes.add(bx[i] = new Box(i * 10));
        bx[4].key = 5;
        System.out.println("  after key 40 became 5: contains(it) " + boxes.contains(bx[4]) + ", remove(it) " + boxes.remove(bx[4]) + ", size " + boxes.size() + "; iteration order " + boxes.stream().map(x -> x.key).toList());
        System.out.println("9. primitive doubles: Arrays.sort uses Double.compare's total order");
        double[] d = { 3.0, Double.NaN, -0.0, 0.0, -1.0, Double.NEGATIVE_INFINITY }; Arrays.sort(d);
        System.out.println("  " + Arrays.toString(d));
        System.out.println("10. comparisons TimSort makes (n = 100,000)");
        int n = 100_000; Random g = new Random(10); Integer[] base = new Integer[n]; for (int i = 0; i < n; i++) base[i] = g.nextInt();
        Integer[] sorted = base.clone(); Arrays.sort(sorted);
        Map<String, Integer[]> inputs = new LinkedHashMap<>();
        inputs.put("random", base.clone()); inputs.put("already sorted", sorted.clone());
        Integer[] rev = sorted.clone(); Collections.reverse(Arrays.asList(rev)); inputs.put("reversed", rev);
        Integer[] app = sorted.clone(); for (int i = n - 100; i < n; i++) app[i] = g.nextInt(); inputs.put("sorted + 100 random at the end", app);
        Integer[] runs = new Integer[n]; for (int k = 0; k < 10; k++) for (int i = 0; i < n / 10; i++) runs[k * (n / 10) + i] = sorted[i * 10 + k]; inputs.put("10 sorted runs", runs);
        for (var e : inputs.entrySet()) { Counter<Integer> c = new Counter<Integer>(Integer::compare); Arrays.sort(e.getValue(), c); System.out.printf("  %-32s %,10d comparisons (%.2f per element)%n", e.getKey(), c.n, c.n / (double) n); }
        System.out.printf("  n log2 n = %,.0f%n", n * Math.log(n) / Math.log(2));
        Counter<Integer> hc = new Counter<Integer>(Integer::compare); PriorityQueue<Integer> pq = new PriorityQueue<>(hc.reversed());
        for (Integer v : base) { if (pq.size() < 10) pq.add(v); else if (v < pq.peek()) { pq.poll(); pq.add(v); } }
        List<Integer> top = new ArrayList<>(pq); top.sort(null);
        System.out.printf("  10 smallest with a max-heap of 10: %,d comparisons; same as the sort's first 10: %b%n", hc.n, top.equals(Arrays.asList(sorted).subList(0, 10)));
    }
}
```

Real output (JDK 21):

```text
1. stability: sort by name, then by department
  List.sort (stable):     [Chitra/dev/90, Dev/dev/60, Farid/dev/90, Asha/ops/70, Bala/ops/85, Esha/ops/70]
  selection sort:         [Chitra/dev/90, Dev/dev/60, Farid/dev/90, Bala/ops/85, Esha/ops/70, Asha/ops/70]
  one comparator instead: [Chitra/dev/90, Dev/dev/60, Farid/dev/90, Asha/ops/70, Bala/ops/85, Esha/ops/70]
2. comparing ints by subtraction
  (a, b) -> a - b:   [0, -2147483648, -1, 5, 2147483647]
  Integer::compare:  [-2147483648, -1, 0, 5, 2147483647]
  MIN_VALUE - 1 = 2147483647, so the subtraction says MIN_VALUE > 1
  100 arrays of 1,000 random ints sorted with a - b: 87 came back out of order, 13 threw
3. a comparator that breaks the contract
  a comparator that answers at random, 100 arrays of 2,000: 61 threw "Comparison method violates its general contract!"
  rock-paper-scissors order (not transitive), 100 arrays of 2,000: 100 threw, 0 came back with every neighbour in order, 0 silently not
4. consistent with equals?
  HashSet 4 elements; TreeSet(CASE_INSENSITIVE_ORDER) 2: [Apple, banana]  (keeps the first of each)
  2.0 vs 2.00: equals false, compareTo 0; HashSet 2, TreeSet 1
5. nulls
  natural order with a null: NullPointerException
  nullsFirst [null, fig, pear], nullsLast [fig, pear, null]
6. reversed() reverses the whole chain
  comparing(dept).thenComparing(salary).reversed():          [Bala/ops/85, Esha/ops/70, Asha/ops/70, Chitra/dev/90, Farid/dev/90, Dev/dev/60]
  comparing(dept).thenComparing(salary, reverseOrder()):     [Chitra/dev/90, Farid/dev/90, Dev/dev/60, Bala/ops/85, Esha/ops/70, Asha/ops/70]
7. text order
  String.compareTo:      [Apple, Zebra, apple, eclair, zebra, Éclair]
  CASE_INSENSITIVE:      [apple, Apple, eclair, zebra, Zebra, Éclair]
  Collator (English):    [apple, Apple, eclair, Éclair, zebra, Zebra]
  file names, compareTo: [file02.txt, file1.txt, file10.txt, file1a.txt, file2.txt]
  file names, natural:   [file1.txt, file1a.txt, file2.txt, file02.txt, file10.txt]  (file2 and file02 tie: stable sort keeps input order)
8. changing a key inside a sorted set
  after key 40 became 5: contains(it) false, remove(it) false, size 5; iteration order [0, 10, 20, 30, 5]
9. primitive doubles: Arrays.sort uses Double.compare's total order
  [-Infinity, -1.0, -0.0, 0.0, 3.0, NaN]
10. comparisons TimSort makes (n = 100,000)
  random                            1,534,978 comparisons (15.35 per element)
  already sorted                       99,999 comparisons (1.00 per element)
  reversed                            100,038 comparisons (1.00 per element)
  sorted + 100 random at the end      102,477 comparisons (1.02 per element)
  10 sorted runs                      459,994 comparisons (4.60 per element)
  n log2 n = 1,660,964
  10 smallest with a max-heap of 10: 667 comparisons; same as the sort's first 10: true
```

What it shows:
- **1. Stability:** sorting by name and then (stably) by department gives each department in name order: Asha, Bala, Esha in ops. A textbook selection sort (correct order, not stable) put Bala and Esha before Asha: its swap moved Asha past them. One comparator with both keys (`comparing(dept).thenComparing(name)`) gives the same result as the two stable sorts, and doesn't depend on stability.
- **2. Subtraction:**
  - `a - b` overflows when the values are far apart: `MIN_VALUE - 1` is `MAX_VALUE`, so the comparator says `MIN_VALUE` comes after 1. The five values came out as `[0, MIN_VALUE, -1, 5, MAX_VALUE]`.
  - With 1,000 random ints, 87 of 100 sorts finished with the array out of order, and the other 13 threw. `Integer.compare(a, b)` (or `Comparator.comparingInt`) never overflows.
- **3. Broken contracts:**
  - A comparator that answers at random made 61 of 100 sorts of 2,000 elements throw "Comparison method violates its general contract!". TimSort throws only when its merge notices an impossible state, so the other 39 returned without an exception, in an order that means nothing.
  - Rock-paper-scissors (1 beats 0, 2 beats 1, 0 beats 2) has no consistent order at all, and all 100 sorts threw. Real comparators that do this compare by "closest to" something, or mix two keys inconsistently.
- **4. Consistent with equals:**
  - A `TreeSet` with `CASE_INSENSITIVE_ORDER` decides duplicates with the comparator: "Apple", "apple" and "APPLE" became one element (the first added), so 4 strings gave 2 elements, against 4 in a `HashSet`.
  - `BigDecimal("2.0").equals(BigDecimal("2.00"))` is false (the scale differs), but `compareTo` is 0. So a `HashSet` held 2 and a `TreeSet` 1. As I know it, `BigDecimal`'s Javadoc warns about exactly this.
- **5. Nulls:** natural order throws `NullPointerException` on a null; `Comparator.nullsFirst` or `nullsLast` wraps any comparator to put nulls at one end.
- **6. `reversed()`:** `comparing(dept).thenComparing(salary).reversed()` reverses the whole chain: ops came before dev. To reverse only the salary, pass `Comparator.reverseOrder()` to that `thenComparing`. Within ops, Esha and Asha (both 70) kept their input order either way: stability again.
- **7. Text:**
  - `String.compareTo` compares UTF-16 code units: every capital letter comes before every lowercase one, and "Éclair" (É is U+00C9) comes after "zebra".
  - `CASE_INSENSITIVE_ORDER` fixes case but not accents. `Collator.getInstance(Locale.ENGLISH)` put "eclair" and "Éclair" together and "zebra" before "Zebra", as a dictionary does.
  - File names: `compareTo` put `file10` before `file2`; a natural comparator (digit runs compared as numbers) gave `file1, file1a, file2, file02, file10`. `file2` and `file02` tie in it, and the stable sort kept their input order; add a tie-breaker (the raw string) if that matters.
- **8. Changing a key:** after the element with key 40 was changed to 5 inside a `TreeSet`, `contains` and `remove` both returned false (the tree looked for 5 on the left, where it isn't), and iteration showed `[0, 10, 20, 30, 5]`. A `HashSet` breaks the same way when a field in `hashCode` changes. Remove, change, re-add.
- **9. Primitive doubles:** `Arrays.sort(double[])` uses `Double.compare`'s total order: −Infinity, −1.0, −0.0, 0.0, 3.0, NaN.
- **10. Comparisons:**
  - **Random input:** 1,534,978 comparisons for 100,000 elements, 15.35 each, a little under n log₂ n (1,660,964).
  - **Already sorted:** 99,999, exactly n − 1. TimSort found one run and stopped. **Reversed:** 100,038: it found strictly descending runs, reversed them, and merged.
  - **Sorted plus 100 random at the end:** 102,477. **10 interleaved sorted runs:** 459,994 (4.60 each), between the two.
  - **The 10 smallest** with a max-heap of 10 made only 667 comparator calls inside the heap; the other 99,990 elements were rejected by one plain `<` against the heap's top. The result matched the sort's first 10.

## 4. Speed, timed
> **In one line:** primitives sort several times faster than boxed values, sorted input is nearly free, a comparator chain costs more than hand-written code, and the top 10 needs no sort at all.
>
> **Picture:** the librarian timed on loose numbered cards, on boxed books, and on books already in order.

```java
import java.util.*;

public class SortBench {                                                        // how long Java's sorts take on 1,000,000 elements; each case runs 5 times and the median is printed
    record Emp(String dept, int salary, long id) {}
    static double median(Runnable setup, Runnable work) {
        double[] t = new double[5];
        for (int i = 0; i < 5; i++) { setup.run(); long t0 = System.nanoTime(); work.run(); t[i] = (System.nanoTime() - t0) / 1e6; }
        Arrays.sort(t); return t[2];
    }
    public static void main(String[] a) {
        int n = 1_000_000; Random r = new Random(74);
        int[] prim = new int[n]; for (int i = 0; i < n; i++) prim[i] = r.nextInt();
        Integer[] boxed = new Integer[n]; for (int i = 0; i < n; i++) boxed[i] = prim[i];
        Integer[] sortedBoxed = boxed.clone(); Arrays.sort(sortedBoxed);
        String[] depts = { "dev", "ops", "qa", "hr", "sales" };
        List<Emp> emps = new ArrayList<>(); for (int i = 0; i < n; i++) emps.add(new Emp(depts[r.nextInt(5)], r.nextInt(200_000), i));
        int[][] wp = new int[1][]; Integer[][] wb = new Integer[1][]; List<List<Emp>> we = new ArrayList<>(List.of(new ArrayList<>()));
        Comparator<Emp> chain = Comparator.comparing(Emp::dept).thenComparing(Emp::salary, Comparator.reverseOrder()).thenComparingLong(Emp::id);
        Comparator<Emp> hand = (x, y) -> { int c = x.dept().compareTo(y.dept()); if (c != 0) return c; c = Integer.compare(y.salary(), x.salary()); return c != 0 ? c : Long.compare(x.id(), y.id()); };
        long[] sink = new long[1];
        for (int round = 0; round < 2; round++) {                               // round 0 warms up the JIT; round 1 is printed
            double p = median(() -> wp[0] = prim.clone(), () -> Arrays.sort(wp[0]));
            double pp = median(() -> wp[0] = prim.clone(), () -> Arrays.parallelSort(wp[0]));
            double b = median(() -> wb[0] = boxed.clone(), () -> Arrays.sort(wb[0]));
            double s = median(() -> wb[0] = sortedBoxed.clone(), () -> Arrays.sort(wb[0]));
            double c = median(() -> we.set(0, new ArrayList<>(emps)), () -> we.get(0).sort(chain));
            double h = median(() -> we.set(0, new ArrayList<>(emps)), () -> we.get(0).sort(hand));
            double k = median(() -> {}, () -> { PriorityQueue<Integer> pq = new PriorityQueue<>(Comparator.reverseOrder()); for (int v : prim) { if (pq.size() < 10) pq.add(v); else if (v < pq.peek()) { pq.poll(); pq.add(v); } } sink[0] += pq.peek(); });
            if (round == 0) continue;
            System.out.printf("int[] random, Arrays.sort            | %7.1f ms%n", p);
            System.out.printf("int[] random, Arrays.parallelSort    | %7.1f ms%n", pp);
            System.out.printf("Integer[] random, Arrays.sort        | %7.1f ms%n", b);
            System.out.printf("Integer[] already sorted             | %7.1f ms%n", s);
            System.out.printf("records, comparing().thenComparing() | %7.1f ms%n", c);
            System.out.printf("records, hand-written comparator     | %7.1f ms%n", h);
            System.out.printf("10 smallest with a heap (no sort)    | %7.1f ms%n", k);
        }
        System.out.println("(checksum " + (sink[0] != 0) + ")");
    }
}
```

Real output (JDK 21):

```text
int[] random, Arrays.sort            |    67.1 ms
int[] random, Arrays.parallelSort    |    16.0 ms
Integer[] random, Arrays.sort        |   276.5 ms
Integer[] already sorted             |     5.0 ms
records, comparing().thenComparing() |   541.3 ms
records, hand-written comparator     |   339.7 ms
10 smallest with a heap (no sort)    |     1.3 ms
(checksum true)
```

- **`int[]` of 1,000,000 random values:** 65.1–67.5 ms with `Arrays.sort` (the dual-pivot quicksort), and 14.7–17.6 ms with `Arrays.parallelSort` on 8 CPUs (it sorts chunks in parallel and merges, as I know it).
- **`Integer[]`:** 235.9–276.5 ms, several times the `int[]`: every comparison follows two pointers to boxed objects scattered in memory, calls `compareTo`, and TimSort moves references, not values.
- **Already-sorted `Integer[]`:** 3.4–7.0 ms: one pass that finds a single run (as section 3 counted, n − 1 comparisons).
- **1,000,000 records by department, salary descending, id:** 533.2–619.8 ms with `comparing(...).thenComparing(..., reverseOrder()).thenComparingLong(...)`, and 339.7–383.4 ms with the same order written by hand. The chain calls a key extractor and a wrapped comparator per key per comparison; the hand-written one does the same work inline. It matters only on hot paths; the chain is easier to get right.
- **The 10 smallest of 1,000,000 with a heap:** 1.1–1.5 ms, far less than any full sort: O(n log k) with k = 10, and most elements need one comparison.
- **What this doesn't measure:** sorting in a database (an `ORDER BY` with an index needs no sort at all), sorting strings (each comparison walks characters), or data that doesn't fit in memory (backend Day 64's external merge sort).

## 5. Patterns in production practice
> **In one line:** build comparators from key extractors, sort in the database when you can, and never let a comparator lie.
>
> **Picture:** the librarian's house rules.

- **Build comparators from keys:** `Comparator.comparing(Emp::dept).thenComparing(Emp::salary, reverseOrder()).thenComparingLong(Emp::id)`. Use `comparingInt`/`comparingLong` for primitives (no boxing, no subtraction).
- **Always end with a unique tie-breaker** (an id) when the order is shown to users or used for paging: otherwise equal rows can swap between pages or runs, and with keyset pagination (backend Day 32), rows go missing.
- **Sort in the database** when the data lives there: `ORDER BY dept, salary DESC, id` with a matching index streams rows already in order. Sort in Java when the data is already in memory or the order isn't expressible in SQL.
- **Top k without sorting:** a heap of size k (`PriorityQueue` with the reverse order), or in SQL `ORDER BY ... LIMIT k` (as I know it, databases use a top-N heap for this too).
- **User-facing text:** `Collator` for the user's locale (and cache it: as I know it, it isn't cheap to create, and it isn't thread-safe; use one per thread or a `CollationKey`). Natural order for file names and versions.
- **Keys of sorted collections are immutable:** records, or remove-change-add.
- **Make `compareTo` consistent with `equals`** for classes used in sorted sets and maps, or document that it isn't (as `BigDecimal` does).
- **Sorting shared lists:** `List.sort` sorts in place; sort a copy (`stream().sorted()` or `new ArrayList<>(list)`) when others may read the list.

## 6. Java built-ins used today, explained
> **In one line:** the sorting API in one table.
>
> **Picture:** the librarian's toolbox.

| API | What it does | Notes |
|---|---|---|
| `List.sort(c)` / `Collections.sort` | stable TimSort in place | `null` comparator means natural order |
| `Arrays.sort(Object[])` | stable TimSort | throws `IllegalArgumentException` on some contract violations |
| `Arrays.sort(int[])` | dual-pivot quicksort, as I know it | not stable (irrelevant for primitives) |
| `Arrays.parallelSort` | parallel sort-merge on the common pool | worth it for large arrays |
| `Comparator.comparing / comparingInt / thenComparing` | comparators from key extractors | `thenComparing(key, reverseOrder())` reverses one key |
| `Comparator.reversed()` | reverses the whole comparator | at the end of a chain: every key |
| `Comparator.nullsFirst / nullsLast` | nulls at one end | wraps another comparator |
| `Integer.compare`, `Long.compare`, `Double.compare` | overflow-free, total order | `Double.compare`: −0.0 < 0.0, NaN last |
| `String.CASE_INSENSITIVE_ORDER` | case-folding order | not locale-aware |
| `Collator.getInstance(locale)` | language-aware order | not thread-safe, as I know it |
| `TreeSet` / `TreeMap` | sorted, duplicates by comparator | red-black tree |
| `PriorityQueue` | binary heap | top-k, merging sorted streams |

## 7. Common mistakes
> **In one line:** most sorting bugs are comparators that lie.
>
> **Picture:** the librarian's rule card with the lies crossed out.

1. **`return a - b`.** Overflows: 87 of 100 arrays ended out of order, 13 threw.
2. **Comparing doubles with `<` and `>`** (NaN ties everything: Day 72) or by subtracting and casting to `int` (0.3 − 0.1 becomes 0, a tie).
3. **A comparator that isn't transitive or changes its mind** (random, time-dependent, "closest to"): a wrong order or "Comparison method violates its general contract!".
4. **`.reversed()` at the end of a chain** when only one key should be descending.
5. **A comparator inconsistent with `equals` in a `TreeSet`/`TreeMap`:** elements silently merge (the case-insensitive set kept 2 of 4).
6. **Changing a field that a sorted set or hash set uses:** `contains` and `remove` stop working.
7. **Relying on the order of equal elements from an unstable sort**, or of rows without a tie-breaker in SQL.
8. **`compareTo` for user-facing text:** capitals first, accents last.
9. **Sorting a whole list to take the top 10.**
10. **Sorting a list others are reading**, or a `List.of` (immutable: `UnsupportedOperationException`).

## 8. Every-corner checklist
> **In one line:** the cases to try before trusting a comparator.
>
> **Picture:** the librarian's test shelf.

- [ ] Extremes: `MIN_VALUE`, `MAX_VALUE`, 0, negatives.
- [ ] Ties: equal keys keep input order (stable) or are broken by a unique key.
- [ ] Nulls: decided explicitly with `nullsFirst`/`nullsLast`, or rejected.
- [ ] Doubles: NaN and −0.0, through `Double.compare`.
- [ ] Text: case and accents (`Collator`), digits (natural order).
- [ ] Multi-key: each key's direction checked on its own.
- [ ] Sorted sets: comparator consistent with `equals`, or the merging is intended.
- [ ] Keys immutable while inside a sorted or hashed collection.
- [ ] Input shapes: empty, one element, all equal, sorted, reversed.

## 9. Interview questions with answers
> **In one line:** short, precise answers.
>
> **Picture:** the librarian's interview.

1. **Is `Collections.sort` stable?** Yes: TimSort for objects. `Arrays.sort(int[])` isn't, but for primitives it doesn't matter.
2. **What's wrong with `return a - b`?** It overflows for values far apart (`MIN_VALUE - 1 = MAX_VALUE`); use `Integer.compare`. In the runs, 87 of 100 arrays ended out of order and 13 threw.
3. **What does "Comparison method violates its general contract" mean?** TimSort noticed an inconsistency (a comparator that isn't transitive, antisymmetric or consistent). It's caught only sometimes: 61 of 100 random-comparator sorts threw, and the rest returned garbage.
4. **Why did my `TreeSet` lose an element?** Its comparator returned 0 for two elements that aren't equal (case-insensitive strings, `BigDecimal` 2.0 vs 2.00), or a key changed after insertion.
5. **Department ascending, salary descending?** `comparing(Emp::dept).thenComparing(Emp::salary, reverseOrder())`, not `.reversed()` at the end, which reverses both.
6. **How fast is sorting sorted data?** About n comparisons: 99,999 for 100,000 elements. TimSort finds the run.
7. **Why is `Integer[]` slower than `int[]`?** Pointer chasing and `compareTo` calls on boxed values: 235.9–276.5 ms against 65.1–67.5 ms for 1,000,000 here.
8. **The 10 largest of a billion?** A min-heap of 10 (O(n log 10)), or partition-based selection; never a full sort.
9. **Sorting names for users?** `Collator` for their locale; natural order for file names.
10. **How do you sort a stream of data bigger than memory?** Sort chunks and merge them with a heap (Day 64).

## 10. Scenario-based questions
> **In one line:** apply it to real failures.
>
> **Picture:** the library on a busy day.

1. **A nightly job throws "Comparison method violates its general contract!" once a week.** Look at the comparator for subtraction, doubles with NaN, or keys that change during the sort (a timestamp read inside `compare`). Reproduce by sorting the logged input repeatedly.
2. **Paging through results shows a row twice and skips another.** The order has ties; add a unique tie-breaker (`id`) to the sort and to the keyset cursor.
3. **A cache keyed by `BigDecimal` amounts in a `TreeMap` merges 10.0 and 10.00, but a `HashMap` doesn't.** Decide which you want; normalise with `stripTrailingZeros()` if amounts with different scales should be the same key.
4. **Customers complain that "Émile" appears after "Zoe".** Replace `compareTo` with a `Collator` for their locale.
5. **A leaderboard sorts 5 million scores to show the top 100 every second.** Keep a heap or a sorted structure updated incrementally (LLD Days 42 and 64: a leaderboard and a skip list), or let Redis's sorted set do it.

## 11. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.
>
> **Picture:** the librarian's homework and pocket card.

- **Practice:** [Day 74 practice problems](day-74-practice-problems.md): 12 problems checked against Python (an overflow-safe comparator, a stable merge sort, a multi-key order, natural file-name order, nulls last, the top k with a heap, merging k sorted lists stably, a stable counting sort, counting inversions, checking a comparator's contract, TimSort's runs, and semantic-version order).
- **Quick revision:**
  - Objects: stable, adaptive TimSort. Primitives: dual-pivot quicksort.
  - `Integer.compare`, never `a - b`; `Double.compare` for doubles.
  - Multi-key: `comparing().thenComparing(key, reverseOrder())`, plus a unique tie-breaker.
  - Sorted sets use the comparator for duplicates: keep it consistent with `equals`, keep keys immutable.
  - Text: `Collator` for people, natural order for file names.
  - Top k: a heap, not a sort.
