# Cloud and DevOps Day 14: Deploying a Spring Boot Service End to End

**Goal:** walk one real-shaped service, `orders-service` (Spring Boot 3, PostgreSQL, SQS), from a laptop to production on AWS, tying the previous thirteen days together: cloud-ready configuration, health checks and graceful shutdown, a small layered image, infrastructure in Terraform, Kubernetes manifests sized for real load, a CI/CD pipeline with GitOps, database migrations that don't break running pods, observability and cost, and the go-live review and day-2 runbook. Nothing here touches Docker, a cluster or a cloud account, so `docker`, `kubectl`, `terraform`, `aws` and Maven commands are marked `# not run`; the decisions are rebuilt as JDK 21 programs, and one sandbox session bumps an image tag in a GitOps manifest with real `sha256sum`, `sed` and `grep`. All prices are made-up examples.

**Facts used today:** read on 2026-12-05 from official documentation (Spring Boot reference and how-to guides, Kubernetes), no copies kept. Spring Boot property sources are considered in an order where later ones override earlier ones: default properties, config data files, OS environment variables, Java system properties, `SPRING_APPLICATION_JSON`, then command-line arguments; among config files, the packaged `application` file is overridden by the packaged profile file, then by files outside the jar. To turn a property into an environment variable name: replace dots with underscores, remove dashes, and convert to upper case (`spring.main.log-startup-info` becomes `SPRING_MAIN_LOGSTARTUPINFO`). Graceful shutdown is enabled by default with all three embedded web servers (Jetty, Reactor Netty, Tomcat); its timeout is set with `spring.lifecycle.timeout-per-shutdown-phase`. Liveness and readiness are exposed as health groups at `/actuator/health/liveness` and `/actuator/health/readiness`, and on Kubernetes Actuator takes them from the application's availability state. The Spring Boot docs recommend a `preStop` sleep so requests stop being routed to a pod that is shutting down, and show the `sleep` handler (Kubernetes 1.32 and later) or an `exec` sleep. The default layers of a Spring Boot jar are `dependencies`, `spring-boot-loader`, `snapshot-dependencies` and `application`, extracted with `java -Djarmode=tools -jar app.jar extract --layers --destination extracted`; `mvn spring-boot:build-image` builds an image without a Dockerfile. Kubernetes gives a pod a grace period to terminate that defaults to 30 seconds, and runs the `preStop` hook before the container is stopped.

## 1. The map: from commit to customer
> **In one line:** a production deployment is a chain of small, automated steps (build and test, image, scan, push, change the desired state, roll out with health checks, watch), and each earlier day of this track is one link in that chain.
>
> **Picture:** a parcel's journey: packed, labelled, scanned, loaded, delivered and signed for, with tracking at every step.

| Step | What happens | Tools | Day |
|---|---|---|---|
| Code | feature branch, pull request, review | Git, GitHub | 2 |
| Build and test | unit, slice and Testcontainers tests | Maven, JDK 21 | 8 |
| Package | a layered, non-root image | Dockerfile or buildpacks | 4, 5 |
| Scan and sign | CVEs, SBOM, signature | Trivy or Grype, cosign | 5, 8 |
| Push | immutable tag in ECR | GitHub Actions with OIDC | 8, 9 |
| Infrastructure | VPC, EKS, RDS, ECR, IAM, secrets | Terraform | 9, 11 |
| Desired state | the new tag committed to the GitOps repo | Kustomize, Argo CD | 6, 8 |
| Roll out | rolling or canary with probes and a PDB | Kubernetes, Argo Rollouts | 6, 7, 8 |
| Watch | SLOs, traces, logs, cost | Prometheus, OTel, Grafana | 12, 13 |
| Network path | Route 53, ALB, Ingress, Service, pod | AWS Load Balancer Controller | 3, 6, 9 |

The service we deploy:

| Item | Value |
|---|---|
| Service | `orders-service`: REST API for placing and reading orders, publishes `OrderPlaced` to SQS |
| Runtime | Spring Boot 3, Java 21, Actuator, Micrometer, Flyway |
| Data | Amazon RDS for PostgreSQL in private subnets, password in Secrets Manager |
| Platform | Amazon EKS across 3 AZs, AWS Load Balancer Controller, Argo CD |
| Targets | 99.9% availability, p95 under 300 ms, peak 1,200 requests per second |

## 2. Make the app cloud-ready: configuration
> **In one line:** one image for every environment: defaults live in `application.yml`, environment differences come from a profile and environment variables set by the platform, secrets come from a secrets store, and nothing environment-specific is baked into the image.
>
> **Picture:** one model of car shipped to every country, with only the number plate and the driver's seat setting changed on arrival.

The rules that keep configuration sane:

| Rule | Why |
|---|---|
| Same image in dev, staging and prod | what you tested is what you run |
| Defaults in `application.yml`, overrides from the platform | the code is readable; the environment is explicit |
| Environment variables for per-environment values | Kubernetes, ECS and Lambda all set them easily |
| Secrets from Secrets Manager (or an operator syncing them), never in Git | rotation and audit (Day 13) |
| Kebab-case property names in files, upper-case underscores in env vars | the documented relaxed binding rules |
| Fail fast on missing required config (`@Validated` properties) | a broken pod never becomes ready |

Which value wins? Spring Boot looks at sources in order and later ones override earlier ones. This program resolves four properties the way Spring would for the production pod, including the environment-variable naming rule:

```java
import java.util.*;                                                             // Map, LinkedHashMap, List
public class ConfigPrecedence {                                                 // which property source wins
    static String envName(String key) { return key.replace(".", "_").replace("-", "").toUpperCase(); } // the documented rule
    public static void main(String[] args) {                                    // sources from lowest to highest priority
        Map<String, Map<String, String>> sources = new LinkedHashMap<>();       // keeps the order
        sources.put("application.yml (in jar)", Map.of("server.port", "8080", "orders.payment.read-timeout", "2s", "logging.level.root", "INFO", "spring.datasource.url", "jdbc:postgresql://localhost:5432/orders")); // defaults
        sources.put("application-prod.yml (in jar)", Map.of("spring.datasource.url", "jdbc:postgresql://orders-db.internal:5432/orders", "logging.level.root", "WARN")); // the prod profile
        sources.put("environment variables", Map.of("ORDERS_PAYMENT_READTIMEOUT", "3s", "LOGGING_LEVEL_ROOT", "INFO")); // set in the Deployment
        sources.put("command line", Map.of("server.port", "8081"));             // container args
        for (String key : List.of("server.port", "orders.payment.read-timeout", "logging.level.root", "spring.datasource.url")) { // the properties we care about
            String value = null, from = null;                                   // the winner so far
            for (var s : sources.entrySet()) {                                  // later sources override earlier ones
                String k = s.getKey().startsWith("environment") ? envName(key) : key; // env vars use the converted name
                if (s.getValue().containsKey(k)) { value = s.getValue().get(k); from = s.getKey(); } // found here: it wins so far
            }                                                                   // end sources
            System.out.printf("%-28s = %-48s from %s%n", key, value, from);     // the effective value
        }                                                                       // end keys
        System.out.println("env name for orders.payment.read-timeout: " + envName("orders.payment.read-timeout")); // dots to _, dashes removed
    }                                                                           // end main
}                                                                               // end class
```

```text
server.port                  = 8081                                             from command line
orders.payment.read-timeout  = 3s                                               from environment variables
logging.level.root           = INFO                                             from environment variables
spring.datasource.url        = jdbc:postgresql://orders-db.internal:5432/orders from application-prod.yml (in jar)
env name for orders.payment.read-timeout: ORDERS_PAYMENT_READTIMEOUT
```

Note `logging.level.root`: the prod profile set `WARN`, but someone left `LOGGING_LEVEL_ROOT=INFO` in the Deployment, and environment variables beat config files. When a setting "doesn't take effect", walk the sources from highest to lowest (Actuator's `/actuator/env`, protected, shows the winning source).

The application's own configuration:

```yaml
spring:
  application:
    name: orders-service
  lifecycle:
    timeout-per-shutdown-phase: 20s           # finish in-flight requests on SIGTERM (graceful shutdown is on by default)
  datasource:
    url: jdbc:postgresql://localhost:5432/orders
    hikari:
      maximum-pool-size: 10                   # per pod; pods x pool must fit the database's connection limit
  flyway:
    enabled: true                             # migrations run at startup (section 8)
server:
  port: 8080
management:
  server:
    port: 8081                                # Actuator on its own port, not exposed through the Ingress
  endpoints:
    web:
      exposure:
        include: health,info,prometheus
  endpoint:
    health:
      probes:
        enabled: true                         # /actuator/health/liveness and /readiness
  observations:
    key-values:
      application: orders-service
logging:
  structured:
    format:
      console: ecs                            # JSON logs with trace IDs (Day 12)
orders:
  payment:
    read-timeout: 2s                          # every remote call has a timeout (Day 13)
```

## 3. Health, shutdown and the JVM in a container
> **In one line:** readiness says "send me traffic", liveness says "I'm not stuck, don't restart me"; on shutdown the pod must first leave the load balancer (a `preStop` sleep), then let Spring finish in-flight requests, all inside Kubernetes' grace period; and the JVM must size its heap from the container limit.
>
> **Picture:** a shop closing for the night: turn the sign to "closed" first, serve the customers already inside, then lock the door before the security guard's deadline.

| Concern | Setting | Typical value |
|---|---|---|
| Readiness probe | `/actuator/health/readiness` on the management port | period 5 s, failure threshold 3 |
| Liveness probe | `/actuator/health/liveness`; never include the database | period 10 s, failure threshold 3 |
| Slow start | `startupProbe` on liveness, or a generous initial delay | up to 2 minutes for a cold JVM |
| Leave the load balancer first | `preStop` sleep | 10 s |
| Finish in-flight requests | `spring.lifecycle.timeout-per-shutdown-phase` | 20 s |
| Hard deadline | `terminationGracePeriodSeconds` | 30 s (the default) or more |
| Heap from the container limit | `-XX:MaxRAMPercentage=75` | leaves room for metaspace, threads, buffers (Day 4) |

The order matters: on deletion Kubernetes runs `preStop`, then sends SIGTERM; the grace period counts from the start, so `preStop` + Spring's shutdown timeout + a few seconds for the JVM to exit must fit inside it. This program checks four candidate pod configurations:

```java
import java.util.*;                                                             // List
public class ShutdownBudget {                                                   // lint shutdown timing in a pod spec
    record Cfg(String name, int preStop, int springTimeout, int grace, boolean probeHitsDb) {} // seconds, plus one probe smell
    public static void main(String[] args) {                                    // four candidate configurations
        List<Cfg> cfgs = List.of(new Cfg("recommended", 10, 20, 35, false),     // fits with margin
            new Cfg("no preStop", 0, 20, 30, false),                            // still in the endpoints when SIGTERM lands
            new Cfg("too long", 15, 30, 30, false),                             // killed mid-request
            new Cfg("db in liveness", 10, 20, 35, true));                       // restarts every pod when the database blips
        int jvmExit = 3;                                                        // seconds to close pools and exit (measured)
        for (Cfg c : cfgs) {                                                    // check each one
            List<String> issues = new ArrayList<>();                            // problems found
            int need = c.preStop() + c.springTimeout() + jvmExit;               // worst-case shutdown time
            if (c.preStop() < 5) issues.add("preStop under 5 s: requests still routed after SIGTERM"); // endpoint removal lags
            if (need > c.grace()) issues.add("needs " + need + " s but grace is " + c.grace() + " s: SIGKILL mid-request"); // over budget
            if (c.probeHitsDb()) issues.add("liveness checks the database: one DB blip restarts every pod"); // cascading restarts
            System.out.printf("%-15s preStop %2d + spring %2d + exit %d = %2d s, grace %2d s -> %s%n", c.name(), c.preStop(), c.springTimeout(), jvmExit, need, c.grace(), issues.isEmpty() ? "OK" : String.join("; ", issues)); // verdict
        }                                                                       // end loop
    }                                                                           // end main
}                                                                               // end class
```

```text
recommended     preStop 10 + spring 20 + exit 3 = 33 s, grace 35 s -> OK
no preStop      preStop  0 + spring 20 + exit 3 = 23 s, grace 30 s -> preStop under 5 s: requests still routed after SIGTERM
too long        preStop 15 + spring 30 + exit 3 = 48 s, grace 30 s -> needs 48 s but grace is 30 s: SIGKILL mid-request
db in liveness  preStop 10 + spring 20 + exit 3 = 33 s, grace 35 s -> liveness checks the database: one DB blip restarts every pod
```

Day 7's `TerminationRace` showed why the `preStop` sleep exists: endpoint removal and SIGTERM happen at the same time, so without a pause the pod stops accepting connections while load balancers still send it traffic. The JVM side was Day 4's `HeapFit`: with a 1 GiB limit and `MaxRAMPercentage=75`, the heap gets 768 MiB and the rest covers metaspace, thread stacks and direct buffers.

## 4. The image
> **In one line:** build a small, non-root image whose layers change in the order things change (JRE, dependencies, loader, your code), so a code change ships a few hundred kilobytes; either a multi-stage Dockerfile with Spring Boot's layer extraction or `spring-boot:build-image` gets you there.
>
> **Picture:** a moving van loaded with the furniture you never move at the back and the boxes you open daily by the door.

```dockerfile
# Build stage: compile and test once, in CI
FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY .mvn .mvn
COPY mvnw pom.xml ./
RUN ./mvnw -q dependency:go-offline          # dependency layer cached until pom.xml changes
COPY src src
RUN ./mvnw -q package -DskipTests            # tests already ran in an earlier CI job
RUN java -Djarmode=tools -jar target/orders-service.jar extract --layers --destination extracted

# Runtime stage: JRE only, non-root, layers from least to most often changed
FROM eclipse-temurin:21-jre
RUN useradd --system --uid 10001 app
WORKDIR /app
COPY --from=build /src/extracted/dependencies/ ./
COPY --from=build /src/extracted/spring-boot-loader/ ./
COPY --from=build /src/extracted/snapshot-dependencies/ ./
COPY --from=build /src/extracted/application/ ./
USER 10001
EXPOSE 8080 8081
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "orders-service.jar"]
```

| Choice | Why |
|---|---|
| JRE base, not JDK | smaller, fewer CVEs |
| Layer order: dependencies, loader, snapshots, application | a code change rebuilds and pushes only the last layer (Day 4's `SpringLayers`) |
| Non-root numeric user | Kubernetes `runAsNonRoot` can verify it (Day 5) |
| Exec-form `ENTRYPOINT` | Java is PID 1 and receives SIGTERM directly (Day 4's `StopSignal`) |
| Immutable tags (version plus content hash), deploy by digest when possible | what was tested is exactly what runs |
| `.dockerignore` excluding `target/`, `.git/` | small build context (Day 4's `ContextSize`) |

Building, scanning and pushing (not run here; CI does this):

```bash
# not run: needs Docker, a registry and AWS credentials
./mvnw -q verify                                              # unit and Testcontainers tests
docker build -t orders-service:1.4.3 .                       # the Dockerfile above
trivy image --exit-code 1 --severity CRITICAL orders-service:1.4.3   # fail on critical CVEs
aws ecr get-login-password --region eu-west-1 | docker login --username AWS --password-stdin 123456789012.dkr.ecr.eu-west-1.amazonaws.com   # log in to ECR
docker tag orders-service:1.4.3 123456789012.dkr.ecr.eu-west-1.amazonaws.com/orders:1.4.3   # name it for the registry
docker push 123456789012.dkr.ecr.eu-west-1.amazonaws.com/orders:1.4.3   # upload the layers that changed
```

## 5. Infrastructure with Terraform
> **In one line:** everything the service needs outside Kubernetes (ECR repository, SQS queue, the database secret, an IAM role the pods assume through EKS Pod Identity) is declared in Terraform next to the shared platform (VPC, EKS, RDS), planned in pull requests and applied by the pipeline.
>
> **Picture:** an architect's drawing approved before the builders arrive, instead of builders improvising on site.

```hcl
resource "aws_ecr_repository" "orders" {
  name                 = "orders"
  image_tag_mutability = "IMMUTABLE"            # a tag can never point to different bits

  image_scanning_configuration {
    scan_on_push = true
  }
}

resource "aws_sqs_queue" "order_placed" {
  name                       = "order-placed"
  visibility_timeout_seconds = 60
  redrive_policy = jsonencode({
    deadLetterTargetArn = aws_sqs_queue.order_placed_dlq.arn
    maxReceiveCount     = 5
  })
}

resource "aws_sqs_queue" "order_placed_dlq" {
  name = "order-placed-dlq"
}

resource "aws_secretsmanager_secret" "orders_db" {
  name = "prod/orders/db"                       # value set and rotated outside Terraform state
}

data "aws_iam_policy_document" "pods_assume" {
  statement {
    actions = ["sts:AssumeRole", "sts:TagSession"]
    principals {
      type        = "Service"
      identifiers = ["pods.eks.amazonaws.com"]
    }
  }
}

resource "aws_iam_role" "orders" {
  name               = "orders-service"
  assume_role_policy = data.aws_iam_policy_document.pods_assume.json
}

data "aws_iam_policy_document" "orders" {
  statement {
    actions   = ["sqs:SendMessage"]
    resources = [aws_sqs_queue.order_placed.arn]
  }
  statement {
    actions   = ["secretsmanager:GetSecretValue"]
    resources = [aws_secretsmanager_secret.orders_db.arn]
  }
}

resource "aws_iam_role_policy" "orders" {
  role   = aws_iam_role.orders.id
  policy = data.aws_iam_policy_document.orders.json
}

resource "aws_eks_pod_identity_association" "orders" {
  cluster_name    = var.cluster_name
  namespace       = "orders"
  service_account = "orders-service"
  role_arn        = aws_iam_role.orders.arn
}
```

Least privilege is built in: the pods can send to one queue and read one secret, nothing else (Day 13). The secret's value is never written in Terraform, so it never lands in state (Day 11).

```bash
# not run: needs Terraform, AWS credentials and a real backend
terraform fmt -check                     # formatting gate in CI
terraform init                           # S3 backend with state locking (Day 11)
terraform plan -out=orders.tfplan        # reviewed in the pull request
terraform apply orders.tfplan            # exactly the reviewed plan
```

## 6. Kubernetes manifests and capacity
> **In one line:** a Deployment with probes, resources, a `preStop` sleep and a service account; a Service; an HPA with a floor that survives losing an AZ; a PodDisruptionBudget; and replica numbers that come from a load test, not a guess.
>
> **Picture:** a restaurant rota: enough cooks for the Friday rush even if one kitchen closes, and never everyone on break at once.

```yaml
apiVersion: apps/v1
kind: Deployment
metadata:
  name: orders-service
  namespace: orders
spec:
  replicas: 6                                   # the HPA takes over after the first apply
  strategy:
    rollingUpdate: { maxSurge: 25%, maxUnavailable: 0 }
  selector:
    matchLabels: { app: orders-service }
  template:
    metadata:
      labels: { app: orders-service }
    spec:
      serviceAccountName: orders-service        # linked to the IAM role by Pod Identity
      terminationGracePeriodSeconds: 35
      topologySpreadConstraints:
        - maxSkew: 1
          topologyKey: topology.kubernetes.io/zone
          whenUnsatisfiable: DoNotSchedule
          labelSelector:
            matchLabels: { app: orders-service }
      securityContext: { runAsNonRoot: true, runAsUser: 10001 }
      containers:
        - name: orders
          image: 123456789012.dkr.ecr.eu-west-1.amazonaws.com/orders:1.4.3
          ports: [{ containerPort: 8080 }, { containerPort: 8081, name: management }]
          env:
            - { name: SPRING_PROFILES_ACTIVE, value: prod }
          resources:
            requests: { cpu: "500m", memory: 1Gi }
            limits: { memory: 1Gi }               # memory limit = request; no CPU limit to avoid throttling
          readinessProbe:
            httpGet: { path: /actuator/health/readiness, port: management }
            periodSeconds: 5
            failureThreshold: 3
          livenessProbe:
            httpGet: { path: /actuator/health/liveness, port: management }
            periodSeconds: 10
            failureThreshold: 3
          startupProbe:
            httpGet: { path: /actuator/health/liveness, port: management }
            periodSeconds: 5
            failureThreshold: 24                # up to 2 minutes to start
          lifecycle:
            preStop:
              sleep: { seconds: 10 }            # leave the load balancer before SIGTERM
          securityContext: { readOnlyRootFilesystem: true, allowPrivilegeEscalation: false }
---
apiVersion: autoscaling/v2
kind: HorizontalPodAutoscaler
metadata: { name: orders-service, namespace: orders }
spec:
  scaleTargetRef: { apiVersion: apps/v1, kind: Deployment, name: orders-service }
  minReplicas: 6
  maxReplicas: 24
  metrics:
    - type: Resource
      resource: { name: cpu, target: { type: Utilization, averageUtilization: 70 } }
---
apiVersion: policy/v1
kind: PodDisruptionBudget
metadata: { name: orders-service, namespace: orders }
spec:
  maxUnavailable: 1
  selector:
    matchLabels: { app: orders-service }
```

Where do 6 and 24 come from? A load test found that one pod serves 200 requests per second at p95 under 300 ms; plan at 70% of that. This program turns the targets into replica counts, including losing one of three AZs and the database connection budget:

```java
public class CapacityPlan {                                                     // replicas from a load test, not a guess
    static int ceilDiv(int a, int b) { return (a + b - 1) / b; }                // whole-number ceiling
    static int azSafe(int need) { int t = ceilDiv(need * 3, 2); return ceilDiv(t, 3) * 3; } // 2 of 3 AZs must carry it; spread evenly
    public static void main(String[] args) {                                    // made-up but realistic numbers
        int perPodMax = 200, plannedPct = 70;                                   // load test result and planning headroom
        int perPod = perPodMax * plannedPct / 100;                              // 140 requests/s per pod in the plan
        int peak = 1200, normal = 400;                                          // requests per second
        int needPeak = ceilDiv(peak, perPod), needNormal = ceilDiv(normal, perPod); // pods without AZ loss
        int minReplicas = azSafe(needNormal), peakReplicas = azSafe(needPeak);  // survive losing one AZ
        int maxReplicas = ceilDiv(peakReplicas * 3, 2) / 3 * 3 + 3;             // about 1.5x the peak plan for surprises
        System.out.printf("per pod %d rps planned; peak needs %d pods, %d AZ-safe; normal needs %d, %d AZ-safe%n", perPod, needPeak, peakReplicas, needNormal, minReplicas); // the plan
        System.out.printf("HPA min %d, max %d%n", minReplicas, maxReplicas);     // the manifest values
        int pool = 10, dbMax = 400, reserved = 50;                              // Hikari pool per pod, database limit, admin and other apps
        int worst = (maxReplicas + maxReplicas / 4) * pool;                     // during a rollout maxSurge 25% adds pods
        System.out.printf("DB connections at max scale during a rollout: %d of %d usable -> %s%n", worst, dbMax - reserved, worst <= dbMax - reserved ? "OK" : "TOO MANY: shrink the pool or add a proxy"); // connection budget
    }                                                                           // end main
}                                                                               // end class
```

```text
per pod 140 rps planned; peak needs 9 pods, 15 AZ-safe; normal needs 3, 6 AZ-safe
HPA min 6, max 24
DB connections at max scale during a rollout: 300 of 350 usable -> OK
```

The connection check is the one people forget: every pod opens its own pool, so autoscaling the app can exhaust the database. Options when it doesn't fit: smaller pools (most services need far fewer connections than threads), RDS Proxy, or a lower HPA maximum.

## 7. The pipeline: CI builds, GitOps deploys
> **In one line:** CI (GitHub Actions) tests, builds, scans and pushes an immutable image using short-lived AWS credentials from OIDC, then commits the new tag to the GitOps repository; Argo CD sees the commit and makes the cluster match, so every deployment is a reviewed, revertible Git change.
>
> **Picture:** the kitchen cooks and plates the dish; the waiter only carries what the order slip says, and the slip is kept.

```yaml
name: orders-service
on:
  push:
    branches: [main]
permissions:
  id-token: write                               # OIDC token for AWS (Day 8)
  contents: read
jobs:
  build:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with: { distribution: temurin, java-version: "21", cache: maven }
      - run: ./mvnw -q verify                   # unit and Testcontainers tests
      - uses: aws-actions/configure-aws-credentials@v4
        with:
          role-to-assume: arn:aws:iam::123456789012:role/ci-orders-push
          aws-region: eu-west-1
      - uses: aws-actions/amazon-ecr-login@v2
      - run: |
          TAG=1.4.${{ github.run_number }}-${GITHUB_SHA::7}
          docker build -t $ECR/orders:$TAG .
          trivy image --exit-code 1 --severity CRITICAL $ECR/orders:$TAG
          docker push $ECR/orders:$TAG
          echo "TAG=$TAG" >> $GITHUB_ENV
        env: { ECR: 123456789012.dkr.ecr.eu-west-1.amazonaws.com }
      - run: ./scripts/bump-gitops.sh orders "$TAG"   # commits the new tag to the GitOps repo
```

What the bump step does, run here on a local copy of a manifest with real `sha256sum`, `sed` and `grep`:

```bash
# sandbox: bump the image tag in a GitOps manifest the way the CI job does
printf '%s\n' 'apiVersion: apps/v1' 'kind: Deployment' 'metadata:' '  name: orders-service' 'spec:' '  template:' '    spec:' '      containers:' '        - name: orders' '          image: 123456789012.dkr.ecr.eu-west-1.amazonaws.com/orders:1.4.2' > deployment.yaml  # the manifest in the GitOps repo
printf 'orders-service 1.4.3 build output' > orders-service.jar  # stand-in for the built artifact
hash=$(sha256sum orders-service.jar | cut -c1-12)  # a content hash, like the start of an image digest
sed -i "s|orders:1.4.2|orders:1.4.3-$hash|" deployment.yaml  # point the Deployment at the new image
grep -n 'image:' deployment.yaml  # what Argo CD will roll out after the commit
echo "lines still on 1.4.2: $(grep -cF '1.4.2' deployment.yaml)"  # the old tag is gone
```

```text
10:          image: 123456789012.dkr.ecr.eu-west-1.amazonaws.com/orders:1.4.3-c1c2a2df3ffb
lines still on 1.4.2: 0
```

After the commit, Argo CD syncs: the Deployment's pod template changed, so Kubernetes starts a rolling update (or Argo Rollouts runs the canary steps from Day 8). Rolling back is `git revert` of that commit; Argo CD rolls the old tag back out the same way.

## 8. Database migrations without downtime
> **In one line:** during a rolling deploy old and new pods run at the same time against one database, so every schema change must work with both: expand first (add, never rename or drop), deploy code that handles both, backfill, then contract (drop the old) only when no running or rollback version needs it.
>
> **Picture:** moving house while still living there: set up the new kitchen before you take apart the old one, and keep the old one until you're sure you won't move back.

Renaming `customer_name` to `full_name` with Flyway migrations run at startup:

```java
import java.util.*;                                                             // Map, Set, List
public class ExpandContract {                                                   // are all running versions compatible with the schema?
    static final Map<String, Set<String>> NEEDS = Map.of(                       // columns each app version reads or writes
        "v1", Set.of("id", "customer_name"),                                    // the old code
        "v2", Set.of("id", "customer_name", "full_name"),                       // writes both, reads full_name with fallback
        "v3", Set.of("id", "full_name"));                                       // the new code only
    record Phase(String what, Set<String> schema, List<String> running) {}      // a moment during the change
    static void check(String plan, List<Phase> phases) {                        // print each phase's verdict
        System.out.println(plan + ":");                                         // plan title
        for (Phase p : phases) {                                                // each moment in order
            List<String> broken = new ArrayList<>();                            // versions missing a column
            for (String v : p.running()) if (!p.schema().containsAll(NEEDS.get(v))) broken.add(v); // needs a column that isn't there
            System.out.printf("  %-44s %s%n", p.what(), broken.isEmpty() ? "ok" : "BROKEN for " + broken); // verdict
        }                                                                       // end phases
    }                                                                           // end check
    public static void main(String[] args) {                                    // two plans for the same rename
        Set<String> old = Set.of("id", "customer_name"), both = Set.of("id", "customer_name", "full_name"), renamed = Set.of("id", "full_name"); // schema states
        check("rename in one release", List.of(new Phase("V5 renames the column; v1 and v3 running", renamed, List.of("v1", "v3")), // mid-rollout
            new Phase("rollout finished; v3 only", renamed, List.of("v3"))));    // fine only at the end
        check("expand and contract", List.of(new Phase("V5 adds full_name; v1 and v2 running", both, List.of("v1", "v2")), // expand
            new Phase("backfill done; v2 only", both, List.of("v2")),           // data copied
            new Phase("v3 rolling out; v2 and v3 running", both, List.of("v2", "v3")), // new code
            new Phase("rollback to v2 before the drop", both, List.of("v2")),   // still safe
            new Phase("V7 drops customer_name; v3 only", renamed, List.of("v3")), // contract
            new Phase("rollback to v2 after the drop", renamed, List.of("v2"))));  // why we wait before dropping
        System.out.println("unchanged schema with v1: " + (old.containsAll(NEEDS.get("v1")) ? "ok" : "BROKEN")); // the starting point
    }                                                                           // end main
}                                                                               // end class
```

```text
rename in one release:
  V5 renames the column; v1 and v3 running     BROKEN for [v1]
  rollout finished; v3 only                    ok
expand and contract:
  V5 adds full_name; v1 and v2 running         ok
  backfill done; v2 only                       ok
  v3 rolling out; v2 and v3 running            ok
  rollback to v2 before the drop               ok
  V7 drops customer_name; v3 only              ok
  rollback to v2 after the drop                BROKEN for [v2]
unchanged schema with v1: ok
```

Rules that follow: never rename or drop in the same release that stops using a column; add new columns as nullable or with a default; backfill large tables in batches outside the startup migration; make the contract step its own later release, after the rollback window; and test migrations against a copy of production-sized data, because a long table lock is downtime too.

## 9. Observability, SLOs and cost for the service
> **In one line:** before launch the service needs the Day 12 wiring (metrics, JSON logs with trace IDs, traces through SQS, a dashboard, SLO burn-rate alerts with runbooks) and the Day 13 habits (tags, a budget, a cost per order you can watch).
>
> **Picture:** a new car leaves the factory with its dashboard, its service book and its fuel-economy sticker, not just an engine.

| Signal | What `orders-service` provides |
|---|---|
| Metrics | `/actuator/prometheus`: request rate, errors, latency histograms, JVM, Hikari pool, SQS sends |
| Logs | ECS JSON to stdout with `trace.id`, shipped by Fluent Bit; 14 days hot |
| Traces | OTel Java agent, OTLP to the Collector; context in SQS message attributes |
| Dashboard | golden signals per endpoint, pool use, queue age, links to logs and traces |
| SLOs | 99.9% successful `POST /orders`; 95% under 300 ms; 30-day window |
| Alerts | burn rate 14.4 (1 h and 5 m) and 6 (6 h and 30 m) page; 1 over 3 days opens a ticket; DLQ depth above 0 opens a ticket |
| Cost | tags `team=orders, service=orders-service, env=prod`; budget with forecast alert; cost per 1,000 orders on the dashboard |

A first monthly estimate for the service's share of the platform (made-up prices, the shape matters more than the numbers):

```java
import java.util.*;                                                             // List, Comparator
public class MonthlyCost {                                                      // the service's monthly bill, line by line
    record Line(String item, long cents) {}                                     // one cost line
    public static void main(String[] args) {                                    // made-up prices in cents
        List<Line> lines = new ArrayList<>(List.of(                             // estimate per month (730 hours)
            new Line("EKS nodes (3 x 0.20/h)", 3L * 20 * 730),                  // one node per AZ for this service's pods
            new Line("RDS Multi-AZ (2 x 0.30/h)", 2L * 30 * 730),               // primary and standby
            new Line("Load balancer share", 2500),                              // the shared ALB, split by traffic
            new Line("NAT and data transfer", 4000),                            // after S3 and ECR endpoints
            new Line("Metrics and traces", 3500),                               // after tail sampling
            new Line("Logs (30 GB x 0.50)", 30L * 50),                          // INFO only, 14 days hot
            new Line("SQS (26 M requests x 0.40/M)", 26L * 40),                 // sends, receives and deletes
            new Line("ECR storage", 200),                                       // images with a lifecycle rule
            new Line("Secrets Manager", 40)));                                  // one secret
        lines.sort(Comparator.comparingLong(Line::cents).reversed());           // biggest first
        long total = lines.stream().mapToLong(Line::cents).sum();               // the whole bill
        for (Line l : lines) System.out.printf("%-30s %8.2f %5.1f%%%n", l.item(), l.cents() / 100.0, 100.0 * l.cents() / total); // each line and its share
        System.out.printf("%-30s %8.2f%n", "total", total / 100.0);             // the sum
        long orders = 3_000_000;                                                // orders per month
        System.out.printf("cost per 1000 orders: %.2f%n", total / 100.0 / (orders / 1000.0)); // unit cost to track
    }                                                                           // end main
}                                                                               // end class
```

```text
EKS nodes (3 x 0.20/h)           438.00  43.6%
RDS Multi-AZ (2 x 0.30/h)        438.00  43.6%
NAT and data transfer             40.00   4.0%
Metrics and traces                35.00   3.5%
Load balancer share               25.00   2.5%
Logs (30 GB x 0.50)               15.00   1.5%
SQS (26 M requests x 0.40/M)      10.40   1.0%
ECR storage                        2.00   0.2%
Secrets Manager                    0.40   0.0%
total                           1003.80
cost per 1000 orders: 0.33
```

Compute and the database are nearly 90% of it, so those are where reviews pay off: rightsizing pod requests (fewer nodes), Savings Plans for the node baseline, and checking whether the database instance is bigger than the load needs. The unit cost is the number to watch month by month (Day 13).

## 10. Go-live review and day 2
> **In one line:** launch only after a production readiness review in which every blocking item is proven, not promised; afterwards, day 2 is about rollbacks through Git, runbooks for the likely failures, and regular drills.
>
> **Picture:** a pilot's pre-flight checklist: a single "no" on a critical item and the plane stays at the gate.

```java
import java.util.*;                                                             // List
public class ReadinessReview {                                                  // go or no-go before launch
    record Check(String name, boolean blocking, boolean passed) {}              // one review item
    static void review(String when, List<Check> checks) {                       // print a verdict
        List<String> blockers = new ArrayList<>(), warnings = new ArrayList<>(); // failed items
        for (Check c : checks) if (!c.passed()) (c.blocking() ? blockers : warnings).add(c.name()); // sort the failures
        long passed = checks.stream().filter(Check::passed).count();            // how many are done
        System.out.printf("%s: %d/%d passed -> %s%n", when, passed, checks.size(), blockers.isEmpty() ? "GO" : "NO-GO, blocked by " + blockers); // the verdict
        if (!warnings.isEmpty()) System.out.println("  follow-ups with owners and dates: " + warnings); // not blocking, but tracked
    }                                                                           // end review
    public static void main(String[] args) {                                    // the review twice
        List<Check> first = List.of(new Check("SLOs and burn-rate alerts", true, true), new Check("runbooks linked from alerts", true, true), // observability
            new Check("load test at 1.5x peak", true, true), new Check("rollback tested", true, true), // performance and safety
            new Check("restore drill with measured RTO and RPO", true, false), new Check("PDB and zone spread", true, true), // resilience
            new Check("on-call rota", true, true), new Check("dashboards linked to traces", false, true), // people and tools
            new Check("secret rotation enabled", false, false), new Check("budget and cost tags", false, true)); // security and cost
        review("Monday review", first);                                         // one blocker left
        List<Check> second = new ArrayList<>();                                 // after the drill
        for (Check c : first) second.add(c.name().startsWith("restore") ? new Check(c.name(), true, true) : c); // the drill passed
        review("Wednesday review", second);                                     // ready
    }                                                                           // end main
}                                                                               // end class
```

```text
Monday review: 8/10 passed -> NO-GO, blocked by [restore drill with measured RTO and RPO]
  follow-ups with owners and dates: [secret rotation enabled]
Wednesday review: 9/10 passed -> GO
  follow-ups with owners and dates: [secret rotation enabled]
```

Day-2 runbook entries for `orders-service`:

| Symptom | First steps |
|---|---|
| Error burn-rate page after a deploy | check Argo CD history; `git revert` the tag bump (or roll back in Argo CD); then investigate |
| p95 rising, errors flat | dashboards: pool wait time, database latency, GC; slow traces show the span |
| Pods restarting | `kubectl describe` for OOMKilled or failed liveness; heap and limits (Day 4), probe settings |
| SQS DLQ filling | read a message, find the failing consumer, fix, then redrive the DLQ |
| Database connections exhausted | pool size × pods vs the limit (section 6); RDS Proxy |
| Cost anomaly alert | Cost Explorer by tag and service; logs and NAT first (Day 13) |

```bash
# not run: needs access to the production cluster and AWS account
kubectl -n orders rollout status deployment/orders-service       # watch a rollout finish
argocd app history orders-service                                # which Git revisions were deployed
kubectl -n orders get pods -o wide                               # pods per node and zone
kubectl -n orders describe pod orders-service-7d9f8c-abcde       # events: OOMKilled, probe failures
kubectl -n orders logs deploy/orders-service --since=10m         # recent logs from one pod
aws sqs get-queue-attributes --queue-url https://sqs.eu-west-1.amazonaws.com/123456789012/order-placed-dlq --attribute-names ApproximateNumberOfMessages   # DLQ depth
```

The whole path, one last time: a pull request merges; CI tests, builds a layered non-root image, scans it, pushes `orders:1.4.43-<sha>` to ECR with OIDC credentials, and commits the tag to the GitOps repo; Argo CD syncs; Kubernetes surges new pods that pass startup and readiness probes on the management port while old pods sleep in `preStop`, drain gracefully and exit inside 35 s; Flyway's expand-only migration ran on the first new pod; the HPA keeps 6 to 24 pods spread over three AZs within the database's connection budget; burn-rate alerts watch the SLO; and the cost per 1,000 orders shows up on the same dashboard.

## 11. Common mistakes
> **In one line:** most failed launches come from configuration surprises, unsafe shutdowns and migrations, capacity guessed instead of measured, and missing rollbacks.
>
> **Picture:** a grand opening where the doors stick, the till breaks and nobody knows where the fuse box is.

| Mistake | What goes wrong | Do this instead |
|---|---|---|
| A different image per environment | prod runs something never tested | one image, config from the platform |
| A forgotten env var overriding the profile | "my setting doesn't work" | know the precedence; check `/actuator/env` |
| Database check in the liveness probe | a DB blip restarts every pod | liveness = the app itself; readiness may include critical dependencies |
| No `preStop` sleep | errors on every deploy | `preStop` sleep, then graceful shutdown inside the grace period |
| JDK base image running as root | big image, more CVEs, risky | JRE base, non-root numeric user |
| Mutable `latest` tags | can't tell or roll back what runs | immutable version plus hash tags; ECR immutability |
| Static access keys in CI | leaked keys | OIDC to a narrow role |
| Replica counts guessed | slow at peak or wasted money | load test, plan at 70%, survive an AZ loss |
| Pods × pool > database limit | connection errors when scaling | connection budget, smaller pools, RDS Proxy |
| Renaming a column in one release | old pods fail mid-rollout | expand, migrate, contract later |
| `kubectl apply` by hand in prod | drift from Git, no audit | GitOps: change Git, Argo CD applies |
| No tested rollback | a bad release stays out for hours | `git revert` rehearsed; canary with automatic abort |

## 12. Every-corner checklist
> **In one line:** twelve questions before `orders-service` takes real traffic.
>
> **Picture:** the final walk-through before handing over the keys.

1. Is it one image for all environments, with config from profiles, env vars and the secrets store?
2. Do liveness and readiness use the Actuator health groups on the management port, with a startup probe?
3. Does `preStop` + Spring's shutdown timeout + JVM exit fit inside `terminationGracePeriodSeconds`?
4. Is the heap sized from the container limit, with memory limit equal to the request?
5. Is the image layered, JRE-based, non-root, scanned and tagged immutably?
6. Is every cloud resource in Terraform, with least-privilege Pod Identity roles and no secrets in state?
7. Are replicas from a load test, AZ-safe, spread across zones, with a PDB?
8. Does the connection budget hold at maximum scale during a rollout?
9. Does CI use OIDC, and does deployment happen only through the GitOps repo?
10. Are migrations expand-only in the release that ships them, with contract steps later?
11. Are SLOs, burn-rate alerts, dashboards, runbooks and cost tags in place?
12. Has the readiness review passed with every blocking item proven, including rollback and restore?

## 13. Interview questions with answers
> **In one line:** ten questions that keep coming up, each with a short, complete answer.
>
> **Picture:** flashcards in your pocket on the way to the interview.

1. **Walk me through deploying a Spring Boot service to Kubernetes.** Test and build in CI, make a layered non-root image, scan and push it with an immutable tag, commit the tag to a GitOps repo, let Argo CD roll it out with probes, a PDB and an HPA, and watch SLO dashboards; infrastructure comes from Terraform.
2. **How does Spring Boot decide which property value wins?** Later sources override earlier ones: config files (profile beats default, outside the jar beats inside), then environment variables, system properties, `SPRING_APPLICATION_JSON` and command-line arguments.
3. **Liveness vs readiness?** Readiness controls whether the pod gets traffic; liveness restarts a stuck container. Don't put external dependencies in liveness.
4. **How do you get zero-downtime deploys?** Readiness probes, `maxUnavailable: 0`, a `preStop` sleep, graceful shutdown within the grace period, backward-compatible migrations, and enough replicas.
5. **Why layered images?** Dependencies change rarely and the code often; separate layers mean a code change rebuilds and pushes only a small layer.
6. **How should pods get AWS permissions?** Through EKS Pod Identity or IRSA: a service account mapped to a narrow IAM role, with short-lived credentials and no keys.
7. **How do you size replicas?** Load-test one pod at the latency target, plan at about 70% of that, make it survive losing one AZ, set HPA min and max from that, and check the database connection budget.
8. **How do you change a schema safely during rolling deploys?** Expand and contract: add new structures, deploy code that works with both, backfill, switch, and drop the old only after the rollback window.
9. **Why GitOps?** Every change is a reviewed commit, the cluster is continuously reconciled to Git, drift is corrected, and rollback is a revert.
10. **What do you check before go-live?** SLOs and alerts with runbooks, a load test, tested rollback and restore, zone spread and PDB, on-call, security basics and cost tags: a readiness review with blocking items.

## 14. Scenario-based questions
> **In one line:** real situations, each with the steps you'd take, in order.
>
> **Picture:** the launch team's notebook of "what we did last time".

1. **Every deploy causes a burst of 502s.** No `preStop` sleep or graceful shutdown: add a 10 s `preStop` sleep, keep Spring's graceful timeout at 20 s, raise the grace period to 35 s, and check readiness gates new pods.
2. **Pods restart in a loop at startup after adding Flyway.** The migration takes longer than the liveness allows: add a startup probe with enough budget, and move long backfills out of startup migrations.
3. **Prod logs at INFO although `application-prod.yml` says WARN.** An env var `LOGGING_LEVEL_ROOT` in the Deployment overrides it; remove it or set it deliberately; check `/actuator/env`.
4. **Pods are OOMKilled under load but the heap looks fine.** Non-heap memory (threads, metaspace, direct buffers) exceeded the limit: lower `MaxRAMPercentage`, cap threads, or raise the memory limit.
5. **The database rejects connections when the HPA scales out.** Pods × pool exceeds the limit: shrink the pool, cap HPA max, or add RDS Proxy; recheck the budget including rollout surge.
6. **A release renamed a column and half the pods errored during rollout.** Roll back the code, restore the column (or add it back), and redo the change as expand and contract across releases.
7. **Someone hot-fixed prod with `kubectl edit` and Argo CD reverted it.** That's GitOps working: make the fix as a commit in the GitOps repo; turn on alerts for manual changes.
8. **CI suddenly can't push to ECR.** Check the OIDC role's trust policy (repository and branch conditions), the workflow's `id-token: write` permission, and the ECR policy; no static keys as a "quick fix".
9. **The image grew from 250 MB to 900 MB.** Someone switched to a JDK base or copied the fat jar into a single layer: restore the JRE base and layer extraction; check `.dockerignore`.
10. **Losing one AZ in a game day made p95 triple.** Not enough replicas to carry the load on two AZs, or the spread wasn't even: redo the capacity plan AZ-safe and enforce topology spread.
11. **A bad release reached 100% before anyone noticed.** Add a canary with automatic analysis on error rate and latency (Day 8), and page on fast burn rate.
12. **The service's bill doubled after launch.** Look by tag: DEBUG logging, traces not sampled, oversized pod requests leaving nodes half empty, or NAT traffic to AWS services; fix the biggest first.
13. **Secrets rotation broke the app at 3 a.m.** The app read the password only at startup: use rotation-aware clients (or restart on rotation), and test rotation in staging first.
14. **A team asks for a template for their next service.** Turn this walkthrough into a starter: a shared Spring Boot dependency, the Dockerfile, the Helm or Kustomize base, Terraform module, CI workflow, dashboards and alerts, so service 2 takes a day.

## 15. Practice tasks
> **In one line:** short exercises to do with the programs above.
>
> **Picture:** practice scales before playing a piece.

1. In `ConfigPrecedence`, add a command-line `--logging.level.root=DEBUG`. Which value and source win now?
2. In `ShutdownBudget`, what is the smallest grace period that makes "too long" pass?
3. In `CapacityPlan`, the load test improves to 250 rps per pod. What are the new HPA min and max?
4. In `CapacityPlan`, set the Hikari pool to 15. Does the connection budget still hold?
5. In the GitOps sandbox, change the artifact text. Which line of the output changes?
6. In `ExpandContract`, add a phase where v1 and v3 run together on the expanded schema. Is it safe?
7. In `MonthlyCost`, cut the RDS line in half. What share is compute now?
8. In `ReadinessReview`, make "rollback tested" fail. What is the verdict?
9. Then do the [Day 14 practice set](day-14-practice-problems.md).

## 16. Quick revision
> **In one line:** the whole day in ten lines.
>
> **Picture:** the sticky note on your monitor.

- One image everywhere; later property sources win (files, env vars, system properties, command line); env names: dots to `_`, no dashes, upper case.
- Readiness = traffic, liveness = restart; Actuator health groups on a management port; startup probe for slow starts.
- Shutdown: `preStop` sleep, graceful shutdown (on by default), all inside the grace period (default 30 s).
- Image: JRE base, layers dependencies → loader → snapshots → application, non-root, scanned, immutable tags.
- Terraform for ECR, SQS, secrets and a Pod Identity role with only what the service needs.
- Replicas from a load test at 70%, AZ-safe, spread across zones, PDB, HPA min and max, connection budget.
- CI with OIDC builds and pushes; GitOps commit deploys; rollback is a revert.
- Migrations: expand, deploy, backfill, switch, contract after the rollback window.
- Launch with SLOs, burn-rate alerts, runbooks, dashboards, tags, budget and cost per 1,000 orders.
- Readiness review: every blocking item proven before go-live; drills after.

---

**Next:** [Day 14 practice set](day-14-practice-problems.md), then the [revision plan](revision/revision-plan.md).
