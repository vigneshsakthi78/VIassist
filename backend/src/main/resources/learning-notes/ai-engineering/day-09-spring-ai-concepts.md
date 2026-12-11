# AI Engineering Day 9: Spring AI Concepts

**Goal:** understand how Spring AI wraps everything from Days 4–8 in familiar Spring style: the `ChatClient` fluent API, advisors that wrap each call like servlet filters, chat memory, the `VectorStore` abstraction, retrieval advisors and structured output. Real Spring AI code is shown and marked `// not run` (it needs the Spring AI libraries and an API key); next to it, a small pure-JDK 21 simulation of the same idea runs with no libraries and no network, so you can see exactly what the framework does for you.

**Facts used today (from the official Spring AI reference docs, read without saving; stable version 2.1.0 at the time of reading):**
- **ChatClient:** "offers a fluent API for communicating with an AI Model", synchronous and streaming. Spring Boot auto-configures a prototype `ChatClient.Builder`. `call()` "does not actually trigger the AI model execution"; the call happens on `content()`, `chatResponse()` or `responseEntity()`. `entity(Class)` maps the reply to a Java type. Streaming needs the reactive stack (WebFlux).
- **Advisors:** ordered by `getOrder()`; "lower values are executed first"; the chain "operates as a stack: the first advisor in the chain is the first to process the request. It is also the last to process the response." `SimpleLoggerAdvisor` logs requests and responses (beware of sensitive data). A `ToolCallingAdvisor` is auto-registered at `Ordered.HIGHEST_PRECEDENCE + 300`.
- **Chat memory:** the model API is stateless, so history must be sent each time. `MemoryAdvisor.CONVERSATION_ID` must be passed on every call (no default). `MessageWindowChatMemory` keeps a default window of 20 messages, always preserves system messages and evicts whole turns.
- **VectorStore:** `add`, `delete` (by ids or filter expression) and `similaritySearch(SearchRequest)`. `SearchRequest` defaults: topK = 4, similarity threshold 0.0 ("accept all"), optional portable filter expression such as `type == 'Spring'`.
- **RAG advisors:** `QuestionAnswerAdvisor` searches the vector store and adds results to the prompt (example: threshold 0.8, topK 6; filter at runtime via the `FILTER_EXPRESSION` parameter). `RetrievalAugmentationAdvisor` by default "does not allow the retrieved context to be empty" and then instructs the model not to answer; `allowEmptyContext(true)` changes that.

## 1. The Spring AI map
> **In one line:** Spring AI gives portable interfaces (`ChatModel`, `EmbeddingModel`, `VectorStore`) with one implementation per provider, plus a high-level `ChatClient` whose behaviour you extend with advisors, just as Spring Data gives one repository API over many databases.
>
> **Picture:** a universal travel adaptor: your appliance (your code) has one plug, and the adaptor (Spring AI) fits each country's socket (OpenAI, Anthropic, Ollama, Azure…).

| Piece | What it is | Day it maps to |
|---|---|---|
| `ChatModel` | Low-level interface: send a `Prompt`, get a `ChatResponse` | Day 4 (the HTTP call) |
| `ChatClient` | Fluent, high-level API built on a `ChatModel` | Day 4 |
| `Prompt`, messages | System, user, assistant and tool messages plus options | Day 3 |
| `ChatOptions` | Model name, temperature, max tokens; portable or provider-specific | Day 2 |
| Advisor | Interceptor around each call: memory, RAG, logging, safety | Today |
| `ChatMemory` | Stores conversation history per conversation id | Day 4 (stateless API) |
| `EmbeddingModel` | Text → vector | Day 5 |
| `VectorStore`, `Document` | Store and search chunks with metadata | Day 6 |
| `QuestionAnswerAdvisor`, `RetrievalAugmentationAdvisor` | Ready-made RAG | Days 7–8 |
| Tools (`@Tool`) | Methods the model may ask to call | Day 10 |
| ETL pipeline (readers, `TokenTextSplitter`, writers) | Ingestion: read, split, store | Day 7 |

You add a starter (for example the OpenAI or Ollama model starter and a vector store starter such as PGvector), set properties, and inject beans. Changing provider is mostly configuration, though provider-specific options and behaviour still differ, so re-run your evaluation set (Day 8) when switching.

## 2. ChatClient: the fluent API
> **In one line:** build a `ChatClient` once from the auto-configured builder (with default system text and options), then per request chain `.prompt().user(...).call().content()`; the network call happens only at the final method.
>
> **Picture:** filling in an order form line by line; nothing is cooked until you hand it to the kitchen at `content()`.

The real thing (needs Spring Boot, a model starter and an API key):

```java
// not run: needs Spring AI on the classpath and a model API key
@RestController                                                                 // a normal Spring MVC controller
class SupportController {                                                       // answers support questions
    private final ChatClient chatClient;                                        // thread-safe, build once

    SupportController(ChatClient.Builder builder) {                             // Boot injects a prototype builder
        this.chatClient = builder                                               // start from the auto-configured model
            .defaultSystem("You are a polite support assistant for Acme. Answer in at most 3 sentences.") // system text for every call
            .build();                                                           // immutable client
    }                                                                           // end constructor

    @GetMapping("/ask")                                                         // GET /ask?q=...
    String ask(@RequestParam String q) {                                        // the user's question
        return chatClient.prompt()                                              // start a request
            .user(q)                                                            // the user message
            .call()                                                             // choose synchronous (nothing sent yet)
            .content();                                                         // now the model is called; returns the text
    }                                                                           // end ask
}                                                                               // end class
```

A pure-Java simulation of the same shape, with a fake model, shows the laziness and what reaches the model:

```java
import java.util.*;                                                             // lists
import java.util.function.Function;                                             // the fake model

public class MiniChatClient {                                                   // the ChatClient shape without Spring
    record Message(String role, String text) {}                                 // system or user

    static class Builder {                                                      // like ChatClient.Builder
        String system = ""; Function<List<Message>, String> model;              // defaults
        Builder defaultSystem(String s) { system = s; return this; }            // fluent setter
        Builder model(Function<List<Message>, String> m) { model = m; return this; } // the provider
        MiniChatClient build() { return new MiniChatClient(system, model); }    // immutable client
    }                                                                           // end Builder

    final String system; final Function<List<Message>, String> model; int calls = 0; // configuration and a call counter
    MiniChatClient(String s, Function<List<Message>, String> m) { system = s; model = m; } // constructor

    class Request {                                                             // like ChatClientRequestSpec
        String user = "";                                                       // the user text
        Request user(String u) { user = u; return this; }                       // set it
        Request call() { return this; }                                         // only selects synchronous mode
        String content() {                                                      // the model is called here
            calls++;                                                            // count real calls
            return model.apply(List.of(new Message("system", system), new Message("user", user))); // send both messages
        }                                                                       // end content
    }                                                                           // end Request

    Request prompt() { return new Request(); }                                  // start a request

    public static void main(String[] args) {                                    // build once, use twice
        MiniChatClient client = new Builder().defaultSystem("Answer in one sentence.") // default system text
            .model(msgs -> "(model saw " + msgs.size() + " messages; user said: " + msgs.get(1).text() + ")") // fake model echoes
            .build();                                                           // the client
        Request r = client.prompt().user("Where is my order?").call();          // nothing sent yet
        System.out.println("calls after call(): " + client.calls);              // still 0
        System.out.println(r.content());                                        // now it runs
        System.out.println("calls after content(): " + client.calls);           // 1
    }                                                                           // end main
}                                                                               // end class
```

```text
calls after call(): 0
(model saw 2 messages; user said: Where is my order?)
calls after content(): 1
```

| Return method | What you get | Use when |
|---|---|---|
| `content()` | The reply text | Simple answers |
| `chatResponse()` | Full response: generations, token usage, finish reason | Logging cost, checking truncation |
| `entity(Type.class)` | The reply converted to a Java object | Structured output (section 7) |
| `responseEntity(...)` | Both the response and the entity | Need usage metadata and the object |
| `stream().content()` | A `Flux<String>` of text pieces | Chat UIs (needs WebFlux) |

## 3. Advisors: filters around every call
> **In one line:** an advisor wraps the model call: it can change the request on the way in, call the next advisor, and inspect or change the response on the way out; lower `getOrder()` runs first on the request and last on the response, like a stack.
>
> **Picture:** Russian dolls: the outermost doll is opened first and closed last.

```java
// not run: needs Spring AI, a ChatMemory bean and a VectorStore bean
ChatClient client = builder                                                     // from the auto-configured builder
    .defaultAdvisors(                                                           // applied to every request
        MessageChatMemoryAdvisor.builder(chatMemory).build(),                   // adds conversation history
        QuestionAnswerAdvisor.builder(vectorStore).build(),                     // adds retrieved documents
        new SimpleLoggerAdvisor())                                              // logs request and response (DEBUG)
    .build();                                                                   // the client
String answer = client.prompt()                                                 // one request
    .user(question)                                                             // the question
    .advisors(a -> a.param(MemoryAdvisor.CONVERSATION_ID, conversationId))      // required by memory advisors
    .call()                                                                     // synchronous
    .content();                                                                 // run the chain
```

The simulation builds a chain from three advisors with order values and shows the stack behaviour:

```java
import java.util.*;                                                             // lists
import java.util.function.UnaryOperator;                                        // the model at the end

public class AdvisorChain {                                                     // lower order first in, last out
    interface Advisor { int order(); String name(); String advise(String req, Chain next); } // like CallAdvisor

    static class Chain {                                                        // like CallAdvisorChain
        final List<Advisor> list; final UnaryOperator<String> model; int pos = 0; // sorted advisors and the model
        Chain(List<Advisor> l, UnaryOperator<String> m) { list = l; model = m; } // constructor
        String next(String req) { return pos < list.size() ? list.get(pos++).advise(req, this) : model.apply(req); } // next advisor or the model
    }                                                                           // end Chain

    static Advisor make(String name, int order, String addToRequest) {          // an advisor that tags the request and logs
        return new Advisor() {                                                  // anonymous implementation
            public int order() { return order; }                                // position in the chain
            public String name() { return name; }                               // label
            public String advise(String req, Chain next) {                      // around the call
                System.out.println("  in  " + name + " (order " + order + ")"); // request side
                String res = next.next(req + addToRequest);                     // change the request, call the rest
                System.out.println("  out " + name);                            // response side
                return res;                                                     // could change the response here
            }                                                                   // end advise
        };                                                                      // end advisor
    }                                                                           // end make

    public static void main(String[] args) {                                    // registered out of order on purpose
        List<Advisor> advisors = new ArrayList<>(List.of(                       // the chain members
            make("Logger", 1000, ""),                                           // late: sees the final request
            make("Memory", -100, " +history"),                                  // early: adds history first
            make("RAG", 0, " +docs")));                                         // middle: retrieves with history present
        advisors.sort(Comparator.comparingInt(Advisor::order));                 // lower order first
        String res = new Chain(advisors, req -> "answer to [" + req + "]").next("question"); // run it
        System.out.println(res);                                                // the final response
    }                                                                           // end main
}                                                                               // end class
```

```text
  in  Memory (order -100)
  in  RAG (order 0)
  in  Logger (order 1000)
  out Logger
  out RAG
  out Memory
answer to [question +history +docs]
```

**Dry run: order values −100, 0, 1000**

| Step | Who | Request at that moment |
|---|---|---|
| 1 | Memory (−100) in | question → question +history |
| 2 | RAG (0) in | → question +history +docs |
| 3 | Logger (1000) in | logs the full request |
| 4 | model | answers |
| 5–7 | Logger out, RAG out, Memory out | responses unwind in reverse |

Why the order matters: memory before RAG lets retrieval see the history (the docs' own example puts the memory advisor first); the logger near the end sees the final prompt (the docs recommend adding it toward the end). Memory advisors also save the new exchange on the way out.

## 4. Chat memory
> **In one line:** the model forgets everything between calls, so a memory advisor loads the last N messages for the conversation id and sends them with each request; Spring AI's default window keeps 20 messages, keeps system messages, and drops whole old turns.
>
> **Picture:** a waiter's notepad with room for the last few orders: when it's full, the oldest complete order is torn off, never half of one.

```java
import java.util.*;                                                             // lists, maps

public class WindowMemory {                                                     // like MessageWindowChatMemory, window of 6
    record Msg(String role, String text) {}                                     // system, user or assistant
    static final int MAX = 6;                                                   // the window size (Spring AI's default is 20)
    static final Map<String, List<Msg>> store = new HashMap<>();                // conversation id -> messages

    static void add(String convId, Msg m) {                                     // save a message, then trim
        List<Msg> l = store.computeIfAbsent(convId, k -> new ArrayList<>());    // this conversation's list
        l.add(m);                                                               // append
        while (l.size() > MAX) {                                                // too many: evict the oldest whole turn
            int start = -1;                                                     // first user message that isn't system
            for (int i = 0; i < l.size(); i++) if (l.get(i).role().equals("user")) { start = i; break; } // oldest turn start
            if (start < 0) break;                                               // nothing evictable
            int end = start + 1;                                                // the turn runs until the next user message
            while (end < l.size() && !l.get(end).role().equals("user")) end++;  // include assistant replies
            if (end == l.size()) break;                                         // never evict the current turn
            l.subList(start, end).clear();                                      // drop the whole turn; system stays
        }                                                                       // end trim
    }                                                                           // end add

    public static void main(String[] args) {                                    // two conversations
        add("alice", new Msg("system", "Be brief."));                           // kept forever
        for (int t = 1; t <= 4; t++) { add("alice", new Msg("user", "q" + t)); add("alice", new Msg("assistant", "a" + t)); } // four turns
        add("bob", new Msg("user", "hello"));                                   // a separate conversation
        for (var e : new TreeMap<>(store).entrySet()) {                         // show each conversation
            StringJoiner j = new StringJoiner(" ");                             // compact view
            for (Msg m : e.getValue()) j.add(m.role().charAt(0) + ":" + m.text()); // role initial and text
            System.out.println(e.getKey() + " -> " + j);                        // what would be sent next time
        }                                                                       // end conversations
    }                                                                           // end main
}                                                                               // end class
```

```text
alice -> s:Be brief. u:q3 a:a3 u:q4 a:a4
bob -> u:hello
```

**Dry run: Alice's list with a window of 6**

| After adding | Size | Action | List |
|---|---|---|---|
| system, q1, a1, q2, a2, q3 | 6 | none | s q1 a1 q2 a2 q3 |
| a3 | 7 | evict turn q1 a1 | s q2 a2 q3 a3 |
| q4 | 6 | none | s q2 a2 q3 a3 q4 |
| a4 | 7 | evict turn q2 a2 | s q3 a3 q4 a4 |

| Memory choice | Good for | Watch out for |
|---|---|---|
| In-memory repository (default) | Development, one instance | Lost on restart; not shared between instances |
| JDBC / Cassandra / Neo4j repositories | Production, many instances | Retention rules, personal data (Day 12) |
| Window of N messages | Simple, bounded tokens | Forgets early facts |
| Summaries of old turns (your own advisor) | Long chats | Summaries can lose or distort details |

The conversation id must come from your session (for example the user id plus a chat id), never from text the user types, or one user could read another's history.

## 5. VectorStore and documents
> **In one line:** a `Document` is text plus metadata; `vectorStore.add(docs)` embeds and stores them, and `similaritySearch(SearchRequest)` returns the topK most similar above a threshold, filtered by a portable expression such as `tenant == 'acme' && year >= 2024`.
>
> **Picture:** a filing cabinet that sorts folders by meaning, with labels on each folder you can filter by.

```java
// not run: needs Spring AI with an EmbeddingModel and a vector store starter (for example PGvector)
List<Document> docs = List.of(                                                  // chunks with metadata
    new Document("Refunds are paid within 5 working days.", Map.of("tenant", "acme", "year", 2025)), // one chunk
    new Document("Sale items cannot be refunded.", Map.of("tenant", "acme", "year", 2023))); // another chunk
vectorStore.add(docs);                                                          // embeds with the EmbeddingModel and stores
List<Document> hits = vectorStore.similaritySearch(SearchRequest.builder()      // build a search
    .query("how long do refunds take")                                          // embedded for you
    .topK(4)                                                                    // the default is 4
    .similarityThreshold(0.7)                                                   // the default 0.0 accepts everything
    .filterExpression("tenant == 'acme' && year >= 2024")                       // portable metadata filter
    .build());                                                                  // run it
```

The simulation implements the same contract over word-count vectors and a tiny filter language (`key == 'text'`, `key >= number`, joined by `&&`):

```java
import java.util.*;                                                             // collections

public class MiniVectorStore {                                                  // add, filter, topK, threshold
    record Document(String text, Map<String, Object> meta) {}                   // text plus metadata
    static final List<Document> docs = new ArrayList<>();                       // the store

    static Map<String, Integer> vec(String s) {                                 // word counts as a toy embedding
        Map<String, Integer> v = new HashMap<>();                               // word -> count
        for (String w : s.toLowerCase().split("[^a-z0-9]+")) if (w.length() > 2) v.merge(w, 1, Integer::sum); // skip tiny words
        return v;                                                               // sparse vector
    }                                                                           // end vec

    static double cos(Map<String, Integer> a, Map<String, Integer> b) {         // cosine similarity
        double dot = 0, x = 0, y = 0;                                           // sums
        for (var e : a.entrySet()) { dot += e.getValue() * b.getOrDefault(e.getKey(), 0); x += e.getValue() * e.getValue(); } // dot, |a|²
        for (int c : b.values()) y += c * c;                                    // |b|²
        return x == 0 || y == 0 ? 0 : dot / Math.sqrt(x * y);                   // guard empties
    }                                                                           // end cos

    static boolean matches(Map<String, Object> meta, String filter) {           // evaluate "a == 'x' && b >= 3"
        if (filter.isBlank()) return true;                                      // no filter
        for (String cond : filter.split("&&")) {                                // every condition must hold
            String c = cond.trim();                                             // one condition
            if (c.contains("==")) { String[] p = c.split("=="); if (!String.valueOf(meta.get(p[0].trim())).equals(p[1].trim().replace("'", ""))) return false; } // text equality
            else { String[] p = c.split(">="); Object v = meta.get(p[0].trim()); if (!(v instanceof Integer i) || i < Integer.parseInt(p[1].trim())) return false; } // number comparison
        }                                                                       // end conditions
        return true;                                                            // all held
    }                                                                           // end matches

    static List<String> search(String query, int topK, double threshold, String filter) { // like similaritySearch
        Map<String, Integer> q = vec(query); List<Object[]> scored = new ArrayList<>(); // question vector, results
        for (Document d : docs) if (matches(d.meta(), filter)) { double s = cos(q, vec(d.text())); if (s >= threshold) scored.add(new Object[]{s, d.text()}); } // filter, score, threshold
        scored.sort((a, b) -> Double.compare((double) b[0], (double) a[0]));    // best first
        List<String> out = new ArrayList<>();                                   // formatted results
        for (Object[] s : scored.subList(0, Math.min(topK, scored.size()))) out.add(String.format("%.2f %s", (double) s[0], s[1])); // topK
        return out;                                                             // hits
    }                                                                           // end search

    public static void main(String[] args) {                                    // three chunks, two tenants
        docs.add(new Document("Refunds are paid within 5 working days.", Map.of("tenant", "acme", "year", 2025))); // acme, current
        docs.add(new Document("Refunds were paid within 10 working days.", Map.of("tenant", "acme", "year", 2023))); // acme, old policy
        docs.add(new Document("Refunds are paid within 3 working days.", Map.of("tenant", "globex", "year", 2025))); // another tenant
        System.out.println("no filter:      " + search("how long do refunds take", 4, 0.0, "")); // everything
        System.out.println("acme, >= 2024:  " + search("how long do refunds take", 4, 0.0, "tenant == 'acme' && year >= 2024")); // filtered
        System.out.println("threshold 0.7:  " + search("how long do refunds take", 4, 0.7, "tenant == 'acme'")); // too strict
    }                                                                           // end main
}                                                                               // end class
```

```text
no filter:      [0.20 Refunds are paid within 5 working days., 0.20 Refunds were paid within 10 working days., 0.20 Refunds are paid within 3 working days.]
acme, >= 2024:  [0.20 Refunds are paid within 5 working days.]
threshold 0.7:  []
```

**Dry run: why every score is 0.20**

| Item | Value |
|---|---|
| Query words (3+ letters) | how, long, refunds, take: \|q\| = √4 = 2 |
| Chunk 1 words | refunds, are, paid, within, working, days ("5" is too short): \|d\| = √6 = 2.449 |
| Shared | refunds: dot = 1 |
| Cosine | 1 ÷ (2 × 2.449) = 0.204 → 0.20 |

The three chunks have the same word pattern, so the toy can't separate them: only the filter can. Two lessons: without the filter, another tenant's chunk and an outdated policy come back; and a threshold copied from an example (0.7) can silently return nothing, because similarity scales depend on the embedding model. Tune the threshold on your golden set (Day 8).

## 6. RAG with an advisor
> **In one line:** `QuestionAnswerAdvisor` (or the modular `RetrievalAugmentationAdvisor`) runs the vector search for the user's question, pastes the results into the prompt with a template, and, in the modular version, by default tells the model not to answer when nothing was retrieved.
>
> **Picture:** a research assistant who staples the relevant pages to your question before passing it to the expert, and says "nothing on file" when the folder is empty.

```java
// not run: needs Spring AI, the spring-ai-rag module and a VectorStore bean
Advisor rag = RetrievalAugmentationAdvisor.builder()                            // the modular RAG advisor
    .documentRetriever(VectorStoreDocumentRetriever.builder()                   // retrieval step
        .vectorStore(vectorStore)                                               // where to search
        .similarityThreshold(0.50)                                              // tuned on the golden set
        .topK(5)                                                                // chunks to add
        .build())                                                               // the retriever
    .build();                                                                   // empty context: model told not to answer (default)
String answer = chatClient.prompt()                                             // one request
    .advisors(rag)                                                              // add RAG to this call
    .advisors(a -> a.param(VectorStoreDocumentRetriever.FILTER_EXPRESSION, "tenant == '" + tenantFromSession + "'")) // filter from the session
    .user(question)                                                             // the question
    .call()                                                                     // synchronous
    .content();                                                                 // run
```

The simulation shows the augmentation step and both empty-context behaviours:

```java
import java.util.*;                                                             // lists, maps

public class RagAdvisorSim {                                                    // retrieve, augment, or refuse on empty context
    static final Map<String, String> store = Map.of(                            // chunk id -> text
        "refunds#1", "Refunds are paid within 5 working days.",                 // chunk 1
        "sale#1", "Sale items cannot be refunded.");                            // chunk 2

    static List<String> retrieve(String q) {                                    // toy retrieval: shared words of 4+ letters
        List<String> hits = new ArrayList<>();                                  // matching chunk ids
        for (var e : new TreeMap<>(store).entrySet())                           // stable order
            for (String w : q.toLowerCase().split("[^a-z]+")) if (w.length() >= 4 && e.getValue().toLowerCase().contains(w)) { hits.add(e.getKey()); break; } // any shared word
        return hits;                                                            // ids
    }                                                                           // end retrieve

    static String augment(String q, boolean allowEmpty) {                       // what the advisor sends to the model
        List<String> hits = retrieve(q);                                        // retrieval step
        if (hits.isEmpty() && !allowEmpty) return "user: The context is empty. Tell the user you can't answer this question.\nQuestion: " + q; // default: don't answer
        if (hits.isEmpty()) return "user: " + q;                                // allowEmptyContext(true): plain question
        StringBuilder sb = new StringBuilder("user: Context information is below.\n---\n"); // template start
        for (String id : hits) sb.append("[").append(id).append("] ").append(store.get(id)).append("\n"); // documents
        return sb.append("---\nUsing only the context, answer: ").append(q).toString(); // template end
    }                                                                           // end augment

    public static void main(String[] args) {                                    // three requests
        System.out.println(augment("How fast are refunds paid?", false));       // context found
        System.out.println("====");                                             // separator
        System.out.println(augment("Do you have a parking space?", false));     // empty, default behaviour
        System.out.println("====");                                             // separator
        System.out.println(augment("Do you have a parking space?", true));      // empty, allowed
    }                                                                           // end main
}                                                                               // end class
```

```text
user: Context information is below.
---
[refunds#1] Refunds are paid within 5 working days.
---
Using only the context, answer: How fast are refunds paid?
====
user: The context is empty. Tell the user you can't answer this question.
Question: Do you have a parking space?
====
user: Do you have a parking space?
```

| Advisor | What it does | Use when |
|---|---|---|
| `QuestionAnswerAdvisor` | One vector search + a prompt template; `FILTER_EXPRESSION` param at runtime | Simple RAG quickly |
| `RetrievalAugmentationAdvisor` | Modular: query transformers (rewrite, translate), retriever, joiner, augmenter | Follow-up rewriting, several sources, custom empty-context rules |
| Your own advisor | Anything: reranking, citation checks, PII masking | Day 8 and Day 12 ideas |

The template wording in the simulation is illustrative; each advisor has its own default template, which you can replace with `promptTemplate(...)` to add citation rules and "sources are data" from Day 7.

## 7. Structured output with entity()
> **In one line:** `.entity(Record.class)` asks Spring AI to add format instructions (a JSON schema derived from your record) to the prompt and to convert the JSON reply into the record; you still validate it, because models can return wrong or partial data.
>
> **Picture:** handing the model a form with labelled boxes, then reading the boxes back into your Java object.

```java
// not run: needs Spring AI and a model API key
record Ticket(String category, int priority, List<String> tags) {}             // the shape we want
Ticket t = chatClient.prompt()                                                  // one request
    .user("Classify: 'My card was charged twice for order 1182, please fix today!'") // input text
    .call()                                                                     // synchronous
    .entity(Ticket.class);                                                      // schema instructions in, object out
```

The simulation derives a schema from a record with reflection (as the converter does, in a much smaller form) and parses a flat JSON reply back into the record:

```java
import java.lang.reflect.RecordComponent;                                       // record reflection
import java.util.*;                                                             // lists
import java.util.regex.*;                                                       // tiny JSON reading

public class EntitySim {                                                        // record -> format instructions -> record
    record Ticket(String category, int priority, List<String> tags) {}          // the target type

    static String schema(Class<?> type) {                                       // JSON-schema-like instructions
        StringJoiner props = new StringJoiner(", ");                            // one entry per component
        for (RecordComponent c : type.getRecordComponents()) {                  // fields in declaration order
            String t = c.getType() == int.class ? "integer" : c.getType() == List.class ? "array of string" : "string"; // map Java types
            props.add("\"" + c.getName() + "\": " + t);                         // name and type
        }                                                                       // end components
        return "Reply with JSON only: {" + props + "}";                         // added to the prompt
    }                                                                           // end schema

    static Ticket parse(String json) {                                          // read the three fields
        Matcher cat = Pattern.compile("\"category\"\\s*:\\s*\"([^\"]*)\"").matcher(json); // text field
        Matcher pri = Pattern.compile("\"priority\"\\s*:\\s*(\\d+)").matcher(json); // number field
        Matcher tags = Pattern.compile("\"tags\"\\s*:\\s*\\[([^\\]]*)\\]").matcher(json); // array field
        if (!cat.find() || !pri.find() || !tags.find()) throw new IllegalArgumentException("reply doesn't match the schema"); // validate presence
        List<String> list = new ArrayList<>();                                  // array items
        for (String s : tags.group(1).split(",")) if (!s.isBlank()) list.add(s.trim().replace("\"", "")); // strip quotes
        return new Ticket(cat.group(1), Integer.parseInt(pri.group(1)), list);  // canonical constructor
    }                                                                           // end parse

    public static void main(String[] args) {                                    // instructions, a good reply, a bad reply
        System.out.println(schema(Ticket.class));                               // what entity() adds
        Ticket t = parse("{\"category\": \"billing\", \"priority\": 1, \"tags\": [\"double-charge\", \"order-1182\"]}"); // a valid reply
        System.out.println(t);                                                  // the record
        System.out.println(t.priority() >= 1 && t.priority() <= 3 ? "priority valid" : "priority out of range"); // business validation
        try { parse("Sure! The category is billing."); } catch (IllegalArgumentException e) { System.out.println("rejected: " + e.getMessage()); } // chatty reply
    }                                                                           // end main
}                                                                               // end class
```

```text
Reply with JSON only: {"category": string, "priority": integer, "tags": array of string}
Ticket[category=billing, priority=1, tags=[double-charge, order-1182]]
priority valid
rejected: reply doesn't match the schema
```

Where the provider supports native structured outputs (Day 4), the schema can be enforced by the provider; otherwise it is only an instruction. Either way, validate values (ranges, allowed categories) and decide what to do on failure: retry once, or fall back to a safe default.

## 8. Configuration and production habits
> **In one line:** configure models with properties, keep prompts in versioned resources, test with a fake `ChatModel`, add observability and retries, and remember that streaming needs WebFlux and that tool calls block.
>
> **Picture:** the same kitchen rules as any Spring service: labelled shelves, recipes in a binder, tasting before serving.

```text
# application.properties (example; property names depend on the provider starter)
spring.ai.openai.api-key=${OPENAI_API_KEY}
spring.ai.openai.chat.options.model=<model name>
spring.ai.openai.chat.options.temperature=0.2
logging.level.org.springframework.ai.chat.client.advisor=DEBUG
```

| Habit | How in Spring AI | Why |
|---|---|---|
| Secrets out of code | `${ENV_VAR}` in properties, a secret manager | Keys leak from git |
| Prompts as resources | `defaultSystem(Resource)` from `classpath:/prompts/support-v3.st` | Versioned, reviewed like code |
| Per-request options | `.options(ChatOptions.builder().temperature(0.0).build())` | Different tasks need different settings |
| Several models | Several `ChatClient` beans (cheap and strong) | Cost routing, fallback |
| Tests | A fake `ChatModel` bean returning fixed replies; evaluation suite against the real model in CI | Fast unit tests, real quality checks |
| Observability | Micrometer observations for chat, advisors, vector store; token usage from `chatResponse()` | Cost and latency dashboards |
| Logging safely | `SimpleLoggerAdvisor` only at DEBUG; mask personal data | Logs are a data leak risk |
| Streaming | `stream().content()` returns `Flux<String>`; needs the reactive stack | Fast first token in UIs |
| Resilience | Timeouts and retries on the HTTP client; circuit breaker around the call | Providers rate-limit and fail (Day 4) |

## 9. Common mistakes
> **In one line:** most Spring AI bugs are ordinary Spring bugs (wrong bean, wrong order, missing parameter) plus forgetting that the model is stateless and probabilistic.
>
> **Picture:** a well-equipped kitchen where someone still forgets to switch the oven on.

1. **Building a new `ChatClient` per request** instead of once per configuration.
2. **Expecting `call()` to send the request:** nothing happens until `content()`, `chatResponse()` or `entity()`.
3. **Forgetting the conversation id** for memory advisors (an exception), or taking it from user input (history leaks).
4. **Advisor order by accident:** RAG before memory can't see the history; a logger first doesn't see the final prompt.
5. **In-memory chat memory in a multi-instance deployment:** users lose history when the load balancer switches instance.
6. **Copying `similarityThreshold(0.8)` from an example** and getting empty results with another embedding model.
7. **No tenant or permission filter** on vector searches.
8. **Trusting `entity()` blindly:** no validation of ranges or allowed values; no handling of conversion errors.
9. **Logging full prompts with personal data** through `SimpleLoggerAdvisor` in production.
10. **Assuming switching providers is free:** options, limits, tool support and quality differ; re-run the evaluation suite.

## 10. Every-corner checklist
> **In one line:** settle these before a Spring AI feature ships.
>
> **Picture:** the release checklist taped next to the deploy button.

- [ ] One `ChatClient` bean per configuration, built from the auto-configured builder?
- [ ] Default system prompt and options in versioned resources and properties?
- [ ] Advisor order chosen on purpose (memory → RAG → safety → logging) and tested?
- [ ] Conversation id from the session; persistent chat memory repository for production?
- [ ] VectorStore filters for tenant and permissions; threshold and topK tuned on the golden set?
- [ ] Empty-context behaviour decided ("don't answer" default, or a custom template)?
- [ ] Structured outputs validated, with retry or fallback on failure?
- [ ] Fake `ChatModel` for unit tests; evaluation suite against the real model in CI?
- [ ] Token usage, latency and errors observed; sensitive data masked in logs?
- [ ] Timeouts, retries, rate-limit handling and a fallback model or message?

## 11. Interview questions with answers
> **In one line:** short, spoken-style answers to the questions asked most.
>
> **Picture:** flashcards you can say out loud in 30 seconds each.

**Q1. What is Spring AI?**
A Spring project that gives portable APIs for chat, embeddings and vector stores across providers, a fluent `ChatClient`, advisors for memory, RAG and logging, tools, structured output and ingestion, with Spring Boot auto-configuration.

**Q2. ChatModel vs ChatClient?**
`ChatModel` is the low-level provider interface (prompt in, response out). `ChatClient` is the fluent, high-level API on top, with defaults, advisors, tools and entity conversion.

**Q3. What is an advisor?**
An interceptor around each model call that can modify the request, call the next advisor and inspect or modify the response, like a servlet filter. Examples: chat memory, question-answer (RAG), logging, safety checks.

**Q4. How is advisor order decided?**
By `getOrder()`: lower values run first on the request and last on the response; the chain behaves like a stack.

**Q5. How does chat memory work?**
The model API is stateless, so a memory advisor loads the conversation's recent messages from a `ChatMemory` (by conversation id) and adds them to each request, then saves the new exchange. `MessageWindowChatMemory` keeps the last 20 messages by default, keeping system messages and evicting whole turns.

**Q6. What does a VectorStore search take?**
A `SearchRequest`: query text, topK (default 4), similarity threshold (default 0.0, accept all) and an optional portable filter expression on metadata.

**Q7. How do you do RAG in Spring AI?**
Add `QuestionAnswerAdvisor` (simple) or `RetrievalAugmentationAdvisor` (modular: query transformation, retrieval, augmentation) to the `ChatClient`, with a filter expression from the session and a tuned threshold.

**Q8. What happens when retrieval finds nothing?**
`RetrievalAugmentationAdvisor` by default tells the model not to answer; you can allow empty context or customise the empty-context template.

**Q9. How does entity() work?**
It adds format instructions derived from your Java type (a JSON schema) to the prompt and converts the JSON reply into the object; validate the result and handle conversion failures.

**Q10. How do you test Spring AI code?**
Unit tests with a fake or mocked `ChatModel` returning fixed replies; integration tests with a real model on a golden set in CI; contract tests for structured outputs.

## 12. Scenario-based questions
> **In one line:** realistic situations an interviewer describes, with what you'd do.
>
> **Picture:** a flight simulator for Spring AI.

1. **Users say the bot forgets what they said two messages ago.** No memory advisor, or the conversation id changes per request. Add `MessageChatMemoryAdvisor` and pass a stable id from the session.
2. **After scaling to three instances, conversations randomly lose history.** In-memory chat memory per instance. Switch to the JDBC (or another persistent) repository.
3. **RAG answers ignore what the user said earlier ("and for sale items?").** RAG runs before memory, or retrieval uses only the last message. Order memory before RAG and add a query-rewriting transformer.
4. **Retrieval returns nothing since moving to a new embedding model.** The copied threshold (0.8) is too high for the new model's scores. Re-tune threshold and topK on the golden set.
5. **A customer saw another company's document.** No filter expression. Add `tenant == '<from session>'` via `FILTER_EXPRESSION` and test cross-tenant queries.
6. **`entity(Ticket.class)` throws on some replies.** The model sometimes adds text or misses fields. Use provider-native structured output if available, validate, retry once, then fall back.
7. **Production logs contain customers' card numbers.** `SimpleLoggerAdvisor` at DEBUG in production. Remove it or mask with a custom request-to-string function; set log retention.
8. **Unit tests are slow, flaky and cost money.** They call the real model. Use a fake `ChatModel` for unit tests; keep a separate nightly evaluation job.
9. **The UI waits 6 seconds for each answer.** Use `stream().content()` (WebFlux) to show tokens as they arrive.
10. **Management wants cheap answers for simple questions and a strong model for hard ones.** Two `ChatClient` beans and a router (rules or a small classifier); measure quality per route.
11. **The provider has an outage.** Timeouts, retries with backoff for transient errors, a circuit breaker, then a fallback model or a friendly message.
12. **A new advisor for PII masking must run before anything is logged or sent.** Give it a low order value (close to `HIGHEST_PRECEDENCE`) so it changes the request first, and test the order.
13. **Prompts are scattered as strings across classes.** Move them to versioned resource files, load with `defaultSystem(Resource)`, and include the prompt version in logs.
14. **The team asks whether Spring AI locks them in.** The portable interfaces make switching mostly configuration, but provider-specific options and behaviour differ; keep provider-specific code at the edges and re-run evaluations when switching.

## 13. Practice tasks
> **In one line:** small changes to today's programs that build real understanding.
>
> **Picture:** a gym session for the ideas you just read.

1. In `MiniChatClient`, call `content()` twice on the same request. How many model calls happen?
2. In `AdvisorChain`, give the logger order −1000. What does it log as the request now?
3. In `WindowMemory`, set `MAX` to 4. What does Alice's list contain at the end?
4. In `MiniVectorStore`, search with the filter `year >= 2024` only. Which tenants appear?
5. In `RagAdvisorSim`, ask "Can sale items be returned?". Which chunk is retrieved, and why?
6. In `EntitySim`, parse a reply with `"priority": 7`. Which line catches it?

## 14. Quick revision
> **In one line:** the whole day in ten lines.
>
> **Picture:** the sticky note on your monitor.

- Spring AI: portable `ChatModel`, `EmbeddingModel`, `VectorStore` + fluent `ChatClient` + advisors.
- Build `ChatClient` once from the auto-configured builder; `.prompt().user().call().content()`.
- `call()` only chooses sync; the request is sent at `content()`/`chatResponse()`/`entity()`.
- Advisors: lower `getOrder()` first on the request, last on the response (a stack).
- Memory: stateless model; conversation id required; window of 20 messages by default, whole turns evicted.
- VectorStore: `add`, `delete`, `similaritySearch(SearchRequest)`; topK 4 and threshold 0.0 by default.
- Filters like `tenant == 'acme' && year >= 2024` come from the session.
- RAG advisors: `QuestionAnswerAdvisor` (simple), `RetrievalAugmentationAdvisor` (modular; refuses on empty context by default).
- `entity(Type.class)`: schema instructions in, object out; always validate.
- Production: properties for secrets and models, prompts as resources, fake `ChatModel` in tests, observability, streaming via WebFlux.

---

**Next:** [Day 9 practice set](day-09-practice-problems.md), then [Day 10: Tool calling and agents](day-10-tool-calling-and-agents.md).
