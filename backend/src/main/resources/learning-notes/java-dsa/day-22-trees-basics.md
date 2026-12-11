# Day 22: Binary Trees (nodes, traversals, BFS, height, size, diameter)

## 1. Simple explanation
> **In one line:** a binary tree is a family tree where every node has at most two children, called left and right.
>
> **Picture:** an upside-down tree in a company chart: the boss at the top, and each manager with up to two direct reports.

A linked list is a **line**: every node has at most one next node. A **tree** is a list that is allowed to **branch**: a node can have several children. Start at the top (the **root**), and every other node hangs below exactly one parent. There are **no loops**: you can never walk down and come back to where you started.

**Child-level picture: a family tree turned upside down.** Grandma is at the top. Her children are under her, their children under them, and so on. Everyone has exactly one parent in the picture (except Grandma), and the people with no children are at the bottom: they're the **leaves**.

A **binary tree** is a tree where every node has **at most two** children, called **left** and **right**.

You already use trees every day:
- **Folders** on your computer (a folder contains folders and files).
- The **org chart** of a company (CEO → managers → engineers).
- **JSON / XML / HTML** documents (an object contains fields that contain objects...).
- Inside Java: `TreeMap` and `TreeSet` are trees (Day 23), `PriorityQueue` is a tree stored in an array (Day 24), and `HashMap` turns a long bucket into a small tree (Day 16).

Why trees matter for speed: a **balanced** tree of a million nodes is only about **20 levels** tall, so going from the top to any node takes about 20 steps, not a million.

## 2. Key definitions
> **In one line:** the words used in this note, each explained in plain English with a tiny example.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning |
|------|---------------|
| **Node** | One box: a value plus links to its children |
| **Root** | The top node; the only node with no parent |
| **Parent / child** | A node directly above / directly below another |
| **Siblings** | Nodes with the same parent |
| **Leaf** | A node with no children |
| **Internal node** | A node with at least one child |
| **Edge** | The link between a parent and a child; a tree with n nodes has exactly **n − 1** edges |
| **Subtree** | A node together with everything below it; every child is the root of its own subtree |
| **Depth of a node** | Edges from the root down to it (the root has depth 0) |
| **Level** | All nodes with the same depth |
| **Height of a tree** | The longest root-to-leaf path. Books count it in **edges** (one node = 0) or in **nodes** (one node = 1). Always say which; this note counts **nodes** unless stated |
| **Binary tree** | Every node has at most 2 children: `left` and `right` |
| **Full binary tree** | Every node has 0 or 2 children (never exactly 1) |
| **Perfect binary tree** | All internal nodes have 2 children and all leaves are on the same level: 1, 3, 7, 15... = 2ʰ − 1 nodes |
| **Complete binary tree** | Every level is full except maybe the last, which is filled **from the left**. This is the shape of a heap (Day 24) |
| **Balanced** | For every node, the left and right heights differ by at most 1, so the height is O(log n) |
| **Degenerate (skewed)** | Every node has one child: the tree is really a linked list, height n |
| **Traversal** | Visiting every node once in a fixed order |
| **DFS** | Depth-first search: go as deep as possible before backing up (preorder, inorder, postorder) |
| **BFS** | Breadth-first search: visit level by level, top to bottom (level order) |
| **Diameter** | The longest path between **any** two nodes (in edges); it does not have to pass through the root |
| **Root / leaf** | The top node / a node with no children (example: in 1(2, 3), 1 is the root and 2, 3 are leaves) |
| **Depth / height** | The distance from the root down to a node / the longest distance from a node down to a leaf (example: say whether you count nodes or edges) |
| **Skewed tree** | Every node has only one child, so the tree is really a linked list (example: inserting 1, 2, 3, ... into a plain BST) |

## 2a. More new words, in plain language
> **In one line:** the remaining new words in this note, each explained as if to a child.
>
> **Picture:** sticky labels on the parts of a new toy before you start playing with it.

| Word | Plain meaning |
|---|---|
| Ancestor / descendant | anyone above a node on the way to the root / anyone below it in its subtree |
| Path | a walk along edges with no node repeated; its length is the number of edges |
| Width of a level | how many nodes sit on that level; the widest level decides how big the BFS queue gets |
| Stack (LIFO) | a pile: the last thing put on is the first taken off (`push`, `pop`) |
| Queue (FIFO) | a line at a shop: the first to arrive is served first (`offer`, `poll`) |
| Call stack / frame | Java's own pile of "unfinished method calls"; each call adds one frame with its local variables |
| `StackOverflowError` | the call stack ran out of room, usually because recursion went too deep |
| Heap memory | the big memory area where objects (and your own `ArrayDeque`) live; much larger than the call stack |
| Base case | the tiny input a recursive method answers without calling itself (for trees: `n == null`) |
| Size snapshot | saving `q.size()` before a BFS level starts, so you know exactly how many nodes belong to it |
| `N` (null marker) | a token in the input that means "no child here" |
| Serialise / deserialise | turn a tree into text (or bytes) / rebuild the same tree from that text |
| Convention | an agreed rule, such as "height counts nodes" or "height counts edges"; always say which one you use |

## 3. The node class and building a tree by hand
> **In one line:** a tree node holds a value and two child references, and a tree is just a reference to its root.
>
> **Picture:** a Lego piece with one stud and two holes, connected piece by piece.

```java
public class TreeBasics {  // builds the tree from the picture by hand
    static class TreeNode {                      // one box in the tree
        int val;                                 // the item
        TreeNode left, right;                    // two children (null = no child there)
        TreeNode(int v) { val = v; }             // a new node has no children yet
    }

    public static void main(String[] args) {  // program starts here
        //        1
        //       / \
        //      2   3
        //     / \   \
        //    4   5   6
        TreeNode root = new TreeNode(1);         // the top node
        root.left = new TreeNode(2);             // 1's left child
        root.right = new TreeNode(3);            // 1's right child
        root.left.left = new TreeNode(4);        // 2's left child (a leaf)
        root.left.right = new TreeNode(5);       // 2's right child (a leaf)
        root.right.right = new TreeNode(6);      // 3 has only a right child
        System.out.println(root.left.right.val); // 5: go left, then right
        System.out.println(root.right.left);     // null: 3 has no left child
    }
}
```
- A tree is reached through its **root**, just like a list is reached through its head.
- `null` means "no child here". A leaf has `left == null && right == null`.
- Memory: each node is an object with a header plus one `int` and two references: about **24 bytes** (with compressed references), plus whatever the value points to.

**Building from a level-order line (the format used on LeetCode and in our practice sets):** read the values top to bottom, left to right; `N` means "no child here". A queue hands out the parents in the right order:
```java
import java.util.ArrayDeque;  // the queue of parents
import java.util.Queue;  // the Queue interface

public class BuildFromLevels {  // builds a tree from a level-order line
    static class TreeNode { int val; TreeNode left, right; TreeNode(int v) { val = v; } } // one node

    // Builds a tree from LeetCode-style level order: "1 2 3 4 5 N 6" (N = no child here).
    static TreeNode build(String[] t) {  // O(n) time: each token is read once
        if (t.length == 0 || t[0].equals("N")) return null; // empty tree
        TreeNode root = new TreeNode(Integer.parseInt(t[0])); // first token is the root
        Queue<TreeNode> q = new ArrayDeque<>();  // parents waiting for their children
        q.offer(root);  // the root waits for its children first
        int i = 1;                               // next token to read
        while (!q.isEmpty() && i < t.length) {  // until the parents or the tokens run out
            TreeNode p = q.poll();               // the next parent in level order
            if (!t[i].equals("N")) { p.left = new TreeNode(Integer.parseInt(t[i])); q.offer(p.left); }  // a real left child: create it and queue it
            i++;                                 // left child token used
            if (i < t.length && !t[i].equals("N")) { p.right = new TreeNode(Integer.parseInt(t[i])); q.offer(p.right); }  // a real right child: create it and queue it
            i++;                                 // right child token used
        }
        return root;  // the finished tree
    }

    public static void main(String[] args) {  // program starts here
        TreeNode r = build("1 2 3 4 5 N 6".split(" ")); // the tree from section 3
        System.out.println(r.left.right.val + " " + r.right.right.val + " " + r.right.left); // 5 6 null
    }
}
```
Time O(n), space O(n) for the queue.

## 4. DFS traversals: preorder, inorder, postorder (recursive)
> **In one line:** visit the node before (pre), between (in) or after (post) its children, recursively.
>
> **Picture:** three ways to read a family tree: introduce the parent first, in the middle, or last.

All three visit every node once. The only difference is **when** you visit the node compared with its two subtrees:

| Traversal | Order | Remember it as | Typical use |
|---|---|---|---|
| **Preorder** | Node, Left, Right | "visit on the way **down**" | copy a tree, print a folder outline, serialise |
| **Inorder** | Left, Node, Right | "visit **between** the two sides" | a BST in **sorted order** (Day 23) |
| **Postorder** | Left, Right, Node | "visit on the way **up**, after the children" | folder sizes, delete a tree, evaluate an expression tree |

```java
import java.util.ArrayList;  // the result lists
import java.util.List;  // the List interface

public class Traversals {  // the three recursive traversals
    static class TreeNode { int val; TreeNode left, right; TreeNode(int v) { val = v; } } // one node

    static void preorder(TreeNode n, List<Integer> out) {  // Node, Left, Right
        if (n == null) return;                   // base case: an empty subtree adds nothing
        out.add(n.val);                          // 1. visit the node FIRST
        preorder(n.left, out);                   // 2. then the whole left subtree
        preorder(n.right, out);                  // 3. then the whole right subtree
    }

    static void inorder(TreeNode n, List<Integer> out) {   // Left, Node, Right
        if (n == null) return;  // base case: an empty subtree adds nothing
        inorder(n.left, out);                    // 1. everything on the left first
        out.add(n.val);                          // 2. visit the node in the MIDDLE
        inorder(n.right, out);                   // 3. then everything on the right
    }

    static void postorder(TreeNode n, List<Integer> out) { // Left, Right, Node
        if (n == null) return;  // base case: an empty subtree adds nothing
        postorder(n.left, out);                  // 1. left subtree
        postorder(n.right, out);                 // 2. right subtree
        out.add(n.val);                          // 3. visit the node LAST (children are done)
    }

    public static void main(String[] args) {  // program starts here
        TreeNode root = new TreeNode(1);         // same tree as section 3
        root.left = new TreeNode(2); root.right = new TreeNode(3);  // 1's two children
        root.left.left = new TreeNode(4); root.left.right = new TreeNode(5);  // 2's two children
        root.right.right = new TreeNode(6);  // 3 has only a right child
        List<Integer> pre = new ArrayList<>(), in = new ArrayList<>(), post = new ArrayList<>();  // one result list per order
        preorder(root, pre); inorder(root, in); postorder(root, post);  // fill all three
        System.out.println("pre  " + pre);       // [1, 2, 4, 5, 3, 6]
        System.out.println("in   " + in);        // [4, 2, 5, 1, 3, 6]
        System.out.println("post " + post);      // [4, 5, 2, 6, 3, 1]
    }
}
```
**Trace of preorder on the tree from section 3:** visit 1 → go left to 2, visit 2 → go left to 4, visit 4 → 4 has no children, back to 2 → go right to 5, visit 5 → back to 2, back to 1 → go right to 3, visit 3 → 3 has no left, go right to 6, visit 6. Result `1 2 4 5 3 6`.

**The "trust the recursion" rule (Day 18):** to compute something for a tree, assume the call already works for the left and right subtrees, and only decide how to **combine** their answers with the current node. The base case is almost always `if (n == null) return ...;`.

**Cost:** O(n) time (each node is visited once). O(h) space for the call stack, where h is the height: O(log n) for a balanced tree, but **O(n)** for a skewed one.

**Dry run: the three orders for the same tree** (`1` → `2`(`4`, `5`), `3`(–, `6`))

| Order | Rule | Visit sequence |
|---|---|---|
| Preorder | node, left, right | 1, 2, 4, 5, 3, 6 |
| Inorder | left, node, right | 4, 2, 5, 1, 3, 6 |
| Postorder | left, right, node | 4, 5, 2, 6, 3, 1 |

## 5. Iterative DFS with your own stack
> **In one line:** replace the recursion with your own `ArrayDeque` stack to avoid stack overflow on deep trees.
>
> **Picture:** keeping a to-do pile on your desk instead of relying on memory.

Recursion uses the thread's call stack. On a tall (skewed) tree that stack runs out. Replacing it with an `ArrayDeque` you control moves the memory to the heap, which is much bigger.
```java
import java.util.ArrayDeque;  // used as the stack
import java.util.ArrayList;  // the result lists
import java.util.Deque;  // the Deque interface
import java.util.List;  // the List interface

public class IterativeDfs {  // the three traversals with our own stack
    static class TreeNode { int val; TreeNode left, right; TreeNode(int v) { val = v; } } // one node

    static List<Integer> preorder(TreeNode root) {  // Node, Left, Right with a stack
        List<Integer> out = new ArrayList<>();  // the visit order
        if (root == null) return out;            // ArrayDeque refuses null, so check first
        Deque<TreeNode> stack = new ArrayDeque<>(); // our own stack instead of the call stack
        stack.push(root);                        // start with the root
        while (!stack.isEmpty()) {  // until the to-do pile is empty
            TreeNode n = stack.pop();            // take the top
            out.add(n.val);                      // visit it
            if (n.right != null) stack.push(n.right); // push RIGHT first...
            if (n.left != null) stack.push(n.left);   // ...so LEFT is on top and comes out first
        }
        return out;  // the preorder list
    }

    static List<Integer> inorder(TreeNode root) {  // Left, Node, Right with a stack
        List<Integer> out = new ArrayList<>();  // the visit order
        Deque<TreeNode> stack = new ArrayDeque<>(); // nodes waiting for their "middle" visit
        TreeNode cur = root;                     // where we are
        while (cur != null || !stack.isEmpty()) {  // more to slide down, or nodes waiting
            while (cur != null) {                // 1. slide down to the left as far as possible
                stack.push(cur);                 //    remembering every node on the way
                cur = cur.left;  // keep going left
            }
            cur = stack.pop();                   // 2. the leftmost unvisited node
            out.add(cur.val);                    //    visit it (its left side is done)
            cur = cur.right;                     // 3. now do its right subtree the same way
        }
        return out;  // the inorder list
    }

    static List<Integer> postorder(TreeNode root) { // trick: Node-Right-Left, then reverse
        List<Integer> out = new ArrayList<>();  // the visit order
        if (root == null) return out;  // empty tree: nothing to do
        Deque<TreeNode> stack = new ArrayDeque<>();  // our own stack
        stack.push(root);  // start with the root
        while (!stack.isEmpty()) {  // until the pile is empty
            TreeNode n = stack.pop();  // take the top
            out.add(n.val);                      // collects Node, Right, Left
            if (n.left != null) stack.push(n.left);   // left pushed first, so right comes out first
            if (n.right != null) stack.push(n.right);  // pushed last, so it comes out first
        }
        java.util.Collections.reverse(out);      // reversed: Left, Right, Node = postorder
        return out;  // the postorder list
    }

    public static void main(String[] args) {  // program starts here
        TreeNode root = new TreeNode(1);  // a fresh copy of the section 3 tree
        root.left = new TreeNode(2); root.right = new TreeNode(3);  // 1's two children
        root.left.left = new TreeNode(4); root.left.right = new TreeNode(5);  // 2's two children
        root.right.right = new TreeNode(6);  // 3 has only a right child
        System.out.println(preorder(root));      // [1, 2, 4, 5, 3, 6]
        System.out.println(inorder(root));       // [4, 2, 5, 1, 3, 6]
        System.out.println(postorder(root));     // [4, 5, 2, 6, 3, 1]
    }
}
```
- **Preorder:** pop, visit, push **right then left** (the stack is LIFO, so left comes out first).
- **Inorder:** "slide left, pop, visit, go right". This is the one interviewers ask for most: learn it by heart.
- **Postorder:** the easy trick is to produce Node-Right-Left with the preorder method (push left before right), then reverse the list. A true one-stack postorder exists (it tracks the last visited node), but the reverse trick is simpler and still O(n).
- All three: O(n) time, O(h) extra space in the stack (O(n) for the reversed postorder output, which you need anyway).

## 6. BFS: level-order traversal with a queue
> **In one line:** a queue visits the tree level by level; take a snapshot of `q.size()` to know where each level ends.
>
> **Picture:** the ripples from a stone in a pond: the first ring, then the second ring, and so on.

BFS visits the tree **level by level**, like reading a page line by line. A **queue** (FIFO) does it: take the oldest node, visit it, and put its children at the back.
```java
import java.util.ArrayDeque;  // the queue
import java.util.ArrayList;  // the result lists
import java.util.List;  // the List interface
import java.util.Queue;  // the Queue interface

public class LevelOrder {  // breadth-first: one level at a time
    static class TreeNode { int val; TreeNode left, right; TreeNode(int v) { val = v; } } // one node

    static List<List<Integer>> levels(TreeNode root) {  // a list of values for every level
        List<List<Integer>> out = new ArrayList<>(); // one inner list per level
        if (root == null) return out;            // empty tree: no levels
        Queue<TreeNode> q = new ArrayDeque<>();  // FIFO: first in, first out
        q.offer(root);                           // level 0 is just the root
        while (!q.isEmpty()) {  // until no nodes are waiting
            int size = q.size();                 // SNAPSHOT: exactly this many nodes are on this level
            List<Integer> level = new ArrayList<>(size);  // this level's values
            for (int i = 0; i < size; i++) {     // take only this level's nodes
                TreeNode n = q.poll();           // oldest node in the queue
                level.add(n.val);                // visit it
                if (n.left != null) q.offer(n.left);   // children join the BACK of the queue
                if (n.right != null) q.offer(n.right); // (they belong to the next level)
            }
            out.add(level);                      // one level finished
        }
        return out;  // all levels
    }

    public static void main(String[] args) {  // program starts here
        TreeNode root = new TreeNode(1);  // a fresh copy of the section 3 tree
        root.left = new TreeNode(2); root.right = new TreeNode(3);  // 1's two children
        root.left.left = new TreeNode(4); root.left.right = new TreeNode(5);  // 2's two children
        root.right.right = new TreeNode(6);  // 3 has only a right child
        System.out.println(levels(root));        // [[1], [2, 3], [4, 5, 6]]
    }
}
```
- **The size snapshot:** `int size = q.size();` before the inner loop tells you exactly how many nodes belong to the current level, even though children are being added to the same queue. Without it you can't tell where one level ends.
- **Variations from the same template:** right-side view (the last node of each level), level averages, zigzag (reverse every other level), minimum depth (the first leaf you meet), "connect next pointers" on each level.
- **Cost:** O(n) time. O(w) space, where w is the widest level: up to about n/2 for the last level of a perfect tree.

**DFS or BFS?** Use BFS when the question is about **levels** or the **shortest** number of steps from the root (the first time you reach something, it is at the smallest depth). Use DFS when the answer for a node is built from its subtrees (height, size, diameter, path sums).

**Dry run: level order of this tree** `1` with children `2, 3`; `2` with children `4, 5`; `3` with right child `6`

| Level | Queue at the start | size snapshot | Polled in order | Children offered | Level output |
|---|---|---|---|---|---|
| 0 | [1] | 1 | 1 | 2, 3 | [1] |
| 1 | [2, 3] | 2 | 2, 3 | 4, 5, 6 | [2, 3] |
| 2 | [4, 5, 6] | 3 | 4, 5, 6 | (none) | [4, 5, 6] |
| end | [] | | | | **[[1], [2, 3], [4, 5, 6]]** |

## 7. Height, size, leaves and diameter
> **In one line:** most tree answers combine the left answer and the right answer in a post-order pass.
>
> **Picture:** every manager asks both reports "how many people under you?", adds 1, and passes the number up.

```java
public class Measures {  // size, height, leaves and diameter
    static class TreeNode { int val; TreeNode left, right; TreeNode(int v) { val = v; } } // one node

    static int size(TreeNode n) {                // how many nodes
        if (n == null) return 0;                 // empty subtree
        return 1 + size(n.left) + size(n.right); // me + left family + right family
    }

    static int height(TreeNode n) {              // nodes on the longest root-to-leaf path
        if (n == null) return 0;                 // empty tree has height 0 (in this "count nodes" convention)
        return 1 + Math.max(height(n.left), height(n.right)); // me + the taller side
    }

    static int leaves(TreeNode n) {              // nodes with no children
        if (n == null) return 0;  // empty subtree: height 0
        if (n.left == null && n.right == null) return 1; // I am a leaf
        return leaves(n.left) + leaves(n.right); // leaves below me
    }

    static int best = 0;                         // longest path found so far, in EDGES

    static int depthForDiameter(TreeNode n) {    // returns height, and updates best on the way
        if (n == null) return 0;  // empty subtree: no leaves
        int l = depthForDiameter(n.left);        // height of the left subtree
        int r = depthForDiameter(n.right);       // height of the right subtree
        best = Math.max(best, l + r);            // the longest path that BENDS at n uses l + r edges
        return 1 + Math.max(l, r);               // my height for my parent
    }

    static int diameter(TreeNode root) {         // longest path between any two nodes, in edges
        best = 0;  // reset before each tree
        depthForDiameter(root);  // walks the tree once, updating best
        return best;  // the longest path in edges
    }

    public static void main(String[] args) {  // program starts here
        TreeNode root = new TreeNode(1);  // a fresh copy of the section 3 tree
        root.left = new TreeNode(2); root.right = new TreeNode(3);  // 1's two children
        root.left.left = new TreeNode(4); root.left.right = new TreeNode(5);  // 2's two children
        root.right.right = new TreeNode(6);  // 3 has only a right child
        System.out.println(size(root) + " " + height(root) + " " + leaves(root)); // 6 3 3
        System.out.println(diameter(root));      // 4: 4 → 2 → 1 → 3 → 6
    }
}
```
| Function | Combine rule | Time | Space |
|---|---|---|---|
| `size` | `1 + size(left) + size(right)` | O(n) | O(h) |
| `height` | `1 + max(height(left), height(right))` | O(n) | O(h) |
| `leaves` | a leaf counts 1, otherwise `leaves(left) + leaves(right)` | O(n) | O(h) |
| `diameter` | at each node, `heightLeft + heightRight` is the longest path that bends there | O(n) | O(h) |

**Why the diameter needs the "return one thing, record another" trick:** the longest path through node n goes down the left side and down the right side (`l + r` edges), but n's **parent** can only use **one** side of n (a path can't fork). So the function **returns** the height (what the parent needs) and **records** `l + r` in a variable (the answer). This pattern also solves "maximum path sum" and "longest same-value path".

**The slow version to avoid:** calling `height(left) + height(right)` separately inside a recursive `diameter(n)` recomputes heights again and again: **O(n²)** on a skewed tree. Computing the height once on the way up keeps it O(n).

## 8. How it works inside: the recursion stack, `ArrayDeque` and `Collections.reverse`
> **In one line:** the recursion stack, `ArrayDeque` and `Collections.reverse`, shown as they run.
>
> **Picture:** an X-ray of the traversal.

**The call stack during a tree recursion.** Each call to `height(n)` pushes a **frame** holding `n`, the local variables and the return address. The frame stays until both children's calls return. So the number of frames alive at once equals the **depth** of the current node, and the maximum is the tree's **height**.
- Balanced tree with 1,000,000 nodes: about 20 frames. No problem.
- Skewed tree (a "list" of left children): one frame per node. Measured on the box's JDK 21 with the default stack: height 20,000 worked, **50,000 threw `StackOverflowError`**. With `-Xss16m`, 100,000 worked.
- A contest trick when recursion is simpler: run the work in a thread with a bigger stack, `new Thread(null, task, "main", 1 << 28).start();` (256 MB of stack; on the box, a 1,000,000-deep recursion ran fine with 512 MB). In production code, prefer the iterative versions.

**`ArrayDeque` as the stack and the queue (from Day 17):**
```java
// Simplified: a circular array with head and tail indexes.
Object[] elements;   // capacity is always kept with room to spare; grows (about doubles) when full
int head, tail;      // head = index of the first element, tail = index after the last

void push(E e)  { head = dec(head); elements[head] = e; if (head == tail) grow(); } // add at the front
E pop()         { E e = elements[head]; elements[head] = null; head = inc(head); return e; } // remove the front
void offer(E e) { elements[tail] = e; tail = inc(tail); if (head == tail) grow(); }  // add at the back
E poll()        { /* same as pop: remove the front */ }  // remove the front, same as pop
int size()      { return (tail - head) mod elements.length; } // O(1), no counting
```
- `push`, `pop`, `offer`, `poll`, `peek`, `size` are all **O(1)** (amortised for the adds).
- **It refuses `null`:** `offer(null)` throws `NullPointerException` (checked on the box). That's why every tree loop says `if (n.left != null) q.offer(n.left);`. `LinkedList` as a queue **accepts** null, which hides bugs: a `null` child goes in, comes out, and you crash later on `n.val`. Another reason to prefer `ArrayDeque`.
- Not thread-safe (Day 17).

**`Collections.reverse(list)`** (used in iterative postorder): for an `ArrayList` it swaps `list[i]` with `list[size − 1 − i]` for i up to the middle.
```java
for (int i = 0, j = list.size() - 1; i < j; i++, j--) {  // i from the front, j from the back, until they meet
    Integer tmp = list.get(i);                    // save the left value
    list.set(i, list.get(j));                     // right value goes left
    list.set(j, tmp);                             // saved value goes right
}
```
O(n) time, O(1) extra space. (For a `LinkedList` it uses two `ListIterator`s, one from each end, to stay O(n).)

## 9. Complexity summary
> **In one line:** how much time and memory each binary trees operation costs as the input grows.
>
> **Picture:** a price list: before you buy (choose an approach), check what it costs for 10, 1,000 and 1,000,000 items.

| Operation | Time | Extra space |
|---|---|---|
| Any traversal (pre/in/post/level) | O(n) | O(h) for DFS, O(w) for BFS |
| Height, size, leaves, diameter (single pass) | O(n) | O(h) |
| Search for a value in a **plain** binary tree | O(n) (no order to guide you) | O(h) |
| Height of a balanced tree | O(log n) levels | |
| Height of a skewed tree | n levels | |

## 10. Common mistakes
> **In one line:** the bugs people really make with binary trees, and the one-line fix for each.
>
> **Picture:** a list of the potholes on a road you drive every day: once you know where they are, you steer around them.

- Forgetting the `null` base case, so `n.left.val` throws `NullPointerException` at a leaf.
- `q.offer(n.left)` without checking `null`: `ArrayDeque` throws `NullPointerException`; `LinkedList` silently stores the `null` and you crash later.
- Reading `q.size()` **inside** the level loop instead of taking a snapshot before it: the levels get mixed up.
- Iterative preorder pushing **left before right**: you get Node-Right-Left.
- Mixing up height conventions (nodes vs edges): the diameter in **edges** is `l + r` when heights count nodes. Say your convention out loud in an interview.
- Computing the diameter with separate `height()` calls inside the recursion: O(n²).
- Assuming the diameter passes through the root. In a tree where the root has one tiny branch and one huge branch, the longest path is inside the huge branch.
- Using recursion on input that may be a 100,000-deep chain (parsed from user data or a file system): `StackOverflowError`.
- Treating a plain binary tree like a BST: searching only one side. Without the BST ordering (Day 23) you must search both sides.

### Every-corner checklist (run through it before you say "done")
- **The empty tree:** `root == null` must return an answer (height −1 or 0 by your convention, size 0, an empty list for level order). State the convention.
- **One node, and skewed trees:** a single node is both root and leaf. A tree with 10⁵ nodes in a chain makes recursive DFS overflow, so use an iterative stack or BFS.
- **Negative values:** "maximum path sum" must start with `Integer.MIN_VALUE` (or the root's value), not 0, and drop negative child gains with `Math.max(0, gain)`. An all-negative tree's answer is its largest single node.
- **Overflow:** path sums over deep trees with values near 10⁹ need `long`.
- **Duplicate values:** "find the node with value x" is ambiguous when values repeat. Return the first in a stated order, or work with node references.
- **Null children in queues:** `ArrayDeque.offer(null)` throws an NPE. Check before offering. In serialisation, write an explicit marker such as `#` for null children.
- **Left vs right views and zigzag order** depend on the per-level snapshot. Reverse every other level (or add to the front of a deque).
- **Balanced check in O(n):** return −1 from height as a "not balanced" signal, instead of calling `height()` again at every node (O(n²)).

### More corners (checked in the runnable sections below)
- **Input spacing:** `"1  2".split(" ")` gives an empty token, and a leading space gives an empty first token even with `split("\\s+")`. `Integer.parseInt("")` then throws. Use `line.trim().split("\\s+")` (12c).
- **Compare tokens with `equals`**, never `==`: `new String("N") == "N"` is false (12c).
- **The level-order line may stop early:** trailing `N`s are often left out, so the builder must check `i < t.length` before reading the right child token (12b, trace 1 ends with leaves still in the queue).
- **Recursion depth is height + 1:** every `null` child is a real call (12b, trace 2). A 200,000-deep chain throws `StackOverflowError` with the default stack, while BFS handles it (12b, trace 6).
- **Height conventions change the base case:** counting nodes, `height(null) = 0` and a leaf is 1; counting edges, `height(null) = −1` and a leaf is 0. The diameter in edges is `l + r` with the node convention, `l + r + 2` with the edge convention.
- **`best` must be reset** before each tree when it is a static field; otherwise the second test case starts with the first one's answer.

## 11. Interview questions with answers
> **In one line:** short questions an interviewer asks about binary trees, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **What's the difference between a tree and a graph?** A tree is a connected graph with no cycles: n nodes, n − 1 edges, exactly one path between any two nodes. Graphs may have cycles and several paths (Day 25).
2. **Preorder, inorder, postorder: give the order and one use each.** Pre = N-L-R (copy/serialise); in = L-N-R (sorted order of a BST); post = L-R-N (delete a tree, folder sizes, evaluate expressions).
3. **Time and space of a recursive traversal?** O(n) time, O(h) stack: O(log n) balanced, O(n) skewed.
4. **How do you do inorder without recursion?** One stack: push left all the way down, pop and visit, then move to the popped node's right child; repeat while the current node isn't null or the stack isn't empty.
5. **How do you print a tree level by level?** BFS with a queue, taking a `size` snapshot at the start of each level.
6. **Height vs depth?** Depth is measured from the root down to a node; height is measured from a node down to its deepest leaf. The tree's height is the root's height.
7. **How do you find the diameter in O(n)?** One postorder pass that returns each node's height and records `leftHeight + rightHeight` as a candidate answer.
8. **When would you choose BFS over DFS?** For level-based questions and for the shortest distance (in edges) from the root to a target; BFS reaches nodes in order of depth.
9. **Full vs complete vs perfect vs balanced?** Full: 0 or 2 children each. Complete: all levels full except the last, filled left to right. Perfect: completely full, 2ʰ − 1 nodes. Balanced: heights of the two subtrees differ by at most 1 everywhere.
10. **How many nodes can a binary tree of height h (in levels) have?** At most 2ʰ − 1; at least h (a chain). So the height of n nodes is between ⌈log₂(n + 1)⌉ and n.
11. **How can you rebuild a tree from traversals?** Preorder + inorder (or postorder + inorder) with distinct values identify the tree uniquely: the first preorder value is the root, and its position in the inorder splits the left and right subtrees. Preorder + postorder alone don't (unless the tree is full).
12. **Why does `ArrayDeque` throw on `null` and why is that good for tree code?** It uses `null` internally to mark empty slots, so a `null` element is forbidden. It turns the "forgot to check for a missing child" bug into an immediate exception.

13. **Why does recursive DFS crash on a deep tree when BFS doesn't?** Recursion keeps one frame per level on the small call stack; a 200,000-deep chain overflows it. BFS keeps its waiting nodes in an `ArrayDeque` on the heap, and for a chain it holds just one node at a time.
14. **How do you get the right-side view of a tree?** BFS with a size snapshot: the last node polled on each level is the one seen from the right. DFS visiting right before left, and recording the first node seen at each new depth, also works.
15. **How do you check whether two trees are the same?** Recursively: both null → same; one null or different values → different; otherwise compare left with left and right with right. O(n) time, O(h) stack.
16. **What does inorder give you for a plain binary tree (not a BST)?** Just the left-node-right order; it is not sorted. It is sorted only when the tree follows the BST rule (Day 23).
17. **Which traversal would you use to free or delete every node, and why?** Postorder: both children are handled before their parent, so you never lose the links to them.

## 12. Scenario-based questions
> **In one line:** real work situations where binary trees decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **A "folder size" report recursively sums file sizes. It works on test data but crashes with `StackOverflowError` on one customer's server. What's going on, and how do you fix it?**
   A folder chain nested tens of thousands of levels deep (often created by a script or a symlink loop) makes the recursion depth equal to the nesting depth. Make the walk iterative with an explicit `ArrayDeque` (postorder: children before parent), and detect symlink loops by remembering visited real paths. `Files.walkFileTree` is iterative and does not follow symlinks by default.
2. **An API receives nested JSON comments (each comment has replies). Product wants "show the comments level by level: all top-level, then all first replies...". Which traversal?**
   BFS with a queue and a size snapshot per level. DFS (preorder) would instead show each thread fully before the next one, which is what a classic threaded view does.
3. **A permissions service stores the org chart as a tree. "Can manager M see employee E?" is checked by searching the whole tree from the root for every request, and it's slow. Improve it.**
   The search is O(n) per request. Store a **parent pointer** for each employee in a map and walk **up** from E until you reach M or the root: O(depth), usually under 10 steps. With frequent checks, precompute each node's entry/exit times in one DFS; M is an ancestor of E exactly when `in[M] ≤ in[E]` and `out[E] ≤ out[M]`: O(1) per check.
4. **A category tree on an e-commerce site is shown as an indented outline (`Electronics`, `  Phones`, `    Android`...). Which traversal prints it, and how do you know the indentation?**
   Preorder: print a node before its children. Pass the depth as a parameter (`print(child, depth + 1)`) and indent by `2 × depth` spaces.
5. **The UI team says the page with the deepest nested `<div>` is slow to render. You need the maximum nesting depth of a parsed HTML tree, and the tree can be very deep. Which method?**
   Height. Either BFS (count the levels: no recursion, O(width) memory) or iterative DFS that pushes `(node, depth)` pairs. Both are O(n) and safe for deep trees.
6. **Two microservices log a request's call tree (service A called B and C; B called D...). Ops asks for "the longest chain of calls between any two services in the trace". What is that, in tree terms?**
   The diameter (in edges) of the call tree. One postorder pass: at each service, the two tallest child chains plus that service form a candidate.
7. **A team saves a tree of UI components as a flat list of values and rebuilds it later, but some empty children end up in the wrong place. How should the tree be saved?**
   Save it in preorder **with explicit null markers** (for example `1 2 # # 3 # #`), or in level order with nulls. A plain preorder list without markers can't be rebuilt, because two different shapes can give the same list. Both directions are O(n); use an explicit stack for very deep trees.
8. **An analytics job needs, for every node of a 1-million-node category tree, the number of products in its whole subtree. The first version recounts each subtree separately and takes hours. Fix it.**
   Recounting is O(n) per node, O(n²) in total. One postorder pass computes `count(node) = own + sum of children's counts` in O(n). Process nodes in reverse BFS order to avoid recursion depth problems, and when a product is added later, update only its ancestors (O(depth)).

9. **A level-order tree parser crashes with `NumberFormatException: For input string: ""` on some uploaded files, but not on others. What is different about those files?**
   They contain double spaces or a leading space, and `split(" ")` creates empty tokens. Trim each line and split on `\\s+`, and add a test file with irregular spacing (12c shows both traps).
10. **A support tool shows "who is my manager's manager's manager" by searching the whole org tree from the CEO for each click. The tree has 50,000 people and the page is slow. What would you change?**
   Store a parent link for each person (a `HashMap<Integer, Integer>` from employee to manager, built once in O(n)). Each lookup becomes three steps up instead of an O(n) search.
11. **A team computes "the deepest folder" with recursion and wants to add `-Xss512m` to production to stop crashes. Is that a good fix?**
   It hides the problem and raises the memory reserved for every thread that uses that setting. Rewrite the walk with BFS or an explicit stack, which handles any depth with heap memory (12b, trace 6).
12. **A tree-diameter function gives the right answer in unit tests, but in the service it slowly returns bigger and bigger numbers. Why?**
   It keeps the running maximum in a static field and never resets it between requests, so old trees leak into new answers, and two threads can also overwrite each other. Reset it at the start, or better, return a small result object (height and best) from the recursion instead of using shared state.

## 12b. Step-by-step traces you can run (verified on JDK 21)
> **In one line:** six small traces that show every step of building, preorder, iterative inorder, zigzag BFS, diameter and a very deep tree.
>
> **Picture:** following one ant through a nest of tunnels and writing down every turn it takes.

The program runs the note's algorithms on the section 3 tree (`1 2 3 4 5 N 6`) and prints every step, then shows why deep trees need loops instead of recursion.

| Trace | What it shows | What to look for |
|---|---|---|
| 1 | Building from a level-order line | each parent takes the next two tokens; the queue holds the parents still waiting |
| 2 | Recursive preorder | every `null` child is a real call that returns at once |
| 3 | Iterative inorder | the stack holds the nodes whose "middle" visit is still to come |
| 4 | Zigzag and right-side view | both come from one BFS with a size snapshot |
| 5 | Diameter | heights come up from the leaves; `best` changes only at nodes 2 and 1 |
| 6 | A 200,000-deep chain | recursion overflows the stack; BFS does not |

```java
import java.util.*;                                            // ArrayDeque, Deque, Queue, List, ArrayList

public class Day22Trace {                                      // prints each tree algorithm step by step
    static class TreeNode { int val; TreeNode left, right; TreeNode(int v) { val = v; } } // one node
    static String q(Collection<TreeNode> c) { StringJoiner j = new StringJoiner(" ", "[", "]"); for (TreeNode n : c) j.add(String.valueOf(n.val)); return j.toString(); } // queue or stack as text
    static TreeNode build(String line) {                       // the level-order builder from section 3, printing as it goes
        String[] t = line.split(" "); TreeNode root = new TreeNode(Integer.parseInt(t[0])); Queue<TreeNode> qu = new ArrayDeque<>(); qu.offer(root); int i = 1; // root first
        while (!qu.isEmpty() && i < t.length) {                // one parent per round
            TreeNode p = qu.poll(); String l = t[i++], r = i < t.length ? t[i++] : "N"; // its two tokens
            if (!l.equals("N")) { p.left = new TreeNode(Integer.parseInt(l)); qu.offer(p.left); } // real left child
            if (!r.equals("N")) { p.right = new TreeNode(Integer.parseInt(r)); qu.offer(p.right); } // real right child
            System.out.println("  parent " + p.val + " gets left " + l + ", right " + r + "   queue now " + q(qu)); // the step
        }
        return root;                                           // the finished tree
    }
    static void pre(TreeNode n, int depth) {                   // preorder that shows the call depth
        String pad = "  ".repeat(depth + 1);                   // indent by depth
        if (n == null) { System.out.println(pad + "null: return"); return; } // base case
        System.out.println(pad + "visit " + n.val + " (stack depth " + (depth + 1) + ")"); pre(n.left, depth + 1); pre(n.right, depth + 1); // N, L, R
    }
    static int best;                                           // the diameter so far
    static int dia(TreeNode n) {                               // returns height, records l + r
        if (n == null) return 0;                               // empty subtree
        int l = dia(n.left), r = dia(n.right); best = Math.max(best, l + r); // children first (postorder)
        System.out.println("  node " + n.val + ": left height " + l + ", right height " + r + ", path through it " + (l + r) + " edges, best " + best); // the step
        return 1 + Math.max(l, r);                             // my height
    }
    static int recHeight(TreeNode n) { return n == null ? 0 : 1 + Math.max(recHeight(n.left), recHeight(n.right)); } // recursive height
    public static void main(String[] args) {                   // runs the five traces
        System.out.println("Trace 1: build from \"1 2 3 4 5 N 6\""); // header
        TreeNode root = build("1 2 3 4 5 N 6");                // the section 3 tree
        System.out.println("Trace 2: recursive preorder with the call depth"); // header
        pre(root, 0);                                          // prints the calls
        System.out.println("Trace 3: iterative inorder, the stack after each step"); // header
        Deque<TreeNode> st = new ArrayDeque<>(); TreeNode cur = root; List<Integer> out = new ArrayList<>(); // empty stack
        while (cur != null || !st.isEmpty()) {                 // the loop from section 5
            while (cur != null) { st.push(cur); cur = cur.left; } // slide left
            cur = st.pop(); out.add(cur.val);                  // visit
            List<TreeNode> bottomUp = new ArrayList<>(st); Collections.reverse(bottomUp); // print bottom to top
            System.out.println("  visit " + cur.val + "   stack (bottom to top) " + q(bottomUp) + "   output " + out); // the step
            cur = cur.right;                                   // go right
        }
        System.out.println("Trace 4: zigzag and right-side view from the same BFS"); // header
        Queue<TreeNode> qu = new ArrayDeque<>(); qu.offer(root); int level = 0; // BFS from the root
        while (!qu.isEmpty()) {                                // one level per round
            int size = qu.size(); LinkedList<Integer> zig = new LinkedList<>(); int last = 0; // snapshot
            for (int i = 0; i < size; i++) { TreeNode n = qu.poll(); if (level % 2 == 0) zig.addLast(n.val); else zig.addFirst(n.val); last = n.val; if (n.left != null) qu.offer(n.left); if (n.right != null) qu.offer(n.right); } // this level only
            System.out.println("  level " + level + ": size " + size + ", zigzag " + zig + ", rightmost " + last); level++; // the step
        }
        System.out.println("Trace 5: diameter, children before parent"); // header
        best = 0; dia(root); System.out.println("  diameter = " + best + " edges"); // 4
        System.out.println("Trace 6: a chain of 200000 left children"); // header
        TreeNode chain = new TreeNode(0), c = chain; for (int i = 1; i < 200_000; i++) { c.left = new TreeNode(i); c = c.left; } // skewed tree
        try { System.out.println("  recursive height " + recHeight(chain)); } catch (StackOverflowError e) { System.out.println("  recursive height: StackOverflowError"); } // too deep
        int h = 0; Queue<TreeNode> bq = new ArrayDeque<>(); bq.offer(chain); // BFS height
        while (!bq.isEmpty()) { int size = bq.size(); h++; for (int i = 0; i < size; i++) { TreeNode n = bq.poll(); if (n.left != null) bq.offer(n.left); if (n.right != null) bq.offer(n.right); } } // count levels
        System.out.println("  BFS height " + h + " (no recursion, the queue never holds more than 1 node)"); // works
    }
}
```
```text
Trace 1: build from "1 2 3 4 5 N 6"
  parent 1 gets left 2, right 3   queue now [2 3]
  parent 2 gets left 4, right 5   queue now [3 4 5]
  parent 3 gets left N, right 6   queue now [4 5 6]
Trace 2: recursive preorder with the call depth
  visit 1 (stack depth 1)
    visit 2 (stack depth 2)
      visit 4 (stack depth 3)
        null: return
        null: return
      visit 5 (stack depth 3)
        null: return
        null: return
    visit 3 (stack depth 2)
      null: return
      visit 6 (stack depth 3)
        null: return
        null: return
Trace 3: iterative inorder, the stack after each step
  visit 4   stack (bottom to top) [1 2]   output [4]
  visit 2   stack (bottom to top) [1]   output [4, 2]
  visit 5   stack (bottom to top) [1]   output [4, 2, 5]
  visit 1   stack (bottom to top) []   output [4, 2, 5, 1]
  visit 3   stack (bottom to top) []   output [4, 2, 5, 1, 3]
  visit 6   stack (bottom to top) []   output [4, 2, 5, 1, 3, 6]
Trace 4: zigzag and right-side view from the same BFS
  level 0: size 1, zigzag [1], rightmost 1
  level 1: size 2, zigzag [3, 2], rightmost 3
  level 2: size 3, zigzag [4, 5, 6], rightmost 6
Trace 5: diameter, children before parent
  node 4: left height 0, right height 0, path through it 0 edges, best 0
  node 5: left height 0, right height 0, path through it 0 edges, best 0
  node 2: left height 1, right height 1, path through it 2 edges, best 2
  node 6: left height 0, right height 0, path through it 0 edges, best 2
  node 3: left height 0, right height 1, path through it 1 edges, best 2
  node 1: left height 2, right height 2, path through it 4 edges, best 4
  diameter = 4 edges
Trace 6: a chain of 200000 left children
  recursive height: StackOverflowError
  BFS height 200000 (no recursion, the queue never holds more than 1 node)
```
**What to notice:**
- Trace 1: parent 3 gets `N` and 6: the `N` creates nothing and queues nothing. The leaves 4, 5, 6 still wait in the queue at the end because the tokens ran out.
- Trace 2: the deepest stack depth is 4 (1, 2, 4 and a `null` call). On a skewed tree it would be the number of nodes plus one.
- Trace 3: this tree is not a BST, so the inorder output `4 2 5 1 3 6` is not sorted: it is just left, node, right. The stack never holds more nodes than the height (here 2 at most after a visit).
- Trace 4: the right-side view is the last value of each level: 1, 3, 6.
- Trace 5: the path through node 1 has 2 + 2 = 4 edges (4 → 2 → 1 → 3 → 6), and no other node beats it.
- Trace 6: the same tree that crashes `recHeight` is easy for BFS, because the queue lives on the heap.

## 12c. Every built-in method in this note: simple equivalent, time and space
> **In one line:** each library call used here, written in a few plain lines and checked against the real JDK.
>
> **Picture:** opening a wind-up toy to see the few gears inside that make it move.

Each library call in this note is written below in a few plain lines, then run side by side with the JDK.

| Built-in | What it does inside | Time | Extra space |
|---|---|---|---|
| `ArrayDeque.push(x)` / `offer(x)` | write into a circular array at the front / back; double the array when full; reject `null` | O(1) amortized | O(n) array |
| `ArrayDeque.pop()` / `poll()` | take the front slot and clear it; `pop` throws on empty, `poll` gives `null` | O(1) | O(1) |
| `ArrayDeque.peek()` / `size()` | read the front slot / `(tail − head) mod capacity` | O(1) | O(1) |
| `Collections.reverse(list)` | swap position i with size − 1 − i up to the middle | O(n) | O(1) |
| `String.split(" ")` / `split("\\s+")` | cut the string at each match of the pattern (a regex) | O(length) | O(number of pieces) |
| `Integer.parseInt(s)` | sign, then `r = r * 10 + digit` | O(length) | O(1) |
| `"N".equals(t)` | compare the characters one by one | O(length) | O(1) |
| `Math.max(a, b)` | `a >= b ? a : b` | O(1) | O(1) |
| `new ArrayList<>(k)` | reserves room for k items; the list is still empty | O(k) | O(k) |

```java
import java.util.*;                                            // ArrayDeque, ArrayList, Collections, Random

public class Day22Builtins {                                   // simple versions of the built-ins in this note, checked against the JDK
    static class MiniDeque {                                   // ArrayDeque's idea: a circular array with head and tail
        Object[] a = new Object[2]; int head = 0, tail = 0;    // tail = one past the last element
        int inc(int i) { return (i + 1) % a.length; }          // step right, wrapping round
        int dec(int i) { return (i - 1 + a.length) % a.length; } // step left, wrapping round
        void grow() { Object[] b = new Object[a.length * 2]; int n = a.length; for (int i = 0; i < n; i++) b[i] = a[(head + i) % n]; a = b; head = 0; tail = n; } // copy in order, double: O(n), rare
        void push(Object e) { if (e == null) throw new NullPointerException(); head = dec(head); a[head] = e; if (head == tail) grow(); } // add at the front
        void offer(Object e) { if (e == null) throw new NullPointerException(); a[tail] = e; tail = inc(tail); if (head == tail) grow(); } // add at the back
        Object pop() { Object e = a[head]; if (e == null) throw new NoSuchElementException(); a[head] = null; head = inc(head); return e; } // remove the front
        Object poll() { Object e = a[head]; if (e == null) return null; a[head] = null; head = inc(head); return e; } // same, null when empty
        Object peek() { return a[head]; }                      // null when empty: empty slots are null
        int size() { return (tail - head + a.length) % a.length; } // O(1)
    }
    static <T> void myReverse(List<T> l) { for (int i = 0, j = l.size() - 1; i < j; i++, j--) { T t = l.get(i); l.set(i, l.get(j)); l.set(j, t); } } // swap the ends inward
    public static void main(String[] args) {                   // compares each simple version with the JDK
        Random r = new Random(22); MiniDeque m = new MiniDeque(); ArrayDeque<Integer> j = new ArrayDeque<>(); int ops = 0, same = 0; // two deques
        for (int t = 0; t < 5000; t++) {                       // random operations
            int op = r.nextInt(5); Object x = null, y = null; Integer v = r.nextInt(100); // pick one
            switch (op) { case 0 -> { m.push(v); j.push(v); } case 1 -> { m.offer(v); j.offer(v); } case 2 -> { x = m.poll(); y = j.poll(); } case 3 -> { x = m.peek(); y = j.peek(); } default -> { x = m.size(); y = j.size(); } } // same call on both
            ops++; if (Objects.equals(x, y) && m.size() == j.size()) same++; // compare
        }
        System.out.println("MiniDeque vs ArrayDeque on 5000 random push/offer/poll/peek/size: " + same + "/" + ops + " same, final capacity " + m.a.length); // all equal
        try { j.offer(null); } catch (NullPointerException e) { System.out.println("ArrayDeque.offer(null): NullPointerException"); } // refuses null
        LinkedList<Integer> ll = new LinkedList<>(); ll.offer(null); System.out.println("LinkedList.offer(null) accepted, size " + ll.size() + ", poll gives " + ll.poll()); // hides the bug
        System.out.println("empty ArrayDeque: poll " + new ArrayDeque<Integer>().poll() + ", peek " + new ArrayDeque<Integer>().peek()); // null, no exception
        try { new ArrayDeque<Integer>().pop(); } catch (NoSuchElementException e) { System.out.println("empty ArrayDeque.pop(): NoSuchElementException"); } // throws
        List<Integer> a = new ArrayList<>(List.of(6, 3, 1, 5, 2)), b = new ArrayList<>(a); myReverse(a); Collections.reverse(b); // reverse both ways
        System.out.println("reverse: mine " + a + "  Collections.reverse " + b); // the same
        System.out.println("\"1 2 3 N 4\".split(\" \") -> " + Arrays.toString("1 2 3 N 4".split(" "))); // the builder's input
        System.out.println("\"1  2\".split(\" \") -> " + Arrays.toString("1  2".split(" ")) + "  (an empty token from the double space)"); // a trap
        System.out.println("\" 1 2\".split(\"\\\\s+\") -> " + Arrays.toString(" 1 2".split("\\s+")) + "  (leading space gives an empty first token)"); // another trap
        System.out.println("\" 1 2\".trim().split(\"\\\\s+\") -> " + Arrays.toString(" 1 2".trim().split("\\s+"))); // the safe way
        try { Integer.parseInt(""); } catch (NumberFormatException e) { System.out.println("Integer.parseInt(\"\"): NumberFormatException"); } // what the empty token causes
        System.out.println("\"N\".equals(\"N\") " + "N".equals("N") + ", new String(\"N\") == \"N\" " + (new String("N") == "N")); // why the builder uses equals
        System.out.println("Math.max(2, 3) = " + Math.max(2, 3) + ", Math.max(-1, -5) = " + Math.max(-1, -5)); // a ? b comparison
        List<Integer> cap = new ArrayList<>(3); System.out.println("new ArrayList<>(3).size() = " + cap.size() + " (capacity is room, not elements)"); // a common confusion
    }
}
```
```text
MiniDeque vs ArrayDeque on 5000 random push/offer/poll/peek/size: 5000/5000 same, final capacity 2048
ArrayDeque.offer(null): NullPointerException
LinkedList.offer(null) accepted, size 1, poll gives null
empty ArrayDeque: poll null, peek null
empty ArrayDeque.pop(): NoSuchElementException
reverse: mine [2, 5, 1, 3, 6]  Collections.reverse [2, 5, 1, 3, 6]
"1 2 3 N 4".split(" ") -> [1, 2, 3, N, 4]
"1  2".split(" ") -> [1, , 2]  (an empty token from the double space)
" 1 2".split("\\s+") -> [, 1, 2]  (leading space gives an empty first token)
" 1 2".trim().split("\\s+") -> [1, 2]
Integer.parseInt(""): NumberFormatException
"N".equals("N") true, new String("N") == "N" false
Math.max(2, 3) = 3, Math.max(-1, -5) = -1
new ArrayList<>(3).size() = 0 (capacity is room, not elements)
```
**What to notice:**
- `MiniDeque` uses `null` slots to mean "empty", exactly like `ArrayDeque`, which is why both refuse to store `null`. `LinkedList` takes it, and the bug shows up later as a `NullPointerException` on `n.val`.
- A double space in a level-order line gives an empty token, and `Integer.parseInt("")` throws. Trim the line and split on `\\s+` when input spacing is not guaranteed.
- `new String("N") == "N"` is `false`: always compare tokens with `equals`.
- `new ArrayList<>(3)` has size 0. The number is only a hint for the first array size.

**Try it:** add a `pollLast()` to `MiniDeque` (move `tail` back with `dec`, read and clear that slot) and compare it with `ArrayDeque.pollLast()`.

## 13. Practice tasks (LeetCode numbers for reference)
> **In one line:** problems to solve on your own so that binary trees becomes automatic.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

1. Binary Tree Preorder / Inorder / Postorder Traversal (144, 94, 145), both recursive and iterative.
2. Binary Tree Level Order Traversal (102), Zigzag (103), Right Side View (199), Average of Levels (637).
3. Maximum Depth (104), Minimum Depth (111), Count Complete Tree Nodes (222).
4. Invert Binary Tree (226), Same Tree (100), Symmetric Tree (101), Subtree of Another Tree (572).
5. Path Sum (112), Path Sum II (113), Sum Root to Leaf Numbers (129).
6. Diameter of Binary Tree (543), Balanced Binary Tree (110), Binary Tree Maximum Path Sum (124) (hard).
7. Construct Binary Tree from Preorder and Inorder Traversal (105), Serialize and Deserialize Binary Tree (297).
8. Lowest Common Ancestor of a Binary Tree (236) (covered with BSTs on Day 23).

**Practice:** solve [day-22-practice-problems.md](day-22-practice-problems.md), a set of 12 contest-style problems with tested solutions.

## 14. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- Tree = nodes + parent/child links, no cycles, n − 1 edges; binary = at most 2 children.
- Pre N-L-R (down), in L-N-R (between), post L-R-N (up). Recursive: O(n) time, O(h) stack.
- Iterative: preorder push right then left; inorder "slide left, pop, visit, go right"; postorder = reversed N-R-L.
- BFS: `ArrayDeque` queue + `size` snapshot per level. O(w) memory. Never offer `null`.
- Height `1 + max(l, r)`; size `1 + l + r`; diameter = max over nodes of `l + r`, computed while returning heights: O(n).
- Balanced height ≈ log₂ n (20 for a million); skewed height = n (stack overflow risk past roughly 20,000 to 50,000 frames with the default stack).

**Next:** Day 23, binary search trees (insert, search, delete, validate, floor/ceil) and how `TreeMap` / `TreeSet` work inside.
