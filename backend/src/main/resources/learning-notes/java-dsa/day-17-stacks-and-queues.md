# Day 17: Stacks and Queues (Stack, Queue, Deque, ArrayDeque)

## 1. Simple explanation
> **In one line:** a stack is last-in-first-out (LIFO), and a queue is first-in-first-out (FIFO).
>
> **Picture:** a stack of plates (you take the top one) versus a ticket queue (the first person in line is served first).

A **stack** and a **queue** are both "waiting lines" for data. They differ only in **who gets out first**.

- **Stack = LIFO (Last In, First Out).** A pile of plates: you put a plate on **top** and you take from the **top**. The last plate you put down is the first one you pick up. Uses: undo, the browser's Back button, matching brackets, the JVM's call stack (Day 7).
- **Queue = FIFO (First In, First Out).** A line at a ticket counter: people join at the **back** and leave from the **front**. Uses: print jobs, task schedulers, message queues, breadth-first search (BFS) in graphs.
- **Deque ("deck") = double-ended queue.** A line where you can join or leave at **both** ends. It can act as a stack *or* a queue, and in Java `ArrayDeque` is the class you should use for both.

## 2. Key definitions
> **In one line:** the words used in this note, each explained in plain English with a tiny example.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning |
|------|---------------|
| **Push** | Put an item on top of a stack |
| **Pop** | Take the top item off a stack (and return it) |
| **Peek / top** | Look at the top item without removing it |
| **Enqueue / offer** | Add an item at the back of a queue |
| **Dequeue / poll** | Remove the item at the front of a queue |
| **LIFO / FIFO** | Last in first out / first in first out |
| **Underflow** | Popping or polling an **empty** stack/queue |
| **Overflow** | Pushing into a full fixed-size stack (Java's collections grow instead) |
| **Circular buffer** | An array used as a ring: when the end is reached, wrap around to index 0 |
| **Monotonic stack** | A stack kept in increasing (or decreasing) order, used for "next greater element" problems |
| **Amortized O(1)** | Usually O(1); an occasional O(n) step (like growing the array) averages out |
| **Deque** | A double-ended queue: add and remove at both ends (example: `ArrayDeque`) |

### More words used in this note
| Word | Plain meaning | Tiny example |
|---|---|---|
| **Top** | The end of a stack where items go on and come off | after push 1, 2, 3 the top is 3 |
| **Front / back (head / tail)** | Where a queue's items leave / where new items join | queue 1 2 3: front 1, back 3 |
| **Index** | A position number in an array, starting at 0 | in `[7, 9]`, 9 is at index 1 |
| **Wrap around** | Going past the last index jumps back to index 0 (like a clock going from 12 to 1) | capacity 8: index 7 + 1 → 0 |
| **Modulo `%`** | The remainder after dividing; used to wrap an index | `9 % 8 = 1` |
| **Interface** | A list of methods a class promises to have; you write code against it | `Deque<T> d = new ArrayDeque<>()` |
| **Legacy** | Old code kept only so old programs still work; do not use in new code | `java.util.Stack`, `Vector` |
| **Synchronized** | Takes a lock on every call so only one thread runs it at a time (slower) | every method of `Stack` |
| **Boxing** | Wrapping an `int` in an `Integer` object so it can live in a collection | `push(5)` stores `Integer.valueOf(5)` |
| **Exception** | Java's way of saying "this cannot be done" by stopping the normal flow | `pop()` on empty → `NoSuchElementException` |
| **Frame** | One method call's box of local variables on the JVM call stack | `main` calls `f`: two frames |
| **BFS (breadth-first search)** | Visiting things level by level using a queue | friends, then friends of friends |
| **Round robin** | Each job gets a short turn, then goes to the back of the line | jobs 0 1 2 0 2 0 |
| **Producer / consumer** | One part of a program adds jobs, another takes them out | a web server adds requests, workers handle them |

## 3. The Java API: which class and which method?
> **In one line:** use `ArrayDeque` for both: `push`/`pop`/`peek` as a stack, and `offer`/`poll`/`peek` as a queue.
>
> **Picture:** one Swiss army knife with two blades, instead of two old rusty tools (`Stack` and `LinkedList`).

**Rule of thumb:** use `Deque<T> x = new ArrayDeque<>();` for **both** stacks and queues. Don't use `Stack` (legacy) and prefer `ArrayDeque` over `LinkedList`.

| Want | Stack style (on a Deque) | Queue style (on a Queue/Deque) |
|---|---|---|
| add | `push(x)` = `addFirst` | `offer(x)` = `offerLast` |
| remove | `pop()` = `removeFirst` (throws if empty) | `poll()` = `pollFirst` (returns `null` if empty) |
| look | `peek()` = `peekFirst` (null if empty) | `peek()` = `peekFirst` (null if empty) |
| empty? | `isEmpty()` | `isEmpty()` |

The `Queue` interface has **two versions** of each operation:
| | Throws an exception on failure | Returns a special value |
|---|---|---|
| insert | `add(e)` | `offer(e)` → `false` (bounded queues) |
| remove | `remove()` → `NoSuchElementException` | `poll()` → `null` |
| examine | `element()` → `NoSuchElementException` | `peek()` → `null` |

```java
import java.util.ArrayDeque;  // the resizable circular array (works as stack and queue)
import java.util.Deque;  // the double-ended queue interface
import java.util.Queue;  // the first-in-first-out interface

public class StackQueueBasics {  // a small demo of both styles
    public static void main(String[] args) {  // program starts here
        Deque<String> stack = new ArrayDeque<>(); // a stack
        stack.push("page1");                     // bottom
        stack.push("page2");  // middle
        stack.push("page3");                     // top
        System.out.println(stack.peek());        // page3: look at the top
        System.out.println(stack.pop());         // page3: remove the top (Back button)
        System.out.println(stack.pop());         // page2
        System.out.println(stack.size());        // 1

        Queue<String> queue = new ArrayDeque<>(); // a queue
        queue.offer("job1");                     // first to arrive
        queue.offer("job2");  // second to arrive
        queue.offer("job3");                     // last to arrive
        System.out.println(queue.poll());        // job1: first in, first out
        System.out.println(queue.peek());        // job2: next in line, not removed
        System.out.println(queue.size());        // 2
    }
}
```

## 4. Pattern 1: Matching brackets (the classic stack problem)
> **In one line:** push every opening bracket; each closing bracket must match the top of the stack; finish with an empty stack.
>
> **Picture:** Russian dolls: the last doll you opened is the first one you must close.

Every opening bracket waits for its partner; the **most recent** unmatched opener must close **first**. "Most recent first" = LIFO = stack.
```java
import java.util.ArrayDeque;  // the stack class
import java.util.Deque;  // the interface we program to

public class Brackets {  // checks bracket matching
    static boolean balanced(String s) {  // true when every bracket is closed in the right order
        Deque<Character> st = new ArrayDeque<>(); // openers waiting for a partner
        for (char c : s.toCharArray()) {         // each character
            if (c == '(' || c == '[' || c == '{') {  // an opening bracket
                st.push(c);                      // opener: wait on the stack
            } else if (c == ')' || c == ']' || c == '}') {  // a closing bracket
                if (st.isEmpty()) return false;  // closer with nobody waiting
                char open = st.pop();            // the most recent opener
                if ((c == ')' && open != '(') || (c == ']' && open != '[') || (c == '}' && open != '{')) {  // the closer does not fit the opener
                    return false;                // wrong partner, e.g. "(]"
                }
            }                                    // other characters are ignored
        }
        return st.isEmpty();                     // leftovers mean unclosed openers
    }

    public static void main(String[] args) {  // program starts here
        System.out.println(balanced("{[()()]}")); // true
        System.out.println(balanced("([)]"));     // false
        System.out.println(balanced("(("));       // false
    }
}
```
**Time:** O(n). **Space:** O(n) in the worst case (all openers).

**Dry run: `"{[]}"` and `"([)]"`**

| Input | char | Action | Stack after (top on the right) |
|---|---|---|---|
| `{[]}` | `{` | push | `{` |
| | `[` | push | `{ [` |
| | `]` | the top `[` matches, so pop | `{` |
| | `}` | the top `{` matches, so pop | empty → **valid** |
| `([)]` | `(` | push | `(` |
| | `[` | push | `( [` |
| | `)` | the top is `[`, **mismatch** | → **invalid** |

## 5. Pattern 2: Monotonic stack (next greater element)
> **In one line:** keep a stack of items still waiting for their answer; a bigger item answers and pops all the smaller ones.
>
> **Picture:** people in a queue looking ahead for someone taller: when a tall person arrives, everyone shorter in front of them finally sees someone taller.

For each value, find the first **bigger** value to its right. Brute force is O(n²). Keep a stack of indexes still **waiting** for their answer. Their values are decreasing from bottom to top: if a bigger value had come later, it would already have answered them.
```java
import java.util.ArrayDeque;  // the stack class
import java.util.Arrays;  // fill and toString for arrays
import java.util.Deque;  // the interface we program to

public class NextGreater {  // next greater element with a monotonic stack
    static int[] nextGreater(int[] a) {  // for each index, the first bigger value to its right (or -1)
        int[] ans = new int[a.length];           // the answers
        Arrays.fill(ans, -1);                    // -1 = no bigger value to the right
        Deque<Integer> waiting = new ArrayDeque<>(); // indexes without an answer yet
        for (int i = 0; i < a.length; i++) {     // left to right
            while (!waiting.isEmpty() && a[waiting.peek()] < a[i]) { // a[i] is bigger than the top waiter
                ans[waiting.pop()] = a[i];       // so a[i] is that waiter's answer
            }
            waiting.push(i);                     // a[i] now waits for its own answer
        }
        return ans;                              // whoever is still waiting keeps -1
    }

    public static void main(String[] args) {  // program starts here
        System.out.println(Arrays.toString(nextGreater(new int[]{4, 5, 2, 25, 7, 8})));  // run it on a small array and print the answers
        // prints: [5, 25, 25, -1, 8, -1]
    }
}
```
Each index is pushed once and popped at most once: **O(n)** total. The same idea solves "daily temperatures", "stock span", and "largest rectangle in a histogram".

**Dry run: the next greater element of `[2, 1, 2, 4, 3]`** (the stack holds indexes still waiting)

| i | a[i] | Pops (each popped index gets a[i] as its answer) | Stack after | ans |
|---|---|---|---|---|
| 0 | 2 | | [0] | [?, ?, ?, ?, ?] |
| 1 | 1 | (1 > 2? no) | [0, 1] | |
| 2 | 2 | pop 1 (a = 1) | [0, 2] | ans[1] = 2 |
| 3 | 4 | pop 2, pop 0 | [3] | ans[2] = 4, ans[0] = 4 |
| 4 | 3 | (3 > 4? no) | [3, 4] | |
| end | | whatever is left gets −1 | | **[4, 2, 4, −1, −1]** |

Note: equal values (2 and 2) don't pop each other, because the test is strictly greater.

## 6. Pattern 3: Min stack (extra info per level)
> **In one line:** next to each pushed value, store the minimum so far, so `getMin` is O(1).
>
> **Picture:** each plate in the stack has a sticky note that says "the smallest plate from here down".

"Push, pop, top, and getMin, all O(1)." Store, with each element, the minimum of everything at or below it.
```java
import java.util.ArrayDeque;  // the stack class
import java.util.Deque;  // the interface we program to

public class MinStack {  // a stack that also knows its minimum
    private final Deque<long[]> st = new ArrayDeque<>(); // each entry: {value, min so far}

    void push(long x) {  // push x and record the minimum at this level
        long min = st.isEmpty() ? x : Math.min(x, st.peek()[1]); // new minimum at this level
        st.push(new long[]{x, min});           // remember both
    }
    long pop()    { return st.pop()[0]; }      // remove the top, return its value
    long top()    { return st.peek()[0]; }     // the top value
    long getMin() { return st.peek()[1]; }     // min of the whole stack, O(1)

    public static void main(String[] args) {  // program starts here
        MinStack m = new MinStack();  // an empty min stack
        m.push(5); m.push(3); m.push(7);       // stack: 5 3 7
        System.out.println(m.getMin());        // 3
        m.pop();                               // removes 7
        m.pop();                               // removes 3
        System.out.println(m.getMin());        // 5: the old minimum comes back automatically
    }
}
```

## 7. Pattern 4: Queue from two stacks (amortized O(1))
> **In one line:** push into an in-stack; when the out-stack is empty, pour everything across, reversing the order once.
>
> **Picture:** pouring a stack of pancakes onto a second plate: the bottom one comes out on top.

`in` receives pushes. When you need the front and `out` is empty, pour **all** of `in` into `out`; that reverses the order, so the oldest item ends on top of `out`.
```java
import java.util.ArrayDeque;  // the stack class
import java.util.Deque;  // the interface we program to

public class TwoStackQueue {  // a FIFO queue built from two LIFO stacks
    private final Deque<Integer> in = new ArrayDeque<>();  // newest on top
    private final Deque<Integer> out = new ArrayDeque<>(); // oldest on top

    void offer(int x) { in.push(x); }          // O(1)
    int poll() { refill(); return out.pop(); } // amortized O(1)
    int peek() { refill(); return out.peek(); }  // look at the front without removing it
    private void refill() {  // pour in into out only when out is empty
        if (out.isEmpty()) {                   // only when out has run dry
            while (!in.isEmpty()) out.push(in.pop()); // reverse in into out
        }
    }

    public static void main(String[] args) {  // program starts here
        TwoStackQueue q = new TwoStackQueue();  // an empty queue
        q.offer(1); q.offer(2); q.offer(3);    // queue: 1 2 3
        System.out.println(q.poll());          // 1
        q.offer(4);                            // queue: 2 3 4
        System.out.println(q.poll());          // 2
        System.out.println(q.peek());          // 3
    }
}
```
Each element is moved from `in` to `out` **once**, so n operations cost O(n) in total, even though one `poll` might move many elements.

## 8. Pattern 5: Queue for "process in arrival order" (BFS preview, simulation)
> **In one line:** a queue processes jobs in the order they arrive; it is the engine of BFS and of simulations.
>
> **Picture:** a printer queue: documents print in the order they were sent.

```java
import java.util.ArrayDeque;  // the class used as a queue
import java.util.Queue;  // the first-in-first-out interface

public class RoundRobin {  // round-robin scheduling with a queue
    public static void main(String[] args) {  // program starts here
        int[] work = {3, 1, 2};                  // units of work left for jobs 0, 1, 2
        Queue<Integer> q = new ArrayDeque<>();   // jobs waiting for the CPU
        for (int i = 0; i < work.length; i++) q.offer(i); // all jobs join the line
        StringBuilder order = new StringBuilder(); // which job ran at each time slice
        while (!q.isEmpty()) {                   // until every job finishes
            int job = q.poll();                  // front job gets one time slice
            order.append(job);                   // record it
            work[job]--;                         // one unit done
            if (work[job] > 0) q.offer(job);     // not finished: back of the line
        }
        System.out.println(order);               // 012020
    }
}
```
Every BFS you'll write later (shortest path in a grid, level-order traversal of a tree) is exactly this loop: poll the front, process it, offer its neighbours.

## 9. How it works inside
> **In one line:** `ArrayDeque` is a circular array with head and tail indexes that doubles when it is full.
>
> **Picture:** a round table with a moving "first seat" marker: people join at one end and leave at the other without anyone shifting seats.

### `ArrayDeque`: a circular array
Inside: `Object[] elements`, an int `head` (index of the first element) and an int `tail` (index where the next `addLast` goes).
```text
capacity 8, after addLast(A), addLast(B), addLast(C), then addFirst(Z):

index:   0   1   2   3   4   5   6   7
        [A] [B] [C] [ ] [ ] [ ] [ ] [Z]
                     ^tail           ^head
```
- `addLast(x)`: `elements[tail] = x; tail = tail + 1`, wrapping to 0 at the end.
- `addFirst(x)` (= `push`): `head = head − 1`, wrapping to the last index below 0; then `elements[head] = x`. So `push` writes "to the left" of the current front.
- `pollFirst()` (= `pop` / `poll`): read `elements[head]`, set that slot to `null` (so the garbage collector can free the object), `head + 1` with wrap.
- Nothing is ever shifted. Every operation at either end is O(1). Compare `ArrayList.remove(0)`, which shifts everything (O(n)).
- **Growth:** `new ArrayDeque<>()` starts with an array of 17 slots. When it fills up, it grows by "old size + 2" while small (under 64 slots: 17 → 36 → 74), then by 50% (74 → 111 → 166 → 249...). On growth, the elements are copied so the wrapped part is in order again. That's O(n) once in a while, amortized O(1) per add.
- **No `null`s:** `push(null)` throws `NullPointerException`, because `null` is how ArrayDeque marks an empty slot, and `poll()` returning `null` must mean "empty".
- **Not thread-safe.** For producer/consumer threads use `ArrayBlockingQueue`, `LinkedBlockingQueue`, or `ConcurrentLinkedDeque`.

### Why `Stack` is legacy
`java.util.Stack` (Java 1.0) **extends `Vector`**:
1. Every method is `synchronized`: a lock on every push and pop, even with one thread. That's slower, and it doesn't make compound actions like "if not empty then pop" safe anyway.
2. Because it **is** a Vector, it inherits `get(i)`, `add(i, x)`, `remove(i)`, `insertElementAt`... so anyone can poke into the middle and break LIFO. (A design mistake: "composition over inheritance", Day 11.)
3. Growth doubles the array (10 → 20 → 40) and **never shrinks**.
4. Its iteration and `toString` go **bottom to top** (`[1, 2, 3]` with 3 on top), while an `ArrayDeque` used as a stack prints **top first** (`[3, 2, 1]`). Code that prints or loops over a stack gives different orders.
5. Its own Javadoc says: "A more complete and consistent set of LIFO stack operations is provided by the `Deque` interface... `Deque<Integer> stack = new ArrayDeque<Integer>();`".
`Stack.search(o)` returns a 1-based distance from the top (or −1), an odd API you'll rarely need.

### `LinkedList` as a queue
`LinkedList` implements `Deque` too: a doubly linked list where each element lives in a separate `Node` (item, next, prev: about 24 bytes plus the element). Every `offer` allocates a node, and walking the nodes jumps around memory (cache misses, Day 13). It **does** allow `null`. It's usually 2 to 3 times slower than `ArrayDeque` as a queue; use it only when you need `null` elements or `ListIterator` removal in the middle.

### `PriorityQueue` is not FIFO
`PriorityQueue` is a "queue" whose `poll` returns the **smallest** element (or the "first" by a comparator), not the oldest. Inside it's a **binary heap** in an array: `offer` and `poll` are O(log n), `peek` is O(1). Iterating it or printing it does **not** give sorted order. Covered properly with heaps later; mentioned here because interviewers love asking "is PriorityQueue FIFO?" (No.)

### The JVM call stack is a stack
Each method call pushes a **frame** (local variables, operand stack, return address), and `return` pops it (Day 7). Too many nested calls → `StackOverflowError` (Day 18). Any recursive algorithm can be rewritten with your own `ArrayDeque` stack, which lives on the heap and can grow far larger.

## 10. Time and space complexity summary
> **In one line:** how much time and memory each stacks and queues operation costs as the input grows.
>
> **Picture:** a price list: before you buy (choose an approach), check what it costs for 10, 1,000 and 1,000,000 items.

| Operation | ArrayDeque | LinkedList | Stack (Vector) | ArrayList (as a queue) |
|---|---|---|---|---|
| push / addFirst | O(1) amortized | O(1) | O(1) amortized (at end) | O(n) at index 0 |
| pop / pollFirst | O(1) | O(1) | O(1) | O(n) `remove(0)` |
| offer / addLast | O(1) amortized | O(1) | n/a | O(1) amortized |
| peek | O(1) | O(1) | O(1) | O(1) |
| search / contains | O(n) | O(n) | O(n) | O(n) |
| memory per element | ~4 to 8 bytes (a slot) | ~24 bytes (a node) + slot | ~4 to 8 bytes | ~4 to 8 bytes |
| nulls allowed | no | yes | yes | yes |
| thread-safe | no | no | yes (but slow) | no |

## 11. Common mistakes
> **In one line:** the bugs people really make with stacks and queues, and the one-line fix for each.
>
> **Picture:** a list of the potholes on a road you drive every day: once you know where they are, you steer around them.

- Using `java.util.Stack` in new code.
- `pop()` on an empty stack (`NoSuchElementException` for ArrayDeque, `EmptyStackException` for Stack). Check `isEmpty()` or use `poll()`.
- Mixing styles on one Deque: `push` (front) with `offer` (back) on the same object, then wondering why the order is odd.
- Storing `null` in an ArrayDeque.
- `list.remove(0)` on an `ArrayList` as a queue: O(n) per poll → O(n²) overall.
- Comparing `Integer`s from a stack with `==` (`st.peek() == other.peek()`: false above 127). Use `.equals` or unbox to `int`.
- Brackets: forgetting the final `isEmpty()` check, so `"(("` passes.
- Assuming `PriorityQueue` is FIFO, or that printing it shows sorted order.

### Every-corner checklist (run through it before you say "done")
- **Empty structure:** `pop()`/`remove()` throw `NoSuchElementException`, while `peek()`/`poll()` return `null`. Then `int top = dq.peek();` throws an NPE when unboxing.
- **No nulls:** `ArrayDeque` rejects `null` (NPE), because `null` is how `poll` says "empty".
- **Printing order differs:** `Stack` prints bottom to top (`[1, 2, 3]`), while an `ArrayDeque` used with `push` prints top first (`[3, 2, 1]`). Iterating a `PriorityQueue` is **not** sorted (`[1, 2, 4, 5, 3]`), only `poll()` order is.
- **Brackets:** an empty string is valid. A string that starts with a closing bracket must fail at once (the stack is empty). An odd length can never be valid, which makes a quick early exit.
- **Duplicates in monotonic stacks:** choose `<` or `<=` on purpose. "Next greater" (strict) leaves equal values waiting, and "next greater or equal" pops them. This also decides how ties are counted in "sum of subarray minimums".
- **Circular arrays (next greater, circular):** loop `i` from 0 to 2n − 1 and use `i % n`.
- **Min stack with duplicates:** if you keep a separate min-stack, push when `x <= currentMin` (not `<`), or popping one copy of the minimum loses the other.
- **Integer comparison:** `st.peek() == q.peek()` compares `Integer` objects, so use `.equals` or unbox to `int` first.
- **Recursion is a hidden stack:** deep recursion overflows near 10⁴ to 10⁵ frames. An explicit `ArrayDeque` lives on the heap and can hold millions of entries.
- **Bounded queues:** in production, an unbounded queue can eat all the memory. Use `ArrayBlockingQueue` with a capacity, and decide what happens when it is full.

- **`peek()` on an empty stack is not an error, but using its result is:** `int top = st.peek();` unboxes `null` and throws `NullPointerException`. Check `isEmpty()` first.
- **`Deque.peek()` and `Queue.peek()` both look at the FIRST element.** With `push` that is the newest item (stack); with `offer` it is the oldest (queue). Mixing `push` and `offer` on one deque gives a mixed order.
- **`size()` is O(1) for `ArrayDeque`** (it is computed from head and tail), but `contains` and `remove(Object)` walk the whole array: O(n).
- **Iterating an `ArrayDeque` goes from first to last** (top to bottom for a stack). `descendingIterator()` goes the other way.
- **Changing a deque while looping over it** with for-each throws `ConcurrentModificationException`. Use a `while (!dq.isEmpty())` loop with `poll` instead.
- **A stack of `char` boxes every character** (`Deque<Character>`). For very long strings a `char[]` plus an int `top` is faster and uses less memory.
- **Next-greater with a circular array** must not push indexes in the second pass (`i >= n`), or the stack grows to 2n.

## 12. Interview questions with answers
> **In one line:** short questions an interviewer asks about stacks and queues, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **Stack vs queue?** Stack is LIFO (push/pop at one end); queue is FIFO (add at the back, remove at the front).
2. **Which Java class do you use for a stack? Why not `Stack`?** `ArrayDeque` through the `Deque` interface. `Stack` extends `Vector`: synchronized on every call (slow), exposes index-based methods that break LIFO, and is legacy; its own docs recommend `Deque`.
3. **How does ArrayDeque get O(1) at both ends?** It's a circular array with head and tail indexes that wrap around, so nothing is shifted; it grows (copying) only when full.
4. **`poll()` vs `remove()` on a queue?** On an empty queue, `poll` returns `null`; `remove` throws `NoSuchElementException`. Same pair: `peek`/`element`, `offer`/`add`.
5. **Implement a queue using two stacks; what's the complexity?** Push to `in`; on poll, if `out` is empty move everything from `in` to `out`, then pop `out`. Each element moves once: amortized O(1).
6. **Get the minimum of a stack in O(1)?** Store the running minimum alongside each element (or a second stack of minimums).
7. **What is a monotonic stack?** A stack kept sorted (e.g. decreasing values) by popping smaller elements before pushing; it finds next/previous greater or smaller elements in O(n).
8. **ArrayDeque vs LinkedList as a queue?** ArrayDeque: contiguous memory, no per-element node, faster, no nulls. LinkedList: one node per element, more memory and garbage, allows nulls.
9. **Is PriorityQueue a FIFO queue?** No. It always returns the smallest element (by natural order or a comparator), using a binary heap: O(log n) offer/poll.
10. **Where is a stack used inside the JVM?** Each thread has a call stack of frames; method call = push, return = pop. Deep recursion overflows it (`StackOverflowError`).

11. **Why does `ArrayDeque` not allow `null`?** `poll` and `peek` return `null` to mean "empty", and inside, an empty slot is marked with `null`. Allowing `null` items would make both meanings collide.
12. **How does `ArrayDeque` find the next index without `%`?** It checks the edge: `if (++i >= length) i = 0;` going right, and `if (--i < 0) i = length - 1;` going left. A comparison is cheaper than a division.
13. **What is "amortized O(1)" for the two-stack queue, in one sentence?** Every item is pushed once into `in`, moved once into `out`, and popped once: three steps per item in total, however the calls are spread.
14. **Implement a stack using one queue. Cost?** After offering x, rotate the queue `size − 1` times (poll and offer again) so x is at the front. `push` is O(n), `pop` and `top` are O(1).
15. **Evaluate Reverse Polish Notation `2 1 + 3 *`. How?** Push numbers; on an operator pop b, then a, push `a op b`. Order matters for `-` and `/`: the second pop is the LEFT operand. Answer 9.
16. **Daily temperatures: what goes on the stack, values or indexes?** Indexes, because the answer is a distance (`i − index`), and you can always read the value as `t[index]`.

## 13. Scenario-based questions
> **In one line:** real work situations where stacks and queues decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **A text editor's undo keeps a `List<String>` of states and calls `history.remove(history.size() - 1)`. Fine. A colleague "improves" it to `history.remove(0)` with newest at index 0 to "make it a stack". It becomes slow on long sessions. Why, and what's right?**
   `ArrayList.remove(0)` shifts every remaining element: O(n) per undo. Use `Deque<String> undo = new ArrayDeque<>()` with `push`/`pop` (O(1)), plus a second deque for redo that is cleared whenever a new edit happens.
2. **An ingestion service reads 10 million document IDs into a `LinkedList` queue and the GC log shows heavy young-generation churn. Fix?**
   Every element costs a `Node` object (and a boxed `Long`). Switch to `ArrayDeque` (pre-sized if the count is known), or better, process the IDs as a stream or in fixed-size batches instead of queueing them all.
3. **A config validator must reject templates like `${user.{name}` with unbalanced braces, and report the position of the first problem. How?**
   Stack of (character, position) for openers. On a closer with an empty stack or the wrong partner, report that position. At the end, if the stack isn't empty, report the position of the opener still on top (or at the bottom, if you want the oldest unclosed one).
4. **Two worker threads share an `ArrayDeque` as a job queue; sometimes jobs vanish or a `NullPointerException` appears inside `poll`. Why, and what's the fix?**
   `ArrayDeque` isn't thread-safe: concurrent updates to `head`/`tail` corrupt it. Use a `BlockingQueue` (`ArrayBlockingQueue` for a bounded queue with back-pressure, `LinkedBlockingQueue` otherwise): producers `put`, consumers `take`, and the threads wait correctly when it's full or empty.
5. **For each day's server response time, a dashboard needs "how many consecutive previous days were ≤ today" (the stock span). The O(n²) version times out on 5 years of minute data. Faster?**
   Monotonic stack of indexes with decreasing values: pop while the top's value ≤ today's; the span is `today − (index on top after popping)`, or `today + 1` if the stack is empty. O(n) total.
6. **A code reviewer says "replace `Stack<Integer>` with `ArrayDeque<Integer>`" and the unit test that prints the stack starts failing. What happened?**
   `Stack` prints bottom-to-top (`[1, 2, 3]`); `ArrayDeque` used with `push` prints top-to-bottom (`[3, 2, 1]`). Behaviour is the same; only the iteration order differs. Update the test, or iterate with `descendingIterator()`.
7. **A browser-like app needs Back and Forward buttons. A teammate stores history in one `ArrayList` and an index, and Forward breaks after the user visits a new page from the middle of the history. How would you model it?**
   Two stacks (`ArrayDeque`): visiting a page pushes the current one onto `back` and **clears** `forward`; Back moves the current page onto `forward` and pops from `back`; Forward does the reverse. Every operation is O(1), and clearing `forward` on a new visit is exactly the behaviour users expect.
8. **A log-processing pipeline must handle events strictly in arrival order, but sometimes needs to put an event back at the front for an immediate retry. Which structure?**
   An `ArrayDeque` used as a deque: `offerLast` for new events, `pollFirst` to process, and `offerFirst` to push a retry back to the front. All three are O(1). If producers and consumers are different threads, use `LinkedBlockingDeque` instead, because `ArrayDeque` isn't thread-safe.

9. **A job queue holds 2 million `Integer` IDs in an `ArrayDeque` and memory looks high. What is the cheapest fix?** Each `Integer` is an object of about 16 bytes plus a 4 to 8 byte slot. A ring buffer over a plain `int[]` (or `long[]`) stores 4 or 8 bytes per ID, with the same O(1) operations.
10. **A recursive directory walk crashes with `StackOverflowError` on a deeply nested folder tree. Fix without changing the result?** Replace the recursion with your own `ArrayDeque` stack of folders: push the root, then pop a folder and push its subfolders until the stack is empty. The heap can hold millions of entries.
11. **A rate limiter must allow at most 100 requests in any 60-second window. Which structure?** A queue of timestamps: on each request, poll timestamps older than now − 60 s, then allow only if fewer than 100 remain, and offer now. Each timestamp enters and leaves once: O(1) amortized.
12. **A calculator service gets expressions like `3 + 4 * 2` from users. How do you evaluate them correctly?** Two stacks (numbers and operators), the shunting-yard method: before pushing an operator, pop and apply operators of higher or equal precedence. Brackets push and pop like Pattern 1.

## 13b. Step-by-step traces you can run (verified on JDK 21)
> **In one line:** six small traces that show the circular array, brackets, the waiting stack, the min stack and the two-stack queue with real values.
>
> **Picture:** watching a cafeteria tray stack and a ticket line in slow motion, one tray and one person at a time.

The program shows the inside of stacks and queues with real values: the circular array, each bracket step, the waiting stack of next-greater, the min stack, the two-stack queue, and how an `ArrayDeque` grows.

| Trace | What it shows | What to look for |
|---|---|---|
| 1 | A ring of 8 slots after addLast A, B, C, then addFirst Z, then pollFirst | head wraps from 0 to 7; nothing is shifted |
| 2 | Brackets on `{[()]}` and `([)]` | the stack after every character, and the moment of mismatch |
| 3 | Next greater on `[2, 1, 2, 4, 3]` | which waiting indexes each value answers |
| 4 | Min stack: push 5, 3, 7, 3, then pop | the minimum is remembered per level and comes back after pops |
| 5 | Queue from two stacks | `out` is refilled only when it is empty |
| 6 | Growth of `ArrayDeque`, and `Stack` vs `ArrayDeque` printing | 17 → 36 → 74 → 111 …; `[1, 2, 3]` vs `[3, 2, 1]` |

```java
import java.util.*;                                            // ArrayDeque, Deque, Stack, Arrays

public class Day17Trace {                                      // prints the inside of stacks and queues step by step
    static String ring(Object[] e, int head, int tail) {       // draws a circular array with its head and tail
        StringBuilder sb = new StringBuilder();                // the picture
        for (int i = 0; i < e.length; i++) sb.append(e[i] == null ? "[ ]" : "[" + e[i] + "]"); // each slot
        return sb + "  head=" + head + " tail=" + tail;        // plus the two markers
    }
    public static void main(String[] args) {                   // runs the six traces
        System.out.println("Trace 1: a circular array of 8 slots"); // header
        Object[] e = new Object[8]; int head = 0, tail = 0;    // empty ring
        for (String s : new String[]{"A", "B", "C"}) { e[tail] = s; tail = (tail + 1) % 8; System.out.println("  addLast(" + s + ")  " + ring(e, head, tail)); } // write at tail, move right
        head = (head - 1 + 8) % 8; e[head] = "Z"; System.out.println("  addFirst(Z) " + ring(e, head, tail)); // move head left (wraps to 7), then write
        Object first = e[head]; e[head] = null; head = (head + 1) % 8; System.out.println("  pollFirst() -> " + first + " " + ring(e, head, tail)); // read, clear, move right
        Deque<String> real = new ArrayDeque<>(); real.addLast("A"); real.addLast("B"); real.addLast("C"); real.addFirst("Z"); // the real class, same steps
        System.out.println("  real ArrayDeque after the same four adds: " + real); // first to last
        System.out.println("Trace 2: brackets"); // header
        for (String s : new String[]{"{[()]}", "([)]"}) {      // one valid, one invalid
            Deque<Character> st = new ArrayDeque<>(); String verdict = "valid"; // the stack and the answer
            for (char c : s.toCharArray()) {                   // each character
                if ("([{".indexOf(c) >= 0) st.push(c);         // opener: push
                else { Character open = st.poll(); if (open == null || "([{".indexOf(open) != ")]}".indexOf(c)) { verdict = "invalid at " + c; System.out.println("  " + s + " '" + c + "' top was " + open + " -> mismatch"); break; } } // closer: must match the top
                System.out.println("  " + s + " '" + c + "' stack (top first) " + st); // the stack after this character
            }
            if (verdict.equals("valid") && !st.isEmpty()) verdict = "invalid (unclosed)"; // leftovers
            System.out.println("  " + s + " is " + verdict);   // the result
        }
        System.out.println("Trace 3: next greater element of [2, 1, 2, 4, 3]"); // header
        int[] a = {2, 1, 2, 4, 3}; int[] ans = new int[a.length]; Arrays.fill(ans, -1); Deque<Integer> w = new ArrayDeque<>(); // data, answers, waiting indexes
        for (int i = 0; i < a.length; i++) {                   // left to right
            StringBuilder pops = new StringBuilder();          // which indexes this value answers
            while (!w.isEmpty() && a[w.peek()] < a[i]) { int j = w.pop(); ans[j] = a[i]; pops.append(" ans[" + j + "]=" + a[i]); } // pop smaller waiters
            w.push(i);                                         // now a[i] waits
            System.out.println("  i=" + i + " a=" + a[i] + " pops:" + (pops.length() == 0 ? " none" : pops) + "  waiting (top first) " + w); // the step
        }
        System.out.println("  answers " + Arrays.toString(ans)); // [4, 2, 4, -1, -1]
        System.out.println("Trace 4: min stack"); // header
        Deque<int[]> ms = new ArrayDeque<>();                  // {value, min so far}
        for (int x : new int[]{5, 3, 7, 3}) { int m = ms.isEmpty() ? x : Math.min(x, ms.peek()[1]); ms.push(new int[]{x, m}); System.out.println("  push " + x + " -> min " + ms.peek()[1]); } // each push records the min
        while (ms.size() > 1) { int x = ms.pop()[0]; System.out.println("  pop " + x + " -> min " + ms.peek()[1]); } // the old min comes back
        System.out.println("Trace 5: queue from two stacks"); // header
        Deque<Integer> in = new ArrayDeque<>(), out = new ArrayDeque<>(); // newest on top / oldest on top
        String[] ops = {"offer 1", "offer 2", "offer 3", "poll", "offer 4", "poll", "poll", "poll"}; // the script
        for (String op : ops) {                                // each command
            String got = "";                                   // what poll returned
            if (op.startsWith("offer")) in.push(Integer.parseInt(op.substring(6))); // offer: push onto in
            else { if (out.isEmpty()) while (!in.isEmpty()) out.push(in.pop()); got = " -> " + out.pop(); } // poll: refill only when out is empty
            System.out.println("  " + op + got + "   in (top first) " + in + "  out (top first) " + out); // both stacks
        }
        System.out.println("Trace 6: ArrayDeque growth (JDK 21 rule: grow by old + 2 while under 64 slots, else by half)"); // header
        int cap = 17; StringBuilder caps = new StringBuilder("  17");          // new ArrayDeque<>() starts with 17 slots
        for (int k = 0; k < 6; k++) { cap = cap + (cap < 64 ? cap + 2 : cap >> 1); caps.append(" -> ").append(cap); } // the growth formula
        System.out.println(caps);                              // 17 -> 36 -> 74 -> 111 -> 166 -> 249 -> 373
        Stack<Integer> old = new Stack<>(); Deque<Integer> dq = new ArrayDeque<>(); // legacy and modern stacks
        for (int x = 1; x <= 3; x++) { old.push(x); dq.push(x); } // push 1, 2, 3 on both
        System.out.println("  printing: Stack " + old + ", ArrayDeque " + dq + ", both pop " + old.pop() + " and " + dq.pop()); // order differs, behaviour same
    }
}
```
```text
Trace 1: a circular array of 8 slots
  addLast(A)  [A][ ][ ][ ][ ][ ][ ][ ]  head=0 tail=1
  addLast(B)  [A][B][ ][ ][ ][ ][ ][ ]  head=0 tail=2
  addLast(C)  [A][B][C][ ][ ][ ][ ][ ]  head=0 tail=3
  addFirst(Z) [A][B][C][ ][ ][ ][ ][Z]  head=7 tail=3
  pollFirst() -> Z [A][B][C][ ][ ][ ][ ][ ]  head=0 tail=3
  real ArrayDeque after the same four adds: [Z, A, B, C]
Trace 2: brackets
  {[()]} '{' stack (top first) [{]
  {[()]} '[' stack (top first) [[, {]
  {[()]} '(' stack (top first) [(, [, {]
  {[()]} ')' stack (top first) [[, {]
  {[()]} ']' stack (top first) [{]
  {[()]} '}' stack (top first) []
  {[()]} is valid
  ([)] '(' stack (top first) [(]
  ([)] '[' stack (top first) [[, (]
  ([)] ')' top was [ -> mismatch
  ([)] is invalid at )
Trace 3: next greater element of [2, 1, 2, 4, 3]
  i=0 a=2 pops: none  waiting (top first) [0]
  i=1 a=1 pops: none  waiting (top first) [1, 0]
  i=2 a=2 pops: ans[1]=2  waiting (top first) [2, 0]
  i=3 a=4 pops: ans[2]=4 ans[0]=4  waiting (top first) [3]
  i=4 a=3 pops: none  waiting (top first) [4, 3]
  answers [4, 2, 4, -1, -1]
Trace 4: min stack
  push 5 -> min 5
  push 3 -> min 3
  push 7 -> min 3
  push 3 -> min 3
  pop 3 -> min 3
  pop 7 -> min 3
  pop 3 -> min 5
Trace 5: queue from two stacks
  offer 1   in (top first) [1]  out (top first) []
  offer 2   in (top first) [2, 1]  out (top first) []
  offer 3   in (top first) [3, 2, 1]  out (top first) []
  poll -> 1   in (top first) []  out (top first) [2, 3]
  offer 4   in (top first) [4]  out (top first) [2, 3]
  poll -> 2   in (top first) [4]  out (top first) [3]
  poll -> 3   in (top first) [4]  out (top first) []
  poll -> 4   in (top first) []  out (top first) []
Trace 6: ArrayDeque growth (JDK 21 rule: grow by old + 2 while under 64 slots, else by half)
  17 -> 36 -> 74 -> 111 -> 166 -> 249 -> 373
  printing: Stack [1, 2, 3], ArrayDeque [3, 2, 1], both pop 3 and 3
```
**What to notice:**
- Trace 1: `addFirst` when head is 0 writes into the LAST slot (index 7). The real `ArrayDeque` prints `[Z, A, B, C]`, first to last, exactly the ring read from head to tail.
- Trace 2: in `([)]` the `)` meets `[` on top, so the string fails at once, even though both kinds of brackets are counted correctly.
- Trace 3: index 1 (value 1) is answered by the next 2, but index 0 (value 2) is not: equal values do not pop each other.
- Trace 4: pushing a second 3 records min 3 again, so popping one 3 still leaves the right minimum.
- Trace 5: `in` is poured into `out` only twice in eight commands; each number moves once.
- Trace 6: the growth numbers come from the JDK 21 formula (`oldCapacity < 64 ? oldCapacity + 2 : oldCapacity >> 1` added to the old size); the program computes them, it cannot see the private array.

## 13c. Every built-in method in this note: simple equivalent, time and space
> **In one line:** each stack and queue method next to a tiny hand-made version, run side by side on 200,000 random operations.
>
> **Picture:** taking a toy car apart to see that inside it is just four wheels, two axles and a box.

Every built-in method used in this note, what it does inside, a simple version you could write yourself, and its cost. The program runs the real `ArrayDeque` and a tiny hand-made ring buffer side by side on 200,000 random operations and counts disagreements.

| Built-in | What it does inside | Simple equivalent (in the program) | Time | Extra space |
|---|---|---|---|---|
| `push(x)` / `addFirst(x)` | head moves one left (wrapping), then `elements[head] = x` | `Ring.addFirst` | O(1) amortized | O(1) |
| `offer(x)` / `addLast(x)` | `elements[tail] = x`, tail moves one right (wrapping) | `Ring.addLast` | O(1) amortized | O(1) |
| `pop()` | `pollFirst()`, but throws `NoSuchElementException` if empty | `Ring.pollFirst` + a check | O(1) | O(1) |
| `poll()` / `pollFirst()` | read `elements[head]`, set it to `null`, head moves right | `Ring.pollFirst` | O(1) | O(1) |
| `pollLast()` | tail moves left, read and clear that slot | `Ring.pollLast` | O(1) | O(1) |
| `peek()` / `peekFirst()` / `peekLast()` | read a slot, change nothing; `null` if empty | `Ring.peekFirst` / `peekLast` | O(1) | O(1) |
| `size()` / `isEmpty()` | computed from head and tail | a `size` counter | O(1) | O(1) |
| growth (inside every add) | copy into a bigger array so the items are in order again | `Ring.grow` (doubles) | O(n) once in a while | O(n) |
| `Stack.search(o)` | walk from the top; 1-based distance, or −1 | a loop over a list from the end | O(n) | O(1) |
| `Arrays.fill(a, v)` | a plain loop writing v into every slot | `for` loop | O(n) | O(1) |
| `Math.min(a, b)` | `a <= b ? a : b` | the ternary | O(1) | O(1) |

```java
import java.util.*;                                            // ArrayDeque, Stack, Random

public class Day17Builtins {                                   // every built-in of this note against a simple version
    static class Ring {                                        // a tiny ArrayDeque: circular array, head, tail, growth
        Object[] e = new Object[4]; int head = 0, tail = 0, size = 0; // small start so growth happens often
        void grow() { Object[] n = new Object[e.length * 2]; for (int i = 0; i < size; i++) n[i] = e[(head + i) % e.length]; e = n; head = 0; tail = size; } // copy in order, unwrap
        void addFirst(Object x) { if (x == null) throw new NullPointerException(); if (size == e.length) grow(); head = (head - 1 + e.length) % e.length; e[head] = x; size++; } // push
        void addLast(Object x) { if (x == null) throw new NullPointerException(); if (size == e.length) grow(); e[tail] = x; tail = (tail + 1) % e.length; size++; } // offer
        Object pollFirst() { if (size == 0) return null; Object x = e[head]; e[head] = null; head = (head + 1) % e.length; size--; return x; } // poll / pop
        Object pollLast() { if (size == 0) return null; tail = (tail - 1 + e.length) % e.length; Object x = e[tail]; e[tail] = null; size--; return x; } // pollLast
        Object peekFirst() { return size == 0 ? null : e[head]; } // peek
        Object peekLast() { return size == 0 ? null : e[(tail - 1 + e.length) % e.length]; } // peekLast
    }
    static int search(List<Integer> bottomToTop, int o) { for (int i = bottomToTop.size() - 1; i >= 0; i--) if (bottomToTop.get(i) == o) return bottomToTop.size() - i; return -1; } // Stack.search: 1 = top
    public static void main(String[] args) {                   // compare and show traps
        Random rnd = new Random(1717);                         // fixed seed
        int bad = 0; ArrayDeque<Integer> real = new ArrayDeque<>(); Ring mine = new Ring(); // the real one and ours
        for (int t = 0; t < 200000; t++) {                     // random operations
            int op = rnd.nextInt(7), x = rnd.nextInt(1000);    // which method, and a value
            Object r1, r2;                                     // the two answers
            switch (op) {                                      // same call on both
                case 0 -> { real.push(x); mine.addFirst(x); r1 = r2 = null; } // push = addFirst
                case 1 -> { real.offer(x); mine.addLast(x); r1 = r2 = null; } // offer = addLast
                case 2 -> { r1 = real.poll(); r2 = mine.pollFirst(); } // poll = pollFirst
                case 3 -> { r1 = real.pollLast(); r2 = mine.pollLast(); } // pollLast
                case 4 -> { r1 = real.peek(); r2 = mine.peekFirst(); } // peek = peekFirst
                case 5 -> { r1 = real.peekLast(); r2 = mine.peekLast(); } // peekLast
                default -> { r1 = real.size(); r2 = mine.size; } // size
            }
            if (!Objects.equals(r1, r2)) bad++;                // must agree
            if (real.isEmpty() != (mine.size == 0)) bad++;     // isEmpty = size == 0
        }
        Stack<Integer> st = new Stack<>(); List<Integer> list = new ArrayList<>(); // legacy Stack and a plain list
        for (int i = 0; i < 2000; i++) { int x = rnd.nextInt(50); st.push(x); list.add(x); int q = rnd.nextInt(60); if (st.search(q) != search(list, q)) bad++; } // search from the top
        int[] f = new int[9]; Arrays.fill(f, -1); int[] g = new int[9]; for (int i = 0; i < 9; i++) g[i] = -1; if (!Arrays.equals(f, g)) bad++; // Arrays.fill = a loop
        System.out.println("mismatches: " + bad);              // expect 0
        Deque<Integer> empty = new ArrayDeque<>();             // nothing inside
        System.out.println("empty: peek=" + empty.peek() + " poll=" + empty.poll()); // null, null
        try { empty.pop(); } catch (NoSuchElementException ex) { System.out.println("empty pop -> NoSuchElementException"); } // throws
        try { new Stack<Integer>().pop(); } catch (EmptyStackException ex) { System.out.println("empty Stack.pop -> EmptyStackException"); } // the legacy one
        try { empty.push(null); } catch (NullPointerException ex) { System.out.println("push(null) -> NullPointerException"); } // no nulls
        try { int top = empty.peek(); System.out.println(top); } catch (NullPointerException ex) { System.out.println("int top = empty.peek() -> NullPointerException (unboxing null)"); } // the hidden trap
        Deque<Integer> s1 = new ArrayDeque<>(List.of(127, 1000)), s2 = new ArrayDeque<>(List.of(127, 1000)); // two equal deques
        System.out.println("peek == peek: 127 " + (s1.peek() == s2.peek()) + ", 1000 " + (s1.peekLast() == s2.peekLast()) + ", equals " + s1.peekLast().equals(s2.peekLast())); // Integer cache trap
        Deque<Integer> mixed = new ArrayDeque<>(); mixed.push(1); mixed.offer(2); mixed.push(3); // push to the front, offer to the back
        System.out.println("push 1, offer 2, push 3 -> " + mixed + ", poll gives " + mixed.poll()); // [3, 1, 2]
    }
}
```
```text
mismatches: 0
empty: peek=null poll=null
empty pop -> NoSuchElementException
empty Stack.pop -> EmptyStackException
push(null) -> NullPointerException
int top = empty.peek() -> NullPointerException (unboxing null)
peek == peek: 127 true, 1000 false, equals true
push 1, offer 2, push 3 -> [3, 1, 2], poll gives 3
```
**What to notice:**
- Zero mismatches: an `ArrayDeque` really is just a ring buffer with two indexes. (Our ring doubles when full; the JDK grows by old + 2 under 64 slots, then by half. The behaviour seen from outside is the same.)
- `peek` and `poll` on an empty deque return `null`; `pop` throws. `Stack.pop` throws its own `EmptyStackException`.
- `int top = empty.peek()` compiles but throws at run time: Java unboxes `null`.
- `==` on two `Integer` tops is true for 127 but false for 1000. Use `equals`, or unbox to `int`.
- Mixing `push` (front) and `offer` (back) on one deque gives `[3, 1, 2]`: neither LIFO nor FIFO.

## 14. Practice tasks (LeetCode numbers for reference)
> **In one line:** problems to solve on your own so that stacks and queues becomes automatic.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

1. Valid Parentheses (20).
2. Min Stack (155).
3. Implement Queue using Stacks (232), Implement Stack using Queues (225).
4. Evaluate Reverse Polish Notation (150).
5. Next Greater Element I (496), Daily Temperatures (739), Online Stock Span (901).
6. Simplify Path (71).
7. Time Needed to Buy Tickets (2073), Number of Recent Calls (933).
8. Largest Rectangle in Histogram (84).

**Practice:** solve [day-17-practice-problems.md](day-17-practice-problems.md), a set of 12 contest-style problems with tested solutions.

## 15. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- Stack = LIFO (plates); queue = FIFO (ticket line); deque = both ends.
- Use `Deque<T> s = new ArrayDeque<>()` for both. Stack: `push/pop/peek`. Queue: `offer/poll/peek`.
- `poll/peek` return `null` when empty; `pop/remove/element` throw.
- ArrayDeque = circular array, O(1) at both ends, grows when full, no nulls, not thread-safe.
- `Stack` extends `Vector`: synchronized, breaks LIFO via index methods, legacy.
- Patterns: brackets, monotonic stack (next greater), min stack, queue from two stacks, BFS/simulation with a queue.
- `PriorityQueue` is a heap, not FIFO.

**Next:** Day 18, recursion.
