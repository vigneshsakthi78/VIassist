# Day 23: Binary Search Trees (search, insert, delete, validate, floor/ceil, k-th, LCA) and `TreeMap` / `TreeSet`

## 1. Simple explanation
> **In one line:** a BST keeps everything smaller on the left and everything larger on the right, so each step halves the search.
>
> **Picture:** a "higher or lower" game built into the shape of the tree.

Day 22's binary tree puts values anywhere. A **binary search tree (BST)** adds one rule that makes it fast to search:

> For **every** node, all keys in its **left** subtree are **smaller**, and all keys in its **right** subtree are **bigger**.

**Child-level picture: the "guess my number" game.** I think of a number between 1 and 100. You guess 50. I say "smaller". You never look at 51 to 100 again. A BST is that game frozen into a tree: the root is your first guess, and each "smaller / bigger" answer sends you left or right. Every step throws away a whole subtree.

It is **binary search (Day 20) that can grow and shrink**. A sorted array gives O(log n) search but O(n) insert (you shift everything). A balanced BST gives O(log n) for search **and** insert **and** delete.

Where you meet BSTs in real work:
- `TreeMap` / `TreeSet` in Java (a self-balancing BST called a **red-black tree**).
- "Find the price slab for this amount", "which meeting is next", "the latest config version at or before time T": all are **floor / ceiling** questions.
- Database indexes are a cousin: the **B-tree** (many keys per node, very wide, very short).

## 2. Key definitions
> **In one line:** the words used in this note, each explained in plain English with a tiny example.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning |
|------|---------------|
| **BST property** | Left subtree keys < node key < right subtree keys, for **every** node (not just its children) |
| **Key** | The value the tree is sorted by (a map also stores a **value** next to each key) |
| **Inorder of a BST** | Left, node, right: always gives the keys in **sorted** order |
| **Min / max** | Leftmost node / rightmost node |
| **Successor** | The next bigger key: leftmost node of the right subtree (or an ancestor if there is no right subtree) |
| **Predecessor** | The next smaller key: rightmost node of the left subtree |
| **Floor(x)** | The biggest key **≤ x** |
| **Ceiling(x)** | The smallest key **≥ x** |
| **Lower(x) / Higher(x)** | Strictly **<** x / strictly **>** x |
| **LCA** | Lowest common ancestor: the deepest node that has both p and q below it (a node counts as its own ancestor) |
| **Balanced BST** | Height stays O(log n) no matter the insert order (AVL, red-black) |
| **Skewed BST** | Sorted inserts make every node have one child: a linked list, height n, everything O(n) |
| **Rotation** | A small local rearrangement of 3 nodes that keeps the BST order but changes the height; how balanced trees fix themselves |
| **Red-black tree** | A BST where every node is coloured red or black and a few colour rules keep the height ≤ 2·log₂(n+1). Used by `TreeMap` |
| **In-order successor** | The next larger key: the leftmost node of the right subtree (example: in 20, 30, 40, 50, the successor of 30 is 40) |
| **Floor / ceiling** | The largest key ≤ x / the smallest key ≥ x (example: keys {10, 20}: floor(15) = 10, ceiling(15) = 20) |

## 2a. More new words, in plain language
> **In one line:** the remaining new words in this note, each explained as if to a child.
>
> **Picture:** name tags on everyone at a party, so you can talk to anyone without asking "who is that?".

| Word | Plain meaning |
|---|---|
| Key | the value the tree sorts by (a number, a name, a time) |
| BST rule | everything on a node's left is smaller, everything on its right is bigger, at every node |
| Successor / predecessor | the next bigger key / the next smaller key in sorted order |
| Floor / ceiling | the biggest key ≤ x / the smallest key ≥ x |
| Lower / higher | the biggest key strictly < x / the smallest key strictly > x |
| Window (lo, hi) | the range a node's key must fall inside, passed down from all its ancestors |
| Skewed | every node has one child, so the tree is a slow linked list |
| Self-balancing | a tree that fixes its own shape after every change so it stays short (red-black, AVL) |
| Rotation | swapping a parent and child with three link changes to make the tree shorter, keeping the sorted order |
| Red-black tree | the self-balancing BST inside `TreeMap`; colours on nodes keep its height under 2·log₂(n + 1) |
| Comparator | an object that decides which of two things comes first (`compare(a, b)` < 0, = 0 or > 0) |
| Natural ordering | the order a class defines for itself with `compareTo` (numbers small to big, strings A to Z) |
| View | a window onto part of a collection, not a copy; changes go both ways |
| Order statistic | "the k-th smallest" or "my rank"; needs subtree sizes, which `TreeMap` does not store |
| Unboxing | Java turning an `Integer` object into an `int`; fails with `NullPointerException` on `null` |

## 3. Search, insert and delete (full code)
> **In one line:** walk left or right by comparing; delete a node with two children by replacing it with its in-order successor.
>
> **Picture:** a sorted filing cabinet: to remove a folder from the middle, move the next folder up into its slot.

```java
public class BstBasics {  // a plain (unbalanced) binary search tree
    static class Node {                          // one box of the BST
        int key;                                 // the value we sort by
        Node left, right;                        // smaller keys go left, bigger keys go right
        Node(int k) { key = k; }                 // a new node has no children
    }

    // SEARCH: at each node, one comparison tells us which half to throw away.
    static boolean contains(Node root, int x) {  // true if x is somewhere in the tree: O(h)
        Node cur = root;                         // start at the top
        while (cur != null) {                    // until we fall off the tree
            if (x == cur.key) return true;       // found it
            cur = (x < cur.key) ? cur.left : cur.right; // smaller: go left, bigger: go right
        }
        return false;                            // fell off: x is not in the tree
    }

    // INSERT (recursive): returns the (possibly new) root of this subtree.
    static Node insert(Node node, int x) {  // O(h); returns the subtree's root so the parent can re-link
        if (node == null) return new Node(x);    // empty spot found: the new key lives here
        if (x < node.key) node.left = insert(node.left, x);        // belongs on the left
        else if (x > node.key) node.right = insert(node.right, x); // belongs on the right
        return node;                             // x == key: duplicate, ignore it (set behaviour)
    }

    static Node minNode(Node node) {             // the smallest key: keep going left
        while (node.left != null) node = node.left; // leftmost node
        return node;  // x == key: duplicate, ignore it (set behaviour)
    }

    // DELETE: three cases. Returns the new root of this subtree.
    static Node delete(Node node, int x) {  // O(h); returns the new root of this subtree
        if (node == null) return null;           // x not found: nothing changes
        if (x < node.key) node.left = delete(node.left, x);        // it's on the left
        else if (x > node.key) node.right = delete(node.right, x); // it's on the right
        else {                                   // this is the node to remove
            if (node.left == null) return node.right;  // case 1 (leaf) and case 2 (only a right child)
            if (node.right == null) return node.left;  // case 2 (only a left child)
            Node succ = minNode(node.right);     // case 3: two children. Successor = smallest on the right
            node.key = succ.key;                 // copy the successor's key into this node
            node.right = delete(node.right, succ.key); // remove the successor (it has no left child)
        }
        return node;  // this subtree's (possibly changed) root
    }

    static void inorder(Node n, StringBuilder sb) { // left, node, right = SORTED order for a BST
        if (n == null) return;                   // empty subtree
        inorder(n.left, sb);                     // all smaller keys first
        sb.append(n.key).append(' ');            // then me
        inorder(n.right, sb);                    // then all bigger keys
    }

    static String show(Node root) {              // helper: inorder as text
        StringBuilder sb = new StringBuilder();  // collect the keys
        inorder(root, sb);                       // fill it
        return sb.toString().trim();             // drop the last space
    }

    public static void main(String[] args) {  // program starts here
        Node root = null;                        // empty tree
        for (int x : new int[]{50, 30, 70, 20, 40, 60, 80, 65}) root = insert(root, x); // build
        //            50
        //          /    \
        //        30      70
        //       /  \    /  \
        //      20  40  60   80
        //                \
        //                 65
        System.out.println(show(root));          // 20 30 40 50 60 65 70 80
        System.out.println(contains(root, 65) + " " + contains(root, 55)); // true false
        root = delete(root, 20);                 // case 1: a leaf
        System.out.println(show(root));          // 30 40 50 60 65 70 80
        root = delete(root, 60);                 // case 2: one child (65 moves up)
        System.out.println(show(root));          // 30 40 50 65 70 80
        root = delete(root, 50);                 // case 3: two children (successor 65 replaces 50)
        System.out.println(show(root) + " root=" + root.key); // 30 40 65 70 80 root=65
    }
}
```

**Search, step by step** (looking for 65): 50 → 65 is bigger, go right → 70 → smaller, go left → 60 → bigger, go right → 65 found. 4 comparisons for 8 keys.

**Insert** is a search that fails: when you fall off the tree, that empty spot is exactly where the new key belongs. New keys are always added as **leaves**.

**Delete has three cases** (the most-asked BST question):
| Case | Picture | What to do |
|------|---------|------------|
| 1. Leaf (no children) | delete 20 | Just cut it off: the parent's link becomes `null` |
| 2. One child | delete 60 (only child 65) | Let the child take its place: return the child to the parent |
| 3. Two children | delete 50 | Find the **successor** (smallest key in the right subtree: 65), copy its key into this node, then delete the successor from the right subtree. The successor has **no left child**, so that second delete is case 1 or 2 |

Why the successor works: it is bigger than everything on the left and smaller than everything else on the right, so it can sit at the top without breaking the rule. The **predecessor** (biggest on the left) works equally well.

**Why the recursive methods return a node:** `node.left = insert(node.left, x)` lets the call below **replace** the link (with a new node on insert, with a child or `null` on delete). No parent pointers, no "was I the left or the right child?" checks.

Complexity: search, insert and delete are all **O(h)**, where h is the height. Balanced: h ≈ log₂ n (20 for a million keys). Skewed: h = n.

**Dry run: insert 50, 30, 70, 20, 40, then delete 30**

| Step | Operation | Path taken | Tree afterwards (node: left, right) |
|---|---|---|---|
| 1 | insert 50 | (empty) | 50 |
| 2 | insert 30 | 30 < 50 → left | 50: 30, – |
| 3 | insert 70 | 70 > 50 → right | 50: 30, 70 |
| 4 | insert 20 | < 50 → left, < 30 → left | 30: 20, – |
| 5 | insert 40 | < 50 → left, > 30 → right | 30: 20, 40 |
| 6 | delete 30 (two children) | successor = the leftmost of the right subtree = 40 | copy 40 into the node, then delete the old 40 (a leaf) → 50: 40, 70; 40: 20, – |

## 4. Why balance matters (measured)
> **In one line:** a BST is O(log n) only while it stays bushy; sorted inserts turn it into an O(n) list.
>
> **Picture:** a phone tree that turned into one long chain of people calling each other one by one.

Insert the keys 0, 1, 2, ... in sorted order into the plain BST above and every node gets only a right child: a linked list. Measured on the box (JDK 21), inserting **50,000 sorted keys**:

| Structure | Time | Why |
|-----------|------|-----|
| Plain BST (iterative insert) | about **2,100 ms** | each insert walks the whole chain: 1 + 2 + ... + n ≈ 1.25 × 10⁹ steps |
| `TreeMap` | about **15 ms** | red-black tree stays about 16 levels tall |
| Plain BST (recursive insert) | **`StackOverflowError`** | one stack frame per level, 50,000 levels |

Real data is very often sorted: timestamps, auto-increment ids, order numbers. **Never use a hand-made, unbalanced BST in production**; use `TreeMap` / `TreeSet`. Write your own only to learn and for interviews.

**Bonus: building a balanced BST from a sorted array.** Make the middle element the root, then build the left half and the right half the same way. Height ≈ log₂ n, O(n) time.
```java
public class SortedToBst {  // builds a balanced BST from a sorted array
    static class Node { int key; Node left, right; Node(int k) { key = k; } } // one node

    static Node build(int[] a, int lo, int hi) { // keys a[lo..hi]
        if (lo > hi) return null;                 // nothing left: empty subtree
        int mid = lo + (hi - lo) / 2;             // middle element (overflow-safe, Day 20)
        Node n = new Node(a[mid]);                // it becomes the root of this part
        n.left = build(a, lo, mid - 1);           // smaller half on the left
        n.right = build(a, mid + 1, hi);          // bigger half on the right
        return n;  // this part's root
    }

    static int height(Node n) { return n == null ? 0 : 1 + Math.max(height(n.left), height(n.right)); } // levels

    public static void main(String[] args) {  // program starts here
        int[] a = new int[1_000_000];             // a million sorted keys
        for (int i = 0; i < a.length; i++) a[i] = i * 2; // 0, 2, 4, ...
        Node root = build(a, 0, a.length - 1);    // balanced tree
        System.out.println(root.key + " height=" + height(root)); // 999998 height=20
    }
}
```

## 5. Validate a BST (the classic trap)
> **In one line:** every node must sit inside the (low, high) window inherited from all its ancestors, not just beat its parent.
>
> **Picture:** a family rule passed down: "everyone in Grandma's left branch must be younger than Grandma", not just younger than their own parent.

Checking only "left child < me < right child" is **wrong**: a node deep in the right subtree must also be bigger than the root.
```java
public class ValidateBst {  // the wrong check and the right check
    static class Node { int key; Node left, right; Node(int k) { key = k; } } // one node

    // WRONG: only checks each node against its own children.
    static boolean naive(Node n) {  // compares each node with its own children only
        if (n == null) return true;                                  // empty is fine
        if (n.left != null && n.left.key >= n.key) return false;     // left child must be smaller
        if (n.right != null && n.right.key <= n.key) return false;   // right child must be bigger
        return naive(n.left) && naive(n.right);                      // check below
    }

    // RIGHT: every node must sit inside an allowed range (lo, hi) inherited from ALL ancestors.
    static boolean valid(Node n, long lo, long hi) {  // the window (lo, hi) comes from all ancestors
        if (n == null) return true;                                  // empty subtree is valid
        if (n.key <= lo || n.key >= hi) return false;                // outside the window: broken
        return valid(n.left, lo, n.key)                              // left side: must be < me
            && valid(n.right, n.key, hi);                            // right side: must be > me
    }

    public static void main(String[] args) {  // program starts here
        //      10
        //     /  \
        //    5    15
        //        /  \
        //       6    20      <- 6 is bigger than its parent? no, smaller than 15: fine locally
        Node root = new Node(10);                                    // root
        root.left = new Node(5);                                     // ok
        root.right = new Node(15);                                   // ok
        root.right.left = new Node(6);                               // 6 < 15 locally fine, but 6 < 10!
        root.right.right = new Node(20);                             // ok
        System.out.println(naive(root));                             // true  (wrong answer)
        System.out.println(valid(root, Long.MIN_VALUE, Long.MAX_VALUE)); // false (correct)
        Node one = new Node(Integer.MAX_VALUE);                      // a single node holding the biggest int
        System.out.println(valid(one, Long.MIN_VALUE, Long.MAX_VALUE));  // true: long bounds avoid the edge bug
    }
}
```

- **Range method:** pass down the window `(lo, hi)` that the node must fit in. Going left shrinks `hi` to the node's key; going right raises `lo`. O(n) time, O(h) stack.
- **Inorder method:** do an inorder walk and check that every key is **strictly bigger** than the previous one. Also O(n).
- Use `long` bounds (or `Integer` with `null` meaning "no bound"). With `int` bounds `Integer.MIN_VALUE` / `MAX_VALUE`, a tree holding the value `Integer.MAX_VALUE` is wrongly rejected.
- Duplicates: decide the rule first. Our BST stores each key once, so "equal" is invalid (`<=` / `>=` checks).

**Dry run: why "check the children only" fails** (tree: 10 → left 5, right 15; 15 → left **6**, right 20)

| Node | Local check (children only) | Window check (low, high) |
|---|---|---|
| 10 | 5 < 10 < 15 ✓ | (−∞, +∞) ✓ |
| 5 | leaf ✓ | (−∞, 10) ✓ |
| 15 | 6 < 15 < 20 ✓ | (10, +∞) ✓ |
| 6 | leaf ✓ | (10, 15): **6 is not > 10 ✗** |
| Verdict | "valid" (wrong) | **invalid** (right) |

## 6. Floor, ceiling, k-th smallest and LCA
> **In one line:** floor and ceiling remember the best candidate while walking down; the k-th smallest is the k-th in-order visit.
>
> **Picture:** looking for the closest bus stop before (floor) or after (ceiling) your house on a sorted route.

```java
import java.util.ArrayDeque;                     // our own stack for kth smallest

public class FloorCeilKth {  // floor, ceiling, k-th smallest and LCA
    static class Node { int key; Node left, right; Node(int k) { key = k; } } // one node

    static Node insert(Node n, int x) {          // standard BST insert
        if (n == null) return new Node(x);       // empty spot
        if (x < n.key) n.left = insert(n.left, x); else if (x > n.key) n.right = insert(n.right, x); // go down
        return n;  // this subtree's root
    }

    // FLOOR: the biggest key <= x, or null.
    static Integer floor(Node n, int x) {  // O(h)
        Integer best = null;                     // nothing found yet
        while (n != null) {  // walk down until we fall off
            if (n.key == x) return x;            // exact match is the best possible
            if (n.key < x) { best = n.key; n = n.right; } // a candidate; maybe a bigger one is on the right
            else n = n.left;                     // too big: answer must be on the left
        }
        return best;  // the last remembered candidate (or null)
    }

    // CEIL: the smallest key >= x, or null. Mirror image of floor.
    static Integer ceil(Node n, int x) {  // O(h)
        Integer best = null;                     // nothing found yet
        while (n != null) {  // walk down until we fall off
            if (n.key == x) return x;            // exact match
            if (n.key > x) { best = n.key; n = n.left; }  // a candidate; maybe a smaller one is on the left
            else n = n.right;                    // too small: go right
        }
        return best;  // the last remembered candidate (or null)
    }

    // K-TH SMALLEST: inorder visits keys in sorted order; stop at the k-th visit.
    static int kthSmallest(Node root, int k) {  // O(h + k) time, O(h) stack
        ArrayDeque<Node> st = new ArrayDeque<>(); // our own stack (no recursion)
        Node cur = root;                         // where we stand
        while (cur != null || !st.isEmpty()) {  // more to slide down, or nodes waiting
            while (cur != null) { st.push(cur); cur = cur.left; } // slide left
            cur = st.pop();                      // next smallest key
            if (--k == 0) return cur.key;        // this is the k-th one
            cur = cur.right;                     // continue with the bigger keys
        }
        return -1;                               // k > size
    }

    // LCA in a BST: the first node where p and q split to different sides.
    static Node lca(Node n, int p, int q) {  // O(h) time, O(1) space
        while (n != null) {  // walk down from the root
            if (p < n.key && q < n.key) n = n.left;       // both smaller: go left
            else if (p > n.key && q > n.key) n = n.right; // both bigger: go right
            else return n;                       // they split here (or one of them IS this node)
        }
        return null;                             // empty tree
    }

    public static void main(String[] args) {  // program starts here
        Node root = null;                        // empty tree
        for (int x : new int[]{50, 30, 70, 20, 40, 60, 80}) root = insert(root, x); // build
        System.out.println(floor(root, 45) + " " + ceil(root, 45));  // 40 50
        System.out.println(floor(root, 70) + " " + ceil(root, 85));  // 70 null
        System.out.println(floor(root, 10));     // null: nothing is <= 10
        System.out.println(kthSmallest(root, 3)); // 40  (20, 30, 40)
        System.out.println(lca(root, 20, 40).key + " " + lca(root, 20, 60).key + " " + lca(root, 60, 70).key); // 30 50 70
    }
}
```

**Floor in plain words:** "if this key is small enough, remember it and try to find a bigger one on the right; if it is too big, go left." The last remembered key is the answer. Ceiling is the mirror image. Both are O(h).

**K-th smallest:** inorder is sorted, so the k-th node popped is the answer. O(h + k) time, O(h) space. If you need it **many** times on a changing tree, store the **subtree size** in each node: at a node with `leftSize` keys on the left, `k == leftSize + 1` means "this node", `k <= leftSize` means go left, otherwise go right with `k − leftSize − 1`. That is O(h) per query (an "order-statistic tree").

**LCA in a BST:** start at the root. Both keys smaller: go left. Both bigger: go right. Otherwise they **split** here (or one of them is this node), so this is the LCA. O(h) time, O(1) space. For a general binary tree (no ordering) you need the Day 22 style DFS that returns "found p / q below me", O(n).

## 7. How it works inside: `TreeMap` and `TreeSet`
> **In one line:** `TreeMap` is a red-black tree: a BST that recolours and rotates to keep its height within 2 log n.
>
> **Picture:** a self-levelling shelf that re-balances itself every time you add a book.

`TreeMap<K, V>` is a **red-black tree**. Each entry is a node:
```java
static final class Entry<K,V> {   // simplified from the JDK source
    K key;                        // what we sort by
    V value;                      // what we store
    Entry<K,V> left, right;       // smaller / bigger subtrees
    Entry<K,V> parent;            // TreeMap keeps parent links (needed for successor and fix-ups)
    boolean color = BLACK;        // red or black
}
```
That is about **40 bytes per entry** (header + 5 references + boolean, with compressed references), plus the key and value objects. A `HashMap` node is about 32 bytes.

**The red-black rules (high level, enough for interviews):**
1. Every node is red or black; the root is black.
2. A red node never has a red child.
3. Every path from a node down to a `null` has the **same number of black nodes**.

Together these mean the longest path is at most twice the shortest, so **height ≤ 2·log₂(n + 1)**: at most about 40 levels for a million keys (usually close to 20). After each insert or delete, `fixAfterInsertion` / `fixAfterDeletion` recolour nodes and do at most **2 rotations (insert) or 3 (delete)**, walking up at most O(log n) levels. You do not need to code a red-black tree in interviews; you need to say *what* it guarantees and *why* `TreeMap` is O(log n).

**A rotation** (left rotation at x), the only "move" balancing ever makes:
```
    x                y
   / \              / \
  a   y     →      x   c
     / \          / \
    b   c        a   b
```
Order is still a < x < b < y < c, but y moved up one level. O(1): three links change.

**`get(key)`** is the search loop from section 3, using `compareTo` (or your `Comparator`):
```java
// simplified getEntry: O(log n) comparisons
Entry<K,V> p = root;                                   // start at the top
while (p != null) {  // until we fall off the tree
    int cmp = ((Comparable<K>) key).compareTo(p.key);  // or comparator.compare(key, p.key)
    if (cmp < 0) p = p.left;                           // go left
    else if (cmp > 0) p = p.right;                     // go right
    else return p;                                     // found
}
return null;                                           // not there
```
It **never calls `equals` or `hashCode`**. Two keys are "the same" when `compare` returns 0. That is why the `CASE_INSENSITIVE_ORDER` `TreeSet` in the demo below treats "bob" and "BOB" as one element.

**`put(key, value)`:** the same walk. If `cmp == 0` somewhere, it replaces the value (the old value is returned). Otherwise it hangs a new **red** leaf where it fell off, then runs `fixAfterInsertion`. O(log n).

**`remove(key)`:** find the entry; if it has two children, copy the **successor** into it (exactly section 3's case 3), unlink the node, then `fixAfterDeletion`. O(log n).

**`floorKey` / `ceilingKey` / `lowerKey` / `higherKey`:** the floor and ceiling loops from section 6 (the JDK version climbs back up through `parent` links instead of remembering `best`, same result). O(log n). They return `null` when there is no answer, so `int t = map.floorKey(x);` throws `NullPointerException` on unboxing when nothing is small enough.

**`firstKey` / `lastKey`:** walk all the way left / right: O(log n). `pollFirstEntry` removes it too.

**`headMap(k)`, `tailMap(k)`, `subMap(a, b)`:** these do **not** copy anything. They return a **view**: a small object holding the original map plus the bounds. Creating one is O(1); reading through it costs O(log n) to find the start plus O(1) per entry you visit. Writes through the view change the real map (the demo's `headMap(600).clear()`), and putting a key outside the bounds throws `IllegalArgumentException`. Careful: `view.size()` is **O(k)**, because the view counts its entries by walking them.

**Iteration** (`for (var e : map.entrySet())`) goes in sorted order using `successor(e)`: if `e` has a right child, go to the leftmost node of that subtree; otherwise climb up until you come from a left child. Each step can be O(log n), but a full walk touches every link twice: **O(n) total**.

**`TreeSet<E>`** is just a `TreeMap<E, Object>` where every value is the same dummy object `PRESENT`. `add(x)` is `map.put(x, PRESENT) == null`.

**Null keys:** natural ordering calls `key.compareTo(...)`, so `put(null, v)` throws `NullPointerException`. Null **values** are fine.

**Thread safety:** none. For a concurrent sorted map use `ConcurrentSkipListMap` (a skip list, also O(log n)).
```java
import java.util.Map;                            // the Map.Entry type
import java.util.TreeMap;                        // sorted map (red-black tree)
import java.util.TreeSet;                        // sorted set (a TreeMap underneath)

public class TreeMapDemo {  // the main TreeMap and TreeSet calls
    public static void main(String[] args) {  // program starts here
        TreeMap<Integer, String> slots = new TreeMap<>(); // start minute -> meeting name, kept sorted by key
        slots.put(540, "standup");               // 9:00
        slots.put(600, "design review");         // 10:00
        slots.put(780, "1:1");                   // 13:00
        slots.put(900, "demo");                  // 15:00
        System.out.println(slots);               // {540=standup, 600=design review, 780=1:1, 900=demo}
        System.out.println(slots.floorKey(700)); // 600: latest meeting starting at or before 11:40
        System.out.println(slots.ceilingKey(700)); // 780: next meeting at or after 11:40
        System.out.println(slots.lowerKey(600) + " " + slots.higherKey(600)); // 540 780 (strictly < and >)
        System.out.println(slots.firstKey() + " " + slots.lastKey()); // 540 900
        System.out.println(slots.headMap(780));  // {540=standup, 600=design review}  keys < 780
        System.out.println(slots.tailMap(780));  // {780=1:1, 900=demo}              keys >= 780
        System.out.println(slots.subMap(600, 900)); // {600=design review, 780=1:1}   600 <= key < 900
        Map.Entry<Integer, String> e = slots.floorEntry(899); // key and value together
        System.out.println(e.getKey() + "=" + e.getValue()); // 780=1:1
        slots.headMap(600).clear();              // views are LIVE: clearing the view removes from slots
        System.out.println(slots);               // {600=design review, 780=1:1, 900=demo}
        System.out.println(slots.floorKey(100)); // null: nothing that early (unboxing this into int would throw)

        TreeSet<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER); // order decided by the comparator
        names.add("bob"); names.add("Alice"); names.add("BOB"); // "BOB" counts as a duplicate of "bob"
        System.out.println(names + " " + names.size()); // [Alice, bob] 2
        System.out.println(names.descendingSet()); // [bob, Alice]
        System.out.println(names.pollFirst() + " " + names); // Alice [bob]
    }
}
```

**Simple equivalent of `floorKey` on a sorted array** (when the data never changes, this is all you need, Day 20): `Arrays.binarySearch` to find the position, or a "last index with `a[i] <= x`" binary search. O(log n) time, O(1) space, and much more cache-friendly than a tree.

## 8. `HashMap` vs `TreeMap` vs sorted array
> **In one line:** HashMap for plain lookups, TreeMap for order and range queries, a sorted array for static data.
>
> **Picture:** a coat check, a sorted bookshelf, and a printed phone book.

| Need | Best choice | Cost |
|------|-------------|------|
| Exact lookup only, no order | `HashMap` | O(1) average |
| Keys in sorted order, plus floor / ceiling / range | `TreeMap` | O(log n) everything |
| Keep insertion order | `LinkedHashMap` | O(1) average |
| Data loaded once, never changes, floor / range queries | sorted array + binary search | O(log n), least memory |
| Sorted and shared between threads | `ConcurrentSkipListMap` | O(log n) |
| Only "give me the smallest" repeatedly | `PriorityQueue` (Day 24) | O(log n) add/poll, O(1) peek |

## 9. Complexity summary
> **In one line:** how much time and memory each binary search trees operation costs as the input grows.
>
> **Picture:** a price list: before you buy (choose an approach), check what it costs for 10, 1,000 and 1,000,000 items.

| Operation | Balanced BST / `TreeMap` | Skewed plain BST |
|-----------|--------------------------|------------------|
| search / get / containsKey | O(log n) | O(n) |
| insert / put | O(log n) | O(n) |
| delete / remove | O(log n) | O(n) |
| min / max (`firstKey` / `lastKey`) | O(log n) | O(n) |
| floor / ceiling / lower / higher | O(log n) | O(n) |
| k-th smallest (plain) | O(log n + k) | O(n) |
| k-th smallest (with subtree sizes) | O(log n) | O(n) |
| LCA of two keys | O(log n) | O(n) |
| validate | O(n) | O(n) |
| inorder / iterate all | O(n) | O(n) |
| `headMap` / `subMap` creation | O(1) (a view) | |
| space | O(n) nodes, O(h) stack for recursion | |

## 10. Common mistakes
> **In one line:** the bugs people really make with binary search trees, and the one-line fix for each.
>
> **Picture:** a list of the potholes on a road you drive every day: once you know where they are, you steer around them.

1. **Validating with children only.** Use the `(lo, hi)` window or an inorder "strictly increasing" check (section 5).
2. **`int` bounds in validation.** A node holding `Integer.MAX_VALUE` fails `key < Integer.MAX_VALUE`. Use `long` or nullable bounds.
3. **Forgetting to re-link in recursive insert/delete.** `insert(node.left, x);` without `node.left = ...` loses the new node.
4. **Delete case 3 done half-way.** Copying the successor's key but not deleting the successor leaves the key in the tree twice.
5. **Assuming O(log n) for a hand-made BST.** Sorted input makes it a list (section 4: 2 seconds and a `StackOverflowError` for 50,000 keys).
6. **Unboxing a `null` from `floorKey` / `ceilingKey` / `get`.** `int x = map.floorKey(k)` throws `NullPointerException` when there is no floor. Use `Integer` and check.
7. **A comparator that disagrees with `equals`.** `TreeSet` uses only `compare`. A comparator that compares only the name drops two different employees with the same name.
8. **Comparator by subtraction** (`a - b`) overflows for big or negative values. Use `Integer.compare(a, b)` (weak spot 23).
9. **Changing a key's fields after inserting it.** The tree doesn't re-sort itself, so lookups go the wrong way and the entry is "lost". Keys must be immutable.
10. **Expecting `subMap` to be a copy.** It is a live view; clearing it clears the original. Wrap it in `new TreeMap<>(view)` for a copy.
11. **`headMap(k)` vs `headMap(k, true)`.** The default is **exclusive** of k; `tailMap(k)` is **inclusive**. Use the boolean versions when it matters.

### Every-corner checklist (run through it before you say "done")
- **Duplicates policy:** decide on "no duplicates", "duplicates go right", or "store a count". `TreeSet` simply ignores a duplicate `add` (it returns `false`), and `TreeMap.put` replaces the value.
- **Empty tree and missing keys:** search returns `null`. Deleting a missing key is a no-op. `TreeMap.firstKey()` on an empty map throws `NoSuchElementException`, while `firstEntry()` returns `null`.
- **No floor or ceiling:** `floorKey(5)` with keys {10, 20} is `null`. `lowerKey(10)` is strictly smaller (so it is `null` there), while `floorKey(10)` is 10 itself.
- **Deleting the root**, and deleting a node with one child, must re-link the parent (or return the new root).
- **Validation with extreme values:** nodes holding `Integer.MIN_VALUE` or `Integer.MAX_VALUE` break `int` sentinel bounds. Use `long` bounds or `null` for "no bound". Equal values usually make a BST invalid (strictly increasing order).
- **k out of range:** the k-th smallest with k < 1 or k > size must be handled (throw, or return `null`).
- **LCA in a BST:** works by comparing values only when **both** nodes are known to be in the tree. Otherwise, check that they exist first.
- **Non-comparable keys:** a `TreeSet` or `TreeMap` of objects without `Comparable` (and without a comparator) throws `ClassCastException` on the **first** `add`.
- **Skewed trees:** recursion depth equals the height, so a hand-made BST fed sorted data can be 10⁵ deep. Use iterative search and insert, or a balanced tree (`TreeMap`).

### More corners (checked in the runnable sections below)
- **Floor versus lower:** `floorKey(x)` may return x itself, `lowerKey(x)` never does. The same holds for `ceilingKey` and `higherKey` (12c checks all four on 20,000 random operations).
- **A failed search shows the insert spot:** the place where the search falls off is where the new leaf goes (12b, trace 1).
- **Delete with two children** moves the successor's key up and then deletes the successor, which has no left child, so the second delete is always the easy case (12b, trace 2).
- **Shuffled input is better but not balanced:** 2000 shuffled keys gave 25 levels, compared with 11 for a perfect tree and 2000 for sorted input (12b, trace 6). Only a self-balancing tree guarantees O(log n).
- **Views enforce their range:** putting a key outside a `headMap`/`subMap` view throws `IllegalArgumentException` (12c).
- **`put` on an existing key** replaces the value and returns the old one; the key object already in the map stays.

## 11. Interview questions with answers
> **In one line:** short questions an interviewer asks about binary search trees, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **What is the BST property?** For every node, all keys in the left subtree are smaller and all keys in the right subtree are bigger.
2. **Why is the inorder traversal of a BST sorted?** Inorder visits everything on the left (all smaller), then the node, then everything on the right (all bigger), and this holds at every level.
3. **Time complexity of search in a BST?** O(h). O(log n) if balanced, O(n) if skewed (sorted inserts).
4. **Explain the three cases of BST deletion.** Leaf: remove it. One child: replace the node with its child. Two children: copy the in-order successor (leftmost in the right subtree) into it, then delete the successor, which has at most one child.
5. **How do you validate a BST?** Pass a `(lo, hi)` range down, or check that the inorder walk is strictly increasing. Checking only parent–child pairs is wrong.
6. **How do you find the k-th smallest element?** Iterative inorder and stop at the k-th pop: O(h + k). For many queries, store subtree sizes: O(h).
7. **LCA in a BST?** Walk from the root: both smaller go left, both bigger go right, otherwise the current node. O(h), O(1) space.
8. **What data structure is `TreeMap`?** A red-black tree, a self-balancing BST with height ≤ 2·log₂(n+1), so get/put/remove/floorKey are O(log n).
9. **`HashMap` vs `TreeMap`?** HashMap: O(1) average, no order, uses `hashCode`/`equals`, allows one null key. TreeMap: O(log n), sorted, range and floor/ceiling queries, uses `compareTo`/`Comparator`, no null keys with natural ordering.
10. **What does `floorKey` return when nothing qualifies?** `null`.
11. **Is `headMap` a copy?** No, a live view, O(1) to create; changes go both ways.
12. **How does `TreeSet` decide two elements are duplicates?** `compare(a, b) == 0`. It never calls `equals`.
13. **What is a rotation?** A constant-time re-linking of a node with its child that keeps the in-order sequence but changes the heights; balanced trees use it to stay short.
14. **AVL vs red-black?** Both O(log n). AVL is more strictly balanced (faster lookups, more rotations on updates); red-black does fewer rotations, so updates are cheaper. Java's `TreeMap` and `HashMap`'s tree bins use red-black.
15. **How do you build a balanced BST from a sorted array?** Middle element as the root, recurse on both halves. O(n) time, height ≈ log₂ n.

16. **What is the difference between `floorKey` and `lowerKey`?** `floorKey(x)` is the biggest key ≤ x (x itself if present); `lowerKey(x)` is the biggest key strictly < x. Both return `null` when nothing qualifies.
17. **How do you find the in-order successor of a node in a BST?** If it has a right child, take the leftmost node of the right subtree. Otherwise, walk from the root: every time you go left, remember that node; the last remembered one is the successor. O(h).
18. **Why do shuffled inserts give a short tree, and why is that not enough?** Random order makes the expected height about 2 to 3 times log₂ n, but an unlucky or adversarial order (sorted data, which is common) gives height n. Self-balancing trees guarantee the bound for every order.
19. **How would you find all keys between a and b in a BST?** Walk down, skipping subtrees that are entirely below a or above b, and visit the rest in order. O(h + k) for k results. With `TreeMap`, `subMap(a, true, b, true)`.

## 12. Scenario-based questions
> **In one line:** real work situations where binary search trees decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **A pricing service has tax slabs: 0–2.5 lakh 0%, 2.5–5 lakh 5%, 5–10 lakh 20%, above 30%. Given an income, find its slab quickly. Slabs change a few times a year.**
   Store slab start → rate in a `TreeMap` and call `floorEntry(income)`: O(log n). Because the slabs almost never change, a sorted array + binary search works equally well and uses less memory.
2. **A config service keeps every version of a setting with its timestamp. "What was the value at 14:32 yesterday?"**
   `TreeMap<Long, String>` from timestamp to value per key; answer with `floorEntry(time)`. This is LeetCode 981, "Time Based Key-Value Store". If writes always arrive in time order, a per-key `ArrayList` plus binary search is cheaper.
3. **A meeting-room booking API must reject overlapping bookings. Bookings arrive in any order.**
   `TreeMap<start, end>`. For a new `[s, e)`: the booking before it is `floorEntry(s)` (it overlaps if its end > s), and the one after is `ceilingEntry(s)` (it overlaps if its start < e). Two O(log n) lookups per request instead of scanning every booking.
4. **A teammate wrote a custom BST to index orders by order id, and it got slower and slower in production, then crashed with `StackOverflowError`. Why?**
   Order ids are auto-increment, so they arrive **sorted**: the tree became a linked list (O(n) per insert, n stack frames for recursion). Replace it with `TreeMap` (balanced) or, if only exact lookups are needed, `HashMap`.
5. **A leaderboard shows "players ranked just above and below me" and changes constantly.**
   `TreeMap<score, Set<player>>` (or a `TreeSet` of `(score, playerId)` with a comparator on both fields, so equal scores are not merged). `higherKey(myScore)` / `lowerKey(myScore)` find the neighbours in O(log n). For "what is my rank?" you need subtree sizes (an order-statistic tree), or a Fenwick tree / Redis sorted set in practice.
6. **A rate limiter keeps request timestamps per user and must drop entries older than 60 seconds.**
   `TreeMap<Long, Integer>` (timestamp → count): `map.headMap(now - 60_000).clear()` removes all old entries using the live view, in O(log n + removed). If timestamps always arrive in order, an `ArrayDeque` (Day 17) is simpler and O(1).
7. **A team stores `Employee` objects in a `TreeSet` sorted by name, and some employees "disappear".**
   Two employees with the same name compare as 0, so the set keeps only one. Add a tie-breaker: `Comparator.comparing(Employee::name).thenComparing(Employee::id)`.
8. **A monitoring service must report the 99th-percentile latency of all requests so far, updated continuously. Someone proposes a `TreeMap<latency, count>`.**
   A `TreeMap` keeps the latencies sorted but has **no rank lookup**: finding the 99th percentile means walking entries, O(n). Better options: a Fenwick tree over bucketed latencies (Day 34) for O(log n) "k-th smallest", two heaps for one fixed percentile (Day 24), or fixed histogram buckets (what production tools like HdrHistogram do). The lesson: sorted order is not the same as order statistics.

9. **A shipping service maps weight limits to prices (up to 1 kg: ₹50, up to 5 kg: ₹120, up to 20 kg: ₹300). For a parcel of 3.2 kg, which call finds the price?**
   Store limit → price in a `TreeMap` and call `ceilingEntry(weight)`: the smallest limit at or above the weight (5 kg, ₹120). A `null` result means the parcel is heavier than every limit, so reject it rather than unboxing the `null`.
10. **A tester reports that a "users sorted by signup time" page lists two users who signed up in the same millisecond as one. The code uses `TreeMap<Long, User>`. Fix?**
   Equal keys replace each other. Use `TreeMap<Long, List<User>>` or sort by `(time, userId)` with a comparator that breaks ties, so each user is a different key.
11. **Someone sorts orders in a `TreeSet` with `(a, b) -> a.amount - b.amount`, and very large refunds appear in the wrong place. Why?**
   Subtracting two `int`s can overflow and flip the sign (12c shows `2,000,000,000 − (−2,000,000,000)` becoming negative). Use `Comparator.comparingInt(o -> o.amount)` or `Integer.compare`.
12. **A cache of price buckets is read by many threads while a background job updates it. The team uses a plain `TreeMap` and sees occasional wrong answers and an infinite loop. What do you suggest?**
   `TreeMap` is not thread-safe: a write during a rotation can leave other threads walking broken links. Use `ConcurrentSkipListMap` (sorted, O(log n), safe for concurrent reads and writes), or build a new map and swap a `volatile` reference to it when updates are rare.

## 12b. Step-by-step traces you can run (verified on JDK 21)
> **In one line:** seven small traces that print every decision of search, delete, floor, ceiling, validation, k-th smallest, balance and a rotation.
>
> **Picture:** following a marble down a pegboard where every peg says go left or go right.

The program runs each BST operation from this note on small trees and prints every decision. Trees are printed as `node(left,right)`, with `-` for a missing child.

| Trace | What it shows | What to look for |
|---|---|---|
| 1 | Search 65 and 55 | each comparison throws half the tree away; a failed search ends at the insert spot |
| 2 | The three delete cases | the leaf vanishes, the one child moves up, the successor replaces the two-child node |
| 3 | Floor and ceiling of 45 | `best` changes only when a key is on the correct side of 45 |
| 4 | The validation trap | 6 passes its parent 15 but breaks the window (10, 15) |
| 5 | k-th smallest | the inorder stops after k pops |
| 6 | Heights after 2000 inserts | sorted input makes a 2000-level chain |
| 7 | A left rotation | the tree gets shorter, the inorder does not change |

```java
import java.util.*;                                            // ArrayDeque, Random, TreeMap

public class Day23Trace {                                      // prints BST operations step by step
    static class Node { int key; Node left, right; Node(int k) { key = k; } } // one node
    static Node insert(Node n, int x) { if (n == null) return new Node(x); if (x < n.key) n.left = insert(n.left, x); else if (x > n.key) n.right = insert(n.right, x); return n; } // section 3
    static Node insertIter(Node root, int x) { Node nn = new Node(x); if (root == null) return nn; Node c = root; while (true) { if (x < c.key) { if (c.left == null) { c.left = nn; break; } c = c.left; } else if (x > c.key) { if (c.right == null) { c.right = nn; break; } c = c.right; } else break; } return root; } // no recursion
    static Node delete(Node n, int x) { if (n == null) return null; if (x < n.key) n.left = delete(n.left, x); else if (x > n.key) n.right = delete(n.right, x); else { if (n.left == null) return n.right; if (n.right == null) return n.left; Node s = n.right; while (s.left != null) s = s.left; n.key = s.key; n.right = delete(n.right, s.key); } return n; } // section 3
    static String shape(Node n) { return n == null ? "-" : (n.left == null && n.right == null ? "" + n.key : n.key + "(" + shape(n.left) + "," + shape(n.right) + ")"); } // node(left,right)
    static int height(Node n) { int h = 0; ArrayDeque<Node> q = new ArrayDeque<>(); if (n != null) q.offer(n); while (!q.isEmpty()) { h++; for (int s = q.size(); s > 0; s--) { Node c = q.poll(); if (c.left != null) q.offer(c.left); if (c.right != null) q.offer(c.right); } } return h; } // BFS levels
    static boolean valid(Node n, long lo, long hi, String pad) { // the window check, printing each window
        if (n == null) return true;                            // empty is fine
        boolean ok = lo < n.key && n.key < hi;                 // inside the window?
        System.out.println(pad + n.key + " must be in (" + (lo == Long.MIN_VALUE ? "-inf" : lo) + ", " + (hi == Long.MAX_VALUE ? "+inf" : hi) + "): " + (ok ? "ok" : "BROKEN")); // the step
        return ok && valid(n.left, lo, n.key, pad + "  ") && valid(n.right, n.key, hi, pad + "  "); // children get narrower windows
    }
    public static void main(String[] args) {                   // runs the traces
        Node root = null; for (int x : new int[]{50, 30, 70, 20, 40, 60, 80, 65}) root = insert(root, x); // the section 3 tree
        System.out.println("Trace 1: the tree " + shape(root)); // header
        for (int x : new int[]{65, 55}) { StringBuilder p = new StringBuilder(); Node c = root; while (c != null && c.key != x) { p.append(c.key).append(x < c.key ? " L-> " : " R-> "); c = x < c.key ? c.left : c.right; } System.out.println("  search " + x + ": " + p + (c == null ? "fell off: not found, insert would go here" : "found " + x)); } // path
        System.out.println("Trace 2: the three delete cases"); // header
        root = delete(root, 20); System.out.println("  delete 20 (leaf):         " + shape(root)); // case 1
        root = delete(root, 60); System.out.println("  delete 60 (one child 65): " + shape(root)); // case 2
        root = delete(root, 50); System.out.println("  delete 50 (two children): " + shape(root) + "   successor 65 moved up"); // case 3
        System.out.println("Trace 3: floor and ceiling of 45 in 50(30(20,40),70(60,80))"); // header
        Node t = null; for (int x : new int[]{50, 30, 70, 20, 40, 60, 80}) t = insert(t, x); // the section 6 tree
        Integer best = null; Node c = t; while (c != null) { if (c.key <= 45) { best = c.key; System.out.println("  floor: at " + c.key + ", small enough: best = " + best + ", go right"); c = c.right; } else { System.out.println("  floor: at " + c.key + ", too big, go left"); c = c.left; } } System.out.println("  floor(45) = " + best); // floor walk
        best = null; c = t; while (c != null) { if (c.key >= 45) { best = c.key; System.out.println("  ceiling: at " + c.key + ", big enough: best = " + best + ", go left"); c = c.left; } else { System.out.println("  ceiling: at " + c.key + ", too small, go right"); c = c.right; } } System.out.println("  ceiling(45) = " + best); // ceiling walk
        System.out.println("Trace 4: the validation trap 10(5,15(6,20))"); // header
        Node bad = new Node(10); bad.left = new Node(5); bad.right = new Node(15); bad.right.left = new Node(6); bad.right.right = new Node(20); // 6 is in the wrong place
        System.out.println("  valid = " + valid(bad, Long.MIN_VALUE, Long.MAX_VALUE, "  ")); // false
        System.out.println("Trace 5: k-th smallest, k = 3"); // header
        ArrayDeque<Node> st = new ArrayDeque<>(); c = t; int k = 3; // inorder with a stack
        while (c != null || !st.isEmpty()) { while (c != null) { st.push(c); c = c.left; } c = st.pop(); k--; System.out.println("  pop " + c.key + ", k left " + k); if (k == 0) { System.out.println("  answer " + c.key); break; } c = c.right; } // stop at k
        System.out.println("Trace 6: height after inserting 2000 keys"); // header
        Node sorted = null; for (int i = 0; i < 2000; i++) sorted = insertIter(sorted, i); // 0, 1, 2, ...
        List<Integer> keys = new ArrayList<>(); for (int i = 0; i < 2000; i++) keys.add(i); Collections.shuffle(keys, new Random(23)); Node shuffled = null; for (int x : keys) shuffled = insertIter(shuffled, x); // random order
        System.out.println("  sorted order: " + height(sorted) + " levels;  shuffled order: " + height(shuffled) + " levels;  perfect balance: " + (32 - Integer.numberOfLeadingZeros(2000)) + " levels"); // the gap
        System.out.println("Trace 7: a left rotation keeps the sorted order"); // header
        Node x = new Node(10); x.right = new Node(20); x.right.right = new Node(30); // a right-leaning chain 10 -> 20 -> 30
        System.out.println("  before: " + shape(x) + ", height " + height(x)); // 3 levels
        Node y = x.right; x.right = y.left; y.left = x;        // the three link changes
        System.out.println("  after:  " + shape(y) + ", height " + height(y) + ", 20 is the new top"); // still a BST
    }
}
```
```text
Trace 1: the tree 50(30(20,40),70(60(-,65),80))
  search 65: 50 R-> 70 L-> 60 R-> found 65
  search 55: 50 R-> 70 L-> 60 L-> fell off: not found, insert would go here
Trace 2: the three delete cases
  delete 20 (leaf):         50(30(-,40),70(60(-,65),80))
  delete 60 (one child 65): 50(30(-,40),70(65,80))
  delete 50 (two children): 65(30(-,40),70(-,80))   successor 65 moved up
Trace 3: floor and ceiling of 45 in 50(30(20,40),70(60,80))
  floor: at 50, too big, go left
  floor: at 30, small enough: best = 30, go right
  floor: at 40, small enough: best = 40, go right
  floor(45) = 40
  ceiling: at 50, big enough: best = 50, go left
  ceiling: at 30, too small, go right
  ceiling: at 40, too small, go right
  ceiling(45) = 50
Trace 4: the validation trap 10(5,15(6,20))
  10 must be in (-inf, +inf): ok
    5 must be in (-inf, 10): ok
    15 must be in (10, +inf): ok
      6 must be in (10, 15): BROKEN
  valid = false
Trace 5: k-th smallest, k = 3
  pop 20, k left 2
  pop 30, k left 1
  pop 40, k left 0
  answer 40
Trace 6: height after inserting 2000 keys
  sorted order: 2000 levels;  shuffled order: 25 levels;  perfect balance: 11 levels
Trace 7: a left rotation keeps the sorted order
  before: 10(-,20(-,30)), height 3
  after:  20(10,30), height 2, 20 is the new top
```
**What to notice:**
- Trace 1: the search for 55 ends at 60 going left into an empty spot, which is exactly where `insert(55)` would put the new leaf.
- Trace 2: after deleting 50, the root holds 65, the smallest key on the right side, so everything on the left is still smaller and everything on the right still bigger.
- Trace 3: the floor walk keeps 30 and then 40 as candidates; the ceiling walk keeps only 50, since 30 and 40 are too small.
- Trace 4: the check at 6 fails because its window is (10, 15), inherited from both the root and its parent. A parent-only check would pass this tree.
- Trace 6: the shuffled tree has far fewer levels than the sorted one, but still more than the 11 levels of a perfect tree. Only a self-balancing tree (like `TreeMap`'s red-black tree) guarantees O(log n).
- Trace 7: the chain `10 -> 20 -> 30` (3 levels) becomes `20(10,30)` (2 levels). The inorder is 10 20 30 both times. The code changes `x.right` and `y.left` and makes `y` the new top (in a full tree the parent's link to it is the third change).

## 12c. Every built-in method in this note: simple equivalent, time and space
> **In one line:** each TreeMap and TreeSet call used here, checked against a sorted list with binary search.
>
> **Picture:** comparing a self-levelling shelf with a plain sorted row of books.

Every `TreeMap` / `TreeSet` call from this note is checked below against a plain sorted `ArrayList` with a binary search, on 20,000 random operations, followed by the traps the note warns about.

| Method | Simple equivalent on a sorted list | TreeMap time | Sorted list time |
|---|---|---|---|
| `put(k, v)` / `remove(k)` | binary search, then insert or delete (shifts the rest) | O(log n) | O(log n) search + O(n) shift |
| `get(k)` / `containsKey(k)` | binary search | O(log n) | O(log n) |
| `floorKey(x)` | last key ≤ x: `lowerBound(x + 1) − 1` | O(log n) | O(log n) |
| `ceilingKey(x)` | first key ≥ x: `lowerBound(x)` | O(log n) | O(log n) |
| `lowerKey(x)` / `higherKey(x)` | last key < x / first key > x | O(log n) | O(log n) |
| `firstKey()` / `lastKey()` | `get(0)` / `get(size − 1)` | O(log n) | O(1) |
| `subMap(a, b)` / `headMap` / `tailMap` | a slice `[lowerBound(a), lowerBound(b))` | O(1) to create (a live view) | O(1) with `subList` (also a view) |
| `pollFirstEntry()` | `remove(0)` | O(log n) | O(n) shift |
| iteration | walk the list | O(n) total | O(n) |

```java
import java.util.*;                                            // TreeMap, TreeSet, ArrayList, Collections, Random

public class Day23Builtins {                                   // TreeMap's methods next to simple sorted-list versions
    static List<Integer> keys = new ArrayList<>();             // a sorted list of keys: the simple equivalent
    static int lowerBound(int x) { int lo = 0, hi = keys.size(); while (lo < hi) { int m = (lo + hi) >>> 1; if (keys.get(m) < x) lo = m + 1; else hi = m; } return lo; } // first index with key >= x
    static Integer floor(int x) { int i = lowerBound(x + 1) - 1; return i >= 0 ? keys.get(i) : null; } // biggest <= x
    static Integer ceiling(int x) { int i = lowerBound(x); return i < keys.size() ? keys.get(i) : null; } // smallest >= x
    static Integer lower(int x) { int i = lowerBound(x) - 1; return i >= 0 ? keys.get(i) : null; } // biggest < x
    static Integer higher(int x) { int i = lowerBound(x + 1); return i < keys.size() ? keys.get(i) : null; } // smallest > x
    static void put(int x) { int i = lowerBound(x); if (i == keys.size() || keys.get(i) != x) keys.add(i, x); } // O(n) shift, TreeMap is O(log n)
    static void remove(int x) { int i = lowerBound(x); if (i < keys.size() && keys.get(i) == x) keys.remove(i); } // O(n) shift
    record Emp(String name, int id) {}                         // a small value type
    public static void main(String[] args) {                   // compares the two on random operations
        TreeMap<Integer, Integer> tm = new TreeMap<>(); Random r = new Random(23); int checks = 0, same = 0; // the real map
        for (int t = 0; t < 20000; t++) {                      // random operations
            int x = r.nextInt(200); int op = r.nextInt(6);     // key and operation
            if (op == 0) { put(x); tm.put(x, x); } else if (op == 1) { remove(x); tm.remove(x); } // change both
            else { checks += 4; if (Objects.equals(floor(x), tm.floorKey(x))) same++; if (Objects.equals(ceiling(x), tm.ceilingKey(x))) same++; if (Objects.equals(lower(x), tm.lowerKey(x))) same++; if (Objects.equals(higher(x), tm.higherKey(x))) same++; } // four queries
        }
        System.out.println("floorKey/ceilingKey/lowerKey/higherKey vs sorted list + binary search: " + same + "/" + checks + " same; sizes " + keys.size() + " " + tm.size()); // all equal
        System.out.println("firstKey " + tm.firstKey() + " = list.get(0) " + keys.get(0) + "; lastKey " + tm.lastKey() + " = list.get(size-1) " + keys.get(keys.size() - 1)); // ends
        int a = 50, b = 120; List<Integer> sub = keys.subList(lowerBound(a), lowerBound(b)); // simple subMap(a, b)
        System.out.println("subMap(50, 120).keySet() equals list slice: " + new ArrayList<>(tm.subMap(a, b).keySet()).equals(sub) + " (" + sub.size() + " keys)"); // half-open [a, b)
        TreeMap<Integer, String> m = new TreeMap<>(Map.of(10, "a", 20, "b", 30, "c", 40, "d")); // a small map
        System.out.println("headMap(30) " + m.headMap(30) + "  headMap(30, true) " + m.headMap(30, true) + "  tailMap(30) " + m.tailMap(30) + "  tailMap(30, false) " + m.tailMap(30, false)); // inclusive or not
        SortedMap<Integer, String> view = m.headMap(30); view.remove(10); System.out.println("remove(10) through the view -> map " + m); // live view
        try { view.put(35, "x"); } catch (IllegalArgumentException e) { System.out.println("view.put(35) outside the view's range: IllegalArgumentException"); } // bounds are enforced
        try { m.put(null, "n"); } catch (NullPointerException e) { System.out.println("TreeMap.put(null, ...): NullPointerException"); } // natural order cannot compare null
        try { int f = m.floorKey(5); System.out.println(f); } catch (NullPointerException e) { System.out.println("int f = floorKey(5): NullPointerException (null cannot unbox)"); } // the unboxing trap
        System.out.println("put on an existing key returns the old value: " + m.put(20, "B") + ", map " + m); // replace
        System.out.println("pollFirstEntry " + m.pollFirstEntry() + ", descendingMap " + m.descendingMap()); // remove smallest, reverse view
        int big = 2_000_000_000, neg = -2_000_000_000;         // values far apart
        System.out.println("compare by subtraction (big - neg) = " + (big - neg) + " (overflow, wrong sign); Integer.compare = " + Integer.compare(big, neg)); // weak spot
        TreeSet<Emp> byName = new TreeSet<>(Comparator.comparing(Emp::name)); byName.add(new Emp("Asha", 1)); byName.add(new Emp("Asha", 2)); // same name
        TreeSet<Emp> byNameId = new TreeSet<>(Comparator.comparing(Emp::name).thenComparingInt(Emp::id)); byNameId.add(new Emp("Asha", 1)); byNameId.add(new Emp("Asha", 2)); // with a tie-breaker
        System.out.println("TreeSet by name only keeps " + byName.size() + "; with thenComparing id keeps " + byNameId.size()); // 1 and 2
        TreeSet<String> ci = new TreeSet<>(String.CASE_INSENSITIVE_ORDER); ci.add("bob"); System.out.println("case-insensitive TreeSet contains(\"BOB\") " + ci.contains("BOB") + ", but \"bob\".equals(\"BOB\") " + "bob".equals("BOB")); // compare, not equals
        TreeSet<Integer> s = new TreeSet<>(List.of(5, 1, 9, 3)); System.out.println("TreeSet iterates sorted: " + s + ", add(3) again returns " + s.add(3)); // a set keeps one copy
    }
}
```
```text
floorKey/ceilingKey/lowerKey/higherKey vs sorted list + binary search: 53668/53668 same; sizes 100 100
firstKey 2 = list.get(0) 2; lastKey 195 = list.get(size-1) 195
subMap(50, 120).keySet() equals list slice: true (33 keys)
headMap(30) {10=a, 20=b}  headMap(30, true) {10=a, 20=b, 30=c}  tailMap(30) {30=c, 40=d}  tailMap(30, false) {40=d}
remove(10) through the view -> map {20=b, 30=c, 40=d}
view.put(35) outside the view's range: IllegalArgumentException
TreeMap.put(null, ...): NullPointerException
int f = floorKey(5): NullPointerException (null cannot unbox)
put on an existing key returns the old value: b, map {20=B, 30=c, 40=d}
pollFirstEntry 20=B, descendingMap {40=d, 30=c}
compare by subtraction (big - neg) = -294967296 (overflow, wrong sign); Integer.compare = 1
TreeSet by name only keeps 1; with thenComparing id keeps 2
case-insensitive TreeSet contains("BOB") true, but "bob".equals("BOB") false
TreeSet iterates sorted: [1, 3, 5, 9], add(3) again returns false
```
**What to notice:**
- All 4 neighbour queries matched the sorted list every time, so `floorKey` really is "last key ≤ x", `lowerKey` "last key < x", and so on.
- `headMap(30)` leaves 30 out, `tailMap(30)` keeps it; the boolean versions say it explicitly.
- Removing through the view changed the real map, and putting 35 into `headMap(30)` was refused.
- `int f = m.floorKey(5)` fails on unboxing, not inside `floorKey`: keep the result in an `Integer` and check for `null`.
- `2_000_000_000 - (-2_000_000_000)` wraps round to a negative number, so a subtraction comparator would put the bigger value first. `Integer.compare` is always right.
- A comparator that looks only at the name merges two different employees; `thenComparingInt(Emp::id)` keeps both.

**Try it:** add `get(k)` to the simple version (binary search, return the key or `null`) and compare it with `tm.get(k)`.

## 13. Practice tasks (LeetCode numbers for reference)
> **In one line:** problems to solve on your own so that binary search trees becomes automatic.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

1. Search in a BST (700), Insert into a BST (701), Delete Node in a BST (450).
2. Validate Binary Search Tree (98), Minimum Absolute Difference in BST (530).
3. Kth Smallest Element in a BST (230), Lowest Common Ancestor of a BST (235).
4. Convert Sorted Array to BST (108), Inorder Successor in BST (285).
5. Two Sum IV, input is a BST (653), Range Sum of BST (938), Trim a BST (669).
6. Time Based Key-Value Store (981), My Calendar I (729), Contains Duplicate III (220) with a `TreeSet`.
7. BST Iterator (173), Recover Binary Search Tree (99) (hard).

**Practice:** solve [day-23-practice-problems.md](day-23-practice-problems.md), a set of 12 contest-style problems with tested solutions.

## 14. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- BST rule: left subtree < node < right subtree, for **every** node. Inorder = sorted.
- Search / insert / delete = O(h): log n balanced, n skewed. Sorted input skews a plain BST.
- Delete: leaf → cut; one child → child replaces it; two children → copy the successor, delete the successor.
- Validate with a `(lo, hi)` window using `long` bounds, or a strictly increasing inorder.
- Floor: small enough → remember and go right; too big → go left. Ceiling is the mirror.
- LCA in a BST: walk down until p and q split. K-th smallest: stop the inorder at k.
- `TreeMap` = red-black tree, height ≤ 2·log₂(n+1), O(log n) get/put/remove/floorKey/ceilingKey; uses `compareTo`, never `equals`/`hashCode`; no null keys; `headMap`/`subMap` are live views; `TreeSet` = `TreeMap` with a dummy value.

**Next:** Day 24, heaps and `PriorityQueue` (array heap, siftUp/siftDown, heapify in O(n), top-K, running median).
