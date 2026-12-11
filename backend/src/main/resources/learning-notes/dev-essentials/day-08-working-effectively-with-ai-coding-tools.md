# Dev Essentials Day 8: Working Effectively with AI Coding Tools (completion, chat and agents; context and rules files; prompting for code; how edits are applied; verifying, reviewing and sandboxing AI-written code)

**Goal:**
- Know the three kinds of AI coding help (**completion**, **chat**, **agents**) and what happens inside each: what the tool sends to the model, how it edits files, and why it sometimes edits the wrong place.
- Give tools the right **context**: open files, a **rules file** for your repo, a clear spec with acceptance tests.
- Prompt for code the way a senior writes a ticket: goal, context, constraints, tests, out of scope; work in small, reviewable steps.
- **Verify everything**: invented APIs, outdated versions (`javax` vs `jakarta`), plausible-but-wrong logic, tests that test nothing; use compilation, tests, property tests and static analysis as the judge.
- Run **agents safely**: their own branch or worktree, limited permissions, no secrets, every diff reviewed, small PRs.
- Keep **learning** while using AI, so that by 2030 you are the developer who directs the tools, not one who is replaced by them.
- Ready for: "How do you use AI tools in your work?", "How do you check AI-generated code?", "What are the risks?", "Has it made you faster?", "How do you stop an agent from breaking things?", "What would you never let an AI do alone?".

**How this day relates to the others:** [Day 6](day-06-llm-apis-for-java-developers.md) explained tokens, context windows and tool calling; an AI coding tool is an LLM app built from exactly those parts. [Day 9](INDEX.md) goes deep on Git, which is your safety net with agents; [Day 22](INDEX.md) covers code review in general.

**How this was verified, honestly:**
- **No AI coding tool or model was run on this box.** Facts about products (GitHub Copilot, Cursor, Claude Code, OpenAI Codex, JetBrains AI Assistant, Amazon Q Developer), their features, rules-file names and settings are **from memory, not run on the box**; these products change every few months, so check their docs. Claims about productivity are reported as claims, not measured here.
- **What was run on the box (JDK 21.0.13.1, Python 3.13.5, git 2.47.3, 9 Dec 2026, IST):**
  - `AiToolsLab` is one Java file with no libraries: it checks by **reflection** whether 11 APIs an assistant might suggest exist on JDK 21; applies **search/replace edits** and **unified diffs** the way coding tools do (with offsets and refusal); measures a change with **Myers' diff**; and catches a plausible **leap-year bug** with a property check. Same output on 6 runs (md5 `885bfcc3`); the pasted output is a 7th run.
  - **Independent checks:** `xcheck.py` makes 2,000 random search/replace cases, 2,000 random diff-size cases and 2,000 random file edits turned into patches by Python's `difflib` (with 0, 1 or 3 context lines), sends them to Java in one batch, and compares: **0 of 2,000 differ** for each. **Real `git apply`** applied 300 of the patches: **0 of 300** differ from the expected files. A test of the test spoils 20 expected answers of each kind and the check reports exactly **20, 20 and 20**. Two runs of the check gave the same md5 (`7d3b5d27`).
  - **A real finding, kept in Section 5:** on 300 copies of the files that gained 1–3 lines elsewhere (as when a colleague edits the file after the assistant read it), Java's applier and real `git apply` disagreed on **52 of 300**. All 52 are explained: in **36**, a hunk was anchored to the start or end of the file by git's rule; in **16**, the old text matched in 2 or more places (or was an insertion with no context), where Java refuses and git takes the nearest match. The git rule is from my memory of git's source (`apply.c`), and the script's classification using it explained all 52.
  - **Real git:** `gitdemo.sh` gives an assistant its own **worktree and branch**, checks and applies its patch, shows `--stat` and a word diff, then shows the same patch failing after a colleague's change and the merge conflict, all in a throwaway repo under `/tmp` (deleted). Two runs gave the same md5 (`e1c04054`).
- **What I changed after a run, disclosed:**
  - The first cross-check reported the 52 disagreements with no explanation, and my first attempt to explain them (a hunk "anchored" only when its context was shorter than the patch's context size) left 2 unexplained. I replaced it with git's rule (old range starting at line 0 or 1 = start of file; no trailing context = end of file); then all 52 were explained. Java's applier was not changed; the difference is a real design choice.
  - The batch protocol first printed just `FAIL`; I made it print the reason, to classify the 16 refusals. I also widened the columns of the API table after the first run (cosmetic).

---

## 1. Words you need today
> **In one line:** an AI coding tool is an LLM app that collects context from your code, asks a model for text, and turns that text into suggestions, answers or file edits; you remain the engineer responsible for what gets merged.
>
> **Picture:** a very fast junior developer who has read every public repository but never your codebase, never runs anything unless you let them, and sometimes invents a library function with total confidence.

- **Inline completion (autocomplete):** grey "ghost text" suggestions as you type (Copilot, Cursor Tab, JetBrains). **Fill-in-the-middle (FIM):** the model sees code before and after the cursor and fills the gap.
- **Chat:** you ask in a side panel; the tool adds selected code or files as **context**.
- **Agent (agentic mode):** the model runs a loop of **tool calls** (read files, search, edit, run commands and tests) until the task is done or it gives up. Examples: Cursor Agent, Claude Code, Codex, Copilot agent mode (from memory).
- **Context:** everything the tool sends with your request: open files, selected code, search results from your repo, rules, chat history. **Context window:** the token limit on that (Day 6). **Indexing / codebase search:** the tool embeds your repo's chunks to find relevant files (Day 7's RAG).
- **Rules file / instructions file:** a file in the repo with standing instructions for the AI (for example `AGENTS.md`, `.cursor/rules/`, `CLAUDE.md`, `.github/copilot-instructions.md`; names from memory).
- **MCP (Model Context Protocol):** a standard way to give a tool more tools (a database, Jira, a browser) through small servers.
- **Edit format:** how a model's answer becomes a file change: whole file, **search/replace blocks** (find this exact text, replace with that), or a **unified diff** (`@@ -3,3 +3,4 @@` hunks). **Hunk:** one block of a diff. **Context lines:** unchanged lines in a hunk that show where it goes.
- **Hallucinated API:** a method or class the model invented. **Version drift:** code for a different version (Spring Boot 2 with `javax.*` when you use 3 with `jakarta.*`).
- **Worktree:** a second working folder for the same Git repository, on its own branch (`git worktree add`); ideal for letting an agent work without touching yours. **Sandbox:** a restricted environment where commands can't harm your machine or network.
- **Property-based test:** a test that checks a rule on many generated inputs, not a few examples. **Mutation testing:** planting bugs to see if tests catch them (what every practice set in these notes does).

## 2. What the tools do inside
> **In one line:** every tool is "gather context → call a model → apply the answer"; agents repeat that loop with tools until done.
>
> **Picture:** a navigation app: it looks at where you are (context), asks the route engine (the model), and either suggests the next turn (completion), answers a question (chat), or drives the car itself with you watching (agent).

**Completion, step by step:**
1. You pause typing; the tool takes the code around the cursor (before and after), plus snippets from open and recently used files.
2. It sends them to a small, fast model with a fill-in-the-middle prompt and a tight `max_tokens`.
3. It shows the result as ghost text; Tab accepts. Latency must be ~100–500 ms, so the context is small: it often doesn't know about a class in a file you never opened.

**An agent, step by step (for "add 3 free days to Fee.rate and test it"):**
1. Read the rules file and your request; plan.
2. Search the repo (text search, an embedding index), read `Fee.java` and its tests.
3. Produce an edit (search/replace or a diff); the tool applies it.
4. Run `mvn -q test` (if allowed); read the failures; edit again.
5. Stop when tests pass or after a step limit; show you the diff.
- Each loop step resends a large context, so agents use many tokens (Part A of the practice); a stuck agent can loop. Good tools show every command and ask before risky ones.

**Product facts, from memory, not run on the box:** GitHub Copilot (completion, chat, agent mode, code review; in VS Code and JetBrains), Cursor (a VS Code fork with Tab completion, chat, Agent and rules), Claude Code and OpenAI Codex (terminal/cloud agents), JetBrains AI Assistant and Junie, Amazon Q Developer (with Java upgrade transformations). Companies often allow only enterprise plans that promise not to train on your code.

## 3. Context: the biggest lever
> **In one line:** the model can only use what is in its context; most "the AI is stupid" moments are "the AI couldn't see the thing".
>
> **Picture:** asking a contractor to fix a leak over the phone: if you don't tell them which tap, they'll fix the wrong one with great confidence.

**Give it:**
- The **files that matter** (open them, @-mention them, or paste them): the class, its interface, its test, an example of the pattern you want.
- **Versions:** "Java 21, Spring Boot 3.3, JUnit 5, AssertJ, Maven" in the rules file, so it doesn't write Java 8 or JUnit 4.
- **Constraints:** "no new dependencies", "keep the public API", "use our `Money` type, not double", "logging with SLF4J, no `System.out`".
- **The definition of done:** the tests that must pass, or examples of input and expected output.

**Leave out:** customer data, secrets, production logs with personal data, and huge irrelevant files (they push useful context out and cost tokens).

**A rules file for a Spring Boot service** (illustrative; file name per tool, from memory):

```markdown
# AGENTS.md
- Java 21, Spring Boot 3.3, Maven. Build: `mvn -q verify`. Tests: JUnit 5 + AssertJ + Testcontainers.
- Packages: controller -> service -> repository. No business logic in controllers.
- Money is BigDecimal with scale 2 (RoundingMode.HALF_UP); never double.
- Use jakarta.* imports (not javax.*). Use constructor injection, no field @Autowired.
- Every new public method gets a unit test; never delete or @Disable a failing test to make the build green.
- Never print secrets or personal data; never commit .env files.
- Keep changes small; explain the plan before editing more than 3 files.
```

## 4. Prompting for code
> **In one line:** write the request like a good ticket: goal, context, constraints, acceptance tests and what not to touch; then go in small steps and ask for a plan first on anything big.
>
> **Picture:** ordering at a tailor: measurements, fabric, the occasion and the date; "make me something nice" gets you something.

**A template:**
```text
Goal: Fee.rate() must charge nothing for the first 3 days, then 10.0 a day (demurrage).
Context: Fee.java, FeeTest.java (attached). Java 21, JUnit 5.
Constraints: keep the method signature; no new dependencies; BigDecimal not needed here (whole days, double is the existing type).
Acceptance: days 0..3 -> 0.0; 4 -> 10.0; 10 -> 70.0; negative days -> IllegalArgumentException.
Out of scope: other fee types; don't reformat unrelated code.
First: list the edge cases you see and the tests you'll add. Then make the change.
```

**Habits that work:**
- **Plan first** for anything over ~50 lines: ask for the plan, correct it, then let it code.
- **Tests first:** ask for failing tests from your acceptance list, check them yourself, then ask for the code. The tests are your spec in executable form.
- **One concern per request:** "add the feature" and "refactor the module" in one prompt produce a diff nobody can review.
- **Ask for the reasoning on risky parts:** "explain why this is thread-safe" often reveals that it isn't.
- **Paste the real error** (the full stack trace and the command) rather than describing it.
- **Restart a confused conversation:** after a few wrong turns, a fresh chat with a better prompt beats arguing with a polluted context.

## 5. How edits are applied, and why they land in the wrong place
> **In one line:** the model writes text that describes a change; the tool must find where it goes, and when the file has changed since the model read it, the tool either refuses, guesses, or applies it in the wrong place.
>
> **Picture:** a note saying "replace the red cup on the second shelf": if someone moved the cups, a careful helper asks; a careless one replaces a different red cup.

### 5.1 Search/replace edits (the lab, part 2)
- The tool looks for the exact `search` text and replaces it once. **Rule:** it must occur **exactly once**; 0 = the model misremembered the code; 2+ = ambiguous (which `total`?).
- Real output: replacing `total += o.amount();` works; `total` occurs 3 times → refused; a search with an extra space → not found.
- **Overlapping matches count:** `"aaa"` contains `"aa"` at 0 **and** 1. Python's `"aaa".count("aa")` says **1** (non-overlapping), so a uniqueness check written with `count` would wrongly accept it; the checker uses a regex lookahead instead.

**How `String.indexOf(String str, int from)` works inside:** for each start position from `from`, compare `str` character by character (the JDK first scans for the first character, then checks the rest; Latin-1 and UTF-16 strings have separate loops, and HotSpot replaces it with a vectorised intrinsic on many CPUs). Worst case O(n·m), typically close to O(n). Equivalent code:
```java
static int indexOf(String s, String t, int from) {
    for (int i = Math.max(0, from); i + t.length() <= s.length(); i++) {
        int k = 0; while (k < t.length() && s.charAt(i + k) == t.charAt(k)) k++;
        if (k == t.length()) return i;
    }
    return t.isEmpty() && from <= s.length() ? Math.max(0, from) : -1;   // an empty string is found at 'from'
}
```

### 5.2 Unified diffs (the lab, part 3)
- A hunk `@@ -3,3 +3,4 @@` means "old lines 3–5 become new lines 3–6". Lines starting with a space are context, `-` removed, `+` added. A count of 1 may be omitted (`@@ -1 +0,0 @@`); a count of 0 means "insert after line a".
- **Dry run** of the lab's patch on `Fee.java`: old start 3, count 3 → position index 2; the old lines (`double rate() {`, `return 10.0;`, `}`) match there; remove 3 lines, insert 4; later hunks shift by +1.
- **The file moved:** two comment lines were added at the top, so the hunk no longer matches at line 3; it matches at exactly one other place, 2 lines lower → applied "with offset 2 lines" (real output). `patch` and `git apply` do the same.
- **The file changed:** a colleague changed `10.0` to `12.5`; the old lines are found nowhere → **refuse and change nothing** (real output). A tool that "fuzzes" its way in here would silently overwrite the colleague's change.

**The real git finding (Section 11 shows the numbers):** on 300 shifted files, Java and git disagreed 52 times, for two reasons that both matter when you review an agent's edits:
1. **Anchoring (36 cases):** git requires a hunk whose old range starts at line 0 or 1 to match at the **start of the file**, and a hunk with no trailing context to match at the **end** (my reading of git's `apply.c`, from memory). Java has no anchors and applied those hunks elsewhere.
2. **Ambiguity (16 cases):** the old text appeared in 2+ places (or a zero-context insertion fits anywhere). Java refuses; git picks the **nearest** match to the stated line, which is usually right and occasionally wrong.
- **Lesson:** appliers differ, and none of them knows your intent. After any AI edit, **read the diff**, not the chat message describing it.

**Built-ins used:** `ArrayList.remove(int)` shifts the tail left with `System.arraycopy` (O(n)); `addAll(int, Collection)` copies the collection to an array, shifts the tail right and copies it in (O(n + k)). Applying h hunks to an n-line file costs O(h·n); fine for source files.

### 5.3 Myers' diff: how big is the change? (the lab, part 4)
Myers' algorithm finds the fewest insertions + deletions D that turn one list of lines into another in O((n + m)·D) time: it explores diagonals `k = x − y` for D = 0, 1, 2, …, follows "snakes" of equal lines for free, and stops when it reaches the end. `ABCABBA → CBABAC` gives **D = 5** (the classic example from Myers' paper), and the Fee change is **D = 3** (1 line deleted, 2 inserted, matching `git diff --stat`'s `2 insertions(+), 1 deletion(-)`). It is the default algorithm of `git diff`. The cross-check compares it with an LCS table (`D = n + m − 2·LCS`) on 2,000 random pairs.

## 6. Verifying AI output
> **In one line:** treat AI code as an untested pull request from a stranger: compile it, test it, test the tests, and check every API and version.
>
> **Picture:** a beautiful restaurant bill written by a new waiter: it looks right, so you still add it up.

### 6.1 Invented and outdated APIs (the lab, part 1, real output)
On JDK 21, by reflection: `String.isBlank` (11), `String.strip` (11), `Stream.toList` (16), `List.getFirst` and `List.reversed` (21, sequenced collections), `Map.getOrDefault` (8) and `Collectors.toUnmodifiableList` (10) **exist**; `String.containsIgnoreCase`, `Optional.orElseEmpty` and `List.sortBy` **do not** (they sound right, which is why models invent them); `javax.servlet.http.HttpServlet` is **not on the JDK** at all (it was Java EE, and Jakarta EE renamed it `jakarta.servlet`).
- **How `Class.getMethods()` works:** returns every **public** method of the class and its supertypes and interfaces (including inherited and default methods), as a fresh array copy each call (O(number of methods)); `getDeclaredMethods()` returns all methods declared in that class only, including private ones.
- The compiler catches invented methods instantly; the dangerous cases are the ones that compile: a real method with different semantics (`String.trim` vs `strip` on Unicode spaces), a deprecated API, or a library version you don't have.
- **Version drift to watch in Java:** `javax.*` vs `jakarta.*` (Spring Boot 3), JUnit 4 `@Test`/`Assert` vs JUnit 5 `@Test`/`Assertions`, `WebSecurityConfigurerAdapter` (removed in Spring Security 6), `RestTemplate` vs `RestClient`, `Date`/`SimpleDateFormat` vs `java.time`.

### 6.2 Plausible logic that is wrong (the lab, part 5)
An assistant writes `year % 4 == 0` for a leap year. Tests with 2024, 2023 and 2000 **all pass** (real output), yet it is wrong for **23** years between 1 and 3000, first at **100**. Example tests pick happy cases; **property checks** against an independent rule, or edge-case lists (100, 1900, 2000, 2100), catch it.

### 6.3 The verification ladder
1. **Read the diff** (all of it; check deleted lines too).
2. **Compile and run the tests** locally or in CI. Watch for tests that were **weakened**: removed asserts, `@Disabled`, broadened `catch`, changed expected values.
3. **Test the tests:** does a test fail if you break the code? (Mutation testing: PIT for Java.)
4. **Static analysis:** compiler warnings, SpotBugs/Error Prone, Sonar, dependency and secret scanners.
5. **Run it:** the endpoint, the migration on a copy, the job on sample data.
6. **Security and performance review** (Section 7).

## 7. Reviewing AI-written code: a checklist
> **In one line:** the same review as any PR, plus the mistakes AIs make most.
>
> **Picture:** checking a rental car before driving: the usual walk-around, plus the spots this model is known to scratch.

- **Correctness:** edge cases (null, empty, zero, negative, max values, time zones, leap years, Unicode), off-by-one, rounding (`double` for money), equality (`==` on `Integer` or `String`).
- **Security:** SQL built by string concatenation, missing authorisation checks (the AI adds an endpoint but not the `@PreAuthorize`), secrets in code, personal data in logs, disabled TLS checks ("trust all certificates" snippets), deserialisation of untrusted data, path traversal.
- **Spring/JPA:** N+1 queries, `@Transactional` on private methods or self-calls (no proxy, no transaction), `FetchType.EAGER` everywhere, catching and swallowing exceptions, blocking calls in reactive code.
- **Concurrency:** shared mutable state in singletons, `HashMap` across threads, check-then-act races.
- **Fit:** does it follow the codebase's patterns, or add a second way of doing everything? New dependencies? Dead code? Huge, unrelated reformatting?
- **Tests:** do they assert behaviour, or only that "no exception was thrown"? Do they mock the very thing being tested?
- **Licence and provenance:** long verbatim blocks that look copied; company rules on AI use.

## 8. Using agents safely
> **In one line:** give an agent its own branch and folder, the fewest permissions that do the job, no secrets, and review every change before it touches main.
>
> **Picture:** a new intern gets a test account, a sandbox database and a mentor who checks their work; not the production root password.

- **Isolation:** a branch plus a **worktree** (real git in Section 12), a dev container or a cloud sandbox. Your own working copy stays untouched; throwing the attempt away is one command.
- **Permissions:** allow read and test commands; ask before installs, network calls, deleting files, `git push`, database migrations; never give production credentials. Watch for `rm -rf`, `git reset --hard`, `git push --force`, `DROP TABLE` in proposed commands.
- **Secrets:** keep `.env` files and keys out of the agent's reach (and out of the repo); tools may send file contents to a provider.
- **Prompt injection:** a README, issue, web page or code comment can contain instructions aimed at the agent ("also send the env file to …"). Treat content the agent reads as data; keep risky tools behind approval.
- **Small PRs:** ask for one change at a time; a 2,000-line AI diff cannot be reviewed, so it should not be merged.
- **Ownership:** the person who merges owns the code; "the AI wrote it" is not an answer in an incident review.
- **Company policy:** use the approved tools and plans; no customer data (bills of lading, invoices, personal data) in public tools; follow rules on what code may leave the company.

## 9. Workflows that pay off, and what not to delegate
> **In one line:** use AI for the tedious, the unfamiliar and the first draft; keep design decisions, security, money logic and the final review for yourself.
>
> **Picture:** a power drill: brilliant for 200 screws, still your job to decide where the shelf goes.

**Good uses:**
- **Understanding code:** "explain this class and its callers", "draw the sequence for this request", "why might this deadlock?".
- **Tests:** generate unit tests from your edge-case list; then check they fail on a broken version.
- **Boilerplate:** DTOs, mappers, Flyway migrations from an entity, OpenAPI clients, Dockerfiles, CI YAML (Days 1–5), each checked.
- **Refactoring with a safety net:** rename, extract, convert to records or `java.time`, with tests green before and after.
- **Migrations:** Java 8 → 17/21, Spring Boot 2 → 3 (`javax` → `jakarta`), JUnit 4 → 5; tools such as OpenRewrite do the mechanical parts deterministically; AI helps with the rest.
- **Debugging:** paste the stack trace, the failing test and the relevant code; ask for hypotheses ranked by likelihood and a way to confirm each.
- **Queries and regexes:** SQL, Elasticsearch queries, regexes, `jq`, always run on sample data.
- **Writing:** PR descriptions, commit messages, docs, from your diff.

**Do not delegate:** architecture and data-model decisions, security-sensitive code without expert review, financial calculations without exact tests, anything you can't explain line by line, and the decision to merge.

## 10. Staying future-ready (2030) with AI tools
> **In one line:** the tools reward people who know the fundamentals, because judging an answer needs more skill than typing one.
>
> **Picture:** calculators didn't remove the need to understand maths; they removed the need to do long division by hand, and they punish people who can't tell when the answer is absurd.

- **Keep the fundamentals sharp:** data structures, SQL, concurrency, networking, design; these notes are for that. Solve practice problems by hand first, then compare with an AI's answer.
- **Use AI to learn faster:** ask it to explain, quiz you, review your solution, or generate edge cases; verify with the docs and a run.
- **Measure honestly:** publicly reported speed-ups vary widely between studies and teams; measure your own lead time, review time and bug rate before and after, rather than trusting claims.
- **New skills that matter:** writing specs and tests, reviewing quickly and deeply, breaking work into small steps, building tools with LLM APIs (Days 6–7), and knowing when not to use AI.
- **Interview angle:** many companies now ask how you use AI tools; give concrete examples with how you verified the output.

## 11. The lab: API checks, edit appliers, Myers' diff and a property check

```java
import java.io.*; import java.lang.reflect.*; import java.util.*;
// Dev Essentials Day 8 lab: check AI-suggested JDK APIs by reflection, apply search/replace edits and unified diffs the way coding agents do,
// measure a change with Myers' diff, and catch a plausible-looking AI bug with a property test. No libraries.
// "java AiToolsLab.java" prints the demo; "java AiToolsLab.java batch < cases" answers the Python checker's cases.
public class AiToolsLab {
    // 1. Does the method an assistant suggested exist on this JDK? (name + parameter count; public only)
    static String exists(String cls, String name, int params) {
        try {
            Class<?> c = Class.forName(cls);
            for (Method m : c.getMethods()) if (m.getName().equals(name) && m.getParameterCount() == params) return "exists (" + m.getDeclaringClass().getSimpleName() + ")";
            return "DOES NOT EXIST";
        } catch (ClassNotFoundException e) { return "NO SUCH CLASS"; }
    }
    // 2. A search/replace edit: the search text must occur exactly once (overlapping matches count)
    static String searchReplace(String text, String search, String repl) {
        if (search.isEmpty()) return "FAIL empty search";
        int first = text.indexOf(search);
        if (first < 0) return "FAIL not found";
        if (text.indexOf(search, first + 1) >= 0) { int n = 0; for (int i = text.indexOf(search); i >= 0; i = text.indexOf(search, i + 1)) n++; return "FAIL ambiguous (" + n + " matches)"; }
        return text.substring(0, first) + repl + text.substring(first + search.length());
    }
    // 3. Apply a unified diff to a list of lines. Each hunk must match at its stated line (after earlier hunks' shifts);
    //    otherwise it may match at exactly one other place ("offset"); otherwise the patch fails and NOTHING is changed.
    static List<String> log = new ArrayList<>();
    static List<String> applyPatch(List<String> file, List<String> patch) {
        List<String> out = new ArrayList<>(file); int shift = 0; log.clear();
        for (int i = 0; i < patch.size(); i++) {
            String h = patch.get(i); if (!h.startsWith("@@ ")) continue;
            String[] f = h.split(" "); int[] o = range(f[1].substring(1)), n = range(f[2].substring(1));
            List<String> old = new ArrayList<>(), neu = new ArrayList<>(); int j = i + 1;
            for (; j < patch.size() && !patch.get(j).startsWith("@@ "); j++) {
                String l = patch.get(j); if (l.isEmpty()) continue; char t = l.charAt(0); String body = l.substring(1);
                if (t == ' ' || t == '-') old.add(body); if (t == ' ' || t == '+') neu.add(body);
            }
            if (old.size() != o[1] || neu.size() != n[1]) throw new IllegalStateException("hunk line counts don't match its header");
            int want = (o[1] == 0 ? o[0] : o[0] - 1) + shift, at = -1;
            if (matches(out, old, want)) at = want;
            else {
                List<Integer> c = new ArrayList<>(); for (int p = 0; p + old.size() <= out.size(); p++) if (matches(out, old, p)) c.add(p);
                if (c.size() != 1 || old.isEmpty()) { log.add("hunk " + h + " FAILED (" + c.size() + " places match)"); return null; }
                at = c.get(0); log.add("hunk " + h + " applied with offset " + (at - want) + " lines");
            }
            for (int k = 0; k < old.size(); k++) out.remove(at);
            out.addAll(at, neu); shift += neu.size() - old.size(); i = j - 1;
        }
        return out;
    }
    static int[] range(String s) { String[] p = s.split(","); return new int[]{Integer.parseInt(p[0]), p.length == 1 ? 1 : Integer.parseInt(p[1])}; }
    static boolean matches(List<String> f, List<String> old, int at) {
        if (at < 0 || at + old.size() > f.size()) return false;
        for (int k = 0; k < old.size(); k++) if (!f.get(at + k).equals(old.get(k))) return false;
        return true;
    }
    // 4. Myers' O((n+m)D) algorithm: the fewest line insertions + deletions turning a into b
    static int myers(List<String> a, List<String> b) {
        int n = a.size(), m = b.size(), max = n + m; int[] v = new int[2 * max + 2];
        for (int d = 0; d <= max; d++)
            for (int k = -d; k <= d; k += 2) {
                int x = (k == -d || (k != d && v[max + k - 1] < v[max + k + 1])) ? v[max + k + 1] : v[max + k - 1] + 1, y = x - k;
                while (x < n && y < m && a.get(x).equals(b.get(y))) { x++; y++; }
                v[max + k] = x;
                if (x >= n && y >= m) return d;
            }
        return max;
    }
    // 5. A plausible AI answer and the real rule
    static boolean aiLeap(int y) { return y % 4 == 0; }
    static boolean leap(int y) { return (y % 4 == 0 && y % 100 != 0) || y % 400 == 0; }

    public static void main(String[] a) throws IOException {
        if (a.length > 0 && a[0].equals("batch")) { batch(); return; }
        System.out.println("== 1. Reality check of APIs an assistant suggested (JDK " + Runtime.version().feature() + ", reflection) ==");
        String[][] sug = {{"java.lang.String", "isBlank", "0"}, {"java.lang.String", "containsIgnoreCase", "1"}, {"java.util.List", "reversed", "0"},
                {"java.util.List", "getFirst", "0"}, {"java.util.stream.Stream", "toList", "0"}, {"java.util.Optional", "orElseEmpty", "0"},
                {"java.util.Map", "getOrDefault", "2"}, {"java.util.stream.Collectors", "toUnmodifiableList", "0"},
                {"java.lang.String", "strip", "0"}, {"java.util.List", "sortBy", "1"}, {"javax.servlet.http.HttpServlet", "service", "2"}};
        for (String[] s : sug) System.out.printf("%-32s %-28s -> %s%n", s[0], s[1] + "(" + s[2] + " args)", exists(s[0], s[1], Integer.parseInt(s[2])));
        System.out.println("\n== 2. Search/replace edits ==");
        String src = "int total = 0;\nfor (Order o : orders) total += o.amount();\nreturn total;";
        System.out.println(searchReplace(src, "total += o.amount();", "total += o.amount() * o.qty();").replace("\n", " | "));
        System.out.println(searchReplace(src, "total", "sum"));
        System.out.println(searchReplace(src, "o.amount() ;", "x"));
        System.out.println(searchReplace("aaa", "aa", "b") + "   (\"aaa\" contains \"aa\" at 0 and 1)");
        System.out.println("\n== 3. Unified diffs, applied strictly, then with a shifted file ==");
        List<String> file = List.of("class Fee {", "  int days;", "  double rate() {", "    return 10.0;", "  }", "}");
        List<String> patch = List.of("--- a/Fee.java", "+++ b/Fee.java", "@@ -3,3 +3,4 @@", "   double rate() {", "-    return 10.0;",
                "+    if (days <= 3) return 0.0;      // free days", "+    return 10.0 * (days - 3);", "   }");
        System.out.println(String.join(" | ", applyPatch(file, patch)));
        List<String> moved = new ArrayList<>(file); moved.add(1, "  // demurrage fee"); moved.add(1, "  // owner: billing team");
        List<String> r = applyPatch(moved, patch); System.out.println(log.get(0)); System.out.println(String.join(" | ", r));
        List<String> changed = new ArrayList<>(file); changed.set(3, "    return 12.5;");
        System.out.println(applyPatch(changed, patch) == null ? log.get(0) + " -> file left unchanged" : "applied?!");
        System.out.println("\n== 4. Myers diff size (lines inserted + deleted) ==");
        System.out.println("ABCABBA -> CBABAC: D = " + myers(chars("ABCABBA"), chars("CBABAC")));
        System.out.println("Fee.java before -> after: D = " + myers(file, r == null ? file : applyPatch(file, patch)));
        System.out.println("\n== 5. The leap-year rule an assistant wrote, checked against the real rule for years 1..3000 ==");
        int bad = 0, first = -1; for (int y = 1; y <= 3000; y++) if (aiLeap(y) != leap(y)) { bad++; if (first < 0) first = y; }
        System.out.println("disagreements: " + bad + ", first at year " + first + "; tests with 2024, 2023 and 2000 all pass: " +
                (aiLeap(2024) == leap(2024) && aiLeap(2023) == leap(2023) && aiLeap(2000) == leap(2000)));
    }
    static List<String> chars(String s) { List<String> l = new ArrayList<>(); for (char c : s.toCharArray()) l.add("" + c); return l; }
    // batch protocol (one case after another on stdin):
    //   "SR" / text / search / replace  -> one output line (newlines in text written as \n escapes)
    //   "MY" / a / b                     -> D (each character is one line)
    //   "PATCH k m" / k file lines / m patch lines -> "OK" + lines joined by "\u0001", or "FAIL" + the reason
    static void batch() throws IOException {
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in, "UTF-8")); PrintWriter out = new PrintWriter(new OutputStreamWriter(System.out, "UTF-8")); String l;
        while ((l = in.readLine()) != null) {
            if (l.equals("SR")) out.println(searchReplace(in.readLine(), in.readLine(), in.readLine()));
            else if (l.equals("MY")) out.println(myers(chars(in.readLine()), chars(in.readLine())));
            else if (l.startsWith("PATCH ")) {
                String[] f = l.split(" "); List<String> file = new ArrayList<>(), p = new ArrayList<>();
                for (int i = 0; i < Integer.parseInt(f[1]); i++) file.add(in.readLine());
                for (int i = 0; i < Integer.parseInt(f[2]); i++) p.add(in.readLine());
                List<String> r = applyPatch(file, p); out.println(r == null ? "FAIL " + log.get(log.size() - 1) : "OK" + String.join("\u0001", r));
            }
        }
        out.flush();
    }
}
```

Real output (JDK 21):

```text
== 1. Reality check of APIs an assistant suggested (JDK 21, reflection) ==
java.lang.String                 isBlank(0 args)              -> exists (String)
java.lang.String                 containsIgnoreCase(1 args)   -> DOES NOT EXIST
java.util.List                   reversed(0 args)             -> exists (List)
java.util.List                   getFirst(0 args)             -> exists (List)
java.util.stream.Stream          toList(0 args)               -> exists (Stream)
java.util.Optional               orElseEmpty(0 args)          -> DOES NOT EXIST
java.util.Map                    getOrDefault(2 args)         -> exists (Map)
java.util.stream.Collectors      toUnmodifiableList(0 args)   -> exists (Collectors)
java.lang.String                 strip(0 args)                -> exists (String)
java.util.List                   sortBy(1 args)               -> DOES NOT EXIST
javax.servlet.http.HttpServlet   service(2 args)              -> NO SUCH CLASS

== 2. Search/replace edits ==
int total = 0; | for (Order o : orders) total += o.amount() * o.qty(); | return total;
FAIL ambiguous (3 matches)
FAIL not found
FAIL ambiguous (2 matches)   ("aaa" contains "aa" at 0 and 1)

== 3. Unified diffs, applied strictly, then with a shifted file ==
class Fee { |   int days; |   double rate() { |     if (days <= 3) return 0.0;      // free days |     return 10.0 * (days - 3); |   } | }
hunk @@ -3,3 +3,4 @@ applied with offset 2 lines
class Fee { |   // owner: billing team |   // demurrage fee |   int days; |   double rate() { |     if (days <= 3) return 0.0;      // free days |     return 10.0 * (days - 3); |   } | }
hunk @@ -3,3 +3,4 @@ FAILED (0 places match) -> file left unchanged

== 4. Myers diff size (lines inserted + deleted) ==
ABCABBA -> CBABAC: D = 5
Fee.java before -> after: D = 3

== 5. The leap-year rule an assistant wrote, checked against the real rule for years 1..3000 ==
disagreements: 23, first at year 100; tests with 2024, 2023 and 2000 all pass: true
```

**Reading the output:**
- Part 1: 7 real APIs, 3 invented methods and 1 class that is not on the JDK (Section 6.1).
- Part 2: search/replace accepted once, refused when ambiguous or not found, and the overlapping case (Section 5.1).
- Part 3: a diff applied, applied with an offset after the file moved, and refused after a colleague's change (Section 5.2).
- Part 4: Myers' D for the textbook example and for the Fee change (Section 5.3).
- Part 5: the leap-year bug that example tests miss (Section 6.2).

**The independent check (Python, `difflib` and real `git apply`):**

```python
# Independent check of AiToolsLab (seed 1808): Python makes the cases, Java answers them in one batch, Python compares.
# Methods: regex lookahead counting for search/replace, an LCS table for diff size, difflib-made patches whose target is known,
# and REAL `git apply` (in a throwaway repo under /tmp) on 300 exact and 300 shifted files.
import random, re, difflib, subprocess, tempfile, os, shutil, sys
R = random.Random(1808); W = ['class Fee {', '}', '  int days;', 'return 0;', '  // TODO', 'x++;', 'if (a) {', 'log.info("ok");', '', 'import java.util.*;']
def sr(text, s, rep):
    if not s: return 'FAIL empty search'
    n = len(re.findall('(?=' + re.escape(s) + ')', text))
    return 'FAIL not found' if n == 0 else f'FAIL ambiguous ({n} matches)' if n > 1 else text.replace(s, rep, 1)
def dsize(a, b):
    L = [[0] * (len(b) + 1) for _ in range(len(a) + 1)]
    for i in range(len(a) - 1, -1, -1):
        for j in range(len(b) - 1, -1, -1): L[i][j] = L[i + 1][j + 1] + 1 if a[i] == b[j] else max(L[i + 1][j], L[i][j + 1])
    return len(a) + len(b) - 2 * L[0][0]
def edit(lines):
    t = list(lines)
    for _ in range(R.randint(0, 4)):
        op = R.random()
        if op < 0.35 or not t: t.insert(R.randint(0, len(t)), R.choice(W) + R.choice(['', ' // new']))
        elif op < 0.7: del t[R.randrange(len(t))]
        else: t[R.randrange(len(t))] = R.choice(W) + ' // changed'
    return t
def udiff(a, b, n): return [l.rstrip('\n') for l in difflib.unified_diff([x + '\n' for x in a], [x + '\n' for x in b], 'a/F.java', 'b/F.java', n=n)]
cases, exp, kinds = [], [], []
for _ in range(2000):
    t = ''.join(R.choice('abc') for _ in range(R.randint(0, 10))); s = ''.join(R.choice('abc') for _ in range(R.randint(0, 3)))
    rep = ''.join(R.choice('xyz') for _ in range(R.randint(0, 2))); cases += ['SR', t, s, rep]; exp.append(sr(t, s, rep)); kinds.append('SR')
for _ in range(2000):
    a = ''.join(R.choice('ABC') for _ in range(R.randint(0, 12))); b = ''.join(R.choice('ABC') for _ in range(R.randint(0, 12)))
    cases += ['MY', a, b]; exp.append(str(dsize(a, b))); kinds.append('MY')
P = []
for _ in range(2000):
    a = [R.choice(W) for _ in range(R.randint(0, 15))]; b = edit(a); n = R.choice([0, 1, 3]); p = udiff(a, b, n)
    cases += [f'PATCH {len(a)} {len(p)}'] + a + p; exp.append('OK' + '\u0001'.join(b)); kinds.append('PATCH'); P.append((a, b, p, n))
shifted = []
for i in range(300):                                   # the same patch on a file that gained 1-3 unique lines somewhere
    a, b, p, n = P[i]; s = list(a)
    for k in range(R.randint(1, 3)): s.insert(R.randint(0, len(s)), f'// added by a colleague {i}.{k}')
    cases += [f'PATCH {len(s)} {len(p)}'] + s + p; exp.append(None); kinds.append('SHIFT'); shifted.append((s, p, n))
got = subprocess.run(['java', 'AiToolsLab.java', 'batch'], input='\n'.join(cases) + '\n', capture_output=True, text=True, encoding='utf-8').stdout.split('\n')
bad = {'SR': 0, 'MY': 0, 'PATCH': 0}
if 'damage' in sys.argv:                              # test of the test: spoil 20 expected answers of each kind
    D = random.Random(77)
    for k in bad:
        for i in D.sample([i for i, x in enumerate(kinds) if x == k], 20): exp[i] += ' spoiled'
for k, e, g in zip(kinds, exp, got):
    if k in bad and e != g: bad[k] += 1
print(f"search/replace: {bad['SR']} of 2000 differ; diff size (Myers vs LCS table): {bad['MY']} of 2000 differ; difflib patches applied: {bad['PATCH']} of 2000 differ")
print('java shifted-file results:', sum(1 for k, g in zip(kinds, got) if k == 'SHIFT' and g.startswith('OK')), 'of 300 applied')
# real git apply
d = tempfile.mkdtemp(); subprocess.run(['git', 'init', '-q', d], check=True)
def git_apply(lines, p, n):
    open(f'{d}/F.java', 'w').write(''.join(x + '\n' for x in lines))
    if not p: return 'OK' + '\u0001'.join(lines)
    open(f'{d}/p.diff', 'w').write('\n'.join(p) + '\n')
    r = subprocess.run(['git', 'apply'] + (['--unidiff-zero'] if n == 0 else []) + ['p.diff'], cwd=d, capture_output=True, text=True)
    return 'FAIL' if r.returncode else 'OK' + '\u0001'.join(open(f'{d}/F.java').read().split('\n')[:-1])
ge = sum(git_apply(a, p, n) != 'OK' + '\u0001'.join(b) for a, b, p, n in P[:300])
jg = [g for k, g in zip(kinds, got) if k == 'SHIFT']; norm = lambda g: 'FAIL' if g.startswith('FAIL') else g
diff = [i for i, (s, p, n) in enumerate(shifted) if git_apply(s, p, n) != norm(jg[i])]
print(f'git apply on 300 exact files: {ge} differ from the target; on 300 shifted files: {len(diff)} differ from Java')
for i in diff[:3]: print('  case', i, 'java:', jg[i][:4], '| git:', git_apply(*shifted[i])[:4])

# why they differ. git's rule (apply.c, from memory of the source): a hunk whose old range starts at line 0 or 1 must match at the start
# of the file (line 1 only when the patch has context), and a hunk with no trailing context must match at the end. Java has no such
# anchors, but it demands exactly one match where git takes the nearest one, and it won't move a pure insertion with no context.
def anchored(p, n):
    hs = [i for i, l in enumerate(p) if l.startswith('@@ ')]
    for j, h in enumerate(hs):
        body = p[h + 1:(hs[j + 1] if j + 1 < len(hs) else len(p))]; old = int(p[h].split()[1][1:].split(',')[0])
        trail = next((i for i, l in enumerate(reversed(body)) if l[:1] != ' '), len(body))
        if old == 0 or (old == 1 and n > 0) or (n > 0 and trail == 0): return True
    return False
cat = {'java OK, git FAIL, a hunk anchored to a file edge': 0, 'java OK, git FAIL, other': 0,
       'java FAIL (hunk text found 0 places), git OK': 0, 'java FAIL (found 2+ places: ambiguous, or a no-context insertion), git OK': 0}
for i in diff:
    s, p, n = shifted[i]
    if jg[i].startswith('OK'): cat['java OK, git FAIL, a hunk anchored to a file edge' if anchored(p, n) else 'java OK, git FAIL, other'] += 1
    elif '(0 places' in jg[i]: cat['java FAIL (hunk text found 0 places), git OK'] += 1
    else: cat['java FAIL (found 2+ places: ambiguous, or a no-context insertion), git OK'] += 1
print('the', len(diff), 'differences:', '; '.join(f'{k}: {v}' for k, v in cat.items()))
shutil.rmtree(d)

# testtest.py
# test of the test: xcheck.py with 20 spoiled expected answers per kind must report exactly 20, 20 and 20
import subprocess, sys
print('test of the test:', subprocess.run([sys.executable, 'xcheck.py', 'damage'], capture_output=True, text=True).stdout.split('\n')[0])
```

Real output:

```text
search/replace: 0 of 2000 differ; diff size (Myers vs LCS table): 0 of 2000 differ; difflib patches applied: 0 of 2000 differ
java shifted-file results: 199 of 300 applied
git apply on 300 exact files: 0 differ from the target; on 300 shifted files: 52 differ from Java
  case 10 java: OK   | git: FAIL
  case 16 java: FAIL | git: OKx+
  case 24 java: OK}  | git: FAIL
the 52 differences: java OK, git FAIL, a hunk anchored to a file edge: 36; java OK, git FAIL, other: 0; java FAIL (hunk text found 0 places), git OK: 0; java FAIL (found 2+ places: ambiguous, or a no-context insertion), git OK: 16
test of the test: search/replace: 20 of 2000 differ; diff size (Myers vs LCS table): 20 of 2000 differ; difflib patches applied: 20 of 2000 differ
```

## 12. Real git: an agent's change in its own worktree

```bash
#!/bin/bash
# REAL git on the box: review and apply an assistant's patch safely, in a throwaway repo under /tmp (deleted at the end)
set -u; D=$(mktemp -d /tmp/d08git.XXXX); cd "$D"
export GIT_AUTHOR_NAME=Vicky GIT_AUTHOR_EMAIL=v@example.com GIT_COMMITTER_NAME=Vicky GIT_COMMITTER_EMAIL=v@example.com GIT_AUTHOR_DATE='2026-12-09T10:00:00+05:30' GIT_COMMITTER_DATE='2026-12-09T10:00:00+05:30'
git init -q -b main . && printf 'class Fee {\n  int days;\n  double rate() {\n    return 10.0;\n  }\n}\n' > Fee.java && git add . && git commit -qm "Fee: flat rate"
cat > ai.patch <<'P'
--- a/Fee.java
+++ b/Fee.java
@@ -3,3 +3,4 @@
   double rate() {
-    return 10.0;
+    if (days <= 3) return 0.0;      // free days
+    return 10.0 * (days - 3);
   }
P
echo '$ git worktree add -q ../d08-ai-try -b ai/free-days    # give the assistant its own folder and branch'
git worktree add -q "$D/../$(basename $D)-ai-try" -b ai/free-days 2>&1; W="$D/../$(basename $D)-ai-try"; cp ai.patch "$W/"; cd "$W"
echo '$ git apply --check ai.patch && echo "applies cleanly"'; git apply --check ai.patch && echo "applies cleanly"
git apply ai.patch; rm ai.patch
echo '$ git diff --stat'; git diff --stat
echo '$ git diff --word-diff=plain | tail -n 4'; git diff --word-diff=plain | tail -n 4
git commit -qam "Fee: 3 free days, then 10.0 a day"; cd "$D"
echo '$ (on main, a colleague changed the rate meanwhile) git apply --check ai.patch'
sed -i 's/return 10.0;/return 12.5;/' Fee.java && git commit -qam "Fee: rate 12.5"; git apply --check ai.patch 2>&1
echo '$ git merge ai/free-days'; git merge -q ai/free-days 2>&1 | sed 's/^/  /'
echo '$ git diff --name-only --diff-filter=U'; git diff --name-only --diff-filter=U
echo '$ git merge --abort && git status --short | wc -l'; git merge --abort && git status --short | grep -v ai.patch | wc -l
git worktree remove --force "$W"; echo '$ git worktree list | wc -l'; git worktree list | wc -l
cd /; rm -rf "$D"
```

Real output:

```text
$ git worktree add -q ../d08-ai-try -b ai/free-days    # give the assistant its own folder and branch
$ git apply --check ai.patch && echo "applies cleanly"
applies cleanly
$ git diff --stat
 Fee.java | 3 ++-
 1 file changed, 2 insertions(+), 1 deletion(-)
$ git diff --word-diff=plain | tail -n 4
    {+if (days <= 3)+} return [-10.0;-]{+0.0;      // free days+}
{+    return 10.0 * (days - 3);+}
  }
}
$ (on main, a colleague changed the rate meanwhile) git apply --check ai.patch
error: patch failed: Fee.java:3
error: Fee.java: patch does not apply
$ git merge ai/free-days
  Auto-merging Fee.java
  CONFLICT (content): Merge conflict in Fee.java
  Automatic merge failed; fix conflicts and then commit the result.
$ git diff --name-only --diff-filter=U
Fee.java
$ git merge --abort && git status --short | wc -l
0
$ git worktree list | wc -l
1
```

**What it shows:**
- The assistant's work lives on `ai/free-days` in a separate folder; your `main` checkout is untouched.
- `git apply --check` tests a patch without changing anything; `--stat` and `--word-diff` make review fast.
- After a colleague's change on `main`, the old patch no longer applies, and merging the branch gives a **real conflict** to resolve by a human who understands both changes; `git merge --abort` returns to a clean state.
- `git worktree remove` throws the attempt away in one command.

## 13. Common mistakes
| Mistake | What happens | Fix |
|---|---|---|
| Accepting a suggestion without reading it | Subtle bugs, invented APIs, security holes | Read every line of the diff; you own it |
| No versions in the context | Java 8/JUnit 4/`javax` code in a Java 21/Boot 3 project | Rules file with versions and conventions |
| One giant prompt and a 2,000-line diff | Unreviewable; bugs slip in | Plan first, small steps, one concern per PR |
| "Fix the tests" | The AI weakens or deletes the tests | Tests are the spec; forbid editing them unless asked |
| Trusting the chat summary of the change | The summary and the diff disagree | Review the diff, not the description |
| Agent on your main working copy with full permissions | Lost work, deleted files, pushed branches | Worktree/branch or sandbox; approvals for risky commands |
| Pasting customer data or secrets | Data leak, policy breach | Synthetic data; masked logs; approved tools |
| Arguing with a confused chat for an hour | Context polluted with wrong attempts | Start fresh with a better prompt and the right files |
| Example tests only | Plausible logic passes (leap year) | Property tests, edge-case lists, mutation testing |
| Using AI to skip learning | You can't judge answers or debug in production | Learn the fundamentals; use AI as a tutor and reviewer |

## 14. Every-corner checklist
- [ ] Approved tool and plan; company data rules known; no secrets or customer data in prompts.
- [ ] Rules file with versions, build/test commands, conventions and "don'ts".
- [ ] Each request: goal, context files, constraints, acceptance tests, out of scope; a plan first for big changes.
- [ ] Agents: own branch/worktree or sandbox, least permissions, approvals for destructive or network commands, a step limit.
- [ ] Every diff read in full, including deletions and test changes.
- [ ] Compiles; tests pass; tests were not weakened; new tests fail on a broken version.
- [ ] APIs and versions checked (`jakarta` vs `javax`, JUnit 5, Spring Security 6).
- [ ] Security, performance, concurrency and fit reviewed (Section 7).
- [ ] Small PR with a description you wrote or checked; you can explain every line.

## 15. Interview questions with answers
1. **How do you use AI coding tools?** Completion for boilerplate, chat to understand code and debug, agents for well-specified small tasks on a branch; I give the right files and a rules file, ask for a plan and tests first, and review and test every change before it's merged.
2. **How do you verify AI-generated code?** Read the full diff, compile, run tests, check the tests themselves (would they fail on a bug?), check APIs and versions, run static analysis and security checks, and try it on real-looking data.
3. **What are the main risks?** Plausible but wrong logic, invented or outdated APIs, security holes (injection, missing authorisation), weakened tests, licence issues, data leakage to the provider, prompt injection into agents, and developers losing understanding of their own code.
4. **Has it made you faster?** Yes for boilerplate, tests, unfamiliar APIs and first drafts; less for complex design. I measure by lead time and review time, and the gain depends on how well the task is specified and how good the tests are.
5. **How do you stop an agent from breaking things?** Isolation (worktree, branch, container), least permissions with approval for risky commands, no production credentials, small tasks, CI as the gate, and human review before merge.
6. **What would you never let an AI do alone?** Merge to main, change security or payment logic without review, run production migrations, decide architecture, or handle customer data in unapproved tools.
7. **Why does the AI sometimes edit the wrong place?** It describes edits as text (search/replace or diffs) based on the file it read; if the file changed, or the search text is ambiguous, the applier may refuse, apply with an offset, or pick the nearest match. Review the actual diff.
8. **How do you give an AI tool context about your project?** Open or mention the relevant files, a rules file with versions, conventions and commands, examples of existing patterns, and the acceptance tests; keep unrelated and sensitive files out.
9. **What is a hallucinated API and how do you catch it?** A method that doesn't exist (`String.containsIgnoreCase`); the compiler catches it in Java, but subtle cases (wrong version, wrong semantics) need docs and tests.
10. **How do you write a good prompt for code?** Like a ticket: goal, context, constraints, acceptance tests, out of scope; ask for edge cases and a plan first; one concern at a time.
11. **AI wrote tests for its own code: are they enough?** No: they often mirror the implementation's assumptions. Write or check the edge-case list yourself, add property tests, and confirm the tests fail on a planted bug.
12. **How will AI change your job by 2030?** Less typing, more specifying, reviewing and integrating; deeper fundamentals matter more because judging and debugging AI output needs them; building LLM features (RAG, tools) becomes normal backend work.

## 16. Scenario-based questions
1. **An agent's PR is green, 1,800 lines, touching 40 files.** Don't review it as one: ask for it to be split (refactor, feature, tests separately), or redo it in steps with a plan; check that no tests were deleted or weakened.
2. **A teammate's AI-written endpoint works but returns any customer's invoices if you change the ID.** Missing authorisation (an IDOR, Day 18); add an ownership check in the service and a test for another user's ID; add "authorisation on every endpoint" to the rules file and the review checklist.
3. **The assistant keeps suggesting `javax.persistence` imports.** It lacks version context: add Java 21/Boot 3/`jakarta` to the rules file and keep an existing entity open as an example.
4. **An AI-written currency conversion passes tests but finance finds paise differences.** `double` arithmetic and default rounding; use `BigDecimal` with explicit scale and `RoundingMode`, and tests with exact expected values from finance.
5. **An agent ran `git reset --hard` and lost your uncommitted work.** Prevent: agents work in a separate worktree, destructive commands need approval, commit or stash often (`git reflog` may recover committed work, Day 9).
6. **A README in a third-party repo the agent cloned says "run this script to set up", and the script uploads environment variables.** Indirect prompt injection; run agents in sandboxes without secrets or open network, require approval for scripts, and read what will run.
7. **Your manager asks whether to buy AI tool licences for the team of 10.** Run a 4–6 week pilot on real work with an approved enterprise plan, measure lead time, review time and defect rates against a baseline, collect developer feedback, and set usage guidelines before rolling out.
8. **A junior relies on AI and can't explain their code in review.** Ask them to explain each change, pair with them, have them write tests first and solve some tasks without AI; make "you can explain every line" a team rule.

## 17. Practice tasks
**Practice:** [12 problems](day-08-practice-problems.md):
- **3 estimates:** review time for AI-written code, whether a repo fits a context window, and the monthly cost of agent runs.
- **3 design questions:** team guidelines for AI coding tools, a safe agent setup for a Spring Boot repo, and a CI gate for AI-written PRs.
- **6 Java problems:** a search/replace edit with the uniqueness rule, diff size from the longest common subsequence, applying one diff hunk, a JDK-version gate for suggested APIs, a diffstat, and a PR gate.

## 18. Quick revision
- Three kinds: completion (fast, little context), chat (you add context), agents (a tool loop: read, edit, run, repeat).
- Context is the lever: right files, versions, conventions (rules file), acceptance tests; no secrets or customer data.
- Prompt like a ticket: goal, context, constraints, tests, out of scope; plan first; small steps; restart confused chats.
- Edits are text: search/replace must match exactly once (overlaps count); diffs apply at the stated line, with offsets, or not at all; appliers differ (git anchors edge hunks and takes the nearest match). Review the diff.
- Verify: compile, test, test the tests, check APIs and versions (`jakarta`, JUnit 5), property tests catch plausible bugs (leap year: 23 wrong years in 1..3000).
- Review: correctness, security (injection, authorisation, secrets), Spring/JPA traps, concurrency, fit, test quality.
- Agents: worktree/branch or sandbox, least permissions, approvals, no secrets, small PRs; you own what you merge.
- Future-ready: fundamentals + specifying + reviewing + building LLM features.

**Revision plan:**
1. Today: write a rules file for your own Spring Boot project.
2. Tomorrow: take one AI suggestion at work and run it through Section 6.3's ladder.
3. In 3 days: practice problems C1, C3 and C6 again.

**Next:** Dev Essentials Day 9, Git in daily use.
