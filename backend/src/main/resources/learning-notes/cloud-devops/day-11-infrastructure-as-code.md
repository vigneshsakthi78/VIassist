# Cloud and DevOps Day 11: Infrastructure as Code with Terraform

**Goal:** describe cloud infrastructure in versioned files instead of console clicks, and understand exactly what Terraform does with them: providers and resources, the dependency graph, the state file and why it must be remote and locked, how `plan` compares configuration, state and reality, what `apply` changes (create, update in place, replace, destroy), drift, `count` versus `for_each`, modules and environments, lifecycle rules, and running it all safely from CI. Terraform isn't installed on this box and nothing talks to a cloud, so every `terraform` command is marked `# not run`; its logic is rebuilt as JDK 21 programs, and one sandbox session queries a small state-shaped JSON file with real `jq`.

**Facts used today:** read on 2026-12-05 from the official Terraform documentation, no copies kept. State stores the bindings between remote objects and resource instances in the configuration, expecting a one-to-one mapping; local state is a plaintext file that includes any secret values, so it must be treated as sensitive and kept out of Git. Where the backend supports it, Terraform locks state for every operation that could write it; `-lock-timeout` makes it retry for a while before returning an error. The S3 backend supports locking with `use_lockfile = true`; DynamoDB-based locking is deprecated. `terraform plan` refreshes state from remote objects by default (`-refresh=false` turns that off, `-refresh-only` only updates state); without `-out` it makes a speculative plan, and `-out=FILE` saves a plan for `terraform apply FILE`; `-detailed-exitcode` returns 0 for no changes, 1 for an error and 2 for changes present. Lifecycle: `create_before_destroy` builds the replacement before destroying the old object; removing a resource's configuration destroys it even if `prevent_destroy` was set. The dependency lock file `.terraform.lock.hcl` should be committed. Import blocks bring existing objects under management and need a matching resource block.

## 1. Why infrastructure as code
> **In one line:** infrastructure as code means the desired infrastructure is written in files, reviewed like code, and applied by a tool that works out the changes, so environments are repeatable, changes are visible before they happen, and the files are the documentation.
>
> **Picture:** an architect's drawings instead of telling builders what to do over the phone: anyone can read them, compare versions, and build the same house again.

| Approach | How it works | Example |
|---|---|---|
| Console clicks | Manual, unrepeatable, no history | "who opened port 22?" |
| Imperative scripts | Steps to run ("create X, then Y") | a bash script of `aws` commands; breaks when run twice |
| Declarative IaC | Describe the end state; the tool computes the steps | Terraform, OpenTofu, CloudFormation |
| IaC in general-purpose languages | Declarative engine driven by code | AWS CDK, Pulumi, CDK for Terraform |

Declarative tools are **idempotent**: applying the same files twice changes nothing the second time. That property is what lets you run them from a pipeline on every merge.

| Tool | Scope | State |
|---|---|---|
| Terraform / OpenTofu | Any cloud or API with a provider | a state file you store (S3, HCP Terraform) |
| CloudFormation | AWS only | managed by AWS (stacks) |
| AWS CDK | AWS, in TypeScript, Java, Python... | synthesises CloudFormation |
| Pulumi | Multi-cloud in general-purpose languages | Pulumi service or your backend |

## 2. Terraform building blocks
> **In one line:** a Terraform configuration is a folder of `.tf` files with providers (plugins that talk to APIs), resources (things to create), data sources (things to read), variables and outputs (inputs and results), locals (named expressions) and modules (reusable folders).
>
> **Picture:** a recipe book: ingredients bought from suppliers (providers), dishes to make (resources), things checked in the pantry (data sources), the number of guests (variables), and reusable sauces (modules).

```hcl
terraform {
  required_version = ">= 1.10"
  required_providers {
    aws = { source = "hashicorp/aws", version = "~> 6.0" }
  }
  backend "s3" {
    bucket       = "acme-terraform-state"
    key          = "orders/prod/terraform.tfstate"
    region       = "ap-south-1"
    encrypt      = true
    use_lockfile = true
  }
}

provider "aws" {
  region = var.region
  default_tags { tags = { service = "orders", env = var.env } }
}

variable "region" {
  type    = string
  default = "ap-south-1"
}

variable "env" {
  type = string
}

data "aws_availability_zones" "available" { state = "available" }

locals {
  azs = slice(data.aws_availability_zones.available.names, 0, 3)
}

resource "aws_vpc" "main" {
  cidr_block = "10.20.0.0/16"
}

resource "aws_subnet" "private" {
  for_each          = toset(local.azs)
  vpc_id            = aws_vpc.main.id
  availability_zone = each.key
  cidr_block        = cidrsubnet(aws_vpc.main.cidr_block, 4, index(local.azs, each.key) + 1)
}

resource "aws_sqs_queue" "orders" {
  name                       = "orders-${var.env}"
  visibility_timeout_seconds = 180
}

output "queue_url" { value = aws_sqs_queue.orders.url }
```

| Block | Purpose | Note |
|---|---|---|
| `terraform` | Version rules, providers, backend | pin provider versions with `~>` |
| `provider` | Configures a plugin (region, credentials, default tags) | credentials from the environment or a role, never in files |
| `resource "type" "name"` | Something Terraform creates and manages | address `aws_vpc.main` |
| `data` | Reads something that exists | looked up during plan |
| `variable` / `output` | Inputs and results of a configuration or module | `terraform.tfvars` per environment |
| `locals` | Named expressions | avoid repeating logic |
| `module` | Calls another folder of `.tf` files | versioned, reusable building blocks |

`cidrsubnet("10.20.0.0/16", 4, 1)` adds 4 bits to the prefix and picks block 1: `10.20.16.0/20`, the same arithmetic as Day 9's subnet plan.

## 3. The dependency graph
> **In one line:** every reference (`aws_vpc.main.id`) is a dependency edge; Terraform builds a graph, creates independent resources in parallel, and destroys in the reverse order; `depends_on` adds an edge only when no reference shows it.
>
> **Picture:** building a house: foundations before walls, walls before the roof, but plumbing and wiring can happen at the same time; demolition goes roof first.

```java
import java.util.*;                                                             // maps and lists

public class GraphOrder {                                                       // apply waves from references
    public static void main(String[] args) {                                    // resources and what they reference
        Map<String, List<String>> deps = new LinkedHashMap<>();                 // in file order
        deps.put("aws_vpc.main", List.of());                                    // nothing
        deps.put("aws_subnet.a", List.of("aws_vpc.main"));                      // vpc_id
        deps.put("aws_subnet.b", List.of("aws_vpc.main"));                      // vpc_id
        deps.put("aws_security_group.app", List.of("aws_vpc.main"));            // vpc_id
        deps.put("aws_launch_template.api", List.of("aws_security_group.app")); // security group id
        deps.put("aws_lb.api", List.of("aws_subnet.a", "aws_subnet.b", "aws_security_group.app")); // subnets and group
        deps.put("aws_autoscaling_group.api", List.of("aws_subnet.a", "aws_subnet.b", "aws_launch_template.api")); // where and what
        deps.put("aws_db_instance.orders", List.of("aws_subnet.a", "aws_subnet.b", "aws_security_group.app")); // subnet group and access
        Map<String, Integer> wave = new LinkedHashMap<>();                      // wave number per resource
        for (String r : deps.keySet()) {                                        // dependencies appear earlier in this list
            int w = 1; for (String d : deps.get(r)) w = Math.max(w, wave.get(d) + 1); // one after its latest dependency
            wave.put(r, w);                                                     // record
        }                                                                       // end resources
        int max = Collections.max(wave.values());                               // number of waves
        for (int w = 1; w <= max; w++) {                                        // apply order
            List<String> in = new ArrayList<>(); for (var e : wave.entrySet()) if (e.getValue() == w) in.add(e.getKey()); // this wave
            System.out.println("create wave " + w + ": " + String.join(", ", in)); // run in parallel
        }                                                                       // end waves
        System.out.print("destroy order: ");                                    // reverse
        for (int w = max; w >= 1; w--) { List<String> in = new ArrayList<>(); for (var e : wave.entrySet()) if (e.getValue() == w) in.add(e.getKey()); System.out.print("[" + String.join(", ", in) + "]" + (w > 1 ? " then " : "\n")); } // last created, first destroyed
    }                                                                           // end main
}                                                                               // end class
```

```text
create wave 1: aws_vpc.main
create wave 2: aws_subnet.a, aws_subnet.b, aws_security_group.app
create wave 3: aws_launch_template.api, aws_lb.api, aws_db_instance.orders
create wave 4: aws_autoscaling_group.api
destroy order: [aws_autoscaling_group.api] then [aws_launch_template.api, aws_lb.api, aws_db_instance.orders] then [aws_subnet.a, aws_subnet.b, aws_security_group.app] then [aws_vpc.main]
```

Use `depends_on` only for hidden dependencies (for example, an app that needs an IAM policy attached before it starts, with no attribute linking them). Cycles are errors: two security groups that reference each other need separate `aws_security_group_rule` (or `aws_vpc_security_group_ingress_rule`) resources.

## 4. State: Terraform's memory
> **In one line:** the state file maps each resource address in your code to the real object's ID and last known attributes; without it Terraform couldn't tell what it manages, so it lives in a remote, encrypted, versioned, locked backend, and because it contains secrets in plain text, access to it is tightly controlled.
>
> **Picture:** a cloakroom ledger: ticket 17 is the blue coat on hook 42; lose the ledger and the coats are still there, but nobody knows whose is whose.

| Question | Answer |
|---|---|
| What's inside? | Resource addresses, provider IDs (`vpc-0abc...`), attributes, dependencies, outputs |
| Why remote? | Teams share one truth; laptops get lost; CI needs it |
| Why locking? | Two applies at once would both read the old state and one write would overwrite the other |
| Why versioning on the bucket? | Roll back a corrupted state |
| Why sensitive? | Database passwords and keys appear in plain text in state |
| Who edits it? | Terraform only; `terraform state mv`, `rm`, `import`, or `moved`/`import`/`removed` blocks for deliberate changes |

This sandbox session queries a tiny state-shaped JSON file with real `jq`, the way you'd inspect one (real state has more fields):

```bash
# sandbox: inspect a state-shaped file with jq
printf '{"version":4,"serial":42,"resources":[{"type":"aws_vpc","name":"main","instances":[{"attributes":{"id":"vpc-0a1b","cidr_block":"10.20.0.0/16"}}]},{"type":"aws_db_instance","name":"orders","instances":[{"attributes":{"id":"orders-prod","password":"S3cret!"}}]}]}\n' > state.json  # two resources
jq -r '.resources[] | .type + "." + .name' state.json       # like terraform state list
jq -r '.resources[] | select(.type=="aws_vpc") | .instances[0].attributes.id' state.json  # the real ID behind aws_vpc.main
jq -r '.resources[].instances[].attributes | select(has("password")) | .password' state.json  # secrets sit in plain text
jq '.serial' state.json                                     # increases on every write; helps detect stale copies
```

```text
aws_vpc.main
aws_db_instance.orders
vpc-0a1b
S3cret!
42
```

That third command is why state buckets get encryption, strict IAM, no public access and audit logs, and why secrets are better generated and stored by Secrets Manager (with the database told to manage its own password) than passed through Terraform variables. Recent Terraform versions add ephemeral values and write-only arguments to keep some secrets out of state.

```bash
# not run: these need Terraform and the real backend
terraform state list                                        # every resource address in state
terraform state show aws_vpc.main                           # attributes of one resource
terraform state mv aws_instance.api aws_instance.web        # rename an address without touching the cloud
terraform force-unlock 6d2c1a0e-...                          # remove a stuck lock (only when sure nobody is running)
```

## 5. Plan: comparing code, state and reality
> **In one line:** `plan` refreshes state from the real objects, compares that with the configuration, and lists actions: `+` create, `~` update in place, `-/+` replace (some attributes can't change without a new object), `-` destroy; nothing changes until you apply.
>
> **Picture:** a decorator's quote: they walk through the house as it is today (refresh), compare it with your drawings, and list what to add, repaint, rebuild or remove before touching anything.

```java
import java.util.*;                                                             // maps

public class PlanDiff {                                                         // refresh, then diff config against state
    static final Set<String> FORCE_NEW = Set.of("ami", "bucket", "name");       // attributes that need a new object

    public static void main(String[] args) {                                    // desired, recorded and real worlds
        Map<String, Map<String, String>> config = new LinkedHashMap<>(), state = new LinkedHashMap<>(), real = new LinkedHashMap<>(); // three views
        config.put("aws_s3_bucket.reports", Map.of("bucket", "orders-reports", "versioning", "true")); // turn versioning on
        config.put("aws_security_group.app", Map.of("name", "app-sg", "ingress", "8080")); // unchanged in code
        config.put("aws_instance.api", Map.of("ami", "ami-222", "type", "t3.small")); // new image
        config.put("aws_sqs_queue.orders", Map.of("name", "orders", "visibility", "180")); // new resource
        state.put("aws_s3_bucket.reports", Map.of("bucket", "orders-reports", "versioning", "false")); // recorded last time
        state.put("aws_security_group.app", Map.of("name", "app-sg", "ingress", "8080")); // recorded
        state.put("aws_instance.api", Map.of("ami", "ami-111", "type", "t3.small")); // recorded
        state.put("aws_instance.old_worker", Map.of("ami", "ami-111", "type", "t3.micro")); // removed from code
        real.putAll(state); real.put("aws_security_group.app", Map.of("name", "app-sg", "ingress", "22")); // someone changed it in the console
        for (String a : state.keySet()) for (String k : state.get(a).keySet())  // refresh: compare state with reality
            if (!state.get(a).get(k).equals(real.get(a).get(k))) System.out.println("refresh: " + a + " " + k + " changed outside Terraform: " + state.get(a).get(k) + " -> " + real.get(a).get(k)); // drift
        int add = 0, change = 0, destroy = 0;                                   // plan summary
        for (String a : config.keySet()) {                                      // desired resources
            Map<String, String> want = config.get(a), have = real.get(a);       // compare with refreshed state
            if (have == null) { System.out.println("  + " + a + " create"); add++; continue; } // not there yet
            List<String> diffs = new ArrayList<>(); boolean replace = false;    // what differs
            for (String k : want.keySet()) if (!want.get(k).equals(have.get(k))) { diffs.add(k + ": " + have.get(k) + " -> " + want.get(k)); replace |= FORCE_NEW.contains(k); } // per attribute
            if (diffs.isEmpty()) continue;                                      // nothing to do
            if (replace) { System.out.println("-/+ " + a + " replace (" + String.join(", ", diffs) + ", forces replacement)"); add++; destroy++; } // new object
            else { System.out.println("  ~ " + a + " update in place (" + String.join(", ", diffs) + ")"); change++; } // same object
        }                                                                       // end desired
        for (String a : real.keySet()) if (!config.containsKey(a)) { System.out.println("  - " + a + " destroy"); destroy++; } // no longer in code
        System.out.printf("Plan: %d to add, %d to change, %d to destroy.%n", add, change, destroy); // Terraform's summary line
    }                                                                           // end main
}                                                                               // end class
```

```text
refresh: aws_security_group.app ingress changed outside Terraform: 8080 -> 22
  ~ aws_s3_bucket.reports update in place (versioning: false -> true)
  ~ aws_security_group.app update in place (ingress: 22 -> 8080)
-/+ aws_instance.api replace (ami: ami-111 -> ami-222, forces replacement)
  + aws_sqs_queue.orders create
  - aws_instance.old_worker destroy
Plan: 2 to add, 2 to change, 2 to destroy.
```

Read every plan before applying, and stop at three warning signs: an unexpected `destroy`, a `-/+` on anything holding data (databases, buckets, volumes), and changes you didn't write (drift). A replacement counts as both an add and a destroy in the summary line.

## 6. The everyday workflow
> **In one line:** `init` downloads providers and connects the backend, `fmt` and `validate` catch mistakes, `plan -out` saves the exact changes, and `apply` of that saved plan does only what was reviewed.
>
> **Picture:** measure twice, cut once: mark the wood (plan), show it to the foreman (review), then cut exactly on the marks (apply the saved plan).

| Command | What it does | When |
|---|---|---|
| `terraform init` | Installs providers and modules, configures the backend, writes `.terraform.lock.hcl` | first run, after adding providers or modules |
| `terraform fmt -check` | Checks canonical formatting | CI on every PR |
| `terraform validate` | Checks syntax and types without calling APIs | CI on every PR |
| `terraform plan -out=tfplan` | Refreshes, diffs, saves the plan | PR (speculative) and before apply |
| `terraform apply tfplan` | Applies exactly the saved plan | after approval |
| `terraform plan -refresh-only` | Shows drift and updates state only | investigating console changes |
| `terraform output` | Prints outputs | feeding values to other tools |
| `terraform destroy` | Plans and deletes everything in the configuration | temporary environments only |

```bash
# not run: these need Terraform, provider downloads and AWS access
terraform init -backend-config=env/prod.backend.hcl         # providers, modules, the prod backend
terraform fmt -check -recursive                             # formatting gate
terraform validate                                          # syntax and type gate
terraform plan -var-file=env/prod.tfvars -out=tfplan -detailed-exitcode  # exit 0 no changes, 1 error, 2 changes
terraform show -no-color tfplan                             # human-readable plan for the PR comment
terraform apply tfplan                                      # apply exactly what was reviewed
```

`-detailed-exitcode` turns the plan into a signal for pipelines: exit code 2 on a nightly plan of production means drift or unapplied changes, worth an alert.

## 7. Drift: when reality changes behind your back
> **In one line:** drift is any difference between real infrastructure and what Terraform last recorded, usually from console changes; the next plan proposes to undo it, so decide each time whether to revert it, adopt it into code, or deliberately ignore that attribute.
>
> **Picture:** someone rearranged the furniture; the plan is the removal crew ready to put it back where the drawing says.

| Situation | Action |
|---|---|
| An emergency console fix that was right | Copy the change into code, plan shows no diff, merge |
| An unauthorised or wrong change | Apply the plan to revert it, find out how it happened (CloudTrail), tighten IAM |
| An attribute changed by something else on purpose (autoscaling desired count, tags from another tool) | `lifecycle { ignore_changes = [desired_capacity] }` |
| A resource created by hand that should be managed | an `import` block plus a matching resource, then plan until clean |
| A resource that should stop being managed without deleting it | a `removed` block (or `terraform state rm`) |

Prevent drift rather than chase it: read-only console access in production, all changes through pull requests, and a scheduled plan with `-detailed-exitcode` that alerts on exit code 2.

## 8. count vs for_each
> **In one line:** `count` makes instances addressed by position (`[0]`, `[1]`), so removing an item from the middle shifts every later one and Terraform changes or replaces them; `for_each` addresses instances by key (`["reports"]`), so removing one item touches only that one.
>
> **Picture:** numbered seats versus name cards: when guest two leaves, numbered seating makes everyone after them move; with name cards nobody else moves.

```java
import java.util.*;                                                             // lists and maps

public class CountShift {                                                       // why for_each beats count for lists of named things
    public static void main(String[] args) {                                    // S3 buckets: the name forces replacement
        List<String> before = List.of("logs", "reports", "exports", "backups"); // current list
        List<String> after = List.of("logs", "exports", "backups");             // "reports" removed
        int replaced = 0, destroyed = 0;                                        // count-based plan
        for (int i = 0; i < before.size(); i++) {                               // addresses bucket[0..3]
            if (i >= after.size()) { System.out.println("count:    bucket[" + i + "] " + before.get(i) + " -> destroy"); destroyed++; } // index gone
            else if (!before.get(i).equals(after.get(i))) { System.out.println("count:    bucket[" + i + "] " + before.get(i) + " -> " + after.get(i) + " (replace: new name, old bucket deleted)"); replaced++; } // shifted
        }                                                                       // end count
        System.out.println("count plan: " + replaced + " replaced, " + destroyed + " destroyed"); // damage
        Set<String> keep = new HashSet<>(after); int gone = 0;                  // for_each-based plan
        for (String b : before) if (!keep.contains(b)) { System.out.println("for_each: bucket[\"" + b + "\"] -> destroy"); gone++; } // only the removed key
        System.out.println("for_each plan: 0 replaced, " + gone + " destroyed"); // damage
    }                                                                           // end main
}                                                                               // end class
```

```text
count:    bucket[1] reports -> exports (replace: new name, old bucket deleted)
count:    bucket[2] exports -> backups (replace: new name, old bucket deleted)
count:    bucket[3] backups -> destroy
count plan: 2 replaced, 1 destroyed
for_each: bucket["reports"] -> destroy
for_each plan: 0 replaced, 1 destroyed
```

With `count`, deleting one name from the list would try to replace two buckets holding data (and fail if they aren't empty, or worse, succeed). Use `count` for "N identical things" or an on/off switch (`count = var.enabled ? 1 : 0`); use `for_each` for anything with an identity. To move existing instances from `count` to `for_each` without recreating them, add `moved` blocks (`from = aws_s3_bucket.b[1]`, `to = aws_s3_bucket.b["reports"]`).

## 9. Modules, environments and lifecycle rules
> **In one line:** modules package a pattern (a VPC, a service) behind variables and outputs; environments reuse the same modules with different inputs and separate state; lifecycle rules change how Terraform replaces or protects resources.
>
> **Picture:** flat-pack furniture designs (modules) built in three houses (environments) with different sizes and colours, each with its own inventory list (state).

```hcl
module "vpc" {
  source  = "terraform-aws-modules/vpc/aws"
  version = "~> 6.0"
  name    = "orders-${var.env}"
  cidr    = var.vpc_cidr
  azs     = local.azs
}

module "orders_service" {
  source        = "../../modules/spring-service"
  env           = var.env
  vpc_id        = module.vpc.vpc_id
  subnet_ids    = module.vpc.private_subnets
  desired_count = var.env == "prod" ? 6 : 2
}

resource "aws_db_instance" "orders" {
  identifier          = "orders-${var.env}"
  engine              = "postgres"
  instance_class      = var.db_class
  multi_az            = var.env == "prod"
  deletion_protection = var.env == "prod"
  lifecycle {
    prevent_destroy = true
    ignore_changes  = [password]
  }
}

resource "aws_launch_template" "api" {
  name_prefix = "orders-api-"
  image_id    = var.ami_id
  lifecycle { create_before_destroy = true }
}
```

| Environment layout | How | Trade-off |
|---|---|---|
| Directory per environment | `envs/dev`, `envs/prod`, each with its own backend key and tfvars | explicit and easy to review; some repetition |
| Workspaces | one directory, `terraform workspace select prod` | less code; easy to apply to the wrong one |
| Separate accounts | each environment's state and resources in its own AWS account | strongest isolation (recommended with either layout) |

| Lifecycle rule | Effect | Watch out |
|---|---|---|
| `create_before_destroy` | New object first, then delete the old | names must be unique (use `name_prefix`) |
| `prevent_destroy` | Plans that destroy it fail | deleting the resource block still destroys it; use cloud-side deletion protection too |
| `ignore_changes` | Ignore drift on listed attributes | can hide real problems if overused |
| `replace_triggered_by` | Replace when another resource changes | rarely needed |

Why `create_before_destroy` matters, as a timeline (destroy 30 s, create 90 s, healthy after 60 s more):

```java
public class ReplaceDowntime {                                                  // replacement order and downtime
    public static void main(String[] args) {                                    // seconds per step
        int destroy = 30, create = 90, healthy = 60;                            // example timings
        int defaultDown = destroy + create + healthy;                           // old gone before new is ready
        System.out.printf("destroy then create : old gone at %d s, new healthy at %d s -> %d s with nothing serving%n", destroy, defaultDown, defaultDown); // default order
        int cbdReady = create + healthy;                                        // new ready while old still serves
        System.out.printf("create_before_destroy: new healthy at %d s, old destroyed %d to %d s -> 0 s with nothing serving%n", cbdReady, cbdReady, cbdReady + destroy); // safer order
        System.out.printf("cost: old and new both exist for about %d s%n", cbdReady + destroy); // the price of zero downtime
    }                                                                           // end main
}                                                                               // end class
```

```text
destroy then create : old gone at 30 s, new healthy at 180 s -> 180 s with nothing serving
create_before_destroy: new healthy at 150 s, old destroyed 150 to 180 s -> 0 s with nothing serving
cost: old and new both exist for about 180 s
```

## 10. Terraform in CI/CD
> **In one line:** run `fmt`, `validate`, security scans and `plan` on every pull request with the plan posted for review, apply the reviewed plan on merge with an OIDC role, and rely on state locking so two runs can never write at once.
>
> **Picture:** a building permit office: every change is drawn, checked against the code, stamped, and only one crew works on the site at a time.

| Stage | Runs | Gate |
|---|---|---|
| Pull request | `fmt -check`, `validate`, tflint, a policy or security scan (Checkov, Trivy config, OPA or Sentinel), `plan` | plan posted as a comment; no destroys of protected types without a label |
| Merge to main | `plan -out`, approval for prod, `apply tfplan` | environment protection, OIDC role per account |
| Nightly | `plan -detailed-exitcode` | exit 2 alerts on drift |

What locking prevents, simulated: two engineers apply at nearly the same time; each run reads state at its start and writes the whole file at its end:

```java
import java.util.*;                                                             // sets

public class LockSim {                                                          // concurrent applies with and without a lock
    public static void main(String[] args) {                                    // state starts with the VPC
        Set<String> cloud = new TreeSet<>(List.of("vpc"));                      // what really exists
        Set<String> readA = new TreeSet<>(cloud), readB = new TreeSet<>(cloud); // both read state at t=0 and t=30
        cloud.add("queue"); readB.add("queue"); Set<String> state = new TreeSet<>(readB); // B finishes first (t=70), writes {vpc, queue}
        cloud.add("db"); readA.add("db"); state = new TreeSet<>(readA);         // A finishes at t=120, overwrites with {vpc, db}
        Set<String> orphans = new TreeSet<>(cloud); orphans.removeAll(state);    // in the cloud but not in state
        System.out.println("no lock   : cloud " + cloud + ", state " + state + ", untracked " + orphans); // lost update
        System.out.println("with lock : B at t=30 gets 'Error acquiring the state lock' (or waits with -lock-timeout)"); // refused
        Set<String> locked = new TreeSet<>(List.of("vpc", "db"));               // A finishes and releases at t=120
        locked.add("queue");                                                    // B reruns: reads {vpc, db}, adds queue
        System.out.println("B reruns  : state " + locked + ", untracked []");   // nothing lost
    }                                                                           // end main
}                                                                               // end class
```

```text
no lock   : cloud [db, queue, vpc], state [db, vpc], untracked [queue]
with lock : B at t=30 gets 'Error acquiring the state lock' (or waits with -lock-timeout)
B reruns  : state [db, queue, vpc], untracked []
```

The untracked queue still costs money and nobody's code knows about it; the next plan might even try to create a second one. Locking turns that silent corruption into a clear error. Other CI habits: one state per environment and component (network, data, services) to keep plans small and blast radius low, pinned provider and module versions with the lock file committed, `prevent_destroy` plus cloud-side deletion protection on data stores, and nobody running `apply` against production from a laptop.

## 11. Common mistakes
> **In one line:** most Terraform disasters come from state handled carelessly, plans not read, identities tied to list positions, and production changed outside code.
>
> **Picture:** a builder who loses the site plan, skims the change order, and lets visitors move walls.

| Mistake | What goes wrong | Do this instead |
|---|---|---|
| Local state or state in Git | lost, conflicting or leaked state (secrets in plain text) | remote backend, encrypted, versioned, locked, tight IAM |
| Running without locking | two applies overwrite each other's state | backend locking (`use_lockfile = true` on S3) |
| Applying without reading the plan | surprise destroys and replacements | read every plan; save it with `-out` and apply that file |
| `count` for named things | removing one item replaces others | `for_each` with stable keys, `moved` blocks to migrate |
| Console changes in production | drift, reverted fixes, surprises in the next plan | read-only console; changes through PRs; nightly drift plan |
| One giant state for everything | slow plans, huge blast radius, lock contention | split by environment and component |
| Unpinned providers and modules | a new major version changes behaviour | version constraints plus committed `.terraform.lock.hcl` |
| Secrets in variables and outputs | secrets in state, logs and plan output | Secrets Manager, managed passwords, `sensitive`, ephemeral values |
| Relying on `prevent_destroy` alone | deleting the block still destroys the resource | also cloud-side deletion protection and backups |
| `-target` as a habit | partial applies, hidden dependencies, drift | use only for recovery, then run a full plan |
| Hard-coded IDs and Regions | modules that only work once | variables, data sources, outputs |
| Hand-editing the state file | corrupted state | `state mv/rm`, `moved`, `import`, `removed` blocks |

## 12. Every-corner checklist
> **In one line:** twelve questions before calling an IaC setup production-ready.
>
> **Picture:** a site inspector's clipboard.

1. Is state remote, encrypted, versioned, locked and readable only by the people and roles that need it?
2. Is there one state per environment (and per large component)?
3. Are Terraform, provider and module versions pinned, with the lock file committed?
4. Do PRs run `fmt -check`, `validate`, a linter, a security or policy scan and a plan posted for review?
5. Is apply done only by CI, from a saved plan, with an OIDC role and approval for production?
6. Are data stores protected with `prevent_destroy` and cloud-side deletion protection?
7. Are named collections built with `for_each`, not `count`?
8. Are secrets kept out of code and, as far as possible, out of state?
9. Is a nightly `plan -detailed-exitcode` alerting on drift?
10. Are modules small, versioned, documented with variables and outputs?
11. Are refactors done with `moved` blocks, and adoptions with `import` blocks?
12. Is there a tested way to restore a previous state version?

## 13. Interview questions with answers
> **In one line:** ten questions that keep coming up, each with a short, complete answer.
>
> **Picture:** flashcards in your pocket on the way to the interview.

1. **What is Terraform state and why is it needed?** A record binding each resource address to a real object's ID and attributes; Terraform uses it to know what it manages and compute changes.
2. **Why store state remotely with locking?** So the team and CI share one copy, it's backed up and versioned, and two operations can't write it at the same time.
3. **What does `terraform plan` do?** Refreshes state from real objects, compares it with the configuration and lists creates, updates, replacements and destroys without changing anything.
4. **Update in place vs replace?** Some attributes can be changed on the existing object; others (like an instance's AMI or a bucket's name) need a new object, so Terraform destroys and recreates it (or creates first with `create_before_destroy`).
5. **count vs for_each?** `count` addresses by index, so removing a middle item shifts later ones; `for_each` addresses by key, so only the removed item changes.
6. **What is drift and how do you handle it?** Differences between reality and state, usually manual changes; detect with plans (refresh-only or nightly), then revert, adopt into code, or ignore specific attributes.
7. **How do you bring an existing resource under Terraform?** Write a matching resource block and an `import` block with the real ID (or `terraform import`), then plan until there's no diff.
8. **How do you organise environments?** Same modules, separate state per environment, ideally separate accounts; directories per environment are explicit, workspaces are lighter.
9. **What are lifecycle rules?** `create_before_destroy`, `prevent_destroy`, `ignore_changes` and `replace_triggered_by` adjust how Terraform replaces, protects or ignores changes to a resource.
10. **How would you run Terraform in CI?** PR: fmt, validate, scan, plan posted for review. Merge: plan with `-out`, approval for prod, apply the saved plan with an OIDC role; nightly drift plan.

## 14. Scenario-based questions
> **In one line:** real situations, each with the steps you'd take, in order.
>
> **Picture:** the on-call engineer's notebook of "what I did last time".

1. **A plan wants to destroy and recreate the production database.** Stop. Find the attribute marked "forces replacement" (engine version jump, identifier, subnet group). Change the approach (in-place upgrade, `ignore_changes`, a separate migration) and keep `prevent_destroy` and deletion protection on.
2. **Someone opened port 22 in the console; the plan wants to close it.** Apply the plan to revert, check CloudTrail for who and why, and remove console write access in production.
3. **Removing one user from a `count` list wants to recreate three users.** Switch to `for_each` keyed by name with `moved` blocks mapping old indexes to keys, then remove the user.
4. **An apply failed halfway with "Error acquiring the state lock".** Another run holds the lock. Wait for it or find it; only use `force-unlock` with the lock ID when you're sure nothing is running.
5. **A CI apply crashed and left a stale lock.** Confirm no process is running, `terraform force-unlock <id>`, then run a fresh plan before applying.
6. **The state file was accidentally overwritten with an old copy.** Restore the latest good version from the bucket's versioning, compare serials, then plan to confirm reality and state agree.
7. **A team created resources by hand last year and wants them managed.** Write resource blocks, add `import` blocks with their IDs (optionally generate config), plan until clean, then remove console access.
8. **The database password shows up in state.** State is sensitive anyway; restrict and encrypt it, and move to RDS-managed passwords in Secrets Manager or write-only arguments so the secret stops passing through Terraform.
9. **Plans take 15 minutes and lock everyone out.** The state is too big. Split into components (network, data, services) with separate states and pass values through outputs or data sources.
10. **A provider upgrade suddenly shows many changes.** Read the provider's upgrade guide, pin the previous version until resolved, upgrade in a branch and review the plan carefully.
11. **Dev and prod drifted apart in structure.** Use the same modules for both with different variables, and promote module versions from dev to prod.
12. **A replaced load balancer caused 3 minutes of downtime.** Default destroy-then-create order. Use `create_before_destroy` with `name_prefix`, and check which attributes force replacement before applying.
13. **A refactor renamed resources and the plan wants to destroy and recreate them.** Add `moved` blocks from old addresses to new ones; the plan should then show no changes.
14. **An engineer wants to apply from a laptop to fix production quickly.** Use the pipeline (it can run in minutes); if it's truly broken, use a documented break-glass role, record everything, and reconcile code afterwards.

## 15. Practice tasks
> **In one line:** short exercises to do with the programs above.
>
> **Picture:** practice scales before playing a piece.

1. In `GraphOrder`, make the database depend on the launch template too. Which wave does it move to?
2. In `PlanDiff`, change the instance's `type` instead of the AMI. What symbol does the plan show?
3. In `PlanDiff`, add `"ingress"` to the drift-ignored attributes (skip it in the diff). What does the summary say?
4. In `CountShift`, remove "logs" (the first item) instead. How many replacements with `count`?
5. In `ReplaceDowntime`, what if the new instance needs 300 s to become healthy?
6. In `LockSim`, let A finish first. What's untracked without a lock?
7. Then do the [Day 11 practice set](day-11-practice-problems.md).

## 16. Quick revision
> **In one line:** the whole day in ten lines.
>
> **Picture:** the sticky note on your monitor.

- IaC: desired infrastructure in files, reviewed and applied by a tool; declarative and idempotent.
- Building blocks: providers, resources, data sources, variables, locals, outputs, modules.
- References build the graph; independent resources run in parallel; destroy goes in reverse.
- State binds addresses to real IDs; keep it remote, encrypted, versioned, locked; it holds secrets in plain text.
- Plan = refresh + diff: `+` create, `~` update, `-/+` replace, `-` destroy; read every plan.
- Save plans with `-out` and apply that file; `-detailed-exitcode` gives 0, 1 or 2.
- Drift: revert, adopt into code, or `ignore_changes`; prevent it with read-only consoles.
- `for_each` for named things; `count` for N identical or on/off; `moved` blocks to refactor.
- Lifecycle: `create_before_destroy`, `prevent_destroy` (not a full safety net), `ignore_changes`.
- CI: plan on PR, apply the reviewed plan on merge with OIDC, nightly drift plan, one state per environment and component.

---

**Next:** [Day 11 practice set](day-11-practice-problems.md), then [Day 12: Observability in the cloud](day-12-observability.md).
