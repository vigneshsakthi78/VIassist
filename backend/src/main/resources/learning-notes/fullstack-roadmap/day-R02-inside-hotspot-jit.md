# Day R2: Inside HotSpot — Interpreter, Tiered JIT, Inlining, Deoptimization, Escape Analysis, JFR

**Track:** Fullstack roadmap, backend gaps (Month 1: JVM). Practice: [day-R02-practice.md](day-R02-practice.md). Backend index: [INDEX-backend.md](INDEX-backend.md).

**What this day fixes (from [../roadmap-coverage.md](../roadmap-coverage.md), M1 "JIT vs interpreter, HotSpot" = Partly):** tiered C1/C2 compilation, the code cache, inlining, deoptimization, `-XX:+PrintCompilation`, escape analysis and scalar replacement **measured** with allocation counters (with `-XX:-DoEscapeAnalysis` as the control), and reading a JFR file with `jfr summary` / `jfr print` / `jfr view`.

**How this was checked:** every *Real output* block came from small programs compiled and run on the box with **OpenJDK 21.0.13** (HotSpot 64-bit Server VM, 4 compiler threads chosen by ergonomics), in `/tmp/rb/r02` (removed afterwards). Timings (ns, ms) change from run to run and from machine to machine; the **shape** (which is faster, which allocates zero) is what matters. Each timing block is from one run. The first column of `PrintCompilation` (milliseconds since JVM start) also changes each run. JFR prints times in **UTC** (07:00 UTC = 12:30 IST). Anything not run says **from memory, not run on the box**.

**One-line summary of the day:** HotSpot starts by *interpreting* bytecode, counts calls and loop jumps, compiles hot methods first with the quick C1 compiler (with profiling) and then with the optimizing C2 compiler using that profile; C2 bets on the profile (inlining, "only one class ever seen here", "this object never escapes"), and when a bet turns out wrong it **deoptimizes** back to the interpreter and tries again.

---

## Contents
1. Words you need first
2. Interpreter vs JIT: the same program in four modes (real run)
3. Tiered compilation: levels 0–4 and the thresholds (real flags)
4. Reading `-XX:+PrintCompilation` line by line (real run), OSR
5. The code cache (real `-XX:+PrintCodeCache`)
6. Inlining: the mother of all optimizations (real `-XX:+PrintInlining`)
7. Profile-based bets: monomorphic, bimorphic, megamorphic calls (real timings)
8. Deoptimization (real run: "made not entrant")
9. Escape analysis and scalar replacement, measured (real allocation counters)
10. Lock elision (real timings)
11. JFR: recording and reading it like JMC does (real `jfr` output)
12. Built-in explained: `ThreadMXBean.getCurrentThreadAllocatedBytes` and `System.nanoTime`
13. Common mistakes and gotchas
14. Interview Q&A
15. Scenario questions
16. Revision summary

---

## 1. Words you need first

**One line:** a few names that the rest of the day uses.

| Word | Plain meaning |
|---|---|
| **Bytecode** | The instructions inside a `.class` file (`iload`, `invokevirtual`, ...). Not CPU code. |
| **Interpreter** | A loop inside the JVM that reads one bytecode, does it, reads the next. Starts instantly, runs slowly. HotSpot's is a *template interpreter*: each bytecode has a small pre-generated piece of machine code. |
| **JIT (Just-In-Time) compiler** | Turns the bytecode of a hot method into real machine code *while the program runs*. |
| **C1** ("client" compiler) | Fast compiler, light optimizations. Can add **profiling** code. |
| **C2** ("server" compiler) | Slow compiler, heavy optimizations (inlining, escape analysis, loop unrolling, vectorizing). |
| **Tiered compilation** | Using both: interpreter → C1 → C2. On by default since JDK 8. |
| **Profile / MDO** | "MethodData Object": counters the JVM keeps for a method (how often each branch went which way, which classes were seen at each call). C2 reads it. |
| **nmethod** | A compiled method living in the code cache. |
| **Code cache** | The memory area (outside the heap) where compiled machine code lives. |
| **OSR (On-Stack Replacement)** | Switching a method that is *currently running a long loop* from interpreted to compiled code in the middle of the loop. Shown as `%`. |
| **Inlining** | Copying a called method's body into the caller, so there is no call at all. |
| **Deoptimization** | Throwing away compiled code because an assumption broke, and continuing in the interpreter. |
| **Escape analysis (EA)** | C2 working out whether an object can be seen outside the method/thread that created it. |
| **Scalar replacement** | If an object doesn't escape, C2 doesn't create it at all; its fields become plain local variables (registers). |
| **JFR (Java Flight Recorder)** | A built-in, low-overhead event recorder inside the JVM. **JMC** (Java Mission Control) is the GUI that opens `.jfr` files; the `jfr` command line tool does the same in text. |

**Analogy for the whole day: a new waiter in a busy restaurant.** On day one he reads every order slip word by word (interpreter). After a few hundred identical orders he writes himself a quick cheat sheet (C1, and he still keeps a tally of what people really order = profiling). After thousands he memorizes the whole routine and skips steps that "never happen" (C2: "nobody ever orders the vegan option at table 5, so I won't even carry the vegan menu there"). The day someone at table 5 asks for the vegan option, he has to drop the shortcut and go back to reading the slip (deoptimization), then build a new routine that includes it.

---

## 2. Interpreter vs JIT: the same program in four modes (real run)

**One line:** pure interpreting is ~10× slower than JIT here; C1 alone is in between; C2 gives the best final speed.

```java
public class Modes {
  static long collatzSteps(long n) { long c = 0; while (n != 1) { n = (n & 1) == 0 ? n / 2 : 3 * n + 1; c++; } return c; }
  public static void main(String[] a) {
    long t0 = System.nanoTime(), s = 0;
    for (long i = 1; i <= 1_000_000; i++) s += collatzSteps(i);
    System.out.printf("steps=%d time=%d ms%n", s, (System.nanoTime() - t0) / 1_000_000);
  }
}
```

**Real output** (one run each):
```text
-Xint                      steps=131434424 time=3001 ms    ← interpreter only
-XX:TieredStopAtLevel=1    steps=131434424 time=591 ms     ← interpreter + C1 only
-XX:-TieredCompilation     steps=131434424 time=255 ms     ← interpreter + C2 only
(default, tiered)          steps=131434424 time=269 ms     ← interpreter → C1 → C2
```

**Reading it:**
- `-Xint` is ~11× slower than default. This is why "Java is slow" was true in 1996 and isn't now.
- C1 alone (`TieredStopAtLevel=1`) is what some short-lived tools/containers use for **fast startup**: compiles quickly, but the final code is ~2× slower than C2 here.
- `-TieredCompilation` (C2 only) and default are about the same for a 250 ms program. Tiered wins when **startup/warm-up** matters (big apps with thousands of methods: C1 makes them fast quickly while C2 works on the hottest ones).

**Dry run of what the default mode did** (real JFR `jdk.Compilation` events for `collatzSteps`, from section 11):
```text
c1 level 2  isOsr=false codeSize=600 bytes   ← C1, light profiling (C2 queue was busy)
c1 level 3  isOsr=true  codeSize=824 bytes   ← C1 with full profiling, entered mid-loop (OSR)
c1 level 3  isOsr=false codeSize=728 bytes
c2 level 4  isOsr=true  codeSize=280 bytes   ← C2: smaller AND faster code
c2 level 4  isOsr=false codeSize=248 bytes
```
Notice the C2 code is ~3× **smaller** than the C1 profiled code: the profiling counters are gone and the logic is optimized.

---

## 3. Tiered compilation: levels 0–4 and the thresholds (real flags)

**One line:** level 0 interprets, level 3 is C1 with full profiling, level 4 is C2; a method moves up when its call/loop counters cross thresholds.

| Level | Who | Profiling | Typical use |
|---|---|---|---|
| 0 | Interpreter | counts calls + back-edges | every method starts here |
| 1 | C1 | none | **trivial** methods (getters): C2 couldn't do better, so stop here |
| 2 | C1 | only call + back-edge counters | when the C2 queue is long (the JVM waits before full profiling) |
| 3 | C1 | **full** (branches, receiver types) | the normal path to C2 |
| 4 | C2 | none | final, fastest code |

The normal path is **0 → 3 → 4**. Other paths: 0 → 2 → 3 → 4 (C2 busy), 0 → 3 → 1 (trivial method), and back to 0 after a deoptimization.

**Real flags on the box** (`java -XX:+PrintFlagsFinal -version`, trimmed):
```text
     intx CICompilerCount              = 4          {ergonomic}
     intx Tier3InvocationThreshold     = 200
     intx Tier3CompileThreshold        = 2000
     intx Tier3BackEdgeThreshold       = 60000
     intx Tier4InvocationThreshold     = 5000
     intx Tier4CompileThreshold        = 15000
     intx Tier4BackEdgeThreshold       = 40000
     bool TieredCompilation            = true
     intx CompileThreshold             = 10000      ← only used when tiered is OFF
```

**The rule** (the shape of HotSpot's `CompilationPolicy` predicates, *from memory of the HotSpot source, not run on the box*; the numbers above are real). `i` = invocations, `b` = loop back-edges:
```text
go 0 → 3 on a call  if  i >= 200  OR  (i >= 100 AND i + b >= 2000)     (Tier3MinInvocationThreshold = 100)
go 0 → 3 by OSR     if  b >= 60000
go 3 → 4 on a call  if  i >= 5000 OR  (i >= 600 AND i + b >= 15000)    (Tier4MinInvocationThreshold = 600)
go 3 → 4 by OSR     if  b >= 40000
```
In the real JVM these thresholds are also **scaled up** when the compile queues are long, so the exact call number varies. Practice P2 simulates the unscaled rule.

**Dry run:** a method called once with a loop of 70,000 iterations: `i = 1`, so the call rule never fires; at back-edge 60,000 the OSR rule fires → level 3 OSR version; its counters start again in the MDO, and 40,000 more back-edges would be needed for a C2 OSR version.

**What's a back-edge?** A jump backwards in the bytecode — i.e., the end of one loop iteration jumping to the start of the next.

---

## 4. Reading `-XX:+PrintCompilation` line by line (real run), OSR

**One line:** each line is one compile (or one compiled method being thrown away); columns are time, id, flags, level, method, size.

```java
public class Tiers {
  static int square(int x) { return x * x; }
  public static void main(String[] a) {
    long s = 0;
    for (int i = 0; i < 200_000; i++) s += square(i & 1023);
    System.out.println("sum=" + s);
  }
}
```

**Real output** (`java -XX:+PrintCompilation Tiers | grep -E 'Tiers::|sum='`):
```text
24    4       3       Tiers::square (4 bytes)
26    6 %     3       Tiers::main @ 4 (41 bytes)
26    7       3       Tiers::main (41 bytes)
28    8 %     4       Tiers::main @ 4 (41 bytes)
30    6 %     3       Tiers::main @ 4 (41 bytes)   made not entrant
30    5       4       Tiers::square (4 bytes)
30    4       3       Tiers::square (4 bytes)   made not entrant
sum=69701887200
```

| Column | Meaning |
|---|---|
| `24` | ms since JVM start |
| `4` | compile id (they finish out of order: id 5 printed after id 8, because C2 is slower) |
| `%` | **OSR** compile; `@ 4` = bytecode index where the loop starts. Other flags: `s` synchronized, `!` has exception handler, `n` native wrapper, `b` blocking |
| `3` / `4` | tier level |
| `(4 bytes)` | size of the **bytecode**, not machine code |
| `made not entrant` | this compiled version won't be entered by new calls any more (replaced by a better one, or deoptimized). Later it becomes `made zombie` and is freed. |

**Dry run of the story:**
1. `square` reached 200 calls → C1 level 3 (id 4).
2. `main` is called only **once**, but its loop is hot → level 3 **OSR** version (id 6, `%`), entered in the middle of the loop.
3. Still hot → C2 OSR version (id 8, level 4). The C1 OSR version is now useless: `made not entrant`.
4. `square` reached the level-4 rule → C2 (id 5); the C1 version is retired.

**OSR (real run on `Osr.java`, a single `main` with 50 million iterations):**
```text
25    4 %     3       Osr::main @ 4 (37 bytes)
26    5       3       Osr::main (37 bytes)
27    6 %     4       Osr::main @ 4 (37 bytes)
29    4 %     3       Osr::main @ 4 (37 bytes)   made not entrant
77    6 %     4       Osr::main @ 4 (37 bytes)   made not entrant
s=149999997
```
Without OSR, a long loop in `main` would be interpreted forever, because `main` is never called again. The final `made not entrant` at 77 ms is the JVM cleaning up as the loop finishes.

---

## 5. The code cache (real `-XX:+PrintCodeCache`)

**One line:** compiled code lives in a fixed-size off-heap area split into three heaps; if it fills up, the JIT **stops compiling** and your app quietly gets slower.

**Real output** (`java -XX:+PrintCodeCache Modes`, printed at exit):
```text
CodeHeap 'non-profiled nmethods': size=120028Kb used=42Kb max_used=42Kb free=119986Kb
CodeHeap 'profiled nmethods': size=120028Kb used=117Kb max_used=117Kb free=119910Kb
CodeHeap 'non-nmethods': size=5704Kb used=1370Kb max_used=1384Kb free=4333Kb
CodeCache: size=245760Kb, used=1529Kb, max_used=1543Kb, free=244229Kb
 total_blobs=505, nmethods=118, adapters=293, full_count=0
Compilation: enabled, stopped_count=0, restarted_count=0
```

| Segment | Holds |
|---|---|
| `non-nmethods` | interpreter templates, adapters, stubs (JVM's own code) |
| `profiled nmethods` | C1 level 2/3 code (short-lived: replaced by C2) |
| `non-profiled nmethods` | C2 level 4 and C1 level 1 code (long-lived) |

- `ReservedCodeCacheSize = 251658240` (240 MB) on the box (real flag). `SegmentedCodeCache = true`.
- **`full_count`** > 0 or the log line `CodeCache is full. Compiler has been disabled.` = trouble. Fix: `-XX:ReservedCodeCacheSize=512m`, and check for code that generates endless classes (proxies, Groovy scripts, lambdas in a loop via `defineHiddenClass`).
- `UseCodeCacheFlushing = true` (real): cold compiled methods can be evicted to make room.
- Live check on a running JVM: `jcmd <pid> Compiler.codecache` (from memory, not run on the box).
- **Analogy:** a cookbook shelf of fixed width. When it's full, the waiter can't add new cheat sheets; he goes back to reading every order slip for any new dish.

---

## 6. Inlining: the mother of all optimizations (real `-XX:+PrintInlining`)

**One line:** C2 pastes small or hot callees into the caller; that removes call cost **and** lets every other optimization (EA, constant folding, loop optimizations) see across the call.

```java
static int small(int x) { return x + 1; }          // 4 bytes of bytecode
static int big(int x) { int r = x; r = r*31+1; ... r = r*31+64; return r; }   // 511 bytes
static int work(int i) { return small(i) + big(i); }
```

**Real output** (`java -XX:+UnlockDiagnosticVMOptions -XX:+PrintInlining Inline`, trimmed):
```text
  @ 1   Inline::small (4 bytes)   inline (hot)
  @ 5   Inline::big (511 bytes)   hot method too big
  @ 12   Inline::work (10 bytes)   inline (hot)
    @ 1   Inline::small (4 bytes)   inline (hot)
    @ 5   Inline::big (511 bytes)   hot method too big
```

**The rules** (real flag values from the box; the decision order is *from memory, not run*):

| Flag | Value | Rule |
|---|---|---|
| `MaxInlineSize` | 35 | any callee with bytecode ≤ 35 bytes is inlined even if not hot |
| `FreqInlineSize` | 325 | a **hot** callee is inlined if ≤ 325 bytes → `big` (511) is "hot method too big" |
| `MaxInlineLevel` | 15 | at most 15 nested levels |
| `InlineSmallCode` | 2500 | don't inline a callee whose *already compiled* machine code is bigger than this |

**Why it matters for you:**
- Small getters/setters and tiny helpers are **free** after JIT. Don't avoid them for "performance".
- A giant method (a 2,000-line `switch` in a legacy service) is never inlined and C2 may even refuse to compile it: `DontCompileHugeMethods = true` (real flag on the box) with a limit of 8000 bytes of bytecode (`HugeMethodLimit`, a develop-only flag, so the 8000 is from memory, not run on the box) — methods larger than that are **not compiled at all** by default. Split them.
- Equivalent "by hand" of what inlining does:
```java
// before                               // after C2 inlines small()
int work(int i) {                       int work(int i) {
  return small(i) + big(i);               return (i + 1) + big(i);   // no call to small
}                                       }
```

---

## 7. Profile-based bets: monomorphic, bimorphic, megamorphic calls (real timings)

**One line:** at each interface/virtual call C2 looks at which classes the profile saw; 1 or 2 classes → it inlines them behind a quick type check; 3+ → a real virtual call (slower, and no inlining).

```java
interface Op { int apply(int x); }
final class A implements Op { public int apply(int x){ return x + 1; } }   // B: +2, C: +3, D: +4
static int run(Op[] ops) { int s = 0; for (int i = 0; i < ops.length; i++) s = ops[i].apply(s); return s; }
// ops filled with 1, 2, 3 or 4 different classes in rotation
```

**Real output:**
```text
1 receiver type(s): best 0.27 ns per call (x=60000000)
2 receiver type(s): best 0.41 ns per call (x=90000000)
3 receiver type(s): best 2.53 ns per call (x=119994000)
4 receiver type(s): best 2.48 ns per call (x=150000000)
```

| Call site | What C2 generates | Name |
|---|---|---|
| 1 class seen | `if (obj.klass == A) { inlined A body } else deoptimize` | **monomorphic** |
| 2 classes seen | `if A {...} else if B {...} else deoptimize` | **bimorphic** |
| 3+ classes | a vtable/itable lookup and real call; no inlining | **megamorphic** |

(If one class is ≥ 90% of calls — `TypeProfileMajorReceiverPercent = 90`, real flag — C2 can still inline that one and use a virtual call for the rest.)

**Lesson for Spring code:** a `List<Handler>` with 10 different handler classes called in one loop is megamorphic at that call site. That's normally fine (2.5 ns), but it's why "the same benchmark got 10× slower after I added a third implementation" happens.

---

## 8. Deoptimization (real run: "made not entrant")

**One line:** when a C2 bet breaks (a new class shows up, a branch "never taken" is taken, a class is loaded that breaks a "no subclass" assumption), the JVM jumps back to the interpreter, throws the compiled code away, gathers more profile and compiles again.

```java
interface Shape { double area(); }
// total() is warmed up with only Sq objects, then one Circle is put in the array
static double total(Shape[] a) { double t = 0; for (Shape s : a) t += s.area(); return t; }
```

**Real output** (`-XX:+PrintCompilation`, filtered):
```text
33   13       4       Deopt::total (42 bytes)
only Sq, ns per total(): 1001
only Sq, ns per total(): 638
only Sq, ns per total(): 585
=== now a Circle shows up ===
80   13       4       Deopt::total (42 bytes)   made not entrant     ← the bet "only Sq" broke
80   12 %     4       Deopt::total @ 11 (42 bytes)   made not entrant
80   83       4       Deopt::total (42 bytes)                        ← recompiled, now bimorphic
83   84 %     4       Deopt::total @ 11 (42 bytes)
mixed,   ns per total(): 808       ← the deopt + recompile cost shows up once
mixed,   ns per total(): 582
mixed,   ns per total(): 598
```

**The same event as JFR saw it** (real `jfr print --events jdk.Deoptimization`):
```text
jdk.Deoptimization {
  compiler = "c2"
  method = Deopt.total(Deopt$Shape[])
  lineNumber = 5
  bci = 27
  instruction = "invokeinterface"
  reason = "class_check"
  action = "maybe_recompile"
  ...
}
```
`reason = "class_check"`: the inlined type check `klass == Sq` failed. Other reasons you'll see: `unstable_if` (a branch that was never taken got taken), `null_check`, `range_check`, `class_check`, `unloaded` (class not loaded yet when compiled).

**Dry run of a deopt:**
1. C2 compiled `total` assuming every `s` is `Sq` and inlined `s*s`.
2. Element 500 is a `Circle` → the guard `klass == Sq` fails → **uncommon trap**.
3. The JVM rebuilds the interpreter frame from the compiled frame (locals, the loop index) — this is why compiled code keeps "debug info" at every safepoint.
4. Execution continues in the interpreter; `total` is marked `made not entrant`.
5. The profile now has 2 types → recompiled with a bimorphic check.

**Production symptom:** a latency spike shortly after a **new code path** is first used (first request of a new tenant type, first error path), even hours after startup. Repeated "deopt storms" (same method deopting again and again) show up in JFR as many `jdk.Deoptimization` events for one method.

---

## 9. Escape analysis and scalar replacement, measured (real allocation counters)

**One line:** if C2 proves an object never leaves the method (after inlining), it doesn't allocate it at all; you can **see** this as 0 bytes allocated, and the control flag `-XX:-DoEscapeAnalysis` brings the bytes back.

**Three escape states** (C2's terms):

| State | Meaning | Example |
|---|---|---|
| **NoEscape** | only this method (after inlining) ever sees it | `new Point(i, i+1)` used just for `p.x() + p.y()` |
| **ArgEscape** | passed to a method that wasn't inlined, but not stored globally | `log(p)` where `log` is too big to inline |
| **GlobalEscape** | stored in a static/field of an escaping object, returned, or given to another thread | `saved = p` |

What C2 does with each: NoEscape → **scalar replacement** (no object, fields in registers) and lock elision; ArgEscape → still allocated on the heap, but locks on it can be removed; GlobalEscape → nothing.

**Real run 1:**
```java
record Point(int x, int y) {}
static Point saved;
static long noEscape(int n) { long s = 0; for (int i = 0; i < n; i++) { Point p = new Point(i, i + 1); s += p.x() + p.y(); } return s; }
static long escapes(int n)  { long s = 0; for (int i = 0; i < n; i++) { Point p = new Point(i, i + 1); saved = p; s += p.x(); } return s; }
// bytes measured with ThreadMXBean.getCurrentThreadAllocatedBytes() around a 10,000,000-iteration call, after 5 warm-up calls
```
```text
default:
noEscape: 792 bytes for 10,000,000 Points (0.0 bytes each) r=100000000000000
escapes : 240,000,792 bytes for 10,000,000 Points (24.0 bytes each) r=49999995000000
-XX:-DoEscapeAnalysis:
noEscape: 240,000,792 bytes for 10,000,000 Points (24.0 bytes each) r=100000000000000
escapes : 240,000,792 bytes for 10,000,000 Points (24.0 bytes each) r=49999995000000
```
- Default: **10 million `new Point` → 792 bytes** (that's the measuring code itself). The objects were never created.
- With EA off, each Point costs **24 bytes** (12-byte header + 2×4-byte ints = 20 → rounded up to 24). The escaping version costs 24 bytes either way.

**Real run 2: the limits of C2's EA** (5,000,000 iterations each):
```text
                default (EA on)                 -XX:-DoEscapeAnalysis
rareEscape      24.0 bytes per iteration        24.0
smallArray      32.0 bytes per iteration        32.0
smallConst       0.0 bytes per iteration         0.0
bigArray       416.0 bytes per iteration       416.0
```
| Case | Code | Why |
|---|---|---|
| `rareEscape` | escapes only when `i == n-1` | C2's EA is **not flow-sensitive** ("partial escape analysis"): one escaping path makes the object escape on **all** paths. (Graal's compiler does partial EA — from memory, not run on the box.) |
| `smallArray` | `int[4]`, index `i & 3` | arrays are only scalar-replaced if every index is a **constant**; a variable index needs real memory |
| `smallConst` | `int[4]`, `t[0]`, `t[3]` | 0 bytes. **Disclosed surprise:** this was 0 even with EA off. My reading (not proven on the box): C2 forwarded the stored values straight to the loads and the array became dead, so the allocation was removed without needing EA. So this row is not a valid EA control. |
| `bigArray` | `int[100]` | arrays longer than `EliminateAllocationArraySizeLimit = 64` (real flag) are never scalar-replaced. 416 = 16-byte header + 400 bytes. |

**Rules of thumb:**
- Small, short-lived value objects (records, `Optional`, iterators, lambdas capturing locals, builders) inside hot, **inlined** code are often free.
- EA needs inlining first: if `p` is passed to a method that isn't inlined, it's ArgEscape → allocated.
- Don't rely on it for correctness, and don't micro-optimize "to help EA" without measuring with an allocation profiler (JFR `jdk.ObjectAllocationSample`, or the counter used here).

---

## 10. Lock elision (real timings)

**One line:** a lock on an object nobody else can see is pointless, so C2 removes it (needs EA).

```java
for (...) { StringBuffer sb = new StringBuffer(16); sb.append('x').append('y'); s += sb.length(); }   // StringBuffer methods are synchronized
```
**Real output** (best of 8 × 20,000,000 iterations):
```text
default                  best 0.01 ns per iteration (r=320000000)
-XX:-EliminateLocks      best 58.56 ns per iteration (r=320000000)
-XX:-DoEscapeAnalysis    best 19.66 ns per iteration (r=320000000)
```
- Default: 0.01 ns per iteration means C2 removed the locks **and** the buffer **and** basically the whole loop body (it can compute `s += 2` without doing anything per iteration). This is the classic **benchmark trap**: the JIT deleted the work you meant to measure. Use JMH with `Blackhole` for real benchmarks.
- With lock elimination off: 58.56 ns (allocation + two real lock/unlock pairs per iteration).
- With EA off: 19.66 ns. **Honest note:** I expected this to be about as slow as `-EliminateLocks`; it's ~3× faster. I didn't dig into which optimization still applied, so treat the exact gap as unexplained here.

---

## 11. JFR: recording and reading it like JMC does (real `jfr` output)

**One line:** start a recording with one flag, then read it with `jfr summary` (what's in it), `jfr print --events X` (raw events), and `jfr view <name>` (JMC-style tables, JDK 21+).

**Recording:**
```bash
java -XX:StartFlightRecording=filename=m2.jfr,jdk.Compilation#threshold=0ms,jdk.ExecutionSample#period=10ms Modes
# on a running JVM (from memory, not run on the box):
jcmd <pid> JFR.start name=prod duration=60s filename=/tmp/prod.jfr settings=profile
jcmd <pid> JFR.dump name=prod filename=/tmp/now.jfr
```
Real startup message:
```text
[0.288s][info][jfr,startup] Started recording 1. No limit specified, using maxsize=250MB as default.
[0.288s][info][jfr,startup] Use jcmd 2759461 JFR.dump name=1 to copy recording data to file.
```
- `settings=default` (~1% overhead, safe always-on in production) vs `settings=profile` (more events, ~2%). Those overhead figures are Oracle's documented guidance, *from memory, not measured on the box*.
- **Gotcha found on the box:** with `settings=profile` alone, the run had **0** `jdk.Compilation` events, because that event only records compiles longer than a threshold (100 ms in `profile` — from memory). Adding `jdk.Compilation#threshold=0ms` gave 171 events.

**Real `jfr summary m2.jfr` (trimmed):**
```text
 jdk.Compilation                           171          4120
 jdk.ExecutionSample                        23           230
 jdk.Deoptimization                          3            68
```

**Real `jfr view hot-methods m2.jfr`:**
```text
                      Java Methods that Executes the Most

Method                                                          Samples Percent
--------------------------------------------------------------- ------- -------
Modes.main(String[])                                                 12  52.17%
Modes.collatzSteps(long)                                             11  47.83%
```
(`main` shows up so much because after inlining, much of `collatzSteps` runs inside `main`'s compiled code — inlined frames are still reported, but the sampled leaf can land in either.)

**Real `jfr print --events jdk.CodeCacheStatistics` (one of three blocks):**
```text
jdk.CodeCacheStatistics {
  codeBlobType = "CodeHeap 'profiled nmethods'"
  entryCount = 1035
  methodCount = 1035
  unallocatedCapacity = 114.9 MB
  fullCount = 0
}
```

**What to look at in JMC / `jfr view` for a slow service** (from memory, not run on the box): `hot-methods` (CPU), `allocation-by-class` (who allocates), `gc-pauses`, `contention-by-site` (locks, `jdk.JavaMonitorEnter`), `deoptimizations-by-reason`, `exception-count`. Run `jfr view` with no view name to list them all on your JDK.

---

## 12. Built-in explained: `ThreadMXBean.getCurrentThreadAllocatedBytes` and `System.nanoTime`

**One line:** the allocation counter reads one number the JVM already keeps per thread; `nanoTime` reads a monotonic OS clock.

```java
long alloc() {
  return ((com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean()).getCurrentThreadAllocatedBytes();
}
```
**How it works inside (simplified equivalent, from memory of HotSpot):**
```java
// every Java thread allocates from its own TLAB (thread-local allocation buffer): a private chunk of Eden
class JavaThread {
  long allocatedBytes;            // bytes in all TLABs this thread already used up (+ big objects allocated outside TLABs)
  long tlabStart, tlabTop;        // current TLAB: allocation = "bump the top pointer"
  long currentAllocatedBytes() { return allocatedBytes + (tlabTop - tlabStart); }
}
Object allocate(int size) {       // the fast path is ~10 machine instructions
  if (tlabTop + size <= tlabEnd) { long p = tlabTop; tlabTop += size; return objectAt(p); }
  return slowPathNewTlab(size);   // retire TLAB, add its used size to allocatedBytes, get a new chunk
}
```
- **Complexity:** O(1) read. That's why it's perfect for "did this allocate?" tests.
- Only counts **this thread's** heap allocations. Scalar-replaced objects are never allocated, so they never count — exactly what section 9 relies on.
- `System.nanoTime()`: O(1), monotonic (never jumps back, unlike `currentTimeMillis` which follows the wall clock). Only differences between two calls mean anything.

---

## 13. Common mistakes and gotchas

1. **Benchmarking without warm-up**: the first seconds measure the interpreter and C1. Use JMH (warm-up iterations, forks, `Blackhole`).
2. **Dead-code elimination**: if you don't use the result, C2 may delete the work (section 10's 0.01 ns).
3. **Huge methods** (>8000 bytes of bytecode) aren't compiled at all; methods >325 bytes aren't inlined even when hot.
4. **Code cache full** → compilation silently disabled. Watch for the log warning and `full_count`.
5. **Megamorphic call sites** in hot loops (3+ implementations) block inlining and therefore EA.
6. **Expecting EA to be flow-sensitive**: one escaping path = always allocated (C2).
7. **`-Xint` or `TieredStopAtLevel=1` left in a JVM option** from a debugging session → production runs 2–10× slower.
8. **Reading JFR timestamps as IST**: `jfr print` shows UTC.
9. **Default JFR settings hide short compilations**: set `jdk.Compilation#threshold=0ms` when you study the JIT.
10. **Warm-up spikes after deploy**: the first requests run interpreted. Remedies: warm-up traffic before joining the load balancer, CDS/AppCDS for startup, and in newer JDKs AOT cache work (Project Leyden) — from memory, not run on the box.

---

## 14. Interview Q&A

**Q1. Is Java interpreted or compiled?** Both. `javac` compiles to bytecode; at run time HotSpot interprets it first and JIT-compiles hot methods to machine code (C1, then C2).

**Q2. What is tiered compilation?** Using interpreter → C1 (fast compile, with profiling) → C2 (optimizing, using the profile). Levels 0, 1, 2, 3, 4; normal path 0 → 3 → 4.

**Q3. Why not compile everything with C2 at startup (like C++)?** C2 is slow to compile, and its best optimizations depend on the **runtime profile** (which classes appear, which branches are taken). AOT can't know those.

**Q4. What is OSR?** On-Stack Replacement: switching a method from interpreted to compiled code while it's inside a long loop, at a back-edge. Shown with `%` in `PrintCompilation`.

**Q5. What is deoptimization and when does it happen?** Discarding compiled code and continuing in the interpreter when an assumption breaks: a new receiver class at an inlined call (`class_check`), a never-taken branch taken (`unstable_if`), a new subclass loaded that breaks class-hierarchy analysis, a null where none was seen.

**Q6. Why is inlining so important?** It removes call cost and, more importantly, lets C2 optimize across method boundaries (EA, constant folding, range-check elimination).

**Q7. What limits inlining?** `MaxInlineSize` 35 bytes (always), `FreqInlineSize` 325 bytes (hot), `MaxInlineLevel` 15, megamorphic call sites, already-big compiled code (`InlineSmallCode`).

**Q8. What is escape analysis? Does Java do stack allocation?** EA decides if an object is visible outside its method/thread. HotSpot doesn't do literal stack allocation; it does **scalar replacement** (the object is never created; its fields live in registers/stack slots) and lock elision.

**Q9. How did you prove scalar replacement happened?** Measured allocated bytes with `getCurrentThreadAllocatedBytes` around a hot loop: 0 bytes for 10 million `new Point`, and 240,000,792 bytes with `-XX:-DoEscapeAnalysis`.

**Q10. Monomorphic vs megamorphic?** 1 receiver class at a call site (inline with a type guard) vs 3+ (virtual call through vtable/itable, no inlining). Bimorphic = 2 (two guards).

**Q11. What's in the code cache? What if it fills?** Compiled nmethods, adapters, stubs. When full, the JIT stops compiling → performance degrades. Increase `ReservedCodeCacheSize`, look for runaway class generation.

**Q12. What is JFR and how do you use it in production?** A built-in low-overhead event recorder. Start with `-XX:StartFlightRecording` or `jcmd <pid> JFR.start`, dump, open in JMC or `jfr view hot-methods / allocation-by-class / gc-pauses`.

**Q13. Difference between C1 and C2?** C1: fast compile, simple optimizations, can insert profiling. C2: slow compile, aggressive speculative optimizations based on profile.

**Q14. What does `made not entrant` mean?** New calls won't enter that compiled version (replaced or deoptimized); threads already inside finish, then it becomes a zombie and is freed.

---

## 15. Scenario questions

**S1. "Our MACK-SHIP WildFly service is slow for the first 2 minutes after each deploy, then fine."** That's JIT warm-up (interpreter + C1, then C2). Check with JFR `jdk.Compilation` counts over time. Fixes: send warm-up requests before the node takes traffic, make sure no `-Xint`/`TieredStopAtLevel` flags, AppCDS for class loading, and don't scale down to cold nodes during peaks.

**S2. "After 3 days the service got 30% slower and stayed slow; a restart fixes it."** Check the WildFly `server.log` for `CodeCache is full. Compiler has been disabled.` and `jcmd <pid> Compiler.codecache`. Typical cause: dynamic class generation (scripts, proxies) filling the code cache. Fix the leak; raise `ReservedCodeCacheSize` as a stopgap.

**S3. "A benchmark says our new mapper takes 0.01 ns per call."** The JIT deleted the work (dead code). Rewrite in JMH, consume results with `Blackhole`, use `@Fork`, warm-up.

**S4. "Latency spikes when a rare error path runs for the first time."** Deoptimization (`unstable_if`/`class_check`) + recompilation, plus exception-path classes loading. JFR `jdk.Deoptimization` events confirm. Usually harmless; if it's frequent, the code has a branch that flips between "never" and "sometimes".

**S5. "Should we replace our small DTO records with primitives to reduce GC?"** Measure first: in hot inlined code they may be scalar-replaced (0 bytes). Use JFR allocation views to find the real top allocators.

**S6. "A loop over `List<PaymentRule>` with 8 rule implementations is a hotspot."** Megamorphic call site → no inlining. Options: group rules by type and loop per type (each loop monomorphic), or accept it if it's not the real bottleneck.

---

## 16. Revision summary

- Interpreter starts instantly but is ~10× slower (real: 3001 ms vs 269 ms).
- Tiered: 0 interpreter → 3 C1 + profiling → 4 C2. Thresholds (real): 200 calls / 2000 calls+loops for level 3; 5000 / 15000 for level 4; OSR at 60,000 / 40,000 back-edges.
- `PrintCompilation`: time, id, flags (`%` OSR), level, method, bytecode size; `made not entrant` = retired.
- Code cache: 240 MB, 3 segments; full → JIT disabled.
- Inlining: ≤35 bytes always, ≤325 bytes if hot (real `hot method too big` for 511 bytes), depth 15.
- 1–2 receiver types → inlined with guards; 3+ → megamorphic (real 0.27 → 2.5 ns).
- Deopt: guard fails → interpreter → recompile (real `reason = "class_check"`).
- EA: NoEscape → scalar replacement (real 0 bytes vs 24 bytes per Point; EA off brings it back); not flow-sensitive; arrays only with constant indexes and ≤ 64 elements.
- Lock elision needs EA; benchmarks can be deleted by the JIT.
- JFR: `-XX:StartFlightRecording`, `jfr summary`, `jfr print --events`, `jfr view hot-methods`; timestamps in UTC; set `jdk.Compilation#threshold=0ms` to see all compiles.
