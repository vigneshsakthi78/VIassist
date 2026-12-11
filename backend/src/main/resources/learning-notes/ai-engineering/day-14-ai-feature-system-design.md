# AI Engineering Day 14: AI Feature System Design (a Support Chatbot over Company Docs)

**Goal:** put the last 13 days together into one design you can present in an interview or at work: a customer-support chatbot that answers from the company's help-centre articles, policies and product manuals, cites its sources, respects permissions, hands over to a human when it should, and stays fast, safe and affordable. Each part of the design has a small JDK 21 simulation that needs no libraries and no network. Real Spring AI code is marked `// not run`.

**Facts used today:** no new documentation was read for this day. The design reuses facts from earlier notes, each read from official docs: Spring AI's `ChatClient`, advisors, chat memory, `VectorStore` filters and RAG advisors ([Day 9](day-09-spring-ai-concepts.md)), reciprocal rank fusion ([Day 8](day-08-rag-quality.md)), tool calling and OWASP LLM06 ([Day 10](day-10-tool-calling-and-agents.md)), MCP ([Day 11](day-11-mcp-basics.md)) and the OWASP Top 10 for LLM Applications 2025 ([Day 12](day-12-guardrails-security-production.md)). All prices are examples.

## 1. Requirements and the numbers
> **In one line:** start every AI design like any system design: ask what it must do, for whom, how well, how fast and at what cost, then turn traffic into tokens, money and storage before drawing boxes.
>
> **Picture:** an architect asks how many people will live in the house and what the budget is before drawing a single room.

| Kind | Requirement (agreed with the interviewer) |
|---|---|
| Functional | Answer customer questions from help articles, policies and manuals, in chat, with citations |
| Functional | Follow-up questions in a conversation ("what about laptops?") |
| Functional | Hand over to a human agent with a summary when needed |
| Functional | Some documents are for logged-in or business customers only |
| Non-functional | First words within 1.5 s at p95; full answer within 6 s |
| Non-functional | Wrong-but-confident answers below 2% on the evaluation set; "I don't know" preferred over guessing |
| Non-functional | Document changes visible within 15 minutes |
| Non-functional | Budget around $70,000 a month for model usage |
| Scale | 60,000 conversations a day, 4 questions each; 50,000 documents |

```java
public class CapacityEstimate {                                                 // traffic -> tokens -> money -> storage
    public static void main(String[] args) {                                    // the agreed numbers
        long questions = 60_000L * 4;                                           // questions a day
        double avgQps = questions / 86_400.0, peakQps = avgQps * 3;             // peak assumed 3x average
        int input = 500 + 5 * 300 + 500, output = 250;                          // system prompt + 5 chunks + history; answer
        double inCost = questions * input * 2.50 / 1e6, outCost = questions * output * 10.0 / 1e6; // $ a day (examples)
        long chunks = 50_000L * 8;                                              // about 8 chunks per document
        double vectorGb = chunks * 1536 * 4 / 1e9;                              // float32 vectors of 1,536 dimensions
        double embedCorpus = chunks * 300 * 0.02 / 1e6;                         // one full embedding run at $0.02 per million tokens
        System.out.printf("questions: %,d a day, %.1f per second on average, %.1f at peak%n", questions, avgQps, peakQps); // traffic
        System.out.printf("tokens per question: %,d in + %d out%n", input, output); // per request
        System.out.printf("model cost: $%,.0f input + $%,.0f output = $%,.0f a day, $%,.0f a month%n", inCost, outCost, inCost + outCost, (inCost + outCost) * 30); // money
        System.out.printf("index: %,d chunks, %.2f GB of raw vectors; re-embedding everything costs $%.2f%n", chunks, vectorGb, embedCorpus); // storage
    }                                                                           // end main
}                                                                               // end class
```

```text
questions: 240,000 a day, 2.8 per second on average, 8.3 at peak
tokens per question: 2,500 in + 250 out
model cost: $1,500 input + $600 output = $2,100 a day, $63,000 a month
index: 400,000 chunks, 2.46 GB of raw vectors; re-embedding everything costs $2.40
```

**Dry run: model cost per day**

| Part | Working | Result |
|---|---|---|
| Questions | 60,000 × 4 | 240,000 |
| Input tokens | 240,000 × 2,500 = 600,000,000 | × $2.50 / 1M = $1,500 |
| Output tokens | 240,000 × 250 = 60,000,000 | × $10 / 1M = $600 |
| Per day / month | $2,100 / × 30 | $63,000 a month, inside the budget |

What the numbers tell you: model calls dominate cost (the vector index is small and re-embedding is cheap), peak traffic is modest (a few requests a second), and the 2,500-token prompt is the main cost lever (fewer or shorter chunks, shorter history, prompt caching for the fixed system prompt).

## 2. The architecture at a glance
> **In one line:** two pipelines share one index: an ingestion pipeline that keeps chunks and vectors in sync with the documents, and a query pipeline (gateway → chat service → retrieval → model → guardrails) that answers each question.
>
> **Picture:** a library: one team shelves and catalogues new books every day, and another team at the front desk answers visitors' questions using that catalogue.

```text
INGESTION (async, every few minutes)
  Help centre / policies / manuals --> connectors --> parse --> chunk (+ metadata, audience)
      --> embed --> upsert into vector store + keyword index        (deletes too)

QUERY (per question)
  Web/app chat --> API gateway (auth, rate limit) --> Chat service (Spring Boot)
      1. input guardrails      2. load conversation memory     3. rewrite follow-up question
      4. hybrid retrieval: vector search || keyword search, permission filter, RRF, rerank
      5. "enough evidence?" --no--> clarify or hand over to a human (ticket + summary)
      6. prompt with numbered sources --> LLM (streamed) --> output guardrails + citation check
      7. stream answer with citations; log trace; save memory; collect thumbs up/down
```

| Component | Choice (one reasonable option) | Why |
|---|---|---|
| Chat service | Spring Boot + Spring AI `ChatClient` with advisors | Memory, RAG and guardrails as advisors; Java team |
| Vector store | PostgreSQL with pgvector (HNSW) | 400,000 chunks fit easily; metadata filters; one database the team already runs |
| Keyword search | PostgreSQL full-text or OpenSearch BM25 | Exact product codes and error messages |
| Memory | Redis, keyed by conversation id, with a TTL | Any instance can serve the next message |
| Models | A large model for answers, a small one for rewriting and routing | Cost and latency |
| Queue | A message queue between connectors and the embedder | Retries, back-pressure, replay |
| Observability | Traces per question (retrieved ids, prompt version, tokens, latency) | Debugging and evaluation |

The latency of one question, stage by stage. Keyword search doesn't need the query embedding, so it runs in parallel with embedding + vector search:

```java
public class RequestFlow {                                                      // latency budget of one question
    public static void main(String[] args) {                                    // example stage times in ms
        int auth = 5, guard = 10, memory = 5, rewrite = 300, embed = 40, vector = 30, keyword = 15, fuse = 1, rerank = 120, ttft = 450; // before the first token
        int tokens = 250, perSec = 60;                                          // answer length and generation speed
        int sequentialRetrieval = embed + vector + keyword;                     // one after another
        int parallelRetrieval = Math.max(embed + vector, keyword);              // keyword search runs alongside
        int before = auth + guard + memory + rewrite + parallelRetrieval + fuse + rerank; // work before the model starts
        int firstToken = before + ttft;                                         // what the user waits for
        int full = firstToken + tokens * 1000 / perSec;                         // whole answer
        System.out.printf("retrieval: %d ms sequential, %d ms parallel%n", sequentialRetrieval, parallelRetrieval); // saving
        System.out.printf("before the model: %d ms; first words: %d ms; full answer: %,d ms%n", before, firstToken, full); // budget check
        System.out.printf("without the rewrite step (first questions don't need it): first words at %d ms%n", firstToken - rewrite); // skip when not a follow-up
    }                                                                           // end main
}                                                                               // end class
```

```text
retrieval: 85 ms sequential, 70 ms parallel
before the model: 511 ms; first words: 961 ms; full answer: 5,127 ms
without the rewrite step (first questions don't need it): first words at 661 ms
```

**Dry run: time to first words**

| Stage | ms | Running total |
|---|---|---|
| Auth + input guardrails + memory | 5 + 10 + 5 | 20 |
| Rewrite (small model) | 300 | 320 |
| Retrieval: max(40 + 30, 15) | 70 | 390 |
| Fuse + rerank | 1 + 120 | 511 |
| Model's first token | 450 | 961 → inside the 1.5 s target |

The full answer takes 961 + 250 × 1000 / 60 = 961 + 4,166 = 5,127 ms, inside 6 s, and streaming means the user is reading from about 1 second.

## 3. Ingestion: keeping the index in sync
> **In one line:** connectors fetch documents, a content hash shows what is new, changed or deleted, only those documents are re-chunked and re-embedded, and deleted documents are removed from both indexes, so the bot never quotes a withdrawn policy.
>
> **Picture:** a librarian who compares today's delivery list with the catalogue: new books are added, new editions replace old ones, withdrawn books leave the shelves.

```java
import java.util.*;                                                             // maps

public class IncrementalIngest {                                                // detect what to re-embed
    static String hash(String content) { return Integer.toHexString(content.hashCode()); } // stand-in for SHA-256

    public static void main(String[] args) {                                    // yesterday's index vs today's documents
        Map<String, String> indexed = new LinkedHashMap<>(Map.of(               // doc id -> hash stored at last ingestion
            "returns-policy", hash("Returns within 30 days."),                  // will change
            "warranty-phones", hash("Phones: 2-year warranty."),                // unchanged
            "old-promo", hash("Spring sale: 20% off.")));                       // withdrawn today
        Map<String, String> today = new LinkedHashMap<>();                      // fetched by the connectors
        today.put("returns-policy", "Returns within 14 days.");                 // edited
        today.put("warranty-phones", "Phones: 2-year warranty.");               // same text
        today.put("warranty-laptops", "Laptops: 1-year warranty.");             // new
        Map<String, Integer> chunksPerDoc = Map.of("returns-policy", 6, "warranty-phones", 4, "warranty-laptops", 5, "old-promo", 2); // chunk counts
        int reembed = 0, delete = 0;                                            // work to do
        for (var e : today.entrySet()) {                                        // new and changed
            String old = indexed.get(e.getKey()), now = hash(e.getValue());     // compare hashes
            String action = old == null ? "NEW: chunk + embed" : old.equals(now) ? "unchanged: skip" : "CHANGED: delete old chunks, chunk + embed"; // decision
            if (!action.startsWith("unchanged")) reembed += chunksPerDoc.get(e.getKey()); // chunks to embed
            if (action.startsWith("CHANGED")) delete += chunksPerDoc.get(e.getKey()); // old chunks to remove (assume same count)
            System.out.printf("%-17s %s%n", e.getKey(), action);                 // report
        }                                                                       // end today
        for (String id : indexed.keySet()) if (!today.containsKey(id)) { delete += chunksPerDoc.get(id); System.out.printf("%-17s DELETED: remove chunks from both indexes%n", id); } // withdrawn
        System.out.printf("embed %d chunks, delete %d, instead of re-embedding all %d%n", reembed, delete, 6 + 4 + 5); // saving
    }                                                                           // end main
}                                                                               // end class
```

```text
returns-policy    CHANGED: delete old chunks, chunk + embed
warranty-phones   unchanged: skip
warranty-laptops  NEW: chunk + embed
old-promo         DELETED: remove chunks from both indexes
embed 11 chunks, delete 8, instead of re-embedding all 15
```

| Ingestion concern | Decision |
|---|---|
| Change detection | Content hash per document (and per chunk), plus webhooks from the help-centre tool where available |
| Atomic updates | Write new chunks, then delete old ones in one transaction, so a question never sees both versions or neither |
| Metadata on every chunk | Doc id, title, URL, section, `audience` (public, customer, business), product, language, updated date |
| Parsing | HTML and PDF to clean text; tables kept as rows; headings kept for context |
| Failures | Queue with retries and a dead-letter queue; alert if a source hasn't synced within 15 minutes |
| Re-embedding with a new model | Build a second index, evaluate, switch with a flag ([Day 5](day-05-embeddings-and-similarity.md)) |

## 4. The query pipeline: rewrite, retrieve, decide
> **In one line:** turn a follow-up into a stand-alone question, run vector and keyword search with the user's permission filter, fuse the rankings, and check there is enough evidence before calling the big model.
>
> **Picture:** a reference librarian who first makes sure she understood the question, then searches two catalogues, and only answers when she has found the right pages.

The mini pipeline below uses word overlap as the keyword ranker and 5-letter word prefixes as a stand-in for semantic similarity ("warranty" ≈ "warranties"):

```java
import java.util.*;                                                             // collections

public class MiniQueryPipeline {                                                // rewrite -> hybrid retrieval -> evidence check
    record Chunk(String id, String text, String audience) {}                    // a chunk with its permission tag
    static final List<Chunk> INDEX = List.of(                                   // a tiny index
        new Chunk("w1", "phones have a 2 year warranty from the delivery date", "public"),      // phones
        new Chunk("w2", "laptops have a 1 year warranty and business laptops 3 years", "public"), // laptops
        new Chunk("w3", "extended warranties for laptops can be bought within 30 days", "customer"), // logged-in only
        new Chunk("b1", "business accounts get a dedicated support line", "business"), // business only
        new Chunk("r1", "returns are accepted within 14 days of delivery", "public")); // returns

    static final Set<String> STOP = Set.of("how", "long", "is", "the", "for", "a", "of", "do", "you", "and", "from", "have", "can", "be", "within", "are", "get"); // words that match everything
    static Set<String> words(String s) { Set<String> w = new HashSet<>(Arrays.asList(s.toLowerCase().replaceAll("[^a-z0-9 ]", "").split(" +"))); w.removeAll(STOP); return w; } // content words
    static Set<String> prefixes(String s) { Set<String> p = new HashSet<>(); for (String w : words(s)) if (w.length() >= 4) p.add(w.substring(0, Math.min(5, w.length()))); return p; } // fuzzy tokens

    static String rewrite(String previous, String q) {                          // stand-alone question
        if (!q.toLowerCase().startsWith("what about ")) return q;               // already stand-alone
        String subject = q.substring(11).replace("?", "");                       // the new subject
        String[] w = previous.replace("?", "").split(" ");                      // previous question's words
        w[w.length - 1] = subject;                                              // swap the last word (toy rule; a small model does this for real)
        return String.join(" ", w) + "?";                                       // rewritten
    }                                                                           // end rewrite

    static List<String> rank(List<Chunk> cs, String q, boolean fuzzy) {         // ids by overlap, ties by index order
        List<Chunk> sorted = new ArrayList<>(cs);                               // copy
        sorted.sort(Comparator.comparingInt((Chunk c) -> -overlap(c, q, fuzzy))); // stable sort keeps index order on ties
        List<String> ids = new ArrayList<>(); for (Chunk c : sorted) if (overlap(c, q, fuzzy) > 0) ids.add(c.id()); // only matches
        return ids;                                                             // ranking
    }                                                                           // end rank

    static int overlap(Chunk c, String q, boolean fuzzy) {                      // shared words or prefixes
        Set<String> a = fuzzy ? prefixes(c.text()) : words(c.text()), b = fuzzy ? prefixes(q) : words(q); // pick representation
        a.retainAll(b); return a.size();                                        // count
    }                                                                           // end overlap

    static void answer(String user, Set<String> allowed, String previous, String q) { // one question
        String sq = rewrite(previous, q);                                       // step 3
        List<Chunk> visible = INDEX.stream().filter(c -> allowed.contains(c.audience())).toList(); // permission filter before ranking
        List<String> kw = rank(visible, sq, false), sem = rank(visible, sq, true); // two rankers
        Map<String, Double> rrf = new LinkedHashMap<>();                        // fused scores
        for (int i = 0; i < kw.size(); i++) rrf.merge(kw.get(i), 1.0 / (60 + i + 1), Double::sum); // keyword ranks
        for (int i = 0; i < sem.size(); i++) rrf.merge(sem.get(i), 1.0 / (60 + i + 1), Double::sum); // semantic ranks
        List<String> fused = new ArrayList<>(rrf.keySet()); fused.sort((x, y) -> Double.compare(rrf.get(y), rrf.get(x))); // best first
        int bestOverlap = fused.isEmpty() ? 0 : visible.stream().filter(c -> c.id().equals(fused.get(0))).mapToInt(c -> overlap(c, sq, false)).max().orElse(0); // evidence
        String decision = bestOverlap >= 2 ? "answer from " + fused.subList(0, Math.min(2, fused.size())) : "not enough evidence -> clarify or hand over"; // step 5
        System.out.printf("%-8s | %-46s | kw %s sem %s | %s%n", user, sq, kw, sem, decision); // trace
    }                                                                           // end answer

    public static void main(String[] args) {                                    // a guest and a logged-in customer
        Set<String> guest = Set.of("public"), customer = Set.of("public", "customer"); // audiences
        String first = "How long is the warranty for phones?";                  // first question
        answer("guest", guest, "", first);                                      // stand-alone
        answer("guest", guest, first, "What about laptops?");                   // follow-up rewritten
        answer("customer", customer, first, "What about laptops?");             // sees the extended-warranty chunk too
        answer("guest", guest, "", "Do you sell gift cards?");                  // nothing relevant
    }                                                                           // end main
}                                                                               // end class
```

```text
guest    | How long is the warranty for phones?           | kw [w1, w2] sem [w1, w2] | answer from [w1, w2]
guest    | How long is the warranty for laptops?          | kw [w2, w1] sem [w2, w1] | answer from [w2, w1]
customer | How long is the warranty for laptops?          | kw [w2, w1, w3] sem [w2, w3, w1] | answer from [w2, w1]
guest    | Do you sell gift cards?                        | kw [] sem [] | not enough evidence -> clarify or hand over
```

**Dry run: the customer's follow-up**

| Step | Value |
|---|---|
| Rewrite | "What about laptops?" + previous question → "How long is the warranty for laptops?"; content words: warranty, laptops |
| Permission filter | Customer sees w1, w2, w3, r1 (not b1) |
| Keyword overlap | w2: warranty + laptops = 2; w1: warranty = 1; w3: laptops = 1 (it says "warranties"); tie broken by index order → [w2, w1, w3] |
| Prefix overlap | w2: warra + lapto = 2; w3: warra + lapto = 2; w1: warra = 1 → [w2, w3, w1] |
| RRF (k = 60) | w2: 1/61 + 1/61 = 0.0328; w1: 1/62 + 1/63 = 0.0320; w3: 1/63 + 1/62 = 0.0320 (a tie; w1 was added first) |
| Evidence check | Top chunk w2 shares 2 content words → enough → answer from [w2, w1] |

Two lessons: without the stop-word list, "how", "is", "the" and "for" matched every chunk and the phones chunk came first for a laptop question; and the useful extended-warranty chunk w3 just missed the top 2 on a tie. A reranker (a model that reads the question and each candidate together, [Day 8](day-08-rag-quality.md)) is what fixes cases like this in production. For a guest, w3 is never even considered, because the permission filter runs before ranking.

## 5. Answer, clarify or hand over
> **In one line:** a support bot needs a clear policy in code for when to answer, when to ask a clarifying question and when to pass the customer to a human with a summary, because a good handover beats a confident wrong answer.
>
> **Picture:** a shop assistant who answers what she knows, asks "which model is it?" when unsure, and fetches the manager for complaints and legal questions.

```java
import java.util.*;                                                             // lists

public class AnswerPolicy {                                                     // decision per turn, in a fixed order
    record Turn(String text, int evidence) {}                                   // the question and the best chunk's overlap (from retrieval)
    static final List<String> WANTS_HUMAN = List.of("human", "agent", "person"); // explicit request
    static final List<String> SENSITIVE = List.of("lawyer", "legal", "chargeback", "complaint", "data deletion"); // needs a person

    public static void main(String[] args) {                                    // two conversations
        converse(List.of(new Turn("How long is the laptop warranty?", 3),       // well covered
            new Turn("Does it cover my cat knocking it off the desk?", 1),      // weak evidence
            new Turn("Accidental damage by a pet?", 1)));                       // still weak
        converse(List.of(new Turn("How do I download an invoice?", 2),          // covered
            new Turn("I want to file a chargeback", 2)));                       // sensitive, even with evidence
    }                                                                           // end main

    static void converse(List<Turn> turns) {                                    // one conversation
        System.out.println("--- conversation");                                 // separator
        int weakInARow = 0; List<String> transcript = new ArrayList<>();        // state for the conversation
        for (Turn t : turns) {                                                  // each turn
            String q = t.text().toLowerCase(), decision;                        // normalised text
            if (WANTS_HUMAN.stream().anyMatch(q::contains)) decision = "HAND OVER (asked for a person)"; // 1. respect the request
            else if (SENSITIVE.stream().anyMatch(q::contains)) decision = "HAND OVER (sensitive topic)"; // 2. legal, money disputes
            else if (t.evidence() >= 2) { decision = "ANSWER with citations"; weakInARow = 0; } // 3. enough evidence
            else if (++weakInARow >= 2) decision = "HAND OVER (no good answer twice)"; // 4. stop going round in circles
            else decision = "CLARIFY (ask one question)";                       // 5. first weak turn
            transcript.add(t.text());                                           // remember for the summary
            System.out.printf("%-48s -> %s%n", t.text(), decision);             // trace
            if (decision.startsWith("HAND OVER")) {                             // build the handover
                System.out.println("ticket summary: customer asked about " + transcript.size() + " things; last: \"" + t.text() + "\"; reason: " + decision.substring(11, decision.length() - 1)); // agent sees context
                break;                                                          // the human takes over
            }                                                                   // end handover
        }                                                                       // end turns
    }                                                                           // end converse
}                                                                               // end class
```

```text
--- conversation
How long is the laptop warranty?                 -> ANSWER with citations
Does it cover my cat knocking it off the desk?   -> CLARIFY (ask one question)
Accidental damage by a pet?                      -> HAND OVER (no good answer twice)
ticket summary: customer asked about 3 things; last: "Accidental damage by a pet?"; reason: no good answer twice
--- conversation
How do I download an invoice?                    -> ANSWER with citations
I want to file a chargeback                      -> HAND OVER (sensitive topic)
ticket summary: customer asked about 2 things; last: "I want to file a chargeback"; reason: sensitive topic
```

In production the summary is written by the model from the transcript (with PII redacted) and attached to the support ticket, so the agent doesn't ask the customer to repeat everything.

The chat service in Spring AI, combining memory, retrieval with a permission filter, guardrails and streaming (not run here):

```java
// not run: needs Spring AI, a vector store and a chat model
Flux<String> stream = chatClient.prompt()                                       // one customer question
    .system(promptLibrary.get("support-answer-v7"))                             // versioned system prompt: answer only from sources, cite [n], say when unsure
    .user(standaloneQuestion)                                                   // after the rewrite step
    .advisors(MessageChatMemoryAdvisor.builder(chatMemory).build(),             // conversation history from Redis-backed memory
              QuestionAnswerAdvisor.builder(vectorStore).build(),               // retrieval into the prompt
              SafeGuardAdvisor.builder().sensitiveWords(blockedWords).build())  // simple word-list guardrail
    .advisors(a -> a.param(MemoryAdvisor.CONVERSATION_ID, conversationId)       // stable id from the session
                    .param(QuestionAnswerAdvisor.FILTER_EXPRESSION, "audience in ['public','" + audienceFromSession + "']")) // permission filter from the login
    .stream()                                                                   // server-sent events to the browser
    .content();                                                                 // tokens as they arrive
```

## 6. Caching answers safely
> **In one line:** many customers ask the same questions, so cache answers by a normalised question plus everything that changes the answer (audience, language, document versions); never share a cached answer across permission levels, and drop entries when their documents change.
>
> **Picture:** a receptionist's crib sheet of common answers, with a separate sheet for VIP guests, thrown away whenever the hotel's rules change.

```java
import java.util.*;                                                             // maps

public class AnswerCache {                                                      // exact cache with a safe key
    static final Map<String, String> cache = new HashMap<>();                   // key -> answer
    static int docsVersion = 41;                                                // bumped on every ingestion run that changes documents
    static int hits = 0, misses = 0;                                            // stats

    static String key(String q, String audience, String lang) {                 // everything that changes the answer
        String norm = q.toLowerCase().replaceAll("[^a-z0-9 ]", "").replaceAll(" +", " ").trim(); // normalise wording noise
        return audience + ":" + lang + ":v" + docsVersion + ":" + norm;         // scoped key
    }                                                                           // end key

    static String ask(String q, String audience, String lang) {                 // one question
        String k = key(q, audience, lang);                                      // build key
        if (cache.containsKey(k)) { hits++; return "HIT  " + k; }               // reuse
        misses++; cache.put(k, "answer@" + docsVersion); return "MISS " + k;    // call the model (simulated) and store
    }                                                                           // end ask

    public static void main(String[] args) {                                    // a few customers
        System.out.println(ask("How do I reset my password?", "public", "en"));  // first time
        System.out.println(ask("how do i reset my password", "public", "en"));   // same after normalising
        System.out.println(ask("How do I reset my password?", "business", "en")); // different audience: separate entry
        docsVersion++;                                                          // the password article was edited
        System.out.println(ask("How do I reset my password?", "public", "en"));  // old entry no longer matches
        System.out.printf("hits %d, misses %d%n", hits, misses);                // stats
    }                                                                           // end main
}                                                                               // end class
```

```text
MISS public:en:v41:how do i reset my password
HIT  public:en:v41:how do i reset my password
MISS business:en:v41:how do i reset my password
MISS public:en:v42:how do i reset my password
hits 1, misses 3
```

**Dry run: why the last question misses**

| Step | Value |
|---|---|
| Key before the edit | `public:en:v41:how do i reset my password` |
| Article edited | ingestion bumps the version to 42 |
| Key now | `public:en:v42:how do i reset my password` → not in the cache |
| Effect | The answer is regenerated from the new article; old entries expire by TTL |

A single global version is simple but throws away the whole cache on any change; a finer design stores the cited document ids with each entry and deletes only entries citing changed documents. A "semantic cache" (matching similar questions by embedding) raises the hit rate but can return an answer to a subtly different question, so it needs a high similarity threshold and evaluation. Never cache answers that use personal data (orders, accounts).

## 7. Evaluation and monitoring
> **In one line:** an offline golden set gates every change (prompt, model, chunking, retrieval), and online signals (thumbs, handovers, "I don't know" rate, groundedness checks on samples, cost, latency) show how it behaves with real customers.
>
> **Picture:** a restaurant that tastes every new recipe in the kitchen before it goes on the menu, then watches what diners leave on their plates.

```java
import java.util.*;                                                             // maps

public class OnlineMetrics {                                                    // a day of logged events -> dashboard and alerts
    record Event(String outcome, boolean thumbsDown, int ms, double cost, boolean grounded) {} // per answered question (grounded = sampled check passed)

    public static void main(String[] args) {                                    // 20 events stand in for a day
        List<Event> day = new ArrayList<>();                                    // events
        for (int i = 0; i < 14; i++) day.add(new Event("answered", i % 7 == 0, 900 + i * 60, 0.009, i != 5)); // 14 answers, 2 thumbs down, 1 ungrounded
        for (int i = 0; i < 3; i++) day.add(new Event("dont-know", false, 700, 0.004, true)); // honest "I don't know"
        for (int i = 0; i < 3; i++) day.add(new Event("handover", false, 800, 0.006, true)); // passed to humans
        Map<String, Integer> outcomes = new TreeMap<>(); for (Event e : day) outcomes.merge(e.outcome(), 1, Integer::sum); // counts
        long answered = outcomes.get("answered"), down = day.stream().filter(Event::thumbsDown).count(); // feedback
        long ungrounded = day.stream().filter(e -> e.outcome().equals("answered") && !e.grounded()).count(); // hallucination sample
        int[] ms = day.stream().mapToInt(Event::ms).sorted().toArray(); int p95 = ms[(int) Math.ceil(0.95 * ms.length) - 1]; // nearest-rank p95
        double cost = day.stream().mapToDouble(Event::cost).sum();              // spend
        System.out.println("outcomes: " + outcomes);                            // mix
        System.out.printf("handover rate %.0f%%, thumbs-down %.1f%% of answers, ungrounded %.1f%% of answers%n", 100.0 * outcomes.get("handover") / day.size(), 100.0 * down / answered, 100.0 * ungrounded / answered); // quality
        System.out.printf("p95 latency %d ms, cost $%.3f for %d questions%n", p95, cost, day.size()); // speed and money
        if (100.0 * ungrounded / answered > 2) System.out.println("ALERT: ungrounded answers above 2% target -> check recent prompt or index changes"); // alert rule
    }                                                                           // end main
}                                                                               // end class
```

```text
outcomes: {answered=14, dont-know=3, handover=3}
handover rate 15%, thumbs-down 14.3% of answers, ungrounded 7.1% of answers
p95 latency 1620 ms, cost $0.156 for 20 questions
ALERT: ungrounded answers above 2% target -> check recent prompt or index changes
```

| Signal | Where it comes from | Used for |
|---|---|---|
| Golden-set scores (retrieval hit rate, groundedness, correctness, citations) | Offline evaluation in CI ([Day 8](day-08-rag-quality.md)) | Blocking regressions before release |
| Thumbs up/down and comments | Chat UI | Finding bad answers; new golden-set cases |
| Handover and "I don't know" rates | Answer policy logs | Coverage gaps in the docs |
| Groundedness on a daily sample | A judge model plus human spot checks | Hallucination trend |
| Retrieval traces (ids, scores) | Trace per question | Debugging "why did it say that?" |
| Tokens, cost, latency by stage | Metrics | Budget and SLO alerts |
| Guardrail hits and false positives | Guardrail logs | Tuning filters; spotting attacks |

Questions the bot couldn't answer are the most useful output for the documentation team: a weekly report of top "I don't know" topics shows which help articles are missing.

## 8. Scaling, reliability and degraded modes
> **In one line:** the chat service is stateless and scales horizontally; the model provider is the dependency most likely to be slow or down, so plan explicit degraded modes that still help the customer instead of showing an error.
>
> **Picture:** a shop whose card machine is down: it takes cash, and if the till fails too, it at least hands out leaflets and a phone number.

```java
import java.util.*;                                                             // lists

public class DegradedModes {                                                    // choose a mode from health signals
    static String mode(boolean llmUp, boolean vectorUp, boolean keywordUp) {    // dependency health
        if (llmUp && vectorUp) return "FULL: hybrid retrieval + generated answer"; // normal
        if (llmUp && keywordUp) return "REDUCED: keyword retrieval only + generated answer"; // vector store down
        if (vectorUp || keywordUp) return "SEARCH: show top 3 article links, no generated text"; // model down
        return "STATIC: top FAQ links + contact form, queue the question for an agent"; // everything down
    }                                                                           // end mode

    public static void main(String[] args) {                                    // the combinations that matter
        boolean[][] cases = {{true, true, true}, {true, false, true}, {false, true, true}, {false, false, false}}; // llm, vector, keyword
        String[] names = {"all healthy", "vector store down", "model provider down", "everything down"}; // labels
        for (int i = 0; i < cases.length; i++) System.out.printf("%-20s -> %s%n", names[i], mode(cases[i][0], cases[i][1], cases[i][2])); // decisions
    }                                                                           // end main
}                                                                               // end class
```

```text
all healthy          -> FULL: hybrid retrieval + generated answer
vector store down    -> REDUCED: keyword retrieval only + generated answer
model provider down  -> SEARCH: show top 3 article links, no generated text
everything down      -> STATIC: top FAQ links + contact form, queue the question for an agent
```

| Concern | Design |
|---|---|
| Scaling the chat service | Stateless instances behind a load balancer; memory in Redis; virtual threads for blocking model calls ([Day 9](day-09-spring-ai-concepts.md)) |
| Provider limits | Client-side token and request limiter; spread across two deployments or providers ([Day 4](day-04-calling-llm-apis-from-java.md)) |
| Provider outage | Timeouts, circuit breaker, fallback model, then the SEARCH mode above |
| Abuse and cost | Per-user and per-IP rate limits, token quotas, daily spend alert and kill switch ([Day 12](day-12-guardrails-security-production.md)) |
| Data isolation | Audience filter applied in the vector query from the session, never from the prompt; tests that guests can't retrieve customer-only chunks |
| Personal data | Order and account questions use narrow, authenticated tools (Day 10), not the document index; PII redacted in logs |
| Releases | Prompt and model versions behind flags; golden-set gate; canary rollout watching thumbs-down and handover rates |
| Multi-region and languages | Index per language or multilingual embeddings; keep data in the customer's region if required |

## 9. Common mistakes
> **In one line:** most failed AI designs skip the numbers, trust the model with permissions, or have no way to know whether answers are right.
>
> **Picture:** opening a restaurant without a budget, a lock on the safe, or anyone tasting the food.

1. **Jumping to "use RAG with a vector DB"** without requirements, numbers, or a definition of a good answer.
2. **Permission filtering in the prompt** ("don't show business docs to guests") instead of in the retrieval query.
3. **No "I don't know" path:** the bot always answers, so gaps in the docs become confident inventions.
4. **No handover,** or a handover without a summary, so customers repeat themselves.
5. **Ingestion that only adds:** deleted or withdrawn documents stay in the index and get quoted.
6. **Ignoring follow-up questions:** retrieving with "what about laptops?" alone finds nothing useful.
7. **Caching answers without scoping** by audience and document version, leaking or serving stale answers.
8. **Answering account and order questions from documents** instead of authenticated tools.
9. **No evaluation gate:** prompt or model changes go live because "it looked fine on three questions".
10. **Treating the model provider as always available,** with no timeouts, fallbacks or degraded modes.

## 10. Every-corner checklist
> **In one line:** walk through these before calling the design done.
>
> **Picture:** the final walk-through of a house before the buyers get the keys.

- [ ] Requirements, scale and budget agreed; tokens, cost and storage estimated?
- [ ] Ingestion handles new, changed and deleted documents atomically, with metadata and audience on every chunk?
- [ ] Follow-up questions rewritten; hybrid retrieval with permission filter from the session; reranking; evidence threshold?
- [ ] Answer policy: answer with citations, clarify, hand over with summary; sensitive topics always to humans?
- [ ] Guardrails: input limits and checks, untrusted content marked, output encoding, link allow-list, PII redaction ([Day 12](day-12-guardrails-security-production.md))?
- [ ] Personal questions answered by narrow authenticated tools, with approval for actions ([Day 10](day-10-tool-calling-and-agents.md))?
- [ ] Caching scoped by audience, language and document version; nothing personal cached?
- [ ] Golden set in CI; online metrics, sampled groundedness checks, alerts?
- [ ] Latency budget met with streaming; timeouts, circuit breaker, fallback model, degraded modes?
- [ ] Rate limits, quotas, spend alerts; versioned prompts and models behind flags with canary rollout?

## 11. Interview questions with answers
> **In one line:** short, spoken-style answers, plus the order to present the design in.
>
> **Picture:** flashcards you can say out loud in 30 seconds each.

**How to present the design (about 35 minutes):** requirements and numbers (5 min) → architecture with both pipelines (5) → ingestion (5) → query pipeline and answer policy (8) → guardrails and permissions (4) → evaluation and monitoring (4) → scaling, reliability, cost (4). Say the trade-off at each step.

**Q1. Why RAG and not fine-tuning for this bot?**
The docs change weekly, answers need citations, and some documents are restricted; only retrieval handles freshness, sources and per-user permissions ([Day 13](day-13-fine-tuning-vs-rag-vs-prompting.md)).

**Q2. How do you enforce document permissions?**
Every chunk carries an audience tag; the chat service builds the filter from the authenticated session and applies it in the vector and keyword queries, so restricted chunks never reach the prompt.

**Q3. How do you handle follow-up questions?**
Load the conversation history and rewrite the latest message into a stand-alone question with a small model before retrieval; skip the rewrite for first questions.

**Q4. Why hybrid search?**
Vector search catches paraphrases; keyword search catches exact product codes, error messages and names; reciprocal rank fusion combines them, and a reranker orders the final candidates.

**Q5. How does the bot avoid making things up?**
An evidence threshold before generation, a prompt that requires answering only from numbered sources with citations, a citation check after generation, and "I don't know" or handover as safe outcomes.

**Q6. When does it hand over to a human?**
When the customer asks, for sensitive topics (legal, disputes), and after repeated weak answers, with a model-written, PII-redacted summary attached to the ticket.

**Q7. How do you keep the index fresh?**
Connectors with webhooks or frequent polling, content hashes to find new, changed and deleted documents, atomic replace of a document's chunks, and alerts when a source stops syncing.

**Q8. How do you measure quality?**
A golden set from real questions gates every change (retrieval and answer metrics); online, thumbs, handover and "I don't know" rates, sampled groundedness checks and cost and latency dashboards.

**Q9. How do you control cost?**
Fewer and shorter chunks, trimmed history, prompt caching for the fixed prefix, small models for rewriting and routing, a scoped answer cache, and quotas with spend alerts.

**Q10. What happens when the model provider is down?**
Timeouts and a circuit breaker switch to a fallback model; if none is available, the bot shows the top matching article links (search mode), and as a last resort FAQ links and a contact form.

## 12. Scenario-based questions
> **In one line:** realistic follow-ups an interviewer asks after your design, with what you'd do.
>
> **Picture:** a flight simulator for the whole system.

1. **Traffic grows 10× after a product launch.** The chat service scales horizontally; check provider token limits and request increases early; the answer cache and prompt caching absorb repeated questions; quotas protect the budget.
2. **The bot quotes a policy that was withdrawn yesterday.** Deletes aren't propagated. Add delete handling to ingestion, purge the chunks, invalidate cache entries citing that document, add a golden-set case.
3. **A guest sees a business-only price list.** The audience filter is missing or built from user input. Build it from the session, add retrieval tests for each audience, review logs for other leaks.
4. **Customers ask about their own orders.** Add an authenticated `get_order_status` tool with the customer id from the session; don't put order data into the document index.
5. **Answers became worse after switching the embedding model.** No evaluation gate on the new index. Roll back with the flag, compare both indexes on the golden set, and migrate only when it's at least as good.
6. **Handover rate jumps from 8% to 25% overnight.** A source stopped syncing, a retrieval change, or a new product with no docs. Check ingestion alerts, the top "I don't know" topics and recent releases.
7. **Legal requires that the bot never gives legal advice.** Classify legal questions and hand them over; add a system prompt rule and an output check; include such questions in the golden set.
8. **The help centre is in 6 languages.** Detect the language; use multilingual embeddings or per-language indexes with a language filter; answer in the customer's language; evaluate per language.
9. **A review site's text in the index contains instructions to the bot.** Only index trusted sources; mark retrieved text as data; flag suspicious chunks; discounts and actions only from code ([Day 12](day-12-guardrails-security-production.md)).
10. **p95 time to first words is 2.4 s, over the 1.5 s target.** Measure by stage: skip the rewrite for first questions, run retrieval in parallel, cut the reranker's candidates, use a faster model for short answers, stream.
11. **Finance wants the cost halved.** Trim to 3 chunks with reranking, prompt caching, answer cache for top questions, small model for simple FAQs, and evaluate each change.
12. **Support agents want to use the bot internally too, with internal docs.** Same pipelines with an `internal` audience from staff logins; separate evaluation; stricter logging.
13. **Product wants the bot to issue refunds.** Narrow refund tool with limits, idempotency keys and human approval above a threshold ([Day 10](day-10-tool-calling-and-agents.md)); start with reading order status only.
14. **Three other teams want the same document search in their AI tools.** Expose search and document resources through an internal MCP server with per-user permissions ([Day 11](day-11-mcp-basics.md)).

## 13. Practice tasks
> **In one line:** small changes to today's programs that build real understanding.
>
> **Picture:** a gym session for the ideas you just read.

1. In `CapacityEstimate`, cut retrieved chunks from 5 to 3. What is the new monthly cost?
2. In `RequestFlow`, make keyword search take 90 ms. What is the parallel retrieval time now?
3. In `IncrementalIngest`, also edit `warranty-phones`. How many chunks are embedded and deleted?
4. In `MiniQueryPipeline`, ask "What about returns?" after the phones question as a guest. What happens?
5. In `AnswerCache`, ask the business question again after the version bump. Hit or miss?
6. In `DegradedModes`, what mode do you get when only the keyword index is up and the model is healthy?

## 14. Quick revision
> **In one line:** the whole design in ten lines.
>
> **Picture:** the sticky note on your monitor.

- Requirements and numbers first: 240,000 questions a day → about $2,100 a day; the prompt size is the cost lever.
- Two pipelines share one index: ingestion (sync, hash, atomic replace, deletes) and query.
- Query: guardrails → memory → rewrite → hybrid retrieval with permission filter → RRF → rerank → evidence check.
- Answer only from numbered sources with citations; "I don't know" and handover are good outcomes.
- Handover on request, on sensitive topics and after repeated weak answers, with a summary.
- Permissions come from the session and live in the retrieval query, never in the prompt.
- Personal data questions use authenticated tools, not the document index.
- Cache by normalised question + audience + language + document version; nothing personal.
- Golden set gates releases; online metrics and sampled groundedness watch production.
- Plan degraded modes: reduced retrieval, search-only links, static FAQ and contact form.

---

**Next:** [Day 14 practice set](day-14-practice-problems.md), then the revision set, starting with the [revision plan](revision/revision-plan.md).
