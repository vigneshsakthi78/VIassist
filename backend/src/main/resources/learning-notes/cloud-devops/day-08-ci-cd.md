# Cloud and DevOps Day 8: CI/CD for a Spring Boot App

**Goal:** build a pipeline that turns every push into a tested, scanned, versioned container image, and every approved change into a safe deployment: stages and their order, caching that makes it fast, gates that stop bad changes, one artifact promoted through environments, deployment strategies (rolling, blue-green, canary), pipeline security, and the four DORA metrics that tell you whether it all works. Examples use GitHub Actions and Jenkins. Nothing here talks to GitHub, Jenkins or a cluster, so those commands are marked `# not run`; the pipeline logic is rebuilt as JDK 21 programs, and two sandbox sessions use real `sha256sum` and `git` inside the learning folder.

**Facts used today:** read on 2026-12-05 from official documentation, no copies kept. GitHub Actions: jobs run in parallel unless linked with `needs`; a `concurrency` group queues runs and `cancel-in-progress: true` cancels the running one; the dependency cache looks for an exact `key` match, then partial matches, then each `restore-keys` entry in order; cache entries not used for 7 days are removed and a repository has 10 GB of cache by default. Jenkins declarative pipelines: a `post` section runs after a pipeline or stage with conditions such as `always`, `success`, `failure`, `changed`, `fixed`, `regression` and `aborted`; a `when` directive runs a stage only if all its conditions are true.

## 1. Words you need today
> **In one line:** CI builds and tests every change automatically; CD takes the result to environments, either ready to release at the press of a button (continuous delivery) or all the way to production automatically (continuous deployment).
>
> **Picture:** a car factory line: every part is checked at each station (CI), finished cars wait in the yard ready to ship (delivery), or drive straight to the showroom (deployment).

| Word | Meaning in one line | Example |
|---|---|---|
| Pipeline / workflow | The automated steps from commit to deployment | `.github/workflows/ci.yml`, `Jenkinsfile` |
| Stage / job / step | Groups of work; jobs run on a runner, steps run in order inside a job | `test` job with `mvn verify` step |
| Runner / agent | The machine that runs a job | `ubuntu-latest`, a Jenkins agent |
| Trigger | What starts a pipeline | push, pull request, tag, schedule, manual |
| Artifact | A file produced by the pipeline and kept | `orders-1.4.2.jar`, test reports, an image |
| Gate | A check that must pass to continue | tests green, coverage ≥ 80%, no fixable CRITICAL CVEs |
| Environment | A deployment target with its own config and protections | `staging`, `production` with required reviewers |
| Promotion | Moving the same artifact to the next environment | the image tested in staging goes to production |
| Rollback | Returning to the previous version | `kubectl rollout undo`, redeploy the previous tag |
| GitOps | The desired state lives in Git; a tool syncs the cluster to it | Argo CD, Flux |

## 2. The stages of a Spring Boot pipeline
> **In one line:** fail fast and cheap first (compile, unit tests), then slower checks (integration tests, scans), build the image once, deploy it to staging, test it there, then promote the very same image to production and verify it.
>
> **Picture:** airport security: a quick ticket check at the door, the slower bag scan next, and the final gate check right before boarding, so most problems are caught early and cheaply.

| Stage | What runs | Typical time | Fails on |
|---|---|---|---|
| 1. Checkout and set up | `actions/checkout`, JDK 21, restore Maven cache | 20 s | - |
| 2. Build and unit tests | `./mvnw -B verify` (compile, unit tests, Jacoco) | 2 min | compile error, failing test, coverage below the bar |
| 3. Static analysis | Checkstyle/SpotBugs, dependency check, secret scan | 1 min | new critical issues, leaked secrets |
| 4. Integration tests | Testcontainers with real PostgreSQL | 3 min | failing tests |
| 5. Build and scan image | `docker build` (Day 4), Trivy or Docker Scout (Day 5) | 2 min | fixable CRITICAL/HIGH CVEs |
| 6. Push | image tagged with the commit SHA to the registry | 30 s | - |
| 7. Deploy to staging | update the tag in Git (GitOps) or `kubectl apply`, wait for `rollout status` | 2 min | rollout not ready in time |
| 8. Smoke and API tests | a few real requests against staging | 1 min | errors, slow responses |
| 9. Approval (optional) | a person approves the production environment | - | rejected |
| 10. Deploy to production and verify | same image, canary or rolling; watch error rate and latency | 10 min | metrics worse than baseline → automatic rollback |

Stages that don't depend on each other run in parallel. This program finds an order for a set of jobs with dependencies (like `needs:`), and the shortest possible pipeline time, the critical path:

```java
import java.util.*;                                                             // maps and lists

public class PipelineDag {                                                      // order and critical path of pipeline jobs
    public static void main(String[] args) {                                    // jobs with minutes and needs
        Map<String, Integer> mins = new LinkedHashMap<>();                      // job -> minutes
        Map<String, List<String>> needs = new HashMap<>();                      // job -> jobs it waits for
        String[][] jobs = {{"build", "2", ""}, {"static", "1", "build"}, {"itest", "3", "build"}, // job, minutes, needs
            {"image", "2", "build"}, {"scan", "1", "image"}, {"staging", "2", "static,itest,scan"}, {"smoke", "1", "staging"}}; // the pipeline
        for (String[] j : jobs) {                                               // read them
            mins.put(j[0], Integer.parseInt(j[1]));                             // duration
            needs.put(j[0], j[2].isEmpty() ? List.of() : List.of(j[2].split(","))); // dependencies
        }                                                                       // end read
        Map<String, Integer> finish = new LinkedHashMap<>();                    // earliest finish time of each job
        Map<String, String> via = new HashMap<>();                              // which dependency finished last
        List<String> order = new ArrayList<>();                                 // a valid run order
        while (finish.size() < mins.size()) {                                   // until every job is placed
            for (String j : mins.keySet()) {                                    // look for a job whose needs are done
                if (finish.containsKey(j) || !finish.keySet().containsAll(needs.get(j))) continue; // not yet
                int start = 0;                                                  // starts when its last need finishes
                for (String d : needs.get(j)) if (finish.get(d) > start) { start = finish.get(d); via.put(j, d); } // latest need
                finish.put(j, start + mins.get(j)); order.add(j);               // place it
                System.out.printf("%-8s start %2d, finish %2d%n", j, start, start + mins.get(j)); // timeline
            }                                                                   // end scan
        }                                                                       // end placing
        String last = order.get(order.size() - 1);                              // the final job
        Deque<String> path = new ArrayDeque<>();                                // walk back the critical path
        for (String j = last; j != null; j = via.get(j)) path.addFirst(j);      // follow the latest dependencies
        int serial = mins.values().stream().mapToInt(Integer::intValue).sum();  // if everything ran one after another
        System.out.println("critical path " + path + " = " + finish.get(last) + " min (one after another: " + serial + " min)"); // result
    }                                                                           // end main
}                                                                               // end class
```

```text
build    start  0, finish  2
static   start  2, finish  3
itest    start  2, finish  5
image    start  2, finish  4
scan     start  4, finish  5
staging  start  5, finish  7
smoke    start  7, finish  8
critical path [build, itest, staging, smoke] = 8 min (one after another: 12 min)
```

**Dry run of `staging`:** its needs finish at `static` 3, `itest` 5, `scan` 5. The latest is 5 (from `itest`, found first), so `staging` starts at 5 and finishes at 7, and `smoke` finishes at 8. To make the pipeline faster, shorten jobs *on* the critical path (integration tests here); speeding up `static` changes nothing.

## 3. A GitHub Actions workflow
> **In one line:** a workflow file says when to run (`on`), what each job needs (`runs-on`, `needs`, `permissions`), and the steps; pull requests get build and test, the main branch also gets an image and a staging deploy, and production waits for an environment approval.
>
> **Picture:** a recipe card with a note on top saying which days to cook it.

```yaml
# .github/workflows/ci.yml
name: ci
on:
  pull_request:
  push:
    branches: [main]
permissions:
  contents: read                       # least privilege by default
concurrency:
  group: ci-${{ github.ref }}
  cancel-in-progress: true             # a newer push to the same branch cancels the old run
jobs:
  build:
    runs-on: ubuntu-latest
    timeout-minutes: 20
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with: { distribution: temurin, java-version: '21', cache: maven }
      - run: ./mvnw -B verify          # compile, unit + integration tests, coverage check
      - uses: actions/upload-artifact@v4
        if: always()                   # keep test reports even when tests fail
        with: { name: test-reports, path: target/surefire-reports, retention-days: 14 }
  image:
    needs: build
    if: github.ref == 'refs/heads/main'
    runs-on: ubuntu-latest
    permissions: { contents: read, packages: write, id-token: write }
    steps:
      - uses: actions/checkout@v4
      - run: docker build -t ghcr.io/shop/orders:${{ github.sha }} .
      - run: trivy image --severity CRITICAL,HIGH --ignore-unfixed --exit-code 1 ghcr.io/shop/orders:${{ github.sha }}
      - run: docker push ghcr.io/shop/orders:${{ github.sha }}
  deploy-staging:
    needs: image
    runs-on: ubuntu-latest
    environment: staging
    steps:
      - run: ./deploy.sh staging ${{ github.sha }}     # update the tag, then wait for rollout status
  deploy-production:
    needs: deploy-staging
    runs-on: ubuntu-latest
    environment: production            # required reviewers approve here
    steps:
      - run: ./deploy.sh production ${{ github.sha }}
```

```bash
# not run: these talk to GitHub
gh workflow run ci.yml --ref main                           # start a workflow by hand (needs workflow_dispatch)
gh run list --workflow ci.yml --limit 5                     # recent runs and their results
gh run watch                                                # follow the current run live
gh run view --log-failed                                    # only the logs of the failed steps
```

## 4. Caching: fast pipelines without stale builds
> **In one line:** cache downloaded dependencies under a key built from the files that define them (`hashFiles('**/pom.xml')`); an exact key hit restores everything, otherwise a `restore-keys` prefix restores the newest close match, and the job saves a new entry under the exact key.
>
> **Picture:** a packed lunchbox labelled with the shopping list it was packed from: same list, grab it; list changed, grab yesterday's box and top it up.

The key changes exactly when the dependency list changes. This sandbox session computes such a key with real `sha256sum`, the same idea as `hashFiles`:

```bash
# sandbox: a cache key that changes only when pom.xml changes
printf '<project><dependency>spring-boot 3.5.0</dependency></project>\n' > pom.xml   # the dependency list
key() { printf 'Linux-maven-%s\n' "$(sha256sum pom.xml | cut -c1-12)"; }   # runner OS + tool + hash of the file
key                                                         # first build
printf 'class App {}\n' > App.java                          # a code change
key                                                         # same key: the cache still fits
printf '<project><dependency>spring-boot 3.5.1</dependency></project>\n' > pom.xml   # a dependency upgrade
key                                                         # new key: dependencies must be re-resolved
```

```text
Linux-maven-de5ec0d8f96e
Linux-maven-de5ec0d8f96e
Linux-maven-b901774df8c8
```

This program implements the lookup order from the GitHub docs (exact key, then prefix matches of the key, then each restore key in turn; among prefix matches the newest wins):

```java
import java.util.*;                                                             // lists

public class CacheLookup {                                                      // GitHub Actions cache key matching
    record Entry(String key, int createdDay) {}                                 // a saved cache and when it was made

    static String lookup(List<Entry> store, String key, List<String> restoreKeys) { // which entry is restored?
        for (Entry e : store) if (e.key().equals(key)) return "hit " + e.key(); // 1. exact key
        List<String> prefixes = new ArrayList<>(List.of(key)); prefixes.addAll(restoreKeys); // 2. key as prefix, 3. restore keys
        for (String p : prefixes) {                                             // in order
            Entry best = null;                                                  // newest entry with this prefix
            for (Entry e : store) if (e.key().startsWith(p) && (best == null || e.createdDay() > best.createdDay())) best = e; // pick newest
            if (best != null) return "partial " + best.key() + " (via '" + p + "'), will save " + key; // restored, then saved fresh
        }                                                                       // end prefixes
        return "miss, will save " + key;                                        // nothing usable
    }                                                                           // end lookup

    public static void main(String[] args) {                                    // a repository's caches
        List<Entry> store = List.of(new Entry("Linux-maven-aaa111", 1), new Entry("Linux-maven-bbb222", 5), // two old pom versions
            new Entry("Windows-maven-ccc333", 6));                              // another OS
        List<String> rk = List.of("Linux-maven-");                              // fall back to any Linux Maven cache
        System.out.println(lookup(store, "Linux-maven-bbb222", rk));            // pom unchanged
        System.out.println(lookup(store, "Linux-maven-ddd444", rk));            // pom changed: newest Linux cache
        System.out.println(lookup(store, "macOS-maven-eee555", List.of("macOS-maven-"))); // a macOS job: nothing to restore
    }                                                                           // end main
}                                                                               // end class
```

```text
hit Linux-maven-bbb222
partial Linux-maven-bbb222 (via 'Linux-maven-'), will save Linux-maven-ddd444
miss, will save macOS-maven-eee555
```

Cache rules of thumb: cache downloads (`~/.m2/repository`), not build outputs (`target/` belongs in artifacts if anything); include the OS and tool in the key; remember entries vanish after 7 days unused and the repository's cache is 10 GB by default; and never let a cache decide correctness: a clean build must pass too.

## 5. Testing gates
> **In one line:** a gate is a rule the pipeline enforces automatically (tests green, coverage not below the bar, no fixable serious vulnerabilities, smoke tests fast and error-free); gates should be few, fast, and strict, and flaky tests must be fixed, not retried forever.
>
> **Picture:** the locks on a canal: a boat moves on only when the water level is right at each lock.

| Layer | Tests | Speed | Runs |
|---|---|---|---|
| Unit | one class, no Spring context, no I/O | milliseconds | every push |
| Slice | `@WebMvcTest`, `@DataJpaTest` | seconds | every push |
| Integration | `@SpringBootTest` with Testcontainers PostgreSQL | tens of seconds | every push (in parallel) |
| Contract / API | consumer contracts, OpenAPI checks | seconds | every push |
| Smoke | a few real requests against a deployed environment | seconds | after each deploy |
| Load / performance | k6 or Gatling against staging | minutes | nightly or before big releases |

This program evaluates a build's results against a team's gates and lists every reason it fails:

```java
import java.util.*;                                                             // lists and maps

public class GateEval {                                                         // pipeline quality gates
    static void evaluate(String build, Map<String, Double> m) {                 // check one build's numbers
        List<String> fails = new ArrayList<>();                                 // reasons
        if (m.get("failedTests") > 0) fails.add(m.get("failedTests").intValue() + " failing tests"); // tests must be green
        if (m.get("coverage") < 80) fails.add("coverage " + m.get("coverage") + "% < 80%"); // coverage bar
        if (m.get("coverage") < m.get("mainCoverage") - 1) fails.add("coverage dropped more than 1 point vs main"); // no big drops
        if (m.get("fixableCritical") > 0) fails.add(m.get("fixableCritical").intValue() + " fixable CRITICAL/HIGH CVEs"); // scan gate
        if (m.get("smokeErrors") > 0) fails.add("smoke test errors"); // the deployed app must answer
        if (m.get("smokeP95Ms") > 500) fails.add("smoke p95 " + m.get("smokeP95Ms").intValue() + " ms > 500 ms"); // and answer fast
        System.out.println(build + ": " + (fails.isEmpty() ? "PASS" : "FAIL " + fails)); // verdict
    }                                                                           // end evaluate

    public static void main(String[] args) {                                    // three builds
        evaluate("#101", Map.of("failedTests", 0.0, "coverage", 84.0, "mainCoverage", 84.5, "fixableCritical", 0.0, "smokeErrors", 0.0, "smokeP95Ms", 180.0)); // good
        evaluate("#102", Map.of("failedTests", 2.0, "coverage", 82.0, "mainCoverage", 84.5, "fixableCritical", 0.0, "smokeErrors", 0.0, "smokeP95Ms", 190.0)); // tests and a coverage drop
        evaluate("#103", Map.of("failedTests", 0.0, "coverage", 79.5, "mainCoverage", 80.0, "fixableCritical", 1.0, "smokeErrors", 0.0, "smokeP95Ms", 720.0)); // several problems
    }                                                                           // end main
}                                                                               // end class
```

```text
#101: PASS
#102: FAIL [2 failing tests, coverage dropped more than 1 point vs main]
#103: FAIL [coverage 79.5% < 80%, 1 fixable CRITICAL/HIGH CVEs, smoke p95 720 ms > 500 ms]
```

**Flaky tests** (pass and fail without code changes) destroy trust in gates: people start clicking "re-run" until green. Quarantine a flaky test (tracked ticket, owner, deadline), fix the cause (time, ordering, shared state, real network calls, `Thread.sleep`), and never let automatic retries hide it permanently.

## 6. Artifacts and versions: build once, promote the same thing
> **In one line:** build the jar and image exactly once per commit, give them an unambiguous version (the Git SHA, plus a release tag), and promote that identical image from staging to production; rebuilding for production means production runs something you never tested.
>
> **Picture:** a sealed, numbered parcel that travels through every checkpoint; nobody repacks it on the way.

`git describe` turns a commit into a readable version: the last tag, the number of commits since, and the short SHA. This sandbox session uses real `git` (with fixed author and dates, so the SHAs are reproducible):

```bash
# sandbox: versions from Git tags and commit SHAs
git init -q -b main orders && cd orders                     # a new repository
printf 'v1\n' > App.java && git add . && git commit -q -m 'Release 1.4.0'   # first commit
git tag v1.4.0                                              # the release tag
printf 'v2\n' > App.java && git commit -q -am 'Fix rounding'                # one more commit
printf 'v3\n' > App.java && git commit -q -am 'Add endpoint'                # and another
git describe --tags                                         # tag, commits since, g + short SHA
git rev-parse --short HEAD                                  # the image tag CI would use
git tag v1.4.1 && git describe --tags                       # on a tagged commit: just the tag
```

```text
v1.4.0-2-gfc2758d
fc2758d
v1.4.1
```

| Artifact | Where it lives | Named by |
|---|---|---|
| Jar | Maven repository (Nexus, Artifactory, GitHub Packages) or inside the image only | `1.4.1` (release), `1.4.2-SNAPSHOT` (in progress) |
| Container image | Registry (ECR, GHCR) | `:<git-sha>` always, `:1.4.1` for releases; deploy by digest |
| Test and coverage reports | CI artifacts, a few weeks | run number |
| SBOM and signature | next to the image in the registry | image digest |
| Deployment manifests | Git (GitOps repository) | commit |

## 7. The same pipeline in Jenkins
> **In one line:** a declarative `Jenkinsfile` lists `stages` with `steps`, runs a stage only `when` its conditions hold, injects credentials from Jenkins' store, and uses `post` blocks for things that must happen on success, failure or always.
>
> **Picture:** the same recipe written in another cookbook's format: different headings, same dish.

```groovy
pipeline {
    agent { label 'docker' }
    options { timeout(time: 30, unit: 'MINUTES'); disableConcurrentBuilds() }
    environment { IMAGE = "registry.example.com/shop/orders:${env.GIT_COMMIT}" }
    stages {
        stage('Build and test') {
            steps { sh './mvnw -B verify' }
            post { always { junit 'target/surefire-reports/*.xml' } }
        }
        stage('Image') {
            when { branch 'main' }
            steps {
                sh 'docker build -t $IMAGE .'
                sh 'trivy image --severity CRITICAL,HIGH --ignore-unfixed --exit-code 1 $IMAGE'
                withCredentials([usernamePassword(credentialsId: 'registry', usernameVariable: 'U', passwordVariable: 'P')]) {
                    sh 'echo "$P" | docker login registry.example.com -u "$U" --password-stdin && docker push $IMAGE'
                }
            }
        }
        stage('Deploy staging') {
            when { branch 'main' }
            steps { sh './deploy.sh staging $GIT_COMMIT' }
        }
        stage('Deploy production') {
            when { branch 'main' }
            input { message 'Deploy to production?' }
            steps { sh './deploy.sh production $GIT_COMMIT' }
        }
    }
    post {
        failure { echo 'notify the team channel here' }
        fixed   { echo 'build is green again' }
    }
}
```

| | GitHub Actions | Jenkins |
|---|---|---|
| Where it runs | GitHub-hosted or self-hosted runners | your Jenkins controller and agents |
| Definition | YAML in `.github/workflows/` | `Jenkinsfile` (Groovy DSL) |
| Reuse | marketplace actions, reusable workflows | shared libraries, plugins |
| Secrets | repository/environment secrets, OIDC | credentials store, plugins |
| Upkeep | little (hosted) | you patch the server and plugins |

## 8. Deployment strategies
> **In one line:** rolling replaces pods gradually (Kubernetes' default), blue-green switches all traffic from the old copy to a fully started new copy, and canary sends a small, growing share of traffic to the new version while comparing its metrics with the old one, rolling back automatically if it's worse.
>
> **Picture:** trying a new recipe: change one dish at a time (rolling), cook the whole new menu in a second kitchen and swap at once (blue-green), or let a few tables taste it first (canary).

| Strategy | Extra capacity | Rollback | Risk exposure | Needs |
|---|---|---|---|---|
| Rolling | a little (`maxSurge`) | another rollout (minutes) | grows as pods are replaced | readiness probes |
| Blue-green | double, briefly | switch back (seconds) | everyone at once after the switch | two environments, a traffic switch |
| Canary | a little | shift traffic back (seconds) | small and controlled | traffic splitting, good metrics, automation (Argo Rollouts, Flagger) |
| Feature flags | none | turn the flag off | chosen users | flag service, discipline to remove old flags |

This program runs an automated canary: traffic steps 5% → 25% → 50% → 100%, and at each step the canary's error rate is compared with the baseline's (abort if it's more than double and above an absolute floor of 0.5%, to avoid aborting on noise):

```java
public class CanaryAnalysis {                                                   // automated canary promotion
    static void run(String label, double baselineErr, double[] canaryErrAtStep) { // error rates in percent
        int[] weights = {5, 25, 50, 100};                                       // traffic share per step
        for (int i = 0; i < weights.length; i++) {                              // each step
            double c = canaryErrAtStep[i];                                      // canary errors at this step
            boolean bad = c > 2 * baselineErr && c > 0.5;                       // clearly worse and not just noise
            System.out.printf("%-18s step %d (%3d%%): canary %.2f%% vs baseline %.2f%% -> %s%n", label, i + 1, weights[i], c, baselineErr, // one line
                bad ? "ABORT, all traffic back to stable" : i == weights.length - 1 ? "promoted" : "continue"); // decision
            if (bad) return;                                                    // stop at the first bad step
        }                                                                       // end steps
    }                                                                           // end run

    public static void main(String[] args) {                                    // two releases
        run("healthy release", 0.20, new double[]{0.25, 0.18, 0.22, 0.21});     // looks like the baseline
        run("leaky release", 0.20, new double[]{0.30, 1.40, 0, 0});             // breaks under more traffic
    }                                                                           // end main
}                                                                               // end class
```

```text
healthy release    step 1 (  5%): canary 0.25% vs baseline 0.20% -> continue
healthy release    step 2 ( 25%): canary 0.18% vs baseline 0.20% -> continue
healthy release    step 3 ( 50%): canary 0.22% vs baseline 0.20% -> continue
healthy release    step 4 (100%): canary 0.21% vs baseline 0.20% -> promoted
leaky release      step 1 (  5%): canary 0.30% vs baseline 0.20% -> continue
leaky release      step 2 ( 25%): canary 1.40% vs baseline 0.20% -> ABORT, all traffic back to stable
```

The leaky release hurt only a quarter of traffic for one analysis interval instead of everyone. Canaries need enough traffic per step to be statistically meaningful, and they compare *the same time window* for baseline and canary.

## 9. Pipeline security
> **In one line:** a pipeline holds the keys to production, so give it short-lived credentials (OIDC instead of stored cloud keys), the least permissions per job, pinned third-party actions, no secrets for untrusted pull requests, and a signed, scanned artifact trail.
>
> **Picture:** the bank's cash van: the driver gets a key that works for one trip only, and only for the vaults on today's route.

| Risk | Defence |
|---|---|
| Long-lived cloud keys stored as secrets get leaked | OIDC federation: the job gets a short-lived role token (`id-token: write`, AWS `AssumeRoleWithWebIdentity`) |
| Over-powered `GITHUB_TOKEN` | top-level `permissions: contents: read`; grant more per job |
| A compromised third-party action | pin actions to a full commit SHA, review updates (Dependabot) |
| Pull requests from forks stealing secrets | `pull_request` runs without secrets; avoid `pull_request_target` with checkout of untrusted code |
| Secrets printed in logs | masked secrets, never `echo` them, `set +x` around sensitive commands |
| Unreviewed changes to production | protected branches, required reviews, environment approvals |
| Tampered artifacts | build once, sign images (cosign), verify signatures at deploy (admission policy) |
| Self-hosted runners reused by untrusted code | ephemeral runners, never on public repositories |

## 10. Measuring delivery: the DORA metrics
> **In one line:** four numbers describe delivery performance: how often you deploy, how long a commit takes to reach production, what share of deploys cause a failure, and how quickly you recover; good pipelines improve all four together.
>
> **Picture:** a delivery company's dashboard: trips per day, door-to-door time, parcels damaged, and time to replace a damaged one.

This program computes them from a week of deployments (commit and deploy times in hours from Monday 00:00):

```java
import java.util.*;                                                             // lists

public class Dora {                                                             // the four DORA metrics
    record Deploy(double commitH, double deployH, boolean failed, double restoredH) {} // times in hours; restoredH only if failed

    public static void main(String[] args) {                                    // one week
        List<Deploy> d = List.of(new Deploy(1, 5, false, 0), new Deploy(20, 26, true, 27.5), // Monday, Tuesday (failed, fixed in 1.5 h)
            new Deploy(30, 34, false, 0), new Deploy(50, 75, false, 0),         // Wednesday, a slow one
            new Deploy(80, 82, true, 82.5), new Deploy(100, 103, false, 0),     // Thursday (failed, fixed in 0.5 h), Friday
            new Deploy(101, 104, false, 0));                                    // Friday again
        double days = 5;                                                        // working days in the window
        List<Double> lead = new ArrayList<>(); int failures = 0; double restore = 0; // collectors
        for (Deploy x : d) {                                                    // each deploy
            lead.add(x.deployH() - x.commitH());                                // commit to production
            if (x.failed()) { failures++; restore += x.restoredH() - x.deployH(); } // failures and recovery time
        }                                                                       // end deploys
        Collections.sort(lead);                                                 // for the median
        double median = lead.get(lead.size() / 2);                              // 7 values: the 4th
        System.out.printf("deployment frequency: %.1f per day%n", d.size() / days); // how often
        System.out.printf("lead time for changes (median): %.0f h%n", median);  // how fast
        System.out.printf("change failure rate: %d/%d = %.0f%%%n", failures, d.size(), 100.0 * failures / d.size()); // how safe
        System.out.printf("time to restore (mean): %.1f h%n", restore / failures); // how fast to recover
    }                                                                           // end main
}                                                                               // end class
```

```text
deployment frequency: 1.4 per day
lead time for changes (median): 4 h
change failure rate: 2/7 = 29%
time to restore (mean): 1.0 h
```

Use the numbers to find the bottleneck, not to rank people: a long lead time often means waiting for reviews or manual approvals; a high failure rate means weak gates or big batches. Small, frequent changes with automatic gates usually improve all four at once.

## 11. Common mistakes
> **In one line:** most pipeline pain comes from slow feedback, rebuilding per environment, gates people learn to bypass, deploys nobody verifies, and pipelines holding powerful long-lived keys.
>
> **Picture:** a smoke detector with its battery taken out because it kept beeping.

| Mistake | What goes wrong | Do this instead |
|---|---|---|
| Rebuilding the image for each environment | production runs an untested build | build once, promote the same digest |
| Deploying `latest` | you can't tell what runs or roll back | tag by commit SHA, deploy by digest |
| Every check in one long serial job | 20-minute feedback, people batch changes | parallel jobs, fail-fast order, caching |
| Caching `target/` or keying the cache on nothing | stale builds that pass only on CI | cache downloads, key on `hashFiles(pom.xml)` |
| Retrying flaky tests until green | real bugs slip through, trust in CI dies | quarantine with an owner, fix the cause |
| "Deploy succeeded" without waiting for rollout | broken releases reported green | `rollout status` plus smoke tests as gates |
| No automatic rollback | someone must notice and react at 3 a.m. | canary analysis or post-deploy checks that undo |
| Cloud access keys stored as CI secrets | leaked keys, broad access | OIDC with short-lived, scoped roles |
| Top-level `permissions: write-all` | a compromised step can push code or packages | read-only default, grant per job |
| Unpinned third-party actions | a hijacked tag runs code with your secrets | pin to a commit SHA |
| Manual production steps from laptops | unrepeatable, unaudited changes | pipeline or GitOps only |
| Huge batches released monthly | high change failure rate, painful rollbacks | small, frequent deploys |

## 12. Every-corner checklist
> **In one line:** twelve questions before you call a pipeline done.
>
> **Picture:** the factory's end-of-line inspection sheet.

1. Does every pull request get compile, unit and integration tests in a few minutes?
2. Are jobs parallel where possible, and is the critical path known?
3. Is the Maven cache keyed on the pom files, with a clean build still passing?
4. Are gates explicit (tests, coverage, scans, smoke tests) and failing the build automatically?
5. Is the image built once per commit, tagged with the SHA, scanned, signed and pushed?
6. Is the same digest promoted from staging to production?
7. Does each deploy wait for `rollout status` and run smoke tests?
8. Is there an automatic rollback (canary analysis or post-deploy checks)?
9. Does production need an approval or protected branch, with an audit trail?
10. Does the pipeline use OIDC and least-privilege permissions, with pinned actions?
11. Are test reports and SBOMs kept as artifacts for a sensible time?
12. Are DORA metrics measured, and is there a known bottleneck to work on?

## 13. Interview questions with answers
> **In one line:** ten questions that keep coming up, each with a short, complete answer.
>
> **Picture:** flashcards in your pocket on the way to the interview.

1. **CI vs continuous delivery vs continuous deployment?** CI builds and tests every change; delivery keeps every change releasable with a manual go; deployment releases every passing change automatically.
2. **What stages would a Spring Boot pipeline have?** Build and unit tests, static analysis, integration tests, image build and scan, push, deploy to staging, smoke tests, (approval), production deploy with verification.
3. **Why build once and promote?** So production runs exactly the artifact that passed every test; rebuilding can change dependencies or base images.
4. **How do you speed up a slow pipeline?** Parallel jobs, shorten the critical path, cache dependencies, run only affected tests where safe, fail fast on cheap checks.
5. **How does dependency caching work in GitHub Actions?** A key (often a hash of the pom files) restores an exact match, or a partial match via restore keys; a new entry is saved under the exact key.
6. **Rolling vs blue-green vs canary?** Rolling replaces pods gradually; blue-green switches all traffic to a fully started copy; canary shifts a growing share of traffic while comparing metrics, with automatic rollback.
7. **How do you handle secrets in pipelines?** Platform secret stores, masked in logs; for cloud access, OIDC short-lived roles instead of stored keys; least privilege per job.
8. **What is GitOps?** The desired deployment state lives in Git; a controller (Argo CD, Flux) continuously syncs the cluster to it, so deploys are commits and rollbacks are reverts.
9. **What are the DORA metrics?** Deployment frequency, lead time for changes, change failure rate, time to restore service.
10. **How do you deal with flaky tests?** Detect them (reruns, history), quarantine with an owner and deadline, fix the cause (time, order, shared state, network), never hide them with permanent retries.

## 14. Scenario-based questions
> **In one line:** real situations, each with the steps you'd take, in order.
>
> **Picture:** the on-call engineer's notebook of "what I did last time".

1. **The pipeline takes 25 minutes and developers batch changes.** Map the critical path; run static analysis, integration tests and the image build in parallel; cache `~/.m2`; split slow integration tests; target under 10 minutes for a PR.
2. **Production broke although staging passed; the production image was built separately.** Builds differed (a new base image or dependency). Build once, promote the digest, and pin base images.
3. **A test fails one run in ten.** Quarantine it with a ticket and owner, find the cause (time zones, ordering, shared database rows, sleeps), fix it, and track flaky-test counts.
4. **A deploy reported success but users got errors for 20 minutes.** The pipeline didn't wait for the rollout or verify the app. Gate on `rollout status`, smoke tests, and canary metrics with automatic rollback.
5. **An AWS access key from CI secrets appeared on a paste site.** Revoke it at once, check CloudTrail for misuse, switch to OIDC federation with a scoped role, and scan repos for other secrets.
6. **A popular third-party action was compromised and printed secrets.** Rotate exposed secrets, pin all actions to commit SHAs, restrict permissions, and review action updates through Dependabot PRs.
7. **Two pushes to main in quick succession deploy out of order.** Add a `concurrency` group so runs per branch queue (or cancel older ones), and deploy by commit order.
8. **Coverage fell from 85% to 70% over a year without anyone noticing.** Add a gate on both an absolute floor and a maximum drop versus main on every PR.
9. **The canary aborts on almost every release.** The threshold reacts to noise: too little traffic per step or too short windows. Increase step duration or minimum traffic, compare the same windows, use relative and absolute thresholds together.
10. **Production deploys need a manager's approval and take two days.** Lead time is dominated by waiting. Replace manual approval with automated gates plus canaries for low-risk changes; keep approvals for high-risk ones.
11. **A Jenkins server with 120 outdated plugins fails after an update.** Pin plugin versions, keep Jenkins configuration as code, test upgrades on a copy, or move to a managed CI service.
12. **A pull request from a fork tried to read secrets.** `pull_request` workflows from forks get no secrets; make sure no `pull_request_target` workflow checks out and runs the fork's code.
13. **The cache restores but builds still download everything.** The key includes something that changes every run (a timestamp) or the path is wrong. Key on `hashFiles('**/pom.xml')`, cache `~/.m2/repository`.
14. **Rollbacks take 30 minutes because the pipeline rebuilds the old version.** Keep previous images and manifests; roll back by redeploying the previous digest (or `rollout undo`, or a Git revert with GitOps), in minutes.

## 15. Practice tasks
> **In one line:** short exercises to do with the programs above.
>
> **Picture:** practice scales before playing a piece.

1. In `PipelineDag`, cut `itest` to 1 minute. What's the new critical path and total?
2. In `CacheLookup`, add an entry `Linux-maven-ddd444` from day 7. What does the second lookup return?
3. In `GateEval`, add a gate "no more than 2 new code smells" and a build that fails only on it.
4. In `CanaryAnalysis`, find the smallest canary error at step 2 that aborts with a 0.20% baseline.
5. In `Dora`, make the Wednesday deploy fail with a 6-hour restore. How do the metrics change?
6. Write a workflow for a library (no image, no deploy) that publishes a jar on tags only.
7. Then do the [Day 8 practice set](day-08-practice-problems.md).

## 16. Quick revision
> **In one line:** the whole day in ten lines.
>
> **Picture:** the sticky note on your monitor.

- CI = build and test every change; delivery = always releasable; deployment = released automatically.
- Order: cheap and fast first; parallel where independent; the critical path sets the duration.
- Cache downloads keyed on the pom hash; exact key, then partial matches, then restore keys; 7 days unused, 10 GB.
- Gates: tests, coverage floor and drop, fixable CRITICAL/HIGH CVEs, smoke tests; fix flaky tests.
- Build once per commit, tag by SHA, scan, sign, promote the same digest.
- Jenkins: stages, `when`, credentials, `post` (always, success, failure, fixed, regression...).
- Rolling, blue-green, canary, feature flags; canaries compare with the baseline and roll back automatically.
- Pipeline security: OIDC, least-privilege permissions, pinned actions, no secrets for forks, signed artifacts.
- Deploys wait for `rollout status` and smoke tests; rollbacks redeploy a previous digest.
- DORA: deployment frequency, lead time, change failure rate, time to restore.

---

**Next:** [Day 8 practice set](day-08-practice-problems.md), then [Day 9: Cloud fundamentals with AWS](day-09-aws-cloud-fundamentals.md).
