# Backend Day 24: OAuth 2.0 resource servers and JWTs in depth (the roles and flows, authorization code + PKCE, RS256 signing with the JDK, the alg-confusion and `alg=none` attacks, JWKS and key rotation, claim validation with clock skew, issuer and audience, scopes to authorities, opaque tokens and introspection, refresh-token rotation and reuse detection, multi-tenant issuers, logout and revocation)

**Goal:**
- Configure a Spring Boot API as an OAuth 2.0 **resource server** and explain every check it makes on a JWT, in order.
- Sign and verify RS256 tokens with plain JDK classes, and show *why* the verifier must pick the algorithm from the key, never from the token.
- Handle the production corners: key rotation, clock skew, wrong audience, revoked users, stolen refresh tokens, several issuers.

**How this was verified, honestly:**
- **Spring Security and an authorization server are not installed on this machine, and nothing was downloaded.** Snippets importing `org.springframework` start with `// not run`; they follow the Spring Security reference ("OAuth 2.0 Resource Server: JWT", "Opaque Token", "Multi-tenancy") as I know it, not re-read online today. Spring facts used: the default clock skew of `JwtTimestampValidator` is 60 seconds; scopes in `scope`/`scp` become authorities prefixed `SCOPE_`; `issuer-uri` triggers discovery of the JWKS URI and adds an issuer validator; an audience check is something you add (newer Boot versions also offer `spring.security.oauth2.resourceserver.jwt.audiences`).
- What *was* run with JDK 21 on 5 Dec 2026: real RSA-2048 signing and verification with `java.security.Signature` (`SHA256withRSA`), a tampered token, the HS256-with-public-key forgery and `alg=none` against a naive and a strict verifier, a JWKS cache through a key rotation, claim validation at the skew boundaries, PKCE S256 checked against the example in **RFC 7636 Appendix B**, and refresh-token rotation with reuse detection. Real outputs are pasted under each program.
- Builds on [Day 16](day-16-security.md) (filter chain, sessions vs tokens, a JWT built by hand with HMAC, OAuth in one page).

---

## 1. Simple explanation
> **In one line:** an authorization server hands out signed passes (access tokens); your API, the resource server, checks each pass's signature, expiry, issuer and audience, then reads the permissions written on it.
>
> **Picture:** a concert. The ticket office (authorization server) sells wristbands. The security guard at each gate (resource server) doesn't phone the office for every fan. The guard checks the wristband's hologram (signature), the date (expiry), that it's from the real office (issuer), and that it's for *this* concert (audience). Then the colour says which area you may enter (scopes).

Who is who in OAuth 2.0:

| Role | Example | Holds |
|---|---|---|
| Resource owner | Asha, the user | her account and data |
| Client | the shop's mobile app or SPA | wants to call APIs for Asha |
| Authorization server | Keycloak, Okta, Auth0, Spring Authorization Server, Cognito | logins, consent, signs tokens |
| Resource server | **your Spring Boot orders API** | the data; validates tokens |

## 2. Key definitions
> **In one line:** the exact words used in tokens, specs and Spring properties.
>
> **Picture:** the glossary printed on the back of the wristband.

| Term | Meaning in plain words |
|---|---|
| Access token | A short-lived pass (often 5–15 min) sent as `Authorization: Bearer <token>`. |
| Refresh token | A long-lived secret the client trades for new access tokens; never sent to APIs. |
| JWT | JSON Web Token: `base64url(header).base64url(payload).base64url(signature)`. |
| Claim | One field in the payload: `sub` (who), `iss` (issuer), `aud` (audience), `exp` (expiry), `nbf` (not before), `iat` (issued at), `scope`, `jti` (token id). |
| RS256 | RSA signature with SHA-256: the auth server signs with a **private** key, everyone verifies with the **public** key. |
| HS256 | HMAC with SHA-256 and a **shared secret**: whoever can verify can also sign. |
| JWK / JWKS | JSON Web Key (one public key) / JWK Set (the list), published at a `jwks_uri`. |
| `kid` | Key id in the token header that says which JWK signed it. |
| Issuer (`iss`) | The URL of the authorization server; discovery lives at `{issuer}/.well-known/openid-configuration`. |
| Audience (`aud`) | Who the token is *for*; your API must reject tokens meant for other APIs. |
| Scope | A permission string like `orders:read`; Spring maps it to authority `SCOPE_orders:read`. |
| Clock skew | Tolerance for clocks that disagree slightly (Spring: 60 s by default). |
| Authorization code flow | Browser login at the auth server; the client gets a one-time code and exchanges it for tokens. |
| PKCE | Proof Key for Code Exchange: the client proves it's the same one that started the login. |
| Opaque token | A random string; the API must ask the auth server (**introspection**) what it means. |
| Introspection | `POST /introspect` → `{active, sub, scope, exp}`. |
| Rotation | Each refresh returns a *new* refresh token and invalidates the old one. |
| Token family | All refresh tokens descending from one login; reuse of an old one revokes the family. |

## 3. A resource server in Spring Boot (not run)
> **In one line:** one property for the issuer, one security filter chain, optional custom validators and a converter for authorities.
>
> **Picture:** the guard's instruction sheet.

```properties
# not run: application.properties
spring.security.oauth2.resourceserver.jwt.issuer-uri=https://auth.shop.example/realms/shop
# Boot fetches {issuer}/.well-known/openid-configuration once, reads jwks_uri, and adds an issuer check
```

```java
// not run: needs spring-boot-starter-oauth2-resource-server
@Configuration
@EnableMethodSecurity                                                       // enables @PreAuthorize
class SecurityConfig {
    @Bean
    SecurityFilterChain api(HttpSecurity http) throws Exception {
        http.authorizeHttpRequests(a -> a
                .requestMatchers(HttpMethod.GET, "/orders/**").hasAuthority("SCOPE_orders:read")
                .requestMatchers(HttpMethod.POST, "/orders/**").hasAuthority("SCOPE_orders:write")
                .anyRequest().authenticated())
            .oauth2ResourceServer(o -> o.jwt(j -> j.jwtAuthenticationConverter(converter()))) // BearerTokenAuthenticationFilter
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS)) // no HTTP session
            .csrf(c -> c.disable());                                        // safe ONLY because no cookies carry credentials
        return http.build();
    }
    @Bean
    JwtDecoder jwtDecoder(OAuth2ResourceServerProperties p) {
        NimbusJwtDecoder d = JwtDecoders.fromIssuerLocation(p.getJwt().getIssuerUri()); // JWKS from discovery
        OAuth2TokenValidator<Jwt> audience = jwt -> jwt.getAudience().contains("orders-api")
            ? OAuth2TokenValidatorResult.success()
            : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", "wrong audience", null));
        d.setJwtValidator(new DelegatingOAuth2TokenValidator<>(JwtValidators.createDefaultWithIssuer(p.getJwt().getIssuerUri()), audience));
        return d;
    }
    JwtAuthenticationConverter converter() {                                // scopes AND realm roles
        JwtGrantedAuthoritiesConverter scopes = new JwtGrantedAuthoritiesConverter(); // scope/scp -> SCOPE_x
        JwtAuthenticationConverter c = new JwtAuthenticationConverter();
        c.setJwtGrantedAuthoritiesConverter(jwt -> {
            Collection<GrantedAuthority> all = new ArrayList<>(scopes.convert(jwt));
            List<String> roles = jwt.getClaimAsStringList("roles");         // a custom claim from your auth server
            if (roles != null) roles.forEach(r -> all.add(new SimpleGrantedAuthority("ROLE_" + r)));
            return all;
        });
        return c;
    }
}

@RestController
class OrdersController {
    @GetMapping("/orders/{id}")
    @PreAuthorize("hasAuthority('SCOPE_orders:read') and @ownership.isOwner(#id, authentication.name)") // scope AND ownership
    OrderDto get(@PathVariable long id, @AuthenticationPrincipal Jwt jwt) { return service.find(id, jwt.getSubject()); }
}
```

What happens for each request, in order:
1. `BearerTokenAuthenticationFilter` reads `Authorization: Bearer ...`. A missing token on a protected URL gives 401 with `WWW-Authenticate: Bearer`.
2. `JwtDecoder` parses the token and finds the key by `kid` in the cached JWKS (refetching on an unknown kid). It then verifies the signature with the algorithm configured for that key.
3. Validators run: timestamps (`exp`, `nbf`, with a 60 s skew), issuer, and your audience check. Any failure gives 401 `invalid_token`.
4. The converter turns claims into authorities. An `Authentication` object is put into the `SecurityContext`.
5. `authorizeHttpRequests` and `@PreAuthorize` decide. A valid token without the needed authority gives **403**, not 401.

## 4. How it works inside: signing and verifying RS256 with the JDK, and two famous attacks
> **In one line:** RS256 = sign SHA-256(header.payload) with the RSA private key; verify with the public key; a verifier that lets the *token* choose the algorithm can be fooled.
>
> **Picture:** a wax seal only the king's ring can make. Anyone can check it against a drawing of the ring. A guard who also accepts "a note saying *trust me*" is useless.

How `Signature.getInstance("SHA256withRSA")` works inside:
1. Hash the signing input with SHA-256 (32 bytes).
2. Wrap the hash in a DER structure that names SHA-256, and pad it to the key size (PKCS#1 v1.5).
3. Raise it to the private exponent mod n. Verifying raises the signature to the public exponent and compares.

Signing cost is about O(k³) in the key length k (slow, done once per token). Verifying uses the small public exponent 65537, so it's much faster, which suits resource servers that verify every request.

```java
import java.nio.charset.StandardCharsets;                                    // UTF-8 bytes
import java.security.*;                                                      // RSA keys and signatures
import java.util.*;                                                          // Base64
import javax.crypto.Mac;                                                     // HMAC
import javax.crypto.spec.SecretKeySpec;                                      // HMAC key

public class JwtRs256 {                                                      // sign and verify RS256 JWTs with the JDK, and the alg-confusion attack
    static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding(); // JWTs use base64url without '='
    static final Base64.Decoder D64 = Base64.getUrlDecoder();                // and decode the same way
    static String b64(String s) { return B64.encodeToString(s.getBytes(StandardCharsets.UTF_8)); }
    static String rs256(String signingInput, PrivateKey k) throws Exception { // SHA-256 hash, then RSA PKCS#1 v1.5 signature
        Signature s = Signature.getInstance("SHA256withRSA"); s.initSign(k); s.update(signingInput.getBytes(StandardCharsets.US_ASCII)); return B64.encodeToString(s.sign());
    }
    static boolean rs256ok(String token, PublicKey k) throws Exception {     // verify with the public key
        String[] p = token.split("\\."); if (p.length != 3) return false;     // header.payload.signature
        Signature s = Signature.getInstance("SHA256withRSA"); s.initVerify(k); s.update((p[0] + "." + p[1]).getBytes(StandardCharsets.US_ASCII));
        try { return s.verify(D64.decode(p[2])); } catch (SignatureException e) { return false; }
    }
    static String hs256(String signingInput, byte[] key) throws Exception {  // HMAC-SHA256 with a shared secret
        Mac m = Mac.getInstance("HmacSHA256"); m.init(new SecretKeySpec(key, "HmacSHA256")); return B64.encodeToString(m.doFinal(signingInput.getBytes(StandardCharsets.US_ASCII)));
    }
    static String alg(String token) { String h = new String(D64.decode(token.split("\\.")[0]), StandardCharsets.UTF_8); return h.replaceAll(".*\"alg\":\"([^\"]+)\".*", "$1"); }
    static boolean naiveVerify(String token, PublicKey pub) throws Exception { // BAD: trusts the header's alg
        String[] p = token.split("\\.", -1);                                 // keep an empty signature
        return switch (alg(token)) {
            case "RS256" -> rs256ok(token, pub);                             // fine
            case "HS256" -> hs256(p[0] + "." + p[1], pub.getEncoded()).equals(p[2]); // uses the PUBLIC key bytes as an HMAC secret!
            case "none" -> p[2].isEmpty();                                   // accepts unsigned tokens!
            default -> false;
        };
    }
    static boolean strictVerify(String token, PublicKey pub) throws Exception { // GOOD: the key decides the algorithm, not the token
        return alg(token).equals("RS256") && rs256ok(token, pub);
    }
    public static void main(String[] args) throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA"); g.initialize(2048); KeyPair kp = g.generateKeyPair(); // the auth server's key
        String header = b64("{\"alg\":\"RS256\",\"kid\":\"2026-12\",\"typ\":\"JWT\"}"), payload = b64("{\"sub\":\"asha\",\"scope\":\"orders:read\",\"exp\":1800000000}");
        String token = header + "." + payload + "." + rs256(header + "." + payload, kp.getPrivate()); // a real RS256 token
        System.out.println("parts: header " + header.length() + " chars, payload " + payload.length() + " chars, signature " + token.split("\\.")[2].length() + " chars (256 bytes)");
        System.out.println("valid token, strict verifier:          " + strictVerify(token, kp.getPublic()));
        String tampered = header + "." + b64("{\"sub\":\"asha\",\"scope\":\"orders:write\",\"exp\":1800000000}") + "." + token.split("\\.")[2]; // scope changed
        System.out.println("tampered payload, strict verifier:     " + strictVerify(tampered, kp.getPublic()));
        String evilHeader = b64("{\"alg\":\"HS256\",\"typ\":\"JWT\"}"), evilPayload = b64("{\"sub\":\"admin\",\"scope\":\"admin\",\"exp\":1800000000}");
        String forged = evilHeader + "." + evilPayload + "." + hs256(evilHeader + "." + evilPayload, kp.getPublic().getEncoded()); // signed with the PUBLIC key
        System.out.println("HS256 forged with the public key, naive:  " + naiveVerify(forged, kp.getPublic()));
        System.out.println("HS256 forged with the public key, strict: " + strictVerify(forged, kp.getPublic()));
        String none = b64("{\"alg\":\"none\"}") + "." + evilPayload + ".";      // unsigned
        System.out.println("alg=none, naive:  " + naiveVerify(none, kp.getPublic()) + ", strict: " + strictVerify(none, kp.getPublic()));
    }
}
```

Real output (JDK 21):

```text
parts: header 58 chars, payload 71 chars, signature 342 chars (256 bytes)
valid token, strict verifier:          true
tampered payload, strict verifier:     false
HS256 forged with the public key, naive:  true
HS256 forged with the public key, strict: false
alg=none, naive:  true, strict: false
```

- **Tampering:** changing `orders:read` to `orders:write` in the payload breaks the signature, so the token is rejected.
- **Algorithm confusion:** the naive verifier reads `alg: HS256` from the attacker's header and uses the RSA *public* key bytes as an HMAC secret. The public key is public, so the attacker can compute that HMAC and forge any token. The strict verifier fixes the algorithm per key (RS256) and rejects it.
- **`alg=none`:** an unsigned token is accepted by a verifier that honours `none`. Never allow it.
- In Spring, `NimbusJwtDecoder` is built with an expected algorithm (RS256 by default for JWKS; `.jwsAlgorithm(...)` to change it), which is exactly the strict behaviour.

## 5. JWKS, `kid` and key rotation
> **In one line:** the resource server caches the issuer's public keys and picks one by `kid`; rotation works only if the new key is published *before* tokens are signed with it, and the old key stays published until its tokens expire.
>
> **Picture:** a bank sends branches the new signature card *before* the manager starts signing with the new pen, and keeps the old card until every old cheque has cleared.

The model: the cache refetches on an unknown `kid`, but at most once every 300 s, so attackers can't make you hammer the issuer with random kids.

```java
import java.util.*;                                                          // maps

public class JwksCache {                                                     // how a resource server finds the key for a token's kid
    static Map<String, String> authServerKeys = new LinkedHashMap<>(Map.of("k1", "RSA-1")); // what the issuer's JWKS endpoint returns now
    static Map<String, String> cache = new HashMap<>(); static long lastFetch = Long.MIN_VALUE / 2; static int fetches = 0; // the resource server's copy
    static final long MIN_REFRESH_GAP = 300;                                 // at most one refetch per 5 minutes (protects the issuer from kid spam)
    static String keyFor(String kid, long now) {                             // look up, refetching once on an unknown kid
        if (!cache.containsKey(kid) && now - lastFetch >= MIN_REFRESH_GAP) { cache = new HashMap<>(authServerKeys); lastFetch = now; fetches++; } // GET /.well-known/jwks.json
        return cache.getOrDefault(kid, "UNKNOWN-KID -> 401");                // no key: reject
    }
    public static void main(String[] args) {
        String[][] timeline = { { "0", "k1" }, { "10", "k1" }, { "100", "k2" }, { "120", "k2" }, { "400", "k2" }, { "410", "evil" }, { "420", "evil" }, { "1000", "k1" } };
        for (String[] e : timeline) {
            long t = Long.parseLong(e[0]);                                   // seconds
            if (t == 400) authServerKeys.put("k2", "RSA-2");                 // the issuer publishes the new key at 400 (too late: it signed with k2 from 100!)
            if (t == 1000) authServerKeys.remove("k1");                      // k1 retired
            System.out.printf("t=%4d kid=%-4s -> %-22s fetches=%d%n", t, e[1], keyFor(e[1], t), fetches);
        }
    }
}
```

Real output (JDK 21):

```text
t=   0 kid=k1   -> RSA-1                  fetches=1
t=  10 kid=k1   -> RSA-1                  fetches=1
t= 100 kid=k2   -> UNKNOWN-KID -> 401     fetches=1
t= 120 kid=k2   -> UNKNOWN-KID -> 401     fetches=1
t= 400 kid=k2   -> RSA-2                  fetches=2
t= 410 kid=evil -> UNKNOWN-KID -> 401     fetches=2
t= 420 kid=evil -> UNKNOWN-KID -> 401     fetches=2
t=1000 kid=k1   -> RSA-1                  fetches=2
```

What went wrong, line by line:
- At t=100 the issuer started signing with `k2` before publishing it. Its tokens failed for 300 seconds, until the next allowed refetch at t=400. Fix: publish the new key first, wait longer than every cache's refresh interval, then switch signing.
- At t=410–420 random `evil` kids are rejected without extra fetches, thanks to the rate limit.
- At t=1000 `k1` was retired at the issuer, but the cache still has it. Tokens signed with `k1` keep verifying until the cache refreshes. Retire a key only after the longest token lifetime *plus* the cache lifetime has passed. If a key leaks, you need a forced cache refresh.

## 6. Validating claims: time, issuer, audience
> **In one line:** after the signature, check `exp`/`nbf` with a small skew, the exact issuer, and that your API is in `aud`.
>
> **Picture:** the date, the issuing office and the concert name printed on the wristband.

Spring's timestamp rule: a token is expired when `(now − skew)` is **after** `exp`, and not yet valid when `(now + skew)` is **before** `nbf`. The default skew is 60 s.

```java
import java.util.*;                                                          // lists

public class ClaimRules {                                                    // the checks after the signature: exp, nbf, iss, aud with clock skew
    record Claims(String iss, List<String> aud, long nbf, long exp) {}      // just the parts we validate
    static String validate(Claims c, long now, long skew, String issuer, String audience) {
        if (!issuer.equals(c.iss())) return "401 invalid issuer";            // JwtIssuerValidator
        if (now - skew > c.exp()) return "401 expired";                      // JwtTimestampValidator: (now - skew).isAfter(exp)
        if (now + skew < c.nbf()) return "401 not yet valid";                // (now + skew).isBefore(nbf)
        if (!c.aud().contains(audience)) return "401 invalid audience";      // an audience validator you add yourself
        return "OK";
    }
    public static void main(String[] args) {
        long now = 1_000_000, skew = 60; String iss = "https://auth.shop.example", aud = "orders-api"; // Spring's default skew is 60 s
        Object[][] cases = {
            { "fresh token", new Claims(iss, List.of(aud), now - 10, now + 300) },
            { "expired 30 s ago (within skew)", new Claims(iss, List.of(aud), now - 900, now - 30) },
            { "expired 60 s ago (exactly skew)", new Claims(iss, List.of(aud), now - 900, now - 60) },
            { "expired 61 s ago", new Claims(iss, List.of(aud), now - 900, now - 61) },
            { "nbf 50 s in the future", new Claims(iss, List.of(aud), now + 50, now + 900) },
            { "nbf 61 s in the future", new Claims(iss, List.of(aud), now + 61, now + 900) },
            { "token for another API", new Claims(iss, List.of("billing-api"), now, now + 300) },
            { "token from a test issuer", new Claims("https://auth.test.example", List.of(aud), now, now + 300) } };
        for (Object[] c : cases) System.out.printf("%-34s %s%n", c[0], validate((Claims) c[1], now, skew, iss, aud));
    }
}
```

Real output (JDK 21):

```text
fresh token                        OK
expired 30 s ago (within skew)     OK
expired 60 s ago (exactly skew)    OK
expired 61 s ago                   401 expired
nbf 50 s in the future             OK
nbf 61 s in the future             401 not yet valid
token for another API              401 invalid audience
token from a test issuer           401 invalid issuer
```

- Exactly 60 s past `exp` is still accepted; 61 s is rejected. Boundary tests like these catch off-by-one changes.
- **Audience** is the check people forget. Without it, a token issued for `billing-api` by the same issuer works on `orders-api`. A compromised or over-privileged service could then replay its tokens anywhere.
- **Issuer** must match exactly, including the trailing slash and the realm path. Tokens from a test realm must never work in production.

## 7. Scopes, roles and authorities
> **In one line:** scopes say what the *client* may do for the user; roles say what the *user* may do; Spring maps both to `GrantedAuthority` strings, and your code still checks ownership.
>
> **Picture:** the wristband colour (scope) and the staff badge (role) are different things, and neither lets you into someone else's dressing room.

- `scope: "orders:read profile"` becomes `SCOPE_orders:read` and `SCOPE_profile`. Use `hasAuthority('SCOPE_orders:read')`, not `hasRole(...)`, because `hasRole` adds `ROLE_`.
- Roles come from custom claims (Keycloak puts them in `realm_access.roles`). Map them yourself, as in the converter in §3.
- **Ownership** (`order.customerId == jwt.sub`) is business logic in the service or in `@PreAuthorize` with a bean. A valid token with the right scope must still not read *other users'* orders (OWASP API1: broken object-level authorization).

## 8. Getting tokens: authorization code + PKCE, client credentials
> **In one line:** browsers and mobile apps use the authorization code flow with PKCE; service-to-service calls use client credentials; the implicit and password grants are obsolete.
>
> **Picture:** a cloakroom ticket: you get half at the door (challenge), and the attendant only gives the coat to whoever shows the other half (verifier).

1. The client makes a random `code_verifier` (43–128 characters) and sends `code_challenge = BASE64URL(SHA256(verifier))` with `/authorize`.
2. The user logs in. The auth server redirects back with a one-time `code`.
3. The client posts `code` + `code_verifier` to `/token`. The server recomputes the challenge and compares. A stolen code is useless without the verifier.

```java
import java.nio.charset.StandardCharsets;                                    // ASCII bytes
import java.security.MessageDigest;                                          // SHA-256
import java.util.Base64;                                                     // base64url

public class Pkce {                                                          // PKCE S256 (RFC 7636): code_challenge = BASE64URL(SHA256(code_verifier))
    static String challenge(String verifier) throws Exception {
        byte[] h = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)); // 32 bytes
        return Base64.getUrlEncoder().withoutPadding().encodeToString(h);    // 43 characters
    }
    public static void main(String[] args) throws Exception {
        String v = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk";              // the RFC 7636 Appendix B example verifier
        String c = challenge(v);                                             // what the app sends in /authorize
        System.out.println("challenge = " + c);
        System.out.println("matches RFC 7636 Appendix B: " + c.equals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"));
        System.out.println("attacker with a stolen code but a guessed verifier: " + challenge("guess").equals(c)); // the token endpoint recomputes and compares
    }
}
```

Real output (JDK 21):

```text
challenge = E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM
matches RFC 7636 Appendix B: true
attacker with a stolen code but a guessed verifier: false
```

- **Client credentials:** a backend service authenticates with its own id and secret (or a private-key JWT) and gets a token with *its* scopes. No user is involved. In Spring use `spring-boot-starter-oauth2-client` with an `OAuth2AuthorizedClientManager` that caches tokens until shortly before expiry.
- **Where SPAs keep tokens:** the safest pattern is a **BFF** (backend for frontend). The browser holds only an HttpOnly session cookie, and the BFF holds the tokens. Tokens in `localStorage` can be stolen by any XSS. Note that with cookies you need CSRF protection again (Day 16).

## 9. Opaque tokens and introspection
> **In one line:** an opaque token means nothing to your API, so every request (or every cache miss) asks the authorization server; you gain instant revocation and pay with latency and a dependency.
>
> **Picture:** a guard who phones the ticket office for every fan.

| | JWT (self-contained) | Opaque + introspection |
|---|---|---|
| Validation | local signature + claims, ~0.1 ms | HTTP call per token (cache it for seconds) |
| Revocation | only at expiry (keep tokens short) or with a deny-list of `jti` | immediate (`active: false`) |
| Size | 500–1500 bytes in every request | ~32–64 bytes |
| Privacy | anyone holding it can read the claims | nothing to read |
| Spring | `.oauth2ResourceServer(o -> o.jwt())` | `.oauth2ResourceServer(o -> o.opaqueToken())` + introspection URI and client credentials |

A common middle ground: short JWTs (5 min), plus an event or deny-list for "log out everywhere" and for banned users.

## 10. Refresh tokens: rotation and reuse detection
> **In one line:** every refresh returns a new refresh token and invalidates the old one; if an old one is ever used again, someone copied it, so revoke the whole family.
>
> **Picture:** a key that changes shape every time it's used; an old shape in the lock means a copy exists.

```java
import java.util.*;                                                          // maps

public class RefreshRotation {                                               // refresh tokens rotate on use; reusing an old one revokes the whole family
    static Map<String, String> family = new HashMap<>(); static Map<String, Boolean> used = new HashMap<>(); static Set<String> revoked = new HashSet<>(); static int n = 0;
    static String issue(String fam) { String t = "rt" + (++n); family.put(t, fam); used.put(t, false); return t; } // new refresh token
    static String refresh(String who, String t) {                            // POST /token grant_type=refresh_token
        String fam = family.get(t);                                          // which login it belongs to
        if (fam == null || revoked.contains(fam)) return who + " " + t + " -> 401 (family revoked)";
        if (used.get(t)) { revoked.add(fam); return who + " " + t + " -> 401 REUSE DETECTED: family " + fam + " revoked"; } // a stolen copy was used
        used.put(t, true); return who + " " + t + " -> OK, new access token + " + issue(fam); // rotate
    }
    public static void main(String[] args) {
        String t1 = issue("login-asha");                                     // after login
        System.out.println(refresh("app     ", t1));                         // rt1 -> rt2
        System.out.println(refresh("attacker", t1));                         // stolen rt1 replayed
        System.out.println(refresh("app     ", "rt2"));                      // the legitimate app is logged out too: user must log in again
    }
}
```

Real output (JDK 21):

```text
app      rt1 -> OK, new access token + rt2
attacker rt1 -> 401 REUSE DETECTED: family login-asha revoked
app      rt2 -> 401 (family revoked)
```

- After the attacker replays `rt1`, the server can't tell who is real, so it revokes the family. The legitimate app's `rt2` is rejected too, and the user logs in again. That's the intended trade-off.
- **Grace period:** mobile apps on bad networks may retry a refresh whose response was lost. Some servers allow reuse within a few seconds, returning the same new pair, before treating it as theft.
- Store refresh tokens **hashed**, bind them to the client id, and set an absolute lifetime (e.g. 30 days) as well as an idle timeout.

## 11. Multi-tenancy, logout and other production corners
> **In one line:** several issuers need a resolver; "logout" with JWTs is about short lifetimes and revoking refresh tokens; and many incidents are simply clocks and caches.
>
> **Picture:** one guard who accepts wristbands from several ticket offices, each with its own seal.

- **Several issuers:** `JwtIssuerAuthenticationManagerResolver.fromTrustedIssuers("https://a/...", "https://b/...")` reads `iss` (unverified at first) only to pick the right decoder, then fully validates. Never trust an issuer outside the allow-list, or anyone could point you at their own JWKS.
- **Logout:** delete the session at the auth server (OIDC RP-initiated logout), revoke the refresh token (`/revoke`, RFC 7009), and let access tokens expire. For instant cut-off, use a short TTL plus a deny-list of `jti` or `sub` checked in a custom validator.
- **Token in logs:** never log `Authorization` headers. Mask tokens in access logs and traces.
- **Startup coupling:** `issuer-uri` triggers discovery. If the issuer is down at startup, use `jwk-set-uri` directly or lazy initialization. Know which one your version does.
- **Service-to-service:** forward the user's token (token relay) only to services in the same audience; otherwise exchange it (RFC 8693 token exchange) or use client credentials.
- **Clock drift:** a pod with a clock 2 minutes off rejects fresh tokens. Run NTP, and alert on skew-related 401s.

## 12. Common mistakes
> **In one line:** each of these has caused a real breach or outage.
>
> **Picture:** the security guard's hall of shame.

1. Letting the token's `alg` choose the algorithm (HS256 confusion, `none`).
2. No audience check.
3. Using `hasRole('orders:read')` for scopes (it checks `ROLE_orders:read`).
4. Checking scopes but not ownership (other users' data).
5. Signing with a new key before publishing it; retiring old keys too early.
6. Long-lived access tokens with no revocation strategy.
7. Refresh tokens in `localStorage`, unrotated, stored in plain text on the server.
8. Disabling CSRF while authenticating with cookies.
9. Logging bearer tokens.
10. Accepting any issuer in a multi-tenant resolver.
11. Returning 401 for "authenticated but not allowed" (that's 403), or 403 for a missing or expired token (that's 401).
12. Calling the userinfo endpoint on every request instead of using claims.

## 13. Every-corner checklist
> **In one line:** tick each before you ship an API that accepts tokens.
>
> **Picture:** the gate's opening checklist.

- [ ] Algorithm fixed per key (RS256/ES256); `none` and HS256-with-public-key impossible.
- [ ] Issuer exact; audience contains this API; `exp`/`nbf` with ≤ 60 s skew; boundary tests written.
- [ ] JWKS cached, refetched on an unknown kid with a rate limit; rotation procedure documented.
- [ ] Scopes → `SCOPE_`; roles mapped; ownership checked in code.
- [ ] 401 vs 403 correct, with `WWW-Authenticate` on 401.
- [ ] Stateless sessions; CSRF reasoning written down.
- [ ] Access token TTL short; refresh rotation with reuse detection; refresh tokens hashed.
- [ ] Logout and "ban user" paths exist and are tested.
- [ ] No tokens in logs; masking in traces.
- [ ] Multi-tenant issuers on an allow-list.
- [ ] Tests with `jwt()` from `spring-security-test` for every rule (Day 17).

## 14. Interview questions with answers
> **In one line:** short answers with the reason in them.
>
> **Picture:** flash cards.

1. **What does a resource server check on a JWT?** The signature with the key for its `kid`, using the configured algorithm; then `exp`/`nbf` with skew, the issuer and the audience. Then it maps scopes to authorities, and authorization rules decide.
2. **Why RS256 over HS256 for public APIs?** Only the auth server can sign. Every API verifies with a public key, so a compromised API can't mint tokens.
3. **Explain the alg-confusion attack.** A verifier that trusts the token's `alg` can be given HS256 with the RSA public key as the HMAC secret. Fix the algorithm per key.
4. **How do you rotate signing keys?** Publish the new key, wait beyond every cache's refresh time, switch signing, and keep the old key until its last token expires plus the cache time.
5. **401 or 403?** 401 when the token is missing or invalid (authentication failed); 403 when it's valid but lacks permission.
6. **What is PKCE for?** It binds the authorization code to the client that started the flow, so a stolen code can't be exchanged.
7. **JWT vs opaque tokens?** JWT: local, fast, hard to revoke. Opaque: introspection per request, instant revocation.
8. **How do you log a user out with JWTs?** Revoke the refresh token and the session at the auth server; use short access tokens; use a deny-list for instant cut-off.
9. **What is refresh-token rotation?** Each use returns a new refresh token; reuse of an old one means theft, so the family is revoked.
10. **Scopes vs roles?** Scopes limit what a client may do on the user's behalf; roles describe the user's permissions. You often need both, plus ownership.
11. **What's the default clock skew in Spring?** 60 seconds.
12. **How do you support two identity providers?** A `JwtIssuerAuthenticationManagerResolver` over an allow-list of issuers.

## 15. Scenario-based questions
> **In one line:** symptom, the check that finds it, and the fix.
>
> **Picture:** the incident log.

1. **All requests fail with 401 for five minutes every few months.** The IdP rotated keys and signed with the new key before caches refreshed. Agree on a publish-then-switch window, and refetch on an unknown kid.
2. **A partner's token for `billing-api` works against `orders-api`.** No audience validator. Add one, and request audience-restricted tokens.
3. **Mobile users are logged out randomly on bad networks.** Refresh reuse detection fires on retried refreshes. Add a short grace period that returns the same rotated pair.
4. **Pen test: changing `alg` to `none` gives admin access.** A hand-written verifier. Use `NimbusJwtDecoder` with a fixed algorithm, or fix the verifier.
5. **After a user is banned, they keep calling the API for an hour.** One-hour access tokens with no revocation. Shorten to 5 minutes, add a deny-list check by `sub`, and revoke refresh tokens.
6. **`hasRole('orders:read')` never matches.** It checks `ROLE_orders:read`. Use `hasAuthority('SCOPE_orders:read')`.
7. **The app fails to start in a new region.** `issuer-uri` discovery can't reach the IdP at startup. Use `jwk-set-uri` plus an explicit issuer validator, or fix network egress.
8. **One pod rejects about 5% of fresh tokens with `nbf` errors.** Its clock is ahead or behind. Fix NTP and alert on skew.
9. **A user can read another user's orders with their own valid token.** Missing ownership check (BOLA). Add `where customer_id = :sub` and tests.
10. **Bearer tokens appear in the log search tool.** The access log prints headers. Mask `Authorization`, rotate the exposed secrets, and purge the logs.

## 16. Practice tasks
> **In one line:** the 12-problem set is [day-24-practice-problems.md](day-24-practice-problems.md).
>
> **Picture:** the gate rehearsal before the concert.

- Decode and check claims, map authorities, decide 401 vs 403, simulate JWKS caches and rotations, verify PKCE, replay refresh rotations, pick issuers safely and plan token lifetimes.

## 17. Quick revision
> **In one line:** the whole day on one screen.
>
> **Picture:** the sticky note on the guard's booth.

- Resource server = verify the signature (algorithm fixed by the key) → `exp`/`nbf` (60 s skew) → `iss` → `aud` → authorities → rules → ownership.
- RS256: the IdP signs privately and everyone verifies publicly. Never let the token pick `alg`; never accept `none`.
- JWKS: cache, refetch on an unknown kid with a rate limit; publish before signing, retire after expiry plus cache time.
- Scopes become `SCOPE_x` (use `hasAuthority`); map roles yourself; always check ownership.
- Code + PKCE for apps, client credentials for services; BFF for SPAs.
- Refresh: rotate, and reuse revokes the family. Short access tokens plus a deny-list for instant logout.
- 401 = who are you? 403 = I know you, but no.
