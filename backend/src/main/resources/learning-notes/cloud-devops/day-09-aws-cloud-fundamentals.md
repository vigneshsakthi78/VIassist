# Cloud and DevOps Day 9: Cloud Fundamentals with AWS

**Goal:** understand the AWS building blocks a Spring Boot service sits on: regions and Availability Zones, the shared responsibility model, IAM (who may do what), VPC networking (subnets, routes, security groups, network ACLs), EC2 compute and its pricing options, S3 object storage, RDS managed databases, and how they fit into a multi-AZ design. Nothing here talks to AWS, so every `aws` command is marked `# not run`; the rules are rebuilt as JDK 21 programs (policy evaluation, subnet planning, packet filtering, costs, replica reads, AZ capacity), and one sandbox session uses real shell arithmetic inside the learning folder. Prices in the examples are round, made-up numbers to practise the method; check the AWS pricing pages for real ones.

**Facts used today:** read on 2026-12-05 from official AWS documentation, no copies kept. VPC: subnet IPv4 blocks are between /28 and /16, and the first four and the last address of every subnet are reserved (network, VPC router, DNS, future use, broadcast). IAM: an explicit deny in any applicable policy overrides an allow; within one account, identity-based and resource-based policies are combined as a union; permission boundaries and SCPs intersect. Security groups are stateful (replies are allowed automatically); network ACLs are stateless and evaluated in order from the lowest rule number. S3: strong read-after-write consistency for PUT and DELETE of objects in all Regions; one PUT uploads up to 5 GB (larger objects use multipart upload); general purpose bucket names are unique across accounts within a partition, and a bucket's name and Region can't be changed. RDS: Multi-AZ with one standby replicates synchronously to another AZ; read replicas are updated asynchronously. EC2: a Spot interruption notice comes two minutes before the instance is stopped or terminated. Well-Architected: reviews cover operational excellence, security, reliability, performance efficiency, cost optimization and sustainability.

## 1. Regions, Availability Zones and why the cloud
> **In one line:** a Region is a geographic area (like `ap-south-1`, Mumbai) made of several Availability Zones, each one or more separate data centres with their own power and networking, so spreading copies across AZs survives a data-centre failure.
>
> **Picture:** a city (Region) with several hospitals in different districts (AZs): if one loses power, the others keep treating patients.

| Word | Meaning in one line | Example |
|---|---|---|
| Region | A geographic area with its own set of services and data | `ap-south-1` (Mumbai), `eu-west-1` (Ireland) |
| Availability Zone (AZ) | Isolated data centre(s) inside a Region, linked by fast private networking | `ap-south-1a`, `ap-south-1b` |
| Edge location | A point of presence near users for CDN and DNS | CloudFront, Route 53 |
| IaaS / PaaS / SaaS | You manage the OS / you manage the app / you just use it | EC2 / Elastic Beanstalk, RDS / a hosted email service |
| Managed service | AWS runs the servers, patching and failover | RDS, S3, SQS, Lambda |
| Account | The container for resources, billing and security limits | separate dev, staging and prod accounts |

Why teams move to the cloud: capacity in minutes instead of months, paying for use instead of buying for the peak, managed services that remove undifferentiated work (backups, patching, failover), and global reach. The catch: you still design for failure, and costs follow usage, good or bad.

**Choosing a Region:** latency to users, data-residency law, which services are available there, and price (it differs by Region).

How much do extra AZs buy? With independent failures, the service is down only when every copy is down:

```java
public class AzMath {                                                           // availability across AZs
    public static void main(String[] args) {                                    // one AZ is 99.5% available (an example)
        double a = 0.995;                                                       // each AZ's availability
        for (int n = 1; n <= 3; n++) {                                          // copies in 1, 2, 3 AZs
            double down = Math.pow(1 - a, n);                                   // all copies down at once
            double minutes = down * 365 * 24 * 60;                              // downtime per year
            System.out.printf("%d AZ: %.7f%% up, about %.2f minutes down per year%n", n, 100 * (1 - down), minutes); // result
        }                                                                       // end loop
        double series = 0.999 * 0.9995;                                         // app tier AND database both needed
        System.out.printf("app 99.9%% in series with database 99.95%%: %.3f%% up%n", 100 * series); // chains multiply
    }                                                                           // end main
}                                                                               // end class
```

```text
1 AZ: 99.5000000% up, about 2628.00 minutes down per year
2 AZ: 99.9975000% up, about 13.14 minutes down per year
3 AZ: 99.9999875% up, about 0.07 minutes down per year
app 99.9% in series with database 99.95%: 99.850% up
```

Parallel copies multiply the *unavailability* (tiny × tiny); components in series multiply the *availability*, so a chain is weaker than its weakest link. Real failures aren't fully independent (a bad deploy hits every AZ), which is why rollouts and canaries still matter.

## 2. The shared responsibility model
> **In one line:** AWS is responsible for security *of* the cloud (buildings, hardware, the virtualisation layer, managed-service internals); you are responsible for security *in* the cloud (your data, IAM, network rules, OS patches on EC2, encryption settings), and the more managed the service, the less you own.
>
> **Picture:** renting a flat: the landlord fixes the building and the locks on the front door; you decide who gets a key and you lock your own room.

| Layer | EC2 (IaaS) | RDS (managed DB) | S3 / Lambda (fully managed) |
|---|---|---|---|
| Physical data centre, hardware, network | AWS | AWS | AWS |
| Hypervisor, host OS | AWS | AWS | AWS |
| Guest OS patches | **You** | AWS | AWS |
| Database engine patches | **You** (if you install one) | AWS (in your maintenance window) | n/a |
| Network rules (security groups, NACLs) | **You** | **You** | **You** (bucket policies, function access) |
| IAM users, roles, policies | **You** | **You** | **You** |
| Data, encryption choices, backups policy | **You** | **You** (enable, retention) | **You** |
| Application code and its dependencies | **You** | **You** | **You** |

Most cloud breaches are on the customer side: public buckets, leaked access keys, wide-open security groups, unpatched instances. The model tells you exactly where to look.

## 3. IAM: who can do what
> **In one line:** IAM decides whether a principal (user, role, service) may perform an action on a resource; everything is denied by default, an Allow in a policy grants it, and an explicit Deny anywhere always wins.
>
> **Picture:** an office badge system: no badge opens nothing, your badge lists the doors you may open, and a "closed for repair" sign on a door beats any badge.

| Thing | What it is | Use it for |
|---|---|---|
| User | A long-term identity with passwords or access keys | Rarely; prefer SSO (IAM Identity Center) for people |
| Group | A set of users sharing policies | Attaching policies to people by job |
| Role | An identity with temporary credentials, assumed by someone or something trusted | EC2 instances, Lambda, EKS pods, CI via OIDC, cross-account access |
| Policy | JSON listing Effect, Action, Resource (and Condition) | Granting least privilege |
| Trust policy | Who may assume a role | "GitHub OIDC for repo X may assume `deploy-staging`" |
| STS | Issues temporary credentials | `AssumeRole`, `AssumeRoleWithWebIdentity` |

A policy that lets the orders service read its reports bucket, but never the `secret/` folder:

```json
{
  "Version": "2012-10-17",
  "Statement": [
    { "Effect": "Allow", "Action": "s3:ListBucket", "Resource": "arn:aws:s3:::orders-reports" },
    { "Effect": "Allow", "Action": "s3:GetObject", "Resource": "arn:aws:s3:::orders-reports/*" },
    { "Effect": "Deny", "Action": "s3:*", "Resource": "arn:aws:s3:::orders-reports/secret/*" }
  ]
}
```

The evaluation rule, rebuilt with `*` wildcards:

```java
import java.util.*;                                                             // lists
import java.util.regex.Pattern;                                                 // wildcard matching

public class IamEval {                                                          // simplified IAM policy evaluation
    record Stmt(String effect, String action, String resource) {}               // one policy statement

    static boolean matches(String pattern, String value) {                      // '*' matches any run of characters
        String regex = Arrays.stream(pattern.split("\\*", -1)).map(Pattern::quote).reduce((x, y) -> x + ".*" + y).orElse(""); // quote the rest
        return value.matches(regex);                                            // whole-string match
    }                                                                           // end matches

    static String decide(List<Stmt> policy, String action, String resource) {   // the three-step rule
        boolean allowed = false;                                                // default: implicit deny
        for (Stmt s : policy) {                                                 // every statement counts, order doesn't
            if (!matches(s.action(), action) || !matches(s.resource(), resource)) continue; // not about this request
            if (s.effect().equals("Deny")) return "DENY (explicit)";            // an explicit deny always wins
            allowed = true;                                                     // remember an allow
        }                                                                       // end statements
        return allowed ? "ALLOW" : "DENY (implicit, nothing allows it)";        // allow only if something allowed it
    }                                                                           // end decide

    public static void main(String[] args) {                                    // the policy above
        List<Stmt> p = List.of(new Stmt("Allow", "s3:ListBucket", "arn:aws:s3:::orders-reports"), // list the bucket
            new Stmt("Allow", "s3:GetObject", "arn:aws:s3:::orders-reports/*"), // read objects
            new Stmt("Deny", "s3:*", "arn:aws:s3:::orders-reports/secret/*"));  // never the secret folder
        String[][] reqs = {{"s3:GetObject", "arn:aws:s3:::orders-reports/2026/jan.csv"}, // a normal report
            {"s3:GetObject", "arn:aws:s3:::orders-reports/secret/keys.txt"},    // the protected folder
            {"s3:PutObject", "arn:aws:s3:::orders-reports/2026/feb.csv"},       // writing was never granted
            {"s3:ListBucket", "arn:aws:s3:::orders-reports"},                   // listing uses the bucket ARN
            {"s3:ListBucket", "arn:aws:s3:::orders-reports/*"}};                // wrong ARN shape for listing
        for (String[] r : reqs) System.out.printf("%-13s %-42s -> %s%n", r[0], r[1].substring(13), decide(p, r[0], r[1])); // decisions
    }                                                                           // end main
}                                                                               // end class
```

```text
s3:GetObject  orders-reports/2026/jan.csv                -> ALLOW
s3:GetObject  orders-reports/secret/keys.txt             -> DENY (explicit)
s3:PutObject  orders-reports/2026/feb.csv                -> DENY (implicit, nothing allows it)
s3:ListBucket orders-reports                             -> ALLOW
s3:ListBucket orders-reports/*                           -> DENY (implicit, nothing allows it)
```

Two classic traps show up: bucket-level actions (`ListBucket`) use the bucket ARN, object actions (`GetObject`, `PutObject`) use `bucket/*`; and adding more Allows can never undo a Deny. Real IAM also checks conditions, resource policies, permission boundaries, session policies and organization SCPs, but the order of thinking is the same: explicit deny, then any allow, else deny.

```bash
# not run: these talk to AWS
aws sts get-caller-identity                                 # which account and role am I right now?
aws iam simulate-principal-policy --policy-source-arn arn:aws:iam::111122223333:role/orders-app --action-names s3:GetObject --resource-arns arn:aws:s3:::orders-reports/secret/keys.txt  # ask IAM to evaluate a request
aws iam list-attached-role-policies --role-name orders-app  # what is attached to the role
aws sts assume-role --role-arn arn:aws:iam::111122223333:role/readonly --role-session-name vignesh  # temporary credentials for another role
```

IAM habits: no root account use after setup (MFA on it), people through SSO with roles, workloads through roles (never access keys in code or config), least privilege grown from real usage (IAM Access Analyzer can suggest policies from activity), and separate accounts for prod and non-prod.

## 4. VPC: your private network
> **In one line:** a VPC is your own address range in a Region, split into subnets per AZ; a route table decides where each subnet's traffic goes (an internet gateway makes a subnet public, a NAT gateway lets private subnets reach out), and security groups and network ACLs filter the packets.
>
> **Picture:** a gated housing estate: streets (subnets) in each district (AZ), signposts (route tables), one main gate to the city (internet gateway), a delivery hatch for residents to order out but not for strangers to walk in (NAT), a guard at each house door (security group) and checkpoints at each street entrance (NACL).

| Piece | What it does | Typical setting |
|---|---|---|
| VPC CIDR | The whole address range | `10.0.0.0/16` (65,536 addresses) |
| Public subnet | Route `0.0.0.0/0` to an internet gateway | load balancers, NAT gateways, bastion (or none: use SSM) |
| Private subnet | No direct route in from the internet; outbound via NAT | app servers, EKS nodes |
| Data subnet | Private, often no internet route at all | RDS, ElastiCache |
| Internet gateway | Two-way connection to the internet for public IPs | one per VPC |
| NAT gateway | Outbound-only internet for private subnets | one per AZ for resilience |
| VPC endpoint | Private path to AWS services without the internet | S3 gateway endpoint, ECR, Secrets Manager |
| Security group | Stateful allow-list on an instance or ENI | ALB allows 443 from anywhere; app allows 8080 from the ALB's group |
| Network ACL | Stateless, ordered allow and deny rules on a subnet | defaults allow all; use for coarse blocks |

Every subnet loses 5 addresses (network, router, DNS, reserved, broadcast). This sandbox session prints usable addresses per size with real shell arithmetic:

```bash
# sandbox: subnet sizes with shell arithmetic
for p in 16 20 24 26 28; do                                 # common prefix lengths (/28 is the smallest allowed)
  total=$(( 1 << (32 - p) ))                                # addresses in the block
  echo "/$p total $total usable $(( total - 5 ))"           # AWS keeps 5 in every subnet
done                                                        # end loop
```

```text
/16 total 65536 usable 65531
/20 total 4096 usable 4091
/24 total 256 usable 251
/26 total 64 usable 59
/28 total 16 usable 11
```

A plan for three AZs: small public subnets (only load balancers and NAT live there), big private subnets (pods and instances use many addresses, especially on EKS where each pod gets a VPC IP), small data subnets. The allocator below lays blocks out in order, each aligned to its own size:

```java
public class SubnetPlan {                                                       // carve a /16 into aligned subnets
    static String ip(long v) {                                                  // number -> dotted address
        return (v >> 24 & 255) + "." + (v >> 16 & 255) + "." + (v >> 8 & 255) + "." + (v & 255); // four octets
    }                                                                           // end ip

    public static void main(String[] args) {                                    // 10.0.0.0/16 across three AZs
        long base = 10L << 24, next = 0;                                        // VPC start, offset of the next free address
        String[][] plan = {{"public", "24"}, {"private", "20"}, {"data", "24"}}; // tiers and prefix lengths
        long used = 0;                                                          // addresses allocated
        for (String[] tier : plan) {                                            // each tier
            for (char az : new char[]{'a', 'b', 'c'}) {                         // one subnet per AZ
                int prefix = Integer.parseInt(tier[1]); long size = 1L << (32 - prefix); // block size
                next = (next + size - 1) / size * size;                         // align to the block size
                System.out.printf("%-8s %c  %s/%d  usable %d%n", tier[0], az, ip(base + next), prefix, size - 5); // the subnet
                next += size; used += size;                                     // move on
            }                                                                   // end AZs
        }                                                                       // end tiers
        System.out.printf("allocated %d of 65536 addresses, %d left for later%n", used, 65536 - used); // room to grow
    }                                                                           // end main
}                                                                               // end class
```

```text
public   a  10.0.0.0/24  usable 251
public   b  10.0.1.0/24  usable 251
public   c  10.0.2.0/24  usable 251
private  a  10.0.16.0/20  usable 4091
private  b  10.0.32.0/20  usable 4091
private  c  10.0.48.0/20  usable 4091
data     a  10.0.64.0/24  usable 251
data     b  10.0.65.0/24  usable 251
data     c  10.0.66.0/24  usable 251
allocated 13824 of 65536 addresses, 51712 left for later
```

Leave room: you can't resize a subnet later, and new tiers (another cluster, a cache) will need space. Plan the CIDR so it never overlaps your office network or other VPCs you may peer with.

**Security groups vs network ACLs.** A security group is a stateful allow-list: allow port 443 in, and the reply goes out automatically. A network ACL is stateless with numbered rules, lowest first, first match wins, and an implicit deny at the end (`*`); the reply is a separate packet to the client's ephemeral port (1024 to 65535) that needs its own outbound rule:

```java
import java.util.*;                                                             // lists

public class NetFilter {                                                        // network ACL vs security group
    record Rule(int num, int lo, int hi, String cidr, boolean allow) {}         // numbered NACL rule on a port range

    static long ip(String s) {                                                  // dotted address -> number
        long v = 0; for (String p : s.split("\\.")) v = v * 256 + Integer.parseInt(p); return v; // four octets
    }                                                                           // end ip

    static boolean inCidr(String addr, String cidr) {                           // is addr inside cidr?
        String[] c = cidr.split("/"); int bits = Integer.parseInt(c[1]);        // network and prefix length
        long mask = bits == 0 ? 0 : (0xFFFFFFFFL << (32 - bits)) & 0xFFFFFFFFL; // network mask
        return (ip(addr) & mask) == (ip(c[0]) & mask);                          // same network?
    }                                                                           // end inCidr

    static String nacl(List<Rule> rules, String peer, int port) {               // first matching rule, lowest number first
        List<Rule> sorted = new ArrayList<>(rules); sorted.sort(Comparator.comparingInt(Rule::num)); // order by number
        for (Rule r : sorted) if (port >= r.lo() && port <= r.hi() && inCidr(peer, r.cidr())) // does it match?
            return "rule " + r.num() + (r.allow() ? " ALLOW" : " DENY");        // first match decides
        return "rule * DENY";                                                   // implicit deny at the end
    }                                                                           // end nacl

    public static void main(String[] args) {                                    // a client calls the load balancer on 443
        List<Rule> in = List.of(new Rule(100, 443, 443, "0.0.0.0/0", true));    // inbound HTTPS from anywhere
        List<Rule> badOut = List.of(new Rule(100, 443, 443, "0.0.0.0/0", true)); // outbound only to port 443
        List<Rule> goodOut = List.of(new Rule(100, 1024, 65535, "0.0.0.0/0", true)); // outbound to ephemeral ports
        System.out.println("request in        : NACL " + nacl(in, "203.0.113.7", 443) + ", security group allows 443 -> reaches the app"); // inbound
        System.out.println("reply out, bad    : NACL " + nacl(badOut, "203.0.113.7", 50123) + " -> client times out"); // reply to port 50123
        System.out.println("reply out, fixed  : NACL " + nacl(goodOut, "203.0.113.7", 50123) + " -> client gets the reply"); // fixed
        List<Rule> block90 = List.of(new Rule(90, 0, 65535, "198.51.100.0/24", false), new Rule(100, 443, 443, "0.0.0.0/0", true)); // block before allow
        List<Rule> block110 = List.of(new Rule(110, 0, 65535, "198.51.100.0/24", false), new Rule(100, 443, 443, "0.0.0.0/0", true)); // block after allow
        System.out.println("bad actor, deny 90 : NACL " + nacl(block90, "198.51.100.9", 443)); // blocked
        System.out.println("bad actor, deny 110: NACL " + nacl(block110, "198.51.100.9", 443) + " (rule 110 is never reached)"); // not blocked
    }                                                                           // end main
}                                                                               // end class
```

```text
request in        : NACL rule 100 ALLOW, security group allows 443 -> reaches the app
reply out, bad    : NACL rule * DENY -> client times out
reply out, fixed  : NACL rule 100 ALLOW -> client gets the reply
bad actor, deny 90 : NACL rule 90 DENY
bad actor, deny 110: NACL rule 100 ALLOW (rule 110 is never reached)
```

With a security group, the reply needs no rule at all because the group remembers the connection. That's why most teams leave NACLs at their allow-all default and do the real work in security groups, referencing groups instead of IP ranges (`app-sg` allows 8080 from `alb-sg`; `db-sg` allows 5432 from `app-sg`).

## 5. EC2: virtual servers and how you pay
> **In one line:** an EC2 instance is a virtual machine of a chosen type (family, generation, size) started from an AMI, with network disks (EBS) that outlive it; you pay On-Demand by the second, commit for one or three years (Savings Plans, Reserved Instances) for a discount, or use spare capacity (Spot) cheaply but with a two-minute interruption notice.
>
> **Picture:** cars: hire by the hour (On-Demand), lease for three years (Savings Plans), or take a standby seat that's cheap but can be called back (Spot).

| Item | Meaning | Example |
|---|---|---|
| Instance type | Family + generation + options + size | `m7g.large`: general purpose, 7th gen, Graviton (ARM), 2 vCPU, 8 GiB |
| Families | General (m, t), compute (c), memory (r), GPU (g, p) | Spring Boot APIs: m or c; caches: r |
| Burstable (t) | Baseline CPU with credits for bursts | fine for low-traffic tools, risky under steady load |
| AMI | The machine image the instance boots from | Amazon Linux 2023, your golden image |
| EBS | Network block storage in one AZ, persists after stop | gp3 volume for the root disk |
| Instance store | Local disk, lost on stop or termination | scratch space only |
| User data | A script run at first boot | install the agent, fetch config |
| Auto Scaling group | Keeps N healthy instances across AZs, replaces failed ones | min 3, max 12, behind an ALB |

The cost method, with made-up round prices (an instance at 0.10 per hour On-Demand, a commitment at 35% off, Spot at 70% off, which varies in real life):

```java
public class CostMix {                                                          // monthly compute cost for different mixes
    static double month(int committed, int onDemand, int spot) {                // instances of each kind, all month
        double hourly = 0.10, hours = 730;                                      // example price, hours per month
        return hours * hourly * (committed * 0.65 + onDemand * 1.0 + spot * 0.30); // discounts applied per kind
    }                                                                           // end month

    public static void main(String[] args) {                                    // 10 instances on average
        System.out.printf("all On-Demand            : %.0f per month%n", month(0, 10, 0)); // simplest
        System.out.printf("6 committed + 4 On-Demand: %.0f per month%n", month(6, 4, 0)); // commit the steady base
        System.out.printf("6 committed + 4 Spot     : %.0f per month%n", month(6, 0, 4)); // bursts on Spot
    }                                                                           // end main
}                                                                               // end class
```

```text
all On-Demand            : 730 per month
6 committed + 4 On-Demand: 577 per month
6 committed + 4 Spot     : 372 per month
```

Commit to the steady baseline you are sure of, run peaks On-Demand, and use Spot only for work that tolerates interruption (stateless web replicas behind a load balancer with capacity elsewhere, batch jobs, CI runners). A Spring Boot API replica on Spot must shut down gracefully within the two-minute notice.

## 6. S3: object storage
> **In one line:** S3 stores objects (files plus metadata) under keys in buckets, with strong read-after-write consistency, storage classes that trade access cost for storage cost, lifecycle rules that move or delete objects by age, and access controlled by IAM, bucket policies and Block Public Access.
>
> **Picture:** a huge, very reliable left-luggage office: every bag gets a ticket (key), frequently collected bags stay at the front, old ones go to the basement, and nobody gets a bag without the right ticket.

| Concept | Meaning | Example |
|---|---|---|
| Bucket | A named container in one Region; name unique in the partition, fixed forever | `orders-reports-prod-111122223333` |
| Key | The object's full name; "folders" are just prefixes | `2026/12/05/report.csv` |
| Object size | One PUT up to 5 GB; bigger uploads use multipart | the SDK's transfer manager does it for you |
| Consistency | A read after a successful PUT or DELETE sees it | no "eventually visible" surprises for objects |
| Versioning | Keeps old versions; deletes become delete markers | undo accidental overwrites |
| Lifecycle rules | Transition or expire objects by age or prefix | logs to cheaper classes after 30 days, delete after a year |
| Presigned URL | A time-limited link signed with your credentials | let a browser download one invoice for 10 minutes |
| Block Public Access | Account and bucket switches that override public grants | keep on unless the bucket is a deliberate public website |

| Storage class | Good for | Trade-off |
|---|---|---|
| S3 Standard | Frequently read data | highest storage price, no retrieval fee |
| S3 Intelligent-Tiering | Unknown or changing access patterns | small monitoring fee per object |
| S3 Standard-IA, One Zone-IA | Read rarely but needed fast | retrieval fees and a minimum storage duration; One Zone keeps one AZ |
| S3 Glacier Instant, Flexible, Deep Archive | Archives | cheapest storage; slower or pricier retrieval |
| S3 Express One Zone | Very low-latency hot data in one AZ | single AZ, directory buckets |

A log bucket gets 100 GB a day; the rule moves logs to Standard-IA after 30 days, to Glacier Flexible Retrieval after 90 and deletes them after 365. With made-up round prices per GB-month (0.025, 0.0125, 0.004), the steady state looks like this:

```java
public class LogTiers {                                                         // steady-state storage per class
    public static void main(String[] args) {                                    // 100 GB of logs per day
        int perDay = 100;                                                       // GB written daily
        int[][] tiers = {{0, 30}, {30, 90}, {90, 365}};                         // age ranges in days per class
        String[] names = {"Standard", "Standard-IA", "Glacier Flexible"};       // class names
        double[] price = {0.025, 0.0125, 0.004};                                // example price per GB-month
        double total = 0;                                                       // monthly bill
        for (int i = 0; i < 3; i++) {                                           // each class
            int gb = (tiers[i][1] - tiers[i][0]) * perDay;                      // days spent there x daily volume
            double cost = gb * price[i]; total += cost;                         // monthly cost of that class
            System.out.printf("%-17s %6d GB  %7.2f per month%n", names[i], gb, cost); // one line
        }                                                                       // end classes
        System.out.printf("with lifecycle    %6d GB  %7.2f per month%n", 365 * perDay, total); // sum
        System.out.printf("all in Standard   %6d GB  %7.2f per month%n", 365 * perDay, 365 * perDay * price[0]); // no rules
    }                                                                           // end main
}                                                                               // end class
```

```text
Standard            3000 GB    75.00 per month
Standard-IA         6000 GB    75.00 per month
Glacier Flexible   27500 GB   110.00 per month
with lifecycle     36500 GB   260.00 per month
all in Standard    36500 GB   912.50 per month
```

The lifecycle rule cuts this bill by about 70% with no code change. Check the access pattern first: if people read 60-day-old logs every day, retrieval fees on IA can cost more than they save.

```bash
# not run: these talk to AWS
aws s3 cp target/report.csv s3://orders-reports-prod-111122223333/2026/12/05/  # upload a file
aws s3 ls s3://orders-reports-prod-111122223333/2026/12/ --recursive  # list keys under a prefix
aws s3 presign s3://orders-reports-prod-111122223333/2026/12/05/report.csv --expires-in 600  # a 10-minute download link
aws s3api put-bucket-versioning --bucket orders-reports-prod-111122223333 --versioning-configuration Status=Enabled  # keep old versions
aws s3api get-public-access-block --bucket orders-reports-prod-111122223333  # confirm public access is blocked
```

## 7. RDS: managed relational databases
> **In one line:** RDS runs PostgreSQL, MySQL and others for you (patching, backups, failover); Multi-AZ keeps a synchronous standby in another AZ for automatic failover, while read replicas copy asynchronously to spread read load and can lag behind.
>
> **Picture:** a head chef with a sous-chef shadowing every move in another kitchen (Multi-AZ standby, ready to take over), and trainees who copy the recipes a little later to serve simple orders (read replicas).

| Feature | Multi-AZ standby | Read replica |
|---|---|---|
| Replication | Synchronous | Asynchronous (can lag) |
| Purpose | High availability, automatic failover | Scaling reads, reporting, cross-Region copies |
| Serves traffic? | No (single-standby deployments) | Yes, read-only |
| On primary failure | Endpoint DNS moves to the standby automatically | Can be promoted by hand (or by automation) |
| Data loss on failover | None of the committed data | Whatever hadn't replicated yet |

Other RDS jobs it does for you: automated backups with point-in-time restore, snapshots, minor version patching in a maintenance window, storage autoscaling, encryption at rest with KMS, and Performance Insights. You still own schema design, indexes, slow queries, connection pool sizing and the security group that lets only the app in.

Reading from a lagging replica breaks "read your own writes". A user changes their name and the next page reads a replica:

```java
public class ReplicaRead {                                                      // stale reads from an async replica
    static String nameAt(int t, int writeAt, int lag) {                         // replica's view at time t (ms)
        return t >= writeAt + lag ? "Asha K" : "Asha";                          // the update arrives after the lag
    }                                                                           // end nameAt

    public static void main(String[] args) {                                    // write at t=0, replica lag 2000 ms
        int writeAt = 0, lag = 2000, sticky = 5000;                             // times in ms; sticky = read-primary window
        for (int t : new int[]{300, 1500, 2500}) {                              // the user's next page loads
            String replica = nameAt(t, writeAt, lag);                           // all reads from the replica
            String smart = t - writeAt < sticky ? "Asha K" : nameAt(t, writeAt, lag); // own recent write -> primary
            System.out.printf("t=%4d ms  replica-only: %-7s  read-your-writes: %s%n", t, replica, smart); // compare
        }                                                                       // end loads
    }                                                                           // end main
}                                                                               // end class
```

```text
t= 300 ms  replica-only: Asha     read-your-writes: Asha K
t=1500 ms  replica-only: Asha     read-your-writes: Asha K
t=2500 ms  replica-only: Asha K   read-your-writes: Asha K
```

Fixes: send a user's reads to the primary for a short window after their own write (as above), route only reports and listings to replicas, or check replica lag (`ReplicaLag` metric) and skip a replica that's behind. Multi-AZ doesn't have this problem because the standby serves nothing.

## 8. A multi-AZ design for a Spring Boot service
> **In one line:** put the load balancer in public subnets of three AZs, run the app in private subnets of all three with enough capacity to lose one AZ, use RDS Multi-AZ in data subnets, keep files in S3, and let nothing reach the app except through the load balancer.
>
> **Picture:** a restaurant chain with three kitchens in different districts: one phone number takes every order, any two kitchens can handle the evening rush, and the recipe book is kept in a bank vault.

| Tier | Where | Settings |
|---|---|---|
| DNS and TLS | Route 53, ACM certificate | alias record to the ALB |
| Load balancer | ALB in 3 public subnets | HTTPS 443, health check `/actuator/health/readiness` |
| App | ASG or EKS nodes in 3 private subnets | spread evenly; survive the loss of one AZ |
| Outbound | NAT gateway per AZ, VPC endpoints for S3 and ECR | no internet route needed for AWS calls |
| Database | RDS PostgreSQL Multi-AZ in data subnets | only `app-sg` may connect on 5432 |
| Files | S3 bucket with versioning and Block Public Access | app reads with its role |
| Secrets | Secrets Manager or SSM Parameter Store | fetched at startup with the app's role |

How many instances survive an AZ loss? If the service needs 12 instances at peak, the remaining AZs must carry all 12:

```java
public class AzCapacity {                                                       // N+1 across Availability Zones
    public static void main(String[] args) {                                    // peak needs 12 instances
        int need = 12;                                                          // capacity required with one AZ gone
        for (int azs = 2; azs <= 4; azs++) {                                    // how many AZs we spread over
            int perAz = (need + azs - 2) / (azs - 1);                           // ceil(need / (azs - 1))
            int total = perAz * azs;                                            // instances always running
            System.out.printf("%d AZs: %d per AZ, %d total, %d%% extra%n", azs, perAz, total, (total - need) * 100 / need); // cost of resilience
        }                                                                       // end loop
    }                                                                           // end main
}                                                                               // end class
```

```text
2 AZs: 12 per AZ, 24 total, 100% extra
3 AZs: 6 per AZ, 18 total, 50% extra
4 AZs: 4 per AZ, 16 total, 33% extra
```

Three AZs is the usual sweet spot: half the overhead of two, and most Regions offer at least three. An Auto Scaling group can also replace lost capacity in minutes, so some teams run less spare and accept a short slowdown while new instances start.

## 9. Spring Boot on AWS: credentials and configuration
> **In one line:** the app gets AWS access from a role attached to where it runs (instance profile, ECS task role, EKS Pod Identity or IRSA), found automatically by the SDK's default credentials chain, and reads secrets from Secrets Manager or Parameter Store; no access keys in code, images or environment files.
>
> **Picture:** a hotel key card issued at the front desk each morning, instead of a master key copied and handed around.

| Where it runs | How it gets credentials |
|---|---|
| EC2 | Instance profile (a role) through the instance metadata service |
| ECS / Fargate | Task role, via container credentials |
| EKS | Pod Identity or IRSA (a service account mapped to a role, web-identity token) |
| Lambda | Execution role |
| A developer laptop | `aws sso login`, then the profile's temporary credentials |
| CI (GitHub Actions) | OIDC to `AssumeRoleWithWebIdentity` (Day 8) |

The AWS SDK for Java 2's `DefaultCredentialsProvider` tries these sources in a fixed order (system properties, environment variables, the web-identity token, profile files, container credentials, then the instance profile), so the same code works on a laptop and in production:

```java
// not run here: needs the AWS SDK for Java 2 (software.amazon.awssdk:s3) and AWS access
S3Client s3 = S3Client.builder()                                                // the default chain finds the role
        .region(Region.AP_SOUTH_1)                                              // pin the Region explicitly
        .build();                                                               // no keys in code
s3.getObject(GetObjectRequest.builder().bucket("orders-reports-prod-111122223333").key("2026/12/05/report.csv").build(), Path.of("/tmp/report.csv")); // download with the role's rights
```

```yaml
# application-prod.yml: values come from the environment, filled from Secrets Manager at deploy time
spring:
  datasource:
    url: jdbc:postgresql://${DB_HOST}:5432/orders
    username: ${DB_USER}
    password: ${DB_PASSWORD}
  hikari:
    maximum-pool-size: 10
```

```bash
# not run: these talk to AWS
aws secretsmanager get-secret-value --secret-id orders/prod/db --query SecretString --output text  # read the secret (only the app role should be able to)
aws ssm get-parameter --name /orders/prod/feature-flags --with-decryption  # a config value from Parameter Store
aws rds describe-db-instances --db-instance-identifier orders-prod --query 'DBInstances[0].MultiAZ'  # confirm Multi-AZ is on
```

Database failover moves the RDS endpoint's DNS name to the standby, so keep the JVM's DNS cache short (`networkaddress.cache.ttl`, for example 30 s) and let the connection pool validate and replace broken connections.

## 10. Architecture principles and the wider map
> **In one line:** the Well-Architected Framework reviews a design under six pillars (operational excellence, security, reliability, performance efficiency, cost optimization, sustainability); separate accounts, global edge services and managed building blocks do much of the heavy lifting.
>
> **Picture:** a building inspector's checklist with six headings, used before the building opens and again every year.

| Pillar | Ask yourself | Day 9 example |
|---|---|---|
| Operational excellence | Can we deploy, observe and fix it routinely? | pipelines, runbooks, dashboards (Days 8 and 12) |
| Security | Least privilege, encryption, traceability? | roles not keys, private subnets, CloudTrail on |
| Reliability | Does it survive failures and recover? | three AZs, Multi-AZ RDS, backups tested |
| Performance efficiency | Right resource types, measured? | Graviton instances, caching, load tests |
| Cost optimization | Paying only for what creates value? | commitments for the base, lifecycle rules, rightsizing |
| Sustainability | Using no more than needed? | autoscaling down at night, efficient instance types |

The wider map you'll meet next: Route 53 (DNS and health-checked routing), CloudFront (CDN at edge locations), ACM (free TLS certificates for AWS endpoints), CloudWatch (metrics, logs, alarms), CloudTrail (an audit log of API calls), KMS (encryption keys), AWS Organizations (many accounts with guardrail SCPs), and the serverless and messaging services of Day 10.

## 11. Common mistakes
> **In one line:** most AWS trouble comes from wide-open access, long-lived keys, single-AZ designs, misunderstood network rules and bills nobody watches.
>
> **Picture:** a house with a strong front door, the back window open and the spare key under the mat.

| Mistake | What goes wrong | Do this instead |
|---|---|---|
| Using the root account day to day | one leaked password owns everything | MFA on root, lock it away, use SSO roles |
| Access keys in code, images or `.env` files | keys leak through Git or image layers | roles for workloads, SSO for people, OIDC for CI |
| `"Action": "*"` and `"Resource": "*"` policies | one bug or breach reaches everything | least privilege, start narrow, use Access Analyzer |
| A public S3 bucket "just for a moment" | data exposure | Block Public Access on; presigned URLs or CloudFront |
| Everything in one AZ | one data-centre failure takes you down | spread over three AZs, Multi-AZ RDS |
| Databases in public subnets | attackable from the internet | data subnets, security group from `app-sg` only |
| Security groups open to `0.0.0.0/0` on SSH or DB ports | brute force and exploits | no SSH (use Session Manager), reference groups |
| Stateless NACL rules without ephemeral ports | replies dropped, timeouts | leave NACLs default or allow 1024 to 65535 outbound |
| Subnets too small or overlapping CIDRs | can't grow or peer later | plan a roomy, unique CIDR per VPC |
| Reading your own writes from a read replica | users see old data | primary for a window after their write |
| Spot for a single-instance stateful service | interruption is an outage | Spot for stateless, replaceable work only |
| No budget alerts | surprise bills | AWS Budgets with alerts, tags per team and service |

## 12. Every-corner checklist
> **In one line:** twelve questions before an AWS setup goes live.
>
> **Picture:** the pilot's walk-around before take-off.

1. Is the Region chosen for users, data law, services and price?
2. Is the root account protected with MFA and unused?
3. Do people use SSO roles, workloads use roles, and CI use OIDC, with no access keys anywhere?
4. Are IAM policies least privilege, with explicit denies only where needed?
5. Does the VPC have a roomy, non-overlapping CIDR with public, private and data subnets in three AZs?
6. Do security groups reference each other (ALB to app to DB) instead of wide IP ranges?
7. Do private subnets reach AWS services through VPC endpoints, and the internet through a NAT per AZ?
8. Can the app lose one AZ and still carry peak load?
9. Is RDS Multi-AZ, with backups and a tested restore?
10. Are S3 buckets private, versioned where needed, with lifecycle rules?
11. Is CloudTrail on, with alarms on root use and IAM changes?
12. Are budgets, tags and a cost review in place?

## 13. Interview questions with answers
> **In one line:** ten questions that keep coming up, each with a short, complete answer.
>
> **Picture:** flashcards in your pocket on the way to the interview.

1. **Region vs Availability Zone?** A Region is a geographic area; AZs are isolated data centres inside it with separate power and networking, linked by low-latency links. Spread across AZs for availability, across Regions for disaster recovery or latency.
2. **What is the shared responsibility model?** AWS secures the cloud itself (facilities, hardware, hypervisor, managed-service internals); you secure what you put in it (data, IAM, network rules, OS patches on EC2, configuration).
3. **How does IAM decide a request?** Everything is denied by default; an explicit Deny in any applicable policy wins; otherwise an Allow grants it. Boundaries and SCPs limit what can be allowed.
4. **User vs role?** A user has long-term credentials; a role is assumed and gives temporary credentials through STS. Workloads and CI should use roles.
5. **Public vs private subnet?** A public subnet's route table sends `0.0.0.0/0` to an internet gateway; a private one doesn't (outbound goes through a NAT gateway, if at all).
6. **Security group vs network ACL?** Security groups are stateful allow-lists on interfaces; NACLs are stateless, ordered allow and deny rules on subnets, so replies need explicit rules.
7. **Why are 5 addresses missing from every subnet?** AWS reserves the network address, the VPC router, the DNS server, one for future use, and the broadcast address.
8. **EC2 pricing options?** On-Demand (no commitment), Savings Plans or Reserved Instances (1 or 3 year commitment for a discount), Spot (spare capacity, much cheaper, interruptible with a two-minute notice).
9. **RDS Multi-AZ vs read replica?** Multi-AZ keeps a synchronous standby for automatic failover; read replicas copy asynchronously for read scaling and may lag.
10. **How should a Spring Boot app on AWS get credentials?** From the role attached to its compute (instance profile, task role, Pod Identity or IRSA) through the SDK's default chain; secrets from Secrets Manager or Parameter Store.

## 14. Scenario-based questions
> **In one line:** real situations, each with the steps you'd take, in order.
>
> **Picture:** the on-call engineer's notebook of "what I did last time".

1. **An access key was pushed to a public GitHub repository.** Deactivate and delete it at once, check CloudTrail for what it did, remove any resources it created, rotate related secrets, then replace keys with roles or SSO and add secret scanning.
2. **The app gets `AccessDenied` on `s3:ListBucket` although the policy allows `orders-reports/*`.** ListBucket is a bucket action; it needs the bucket ARN `arn:aws:s3:::orders-reports`. Add that resource (or use the policy simulator to see which statement is missing).
3. **An app in a private subnet can't download from the internet.** Check the route table has `0.0.0.0/0` to a NAT gateway in a public subnet, the NAT's subnet routes to the internet gateway, and security groups and NACLs allow outbound and return traffic.
4. **Clients time out on HTTPS although the security group allows 443.** Check the network ACLs: outbound replies to ephemeral ports 1024 to 65535 must be allowed (NACLs are stateless), and the ALB's subnets must be public.
5. **One AZ had an outage and the service went down.** All instances or the database were in that AZ. Spread the Auto Scaling group across three AZs with capacity to lose one, and turn on RDS Multi-AZ.
6. **A user updates their profile and still sees the old one.** Reads go to a lagging read replica. Route their reads to the primary for a short window, or read critical data from the primary.
7. **The EKS cluster runs out of IP addresses.** Pods take VPC addresses and the private subnets are too small. Add larger subnets (or a secondary CIDR) and plan /19 or /20 private subnets next time.
8. **An S3 bucket of customer exports was found public.** Turn on Block Public Access for the bucket and account, check access logs and CloudTrail for downloads, notify per policy, and serve exports through short presigned URLs instead.
9. **The monthly bill doubled.** Use Cost Explorer by service and tag: common culprits are NAT data processing (add VPC endpoints for S3 and ECR), idle instances, unattached EBS volumes, old snapshots and logs without retention.
10. **The database failed over and the app kept erroring for 10 minutes.** The JVM cached the old IP and the pool kept dead connections. Lower the DNS cache TTL, enable connection validation, and test failover regularly with a reboot-with-failover.
11. **The team wants SSH access to production instances.** Use Systems Manager Session Manager (no open port 22, logged sessions, IAM-controlled) and immutable instances replaced by deploys instead of hand-fixed.
12. **Spot instances keep getting interrupted and requests fail.** Diversify instance types and AZs, keep On-Demand or committed capacity for the base, handle the two-minute notice with graceful shutdown, and drain from the load balancer.
13. **Developers share one AWS account for dev and prod.** Move to AWS Organizations with separate accounts per environment, SSO roles per account and SCP guardrails; prod access becomes rare and audited.
14. **Compliance requires customer data to stay in India.** Choose an Indian Region (for example `ap-south-1`), restrict other Regions with an SCP, check where backups, replicas and logs go, and document it.

## 15. Practice tasks
> **In one line:** short exercises to do with the programs above.
>
> **Picture:** practice scales before playing a piece.

1. In `AzMath`, use 99.9% per AZ. How many minutes a year are lost with one, two and three AZs?
2. In `IamEval`, add a statement that allows `s3:PutObject` on `orders-reports/uploads/*`. Which requests change?
3. In `SubnetPlan`, make the private subnets /19. Where does the data tier start now?
4. In `NetFilter`, add an outbound NACL that allows 1024 to 65535 only to `10.0.0.0/16`. Does an internet client get its reply?
5. In `AzCapacity`, find the total for a peak of 30 instances over 3 AZs.
6. In `ReplicaRead`, set the lag to 6,000 ms. Is a 5,000 ms read-the-primary window enough?
7. Then do the [Day 9 practice set](day-09-practice-problems.md).

## 16. Quick revision
> **In one line:** the whole day in ten lines.
>
> **Picture:** the sticky note on your monitor.

- Region = geographic area; AZ = isolated data centre(s) in it; spread over three AZs.
- Parallel copies multiply unavailability; components in series multiply availability.
- AWS secures the cloud; you secure what's in it (IAM, data, network rules, EC2 OS).
- IAM: default deny, explicit Deny wins, then Allow; roles with temporary credentials over keys.
- VPC: public subnet routes to an internet gateway; private uses NAT; 5 addresses reserved per subnet; /16 to /28.
- Security groups stateful allow-lists; NACLs stateless, ordered, need ephemeral-port rules.
- EC2: On-Demand, commitments for the base, Spot with a two-minute notice for interruptible work.
- S3: buckets and keys, strong consistency, 5 GB per PUT (multipart above), lifecycle tiers, Block Public Access.
- RDS: Multi-AZ synchronous standby for failover; read replicas asynchronous for reads, can lag.
- Spring Boot gets credentials from its role via the default chain; secrets from Secrets Manager.

---

**Next:** [Day 9 practice set](day-09-practice-problems.md), then [Day 10: Serverless and managed services](day-10-serverless-and-managed-services.md).
