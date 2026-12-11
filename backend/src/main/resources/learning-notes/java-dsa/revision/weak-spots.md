# Weak Spots: Easily Confused Concepts

**What this is:** the traps that catch beginners *and* interview candidates. Each one has a picture to remember it by, a tiny code example, and a one-line rule. Items marked ⚠️ are mistakes you actually made in practice, so they're the most important to re-read.

---

## 1. ⚠️ Single quotes `' '` vs double quotes `" "`
> **In one line:** one character goes in single quotes and is a char; anything else goes in double quotes and is a String.
>
> **Picture:** a single quote holds one bead; a double quote holds a whole necklace.

**Picture:** a single quote holds **one** bead; a double quote holds a **whole necklace**.
```java
char grade = 'A';          // one character: single quotes
String name = "vicky";     // text (0 or more characters): double quotes
// String bad = 'vicky';   // ❌ compile error: unclosed character literal
// char bad2 = "A";        // ❌ compile error: String cannot be converted to char
```
**Rule:** one character → `'x'` → `char`. Anything else → `"..."` → `String`.

## 2. ⚠️ `println` vs `Println` (Java is case-sensitive)
> **In one line:** Java cares about capital letters: println works, Println and system do not.
>
> **Picture:** to Java, Vicky and vicky are two different people.

**Picture:** to Java, `Vicky` and `vicky` are two different people.
```java
System.out.println("ok");    // ✅
// System.out.Println("x");  // ❌ cannot find symbol: method Println
// system.out.println("x");  // ❌ package system does not exist
```
**Rule:** classes start with a Capital (`System`, `String`), methods and variables start lowercase (`println`, `errorCount`).

## 3. ⚠️ `sout` vs `System.out.println`
> **In one line:** sout is only an IntelliJ typing shortcut; real Java code always says System.out.println.
>
> **Picture:** a speed-dial button on your phone: handy, but the real number is still the full one.

`sout` is an **IntelliJ shortcut** (type `sout` + Tab and it expands). It is not Java. In online compilers, interviews, and on paper, write the full `System.out.println(...)`.

## 4. ⚠️ Multi-line text: `"..."` vs text block `"""..."""`
> **In one line:** a normal "..." String cannot break across lines; use a text block """...""" or \n.
>
> **Picture:** a sticky note holds one line; a notebook page holds many.

```java
// String s = "line1
// line2";                    // ❌ a normal String can't break across lines
String s = """
    line1
    line2
    """;                      // ✅ text block (Java 15+)
String t = "line1\nline2";    // ✅ the older way: \n means new line
```

## 5. `=` vs `==` vs `.equals()`
> **In one line:** = puts a value in a box, == asks "same box or same number?", equals asks "same contents?".
>
> **Picture:** putting a toy in a box, asking if two boxes are the same box, asking if they hold the same toy.

**Picture:** `=` is **putting** something in a box. `==` is **asking** "is this the same box/value?" `.equals()` is **asking** "do these two boxes hold the same stuff?"
```java
int a = 5;                         // store 5 in a
boolean same = (a == 5);           // compare: true
String s1 = new String("hi");      // a new object
String s2 = "hi";                  // from the String pool
System.out.println(s1 == s2);      // false: different objects (addresses)
System.out.println(s1.equals(s2)); // true: same characters
```
**Rule:** primitives → `==`. Objects (String, Integer, your classes) → `.equals()`.

## 6. `int / int` vs `double` division
> **In one line:** int divided by int throws away the decimals; make one side a double before dividing.
>
> **Picture:** sharing 7 sweets between 2 kids without cutting any sweet.

```java
System.out.println(7 / 2);          // 3   (decimals thrown away)
System.out.println(7 / 2.0);        // 3.5 (one double is enough)
System.out.println((double) 7 / 2); // 3.5 (cast first, then divide)
System.out.println((double) (7 / 2)); // 3.0 ❌ divided first, cast too late
```
**Rule:** make one side a `double` **before** the `/` happens.

## 7. Casting too late (overflow)
> **In one line:** the type on the left does not change how the right side is calculated, so cast before multiplying.
>
> **Picture:** buying a bigger jar after the water already spilled.

```java
int days = 30;  // 30 days, stored as an int
long bad  = days * 24 * 60 * 60 * 1000;   // ❌ -1702967296 (int maths overflowed)
long good = days * 24L * 60 * 60 * 1000;  // ✅ 2592000000
```
**Rule:** the type of the box on the left does **not** change how the right side is calculated.

## 8. String `+` order: adding vs joining
> **In one line:** + works left to right: numbers add until a String appears, then everything joins as text.
>
> **Picture:** a train: once a passenger coach joins, every later car is part of the passenger train.

```java
System.out.println(1 + 2 + "a");   // 3a  (adds first, then joins)
System.out.println("a" + 1 + 2);   // a12 (joins from the start)
System.out.println("a" + (1 + 2)); // a3  (brackets add first)
```
**Rule:** left to right; once a String appears, every later `+` is joining.

## 9. `char` + number
> **In one line:** a char plus a number gives an int (its code), not the next letter, unless you cast back to char.
>
> **Picture:** letters with secret house numbers: a is house 97.

```java
char c = 'a';  // the letter a (code 97)
System.out.println(c + 1);          // 98   (char + int = int)
System.out.println((char) (c + 1)); // b    (cast back to char)
System.out.println("" + c + 1);     // a1   (String joining)
```

## 10. `x++` vs `++x`
> **In one line:** x++ uses the old value then adds 1; ++x adds 1 first and uses the new value.
>
> **Picture:** paying after eating versus paying before eating.

**Picture:** `x++` = "use it, *then* add 1" (pay after eating). `++x` = "add 1, *then* use it" (pay first).
```java
int x = 5;  // start at 5
int a = x++;   // a = 5, x = 6
int b = ++x;   // x = 7, b = 7
```

## 11. `int` vs `Integer` (and the 127 cache)
> **In one line:** compare Integer objects with equals: == works only by luck for -128 to 127 because of a cache.
>
> **Picture:** a school that reuses name badges for small numbers but prints new ones for big numbers.

```java
Integer p = 127, q = 127;   // same cached object
Integer r = 128, s = 128;   // two different objects
System.out.println(p == q); // true
System.out.println(r == s); // false
System.out.println(r.equals(s)); // true
Integer n = null;  // an Integer box holding nothing
// int k = n;               // ❌ NullPointerException when unboxing null
```

## 12. Declaration vs initialization (locals have no default)
> **In one line:** a local variable must be given a value before it is read; only fields get a default.
>
> **Picture:** an empty labelled box you are not allowed to open until you put something in.

```java
int count;                 // declared only (box exists, empty)
// System.out.println(count); // ❌ compile error: might not have been initialized
count = 0;                 // initialized
```
Fields (variables inside a class but outside methods) get defaults (0, false, null). Local variables don't.

## 13. `%` with negative numbers
> **In one line:** % keeps the sign of the left number, so test odd numbers with n % 2 != 0.
>
> **Picture:** walking backwards round a clock and landing on minus numbers.

```java
System.out.println(-7 % 2);  // -1, not 1
System.out.println(-7 / 2);  // -3 (rounds toward zero)
```
**Rule:** check odd numbers with `n % 2 != 0`, not `n % 2 == 1`.

## 14. `print` vs `println` vs `printf`
> **In one line:** print stays on the line, println ends the line, printf fills a template.
>
> **Picture:** writing, writing and pressing Enter, filling a form.

- `print("a")` → no new line after it.
- `println("a")` → adds a new line.
- `printf("%.2f%n", x)` → formatted; needs `%n` for a new line. To print a real `%` sign, write `%%`.

## 15. JDK vs JRE vs JVM
> **In one line:** JDK is for building programs, JRE is for running them, JVM is the engine inside that runs bytecode.
>
> **Picture:** the whole kitchen, the dining table, and the stove.

**Picture:** JDK = the whole **kitchen** (tools to cook). JRE = the **dining table** (what you need to eat). JVM = the **waiter** who actually serves (runs) the food.

## 16. Compile-time error vs runtime error
> **In one line:** compile-time errors stop javac before anything runs; runtime errors crash a program that already started.
>
> **Picture:** a spell-checker refusing your essay versus the essay falling apart while you read it aloud.

- **Compile time:** `javac` refuses to build it (missing `;`, wrong quotes, `Println`). Nothing runs.
- **Runtime:** it builds, then crashes while running (`ArithmeticException: / by zero`, `NullPointerException`, `InputMismatchException`).

## 17. `float` vs `double` literals, `long` literals
> **In one line:** 3.14 is a double, so a float needs 3.14f, and a number past int range needs an L.
>
> **Picture:** price tags: an unlabelled price is in rupees unless you write another unit.

```java
// float f = 3.14;  // ❌ 3.14 is a double by default
float f = 3.14f;     // ✅ f suffix
long big = 9_000_000_000L; // ✅ L suffix (without L: "integer number too large")
```

## 18. `next()` vs `nextLine()` (Day 4 preview)
> **In one line:** next() reads one word, nextLine() reads the rest of the line, including a leftover Enter.
>
> **Picture:** picking one sweet versus taking the whole row of the tray.

`next()` reads one **word**. `nextLine()` reads the **rest of the line**. After `nextInt()`, the Enter key is still waiting, so an immediate `nextLine()` returns `""`. Fix: call an extra `sc.nextLine()` to eat it.

## 19. Changing an object vs re-pointing a reference (Day 7)
> **In one line:** Java always passes a copy of the value; for objects that copy is the address, so the object can change but the caller's variable cannot be re-pointed.
>
> **Picture:** giving a friend a copy of your house key: they can rearrange your furniture but cannot move your house.

**Picture:** you give a painter a **photocopy** of your address. He can paint your house (change the object), but scribbling a new address on his copy doesn't move your house.
```java
static void paint(int[] a)    { a[0] = 99; }          // ✅ caller sees this: same array
static void replace(int[] a)  { a = new int[]{7}; }   // ❌ caller doesn't see this: only the copy moved
static void bump(int x)       { x++; }                // ❌ primitives: only the copy changes
```
**Rule:** Java is always pass-by-value. For objects, the value is the reference.

## 20. Overloading (compile time) vs overriding (runtime)
> **In one line:** overloads are chosen at compile time from declared types; only instance methods are picked at run time by the real object.
>
> **Picture:** choosing the form by its label versus the clerk who actually serves you.

```java
Animal a = new Dog();  // a Dog seen through an Animal reference
a.sound();        // OVERRIDE: picked at runtime from the object → Dog's sound()
a.name;           // FIELD: picked at compile time from the reference type → Animal's name
Animal.kind();    // STATIC: belongs to the class → never polymorphic
greet(a);         // OVERLOAD: picked at compile time from the declared type → greet(Animal)
```
**Rule:** only instance methods are polymorphic. Fields, static methods and overload choice follow the **declared** type.

## 21. `==` on Strings that "look the same"
> **In one line:** two Strings with the same letters can be different objects, so always compare with equals.
>
> **Picture:** two identical photo prints: same picture, different paper.

```java
String a = "dms";  // a constant from the String pool
String b = "d" + "ms";        // two constants → folded at compile time → same pooled object
String p = "d";  // a variable, not a constant
String c = p + "ms";          // a variable involved → built at runtime → a new object
System.out.println(a == b);   // true  (don't rely on it!)
System.out.println(a == c);   // false
System.out.println(a.equals(c)); // true ✅
```
**Rule:** always `equals` (constant first: `"ERROR".equals(level)`).

## 22. Forgetting to store a String method's result
> **In one line:** Strings never change; every "change" method returns a new String you must store.
>
> **Picture:** a photocopy with your edits: the original sheet stays the same.

```java
String s = "  error  ";  // text with spaces around it
s.trim().toUpperCase();       // ❌ creates "ERROR" and throws it away
s = s.trim().toUpperCase();   // ✅ s now points to the new String
```
**Rule:** Strings never change. Every "change" returns a **new** String you must keep.

## 23. Subtracting in a comparator
> **In one line:** a comparator written as q - p overflows for big numbers; use Integer.compare.
>
> **Picture:** measuring two mountains by subtracting heights with a ruler that is too short.

```java
Arrays.sort(boxed, (p, q) -> q - p);                 // ❌ overflows for big values
Arrays.sort(boxed, (p, q) -> Integer.compare(q, p)); // ✅ safe
Arrays.sort(boxed, Collections.reverseOrder());      // ✅ safe and readable
```

## 24. Copying a reference is not copying the array
> **In one line:** assigning an array to a new name shares the same array; use clone() or copyOf for a copy.
>
> **Picture:** two names on one house versus building a second house.

```java
int[] backup = settings;            // ❌ same array, two names
int[] backup2 = settings.clone();   // ✅ a real (shallow) copy
Arrays.fill(rows, new int[4]);      // ❌ every row is the SAME array
for (int r = 0; r < rows.length; r++) rows[r] = new int[4]; // ✅ one array per row
```

## 25. `Math.abs` can return a negative number
> **In one line:** Math.abs(Integer.MIN_VALUE) is still negative, so Math.abs(h) % n can be negative too.
>
> **Picture:** the one number in the queue with no matching positive partner.

```java
Math.abs(Integer.MIN_VALUE);              // -2147483648 (no positive twin fits in an int)
Math.abs(h) % n;                          // ❌ can be negative → ArrayIndexOutOfBoundsException
Math.floorMod(h, n);                      // ✅ always 0..n-1
```

## 26. Hidden O(n) calls inside loops
> **In one line:** some calls that look cheap (contains on a list, remove(0), + on Strings) cost O(n) each inside a loop.
>
> **Picture:** a quick question that actually needs the whole library searched.

| Looks cheap | Really costs | Use instead |
|---|---|---|
| `list.contains(x)` | O(n) | `HashSet.contains`: O(1) avg |
| `list.remove(0)` | O(n) (shifts everyone) | `ArrayDeque.pollFirst()`: O(1) |
| `linkedList.get(i)` | O(n) (walks the chain) | for-each / `ArrayList` |
| `s += x` in a loop | O(length) each → O(n²) | one `StringBuilder` |
| `sb.insert(0, x)` | O(length) | append in order |

## 27. `equals` without `hashCode`
> **In one line:** if you override equals, override hashCode with the same fields, or hash maps cannot find your keys.
>
> **Picture:** a locker number that must match the name on the bag.

```java
@Override public boolean equals(Object o) { ... }   // ✅
// forgot hashCode()                                // ❌ HashSet/HashMap can't find "equal" objects
@Override public int hashCode() { return Objects.hash(id); } // ✅ same fields as equals
```
**Rule:** override both or neither, using the same fields, and don't change those fields while the object is inside a hash collection.

## 28. Starting a "best" at 0, and `int` running sums
> **In one line:** start a "best" at a real element, not 0, and keep running sums in long.
>
> **Picture:** a high-jump record board that starts at 0 when everyone jumps below ground.

```java
int best = 0;                 // ❌ wrong when every value is negative (Kadane)
long best = a[0];             // ✅ start from a real element
int[] prefix = new int[n+1];  // ❌ totals overflow past 2.1 billion
long[] prefix = new long[n+1];// ✅
```

## 29. `binarySearch` rules
> **In one line:** binarySearch needs a sorted array, and a missing key returns -(insertion point) - 1, not just -1.
>
> **Picture:** looking up a word in a dictionary that is out of order.

- The array **must be sorted** first, or the answer is meaningless.
- A missing key returns `-(insertionPoint) - 1`, not just "−1".
- With duplicates it returns **any** matching index, not necessarily the first.

## 30. Calling an overridable method from a constructor
> **In one line:** a constructor should only call private or final methods, because a subclass override runs before its fields are ready.
>
> **Picture:** asking a new employee to work before their desk is set up.

```java
class Parent { Parent() { describe(); } void describe() {} }  // the parent's constructor calls an overridable method
class Child extends Parent {  // the subclass overrides it
    String name = "child";  // this field is set only after Parent() finishes
    @Override void describe() { System.out.println(name); } // prints null! Child's fields aren't set yet
}
```
**Rule:** constructors should only call `private` or `final` methods.

## 31. Two pointers vs sliding window vs hashing (Days 14 to 16)
> **In one line:** pick the pattern from the question: ranges in order point to two pointers or a window, lookups point to hashing.
>
> **Picture:** choosing a screwdriver, a spanner or a hammer by looking at the screw.

| The problem says... | Reach for |
|---|---|
| sorted + pair/triplet with a sum | two pointers (opposite ends) |
| contiguous + longest/shortest + a rule, values **non-negative** | sliding window |
| contiguous + sum = K with **negatives** | prefix sum + HashMap |
| unsorted + pair with a sum, original indexes needed | HashMap (value → index) |
| "seen before?", duplicates, distinct count | HashSet |

## 32. Where to measure in a sliding window
> **In one line:** for the longest window measure after shrinking; for the shortest window measure inside the shrink loop.
>
> **Picture:** measuring a stretchy snake when it is calm versus while it is squeezing.

```java
while (invalid) shrink();  best = Math.max(best, right - left + 1); // LONGEST: measure after shrinking
while (valid) { best = Math.min(best, right - left + 1); shrink(); } // SHORTEST: measure inside the loop
```

## 33. `new HashMap<>(n)` is not "room for n entries"
> **In one line:** new HashMap<>(1000) resizes after 768 entries; use HashMap.newHashMap(n) for n entries.
>
> **Picture:** a car park for 1000 that already calls itself full at 750.

`new HashMap<>(1000)` → 1024 buckets → resizes after 768 entries (0.75 load factor). For n entries use `HashMap.newHashMap(n)` (Java 19+) or `new HashMap<>((int) (n / 0.75f) + 1)`.

## 34. `map.get(k)` can be `null`
> **In one line:** map.get(k) returns null for a missing key, and unboxing null crashes; use getOrDefault.
>
> **Picture:** asking for a missing parcel and being handed thin air.

```java
int c = map.get("cap");                 // ❌ NullPointerException if "cap" is missing (null can't unbox)
int c2 = map.getOrDefault("cap", 0);    // ✅
if (map.get(a) == map.get(b)) { }       // ❌ compares Integer objects: false for equal values above 127
if (map.get(a).equals(map.get(b))) { }  // ✅ (after checking for null)
```

## 35. `push`/`pop` vs `offer`/`poll` on the same Deque (Day 17)
> **In one line:** use one style per Deque: push/pop/peek for a stack or offer/poll/peek for a queue, not both.
>
> **Picture:** a plate stack and a ticket queue sharing one counter.

```java
Deque<Integer> d = new ArrayDeque<>();  // one deque used both ways
d.push(1); d.push(2);   // FRONT: [2, 1]
d.offer(3);             // BACK:  [2, 1, 3]
d.pop();                // takes 2 from the FRONT
d.poll();               // also takes from the FRONT (1), not the "oldest offered" 3!
```
**Rule:** pick one style per deque: stack (`push/pop/peek`) or queue (`offer/poll/peek`).

## 36. `Stack` vs `ArrayDeque` printing order
> **In one line:** a Stack prints bottom to top, an ArrayDeque used with push prints top to bottom.
>
> **Picture:** the same pile of books read from the floor up or from the top down.

`Stack` prints bottom → top (`[1, 2, 3]`); `ArrayDeque` with `push` prints top → bottom (`[3, 2, 1]`). Same behaviour, different `toString` and iteration.

## 37. `pop()` on an empty stack
> **In one line:** on an empty stack ArrayDeque.pop() throws NoSuchElementException while Stack.pop() and Stack.peek() throw EmptyStackException; only ArrayDeque's poll() and peek() give null.
>
> **Picture:** reaching for a plate on an empty shelf.

| Call on empty | ArrayDeque | Stack |
|---|---|---|
| `pop()` | `NoSuchElementException` | `EmptyStackException` |
| `poll()` / `peek()` | `null` | `peek()` throws `EmptyStackException` |

## 38. Work before vs after the recursive call (Day 18)
> **In one line:** work done before the recursive call happens in calling order, work done after happens in reverse.
>
> **Picture:** writing names on the way down the stairs versus on the way back up.

```java
static void down(int n) { if (n == 0) return; System.out.print(n); down(n - 1); } // 321: before = calling order
static void up(int n)   { if (n == 0) return; up(n - 1); System.out.print(n); }   // 123: after = reverse order
```

## 39. `StackOverflowError` is not an `Exception`
> **In one line:** StackOverflowError is an Error, so catch (Exception e) does not catch it.
>
> **Picture:** a fire alarm that ignores the "small problems" inbox.

```java
try { recurseForever(); }  // this recursion never stops
catch (Exception e) { }          // ❌ doesn't catch it: StackOverflowError extends Error
catch (StackOverflowError e) { } // compiles and catches, but fix the recursion instead
```

## 40. Saving a backtracking answer without copying it
> **In one line:** when saving a backtracking answer, save a copy of the list, not the list itself.
>
> **Picture:** taking a photo of the board instead of pointing at the board that will be wiped.

```java
out.add(current);                    // ❌ every saved entry is the SAME list, which keeps changing
out.add(new ArrayList<>(current));   // ✅ a snapshot
```

## 41. Stable vs unstable sorts (Day 19)
> **In one line:** a stable sort keeps equal items in their old order; only some sorts promise that.
>
> **Picture:** a queue that lets people of the same height keep their places.

| Stable (equal items keep their order) | Not stable |
|---|---|
| insertion, bubble, merge, TimSort (`Collections.sort`, `List.sort`, `Arrays.sort(Object[])`) | selection, quicksort, heap sort |
`Arrays.sort(int[])` isn't stable either, but for primitives it can't matter.

## 42. `comparator.reversed()` reverses the whole chain
> **In one line:** reversed() on a comparator chain reverses every key; reverse only the key you want.
>
> **Picture:** turning the whole bookshelf upside down when you only wanted one row backwards.

```java
comparingInt(Ship::priority).thenComparingLong(Ship::weight).reversed(); // ❌ reverses priority too
comparingInt(Ship::priority).thenComparing(Ship::weight, Comparator.reverseOrder()); // ✅ only weight descending
```

## 43. Binary search templates: don't mix them (Day 20)
> **In one line:** pick one binary search template and keep its loop, moves and return together.
>
> **Picture:** following one recipe, not mixing two halfway.

| Template | Loop | Moves | Returns |
|---|---|---|---|
| exact match | `while (lo <= hi)` | `lo = mid + 1` / `hi = mid - 1` | index or −1 |
| first true (lower bound) | `while (lo < hi)` | `hi = mid` / `lo = mid + 1` | `lo` |
| last true | `while (lo < hi)`, `mid = lo + (hi - lo + 1) / 2` | `lo = mid` / `hi = mid - 1` | `lo` |
Mixing `lo <= hi` with `hi = mid`, or `lo = mid` with a round-down `mid`, loops forever.

## 44. `Arrays.binarySearch` return values
> **In one line:** Arrays.binarySearch returns some index of the key, and a negative code when it is missing.
>
> **Picture:** asking which seat a friend has and getting any seat they booked.

Found → **some** index of the key (any duplicate). Missing → `-(insertionPoint) - 1` (never just "−1" in general). Unsorted array → meaningless.

## 45. Save `next` before you change it (Day 21)
> **In one line:** in a linked list, save next before changing the arrow, or the rest of the list is lost.
>
> **Picture:** holding the next rope before you let go of the one you have.

```java
cur.next = prev; Node next = cur.next;   // ❌ next is now prev: the rest of the list is lost
Node next = cur.next; cur.next = prev;   // ✅ save first, then turn the arrow
```
Same rule when inserting: `n.next = p.next;` **before** `p.next = n;`.

## 46. Delete in a loop: don't advance after deleting
> **In one line:** after deleting a node in a loop, do not also move forward, or you skip a match.
>
> **Picture:** removing a bad apple and then skipping the apple that slid into its place.

```java
if (prev.next.val == v) prev.next = prev.next.next; prev = prev.next;      // ❌ skips a match that follows a match
if (prev.next.val == v) prev.next = prev.next.next; else prev = prev.next; // ✅
```

## 47. `==` vs `.equals` on nodes
> **In one line:** node checks like "same node?" or cycle detection use ==, because different nodes can hold equal values.
>
> **Picture:** twins with the same name are still two people.

Cycle detection and "same node?" checks need `==` (the same box). Two different nodes can hold equal values.

## 48. `LinkedList<Integer>.remove(1)` vs `remove(Integer.valueOf(1))`
> **In one line:** on a List<Integer>, remove(1) removes index 1, remove(Integer.valueOf(1)) removes the value 1.
>
> **Picture:** removing the second person in line versus removing the person called One.

`remove(int)` removes the element at **index** 1; `remove(Object)` removes the first element **equal to** 1. Same trap on `ArrayList`.

## 49. Circular lists never reach `null`
> **In one line:** a circular list never reaches null, so loop until you are back at the start.
>
> **Picture:** running round a track looking for the finish line.

`while (p != null)` spins forever. Use `do { ... } while (p != start)` or count the nodes.


## 50. Height in nodes vs height in edges (Day 22)
> **In one line:** say whether height counts nodes or edges: one node is height 1 or height 0.
>
> **Picture:** counting floors versus counting staircases.

A single node has height **1** (counting nodes) or **0** (counting edges). Diameter is usually asked in **edges**. Say which one you use before you code.

## 51. Min depth is not `1 + min(l, r)` (Day 22)
> **In one line:** min depth must end at a real leaf; a node with one child is not a leaf.
>
> **Picture:** a path that stops at a wall is not a way out.

```java
return 1 + Math.min(minDepth(n.left), minDepth(n.right)); // ❌ a node with one child looks like a leaf
if (n.left == null) return 1 + minDepth(n.right);          // ✅ only a real leaf ends a path
if (n.right == null) return 1 + minDepth(n.left);  // same idea for a missing right child
return 1 + Math.min(minDepth(n.left), minDepth(n.right));  // both children exist: take the shorter side
```

## 52. BFS level loop: snapshot the size first (Day 22)
> **In one line:** in a BFS level loop, save q.size() before the loop, because the queue grows while you add children.
>
> **Picture:** counting today's guests before tomorrow's start arriving.

```java
for (int i = 0; i < q.size(); i++) { ... q.offer(child); } // ❌ q.size() grows while you loop
int size = q.size(); for (int i = 0; i < size; i++) { ... } // ✅ exactly this level
```

## 53. Right side view is not "always go right" (Day 22)
> **In one line:** the right side view takes the last node of each level, which can be a left child.
>
> **Picture:** people seen from the right side of a stage, even if they stand on the left.

A left child is visible when nothing is to its right on its level. Take the **last** node of each BFS level.

## 54. Validating a BST against children only (Day 23)
> **In one line:** a valid BST needs every key in a subtree inside a range, not just bigger or smaller than its parent.
>
> **Picture:** a family rule that applies to all grandchildren, not only children.

`left.key < node.key < right.key` at every node is **not enough**: every key in the right subtree must also be bigger than every ancestor it sits to the right of. Pass `(lo, hi)` down, or check a strictly increasing inorder. Use `long` bounds so a node holding `Integer.MAX_VALUE` isn't rejected.

## 55. Recursive BST code that forgets to re-link (Day 23)
> **In one line:** recursive BST insert or delete must store the returned node back into the link.
>
> **Picture:** building a new room and forgetting to put in a door to reach it.

```java
insert(node.left, x);              // ❌ the new node is created and lost
node.left = insert(node.left, x);  // ✅ the call below may replace the link
```

## 56. "BST = O(log n)" only when balanced (Day 23)
> **In one line:** a BST is O(log n) only when balanced; sorted input turns it into a long chain.
>
> **Picture:** a family tree where everyone has exactly one child.

Sorted keys (timestamps, auto-increment ids) turn a plain BST into a linked list: O(n) per operation and a `StackOverflowError` for recursive code. In production use `TreeMap` / `TreeSet` (red-black tree).

## 57. Unboxing `null` from `TreeMap` (Day 23)
> **In one line:** TreeMap methods like floorKey return null when nothing fits, so do not unbox into an int.
>
> **Picture:** asking for the nearest smaller shoe size when none exists.

```java
int f = map.floorKey(x);          // ❌ NullPointerException when nothing is <= x
Integer f = map.floorKey(x);      // ✅ then check f != null
```
Same for `ceilingKey`, `lowerKey`, `higherKey`, `get`, `firstKey` on an empty map (that one throws `NoSuchElementException`).

## 58. `TreeSet` / `TreeMap` duplicates come from the comparator (Day 23)
> **In one line:** TreeSet and TreeMap decide duplicates by the comparator, never by equals.
>
> **Picture:** a guest list sorted by first name that turns away a second Ravi.

They never call `equals`. A comparator that compares only `name` silently drops a second employee with the same name. Add a tie-breaker: `.thenComparing(Employee::id)`.

## 59. `headMap(k)` excludes k, `tailMap(k)` includes it, and both are live views (Day 23)
> **In one line:** headMap(k) leaves out k, tailMap(k) keeps k, and both are live windows onto the same map.
>
> **Picture:** a window into a room: clearing the view clears the room.

Clearing a view clears the original map. Copy with `new TreeMap<>(map.headMap(k))` if you need a snapshot.

## 60. A `PriorityQueue` is not sorted (Day 24)
> **In one line:** printing a PriorityQueue shows its heap array, not sorted order; only polling gives sorted order.
>
> **Picture:** a pile where only the top item is guaranteed to be the smallest.

`System.out.println(pq)` and `for (x : pq)` show the internal heap array, like `[1, 4, 2, 9, 8, 7]`. Only repeated `poll()` returns elements in order.

## 61. Top-K largest uses a MIN-heap (Day 24)
> **In one line:** for the k largest items keep a min-heap of size k and drop its smallest.
>
> **Picture:** a team of k players where the weakest is first to be swapped out.

Keep k items; the root is the weakest of them, the one to throw out. A max-heap of everything works but costs O(n) memory. Top-K **smallest** is the mirror: a max-heap of size k.

## 62. siftDown goes to the SMALLER child (Day 24)
> **In one line:** siftDown swaps with the smaller child in a min-heap, not always the left one.
>
> **Picture:** a heavy stone sinking past the lighter of two stones below it.

Comparing only with the left child (or picking the bigger one in a min-heap) leaves a bigger value above a smaller one. Check `right < size` before reading the right child.

## 63. `peek()` / `poll()` return `null`, `element()` / `remove()` throw (Day 24)
> **In one line:** peek and poll return null on an empty queue; element and remove throw.
>
> **Picture:** an empty letterbox: one friend says "nothing", another shouts.

```java
int top = pq.peek();          // ❌ NullPointerException on an empty queue (unboxing null)
Integer top = pq.peek();      // ✅ then check top != null
```

## 64. `addAll` is not heapify (Day 24)
> **In one line:** new PriorityQueue<>(list) builds the heap in O(n); addAll adds one at a time in O(n log n).
>
> **Picture:** building a pyramid all at once versus inserting bricks one by one.

`new PriorityQueue<>(list)` builds the heap in O(n). `pq.addAll(list)` offers one element at a time: O(n log n) in the worst case.

## 65. Mutating a key inside a heap or a `TreeMap` (Days 23 and 24)
> **In one line:** changing a key while it sits in a heap or TreeMap breaks it; remove, change, then re-insert.
>
> **Picture:** moving a book's spine label while it sits on a sorted shelf.

Neither structure notices. Remove, change, re-insert; or keep the objects immutable and use lazy deletion.

## 66. Undirected edges go into BOTH lists (Day 25)
> **In one line:** an undirected edge must be added to both vertices' lists.
>
> **Picture:** a two-way road drawn on only one town's map.

```java
adj.get(u).add(v);                       // ❌ only u knows about v: BFS from v never reaches u
adj.get(u).add(v); adj.get(v).add(u);    // ✅ undirected
```

## 67. Mark visited on ENQUEUE in BFS (Day 25)
> **In one line:** in BFS, mark a vertex visited when you add it to the queue, not when you take it out.
>
> **Picture:** stamping a ticket when someone joins the queue so they cannot join twice.

Marking when you poll lets a vertex be offered once per neighbour that sees it first: the answer is still right, but the queue can hold O(E) entries and work repeats.

## 68. "Visited" is not a cycle in a directed graph (Day 25)
> **In one line:** in a directed graph, seeing a vertex again is not a cycle; only an edge back to the current path is.
>
> **Picture:** two roads to the same shop is not going round in a circle.

`0 → 1, 0 → 2, 1 → 2` reaches 2 twice with no cycle. Only an edge to a **grey** (on the current path) vertex is a cycle.

## 69. Graph search from vertex 1 only (Day 25)
> **In one line:** start a search from every unvisited vertex, because a graph can have separate pieces.
>
> **Picture:** checking every island, not just the one with the port.

A disconnected graph has other components. Components, cycle checks and bipartite checks must try **every** unvisited vertex as a start.

## 70. 1-based input, 0-based arrays (Day 25)
> **In one line:** when input numbers vertices from 1, size arrays n + 1 or subtract 1.
>
> **Picture:** house numbers that start at 1 on a street list that starts at 0.

Vertices numbered 1..n need arrays of size `n + 1` (or subtract 1 on reading). Off by one here is an `ArrayIndexOutOfBoundsException` on vertex n.

## 71. DFS does not find shortest paths (Day 25)
> **In one line:** DFS finds a path, not the shortest; use BFS for fewest edges and Dijkstra for weights.
>
> **Picture:** a maze walker who follows one wall versus one who explores ring by ring.

DFS finds **a** path. Fewest edges → BFS. Weighted edges → Dijkstra (coming later in the track).

## 72. Edge direction in dependency problems (Day 26)
> **In one line:** write down what an arrow means: "b needs a" is the edge a to b.
>
> **Picture:** putting on socks before shoes: the arrow points from socks to shoes.

"b requires a" is the edge **a → b** (a first), and `indeg[b]++`. Write the meaning of an arrow as a comment before coding; most wrong answers here are reversed edges.

## 73. DFS finish order must be REVERSED (Day 26)
> **In one line:** DFS finish order puts dependants first, so reverse it for a topological order.
>
> **Picture:** stacking plates as you finish them and then eating from the top.

The finish list puts dependants first (`[5, 3, 2, 0, 1, 4]`). Reverse it, or `addFirst` into an `ArrayDeque` when a vertex finishes.

## 74. Always check Kahn's output count (Day 26)
> **In one line:** Kahn's algorithm must check that the order has n items; fewer means a cycle.
>
> **Picture:** a roll call that ends with names missing.

`order.size() < n` means a cycle. Without the check you get a partial order and some tasks are silently never run.

## 75. Earliest start uses MAX, not SUM or MIN (Day 26)
> **In one line:** a task's earliest start is the max over its prerequisites, not their sum or min.
>
> **Picture:** the bus leaves only when the slowest friend arrives.

A step waits for its **slowest** prerequisite: `start[v] = Math.max(start[v], start[u] + dur[u])`. The total time is the longest chain, not the sum of all durations.

## 76. Dijkstra needs weights ≥ 0 (Day 27)
> **In one line:** Dijkstra needs weights of zero or more; negative weights need Bellman-Ford.
>
> **Picture:** a road that pays you to drive on it breaks the shortest-route rule.

Check the constraints before choosing. Negative weights: Bellman–Ford, or topological order if it is a DAG. Never "add a constant to every edge".

## 77. The stale check in lazy Dijkstra (Day 27)
> **In one line:** in lazy Dijkstra, skip a popped entry whose distance is bigger than the best known.
>
> **Picture:** throwing away an old, out-of-date ticket.

`if (top[0] > dist[u]) continue;` straight after `poll()`. In the measured run, 31% of the pops were stale.

## 78. Long distances, safe INF, `Long.compare` (Day 27)
> **In one line:** keep distances in long, use a safe INF like Long.MAX_VALUE / 4, and compare with Long.compare.
>
> **Picture:** a measuring tape long enough that adding one more step never wraps around.

`long[] dist`, `INF = Long.MAX_VALUE / 4`, comparator `Long.compare(a[0], b[0])`. `(int) (3_000_000_000L - 1)` is negative.

## 79. "At most K edges" needs a copy per round (Day 27)
> **In one line:** "at most K edges" needs a fresh copy of the distances each round.
>
> **Picture:** each round of a relay uses only last round's results.

In-place Bellman–Ford can chain several edges in one round (quiz Part 6, Q3: printed 200 instead of 500).

## 80. Dijkstra marks a vertex final on POP, not on push (Day 27)
> **In one line:** Dijkstra treats a vertex as final when it is popped, not when it is pushed.
>
> **Picture:** a race result is final only when the runner crosses the line.

BFS marks visited on push; Dijkstra must not, because a cheaper entry for the same vertex can arrive later.

## 81. Say the DP state in words before coding (Day 28)
> **In one line:** say what dp[i] means in words before coding; the base cases follow from that sentence.
>
> **Picture:** writing the title of a recipe before listing its steps.

"dp[i] = ways to stand on step i." The base cases follow from that sentence (`dp[0] = 1`, not 0). A shifted meaning gives a shifted answer (quiz Part 7, Q3).

## 82. Coin counting: the loop order decides what you count (Day 28)
> **In one line:** coins in the outer loop count combinations, amount in the outer loop counts ordered ways.
>
> **Picture:** counting baskets of fruit versus counting the orders you could pick them.

Coins outside = combinations; amount outside = ordered sequences. {1, 2}, amount 3: 2 vs 3.

## 83. Kadane must not allow an empty window (Day 28)
> **In one line:** Kadane starts from the first element and never allows an empty window.
>
> **Picture:** the best score must come from a real game, not from not playing.

Start with `end = best = a[0]` and `end = max(a[i], end + a[i])`. Clamping at 0 prints 0 for all-negative input.

## 84. Memoised recursion: depth and markers (Day 28)
> **In one line:** memoised recursion still uses deep call chains; tabulate for big n and do not use 0 as "unknown" if 0 is a real answer.
>
> **Picture:** a notebook of answers that still needs you to climb every stair once.

Depth = the chain of states (overflowed at 10,000 here). Tabulate for big n. Don't use 0 as "unknown" if 0 is a real answer. Never recurse inside `computeIfAbsent`.

## 85. 1D knapsack loop direction (Day 29)
> **In one line:** 0/1 knapsack in one array loops capacity downwards; upwards reuses items.
>
> **Picture:** filling a bag from the top so you never pack the same item twice.

0/1 (each item once): capacity **downwards**. Upwards silently allows reuse (quiz Part 8, Q1: printed 9 instead of 7).

## 86. Edit distance needs its base row and column (Day 29)
> **In one line:** edit distance needs dp[i][0] = i and dp[0][j] = j before filling the table.
>
> **Picture:** the first row and column of a times table must be filled in first.

`dp[i][0] = i`, `dp[0][j] = j`. LCS's zero base comes free; edit distance's does not (quiz Part 8, Q2: printed 0 instead of 1).

## 87. `dp[i][j]` is about the first i characters (Day 29)
> **In one line:** dp[i][j] is about the first i and j characters, so the last character is charAt(i - 1).
>
> **Picture:** the 3rd person in line is at index 2.

The last character is `charAt(i − 1)`. Size the table (n + 1) × (m + 1).

## 88. Check the table's memory before coding (Day 29)
> **In one line:** work out a DP table's memory first: an int table needs 4 x n x m bytes.
>
> **Picture:** checking the cupboard is big enough before buying the boxes.

4 · n · m bytes for `int`. 20,000 × 20,000 ≈ 1.6 GB. Use two rows when only the number is needed. You can't walk back through a rolled table.

## 89. A greedy rule that "works on the examples" (Day 30)
> **In one line:** a greedy rule that passes the examples can still be wrong; test it against brute force.
>
> **Picture:** a shortcut that worked twice can still lead into a dead end.

Try to break it with tiny inputs, or compare with brute force. "Earliest start first" failed 14% of random inputs (measured).

## 90. Sort by end to keep the most; sort by start to merge (Day 30)
> **In one line:** sort intervals by end to keep the most, by start to merge.
>
> **Picture:** choosing meetings that finish earliest versus joining meetings that start together.

Most non-overlapping / fewest removals / fewest probes: by **end**. Merge / cover: by **start**.

## 91. Merging intervals: extend with `max` (Day 30)
> **In one line:** when merging intervals, extend the end with max, or a smaller interval shrinks the block.
>
> **Picture:** a big umbrella should not shrink because a small one is under it.

`last[1] = Math.max(last[1], cur[1])`. Without `max`, a window inside another one shrinks it (quiz Part 9, Q1).

## 92. `clone()` of a 2D array is shallow (Day 30)
> **In one line:** clone() of a 2D array copies the outer array only; the rows are shared.
>
> **Picture:** photocopying a folder's index page while the pages inside stay the same.

The outer order is independent, but the rows are shared. Copy rows (`new int[]{...}`) before changing them.

## 93. Copy the path when you store it (Day 31)
> **In one line:** when storing a backtracking path, store a new copy of it.
>
> **Picture:** photographing the path before you erase your footprints.

`out.add(new ArrayList<>(path))`. Storing `path` itself gives `[[], [], [], []]`.

## 94. Undo by index on `List<Integer>` (Day 31)
> **In one line:** undo with path.remove(path.size() - 1); remove(x) with an int removes index x.
>
> **Picture:** taking the last bead off a string, not the bead with number x.

`path.remove(path.size() - 1)`. `path.remove(x)` with an `int` removes **index** x (quiz Part 10, Q2: `IndexOutOfBoundsException`).

## 95. Undo everything you changed (Day 31)
> **In one line:** undo everything the choose step changed: the path, the used array and any grid cell.
>
> **Picture:** tidying every toy you took out, not just one.

If "choose" changed `path` **and** `used[]` (or a grid cell), "unchoose" must restore both.

## 96. Duplicate answers from repeated values (Day 31)
> **In one line:** to avoid duplicate answers with repeated values, sort and skip equal values at the same level.
>
> **Picture:** not picking the same flavour twice from one row.

Sort, then skip at the same level: `i > start && a[i] == a[i-1]` (subsets/combinations) or `a[i] == a[i-1] && !used[i-1]` (permutations).

## 97. A trie path is not a word (Day 32)
> **In one line:** a trie search must check the end-of-word mark; reaching the last letter only proves a prefix.
>
> **Picture:** a road to a town is not the town itself.

`search` must return `end[node]`, not `true` after the loop. Otherwise `ord` is "found" after inserting `order` (quiz Part 11, Q1).

## 98. Check the alphabet before `ch - 'a'` (Day 32)
> **In one line:** check that a character is in the alphabet before using ch - 'a' as an index.
>
> **Picture:** a locker key that only fits lockers a to z.

`'O' - 'a'` is −18: `ArrayIndexOutOfBoundsException` (quiz Part 11, Q2). Normalise with `toLowerCase` or reject other characters.

## 99. Delete only what is stored (Day 32)
> **In one line:** before deleting from a trie, check the word is really stored, or the prefix counts go wrong.
>
> **Picture:** crossing a name off a list that was never on it.

Check `cnt > 0` before decreasing `pass` along the path. Otherwise every prefix count goes wrong.

## 100. Prefix range in a `TreeSet` (Day 32)
> **In one line:** for a prefix range in a TreeSet use p + '\uffff' as the upper end, not p + 'z'.
>
> **Picture:** a shelf section that must run to the very end of the alphabet, past z.

`subSet(p, p + 'z')` misses `p + "z..."` (quiz Part 11, Q3). Use `p + '\uffff'` as the exclusive upper bound, and remember `size()` of the view walks it.

## 101. Millions of tiny arrays (Day 32)
> **In one line:** millions of tiny arrays (one per trie node) are slow; one flat int array is faster.
>
> **Picture:** one big egg tray instead of a box for every egg.

`new int[n * 31 + 1][2]` creates one object per node. A flat `int[]` was 3× faster (measured).

## 102. Compare roots, not parents (Day 33)
> **In one line:** in union-find, compare find(a) with find(b), never parent[a] with parent[b].
>
> **Picture:** asking who the family head is, not who your parent is.

`parent[a] == parent[b]` can be `false` for two connected nodes (quiz Part 12, Q1). Always `find(a) == find(b)`.

## 103. Link roots, read sizes at roots (Day 33)
> **In one line:** link roots to roots and read sizes only at roots.
>
> **Picture:** merging two clubs by having their presidents shake hands.

`parent[find(a)] = find(b)`, and `size[find(x)]`. `size[x]` for a non-root is stale.

## 104. Recursive `find` can overflow (Day 33)
> **In one line:** recursive find can overflow on long chains; use union by size or a loop.
>
> **Picture:** a chain of "ask my boss" that is 100,000 people long.

Without union by size, a chain made the recursive version throw `StackOverflowError` at 100,000 (measured). Write `find` with loops.

## 105. Comparator by subtraction (Day 33)
> **In one line:** a comparator by subtraction overflows for big weights; use Integer.compare.
>
> **Picture:** a scale that breaks when both sides are very heavy.

`(x, y) -> x[2] - y[2]` overflows for big weights and sorts `2000000000 -2000000000 0` (quiz Part 12, Q2). Use `Integer.compare`.

## 106. Check that Kruskal took n − 1 edges (Day 33)
> **In one line:** Kruskal must end with n - 1 edges, or the graph was not connected.
>
> **Picture:** a bridge plan that leaves one island unreached.

Otherwise the graph is disconnected and there is no spanning tree.

## 107. Fenwick trees are 1-based (Day 34)
> **In one line:** Fenwick trees count from 1; index 0 makes the update loop run forever.
>
> **Picture:** a ladder whose first rung is number 1.

`0 & -0` is 0, so `add(0, d)` never moves and loops forever (quiz Part 13, Q1). Shift indices by one.

## 108. The neutral element depends on the operation (Day 34)
> **In one line:** the "nothing here" value depends on the operation: 0 for sum, MAX_VALUE for min, MIN_VALUE for max.
>
> **Picture:** an empty score sheet means different things in different games.

0 for sum and gcd, `Integer.MAX_VALUE` for min, `Integer.MIN_VALUE` for max. Returning 0 from a min tree's "no overlap" case printed 0 instead of 3 (quiz Part 13, Q2).

## 109. Fenwick only for operations you can undo (Day 34)
> **In one line:** a Fenwick tree only works for operations you can undo, like sum; min and max need a segment tree.
>
> **Picture:** you can take back money but not take back "the tallest person".

Range = `prefix(r) − prefix(l − 1)` needs subtraction. Min, max and gcd need a segment tree.

## 110. Set vs add in a Fenwick tree (Day 34)
> **In one line:** a Fenwick add takes a change amount; to set a value, add the difference and keep the array.
>
> **Picture:** telling the bank "add 50", not "make it 200".

`add` takes a delta. For `a[i] = v`, add `v − a[i]` and keep the array.

## 111. Push lazy values before visiting children (Day 34)
> **In one line:** in a lazy segment tree, push pending updates down before visiting children.
>
> **Picture:** passing on the message before the children answer questions.

Otherwise children answer with values that are missing the pending updates.

## 112. `Scanner` for big input (Days 33 and 34)
> **In one line:** Scanner is slow for millions of numbers; use BufferedReader or an own byte buffer.
>
> **Picture:** a librarian who checks every book against a rulebook before handing it over.

Measured for 2 × 10⁶ integers: `Scanner` 780–956 ms, `BufferedReader` 209–232 ms, an own `byte[]` buffer 30–35 ms.

## 113. Bracket bit expressions (Day 35)
> **In one line:** bracket bit expressions: write (x & 1) == 0, because == binds tighter than &.
>
> **Picture:** brackets in maths that say "do this first".

`x & 1 == 0` doesn't compile: `==` binds tighter than `&`. Write `(x & 1) == 0`, `(x & mask) != 0`.

## 114. `1 << 40` is an `int` shift (Day 35)
> **In one line:** 1 << 40 is an int shift (distance mod 32), so write 1L << 40 for long.
>
> **Picture:** a clock with only 32 marks: hour 40 lands on 8.

Shift distances are mod 32, so it's `1 << 8` = 256, even when stored into a `long` (quiz Part 14, Q1). Write `1L << 40`.

## 115. Check a bit with `!= 0`, not `== 1` (Day 35)
> **In one line:** test a bit with != 0, not == 1, because the result keeps the bit's place value.
>
> **Picture:** a light on the 4th switch shows as 8, not as 1.

`(x & (1 << i)) == 1` is false for every i > 0 (quiz Part 14, Q2).

## 116. `/0` masks and `-1 << 32` (Day 35)
> **In one line:** -1 << 32 is still -1 because shift distances wrap, so treat k = 0 masks specially.
>
> **Picture:** turning a 32-mark dial all the way round and ending where you started.

`-1 << 32` is −1, not 0. Special-case k = 0 when building `-1 << (32 − k)`.

## 117. `isPowerOfTwo(0)` (Day 35)
> **In one line:** isPowerOfTwo must reject 0, because 0 & (0 - 1) is also 0.
>
> **Picture:** an empty basket that passes the "one apple" test by mistake.

`0 & (0 − 1)` is 0. Require `n > 0`.

## 118. `String.indexOf` is O(n·m) in the worst case (Day 36)
> **In one line:** String.indexOf is the simple scan: fast on normal text but O(n x m) on nasty inputs.
>
> **Picture:** checking every starting point when the text is all the same letter.

It's the naive scan, tuned with vector instructions: fastest on normal text, but 1.1 s measured on 1 MB of `a`s with a 5,001-char pattern. For repetitive or attacker-controlled input, use KMP or Z (O(n + m)).

## 119. KMP after a match: `k = pi[k − 1]`, not `k = 0` (Day 36)
> **In one line:** after a KMP match continue from pi[k - 1], not 0, to find overlapping matches.
>
> **Picture:** after finding "aa" you can reuse its last letter for the next "aa".

Resetting to 0 misses overlapping matches: "aa" in "aaaa" is 3 matches, not 2.

## 120. `if` instead of `while` for the KMP fall back (Day 36)
> **In one line:** the KMP fall back must be a while loop, not a single if.
>
> **Picture:** stepping back more than one stair when needed.

One fall back may not be enough. Keep falling back while `k > 0` and the next char doesn't match.

## 121. Negative values in rolling hashes (Day 36)
> **In one line:** in a rolling hash, add M before taking % M, because Java's % can be negative.
>
> **Picture:** adding a full lap so the runner is never behind the start line.

`(h − x) % M` can be negative in Java (the remainder takes the left side's sign, Day 3). Write `((h − x) % M + M) % M`, and keep hashes in `long` so `h * B` can't overflow.

## 122. Equal hash ≠ equal string (Day 36)
> **In one line:** equal hashes do not prove equal strings ("Aa" and "BB"); confirm with equals.
>
> **Picture:** two people with the same birthday are not the same person.

`"Aa".hashCode() == "BB".hashCode()` (2112). Confirm with `regionMatches` / `equals`, or use two moduli.

## 123. Z-search without a safe separator (Day 36)
> **In one line:** a Z-search needs a separator that never appears in the text.
>
> **Picture:** a wall between the pattern and the text so letters do not mix.

Without a separator (or with one that occurs in the text) z-values run past the pattern into the text and report false matches. Use a char that appears in neither string, like `'\u0000'`.


## 124. Floyd–Warshall with k as the inner loop (Day 37)
> **In one line:** Floyd-Warshall must loop over the middle stop k on the outside.
>
> **Picture:** adding one new transfer city at a time to every route.

The three loops look symmetric, but k (the allowed middle stop) **must** be outermost. Measured: 50 to 64% of cells wrong otherwise.

## 125. Bridges `>` vs cut points `>=` (Day 37)
> **In one line:** a bridge needs low[v] > tin[u], a cut point needs low[v] >= tin[u].
>
> **Picture:** a bridge is the only road; a cut town is the only crossroads.

Bridge: `low[v] > tin[u]`. Cut point: `low[v] >= tin[u]` (and the root needs 2+ DFS children). Skip the parent **edge id** for bridges, or parallel cables break it.

## 126. Kosaraju pass 2 on the wrong graph (Day 37)
> **In one line:** Kosaraju's second pass runs on the reversed graph in decreasing finish order.
>
> **Picture:** walking the roads backwards so you stay inside one neighbourhood.

Pass 2 runs on the **reversed** graph in **decreasing** finish order. Using the original graph merges SCCs that only reach each other one way.

## 127. Storing values instead of indexes on a monotonic stack (Day 38)
> **In one line:** a monotonic stack should store indexes, not values, so distances and window edges are known.
>
> **Picture:** writing seat numbers, not just names, on the queue list.

You lose distances ("days until warmer") and can't tell when a deque front has left the window. Push `i`, read `a[i]`.

## 128. Forgetting the histogram sentinel (Day 38)
> **In one line:** the largest-rectangle stack needs a sentinel at the end to measure bars still waiting.
>
> **Picture:** a final whistle so every player still on the field is counted.

Bars still on the stack at the end never get measured: a rising histogram 1, 2, 3 would give 0. Run i to n with height 0 at i = n.

## 129. Double-counting ties in contribution sums (Day 38)
> **In one line:** in contribution sums, use strictly smaller on one side and smaller-or-equal on the other to count ties once.
>
> **Picture:** two referees agreeing who scores a shared goal.

Sum of subarray minimums: previous **strictly** smaller on one side, next smaller **or equal** on the other. Strict on both sides counts tied subarrays twice.

## 130. Closed vs half-open intervals (Day 39)
> **In one line:** decide first if touching intervals overlap; with half-open intervals they do not.
>
> **Picture:** does a meeting ending at 10 clash with one starting at 10?

Decide first whether 9–10 and 10–11 overlap. Half-open: `a.s < b.e && b.s < a.e`, and in a sweep, ends come before starts at equal times.

## 131. `last.e = cur.e` when merging (Day 39)
> **In one line:** when merging intervals the end becomes the max of both ends.
>
> **Picture:** a big umbrella should not shrink because a small one is under it.

Must be `Math.max(last.e, cur.e)`: [1, 10] followed by [2, 3] would shrink the block to [1, 3].

## 132. Difference array of size n (Day 39)
> **In one line:** a difference array needs size n + 1, because it writes at r + 1.
>
> **Picture:** one extra parking spot for the car that leaves at the end.

`diff[r + 1]` overflows the array when r = n − 1. Allocate n + 1 (or n + 2 for 1-indexed).

## 133. Printing `tails` as the LIS (Day 40)
> **In one line:** the LIS tails array gives only the length; rebuild the sequence with parent links.
>
> **Picture:** a scoreboard of best times is not the list of winners.

`tails` is only good for the length; for `[3, 4, 1]` it ends as `[1, 4]`. Rebuild with tail indexes and parent links.

## 134. Interval DP filled in the wrong order (Day 40)
> **In one line:** interval DP must be filled by length, so smaller pieces are ready first.
>
> **Picture:** solving short puzzles before the long ones built from them.

Loop by **length** (or i downward, j upward). With i and j both ascending, `dp[k+1][j]` isn't ready yet.

## 135. `Arrays.binarySearch` and duplicates (Day 40)
> **In one line:** Arrays.binarySearch returns any matching index; write a lower bound for the first one.
>
> **Picture:** asking where a friend sits and getting any seat they booked.

It returns **any** matching index, not the first. For "first index ≥ x", write a lower bound.

## 136. `%` on negative numbers (Day 41, Mock 4)
> **In one line:** Java's % can be negative, so use Math.floorMod for buckets and clock maths.
>
> **Picture:** walking backwards round a clock and still landing on a real hour.

`-7 % 3` is −1 in Java, so residue buckets and "clock" answers go wrong. Use `Math.floorMod(x, k)` whenever x can be negative.

## 137. Modular "division" with `/` (Day 41)
> **In one line:** you cannot divide with / after taking mod p; multiply by the modular inverse instead.
>
> **Picture:** a remainder has forgotten what the full number was.

`(a / b) % p` is wrong once a was reduced mod p. Multiply by the inverse: `a * pow(b, p - 2) % p`, and only when p is prime and b is not a multiple of p.

## 138. Overflow inside a product loop (Day 41, Mock 4)
> **In one line:** products like a * b / g overflow; divide first or check before multiplying.
>
> **Picture:** cutting the cake before you weigh each slice.

`lcm = a * b / g`, `prod *= p`, `q *= p` all wrap near 10¹⁸. Divide first (`a / g * b`), or check `prod > n / p` **before** multiplying.

## 139. Fermat inverse with a non-prime modulus (Day 41)
> **In one line:** the Fermat inverse b^(m - 2) works only for a prime modulus; otherwise use extended Euclid.
>
> **Picture:** a master key that only fits prime-numbered doors.

1337 = 7 × 191 and 10⁹ are not prime, so `b^(m−2)` is not an inverse. Use extended Euclid, and check gcd(b, m) = 1.

## 140. nCr tables sized to n instead of the largest top value (Day 41, Mock 4)
> **In one line:** size nCr tables to the largest top value used, not just n.
>
> **Picture:** a ladder that must reach the highest window, not the first floor.

Grid paths need C(r + c − 2, ·): with r, c ≤ 10⁶ the tables must reach 2 × 10⁶. Size them to the largest argument you will ever pass to `fact[]`.

## 141. Returning or throwing from `finally` (Day 42)
> **In one line:** never return or throw from finally; it hides the real result and exceptions.
>
> **Picture:** a cleaner who throws away the parcel along with the rubbish.

It silently replaces the try's return value **and** discards its exception. Keep finally for cleanup only; never `return` or `throw` there.

## 142. Losing the cause when wrapping (Day 42)
> **In one line:** when wrapping an exception, pass the cause so the original stack trace survives.
>
> **Picture:** forwarding a complaint with the original letter attached.

`throw new ServiceException(e.getMessage())` drops the original stack trace. Always pass it: `new ServiceException("context", e)`.

## 143. Hand-written close in finally (Day 42)
> **In one line:** use try-with-resources instead of closing by hand in finally.
>
> **Picture:** a door that shuts itself behind you.

An exception from `close()` masks the real one, and a null check is easy to forget. Use try-with-resources: reverse-order closing and suppressed exceptions come for free.

## 144. "finally only runs when an exception happens" (Day 42)
> **In one line:** finally runs on every exit: normal end, return, break, continue and exceptions.
>
> **Picture:** the lights go off whenever anyone leaves the room, however they leave.

It runs on **every** exit: normal end, return, break, continue, and caught exceptions, including at every outer level the call returns through. Only JVM exit skips it.

## 145. Adding to a `List<? extends T>` (Day 43)
> **In one line:** a List<? extends T> is read-only (except null); use super for writing.
>
> **Picture:** a box labelled "some kind of fruit" that you cannot safely add an apple to.

It's read-only (except `null`) because it might be a list of a sibling subtype. Producer → `extends` (read), consumer → `super` (write), both → plain `T`.

## 146. Raw types and unchecked casts (Day 43)
> **In one line:** raw types and unchecked casts compile but fail later at a read; never use raw types.
>
> **Picture:** a jar with no label that someone fills with salt instead of sugar.

`List raw = names; raw.add(42);` compiles with a warning, then fails much later at a read. Never use raw types; treat unchecked warnings as errors.

## 147. `new T[n]` / `new T()` (Day 43)
> **In one line:** you cannot write new T[n] or new T() because T is erased at run time.
>
> **Picture:** a mould with no shape: Java forgets T when the program runs.

Erasure means T is unknown at run time. Use `(T[]) new Object[n]` kept private, `Array.newInstance(cls, n)`, or pass a `Supplier<T>`.

## 148. Mutating a key inside a HashMap or HashSet (Day 44)
> **In one line:** changing a field used by hashCode while the key is in a HashMap makes it unreachable.
>
> **Picture:** moving a parcel's address label after it is sorted into a bin.

The entry stays in the old bucket and becomes unreachable (but still counted). Keys must be immutable, or at least never change the fields used by `equals`/`hashCode` while inside.

## 149. Comparator inconsistent with equals in sorted collections (Day 44)
> **In one line:** a TreeSet or TreeMap treats compare == 0 as a duplicate, even if equals says different.
>
> **Picture:** a sorter who only checks price and throws out a second item with the same price.

`TreeSet`/`TreeMap` treat `compare == 0` as a duplicate: a price-only comparator or a case-insensitive one silently drops elements. Add a tie-breaker (an id) when you need all elements.

## 150. Expecting order from HashMap, HashSet or PriorityQueue iteration (Day 44)
> **In one line:** HashMap, HashSet and PriorityQueue iteration order is not sorted or stable; use LinkedHashMap or TreeMap for order.
>
> **Picture:** a jumbled drawer that gets jumbled differently after tidying.

Hash order is bucket order (it changes on resize); PriorityQueue iterates its heap array. Use `LinkedHashMap`, `TreeMap`, or poll in a loop.

## 151. `new HashMap<>(n)` doesn't hold n entries without resizing (Day 44)
> **In one line:** new HashMap<>(n) still resizes after 0.75n entries; use HashMap.newHashMap(n).
>
> **Picture:** a hall booked for 100 that becomes crowded at 75.

It sets capacity ≈ n, so it resizes after 0.75n entries. Use `HashMap.newHashMap(n)` (Java 19+) for n expected entries.

## 152. Long `andThen` chains overflow the stack (Day 45)
> **In one line:** building f = f.andThen(step) in a long loop nests calls and can overflow the stack.
>
> **Picture:** stacking 10,000 boxes inside each other.

Building a pipeline with `f = f.andThen(step)` in a loop nests one call per step: 10,000 steps threw `StackOverflowError` on JDK 21 (5,000 worked). For long, data-driven chains, keep a `List` of steps and loop over it.

## 153. `orElse(expensive())` always runs `expensive()` (Day 45)
> **In one line:** orElse(expensive()) always runs expensive(); use orElseGet for lazy defaults.
>
> **Picture:** cooking the backup dinner even when the first one is ready.

Arguments are evaluated before the call, so the default is built even when the Optional has a value. Use `orElseGet(() -> expensive())` (practice problem 7 counts the wasted calls).

## 154. Recursive `computeIfAbsent` for memoisation (Day 45)
> **In one line:** a recursive computeIfAbsent changes the map inside itself and can throw ConcurrentModificationException.
>
> **Picture:** rebuilding a shelf while taking a book off it.

`memo.computeIfAbsent(n, k -> 1 + f(next(k)))` changes the HashMap inside its own mapping function: `ConcurrentModificationException` (Java 9+). Use get/compute/put, or an iterative path fill (practice problem 5).

## 155. Putting required work in `peek` or `map` before `count()` (Day 46)
> **In one line:** count() may skip peek and map on a sized stream, so do not put required work there.
>
> **Picture:** a teacher who counts the class from the register without calling names.

Since Java 9, `count()` on a sized pipeline with no filter returns the size without running `peek`/`map`. Side effects belong in `forEach` or a loop, never in `peek`.

## 156. A fake identity or a non-associative operator in `reduce` (Day 46)
> **In one line:** reduce needs a true identity and an associative operator, or parallel results go wrong.
>
> **Picture:** adding a starting bonus once per team instead of once overall.

`reduce(10, Integer::sum)` adds 10 once per parallel chunk (50 instead of 20 for 1..4); subtraction gives different answers when split. Use a real identity (0 for +, 1 for ×) and associative operators.

## 157. `toMap` with keys that can repeat (Day 46)
> **In one line:** toMap throws on duplicate keys unless you give a merge function.
>
> **Picture:** two students claiming the same locker.

No merge function means `IllegalStateException: Duplicate key …` the first time two elements share a key. Ask "can keys repeat?" and pass a merge function, or use `groupingBy`.

## 158. Predicting lazy execution order (Day 46)
> **In one line:** stream elements pass through all stages one at a time; sorted waits for everything.
>
> **Picture:** a factory line where each toy goes start to finish before the next.

Elements go through all stages one at a time; short-circuit terminals stop the source; `sorted` buffers everything; a second `sorted` on an already sorted stream is skipped. Practice problem 6 checks each rule against the real JDK.

## 159. Returning null from an Optional-returning method, or calling `get()` blindly (Day 47)
> **In one line:** never return null from an Optional method, and avoid calling get() without checking.
>
> **Picture:** an empty gift box is fine; no box at all breaks the party.

A null Optional makes `opt.isPresent()` throw NPE; `get()` on empty throws `NoSuchElementException: No value present`. Return `Optional.empty()`, finish chains with `orElse`/`orElseGet`/`orElseThrow`.

## 160. `final` field ≠ immutable object; records are only shallowly immutable (Day 47)
> **In one line:** a final field or a record can still point to a changeable list; it is only shallow immutability.
>
> **Picture:** a locked door with an open window.

A final reference to an ArrayList (also as a record component) can still be changed by the caller or through the accessor. Copy in with `List.copyOf`.

## 161. `unmodifiableList` is a view, not a snapshot (Day 47)
> **In one line:** unmodifiableList is a read-only view; List.copyOf gives a frozen snapshot.
>
> **Picture:** a window onto a room versus a photo of the room.

It refuses your writes but shows every later change to the base list. Use `List.copyOf` when you need a frozen copy.

## 162. `volatile` for counters, or a plain flag for stopping threads (Day 48)
> **In one line:** volatile does not make ++ atomic, and a stop flag without volatile may never be seen.
>
> **Picture:** a shared whiteboard that two people update at the same time.

volatile doesn't make `++` atomic (use `AtomicLong`/`LongAdder`); a non-volatile stop flag may never be seen by a spinning thread (use volatile or interruption).

## 163. Locking in different orders (Day 48)
> **In one line:** two threads locking the same pair of locks in different orders can deadlock; always lock in one fixed order.
>
> **Picture:** two people at a narrow door each waiting for the other.

Lock `from` then `to` deadlocks when two threads transfer in opposite directions (it was reproduced in Day 48 practice problem 4). Always lock in one global order, such as the smaller id first.

## 164. Lost task exceptions in executors (Day 48)
> **In one line:** exceptions from submit() hide in the Future until someone calls get().
>
> **Picture:** a parcel with a complaint letter that nobody opens.

`submit` stores exceptions in the Future; if nobody calls `get()`, failures are silent (and a periodic scheduled task just stops). Log inside the task or check every Future.

## 165. Check-then-act on ConcurrentHashMap (Day 48)
> **In one line:** check-then-act races even on ConcurrentHashMap; use putIfAbsent or computeIfAbsent.
>
> **Picture:** two people seeing an empty seat and both sitting down.

`if (!map.containsKey(k)) map.put(k, v)` races even on a concurrent map. Use `putIfAbsent`, `computeIfAbsent` or `merge`, and keep their functions short and free of updates to other keys.

## 166. A bound method reference to null fails at once (Day 45)
> **In one line:** a method reference on a null object, like s::length, throws NPE right away.
>
> **Picture:** booking a taxi for a person who does not exist.

With `String s = null;`, `Supplier<Integer> r = s::length;` throws NullPointerException on that line, because a bound method reference evaluates its receiver immediately. The lambda `() -> s.length()` throws only when it is called. (Quiz 4 Dec (d), Q8.)

## 167. "Fail-fast" is not a guarantee (Day 44)
> **In one line:** fail-fast iterators are best effort; some changes during a loop throw nothing.
>
> **Picture:** a smoke alarm that sometimes misses a small fire.

Removing the second-to-last element of a list inside a for-each throws NO ConcurrentModificationException: `hasNext()` returns false first and the last element is silently skipped. Never rely on CME to catch the bug; use `removeIf` or `Iterator.remove`. (Quiz 4 Dec (d), Q6.)

## 168. ThreadPoolExecutor grows past core only when the queue is full (Day 48)
> **In one line:** a ThreadPoolExecutor adds threads past core only when the queue is full.
>
> **Picture:** a shop that calls extra staff only when the waiting line is full.

Order on submit: new core thread (even if another is idle) → queue → extra thread up to max → reject. With a big or unbounded queue, max is never reached. (Mock Interview 5, problem 8.)

## 169. `String.split` drops trailing empty strings (Day 9, Mock Interview 5)
> **In one line:** split drops trailing empty strings; use split(regex, -1) to keep them.
>
> **Picture:** the last empty boxes on a shelf being thrown away.

`"1.2.3.".split("\\.")` has 3 parts, not 4, while `"1..3"` keeps the empty middle part. Use `split(regex, -1)` to keep trailing empties when the count matters for validation.

## 170. "Primitives live on the stack" (Day 49)
> **In one line:** only local primitives live on the stack; primitive fields live inside their object on the heap.
>
> **Picture:** a pencil on your desk versus a pencil inside a drawer in the storeroom.

Only **local** primitives and references live in a stack frame. A primitive **field** lives inside its object on the heap, and static values live on the heap too.

## 171. Raising -Xmx to "fix" an OutOfMemoryError (Day 49)
> **In one line:** if the heap floor after GC keeps rising, it is a leak; a bigger -Xmx only delays the crash.
>
> **Picture:** a leaking bucket: a bigger bucket only takes longer to overflow.

If the heap floor after GC keeps rising, it's a leak: more heap only delays the crash and makes the dump bigger. Read the message after the colon first (heap, Metaspace, native thread, direct memory), then dump and analyse.

## 172. -Xmx equal to the container memory limit (Day 49)
> **In one line:** -Xmx equal to the container limit leaves no room for non-heap memory, so the process gets killed.
>
> **Picture:** a suitcase packed to the brim with no space for the zip.

The JVM also uses metaspace, code cache, thread stacks, GC structures and direct buffers. The process exceeds the limit and is killed with exit code 137, with no Java error and no heap dump. Keep about 25 % headroom.

## 173. Matching whole OOM messages in log alerts (Day 49)
> **In one line:** alert on the stable OutOfMemoryError part, not the full message, which changes between versions.
>
> **Picture:** looking for the word "fire", not one exact sentence.

Messages change between Java versions: on JDK 21 direct memory reports `Cannot reserve … bytes of direct buffer memory`, not `Direct buffer memory`. Match on stable phrases.

## 174. `Files.readAllLines` on big logs (Day 50)
> **In one line:** Files.readAllLines loads the whole file into memory; stream big logs line by line.
>
> **Picture:** pouring a lake into a cup instead of drinking from the tap.

It loads the whole file into a List of Strings (several times the file size in heap): OutOfMemoryError on production logs. Stream with `Files.newBufferedReader` or `Files.lines` in try-with-resources.

## 175. Strict vs lenient decoding (Day 50)
> **In one line:** readAllLines, readString and lines throw on a bad byte; a decoder set to replace keeps going.
>
> **Picture:** a picky reader who stops at one smudge.

`Files.readAllLines`/`readString`/`lines` throw `MalformedInputException` on one bad byte; `InputStreamReader`/`FileReader` silently replace it with U+FFFD. Choose on purpose: strict for config, lenient (or ISO-8859-1) for messy logs.

## 176. Buffered output without close (Day 50)
> **In one line:** buffered output reaches the disk only on flush or close, so always close it.
>
> **Picture:** a letter written but never posted.

`BufferedWriter.write` doesn't touch the disk until the buffer fills, `flush()` or `close()`. A crash, or forgetting to close, loses the data silently (0 bytes on disk in Day 50's program).

## 177. `String.startsWith` for path checks (Day 50)
> **In one line:** check paths with Path.startsWith after normalize(), not String.startsWith.
>
> **Picture:** the street "Main Road 2" is not part of "Main Road".

`"/srv/uploads2/x".startsWith("/srv/uploads")` is true. Resolve, `normalize()`, then use `Path.startsWith`, which compares whole components.

## 178. Double-checked locking without `volatile` (Day 51)
> **In one line:** double-checked locking needs volatile, or another thread can see a half-built object.
>
> **Picture:** moving into a house whose walls are not finished.

Without `volatile` another thread can see the reference before the constructor's writes: a half-built singleton. Use the holder idiom or an enum; if you write DCL, the field must be `volatile` and read into a local once.

## 179. "Private constructor = unbreakable singleton" (Day 51)
> **In one line:** a private constructor alone does not stop reflection or deserialization; an enum singleton does.
>
> **Picture:** a locked front door with an open back door.

Reflection (`setAccessible(true)`) and deserialization both create a second instance (Day 51 program, parts 2–3). Enums are immune; otherwise guard the constructor and add `readResolve()`. Also one instance per classloader, not per JVM.

## 180. Unsubscribing while notifying from an ArrayList (Day 51)
> **In one line:** removing a listener from an ArrayList while looping can throw or silently skip one.
>
> **Picture:** taking a chair away during musical chairs.

The next `next()` throws CME, or, when the removal leaves `cursor == size`, the loop ends silently and skips the last listener (worse). Use `CopyOnWriteArrayList`, or collect removals and apply them after the loop.

## 181. Decorator order and self-invocation (Day 51)
> **In one line:** decorator order matters: Logged(Cached(db)) logs every call, Cached(Logged(db)) logs only misses.
>
> **Picture:** gift wrap inside or outside the box changes what people see first.

`Logged(Cached(db))` logs all calls, `Cached(Logged(db))` logs only misses: decide what each layer should see. Calls via `this` bypass Spring proxies, so `@Transactional`/`@Cacheable` on an internally called method do nothing.

## 182. `default` in exhaustive enum/sealed switches (Day 52)
> **In one line:** leave default out of switches over enums and sealed types so a new case causes a compile error.
>
> **Picture:** a "misc" drawer that hides new things you should have sorted.

A `default` silently swallows a new constant or subtype. Leave it out of switch expressions over enums and sealed types so the compiler lists every switch to update; at run time an unknown value then throws `MatchException`.

## 183. Null in pattern switches and record patterns (Day 52)
> **In one line:** a pattern switch without case null throws NPE, and nested record patterns never match null.
>
> **Picture:** a sorting machine that jams on an empty slot.

A pattern switch without `case null` throws NPE. Nested record patterns never match null; a nested type pattern matches null only if it covers the component type. A case can silently not match when a component is null.

## 184. Virtual-thread pinning and lost limits (Day 52)
> **In one line:** blocking inside synchronized pins a virtual thread on Java 21; use ReentrantLock.
>
> **Picture:** a worker who blocks the only door while waiting.

Blocking inside `synchronized` on Java 21 pins the carrier (800 ms vs 100 ms on Day 52). Use `ReentrantLock`. One virtual thread per request also removes the old pool's limit: protect the database with a semaphore or the pool size.

## 185. Conditional-operator and promotion types with `var` (Day 52)
> **In one line:** arithmetic promotes small types to int, and the ternary's type follows special rules, so var can surprise you.
>
> **Picture:** two small cups poured into a standard glass.

`(byte)5 + (byte)5` is `int`; `1 << 5L` is `int`; `true ? 'a' : 0` is `char`, `true ? 'a' : 70000` is `int`. `var` takes exactly that type, so check before relying on it for overloads or output.

## 186. Boundary tests vs "typical" tests (Day 53)
> **In one line:** boundary tests catch more bugs than one typical test.
>
> **Picture:** testing a bridge at its edges, not only in the middle.

One typical query killed 3 of 5 lowerBound mutants; the boundary table (below all, first, duplicates, last, above all, empty) killed 4 of 5. Always test empty, one, all equal, below/at/above each limit and "not found"; the remaining survivor was an equivalent mutant.

## 187. Order-dependent tests through static state (Day 53)
> **In one line:** tests must reset static state, or their result depends on run order.
>
> **Picture:** a classroom whiteboard nobody wipes between lessons.

The same two tests passed in one order and failed in the other because a static list leaked. Reset static state in `@BeforeEach`/`@AfterEach` or remove it; when a test fails only on the build server, run it alone, then paired with each earlier test.

## 188. Seeded, replayable random tests (Day 53)
> **In one line:** random tests need a fixed seed that is printed, so a failure can be replayed.
>
> **Picture:** writing down the dice rolls so the game can be played again.

A random test that fails without printing its seed can't be reproduced. Use `new Random(seed)`, print the seed, grow sizes from small to large so the first failure is small, and draw values in a fixed order.

## 189. assertThrows, doubles and swapped arguments (Day 53)
> **In one line:** assertThrows should name the exact exception, doubles need a delta, and expected comes first.
>
> **Picture:** checking it is the right alarm, not any alarm.

`assertThrows(Exception.class, …)` also passes on an unrelated NPE; name the specific type and check the message. Doubles need a delta. `assertEquals(expected, actual)`: swapping them makes the failure message lie.

## 190. Static initialisers run in source order (Mock Interview 6 / quiz 4 Dec (e))
> **In one line:** static fields initialise in source order, so a static instance created early sees later fields reset.
>
> **Picture:** a person signing in before the register is cleared.

`static S INSTANCE = new S();` before `static int count = 0;` makes `S.count` 0: the constructor sets it to 1, then the later initialiser resets it. Declare fields the constructor uses before the instance. (Quiz 4 Dec (e), Q7.)

## 191. A fixed Clock still has a time zone (Mock Interview 6)
> **In one line:** a fixed Clock still has a time zone, which can change the date.
>
> **Picture:** the same moment is already tomorrow in another city.

`Clock.fixed(Instant.parse("2026-12-31T20:00:00Z"), ZoneId.of("Asia/Kolkata"))` gives `LocalDate` 2027-01-01, while UTC is still 2026-12-31. Tests that pass in India can fail on a UTC build server near midnight: give the clock an explicit zone and test around midnight and year end. (Mock Interview 6, B11.)

## 192. WeakHashMap keys that never go away (quiz 4 Dec (e))
> **In one line:** a WeakHashMap drops an entry only when its key becomes unreachable; literals and interned strings stay.
>
> **Picture:** a cloakroom that keeps your coat as long as anyone still holds the ticket.

A `WeakHashMap` drops an entry only when its key becomes unreachable. String literals, interned strings, cached `Integer`s (−128..127) and enum constants stay reachable, so those entries never disappear, and a value that references its own key keeps the entry alive too. (Quiz 4 Dec (e), Q3.)

## 193. "A HashMap bucket becomes a tree at 8 entries" (Day 44, audit 5 Dec)
> **In one line:** a bucket treeifies when the 9th entry joins a bucket of 8, and only if the table has at least 64 buckets.
>
> **Picture:** a queue that only gets a proper waiting room once the 9th person arrives and the building is big enough.

With fewer than 64 buckets the map doubles its table instead, so with the default 16 buckets the first tree appears at entry 11 of one bucket (Day 44, trace 3).
**Rule:** say "more than 8 (the 9th) and capacity ≥ 64", not "at 8".

## 194. `n * (n + 1) / 2` in `int` (Day 41, audit 5 Dec)
> **In one line:** the product overflows from n = 46,341, long before the sum itself would.
>
> **Picture:** a lift that breaks while carrying two people up, even though one would fit.

```java
int n = 46341;                          // the first n that breaks
System.out.println(n * (n + 1) / 2);    // ❌ -1073716337: the product wrapped before the division
System.out.println((long) n * (n + 1) / 2); // ✅ 1073767311
```
**Rule:** cast one side to `long` before multiplying, even when the final answer fits in an `int`.

## 195. Bitmask DP memory (Day 40, audit 5 Dec)
> **In one line:** 2ⁿ states get huge fast: n = 30 with two `int` arrays needs about 8 GB.
>
> **Picture:** a cupboard that doubles in size for every extra item you own.

2³⁰ cells × 4 bytes = 4 GB per array; two arrays = 8 GB. n ≈ 20 (about 4 MB per array) is fine, n = 25 is slow, n = 30 does not fit.
**Rule:** work out 2ⁿ × bytes per cell × arrays before choosing bitmask DP.

## 196. `%.2f` and numbers like 1.005 (Day 1, audit 5 Dec)
> **In one line:** `%.2f` rounds the shortest decimal form of the double half up, so 1.005 prints 1.01 even though it is stored as 1.00499….
>
> **Picture:** rounding the price on the label, not the price in the cash register's memory.

```java
System.out.printf("%.2f %.2f%n", 1.005, 0.125); // 1.01 0.13 (checked on JDK 21)
```
**Rule:** for money, use `BigDecimal` with an explicit `RoundingMode`; don't rely on how a double "looks".

## 197. "ArrayDeque always doubles" (Day 17, audit 5 Dec)
> **In one line:** on JDK 21 an ArrayDeque roughly doubles while small and grows by 50% once it has 64 or more slots.
>
> **Picture:** a growing family that doubles the house while it is small, then adds half a house at a time.

Measured on JDK 21: 17 → 36 → 74 → 111 → 166 → 249 slots. Adds stay amortised O(1) either way.
**Rule:** "grows by a constant factor" is the safe interview answer; give the exact numbers only if asked.

## 198. "Static fields moved to the heap in Java 8" (Day 49, audit 5 Dec)
> **In one line:** static field values have lived on the heap, inside the `Class` object, since Java 7; Java 8 only replaced PermGen with Metaspace.
>
> **Picture:** the furniture moved house in 2011; in 2014 only the address book (class metadata) moved.

**Rule:** heap = objects, arrays, static values and the String pool (Java 7+); Metaspace = class metadata (Java 8+).

## 199. `sorted()` on a natural-order TreeSet and `toMap` with null values (Day 46, audit 5 Dec)
> **In one line:** `sorted()` on an already naturally sorted stream does no work at all, and `toMap` throws NPE on a null value.
>
> **Picture:** a teacher who skips re-sorting a class that is already lined up, but refuses an empty answer sheet.

```java
treeSet.stream().sorted().toList();     // 0 compareTo calls: the stream is already flagged SORTED
Stream.of("a").collect(Collectors.toMap(w -> w, w -> (String) null)); // ❌ NullPointerException
```
**Rule:** don't count on side effects inside comparators; filter out nulls before `toMap`.

## 200. `System.console()` is null in IDEs and pipes on JDK 21 (Day 50, audit 5 Dec)
> **In one line:** on JDK 21 `System.console()` returns null when there is no terminal; from JDK 22 it may return a Console anyway.
>
> **Picture:** asking for the front desk in a building that has none.

```java
Console c = System.console();           // null in an IDE, a service, or with piped input (JDK 21)
if (c == null) { /* fall back to BufferedReader */ } // always check before use
```
**Rule:** check for null (and `isTerminal()` on JDK 22+) before calling `readPassword`.

## 201. JUnit versions and `@CsvSource` text blocks (Day 53, audit 5 Dec)
> **In one line:** `textBlock` needs JUnit 5.8.1+, a `#` comment must be the first character of a line, JUnit 6 needs Java 17, and Gradle 9 needs the launcher dependency.
>
> **Picture:** the small print on a toolbox: which batteries and which plug.

- `@CsvSource(textBlock = """...""")`: since **5.8.1**; a line is a comment only when `#` is its very first character.
- **JUnit 6** keeps the Jupiter API but runs only on **Java 17+**.
- Gradle: add `testRuntimeOnly 'org.junit.platform:junit-platform-launcher'`, or newer Gradle versions run no tests.

**Rule:** when tests "run 0", check the engine, the launcher and the Java version first.

## 202. javac reports errors in rounds (Day 1, audit 5 Dec)
> **In one line:** javac shows parsing errors first and checks names only after the file parses, so fixing one error can reveal "new" ones.
>
> **Picture:** a proofreader who checks spelling only after the sentences have full stops.

A missing `;` hides a misspelled `Sytem.out` on another line: round 1 says `';' expected`, round 2 says `package Sytem does not exist` (checked on JDK 21).
**Rule:** fix the first error, compile again, and expect more; it is normal, not a sign that you broke something.

## 203. `split("|")` gives every character (internals note, audit 5 Dec)
> **In one line:** an unescaped `|` is the regex "nothing or nothing", so it splits between every character, while an unescaped `.` gives an empty array.
>
> **Picture:** a knife that cuts at every gap instead of at the marks.

```java
Arrays.toString("a|b".split("|"));      // [a, |, b] (checked on JDK 21)
"a.b".split(".").length;                // 0
"a|b".split("\\|");                     // ✅ [a, b]; or split(Pattern.quote("|"))
```
**Rule:** escape regex symbols in `split`, or use `Pattern.quote(sep)`.

## 204. `contains` vs `matches` vs `Matcher.find` (Day 9, sharpening 9 Dec)
> **In one line:** `contains` is plain text anywhere, `matches` is a regex that must cover the whole String, `find` is a regex anywhere.
>
> **Picture:** "is there a red ball in the box?" vs "is the box only red balls?"

```java
"ERROR here".contains("ERROR");                    // true
"ERROR here".matches("ERROR");                     // false (whole String must match), checked on JDK 21
Pattern.compile("ERROR").matcher("ERROR here").find(); // true
```
**Rule:** for "does it appear?", use `contains` or `find`, never bare `matches`.

## 205. `final` + literal is pooled, a plain variable is not (Day 9, sharpening 9 Dec)
> **In one line:** the compiler glues `final` literal pieces together, so the result is the pooled literal; with a normal variable the join happens at runtime.
>
> **Picture:** a sign painted at the factory vs one written on site.

```java
final String fx = "a"; (fx + "b") == "ab";         // true
String x = "a";        (x + "b")  == "ab";         // false (checked on JDK 21)
```
**Rule:** this is a quiz trick only. In real code always compare with `equals`.

## 206. `char[]` printing: `println(cs)` vs `"" + cs` (Day 9, sharpening 9 Dec)
> **In one line:** `System.out.println(cs)` prints the letters (special overload), but `cs.toString()` or `"x" + cs` prints an address like `[C@1b6d3586`.
>
> **Picture:** the printer has a special tray for char arrays, but the glue gun (`+`) does not.

**Rule:** use `String.valueOf(cs)` whenever a `char[]` meets other text.

## 207. `nextInt()` then `nextLine()` gives an empty line (Day 4, quiz 9 Dec)
> **In one line:** `nextInt()` leaves the Enter behind, and the next `nextLine()` reads just that.
>
> **Picture:** a waiter takes your plate but leaves the napkin, and the next waiter picks up only the napkin.

**Rule:** after `nextInt()`, call one extra `nextLine()`, or read everything with `nextLine()` and parse.

---
_Updated 9 Dec 2026 (items 204 to 207 from the 9 Dec sharpening of Day 9 and quiz-2026-12-09.md, each checked on JDK 21)._

---
_Updated 5 Dec 2026 (items 193 to 203 from the 5 Dec audit: facts that were corrected or sharpened, each checked on JDK 21 or in the official docs)._

_Updated 4 Dec 2026 (items 190 to 192 from Mock Interview 6 and quiz 4 Dec (e); items 186 to 189 from Day 53; items 182 to 185 from Day 52; items 178 to 181 from Day 51; items 174 to 177 from Day 50; items 170 to 173 from Day 49; items 166 to 169 from Mock Interview 5 and quiz 4 Dec (d); items 162 to 165 from Day 48; items 159 to 161 from Day 47; items 155 to 158 from Day 46; items 152 to 154 from Day 45; items 148 to 151 from Day 44; items 145 to 147 from Day 43; items 141 to 144 from Day 42; items 136 to 140 from Day 41 and Mock Interview 4; items 124 to 126 from Day 37, 127 to 129 from Day 38, 130 to 132 from Day 39, 133 to 135 from Day 40; items 50 to 53 from Day 22, 54 to 59 from Day 23, 60 to 65 from Day 24, 66 to 71 from Day 25, 72 to 75 from Day 26, 76 to 80 from Day 27, 81 to 84 from Day 28, 85 to 88 from Day 29, 89 to 92 from Day 30, 93 to 96 from Day 31, 97 to 101 from Day 32, 102 to 106 from Day 33, 107 to 112 from Day 34, 113 to 117 from Day 35, 118 to 123 from Day 36). Previously updated 3 Dec 2026 (items 45 to 49 from Day 21) and 2 Dec 2026 (items 19 to 44 from Days 7 to 20). New confusions are added here whenever they show up in practice._
