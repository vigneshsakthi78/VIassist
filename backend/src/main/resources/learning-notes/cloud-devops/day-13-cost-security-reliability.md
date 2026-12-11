# Cloud and DevOps Day 13: Cloud Cost, Security and Reliability

**Goal:** be able to run a cloud workload that is cheap enough, safe enough and up enough, and explain the trade-offs: where cloud money really goes and how to cut it (rightsizing, schedules, commitments, Spot, data transfer, logs), how to see and own costs (tags, budgets, unit cost), the security basics that stop most incidents (least privilege, no long-lived keys, secrets rotation, encryption with envelope keys, network and supply-chain controls), and reliability habits (timeouts, retries with backoff and jitter, circuit breakers, RTO and RPO, disaster-recovery strategies, game days). Nothing here touches a real account, so `aws` commands are marked `# not run`; the calculations are rebuilt as JDK 21 programs, and one sandbox session splits a made-up bill by team with real `awk` and `sort`. All prices are made-up examples, not AWS prices.

**Facts used today:** read on 2026-12-05 from official AWS documentation (Well-Architected Framework, Savings Plans, EC2 Spot, VPC, Billing, Secrets Manager, the disaster-recovery whitepaper, the Amazon Builders' Library), no copies kept. Well-Architected cost principles include implementing cloud financial management, adopting a consumption model, analysing and attributing expenditure, and not spending on undifferentiated heavy lifting. Its security principles: a strong identity foundation (least privilege, separation of duties), traceability, security at all layers, protecting data in transit and at rest, keeping people away from data, and preparing for security events. Its reliability principles: automatically recover from failure, test recovery procedures, scale horizontally, stop guessing capacity, and manage change through automation. Savings Plans give lower prices in exchange for a commitment to a set amount of compute per hour for one or three years (all, partial or no upfront); Compute Savings Plans apply regardless of instance family, size, OS, tenancy or Region. Spot Instances use unused EC2 capacity at steep discounts and get an interruption notice two minutes before they are stopped or terminated. The VPC docs suggest gateway or interface endpoints when most NAT gateway traffic goes to AWS services. Cost allocation tags must be activated before they appear in cost reports. AWS Budgets can alert on actual and forecasted spend. Secrets Manager supports automatic rotation, including managed rotation. The disaster-recovery whitepaper groups strategies into backup and restore, pilot light, warm standby and multi-site active/active, and defines RPO as the maximum acceptable time since the last recovery point. The Builders' Library recommends timeouts, retries with exponential backoff, and jitter so retries don't arrive together.

## 1. Three pillars that pull against each other
> **In one line:** cost, security and reliability are three of the six Well-Architected pillars (with operational excellence, performance efficiency and sustainability); every design choice trades between them, so decide on purpose: how much downtime and risk is acceptable, and what that is worth paying.
>
> **Picture:** a house: thicker locks (security), a backup generator (reliability) and the electricity bill (cost) all come out of the same budget.

| Choice | Reliability | Security | Cost |
|---|---|---|---|
| Run in 3 AZs instead of 1 | survives an AZ loss | same | more instances, cross-AZ traffic |
| Second Region warm standby | survives a Region loss | more to secure | roughly double for the standby part |
| Private subnets + NAT | same | no direct inbound path | NAT hourly and per-GB charges |
| VPC endpoints for S3 and DynamoDB | fewer moving parts | traffic stays on AWS's network | removes NAT data charges for that traffic |
| Spot for batch jobs | jobs can be interrupted | same | much cheaper |
| Keep logs 1 year hot | same | better forensics | big storage bill; archive instead |

The questions to ask first: what does one hour of downtime cost the business, what data loss is acceptable, which data is sensitive, and what is the monthly budget? Without those numbers, every argument about "more replicas" or "cheaper instances" is guesswork.

## 2. Where the money goes and quick wins
> **In one line:** most cloud bills are dominated by compute that runs when nobody uses it, oversized instances, data transfer (especially NAT and cross-AZ), storage that is never deleted and logs that are never read; turning things off and sizing them to real use are the first and biggest wins.
>
> **Picture:** a household bill where most of the money goes to lights left on in empty rooms and a freezer full of forgotten food.

| Cost driver | Typical waste | Fix |
|---|---|---|
| Compute (EC2, EKS nodes, RDS) | 10% average CPU on large instances | rightsize from two weeks of metrics; autoscale |
| Non-production environments | running nights and weekends | schedules: stop outside office hours |
| Data transfer | NAT for S3 traffic, chatty cross-AZ calls | VPC endpoints; keep chatty services in one AZ when acceptable |
| Storage | old snapshots, unattached volumes, S3 without lifecycle | lifecycle rules, delete orphans |
| Logs and metrics | DEBUG in prod, unbounded labels (Day 12) | retention, sampling, cardinality limits |
| Idle resources | load balancers, IPs and databases nobody uses | weekly orphan report, owner tags |
| Managed service misuse | provisioned capacity sized for peak | on-demand or autoscaling modes |

Turning off three non-production environments outside office hours:

```java
public class NonProdSchedule {                                                  // what turning dev off at night saves
    public static void main(String[] args) {                                    // made-up example prices
        int envs = 3, nodesPerEnv = 4;                                          // dev, test, staging; 4 nodes each
        int centsPerNodeHour = 10;                                              // made-up price: 0.10 per node-hour
        int alwaysOn = 24 * 7, office = 12 * 5;                                 // hours per week: always vs 12 h on weekdays
        long weekAlways = (long) envs * nodesPerEnv * alwaysOn * centsPerNodeHour; // cents per week, always on
        long weekOffice = (long) envs * nodesPerEnv * office * centsPerNodeHour; // cents per week, office hours only
        long saved = weekAlways - weekOffice;                                   // what the schedule saves
        System.out.printf("always on:    %3d h/week, %d.%02d per week%n", alwaysOn, weekAlways / 100, weekAlways % 100); // baseline
        System.out.printf("office hours: %3d h/week, %d.%02d per week%n", office, weekOffice / 100, weekOffice % 100); // scheduled
        System.out.printf("saving %d.%02d per week (%d%%), about %d per year%n", saved / 100, saved % 100, saved * 100 / weekAlways, saved * 52 / 100); // the win
    }                                                                           // end main
}                                                                               // end class
```

```text
always on:    168 h/week, 201.60 per week
office hours:  60 h/week, 72.00 per week
saving 129.60 per week (64%), about 6739 per year
```

The same 64% applies to any resource that only needs office hours. Rightsizing works the same way: an instance at 10% average CPU and 30% peak can usually drop one size (half the price) and still have headroom; check memory and network too, not only CPU.

## 3. Pricing models: on-demand, commitments and Spot
> **In one line:** pay on-demand for spiky or unknown load, commit (Savings Plans or reservations, one or three years) only to the steady baseline you are sure to use, and run interruptible work (batch, CI, stateless workers) on Spot, which can be reclaimed with a two-minute notice.
>
> **Picture:** a gym: pay per visit when you go rarely, buy a yearly pass only for the visits you always make, and take the cheap last-minute class when you don't mind being bumped.

| Model | You pay | Good for | Watch out |
|---|---|---|---|
| On-demand | the list price per second or hour | spiky, new or short-lived load | most expensive per hour |
| Compute Savings Plans | a committed amount per hour for 1 or 3 years, at a discount | steady baseline across instance types and Regions | you pay the commitment even when unused |
| EC2 Instance Savings Plans and Reserved Instances | bigger discounts tied to a family or type | very stable fleets | less flexibility |
| Spot | spare capacity at steep discounts | batch, CI runners, stateless workers, Kubernetes node groups with mixed types | two-minute interruption notice; design for it |
| Serverless (Lambda, Fargate) | per request and duration | spiky or low traffic (Day 10) | at steady high load it can cost more than instances |

How much to commit? Committing to more than the always-used baseline means paying for idle commitment at night. This program tries several commitment levels against a day's usage (made-up 30% discount):

```java
public class CommitMix {                                                        // pick a commitment level
    public static void main(String[] args) {                                    // usage in units per hour over one day
        int[] use = new int[24];                                                // 24 hours
        for (int h = 0; h < 24; h++) use[h] = h < 8 ? 4 : h < 18 ? 10 : 6;      // night 4, day 10, evening 6
        int onDemand = 100, committed = 70;                                     // cents per unit-hour (made-up 30% discount)
        int best = -1; long bestCost = Long.MAX_VALUE;                          // cheapest level so far
        for (int c : new int[]{0, 2, 4, 5, 6, 8, 10}) {                         // commitment levels to try
            long cost = 24L * c * committed;                                    // the commitment is paid every hour
            for (int u : use) cost += (long) Math.max(0, u - c) * onDemand;     // anything above it is on-demand
            System.out.printf("commit %2d: %d.%02d per day%n", c, cost / 100, cost % 100); // daily cost
            if (cost < bestCost) { bestCost = cost; best = c; }                 // remember the cheapest
        }                                                                       // end loop
        int hoursAt5 = 0; for (int u : use) if (u >= 5) hoursAt5++;             // hours that would use a 5th unit
        System.out.printf("best: commit %d (the always-used baseline); a 5th unit is busy %d of 24 h = %d%%, below the 70%% break-even%n", best, hoursAt5, hoursAt5 * 100 / 24); // the rule
    }                                                                           // end main
}                                                                               // end class
```

```text
commit  0: 168.00 per day
commit  2: 153.60 per day
commit  4: 139.20 per day
commit  5: 140.00 per day
commit  6: 140.80 per day
commit  8: 154.40 per day
commit 10: 168.00 per day
best: commit 4 (the always-used baseline); a 5th unit is busy 16 of 24 h = 66%, below the 70% break-even
```

The rule: a committed unit pays off only if it is used for more of the hours than the discounted price ratio (here 70%). In practice, look at the lowest usage over the past weeks, commit to a bit below it, and review every quarter. Cost Explorer's Savings Plans recommendations do this analysis on real usage.

Spot needs handling the interruption: in Kubernetes, use several instance types and a node termination handler (or Karpenter) so pods are drained within the two minutes; in batch, checkpoint work so a restart doesn't begin from zero.

## 4. Seeing and owning costs
> **In one line:** you can't cut what you can't attribute: tag every resource with team, service and environment, activate those tags as cost allocation tags, set budgets with actual and forecasted alerts, and track unit cost (cost per order or per 1,000 requests) so growth and waste can be told apart.
>
> **Picture:** splitting a shared flat's bills by labelled shelves in the fridge: unlabelled food is the first thing to question.

| Practice | Tool or method |
|---|---|
| Required tags (`team`, `service`, `env`) | tag policies, IaC defaults (Terraform `default_tags`), CI checks |
| Tags visible in billing | activate them as cost allocation tags |
| Monthly view per team | Cost Explorer grouped by tag; Cost and Usage Report for detail |
| Early warning | AWS Budgets with actual and forecasted alerts |
| Surprises | Cost Anomaly Detection |
| Efficiency over time | unit cost: cost per order, per active user, per 1,000 requests |
| Ownership | a monthly cost review per team (FinOps) |

This sandbox session splits a made-up monthly bill export by the `team` tag with real `awk` and `sort`:

```bash
# sandbox: cost by team tag from a made-up billing export
printf '%s\n' 'service,team,cost' 'EC2,orders,420.00' 'EC2,payments,310.50' 'RDS,orders,280.00' 'NAT,,190.25' 'S3,payments,45.10' 'CloudWatch,,120.40' 'EKS,platform,73.00' > bill.csv  # one row per line item
awk -F, 'NR > 1 {t = ($2 == "" ? "(untagged)" : $2); s[t] += $3; tot += $3} END {for (k in s) printf "%-10s %8.2f %5.1f%%\n", k, s[k], 100 * s[k] / tot}' bill.csv | sort -k2 -rn  # spend per team, biggest first
awk -F, 'NR > 1 {tot += $3} END {printf "total %.2f; at 120000 orders: %.2f per 1000 orders\n", tot, tot / 120000 * 1000}' bill.csv  # unit cost
```

```text
orders       700.00  48.6%
payments     355.60  24.7%
(untagged)   310.65  21.6%
platform      73.00   5.1%
total 1439.25; at 120000 orders: 11.99 per 1000 orders
```

More than a fifth of the bill (21.6%) has no owner: the NAT gateway and CloudWatch lines. Untagged shared costs are common; decide a rule (split by traffic share, or charge to the platform team) rather than leaving them unowned. Watching the unit cost month by month shows whether a bigger bill means more orders or more waste.

## 5. Identity first: least privilege and no long-lived keys
> **In one line:** most cloud breaches start with leaked credentials or over-broad permissions, so give every person and workload its own identity, use short-lived role credentials instead of access keys, require MFA and SSO for people, and shrink policies to the actions actually used.
>
> **Picture:** a hotel key card that opens only your room and only until checkout, instead of a master key that never expires.

| Practice | How on AWS |
|---|---|
| People sign in through SSO with MFA | IAM Identity Center; no IAM users for humans |
| Workloads use roles, not keys | instance profiles, EKS Pod Identity or IRSA, Lambda execution roles |
| CI uses short-lived credentials | GitHub Actions OIDC to assume a role (Day 8) |
| Root account locked away | MFA, no access keys, used only for the few root-only tasks |
| Separate accounts per environment | AWS Organizations; prod isolated from dev |
| Guardrails nobody can bypass | service control policies (for example deny leaving approved Regions) |
| Least privilege over time | IAM last-accessed data and Access Analyzer policy generation |
| Audit trail | CloudTrail in every account, logs to a locked bucket |

Shrinking a role to what it really uses, the way last-accessed data and Access Analyzer help you do:

```java
import java.util.*;                                                             // List, Set, TreeSet
public class LeastPrivilege {                                                   // find permissions nobody uses
    public static void main(String[] args) {                                    // like IAM last-accessed data
        List<String> granted = List.of("s3:GetObject", "s3:PutObject", "s3:DeleteObject", "sqs:SendMessage", "sqs:DeleteQueue", "kms:Decrypt", "iam:PassRole"); // the role's policy today
        List<String> used = List.of("s3:GetObject", "sqs:SendMessage", "s3:GetObject", "kms:Decrypt", "s3:PutObject", "sqs:SendMessage"); // 90 days of calls from CloudTrail
        Set<String> seen = new TreeSet<>(used);                                 // distinct actions actually used
        List<String> unused = new ArrayList<>();                                // candidates to remove
        for (String g : granted) if (!seen.contains(g)) unused.add(g);          // granted but never called
        System.out.println("used in 90 days: " + seen);                         // keep these
        System.out.println("never used:      " + unused);                       // remove these
        System.out.printf("policy shrinks from %d to %d actions (%d%% smaller)%n", granted.size(), seen.size(), (granted.size() - seen.size()) * 100 / granted.size()); // the effect
        for (String u : unused) if (u.contains("Delete") || u.startsWith("iam:")) System.out.println("high risk and unused, remove first: " + u); // destructive or privilege-raising
    }                                                                           // end main
}                                                                               // end class
```

```text
used in 90 days: [kms:Decrypt, s3:GetObject, s3:PutObject, sqs:SendMessage]
never used:      [s3:DeleteObject, sqs:DeleteQueue, iam:PassRole]
policy shrinks from 7 to 4 actions (42% smaller)
high risk and unused, remove first: s3:DeleteObject
high risk and unused, remove first: sqs:DeleteQueue
high risk and unused, remove first: iam:PassRole
```

`iam:PassRole` deserves special care: it lets a principal hand a role to a service, so an attacker with it can often reach that role's permissions. Before removing an unused action, check for rare jobs (a monthly report, a yearly cleanup) that may not appear in 90 days of logs.

## 6. Secrets and encryption
> **In one line:** keep secrets out of code, images and environment files: store them in Secrets Manager or Parameter Store, fetch them at runtime with the workload's role, rotate them automatically, and encrypt data at rest with KMS using envelope encryption (a data key encrypts the data, the KMS key encrypts the data key).
>
> **Picture:** a bank's safe-deposit box: your valuables are in a locked box (data key), and the key to the box is kept in the bank's vault (KMS), which never hands out its master key.

| Do | Don't |
|---|---|
| Secrets Manager with automatic rotation for database passwords | passwords in `application.yml`, Git, Docker images |
| Short-lived database auth (for example RDS IAM authentication) where it fits | one shared admin password for every service |
| TLS everywhere, including inside the VPC for sensitive data | plain HTTP between services "because it's private" |
| KMS keys with key policies limited to the services that need them | one key everyone can use |
| Encryption at rest on by default (S3, EBS, RDS) | relying on "nobody can reach it" |
| Scan repos and images for secrets in CI | finding the leaked key in a public repo later |

How envelope encryption works, run locally with the JDK's AES-GCM (KMS does the key-encryption-key part for you in real life):

```java
import javax.crypto.*;                                                          // Cipher, KeyGenerator, SecretKey, AEADBadTagException
import javax.crypto.spec.GCMParameterSpec;                                      // GCM nonce and tag length
import javax.crypto.spec.SecretKeySpec;                                         // rebuild a key from bytes
import java.nio.charset.StandardCharsets;                                       // text to bytes
import java.security.SecureRandom;                                              // random nonces
public class Envelope {                                                         // envelope encryption, KMS-style, all local
    static byte[] gcm(int mode, SecretKey k, byte[] iv, byte[] in) throws Exception { // AES-GCM encrypt or decrypt
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");                     // authenticated encryption
        c.init(mode, k, new GCMParameterSpec(128, iv));                         // 128-bit authentication tag
        return c.doFinal(in);                                                   // ciphertext plus tag, or plaintext
    }                                                                           // end gcm
    public static void main(String[] args) throws Exception {                   // the flow an app follows with KMS
        KeyGenerator kg = KeyGenerator.getInstance("AES"); kg.init(256);        // 256-bit AES keys
        SecretKey kek = kg.generateKey();                                       // key-encryption key: never leaves "KMS"
        SecretKey dek = kg.generateKey();                                       // data key, made per object (like GenerateDataKey)
        SecureRandom rnd = new SecureRandom();                                  // nonce source
        byte[] iv1 = new byte[12], iv2 = new byte[12]; rnd.nextBytes(iv1); rnd.nextBytes(iv2); // fresh 96-bit nonces
        byte[] data = "card ending 4242, order 101".getBytes(StandardCharsets.UTF_8); // the sensitive data
        byte[] blob = gcm(Cipher.ENCRYPT_MODE, dek, iv1, data);                 // encrypt the data with the data key
        byte[] wrapped = gcm(Cipher.ENCRYPT_MODE, kek, iv2, dek.getEncoded());  // "KMS" encrypts the data key
        System.out.printf("data %d bytes -> ciphertext %d bytes (16-byte tag added)%n", data.length, blob.length); // sizes
        System.out.printf("data key 32 bytes -> wrapped key %d bytes, stored next to the data%n", wrapped.length); // only the wrapped key is stored
        SecretKey back = new SecretKeySpec(gcm(Cipher.DECRYPT_MODE, kek, iv2, wrapped), "AES"); // "KMS Decrypt" unwraps the data key
        System.out.println("decrypted: " + new String(gcm(Cipher.DECRYPT_MODE, back, iv1, blob), StandardCharsets.UTF_8)); // round trip works
        blob[3] ^= 1;                                                           // an attacker flips one bit
        try { gcm(Cipher.DECRYPT_MODE, back, iv1, blob); System.out.println("tampering missed"); } // should not happen
        catch (AEADBadTagException e) { System.out.println("tampered ciphertext rejected: " + e.getClass().getSimpleName()); } // GCM detects it
    }                                                                           // end main
}                                                                               // end class
```

```text
data 27 bytes -> ciphertext 43 bytes (16-byte tag added)
data key 32 bytes -> wrapped key 48 bytes, stored next to the data
decrypted: card ending 4242, order 101
tampered ciphertext rejected: AEADBadTagException
```

Why envelopes: KMS only encrypts small payloads and every call costs time and money, so you encrypt big data locally with a data key and ask KMS only to wrap and unwrap that small key. Revoking access to the KMS key makes every wrapped data key, and so all the data, unreadable. S3, EBS and RDS encryption do exactly this behind the scenes.

Fetching a secret at runtime from Spring Boot (the app's role needs `secretsmanager:GetSecretValue` on that one secret):

```yaml
spring:
  config:
    import: "aws-secretsmanager:prod/orders/db"   # Spring Cloud AWS loads the secret's keys as properties
  datasource:
    url: jdbc:postgresql://orders-db.internal:5432/orders
    username: ${username}                            # from the secret
    password: ${password}                            # from the secret, never in Git
```

## 7. Defence in depth: network, supply chain and detection
> **In one line:** assume one layer will fail, so stack several: private subnets and tight security groups, a WAF in front of public endpoints, scanned and signed images built from minimal bases, policies that block risky configs in CI, and detection (GuardDuty, Security Hub, CloudTrail alerts) with a practised incident plan.
>
> **Picture:** a castle: the moat, the wall, the gate guards and the watchtower each stop a different kind of attacker, and the guards drill for a siege.

| Layer | Controls |
|---|---|
| Edge | CloudFront, AWS WAF (managed rule groups, rate limits), Shield for DDoS |
| Network | private subnets for apps and databases, security groups referencing other groups, VPC endpoints |
| Workload | non-root containers, read-only filesystems, Pod Security Standards, NetworkPolicies (Day 7) |
| Supply chain | minimal base images, dependency and image scanning, SBOM, image signing, pinned digests (Days 5 and 8) |
| Configuration | policy as code in CI (Terraform plan checks, Kubernetes admission policies), AWS Config rules |
| Data | encryption at rest and in transit, S3 Block Public Access, backups in a separate account |
| Detection | GuardDuty, Security Hub, CloudTrail alarms on root logins and policy changes |
| Response | runbooks, isolated forensics account, practised incident drills |

Security groups are where many real exposures happen. A small audit of inbound rules, like what AWS Config rules and Security Hub checks flag:

```java
import java.util.*;                                                             // List
public class SgAudit {                                                          // flag risky inbound security group rules
    record Rule(String sg, int from, int to, String source) {}                  // one inbound rule: port range and source
    static boolean covers(Rule r, int port) { return r.from() <= port && port <= r.to(); } // does the range include this port
    public static void main(String[] args) {                                    // rules from a made-up account
        List<Rule> rules = List.of(new Rule("sg-web", 443, 443, "0.0.0.0/0"), new Rule("sg-web", 80, 80, "0.0.0.0/0"), // public load balancer
            new Rule("sg-app", 8080, 8080, "sg-web"), new Rule("sg-db", 5432, 5432, "sg-app"), // app tier and database, by group
            new Rule("sg-db", 5432, 5432, "0.0.0.0/0"), new Rule("sg-ops", 22, 22, "0.0.0.0/0"), // someone's "quick fix"
            new Rule("sg-batch", 0, 65535, "10.0.0.0/8"));                      // a lazy internal rule
        int findings = 0;                                                       // count of risky rules
        for (Rule r : rules) {                                                  // check each rule
            boolean world = r.source().equals("0.0.0.0/0");                     // open to the whole internet
            boolean web = r.from() == r.to() && (r.from() == 80 || r.from() == 443); // a single web port
            String verdict = world && (covers(r, 22) || covers(r, 3389)) ? "CRITICAL: admin port open to the internet" // SSH or RDP
                : world && !web ? "HIGH: non-web port open to the internet"     // for example a database
                : r.to() - r.from() > 100 ? "MEDIUM: very wide port range"      // more open than needed
                : "ok";                                                         // fine
            if (!verdict.equals("ok")) findings++;                              // count it
            String ports = r.from() == r.to() ? String.valueOf(r.from()) : r.from() + "-" + r.to(); // printable port range
            System.out.printf("%-8s %-7s %-10s %s%n", r.sg(), ports, r.source(), verdict); // one line per rule
        }                                                                       // end loop
        System.out.println(findings + " findings: use Session Manager instead of SSH, allow 5432 only from sg-app, narrow the range"); // the fixes
    }                                                                           // end main
}                                                                               // end class
```

```text
sg-web   443     0.0.0.0/0  ok
sg-web   80      0.0.0.0/0  ok
sg-app   8080    sg-web     ok
sg-db    5432    sg-app     ok
sg-db    5432    0.0.0.0/0  HIGH: non-web port open to the internet
sg-ops   22      0.0.0.0/0  CRITICAL: admin port open to the internet
sg-batch 0-65535 10.0.0.0/8 MEDIUM: very wide port range
3 findings: use Session Manager instead of SSH, allow 5432 only from sg-app, narrow the range
```

Referencing a security group (`sg-app`) instead of an IP range means "only instances in that group", which keeps working as instances come and go. Session Manager gives shell access through IAM with full logging, so port 22 never needs to be open.

## 8. Reliability patterns: timeouts, retries, jitter, circuit breakers
> **In one line:** every remote call needs a timeout; retry only idempotent operations, a few times, with exponential backoff and random jitter so clients don't retry in lockstep; and wrap fragile dependencies in a circuit breaker that fails fast and offers a fallback while they recover.
>
> **Picture:** after a power cut, if every house switches its appliances back on at the same second the grid trips again; staggering them lets it recover.

| Pattern | What it does | Spring Boot tool |
|---|---|---|
| Timeout | caps how long a caller waits, freeing threads | HTTP client connect and read timeouts |
| Retry with backoff and jitter | rides out short blips without a stampede | Resilience4j Retry, Spring Retry |
| Circuit breaker | stops calling a failing dependency for a while | Resilience4j CircuitBreaker |
| Bulkhead | limits concurrent calls per dependency so one can't take all threads | Resilience4j Bulkhead |
| Rate limiting and load shedding | refuses excess work early (429) instead of slowing everyone | gateway limits, Resilience4j RateLimiter |
| Fallback | a degraded answer (cached price, "try later") | breaker fallback method |
| Idempotency keys | makes retries of writes safe (Day 10) | a stored key per request |

Why jitter matters: 100 clients fail at the same moment and retry with exponential backoff (1, 2, 4, 8 s). Without jitter they all come back together; with full jitter each waits a random time up to the backoff:

```java
import java.util.*;                                                             // Random, Arrays
public class RetryStorm {                                                       // why backoff needs jitter
    static int[] arrivals(boolean jitter) {                                     // retries reaching the server per 100 ms slot
        Random rnd = new Random(42);                                            // fixed seed: same output every run
        int[] slots = new int[160];                                             // a 16-second window in 100 ms slots
        for (int c = 0; c < 100; c++) {                                         // 100 clients failed at t = 0
            int t = 0;                                                          // this client's clock in ms
            for (int attempt = 0; attempt < 4; attempt++) {                     // up to 4 retries
                int cap = 1000 << attempt;                                      // backoff 1 s, 2 s, 4 s, 8 s
                t += jitter ? rnd.nextInt(cap + 1) : cap;                       // full jitter: random 0..cap
                slots[t / 100]++;                                               // a retry hits the server
            }                                                                   // end attempts
        }                                                                       // end clients
        return slots;                                                           // the load shape
    }                                                                           // end arrivals
    public static void main(String[] args) {                                    // compare both
        for (boolean j : new boolean[]{false, true}) {                          // without, then with jitter
            int[] a = arrivals(j); int peak = 0, busy = 0;                      // load statistics
            for (int x : a) { peak = Math.max(peak, x); if (x > 0) busy++; }    // busiest slot, slots with any load
            System.out.printf("%-12s peak %3d retries in one 100 ms slot, spread over %3d slots, total %d%n", j ? "full jitter:" : "no jitter:", peak, busy, Arrays.stream(a).sum()); // the difference
        }                                                                       // end loop
    }                                                                           // end main
}                                                                               // end class
```

```text
no jitter:   peak 100 retries in one 100 ms slot, spread over   4 slots, total 400
full jitter: peak  20 retries in one 100 ms slot, spread over 101 slots, total 400
```

Same number of retries, but without jitter a recovering server is hit by every client at once, four times. Also cap the total: retries at several layers multiply (3 retries at each of 3 layers is up to 64 calls for one user request), so retry at one layer only, and use a retry budget.

A circuit breaker that trips after 3 failures in a row, waits 3 calls' worth of time, then lets one trial call through (half-open):

```java
public class Breaker {                                                          // a circuit breaker state machine
    public static void main(String[] args) {                                    // downstream health per call
        String health = "OOXXXXXXOOOO";                                         // O = payments answers, X = payments is down
        String state = "CLOSED"; int fails = 0, openUntil = -1, realDuringOutage = 0; // breaker state and a counter
        StringBuilder log = new StringBuilder();                                // what happened per call
        for (int i = 0; i < health.length(); i++) {                             // one call per tick
            if (state.equals("OPEN") && i >= openUntil) state = "HALF_OPEN";    // wait over: allow one trial call
            if (state.equals("OPEN")) { log.append(i).append(":fast-fail "); continue; } // no call, instant fallback
            boolean ok = health.charAt(i) == 'O';                               // make the real call
            if (!ok) realDuringOutage++;                                        // a call that hit the broken service
            if (ok) { fails = 0; state = "CLOSED"; log.append(i).append(":ok "); } // success closes the breaker
            else if (state.equals("HALF_OPEN") || ++fails >= 3) { state = "OPEN"; openUntil = i + 3; log.append(i).append(":fail->OPEN "); } // trip or re-trip
            else log.append(i).append(":fail ");                                // still closed, counting
        }                                                                       // end loop
        System.out.println(log.toString().trim());                              // the timeline
        System.out.println("calls that reached payments while it was down: " + realDuringOutage + " of 6"); // load spared
    }                                                                           // end main
}                                                                               // end class
```

```text
0:ok 1:ok 2:fail 3:fail 4:fail->OPEN 5:fast-fail 6:fast-fail 7:fail->OPEN 8:fast-fail 9:fast-fail 10:ok 11:ok
calls that reached payments while it was down: 4 of 6
```

The same breaker in Resilience4j configuration (real libraries use a failure-rate window rather than a simple count):

```yaml
resilience4j:
  circuitbreaker:
    instances:
      payments:
        slidingWindowSize: 20                    # look at the last 20 calls
        failureRateThreshold: 50                 # open when half of them failed
        waitDurationInOpenState: 30s             # fail fast for 30 s
        permittedNumberOfCallsInHalfOpenState: 3 # then try 3 calls
  retry:
    instances:
      payments:
        maxAttempts: 3                           # one call plus 2 retries
        waitDuration: 200ms                      # first backoff
        enableExponentialBackoff: true           # 200 ms, 400 ms, ...
        enableRandomizedWait: true               # jitter
```

## 9. RTO, RPO and disaster recovery strategies
> **In one line:** RTO is how long you may be down, RPO is how much recent data you may lose; the four AWS strategies (backup and restore, pilot light, warm standby, multi-site active/active) trade lower RTO and RPO for higher cost, so pick the cheapest one that meets each workload's targets, and test the restore.
>
> **Picture:** spare house keys: one at a friend's across town (backup and restore), a key under the mat (pilot light), a second furnished flat (warm standby), or living in two homes at once (active/active).

| Strategy | What runs in the recovery Region | Typical RTO | Typical RPO | Cost |
|---|---|---|---|---|
| Backup and restore | nothing; backups copied there | hours | hours (last backup) | lowest |
| Pilot light | data replicated, core infrastructure off or minimal | tens of minutes | minutes | low |
| Warm standby | a smaller full copy running | minutes | seconds to minutes | medium |
| Multi-site active/active | full capacity serving traffic | near zero | near zero | highest |

The RTO and RPO figures are typical ranges, not promises; your own tests decide what you really get. Choosing per workload (made-up monthly costs):

```java
import java.util.*;                                                             // List
public class DrPick {                                                           // cheapest DR strategy that meets the targets
    record Strategy(String name, int rtoMin, int rpoMin, int monthly) {}        // what a strategy achieves and costs
    record Workload(String name, int rtoMin, int rpoMin) {}                     // what the business needs
    public static void main(String[] args) {                                    // made-up numbers from DR tests
        List<Strategy> s = List.of(new Strategy("backup and restore", 480, 1440, 50), new Strategy("pilot light", 60, 15, 400), // cheapest first
            new Strategy("warm standby", 15, 1, 1500), new Strategy("active/active", 0, 0, 4000)); // the expensive end
        List<Workload> w = List.of(new Workload("internal wiki", 1440, 1440), new Workload("reporting", 240, 60), // relaxed targets
            new Workload("orders", 30, 5), new Workload("payments", 2, 0));     // strict targets
        for (Workload x : w) {                                                  // each workload
            Strategy pick = null;                                               // the chosen strategy
            for (Strategy y : s) if (y.rtoMin() <= x.rtoMin() && y.rpoMin() <= x.rpoMin()) { pick = y; break; } // first (cheapest) that meets both
            System.out.printf("%-13s RTO %4d min, RPO %4d min -> %s (%d per month)%n", x.name(), x.rtoMin(), x.rpoMin(), pick.name(), pick.monthly()); // the decision
        }                                                                       // end loop
    }                                                                           // end main
}                                                                               // end class
```

```text
internal wiki RTO 1440 min, RPO 1440 min -> backup and restore (50 per month)
reporting     RTO  240 min, RPO   60 min -> pilot light (400 per month)
orders        RTO   30 min, RPO    5 min -> warm standby (1500 per month)
payments      RTO    2 min, RPO    0 min -> active/active (4000 per month)
```

Two checks the program can't make: is the strategy worth it (if a Region outage would cost less than a year of warm standby, a cheaper plan may be right), and does the recovery actually work (an untested backup is a hope, not a plan). Run restore drills, keep backups in a separate account so a compromised production account can't delete them, and remember that replication copies mistakes too: a `DROP TABLE` reaches the replica in seconds, so point-in-time backups are still needed.

## 10. Running it: reviews, game days and incidents
> **In one line:** cost, security and reliability are habits, not one-off projects: a regular Well-Architected review, monthly cost reviews, game days that break things on purpose, blameless postmortems with tracked actions, and automation that keeps the guardrails in place.
>
> **Picture:** a fire drill: the building is safe not because of the extinguishers alone, but because everyone has practised the exit route.

| Habit | How often | Output |
|---|---|---|
| Cost review per team | monthly | top 5 cost changes explained, actions owned |
| Savings Plans and rightsizing check | quarterly | commitment adjusted, instances resized |
| Access review (unused roles, keys, permissions) | quarterly | policies shrunk, old keys deleted |
| Patch and image refresh | weekly to monthly | rebuilt images, no critical CVEs |
| Game day or chaos experiment (AWS Fault Injection Service, killing pods) | quarterly | proof that alarms, failover and runbooks work |
| Restore drill | quarterly | measured RTO and RPO |
| Postmortem after every significant incident | per incident | timeline, causes, actions with owners and dates |
| Well-Architected review | yearly or before big launches | list of high-risk issues to fix |

Commands for these reviews (not run here; they need an AWS account):

```bash
# not run: needs AWS credentials and touches a real account
aws ce get-cost-and-usage --time-period Start=2026-11-01,End=2026-12-01 --granularity MONTHLY --metrics UnblendedCost --group-by Type=TAG,Key=team   # spend per team
aws ec2 describe-security-groups --filters Name=ip-permission.cidr,Values=0.0.0.0/0 --query 'SecurityGroups[].GroupId'   # groups open to the internet
aws iam generate-service-last-accessed-details --arn arn:aws:iam::123456789012:role/orders-app   # start a last-accessed report for a role
aws secretsmanager rotate-secret --secret-id prod/orders/db   # rotate a secret now
aws backup list-backup-jobs --by-state FAILED   # backups that did not complete
```

The orders platform after Day 13: three AZs with autoscaling; on-demand for the spiky part, a Savings Plan for the baseline, Spot for CI runners and batch; dev environments off at night; every resource tagged and budgets alerting; SSO with MFA, roles everywhere, no access keys; secrets in Secrets Manager with rotation; KMS encryption by default; WAF in front, databases reachable only from the app's security group; timeouts, one retry layer with jitter, and breakers around payments; warm standby in a second Region for orders (DrPick), backups in a separate account; quarterly game days and restore drills.

## 11. Common mistakes
> **In one line:** money leaks through things left running, risk through keys and open doors, and outages through retries and untested recovery.
>
> **Picture:** leaving the lights on, the back door unlocked and the fire extinguisher unchecked, all in the same house.

| Mistake | What goes wrong | Do this instead |
|---|---|---|
| Non-prod running 24/7 | paying for 108 idle hours a week | schedules, scale to zero |
| Committing to peak usage | paying for idle commitment | commit to the baseline only, review quarterly |
| S3 traffic through a NAT gateway | per-GB NAT charges for internal traffic | a gateway endpoint for S3 |
| No tags or unactivated tags | nobody owns the bill | required tags, activated as cost allocation tags |
| Long-lived access keys in CI or laptops | leaked keys, account takeover | roles, OIDC, SSO |
| `*` actions on `*` resources | one bug or leak exposes everything | least privilege from last-accessed data |
| Secrets in Git, images or env files | leaks that live forever in history | Secrets Manager with rotation; scan in CI |
| Database or SSH open to 0.0.0.0/0 | scanned and attacked within hours | security group references, Session Manager |
| No timeouts on remote calls | thread pools fill up, cascading failure | timeouts on every call |
| Retries at every layer, no jitter | retry storms that keep the service down | one retry layer, backoff with jitter, budgets |
| Backups never restored | the backup is unusable when needed | quarterly restore drills with measured RTO and RPO |
| Backups in the same account | an attacker or mistake deletes them too | a separate backup account with locked vaults |

## 12. Every-corner checklist
> **In one line:** twelve questions to ask before calling a workload well-run.
>
> **Picture:** the landlord's yearly inspection list.

1. Is every resource tagged with team, service and environment, and are the tags activated for billing?
2. Do budgets alert on actual and forecasted spend, and is unit cost tracked?
3. Are non-production environments scheduled off outside working hours?
4. Is compute rightsized, with commitments covering only the steady baseline?
5. Is AWS-service traffic going through VPC endpoints rather than NAT?
6. Do people use SSO with MFA, and workloads use roles with no long-lived keys?
7. Are policies reviewed against last-accessed data and shrunk?
8. Are secrets in a secrets store with rotation, and is data encrypted at rest and in transit?
9. Are security groups free of internet-open admin and database ports, with GuardDuty and Security Hub on?
10. Does every remote call have a timeout, and do retries use backoff with jitter at one layer only?
11. Are RTO and RPO agreed per workload, with a DR strategy that meets them?
12. Are restores and failovers tested regularly, with backups in a separate account?

## 13. Interview questions with answers
> **In one line:** ten questions that keep coming up, each with a short, complete answer.
>
> **Picture:** flashcards in your pocket on the way to the interview.

1. **How would you cut a cloud bill quickly?** Find the top cost drivers by tag; stop idle and non-production resources outside hours; rightsize from metrics; fix data transfer (endpoints instead of NAT); set retention on logs and snapshots; then commit to the steady baseline.
2. **On-demand vs Savings Plans vs Spot?** On-demand for spiky or unknown load; Savings Plans for the steady baseline (1 or 3-year commitment per hour); Spot for interruptible work, with a two-minute notice.
3. **How do you attribute costs?** Required tags activated as cost allocation tags, Cost Explorer by tag, budgets per team, unit cost per business metric, and a rule for shared costs.
4. **What is least privilege and how do you get there?** Granting only the actions and resources needed; start narrow, use last-accessed data and Access Analyzer to remove unused permissions, and guard with SCPs.
5. **Why avoid access keys?** They are long-lived and leak through code, logs and laptops; roles give short-lived credentials that rotate automatically.
6. **What is envelope encryption?** Data is encrypted with a data key; the data key is encrypted by a KMS key and stored beside the data, so big data never goes to KMS and revoking the KMS key locks everything.
7. **Why backoff with jitter?** Fixed or purely exponential retries from many clients arrive together and overload a recovering service; random jitter spreads them out.
8. **What does a circuit breaker do?** After repeated failures it opens and fails fast for a while, then lets trial calls through (half-open) and closes when they succeed, protecting both caller and dependency.
9. **RTO vs RPO?** RTO is the maximum acceptable downtime; RPO is the maximum acceptable data loss, measured as time since the last recovery point.
10. **Name the four DR strategies.** Backup and restore, pilot light, warm standby, multi-site active/active, in order of rising cost and falling RTO and RPO.

## 14. Scenario-based questions
> **In one line:** real situations, each with the steps you'd take, in order.
>
> **Picture:** the platform team's notebook of "what we did last time".

1. **The monthly bill jumped 40% with no traffic growth.** Group Cost Explorer by service and tag, find the line that grew (often NAT data, logs or a forgotten cluster), check Cost Anomaly Detection, fix the source and add a budget alert.
2. **NAT gateway charges are the third-largest line.** Check what goes through it; add a gateway endpoint for S3 and DynamoDB and interface endpoints for other heavy AWS services; keep image pulls in-Region (ECR with an endpoint).
3. **Finance asks which team spends what.** Enforce tags in Terraform and CI, activate them as cost allocation tags, report by tag monthly, and agree how shared costs are split.
4. **An access key was pushed to a public repo.** Deactivate the key immediately, check CloudTrail for its use, remove what was created, rotate dependent secrets, then replace keys with roles and add secret scanning to CI.
5. **A security audit found a role with `AdministratorAccess` on the app.** Generate a policy from its CloudTrail activity, replace it with that narrow policy, test in staging, and add an SCP or review gate against admin roles for workloads.
6. **The database is reachable from the internet.** Remove the 0.0.0.0/0 rule, allow only the app's security group, move the database to private subnets, check logs for access, rotate its password.
7. **After a short payments outage, the service stayed down for 20 minutes.** A retry storm: many clients retrying without jitter at several layers. Retry at one layer with backoff and jitter, add a breaker and load shedding.
8. **Threads are exhausted whenever the shipping API is slow.** Missing timeouts and no bulkhead. Add connect and read timeouts, a bulkhead for that client, and a fallback.
9. **The business wants zero data loss for orders.** RPO zero needs synchronous replication (for example Multi-AZ inside a Region); across Regions, replication is usually asynchronous, so discuss the cost and a small non-zero RPO honestly.
10. **A restore drill took 9 hours, but the RTO is 4.** Find the slow step (data size, manual steps), automate the rebuild with IaC, use faster restore options or a pilot light, and repeat the drill.
11. **Someone ran `DELETE` without a `WHERE` on production.** Replicas copied it, so restore to a point in time just before into a new instance, copy back the rows, then limit write access and require reviewed changes.
12. **Spot nodes keep disappearing and pods restart.** Expected: use several instance types and AZs, handle the two-minute notice by draining, set PodDisruptionBudgets, and keep critical stateful pods on on-demand nodes.
13. **A team wants a Savings Plan covering all current usage.** Show the hourly usage: commit only to the floor used most of the hours; the peak stays on-demand.
14. **Leadership asks "are we well architected?"** Run a Well-Architected review per workload, list high-risk issues across cost, security and reliability, and track fixes like any other backlog.

## 15. Practice tasks
> **In one line:** short exercises to do with the programs above.
>
> **Picture:** practice scales before playing a piece.

1. In `NonProdSchedule`, run environments 10 hours on weekdays only. What is the saving percentage?
2. In `CommitMix`, change the discount to 50% (50 cents). What is the best commitment now, and why?
3. In the billing sandbox, tag the NAT line `platform`. What share is still untagged?
4. In `LeastPrivilege`, add `s3:DeleteObject` to the used list. Which high-risk actions remain?
5. In `SgAudit`, add `sg-rdp` with port 3389 open to the world. What verdict does it get?
6. In `RetryStorm`, use 8 retries instead of 4. Does the window still fit, and what happens to the peak?
7. In `Breaker`, make payments recover at call 9. How many fast-fails happen?
8. In `DrPick`, give orders an RPO of 30 minutes. Which strategy is chosen?
9. Then do the [Day 13 practice set](day-13-practice-problems.md).

## 16. Quick revision
> **In one line:** the whole day in ten lines.
>
> **Picture:** the sticky note on your monitor.

- Decide with numbers: downtime cost, acceptable data loss, sensitivity, budget.
- Biggest cost wins: turn idle things off, rightsize, endpoints instead of NAT, retention on logs and snapshots.
- On-demand for spikes, Savings Plans for the baseline only (1 or 3 years), Spot for interruptible work (two-minute notice).
- Tag everything, activate cost allocation tags, budgets on actual and forecast, unit cost.
- Identity first: SSO and MFA for people, roles for workloads, no long-lived keys, shrink to what's used.
- Secrets in a secrets store with rotation; KMS envelope encryption; TLS everywhere.
- Defence in depth: private subnets, security group references, WAF, scanned signed images, GuardDuty.
- Timeouts on every call; one retry layer with backoff and jitter; circuit breakers and bulkheads.
- RTO = downtime allowed, RPO = data loss allowed; backup and restore, pilot light, warm standby, active/active.
- Test it: restore drills, game days, blameless postmortems, Well-Architected reviews.

---

**Next:** [Day 13 practice set](day-13-practice-problems.md), then [Day 14: Deploying a Spring Boot service end to end](day-14-spring-boot-end-to-end.md).
