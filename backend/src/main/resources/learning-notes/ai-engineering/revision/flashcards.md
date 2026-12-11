# AI Engineering Flashcards (cumulative)

**How to use:** read the question, say your answer out loud (or write it), then open the answer. Mark the ones you missed and come back to them tomorrow (spaced repetition: you remember best what you almost forgot).

Answers are hidden inside ▶ **Answer** arrows (GitHub, VS Code preview and Obsidian fold them; a plain editor shows them directly below the question).

_Built from the interview sections, quick revisions and practice sets of every AI engineering day note. Extended as new notes are added._

**Total cards: 210**

## AI Engineering Day 1: What AI, ML and LLMs are
> **In one line:** recall the basic words: model, parameters, training, inference, tokens and context windows.
>
> **Picture:** the first page of a new language course: the words everything else is built from.

_Source: `day-01-what-ai-ml-llms-are.md` and `day-01-practice-problems.md`_

**1. How do AI, ML, deep learning and LLMs relate?**
<details><summary>Answer</summary>

Circles inside circles: AI is any "smart" behaviour; ML is AI that learns from examples; deep learning is ML with many-layer neural networks; LLMs are deep learning models for text that predict the next token.

</details>

**2. What is a model's "parameters"?**
<details><summary>Answer</summary>

The numbers inside the model that training adjusts. A 7B model has about 7 billion; at 16 bits each that is 14 GB of weights.

</details>

**3. Training vs inference?**
<details><summary>Answer</summary>

Training adjusts the parameters from data: rare, slow, very expensive, done by providers. Inference uses the fixed parameters to answer each request: what an API call pays for, per token.

</details>

**4. What does one gradient-descent step do?**
<details><summary>Answer</summary>

Compute the error on the examples, work out which way each parameter should move to reduce it (the gradient), and move each a small step (the learning rate) that way. In Day 1, one step took w from 0 to 1.75 and b from 0 to 0.6.

</details>

**5. What happens if the learning rate is too big?**
<details><summary>Answer</summary>

The parameters overshoot and the loss grows every step (divergence); too small and training crawls.

</details>

**6. How much memory do a model's weights need?**
<details><summary>Answer</summary>

Parameters × bytes per parameter: 4 (fp32), 2 (fp16), 1 (int8), 0.5 (int4). A 7B model: 28 / 14 / 7 / 3.5 GB.

</details>

**7. What are the rough compute rules for training and inference?**
<details><summary>Answer</summary>

Training ≈ 6 × parameters × training tokens operations; generating one token ≈ 2 × parameters operations (approximations).

</details>

**8. What is a token, and the English rule of thumb?**
<details><summary>Answer</summary>

The unit an LLM reads and writes: a word, part of a word, a character or punctuation. In English 1 token ≈ 4 characters ≈ ¾ of a word; 100 tokens ≈ 75 words (OpenAI Help Center).

</details>

**9. Why can the same text have different token counts?**
<details><summary>Answer</summary>

Each model family has its own tokenizer and vocabulary; spaces and capitals change tokens too; other languages and code use more tokens per word. Anthropic's newer tokenizer makes about 30% more tokens than its older one.

</details>

**10. What is a context window?**
<details><summary>Answer</summary>

The most tokens one request can hold, input plus output: the model's working memory, not its knowledge. The maximum output is a separate limit.

</details>

**11. How do you keep a long chat inside the window?**
<details><summary>Answer</summary>

Keep the system prompt and the newest turns that fit after reserving room for the answer, stopping at the first older turn that doesn't fit; summarise or store older facts separately.

</details>

**12. What do pretraining, fine-tuning and RLHF each do?**
<details><summary>Answer</summary>

Pretraining teaches next-token prediction on a huge corpus (a base model that continues text); fine-tuning on examples and RLHF on human rankings turn it into an assistant that follows instructions.

</details>

**13. What is a knowledge cutoff?**
<details><summary>Answer</summary>

The date the training data ends; later facts must be given in the prompt (for example by retrieval).

</details>

**14. Is an LLM deterministic at temperature 0?**
<details><summary>Answer</summary>

No. Anthropic's glossary says results are not fully deterministic even at temperature 0, so tests should check properties, not exact text.

</details>

**15. Why are reasoning-model bills higher than the visible answer suggests?**
<details><summary>Answer</summary>

Their hidden reasoning tokens count as output tokens and are billed as output.

</details>

## AI Engineering Day 2: How LLMs generate text
> **In one line:** recall the generation loop, softmax, temperature, top-k/top-p, sampling, stopping and finish_reason.
>
> **Picture:** the control panel of a text machine: knobs for surprise, a cut-off switch and a stop button.

_Source: `day-02-how-llms-generate-text.md` and `day-02-practice-problems.md`_

**16. Describe the generation loop in one sentence.**
<details><summary>Answer</summary>

Score every token in the vocabulary, turn scores into probabilities with softmax, pick one token, append it to the input, and repeat until a stop sequence, the end token or the token limit.

</details>

**17. What is the softmax formula?**
<details><summary>Answer</summary>

p_i = e^(z_i) ÷ Σ e^(z_j). Subtract the largest logit first so nothing overflows; the result is the same.

</details>

**18. A logit gap of 2 means what probability ratio?**
<details><summary>Answer</summary>

e² ≈ 7.4 times. With logits 4.0, 2.0, 1.5, −1.0 the top token gets 0.8169.

</details>

**19. What does temperature do mathematically?**
<details><summary>Answer</summary>

Divides every logit by T before softmax. T < 1 sharpens (safer, more repetitive), T > 1 flattens (varied, more errors), T = 0 means greedy.

</details>

**20. What is OpenAI's temperature range and default?**
<details><summary>Answer</summary>

0 to 2, default 1. Change temperature or top_p, not both.

</details>

**21. Top-k vs top-p?**
<details><summary>Answer</summary>

Top-k keeps a fixed number of the most likely tokens. Top-p keeps the smallest set whose probability reaches p, so it shrinks when the model is confident and grows when it's unsure.

</details>

**22. Why does greedy decoding repeat itself?**
<details><summary>Answer</summary>

The same context always gives the same top token, so a loop like "the cat ate the cat ate…" never breaks. Penalties or sampling help.

</details>

**23. How does sampling pick a token?**
<details><summary>Answer</summary>

Draw a uniform random number and walk the cumulative probabilities until passing it; each token wins in proportion to its probability.

</details>

**24. Is temperature 0 or a seed fully deterministic on a hosted API?**
<details><summary>Answer</summary>

No. Providers say output can still vary; seeds are best effort. Test properties, not exact text, and store outputs you must replay.

</details>

**25. What does finish_reason "length" mean?**
<details><summary>Answer</summary>

The token limit cut the answer off. Never parse it as complete (half a JSON object won't parse); raise the limit, shorten the format or continue.

</details>

**26. Name the main finish_reason values.**
<details><summary>Answer</summary>

stop (end token or stop sequence), length (token limit), content_filter (withheld), tool_calls (the model wants a tool run).

</details>

**27. Why check stop sequences on the text, not per token?**
<details><summary>Answer</summary>

A stop sequence can span tokens ("\n" + "City"). And if two complete together, cut at the earliest position.

</details>

**28. What do logprobs tell you?**
<details><summary>Answer</summary>

How sure the model was about each token: −0.01 ≈ 99%, −2.3 ≈ 10%. Useful for flagging low-confidence fields.

</details>

**29. What does frequency_penalty do?**
<details><summary>Answer</summary>

Lowers the scores of tokens that already appeared, in proportion to how often, to reduce repetition. Range −2 to 2.

</details>

**30. Does a lower temperature make answers more correct?**
<details><summary>Answer</summary>

More consistent, not more correct: if the most likely answer is wrong, T = 0 gives it every time. Grounding and validation improve correctness.

</details>

## AI Engineering Day 3: Prompt engineering
> **In one line:** recall roles, prompt parts, few-shot, structured output and prompt injection defences.
>
> **Picture:** a briefing pack for a new temp worker, plus the locks on the doors they can't open.

_Source: `day-03-prompt-engineering.md` and `day-03-practice-problems.md`_

**31. What do developer/system, user and assistant messages carry?**
<details><summary>Answer</summary>

Developer (system on older models): the app's instructions. User: the person's input. Assistant: the model's earlier replies, resent as history, because the model remembers nothing between calls.

</details>

**32. Name the six parts of a good prompt.**
<details><summary>Answer</summary>

Role, task, context, rules (including what to do when unsure), output format, and examples when helpful.

</details>

**33. What is an escape hatch in a prompt?**
<details><summary>Answer</summary>

An allowed answer for inputs that fit nothing, like the label `other` or "I don't know", so the model doesn't force a bad fit.

</details>

**34. Zero-shot vs few-shot?**
<details><summary>Answer</summary>

Zero-shot gives instructions only; few-shot adds worked examples. Examples teach format and tricky cases but cost tokens on every call.

</details>

**35. What is dynamic few-shot?**
<details><summary>Answer</summary>

Keeping a bank of labelled examples and putting only the k most similar to the current input into the prompt.

</details>

**36. Why use Matcher.quoteReplacement when filling templates?**
<details><summary>Answer</summary>

A `$` or `\` in the value would otherwise be read as a group reference or escape, throwing an error or corrupting the prompt.

</details>

**37. JSON mode vs Structured Outputs?**
<details><summary>Answer</summary>

JSON mode guarantees valid JSON only (and you must mention JSON in the prompt). Structured Outputs guarantees the reply matches your schema. OpenAI recommends Structured Outputs.

</details>

**38. With Structured Outputs, what must your code still handle?**
<details><summary>Answer</summary>

Refusals, cut-off replies (`length` / incomplete), API errors, and business rules the schema can't express (totals, dates, ids).

</details>

**39. What is prompt injection, direct and indirect?**
<details><summary>Answer</summary>

Input that overrides your instructions. Direct: in the user's message. Indirect: hidden in content the model reads (web pages, emails, files, RAG documents). OWASP LLM01.

</details>

**40. Why aren't phrase filters enough against injection?**
<details><summary>Answer</summary>

They miss translated, encoded (Base64) or split attacks and block innocent text. They're tripwires, not walls.

</details>

**41. What is the strongest defence against prompt injection?**
<details><summary>Answer</summary>

Limit what the model can do in code: least privilege with the user's identity from the session, human approval for risky actions, and output validation.

</details>

**42. Where should a tool's customer id come from?**
<details><summary>Answer</summary>

The login session, never the prompt or the model's arguments alone.

</details>

**43. Should the system prompt hold secrets?**
<details><summary>Answer</summary>

No. Assume it can leak; keep keys, internal URLs and other users' data out of it.

</details>

**44. How do you test a prompt change?**
<details><summary>Answer</summary>

Run old and new on a fixed test set with automatic checks, including attack cases; compare; roll out behind a flag; log the prompt version per call.

</details>

**45. When should you ask for step-by-step reasoning?**
<details><summary>Answer</summary>

For multi-step maths or logic. Keep the final answer parseable, and remember reasoning tokens are billed.

</details>

## AI Engineering Day 4: Calling LLM APIs from Java
> **In one line:** recall the request and response, streaming, cost, retries, rate limits and resilience.
>
> **Picture:** the order slip, the receipt, the "please wait" sign and the backup kitchen.

_Source: `day-04-calling-llm-apis-from-java.md` and `day-04-practice-problems.md`_

**46. What does a chat completion request contain?**
<details><summary>Answer</summary>

POST with `Authorization: Bearer <key>` and JSON: model, messages with roles, and settings (temperature, max tokens, response format, stream).

</details>

**47. Which three things do you read from every response?**
<details><summary>Answer</summary>

The content, `finish_reason` (is it complete?) and `usage` (tokens for logging and cost).

</details>

**48. What does a streamed response look like?**
<details><summary>Answer</summary>

Server-sent events: `data: {chunk with a delta}` lines separated by blank lines, `:` comment keep-alives, ending with `data: [DONE]`. Usage arrives in a final chunk if you ask for it.

</details>

**49. Why stream?**
<details><summary>Answer</summary>

Users see words after the time to first token instead of waiting for the full answer; total time is the same.

</details>

**50. How do you compute the cost of a call?**
<details><summary>Answer</summary>

Uncached input × input price + cached input × cached price + output × output price, all per million tokens.

</details>

**51. Which errors do you retry?**
<details><summary>Answer</summary>

429 rate limits, 5xx such as 503 overload, and timeouts only for idempotent requests.

</details>

**52. Which errors must never be retried?**
<details><summary>Answer</summary>

400, 401, 403, 404 and quota or billing errors: the same request fails again or needs a person.

</details>

**53. What is exponential backoff with full jitter?**
<details><summary>Answer</summary>

Wait a random time between 0 and min(cap, base × 2^(attempt−1)); honour Retry-After as a minimum when present; cap attempts and total time.

</details>

**54. Why add jitter?**
<details><summary>Answer</summary>

Without it, many clients retry at the same instant and fail together again (a retry storm).

</details>

**55. What are RPM and TPM, and what counts?**
<details><summary>Answer</summary>

Requests and tokens per minute per org/project and model; failed requests count, and the token estimate uses the larger of max_tokens and the request's estimated tokens.

</details>

**56. Why set max_tokens close to the real answer length?**
<details><summary>Answer</summary>

It caps runaway answers and frees rate-limit room: 2,000 + 300 instead of 2,000 + 1,000 tokens gives 30% more requests per minute.

</details>

**57. Where do API keys live?**
<details><summary>Answer</summary>

In a secret store on the backend, never in code, browsers or logs; rotated and scoped.

</details>

**58. What timeouts does an LLM call need?**
<details><summary>Answer</summary>

Connect (a few seconds), request (sized to answer length) and, for streams, an idle timeout between chunks.

</details>

**59. What is Little's law used for here?**
<details><summary>Answer</summary>

In-flight calls = rate × duration (20/s × 6 s = 120), which sizes thread pools and bulkheads.

</details>

**60. Why hide the provider behind your own interface?**
<details><summary>Answer</summary>

To swap models or providers via config, add logging and limits in one place, and test adapters separately.

</details>

## AI Engineering Day 5: Embeddings and vector similarity
> **In one line:** recall what embeddings are, cosine similarity, TF-IDF, semantic search and the size and cost rules.
>
> **Picture:** a meaning map where every sentence gets a pin.

_Source: `day-05-embeddings-and-similarity.md` and `day-05-practice-problems.md`_

**61. What is an embedding?**
<details><summary>Answer</summary>

A fixed-length vector of numbers from an embedding model that represents a text's meaning; related texts get nearby vectors.

</details>

**62. What is the cosine similarity formula?**
<details><summary>Answer</summary>

cos = (a · b) ÷ (|a| × |b|). 1 = same direction, 0 = unrelated, −1 = opposite. It ignores length.

</details>

**63. When does cosine equal the dot product?**
<details><summary>Answer</summary>

When both vectors are normalised to length 1; then distance gives the same ranking too (d² = 2 − 2cos).

</details>

**64. Why does bag of words fail on "Refund my order" vs "I want my money back"?**
<details><summary>Answer</summary>

It only counts exact words; the two share none, so similarity is 0 even though they mean the same.

</details>

**65. What is TF-IDF?**
<details><summary>Answer</summary>

count in the document × ln(N ÷ df). Words in every document weigh 0; rare repeated words weigh most.

</details>

**66. When is keyword search better than embeddings?**
<details><summary>Answer</summary>

For exact identifiers: order numbers, error codes, product names. Hybrid search combines both.

</details>

**67. Describe semantic search in four steps.**
<details><summary>Answer</summary>

Embed documents once and store; embed the query with the same model; compute similarity with stored vectors; return the top k.

</details>

**68. Can you mix vectors from two embedding models?**
<details><summary>Answer</summary>

No. Each model has its own space; switching models means re-embedding everything.

</details>

**69. How big are OpenAI's current embeddings by default?**
<details><summary>Answer</summary>

1,536 numbers for text-embedding-3-small and 3,072 for -3-large; `dimensions` can shorten them. Max input 8,192 tokens.

</details>

**70. How do you estimate vector storage?**
<details><summary>Answer</summary>

Count × dimensions × bytes per number: 1M × 1,536 × 4 ≈ 6.1 GB raw, plus index overhead.

</details>

**71. What must you do after slicing a vector shorter yourself?**
<details><summary>Answer</summary>

Normalise it again (or ask the API for fewer dimensions).

</details>

**72. Why is brute-force search slow at scale?**
<details><summary>Answer</summary>

One dot product per stored vector: 1M × 1,536 ≈ 1.5 billion multiply-adds per query.

</details>

**73. Is a cosine score a probability?**
<details><summary>Answer</summary>

No. It ranks; thresholds must be tuned per model on labelled data, and scores aren't comparable across models.

</details>

**74. Where are embeddings weak?**
<details><summary>Answer</summary>

Negation, exact identifiers, very short texts, and "similar" isn't "correct".

</details>

**75. How do you check two vectors are near-duplicates exactly with integers?**
<details><summary>Answer</summary>

Require dot ≥ 0 and dot² × 10000 ≥ t² × |a|² × |b|² for a threshold of t%; squaring hides the sign, so check it first.

</details>

## AI Engineering Day 6: Vector databases and ANN search
> **In one line:** recall exact vs ANN search, recall@k, IVF, HNSW, pgvector and filtering.
>
> **Picture:** a library shelved by meaning, with signs and corridors so you never walk every aisle.

_Source: `day-06-vector-databases-and-ann.md` and `day-06-practice-problems.md`_

**76. Why do vector databases use ANN instead of exact search?**
<details><summary>Answer</summary>

Exact search compares with every vector, too slow at millions; ANN checks a promising subset in milliseconds and may miss a few neighbours.

</details>

**77. What is recall@k?**
<details><summary>Answer</summary>

True top-k found ÷ k, measured against exact search on test queries.

</details>

**78. How does IVF search?**
<details><summary>Answer</summary>

Vectors are clustered into lists; the query searches only the `probes` nearest lists. Border points can be missed; probes = lists is exact.

</details>

**79. How does HNSW search?**
<details><summary>Answer</summary>

A layered neighbour graph: long jumps on top layers, then a greedy walk on the bottom layer keeping an ef-sized candidate list.

</details>

**80. Why does a bigger ef_search improve recall?**
<details><summary>Answer</summary>

The search keeps more alternatives, so it can escape dead ends; it costs more expansions (slower).

</details>

**81. HNSW vs IVFFlat?**
<details><summary>Answer</summary>

HNSW: better speed–recall, no training, slower builds, more memory. IVFFlat: faster builds, less memory, needs data first, lower recall.

</details>

**82. pgvector HNSW defaults?**
<details><summary>Answer</summary>

m = 16, ef_construction = 64, hnsw.ef_search = 40.

</details>

**83. IVFFlat starting points in pgvector?**
<details><summary>Answer</summary>

lists = rows ÷ 1000 up to 1M rows, √rows above; probes ≈ √lists; build after loading data.

</details>

**84. Name pgvector's distance operators.**
<details><summary>Answer</summary>

`<->` L2, `<#>` negative inner product, `<=>` cosine distance, `<+>` L1.

</details>

**85. How do you get cosine similarity from `<=>`?**
<details><summary>Answer</summary>

1 − (embedding <=> query).

</details>

**86. Why might an index not be used?**
<details><summary>Answer</summary>

Operator class mismatch (cosine index, L2 query) or no ORDER BY … LIMIT.

</details>

**87. Why do filters starve ANN results?**
<details><summary>Answer</summary>

The filter runs after ~ef_search candidates: 10% selectivity × 40 ≈ 4 rows.

</details>

**88. Fixes for selective filters?**
<details><summary>Answer</summary>

Iterative index scans, higher ef_search, filter-first exact search, partial indexes, partitioning.

</details>

**89. Dimension limits for pgvector indexes?**
<details><summary>Answer</summary>

`vector` up to 2,000 dimensions, `halfvec` up to 4,000.

</details>

**90. Where must the tenant filter come from?**
<details><summary>Answer</summary>

The authenticated session in code, never the user's text or the model.

</details>

## AI Engineering Day 7: RAG end to end
> **In one line:** retrieval-augmented generation: chunking, retrieval with permissions, grounded prompts, citations, ingestion.
>
> **Picture:** an open-book exam where the clerk fetches the right pages and you must quote them.

_Source: `day-07-rag-end-to-end.md` and `day-07-practice-problems.md`_

**91. What is RAG?**
<details><summary>Answer</summary>

Retrieval-augmented generation: at question time, retrieve relevant chunks of your own documents and put them in the prompt so the model answers from them with citations.

</details>

**92. What are the two halves of a RAG system?**
<details><summary>Answer</summary>

Indexing (parse, chunk, embed, store with metadata) and answering (embed question, retrieve with filters, threshold, grounded prompt, generate, check citations).

</details>

**93. Why not put all documents in the prompt?**
<details><summary>Answer</summary>

Context limits, cost and latency grow with tokens, long contexts are used less reliably, and per-user permissions can't be enforced.

</details>

**94. What is chunk overlap for?**
<details><summary>Answer</summary>

Repeating a few words between neighbouring chunks so a fact crossing a boundary appears whole in at least one chunk.

</details>

**95. Size 8, overlap 2: how far apart do chunks start?**
<details><summary>Answer</summary>

6 words (size − overlap).

</details>

**96. How many 500-token chunks with 100 overlap does a 3,000-token document give?**
<details><summary>Answer</summary>

8 (starts 0, 400, …, 2,800).

</details>

**97. Where must the permission filter be applied?**
<details><summary>Answer</summary>

At retrieval time, from the logged-in user's session, so forbidden chunks are never scored, sent or cited.

</details>

**98. How do you stop answers to questions the documents don't cover?**
<details><summary>Answer</summary>

A relevance score threshold, an "I don't know" phrase in the prompt rules, and checking citations afterwards.

</details>

**99. What order goes into a grounded prompt?**
<details><summary>Answer</summary>

Rules first, then numbered labelled sources in delimiters (marked as data), best first within a token budget, then the question.

</details>

**100. Why only whole chunks under the budget?**
<details><summary>Answer</summary>

A cut chunk may lose the very sentence that answers the question and can't be cited cleanly.

</details>

**101. What does a cheap citation check verify?**
<details><summary>Answer</summary>

Each claim cites a source id that was sent, and that source contains at least half the claim's key words.

</details>

**102. Why is word overlap not proof of support?**
<details><summary>Answer</summary>

It can't see negation, changed numbers or meaning; use an LLM judge for stronger checks.

</details>

**103. What must happen when a document is deleted?**
<details><summary>Answer</summary>

Delete all its chunks from the index immediately so it stops being quoted.

</details>

**104. Why prepend title and heading to chunks?**
<details><summary>Answer</summary>

So each chunk makes sense alone ("it must be approved" becomes "Expense policy > Approvals: it must be approved").

</details>

**105. What is indirect prompt injection in RAG?**
<details><summary>Answer</summary>

Instructions hidden in retrieved documents; treat source text as data, label it, and restrict who can edit indexed sources.

</details>

## AI Engineering Day 8: RAG quality
> **In one line:** measuring and improving RAG: golden sets, retrieval metrics, groundedness, BM25, hybrid search with RRF, reranking, regression gates.
>
> **Picture:** a school inspection checking the books picked, the facts copied and the question answered.

_Source: `day-08-rag-quality.md` and `day-08-practice-problems.md`_

**106. What is the RAG triad?**
<details><summary>Answer</summary>

Context relevance (right chunks retrieved), groundedness (answer sticks to them), answer relevance (answers the question asked).

</details>

**107. What is a golden set?**
<details><summary>Answer</summary>

Real test questions with labelled relevant documents and reference answers, including unanswerable ones, versioned.

</details>

**108. Hit rate@k vs recall@k?**
<details><summary>Answer</summary>

Hit rate: share of questions with at least one relevant chunk in the top k. Recall: share of all relevant chunks found in the top k.

</details>

**109. What is MRR?**
<details><summary>Answer</summary>

Mean reciprocal rank: the average of 1 ÷ rank of the first relevant result (0 if none).

</details>

**110. First relevant chunk at rank 2: reciprocal rank?**
<details><summary>Answer</summary>

0.5.

</details>

**111. Why measure retrieval before tuning the prompt?**
<details><summary>Answer</summary>

If the right chunk isn't retrieved, no prompt or model change can produce a grounded answer.

</details>

**112. Name three cheap hallucination checks.**
<details><summary>Answer</summary>

Claim not covered by any source sentence, numbers that differ from the source, flipped negation.

</details>

**113. What does BM25's IDF do?**
<details><summary>Answer</summary>

Gives rare words more weight: ln(1 + (N − n + 0.5) ÷ (n + 0.5)).

</details>

**114. What do k1 and b control in BM25?**
<details><summary>Answer</summary>

k1: how quickly repeated words saturate; b: how strongly long documents are penalised.

</details>

**115. Why hybrid search?**
<details><summary>Answer</summary>

Keywords find exact codes and names; vectors find meaning and synonyms; together they raise recall.

</details>

**116. RRF formula and default constant?**
<details><summary>Answer</summary>

Sum over lists of 1 ÷ (k + rank), rank from 1; k = 60 by default in Elasticsearch.

</details>

**117. Why RRF instead of adding scores?**
<details><summary>Answer</summary>

BM25 and cosine scores have different scales; RRF uses only ranks and needs no tuning.

</details>

**118. What does a reranker do?**
<details><summary>Answer</summary>

A slower, precise model (cross-encoder) re-scores the top 20–100 candidates so the best few go into the prompt.

</details>

**119. Recall@50 high but recall@5 low: what helps?**
<details><summary>Answer</summary>

A reranker: the right chunk is found but ranked too low.

</details>

**120. Why read regressions, not just averages?**
<details><summary>Answer</summary>

A better average can hide important questions that broke.

</details>

## AI Engineering Day 9: Spring AI concepts
> **In one line:** ChatClient, advisors, chat memory, VectorStore, RAG advisors, structured output and production habits in Spring AI.
>
> **Picture:** a universal travel adaptor: one plug in your code, a socket per provider.

_Source: `day-09-spring-ai-concepts.md` and `day-09-practice-problems.md`_

**121. ChatModel vs ChatClient?**
<details><summary>Answer</summary>

ChatModel is the low-level provider interface (Prompt in, ChatResponse out); ChatClient is the fluent high-level API with defaults, advisors, tools and entity conversion.

</details>

**122. When does a ChatClient request actually reach the model?**
<details><summary>Answer</summary>

At content(), chatResponse(), entity() or responseEntity(); call() only selects synchronous mode.

</details>

**123. What is an advisor?**
<details><summary>Answer</summary>

An interceptor around each model call that can change the request, call the next advisor, and inspect or change the response.

</details>

**124. How are advisors ordered?**
<details><summary>Answer</summary>

By getOrder(): lower values run first on the request and last on the response, like a stack.

</details>

**125. Why put the memory advisor before the RAG advisor?**
<details><summary>Answer</summary>

So retrieval can use the conversation history (for follow-up questions).

</details>

**126. What must every call using a memory advisor pass?**
<details><summary>Answer</summary>

The conversation id parameter (MemoryAdvisor.CONVERSATION_ID); there is no default.

</details>

**127. MessageWindowChatMemory default window and eviction rule?**
<details><summary>Answer</summary>

20 messages; system messages kept; whole turns evicted, oldest first.

</details>

**128. SearchRequest defaults?**
<details><summary>Answer</summary>

topK 4 and similarity threshold 0.0 (accept all); optional filter expression.

</details>

**129. Example portable filter expression?**
<details><summary>Answer</summary>

tenant == 'acme' && year >= 2024 (values from the session, never from user text).

</details>

**130. QuestionAnswerAdvisor vs RetrievalAugmentationAdvisor?**
<details><summary>Answer</summary>

QA: one vector search plus a template. RAA: modular (query transformers, retriever, augmenter); refuses on empty context by default.

</details>

**131. What does entity(Ticket.class) do?**
<details><summary>Answer</summary>

Adds JSON-schema format instructions from the type to the prompt and converts the reply into the object; still validate it.

</details>

**132. Why not keep chat memory in memory in production?**
<details><summary>Answer</summary>

It's lost on restart and not shared across instances; use the JDBC (or another persistent) repository.

</details>

**133. What does streaming need in Spring AI?**
<details><summary>Answer</summary>

The reactive stack (WebFlux); stream().content() returns a Flux of text.

</details>

**134. How do you unit-test Spring AI code?**
<details><summary>Answer</summary>

With a fake ChatModel returning fixed replies; run the golden set against the real model separately.

</details>

**135. Blocking calls: 50 rps × 4 s latency = ?**
<details><summary>Answer</summary>

200 requests in flight (Little's law): consider virtual threads or the reactive stack.

</details>

## AI Engineering Day 10: Tool calling and agents
> **In one line:** tool definitions, the tool-call round trip, argument validation, the agent loop and its guards, error feedback, safe actions, parallel calls, token growth.
>
> **Picture:** a manager on the phone who can only ask her assistant to look things up and act.

_Source: `day-10-tool-calling-and-agents.md` and `day-10-practice-problems.md`_

**136. What is tool calling?**
<details><summary>Answer</summary>

The model replies with a request to call a described function with arguments; your app runs it and sends the result back.

</details>

**137. Who executes a tool?**
<details><summary>Answer</summary>

Your application; the model only requests it and never gets direct access to your APIs.

</details>

**138. What does a tool definition contain?**
<details><summary>Answer</summary>

Name, description and a JSON schema of parameters.

</details>

**139. What is an agent?**
<details><summary>Answer</summary>

A model in a loop choosing tools step by step until it can answer or a limit is reached.

</details>

**140. Name four agent loop guards.**
<details><summary>Answer</summary>

Step limit, time limit, token budget, repeat-failing-call guard (plus a safe fallback).

</details>

**141. Which tool errors go back to the model?**
<details><summary>Answer</summary>

Fixable ones (bad format, not found, denied) as short actionable messages; outages and bugs are handled in code.

</details>

**142. Spring AI default for tool exceptions?**
<details><summary>Answer</summary>

RuntimeException messages go back to the model; checked exceptions are re-thrown.

</details>

**143. Where must user and tenant ids for tools come from?**
<details><summary>Answer</summary>

The session (ToolContext), never from the model's arguments.

</details>

**144. What is OWASP LLM06?**
<details><summary>Answer</summary>

Excessive agency: too many tools, too much functionality or permission, too much autonomy.

</details>

**145. How do you make a refund tool safe?**
<details><summary>Answer</summary>

Ownership check, cap at order total, idempotency key, auto limit with human approval above it, daily cap.

</details>

**146. When prefer a workflow over an agent?**
<details><summary>Answer</summary>

When the steps are known in advance: cheaper, faster, predictable, testable.

</details>

**147. What are parallel tool calls?**
<details><summary>Answer</summary>

Several independent calls in one turn, run concurrently; latency ≈ the slowest call.

</details>

**148. Why do agent costs grow quickly?**
<details><summary>Answer</summary>

Each step re-sends the whole conversation, so total input grows roughly with the square of the steps.

</details>

**149. 98% per step over 10 steps?**
<details><summary>Answer</summary>

0.98^10 ≈ 81.7% chance of no failed step.

</details>

**150. How do you evaluate an agent?**
<details><summary>Answer</summary>

Outcome plus trajectory: right tools, valid arguments, sensible order, no forbidden actions, within budget.

</details>

## AI Engineering Day 11: MCP basics
> **In one line:** why a standard, hosts/clients/servers, tools/resources/prompts, JSON-RPC messages, stdio and Streamable HTTP, version negotiation, security, Spring AI MCP.
>
> **Picture:** a USB-C port for AI apps: one plug shape for many devices.

_Source: `day-11-mcp-basics.md` and `day-11-practice-problems.md`_

**151. What is MCP?**
<details><summary>Answer</summary>

An open protocol, based on JSON-RPC 2.0, that standardises how AI applications connect to tools, data and prompt templates offered by separate servers.

</details>

**152. Which problem does MCP solve?**
<details><summary>Answer</summary>

N apps × M systems custom integrations become N + M pieces: each app speaks MCP once and each system gets one server.

</details>

**153. Host, client and server?**
<details><summary>Answer</summary>

The host is the AI application; it holds one client per connection; each client talks to one server.

</details>

**154. Who controls tools, resources and prompts?**
<details><summary>Answer</summary>

Tools are model-controlled, resources are application-driven, prompts are user-controlled.

</details>

**155. Which methods list and call tools?**
<details><summary>Answer</summary>

tools/list returns names, descriptions and input schemas; tools/call sends a name and arguments.

</details>

**156. Protocol error or tool execution error: unknown tool name?**
<details><summary>Answer</summary>

Protocol error (JSON-RPC error such as -32602).

</details>

**157. Protocol error or tool execution error: an invalid date the model can fix?**
<details><summary>Answer</summary>

Tool execution error: a result with isError true and an actionable message.

</details>

**158. How does the stdio transport frame messages?**
<details><summary>Answer</summary>

The host starts the server as a subprocess; one JSON-RPC message per line on stdin/stdout; logs go to stderr.

</details>

**159. How does Streamable HTTP work?**
<details><summary>Answer</summary>

Each client message is an HTTP POST to one MCP endpoint; the server replies with JSON or an SSE stream.

</details>

**160. How are versions negotiated in the 2026-07-28 revision?**
<details><summary>Answer</summary>

Each request carries its version in _meta; an unsupported version gets error -32022 with the supported list; the client retries with a mutual version.

</details>

**161. What did older revisions use instead?**
<details><summary>Answer</summary>

An initialize handshake at the start of the connection (legacy).

</details>

**162. What is tool poisoning?**
<details><summary>Answer</summary>

Hidden instructions in a tool's description or metadata that try to steer the model; descriptions are untrusted.

</details>

**163. How do you handle two servers that both offer search?**
<details><summary>Answer</summary>

Disambiguate the names (for example prefix with the server) and show the server in approval prompts.

</details>

**164. Does MCP enforce security itself?**
<details><summary>Answer</summary>

No. Hosts and servers must enforce consent, least privilege, approval and access control.

</details>

**165. How do you expose a Spring method as an MCP tool?**
<details><summary>Answer</summary>

Annotate a bean method with @McpTool (and parameters with @McpToolParam) using the Spring AI MCP server starter.

</details>

## AI Engineering Day 12: Guardrails, security and production
> **In one line:** OWASP LLM Top 10 2025, input checks, untrusted content, PII redaction, output checks, limits, cost, latency and fallbacks.
>
> **Picture:** airport security: several independent checks so one failure doesn't open the plane.

_Source: `day-12-guardrails-security-production.md` and `day-12-practice-problems.md`_

**166. Name the OWASP Top 10 for LLM Applications 2025.**
<details><summary>Answer</summary>

Prompt injection, sensitive information disclosure, supply chain, data and model poisoning, improper output handling, excessive agency, system prompt leakage, vector and embedding weaknesses, misinformation, unbounded consumption.

</details>

**167. What is a guardrail?**
<details><summary>Answer</summary>

A check in code around the model: on input, on untrusted content, on output, on actions and on usage limits.

</details>

**168. Direct vs indirect prompt injection?**
<details><summary>Answer</summary>

Direct comes from the user's message; indirect is hidden in content the model reads, such as documents, web pages or tool results.

</details>

**169. Can prompt injection be fully prevented?**
<details><summary>Answer</summary>

No known fool-proof method; limit the damage with least privilege, code-enforced policies, output validation and approval.

</details>

**170. Why normalise input before phrase checks?**
<details><summary>Answer</summary>

To catch case, spacing and leetspeak variants such as "Ign0re   prev1ous".

</details>

**171. How do you include retrieved text safely in a prompt?**
<details><summary>Answer</summary>

Wrap it in markers as data, escape characters that could close the markers, flag suspicious text, and never let it decide actions.

</details>

**172. Why use the Luhn check when redacting cards?**
<details><summary>Answer</summary>

So random long numbers like order ids aren't redacted as cards.

</details>

**173. Where must PII always be redacted?**
<details><summary>Answer</summary>

In logs and traces; ideally before the model too when it doesn't need the value.

</details>

**174. What is improper output handling?**
<details><summary>Answer</summary>

Using model output downstream without validation or encoding, causing XSS, SQL injection or command execution.

</details>

**175. Why remove images to unknown hosts from model output?**
<details><summary>Answer</summary>

The browser fetches image URLs automatically, which can send conversation data to an attacker.

</details>

**176. What is a canary in a system prompt?**
<details><summary>Answer</summary>

A random marker whose appearance in output reveals that the system prompt is leaking.

</details>

**177. What is denial of wallet?**
<details><summary>Answer</summary>

Abuse that runs up your pay-per-token bill; stop it with size limits, rate limits, quotas and spend alerts.

</details>

**178. How does a token bucket work?**
<details><summary>Answer</summary>

It holds up to a capacity of tokens, refills at a steady rate, and each request takes its tokens or is rejected.

</details>

**179. Name four ways to cut LLM cost.**
<details><summary>Answer</summary>

Shorter prompts, prompt caching, response caching and routing simple requests to smaller models.

</details>

**180. How do you bound worst-case latency?**
<details><summary>Answer</summary>

A timeout on each model call with a fallback (another model, cached or canned answer), plus streaming for perceived speed.

</details>

## AI Engineering Day 13: Fine-tuning vs RAG vs prompting
> **In one line:** the three levers, few-shot trade-offs, fresh knowledge, training data checks, break-even, overfitting, choosing by evaluation.
>
> **Picture:** a new employee: a briefing, a library card, or months of training.

_Source: `day-13-fine-tuning-vs-rag-vs-prompting.md` and `day-13-practice-problems.md`_

**181. What does each lever change?**
<details><summary>Answer</summary>

Prompting changes the instructions, RAG changes the knowledge seen at answer time, fine-tuning changes the model's weights.

</details>

**182. Knowledge problem or behaviour problem: answers must reflect this week's price list?**
<details><summary>Answer</summary>

Knowledge: use RAG or a live tool, not fine-tuning.

</details>

**183. Knowledge problem or behaviour problem: answers must always be valid JSON in a strict format?**
<details><summary>Answer</summary>

Behaviour: prompting and structured output first, fine-tuning only if that still fails.

</details>

**184. What is the first step before choosing any lever?**
<details><summary>Answer</summary>

Build an evaluation set from real traffic and measure a baseline.

</details>

**185. What is the cost of few-shot examples?**
<details><summary>Answer</summary>

Their tokens are sent on every request, so each example must earn its place in the evaluation.

</details>

**186. Why not fine-tune on company documents?**
<details><summary>Answer</summary>

Facts go stale, it can't cite, it can't respect permissions, recall is unreliable, and deletion needs retraining.

</details>

**187. Name four checks on fine-tuning data.**
<details><summary>Answer</summary>

Duplicates, output format matching production, labels in the allowed set, and no overlap with the test set.

</details>

**188. What is train/test leakage?**
<details><summary>Answer</summary>

Test examples that also appear in training, making scores look better than real-world accuracy.

</details>

**189. SFT vs DPO?**
<details><summary>Answer</summary>

SFT learns from ideal answers; DPO learns from a preferred and a rejected answer for the same input.

</details>

**190. What is LoRA?**
<details><summary>Answer</summary>

Parameter-efficient fine-tuning that trains small added weight matrices instead of all weights.

</details>

**191. What is distillation?**
<details><summary>Answer</summary>

Training a small model on a large model's outputs to make it good at one task.

</details>

**192. How do you compute fine-tuning break-even?**
<details><summary>Answer</summary>

One-off cost divided by the saving per request, rounded up.

</details>

**193. What is overfitting?**
<details><summary>Answer</summary>

Perfect on training data but fooled on new data because the model learned coincidences.

</details>

**194. How do you choose between options?**
<details><summary>Answer</summary>

Same evaluation set; apply quality and latency gates; choose the cheapest option that passes.

</details>

**195. Why are small evaluation sets risky?**
<details><summary>Answer</summary>

At 90% on 200 cases the margin is about plus or minus 4 points, so small differences are noise.

</details>

## AI Engineering Day 14: AI feature system design
> **In one line:** requirements and numbers, two pipelines, incremental ingestion, rewrite and hybrid retrieval with permissions, answer policy and handover, scoped caching, evaluation and monitoring, degraded modes.
>
> **Picture:** a library: one team catalogues books, another answers visitors at the desk.

_Source: `day-14-ai-feature-system-design.md` and `day-14-practice-problems.md`_

**196. What do you do before drawing boxes in an AI design?**
<details><summary>Answer</summary>

Agree requirements and turn traffic into tokens, cost, storage and a latency budget.

</details>

**197. What are the two pipelines of a docs chatbot?**
<details><summary>Answer</summary>

Ingestion (fetch, parse, chunk, embed, upsert, delete) and the query pipeline that answers each question.

</details>

**198. How does ingestion find what to re-embed?**
<details><summary>Answer</summary>

Content hashes per document: new and changed are re-chunked and embedded, deleted ones are removed.

</details>

**199. Why replace a changed document's chunks atomically?**
<details><summary>Answer</summary>

So a question never sees both the old and new versions, or neither.

</details>

**200. Why rewrite follow-up questions?**
<details><summary>Answer</summary>

"What about laptops?" alone retrieves nothing useful; a stand-alone question carries the context.

</details>

**201. Where must the permission filter be applied?**
<details><summary>Answer</summary>

In the retrieval query, built from the session, before ranking, never in the prompt.

</details>

**202. Why hybrid search for support docs?**
<details><summary>Answer</summary>

Vectors catch paraphrases; keywords catch product codes and error messages; RRF combines them.

</details>

**203. When should the bot hand over to a human?**
<details><summary>Answer</summary>

When the customer asks, on sensitive topics, and after repeated weak answers, with a summary.

</details>

**204. What is an evidence threshold?**
<details><summary>Answer</summary>

A check that retrieval found strong enough sources before generating; otherwise clarify or hand over.

</details>

**205. What must an answer cache key include?**
<details><summary>Answer</summary>

The normalised question plus audience, language and document version.

</details>

**206. Why not answer order questions from the document index?**
<details><summary>Answer</summary>

Personal data needs authenticated, narrow tools with the customer id from the session.

</details>

**207. Name four online quality signals.**
<details><summary>Answer</summary>

Thumbs up/down, handover rate, "I don't know" rate and sampled groundedness checks.

</details>

**208. What blocks a bad prompt or model change before release?**
<details><summary>Answer</summary>

A golden evaluation set run in CI as a gate.

</details>

**209. What does the bot do when the model provider is down?**
<details><summary>Answer</summary>

Fall back to another model, then a search mode with article links, then static FAQ links and a contact form.

</details>

**210. In what order do you present the design in an interview?**
<details><summary>Answer</summary>

Requirements and numbers, architecture, ingestion, query pipeline and answer policy, guardrails, evaluation, scaling and cost.

</details>
