# Backend Day 20: Microservices and messaging (service boundaries, HTTP service clients, timeouts and deadlines, retries with backoff, circuit breakers, bulkheads, idempotency, Kafka topics, partitions and consumer groups, delivery guarantees, poison messages and dead-letter topics, sagas)

**Goal:**
- Know when splitting a system into services helps, and what it costs: every call becomes a network call that can be slow, fail, or succeed without you knowing.
- Call other services safely from Spring Boot 4: HTTP service interfaces, timeouts, deadline budgets, retries with backoff and jitter, circuit breakers, bulkheads and idempotency keys.
- Use Kafka correctly: topics, partitions, keys, offsets and consumer groups; at-least-once delivery and idempotent consumers; ordering; poison messages, retries and dead-letter topics.
- Keep data consistent across services without distributed transactions: sagas with compensation, the outbox, and reconciliation.

**How this was verified, honestly:**
- **Spring Boot, Spring Kafka, Kafka, Resilience4j and Docker are not installed on this machine, and nothing was downloaded.** Every snippet that imports `org.springframework`, `org.apache.kafka` or `io.github.resilience4j` starts with `// not run` and was only checked for comments, not compiled.
- The rules come from the Spring Boot 4.2 reference ("Calling REST Services", "Apache Kafka Support"), the Spring Framework 7.1 reference ("Resilience Features", "REST Clients"), the Spring for Apache Kafka reference (error handling, committing offsets) and the Resilience4j CircuitBreaker documentation, read on 4 Dec 2026. Kafka's key-to-partition rule (`murmur2`) was read in Kafka's source.
- What *was* run with JDK 21: two real HTTP services on 127.0.0.1 (random free ports) calling each other with timeouts and a fallback, a deadline budget across hops, retry schedules and retry amplification, a circuit breaker state machine, a bulkhead, an idempotency-key store under concurrent duplicates, Kafka's real `murmur2` partitioner (cross-checked with an independent Python version), an in-memory partitioned log with consumer groups and offset commits, crash-and-redeliver scenarios, a retry-then-dead-letter error handler, and a saga with compensations. Every program's real output is pasted under it.

---

## 1. Simple explanation
> **In one line:** microservices split one application into several small ones that talk over the network, by request (HTTP) or by message (Kafka); you gain independent teams and deployments, and you pay with slow, failing and duplicated calls that you must design for.
>
> **Picture:** one big restaurant kitchen split into separate food stalls in a market: each stall can change its menu on its own, but orders now travel by runner, runners get lost, and sometimes a dish is made twice.

In a **monolith**, `orderService.reserveStock()` is a method call: it takes nanoseconds and either returns or throws. In **microservices**, the same step is a network call to another process:
- it can be **slow** (the other side is busy, the network is congested);
- it can **fail** (the service is down, being deployed, or overloaded);
- it can **succeed without you knowing** (the response was lost, so you can't tell whether stock was reserved);
- and there's **no shared transaction**: the order database and the inventory database commit separately.

Services talk in two styles:
- **Synchronous request/response (HTTP, gRPC):** "reserve 2 pens and tell me if it worked". Simple, but the caller waits, and if the callee is down, the caller is stuck too.
- **Asynchronous messaging (Kafka, RabbitMQ):** "an order was placed" is written to a log; interested services read it when they can. The sender doesn't wait and doesn't even know who listens, but messages can arrive late, twice, or (if you're careless) out of order.

Everything in this note is about making these calls **bounded** (timeouts), **careful** (retries only when safe, with backoff), **self-protecting** (circuit breakers, bulkheads), **repeatable** (idempotency) and **eventually consistent** (sagas, outbox, reconciliation).

## 2. Key definitions
> **In one line:** the vocabulary of distributed systems; most interview questions are about using these words precisely.
>
> **Picture:** the market's rulebook for runners and stalls.

| Term | Meaning in plain words |
|---|---|
| Service boundary | What a service owns: its data, its API, its team. Other services may not read its database directly. |
| HTTP service interface | A Java interface annotated with `@GetExchange`/`@PostExchange`; Spring generates the client (Boot 4: `@ImportHttpServices`). |
| Connect timeout | The longest wait to open a TCP connection. |
| Read (response) timeout | The longest wait for the response after sending the request. |
| Deadline | An absolute "must finish by" time passed along the call chain, so inner calls use only what's left. |
| Retry | Trying a failed call again; only safe when the operation is idempotent or carries an idempotency key. |
| Backoff / jitter | Waiting longer between retries (e.g. doubling) / adding randomness so clients don't retry in sync. |
| Circuit breaker | A switch that stops calling a failing dependency for a while (OPEN), then lets a few trial calls through (HALF_OPEN). |
| Bulkhead | A separate, limited pool (threads or permits) per dependency, so one slow dependency can't use up everything. |
| Fallback | What to return when a call fails or is refused: a default, cached data, or a clear error. |
| Idempotent | Doing it twice has the same effect as once (`PUT`, `DELETE`, "set status to PAID"). |
| Idempotency key | A client-chosen id sent with a non-idempotent request so the server can recognise and ignore repeats. |
| Topic / partition | A named stream of messages / one ordered, append-only slice of a topic. |
| Key | Chooses the partition (same key → same partition → kept in order). |
| Offset | A message's position in its partition; consumers commit the offset they've finished. |
| Consumer group | Consumers sharing the work of a topic; each partition is read by exactly one member of the group. |
| At-most-once / at-least-once / exactly-once | A message may be lost / may be processed twice / processed once (only within special transactional setups). |
| Poison message | A message that can never be processed (bad data, a bug); without a dead-letter path it blocks its partition. |
| Dead-letter topic (DLT) | Where messages go after the retries are used up, for later inspection and replay. |
| Saga | A business transaction split into local steps across services, each with a compensating action to undo it. |
| Outbox | A table written in the same local transaction as the data, from which events are published reliably. |

## 3. Microservice calls and Kafka in a real Spring Boot 4 project (not run)
> **In one line:** Boot 4 gives you declarative HTTP clients with per-group timeouts, Spring Framework 7 gives you `@Retryable` and `@ConcurrencyLimit` out of the box, a circuit breaker library adds breakers, and Spring Kafka gives you `KafkaTemplate`, `@KafkaListener` and error handlers.
>
> **Picture:** the stall's equipment list: a phone with speed-dial and a time limit on each call, a rule for calling back, a "closed" sign for a neighbour that keeps failing, and a conveyor belt to the others.

**Calling another service with an HTTP service interface:**
```java
// not run: a declarative client for the inventory service
import java.util.List;                                                        // results
import org.springframework.web.bind.annotation.*;                             // PathVariable, RequestBody, RequestHeader
import org.springframework.web.service.annotation.*;                          // HttpExchange, GetExchange, PostExchange

@HttpExchange("/api/stock")                                                   // common path; the base URL comes from config
public interface InventoryClient {                                            // Spring generates the implementation
    @GetExchange("/{sku}") StockDto stock(@PathVariable String sku);          // GET /api/stock/{sku}
    @PostExchange("/reservations")                                            // POST /api/stock/reservations
    ReservationDto reserve(@RequestHeader("Idempotency-Key") String key,      // the same key on every retry
                           @RequestBody ReserveRequest body);                 // what to reserve
    @GetExchange List<StockDto> all();                                        // GET /api/stock
}                                                                             // end interface
```
```java
// not run: register the client in a named group
import org.springframework.boot.SpringApplication;                            // bootstrap
import org.springframework.boot.autoconfigure.SpringBootApplication;          // main annotation
import org.springframework.web.service.registry.ImportHttpServices;           // Boot 4 / Framework 7 HTTP service registry

@SpringBootApplication                                                        // the app
@ImportHttpServices(group = "inventory", types = InventoryClient.class)       // a client bean in group "inventory"
public class OrdersApplication {                                              // main class
    public static void main(String[] args) { SpringApplication.run(OrdersApplication.class, args); } // start
}                                                                             // end class
```
```yaml
spring:
  application:
    name: orders
  http:
    clients:
      connect-timeout: 1s            # all HTTP clients: fail fast if the TCP connection can't be opened
      read-timeout: 3s               # default response timeout
    serviceclient:
      inventory:
        base-url: http://inventory:8080   # logical group -> real URL (per environment)
        read-timeout: 800ms               # inventory must answer within 800 ms
```

**Retrying transient failures and limiting concurrency (Spring Framework 7, no extra library):**
```java
// not run: built-in resilience annotations
import org.springframework.context.annotation.Configuration;                  // configuration
import org.springframework.resilience.annotation.*;                           // Retryable, ConcurrencyLimit, EnableResilientMethods
import org.springframework.stereotype.Service;                                // service
import org.springframework.web.client.ResourceAccessException;               // I/O errors such as timeouts

@Configuration @EnableResilientMethods class ResilienceConfig {}              // turns on @Retryable and @ConcurrencyLimit

@Service class StockGateway {                                                 // wraps the client
    private final InventoryClient inventory;                                  // the HTTP service interface
    StockGateway(InventoryClient inventory) { this.inventory = inventory; }   // injection

    @Retryable(includes = ResourceAccessException.class,                      // only I/O failures (also matched in nested causes)
               maxRetries = 2, delay = 200, multiplier = 2, jitter = 50, maxDelay = 1000) // 1 + 2 attempts: wait ~200 ms, then ~400 ms
    @ConcurrencyLimit(20)                                                     // at most 20 concurrent calls to inventory (a bulkhead)
    public StockDto stock(String sku) { return inventory.stock(sku); }        // a safe, idempotent read
}                                                                             // end class
```

**A circuit breaker with a fallback (Resilience4j's Spring integration):**
```java
// not run: stop calling recommendations while it is failing
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;        // annotation
import java.util.List;                                                        // results
import org.springframework.stereotype.Service;                                // service

@Service class Recommendations {                                              // optional dependency
    private final RecsClient recs;                                            // HTTP service interface
    Recommendations(RecsClient recs) { this.recs = recs; }                    // injection
    @CircuitBreaker(name = "recs", fallbackMethod = "none")                   // configured under resilience4j.circuitbreaker.instances.recs
    public List<String> forProduct(long id) { return recs.forProduct(id); }   // remote call
    List<String> none(long id, Throwable cause) { return List.of(); }         // fallback: render the page without recommendations
}                                                                             // end class
```
```yaml
resilience4j:
  circuitbreaker:
    instances:
      recs:
        sliding-window-size: 20           # look at the last 20 calls (default 100)
        minimum-number-of-calls: 10       # decide only after 10 calls (default 100)
        failure-rate-threshold: 50        # open at >= 50% failures (default 50)
        wait-duration-in-open-state: 10s  # then allow trial calls (default 60s)
        permitted-number-of-calls-in-half-open-state: 3
```

**Publishing and consuming with Kafka:**
```yaml
spring:
  kafka:
    bootstrap-servers: kafka:9092
    producer:
      key-serializer: org.apache.kafka.common.serialization.StringSerializer
      value-serializer: org.springframework.kafka.support.serializer.JacksonJsonSerializer
      acks: all                          # wait for all in-sync replicas (the Kafka client default since 3.0)
    consumer:
      group-id: emails                   # consumers with the same group share the partitions
      auto-offset-reset: earliest        # a brand-new group starts from the beginning (Kafka's default is latest)
      key-deserializer: org.apache.kafka.common.serialization.StringDeserializer
      value-deserializer: org.springframework.kafka.support.serializer.ErrorHandlingDeserializer
      properties:
        "[spring.deserializer.value.delegate.class]": org.springframework.kafka.support.serializer.JacksonJsonDeserializer
        "[spring.json.trusted.packages]": com.shop.events
    listener:
      concurrency: 3                     # 3 consumer threads in this instance (useful up to the number of partitions)
```
```java
// not run: producer, consumer, error handler and topic
import org.apache.kafka.clients.admin.NewTopic;                                // topic definition
import org.springframework.context.annotation.*;                              // Bean, Configuration
import org.springframework.kafka.annotation.KafkaListener;                    // consumer
import org.springframework.kafka.config.TopicBuilder;                         // topic builder
import org.springframework.kafka.core.KafkaTemplate;                          // producer
import org.springframework.kafka.listener.*;                                  // DefaultErrorHandler, DeadLetterPublishingRecoverer
import org.springframework.stereotype.*;                                      // Service, Component
import org.springframework.util.backoff.FixedBackOff;                         // retry policy

@Configuration class KafkaSetup {                                             // topics and error handling
    @Bean NewTopic orders() { return TopicBuilder.name("orders").partitions(6).replicas(3).build(); } // created at startup if missing
    @Bean DefaultErrorHandler errorHandler(KafkaTemplate<Object, Object> template) { // Boot attaches a CommonErrorHandler bean to the listener factory
        return new DefaultErrorHandler(new DeadLetterPublishingRecoverer(template), // after retries: publish to "orders-dlt"
                                       new FixedBackOff(1000L, 2L));          // 2 retries, 1 s apart (default would be 9 retries, no wait)
    }                                                                         // end bean
}                                                                             // end class

@Service class OrderEvents {                                                  // producer side
    private final KafkaTemplate<String, OrderPlaced> kafka;                   // auto-configured by Boot
    OrderEvents(KafkaTemplate<String, OrderPlaced> kafka) { this.kafka = kafka; } // injection
    void publish(OrderPlaced e) { kafka.send("orders", String.valueOf(e.orderId()), e); } // key = order id: same partition, kept in order
}                                                                             // end class

@Component class EmailOnOrder {                                               // consumer side
    private final ProcessedEvents processed;                                  // a table of handled event ids (unique key)
    EmailOnOrder(ProcessedEvents processed) { this.processed = processed; }   // injection
    @KafkaListener(topics = "orders", groupId = "emails")                     // one partition per consumer thread at most
    void on(OrderPlaced e) {                                                  // called once per record (or more, after failures)
        if (!processed.markIfNew(e.eventId())) return;                        // duplicate delivery: skip
        // queue the email ...
    }                                                                         // end on
}                                                                             // end class
```

The rest of this note opens each of these up and runs a plain-Java version of the mechanism.

## 4. How it works inside: two real services calling each other over HTTP
> **In one line:** a remote call is a socket, a request and a wait; without a timeout the wait has no end, and when the caller gives up, the callee usually keeps working anyway.
>
> **Picture:** phoning a neighbour stall: you can hang up after 30 seconds, but the neighbour may still be cooking your dish.

The program starts two real HTTP servers on 127.0.0.1 with random free ports (port 0):
- **inventory** answers `/stock/pen` at once, `/stock/slow` after 1.5 s, and `/stock/boom` with `503 Service Unavailable`;
- **orders** calls inventory with Java's `HttpClient`, using a 500 ms connect timeout and a 300 ms response timeout, and turns each failure into a clear answer.

Then a client calls orders three times and finally tries a port where nothing is listening.

```java
import com.sun.net.httpserver.HttpExchange;                                   // one request/response on the server
import com.sun.net.httpserver.HttpServer;                                     // the JDK's built-in HTTP server
import java.io.IOException;                                                   // I/O failures
import java.net.ConnectException;                                             // nothing listening
import java.net.InetSocketAddress;                                            // host + port
import java.net.ServerSocket;                                                 // to find a free, closed port
import java.net.URI;                                                          // request target
import java.net.http.*;                                                       // HttpClient, HttpRequest, HttpResponse, HttpTimeoutException
import java.nio.charset.StandardCharsets;                                     // UTF-8
import java.time.Duration;                                                    // timeouts
import java.util.concurrent.*;                                                // executors, latch

public class TwoServices {                                                    // orders -> inventory over real HTTP
    static final CountDownLatch slowDone = new CountDownLatch(1);             // set when the slow handler finishes its work

    static void reply(HttpExchange ex, int status, String body) throws IOException { // send a text response
        byte[] b = body.getBytes(StandardCharsets.UTF_8);                     // bytes to send
        ex.sendResponseHeaders(status, b.length);                             // status line and length
        try (var out = ex.getResponseBody()) { out.write(b); }                // body, then close
    }                                                                         // end reply

    public static void main(String[] args) throws Exception {                 // entry point
        ExecutorService pool = Executors.newCachedThreadPool();               // one thread per request for both servers
        HttpServer inventory = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0); // free port on localhost only
        inventory.createContext("/stock/", ex -> {                            // every /stock/... path
            String sku = ex.getRequestURI().getPath().substring(7);           // text after "/stock/"
            try {                                                             // the client may hang up while we work
                if (sku.equals("slow")) { Thread.sleep(1500); slowDone.countDown(); } // a slow database, say
                if (sku.equals("boom")) { reply(ex, 503, "overloaded"); return; } // an unhealthy instance
                reply(ex, 200, sku + "=7");                                   // 7 items in stock
            } catch (InterruptedException | IOException e) {                  // shutdown, or the caller left
                ex.close();                                                   // drop the exchange
            }                                                                 // end try
        });                                                                   // end handler
        inventory.setExecutor(pool); inventory.start();                       // serve on the pool
        String invBase = "http://127.0.0.1:" + inventory.getAddress().getPort(); // real URL of inventory

        HttpClient http = HttpClient.newBuilder()                             // the outgoing client used by orders
                .connectTimeout(Duration.ofMillis(500)).build();              // connect timeout
        HttpServer orders = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0); // second service
        orders.createContext("/order", ex -> {                                // GET /order?sku=...
            String sku = ex.getRequestURI().getQuery().substring(4);          // text after "sku="
            HttpRequest req = HttpRequest.newBuilder(URI.create(invBase + "/stock/" + sku)) // call inventory
                    .timeout(Duration.ofMillis(300)).GET().build();           // response timeout for this call
            try {                                                             // map each outcome to an answer
                HttpResponse<String> r = http.send(req, HttpResponse.BodyHandlers.ofString()); // blocking call
                if (r.statusCode() == 503) reply(ex, 503, "inventory unavailable, try later"); // pass on as 503
                else reply(ex, 200, "order accepted, stock " + r.body());     // success
            } catch (HttpTimeoutException e) {                                // no answer within 300 ms
                reply(ex, 202, "stock unknown (timeout), order queued for checking"); // a fallback
            } catch (InterruptedException e) {                                // shutdown
                ex.close();                                                   // drop
            }                                                                 // end try
        });                                                                   // end handler
        orders.setExecutor(pool); orders.start();                             // serve
        String ordBase = "http://127.0.0.1:" + orders.getAddress().getPort(); // real URL of orders

        for (String sku : new String[]{"pen", "slow", "boom"}) {              // three customer requests
            long t0 = System.nanoTime();                                      // start time
            HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create(ordBase + "/order?sku=" + sku)).build(), // GET /order
                    HttpResponse.BodyHandlers.ofString());                    // call orders (no timeout here: orders always answers)
            long ms = (System.nanoTime() - t0) / 1_000_000;                   // elapsed time
            System.out.println(sku + " -> " + r.statusCode() + " " + r.body() + " (under 1 s: " + (ms < 1000) + ")"); // report
        }                                                                     // end loop
        System.out.println("slow handler still finished its work after the caller gave up: " // wait up to 3 s
                + slowDone.await(3, TimeUnit.SECONDS));                       // the callee kept going

        int closedPort;                                                       // a port with nothing listening
        try (ServerSocket s = new ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))) { closedPort = s.getLocalPort(); } // grab and release
        try {                                                                 // call a service that is down
            http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + closedPort + "/x")).build(), // nobody listens here
                    HttpResponse.BodyHandlers.ofString());                    // should fail at once
        } catch (ConnectException e) {                                        // connection refused
            System.out.println("service down -> ConnectException (refused at once, no timeout needed)"); // report
        }                                                                     // end try
        orders.stop(0); inventory.stop(0); pool.shutdownNow();               // stop both servers and their threads
        System.out.println("both servers stopped");                           // done
    }                                                                         // end main
}                                                                             // end class
```
```text
pen -> 200 order accepted, stock pen=7 (under 1 s: true)
slow -> 202 stock unknown (timeout), order queued for checking (under 1 s: true)
boom -> 503 inventory unavailable, try later (under 1 s: true)
slow handler still finished its work after the caller gave up: true
service down -> ConnectException (refused at once, no timeout needed)
both servers stopped
```

What this shows:
- **`pen`**: a normal call. Orders waits a few milliseconds and answers 200.
- **`slow`**: the 300 ms response timeout fires, so orders answers **202 "queued for checking"** well under a second, instead of tying up the customer and an orders thread for 1.5 s. Choosing the fallback is a business decision. Here the order is accepted and checked later; for a payment you'd rather fail clearly.
- **The slow handler finished anyway.** A timeout only stops *your* wait; inventory still did the work (and could have reserved stock). That's why non-idempotent calls need idempotency keys (section 9) and why deadlines should travel with the request (section 5).
- **`boom`**: a 503 is a fast, explicit failure. Orders passes it on as 503 instead of pretending.
- **Service down**: "connection refused" comes back at once. The *connect* timeout matters when packets vanish (a firewall drop, a dead host), and then it can save you from a wait of a minute or more.

**Dry run: the three requests**

| Request | Orders → inventory | What happens | Orders answers | Customer waits |
|---|---|---|---|---|
| pen | 200 "pen=7" in a few ms | success | 200 order accepted | a few ms |
| slow | no answer within 300 ms | `HttpTimeoutException` | 202 queued for checking | about 0.3 s |
| boom | 503 "overloaded" at once | explicit failure | 503 try later | a few ms |
| closed port | refused | `ConnectException` | (client-side error) | a few ms |

## 5. Timeouts and deadline budgets
> **In one line:** every remote call needs a timeout, and in a chain of calls the timeouts must shrink as time is used up, so inner services don't keep working for a caller who has already gone.
>
> **Picture:** a relay race with one total time limit: each runner only gets what's left on the clock, not a fresh full limit.

**Fixed timeouts per hop don't add up.** The user's browser waits 1000 ms. The gateway calls orders, orders spends 100 ms, calls inventory (300 ms), then calls payments with its own fresh 800 ms timeout. If payments takes 700 ms, the whole chain finishes at 1100 ms, 100 ms after the user gave up, and the payment *was charged*.

**A deadline budget fixes this.** The edge sets an absolute deadline (or a remaining-time header such as `X-Deadline-Ms`), and each hop uses `timeout = min(its own default, remaining − safety margin)`. When too little is left, it fails fast without calling at all.

```java
import java.util.*;                                                           // List

public class DeadlineBudget {                                                 // simulated clock, no real waiting
    record Hop(String name, int ownWorkMs, int callTakesMs, int defaultTimeoutMs) {} // one step in the chain

    static void run(String title, List<Hop> hops, int deadlineMs, boolean useBudget) { // walk the chain
        System.out.println(title);                                            // heading
        int now = 0;                                                          // simulated time in ms
        for (Hop h : hops) {                                                  // each downstream call in order
            now += h.ownWorkMs();                                             // local work before the call
            int remaining = deadlineMs - now;                                 // what's left on the clock
            int timeout = useBudget ? Math.min(h.defaultTimeoutMs(), remaining - 50) : h.defaultTimeoutMs(); // 50 ms margin for the reply
            if (timeout <= 0) {                                               // nothing sensible left
                System.out.printf("  t=%4d %-9s skipped: only %d ms left -> fail fast%n", now, h.name(), remaining); // don't call
                return;                                                       // stop the chain
            }                                                                 // end if
            if (h.callTakesMs() > timeout) {                                  // the callee is slower than allowed
                now += timeout;                                               // we wait exactly the timeout
                System.out.printf("  t=%4d %-9s timed out after %d ms -> error to user%n", now, h.name(), timeout); // give up
                return;                                                       // stop
            }                                                                 // end if
            now += h.callTakesMs();                                           // the call finished in time
            System.out.printf("  t=%4d %-9s ok (took %d, timeout %d)%s%n", now, h.name(), h.callTakesMs(), timeout, // report the hop
                    now > deadlineMs ? "  <- user already gone at " + deadlineMs : ""); // flag wasted work
        }                                                                     // end loop
        System.out.println("  finished at t=" + now + (now > deadlineMs ? " (too late: the work was wasted)" : " (in time)")); // result
    }                                                                         // end run

    public static void main(String[] args) {                                  // entry point
        List<Hop> chain = List.of(new Hop("inventory", 100, 300, 800),        // orders works 100 ms, inventory takes 300
                                  new Hop("payments", 0, 700, 800));          // then payments takes 700
        run("fixed 800 ms timeouts, user waits 1000 ms:", chain, 1000, false); // no budget
        run("deadline budget, user waits 1000 ms:", chain, 1000, true);       // with budget
        List<Hop> slowStart = List.of(new Hop("inventory", 960, 30, 800),     // a long GC pause before the first call
                                      new Hop("payments", 0, 30, 800));       // fast payments
        run("deadline budget after a 960 ms pause:", slowStart, 1000, true);  // fail fast
    }                                                                         // end main
}                                                                             // end class
```
```text
fixed 800 ms timeouts, user waits 1000 ms:
  t= 400 inventory ok (took 300, timeout 800)
  t=1100 payments  ok (took 700, timeout 800)  <- user already gone at 1000
  finished at t=1100 (too late: the work was wasted)
deadline budget, user waits 1000 ms:
  t= 400 inventory ok (took 300, timeout 800)
  t= 950 payments  timed out after 550 ms -> error to user
deadline budget after a 960 ms pause:
  t= 960 inventory skipped: only 40 ms left -> fail fast
```

**Dry run: deadline budget, user waits 1000 ms**

| Step | now before | remaining | timeout = min(800, remaining − 50) | Call takes | Result | now after |
|---|---|---|---|---|---|---|
| orders' own work | 0 | | | | | 100 |
| inventory | 100 | 900 | 800 | 300 | ok | 400 |
| payments | 400 | 600 | 550 | 700 | timed out | 950 |

The user gets a clear error at 950 ms (before their own 1000 ms limit), and payments' caller stopped waiting. Payments should check the propagated deadline too, and refuse to start work it can't finish in time.

**Good timeout habits:**
- Set the **connect timeout short** (hundreds of ms inside a data centre) and the **response timeout from the dependency's real p99 latency** plus headroom, not "30 seconds to be safe".
- An inner timeout must be **shorter than the outer one**, or the outer gives up first and the inner work is wasted.
- **Retries multiply time:** 3 attempts × 800 ms = 2.4 s. Budget for the total, not one attempt (section 6).
- Pass the deadline along (a header, gRPC deadlines, or a context object) and **check it before expensive work**.
- Boot 4: `spring.http.clients.connect-timeout`/`read-timeout` set every client; `spring.http.serviceclient.<group>.read-timeout` sets one dependency.

## 6. Retries with backoff and jitter (and when not to retry)
> **In one line:** retry only failures that might go away (timeouts, 503, connection reset) on operations that are safe to repeat, wait longer each time with some randomness, cap the total, and retry at one layer only.
>
> **Picture:** redialling a busy phone line: wait a bit, then a bit longer; don't have every cousin redial at the same second; and give up after a few tries.

**What to retry:**

| Failure | Retry? | Why |
|---|---|---|
| Connection refused / reset, timeout, 502/503/504 | yes, with backoff | probably temporary (deploy, overload, a blip) |
| 429 Too Many Requests | yes, after the `Retry-After` time | the server asked you to slow down |
| 400, 404, 422 (validation) | **no** | the same request will fail the same way |
| 401/403 | no (maybe refresh the token once) | permissions don't fix themselves |
| 500 with a bug | usually no | it fails again and adds load |
| A non-idempotent POST that timed out | **only with an idempotency key** | the first attempt may have succeeded (section 4) |

**Spring Framework 7's `@Retryable` semantics** (the reference, checked):
- by default it retries **any exception**, `maxRetries = 3` (so **1 + 3 = 4 attempts**), with a 1 s delay;
- `includes`/`excludes` choose exception types, and they also match **nested causes**;
- `delay`, `multiplier`, `maxDelay` and `jitter` shape the waits;
- the caller sees **the last exception** if all attempts fail, and a `MethodRetryEvent` is published for each failure;
- **advice order**: retry is *outside* `@Transactional`, so **each attempt runs in a fresh transaction**; `@Async` is outside retry.

The program prints a backoff schedule, shows why jitter matters when 100 clients fail at the same moment, and shows **retry amplification** when every layer retries. (Spring's exact jitter formula isn't spelled out in the reference, so the jitter here is the common "full jitter": a random wait between 0 and the backoff.)

```java
import java.util.*;                                                           // Random, arrays

public class RetryMath {                                                      // backoff, jitter, amplification
    public static void main(String[] args) {                                  // entry point
        int delay = 200, multiplier = 2, maxDelay = 1000, maxRetries = 5, timeout = 300; // like @Retryable(delay=200, multiplier=2, maxDelay=1000, maxRetries=5)
        System.out.println("attempt  wait-before  worst-case-elapsed");       // header
        long elapsed = 0, wait = 0;                                           // running totals in ms
        for (int attempt = 1; attempt <= 1 + maxRetries; attempt++) {         // first try + retries
            if (attempt > 1) wait = Math.min((long) (delay * Math.pow(multiplier, attempt - 2)), maxDelay); // 200, 400, 800, 1000, 1000
            elapsed += wait + timeout;                                        // wait, then an attempt that times out
            System.out.printf("%7d  %11d  %18d%n", attempt, wait, elapsed);   // one row
        }                                                                     // end loop
        System.out.println("=> a call that 'has a 300 ms timeout' can block for " + elapsed + " ms"); // the real budget

        Random rnd = new Random(42);                                          // fixed seed: same output every run
        int clients = 100;                                                    // all failed at t=0 (the dependency blipped), backoff 1 s
        int[] noJitter = new int[20], fullJitter = new int[20];               // 100 ms buckets over 2 s
        for (int c = 0; c < clients; c++) {                                   // each client's first retry
            noJitter[1000 / 100]++;                                           // everyone retries at exactly 1000 ms
            fullJitter[rnd.nextInt(1000) / 100]++;                            // full jitter: uniform in [0, 1000)
        }                                                                     // end loop
        System.out.println("retry after a 1 s backoff, busiest 100 ms bucket: no jitter " + Arrays.stream(noJitter).max().getAsInt() // spike
                + " requests, full jitter " + Arrays.stream(fullJitter).max().getAsInt() + " requests"); // spike vs spread

        System.out.println("layers that each make 3 attempts -> calls reaching the bottom service per user request:"); // amplification
        for (int layers = 1; layers <= 4; layers++)                           // gateway, orders, inventory, database...
            System.out.println("  " + layers + " layer(s): " + (int) Math.pow(3, layers)); // 3^layers
    }                                                                         // end main
}                                                                             // end class
```
```text
attempt  wait-before  worst-case-elapsed
      1            0                 300
      2          200                 800
      3          400                1500
      4          800                2600
      5         1000                3900
      6         1000                5200
=> a call that 'has a 300 ms timeout' can block for 5200 ms
retry after a 1 s backoff, busiest 100 ms bucket: no jitter 100 requests, full jitter 17 requests
layers that each make 3 attempts -> calls reaching the bottom service per user request:
  1 layer(s): 3
  2 layer(s): 9
  3 layer(s): 27
  4 layer(s): 81
```

**Dry run: the backoff schedule** (`delay=200, multiplier=2, maxDelay=1000`, each attempt times out at 300 ms)

| Attempt | Wait before = min(200 × 2^(attempt−2), 1000) | Elapsed = previous + wait + 300 |
|---|---|---|
| 1 | 0 | 300 |
| 2 | 200 | 800 |
| 3 | 400 | 1500 |
| 4 | 800 | 2600 |
| 5 | min(1600, 1000) = 1000 | 3900 |
| 6 | min(3200, 1000) = 1000 | 5200 |

Lessons:
- **Retries multiply latency**: six attempts of a "300 ms" call can take 5.2 s. Fit them into the deadline (section 5).
- **Jitter turns a thundering herd into a trickle.** Without it, all 100 clients hit the recovering service in the same instant and knock it over again.
- **Retry at one layer.** Three layers × 3 attempts = 27 calls per user click; four layers = 81. Usually the layer closest to the failing dependency retries, and everyone else fails fast.
- Pair retries with a **circuit breaker** (next section) so a dead dependency isn't hammered by every retry of every request.

## 7. Circuit breakers: CLOSED, OPEN, HALF_OPEN
> **In one line:** a circuit breaker counts recent failures; past a threshold it OPENs and rejects calls at once, after a wait it lets a few trial calls through (HALF_OPEN), and their result decides whether to close again or reopen.
>
> **Picture:** a fuse box: too many surges and the fuse trips; after a while you flip it back carefully, and if it sparks again it trips again.

Why bother: when a dependency is down, waiting for each call's timeout ties up threads and makes *your* service slow too. An open breaker fails in microseconds, gives the dependency room to recover, and lets you serve a fallback.

**Resilience4j's count-based breaker** (defaults, checked in its docs):

| Setting | Default | Meaning |
|---|---|---|
| `slidingWindowType` | COUNT_BASED | look at the last N calls (or TIME_BASED: the last N seconds) |
| `slidingWindowSize` | 100 | N |
| `minimumNumberOfCalls` | 100 | no decision until this many calls are recorded |
| `failureRateThreshold` | 50 | open when failure % ≥ this |
| `slowCallRateThreshold` / `slowCallDurationThreshold` | 100 / 60000 ms | calls slower than the duration count as slow; open when slow % ≥ this |
| `waitDurationInOpenState` | 60000 ms | how long to stay OPEN |
| `permittedNumberOfCallsInHalfOpenState` | 10 | trial calls in HALF_OPEN |
| `automaticTransitionFromOpenToHalfOpenEnabled` | false | without it, the switch to HALF_OPEN happens on the next call after the wait |

The defaults are deliberately cautious: 100 calls before any decision is far too many for a low-traffic dependency, so tune them.

```java
import java.util.*;                                                           // ArrayDeque

public class MiniBreaker {                                                    // a count-based circuit breaker
    enum State { CLOSED, OPEN, HALF_OPEN }                                    // the three states
    final int window, minCalls, thresholdPct, waitMs, halfOpenPermits;        // configuration
    State state = State.CLOSED;                                               // start closed
    final Deque<Boolean> results = new ArrayDeque<>();                        // last calls: true = failure
    long openedAt; int halfOpenStarted, halfOpenDone, halfOpenFailures;       // bookkeeping

    MiniBreaker(int window, int minCalls, int thresholdPct, int waitMs, int permits) { // configure
        this.window = window; this.minCalls = minCalls; this.thresholdPct = thresholdPct; // window rules
        this.waitMs = waitMs; this.halfOpenPermits = permits;                 // recovery rules
    }                                                                         // end constructor

    boolean tryAcquire(long now) {                                            // may this call go ahead?
        if (state == State.OPEN && now - openedAt >= waitMs) {                // wait is over: next call moves to HALF_OPEN
            state = State.HALF_OPEN; halfOpenStarted = halfOpenDone = halfOpenFailures = 0; // fresh trial counters
            results.clear();                                                  // the old window no longer matters
        }                                                                     // end if
        if (state == State.OPEN) return false;                                // still open: reject at once
        if (state == State.HALF_OPEN) {                                       // only a few trial calls
            if (halfOpenStarted >= halfOpenPermits) return false;             // trial slots used up
            halfOpenStarted++;                                                // take a slot
        }                                                                     // end if
        return true;                                                          // go ahead
    }                                                                         // end tryAcquire

    int rate() {                                                              // failure percentage in the window
        return (int) (100 * results.stream().filter(b -> b).count() / results.size()); // failures / calls
    }                                                                         // end rate

    void record(long now, boolean failed) {                                   // report the outcome of a permitted call
        if (state == State.HALF_OPEN) {                                       // trial phase
            halfOpenDone++; if (failed) halfOpenFailures++;                   // count trials
            if (halfOpenDone == halfOpenPermits) {                            // all trials finished: decide
                boolean reopen = 100 * halfOpenFailures / halfOpenPermits >= thresholdPct; // trial failure rate
                state = reopen ? State.OPEN : State.CLOSED;                   // reopen or close
                if (reopen) openedAt = now;                                   // restart the wait
                results.clear();                                              // start a fresh window either way
            }                                                                 // end if
            return;                                                           // done
        }                                                                     // end if
        results.addLast(failed);                                              // CLOSED: record
        if (results.size() > window) results.removeFirst();                   // keep only the last N
        if (results.size() >= minCalls && rate() >= thresholdPct) {           // enough data and too many failures
            state = State.OPEN; openedAt = now;                               // trip
        }                                                                     // end if
    }                                                                         // end record

    public static void main(String[] args) {                                  // entry point
        MiniBreaker cb = new MiniBreaker(6, 4, 50, 1000, 2);                  // window 6, min 4 calls, 50%, wait 1 s, 2 trial calls
        String plan = "ok ok fail fail fail fail ok ok";                     // outcomes of the calls that are actually permitted
        String[] outcome = plan.split(" ");                                   // per permitted call
        long[] times = {0, 100, 200, 300, 400, 500, 600, 1700, 1800, 1900, 3000, 3100}; // call times in ms
        int k = 0;                                                            // index into outcome for calls that actually run
        System.out.println("   t  gate       call       after      window-rate"); // header
        for (long t : times) {                                                // each incoming request
            State before = cb.tryAcquire(t) ? null : cb.state;                // null = permitted
            String what;                                                      // what happened
            if (before != null) what = "REJECTED"; else { boolean f = outcome[k++].equals("fail"); cb.record(t, f); what = f ? "fail" : "ok"; } // run or reject
            System.out.printf("%4d  %-9s  %-9s  %-9s  %s%n", t, before == null ? "permit" : before, what, cb.state, // print the row
                    cb.results.isEmpty() ? "-" : cb.rate() + "% of " + cb.results.size()); // one row
        }                                                                     // end loop
    }                                                                         // end main
}                                                                             // end class
```
```text
   t  gate       call       after      window-rate
   0  permit     ok         CLOSED     0% of 1
 100  permit     ok         CLOSED     0% of 2
 200  permit     fail       CLOSED     33% of 3
 300  permit     fail       OPEN       50% of 4
 400  OPEN       REJECTED   OPEN       50% of 4
 500  OPEN       REJECTED   OPEN       50% of 4
 600  OPEN       REJECTED   OPEN       50% of 4
1700  permit     fail       HALF_OPEN  -
1800  permit     fail       OPEN       -
1900  OPEN       REJECTED   OPEN       -
3000  permit     ok         HALF_OPEN  -
3100  permit     ok         CLOSED     -
```

**Dry run: the trial phase** (permits = 2, threshold 50%)

| t | State on arrival | Gate | Outcome | Trials done / failed | Decision | State after |
|---|---|---|---|---|---|---|
| 1700 | OPEN, but 1700 − 300 ≥ 1000 | → HALF_OPEN, slot 1 | fail | 1 / 1 | wait for all trials | HALF_OPEN |
| 1800 | HALF_OPEN | slot 2 | fail | 2 / 2 | 100% ≥ 50% → reopen, openedAt = 1800 | OPEN |
| 1900 | OPEN, 1900 − 1800 < 1000 | rejected | | | | OPEN |
| 3000 | OPEN, 3000 − 1800 ≥ 1000 | → HALF_OPEN, slot 1 | ok | 1 / 0 | wait | HALF_OPEN |
| 3100 | HALF_OPEN | slot 2 | ok | 2 / 0 | 0% < 50% → close, fresh window | CLOSED |

How to read it:
- **t=0–300**: CLOSED; after 4 calls (the minimum) the rate is 2 of 4 = 50%, so the breaker **opens at t=300**.
- **t=400–600**: OPEN, every call is **rejected in microseconds**, and the dependency gets no traffic.
- **t=1700**: the 1 s wait is over, so the call moves the breaker to HALF_OPEN and becomes trial 1. It fails, trial 2 (t=1800) fails, and with 100% failures it **reopens**.
- **t=1900**: OPEN again (the wait restarted at 1800).
- **t=3000, 3100**: two successful trials, so it **closes** with a fresh window.

Things that matter in production:
- Count **timeouts and 5xx** as failures, but **not 4xx** (a client error isn't the dependency's fault). Resilience4j's `ignoreExceptions` and `recordExceptions` do this.
- **One breaker per dependency** (maybe per endpoint), not one for the whole app.
- The **fallback must be honest**: cached data, a default, or a clear 503. Never silently pretend a payment worked.
- Watch the breaker's state as a **metric and an alert**. An open breaker is a symptom someone must look at.

## 8. Bulkheads and concurrency limits
> **In one line:** give each dependency its own small limit of concurrent calls, so a slow dependency uses up its own slots and gets rejections, instead of blocking every request thread in your service.
>
> **Picture:** a ship divided into watertight compartments: one leak floods one compartment, and the ship stays afloat.

Without a bulkhead, a slow dependency is contagious. Each request to it holds one of your web server's threads (Tomcat has 200 by default) for the whole timeout. Once they're all waiting, even requests that never touch that dependency queue up, and your service looks down.

The program uses a pool of 10 "request threads". 20 requests call a slow dependency (400 ms each), and right after them 5 requests need only fast work.

```java
import java.util.concurrent.*;                                                // executors, semaphore, latch
import java.util.concurrent.atomic.AtomicInteger;                             // counters

public class Bulkhead {                                                       // slow dependency vs fast requests
    static void run(boolean withBulkhead) throws Exception {                  // one experiment
        ExecutorService web = Executors.newFixedThreadPool(10);               // "Tomcat" with 10 threads
        Semaphore slowSlots = new Semaphore(4);                               // bulkhead: at most 4 concurrent slow calls
        AtomicInteger rejected = new AtomicInteger(), fastOnTime = new AtomicInteger(); // results
        CountDownLatch done = new CountDownLatch(25);                         // all requests finished
        for (int i = 0; i < 20; i++) web.submit(() -> {                       // 20 requests to the slow dependency
            try {                                                             // always count down
                if (withBulkhead && !slowSlots.tryAcquire()) { rejected.incrementAndGet(); return; } // no slot: fail fast (fallback / 503)
                try { Thread.sleep(400); } finally { if (withBulkhead) slowSlots.release(); } // the slow call
            } catch (InterruptedException e) { Thread.currentThread().interrupt(); } // shutdown
            finally { done.countDown(); }                                     // finished
        });                                                                   // end submit
        Thread.sleep(50);                                                     // fast requests arrive a moment later
        for (int i = 0; i < 5; i++) {                                         // 5 requests that need no slow call
            long submitted = System.nanoTime();                               // arrival time
            web.submit(() -> {                                                // queue on the same pool
                long waitedMs = (System.nanoTime() - submitted) / 1_000_000;  // time until a thread picked it up
                if (waitedMs < 200) fastOnTime.incrementAndGet();             // answered promptly
                done.countDown();                                             // finished
            });                                                               // end submit
        }                                                                     // end loop
        done.await(); web.shutdown();                                         // wait for everything, then stop the pool
        System.out.println((withBulkhead ? "with bulkhead(4):    " : "without bulkhead:    ") // label
                + "fast requests answered within 200 ms: " + fastOnTime + " of 5, slow calls rejected: " + rejected); // results
    }                                                                         // end run

    public static void main(String[] args) throws Exception {                 // entry point
        run(false);                                                           // all threads stuck behind the slow dependency
        run(true);                                                            // the slow dependency is boxed in
    }                                                                         // end main
}                                                                             // end class
```
```text
without bulkhead:    fast requests answered within 200 ms: 0 of 5, slow calls rejected: 0
with bulkhead(4):    fast requests answered within 200 ms: 5 of 5, slow calls rejected: 16
```

What happened:
- **Without a bulkhead**: 10 slow calls took every thread for 400 ms, and the other 10 slow calls *and* the 5 fast requests queued behind them. The fast requests waited about 800 ms for no reason of their own.
- **With a bulkhead of 4**: 4 slow calls ran and the other 16 were **rejected at once** (they get a fallback or a 503). The threads stayed free, so all 5 fast requests were served immediately.

Ways to build a bulkhead:
- **A semaphore** (as above). Spring Framework 7's `@ConcurrencyLimit(4)` does exactly this, except that by default it makes extra callers **wait** rather than fail. That's still a cap, and it's especially useful with **virtual threads**, where thread count no longer limits anything.
- **A separate thread pool per dependency** (Resilience4j `ThreadPoolBulkhead`), with a **bounded queue** (Day 19: an unbounded queue never rejects anything).
- **Connection pool limits** per downstream host in the HTTP client.
- Plus **rate limiting** at the edge (requests per second per client) and **load shedding** (reject early when you're over capacity) to protect the service as a whole.

## 9. Idempotency keys: making retries safe
> **In one line:** the client sends a unique `Idempotency-Key` with a non-idempotent request; the server stores the key with the result, so a repeat (a retry, a double click) gets the stored result instead of a second charge.
>
> **Picture:** a cloakroom ticket: show the same ticket twice and you get the same coat back, not a second coat.

Section 4 showed the problem: the caller timed out, but the callee did the work. If the caller retries a `POST /charges`, the customer pays twice. HTTP methods `GET`, `PUT` and `DELETE` are meant to be idempotent; `POST` is not. The fix:
- The client generates a key per *logical operation* (a UUID made when the user clicked "Pay") and **reuses it on every retry**.
- The server keeps a table `idempotency_keys(key PRIMARY KEY, request_hash, status, response, created_at)`:
  - a new key: insert the row (the unique key stops a concurrent duplicate), do the work, store the response;
  - a known key with the **same** request: return the stored response (or "still processing" / wait);
  - a known key with a **different** request: reject with **422**, because the client reused a key by mistake.
- Keys expire after a while (Stripe keeps them for 24 hours).

The program runs 5 concurrent duplicates of one payment (a double-clicking user plus retries), a reuse of the key with a different amount, and the same lost-response story without any key.

```java
import java.util.*;                                                           // List, Map
import java.util.concurrent.*;                                                // ConcurrentHashMap, CompletableFuture, executor
import java.util.concurrent.atomic.AtomicInteger;                             // charge counter

public class IdempotencyKeys {                                                // the payments service
    record Entry(String requestHash, CompletableFuture<String> result) {}     // what we remember per key
    static final Map<String, Entry> keys = new ConcurrentHashMap<>();         // stands in for a table with a unique key
    static final AtomicInteger charges = new AtomicInteger();                 // real money movements

    static String doCharge(int amount) {                                      // the expensive, non-repeatable work
        try { Thread.sleep(100); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } // talk to the card network
        return "201 charged " + amount + " id=ch_" + charges.incrementAndGet(); // one real charge
    }                                                                         // end doCharge

    static String charge(String key, int amount) {                            // POST /charges with Idempotency-Key
        String hash = "amount=" + amount;                                     // fingerprint of the request body
        Entry mine = new Entry(hash, new CompletableFuture<>());              // our claim on the key
        Entry existing = keys.putIfAbsent(key, mine);                         // atomic: only one request wins
        if (existing == null) {                                               // first time we see this key
            mine.result().complete(doCharge(amount));                         // do the work once and remember the answer
            return mine.result().join();                                      // answer
        }                                                                     // end if
        if (!existing.requestHash().equals(hash)) return "422 key reused with a different request"; // client bug
        return existing.result().join() + " (replayed)";                      // duplicate: wait for and return the stored answer
    }                                                                         // end charge

    public static void main(String[] args) throws Exception {                 // entry point
        ExecutorService pool = Executors.newFixedThreadPool(5);               // 5 concurrent requests
        List<Future<String>> answers = new ArrayList<>();                     // their responses
        for (int i = 0; i < 5; i++) answers.add(pool.submit(() -> charge("key-7f3a", 500))); // same key, same body
        Set<String> distinct = new TreeSet<>();                               // different charge ids seen
        int replayed = 0;                                                     // how many got a stored answer
        for (Future<String> f : answers) {                                    // collect
            String a = f.get();                                               // response
            if (a.endsWith("(replayed)")) replayed++;                         // a duplicate
            distinct.add(a.replace(" (replayed)", ""));                       // strip the marker
        }                                                                     // end loop
        pool.shutdown();                                                      // stop the pool
        System.out.println("5 concurrent duplicates -> real charges: " + charges.get() + ", replayed answers: " + replayed); // one charge
        System.out.println("every caller saw: " + distinct);                 // the same response
        System.out.println("same key, amount 900 -> " + charge("key-7f3a", 900)); // misuse is caught
        System.out.println("new key (a new payment) -> " + charge("key-91bc", 900)); // a genuinely new operation

        AtomicInteger noKeyCharges = new AtomicInteger();                     // a service without idempotency
        for (int attempt = 1; attempt <= 2; attempt++) {                      // first try, response lost, client retries
            noKeyCharges.incrementAndGet();                                   // the server charges every time
        }                                                                     // end loop
        System.out.println("without a key, lost response + retry -> charges: " + noKeyCharges.get()); // double charge
    }                                                                         // end main
}                                                                             // end class
```
```text
5 concurrent duplicates -> real charges: 1, replayed answers: 4
every caller saw: [201 charged 500 id=ch_1]
same key, amount 900 -> 422 key reused with a different request
new key (a new payment) -> 201 charged 900 id=ch_2
without a key, lost response + retry -> charges: 2
```

The same rule in SQL, as you'd write it in the payments database:
```sql
-- not run (PostgreSQL): claim the key atomically, then do the work
CREATE TABLE idempotency_keys (                         -- one row per logical operation
  key          text PRIMARY KEY,                        -- the client's Idempotency-Key
  request_hash text NOT NULL,                           -- fingerprint of the body, to catch key reuse
  status       text NOT NULL,                           -- PROCESSING or DONE
  response     text,                                    -- stored answer to replay
  created_at   timestamptz NOT NULL DEFAULT now());     -- for expiry after 24 h
INSERT INTO idempotency_keys(key, request_hash, status) -- try to claim the key
VALUES ('key-7f3a', 'amount=500', 'PROCESSING')         -- our request
ON CONFLICT (key) DO NOTHING;                           -- 0 rows inserted = someone else has it: read and replay
```

Notes:
- **The claim must be atomic** (`putIfAbsent`, a unique key with `ON CONFLICT DO NOTHING`). "Check if it exists, then insert" lets two concurrent duplicates both pass the check.
- **Store the key in the same transaction as the business effect** where you can. Otherwise a crash between "charged" and "saved the response" breaks the guarantee.
- Downstream, pass a key on (e.g. `paymentId`) so the card network's own idempotency protects the last hop.
- The same idea protects **Kafka consumers**: the "key" is the event id (section 12).

## 10. How it works inside: Kafka topics, partitions, keys and the real partitioner
> **In one line:** a topic is split into partitions, each an append-only log; the producer picks a partition by hashing the record key (`murmur2(key) % partitions`), so one key always goes to one partition and stays in order.
>
> **Picture:** a post office with numbered sorting bins: the clerk turns each address into a bin number with a fixed formula, so letters for the same street always land in the same bin, in arrival order.

The facts:
- A **partition** is an ordered log. Each record gets the next **offset** (0, 1, 2…). Records are **not deleted when read**; they stay until retention (time or size) removes them, so many consumer groups can read the same data, and you can **replay**.
- **Ordering is guaranteed only within a partition.** There's no order across partitions.
- **With a key**, the default partitioner does `toPositive(murmur2(keyBytes)) % numPartitions`. This was read in Kafka's source (`BuiltInPartitioner.partitionForKey`, `Utils.murmur2`: seed `0x9747b28c`, constant `0x5bd1e995`, little-endian 4-byte reads, `toPositive = h & 0x7fffffff`).
- **Without a key**, the producer spreads records over partitions (the "sticky" partitioner fills a batch for one partition, then moves on), so there's no ordering for those records.
- **Replication**: each partition has a leader and followers on other brokers (`replicas(3)`). `acks=all` waits for all in-sync replicas.

The program below is Kafka's own hash, rewritten in plain Java. It prints where each key goes with 6 partitions, and what happens when the topic grows to 8.

```java
import java.nio.charset.StandardCharsets;                                     // key bytes, as StringSerializer makes them

public class Partitioner {                                                    // Kafka's default key -> partition rule
    static int murmur2(byte[] data) {                                         // same algorithm as org.apache.kafka.common.utils.Utils.murmur2
        int length = data.length, seed = 0x9747b28c, m = 0x5bd1e995, r = 24;  // constants from Kafka
        int h = seed ^ length;                                                // initial hash
        int length4 = length >> 2;                                            // number of whole 4-byte blocks
        for (int i = 0; i < length4; i++) {                                   // mix each block
            int i4 = i << 2;                                                  // block start
            int k = (data[i4] & 0xff) | (data[i4 + 1] & 0xff) << 8            // little-endian int
                  | (data[i4 + 2] & 0xff) << 16 | (data[i4 + 3] & 0xff) << 24; // (Kafka reads it with a VarHandle)
            k *= m; k ^= k >>> r; k *= m;                                     // mix the block
            h *= m; h ^= k;                                                   // fold into the hash
        }                                                                     // end loop
        int index = length4 << 2;                                             // first leftover byte
        switch (length - index) {                                             // 0..3 leftover bytes, falling through
            case 3: h ^= (data[index + 2] & 0xff) << 16;                      // third leftover byte
            case 2: h ^= (data[index + 1] & 0xff) << 8;                       // second
            case 1: h ^= data[index] & 0xff; h *= m;                          // first, then mix
        }                                                                     // end switch
        h ^= h >>> 13; h *= m; h ^= h >>> 15;                                 // final avalanche
        return h;                                                             // may be negative
    }                                                                         // end murmur2

    static int partition(String key, int partitions) {                        // BuiltInPartitioner.partitionForKey
        return (murmur2(key.getBytes(StandardCharsets.UTF_8)) & 0x7fffffff) % partitions; // toPositive, then modulo
    }                                                                         // end partition

    public static void main(String[] args) {                                  // entry point
        String[] keys = {"order-1", "order-2", "order-3", "order-4", "order-5", "alice", "bob", "carol"}; // record keys
        int moved = 0;                                                        // keys whose partition changes
        System.out.println("key      murmur2      p(6)  p(8)");               // header
        for (String k : keys) {                                               // each key
            int p6 = partition(k, 6), p8 = partition(k, 8);                   // before and after adding partitions
            if (p6 != p8) moved++;                                            // a key moved
            System.out.printf("%-8s %11d  %4d  %4d%n", k, murmur2(k.getBytes(StandardCharsets.UTF_8)), p6, p8); // one row
        }                                                                     // end loop
        System.out.println("keys that moved when the topic went from 6 to 8 partitions: " + moved + " of " + keys.length); // ordering risk
    }                                                                         // end main
}                                                                             // end class
```
```text
key      murmur2      p(6)  p(8)
order-1   1221710326     4     6
order-2  -1055499005     3     3
order-3   -849583649     3     7
order-4   1928061674     2     2
order-5    847857254     2     6
alice     1951417749     3     5
bob      -2048144690     0     6
carol      271431602     2     2
keys that moved when the topic went from 6 to 8 partitions: 5 of 8
```

An independent cross-check in Python (32-bit arithmetic done by hand), which must print the same partitions. This Python function was also run on the six inputs in Kafka's own unit test (`UtilsTest`: `"21"` → −973932308, `"foobar"` → −790332482, `"abc"` → 479470107 and three longer strings) and matched all six:
```python
def murmur2(data: bytes) -> int:                       # Kafka's murmur2 with explicit 32-bit wrap-around
    M, mask = 0x5BD1E995, 0xFFFFFFFF                    # mixing constant and 32-bit mask
    h = (0x9747B28C ^ len(data)) & mask                 # seed xor length
    n4 = len(data) // 4                                 # whole blocks
    for i in range(n4):                                 # each 4-byte block
        k = int.from_bytes(data[4*i:4*i+4], "little")   # little-endian int
        k = (k * M) & mask; k ^= k >> 24; k = (k * M) & mask  # mix the block
        h = (h * M) & mask; h ^= k                      # fold in
    rest = data[4*n4:]                                  # 0..3 leftover bytes
    if len(rest) >= 3: h ^= rest[2] << 16               # third leftover byte
    if len(rest) >= 2: h ^= rest[1] << 8                # second
    if len(rest) >= 1: h ^= rest[0]; h = (h * M) & mask # first, then mix
    h ^= h >> 13; h = (h * M) & mask; h ^= h >> 15      # final avalanche
    return h - (1 << 32) if h >= 1 << 31 else h         # as a signed Java int
for key in ["order-1", "order-2", "order-3", "order-4", "order-5", "alice", "bob", "carol"]:  # same keys
    h = murmur2(key.encode())                           # hash
    print(key, (h & 0x7FFFFFFF) % 6, (h & 0x7FFFFFFF) % 8)  # p(6) and p(8)
```
```text
order-1 4 6
order-2 3 3
order-3 3 7
order-4 2 2
order-5 2 6
alice 3 5
bob 0 6
carol 2 2
```

What this means for you:
- **Choose the key for the ordering you need.** Key by `orderId` and all events for one order (`Created`, `Paid`, `Shipped`) land in one partition, in order. Key by `customerId` if per-customer order matters.
- **Adding partitions moves keys** (most of the keys above moved), so for a while, old events of a key sit in one partition and new ones in another, and a consumer can see them out of order. Pick the partition count up front with room to grow, or migrate to a new topic.
- **Hot keys**: one very busy key (a huge customer) overloads one partition, and more partitions won't help. Add a sub-key (`customerId + "-" + bucket`) if you don't need strict order for that key.
- Another client library with a different hash (some non-Java clients default to a different algorithm) sends the same key to a *different* partition. Configure it to use murmur2 when Java and non-Java producers share a topic.

## 11. Consumer groups, partition assignment and offsets
> **In one line:** consumers with the same `group.id` split a topic's partitions between them (each partition goes to exactly one member), track progress by committing offsets, and when members join or leave, the partitions are reassigned (a rebalance).
>
> **Picture:** a team sorting the post office bins: each bin has exactly one worker, a worker can handle several bins, extra workers stand idle, and when someone goes home, their bins are handed out again.

- **Different groups each get every message** (the emails group and the analytics group each read all orders). **Inside a group**, each message goes to one member.
- **Parallelism is capped by the partition count.** With 6 partitions, a 7th consumer in the group sits idle. `spring.kafka.listener.concurrency` above the partition count is wasted.
- **Offsets** are stored per (group, partition) in Kafka's internal `__consumer_offsets` topic. The committed offset is "the next record to read". After a restart or rebalance, a consumer resumes from it.
- **Lag** = log-end offset − committed offset. It's *the* consumer health metric.
- **Rebalances** happen when a member joins, leaves, or is considered dead: it missed heartbeats (`session.timeout.ms`, 45 s by default in recent clients) or didn't call `poll()` within `max.poll.interval.ms` (300 s by default). Slow processing of one batch can therefore kick a healthy consumer out of the group.

The program implements a range-style assignment (sorted partitions, each consumer gets a contiguous block, and the first ones get one extra), lag, and what happens to uncommitted work on a rebalance.

```java
import java.util.*;                                                           // collections

public class ConsumerGroups {                                                 // assignment, offsets, lag
    static Map<String, List<Integer>> assign(int partitions, List<String> members) { // range-style assignor
        List<String> sorted = new ArrayList<>(members); Collections.sort(sorted); // deterministic member order
        Map<String, List<Integer>> out = new LinkedHashMap<>();               // result
        int per = partitions / sorted.size(), extra = partitions % sorted.size(), next = 0; // block sizes
        for (int i = 0; i < sorted.size(); i++) {                             // each member
            int count = per + (i < extra ? 1 : 0);                            // the first 'extra' members get one more
            List<Integer> mine = new ArrayList<>();                           // this member's partitions
            for (int j = 0; j < count; j++) mine.add(next++);                 // a contiguous block
            out.put(sorted.get(i), mine);                                     // record
        }                                                                     // end loop
        return out;                                                           // assignment
    }                                                                         // end assign

    public static void main(String[] args) {                                  // entry point
        for (List<String> group : List.of(List.of("c1"), List.of("c1", "c2"), List.of("c1", "c2", "c3", "c4"), // groups of 1, 2, 4...
                                          List.of("c1", "c2", "c3", "c4", "c5", "c6", "c7"))) // 1, 2, 4, 7 members
            System.out.println(group.size() + " member(s) on 6 partitions: " + assign(6, group)); // print assignment

        long[] logEnd = {120, 80, 100, 300, 60, 75};                           // newest offset + 1 per partition
        long[] committed = {120, 80, 90, 120, 60, 75};                        // the group's committed offsets
        long total = 0;                                                       // total lag
        StringBuilder sb = new StringBuilder();                               // per-partition lag
        for (int p = 0; p < 6; p++) { long lag = logEnd[p] - committed[p]; total += lag; sb.append(" p").append(p).append('=').append(lag); } // lag per partition
        System.out.println("lag:" + sb + "  total=" + total + "  <- p3 is the hot or stuck one"); // where to look

        long processed = 97;                                                  // c2 handled p2 up to offset 96 (next = 97)...
        long lastCommit = committed[2];                                       // ...but had only committed 90
        System.out.println("c2 dies; p2 moves to " + assign(6, List.of("c1", "c3", "c4")).entrySet().stream() // reassign without c2
                .filter(e -> e.getValue().contains(2)).findFirst().get().getKey() // the new owner of p2
                + ", which restarts p2 at offset " + lastCommit + " -> offsets " + lastCommit + ".." + (processed - 1) // replayed range
                + " are processed again (" + (processed - lastCommit) + " duplicates)"); // at-least-once in action
    }                                                                         // end main
}                                                                             // end class
```
```text
1 member(s) on 6 partitions: {c1=[0, 1, 2, 3, 4, 5]}
2 member(s) on 6 partitions: {c1=[0, 1, 2], c2=[3, 4, 5]}
4 member(s) on 6 partitions: {c1=[0, 1], c2=[2, 3], c3=[4], c4=[5]}
7 member(s) on 6 partitions: {c1=[0], c2=[1], c3=[2], c4=[3], c5=[4], c6=[5], c7=[]}
lag: p0=0 p1=0 p2=10 p3=180 p4=0 p5=0  total=190  <- p3 is the hot or stuck one
c2 dies; p2 moves to c3, which restarts p2 at offset 90 -> offsets 90..96 are processed again (7 duplicates)
```

The duplicates on the last line aren't a bug in Kafka; they're the normal **at-least-once** behaviour. The next section is about living with them.

## 12. Delivery guarantees: at-most-once, at-least-once, "exactly-once"
> **In one line:** when you commit the offset decides what a crash costs: commit before processing and you may lose a message; commit after and you may process it twice; so commit after, and make the processing idempotent.
>
> **Picture:** ticking a task off your list before you've done it (and forgetting it if you're interrupted) versus doing it and then ticking it (and maybe doing it again if interrupted before the tick).

The program replays one partition of 6 events through four consumer designs, each of which crashes once at the same point and then restarts from the last committed offset.

```java
import java.util.*;                                                           // collections

public class Delivery {                                                       // what a crash does to each commit strategy
    static final String[] log = {"e1", "e2", "e3", "e4", "e5", "e6"};         // one partition; event id = payload
    static List<String> effects;                                              // emails actually sent
    static Set<String> processedIds;                                          // dedupe table (for the idempotent design)
    static int committed;                                                     // next offset to read after a restart

    static void handle(String id, boolean dedupe) {                           // the side effect
        if (dedupe && !processedIds.add(id)) return;                          // seen before: skip (a unique key in real life)
        effects.add(id);                                                      // send the email
    }                                                                         // end handle

    static void run(String name, String mode, boolean dedupe) {               // mode: before, after, batch
        effects = new ArrayList<>(); processedIds = new HashSet<>(); committed = 0; // fresh state
        boolean crashed = false;                                              // crash only once
        while (committed < log.length) {                                      // consume until the end
            int start = committed;                                            // where this consumer (re)starts
            boolean crashNow = false;                                         // set when we die mid-way
            for (int off = start; off < log.length; off++) {                  // poll and process
                if (mode.equals("before")) committed = off + 1;               // commit first...
                if (!crashed && off == 2 && mode.equals("before")) { crashed = crashNow = true; break; } // ...die before processing e3
                handle(log[off], dedupe);                                     // process
                if (!crashed && off == 2 && !mode.equals("before")) { crashed = crashNow = true; break; } // die after processing e3, before committing it
                if (mode.equals("after")) committed = off + 1;                // commit after each record
                if (mode.equals("batch") && (off + 1) % 4 == 0) committed = off + 1; // commit after each poll batch of 4 (Spring's AckMode.BATCH)
            }                                                                 // end for
            if (!crashNow && mode.equals("batch")) committed = log.length;    // the last, partial batch is committed at its end
            if (crashNow) continue;                                           // restart from 'committed'
        }                                                                     // end while
        Map<String, Integer> counts = new TreeMap<>();                        // how often each email went out
        for (String e : effects) counts.merge(e, 1, Integer::sum);            // count
        List<String> lost = new ArrayList<>(), dup = new ArrayList<>();       // problems
        for (String id : log) { int c = counts.getOrDefault(id, 0); if (c == 0) lost.add(id); if (c > 1) dup.add(id); } // classify
        System.out.printf("%-34s sent=%s lost=%s duplicated=%s%n", name, effects, lost, dup); // report
    }                                                                         // end run

    public static void main(String[] args) {                                  // entry point
        run("commit before processing:", "before", false);                    // at-most-once
        run("commit after each record:", "after", false);                     // at-least-once
        run("commit after each batch of 4:", "batch", false);                 // at-least-once, bigger replays
        run("commit after each batch + dedupe:", "batch", true);              // effectively once
    }                                                                         // end main
}                                                                             // end class
```
```text
commit before processing:          sent=[e1, e2, e4, e5, e6] lost=[e3] duplicated=[]
commit after each record:          sent=[e1, e2, e3, e3, e4, e5, e6] lost=[] duplicated=[e3]
commit after each batch of 4:      sent=[e1, e2, e3, e1, e2, e3, e4, e5, e6] lost=[] duplicated=[e1, e2, e3]
commit after each batch + dedupe:  sent=[e1, e2, e3, e4, e5, e6] lost=[] duplicated=[]
```

**Dry run: "commit after each batch of 4"** (crash right after processing e3)

| Step | Offset | Action | Effects so far | Committed |
|---|---|---|---|---|
| 1 | 0 | send e1 | e1 | 0 |
| 2 | 1 | send e2 | e1 e2 | 0 |
| 3 | 2 | send e3, then **crash** (batch not finished, nothing committed) | e1 e2 e3 | 0 |
| 4 | restart at 0 | send e1, e2, e3, e4 again; batch of 4 done → commit 4 | e1 e2 e3 e1 e2 e3 e4 | 4 |
| 5 | 4, 5 | send e5, e6; commit 6 | … e5 e6 | 6 |

Lessons:
- **At-most-once** (commit first) loses e3 for good. That's acceptable only for data you don't care about (metrics samples).
- **At-least-once** (commit after) is the normal choice, and Spring Kafka's container commits for you: the framework turns off the client's `enable.auto.commit`, and the default `AckMode.BATCH` commits after each poll's records are processed. **A crash replays up to a whole batch.**
- **Idempotent consumers turn at-least-once into "effectively once"**: a `processed_events(event_id PRIMARY KEY)` row written in the same database transaction as the effect, or a naturally idempotent operation (an upsert, "set status = PAID where status = PENDING").
- **Kafka's exactly-once** (idempotent producer + transactions + `isolation.level=read_committed`) covers **read from Kafka → write to Kafka** pipelines: the output records and the consumer offsets commit atomically. It does **not** cover emails, HTTP calls or a separate database. For those you still need idempotency, or the outbox (Day 19, and section 15 below).
- The producer side has duplicates too: a send that timed out and was retried. Idempotent producers (`enable.idempotence=true`, the default since Kafka 3.0) remove broker-side duplicates within one producer session.

## 13. Poison messages, retries and dead-letter topics
> **In one line:** a message that always fails blocks its partition forever unless the error handler retries it a bounded number of times and then moves it aside to a dead-letter topic; Spring Kafka's `DefaultErrorHandler` does this, and its default (no wait, 10 attempts, then log and skip) is rarely what you want.
>
> **Picture:** one unreadable letter jammed in the sorting machine: try it a couple of times, then put it in the "problem letters" tray so the rest of the bin keeps moving.

How Spring Kafka handles a listener exception (record listeners, checked in the reference):
- The **`DefaultErrorHandler`** re-seeks the partition so the failed record comes back, and waits according to its `BackOff`. The default is **`FixedBackOff(0L, 9)`: 9 retries with no wait, 10 attempts in total**. After that it calls the **recoverer**; the default one just **logs and skips** the record.
- With a **`DeadLetterPublishingRecoverer`**, the record goes to **`<originalTopic>-dlt`**, to the **same partition number** (so create the DLT with at least as many partitions), with headers describing the exception. Then its offset is committed and the partition moves on.
- **Fatal exceptions are not retried** at all: `DeserializationException`, `MessageConversionException` and similar go straight to the recoverer. Add your own with `addNotRetryableExceptions(ValidationException.class)`.
- **While a record is being retried, its partition is blocked**: later records wait. Long back-offs therefore mean lag. For long waits, use **non-blocking retries** (`@RetryableTopic`: retry topics with delays, then a DLT), which give up per-key ordering.
- Boot attaches a `CommonErrorHandler` bean to the auto-configured listener factory automatically.
- **Deserialization failures** never reach your listener: wrap the deserializer in an `ErrorHandlingDeserializer` (section 3), or the container keeps failing on the same bytes.

The program simulates one partition with `FixedBackOff(1000, 2)` (3 attempts, 1 s apart) and a DLT:

```java
import java.util.*;                                                           // collections

public class DeadLetters {                                                    // DefaultErrorHandler + DeadLetterPublishingRecoverer, simulated
    record Rec(long offset, String value) {}                                  // a record in partition 0 of "orders"
    static class Fatal extends RuntimeException { Fatal(String m) { super(m); } } // like DeserializationException: never retried

    static Map<String, Integer> tries = new HashMap<>();                      // attempts per record value
    static void listener(String v) {                                          // our business code
        int n = tries.merge(v, 1, Integer::sum);                              // count attempts
        if (v.equals("{bad json")) throw new Fatal("cannot parse");           // poison: bad data
        if (v.equals("flaky") && n < 3) throw new IllegalStateException("db timeout"); // fails twice, then works
        if (v.equals("bug")) throw new NullPointerException("customer is null"); // fails every time
    }                                                                         // end listener

    public static void main(String[] args) {                                  // entry point
        List<Rec> partition = List.of(new Rec(0, "ok-1"), new Rec(1, "{bad json"), new Rec(2, "flaky"), // offsets 0-2
                                      new Rec(3, "bug"), new Rec(4, "ok-2")); // the log
        long backOffMs = 1000; int maxRetries = 2;                            // FixedBackOff(1000L, 2L)
        long clock = 0; long committed = 0;                                   // simulated time, committed offset
        List<String> dlt = new ArrayList<>();                                 // records published to orders-dlt
        for (Rec r : partition) {                                             // records in order: one at a time per partition
            for (int attempt = 1; ; attempt++) {                              // deliver, maybe again
                try {                                                         // call the listener
                    listener(r.value());                                      // process
                    System.out.printf("t=%4d off=%d %-9s attempt %d ok%n", clock, r.offset(), r.value(), attempt); // success
                    break;                                                    // next record
                } catch (RuntimeException e) {                                // the listener threw
                    boolean fatal = e instanceof Fatal;                       // not retryable?
                    if (fatal || attempt > maxRetries) {                      // give up: recover
                        dlt.add(r.value() + " [" + e.getClass().getSimpleName() + ": " + e.getMessage() + "]"); // publish with exception headers
                        System.out.printf("t=%4d off=%d %-9s attempt %d %s -> orders-dlt%n", clock, r.offset(), r.value(), attempt, // report
                                fatal ? "fatal, no retry" : "failed, retries used up"); // recovered
                        break;                                                // then move on
                    }                                                         // end if
                    System.out.printf("t=%4d off=%d %-9s attempt %d failed (%s), retry in %d ms%n", clock, r.offset(), r.value(), // report
                            attempt, e.getMessage(), backOffMs);              // will retry
                    clock += backOffMs;                                       // the partition is blocked while waiting
                }                                                             // end try
            }                                                                 // end attempts
            committed = r.offset() + 1;                                       // processed or recovered: commit
        }                                                                     // end records
        System.out.println("committed offset " + committed + ", partition blocked for " + clock + " ms in total"); // summary
        System.out.println("orders-dlt: " + dlt);                             // what to look at and replay later
        System.out.println("with the default FixedBackOff(0, 9), 'bug' would be tried " + (1 + 9) + " times, then only logged"); // the default
    }                                                                         // end main
}                                                                             // end class
```
```text
t=   0 off=0 ok-1      attempt 1 ok
t=   0 off=1 {bad json attempt 1 fatal, no retry -> orders-dlt
t=   0 off=2 flaky     attempt 1 failed (db timeout), retry in 1000 ms
t=1000 off=2 flaky     attempt 2 failed (db timeout), retry in 1000 ms
t=2000 off=2 flaky     attempt 3 ok
t=2000 off=3 bug       attempt 1 failed (customer is null), retry in 1000 ms
t=3000 off=3 bug       attempt 2 failed (customer is null), retry in 1000 ms
t=4000 off=3 bug       attempt 3 failed, retries used up -> orders-dlt
t=4000 off=4 ok-2      attempt 1 ok
committed offset 5, partition blocked for 4000 ms in total
orders-dlt: [{bad json [Fatal: cannot parse], bug [NullPointerException: customer is null]]
with the default FixedBackOff(0, 9), 'bug' would be tried 10 times, then only logged
```

Running a DLT in production:
- **Alert on DLT traffic** and keep a runbook: inspect the headers (exception, original topic, partition and offset), fix the bug or the data, then **replay** the records back to the main topic (with a small tool or script, idempotent consumers make replay safe).
- Keep the **retry count small for blocking retries** (seconds, not minutes). A long blocking back-off raises lag for every key in the partition, and if the total exceeds `max.poll.interval.ms`, the consumer is thrown out of the group (section 11).
- **Order matters?** A record moved to the DLT means later events for the same key are processed without it (`Paid` before `Created`). Consumers must tolerate that (park and wait, or check versions), or you stop the partition for a human.
- **Don't retry what can't succeed**: validation and parsing errors should be not-retryable and go to the DLT immediately.

## 14. Sagas: one business transaction across services, with compensation
> **In one line:** instead of one distributed transaction, a saga runs a series of local transactions (reserve stock, charge, ship), and if a step fails, it runs compensating actions for the completed steps in reverse order.
>
> **Picture:** booking a trip yourself: flight, then hotel, then car; if no car is available, you cancel the hotel and then the flight, because nobody can roll back all three bookings at once.

Why not a distributed transaction (two-phase commit, XA)? Every service and broker would have to support it, locks are held across the network, and one slow participant stalls everyone. Microservices avoid it.

**Two styles:**

| | Orchestration | Choreography |
|---|---|---|
| Who drives | one orchestrator (e.g. the order service) calls or commands each step | each service reacts to the previous service's event |
| Flow is visible | in one place (a state machine, saved in the database) | spread across services, so it's harder to see |
| Coupling | the orchestrator knows every step | services only know events |
| Good for | longer flows with branches and timeouts | short, simple flows |

**Rules for compensations:**
- A compensation is a **new forward action that semantically undoes** a step (refund, release stock, cancel shipment). It isn't a rollback; the charge really happened and shows up on the statement.
- Compensations must be **retryable and idempotent**: they can fail too, and must be retried until they succeed (or a human is paged).
- **Save the saga's state** after every step (`ORDER_PENDING → STOCK_RESERVED → PAID → …`), so a crashed orchestrator can resume or compensate.
- **Order steps to reduce compensation**: do the reversible, cheap steps first and the hard-to-undo ones (shipping, sending money out) last.
- Others can see intermediate states (an order that's "pending"), so design the UI and APIs for them. Sagas give up isolation: they're **ACD without the I**.

```java
import java.util.*;                                                           // collections

public class Saga {                                                           // an orchestrated order saga
    record Step(String name, String compensation) {}                          // forward action + its undo
    static final List<Step> steps = List.of(new Step("reserve stock", "release stock"), // cheap and reversible first
            new Step("charge card", "refund card"),                           // money
            new Step("book courier", "cancel courier"));                      // hardest to undo last

    static void run(String title, String failingStep, int refundFailures) {   // one saga instance
        System.out.println(title);                                            // heading
        Deque<Step> done = new ArrayDeque<>();                                // completed steps, most recent on top
        String state = "PENDING";                                             // saved after every step in real life
        for (Step s : steps) {                                                // forward phase
            if (s.name().equals(failingStep)) {                               // this step fails
                System.out.println("  " + s.name() + " -> FAILED, compensating");  // switch to compensation
                state = "COMPENSATING";                                       // persisted state
                while (!done.isEmpty()) {                                     // undo in reverse order
                    Step undo = done.pop();                                   // latest completed step first
                    for (int attempt = 1; ; attempt++) {                      // compensations are retried until they succeed
                        boolean fails = undo.compensation().equals("refund card") && attempt <= refundFailures; // a flaky refund API
                        if (!fails) { System.out.println("  " + undo.compensation() + " -> ok" + (attempt > 1 ? " (attempt " + attempt + ")" : "")); break; } // done
                        System.out.println("  " + undo.compensation() + " -> failed, retry (same idempotency key)"); // retry safely
                    }                                                         // end attempts
                }                                                             // end while
                System.out.println("  final state: CANCELLED");               // the order is cancelled cleanly
                return;                                                       // saga over
            }                                                                 // end if
            done.push(s);                                                     // remember for compensation
            state = s.name().toUpperCase().replace(' ', '_') + "_DONE";       // e.g. CHARGE_CARD_DONE
            System.out.println("  " + s.name() + " -> ok   (state " + state + ")"); // progress
        }                                                                     // end for
        System.out.println("  final state: CONFIRMED");                       // all steps done
    }                                                                         // end run

    public static void main(String[] args) {                                  // entry point
        run("happy path:", "", 0);                                            // everything works
        run("card declined:", "charge card", 0);                              // fail at step 2
        run("no courier, refund API flaky:", "book courier", 2);              // fail at step 3, refund fails twice first
    }                                                                         // end main
}                                                                             // end class
```
```text
happy path:
  reserve stock -> ok   (state RESERVE_STOCK_DONE)
  charge card -> ok   (state CHARGE_CARD_DONE)
  book courier -> ok   (state BOOK_COURIER_DONE)
  final state: CONFIRMED
card declined:
  reserve stock -> ok   (state RESERVE_STOCK_DONE)
  charge card -> FAILED, compensating
  release stock -> ok
  final state: CANCELLED
no courier, refund API flaky:
  reserve stock -> ok   (state RESERVE_STOCK_DONE)
  charge card -> ok   (state CHARGE_CARD_DONE)
  book courier -> FAILED, compensating
  refund card -> failed, retry (same idempotency key)
  refund card -> failed, retry (same idempotency key)
  refund card -> ok (attempt 3)
  release stock -> ok
  final state: CANCELLED
```

**Dry run: "no courier, refund API flaky"**

| Step | Action | Result | Stack of done steps | State |
|---|---|---|---|---|
| 1 | reserve stock | ok | [reserve] | RESERVE_STOCK_DONE |
| 2 | charge card | ok | [charge, reserve] | CHARGE_CARD_DONE |
| 3 | book courier | failed | [charge, reserve] | COMPENSATING |
| 4 | pop charge → refund card ×3 | failed, failed, ok | [reserve] | COMPENSATING |
| 5 | pop reserve → release stock | ok | [] | CANCELLED |

## 15. The outbox, the inbox and reconciliation
> **In one line:** write the business change and the event to publish in the same local transaction (outbox), let a relay publish the event afterwards (at least once), record handled event ids on the consumer (inbox), and run a periodic reconciliation to catch whatever slipped through.
>
> **Picture:** a shop writes each sale and a "tell the warehouse" slip into the same ledger page; a runner delivers the slips (maybe twice); the warehouse stamps each slip number it has seen; at night someone compares the ledger with the warehouse book.

**The dual-write problem.** `save(order); kafka.send(event);` has two writes and no shared transaction:
- the send fails after the commit, so the order exists and no one hears about it;
- or you send first and the commit fails, so everyone hears about an order that doesn't exist.

Day 19 (section 16) showed that even an after-commit listener loses the event if the process dies at the wrong moment.

**The outbox:** in the same transaction as the order, insert a row into `outbox`. A relay (a scheduled poller, or change data capture with Debezium reading the database log) publishes unpublished rows in order and marks them done. The relay can crash after publishing and before marking, so events can be **published twice**, and the consumer must deduplicate by event id (the **inbox**).

This part runs for real on SQLite:
```sql
-- db: empty
CREATE TABLE orders (id INTEGER PRIMARY KEY, customer TEXT, total INTEGER, status TEXT); -- the business table
CREATE TABLE outbox (id INTEGER PRIMARY KEY AUTOINCREMENT,          -- order of publishing
                     event_id TEXT UNIQUE, topic TEXT, msg_key TEXT, -- what and where to publish
                     payload TEXT, published_at TEXT);              -- NULL until the relay sends it
BEGIN;                                                              -- one local transaction...
INSERT INTO orders VALUES (101, 'alice', 500, 'PENDING');           -- ...the business change
INSERT INTO outbox(event_id, topic, msg_key, payload)               -- ...and the event, together
VALUES ('evt-1', 'orders', '101', '{"type":"OrderPlaced","orderId":101}'); -- the event row
COMMIT;                                                             -- both or neither
BEGIN;                                                              -- a second order that fails validation
INSERT INTO orders VALUES (102, 'bob', -5, 'PENDING');              -- written...
INSERT INTO outbox(event_id, topic, msg_key, payload)               -- ...with its event
VALUES ('evt-2', 'orders', '102', '{"type":"OrderPlaced","orderId":102}'); -- the event row
ROLLBACK;                                                           -- rolled back: no order and no event
SELECT id, event_id, msg_key, published_at FROM outbox              -- what the relay sees
WHERE published_at IS NULL ORDER BY id;                             -- unpublished, oldest first
UPDATE outbox SET published_at = '2026-12-04T22:40' WHERE id = 1;   -- after the broker acknowledged the send
SELECT (SELECT COUNT(*) FROM orders) AS orders,                     -- one order...
       (SELECT COUNT(*) FROM outbox WHERE published_at IS NULL) AS pending; -- ...and nothing left to publish
```
```text
id  event_id  msg_key  published_at
--  --------  -------  ------------
1   evt-1     101      NULL

orders  pending
------  -------
1       0
```

The relay and an idempotent consumer, including the crash that causes a duplicate:
```java
import java.util.*;                                                           // collections

public class OutboxRelay {                                                    // relay -> broker -> consumer with an inbox
    record Row(int id, String eventId, String payload) {}                     // an outbox row

    public static void main(String[] args) {                                  // entry point
        List<Row> outbox = new ArrayList<>(List.of(new Row(1, "evt-1", "OrderPlaced 101"), // written with their orders
                new Row(2, "evt-3", "OrderPlaced 103"), new Row(3, "evt-4", "OrderPaid 101"))); // in commit order
        Set<Integer> published = new HashSet<>();                             // rows marked as sent
        List<String> topic = new ArrayList<>();                               // what reached Kafka
        boolean crashOnce = true;                                             // the relay dies once
        for (int pass = 1; pass <= 2; pass++) {                               // relay runs every few seconds
            for (Row r : outbox) {                                            // unpublished rows, in id order
                if (published.contains(r.id())) continue;                     // already sent
                topic.add(r.eventId() + " " + r.payload());                   // send and wait for the broker's ack
                if (crashOnce && r.id() == 2) { crashOnce = false; System.out.println("pass " + pass + ": relay crashed after sending row 2, before marking it"); break; } // the bad moment
                published.add(r.id());                                        // UPDATE outbox SET published_at = now()
            }                                                                 // end rows
        }                                                                     // end passes
        System.out.println("topic now holds: " + topic);                      // evt-3 twice
        Set<String> inbox = new HashSet<>();                                  // consumer's processed_events table
        List<String> effects = new ArrayList<>();                             // what the consumer actually did
        for (String msg : topic) {                                            // consume
            String eventId = msg.split(" ")[0];                               // the dedupe key
            if (inbox.add(eventId)) effects.add(msg.substring(eventId.length() + 1)); // first time: act (same DB transaction as the inbox row)
        }                                                                     // end loop
        System.out.println("consumer acted on: " + effects);                  // each event once
    }                                                                         // end main
}                                                                             // end class
```
```text
pass 1: relay crashed after sending row 2, before marking it
topic now holds: [evt-1 OrderPlaced 101, evt-3 OrderPlaced 103, evt-3 OrderPlaced 103, evt-4 OrderPaid 101]
consumer acted on: [OrderPlaced 101, OrderPlaced 103, OrderPaid 101]
```

Outbox details that come up in interviews:
- **Publish in order per key**: one relay per partition of work, or ordered by outbox id with a single active relay (use a lock table like ShedLock, Day 19, section 13). The Kafka key is the aggregate id (`msg_key`), so the order is kept downstream.
- **Polling vs CDC**: polling is simple (a `SELECT … FOR UPDATE SKIP LOCKED LIMIT 100` loop) but adds load and latency; CDC (Debezium) tails the write-ahead log, which is fast and needs no polling, but it's extra infrastructure.
- **Clean up** published rows (delete or archive after N days), or the table grows forever.
- **Reconciliation** is the safety net: a nightly job compares orders against payments and shipments, and fixes or flags mismatches. Every money-related system has one.

## 16. Service boundaries, data ownership and the platform around services
> **In one line:** split by business capability with each service owning its data, talk through APIs and events (never another service's tables), and add the platform pieces: discovery, a gateway, central config, trace propagation and API versioning.
>
> **Picture:** stalls in a market each keep their own stock book; to know another stall's stock you ask the stall, never read its book.

**When to split (and when not):**
- Split when teams step on each other, parts need **different scaling or release speed**, or there's a clear business boundary (orders, payments, catalogue).
- **Don't split** a small team's app on day one. A modular monolith (packages with clear boundaries, Spring Modulith) gives most of the benefits without network failures. "Distributed monolith" is the worst of both: many services that must be deployed together, because they share a database or call each other synchronously in long chains.

**Data ownership:**
- **Database per service** (or at least a schema per service with no cross-access). The orders service never joins the payments tables.
- Need another service's data? **Ask its API**, or **keep a local read copy** updated from its events (eventually consistent, but no runtime dependency).
- Queries across services (a dashboard with orders, payments and shipping) use API composition or a separate read model (CQRS) fed by events.

**Platform pieces:**

| Need | Typical answer |
|---|---|
| Find instances of a service | Kubernetes Services/DNS (most common today), or Eureka/Consul with client-side load balancing |
| One entry point, auth, rate limits, routing | API gateway (Spring Cloud Gateway, Kong, a cloud gateway) |
| Shared configuration and secrets | Kubernetes ConfigMaps/Secrets, Spring Cloud Config, Vault |
| Follow one request across services | trace context propagation (W3C `traceparent` header) with Micrometer Tracing + OpenTelemetry (Day 18) |
| Correlate logs | trace id in every log line (Day 18) |
| Contract between services | OpenAPI for HTTP, a schema registry (Avro/Protobuf/JSON Schema) for Kafka, consumer-driven contract tests |
| Change an API safely | additive changes only; version (`/v2`, a header) for breaking ones; keep the old version until callers move |

**Event design:**
- Events are **facts in the past tense** (`OrderPlaced`), carry an **event id**, the **aggregate id** (also the key), a **timestamp** and a **schema version**.
- **Thin events** (just ids) force consumers to call back. **Fat events** (enough data to act) decouple them but expose more of the model.
- Evolve schemas compatibly: add optional fields, don't rename or remove; a schema registry can enforce this.

## 17. Common mistakes
> **In one line:** most microservice outages come from a missing timeout, an unsafe retry, a shared database or a consumer that can't handle duplicates.
>
> **Picture:** the market's incident book, with the same handful of causes on every page.

| Mistake | What happens | Fix |
|---|---|---|
| No timeout on an HTTP client | threads wait forever when a dependency hangs; your service goes down too | connect + read timeouts on every client; deadlines through the chain |
| Inner timeout longer than outer | the caller gives up, the inner work continues and is wasted (or charges twice) | shrink timeouts inward; propagate a deadline |
| Retrying POSTs without an idempotency key | duplicate orders and charges | idempotency keys, stored atomically |
| Retries at every layer | 27× or 81× load on a struggling service | retry at one layer, with backoff + jitter + a cap |
| Retrying 4xx | the same failure again, plus load | retry only transient errors |
| No circuit breaker or bulkhead | one slow dependency takes all threads | breaker + per-dependency concurrency limit |
| A fallback that lies | "payment OK" when it wasn't | fall back only where a default is truthful; else fail clearly |
| Services sharing one database | hidden coupling; a schema change breaks other teams | database per service; APIs and events |
| `save()` then `kafka.send()` | lost or phantom events | transactional outbox |
| Non-idempotent consumer | duplicate emails or charges after a rebalance | dedupe by event id (inbox) or idempotent writes |
| No key, or the wrong key, on events | events for one order processed out of order | key by the aggregate id |
| Adding partitions to a keyed topic casually | keys move; ordering breaks during the change | size partitions up front; migrate deliberately |
| Default error handler with no DLT | a poison message is retried 10 times, then only logged (lost) | `DefaultErrorHandler` + `DeadLetterPublishingRecoverer` + alerts |
| Long blocking retries in a listener | lag grows; consumer kicked out after `max.poll.interval.ms` | short blocking retries; `@RetryableTopic` for long waits |
| Listener concurrency above the partition count | idle threads, no speed-up | concurrency ≤ partitions; more partitions if needed |
| Synchronous call chains 5 services deep | latency adds up, availability multiplies down (0.99⁵ ≈ 0.95) | fewer hops, async events, local read copies |

## 18. Every-corner checklist
> **In one line:** go through these before a service calls another service or joins a Kafka pipeline in production.
>
> **Picture:** the market inspector's clipboard: every stall checked for the same few hazards.

- [ ] Every outgoing HTTP client has a **connect timeout and a response timeout** (`spring.http.clients.*`, or per group `spring.http.serviceclient.<group>.*`), sized from the dependency's real latency.
- [ ] Timeouts shrink inward; a deadline or remaining budget is **propagated** and checked before expensive work.
- [ ] Retries: only transient errors, only idempotent operations (or with an **idempotency key**), backoff + jitter + a cap, **at one layer**, and the total fits in the deadline.
- [ ] Each remote dependency has a **circuit breaker** with tuned window and minimum calls (not the 100-call defaults for low traffic), counting timeouts and 5xx, not 4xx.
- [ ] Each remote dependency has a **concurrency limit / bulkhead** (`@ConcurrencyLimit`, a semaphore, a bounded pool), so one slow dependency can't take every thread.
- [ ] Fallbacks are **truthful** (cached data, a default, or a clear 503), and breaker state and fallback counts are metrics with alerts.
- [ ] Non-idempotent endpoints accept an **`Idempotency-Key`**, claimed atomically (unique key), with the request fingerprint stored to catch reuse.
- [ ] Each service **owns its data**; nothing reads another service's tables.
- [ ] Topics: partition count chosen for the target parallelism with headroom; **replication 3**, `acks=all`; keys = aggregate id; retention set deliberately.
- [ ] Producers: idempotence on (the default); events have an **event id, aggregate id, timestamp and schema version**; schemas evolve compatibly.
- [ ] State changes that must be announced go through a **transactional outbox** (polling or CDC), and published rows are cleaned up.
- [ ] Consumers are **idempotent** (inbox table or idempotent writes); the duplicates from rebalances and relay crashes are harmless.
- [ ] Listener error handling: `DefaultErrorHandler` with a **short** back-off, a **`DeadLetterPublishingRecoverer`**, not-retryable exceptions classified, `ErrorHandlingDeserializer` for bad bytes, and a DLT with as many partitions as the source.
- [ ] DLT traffic alerts someone, and there's a tested **replay** procedure.
- [ ] Listener `concurrency` ≤ partitions; processing per poll stays well under `max.poll.interval.ms`; **consumer lag** is on a dashboard with alerts.
- [ ] Multi-service business flows are **sagas** with persisted state, idempotent and retried compensations, and a **reconciliation** job.
- [ ] Trace context (`traceparent`) flows through HTTP **and** Kafka headers; logs carry the trace id.
- [ ] Tests: client timeouts against a slow stub (a local HTTP server or WireMock), contract tests, `@EmbeddedKafka` or Testcontainers Kafka for listeners, including the duplicate-delivery and poison-message paths.

## 19. Interview questions with answers
> **In one line:** interviewers want to hear the failure modes (timeouts, duplicates, ordering, partial failure) and the patterns that handle them, with numbers.
>
> **Picture:** a market-runner's exam: not "can you carry a parcel" but "what do you do when the stall is closed, the parcel is lost, or it arrives twice".

1. **Monolith vs microservices: when would you split?** When teams block each other, parts need different scaling or release cadence, or there's a clear business boundary. The costs: network failures, eventual consistency, operational load. A modular monolith is often the right first step. Avoid a distributed monolith (shared database, lock-step deploys).
2. **Connect timeout vs read timeout?** Connect: the longest wait to establish the TCP connection (matters when packets are dropped). Read/response: the longest wait for the answer after sending. Set both on every client. In Boot 4: `spring.http.clients.connect-timeout`, `read-timeout`, or per service group.
3. **Why propagate deadlines?** With fixed per-hop timeouts, inner calls keep working after the outer caller has given up, which wastes capacity and can cause side effects nobody sees. With a deadline, each hop uses `min(default, remaining − margin)` and fails fast when too little is left.
4. **When is it safe to retry?** Transient errors (timeouts, connection resets, 502/503/504, 429 after `Retry-After`) on idempotent operations, or on non-idempotent ones that carry an idempotency key. Use exponential backoff with jitter, a cap on attempts and total time, and retry at one layer only (layers multiply: 3 × 3 × 3 = 27).
5. **What does Spring Framework 7's `@Retryable` do by default?** With `@EnableResilientMethods`, it retries any exception up to `maxRetries = 3` (4 attempts) with a 1 s delay. `includes`/`excludes` also match nested causes, and there are `multiplier`, `maxDelay` and `jitter`. The retry advice wraps `@Transactional`, so each attempt gets a new transaction. `RetryTemplate` is the programmatic form.
6. **Explain the circuit breaker states.** CLOSED counts results in a sliding window. When enough calls have been seen (`minimumNumberOfCalls`) and the failure or slow-call rate passes the threshold, it goes OPEN and rejects calls at once. After `waitDurationInOpenState` it goes HALF_OPEN and allows a few trial calls; their failure rate decides CLOSED or OPEN again. Resilience4j's defaults: 50%, window 100, minimum 100, 60 s, 10 trial calls.
7. **What is a bulkhead and how is it different from a circuit breaker?** A bulkhead caps concurrent calls to one dependency (semaphore or own pool), so a slow dependency can't use up all threads. A breaker stops calls after failures. They work together: the bulkhead limits damage while the breaker is still learning.
8. **How do idempotency keys work?** The client creates a key per logical operation and sends it on every retry. The server claims it atomically (a unique key), does the work, and stores the response; repeats get the stored response. The same key with a different body gets 422. Keys expire after a retention period.
9. **How does Kafka decide the partition?** With a key: `toPositive(murmur2(keyBytes)) % numPartitions`, so the same key goes to the same partition, in order. Without a key: the sticky partitioner spreads batches across partitions. Adding partitions changes the mapping for most keys.
10. **What's a consumer group?** Consumers with the same `group.id` share a topic's partitions: each partition goes to exactly one member, and extra members sit idle. Different groups each receive every message. Committed offsets are stored per group and partition in `__consumer_offsets`; lag = log end − committed.
11. **At-most-once vs at-least-once vs exactly-once?** Commit before processing loses messages on a crash (at-most-once); commit after duplicates them (at-least-once, the normal choice). Kafka transactions give exactly-once for Kafka-to-Kafka processing. For external side effects you make consumers idempotent ("effectively once").
12. **What does Spring Kafka do when a listener throws?** The `DefaultErrorHandler` seeks back and retries per its `BackOff` (default `FixedBackOff(0, 9)`: 10 attempts, no wait), then calls the recoverer (the default logs and skips). With `DeadLetterPublishingRecoverer`, the record goes to `<topic>-dlt` on the same partition, with exception headers. Fatal exceptions such as `DeserializationException` skip retries. The partition is blocked during retries.
13. **Why is `save(order); kafka.send(event)` wrong, and what's the fix?** Two writes without a shared transaction: you get lost events (send fails after commit) or phantom events (send before a failed commit). The fix is the transactional outbox: write the event row in the same transaction, have a relay publish it at least once, and dedupe in consumers.
14. **What's a saga? Orchestration vs choreography?** A business transaction made of local transactions with compensating actions, run in reverse on failure. Orchestration has one coordinator with a persisted state machine; choreography has services reacting to each other's events. Compensations must be idempotent and retried, and there's no isolation, so intermediate states are visible.
15. **How do you keep events for one order in order across the whole pipeline?** Key by order id (one partition); the outbox relay publishes in commit order for each key; listener concurrency stays per partition; and if an event goes to the DLT, later events for that key must be handled with care (park them, or check versions).

## 20. Scenario-based questions
> **In one line:** real incidents in distributed systems, from the symptom on the dashboard to the root cause and the fix.
>
> **Picture:** the market's incident book: what the customers saw, what the runners found, and what changed afterwards.

1. **The checkout page hangs for 60+ seconds, and then the whole orders service stops answering, even health checks.** Clue: thread dumps show all Tomcat threads in `SocketInputStream.read` on calls to the shipping-quote service, which has a network problem; the HTTP client has no read timeout. Fix: connect/read timeouts (`spring.http.serviceclient.shipping.read-timeout: 800ms`), a bulkhead (`@ConcurrencyLimit`) and a circuit breaker with a "shipping quoted later" fallback. Prevent: a test with a slow local stub, and an alert on the busy-thread count.
2. **Customers were charged twice during a payment-provider slowdown.** Clue: orders retried `POST /charges` after 2 s timeouts, and the provider's logs show both requests succeeded. Fix: send an `Idempotency-Key` per checkout (reused on every retry); payments claims it atomically and replays the stored result. Refund the duplicates. Prevent: never retry a non-idempotent call without a key.
3. **A short inventory blip turned into a 30-minute outage.** Clue: inventory recovered after 20 s, but request volume to it went up 27× and it kept falling over. Gateway, orders and the inventory client each retry 3 times, with no backoff or jitter. Fix: retry only in the inventory client, with exponential backoff, jitter and a cap; add a circuit breaker so callers back off while it recovers. Prevent: a retry budget per request in the design review.
4. **The circuit breaker never opens, even though recommendations fail 80% of the time.** Clue: recommendations get 20 calls a minute; the breaker uses the defaults, `minimumNumberOfCalls = 100` with a COUNT_BASED window of 100. It needs 5 minutes of traffic before deciding, and a deploy resets it. Fix: `minimum-number-of-calls: 10`, `sliding-window-size: 20` (or a TIME_BASED window); record timeouts as failures. Prevent: tune per dependency, and watch breaker metrics.
5. **The product page shows "No recommendations" for everyone, but the recommendations service is healthy.** Clue: the breaker opened during a short incident and keeps reopening, because HALF_OPEN trials hit a cold cache and time out; the fallback hides it, so nobody was alerted. Fix: alert on breaker state and fallback rate, warm up the dependency, and give trial calls a realistic slow-call threshold. Prevent: a fallback must never hide a problem from dashboards.
6. **Order events for one order are processed out of order: "shipped" before "paid".** Clue: the producer sends `kafka.send("orders", event)` with no key, so events are spread over partitions. Fix: key by `orderId`, so all of an order's events go to one partition in sequence; make consumers check a version or state transition. Prevent: a review checklist item: "what is the key, and why?"
7. **After raising listener concurrency from 6 to 12, throughput didn't change.** Clue: the topic has 6 partitions; 6 consumer threads show no assigned partitions. Fix: increase partitions (aware that keys will move, see section 10) or make per-record processing faster (batching, async I/O). Prevent: plan the partition count for target parallelism up front.
8. **Customers get duplicate "order shipped" emails, always around deployments.** Clue: rebalances during the rolling restart; the email consumer commits per batch, so records processed but not committed are delivered again to the new owner. Fix: make the consumer idempotent (a `sent_emails(event_id PRIMARY KEY)` row in the same transaction as the send record, or an email provider idempotency key). Prevent: test with a forced duplicate delivery.
9. **Consumer lag on one partition grows for hours while the others are at zero.** Clue: one record in that partition fails forever (`NullPointerException` from a missing field), and a custom error handler retries with a long back-off, so the partition is blocked. Fix: `DefaultErrorHandler` with a short `FixedBackOff`, a `DeadLetterPublishingRecoverer`, and the NPE-causing data repaired and replayed from the DLT. Prevent: alert on per-partition lag and on DLT traffic.
10. **A consumer keeps "rejoining the group" every few minutes and processes the same batch again and again.** Clue: logs show `CommitFailedException`, and the member was removed because the time between polls exceeded `max.poll.interval.ms` (300 s); each batch of 500 records calls a slow API. Fix: lower `max.poll.records`, speed up processing, or hand slow work to a separate flow; make processing idempotent. Prevent: measure the time per poll and alert well below the limit.
11. **Some new orders never reach the warehouse, and the database shows them as placed.** Clue: `orderRepository.save(o); kafkaTemplate.send(...)` in the service; the broker was briefly unavailable and the send failed after the commit; there's no retry or record of it. Fix: a transactional outbox with a relay; replay the missed orders from a reconciliation query. Prevent: no direct "save then send" for events that matter.
12. **The warehouse shipped an order whose payment was later declined.** Clue: choreography; the warehouse reacts to `OrderPlaced` instead of `OrderPaid`, and there's no compensation for shipping. Fix: ship only on `PaymentCompleted` (or move to an orchestrated saga with state `PAID → SHIP`), and define compensations (cancel shipment, restock). Prevent: draw the saga's state machine and failure paths before building it.
13. **A refund compensation failed and the customer was never refunded.** Clue: the saga's compensation called the refund API once, got a timeout, logged an error and marked the saga "CANCELLED". Fix: compensations are retried until they succeed (with an idempotency key), the saga state is persisted (`REFUND_PENDING`), and a human is paged after N attempts. Run reconciliation of charges against orders. Prevent: test every compensation's failure path.
14. **After a second producer was written in another language, some customers' events started arriving out of order.** Clue: a second producer, written in a non-Java client, now publishes to the same topic with a different default partitioner hash, so the same customer key lands in different partitions depending on which producer sent it. Fix: configure the non-Java producer to use murmur2-compatible partitioning (or route all writes through one service). Prevent: document the partitioner contract for shared topics.

## 21. Practice tasks
> **In one line:** the practice set turns today's mechanisms into ten verified Java exercises; the extensions grow today's simulations.
>
> **Picture:** fire drills for the market: practise the blocked runner, the jammed letter and the double delivery before they happen for real.

The [Day 20 practice set](day-20-practice-problems.md) has 10 problems with tested solutions; each was checked against an independent Python version on random inputs.

Extensions you can run with only the JDK:
1. Extend section 4's two services: add a deadline header (`X-Deadline-Ms`) that orders reads and uses to set the timeout of its inventory call, and have inventory refuse work when the deadline has passed.
2. Give section 7's breaker a TIME_BASED window (failures in the last N seconds) and a slow-call threshold, and test it with a script of call times and durations.
3. Put section 9's idempotency store in front of section 4's inventory service as a real HTTP endpoint, and send duplicate `POST`s from several threads.
4. Turn section 11's assignment into a sticky assignor: on rebalance, keep as many partitions as possible where they were, and count how many moved compared with the range assignor.
5. Combine sections 13, 14 and 15: an outbox relay feeding a saga orchestrator whose steps are listeners with a DLT, and prove that every order ends CONFIRMED or CANCELLED even with injected crashes and poison messages.

## 22. Quick revision
> **In one line:** every remote call needs a timeout, a retry policy, a breaker and a bulkhead; every message can arrive twice, late or not at all unless you design for it.
>
> **Picture:** the market's survival card: time limits, careful redialling, fuses, compartments, ticket stubs and a night-time stock check.

- **Calls:** HTTP service interfaces (`@HttpExchange`, `@ImportHttpServices(group=…)`); timeouts via `spring.http.clients.*` and `spring.http.serviceclient.<group>.*`; the callee keeps working after you time out.
- **Deadlines:** timeout = min(default, remaining − margin); fail fast when the budget is gone; inner < outer.
- **Retries:** transient + idempotent only; backoff × multiplier, capped, with jitter; one layer (3ⁿ amplification); `@Retryable` = any exception, 3 retries, 1 s, outside `@Transactional`.
- **Circuit breaker:** CLOSED → OPEN at rate ≥ threshold after minimum calls → HALF_OPEN after the wait → trials decide. Resilience4j defaults 50% / 100 / 100 / 60 s / 10 trial calls.
- **Bulkhead:** per-dependency concurrency cap (`@ConcurrencyLimit`, semaphore, bounded pool).
- **Idempotency key:** atomic claim, stored response, 422 on reuse with a different body, expiry.
- **Kafka:** partition = `toPositive(murmur2(key)) % n`; order only within a partition; adding partitions moves keys; a group shares partitions (≤ 1 consumer per partition); commit = next offset; lag = end − committed.
- **Delivery:** commit after processing = at-least-once; Spring's default `AckMode.BATCH` replays up to a batch; idempotent consumers; Kafka transactions only for Kafka → Kafka.
- **Errors:** `DefaultErrorHandler` default `FixedBackOff(0, 9)` = 10 attempts then log; `DeadLetterPublishingRecoverer` → `<topic>-dlt`, same partition; fatal exceptions not retried; retries block the partition; `ErrorHandlingDeserializer`.
- **Consistency:** outbox (same transaction, relay, at least once) + inbox (dedupe) + reconciliation; sagas with reverse-order, idempotent, retried compensations; no isolation.

---

**Next:** [Day 20 practice problems](day-20-practice-problems.md), then [Day 21: Docker and deployment](day-21-docker-deploy.md): images and layers, Dockerfiles for Spring Boot, buildpacks, configuration and secrets, health probes, graceful shutdown, and rolling deployments.

## 23. Audit additions (5 Dec 2026): corners, internals and dry runs
> **In one line:** Day 20's numbers matched the references (Spring Framework 7 `@Retryable`: any exception, `maxRetries = 3`, 1 s, retry outside `@Transactional`; Resilience4j 50% / 100 / 100 / 60 s / 10; `DefaultErrorHandler` `FixedBackOff(0, 9)`); the audit adds Kafka corners and runs Kafka's own key-to-partition hash.
>
> **Picture:** a post office that sorts letters into pigeonholes by a fixed formula on the address: the same address always lands in the same hole, until someone adds more holes and the formula's answers change.

**More corners:**
- **Keyed records go to `murmur2(keyBytes) & 0x7fffffff % partitions`** (Kafka's built-in partitioner), so all events for one key keep their order on one partition. Records without a key are spread by the sticky/uniform partitioner (Kafka 3.3+ uses a uniform sticky approach that fills a batch per partition).
- **Adding partitions changes the mapping** for most keys, so per-key ordering breaks across the change: old events for order 42 are on partition 1, new ones on partition 7. Create topics with enough partitions up front.
- **`auto.offset.reset`** applies only when the group has no committed offset (or it expired after `offsets.retention.minutes`, 7 days by default); it is `latest` by default in the Java consumer.
- **`max.poll.interval.ms` (5 minutes by default)**: if processing one `poll()` batch takes longer, the consumer is kicked out of the group and its partitions are rebalanced; lower `max.poll.records` (500 by default) or speed up processing.
- **Idempotent producer** is on by default since Kafka 3.0 (`enable.idempotence=true`, `acks=all`), which stops duplicates from producer retries, but not duplicates from a consumer that processes and then crashes before committing; consumers still need idempotent handling.
- **Exactly-once across Kafka and a database** isn't possible with Kafka transactions alone; use the transactional outbox (write the event row in the same DB transaction) plus idempotent consumers.
- **Timeouts compose:** a retry with 3 retries × 2 s timeout plus backoff can exceed the caller's deadline; budget the whole chain (section 5's deadline idea), not each call.

**Internals, run on JDK 21:** Kafka's `murmur2` exactly as in its `Utils` class (the program checks itself against two values from Kafka's own unit tests), then the partitions for five order ids with 6 and with 12 partitions.

```java
import java.nio.charset.StandardCharsets;                                       // UTF-8 bytes, as Kafka's StringSerializer uses

public class KafkaPartitions {                                                  // which partition does a key go to?
    static int murmur2(byte[] data) {                                           // port of org.apache.kafka.common.utils.Utils.murmur2
        int length = data.length, seed = 0x9747b28c, m = 0x5bd1e995, r = 24;    // constants from the Kafka source
        int h = seed ^ length;                                                  // initial hash
        for (int i = 0; i < length / 4; i++) {                                  // four bytes at a time
            int i4 = i * 4;                                                     // offset of this block
            int k = (data[i4] & 0xff) + ((data[i4 + 1] & 0xff) << 8) + ((data[i4 + 2] & 0xff) << 16) + ((data[i4 + 3] & 0xff) << 24); // little-endian int
            k *= m; k ^= k >>> r; k *= m;                                       // mix the block
            h *= m; h ^= k;                                                     // fold into the hash
        }
        int tail = length & ~3;                                                 // start of the last 0-3 bytes
        switch (length % 4) {                                                   // the remaining bytes (fall-through is intended)
            case 3: h ^= (data[tail + 2] & 0xff) << 16;                         // third leftover byte
            case 2: h ^= (data[tail + 1] & 0xff) << 8;                          // second leftover byte
            case 1: h ^= data[tail] & 0xff; h *= m;                             // first leftover byte, then mix
        }
        h ^= h >>> 13; h *= m; h ^= h >>> 15;                                   // final avalanche
        return h;                                                               // signed 32-bit result
    }
    static int partition(String key, int partitions) {                          // the default partitioner for keyed records
        return (murmur2(key.getBytes(StandardCharsets.UTF_8)) & 0x7fffffff) % partitions; // toPositive, then modulo
    }
    public static void main(String[] args) {                                    // entry point
        System.out.println("self-check vs Kafka's UtilsTest: " + (murmur2("21".getBytes(StandardCharsets.UTF_8)) == -973932308) // known value 1
            + ", " + (murmur2("foobar".getBytes(StandardCharsets.UTF_8)) == -790332482)); // known value 2
        System.out.println("== DR1");                                           // marker for the dry-run table
        System.out.println("| Key | murmur2 | Partition of 6 | Partition of 12 | Moved? |"); // header
        System.out.println("|---|---|---|---|---|");                           // separator
        int moved = 0;                                                          // keys whose partition changes
        for (String key : new String[]{"order-41", "order-42", "order-43", "order-44", "order-45"}) { // five keys
            int p6 = partition(key, 6), p12 = partition(key, 12);               // before and after adding partitions
            if (p6 != p12) moved++;                                             // count changes
            System.out.println("| " + key + " | " + murmur2(key.getBytes(StandardCharsets.UTF_8)) + " | " + p6 + " | " + p12 + " | " + (p6 == p12 ? "no" : "yes") + " |"); // one row
        }
        System.out.println("keys that moved: " + moved + " of 5");              // ordering breaks for these
    }
}
```

```text
self-check vs Kafka's UtilsTest: true, true
== DR1
| Key | murmur2 | Partition of 6 | Partition of 12 | Moved? |
|---|---|---|---|---|
| order-41 | 681667196 | 2 | 8 | yes |
| order-42 | 501153024 | 0 | 0 | no |
| order-43 | -94367734 | 4 | 10 | yes |
| order-44 | 1433489828 | 2 | 8 | yes |
| order-45 | 579588671 | 5 | 11 | yes |
keys that moved: 4 of 5
```

**Dry run 7: five order keys before and after growing a topic from 6 to 12 partitions** (copied from the output above)

| Key | murmur2 | Partition of 6 | Partition of 12 | Moved? |
|---|---|---|---|---|
| order-41 | 681667196 | 2 | 8 | yes |
| order-42 | 501153024 | 0 | 0 | no |
| order-43 | -94367734 | 4 | 10 | yes |
| order-44 | 1433489828 | 2 | 8 | yes |
| order-45 | 579588671 | 5 | 11 | yes |

Reading it: the hash never changes, but the modulo does. Going from 6 to 12 partitions, a key stays only if `hash % 12` happens to equal `hash % 6` (about half of the keys); the others move, so a consumer can process a new event for an order before an older one still waiting on the old partition. Plan partition counts for peak throughput (partitions also cap consumer parallelism) and avoid changing them for keyed topics.

**More scenarios:**
15. **After the ops team doubled a topic's partitions, some orders were shipped before they were paid.** The `paid` and `shipped` events for those orders moved to different partitions and were consumed out of order. Restore ordering by reprocessing through a new topic with the final partition count, and make consumers check state transitions (ignore `shipped` before `paid`, or park it).
16. **A consumer group re-reads a week-old topic from the start after a long holiday freeze.** Its committed offsets expired (`offsets.retention.minutes`, 7 days by default) and `auto.offset.reset=earliest` applied. Keep consumers running (even idle), raise the retention, or set the reset policy deliberately.
