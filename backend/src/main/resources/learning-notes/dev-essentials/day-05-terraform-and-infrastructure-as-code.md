# Dev Essentials Day 5: Terraform and Infrastructure as Code (describe the VPC, subnets and database of Days 1–4 in files, review the plan, apply it safely)

**Goal:**
- Know what **infrastructure as code (IaC)** is and why teams use it, and how **Terraform** works: configuration, providers, **state**, `plan` and `apply`.
- Read and write HCL: resources, data sources, variables with validation, outputs, locals, expressions, `count` and `for_each`, modules, and `lifecycle` rules.
- Read a plan like a reviewer: create (`+`), update (`~`), replace (`-/+` or `+/-`), destroy (`-`), and spot the dangerous lines before they run.
- Handle state safely: remote backends with locking, secrets in state, drift, `import`, `moved` and `removed` blocks, and the `terraform state` commands.
- Run Terraform from CI (Day 4): `fmt`, `validate`, `plan` on the PR, `apply` the saved plan after review, with OIDC credentials.
- Ready for: "What is Terraform state and why does it matter?", "count vs for_each?", "What happens if two people apply at once?", "How do you rename a resource without destroying it?", "How do you bring an existing resource under Terraform?", "What is drift?", "How do you manage dev, staging and prod?", "Terraform vs CloudFormation vs Pulumi?".

**How this day relates to the others:** Day 3 built the AWS pieces by hand (in your head); today writes them as code. Day 4's pipeline runs today's `plan` and `apply`. [Cloud and DevOps](../cloud-devops/INDEX.md) has the general picture of IaC.

**How this was verified, honestly:**
- **Real Terraform ran on the box.** I downloaded Terraform 1.17.3 from `releases.hashicorp.com` into `/tmp` (checked against HashiCorp's published SHA-256 list; the GPG signature was not checked), and deleted it afterwards. It ran with `terraform_data`, a resource **built into Terraform** that needs no cloud, and the `hashicorp/local` provider, which writes local files. Everything in Section 9 and the 3,600 checks in Section 11 are real Terraform output.
- **There is no AWS account and no AWS provider here.** The AWS configuration in Section 4, the S3 backend, provider behaviour (which AWS arguments force a replacement), and the CI integration are **from memory of the Terraform and AWS provider docs, not run on the box**.
- **What was run on the box (JDK 21.0.13.1, Python 3.13.5, Terraform 1.17.3, 9 Dec 2026, IST):**
  - `TfLab` is one Java file with no libraries. It implements `cidrsubnet` and `cidrhost`, a planner (create, update, replace, delete, no-op) for `count` and `for_each` with `moved` blocks and `create_before_destroy`, the apply order of a dependency graph with a parallelism limit, and a drift table. It gave the same output on 6 runs (md5 `33d75881`); the pasted output is a 7th run.
  - **Checked against real Terraform:** `java TfLab dump` writes 3,000 random plan scenarios and 600 random `cidrsubnet`/`cidrhost` calls (seed 1505). `xtf.py` builds each scenario as a real Terraform configuration, applies the "before" version, plans the "after" version and compares every resource's actions with the Java planner: **0 of 3,000 scenarios differ** (9,229 resource actions compared). The 600 function calls, evaluated by `terraform console`: **0 of 600 differ**.
  - **Checked against independent Python:** a Python planner built from sets and dicts (**0 of 3,000 differ**) and Python's `ipaddress` module (**0 of 600 differ**).
  - **A test of the test** changes 25 plan answers and 25 function answers; the Python check and the real-Terraform check each report exactly **25 and 25**.
  - `tfdemo.sh` (Section 9) gave the same md5 on two runs.
- **The planner is simplified:** each resource has one attribute that updates in place (`input`) and one that forces a replacement (`triggers_replace`), as `terraform_data` does. Real providers decide per attribute which changes force a replacement; the planner only knows what you tell it.
- **What I changed after a run, disclosed:**
  - The first `tfdemo.sh` computed each subnet's network number from its **position** in the AZ list (`index(var.azs, …)`). Real Terraform then replaced subnet `c` even with `for_each`, which hid the count-vs-for_each lesson. I kept that run as its own example (Section 9, part 2b, "the netnum trap") and switched the main example to a fixed map of network numbers.
  - In the same script, the replacement trigger at first missed a `${…}` and was a fixed string, so Terraform showed an in-place update where a replacement was meant. Fixed before the output pasted here.
  - The first version of `xtf.py` checked only the first 160 scenarios against real Terraform. That run took 4.5 seconds, so it now checks all 3,000.

---

## 1. Words you need today
> **In one line:** you write **what** infrastructure should exist in `.tf` files; Terraform compares that with its **state** (what it created last time) and the real world, shows a **plan** of the differences, and **applies** it through **providers** that call the cloud's APIs.
>
> **Picture:** an architect's drawing (the configuration), the builder's register of what has already been built (the state), and a site inspection (the refresh). The builder shows you a list of the work needed to make the site match the drawing (the plan) before touching a brick (the apply).

- **Infrastructure as code (IaC):** servers, networks and databases described in text files that live in Git, are reviewed in PRs and are applied by a tool, instead of being clicked in a console. **Declarative:** you describe the end state, not the steps.
- **Terraform:** HashiCorp's IaC tool, written in Go, using the **HCL** language (HashiCorp Configuration Language). **OpenTofu:** an open-source fork made after Terraform's 2023 licence change; for this day's content they behave the same (from memory).
- **Provider:** a plugin that knows one API (`hashicorp/aws`, `hashicorp/kubernetes`, `hashicorp/local`). `terraform init` downloads providers and records their exact versions and checksums in **`.terraform.lock.hcl`** (commit it).
- **Resource:** something Terraform creates and manages (`resource "aws_subnet" "app" {…}`); its address is `aws_subnet.app`, or `aws_subnet.app["a"]` / `aws_subnet.app[0]` for one instance. **Data source:** something Terraform only reads (`data "aws_caller_identity" "me" {}`).
- **Variable / output / local:** an input of the configuration / a value it exports / a named intermediate value. **Module:** a folder of `.tf` files used as a reusable unit; the folder you run in is the **root module**.
- **State (`terraform.tfstate`):** a JSON file mapping each resource address to the real object's ID and attributes. It is how Terraform knows that `aws_subnet.app["a"]` is `subnet-0abc…`. **Backend:** where state is stored (local file, S3, Terraform Cloud/HCP, GCS, azurerm). **Lock:** a marker that stops two runs changing the same state at once.
- **Plan / apply / destroy:** compute the changes / carry them out / remove everything in the state. **Refresh:** read the real objects to update the state before planning.
- **Drift:** the real world changed outside Terraform (someone clicked in the console). **Import:** bring an existing real object under Terraform's management.
- **Replace (force-new):** some attribute changes can't be made in place (a subnet's CIDR), so the object is destroyed and created again. **`create_before_destroy`:** make the new one first, then delete the old one.
- **Dependency graph:** Terraform's ordering of operations, built from references (`aws_vpc.main.id` inside a subnet means "VPC first") plus explicit `depends_on`.
- **Workspace:** several states for one configuration (`default`, `dev`, `prod`). **Terragrunt:** a wrapper tool many teams use to keep per-environment configurations DRY ("don't repeat yourself").

## 2. Why IaC, and how Terraform fits
> **In one line:** IaC makes infrastructure **reviewable, repeatable and recoverable**: the same files build dev, staging and prod, a PR shows exactly what will change, and a lost environment can be rebuilt.
>
> **Picture:** a recipe card instead of a cook's memory: anyone can cook the dish again, taste-test a change on a small batch first, and see who changed the salt.

**Problems IaC removes:** "works in staging, not in prod" (hand-made differences), nobody knowing why a security group rule exists (Git history tells you), slow and error-prone setup of new environments, and no review of risky changes.

**The Terraform loop:**
1. `terraform init`: download providers and modules, set up the backend.
2. `terraform fmt` and `terraform validate`: formatting and static checks (no API calls).
3. `terraform plan -out=tfplan`: refresh, compare, and save the exact plan.
4. A person (or policy) reviews the plan.
5. `terraform apply tfplan`: carry out **exactly** the saved plan. If the state changed since the plan, Terraform refuses the stale plan (from memory).

**Terraform vs the alternatives (from memory):**

| Tool | Language | State | Notes |
|---|---|---|---|
| Terraform / OpenTofu | HCL | Its own state file | Many clouds and SaaS through providers; the most common in job ads |
| AWS CloudFormation | YAML/JSON | Kept by AWS (stacks) | AWS only; no state file to protect; drift detection built in |
| AWS CDK | TypeScript, Java, Python… | Generates CloudFormation | Real programming languages; AWS only |
| Pulumi | Java, TypeScript, Go, Python… | Its own state | Like Terraform with general-purpose languages |
| Ansible | YAML | No state (idempotent tasks) | Better for configuring servers than for creating cloud resources |

A Java developer usually *reads and changes* Terraform written by a platform team (a new queue, a bucket, an IAM permission for their service), so reading plans well matters more than writing big modules.

## 3. HCL in one sitting
> **In one line:** blocks (`resource`, `variable`, `output`, `locals`, `module`, `data`) with arguments; expressions with references, functions, conditionals and `for` loops; and two ways to make many copies: `count` and `for_each`.
>
> **Picture:** a form with typed fields (blocks and arguments), where some fields are filled from other forms (references) and some forms are photocopied for each AZ (`count`/`for_each`).

- **Types:** `string`, `number`, `bool`, `list(…)`, `set(…)`, `map(…)`, `object({…})`, `tuple([…])`. `any` lets Terraform infer.
- **References:** `var.env`, `local.name`, `aws_vpc.main.id`, `module.db.endpoint`, `data.aws_caller_identity.me.account_id`, `each.key`/`each.value`, `count.index`, `path.module`.
- **Strings:** `"orders-${var.env}"` interpolation; heredocs `<<-EOT … EOT`.
- **Conditionals and loops:** `var.env == "prod" ? 3 : 1`; `[for s in aws_subnet.app : s.id]`; `{ for k, v in var.azs : k => v if v > 0 }`; the splat `aws_subnet.app[*].id` (for `count` lists).
- **Useful functions:** `cidrsubnet`, `cidrhost`, `lookup`, `merge`, `concat`, `flatten`, `toset`, `tomap`, `jsonencode`, `templatefile`, `try`, `can`, `coalesce`, `length`, `contains`, `format`, `replace`. Try them in `terraform console`.
- **`count` vs `for_each`:**
  - `count = 3` makes `x[0]`, `x[1]`, `x[2]`. Instances are identified by **position**, so removing an item from the middle of a list shifts every later one (Section 9 shows the real plan).
  - `for_each = toset(["a", "b", "c"])` or a map makes `x["a"]`, `x["b"]`, `x["c"]`. Instances are identified by **key**, so removing `"b"` touches only `"b"`.
  - Rule of thumb: `for_each` for anything with a natural name; `count` only for "0 or 1" (`count = var.enabled ? 1 : 0`) or truly identical copies.
  - `for_each` keys must be known at plan time (not IDs that only exist after apply).
- **`lifecycle`:** `create_before_destroy`, `prevent_destroy`, `ignore_changes = [tags]`, `replace_triggered_by = [aws_launch_template.app]`, plus `precondition`/`postcondition` checks.
- **`depends_on`:** only for dependencies Terraform can't see from references (an IAM policy that must exist before a Lambda runs).

## 4. A real configuration for the Day 3 network and database
> **In one line:** a backend for shared state, a pinned provider, validated variables, subnets with `for_each`, a database module, an imported legacy database, and sensitive outputs.
>
> **Picture:** the full building plan, with the register kept in the bank's locker (the S3 backend) instead of the builder's pocket.

```hcl
# not run: no AWS account or AWS provider here. Syntax and argument names from memory of the Terraform and AWS provider docs.
terraform {
  required_version = ">= 1.10"
  required_providers {
    aws = { source = "hashicorp/aws", version = "~> 6.0" }   # ~> 6.0 = any 6.x, never 7.0
  }
  backend "s3" {                                            # remote state: shared, versioned, locked
    bucket       = "acme-tfstate-ap-south-1"
    key          = "orders/prod/terraform.tfstate"
    region       = "ap-south-1"
    encrypt      = true
    use_lockfile = true                                     # S3-native locking (older setups: dynamodb_table)
  }
}
provider "aws" {
  region = var.region
  default_tags { tags = { app = "orders", env = var.env, managed_by = "terraform" } }
}
variable "region" { default = "ap-south-1" }
variable "env" {
  type = string
  validation {
    condition     = contains(["dev", "staging", "prod"], var.env)
    error_message = "env must be dev, staging or prod."
  }
}
variable "azs" { default = { a = 0, b = 1, c = 2 } }        # AZ suffix => a fixed network number
data "aws_caller_identity" "me" {}                          # a data source: read something that exists
resource "aws_vpc" "main" {
  cidr_block           = "10.64.0.0/16"
  enable_dns_hostnames = true
}
resource "aws_subnet" "app" {
  for_each          = var.azs
  vpc_id            = aws_vpc.main.id                     # this reference is also the dependency
  availability_zone = "${var.region}${each.key}"
  cidr_block        = cidrsubnet(aws_vpc.main.cidr_block, 4, each.value)
  tags              = { Name = "orders-app-${each.key}" }
}
module "db" {                                               # a module: a reusable folder of .tf files
  source         = "./modules/mysql"
  name           = "orders-${var.env}"
  subnet_ids     = [for s in aws_subnet.app : s.id]
  instance_class = var.env == "prod" ? "db.r6g.large" : "db.t4g.medium"
  multi_az       = var.env == "prod"
}
resource "aws_db_instance" "legacy" {                       # adopted from the console with an import block
  identifier          = "orders-legacy"
  engine              = "mysql"
  instance_class      = "db.t4g.medium"
  allocated_storage   = 50
  skip_final_snapshot = false
  lifecycle {
    prevent_destroy = true
    ignore_changes  = [allocated_storage]                   # storage autoscaling changes it outside Terraform
  }
}
import {
  to = aws_db_instance.legacy
  id = "orders-legacy"
}
output "db_endpoint" { value = module.db.endpoint }
output "db_password" {
  value     = module.db.password
  sensitive = true                                          # hidden in plan output, but STILL stored in plain text in the state
}
```

**What a reviewer checks here:**
- `version = "~> 6.0"` and the committed lock file mean every run uses the same provider (major upgrades are a deliberate PR).
- The **backend** stores state in S3 with encryption, versioning on the bucket (to recover a broken state) and locking. One state per service and environment (`orders/prod/…`) keeps the **blast radius** small: a mistake in one state can't touch another.
- Subnets use `for_each` over a **map of fixed network numbers**, so adding AZ `d` later or removing `b` never renumbers the others.
- `aws_db_instance.legacy` was created by hand long ago. The `import` block (Terraform 1.5+) adopts it during the next plan; `terraform plan -generate-config-out=generated.tf` can write a first draft of its configuration. `prevent_destroy` makes any plan that would delete it fail.
- `ignore_changes = [allocated_storage]` stops Terraform fighting RDS storage autoscaling. Use it sparingly: every ignored field is a field the code no longer describes.
- `sensitive = true` hides the password in plan output. **It is still in the state file in plain text**, so the state must be encrypted and access-controlled, or better, let RDS manage the password in Secrets Manager (`manage_master_user_password = true`, from memory).

## 5. Reading a plan like a reviewer
> **In one line:** count the symbols, then read every `-/+` and `-` line with the question "is this supposed to be deleted?".
>
> **Picture:** a surgeon's checklist before an operation: which organ, which side, and is anything being removed that shouldn't be.

| Symbol | Meaning | Risk |
|---|---|---|
| `+` | create | low (but costs money) |
| `~` | update in place | usually low; check the attribute |
| `-/+` | destroy, then create (replace) | **high**: downtime, data loss for databases and volumes |
| `+/-` | create, then destroy (`create_before_destroy`) | medium: needs unique names, briefly two of everything |
| `-` | destroy | **high** |
| `<=` | read a data source during apply | low |

- Text such as `# forces replacement` next to an attribute tells you **why** a resource is replaced.
- `(known after apply)` means the value doesn't exist yet (an ID). Many of them in a supposedly small change can mean something is being recreated.
- The last line, `Plan: 1 to add, 0 to change, 2 to destroy.`, is the first thing to read. A "rename" that shows destroys is missing a `moved` block.
- In CI, `terraform plan -detailed-exitcode` exits 0 (no changes), 2 (changes) or 1 (error): useful for scheduled drift detection (from memory).
- `terraform show -json tfplan` gives the plan as JSON; tools like **OPA/Conftest**, **Sentinel** or **Checkov** can then enforce rules ("no public S3 buckets", "no deletes of databases") automatically. Section 11's checker reads the same JSON.

## 6. State: the most important file you never edit by hand
> **In one line:** state maps addresses to real IDs; lose it and Terraform forgets what it owns, share it unlocked and two runs corrupt it, leak it and you leak secrets.
>
> **Picture:** the land registry office. Burn it and nobody knows who owns which plot; let two clerks write in it at once and the records clash; let anyone read it and they see everyone's private details.

- **Remote backend + locking:** every run takes the lock first. A second run waits or fails with "Error acquiring the state lock" (from memory). `terraform force-unlock <ID>` only when you're sure the other run is dead.
- **S3 locking (from memory):** Terraform 1.10+ can lock with a lock file in S3 itself (`use_lockfile = true`); older setups used a DynamoDB table, which is now deprecated.
- **Secrets:** state contains every attribute, including generated passwords and private keys. Encrypt it, restrict who can read the bucket, and prefer resources that keep secrets outside Terraform.
- **Never edit the JSON by hand.** Use the commands:
  - `terraform state list` / `state show ADDR`: look (Section 9, part 7).
  - `moved { from = …, to = … }` blocks (in code, reviewed) instead of `terraform state mv` (a manual command nobody reviews).
  - `import { to = …, id = … }` blocks instead of `terraform import`.
  - `removed { from = … lifecycle { destroy = false } }` (1.7+, from memory) to stop managing a resource without deleting it, instead of `terraform state rm`.
- **Drift:** `plan` refreshes first, so a change made in the console shows up as an update back to the code (or a create when the object was deleted). Fix drift by changing the code, or by reverting the manual change; never by ignoring the plan. `terraform plan -refresh-only` shows only what changed outside.
- **Environments:** three common layouts:
  - one folder per environment (`envs/dev`, `envs/prod`) calling shared modules: the clearest, and the most common in companies;
  - workspaces: one configuration, several states; simple, but easy to apply to the wrong one;
  - Terragrunt or HCP Terraform workspaces for many accounts.

## 7. Modules: reuse without copy-paste
> **In one line:** a module is a folder with inputs (variables) and outputs; version it, keep its interface small, and don't build a module for something used once.
>
> **Picture:** a prefabricated kitchen unit: the builder only chooses the size and colour (inputs) and gets back the water connection points (outputs).

- **Sources:** a local path (`./modules/mysql`), a Git URL with a tag (`git::https://github.com/acme/tf-modules.git//mysql?ref=v1.4.0`), or a registry (`terraform-aws-modules/vpc/aws`, version `~> 5.0`).
- **Good module habits:** variables with types, descriptions, defaults and validation; outputs for everything callers need; no provider blocks inside (the caller passes providers); a README and an example; semantic versions and a changelog.
- **Moving code into a module** changes addresses (`aws_db_instance.main` → `module.db.aws_db_instance.this`). Without a `moved` block, that is a destroy and create of the database: Section 9, part 3 shows the same thing for a rename.

## 8. Terraform in a pipeline
> **In one line:** plan on the pull request, show the plan to reviewers, apply the **same** saved plan after merge, with short-lived credentials and one run per state at a time.
>
> **Picture:** a building permit: you submit the drawing (the PR), the officer approves exactly that drawing (the plan), and the builder may build only what was approved.

1. **On a PR:** `terraform fmt -check`, `validate`, `tflint`, a security scan (Checkov, tfsec/Trivy), then `plan -out=tfplan`, and post the plan summary as a PR comment (Atlantis, HCP Terraform, or a GitHub Actions step).
2. **Policy checks** on `terraform show -json` ("no `-` on `aws_db_instance`", "every bucket encrypted").
3. **On merge:** apply the saved plan (or re-plan and require it to equal the reviewed one), in a job with an `environment` approval for prod and a `concurrency` group per state (Day 4).
4. **Credentials:** OIDC to an IAM role (Day 4, Section 7). The plan role can be read-only; only the apply role can write.
5. **Drift detection:** a nightly `plan -detailed-exitcode` that alerts on exit code 2.

## 9. Real Terraform on the box: count vs for_each, moved, prevent_destroy, validation, drift and state
> **In one line:** the traps of Sections 3–6 shown by Terraform itself.
>
> **Picture:** the driving-school simulator from the Dev Essentials index, but this time it's the real car on a closed track.

```bash
#!/bin/bash
# real Terraform 1.17.3 on the box, in throwaway folders under /tmp; only terraform_data (built in) and the hashicorp/local provider
set -e; TF=${TF:-/tmp/tf/terraform}; export TF_IN_AUTOMATION=1 CHECKPOINT_DISABLE=1; W=$(mktemp -d)
t() { "$TF" "$@" -no-color 2>&1 | grep -E '^  # |^Plan:|^No changes|Error:|^ *on main.tf|Instance cannot|prevent_destroy|must be|Invalid|validation|Success|has moved|^main.tf' | sed 's/[0-9a-f]\{8\}-[0-9a-f-]\{27\}/<uuid>/g' || true; }
sub() { cat > main.tf <<HCL
variable "azs" { default = [$1] }
locals { netnum = { a = 0, b = 1, c = 2 } }    # a fixed number per AZ, not the position in the list
resource "terraform_data" "subnet" {
  $2
  # like aws_subnet's availability_zone and cidr_block: changing either forces a new subnet
  triggers_replace = ["ap-south-1\${$3}", cidrsubnet("10.64.0.0/16", 4, local.netnum[$3])]
}
HCL
}
echo '### 1. count: remove "b" from ["a","b","c"]'; mkdir "$W/c" && cd "$W/c"
sub '"a", "b", "c"' 'count = length(var.azs)' 'var.azs[count.index]'; "$TF" init -input=false >/dev/null; "$TF" apply -auto-approve >/dev/null
sub '"a", "c"' 'count = length(var.azs)' 'var.azs[count.index]'; t plan
echo '### 2. for_each: the same change'; mkdir "$W/e" && cd "$W/e"
sub '"a", "b", "c"' 'for_each = toset(var.azs)' 'each.key'; "$TF" init -input=false >/dev/null; "$TF" apply -auto-approve >/dev/null
sub '"a", "c"' 'for_each = toset(var.azs)' 'each.key'; t plan
echo '### 2b. the netnum trap: for_each, but the CIDR is computed from the position in the list'
sed -i 's/local.netnum\[each.key\]/index(var.azs, each.key)/' main.tf; t plan
sed -i 's/index(var.azs, each.key)/local.netnum[each.key]/' main.tf
echo '### 3. rename subnet -> app_subnet, first without, then with a moved block'
sed -i 's/"subnet"/"app_subnet"/' main.tf; t plan
printf 'moved {\n  from = terraform_data.subnet\n  to   = terraform_data.app_subnet\n}\n' >> main.tf; t plan
echo '### 4. prevent_destroy'; mkdir "$W/p" && cd "$W/p"
printf 'resource "terraform_data" "db" {\n  input = "orders-db"\n  lifecycle {\n    prevent_destroy = true\n  }\n}\n' > main.tf; "$TF" init -input=false >/dev/null; "$TF" apply -auto-approve >/dev/null
sed -i 's/orders-db"/orders-db"\n  triggers_replace = "engine-8.4"/' main.tf; t plan
echo '### 5. a validation block and terraform validate'; mkdir "$W/v" && cd "$W/v"
printf 'variable "env" {\n  type = string\n  validation {\n    condition     = contains(["dev", "staging", "prod"], var.env)\n    error_message = "env must be dev, staging or prod."\n  }\n}\nresource "terraform_data" "x" { input = var.env }\n' > main.tf; "$TF" init -input=false >/dev/null
t validate; t plan -var env=production; t plan -var env=prod
echo 'resource "terraform_data" "y" { input = terraform_data.missing.id }' >> main.tf; t validate
echo '### 6. drift: a file deleted outside Terraform (hashicorp/local provider)'; mkdir "$W/d" && cd "$W/d"
printf 'resource "local_file" "cfg" {\n  filename = "${path.module}/app.properties"\n  content  = "server.port=8080\\n"\n}\n' > main.tf; "$TF" init -input=false >/dev/null; "$TF" apply -auto-approve >/dev/null
rm app.properties; t plan
echo 'server.port=9090' > app.properties; t plan
echo '### 7. state commands'; "$TF" apply -auto-approve >/dev/null; "$TF" state list; "$TF" state show -no-color local_file.cfg | grep -E 'filename|content ' | sed 's/^ *//'
cd /; rm -rf "$W"
```

Real output (Terraform 1.17.3; the script keeps only the summary lines of each command):

```text
### 1. count: remove "b" from ["a","b","c"]
  # terraform_data.subnet[1] must be replaced
  # terraform_data.subnet[2] will be destroyed
  # (because index [2] is out of range for count)
Plan: 1 to add, 0 to change, 2 to destroy.
### 2. for_each: the same change
  # terraform_data.subnet["b"] will be destroyed
  # (because key ["b"] is not in for_each map)
Plan: 0 to add, 0 to change, 1 to destroy.
### 2b. the netnum trap: for_each, but the CIDR is computed from the position in the list
  # terraform_data.subnet["b"] will be destroyed
  # (because key ["b"] is not in for_each map)
  # terraform_data.subnet["c"] must be replaced
Plan: 1 to add, 0 to change, 2 to destroy.
### 3. rename subnet -> app_subnet, first without, then with a moved block
  # terraform_data.app_subnet["a"] will be created
  # terraform_data.app_subnet["c"] will be created
  # terraform_data.subnet["a"] will be destroyed
  # (because terraform_data.subnet is not in configuration)
  # terraform_data.subnet["b"] will be destroyed
  # (because terraform_data.subnet is not in configuration)
  # terraform_data.subnet["c"] will be destroyed
  # (because terraform_data.subnet is not in configuration)
Plan: 2 to add, 0 to change, 3 to destroy.
  # terraform_data.subnet["a"] has moved to terraform_data.app_subnet["a"]
  # terraform_data.app_subnet["b"] will be destroyed
  # (because key ["b"] is not in for_each map)
  # (moved from terraform_data.subnet["b"])
  # terraform_data.subnet["c"] has moved to terraform_data.app_subnet["c"]
Plan: 0 to add, 0 to change, 1 to destroy.
### 4. prevent_destroy
  # terraform_data.db must be replaced
Plan: 1 to add, 0 to change, 1 to destroy.
Error: Instance cannot be destroyed
  on main.tf line 1:
Resource terraform_data.db has lifecycle.prevent_destroy set, but the plan
with the plan, either disable lifecycle.prevent_destroy or reduce the scope
### 5. a validation block and terraform validate
Success! The configuration is valid.
Error: Invalid value for variable
  on main.tf line 1:
env must be dev, staging or prod.
This was checked by the validation rule at main.tf:3,3-13.
  # terraform_data.x will be created
Plan: 1 to add, 0 to change, 0 to destroy.
Error: Reference to undeclared resource
  on main.tf line 9, in resource "terraform_data" "y":
### 6. drift: a file deleted outside Terraform (hashicorp/local provider)
  # local_file.cfg will be created
Plan: 1 to add, 0 to change, 0 to destroy.
  # local_file.cfg will be created
Plan: 1 to add, 0 to change, 0 to destroy.
### 7. state commands
local_file.cfg
content              = <<-EOT
filename             = "./app.properties"
```

**What it shows:**
- **Part 1 (count):** removing `"b"` from the middle shifts `"c"` into position 1, so `subnet[1]` (which was `b`) **must be replaced** with `c`'s values and `subnet[2]` is destroyed: 1 add, 2 destroy for a change that should delete one subnet. With real subnets that's a new subnet ID for `c`, and whatever runs in `c` (EKS nodes, RDS) must move.
- **Part 2 (for_each):** the same change destroys only `subnet["b"]`. This is the main reason to prefer `for_each`.
- **Part 2b (the netnum trap):** `for_each` alone is not enough: if the CIDR is computed from the AZ's **position** (`index(var.azs, each.key)`), `c`'s CIDR changes from `/20` number 2 to number 1, and `c` is still replaced. Give each AZ a fixed number.
- **Part 3 (moved):** renaming the resource without a `moved` block plans 2 creates and 3 destroys. With the block, Terraform reports "has moved to" and only the intended deletion of `b` remains.
- **Part 4 (prevent_destroy):** a change that forces replacement of the database is stopped with `Error: Instance cannot be destroyed`: the plan fails, nothing runs.
- **Part 5 (validation):** `validate` passes (it doesn't know variable values), `-var env=production` fails with the custom message, `env=prod` plans. A reference to a resource that doesn't exist fails in `validate`, without any cloud call.
- **Part 6 (drift):** a file deleted outside Terraform is planned for creation. Changing the file's content outside Terraform also gives a **create**: the `local` provider treats a file whose content no longer matches as gone (that is this provider's choice; the AWS provider would usually show an in-place update back to the code).
- **Part 7 (state):** `state list` shows the one managed address; `state show` prints its attributes from the state file.

## 10. The lab: cidrsubnet, a planner, apply order and drift
> **In one line:** the rules that decide what `plan` shows and what `apply` does first, as code checked against Terraform itself.
>
> **Picture:** taking the engine apart on a bench to see why the car behaves as it does.

```java
import java.util.*;

// Dev Essentials Day 5 lab: the rules behind `terraform plan` and `apply`, as plain Java.
// cidrsubnet/cidrhost, a planner (create / update / replace / delete / no-op) for count vs for_each, moved blocks,
// apply order with a dependency graph and a parallelism limit, and drift. Checked against real Terraform 1.17.3 (see xtf.py).
public class TfLab {
    // ---------- 1. cidrsubnet and cidrhost (IPv4) ----------
    static long ip(String s) { long v = 0; for (String p : s.split("\\.")) v = v * 256 + Integer.parseInt(p); return v; }
    static String ip(long v) { return (v >> 24 & 255) + "." + (v >> 16 & 255) + "." + (v >> 8 & 255) + "." + (v & 255); }
    static String cidrsubnet(String prefix, int newbits, long netnum) {
        String[] f = prefix.split("/"); int p = Integer.parseInt(f[1]); int np = p + newbits;
        if (np > 32) return "error: not enough address space";
        if (netnum < 0 || netnum >= (1L << newbits)) return "error: netnum out of range";
        long base = ip(f[0]) & (0xFFFFFFFFL << (32 - p)) & 0xFFFFFFFFL;         // host bits of the prefix are ignored
        return ip(base | (netnum << (32 - np))) + "/" + np;
    }
    static String cidrhost(String prefix, long hostnum) {
        String[] f = prefix.split("/"); int p = Integer.parseInt(f[1]); long size = 1L << (32 - p);
        long base = ip(f[0]) & (0xFFFFFFFFL << (32 - p)) & 0xFFFFFFFFL;
        long h = hostnum < 0 ? size + hostnum : hostnum;                         // negative counts back from the end
        if (h < 0 || h >= size) return "error: host number out of range";
        return ip(base + h);
    }

    // ---------- 2. the planner ----------
    // an item: key, input (updates in place), trig (triggers_replace: forces a new resource)
    record Item(String key, String input, String trig) {}
    static String addr(String name, boolean each, Item it, int i) { return name + (each ? "[\"" + it.key() + "\"]" : "[" + i + "]"); }
    static TreeMap<String, String> plan(String oldName, String newName, boolean movedBlock, boolean each, boolean cbd, List<Item> before, List<Item> after) {
        Map<String, Item> state = new LinkedHashMap<>(); Map<String, String> movedFrom = new HashMap<>();
        for (int i = 0; i < before.size(); i++) {
            String a = addr(oldName, each, before.get(i), i);
            if (movedBlock && !oldName.equals(newName)) { String b = addr(newName, each, before.get(i), i); movedFrom.put(b, a); a = b; }
            state.put(a, before.get(i));
        }
        TreeMap<String, String> out = new TreeMap<>();
        for (int i = 0; i < after.size(); i++) {
            Item n = after.get(i); String a = addr(newName, each, n, i); Item o = state.remove(a);
            String act = o == null ? "create" : !o.trig().equals(n.trig()) ? (cbd ? "create+delete" : "delete+create") : !o.input().equals(n.input()) ? "update" : "no-op";
            out.put(a, act + (movedFrom.containsKey(a) ? " (moved from " + movedFrom.get(a) + ")" : ""));
        }
        for (String a : state.keySet()) out.put(a, "delete");
        return out;
    }
    static String counts(Map<String, String> p) {                          // a replacement counts once in "add" and once in "destroy"
        int add = 0, ch = 0, del = 0;
        for (String v : p.values()) { String a = v.split(" ")[0]; if (a.contains("create")) add++; if (a.contains("delete")) del++; if (a.equals("update")) ch++; }
        return "Plan: " + add + " to add, " + ch + " to change, " + del + " to destroy.";
    }

    // ---------- 3. apply order: creates follow the graph, destroys go in reverse; at most `par` operations at once ----------
    static List<String> waves(Map<String, List<String>> deps, Map<String, Integer> secs, int par, boolean destroy) {
        Map<String, List<String>> before = new HashMap<>();                      // x must finish before the keys in before.get(x)
        for (var e : deps.entrySet()) for (String d : e.getValue()) {
            if (destroy) before.computeIfAbsent(e.getKey(), k -> new ArrayList<>()).add(d);   // destroy the user before what it uses
            else before.computeIfAbsent(d, k -> new ArrayList<>()).add(e.getKey());
        }
        Map<String, Integer> wait = new HashMap<>(); for (String n : deps.keySet()) wait.put(n, 0);
        for (var e : before.entrySet()) for (String n : e.getValue()) wait.merge(n, 1, Integer::sum);
        TreeSet<String> ready = new TreeSet<>(); for (var e : wait.entrySet()) if (e.getValue() == 0) ready.add(e.getKey());
        PriorityQueue<Object[]> run = new PriorityQueue<>((x, y) -> (int) x[0] != (int) y[0] ? Integer.compare((int) x[0], (int) y[0]) : ((String) x[1]).compareTo((String) y[1]));
        List<String> log = new ArrayList<>(); int now = 0;
        while (!ready.isEmpty() || !run.isEmpty()) {
            while (run.size() < par && !ready.isEmpty()) { String n = ready.pollFirst(); run.add(new Object[]{now + secs.get(n), n}); log.add(String.format("t=%3ds start %s", now, n)); }
            Object[] f = run.poll(); now = (int) f[0]; String n = (String) f[1];
            log.add(String.format("t=%3ds %s %s", now, destroy ? "destroyed" : "created", n));
            for (String m : before.getOrDefault(n, List.of())) if (wait.merge(m, -1, Integer::sum) == 0) ready.add(m);
        }
        return log;
    }

    // ---------- 4. drift: compare config, state and the real world ----------
    static String drift(String config, String state, String real) {
        if (real.equals("-")) return config.equals("-") ? "remove from state on refresh (already gone)" : "deleted outside Terraform -> plan: create";
        if (state.equals("-")) return config.equals("-") ? "unmanaged, ignored" : "exists but not in state -> create fails with 'already exists'; use an import block";
        if (config.equals("-")) return "removed from config -> plan: destroy (or a removed block to forget it)";
        if (!state.equals(real)) return config.equals(real) ? "changed outside, now equal to config -> refresh updates state, no change" : "changed outside -> plan: update back to config";
        return config.equals(state) ? "in sync -> no changes" : "config changed -> plan: update";
    }

    static List<Item> items(String spec) {                                       // "a=v1/r1,b=v1/r1"
        List<Item> l = new ArrayList<>(); if (spec.isEmpty()) return l;
        for (String s : spec.split(",")) { String[] f = s.split("[=/]"); l.add(new Item(f[0], f[1], f[2])); } return l;
    }
    static void show(String title, Map<String, String> p) { System.out.println(title); p.forEach((k, v) -> System.out.printf("  %-26s %s%n", k, v)); System.out.println("  " + counts(p)); }

    public static void main(String[] a) {
        if (a.length > 0 && a[0].equals("dump")) { dump(); return; }
        System.out.println("== 1. cidrsubnet / cidrhost ==");
        for (int i = 0; i < 3; i++) System.out.println("  cidrsubnet(\"10.64.0.0/16\", 4, " + i + ")  = " + cidrsubnet("10.64.0.0/16", 4, i) + "   private app subnet, AZ " + (char) ('a' + i));
        for (int i = 0; i < 3; i++) System.out.println("  cidrsubnet(\"10.64.0.0/16\", 8, " + (200 + i) + ") = " + cidrsubnet("10.64.0.0/16", 8, 200 + i) + "  public subnet, AZ " + (char) ('a' + i));
        System.out.println("  cidrsubnet(\"10.64.0.0/16\", 4, 16) = " + cidrsubnet("10.64.0.0/16", 4, 16));
        System.out.println("  cidrsubnet(\"10.64.0.0/16\", 20, 0) = " + cidrsubnet("10.64.0.0/16", 20, 0));
        System.out.println("  cidrhost(\"10.64.16.0/20\", 5)  = " + cidrhost("10.64.16.0/20", 5) + "   cidrhost(\"10.64.16.0/20\", -2) = " + cidrhost("10.64.16.0/20", -2));

        System.out.println("\n== 2. Remove AZ b from [a, b, c]: count vs for_each ==");
        List<Item> abc = items("a=10.64.0.0/20/1,b=10.64.16.0/20/1,c=10.64.32.0/20/1"), ac = items("a=10.64.0.0/20/1,c=10.64.32.0/20/1");
        show("count (input = the CIDR):", plan("subnet", "subnet", false, false, false, abc, ac));
        List<Item> abcR = items("a=x/10.64.0.0/20,b=x/10.64.16.0/20,c=x/10.64.32.0/20"), acR = items("a=x/10.64.0.0/20,c=x/10.64.32.0/20");
        show("count, the CIDR forces replacement (like aws_subnet's cidr_block):", plan("subnet", "subnet", false, false, false, abcR, acR));
        show("for_each over the AZ names:", plan("subnet", "subnet", false, true, false, abcR, acR));

        System.out.println("\n== 3. Rename subnet -> app_subnet ==");
        show("without a moved block:", plan("subnet", "app_subnet", false, true, false, abcR, abcR));
        show("with moved { from = subnet, to = app_subnet }:", plan("subnet", "app_subnet", true, true, false, abcR, abcR));
        show("replace with create_before_destroy (new AMI on a launch template):", plan("lt", "lt", false, false, true, items("x=v/ami-1"), items("x=v/ami-2")));

        System.out.println("\n== 4. Apply order (vpc -> subnets -> sg -> rds, eks; parallelism 2) ==");
        Map<String, List<String>> deps = new LinkedHashMap<>();
        deps.put("vpc", List.of()); deps.put("subnet_a", List.of("vpc")); deps.put("subnet_b", List.of("vpc")); deps.put("sg_db", List.of("vpc"));
        deps.put("rds", List.of("subnet_a", "subnet_b", "sg_db")); deps.put("eks", List.of("subnet_a", "subnet_b"));
        Map<String, Integer> secs = Map.of("vpc", 3, "subnet_a", 2, "subnet_b", 2, "sg_db", 2, "rds", 600, "eks", 720);
        waves(deps, secs, 2, false).forEach(s -> System.out.println("  " + s));
        System.out.println("  destroy (reverse), parallelism 10:");
        waves(deps, Map.of("vpc", 2, "subnet_a", 1, "subnet_b", 1, "sg_db", 1, "rds", 300, "eks", 400), 10, true).forEach(s -> System.out.println("  " + s));

        System.out.println("\n== 5. Drift (config / state / real) ==");
        String[][] cs = {{"t3.small", "t3.small", "t3.small"}, {"t3.large", "t3.small", "t3.small"}, {"t3.small", "t3.small", "t3.large"}, {"t3.large", "t3.small", "t3.large"},
                         {"t3.small", "t3.small", "-"}, {"t3.small", "-", "t3.small"}, {"-", "t3.small", "t3.small"}, {"-", "t3.small", "-"}};
        for (String[] c : cs) System.out.printf("  %-9s %-9s %-9s -> %s%n", c[0], c[1], c[2], drift(c[0], c[1], c[2]));
    }

    // random scenarios: 3,000 plans and 600 cidr cases, checked by xcheck.py (Python) and xtf.py (real Terraform)
    static void dump() {
        Random r = new Random(1505); StringBuilder sb = new StringBuilder(); String[] keys = {"a", "b", "c", "d", "e"};
        for (int t = 0; t < 3000; t++) {
            boolean each = r.nextBoolean(), cbd = r.nextInt(4) == 0, rename = r.nextInt(5) == 0, moved = rename && r.nextBoolean();
            List<String> ks = new ArrayList<>(List.of(keys)); Collections.shuffle(ks, r);
            List<Item> b = new ArrayList<>(), n = new ArrayList<>();
            for (String k : ks.subList(0, r.nextInt(5))) b.add(new Item(k, "v" + r.nextInt(2), "r" + r.nextInt(2)));
            Collections.shuffle(ks, r);
            for (String k : ks.subList(0, r.nextInt(5))) {
                Item old = b.stream().filter(x -> x.key().equals(k)).findFirst().orElse(null);
                n.add(old != null && r.nextInt(3) > 0 ? new Item(k, r.nextInt(3) == 0 ? "v" + r.nextInt(2) : old.input(), r.nextInt(4) == 0 ? "r" + r.nextInt(2) : old.trig()) : new Item(k, "v" + r.nextInt(2), "r" + r.nextInt(2)));
            }
            StringJoiner bs = new StringJoiner(","), ns = new StringJoiner(",");
            b.forEach(x -> bs.add(x.key() + "=" + x.input() + "/" + x.trig())); n.forEach(x -> ns.add(x.key() + "=" + x.input() + "/" + x.trig()));
            var p = plan("res", rename ? "res2" : "res", moved, each, cbd, b, n); StringJoiner pj = new StringJoiner(";"); p.forEach((k, v) -> pj.add(k + "=" + v.split(" ")[0]));
            sb.append("PLAN ").append(each ? "each" : "count").append(' ').append(cbd).append(' ').append(rename).append(' ').append(moved).append(' ')
              .append(bs.length() == 0 ? "-" : bs).append(' ').append(ns.length() == 0 ? "-" : ns).append(" | ").append(pj.length() == 0 ? "-" : pj).append('\n');
        }
        for (int t = 0; t < 600; t++) {
            String pre = (r.nextInt(4) == 0 ? r.nextInt(256) : 10) + "." + r.nextInt(256) + "." + r.nextInt(256) + "." + r.nextInt(256) + "/" + (r.nextInt(3) == 0 ? r.nextInt(33) : 8 + r.nextInt(21));
            if (r.nextBoolean()) { int nb = r.nextInt(12); long nn = r.nextInt(5) == 0 ? (1L << nb) + r.nextInt(3) - 1 : r.nextInt(1 << Math.min(nb, 12) == 0 ? 1 : 1 << Math.min(nb, 12)); sb.append("SUB ").append(pre).append(' ').append(nb).append(' ').append(nn).append(" | ").append(cidrsubnet(pre, nb, nn)).append('\n'); }
            else { int p = Integer.parseInt(pre.split("/")[1]); long size = 1L << (32 - p); long h = r.nextInt(3) == 0 ? -(r.nextInt((int) Math.min(size, 1000)) + 1) : r.nextInt((int) Math.min(size + 2, 2000)); sb.append("HOST ").append(pre).append(' ').append(h).append(" | ").append(cidrhost(pre, h)).append('\n'); }
        }
        System.out.print(sb);
    }
}
```

Real output (JDK 21):

```text
== 1. cidrsubnet / cidrhost ==
  cidrsubnet("10.64.0.0/16", 4, 0)  = 10.64.0.0/20   private app subnet, AZ a
  cidrsubnet("10.64.0.0/16", 4, 1)  = 10.64.16.0/20   private app subnet, AZ b
  cidrsubnet("10.64.0.0/16", 4, 2)  = 10.64.32.0/20   private app subnet, AZ c
  cidrsubnet("10.64.0.0/16", 8, 200) = 10.64.200.0/24  public subnet, AZ a
  cidrsubnet("10.64.0.0/16", 8, 201) = 10.64.201.0/24  public subnet, AZ b
  cidrsubnet("10.64.0.0/16", 8, 202) = 10.64.202.0/24  public subnet, AZ c
  cidrsubnet("10.64.0.0/16", 4, 16) = error: netnum out of range
  cidrsubnet("10.64.0.0/16", 20, 0) = error: not enough address space
  cidrhost("10.64.16.0/20", 5)  = 10.64.16.5   cidrhost("10.64.16.0/20", -2) = 10.64.31.254

== 2. Remove AZ b from [a, b, c]: count vs for_each ==
count (input = the CIDR):
  subnet[0]                  no-op
  subnet[1]                  update
  subnet[2]                  delete
  Plan: 0 to add, 1 to change, 1 to destroy.
count, the CIDR forces replacement (like aws_subnet's cidr_block):
  subnet[0]                  no-op
  subnet[1]                  delete+create
  subnet[2]                  delete
  Plan: 1 to add, 0 to change, 2 to destroy.
for_each over the AZ names:
  subnet["a"]                no-op
  subnet["b"]                delete
  subnet["c"]                no-op
  Plan: 0 to add, 0 to change, 1 to destroy.

== 3. Rename subnet -> app_subnet ==
without a moved block:
  app_subnet["a"]            create
  app_subnet["b"]            create
  app_subnet["c"]            create
  subnet["a"]                delete
  subnet["b"]                delete
  subnet["c"]                delete
  Plan: 3 to add, 0 to change, 3 to destroy.
with moved { from = subnet, to = app_subnet }:
  app_subnet["a"]            no-op (moved from subnet["a"])
  app_subnet["b"]            no-op (moved from subnet["b"])
  app_subnet["c"]            no-op (moved from subnet["c"])
  Plan: 0 to add, 0 to change, 0 to destroy.
replace with create_before_destroy (new AMI on a launch template):
  lt[0]                      create+delete
  Plan: 1 to add, 0 to change, 1 to destroy.

== 4. Apply order (vpc -> subnets -> sg -> rds, eks; parallelism 2) ==
  t=  0s start vpc
  t=  3s created vpc
  t=  3s start sg_db
  t=  3s start subnet_a
  t=  5s created sg_db
  t=  5s start subnet_b
  t=  5s created subnet_a
  t=  7s created subnet_b
  t=  7s start eks
  t=  7s start rds
  t=607s created rds
  t=727s created eks
  destroy (reverse), parallelism 10:
  t=  0s start eks
  t=  0s start rds
  t=300s destroyed rds
  t=300s start sg_db
  t=301s destroyed sg_db
  t=400s destroyed eks
  t=400s start subnet_a
  t=400s start subnet_b
  t=401s destroyed subnet_a
  t=401s destroyed subnet_b
  t=401s start vpc
  t=403s destroyed vpc

== 5. Drift (config / state / real) ==
  t3.small  t3.small  t3.small  -> in sync -> no changes
  t3.large  t3.small  t3.small  -> config changed -> plan: update
  t3.small  t3.small  t3.large  -> changed outside -> plan: update back to config
  t3.large  t3.small  t3.large  -> changed outside, now equal to config -> refresh updates state, no change
  t3.small  t3.small  -         -> deleted outside Terraform -> plan: create
  t3.small  -         t3.small  -> exists but not in state -> create fails with 'already exists'; use an import block
  -         t3.small  t3.small  -> removed from config -> plan: destroy (or a removed block to forget it)
  -         t3.small  -         -> remove from state on refresh (already gone)
```

**What the run shows:**
- **Part 1:** `cidrsubnet(prefix, newbits, netnum)` adds `newbits` to the prefix length and puts `netnum` in the new bits: `/16` + 4 = `/20`, number 1 = `10.64.16.0/20`. Number 16 doesn't fit in 4 bits, and `/16` + 20 is longer than 32: both are errors (as in real Terraform). `cidrhost(…, -2)` counts from the end: −1 is the last address of the block, so −2 is the one before it (`10.64.31.254`).
- **Part 2:** the planner gives the same answers as the real plans in Section 9: with `count`, an in-place field shifts (one update), a force-new field shifts (one replacement), and `for_each` only deletes `b`.
- **Part 3:** a rename without `moved` = destroy everything and create it again; with `moved` = no changes. `create_before_destroy` turns `delete+create` into `create+delete` (Terraform's JSON plan shows the actions in that order).
- **Part 4:** apply follows the graph: VPC first, then subnets and the security group (2 at a time because of `-parallelism=2`; the default is 10), then RDS and EKS together. The total is set by the slowest chain (VPC → subnets → EKS, about 12 minutes): Day 4's critical path again. **Destroy runs the graph backwards**: RDS and EKS first, the VPC last.
- **Part 5:** the drift table: which of config, state and the real world disagree decides whether the plan creates, updates, destroys or only refreshes the state.

**The independent checks** (`java TfLab dump > /tmp/d05dump.txt`, then `python3 xcheck.py`, `python3 xtf.py` with real Terraform, and the test of the test):

```python
# independent Python planner (sets and dicts, not the Java loop) on all 3,000 planner scenarios, and cidrsubnet/cidrhost with
# Python's ipaddress module on the 600 cidr cases
import sys, ipaddress
def plan(mode, cbd, ren, mv, b, n):
    its = lambda s: [] if s == '-' else [x.replace('=', '/').split('/') for x in s.split(',')]
    a = lambda nm, k, i: f'{nm}["{k}"]' if mode == 'each' else f'{nm}[{i}]'
    new = 'res2' if ren else 'res'; old_name = new if (ren and mv) else 'res'
    old = {a(old_name, k, i): (v, t) for i, (k, v, t) in enumerate(its(b))}; nw = {a(new, k, i): (v, t) for i, (k, v, t) in enumerate(its(n))}
    out = {x: 'delete' for x in old.keys() - nw.keys()}
    for x in nw.keys() - old.keys(): out[x] = 'create'
    for x in nw.keys() & old.keys():
        (ov, ot), (nv, nt) = old[x], nw[x]
        out[x] = ('create+delete' if cbd else 'delete+create') if ot != nt else 'update' if ov != nv else 'no-op'
    return ';'.join(f'{k}={v}' for k, v in sorted(out.items())) or '-'
def sub(p, nb, nn):
    net = ipaddress.ip_network(p, strict=False)
    if net.prefixlen + nb > 32 or not 0 <= nn < 2 ** nb: return 'error'
    return str(list(net.subnets(prefixlen_diff=nb))[nn]) if nb <= 12 else 'big'
def host(p, h):
    net = ipaddress.ip_network(p, strict=False); h = net.num_addresses + h if h < 0 else h
    return str(net.network_address + h) if 0 <= h < net.num_addresses else 'error'
bad = {'PLAN': 0, 'CIDR': 0}; n = {'PLAN': 0, 'CIDR': 0}
for line in open(sys.argv[1]):
    q, got = line.rstrip('\n').split(' | '); f = q.split()
    if f[0] == 'PLAN': n['PLAN'] += 1; bad['PLAN'] += plan(f[1], f[2] == 'true', f[3] == 'true', f[4] == 'true', f[5], f[6]) != got
    else:
        n['CIDR'] += 1; exp = sub(f[1], int(f[2]), int(f[3])) if f[0] == 'SUB' else host(f[1], int(f[2]))
        bad['CIDR'] += exp != ('error' if got.startswith('error') else got)
print(f"PLAN: {bad['PLAN']} of {n['PLAN']} plans differ (Python planner)")
print(f"CIDR: {bad['CIDR']} of {n['CIDR']} cidrsubnet/cidrhost answers differ (Python ipaddress)")

# xtf.py
# the strong check: all 3,000 planner scenarios and all 600 cidr cases from `java TfLab dump`, run on REAL Terraform 1.17.3
# (terraform_data, a resource built into Terraform, so no provider and no cloud): apply the "before" config, write the "after"
# config, `terraform plan -out` + `terraform show -json`, and compare every resource's actions with the Java planner's.
import sys, os, json, subprocess, tempfile, shutil
from multiprocessing import Pool
TF = os.environ.get('TF', '/tmp/tf/terraform'); ENV = dict(os.environ, TF_IN_AUTOMATION='1', CHECKPOINT_DISABLE='1')
def hcl(items, name, each, cbd, moved_from=None):
    loc = ', '.join(f'{{ key = "{k}", input = "{i}", trig = "{t}" }}' for k, i, t in items)
    ref = 'each.value' if each else 'local.items[count.index]'
    s = f'locals {{ items = [{loc}] }}\nresource "terraform_data" "{name}" {{\n'
    s += '  for_each = { for i in local.items : i.key => i }\n' if each else '  count = length(local.items)\n'
    s += f'  input = {ref}.input\n  triggers_replace = {ref}.trig\n' + ('  lifecycle {\n    create_before_destroy = true\n  }\n' if cbd else '') + '}\n'
    if moved_from: s += f'moved {{\n  from = terraform_data.{moved_from}\n  to   = terraform_data.{name}\n}}\n'
    return s
def tf(d, *a): return subprocess.run([TF, *a, '-no-color'], cwd=d, env=ENV, capture_output=True, text=True, check=True).stdout
def one(line):
    q, got = line.split(' | '); mode, cbd, ren, mv, b, n = q.split()[1:]
    its = lambda s: [] if s == '-' else [tuple(x.replace('=', '/').split('/')) for x in s.split(',')]
    d = tempfile.mkdtemp(); each, cbd = mode == 'each', cbd == 'true'
    open(f'{d}/main.tf', 'w').write(hcl(its(b), 'res', each, cbd)); tf(d, 'init', '-input=false'); tf(d, 'apply', '-auto-approve', '-input=false')
    name = 'res2' if ren == 'true' else 'res'
    open(f'{d}/main.tf', 'w').write(hcl(its(n), name, each, cbd, 'res' if mv == 'true' else None)); tf(d, 'plan', '-input=false', '-out=p')
    rc = json.loads(tf(d, 'show', '-json', 'p')).get('resource_changes', [])
    shutil.rmtree(d)
    real = ';'.join(sorted(f"{c['address'].removeprefix('terraform_data.')}={'+'.join(c['change']['actions'])}" for c in rc)) or '-'
    return real == got, line, real
if __name__ == '__main__':
    L = open(sys.argv[1]).read().split('\n')
    plans = [l for l in L if l.startswith('PLAN')]
    with Pool(6) as p: res = p.map(one, plans)
    bad = [r for r in res if not r[0]]; acts = {}
    for _, _, real in res:
        for x in real.split(';'):
            if x != '-': a = x.split('=', 1)[1]; acts[a] = acts.get(a, 0) + 1
    print(f'real terraform plan vs Java planner: {len(bad)} of {len(plans)} scenarios differ ({", ".join(f"{v} {k}" for k, v in sorted(acts.items()))} resource actions compared)')
    for b in bad[:3]: print('  DIFF', b[1], '| real:', b[2])
    cases = [l.split(' | ') for l in L if l.startswith(('SUB', 'HOST'))]
    exprs = []
    for q, _ in cases:
        f = q.split(); exprs.append(f'try(cidrsubnet("{f[1]}", {f[2]}, {f[3]}), "error")' if f[0] == 'SUB' else f'try(cidrhost("{f[1]}", {f[2]}), "error")')
    d = tempfile.mkdtemp(); open(f'{d}/main.tf', 'w').write('locals {\n  r = [\n' + ',\n'.join('    ' + e for e in exprs) + '\n  ]\n}\n')
    tf(d, 'init', '-input=false'); out = json.loads(json.loads(subprocess.run([TF, 'console'], cwd=d, env=ENV, input='jsonencode(local.r)\n', capture_output=True, text=True, check=True).stdout))
    shutil.rmtree(d)
    norm = lambda s: 'error' if s.startswith('error') else s
    cb = sum(norm(g) != o for (q, g), o in zip(cases, out))
    print(f'real terraform console vs Java cidrsubnet/cidrhost: {cb} of {len(cases)} differ ({sum(o == "error" for o in out)} are errors in both)')

# testtest.py
# test of the test: change the expected answer on 25 plan lines and 25 cidr lines; both checkers must report exactly 25 and 25
import random, subprocess, sys
R = random.Random(5); L = open(sys.argv[1]).read().split('\n')[:-1]
pl = [i for i, l in enumerate(L) if l.startswith('PLAN') and not l.endswith('| -')]; cd = [i for i, l in enumerate(L) if l.startswith(('SUB', 'HOST'))]
for i in R.sample(pl, 25): h, g = L[i].rsplit(' | ', 1); L[i] = h + ' | ' + g.replace('=no-op', '=update', 1) if '=no-op' in g else h + ' | ' + g.rsplit('=', 1)[0] + '=no-op'
for i in R.sample(cd, 25): h, g = L[i].rsplit(' | ', 1); L[i] = h + ' | ' + ('10.0.0.0/8' if g.startswith('error') else 'error: x')
open('/tmp/d05dump2.txt', 'w').write('\n'.join(L) + '\n')
a = subprocess.run(['python3', 'xcheck.py', '/tmp/d05dump2.txt'], capture_output=True, text=True).stdout.split('\n')
b = subprocess.run(['python3', 'xtf.py', '/tmp/d05dump2.txt'], capture_output=True, text=True).stdout.split('\n')
print('python:', a[0].split(' (')[0], '|', a[1].split(' (')[0])
print('real terraform:', b[0].split(' (')[0], '|', [x for x in b if x.startswith('real terraform console')][0].split(' (')[0], '(25 + 25 lines were changed)')
```

Real output:

```text
PLAN: 0 of 3000 plans differ (Python planner)
CIDR: 0 of 600 cidrsubnet/cidrhost answers differ (Python ipaddress)
real terraform plan vs Java planner: 0 of 3000 scenarios differ (3361 create, 248 create+delete, 3203 delete, 714 delete+create, 1121 no-op, 582 update resource actions compared)
real terraform console vs Java cidrsubnet/cidrhost: 0 of 600 differ (68 are errors in both)
python: PLAN: 25 of 3000 plans differ | CIDR: 25 of 600 cidrsubnet/cidrhost answers differ
real terraform: real terraform plan vs Java planner: 25 of 3000 scenarios differ | real terraform console vs Java cidrsubnet/cidrhost: 25 of 600 differ (25 + 25 lines were changed)
```

**The Java built-ins used, explained:**
- **`TreeMap`** (the plan, sorted by address): a red-black tree, a binary search tree that keeps itself balanced by recolouring and rotating nodes after inserts. `put`/`get`/`remove` are **O(log n)**; iterating gives keys in sorted order in O(n). Simple equivalent: put everything in a `HashMap`, then copy the keys to a list and `Collections.sort` it, O(n log n) once. Note that `String` order puts `app_subnet[…]` before `subnet[…]` and `subnet[10]` before `subnet[2]` (character by character), the same order the Python check uses.
- **`TreeSet.pollFirst()`** (the ready resources): removes and returns the smallest element, O(log n), so ties start in name order and the run is deterministic.
- **`PriorityQueue<Object[]>` with a comparator** (running operations by finish time, then name): a binary heap, O(log n) per `add`/`poll` (explained on Day 4).
- **`0xFFFFFFFFL << (32 - p)`**: the network mask as a `long`; `& 0xFFFFFFFFL` keeps 32 bits. With `p = 0`, the shift is by 32, which for a `long` really shifts (to `0xFFFFFFFF00000000`) and the `&` leaves 0, the correct `/0` mask. For an `int`, Java uses only the low 5 bits of the shift count, so `x << 32` is `x` again: a classic bug, and the reason the lab uses `long`.
- **`Collections.shuffle(list, random)`** (the dump): the Fisher–Yates shuffle, going from the end and swapping each position with a random earlier one, O(n). With a seeded `Random`, the "random" scenarios are the same on every run.
- **`record Item(...)`**: a final class with private final fields, a constructor, accessors, and `equals`/`hashCode`/`toString` generated from the components.

## 11. Common mistakes
| Mistake | What happens | Fix |
|---|---|---|
| Local state on a laptop | Lost or diverging state; nobody else can run | Remote backend with locking from day one |
| State readable by everyone | Passwords and keys leak | Encrypt; tight IAM on the bucket; keep secrets out of state |
| `count` over a list of named things | Removing one shifts and replaces the rest | `for_each` over a map or set with stable keys |
| Network numbers from list positions | Subnets renumbered when the list changes | A fixed map of numbers |
| Renaming or moving into a module without `moved` | Destroy and create (data loss for databases) | `moved` blocks |
| Applying without reading the plan, or re-planning at apply time | Surprises; changes nobody reviewed | `plan -out` on the PR, `apply tfplan` |
| Unpinned providers/modules | A new major version changes behaviour | `~>` constraints + committed lock file + module tags |
| Console changes to Terraform-managed resources | Drift; the next apply reverts them | Change the code; nightly drift detection |
| One giant state for everything | Slow plans; a mistake can touch everything; lock contention | Split by service and environment |
| `terraform state rm` / hand-editing JSON | Orphaned or duplicated resources | `removed`, `import`, `moved` blocks |
| `ignore_changes = all` | The code stops describing reality | Ignore only the specific fields changed by another system |
| `depends_on` everywhere | Slower, larger plans; values "known after apply" | Rely on references; `depends_on` only for hidden dependencies |
| Hard-coded account IDs, regions, AMIs | Breaks across environments | Variables, data sources (`aws_caller_identity`, `aws_ami`) |
| `force-unlock` while a run is alive | Two writers corrupt the state | Confirm the other run is dead first |

## 12. Every-corner checklist
- [ ] `required_version` and `required_providers` with `~>`; `.terraform.lock.hcl` committed.
- [ ] Remote backend: encrypted, versioned, locked; one state per service and environment.
- [ ] Variables typed, described, validated; no secrets in `.tfvars` in Git.
- [ ] `for_each` with stable keys; fixed network numbers; `count` only for 0/1.
- [ ] `prevent_destroy` on databases and buckets with data; `create_before_destroy` where a gap would hurt.
- [ ] `moved` for every rename or module move; `import` blocks to adopt; `removed` to let go.
- [ ] Sensitive outputs marked, and secrets kept out of state where possible.
- [ ] CI: `fmt -check`, `validate`, lint, security scan, plan on PR, apply the saved plan with approval, one run per state, OIDC.
- [ ] Policy checks on the JSON plan for deletes of stateful resources.
- [ ] Nightly drift detection; console changes go back into code.
- [ ] Modules versioned, with small interfaces and examples.

## 13. Interview questions with answers
1. **What is Terraform state and why is it needed?** It maps each resource address in the code to a real object's ID and last-known attributes, so Terraform knows what it owns, can compute differences quickly and knows the dependency order for deletes. Keep it remote, locked, encrypted and backed up.
2. **What happens if two engineers run `apply` at the same time?** With a locking backend, the second one fails to get the lock and waits or stops. Without locking, both can write the state and lose each other's changes, and resources can be duplicated or orphaned.
3. **count vs for_each?** `count` identifies instances by position, so removing a middle item shifts and replaces the rest; `for_each` identifies them by key, so only the removed key changes. Use `for_each` for named things, `count` for on/off.
4. **How do you rename a resource or move it into a module without recreating it?** A `moved` block from the old address to the new one; the plan shows "has moved to" and no destroy. (Older way: `terraform state mv`.)
5. **How do you bring an existing resource under Terraform?** An `import` block with the address and the real ID (optionally `-generate-config-out` to draft the code), plan until there are no changes, then apply.
6. **What is drift and how do you handle it?** Differences between the real world and the state/code caused by changes outside Terraform. `plan` shows them; fix by updating the code or reverting the manual change; detect with scheduled `plan -detailed-exitcode`.
7. **How do you manage multiple environments?** Separate folders (or workspaces) per environment with separate states and backends, sharing versioned modules; differences only through variables; promote module versions from dev to prod.
8. **How are secrets handled?** Never in code or `.tfvars` in Git; read from a secret manager or let the service generate and store them; mark outputs sensitive; and remember the state still holds values, so protect it.
9. **What does `create_before_destroy` do and when does it fail?** It creates the replacement before deleting the old object, avoiding a gap. It fails when names must be unique (two security groups with the same name), so use name prefixes.
10. **Plan vs apply in CI?** Plan on the PR with the output visible to reviewers; apply the exact saved plan after approval; prevent concurrent runs; use OIDC roles.
11. **What does `terraform init` do?** Sets up the backend, downloads providers (respecting the lock file) and modules, and prepares the `.terraform` folder.
12. **Terraform vs CloudFormation?** Terraform: many providers, HCL, its own state to manage, plan before apply. CloudFormation: AWS only, state kept by AWS, change sets, rollback on failure built in.
13. **How does Terraform decide the order of operations?** A dependency graph from references and `depends_on`; independent resources run in parallel (10 by default); destroy goes in reverse order.
14. **How would you stop a plan from deleting the production database?** `prevent_destroy`, deletion protection on the database itself, a policy check that rejects plans with `delete` on stateful resources, separate states, and required review of plans.

## 14. Scenario-based questions
1. **A PR that only "cleans up" the list of AZs shows 3 subnets and the RDS subnet group being replaced.** It uses `count` or position-based network numbers. Switch to `for_each` with fixed numbers, add `moved` blocks from `aws_subnet.app[0]` to `aws_subnet.app["a"]` and so on, and plan until only the intended change remains.
2. **`terraform apply` fails with "Error acquiring the state lock"; the holder is a CI job that was cancelled an hour ago.** Confirm in CI that no run is active, then `terraform force-unlock <lock ID>`; fix the pipeline so cancelled runs can't leave locks (no cancellation during apply, a `concurrency` group without cancel).
3. **Someone increased an RDS instance size in the console during an incident.** The next plan wants to shrink it back. Put the new size in the code (a PR), apply, and agree that incident changes are followed by a code change within a day.
4. **A security review finds a database password in `terraform.tfstate` in S3.** Restrict and audit access to the bucket, enable encryption with KMS, rotate the password, and change to `manage_master_user_password` or another approach where Terraform never sees the secret.
5. **You must move `aws_db_instance.main` into a new `module "db"`.** Add `moved { from = aws_db_instance.main, to = module.db.aws_db_instance.this }`; plan must show no destroy; add `prevent_destroy` as a seat belt.
6. **The platform team wants every developer to create their own S3 buckets with Terraform.** Offer a small module (encryption, Block Public Access, lifecycle, tags) and a policy check that rejects raw `aws_s3_bucket` without it.
7. **The plan in CI shows changes on every run even though nothing changed.** Something non-deterministic: `timestamp()` in a tag, a provider normalising a JSON policy differently from your text (use `jsonencode` or `aws_iam_policy_document`), or another system changing a field (use a targeted `ignore_changes`).
8. **A teammate wants to use `-target` to apply only their resource.** Fine as a rare emergency tool, but it skips the rest of the graph and leaves the state partly applied; the normal flow is a full plan of a small state.

## 15. Practice tasks
**Practice:** [12 problems](day-05-practice-problems.md):
- **3 estimates:** subnets carved from a VPC with `cidrsubnet`, how long an apply takes with a parallelism limit, how big a state file grows.
- **3 design questions:** a state layout for 6 services in 3 environments, bringing a hand-made AWS account under Terraform, a safe pipeline for Terraform.
- **6 Java problems:** `cidrsubnet`, `cidrhost`, a plan for `count` vs `for_each`, a version constraint (`~>`), the destroy order of a graph, and a plan summary with `prevent_destroy`.

## 16. Quick revision
- IaC = infrastructure in reviewed files; Terraform = HCL + providers + state + plan/apply.
- State maps addresses to real IDs: remote, locked, encrypted, versioned; it holds secrets.
- `plan -out` → review → `apply tfplan`; read `-/+` and `-` lines first; `Plan: x to add, y to change, z to destroy.`
- `count` = by position (shifts); `for_each` = by key (stable); fixed network numbers.
- `moved` to rename, `import` to adopt, `removed` to let go; no hand edits of state.
- `lifecycle`: `create_before_destroy`, `prevent_destroy`, `ignore_changes`, `replace_triggered_by`.
- Pin providers (`~>`) and commit the lock file; version modules.
- Order = dependency graph (parallelism 10); destroy in reverse.
- CI: fmt, validate, lint, scan, plan on PR, apply with approval, one run per state, OIDC.
- Drift: console changes show in the plan; fix in code; detect nightly.

**Revision plan:**
1. Today: write Section 4's subnets from memory with `for_each` and `cidrsubnet`.
2. Tomorrow: predict Section 9's plans before reading them.
3. In 3 days: practice problems C3, C5 and C6 again.
4. Before your next infrastructure PR: run through the Every-corner checklist.

**Next:** [Dev Essentials Day 6](INDEX.md), LLM APIs for Java developers.
