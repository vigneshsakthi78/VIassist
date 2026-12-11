# System Design Day 77: An Authentication and Identity Service (the system that signs users in and tells every other service who they are: passwords, second factors and sessions, an OAuth 2.0 and OpenID Connect provider that issues access, refresh and ID tokens, and the keys, limits and revocation paths around them; 2,222 logins a second at peak and 694,444 token checks; a credential-stuffing run where account lockout saved 16 accounts of 14,709 and a second factor on new devices saved all of them; a lockout attack that refused 4,796 of 4,884 real logins until CAPTCHA replaced the lockout; a stolen refresh token that worked for a median 634.9 hours until reuse detection cut it to 4.5; and a signing-key switch that rejected 11.85% of requests when made before the gateways' key caches refreshed)

**Goal:**
- Design the identity service of a large consumer product: **sign-in** (passwords, second factors, social login), **sessions**, and an **OAuth 2.0 / OpenID Connect provider** that issues tokens which APIs check on every request.
- Know the trade-offs: self-contained tokens vs introspection, short access tokens vs refresh load, lockout vs denial of service, hashing cost vs login capacity, signing algorithms by sign and verify cost, and key rotation vs cached key sets.
- Ready for: "Design an authentication service", "Design login for a site with 200 million users", "Design an OAuth 2.0 provider / SSO", "JWT or sessions?", "How do you revoke a JWT?", "How do you stop credential stuffing?", "How do you rotate signing keys without downtime?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. No real identity provider, user or attacker was involved: traffic, attack sizes, user behaviour and limits are assumptions fed to arithmetic or to a seeded simulation. What I say about RFCs, OWASP, NIST, OAuth and OpenID Connect practice, and products is as I know them.
- `AuthEstimates` and `AuthSim` print the same output every run: the same md5 on 6 runs (`6d326f44` and `6a00c9dd`), and the pasted outputs are a 7th.
- `AuthBench` hashes passwords with the JDK's PBKDF2 and signs and verifies a real 315-byte token header and payload with HMAC-SHA256, RSA-2048, ECDSA P-256 and Ed25519, checking that 300 good signatures verify and 300 tampered ones don't; its times are ranges over 7 runs (6 before the build plus the one pasted).
- **The simulation (`AuthSim`):**
  - **Credential stuffing:** 1,000,000 accounts and one hour. Real users make 500,000 logins at random times from their own address; 8% type a wrong password first and retry 5 s later; 5% log in from a new device. The attacker tries 3,000,000 leaked email and password pairs once each, spread evenly over the hour and over 20,000 or 200,000 addresses; 0.5% are the real password of the account they name. Defences: a per-address limit (refuse an address with 20 failures in the last 10 minutes), account lockout (refuse an account with 5 failures in the last 15 minutes), both, and the per-address limit plus a second factor for a correct password from a new device. Every wrong or refused attempt counts as a failure for its address and its account. A refused attempt is not hashed.
  - **A lockout attack:** the same real logins, plus 6 wrong passwords for each of 10,000 chosen accounts at the start of every 15 minutes from 200,000 addresses; hard lockout against a CAPTCHA after 5 failures that humans solve 95% of the time and bots 10% (assumed).
  - **Revocation:** 10,000 access tokens revoked at a random point of their life, for lifetimes of 5, 15 and 60 minutes, checked by signature only, by signature plus a denylist pushed every 30 s (2 s to deliver), or by introspection with answers cached for 60 s.
  - **A stolen refresh token:** 10,000 victims who each use the app for one 8-hour session a day (starting between 06:00 and 14:00) and refresh every 15 minutes while they do; a theft at a random time in the first week, after which the attacker refreshes every 15 minutes; a 30-day limit on the session. Three designs: one long-lived refresh token, rotation (each refresh returns a new token and retires the old), and rotation with reuse detection (a retired token presented again revokes the whole family).
  - **Signing keys:** 100 gateways each refetch the key set (JWKS) once an hour at their own random minute; 1,000 requests a second from 1:00 to 4:00 carry 15-minute tokens issued at a random earlier moment; a new key is published at 2:00. Variants: when the issuer starts signing with it, refetching on an unknown key id, when the old key leaves the key set, and an attacker sending 100 tokens a second with made-up key ids.
- **What I changed after a run:**
  - **The lockout model:** in the first run, refused attempts didn't count as failures, so by that rule a locked account unlocked once its fifth-newest failure was 15 minutes old, even while the attack went on; hard lockout then refused 2,653 of 4,884 real logins to targeted accounts. I changed the rule to the one stated above, which most systems I know of use, and every number here is from the changed model.
  - **Labels and output:** the key-rotation header said the key was published at 1:00 (the run starts at 1:00 and publishes at 2:00); the estimates' cached-introspection line had a muddled expression that happened to equal 10,000,000 / 60 and now states its assumption; the bench printed ECDSA's DER signature length, which varies from 70 to 72 bytes, and now prints fixed text, and its loops were shortened after a 55-second run.
- **What the runs showed:**
  - **Sizing:** 40 million daily users logging in 1.2 times a day are 556 logins a second on average and 2,222 at peak; at 100 ms of one core per password hash that is 222 cores, and 50,000 stuffing attempts a second would need 5,000 if each were hashed. Their 500 API calls a day are 694,444 token checks a second at peak.
  - **Stuffing:** with no defence, 14,709 accounts were taken over. Account lockout took that to 14,693 and refused 710 real logins; the per-address limit took it to 3,620 against 20,000 addresses and changed nothing against 200,000; a second factor on new devices took it to 0 in both, asking 25,232 real logins for a code.
  - **Lockout attack:** hard lockout refused 4,796 of the 4,884 real logins to the targeted accounts; CAPTCHA instead refused 203.
  - **Revocation:** a revoked 15-minute token checked only by its signature kept working for a mean of 448.0 s and up to 899.9 s; a denylist pushed every 30 s cut that to a mean of 16.7 s and at most 32.0 s.
  - **Refresh tokens:** without rotation, and with rotation but no reuse detection, the attacker kept access for a median of 634.9 hours (the rest of the 30 days); with reuse detection, a median of 4.5 hours and at most 23.3, ending at the victim's next refresh.
  - **Keys:** signing with the new key at once rejected 11.85% of requests in the three hours; waiting 30 minutes, 2.06%; waiting one cache lifetime (60 minutes), none. Removing the old key 5 minutes after the switch rejected 0.10%; 15 minutes (one token lifetime), none.
  - **Timed:** a PBKDF2-HMAC-SHA256 hash with 600,000 iterations took 116.1–126.2 ms; verifying an RS256 signature 27.7–32.6 us and an ES256 one 504–547 us in the JDK.
- It builds on Day 7 (rate limiter), Day 51 (load balancer), Day 63 (service discovery) and the security parts of earlier days.

---

## 1. The problem
> **In one line:** prove who someone is once, cheaply enough for every login and expensively enough for every attacker, then let thousands of services trust that answer on every request without asking again.
>
> **Picture:** a building's front desk checks your passport once and gives you a badge; every door reads the badge, and security can cancel a badge if it's stolen.

An identity service has two jobs that pull in different directions. **Authentication** is rare and expensive on purpose: a password is checked with a deliberately slow hash so that a stolen database is hard to crack, and the login endpoint is the target of automated attacks using passwords leaked from other sites. **Authorisation on every request** is frequent and must be nearly free: each API call carries a token, and the API must decide in microseconds whether it is valid, who it belongs to and what it allows. The design is mostly about the boundary between them: what the token contains, how long it lives, how it's refreshed, how it's revoked, and how the keys that sign it change.

## 2. Key definitions
> **In one line:** the vocabulary of identity.
>
> **Picture:** the labels on the front desk's forms.

- **Authentication (authn):** establishing who the user is. **Authorisation (authz):** deciding what they may do.
- **OAuth 2.0 (RFC 6749):** a framework for a **client** (an app) to get an **access token** from an **authorisation server** to call a **resource server** (an API) on a user's behalf. **OpenID Connect (OIDC):** a layer on OAuth 2.0 that adds an **ID token** saying who signed in.
- **Access token:** short-lived proof sent with each API call. **Refresh token:** long-lived credential used only at the token endpoint to get new access tokens. **ID token:** a signed statement for the client about the sign-in.
- **JWT (RFC 7519):** a token of three base64url parts, header, claims and signature; **JWS** signs it. Common claims: `iss` (issuer), `sub` (user), `aud` (audience), `exp` (expiry), `iat` (issued at), `jti` (token id), `scope`.
- **Opaque token:** a random string whose meaning is stored at the issuer; checked by **introspection** (RFC 7662).
- **JWKS:** the JSON document of public keys the issuer publishes; each JWT names its key with `kid`.
- **PKCE (RFC 7636):** a per-login secret that binds an authorisation code to the client that asked for it.
- **Credential stuffing:** trying email and password pairs leaked from other sites. **Brute force / password spraying:** many passwords for one account, or one common password for many.
- **MFA:** a second factor: a one-time code (TOTP), a push, or a passkey (WebAuthn), as I know them.

## 3. Step 1: requirements
> **In one line:** sign people in safely, issue tokens that every service can check fast, and be able to take access away.
>
> **Picture:** the front desk's promises to tenants and visitors.

- **Functional:** sign-up with email verification; sign-in with password, social login and passkeys; second factors; password reset; sessions across devices with "sign out everywhere"; an OAuth 2.0 / OIDC provider for first-party apps and partners (authorisation code with PKCE, client credentials for services, refresh); token introspection and revocation; account recovery; an admin console and audit log.
- **Non-functional (assumed):** login under 500 ms including the hash; token checks under 1 ms in the gateway; 99.99% availability for token issuance and checking (when identity is down, everything is down); revocation effective within a minute; no plaintext passwords or long-lived secrets in logs.
- **Out of scope:** fine-grained permission policy (a separate authorisation service, mentioned in section 12), fraud scoring models, and payment authentication.

## 4. Step 2: estimates
> **In one line:** logins are few but expensive, token checks are many and must be cheap, and attacks are bigger than real traffic.
>
> **Picture:** the front desk's back-of-envelope ledger.

```java
public class AuthEstimates {                                                   // back-of-envelope sizing for an identity provider; every input is an assumption written here
    public static void main(String[] a) {
        long accounts = 200_000_000L, dau = 40_000_000L; double loginsPerDau = 1.2, peak = 4.0, hashMs = 100;
        double logins = dau * loginsPerDau / 86_400, loginsPeak = logins * peak;
        System.out.printf("logins: %,d DAU x %.1f interactive logins a day = %,.0f a second on average, %,.0f at peak (x%.0f)%n", dau, loginsPerDau, logins, loginsPeak, peak);
        System.out.printf("  password hashing at %.0f ms of one core per hash (assumed): %,.0f cores at peak just for hashing%n", hashMs, loginsPeak * hashMs / 1000);
        double stuffing = 50_000;
        System.out.printf("  a credential-stuffing attack of %,.0f attempts a second, if every attempt were hashed: %,.0f cores, %.0fx the peak of real logins%n", stuffing, stuffing * hashMs / 1000, stuffing / loginsPeak);
        long active = 10_000_000; double accessTtl = 900;
        double calls = dau * 500.0 / 86_400, callsPeak = calls * 3;
        System.out.printf("%ntoken checks: %,d DAU x 500 API calls a day = %,.0f a second on average, %,.0f at peak (x3)%n", dau, calls, callsPeak);
        System.out.printf("  verified locally in each gateway at 50 us of one core per signature check (assumed): %,.0f cores across the fleet, no call to the identity service%n", callsPeak * 50e-6);
        System.out.printf("  checked by introspection (a call per request): %,.0f requests a second to the identity service, each a network round trip and a store lookup%n", callsPeak);
        System.out.printf("  introspection cached for 60 s per gateway, %,d active tokens, each token's requests sent to one gateway (sticky, assumed): %,.0f calls a second; spread over 4 gateways, %,.0f%n", active, Math.min(callsPeak, active / 60.0), Math.min(callsPeak, 4 * active / 60.0));
        System.out.printf("%nrefreshes: %,d active sessions with %.0f-minute access tokens = %,.0f refreshes a second%n", active, accessTtl / 60, active / accessTtl);
        long refreshTokens = 300_000_000L; int perToken = 200;
        System.out.printf("refresh-token store: %,d live refresh tokens (several devices per account, 30-day life) x %d bytes = %.0f GB%n", refreshTokens, perToken, refreshTokens * perToken / 1e9);
        double revokes = 100; int entry = 40;
        System.out.printf("revocation denylist: %.0f revocations a second x %.0f s of access-token life = %,.0f entries x %d bytes = %.1f MB, small enough for every gateway%n", revokes, accessTtl, revokes * accessTtl, entry, revokes * accessTtl * entry / 1e6);
        System.out.printf("%naccounts: %,d x 1 KB of profile, credentials and factors = %.0f GB; signing keys: a handful, published as a JWKS document of a few KB%n", accounts, accounts * 1_000 / 1e9);
    }
}
```

Real output (JDK 21):

```text
logins: 40,000,000 DAU x 1.2 interactive logins a day = 556 a second on average, 2,222 at peak (x4)
  password hashing at 100 ms of one core per hash (assumed): 222 cores at peak just for hashing
  a credential-stuffing attack of 50,000 attempts a second, if every attempt were hashed: 5,000 cores, 23x the peak of real logins

token checks: 40,000,000 DAU x 500 API calls a day = 231,481 a second on average, 694,444 at peak (x3)
  verified locally in each gateway at 50 us of one core per signature check (assumed): 35 cores across the fleet, no call to the identity service
  checked by introspection (a call per request): 694,444 requests a second to the identity service, each a network round trip and a store lookup
  introspection cached for 60 s per gateway, 10,000,000 active tokens, each token's requests sent to one gateway (sticky, assumed): 166,667 calls a second; spread over 4 gateways, 666,667

refreshes: 10,000,000 active sessions with 15-minute access tokens = 11,111 refreshes a second
refresh-token store: 300,000,000 live refresh tokens (several devices per account, 30-day life) x 200 bytes = 60 GB
revocation denylist: 100 revocations a second x 900 s of access-token life = 90,000 entries x 40 bytes = 3.6 MB, small enough for every gateway

accounts: 200,000,000 x 1 KB of profile, credentials and factors = 200 GB; signing keys: a handful, published as a JWKS document of a few KB
```

- **Hashing sets login capacity:** 2,222 logins a second at 100 ms each is 222 cores. The measured PBKDF2 at 600,000 iterations (116.1–126.2 ms, section 11) puts it at 258–280 cores. The cost is chosen per hash, so it is a dial between security and capacity.
- **Attacks dominate:** 50,000 stuffing attempts a second, 23 times real peak logins, would need 5,000 cores if every one were hashed. Defences must refuse most attempts before the hash.
- **Token checks must stay local:** 694,444 a second is too many for a round trip each to one service. Local signature checks cost 19–23 cores across the fleet with RS256 and 350–380 with ES256 at the measured verify times. Introspection cached for 60 s still sends 166,667 calls a second, and 666,667 if each token's requests spread over 4 gateways. That figure assumes every active token is used at least once a minute.
- **Refresh traffic follows the access-token life:** 10 million active sessions with 15-minute tokens are 11,111 refreshes a second. Halving the lifetime doubles it.
- **Storage is modest:** 200 GB of accounts, 60 GB of refresh tokens, and a 3.6 MB denylist that every gateway can hold.

## 5. Step 3: the API
> **In one line:** the standard OAuth and OIDC endpoints, plus the account endpoints behind the login page.
>
> **Picture:** the desk's windows: sign in here, badges there, report a lost badge here.

As I know the specifications:
```text
GET  /.well-known/openid-configuration    -> issuer, endpoint URLs, supported algorithms (discovery)
GET  /.well-known/jwks.json               -> {"keys": [{kid, kty, alg, n/e or x/y}, ...]}   cacheable
GET  /authorize?response_type=code&client_id=&redirect_uri=&scope=openid ...&state=&code_challenge=&code_challenge_method=S256
     -> login page (+ MFA, consent) -> 302 redirect_uri?code=...&state=...
POST /token  grant_type=authorization_code&code=&redirect_uri=&code_verifier=   -> {access_token, refresh_token, id_token, expires_in}
POST /token  grant_type=refresh_token&refresh_token=                            -> new access token (and a new refresh token with rotation)
POST /token  grant_type=client_credentials (service to service, client authenticated)
POST /introspect  token=   -> {active, sub, scope, exp, client_id}           (RFC 7662, for opaque tokens)
POST /revoke      token=   -> 200                                              (RFC 7009)
GET  /userinfo  (Bearer access token) -> claims about the user

account API behind the login UI:
POST /signup, /login {email, password} -> MFA challenge or session, /mfa/verify, /password/reset, /sessions (list, revoke one, revoke all)
```
- **The authorisation code flow with PKCE** is the one to use for browser and mobile apps, as I know the OAuth 2.0 Security Best Current Practice (RFC 9700); the implicit flow and the password grant are deprecated there.
- **The token endpoint is a write path:** every call creates or rotates a credential, so it needs idempotency for retries (section 10).

## 6. Step 4: the data model
> **In one line:** accounts and credentials in a strongly consistent store, sessions and refresh tokens as families, and keys with lifecycles.
>
> **Picture:** the tenant register, the badge log, and the key cabinet.

- **`account(id, email, email_verified, status, created_at)`** and **`credential(account_id, type, hash, salt, params, created_at)`**: the password as `PBKDF2/argon2 parameters + salt + hash`, never the password; passkeys as public keys; TOTP secrets encrypted with a key from a key-management service.
- **`session(id, account_id, device, ip, created_at, last_seen, absolute_expiry)`:** one per signed-in device; "sign out everywhere" revokes them all.
- **`refresh_token(hash, family_id, session_id, client_id, scope, issued_at, expires_at, used_at, replaced_by)`:** stored as a hash; `used_at` and `replaced_by` make rotation and reuse detection possible.
- **`client(id, type public|confidential, redirect_uris, allowed_grants, secret_hash)`** and **`auth_code(hash, client_id, redirect_uri, code_challenge, account_id, expires_at, used)`** (single use, 60-second life).
- **`signing_key(kid, alg, private_key_ref, state pending|active|retiring|retired, published_at, activated_at, retired_at)`:** private keys live in an HSM or KMS; the JWKS lists pending, active and retiring keys.
- **Login counters:** `(address)` and `(account)` failure counts in a fast store with expiry (Day 7), and a **denylist** of revoked token ids until their expiry.
- **Audit log:** append-only records of sign-ins, factor changes, token grants and revocations.

## 7. Step 5: the high-level design
> **In one line:** an edge that filters abuse, a login service that hashes, a token service that signs, and gateways that check tokens locally with cached keys.
>
> **Picture:** a guarded entrance, the passport desk, the badge printer, and badge readers on every door.

```text
browser / app --HTTPS--> [edge: WAF, bot detection, per-address limits] --> [login UI + account service] --(hash workers)-- [account DB]
                                                                                   |
                                                                                   v
                                         [token service: /authorize /token /revoke] --signs via--> [HSM / KMS]
                                                     |  writes                              publishes
                                                     v                                         v
                                   [session + refresh-token store]                     [JWKS (CDN-cached)]
                                                     | revocations                             | fetched hourly
                                                     v                                         v
                                   [revocation stream] --pushed every 30 s--> [API gateways: verify JWT locally, denylist] --> services
```
- **The edge** refuses most automated attempts before they reach the hashing tier, which is the expensive one (section 8).
- **The account service** owns credentials and factors; **hash workers** are a separate pool so that a flood of logins can't starve other work.
- **The token service** is small and mostly stateless; it writes refresh tokens and sessions, and signs with keys it never holds in plain form if an HSM or KMS signs for it.
- **Gateways** verify access tokens with the cached JWKS and check the denylist; services behind them trust the gateway's verified identity headers or verify the token again.

## 8. Deep dive: passwords, credential stuffing and lockout
> **In one line:** store passwords with a slow salted hash, refuse automated attempts before hashing, and treat a correct password from a new device as half a login.
>
> **Picture:** the desk checks passports slowly, turns away the coach of forgers at the door, and asks someone with a new face for a second document.

```java
import java.util.*;

public class AuthSim {                                                          // seeded models of an identity provider's defences; all rates and behaviours are assumptions
    static final int ACCOUNTS = 1_000_000, HOUR = 3_600;

    // ---------- 1. credential stuffing and lockout attacks ----------
    record Ev(double t, boolean bot, int account, int ip, boolean correct, boolean newDevice, boolean counts) {}

    static List<Ev> legit(Random r) {                                           // 500,000 logins in an hour; 8% start with a typo and retry 5 s later; 5% come from a new device
        List<Ev> e = new ArrayList<>();
        for (int i = 0; i < 500_000; i++) {
            double t = r.nextDouble() * (HOUR - 10); int acc = r.nextInt(ACCOUNTS), ip = 10_000_000 + acc; boolean nd = r.nextDouble() < 0.05;
            if (r.nextDouble() < 0.08) { e.add(new Ev(t, false, acc, ip, false, nd, false)); t += 5; }
            e.add(new Ev(t, false, acc, ip, true, nd, true));
        }
        return e;
    }
    static List<Ev> stuffing(Random r, int ips) {                               // 3,000,000 leaked pairs tried once each over the hour; 0.5% are a real password for that account
        List<Ev> e = new ArrayList<>();
        for (int i = 0; i < 3_000_000; i++) e.add(new Ev(r.nextDouble() * HOUR, true, r.nextInt(ACCOUNTS), r.nextInt(ips), r.nextDouble() < 0.005, true, false));
        return e;
    }
    static int[] targets;
    static List<Ev> lockoutAttack(Random r) {                                   // 6 wrong passwords for each of 10,000 chosen accounts every 15 minutes, from 200,000 addresses
        targets = new int[10_000]; for (int i = 0; i < targets.length; i++) targets[i] = r.nextInt(ACCOUNTS);
        List<Ev> e = new ArrayList<>();
        for (int round = 0; round < 4; round++) for (int acc : targets) for (int k = 0; k < 6; k++)
            e.add(new Ev(round * 900 + r.nextDouble() * 60, true, acc, r.nextInt(200_000), false, true, false));
        return e;
    }
    // defences: per-IP limit (20 failures in 10 minutes), hard lockout (5 failures in 15 minutes), CAPTCHA instead of lockout, second factor on a new device
    static String run(List<Ev> evs, boolean perIp, boolean lockout, boolean captcha, boolean mfaNewDevice, Set<Integer> watch) {
        Map<Integer, ArrayDeque<Double>> ipFail = new HashMap<>(), accFail = new HashMap<>();
        Set<Integer> owned = new HashSet<>(); Random r = new Random(7);
        long hashes = 0, legitTotal = 0, legitBlocked = 0, legitMfa = 0, watchTotal = 0, watchBlocked = 0, botAtt = 0, botRejected = 0;
        for (Ev e : evs) {
            boolean rejected = false;
            if (perIp && count(ipFail, e.ip(), e.t(), 600) >= 20) rejected = true;
            if (!rejected && (lockout || captcha) && count(accFail, e.account(), e.t(), 900) >= 5) {
                if (lockout) rejected = true; else rejected = r.nextDouble() >= (e.bot() ? 0.10 : 0.95);   // humans solve 95%, bots 10% (assumed)
            }
            boolean ok = false;
            if (!rejected) { hashes++; ok = e.correct();
                if (ok && mfaNewDevice && e.newDevice()) { if (e.bot()) ok = false; else legitMfa++; }
            }
            if (rejected || !e.correct()) {                                     // every wrong or refused attempt counts as a failure for its address and its account
                ipFail.computeIfAbsent(e.ip(), k -> new ArrayDeque<>()).addLast(e.t()); accFail.computeIfAbsent(e.account(), k -> new ArrayDeque<>()).addLast(e.t()); }
            if (e.bot()) { botAtt++; if (rejected) botRejected++; if (ok) owned.add(e.account()); }
            if (e.counts()) { legitTotal++; if (!ok) legitBlocked++; if (watch.contains(e.account())) { watchTotal++; if (!ok) watchBlocked++; } }
        }
        String s = String.format("accounts taken over %,6d; attack attempts rejected before hashing %,9d of %,d; password hashes %,9d; real logins refused %,6d of %,d",
                owned.size(), botRejected, botAtt, hashes, legitBlocked, legitTotal);
        if (mfaNewDevice) s += String.format("; real logins asked for a second factor %,d", legitMfa);
        if (!watch.isEmpty()) s += String.format("; real logins to targeted accounts refused %,d of %,d", watchBlocked, watchTotal);
        return s;
    }
    static int count(Map<Integer, ArrayDeque<Double>> m, int key, double now, double window) {
        ArrayDeque<Double> d = m.get(key); if (d == null) return 0;
        while (!d.isEmpty() && d.peekFirst() <= now - window) d.pollFirst();
        return d.size();
    }
    static List<Ev> merge(List<Ev> a, List<Ev> b) {
        List<Ev> m = new ArrayList<>(a); m.addAll(b); m.sort(Comparator.comparingDouble(Ev::t)); return m;   // stable sort: ties keep insertion order
    }

    // ---------- 2. how long a revoked access token keeps working ----------
    static String pct(double[] v) {
        double[] s = v.clone(); Arrays.sort(s); double sum = 0; for (double x : s) sum += x;
        return String.format("mean %,7.1f s, p99 %,7.1f s, max %,7.1f s", sum / s.length, s[(int) (s.length * 0.99)], s[s.length - 1]);
    }

    // ---------- 3. a stolen refresh token ----------
    static double[] refreshTheft(Random r, int mode, int[] userRelogins) {      // mode 0: no rotation, 1: rotation, 2: rotation + reuse detection; minutes over 30 days
        int n = 10_000; double[] access = new double[n]; final int LIFE = 30 * 1440;
        for (int v = 0; v < n; v++) {
            int[] start = new int[31]; for (int d = 0; d <= 30; d++) start[d] = d * 1440 + 360 + r.nextInt(480);   // one 8-hour session a day, starting 06:00-14:00
            double theft = r.nextDouble() * 7 * 1440;
            double nextUser = Double.MAX_VALUE;                                 // the user's next refresh after the theft: every 15 minutes while active
            for (int d = 0; d <= 30 && nextUser == Double.MAX_VALUE; d++)
                for (int m = start[d]; m < start[d] + 480; m += 15) if (m > theft) { nextUser = m; break; }
            if (mode == 0) access[v] = LIFE - theft + 15;                       // the token keeps working until the family's 30-day limit; the last access token lasts 15 more minutes
            else if (mode == 1) { access[v] = LIFE - theft + 15; if (nextUser < LIFE) userRelogins[0]++; }   // the attacker refreshed first, so the user is logged out and logs in again
            else {                                                              // the user's old token is reused at nextUser: the whole family is revoked
                double lastAttacker = theft + Math.floor((nextUser - theft) / 15) * 15;   // attacker refreshes at theft, theft+15, ...
                if (lastAttacker == nextUser) lastAttacker -= 15;                // same minute: the user's reuse is seen first (assumed)
                access[v] = Math.max(lastAttacker + 15, nextUser) - theft;      // a refreshed access token works until it expires
                userRelogins[0]++;
            }
        }
        for (int i = 0; i < n; i++) access[i] /= 60;                            // hours
        return access;
    }
    static String hours(double[] v) {
        double[] s = v.clone(); Arrays.sort(s);
        return String.format("attacker keeps access: median %,6.1f h, p95 %,6.1f h, max %,6.1f h", s[s.length / 2], s[(int) (s.length * 0.95)], s[s.length - 1]);
    }

    // ---------- 4. signing-key rotation against cached key sets ----------
    static String keys(Random r, double publish, double sign, double retire, boolean refetch, boolean forged, boolean limit) {
        int G = 100; double[] phase = new double[G]; for (int g = 0; g < G; g++) phase[g] = r.nextDouble() * HOUR;
        double[] fetched = new double[G], lastExtra = new double[G]; Arrays.fill(lastExtra, -1e9);
        long fail = 0, extra = 0, total = 0;
        for (int t = HOUR; t < 4 * HOUR; t++) {
            for (int k = 0; k < 1_000; k++) {
                int g = r.nextInt(G); double now = t + r.nextDouble();
                double sched = Math.floor((now - phase[g]) / HOUR) * HOUR + phase[g];
                fetched[g] = Math.max(fetched[g], sched);                       // the regular hourly fetch, or a later extra fetch
                double issued = now - r.nextDouble() * 900; boolean k2 = issued >= sign;
                boolean knowsK2 = fetched[g] >= publish, knowsK1 = fetched[g] < retire;
                boolean ok = k2 ? knowsK2 : knowsK1;
                if (!ok && refetch && (!limit || now - lastExtra[g] >= 60)) { extra++; lastExtra[g] = now; fetched[g] = now; ok = k2 ? now >= publish : now < retire; }
                total++; if (!ok) fail++;
            }
            if (forged) for (int k = 0; k < 100; k++) {                         // 100 tokens a second with a made-up key id
                int g = r.nextInt(G); double now = t + r.nextDouble();
                if (!limit || now - lastExtra[g] >= 60) { extra++; lastExtra[g] = now; fetched[g] = now; }
            }
        }
        return String.format("real requests rejected %,9d of %,d (%.2f%%); extra key-set fetches %,7d", fail, total, 100.0 * fail / total, extra);
    }

    public static void main(String[] a) {
        System.out.println("1. Credential stuffing: 1,000,000 accounts, 500,000 real logins in an hour (8% with a typo first, 5% from a new device),");
        System.out.println("   and 3,000,000 leaked email and password pairs tried once each, 0.5% of them right for that account");
        for (int ips : new int[]{20_000, 200_000}) {
            Random r = new Random(77); List<Ev> evs = merge(legit(r), stuffing(r, ips));
            System.out.printf("   attacker using %,d addresses (%,.0f attempts each)%n", ips, 3_000_000.0 / ips);
            System.out.println("     no defence:                         " + run(evs, false, false, false, false, Set.of()));
            System.out.println("     per-address limit:                  " + run(evs, true, false, false, false, Set.of()));
            System.out.println("     account lockout:                    " + run(evs, false, true, false, false, Set.of()));
            System.out.println("     per-address limit + lockout:        " + run(evs, true, true, false, false, Set.of()));
            System.out.println("     per-address limit + new-device 2FA: " + run(evs, true, false, false, true, Set.of()));
        }
        System.out.println("   lockout attack: 6 wrong passwords for each of 10,000 chosen accounts every 15 minutes from 200,000 addresses");
        { Random r = new Random(78); List<Ev> lg = legit(r); List<Ev> evs = merge(lg, lockoutAttack(r)); Set<Integer> w = new HashSet<>(); for (int x : targets) w.add(x);
          System.out.println("     account lockout:                    " + run(evs, false, true, false, false, w));
          System.out.println("     CAPTCHA after 5 failures instead:   " + run(evs, false, false, true, false, w)); }

        System.out.println("\n2. A revoked access token: 10,000 revocations at a random point in the token's life");
        Random r2 = new Random(79);
        for (int ttl : new int[]{300, 900, 3_600}) {
            double[] jwt = new double[10_000], deny = new double[10_000], intro = new double[10_000];
            for (int i = 0; i < 10_000; i++) {
                double left = r2.nextDouble() * ttl;
                jwt[i] = left;
                deny[i] = Math.min(left, r2.nextDouble() * 30 + 2);             // a denylist pushed to gateways every 30 s, 2 s to deliver
                intro[i] = Math.min(left, r2.nextDouble() * 60);                // introspection with answers cached for 60 s
            }
            System.out.printf("   access token of %,5d s, checked only by signature:   %s%n", ttl, pct(jwt));
            System.out.printf("                          + denylist pushed every 30 s: %s%n", pct(deny));
            System.out.printf("                          introspection, 60 s cache:    %s%n", pct(intro));
        }

        System.out.println("\n3. A stolen refresh token: 10,000 victims, one 8-hour session a day refreshing every 15 minutes, theft in the first week, 30-day session limit");
        String[] names = {"one refresh token, no rotation:     ", "rotation, no reuse detection:       ", "rotation + reuse detection:         "};
        for (int m = 0; m < 3; m++) { int[] re = {0}; double[] v = refreshTheft(new Random(80), m, re);
            System.out.printf("   %s%s; victims logged out %,d%n", names[m], hours(v), re[0]); }

        System.out.println("\n4. Signing keys: 100 gateways refetch the key set every hour, 1,000 requests a second with 15-minute tokens from 1:00 to 4:00, new key published at 2:00");
        System.out.println("   sign with it at once:                          " + keys(new Random(81), 2 * HOUR, 2 * HOUR, 1e18, false, false, false));
        System.out.println("   sign with it after 30 minutes:                 " + keys(new Random(81), 2 * HOUR, 2.5 * HOUR, 1e18, false, false, false));
        System.out.println("   sign with it after 60 minutes:                 " + keys(new Random(81), 2 * HOUR, 3 * HOUR, 1e18, false, false, false));
        System.out.println("   at once, refetch on an unknown key id:         " + keys(new Random(81), 2 * HOUR, 2 * HOUR, 1e18, true, false, true));
        System.out.println("   after 60 min, old key removed 5 min later:     " + keys(new Random(81), 2 * HOUR, 3 * HOUR, 3 * HOUR + 300, false, false, false));
        System.out.println("   after 60 min, old key removed 15 min later:    " + keys(new Random(81), 2 * HOUR, 3 * HOUR, 3 * HOUR + 900, false, false, false));
        System.out.println("   forged key ids at 100/s, refetch, no limit:    " + keys(new Random(81), 2 * HOUR, 3 * HOUR, 1e18, true, true, false));
        System.out.println("   forged key ids at 100/s, one refetch a minute: " + keys(new Random(81), 2 * HOUR, 3 * HOUR, 1e18, true, true, true));
    }
}
```

Real output (JDK 21):

```text
1. Credential stuffing: 1,000,000 accounts, 500,000 real logins in an hour (8% with a typo first, 5% from a new device),
   and 3,000,000 leaked email and password pairs tried once each, 0.5% of them right for that account
   attacker using 20,000 addresses (150 attempts each)
     no defence:                         accounts taken over 14,709; attack attempts rejected before hashing         0 of 3,000,000; password hashes 3,539,797; real logins refused      0 of 500,000
     per-address limit:                  accounts taken over  3,620; attack attempts rejected before hashing 2,265,853 of 3,000,000; password hashes 1,273,944; real logins refused      0 of 500,000
     account lockout:                    accounts taken over 14,693; attack attempts rejected before hashing     2,773 of 3,000,000; password hashes 3,536,277; real logins refused    710 of 500,000
     per-address limit + lockout:        accounts taken over  3,619; attack attempts rejected before hashing 2,266,252 of 3,000,000; password hashes 1,272,783; real logins refused    723 of 500,000
     per-address limit + new-device 2FA: accounts taken over      0; attack attempts rejected before hashing 2,265,853 of 3,000,000; password hashes 1,273,944; real logins refused      0 of 500,000; real logins asked for a second factor 25,232
   attacker using 200,000 addresses (15 attempts each)
     no defence:                         accounts taken over 14,593; attack attempts rejected before hashing         0 of 3,000,000; password hashes 3,539,797; real logins refused      0 of 500,000
     per-address limit:                  accounts taken over 14,593; attack attempts rejected before hashing         0 of 3,000,000; password hashes 3,539,797; real logins refused      0 of 500,000
     account lockout:                    accounts taken over 14,578; attack attempts rejected before hashing     2,685 of 3,000,000; password hashes 3,536,425; real logins refused    651 of 500,000
     per-address limit + lockout:        accounts taken over 14,578; attack attempts rejected before hashing     2,685 of 3,000,000; password hashes 3,536,425; real logins refused    651 of 500,000
     per-address limit + new-device 2FA: accounts taken over      0; attack attempts rejected before hashing         0 of 3,000,000; password hashes 3,539,797; real logins refused      0 of 500,000; real logins asked for a second factor 25,232
   lockout attack: 6 wrong passwords for each of 10,000 chosen accounts every 15 minutes from 200,000 addresses
     account lockout:                    accounts taken over      0; attack attempts rejected before hashing   155,426 of 240,000; password hashes   619,367; real logins refused  4,796 of 500,000; real logins to targeted accounts refused 4,796 of 4,884
     CAPTCHA after 5 failures instead:   accounts taken over      0; attack attempts rejected before hashing   137,631 of 240,000; password hashes   642,113; real logins refused    203 of 500,000; real logins to targeted accounts refused 203 of 4,884

2. A revoked access token: 10,000 revocations at a random point in the token's life
   access token of   300 s, checked only by signature:   mean   149.8 s, p99   296.6 s, max   300.0 s
                          + denylist pushed every 30 s: mean    16.4 s, p99    31.7 s, max    32.0 s
                          introspection, 60 s cache:    mean    28.1 s, p99    59.1 s, max    60.0 s
   access token of   900 s, checked only by signature:   mean   448.0 s, p99   890.7 s, max   899.9 s
                          + denylist pushed every 30 s: mean    16.7 s, p99    31.7 s, max    32.0 s
                          introspection, 60 s cache:    mean    29.3 s, p99    59.3 s, max    60.0 s
   access token of 3,600 s, checked only by signature:   mean 1,822.7 s, p99 3,559.3 s, max 3,599.3 s
                          + denylist pushed every 30 s: mean    17.0 s, p99    31.8 s, max    32.0 s
                          introspection, 60 s cache:    mean    29.7 s, p99    59.4 s, max    60.0 s

3. A stolen refresh token: 10,000 victims, one 8-hour session a day refreshing every 15 minutes, theft in the first week, 30-day session limit
   one refresh token, no rotation:     attacker keeps access: median  634.9 h, p95  712.0 h, max  720.2 h; victims logged out 0
   rotation, no reuse detection:       attacker keeps access: median  634.9 h, p95  712.0 h, max  720.2 h; victims logged out 10,000
   rotation + reuse detection:         attacker keeps access: median    4.5 h, p95   16.8 h, max   23.3 h; victims logged out 10,000

4. Signing keys: 100 gateways refetch the key set every hour, 1,000 requests a second with 15-minute tokens from 1:00 to 4:00, new key published at 2:00
   sign with it at once:                          real requests rejected 1,279,966 of 10,800,000 (11.85%); extra key-set fetches       0
   sign with it after 30 minutes:                 real requests rejected   222,093 of 10,800,000 (2.06%); extra key-set fetches       0
   sign with it after 60 minutes:                 real requests rejected         0 of 10,800,000 (0.00%); extra key-set fetches       0
   at once, refetch on an unknown key id:         real requests rejected         0 of 10,800,000 (0.00%); extra key-set fetches     100
   after 60 min, old key removed 5 min later:     real requests rejected    10,908 of 10,800,000 (0.10%); extra key-set fetches       0
   after 60 min, old key removed 15 min later:    real requests rejected         0 of 10,800,000 (0.00%); extra key-set fetches       0
   forged key ids at 100/s, refetch, no limit:    real requests rejected         0 of 10,800,000 (0.00%); extra key-set fetches 1,080,000
   forged key ids at 100/s, one refetch a minute: real requests rejected         0 of 10,800,000 (0.00%); extra key-set fetches  17,728
```

- **Stuffing beats lockout:** the 3 million pairs named each account about 3 times on average, under the lockout threshold of 5, so lockout refused 2,773 of 3 million attempts and saved 16 accounts (14,709 to 14,693). It also refused 710 real logins, where no defence and the per-address limit refused none.
- **Per-address limits depend on the attacker's budget:** with 20,000 addresses (150 attempts each) the limit refused 2,265,853 attempts before hashing and cut takeovers to 3,620; with 200,000 addresses (15 each) it refused none. Residential proxy networks make the second case cheap, as I know it, so address limits are a floor, not a defence.
- **A second factor on new devices stopped every takeover:** 0 in both runs. The cost was 25,232 real logins (the 5% from new devices) asked for a code. Risk-based checks (device, location, the leaked-password status of the credential) choose when to ask.
- **Hashing cost under attack:** with no defence the service computed 3,539,797 hashes in the hour, about 983 a second, which is 114–124 cores at the measured 600,000-iteration cost; with 20,000 attacker addresses the per-address limit cut that to 1,273,944.
- **Lockout as a weapon:** hard lockout let an attacker who knows the targets' email addresses refuse 4,796 of 4,884 of their real logins (98.2%) with 6 wrong passwords per account every 15 minutes. Replacing the lockout with a CAPTCHA left 203 refusals (4.2%; humans were assumed to fail it 5% of the times it was shown). Progressive delays, CAPTCHA, or a step-up to a second factor are the usual alternatives, as I know them.
- **Storing passwords:** a unique random salt per password and a slow hash: argon2id, scrypt, bcrypt or PBKDF2. As I know the OWASP Password Storage Cheat Sheet, it suggests 600,000 iterations for PBKDF2-HMAC-SHA256, and NIST SP 800-63B recommends checking new passwords against breached lists and no forced periodic changes. Store the parameters with the hash so the cost can be raised on the next successful login.
- **Don't leak which accounts exist:** the same answer and similar timing for "no such user" and "wrong password"; hash a dummy password when the user doesn't exist.

## 9. Deep dive: tokens, sessions and revocation
> **In one line:** short-lived self-contained access tokens checked locally, plus a small pushed denylist for the few that must die early.
>
> **Picture:** a day badge that every door reads on its own, and a list of stolen badge numbers posted at every door every half minute.

- **Self-contained (JWT) vs opaque:** a JWT is checked with a signature and a clock, so the issuer isn't on the request path (694,444 checks a second stay in the gateways); an opaque token needs introspection or a shared store lookup, but is revoked the moment the store says so.
- **Revocation window:** a revoked 15-minute JWT checked only by signature kept working for a mean of 448.0 s and up to 899.9 s; a 5-minute one up to 300.0 s, a 1-hour one up to 3,599.3 s. With a denylist pushed every 30 s, every lifetime fell to a mean of about 17 s and at most 32.0 s. Introspection cached for 60 s gave a mean of 29.3 s and at most 60.0 s for 15-minute tokens.
- **The denylist stays small** because an entry lives only until the token's `exp`: 90,000 entries (3.6 MB) at 100 revocations a second in the estimate.
- **Sessions vs tokens:** a web app can keep a server-side session (a random cookie, `HttpOnly`, `Secure`, `SameSite`) and use tokens only towards APIs; this avoids putting refresh tokens in browser JavaScript.
- **What to check in a JWT:** the signature with a key from the issuer's JWKS, chosen by `kid`, with the algorithm fixed by configuration (never `none`, never taken from the token); `iss`, `aud`, `exp` and `nbf` with a small clock skew; then scopes. As I know it, accepting the token's own `alg` has caused real vulnerabilities (RS256 public keys used as HS256 secrets).
- **Claims are a snapshot:** a role removed after the token was issued stays in the token until it expires, which is another reason for short lifetimes.

## 10. Deep dive: refresh tokens, rotation and theft
> **In one line:** rotate refresh tokens on every use and revoke the whole family when a retired one comes back.
>
> **Picture:** each badge renewal swallows the old badge; if someone shows up with a swallowed badge, every badge in that chain is cancelled.

- **One long-lived refresh token:** a thief kept access for a median of 634.9 hours, p95 712.0, until the session's 30-day limit, and the victim noticed nothing.
- **Rotation without reuse detection:** the thief refreshed first, so the victim's token was the retired one; all 10,000 victims were logged out, logged in again into a new family, and the thief still kept the old family for the same 634.9 hours median. Rotation alone moves the pain to the victim.
- **Rotation with reuse detection:** when the victim presented the retired token, the family was revoked; the thief's access ended within 15 minutes of the victim's next refresh, a median of 4.5 hours, p95 16.8, at most 23.3 (a theft just after a session ended waits for the next day's session). As I know RFC 9700, this is its recommendation for public clients, alongside sender-constrained tokens.
- **Retries look like reuse:** a client whose refresh response was lost will retry with the retired token. A short grace period that returns the same new token for the same retired token avoids revoking real users' sessions; the simulation doesn't model it.
- **Sender-constrained tokens** (DPoP, RFC 9449, or mutual TLS, as I know them) bind a token to a key held by the client, so a stolen token alone is useless.
- **Limits:** an idle timeout (no refresh for N days) and an absolute lifetime per family, and "sign out everywhere" revoking every family of an account.

## 11. Deep dive: the cost of hashing and signatures, timed
> **In one line:** the password hash is milliseconds by design, and signature verification is microseconds, with large differences between algorithms in the JDK.
>
> **Picture:** the passport check takes minutes on purpose; reading a badge takes a glance, but some badge designs are slower to read than others.

```java
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;
import javax.crypto.*;
import javax.crypto.spec.*;

public class AuthBench {                                                        // the CPU cost of password hashing and token signatures with JDK providers only
    static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
    static long sink;

    static double pbkdf2Ms(int iterations, int reps) throws Exception {
        SecretKeyFactory f = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256"); byte[] salt = new byte[16]; new SecureRandom().nextBytes(salt);
        f.generateSecret(new PBEKeySpec("correct horse battery staple".toCharArray(), salt, iterations, 256));   // warm-up
        long t0 = System.nanoTime();
        for (int i = 0; i < reps; i++) sink += f.generateSecret(new PBEKeySpec(("pw" + i).toCharArray(), salt, iterations, 256)).getEncoded()[0];
        return (System.nanoTime() - t0) / 1e6 / reps;
    }
    interface Op { void run() throws Exception; }
    static double us(Op op, int n) throws Exception {
        for (int i = 0; i < n; i++) op.run();                                   // warm-up of the same size
        long t0 = System.nanoTime(); for (int i = 0; i < n; i++) op.run(); return (System.nanoTime() - t0) / 1e3 / n;
    }

    public static void main(String[] a) throws Exception {
        String header = B64.encodeToString("{\"alg\":\"ES256\",\"kid\":\"2026-12\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        String payload = B64.encodeToString(("{\"iss\":\"https://id.example.com\",\"sub\":\"user-48151623\",\"aud\":\"api.example.com\",\"iat\":1796000000,"
                + "\"exp\":1796000900,\"jti\":\"a3f1c9e2-5b7d-4e8a-9c0f-1d2e3f4a5b6c\",\"scope\":\"orders:read orders:write\"}").getBytes(StandardCharsets.UTF_8));
        byte[] msg = (header + "." + payload).getBytes(StandardCharsets.US_ASCII);
        byte[] bad = msg.clone(); bad[bad.length - 3] ^= 1;
        System.out.printf("token: header and payload %d bytes%n", msg.length);

        System.out.printf("PBKDF2-HMAC-SHA256, 100,000 iterations: %.1f ms a hash%n", pbkdf2Ms(100_000, 10));
        System.out.printf("PBKDF2-HMAC-SHA256, 600,000 iterations: %.1f ms a hash%n", pbkdf2Ms(600_000, 4));

        Mac mac = Mac.getInstance("HmacSHA256"); mac.init(new SecretKeySpec(new byte[32], "HmacSHA256"));
        byte[] tag = mac.doFinal(msg);
        boolean hOk = MessageDigest.isEqual(tag, mac.doFinal(msg)), hBad = MessageDigest.isEqual(tag, mac.doFinal(bad));
        System.out.printf("HMAC-SHA256 (HS256) sign or verify: %.2f us%n", us(() -> sink += mac.doFinal(msg)[0], 200_000));

        String[][] algs = {{"RSA", "SHA256withRSA", "2048"}, {"EC", "SHA256withECDSA", "secp256r1"}, {"Ed25519", "Ed25519", ""}};
        String[] names = {"RSA-2048 (RS256)", "ECDSA P-256 (ES256)", "Ed25519 (EdDSA)"};
        int right = 0, wrongRejected = 0;
        for (int k = 0; k < 3; k++) {
            KeyPairGenerator g = KeyPairGenerator.getInstance(algs[k][0]);
            if (k == 0) g.initialize(2048); else if (k == 1) g.initialize(new ECGenParameterSpec(algs[k][2]));
            KeyPair kp = g.generateKeyPair(); String alg = algs[k][1];
            Signature s = Signature.getInstance(alg), v = Signature.getInstance(alg);
            s.initSign(kp.getPrivate()); s.update(msg); byte[] sig = s.sign();
            for (int i = 0; i < 100; i++) {                                     // correctness: good tokens verify, a flipped byte does not
                v.initVerify(kp.getPublic()); v.update(msg); if (v.verify(sig)) right++;
                v.initVerify(kp.getPublic()); v.update(bad); if (!v.verify(sig)) wrongRejected++;
            }
            int n = 1_000, nv = k == 0 ? 8_000 : 2_000;
            double sign = us(() -> { s.initSign(kp.getPrivate()); s.update(msg); sink += s.sign()[0]; }, n);
            double ver = us(() -> { v.initVerify(kp.getPublic()); v.update(msg); if (v.verify(sig)) sink++; }, nv);
            String len = k == 0 ? "256 bytes" : k == 1 ? "64 bytes in a JWT (70-72 as DER)" : "64 bytes";
            System.out.printf("%-20s signature %s: sign %.1f us, verify %.1f us%n", names[k], len, sign, ver);
        }
        System.out.printf("checks: HMAC good %s, tampered %s; signatures verified %d of 300, tampered rejected %d of 300%n", hOk, hBad ? "accepted" : "rejected", right, wrongRejected);
        if (sink == 42) System.out.println();
    }
}
```

Real output (JDK 21):

```text
token: header and payload 315 bytes
PBKDF2-HMAC-SHA256, 100,000 iterations: 25.5 ms a hash
PBKDF2-HMAC-SHA256, 600,000 iterations: 121.8 ms a hash
HMAC-SHA256 (HS256) sign or verify: 0.42 us
RSA-2048 (RS256)     signature 256 bytes: sign 782.2 us, verify 28.8 us
ECDSA P-256 (ES256)  signature 64 bytes in a JWT (70-72 as DER): sign 152.1 us, verify 534.7 us
Ed25519 (EdDSA)      signature 64 bytes: sign 550.4 us, verify 572.5 us
checks: HMAC good true, tampered rejected; signatures verified 300 of 300, tampered rejected 300 of 300
```

- **Over 7 runs:** PBKDF2-HMAC-SHA256 took 22.9–25.5 ms with 100,000 iterations and 116.1–126.2 ms with 600,000, about 7.9–8.6 logins a second per core at the higher cost.
- **Signatures:** HMAC-SHA256 took 0.38–0.42 us. RSA-2048 signed in 764–818 us and verified in 27.7–32.6 us. ECDSA P-256 signed in 144–152 us and verified in 504–547 us. Ed25519 signed in 507–554 us and verified in 496–575 us. In every run RS256 was the fastest of the three public-key algorithms to verify and the slowest to sign, and ECDSA signed faster than it verified.
- **What follows:** tokens are signed once and verified many times, so in this JDK RS256 is the cheaper choice for checking (19–23 cores against 350–380 for ES256 at 694,444 checks a second). Its tokens are bigger, 256 bytes of signature against 64. Other libraries and hardware may rank them differently, so measure on your own stack. HMAC is fastest, but every verifier holds the signing secret, so it suits only one party checking its own tokens.
- **The estimate's 50 us per check** is between the measured RS256 and ES256 verify times. The 100 ms per hash is close to the measured 600,000-iteration PBKDF2.

## 12. Signing keys, federation, multi-region and scaling
> **In one line:** publish a new key one cache lifetime before signing with it, keep an old key one token lifetime after, and limit refetches on unknown key ids.
>
> **Picture:** new badge readers are installed before the new badges are printed, and old readers stay until the last old badge has expired.

- **Publishing a key:** signing with a new key the moment it was published rejected 1,279,966 requests (11.85%), because gateways that hadn't refetched the key set didn't know it. Waiting 30 minutes cut that to 2.06%; waiting 60 minutes, one cache lifetime, to 0.
- **Refetch on an unknown `kid`:** with it, signing at once rejected nothing and cost 100 extra fetches, one per gateway. But an attacker sending 100 tokens a second with made-up key ids caused 1,080,000 fetches in three hours without a limit; with at most one refetch per gateway per minute, 17,728.
- **Retiring a key:** removing the old key 5 minutes after the switch rejected 10,908 requests (0.10%) with tokens it had signed that hadn't expired; waiting 15 minutes, one token lifetime, rejected none.
- **The schedule:** pending (published, not signing) for at least one JWKS cache lifetime, active, retiring (published, not signing) for at least one token lifetime, then retired. Emergency rotation after a key leak skips the waits and accepts the rejections, plus a refetch on unknown `kid`.
- **Federation:** "Sign in with Google/Apple" and enterprise SSO (OIDC or SAML) make the service a relying party too; it verifies their ID tokens with their JWKS and links the external identity to an account.
- **Multi-region:** token checks need only the JWKS, so they work in every region even if the issuer is down; logins and refreshes need the account and token stores. Accounts are usually homed in one region with replicas; refresh-token rotation needs a consistent write per family (a compare-and-set on `used_at`), so families are routed to their home region.
- **Authorisation beyond scopes:** fine-grained policy (who may edit which document) belongs to a separate authorisation service or library; the token carries identity and coarse scopes.

## 13. Failures and changes
> **In one line:** identity failures lock everyone out or let the wrong person in, so design for both.
>
> **Picture:** the building's emergency plan for a broken front desk and for a stolen master key.

- **The token service is down:** existing access tokens keep working until they expire (15 minutes); refreshes fail, so clients should retry with backoff and keep the old token until it expires. Logins fail; keep the login path and the token path separately deployable.
- **The account database is slow:** logins queue behind hashes; cap concurrent hashes per node and shed load at the edge rather than timing out everywhere.
- **A signing key leaks:** publish a new key, sign with it, remove the old key at once and accept the rejected requests; revoke refresh-token families issued during the exposure.
- **A password database leaks:** salted slow hashes buy time; force resets for affected accounts, revoke sessions, and raise hash parameters.
- **A bad deploy accepts invalid tokens:** the worst failure, because nothing breaks visibly. Keep token-validation tests for `alg: none`, wrong `aud`, expired tokens and unknown `kid` in every gateway release.
- **Clock skew:** tokens rejected as "not yet valid" or accepted after expiry; allow a small skew (about a minute) and run NTP everywhere.
- **Migrating hash algorithms:** rehash on the next successful login; wrap old hashes (new hash over the old hash) to upgrade everyone at once.

## 14. Java built-ins used today, explained
> **In one line:** the JDK's crypto providers, a secure random source, and deques for sliding windows.
>
> **Picture:** the desk's passport scanner, badge printer and tally sheet.

- **`SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")` with `PBEKeySpec(password, salt, iterations, bits)`:** the JDK's password hash; argon2 and bcrypt need a library.
- **`Mac.getInstance("HmacSHA256")`:** HS256 tokens; compare tags with **`MessageDigest.isEqual`**, which doesn't stop at the first differing byte.
- **`Signature.getInstance("SHA256withRSA" | "SHA256withECDSA" | "Ed25519")`** and **`KeyPairGenerator`** with `ECGenParameterSpec("secp256r1")`. The JDK's ECDSA signature is DER-encoded (70 to 72 bytes); a JWT uses the fixed 64-byte `r || s` form, so a JWT library converts it.
- **`Base64.getUrlEncoder().withoutPadding()`:** the JWT encoding.
- **`SecureRandom`:** salts, token values and codes; never `Random` for secrets. The simulation uses seeded `Random` only to be reproducible.
- **`ArrayDeque` per key in a `HashMap`:** a sliding window of failure times, popped from the front as they age out.
- **`record`** and **`Comparator.comparingDouble`** with the stable `List.sort` to merge event streams in time order.

## 15. Common mistakes
> **In one line:** each of these appeared in today's runs or follows from the estimates.
>
> **Picture:** the front desk's incident reports.

1. **Relying on account lockout against stuffing** (16 accounts saved of 14,709, and 710 real logins refused).
2. **Hard lockout that anyone can trigger** (4,796 of 4,884 real logins refused for the targeted accounts).
3. **Per-address limits as the main defence** (no effect against 200,000 addresses).
4. **Hashing every attempt** (3.5 million hashes in an hour of attack, 114–124 cores at the measured cost).
5. **Long-lived JWTs with no revocation path** (up to 3,599.3 s of use after revocation for a 1-hour token).
6. **Refresh tokens that never rotate, or rotate without reuse detection** (a median of 634.9 hours for a thief either way).
7. **Signing with a key the moment it's published** (11.85% of requests rejected).
8. **Removing the old key before its tokens expire** (0.10% rejected at 5 minutes).
9. **Unlimited refetches on unknown key ids** (1,080,000 fetches from one attacker).
10. **Taking the algorithm from the token, or storing passwords with a fast hash.**

## 16. Every-corner checklist
> **In one line:** tick each before you call it done.
>
> **Picture:** the security manager's form.

- [ ] Passwords: per-user salt, slow hash with stored parameters, breached-password check, rehash on login.
- [ ] Login: edge bot defences and per-address limits; per-account limits that slow down or challenge instead of locking out; risk-based second factor; uniform errors and timing.
- [ ] Factors: TOTP, push or passkeys; recovery codes; account recovery that isn't weaker than login.
- [ ] Tokens: short access tokens; audience and issuer checked; algorithm fixed by configuration; clock skew allowed; denylist pushed for urgent revocation.
- [ ] Refresh: rotation with reuse detection and a retry grace period; idle and absolute limits; sign out everywhere; sender-constrained tokens where possible.
- [ ] OAuth: authorisation code with PKCE; exact redirect-URI matching; single-use 60-second codes; `state` and `nonce`.
- [ ] Keys: HSM or KMS; pending for one cache lifetime, retiring for one token lifetime; rate-limited refetch on unknown `kid`; an emergency rotation runbook.
- [ ] Operations: audit log, alerts on login failure rates and on new-device logins, separate scaling for hash workers.

## 17. Interview questions with answers
> **In one line:** short answers you can say aloud.
>
> **Picture:** the front desk's FAQ.

1. **JWT or server sessions?** JWT access tokens for APIs at scale because checks are local; server sessions or opaque tokens where instant revocation matters more; often both: a session cookie for the web app and short JWTs towards APIs.
2. **How do you revoke a JWT?** Keep it short-lived, and push a denylist of revoked `jti`s to gateways until each one's `exp` (at most 32 s of use here against up to 899.9 s without).
3. **How should passwords be stored?** A slow salted hash (argon2id, scrypt, bcrypt or PBKDF2 with a high iteration count) with its parameters, never encrypted or plain.
4. **How do you stop credential stuffing?** Refuse automated traffic at the edge, check breached passwords, and require a second factor for risky logins; lockout and address limits alone failed in the simulation.
5. **Why refresh tokens?** To keep access tokens short without making users sign in again; rotate them and revoke the family on reuse.
6. **What is PKCE and why?** The client sends a hash of a secret with the authorisation request and the secret with the token request, so an intercepted code is useless to anyone else.
7. **How do you rotate signing keys?** Publish the new key, wait one JWKS cache lifetime, sign with it, keep the old key published for one token lifetime, then remove it.
8. **How do APIs validate tokens without calling the identity service?** They verify the signature with the issuer's cached JWKS and check `iss`, `aud`, `exp` and scopes.
9. **How do you scale login?** Separate hash workers sized for peak logins plus attack leakage, edge filtering, and the hash cost as a tuned parameter.
10. **What goes in an access token?** Issuer, subject, audience, expiry, issued-at, id and scopes; no secrets, and nothing large, because it travels with every request.

## 18. Scenario-based questions
> **In one line:** symptoms and the first thing to check.
>
> **Picture:** the front desk's incident log.

1. **"Login latency jumped and CPU on the login tier is at 100%."** A stuffing attack reaching the hash; edge limits, bot detection, a separate hash-worker pool.
2. **"Users are being locked out of their accounts en masse."** Someone is triggering lockout on purpose; switch to CAPTCHA or step-up challenges.
3. **"After key rotation, some API calls fail with 401 for an hour."** Signing with a key before gateways' JWKS caches refreshed; wait one cache lifetime, or refetch on unknown `kid` with a limit.
4. **"A user changed their password but the attacker is still in."** Sessions and refresh tokens weren't revoked on the change; revoke every family and push access-token ids to the denylist.
5. **"Mobile users get logged out randomly."** Refresh-token reuse detection firing on network retries; add a grace period for the same retired token.
6. **"Tokens from staging work in production."** The `aud` or `iss` isn't checked, or both environments share keys.

## 19. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.
>
> **Picture:** the front desk's training day and pocket card.

- **Practice:** [Day 77 practice problems](day-77-practice-problems.md): estimates (A1–A3), design questions with model answers (B1–B3), and 6 Java problems (a sliding-window login limiter, refresh-token rotation with reuse detection, JWT claim checks with clock skew, a key-set cache with rate-limited refetch, a revocation denylist that prunes by expiry, and authorisation codes with PKCE).
- **Quick revision:**
  - Passwords: salted slow hash; refuse bots before hashing; second factor for new devices.
  - Lockout: challenge, don't lock.
  - Access tokens: short, checked locally, denylist for urgent revocation.
  - Refresh tokens: rotate, detect reuse, revoke the family.
  - Keys: publish a cache lifetime early, retire a token lifetime late.
