# AI Engineering Master Sheet: the whole track on one page (Days 1–14)

**Goal:** revise every AI engineering day in one sitting: what LLMs are and how they generate text, prompts and API calls from Java, embeddings and vector search, RAG and its quality, Spring AI, tools, agents and MCP, guardrails and production, choosing between prompting, RAG and fine-tuning, and designing a whole AI feature. Each section points to the day note that explains and proves it. Use it the night before an interview, or as the daily page in the [revision plan](revision-plan.md).

**How this page was checked:** the program was run with JDK 21 and its output is shown. Every fact here is copied from a day note's quick revision, and those notes were checked against the official sources they name. Numbers marked *(assumption)* are practice inputs, not facts about any provider; prices change, so check the provider's page before quoting one.

## 1. How to use this page
> **In one line:** read one section, close the page, say its points out loud, then open the linked day only for what you couldn't explain.
>
> **Picture:** a map of a city you've already walked through: it reminds you where every street goes, without walking it again.

| Area | Sections here | Day notes | Test yourself |
|---|---|---|---|
| LLM basics, generation, prompts, API calls | 2, 3, 4 | [1](../day-01-what-ai-ml-llms-are.md), [2](../day-02-how-llms-generate-text.md), [3](../day-03-prompt-engineering.md), [4](../day-04-calling-llm-apis-from-java.md) | [Quiz 1](quiz-01.md) |
| Embeddings, vector search, RAG, RAG quality | 5 | [5](../day-05-embeddings-and-similarity.md), [6](../day-06-vector-databases-and-ann.md), [7](../day-07-rag-end-to-end.md), [8](../day-08-rag-quality.md) | [Quiz 2](quiz-02.md) |
| Spring AI, tools and agents, MCP | 6, 7 | [9](../day-09-spring-ai-concepts.md), [10](../day-10-tool-calling-and-agents.md), [11](../day-11-mcp-basics.md) | [Quiz 3](quiz-03.md) |
| Guardrails, choosing a lever, system design | 8, 9 | [12](../day-12-guardrails-security-production.md), [13](../day-13-fine-tuning-vs-rag-vs-prompting.md), [14](../day-14-ai-feature-system-design.md) | [Quiz 4](quiz-04.md) |
| New problems under time pressure | 9 | all | [Mock 1](mock-01.md) code review, [Mock 2](mock-02.md) product search, [Mock 3](mock-03.md) meeting summaries, [Mock 4](mock-04.md) IT-ops agent |

Revision tools: the [scenario bank](ai-engineering-scenarios.md), [flashcards](flashcards.md) and [weak spots](weak-spots.md).

## 2. The mental model
> **In one line:** an LLM is a learned formula that predicts the next token again and again; it's great with language and risky with facts, so your code supplies the facts and checks the output.
>
> **Picture:** a brilliant new colleague who has read everything up to last year, remembers nothing between conversations, and sometimes answers confidently when unsure.

- **Nesting:** AI ⊃ ML (learns from data) ⊃ deep learning (big neural networks) ⊃ LLMs (text, next token). ([Day 1](../day-01-what-ai-ml-llms-are.md))
- **Parameters:** a model is a formula with learned numbers; training adjusts them by gradient descent. Training is rare, huge and done by providers; inference happens on every request and is paid per token.
- **Making an assistant:** pretraining, then fine-tuning, then RLHF turns a text continuer into an assistant.
- **Generation loop:** score all tokens, softmax, pick one, append, repeat until a stop or the limit. ([Day 2](../day-02-how-llms-generate-text.md))
- **Picking:** greedy takes the top token and tends to repeat; temperature divides the logits (low = sharp, high = varied, 0 = greedy); top-k keeps k tokens, top-p keeps the smallest set reaching p. Change temperature or top_p, not both.
- **Context window:** input + output together; working memory, not knowledge. The model remembers nothing outside the messages you send.
- **Good at / risky with:** good with language; risky with facts, fresh data, maths and guarantees. Not fully deterministic even at temperature 0: test properties, not exact text. Low temperature means consistent, not correct.

## 3. The numbers to know
> **In one line:** a token is about 4 English characters, cost is input plus output tokens times their prices, a vector costs dimensions × 4 bytes, and RRF adds 1 ÷ (60 + rank).
>
> **Picture:** the conversion table taped inside a cook's cupboard door.

- **Tokens:** 1 token ≈ 4 English characters ≈ ¾ word; 100 tokens ≈ 75 words; varies by model and language.
- **Memory for weights:** parameters × bytes; a 7B model is 28 / 14 / 7 / 3.5 GB in fp32 / fp16 / int8 / int4.
- **Rules of thumb:** training ≈ 6 × N × D operations; one generated token ≈ 2 × N operations.
- **Softmax:** p_i = e^(z_i) ÷ Σ e^(z_j); a logit gap of 2 is a 7.4× probability ratio.
- **Cost:** input × price + output × price (per million tokens); output is dearer, cached input cheaper, reasoning tokens are billed.
- **Vectors:** storage = count × dimensions × 4 bytes (1 million × 1,536 ≈ 6.1 GB). Normalised vectors: cosine = dot product.
- **Ranking:** RRF score = Σ 1 ÷ (60 + rank); MRR = 1 ÷ first relevant rank.
- **Fine-tuning break-even:** one-off cost ÷ saving per request.

This program reproduces the formulas so you can change one input and see what moves:

```java
public class AiNapkin {                                                         // the formulas from Days 1-14 in one place
    public static void main(String[] args) {                                    // each line is one rule
        int chars = 6_000;                                                      // (assumption) prompt text length
        int inTok = chars / 4, outTok = 300;                                    // about 4 characters per token
        double inPrice = 2.50, outPrice = 10.00;                                // (assumption) dollars per million tokens
        double perReq = (inTok * inPrice + outTok * outPrice) / 1_000_000;      // cost of one request
        System.out.printf("tokens in %d, cost per request $%.4f, per 100,000 requests $%.2f%n", inTok, perReq, perReq * 100_000); // scale it
        long vectors = 1_000_000, dims = 1_536;                                 // index size
        System.out.printf("vector storage: %.2f GB%n", vectors * dims * 4 / 1e9); // float = 4 bytes
        System.out.printf("RRF rank 1 + rank 3: %.5f, rank 2 only: %.5f%n", 1.0 / 61 + 1.0 / 63, 1.0 / 62); // found by both wins
        System.out.printf("softmax ratio for a logit gap of 2: %.1fx%n", Math.exp(2)); // e^2
        double fineTuneCost = 2_000, savingPerReq = 0.001;                      // (assumption) one-off cost and saving
        System.out.printf("fine-tuning break-even: %,.0f requests%n", fineTuneCost / savingPerReq); // when it pays off
    }                                                                           // end main
}                                                                               // end class
```

```text
tokens in 1500, cost per request $0.0068, per 100,000 requests $675.00
vector storage: 6.14 GB
RRF rank 1 + rank 3: 0.03227, rank 2 only: 0.01613
softmax ratio for a logit gap of 2: 7.4x
fine-tuning break-even: 2,000,000 requests
```

## 4. Prompts and API calls (Days 3–4)
> **In one line:** a request is an ordered list of messages with settings; your backend sends it over HTTPS with a secret key, checks the finish reason, logs usage, and retries only what's safe.
>
> **Picture:** a well-written work order handed through a hatch, with a receipt that says how much it cost and whether the job was finished.

- **Messages:** developer/system, then user and assistant turns; a good prompt has role, task, context, rules, format, examples and an escape hatch ("if unsure, say so"). ([Day 3](../day-03-prompt-engineering.md))
- **Templates:** fill them in code, wrap untrusted data in delimiters, never send a half-filled prompt.
- **Few-shot:** shows format and tricky cases, costs tokens on every call; pick the most similar examples dynamically.
- **Structured Outputs** guarantee the schema; JSON mode guarantees valid JSON only; always validate, and handle refusals and `length`.
- **Prompt injection** (OWASP LLM01): direct from the user or indirect from pages, files and RAG documents. Filters are tripwires; the real defence is in code: least privilege, human approval, output validation.
- **Prompts are code:** version them, test on a fixed set with attack cases, log the version per call.
- **The call:** POST JSON with `Authorization: Bearer <key>`, key from a secret store, backend only; read `choices[0].message.content`, `finish_reason` (stop, length = truncated, content_filter, tool_calls) and `usage`. ([Day 4](../day-04-calling-llm-apis-from-java.md))
- **JDK HttpClient:** one shared client, connect and request timeouts, check the status before parsing. Streaming is SSE `data:` lines ending with `data: [DONE]`.
- **Retries:** retry 429, 5xx and safe timeouts; never 400, 401, 403, 404 or quota errors. Honour `Retry-After`, otherwise exponential backoff with jitter; cap attempts and total time; one retry layer only.
- **Resilience:** timeouts, circuit breaker, bulkhead, fallback model, cache or message; hide the provider behind your own interface.

## 5. Embeddings, vector search and RAG (Days 5–8)
> **In one line:** turn text into vectors, find the nearest ones fast, put the best chunks in a grounded prompt with citations, and measure retrieval before blaming the prompt.
>
> **Picture:** a librarian who files every page by meaning, fetches the five most relevant for your question, and makes you cite the page numbers.

- **Embeddings:** fixed-length vectors of meaning; cosine = dot ÷ (|a| × |b|); same model for documents and queries; switching models means re-embedding. ([Day 5](../day-05-embeddings-and-similarity.md))
- **Bag of words vs meaning:** counts miss synonyms; TF-IDF = count × ln(N ÷ df) is good for exact terms; meaning-based vectors put synonyms close.
- **ANN:** exact search is perfect but slow at scale; IVF searches the nearest `probes` lists; HNSW walks a layered graph with an `ef`-sized candidate list (better speed–recall, more memory). Measure recall@k against exact search. ([Day 6](../day-06-vector-databases-and-ann.md))
- **pgvector:** `<->` L2, `<#>` negative inner product, `<=>` cosine distance; the index operator class must match the query operator; filters apply after the ANN scan, so use iterative scans, higher ef_search, partial indexes or partitions.
- **RAG indexing:** parse, chunk (a complete idea, a few hundred tokens, some overlap, with title and heading), embed, store with metadata (document, section, URL, date, tenant, groups). ([Day 7](../day-07-rag-end-to-end.md))
- **RAG answering:** embed the question, top-k with filters from the session, threshold, grounded prompt with numbered sources, generate, check citations; "I don't know" when nothing passes.
- **Quality:** the RAG triad (context relevance, groundedness, answer relevance); golden sets with unanswerable questions; hit rate, recall, precision and MRR. If the right chunk isn't retrieved, no prompt fixes it. ([Day 8](../day-08-rag-quality.md))
- **Hybrid:** BM25 for codes and rare words, vectors for meaning, fused with RRF; a reranker over the top 20–100 raises precision and costs latency.

## 6. Spring AI (Day 9)
> **In one line:** portable model interfaces plus a fluent `ChatClient` whose advisors wrap each call like a stack.
>
> **Picture:** a Spring `RestClient` for models, with interceptors you can stack.

- **Pieces:** `ChatModel`, `EmbeddingModel`, `VectorStore`, the fluent `ChatClient` and advisors. ([Day 9](../day-09-spring-ai-concepts.md))
- **Calling:** build `ChatClient` once from the auto-configured builder; `.prompt().user(...).call().content()`. `call()` only chooses synchronous; the request is sent at `content()`, `chatResponse()` or `entity()`.
- **Advisors:** lower `getOrder()` runs first on the request and last on the response.
- **Memory:** the model is stateless; a conversation id is required; the window keeps 20 messages by default and evicts whole turns.
- **VectorStore:** `add`, `delete`, `similaritySearch(SearchRequest)`; topK 4 and threshold 0.0 by default; filters like `tenant == 'acme' && year >= 2024` come from the session.
- **RAG advisors:** `QuestionAnswerAdvisor` (simple) and `RetrievalAugmentationAdvisor` (modular; refuses on empty context by default). `entity(Type.class)` returns an object: still validate it.

## 7. Tools, agents and MCP (Days 10–11)
> **In one line:** the model asks for a tool call, your code validates and runs it; an agent repeats that loop under limits; MCP standardises how tools, resources and prompts are offered.
>
> **Picture:** a manager who can only write requests on slips; a clerk checks each slip against the rules before doing anything.

- **Tool calling:** the model returns a name and arguments; your code runs it and returns the result; the model never executes anything. ([Day 10](../day-10-tool-calling-and-agents.md))
- **Validate:** the tool exists, required arguments are present, types and ranges are right, no unknown parameters.
- **Agent loop:** until a text answer or a limit; cap steps, time and tokens; trim results; guard against repeats. Prefer workflows when the steps are known.
- **Safety (OWASP LLM06, excessive agency):** fewest and narrowest tools, the user's own permissions, idempotency, human approval; tool results are untrusted data; policy lives in code.
- **MCP:** an open JSON-RPC 2.0 protocol; N × M integrations become N + M; a host has one client per server connection. ([Day 11](../day-11-mcp-basics.md))
- **Features:** tools (model-controlled), resources (application-driven, URI-addressed), prompts (user-controlled); `tools/list` and `tools/call`; protocol errors are JSON-RPC errors, fixable tool failures return `isError: true`.
- **Transports:** stdio (one message per line, logs to stderr) and Streamable HTTP (POST to one endpoint).
- **MCP doesn't enforce security:** trusted servers, least privilege, untrusted descriptions, name disambiguation and approvals are the host's and server's job.

## 8. Guardrails, production and choosing a lever (Days 12–13)
> **In one line:** stack checks around the model and limit what a fooled model can do; fix knowledge with RAG, behaviour with prompting first, and fine-tune only when measured gains pay off.
>
> **Picture:** airport security in layers, then a toolbox where you reach for the cheapest tool that does the job.

- **OWASP LLM Top 10 2025:** injection, sensitive data, supply chain, poisoning, output handling, excessive agency, prompt leakage, vector weaknesses, misinformation, unbounded consumption. ([Day 12](../day-12-guardrails-security-production.md))
- **Layers:** input checks (cheap, bypassable), untrusted content (mark, escape, never let it decide), PII redaction before the model and the logs, output validation and encoding, action limits.
- **Limits:** input size, output tokens, timeouts, rate limits, quotas, spend alerts. Cost: fewer tokens, caching, routing to smaller models. Latency: stream, time out, fall back, retry only idempotent calls.
- **Three levers:** prompting changes instructions, RAG changes the knowledge seen at answer time, fine-tuning changes weights. ([Day 13](../day-13-fine-tuning-vs-rag-vs-prompting.md))
- **Choosing:** knowledge problems → RAG; behaviour and format problems → prompting first, fine-tuning if needed. Start with an evaluation set and a measured baseline; compare on held-out cases.
- **Fine-tuning kinds:** SFT (ideal answers), DPO (preferred vs rejected), LoRA (small adapters), distillation (big teaches small). Overfitting = perfect on training, fooled on new data.

## 9. Designing an AI feature (Day 14 and the mocks)
> **In one line:** requirements and numbers first, two pipelines sharing one index, permissions in the retrieval query, answers only from sources, a golden set gating releases, and planned degraded modes.
>
> **Picture:** an architect's plan that shows the plumbing and the fire exits, not just the rooms.

- **Method:** requirements, estimates (requests a day, tokens per request, cost a day), high-level design, two deep dives, failures and scenarios. ([Day 14](../day-14-ai-feature-system-design.md))
- **Pipelines:** ingestion (sync, hash, atomic replace, deletes) and query (guardrails, memory, rewrite, hybrid retrieval with a permission filter, RRF, rerank, evidence check).
- **Answers:** numbered sources with citations; "I don't know" and handover are good outcomes; personal data comes through authenticated tools, not the document index.
- **Cache key:** normalised question + audience + language + document version; nothing personal.
- **What the mocks add:** a token budget packed by priority ([Mock 1](mock-01.md)); hard filters inside both searches and facts from catalogue fields ([Mock 2](mock-02.md)); map-reduce at speaker turns and grounded action items ([Mock 3](mock-03.md)); read, approve and never tiers plus fingerprinted MCP tools ([Mock 4](mock-04.md)).

## 10. The traps that cost the most
> **In one line:** trusting the model for facts, permissions or actions; skipping measurement; and forgetting limits.
>
> **Picture:** the potholes on a road you drive every day: you know where they are, so you steer around them.

| Trap | Why it hurts | Do this instead |
|---|---|---|
| Permissions written in the prompt | A fooled model ignores them | Filter in the retrieval query from the session |
| Ignoring `finish_reason` = length | Truncated JSON or answers | Check it; raise the limit or shorten the prompt |
| Retrying 400 or quota errors | Wastes money, never succeeds | Retry only 429, 5xx and safe timeouts |
| Different embedding models for documents and queries | Similarity is meaningless | One model; store its name per vector |
| Tuning the prompt when retrieval failed | No prompt fixes a missing chunk | Measure hit rate and recall first |
| Treating tool results and reviews as instructions | Indirect injection | Mark them as data; policy in code |
| No step or token cap on agents | Loops burn money | Cap steps, time and tokens |
| Fine-tuning to add facts | Stale, hard to delete, no citations | RAG for knowledge |
| Averages only in evaluation | Regressions hide | Read every regression on the same set |
| Model states prices or stock | Invented or stale facts | Live fields from code |

## 11. Every-corner checklist (before you say "done")
> **In one line:** ten questions that catch most gaps in an AI feature.
>
> **Picture:** a pilot's pre-flight checklist: boring, short, and it saves the day.

1. Is every fact in the answer from a source or a live field, with a citation?
2. Do permissions and tenant filters come from the session and sit in the query?
3. Is untrusted text (documents, tool results, reviews, logs) marked as data?
4. Is the output validated (schema, links, encoding) before use?
5. Are there limits on input size, output tokens, steps, time and spend?
6. Do risky actions need a person's approval of the exact call?
7. Is personal data redacted before the model and the logs?
8. Is there a golden set with unanswerable and attack cases gating releases?
9. What happens when the model or the vector store is down?
10. Are tokens, latency, finish reason and prompt version logged per feature?

## 12. Interview questions with answers
> **In one line:** ten questions that come up again and again, each with a 20-second answer.
>
> **Picture:** flashcards in your jacket pocket on the way to the interview.

1. **RAG or fine-tuning for company policies?** RAG: fresh facts, permissions, citations and easy deletion.
2. **Why does the same prompt give different answers?** Sampling; even temperature 0 isn't fully deterministic, so test properties.
3. **How do you stop prompt injection?** You can't fully; limit what a fooled model can do: least privilege, approvals, output validation.
4. **How do you measure RAG?** A golden set: retrieval metrics (hit rate, recall, MRR) and answer groundedness, compared version to version.
5. **Why hybrid search?** BM25 finds exact codes and names, vectors find meaning; RRF fuses ranks without tuning.
6. **What does an advisor do in Spring AI?** Wraps the call: changes the request on the way in and the response on the way out, ordered like a stack.
7. **What does MCP give you?** One standard way for hosts to discover and call tools, resources and prompts: N + M instead of N × M.
8. **How do you control LLM cost?** Fewer tokens, caching, smaller models for easy steps, caps and spend alerts.
9. **When is an agent the wrong choice?** When the steps are known; a fixed workflow is cheaper, faster and easier to test.
10. **What's the first thing you check when answers get worse?** Whether retrieval still finds the right chunks, then the prompt version and model version.

## 13. Scenario questions, practice and quick revision
> **In one line:** five scenarios to talk through, four tasks to do, and the whole track in ten lines.
>
> **Picture:** the last lap before the race: a few drills, then rest.

**Scenarios** (full answers in the [scenario bank](ai-engineering-scenarios.md)):
1. Answers cite a policy that was deleted last week: the deletion never reached the index; delete by document id on every update.
2. A user sees another tenant's document: the filter was in the prompt or missing; move it into the retrieval query from the session.
3. Responses are cut off mid-JSON: `finish_reason` is length; raise the output limit or shorten the input, and validate.
4. Costs triple overnight: a prompt change added examples or a loop lost its cap; compare tokens per request by prompt version.
5. The agent restarted a service after reading a log line: indirect injection; writes need approval of the exact call.

**Practice tasks:**
1. In `AiNapkin`, double the prompt length and halve the output price. Predict the cost per request, then run it.
2. Without notes, draw the RAG query pipeline from Section 9 and name one failure per box.
3. Take [Quiz 4](quiz-04.md) Part D and explain each flaw in one sentence.
4. Pick one mock and do Rounds 2 and 3 in 20 minutes, out loud.

**Quick revision:**
- LLMs predict tokens; they are great with language and risky with facts, so code supplies facts and checks output.
- A token is about 4 characters; cost = input and output tokens × prices; the prompt size is the cost lever.
- Prompts: role, task, context, rules, format, examples, escape hatch; validate structured output.
- API calls: secret key on the backend, timeouts, check `finish_reason`, retry only safe errors.
- Embeddings + ANN find meaning; BM25 finds exact terms; RRF fuses them.
- RAG: chunk, embed, filter by the session, ground, cite, say "I don't know".
- Measure retrieval first; no prompt fixes a missing chunk.
- Tools and agents: the model asks, your code decides, under caps and approvals; MCP standardises the offer.
- Guardrails in layers; injection can't be fully stopped, so limit the damage.
- Knowledge → RAG, behaviour → prompting first, fine-tuning only when the numbers say so.

---

**Next:** the [scenario bank](ai-engineering-scenarios.md), then the [revision plan](revision-plan.md).
