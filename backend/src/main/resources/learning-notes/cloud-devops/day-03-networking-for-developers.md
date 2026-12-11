# Cloud and DevOps Day 3: Networking for Developers

**Goal:** know what happens on the wire between a user's browser and your Spring Boot service, well enough to debug it: IP addresses and CIDR ranges, DNS names and their caching, TCP connections and UDP datagrams, ports, TLS certificates and handshakes, keep-alive and connection pools, proxies, and load balancers with health checks. Each idea has a small JDK 21 program; a few of them open real connections, but only on the loopback address inside one JVM. Commands that would touch a real network (`dig`, `curl`, `openssl`) are shown and marked `# not run`.

**Facts used today:** read on 2026-12-05 from official sources, no copies kept: the private IPv4 ranges from RFC 1918 (10.0.0.0/8, 172.16.0.0/12, 192.168.0.0/16); TLS 1.3's one-round-trip full handshake and its optional 0-RTT mode from RFC 8446; and Linux's default local (ephemeral) port range, 32768–60999, from the kernel's `ip-sysctl` documentation. The JVM's DNS cache defaults (30 s for successful lookups when no security manager is set, 10 s for failed ones) were read from the `conf/security/java.security` file of the JDK 21 installed here.

## 1. Words you need today
> **In one line:** an IP address finds the machine, a port finds the program, DNS turns names into addresses, TCP gives a reliable byte stream, TLS encrypts it, and proxies and load balancers stand in the middle.
>
> **Picture:** posting a letter: the street address (IP), the flat number (port), the phone book (DNS), registered mail with delivery receipts (TCP), a sealed envelope (TLS), and a building's front desk (proxy) that hands it to the right person.

| Word | Meaning in one line | Example |
|---|---|---|
| IP address | A machine's network address | `10.0.1.25`, `2001:db8::1` |
| CIDR | An address range written as start/prefix length | `10.0.1.0/24` = 256 addresses |
| DNS | The system that maps names to addresses | `api.shop.com → 203.0.113.10` |
| TTL | How long a DNS answer may be cached, in seconds | 300 |
| TCP | Reliable, ordered byte stream with a connection | HTTP/1.1, HTTP/2, JDBC |
| UDP | Single datagrams, no connection, no delivery guarantee | DNS queries, metrics, video, HTTP/3 (over QUIC) |
| RTT | Round-trip time: there and back | 1 ms in a data centre, 80 ms across a continent |
| TLS | Encryption and identity on top of TCP | the S in HTTPS |
| Proxy | A middleman that forwards requests | nginx in front of your app |
| Load balancer | A proxy that spreads requests over several servers | an AWS Application Load Balancer |

## 2. The journey of one HTTPS request
> **In one line:** a first request pays for DNS, the TCP handshake (1 RTT), the TLS 1.3 handshake (1 RTT) and then the request itself (1 RTT); a reused connection pays only the last one, which is why keep-alive and connection pools matter so much.
>
> **Picture:** the first visit to a new office: find the address, ring the bell and wait, show ID at reception, and only then ask your question; the next question on the same visit is just the question.

| Step | What happens | Round trips |
|---|---|---|
| 1. DNS lookup | resolve `api.shop.com` (often cached: 0) | 0–1 or more |
| 2. TCP handshake | SYN → SYN-ACK → ACK | 1 |
| 3. TLS 1.3 handshake | ClientHello → ServerHello + certificate + Finished → Finished | 1 (TLS 1.2: 2) |
| 4. HTTP request and response | GET → 200 OK | 1 (+ server time) |
| Next request, same connection | only step 4 | 1 |

This program adds up the waiting time for a user far away and for a server talking to a database in the same data centre:

```java
public class RequestCost {                                                      // how long a request waits on the network
    static void cost(String label, double rttMs, boolean dnsCached, int tlsRtts, double serverMs) { // one scenario
        double dns = dnsCached ? 0 : rttMs;                                     // one lookup if not cached (to a nearby resolver it's often less)
        double cold = dns + rttMs + tlsRtts * rttMs + rttMs + serverMs;         // DNS + TCP + TLS + request
        double warm = rttMs + serverMs;                                         // reused connection: just the request
        System.out.printf("%-34s cold %6.1f ms, warm %6.1f ms (%.1fx)%n", label, cold, warm, cold / warm); // compare
    }                                                                           // end cost

    public static void main(String[] args) {                                    // three typical cases
        cost("user 80 ms away, TLS 1.3", 80, false, 1, 20);                     // a phone on another continent
        cost("user 80 ms away, TLS 1.2", 80, false, 2, 20);                     // older TLS: one more round trip
        cost("app -> DB, 0.5 ms, TLS 1.3, cached", 0.5, true, 1, 2);            // inside one data centre
    }                                                                           // end main
}                                                                               // end class
```

```text
user 80 ms away, TLS 1.3           cold  340.0 ms, warm  100.0 ms (3.4x)
user 80 ms away, TLS 1.2           cold  420.0 ms, warm  100.0 ms (4.2x)
app -> DB, 0.5 ms, TLS 1.3, cached cold    3.5 ms, warm    2.5 ms (1.4x)
```

**Dry run: user 80 ms away, TLS 1.3**

| Part | Working | ms |
|---|---|---|
| DNS (not cached) | 1 RTT | 80 |
| TCP handshake | 1 RTT | 80 |
| TLS 1.3 | 1 RTT | 80 |
| Request | 1 RTT + 20 ms server | 100 |
| **Cold total** | | **340** |
| **Warm (reused connection)** | 80 + 20 | **100** |

- **Far users:** the round trips dominate, so a CDN or edge location close to them (which terminates TCP and TLS nearby) helps more than a faster server.
- **Inside a data centre:** round trips are tiny but a new TLS connection still costs CPU and a few milliseconds; a connection pool (HikariCP for JDBC, a pooled HTTP client) avoids it on every call.
- **TLS 1.3 0-RTT** lets a returning client send data in its first flight, but that data can be replayed, so it's only safe for idempotent requests.

## 3. IP addresses, CIDR and private ranges
> **In one line:** an IPv4 address is 32 bits; `/n` means the first n bits are the network and the rest pick a host, so a `/24` has 2^8 = 256 addresses; 10.0.0.0/8, 172.16.0.0/12 and 192.168.0.0/16 are private and never routed on the internet.
>
> **Picture:** a street (the network part) and house numbers on it (the host part); a longer prefix is a shorter street with fewer houses.

| CIDR | Addresses | Typical use |
|---|---|---|
| /32 | 1 | one machine (in a firewall rule) |
| /28 | 16 | a tiny subnet |
| /24 | 256 | a common subnet size |
| /16 | 65,536 | a whole VPC (Day 9) |
| /8 | 16,777,216 | the 10.0.0.0/8 private block |
| /0 | all | `0.0.0.0/0` = "anywhere" in a firewall rule |

- **Usable hosts** in a classic subnet = addresses − 2 (the network address and the broadcast address). Clouds reserve more: AWS keeps 5 addresses in every subnet (Day 9).
- **Special addresses:** `127.0.0.0/8` loopback (this machine), `169.254.0.0/16` link-local (cloud metadata services live at `169.254.169.254`), `0.0.0.0` "any address" when binding.
- **NAT** lets many private addresses share one public address for outgoing traffic: your laptop at home, or private cloud servers going out through a NAT gateway (Day 9).
- **IPv6** addresses are 128 bits (`2001:db8::/32`); there's no shortage, so NAT isn't needed, but firewalls still are.

This program works out the range of a CIDR block and checks whether addresses fall inside it and whether they're private:

```java
public class Cidr {                                                             // CIDR maths with 32-bit integers
    static long ip(String s) {                                                  // "10.0.1.25" -> number
        long v = 0; for (String p : s.split("\\.")) v = v * 256 + Integer.parseInt(p); // base 256
        return v;                                                               // 0 .. 2^32-1
    }                                                                           // end ip

    static String str(long v) {                                                 // number -> dotted text
        return (v >> 24 & 255) + "." + (v >> 16 & 255) + "." + (v >> 8 & 255) + "." + (v & 255); // four bytes
    }                                                                           // end str

    static boolean inside(String addr, String cidr) {                           // is addr in the block?
        String[] c = cidr.split("/"); int bits = Integer.parseInt(c[1]);        // network and prefix length
        long mask = bits == 0 ? 0 : (0xFFFFFFFFL << (32 - bits)) & 0xFFFFFFFFL; // first `bits` bits set
        return (ip(addr) & mask) == (ip(c[0]) & mask);                          // same network part?
    }                                                                           // end inside

    static boolean isPrivate(String a) {                                        // RFC 1918
        return inside(a, "10.0.0.0/8") || inside(a, "172.16.0.0/12") || inside(a, "192.168.0.0/16"); // three blocks
    }                                                                           // end isPrivate

    public static void main(String[] args) {                                    // examples
        String block = "10.0.1.0/24"; int bits = 24;                            // a subnet
        long size = 1L << (32 - bits), first = ip("10.0.1.0");                  // 256 addresses
        System.out.println(block + ": " + str(first) + " - " + str(first + size - 1) + ", " + size + " addresses, " + (size - 2) + " usable classic hosts"); // range
        for (String a : new String[]{"10.0.1.25", "10.0.2.25"}) System.out.println(a + " in " + block + "? " + inside(a, block)); // membership
        for (String a : new String[]{"172.20.5.4", "172.32.0.1", "192.168.1.10", "8.8.8.8"}) System.out.println(a + " private? " + isPrivate(a)); // RFC 1918
    }                                                                           // end main
}                                                                               // end class
```

```text
10.0.1.0/24: 10.0.1.0 - 10.0.1.255, 256 addresses, 254 usable classic hosts
10.0.1.25 in 10.0.1.0/24? true
10.0.2.25 in 10.0.1.0/24? false
172.20.5.4 private? true
172.32.0.1 private? false
192.168.1.10 private? true
8.8.8.8 private? false
```

**Dry run: is 172.32.0.1 inside 172.16.0.0/12?**

| Step | Value |
|---|---|
| Mask for /12 | first 12 bits set: 255.240.0.0 |
| 172.32.0.1 AND mask | 172.32.0.0 (second byte 32 = 0010 0000, top 4 bits 0010) |
| 172.16.0.0 AND mask | 172.16.0.0 (16 = 0001 0000, top 4 bits 0001) |
| Equal? | no: 172.16.0.0/12 runs from 172.16.0.0 to 172.31.255.255 |

## 4. DNS: names to addresses
> **In one line:** your app asks a resolver, which asks the root, the `.com` servers and finally the domain's authoritative servers, then caches the answer for its TTL; a change to a record is only seen everywhere after the old TTL runs out.
>
> **Picture:** asking a librarian for a phone number: they check their notebook first (cache), and if it isn't there they phone the head office, then the regional office, then the company, and write the answer down with an expiry date.

| Record | Maps | Example |
|---|---|---|
| A | name → IPv4 address | `api.shop.com A 203.0.113.10` |
| AAAA | name → IPv6 address | `api.shop.com AAAA 2001:db8::10` |
| CNAME | name → another name | `www.shop.com CNAME shop-lb-123.elb.amazonaws.com` |
| MX | domain → mail servers | `shop.com MX 10 mail.shop.com` |
| TXT | name → text (ownership proofs, SPF) | `shop.com TXT "v=spf1 ..."` |
| NS | domain → its authoritative name servers | `shop.com NS ns1.dnshost.com` |

```bash
# not run: these query real DNS servers on the network
dig api.shop.com A +short                          # just the addresses
dig api.shop.com A +noall +answer                  # the answer section with the remaining TTL
dig +trace api.shop.com                            # follow the chain from the root servers down
getent hosts api.shop.com                          # what the OS resolver (with /etc/hosts) returns to programs
```

This program simulates a caching resolver: each answer is kept until its TTL expires, so a record change isn't seen until then:

```java
import java.util.*;                                                             // maps

public class DnsCache {                                                         // a resolver's cache with TTLs
    record Entry(String ip, long expiresAt) {}                                  // cached answer
    static final Map<String, Entry> cache = new HashMap<>();                    // name -> answer
    static final Map<String, String> authoritative = new HashMap<>();           // the "real" records
    static int upstream = 0;                                                    // queries sent up the chain

    static String resolve(String name, long now, int ttl) {                     // look up at time now (seconds)
        Entry e = cache.get(name);                                              // cached?
        if (e != null && now < e.expiresAt()) return e.ip() + " (cache)";       // still fresh
        upstream++; String ip = authoritative.get(name);                        // ask the authoritative servers
        cache.put(name, new Entry(ip, now + ttl));                              // keep it for ttl seconds
        return ip + " (upstream)";                                              // fresh answer
    }                                                                           // end resolve

    public static void main(String[] args) {                                    // a migration to a new server
        authoritative.put("api.shop.com", "203.0.113.10");                      // old server
        int ttl = 300;                                                          // 5 minutes
        System.out.println("t=0    " + resolve("api.shop.com", 0, ttl));        // first lookup
        System.out.println("t=60   " + resolve("api.shop.com", 60, ttl));       // cached
        authoritative.put("api.shop.com", "198.51.100.7");                      // the record is changed at t=100
        System.out.println("t=120  " + resolve("api.shop.com", 120, ttl));      // still the old address!
        System.out.println("t=299  " + resolve("api.shop.com", 299, ttl));      // one second before expiry
        System.out.println("t=300  " + resolve("api.shop.com", 300, ttl));      // expired: new address
        System.out.println("upstream queries: " + upstream);                    // two instead of five
    }                                                                           // end main
}                                                                               // end class
```

```text
t=0    203.0.113.10 (upstream)
t=60   203.0.113.10 (cache)
t=120  203.0.113.10 (cache)
t=299  203.0.113.10 (cache)
t=300  198.51.100.7 (upstream)
upstream queries: 2
```

- **Lower the TTL before a migration:** a day before, drop it from 3,600 to 60 seconds; once every cache holds the short TTL, the switch takes a minute instead of an hour. Raise it again afterwards.
- **The JVM caches too:** Java caches successful lookups for 30 s (`networkaddress.cache.ttl`, when no security manager is set) and failed ones for 10 s (`networkaddress.cache.negative.ttl`). A JVM that cached an address "forever" would keep calling the old server after a failover.
- **Inside Kubernetes,** service names like `orders.default.svc.cluster.local` are resolved by the cluster DNS (Day 6).
- **"It's always DNS":** wrong record, expired domain, a typo in a CNAME, a split-horizon zone that answers differently inside and outside, or a stale cache explain many outages.

## 5. TCP and UDP
> **In one line:** TCP sets up a connection with a three-way handshake and then delivers bytes reliably and in order (resending what's lost); UDP sends independent datagrams with no connection and no guarantee; a connection is identified by four numbers: client IP, client port, server IP, server port.
>
> **Picture:** TCP is a phone call (you dial, the other side answers, you both talk until someone hangs up); UDP is throwing postcards: quick, but some may never arrive.

| | TCP | UDP |
|---|---|---|
| Connection | yes (SYN, SYN-ACK, ACK) | no |
| Delivery | reliable, ordered, retransmits | best effort, may drop or reorder |
| Messages | a byte stream (your protocol finds message borders) | each datagram is one message |
| Used by | HTTP/1.1 and HTTP/2, JDBC, Kafka, SSH | DNS queries, metrics (StatsD), video calls, QUIC/HTTP/3 |

- **The client's port is temporary:** the OS picks an **ephemeral port** for each outgoing connection, on Linux from 32768–60999 by default (about 28,000 ports). A client that opens thousands of short connections to the same server can run out of them.
- **TIME_WAIT:** the side that closes first keeps the connection's four numbers reserved for a while (about a minute on Linux) so late packets aren't mistaken for a new connection. Lots of TIME_WAIT on a client is a sign of missing connection reuse.
- **Connection refused** (the server answered "no one listens on that port") is fast; **connection timed out** (no answer at all) usually means a firewall dropped the packets or the host is down.

This program opens a real TCP connection and sends a real UDP datagram, both on the loopback address inside this one JVM, then closes everything:

```java
import java.io.*;                                                               // streams
import java.net.*;                                                              // sockets
import java.nio.charset.StandardCharsets;                                       // UTF-8

public class LoopbackTcpUdp {                                                   // TCP stream vs UDP datagram on 127.0.0.1
    public static void main(String[] args) throws Exception {                   // entry point
        InetAddress lo = InetAddress.getLoopbackAddress();                      // 127.0.0.1: never leaves the machine
        try (ServerSocket server = new ServerSocket(0, 1, lo)) {                // TCP listener on a free port
            Thread t = new Thread(() -> {                                       // the "server" side, in this JVM
                try (Socket s = server.accept();                                // completes the handshake with our client
                     BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8)); // read lines
                     PrintWriter out = new PrintWriter(new OutputStreamWriter(s.getOutputStream(), StandardCharsets.UTF_8), true)) { // write lines
                    out.println("echo: " + in.readLine());                      // answer one line
                } catch (IOException e) { System.out.println("server error " + e); } // shouldn't happen
            });                                                                 // end server code
            t.start();                                                          // start our own thread
            try (Socket c = new Socket(lo, server.getLocalPort());              // connect: SYN, SYN-ACK, ACK
                 PrintWriter out = new PrintWriter(new OutputStreamWriter(c.getOutputStream(), StandardCharsets.UTF_8), true); // send
                 BufferedReader in = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8))) { // receive
                boolean ephemeral = c.getLocalPort() != server.getLocalPort();  // our side got its own temporary port
                out.println("GET /hello");                                      // bytes over the stream
                System.out.println("TCP reply: " + in.readLine() + " (client used its own temporary port: " + ephemeral + ")"); // reliable, in order
            }                                                                   // client closes here
            t.join();                                                           // wait for our server thread
        }                                                                       // listener closed
        try (DatagramSocket rx = new DatagramSocket(0, lo); DatagramSocket tx = new DatagramSocket(0, lo)) { // two UDP sockets, no connection
            byte[] msg = "metric api.requests:1|c".getBytes(StandardCharsets.UTF_8); // one StatsD-style datagram
            tx.send(new DatagramPacket(msg, msg.length, lo, rx.getLocalPort()));  // fire and forget
            DatagramPacket p = new DatagramPacket(new byte[512], 512); rx.setSoTimeout(2000); rx.receive(p); // read one datagram (loopback won't drop it)
            System.out.println("UDP datagram: " + new String(p.getData(), 0, p.getLength(), StandardCharsets.UTF_8)); // one message, its own borders
        }                                                                       // UDP sockets closed
    }                                                                           // end main
}                                                                               // end class
```

```text
TCP reply: echo: GET /hello (client used its own temporary port: true)
UDP datagram: metric api.requests:1|c
```

```bash
# not run: these look at real connections on a machine
ss -tan state established '( dport = :5432 )'      # established TCP connections to PostgreSQL
ss -tan state time-wait | wc -l                    # how many connections sit in TIME_WAIT
nc -zv db.internal 5432                            # can I open a TCP connection to the database port?
```

## 6. TLS: encryption and identity
> **In one line:** TLS encrypts the connection and proves the server's identity with a certificate for its name, signed by a chain that ends at a certificate authority (CA) the client already trusts; certificates expire, so renewal must be automatic.
>
> **Picture:** a passport check: the passport (certificate) names the person (domain), is stamped by an authority the guard trusts (CA), and has an expiry date.

| Piece | What it is | Common failure |
|---|---|---|
| Certificate | public key + names (Subject Alternative Names) + validity dates, signed by an issuer | expired; name doesn't match |
| Intermediate CA | signs server certificates; itself signed by a root | server forgot to send it ("unable to find valid certification path") |
| Root CA | pre-installed in the trust store (OS, JVM `cacerts`) | private CA not in the JVM's trust store |
| SNI | the client sends the name it wants in the hello, so one IP can serve many certificates | old client without SNI gets the default certificate |
| Private key | stays on the server (or load balancer); proves it owns the certificate | leaked: revoke and replace |

- **Where TLS ends ("termination"):** often at the load balancer or ingress, which then talks plain HTTP (or new TLS) to your app. End-to-end TLS (re-encrypt to the app) is required for sensitive data in many companies.
- **mTLS (mutual TLS):** the client presents a certificate too; used between services (service meshes) and for partner APIs.
- **TLS 1.3** needs one round trip for a full handshake (TLS 1.2 needed two) and removed old, weak ciphers. Prefer TLS 1.2+ only.

```bash
# not run: these contact a real server
openssl s_client -connect api.shop.com:443 -servername api.shop.com </dev/null   # show the chain and the handshake
echo | openssl s_client -connect api.shop.com:443 -servername api.shop.com 2>/dev/null | openssl x509 -noout -dates -subject   # validity dates and subject
curl -v https://api.shop.com/actuator/health       # -v shows the TLS version, certificate name check and the HTTP exchange
```

This program checks a certificate chain the way a client does, in simplified form: the name must match, each certificate must be signed by the next one, every certificate must be valid today, and the chain must end at a trusted root:

```java
import java.time.LocalDate;                                                     // dates
import java.util.*;                                                             // lists, sets

public class ChainCheck {                                                       // a simplified TLS client check
    record Cert(String subject, String issuer, List<String> names, LocalDate from, LocalDate to) {} // the fields that matter here

    static String check(String host, List<Cert> chain, Set<String> trustedRoots, LocalDate today) { // chain[0] = server certificate
        Cert leaf = chain.get(0);                                               // the server's own certificate
        boolean nameOk = leaf.names().stream().anyMatch(n -> n.equals(host) || (n.startsWith("*.") && host.endsWith(n.substring(1)) && host.chars().filter(ch -> ch == '.').count() == n.chars().filter(ch -> ch == '.').count())); // exact or one-level wildcard
        if (!nameOk) return "FAIL: name " + host + " not in " + leaf.names();   // wrong certificate
        for (int i = 0; i < chain.size(); i++) {                                // every certificate in the chain
            Cert c = chain.get(i);                                              // current
            if (today.isBefore(c.from()) || today.isAfter(c.to())) return "FAIL: " + c.subject() + " not valid on " + today; // dates
            if (i + 1 < chain.size() && !c.issuer().equals(chain.get(i + 1).subject())) return "FAIL: " + c.subject() + " issued by " + c.issuer() + ", but next is " + chain.get(i + 1).subject(); // broken link
        }                                                                       // end chain
        Cert last = chain.get(chain.size() - 1);                                // top of what the server sent
        if (!trustedRoots.contains(last.issuer())) return "FAIL: " + last.issuer() + " is not a trusted root (missing intermediate or private CA)"; // trust anchor
        return "OK";                                                            // all checks passed
    }                                                                           // end check

    public static void main(String[] args) {                                    // four servers
        LocalDate today = LocalDate.of(2026, 12, 5);                            // fixed date for the demo
        Set<String> roots = Set.of("Example Root CA");                          // the client's trust store
        Cert inter = new Cert("Example Issuing CA", "Example Root CA", List.of(), LocalDate.of(2024, 1, 1), LocalDate.of(2029, 1, 1)); // intermediate
        Cert good = new Cert("api.shop.com", "Example Issuing CA", List.of("api.shop.com", "*.shop.com"), LocalDate.of(2026, 10, 1), LocalDate.of(2026, 12, 30)); // valid leaf
        Cert old = new Cert("api.shop.com", "Example Issuing CA", List.of("api.shop.com"), LocalDate.of(2025, 9, 1), LocalDate.of(2026, 11, 30)); // expired leaf
        System.out.println("api.shop.com, full chain:      " + check("api.shop.com", List.of(good, inter), roots, today)); // fine
        System.out.println("pay.shop.com, wildcard:        " + check("pay.shop.com", List.of(good, inter), roots, today)); // *.shop.com covers it
        System.out.println("a.b.shop.com, wildcard:        " + check("a.b.shop.com", List.of(good, inter), roots, today)); // one level only
        System.out.println("api.shop.com, no intermediate: " + check("api.shop.com", List.of(good), roots, today)); // server misconfigured
        System.out.println("api.shop.com, expired:         " + check("api.shop.com", List.of(old, inter), roots, today)); // forgot to renew
    }                                                                           // end main
}                                                                               // end class
```

```text
api.shop.com, full chain:      OK
pay.shop.com, wildcard:        OK
a.b.shop.com, wildcard:        FAIL: name a.b.shop.com not in [api.shop.com, *.shop.com]
api.shop.com, no intermediate: FAIL: Example Issuing CA is not a trusted root (missing intermediate or private CA)
api.shop.com, expired:         FAIL: api.shop.com not valid on 2026-12-05
```

- **Renew automatically** (ACME clients such as certbot, or the cloud's certificate manager) and alert 30 and 7 days before expiry. Public certificate lifetimes are getting shorter, so manual renewal won't keep up.
- **Never "fix" a TLS error by disabling verification** (`-k`, trust-all managers). Fix the chain or add your private CA to the trust store.

## 7. Keep-alive, connection pools and timeouts
> **In one line:** reuse connections (HTTP keep-alive, HTTP/2, JDBC pools) instead of paying handshakes on every call, size pools with Little's law (busy connections = requests per second × time each one is held), and always set a connect timeout and a read timeout.
>
> **Picture:** a taxi rank: keeping a few taxis waiting is far quicker than phoning for a new one every trip, but the rank has limited space.

| Setting | Protects you from | Typical value |
|---|---|---|
| Connect timeout | a host that doesn't answer (dropped packets) | 1–3 s |
| Read (response) timeout | a server that accepted but hangs | a bit above the endpoint's p99, e.g. 2–5 s |
| Pool size | too many connections to the database or service | from Little's law, plus headroom |
| Idle timeout | connections killed silently by a NAT or load balancer | below the middlebox's idle timeout |

- **HTTP/1.1** reuses a connection for one request at a time; **HTTP/2** multiplexes many requests over one connection; **HTTP/3** runs over QUIC (UDP) and avoids head-of-line blocking when packets are lost.
- **No timeout = an outage waiting to happen:** one slow dependency fills every thread, and your service stops answering health checks too.
- **Idle connections die silently:** load balancers and NAT gateways drop idle connections after a while; the next request on that connection fails. Keep the pool's idle timeout shorter, or validate connections.

This program sizes a database pool with Little's law and shows what happens when the database slows down:

```java
public class PoolSize {                                                         // Little's law for connection pools
    static void size(String label, double rps, double holdMs, int pool) {       // requests/s, time a connection is held, pool size
        double busy = rps * holdMs / 1000.0;                                    // average connections in use = rate x time
        double util = busy / pool;                                              // how full the pool is on average
        String verdict = util < 0.7 ? "fine" : util < 1.0 ? "tight: queueing at peaks" : "overloaded: requests wait for a connection"; // rule of thumb
        System.out.printf("%-26s busy %.1f of %d (%.0f%%): %s%n", label, busy, pool, util * 100, verdict); // result
    }                                                                           // end size

    public static void main(String[] args) {                                    // one service, three days
        size("normal day", 400, 15, 10);                                        // 400 req/s, 15 ms per query
        size("sale day", 900, 15, 10);                                          // traffic more than doubles
        size("normal, slow DB (40 ms)", 400, 40, 10);                           // same traffic, slower queries
    }                                                                           // end main
}                                                                               // end class
```

```text
normal day                 busy 6.0 of 10 (60%): fine
sale day                   busy 13.5 of 10 (135%): overloaded: requests wait for a connection
normal, slow DB (40 ms)    busy 16.0 of 10 (160%): overloaded: requests wait for a connection
```

A slow database fills the pool just like extra traffic does. Adding connections only helps if the database can handle them; usually the fix is the slow query, plus a timeout so callers fail fast instead of piling up.

## 8. Proxies: forward and reverse
> **In one line:** a forward proxy acts for clients (a company's outbound proxy); a reverse proxy acts for servers (nginx, an ingress, a load balancer) and handles TLS, routing, compression, rate limits and static files in front of your app; it passes the real client address in `X-Forwarded-For`.
>
> **Picture:** a forward proxy is your personal assistant making calls for you; a reverse proxy is a company receptionist taking calls for everyone inside.

```nginx
# not run: an nginx reverse proxy in front of a Spring Boot app on the same machine
server {
    listen 443 ssl;
    server_name api.shop.com;
    ssl_certificate     /etc/ssl/shop/fullchain.pem;
    ssl_certificate_key /etc/ssl/shop/privkey.pem;
    location / {
        proxy_pass http://127.0.0.1:8080;
        proxy_set_header Host $host;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto $scheme;
        proxy_connect_timeout 2s;
        proxy_read_timeout 10s;
    }
}
```

- **Tell Spring about the proxy:** with `server.forward-headers-strategy=native` (or `framework`), the app sees the original scheme and client address, so redirects use `https://` and logs show the real client.
- **Trust headers only from your proxy:** anyone can send `X-Forwarded-For: 1.2.3.4`; only the address appended by your own proxy is reliable.
- **Timeouts stack:** browser → load balancer → nginx → app → database. Each outer timeout should be a bit longer than the inner ones, or the outer layer gives up while the inner one is still working (502 or 504 for the user, wasted work behind).

| Status from a proxy | Usual meaning |
|---|---|
| 502 Bad Gateway | the upstream closed the connection or sent garbage (app crashed, wrong port) |
| 503 Service Unavailable | no healthy upstream, or the proxy is shedding load |
| 504 Gateway Timeout | the upstream didn't answer within the proxy's read timeout |

## 9. Load balancers
> **In one line:** a load balancer spreads requests over healthy instances: layer 4 balances TCP connections, layer 7 understands HTTP (paths, headers, cookies); health checks remove broken instances, and draining lets in-flight requests finish before an instance leaves.
>
> **Picture:** a supermarket supervisor sending each new shopper to the shortest open till, closing a till whose scanner broke, and letting the last customers finish before the cashier goes on break.

| | Layer 4 (TCP/UDP) | Layer 7 (HTTP) |
|---|---|---|
| Sees | addresses and ports | URLs, headers, cookies, methods |
| Can route by | connection | path (`/api` vs `/static`), host, header |
| TLS | usually passes it through | usually terminates it |
| Example | AWS Network Load Balancer | AWS Application Load Balancer, nginx, an ingress controller |

| Algorithm | How it picks | Good when |
|---|---|---|
| Round robin | next server in turn | identical servers, similar requests |
| Least connections (least outstanding requests) | the server with the fewest active requests | requests of very different lengths, or one slow server |
| Weighted | by configured weight | servers of different sizes, canary releases |
| Hash (IP or cookie) | same client → same server | caches per server, sticky sessions (avoid if you can) |

This program sends the same 12 requests to three servers, one of which has become slow, with round robin and with least-outstanding-requests:

```java
import java.util.*;                                                             // arrays, lists

public class LbAlgorithms {                                                     // round robin vs least outstanding requests
    static void run(String name, boolean leastOutstanding) {                    // simulate one algorithm
        int[] serviceMs = {50, 50, 400};                                        // server C is slow (a bad disk, a long GC)
        long[] freeAt = new long[3]; int[] served = new int[3];                 // when each server's queue empties, counts
        List<Long> latencies = new ArrayList<>(); int rr = 0;                   // results, round-robin pointer
        for (int i = 0; i < 12; i++) {                                          // a request every 20 ms
            long now = i * 20L; int pick;                                       // arrival time, chosen server
            if (leastOutstanding) {                                             // choose the server that frees up first
                pick = 0; for (int s = 1; s < 3; s++) if (Math.max(freeAt[s], now) < Math.max(freeAt[pick], now)) pick = s; // earliest available
            } else pick = rr++ % 3;                                             // strictly in turn
            long start = Math.max(now, freeAt[pick]);                           // wait if the server is busy
            freeAt[pick] = start + serviceMs[pick]; served[pick]++;             // it's busy until then
            latencies.add(freeAt[pick] - now);                                  // wait + service time
        }                                                                       // end requests
        Collections.sort(latencies);                                            // for percentiles
        long p50 = latencies.get(5), max = latencies.get(11);                   // median and worst of 12
        System.out.printf("%-20s served A/B/C = %d/%d/%d, median %d ms, worst %d ms%n", name, served[0], served[1], served[2], p50, max); // summary
    }                                                                           // end run

    public static void main(String[] args) {                                    // compare
        run("round robin", false);                                              // keeps feeding the slow server
        run("least outstanding", true);                                         // routes around it
    }                                                                           // end main
}                                                                               // end class
```

```text
round robin          served A/B/C = 4/4/4, median 50 ms, worst 1420 ms
least outstanding    served A/B/C = 6/5/1, median 60 ms, worst 400 ms
```

- **Health checks:** the load balancer calls something like `/actuator/health/readiness` every few seconds; after N failures the instance is taken out, after M successes it's put back. Make the check cheap and honest (Day 7 covers readiness vs liveness).
- **Draining (deregistration delay):** before an instance stops, the load balancer stops sending it new requests and waits for in-flight ones; combine with the app's graceful shutdown from Day 1.
- **Sticky sessions** pin a user to one server; they break when that server dies and make scaling uneven. Keep sessions in a shared store (Redis) or in a token instead.

## 10. Debugging "can't connect": the ladder
> **In one line:** climb the ladder from the bottom: name resolves? port reachable? TLS valid? HTTP status sane? Each error message tells you which rung failed.
>
> **Picture:** checking a dead lamp: is it plugged in, is the switch on, is the bulb in, is the bulb burnt out?

| Error you see | Rung | Likely cause | Next check |
|---|---|---|---|
| `UnknownHostException`, `NXDOMAIN` | DNS | typo, missing record, wrong DNS server, private zone | `dig name`, check the record and the resolver |
| `Connection refused` | TCP | host up, nothing listening on that port | is the app running? right port? bound to 127.0.0.1? |
| `Connect timed out` | TCP | packets dropped: firewall, security group, wrong route, host down | security groups, network ACLs, routes (Day 9) |
| `PKIX path building failed` | TLS | missing intermediate, private CA not trusted | `openssl s_client -showcerts`, the JVM trust store |
| `No subject alternative names matching` | TLS | certificate for another name | the URL host vs the certificate's names |
| `SocketTimeoutException: Read timed out` | HTTP | server accepted but answered too slowly | server latency, the read timeout value |
| `502` / `503` / `504` from a proxy | HTTP | upstream crashed / none healthy / too slow | proxy logs, upstream health |

## 11. Common mistakes
> **In one line:** most network trouble in apps comes from missing timeouts, no connection reuse, long DNS caches, broken certificate chains and trusting headers anyone can forge.
>
> **Picture:** leaving the front door unlocked, the kettle on, and the phone off the hook.

| Mistake | What goes wrong | Do this instead |
|---|---|---|
| No connect or read timeout | one slow dependency hangs every thread | set both on every client (HTTP, JDBC, Redis) |
| A new HTTP client or connection per request | handshakes on every call, ephemeral port exhaustion, TIME_WAIT pile-up | one shared, pooled client |
| Disabling TLS verification to "make it work" | anyone in the middle can read and change traffic | fix the chain or trust store |
| Long DNS TTL during a migration | traffic keeps going to the old server for hours | lower the TTL a day before |
| Logging the proxy's address as the client | useless logs and broken rate limits | forward headers from your own proxy only |
| Inner timeout longer than the outer one | proxy returns 504 while the app keeps working | each layer slightly shorter than the one outside it |
| Health check that calls every dependency | one slow dependency takes all instances out | a cheap readiness check; deep checks separately (Day 7) |
| Opening 0.0.0.0/0 to "fix" a timeout | the database is exposed to the internet | open only the source range or security group needed |
| Certificates renewed by hand | expiry outage at 3 a.m. | automatic renewal and expiry alerts |
| Sticky sessions for state | users lose sessions when one server dies | shared session store or tokens |

## 12. Every-corner checklist
> **In one line:** ten questions before you call a service's networking done.
>
> **Picture:** checking every window and door before leaving for a holiday.

1. Does every outbound client have connect and read timeouts, and are they shorter than the caller's timeout?
2. Are connections pooled and reused (HTTP client, JDBC pool), with idle timeouts below the middleboxes'?
3. Is TLS terminated where you think it is, with automatic renewal and expiry alerts?
4. Does the certificate cover every hostname in use, and does the server send the full chain?
5. Does the app know it's behind a proxy (forwarded headers), and trust them only from it?
6. Are DNS TTLs appropriate, and is the JVM's DNS cache finite?
7. Is the load balancer's health check cheap, honest and on a readiness endpoint?
8. Is draining configured together with graceful shutdown?
9. Are firewall rules or security groups as narrow as possible (no 0.0.0.0/0 to databases)?
10. Do you know the error for each ladder rung (DNS, refused, timeout, TLS, HTTP)?

## 13. Interview questions with answers
> **In one line:** ten questions that keep coming up, each with a short, complete answer.
>
> **Picture:** flashcards in your pocket on the way to the interview.

1. **What happens when you type a URL and press Enter?** DNS lookup (cached or recursive), TCP handshake, TLS handshake with certificate check, HTTP request (often through a CDN or load balancer and reverse proxy to the app), response, and the connection is kept alive for more requests.
2. **TCP vs UDP?** TCP is connection-based, reliable and ordered (web, databases); UDP is connectionless datagrams with no guarantees (DNS, metrics, video, QUIC).
3. **What does a TTL on a DNS record do?** It tells resolvers how many seconds they may cache the answer; changes are only seen everywhere after the old TTL expires.
4. **How does TLS prove the server's identity?** The server presents a certificate for its name, signed through a chain up to a root CA the client trusts; the client checks the names, dates and signatures.
5. **Connection refused vs connection timed out?** Refused: the host answered but nothing listens on the port. Timed out: no answer, usually a firewall dropping packets or the host being down.
6. **What's 10.0.0.0/16?** The 65,536 addresses from 10.0.0.0 to 10.0.255.255; a private range (inside 10.0.0.0/8).
7. **L4 vs L7 load balancer?** L4 balances TCP or UDP connections by address and port; L7 understands HTTP and can route by path, host or header and terminate TLS.
8. **Why use least outstanding requests instead of round robin?** It routes around slow instances, because a busy instance accumulates outstanding requests and stops being picked.
9. **What's a reverse proxy for?** It sits in front of servers and handles TLS, routing, compression, caching, rate limits and hides the servers; nginx and ingress controllers are examples.
10. **How do you size a connection pool?** Little's law: connections in use = request rate × time each is held; add headroom, and check what the database can handle.

## 14. Scenario-based questions
> **In one line:** real situations, each with the steps you'd take, in order.
>
> **Picture:** the on-call engineer's notebook of "what I did last time".

1. **After a DNS change, half the users still reach the old server an hour later.** Their resolvers cached the old record for its TTL (3,600 s). Wait it out or keep the old server forwarding; next time lower the TTL a day before.
2. **The app gets `Connect timed out` to the database after a network change.** Packets are being dropped: check the security group or firewall allows the app's address range on 5432, then routes; `nc -zv db 5432` from the app host.
3. **Calls to a partner API fail with `PKIX path building failed`.** The partner's server doesn't send its intermediate certificate, or uses a private CA. Check with `openssl s_client -showcerts`; ask them to fix the chain, or import their CA into your trust store.
4. **Your site went down at midnight with certificate errors.** The certificate expired. Renew it now; set up automatic renewal and alerts at 30 and 7 days.
5. **Users get 504s on report downloads.** The report takes 70 s but the load balancer's idle timeout is 60 s. Make the report asynchronous (start it, poll or email the result) rather than raising every timeout.
6. **Logs show every request coming from 10.0.3.7.** That's the load balancer. Enable forwarded headers (`server.forward-headers-strategy`) and log `X-Forwarded-For`'s client entry appended by your own proxy.
7. **One instance of five is slow and p99 latency doubled.** With round robin it keeps receiving a fifth of the traffic. Switch to least outstanding requests, and make the health check fail when the instance is unhealthy; investigate the instance (GC, disk, noisy neighbour).
8. **A service makes thousands of short HTTP calls and starts failing with `Cannot assign requested address`.** Ephemeral ports are exhausted by connections in TIME_WAIT. Reuse connections with a pooled client and keep-alive.
9. **The first request after a quiet night fails, then everything works.** The pooled connection was silently dropped by a NAT or load balancer idle timeout. Lower the pool's idle timeout below it, or enable validation or TCP keep-alive.
10. **During deploys, a few requests get 502.** Instances stop before the load balancer stops sending them traffic. Use draining plus graceful shutdown, and make readiness fail first.
11. **After a failover the app keeps calling the old database address.** The JVM or a driver cached the DNS answer too long. Keep `networkaddress.cache.ttl` short (it's 30 s by default without a security manager) and check the driver's own caching.
12. **Redirects send users from HTTPS to HTTP.** The app behind a TLS-terminating proxy thinks requests are HTTP. Pass `X-Forwarded-Proto` and enable forwarded-header handling in Spring.
13. **Your app works from inside the VPC but not from the internet.** It's in a private subnet, or no public load balancer or route exists, or the security group only allows internal ranges. Trace the path: public DNS → public load balancer → target group → instance (Day 9).
14. **A new service in Kubernetes can't reach `orders`.** Check the service name and namespace (`orders.<namespace>.svc.cluster.local`), that the service has endpoints (ready pods), and network policies (Day 6).

## 15. Practice tasks
> **In one line:** short exercises to do with the programs above.
>
> **Picture:** practice scales before playing a piece.

1. In `RequestCost`, add a case for a user 150 ms away with DNS cached. Predict cold and warm times.
2. In `Cidr`, check whether 10.0.1.255 and 10.0.0.255 are inside 10.0.0.0/23, and how many addresses a /23 has.
3. In `DnsCache`, change the TTL to 60 s and say at which time the new address first appears.
4. In `ChainCheck`, give the intermediate an expiry of 2026-11-01. Which check fails first?
5. In `LbAlgorithms`, make server C as fast as the others. Do the two algorithms still differ?
6. Then do the [Day 3 practice set](day-03-practice-problems.md).

## 16. Quick revision
> **In one line:** the whole day in ten lines.
>
> **Picture:** the sticky note on your monitor.

- IP finds the machine, port finds the program; private ranges are 10/8, 172.16/12, 192.168/16.
- `/n` leaves 32 − n host bits: a /24 has 256 addresses.
- DNS: A, AAAA, CNAME, MX, TXT, NS; answers are cached for their TTL; the JVM caches for 30 s by default.
- TCP: handshake, reliable stream; UDP: datagrams, no guarantee; client ports are ephemeral (32768–60999 on Linux).
- A cold HTTPS request costs DNS + TCP (1 RTT) + TLS 1.3 (1 RTT) + request; a warm one costs just the request.
- TLS: certificate names, dates and chain to a trusted root; renew automatically; never disable verification.
- Always set connect and read timeouts; size pools with Little's law.
- Reverse proxies terminate TLS and forward `X-Forwarded-For`/`-Proto`; 502 broken upstream, 503 none healthy, 504 too slow.
- Load balancers: L4 vs L7; least outstanding requests routes around slow servers; health checks plus draining.
- Debug with the ladder: DNS → TCP (refused vs timeout) → TLS → HTTP.

---

**Next:** [Day 3 practice set](day-03-practice-problems.md), then [Day 4: Docker fundamentals](day-04-docker-fundamentals.md).
