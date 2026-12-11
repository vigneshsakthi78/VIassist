# Cloud and DevOps Day 6: Kubernetes Core

**Goal:** understand the handful of Kubernetes objects every Spring Boot service uses (Pods, Deployments and ReplicaSets, Services, Ingress, ConfigMaps and Secrets), the idea that holds them together (you declare the desired state and controllers keep making reality match it), and how labels and selectors wire everything up. There's no cluster on this box and nothing is installed, so every `kubectl` command is marked `# not run`. The control loop, label selectors, rolling-update limits, Service routing and Ingress path matching are rebuilt as JDK 21 programs, and one sandbox session uses real `base64` to show what a Secret really is.

**Facts used today:** read on 2026-12-05 from the official Kubernetes documentation (kubernetes.io), no copies kept. NodePort Services get a port from the range 30000–32767 by default. A Service's DNS name has the form `my-svc.my-namespace.svc.cluster-domain.example` (usually `cluster.local`). Ingress `pathType` is `Exact`, `Prefix` or `ImplementationSpecific`; `Prefix` matches element by element on `/`, so `/foo/bar` matches `/foo/bar/baz` but not `/foo/barbaz`; when several paths match, the longest wins, then `Exact` over `Prefix`. A Deployment's `maxSurge` and `maxUnavailable` default to 25%, with surge rounded up and unavailable rounded down; `revisionHistoryLimit` defaults to 10; ReplicaSet names carry the `pod-template-hash`. Secrets are stored unencrypted in etcd by default, and Secrets and ConfigMaps are limited to 1 MiB. ConfigMaps used as environment variables need a pod restart to change, mounted ConfigMaps are updated eventually by the kubelet, and `subPath` mounts never receive updates.

## 1. Words you need today
> **In one line:** a cluster runs your containers in Pods on Nodes; a Deployment keeps the right number of identical Pods running, a Service gives them one stable name and address, an Ingress routes outside HTTP traffic to Services, and ConfigMaps and Secrets carry configuration.
>
> **Picture:** a restaurant chain: kitchens (Nodes), cooks working in pairs at a station (Pods), the area manager who keeps every shift fully staffed (Deployment), the phone number that always reaches a free cook (Service), the receptionist sending guests to the right counter (Ingress), and the recipe binder and the locked safe (ConfigMap, Secret).

| Word | Meaning in one line | Example |
|---|---|---|
| Cluster | A control plane plus worker nodes | an EKS or GKE cluster |
| Node | A machine (VM) that runs pods | `ip-10-0-1-25` |
| Pod | One or more containers sharing a network address and volumes; the smallest unit you deploy | `orders-7d9f8c6b5-x2kq4` |
| Deployment | Declares "N replicas of this pod template" and handles rollouts | `orders`, replicas 3 |
| ReplicaSet | Keeps exactly N pods of one template; created by a Deployment | `orders-7d9f8c6b5` |
| Service | A stable virtual IP and DNS name in front of matching pods | `orders.shop.svc.cluster.local` |
| Ingress | HTTP routing rules from outside to Services (needs an ingress controller) | `api.shop.com/orders → orders:80` |
| ConfigMap | Non-secret configuration as key-value pairs | `SPRING_PROFILES_ACTIVE=prod` |
| Secret | Sensitive configuration (base64-encoded, not encrypted by default) | the database password |
| Namespace | A named group of objects inside a cluster | `shop`, `payments` |
| Label / selector | Key-value tags on objects / a query that picks objects by labels | `app=orders` |
| `kubectl` | The command-line client for the Kubernetes API | `kubectl get pods` |

## 2. Desired state and the control loop
> **In one line:** you never tell Kubernetes "start a container"; you store the desired state ("3 replicas of this pod") in the API server, and controllers watch it and keep acting until the actual state matches, forever.
>
> **Picture:** a thermostat: you set 21 °C once; it keeps checking the room and switches the heating on or off by itself, whatever opens the window.

| Part | Where | Job |
|---|---|---|
| API server | control plane | the front door: every read and write of objects goes through it |
| etcd | control plane | the key-value database holding all objects |
| Scheduler | control plane | picks a node for each new pod (resources, rules) |
| Controller manager | control plane | runs controllers: Deployment, ReplicaSet, Node, Job... |
| kubelet | every node | starts and watches the pod's containers, reports status, runs probes |
| kube-proxy (or a CNI equivalent) | every node | programs the node so Service IPs reach pod IPs |
| Container runtime | every node | containerd or CRI-O actually runs containers |

This program is a ReplicaSet controller in miniature. Every "tick" it compares desired and actual pods and fixes the difference, while the world misbehaves (a node dies, someone deletes a pod by hand, someone scales up):

```java
import java.util.*;                                                             // lists

public class Reconcile {                                                        // a ReplicaSet-style control loop
    static int nextId = 1;                                                      // pod name counter
    static List<String> pods = new ArrayList<>();                               // actual running pods

    static void reconcile(int desired, String event) {                          // one pass of the loop
        int before = pods.size();                                               // actual count seen this tick
        while (pods.size() < desired) pods.add("orders-" + nextId++);           // too few: create
        while (pods.size() > desired) pods.remove(pods.size() - 1);             // too many: delete the newest
        System.out.printf("%-30s desired %d, saw %d -> %s%n", event, desired, before, pods); // what the loop did
    }                                                                           // end reconcile

    public static void main(String[] args) {                                    // a few ticks
        int desired = 3;                                                        // kubectl apply: replicas 3
        reconcile(desired, "apply replicas: 3");                                // creates three
        pods.remove("orders-2");                                                // a node fails and takes a pod with it
        reconcile(desired, "node lost orders-2");                               // replaces it
        pods.remove("orders-1");                                                // kubectl delete pod orders-1
        reconcile(desired, "kubectl delete pod orders-1");                      // the "deleted" pod comes back as a new one
        desired = 5;                                                            // kubectl scale --replicas=5
        reconcile(desired, "scale to 5");                                       // adds two
        desired = 2;                                                            // scale down
        reconcile(desired, "scale to 2");                                       // removes three
        reconcile(desired, "nothing happened");                                 // steady state: no action
    }                                                                           // end main
}                                                                               // end class
```

```text
apply replicas: 3              desired 3, saw 0 -> [orders-1, orders-2, orders-3]
node lost orders-2             desired 3, saw 2 -> [orders-1, orders-3, orders-4]
kubectl delete pod orders-1    desired 3, saw 2 -> [orders-3, orders-4, orders-5]
scale to 5                     desired 5, saw 3 -> [orders-3, orders-4, orders-5, orders-6, orders-7]
scale to 2                     desired 2, saw 5 -> [orders-3, orders-4]
nothing happened               desired 2, saw 2 -> [orders-3, orders-4]
```

**Dry run of the second tick** (desired 3, actual `[orders-1, orders-3]` after the node failure):

| Step | Actual pods | Count vs desired | Action |
|---|---|---|---|
| start | orders-1, orders-3 | 2 < 3 | create `orders-4` |
| loop | orders-1, orders-3, orders-4 | 3 = 3 | stop |

Two lessons: deleting a pod that a ReplicaSet owns is a restart, not a removal (to remove it, change the Deployment), and the loop is *level-based*: it doesn't need to see the event, only the difference, so it recovers from anything, including its own crashes. Real controllers pick which pod to delete by rules (not ready first, newest first, and so on); this sketch deletes the newest.

## 3. Pods
> **In one line:** a Pod is one or more containers that share an IP address, ports, and volumes and are always scheduled together; pods are disposable, get a new IP when recreated, and you almost never create them directly.
>
> **Picture:** a desk shared by a writer and an assistant: one phone line, one filing cabinet, and if the desk is cleared, both move together to a new one.

```yaml
apiVersion: v1
kind: Pod
metadata:
  name: orders-debug
  labels:
    app: orders
spec:
  containers:
    - name: app
      image: registry.example.com/shop/orders:1.4.2
      ports:
        - containerPort: 8080
```

| Phase | Meaning |
|---|---|
| Pending | accepted, but not yet running: waiting for a node, or pulling images |
| Running | bound to a node, at least one container running |
| Succeeded | all containers exited with 0 and won't restart (jobs) |
| Failed | all containers ended, at least one with an error |
| Unknown | the node stopped reporting |

Status words you'll see in `kubectl get pods` are often container *reasons*, not phases: `ContainerCreating`, `ImagePullBackOff` (can't pull the image: wrong name, tag or registry credentials), `CrashLoopBackOff` (the container keeps exiting and Kubernetes waits longer between restarts; Day 7), `OOMKilled` (memory limit, Day 4).

**Multi-container pods:** use them only when containers must share the pod's network or files: a sidecar (log shipper, service-mesh proxy), or an init container that runs to completion before the app starts (wait for a schema, fetch a file). Two independent services never share a pod; they get their own Deployments.

## 4. Labels and selectors: how objects find each other
> **In one line:** labels are key-value tags on objects; selectors are queries over labels; Deployments find their pods, Services find their endpoints and you find things with `kubectl -l` all through selectors, so a typo in a label silently breaks the wiring.
>
> **Picture:** coloured stickers on boxes in a warehouse: "every box with a red sticker and no blue one goes to dock 3".

| Selector form | Meaning | Example |
|---|---|---|
| `key=value` (or `==`) | label equals | `app=orders` |
| `key!=value` | label differs or is missing | `tier!=batch` |
| `key in (a,b)` | label is one of | `env in (staging,prod)` |
| `key notin (a,b)` | label is none of, or missing | `track notin (canary)` |
| `key` | label exists | `team` |
| `!key` | label doesn't exist | `!deprecated` |

Commas mean AND. This program implements these rules and runs three selectors over five pods:

```java
import java.util.*;                                                             // maps and lists

public class Selector {                                                         // Kubernetes label selector matching
    static boolean matches(Map<String, String> labels, String selector) {       // does every requirement hold?
        for (String req : selector.split(",(?![^(]*\\))")) {                    // split on commas outside parentheses
            req = req.trim();                                                   // one requirement
            boolean ok;                                                         // its result
            if (req.contains(" notin ")) {                                      // key notin (a,b)
                String k = req.substring(0, req.indexOf(" notin ")).trim();     // the key
                Set<String> vals = values(req);                                 // the listed values
                ok = !labels.containsKey(k) || !vals.contains(labels.get(k));   // missing counts as "not in"
            } else if (req.contains(" in ")) {                                  // key in (a,b)
                String k = req.substring(0, req.indexOf(" in ")).trim();        // the key
                ok = labels.containsKey(k) && values(req).contains(labels.get(k)); // must exist and be listed
            } else if (req.contains("!=")) {                                    // key!=value
                String[] p = req.split("!=");                                   // key and value
                ok = !p[1].equals(labels.get(p[0]));                            // missing also counts as different
            } else if (req.contains("=")) {                                     // key=value or key==value
                String[] p = req.split("==?");                                  // key and value
                ok = p[1].equals(labels.get(p[0]));                             // must be equal
            } else if (req.startsWith("!")) ok = !labels.containsKey(req.substring(1)); // !key: must not exist
            else ok = labels.containsKey(req);                                  // key: must exist
            if (!ok) return false;                                              // AND: one failure is enough
        }                                                                       // end requirements
        return true;                                                            // all held
    }                                                                           // end matches

    static Set<String> values(String req) {                                     // the a,b inside ( )
        String in = req.substring(req.indexOf('(') + 1, req.indexOf(')'));      // between the parentheses
        Set<String> s = new HashSet<>();                                        // collect
        for (String v : in.split(",")) s.add(v.trim());                         // each value
        return s;                                                               // the set
    }                                                                           // end values

    public static void main(String[] args) {                                    // five pods, three selectors
        Map<String, Map<String, String>> pods = new LinkedHashMap<>();          // name -> labels
        pods.put("orders-a", Map.of("app", "orders", "env", "prod"));           // a normal pod
        pods.put("orders-b", Map.of("app", "orders", "env", "prod", "track", "canary")); // a canary
        pods.put("orders-c", Map.of("app", "orders", "env", "staging"));        // another environment
        pods.put("ordres-d", Map.of("app", "ordres", "env", "prod"));           // a typo in the label value
        pods.put("pay-e", Map.of("app", "payments", "env", "prod"));            // another app
        for (String sel : List.of("app=orders,env=prod", "app=orders,track notin (canary)", "env in (prod,staging),!track")) { // selectors
            List<String> hit = new ArrayList<>();                               // matching pods
            for (var p : pods.entrySet()) if (matches(p.getValue(), sel)) hit.add(p.getKey()); // test each
            System.out.printf("%-34s -> %s%n", sel, hit);                       // result
        }                                                                       // end selectors
    }                                                                           // end main
}                                                                               // end class
```

```text
app=orders,env=prod                -> [orders-a, orders-b]
app=orders,track notin (canary)    -> [orders-a, orders-c]
env in (prod,staging),!track       -> [orders-a, orders-c, ordres-d, pay-e]
```

**Dry run of `app=orders,track notin (canary)` on `orders-b`** (labels app=orders, env=prod, track=canary):

| Requirement | Rule | Value on the pod | Holds? |
|---|---|---|---|
| `app=orders` | equals | orders | yes |
| `track notin (canary)` | missing or not listed | canary (listed) | no, so the pod doesn't match |

And `ordres-d` matches none of the `app=orders` selectors: one swapped letter and the pod is invisible to its Deployment's Service. Kubernetes doesn't warn you; `kubectl get endpoints` (or EndpointSlices) shows the Service has no pods behind it.

## 5. Deployments and ReplicaSets
> **In one line:** a Deployment owns ReplicaSets, one per version of the pod template; changing the template (a new image tag, a new env value) creates a new ReplicaSet and the Deployment shifts pods from old to new within the `maxSurge` and `maxUnavailable` limits, keeping old ReplicaSets for rollback.
>
> **Picture:** replacing the staff of a shop shift by shift: never more than a few extra people in the shop, never too few at the tills, and the old rota kept in the drawer in case the new one goes wrong.

```yaml
apiVersion: apps/v1
kind: Deployment
metadata:
  name: orders
  namespace: shop
spec:
  replicas: 3
  revisionHistoryLimit: 10            # old ReplicaSets kept for rollback (the default)
  selector:
    matchLabels:
      app: orders                     # must match the template's labels
  strategy:
    type: RollingUpdate
    rollingUpdate:
      maxSurge: 25%                   # the defaults
      maxUnavailable: 25%
  template:
    metadata:
      labels:
        app: orders
    spec:
      containers:
        - name: app
          image: registry.example.com/shop/orders:1.4.2
          ports:
            - containerPort: 8080
          envFrom:
            - configMapRef:
                name: orders-config
```

The limits are percentages of `replicas`, and the official rounding is: **surge rounds up, unavailable rounds down**. That's why small Deployments behave differently from what "25%" suggests:

```java
public class RollBounds {                                                       // pod limits during a rolling update
    static void bounds(int replicas, int surgePct, int unavailPct) {            // one Deployment size
        int surge = (int) Math.ceil(replicas * surgePct / 100.0);               // maxSurge: rounded up
        int unavail = (int) Math.floor(replicas * unavailPct / 100.0);          // maxUnavailable: rounded down
        System.out.printf("replicas %2d, surge %d%%/unavailable %d%%: at most %2d pods, at least %2d available%n", // limits
            replicas, surgePct, unavailPct, replicas + surge, replicas - unavail); // max total, min available
    }                                                                           // end bounds

    public static void main(String[] args) {                                    // a few sizes with the defaults, then a strict setting
        bounds(1, 25, 25);                                                      // one replica
        bounds(3, 25, 25);                                                      // three
        bounds(4, 25, 25);                                                      // four
        bounds(10, 25, 25);                                                     // ten
        bounds(3, 100, 0);                                                      // "never lose capacity": surge 100%, unavailable 0
    }                                                                           // end main
}                                                                               // end class
```

```text
replicas  1, surge 25%/unavailable 25%: at most  2 pods, at least  1 available
replicas  3, surge 25%/unavailable 25%: at most  4 pods, at least  3 available
replicas  4, surge 25%/unavailable 25%: at most  5 pods, at least  3 available
replicas 10, surge 25%/unavailable 25%: at most 13 pods, at least  8 available
replicas  3, surge 100%/unavailable 0%: at most  6 pods, at least  3 available
```

With 1 or 3 replicas the defaults never take a pod away before its replacement is ready (unavailable rounds down to 0); with 10 replicas up to 2 can be missing. Day 7 plays out a full rollout with readiness probes, and shows how a rollout gets stuck.

```bash
# not run: there is no cluster here
kubectl apply -f deployment.yaml                            # create or update to match the file (declarative)
kubectl get deploy,rs,pods -n shop -l app=orders            # the Deployment, its ReplicaSets and pods
kubectl set image deploy/orders app=registry.example.com/shop/orders:1.4.3 -n shop   # change the template: a new rollout
kubectl rollout status deploy/orders -n shop                # wait until the rollout finishes or fails
kubectl rollout history deploy/orders -n shop               # revisions kept (revisionHistoryLimit)
kubectl rollout undo deploy/orders -n shop                  # roll back to the previous ReplicaSet
kubectl scale deploy/orders --replicas=5 -n shop            # change desired replicas (the file still says 3!)
```

Prefer changing the YAML in Git and applying it over `kubectl set image` and `kubectl scale`: otherwise the next `apply` of the file silently undoes the change (GitOps tools such as Argo CD make the Git version the only truth; Day 8).

## 6. Services: a stable name in front of moving pods
> **In one line:** a Service selects pods by label, keeps the list of the *ready* ones as its endpoints, and gives them one stable virtual IP and DNS name; `port` is what clients call, `targetPort` is the container's port, and the type decides who can reach it.
>
> **Picture:** a company's main phone number: callers dial one number, and the switchboard rings whichever staff member is at their desk today.

```yaml
apiVersion: v1
kind: Service
metadata:
  name: orders
  namespace: shop
spec:
  type: ClusterIP                     # the default: reachable only inside the cluster
  selector:
    app: orders
  ports:
    - port: 80                        # clients call orders:80
      targetPort: 8080                # the container listens on 8080
```

| Type | Reachable from | How | Typical use |
|---|---|---|---|
| ClusterIP (default) | inside the cluster | a virtual IP and `orders.shop.svc.cluster.local` | service-to-service calls |
| NodePort | outside, via any node's IP | a port from 30000–32767 on every node | rarely directly; under load balancers |
| LoadBalancer | outside | the cloud creates a load balancer (AWS NLB or ALB, etc.) | exposing TCP services or the ingress controller |
| Headless (`clusterIP: None`) | inside | DNS returns the pod IPs themselves | StatefulSets, clients that balance themselves |
| ExternalName | inside | DNS CNAME to an outside name | pointing at a managed database's hostname |

**DNS:** from a pod in the same namespace, `http://orders` works; from another namespace use `orders.shop` or the full `orders.shop.svc.cluster.local`.

This program plays a Service: it selects pods by label, keeps only the ready ones as endpoints, and spreads 9 calls across them (kube-proxy usually picks randomly; round robin here keeps the output stable):

```java
import java.util.*;                                                             // lists and maps

public class ServiceRouting {                                                   // a Service's endpoints and routing
    record Pod(String name, String ip, String app, boolean ready) {}            // a pod with one label and its readiness

    static void route(String selector, List<Pod> pods, int calls) {             // build endpoints, then send calls
        List<Pod> endpoints = new ArrayList<>();                                // ready pods matching the selector
        for (Pod p : pods) if (p.app().equals(selector) && p.ready()) endpoints.add(p); // not ready = not an endpoint
        System.out.print("selector app=" + selector + ": endpoints ");          // heading
        System.out.println(endpoints.stream().map(p -> p.ip() + ":8080").toList()); // targetPort 8080 on each pod IP
        if (endpoints.isEmpty()) { System.out.println("  every call fails: no endpoints (connection refused or 503 at the ingress)"); return; } // nothing behind the Service
        Map<String, Integer> hits = new LinkedHashMap<>();                      // calls per pod
        for (int i = 0; i < calls; i++) hits.merge(endpoints.get(i % endpoints.size()).name(), 1, Integer::sum); // spread calls
        System.out.println("  " + calls + " calls to orders:80 -> " + hits);    // the spread
    }                                                                           // end route

    public static void main(String[] args) {                                    // three pods, one starting up
        List<Pod> pods = List.of(new Pod("orders-a", "10.1.0.5", "orders", true),  // ready
            new Pod("orders-b", "10.1.1.7", "orders", true),                    // ready
            new Pod("orders-c", "10.1.2.9", "orders", false));                  // still starting: readiness probe failing
        route("orders", pods, 9);                                               // the right selector
        route("order", pods, 9);                                                // a typo in the Service's selector
    }                                                                           // end main
}                                                                               // end class
```

```text
selector app=orders: endpoints [10.1.0.5:8080, 10.1.1.7:8080]
  9 calls to orders:80 -> {orders-a=5, orders-b=4}
selector app=order: endpoints []
  every call fails: no endpoints (connection refused or 503 at the ingress)
```

Note the readiness link: a pod that's running but not ready gets no traffic. That's exactly what makes rolling updates safe, and why a wrong readiness probe either sends traffic to cold pods or takes every pod out (Day 7).

## 7. Ingress: HTTP routing from outside
> **In one line:** an Ingress is a set of host and path rules that send outside HTTP(S) traffic to Services; an ingress controller (ingress-nginx, the AWS Load Balancer Controller, and others) does the actual work; with several matching paths the longest wins, and `Exact` beats `Prefix` on a tie.
>
> **Picture:** a reception desk with a directory board: "orders: 2nd floor; orders/admin: 2nd floor, room 5; everything else: front desk".

```yaml
apiVersion: networking.k8s.io/v1
kind: Ingress
metadata:
  name: shop
  namespace: shop
spec:
  ingressClassName: nginx
  tls:
    - hosts: [api.shop.com]
      secretName: api-shop-tls          # certificate and key in a TLS Secret
  rules:
    - host: api.shop.com
      http:
        paths:
          - path: /orders
            pathType: Prefix
            backend:
              service:
                name: orders
                port:
                  number: 80
          - path: /payments
            pathType: Prefix
            backend:
              service:
                name: payments
                port:
                  number: 80
```

The `Prefix` rule compares whole path *elements* split on `/`, not characters. This program implements the documented rules and checks itself against the examples table in the Kubernetes docs:

```java
import java.util.*;                                                             // lists

public class IngressMatch {                                                     // Ingress path matching
    record Rule(String path, boolean exact, String backend) {}                  // one path rule

    static List<String> parts(String p) {                                       // "/aaa/bbb/" -> [aaa, bbb]
        List<String> out = new ArrayList<>();                                   // path elements
        for (String s : p.split("/")) if (!s.isEmpty()) out.add(s);             // ignore empty pieces (trailing slash)
        return out;                                                             // elements
    }                                                                           // end parts

    static boolean match(Rule r, String req) {                                  // does one rule match the request path?
        if (r.exact()) return r.path().equals(req);                             // Exact: the same string, case-sensitive
        List<String> a = parts(r.path()), b = parts(req);                       // Prefix: compare elements
        return a.size() <= b.size() && b.subList(0, a.size()).equals(a);        // every rule element equals the request's
    }                                                                           // end match

    static String pick(List<Rule> rules, String req) {                          // choose among matching rules
        Rule best = null;                                                       // winner so far
        for (Rule r : rules) {                                                  // each rule
            if (!match(r, req)) continue;                                       // skip non-matching
            if (best == null || r.path().length() > best.path().length()        // longest path wins
                || (r.path().length() == best.path().length() && r.exact() && !best.exact())) best = r; // then Exact over Prefix
        }                                                                       // end rules
        return best == null ? "default backend" : best.backend();               // nothing matched
    }                                                                           // end pick

    public static void main(String[] args) {                                    // the docs' examples, then routing
        String[][] docs = {{"/foo", "E", "/foo/", "No"}, {"/foo/", "E", "/foo", "No"}, {"/foo", "P", "/foo/", "Yes"}, // from kubernetes.io
            {"/aaa/bb", "P", "/aaa/bbb", "No"}, {"/aaa/bbb/", "P", "/aaa/bbb", "Yes"}, {"/aaa/bbb", "P", "/aaa/bbb/ccc", "Yes"}, // more rows
            {"/aaa/bbb", "P", "/aaa/bbbxyz", "No"}, {"/", "P", "/anything", "Yes"}};  // and two more
        int agree = 0;                                                          // rows where we agree with the docs
        for (String[] d : docs) if ((match(new Rule(d[0], d[1].equals("E"), "x"), d[2]) ? "Yes" : "No").equals(d[3])) agree++; // compare
        System.out.println("docs examples agreed: " + agree + "/" + docs.length); // self-check
        List<Rule> rules = List.of(new Rule("/", false, "frontend"), new Rule("/orders", false, "orders"), // a site's rules
            new Rule("/orders/admin", false, "orders-admin"), new Rule("/orders", true, "orders-exact")); // a longer prefix and an exact twin
        for (String req : List.of("/orders", "/orders/42", "/orders/admin/users", "/ordersx", "/help")) // requests
            System.out.printf("%-20s -> %s%n", req, pick(rules, req));          // where each goes
    }                                                                           // end main
}                                                                               // end class
```

```text
docs examples agreed: 8/8
/orders              -> orders-exact
/orders/42           -> orders
/orders/admin/users  -> orders-admin
/ordersx             -> frontend
/help                -> frontend
```

`/ordersx` goes to `frontend` (the `/` rule), not to `orders`: element-wise matching protects you from accidental string prefixes. Ingress has a successor, the **Gateway API** (`Gateway` and `HTTPRoute` objects), which splits the cluster operator's part from each team's routes; the ideas are the same.

## 8. ConfigMaps and Secrets
> **In one line:** ConfigMaps hold plain settings and Secrets hold sensitive ones; both reach the pod as environment variables (fixed until the pod restarts) or as mounted files (updated eventually, except `subPath` mounts); a Secret is only base64-encoded and stored unencrypted in etcd unless the cluster enables encryption at rest.
>
> **Picture:** the recipe binder on the kitchen shelf (ConfigMap) and a sealed envelope (Secret) whose "seal" is only a fold that anyone can open, so you still lock the office.

```yaml
apiVersion: v1
kind: ConfigMap
metadata:
  name: orders-config
  namespace: shop
data:
  SPRING_PROFILES_ACTIVE: prod
  ORDERS_PAGE_SIZE: "50"              # values are strings: quote numbers
---
apiVersion: v1
kind: Secret
metadata:
  name: orders-db
  namespace: shop
type: Opaque
stringData:                            # plain text in; stored base64-encoded in data
  password: s3cret
```

A Secret's `data` values are base64. Encoding isn't encryption; anyone can reverse it, as this real `base64` session shows:

```bash
# sandbox: base64 hides nothing
printf 's3cret' | base64                                    # how the password appears in the Secret's data field
printf 'czNjcmV0' | base64 -d && echo                       # and anyone can turn it back
printf 'line1\n' | base64                                   # careful: a trailing newline is part of the value
```

```text
czNjcmV0
s3cret
bGluZTEK
```

The trailing newline catch is real: `echo 's3cret' | base64` encodes `s3cret\n`, and the app then fails to log in with a password that "looks right".

| Delivery | Picks up changes? | Good for |
|---|---|---|
| `env` / `envFrom` | no, only after a pod restart | settings read once at startup (most Spring properties) |
| Mounted volume (files) | yes, eventually (kubelet sync plus cache delay) | certificates, files the app re-reads |
| Mounted with `subPath` | never | avoid for things that change |

Protecting Secrets properly: turn on encryption at rest for etcd (managed clusters offer KMS encryption), limit `get`/`list` on Secrets with RBAC (remember that anyone who can create pods in a namespace can read its Secrets through a pod), and for real systems sync from a secret manager (AWS Secrets Manager or Vault via the External Secrets Operator or the Secrets Store CSI driver) so Git never holds a secret. For Spring Boot, mounted Secrets work nicely with `spring.config.import=optional:configtree:/etc/secrets/`. A common trick for env-based config: put a hash of the ConfigMap in a pod template annotation, so a config change also changes the template and triggers a normal rolling restart.

## 9. Namespaces and working with `kubectl`
> **In one line:** namespaces group a team's or an environment's objects and are the unit for access rules and quotas; `kubectl apply -f` with files in Git is the normal way to change things, and a handful of read commands answer most questions.
>
> **Picture:** floors in an office building: each team has its own floor, its own keys and its own budget, but they share the lifts and the reception.

```bash
# not run: there is no cluster here
kubectl config current-context                              # which cluster am I talking to? (check before anything else)
kubectl get ns                                              # namespaces
kubectl apply -f k8s/ -n shop                               # create or update everything in the folder
kubectl diff -f k8s/ -n shop                                # what apply would change, before applying
kubectl get pods -n shop -o wide                            # pods with node and IP
kubectl describe pod orders-7d9f8c6b5-x2kq4 -n shop         # events: scheduling, pulls, probe failures
kubectl logs deploy/orders -n shop --since=10m              # logs from one pod of the Deployment
kubectl get endpointslices -n shop -l kubernetes.io/service-name=orders   # which pod IPs back the Service
kubectl port-forward svc/orders 8080:80 -n shop             # call the Service from your laptop
kubectl exec -it deploy/orders -n shop -- sh                # a shell inside a pod (if the image has one)
kubectl get events -n shop --sort-by=.lastTimestamp         # recent events in the namespace
```

Namespaces don't isolate the network by default: any pod can reach any Service in any namespace unless NetworkPolicies say otherwise. Names are unique per namespace, which is why the same `orders` manifests can run in `staging` and `prod` namespaces (or, more safely, in separate clusters).

## 10. One request, end to end
> **In one line:** a user's request to `https://api.shop.com/orders/42` passes DNS, a cloud load balancer, the ingress controller (TLS and routing), the `orders` Service's virtual IP, and lands on one ready pod's port 8080.
>
> **Picture:** a parcel going from the city sorting office to the building's post room, to the right floor, to whichever colleague is at their desk.

| Hop | What happens | Kubernetes object | Breaks when |
|---|---|---|---|
| 1. DNS | `api.shop.com` resolves to the cloud load balancer | (external DNS record, often managed by ExternalDNS) | record missing or stale |
| 2. Load balancer | forwards to the ingress controller's pods or nodes | Service type LoadBalancer of the controller | security groups, unhealthy targets |
| 3. Ingress controller | terminates TLS, matches host and path | Ingress, TLS Secret | wrong `ingressClassName`, path rules, expired certificate |
| 4. Service | picks one ready endpoint | Service, EndpointSlices | selector typo, no ready pods, wrong `targetPort` |
| 5. Pod | Spring Boot handles `GET /orders/42` | Pod from the Deployment | app errors, not listening on 8080 |

Debug the same way as Day 3's ladder, from the bottom: `kubectl port-forward` straight to a pod (does the app work?), then to the Service (are there endpoints?), then through the Ingress (rules, TLS), then from outside (DNS, load balancer).

## 11. Common mistakes
> **In one line:** most early Kubernetes pain is wiring: labels that don't match, ports that don't line up, imperative changes that `apply` undoes, and Secrets treated as if they were safe.
>
> **Picture:** a switchboard where half the cables are plugged into the wrong sockets.

| Mistake | What goes wrong | Do this instead |
|---|---|---|
| Service selector doesn't match the pod labels | the Service has no endpoints; calls fail | copy labels exactly; check EndpointSlices |
| `targetPort` differs from the container's port | connection refused through the Service | `targetPort` = the port the app listens on (or a named port) |
| Creating bare Pods | nobody replaces them when they die | always a Deployment (or Job, StatefulSet) |
| `kubectl delete pod` to "remove" a replica | the ReplicaSet creates a new one | change `replicas` in the Deployment |
| `kubectl scale` / `set image` then `apply` of an old file | the file silently reverts the change | change the YAML in Git and apply |
| Changing a Deployment's `selector` | not allowed after creation (apps/v1) | pick stable labels (`app`) from the start |
| Unquoted numbers in ConfigMaps | YAML type errors (`data` values must be strings) | quote them: `"50"` |
| Expecting env vars from a ConfigMap to update | old values until restart | restart (or a config-hash annotation), or mount as files |
| Thinking Secrets are encrypted | anyone with etcd or broad API access reads them | encryption at rest, RBAC, an external secret manager |
| `echo` into base64 for Secret values | a hidden trailing newline in the password | `printf`, or `stringData` |
| Ingress without a controller or with the wrong class | rules exist but nothing serves them | install a controller; set `ingressClassName` |
| `latest` image tag in Deployments | pods on different nodes run different builds | immutable version tags or digests |

## 12. Every-corner checklist
> **In one line:** twelve questions before you call a service's core manifests done.
>
> **Picture:** the pilot's walk-around before take-off.

1. Is the workload a Deployment (not a bare Pod), with an immutable image tag?
2. Do the Deployment's selector, the template labels and the Service's selector all match?
3. Does the Service's `targetPort` match the container port, and does the app bind `0.0.0.0`?
4. Is the Service type right (ClusterIP inside, Ingress or LoadBalancer for outside)?
5. Do Ingress paths use the right `pathType`, with TLS and the right `ingressClassName`?
6. Is configuration in a ConfigMap and sensitive values in Secrets (or synced from a secret manager)?
7. Do you know which config needs a restart to change, and is there a way to trigger one?
8. Are Secrets protected by encryption at rest and RBAC, and kept out of Git?
9. Is everything in a namespace, with manifests in Git and applied declaratively?
10. Is `revisionHistoryLimit` sensible and have you practised `rollout undo`?
11. Can you trace a request through DNS, load balancer, ingress, Service and pod?
12. Are probes, resources and rollout settings done too? (Day 7.)

## 13. Interview questions with answers
> **In one line:** ten questions that keep coming up, each with a short, complete answer.
>
> **Picture:** flashcards in your pocket on the way to the interview.

1. **What is a Pod and why not just containers?** The smallest deployable unit: one or more containers sharing a network namespace and volumes, scheduled together; it lets tightly coupled helpers (sidecars, init containers) live beside the app.
2. **Deployment vs ReplicaSet?** A ReplicaSet keeps N identical pods; a Deployment manages ReplicaSets across versions, doing rolling updates and rollbacks.
3. **How does Kubernetes keep the desired number of pods?** Controllers watch the desired state in the API server and continuously reconcile the actual state: create pods when too few, delete when too many.
4. **What does a Service do?** Gives a stable virtual IP and DNS name to the ready pods matching its selector and load-balances connections across them.
5. **ClusterIP vs NodePort vs LoadBalancer?** ClusterIP is internal only; NodePort opens a port (30000–32767) on every node; LoadBalancer asks the cloud for an external load balancer.
6. **What is an Ingress?** HTTP routing rules (hosts, paths, TLS) from outside to Services, implemented by an ingress controller.
7. **ConfigMap vs Secret?** Both hold configuration; Secrets are for sensitive data, base64-encoded, handled more carefully (RBAC, encryption at rest, not shown by default), but not encrypted by default.
8. **How do pods pick up a changed ConfigMap?** Environment variables only on restart; mounted files eventually, except with `subPath`.
9. **How do labels and selectors work?** Labels tag objects; selectors (equality and set-based) query them; Deployments, Services and many tools find their objects this way.
10. **How do you roll back a bad deploy?** `kubectl rollout undo deploy/name` switches back to the previous ReplicaSet (or revert the change in Git and apply).

## 14. Scenario-based questions
> **In one line:** real situations, each with the steps you'd take, in order.
>
> **Picture:** the on-call engineer's notebook of "what I did last time".

1. **The Service exists, pods are Running, but calls through the Service fail.** Check EndpointSlices: empty means the selector doesn't match the pod labels or the pods aren't ready; non-empty means check `targetPort` against the container port.
2. **You deleted a misbehaving pod and an identical one appeared.** The ReplicaSet replaced it. Fix the cause (image, config) in the Deployment; to stop it entirely scale the Deployment to 0.
3. **New pods show `ImagePullBackOff`.** The image name or tag is wrong, or the node can't authenticate to the registry. Check `kubectl describe pod` events; fix the tag or add `imagePullSecrets` / node registry permissions.
4. **A teammate scaled to 10 by hand during a sale; the next deploy put it back to 3.** The YAML still says 3. Keep replicas in Git or let an HPA own them (Day 7) and drop `replicas` from the applied file.
5. **The app still uses the old feature flag after the ConfigMap changed.** It's read from an environment variable. Restart the Deployment (`kubectl rollout restart`) or use a config-hash annotation; for live reload, mount as a file and re-read it.
6. **The database password "looks right" but the app can't log in.** The Secret was created from `echo`, which added a newline. Recreate with `printf` or `stringData`.
7. **`/orders` works through the Ingress but `/orders-v2` goes to the frontend.** `Prefix` matches whole path elements, so `/orders` doesn't match `/orders-v2`. Add a rule for `/orders-v2`.
8. **The Ingress has rules but returns 404 for everything.** No controller handles its class. Check `ingressClassName` and that the controller is running and watching this namespace.
9. **A security review finds database passwords readable by many developers.** They can read Secrets (or create pods) in the namespace. Tighten RBAC, enable encryption at rest, and move to a secret manager with the External Secrets Operator.
10. **A service in namespace `payments` can't resolve `orders`.** Short names only work within the same namespace. Use `orders.shop` or `orders.shop.svc.cluster.local`.
11. **After a deploy, half the traffic gets errors.** The new pods became ready before they could really serve (or have a bug). `kubectl rollout undo`, then fix the readiness probe and the bug (Day 7).
12. **You need a database's managed hostname to look like an in-cluster Service.** Create a Service of type ExternalName pointing at it, so apps use `db.shop` and the target can change without app changes.
13. **Changing the Deployment's selector to add a label fails.** The selector is immutable in `apps/v1`. Create a new Deployment with the new selector, move traffic, delete the old one.
14. **Somebody ran `kubectl apply` against production thinking it was staging.** Always check `kubectl config current-context`; use separate clusters or contexts with clear names, restrict production access, and deploy through CI or GitOps rather than laptops.

## 15. Practice tasks
> **In one line:** short exercises to do with the programs above.
>
> **Picture:** practice scales before playing a piece.

1. In `Reconcile`, delete two pods in the same tick. How many does the next pass create, and what are their names?
2. In `Selector`, write a selector that picks only `orders-b` (the canary). Then one that picks everything in `prod` except payments.
3. In `RollBounds`, find the smallest replica count where the default settings allow one pod to be unavailable.
4. In `ServiceRouting`, mark `orders-a` not ready too. How are 9 calls spread now?
5. In `IngressMatch`, add `/orders/` as an `Exact` rule. Where do `/orders` and `/orders/` go?
6. Write the Deployment, Service, Ingress and ConfigMap for a `payments` service from memory, then compare with sections 5–8.
7. Then do the [Day 6 practice set](day-06-practice-problems.md).

## 16. Quick revision
> **In one line:** the whole day in ten lines.
>
> **Picture:** the sticky note on your monitor.

- You declare desired state; controllers reconcile forever; deleting an owned pod just recreates it.
- Pod = containers sharing IP and volumes; disposable; never created bare.
- Labels tag, selectors query (`=`, `!=`, `in`, `notin`, exists, `!`); a label typo silently breaks wiring.
- Deployment → ReplicaSet per template version → Pods; rollback with `rollout undo`; 10 old ReplicaSets kept.
- maxSurge and maxUnavailable default to 25%: surge rounds up, unavailable rounds down.
- Service = stable VIP + DNS (`svc.ns.svc.cluster.local`) over *ready* matching pods; `port` vs `targetPort`.
- ClusterIP (inside), NodePort (30000–32767), LoadBalancer (cloud LB), headless (pod IPs), ExternalName (CNAME).
- Ingress: host and path rules via a controller; Prefix matches whole elements; longest wins, then Exact.
- ConfigMap/Secret as env (restart needed) or files (updated eventually, not with subPath); 1 MiB limit.
- Secrets are base64, unencrypted in etcd by default: encryption at rest, RBAC, external secret managers.

---

**Next:** [Day 6 practice set](day-06-practice-problems.md), then [Day 7: Kubernetes in production](day-07-kubernetes-in-production.md).
