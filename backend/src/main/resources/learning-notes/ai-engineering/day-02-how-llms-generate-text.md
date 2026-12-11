# AI Engineering Day 2: How LLMs generate text (next-token probabilities, softmax, temperature, top-k and top-p, stopping, logprobs)

**Goal:**
- See the generation loop an LLM runs for every answer: score every possible next token, turn the scores into probabilities, pick one, append it, repeat.
- Understand softmax, temperature, top-k and top-p well enough to choose settings for a real feature.
- Know why answers stop (stop sequences, token limits) and how to read `finish_reason` and log probabilities.
- Build every piece in plain Java with a toy model, so nothing is magic.

**How this note was checked:**
- Every program is plain Java run with JDK 21 on fixed data; random choices use `java.util.Random` with a fixed seed, whose algorithm is specified in the JDK documentation, so runs repeat exactly.
- Facts were read on 5 Dec 2026 (IST) from the **OpenAI API reference, "Create chat completion"**:
  - `temperature`: between 0 and 2, default 1; higher (0.8) is more random, lower (0.2) more focused. `top_p` (nucleus sampling): default 1; 0.1 means only the tokens in the top 10% of probability mass are considered. The reference recommends changing one of them, not both.
  - `stop`: up to 4 sequences; the returned text doesn't contain the stop sequence. `max_completion_tokens` is an upper bound on generated tokens, including reasoning tokens.
  - `finish_reason`: `stop` (natural end or stop sequence), `length` (token limit reached), `content_filter`, `tool_calls`.
  - `logprobs` and `top_logprobs` (0–20) return log probabilities of output tokens; `frequency_penalty` (−2 to 2) lowers the chance of repeating tokens; `seed` gives best-effort determinism only; `n` choices are all billed.
- **Anthropic's glossary:** higher temperature gives more diverse output, lower more conservative; even temperature 0 is not fully deterministic.

## 1. Words to know
> **In one line:** the model scores every token in its vocabulary (logits), softmax turns scores into probabilities, a sampling rule picks one, and the loop repeats until a stop condition.
>
> **Picture:** a word game where, at each turn, you list every possible next word with how likely it is, then draw one from a bag weighted by those chances.

| Word | Plain meaning |
|---|---|
| Autoregressive | Generates one token at a time, each based on all the tokens before it. |
| Vocabulary | The fixed list of tokens a model can output (tens of thousands to a few hundred thousand). |
| Logits | The raw scores the model gives each token for "how good a next token is this?". |
| Softmax | The formula that turns logits into probabilities that are all positive and add up to 1. |
| Greedy decoding | Always pick the most probable token. Same input, same output (in theory). |
| Sampling | Pick a token at random, weighted by the probabilities. |
| Temperature | Divides the logits before softmax: low = sharper (safer), high = flatter (more varied). |
| Top-k | Keep only the k most probable tokens before sampling. |
| Top-p (nucleus) | Keep the smallest set of most probable tokens whose probabilities add up to at least p. |
| Stop sequence | Text that ends generation when produced; it isn't included in the answer. |
| `finish_reason` | Why generation ended: `stop`, `length`, `content_filter`, `tool_calls`. |
| Logprob | The natural log of a token's probability (0 = certain, more negative = less likely). |

## 2. The generation loop
> **In one line:** an LLM never writes a whole answer at once; it predicts one token, appends it, and predicts again with the longer text, until it stops.
>
> **Picture:** a typist who can only see what's already on the page and must decide the next letter, over and over.

```text
prompt tokens ──► model ──► scores for every vocabulary token ──► softmax ──► probabilities
                    ▲                                                            │
                    │                                    sampling rule (greedy / temperature / top-p)
                    │                                                            ▼
                    └──────────── append the chosen token ◄──────────── next token
                       repeat until: stop sequence, end-of-text token, or max tokens
```

A real LLM computes the scores with billions of parameters. A **bigram model** computes them from counts: "after word A, how often did word B come next in the training text?". It has the same loop, so it's a perfect toy. This program learns bigram counts from a tiny corpus and generates greedily (always the most frequent next word):

```java
import java.util.*;                                                             // maps and lists

public class BigramGreedy {                                                     // the generation loop with a counting model
    public static void main(String[] args) {                                    // learn, then generate
        String corpus = "the cat sat on the mat . the cat ate the fish . the dog sat on the rug ."; // training text
        String[] w = corpus.split(" ");                                         // words as tokens
        Map<String, Map<String, Integer>> next = new TreeMap<>();               // word -> (next word -> count)
        for (int i = 0; i + 1 < w.length; i++) next.computeIfAbsent(w[i], k -> new TreeMap<>()).merge(w[i + 1], 1, Integer::sum); // count pairs
        System.out.println("after 'the': " + next.get("the"));                  // the model's view of one context
        String token = "the"; StringBuilder out = new StringBuilder(token);     // the prompt
        for (int step = 0; step < 8; step++) {                                  // at most 8 new tokens
            Map<String, Integer> options = next.get(token);                     // scores for the next token
            if (options == null) break;                                         // nothing ever followed this word
            String best = null;                                                 // greedy: the highest count
            for (var e : options.entrySet()) if (best == null || e.getValue() > options.get(best)) best = e.getKey(); // ties: alphabetical first
            out.append(' ').append(best); token = best;                         // append and continue from it
        }                                                                       // end loop
        System.out.println("greedy: " + out);                                   // the generated text
    }                                                                           // end main
}                                                                               // end class
```

```text
after 'the': {cat=2, dog=1, fish=1, mat=1, rug=1}
greedy: the cat ate the cat ate the cat ate
```

**Dry run: the first three steps** (counts after each word; ties go to the alphabetically first word because the map is sorted)

| Step | Current token | Options (count) | Greedy pick |
|---|---|---|---|
| 1 | the | cat 2, dog 1, fish 1, mat 1, rug 1 | cat |
| 2 | cat | ate 1, sat 1 | ate (tie, alphabetical) |
| 3 | ate | the 1 | the |

Notice the loop: greedy decoding fell into "the cat ate the cat ate…". Always taking the single most likely token tends to repeat and sound dull. That is the main reason real systems sample instead, and why `frequency_penalty` exists.

## 3. From scores to probabilities: softmax
> **In one line:** softmax raises e to each score and divides by the total, so bigger scores get bigger shares, every share is positive, and the shares add up to 1.
>
> **Picture:** splitting a pizza by votes, but each extra vote counts for much more than the last, so the favourite gets most of it.

The formula is p(token i) = e^(score i) ÷ Σ e^(score j). Subtracting the largest score first doesn't change the result but avoids overflow, which matters with real logits:

```java
public class Softmax {                                                          // logits to probabilities
    static double[] softmax(double[] z) {                                       // the formula
        double max = Double.NEGATIVE_INFINITY; for (double v : z) max = Math.max(max, v); // largest score
        double sum = 0; double[] p = new double[z.length];                      // total and result
        for (int i = 0; i < z.length; i++) { p[i] = Math.exp(z[i] - max); sum += p[i]; } // e^(z - max)
        for (int i = 0; i < z.length; i++) p[i] /= sum;                         // divide by the total
        return p;                                                               // probabilities
    }                                                                           // end softmax

    public static void main(String[] args) {                                    // one next-token decision
        String[] tok = {" Paris", " London", " Rome", " banana"};               // candidate next tokens
        double[] logits = {4.0, 2.0, 1.5, -1.0};                                // the model's scores
        double[] p = softmax(logits); double total = 0;                         // probabilities
        for (int i = 0; i < tok.length; i++) { System.out.printf("%-8s logit %5.1f -> p %.4f  logprob %7.4f%n", tok[i], logits[i], p[i], Math.log(p[i])); total += p[i]; } // each token
        System.out.printf("sum of probabilities: %.4f%n", total);               // always 1
    }                                                                           // end main
}                                                                               // end class
```

```text
 Paris   logit   4.0 -> p 0.8169  logprob -0.2023
 London  logit   2.0 -> p 0.1106  logprob -2.2023
 Rome    logit   1.5 -> p 0.0671  logprob -2.7023
 banana  logit  -1.0 -> p 0.0055  logprob -5.2023
sum of probabilities: 1.0000
```

**Dry run: softmax by hand** (subtract the max, 4.0, first)

| Token | logit − 4 | e^(…) | ÷ 1.2242 |
|---|---|---|---|
| Paris | 0.0 | 1.0000 | 0.8169 |
| London | −2.0 | 0.1353 | 0.1106 |
| Rome | −2.5 | 0.0821 | 0.0671 |
| banana | −5.0 | 0.0067 | 0.0055 |
| **Sum** | | **1.2242** | |

The sum is 1.0000 + 0.1353 + 0.0821 + 0.0067 ≈ 1.2242 (the rounded values add to 1.2241; the exact total is 1.22416), and each probability is its e-value ÷ 1.2242. A gap of 2 in logits means a ratio of e² ≈ 7.4 in probability, which is why the favourite dominates. The **logprob** column is what an API's `logprobs` option returns: 0 means certain, and −0.20 for " Paris" means about 82%.

## 4. Temperature: sharper or flatter
> **In one line:** temperature divides every logit before softmax: below 1 the favourite gets even more of the probability (safer, more repetitive), above 1 the probabilities even out (more varied, more mistakes), and 0 means "always the top token".
>
> **Picture:** a volume knob on surprise: turned down, the band plays only its hit; turned up, it plays deep cuts, and sometimes a wrong note.

```java
public class Temperature {                                                      // the same logits at different temperatures
    static double[] softmax(double[] z, double t) {                             // softmax of z / t
        double max = Double.NEGATIVE_INFINITY; for (double v : z) max = Math.max(max, v / t); // largest scaled score
        double sum = 0; double[] p = new double[z.length];                      // total and result
        for (int i = 0; i < z.length; i++) { p[i] = Math.exp(z[i] / t - max); sum += p[i]; } // scaled exponentials
        for (int i = 0; i < z.length; i++) p[i] /= sum;                         // normalise
        return p;                                                               // probabilities
    }                                                                           // end softmax

    public static void main(String[] args) {                                    // four temperatures
        double[] logits = {4.0, 2.0, 1.5, -1.0};                                // Paris, London, Rome, banana
        System.out.println("T     Paris   London  Rome    banana  entropy(bits)"); // header
        for (double t : new double[]{0.2, 0.7, 1.0, 2.0}) {                     // low to high
            double[] p = softmax(logits, t); double h = 0;                      // probabilities and spread
            for (double v : p) if (v > 0) h -= v * Math.log(v) / Math.log(2);   // entropy: 0 = certain
            System.out.printf("%.1f   %.4f  %.4f  %.4f  %.4f  %.3f%n", t, p[0], p[1], p[2], p[3], h); // one row
        }                                                                       // end temperatures
        System.out.println("T=0   greedy: always ' Paris' (argmax, no randomness in the choice)"); // the limit as T -> 0
    }                                                                           // end main
}                                                                               // end class
```

```text
T     Paris   London  Rome    banana  entropy(bits)
0.2   1.0000  0.0000  0.0000  0.0000  0.001
0.7   0.9205  0.0529  0.0259  0.0007  0.478
1.0   0.8169  0.1106  0.0671  0.0055  0.892
2.0   0.5759  0.2119  0.1650  0.0473  1.570
T=0   greedy: always ' Paris' (argmax, no randomness in the choice)
```

**Dry run: T = 2.0** (divide each logit by 2, then softmax)

| Token | logit ÷ 2 | − max (2.0) | e^(…) |
|---|---|---|---|
| Paris | 2.00 | 0.00 | 1.0000 |
| London | 1.00 | −1.00 | 0.3679 |
| Rome | 0.75 | −1.25 | 0.2865 |
| banana | −0.50 | −2.50 | 0.0821 |

Total 1.7365, so Paris gets 1 ÷ 1.7365 = 0.5759 and banana 0.0821 ÷ 1.7365 = 0.0473: at T = 2 the absurd answer is chosen almost 1 time in 21. **Entropy** measures the spread in bits: near 0 means one token takes almost everything, and the 2-bit maximum for 4 tokens means all are equally likely.

API facts to remember: OpenAI's `temperature` runs from 0 to 2 (default 1). Even at 0 the output isn't fully deterministic (Anthropic's glossary), because serving infrastructure can vary.

## 5. Top-k and top-p: cut off the long tail
> **In one line:** top-k keeps the k most likely tokens; top-p keeps the smallest group of most likely tokens whose probabilities reach p; both then renormalise and sample, so nonsense tokens in the tail can never be picked.
>
> **Picture:** choosing a restaurant only from the shortlist that gets 90% of the votes, rather than from every place in town.

Top-p adapts to the situation: when the model is confident, the nucleus is one or two tokens; when it's unsure, it's many. Top-k keeps the same number every time.

```java
import java.util.*;                                                             // arrays and lists

public class TopP {                                                             // nucleus and top-k filtering
    static String keep(String[] tok, double[] p, double topP, int topK) {       // which tokens survive, renormalised
        Integer[] idx = new Integer[p.length]; for (int i = 0; i < p.length; i++) idx[i] = i; // indexes
        Arrays.sort(idx, (a, b) -> Double.compare(p[b], p[a]));                 // most likely first
        List<Integer> kept = new ArrayList<>(); double mass = 0;                // survivors and their total
        for (int i : idx) {                                                     // walk down the sorted list
            if (kept.size() == topK || mass >= topP) break;                     // stop at k tokens or once p is reached
            kept.add(i); mass += p[i];                                          // keep this token
        }                                                                       // end walk
        StringJoiner sj = new StringJoiner(", ");                               // describe the result
        for (int i : kept) sj.add(tok[i] + " " + String.format("%.3f", p[i] / mass)); // renormalised probability
        return sj.toString();                                                   // e.g. "Paris 0.881, London 0.119"
    }                                                                           // end keep

    public static void main(String[] args) {                                    // two situations
        String[] tok = {"Paris", "London", "Rome", "banana"};                   // a confident model
        double[] confident = {0.8169, 0.1106, 0.0671, 0.0055};                  // from section 3
        String[] tok2 = {"blue", "green", "red", "teal", "gray", "pink"};       // an unsure model ("my favourite colour is")
        double[] unsure = {0.25, 0.22, 0.18, 0.15, 0.12, 0.08};                 // a flat distribution
        System.out.println("confident, top_p 0.9: " + keep(tok, confident, 0.9, 99)); // nucleus is small
        System.out.println("unsure,    top_p 0.9: " + keep(tok2, unsure, 0.9, 99)); // nucleus is large
        System.out.println("unsure,    top_k 2:   " + keep(tok2, unsure, 1.0, 2)); // always exactly 2
        System.out.println("confident, top_p 0.1: " + keep(tok, confident, 0.1, 99)); // the API example: top 10% of mass
    }                                                                           // end main
}                                                                               // end class
```

```text
confident, top_p 0.9: Paris 0.881, London 0.119
unsure,    top_p 0.9: blue 0.272, green 0.239, red 0.196, teal 0.163, gray 0.130
unsure,    top_k 2:   blue 0.532, green 0.468
confident, top_p 0.1: Paris 1.000
```

**Dry run: unsure, top_p 0.9**

| Token | p | Running mass | Keep? |
|---|---|---|---|
| blue | 0.25 | 0.25 | yes |
| green | 0.22 | 0.47 | yes |
| red | 0.18 | 0.65 | yes |
| teal | 0.15 | 0.80 | yes |
| gray | 0.12 | 0.92 | yes (mass was 0.80 < 0.9 before adding it) |
| pink | 0.08 | | no: 0.92 ≥ 0.9 already |

The OpenAI reference recommends adjusting `temperature` **or** `top_p`, not both; tuning two knobs that both control randomness makes behaviour hard to reason about.

## 6. Sampling: drawing from the bag
> **In one line:** to sample, draw a random number between 0 and 1 and walk the cumulative probabilities until you pass it; with a fixed seed the draws repeat exactly, which is great for tests and is what an API `seed` tries (best effort) to give you.
>
> **Picture:** a spinner divided into slices sized by probability: spin it, see where it lands.

```java
import java.util.*;                                                             // Random and arrays

public class SampleCounts {                                                     // how often each token is chosen
    static double[] softmax(double[] z, double t) {                             // softmax with temperature
        double max = Double.NEGATIVE_INFINITY; for (double v : z) max = Math.max(max, v / t); // largest scaled score
        double s = 0; double[] p = new double[z.length];                        // sum, result
        for (int i = 0; i < z.length; i++) { p[i] = Math.exp(z[i] / t - max); s += p[i]; } // exponentials
        for (int i = 0; i < z.length; i++) p[i] /= s;                           // normalise
        return p;                                                               // probabilities
    }                                                                           // end softmax

    static int sample(double[] p, Random rnd) {                                 // one draw
        double u = rnd.nextDouble(), cum = 0;                                   // uniform number in [0, 1)
        for (int i = 0; i < p.length; i++) { cum += p[i]; if (u < cum) return i; } // first slice past u
        return p.length - 1;                                                    // rounding guard
    }                                                                           // end sample

    public static void main(String[] args) {                                    // 1,000 draws per temperature
        String[] tok = {"Paris", "London", "Rome", "banana"};                   // candidates
        double[] logits = {4.0, 2.0, 1.5, -1.0};                                // scores
        for (double t : new double[]{0.2, 1.0, 2.0}) {                          // three temperatures
            Random rnd = new Random(42); int[] c = new int[4];                  // same seed each time
            double[] p = softmax(logits, t);                                    // probabilities
            for (int k = 0; k < 1000; k++) c[sample(p, rnd)]++;                 // draw 1,000 times
            System.out.printf("T=%.1f  Paris %3d  London %3d  Rome %3d  banana %3d%n", t, c[0], c[1], c[2], c[3]); // counts
        }                                                                       // end temperatures
        Random a = new Random(7), b = new Random(7); double[] p = softmax(logits, 1.0); // two generators, same seed
        StringBuilder sa = new StringBuilder(), sb = new StringBuilder();       // two "runs"
        for (int k = 0; k < 10; k++) { sa.append(tok[sample(p, a)].charAt(0)); sb.append(tok[sample(p, b)].charAt(0)); } // 10 draws each
        System.out.println("seed 7 run A: " + sa + ", run B: " + sb + " -> same: " + sa.toString().equals(sb.toString())); // reproducible
    }                                                                           // end main
}                                                                               // end class
```

```text
T=0.2  Paris 1000  London   0  Rome   0  banana   0
T=1.0  Paris 816  London 122  Rome  55  banana   7
T=2.0  Paris 547  London 241  Rome 170  banana  42
seed 7 run A: PPPLPPPLPR, run B: PPPLPPPLPR -> same: true
```

With 1,000 draws at T = 0.2, " Paris" wins essentially every time; at T = 2.0 the tail shows up. The same seed gives the same sequence, which is how you make a simulation repeatable. A hosted API's `seed` is only **best effort** (OpenAI's reference says determinism isn't guaranteed), because the provider's servers and model versions change.

## 7. Stopping: stop sequences, token limits and `finish_reason`
> **In one line:** generation ends when the model produces its end token or a stop sequence (`finish_reason: stop`) or when it hits the token limit (`finish_reason: length`); always check which, because a `length` answer is cut off.
>
> **Picture:** a speech that ends either when the speaker says "thank you" or when the moderator's timer runs out mid-sentence.

The loop below plays back a fixed stream of tokens (standing in for a model) and applies the API rules: stop sequences end the text and are not included; the limit cuts the answer short:

```java
import java.util.*;                                                             // lists

public class StopRules {                                                        // stop sequences and max tokens
    static String generate(List<String> stream, List<String> stops, int maxTokens) { // apply the rules
        StringBuilder text = new StringBuilder(); int n = 0;                    // output so far, tokens used
        for (String tok : stream) {                                             // the model's next tokens in order
            if (n == maxTokens) return show(text, "length", n);                 // limit reached before this token
            text.append(tok); n++;                                              // emit the token
            for (String s : stops) {                                            // check every stop sequence
                int at = text.indexOf(s);                                       // did it appear?
                if (at >= 0) { text.setLength(at); return show(text, "stop", n); } // cut it off, don't include it
            }                                                                   // end stops
        }                                                                       // end stream
        return show(text, "stop", n);                                           // the model ended on its own
    }                                                                           // end generate

    static String show(StringBuilder t, String why, int n) { return "\"" + t + "\" finish_reason=" + why + " tokens=" + n; } // report

    public static void main(String[] args) {                                    // three requests
        List<String> stream = List.of("Name", ":", " Asha", "\n", "City", ":", " Pune", "\n", "END"); // what the model would say
        System.out.println(generate(stream, List.of("\nCity"), 50));            // stop sequence ends it early
        System.out.println(generate(stream, List.of(), 5));                     // limit cuts it off
        System.out.println(generate(stream, List.of("END"), 50));               // stops at END, which is removed
    }                                                                           // end main
}                                                                               // end class
```

```text
"Name: Asha" finish_reason=stop tokens=5
"Name: Asha
City" finish_reason=length tokens=5
"Name: Asha
City: Pune
" finish_reason=stop tokens=9
```

**Dry run: stop sequence "\nCity"**

| Token | Text so far | Contains "\nCity"? |
|---|---|---|
| "Name", ":", " Asha" | `Name: Asha` | no |
| "\n" | `Name: Asha⏎` | no (only "\n" so far) |
| "City" | `Name: Asha⏎City` | **yes**: cut at the "\n" → `Name: Asha` |

Note that a stop sequence can span tokens, so the check must look at the text, not single tokens. In code, always branch on `finish_reason`: `length` means the answer is incomplete (truncated JSON won't parse); `content_filter` means content was withheld; `tool_calls` means the model wants a tool run (Day 10).

## 8. Penalties, logprobs and choosing settings
> **In one line:** penalties make repeated tokens less likely, logprobs tell you how sure the model was about each token, and settings should follow the task: deterministic-ish for extraction, varied for brainstorming.
>
> **Picture:** a chef's settings card: exact recipes for the bakery, freedom for the specials board.

- **`frequency_penalty`** (−2 to 2): positive values lower the score of tokens in proportion to how often they've already appeared, reducing verbatim repetition like section 2's "the cat ate the cat ate".
- **Logprobs:** a token with logprob −0.01 (99%) was an easy choice; −2.3 (10%) was a guess. Low-confidence tokens in a key field (a date, an amount) are a good signal to ask for review.
- **`n`:** asks for several answers at once; you pay for all of them.

| Task | Temperature (or top_p) | Why |
|---|---|---|
| Extracting fields, classifying, SQL or JSON | 0 to 0.2 | One right answer; variety only adds errors |
| Answering from documents (RAG) | 0 to 0.3 | Stay close to the sources |
| Customer-facing chat | 0.3 to 0.7 | Natural but not wild |
| Brainstorming names, marketing drafts | 0.8 to 1.2 | Variety is the point; a human chooses |
| Anything above about 1.5 | rarely useful | The tail starts producing nonsense |

These are starting points, not rules: measure on your own examples (Day 8) and adjust one knob at a time.

## 9. Common mistakes
> **In one line:** most generation bugs come from ignoring `finish_reason`, turning two randomness knobs at once, or expecting exact repeatability.
>
> **Picture:** reading only the first page of a report and assuming it's the whole thing.

1. **Ignoring `finish_reason: length`** and passing a truncated answer (or half a JSON object) downstream.
2. **Setting both `temperature` and `top_p`** and not knowing which one caused a change.
3. **High temperature for extraction tasks**, then wondering why dates come out different each run.
4. **Expecting temperature 0 or a seed to give byte-identical output forever.** It's best effort; model versions change.
5. **A stop sequence that appears in normal content** (for example "\n"), cutting answers at the first line break.
6. **Checking stop sequences per token** instead of on the text, missing sequences that span tokens.
7. **Using `n = 5` "to pick the best" without a way to judge best**, paying 5× for nothing.
8. **Treating a probability as truth.** A confident token can still be wrong; confidence isn't correctness.

## 10. Every-corner checklist
> **In one line:** settle these before a generation call goes to production.
>
> **Picture:** the sound check before a concert.

- [ ] Temperature (or top_p, not both) chosen for the task and written down?
- [ ] Output token limit set so answers fit but runaway output is capped?
- [ ] Code branches on every `finish_reason` (`stop`, `length`, `content_filter`, `tool_calls`)?
- [ ] Stop sequences can't appear in legitimate content?
- [ ] Tests check properties (valid JSON, required fields) rather than exact wording?
- [ ] Repetition handled (penalty, better prompt, or post-check)?
- [ ] Logprobs used where confidence matters (key fields)?
- [ ] Number of choices (`n`) and their cost justified?

## 11. Interview questions with answers
> **In one line:** short, spoken-style answers to the questions asked most.
>
> **Picture:** flashcards you can say out loud in 30 seconds each.

**Q1. How does an LLM generate text?**
One token at a time: it scores every vocabulary token, softmax turns scores into probabilities, a sampling rule picks one, and it's appended to the input for the next step, until a stop condition.

**Q2. What does temperature do?**
Divides the logits before softmax. Low temperature sharpens the distribution (safer, repetitive); high flattens it (varied, more errors). At 0 it's greedy. OpenAI allows 0 to 2, default 1.

**Q3. Top-p vs top-k?**
Top-k keeps a fixed number of top tokens; top-p keeps the smallest set whose probability reaches p, so it adapts: small when the model is confident, large when unsure.

**Q4. Why not always use greedy decoding?**
It tends to repeat and sound flat (the toy model looped "the cat ate…"), and it can't give variety where variety is wanted. For extraction, near-greedy is right.

**Q5. What is softmax?**
p_i = e^(z_i) ÷ Σ e^(z_j): turns any scores into positive probabilities that sum to 1; a gap of 2 in scores is a 7.4× ratio in probability.

**Q6. What does `finish_reason: length` mean and what do you do?**
The output hit the token limit and is cut off. Raise the limit, ask for a shorter format, or continue the generation; never parse it as complete.

**Q7. Is temperature 0 deterministic?**
Not fully: providers say identical requests can still differ. Seeds are best effort. Design tests and caches accordingly.

**Q8. What are logprobs good for?**
Seeing how confident the model was per token: flagging low-confidence fields for review, comparing candidate labels, or debugging prompts.

**Q9. What does `frequency_penalty` do?**
Lowers the score of tokens that already appeared, in proportion to how often, reducing verbatim repetition. OpenAI's range is −2 to 2.

**Q10. Should you tune temperature and top_p together?**
No; the reference recommends changing one. Both control randomness, and changing both makes effects hard to attribute.

## 12. Scenario-based questions
> **In one line:** realistic situations an interviewer describes, with what you'd do.
>
> **Picture:** a flight simulator for generation settings.

1. **An invoice extractor returns different due dates on reruns of the same PDF.** Temperature is too high for extraction. Use 0 (or near it), a strict output format, and validate the date.
2. **The JSON from the model sometimes fails to parse at the end.** `finish_reason` is `length`: the output was cut off. Raise the token limit or shrink the schema, and check `finish_reason` before parsing.
3. **Marketing complains that slogans all sound the same.** Temperature is low or near-greedy. Raise it to about 0.9 (or top_p 0.95), ask for several distinct options in one call, and let a person choose.
4. **A chatbot repeats the same sentence three times.** Greedy-style repetition. Add a frequency penalty, lower the token limit, and improve the prompt ("answer in at most 3 sentences").
5. **Answers stop after the first line.** A stop sequence of "\n" was set. Use a sentinel that can't appear in content (for example `###END###`), or no stop sequence.
6. **A regression test with exact expected text breaks after a provider update.** Exact text isn't stable across versions, even at temperature 0. Test properties (fields, formats, facts present) and pin model versions.
7. **A teammate set temperature 1.8 "for creativity" and outputs contain gibberish.** The tail of the distribution is being sampled. Bring it back below about 1.2, or use top_p to cut the tail.
8. **The team sets both temperature 0.2 and top_p 0.3 and can't explain a behaviour change.** Two knobs on one effect. Keep one at its default and tune the other.
9. **A support bot sometimes gives a confident wrong refund amount.** Confidence isn't correctness. Compute amounts in code and give them to the model, or check logprobs on the amount tokens and route low-confidence answers to a person.
10. **The bill doubled after someone set `n = 2`.** Every choice is billed. Remove it unless you actually use both answers.
11. **A classifier must pick one of 5 labels, but sometimes writes a sentence instead.** Use temperature 0, list the labels, ask for the label only (or use structured output, Day 3), and validate it against the allowed set.
12. **A stop sequence never triggers even though the text clearly contains it.** It's checked per token, and the sequence spans two tokens. Check the accumulated text (or rely on the API's stop handling).
13. **Users want the same story every time they press "regenerate" with the same settings.** Seeds are best effort only. Store the generated story and replay it rather than regenerating.
14. **A product owner asks whether a lower temperature makes answers more correct.** It makes them more consistent, not more correct: if the most likely answer is wrong, temperature 0 gives the wrong answer every time. Grounding (Days 7–8) improves correctness.

## 13. Practice tasks
> **In one line:** small changes to today's programs that build real understanding.
>
> **Picture:** a gym session for the ideas you just read.

1. In `BigramGreedy`, add the sentence "the cat sat on the sofa ." to the corpus. Predict the new greedy text, then run it.
2. In `Softmax`, change Paris's logit to 2.0 (a tie with London). Predict both probabilities.
3. In `Temperature`, add T = 0.05 and T = 5.0. What happens to entropy at each end?
4. In `TopP`, find the smallest top_p that keeps all six colours.
5. In `SampleCounts`, change the seed to 1 and compare the counts at T = 1.0 with the expected 816/122/55/7 pattern. Why are they close but not identical?
6. In `StopRules`, add the stop sequence ":" and predict all three outputs.

## 14. Quick revision
> **In one line:** the whole day in ten lines.
>
> **Picture:** the sticky note on your monitor.

- Generation loop: score all tokens → softmax → pick one → append → repeat until stop or limit.
- Softmax: p_i = e^(z_i) ÷ Σ e^(z_j); a logit gap of 2 is a 7.4× probability ratio.
- Greedy = always the top token; tends to repeat (the toy looped "the cat ate…").
- Temperature divides logits: low = sharp and safe, high = flat and varied; 0 = greedy. OpenAI: 0–2, default 1.
- Top-k keeps k tokens; top-p keeps the smallest set reaching p (adaptive). Change temperature or top_p, not both.
- Sampling: a uniform draw walked through cumulative probabilities; a fixed seed repeats exactly locally, best effort on APIs.
- Stop sequences end generation and are not returned; check them on the text. Up to 4 on OpenAI.
- `finish_reason`: stop, length (truncated!), content_filter, tool_calls.
- Logprobs show confidence per token; frequency_penalty reduces repetition; `n` choices are all billed.
- Low temperature = consistent, not correct; correctness comes from grounding and validation.

---

**Next:** [Day 2 practice set](day-02-practice-problems.md), then [Day 3: Prompt engineering](day-03-prompt-engineering.md).
