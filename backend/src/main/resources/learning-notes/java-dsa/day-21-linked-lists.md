# Day 21: Linked Lists (singly, doubly, the classic tricks, and java.util.LinkedList inside)

## 1. Simple explanation
> **In one line:** a linked list is a chain of nodes, where each node holds a value and a link to the next node.
>
> **Picture:** a treasure hunt: each clue tells you only where the next clue is hidden.

An array keeps its items in **one row of neighbouring boxes**. A **linked list** keeps each item in its **own little box (a node)**, and every node holds a **pointer** (a reference) to the next node. The list itself only remembers where the first node is: the **head**.

**Child-level picture: a treasure hunt.** Each clue card has a prize written on it and says where the next card is hidden. To reach the 5th card you must follow cards 1, 2, 3, 4 first: there's no shortcut. But adding a new card in the middle is easy: change one card to point to the new card, and make the new card point to where the old one pointed. Nobody has to move.

That's the whole trade-off:
- **Array:** jump to any index instantly (O(1)), but inserting or deleting in the middle shifts everything (O(n)).
- **Linked list:** reaching index i means walking (O(n)), but once you're **at** a node, inserting or deleting next to it is O(1).

## 2. Key definitions
> **In one line:** the words used in this note, each explained in plain English with a tiny example.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning |
|------|---------------|
| **Node** | One box: a value plus a reference to the next node (and, in a doubly linked list, the previous one) |
| **Head** | The first node; the list is reached through it |
| **Tail** | The last node; its `next` is `null` |
| **Singly linked** | Each node knows only the **next** node |
| **Doubly linked** | Each node knows the **next** and the **previous** node |
| **Circular** | The tail points back to the head instead of to `null` |
| **Dummy (sentinel) node** | A fake node placed before the head so the head needs no special cases |
| **Traversal** | Walking from the head along `next` references |
| **Cycle** | A node's `next` points back to an earlier node, so walking never reaches `null` |
| **Slow/fast pointers** | Two references moving 1 and 2 steps at a time (middle of the list, cycle detection) |
| **Head / tail** | The first / last node of the list (example: `head.next` is the second node) |
| **Sentinel (dummy) node** | A fake node before the head (or after the tail) so edge cases disappear (example: `Node dummy = new Node(0); dummy.next = head;`) |

## 2a. New words in this note, in plain language
> **In one line:** every new word used below, explained as if to a child, so nothing later is a mystery.
>
> **Picture:** a treasure hunt where each card says "the next card is under the red chair": the cards are nodes, the arrows are the hints.

| Word | Plain meaning |
|---|---|
| Node | one box holding a value and an arrow (a reference) to the next box |
| Reference / pointer | the "address" of an object; following it takes you to the box it names |
| Head | the first node; holding the head means holding the whole list |
| Tail | the last node; its `next` is `null` (in a non-circular list) |
| `null` | "no box here": the end of the chain |
| Singly linked | each node knows only the next node |
| Doubly linked | each node knows the next and the previous node |
| Circular list | the last node points back to the first, so there is no end |
| Dummy node | a fake node placed before the head so the head needs no special case |
| Sentinel | a dummy node that always stays at an end (head sentinel, tail sentinel) |
| Splice / unlink | change a few arrows to put a node in or take it out, without moving the others |
| Traverse / walk | visit the nodes one by one by following `next` |
| Slow and fast pointers | two walkers, one moving 1 step and one moving 2 steps per turn |
| Floyd's algorithm | the slow/fast trick that finds out whether a list has a loop (cycle) |
| Cycle | a chain that comes back to a node it already passed, so walking never ends |
| Identity vs equality | `==` asks "the same box?"; `equals` asks "the same value?" |
| Iterator | a cursor object that walks a collection; `ListIterator` can also add, remove and set |
| Fail-fast | Java's iterators throw `ConcurrentModificationException` when the list changed behind their back |
| `modCount` | a counter inside the list that goes up on every structural change, so iterators can notice |
| Stable merge | when two values are equal, the one from the first list comes first |
| Cache friendly | data stored side by side in memory, which the CPU reads fast; linked nodes are scattered |
| Amortized O(1) | usually O(1), with a rare slow step (like `ArrayList` growing) spread over many fast ones |

## 3. Building a singly linked list by hand
> **In one line:** make nodes, connect each `next`, and keep a `head` reference to the first node.
>
> **Picture:** linking paper clips into a chain and holding the first clip.

```java
public class SinglyLinked {  // a singly linked list built by hand
    static class Node {                          // one box
        int val;                                 // the item
        Node next;                               // the next box (null = end of the list)
        Node(int val) { this.val = val; }        // a new box points nowhere yet
    }

    static Node head;                            // first node (null = empty list)

    static void addFirst(int v) {                // O(1)
        Node n = new Node(v);                    // new box
        n.next = head;                           // it points to the old first box
        head = n;                                // and becomes the new first box
    }

    static void addLast(int v) {                 // O(n) without a tail reference
        Node n = new Node(v);  // new box
        if (head == null) { head = n; return; }  // empty list: the new node is the head
        Node cur = head;                         // start at the head
        while (cur.next != null) cur = cur.next; // walk to the last node
        cur.next = n;                            // hang the new node after it
    }

    static void deleteValue(int v) {             // delete the first node holding v
        Node dummy = new Node(0);                // fake node before the head
        dummy.next = head;  // the dummy points at the real head
        Node prev = dummy;                       // the node BEFORE the one we inspect
        while (prev.next != null && prev.next.val != v) prev = prev.next; // find it
        if (prev.next != null) prev.next = prev.next.next; // skip over it: it's gone
        head = dummy.next;                       // the head may have changed
    }

    static String show() {  // the list as "1 -> 2 -> 3", or EMPTY
        StringBuilder sb = new StringBuilder();  // the text being built
        for (Node cur = head; cur != null; cur = cur.next) { // the standard traversal loop
            if (sb.length() > 0) sb.append(" -> ");  // an arrow between values
            sb.append(cur.val);  // the value
        }
        return sb.length() == 0 ? "EMPTY" : sb.toString();  // EMPTY for an empty list
    }

    public static void main(String[] args) {  // program starts here
        addLast(2); addLast(3); addFirst(1); addLast(4); // 1 -> 2 -> 3 -> 4
        System.out.println(show());  // 1 -> 2 -> 3 -> 4
        deleteValue(1);                          // delete the head
        deleteValue(3);                          // delete from the middle
        System.out.println(show());              // 2 -> 4
    }
}
```
**The dummy node trick:** deleting the head is normally a special case (`head = head.next`). With a dummy node in front, the head is just "the node after dummy", so one piece of code handles every position. Use it whenever the head might change.

**Deleting = skipping.** `prev.next = prev.next.next` makes nothing point to the removed node any more; the garbage collector frees it later.

## 4. Reversing a list (the most-asked linked-list question)
> **In one line:** walk the list, turning each arrow around, keeping `prev`, `cur` and a saved `next`.
>
> **Picture:** a conga line where each person turns around to face the person who was behind them.

Walk once, turning every arrow around. Keep three references: `prev` (the already-reversed part), `cur` (the node being turned), and `next` (saved before we break the link).
```java
public class ReverseList {  // two ways to reverse a list
    static class Node { int val; Node next; Node(int v) { val = v; } }  // one box: a value and the next box

    static Node reverse(Node head) {  // iterative reverse: O(n) time, O(1) space
        Node prev = null;                        // reversed part starts empty
        Node cur = head;                         // node to turn around
        while (cur != null) {  // until every arrow is turned
            Node next = cur.next;                // 1. remember the rest of the list
            cur.next = prev;                     // 2. turn this arrow backwards
            prev = cur;                          // 3. the reversed part now starts at cur
            cur = next;                          // 4. move on to the rest
        }
        return prev;                             // prev is the new head
    }

    static Node reverseRecursive(Node head) {  // recursive reverse: O(n) stack
        if (head == null || head.next == null) return head; // 0 or 1 nodes: already reversed
        Node newHead = reverseRecursive(head.next); // reverse everything after head (trust it)
        head.next.next = head;                   // the node after head now points back to head
        head.next = null;                        // head becomes the tail
        return newHead;  // the old tail is the new head
    }

    public static void main(String[] args) {  // program starts here
        Node h = new Node(1); h.next = new Node(2); h.next.next = new Node(3); // 1 -> 2 -> 3
        h = reverse(h);                          // 3 -> 2 -> 1
        h = reverseRecursive(h);                 // back to 1 -> 2 -> 3
        for (Node c = h; c != null; c = c.next) System.out.print(c.val + " "); // 1 2 3
        System.out.println();  // end the line
    }
}
```
Iterative: O(n) time, O(1) space. Recursive: O(n) time, **O(n) stack** (a 100,000-node list can overflow it, Day 18).

**Dry run: reversing `1 → 2 → 3`**

| Step | prev | cur | next (saved) | Link changed | List state |
|---|---|---|---|---|---|
| start | null | 1 | | | 1 → 2 → 3 |
| 1 | null | 1 | 2 | 1.next = null | 1 (cut off), and 2 → 3 still waiting |
| | 1 | 2 | | move prev and cur | |
| 2 | 1 | 2 | 3 | 2.next = 1 | 2 → 1, and 3 still waiting |
| | 2 | 3 | | | |
| 3 | 2 | 3 | null | 3.next = 2 | 3 → 2 → 1 |
| end | 3 | null | | | the new head is `prev` = **3** |

## 5. Slow and fast pointers: middle and cycles
> **In one line:** one pointer moves 1 step and another 2 steps; they find the middle, and they meet if there is a cycle.
>
> **Picture:** two runners on a track: if the track is a loop, the fast runner laps the slow one.

```java
public class SlowFast {  // slow and fast pointers
    static class Node { int val; Node next; Node(int v) { val = v; } }  // one box: a value and the next box

    static Node middle(Node head) {              // for an even length, returns the SECOND middle
        Node slow = head, fast = head;  // both start at the head
        while (fast != null && fast.next != null) { // fast can still take two steps
            slow = slow.next;                    // 1 step
            fast = fast.next.next;               // 2 steps
        }
        return slow;                             // fast reached the end, so slow is halfway
    }

    static boolean hasCycle(Node head) {         // Floyd's "tortoise and hare"
        Node slow = head, fast = head;  // both start at the head
        while (fast != null && fast.next != null) {  // fast can still take two steps
            slow = slow.next;  // 1 step
            fast = fast.next.next;  // 2 steps
            if (slow == fast) return true;       // the hare lapped the tortoise: there's a loop
        }
        return false;                            // fast fell off the end: no loop
    }

    static Node cycleStart(Node head) {  // the first node of the loop, or null
        Node slow = head, fast = head;  // both start at the head
        while (fast != null && fast.next != null) {  // fast can still take two steps
            slow = slow.next;  // 1 step
            fast = fast.next.next;  // 2 steps
            if (slow == fast) {                  // they met inside the loop
                Node p = head;                   // start a new pointer at the head
                while (p != slow) { p = p.next; slow = slow.next; } // both move 1 step
                return p;                        // they meet exactly at the loop's entrance
            }
        }
        return null;                             // no loop
    }

    public static void main(String[] args) {  // program starts here
        Node[] n = new Node[6];  // six boxes
        for (int i = 0; i < 6; i++) n[i] = new Node(i * 10); // 0 10 20 30 40 50
        for (int i = 0; i < 5; i++) n[i].next = n[i + 1];    // chain them
        System.out.println(middle(n[0]).val);    // 30 (second middle of 6)
        System.out.println(hasCycle(n[0]));      // false
        n[5].next = n[2];                        // 50 → 20 creates a loop
        System.out.println(hasCycle(n[0]));      // true
        System.out.println(cycleStart(n[0]).val); // 20
    }
}
```
**Why the cycle start trick works:** say the loop starts `a` steps from the head and they meet `b` steps into the loop, which has length `L`. Slow walked `a + b`; fast walked twice as far, `2(a + b)`, which is `a + b` plus some whole laps `kL`. So `a + b = kL`, which means `a = kL − b`: walking `a` more steps from the meeting point lands exactly on the loop's start, the same place a pointer walking `a` steps from the head arrives. O(n) time, **O(1) space** (a `HashSet` of visited nodes also works, with O(n) space).

**Dry run: Floyd's cycle check on `1 → 2 → 3 → 4 → 5 → (back to 3)`**

| Step | slow (1 step) | fast (2 steps) | Same node? |
|---|---|---|---|
| start | 1 | 1 | (skip the start) |
| 1 | 2 | 3 | no |
| 2 | 3 | 5 | no |
| 3 | 4 | 4 (5 → 3 → 4) | **yes: there is a cycle** |

To find where the cycle starts, put one pointer back at the head and move both 1 step at a time: they meet at node **3**.

## 6. More classic techniques
> **In one line:** dummy heads, a gap of n between two pointers, and merging by relinking cover most list problems.
>
> **Picture:** the standard knots a sailor learns: a handful covers almost every job.

| Problem | Technique |
|---|---|
| Merge two sorted lists | dummy node + one pointer per list; relink nodes, no new nodes needed (Day 14's merge) |
| Remove the n-th node from the end | move `fast` n steps ahead, then move both until `fast` reaches the end; `slow` is just before the target (use a dummy) |
| Palindrome list | find the middle, reverse the second half, compare both halves, (optionally) reverse it back |
| Reverse in groups of k | count k nodes, reverse them, connect to the recursively/iteratively reversed rest |
| Intersection of two lists | walk A then B, and B then A: the two pointers meet at the intersection (or both at null) |
| Add two numbers stored as digits | walk both lists with a carry, like adding on paper |
| LRU cache | HashMap of key → node + doubly linked list (Day 16 Problem 12) |

## 6a. Code for the two most-asked techniques: merge and remove-from-end
> **In one line:** merge two sorted lists with a dummy node, and remove the n-th node from the end with a two-pointer gap.
>
> **Picture:** zipping two sorted queues together, and using a stick of length n to find the n-th fence post from the end.

**Merge two sorted lists** is the same idea as merging in merge sort (Day 19), but instead of copying values into a new array, we **re-hang the existing nodes**. A dummy node gives the result a place to start, and `tail` always stands on the last node of the result.

**Remove the n-th node from the end** in one pass: send `fast` n steps ahead, then move both. When `fast` stands on the last node, `slow` is exactly one node **before** the target. Starting both at a dummy means "remove the head" (n = length) needs no special case.
```java
public class MergeRemove {  // merge two sorted lists, and remove the n-th from the end
    static class Node { int val; Node next; Node(int v) { val = v; } } // one box

    static Node merge(Node a, Node b) {          // both lists are sorted
        Node dummy = new Node(0);                // fake start: no special case for the first pick
        Node tail = dummy;                       // last node of the merged list so far
        while (a != null && b != null) {         // both lists still have nodes
            if (a.val <= b.val) {                // <= keeps equal values in order (stable)
                tail.next = a;                   // hang a's node on the result
                a = a.next;                      // move along list a
            } else {  // b's value is smaller
                tail.next = b;                   // hang b's node on the result
                b = b.next;                      // move along list b
            }
            tail = tail.next;                    // the result grew by one node
        }
        tail.next = (a != null) ? a : b;         // one list is empty: attach the rest of the other
        return dummy.next;                       // the real head is after the dummy
    }

    static Node removeNthFromEnd(Node head, int n) {  // removes the n-th node from the end in one pass
        Node dummy = new Node(0);                // in case we must delete the head itself
        dummy.next = head;  // the dummy points at the real head
        Node fast = dummy, slow = dummy;         // both start before the head
        for (int i = 0; i < n; i++) fast = fast.next; // fast goes n steps ahead
        while (fast.next != null) {              // walk both until fast stands on the last node
            fast = fast.next;  // move both
            slow = slow.next;  // keeping the gap of n
        }
        slow.next = slow.next.next;              // slow is just before the target: skip it
        return dummy.next;                       // the head may have changed
    }

    static Node build(int... v) {                // helper: array → list
        Node dummy = new Node(0), t = dummy;  // fake start and the tail of the new list
        for (int x : v) { t.next = new Node(x); t = t.next; }  // append each value
        return dummy.next;  // the real head
    }

    static String show(Node h) {                 // helper: list → "1 2 3"
        StringBuilder sb = new StringBuilder();  // the text being built
        for (Node c = h; c != null; c = c.next) sb.append(c.val).append(' ');  // each value and a space
        return sb.toString().trim();  // no trailing space
    }

    public static void main(String[] args) {  // program starts here
        System.out.println(show(merge(build(1, 4, 7), build(2, 3, 8, 9)))); // 1 2 3 4 7 8 9
        System.out.println(show(removeNthFromEnd(build(10, 20, 30, 40, 50), 2))); // 10 20 30 50
        System.out.println(show(removeNthFromEnd(build(10, 20), 2))); // 20 (the head was removed)
    }
}
```
| Method | Time | Space | Why |
|---|---|---|---|
| `merge` | O(n + m) | O(1) | each node is looked at once; no new nodes, only re-linking |
| `removeNthFromEnd` | O(L) | O(1) | one walk of length L with a fixed gap of n between the pointers |

**Trace of merge `1 4 7` with `2 3 8 9`:** pick 1 (a), 2 (b), 3 (b), 4 (a), 7 (a); now `a` is empty, so attach `8 9` in one step. Result `1 2 3 4 7 8 9`.

**Trace of "remove 2nd from end" in `10 20 30 40 50`:** fast moves 2 steps from the dummy to 20. Both move until fast is at 50: slow walks dummy → 10 → 20 → 30. `slow.next` is 40, so 40 is skipped.

## 7. Doubly linked lists (full code with sentinels)
> **In one line:** each node links both ways, and sentinel nodes at both ends remove every special case.
>
> **Picture:** a train where every carriage is coupled front and back, with an engine at each end that never leaves.

Each node has `prev` and `next`. Deleting a node you already **hold** is O(1) (no need to find the previous one):
```java
node.prev.next = node.next;                     // the node before skips over it
node.next.prev = node.prev;                     // the node after points back past it
```
With dummy `head` and `tail` sentinels, there are never `null` neighbours to check. The cost: one more reference per node, and twice as many links to keep correct on every change.

**Child-level picture:** a line of children holding hands with **both** hands. Anyone can let go and step out, and the two neighbours simply join hands. In a singly linked list each child holds only the hand in front, so to remove a child you must first find who is holding **their** hand.

```java
public class MyDoublyList {  // a doubly linked list with two sentinels
    static class Node {                          // one box with two arrows
        int val;                                 // the item
        Node prev, next;                         // the box before and the box after
        Node(int v) { val = v; }  // a new box points nowhere yet
    }

    private final Node head = new Node(0);       // sentinel before the first real node
    private final Node tail = new Node(0);       // sentinel after the last real node
    private int size = 0;                        // number of real nodes

    MyDoublyList() {  // builds an empty list
        head.next = tail;                        // empty list: the two sentinels face each other
        tail.prev = head;  // and back
    }

    private void insertBetween(Node a, Node n, Node b) { // a <-> n <-> b, O(1)
        n.prev = a;                              // new node looks back at a
        n.next = b;                              // and forward at b
        a.next = n;                              // a now points to the new node
        b.prev = n;                              // b now points back to the new node
        size++;  // one more real node
    }

    void addFirst(int v) { insertBetween(head, new Node(v), head.next); } // O(1)
    void addLast(int v)  { insertBetween(tail.prev, new Node(v), tail); } // O(1)

    void unlink(Node n) {                        // remove a node we hold, O(1)
        n.prev.next = n.next;                    // the node before skips over n
        n.next.prev = n.prev;                    // the node after points back past n
        n.prev = n.next = null;                  // help the GC and catch bugs early
        size--;  // one fewer real node
    }

    int removeFirst() {                          // O(1)
        if (size == 0) throw new java.util.NoSuchElementException(); // nothing to remove
        Node n = head.next;                      // first real node
        unlink(n);  // take it out
        return n.val;  // hand back its value
    }

    int removeLast() {                           // O(1)
        if (size == 0) throw new java.util.NoSuchElementException();  // nothing to remove
        Node n = tail.prev;                      // last real node
        unlink(n);  // take it out
        return n.val;  // hand back its value
    }

    String forward() {                           // walk head → tail
        StringBuilder sb = new StringBuilder();  // the text being built
        for (Node c = head.next; c != tail; c = c.next) sb.append(c.val).append(' ');  // each value from the front
        return sb.toString().trim();  // no trailing space
    }

    String backward() {                          // walk tail → head (only possible when doubly linked)
        StringBuilder sb = new StringBuilder();  // the text being built
        for (Node c = tail.prev; c != head; c = c.prev) sb.append(c.val).append(' ');  // each value from the back, using prev links
        return sb.toString().trim();  // no trailing space
    }

    public static void main(String[] args) {  // program starts here
        MyDoublyList d = new MyDoublyList();  // an empty list
        d.addLast(2); d.addLast(3); d.addFirst(1); d.addLast(4); // 1 2 3 4
        System.out.println(d.forward() + " | " + d.backward()); // 1 2 3 4 | 4 3 2 1
        System.out.println(d.removeFirst() + " " + d.removeLast()); // 1 4
        System.out.println(d.forward() + " size=" + d.size); // 2 3 size=2
    }
}
```
- `addFirst`, `addLast`, `removeFirst`, `removeLast` and `unlink` are all **O(1)** time and O(1) extra space.
- **The 4-link rule:** inserting changes 4 references (`n.prev`, `n.next`, `a.next`, `b.prev`); removing changes 2. Draw the boxes on paper whenever you write these, and set the new node's own links **first**, so you never lose a neighbour.
- This exact class plus a `HashMap<key, Node>` is the heart of an **LRU cache** (Day 16 Problem 12, and Problem 12 of today's practice set).

## 7a. Circular linked lists
> **In one line:** the last node points back to the first, so a loop must stop when it gets back to where it started.
>
> **Picture:** a merry-go-round: there's no last horse, you stop when you see your starting horse again.

The tail's `next` points back to the head, so there is **no `null` at the end**. Useful for anything that goes round and round: round-robin load balancing, turn-taking in games, the Josephus problem, a playlist on repeat.
```java
public class RoundRobin {  // round-robin with a circular list
    static class Node { String name; Node next; Node(String s) { name = s; } } // one server

    public static void main(String[] args) {  // program starts here
        Node a = new Node("api-1"), b = new Node("api-2"), c = new Node("api-3"); // three servers
        a.next = b; b.next = c; c.next = a;      // circular: the last points back to the first
        Node cur = a;                            // whose turn it is
        StringBuilder sb = new StringBuilder();  // the log of who took each request
        for (int req = 1; req <= 7; req++) {     // send 7 requests
            sb.append(req).append("->").append(cur.name).append(' '); // this server takes it
            cur = cur.next;                      // next server; never null in a circle
        }
        System.out.println(sb.toString().trim()); // 1->api-1 2->api-2 3->api-3 4->api-1 ...

        // Printing a circular list: stop when you come back to the start, NOT at null.
        Node p = a;  // start at api-1
        do {  // do the body first, then check
            System.out.print(p.name + " ");      // api-1 api-2 api-3
            p = p.next;  // move on
        } while (p != a);                        // back at the start: one full lap done
        System.out.println();  // end the line

        // Removing api-2 (we stand on api-1, the node before it):
        a.next = a.next.next;                    // api-1 → api-3, api-2 is out of the ring
        p = a;  // start again at api-1
        do { System.out.print(p.name + " "); p = p.next; } while (p != a); // api-1 api-3
        System.out.println();  // end the line
    }
}
```
- **The big trap:** `while (p != null)` never ends on a circular list. Stop when you are **back at the start** (`do { ... } while (p != start)`), or count the nodes.
- `do-while` is used so the start node itself is processed before the "are we back?" check.
- Moving to the next item: O(1). Printing all: O(n). Removing the node after the one you stand on: O(1).
- A circular list is a list **with a deliberate cycle**: Floyd's algorithm (section 5) returns `true` for it.

## 8. How it works inside: `java.util.LinkedList`
> **In one line:** `java.util.LinkedList` is a doubly linked list with `first` and `last` references and a size counter.
>
> **Picture:** a train with a driver's cab at both ends.

```java
// Simplified from the JDK:
public class LinkedList<E> extends AbstractSequentialList<E> implements List<E>, Deque<E> {  // the JDK class: a doubly linked list that is also a deque
    transient int size = 0;                      // number of nodes
    transient Node<E> first;                     // head
    transient Node<E> last;                      // tail

    private static class Node<E> {  // one node of the JDK list
        E item;                                  // the element
        Node<E> next;                            // the following node
        Node<E> prev;                            // the previous node
    }
}
```
- **Doubly linked, with `first` and `last`,** and no dummy nodes. So `addFirst`, `addLast`, `removeFirst`, `removeLast`, `getFirst`, `getLast` are all **O(1)**.
- **`get(i)`, `set(i, x)`, `add(i, x)`, `remove(i)`** first have to **find** node i. The JDK's `node(i)` walks from `first` if `i < size / 2`, otherwise backwards from `last`, so at most n/2 steps, but that's still **O(n)**.
- **A classic trap:** `for (int i = 0; i < list.size(); i++) list.get(i)` on a LinkedList is **O(n²)**: each `get` walks again. Use a for-each loop or an iterator: O(n).
- **Removing while iterating:** `ListIterator.remove()` / `add()` are O(1), because the iterator already stands at the node. Calling `list.remove(x)` inside a for-each loop instead throws `ConcurrentModificationException` (`modCount` check, like HashMap in Day 16). Careful: if the removed element was the **second to last**, the loop just ends quietly without throwing (because `hasNext()` returns false), so a test can pass by luck.
- **Memory:** each node is an object with a 12-byte header + 3 references ≈ **24 bytes**, on top of the element itself. An `ArrayList` slot is 4 bytes (with compressed references). For a million `Integer`s that's roughly 24 MB of nodes vs 4 MB of slots, plus a lot of extra work for the garbage collector.
- **Cache misses:** nodes are allocated one by one and can end up far apart in memory, so a traversal jumps around; an array scan reads neighbouring memory (Day 13). In practice an `ArrayList` is often faster even for middle insertions on small to medium lists, because `System.arraycopy` of a few thousand references is very fast.
- **Allows `null`** elements (unlike ArrayDeque), and implements both `List` and `Deque`.
- Not thread-safe.

**When is `LinkedList` actually the right choice?** Rarely: when you hold iterators and insert/remove at those positions often, or when you need a `List` and a `Deque` at once with nulls. For a queue or stack use `ArrayDeque`; for indexing use `ArrayList`. Even Joshua Bloch, who wrote it, has joked that he never uses it.

## 8a. How it works inside: `ListIterator`, `removeIf` and the recursion stack
> **In one line:** `ListIterator`, `removeIf` and recursive list code, shown with what they really do.
>
> **Picture:** a guided tour that lets you remove a carriage while walking past it.

```java
import java.util.Iterator;  // plain forward iterator
import java.util.LinkedList;  // the JDK linked list
import java.util.ListIterator;  // iterator that can also remove and add

public class IterDemo {  // ListIterator, removeIf and descendingIterator in action
    public static void main(String[] args) {  // program starts here
        LinkedList<Integer> list = new LinkedList<>(java.util.List.of(5, 8, 3, 8, 1)); // a real JDK list
        ListIterator<Integer> it = list.listIterator(); // a cursor standing before the first node
        while (it.hasNext()) {  // until the cursor reaches the end
            int x = it.next();                   // step over one node and return its item
            if (x == 8) it.remove();             // O(1): unlink the node we just stepped over
            else if (x == 3) it.add(4);          // O(1): link a new node right after 3
        }
        System.out.println(list);                // [5, 3, 4, 1]
        list.removeIf(v -> v > 4);               // also iterator-based: O(n) for the whole list
        System.out.println(list);                // [3, 4, 1]
        Iterator<Integer> back = list.descendingIterator(); // walk tail → head using prev links
        StringBuilder sb = new StringBuilder();  // the text being built
        while (back.hasNext()) sb.append(back.next()).append(' ');  // each item from the tail
        System.out.println(sb.toString().trim()); // 1 4 3
    }
}
```
**What a `ListIterator` really holds (simplified from the JDK's `LinkedList.ListItr`):**
```java
private class ListItr implements ListIterator<E> {  // the JDK's iterator for LinkedList (simplified)
    private Node<E> lastReturned;                // the node next() just stepped over (remove() unlinks it)
    private Node<E> next;                        // the node the next call to next() will return
    private int nextIndex;                       // its position, so nextIndex()/previousIndex() are O(1)
    private int expectedModCount = modCount;     // snapshot used to detect outside changes

    public E next() {  // step forward and return the item
        checkForComodification();                // modCount != expectedModCount → ConcurrentModificationException
        lastReturned = next;                     // step over one node
        next = next.next;                        // the cursor moves forward
        nextIndex++;                             // keep the position in step
        return lastReturned.item;                // hand back the item we stepped over
    }

    public void remove() {  // unlink the node next() just returned
        checkForComodification();                // someone else changed the list? fail fast
        unlink(lastReturned);                    // O(1): the same 2-link trick as section 7
        nextIndex--;                             // one fewer node before the cursor
        lastReturned = null;                     // so remove() twice in a row throws IllegalStateException
        expectedModCount++;                      // our OWN change is allowed: keep the snapshot in sync
    }
}
```
| Call | What happens inside | Time |
|---|---|---|
| `list.listIterator()` | creates a cursor before `first` | O(1) |
| `it.next()` / `it.previous()` | moves one node along `next` / `prev` | O(1) |
| `it.remove()` / `it.add(x)` / `it.set(x)` | unlinks / links / overwrites at the cursor | O(1) |
| `list.listIterator(i)` | first walks to node i from the nearer end | O(n) |
| `list.removeIf(pred)` | an iterator loop that calls `it.remove()` on matches | O(n) total |
| `list.descendingIterator()` | starts at `last`, follows `prev` | O(1) per step |

**The recursion stack in `reverseRecursive` (section 4):** each call waits for the call on the next node, so a list of n nodes puts n frames on the thread's stack at the deepest point. Each frame holds `head`, `newHead` and bookkeeping. Tested on the box's JDK 21 with the default stack: a 20,000-node list reversed fine, but 50,000 nodes threw `StackOverflowError` (and with the JIT switched off, `-Xint`, even 10,000 failed, because interpreted frames are bigger). The exact limit depends on the JVM, the stack size (`-Xss`) and the frame size, so never rely on it. Java does **not** turn tail calls into loops (Day 18), so on real data prefer the iterative version.

## 9. Array vs ArrayList vs LinkedList
> **In one line:** arrays and ArrayLists win at index access and cache speed; linked lists win only at O(1) splicing where you already hold the node.
>
> **Picture:** a row of numbered houses versus a scavenger hunt.

| Operation | `int[]` | `ArrayList` | `LinkedList` |
|---|---|---|---|
| get / set by index | O(1) | O(1) | O(n) |
| add at end | fixed size | O(1) amortized | O(1) |
| add / remove at front | O(n) | O(n) | O(1) |
| add / remove in the middle (position known via iterator) | O(n) | O(n) shifting | O(1) |
| search by value | O(n) | O(n) | O(n) |
| memory per element | 4 bytes for an int | ~4 bytes ref + object | ~24 bytes node + ref + object |
| cache friendliness | excellent | good (refs together) | poor |

## 10. Common mistakes
> **In one line:** the bugs people really make with linked lists, and the one-line fix for each.
>
> **Picture:** a list of the potholes on a road you drive every day: once you know where they are, you steer around them.

- Losing the rest of the list: changing `cur.next` before saving it (`Node next = cur.next;` first!).
- `NullPointerException` from `cur.next.val` at the tail. Check `cur.next != null`; in slow/fast loops check `fast != null && fast.next != null`.
- Forgetting that the **head** can change (insert at front, delete the head, reverse): return the new head or use a dummy node.
- Comparing nodes with `.equals` on values when you mean "the same node" (use `==` for node identity, e.g. cycle detection).
- Using `get(i)` in a loop on `java.util.LinkedList` (O(n²)).
- `list.remove(x)` inside a for-each loop (ConcurrentModificationException, or a silent skip).
- Recursion on very long lists (StackOverflowError): prefer loops.
- `LinkedList<Integer>.remove(1)` removes **index** 1, not the value 1. Use `remove(Integer.valueOf(1))` for the value.
- Looping `while (p != null)` over a **circular** list: it never ends. Stop when you are back at the start node.
- In a doubly linked list, updating `next` but forgetting `prev` (or the other way round): forward printing looks right, backward printing is broken. Test both directions.
- Merging with `a.val < b.val` instead of `<=`: still sorted, but equal values from the second list jump ahead (not stable), which matters when nodes carry more than a number.
- Moving `fast` n steps ahead from the **head** instead of a dummy in remove-n-th-from-end: removing the head (n = length) then dereferences `null`.

### Every-corner checklist (run through it before you say "done")
- **The five list shapes to test:** empty (`head == null`), one node, two nodes, odd length, even length. Most bugs hide in "one node" and "two nodes".
- **Which middle?** For an even length, `while (fast != null && fast.next != null)` stops `slow` at the **second** middle (3 in 1-2-3-4). Starting `fast = head.next` gives the first middle. Say which one you need.
- **Cycles that start at the head**, and a self-loop (`a.next = a`), must still be detected. A cycle makes every `while (p != null)` loop endless, including `toString`.
- **Identity, not value:** use `==` on nodes (for cycles and intersections). Duplicate values are common, so never use "same value" to mean "same node". A `HashSet<Node>` uses identity unless `Node` overrides `equals`.
- **Removing the n-th from the end** when n equals the length removes the head. A dummy node handles it. Check that 1 ≤ n ≤ length if the input isn't guaranteed.
- **Intersection of two lists with different lengths:** walking A then B and B then A makes both pointers travel the same distance. With no intersection, both reach `null` together.
- **Duplicates in sorted lists:** "remove the extra copies" (keep one) and "remove every value that repeats" (keep none) are different problems, and the second needs a dummy.
- **Recursion depth:** recursive reverse or merge on a list of 10⁵ nodes overflows the stack. Use loops.
- **Memory leaks:** clearing a doubly linked list by moving `head` forward leaves the removed nodes still pointing at each other. The GC still frees them (it doesn't count references), but clearing `prev`/`next` helps when nodes are cached elsewhere.

### More corners (checked in the runnable sections below)
- **`remove(int)` against `remove(Object)`:** on a `LinkedList<Integer>`, `remove(1)` removes index 1, and `remove(Integer.valueOf(1))` removes the first value 1 only (12c shows both).
- **Empty-list methods come in pairs:** `removeFirst`/`getFirst`/`pop`/`element` throw `NoSuchElementException`; `pollFirst`/`peekFirst`/`poll`/`peek` return `null`. Since `LinkedList` allows `null` items, a `null` from `poll` can also mean "the item was null".
- **`ListIterator.remove()` and `set()`** work on the item last returned by `next()`/`previous()`: calling them first, or calling `remove` twice in a row, throws `IllegalStateException`.
- **The for-each removal bug is not always loud:** removing the second-to-last item ends the loop quietly (12b, trace 6), so a test may pass while the last item is never checked.
- **Merge, the picked node's `next`:** until the next pick, the node just appended still points into its old list. That is harmless because the final step sets `tail.next`, but printing the "result so far" with a plain loop shows extra values (12b, trace 4).
- **Floyd's second phase:** both walkers move 1 step at a time; moving one of them 2 steps never finds the start.
- **`HashSet<Node>`** uses identity only when `Node` does **not** override `equals`/`hashCode`. A record `Node(int val, Node next)` has value-based `equals`, which would treat equal-looking nodes as the same, and with a cycle its `hashCode` would never finish.

## 11. Interview questions with answers
> **In one line:** short questions an interviewer asks about linked lists, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **Array vs linked list?** Arrays: O(1) indexing, compact, cache-friendly, but O(n) middle insertions. Linked lists: O(1) insertion/deletion at a known node and at the ends, but O(n) indexing, more memory, poor cache behaviour.
2. **How do you reverse a linked list?** Iteratively with `prev`, `cur`, `next`: save next, point cur back to prev, advance. O(n) time, O(1) space.
3. **How do you detect a cycle?** Floyd's algorithm: slow moves 1, fast moves 2; they meet if and only if there's a cycle. To find the start, move one pointer back to the head and step both by 1 until they meet.
4. **How do you find the middle in one pass?** Slow/fast pointers: when fast reaches the end, slow is in the middle.
5. **What is a dummy node and why use it?** A fake node before the head so inserting or deleting at the head needs no special case; return `dummy.next`.
6. **How is `java.util.LinkedList` implemented?** A doubly linked list with `first`, `last` and `size`; `get(i)` walks from the nearer end, O(n). It implements `List` and `Deque` and allows nulls.
7. **ArrayList vs LinkedList: which do you use by default and why?** `ArrayList`: O(1) access, less memory, cache-friendly; LinkedList's O(1) insertion only pays off when you already hold the position (an iterator).
8. **Remove the n-th node from the end in one pass?** Two pointers n apart: advance fast n steps, then both until fast hits the end; delete slow.next (with a dummy node in case it's the head).
9. **Check if a linked list is a palindrome in O(1) space?** Find the middle, reverse the second half, compare node by node, restore the half if needed.
10. **Why might `list.get(i)` inside a loop be slow?** On a LinkedList, each `get` walks from an end: the loop becomes O(n²). Iterate with for-each.
11. **Merge two sorted lists: time and extra space?** O(n + m) time, O(1) extra space with a dummy node, because nodes are re-linked rather than copied. The recursive version is shorter but uses O(n + m) stack.
12. **Delete a node when you are given only that node (not the head) in a singly linked list?** Copy the next node's value into it and skip the next node: `node.val = node.next.val; node.next = node.next.next;`. It can't work for the tail, and it really removes the *next* node object, which breaks code that holds references to it.
13. **Why do doubly linked lists use sentinel nodes?** With dummy head and tail nodes, every real node always has a non-null `prev` and `next`, so insert and remove need no `if` for the ends. This removes the most common source of bugs.
14. **How would you detect a cycle if you can use extra memory?** Put each visited **node** (identity, not value) in a `HashSet`; the first node seen twice is the cycle start. O(n) time, O(n) space. Floyd's algorithm does it in O(1) space.

15. **What is the difference between `remove(int)` and `remove(Object)` on a `LinkedList<Integer>`?** `remove(1)` picks the `int` overload and removes the item at index 1. To remove the value 1, pass an object: `remove(Integer.valueOf(1))`. Both walk the list, O(n).
16. **`poll()` or `remove()` on a list used as a queue?** `poll()` returns `null` when the list is empty; `remove()` throws `NoSuchElementException`. Use `poll` when empty is normal, `remove` when empty means a bug.
17. **Why does Floyd's algorithm find the loop start when one pointer restarts at the head?** If the tail before the loop has length a and they met k steps into the loop of length c, then a ≡ c − k (mod c). Walking a steps from the head and a steps from the meeting point lands both on the loop start (12b, trace 3 shows a = 2).
18. **How do you reverse a sublist from position m to n?** Walk to the node before position m (use a dummy in case m = 1), then do n − m "move the next node to the front of the sublist" steps. O(n) time, O(1) space.
19. **How does `java.util.LinkedList.get(i)` decide where to start?** If i < size / 2 it walks from `first`, else from `last` (12c's `node(i)`), so the worst case is about n/2 steps.

## 12. Scenario-based questions
> **In one line:** real work situations where linked lists decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **A report loops over a 200,000-row `List<Row>` with `for (int i = 0; i < rows.size(); i++) rows.get(i)` and takes minutes. The same code is instant elsewhere. What do you check?**
   The runtime type of the list. If an upstream method returns a `LinkedList`, every `get(i)` walks up to n/2 nodes: O(n²) ≈ 10¹⁰ steps. Switch to a for-each loop (O(n)), or copy into an `ArrayList` once. Methods that accept a `List` and index into it can check `list instanceof RandomAccess`.
2. **A job-chain feature (each job points to its next job) hangs forever after a user edits the chain. Why, and how do you defend against it?**
   The edit created a cycle (job C → job A), so "follow next until null" never ends. Detect it with Floyd's slow/fast pointers or a visited set before running, and validate on save that the new link doesn't point back into the chain.
3. **A teammate removes expired sessions with `for (Session s : sessions) if (s.expired()) sessions.remove(s);` on a LinkedList. Sometimes it throws, sometimes it doesn't and leaves expired sessions behind. Explain.**
   Removing through the list (not the iterator) changes `modCount`, so the next `iterator.next()` throws `ConcurrentModificationException`. If the removed session was second to last, `hasNext()` returns false first and the loop silently ends, skipping the last element. Use `sessions.removeIf(Session::expired)` or an explicit `Iterator` with `it.remove()`.
4. **Memory profiling shows a `LinkedList<Long>` of 20 million IDs using about 1.2 GB. What would you change?**
   Each element costs a 24-byte node plus a 16-byte `Long` plus references: around 40 to 50 bytes. A `long[]` (8 bytes per ID, 160 MB), or an `ArrayList` for flexibility, cuts this a lot; if the IDs only need to be queued, use an `ArrayDeque` or process them in a stream.
5. **You're implementing an LRU cache for 1 million entries and need O(1) get, put, and eviction. Why does a linked list appear in the design?**
   A HashMap finds a key's node in O(1); a **doubly** linked list lets you move that node to the "most recent" end and remove the least recent from the other end in O(1), because each node knows its neighbours. `LinkedHashMap` with access order combines both (Day 16).
6. **A recursive `printReverse(node)` works in tests but crashes with StackOverflowError on a production list of 300,000 nodes. Fix?**
   Recursion depth equals the list length. Reverse iteratively, print, and reverse back; or push the values onto an `ArrayDeque` and pop them; or collect into an array and walk it backwards.

7. **A round-robin dispatcher keeps servers in a circular linked list. After a server is removed during a deploy, a health-check thread that prints all servers spins at 100% CPU. What happened?**
   The health check probably loops `while (p != null)`, which is never true on a ring, or the removal left a pointer to the removed node so the walk never gets back to its start. Print with `do { ... } while (p != start)`, take the start from the live ring, and remove under a lock (or use a `CopyOnWriteArrayList` with an index that wraps with `%`).
8. **Two services each send a sorted stream of log events (by timestamp). You must produce one sorted stream without loading both into memory. Which linked-list idea applies?**
   The merge of two sorted lists: keep one "current" event from each stream, emit the smaller one, and advance that stream. O(1) extra memory and O(n + m) time. With k streams, keep the current events in a min-heap (Day 24).

9. **An undo feature keeps every edit in a `LinkedList` and calls `history.get(history.size() - 1)` to read the latest edit. It is fast, but `history.get(position)` for a "jump to version" button is slow on long histories. Why the difference, and what would you use?**
   `get(size - 1)` walks from the `last` end, one step. A middle position walks about n/2 nodes. For indexed jumps use an `ArrayList` (O(1) `get`); for plain undo/redo, two `ArrayDeque`s used as stacks.
10. **A music player's "repeat all" playlist is a circular doubly linked list. Users report that deleting the currently playing song sometimes freezes the app. What do you check?**
   That delete updates all four links (prev.next, next.prev) and moves "current" to a live node **before** unlinking. If the ring has one song, deleting it must set current to `null` and stop, otherwise `current.next` points at the removed node itself. Test with 1, 2 and 3 songs and walk the ring both ways.
11. **A queue of print jobs is a `LinkedList<Job>`. Two threads add and take jobs, and occasionally a job disappears or `NullPointerException` appears inside `LinkedList`. Why?**
   `LinkedList` is not thread-safe: two threads changing `first`/`last` at the same time can lose a link. Use a thread-safe queue such as `ConcurrentLinkedQueue` or a `LinkedBlockingQueue` (the second one also lets the consumer wait for work).
12. **A code review shows `int len = 0; for (Node p = head; p != null; p = p.next) len++;` used to find the middle, followed by a second walk of len / 2 steps. Is it wrong?**
   It is correct and still O(n), but it walks the list 1.5 times. Slow/fast pointers do it in one pass and work on streams where you cannot walk twice. Both pick the second middle for even lengths (12b, trace 2), so the results agree.

## 12b. Step-by-step traces you can run (verified on JDK 21)
> **In one line:** six small traces that show every pointer move of reverse, middle, Floyd, merge, remove-from-end and a for-each removal.
>
> **Picture:** watching a line of children change who they hold hands with, one child at a time.

The program shows the pointer moves of the classic list techniques with real values: reversing, slow and fast pointers, Floyd's cycle check, merging, removing from the end, and what happens when a list is changed during a for-each loop.

| Trace | What it shows | What to look for |
|---|---|---|
| 1 | Reverse `1 -> 2 -> 3 -> 4` | the reversed part grows by one node per step |
| 2 | Middle of 5 and 6 nodes | odd: the exact middle; even: the second middle |
| 3 | Floyd on a list with a loop back to 3 | they meet inside the loop; two walkers then meet at 3 |
| 4 | Merge two sorted lists | one pick per step; the leftovers are attached at once |
| 5 | Remove the 2nd node from the end | the gap of 2 between `fast` and `slow` |
| 6 | `list.remove` inside for-each | an exception for one target, a silent finish for the second to last |

```java
import java.util.*;                                            // LinkedList, List, ConcurrentModificationException

public class Day21Trace {                                      // prints linked-list pointer moves step by step
    static class Node { int val; Node next; Node(int v) { val = v; } } // one box
    static Node build(int... v) { Node d = new Node(0), t = d; for (int x : v) { t.next = new Node(x); t = t.next; } return d.next; } // array to list
    static String show(Node h) { StringBuilder sb = new StringBuilder(); for (Node c = h; c != null; c = c.next) sb.append(sb.length() > 0 ? " -> " : "").append(c.val); return sb.length() == 0 ? "null" : sb.toString(); } // list to text
    static String upTo(Node h, Node t) { StringBuilder sb = new StringBuilder(); for (Node c = h; ; c = c.next) { sb.append(sb.length() > 0 ? " -> " : "").append(c.val); if (c == t) break; } return sb.toString(); } // values from h to t only
    static String name(Node n) { return n == null ? "null" : String.valueOf(n.val); } // a node's value or null
    public static void main(String[] args) {                   // runs the six traces
        System.out.println("Trace 1: reverse 1 -> 2 -> 3 -> 4"); // header
        Node prev = null, cur = build(1, 2, 3, 4);             // reversed part empty, cur at the head
        while (cur != null) { Node next = cur.next; cur.next = prev; prev = cur; cur = next; System.out.println("  reversed part: " + show(prev) + "   rest: " + show(cur)); } // one arrow per step
        System.out.println("Trace 2: middle with slow and fast"); // header
        for (int n : new int[]{5, 6}) {                        // odd and even length
            int[] v = new int[n]; for (int i = 0; i < n; i++) v[i] = i + 1; Node s = build(v), f = s; StringBuilder steps = new StringBuilder(); // 1..n
            while (f != null && f.next != null) { s = s.next; f = f.next.next; steps.append(" (slow ").append(name(s)).append(", fast ").append(name(f)).append(")"); } // one move each
            System.out.println("  n=" + n + ":" + steps + " -> middle " + s.val); // the answer
        }
        System.out.println("Trace 3: Floyd on 1 -> 2 -> 3 -> 4 -> 5 -> back to 3"); // header
        Node h = build(1, 2, 3, 4, 5), three = h.next.next, five = three.next.next; five.next = three; // make the loop
        Node s = h, f = h; int step = 0;                       // both at the head
        while (true) { s = s.next; f = f.next.next; step++; System.out.println("  step " + step + ": slow " + s.val + ", fast " + f.val + (s == f ? "  meet" : "")); if (s == f) break; } // until they meet
        Node p = h; while (p != s) { p = p.next; s = s.next; System.out.println("  from head: " + p.val + ", from meeting point: " + s.val); } // both 1 step
        System.out.println("  loop starts at " + p.val);       // 3
        System.out.println("Trace 4: merge 1 4 7 with 2 3 8 9"); // header
        Node a = build(1, 4, 7), b = build(2, 3, 8, 9), dummy = new Node(0), tail = dummy; // two lists and the result
        while (a != null && b != null) { if (a.val <= b.val) { tail.next = a; a = a.next; } else { tail.next = b; b = b.next; } tail = tail.next; System.out.println("  take " + tail.val + "   result so far " + upTo(dummy.next, tail)); } // one pick
        tail.next = a != null ? a : b; System.out.println("  attach the rest: " + show(dummy.next)); // leftovers in one step
        System.out.println("Trace 5: remove the 2nd node from the end of 10 20 30 40 50"); // header
        Node d2 = new Node(0); d2.next = build(10, 20, 30, 40, 50); Node fast = d2, slow = d2; // both at the dummy
        for (int i = 0; i < 2; i++) fast = fast.next; System.out.println("  fast moves 2 ahead to " + fast.val); // the gap
        while (fast.next != null) { fast = fast.next; slow = slow.next; System.out.println("  slow " + name(slow) + ", fast " + fast.val); } // move together
        System.out.println("  skip " + slow.next.val); slow.next = slow.next.next; System.out.println("  result " + show(d2.next)); // unlink
        System.out.println("Trace 6: list.remove inside a for-each loop"); // header
        for (int target : new int[]{2, 4}) {                   // remove from the middle, then the second to last
            List<Integer> l = new LinkedList<>(List.of(1, 2, 3, 4, 5)); // a fresh list
            try { for (Integer x : l) if (x == target) l.remove(x); System.out.println("  remove " + target + ": no error, list " + l); } // may end quietly
            catch (ConcurrentModificationException e) { System.out.println("  remove " + target + ": ConcurrentModificationException"); } // the usual result
        }
        List<Integer> ok = new LinkedList<>(List.of(1, 2, 3, 4, 5)); ok.removeIf(x -> x % 2 == 0); System.out.println("  removeIf(even): " + ok); // the safe way
    }
}
```
```text
Trace 1: reverse 1 -> 2 -> 3 -> 4
  reversed part: 1   rest: 2 -> 3 -> 4
  reversed part: 2 -> 1   rest: 3 -> 4
  reversed part: 3 -> 2 -> 1   rest: 4
  reversed part: 4 -> 3 -> 2 -> 1   rest: null
Trace 2: middle with slow and fast
  n=5: (slow 2, fast 3) (slow 3, fast 5) -> middle 3
  n=6: (slow 2, fast 3) (slow 3, fast 5) (slow 4, fast null) -> middle 4
Trace 3: Floyd on 1 -> 2 -> 3 -> 4 -> 5 -> back to 3
  step 1: slow 2, fast 3
  step 2: slow 3, fast 5
  step 3: slow 4, fast 4  meet
  from head: 2, from meeting point: 5
  from head: 3, from meeting point: 3
  loop starts at 3
Trace 4: merge 1 4 7 with 2 3 8 9
  take 1   result so far 1
  take 2   result so far 1 -> 2
  take 3   result so far 1 -> 2 -> 3
  take 4   result so far 1 -> 2 -> 3 -> 4
  take 7   result so far 1 -> 2 -> 3 -> 4 -> 7
  attach the rest: 1 -> 2 -> 3 -> 4 -> 7 -> 8 -> 9
Trace 5: remove the 2nd node from the end of 10 20 30 40 50
  fast moves 2 ahead to 20
  slow 10, fast 30
  slow 20, fast 40
  slow 30, fast 50
  skip 40
  result 10 -> 20 -> 30 -> 50
Trace 6: list.remove inside a for-each loop
  remove 2: ConcurrentModificationException
  remove 4: no error, list [1, 2, 3, 5]
  removeIf(even): [1, 3, 5]
```
**What to notice:**
- Trace 1: after the last step the rest is `null` and the reversed part is the whole list: `prev` is the new head.
- Trace 2: for 6 nodes the loop stops with `fast` on `null`, leaving `slow` on 4, the second of the two middles (3 and 4).
- Trace 3: the two walkers in the second phase both need exactly 2 steps, the distance from the head to the loop start.
- Trace 4: "result so far" stops at `tail`; the picked node still points into its old list until a later pick (or the final attach) overwrites `tail.next`.
- Trace 4: after 7 is taken, list `a` is empty, so `8 -> 9` is attached in one step without looking at it.
- Trace 5: when `fast` stands on 50, `slow` stands on 30, exactly one node before the target 40.
- Trace 6: removing 4 (the second to last) ends the loop quietly and the list looks right, which hides the bug in tests. `removeIf` is always safe.

## 12c. Every built-in method in this note: simple equivalent, time and space
> **In one line:** each LinkedList method used here, written in a few plain lines and checked against the real JDK class.
>
> **Picture:** opening a wind-up toy to see the few gears inside that make it move.

Every `java.util.LinkedList` method this note uses is written below in a few simple lines inside `Mini`, the way the JDK does it (a `first`, a `last`, a `size`, and nodes with `prev` and `next`), and then run side by side with the real class.

| Method | What it does | Time | Extra space |
|---|---|---|---|
| `addFirst(x)` / `addLast(x)` / `add(x)` / `push(x)` | link a new node at an end | O(1) | one 24-byte node |
| `removeFirst()` / `removeLast()` / `pop()` | unlink an end, throw on empty | O(1) | O(1) |
| `pollFirst()` / `pollLast()` / `poll()` | unlink an end, `null` on empty | O(1) | O(1) |
| `getFirst()` / `peekFirst()` / `peek()` | read an end (throw / `null` on empty) | O(1) | O(1) |
| `get(i)` / `set(i, x)` / `add(i, x)` | walk from the nearer end to index i | O(min(i, n − i)) | O(1) |
| `remove(int i)` | walk to i, then unlink | O(n) walk + O(1) | O(1) |
| `remove(Object x)` | first node whose item `equals` x | O(n) | O(1) |
| `indexOf(x)` / `lastIndexOf(x)` / `contains(x)` | scan from the front (or back) | O(n) | O(1) |
| `ListIterator` `next` / `remove` / `add` / `set` | move the cursor, change at the cursor | O(1) each | O(1) |
| `descendingIterator()` | walk the `prev` links from `last` | O(1) per step | O(1) |
| `removeIf(test)` | one pass with an iterator, unlinking matches | O(n) total | O(1) |
| `HashSet<Node>.add/contains` | hash and compare; `Object` identity when `equals` is not overridden | O(1) average | O(n) for the set |

```java
import java.util.*;                                            // LinkedList, ListIterator, HashSet, Iterator

public class Day21Builtins {                                   // simple versions of the LinkedList methods, checked against the JDK
    static class N { Integer item; N prev, next; N(N p, Integer x, N n) { prev = p; item = x; next = n; } } // JDK-style node
    static class Mini {                                        // a tiny copy of java.util.LinkedList
        N first, last; int size;                               // the three fields the JDK keeps
        void addLast(Integer x) { N l = last, n = new N(l, x, null); last = n; if (l == null) first = n; else l.next = n; size++; } // O(1)
        void addFirst(Integer x) { N f = first, n = new N(null, x, f); first = n; if (f == null) last = n; else f.prev = n; size++; } // O(1)
        Integer removeFirst() { N f = first; if (f == null) throw new NoSuchElementException(); first = f.next; if (first == null) last = null; else first.prev = null; size--; return f.item; } // O(1)
        Integer pollLast() { N l = last; if (l == null) return null; last = l.prev; if (last == null) first = null; else last.next = null; size--; return l.item; } // O(1), null when empty
        N node(int i) { if (i < size / 2) { N x = first; for (int k = 0; k < i; k++) x = x.next; return x; } N x = last; for (int k = size - 1; k > i; k--) x = x.prev; return x; } // walk from the nearer end
        Integer get(int i) { if (i < 0 || i >= size) throw new IndexOutOfBoundsException(); return node(i).item; } // O(min(i, n-i))
        int indexOf(Integer x) { int i = 0; for (N c = first; c != null; c = c.next, i++) if (Objects.equals(c.item, x)) return i; return -1; } // O(n), uses equals
        Integer unlink(N x) { N p = x.prev, n = x.next; if (p == null) first = n; else p.next = n; if (n == null) last = p; else n.prev = p; size--; return x.item; } // O(1) once the node is known
        Integer removeAt(int i) { return unlink(node(i)); }    // remove(int): O(n) walk + O(1) unlink
        boolean removeValue(Integer x) { for (N c = first; c != null; c = c.next) if (Objects.equals(c.item, x)) { unlink(c); return true; } return false; } // remove(Object): first match only
        public String toString() { StringJoiner j = new StringJoiner(", ", "[", "]"); for (N c = first; c != null; c = c.next) j.add(String.valueOf(c.item)); return j.toString(); } // same format as the JDK
    }
    public static void main(String[] args) {                   // compares each simple version with the JDK
        Mini m = new Mini(); LinkedList<Integer> j = new LinkedList<>(); // the two lists
        for (int x : new int[]{30, 10, 20, 10, 40}) { m.addLast(x); j.addLast(x); } // same adds
        m.addFirst(5); j.addFirst(5);                          // front insert
        System.out.println("addFirst/addLast: mini " + m + "  jdk " + j); // same order
        System.out.println("get(4): mini " + m.get(4) + "  jdk " + j.get(4) + "  (walks from the back because 4 >= size/2)"); // nearer end
        System.out.println("indexOf(10): mini " + m.indexOf(10) + "  jdk " + j.indexOf(10) + "   lastIndexOf(10) jdk " + j.lastIndexOf(10)); // first and last match
        System.out.println("remove(1) by index: mini " + m.removeAt(1) + "  jdk " + j.remove(1) + "   lists " + m + " " + j); // index 1 is 30
        System.out.println("remove(Integer 10) by value: mini " + m.removeValue(10) + "  jdk " + j.remove(Integer.valueOf(10)) + "   lists " + m + " " + j); // first 10 only
        System.out.println("removeFirst: mini " + m.removeFirst() + "  jdk " + j.removeFirst() + "   pollLast: mini " + m.pollLast() + "  jdk " + j.pollLast()); // both ends
        Mini e = new Mini(); LinkedList<Integer> je = new LinkedList<>(); // empty lists
        System.out.println("empty pollLast: mini " + e.pollLast() + "  jdk " + je.pollLast() + "   peekFirst jdk " + je.peekFirst()); // null, no exception
        try { je.removeFirst(); } catch (NoSuchElementException ex) { System.out.println("empty removeFirst: NoSuchElementException"); } // throws
        try { je.getFirst(); } catch (NoSuchElementException ex) { System.out.println("empty getFirst: NoSuchElementException"); } // throws too
        LinkedList<Integer> li = new LinkedList<>(List.of(1, 2, 3, 4)); ListIterator<Integer> it = li.listIterator(); // cursor before 1
        while (it.hasNext()) { int x = it.next(); if (x == 2) it.set(20); if (x == 3) it.remove(); if (x == 4) it.add(5); } // O(1) each
        System.out.println("ListIterator set/remove/add: " + li); // [1, 20, 4, 5]
        try { ListIterator<Integer> bad = li.listIterator(); bad.remove(); } catch (IllegalStateException ex) { System.out.println("remove() before next(): IllegalStateException"); } // must call next first
        Iterator<Integer> d = li.descendingIterator(); StringBuilder back = new StringBuilder(); while (d.hasNext()) back.append(d.next()).append(' '); // walks prev links
        System.out.println("descendingIterator: " + back.toString().trim()); // 5 4 20 1
        LinkedList<Integer> r = new LinkedList<>(List.of(1, 2, 3, 4, 5, 6)); Iterator<Integer> ri = r.iterator(); while (ri.hasNext()) if (ri.next() % 3 == 0) ri.remove(); // simple removeIf
        LinkedList<Integer> r2 = new LinkedList<>(List.of(1, 2, 3, 4, 5, 6)); r2.removeIf(x -> x % 3 == 0); // the JDK call
        System.out.println("removeIf(x%3==0): simple " + r + "  jdk " + r2); // the same
        class P { int v; P(int v) { this.v = v; } }            // a node class with no equals
        P a = new P(7), b = new P(7); Set<P> seen = new HashSet<>(List.of(a)); // same value, different objects
        System.out.println("HashSet of nodes without equals: contains(same object) " + seen.contains(a) + ", contains(equal value) " + seen.contains(b)); // identity
        int n = 20_000; LinkedList<Integer> big = new LinkedList<>(); ArrayList<Integer> arr = new ArrayList<>(); for (int i = 0; i < n; i++) { big.add(i); arr.add(i); } // same data
        long t0 = System.nanoTime(); long s1 = 0; for (int i = 0; i < n; i++) s1 += big.get(i); long t1 = System.nanoTime(); long s2 = 0; for (int x : big) s2 += x; long t2 = System.nanoTime(); // two loops
        System.out.println("get(i) loop slower than for-each on LinkedList: " + ((t1 - t0) > (t2 - t1)) + ", same sum: " + (s1 == s2)); // O(n^2) vs O(n)
    }
}
```
```text
addFirst/addLast: mini [5, 30, 10, 20, 10, 40]  jdk [5, 30, 10, 20, 10, 40]
get(4): mini 10  jdk 10  (walks from the back because 4 >= size/2)
indexOf(10): mini 2  jdk 2   lastIndexOf(10) jdk 4
remove(1) by index: mini 30  jdk 30   lists [5, 10, 20, 10, 40] [5, 10, 20, 10, 40]
remove(Integer 10) by value: mini true  jdk true   lists [5, 20, 10, 40] [5, 20, 10, 40]
removeFirst: mini 5  jdk 5   pollLast: mini 40  jdk 40
empty pollLast: mini null  jdk null   peekFirst jdk null
empty removeFirst: NoSuchElementException
empty getFirst: NoSuchElementException
ListIterator set/remove/add: [1, 20, 4, 5]
remove() before next(): IllegalStateException
descendingIterator: 5 4 20 1
removeIf(x%3==0): simple [1, 2, 4, 5]  jdk [1, 2, 4, 5]
HashSet of nodes without equals: contains(same object) true, contains(equal value) false
get(i) loop slower than for-each on LinkedList: true, same sum: true
```
**What to notice:**
- `remove(1)` removed the value 30 at **index** 1, while `remove(Integer.valueOf(10))` removed only the first **value** 10 it met: the later 10 stayed in the list.
- The empty-list rows: `poll...`/`peek...` give `null`, while `remove...`/`get...` throw `NoSuchElementException`. Pick by whether "empty" is normal or a bug.
- `ListIterator.remove()` before `next()` throws `IllegalStateException`: it removes "the item just returned", and there is none yet.
- `HashSet` found the same node object but not a different node with the same value: this is why a visited set works for cycle detection even with duplicate values.
- The time comparison only prints `true`/`false` so the output is the same every run; on the box, the `get(i)` loop over 20,000 items takes far longer than the for-each loop (O(n²) against O(n)).

**Try it:** add `set(i, x)` to `Mini` (walk with `node(i)`, swap the item, return the old one) and check it against `j.set(...)`.

## 13. Practice tasks (LeetCode numbers for reference)
> **In one line:** problems to solve on your own so that linked lists becomes automatic.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

1. Reverse Linked List (206), Reverse Linked List II (92).
2. Middle of the Linked List (876).
3. Merge Two Sorted Lists (21).
4. Remove Linked List Elements (203), Remove Nth Node From End of List (19).
5. Linked List Cycle (141), Linked List Cycle II (142).
6. Palindrome Linked List (234).
7. Intersection of Two Linked Lists (160), Add Two Numbers (2).
8. Reverse Nodes in k-Group (25), LRU Cache (146), Design Linked List (707).

**Practice:** solve [day-21-practice-problems.md](day-21-practice-problems.md), a set of 12 contest-style problems with tested solutions.

## 14. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- Node = value + `next` (+ `prev` for doubly); the list = a reference to the head.
- Indexing O(n); insert/delete at a held node O(1); ends O(1) with head/tail references.
- Always save `next` before changing links; return the new head or use a dummy node.
- Reverse: `prev`, `cur`, `next`, O(1) space.
- Slow/fast: middle, cycle (Floyd), cycle start (restart one pointer at the head).
- `java.util.LinkedList`: doubly linked, `first`/`last`, `get(i)` walks from the nearer end, 24 bytes per node, allows nulls.
- Merge sorted lists: dummy + `tail`, `<=` for stability, attach the leftover in one step. Remove n-th from end: fast n ahead of slow, both from a dummy.
- Doubly linked: sentinels, 4 links to insert, 2 to remove, test both directions. Circular: stop when back at the start.
- `ListIterator.remove/add/set` are O(1); `removeIf` is O(n) total; never `list.remove(x)` inside for-each.
- Default to `ArrayList` (lists) or `ArrayDeque` (stacks/queues).

**Next:** Day 22, binary trees (traversals, BFS, height, diameter). Day 23 covers binary search trees.
