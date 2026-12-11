# AI Engineering Day 4: Calling LLM APIs from Java

**Goal:** understand exactly what goes over the wire when Java calls an LLM: the HTTP request and response, streaming, how tokens turn into a bill, and how to survive rate limits, timeouts and errors. Real network code is shown and marked `// not run`; every simulation runs offline.

**Facts used today (from official docs, read without saving):**
- **OpenAI Chat Completions reference:** `POST /v1/chat/completions` with `model` and `messages`; the reply has `choices[i].message.content`, `choices[i].finish_reason` and `usage` (`prompt_tokens`, `completion_tokens`, `total_tokens`, with details such as cached and reasoning tokens); `stream: true` sends server-sent events, each `data: {json chunk}` with a `delta`, ending with `data: [DONE]`; `stream_options.include_usage` adds a final chunk with usage; with `n` choices you pay for all generated tokens.
- **OpenAI rate limits guide:** limits are measured as RPM, RPD, TPM and TPD, whichever is hit first, per organization and project, and vary by model; response headers such as `x-ratelimit-remaining-requests`, `x-ratelimit-remaining-tokens` and `x-ratelimit-reset-tokens`; a temporary limit returns `429` and may include `Retry-After` (a minimum wait in seconds); overload returns `503`; if `Retry-After` is missing use exponential backoff with jitter, limit attempts and total retry time, don't nest SDK and app retries, and don't retry quota or billing errors; failed requests still count towards per-minute limits; the token limit counts the larger of `max_tokens` and the estimated tokens of your request.

## 1. Words you need today
> **In one line:** an LLM API is an HTTPS endpoint: you POST JSON with your API key, it returns JSON (or a stream of small JSON events), and limits, errors and costs are all part of the contract.
>
> **Picture:** ordering at a busy takeaway counter: you hand over a written order, get food back (all at once or dish by dish), pay per item, and get told "wait a moment" when the kitchen is full.

| Word | Plain meaning | Example |
|---|---|---|
| **Endpoint** | The URL you call | `https://api.openai.com/v1/chat/completions` |
| **API key** | A secret that identifies and bills your project | sent as `Authorization: Bearer <key>`; kept in an environment variable or secret store |
| **Usage** | Token counts returned with each reply | `prompt_tokens: 812, completion_tokens: 96` |
| **Streaming (SSE)** | Server-sent events: the reply arrives in small chunks as it's generated | `data: {"choices":[{"delta":{"content":"Hel"}}]}` |
| **RPM / TPM** | Requests per minute / tokens per minute allowed | 500 RPM, 200,000 TPM |
| **429** | "Too many requests": a rate limit (retry later) or quota (fix billing, don't retry) | `Retry-After: 2` |
| **503** | The service or model is overloaded right now | retry with backoff |
| **Backoff with jitter** | Wait longer after each failure, with a random part so clients don't retry together | 1 s, ~2 s, ~4 s… |
| **Timeout** | How long you wait before giving up | connect 5 s, whole request 60 s |
| **Idempotent** | Safe to repeat: doing it twice has the same effect as once | asking for a summary (yes); "send the email" tool (no) |

## 2. The request and the response
> **In one line:** the request is JSON with the model, the messages and settings; the response is JSON with the generated message, why it stopped, and the token usage you're billed for.
>
> **Picture:** an order slip going in and a receipt coming back that lists what you got and what it cost.

**Request** (Chat Completions shape):

```text
POST https://api.openai.com/v1/chat/completions
Authorization: Bearer $OPENAI_API_KEY
Content-Type: application/json

{"model": "MODEL_NAME",
 "messages": [{"role": "developer", "content": "Answer in one sentence."},
              {"role": "user", "content": "What is a token?"}],
 "temperature": 0.2,
 "max_completion_tokens": 100}
```

**Response** (shortened):

```text
{"id": "chatcmpl-123", "object": "chat.completion", "model": "MODEL_NAME",
 "choices": [{"index": 0,
              "message": {"role": "assistant", "content": "A token is a small piece of text, often part of a word."},
              "finish_reason": "stop"}],
 "usage": {"prompt_tokens": 24, "completion_tokens": 14, "total_tokens": 38}}
```

The program reads the fields a Java service needs from that response. (Real code uses Jackson; this tiny reader finds a field by name so it runs with no libraries.)

```java
public class ReadResponse {                                                     // pull fields out of a reply
    static String field(String json, String name) {                             // value after "name":
        int k = json.indexOf("\"" + name + "\"");                               // where the key starts
        if (k < 0) return null;                                                 // not present
        int i = json.indexOf(':', k) + 1;                                       // after the colon
        while (json.charAt(i) == ' ') i++;                                      // skip spaces
        if (json.charAt(i) == '"') {                                            // a string value
            StringBuilder b = new StringBuilder();                              // collect characters
            for (i++; json.charAt(i) != '"'; i++) {                             // until the closing quote
                if (json.charAt(i) == '\\') i++;                                // take the escaped character as is
                b.append(json.charAt(i));                                       // keep it
            }                                                                   // end string
            return b.toString();                                                // the text
        }                                                                       // end string case
        int j = i; while (j < json.length() && "-0123456789.".indexOf(json.charAt(j)) >= 0) j++; // a number
        return json.substring(i, j);                                            // the digits
    }                                                                           // end field

    public static void main(String[] args) {                                    // the sample response
        String reply = "{\"id\": \"chatcmpl-123\", \"choices\": [{\"index\": 0, \"message\": {\"role\": \"assistant\", \"content\": \"A token is a small piece of text, often part of a word.\"}, \"finish_reason\": \"stop\"}], \"usage\": {\"prompt_tokens\": 24, \"completion_tokens\": 14, \"total_tokens\": 38}}"; // as received
        String reason = field(reply, "finish_reason");                          // why it stopped
        System.out.println("content:       " + field(reply, "content"));        // the answer
        System.out.println("finish_reason: " + reason + (reason.equals("stop") ? " (complete)" : " (handle it!)")); // check before use
        int in = Integer.parseInt(field(reply, "prompt_tokens")), out = Integer.parseInt(field(reply, "completion_tokens")); // usage
        System.out.println("usage:         " + in + " in + " + out + " out = " + (in + out) + " tokens; log these per call"); // billing data
    }                                                                           // end main
}                                                                               // end class
```

```text
content:       A token is a small piece of text, often part of a word.
finish_reason: stop (complete)
usage:         24 in + 14 out = 38 tokens; log these per call
```

**Dry run: reading `prompt_tokens`**

| Step | Position found | Text there |
|---|---|---|
| find `"prompt_tokens"` | start of the key | `"prompt_tokens": 24, …` |
| next `:` + 1 | just after the colon | ` 24, …` |
| skip spaces | first digit | `24, …` |
| read digits | stop at `,` | `24` |

What every caller must do with a response: check `finish_reason` (Day 2), take the content, and **log usage with the feature name and prompt version**, because the bill and the debugging both depend on it.

## 3. The real call with `java.net.http.HttpClient`
> **In one line:** JDK 21's built-in HttpClient can call any LLM API: build a JSON body, add the key from the environment, set timeouts, send, and check the status before reading the body.
>
> **Picture:** a courier with a sealed envelope, a deadline, and orders to bring back a receipt or a reason.

This code is the real thing but is **not run** in these notes (no network, no key):

```java
// not run: needs network access and an API key
import java.net.URI;                                                            // the endpoint address
import java.net.http.*;                                                         // HttpClient, HttpRequest, HttpResponse
import java.time.Duration;                                                      // timeouts

public class LlmCall {                                                          // one blocking call
    private static final HttpClient HTTP = HttpClient.newBuilder()              // reuse one client for all calls
        .connectTimeout(Duration.ofSeconds(5))                                  // fail fast if we can't connect
        .build();                                                               // thread-safe, keep it

    static String ask(String bodyJson) throws Exception {                       // bodyJson built with Jackson in real code
        String key = System.getenv("OPENAI_API_KEY");                           // never hard-code keys
        HttpRequest req = HttpRequest.newBuilder(URI.create("https://api.openai.com/v1/chat/completions")) // endpoint
            .timeout(Duration.ofSeconds(60))                                    // whole-request deadline
            .header("Authorization", "Bearer " + key)                           // who is calling
            .header("Content-Type", "application/json")                         // JSON body
            .POST(HttpRequest.BodyPublishers.ofString(bodyJson))                // the request body
            .build();                                                           // immutable request
        HttpResponse<String> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofString()); // blocking send
        if (resp.statusCode() != 200) {                                         // errors come as JSON too
            String retryAfter = resp.headers().firstValue("retry-after").orElse("-"); // a hint for 429 and 503
            throw new IllegalStateException("HTTP " + resp.statusCode() + " retry-after=" + retryAfter + " body=" + resp.body()); // let the retry layer decide
        }                                                                       // end error case
        return resp.body();                                                     // parse with Jackson; check finish_reason
    }                                                                           // end ask
}                                                                               // end class
```

Points interviewers look for: one shared `HttpClient` (it pools connections), a connect timeout **and** a request timeout, the key from the environment or a secret manager (never in code or logs), and status checked before parsing. Official SDKs (including OpenAI's Java SDK) wrap this and add retries; if you use an SDK's retries, don't add a second retry loop around it.

## 4. Streaming: words as they are generated
> **In one line:** with `stream: true` the server keeps the HTTP response open and sends server-sent events, one `data:` line per chunk with a small `delta` of text, ending with `data: [DONE]`; your code appends the deltas and shows them as they arrive.
>
> **Picture:** a news ticker: the headline scrolls in letter by letter instead of appearing after the whole story is typed.

Why stream: the total time is the same, but the user sees the first words after the time to first token (often under a second) instead of waiting for the whole answer (Day 2 practice A1: 0.6 s vs 8.6 s).

The program parses a recorded stream. SSE rules it follows: each event is a `data:` line, blank lines separate events, lines starting with `:` are comments (keep-alives), and `[DONE]` means the end:

```java
import java.util.regex.*;                                                       // pulling out fields

public class SseParse {                                                         // assemble a streamed reply
    public static void main(String[] args) {                                    // a recorded stream
        String stream = String.join("\n",                                       // lines as received
            "data: {\"choices\":[{\"delta\":{\"role\":\"assistant\"},\"finish_reason\":null}]}", // first chunk: role only
            "",                                                                 // event separator
            ": keep-alive",                                                     // a comment line, ignored
            "data: {\"choices\":[{\"delta\":{\"content\":\"Tokens \"},\"finish_reason\":null}]}", // text
            "",                                                                 // separator
            "data: {\"choices\":[{\"delta\":{\"content\":\"are word \"},\"finish_reason\":null}]}", // text
            "",                                                                 // separator
            "data: {\"choices\":[{\"delta\":{\"content\":\"pieces.\"},\"finish_reason\":null}]}", // text
            "",                                                                 // separator
            "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}",  // the last content chunk says why
            "",                                                                 // separator
            "data: {\"choices\":[],\"usage\":{\"prompt_tokens\":20,\"completion_tokens\":5}}", // include_usage: a final usage chunk
            "",                                                                 // separator
            "data: [DONE]");                                                    // end of stream
        Pattern content = Pattern.compile("\"content\":\"((?:[^\"\\\\]|\\\\.)*)\""); // a content delta
        Pattern reason = Pattern.compile("\"finish_reason\":\"(\\w+)\"");       // a finish reason
        Pattern usage = Pattern.compile("\"prompt_tokens\":(\\d+),\"completion_tokens\":(\\d+)"); // usage numbers
        StringBuilder text = new StringBuilder(); int events = 0;               // assembled reply, event count
        for (String line : stream.split("\n")) {                                // read line by line
            if (line.isEmpty() || line.startsWith(":")) continue;               // separator or comment
            String data = line.substring("data: ".length());                    // the payload
            if (data.equals("[DONE]")) { System.out.println("[DONE] after " + events + " events"); break; } // end
            events++;                                                           // a real event
            Matcher m = content.matcher(data);                                  // any text?
            if (m.find()) { text.append(m.group(1)); System.out.println("show: \"" + text + "\""); } // update the screen
            Matcher r = reason.matcher(data); if (r.find()) System.out.println("finish_reason: " + r.group(1)); // why it ended
            Matcher u = usage.matcher(data); if (u.find()) System.out.println("usage: " + u.group(1) + " in + " + u.group(2) + " out"); // the bill
        }                                                                       // end lines
    }                                                                           // end main
}                                                                               // end class
```

```text
show: "Tokens "
show: "Tokens are word "
show: "Tokens are word pieces."
finish_reason: stop
usage: 20 in + 5 out
[DONE] after 6 events
```

**Dry run: the first four events**

| Line | Kind | Action | Screen shows |
|---|---|---|---|
| `data: {…"role":"assistant"…}` | event 1 | no content | (nothing) |
| `` (blank) | separator | skip | |
| `: keep-alive` | comment | skip | |
| `data: {…"content":"Tokens "…}` | event 2 | append | `Tokens ` |
| `data: {…"content":"are word "…}` | event 3 | append | `Tokens are word ` |
| `data: {…"content":"pieces."…}` | event 4 | append | `Tokens are word pieces.` |

Streaming traps: a network read can end in the middle of a line, so real parsers buffer until a full line arrives; usage comes only at the end (and only if you ask for it), so a stream cut off by a disconnect has no usage; and you can't validate JSON output until the stream is complete. In Java, `HttpResponse.BodyHandlers.ofLines()` gives a `Stream<String>` of lines; Spring WebFlux and Spring AI give a `Flux<String>` (Day 9).

## 5. Tokens and cost
> **In one line:** cost = input tokens × input price + output tokens × output price (prices per million tokens, output usually several times dearer), with cheaper cached input when a long prompt prefix repeats.
>
> **Picture:** a taxi meter with two rates: a cheap rate for the distance driven to you (input) and an expensive rate for the trip itself (output).

Example prices only (always check the provider's current pricing page): input $2.50, cached input $1.25 and output $10.00 per million tokens.

```java
public class CostCalc {                                                         // monthly cost of one feature
    public static void main(String[] args) {                                    // a support assistant
        double pIn = 2.50, pCached = 1.25, pOut = 10.00;                        // example $ per million tokens
        long calls = 30L * 40_000;                                              // 40,000 calls a day for 30 days
        long in = 1_500, cached = 1_000, out = 250;                             // per call: input, of which cached, output
        double perCall = ((in - cached) * pIn + cached * pCached + out * pOut) / 1e6; // dollars for one call
        double noCache = (in * pIn + out * pOut) / 1e6;                         // the same call without caching
        System.out.printf("per call: $%.6f (without caching $%.6f)%n", perCall, noCache); // tiny numbers
        System.out.printf("per month: $%,.2f (without caching $%,.2f)%n", perCall * calls, noCache * calls); // add up fast
        System.out.printf("output share of the bill: %.1f%%%n", 100 * out * pOut / 1e6 / perCall); // where the money goes
        System.out.printf("cap answers at 150 tokens: $%,.2f per month%n", ((in - cached) * pIn + cached * pCached + 150 * pOut) / 1e6 * calls); // one lever
    }                                                                           // end main
}                                                                               // end class
```

```text
per call: $0.005000 (without caching $0.006250)
per month: $6,000.00 (without caching $7,500.00)
output share of the bill: 50.0%
cap answers at 150 tokens: $4,800.00 per month
```

**Dry run: one call**

| Part | Tokens | Price per million | Dollars |
|---|---|---|---|
| Uncached input | 500 | $2.50 | 0.001250 |
| Cached input | 1,000 | $1.25 | 0.001250 |
| Output | 250 | $10.00 | 0.002500 |
| **Total** | 1,750 | | **0.005000** |

× 1,200,000 calls = $6,000 a month; without caching the input would cost 1,500 × $2.50 = $0.00375, so $0.00625 a call and $7,500 a month. Levers, biggest first: send fewer tokens (trim history, fewer and shorter documents and examples), shorter answers, a smaller model for easy requests, prompt caching (stable instructions first), and batch APIs for work that can wait. Remember reasoning tokens are billed as output even though you don't see them.

## 6. Retries, backoff and rate limits
> **In one line:** retry only errors that can pass on their own (429 rate limit, 500/502/503, timeouts on safe requests), wait at least `Retry-After` when given, otherwise back off exponentially with jitter, and cap both attempts and total time.
>
> **Picture:** knocking on a busy office door: wait a bit, then a bit longer, never all visitors at the same second, and give up after a few tries.

| Status / error | Retry? | Why |
|---|---|---|
| 429 rate limit (`slow_down`, rate_limit_error) | Yes, after `Retry-After` or backoff | Temporary |
| 429 quota or billing (insufficient quota) | **No** | Needs a person to fix billing or limits |
| 500, 502, 503 (overloaded), 504 | Yes, with backoff | Usually temporary |
| Timeout / connection reset | Yes, if the request is idempotent | It may have succeeded; repeating must be safe |
| 400 bad request, 401 bad key, 403, 404, 422 | **No** | Same request fails again; fix the code or config |

```java
import java.util.*;                                                             // Random

public class RetryPlan {                                                        // simulate a retry loop
    public static void main(String[] args) {                                    // responses a flaky API returns in order
        String[] answers = {"429 retry-after=2", "503", "503", "200"};           // what each attempt gets back
        Random rnd = new Random(1);                                             // seeded so the plan repeats
        double base = 1.0, cap = 20.0, budget = 30.0, waited = 0;               // seconds: first delay, max delay, total budget
        int maxAttempts = 5;                                                    // including the first try
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {              // each try
            String a = answers[attempt - 1];                                    // the result of this try
            if (a.startsWith("200")) { System.out.printf("attempt %d: 200 OK after waiting %.2f s in total%n", attempt, waited); return; } // success
            double delay;                                                       // how long to wait
            if (a.contains("retry-after=")) delay = Double.parseDouble(a.split("=")[1]) + rnd.nextDouble() * 0.5; // the server's minimum plus a little jitter
            else delay = rnd.nextDouble() * Math.min(cap, base * Math.pow(2, attempt - 1)); // full jitter: random up to 1, 2, 4, 8 … seconds
            if (waited + delay > budget) { System.out.println("give up: retry budget spent"); return; } // total-time limit
            waited += delay;                                                    // account for it
            System.out.printf("attempt %d: %-17s -> wait %.2f s%n", attempt, a, delay); // the plan
        }                                                                       // end attempts
        System.out.println("give up: too many attempts");                       // attempt limit
    }                                                                           // end main
}                                                                               // end class
```

```text
attempt 1: 429 retry-after=2 -> wait 2.37 s
attempt 2: 503               -> wait 0.82 s
attempt 3: 503               -> wait 0.83 s
attempt 4: 200 OK after waiting 4.02 s in total
```

**Dry run: the delay rule**

| Attempt | Got | Rule | Range of wait |
|---|---|---|---|
| 1 | 429 with `Retry-After: 2` | 2 s + up to 0.5 s jitter | 2.0 to 2.5 s |
| 2 | 503, no hint | random up to min(20, 1 × 2¹) | 0 to 2 s |
| 3 | 503, no hint | random up to min(20, 1 × 2²) | 0 to 4 s |
| 4 | 200 | done | |

Jitter matters: if 1,000 clients all hit a 429 at once and all wait exactly 2 s, they all come back at the same moment and fail again. Random waits spread them out. Failed requests still count towards your per-minute limits, so hammering makes things worse.

**Rate limits are also yours to manage:** count tokens before sending and stay under your TPM with a client-side limiter (the practice set builds one), use the `x-ratelimit-remaining-*` headers to slow down early, and queue bulk work (or use a batch API) instead of firing it all at once. The provider counts the larger of `max_tokens` and the estimated tokens of a request against TPM, so a huge `max_tokens` wastes rate-limit room.

## 7. Timeouts, fallbacks and circuit breakers
> **In one line:** every call needs a deadline, a plan for when it fails (a cheaper model, a cached answer, a polite message) and a breaker that stops calling a provider that keeps failing.
>
> **Picture:** a restaurant that, when the main chef is overwhelmed, hands simple orders to the second chef and stops accepting new orders for the grill for a few minutes.

| Tool | What it does | LLM-specific advice |
|---|---|---|
| Connect timeout | Give up quickly if the host can't be reached | 3–5 s |
| Request timeout | Total deadline for a non-streaming call | Set from answer length: 400 tokens at 20 tokens/s needs 20 s or more |
| Stream idle timeout | Give up if no chunk arrives for a while | 10–30 s between chunks |
| Fallback model | Retry on a different model or provider | Test prompts on both; outputs differ |
| Cached answer | Serve a stored answer for repeated questions | Exact-match cache on normalised question plus prompt version |
| Graceful message | "I can't answer right now; here's the help page" | Better than a spinner forever |
| Circuit breaker | After many failures, stop calling for a cool-down period | Resilience4j in Spring; avoids piling up threads |
| Bulkhead | Limit concurrent calls per feature | One busy feature can't starve the others |

## 8. Wrapping it in a Spring service
> **In one line:** hide the provider behind your own interface, configure model and limits outside code, and log usage, latency and finish reason for every call.
>
> **Picture:** a universal power adapter: the appliance (your feature) never cares which country's socket (provider) it is plugged into.

```java
// not run: a sketch of a Spring Boot service; needs Spring, Jackson and Resilience4j on the classpath
@Service                                                                        // a Spring bean
public class AnswerService {                                                    // what features call
    private final LlmClient llm;                                                // your own interface, not a vendor class
    private final MeterRegistry metrics;                                        // Micrometer for dashboards

    public AnswerService(LlmClient llm, MeterRegistry metrics) {                // constructor injection
        this.llm = llm; this.metrics = metrics;                                 // keep the collaborators
    }                                                                           // end constructor

    @CircuitBreaker(name = "llm", fallbackMethod = "fallback")                  // stop calling when it keeps failing
    public Answer answer(String feature, String question) {                     // one feature request
        long t0 = System.nanoTime();                                            // start the clock
        LlmReply r = llm.chat(Prompts.get(feature), question);                  // versioned prompt from config
        metrics.counter("llm.tokens.in", "feature", feature).increment(r.inputTokens()); // usage for cost dashboards
        metrics.counter("llm.tokens.out", "feature", feature).increment(r.outputTokens()); // output tokens
        metrics.timer("llm.latency", "feature", feature).record(System.nanoTime() - t0, TimeUnit.NANOSECONDS); // latency
        if (!"stop".equals(r.finishReason())) throw new IncompleteAnswerException(r.finishReason()); // never return a cut-off answer
        return new Answer(r.text());                                            // the result
    }                                                                           // end answer

    Answer fallback(String feature, String question, Throwable t) {             // when the breaker is open or the call failed
        return Answer.unavailable("The assistant is busy; please try again or see the help centre."); // a graceful message
    }                                                                           // end fallback
}                                                                               // end class
```

Day 9 shows how Spring AI's `ChatClient` provides most of this plumbing; the design rules stay the same.

## 9. Common mistakes
> **In one line:** most production incidents with LLM APIs come from missing timeouts, careless retries, leaked keys and nobody watching token usage.
>
> **Picture:** a delivery van with no fuel gauge, no clock and the keys left in the door.

1. **No timeouts:** threads hang for minutes when the provider is slow, and the app runs out of threads.
2. **Retrying everything,** including 400s and quota errors, burning rate limit and money.
3. **Retry storms:** fixed delays with no jitter, or SDK retries inside app retries (3 × 3 = 9 calls per request).
4. **Retrying non-idempotent actions** after a timeout (the email may already have been sent).
5. **API key in source code, front-end code or logs.** Keys belong in a secret store, used only by the backend.
6. **Ignoring usage fields:** no per-feature token logs, so a cost spike can't be traced.
7. **Huge `max_tokens` "just in case":** it reserves rate-limit room and allows runaway answers.
8. **Parsing a stream before it ends** or assuming every chunk has content (the first and last usually don't).
9. **Calling the LLM from the browser** with the key exposed, instead of through your backend.
10. **A new HttpClient per call,** losing connection pooling and adding TLS handshakes to every request.

## 10. Every-corner checklist
> **In one line:** settle these before an LLM call goes to production.
>
> **Picture:** the safety card in the seat pocket.

- [ ] Key in a secret store, backend only, rotated, never logged?
- [ ] Connect, request and stream-idle timeouts set?
- [ ] Retries only for 429 rate limit, 5xx and safe timeouts; `Retry-After` honoured; jitter; attempt and time caps; one retry layer?
- [ ] Quota and billing errors alert a person instead of retrying?
- [ ] `finish_reason` checked; usage logged per feature, model and prompt version?
- [ ] Monthly cost estimated (Section 5) and a budget alert set?
- [ ] Client-side limiting under the provider's RPM/TPM; bulk work queued or batched?
- [ ] Streaming used for user-facing answers; stream parser buffers partial lines?
- [ ] Fallback (model, cache or message), circuit breaker and bulkhead in place?
- [ ] Provider hidden behind your own interface so it can be swapped?

## 11. Interview questions with answers
> **In one line:** short, spoken-style answers to the questions asked most.
>
> **Picture:** flashcards you can say out loud in 30 seconds each.

**Q1. What does a chat completion request contain?**
A POST with the API key in the Authorization header and a JSON body: model, messages with roles, and settings such as temperature, max tokens, response format and stream.

**Q2. What do you read from the response?**
The message content, `finish_reason` (to know it's complete) and `usage` (prompt, completion and total tokens, plus cached and reasoning details) for logging and cost.

**Q3. How does streaming work?**
The server keeps the response open and sends server-sent events: `data:` lines with JSON chunks containing a `delta`, then `data: [DONE]`. The client appends deltas and updates the screen. Usage can be requested as a final chunk.

**Q4. Why stream?**
Lower perceived latency: the user sees the first words after the time to first token rather than after the whole answer. Total time is unchanged.

**Q5. How do you calculate cost?**
Input tokens × input price + output tokens × output price, per million, with cached input cheaper. Multiply by calls per month, and log real usage to compare.

**Q6. Which errors do you retry?**
429 rate limits, 5xx such as 503 overload, and timeouts if the request is idempotent. Not 400, 401, 403, 404 or quota and billing errors.

**Q7. Explain exponential backoff with jitter.**
After each failure wait longer (1, 2, 4, 8 s up to a cap), choosing a random time within that range so many clients don't retry together. Honour `Retry-After` as a minimum when present, and cap attempts and total time.

**Q8. What are RPM and TPM?**
Requests and tokens per minute allowed for your organization or project and model; whichever is hit first limits you. Failed requests still count, and `max_tokens` counts towards the token estimate.

**Q9. How do you keep the API key safe?**
Store it in a secret manager or environment variable on the backend, never in code, front-end or logs; restrict and rotate it; all clients go through your backend.

**Q10. How do you make an LLM feature resilient?**
Timeouts, careful retries, a circuit breaker, a bulkhead per feature, fallbacks (another model, cache or graceful message), and monitoring of errors, latency and tokens.

## 12. Scenario-based questions
> **In one line:** realistic situations an interviewer describes, with what you'd do.
>
> **Picture:** a flight simulator for API calls.

1. **During a provider slowdown, the whole Spring app stops responding.** Calls have no timeout and use all request threads. Add connect and request timeouts, a bulkhead per feature, and a circuit breaker with a fallback.
2. **A burst of 429s turns into an outage when traffic returns.** Retries without jitter all came back together. Honour `Retry-After`, add full jitter, cap attempts, and smooth traffic with a client-side limiter.
3. **The bill tripled overnight.** Check per-feature usage logs: often a loop calling the API, a prompt that grew (history never trimmed), or `n > 1`. Add budget alerts and per-feature dashboards.
4. **A key was committed to a public repo.** Revoke and rotate it immediately, check usage for abuse, move keys to a secret store, and add secret scanning to CI.
5. **Retries keep failing with 429 "insufficient quota".** It's a billing or quota limit, not a rate limit; retrying can't help. Alert a person and show a graceful message.
6. **Users say the assistant feels slow even though answers take 6 s like before.** Without streaming they stare at a spinner. Turn on streaming so text appears within about a second.
7. **A batch job summarising 2 million documents keeps hitting TPM limits.** Use a client-side token limiter, run at a steady rate, use the provider's batch API, and set `max_tokens` close to the expected summary length.
8. **A tool call "send_invoice" timed out and the retry sent the invoice twice.** Non-idempotent action. Use an idempotency key in your own system and check before acting; don't blindly retry side effects.
9. **The front-end team wants to call the LLM directly from the browser to save latency.** That exposes the key. Route through the backend, which also enforces limits, logging and permissions.
10. **Each request opens a new HttpClient and latency is high.** Reuse one client to keep connections and TLS sessions pooled.
11. **Streamed JSON answers sometimes fail to parse.** They were parsed per chunk or the stream was cut off. Assemble the full text, confirm `finish_reason` is `stop`, then parse.
12. **The SDK has built-in retries and the team added Spring Retry on top.** 3 × 3 = 9 attempts per request during an outage. Keep one retry layer with clear limits.
13. **Management wants to switch providers for price.** If the code depends on your own `LlmClient` interface, write a new adapter, run the test set on both, and switch behind a flag.
14. **The cost dashboard shows output tokens are 70% of the bill.** Ask for shorter answers, set realistic limits, and check whether a reasoning model is used where a normal one would do.

## 13. Practice tasks
> **In one line:** small changes to today's programs that build real understanding.
>
> **Picture:** a gym session for the ideas you just read.

1. In `ReadResponse`, change `finish_reason` to `length` in the sample and confirm the warning appears.
2. In `SseParse`, split the "are word " chunk into two chunks. Does the final text change?
3. In `CostCalc`, set cached tokens to 0 and output to 600. What share of the bill is output now?
4. In `RetryPlan`, change the answers to five 503s. Which limit stops it, and after how long?
5. In `RetryPlan`, set the budget to 3 s. Predict the output before running.
6. Write the request JSON for the same question with `stream: true` and `stream_options` asking for usage.

## 14. Quick revision
> **In one line:** the whole day in ten lines.
>
> **Picture:** the sticky note on your monitor.

- Request: POST JSON (model, messages, settings) with `Authorization: Bearer <key>`; key from a secret store, backend only.
- Response: `choices[0].message.content`, `finish_reason`, `usage`; check the reason, log the usage.
- JDK HttpClient: one shared client, connect and request timeouts, check status before parsing.
- Streaming: SSE `data:` lines with deltas, ending `data: [DONE]`; usage only at the end if requested.
- Cost = input × price + output × price (per million); output dearer; cached input cheaper; reasoning tokens billed.
- Retry 429 rate limit, 5xx, safe timeouts; never 400/401/403/404 or quota errors.
- Honour `Retry-After`; otherwise exponential backoff with jitter; cap attempts and total time; one retry layer.
- RPM/TPM per org/project and model; failed calls count; `max_tokens` counts towards TPM estimates.
- Resilience: timeouts, circuit breaker, bulkhead, fallback model, cache or message.
- Hide the provider behind your own interface; log tokens, latency and finish reason per feature.

---

**Next:** [Day 4 practice set](day-04-practice-problems.md), then [Day 5: Embeddings and vector similarity](day-05-embeddings-and-similarity.md).
