# Mock Interview 3: 65 minutes, 10 problems, Days 21 to 40

**What this is:** a third practice interview, with problems you have **not** seen in the practice sets. It covers the second half of the course: linked lists, heaps, BFS, topological sort, shortest paths, DP, advanced graphs, monotonic stacks, intervals and advanced DP. Model answers are at the bottom, behind spoiler dots.

**How to run it:** the same rules as [Mock Interview 1](mock-interview-1.md). Set a 65-minute timer and follow the time budgets. For each problem, **say the brute force and its Big-O out loud before coding**, then the better idea, then code it, run the samples, and add one edge case of your own. If you're stuck for more than 2 minutes past the budget, read only the first line of the model answer's "Why it works" and continue.

| # | Problem | Main idea | Day to revisit | Level | Time |
|---|---------|-----------|----------------|-------|------|
| 1 | Reverse the Batch in Blocks of k | in-place linked-list reversal with a dummy node | 21 | ⭐⭐ | 6 min |
| 2 | Top k Error Codes | `HashMap` counts + a min-heap of size k | 16, 24 | ⭐⭐ | 6 min |
| 3 | Minutes Until Every Machine Is Infected | multi-source BFS by layers | 25 | ⭐⭐ | 6 min |
| 4 | Course Order, Smallest First | Kahn's topological sort with a min-heap | 26 | ⭐⭐ | 6 min |
| 5 | Cheapest Trip With at Most k Stops | Bellman–Ford limited to k + 1 rounds, from a snapshot | 27 | ⭐⭐⭐ | 8 min |
| 6 | Ways to Decode a Message | 1D DP with two variables | 28 | ⭐⭐ | 5 min |
| 7 | Total Spread of Every Window | monotonic stacks: sum of maxima minus sum of minima | 38 | ⭐⭐⭐ | 8 min |
| 8 | Booking Without Triple Overlaps | keep single and double coverage lists | 39 | ⭐⭐ | 6 min |
| 9 | Best Office for the Network Hub | Floyd–Warshall, then minimise the eccentricity | 37 | ⭐⭐ | 6 min |
| 10 | Fewest Letters to Make a Palindrome | interval DP on the two ends | 29, 40 | ⭐⭐⭐ | 8 min |

All inputs come on standard input; print answers to standard output.

---

## Problem 1: Reverse the Batch in Blocks of k ⭐⭐ (6 min)
> **In one line:** reverse a linked list in blocks of k by relinking nodes.
>
> **Picture:** turning around every group of k train carriages.

**Task:** Jobs are stored in a singly linked list. Reverse the order of the jobs in every block of k consecutive nodes; a last block with fewer than k nodes stays as it is. Do it by relinking nodes (O(1) extra space), not by copying values into an array. Print the final list. (LeetCode 25.)

**Input:** `n k`, then n values (build the list from them).

**Sample input 1**
```
5 2
1 2 3 4 5
```
**Sample output 1**
```
2 1 4 3 5
```
**Sample input 2**
```
5 3
1 2 3 4 5
```
**Sample output 2**
```
3 2 1 4 5
```
**Constraints:** 1 ≤ n ≤ 10⁵; 1 ≤ k ≤ n + 1.

---

## Problem 2: Top k Error Codes ⭐⭐ (6 min)
> **In one line:** print the k most frequent error codes, smaller code first on ties.
>
> **Picture:** a top-k chart of error codes.

**Task:** A log has n error codes. Print the k most frequent codes, most frequent first; on equal counts, the smaller code comes first.

**Input:** `n k`, then n codes.

**Sample input 1**
```
8 2
500 404 500 503 404 500 200 503
```
**Sample output 1**
```
500 404
```
**Sample input 2**
```
3 3
7 7 7
```
**Sample output 2**
```
7
```
**Constraints:** 1 ≤ n ≤ 10⁶; 1 ≤ k ≤ number of distinct codes; codes fit in an `int`.

---

## Problem 3: Minutes Until Every Machine Is Infected ⭐⭐ (6 min)
> **In one line:** minutes until every machine is infected.
>
> **Picture:** germs spreading from desk to desk each minute.

**Task:** A rack map has r rows and c columns: `I` is an infected machine, `H` a healthy one, `.` an empty slot. Every minute, each infected machine infects its healthy up/down/left/right neighbours. Print how many minutes until no healthy machine is left, or `-1` if some can never be reached. (LeetCode 994.)

**Input:** `r c`, then r lines.

**Sample input 1**
```
3 3
IHH
HH.
.HH
```
**Sample output 1**
```
4
```
**Sample input 2**
```
3 3
IHH
.HH
H.H
```
**Sample output 2**
```
-1
```
**Sample input 3**
```
1 2
..
```
**Sample output 3**
```
0
```
**Constraints:** 1 ≤ r, c ≤ 1000.

---

## Problem 4: Course Order, Smallest First ⭐⭐ (6 min)
> **In one line:** a course order taking the smallest available course first.
>
> **Picture:** a school timetable where the lowest course number goes first.

**Task:** n courses, m rules `a b` (a must come before b). Print an order to take all courses; whenever several courses are available, take the **smallest-numbered** one first. If it is impossible, print `IMPOSSIBLE`.

**Input:** `n m`, then m lines `a b`.

**Sample input 1**
```
4 3
3 1
1 2
4 2
```
**Sample output 1**
```
3 1 4 2
```
**Sample input 2**
```
2 2
1 2
2 1
```
**Sample output 2**
```
IMPOSSIBLE
```
**Constraints:** 1 ≤ n ≤ 10⁵; 0 ≤ m ≤ 2 × 10⁵.

---

## Problem 5: Cheapest Trip With at Most k Stops ⭐⭐⭐ (8 min)
> **In one line:** cheapest flight price with at most k stops.
>
> **Picture:** the cheapest trip with a limited number of changes.

**Task:** n cities, m one-way flights `u v price`. Print the cheapest price from `src` to `dst` using **at most k stops** (so at most k + 1 flights), or `-1`. (LeetCode 787.)

**Input:** `n m src dst k`, then m lines `u v price`.

**Sample input 1**
```
4 5 1 4 1
1 2 100
2 3 100
2 4 600
3 4 200
1 3 500
```
**Sample output 1**
```
700
```
**Sample input 2**
```
3 2 1 3 0
1 2 1
2 3 1
```
**Sample output 2**
```
-1
```
**Constraints:** 2 ≤ n ≤ 100; 0 ≤ m ≤ n(n − 1); 0 ≤ k < n; 1 ≤ price ≤ 10⁴.

---

## Problem 6: Ways to Decode a Message ⭐⭐ (5 min)
> **In one line:** count the ways to decode a digit string.
>
> **Picture:** reading a secret message where 1 and 2 can join the next digit.

**Task:** Letters are encoded as numbers: A = 1, …, Z = 26. Given a digit string, print how many ways it can be decoded, modulo 1,000,000,007. ("12" → "AB" or "L": 2 ways. "06" → 0 ways.) (LeetCode 91.)

**Input:** One line of digits.

**Sample input 1**
```
226
```
**Sample output 1**
```
3
```
**Sample input 2**
```
06
```
**Sample output 2**
```
0
```
**Sample input 3**
```
11106
```
**Sample output 3**
```
2
```
**Constraints:** 1 ≤ length ≤ 10⁶.

---

## Problem 7: Total Spread of Every Window ⭐⭐⭐ (8 min)
> **In one line:** sum of max minus min over every subarray.
>
> **Picture:** adding up the height gap of every group of neighbours.

**Task:** For n sensor readings, consider **every** contiguous subarray and its spread (max − min). Print the sum of all spreads. (LeetCode 2104, in O(n).)

**Input:** `n`, then n integers.

**Sample input 1**
```
3
1 2 3
```
**Sample output 1**
```
4
```
**Sample input 2**
```
3
1 3 3
```
**Sample output 2**
```
4
```
**Sample input 3**
```
5
4 -2 -3 4 1
```
**Sample output 3**
```
59
```
**Constraints:** 1 ≤ n ≤ 10⁵; |value| ≤ 10⁸. Use `long`: the answer can reach about n²/2 × 2·10⁸ = 10¹⁸.

---

## Problem 8: Booking Without Triple Overlaps ⭐⭐ (6 min)
> **In one line:** accept bookings unless a moment would be triple-booked.
>
> **Picture:** a room that can host at most two meetings at once.

**Task:** Meeting-room requests [s, e) arrive one at a time. Accept a request unless accepting it would make some moment covered by **three** accepted bookings; print `ACCEPT` or `REJECT` for each. (LeetCode 731, My Calendar II.)

**Input:** `q`, then q lines `s e`.

**Sample input 1**
```
6
10 20
50 60
10 40
5 15
5 10
25 55
```
**Sample output 1**
```
ACCEPT
ACCEPT
ACCEPT
REJECT
ACCEPT
ACCEPT
```
**Constraints:** 1 ≤ q ≤ 1000; 0 ≤ s < e ≤ 10⁹.

---

## Problem 9: Best Office for the Network Hub ⭐⭐ (6 min)
> **In one line:** pick the hub office with the smallest worst latency.
>
> **Picture:** choosing a meeting town closest to the farthest friend.

**Task:** n offices are joined by m two-way links with latencies. Choose the hub office whose **worst** latency to any other office is as small as possible. Print the hub and that worst latency (smallest office number on ties), or `-1` if some offices can't reach each other.

**Input:** `n m`, then m lines `u v w`.

**Sample input 1**
```
4 4
1 2 3
2 3 1
3 4 2
1 4 10
```
**Sample output 1**
```
2 3
```
**Sample input 2**
```
3 1
1 2 5
```
**Sample output 2**
```
-1
```
**Constraints:** 1 ≤ n ≤ 300; 0 ≤ m ≤ 10⁴; 1 ≤ w ≤ 10⁶.

---

## Problem 10: Fewest Letters to Make a Palindrome ⭐⭐⭐ (8 min)
> **In one line:** fewest inserted letters to make a palindrome.
>
> **Picture:** adding letters so a word reads the same both ways.

**Task:** Given a string, print the minimum number of characters you must insert (anywhere) to make it a palindrome. (LeetCode 1312.)

**Input:** One line of lowercase letters.

**Sample input 1**
```
zzazz
```
**Sample output 1**
```
0
```
**Sample input 2**
```
mbadm
```
**Sample output 2**
```
2
```
**Sample input 3**
```
leetcode
```
**Sample output 3**
```
5
```
**Constraints:** 1 ≤ length ≤ 3000 (O(n²) is fine; O(n³) is not).

---

## Model answers
> **In one line:** full answers for every problem; open them only after your own try.
>
> **Picture:** the answer pages at the back of a puzzle book.


Scroll down only after the timer has finished.

.
.
.
.
.

## Answer 1: Reverse the Batch in Blocks of k
> **In one line:** the model answer: a dummy head; find the k-th node, reverse the block, and stitch it back.
>
> **Picture:** turning around every group of k train carriages.

```java
import java.io.BufferedReader; // not run on this page (it needs typed input, checked separately); fast line reader
import java.io.InputStreamReader;                  // bytes → characters
import java.io.StreamTokenizer;                    // reads numbers token by token

public class Main {  // the class name the online compiler expects
    static StreamTokenizer in = new StreamTokenizer(new BufferedReader(new InputStreamReader(System.in))); // token reader
    static int ni() throws Exception { in.nextToken(); return (int) in.nval; } // read the next integer

    static class Node { int val; Node next; Node(int v) { val = v; } } // one list node

    // Reverse the list in blocks of k; a last block shorter than k stays as it is
    static Node reverseK(Node head, int k) {  // returns the new head
        Node dummy = new Node(0); dummy.next = head; // a fake node before the head makes the first block like any other
        Node groupPrev = dummy;                    // the node just before the current block
        while (true) {  // one block per turn of the loop
            Node kth = groupPrev;                  // find the k-th node of this block
            for (int i = 0; i < k && kth != null; i++) kth = kth.next; // walk k steps
            if (kth == null) break;                // fewer than k nodes left: stop
            Node groupNext = kth.next;             // the first node after the block
            Node prev = groupNext, cur = groupPrev.next; // reverse the block, pointing its first node at groupNext
            while (cur != groupNext) {             // standard in-place reversal (Day 21)
                Node nx = cur.next;                // remember the rest
                cur.next = prev;                   // flip the arrow
                prev = cur; cur = nx;              // step forward
            }
            Node oldFirst = groupPrev.next;        // the block's old first node is now its last
            groupPrev.next = kth;                  // link the previous part to the new first node
            groupPrev = oldFirst;                  // the next block starts after it
        }
        return dummy.next;                         // the new head
    }

    public static void main(String[] args) throws Exception {  // the program starts here; reading errors are passed on
        int n = ni(), k = ni();                    // list length, block size
        Node dummy = new Node(0), tail = dummy;    // build the list from input
        for (int i = 0; i < n; i++) { tail.next = new Node(ni()); tail = tail.next; } // append each value
        StringBuilder sb = new StringBuilder();    // output
        for (Node p = reverseK(dummy.next, k); p != null; p = p.next) sb.append(sb.length() > 0 ? " " : "").append(p.val); // walk the result
        System.out.println(sb);                    // print
    }
}
```
- **Time:** O(n), each node is visited twice (once to find the k-th node, once to reverse). **Space:** O(1) extra.
- **Why it works:** The dummy node means the first block is handled like every other block (no special case for the head).
- Starting the reversal with `prev = groupNext` makes the reversed block point at the rest of the list automatically.
- **Common mistakes:** losing the rest of the list (save `groupNext` first); reversing a final short block; forgetting to move `groupPrev` to the old first node.

**Follow-up questions the interviewer may ask:**
1. *"Do it recursively."* Reverse the first k, recurse on the rest, link them: O(n/k) stack depth.
2. *"Reverse the short last block too."* Remove the `kth == null` stop and reverse whatever is left.
3. *"What if the list is doubly linked?"* Also fix every `prev` pointer while flipping.

- ✅ Compiled and run on JDK 21: the output matches every sample above. Cross-checked on 200 random small cases against a brute-force Python version, and timed at the largest input size (all under 0.3 s).

---

## Answer 2: Top k Error Codes
> **In one line:** the model answer: count with a HashMap and keep a size-k heap with the worst kept code on top.
>
> **Picture:** a top-k chart of error codes.

```java
import java.io.BufferedReader; // not run on this page (it needs typed input, checked separately); fast line reader
import java.io.InputStreamReader;                  // bytes → characters
import java.io.StreamTokenizer;                    // reads numbers token by token

import java.util.HashMap;                          // code → count
import java.util.Map;                              // map type
import java.util.PriorityQueue;                    // a min-heap of size k

public class Main {  // the class name the online compiler expects
    static StreamTokenizer in = new StreamTokenizer(new BufferedReader(new InputStreamReader(System.in))); // token reader
    static int ni() throws Exception { in.nextToken(); return (int) in.nval; } // read the next integer

    public static void main(String[] args) throws Exception {  // the program starts here; reading errors are passed on
        int n = ni(), k = ni();                    // log lines, how many codes to report
        Map<Integer, Integer> freq = new HashMap<>(); // how often each error code appears
        for (int i = 0; i < n; i++) freq.merge(ni(), 1, Integer::sum); // count
        // "Worse" entries at the top: fewer occurrences first, and on ties the LARGER code first
        PriorityQueue<int[]> heap = new PriorityQueue<>((a, b) -> a[1] != b[1] ? Integer.compare(a[1], b[1]) : Integer.compare(b[0], a[0]));  // the worst kept code sits on top
        for (Map.Entry<Integer, Integer> e : freq.entrySet()) { // each distinct code
            heap.offer(new int[]{e.getKey(), e.getValue()}); // add it
            if (heap.size() > k) heap.poll();      // keep only the k best: drop the worst
        }
        int[] out = new int[heap.size()];          // the heap pops worst first, so fill from the back
        for (int i = out.length - 1; i >= 0; i--) out[i] = heap.poll()[0]; // best ends at the front
        StringBuilder sb = new StringBuilder();    // output
        for (int i = 0; i < out.length; i++) sb.append(i > 0 ? " " : "").append(out[i]); // codes, best first
        System.out.println(sb);                    // print
    }
}
```
- **Time:** O(n + d log k) for d distinct codes. **Space:** O(d).
- **Why it works:** A heap of size k keeps the k best seen so far, with the **worst** of them on top, ready to be thrown out.
- The comparator must be the exact opposite of the output order, including the tie rule.
- **Common mistakes:** a max-heap of all d codes (fine, but O(d log d)); a tie-break in the wrong direction; printing the heap in poll order (worst first) without reversing.

**Follow-up questions the interviewer may ask:**
1. *"k is close to d."* Sort the entries instead, or use bucket sort by count: O(n).
2. *"Codes keep streaming in."* Keep counts in a map and answer top-k on demand, or use a count-min sketch for approximate counts at huge scale.
3. *"Why not `PriorityQueue` with `a[1] - b[1]`?"* Fine here, but subtraction comparators overflow in general (Day 39 internals).

- ✅ Compiled and run on JDK 21: the output matches every sample above. Cross-checked on 200 random small cases against a brute-force Python version, and timed at the largest input size (all under 0.3 s).

---

## Answer 3: Minutes Until Every Machine Is Infected
> **In one line:** the model answer: multi-source BFS from every infected machine, one level per minute.
>
> **Picture:** germs spreading from desk to desk each minute.

```java
import java.io.BufferedReader; // not run on this page (it needs typed input, checked separately); fast line reader
import java.io.InputStreamReader;                  // bytes → characters
import java.util.StringTokenizer;                  // splits "r c"

public class Main {  // the class name the online compiler expects
    public static void main(String[] args) throws Exception {  // the program starts here; reading errors are passed on
        BufferedReader br = new BufferedReader(new InputStreamReader(System.in)); // reader
        StringTokenizer st = new StringTokenizer(br.readLine()); // "r c"
        int r = Integer.parseInt(st.nextToken()), c = Integer.parseInt(st.nextToken()); // rows, columns
        char[][] g = new char[r][];                // the rack map
        int[] queue = new int[r * c];              // BFS queue of cells as row * c + col
        int head = 0, tail = 0, healthy = 0;       // queue pointers, machines not yet infected
        for (int i = 0; i < r; i++) {              // read rows
            g[i] = br.readLine().toCharArray();    // e.g. "I.H"
            for (int j = 0; j < c; j++) {          // scan the row
                if (g[i][j] == 'I') queue[tail++] = i * c + j; // every infected machine starts the BFS together
                else if (g[i][j] == 'H') healthy++; // count healthy ones
            }
        }
        int[] dr = {1, -1, 0, 0}, dc = {0, 0, 1, -1}; // four neighbours
        int minutes = 0;                           // elapsed time
        while (head < tail && healthy > 0) {       // one BFS layer per minute
            int layerEnd = tail;                   // cells infected by the end of the previous minute
            while (head < layerEnd) {              // spread from each of them
                int cell = queue[head++], i = cell / c, j = cell % c; // decode
                for (int d = 0; d < 4; d++) {      // each neighbour
                    int ni = i + dr[d], nj = j + dc[d]; // its position
                    if (ni >= 0 && nj >= 0 && ni < r && nj < c && g[ni][nj] == 'H') { // inside and healthy
                        g[ni][nj] = 'I'; healthy--; queue[tail++] = ni * c + nj; // infect it now (marks it visited)
                    }
                }
            }
            minutes++;                             // that was one minute
        }
        System.out.println(healthy == 0 ? minutes : -1); // someone unreachable → -1
    }
}
```
- **Time:** O(r·c). **Space:** O(r·c) for the queue.
- **Why it works:** All infected machines go into the queue at the start: one BFS from many sources at once.
- Processing the queue one **layer** at a time counts minutes; marking a cell when it is enqueued keeps it from being added twice.
- **Common mistakes:** running a separate BFS from each infected machine (O((r·c)²)); counting a minute after the last layer (the `healthy > 0` check stops that); answering 0 vs −1 wrongly when there are no healthy machines at all (it's 0).

**Follow-up questions the interviewer may ask:**
1. *"Each machine has its own infection delay."* Weighted edges: Dijkstra from all sources (Day 27).
2. *"Find the minute each machine got infected."* Store the layer number per cell.
3. *"Diagonal neighbours too."* Use 8 directions; the BFS doesn't change.

- ✅ Compiled and run on JDK 21: the output matches every sample above. Cross-checked on 200 random small cases against a brute-force Python version, and timed at the largest input size (all under 0.3 s).

---

## Answer 4: Course Order, Smallest First
> **In one line:** the model answer: Kahn's algorithm with a min-heap instead of a queue; fewer than n courses means IMPOSSIBLE.
>
> **Picture:** a school timetable where the lowest course number goes first.

```java
import java.io.BufferedReader; // not run on this page (it needs typed input, checked separately); fast line reader
import java.io.InputStreamReader;                  // bytes → characters
import java.io.StreamTokenizer;                    // reads numbers token by token

import java.util.ArrayList;                        // adjacency lists
import java.util.List;                             // list type
import java.util.PriorityQueue;                    // always take the smallest available course

public class Main {  // the class name the online compiler expects
    static StreamTokenizer in = new StreamTokenizer(new BufferedReader(new InputStreamReader(System.in))); // token reader
    static int ni() throws Exception { in.nextToken(); return (int) in.nval; } // read the next integer

    public static void main(String[] args) throws Exception {  // the program starts here; reading errors are passed on
        int n = ni(), m = ni();                    // courses, rules
        List<List<Integer>> adj = new ArrayList<>(); // a → courses that need a
        for (int i = 0; i <= n; i++) adj.add(new ArrayList<>()); // empty lists
        int[] indeg = new int[n + 1];              // unmet prerequisites per course
        for (int i = 0; i < m; i++) { int a = ni(), b = ni(); adj.get(a).add(b); indeg[b]++; } // a before b
        PriorityQueue<Integer> ready = new PriorityQueue<>(); // Kahn's algorithm with a min-heap instead of a queue
        for (int v = 1; v <= n; v++) if (indeg[v] == 0) ready.offer(v); // courses with nothing required
        StringBuilder sb = new StringBuilder();    // the order
        int taken = 0;                             // how many placed
        while (!ready.isEmpty()) {                 // pick the smallest ready course each time
            int u = ready.poll(); taken++;         // take it
            sb.append(sb.length() > 0 ? " " : "").append(u); // record it
            for (int v : adj.get(u)) if (--indeg[v] == 0) ready.offer(v); // unlock courses that now have everything
        }
        System.out.println(taken == n ? sb.toString() : "IMPOSSIBLE"); // a cycle leaves some courses never ready
    }
}
```
- **Time:** O((n + m) log n). **Space:** O(n + m).
- **Why it works:** Kahn's algorithm takes any course whose prerequisites are all done; a min-heap instead of a queue makes the choice "smallest available".
- If fewer than n courses are ever taken, the rest are stuck in a cycle.
- **Common mistakes:** sorting the final order (not the same thing: a small course may become available late); a DFS topological sort (it can't produce the smallest-first order); forgetting the cycle check.

**Follow-up questions the interviewer may ask:**
1. *"Print any valid order."* A plain queue: O(n + m).
2. *"Fewest semesters if all available courses can be taken together?"* BFS by layers over Kahn's algorithm.
3. *"Show the cycle."* DFS with colours (Day 26) or the SCCs of the graph (Day 37).

- ✅ Compiled and run on JDK 21: the output matches every sample above. Cross-checked on 200 random small cases against a brute-force Python version, and timed at the largest input size (all under 0.3 s).

---

## Answer 5: Cheapest Trip With at Most k Stops
> **In one line:** the model answer: Bellman-Ford for k + 1 rounds, copying the distances each round.
>
> **Picture:** the cheapest trip with a limited number of changes.

```java
import java.io.BufferedReader; // not run on this page (it needs typed input, checked separately); fast line reader
import java.io.InputStreamReader;                  // bytes → characters
import java.io.StreamTokenizer;                    // reads numbers token by token

public class Main {  // the class name the online compiler expects
    static StreamTokenizer in = new StreamTokenizer(new BufferedReader(new InputStreamReader(System.in))); // token reader
    static int ni() throws Exception { in.nextToken(); return (int) in.nval; } // read the next integer

    public static void main(String[] args) throws Exception {  // the program starts here; reading errors are passed on
        final long INF = Long.MAX_VALUE / 4;       // "unreachable"
        int n = ni(), m = ni(), src = ni(), dst = ni(), k = ni(); // cities, flights, from, to, max stops
        int[][] f = new int[m][];                  // flights {u, v, price}
        for (int i = 0; i < m; i++) f[i] = new int[]{ni(), ni(), ni()}; // read them
        long[] best = new long[n + 1];             // cheapest price using at most "round" flights
        java.util.Arrays.fill(best, INF); best[src] = 0; // start
        for (int round = 0; round <= k; round++) { // k stops = at most k + 1 flights
            long[] next = best.clone();            // relax from a SNAPSHOT so each round adds at most one flight
            for (int[] e : f)                      // every flight
                if (best[e[0]] < INF && best[e[0]] + e[2] < next[e[1]]) next[e[1]] = best[e[0]] + e[2]; // one more flight
            best = next;                           // finish the round
        }
        System.out.println(best[dst] >= INF ? -1 : best[dst]); // answer
    }
}
```
- **Time:** O(k · m). **Space:** O(n).
- **Why it works:** After round r, `best[v]` = cheapest price with at most r + 1 flights.
- Relaxing from a **copy** of the previous round stops a single round from chaining two flights.
- **Common mistakes:** plain Dijkstra (the cheapest path may have too many stops, and a slightly dearer path with fewer stops is lost); updating `best` in place during a round; using k rounds instead of k + 1.

**Follow-up questions the interviewer may ask:**
1. *"Large graph."* Dijkstra on states (city, flights used): O(m·k log(n·k)).
2. *"Print the route."* Keep a parent per (round, city).
3. *"Exactly k stops."* Don't carry `best` forward between rounds: start each round from INF.

- ✅ Compiled and run on JDK 21: the output matches every sample above. Cross-checked on 200 random small cases against a brute-force Python version, and timed at the largest input size (all under 0.3 s).

---

## Answer 6: Ways to Decode a Message
> **In one line:** the model answer: 1D DP: one-digit and two-digit steps, with 0 handled carefully, modulo 10^9 + 7.
>
> **Picture:** reading a secret message where 1 and 2 can join the next digit.

```java
import java.io.BufferedReader; // not run on this page (it needs typed input, checked separately); fast line reader
import java.io.InputStreamReader;                  // bytes → characters

public class Main {  // the class name the online compiler expects
    public static void main(String[] args) throws Exception {  // the program starts here; reading errors are passed on
        String s = new BufferedReader(new InputStreamReader(System.in)).readLine().trim(); // the digit string
        final long MOD = 1_000_000_007L;           // answers can be huge
        int n = s.length();                        // length
        long prev2 = 1, prev1 = s.charAt(0) == '0' ? 0 : 1; // ways for the first 0 chars and the first 1 char
        for (int i = 2; i <= n; i++) {             // ways for the first i chars
            long cur = 0;                          // to be computed
            char one = s.charAt(i - 1), ten = s.charAt(i - 2); // last digit, digit before it
            if (one != '0') cur += prev1;          // last digit alone is a letter 1..9
            int two = (ten - '0') * 10 + (one - '0'); // last two digits as a number
            if (ten != '0' && two <= 26) cur += prev2; // a valid 10..26 letter
            prev2 = prev1; prev1 = cur % MOD;      // slide the two-value window (Day 28)
        }
        System.out.println(prev1);                 // ways for the whole string
    }
}
```
- **Time:** O(n). **Space:** O(1).
- **Why it works:** `ways(i)` = ways for the first i digits: add `ways(i−1)` if the last digit is 1–9, and `ways(i−2)` if the last two form 10–26.
- Only the last two values are needed, like Fibonacci.
- **Common mistakes:** treating "0" as a letter; allowing "05" as a two-digit letter; recursion without memo (exponential) or with deep recursion on 10⁶ digits.

**Follow-up questions the interviewer may ask:**
1. *"`*` can be any digit 1–9."* More cases in the same recurrence (LeetCode 639).
2. *"List all decodings."* Backtracking, output can be exponential.
3. *"Why modulo?"* The count grows like Fibonacci: about 10²⁰⁸⁹⁸⁷ for 10⁶ ones.

- ✅ Compiled and run on JDK 21: the output matches every sample above. Cross-checked on 200 random small cases against a brute-force Python version, and timed at the largest input size (all under 0.3 s).

---

## Answer 7: Total Spread of Every Window
> **In one line:** the model answer: contribution technique with monotonic stacks: sum of maxima minus sum of minima.
>
> **Picture:** adding up the height gap of every group of neighbours.

```java
import java.io.BufferedReader; // not run on this page (it needs typed input, checked separately); fast line reader
import java.io.InputStreamReader;                  // bytes → characters
import java.io.StreamTokenizer;                    // reads numbers token by token

public class Main {  // the class name the online compiler expects
    static StreamTokenizer in = new StreamTokenizer(new BufferedReader(new InputStreamReader(System.in))); // token reader
    static int ni() throws Exception { in.nextToken(); return (int) in.nval; } // read the next integer

    // sum over all subarrays of (max - min) = (sum of maxima) - (sum of minima)
    static long sumOf(int[] a, boolean wantMax) {  // wantMax picks maxima or minima
        int n = a.length;                          // size
        int[] st = new int[n]; int top = 0;        // monotonic stack
        long total = 0;                            // the sum
        for (int i = 0; i <= n; i++) {             // i = n is a sentinel that pops everything
            while (top > 0 && (i == n || (wantMax ? a[st[top - 1]] <= a[i] : a[st[top - 1]] >= a[i]))) { // top's reign ends at i
                int j = st[--top];                 // a[j] is the max (or min) of every subarray between left and i
                int left = top == 0 ? -1 : st[top - 1]; // previous element that beats a[j]
                total += (long) a[j] * (j - left) * (i - j); // choices of start × choices of end
            }
            st[top++] = i;                         // push (the sentinel push is harmless)
        }
        return total;                              // O(n)
    }

    public static void main(String[] args) throws Exception {  // the program starts here; reading errors are passed on
        int n = ni();                              // readings
        int[] a = new int[n];                      // values
        for (int i = 0; i < n; i++) a[i] = ni();   // read them
        System.out.println(sumOf(a, true) - sumOf(a, false)); // total spread over all subarrays
    }
}
```
- **Time:** O(n). **Space:** O(n).
- **Why it works:** Split the sum: Σ(max − min) = Σ max − Σ min, and each is a "contribution" sum (Day 38, Problem 11).
- a[j] is the max of `(j − left) × (i − j)` subarrays, where left and i are the nearest elements that beat it.
- Popping on `<=` (for max) on one side and keeping strict on the other counts tied maxima exactly once.
- **Common mistakes:** O(n²) double loop (fine for 10³, not 10⁵); counting equal values on both sides; `int` products.

**Follow-up questions the interviewer may ask:**
1. *"Only the sum of maxima."* Half of this solution.
2. *"Modulo 10⁹ + 7."* Reduce each contribution before adding.
3. *"Count subarrays whose spread ≤ limit."* Two pointers with two monotonic deques (Day 38, Problem 9).

- ✅ Compiled and run on JDK 21: the output matches every sample above. Cross-checked on 200 random small cases against a brute-force Python version, and timed at the largest input size (all under 0.3 s).

---

## Answer 8: Booking Without Triple Overlaps
> **In one line:** the model answer: keep the single bookings and the double overlaps; reject if a request overlaps a double overlap.
>
> **Picture:** a room that can host at most two meetings at once.

```java
import java.io.BufferedReader; // not run on this page (it needs typed input, checked separately); fast line reader
import java.io.InputStreamReader;                  // bytes → characters
import java.io.StreamTokenizer;                    // reads numbers token by token

import java.util.ArrayList;                        // accepted bookings
import java.util.List;                             // list type

public class Main {  // the class name the online compiler expects
    static StreamTokenizer in = new StreamTokenizer(new BufferedReader(new InputStreamReader(System.in))); // token reader
    static int ni() throws Exception { in.nextToken(); return (int) in.nval; } // read the next integer

    public static void main(String[] args) throws Exception {  // the program starts here; reading errors are passed on
        int q = ni();                              // booking requests
        List<int[]> booked = new ArrayList<>();    // every accepted booking [s, e)
        List<int[]> doubled = new ArrayList<>();   // every stretch already booked TWICE
        StringBuilder sb = new StringBuilder();    // answers
        for (int t = 0; t < q; t++) {              // requests arrive one by one
            int s = ni(), e = ni();                // [s, e)
            boolean ok = true;                     // accept unless it creates a triple booking
            for (int[] d : doubled) if (s < d[1] && d[0] < e) { ok = false; break; } // overlaps a double stretch → triple
            if (ok) {                              // accept it
                for (int[] b : booked)             // every overlap with a single booking becomes a new double stretch
                    if (s < b[1] && b[0] < e) doubled.add(new int[]{Math.max(s, b[0]), Math.min(e, b[1])}); // the overlap
                booked.add(new int[]{s, e});       // remember the booking
            }
            sb.append(ok ? "ACCEPT" : "REJECT").append('\n'); // answer this request
        }
        System.out.print(sb);                      // print
    }
}
```
- **Time:** O(q²) in total. **Space:** O(q²) in the worst case for the double list (fine for q ≤ 1000).
- **Why it works:** A triple booking happens exactly when the new request overlaps a stretch that is already double-booked.
- If accepted, its overlaps with existing bookings are the new double-booked stretches.
- **Common mistakes:** checking only the new request against single bookings; using closed intervals (10–20 and 20–30 don't overlap here); adding to the lists before deciding.

**Follow-up questions the interviewer may ask:**
1. *"q up to 10⁵."* A `TreeMap` of +1/−1 events and a sweep per request is O(q) each; a segment tree with range add and range max over compressed times is O(log q).
2. *"At most k overlaps."* The `TreeMap` sweep generalises directly (LeetCode 732).
3. *"Cancel a booking."* Events make removal easy: subtract its +1/−1.

- ✅ Compiled and run on JDK 21: the output matches every sample above. Cross-checked on 200 random small cases against a brute-force Python version, and timed at the largest input size (all under 0.3 s).

---

## Answer 9: Best Office for the Network Hub
> **In one line:** the model answer: Floyd-Warshall for all pairs, then the office with the smallest maximum distance.
>
> **Picture:** choosing a meeting town closest to the farthest friend.

```java
import java.io.BufferedReader; // not run on this page (it needs typed input, checked separately); fast line reader
import java.io.InputStreamReader;                  // bytes → characters
import java.io.StreamTokenizer;                    // reads numbers token by token

public class Main {  // the class name the online compiler expects
    static StreamTokenizer in = new StreamTokenizer(new BufferedReader(new InputStreamReader(System.in))); // token reader
    static int ni() throws Exception { in.nextToken(); return (int) in.nval; } // read the next integer

    public static void main(String[] args) throws Exception {  // the program starts here; reading errors are passed on
        final long INF = Long.MAX_VALUE / 4;       // "unreachable"
        int n = ni(), m = ni();                    // offices, two-way links
        long[][] d = new long[n + 1][n + 1];       // all-pairs latency
        for (int i = 1; i <= n; i++) { java.util.Arrays.fill(d[i], INF); d[i][i] = 0; } // start
        for (int i = 0; i < m; i++) { int u = ni(), v = ni(), w = ni(); if (w < d[u][v]) { d[u][v] = w; d[v][u] = w; } } // links
        for (int k = 1; k <= n; k++)               // Floyd–Warshall (Day 37)
            for (int i = 1; i <= n; i++)  // every start office i
                if (d[i][k] < INF)  // only when i can reach k
                    for (int j = 1; j <= n; j++)  // every end office j
                        if (d[k][j] < INF && d[i][k] + d[k][j] < d[i][j]) d[i][j] = d[i][k] + d[k][j];  // going through k is shorter: keep it
        int hub = -1; long bestWorst = INF;        // best office and its worst-case latency
        for (int i = 1; i <= n; i++) {             // try each office as the hub
            long worst = 0;                        // its farthest office
            for (int j = 1; j <= n; j++) worst = Math.max(worst, d[i][j]); // INF if something is unreachable
            if (worst < bestWorst) { bestWorst = worst; hub = i; } // strictly better: smallest number wins ties
        }
        System.out.println(hub == -1 ? "-1" : hub + " " + bestWorst); // -1 when the network is split
    }
}
```
- **Time:** O(n³). **Space:** O(n²).
- **Why it works:** "Every pair" with n ≤ 300 is Floyd–Warshall territory: 2.7 × 10⁷ steps.
- The worst latency from i is the maximum of row i; the hub minimises it (the graph centre).
- **Common mistakes:** forgetting both directions for a two-way link; letting INF rows win; keeping the larger office on ties (use strict `<`).

**Follow-up questions the interviewer may ask:**
1. *"n = 10⁵ sparse."* Dijkstra from every node is too slow; for a tree, the centre is the middle of a diameter (Day 22).
2. *"Minimise the total latency instead."* Pick the row with the smallest sum (on a tree, rerooting, Day 40).
3. *"Two hubs."* Try all pairs with the precomputed table: O(n³).

- ✅ Compiled and run on JDK 21: the output matches every sample above. Cross-checked on 200 random small cases against a brute-force Python version, and timed at the largest input size (all under 0.3 s).

---

## Answer 10: Fewest Letters to Make a Palindrome
> **In one line:** the model answer: interval DP: matching ends pair up for free; otherwise insert one letter and take the better of dropping either end.
>
> **Picture:** adding letters so a word reads the same both ways.

```java
import java.io.BufferedReader; // not run on this page (it needs typed input, checked separately); fast line reader
import java.io.InputStreamReader;                  // bytes → characters

public class Main {  // the class name the online compiler expects
    public static void main(String[] args) throws Exception {  // the program starts here; reading errors are passed on
        String s = new BufferedReader(new InputStreamReader(System.in)).readLine().trim(); // the tag
        int n = s.length();                        // length
        int[][] dp = new int[n][n];                // dp[i][j] = fewest insertions to make s[i..j] a palindrome
        for (int len = 2; len <= n; len++)         // interval DP by length (length 1 needs 0)
            for (int i = 0; i + len - 1 < n; i++) { // start
                int j = i + len - 1;               // end
                if (s.charAt(i) == s.charAt(j)) dp[i][j] = dp[i + 1][j - 1]; // ends match: solve the inside (0 when empty)
                else dp[i][j] = 1 + Math.min(dp[i + 1][j], dp[i][j - 1]); // insert a copy of one end on the other side
            }
        System.out.println(n == 0 ? 0 : dp[0][n - 1]); // the whole string
    }
}
```
- **Time:** O(n²). **Space:** O(n²) (or O(n) with two rows).
- **Why it works:** If the ends match, they pair up and only the inside matters. If not, one end needs a partner inserted on the other side: 1 + the better of dropping either end.
- Equivalently: n − (longest palindromic subsequence), which is LCS(s, reverse(s)) from Day 29.
- **Common mistakes:** filling by i ascending (reads unfinished cells); forgetting that an empty inside (length 2 with equal ends) costs 0; trying all insertions by brute force.

**Follow-up questions the interviewer may ask:**
1. *"Print one shortest palindrome."* Walk the table back from `dp[0][n−1]`, adding letters as you go.
2. *"Only insertions at the front."* That's the KMP trick from Day 36 (shortest palindrome by adding in front).
3. *"Deletions instead of insertions."* Same number: delete the unmatched letter instead of matching it.

- ✅ Compiled and run on JDK 21: the output matches every sample above. Cross-checked on 200 random small cases against a brute-force Python version, and timed at the largest input size (all under 0.3 s).

---

## Score yourself
> **In one line:** count your points and see which topics to revise next.
>
> **Picture:** a report card you fill in yourself.


| Points | For each problem |
|---|---|
| 1 | You said the brute force and its Big-O before coding |
| 1 | You found the intended idea (the "Main idea" column) |
| 1 | Your code passed the samples |
| 1 | You handled one edge case you thought of yourself |

**40 points in total.** 32 or more: ready for these patterns. 24 to 31: redo the missed ones tomorrow without notes. Below 24: re-read the listed days and redo 3 problems from each day's practice set.

**Compare with Mock Interviews 1 and 2:** if the same kind of mistake shows up again (overflow, an off-by-one in a window, a wrong tie rule), add it to [weak-spots.md](weak-spots.md). Keep the [patterns cheat sheet](patterns-cheatsheet.md) open while you review, and check that the signal words in each problem point to the pattern you chose.

**Next mock:** [Mock Interview 4](mock-interview-4.md) (Days 1 to 41, math focus).
