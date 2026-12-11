# AI Engineering Day 1: What AI, ML and LLMs are (models, parameters, training vs inference, tokens, context windows)

**Goal:**
- Explain in plain words how AI, machine learning, deep learning and large language models (LLMs) fit inside each other.
- Understand what a "model" and its "parameters" really are, by training a tiny one in Java.
- Tell training from inference, and estimate the memory a model needs.
- Understand tokens and context windows, the two units every LLM bill and limit is measured in.

**How this note was checked:**
- Every program is plain Java run with JDK 21 on fixed data, with its real output pasted under it.
- Facts were read on 5 Dec 2026 (IST) from the **OpenAI Help Center, "Understanding and counting tokens"** and **Anthropic's glossary** (platform.claude.com):
  - **OpenAI:** a token can be a character, part of a word, a whole word or punctuation. For English text, 1 token ≈ 4 characters ≈ ¾ of a word, and 100 tokens ≈ 75 words. Token counts depend on the model's encoding and the language. Usage is reported as input (prompt) tokens and output (completion) tokens; reasoning tokens are billed as output. The context window and the maximum output are separate limits per model.
  - **Anthropic:** pretraining teaches a model to predict the next word; fine-tuning and RLHF then make it a helpful assistant. The context window is the model's "working memory", different from its training data. Even with temperature 0, results are not fully deterministic. On Anthropic's earlier models a token is about 3.5 English characters, and the newer tokenizer produces about 30% more tokens for the same text.
- Rules of thumb (6 × parameters × training tokens for training compute, 2 × parameters per generated token for inference) are labelled as approximations.

## 1. Words to know
> **In one line:** a model is a function with millions or billions of learned numbers (parameters); training finds those numbers from data, inference uses them to answer, and LLMs read and write text as tokens inside a limited context window.
>
> **Picture:** a recipe book written by watching a million cooks: writing the book is training, cooking from it is inference, and each recipe step is a token.

| Word | Plain meaning |
|---|---|
| AI (artificial intelligence) | Any computer system doing something we'd call "smart": playing chess, recognising faces, answering questions. |
| ML (machine learning) | AI that learns its behaviour from examples instead of hand-written rules. |
| Deep learning | ML with neural networks of many layers; behind images, speech and LLMs. |
| Model | A function with adjustable numbers inside; give it input, it gives output. |
| Parameters (weights) | The adjustable numbers. A "7B model" has about 7 billion of them. |
| Training | Adjusting the parameters, step by step, so outputs match the examples. Slow and very expensive; done once (or rarely). |
| Inference | Using the trained model to answer new inputs. Happens on every request; this is what an API call pays for. |
| LLM (large language model) | A deep learning model trained on huge amounts of text to predict the next token. |
| Token | The unit of text an LLM reads and writes: a word, part of a word, a character or punctuation. |
| Context window | The most tokens one request can hold: the prompt plus the answer. The model's working memory. |
| Pretraining | The first, huge training stage: predict the next token over a vast amount of text. |
| Fine-tuning / RLHF | Later training that turns a next-token predictor into a helpful assistant (RLHF = reinforcement learning from human feedback). |
| Hallucination | A fluent, confident answer that is wrong or made up. |

## 2. AI, ML, deep learning and LLMs: circles inside circles
> **In one line:** AI is the big circle; ML is the part of AI that learns from data; deep learning is ML with big neural networks; LLMs are deep learning models for text.
>
> **Picture:** Russian dolls: AI holds ML, ML holds deep learning, deep learning holds LLMs.

```text
┌──────────────────────── AI: any "smart" behaviour (rules, search, learning) ───────────────────────┐
│  chess engines with hand-written rules, route planners, expert systems                             │
│  ┌──────────────────── ML: behaviour learned from examples ───────────────────────────────────┐   │
│  │  spam filters, fraud scores, recommendations                                                │   │
│  │  ┌────────────── Deep learning: many-layer neural networks ─────────────────────────────┐   │   │
│  │  │  image recognition, speech to text                                                    │   │   │
│  │  │  ┌──────── LLMs: deep learning on text, predicting the next token ────────────────┐   │   │   │
│  │  │  │  chat assistants, code assistants, summarisers                                  │   │   │   │
│  │  │  └──────────────────────────────────────────────────────────────────────────────────┘   │   │   │
│  │  └──────────────────────────────────────────────────────────────────────────────────────────┘   │   │
│  └──────────────────────────────────────────────────────────────────────────────────────────────┘   │
└──────────────────────────────────────────────────────────────────────────────────────────────────────┘
```

The difference between a rule and learning is the heart of ML. A rule is written by a person ("if the subject contains FREE, it's spam"). A learned model looks at labelled examples and works out which words matter, and how much. This program learns word scores from six labelled messages and then classifies two new ones:

```java
import java.util.*;                                                             // maps and lists

public class LearnFromExamples {                                                // a tiny learned spam filter
    public static void main(String[] args) {                                    // learn, then use
        String[][] examples = {                                                 // labelled training data
            {"spam", "win free money now"}, {"spam", "free prize click now"}, {"spam", "claim your free money"}, // three spam messages
            {"ham", "meeting moved to monday"}, {"ham", "lunch on monday"}, {"ham", "your invoice for the meeting"}}; // three normal ones
        Map<String, int[]> counts = new TreeMap<>();                            // word -> {spam count, ham count}
        for (String[] e : examples)                                             // training: just counting here
            for (String w : e[1].split(" ")) counts.computeIfAbsent(w, k -> new int[2])[e[0].equals("spam") ? 0 : 1]++; // tally the word
        for (String test : new String[]{"free money monday", "monday meeting now"}) { // inference on new messages
            double score = 0;                                                   // positive = spammy
            for (String w : test.split(" ")) {                                  // each word votes
                int[] c = counts.getOrDefault(w, new int[2]);                   // unseen words count 0 and 0
                score += Math.log((c[0] + 1.0) / (c[1] + 1.0));                 // add-one smoothing; log ratio of spam to ham
            }                                                                   // end words
            System.out.printf("%-20s score %+.2f -> %s%n", test, score, score > 0 ? "spam" : "ham"); // decision
        }                                                                       // end tests
        System.out.println("learned: free " + Arrays.toString(counts.get("free")) + ", monday " + Arrays.toString(counts.get("monday")) + ", now " + Arrays.toString(counts.get("now"))); // what it learned
    }                                                                           // end main
}                                                                               // end class
```

```text
free money monday    score +1.39 -> spam
monday meeting now   score -1.10 -> ham
learned: free [3, 0], monday [0, 2], now [2, 0]
```

**Dry run: scoring "free money monday"** (counts are {spam, ham}; each word adds ln((spam + 1) ÷ (ham + 1)))

| Word | Counts | Ratio | Adds |
|---|---|---|---|
| free | {3, 0} | 4 ÷ 1 | +1.39 |
| money | {2, 0} | 3 ÷ 1 | +1.10 |
| monday | {0, 2} | 1 ÷ 3 | −1.10 |
| **Total** | | | **+1.39 → spam** |

Nobody wrote "free means spam"; the program found it in the data. That is all "learning" means: numbers adjusted from examples. LLMs do the same thing at a vastly larger scale, with billions of numbers and trillions of tokens.

## 3. What a model and its parameters are
> **In one line:** a model is a formula with blanks; the blanks are the parameters; training fills them in by nudging each one a little in the direction that reduces the error, again and again.
>
> **Picture:** tuning a guitar: pluck, listen how far off it is, turn the peg a little, repeat until it sounds right.

The smallest possible model is a straight line, `y = w × x + b`, with two parameters, `w` and `b`. Training starts them at 0 and uses **gradient descent**: measure the error, work out which way each parameter should move to reduce it, move a small step, repeat. The data below was made from `y = 2x + 1`, so a good training run should find w ≈ 2 and b ≈ 1:

```java
public class TrainALine {                                                       // training and inference for y = w*x + b
    public static void main(String[] args) {                                    // two parameters
        double[] xs = {1, 2, 3, 4}, ys = {3, 5, 7, 9};                          // training examples (made from y = 2x + 1)
        double w = 0, b = 0, lr = 0.05;                                         // parameters start at zero; learning rate = step size
        for (int epoch = 0; epoch <= 2000; epoch++) {                           // one epoch = one pass over the data
            double gw = 0, gb = 0, loss = 0;                                    // gradients and error for this pass
            for (int i = 0; i < xs.length; i++) {                               // each example
                double err = (w * xs[i] + b) - ys[i];                           // prediction minus truth
                loss += err * err / xs.length;                                  // mean squared error
                gw += 2 * err * xs[i] / xs.length; gb += 2 * err / xs.length;   // which way to move w and b
            }                                                                   // end examples
            if (epoch == 0 || epoch == 10 || epoch == 100 || epoch == 2000)      // print a few checkpoints
                System.out.printf("epoch %4d: w=%.3f b=%.3f loss=%.5f%n", epoch, w, b, loss); // progress
            w -= lr * gw; b -= lr * gb;                                         // the update step: training
        }                                                                       // end training
        System.out.printf("inference: x=10 -> %.2f (true answer 21)%n", w * 10 + b); // using the trained parameters
    }                                                                           // end main
}                                                                               // end class
```

```text
epoch    0: w=0.000 b=0.000 loss=41.00000
epoch   10: w=2.084 b=0.754 loss=0.01015
epoch  100: w=2.022 b=0.937 loss=0.00067
epoch 2000: w=2.000 b=1.000 loss=0.00000
inference: x=10 -> 21.00 (true answer 21)
```

**Dry run: the first update** (w = 0, b = 0, so every prediction is 0)

| x | y | prediction | error | 2·err·x ÷ 4 | 2·err ÷ 4 |
|---|---|---|---|---|---|
| 1 | 3 | 0 | −3 | −1.5 | −1.5 |
| 2 | 5 | 0 | −5 | −5.0 | −2.5 |
| 3 | 7 | 0 | −7 | −10.5 | −3.5 |
| 4 | 9 | 0 | −9 | −18.0 | −4.5 |
| | | | **sum** | **gw = −35** | **gb = −12** |

So w becomes 0 − 0.05 × (−35) = 1.75 and b becomes 0 − 0.05 × (−12) = 0.6 after one step. The loss at epoch 0 is (9 + 25 + 49 + 81) ÷ 4 = 41.

An LLM is the same idea with billions of parameters instead of two, a far more complex formula (a neural network called a transformer), and "predict the next token" instead of "predict y". The update rule is the same in spirit: compute the error, nudge every parameter.

**Learning rate matters:** too small and training crawls; too big and the parameters overshoot and the loss explodes. Try `lr = 0.2` in the program and watch it diverge.

## 4. Training vs inference: who pays for what
> **In one line:** training is a one-time, enormous job that fills in the parameters; inference is a per-request job that only reads them; as an AI engineer you almost always pay for inference, by the token.
>
> **Picture:** building a power station once (training) versus paying the electricity bill every month (inference).

| | Training | Inference |
|---|---|---|
| What happens | Parameters are adjusted from data | Parameters are only read |
| How often | Once per model version (weeks or months) | On every request (milliseconds to seconds) |
| Who does it | The model provider (or you, when fine-tuning) | You, through an API or your own servers |
| Cost driver | Parameters × training tokens | Parameters × tokens in and out |
| What you see | A model name and version | A bill per million tokens, latency, rate limits |

Two rough rules (approximations, good to within a small factor) let you reason about size:
- **Memory to hold the weights** = parameters × bytes per parameter: 4 bytes in 32-bit floats, 2 in 16-bit, 1 in 8-bit, 0.5 in 4-bit ("quantised").
- **Compute:** training ≈ 6 × parameters × training tokens operations; generating one token ≈ 2 × parameters operations.

```java
public class ModelSize {                                                        // memory and compute rules of thumb
    public static void main(String[] args) {                                    // a 7-billion-parameter model
        double params = 7e9;                                                    // 7B parameters
        String[] fmt = {"fp32", "fp16", "int8", "int4"}; double[] bytes = {4, 2, 1, 0.5}; // number formats and bytes per parameter
        for (int i = 0; i < fmt.length; i++) System.out.printf("%s: %.1f GB of weights%n", fmt[i], params * bytes[i] / 1e9); // memory to load the model
        double trainTokens = 2e12;                                              // (assumption) 2 trillion training tokens
        System.out.printf("training: about %.1e operations%n", 6 * params * trainTokens); // 6 x N x D
        System.out.printf("inference: about %.1e operations per generated token%n", 2 * params); // 2 x N
        System.out.printf("ratio: training = generating %.1e tokens%n", 6 * params * trainTokens / (2 * params)); // = 3 x D
    }                                                                           // end main
}                                                                               // end class
```

```text
fp32: 28.0 GB of weights
fp16: 14.0 GB of weights
int8: 7.0 GB of weights
int4: 3.5 GB of weights
training: about 8.4e+22 operations
inference: about 1.4e+10 operations per generated token
ratio: training = generating 6.0e+12 tokens
```

What the numbers decide: a 7B model needs 14 GB of GPU memory in 16-bit (plus working memory for the context), so it fits on one large GPU; 4-bit quantisation brings it to 3.5 GB, small enough for a laptop, at some cost in quality. Training it costs as much compute as generating trillions of tokens, which is why almost every team uses a trained model rather than training their own.

## 5. Tokens: how an LLM sees text
> **In one line:** text is cut into tokens from a fixed vocabulary of common words and word pieces; common words are one token, rare words are several; in English one token is about 4 characters or ¾ of a word.
>
> **Picture:** Lego bricks: common shapes come as one big brick, unusual shapes are built from several small ones.

Real tokenizers (such as byte-pair encoding, BPE) learn their vocabulary from data. This toy tokenizer uses a small fixed vocabulary and the "longest match first" rule, which shows the key behaviour: known words are one token, unknown words break into pieces, and anything unknown falls back to single characters:

```java
import java.util.*;                                                             // sets and lists

public class ToyTokenizer {                                                     // greedy longest-match tokenizer
    static final Set<String> VOCAB = Set.of("the", " the", " cat", " sat", " on", " mat", "un", "believ", "able", " un", "ing", " play", "!"); // a tiny vocabulary

    static List<String> tokenize(String text) {                                 // cut text into tokens
        List<String> out = new ArrayList<>(); int i = 0;                        // tokens so far, position
        while (i < text.length()) {                                             // until the end of the text
            int best = 1;                                                       // fall back to one character
            for (int len = Math.min(8, text.length() - i); len > 1; len--)      // try the longest piece first
                if (VOCAB.contains(text.substring(i, i + len))) { best = len; break; } // found a vocabulary entry
            out.add(text.substring(i, i + best)); i += best;                    // take it and move on
        }                                                                       // end text
        return out;                                                             // the token list
    }                                                                           // end tokenize

    public static void main(String[] args) {                                    // three examples
        for (String s : new String[]{"the cat sat on the mat", " unbelievable!", " playing zx"}) { // common, rare, unknown
            List<String> t = tokenize(s);                                       // tokens
            System.out.printf("%-24s -> %d tokens %s (%.1f chars/token)%n", "\"" + s + "\"", t.size(), t.stream().map(x -> "[" + x + "]").reduce("", String::concat), (double) s.length() / t.size()); // show them
        }                                                                       // end examples
    }                                                                           // end main
}                                                                               // end class
```

```text
"the cat sat on the mat" -> 6 tokens [the][ cat][ sat][ on][ the][ mat] (3.7 chars/token)
" unbelievable!"         -> 4 tokens [ un][believ][able][!] (3.5 chars/token)
" playing zx"            -> 5 tokens [ play][ing][ ][z][x] (2.2 chars/token)
```

**Dry run: " unbelievable!"** (14 characters; longest match first)

| Position | Longest piece in the vocabulary | Token |
|---|---|---|
| 0 | " un" (3 chars) | [ un] |
| 3 | "believ" (6) | [believ] |
| 9 | "able" (4) | [able] |
| 13 | "!" (1) | [!] |

Things to remember about tokens:
- **Spaces are part of tokens:** `" the"` (with a leading space) and `"the"` are different tokens, which is why the OpenAI page notes that red, Red and " red" can tokenize differently.
- **Counts differ by model:** each model family has its own vocabulary. The same text can be more or fewer tokens on another model; Anthropic's newer tokenizer produces about 30% more tokens than its earlier one.
- **Other languages and code often use more tokens per word** than English prose, so the 4-characters rule is only for English.
- **Rough English rule:** tokens ≈ characters ÷ 4 ≈ words ÷ 0.75. For exact counts, use the provider's tokenizer or token-counting endpoint.

## 6. Context windows: the working memory
> **In one line:** every request must fit in the context window: system prompt + conversation history + documents + the answer you allow; when it doesn't fit, you must drop, shorten or summarise something.
>
> **Picture:** a desk of fixed size: the instructions, the papers you're reading and the page you're writing all have to fit on it at once.

The context window is not the model's knowledge. Knowledge comes from training; the window holds only what you send in this request. A chat app re-sends the history on every turn, so long conversations grow until they don't fit. This program keeps the system prompt and the newest turns, dropping the oldest ones, so that input plus the reserved answer fits:

```java
import java.util.*;                                                             // lists

public class ContextBudget {                                                    // fit a chat into the window
    public static void main(String[] args) {                                    // one request
        int window = 1_000, maxOutput = 200, system = 120;                      // tokens: window, answer reserve, system prompt
        int[] turns = {150, 90, 300, 60, 220, 140, 80};                         // token counts of past turns, oldest first
        int budget = window - maxOutput - system;                               // room left for history
        Deque<Integer> kept = new ArrayDeque<>(); int used = 0;                 // turns kept, tokens used
        for (int i = turns.length - 1; i >= 0; i--) {                           // walk from the newest turn backwards
            if (used + turns[i] > budget) break;                                // the next older turn doesn't fit
            kept.addFirst(i + 1); used += turns[i];                             // keep it (1-based turn number)
        }                                                                       // end walk
        System.out.println("history budget: " + budget + " tokens");            // window - answer - system
        System.out.println("kept turns " + kept + " using " + used + " tokens; dropped the oldest " + (turns.length - kept.size())); // result
        System.out.println("request = " + (system + used) + " in + up to " + maxOutput + " out = " + (system + used + maxOutput) + " of " + window); // the final budget
    }                                                                           // end main
}                                                                               // end class
```

```text
history budget: 680 tokens
kept turns [4, 5, 6, 7] using 500 tokens; dropped the oldest 3
request = 620 in + up to 200 out = 820 of 1000
```

**Dry run: walking back from the newest turn** (budget 680)

| Turn | Tokens | Running total | Fits? |
|---|---|---|---|
| 7 | 80 | 80 | yes |
| 6 | 140 | 220 | yes |
| 5 | 220 | 440 | yes |
| 4 | 60 | 500 | yes |
| 3 | 300 | 800 | **no: stop** |

Turns 1–3 are dropped. Smarter apps summarise the dropped turns into a short note instead of losing them, or keep important facts (the user's name, the order number) in a separate memory. Remember two separate limits from the OpenAI page: the **context window** and the **maximum output tokens**. And reasoning models need room for their hidden reasoning tokens too.

## 7. From next-token predictor to assistant
> **In one line:** pretraining on a huge amount of text makes a model that continues text; fine-tuning on examples of good answers and RLHF on human preferences turn it into an assistant that follows instructions.
>
> **Picture:** a student who has read the whole library (pretraining), then takes a course in answering customers (fine-tuning), then gets feedback from a manager on which answers were better (RLHF).

```text
huge text corpus ──► PRETRAINING (predict the next token) ──► base model: continues any text
                                                               │  "The capital of France is" → " Paris. The capital of Spain is…"
instruction examples ──► FINE-TUNING ──────────────────────────┤
human rankings of answers ──► RLHF ────────────────────────────┘
                                                               ▼
                                                     assistant model: follows instructions, refuses harmful ones
```

- **Base model:** good at continuing text, not at answering. Ask it a question and it may continue with more questions.
- **Assistant (chat) model:** what APIs usually give you. It follows a system prompt and answers the user.
- **Knowledge cutoff:** training data stops at some date, so the model doesn't know later events unless you give them to it in the prompt (this is what retrieval, Days 5–8, is for).

## 8. What LLMs are good and bad at
> **In one line:** LLMs are great with language (summarise, rewrite, classify, extract, draft, explain code) and unreliable with exact facts, fresh information, precise arithmetic and anything that needs a guarantee.
>
> **Picture:** a brilliant, well-read intern who never says "I don't know": great first drafts, but you check the facts.

| Good at | Risky at | What engineers do about it |
|---|---|---|
| Summarising, rewriting, translating | Exact facts and quotes (hallucination) | Give the facts in the prompt (RAG) and ask for citations |
| Classifying and extracting into fields | Information newer than the training data | Retrieve current data at request time |
| Drafting text and code | Precise maths and counting | Let the model call a calculator or code (tools, Day 10) |
| Explaining and answering in natural language | Same answer every time | Low temperature, fixed prompts, validation; even temperature 0 isn't fully deterministic |
| Following examples in the prompt | Following instructions hidden in untrusted text | Treat inputs as data; guardrails (Day 12) |

## 9. Common mistakes
> **In one line:** most beginner mistakes come from treating an LLM like a database or a calculator, or forgetting that tokens are the unit of everything.
>
> **Picture:** using a dictionary as a phone book: it's full of words, but not the number you need.

1. **Thinking the model "knows" your company's data.** It only knows its training data plus what you put in the prompt.
2. **Counting words instead of tokens** when estimating cost or limits.
3. **Assuming the same text is the same number of tokens on every model.** Each tokenizer differs.
4. **Forgetting that output counts against the window too.** Input + maximum output must fit.
5. **Expecting identical answers every time.** Even temperature 0 isn't fully deterministic.
6. **Training or fine-tuning first.** Prompting and retrieval solve most problems faster and cheaper (Day 13).
7. **Trusting confident answers.** Fluency is not accuracy; check facts against sources.
8. **Sending the whole history forever.** Chats grow until they hit the window; trim or summarise.

## 10. Every-corner checklist
> **In one line:** before you ship anything with an LLM in it, you should be able to answer each of these.
>
> **Picture:** a pre-flight checklist taped to the cockpit door.

- [ ] Do I know which model (and version) I'm calling, and its context window and maximum output?
- [ ] Have I estimated tokens per request (input and output) and the cost per request?
- [ ] Does every request fit: system prompt + history + documents + reserved output?
- [ ] What happens when the conversation grows past the window (trim, summarise, memory)?
- [ ] Which facts must come from my data rather than the model's memory?
- [ ] What happens when the model is wrong? Who or what checks the answer?
- [ ] Is the output validated (format, length, allowed values) before it's used?
- [ ] Have I planned for non-determinism (tests that check properties, not exact text)?
- [ ] Is anything sensitive being sent to an outside provider (Day 12)?

## 11. Interview questions with answers
> **In one line:** short, spoken-style answers to the questions asked most.
>
> **Picture:** flashcards you can say out loud in 30 seconds each.

**Q1. What's the difference between AI, ML and deep learning?**
AI is any system showing "smart" behaviour. ML is AI that learns from examples instead of rules. Deep learning is ML with many-layer neural networks, which power image, speech and language models.

**Q2. What is an LLM?**
A deep learning model (a transformer) trained on a huge amount of text to predict the next token. With fine-tuning and RLHF it becomes an assistant that follows instructions.

**Q3. What are parameters?**
The numbers inside the model that training adjusts. A 7B model has about 7 billion; at 16 bits each that's 14 GB of weights.

**Q4. Training vs inference?**
Training adjusts parameters from data: rare, slow, very expensive. Inference uses fixed parameters to answer a request: every call, paid per token.

**Q5. What is a token?**
The unit an LLM reads and writes: a word, part of a word, a character or punctuation. In English about 4 characters or ¾ of a word; it varies by model and language.

**Q6. What is a context window?**
The maximum tokens in one request, input plus output. It's working memory, not knowledge; anything not in training data must be sent in it.

**Q7. Why do LLMs hallucinate?**
They generate likely-sounding text, not looked-up facts. When the right fact isn't in the context or well learned, a fluent wrong answer is still "likely". Grounding with retrieved documents and asking for citations reduces it.

**Q8. Why not just train our own model?**
Training costs as much compute as generating trillions of tokens and needs huge data and expertise. Prompting and retrieval on a provider's model usually solve the problem faster and cheaper.

**Q9. What is quantisation?**
Storing weights with fewer bits (8 or 4 instead of 16) to cut memory: 7B goes from 14 GB to 3.5 GB at 4-bit, at some cost in quality.

**Q10. What is a knowledge cutoff?**
The date the training data ends. The model doesn't know later events unless you give them in the prompt.

## 12. Scenario-based questions
> **In one line:** realistic situations an interviewer describes, with what you'd do.
>
> **Picture:** a flight simulator for your first week on an AI team.

1. **Your manager asks the chatbot about last week's product launch and it invents details.** The launch is after the knowledge cutoff and isn't in the prompt. Retrieve the launch notes and put them in the context (RAG), and tell the model to say "I don't know" when the context doesn't answer.
2. **The cost estimate was based on words and the bill is about a third higher.** Tokens, not words, are billed: 100 words ≈ 133 tokens in English, and more in other languages or code. Re-estimate with the provider's token counter.
3. **A chat works for 20 turns, then fails with a "context length exceeded" error.** The history is re-sent each turn and outgrew the window. Keep the newest turns, summarise the rest, and reserve room for the answer.
4. **The same question gives slightly different answers in a test.** Sampling and serving are non-deterministic, even at temperature 0. Test properties (contains the order number, valid JSON) rather than exact strings.
5. **A teammate wants to run a 70B model on a laptop with 32 GB of memory.** 70B at 16-bit is 140 GB, and even 4-bit is 35 GB. Use a smaller model, a hosted API, or a GPU server.
6. **Switching providers changed token counts for the same prompts.** Tokenizers differ (Anthropic's newer tokenizer makes about 30% more tokens than its older one). Re-measure tokens and cost on the new model before switching.
7. **A Hindi-language feature costs far more per message than English.** Non-English text often needs more tokens per word. Measure per language and budget separately.
8. **Someone says "the model learned from our users' chats yesterday".** Inference doesn't change parameters. Unless the provider trains on your data (check the terms), yesterday's chats only exist in your logs.
9. **The model's long answers get cut off mid-sentence.** The maximum output tokens was reached. Raise the limit, ask for a shorter format, or stream and continue.
10. **The CFO asks why we don't train our own model "to own it".** Compare the cost of training (compute for trillions of tokens, data, people) with inference fees; usually prompting plus retrieval is enough. Fine-tuning is a middle option (Day 13).
11. **A reasoning model's visible answer is short but the bill is high.** Reasoning tokens are billed as output even though you don't see them. Budget for them and set output limits.
12. **A product manager wants the bot to "remember everything about each customer".** The window is limited and costly. Store facts in a database and retrieve only the relevant ones per request.
13. **The model gets arithmetic on invoices wrong.** LLMs are unreliable at exact maths. Compute totals in Java and give the model the numbers, or let it call a calculator tool (Day 10).
14. **A demo with a base model rambles instead of answering.** Base models continue text; use the instruction-tuned (chat) model.

## 13. Practice tasks
> **In one line:** small changes to today's programs that build real understanding.
>
> **Picture:** a gym session for the ideas you just read.

1. In `LearnFromExamples`, add two more ham messages containing "free" (for example "free parking at the meeting"). Predict how the score of "free money monday" changes, then run it.
2. In `TrainALine`, set `lr = 0.2` and run it. What happens to the loss? Then try `lr = 0.01` and count how many epochs it needs to reach w = 2.000.
3. In `ModelSize`, compute the weights for a 70B model in each format. Which formats fit on an 80 GB GPU?
4. In `ToyTokenizer`, add `" zx"` to the vocabulary and predict the new token count of `" playing zx"`.
5. In `ContextBudget`, change `maxOutput` to 400. Which turns are kept now?
6. Take any paragraph from this note, count its characters, and estimate its tokens with the 4-characters rule.

## 14. Quick revision
> **In one line:** the whole day in ten lines.
>
> **Picture:** the sticky note on your monitor.

- AI ⊃ ML (learns from data) ⊃ deep learning (big neural networks) ⊃ LLMs (text, next token).
- A model is a formula with learned numbers (parameters); training adjusts them by gradient descent.
- Training: rare, huge, done by providers. Inference: every request, paid per token.
- Memory = parameters × bytes (7B: 28 / 14 / 7 / 3.5 GB in fp32 / fp16 / int8 / int4).
- Rules of thumb: training ≈ 6 × N × D; one generated token ≈ 2 × N operations.
- Token ≈ 4 English characters ≈ ¾ word; 100 tokens ≈ 75 words; varies by model and language.
- Context window = input + output; it's working memory, not knowledge.
- Pretraining → fine-tuning → RLHF turns a text continuer into an assistant.
- LLMs: great with language, risky with facts, fresh data, maths and guarantees.
- Not fully deterministic even at temperature 0; test properties, not exact text.

---

**Next:** [Day 1 practice set](day-01-practice-problems.md), then [Day 2: How LLMs generate text](day-02-how-llms-generate-text.md).
