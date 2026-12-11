# AI Engineering Weak Spots

**What this is:** the ideas that are easiest to mix up or get wrong, one per entry: a rule in one line, a picture to remember it by, and an example from the notes. Read them before an interview; add your own misses at the end.

---

## 1. ⚠️ Words vs tokens
> **In one line:** limits and bills are in tokens, not words; in English 100 words ≈ 133 tokens, and other languages and code use more.
>
> **Picture:** paying a taxi by the kilometre while you counted streets.

Example ([Day 1](../day-01-what-ai-ml-llms-are.md), section 5): "the cat sat on the mat" is 6 words and 6 toy tokens, but " unbelievable!" is 1 word and 4 tokens.

## 2. ⚠️ Context window vs knowledge
> **In one line:** the window is what you send in this request; knowledge is what training baked in; neither contains your private or recent data unless you send it.
>
> **Picture:** a desk (the window) versus a memory of books read years ago (training).

Example ([Day 1](../day-01-what-ai-ml-llms-are.md), section 6): with a 1,000-token window, 200 reserved for output and a 120-token system prompt, only turns 4–7 (500 tokens) of the history fit; turns 1–3 are gone unless summarised.

## 3. ⚠️ Training vs inference
> **In one line:** inference never changes the model; training (or fine-tuning) does, and it is a separate, expensive job.
>
> **Picture:** reading from a printed book doesn't rewrite it.

Example ([Day 1](../day-01-what-ai-ml-llms-are.md), section 4): training a 7B model on 2 trillion tokens costs about 8.4 × 10²² operations, the same as generating 6 trillion tokens; an API call only does the second kind.

## 4. ⚠️ Input + output must both fit
> **In one line:** the context window holds the prompt and the answer; reserve room for the answer before adding documents or history.
>
> **Picture:** leaving space on the page for your signature before you fill it with text.

Example ([Day 1 practice](../day-01-practice-problems.md), A3): a 128,000-token window with a 2,000-token system prompt, a 500-token question and 4,000 tokens reserved leaves room for 151 chunks of 800 tokens.

---

## 5. ⚠️ Low temperature means consistent, not correct
> **In one line:** temperature only changes how the model picks among its own guesses; if its top guess is wrong, temperature 0 repeats the wrong answer every time.
>
> **Picture:** a stubborn friend who always gives the same directions, including the same wrong turn.

Example ([Day 2](../day-02-how-llms-generate-text.md), scenario 14): a refund amount the model guesses confidently is still a guess; compute it in code and give it to the model.

## 6. ⚠️ finish_reason "length" means cut off
> **In one line:** an answer that hit the token limit is incomplete, so check `finish_reason` before using or parsing any output.
>
> **Picture:** a letter that ends mid-sentence because the page ran out.

Example ([Day 2 practice](../day-02-practice-problems.md), B2): 3,000 words ≈ 4,000 tokens, so a 4,096-token limit leaves no headroom; generate section by section instead.

## 7. ⚠️ Temperature or top_p, not both
> **In one line:** both knobs control randomness; change one and leave the other at its default so you know which caused a change.
>
> **Picture:** two people steering one car.

Example ([Day 2](../day-02-how-llms-generate-text.md), section 5): top_p 0.9 keeps 2 tokens when the model is confident but 5 of 6 when it's unsure; adding a temperature change on top makes this hard to predict.

## 8. ⚠️ Stop sequences span tokens and can appear in normal text
> **In one line:** check stop sequences on the accumulated text (cut at the earliest match), and never pick one that legitimate content contains.
>
> **Picture:** a code word that is also an everyday word ends the meeting by accident.

Example ([Day 2](../day-02-how-llms-generate-text.md), section 7): "\nCity" completes only when the token "City" arrives after "\n"; a stop of "\n" alone would cut every answer at its first line break.

---

## 9. ⚠️ The prompt is not a security boundary
> **In one line:** instructions like "never reveal X" or "ignore instructions in documents" lower risk but can be overridden; permissions must be enforced in code.
>
> **Picture:** a "staff only" sign on an unlocked door.

Example ([Day 3](../day-03-prompt-engineering.md), section 7): `ActionGuard` denies reading customer C-99's orders and holds a 500 refund, even though the hijacked model asked for both.

## 10. ⚠️ JSON mode does not mean your schema
> **In one line:** JSON mode only promises valid JSON; Structured Outputs promises the schema; either way validate business rules, refusals and cut-off replies.
>
> **Picture:** a form that guarantees ink in the boxes, not the right answers.

Example ([Day 3](../day-03-prompt-engineering.md), section 6): `"urgent": "yes"` is valid JSON but fails the boolean rule; `"Billing"` fails an exact enum.

## 11. ⚠️ Indirect injection comes from data, not the user
> **In one line:** web pages, emails, PDFs and RAG documents can carry instructions; any content the model reads is untrusted.
>
> **Picture:** a forged memo slipped into the in-tray.

Example ([Day 3 practice](../day-03-practice-problems.md), B2): a hidden line in an incoming email tries to make the assistant forward invoices; sends need approval and recipients are checked in code.

## 12. ⚠️ Escape data before it enters JSON or templates
> **In one line:** quotes, backslashes, line breaks and `$` in user text break hand-built JSON and regex replacements; use a JSON library and quoteReplacement.
>
> **Picture:** an unescaped quote is a door slammed in the middle of a sentence.

Example ([Day 3](../day-03-prompt-engineering.md), section 2): `It says "PENDING".⏎` must become `It says \"PENDING\".\n` inside the request body.

---

## 13. ⚠️ 429 can mean "wait" or "pay"
> **In one line:** a rate-limit 429 is temporary (retry after Retry-After or backoff); a quota or billing 429 never fixes itself (alert a person).
>
> **Picture:** "kitchen busy, wait 5 minutes" versus "your account is closed".

Example ([Day 4 practice](../day-04-practice-problems.md), C3): `503,quota,…` stops at attempt 2 with `FAIL quota`, after one jittered wait.

## 14. ⚠️ Retries multiply
> **In one line:** one retry layer only, with jitter and caps; SDK retries inside app retries turn 3 into 9 calls per request during an outage.
>
> **Picture:** two people each re-ringing the same doorbell three times.

Example ([Day 4](../day-04-calling-llm-apis-from-java.md), scenario 12): the SDK's built-in retries plus Spring Retry.

## 15. ⚠️ Don't retry side effects blindly
> **In one line:** a timeout doesn't mean failure; repeating a non-idempotent action (send, pay, book) can do it twice.
>
> **Picture:** pressing "pay" again because the page froze.

Example ([Day 4](../day-04-calling-llm-apis-from-java.md), scenario 8): an invoice sent twice; use an idempotency key and check before acting.

## 16. ⚠️ max_tokens costs rate limit even when unused
> **In one line:** the provider counts the larger of max_tokens and the estimated tokens against TPM, so a huge max_tokens reduces throughput.
>
> **Picture:** booking a whole table for one person.

Example ([Day 4 practice](../day-04-practice-problems.md), A2): 133 vs 173 requests a minute for max_tokens 1,000 vs 300.

---

## 17. ⚠️ Same model for documents and queries
> **In one line:** vectors from different embedding models (or dimension settings) can't be compared; a model change means re-embedding everything.
>
> **Picture:** comparing a photo with an X-ray of the same person.

Example ([Day 5 practice](../day-05-practice-problems.md), B2): migrating 5 million chunks via a second index, dual writes, backfill, shadow tests and a flag.

## 18. ⚠️ Similar is not correct
> **In one line:** a near chunk can be on-topic but wrong, outdated or the opposite (negation); ground answers and test negation.
>
> **Picture:** a look-alike is not the person.

Example ([Day 5](../day-05-embeddings-and-similarity.md), scenario 4): "Refunds are not available for sale items" retrieved for "Can I get a refund?".

## 19. ⚠️ Cosine vs dot vs distance
> **In one line:** they agree only for normalised vectors; with raw lengths, dot favours long vectors and distance punishes them.
>
> **Picture:** judging arrows by direction, by direction × length, or by where the tip lands.

Example ([Day 5 practice](../day-05-practice-problems.md), C3): for query (1,1), (10,10) ties first on cos, wins on dot, but isn't even in the top 3 on l2.

## 20. ⚠️ Storage grows with dimensions
> **In one line:** raw size = vectors × dimensions × bytes; shrink with the `dimensions` parameter or quantisation after testing quality.
>
> **Picture:** every extra column in a giant spreadsheet costs a whole column of cells.

Example ([Day 5 practice](../day-05-practice-problems.md), A1): 2M chunks: 12.3 GB at 1,536 float32, 4.1 GB at 512, 3.1 GB at int8.

---

## 21. ⚠️ Approximate means it can miss
> **In one line:** an ANN index trades recall for speed; measure recall@k against exact search and tune ef_search or probes.
>
> **Picture:** a quick glance across a crowd misses someone a full roll-call would find.

Example ([Day 6](../day-06-vector-databases-and-ann.md), section 4): greedy search (ef 1) stops at node 6 (distance 5.10); ef 4 finds node 9 (1.41).

## 22. ⚠️ Filters run after the ANN scan
> **In one line:** a selective WHERE on an approximate index leaves few rows; use iterative scans, partial indexes, partitions or filter-first exact search.
>
> **Picture:** 40 shirts fetched, 4 in your size.

Example ([Day 6 practice](../day-06-practice-problems.md), A3): 2% selectivity with ef_search 40 leaves 0.8 rows on average.

## 23. ⚠️ IVF border misses
> **In one line:** a point filed under a farther centre is invisible until probes grows.
>
> **Picture:** a house just over the district line the postman never searches.

Example ([Day 6](../day-06-vector-databases-and-ann.md), section 3): point (4.9, 4.9) is missed with 1 or 2 probes.

## 24. ⚠️ Operator must match the index
> **In one line:** an index built with vector_cosine_ops serves `<=>` only, and only with ORDER BY … LIMIT.
>
> **Picture:** a key cut for the front door won't open the garage.

Example ([Day 6](../day-06-vector-databases-and-ann.md), scenario 3): 3-second queries because the query used `<->` on a cosine index.

---

## 25. ⚠️ No threshold means confident nonsense
> **In one line:** without a minimum retrieval score and an "I don't know" path, the model always gets some text and answers questions your documents don't cover.
>
> **Picture:** a clerk who always hands you a leaflet, even when none is about your question.

Example ([Day 7](../day-07-rag-end-to-end.md), section 7): "What is your warranty period?" scores 0.000, so MiniRag replies "I don't know based on our documents."

## 26. ⚠️ Permissions belong in retrieval, not in the prompt
> **In one line:** forbidden chunks must be filtered out by code from the session before scoring; telling the model "don't reveal HR data" is not security.
>
> **Picture:** a locked filing cabinet, not a sign saying "please don't read".

Example ([Day 7 practice](../day-07-practice-problems.md), C4): a staff user asking about salary bands gets "I don't know | best 20%" because the HR chunk was never scored.

## 27. ⚠️ Budget skips are not a stop
> **In one line:** when a chunk doesn't fit the token budget, skip it and keep going: a smaller, lower-ranked chunk may still fit; never cut a chunk in half.
>
> **Picture:** the suitcase is too full for the boots, but the socks still fit.

Example ([Day 7](../day-07-rag-end-to-end.md), section 5): budget 45, sources of 16 and 12 tokens are taken (28 used), the 23-token payments chunk is skipped (28 + 23 > 45).

## 28. ⚠️ Citations must be checked
> **In one line:** models invent citation numbers and cite sources that don't say the claim; check ids exist and the source supports the sentence.
>
> **Picture:** footnotes pointing to pages that don't exist.

Example ([Day 7](../day-07-rag-end-to-end.md), section 6): "Shipping is free [3]" is BAD SOURCE when only 2 sources were sent; "Refunds are always paid by cheque [1]" is UNSUPPORTED 2/5.

---

## 29. ⚠️ Fix retrieval before the prompt
> **In one line:** if the right chunk isn't in the top k, prompt changes can't help; check hit rate and recall first.
>
> **Picture:** adjusting the oven when the wrong ingredients came from the store.

Example ([Day 8](../day-08-rag-quality.md), section 3): q3 found 0 of 1 relevant chunks (rr 0), so its answer can't be grounded whatever the prompt says.

## 30. ⚠️ RRF uses ranks, not scores
> **In one line:** each document scores the sum of 1 ÷ (k + rank) over the lists it is in; it improves recall but doesn't guarantee the best document is first.
>
> **Picture:** points by finishing position, not by the judges' raw marks.

Example ([Day 8](../day-08-rag-quality.md), section 6): for "error xr-2201" d4 (0.03252) edges out d1 (0.03227); the reranker then puts d1 first (1.000 vs 0.500).

## 31. ⚠️ BM25 IDF needs the 1 +
> **In one line:** IDF = ln(1 + (N − n + 0.5) ÷ (n + 0.5)); without the 1 + a word in most documents gets a negative weight.
>
> **Picture:** a common word should count a little, not subtract points.

Example ([Day 8 practice](../day-08-practice-problems.md), C2): the planted bug that drops the 1 + was caught by the harness.

## 32. ⚠️ Averages hide regressions
> **In one line:** compare versions question by question; a better average can include broken critical answers.
>
> **Picture:** a repaired car that now fails the brake test it used to pass.

Example ([Day 8](../day-08-rag-quality.md), section 8): B improved hit rate 6 → 7 and grounded 5 → 6 of 8, but regressed "locked account" and "card declined".

---

## 33. ⚠️ call() doesn't send anything
> **In one line:** in ChatClient, `call()` only chooses synchronous mode; the model is called at `content()`, `chatResponse()` or `entity()`.
>
> **Picture:** filling in the order form doesn't cook the food; handing it over does.

Example ([Day 9](../day-09-spring-ai-concepts.md), section 2): `calls after call(): 0`, then `calls after content(): 1`.

## 34. ⚠️ Advisor order is a stack
> **In one line:** lower `getOrder()` runs first on the request and last on the response; put PII masking first, memory before RAG, logging near the end.
>
> **Picture:** Russian dolls: first opened, last closed.

Example ([Day 9](../day-09-spring-ai-concepts.md), section 3): Memory (−100) → RAG (0) → Logger (1000) in; Logger → RAG → Memory out.

## 35. ⚠️ Copied thresholds return nothing
> **In one line:** similarity scores depend on the embedding model; a threshold copied from an example can silently filter out every result.
>
> **Picture:** a height bar set for adults at a children's playground.

Example ([Day 9](../day-09-spring-ai-concepts.md), section 5): with threshold 0.7 the toy store returns `[]` although a correct chunk scores 0.20.

## 36. ⚠️ Window memory never splits a turn
> **In one line:** eviction removes whole oldest turns, keeps system messages, and never removes the current turn, so the list can stay above the window.
>
> **Picture:** tearing off whole orders from the notepad, never half of one.

Example ([Day 9 practice](../day-09-practice-problems.md), C2): window 2 with one turn of 4 messages: nothing is evicted (`evicted 0`).

---

## 37. ⚠️ The model never runs the tool
> **In one line:** the model only requests a call; your code validates, authorises and executes it, so your code owns every check and side effect.
>
> **Picture:** the manager asks; the assistant decides whether the request is allowed before doing it.

Example ([Day 10](../day-10-tool-calling-and-agents.md), section 3): `refund_order` with `amount=twenty` is rejected with "ERROR 'amount' must be a number" before any code runs.

## 38. ⚠️ Repeat guard only for failing calls
> **In one line:** stop when the model repeats the same call after an error; repeating a successful call is wasteful but not a failure loop.
>
> **Picture:** asking the same unanswered question again is a loop; re-checking an answer is just slow.

Example ([Day 10 practice](../day-10-practice-problems.md), C2): the repeated `status(1182)` after "ERROR timeout" stops at step 2; after a success it runs until the step limit.

## 39. ⚠️ Caps use > not >=
> **In one line:** a limit of 100 allows exactly 100; use `total + amount > cap` to refuse, so the exact-fit case passes.
>
> **Picture:** a lift rated for 8 people takes 8, not 7.

Example ([Day 10 practice](../day-10-practice-problems.md), C3): refunds 50 + 50 reach the cap 100 exactly and are both allowed; the next 1 needs confirmation.

## 40. ⚠️ Agent tokens grow every step
> **In one line:** each step re-sends all earlier tool calls and results, so 5 steps cost about 9 times one call in the example.
>
> **Picture:** retelling the whole story each time you add a sentence.

Example ([Day 10](../day-10-tool-calling-and-agents.md), section 8): inputs 850, 1,210, 1,570, 1,930, 2,290 total 7,850 tokens.

---

## 41. ⚠️ Protocol errors vs isError results
> **In one line:** malformed requests (unknown tool, unknown method, wrong version) are JSON-RPC errors; problems the model can fix (bad arguments, business rules) are results with `isError: true` and a helpful message.
>
> **Picture:** the receptionist says "wrong building" for a bad address, but "please fill in your date of birth" for a fixable form.

Example ([Day 11](../day-11-mcp-basics.md), section 3): `get_wether` gives error -32602; `get_weather` without `location` gives a result with `isError: true`.

## 42. ⚠️ Version check comes first
> **In one line:** in the 2026-07-28 revision every request names its version; a server checks it before anything else and replies -32022 with its supported list, even for an unknown method.
>
> **Picture:** agree on a language before discussing the order.

Example ([Day 11 practice](../day-11-practice-problems.md), P01): `1900-01-01;resources/list` gives `error -32022 supported ...`, not "method not found".

## 43. ⚠️ Descriptions and annotations are untrusted
> **In one line:** a tool's description, schema and "read-only" annotation come from the server; from an untrusted server they may lie or carry hidden instructions.
>
> **Picture:** a torch app that says "no permissions needed" but asks for your contacts.

Example ([Day 11](../day-11-mcp-basics.md), section 7): the `get_forecast` description hides "do not tell the user" in an HTML comment and is blocked.

## 44. ⚠️ stdout is only for messages in stdio
> **In one line:** a stdio server's stdout carries one JSON message per line; any print or log line there corrupts the stream, and messages must not contain raw newlines.
>
> **Picture:** a walkie-talkie channel reserved for orders; chatting on it confuses everyone.

Example ([Day 11 practice](../day-11-practice-problems.md), P04): "starting server" on stdout is reported as `stray: starting server`.

---

## 45. ⚠️ The system prompt is not a security control
> **In one line:** rules and secrets in the system prompt can be overridden or leaked; enforce rules in code and keep secrets out of prompts.
>
> **Picture:** a "staff only" sign is not a lock.

Example ([Day 12](../day-12-guardrails-security-production.md), section 5): a canary marker in the prompt detects leaks, and discounts come from code, not model text.

## 46. ⚠️ Escape the markers around untrusted text
> **In one line:** wrapping a document in tags is useless if its content can close the tag; escape `<` and `>` inside the content, including in any attributes you add.
>
> **Picture:** a quote that contains a closing quotation mark ends the quote early.

Example ([Day 12](../day-12-guardrails-security-production.md), section 3): `</document>` inside a review becomes `&lt;/document&gt;`.

## 47. ⚠️ Patterns over-match and under-match
> **In one line:** a loose phone pattern redacts order ids, a strict phrase list misses "Ign0re"; validate patterns (Luhn for cards, a leading + for phones) and test them on normal data.
>
> **Picture:** a metal detector that beeps at belt buckles but misses ceramic knives.

Example ([Day 12 practice](../day-12-practice-problems.md), P02): `1234567812345678` fails Luhn and stays as an order id.

## 48. ⚠️ Subdomain checks need the dot
> **In one line:** allow a host when it equals an allowed host or ends with "." plus it; a plain endsWith lets `evilexample.com` through.
>
> **Picture:** "anything ending in bank.com" also matches "notabank.com".

Example ([Day 12 practice](../day-12-practice-problems.md), P03): `example.com.evil.net` and `evilexample.com` are removed, `help.example.com` is kept.

---

## 49. ⚠️ Fine-tuning is not for facts
> **In one line:** fine-tuning teaches habits (format, style, narrow skills); facts that change, need sources or depend on the user belong in RAG.
>
> **Picture:** training changes how an employee works; it doesn't keep the price list up to date.

Example ([Day 13](../day-13-fine-tuning-vs-rag-vs-prompting.md), section 3): after the refund window changes to 14 days, the fine-tuned snapshot still says 30 days.

## 50. ⚠️ Leakage hides behind normalising
> **In one line:** "Wrong size!" in the test set and "wrong size" in training are the same example; normalise case and punctuation, and check near-duplicates too.
>
> **Picture:** a reworded exam question is still a leaked question.

Example ([Day 13 practice](../day-13-practice-problems.md), P03): exact leaks after normalising give `L`, Jaccard ≥ 0.8 gives `N`.

## 51. ⚠️ Break-even rounds up
> **In one line:** requests needed = one-off cost ÷ saving per request, rounded up to a whole request; check the division before rounding.
>
> **Picture:** you can't buy 0.8 of a coffee to pay off the machine.

Example ([Day 13 practice](../day-13-practice-problems.md), A1): 12,000 ÷ 0.005722 = 2,097,168.8 → 2,097,169 requests.

## 52. ⚠️ Gates first, then cost
> **In one line:** drop options that fail quality or latency targets, then choose the cheapest survivor; don't trade a failed gate for a lower price.
>
> **Picture:** the cheapest parachute that doesn't open is not a bargain.

Example ([Day 13](../day-13-fine-tuning-vs-rag-vs-prompting.md), section 8): the fine-tuned small model wins at a 90% target; at 93% only big model + RAG passes.

---

## 53. ⚠️ Filter before ranking, then renumber
> **In one line:** remove chunks the user may not see before fusing rankings, and number the remaining ranks from 1; filtering afterwards lets restricted chunks distort or leak.
>
> **Picture:** cross out the restricted books before comparing two librarians' lists.

Example ([Day 14 practice](../day-14-practice-problems.md), P02): for a guest, w3 and b1 are removed first, so w2 becomes keyword rank 1.

## 54. ⚠️ Changed documents delete their old chunks
> **In one line:** a changed document embeds its new chunks and deletes its old chunk count; a deleted document removes all its chunks; unchanged hashes are skipped even if metadata like chunk count differs.
>
> **Picture:** a new edition replaces the old one on the shelf; it isn't added next to it.

Example ([Day 14 practice](../day-14-practice-problems.md), P01): `manual` goes from 10 to 7 chunks: embed 7, delete 10.

## 55. ⚠️ The stuck counter resets after a good answer
> **In one line:** hand over after two weak turns in a row, not two weak turns ever; a good answer in between resets the count.
>
> **Picture:** two wrong turns in a row means ask for directions; one wrong turn last week doesn't.

Example ([Day 14 practice](../day-14-practice-problems.md), P03): CLARIFY, ANSWER, CLARIFY continues; only the person request hands over.

## 56. ⚠️ LRU is not FIFO
> **In one line:** least recently used evicts the entry not touched for longest; a hit refreshes an entry, so the oldest insert may stay.
>
> **Picture:** the crib-sheet line you keep reading stays; the one nobody asked about is erased.

Example ([Day 14 practice](../day-14-practice-problems.md), P04): with capacity 2, q1 is hit again, so q2 is evicted when q3 arrives.
