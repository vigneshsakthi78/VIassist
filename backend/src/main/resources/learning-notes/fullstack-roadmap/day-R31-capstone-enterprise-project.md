# Fullstack Roadmap Day R31: Capstone: an Enterprise Order Platform (Spring Boot 3 + Angular + PostgreSQL + Kafka + Redis, on Docker Compose, Kubernetes and AWS)

**Goal:** turn everything from R1–R29 and [Project B](../projects/02-ecommerce-microservices.md) into one project you can build, demo, deploy and **tell as a story in an interview**: an Angular front end, Spring Boot services, PostgreSQL, the transactional outbox to Kafka, a Redis cache, JWT with refresh-token rotation, observability, Docker Compose, Kubernetes on AWS, and CI/CD.

**Plan position:** Month 6, the capstone (last core day). Builds on Project B (read it first: it has the service-by-service code for catalog, order, payment and notification, the saga, Resilience4j and the outbox details). This day adds what Project B leaves out: **the Angular front end, Redis, refresh tokens, AWS, CD and the build plan**, and it **runs a working slice end to end**.

**How this note was verified:** I built a **walking skeleton** (a thin version that already goes through every layer) and ran it on the box:
- **Spring Boot 3.5.16** on Java 21.0.13 (Maven 3.9.11), one service `shop-api` holding the catalog + order modules and a stand-in payment consumer;
- **PostgreSQL 16.16** (official binaries from the `embedded-postgres` jar, since the box has no Docker), schema by **Flyway**;
- **Apache Kafka 4.3.2** in KRaft mode (no ZooKeeper), one broker;
- **Valkey 8.1.4** as the Redis server. Valkey is the open-source fork of Redis and speaks the same protocol (it reports `redis_version:7.2.4`); I couldn't build Redis itself (no `make` on the box). Spring Data Redis talks to it unchanged;
- the **Angular 22.3.2** data layer and components (HttpClient, functional interceptors, signals) running in node against the real service: a server-side render of the app and a component test with **no mocks**;
- `kubeconform` (Kubernetes 1.33 schemas) on the manifests and `actionlint` on the CI workflow.

All outputs below are pasted from those runs (I trimmed log prefixes, and say so where I did). **Not run (no Docker, cluster or AWS account on the box):** `docker build`/`docker compose up`, a Kubernetes cluster, AWS (EKS, RDS, ElastiCache, MSK), the CI pipeline itself, Grafana/Tempo/Prometheus servers, a real browser. Those parts say **from memory, not run on the box**. Note: Project B assumes Spring Boot 4; you asked for **3.x**, so this capstone uses 3.5.16 (differences in §13).

---

## 1. What we are building
> **In one line:** a B2B ordering platform for a shipping-supplies business: customers browse products, place orders that are paid asynchronously, and see the status live; admins manage prices.
>
> **Picture:** a ship chandler's shop (the store that supplies ships in port) that went online: the counter (Angular), the clerks (Spring services), the ledger (PostgreSQL), the notice board where clerks pin "order placed" notes (Kafka), and a whiteboard of today's prices so nobody walks to the ledger for every question (Redis).

**New terms (quick):**
- **Walking skeleton**: the thinnest end-to-end version (UI -> API -> DB -> Kafka -> back) built first, then thickened. It proves the architecture early.
- **Modular monolith**: one deployable app with strict internal modules; split into microservices later where it pays off.
- **Outbox**: the event row saved in the same DB transaction as the business data; a relay publishes it to Kafka (R12, Project B §M4).
- **Idempotency key**: a client-chosen id that makes retries safe (same key = same result).
- **Refresh-token rotation**: every refresh returns a new refresh token and invalidates the old one; reusing an old one revokes the whole login.
- **Cache-aside**: read the cache, on a miss read the DB and fill the cache; on writes update the DB and evict the cache.
- **SLO**: service level objective, e.g. "99.5% of order placements succeed within 500 ms over 30 days".

**Requirements (short; full list in Project B §2):** browse products (public, cached); place an order with an idempotency key (202 Accepted); payment happens asynchronously via Kafka; the order becomes PAID or CANCELLED; customers see only their orders, admins see all; admins change prices (cache must not serve stale prices for long); peak 200 orders/s, 5,000 catalog reads/s.

## 2. Architecture and diagram
> **In one line:** Angular talks only to a gateway; services own their databases; services talk to each other through Kafka events, never through each other's tables; Redis sits beside the catalog for hot reads.

```mermaid
flowchart LR
    subgraph Browser
      NG[Angular 22 SPA<br/>signals, interceptors]
    end
    NG -->|HTTPS + JWT| ALB[AWS ALB / Ingress]
    ALB --> WEB[nginx: Angular static files]
    ALB --> GW[API gateway<br/>Spring Cloud Gateway]
    GW --> AUTH[auth: login, refresh rotation<br/>or Keycloak / Cognito]
    GW --> CAT[catalog service]
    GW --> ORD[order service]
    CAT --- REDIS[(Redis / ElastiCache<br/>product cache)]
    CAT --- CDB[(PostgreSQL: catalog)]
    ORD --- ODB[(PostgreSQL: orders + outbox)]
    ORD -->|outbox relay| K{{Kafka / MSK}}
    K -->|order.created| PAY[payment service]
    PAY -->|payment.result| K
    K -->|payment.result| ORD
    K -->|order.paid / cancelled| NOT[notification service]
    ORD -.->|SSE status| NG
    ORD & CAT & PAY -.->|OTLP traces, metrics, logs| OBS[OpenTelemetry Collector -> Prometheus, Tempo, Loki, Grafana]
```

**The flow for one order (each step was run in the slice, §6–§8):**
1. Angular sends `POST /api/orders` with a JWT and an `Idempotency-Key`.
2. The order service, in **one** PostgreSQL transaction, inserts the order, its items and an **outbox** row; replies **202** with status `CREATED`.
3. The relay publishes the outbox row to `order.created` (key = order id, so all events of one order stay in order on one partition), then marks it sent.
4. The payment service consumes it and publishes `payment.result`.
5. The order service consumes the result **idempotently** (a `processed_event` table) and sets `PAID`/`CANCELLED`.
6. Angular sees the new status (polling in the slice; SSE in the full design, R29).

**Why this shape (the trade-offs you'll be asked about):**
| Decision | Why | Cost |
|---|---|---|
| Async payment via Kafka | the order API stays fast and up when payment is slow | eventual consistency; the UI must show "processing" |
| Outbox instead of "save then send" | no lost or phantom events (dual write problem) | a relay to run; at-least-once delivery, so consumers dedupe |
| DB per service | teams deploy independently; no hidden coupling | no cross-service joins; data duplicated via events |
| Redis cache-aside for products | 5,000 reads/s without hammering PostgreSQL | staleness window; eviction races (practice P3) |
| JWT access token + rotating refresh token | stateless API checks; short-lived access | refresh logic in the client; token theft handling |
| Start as a modular monolith | one deployable while the domain is still moving | must keep module boundaries strict to split later |

## 3. Module breakdown
> **In one line:** split by business capability on both sides: Angular feature folders mirror Spring modules/services, and only `shared`/`events` contracts are common.

**Backend (Maven multi-module, as in Project B §1.1, plus auth and Redis):**
```text
platform/
  pom.xml                     parent: Spring Boot BOM, Java 21, plugin versions
  events/                     event records (OrderCreated v1, PaymentResult v1) + JSON schema; the ONLY shared module
  gateway/                    Spring Cloud Gateway: routing, JWT check, rate limit, CORS
  auth-service/               login, refresh rotation, JWKS (or replace with Keycloak/Cognito)
  catalog-service/            products, prices, stock; Redis cache; consumes order.created for stock reservation
  order-service/              orders, idempotency, outbox + relay, saga reactions, SSE status
  payment-service/            payment provider client with Resilience4j; outbox; consumes order.created
  notification-service/       emails on order.paid / order.cancelled
  deploy/                     compose.yaml, k8s/, terraform/
```
Rules: no service depends on another service's module; only on `events`. Each service owns its schema (Flyway in each). The slice on the box is `catalog` + `order` + a fake payment listener in **one** app (`shop-api`), with the same package boundaries, which is how I'd start the real project too (§11, week 1).

**Frontend (Angular, R27 structure):**
```text
web/src/app/
  core/          auth store (signals), interceptors (auth + refresh, idempotency, error), guards, app config
  shared/ui/     buttons, money pipe (en-IN), table, status badge  (presentational only)
  features/
    catalog/     product list + card (data-access: ShopApi.product)
    orders/      place order, order status (SSE / polling), my orders
    admin/       price editor (role ADMIN, canMatch guard)
  app.routes.ts  lazy routes per feature
```

## 4. API contract
> **In one line:** REST + JSON, versioned by path when breaking, errors as RFC 9457 Problem Details, async operations return 202 and a resource to watch.

| Method and path | Auth | Request | Responses |
|---|---|---|---|
| `POST /api/auth/login` | public | `{username, password}` | 200 `{accessToken, refreshToken, expiresIn}`, 401 |
| `POST /api/auth/refresh` | public (refresh token in body; in the browser better an HttpOnly cookie) | `{refreshToken}` | 200 new pair, 401 `unknown`/`expired`/`revoked`/`reuse detected` |
| `GET /api/products/{id}` | public | | 200 product, 404 |
| `PUT /api/admin/products/{id}/price` | ADMIN | `{price}` | 200, 403 for customers |
| `POST /api/orders` | CUSTOMER | header `Idempotency-Key`, `{lines:[{productId, qty 1..100}] (1..20 lines)}` | **202** new order `CREATED`, **200** same key again (same order), 400 problem details, 401 |
| `GET /api/orders/{id}` | owner or ADMIN | | 200, **404** for other customers (don't reveal existence) |
| `GET /api/orders/{id}/events` | owner | | `text/event-stream` status events (full design, from memory) |

**Real requests against the slice:**

```text
$ curl -s -X POST localhost:8090/api/auth/login -H "Content-Type: application/json" -d '{"username":"vicky","password":"pass"}'
{"accessToken": "eyJhbGciOiJIUzI1NiJ9.eyJpc3MiOiJzaG9wLWF...(JWT)", "refreshToken": "k2lysCi9vp3b...(opaque)", "expiresIn": 5}

# JWT payload (base64url-decoded middle part):
{"iss": "shop-api", "sub": "vicky", "exp": 1796801743, "iat": 1796801738, "roles": ["CUSTOMER"]}

$ curl -s localhost:8090/api/products/1
{"id":1,"name":"Container seal (box of 100)","price":49.00,"stock":500}

$ curl -si -X POST localhost:8090/api/orders -H "Authorization: Bearer $T" -H "Idempotency-Key: demo-key-1" -H "Content-Type: application/json" -d '{"lines":[{"productId":3,"qty":4}]}'
HTTP/1.1 202 
Content-Type: application/json

{"id":"39434bf3-b0c7-4c2f-83d8-cc56b25816e7","customer":"vicky","status":"CREATED","total":482.00}


$ curl -s -X POST localhost:8090/api/orders ... -d '{"lines":[]}'   # empty order
{"type":"about:blank","title":"Bad Request","status":400,"detail":"validation failed","instance":"/api/orders","errors":["must not be empty"]}

$ curl -s -X POST localhost:8090/api/orders ... (no Idempotency-Key header)
{"timestamp":"2026-12-09T07:35:38.432+00:00","status":400,"error":"Bad Request","message":"Required header 'Idempotency-Key' is not present.","path":"/api/orders"}
```

**Points to notice:** the access token is a JWT (`sub`, `roles`, `iss`, 5 s `exp` only for this demo); the refresh token is **opaque random bytes**, not a JWT, and only its SHA-256 is stored in PostgreSQL. `202` + the order resource is the async contract. The two 400s have **different shapes**: my Problem Details handler covers bean validation, but the missing-header error still uses Spring Boot's default error body. In the real project set `spring.mvc.problemdetails.enabled=true` and handle `MissingRequestHeaderException` too, so Angular parses one error format. Publish the contract as **OpenAPI** (springdoc) and generate the Angular client types from it in CI (from memory, not run on the box).

## 5. The backend slice (real code, Spring Boot 3.5.16)

```xml
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd">
  <modelVersion>4.0.0</modelVersion>
  <parent>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-parent</artifactId>
    <version>3.5.16</version>
  </parent>
  <groupId>com.dms</groupId>
  <artifactId>shop-api</artifactId>
  <version>0.1.0</version>
  <properties><java.version>21</java.version></properties>
  <dependencies>
    <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-web</artifactId></dependency>
    <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-validation</artifactId></dependency>
    <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-data-jpa</artifactId></dependency>
    <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-security</artifactId></dependency>
    <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-oauth2-resource-server</artifactId></dependency>
    <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-data-redis</artifactId></dependency>
    <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-cache</artifactId></dependency>
    <dependency><groupId>org.springframework.kafka</groupId><artifactId>spring-kafka</artifactId></dependency>
    <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-actuator</artifactId></dependency>
    <dependency><groupId>io.micrometer</groupId><artifactId>micrometer-registry-prometheus</artifactId></dependency>
    <dependency><groupId>io.micrometer</groupId><artifactId>micrometer-tracing-bridge-otel</artifactId></dependency>
    <dependency><groupId>org.flywaydb</groupId><artifactId>flyway-core</artifactId></dependency>
    <dependency><groupId>org.flywaydb</groupId><artifactId>flyway-database-postgresql</artifactId></dependency>
    <dependency><groupId>org.postgresql</groupId><artifactId>postgresql</artifactId><scope>runtime</scope></dependency>
  </dependencies>
  <build><plugins><plugin><groupId>org.springframework.boot</groupId><artifactId>spring-boot-maven-plugin</artifactId></plugin></plugins></build>
</project>
```

```yaml
server:
  port: 8090
  error:
    include-message: always     # demo only: shows the reason text; keep 'never' in production
spring:
  application:
    name: shop-api
  datasource:
    url: jdbc:postgresql://localhost:5433/shop
    username: app
  jpa:
    open-in-view: false
    hibernate.ddl-auto: validate
  data:
    redis:
      port: 6380
  cache:
    type: redis
    redis:
      time-to-live: 10m
  kafka:
    bootstrap-servers: localhost:9092
    producer:
      acks: all
      properties:
        enable.idempotence: true
    consumer:
      auto-offset-reset: earliest
    template:
      observation-enabled: true      # trace context travels in Kafka headers
    listener:
      observation-enabled: true
management:
  endpoints.web.exposure.include: health,prometheus,info
  endpoint.health.probes.enabled: true   # /actuator/health/liveness and /readiness for Kubernetes
  tracing.sampling.probability: 1.0
logging:
  pattern:
    level: "%5p [${spring.application.name},%X{traceId:-},%X{spanId:-}]"
  level:
    org.apache.kafka: warn
shop:
  jwt:
    secret: "dev-only-secret-change-me-0123456789abcdef0123456789abcdef"   # 32+ bytes for HS256; from a Secret in k8s
    access-ttl: 5s          # tiny for the demo; 5-15 min in real life
    refresh-ttl: 7d
```

```sql
create table product (
  id bigint primary key,
  name text not null,
  price numeric(12,2) not null check (price >= 0),
  stock int not null check (stock >= 0)
);
create table orders (
  id uuid primary key,
  customer text not null,
  status text not null,
  total numeric(12,2) not null,
  idempotency_key text not null,
  created_at timestamptz not null default now(),
  version int not null default 0,
  unique (customer, idempotency_key)            -- the same key from the same user = the same order
);
create table order_item (
  order_id uuid not null references orders(id),
  product_id bigint not null references product(id),
  qty int not null check (qty > 0),
  price numeric(12,2) not null,
  primary key (order_id, product_id)
);
create table outbox (
  id uuid primary key,
  aggregate_id uuid not null,
  type text not null,
  payload text not null,
  created_at timestamptz not null default now(),
  sent_at timestamptz
);
create index outbox_unsent on outbox (created_at) where sent_at is null;
create table processed_event (
  event_id uuid primary key,
  processed_at timestamptz not null default now()
);
create table refresh_token (
  id text primary key,                          -- SHA-256 of the token; the token itself is never stored
  username text not null,
  family uuid not null,
  expires_at timestamptz not null,
  used boolean not null default false,
  revoked boolean not null default false
);
insert into product values (1, 'Container seal (box of 100)', 49.00, 500), (2, 'Reefer monitoring unit', 899.00, 20), (3, 'Twist lock set', 120.50, 80);
```

**Order module: idempotency + outbox in one transaction:**

```java
package com.dms.shop;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.*;

@Service
class OrderService {
    private static final Logger log = LoggerFactory.getLogger(OrderService.class);
    private final JdbcTemplate db; private final CatalogService catalog; private final ObjectMapper json;
    OrderService(JdbcTemplate db, CatalogService catalog, ObjectMapper json) { this.db = db; this.catalog = catalog; this.json = json; }
    record Line(@NotNull Long productId, @Min(1) @Max(100) int qty) {}
    record PlaceOrder(@NotEmpty @Size(max = 20) List<@Valid Line> lines) {}
    record OrderView(UUID id, String customer, String status, BigDecimal total) {}

    /** One local transaction: order + items + outbox row. Kafka is NOT called here (no dual write). */
    @Transactional
    public Map.Entry<Boolean, OrderView> place(String customer, String idemKey, PlaceOrder cmd) {
        var existing = find(customer, idemKey);
        if (existing.isPresent()) return Map.entry(false, existing.get());           // retry of the same request
        UUID id = UUID.randomUUID();
        BigDecimal total = BigDecimal.ZERO;
        for (var l : cmd.lines()) total = total.add(catalog.get(l.productId()).price().multiply(BigDecimal.valueOf(l.qty())));
        int inserted = db.update("insert into orders (id, customer, status, total, idempotency_key) values (?, ?, 'CREATED', ?, ?) on conflict (customer, idempotency_key) do nothing",
                id, customer, total, idemKey);
        if (inserted == 0) return Map.entry(false, find(customer, idemKey).orElseThrow());   // a concurrent duplicate won the race
        for (var l : cmd.lines())
            db.update("insert into order_item values (?, ?, ?, ?)", id, l.productId(), l.qty(), catalog.get(l.productId()).price());
        try {
            String payload = json.writeValueAsString(Map.of("eventId", UUID.randomUUID(), "type", "OrderCreated", "version", 1, "orderId", id, "customer", customer, "total", total));
            db.update("insert into outbox (id, aggregate_id, type, payload) values (?, ?, 'OrderCreated', ?)", UUID.randomUUID(), id, payload);
        } catch (Exception e) { throw new IllegalStateException(e); }
        log.info("order {} created for {} total {}", id, customer, total);
        return Map.entry(true, new OrderView(id, customer, "CREATED", total));
    }

    Optional<OrderView> find(String customer, String key) {
        return db.query("select id, customer, status, total from orders where customer = ? and idempotency_key = ?", (rs, i) ->
                new OrderView(rs.getObject("id", UUID.class), rs.getString("customer"), rs.getString("status"), rs.getBigDecimal("total")), customer, key).stream().findFirst();
    }
    Optional<OrderView> get(UUID id) {
        return db.query("select id, customer, status, total from orders where id = ?", (rs, i) ->
                new OrderView(rs.getObject("id", UUID.class), rs.getString("customer"), rs.getString("status"), rs.getBigDecimal("total")), id).stream().findFirst();
    }
}

@RestController
@RequestMapping("/api/orders")
class OrderController {
    private final OrderService orders;
    OrderController(OrderService orders) { this.orders = orders; }

    @PostMapping
    ResponseEntity<OrderService.OrderView> place(@AuthenticationPrincipal Jwt jwt, @RequestHeader("Idempotency-Key") @NotBlank String key,
                                                 @Valid @RequestBody OrderService.PlaceOrder cmd) {
        var r = orders.place(jwt.getSubject(), key, cmd);
        return ResponseEntity.status(r.getKey() ? HttpStatus.ACCEPTED : HttpStatus.OK).body(r.getValue());
    }

    @GetMapping("/{id}")
    OrderService.OrderView get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        var o = orders.get(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        boolean admin = jwt.getClaimAsStringList("roles").contains("ADMIN");
        if (!admin && !o.customer().equals(jwt.getSubject())) throw new ResponseStatusException(HttpStatus.NOT_FOUND); // 404, don't reveal it exists
        return o;
    }
}
```

**Messaging: topics, outbox relay, stand-in payment, idempotent consumer:**

```java
package com.dms.shop;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.admin.NewTopic;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Configuration
class Topics {
    @Bean NewTopic orderCreated() { return TopicBuilder.name("order.created").partitions(3).replicas(1).build(); }
    @Bean NewTopic paymentResult() { return TopicBuilder.name("payment.result").partitions(3).replicas(1).build(); }
}

/** Outbox relay: publishes committed outbox rows, then marks them sent. At-least-once: a crash after send and before the update re-sends. */
@Component
class OutboxRelay {
    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private final JdbcTemplate db; private final KafkaTemplate<String, String> kafka;
    OutboxRelay(JdbcTemplate db, KafkaTemplate<String, String> kafka) { this.db = db; this.kafka = kafka; }

    @Scheduled(fixedDelay = 300) @Transactional
    public void publish() throws Exception {
        var rows = db.queryForList("select id, aggregate_id, payload from outbox where sent_at is null order by created_at limit 50 for update skip locked");
        for (var r : rows) {
            kafka.send("order.created", r.get("aggregate_id").toString(), (String) r.get("payload")).get(10, TimeUnit.SECONDS);  // key = orderId -> same partition, ordered
            db.update("update outbox set sent_at = now() where id = ?", r.get("id"));
            log.info("outbox {} published to order.created", r.get("id"));
        }
    }
}

/** Stands in for the payment service (a separate app in projects/02). Rule for the demo: totals over 1000 fail. */
@Component
class FakePaymentService {
    private static final Logger log = LoggerFactory.getLogger(FakePaymentService.class);
    private final KafkaTemplate<String, String> kafka; private final ObjectMapper json;
    FakePaymentService(KafkaTemplate<String, String> kafka, ObjectMapper json) { this.kafka = kafka; this.json = json; }

    @KafkaListener(topics = "order.created", groupId = "payment")
    public void on(String message) throws Exception {
        JsonNode e = json.readTree(message);
        boolean ok = new BigDecimal(e.get("total").asText()).compareTo(new BigDecimal("1000")) <= 0;
        String result = json.writeValueAsString(Map.of("eventId", UUID.randomUUID(), "type", ok ? "PaymentSucceeded" : "PaymentFailed", "orderId", e.get("orderId").asText()));
        log.info("payment for order {} -> {}", e.get("orderId").asText(), ok ? "succeeded" : "failed");
        kafka.send("payment.result", e.get("orderId").asText(), result);
    }
}

/** Order side: idempotent consumer. The processed_event insert and the status update are one transaction. */
@Component
class PaymentResultListener {
    private static final Logger log = LoggerFactory.getLogger(PaymentResultListener.class);
    private final JdbcTemplate db; private final ObjectMapper json;
    PaymentResultListener(JdbcTemplate db, ObjectMapper json) { this.db = db; this.json = json; }

    @KafkaListener(topics = "payment.result", groupId = "order")
    @Transactional
    public void on(String message) throws Exception {
        JsonNode e = json.readTree(message);
        if (db.update("insert into processed_event (event_id) values (?) on conflict do nothing", UUID.fromString(e.get("eventId").asText())) == 0) {
            log.info("duplicate event {} ignored", e.get("eventId").asText()); return;
        }
        String status = e.get("type").asText().equals("PaymentSucceeded") ? "PAID" : "CANCELLED";
        int n = db.update("update orders set status = ?, version = version + 1 where id = ? and status = 'CREATED'", status, UUID.fromString(e.get("orderId").asText()));
        log.info("order {} -> {} ({} row)", e.get("orderId").asText(), status, n);
    }
}
```

**How it works, line by line where it matters:**
1. `place()` is one `@Transactional` method: order, items and outbox row commit together or not at all. **Kafka isn't called inside the transaction.** If the app dies after commit, the outbox row is still there and the relay sends it later.
2. Idempotency is enforced by the database, not by a Java `if`: `unique (customer, idempotency_key)` + `insert ... on conflict do nothing`. If two identical requests race, one inserts, the other gets 0 rows and returns the winner's order (§7 shows 20 parallel requests).
3. The relay uses `for update skip locked`, so two app instances don't publish the same rows at the same time (each takes different rows). It is **at-least-once**: a crash after `send().get()` and before `update ... sent_at` re-sends (practice P2), which is why consumers dedupe.
4. `PaymentResultListener` inserts the event id into `processed_event` **in the same transaction** as the status update; a duplicate inserts 0 rows and is skipped. `where status = 'CREATED'` also stops a late duplicate from flipping a final state.
5. Messages are keyed by order id: all events for one order go to the same partition, in order.

## 6. Auth: JWT access tokens + refresh-token rotation (real)
> **In one line:** a short-lived JWT proves who you are on every request (checked with the signing key, no DB lookup); a long-lived, single-use refresh token gets a new pair; reuse of an old refresh token means it was stolen, so the whole login ("family") is revoked.
>
> **Picture:** a day pass (access token) that expires quickly, plus a cloakroom ticket (refresh token) you swap for a new ticket every time; if someone shows up with an old ticket, the cloakroom knows a copy exists and cancels all tickets of that coat.

```java
package com.dms.shop;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.web.SecurityFilterChain;

import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;

import javax.crypto.spec.SecretKeySpec;
import java.time.Duration;
import java.nio.charset.StandardCharsets;

@Configuration
public class SecurityConfig {
    private final SecretKeySpec key;
    SecurityConfig(@Value("${shop.jwt.secret}") String secret) {
        key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    }
    @Bean JwtEncoder jwtEncoder() { return new NimbusJwtEncoder(new ImmutableSecret<>(key)); }
    @Bean JwtDecoder jwtDecoder() {
        var d = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
        // default validator allows 60 s clock skew; with the demo's 5 s tokens that hid expiry, so skew = 0 here (keep ~30-60 s in prod)
        d.setJwtValidator(new DelegatingOAuth2TokenValidator<>(new JwtTimestampValidator(Duration.ZERO), new JwtIssuerValidator("shop-api")));
        return d;
    }

    @Bean SecurityFilterChain api(HttpSecurity http) throws Exception {
        var roles = new JwtGrantedAuthoritiesConverter();
        roles.setAuthoritiesClaimName("roles"); roles.setAuthorityPrefix("ROLE_");
        var conv = new JwtAuthenticationConverter(); conv.setJwtGrantedAuthoritiesConverter(roles);
        return http
            .csrf(c -> c.disable())                                   // stateless API with bearer tokens, no cookies
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(a -> a
                .requestMatchers("/api/auth/**", "/actuator/health/**", "/actuator/prometheus", "/error").permitAll()   // /error: else Spring's error page itself needs auth and every error becomes an empty 401
                .requestMatchers(HttpMethod.GET, "/api/products/**").permitAll()
                .requestMatchers("/api/admin/**").hasRole("ADMIN")
                .anyRequest().authenticated())
            .oauth2ResourceServer(o -> o.jwt(j -> j.jwtAuthenticationConverter(conv)))
            .build();
    }
}
```

```java
package com.dms.shop;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/** Login + refresh with rotation and reuse detection. In production an identity provider (Keycloak, Cognito) does this. */
@RestController
@RequestMapping("/api/auth")
public class AuthController {
    record Login(String username, String password) {}
    record Refresh(String refreshToken) {}
    record Tokens(String accessToken, String refreshToken, long expiresIn) {}

    private static final Map<String, List<String>> USERS = Map.of("vicky:pass", List.of("CUSTOMER"), "ravi:pass", List.of("CUSTOMER"), "admin:admin", List.of("CUSTOMER", "ADMIN")); // demo only
    private final JwtEncoder encoder; private final JdbcTemplate db;
    private final Duration accessTtl, refreshTtl;
    private final SecureRandom random = new SecureRandom();

    AuthController(JwtEncoder encoder, JdbcTemplate db, @Value("${shop.jwt.access-ttl}") Duration accessTtl, @Value("${shop.jwt.refresh-ttl}") Duration refreshTtl) {
        this.encoder = encoder; this.db = db; this.accessTtl = accessTtl; this.refreshTtl = refreshTtl;
    }

    @PostMapping("/login") @Transactional
    public Tokens login(@RequestBody Login in) {
        var roles = USERS.get(in.username() + ":" + in.password());
        if (roles == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "bad credentials");
        return issue(in.username(), roles, UUID.randomUUID());
    }

    @PostMapping("/refresh") @Transactional(noRollbackFor = ResponseStatusException.class)   // else the "revoke family" update is rolled back by the 401
    public Tokens refresh(@RequestBody Refresh in) {
        var rows = db.queryForList("select username, family, expires_at, used, revoked from refresh_token where id = ? for update", sha256(in.refreshToken()));
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "unknown refresh token");
        var r = rows.get(0);
        UUID family = (UUID) r.get("family");
        if ((Boolean) r.get("revoked")) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "refresh token revoked");
        if ((Boolean) r.get("used")) {                       // a used token came back: stolen copy or a buggy client
            db.update("update refresh_token set revoked = true where family = ?", family);   // log out every device of this login
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "refresh token reuse detected, family revoked");
        }
        if (((Timestamp) r.get("expires_at")).toInstant().isBefore(Instant.now())) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "refresh token expired");
        db.update("update refresh_token set used = true where id = ?", sha256(in.refreshToken()));
        String user = (String) r.get("username");
        return issue(user, USERS.entrySet().stream().filter(e -> e.getKey().startsWith(user + ":")).findFirst().orElseThrow().getValue(), family);
    }

    private Tokens issue(String user, List<String> roles, UUID family) {
        Instant now = Instant.now();
        var claims = JwtClaimsSet.builder().issuer("shop-api").subject(user).issuedAt(now).expiresAt(now.plus(accessTtl)).claim("roles", roles).build();
        String access = encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
        byte[] b = new byte[32]; random.nextBytes(b);
        String refresh = Base64.getUrlEncoder().withoutPadding().encodeToString(b);   // opaque, random, not a JWT
        db.update("insert into refresh_token (id, username, family, expires_at) values (?, ?, ?, ?)", sha256(refresh), user, family, Timestamp.from(now.plus(refreshTtl)));
        return new Tokens(access, refresh, accessTtl.toSeconds());
    }

    static String sha256(String s) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8))); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }
}
```

**The Angular side (real `HttpClient` + functional interceptors, run in node against the service):**

```ts
// The Angular data layer of the capstone, run in node against the real Spring Boot service:
// HttpClient + functional interceptors (bearer token, single-flight refresh, idempotency key).
import '@angular/compiler';
import { createEnvironmentInjector, inject, runInInjectionContext, InjectionToken, provideZonelessChangeDetection } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { platformServerTesting, ServerTestingModule } from '@angular/platform-server/testing';
import { EnvironmentInjector as EnvironmentInjectorToken } from '@angular/core';
import type { EnvironmentInjector } from '@angular/core';
import { HttpBackend, HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import type { HttpErrorResponse, HttpInterceptorFn, HttpRequest } from '@angular/common/http';  // types only (node strips them)
import type { Observable } from 'rxjs';
import { catchError, finalize, firstValueFrom, shareReplay, switchMap, throwError, map, forkJoin } from 'rxjs';
TestBed.initTestEnvironment(ServerTestingModule, platformServerTesting());   // gives a real root injector (zone, tokens) in node
TestBed.configureTestingModule({ providers: [provideZonelessChangeDetection()] });

const API = 'http://localhost:8090';
type Tokens = { accessToken: string; refreshToken: string; expiresIn: number };

class AuthStore {                       // in the real app: a signal-based service (R25), tokens in memory only
  tokens: Tokens | null = null;
  refreshCalls = 0;
  private refreshing$: Observable<Tokens> | null = null;
  private raw = new HttpClient(inject(HttpBackend));          // bypasses interceptors (no loop on /refresh)
  login(username: string, password: string) {
    return this.raw.post<Tokens>(`${API}/api/auth/login`, { username, password }).pipe(map((t) => (this.tokens = t)));
  }
  refresh(): Observable<Tokens> {      // single flight: concurrent 401s share one refresh call
    this.refreshing$ ??= this.raw.post<Tokens>(`${API}/api/auth/refresh`, { refreshToken: this.tokens?.refreshToken }).pipe(
      map((t) => { this.refreshCalls++; return (this.tokens = t); }),
      finalize(() => (this.refreshing$ = null)), shareReplay(1));
    return this.refreshing$;
  }
}
const AUTH = new InjectionToken<AuthStore>('auth');

const withToken = (req: HttpRequest<unknown>, t: Tokens | null) => t ? req.clone({ setHeaders: { Authorization: `Bearer ${t.accessToken}` } }) : req;
const authInterceptor: HttpInterceptorFn = (req, next) => {
  const auth = inject(AUTH);
  return next(withToken(req, auth.tokens)).pipe(catchError((e: HttpErrorResponse) => {
    if (e.status !== 401 || !auth.tokens || req.url.includes('/api/auth/')) return throwError(() => e);
    return auth.refresh().pipe(switchMap((t) => next(withToken(req, t))));   // retry once with the new token
  }));
};
const idempotencyInterceptor: HttpInterceptorFn = (req, next) =>       // every POST /api/orders carries a key; retries reuse it
  req.method === 'POST' && req.url.endsWith('/api/orders') && !req.headers.has('Idempotency-Key')
    ? next(req.clone({ setHeaders: { 'Idempotency-Key': crypto.randomUUID() } })) : next(req);

function app(): EnvironmentInjector {
  const parent = TestBed.inject(EnvironmentInjectorToken);   // one child injector per user = one browser tab each
  return createEnvironmentInjector([provideHttpClient(withInterceptors([idempotencyInterceptor, authInterceptor])),
    { provide: AUTH, useFactory: () => new AuthStore() }], parent);
}
const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms));
const err = async (p: Promise<unknown>) => { try { await p; return 'no error'; } catch (e: any) { return `${e.status} ${e.error?.errors ? e.error.detail + ' ' + JSON.stringify(e.error.errors) : e.error?.message ?? e.headers?.get('www-authenticate') ?? ''}`.trim(); } };

const vicky = app(), admin = app(), ravi = app();
const run = <T>(inj: EnvironmentInjector, fn: (http: HttpClient, auth: AuthStore) => Observable<T>) =>
  firstValueFrom(runInInjectionContext(inj, () => fn(inject(HttpClient), inject(AUTH))));

await run(vicky, (_h, a) => a.login('vicky', 'pass'));
const firstRefreshToken = vicky.get(AUTH).tokens!.refreshToken;
console.log('1) public catalog + Redis cache');
for (let i = 0; i < 3; i++) await run(vicky, (h) => h.get(`${API}/api/products/2`));
console.log('   3 GETs of product 2 -> DB loads so far:', await run(vicky, (h) => h.get(`${API}/api/products/2/db-loads`)));
await run(admin, (_h, a) => a.login('admin', 'admin'));
await run(admin, (h) => h.put(`${API}/api/admin/products/2/price`, { price: 849 }));
const p2: any = await run(vicky, (h) => h.get(`${API}/api/products/2`));
console.log('   after admin price change (cache evicted):', p2.name, p2.price, '| DB loads:', await run(vicky, (h) => h.get(`${API}/api/products/2/db-loads`)));
console.log('   customer tries the admin endpoint:', await err(run(vicky, (h) => h.put(`${API}/api/admin/products/2/price`, { price: 1 }))));

console.log('2) orders: idempotency, outbox -> Kafka -> payment -> status');
console.log('   no token:', await err(run(ravi, (h) => h.post(`${API}/api/orders`, { lines: [{ productId: 1, qty: 2 }] }))));
const key = crypto.randomUUID();
const place = (lines: object[], k?: string) => run(vicky, (h) => h.post<any>(`${API}/api/orders`, { lines }, { observe: 'response', ...(k ? { headers: { 'Idempotency-Key': k } } : {}) }));
const a1 = await place([{ productId: 1, qty: 2 }], key), a2 = await place([{ productId: 1, qty: 2 }], key);
console.log(`   first POST  -> ${a1.status} ${a1.body.status} total ${a1.body.total}`);
console.log(`   same key    -> ${a2.status} same order id: ${a1.body.id === a2.body.id}`);
const big = await place([{ productId: 2, qty: 2 }]);
console.log(`   big order   -> ${big.status} ${big.body.status} total ${big.body.total}`);
console.log('   invalid qty:', await err(place([{ productId: 1, qty: 0 }])));
const waitFor = async (id: string) => { for (let i = 0; i < 40; i++) { const o: any = await run(vicky, (h) => h.get(`${API}/api/orders/${id}`)); if (o.status !== 'CREATED') return o.status; await sleep(250); } return 'still CREATED'; };
console.log('   small order became:', await waitFor(a1.body.id), '| big order became:', await waitFor(big.body.id));
await run(ravi, (_h, a) => a.login('ravi', 'pass'));
console.log("   ravi reads vicky's order:", await err(run(ravi, (h) => h.get(`${API}/api/orders/${a1.body.id}`))));
console.log("   admin reads vicky's order:", ((await run(admin, (h) => h.get<any>(`${API}/api/orders/${a1.body.id}`))) as any).status);

console.log('3) access token expiry -> single-flight refresh');
const before = vicky.get(AUTH).refreshCalls;
await sleep(6000);                                          // access token lives 5 s in this demo
const three = await run(vicky, (h) => forkJoin([1, 2, 3].map(() => h.get<any>(`${API}/api/orders/${a1.body.id}`))));
console.log(`   3 parallel calls after expiry -> ${three.map((o: any) => o.status).join(', ')} | refresh calls for these 3: ${vicky.get(AUTH).refreshCalls - before}`);
console.log('4) refresh token reuse detection');
const raw = new HttpClient(vicky.get(HttpBackend));
console.log('   replay the FIRST (already used) refresh token:', await err(firstValueFrom(raw.post(`${API}/api/auth/refresh`, { refreshToken: firstRefreshToken }))));
console.log('   the current refresh token now:', await err(firstValueFrom(raw.post(`${API}/api/auth/refresh`, { refreshToken: vicky.get(AUTH).tokens!.refreshToken }))));
```

**Real output:**

```text
1) public catalog + Redis cache
   3 GETs of product 2 -> DB loads so far: 1
   after admin price change (cache evicted): Reefer monitoring unit 849 | DB loads: 2
   customer tries the admin endpoint: 403 Bearer error="insufficient_scope", error_description="The request requires higher privileges than provided by the access token.", error_uri="https://tools.ietf.org/html/rfc6750#section-3.1"
2) orders: idempotency, outbox -> Kafka -> payment -> status
   no token: 401 Bearer
   first POST  -> 202 CREATED total 98
   same key    -> 200 same order id: true
   big order   -> 202 CREATED total 1698
   invalid qty: 400 validation failed ["must be greater than or equal to 1"]
   small order became: PAID | big order became: CANCELLED
   ravi reads vicky's order: 404 404 NOT_FOUND
   admin reads vicky's order: PAID
3) access token expiry -> single-flight refresh
   3 parallel calls after expiry -> PAID, PAID, PAID | refresh calls for these 3: 1
4) refresh token reuse detection
   replay the FIRST (already used) refresh token: 401 refresh token reuse detected, family revoked
   the current refresh token now: 401 refresh token revoked
```

**Reading it:**
- Section 1: 3 GETs of a product = **1 DB load** (Redis served the other two); after the admin's price change the cache entry was evicted and the next read loaded 849 from PostgreSQL (DB loads: 2). A customer calling the admin endpoint got **403** with `insufficient_scope`; no token at all gets **401**.
- Section 2: the same `Idempotency-Key` returned **200 with the same order id**; validation errors come back as problem details; the 98.00 order became **PAID**, the 1698.00 order **CANCELLED** (the fake payment rejects totals over 1000), all through Kafka; another customer gets **404** for someone else's order, the admin can read it.
- Section 3: after the 5 s access token expired, **3 parallel requests caused exactly 1 refresh call** (single flight with `shareReplay`, R24), and all three were retried successfully.
- Section 4: replaying the first, already-used refresh token was detected (**reuse detected, family revoked**), and the user's current refresh token died with it (**revoked**). The DB rows (§8) show the whole family revoked.

**Three real bugs this slice hit (each is a good interview story):**
1. **Clock skew hid expiry.** My first run showed 0 refreshes after the token's 5 s lifetime: Spring's default `JwtTimestampValidator` accepts tokens up to **60 s after `exp`** (clock-skew allowance). Fine in production (keep 30–60 s), but it made my 5 s demo token live 65 s. I set the skew to 0 for the demo.
2. **The revocation was rolled back.** Reuse detection first did not revoke the current token: the `update ... set revoked = true` ran inside `@Transactional`, and then I **threw** the 401 exception, which **rolled the update back**. Fix: `@Transactional(noRollbackFor = ResponseStatusException.class)`. (Spring rolls back on any `RuntimeException` by default.)
3. **Every error was an empty 401.** The reason text (`refresh token revoked`) never reached the client because Spring Boot forwards errors to `/error`, which my security rules **required a token for**; so the error page itself returned 401. Fix: `permitAll()` on `/error`. (And `include-message: always` is a demo setting; keep it off in production.)

**Production choices (from memory, not run on the box):** use an identity provider (Keycloak, AWS Cognito, Entra ID) with **RS256** and a JWKS endpoint, so services verify with the public key and never hold the signing secret; in the browser keep the access token **in memory** and the refresh token in an **HttpOnly, Secure, SameSite=Strict cookie** scoped to `/api/auth/refresh` (JavaScript can't read it, so XSS can't steal it); or use a **BFF** (backend-for-frontend) holding tokens server-side (R27).

## 7. Kafka events (real)
> **In one line:** events are facts in the past tense (`OrderCreated`), versioned, keyed by aggregate id, delivered at least once, and consumed idempotently.

```text
$ kafka-topics.sh --describe --topic order.created
Topic: order.created  TopicId: gdfTX5RWRCuvqVCyAYEcew  PartitionCount: 3  ReplicationFactor: 1  Configs: min.insync.replicas=1,segment.bytes=1073741824
  Topic: order.created  Partition: 0  Leader: 1  Replicas: 1  Isr: 1  Elr:   LastKnownElr: 
  Topic: order.created  Partition: 1  Leader: 1  Replicas: 1  Isr: 1  Elr:   LastKnownElr: 
  Topic: order.created  Partition: 2  Leader: 1  Replicas: 1  Isr: 1  Elr:   LastKnownElr: 

$ kafka-console-consumer.sh --topic order.created --from-beginning --max-messages 1 --property print.key=true --property print.headers=true
(two CLI notices removed)
traceparent:00-2983be45e43686c965bb8b5f0eaf9113-22905d414b8d0b80-01	39434bf3-b0c7-4c2f-83d8-cc56b25816e7	{"eventId":"e9a30d00-5bf9-476f-8e77-e9fcd9b6a0d3","customer":"vicky","total":482.00,"version":1,"type":"OrderCreated","orderId":"39434bf3-b0c7-4c2f-83d8-cc56b25816e7"}

$ kafka-consumer-groups.sh --describe --group order   (columns trimmed)
GROUP    TOPIC           PARTITION  CURRENT-OFFSET  LOG-END-OFFSET LAG
order    payment.result  0          4               4              0
order    payment.result  1          1               1              0
order    payment.result  2          2               2              0
```

**What this shows:** `order.created` has 3 partitions (the unit of parallelism: at most 3 consumers of one group work in parallel); the record key is the order id; the payload carries `eventId` (for dedup), `type` and `version` (for schema evolution); and a **`traceparent` header**: Micrometer Observation put the trace context into the Kafka message so the consumer continues the same trace (§9). The `order` consumer group has **lag 0** on every partition.

**Concurrency proof: 20 parallel requests with one idempotency key (real):**

```text
$ 20 parallel POST /api/orders with the SAME Idempotency-Key (curl via xargs -P 20)
   19 x HTTP 200
   1 x HTTP 202
$ psql: select count(*) from orders where idempotency_key = '<that key>'
   1
```

One 202, nineteen 200s, **one** row. The unique constraint did the work; no Java lock, so it also holds across many app instances.

**Event design rules:**
- Name events as facts, include ids and enough data for consumers (avoid "fat callbacks" to the producer).
- Evolve **additively** (new optional fields), bump `version` for breaking changes, and keep a schema (JSON Schema or Avro + Schema Registry; Glue Schema Registry on AWS).
- Retries and a **dead-letter topic** for poison messages (`DefaultErrorHandler` + `DeadLetterPublishingRecoverer`, Project B §5.1).
- Partitions: plan for peak consumer parallelism (e.g. 12), since adding partitions later reshuffles keys.

**A real operational lesson (rebalance delay):** in one run, payment results arrived **11 s late**. The broker log:

```text
# kafka.log after restarting a crashed instance (trimmed): the new members wait until the dead member times out
[2026-12-09 07:32:53,468] INFO [GroupCoordinator id=1 topic=__consumer_offsets partition=38] Dynamic member with unknown member id joins group payment in Stable state. Created a new member id consumer
[2026-12-09 07:32:53,471] INFO [GroupCoordinator id=1 topic=__consumer_offsets partition=38] Pending dynamic member with id consumer-payment-1-754da08d-c2e0-4bdc-9499-efdd464e37bf joins group payment 
[2026-12-09 07:32:53,471] INFO [GroupCoordinator id=1 topic=__consumer_offsets partition=38] Preparing to rebalance group payment in state PreparingRebalance with old generation 3 (reason: Adding new 
[2026-12-09 07:33:26,678] INFO [GroupCoordinator id=1 topic=__consumer_offsets partition=38] Member consumer-payment-1-ff809111-9816-4ae1-b6ca-f67012e398e7 in group payment has failed, removing it fro
[2026-12-09 07:33:26,679] INFO [GroupCoordinator id=1 topic=__consumer_offsets partition=38] Stabilized group payment generation 4 with 1 members. (org.apache.kafka.coordinator.group.GroupMetadataMana
```

I had rebuilt the jar **while the old app was still running from it**, so the old app crashed on shutdown (`ClassNotFoundException` for a logging class, seen in its log) instead of closing its Kafka consumers. The broker kept the dead member in the group until its **session timeout** expired, and the new instance's partitions weren't assigned until then. A clean `SIGTERM` (what Kubernetes sends) looks like this instead (real):

```text
$ kill -TERM <shop-api pid>   # what Kubernetes sends on a rolling update
# app.log (last lines, trimmed):
2026-12-09T07:38:55.798Z INFO o.s.k.l.KafkaMessageListenerContainer: payment: partitions revoked: [order.created-0, order.created-1, order.created-2]
2026-12-09T07:38:55.925Z INFO o.s.k.l.KafkaMessageListenerContainer: order: Consumer stopped
2026-12-09T07:38:55.926Z INFO o.s.k.l.KafkaMessageListenerContainer: payment: Consumer stopped
2026-12-09T07:38:55.928Z INFO o.s.b.w.e.tomcat.GracefulShutdown: Commencing graceful shutdown. Waiting for active requests to complete
2026-12-09T07:38:55.931Z INFO o.s.b.w.e.tomcat.GracefulShutdown: Graceful shutdown complete
2026-12-09T07:38:55.957Z INFO j.LocalContainerEntityManagerFactoryBean: Closing JPA EntityManagerFactory for persistence unit 'default'
2026-12-09T07:38:55.961Z INFO com.zaxxer.hikari.HikariDataSource: HikariPool-1 - Shutdown initiated...
2026-12-09T07:38:55.964Z INFO com.zaxxer.hikari.HikariDataSource: HikariPool-1 - Shutdown completed.
# kafka.log (broker side, trimmed):
[2026-12-09 07:38:55,800] INFO [GroupCoordinator id=1 topic=__consumer_offsets partition=38] [Group payment] Member consumer-payment-1-8820a9a4-eadd-4d6e-8d48-4529143e9f46 has left group through explicit `Leave
[2026-12-09 07:38:55,800] INFO [GroupCoordinator id=1 topic=__consumer_offsets partition=0] [Group order] Member consumer-order-2-c9653234-1326-4336-9a1d-ddd27eab1717 has left group through explicit `LeaveGroup
[2026-12-09 07:38:55,801] INFO [GroupCoordinator id=1 topic=__consumer_offsets partition=38] Preparing to rebalance group payment in state PreparingRebalance with old generation 5 (reason: explicit `LeaveGroup`
[2026-12-09 07:38:55,801] INFO [GroupCoordinator id=1 topic=__consumer_offsets partition=0] Preparing to rebalance group order in state PreparingRebalance with old generation 5 (reason: explicit `LeaveGroup` re
```

The consumers left the group **explicitly** (`LeaveGroup`), so the rebalance was immediate, then Tomcat finished in-flight requests and the pool closed. Lessons: **immutable artifacts** (a new container image, never overwrite a running jar), `server.shutdown=graceful` (the default since Boot 3.4) with a `terminationGracePeriodSeconds` longer than it takes, and for big consumer groups **static membership** (`group.instance.id`) or the new consumer protocol (KIP-848, the CLI even advertised it in the output above) to make rolling restarts cheap.

## 8. PostgreSQL and Redis state after the run (real)

```text
$ psql: select version, description, success from flyway_schema_history
 version | description | success 
---------+-------------+---------
 1       | init        | t
(1 row)

$ psql: select status, count(*) from orders group by status
  status   | count 
-----------+-------
 CANCELLED |     3
 PAID      |     4
(2 rows)

$ psql: the last 3 outbox rows
 order_id |     type     | sent | ms_to_publish 
----------+--------------+------+---------------
 39434bf3 | OrderCreated | t    |           181
 46b73fde | OrderCreated | t    |             9
 577801d0 | OrderCreated | t    |            37
(3 rows)

$ psql: processed_event count vs payment results
 processed_events 
------------------
                7
(1 row)

$ psql: refresh tokens of vicky's latest login family
 token_sha256  | used | revoked 
---------------+------+---------
 b07be2d8aa... | t    | t
 acfc04ca37... | t    | t
 2af94e56a2... | t    | t
 ad69fe483d... | f    | t
(4 rows)
```

```text
$ valkey-cli keys "*"
product::2
product::1
product::3
$ valkey-cli get product::2
{"id":2,"name":"Reefer monitoring unit","price":849.00,"stock":20}
$ valkey-cli ttl product::2
534
```

**Reading it:** Flyway applied `V1 init`; 4 orders PAID and 3 CANCELLED from the runs; the outbox rows were published **9–181 ms** after commit (the relay polls every 300 ms); `processed_event` has 7 rows = 7 payment results handled exactly once; the refresh-token family shows the rotation chain, all revoked after the reuse. In Redis the cache keys are `product::<id>`, values are **JSON** (readable, no Java serialization; `CacheConfig` below), TTL counting down from 600 s.

```java
package com.dms.shop;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.cache.RedisCacheManagerBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.serializer.Jackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext.SerializationPair;

import java.time.Duration;

@Configuration
class CacheConfig {
    /** "product" cache: JSON values (readable in redis-cli, no Java serialization), 10 min TTL, no caching of nulls. */
    @Bean RedisCacheManagerBuilderCustomizer productCache(ObjectMapper om) {
        return b -> b.withCacheConfiguration("product", RedisCacheConfiguration.defaultCacheConfig()
                .entryTtl(Duration.ofMinutes(10)).disableCachingNullValues()
                .serializeValuesWith(SerializationPair.fromSerializer(new Jackson2JsonRedisSerializer<>(om, Product.class))));
    }
}
```

```java
package com.dms.shop;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.io.Serializable;
import java.math.BigDecimal;

record Product(long id, String name, BigDecimal price, int stock) implements Serializable {}

@Service
class CatalogService {
    private final JdbcTemplate db; private final Counter dbLoads;
    CatalogService(JdbcTemplate db, MeterRegistry reg) { this.db = db; this.dbLoads = reg.counter("shop.product.db.loads"); }

    @Cacheable(cacheNames = "product", key = "#id")              // Redis: key "product::<id>", TTL 10 min
    public Product get(long id) {
        dbLoads.increment();
        return db.query("select * from product where id = ?", (rs, i) -> new Product(rs.getLong("id"), rs.getString("name"), rs.getBigDecimal("price"), rs.getInt("stock")), id)
                 .stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "product " + id));
    }

    @Transactional @CacheEvict(cacheNames = "product", key = "#id")   // evict after the DB commit; next read reloads
    public void changePrice(long id, BigDecimal price) { db.update("update product set price = ? where id = ?", price, id); }

    public double loads() { return dbLoads.count(); }
}

@RestController
class CatalogController {
    private final CatalogService catalog;
    CatalogController(CatalogService catalog) { this.catalog = catalog; }
    record PriceChange(BigDecimal price) {}

    @GetMapping("/api/products/{id}") Product get(@PathVariable long id) { return catalog.get(id); }
    @GetMapping("/api/products/{id}/db-loads") double loads(@PathVariable long id) { return catalog.loads(); }  // demo helper
    @PutMapping("/api/admin/products/{id}/price") void price(@PathVariable long id, @RequestBody PriceChange p) { catalog.changePrice(id, p.price()); }
}
```

**Redis design notes:**
- **What to cache:** read-heavy, slow-changing data (products, port codes, tariffs). **Not** orders (they change on every step), and nothing user-private without a user-scoped key.
- **Invalidation:** `@CacheEvict` after the DB update + a TTL as a safety net. There is a real race (practice P3): a slow reader can put the **old** value back after the eviction. Mitigations: short TTL, "delayed double delete", or update via events (catalog publishes `PriceChanged`, every instance evicts).
- **Stampede:** when a hot key expires, 1,000 requests hit the DB at once. Use `@Cacheable(sync = true)` (one loader per instance), jittered TTLs, or refresh-ahead.
- **Other uses in this project:** rate limiting at the gateway (Spring Cloud Gateway's Redis rate limiter), idempotency keys with TTL for non-DB operations, distributed locks only when unavoidable (prefer DB constraints, as above), SSE fan-out via pub/sub.
- **AWS:** ElastiCache for Redis/Valkey with TLS and AUTH, cluster mode for scale, Multi-AZ replica (from memory, not run on the box).

## 9. Observability (real slice + design)
> **In one line:** every log line carries a trace id, traces follow a request across HTTP and Kafka, metrics answer "how many, how slow, how many errors" (RED), and alerts fire on SLOs, not on CPU.

One order across the slice (real log lines, prefixes trimmed by me):

```text
$ grep 39434bf3-b0c7-4c2f-83d8-cc56b25816e7 app.log   (columns trimmed: time, [app,traceId,spanId], logger: message)
2026-12-09T07:35:38.405Z [shop-api,1c47f15d78c25c15e0738ff4b71bb5b4,54ce5775a120f84c] com.dms.shop.OrderService: order 39434bf3-b0c7-4c2f-83d8-cc56b25816e7 created for vicky total 482.00
2026-12-09T07:35:38.588Z [shop-api,2983be45e43686c965bb8b5f0eaf9113,57d85b704b43e22d] com.dms.shop.OutboxRelay: outbox a3a3d9fa-7d05-401b-bf90-ce7ba3db04b8 published to order.created
2026-12-09T07:35:38.589Z [shop-api,2983be45e43686c965bb8b5f0eaf9113,03dad81f997f318f] com.dms.shop.FakePaymentService: payment for order 39434bf3-b0c7-4c2f-83d8-cc56b25816e7 -> succeeded
2026-12-09T07:35:38.594Z [shop-api,2983be45e43686c965bb8b5f0eaf9113,3056e9b9e75691d7] com.dms.shop.PaymentResultListener: order 39434bf3-b0c7-4c2f-83d8-cc56b25816e7 -> PAID (1 row)
```

**The interesting part:** the HTTP request (trace `1c47...`) and the relay's publication (trace `2983...`) have **different trace ids**: the outbox breaks the trace, because the relay runs later in a scheduled thread. From the relay on, the trace **does** continue through Kafka into both consumers (same `2983...`, carried by the `traceparent` header shown in §7). Fix in the real project: store the `traceparent` in an outbox column when the order is created, and start the relay's span as a child of it (or add a span link), so one trace shows request -> outbox -> payment -> status (from memory, not run on the box).

Metrics (real, selected lines):

```text
$ curl -s localhost:8090/actuator/health/readiness
{"status":"UP"}
$ curl -s localhost:8090/actuator/prometheus | grep -E "<selected metrics>"
hikaricp_connections_active{pool="HikariPool-1"} 0.0
http_server_requests_seconds_count{error="none",exception="none",method="POST",outcome="CLIENT_ERROR",status="400",uri="/api/orders"} 3
http_server_requests_seconds_count{error="none",exception="none",method="POST",outcome="CLIENT_ERROR",status="401",uri="/api/orders"} 1
http_server_requests_seconds_count{error="none",exception="none",method="POST",outcome="SUCCESS",status="200",uri="/api/orders"} 1
http_server_requests_seconds_count{error="none",exception="none",method="POST",outcome="SUCCESS",status="202",uri="/api/orders"} 3
shop_product_db_loads_total 4.0
spring_kafka_listener_seconds_count{error="none",messaging_kafka_consumer_group="order",messaging_operation="receive",messaging_source_kind="topic",messaging_source_name="payment.result",messaging_system="kafka",spring_kafka_liste
spring_kafka_listener_seconds_count{error="none",messaging_kafka_consumer_group="payment",messaging_operation="receive",messaging_source_kind="topic",messaging_source_name="order.created",messaging_system="kafka",spring_kafka_list
spring_kafka_template_seconds_count{error="none",messaging_destination_kind="topic",messaging_destination_name="order.created",messaging_operation="publish",messaging_system="kafka",spring_kafka_template_name="kafkaTemplate"} 3
spring_kafka_template_seconds_count{error="none",messaging_destination_kind="topic",messaging_destination_name="payment.result",messaging_operation="publish",messaging_system="kafka",spring_kafka_template_name="kafkaTemplate"} 3
```

These give **RED** per endpoint (rate = count, errors = `outcome`/`status`, duration = the `_sum`/`_bucket` series), Kafka publish and consume counts per topic and group, the custom business counter, and the DB pool. Add `spring.kafka.listener.observation` metrics plus consumer **lag** (from the Kafka exporter or MSK CloudWatch metrics).

**The full stack (from memory, not run on the box):** OpenTelemetry Collector (receives OTLP from the services) -> **Prometheus** (metrics) + **Tempo** or Jaeger (traces) + **Loki** (logs, JSON format with `traceId`) -> **Grafana** dashboards; or AWS-native: CloudWatch + X-Ray via the ADOT collector. **Alerts on SLOs:** "order placement success < 99.5% over 1 h", "p95 latency > 500 ms", "consumer lag > 1,000 for 5 min", "outbox rows unsent older than 1 min", "DLT receives anything". Health: `/actuator/health/liveness` and `/readiness` (real, `{"status":"UP"}`) map to Kubernetes probes.

## 10. Deployment: Docker Compose, Kubernetes, AWS
> **In one line:** Compose for a laptop, Kubernetes (EKS) for production with managed PostgreSQL (RDS/Aurora), Redis (ElastiCache) and Kafka (MSK), everything built once into immutable images and promoted through environments.

### 10a. Dockerfile and Compose (from memory, not run on the box: no Docker)
```dockerfile
# shop-api image: build with Maven, run on a small JRE as a non-root user (from memory, not run on the box: no Docker here)
FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY .mvn .mvn
COPY mvnw pom.xml ./
RUN ./mvnw -q -B dependency:go-offline           # cached layer: only re-runs when pom.xml changes
COPY src src
RUN ./mvnw -q -B package -DskipTests && java -Djarmode=tools -jar target/shop-api-*.jar extract --layers --launcher --destination /layers

FROM eclipse-temurin:21-jre
RUN useradd --uid 10001 app
USER 10001
WORKDIR /app
COPY --from=build /layers/dependencies/ ./
COPY --from=build /layers/spring-boot-loader/ ./
COPY --from=build /layers/snapshot-dependencies/ ./
COPY --from=build /layers/application/ ./
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"
EXPOSE 8090
ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
```

Layered jar so dependency layers are cached between builds; a JRE base image; a non-root user; `MaxRAMPercentage` so the JVM respects the container memory limit.

```yaml
# Local stack (from memory, not run on the box: no Docker here; the same versions ran as plain processes)
services:
  postgres:
    image: postgres:16-alpine
    environment: { POSTGRES_DB: shop, POSTGRES_USER: app, POSTGRES_PASSWORD: dev }
    ports: ["5432:5432"]
    healthcheck: { test: ["CMD", "pg_isready", "-U", "app"], interval: 5s, retries: 10 }
    volumes: [pgdata:/var/lib/postgresql/data]
  redis:
    image: redis:7.4-alpine
    ports: ["6379:6379"]
    healthcheck: { test: ["CMD", "redis-cli", "ping"], interval: 5s, retries: 10 }
  kafka:
    image: apache/kafka:4.3.2
    ports: ["9092:9092"]
    environment:
      KAFKA_NODE_ID: 1
      KAFKA_PROCESS_ROLES: broker,controller
      KAFKA_LISTENERS: PLAINTEXT://:29092,HOST://:9092,CONTROLLER://:9093
      KAFKA_ADVERTISED_LISTENERS: PLAINTEXT://kafka:29092,HOST://localhost:9092   # containers use kafka:29092, your IDE localhost:9092
      KAFKA_LISTENER_SECURITY_PROTOCOL_MAP: PLAINTEXT:PLAINTEXT,HOST:PLAINTEXT,CONTROLLER:PLAINTEXT
      KAFKA_CONTROLLER_LISTENER_NAMES: CONTROLLER
      KAFKA_CONTROLLER_QUORUM_VOTERS: 1@kafka:9093
      KAFKA_INTER_BROKER_LISTENER_NAME: PLAINTEXT
      KAFKA_OFFSETS_TOPIC_REPLICATION_FACTOR: 1
  shop-api:
    build: ../shop
    ports: ["8090:8090"]
    environment:
      SPRING_DATASOURCE_URL: jdbc:postgresql://postgres:5432/shop
      SPRING_DATASOURCE_PASSWORD: dev
      SPRING_DATA_REDIS_HOST: redis
      SPRING_DATA_REDIS_PORT: "6379"
      SPRING_KAFKA_BOOTSTRAP_SERVERS: kafka:29092
      SHOP_JWT_SECRET: ${SHOP_JWT_SECRET:?set it in .env}
    depends_on:
      postgres: { condition: service_healthy }
      redis: { condition: service_healthy }
      kafka: { condition: service_started }
  web:
    build: ../web                      # Angular: ng build, then nginx serves dist/ and proxies /api to shop-api
    ports: ["8080:80"]
    depends_on: [shop-api]
volumes:
  pgdata: {}
```

Note the two Kafka listeners (`kafka:29092` for containers, `localhost:9092` for your IDE): the most common Compose + Kafka mistake (Project B §1.2). The same component versions ran on the box as plain processes.

### 10b. Kubernetes (validated with kubeconform, not applied to a cluster)
```yaml
apiVersion: v1
kind: ConfigMap
metadata: { name: shop-api, namespace: shop }
data:
  SPRING_DATASOURCE_URL: jdbc:postgresql://shop.cluster-abc.ap-south-1.rds.amazonaws.com:5432/shop
  SPRING_DATA_REDIS_HOST: shop.abc.cache.amazonaws.com
  SPRING_DATA_REDIS_SSL_ENABLED: "true"
  SPRING_KAFKA_BOOTSTRAP_SERVERS: b-1.shop.kafka.ap-south-1.amazonaws.com:9098
  JAVA_TOOL_OPTIONS: "-XX:MaxRAMPercentage=75"
---
apiVersion: v1
kind: Secret
metadata: { name: shop-api, namespace: shop }
type: Opaque
stringData:                      # in real life: External Secrets Operator syncing from AWS Secrets Manager, never in git
  SPRING_DATASOURCE_PASSWORD: change-me
  SHOP_JWT_SECRET: change-me-to-32-plus-random-bytes
---
apiVersion: apps/v1
kind: Deployment
metadata: { name: shop-api, namespace: shop, labels: { app: shop-api } }
spec:
  replicas: 3
  strategy: { type: RollingUpdate, rollingUpdate: { maxSurge: 1, maxUnavailable: 0 } }
  selector: { matchLabels: { app: shop-api } }
  template:
    metadata:
      labels: { app: shop-api }
      annotations: { prometheus.io/scrape: "true", prometheus.io/path: /actuator/prometheus, prometheus.io/port: "8090" }
    spec:
      serviceAccountName: shop-api                 # IRSA: AWS permissions without access keys
      terminationGracePeriodSeconds: 40            # finish requests, commit Kafka offsets, leave the consumer group
      securityContext: { runAsNonRoot: true, runAsUser: 10001 }
      containers:
        - name: shop-api
          image: 123456789012.dkr.ecr.ap-south-1.amazonaws.com/shop-api:1.4.2   # immutable tag (git sha in CI), never :latest
          ports: [{ containerPort: 8090 }]
          envFrom: [{ configMapRef: { name: shop-api } }, { secretRef: { name: shop-api } }]
          env: [{ name: SERVER_SHUTDOWN, value: graceful }]
          resources:
            requests: { cpu: 500m, memory: 768Mi }
            limits: { memory: 768Mi }
          startupProbe: { httpGet: { path: /actuator/health/liveness, port: 8090 }, failureThreshold: 30, periodSeconds: 2 }
          livenessProbe: { httpGet: { path: /actuator/health/liveness, port: 8090 }, periodSeconds: 10 }
          readinessProbe: { httpGet: { path: /actuator/health/readiness, port: 8090 }, periodSeconds: 5 }
          lifecycle: { preStop: { sleep: { seconds: 5 } } }   # let the load balancer stop sending traffic first
          securityContext: { allowPrivilegeEscalation: false, readOnlyRootFilesystem: true }
          volumeMounts: [{ name: tmp, mountPath: /tmp }]
      volumes: [{ name: tmp, emptyDir: {} }]
---
apiVersion: v1
kind: Service
metadata: { name: shop-api, namespace: shop }
spec:
  selector: { app: shop-api }
  ports: [{ port: 80, targetPort: 8090 }]
---
apiVersion: autoscaling/v2
kind: HorizontalPodAutoscaler
metadata: { name: shop-api, namespace: shop }
spec:
  scaleTargetRef: { apiVersion: apps/v1, kind: Deployment, name: shop-api }
  minReplicas: 3
  maxReplicas: 12
  metrics: [{ type: Resource, resource: { name: cpu, target: { type: Utilization, averageUtilization: 65 } } }]
---
apiVersion: policy/v1
kind: PodDisruptionBudget
metadata: { name: shop-api, namespace: shop }
spec:
  minAvailable: 2
  selector: { matchLabels: { app: shop-api } }
---
apiVersion: networking.k8s.io/v1
kind: Ingress
metadata:
  name: shop
  namespace: shop
  annotations:
    alb.ingress.kubernetes.io/scheme: internet-facing
    alb.ingress.kubernetes.io/target-type: ip
    alb.ingress.kubernetes.io/certificate-arn: arn:aws:acm:ap-south-1:123456789012:certificate/abc
spec:
  ingressClassName: alb
  rules:
    - host: shop.example.com
      http:
        paths:
          - { path: /api, pathType: Prefix, backend: { service: { name: shop-api, port: { number: 80 } } } }
          - { path: /, pathType: Prefix, backend: { service: { name: web, port: { number: 80 } } } }
```

```text
$ kubeconform -strict -summary -kubernetes-version 1.33.0 deploy/k8s/shop-api.yaml
Summary: 7 resources found in 1 file - Valid: 7, Invalid: 0, Errors: 0, Skipped: 0
exit 0

$ actionlint deploy/.github/workflows/ci.yml
exit 0

$ kubeconform -strict -summary bad.yaml   (a copy with two planted mistakes: "replica:" and periodSeconds: "5")
bad.yaml - Deployment shop-api is invalid: problem validating schema. Check JSON formatting: jsonschema validation failed with 'https://raw.githubusercontent.com/yannh/kubernetes-json-schema/master/v1.33.0-standalone-strict/deployment-apps-v1.json#' - at '/spec/template/spec/containers/0/readinessProbe/periodSeconds': got string, want null or integer - at '/spec': additional properties 'replica' not allowed
Summary: 7 resources found in 1 file - Valid: 6, Invalid: 1, Errors: 0, Skipped: 0
exit 1
```

All 7 objects are valid against the Kubernetes 1.33 schemas in strict mode, and a copy with two planted mistakes was rejected with exact paths, so the same command belongs in CI. (Schema-valid isn't the same as working: the probes, IRSA role and ALB controller only prove themselves on a real cluster.)

**What each piece is for:** rolling update with `maxUnavailable: 0`; **startup/liveness/readiness** probes on the Actuator groups; `preStop` sleep + graceful shutdown (§7's clean `LeaveGroup`); requests/limits (memory limit = request, to avoid OOM-kill surprises); **HPA** on CPU (better: on request rate or consumer lag via KEDA); **PDB** keeps 2 pods during node drains; non-root, read-only root filesystem; config in a ConfigMap, secrets from **AWS Secrets Manager** via External Secrets (not in git); **IRSA** (IAM Roles for Service Accounts) instead of access keys.

### 10c. AWS layout (from memory, not run on the box)
```text
Route 53 -> CloudFront (Angular static files from S3, cached at the edge) 
         -> ALB (AWS Load Balancer Controller Ingress, ACM certificate, WAF)
            -> EKS (managed node groups or Karpenter, 3 AZs): gateway, services, OTel collector
               -> RDS PostgreSQL / Aurora (Multi-AZ, automated backups, one DB per service or schema per service)
               -> ElastiCache Redis/Valkey (TLS, Multi-AZ)
               -> MSK (Kafka, 3 brokers across AZs, IAM auth on port 9098)
Secrets Manager + KMS, ECR for images, CloudWatch / AMP+AMG (managed Prometheus/Grafana), all created with Terraform.
```
**Cost-aware alternative for a portfolio:** ECS Fargate or a single small EKS cluster + RDS `db.t4g.micro` + ElastiCache `cache.t4g.micro` + MSK Serverless or a self-run single Kafka; tear it down after recording the demo.

## 11. CI/CD (actionlint-checked, not run)
```yaml
name: ci
on:
  push: { branches: [main] }
  pull_request:
permissions: { contents: read, id-token: write }     # id-token: OIDC login to AWS, no stored keys
jobs:
  api:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with: { distribution: temurin, java-version: "21", cache: maven }
      - run: ./mvnw -B verify                         # unit + Testcontainers integration tests (Postgres, Kafka, Redis)
        working-directory: shop
  web:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-node@v4
        with: { node-version: "24", cache: npm, cache-dependency-path: web/package-lock.json }
      - run: npm ci && npx ng test --watch=false && npx ng build
        working-directory: web
  deploy:
    if: github.ref == 'refs/heads/main'
    needs: [api, web]
    runs-on: ubuntu-latest
    environment: production                          # required reviewers = manual approval gate
    steps:
      - uses: actions/checkout@v4
      - uses: aws-actions/configure-aws-credentials@v4
        with: { role-to-assume: "arn:aws:iam::123456789012:role/gh-deploy", aws-region: ap-south-1 }
      - uses: aws-actions/amazon-ecr-login@v2
        id: ecr
      - name: build and push image tagged with the commit sha
        run: |
          IMAGE=${{ steps.ecr.outputs.registry }}/shop-api:${{ github.sha }}
          docker build -t "$IMAGE" shop && docker push "$IMAGE"
          echo "IMAGE=$IMAGE" >> "$GITHUB_ENV"
      - name: roll out
        run: |
          aws eks update-kubeconfig --name shop-prod
          kubectl -n shop set image deployment/shop-api shop-api="$IMAGE"
          kubectl -n shop rollout status deployment/shop-api --timeout=5m
```

**Pipeline stages:** PR -> build + unit tests + **Testcontainers** integration tests (real PostgreSQL, Kafka and Redis in Docker, the CI equivalent of this note's slice) + Angular tests/build + kubeconform + dependency and image scans (OWASP dependency-check / Trivy) -> merge -> image tagged with the **git SHA** -> deploy to staging automatically -> smoke tests (the Playwright journey from R28) -> **manual approval** (GitHub environment) -> production rolling update -> automatic rollback if `rollout status` fails. **GitOps alternative:** CI only pushes the image and bumps the tag in a deploy repo; **Argo CD** syncs the cluster. DB migrations: Flyway runs at app start (simple) or as a Kubernetes Job before the rollout; migrations must be **backward compatible** (expand, then contract), because old and new pods run side by side during a rollout.

## 12. The Angular UI slice (real, against the running service)

```ts
// The capstone's Angular UI slice: a product list and an order panel, talking to the real Spring Boot service.
import { Component, computed, inject, Injectable, input, signal } from '@angular/core';
import { HttpClient, HttpErrorResponse, HttpInterceptorFn } from '@angular/common/http';
import { CurrencyPipe } from '@angular/common';
import { catchError, finalize, Observable, shareReplay, switchMap, takeWhile, throwError, timer, map } from 'rxjs';

export const API = 'http://localhost:8090';               // in the real app '' + proxy.conf.json / nginx routes /api
export type Product = { id: number; name: string; price: number; stock: number };
export type Order = { id: string; status: 'CREATED' | 'PAID' | 'CANCELLED'; total: number };
type Tokens = { accessToken: string; refreshToken: string };

@Injectable({ providedIn: 'root' })
export class Auth {
  private http = inject(HttpClient);
  tokens = signal<Tokens | null>(null);
  user = computed(() => { const t = this.tokens(); return t ? JSON.parse(atob(t.accessToken.split('.')[1])).sub as string : null; });
  login(username: string, password: string) { return this.http.post<Tokens>(`${API}/api/auth/login`, { username, password }).pipe(map((t) => this.tokens.set(t))); }
}

export const authInterceptor: HttpInterceptorFn = (req, next) => {
  const t = inject(Auth).tokens();
  return next(t && !req.url.includes('/api/auth/') ? req.clone({ setHeaders: { Authorization: `Bearer ${t.accessToken}` } }) : req);
};

@Injectable({ providedIn: 'root' })
export class ShopApi {
  private http = inject(HttpClient);
  product(id: number) { return this.http.get<Product>(`${API}/api/products/${id}`); }
  place(lines: { productId: number; qty: number }[], idempotencyKey: string) {
    return this.http.post<Order>(`${API}/api/orders`, { lines }, { headers: { 'Idempotency-Key': idempotencyKey } });
  }
  /** Poll every 300 ms until the saga finished (in production: SSE from Spring, R29). */
  track(id: string): Observable<Order> {
    return timer(0, 300).pipe(switchMap(() => this.http.get<Order>(`${API}/api/orders/${id}`)), takeWhile((o) => o.status === 'CREATED', true));
  }
}

@Component({
  selector: 'app-product-card', imports: [CurrencyPipe],
  template: `
    @if (product(); as p) {
      <article><h3>{{ p.name }}</h3><p class="price">{{ p.price | currency: 'INR' : 'symbol' : '1.2-2' : 'en-IN' }}</p>
      <label>Qty <input type="number" min="1" [value]="qty()" (input)="qty.set(+$any($event.target).value)" /></label>
      <button (click)="order()" [disabled]="busy()">Order</button>
      @if (status(); as s) { <p class="status">{{ s }}</p> }</article>
    } @else { <p>loading...</p> }`,
})
export class ProductCard {
  private api = inject(ShopApi);
  productId = input.required<number>();
  product = signal<Product | null>(null);
  qty = signal(1); busy = signal(false); status = signal('');
  private key = crypto.randomUUID();                       // one key per user intent: double clicks / retries = same order
  ngOnInit() { this.api.product(this.productId()).subscribe((p) => this.product.set(p)); }
  order() {
    this.busy.set(true); this.status.set('placing...');
    this.api.place([{ productId: this.productId(), qty: this.qty() }], this.key).pipe(
      switchMap((o) => this.api.track(o.id)),
      finalize(() => { this.busy.set(false); this.key = crypto.randomUUID(); }),
      catchError((e: HttpErrorResponse) => { this.status.set(`error ${e.status}`); return throwError(() => e); }),
    ).subscribe({ next: (o) => this.status.set(`${o.status} (total ${o.total})`), error: () => {} });
  }
}

@Component({
  selector: 'app-root', imports: [ProductCard],
  template: `<h1>DMS shop</h1><p>signed in: {{ auth.user() ?? 'guest' }}</p>
    @for (id of ids; track id) { <app-product-card [productId]="id" /> }`,
})
export class App { auth = inject(Auth); ids = [1, 2, 3]; }
```

```ts
import '@angular/compiler';
import { provideZonelessChangeDetection } from '@angular/core';
import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { bootstrapApplication, BootstrapContext } from '@angular/platform-browser';
import { renderApplication, provideServerRendering } from '@angular/platform-server';
import { TestBed } from '@angular/core/testing';
import { platformServerTesting, ServerTestingModule } from '@angular/platform-server/testing';
import { firstValueFrom } from 'rxjs';
import { execSync } from 'node:child_process';
const ordersInDb = () => Number(execSync(`psql -h /tmp/cap -p 5433 -U app -d shop -tAc "select count(*) from orders where customer = 'vicky'"`).toString().trim());
import { App, Auth, ProductCard, authInterceptor } from './app.js';

// 1) Server-side render of the whole app: real HTTP calls to the Spring service, prices from PostgreSQL/Redis
const html = await renderApplication((c: BootstrapContext) => bootstrapApplication(App, { providers: [
  provideZonelessChangeDetection(), provideServerRendering(), provideHttpClient(withInterceptors([authInterceptor]))] }, c),
  { document: '<!doctype html><html><body><app-root></app-root></body></html>', url: '/' });
const root = html.slice(html.indexOf('<app-root'), html.indexOf('</app-root>') + 11)
  .replace(/<!--[^>]*-->/g, '').replace(/ ng-[a-z-]+="[^"]*"/g, '').replace(/\s+/g, ' ').replace(/> </g, '>\n<');
console.log('--- 1) server-rendered HTML (real data from the Spring service; comments and ng-* attributes removed) ---');
console.log(root);

// 2) The ProductCard component in TestBed, against the REAL backend (no HttpTestingController): log in, click Order, watch the saga
TestBed.initTestEnvironment(ServerTestingModule, platformServerTesting());
TestBed.configureTestingModule({ providers: [provideZonelessChangeDetection(), provideHttpClient(withInterceptors([authInterceptor]))] });
await firstValueFrom(TestBed.inject(Auth).login('vicky', 'pass'));
const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms));
async function buy(productId: number, qty: number) {
  const before = ordersInDb();
  const f = TestBed.createComponent(ProductCard);
  f.componentRef.setInput('productId', productId);
  for (let i = 0; i < 20 && !f.componentInstance.product(); i++) { await sleep(50); await f.whenStable(); }
  const input: HTMLInputElement = f.nativeElement.querySelector('input');
  input.value = String(qty); input.dispatchEvent(new Event('input'));
  const button: HTMLButtonElement = f.nativeElement.querySelector('button');
  button.click(); button.click();                                   // a double click: the same Idempotency-Key, one order
  const seen: string[] = [];
  for (let i = 0; i < 40; i++) {
    await sleep(100); await f.whenStable();
    const s = f.nativeElement.querySelector('.status')?.textContent ?? '';
    if (seen.at(-1) !== s) seen.push(s);
    if (/PAID|CANCELLED|error/.test(s)) break;
  }
  console.log(`product ${productId} x ${qty}: ${seen.join('  ->  ')} | new orders in PostgreSQL after the double click: ${ordersInDb() - before}`);
  f.destroy();
}
console.log('\n--- 2) ProductCard against the real backend ---');
await buy(3, 2);
await buy(2, 5);
```

```text
--- 1) server-rendered HTML (real data from the Spring service; comments and ng-* attributes removed) ---
<app-root><h1>DMS shop</h1><p>signed in: guest</p><app-product-card><article><h3>Container seal (box of 100)</h3><p class="price">₹49.00</p><label>Qty <input type="number" min="1" value="1"></label><button>Order</button></article></app-product-card><app-product-card><article><h3>Reefer monitoring unit</h3><p class="price">₹849.00</p><label>Qty <input type="number" min="1" value="1"></label><button>Order</button></article></app-product-card><app-product-card><article><h3>Twist lock set</h3><p class="price">₹120.50</p><label>Qty <input type="number" min="1" value="1"></label><button>Order</button></article></app-product-card></app-root>

--- 2) ProductCard against the real backend ---
product 3 x 2: CREATED (total 241)  ->  PAID (total 241) | new orders in PostgreSQL after the double click: 1
product 2 x 5: CREATED (total 4245)  ->  CANCELLED (total 4245) | new orders in PostgreSQL after the double click: 1
```

**What this proves:**
1. **Server-side render** (R29) of the real app: the prices came from the Spring service (PostgreSQL via the Redis cache) and were formatted for `en-IN` (`₹849.00`).
2. A real `ProductCard` component, with **no mocks**: typing a quantity, a **double click** on Order, the saga running through Kafka, and the card showing `CREATED -> PAID` (or `CANCELLED` for the over-limit order). PostgreSQL got **exactly 1 new order per double click**, because the card reuses one idempotency key per user intent and creates a new key only after the attempt finishes.
3. In the full app the polling becomes SSE (`GET /api/orders/{id}/events`, R29 §5), the token store moves to a signal store with the refresh interceptor from §6, and the admin price editor sits behind a `canMatch` role guard (R22, R27).

## 13. Spring Boot 3.x vs 4 (what changes if you follow Project B on Boot 4, from memory, not run on the box)
- Boot 4 / Spring Framework 7 move to **Jackson 3** (`tools.jackson` packages) and split auto-configuration into smaller modules (e.g. a dedicated Flyway starter); Boot 3.5 uses Jackson 2 (`com.fasterxml`) as in this slice.
- Both need Java 17+; this slice runs on 21 (virtual threads available with `spring.threads.virtual.enabled=true`).
- Security DSL, Spring Kafka, Data Redis and Micrometer usage in this note look the same in both lines.
- Boot 3.5's open-source support ends before 4.x's does; for a new project in 2026 pick Boot 4 unless your company standard is 3.x.

## 14. Week-by-week build plan (8 weeks, ~10–12 h/week)
| Week | Build | Done when |
|---|---|---|
| 1 | Walking skeleton: modular monolith (catalog + order), Flyway, PostgreSQL + Kafka + Redis in Compose, Angular shell with product list | one order flows UI -> DB -> outbox -> Kafka -> status (this note's slice) |
| 2 | Auth: login, JWT, refresh rotation + reuse detection, Angular interceptors + guards, roles | §6 tests pass; tokens not in localStorage |
| 3 | Orders for real: idempotency, validation, problem details, OpenAPI + generated Angular types, my-orders page | 20-parallel race test = 1 order; contract published |
| 4 | Split payment and notification into services; saga with stock reservation and compensation; DLT; Resilience4j on the fake provider (Project B M5–M8) | failure scenarios demoed: out of stock, payment failure, provider timeout |
| 5 | Redis done properly (TTL, eviction on PriceChanged event, stampede protection); SSE status; gateway with rate limiting | cache hit ratio and SSE live in the demo |
| 6 | Observability: OTel, Grafana dashboards (RED, lag, outbox age), JSON logs with trace ids, alerts; fix the outbox trace break | one trace from click to PAID |
| 7 | Testing + CI: Testcontainers, Angular unit tests, Playwright journey, GitHub Actions, Trivy, kubeconform | green pipeline on every PR |
| 8 | Deploy: Terraform for EKS/RDS/ElastiCache/MSK (or the cheap variant), Helm or Kustomize, CD with approval; load test (k6/Gatling) at 200 orders/s; README + architecture diagram + 3-minute demo video | public demo URL or video, numbers in the README |

## 15. Interview talking points
**The 60-second pitch:** "I built an order platform with Angular and Spring Boot. Orders are accepted in one PostgreSQL transaction together with an outbox event, so we never lose or invent events. A relay publishes to Kafka, payment runs asynchronously, and the order service consumes the result idempotently. Retries are safe end to end: the client sends an idempotency key, enforced by a unique constraint (20 parallel duplicates produced one order). Products are cached in Redis with eviction on price change. Auth uses short-lived JWTs with rotating refresh tokens and reuse detection. It runs on Kubernetes with graceful shutdown and probes, traces cross HTTP and Kafka, and CI runs Testcontainers against real PostgreSQL, Kafka and Redis."

**Deep-dive answers to prepare (each backed by something you ran):**
1. *Why the outbox?* Dual-write failure modes; at-least-once + idempotent consumers; `skip locked` for multiple relays; outbox age as an alert. (Alternative: Debezium CDC reading the WAL.)
2. *Exactly once?* Not end to end; at-least-once delivery + idempotent processing (processed-event table in the same transaction). Kafka transactions only cover Kafka-to-Kafka.
3. *Idempotency under concurrency?* DB unique constraint + `on conflict`, not an in-memory check (real race test).
4. *Refresh-token theft?* Rotation + reuse detection revokes the family; HttpOnly cookie; the rollback bug I hit (`noRollbackFor`).
5. *Cache consistency?* Cache-aside, TTL, the eviction race and its mitigations; why orders aren't cached.
6. *Zero-downtime deploys?* Readiness probes, preStop, graceful shutdown, consumer `LeaveGroup`, backward-compatible migrations; the 11 s rebalance story.
7. *How do you debug a stuck order?* Trace id from the UI error -> logs in Loki -> trace in Tempo -> consumer lag -> DLT -> outbox rows unsent.
8. *Scaling to 10x?* Partitions and consumer instances, HPA on lag, read replicas, Redis cluster, rate limiting at the gateway, cache stampede protection.
9. *Microservices or monolith?* Started as a modular monolith (the slice) to move fast; split payment/notification first because they have different scaling and failure profiles.
10. *What would you do differently?* An IdP instead of my own auth; schema registry from day 1; the trace context in the outbox; consumer lag-based autoscaling.

**Behavioural (STAR) story from this project:** Situation: payment results sometimes arrived seconds late after deploys. Task: find out why. Action: correlated the app log with the broker's group coordinator log and found members that "failed" instead of "left": the old process wasn't closing its consumers. Result: immutable images, graceful shutdown and a `preStop` hook; rebalances became immediate (real logs in §7).

## 16. Common mistakes
1. Publishing to Kafka inside the DB transaction (or after it without an outbox).
2. Idempotency checked in Java memory instead of with a unique constraint.
3. Consumers that aren't idempotent ("we never get duplicates": you will).
4. Refresh tokens stored in `localStorage`, never rotated, or revocation rolled back by an exception.
5. Forgetting `/error` in the security rules (every error becomes an empty 401).
6. Caching user-specific or fast-changing data; no TTL; no stampede protection.
7. Kafka advertised listeners wrong in Compose; partitions chosen without thinking about parallelism.
8. Overwriting running artifacts; no graceful shutdown; probes pointing at `/actuator/health` (which includes DB checks) for **liveness**, so a DB blip restarts every pod.
9. Breaking DB migrations during rolling updates.
10. Traces that stop at the outbox or at a thread pool; logs without trace ids.

## 17. Fixes made after runs (honest log)
- Infrastructure: the box has no Docker, `make` or PostgreSQL server; I used the official PostgreSQL 16.16 binaries from the `embedded-postgres` Maven artifact, Kafka 4.3.2's tarball, and **Valkey 8.1.4** instead of Redis.
- The first app start under `nohup` left a wrapper pid; a second start failed with "Port 8090 was already in use". I killed the right process and switched to `setsid`.
- Angular client in node: type-only imports had to be `import type` (node strips types but can't import interfaces); a hand-made injector lacked `NgZone` and `HTTP_FETCH_MAX_RESPONSE_SIZE`; I switched to TestBed's server platform as the root injector.
- Spring: clock-skew default (60 s) hid token expiry; revocation rolled back by the thrown 401 (`noRollbackFor`); `/error` needed `permitAll`; the client's first run logged in after the admin-endpoint check, so it showed 401 instead of 403 (reordered).
- Rebalance delay caused by rebuilding the jar under a running app (explained in §7). Before the final client run I cleared Redis and reset product 2's price, so the cache numbers start from zero.
- The `ProductCard` run first reported "button disabled while busy", which my code didn't really check; replaced with the real PostgreSQL order count.

## 18. Revision summary
- Walking skeleton first; modular monolith -> services where it pays.
- One transaction: order + items + outbox; relay with `skip locked`; at-least-once; idempotent consumers with a processed-event table (real: 7 events, 7 rows).
- Idempotency key + unique constraint (real: 20 parallel -> 1 order).
- JWT 5–15 min + opaque rotating refresh token, reuse detection revokes the family (real); clock skew, `noRollbackFor`, `/error` gotchas (real).
- Redis cache-aside with JSON values and TTL (real: 3 reads = 1 DB load; eviction on price change); race and stampede mitigations.
- Kafka: keys = aggregate id, versioned events, `traceparent` header, lag 0 (real); clean `LeaveGroup` vs dead-member rebalance (real).
- Observability: trace ids in logs, RED metrics (real), the outbox trace break (real) and its fix.
- Deploy: Compose for dev, EKS + RDS + ElastiCache + MSK; probes, PDB, HPA, IRSA (manifests schema-valid, real); CI with Testcontainers, SHA-tagged images, approval gate (actionlint-clean, real).
- Interview: 60-second pitch, 10 deep dives, one STAR story, all backed by runs.

Practice: [day-R31-practice.md](day-R31-practice.md).
