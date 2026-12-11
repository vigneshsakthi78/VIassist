# AI Engineering Day 13: Fine-tuning vs RAG vs Prompting

**Goal:** learn the three main ways to make a model fit your product (better prompts, retrieval-augmented generation, fine-tuning), what each one changes, what each costs, and how to choose with measurements instead of fashion. You'll see small JDK 21 simulations, needing no libraries and no network, of few-shot prompting, fresh knowledge through retrieval, training-data checks, a cost break-even, a tiny training run that overfits, and an evaluation-based decision. Real Spring AI code is marked `// not run`.

**Facts used today (from OpenAI's "Model optimization" guide, read without saving):**
- The recommended workflow: choose examples that reflect production and define what a good response looks like, write a prompt and **measure a baseline**, then change instructions or context and **compare on held-out examples**. "The prompt engineering process may be all you need."
- Good prompts include relevant context (for example "data from private databases or current, up-to-the-minute information"), clear instructions, and example outputs (**few-shot learning**).
- Fine-tuning gives a model examples of the inputs and outputs you expect. Benefits listed: more examples than fit in one context window, **shorter prompts** (lower token cost and latency), training on proprietary data without sending it in every request, and making **a smaller, cheaper, faster model** excel at one task. It is described as "time-consuming".
- Methods listed: **supervised fine-tuning (SFT)** with correct example responses (classification, format, instruction-following fixes), vision fine-tuning, and **direct preference optimization (DPO)** with a better and a worse response per prompt (tone, style, focus). Training data is uploaded as **JSONL**; then you evaluate the result.
- Provider offerings change: on that page today, OpenAI fine-tuning is in a wind-down, where eligible existing customers can create new training jobs until 15 December 2026 and inference ends when the base model shuts down. Check the current offering of whichever provider you use.

## 1. Three levers, two kinds of problem
> **In one line:** prompting changes the instructions, RAG changes the knowledge the model sees at answer time, and fine-tuning changes the model's weights (its habits); knowledge problems usually need RAG, behaviour and format problems need prompting first and fine-tuning only when prompting can't get there.
>
> **Picture:** a new employee: a clear briefing (prompt), a library card to look things up (RAG), or months of on-the-job training that changes how they work (fine-tuning).

| Lever | What changes | Good for | Bad for | Effort to change |
|---|---|---|---|---|
| Prompting | Instructions and examples in each request | Format, tone, task rules, quick iteration | Large or changing knowledge | Minutes |
| RAG | Documents retrieved into each request | Private, fresh, permission-filtered facts with citations | Teaching a new style or skill | Days (index, retrieval, evaluation) |
| Fine-tuning | The model's weights | Consistent format or style, narrow tasks on a small model, shorter prompts | Facts that change, per-user permissions, citing sources | Weeks (data, training, evaluation, redeploy) |

The helper below encodes the usual reasoning as rules, so you can see which requirement points where:

```java
import java.util.*;                                                             // lists

public class LeverAdvisor {                                                     // rule-of-thumb choice
    record Need(String name, boolean privateOrFreshFacts, boolean needsCitations, boolean strictFormatPromptFails, boolean highVolumeNarrowTask) {} // requirements

    static String advise(Need n) {                                              // combine rules
        List<String> picks = new ArrayList<>(List.of("prompting"));             // always start here
        if (n.privateOrFreshFacts() || n.needsCitations()) picks.add("RAG");    // knowledge problem
        if (n.strictFormatPromptFails() || n.highVolumeNarrowTask()) picks.add("fine-tuning (after measuring)"); // behaviour or cost problem
        return String.join(" + ", picks);                                       // the mix
    }                                                                           // end advise

    public static void main(String[] args) {                                    // five products
        List<Need> needs = List.of(                                             // requirements per product
            new Need("email subject-line writer", false, false, false, false),  // simple task
            new Need("HR policy assistant", true, true, false, false),          // private, changing documents
            new Need("ticket classifier, 2M a day", false, false, false, true), // narrow, huge volume
            new Need("insurance claim extractor", true, false, true, false),    // facts plus strict format
            new Need("legal research with sources", true, true, true, false));  // all of it
        for (Need n : needs) System.out.printf("%-30s -> %s%n", n.name(), advise(n)); // advice
    }                                                                           // end main
}                                                                               // end class
```

```text
email subject-line writer      -> prompting
HR policy assistant            -> prompting + RAG
ticket classifier, 2M a day    -> prompting + fine-tuning (after measuring)
insurance claim extractor      -> prompting + RAG + fine-tuning (after measuring)
legal research with sources    -> prompting + RAG + fine-tuning (after measuring)
```

The most common mistake is the reverse: fine-tuning a model on company documents so it "knows" them. It learns the style, remembers facts unreliably, can't cite them, can't respect who may see what, and is out of date at the next policy change.

## 2. Prompting first: few-shot examples
> **In one line:** examples in the prompt show the model what you want; more examples often help, but each one costs tokens on every request, so you measure where the gains stop.
>
> **Picture:** showing a new cashier three sample receipts instead of reading them the whole manual.

The simulation stands in for a model with a simple rule: a ticket gets the label of the example it shares the most words with. With more examples per label in the "prompt", it classifies better, and the prompt gets longer:

```java
import java.util.*;                                                             // collections

public class FewShotTradeoff {                                                  // accuracy vs prompt size
    static final String[][] EXAMPLES = {                                        // label, example text (pool for the prompt)
        {"billing", "charged twice on my card"}, {"delivery", "parcel has not arrived yet"}, {"returns", "how do i return these shoes"}, // 1st example per label
        {"billing", "refund missing from my bank"}, {"delivery", "courier left parcel at wrong address"}, {"returns", "return label not working"}, // 2nd
        {"billing", "invoice shows wrong price"}, {"delivery", "tracking stuck for a week"}, {"returns", "exchange the jacket for a smaller size"}}; // 3rd
    static final String[][] TEST = {                                            // held-out tickets with true labels
        {"billing", "i was charged twice"}, {"delivery", "my parcel is late"}, {"returns", "can i return a jacket"}, {"billing", "where is my refund"}, // tests 1-4
        {"delivery", "tracking has not moved"}, {"returns", "the return label failed"}, {"billing", "the invoice price is wrong"}, {"delivery", "courier went to the wrong address"}}; // tests 5-8

    static Set<String> words(String s) { return new HashSet<>(Arrays.asList(s.split(" "))); } // bag of words

    static String classify(String text, int perLabel) {                         // best overlap among the first perLabel examples per label
        String best = "?"; int bestScore = -1;                                  // running best
        for (int i = 0; i < perLabel * 3; i++) {                                // examples in the prompt
            Set<String> common = words(text); common.retainAll(words(EXAMPLES[i][1])); // shared words
            if (common.size() > bestScore) { bestScore = common.size(); best = EXAMPLES[i][0]; } // first best wins ties
        }                                                                       // end examples
        return best;                                                            // predicted label
    }                                                                           // end classify

    public static void main(String[] args) {                                    // 1, 2 and 3 examples per label
        for (int k = 1; k <= 3; k++) {                                          // prompt sizes
            int correct = 0, words = 0;                                         // accuracy and prompt length
            for (String[] t : TEST) if (classify(t[1], k).equals(t[0])) correct++; // score the test set
            for (int i = 0; i < k * 3; i++) words += EXAMPLES[i][1].split(" ").length; // example words in the prompt
            System.out.printf("%d per label: %d/%d correct, %d example words in every prompt%n", k, correct, TEST.length, words); // trade-off
        }                                                                       // end sizes
    }                                                                           // end main
}                                                                               // end class
```

```text
1 per label: 6/8 correct, 16 example words in every prompt
2 per label: 6/8 correct, 31 example words in every prompt
3 per label: 7/8 correct, 47 example words in every prompt
```

Here the second example per label gained nothing and the third gained one ticket, while the example text in every prompt tripled. Real models are far better than word overlap, but the lesson holds: each example adds tokens to every call, and the gain has to be measured, not assumed. Measure on held-out examples that weren't used as few-shot examples, or you'll fool yourself.

## 3. RAG for knowledge that changes
> **In one line:** facts that change, are private, or depend on who's asking belong in a retrieval index that you can update in minutes and filter per user; a fine-tuned model only knows what was true on its training day.
>
> **Picture:** a printed encyclopedia (fine-tuned knowledge) vs a library with a librarian who checks your card (RAG).

```java
import java.util.*;                                                             // maps

public class FreshKnowledge {                                                   // trained snapshot vs live index
    record Doc(String text, String audience) {}                                 // a fact and who may see it

    public static void main(String[] args) {                                    // the refund window changes after training
        Map<String, Doc> trainedSnapshot = Map.of("refund window", new Doc("30 days", "all")); // what fine-tuning baked in (March)
        Map<String, Doc> index = new HashMap<>(Map.of(                          // the live document index
            "refund window", new Doc("30 days", "all"),                         // same as training time
            "bonus policy", new Doc("paid in June", "employees")));             // internal
        index.put("refund window", new Doc("14 days (from 1 May)", "all"));     // policy update: one re-index, minutes
        for (String user : List.of("customer", "employees")) {                  // two kinds of user
            for (String q : List.of("refund window", "bonus policy")) {         // two questions
                Doc live = index.get(q);                                        // retrieval
                String rag = live != null && (live.audience().equals("all") || live.audience().equals(user)) ? live.text() + " [source: " + q + "]" : "not available to you"; // permission filter
                Doc old = trainedSnapshot.get(q);                               // what the fine-tuned model "remembers"
                String ft = old == null ? "(guesses)" : old.text() + " (no source)"; // no update, no permissions, no citation
                System.out.printf("%-9s | %-13s | RAG: %-48s | fine-tuned only: %s%n", user, q, rag, ft); // compare
            }                                                                   // end questions
        }                                                                       // end users
    }                                                                           // end main
}                                                                               // end class
```

```text
customer  | refund window | RAG: 14 days (from 1 May) [source: refund window]     | fine-tuned only: 30 days (no source)
customer  | bonus policy  | RAG: not available to you                             | fine-tuned only: (guesses)
employees | refund window | RAG: 14 days (from 1 May) [source: refund window]     | fine-tuned only: 30 days (no source)
employees | bonus policy  | RAG: paid in June [source: bonus policy]              | fine-tuned only: (guesses)
```

| Requirement | RAG | Fine-tuning |
|---|---|---|
| Update a fact | Re-index a document (minutes) | Retrain and redeploy (days to weeks) |
| Per-user permissions | Filter at retrieval | Impossible: all users get the same weights |
| Cite the source | Yes, the retrieved chunk | No |
| Remove data (deletion request) | Delete from the index | Retrain without it |
| Cost per request | More input tokens (retrieved chunks) | Can be lower (shorter prompts) |

## 4. Fine-tuning: what you actually prepare
> **In one line:** fine-tuning needs hundreds to thousands of high-quality input → output examples in the exact format you'll use in production, checked for duplicates, contradictions, balance and leakage into the test set, before any training starts.
>
> **Picture:** a cookery school is only as good as its recipe cards: wrong or duplicated cards teach wrong habits.

Each training example is one line of JSONL with the messages and the ideal answer. The checker below runs the usual data checks:

```java
import java.util.*;                                                             // collections

public class TrainingDataCheck {                                                // checks before a fine-tuning job
    record Ex(String input, String output) {}                                   // one example (input -> ideal output)

    public static void main(String[] args) {                                    // a tiny dataset with typical problems
        List<Ex> train = List.of(                                               // training examples
            new Ex("Parcel not here", "{\"label\":\"delivery\"}"),              // fine
            new Ex("Charged twice", "{\"label\":\"billing\"}"),                 // fine
            new Ex("charged twice", "{\"label\":\"billing\"}"),                 // duplicate after normalising
            new Ex("Refund missing", "{\"label\":\"refunds\"}"),                // label outside the allowed set
            new Ex("Wrong size", "{\"label\":\"returns\"}"),                    // fine
            new Ex("Courier lost it", "{\"label\":\"billing\"}"),               // contradicts similar delivery examples? flagged by review, not code
            new Ex("Invoice wrong", "label: billing"));                         // wrong output format
        List<Ex> test = List.of(new Ex("Wrong size", "{\"label\":\"returns\"}"), new Ex("App crashes", "{\"label\":\"other\"}")); // held-out set
        Set<String> labels = Set.of("billing", "delivery", "returns", "other"); // allowed outputs
        Set<String> seen = new HashSet<>(); Map<String, Integer> perLabel = new TreeMap<>(); // duplicates and balance
        for (Ex e : train) {                                                    // check each example
            String key = e.input().toLowerCase().trim();                        // normalised input
            if (!seen.add(key)) System.out.println("duplicate:     " + e.input()); // same input twice
            if (!e.output().matches("\\{\"label\":\"[a-z]+\"\\}")) { System.out.println("bad format:    " + e.output()); continue; } // must match production format
            String label = e.output().replaceAll(".*:\"|\"\\}", "");            // extract the label
            if (!labels.contains(label)) System.out.println("unknown label: " + label + " in \"" + e.input() + "\""); // outside the schema
            perLabel.merge(label, 1, Integer::sum);                             // balance count
        }                                                                       // end train
        for (Ex t : test) if (seen.contains(t.input().toLowerCase().trim())) System.out.println("leak:          \"" + t.input() + "\" is in both train and test"); // test contamination
        System.out.println("per label:     " + perLabel + " (\"other\" has no examples)"); // balance
    }                                                                           // end main
}                                                                               // end class
```

```text
duplicate:     charged twice
unknown label: refunds in "Refund missing"
bad format:    label: billing
leak:          "Wrong size" is in both train and test
per label:     {billing=3, delivery=1, refunds=1, returns=1} ("other" has no examples)
```

**Dry run: why "Wrong size" is a leak**

| Step | Value |
|---|---|
| Training inputs (normalised) | parcel not here, charged twice, refund missing, wrong size, courier lost it, invoice wrong |
| Test input "Wrong size" normalised | wrong size → found in the training set |
| Effect | The model has seen the answer; test accuracy looks better than real-world accuracy |
| Fix | Remove it from training or the test set; split by customer or by time, not randomly by line |

| Fine-tuning idea | Meaning |
|---|---|
| Supervised fine-tuning (SFT) | Learn from input → ideal output pairs |
| Preference tuning (DPO) | Learn from a better and a worse answer for the same input |
| LoRA (parameter-efficient) | Train small extra weight matrices instead of all weights; cheaper, swappable adapters (common with open models) |
| Distillation | Use a big model's good outputs as training data for a small model |
| Catastrophic forgetting | Narrow training can make the model worse at things it used to do; evaluate broadly |

## 5. The cost break-even of fine-tuning
> **In one line:** fine-tuning costs money up front (data work, training, evaluation) and saves money per request (shorter prompts, a smaller model); it pays off only above a certain volume, and only if quality holds.
>
> **Picture:** buying a coffee machine for the office: expensive on day one, cheaper per cup, worth it only if people drink enough coffee.

Option A: a large model with a 2,500-token prompt full of instructions and examples. Option B: a fine-tuned small model with a 300-token prompt. Both answer in 50 tokens. Prices and the one-off cost are examples:

```java
public class BreakEven {                                                        // when does fine-tuning pay off?
    public static void main(String[] args) {                                    // per-request costs and a one-off cost
        double a = (2500 * 2.50 + 50 * 10.00) / 1e6;                            // big model, long prompt ($ per million: 2.50 in, 10 out)
        double b = (300 * 0.30 + 50 * 1.20) / 1e6;                              // fine-tuned small model (0.30 in, 1.20 out)
        double oneOff = 10_000;                                                 // data preparation, training runs and evaluation
        System.out.printf("per request: A $%.5f, B $%.5f, saving $%.5f%n", a, b, a - b); // unit economics
        long breakEven = (long) Math.ceil(oneOff / (a - b));                    // requests needed to recover the one-off cost
        System.out.printf("break-even after %,d requests%n", breakEven);        // volume
        for (long perMonth : new long[]{100_000, 1_000_000, 10_000_000}) {      // three traffic levels
            System.out.printf("%,11d a month: A $%,10.2f, B $%,9.2f, pays back in %.1f months%n", perMonth, a * perMonth, b * perMonth, oneOff / ((a - b) * perMonth)); // monthly view
        }                                                                       // end levels
    }                                                                           // end main
}                                                                               // end class
```

```text
per request: A $0.00675, B $0.00015, saving $0.00660
break-even after 1,515,152 requests
    100,000 a month: A $    675.00, B $    15.00, pays back in 15.2 months
  1,000,000 a month: A $  6,750.00, B $   150.00, pays back in 1.5 months
 10,000,000 a month: A $ 67,500.00, B $ 1,500.00, pays back in 0.2 months
```

**Dry run: break-even volume**

| Step | Working | Result |
|---|---|---|
| A per request | (2,500 × 2.50 + 50 × 10) / 1M | $0.00675 |
| B per request | (300 × 0.30 + 50 × 1.20) / 1M | $0.00015 |
| Saving | 0.00675 − 0.00015 | $0.00660 |
| Break-even | 10,000 / 0.0066 = 1,515,151.5 → round up | 1,515,152 requests |

Hidden costs that move the break-even: retraining when the base model is retired or the task changes, keeping an evaluation set up to date, and hosting costs if you serve an open model yourself. Before fine-tuning, also try the cheap alternatives: a shorter prompt, prompt caching, or a small model with a good prompt.

## 6. What training does, in miniature
> **In one line:** training nudges weights after every mistake until the training examples come out right; with few examples the model memorises them, so it scores perfectly on training data and worse on new data (overfitting), which is why you always evaluate on held-out examples.
>
> **Picture:** a student who memorises last year's exam answers: perfect on those questions, lost on new ones.

A perceptron is the simplest trainable model: one weight per word, and the label is "billing" if the sum of the weights is positive. Each mistake moves the weights of that example's words towards the right answer:

```java
import java.util.*;                                                             // maps

public class TinyTraining {                                                     // supervised learning in miniature
    static final String[][] TRAIN = {                                           // +1 billing, -1 delivery
        {"+1", "charged twice for my order"}, {"-1", "my order has not arrived"}, {"+1", "refund for my order please"}, // 1-3
        {"-1", "parcel arrived damaged"}, {"+1", "invoice amount is wrong"}, {"-1", "courier lost my parcel"}}; // 4-6
    static final String[][] TEST = {                                            // new tickets
        {"+1", "i was charged twice"}, {"-1", "parcel still not arrived"}, {"+1", "payment taken twice"}, {"-1", "delivery is late"}}; // 1-4
    static final Map<String, Integer> w = new HashMap<>();                      // the weights

    static int predict(String text) {                                           // +1 or -1
        int sum = 0; for (String t : text.split(" ")) sum += w.getOrDefault(t, 0); // add word weights
        return sum > 0 ? 1 : -1;                                                // unknown words give 0, so ties go to delivery
    }                                                                           // end predict

    static int correct(String[][] data) { int c = 0; for (String[] d : data) if (predict(d[1]) == Integer.parseInt(d[0])) c++; return c; } // accuracy count

    public static void main(String[] args) {                                    // train for a few passes
        for (int epoch = 1; epoch <= 4; epoch++) {                              // passes over the data
            int mistakes = 0;                                                   // updates in this pass
            for (String[] d : TRAIN) {                                          // each example in order
                int y = Integer.parseInt(d[0]);                                 // true label
                if (predict(d[1]) != y) { mistakes++; for (String t : d[1].split(" ")) w.merge(t, y, Integer::sum); } // nudge on error
            }                                                                   // end examples
            System.out.printf("epoch %d: %d updates, train %d/6, test %d/4%n", epoch, mistakes, correct(TRAIN), correct(TEST)); // progress
        }                                                                       // end epochs
        System.out.println("weights: charged=" + w.get("charged") + ", twice=" + w.get("twice") + ", my=" + w.get("my") + ", is=" + w.get("is") + ", delivery=" + w.getOrDefault("delivery", 0)); // what it learned
    }                                                                           // end main
}                                                                               // end class
```

```text
epoch 1: 3 updates, train 6/6, test 3/4
epoch 2: 0 updates, train 6/6, test 3/4
epoch 3: 0 updates, train 6/6, test 3/4
epoch 4: 0 updates, train 6/6, test 3/4
weights: charged=1, twice=1, my=0, is=1, delivery=0
```

**Dry run: epoch 1, the first two examples**

| Example | Sum before | Prediction | True | Update |
|---|---|---|---|---|
| "charged twice for my order" | 0 (no weights yet) | −1 (delivery) | +1 | Each of its 5 words gets +1 |
| "my order has not arrived" | my 1 + order 1 = 2 | +1 (billing) | −1 | Each of its 5 words gets −1, so `my` and `order` go back to 0 |

Epoch 1 makes 3 updates (examples 1, 2 and 5), and from then on training is perfect, so training stops changing anything. On the test set, "payment taken twice" is right only thanks to "twice". "delivery is late" is wrong: "delivery" was never seen, and "is" picked up +1 from "invoice amount is wrong", so the model learned an accidental word. That is overfitting: perfect on the training data, fooled by coincidences on new data. Real fine-tuning has the same risk with small or narrow datasets, which is why OpenAI's workflow compares results on held-out examples.

## 7. Combining the levers, and what it looks like in Spring
> **In one line:** real systems mix levers: a prompt for rules, RAG for facts, and sometimes a fine-tuned model for format or cost; in Spring AI, using a fine-tuned model is usually just a different model name in the options.
>
> **Picture:** a well-run help desk: a briefing sheet, a knowledge base, and staff trained in the house style.

| Situation | Good mix |
|---|---|
| Company-docs chatbot | Prompt + RAG (Day 14) |
| Strict JSON extraction that prompts get 95% right | Prompt + structured output validation; fine-tune if the last 5% matters and volume is high |
| High-volume classifier | Fine-tuned small model, or distillation from a large model's labels |
| Brand voice for marketing copy | Prompt with examples; preference tuning if reviewers keep correcting the same things |
| Expert answers over changing regulations | RAG with citations; never rely on trained-in facts |

```java
// not run: needs Spring AI and a provider account with a fine-tuned model
String label = chatClient.prompt()                                              // same ChatClient as before
    .options(ChatOptions.builder()                                              // per-request options
        .model("ft:small-model:acme:tickets:2026-11")                           // the fine-tuned model's id (provider-specific format)
        .temperature(0.0)                                                       // repeatable classification
        .build())                                                               // options built
    .user("Courier left my parcel at the wrong address")                        // short prompt: the habits are in the weights
    .call()                                                                     // one call
    .content();                                                                 // e.g. {"label":"delivery"}
```

Because the model is only a configuration value, keep it in properties per environment, and run the same evaluation set against the base model and the fine-tuned one before switching.

## 8. Decide with an evaluation, not a hunch
> **In one line:** build an evaluation set first, measure each option's quality, cost and latency on it, and choose the cheapest option that meets your quality and latency targets.
>
> **Picture:** a taste test with a price tag: the cheapest dish that the judges still rate as good enough wins.

```java
import java.util.*;                                                             // lists

public class ChooseByEval {                                                     // pick the cheapest option that passes
    record Option(String name, int passed, int total, double costPer1k, int p95Ms) {} // evaluation results

    public static void main(String[] args) {                                    // results on the same 200-case evaluation set
        double minQuality = 0.90; int maxP95 = 2_000;                           // product targets
        List<Option> options = List.of(                                         // measured, not guessed
            new Option("big model, short prompt", 172, 200, 4.10, 1_900),       // baseline
            new Option("big model, prompt + 6 examples", 184, 200, 6.90, 2_100), // better but slow
            new Option("big model, prompt + RAG", 189, 200, 8.20, 1_950),       // best quality
            new Option("fine-tuned small model", 183, 200, 0.40, 600),          // cheap and fast
            new Option("small model, prompt + 6 examples", 168, 200, 0.70, 700)); // too weak
        Option best = null;                                                     // winner so far
        for (Option o : options) {                                              // check each
            double q = (double) o.passed() / o.total();                         // pass rate
            String verdict = q < minQuality ? "fails quality" : o.p95Ms() > maxP95 ? "fails latency" : "meets targets"; // gates
            System.out.printf("%-34s %5.1f%%  $%.2f/1k  p95 %,5d ms  %s%n", o.name(), 100 * q, o.costPer1k(), o.p95Ms(), verdict); // row
            if (verdict.equals("meets targets") && (best == null || o.costPer1k() < best.costPer1k())) best = o; // cheapest passing
        }                                                                       // end options
        System.out.println("choose: " + best.name());                           // decision
    }                                                                           // end main
}                                                                               // end class
```

```text
big model, short prompt             86.0%  $4.10/1k  p95 1,900 ms  fails quality
big model, prompt + 6 examples      92.0%  $6.90/1k  p95 2,100 ms  fails latency
big model, prompt + RAG             94.5%  $8.20/1k  p95 1,950 ms  meets targets
fine-tuned small model              91.5%  $0.40/1k  p95   600 ms  meets targets
small model, prompt + 6 examples    84.0%  $0.70/1k  p95   700 ms  fails quality
choose: fine-tuned small model
```

**Dry run: the gates**

| Option | Pass rate | Quality ≥ 90%? | p95 ≤ 2,000 ms? | Cost per 1,000 |
|---|---|---|---|---|
| Big, short prompt | 172 / 200 = 86.0% | No | | |
| Big + 6 examples | 92.0% | Yes | No (2,100) | |
| Big + RAG | 94.5% | Yes | Yes | $8.20 |
| Fine-tuned small | 91.5% | Yes | Yes | $0.40 ← cheapest passing |
| Small + 6 examples | 84.0% | No | | |

Two cautions: a 200-case set can't tell 91.5% from 92% reliably (a few cases either way), and if the questions need fresh facts, the fine-tuned model must still be combined with RAG. The evaluation set has to contain the kinds of questions where each option tends to fail.

## 9. Common mistakes
> **In one line:** most mistakes come from using the expensive lever for the wrong problem, or from deciding without an evaluation.
>
> **Picture:** buying a new car because the tyres are flat.

1. **Fine-tuning to add knowledge** (company docs, product catalogue) instead of RAG: stale facts, no citations, no permissions.
2. **Skipping prompt work:** fine-tuning before trying clear instructions, examples and structured output.
3. **No baseline:** changing three things at once without measuring the starting point.
4. **Testing on training data** (or near-duplicates), so results look better than reality.
5. **Small, messy datasets:** duplicates, contradictions, wrong formats and missing labels teach the wrong habits.
6. **Training data in a different format than production prompts,** so the habits don't transfer.
7. **Ignoring upkeep:** base models are retired, providers change offerings, tasks change; fine-tuned models need retraining and re-evaluation.
8. **Putting secrets or personal data into training data,** which can come back out in answers and can't be deleted without retraining.
9. **Comparing options on cost alone** (or quality alone) instead of quality, cost and latency together.
10. **Trusting tiny differences** on small evaluation sets (91.5% vs 92% on 200 cases is noise).

## 10. Every-corner checklist
> **In one line:** settle these before choosing a lever.
>
> **Picture:** the checklist a doctor runs before choosing between advice, medicine and surgery.

- [ ] Is the problem knowledge (facts) or behaviour (format, style, task skill)?
- [ ] Do facts change, need citations, or depend on the user's permissions? (→ RAG)
- [ ] Is there an evaluation set from real traffic, with held-out cases and clear pass criteria?
- [ ] Has the prompt baseline been measured, including examples and structured output?
- [ ] Would a smaller model with a good prompt be enough?
- [ ] For fine-tuning: enough clean, deduplicated, balanced examples in the production format, with no secrets or PII?
- [ ] Is the train/test split by time or customer, with no leakage?
- [ ] Break-even worked out, including data work, retraining and evaluation upkeep?
- [ ] Is the provider's fine-tuning offering available for the model you need, and for how long?
- [ ] Rollback plan: can you switch back to the base model by configuration?

## 11. Interview questions with answers
> **In one line:** short, spoken-style answers to the questions asked most.
>
> **Picture:** flashcards you can say out loud in 30 seconds each.

**Q1. Prompting vs RAG vs fine-tuning in one sentence each?**
Prompting changes the instructions per request; RAG adds retrieved documents per request; fine-tuning changes the model's weights with training examples.

**Q2. When do you choose RAG?**
When answers depend on private, changing or permission-restricted facts, or need citations.

**Q3. When do you choose fine-tuning?**
When prompting can't get a consistent format, style or narrow skill, or when high volume makes a fine-tuned smaller model with shorter prompts much cheaper, and an evaluation shows it holds quality.

**Q4. Why not fine-tune on company documents?**
Facts go stale, the model can't cite them, can't enforce who may see what, recalls facts unreliably, and every update needs retraining.

**Q5. What do you need for fine-tuning?**
Hundreds to thousands of clean input → output examples in the production format, a held-out evaluation set, a baseline to beat, and a plan for retraining.

**Q6. What is SFT, DPO and LoRA?**
SFT learns from ideal answers; DPO learns from a preferred and a rejected answer per input; LoRA trains small extra weight matrices instead of all the weights.

**Q7. What is distillation?**
Using a large model's outputs as training data to make a small model good at one task, for lower cost and latency.

**Q8. What is overfitting, and how do you detect it?**
Learning the training examples (including coincidences) instead of the general pattern; training scores rise while held-out scores stall or fall.

**Q9. How do you decide between options?**
Same evaluation set for every option; measure quality, cost and latency; pick the cheapest option that meets the targets; re-check with fresh data.

**Q10. Can you combine them?**
Yes, and most production systems do: a prompt for rules, RAG for facts, and sometimes a fine-tuned model for format or cost.

## 12. Scenario-based questions
> **In one line:** realistic situations an interviewer describes, with what you'd do.
>
> **Picture:** a flight simulator for choosing a lever.

1. **A manager wants to "train the model on our wiki".** Explain the knowledge vs behaviour split; propose RAG with permissions and citations; measure first.
2. **A JSON extractor is right 95% of the time with a good prompt.** Use structured output and validation with a retry; if the remaining errors cost a lot and volume is high, try fine-tuning and compare on the same set.
3. **A ticket classifier handles 3 million tickets a month on a large model.** Work out the break-even; try a small model with examples, then a fine-tuned small model or distillation; pick by evaluation.
4. **The fine-tuned model scores 98% in testing but 80% in production.** Leakage or unrepresentative test data. Check for train/test overlap, split by time, rebuild the test set from real traffic.
5. **Prices change weekly in the product catalogue.** RAG or a tool that reads the live database; never trained-in prices.
6. **Marketing wants a consistent brand voice.** Start with a style guide and examples in the prompt; if editors keep fixing the same things, collect preferred and rejected pairs for preference tuning.
7. **A provider retires the base model of your fine-tune.** Keep the training data and evaluation set; retrain on a supported model or move to prompting, and compare before switching.
8. **The training data contains customer emails with phone numbers.** Redact before training; personal data in weights can resurface and can't be deleted without retraining.
9. **A fine-tuned model got better at its task but worse at simple chit-chat.** Narrow training caused forgetting; mix in general examples, or route other requests to the base model.
10. **Answers need sources for compliance.** RAG with citations; fine-tuning alone can't cite.
11. **Legal wants to delete a customer's data on request.** Easy in a RAG index; hard in fine-tuned weights. Another reason to keep personal facts out of training.
12. **Three prompt variants score 90.5%, 91% and 91.5% on 200 cases.** Differences are within noise; prefer the simplest or cheapest, or grow the evaluation set.
13. **Latency must be under 500 ms for autocomplete.** A small or fine-tuned model with a short prompt; RAG only if retrieval fits the budget.
14. **The team has 40 labelled examples and wants to fine-tune.** Too few; use them as few-shot examples and an evaluation set, collect more from production first.

## 13. Practice tasks
> **In one line:** small changes to today's programs that build real understanding.
>
> **Picture:** a gym session for the ideas you just read.

1. In `LeverAdvisor`, add a product: "chat over live stock levels". Which flags do you set, and what's the advice?
2. In `FewShotTradeoff`, add the test ticket "card charged two times". What label does it get with 1 example per label?
3. In `TrainingDataCheck`, add the test example "Parcel not here". What new line is printed?
4. In `BreakEven`, set the one-off cost to $40,000. How many requests until break-even?
5. In `TinyTraining`, add the training example `{"-1", "delivery is late again"}`. Does the test score change?
6. In `ChooseByEval`, raise the quality target to 93%. Which option is chosen?

## 14. Quick revision
> **In one line:** the whole day in ten lines.
>
> **Picture:** the sticky note on your monitor.

- Prompting changes instructions, RAG changes the knowledge seen at answer time, fine-tuning changes weights.
- Knowledge problems → RAG; behaviour and format problems → prompting first, fine-tuning if needed.
- Start with an evaluation set and a measured baseline; compare on held-out cases.
- Few-shot examples help but cost tokens on every request; measure the gain.
- RAG: fresh facts, permissions, citations, easy deletion.
- Fine-tuning: clean examples in production format, no leakage, no secrets, plan retraining.
- SFT (ideal answers), DPO (preferred vs rejected), LoRA (small adapters), distillation (big teaches small).
- Fine-tuning pays off above a break-even volume: one-off cost ÷ saving per request.
- Overfitting: perfect on training, fooled on new data; always evaluate held-out.
- Choose the cheapest option that meets quality and latency targets; provider offerings change, keep a rollback.

---

**Next:** [Day 13 practice set](day-13-practice-problems.md), then [Day 14: AI feature system design](day-14-ai-feature-system-design.md).
