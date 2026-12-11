# Backend Day 129: How `java.util.LinkedList` Works Inside (a chain of 24-byte nodes with a `first` and a `last`, `get(i)` that walks from the **nearer** end, a `modCount` that counts only **structural** changes, a list iterator that remembers the node it returned last, the `hasNext` that never checks and so skips silently, and the JDK 21 `reversed()` view; then a rebuild checked against the JDK and a slow truth on 20,000 random operation sequences, and timings that show a `get(i)` loop 900 times slower than a for-each)

**Goal:**
- Know how `LinkedList` works inside on JDK 21, with a simple equivalent and its cost: the `Node`, `linkFirst`/`linkLast`/`linkBefore`/`unlink`, `node(index)`, the `List` methods (`get`, `set`, `add(i, x)`, `remove(i)`, `remove(Object)`, `indexOf`, `addAll`, `clear`), the `Deque` methods (the throwing family and the `null` family), `ListItr`, `descendingIterator`, `clone` and `reversed()`.
- Know the corners: which end `node(index)` starts from (proved on the installed JDK by splicing two chains), what changes `modCount` and what doesn't (`set` never; a failed `remove(Object)` or an empty `addAll` doesn't; `addAll` of 1,000 elements counts **once**; `clear` of an empty list counts), why removing the next-to-last element inside a for-each **doesn't** throw, `set` vs `remove` on a stale iterator, `remove()` after `add()`, `null` elements and the ambiguous `null` from `poll`.
- Ready for: "ArrayList or LinkedList?", "Why is `get(i)` in a loop slow on a LinkedList?", "What is fail-fast, and is it guaranteed?", "How do you remove while iterating?", "What does a LinkedList node cost?", "What is `reversed()` in Java 21?".

**Run:** `javac LinkLab.java && java --add-opens java.base/java.util=ALL-UNNAMED LinkLab` on JDK 21 (about 5 s; the `--add-opens` is only for the reflection peeks at `first`, `last` and `modCount`). `java LinkTimed.java` (about 4 s) gives the timings and the bytes per element in Section 4.

**How this was verified, honestly:**
- All programs ran on JDK 21 (21.0.13.1) on Linux x86-64 on 9 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share (compressed object pointers on, 8-byte alignment, G1: read from `-XX:+PrintFlagsFinal`).
- **The source:** this box's `lib/src.zip` is a broken link, so I read `java/util/LinkedList.java` from the OpenJDK **jdk21u** repository on GitHub. Section 1 quotes it (comments removed). Because that is not byte for byte the installed JDK, **every rule was checked against the installed JDK**: the walking direction by splicing two lists with reflection (78 of 78 sizes and indexes agree), `modCount` by reflection after each operation, the exception classes and messages by running them.
- **Three ways for every sequence:** (1) my rebuild `MyLinkedList`, written from the source; (2) the real `LinkedList`; (3) a slow **truth**: an `ArrayList`, a counter, and an index-based list iterator. 20,000 random sequences of 1–30 operations (adds at both ends and at an index, `get`, `set`, removes of every kind, the `Deque` methods on empty and non-empty lists, `indexOf` with `null`, `addAll` of 0–3 elements, `clear`, and list iterators that go stale): **310,545 operations, 1,552,725 checks, 0 failed.** For every operation the result (or the exception class), the size, the `modCount`, both link chains of the rebuild, and the number of links walked must agree.
- **10 planted bugs** in the rebuild must each make a sequence fail; all 10 did.
- `LinkLab` printed the same output on 6 runs (md5 `f6c1372f`), and the pasted output is a 7th. `LinkTimed`'s numbers vary between runs; Section 4 shows 4 runs.
- **Checked by a separate program:** `java ... LinkLab FILE` dumps 3,000 more sequences with the JDK's answers; `xcheck.py` (Python 3) replays every one with a Python list, a counter and an index-based iterator, written from the rules. **0 of 3,000 differ**; as a test of the test, changing the final list on 100 random lines of a copy is reported exactly 100 times.
- **From memory, not checked on the box:** that `LinkedList` arrived in Java 1.2 with the collections framework, that `reversed()` and `SequencedCollection` arrived in JDK 21 (JEP 431), the object header sizes behind "24 bytes" (measured as 24.2–24.3 bytes per node, which agrees), and why G1 makes the `ArrayList` measurement 6.3 bytes instead of about 4.9 (Section 4).
- **What I changed after a run, disclosed:**
  - **The memory measurement:** my first `LinkTimed` measured memory **after** the timing loops and printed **21.0 bytes per node**, less than a node can be: garbage from the timing lists was freed between my two readings. I moved the measurement to the start; it now prints 24.2–24.3, and the numbers in Section 4 are from that version.
  - Two labels in the tour (the clone's `modCount` and the exception count's format) were reworded before the final run; no rule or result changed.
  - **Honest weak spots:** `ITR_REMOVE_ALWAYS_BACKS_UP` (33 of 20,000) and `ITR_ADD_KEEPS_LAST_RETURNED` (36) are caught by few sequences, because they need a list iterator, a `previous()` or `add()`, and then the right next call, in a random sequence of up to 30 operations. Both are caught, and the practice file (Problem 5) targets them directly.

**What you'll be able to do after this:**
- Explain and write a doubly linked list from memory, the way the JDK does: the four link methods, `node(index)`, and the list iterator with its `lastReturned`.
- Choose between `LinkedList`, `ArrayList` and `ArrayDeque`, with measured numbers.
- Avoid the traps: `get(i)` loops, removing inside a for-each, stale iterators, `remove(int)` vs `remove(Object)`, and `null` from `poll`.

---

## 1. Simple explanation
> **In one line:** a `LinkedList` is a chain of small boxes (nodes), each holding one element and two arrows (to the previous and the next box); the list itself only remembers the **first** box, the **last** box and the **count**, so the ends are instant and the middle is a walk.
>
> **Picture:** a train. Adding or removing a coach at either end is quick, and so is adding one where you are already standing. But to reach coach 37 you walk through the coaches one by one, from whichever end of the platform is nearer.

### 1.1 The fields and the node
From the jdk21u source:

```java
public class LinkedList<E>
    extends AbstractSequentialList<E>
    implements List<E>, Deque<E>, Cloneable, java.io.Serializable
{
    transient int size = 0;
    transient Node<E> first;
    transient Node<E> last;
    ...
    private static class Node<E> {
        E item;
        Node<E> next;
        Node<E> prev;
        Node(Node<E> prev, E element, Node<E> next) {
            this.item = element;
            this.next = next;
            this.prev = prev;
        }
    }
}
```

- **New words:**
  - **Node:** one box of the chain: the element (`item`) and two references (`prev`, `next`).
  - **Doubly linked:** every node points both ways, so you can walk forwards and backwards, and unlink a node without searching for the one before it.
  - **`transient`:** "don't serialise this field as it is"; `LinkedList` writes its own form (the size, then the elements) in `writeObject`, because writing nodes would write the arrows too.
  - **`modCount`:** a counter inherited from `AbstractList`; every **structural** change (one that changes the size) adds 1. Iterators remember it to detect changes made behind their back.
- **The invariants** (always true between calls): `size` = number of nodes; `first == null` exactly when `last == null` exactly when `size == 0`; `first.prev == null`; `last.next == null`; for every node `x`, `x.next.prev == x`. My rebuild's `contents()` checks all of these after every operation (Section 3).
- **Cost:** one node per element: **24 bytes** with compressed references (a 12-byte header + 3 references of 4 bytes, from memory; measured 24.2–24.3 bytes per element in Section 4), plus the element object itself (an `Integer` is 16 more, so 40 in [Backend Day 33](day-33-jvm-memory-garbage-collection.md)). An `ArrayList` needs 4 bytes per slot plus spare capacity.

### 1.2 The four link methods
Every change goes through one of these (from the jdk21u source):

```java
private void linkFirst(E e) {
    final Node<E> f = first;
    final Node<E> newNode = new Node<>(null, e, f);
    first = newNode;
    if (f == null)
        last = newNode;
    else
        f.prev = newNode;
    size++;
    modCount++;
}
void linkLast(E e) {
    final Node<E> l = last;
    final Node<E> newNode = new Node<>(l, e, null);
    last = newNode;
    if (l == null)
        first = newNode;
    else
        l.next = newNode;
    size++;
    modCount++;
}
void linkBefore(E e, Node<E> succ) {
    // assert succ != null;
    final Node<E> pred = succ.prev;
    final Node<E> newNode = new Node<>(pred, e, succ);
    succ.prev = newNode;
    if (pred == null)
        first = newNode;
    else
        pred.next = newNode;
    size++;
    modCount++;
}
E unlink(Node<E> x) {
    // assert x != null;
    final E element = x.item;
    final Node<E> next = x.next;
    final Node<E> prev = x.prev;
    if (prev == null) {
        first = next;
    } else {
        prev.next = next;
        x.prev = null;
    }
    if (next == null) {
        last = prev;
    } else {
        next.prev = prev;
        x.next = null;
    }
    x.item = null;
    size--;
    modCount++;
    return element;
}
```

- **The pattern:** make the new node already pointing at its neighbours, then fix the neighbours' arrows; if there is no neighbour on one side, fix `first` or `last` instead. Each is O(1): a constant number of assignments, however long the list.
- **`unlink` clears the removed node** (`item`, `prev`, `next` set to `null`) so it doesn't keep the element or the rest of the chain alive for the garbage collector. (`unlinkFirst` and `unlinkLast` are the same steps specialised for the ends.)
- **Dry run:** `[a, c]`, `linkBefore(b, node of c)`: `pred` = a; the new node is `(a, b, c)`; `c.prev` = b; `pred` isn't `null`, so `a.next` = b. Now a ⇄ b ⇄ c, size 3, `modCount` + 1.

### 1.3 `node(index)`: walk from the nearer end

```java
Node<E> node(int index) {
    // assert isElementIndex(index);
    if (index < (size >> 1)) {
        Node<E> x = first;
        for (int i = 0; i < index; i++)
            x = x.next;
        return x;
    } else {
        Node<E> x = last;
        for (int i = size - 1; i > index; i--)
            x = x.prev;
        return x;
    }
}
public E get(int index) {
    checkElementIndex(index);
    return node(index).item;
}
public E set(int index, E element) {
    checkElementIndex(index);
    Node<E> x = node(index);
    E oldVal = x.item;
    x.item = element;
    return oldVal;
}
public void add(int index, E element) {
    checkPositionIndex(index);
    if (index == size)
        linkLast(element);
    else
        linkBefore(element, node(index));
}
public E remove(int index) {
    checkElementIndex(index);
    return unlink(node(index));
}
```

- **`size >> 1`** is `size / 2` rounded down (a right shift by one bit). If `index` is in the first half, walk `index` links from `first`; else walk `size − 1 − index` links from `last`. At most about `size / 2` steps: **O(n)**.
- **Dry run, size 5:** `5 >> 1` = 2; indexes 0 and 1 from the front (0 and 1 steps), 2, 3, 4 from the back (2, 1, 0 steps). **Size 6:** `6 >> 1` = 3; 0, 1, 2 from the front, 3, 4, 5 from the back. The middle index of an odd size goes from the back.
- **Proved on the installed JDK:** the tour builds two lists `F0…F(n−1)` and `B0…B(n−1)`, then sets the first list's private `last` field to the second list's last node by reflection. Now walking forwards finds `F` nodes and walking backwards finds `B` nodes, so `get(i)` **tells you which way it walked**. It printed `F0 F1 B2 B3 B4` for size 5 and `F0 F1 F2 B3 B4 B5` for size 6, and the rule agrees on all 78 cases of sizes 1–12.
- **`set` doesn't change `modCount`:** it replaces the item in place; the size and the links stay. So iterators stay valid after a `set` (shown in the tour).
- **Two index checks:** `checkElementIndex` (0 ≤ i < size, for `get`, `set`, `remove`) and `checkPositionIndex` (0 ≤ i ≤ size, for `add(i, x)`, `addAll(i, c)` and `listIterator(i)`, because you may insert at the end). Both throw `IndexOutOfBoundsException: Index: 5, Size: 3`.

### 1.4 Search, remove by value, `addAll` and `clear`

```java
public boolean remove(Object o) {
    if (o == null) {
        for (Node<E> x = first; x != null; x = x.next) {
            if (x.item == null) {
                unlink(x);
                return true;
            }
        }
    } else {
        for (Node<E> x = first; x != null; x = x.next) {
            if (o.equals(x.item)) {
                unlink(x);
                return true;
            }
        }
    }
    return false;
}
public boolean addAll(int index, Collection<? extends E> c) {
    checkPositionIndex(index);
    Object[] a = c.toArray();
    int numNew = a.length;
    if (numNew == 0)
        return false;
    Node<E> pred, succ;
    if (index == size) {
        succ = null;
        pred = last;
    } else {
        succ = node(index);
        pred = succ.prev;
    }
    for (Object o : a) {
        @SuppressWarnings("unchecked") E e = (E) o;
        Node<E> newNode = new Node<>(pred, e, null);
        if (pred == null)
            first = newNode;
        else
            pred.next = newNode;
        pred = newNode;
    }
    if (succ == null) {
        last = pred;
    } else {
        pred.next = succ;
        succ.prev = pred;
    }
    size += numNew;
    modCount++;
    return true;
}
public void clear() {
    for (Node<E> x = first; x != null; ) {
        Node<E> next = x.next;
        x.item = null;
        x.next = null;
        x.prev = null;
        x = next;
    }
    first = last = null;
    size = 0;
    modCount++;
}
```

- **`null` is a normal element:** the search has two loops so it never calls `null.equals(...)`. `indexOf`, `lastIndexOf` (walks from `last`), `removeFirstOccurrence` (= `remove(Object)`) and `removeLastOccurrence` do the same.
- **`addAll` copies the collection to an array first** (`c.toArray()`), so `list.addAll(list)` is safe; it finds the insertion point once (one `node(index)` walk), links the new nodes in a row, and counts **one** structural change for the whole batch. An empty `addAll` returns `false` and changes nothing.
- **`clear` walks every node and cuts its links:** O(n), not O(1). The source's comment gives the reason: it helps a generational GC when the old nodes are spread over generations, and it frees memory even if some iterator still points into the chain. It counts one change, even on an empty list.

### 1.5 The two `Deque` families
| Do this | Throws when empty | Returns `null` when empty |
|---|---|---|
| look at the first | `getFirst()`, `element()` | `peekFirst()`, `peek()` |
| look at the last | `getLast()` | `peekLast()` |
| take the first | `removeFirst()`, `remove()`, `pop()` | `pollFirst()`, `poll()` |
| take the last | `removeLast()` | `pollLast()` |
| add at the front | `addFirst(x)`, `push(x)` (`void`) | `offerFirst(x)` (returns `true`) |
| add at the back | `addLast(x)` (`void`), `add(x)` (returns `true`) | `offerLast(x)`, `offer(x)` (returns `true`) |

- The throwing family throws `NoSuchElementException` (no message). The `offer` methods exist for bounded queues; a `LinkedList` is never full, so they always succeed.
- **The `null` trap:** `LinkedList` allows `null` elements, so `poll()` returning `null` can mean "empty" or "the first element was `null`" (the tour shows `[null, a, null]`). `ArrayDeque` refuses `null` for exactly this reason ([Backend Day 77](day-77-how-arraylist-arraydeque-priorityqueue-work-inside.md)).
- `descendingIterator()` is a wrapper whose `next()` calls a list iterator's `previous()`, starting at the end.

### 1.6 The list iterator
```java
private class ListItr implements ListIterator<E> {
    private Node<E> lastReturned;
    private Node<E> next;
    private int nextIndex;
    private int expectedModCount = modCount;
    ListItr(int index) {
        // assert isPositionIndex(index);
        next = (index == size) ? null : node(index);
        nextIndex = index;
    }
    public boolean hasNext() {
        return nextIndex < size;
    }
    public E next() {
        checkForComodification();
        if (!hasNext())
            throw new NoSuchElementException();
        lastReturned = next;
        next = next.next;
        nextIndex++;
        return lastReturned.item;
    }
    public boolean hasPrevious() {
        return nextIndex > 0;
    }
    public E previous() {
        checkForComodification();
        if (!hasPrevious())
            throw new NoSuchElementException();
        lastReturned = next = (next == null) ? last : next.prev;
        nextIndex--;
        return lastReturned.item;
    }
    public void remove() {
        checkForComodification();
        if (lastReturned == null)
            throw new IllegalStateException();
        Node<E> lastNext = lastReturned.next;
        unlink(lastReturned);
        if (next == lastReturned)
            next = lastNext;
        else
            nextIndex--;
        lastReturned = null;
        expectedModCount++;
    }
    public void set(E e) {
        if (lastReturned == null)
            throw new IllegalStateException();
        checkForComodification();
        lastReturned.item = e;
    }
    public void add(E e) {
        checkForComodification();
        lastReturned = null;
        if (next == null)
            linkLast(e);
        else
            linkBefore(e, next);
        nextIndex++;
        expectedModCount++;
    }
    final void checkForComodification() {
        if (modCount != expectedModCount)
            throw new ConcurrentModificationException();
    }
}
```

- **The cursor sits between elements:** `next` is the node that `next()` would return, `nextIndex` its index; `lastReturned` is the node the last `next()` or `previous()` returned, which `remove()` and `set()` act on.
- **`remove()` after `next()`:** the removed node is behind the cursor, so `nextIndex` goes down by 1. **After `previous()`:** the removed node *is* `next` (the cursor is before it), so `next` moves on to the following node and `nextIndex` stays. Dry run, `[a, b, c]` from the end: `previous()` returns c (`next` = c, `nextIndex` 2); `remove()` unlinks c, `next` = `null`, `nextIndex` stays 2: the tour prints `[a, b], nextIndex 2`.
- **`add(x)` puts x before `next`** (at the cursor), moves the cursor past it, and **clears `lastReturned`**: a `remove()` or `set()` right after `add()` throws `IllegalStateException` (shown in the tour).
- **Fail-fast:** the iterator's own changes add 1 to both `modCount` and `expectedModCount`; a change made through the list (or another iterator) only to `modCount`, and the next `next()`, `previous()`, `remove()`, `add()` or `set()` throws `ConcurrentModificationException`. It is a **best effort** bug detector, not a guarantee (it isn't thread-safe either).
- **Two holes in the check, both measured:**
  - **`hasNext()` doesn't check.** For-each over `[a, b, c]` removing `b` through the list when it is seen: after `b`, `nextIndex` is 2 and the size became 2, so `hasNext()` is `false` and the loop **ends quietly; `c` is never visited**. Removing `a` instead throws on the next `next()`. (`ArrayList` has the same hole: the same loop over an `ArrayList` also saw `[a, b]` and left `[a, c]` when I ran it on the box.)
  - **`set` checks "nothing returned" first:** on a stale iterator that hasn't returned anything, `set` throws `IllegalStateException` while `remove` throws `ConcurrentModificationException` (the order of the two checks differs). A planted bug that swaps the order is caught by 1,042 sequences.

### 1.7 `clone` and the JDK 21 `reversed()` view
```java
public Object clone() {
    LinkedList<E> clone = superClone();
    // Put clone into "virgin" state
    clone.first = clone.last = null;
    clone.size = 0;
    clone.modCount = 0;
    // Initialize clone with our elements
    for (Node<E> x = first; x != null; x = x.next)
        clone.add(x.item);
    return clone;
}
public LinkedList<E> reversed() {
    return new ReverseOrderLinkedListView<>(this, super.reversed(), Deque.super.reversed());
}
```

- **`clone` is shallow:** new nodes, the **same** element objects (the tour appends to a `StringBuilder` after cloning, and the clone shows it).
- **`reversed()`** (new in JDK 21 with `SequencedCollection`, from memory) returns a **view**, not a copy: a `LinkedList` subclass, `ReverseOrderLinkedListView`, that sends every call to reversed views of the list. `rv.addFirst(z)` adds at the list's **end**; `rv.add(y)` at the list's **front**; `rv.reversed()` gives back the original list (`same list? true`).

### 1.8 A simple equivalent and its cost
`MyLinkedList` in Section 3 is the whole equivalent (about 90 lines, `String` elements to keep it short): the four link methods, `node(index)` with a step counter, the `List` and `Deque` methods, and the list iterator.

| Operation | Time | Why |
|---|---|---|
| `addFirst`, `addLast`, `removeFirst`, `removeLast`, `peek…`, `poll…` | O(1) | the ends are fields |
| `get(i)`, `set(i, x)`, `add(i, x)`, `remove(i)` | O(min(i, n − i)) | `node(index)` walks from the nearer end |
| `ListIterator.add`, `remove`, `set` | O(1) | the iterator already stands at the node |
| `remove(Object)`, `indexOf`, `contains` | O(n) | a walk with `equals` |
| `addAll(i, c)` | O(min(i, n − i) + k) | one walk, then k links |
| `clear` | O(n) | cuts every node |
| a `for (i…) get(i)` loop | O(n²): about n²/4 steps | each `get` walks |
| memory | 24 bytes per element + the element | one node each |

## 2. Key definitions
- **Doubly linked list:** a chain of nodes with arrows both ways.
- **Node:** the box with `item`, `prev`, `next`.
- **Structural change:** one that changes the size (add, remove, `clear`, a non-empty `addAll`); `set` is not one.
- **`modCount`:** the count of structural changes, used by iterators.
- **Fail-fast iterator:** one that throws `ConcurrentModificationException` when it sees the list changed behind it; a best-effort check.
- **Element index / position index:** 0 ≤ i < size (an existing element) / 0 ≤ i ≤ size (a place to insert).
- **`lastReturned`:** the node the iterator's last `next()`/`previous()` returned; `null` after `remove()`/`add()`.
- **View:** an object that shows another collection's data without copying it (`reversed()`).
- **Shallow copy:** new containers, same element objects.

## 3. The program: the rebuild, next to the JDK and a slow truth
```java
import java.io.*; import java.lang.reflect.*; import java.util.*;
// Backend Day 129: how java.util.LinkedList works inside. A tour of the real JDK 21 class, a rebuild (MyLinkedList) checked against the JDK and
// a slow truth (an ArrayList model) on 20,000 random operation sequences, then 10 planted bugs.
// Run: java --add-opens java.base/java.util=ALL-UNNAMED LinkLab [dumpFile]   (the flag is only for the reflection peeks at first/last/modCount)
public class LinkLab {
    static int BUG = 0;
    static final String[] BUGS = {"", "HALF_USES_LESS_OR_EQUAL", "UNLINK_LAST_KEEPS_LAST", "SET_BUMPS_MODCOUNT", "ITR_REMOVE_ALWAYS_BACKS_UP", "ADDALL_MODCOUNT_PER_ELEMENT",
        "HASNEXT_CHECKS_COMOD", "REMOVE_NULL_USES_EQUALS", "ITR_ADD_KEEPS_LAST_RETURNED", "POLL_THROWS_ON_EMPTY", "SET_CHECKS_COMOD_FIRST"};

    interface It { String next(); String previous(); void remove(); void set(String x); void add(String x); boolean hasNext(); boolean hasPrevious(); int nextIndex(); }
    interface S {
        void addFirst(String x); void addLast(String x); void insert(int i, String x); String get(int i); String set(int i, String x); String removeAt(int i);
        boolean removeFirstOcc(String x); boolean removeLastOcc(String x); String removeFirst(); String removeLast(); String pollFirst(); String pollLast();
        String peekFirst(); String peekLast(); String getFirst(); String getLast(); int indexOf(String x); int lastIndexOf(String x); void clear();
        boolean addAll(int i, List<String> c); int size(); int modCount(); List<String> contents(); It listIterator(int i);
    }

    // ===== the rebuild, written from LinkedList.java (String elements to keep it short; the JDK's is generic) =====
    static final class MyLinkedList implements S {
        static final class Node { String item; Node next, prev; Node(Node p, String e, Node n) { prev = p; item = e; next = n; } }
        int size, modCount; Node first, last; long steps;                    // steps: links followed by node(index), to check the walking rule
        void linkFirst(String e) { Node f = first, n = new Node(null, e, f); first = n; if (f == null) last = n; else f.prev = n; size++; modCount++; }
        void linkLast(String e) { Node l = last, n = new Node(l, e, null); last = n; if (l == null) first = n; else l.next = n; size++; modCount++; }
        void linkBefore(String e, Node succ) { Node pred = succ.prev, n = new Node(pred, e, succ); succ.prev = n; if (pred == null) first = n; else pred.next = n; size++; modCount++; }
        String unlink(Node x) {
            String e = x.item; Node next = x.next, prev = x.prev;
            if (prev == null) first = next; else { prev.next = next; x.prev = null; }
            if (next == null) { if (BUG != 2) last = prev; } else { next.prev = prev; x.next = null; }
            x.item = null; size--; modCount++; return e;
        }
        Node node(int index) {                                               // walk from the nearer end
            if (BUG == 1 ? index <= (size >> 1) : index < (size >> 1)) { Node x = first; for (int i = 0; i < index; i++) { x = x.next; steps++; } return x; }
            Node x = last; for (int i = size - 1; i > index; i--) { x = x.prev; steps++; } return x;
        }
        void checkElement(int i) { if (i < 0 || i >= size) throw new IndexOutOfBoundsException("Index: " + i + ", Size: " + size); }
        void checkPosition(int i) { if (i < 0 || i > size) throw new IndexOutOfBoundsException("Index: " + i + ", Size: " + size); }
        public void addFirst(String x) { linkFirst(x); }
        public void addLast(String x) { linkLast(x); }
        public void insert(int i, String x) { checkPosition(i); if (i == size) linkLast(x); else linkBefore(x, node(i)); }
        public String get(int i) { checkElement(i); return node(i).item; }
        public String set(int i, String x) { checkElement(i); Node n = node(i); String old = n.item; n.item = x; if (BUG == 3) modCount++; return old; }
        public String removeAt(int i) { checkElement(i); return unlink(node(i)); }
        public boolean removeFirstOcc(String o) {
            for (Node x = first; x != null; x = x.next) if (o == null && BUG != 7 ? x.item == null : o.equals(x.item)) { unlink(x); return true; }
            return false;
        }
        public boolean removeLastOcc(String o) { for (Node x = last; x != null; x = x.prev) if (Objects.equals(o, x.item)) { unlink(x); return true; } return false; }
        public String removeFirst() { if (first == null) throw new NoSuchElementException(); return unlink(first); }
        public String removeLast() { if (last == null) throw new NoSuchElementException(); return unlink(last); }
        public String pollFirst() { if (BUG == 9 && first == null) throw new NoSuchElementException(); return first == null ? null : unlink(first); }
        public String pollLast() { return last == null ? null : unlink(last); }
        public String peekFirst() { return first == null ? null : first.item; }
        public String peekLast() { return last == null ? null : last.item; }
        public String getFirst() { if (first == null) throw new NoSuchElementException(); return first.item; }
        public String getLast() { if (last == null) throw new NoSuchElementException(); return last.item; }
        public int indexOf(String o) { int i = 0; for (Node x = first; x != null; x = x.next, i++) if (Objects.equals(o, x.item)) return i; return -1; }
        public int lastIndexOf(String o) { int i = size; for (Node x = last; x != null; x = x.prev) { i--; if (Objects.equals(o, x.item)) return i; } return -1; }
        public void clear() { for (Node x = first; x != null; ) { Node n = x.next; x.item = null; x.next = x.prev = null; x = n; } first = last = null; size = 0; modCount++; }
        public boolean addAll(int index, List<String> c) {
            checkPosition(index); Object[] a = c.toArray(); if (a.length == 0) return false;
            Node pred, succ; if (index == size) { succ = null; pred = last; } else { succ = node(index); pred = succ.prev; }
            for (Object o : a) { Node n = new Node(pred, (String) o, null); if (pred == null) first = n; else pred.next = n; pred = n; if (BUG == 5) modCount++; }
            if (succ == null) last = pred; else { pred.next = succ; succ.prev = pred; }
            size += a.length; if (BUG != 5) modCount++; return true;
        }
        public int size() { return size; }
        public int modCount() { return modCount; }
        public List<String> contents() {                                     // walks forward AND backward: the two chains must agree
            List<String> f = new ArrayList<>(), b = new ArrayList<>();
            for (Node x = first; x != null && f.size() <= size; x = x.next) f.add(x.item);
            for (Node x = last; x != null && b.size() <= size; x = x.prev) b.add(0, x.item);
            if (!f.equals(b) || f.size() != size || (first != null && first.prev != null) || (last != null && last.next != null)) f.add("<broken links>");
            return f;
        }
        public It listIterator(int index) { checkPosition(index); return new Itr(index); }
        final class Itr implements It {
            Node lastReturned, next; int nextIndex, expectedModCount = modCount;
            Itr(int index) { next = index == size ? null : node(index); nextIndex = index; }
            void comod() { if (modCount != expectedModCount) throw new ConcurrentModificationException(); }
            public boolean hasNext() { if (BUG == 6) comod(); return nextIndex < size; }
            public boolean hasPrevious() { return nextIndex > 0; }
            public int nextIndex() { return nextIndex; }
            public String next() { comod(); if (!(nextIndex < size)) throw new NoSuchElementException(); lastReturned = next; next = next.next; nextIndex++; return lastReturned.item; }
            public String previous() { comod(); if (nextIndex <= 0) throw new NoSuchElementException(); lastReturned = next = next == null ? last : next.prev; nextIndex--; return lastReturned.item; }
            public void remove() {
                comod(); if (lastReturned == null) throw new IllegalStateException();
                Node lastNext = lastReturned.next; unlink(lastReturned);
                if (next == lastReturned && BUG != 4) next = lastNext; else nextIndex--;
                lastReturned = null; expectedModCount++;
            }
            public void set(String e) { if (BUG == 10) comod(); if (lastReturned == null) throw new IllegalStateException(); comod(); lastReturned.item = e; }
            public void add(String e) { comod(); if (BUG != 8) lastReturned = null; if (next == null) linkLast(e); else linkBefore(e, next); nextIndex++; expectedModCount++; }
        }
    }

    // ===== the real JDK class, through the same interface =====
    static final Field MOD, FIRST, LAST;
    static { try { MOD = AbstractList.class.getDeclaredField("modCount"); MOD.setAccessible(true); FIRST = LinkedList.class.getDeclaredField("first"); FIRST.setAccessible(true);
        LAST = LinkedList.class.getDeclaredField("last"); LAST.setAccessible(true); } catch (Exception e) { throw new RuntimeException(e); } }
    static int mod(Object l) { try { return MOD.getInt(l); } catch (IllegalAccessException e) { throw new RuntimeException(e); } }
    static final class Jdk implements S {
        final LinkedList<String> l = new LinkedList<>();
        public void addFirst(String x) { l.addFirst(x); } public void addLast(String x) { l.addLast(x); } public void insert(int i, String x) { l.add(i, x); }
        public String get(int i) { return l.get(i); } public String set(int i, String x) { return l.set(i, x); } public String removeAt(int i) { return l.remove(i); }
        public boolean removeFirstOcc(String x) { return l.remove(x); } public boolean removeLastOcc(String x) { return l.removeLastOccurrence(x); }
        public String removeFirst() { return l.removeFirst(); } public String removeLast() { return l.removeLast(); } public String pollFirst() { return l.poll(); }
        public String pollLast() { return l.pollLast(); } public String peekFirst() { return l.peek(); } public String peekLast() { return l.peekLast(); }
        public String getFirst() { return l.getFirst(); } public String getLast() { return l.getLast(); } public int indexOf(String x) { return l.indexOf(x); }
        public int lastIndexOf(String x) { return l.lastIndexOf(x); } public void clear() { l.clear(); } public boolean addAll(int i, List<String> c) { return l.addAll(i, c); }
        public int size() { return l.size(); } public int modCount() { return mod(l); } public List<String> contents() { return new ArrayList<>(l); }
        public It listIterator(int i) { ListIterator<String> it = l.listIterator(i); return new It() {
            public String next() { return it.next(); } public String previous() { return it.previous(); } public void remove() { it.remove(); } public void set(String x) { it.set(x); }
            public void add(String x) { it.add(x); } public boolean hasNext() { return it.hasNext(); } public boolean hasPrevious() { return it.hasPrevious(); } public int nextIndex() { return it.nextIndex(); } }; }
    }

    // ===== the slow truth: an ArrayList and counters, with the rules written as plainly as possible =====
    static final class Truth implements S {
        final ArrayList<String> a = new ArrayList<>(); int mod;
        void elem(int i) { if (i < 0 || i >= a.size()) throw new IndexOutOfBoundsException(); } void pos(int i) { if (i < 0 || i > a.size()) throw new IndexOutOfBoundsException(); }
        String take(int i) { mod++; return a.remove(i); }
        public void addFirst(String x) { a.add(0, x); mod++; } public void addLast(String x) { a.add(x); mod++; } public void insert(int i, String x) { pos(i); a.add(i, x); mod++; }
        public String get(int i) { elem(i); return a.get(i); } public String set(int i, String x) { elem(i); return a.set(i, x); } public String removeAt(int i) { elem(i); return take(i); }
        public boolean removeFirstOcc(String x) { int i = indexOf(x); if (i < 0) return false; take(i); return true; }
        public boolean removeLastOcc(String x) { int i = lastIndexOf(x); if (i < 0) return false; take(i); return true; }
        public String removeFirst() { if (a.isEmpty()) throw new NoSuchElementException(); return take(0); }
        public String removeLast() { if (a.isEmpty()) throw new NoSuchElementException(); return take(a.size() - 1); }
        public String pollFirst() { return a.isEmpty() ? null : take(0); } public String pollLast() { return a.isEmpty() ? null : take(a.size() - 1); }
        public String peekFirst() { return a.isEmpty() ? null : a.get(0); } public String peekLast() { return a.isEmpty() ? null : a.get(a.size() - 1); }
        public String getFirst() { if (a.isEmpty()) throw new NoSuchElementException(); return a.get(0); }
        public String getLast() { if (a.isEmpty()) throw new NoSuchElementException(); return a.get(a.size() - 1); }
        public int indexOf(String x) { for (int i = 0; i < a.size(); i++) if (Objects.equals(x, a.get(i))) return i; return -1; }
        public int lastIndexOf(String x) { for (int i = a.size() - 1; i >= 0; i--) if (Objects.equals(x, a.get(i))) return i; return -1; }
        public void clear() { a.clear(); mod++; }
        public boolean addAll(int i, List<String> c) { pos(i); if (c.isEmpty()) return false; a.addAll(i, c); mod++; return true; }
        public int size() { return a.size(); } public int modCount() { return mod; } public List<String> contents() { return new ArrayList<>(a); }
        public It listIterator(int start) { pos(start); return new It() {
            int cursor = start, lastRet = -1, expected = mod;
            void comod() { if (mod != expected) throw new ConcurrentModificationException(); }
            public boolean hasNext() { return cursor < a.size(); } public boolean hasPrevious() { return cursor > 0; } public int nextIndex() { return cursor; }
            public String next() { comod(); if (cursor >= a.size()) throw new NoSuchElementException(); lastRet = cursor++; return a.get(lastRet); }
            public String previous() { comod(); if (cursor <= 0) throw new NoSuchElementException(); lastRet = --cursor; return a.get(lastRet); }
            public void remove() { comod(); if (lastRet < 0) throw new IllegalStateException(); a.remove(lastRet); if (lastRet < cursor) cursor--; lastRet = -1; mod++; expected++; }
            public void set(String x) { if (lastRet < 0) throw new IllegalStateException(); comod(); a.set(lastRet, x); }
            public void add(String x) { comod(); lastRet = -1; a.add(cursor++, x); mod++; expected++; } }; }
    }

    // ===== one operation, the same for all three =====
    static String v(String t) { return t.equals("null") ? null : t; }
    static String apply(S s, It[] it, String[] o) {
        switch (o[0]) {
            case "add": s.addLast(v(o[1])); return "true";
            case "addFirst": case "push": case "offerFirst": s.addFirst(v(o[1])); return o[0].equals("push") ? "-" : o[0].equals("offerFirst") ? "true" : "-";
            case "ins": s.insert(Integer.parseInt(o[1]), v(o[2])); return "-";
            case "get": return String.valueOf(s.get(Integer.parseInt(o[1])));
            case "set": return String.valueOf(s.set(Integer.parseInt(o[1]), v(o[2])));
            case "rem": return String.valueOf(s.removeAt(Integer.parseInt(o[1])));
            case "remo": return String.valueOf(s.removeFirstOcc(v(o[1])));
            case "rlo": return String.valueOf(s.removeLastOcc(v(o[1])));
            case "rf": case "pop": return String.valueOf(s.removeFirst());
            case "rl": return String.valueOf(s.removeLast());
            case "pf": return String.valueOf(s.pollFirst());
            case "pl": return String.valueOf(s.pollLast());
            case "kf": return String.valueOf(s.peekFirst());
            case "kl": return String.valueOf(s.peekLast());
            case "gf": return String.valueOf(s.getFirst());
            case "gl": return String.valueOf(s.getLast());
            case "idx": return String.valueOf(s.indexOf(v(o[1])));
            case "lidx": return String.valueOf(s.lastIndexOf(v(o[1])));
            case "clear": s.clear(); return "-";
            case "addAll": { List<String> c = new ArrayList<>(); for (int k = 2; k < o.length; k++) c.add(v(o[k])); return String.valueOf(s.addAll(Integer.parseInt(o[1]), c)); }
            case "it": it[0] = s.listIterator(Integer.parseInt(o[1])); return "-";
            case "n": return String.valueOf(it[0].next());
            case "p": return String.valueOf(it[0].previous());
            case "ir": it[0].remove(); return "-";
            case "is": it[0].set(v(o[1])); return "-";
            case "ia": it[0].add(v(o[1])); return "-";
            case "hn": return String.valueOf(it[0].hasNext());
            case "hp": return String.valueOf(it[0].hasPrevious());
            case "ni": return String.valueOf(it[0].nextIndex());
            default: throw new AssertionError(o[0]);
        }
    }
    static String safe(S s, It[] it, String[] o) { try { return apply(s, it, o); } catch (RuntimeException e) { return "EX:" + e.getClass().getSimpleName(); } }

    static final String[] VAL = {"a", "b", "c", "d", "null"};
    static String[] randomOp(Random r, int size, boolean hasIt) {
        String x = VAL[r.nextInt(VAL.length)]; int i = r.nextInt(size + 3) - 1;     // indexes from -1 to size + 1
        String[] list = {"add", "addFirst", "push", "offerFirst", "ins", "get", "set", "rem", "remo", "rlo", "rf", "pop", "rl", "pf", "pl", "kf", "kl", "gf", "gl", "idx", "lidx", "clear", "addAll", "it"};
        String[] iter = {"n", "n", "p", "ir", "is", "ia", "hn", "hp", "ni"};
        String op = hasIt && r.nextInt(2) == 0 ? iter[r.nextInt(iter.length)] : list[r.nextInt(list.length)];
        if (op.equals("clear") && r.nextInt(3) > 0) op = "add";                    // fewer clears, so lists grow
        switch (op) {
            case "add": case "addFirst": case "push": case "offerFirst": case "remo": case "rlo": case "idx": case "lidx": case "is": case "ia": return new String[] {op, x};
            case "ins": case "set": return new String[] {op, "" + i, x};
            case "get": case "rem": case "it": return new String[] {op, "" + i};
            case "addAll": { int k = r.nextInt(4); String[] o = new String[2 + k]; o[0] = op; o[1] = "" + i; for (int j = 0; j < k; j++) o[2 + j] = VAL[r.nextInt(VAL.length)]; return o; }
            default: return new String[] {op};
        }
    }
    static int expectedSteps(String[] o, int size) {                         // the JDK rule: from first if index < size >> 1, else from last
        if (!List.of("get", "set", "rem", "ins", "it", "addAll").contains(o[0])) return 0;
        int i = Integer.parseInt(o[1]); boolean element = List.of("get", "set", "rem").contains(o[0]);
        if (i < 0 || i > size || (element && i == size) || (!element && i == size)) return 0;
        if (o[0].equals("addAll") && o.length == 2) return 0;
        return i < (size >> 1) ? i : size - 1 - i;
    }
    // returns failed checks; counts checks in CHECKS
    static final Set<String> ITER_OPS = Set.of("it", "n", "p", "ir", "is", "ia", "hn", "hp", "ni");
    static long CHECKS, OPS, ITOPS, EXC; static Map<String, Integer> EXSEEN = new TreeMap<>();
    static int randomRuns(int n, long seed, PrintWriter dump) {
        Random r = new Random(seed); int failed = 0;
        for (int t = 0; t < n; t++) {
            MyLinkedList m = new MyLinkedList(); Jdk j = new Jdk(); Truth tr = new Truth(); It[] im = new It[1], ij = new It[1], it = new It[1];
            int len = 1 + r.nextInt(30); StringBuilder ops = new StringBuilder(), res = new StringBuilder();
            for (int k = 0; k < len; k++) {
                String[] o = randomOp(r, j.size(), ij[0] != null); int before = m.size(); long st = m.steps;
                String a = safe(m, im, o), b = safe(j, ij, o), c = safe(tr, it, o); OPS++; if (ITER_OPS.contains(o[0])) ITOPS++;
                if (b.startsWith("EX:")) { EXC++; EXSEEN.merge(b.substring(3), 1, Integer::sum); }
                CHECKS += 5;
                boolean ok = a.equals(b) && b.equals(c);
                ok &= m.size() == j.size() && j.size() == tr.size();
                ok &= m.modCount() == j.modCount() && j.modCount() == tr.modCount();
                ok &= m.contents().equals(j.contents()) && j.contents().equals(tr.contents());
                ok &= b.startsWith("EX:") || m.steps - st == expectedSteps(o, before);
                if (!ok) { failed++; break; }
                ops.append(k == 0 ? "" : ";").append(String.join(" ", o)); res.append(k == 0 ? "" : ";").append(b).append(' ').append(j.modCount());
            }
            if (dump != null) dump.println(ops + "\t" + res + "\t" + String.join(",", j.contents().stream().map(String::valueOf).toList()));
        }
        return failed;
    }

    public static void main(String[] args) throws Exception {
        System.out.println("== 1. The real LinkedList on JDK " + System.getProperty("java.version") + " ==");
        // which end does node(index) start from? Splice two lists: forward chain F0..F(n-1), backward chain B0..B(n-1).
        int agree = 0, tried = 0; StringBuilder six = new StringBuilder(), five = new StringBuilder();
        for (int n = 1; n <= 12; n++) for (int i = 0; i < n; i++) {
            LinkedList<String> f = new LinkedList<>(), b = new LinkedList<>();
            for (int k = 0; k < n; k++) { f.add("F" + k); b.add("B" + k); }
            LAST.set(f, LAST.get(b));                                         // f's 'last' now points into b's chain
            String got = f.get(i); boolean fromFirst = got.startsWith("F"); tried++;
            if (got.equals((fromFirst ? "F" : "B") + i) && fromFirst == (i < (n >> 1))) agree++;
            if (n == 5) five.append(' ').append(got); if (n == 6) six.append(' ').append(got);
        }
        System.out.println("  get(i) on a list whose forward and backward chains differ (F = walked from first, B = from last):");
        System.out.println("    size 5:" + five + "    size 6:" + six);
        System.out.println("  rule 'from first if index < size >> 1': agrees on " + agree + " of " + tried + " (sizes 1-12, every index)");
        LinkedList<String> l = new LinkedList<>(List.of("a", "b", "c"));
        System.out.println("  modCount after new LinkedList<>(List.of(a, b, c)): " + mod(l) + " (addAll counts once)");
        l.set(1, "B"); System.out.print("  after set(1, B): " + mod(l)); l.add("d"); System.out.print(" | add(d): " + mod(l)); l.remove("zz"); System.out.print(" | remove(\"zz\") (not found): " + mod(l));
        l.addAll(List.of()); System.out.print(" | addAll(empty): " + mod(l)); l.addAll(1, List.of("x", "y")); System.out.print(" | addAll(1, [x, y]): " + mod(l));
        LinkedList<String> e = new LinkedList<>(); e.clear(); System.out.println(" | clear() on an empty list: " + mod(e) + "  " + l);
        String[] probes = {"get(5) on size 3", "listIterator(4) on size 3", "get(-1) on size 3", "removeFirst() on empty", "getLast() on empty", "element() on empty", "pop() on empty"};
        for (String p : probes) {
            LinkedList<String> q = p.contains("size 3") ? new LinkedList<>(List.of("a", "b", "c")) : new LinkedList<>();
            try { switch (p.substring(0, 4)) { case "get(" -> q.get(p.contains("-1") ? -1 : 5); case "list" -> q.listIterator(4); case "remo" -> q.removeFirst(); case "getL" -> q.getLast(); case "elem" -> q.element(); default -> q.pop(); } }
            catch (RuntimeException x) { System.out.println("  " + p + ": " + x); }
        }
        LinkedList<String> em = new LinkedList<>();
        System.out.println("  on empty: poll() " + em.poll() + ", peek() " + em.peek() + ", pollLast() " + em.pollLast() + ", peekFirst() " + em.peekFirst() + " (the null family never throws)");
        LinkedList<String> s = new LinkedList<>(List.of("a", "b", "c")); List<String> seen = new ArrayList<>();
        for (String x : s) { seen.add(x); if (x.equals("b")) s.remove("b"); }
        System.out.println("  for-each over [a, b, c] removing b when seen: no exception, saw " + seen + ", list " + s + " (c was never visited: hasNext is nextIndex < size, no check)");
        s = new LinkedList<>(List.of("a", "b", "c")); seen.clear();
        try { for (String x : s) { seen.add(x); if (x.equals("a")) s.remove("a"); } } catch (RuntimeException x) { System.out.println("  the same removing a: " + x.getClass().getSimpleName() + " after seeing " + seen); }
        s = new LinkedList<>(List.of("a", "b", "c")); ListIterator<String> it = s.listIterator(); s.add("d");
        try { it.set("z"); } catch (RuntimeException x) { System.out.print("  stale iterator, nothing returned yet: set -> " + x.getClass().getSimpleName()); }
        try { it.remove(); } catch (RuntimeException x) { System.out.println(", remove -> " + x.getClass().getSimpleName() + " (set checks 'nothing returned' first, remove checks the modCount first)"); }
        s = new LinkedList<>(List.of("a", "b", "c")); it = s.listIterator(); it.next(); s.set(2, "C"); it.next(); it.set("B");
        System.out.println("  list.set while iterating is fine (not structural): " + s);
        s = new LinkedList<>(List.of("a", "b", "c")); it = s.listIterator(); it.next(); it.add("x");
        try { it.remove(); } catch (IllegalStateException x) { System.out.println("  next(), add(x), remove(): IllegalStateException; list " + s + ", nextIndex " + it.nextIndex()); }
        s = new LinkedList<>(List.of("a", "b", "c")); it = s.listIterator(3); it.previous(); it.remove(); System.out.print("  from the end: previous(), remove(): " + s + ", nextIndex " + it.nextIndex());
        it = s.listIterator(); it.next(); it.remove(); System.out.println(" | next(), remove(): " + s + ", nextIndex " + it.nextIndex());
        LinkedList<String> r = new LinkedList<>(List.of("a", "b", "c")); LinkedList<String> rv = r.reversed();
        rv.addFirst("z"); rv.add("y"); System.out.print("  reversed() view: rv.addFirst(z), rv.add(y) -> list " + r + ", view " + rv + ", view class " + rv.getClass().getSimpleName());
        System.out.println(", rv.get(0) " + rv.get(0) + ", same list? " + (rv.reversed() == r));
        List<String> desc = new ArrayList<>(); r.descendingIterator().forEachRemaining(desc::add); System.out.println("  descendingIterator: " + desc);
        StringBuilder sb = new StringBuilder("k"); LinkedList<StringBuilder> ob = new LinkedList<>(List.of(sb)); @SuppressWarnings("unchecked") LinkedList<StringBuilder> cl = (LinkedList<StringBuilder>) ob.clone();
        sb.append("!"); System.out.println("  clone() is shallow: clone " + cl + ", same element object " + (cl.get(0) == sb) + ", clone modCount " + mod(cl) + " (the clone starts at 0, then one add per element)");
        LinkedList<String> nl = new LinkedList<>(); nl.add(null); nl.add("a"); nl.add(null);
        System.out.println("  nulls are allowed: " + nl + ", indexOf(null) " + nl.indexOf(null) + ", lastIndexOf(null) " + nl.lastIndexOf(null) + ", poll() " + nl.poll() + " (so a null from poll is ambiguous)");

        System.out.println("\n== 2. Rebuild = JDK = slow truth on random operation sequences ==");
        int f = randomRuns(20_000, 129, null);
        System.out.printf("  20,000 sequences, %,d operations (%,d on list iterators), %,d checks (result, size, modCount, both link chains, walk length), failed sequences: %d%n", OPS, ITOPS, CHECKS, f);
        System.out.printf("  operations that threw on the JDK: %,d %s%n", EXC, EXSEEN);
        System.out.println("\n== 3. Planted bugs (each must fail at least one sequence) ==");
        int caught = 0;
        for (BUG = 1; BUG < BUGS.length; BUG++) { int k = randomRuns(20_000, 129, null); caught += k > 0 ? 1 : 0; System.out.printf("  %-30s failed sequences: %,d of 20,000%n", BUGS[BUG], k); }
        BUG = 0; System.out.println("caught " + caught + " of " + (BUGS.length - 1) + "; without a bug: " + randomRuns(2_000, 7, null) + " failed");
        if (args.length > 0) try (PrintWriter w = new PrintWriter(args[0], "UTF-8")) { randomRuns(3_000, 4242, w); }
    }
}
```

Real output (JDK 21):

```text
== 1. The real LinkedList on JDK 21.0.13.1 ==
  get(i) on a list whose forward and backward chains differ (F = walked from first, B = from last):
    size 5: F0 F1 B2 B3 B4    size 6: F0 F1 F2 B3 B4 B5
  rule 'from first if index < size >> 1': agrees on 78 of 78 (sizes 1-12, every index)
  modCount after new LinkedList<>(List.of(a, b, c)): 1 (addAll counts once)
  after set(1, B): 1 | add(d): 2 | remove("zz") (not found): 2 | addAll(empty): 2 | addAll(1, [x, y]): 3 | clear() on an empty list: 1  [a, x, y, B, c, d]
  get(5) on size 3: java.lang.IndexOutOfBoundsException: Index: 5, Size: 3
  listIterator(4) on size 3: java.lang.IndexOutOfBoundsException: Index: 4, Size: 3
  get(-1) on size 3: java.lang.IndexOutOfBoundsException: Index: -1, Size: 3
  removeFirst() on empty: java.util.NoSuchElementException
  getLast() on empty: java.util.NoSuchElementException
  element() on empty: java.util.NoSuchElementException
  pop() on empty: java.util.NoSuchElementException
  on empty: poll() null, peek() null, pollLast() null, peekFirst() null (the null family never throws)
  for-each over [a, b, c] removing b when seen: no exception, saw [a, b], list [a, c] (c was never visited: hasNext is nextIndex < size, no check)
  the same removing a: ConcurrentModificationException after seeing [a]
  stale iterator, nothing returned yet: set -> IllegalStateException, remove -> ConcurrentModificationException (set checks 'nothing returned' first, remove checks the modCount first)
  list.set while iterating is fine (not structural): [a, B, C]
  next(), add(x), remove(): IllegalStateException; list [a, x, b, c], nextIndex 2
  from the end: previous(), remove(): [a, b], nextIndex 2 | next(), remove(): [b], nextIndex 0
  reversed() view: rv.addFirst(z), rv.add(y) -> list [y, a, b, c, z], view [z, c, b, a, y], view class ReverseOrderLinkedListView, rv.get(0) z, same list? true
  descendingIterator: [z, c, b, a, y]
  clone() is shallow: clone [k!], same element object true, clone modCount 1 (the clone starts at 0, then one add per element)
  nulls are allowed: [null, a, null], indexOf(null) 0, lastIndexOf(null) 2, poll() null (so a null from poll is ambiguous)

== 2. Rebuild = JDK = slow truth on random operation sequences ==
  20,000 sequences, 310,545 operations (36,512 on list iterators), 1,552,725 checks (result, size, modCount, both link chains, walk length), failed sequences: 0
  operations that threw on the JDK: 91,597 {ConcurrentModificationException=8302, IllegalStateException=3455, IndexOutOfBoundsException=48288, NoSuchElementException=31552}

== 3. Planted bugs (each must fail at least one sequence) ==
  HALF_USES_LESS_OR_EQUAL        failed sequences: 1,887 of 20,000
  UNLINK_LAST_KEEPS_LAST         failed sequences: 12,810 of 20,000
  SET_BUMPS_MODCOUNT             failed sequences: 1,981 of 20,000
  ITR_REMOVE_ALWAYS_BACKS_UP     failed sequences: 33 of 20,000
  ADDALL_MODCOUNT_PER_ELEMENT    failed sequences: 2,462 of 20,000
  HASNEXT_CHECKS_COMOD           failed sequences: 1,226 of 20,000
  REMOVE_NULL_USES_EQUALS        failed sequences: 1,178 of 20,000
  ITR_ADD_KEEPS_LAST_RETURNED    failed sequences: 36 of 20,000
  POLL_THROWS_ON_EMPTY           failed sequences: 4,765 of 20,000
  SET_CHECKS_COMOD_FIRST         failed sequences: 1,042 of 20,000
caught 10 of 10; without a bug: 0 failed
```

**What the output shows:**
- Section 1 is the tour: the walking direction on the real JDK, `modCount` after each kind of change, the exception messages, the `null` family, the silent skip, the two stale-iterator checks, `remove` after `previous`, `reversed()`, `clone` and `null` elements.
- Section 2: 1,552,725 comparisons between my rebuild, the JDK and the slow truth, 0 failed. About 30% of the random operations throw on purpose (bad indexes, empty lists, stale iterators), and all four exception kinds appear thousands of times.
- Section 3: each planted bug is caught. `UNLINK_LAST_KEEPS_LAST` (12,810) is caught by the link check almost at once; the iterator bugs need longer stories (33 and 36).

**The independent check** (`xcheck.py`, run on the dump of `java ... LinkLab dump.txt`):

```python
# Independent check for Backend Day 129: replays every dumped sequence with a Python list, a modCount counter and an index-based list iterator
import sys
class Ex(Exception): pass
def run(ops):
    a, mod, it, out = [], 0, None, []
    def v(t): return None if t == 'null' else t
    def s(x): return 'null' if x is None else ('true' if x is True else 'false' if x is False else str(x))
    for line in ops.split(';'):
        o = line.split(' '); op = o[0]
        try:
            if op in ('add', 'addFirst', 'push', 'offerFirst'):
                a.insert(len(a) if op == 'add' else 0, v(o[1])); mod += 1; r = 'true' if op in ('add', 'offerFirst') else '-'
            elif op == 'ins':
                i = int(o[1])
                if not 0 <= i <= len(a): raise Ex('IndexOutOfBoundsException')
                a.insert(i, v(o[2])); mod += 1; r = '-'
            elif op in ('get', 'set', 'rem'):
                i = int(o[1])
                if not 0 <= i < len(a): raise Ex('IndexOutOfBoundsException')
                r = s(a[i])
                if op == 'set': a[i] = v(o[2])
                if op == 'rem': del a[i]; mod += 1
            elif op in ('remo', 'rlo', 'idx', 'lidx'):
                x = v(o[1]); hits = [i for i, y in enumerate(a) if y == x]
                if op in ('idx', 'lidx'): r = str(hits[0] if op == 'idx' else hits[-1]) if hits else '-1'
                else:
                    r = 'true' if hits else 'false'
                    if hits: del a[hits[0] if op == 'remo' else hits[-1]]; mod += 1
            elif op in ('rf', 'pop', 'rl', 'pf', 'pl', 'gf', 'gl', 'kf', 'kl'):
                front = op in ('rf', 'pop', 'pf', 'gf', 'kf')
                if not a:
                    if op in ('pf', 'pl', 'kf', 'kl'): r = 'null'
                    else: raise Ex('NoSuchElementException')
                else:
                    r = s(a[0] if front else a[-1])
                    if op in ('rf', 'pop', 'rl', 'pf', 'pl'): a.pop(0 if front else -1); mod += 1
            elif op == 'clear': a = []; mod += 1; r = '-'
            elif op == 'addAll':
                i = int(o[1])
                if not 0 <= i <= len(a): raise Ex('IndexOutOfBoundsException')
                new = [v(t) for t in o[2:]]; a[i:i] = new; r = 'true' if new else 'false'; mod += 1 if new else 0
            elif op == 'it':
                i = int(o[1])
                if not 0 <= i <= len(a): raise Ex('IndexOutOfBoundsException')
                it = {'c': i, 'last': -1, 'exp': mod}; r = '-'
            elif op in ('hn', 'hp', 'ni'): r = s(it['c'] < len(a)) if op == 'hn' else s(it['c'] > 0) if op == 'hp' else str(it['c'])
            else:                                                            # n, p, ir, is, ia
                if op == 'is' and it['last'] < 0: raise Ex('IllegalStateException')    # set: "nothing returned" is checked before the modCount
                if mod != it['exp']: raise Ex('ConcurrentModificationException')
                if op == 'n':
                    if it['c'] >= len(a): raise Ex('NoSuchElementException')
                    it['last'] = it['c']; it['c'] += 1; r = s(a[it['last']])
                elif op == 'p':
                    if it['c'] <= 0: raise Ex('NoSuchElementException')
                    it['c'] -= 1; it['last'] = it['c']; r = s(a[it['last']])
                elif op == 'ir':
                    if it['last'] < 0: raise Ex('IllegalStateException')
                    del a[it['last']]
                    if it['last'] < it['c']: it['c'] -= 1
                    it['last'] = -1; mod += 1; it['exp'] += 1; r = '-'
                elif op == 'is': a[it['last']] = v(o[1]); r = '-'
                else: a.insert(it['c'], v(o[1])); it['c'] += 1; it['last'] = -1; mod += 1; it['exp'] += 1; r = '-'
        except Ex as e: r = 'EX:' + str(e)
        out.append(f'{r} {mod}')
    return ';'.join(out), ','.join(s(x) for x in a)
seqs = differ = ops = 0
for line in open(sys.argv[1], encoding='utf-8'):
    o, res, fin = line.rstrip('\n').split('\t'); seqs += 1; ops += o.count(';') + 1
    r, f = run(o); differ += (r, f) != (res, fin)
print(f'sequences: {seqs:,}, operations: {ops:,}, differ from the JDK: {differ}')
```

```text
sequences: 3,000, operations: 46,234, differ from the JDK: 0
test of the test (the final list changed on 100 random lines of a copy): sequences: 3,000, differ from the JDK: 100
```

## 4. Timed: what each way costs
50,000 `Integer`s; 20,000 inserts in the middle of a 50,000-element list; the second of two rounds (the first warms up the JIT), 4 runs (milliseconds; times vary by machine and run):

| What | Run 1 | Run 2 | Run 3 | Run 4 |
|---|---|---|---|---|
| `for (i…) sum += linked.get(i)` | 901 | 905 | 908 | 929 |
| `for (int x : linked)` | 2 | 1 | 1 | 2 |
| `for (i…) sum += array.get(i)` | 1 | 0 | 1 | 0 |
| 20,000 × `ListIterator.add` in the middle (LinkedList) | 1 | 1 | 1 | 1 |
| 20,000 × `ArrayList.add(mid + i, x)` | 36 | 34 | 35 | 35 |
| 20,000 × `LinkedList.add(mid + i, x)` | 705 | 676 | 688 | 703 |

Memory, 1,000,000 elements (the same `Integer` added each time, so only the list's own memory counts), 3 runs: **LinkedList 24.2, 24.2, 24.3 bytes per element; ArrayList 6.3, 6.3, 6.3**.

- **A `get(i)` loop is about 900 times slower than for-each** on 50,000 elements: it walks about n²/4 = 625 million links in total (Practice Problem 2 computes it exactly), while the iterator walks each link once.
- **The famous LinkedList win is real only with an iterator:** 20,000 inserts at the cursor take 1 ms; the same inserts **by index** take about 700 ms, slower than `ArrayList`'s shifting (35 ms, a fast `System.arraycopy` of the 25,000 references after the insertion point each time, [Backend Day 118](day-118-how-system-arraycopy-arrays-copyof-and-clone-work-inside.md)). Walking to the index costs more than shifting a compact array.
- **Memory:** 24 bytes per node, as computed in Section 1.1. The `ArrayList`'s theory is 4 bytes per slot × capacity 1,215,487 after 1,000,000 adds (growing 1.5× from 10, Day 77) = about 4.9 bytes per element; I measured 6.3. My explanation, **not verified**: G1 puts an array this big into whole heap regions, so the rounding up shows in the measurement.

```java
import java.util.*;
// Backend Day 129: timings and memory (numbers vary between runs and machines). Run: java LinkTimed
public class LinkTimed {
    static long sink;
    static long ms(Runnable r) { long t = System.nanoTime(); r.run(); return (System.nanoTime() - t) / 1_000_000; }
    static long used() { for (int i = 0; i < 4; i++) System.gc(); Runtime r = Runtime.getRuntime(); return r.totalMemory() - r.freeMemory(); }
    public static void main(String[] a) {
        int k = 1_000_000; Integer one = 1;                                       // the same Integer every time, so only the list's own memory is counted
        long b0 = used(); LinkedList<Integer> big = new LinkedList<>(); for (int i = 0; i < k; i++) big.add(one); long b1 = used();
        ArrayList<Integer> arr = new ArrayList<>(); for (int i = 0; i < k; i++) arr.add(one); long b2 = used();
        System.out.printf("bytes per element (1,000,000 elements, approximate): LinkedList %.1f | ArrayList %.1f%n", (b1 - b0) / (double) k, (b2 - b1) / (double) k);
        int n = 50_000; LinkedList<Integer> ll = new LinkedList<>(); ArrayList<Integer> al = new ArrayList<>();
        for (int i = 0; i < n; i++) { ll.add(i); al.add(i); }
        for (int round = 0; round < 2; round++) {                                // round 0 warms up the JIT; round 1 is printed
            long g = ms(() -> { for (int i = 0; i < n; i++) sink += ll.get(i); });
            long it = ms(() -> { for (int x : ll) sink += x; });
            long ag = ms(() -> { for (int i = 0; i < n; i++) sink += al.get(i); });
            int m = 20_000; LinkedList<Integer> l2 = new LinkedList<>(ll); ArrayList<Integer> a2 = new ArrayList<>(al); LinkedList<Integer> l3 = new LinkedList<>(ll);
            long li = ms(() -> { ListIterator<Integer> p = l2.listIterator(n / 2); for (int i = 0; i < m; i++) p.add(i); });
            long ai = ms(() -> { for (int i = 0; i < m; i++) a2.add(n / 2 + i, i); });
            long lx = ms(() -> { for (int i = 0; i < m; i++) l3.add(n / 2 + i, i); });
            if (round == 1) {
                System.out.printf("%,d elements: get(i) loop on LinkedList %d ms | for-each on LinkedList %d ms | get(i) loop on ArrayList %d ms%n", n, g, it, ag);
                System.out.printf("%,d inserts in the middle: LinkedList ListIterator.add %d ms | ArrayList.add(index) %d ms | LinkedList.add(index) %d ms%n", m, li, ai, lx);
            }
        }
        sink += big.size() + arr.size(); if (sink == 42) System.out.println();
    }
}
```

## 5. Patterns in production practice
- **Default to `ArrayList` for lists and `ArrayDeque` for queues and stacks.** `LinkedList` wins only when you insert or remove at an iterator's position in a long list, and even then measure.
- **Never index into a `LinkedList` in a loop.** Code that takes a `List` parameter and calls `get(i)` may be handed a `LinkedList`; iterate instead, or check `list instanceof RandomAccess` (`ArrayList` has this marker interface, `LinkedList` doesn't).
- **Remove while iterating with `iterator.remove()` or `removeIf`,** never with `list.remove` inside a for-each (the silent skip in Section 1.6 is worse than an exception).
- **A queue that may hold `null`:** don't. Use `ArrayDeque` (refuses `null`) or an `Optional`/sentinel, so `poll() == null` means "empty".
- **LRU-style lists:** `LinkedHashMap` ([Backend Day 80](day-80-how-linkedhashmap-works-inside.md)) gives O(1) "find and move to the end"; a `LinkedList` alone needs an O(n) search to find the node.
- **Threads:** `LinkedList` is not thread-safe; use `ConcurrentLinkedQueue` ([Backend Day 96](day-96-how-concurrentlinkedqueue-works-inside.md)) or a `BlockingQueue` for producer/consumer work.

## 6. Java built-ins used today, explained
- **`LinkedList` (`java.util`):** the doubly linked list of this lesson; implements `List` and `Deque` (and, in JDK 21, `SequencedCollection` through them).
- **`AbstractSequentialList`:** a base class for lists that are walked rather than indexed; it implements `get(i)` etc. through `listIterator(i)`, but `LinkedList` overrides them with `node(index)`.
- **`ListIterator`:** an iterator that goes both ways and can `add`, `set` and `remove` at the cursor; `nextIndex()` / `previousIndex()`.
- **`ConcurrentModificationException`, `IllegalStateException`, `NoSuchElementException`, `IndexOutOfBoundsException`:** the four exceptions of this lesson, all unchecked.
- **`Field.setAccessible(true)` + `--add-opens java.base/java.util=ALL-UNNAMED`:** the reflection used to read `modCount`, `first` and `last`. Without the flag, JDK 17+ refuses (`InaccessibleObjectException`, from memory). Only for learning; never in production code.
- **`Runtime.totalMemory() − freeMemory()` after `System.gc()`:** a rough heap measurement, good to a few percent here, and easily fooled by garbage (the fix disclosed above).

## 7. Common mistakes
1. **`for (int i = 0; i < list.size(); i++) list.get(i)` on a `LinkedList`:** O(n²); 900 ms instead of 1 ms for 50,000 elements.
2. **`list.remove(x)` inside a for-each:** a `ConcurrentModificationException`, or worse, a silent skip when `x` is the next-to-last element.
3. **`remove(1)` on a `LinkedList<Integer>`** removes the element at **index 1**, not the value 1 (Practice Problem 7). Use `remove(Integer.valueOf(1))`.
4. **Thinking `LinkedList` inserts are O(1) "anywhere":** only at an iterator's position or at the ends; `add(i, x)` walks first.
5. **Calling `iterator.remove()` twice, or after `add()`:** `IllegalStateException`.
6. **Relying on `ConcurrentModificationException`** for correctness: it is best effort; between threads it may not appear at all.
7. **Treating `poll() == null` as "empty"** when the list may hold `null`.
8. **Assuming `reversed()` copies:** it is a live view; adding to it changes the list.
9. **Assuming `clone()` copies the elements:** it is shallow.
10. **Using `LinkedList` as a stack or queue by default:** `ArrayDeque` is smaller and faster (Day 77).

## 8. Every-corner checklist
- [ ] Empty list: `getFirst`/`removeFirst`/`element`/`pop` throw `NoSuchElementException`; `peek`/`poll` return `null`.
- [ ] One element: `first == last`; removing it sets both to `null`.
- [ ] Index checks: element index for `get`/`set`/`remove(i)`, position index for `add(i, x)`, `addAll(i, c)`, `listIterator(i)`; messages `Index: i, Size: n`.
- [ ] `node(index)`: from `first` if `index < size >> 1`, else from `last`; the middle of an odd size from the back.
- [ ] `modCount`: +1 per add/remove, +1 per non-empty `addAll`, +1 per `clear` (even empty), +0 for `set`, a failed `remove(Object)` or an empty `addAll`.
- [ ] Iterator: `remove` after `next` moves the index back; after `previous` it doesn't; `add` clears `lastReturned`; `set` checks `lastReturned` before the `modCount`.
- [ ] `hasNext()` doesn't check `modCount`: the silent skip.
- [ ] `null` elements: allowed; searches use `==` for `null`.
- [ ] `clone` shallow; `reversed()` a view; `descendingIterator` walks from the end.
- [ ] `clear` is O(n) and unlinks every node.

## 9. Interview questions with answers
1. **ArrayList or LinkedList?** `ArrayList` almost always: O(1) `get`, compact memory (4 bytes a slot vs 24 a node), cache-friendly. `LinkedList` only for many inserts/removes at an iterator's position, and `ArrayDeque` beats it as a queue.
2. **Why is `get(i)` slow on a `LinkedList`?** It walks from the nearer end, up to n/2 links. A loop of `get(i)` is O(n²).
3. **How does `LinkedList.get` decide where to start?** `index < size >> 1` from `first`, else from `last`.
4. **What is `modCount`?** A count of structural changes; iterators compare it with their own copy and throw `ConcurrentModificationException` on a difference.
5. **Is fail-fast guaranteed?** No: best effort, single-threaded, and `hasNext()` doesn't check, so removing the next-to-last element during a for-each ends the loop silently.
6. **How do you remove while iterating?** `Iterator.remove()`, or `removeIf`.
7. **What does a `LinkedList` node cost?** 24 bytes with compressed references, plus the element; measured 24.2 per element.
8. **Why does `clear` walk the list?** To cut every link so the GC can free nodes even if an iterator or an old-generation node still points at them.
9. **Can a `LinkedList` hold `null`?** Yes, and that makes `poll() == null` ambiguous; `ArrayDeque` refuses `null`.
10. **What is `reversed()`?** JDK 21's `SequencedCollection` method; for `LinkedList` it returns a reverse-ordered **view** whose changes go to the list.
11. **Why is the node doubly linked?** To unlink in O(1) given the node, and to walk from either end.

## 10. Scenario-based questions
1. **"An export job got 100 times slower when a teammate changed `ArrayList` to `LinkedList`."** Look for `get(i)` in a loop (or a library doing it); iterate instead or switch back. Section 4: 900 ms vs 1 ms.
2. **"Our cleanup loop sometimes leaves one item behind and never throws."** A `list.remove` inside a for-each that hits the next-to-last element: the silent skip. Use `removeIf`.
3. **"A worker queue occasionally 'drains' early."** Someone put `null` in a `LinkedList` queue and the consumer treats `poll() == null` as empty. Use `ArrayDeque` (it throws on `null`) and fix the producer.
4. **"A cache of 10 million entries uses 400 MB more than estimated."** `LinkedList` nodes (24 bytes) plus boxed values (16): 40 bytes an element vs about 4–6 in an `ArrayList` of the same elements. Use arrays or a primitive collection.
5. **"Two threads share a `LinkedList` and sometimes the size is wrong."** It is not thread-safe; links and `size` update without locking. Use `ConcurrentLinkedQueue` or a lock.

## 11. Practice tasks and quick revision
**Practice:** [day-129-practice-problems.md](day-129-practice-problems.md): 12 problems.

**Tasks:**
1. Write your own doubly linked list with `node(index)` from the nearer end and a list iterator, and compare it with the JDK on 10,000 random operation sequences.
2. Time a `get(i)` loop for 10,000, 20,000 and 40,000 elements and check that it grows about 4 times when n doubles.
3. Show the silent skip with an `ArrayList` too, and explain it from `hasNext()`.

**Quick revision:**
- Fields: `first`, `last`, `size`; node = `prev`, `item`, `next` (24 bytes).
- Ends O(1); `node(index)` from `first` if `index < size >> 1`, else from `last`; the middle is a walk.
- `modCount` counts structural changes only; `set` never; `addAll` once; `clear` always.
- Iterator: `lastReturned`, `next`, `nextIndex`, `expectedModCount`; `remove` after `previous` keeps the index; `add` clears `lastReturned`; `set` checks state before `modCount`.
- `hasNext()` doesn't check: removing the next-to-last element in a for-each skips silently.
- Two `Deque` families: throw vs `null`; `null` elements make `poll` ambiguous.
- `clone` shallow, `reversed()` a view (JDK 21), `clear` O(n).
- Measured: `get(i)` loop 900× slower than for-each (50,000); iterator inserts 1 ms vs 700 ms by index; 24.2 bytes per node.
- Related: hand-made linked lists in [java-dsa Day 21](../java-dsa/day-21-linked-lists.md); `Collections.rotate`'s `LinkedList` quirk in [Backend Day 127](day-127-how-collections-reverse-rotate-and-the-list-algorithms-work-inside.md); `LinkedList` splitting in parallel streams in [Backend Day 67](day-67-parallel-streams-and-fork-join.md).
