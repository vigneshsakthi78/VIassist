# Cloud and DevOps Day 1: Linux Essentials for Developers

**Goal:** be comfortable on the Linux server your Spring Boot service runs on: move around the file tree, read and fix permissions, understand processes and signals (and why graceful shutdown matters), find who is using a port, read logs with `grep`, `awk`, `sort` and `uniq`, and run your app as a `systemd` service that restarts itself. Each idea has either a small JDK 21 simulation or a real shell session run in a throw-away sandbox folder. Commands that would touch a real system are shown and marked `# not run`.

**Facts used today:** systemd's restart and stop settings were read on 2026-12-05 from the official systemd manual pages on freedesktop.org (`systemd.service` and `systemd-system.conf`): `Restart=` defaults to `no`, `RestartSec=` defaults to 100 ms, `TimeoutStopSec=` defaults to `DefaultTimeoutStopSec=` (90 s in the system manager), after which the service gets SIGKILL, and the start rate limit defaults to 5 starts in 10 s. Spring Boot's graceful shutdown was read the same day from the official Spring Boot reference ("Graceful Shutdown"): it's enabled by default and is configured with `spring.lifecycle.timeout-per-shutdown-phase`. No copies were kept.

## 1. Words you need today
> **In one line:** a handful of words (shell, path, permission, process, PID, signal, port, log, unit) cover almost everything you do on a server.
>
> **Picture:** the labels on the switches in a new car: learn them once and every drive gets easier.

| Word | Meaning in one line | Example |
|---|---|---|
| Shell | The program that reads your commands (usually `bash`) | `ls -l` typed at a prompt |
| Path | Where a file lives; absolute starts at `/`, relative starts where you are | `/opt/shop/app.jar`, `logs/app.log` |
| Permission | Who may read, write or run a file | `rwxr-x---` |
| Process | A running program with its own memory | your Spring Boot JVM |
| PID | The process's number, unique while it runs | `4127` |
| Signal | A short message the kernel delivers to a process | SIGTERM (15) = "please stop" |
| Port | A number that tells the machine which program gets a network connection | 8080 for your app |
| Log | Lines a program writes about what it did | `2026-12-05T10:00:01 ERROR ...` |
| Exit code | A number a finished command returns; 0 = success | `echo $?` prints it |
| Unit | A thing `systemd` manages, such as a service | `shop.service` |

## 2. Files and the directory tree
> **In one line:** everything hangs off one tree starting at `/`; know the few folders that matter (`/etc` config, `/var/log` logs, `/opt` or `/srv` apps, `/tmp` scratch, `/home` users) and move with relative paths.
>
> **Picture:** a filing cabinet: one cabinet (`/`), drawers (`/etc`, `/var`), folders inside the drawers.

| Folder | What lives there | Developer example |
|---|---|---|
| `/etc` | System and service configuration | `/etc/systemd/system/shop.service` |
| `/var/log` | Log files | `/var/log/nginx/access.log` |
| `/opt` or `/srv` | Installed apps | `/opt/shop/app.jar` |
| `/tmp` | Temporary files, often cleared on reboot | upload scratch files |
| `/home/<user>` | A user's own files | your `.bashrc` |
| `/proc` | Live information about processes, made up by the kernel | `/proc/4127/status` |

This sandbox session builds a tiny app folder and looks at it. It runs in a fresh, empty folder that is deleted afterwards:

```bash
# sandbox: build a small app folder and look around
mkdir -p shop/config shop/logs                     # -p creates parents and doesn't fail if they exist
printf 'server.port=8080\n' > shop/config/application.properties   # write one config line
printf 'started\n' > shop/logs/app.log             # write one log line
cd shop                                            # go into the app folder (relative path)
pwd | sed 's#.*/##'                                # print the current folder name (full path trimmed)
ls                                                 # list what's here
find . -type f | sort                              # every file below here, sorted
cat config/application.properties                  # print a file
wc -l logs/app.log                                 # count lines in the log
```

```text
shop
config
logs
./config/application.properties
./logs/app.log
server.port=8080
1 logs/app.log
```

- **`.`** is "here" and **`..`** is "the folder above". `find .` searches from here down.
- **Hidden files** start with a dot (`.bashrc`); `ls -a` shows them.
- **Tip:** use `ls -l` to see sizes, owners and permissions, which the next section explains.

## 3. Permissions: read, write, execute
> **In one line:** every file has an owner, a group and three sets of `rwx` bits (owner, group, others); write them as three octal digits where r = 4, w = 2, x = 1, so `chmod 640` means owner rw, group r, others nothing.
>
> **Picture:** a house with three kinds of keys: the owner's key opens everything, family keys open some rooms, visitors' keys open only the hall.

| Digit | Bits | Meaning on a file | Meaning on a folder |
|---|---|---|---|
| 7 | `rwx` | read, change, run | list, create or delete inside, enter |
| 6 | `rw-` | read and change | list and change names, but can't enter (rarely useful) |
| 5 | `r-x` | read and run | list and enter |
| 4 | `r--` | read only | list names only |
| 0 | `---` | nothing | nothing |

- **Folders need `x` to be entered.** A folder with `r--` lets you see names but not open the files.
- **New files** start from 666 (files) or 777 (folders) minus the **umask**; with the common umask 022 you get 644 and 755.
- **Common safe values:** app jar 644 or 755 if it's a script, config with passwords 600 or 640, private SSH key 600 (ssh refuses looser keys), folders 755 or 750.

This program turns octal modes into `rwx` text and applies a umask, the same way the system does:

```java
public class Perms {                                                            // octal mode <-> rwx text, plus umask
    static String rwx(int mode) {                                               // e.g. 0640 -> rw-r-----
        String bits = "rwxrwxrwx"; StringBuilder sb = new StringBuilder();      // template and result
        for (int i = 0; i < 9; i++) sb.append((mode & (1 << (8 - i))) != 0 ? bits.charAt(i) : '-'); // test each of the 9 bits from the top
        return sb.toString();                                                   // nine characters
    }                                                                           // end rwx

    public static void main(String[] args) {                                    // a few real cases
        int[] modes = {0755, 0644, 0640, 0600, 0750};                           // octal literals start with 0 in Java
        for (int m : modes) System.out.printf("%o -> %s%n", m, rwx(m));         // %o prints octal
        int umask = 022;                                                        // common default umask
        System.out.printf("new file with umask %03o: %o (%s)%n", umask, 0666 & ~umask, rwx(0666 & ~umask)); // files start at 666
        System.out.printf("new folder with umask %03o: %o (%s)%n", umask, 0777 & ~umask, rwx(0777 & ~umask)); // folders start at 777
        int strict = 077;                                                       // a stricter umask for secrets
        System.out.printf("new file with umask %03o: %o (%s)%n", strict, 0666 & ~strict, rwx(0666 & ~strict)); // only the owner
    }                                                                           // end main
}                                                                               // end class
```

```text
755 -> rwxr-xr-x
644 -> rw-r--r--
640 -> rw-r-----
600 -> rw-------
750 -> rwxr-x---
new file with umask 022: 644 (rw-r--r--)
new folder with umask 022: 755 (rwxr-xr-x)
new file with umask 077: 600 (rw-------)
```

**Dry run: `rwx(0640)`**

| Bit position (8 → 0) | Mask | Set in 0640? | Character |
|---|---|---|---|
| 8 (owner r) | 0400 | yes | r |
| 7 (owner w) | 0200 | yes | w |
| 6 (owner x) | 0100 | no | - |
| 5 (group r) | 0040 | yes | r |
| 4 (group w) | 0020 | no | - |
| 3 (group x) | 0010 | no | - |
| 2, 1, 0 (others) | 0004, 0002, 0001 | no | --- |

Result: `rw-r-----`. Now the same thing for real in the sandbox (`stat -c '%a %A %n'` prints the octal mode, the text mode and the name):

```bash
# sandbox: permissions on real files
umask 022                                          # the common default
printf 'db.password=secret\n' > secrets.properties # a file that holds a password
mkdir app                                          # a folder
stat -c '%a %A %n' secrets.properties app          # 644 and 755 from the umask
chmod 600 secrets.properties                       # only the owner may read or write
chmod u=rwx,g=rx,o= app                            # the same idea written with letters: 750
stat -c '%a %A %n' secrets.properties app          # check the result
printf '#!/bin/sh\necho hello from a script\n' > hello.sh   # a tiny script
./hello.sh 2>&1 | sed 's#.*/##' || true            # fails: not executable yet (path trimmed)
chmod +x hello.sh                                  # add execute for everyone who can read it
./hello.sh                                         # now it runs
```

```text
644 -rw-r--r-- secrets.properties
755 drwxr-xr-x app
600 -rw------- secrets.properties
750 drwxr-x--- app
hello.sh: Permission denied
hello from a script
```

- **`Permission denied` on a script** usually means the `x` bit is missing (`chmod +x`), or the folder it lives in is mounted `noexec`.
- **Owner and group** change with `chown user:group file`, which needs admin rights, so it isn't run here.
- **Never `chmod 777`** to "fix" an error: everyone on the machine can then change your file. Find who needs access and give exactly that.

## 4. Processes and signals
> **In one line:** a process is a running program with a PID; you stop it by sending a signal: SIGTERM (15) asks it to finish politely, SIGKILL (9) ends it at once with no clean-up, so always try SIGTERM first and wait.
>
> **Picture:** closing time in a café: first you announce "we're closing" (SIGTERM) and let people finish their coffee; only if someone refuses to leave do you call security (SIGKILL).

| Signal | Number | Can the app catch it? | What it's for |
|---|---|---|---|
| SIGTERM | 15 | yes | polite stop; `kill PID` sends it by default; systemd and Kubernetes send it first |
| SIGINT | 2 | yes | Ctrl+C in a terminal |
| SIGKILL | 9 | **no** | forced stop; nothing runs after it (no shutdown hooks, no flushing) |
| SIGHUP | 1 | yes | terminal closed; some daemons reload config on it |

```bash
# not run: inspecting and stopping a real process touches the system
ps -ef | grep '[j]ava'                             # list Java processes; [j] stops grep matching itself
pgrep -f 'shop.jar'                                # just the PIDs whose command line mentions shop.jar
kill 4127                                          # send SIGTERM (15) to exactly PID 4127 and wait
kill -9 4127                                       # SIGKILL only if it ignored SIGTERM for too long
top -o %CPU                                        # live view sorted by CPU use
```

**What a JVM does on SIGTERM:** it runs shutdown hooks. Spring Boot uses that to shut down gracefully: the web server stops taking new requests, lets requests already running finish within `spring.lifecycle.timeout-per-shutdown-phase` (30 s by default), then closes connection pools. On SIGKILL none of that happens: in-flight requests fail and buffered logs may be lost.

This program simulates the stop sequence a service manager uses: SIGTERM, wait up to a grace period for in-flight requests, then SIGKILL whatever is left:

```java
import java.util.*;                                                             // lists

public class GracefulStop {                                                     // SIGTERM -> grace period -> SIGKILL
    static void stop(String label, int[] remainingMs, int graceMs) {            // remaining time of each in-flight request
        int finished = 0, killed = 0, waited = 0;                               // counters
        for (int r : remainingMs) {                                             // each request
            if (r <= graceMs) { finished++; waited = Math.max(waited, r); }     // completes inside the grace period
            else killed++;                                                      // still running when SIGKILL arrives
        }                                                                       // end requests
        int stopTime = killed > 0 ? graceMs : waited;                           // stops early if everything finished
        System.out.printf("%-28s finished %d, cut off %d, stopped after %,d ms%s%n", label, finished, killed, stopTime, killed > 0 ? " (SIGKILL)" : ""); // summary
    }                                                                           // end stop

    public static void main(String[] args) {                                    // three ways to stop the same app
        int[] inflight = {120, 900, 2_500, 14_000, 45_000};                     // ms left for five requests (one slow report)
        stop("kill -9 straight away", inflight, 0);                             // no grace at all
        stop("grace 30 s (Spring default)", inflight, 30_000);                  // the default shutdown phase timeout
        stop("grace 60 s", inflight, 60_000);                                   // a longer phase timeout
    }                                                                           // end main
}                                                                               // end class
```

```text
kill -9 straight away        finished 0, cut off 5, stopped after 0 ms (SIGKILL)
grace 30 s (Spring default)  finished 4, cut off 1, stopped after 30,000 ms (SIGKILL)
grace 60 s                   finished 5, cut off 0, stopped after 45,000 ms
```

- **The outer timeout must be longer than the inner one.** If systemd's `TimeoutStopSec=` (or Kubernetes' grace period, Day 7) is shorter than Spring's phase timeout, the manager sends SIGKILL in the middle of your graceful shutdown.
- **Exact PID only:** `kill 4127` affects one process. `pkill java` or `killall java` stop every matching process, possibly someone else's. Check with `ps -p 4127 -o pid,cmd` first.
- **Zombie** = a finished child whose parent hasn't collected its exit code; it uses no CPU or memory beyond a table entry. **Orphan** = a child whose parent died; PID 1 adopts it.

## 5. Ports: who is listening?
> **In one line:** a port is a number (0–65535) that routes a connection to one listening program; only one program can listen on a given address and port, ports below 1024 need extra rights, and `127.0.0.1` means "only this machine".
>
> **Picture:** apartment numbers in one building: the building is the IP address, the apartment is the port, and only one family lives in each apartment.

| Address you bind | Who can connect |
|---|---|
| `127.0.0.1:8080` (loopback) | only programs on the same machine |
| `0.0.0.0:8080` (all IPv4 addresses) | anyone who can reach the machine on any of its addresses |
| `[::]:8080` | all IPv6 (and usually IPv4) addresses |

```bash
# not run: listing real sockets and their owners touches the system
ss -ltnp                                           # -l listening, -t TCP, -n numbers, -p owning process (needs rights for others' processes)
ss -ltnp 'sport = :8080'                           # who listens on port 8080?
curl -sS -o /dev/null -w '%{http_code}\n' http://127.0.0.1:8080/actuator/health   # does the app answer locally?
```

This program proves "one listener per port" with real sockets inside this one JVM, on loopback only, closed straight away:

```java
import java.net.*;                                                              // ServerSocket, InetAddress

public class PortClash {                                                        // two listeners on one port
    public static void main(String[] args) throws Exception {                   // entry point
        InetAddress lo = InetAddress.getLoopbackAddress();                      // 127.0.0.1: only this machine
        try (ServerSocket first = new ServerSocket(0, 50, lo)) {                // port 0 = let the OS pick a free port
            int port = first.getLocalPort();                                    // the port we got
            System.out.println("first listener bound: " + (port > 1023 ? "a free high port" : "a low port")); // don't print the number: it changes every run
            try (ServerSocket second = new ServerSocket(port, 50, lo)) {        // try the same address and port again
                System.out.println("second listener bound too (unexpected)");   // shouldn't happen
            } catch (BindException e) {                                         // what you see when 8080 is taken
                System.out.println("second listener failed: BindException (" + e.getMessage().replaceAll(" \\(.*", "") + ")"); // trim OS detail
            }                                                                   // end second
        }                                                                       // first is closed here
        try (ServerSocket again = new ServerSocket(0, 50, lo)) {                // after closing, ports are free again
            System.out.println("after closing, binding works again");           // confirm
        }                                                                       // closed
    }                                                                           // end main
}                                                                               // end class
```

```text
first listener bound: a free high port
second listener failed: BindException (Address already in use)
after closing, binding works again
```

- **"Address already in use" at startup** = something else listens on that port, often an old copy of your own app. Find it with `ss -ltnp 'sport = :8080'`, then stop exactly that PID (SIGTERM first).
- **Works locally, not from outside:** the app bound `127.0.0.1`, or a firewall or security group blocks the port (Day 3, Day 9).
- **Ports below 1024** need root or the `CAP_NET_BIND_SERVICE` capability. Run the app on 8080 and put a proxy or load balancer on 80 and 443.

## 6. Logs: where they are and how to read them
> **In one line:** services log either to files (often under `/var/log` or the app's own `logs/` folder) or to the systemd journal; read the end with `tail -n`, follow live with `tail -f`, and search with `grep`.
>
> **Picture:** a ship's logbook: every event is written down with the time, and the captain reads the last pages first when something goes wrong.

```bash
# not run: reading real system logs touches the system
tail -n 100 /var/log/nginx/error.log               # last 100 lines of a log file
tail -f /opt/shop/logs/app.log                     # follow new lines as they arrive (Ctrl+C to stop)
journalctl -u shop.service --since '10 min ago'    # the journal for one systemd unit
journalctl -u shop.service -p err -n 50            # only error priority and above, last 50
journalctl -u shop.service -f                      # follow the unit's journal live
```

The sandbox session below writes a small access log (the format web servers use: client address, time, request, status, bytes, time taken in milliseconds) and then searches it. Every later example in this note uses the same file:

```bash
# sandbox: a small access log and the first searches
printf '%s\n' '10.0.0.5 [05/Dec/2026:10:00:01] "GET /api/orders HTTP/1.1" 200 512 35' > access.log   # request 1
printf '%s\n' '10.0.0.7 [05/Dec/2026:10:00:02] "GET /api/orders/42 HTTP/1.1" 404 98 12' >> access.log   # request 2
printf '%s\n' '10.0.0.5 [05/Dec/2026:10:00:03] "POST /api/orders HTTP/1.1" 201 230 88' >> access.log   # request 3
printf '%s\n' '10.0.0.9 [05/Dec/2026:10:00:04] "GET /api/products HTTP/1.1" 500 120 1450' >> access.log   # request 4
printf '%s\n' '10.0.0.5 [05/Dec/2026:10:00:05] "GET /api/products HTTP/1.1" 200 2048 40' >> access.log   # request 5
printf '%s\n' '10.0.0.7 [05/Dec/2026:10:00:06] "GET /actuator/health HTTP/1.1" 200 15 2' >> access.log   # request 6
printf '%s\n' '10.0.0.9 [05/Dec/2026:10:00:07] "GET /api/products HTTP/1.1" 503 0 3000' >> access.log   # request 7
printf '%s\n' '10.0.0.5 [05/Dec/2026:10:00:08] "GET /api/orders HTTP/1.1" 200 512 31' >> access.log   # request 8
wc -l access.log                                   # how many requests
grep -c '" 5[0-9][0-9] ' access.log                # count server errors: status 500-599 right after the closing quote
grep '" 5[0-9][0-9] ' access.log                   # show them
grep -v actuator access.log | wc -l                # -v inverts: requests that aren't health checks
grep -n 'POST' access.log                          # -n adds line numbers
```

```text
8 access.log
2
10.0.0.9 [05/Dec/2026:10:00:04] "GET /api/products HTTP/1.1" 500 120 1450
10.0.0.9 [05/Dec/2026:10:00:07] "GET /api/products HTTP/1.1" 503 0 3000
7
3:10.0.0.5 [05/Dec/2026:10:00:03] "POST /api/orders HTTP/1.1" 201 230 88
```

- **Search the pattern that's unique to what you want.** `grep 500` would also match a 500-byte response; `'" 5[0-9][0-9] '` anchors the status after the closing quote.
- **`grep -i`** ignores case; **`grep -E`** allows `a|b`; **`grep -r`** searches folders; **`grep -A 3 -B 3`** shows 3 lines after and before each match, which is how you read a stack trace around an ERROR line.
- **Rotated logs** (`app.log.1`, `app.log.2.gz`) hold older lines; `zgrep` searches the compressed ones.

## 7. Text pipelines: awk, sort, uniq, cut
> **In one line:** a pipeline passes each command's output to the next; `awk` picks columns and does sums, `sort | uniq -c | sort -rn` counts and ranks, and together they answer most "what's going on?" questions in one line.
>
> **Picture:** a kitchen line: one cook washes, one chops, one fries; each does one thing and passes the plate on.

`awk` splits each line into fields `$1`, `$2`, … by spaces; `NF` is the number of fields, so `$NF` is the last one. In our log, `$1` is the client, `$2` the time in brackets, `$3` the method with a leading quote, `$4` the path, `$5` the protocol, `$6` the status, `$7` the bytes and `$8` (also `$NF`) the time in ms.

```bash
# sandbox: answering questions about the log with pipelines
printf '%s\n' '10.0.0.5 [05/Dec/2026:10:00:01] "GET /api/orders HTTP/1.1" 200 512 35' > access.log   # request 1
printf '%s\n' '10.0.0.7 [05/Dec/2026:10:00:02] "GET /api/orders/42 HTTP/1.1" 404 98 12' >> access.log   # request 2
printf '%s\n' '10.0.0.5 [05/Dec/2026:10:00:03] "POST /api/orders HTTP/1.1" 201 230 88' >> access.log   # request 3
printf '%s\n' '10.0.0.9 [05/Dec/2026:10:00:04] "GET /api/products HTTP/1.1" 500 120 1450' >> access.log   # request 4
printf '%s\n' '10.0.0.5 [05/Dec/2026:10:00:05] "GET /api/products HTTP/1.1" 200 2048 40' >> access.log   # request 5
printf '%s\n' '10.0.0.7 [05/Dec/2026:10:00:06] "GET /actuator/health HTTP/1.1" 200 15 2' >> access.log   # request 6
printf '%s\n' '10.0.0.9 [05/Dec/2026:10:00:07] "GET /api/products HTTP/1.1" 503 0 3000' >> access.log   # request 7
printf '%s\n' '10.0.0.5 [05/Dec/2026:10:00:08] "GET /api/orders HTTP/1.1" 200 512 31' >> access.log   # request 8
echo '--- requests per client'                     # heading
awk '{print $1}' access.log | sort | uniq -c | sort -k1,1rn -k2,2   # count each client: most first, ties by address
echo '--- requests per status'                     # heading
awk '{print $6}' access.log | sort | uniq -c       # count each status code
echo '--- slow requests (over 1000 ms)'            # heading
awk '$NF > 1000 {print $4, $6, $NF " ms"}' access.log   # a condition before the braces filters lines
echo '--- total bytes and average time'            # heading
awk '{b += $7; t += $NF} END {printf "%d bytes, %.1f ms average\n", b, t / NR}' access.log   # END runs after the last line; NR = line count
echo '--- error rate per path'                     # heading
awk '{n[$4]++; if ($6 >= 500) e[$4]++} END {for (p in n) printf "%s %d/%d\n", p, e[p] + 0, n[p]}' access.log | sort   # arrays keyed by path
```

```text
--- requests per client
      4 10.0.0.5
      2 10.0.0.7
      2 10.0.0.9
--- requests per status
      4 200
      1 201
      1 404
      1 500
      1 503
--- slow requests (over 1000 ms)
/api/products 500 1450 ms
/api/products 503 3000 ms
--- total bytes and average time
3535 bytes, 582.2 ms average
--- error rate per path
/actuator/health 0/1
/api/orders 0/3
/api/orders/42 0/1
/api/products 2/3
```

**Dry run: `awk '{print $1}' | sort | uniq -c | sort -k1,1rn -k2,2`**

| Step | Output (one item per line, shown in a row) |
|---|---|
| `awk '{print $1}'` | .5 .7 .5 .9 .5 .7 .9 .5 (addresses shortened) |
| `sort` | .5 .5 .5 .5 .7 .7 .9 .9 (equal lines now sit together) |
| `uniq -c` | 4 .5, 2 .7, 2 .9 (counts runs of equal lines) |
| `sort -k1,1rn -k2,2` | 4 .5 first, then the two 2s by address: .7 before .9 |

- **`uniq` only merges neighbours,** so always `sort` before `uniq -c`.
- **`sort -n`** sorts numbers by value (`9 < 10`); plain `sort` sorts text (`10 < 9`). **`-r`** reverses; **`-k1,1rn -k2,2`** sorts by column 1 as a number, biggest first, then by column 2 as text. Plain `sort -rn` breaks ties by comparing whole lines in reverse, so equal counts come out in reverse address order: say which tie order you want.
- **`cut -d' ' -f1`** is a simpler `awk '{print $1}'` for single-character separators.
- **`sed 's/old/new/g'`** replaces text in a stream; with `-i` it edits the file itself, so make a copy first.

The same questions in Java, for when a log needs real parsing (a Spring Boot admin endpoint, a test that checks logs, or a file too odd for awk):

```java
import java.util.*;                                                             // maps, lists
import java.util.stream.*;                                                      // streams

public class LogStats {                                                         // awk's job, in Java
    public static void main(String[] args) {                                    // the eight access-log lines
        List<String> log = List.of(                                             // same data as the sandbox
            "10.0.0.5 [05/Dec/2026:10:00:01] \"GET /api/orders HTTP/1.1\" 200 512 35", // line 1
            "10.0.0.7 [05/Dec/2026:10:00:02] \"GET /api/orders/42 HTTP/1.1\" 404 98 12", // line 2
            "10.0.0.5 [05/Dec/2026:10:00:03] \"POST /api/orders HTTP/1.1\" 201 230 88", // line 3
            "10.0.0.9 [05/Dec/2026:10:00:04] \"GET /api/products HTTP/1.1\" 500 120 1450", // line 4
            "10.0.0.5 [05/Dec/2026:10:00:05] \"GET /api/products HTTP/1.1\" 200 2048 40", // line 5
            "10.0.0.7 [05/Dec/2026:10:00:06] \"GET /actuator/health HTTP/1.1\" 200 15 2", // line 6
            "10.0.0.9 [05/Dec/2026:10:00:07] \"GET /api/products HTTP/1.1\" 503 0 3000", // line 7
            "10.0.0.5 [05/Dec/2026:10:00:08] \"GET /api/orders HTTP/1.1\" 200 512 31"); // line 8
        Map<String, Long> perClient = new TreeMap<>(); int errors = 0; List<Integer> times = new ArrayList<>(); // results
        for (String line : log) {                                               // each line
            String[] f = line.split(" ");                                       // awk-style fields (0-based here)
            perClient.merge(f[0], 1L, Long::sum);                               // $1 counts
            if (Integer.parseInt(f[5]) >= 500) errors++;                        // $6 is the status
            times.add(Integer.parseInt(f[f.length - 1]));                       // $NF is the time in ms
        }                                                                       // end lines
        System.out.println("per client: " + perClient);                         // like uniq -c
        System.out.printf("server errors: %d of %d (%.1f%%)%n", errors, log.size(), 100.0 * errors / log.size()); // error rate
        List<Integer> sorted = times.stream().sorted().collect(Collectors.toList()); // ascending times
        int p50 = sorted.get((int) Math.ceil(0.50 * sorted.size()) - 1);       // nearest-rank median
        int p95 = sorted.get((int) Math.ceil(0.95 * sorted.size()) - 1);       // nearest-rank 95th percentile
        System.out.println("times sorted: " + sorted + ", p50 " + p50 + " ms, p95 " + p95 + " ms"); // the tail is what users feel
    }                                                                           // end main
}                                                                               // end class
```

```text
per client: {10.0.0.5=4, 10.0.0.7=2, 10.0.0.9=2}
server errors: 2 of 8 (25.0%)
times sorted: [2, 12, 31, 35, 40, 88, 1450, 3000], p50 35 ms, p95 3000 ms
```

The average from the sandbox was 582.2 ms, but the median request took 35 ms: two slow failures pull the average up. That's why dashboards show percentiles (Day 12).

## 8. Running your app as a systemd service
> **In one line:** a unit file tells systemd how to start your jar, as which user, with which environment, when to restart it, and how long to wait on stop; `systemctl` controls it and `journalctl` reads its logs.
>
> **Picture:** a building caretaker with written instructions: "start the boiler at 6, restart it if it fails, but if it fails five times in ten seconds, stop and call someone".

```ini
# not run: /etc/systemd/system/shop.service, a unit file for a Spring Boot jar
[Unit]
Description=Shop service (Spring Boot)
After=network-online.target
Wants=network-online.target

[Service]
User=shop
Group=shop
WorkingDirectory=/opt/shop
EnvironmentFile=/etc/shop/shop.env
ExecStart=/usr/bin/java -Xmx512m -jar /opt/shop/app.jar
SuccessExitStatus=143
Restart=on-failure
RestartSec=5s
TimeoutStopSec=45s

[Install]
WantedBy=multi-user.target
```

| Line | Why it's there |
|---|---|
| `User=shop` | never run the app as root; a dedicated user with no login |
| `EnvironmentFile=` | secrets and settings outside the jar; the file is mode 600 |
| `SuccessExitStatus=143` | a JVM stopped by SIGTERM exits with 128 + 15 = 143; this tells systemd that's a clean stop |
| `Restart=on-failure` | restart after a crash or a non-zero exit; the default is `no` |
| `RestartSec=5s` | wait between restarts; the default is only 100 ms |
| `TimeoutStopSec=45s` | SIGTERM, then SIGKILL after 45 s; longer than Spring's 30 s shutdown phase. The default is 90 s |

```bash
# not run: controlling a real service touches the system
sudo systemctl daemon-reload                       # re-read unit files after editing one
sudo systemctl enable --now shop.service           # start now and at every boot
systemctl status shop.service                      # state, PID, last log lines
sudo systemctl restart shop.service                # stop (SIGTERM...) then start
systemctl is-active shop.service                   # prints active, inactive or failed
sudo systemctl reset-failed shop.service           # clear the failed state after fixing the cause
```

**The start rate limit.** systemd allows at most `StartLimitBurst=` starts within `StartLimitIntervalSec=` (by default 5 starts in 10 s). One more start inside the window and the unit becomes `failed` and stays down until someone runs `reset-failed`. With the default `RestartSec=` of 100 ms, a crashing app burns its five starts in under a second. This program simulates both settings:

```java
import java.util.*;                                                             // deque

public class RestartLimit {                                                     // Restart=on-failure with a start rate limit
    static void simulate(String label, int restartSecMs, int crashAfterMs) {    // app crashes crashAfterMs after each start
        int burst = 5, intervalMs = 10_000;                                     // the defaults: 5 starts per 10 s
        Deque<Integer> starts = new ArrayDeque<>(); int t = 0;                  // recent start times, clock
        for (int attempt = 1; attempt <= 20; attempt++) {                       // keep restarting
            while (!starts.isEmpty() && starts.peekFirst() <= t - intervalMs) starts.pollFirst(); // forget starts outside the window
            if (starts.size() >= burst) {                                       // too many recent starts
                System.out.printf("%-30s start %d refused at %,d ms: unit FAILED (limit %d in %d s)%n", label, attempt, t, burst, intervalMs / 1000); // gives up
                return;                                                         // stays down
            }                                                                   // end limit
            starts.addLast(t);                                                  // record this start
            t += crashAfterMs + restartSecMs;                                   // runs, crashes, waits RestartSec
        }                                                                       // end attempts
        System.out.printf("%-30s still restarting after 20 starts (%,d ms)%n", label, t); // never hit the limit
    }                                                                           // end simulate

    public static void main(String[] args) {                                    // a bad config makes the app crash 1 s after start
        simulate("RestartSec=100ms (default)", 100, 1_000);                     // fast restarts
        simulate("RestartSec=5s", 5_000, 1_000);                                // slower restarts
    }                                                                           // end main
}                                                                               // end class
```

```text
RestartSec=100ms (default)     start 6 refused at 5,500 ms: unit FAILED (limit 5 in 10 s)
RestartSec=5s                  still restarting after 20 starts (120,000 ms)
```

**Dry run: `RestartSec=100ms`, crash 1 s after each start**

| Start | Time (ms) | Starts in the last 10 s before it | Allowed? |
|---|---|---|---|
| 1 | 0 | 0 | yes |
| 2 | 1,100 | 1 | yes |
| 3 | 2,200 | 2 | yes |
| 4 | 3,300 | 3 | yes |
| 5 | 4,400 | 4 | yes |
| 6 | 5,500 | 5 (0 to 4,400) | **no: FAILED** |

With `RestartSec=5s` each cycle is 6 s, so at most two starts ever fall inside a 10-second window and the unit keeps retrying. Note the limit counts starts in a sliding window: an app that crashes 2 s after each start with the default 100 ms (a 2.1 s cycle) never has more than 5 starts in any 10 s and keeps restarting forever, so the limit is no substitute for alerts. That's good for a dependency that comes back (a database restarting); it's pointless for a config error, so alert on restart counts too.

## 9. Environment variables and exit codes
> **In one line:** settings reach your app as environment variables (Spring Boot maps `SPRING_DATASOURCE_URL` to `spring.datasource.url`), every command returns an exit code (0 = success), and scripts should stop at the first failure.
>
> **Picture:** a note pinned to the worker's coat (the environment) and a thumbs-up or thumbs-down when the job ends (the exit code).

```bash
# sandbox: environment variables and exit codes
export SERVER_PORT=9090                            # export makes it visible to child processes
bash -c 'echo "child sees SERVER_PORT=$SERVER_PORT"'   # a child process inherits exported variables
LOCAL_ONLY=1                                       # not exported: only this shell knows it
bash -c 'echo "child sees LOCAL_ONLY=${LOCAL_ONLY:-<unset>}"'   # :- gives a default when unset
grep -q 'nothing-here' /dev/null || echo "grep found nothing: exit code $?"   # grep returns 1 when nothing matches
true; echo "true returns $?"                       # $? is the exit code of the last command
bash -c 'exit 143' || echo "a JVM killed by SIGTERM would report $?"   # 128 + signal number
bash -c 'set -e; false; echo never printed' || echo "set -e stopped the script at the first failure"   # fail fast in scripts
```

```text
child sees SERVER_PORT=9090
child sees LOCAL_ONLY=<unset>
grep found nothing: exit code 1
true returns 0
a JVM killed by SIGTERM would report 143
set -e stopped the script at the first failure
```

| Exit code | Meaning |
|---|---|
| 0 | success |
| 1 | general failure (or "no match" for grep) |
| 126 | found but not executable |
| 127 | command not found |
| 128 + N | killed by signal N: 130 = Ctrl+C (2), 137 = SIGKILL (9), 143 = SIGTERM (15) |

- **137 in a container or on a server** usually means the kernel's out-of-memory killer (or someone) sent SIGKILL (Day 7).
- **Scripts:** start with `set -euo pipefail`: stop on errors (`-e`), on unset variables (`-u`) and on a failure anywhere in a pipeline (`pipefail`).
- **Secrets in environment variables** are visible to anyone who can read the process's environment (`/proc/PID/environ` for the same user or root); prefer files with mode 600 or a secret manager (Day 13).

## 10. Disk, memory and CPU at a glance
> **In one line:** `df -h` shows free space per disk, `du -sh` shows what's using it, `free -h` shows memory, and `uptime` shows load; a full disk or a memory-starved JVM causes more outages than clever bugs.
>
> **Picture:** checking fuel, oil and temperature before a long drive.

```bash
# not run: these read the real machine's state
df -h                                              # free space per filesystem; watch anything over 90%
du -sh /var/log/* | sort -h | tail -5              # the five biggest things in /var/log
free -h                                            # memory: look at "available", not "free"
uptime                                             # load averages over 1, 5 and 15 minutes
nproc                                              # number of CPUs: a load above this means waiting
```

```bash
# sandbox: du on our own small folder
mkdir -p logs                                      # a logs folder
head -c 300000 /dev/zero > logs/app.log.1          # a 300 KB old log (zeros, just for size)
head -c 50000 /dev/zero > logs/app.log             # a 50 KB current log
du -k logs/* | sort -n                             # sizes in KB, smallest first
find logs -name '*.log.*' -size +100k              # rotated logs bigger than 100 KB: candidates to compress or delete
```

```text
52	logs/app.log
296	logs/app.log.1
logs/app.log.1
```

- **"No space left on device"** with `df` showing free space can mean the filesystem ran out of **inodes** (too many small files); check `df -i`.
- **Deleted but still open:** if you delete a big log a process still writes to, the space isn't freed until the process closes it. Truncate instead (`: > app.log`) or restart the process cleanly.
- **Load average** counts processes running or waiting; on a 4-CPU machine a load of 4 is busy, 12 is overloaded.

## 11. Common mistakes
> **In one line:** most server accidents come from too much power (root, 777, `kill -9`, `pkill`), too little patience (no grace period) or too little reading (not checking logs first).
>
> **Picture:** the classic DIY injuries: using the biggest hammer for every nail.

| Mistake | What goes wrong | Do this instead |
|---|---|---|
| `chmod -R 777` to fix "permission denied" | anyone can change or replace your files | find which user needs which access; 640 or 750 |
| Running the app as root | a bug becomes full control of the machine | a dedicated `User=` in the unit |
| `kill -9` first | no graceful shutdown; in-flight requests fail, buffers lost | SIGTERM, wait, then SIGKILL only if needed |
| `pkill java` | stops every Java process, maybe other people's | `kill <exact PID>` after checking it with `ps -p` |
| `grep 500 access.log` | matches sizes and times too | anchor the field: `'" 5[0-9][0-9] '` or `awk '$6 >= 500'` |
| `uniq -c` without `sort` | counts only neighbours | `sort` first, then `uniq -c` |
| Deleting a log the app still writes | space isn't freed | truncate it or let logrotate handle it |
| `Restart=always` with default `RestartSec=` | a broken config crash-loops hundreds of times | `on-failure`, a real `RestartSec=`, and an alert |
| Secrets in the unit file's `Environment=` | readable by anyone who can read the unit | `EnvironmentFile=` with mode 600, or a secret manager |
| Binding the app to `127.0.0.1` behind nothing | "works locally, unreachable outside" | bind `0.0.0.0` behind a firewall, or put a proxy in front |

## 12. Every-corner checklist
> **In one line:** ten questions to ask before you call a Linux setup done.
>
> **Picture:** a pilot's walk around the plane before take-off.

1. Does the app run as its own non-root user?
2. Are config files with secrets mode 600 (or 640 with a dedicated group)?
3. Does the unit have `Restart=on-failure`, a sensible `RestartSec=`, and `SuccessExitStatus=143`?
4. Is `TimeoutStopSec=` longer than Spring's shutdown phase timeout?
5. Do you know where the logs go (file or journal), and are they rotated?
6. Can you find the app's PID and port in under a minute (`systemctl status`, `ss -ltnp`)?
7. Is the app bound to the right address (loopback behind a local proxy, or all addresses behind a firewall)?
8. Is there an alert for disk over 85–90%, and for repeated restarts?
9. Do scripts use `set -euo pipefail` and check exit codes?
10. If the machine reboots, does the service start by itself (`systemctl enable`)?

## 13. Interview questions with answers
> **In one line:** ten questions that keep coming up, each with a short, complete answer.
>
> **Picture:** flashcards in your pocket on the way to the interview.

1. **What does `chmod 750 dir` mean?** Owner rwx, group r-x (can list and enter), others nothing.
2. **Why can't you open a file in a folder you can list?** Listing needs `r`; entering and opening files needs `x` on the folder.
3. **Difference between SIGTERM and SIGKILL?** SIGTERM (15) can be caught and lets the app shut down cleanly; SIGKILL (9) can't be caught and ends it immediately.
4. **How does Spring Boot shut down gracefully?** On SIGTERM the JVM runs shutdown hooks; Spring stops accepting new requests, waits up to `spring.lifecycle.timeout-per-shutdown-phase` (30 s by default) for running ones, then closes resources.
5. **Port 8080 is "already in use". What do you do?** `ss -ltnp 'sport = :8080'` to find the PID and program, decide if it's an old copy of your app, stop exactly that PID with SIGTERM, or change the port.
6. **What does exit code 137 mean?** 128 + 9: the process got SIGKILL, often from the out-of-memory killer.
7. **How do you find the top clients in an access log?** `awk '{print $1}' access.log | sort | uniq -c | sort -rn | head`.
8. **What does `Restart=on-failure` do, and what can stop it?** systemd restarts the service after a crash or non-zero exit, waiting `RestartSec=`; the start rate limit (5 starts in 10 s by default) marks it failed if it restarts too often.
9. **Why not run the app as root?** Any bug or exploit then has full control of the machine; least privilege limits the damage.
10. **The disk is full. How do you investigate?** `df -h` to find the filesystem, `du -sh` down the tree to find the folder, check for deleted-but-open files and inodes (`df -i`), then rotate or compress logs and fix whatever wrote so much.

## 14. Scenario-based questions
> **In one line:** real situations, each with the steps you'd take, in order.
>
> **Picture:** the on-call engineer's notebook of "what I did last time".

1. **The service won't start: `Permission denied` reading `application.properties`.** Check `ls -l` on the file and every folder above it; the service user needs `r` on the file and `x` on each folder. Fix with the right group and 640, not 777.
2. **After a deploy, port 8080 is in use.** The old process didn't stop. Find its PID with `ss -ltnp`, check it with `ps -p PID -o pid,cmd`, SIGTERM it and wait; then fix why it didn't stop (it was started by hand, outside systemd).
3. **Users see errors during every deploy.** The app is killed with SIGKILL or the stop timeout is shorter than in-flight requests. Use SIGTERM, Spring's graceful shutdown and a `TimeoutStopSec=` longer than the phase timeout; remove the instance from the load balancer first (Day 3).
4. **`systemctl status` says `failed (Result: start-limit-hit)`.** It crash-looped past the rate limit. Read `journalctl -u shop -n 100` for the first error, fix the cause, then `systemctl reset-failed shop` and start it.
5. **The app logs nothing after a restart.** Check whether it logs to a file or the journal; check the working directory and that the user can write the logs folder; check `journalctl -u`.
6. **Error rate spiked at 10:05. Which endpoint?** `awk '$6 >= 500 {print $4}' access.log | sort | uniq -c | sort -rn` around that time; then read the app log near the first error with `grep -B 5 -A 20`.
7. **The disk filled up overnight.** `df -h`, then `du -sh /var/log/* /opt/shop/*`; usually an unrotated log or a debug level left on. Compress or remove old rotated files, fix rotation and the log level, add a disk alert.
8. **You deleted a 20 GB log but `df` still shows the disk full.** The app still holds the file open. Restart the app cleanly (or truncate next time); `lsof +L1` lists deleted-but-open files.
9. **A script "succeeded" but did nothing.** A command in the middle failed and the script carried on. Add `set -euo pipefail`, check exit codes, and log each step.
10. **The service runs in a terminal but not under systemd.** Different environment: no `.bashrc` variables, a different working directory and user. Put settings in `EnvironmentFile=`, set `WorkingDirectory=`, and use absolute paths in `ExecStart=`.
11. **A process shows as `<defunct>`.** It's a zombie: finished, waiting for its parent to read its exit code. Fix the parent (it must wait for children); killing the zombie does nothing.
12. **The machine is slow; load average is 20 on 4 CPUs.** Use `top` to see whether it's CPU (high `%us`), waiting on disk (high `wa`), or many blocked threads; find the PID responsible before restarting anything.
13. **The app works on the server but not from your laptop.** It binds `127.0.0.1`, or a firewall or security group blocks the port. Check `ss -ltn` for the bound address, then the network path (Day 3).
14. **Exit code 143 makes systemd mark your app as failed after every stop.** That's the JVM reporting SIGTERM; add `SuccessExitStatus=143` so a normal stop counts as clean.

## 15. Practice tasks
> **In one line:** short exercises to do with the programs and sandbox sessions above.
>
> **Picture:** practice scales before playing a piece.

1. In `Perms`, add umask 027. Predict the file and folder modes, then run it.
2. In `GracefulStop`, add a request that needs 29,000 ms. Does the 30-second grace period save it?
3. In the pipeline sandbox, add a line for `10.0.0.7` with status 502 and 2,200 ms. Predict every changed output line.
4. In `RestartLimit`, find the smallest `RestartSec=` (in steps of 100 ms) that never hits the limit when the app crashes 1 s after each start.
5. Write the `awk` command that prints the average time per path.
6. Then do the [Day 1 practice set](day-01-practice-problems.md).

## 16. Quick revision
> **In one line:** the whole day in ten lines.
>
> **Picture:** the sticky note on your monitor.

- `/etc` config, `/var/log` logs, `/opt` apps, `/tmp` scratch; `.` here, `..` up.
- Permissions: owner, group, others × rwx; r = 4, w = 2, x = 1; folders need `x` to enter; umask 022 gives 644 and 755.
- Never 777 and never root for apps; secrets 600.
- SIGTERM (15) first, then wait, SIGKILL (9) only if needed; exit 143 = SIGTERM, 137 = SIGKILL.
- Spring Boot shuts down gracefully on SIGTERM; the outer stop timeout must exceed the inner one.
- One listener per address and port; `127.0.0.1` is local only; `ss -ltnp` shows who listens.
- Logs: `tail -f`, `journalctl -u unit`, `grep -B/-A`; anchor patterns to the right field.
- `awk '{print $1}' | sort | uniq -c | sort -rn` counts and ranks anything.
- systemd: `Restart=on-failure`, `RestartSec=` (default 100 ms), `TimeoutStopSec=` (default 90 s), start limit 5 in 10 s.
- Scripts: `set -euo pipefail`; check `df -h`, `du -sh`, `free -h` before blaming code.

---

**Next:** [Day 1 practice set](day-01-practice-problems.md), then [Day 2: Git deep dive](day-02-git-deep-dive.md).
