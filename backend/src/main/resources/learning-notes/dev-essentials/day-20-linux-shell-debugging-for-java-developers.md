# Dev Essentials Day 20: Linux shell debugging for Java developers (processes and threads, high CPU, deadlocks, OutOfMemoryError, file descriptors and /proc, ports with ss and curl, signals and exit codes, jcmd/jstack/jstat, disk, and log one-liners with grep/awk/sed/sort)

**Goal:**
- Debug a misbehaving Java service on a Linux server **with only a terminal**: find the busy thread, the deadlock, the memory problem, the leaked files, the port clash, the slow endpoint, the full disk.
- Use the JDK tools (`jps`, `jstack`, `jcmd`, `jstat`, heap dumps) together with Linux tools (`ps`, `top`, `ss`, `curl`, `/proc`, `df`, `du`, `find`).
- Read **exit codes and signals** (137, 143, 127, 126, 124) and know what killed a process.
- Answer log questions in seconds with **grep, awk, sed, sort, uniq, cut** pipelines, and know their traps (fields that contain spaces, locale-dependent sorting, `$?` of a pipeline).
- Ready for: "A Java process is at 100% CPU, what do you do?", "How do you find a deadlock?", "The container exits with 137, why?", "How do you see open files without lsof?", "Port already in use, what now?", "How do you find the top errors in a 2 GB log?", "Difference between SIGTERM and SIGKILL?", "What does `kill -3` do to a JVM?".

**How this relates to the others:** you read WildFly `server.log` files at Solverminds (the `mack-ship-log-analysis` work); today turns that into repeatable commands. [Day 2](day-02-kubernetes-for-spring-boot-apps.md) covered `kubectl logs/exec/describe`; inside the pod these are the commands you run. [Day 16](day-16-kafka-hands-on.md) and [Day 18](day-18-elasticsearch-as-a-working-tool.md) started real servers with background processes and PID files; today explains those tools. Day 21 goes one layer down to DNS, TLS and HTTP.

**How this was verified, honestly:**
- `lab.sh` (bash 5.2.37, GNU coreutils 9.7, GNU grep 3.11, mawk 1.3.4, procps `ps`/`top`, `ss`, curl, JDK 21.0.13.1) runs a deliberately broken program `Trouble.java` in five modes (a spinning thread, a deadlock, a memory leak, a file-descriptor leak, an HTTP server on 127.0.0.1 with a slow endpoint) and investigates each with real tools. It prints no PIDs, timings or addresses, and kills everything it starts, so **6 runs gave the same md5 (`932e73ca`)**.
- **Not on this box:** `lsof`, `strace`, `htop`, `iostat`, `perf`, `gdb`, `tcpdump`, `dig`. The lab uses `/proc` instead; their usage below is **from memory, not run on the box**. The same for `systemctl`/`journalctl` on a real server (the box has the commands but no service of ours).
- `xcheck.py`: the four log questions of `stats.sh` (**the real awk/sed/sort/uniq pipeline**) vs `LogStats.java` vs plain Python on **400 random WildFly-style logs (65,302 lines): 0 differ** on every pair; damage test (every 100th Java answer spoiled): **exactly 4** caught; seed 77 (400 logs, 60,252 lines): **0 differ**.
- **Practice:** 12 problems; the 6 Java solutions match independent Python on **6,000 random inputs (0 mismatches)**; C1 matches the exit status of **22 real signals** sent to a process and bash's `kill -l` names, C2 matches real `chmod` + `stat -c %A` (0/1,000), C4 matches **real GNU `sort`** (0/1,000), C6 matches **real GNU `grep -n -B -A`** (0/1,000); planted bugs caught **410 / 39 / 285 / 308 / 366 / 112**, each equal to its Python bug model (500/500).
- **Fixes after a run (disclosed):**
  - Section 2's first version followed old tutorials: convert the thread id to hex and `grep nid=0x...`. On JDK 21 that found **nothing**: the real `jstack` line was `"hot-loop" #20 [2641449] daemon ... nid=2641449 runnable`, the nid is printed in **decimal** (and the Linux thread id is also shown in brackets). The lab now shows both: the hex grep matches 0 lines, the decimal grep 1.
  - `grep -o MaxHeapSize=` matched twice (`SoftMaxHeapSize` contains it); anchored to `^-XX:MaxHeapSize=`.
  - A line printing TCP connection states (`CLOSE-WAIT`, `FIN-WAIT-1`, `TIME-WAIT` counts) changed between runs (timing), so I print only the listening socket count and explain the states in prose.
  - Two labels fixed ("-newer" that wasn't used; a `1` printed instead of "yes").
  - Practice C6: my first rule printed grep's `--` group separator only when the context was above 0; **real GNU grep printed `--` even with `-B 0 -A 0`** (52 of 1,000 differed). Spec, solution and model changed to match real grep.
  - Practice C1: the real-signal check showed **SIGQUIT (3) did not end** a background `sleep` started by a non-interactive bash (it slept the full 30 s and exited 0; my guess is bash's rule that background jobs ignore SIGQUIT when job control is off, cause not confirmed), so signal 3 is left out of that check. The C1 bug model first differed from the Java mutant on 14 inputs (status 159); the model was rewritten to describe the same bug.
  - Practice C4: 2 "differences" were my harness stripping a trailing **empty line** from `sort`'s output; fixed in the harness.

---

## 1. Words you need today
> **In one line:** a running program is a **process** with an id (PID); inside it, **threads** do the work; the kernel shows everything about them under `/proc`.
>
> **Picture:** a factory (process) with workers (threads); `/proc` is the glass wall you can look through.

- **Shell:** the program that reads your commands (`bash`). **Terminal:** the window it runs in.
- **Process / PID:** a running program and its number. **PPID:** the parent's PID.
- **Thread / TID:** a worker inside a process; on Linux each Java thread is a kernel thread with its own TID (also called LWP, light-weight process).
- **Signal:** a small message the kernel delivers to a process (`SIGTERM` = please stop, `SIGKILL` = die now, `SIGQUIT` = for a JVM, print a thread dump).
- **Exit status:** a number 0–255 a process returns; 0 = success. Killed by signal n → the shell shows **128 + n**.
- **File descriptor (fd):** a small number for an open file, socket or pipe. Every process has a limit (`ulimit -n`).
- **`/proc/<pid>/`:** a virtual folder the kernel fills with facts about a process: `cmdline`, `environ`, `fd/`, `limits`, `status`, `task/` (threads), `maps`.
- **Port / socket:** a TCP endpoint (`127.0.0.1:8080`). **Listening** = waiting for connections.
- **stdin / stdout / stderr:** input, normal output, error output (fds 0, 1, 2). **Pipe `|`:** connects one command's stdout to the next one's stdin. **Redirect:** `>` file, `2>&1` stderr to where stdout goes.
- **Thread dump:** the stack of every thread at one moment (`jstack`, `jcmd Thread.print`, `kill -3`).
- **Heap dump:** a snapshot of all Java objects (`.hprof` file) for memory analysis in Eclipse MAT or VisualVM.
- **RSS:** resident set size, the RAM a process really uses. **Virtual size:** address space reserved (can be much bigger).
- **Load average:** the average number of runnable (and uninterruptible) tasks over 1, 5, 15 minutes (`uptime`).

## 2. The debugging order (a runbook you can say in an interview)
> **In one line:** **look before you touch**: is it alive, is it busy, is it waiting, is it out of something (memory, files, disk, ports), what do the logs say; collect evidence (thread dumps, heap dump) **before** restarting.
>
> **Picture:** a doctor checks pulse, temperature and blood test before operating.

1. **Is it running and what is it?** `jps -l`, `ps -ef | grep java`, `cat /proc/<pid>/cmdline | tr '\0' ' '` (the real flags), `systemctl status wildfly` / `kubectl get pods`.
2. **Is the machine OK?** `uptime` (load), `free -m` (memory), `df -h` (disk), `top` (who uses CPU and memory).
3. **CPU high?** Section 3 (`ps -L` / `top -H`, then `jstack`, decimal nid).
4. **Stuck / slow?** Thread dumps 3 times, 5–10 s apart (Section 4): the same threads in the same place = stuck; `BLOCKED` on a lock; waiting on a DB socket read.
5. **Memory?** `jstat -gcutil <pid> 1000` (old gen near 100% and full GCs climbing), `jcmd <pid> GC.heap_info`, `jcmd <pid> GC.class_histogram | head`, heap dump (Section 5).
6. **Out of files / connections?** `ls /proc/<pid>/fd | wc -l` vs `Max open files` (Section 6), `ss -tanp` (Section 7).
7. **Network?** `curl -v`, `ss -ltnp`, DNS and TLS (Day 21).
8. **Logs:** `grep`, `awk`, `sort | uniq -c` (Section 10), around the time the problem started.
9. **Only then** restart, and write down what you saw.

## 3. High CPU: which thread? (Section 2 of the output)
> **In one line:** find the hottest **thread** with `ps -L` or `top -H`, then find that thread in a `jstack` dump by its id: on JDK 21 the `nid` is the **decimal** Linux thread id.
>
> **Picture:** the factory's electricity bill is high; you walk the floor with a meter to find which worker's machine is running hot.

Real output:
```
hottest Linux thread name (comm): hot-loop | its CPU above 50%: yes | idle-* threads near 0%: yes
old tutorials: convert the TID to hex and grep nid=0x...: matches 0 line(s) on JDK 21
JDK 21 prints nid in DECIMAL (and the TID again in [brackets]): matches 1 line(s)
that line, cleaned: "hot-loop" daemon runnable
its state: java.lang.Thread.State: RUNNABLE | top frame: at Trouble.lambda$main$0(Trouble.java:17)
top -H shows per-thread rows; header fields: PID USER %CPU COMMAND
kill (SIGTERM) -> exit status 143
```
**Step by step:**
1. `top` (or `ps -eo pid,pcpu,comm --sort=-pcpu | head`) → the java PID with high CPU.
2. `ps -L -o tid,pcpu,comm -p <pid> | sort -k2 -nr | head` (or `top -H -p <pid>`) → the hottest TID. The `comm` column already shows the Java thread name (first 15 characters), here `hot-loop`, because the JVM names its kernel threads.
3. `jstack <pid> | grep -A 15 "nid=<TID> "` → the stack: `RUNNABLE` at `Trouble.java:17`, the busy loop.
4. Take **2–3 dumps** a few seconds apart: a thread always `RUNNABLE` in the same method is your loop; different places each time is just busy work.
- **On JDK 8–17 (from memory)** the nid was hexadecimal (`nid=0x2851`), hence the classic `printf '%x' <TID>` step; JDK 21 printed decimal on this box (real). Check which one your version prints before grepping.
- **Common causes:** an infinite loop (a `while` on a condition another thread never sets, missing `volatile`), a busy-wait, regex catastrophic backtracking, a huge sort or JSON serialisation, **GC threads** (`GC Thread#0`, `G1 Conc#0` at the top = memory pressure, go to Section 5), `HashMap` corruption under concurrent writes (old JDKs looped forever).
- **Built-in inside:** `ps` reads `/proc/<pid>/task/<tid>/stat` (CPU ticks) and `comm`; `jstack` attaches to the JVM (the attach API: a socket file in `/tmp`, so it must run as the **same user** as the JVM) and asks it to print all threads at a safepoint.

## 4. Deadlocks and stuck threads (Section 3 of the output)
> **In one line:** `jstack` detects Java-level deadlocks for you and prints who holds what and who waits for what.

Real output (addresses masked):
```
jstack says: 1 deadlock section(s)
"worker-A":
  waiting to lock monitor 0x... (a java.lang.Object),
  which is held by "worker-B"
"worker-B":
  waiting to lock monitor 0x... (a java.lang.Object),
  which is held by "worker-A"
jcmd Thread.print agrees: 1
the program printed: '' (nothing: both threads wait forever)
kill -9 (SIGKILL) -> exit status 137
```
- **Why it happened:** worker-A locks `accounts` then wants `ledger`; worker-B locks `ledger` then wants `accounts`. Each waits for the other forever (practice C3 finds such cycles in a "who waits for whom" list).
- **Fix:** always take locks in **one global order**, or use `tryLock(timeout)` from `ReentrantLock`, or avoid holding a lock while calling out.
- **Thread states in a dump:** `RUNNABLE` (running or in native I/O: a thread reading a socket shows RUNNABLE in `socketRead0`), `BLOCKED` (waiting to enter a `synchronized` block), `WAITING` / `TIMED_WAITING` (in `wait()`, `park()`, `sleep()`, e.g. idle pool threads).
- **The more common "stuck" in real apps:** all 200 HTTP worker threads `WAITING` for a DB connection from an exhausted pool (HikariCP `getConnection`), or `RUNNABLE` in `socketRead0` on a DB/HTTP call **without a timeout**. Fix: timeouts everywhere, pool sizing, find the slow query (Day 10).
- **Database deadlocks** are different (the database detects them and kills one transaction, `Deadlock found when trying to get lock` in MySQL).

## 5. OutOfMemoryError (Section 4 of the output)
> **In one line:** decide in advance how the JVM should die (`-XX:+ExitOnOutOfMemoryError`) and leave evidence behind (`-XX:+HeapDumpOnOutOfMemoryError`); a half-dead JVM that keeps running is the worst case.

Real output:
```
plain: exit 1 | last line: Exception: java.lang.OutOfMemoryError thrown from the UncaughtExceptionHandler in thread "
-XX:+ExitOnOutOfMemoryError: exit 3 | Terminating due to java.lang.OutOfMemoryError: Java heap space
-XX:+HeapDumpOnOutOfMemoryError: exit 1 | dump written: yes | bigger than 30 MB (the 64 MB heap was full): yes
  starts with the HPROF magic: JAVA PROFILE 1.0.2
```
- **Plain:** the main thread died; even printing the error failed ("thrown from the UncaughtExceptionHandler": no heap left to build the message). In a server with many threads, **only the thread that hit the OOM dies**; the JVM can stay up, broken. That's why production flags are: `-XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=/var/dumps -XX:+ExitOnOutOfMemoryError` (then the container or systemd restarts it). The dump is about as big as the heap: make sure the disk has room (practice A2).
- **Kinds of OOM** (the message tells you): `Java heap space` (objects), `GC overhead limit exceeded` (98% time in GC), `Metaspace` (too many classes, often redeploys in WildFly leaking classloaders), `unable to create native thread` (thread or process limit, `ulimit -u`, or memory), `Direct buffer memory` (NIO/Netty), and the **Linux OOM killer** (the JVM gets `SIGKILL`, exit **137**, no Java message at all: check `dmesg` or `kubectl describe pod` → `OOMKilled`).
- **Heap vs container memory:** the heap is only part of the JVM's memory (plus metaspace, thread stacks, code cache, direct buffers, GC structures). In a 1 GB container, `-Xmx1g` will be OOM-killed; use `-XX:MaxRAMPercentage=75` (the JVM reads the cgroup limit) (from memory).
- **Analysing a heap dump:** open the `.hprof` in Eclipse MAT → "Leak Suspects" / dominator tree: the biggest retained object is usually a `static` collection or a cache without limits (the lab's `static List<byte[]> LEAK`). `jcmd <pid> GC.class_histogram` is a quick live alternative (counts per class) (from memory, the command exists: Section 9).

## 6. File descriptors and /proc (Section 5 of the output)
> **In one line:** every open file and socket is an fd; leaking them ends in `Too many open files`; `/proc/<pid>/fd` shows them all, no `lsof` needed.

Real output:
```
open fds pointing at /etc/hostname: 300 | total fds above 300: yes
the limit for this process (Max open files, soft): 524288 | same as ulimit -n in this shell: yes
what /proc/<pid> also tells you: cmdline environ fd limits maps status task
cmdline: java -cp $CP Trouble fd 300
status has VmRSS: 1 | threads (task dirs) more than 10: yes
```
- `ls -l /proc/<pid>/fd` lists symlinks like `57 -> /etc/hostname` or `58 -> socket:[123456]`. Count by target: `ls -l /proc/<pid>/fd | awk '{print $NF}' | sort | uniq -c | sort -nr | head`.
- **The leak:** `new FileInputStream(...)` never closed. In Java: **try-with-resources** (`try (var in = Files.newInputStream(p)) { ... }`); also HTTP responses, JDBC `ResultSet`/`Statement`/`Connection`, `Files.lines()` / `Files.list()` streams (they hold a directory or file open until closed).
- **Limits:** `ulimit -n` (soft, per process), `/proc/<pid>/limits`; systemd services use `LimitNOFILE=` (from memory). The box's 524,288 is generous; many servers default to 1,024, and a busy app server needs tens of thousands (each socket counts).
- **Other `/proc` facts:** `status` (VmRSS = RAM, Threads, State), `environ` (environment, `tr '\0' '\n'`: check what the process really got, not what your shell has), `task/` (one folder per thread), `maps` (memory mappings), `cwd` and `exe` symlinks.
- **lsof equivalents (from memory):** `lsof -p <pid>` ≈ `ls -l /proc/<pid>/fd`; `lsof -i :8080` ≈ `ss -ltnp 'sport = :8080'`; `lsof +L1` finds deleted-but-open files (a deleted 20 GB log still filling the disk until the process closes it: `ls -l /proc/<pid>/fd | grep deleted`).

## 7. Ports, connections and HTTP (Section 6 of the output)
> **In one line:** `ss` shows who listens and which connections exist; `curl` talks HTTP and tells you status, headers and timings; its exit code says what went wrong.

Real output:
```
ss -ltnp: LISTEN 127.0.0.1:18920 by "java"
second copy on the same port: exit 1 | java.net.BindException: Address already in use
curl -sv /ok status line: < HTTP/1.1 200 OK
curl /slow: status 200 | took 2 s or more: yes
curl --max-time 1 /slow -> curl exit code 28 (28 = timeout)
curl to a closed port -> curl exit code 7 (7 = could not connect)
listening sockets on the port (ss -tan state listening): 1
```
- **`ss -ltnp`**: `-l` listening, `-t` TCP, `-n` numbers (no DNS lookups), `-p` process (needs the same user or root). `Address already in use` → `ss -ltnp 'sport = :8080'` shows who has it (an old instance that didn't stop, or another app). Check the bind address: `127.0.0.1:8080` is reachable only from the same machine; `0.0.0.0:8080` / `*:8080` from everywhere.
- **Connection states (from memory, seen fleetingly in the lab's first draft):** `ESTABLISHED` (open), `TIME-WAIT` (the side that closed first waits ~60 s; thousands of them = no connection reuse/keep-alive), `CLOSE-WAIT` (the **other side closed and your app hasn't**: piles of CLOSE-WAIT = your code doesn't close connections/responses), `SYN-SENT` (trying to connect, firewall?). `ss -tan state close-wait | wc -l`.
- **curl** for debugging: `-v` (request and response headers, TLS details), `-s -o /dev/null -w '%{http_code} %{time_connect} %{time_starttransfer} %{time_total}\n'` (where the time goes), `--max-time`, `-H 'Authorization: Bearer ...'`, `-d @body.json`, `-k` (skip TLS verify: only for testing). Exit codes: 6 couldn't resolve host, 7 couldn't connect, 28 timeout, 35 TLS handshake, 52 empty reply, 56 connection reset.
- **Inside a container without curl:** `bash -c 'exec 3<>/dev/tcp/host/8080'` tests a TCP connect (bash feature, from memory), or `wget -qO- ...`.

## 8. Signals and exit codes (Sections 2, 3 and 7 of the output)
> **In one line:** exit 0 = success, 1–125 = the program's own error codes, 126 = not executable, 127 = command not found, 128 + n = killed by signal n (137 = SIGKILL, 143 = SIGTERM).

Real output:
```
kill -3 (SIGQUIT): thread dump printed to the program's own stdout: 1 | still running: yes
kill -TERM -> 143 (128 + 15)
exit 3 -> 3
command not found -> 127
file not executable -> 126
timeout 1 sleep 5 -> 124 (124 = timed out)
kill -9 sleep -> 137 (128 + 9; the Linux OOM killer also sends SIGKILL, so a container that exits 137 was often OOM-killed)
false | true -> $? = 0 but PIPESTATUS = 1 0
```
- **SIGTERM (15)** = polite stop: the JVM runs **shutdown hooks** (Spring closes the context, finishes requests if graceful shutdown is on, Kafka consumers commit) and exits 143. Kubernetes sends SIGTERM, waits `terminationGracePeriodSeconds` (30 s default), then SIGKILL (Day 2).
- **SIGKILL (9)** can't be caught: no hooks, no cleanup, possibly half-written files. `kill -9` is the last resort, not the first.
- **SIGQUIT (3)** on a JVM = **thread dump to the JVM's stdout** (so it lands in `server.log`/console log or `kubectl logs`), the process keeps running. Handy when `jstack` can't attach (different user, container).
- **SIGINT (2)** = Ctrl+C (exit 130). **SIGHUP (1)** = terminal closed (`nohup` ignores it). **SIGSEGV (11)** = a crash in native code (exit 139, look for `hs_err_pid*.log`).
- **Pipelines:** `$?` is the exit status of the **last** command (`false | true` → 0). Use `set -o pipefail` in scripts (and `set -euo pipefail` at the top of every serious script) or `${PIPESTATUS[@]}`.
- **`timeout 30 cmd`** kills a command after 30 s (exit 124): wrap anything in scripts that can hang.
- Practice C1 decodes any status; it matched real signals sent to a process.

## 9. Asking the JVM: jcmd, jstat, jps (Section 8 of the output)
Real output:
```
jps sees it: 1
MaxHeapSize from jcmd VM.flags: -XX:MaxHeapSize=268435456 (256 MB = 268435456) | G1: 1
java.version from jcmd VM.system_properties: java.version=21.0.13.1
jstat -gcutil columns: S0 S1 E O M CCS YGC YGCT FGC FGCT CGC CGCT GCT
jcmd GC.heap_info first word: garbage-first heap
jcmd commands available include: GC.class_histogram GC.heap_dump JFR.start Thread.print VM.native_memory
```
- **`jcmd <pid> help`** lists everything. The ones to remember: `Thread.print` (= jstack), `GC.heap_info`, `GC.class_histogram` (objects per class, live), `GC.heap_dump /path/file.hprof` (dump without waiting for an OOM; pauses the app), `VM.flags` (the real flags, defaults included), `VM.system_properties`, `VM.native_memory summary` (needs `-XX:NativeMemoryTracking=summary` at start), `JFR.start duration=60s filename=rec.jfr` (Java Flight Recorder: a low-overhead profile you open in JDK Mission Control).
- **`jstat -gcutil <pid> 1000`** prints a line per second: S0/S1/E/O = survivor, eden, old gen % used; M/CCS = metaspace; YGC/FGC = young/full GC counts; GCT = total GC seconds. Old gen stuck near 100% with FGC rising = leak or heap too small.
- **The JDK tools must run as the same user as the JVM**, and in containers you may need the JDK (not just a JRE) in the image, or `kubectl debug` with an ephemeral container (from memory).

## 10. Logs: grep, awk, sed, sort, uniq (Section 1 of the output)
> **In one line:** `grep` finds lines, `awk` picks fields and does arithmetic, `sed` edits text, `sort | uniq -c | sort -nr` counts and ranks: together they answer most log questions in one line.
>
> **Picture:** a sieve (grep), scissors (cut/awk), a pen (sed), and a tally sheet (sort | uniq -c).

The WildFly-style line format of the generated log (`mklog.py`):
```
2026-12-09 01:28:26,071 INFO  [com.solverminds.dms.SearchService] (default task-7) REQ GET /dms/api/docs 200 2010ms
```
Real output (a 500-line log):
```
lines: 500 | ERROR lines: 42 | first OOM at line: 42
levels: DEBUG=42 ERROR=42 INFO=361 WARN=55
top errors: java.sql.SQLTimeoutException=19 java.lang.NullPointerException=9 org.elasticsearch.ElasticsearchStatusException=7
p95 ms: 2148
5xx: /dms/api/docs=14 /dms/api/vessels=10 /dms/api/upload=9 /dms/api/search=6 /dms/health=4
errors per hour: 00h=1 01h=2 02h=1 ... 16h=5 ... 20h=4 ...
the fixed-field trap, awk '{print $7}' on ERROR lines: [Pool]=12 [query]=8 [-]=6
slowest 3 requests: /dms/api/docs 2617ms | /dms/api/search 2566ms | /dms/api/search 2524ms |
lines between 01:00 and 01:59 (string compare on the time field): 29
```
**The one-liners** (all in `stats.sh` and `lab.sh`, Section 13):
- Count per level: `awk '{print $3}' server.log | sort | uniq -c`. awk splits on **runs of spaces**, so WildFly's padding (`INFO  [`) doesn't create empty fields (`cut -d' ' -f3` **would**: cut splits on every single space).
- Top errors: `awk '$3=="ERROR"' f | sed 's/^[^)]*) //' | grep -E '^[a-zA-Z.]+(Exception|Error):' | cut -d: -f1 | sort | uniq -c | sort -k1,1nr -k2,2 | head -3`.
- **The fixed-field trap (real):** "the exception is field 7" works for `(main)` but the thread names `(default task-7)`, `(EJB default - 3)`, `(ServerService Thread Pool -- 12)` contain spaces, so `$7` gave `Pool`, `query`, `-`: garbage that **looks** like an answer. Cut on a delimiter that can't appear in the earlier fields (here: everything after the first `) `), and sanity-check a few raw lines.
- p95: `sed -n 's/.* \([0-9]*\)ms$/\1/p' f | sort -n | awk '{a[NR]=$1} END {print a[int((NR*95+99)/100)]}'` (nearest rank: the ⌈0.95·N⌉-th value).
- Time windows: the time field compares correctly **as a string** because it's fixed-width (`$2 >= "01:00" && $2 < "02:00"`); dates in `dd/MM/yyyy` would not.
- Context: `grep -n -B1 -A1 -m1 OutOfMemoryError f` (practice C6 reproduces exactly which lines grep prints, including `--` between groups, checked against real grep).
- More you'll use: `grep -c` (count), `-i` (ignore case), `-v` (invert), `-E` (regex alternation `'ERROR|WARN'`), `-r` (recursive), `-l` (file names only), `zgrep` on `.gz` rotated logs, `tail -f server.log | grep --line-buffered ERROR`, `less +F`, `awk -F'|'` for other separators, `sort -t' ' -k3,3nr` (practice C4, checked against real sort), `uniq` only merges **adjacent** lines (always `sort` first), `xargs`, `wc -l`, `head`/`tail -n`.
- **Locale trap:** `sort` and `[a-z]` follow the locale; in `en_US.UTF-8` the order mixes upper and lower case differently from `C`. Scripts that must give the same answer everywhere set `LC_ALL=C` (all of today's scripts do). This box only has the `C`, `C.utf8` and `POSIX` locales, so I couldn't show the difference here (from memory).
- **Big files:** `grep` and `awk` stream (O(n) time, O(1) memory except for counting maps); `sort` spills to temporary files for files larger than memory (`-S` buffer, `-T` temp dir, from memory). A 2 GB log is seconds to a minute, not a problem. Don't open it in `vi`.

## 11. Disk (Section 9 of the output)
Real output:
```
du -ab | sort -nr | head -4:
3501200	disk
3000000	disk/dumps
3000000	disk/dumps/heap.hprof
501200	disk/logs
find -size +1M: disk/dumps/heap.hprof
df -h header: Filesystem Size Used Avail Use% Mounted on
```
- **`df -h`**: free space per filesystem (and `df -i` for **inodes**: millions of tiny files can fill a disk that still shows free space).
- **`du -sh /var/log/* | sort -h`** or `du -ab dir | sort -nr | head` (practice C5 aggregates per top-level folder): what's big. `find / -xdev -type f -size +500M` for huge files.
- The usual suspects on a Java server: old heap dumps, `hs_err_pid*.log`, unrotated `server.log` (WildFly's periodic rotating handler keeps them forever unless you clean up), core dumps, Docker images (`docker system df`), deleted-but-open files (Section 6).
- **Freeing space safely:** compress or move old logs; to empty a log a process still writes to, **truncate** it (`: > server.log` or `truncate -s 0`) instead of `rm` (rm frees nothing while the process holds it open).

## 12. Other everyday commands (from memory, not run on the box except where marked)
- `systemctl status|start|stop|restart wildfly`, `journalctl -u wildfly --since "10 min ago" -f`, `journalctl -k | grep -i oom` (OOM-killer messages), `dmesg -T | tail`.
- `free -m` (look at **available**, not free: Linux uses spare RAM for file cache), `vmstat 1` (r = run queue, si/so = swapping, wa = I/O wait), `uptime` (load vs number of cores: load 8 on 8 cores is full, `nproc` showed 8 on this box), `iostat -x 1` (disk busy %).
- `strace -f -p <pid> -e trace=network` (system calls: what a stuck process is doing), `perf top`, `async-profiler` (the best Java CPU/alloc profiler, from memory), `tcpdump -i any port 8080 -A`.
- `chmod 750 file` / `chmod u+x` / `chown app:app` (practice C2, checked against real chmod), `sudo -u app jstack <pid>`, `id`, `umask`.
- `nohup cmd > out.log 2>&1 &` (keep running after logout), `jobs`, `fg`, `disown`, `screen`/`tmux` for long sessions.
- `scp`/`rsync -avz` to copy logs and dumps off a server; `tar czf logs.tgz logs/`.
- `watch -n 2 'ss -tan | wc -l'` to watch a number change.

## 13. The lab files
**`Trouble.java`** (the broken program):
```java
import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.*;
import java.util.*;

// Day 20: a deliberately broken Java program, one problem per mode, to practise Linux + JDK debugging tools on.
//   cpu       one thread named "hot-loop" spins forever, the others sleep
//   deadlock  threads "worker-A" and "worker-B" take two locks in opposite order
//   leak      keeps adding 1 MB arrays to a list until the heap is full (run with a small -Xmx)
//   fd        opens N files and never closes them, then waits
//   port P    serves HTTP on 127.0.0.1:P; /slow sleeps 2 s, /ok answers at once
public class Trouble {
    static final List<byte[]> LEAK = new ArrayList<>();
    public static void main(String[] a) throws Exception {
        switch (a[0]) {
            case "cpu" -> {
                Thread t = new Thread(() -> { long x = 0; while (true) { x += System.nanoTime() % 7; if (x == 42) System.out.print(""); } }, "hot-loop");
                t.setDaemon(true); t.start();
                for (int i = 0; i < 3; i++) { Thread s = new Thread(() -> { try { Thread.sleep(600_000); } catch (InterruptedException e) { } }, "idle-" + i); s.setDaemon(true); s.start(); }
                Thread.sleep(600_000);
            }
            case "deadlock" -> {
                Object accounts = new Object(), ledger = new Object();
                new Thread(() -> { synchronized (accounts) { sleep(300); synchronized (ledger) { System.out.println("A done"); } } }, "worker-A").start();
                new Thread(() -> { synchronized (ledger) { sleep(300); synchronized (accounts) { System.out.println("B done"); } } }, "worker-B").start();
            }
            case "leak" -> { while (true) LEAK.add(new byte[1 << 20]); }
            case "fd" -> {
                int n = Integer.parseInt(a[1]); List<FileInputStream> open = new ArrayList<>();
                for (int i = 0; i < n; i++) open.add(new FileInputStream("/etc/hostname"));   // never closed: a file-descriptor leak
                System.out.println("opened " + n); System.out.flush(); Thread.sleep(600_000);
            }
            case "port" -> {
                HttpServer s = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), Integer.parseInt(a[1])), 0);
                s.createContext("/slow", x -> { sleep(2000); x.sendResponseHeaders(200, 2); x.getResponseBody().write("ok".getBytes()); x.close(); });
                s.createContext("/ok", x -> { x.sendResponseHeaders(200, 2); x.getResponseBody().write("ok".getBytes()); x.close(); });
                s.start(); System.out.println("listening"); System.out.flush();
            }
            default -> throw new IllegalArgumentException(a[0]);
        }
    }
    static void sleep(long ms) { try { Thread.sleep(ms); } catch (InterruptedException e) { throw new RuntimeException(e); } }
}
```
**`mklog.py`** (the log generator):
```python
# Writes a WildFly-style server.log with random but seeded content: python3 mklog.py SEED LINES > server.log
import sys, random
seed, n = int(sys.argv[1]), int(sys.argv[2]); R = random.Random(seed)
LOGGERS = ['com.solverminds.dms.DocService', 'com.solverminds.dms.SearchService', 'org.jboss.as.ejb3', 'org.hibernate.SQL', 'io.undertow.request']
EXC = ['java.sql.SQLTimeoutException: query timed out', 'java.lang.NullPointerException: Cannot invoke "String.trim()"', 'org.elasticsearch.ElasticsearchStatusException: 429 Too Many Requests',
       'java.net.SocketTimeoutException: Read timed out', 'javax.ejb.EJBTransactionRolledbackException: Transaction rolled back', 'java.lang.OutOfMemoryError: Java heap space']
PATHS = ['/dms/api/docs', '/dms/api/search', '/dms/api/upload', '/dms/api/vessels', '/dms/health']
t = R.randint(0, 3 * 3600)
for _ in range(n):
    t += R.choice([0, 0, 1, 2, 5, 30, 300, 900]); h, m, s = t // 3600 % 24, t // 60 % 60, t % 60
    lvl = R.choices(['INFO', 'WARN', 'ERROR', 'DEBUG'], [70, 12, 10, 8])[0]
    thread = R.choice(['(default task-%d)' % R.randint(1, 64), '(EJB default - %d)' % R.randint(1, 9), '(ServerService Thread Pool -- %d)' % R.randint(10, 99), '(main)'])
    if lvl == 'ERROR' and R.random() < 0.9: msg = R.choice(EXC[:R.randint(1, len(EXC))])
    elif lvl in ('INFO', 'WARN') and R.random() < 0.6:
        st = R.choices([200, 201, 304, 400, 404, 500, 502, 503], [60, 5, 5, 6, 8, 8, 4, 4])[0]
        msg = f'REQ {R.choice(["GET", "POST"])} {R.choice(PATHS)} {st} {int(R.expovariate(1 / 120)) + R.choice([0, 0, 0, 2000])}ms'
    else: msg = R.choice(['Deployed "dms.war"', 'cache refreshed', 'user vicky logged in', 'reindex batch done', 'WFLYJCA0001: Bound data source'])
    print(f'2026-12-09 {h:02d}:{m:02d}:{s:02d},{R.randint(0, 999):03d} {lvl:<5} [{R.choice(LOGGERS)}] {thread} {msg}')
```
**`stats.sh`** (the four log questions, shell way):
```bash
#!/bin/bash
# The shell way: four questions about a server.log, each a classic one-liner. Usage: stats.sh server.log
# LC_ALL=C makes sort compare bytes, so the order is the same on every machine (locales sort differently).
export LC_ALL=C
f=$1
# 1. lines per level ($3 is the level: fields are split on runs of spaces, so the padding after INFO doesn't matter)
echo "levels: $(awk '{print $3}' "$f" | sort | uniq -c | awk '{printf "%s=%s ", $2, $1}')"
# 2. the top 3 exception classes in ERROR lines: the message starts after the "(thread name)", which itself contains spaces,
#    so take the text after the first ") " instead of a fixed field number
echo "top errors: $(awk '$3=="ERROR"' "$f" | sed 's/^[^)]*) //' | grep -E '^[a-zA-Z.]+(Exception|Error):' | cut -d: -f1 | sort | uniq -c | sort -k1,1nr -k2,2 | head -3 | awk '{printf "%s=%s ", $2, $1}')"
# 3. p95 of request time in ms, nearest rank: the ceil(0.95 * N)-th smallest
echo "p95 ms: $(sed -n 's/.* REQ [A-Z]* [^ ]* [0-9]* \([0-9]*\)ms$/\1/p' "$f" | sort -n | awk '{a[NR]=$1} END {if (NR == 0) print "-"; else {i = int((NR * 95 + 99) / 100); print a[i]}}')"
# 4. 5xx responses per path, most first
echo "5xx: $(sed -n 's/.* REQ [A-Z]* \([^ ]*\) 5[0-9][0-9] [0-9]*ms$/\1/p' "$f" | sort | uniq -c | sort -k1,1nr -k2,2 | awk '{printf "%s=%s ", $2, $1}')"
```
**`LogStats.java`** (the same answers in Java):
```java
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;

// The Java way: the same four answers as stats.sh, in one pass over the file. Usage: java LogStats server.log [more.log ...]
public class LogStats {
    static final Pattern REQ = Pattern.compile(".* REQ [A-Z]* (\\S*) (\\d+) (\\d+)ms$");
    static final Pattern EXC = Pattern.compile("^([a-zA-Z.]+(Exception|Error)):.*");
    static String stats(Path f) throws IOException {
        TreeMap<String, Integer> levels = new TreeMap<>(); Map<String, Integer> exc = new HashMap<>(), five = new HashMap<>(); List<Integer> ms = new ArrayList<>();
        try (BufferedReader r = Files.newBufferedReader(f)) {
            for (String line; (line = r.readLine()) != null; ) {
                String[] w = line.trim().split("\\s+");                         // like awk: runs of blanks separate fields
                levels.merge(w[2], 1, Integer::sum);
                if (w[2].equals("ERROR")) {
                    int i = line.indexOf(") "); String msg = i < 0 ? line : line.substring(i + 2);   // text after the "(thread)"
                    Matcher m = EXC.matcher(msg); if (m.matches()) exc.merge(m.group(1), 1, Integer::sum);
                }
                Matcher m = REQ.matcher(line);
                if (m.matches()) { ms.add(Integer.parseInt(m.group(3))); if (m.group(2).length() == 3 && m.group(2).charAt(0) == '5') five.merge(m.group(1), 1, Integer::sum); }
            }
        }
        StringBuilder b = new StringBuilder("levels: "); levels.forEach((k, v) -> b.append(k).append('=').append(v).append(' '));
        b.append("\ntop errors: "); for (var e : top(exc, 3)) b.append(e.getKey()).append('=').append(e.getValue()).append(' ');
        Collections.sort(ms);
        b.append("\np95 ms: ").append(ms.isEmpty() ? "-" : String.valueOf(ms.get((ms.size() * 95 + 99) / 100 - 1)));   // nearest rank, 1-based
        b.append("\n5xx: "); for (var e : top(five, Integer.MAX_VALUE)) b.append(e.getKey()).append('=').append(e.getValue()).append(' ');
        return b.toString();
    }
    static List<Map.Entry<String, Integer>> top(Map<String, Integer> m, int k) {
        List<Map.Entry<String, Integer>> l = new ArrayList<>(m.entrySet());
        l.sort((x, y) -> !x.getValue().equals(y.getValue()) ? y.getValue() - x.getValue() : x.getKey().compareTo(y.getKey()));   // compareTo = byte order for ASCII, like LC_ALL=C
        return l.subList(0, Math.min(k, l.size()));
    }
    public static void main(String[] a) throws IOException { for (String f : a) System.out.println(stats(Path.of(f))); }
}
```
**`lab.sh`**:
```bash
#!/bin/bash
# Day 20 lab: debug a broken Java program with the Linux and JDK tools that exist on this box (no lsof/strace here: /proc instead).
# Prints only stable facts (no PIDs, timings or addresses), so 6 runs give the same md5. Everything it starts, it stops.
# usage: bash lab.sh   (needs Trouble.java compiled into /tmp/d20/cls, and stats.sh + mklog.py next to this file)
export LC_ALL=C
H=$(cd "$(dirname "$0")" && pwd); W=/tmp/d20; CP=$W/cls; PIDS=()
cleanup() { for p in "${PIDS[@]}"; do kill -9 "$p" 2>/dev/null; done; wait 2>/dev/null; }
trap cleanup EXIT
sec() { echo; echo "=== $1 ==="; }
waitfor() { for i in $(seq 1 100); do grep -q "$2" "$1" 2>/dev/null && return 0; sleep 0.1; done; return 1; }

sec "1. Log one-liners on a 500-line server.log"
python3 "$H/mklog.py" 2026 500 > $W/server.log
echo "lines: $(wc -l < $W/server.log) | ERROR lines: $(grep -c ' ERROR ' $W/server.log) | first OOM at line: $(grep -n -m1 'OutOfMemoryError' $W/server.log | cut -d: -f1)"
"$H/stats.sh" $W/server.log
echo "errors per hour: $(awk '$3=="ERROR" {print substr($2, 1, 2)}' $W/server.log | sort | uniq -c | awk '{printf "%sh=%s ", $2, $1}')"
echo "the fixed-field trap, awk '{print \$7}' on ERROR lines: $(awk '$3=="ERROR" {print $7}' $W/server.log | sort | uniq -c | sort -k1,1nr -k2,2 | head -3 | awk '{printf "[%s]=%s ", $2, $1}')"
echo "slowest 3 requests: $(grep ' REQ ' $W/server.log | awk '{print $NF, $(NF-2)}' | sed 's/ms / /' | sort -k1,1nr -k2,2 | head -3 | awk '{printf "%s %sms | ", $2, $1}')"
echo "lines between 01:00 and 01:59 (string compare on the time field): $(awk '$2 >= "01:00" && $2 < "02:00"' $W/server.log | wc -l)"
echo "context around the first OOM (grep -B1 -A1, cut to 60 chars):"; grep -B1 -A1 -m1 'OutOfMemoryError' $W/server.log | cut -c1-60

sec "2. High CPU: which thread? (ps -L + printf %x + jstack nid)"
java -cp $CP Trouble cpu > $W/cpu.out 2>&1 & P=$!; PIDS+=($P); sleep 3
read TID PCPU COMM < <(ps -L -o tid=,pcpu=,comm= -p $P | sort -k2,2nr | head -1)
NID=$(printf '0x%x' $TID)
echo "hottest Linux thread name (comm): $COMM | its CPU above 50%: $(awk -v c=$PCPU 'BEGIN {print (c > 50) ? "yes" : "no"}') | idle-* threads near 0%: $(ps -L -o pcpu=,comm= -p $P | awk '$2 ~ /^idle-/ && $1 > 5 {n++} END {print n ? "no" : "yes"}')"
echo "old tutorials: convert the TID to hex and grep nid=0x...: matches $(jstack $P | grep -c "nid=$NID ") line(s) on JDK 21"
echo "JDK 21 prints nid in DECIMAL (and the TID again in [brackets]): matches $(jstack $P | grep -c "nid=$TID ") line(s)"
echo "that line, cleaned: $(jstack $P | grep "nid=$TID " | sed -E 's/ #[0-9]+//; s/ \[[0-9]+\]//; s/(prio|os_prio|cpu|elapsed|tid|nid)=[^ ]+ //g; s/ +\[0x[0-9a-f]+\]//; s/ +$//')"
echo "its state: $(jstack $P | grep -A1 "nid=$TID " | tail -1 | sed 's/^ *//') | top frame: $(jstack $P | grep -A2 "nid=$TID " | tail -1 | sed 's/^[[:space:]]*//')"
echo "top -H shows per-thread rows; header fields: $(top -H -b -n 1 -p $P | grep -m1 'PID' | awk '{print $1, $2, $9, $12}')"
kill $P; wait $P 2>/dev/null; echo "kill (SIGTERM) -> exit status $?"

sec "3. Deadlock (jstack finds it for you)"
java -cp $CP Trouble deadlock > $W/dl.out 2>&1 & P=$!; PIDS+=($P); sleep 2
jstack $P > $W/dl.txt
echo "jstack says: $(grep -c 'Found one Java-level deadlock' $W/dl.txt) deadlock section(s)"
sed -n '/Found one Java-level deadlock/,/Found 1 deadlock/p' $W/dl.txt | grep -E '^"|waiting to lock|which is held by' | sed -E 's/0x[0-9a-f]+/0x.../g; s/\(object 0x\.\.\., a java.lang.Object\)/(a java.lang.Object)/' | head -6
echo "jcmd Thread.print agrees: $(jcmd $P Thread.print | grep -c 'Found one Java-level deadlock')"
echo "the program printed: '$(cat $W/dl.out)' (nothing: both threads wait forever)"
kill -9 $P; wait $P 2>/dev/null; echo "kill -9 (SIGKILL) -> exit status $?"

sec "4. OutOfMemoryError: three ways it ends"
timeout 60 java -Xmx64m -cp $CP Trouble leak > $W/oom1.out 2>&1; echo "plain: exit $? | last line: $(tail -1 $W/oom1.out | cut -c1-90)"
timeout 60 java -Xmx64m -XX:+ExitOnOutOfMemoryError -cp $CP Trouble leak > $W/oom2.out 2>&1; echo "-XX:+ExitOnOutOfMemoryError: exit $? | $(cat $W/oom2.out)"
timeout 60 java -Xmx64m -XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=$W/dump.hprof -cp $CP Trouble leak > $W/oom3.out 2>&1
echo "-XX:+HeapDumpOnOutOfMemoryError: exit $? | dump written: $( [ -f $W/dump.hprof ] && echo yes) | bigger than 30 MB (the 64 MB heap was full): $( [ $(stat -c %s $W/dump.hprof) -gt 30000000 ] && echo yes)"
echo "  starts with the HPROF magic: $(head -c 18 $W/dump.hprof)"; rm -f $W/dump.hprof

sec "5. File-descriptor leak, seen through /proc (no lsof on this box)"
java -cp $CP Trouble fd 300 > $W/fd.out 2>&1 & P=$!; PIDS+=($P); waitfor $W/fd.out opened
echo "open fds pointing at /etc/hostname: $(ls -l /proc/$P/fd | grep -c '/etc/hostname') | total fds above 300: $( [ $(ls /proc/$P/fd | wc -l) -gt 300 ] && echo yes)"
echo "the limit for this process (Max open files, soft): $(grep 'Max open files' /proc/$P/limits | awk '{print $4}') | same as ulimit -n in this shell: $( [ "$(grep 'Max open files' /proc/$P/limits | awk '{print $4}')" = "$(ulimit -n)" ] && echo yes)"
echo "what /proc/<pid> also tells you: $(ls /proc/$P | grep -E '^(cmdline|environ|fd|limits|maps|status|task)$' | tr '\n' ' ')"
echo "cmdline: $(tr '\0' ' ' < /proc/$P/cmdline | sed 's#/tmp/d20/cls#$CP#')"
echo "status has VmRSS: $(grep -c '^VmRSS' /proc/$P/status) | threads (task dirs) more than 10: $( [ $(ls /proc/$P/task | wc -l) -gt 10 ] && echo yes)"
kill $P; wait $P 2>/dev/null

sec "6. Ports: who listens, a port already in use, and slow endpoints (ss + curl)"
PORT=18920
java -cp $CP Trouble port $PORT > $W/p1.out 2>&1 & P=$!; PIDS+=($P); waitfor $W/p1.out listening
echo "ss -ltnp: $(ss -ltnp | grep ":$PORT " | awk '{print $1, $4}' | sed 's/\[::ffff:127.0.0.1\]/127.0.0.1/') by $(ss -ltnp | grep ":$PORT " | grep -o '"java"')"
java -cp $CP Trouble port $PORT > $W/p2.out 2>&1; echo "second copy on the same port: exit $? | $(grep -o 'java.net.BindException: [A-Za-z ]*' $W/p2.out)"
echo "curl -sv /ok status line: $(curl -sv http://127.0.0.1:$PORT/ok 2>&1 | grep '^< HTTP' | tr -d '\r')"
echo "curl /slow: $(curl -s -o /dev/null -w '%{http_code} %{time_total}' http://127.0.0.1:$PORT/slow | awk '{print "status", $1, "| took 2 s or more:", ($2 >= 2.0 ? "yes" : "no")}')"
curl -s --max-time 1 http://127.0.0.1:$PORT/slow > /dev/null; echo "curl --max-time 1 /slow -> curl exit code $? (28 = timeout)"
curl -s http://127.0.0.1:1/ > /dev/null; echo "curl to a closed port -> curl exit code $? (7 = could not connect)"
echo "listening sockets on the port (ss -tan state listening): $(ss -tan state listening "( sport = :$PORT )" | awk 'NR > 1' | wc -l)"
kill $P; wait $P 2>/dev/null

sec "7. Signals and exit codes"
java -cp $CP Trouble cpu > $W/q.out 2>&1 & P=$!; PIDS+=($P); sleep 1.5
kill -3 $P; sleep 1; echo "kill -3 (SIGQUIT): thread dump printed to the program's own stdout: $(grep -c 'Full thread dump' $W/q.out) | still running: $(kill -0 $P 2>/dev/null && echo yes)"
kill -TERM $P; wait $P 2>/dev/null; echo "kill -TERM -> $? (128 + 15)"
bash -c 'exit 3'; echo "exit 3 -> $?"
bash -c 'no-such-command-xyz' 2>/dev/null; echo "command not found -> $?"
printf '#!/bin/sh\necho hi\n' > $W/noexec.sh; chmod 644 $W/noexec.sh; $W/noexec.sh 2>/dev/null; echo "file not executable -> $?"
timeout 1 sleep 5; echo "timeout 1 sleep 5 -> $? (124 = timed out)"
sleep 30 & S=$!; kill -9 $S; wait $S 2>/dev/null; echo "kill -9 sleep -> $? (128 + 9; the Linux OOM killer also sends SIGKILL, so a container that exits 137 was often OOM-killed)"
false | true; echo "false | true -> \$? = $? but PIPESTATUS = $(false | true; echo "${PIPESTATUS[@]}")"

sec "8. Asking the JVM: jcmd and jstat"
java -Xmx256m -XX:+UseG1GC -cp $CP Trouble cpu > /dev/null 2>&1 & P=$!; PIDS+=($P); sleep 1.5
echo "jps sees it: $(jps -l | grep -c "^$P Trouble")"
echo "MaxHeapSize from jcmd VM.flags: $(jcmd $P VM.flags | tr ' ' '\n' | grep -o '^-XX:MaxHeapSize=[0-9]*') (256 MB = 268435456) | G1: $(jcmd $P VM.flags | tr ' ' '\n' | grep -c UseG1GC)"
echo "java.version from jcmd VM.system_properties: $(jcmd $P VM.system_properties | grep '^java.version=' )"
echo "jstat -gcutil columns: $(jstat -gcutil $P | head -1 | xargs)"
echo "jcmd GC.heap_info first word: $(jcmd $P GC.heap_info | sed -n 2p | awk '{print $1, $2}')"
echo "jcmd commands available include: $(jcmd $P help | grep -oE '^(GC.heap_dump|GC.class_histogram|Thread.print|VM.native_memory|JFR.start)$' | sort | tr '\n' ' ')"
kill $P; wait $P 2>/dev/null

sec "9. Disk: du, find and df"
rm -rf $W/disk; mkdir -p $W/disk/logs $W/disk/dumps
head -c 3000000 /dev/zero > $W/disk/dumps/heap.hprof; head -c 500000 /dev/zero > $W/disk/logs/server.log; head -c 1200 /dev/zero > $W/disk/logs/server.log.1
echo "du -ab | sort -nr | head -4:"; du -ab $W/disk | sort -k1,1nr | head -4 | sed "s#$W/##"
echo "find -size +1M: $(find $W/disk -type f -size +1M | sed "s#$W/##")"
echo "find -name '*.log*': $(find $W/disk -name '*.log*' -type f | sort | sed "s#$W/##" | tr '\n' ' ')"
echo "df -h header: $(df -h /tmp | head -1 | xargs)"
rm -rf $W/disk
echo; echo "lab finished"
```
Full real output (6 runs, md5 `932e73ca`):
```
=== 1. Log one-liners on a 500-line server.log ===
lines: 500 | ERROR lines: 42 | first OOM at line: 42
levels: DEBUG=42 ERROR=42 INFO=361 WARN=55 
top errors: java.sql.SQLTimeoutException=19 java.lang.NullPointerException=9 org.elasticsearch.ElasticsearchStatusException=7 
p95 ms: 2148
5xx: /dms/api/docs=14 /dms/api/vessels=10 /dms/api/upload=9 /dms/api/search=6 /dms/health=4 
errors per hour: 00h=1 01h=2 02h=1 03h=2 04h=1 05h=2 06h=1 07h=2 08h=2 09h=2 10h=1 11h=2 12h=3 13h=2 14h=1 15h=1 16h=5 17h=2 18h=1 19h=2 20h=4 21h=1 22h=1 
the fixed-field trap, awk '{print $7}' on ERROR lines: [Pool]=12 [query]=8 [-]=6 
slowest 3 requests: /dms/api/docs 2617ms | /dms/api/search 2566ms | /dms/api/search 2524ms | 
lines between 01:00 and 01:59 (string compare on the time field): 29
context around the first OOM (grep -B1 -A1, cut to 60 chars):
2026-12-09 02:10:56,777 INFO  [org.jboss.as.ejb3] (main) REQ
2026-12-09 02:15:56,130 ERROR [org.hibernate.SQL] (main) jav
2026-12-09 02:16:01,574 INFO  [com.solverminds.dms.DocServic

=== 2. High CPU: which thread? (ps -L + printf %x + jstack nid) ===
hottest Linux thread name (comm): hot-loop | its CPU above 50%: yes | idle-* threads near 0%: yes
old tutorials: convert the TID to hex and grep nid=0x...: matches 0 line(s) on JDK 21
JDK 21 prints nid in DECIMAL (and the TID again in [brackets]): matches 1 line(s)
that line, cleaned: "hot-loop" daemon runnable
its state: java.lang.Thread.State: RUNNABLE | top frame: at Trouble.lambda$main$0(Trouble.java:17)
top -H shows per-thread rows; header fields: PID USER %CPU COMMAND
kill (SIGTERM) -> exit status 143

=== 3. Deadlock (jstack finds it for you) ===
jstack says: 1 deadlock section(s)
"worker-A":
  waiting to lock monitor 0x... (a java.lang.Object),
  which is held by "worker-B"
"worker-B":
  waiting to lock monitor 0x... (a java.lang.Object),
  which is held by "worker-A"
jcmd Thread.print agrees: 1
the program printed: '' (nothing: both threads wait forever)
kill -9 (SIGKILL) -> exit status 137

=== 4. OutOfMemoryError: three ways it ends ===
plain: exit 1 | last line: Exception: java.lang.OutOfMemoryError thrown from the UncaughtExceptionHandler in thread "
-XX:+ExitOnOutOfMemoryError: exit 3 | Terminating due to java.lang.OutOfMemoryError: Java heap space
-XX:+HeapDumpOnOutOfMemoryError: exit 1 | dump written: yes | bigger than 30 MB (the 64 MB heap was full): yes
  starts with the HPROF magic: JAVA PROFILE 1.0.2

=== 5. File-descriptor leak, seen through /proc (no lsof on this box) ===
open fds pointing at /etc/hostname: 300 | total fds above 300: yes
the limit for this process (Max open files, soft): 524288 | same as ulimit -n in this shell: yes
what /proc/<pid> also tells you: cmdline environ fd limits maps status task 
cmdline: java -cp $CP Trouble fd 300 
status has VmRSS: 1 | threads (task dirs) more than 10: yes

=== 6. Ports: who listens, a port already in use, and slow endpoints (ss + curl) ===
ss -ltnp: LISTEN 127.0.0.1:18920 by "java"
second copy on the same port: exit 1 | java.net.BindException: Address already in use
curl -sv /ok status line: < HTTP/1.1 200 OK
curl /slow: status 200 | took 2 s or more: yes
curl --max-time 1 /slow -> curl exit code 28 (28 = timeout)
curl to a closed port -> curl exit code 7 (7 = could not connect)
listening sockets on the port (ss -tan state listening): 1

=== 7. Signals and exit codes ===
kill -3 (SIGQUIT): thread dump printed to the program's own stdout: 1 | still running: yes
kill -TERM -> 143 (128 + 15)
exit 3 -> 3
command not found -> 127
file not executable -> 126
timeout 1 sleep 5 -> 124 (124 = timed out)
kill -9 sleep -> 137 (128 + 9; the Linux OOM killer also sends SIGKILL, so a container that exits 137 was often OOM-killed)
false | true -> $? = 0 but PIPESTATUS = 1 0

=== 8. Asking the JVM: jcmd and jstat ===
jps sees it: 1
MaxHeapSize from jcmd VM.flags: -XX:MaxHeapSize=268435456 (256 MB = 268435456) | G1: 1
java.version from jcmd VM.system_properties: java.version=21.0.13.1
jstat -gcutil columns: S0 S1 E O M CCS YGC YGCT FGC FGCT CGC CGCT GCT
jcmd GC.heap_info first word: garbage-first heap
jcmd commands available include: GC.class_histogram GC.heap_dump JFR.start Thread.print VM.native_memory 

=== 9. Disk: du, find and df ===
du -ab | sort -nr | head -4:
3501200	disk
3000000	disk/dumps
3000000	disk/dumps/heap.hprof
501200	disk/logs
find -size +1M: disk/dumps/heap.hprof
find -name '*.log*': disk/logs/server.log disk/logs/server.log.1 
df -h header: Filesystem Size Used Avail Use% Mounted on

lab finished
```

## 14. The cross-check: `xcheck.py`
```python
# Cross-check of the log one-liners: stats.sh (bash + awk/sed/sort/uniq, the REAL tools) vs LogStats.java vs plain Python,
# on 400 random server.log files of 1-600 lines. usage: python3 xcheck.py [damage] [seed]
import sys, subprocess, os, re, random, collections, tempfile, shutil
seed = int(sys.argv[2]) if len(sys.argv) > 2 else 3020; R = random.Random(seed); damage = len(sys.argv) > 1 and sys.argv[1] == 'damage'
HERE = os.path.dirname(os.path.abspath(__file__)); D = tempfile.mkdtemp()
files = []
for i in range(400):
    p = f'{D}/s{i}.log'
    with open(p, 'w') as f: subprocess.run(['python3', f'{HERE}/mklog.py', str(R.randrange(10**9)), str(R.choice([1, 2, 5, 20, 100, 300, 600]))], stdout=f, check=True)
    files.append(p)
sh = [subprocess.run([f'{HERE}/stats.sh', p], capture_output=True, text=True, check=True).stdout.rstrip('\n') for p in files]
subprocess.run(['javac', '-d', D, f'{HERE}/LogStats.java'], check=True)
jv = subprocess.run(['java', '-cp', D, 'LogStats'] + files, capture_output=True, text=True, check=True).stdout.rstrip('\n').split('\n')
jv = ['\n'.join(jv[i:i + 4]) for i in range(0, len(jv), 4)]
if damage: jv = [x + '!' if i % 100 == 0 else x for i, x in enumerate(jv)]
def py(p):
    lv, ex, five, ms = collections.Counter(), collections.Counter(), collections.Counter(), []
    for line in open(p):
        line = line.rstrip('\n'); w = line.split(); lv[w[2]] += 1
        if w[2] == 'ERROR':
            msg = line.split(') ', 1)[1] if ') ' in line else line
            m = re.match(r'([a-zA-Z.]+(?:Exception|Error)):', msg)
            if m: ex[m.group(1)] += 1
        m = re.fullmatch(r'.* REQ [A-Z]* (\S*) (\d+) (\d+)ms', line)
        if m:
            ms.append(int(m.group(3)))
            if len(m.group(2)) == 3 and m.group(2)[0] == '5': five[m.group(1)] += 1
    srt = lambda c: sorted(c.items(), key=lambda kv: (-kv[1], kv[0]))
    ms.sort(); k = -(-len(ms) * 95 // 100)
    return ('levels: ' + ''.join(f'{a}={b} ' for a, b in sorted(lv.items())) + '\ntop errors: ' + ''.join(f'{a}={b} ' for a, b in srt(ex)[:3]) +
            '\np95 ms: ' + (str(ms[k - 1]) if ms else '-') + '\n5xx: ' + ''.join(f'{a}={b} ' for a, b in srt(five)))
pv = [py(p) for p in files]
lines = sum(sum(1 for _ in open(p)) for p in files)
print(f'seed {seed}: {len(files)} logs, {lines} lines')
for name, a, b in [('stats.sh (real awk/sed/sort) vs Python', sh, pv), ('LogStats.java vs Python', jv, pv), ('stats.sh vs LogStats.java', sh, jv)]:
    print(f'{name}: {sum(x != y for x, y in zip(a, b))} differ (of {len(a)} files x 4 answers)')
shutil.rmtree(D)
```
Real result (seed 3020, then the damage test, then seed 77):
```
seed 3020: 400 logs, 65302 lines
stats.sh (real awk/sed/sort) vs Python: 0 differ (of 400 files x 4 answers)
LogStats.java vs Python: 0 differ (of 400 files x 4 answers)
stats.sh vs LogStats.java: 0 differ (of 400 files x 4 answers)
--- damage (every 100th Java answer spoiled) ---
seed 3020: 400 logs, 65302 lines
stats.sh (real awk/sed/sort) vs Python: 0 differ (of 400 files x 4 answers)
LogStats.java vs Python: 4 differ (of 400 files x 4 answers)
stats.sh vs LogStats.java: 4 differ (of 400 files x 4 answers)
--- seed 77 ---
seed 77: 400 logs, 60252 lines
stats.sh (real awk/sed/sort) vs Python: 0 differ (of 400 files x 4 answers)
LogStats.java vs Python: 0 differ (of 400 files x 4 answers)
stats.sh vs LogStats.java: 0 differ (of 400 files x 4 answers)
```
- **Built-ins inside `LogStats`:** `String.split("\\s+")` after `trim()` reproduces awk's default field splitting (runs of blanks, leading blanks ignored), O(line length); `Pattern.compile` once and `matcher().matches()` per line (a compiled regex is a small state machine; compiling inside the loop is a classic slowdown); `TreeMap` for sorted level names; `Collections.sort` (TimSort, O(n log n)) for the percentile. `String.compareTo` compares UTF-16 code units, which equals `LC_ALL=C` byte order for ASCII text like these names.

## 15. Common mistakes
1. Restarting first and losing the evidence (no thread dump, no heap dump, no logs copied).
2. `kill -9` as the first move (no shutdown hooks, corrupted state).
3. One thread dump instead of three, so you can't tell stuck from busy.
4. Grepping `nid=0x...` on JDK 21 where the nid is decimal.
5. Running `jstack` as root against a JVM owned by `wildfly` (attach fails): use `sudo -u wildfly`.
6. No `-XX:+HeapDumpOnOutOfMemoryError` / `ExitOnOutOfMemoryError` in production; or a dump path on a full disk.
7. `-Xmx` equal to the container limit (OOM-killed, exit 137, no Java error).
8. Not closing streams, responses, `Files.lines()` → `Too many open files`; piles of `CLOSE-WAIT`.
9. Fixed field numbers on lines whose fields contain spaces; `cut -d' '` on padded columns.
10. `uniq -c` without `sort`; locale-dependent `sort` in scripts.
11. Trusting `$?` after a pipe; scripts without `set -euo pipefail` and `timeout`.
12. `rm` on a log that's still open (space not freed) instead of truncating.
13. Binding to `127.0.0.1` and wondering why other machines can't connect (or `0.0.0.0` and exposing an admin port).
14. Reading `free` instead of `available` memory and panicking about cache.
15. Opening a 2 GB log in an editor.

## 16. Every-corner checklist
- [ ] I can find the hottest thread and its stack (ps -L / top -H, decimal nid on JDK 21, three dumps).
- [ ] I can read a deadlock section and explain lock ordering; I know BLOCKED vs WAITING vs RUNNABLE-in-socketRead.
- [ ] I know the OOM kinds, the production flags, heap vs container memory, exit 137 and OOMKilled.
- [ ] I can inspect /proc/<pid>/fd, limits, status, environ, cmdline; find fd leaks and deleted-open files.
- [ ] ss -ltnp, bind addresses, connection states (TIME-WAIT vs CLOSE-WAIT), curl -v / -w timings / exit codes.
- [ ] Exit codes 0/1/126/127/124/128+n; SIGTERM vs SIGKILL vs SIGQUIT on a JVM; pipefail.
- [ ] jcmd (Thread.print, GC.heap_info, GC.class_histogram, GC.heap_dump, VM.flags, JFR), jstat -gcutil columns.
- [ ] Log one-liners: counts, top-N, percentiles, time windows, context; the fixed-field and locale traps.
- [ ] df (and inodes), du | sort, find -size, truncate vs rm.

## 17. Interview questions with answers
1. **A Java process is at 100% CPU. What do you do?** Find the thread (`top -H -p` / `ps -L`), take 2–3 `jstack` dumps, match the thread id to the dump's nid (decimal on JDK 21, hex on older), read the stack; if GC threads are hot, check heap with `jstat`.
2. **How do you detect a deadlock?** `jstack`/`jcmd Thread.print` prints "Found one Java-level deadlock" with the lock owners; fix with consistent lock ordering or `tryLock` with timeouts.
3. **The container keeps exiting with 137.** SIGKILL, usually the OOM killer because total JVM memory exceeded the limit. Check `kubectl describe pod` (OOMKilled), lower `-Xmx` / use `MaxRAMPercentage`, check native memory.
4. **SIGTERM vs SIGKILL?** TERM can be handled: the JVM runs shutdown hooks and exits 143; KILL can't be caught, the process dies immediately (137).
5. **What does `kill -3` do to a JVM?** Prints a thread dump to the JVM's stdout; the process continues.
6. **How do you see open files without lsof?** `ls -l /proc/<pid>/fd`; limits in `/proc/<pid>/limits`.
7. **"Address already in use"?** `ss -ltnp 'sport = :8080'` to find the owner; stop the old instance or change the port; check `SO_REUSEADDR`/TIME-WAIT only for quick restarts of the same server.
8. **Lots of CLOSE-WAIT connections?** The remote side closed and your application never closed its socket: a resource leak in the code (unclosed HTTP responses or connections).
9. **Top 10 errors in a large log?** `grep ERROR | sed/awk to extract the class | sort | uniq -c | sort -nr | head`; mind fields with spaces.
10. **Exit code 127 vs 126?** 127 command not found (PATH), 126 found but not executable (permissions, `noexec` mount).
11. **What is load average?** Average runnable + uninterruptible tasks over 1/5/15 minutes; compare with core count.
12. **Why doesn't deleting a log free disk space?** The process still holds the file open; the space is freed when it closes it. Truncate instead, or restart the process.
13. **How do you take a heap dump of a running JVM?** `jcmd <pid> GC.heap_dump /path/dump.hprof` (pauses the app; needs disk space ≈ heap), analyse in Eclipse MAT.
14. **How do you know which flags a running JVM really has?** `jcmd <pid> VM.flags` or `/proc/<pid>/cmdline`.
15. **What does `set -euo pipefail` do?** Exit on errors, on unset variables, and make a pipeline fail if any part fails.

## 18. Scenario-based questions
1. **MACK-DMS on WildFly stops answering but the process is up.** Three thread dumps 10 s apart (`kill -3` lands in `server.log` if jstack can't attach); look for all `default task-*` threads waiting on the datasource pool or a socket read; check the DB and pool metrics; then restart, keeping the dumps.
2. **CPU 400% after a deploy.** `top -H` shows four `default task` threads; jstack shows them in a regex `Matcher` on a user search string: catastrophic backtracking; roll back, fix the regex, add an input length limit.
3. **Nightly batch dies with exit 137, no Java error in the log.** OOM killer: container limit lower than heap + native; `dmesg`/`kubectl describe`; reduce heap or raise the limit; stream the data instead of loading it all.
4. **`Too many open files` after a week of uptime.** fd count growing in `/proc/<pid>/fd`, mostly one file or sockets to one host; find the unclosed resource (try-with-resources), raise the limit only as a stopgap.
5. **Disk 100% on the app server at 2 AM.** `df -h`, `du -sh /opt/wildfly/standalone/log/* | sort -h`; old rotated logs and an 8 GB heap dump; compress/move, truncate the live log, add rotation and dump cleanup, alert at 80%.
6. **"The service is slow" but CPU is low.** Threads are waiting: dumps show `socketRead0` on the Elasticsearch client; `curl -w` to ES shows 3 s `time_starttransfer`; it's ES (Day 18 profile/slow log), and the client had no timeout.
7. **A script reports success but the import failed.** `$?` came from the last command of a pipeline (`import | tee log`); add `set -o pipefail`.
8. **The new instance won't start: Address already in use.** `ss -ltnp` shows the old java PID still alive after a failed stop; `kill -TERM`, wait, then `-9` if needed; fix the stop script (it didn't wait).
9. **Ops says "it's using 3 GB of RAM, memory leak!"** Compare RSS with `-Xmx` and `jstat` old-gen after full GC; if heap is stable, it's normal JVM overhead or file cache (`free` available); check NMT for native growth.
10. **Logs show `OutOfMemoryError: Metaspace` after many redeploys.** Classloader leak on hot redeploy (threads or static references holding the old app); restart the server between deploys, find the leak in a heap dump (classloader instances), raise MaxMetaspaceSize only as a stopgap.
11. **A cron job sometimes hangs forever.** Wrap it in `timeout`, log start/end, `set -euo pipefail`, alert when it exceeds its window.
12. **You need the slowest endpoints from yesterday's 1.5 GB log, quickly.** `zgrep ' REQ ' server.log.2026-12-08.gz | awk '{print $NF, $(NF-2)}' | sort -nr | head -20`, plus per-endpoint p95 with awk.

## 19. Practice tasks
- Practice set: [day-20-practice-problems.md](day-20-practice-problems.md) (3 estimates, 3 design questions, 6 Java problems: exit-status decoder, chmod both ways, deadlock cycles, sort -k semantics, du per folder, grep context lines).
- On a work server (read-only): run `jcmd <pid> VM.flags` on your WildFly JVM and check whether HeapDumpOnOutOfMemoryError and a sane dump path are set; count `/proc/<pid>/fd`; run `stats.sh` on a copy of a real `server.log` (adjust the field logic to your format first).

## 20. Quick revision
- Runbook: alive? machine OK? CPU / stuck / memory / fds / network / logs; evidence before restart.
- High CPU: `ps -L`/`top -H` → TID → `jstack | grep "nid=<TID> "` (decimal on JDK 21); 3 dumps.
- Deadlock: jstack prints it; fix lock order / tryLock; stuck usually = pool or socket without timeout.
- OOM: kinds by message; `HeapDumpOnOutOfMemoryError` + `ExitOnOutOfMemoryError`; 137 = SIGKILL/OOM killer; heap < container.
- /proc/<pid>: fd, limits, status, environ, cmdline, task; `ulimit -n`; deleted-open files.
- `ss -ltnp`, TIME-WAIT vs CLOSE-WAIT, curl -v / -w / exit codes 6, 7, 28.
- Exit codes: 126, 127, 124, 128+n; TERM 143, KILL 137, QUIT = thread dump; pipefail.
- jcmd Thread.print / GC.heap_info / GC.class_histogram / GC.heap_dump / VM.flags / JFR; jstat -gcutil.
- Logs: awk fields (runs of spaces), sort | uniq -c | sort -nr, nearest-rank p95, LC_ALL=C, beware fields with spaces.
- Disk: df -h / df -i, du | sort, find -size, truncate not rm.
