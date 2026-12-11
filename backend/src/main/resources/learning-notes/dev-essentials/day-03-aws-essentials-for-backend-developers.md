# Dev Essentials Day 3: AWS Essentials for Backend Developers: IAM, VPC, EC2, Load Balancers, S3 and RDS (the parts a Spring Boot developer touches every week)

**Goal:**
- Know the six AWS building blocks behind almost every Java backend, and how they connect:
  - **IAM** (who may do what),
  - **VPC** (the private network),
  - **EC2** (virtual machines),
  - **load balancers** (one entry point),
  - **S3** (files),
  - **RDS** (a managed database).
- Read an IAM policy and say what it allows. Plan a VPC's addresses. Wire security groups from the internet to the database. Give a Spring Boot app AWS access **without keys in code**.
- Know the S3 and RDS facts that affect code: presigned URLs, multipart uploads, Multi-AZ failover, connection limits.
- Ready for: "How does IAM evaluate a request?", "Role vs user?", "Security group vs NACL?", "Public vs private subnet?", "ALB vs NLB?", "How do you give an app access to S3?", "Multi-AZ vs read replica?", "What happens to your app during an RDS failover?".

**How this day relates to the others:** [Cloud and DevOps](../cloud-devops/INDEX.md) covers cloud concepts across providers. Day 2 sized the pods and their database pools; today puts them inside a VPC, behind an ALB and in front of RDS. Day 5 (Terraform) will write today's resources as code.

**How this was verified, honestly:**
- **There is no AWS account, AWS CLI or SDK call on this box, and nothing here touched AWS.** Every AWS behaviour below is **from memory of the AWS documentation, not run on the box**. That covers the policy evaluation order, the 5 reserved addresses, the S3 limits and consistency, RDS failover, the ALB and NLB details and the CLI commands. AWS changes often, so check the current docs before you depend on a number.
- **What was run on the box (JDK 21.0.13.1 and Python 3.13.5, 9 Dec 2026, IST):**
  - `AwsLab` is one Java file with no libraries. It plans a VPC, evaluates IAM policies (with a permissions boundary), checks security-group reachability, derives a SigV4 signing key, sizes S3 multipart uploads and budgets RDS connections. It gave the same output on 6 runs (md5 `a42c61e0`); the pasted output is a 7th run.
  - **The SigV4 signing key** derived in Java equals the value I remember from the AWS documentation's example. Python's `hmac` module derives the same key. This is the one place today where the result is checked against an AWS-published value, and even that value is from memory.
  - **Independent checks:** `java AwsLab dump` writes 3,000 random IAM evaluations and 3,000 random CIDR questions (seed 1303). `xcheck.py` answers them again:
    - the IAM questions with `fnmatch` instead of regular expressions: **0 of 3,000 differ**;
    - the CIDR questions with Python's own `ipaddress` module: **0 of 3,000 differ**.

    A test of the test flips 25 answers of each kind, and the check reports exactly **25 and 25**.
  - The IAM policy JSON in Section 3 was parsed with Python's `json` module. That shows it is valid JSON, not that IAM would accept it.
- **The IAM evaluator is simplified.** It handles an identity policy plus an optional permissions boundary, `Allow`/`Deny`, `Action` and `Resource` with `*` and `?`, and case-insensitive actions. It leaves out conditions, `NotAction`/`NotResource`, resource policies, SCPs and session policies; Section 3 explains where they fit.
- **What I changed after a run, disclosed:** only formatting (a wider column for the `/26` subnets, and "1 part" instead of "1 parts"). No numbers changed.

---

## 1. Words you need today
> **In one line:** a **region** has several **availability zones**. Your **VPC** spans the region, and its **subnets** live in single zones. **IAM** decides who may call which API. Everything else (EC2, ALB, S3, RDS) is a service you call or place in those subnets.
>
> **Picture:** a gated township (the VPC) in a city (the region) with three blocks (the zones). Each block has streets (subnets). There is a security guard at every building door (security groups), a single main gate (the load balancer) and a rulebook of who may enter which room (IAM).

- **Region:** a geographic area (`ap-south-1` is Mumbai, `ap-southeast-1` Singapore, `eu-north-1` Stockholm). **Availability zone (AZ):** one or more data centres inside a region, with separate power and networking (`ap-south-1a`).
- **ARN:** Amazon Resource Name, the global ID of a resource: `arn:aws:s3:::orders-docs/invoices/42.pdf`.
- **IAM user / role / policy:**
  - A **user** is a long-term identity, for a human or (rarely now) a program.
  - A **role** is an identity that is **assumed** and gives short-lived credentials.
  - A **policy** is a JSON document of statements: `Effect`, `Action`, `Resource` and optionally `Condition`.
- **STS:** the Security Token Service. It hands out temporary credentials (an access key, a secret and a session token) when a role is assumed.
- **VPC:** your private network (a CIDR block such as `10.20.0.0/16`). **Subnet:** a slice of it in one AZ. **CIDR:** an address block written as `address/prefix`; a `/24` has 256 addresses.
- **Internet gateway (IGW):** the VPC's door to the internet. **NAT gateway:** lets private subnets call **out** without being reachable **in**.
- **Route table:** the subnet's "where do packets go" list. A **public subnet** has a route `0.0.0.0/0 → IGW`; a **private** one has `0.0.0.0/0 → NAT` or no route out at all.
- **Security group (SG):** a **stateful** allow-list firewall on a network interface. "Stateful" means replies to an allowed request are allowed automatically. **NACL:** a **stateless** allow and deny list on a subnet.
- **EC2:** virtual machines. **AMI:** the machine image. **Instance profile:** how a role is attached to an instance. **EBS:** its disks. **ASG:** an Auto Scaling group.
- **ELB:** Elastic Load Balancing. **ALB** works at layer 7 (HTTP, paths, hosts); **NLB** works at layer 4 (TCP/UDP, static IPs, very high throughput). **Target group:** the set of instances, IPs or pods behind a listener.
- **S3:** object storage. Its parts are **buckets**, **keys** (a key looks like a path but is only a name), **objects**, and storage classes.
- **RDS:** managed MySQL, PostgreSQL and others. **Multi-AZ:** a standby in another AZ for failover. **Read replica:** a copy for reads. **Aurora:** AWS's own MySQL- and PostgreSQL-compatible engine.

## 2. The map: one Spring Boot service on AWS
> **In one line:** the internet reaches only the ALB in the public subnets. The ALB reaches the app in private subnets, and the app reaches RDS in isolated subnets and S3 through an endpoint. Each hop is allowed by exactly one security-group rule.
>
> **Picture:** a bank. The main door (the ALB) faces the street, the tellers (the app) sit behind it, and the vault (the database) can be opened only from the tellers' room.

```text
internet ──443──> ALB (public subnets a/b/c, sg-alb)
                    │ 8080
                    v
              Spring Boot on EC2 or EKS (private subnets a/b/c, sg-app) ──> NAT gateway ──> internet (APIs, updates)
                    │ 3306                     │ HTTPS
                    v                          v
              RDS MySQL Multi-AZ           S3 via a gateway VPC endpoint (no NAT charges)
              (db subnets, sg-db)
```

**Rules of thumb:**
- Only load balancers and NAT gateways live in public subnets. Never give the app or the database a public IP.
- Use three AZs for anything that must stay up when one data centre fails.
- Refer to security groups **by ID**, not by IP: `sg-db` allows 3306 *from `sg-app`*, so new pods or instances are allowed automatically.

## 3. IAM: who may do what
> **In one line:** every AWS API call is signed by an identity. IAM gathers every policy that applies and decides: an **explicit Deny** wins, then there must be an **Allow** (in every layer that applies), and otherwise the answer is an **implicit deny**.
>
> **Picture:** a school. The headmaster's "never" (an explicit deny) beats any teacher's "yes"; you need a teacher's "yes" (an allow) to do anything; and what nobody mentioned is not allowed.

A policy for the app's role (`policy.json`):

```json
{
  "Version": "2012-10-17",
  "Statement": [
    {
      "Sid": "ReadOrderDocs",
      "Effect": "Allow",
      "Action": ["s3:GetObject"],
      "Resource": "arn:aws:s3:::orders-docs/*"
    },
    {
      "Sid": "ListOrderDocs",
      "Effect": "Allow",
      "Action": "s3:ListBucket",
      "Resource": "arn:aws:s3:::orders-docs",
      "Condition": {"StringLike": {"s3:prefix": ["invoices/*"]}}
    },
    {
      "Sid": "NeverTheSecretFolder",
      "Effect": "Deny",
      "Action": "s3:*",
      "Resource": "arn:aws:s3:::orders-docs/secret/*"
    }
  ]
}
```

Checked on the box: `json.loads: valid JSON, 3 statements, effects ['Allow', 'Allow', 'Deny']`.

**How a request is evaluated** (from memory of the AWS policy-evaluation docs, simplified):
1. If any applicable policy has an explicit **Deny** that matches, the answer is **deny**. This includes SCPs, resource policies, boundaries, session policies and identity policies.
2. **Organisations SCPs** (service control policies) are the account's guard rails: an action must be allowed by them.
3. **Resource-based policies** (a bucket policy, an SQS queue policy) can grant access by themselves for same-account principals.
4. **Identity policies** (attached to the role or user) must allow the action.
5. A **permissions boundary**, if set, must also allow it. It is a ceiling, and never grants anything by itself.
6. **Session policies**, if passed when assuming the role, must allow it too.
7. **Otherwise the answer is deny.**

**Matching rules:**
- `Action` is case-insensitive (`S3:getobject` matches `s3:GetObject`).
- `Resource` is case-sensitive (`Orders-Docs` is a different bucket).
- `*` matches any run of characters, including `/`, and `?` matches one character.
- **Bucket vs object ARNs:** `s3:ListBucket` acts on the bucket (`arn:aws:s3:::orders-docs`). `s3:GetObject` acts on objects (`arn:aws:s3:::orders-docs/*`). Mixing them up is the most common S3 "Access Denied".

**Roles for applications, never keys:**
- **On EC2:** an instance profile. The SDK gets temporary credentials from the instance metadata service (**IMDSv2**, token-based; require it).
- **On EKS:** **IRSA** (IAM Roles for Service Accounts, through OIDC) or **EKS Pod Identity**. Each Kubernetes service account maps to a role, so pods get credentials and nodes don't need broad ones.
- **On ECS:** the task role. **In CI:** OIDC federation from GitHub Actions or another CI to a role (Day 4).
- **In Java:** the AWS SDK for Java 2.x **default credentials provider chain** finds all of these automatically: system properties, environment variables, the web identity token (IRSA), the profile file, the container credentials, and the instance profile. Write `S3Client.create()` and set the region; don't create `AwsBasicCredentials` from properties. Spring Cloud AWS builds on the same chain.
- **Least privilege:** grant specific actions on specific ARNs. Use conditions (`aws:SourceVpce`, `s3:prefix`) and Access Analyzer to tighten policies, and CloudTrail to see who called what.

## 4. VPC: addresses, subnets, routes and firewalls
> **In one line:** choose a VPC CIDR that won't clash with any network you may ever connect to. Cut it into public, private and database subnets in each AZ, and remember that AWS keeps 5 addresses of every subnet.
>
> **Picture:** a housing plot divided into streets. Pick plot numbers that won't clash with the neighbouring colony you may join later, and remember that the first and last houses of every street belong to the municipality.

- **AWS keeps 5 addresses per subnet** (from memory): the network address, `.1` (the VPC router), `.2` (DNS), `.3` (reserved for future use) and the last address. So a `/24` has 251 usable addresses and a `/28`, the smallest AWS subnet, has 11.
- **Size the app subnets for pods.** With the EKS VPC CNI, every pod takes a VPC IP. 30 nodes × 30 pods need about 900 IPs per AZ, more than a `/24` holds, so use a `/22` or a `/20` (Section 9).
- **Overlaps:** VPC peering, Transit Gateway and VPNs can't route between overlapping ranges. `10.20.0.0/16` overlaps an office network on `10.0.0.0/8`. Agree on the address plan before the first VPC.
- **Security groups vs NACLs:**

  | | Security group | NACL |
  |---|---|---|
  | Attached to | a network interface (instance, pod, RDS, ALB) | a subnet |
  | Rules | allow only | allow and deny, numbered, first match wins |
  | State | stateful: replies are allowed automatically | stateless: replies need their own rule (ephemeral ports 1024–65535) |
  | Source | CIDR **or another security group** | CIDR only |
  | Default | inbound: nothing; outbound: everything | the default NACL allows everything |

- **VPC endpoints:** a **gateway endpoint** for S3 and DynamoDB (free, added to the route table) and **interface endpoints** (PrivateLink) for other services. Traffic stays inside AWS and avoids the NAT gateway's per-GB charge.
- **DNS:** RDS and ELB give you DNS names. Always connect by name, never by IP, because the IPs change.

## 5. EC2 and load balancers
> **In one line:** EC2 gives you machines, an Auto Scaling group keeps the right number of them healthy, and an ALB spreads HTTP traffic over the healthy ones. Its health checks and deregistration delay are the AWS version of Day 1's readiness probe and preStop.
>
> **Picture:** a call centre. The ALB is the switchboard, the target group the list of agents on shift, the health check the supervisor's "are you free?", and the deregistration delay lets an agent finish the current call before going home.

**EC2 essentials for a developer:**
- **Instance families:** `t` (burstable; **CPU credits** run out under steady load, so avoid it for busy JVMs), `m` (general), `c` (compute), `r` (memory). `g`/Graviton (ARM) instances are cheaper; build multi-arch images (from memory: `m7g`, `c7g` and so on).
- **User data:** a script that runs at first boot. A better approach is a baked AMI or a container image.
- **IMDSv2:** require tokens (`HttpTokens=required`). This blocks the classic SSRF attack, where a server-side request forgery steals role credentials from `169.254.169.254`.
- **EBS:** `gp3` disks. **Instance store:** fast, but erased when the instance stops.

**ALB vs NLB:**

| | ALB (layer 7) | NLB (layer 4) |
|---|---|---|
| Understands | HTTP(S), gRPC, WebSockets, host and path rules, headers | TCP, UDP and TLS |
| IP addresses | change; use the DNS name | static (one per AZ), or Elastic IPs |
| Client IP | in `X-Forwarded-For` | preserved (for instance targets) |
| Typical use | Spring Boot REST APIs, several services on one domain | very high throughput, non-HTTP protocols, PrivateLink |

**Behind an ALB, Spring Boot must:**
- **Trust the forwarded headers:** set `server.forward-headers-strategy=native` (or `framework`) so that redirects, `request.getScheme()` and the logged client IP use `X-Forwarded-For` and `-Proto` instead of the ALB's own address.
- **Get a health check:** `/actuator/health/readiness`, with a healthy threshold of 2–3, an interval of 10–15 s and the success code 200. A failing target stops getting traffic, and an ASG can replace it.
- **Finish in-flight requests:** the **deregistration delay** (300 s by default, from memory; often 30–60 s is plenty) lets them complete before a target is removed. Pair it with Spring's graceful shutdown.
- **Respect the idle timeout** (60 s by default): long calls need a higher one, or WebSockets with heartbeats. Keep the app's keep-alive timeout **above** the ALB's, so the app doesn't close connections the ALB is still reusing, which shows up as random 502s.
- **Terminate TLS at the ALB** with an ACM certificate. HTTP inside the VPC is common; use HTTPS to the targets if compliance needs it.

## 6. S3 for application code
> **In one line:** S3 stores objects by key, is strongly consistent, scales by key prefix, and lets clients upload and download directly with **presigned URLs**, so files never pass through your Spring Boot app.
>
> **Picture:** a huge cloakroom with numbered tokens. The token number is the key, and a presigned URL is a token you hand to a customer that works only for 15 minutes.

- **Keys are names, not folders.** `invoices/2026/12/42.pdf` is one key; the "folders" in the console are only prefixes.
- **Consistency** (from memory, since December 2020): strong read-after-write for PUTs and DELETEs, including LIST.
- **Request rates** (from memory): at least 3,500 PUT/POST/DELETE and 5,500 GET requests per second **per prefix**. Spread hot data over several prefixes.
- **Presigned URLs:** the server signs a URL for one operation on one key with an expiry, using the role's credentials (with role credentials, it lasts at most as long as the session). The browser or mobile app then uploads straight to S3. In Java, `S3Presigner.presignPutObject(...)`.
- **Multipart upload:**
  - Required above 5 GiB per PUT, and recommended from about 100 MiB.
  - Parts are 5 MiB to 5 GiB (the last part may be smaller), and an upload has at most 10,000 parts.
  - Parts upload in parallel and retry one by one.
  - **Abort incomplete uploads with a lifecycle rule**, or you pay for orphaned parts.
  - In Java, the S3 Transfer Manager does all of this.
  - The maximum object size was 5 TiB for many years; I remember an announcement raising it, so check the current docs.
- **Security:** keep **Block Public Access** on (account-wide) and use bucket policies plus IAM. Default encryption (SSE-S3) is on for new objects (from memory, since January 2023); use SSE-KMS for key control and auditing.
- **Versioning:** protects against overwrites and deletes. **Lifecycle rules:** move data to cheaper classes (Standard-IA, Glacier) or delete it after N days.
- **Events:** S3 → SQS/SNS/Lambda/EventBridge on object creation, for example to generate a thumbnail when an upload completes.

## 7. RDS from a Spring Boot app
> **In one line:** RDS runs the database for you: backups, patching, Multi-AZ failover. Your code still owns the connection pool, the timeouts and the retries, and it must survive a failover that changes the IP behind the DNS name.
>
> **Picture:** a hotel kitchen run by a catering company. They keep a spare kitchen ready (the standby). When the main one fails, the sign outside is repointed, and your waiters must notice the sign changed.

- **Multi-AZ (instance):** a synchronous standby in another AZ, used only for failover, not for reads. A failover takes about 60–120 s (from memory) and **changes the IP behind the endpoint's DNS name**. **Multi-AZ DB clusters** and **Aurora** have readable standbys and faster failovers.
- **Read replicas:** asynchronous copies for reads, so expect **replication lag**. Use them for reporting and read-heavy endpoints, never for read-your-own-write flows.
- **What your app must do during a failover:**
  - **DNS:** the JVM caches DNS lookups. Keep the cache TTL short (`networkaddress.cache.ttl=30` in `java.security`, or `-Dsun.net.inetaddr.ttl=30`). From memory, the JDK's default without a security manager is 30 s, but some images change it.
  - **HikariCP:** set `maxLifetime` (for example 15–30 min) below the database's own timeouts, `connectionTimeout` (for example 3–5 s), and a validation `keepaliveTime`. Broken connections are then replaced quickly.
  - **Retries:** retry idempotent operations with back-off. The AWS JDBC Driver (from memory) speeds up failover detection for Aurora and RDS.
- **Connection limits:** `max_connections` depends on the instance's memory. For MySQL the default formula is `DBInstanceClassMemory / 12582880` (from memory), so an 8 GiB class gives at most 8 × 2³⁰ / 12,582,880 ≈ 682 (a little less, because `DBInstanceClassMemory` excludes the memory RDS keeps for itself) and a 16 GiB class about 1,365; check the parameter group. Autoscaled pods × pool size + surge must fit (Section 9). If they don't, use **RDS Proxy**, a connection pooler in front of RDS that also smooths failovers.
- **Secrets:** store the password in **Secrets Manager** with rotation, or use **IAM database authentication** (a token from the role, valid for 15 minutes). Never put the password in `application.yml` in Git.
- **Backups:** automated backups with point-in-time recovery (1–35 days of retention) and manual snapshots. **Test a restore**, because a backup you have never restored is a hope, not a backup.
- **Parameter groups** hold the engine's settings (`max_connections`, `long_query_time`). **Performance Insights** shows what the database waits on (Day 10 covers SQL tuning).

## 8. SigV4: how every AWS call is signed
> **In one line:** the SDK signs each request with a key derived from your secret by four HMACs (date, region, service, `aws4_request`), so the secret itself never travels and a stolen signature is useless the next day or in another region.
>
> **Picture:** a daily pass printed from a master key. The guard checks the pass, never sees the master key, and yesterday's pass doesn't open today's door.

- `kDate = HMAC("AWS4" + secret, "20120215")`, `kRegion = HMAC(kDate, "us-east-1")`, `kService = HMAC(kRegion, "iam")`, `kSigning = HMAC(kService, "aws4_request")`.
- The signature is `HMAC(kSigning, stringToSign)`. The string to sign contains the timestamp, the scope (`date/region/service/aws4_request`) and a SHA-256 of the **canonical request**: the method, path, sorted query string, signed headers and the payload hash.
- **Why a developer cares:**
  - `SignatureDoesNotMatch` usually means the wrong secret, a clock skew of more than about 5 minutes, or a proxy that changed a header.
  - Presigned URLs are SigV4 signatures in the query string.
  - Never write your own signer for production; use the SDK. Today's version is for understanding.

## 9. The lab: VPC plan, IAM decisions, security groups, SigV4, multipart and connections
> **In one line:** the rules of Sections 3–8 as code, with the answers you'd otherwise discover in production.
>
> **Picture:** a practice range before the real exam.

```java
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

// Dev Essentials Day 3 lab: the rules behind AWS that a backend developer meets every week, as plain Java.
// VPC address planning, IAM policy evaluation, security-group reachability, the SigV4 signing key,
// S3 multipart part sizes and an RDS connection budget. AWS rules are from memory of its documentation; nothing called AWS.
public class AwsLab {
    // ---------- CIDR ----------
    static long ip(String s) { long v = 0; for (String p : s.split("\\.")) v = v * 256 + Integer.parseInt(p); return v; }
    static String ip(long v) { return (v >> 24 & 255) + "." + (v >> 16 & 255) + "." + (v >> 8 & 255) + "." + (v & 255); }
    static long[] range(String cidr) {                                     // [first, last] address of a block
        String[] f = cidr.split("/"); int p = Integer.parseInt(f[1]); long size = 1L << (32 - p);
        long base = ip(f[0]) & ~(size - 1) & 0xFFFFFFFFL; return new long[]{base, base + size - 1};
    }
    static boolean overlap(String a, String b) { long[] x = range(a), y = range(b); return x[0] <= y[1] && y[0] <= x[1]; }
    static boolean contains(String cidr, String addr) { long[] r = range(cidr); long v = ip(addr); return r[0] <= v && v <= r[1]; }
    static String subnet(String cidr) {                                    // AWS keeps 5 addresses of every subnet
        long[] r = range(cidr); return String.format("%-17s usable %5d  first %-12s last %s", cidr, r[1] - r[0] + 1 - 5, ip(r[0] + 4), ip(r[1] - 1));
    }

    // ---------- IAM ----------
    record Stmt(boolean allow, String action, String resource) {}
    static boolean wild(String pattern, String s, boolean ignoreCase) {    // IAM wildcards: * any run, ? one character
        StringBuilder re = new StringBuilder();
        for (char c : pattern.toCharArray()) re.append(c == '*' ? ".*" : c == '?' ? "." : Pattern.quote(String.valueOf(c)));
        return Pattern.compile(re.toString(), ignoreCase ? Pattern.CASE_INSENSITIVE | Pattern.DOTALL : Pattern.DOTALL).matcher(s).matches();
    }
    static boolean matches(Stmt st, String action, String resource) { return wild(st.action(), action, true) && wild(st.resource(), resource, false); }
    // identity policy plus an optional permissions boundary (null = none): an explicit Deny anywhere wins;
    // otherwise both must Allow; otherwise the default is an implicit deny
    static String evaluate(List<Stmt> identity, List<Stmt> boundary, String action, String resource) {
        List<Stmt> all = new ArrayList<>(identity); if (boundary != null) all.addAll(boundary);
        for (Stmt s : all) if (!s.allow() && matches(s, action, resource)) return "DENY (explicit)";
        boolean id = identity.stream().anyMatch(s -> s.allow() && matches(s, action, resource));
        boolean bd = boundary == null || boundary.stream().anyMatch(s -> s.allow() && matches(s, action, resource));
        return id && bd ? "ALLOW" : "DENY (implicit" + (id ? ", outside the boundary)" : ")");
    }
    static List<Stmt> policy(String text) {                                // "Allow s3:Get* arn:...; Deny ..."
        List<Stmt> out = new ArrayList<>();
        for (String s : text.split(";")) { String[] f = s.trim().split(" "); out.add(new Stmt(f[0].equals("Allow"), f[1], f[2])); }
        return out;
    }

    // ---------- security groups ----------
    record Rule(int from, int to, String source) {}                       // source: a CIDR or a security group id
    static boolean reach(Map<String, List<Rule>> sgs, String targetSg, Set<String> srcSgs, String srcIp, int port) {
        for (Rule r : sgs.getOrDefault(targetSg, List.of()))
            if (r.from() <= port && port <= r.to() && (r.source().startsWith("sg-") ? srcSgs.contains(r.source()) : contains(r.source(), srcIp))) return true;
        return false;                                                       // security groups only allow; no rule = blocked
    }

    // ---------- SigV4 ----------
    static byte[] hmac(byte[] key, String msg) throws Exception {
        Mac m = Mac.getInstance("HmacSHA256"); m.init(new SecretKeySpec(key, "HmacSHA256")); return m.doFinal(msg.getBytes(StandardCharsets.UTF_8));
    }
    static String signingKey(String secret, String date, String region, String service) throws Exception {
        byte[] k = hmac(("AWS4" + secret).getBytes(StandardCharsets.UTF_8), date);
        k = hmac(k, region); k = hmac(k, service); k = hmac(k, "aws4_request");
        return HexFormat.of().formatHex(k);
    }

    // ---------- S3 multipart ----------
    static final long MiB = 1L << 20, GiB = 1L << 30;
    static String multipart(long size, long wantPart) {                   // parts 5 MiB..5 GiB (the last may be smaller), at most 10,000
        long part = Math.max(wantPart, 5 * MiB);
        if ((size + part - 1) / part > 10_000) part = ((size + 9_999) / 10_000 + MiB - 1) / MiB * MiB;   // grow to fit, whole MiB
        if (part > 5 * GiB) return "too large for multipart";
        long parts = Math.max(1, (size + part - 1) / part);
        return parts + (parts == 1 ? " part of " : " parts of ") + part / MiB + " MiB, last " + (size - (parts - 1) * part) + " bytes";
    }

    // ---------- RDS connections ----------
    static String connections(int maxConn, int reserved, int pool, int maxPods, int surge) {
        int peak = (maxPods + surge) * pool + reserved, safe = (maxConn - reserved) / pool - surge;
        return String.format("max_connections %d: %d pods + %d surge x pool %d + %d reserved = %d -> %s; largest safe maxReplicas %d",
            maxConn, maxPods, surge, pool, reserved, peak, peak <= maxConn ? "fits" : "TOO MANY", safe);
    }

    public static void main(String[] a) throws Exception {
        if (a.length > 0 && a[0].equals("dump")) { dump(); return; }
        System.out.println("== 1. A VPC 10.20.0.0/16 for one Spring Boot service, three zones ==");
        String[] subnets = {"10.20.0.0/24", "10.20.1.0/24", "10.20.2.0/24", "10.20.16.0/20", "10.20.32.0/20", "10.20.48.0/20", "10.20.100.0/26", "10.20.100.64/26", "10.20.100.128/26"};
        String[] roles = {"public a (ALB, NAT)", "public b", "public c", "app a (EKS nodes + pods)", "app b", "app c", "db a", "db b", "db c"};
        for (int i = 0; i < subnets.length; i++) System.out.printf("  %-26s %s%n", roles[i], subnet(subnets[i]));
        int clashes = 0;
        for (int i = 0; i < subnets.length; i++) for (int j = i + 1; j < subnets.length; j++) if (overlap(subnets[i], subnets[j])) clashes++;
        System.out.println("  overlapping pairs: " + clashes + "; all inside the VPC: " + Arrays.stream(subnets).allMatch(s -> contains("10.20.0.0/16", s.split("/")[0]) && contains("10.20.0.0/16", ip(range(s)[1]))));
        System.out.println("  peering with the office 10.0.0.0/8 overlaps: " + overlap("10.20.0.0/16", "10.0.0.0/8") + "; with 172.16.0.0/12: " + overlap("10.20.0.0/16", "172.16.0.0/12"));
        System.out.println("  the smallest subnet AWS allows: " + subnet("10.20.200.0/28"));

        System.out.println("\n== 2. IAM: an app role that reads one bucket, with a deny for a secret folder ==");
        List<Stmt> app = policy("Allow s3:GetObject arn:aws:s3:::orders-docs/*; Allow s3:ListBucket arn:aws:s3:::orders-docs; Deny s3:* arn:aws:s3:::orders-docs/secret/*");
        String[][] reqs = {{"s3:GetObject", "arn:aws:s3:::orders-docs/invoices/42.pdf"}, {"S3:getobject", "arn:aws:s3:::orders-docs/invoices/42.pdf"},
            {"s3:GetObject", "arn:aws:s3:::orders-docs/secret/keys.txt"}, {"s3:PutObject", "arn:aws:s3:::orders-docs/invoices/43.pdf"},
            {"s3:ListBucket", "arn:aws:s3:::orders-docs"}, {"s3:ListBucket", "arn:aws:s3:::orders-docs/*"}, {"s3:GetObject", "arn:aws:s3:::Orders-Docs/invoices/42.pdf"}};
        for (String[] r : reqs) System.out.printf("  %-14s %-44s -> %s%n", r[0], r[1], evaluate(app, null, r[0], r[1]));
        System.out.println("  an admin role (Allow * *) with a boundary that allows only s3:* and sqs:*:");
        List<Stmt> admin = policy("Allow * *"), boundary = policy("Allow s3:* *; Allow sqs:* *");
        for (String act : new String[]{"s3:DeleteBucket", "sqs:SendMessage", "iam:CreateUser", "ec2:TerminateInstances"})
            System.out.printf("  %-24s -> %s%n", act, evaluate(admin, boundary, act, "arn:aws:any"));

        System.out.println("\n== 3. Security groups: internet -> ALB -> app -> database ==");
        Map<String, List<Rule>> sgs = new TreeMap<>();
        sgs.put("sg-alb", List.of(new Rule(443, 443, "0.0.0.0/0")));
        sgs.put("sg-app", List.of(new Rule(8080, 8080, "sg-alb"), new Rule(8081, 8081, "10.20.0.0/16")));
        sgs.put("sg-db", List.of(new Rule(3306, 3306, "sg-app")));
        Object[][] tries = {{"internet", Set.of(), "49.37.1.2", "sg-alb", 443}, {"internet", Set.of(), "49.37.1.2", "sg-app", 8080},
            {"ALB", Set.of("sg-alb"), "10.20.0.10", "sg-app", 8080}, {"ALB", Set.of("sg-alb"), "10.20.0.10", "sg-db", 3306},
            {"app pod", Set.of("sg-app"), "10.20.17.5", "sg-db", 3306}, {"app pod", Set.of("sg-app"), "10.20.17.5", "sg-db", 5432},
            {"bastion in the VPC", Set.of("sg-bastion"), "10.20.1.9", "sg-app", 8081}, {"bastion in the VPC", Set.of("sg-bastion"), "10.20.1.9", "sg-db", 3306}};
        for (Object[] t : tries) {
            @SuppressWarnings("unchecked") Set<String> src = (Set<String>) t[1];
            System.out.printf("  %-19s -> %-6s port %4d: %s%n", t[0], t[3], t[4], reach(sgs, (String) t[3], src, (String) t[2], (Integer) t[4]) ? "allowed" : "blocked");
        }

        System.out.println("\n== 4. SigV4: the signing key for the documentation's example ==");
        String key = signingKey("wJalrXUtnFEMI/K7MDENG+bPxRfiCYEXAMPLEKEY", "20120215", "us-east-1", "iam");
        System.out.println("  derived:  " + key);
        System.out.println("  expected: f4780e2d9f65fa895f9c67b32ce1baf0b0d8a43505a000a1a9e090d414db404d (as I remember it from the AWS docs)");
        System.out.println("  same: " + key.equals("f4780e2d9f65fa895f9c67b32ce1baf0b0d8a43505a000a1a9e090d414db404d"));
        System.out.println("  one day later: " + signingKey("wJalrXUtnFEMI/K7MDENG+bPxRfiCYEXAMPLEKEY", "20120216", "us-east-1", "iam").substring(0, 16) + "... (a new key every day, region and service)");

        System.out.println("\n== 5. S3 multipart upload sizes ==");
        long[][] files = {{3 * MiB, 8 * MiB}, {100 * MiB, 8 * MiB}, {10 * GiB, 8 * MiB}, {100 * GiB, 8 * MiB}, {100 * GiB, 2 * MiB}, {5L * 1024 * GiB, 64 * MiB}, {60L * 1024 * GiB, 64 * MiB}};
        for (long[] f : files) System.out.printf("  %15d bytes, want %3d MiB parts -> %s%n", f[0], f[1] / MiB, multipart(f[0], f[1]));

        System.out.println("\n== 6. RDS connections for an autoscaled Spring Boot service (HikariCP pool per pod) ==");
        System.out.println("  " + connections(150, 10, 10, 12, 1));
        System.out.println("  " + connections(150, 10, 20, 12, 1));
        System.out.println("  " + connections(1000, 20, 20, 40, 4));
    }

    // 3,000 random IAM evaluations and 3,000 random CIDR pairs for the independent Python check
    static void dump() {
        Random r = new Random(1303); StringBuilder sb = new StringBuilder();
        String[] acts = {"s3:GetObject", "s3:PutObject", "s3:ListBucket", "sqs:SendMessage", "S3:getObject", "iam:PassRole"};
        String[] pats = {"s3:*", "s3:Get*", "s3:?etObject", "*", "sqs:*", "iam:*", "s3:GetObject", "s3:Put?bject"};
        String[] res = {"arn:aws:s3:::b/x", "arn:aws:s3:::b/secret/k", "arn:aws:s3:::b", "arn:aws:s3:::B/x", "arn:aws:sqs:ap-south-1:1:q"};
        String[] rpats = {"*", "arn:aws:s3:::b/*", "arn:aws:s3:::b", "arn:aws:s3:::b/secret/*", "arn:aws:s3:::?/x", "arn:aws:sqs:*:*:q", "arn:aws:s3:::b*"};
        for (int i = 0; i < 3000; i++) {
            List<Stmt> id = new ArrayList<>(), bd = r.nextInt(3) == 0 ? new ArrayList<>() : null;
            for (int k = r.nextInt(4); k >= 0; k--) id.add(new Stmt(r.nextInt(4) != 0, pats[r.nextInt(pats.length)], rpats[r.nextInt(rpats.length)]));
            if (bd != null) for (int k = r.nextInt(3); k >= 0; k--) bd.add(new Stmt(r.nextInt(5) != 0, pats[r.nextInt(pats.length)], rpats[r.nextInt(rpats.length)]));
            String act = acts[r.nextInt(acts.length)], rs = res[r.nextInt(res.length)];
            sb.append("IAM ").append(fmt(id)).append(" | ").append(bd == null ? "-" : fmt(bd)).append(" | ").append(act).append(' ').append(rs).append(" | ").append(evaluate(id, bd, act, rs)).append('\n');
        }
        for (int i = 0; i < 3000; i++) {
            String x = (r.nextInt(4) == 0 ? "10.0" : "10." + r.nextInt(3)) + "." + r.nextInt(256) + "." + r.nextInt(256) + "/" + (8 + r.nextInt(25));
            String y = "10." + r.nextInt(3) + "." + r.nextInt(256) + "." + r.nextInt(256) + "/" + (8 + r.nextInt(25));
            String addr = "10." + r.nextInt(3) + "." + r.nextInt(256) + "." + r.nextInt(256);
            sb.append("CIDR ").append(x).append(' ').append(y).append(' ').append(addr).append(" | ").append(overlap(x, y)).append(' ').append(contains(x, addr)).append(' ').append(range(x)[1] - range(x)[0] + 1 - 5).append('\n');
        }
        System.out.print(sb);
    }
    static String fmt(List<Stmt> p) { StringJoiner j = new StringJoiner("; "); for (Stmt s : p) j.add((s.allow() ? "Allow " : "Deny ") + s.action() + " " + s.resource()); return j.toString(); }
}
```

Real output (JDK 21):

```text
== 1. A VPC 10.20.0.0/16 for one Spring Boot service, three zones ==
  public a (ALB, NAT)        10.20.0.0/24      usable   251  first 10.20.0.4    last 10.20.0.254
  public b                   10.20.1.0/24      usable   251  first 10.20.1.4    last 10.20.1.254
  public c                   10.20.2.0/24      usable   251  first 10.20.2.4    last 10.20.2.254
  app a (EKS nodes + pods)   10.20.16.0/20     usable  4091  first 10.20.16.4   last 10.20.31.254
  app b                      10.20.32.0/20     usable  4091  first 10.20.32.4   last 10.20.47.254
  app c                      10.20.48.0/20     usable  4091  first 10.20.48.4   last 10.20.63.254
  db a                       10.20.100.0/26    usable    59  first 10.20.100.4  last 10.20.100.62
  db b                       10.20.100.64/26   usable    59  first 10.20.100.68 last 10.20.100.126
  db c                       10.20.100.128/26  usable    59  first 10.20.100.132 last 10.20.100.190
  overlapping pairs: 0; all inside the VPC: true
  peering with the office 10.0.0.0/8 overlaps: true; with 172.16.0.0/12: false
  the smallest subnet AWS allows: 10.20.200.0/28    usable    11  first 10.20.200.4  last 10.20.200.14

== 2. IAM: an app role that reads one bucket, with a deny for a secret folder ==
  s3:GetObject   arn:aws:s3:::orders-docs/invoices/42.pdf     -> ALLOW
  S3:getobject   arn:aws:s3:::orders-docs/invoices/42.pdf     -> ALLOW
  s3:GetObject   arn:aws:s3:::orders-docs/secret/keys.txt     -> DENY (explicit)
  s3:PutObject   arn:aws:s3:::orders-docs/invoices/43.pdf     -> DENY (implicit)
  s3:ListBucket  arn:aws:s3:::orders-docs                     -> ALLOW
  s3:ListBucket  arn:aws:s3:::orders-docs/*                   -> DENY (implicit)
  s3:GetObject   arn:aws:s3:::Orders-Docs/invoices/42.pdf     -> DENY (implicit)
  an admin role (Allow * *) with a boundary that allows only s3:* and sqs:*:
  s3:DeleteBucket          -> ALLOW
  sqs:SendMessage          -> ALLOW
  iam:CreateUser           -> DENY (implicit, outside the boundary)
  ec2:TerminateInstances   -> DENY (implicit, outside the boundary)

== 3. Security groups: internet -> ALB -> app -> database ==
  internet            -> sg-alb port  443: allowed
  internet            -> sg-app port 8080: blocked
  ALB                 -> sg-app port 8080: allowed
  ALB                 -> sg-db  port 3306: blocked
  app pod             -> sg-db  port 3306: allowed
  app pod             -> sg-db  port 5432: blocked
  bastion in the VPC  -> sg-app port 8081: allowed
  bastion in the VPC  -> sg-db  port 3306: blocked

== 4. SigV4: the signing key for the documentation's example ==
  derived:  f4780e2d9f65fa895f9c67b32ce1baf0b0d8a43505a000a1a9e090d414db404d
  expected: f4780e2d9f65fa895f9c67b32ce1baf0b0d8a43505a000a1a9e090d414db404d (as I remember it from the AWS docs)
  same: true
  one day later: fac62d6cf29d0186... (a new key every day, region and service)

== 5. S3 multipart upload sizes ==
          3145728 bytes, want   8 MiB parts -> 1 part of 8 MiB, last 3145728 bytes
        104857600 bytes, want   8 MiB parts -> 13 parts of 8 MiB, last 4194304 bytes
      10737418240 bytes, want   8 MiB parts -> 1280 parts of 8 MiB, last 8388608 bytes
     107374182400 bytes, want   8 MiB parts -> 9310 parts of 11 MiB, last 1048576 bytes
     107374182400 bytes, want   2 MiB parts -> 9310 parts of 11 MiB, last 1048576 bytes
    5497558138880 bytes, want  64 MiB parts -> 9987 parts of 525 MiB, last 241172480 bytes
   65970697666560 bytes, want  64 MiB parts -> too large for multipart

== 6. RDS connections for an autoscaled Spring Boot service (HikariCP pool per pod) ==
  max_connections 150: 12 pods + 1 surge x pool 10 + 10 reserved = 140 -> fits; largest safe maxReplicas 13
  max_connections 150: 12 pods + 1 surge x pool 20 + 10 reserved = 270 -> TOO MANY; largest safe maxReplicas 6
  max_connections 1000: 40 pods + 4 surge x pool 20 + 20 reserved = 900 -> fits; largest safe maxReplicas 45
```

**What the run shows:**
- **The VPC:**
  - Three `/24` public subnets (251 usable each), three `/20` app subnets (4,091 each, enough for pods with the VPC CNI) and three `/26` database subnets (59 each).
  - No overlaps, and all of them inside the VPC.
  - This VPC overlaps an office network on `10.0.0.0/8`, which is a peering problem you can't fix later without re-addressing.
- **IAM:**
  - The lower-case action is still allowed, because actions are case-insensitive. `Orders-Docs` is denied because resources are case-sensitive.
  - The secret folder is denied **explicitly**, even though `GetObject` is allowed.
  - `PutObject` is denied **implicitly**, because nobody allowed it.
  - `ListBucket` on `orders-docs/*` is denied, because ListBucket needs the bucket ARN.
  - An admin role with a boundary can do only what both allow: `iam:CreateUser` fails although the role says `*`.
- **Security groups:** the internet reaches only the ALB, the ALB reaches only the app, and only the app reaches the database. A bastion inside the VPC reaches the app's management port (the CIDR rule) but not the database. Referring to `sg-app` instead of an IP range is what makes the database rule tight.
- **SigV4:** the derived key equals the documentation's example, and one day later the key is completely different.
- **Multipart:**
  - 3 MiB is one part (in practice, a plain PUT).
  - 100 GiB in 8 MiB parts would need 12,800 parts, so the part size grows to 11 MiB (9,310 parts).
  - A 2 MiB request is raised to the 5 MiB minimum, then grown the same way.
  - 60 TiB would need parts bigger than 5 GiB, so it can't be done as one multipart upload.
- **Connections:**
  - 13 pods at a pool of 10 fit in 150 connections.
  - With a pool of 20, only 6 replicas are safe. An HPA `maxReplicas: 12` there would exhaust the database **during a deploy**, because the surge pod opens its pool too.

**The independent check** (`java AwsLab dump > /tmp/aws.txt && python3 xcheck.py /tmp/aws.txt`, then the test of the test):

```python
# independent check of AwsLab: IAM decisions with fnmatch (not regex), CIDR answers with Python's ipaddress module,
# and the SigV4 signing key with Python's hmac module
import sys, hmac, hashlib, ipaddress
from fnmatch import fnmatchcase
def parse(p): return [] if p == '-' else [(s.split()[0] == 'Allow', s.split()[1], s.split()[2]) for s in p.split('; ')]
def hit(st, act, res): return fnmatchcase(act.lower(), st[1].lower()) and fnmatchcase(res, st[2])
def decide(ident, bound, act, res):
    if any(not a and hit((a, x, y), act, res) for a, x, y in ident + (bound or [])): return 'DENY (explicit)'
    i = any(a and hit((a, x, y), act, res) for a, x, y in ident); b = bound is None or any(a and hit((a, x, y), act, res) for a, x, y in bound)
    return 'ALLOW' if i and b else 'DENY (implicit, outside the boundary)' if i else 'DENY (implicit)'
bad = {'IAM': 0, 'CIDR': 0}; n = {'IAM': 0, 'CIDR': 0}; tally = {}
for line in open(sys.argv[1]):
    kind, rest = line.rstrip('\n').split(' ', 1); n[kind] += 1
    if kind == 'IAM':
        ident, bound, req, got = rest.split(' | '); act, res = req.split()
        exp = decide(parse(ident), None if bound == '-' else parse(bound), act, res); tally[exp] = tally.get(exp, 0) + 1
    else:
        q, got = rest.split(' | '); x, y, addr = q.split(); X, Y = ipaddress.ip_network(x, strict=False), ipaddress.ip_network(y, strict=False)
        exp = f'{str(X.overlaps(Y)).lower()} {str(ipaddress.ip_address(addr) in X).lower()} {X.num_addresses - 5}'
    bad[kind] += got != exp
k = b'AWS4wJalrXUtnFEMI/K7MDENG+bPxRfiCYEXAMPLEKEY'
for m in ('20120215', 'us-east-1', 'iam', 'aws4_request'): k = hmac.new(k, m.encode(), hashlib.sha256).digest()
print(f"IAM: {bad['IAM']} of {n['IAM']} decisions differ ({', '.join(f'{v} {k2}' for k2, v in sorted(tally.items()))})")
print(f"CIDR: {bad['CIDR']} of {n['CIDR']} overlap/contains/usable answers differ (Python ipaddress)")
print('SigV4 signing key with Python hmac:', k.hex())

# testtest.py
# test of the test: flip the answer on 25 IAM lines and 25 CIDR lines; xcheck.py must report exactly 25 and 25
import random, subprocess, sys
R = random.Random(3); L = open(sys.argv[1]).read().split('\n')[:-1]
iam = [i for i, l in enumerate(L) if l.startswith('IAM')]; cidr = [i for i, l in enumerate(L) if l.startswith('CIDR')]
for i in R.sample(iam, 25): L[i] = L[i].replace('| ALLOW', '| DENY (implicit)') if L[i].endswith('| ALLOW') else L[i].rsplit(' | ', 1)[0] + ' | ALLOW'
for i in R.sample(cidr, 25): h, g = L[i].rsplit(' | ', 1); a, b, c = g.split(); L[i] = f'{h} | {a} {b} {int(c) + 5}'
open('/tmp/d03dump2.txt', 'w').write('\n'.join(L) + '\n')
out = subprocess.run(['python3', 'xcheck.py', '/tmp/d03dump2.txt'], capture_output=True, text=True).stdout.split('\n')
print(out[0].split(' (')[0], '|', out[1].split(' (')[0], '(25 + 25 lines were changed)')
```

Real output:

```text
IAM: 0 of 3000 decisions differ (519 ALLOW, 396 DENY (explicit), 1929 DENY (implicit), 156 DENY (implicit, outside the boundary))
CIDR: 0 of 3000 overlap/contains/usable answers differ (Python ipaddress)
SigV4 signing key with Python hmac: f4780e2d9f65fa895f9c67b32ce1baf0b0d8a43505a000a1a9e090d414db404d
IAM: 25 of 3000 decisions differ | CIDR: 25 of 3000 overlap/contains/usable answers differ (25 + 25 lines were changed)
```

**The Java built-ins used, explained:**
- **`Pattern.quote` per character:** turns an IAM pattern into a regular expression safely. `*` becomes `.*` and `?` becomes `.`, and everything else is quoted literally, because `.` in an ARN must not mean "any character". `DOTALL` lets `.*` cross newlines (a corner case). `CASE_INSENSITIVE` is used only for actions.
- **`long` for IPv4:** an address is 32 bits, and `int` is signed. `& ~(size − 1)` clears the host bits to find the network address. The overlap test for two ranges is `a.start ≤ b.end && b.start ≤ a.end`.
- **`javax.crypto.Mac` with `HmacSHA256`:** the JDK's HMAC; `HexFormat.of().formatHex` (JDK 17+) turns bytes into hex.
- **`TreeMap`** for the security groups: a fixed iteration order. Day 1 showed why `Map.of` can't be trusted to keep one.

## 10. The AWS CLI in daily use
> **In one line:** a few read-only commands answer most "why can't my app..." questions.
>
> **Picture:** a torch and a multimeter in an electrician's pocket.

```bash
# not run: no AWS account on this box
aws sts get-caller-identity                                   # "who am I?": the first command when anything is denied
aws configure list ; export AWS_PROFILE=dev AWS_REGION=ap-south-1
aws s3 ls s3://orders-docs/invoices/ --recursive --human-readable
aws s3 cp ./42.pdf s3://orders-docs/invoices/42.pdf
aws s3 presign s3://orders-docs/invoices/42.pdf --expires-in 900
aws iam simulate-principal-policy --policy-source-arn arn:aws:iam::123456789012:role/orders-app \
    --action-names s3:GetObject --resource-arns arn:aws:s3:::orders-docs/secret/keys.txt   # the policy simulator
aws ec2 describe-security-groups --group-ids sg-0abc --query 'SecurityGroups[].IpPermissions'
aws elbv2 describe-target-health --target-group-arn arn:aws:elasticloadbalancing:...   # why the ALB says 503
aws rds describe-db-instances --db-instance-identifier orders --query 'DBInstances[].[Endpoint.Address,MultiAZ,DBInstanceStatus]'
aws logs tail /aws/eks/orders --follow --since 10m
aws ssm start-session --target i-0abc                         # a shell on an instance with no SSH and no open port 22
```

**When access is denied:**
1. Run `sts get-caller-identity` and check you are the role you think.
2. Read the error message. It often names the policy type that denied the request (from memory, newer messages do).
3. Use the policy simulator, then CloudTrail for the exact request.
4. Check bucket vs object ARNs, explicit denies, the boundary and SCPs, and KMS key policies for encrypted objects.

## 11. Common mistakes
1. **Access keys in `application.yml`, environment files or Git:** use roles. If a key leaks, deactivate it, rotate it and check CloudTrail.
2. **`s3:ListBucket` on `bucket/*`** or `GetObject` on `bucket`: Access Denied.
3. **`"Action": "*", "Resource": "*"` for an app role:** one SSRF bug away from the whole account.
4. **IMDSv1 left on:** SSRF can read role credentials.
5. **Databases in public subnets,** or `0.0.0.0/0` on port 3306.
6. **Security group rules by IP instead of by SG ID:** they break when pods or instances change.
7. **A VPC CIDR that overlaps the office, or another VPC,** discovered at peering time.
8. **App subnets too small for EKS pods:** pods stay `Pending` with IP-exhaustion errors.
9. **No `forward-headers-strategy` behind the ALB:** redirects to `http://`, wrong client IPs in the logs.
10. **A JVM DNS cache that never expires:** the app keeps calling the old database IP after a failover.
11. **Pods × pool > `max_connections`:** the database refuses connections during deploys or scale-ups.
12. **Uploads streamed through the app instead of presigned URLs:** memory, threads and timeouts wasted. Incomplete multipart uploads left to cost money.
13. **`t`-family instances for steady JVM load:** the CPU credits run out, then the latency jumps.
14. **NAT gateway charges for S3 traffic:** add the free gateway endpoint.

## 12. Every-corner checklist
- [ ] The app uses a role (instance profile, IRSA or Pod Identity, task role); no long-lived keys anywhere; IMDSv2 required.
- [ ] The policies list the exact actions and ARNs (bucket vs object), use explicit denies for the dangerous paths, and were checked with the simulator or Access Analyzer.
- [ ] The VPC CIDR is agreed and doesn't overlap; the subnets are sized for pods; three AZs; public, private and database subnets.
- [ ] Security groups by SG ID; the database reachable only from the app SG; no SSH from `0.0.0.0/0` (use SSM).
- [ ] The ALB health check is on readiness; the deregistration delay and idle timeout match the app; forwarded headers are trusted; TLS uses an ACM certificate.
- [ ] S3: Block Public Access on, encryption, versioning if needed, a lifecycle rule for incomplete uploads, presigned URLs for client uploads, a gateway endpoint.
- [ ] RDS: Multi-AZ, backups and a tested restore, Secrets Manager or IAM auth, pods × pool + surge ≤ `max_connections` (or RDS Proxy), Hikari timeouts, a JVM DNS TTL.

## 13. Interview questions with answers
1. **How does IAM evaluate a request?** An explicit deny in any policy wins. Otherwise every applicable layer (SCP, boundary, session policy, and the identity or resource policy) must allow it. Otherwise it is an implicit deny.
2. **IAM user vs role?** A user has long-term credentials. A role is assumed and gives temporary STS credentials. Apps and CI should use roles.
3. **How does a Spring Boot app on EKS get S3 access?** Through IRSA or EKS Pod Identity. A service account is mapped to a role, and the SDK's default credentials chain picks up the web-identity token. There are no keys in the code or config.
4. **Security group vs NACL?** SGs are stateful allow-lists on interfaces and can refer to other SGs. NACLs are stateless allow and deny lists on subnets, evaluated in rule order.
5. **Public vs private subnet?** A public subnet's route table sends `0.0.0.0/0` to an internet gateway. A private subnet uses a NAT gateway, or has no route to the internet at all.
6. **ALB vs NLB?** The ALB works at layer 7 (HTTP routing, headers, gRPC). The NLB works at layer 4 (TCP/UDP), with static IPs, extreme throughput and the client IP preserved.
7. **How do you let users upload large files?** The server issues presigned PUT URLs (multipart for big files), the client uploads straight to S3, and an S3 event triggers the processing.
8. **Is S3 eventually consistent?** Not any more. Since December 2020 it is strongly consistent for reads after writes, including LIST (from memory).
9. **Multi-AZ vs read replica?** Multi-AZ is a synchronous standby for failover, with no reads on a classic instance. A read replica is an asynchronous copy for scaling reads, with lag.
10. **What happens to your app during an RDS failover?** The DNS name moves to the standby within about 1–2 minutes. The app's connections break, and the pool must reconnect: short DNS TTL, Hikari timeouts, and retries for idempotent work.
11. **How do you keep the database password safe?** Secrets Manager with rotation (fetched at startup or through the Spring Cloud AWS integration), or IAM database authentication. Never in Git.
12. **Why might an app work on EC2 but get Access Denied on EKS?** On EKS it isn't using the same role. Either the service account isn't annotated or associated, or the node role is being used instead. `sts get-caller-identity` from inside the pod tells you which.

## 14. Scenario-based questions
1. **"Uploads to S3 return Access Denied, but downloads work."** The policy allows `GetObject` only, the bucket uses SSE-KMS and the role lacks `kms:GenerateDataKey`, or a bucket policy denies uploads without encryption headers.
2. **"The ALB returns 502s at random under low traffic."** Keep-alive mismatch: the app closes idle connections before the ALB's 60 s idle timeout. Raise the app's keep-alive timeout above it.
3. **"The ALB returns 503."** There are no healthy targets. Check `describe-target-health` (health-check path, port or security group), and that the pods are registered.
4. **"After an RDS failover, the app fails for 15 minutes."** The DNS cache or stale pooled connections. Use a short TTL, Hikari `maxLifetime` and `connectionTimeout`, and the AWS JDBC driver or RDS Proxy.
5. **"`Too many connections` every time we deploy."** Pods × pool + surge exceeds `max_connections`. Use a smaller pool, fewer `maxReplicas`, RDS Proxy, or a larger instance.
6. **"EKS pods stuck in `Pending`: failed to assign an IP address."** The subnets are exhausted. Use larger subnets, secondary CIDRs, or prefix delegation (from memory).
7. **"The NAT gateway bill is bigger than the EC2 bill."** S3 or ECR traffic goes through the NAT. Add the S3 gateway endpoint and interface endpoints for ECR, or look for a chatty external call.
8. **"Someone found our access key on GitHub."** Deactivate it now, check CloudTrail for its use, rotate it, remove it from the history, and move to roles. Add secret scanning to CI.
9. **"Our security scan says the instance allows SSH from anywhere."** Remove port 22 from `0.0.0.0/0` and use SSM Session Manager.
10. **"A read endpoint sometimes returns data the user just changed, but old."** It reads from a replica that is lagging. Route read-your-own-write flows to the primary.
11. **"Logs show the ALB's IP for every request."** Set `server.forward-headers-strategy`, and log `X-Forwarded-For`.
12. **"An SSRF vulnerability was reported in our URL-preview feature."** Require IMDSv2, block link-local and private ranges in the fetcher, and use least-privilege roles.

## 15. Practice tasks
**Practice:** [12 problems](day-03-practice-problems.md):
- **3 estimates:** subnet sizing for EKS pods, S3 prefixes for a request rate, RDS connections during a deploy.
- **3 design questions:** a three-tier VPC, S3 access for an app without keys, surviving an RDS failover.
- **6 Java problems:** usable addresses of a subnet, CIDR overlap, an IAM decision, security-group reachability, S3 multipart sizing, a connection budget.

## 16. Quick revision
- Region > AZs; VPC > subnets (each in one AZ); public = a route to the IGW.
- IAM: an explicit deny wins → every layer must allow → otherwise an implicit deny. Actions are case-insensitive and resources case-sensitive; bucket ARN ≠ object ARN.
- Apps use roles (instance profile, IRSA or Pod Identity, task role) and the SDK's default chain, never keys; require IMDSv2.
- 5 reserved IPs per subnet; `/24` gives 251 usable; size the app subnets for pods; no overlapping CIDRs.
- SG = stateful allow, refers to SGs; NACL = stateless allow and deny on subnets.
- ALB (L7, `X-Forwarded-For`) vs NLB (L4, static IPs); health check = readiness; deregistration delay = drain.
- S3: strongly consistent; presigned URLs; multipart 5 MiB–5 GiB parts, ≤ 10,000; Block Public Access; a lifecycle rule for incomplete uploads.
- RDS: Multi-AZ (failover, DNS moves) vs replicas (reads, lag); pods × pool + surge ≤ `max_connections`; Secrets Manager.

**Revision plan:**
1. Today: draw Section 2's map from memory, with every security-group rule.
2. Tomorrow: evaluate the 7 IAM requests in Section 9 by hand, then compare.
3. In 3 days: practice problems C2, C3 and C4 again.
4. Before your next AWS change: run through the Every-corner checklist.
