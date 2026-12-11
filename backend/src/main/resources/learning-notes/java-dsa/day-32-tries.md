# Day 32: Tries (prefix trees) for autocomplete, prefix counts and XOR

## 1. Simple explanation
> **In one line:** a trie stores words letter by letter in a tree, so words with a shared start share a path.
>
> **Picture:** a phone's contact search: type "Ra" and only Raj, Ravi and Rani stay on screen.

A **trie** (say "try", from re**trie**val) stores words **letter by letter** in a tree. Words that start the same way share the same path from the top.

**Child-level picture: a dictionary's thumb tabs.** To find "order", you open the **o** section, then look for **or**, then **ord**, and so on. You never look at words that start with "a" or "x". A trie is exactly that: from the root, an edge for each first letter; from each of those, an edge for each second letter; and so on. A little flag on a node says "a word ends here".

```
            (root)
           /      \
          o        a
          |        |
          r        u
         / \      / \
        d   g•   t   d
        |        |   |
        e        h•  i
        |        |   |
        r•       o   t•
       / \       |
      s•  i      r•
          |
          n
          |
          g•          • = a word ends here
```
"order", "orders", "ordering" and "org" share **o → r**. That sharing is why a trie answers "**which words start with this prefix?**" so fast: walk down the prefix (one step per letter), and everything below that node is an answer.

Where you meet it at work:
- **Autocomplete / type-ahead** in search boxes, IDEs and command lines.
- **IP routing tables:** longest prefix match on the bits of an address (a binary trie, often compressed).
- **Spell checkers, word games** (Boggle: many words searched in one grid).
- **Log and metric names:** `service.orders.latency.p99`: group by prefix, find everything under `service.orders`.
- **URL routers** in web frameworks match paths segment by segment in a tree of prefixes.

## 2. Key definitions
> **In one line:** the words used in this note, each explained in plain English with a tiny example.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning |
|------|---------------|
| **Trie** | A tree where each edge is one character and each root-to-node path spells a prefix |
| **End marker** | A flag on a node meaning "a complete word ends here" (needed because "order" is also a prefix of "orders") |
| **Pass count** | How many inserted words go through a node = how many words have that prefix |
| **Alphabet size (σ)** | Number of possible characters per edge: 26 for lowercase letters, 2 for bits |
| **Array children** | `Node[26]`: O(1) child lookup, more memory |
| **Map children** | `HashMap<Character, Node>`: any alphabet, slower |
| **Binary trie** | Edges are bits (0/1) of numbers, from the highest bit: used for XOR queries |
| **Compressed trie (radix tree)** | Chains with one child are merged into a single edge labelled with a string |
| **Prefix** | The start of a word (example: "ca" is a prefix of "cat") |
| **End flag** | A marker on the node where a complete word finishes (example: "car" is a word, but "ca" may be only a prefix) |

## 2a. More new words, in plain language
> **In one line:** every other word this note uses, explained as if to a ten-year-old, with a tiny example.
>
> **Picture:** sticky notes on the fridge: one word and one short meaning on each.

| Word | Plain meaning | Tiny example |
|---|---|---|
| **Root** | The top node: the empty prefix, before any letter | every word starts there |
| **Edge** | The link from a node to a child, labelled with one letter | root –c→ node "c" |
| **Child / parent** | The node one letter further / one letter back | "ca" is a child of "c" |
| **Path** | The nodes you pass from the root to a node | root → c → a → t spells "cat" |
| **Autocomplete** | Listing words that start with what was typed | "ord" → order, ordering, orders |
| **Normalise** | Turn input into one standard form before using it | "Cat" → "cat" |
| **Locale** | Language rules for text; `Locale.ROOT` means "no language" | Turkish lower-cases I to ı |
| **Unlink** | Remove the link to a child so its branch disappears | deleting the only word on a branch |
| **XOR** | Bit by bit: 1 where the bits differ | 5 ^ 25 = 00101 ^ 11001 = 11100 = 28 |
| **Highest bit** | The leftmost bit, worth more than all bits to its right | in 11001 it is worth 16 |
| **Longest prefix match** | The longest stored prefix that the input starts with | route 10.1.0.0/16 beats 10.0.0.0/8 for 10.1.2.3 |
| **Aho–Corasick** | A trie with extra "fall back" links that finds many words in one pass | banned-word filters |

## 3. A trie with insert, search, prefix count and autocomplete
> **In one line:** walk or create one child per character; mark the end of a word; count how many words pass through each node.
>
> **Picture:** a branching road where every letter is a turn, and a flag marks the houses where a full word lives.

```java
import java.util.ArrayList;                      // autocomplete results
import java.util.List;                           // list type

public class Trie {  // the trie with its operations
    static class Node {  // one node of the trie
        Node[] next = new Node[26];              // next[c] = child for letter 'a' + c (null = no such word path)
        boolean end;                             // a word ends exactly here
        int pass;                                // how many inserted words pass through this node (prefix count)
    }

    Node root = new Node();                      // the empty prefix

    void insert(String w) {  // adds word w (lowercase a-z)
        Node cur = root;  // start at the root
        cur.pass++;  // every word passes through the root
        for (char ch : w.toCharArray()) {  // one letter at a time
            int c = ch - 'a';                    // 'a' → 0 ... 'z' → 25
            if (cur.next[c] == null) cur.next[c] = new Node(); // create the edge the first time
            cur = cur.next[c];                   // walk down
            cur.pass++;                          // one more word goes through here
        }
        cur.end = true;                          // mark the last node as a complete word
    }

    Node walk(String p) {                        // the node for prefix p, or null
        Node cur = root;  // start at the root
        for (char ch : p.toCharArray()) {  // one letter of the prefix at a time
            cur = cur.next[ch - 'a'];  // follow the edge for this letter
            if (cur == null) return null;        // fell off the trie: no word has this prefix
        }
        return cur;  // the node where the prefix ends
    }

    boolean contains(String w) { Node n = walk(w); return n != null && n.end; } // the path exists AND a word ends there
    int countPrefix(String p) { Node n = walk(p); return n == null ? 0 : n.pass; } // words that start with p

    List<String> complete(String p, int limit) { // up to "limit" words with prefix p, in alphabetical order
        List<String> out = new ArrayList<>();  // the suggestions
        Node n = walk(p);  // the node for the prefix
        if (n != null) dfs(n, new StringBuilder(p), out, limit);  // collect words below it
        return out;  // the suggestions, alphabetical
    }

    void dfs(Node n, StringBuilder sb, List<String> out, int limit) {  // collects words below node n; sb spells the path so far
        if (out.size() == limit) return;         // enough suggestions: stop early
        if (n.end) out.add(sb.toString());       // a word ends here (shorter words come first)
        for (int c = 0; c < 26; c++) {           // children in letter order → alphabetical output
            if (n.next[c] == null) continue;  // no child for this letter
            sb.append((char) ('a' + c));         // choose
            dfs(n.next[c], sb, out, limit);      // explore
            sb.setLength(sb.length() - 1);       // unchoose (backtracking, Day 31)
        }
    }

    public static void main(String[] args) {  // runs the examples
        Trie t = new Trie();  // an empty trie
        for (String w : new String[]{"order", "orders", "ordering", "org", "auth", "author", "audit"}) t.insert(w);  // seven words, two prefix families
        System.out.println(t.contains("order") + " " + t.contains("ord"));   // true false
        System.out.println(t.countPrefix("or") + " " + t.countPrefix("au")); // 4 3
        System.out.println(t.complete("ord", 10));                          // [order, ordering, orders]
        System.out.println(t.complete("a", 2));                             // [audit, auth]
    }
}
```
- **insert / contains / countPrefix:** O(L) for a word or prefix of length L, **regardless of how many words are stored**. A `HashSet` can do `contains` in O(L) too (hashing reads every character), but it can't answer prefix questions.
- **`contains` needs the end flag:** "ord" is a path in the trie, but no word ends there.
- **Autocomplete** is a DFS from the prefix node, children in letter order, stopping after `limit` results. Visiting a node before its children puts shorter words first ("order" before "orders").
- **Delete:** walk down, decrement `pass` along the path and clear `end` at the last node. A node whose `pass` drops to 0 can be unlinked from its parent.

**Dry run: insert "car", "cat", "do", then count the words starting with "ca"**

| Step | Word | Path (creating what's missing) | pass counts along the path | end flag set on |
|---|---|---|---|---|
| 1 | car | root → c → a → r | c = 1, a = 1, r = 1 | r |
| 2 | cat | root → c → a (exist) → t (new) | c = 2, a = 2, t = 1 | t |
| 3 | do | root → d → o | d = 1, o = 1 | o |
| query | "ca" | root → c → a | read `a.pass` | answer **2** |

`search("ca")` walks the same path but finds **no end flag** on `a`, so it returns `false`.

## 4. Memory and speed (measured)
> **In one line:** `Node[26]` arrays are fast but heavy; maps are lighter for sparse alphabets.
>
> **Picture:** a filing cabinet with 26 drawers per level, even when most are empty.

99,983 distinct random lowercase words of length 5 to 10, JDK 21:
| Structure | Extra memory | 200,000 "how many words start with p" queries |
|---|---|---|
| Trie with `Node[26]` children (456,885 nodes) | **62 MB** | **13 ms** |
| Trie with `HashMap<Character, Node>` children | 75 MB | (slower lookups) |
| `TreeSet<String>` (the strings themselves already existed) | 3 MB | 677 ms with `subSet(p, p + '\uffff').size()` |

What this tells you:
- A `Node[26]` node costs about 140 bytes (an object header, an `int`, a `boolean`, and a 26-slot reference array of about 120 bytes), and most slots are `null`. Random words share few prefixes, so the trie had 4.6 nodes per word. Real vocabularies share much more.
- The trie answered prefix counts **about 50× faster**, because `subSet(...).size()` has to walk every matching element, while the trie reads one `pass` field.
- **Trade-off:** a sorted set (or a sorted array with binary search, Day 20) is far smaller. If you only need "the first few words with prefix p", `ceiling(p)` and a short walk in a `TreeSet` is often good enough. Use a trie when prefix queries are the hot path, or when you need per-prefix counters.

## 5. Binary trie: the largest XOR of two numbers
> **In one line:** store numbers bit by bit from the highest bit; for the largest XOR, always try the opposite bit.
>
> **Picture:** a yes/no quiz where you always try to answer the opposite of the other person to maximise the difference.

```java
public class MaxXor {  // the class for the binary trie
    // Binary trie over the 31 bits of non-negative ints: find the largest a[i] ^ a[j].
    static int[][] child;                        // child[node][bit] = next node index, 0 = none (node 0 is the root)
    static int size = 1;                         // nodes used so far

    static void insert(int x) {  // adds x bit by bit
        int cur = 0;  // start at the root
        for (int b = 30; b >= 0; b--) {          // from the highest bit: it matters most for the size of the XOR
            int bit = (x >> b) & 1;  // the bit of x at position b
            if (child[cur][bit] == 0) child[cur][bit] = size++; // new node
            cur = child[cur][bit];  // walk down
        }
    }

    static int bestWith(int x) {                 // the largest x ^ y over inserted y
        int cur = 0, res = 0;  // walk from the root, building the XOR
        for (int b = 30; b >= 0; b--) {  // from the highest bit down
            int bit = (x >> b) & 1;  // the bit of x at position b
            int want = bit ^ 1;                  // the opposite bit makes this XOR bit 1
            if (child[cur][want] != 0) { res |= 1 << b; cur = child[cur][want]; } // greedy: take it if it exists
            else cur = child[cur][bit];          // otherwise follow the same bit (this XOR bit is 0)
        }
        return res;  // the best XOR with x
    }

    public static void main(String[] args) {  // runs the example
        int[] a = {3, 10, 5, 25, 2, 8};  // six numbers
        child = new int[a.length * 31 + 1][2];   // at most 31 new nodes per number
        int best = 0;  // largest XOR so far
        insert(a[0]);  // the first number has no partner yet
        for (int i = 1; i < a.length; i++) {  // every later number
            best = Math.max(best, bestWith(a[i])); // best partner among the earlier numbers
            insert(a[i]);  // now it can be a partner for later numbers
        }
        System.out.println(best);                // 28 = 5 ^ 25
    }
}
```
- Insert each number as its 31 bits, highest first. To maximise `x ^ y`, walk from the top and at every bit prefer the **opposite** bit (it makes that XOR bit 1). A higher bit is worth more than all lower bits together, so this greedy is safe.
- O(31) per insert and query, so O(31 · n) total, compared with O(n²) for trying every pair.
- Storing nodes in an `int[][]` (index 0 = root, 0 also means "no child") avoids millions of small objects.
- For a **binary** trie with millions of nodes, go one step further: one flat `int[]` with the children of node v at `2v` and `2v + 1`. Measured on 2 × 10⁵ numbers (6.2 million nodes): 0.70 s with `int[n * 31 + 1][2]`, 0.21 s with the flat array (practice Problem 10). Each `int[2]` row is a separate object of about 24 bytes for 8 bytes of data.

## 6. How it works inside
> **In one line:** child arrays versus HashMap children, and how much memory each node really costs.
>
> **Picture:** an X-ray of the trie's nodes.

**`ch - 'a'`:** `char` is a 16-bit unsigned number; subtracting `'a'` (97) maps `'a'..'z'` to 0..25. A character outside a–z gives a negative or too-large index and an `ArrayIndexOutOfBoundsException`. Validate or normalise input (`toLowerCase`, reject others) before inserting.

**`new Node[26]`:** an array object with 26 reference slots, all `null`. With compressed references (the default on 64-bit JVMs with heaps under 32 GB) each slot is 4 bytes: 16 (header + length) + 26 × 4 = 120 bytes per node, before the node's own fields.

**`HashMap<Character, Node>` children:** each child costs a `HashMap.Node` (about 32 bytes: hash, key, value, next) plus the bucket table (16 slots at first, 64 bytes or more). `Character` keys from `'\u0000'` to `'\u007f'` come from a cache (`Character.valueOf`), so ASCII letters don't allocate a new box, but every `get` still hashes and compares. Use a map when the alphabet is large or unknown (Unicode, URL segments); use an array for small fixed alphabets.

**`String.toCharArray()`:** copies the characters into a new `char[]`, O(L). In a hot loop, `s.charAt(i)` avoids the copy.

**`StringBuilder.setLength(len - 1)`:** just lowers the count; no copying, O(1). That makes it the "unchoose" step of the autocomplete DFS.

**`TreeSet.subSet(p, true, p + Character.MAX_VALUE, false)`:** a **view** (Day 23), not a copy: O(log n) to create. But `size()` of a sub-range view walks it, O(log n + k), which is why it was slow in the measurement.

**Real systems:**
- **Linux IP routing** uses an LC-trie (level-compressed trie) to find the longest matching prefix of a destination address.
- **Search-engine autocomplete** stores, at each trie node, the top few completions precomputed by popularity, so a keystroke costs O(prefix length) with no DFS.
- **Lucene** (Elasticsearch) stores its term dictionary as an FST (finite state transducer), which shares both prefixes **and** suffixes to save memory.

**The same ideas as simple code** (compiled and run on JDK 21; this is how they behave, not the JDK's exact source):
```java
import java.util.Arrays;                          // only for printing an array

public class Day32Inside {  // the class with the simple versions
    // What `ch - 'a'` does: a char is just a number, so subtraction gives the letter's position
    static int slot(char ch) {  // turns a letter into 0..25
        int idx = ch - 'a';                       // 'a' (97) → 0, 'b' (98) → 1, ... 'z' (122) → 25
        if (idx < 0 || idx >= 26)                 // anything else would crash a Node[26] array
            throw new IllegalArgumentException("not a-z: " + ch); // fail early with a clear message
        return idx;                               // O(1)
    }

    // What s.toCharArray() does: a fresh array, filled one char at a time
    static char[] myToCharArray(String s) {  // copies a String into a new char array
        char[] out = new char[s.length()];        // a new array of the same length
        for (int i = 0; i < s.length(); i++) out[i] = s.charAt(i); // copy every char: O(L)
        return out;                               // the caller can change it without touching s
    }

    // What StringBuilder.setLength(len - 1) does when shrinking: only the counter changes
    static class TinyBuilder {  // a tiny StringBuilder: a char array plus a counter
        char[] buf = new char[16];                // the storage (grows when full)
        int count = 0;                            // how many chars are "really" in it
        void append(char c) {                     // add one char at the end
            if (count == buf.length) buf = Arrays.copyOf(buf, buf.length * 2); // double when full: amortised O(1)
            buf[count++] = c;                     // write, then move the counter
        }
        void setLength(int n) { count = n; }      // shrinking: O(1), the old chars are simply ignored
        public String toString() { return new String(buf, 0, count); } // copy the live part: O(count)
    }

    public static void main(String[] args) {  // runs every simple version
        System.out.println(slot('a') + " " + slot('z')); // 0 25
        System.out.println(Arrays.toString(myToCharArray("cat"))); // [c, a, t]
        TinyBuilder sb = new TinyBuilder();       // our pretend StringBuilder
        sb.append('c'); sb.append('a'); sb.append('t'); // "cat"
        sb.setLength(sb.count - 1);               // "unchoose" the last letter, like the autocomplete DFS
        sb.append('r');                           // "car"
        System.out.println(sb);                   // car
        try { slot('A'); } catch (IllegalArgumentException e) { System.out.println(e.getMessage()); } // not a-z: A
    }
}
```
**Output:**
```
0 25
[c, a, t]
car
not a-z: A
```
| Built-in | Simple version above | Time | Extra space |
|---|---|---|---|
| `ch - 'a'` | `slot` | O(1) | O(1) |
| `s.toCharArray()` | `myToCharArray` | O(L) | O(L) |
| `sb.setLength(n)` (shrinking) | `TinyBuilder.setLength` | O(1) | O(1) |
| `sb.append(c)` | `TinyBuilder.append` | O(1) amortised | doubles when full |

## 7. Complexity summary (n words, total length S, word length L, alphabet σ)
> **In one line:** how much time and memory each tries operation costs as the input grows.
>
> **Picture:** a price list: before you buy (choose an approach), check what it costs for 10, 1,000 and 1,000,000 items.

| Operation | Time | Space |
|-----------|------|-------|
| Insert one word | O(L) | up to L new nodes |
| Search / prefix count | O(L) | O(1) |
| Autocomplete k results | O(p + nodes visited) | O(depth) recursion |
| Build from all words | O(S) | O(S · σ) with arrays, O(S) with maps |
| Max XOR pair (binary trie) | O(n · B), B = bits | O(n · B) |
| Compare: `HashSet.contains` | O(L) average | O(S) |
| Compare: sorted array prefix count | O(L · log n) (two binary searches) | O(S) |

## 8. Common mistakes
> **In one line:** the bugs people really make with tries, and the one-line fix for each.
>
> **Picture:** a list of the potholes on a road you drive every day: once you know where they are, you steer around them.

1. **Forgetting the end flag.** Then `contains("ord")` returns true just because the path exists.
2. **Counting prefixes by DFS on every query.** Store `pass` on each node during insert, and read it in O(L).
3. **Characters outside the alphabet.** `'A' - 'a'` is −32: an exception. Normalise first.
4. **Duplicate inserts** increase `pass` twice. Decide whether duplicates count; check `end` first if they shouldn't.
5. **Memory blow-up** with `Node[26]` for millions of long, unshared strings. Use maps, a compressed trie, or a sorted array.
6. **Binary trie from the wrong end.** Walk from the **highest** bit; the greedy only works there.
7. **Recursion on very long words** (say 10⁵ characters): use an iterative walk for insert and search.

### Every-corner checklist (run through it before you say "done")
- **The empty string:** inserting `""` marks the **root** as an end, and every word has `""` as a prefix. Decide whether that's allowed.
- **Characters outside a–z:** uppercase, digits, spaces and Unicode make `c - 'a'` negative or too large. Normalise with `toLowerCase(Locale.ROOT)`, or use a map of children.
- **Duplicate words:** a second insert raises `pass` again and must not double-count words. Keep a per-node word count, or check `end` first.
- **Delete:** lower the pass counts along the path, and unlink nodes whose count drops to 0. Deleting a word that isn't there must not change any counts.
- **Prefix vs word:** `startsWith("ca")` is true for "car", while `search("ca")` is false. They are different methods with different end checks.
- **Binary trie widths:** for non-negative ints use 31 bits (30 down to 0). For values with negatives, add an offset or treat the sign bit separately.
- **Memory:** 10⁶ words × 10 letters × `Node[26]` arrays can reach gigabytes. Use `HashMap` children or a sorted array with binary search.

### More corners (checked in the runnable sections below)
- **Validate before changing:** an insert that crashes halfway (a capital letter) has already raised some pass counts (10b, trace 7). Check every character first.
- **Deleting a word that is a prefix of others** clears only the end flag; nodes stay (10b, trace 4).
- **Deleting a non-word** must change nothing (10b, trace 4).
- **Duplicates double-count** unless you check `end` first (10b, trace 5).
- **Autocomplete order:** "ordering" comes before "orders" because `i` < `s`; shorter words come before their extensions (10b, trace 3).
- **Locale:** `toLowerCase()` without `Locale.ROOT` can produce characters outside a–z (10c).
- **`Character` boxes** are cached only for 0..127; comparing boxes with `==` breaks above that (10c).

## 9. Interview questions with answers
> **In one line:** short questions an interviewer asks about tries, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **What is a trie, and why use it?** A tree of characters where shared prefixes share nodes. Insert, search and prefix queries cost O(word length), independent of the number of words.
2. **Trie vs hash set?** Both give O(L) membership. Only the trie answers prefix queries (count, list, longest prefix) without scanning everything. The hash set uses less memory.
3. **How do you implement `startsWith`?** Walk the prefix; true if you never hit a missing child.
4. **How do you count words with a prefix in O(L)?** Keep a pass counter on each node, incremented during insert.
5. **How do you delete a word?** Walk down decrementing pass counts, clear the end flag, and unlink nodes whose count reaches 0.
6. **Array or map children?** Arrays for a small fixed alphabet (fast, more memory); maps for large or unknown alphabets.
7. **Maximum XOR of two numbers?** Binary trie from the highest bit; for each number, greedily follow the opposite bit. O(n · 32).
8. **Word Search II (many words in one grid)?** Put all the words in a trie and run one backtracking search from each cell, following trie edges, so all words are searched at once and dead prefixes are cut immediately.
9. **What is a radix (compressed) tree?** A trie where single-child chains become one edge with a string label, which saves nodes.
10. **Longest common prefix of a list of words?** Insert them all and walk from the root while a node has exactly one child and isn't a word end. (Or just compare the lexicographically smallest and largest words.)

11. **How many nodes can a trie have?** At most 1 + the total length of all words (every letter can create one node). Shared prefixes make it fewer (10b, trace 8).
12. **Why does autocomplete visit a node before its children?** So a word comes before its longer extensions ("order" before "orders"), which is alphabetical order.
13. **How do you support a `.` wildcard in search?** At a `.`, try every existing child (a small backtracking search); other letters follow one edge.
14. **How do you return the top 3 suggestions by popularity quickly?** Store the top 3 at each node during insert (update along the path), so a query reads one list after walking the prefix.
15. **Why walk the binary trie from the highest bit?** A 1 in a higher bit is worth more than all lower bits together, so the greedy choice at the top is always right.
16. **When is a sorted array better than a trie?** When memory matters and queries are rare: two binary searches count a prefix in O(L log n) with no extra nodes (10c).

## 10. Scenario-based questions
> **In one line:** real work situations where tries decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **The search box must suggest the top 5 product names as the user types; 2 million names, a strict latency budget.**
   A trie whose nodes store a precomputed top-5 list (by popularity) for that prefix. Each keystroke is one step down plus reading the list: no DFS at request time. Rebuild or update the lists offline. For memory, compress single-child chains (radix tree) or use an FST.
2. **Metrics are named like `svc.orders.db.latency`. Ops wants "total series under any prefix" instantly.**
   A trie over **segments** (split on `.`) with `HashMap<String, Node>` children and a pass count on each node. `svc.orders` is two steps down, then one field read.
3. **A firewall must find the most specific rule matching an IPv4 address among 500,000 CIDR rules.**
   Longest prefix match: a binary trie over the 32 address bits. Walk down the address bits and remember the last node that had a rule. 32 steps per lookup. Production systems compress the trie (LC-trie, Patricia).
4. **A log-tagging service checks each line against 50,000 banned phrases and is slow.**
   Checking each phrase separately is O(phrases × line length). Put the phrases in a trie and start a walk from every position in the line (much faster), or build Aho–Corasick, which adds failure links to the trie so one pass over the line finds every phrase.
5. **A trie of 10 million URLs runs out of memory with `Node[128]` children.**
   Most of the 128 slots are empty. Switch to map children or a sorted small array per node, compress chains (radix tree), or store the sorted URLs in an array and answer prefix queries with two binary searches.
6. **"We store blocked words in an `ArrayList` and check each chat message with `message.contains(word)` for every word. With 50,000 blocked words, chat is laggy."**
   That's 50,000 scans of the message per message. Put the blocked words in a trie, then start a walk from each position in the message and stop as soon as no child matches. Each walk is short, so the cost is about message length × longest word, independent of how many words are blocked. For very large lists, the Aho–Corasick automaton (a trie plus "failure links", the same idea as KMP on Day 36) finds every match in one pass.
7. **"Our web framework matches request paths like `/users/{id}/orders` by testing every route pattern in turn, and it's slow with 2,000 routes."**
   Build a trie over path **segments** (`users`, `{id}`, `orders`), with one wildcard child per node. Matching walks segment by segment, trying the exact child before the wildcard: O(number of segments), independent of the number of routes. Many fast routers use this idea in compressed form (radix trees).
8. **"Phone contact search by keypad digits (2 = abc, 3 = def…) must update as each digit is typed."**
   Convert every contact name to its digit string and insert it into a trie over digits, storing at each node (or below it) the contacts that pass through. Typing a digit moves one step down, so each keystroke is O(1) plus the matches you show.

9. **"The autocomplete service crashed on a product called 'iPhone' and the prefix counts are now off by one."**
   `'P' - 'a'` is negative, so the insert threw after raising the counts on the part already walked (10b, trace 7). Normalise with `toLowerCase(Locale.ROOT)`, reject other characters **before** touching the trie, and rebuild the counts.
10. **"Users in Turkey can't find products starting with 'I'."**
    `toLowerCase()` used the server's Turkish locale and turned `I` into dotless `ı` (10c). Use `Locale.ROOT` for keys, and keep a separate display string.
11. **"Prefix counts are too high after a nightly re-import."**
    The import inserted words that were already there, so pass counts went up twice (10b, trace 5). Check the end flag before inserting, or keep a per-word count and only raise pass counts the first time.
12. **"Deleting a discontinued product also removed its variants from search."**
    The delete unlinked the whole path, even though other words ("orders", "ordering") still used it. Only unlink a child whose pass count drops to 0, and for a word that is a prefix of others, only clear the end flag (10b, trace 4).

## 10b. Step-by-step traces you can run (verified on JDK 21)
> **In one line:** eight small programs that print each node and count, so you can check every number in this note yourself.
>
> **Picture:** following the branches of a family tree with your finger.

Eight small runs that print what the trie does inside: the nodes it creates, the counts it keeps, the order autocomplete visits, and three traps.

```java
import java.util.*;                                            // lists

public class Day32Trace {                                      // eight small traces of the trie ideas in this note
    static class Node { Node[] next = new Node[26]; boolean end; int pass; } // the same node as section 3
    static Node root = new Node(); static int nodes = 1;       // the trie and its node count

    static String insert(String w) {                           // insert, describing the path
        StringBuilder sb = new StringBuilder(); Node cur = root; cur.pass++; // start at the root
        for (char ch : w.toCharArray()) {                      // each letter
            int c = ch - 'a';                                  // its slot
            boolean made = cur.next[c] == null;                // does the edge exist yet?
            if (made) { cur.next[c] = new Node(); nodes++; }   // create it
            cur = cur.next[c]; cur.pass++;                     // walk down, count the word
            sb.append(ch).append(made ? "(new," : "(").append("pass ").append(cur.pass).append(") "); // describe
        }
        cur.end = true; return sb.toString().trim();           // mark the word end
    }
    static Node walk(String p) { Node cur = root; for (char ch : p.toCharArray()) { cur = cur.next[ch - 'a']; if (cur == null) return null; } return cur; } // node for prefix p
    static void dfs(Node n, StringBuilder sb, List<String> visits) { // autocomplete DFS, logging every node
        visits.add(sb + (n.end ? "*" : ""));                   // * marks a word end
        for (int c = 0; c < 26; c++) if (n.next[c] != null) { sb.append((char) ('a' + c)); dfs(n.next[c], sb, visits); sb.setLength(sb.length() - 1); } // letter order
    }
    static boolean delete(String w) {                          // delete a word that exists
        Node n = walk(w); if (n == null || !n.end) return false; // not a word: change nothing
        Node cur = root; cur.pass--;                           // the root counts every word
        for (char ch : w.toCharArray()) { int c = ch - 'a'; if (cur.next[c].pass == 1) { cur.next[c] = null; return true; } cur = cur.next[c]; cur.pass--; } // unlink a branch only this word used
        cur.end = false; return true;                          // the word was a prefix of others
    }
    static int countNodes(Node n) { int c = 1; for (Node x : n.next) if (x != null) c += countNodes(x); return c; } // nodes below n

    public static void main(String[] args) {                   // runs the traces
        System.out.println("Trace 1: insert car, cat, do (pass = words through that node)"); // header
        for (String w : new String[]{"car", "cat", "do"}) System.out.println("  " + w + ": " + insert(w)); // the dry run
        System.out.println("  words starting with \"ca\": " + walk("ca").pass + ", nodes: " + nodes); // 2, 7

        System.out.println("Trace 2: word vs prefix"); // header
        for (String q : new String[]{"ca", "car", "cars", "d"}) { Node n = walk(q); System.out.println("  " + q + ": startsWith " + (n != null) + ", contains " + (n != null && n.end)); } // different checks

        System.out.println("Trace 3: autocomplete DFS below \"ord\" (* = a word ends)"); // header
        root = new Node(); nodes = 1;                          // a fresh trie
        for (String w : new String[]{"order", "orders", "ordering", "org", "auth", "author", "audit"}) insert(w); // section 3's words
        List<String> visits = new ArrayList<>(); dfs(walk("ord"), new StringBuilder("ord"), visits); System.out.println("  " + visits); // visit order

        System.out.println("Trace 4: delete \"order\""); // header
        System.out.println("  before: contains order " + (walk("order").end) + ", prefix \"or\" count " + walk("or").pass); // 4 words under or
        delete("order");                                       // remove it
        System.out.println("  after:  contains order " + (walk("order").end) + ", prefix \"or\" count " + walk("or").pass + ", orders still there " + walk("orders").end); // the node stays for orders
        System.out.println("  delete \"ord\" (not a word): " + delete("ord") + ", count still " + walk("or").pass); // nothing changes

        System.out.println("Trace 5: inserting the same word twice"); // header
        root = new Node(); insert("app"); insert("app");       // a duplicate
        System.out.println("  plain insert twice: prefix \"ap\" count = " + walk("ap").pass + " (one distinct word)"); // 2
        root = new Node(); for (String w : new String[]{"app", "app"}) { Node n = walk(w); if (n == null || !n.end) insert(w); } // check first
        System.out.println("  check end first: prefix \"ap\" count = " + walk("ap").pass); // 1

        System.out.println("Trace 6: binary trie, best partner for 5 among {3, 10, 25, 2, 8} (5 bits shown)"); // header
        int[] nums = {3, 10, 25, 2, 8}; int x = 5, res = 0; StringBuilder path = new StringBuilder(); // the question
        List<Integer> alive = new ArrayList<>(); for (int v : nums) alive.add(v); // numbers still matching the chosen path
        for (int b = 4; b >= 0; b--) {                         // highest bit first
            int want = ((x >> b) & 1) ^ 1; final int bb = b;   // the opposite bit
            boolean exists = alive.stream().anyMatch(v -> ((v >> bb) & 1) == want); // is there such a child?
            int go = exists ? want : want ^ 1; if (exists) res |= 1 << b; // follow it if possible
            alive.removeIf(v -> ((v >> bb) & 1) != go);        // stay on that branch
            path.append("bit ").append(b).append(": want ").append(want).append(exists ? " found" : " missing").append(" -> ").append(alive).append("; "); // describe
        }
        System.out.println("  " + path + "\n  best XOR " + res + " with " + alive.get(0)); // 28 with 25

        System.out.println("Trace 7: a letter outside a-z"); // header
        try { root = new Node(); insert("Cat"); } catch (ArrayIndexOutOfBoundsException e) { System.out.println("  insert(\"Cat\") -> " + e.getClass().getSimpleName() + ": " + e.getMessage()); } // 'C' - 'a' = -30
        System.out.println("  normalised: " + insert("Cat".toLowerCase(Locale.ROOT)));  // works

        System.out.println("Trace 8: shared prefixes save nodes"); // header
        root = new Node(); for (String w : new String[]{"aaa", "aab", "aba", "abb", "baa", "bab", "bba", "bbb"}) insert(w); // every 3-letter a/b word
        int shared = countNodes(root);                         // 1 + 2 + 4 + 8
        root = new Node(); for (String w : new String[]{"cat", "dog", "emu", "fox", "gnu", "hen", "owl", "yak"}) insert(w); // no shared first letters
        System.out.println("  8 words of length 3: " + shared + " nodes with shared prefixes, " + countNodes(root) + " with none"); // 15 vs 25
    }
}
```
```text
Trace 1: insert car, cat, do (pass = words through that node)
  car: c(new,pass 1) a(new,pass 1) r(new,pass 1)
  cat: c(pass 2) a(pass 2) t(new,pass 1)
  do: d(new,pass 1) o(new,pass 1)
  words starting with "ca": 2, nodes: 7
Trace 2: word vs prefix
  ca: startsWith true, contains false
  car: startsWith true, contains true
  cars: startsWith false, contains false
  d: startsWith true, contains false
Trace 3: autocomplete DFS below "ord" (* = a word ends)
  [ord, orde, order*, orderi, orderin, ordering*, orders*]
Trace 4: delete "order"
  before: contains order true, prefix "or" count 4
  after:  contains order false, prefix "or" count 3, orders still there true
  delete "ord" (not a word): false, count still 3
Trace 5: inserting the same word twice
  plain insert twice: prefix "ap" count = 2 (one distinct word)
  check end first: prefix "ap" count = 1
Trace 6: binary trie, best partner for 5 among {3, 10, 25, 2, 8} (5 bits shown)
  bit 4: want 1 found -> [25]; bit 3: want 1 found -> [25]; bit 2: want 0 found -> [25]; bit 1: want 1 missing -> [25]; bit 0: want 0 missing -> [25]; 
  best XOR 28 with 25
Trace 7: a letter outside a-z
  insert("Cat") -> ArrayIndexOutOfBoundsException: Index -30 out of bounds for length 26
  normalised: c(new,pass 1) a(new,pass 1) t(new,pass 1)
Trace 8: shared prefixes save nodes
  8 words of length 3: 15 nodes with shared prefixes, 25 with none
```
**What to notice:**
- Trace 1: this is the dry run of section 3, printed by the program. "cat" reuses c and a (their pass becomes 2) and creates only t; 7 nodes in total, including the root.
- Trace 2: "ca" and "d" are prefixes but not words; "cars" is neither. `startsWith` needs only the path, `contains` also needs the end flag.
- Trace 3: the DFS visits a node before its children and children in letter order, so "order" comes before "ordering", which comes before "orders" (`i` < `s`).
- Trace 4: deleting "order" clears one end flag and lowers the counts; the nodes stay because "orders" and "ordering" still use them. Deleting a non-word ("ord") changes nothing.
- Trace 5: inserting a duplicate counts it twice unless you check the end flag first.
- Trace 6: for 5 = 00101, the walk wants 1, 1, 0 in the top three bits and finds 25 = 11001; the last two wanted bits are missing, so the XOR is 11100 = 28.
- Trace 7: `'C' - 'a'` is −30, which crashes the `Node[26]` array; lowercase first (with `Locale.ROOT`). Note that the crash happens after the root's pass count was raised: validate the whole word **before** changing anything.
- Trace 8: 8 words that share prefixes need 15 nodes; 8 words with different first letters need 25.

## 10c. Every built-in method in this note: simple equivalent, time and space
> **In one line:** each library call used here, rebuilt as a few lines of plain Java and checked against the real one.
>
> **Picture:** opening the back of a clock to see the gears that move the hands.

Section 6 explained `ch - 'a'`, `toCharArray`, `setLength` and `append`. Here are the other built-ins the note mentions, written as simple code and checked against the JDK on 500 random cases each, using a dictionary of 500 short words.

```java
import java.util.*;                                            // collections, random

public class Day32Builtins {                                   // simple versions of the other built-ins this note uses, checked against the JDK
    static boolean myStartsWith(String s, String p) {          // String.startsWith: length check, then compare from the front
        if (p.length() > s.length()) return false;             // a longer prefix can't fit
        for (int i = 0; i < p.length(); i++) if (s.charAt(i) != p.charAt(i)) return false; // first mismatch stops
        return true;                                           // O(prefix length)
    }
    static String myLowerAscii(String s) {                     // toLowerCase(Locale.ROOT) for plain ASCII text
        char[] c = s.toCharArray();                            // a copy to change
        for (int i = 0; i < c.length; i++) if (c[i] >= 'A' && c[i] <= 'Z') c[i] += 'a' - 'A'; // shift A-Z by 32
        return new String(c);                                  // O(n)
    }
    static int lowerBound(String[] a, String key) {            // first index with a[i] >= key (binary search)
        int lo = 0, hi = a.length;                             // the answer is in [lo, hi]
        while (lo < hi) { int mid = (lo + hi) >>> 1; if (a[mid].compareTo(key) < 0) lo = mid + 1; else hi = mid; } // halve the range
        return lo;                                             // O(L log n)
    }
    static int prefixCountSorted(String[] sorted, String p) {  // words with prefix p = the range [p, p + '\uffff')
        return lowerBound(sorted, p + Character.MAX_VALUE) - lowerBound(sorted, p); // two binary searches
    }

    public static void main(String[] args) {                   // compare with the JDK
        Random rnd = new Random(32); int ok = 0, total = 0;    // fixed seed, counters
        TreeSet<String> set = new TreeSet<>();                 // the dictionary
        while (set.size() < 500) { StringBuilder sb = new StringBuilder(); for (int i = 1 + rnd.nextInt(5); i > 0; i--) sb.append((char) ('a' + rnd.nextInt(4))); set.add(sb.toString()); } // 500 distinct words over a..d (1,364 are possible)
        String[] sorted = set.toArray(new String[0]);          // already sorted
        for (int k = 0; k < 500; k++) {                        // random checks
            StringBuilder pb = new StringBuilder(); for (int i = rnd.nextInt(4); i > 0; i--) pb.append((char) ('a' + rnd.nextInt(3))); String p = pb.toString(); // a prefix, maybe empty
            int brute = 0; for (String w : sorted) if (w.startsWith(p)) brute++; // count by scanning
            int view = set.subSet(p, true, p + Character.MAX_VALUE, false).size(); // the TreeSet view
            total++; if (prefixCountSorted(sorted, p) == brute && view == brute) ok++; // both fast ways agree with the scan
            String w = sorted[rnd.nextInt(sorted.length)];     // a word
            total++; if (myStartsWith(w, p) == w.startsWith(p)) ok++; // startsWith
            String mixed = rnd.nextBoolean() ? w.toUpperCase(Locale.ROOT) : w + "X"; // some capitals
            total++; if (myLowerAscii(mixed).equals(mixed.toLowerCase(Locale.ROOT))) ok++; // lowercase
            char ch = (char) rnd.nextInt(256); total++; if ((Character.valueOf(ch) == Character.valueOf(ch)) == (ch <= 127)) ok++; // the box cache covers 0..127 only
        }
        System.out.println("all checks: " + ok + "/" + total); // every simple version matched
        System.out.println("prefix \"ab\": " + prefixCountSorted(sorted, "ab") + " words by two binary searches"); // a sample count
        System.out.println("Turkish trap: \"TITLE\".toLowerCase(tr) = " + "TITLE".toLowerCase(Locale.forLanguageTag("tr")) + ", with Locale.ROOT = " + "TITLE".toLowerCase(Locale.ROOT)); // dotless i
    }
}
```
```text
all checks: 2000/2000
prefix "ab": 35 words by two binary searches
Turkish trap: "TITLE".toLowerCase(tr) = tıtle, with Locale.ROOT = title
```
| Built-in | What it does inside | Time | Extra space |
|---|---|---|---|
| `s.startsWith(p)` | length check, then compares characters from the front | O(length of p) | O(1) |
| `s.toLowerCase(Locale.ROOT)` | maps each character to lower case using Unicode rules, not the user's language | O(n) | O(n) new string |
| `TreeSet.subSet(lo, true, hi, false)` | a live view over a range; `size()` walks it | O(log n) to make, O(log n + k) for `size()` | O(1) |
| two binary searches on a sorted array | first index ≥ p, first index ≥ p + `'\uffff'` | O(L · log n) | O(1) |
| `Character.valueOf(c)` | returns a cached box for 0..127, a new box otherwise | O(1) | 16 bytes for a new box |
| `HashMap<Character, Node>.get` | `hashCode` of the box, one bucket, `equals` | O(1) on average | O(1) |

**Worth remembering:** in a Turkish locale, `"TITLE".toLowerCase()` gives a dotless ı, which is not `'i'` and breaks `ch - 'a'`. Always pass `Locale.ROOT` when normalising keys.

## 11. Practice tasks (LeetCode numbers for reference)
> **In one line:** problems to solve on your own so that tries becomes automatic.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

1. Implement Trie (208), Design Add and Search Words Data Structure (211) (`.` wildcard).
2. Replace Words (648), Longest Word in Dictionary (720).
3. Search Suggestions System (1268), Map Sum Pairs (677).
4. Maximum XOR of Two Numbers in an Array (421), Maximum XOR With an Element From Array (1707).
5. Word Search II (212) (trie + backtracking).
6. Palindrome Pairs (336) (hard).

**Practice:** solve [day-32-practice-problems.md](day-32-practice-problems.md), a set of 12 contest-style problems with tested solutions.

## 12. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- Trie: one edge per character; shared prefixes share nodes; an `end` flag marks whole words.
- Insert / search / startsWith / prefix count: O(L), independent of how many words are stored.
- Keep `pass` counts during insert for O(L) prefix counts; DFS in letter order for alphabetical autocomplete.
- `Node[26]` is fast but heavy (measured: about 140 bytes per node, 62 MB for 100,000 random words); maps for big alphabets; sorted arrays or `TreeSet` when memory matters more than speed.
- Binary trie from the highest bit + "prefer the opposite bit" = max XOR in O(n · 31).
- Many patterns in one text: trie (or Aho–Corasick).

**Next:** Day 33, union-find (disjoint set union) for connectivity and Kruskal's minimum spanning tree.
