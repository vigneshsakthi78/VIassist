# System Design Day 58: A Key Management Service and Secrets Manager (keys that never leave the service, envelope encryption with real AES-GCM in the JDK, where a wrong encryption context, one flipped bit, a cut-off byte and the wrong key were all refused; rotating 10,000 objects by rewrapping 320,000 bytes of keys instead of 41 MB of data; crypto-shredding; a reused nonce that revealed "PAY 999 TO MALLORY"; data-key caching for 200 instances, where a cache cut KMS calls from 14.4 million to 2,508 an hour but a use limit made a 3-minute outage fail 86.5% of requests until "stale if unreachable" brought it to 0; and a real loopback KMS whose calls first cost 40 ms each because of Nagle's algorithm, timed)

**Goal:**
- Design the service that holds a company's encryption keys and secrets: other services ask it to encrypt, decrypt or hand out a data key, and the keys that protect everything else never leave it.
- Know the choices that matter: **envelope encryption** (a key-encryption key in the service wraps a data key per object, and data is encrypted where it lives), **encryption context** (who and what a ciphertext belongs to, checked on every decrypt), **rotation by rewrapping**, **deletion as a way to destroy data**, **data-key caching** and its trade-off between KMS load, outages and how long a disabled key keeps working, **nonce limits**, **access policies and audit**, and for secrets, **versions and two-credential rotation**.
- Ready for: "Design a KMS like AWS KMS or Vault", "Why not just encrypt everything with one key?", "How do you rotate a key without re-encrypting a petabyte?", "What happens to our services if the KMS is down?", "How do you delete a customer's data from every backup?", "How do you rotate a database password without downtime?".

**How this was verified, honestly:**
- All four programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, using only the JDK (its `javax.crypto` AES-GCM and its built-in HTTP server and client), on a box with 8 CPUs that other programs may share. Traffic numbers and HSM capacities are assumptions. What I say about real products (AWS KMS and Secrets Manager, Google Cloud KMS, HashiCorp Vault, HSMs, NIST's guidance on GCM) is as I know them; none of them was used.
- `KmsEstimates`, `Envelope` and `KeyCache` print the same output every run; each gave the same md5 on 6 runs (`d3c69acd`, `7e7002ae`, `bb5e3dd5`), and the pasted output is a 7th. `Envelope` uses fresh random keys every run, so it prints only results that don't depend on them (sizes, accepted or refused, recovered text).
- `KeyCache` is a seeded simulation, not real services: 200 instances, each encrypting about 20 times a second for an hour.
- `KmsCost` measures real time through a real loopback HTTP server; its ranges come from 7 runs (6 before the build plus the one pasted). The "KMS" sleeps 2 ms per call to stand in for an HSM and a network hop; that number is an assumption.
- **Things I changed after a run:**
  - My first `KeyCache` put the outage at 40:00 and the key disable at 30:00. With a TTL of exactly 5 minutes and every instance starting together, keys were renewed at exactly those moments, so the no-jitter results said more about the coincidence than about caching. I moved the outage to 41:40–44:40 and the disable to 32:30. The no-jitter row is still lucky (keys renewed at 40:00 last until 45:00 and cover the whole outage), and section 9 says so. I also added a "peak after 5 min" column, because every strategy's peak was the deploy burst at t = 0, and a "stale if unreachable" strategy, which is the real answer to outages.
  - My first `KmsCost` took 22,478–22,548 ms for 4,000 KMS calls, a median of 44.1 ms each, when the KMS only slept 2 ms (4 runs). The extra 40 ms or so is the classic clash between Nagle's algorithm (a small write waits until the previous one is acknowledged) and delayed ACKs (the other side waits up to about 40 ms before acknowledging), as I understand it. Setting `sun.net.httpserver.nodelay=true` (TCP_NODELAY on the server's sockets) brought the median to 2.4–2.5 ms. The program now sets it unless told otherwise, and I kept the finding because it is a real way a "fast" internal service ends up slow.
  - My first `KmsEstimates` counted unwraps against the nonce budget of the KEK. Unwrapping is decryption and uses no new nonce, so only the 167 new data keys a second count: 2^32 is reached in 298 days, not 4.9.
- **Three things a run showed me:**
  - **Authenticated encryption refuses everything that isn't exactly right:** the wrong context, one flipped bit, one missing byte and the wrong KEK all ended in `AEADBadTagException`, so a stolen ciphertext can't be replayed for another tenant, and tampering is detected rather than silently decrypted to garbage.
  - **Caching trades three things against each other:** without a cache, 200 instances made 14,394,230 KMS calls in an hour; with a 5-minute TTL ± 20%, 2,508. But a cache only rides out an outage as long as its keys last (24.8% of requests failed in a 3-minute outage), a use limit of 1,000 messages made it worse (86.5%), and keeping the old key while the KMS is unreachable brought failures to 0. Disabling a key took effect only when caches expired: up to 339 s later.
  - **A reused nonce is a disaster, and the JDK only partly protects you:** the same `Cipher` object refused to reuse a nonce, but two new `Cipher` objects accepted the same key and nonce, and XORing the two ciphertexts with one known message gave the other one back.
- Builds on system design [Day 8](day-08-api-design-gateway-auth.md) (authentication and authorisation), [Day 15](day-15-file-storage.md) (stored objects), [Day 24](day-24-distributed-key-value-store.md) (replicated storage), [Day 38](day-38-distributed-lock-leader-election.md) (consensus for the key store) and [Day 49](day-49-distributed-cache.md) (caching), and on backend [Day 43](../backend/day-43-applied-cryptography.md) (AES-GCM, nonces and key derivation in Java) and [Day 61](../backend/day-61-timers-and-scheduled-work.md) (jittered expiry).

---

## 1. The problem
> **In one line:** let every service encrypt and decrypt what it needs, without any of them ever holding the master keys, and keep a record of every use.
>
> **Picture:** a bank's safe-deposit vault: the bank keeps the master key and never lends it out; you get a box key for your box, the guard checks who you are every time, and the logbook records every visit.

- **Keys:** create, rotate, disable, schedule for deletion and describe keys; each key has an owner, a policy (who may use it for what) and versions.
- **Cryptographic operations:** encrypt and decrypt small things (up to a few KB), and **generate data keys** for services to encrypt large things themselves.
- **Secrets:** store and hand out passwords, API tokens and certificates, with versions and rotation.
- **Audit:** log every call (who, which key, which operation, which context, allowed or not), tamper-evident and kept for years.

## 2. Key definitions
> **In one line:** the words people use about keys.
>
> **Picture:** the vault's handbook.

- **KEK (key-encryption key), also called a customer master key or root key:** a key that stays inside the KMS and only encrypts other keys.
- **DEK (data key):** a key that encrypts data; it is used outside the KMS and stored only in wrapped form next to the data.
- **Wrap / unwrap:** encrypt / decrypt a key with another key.
- **Envelope encryption:** data encrypted with a DEK, the DEK wrapped with a KEK, both stored together.
- **AES-GCM:** authenticated encryption: it encrypts and also produces a tag that proves the ciphertext and the **additional authenticated data (AAD)** weren't changed. **Nonce (IV):** a 12-byte value that must never repeat under the same key.
- **Encryption context:** non-secret key-value pairs (tenant, bucket, object) passed as AAD; decrypt must pass the same ones. It is also logged, so the audit trail says what was decrypted.
- **HSM (hardware security module):** a tamper-resistant device that holds keys and performs operations without exporting them.
- **Key version:** a KEK has versions; new encryptions use the newest, and old versions stay available for decryption until nothing uses them.
- **Crypto-shredding:** making data unreadable by deleting the key that encrypts it.
- **Secret version labels:** current, pending and previous versions of a secret, so a rotation can be staged and rolled back (AWS Secrets Manager calls them AWSCURRENT, AWSPENDING and AWSPREVIOUS, as I know it).

## 3. Step 1: requirements
> **In one line:** a small, very reliable, very audited service on the path of almost every request in the company.
>
> **Picture:** the vault guard who must never be away from the desk and never let the wrong person in.

**Functional:**
- `CreateKey`, `DescribeKey`, `EnableKey` / `DisableKey`, `ScheduleKeyDeletion` (with a waiting period) and `RotateKey` (a new version).
- `Encrypt` / `Decrypt` for up to 4 KB, `GenerateDataKey` (returns a DEK in plaintext and wrapped), and `ReEncrypt` (rewrap under a new key or version without returning the plaintext).
- Policies per key: which identities may use which operations, with conditions on the encryption context.
- Secrets: `PutSecret`, `GetSecret` (by version or label), rotation with a function per secret type.
- Audit events for every call.

**Non-functional:**
- **Availability:** higher than the services that depend on it; if decrypt is down, so is everything that reads encrypted data. Target 99.99% or better per region.
- **Latency:** a few milliseconds in region at p99 (section 4).
- **Durability of keys:** losing a KEK loses every piece of data under it; keys are replicated, backed up (wrapped by HSM-held keys) and never deleted without a waiting period.
- **Security:** keys never leave HSMs in plaintext; operators can't read keys; every use is authorised and logged; nonces never repeat.
- **Throughput:** tens of thousands of calls a second per region, thanks to envelope encryption and caching.

**Out of scope:** TLS certificate issuance as a full PKI (a separate certificate authority service), end-to-end encryption between users, and hardware design.

## 4. Step 2: estimates
> **In one line:** caching turns 2 million operations a second into about 10,000 KMS calls; key storage is tiny; the audit log is not.
>
> **Picture:** the vault guard's arithmetic: how many visits, how big the logbook, how often a key must be changed.

```java
public class KmsEstimates {                                                     // every input is an assumption written here
    public static void main(String[] args) {
        double ops = 2_000_000, encShare = 0.5, instances = 50_000, ttl = 300, missRate = 0.01, hsmOps = 10_000;
        System.out.println("-- Load: 2,000,000 encrypt/decrypt operations a second at peak across the company, half each; 50,000 service instances --");
        System.out.printf("calling the KMS for every operation: %,.0f calls/s -> %,.0f HSMs at %,.0f operations/s each%n", ops, Math.ceil(ops / hsmOps), hsmOps);
        double enc = instances / ttl, dec = ops * (1 - encShare) * missRate, calls = enc + dec;
        System.out.printf("envelope encryption with cached data keys: encrypt %,.0f calls/s (one new key per instance per %.0f s)%n", enc, ttl);
        System.out.printf("  + decrypt %,.0f calls/s (%.0f%% of %,.0f decrypts miss the cache of unwrapped keys) = %,.0f calls/s -> %,.0f HSMs, %,.0fx fewer calls%n",
                dec, missRate * 100, ops * (1 - encShare), calls, Math.ceil(calls / hsmOps), ops / calls);

        System.out.println("-- Storage --");
        double keys = 2_000_000, meta = 1024, versions = 10, verBytes = 64;
        System.out.printf("%,.0f customer keys x (%,.0f B metadata + %.0f versions x %.0f B wrapped key material) = %.2f GB: small enough to replicate everywhere%n",
                keys, meta, versions, verBytes, keys * (meta + versions * verBytes) / 1e9);
        double audit = 1024;
        System.out.printf("audit log, %.0f B per call: %,.0f GB a day with caching, %,.0f GB a day without; a year with caching %,.0f TB%n",
                audit, calls * 86_400 * audit / 1e9, ops * 86_400 * audit / 1e9, calls * 86_400 * 365 * audit / 1e12);

        System.out.println("-- How many messages one AES-GCM key may encrypt with random 96-bit nonces --");
        double n = Math.pow(2, 32);
        System.out.printf("2^32 = %,.0f messages: P(any two nonces equal) about n^2 / 2^97 = %.1e%n", n, n * n / Math.pow(2, 97));
        System.out.printf("one KEK wrapping every new data key, %,.0f wraps/s (unwraps decrypt and use no nonce): 2^32 reached in %.0f days%n", enc, n / enc / 86_400);
        System.out.printf("a data key cached for 5 min by an instance doing 20 encryptions/s: %,.0f messages, %.1e of the budget%n", 20 * ttl, 20 * ttl / n);

        System.out.println("-- Latency --");
        double local = 0.004, inRegion = 3, crossRegion = 70;
        System.out.printf("AES-GCM of 4 KiB locally: about %.3f ms (assumption; section 9 measures it); a KMS call in region about %.0f ms, cross-region about %.0f ms%n", local, inRegion, crossRegion);
        System.out.printf("with a 99%% cache hit rate, the average added by the KMS is %.2f ms in region and %.2f ms cross-region%n", 0.01 * inRegion, 0.01 * crossRegion);
    }
}
```

Real output (JDK 21):

```text
-- Load: 2,000,000 encrypt/decrypt operations a second at peak across the company, half each; 50,000 service instances --
calling the KMS for every operation: 2,000,000 calls/s -> 200 HSMs at 10,000 operations/s each
envelope encryption with cached data keys: encrypt 167 calls/s (one new key per instance per 300 s)
  + decrypt 10,000 calls/s (1% of 1,000,000 decrypts miss the cache of unwrapped keys) = 10,167 calls/s -> 2 HSMs, 197x fewer calls
-- Storage --
2,000,000 customer keys x (1,024 B metadata + 10 versions x 64 B wrapped key material) = 3.33 GB: small enough to replicate everywhere
audit log, 1024 B per call: 899 GB a day with caching, 176,947 GB a day without; a year with caching 328 TB
-- How many messages one AES-GCM key may encrypt with random 96-bit nonces --
2^32 = 4,294,967,296 messages: P(any two nonces equal) about n^2 / 2^97 = 1.2e-10
one KEK wrapping every new data key, 167 wraps/s (unwraps decrypt and use no nonce): 2^32 reached in 298 days
a data key cached for 5 min by an instance doing 20 encryptions/s: 6,000 messages, 1.4e-06 of the budget
-- Latency --
AES-GCM of 4 KiB locally: about 0.004 ms (assumption; section 9 measures it); a KMS call in region about 3 ms, cross-region about 70 ms
with a 99% cache hit rate, the average added by the KMS is 0.03 ms in region and 0.70 ms cross-region
```

What the numbers say:
- **Envelope encryption plus caching is what makes a KMS possible.** Calling it for every operation would need 200 HSMs (at an assumed 10,000 operations a second each); with data keys cached by the services, 10,167 calls a second need 2 plus spares, 197 times fewer calls.
- **Key storage is tiny** (3.33 GB for 2 million keys with 10 versions): replicate it fully to every region and keep it in memory. **The audit log is big:** 899 GB a day even with caching, 328 TB a year, so it goes to cheap append-only storage with integrity checks.
- **AES-GCM keys have a use limit.** With random 96-bit nonces, 2^32 encryptions per key keep the chance of a repeated nonce around 10^-10 (NIST's limit, as I know it). One KEK wrapping every new data key at 167 a second reaches that in 298 days: use a KEK per tenant or per use, rotate, or derive a fresh key per wrap (AWS KMS derives keys this way, as I know it). A data key cached for 5 minutes uses 1.4 millionths of its budget.
- **The cache hides the KMS's latency:** at 99% hits, an in-region KMS adds 0.03 ms on average, and even a cross-region one adds 0.7 ms; without the cache every request would pay the full call.

## 5. Step 3: the API
> **In one line:** a handful of key operations, all authenticated, all logged, none returning a KEK.
>
> **Picture:** the forms at the vault counter.

```text
POST /v1/keys                         { "alias": "billing-db", "usage": "ENCRYPT_DECRYPT", "policy": {...} } -> { "key_id": "k_7f3", "version": 1 }
POST /v1/keys/k_7f3:generateDataKey   { "context": { "tenant": "acme", "table": "invoices" }, "bytes": 32 }
  -> { "plaintext": "<32 bytes, base64>", "wrapped": "<60 bytes: version, nonce, ciphertext, tag>", "key_version": 3 }
POST /v1/keys/k_7f3:decrypt           { "wrapped": "...", "context": { "tenant": "acme", "table": "invoices" } } -> { "plaintext": "..." }
POST /v1/keys/k_7f3:reEncrypt         { "wrapped": "...", "context": {...}, "to_key": "k_7f3" }   -> rewrapped under the newest version
POST /v1/keys/k_7f3:rotate            -> { "version": 4 }
POST /v1/keys/k_7f3:disable           POST /v1/keys/k_7f3:scheduleDeletion { "days": 30 }
GET  /v1/secrets/db-password?label=current    PUT /v1/secrets/db-password { "value": "...", "label": "pending" }
```

- **The wrapped blob names its key version**, so decrypt doesn't need to be told and old versions keep working after a rotation.
- **The context isn't secret but is required:** a policy can say "only the billing service, and only for tenant=acme", and the audit log can say which tenant's data was decrypted.
- **No operation returns a KEK.** Exporting keys, where allowed at all, is a separate, heavily controlled operation.
- **Idempotency isn't needed for decrypt; for `generateDataKey` a retry just produces another key**, which is harmless.

## 6. Step 4: the data model
> **In one line:** key metadata and wrapped key material in a small replicated store, secrets the same way, and an append-only audit log.
>
> **Picture:** the vault's register of boxes, the sealed envelopes of spare keys, and the visitor book.

| Store | Key | Contents | Where |
|---|---|---|---|
| Key metadata | key_id | owner, alias, state (enabled, disabled, pending deletion), policy, rotation schedule, current version | a strongly consistent replicated store (Raft, as in Day 38), cached in every KMS node |
| Key material | (key_id, version) | the KEK's bytes, wrapped by a key held only in the HSMs (a domain key) | same store; plaintext exists only inside HSMs |
| Secrets | (name, version) | value encrypted with a DEK wrapped by the secret's KEK; labels pointing at versions | same store, or an object store for large values |
| Audit log | (time, request id) | caller, key, operation, context, result | an append-only log, hash-chained, shipped to separate storage |
| Service side, per object | object id | ciphertext, wrapped DEK, key id and version | next to the data (database row, object header) |

## 7. Step 5: the high-level design
> **In one line:** stateless front ends that authenticate and authorise, a pool of HSMs that do the cryptography, a replicated key store, and client libraries that do envelope encryption and caching.
>
> **Picture:** the counter staff check your ID and form, the back room with the safes does the work, and you leave with a sealed envelope.

```text
service ── client library (envelope encryption, DEK cache, retries) ──► KMS front end (authn, policy, rate limits, audit)
                                                                              │
                                                    key metadata cache ◄──────┤──────► HSM pool (wrap, unwrap, generate)
                                                    (replicated store)        │
                                                                              └──────► audit log (append-only)
```

- **Front ends** authenticate the caller (mutual TLS or a signed request), evaluate the key's policy against the identity and the context, enforce per-caller quotas, write the audit record, and forward the operation.
- **HSMs** load KEKs wrapped by their domain key, and perform wrap, unwrap and generate inside the hardware. They are the capacity limit, which is why the estimates count their calls.
- **The client library** does the heavy lifting: it asks for a DEK, encrypts locally with AES-GCM, stores the wrapped DEK, caches DEKs with a TTL and a use limit, and caches unwrapped DEKs for reads. Getting this library right is most of the design.
- **Per region:** each region has its own KMS with its own HSMs; keys can be regional (data stays in the region) or replicated multi-region keys for data that moves (as AWS KMS offers, as I know it).

## 8. Deep dive: envelope encryption with real AES-GCM
> **In one line:** encrypt a 1 MiB object under a fresh data key, wrap the data key, then try to break it, rotate it and shred it.
>
> **Picture:** a letter in a locked box (the data and its DEK), and the box key in a sealed envelope that only the vault can open (the wrapped DEK).

```java
import javax.crypto.*;
import javax.crypto.spec.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;

public class Envelope {                                                         // envelope encryption with the JDK's AES-GCM: a key-encryption key (KEK) wraps a data key (DEK) per object
    static final SecureRandom RND = new SecureRandom();
    static final byte[] B(String s) { return s.getBytes(StandardCharsets.UTF_8); }

    static SecretKey newKey() throws Exception { KeyGenerator g = KeyGenerator.getInstance("AES"); g.init(256); return g.generateKey(); }
    static byte[] seal(SecretKey k, byte[] plain, byte[] aad) throws Exception { // output: 12-byte nonce || ciphertext || 16-byte tag
        byte[] nonce = new byte[12]; RND.nextBytes(nonce);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, k, new GCMParameterSpec(128, nonce)); c.updateAAD(aad);
        byte[] ct = c.doFinal(plain), out = new byte[12 + ct.length];
        System.arraycopy(nonce, 0, out, 0, 12); System.arraycopy(ct, 0, out, 12, ct.length); return out;
    }
    static byte[] open(SecretKey k, byte[] box, byte[] aad) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.DECRYPT_MODE, k, new GCMParameterSpec(128, box, 0, 12)); c.updateAAD(aad);
        return c.doFinal(box, 12, box.length - 12);
    }
    static String tryOpen(SecretKey k, byte[] box, byte[] aad) {
        try { open(k, box, aad); return "decrypted"; } catch (Exception e) { return "refused (" + e.getClass().getSimpleName() + ")"; }
    }

    public static void main(String[] args) throws Exception {
        System.out.println("A. Envelope encryption of a 1 MiB object");
        SecretKey kek = newKey();                                               // in a real KMS this key never leaves the HSM
        byte[] obj = new byte[1 << 20]; new Random(58).nextBytes(obj);
        byte[] ctx = B("tenant=acme;bucket=invoices;object=o1");               // the encryption context, bound in as additional authenticated data
        SecretKey dek = newKey();
        byte[] data = seal(dek, obj, ctx), wrapped = seal(kek, dek.getEncoded(), ctx);
        System.out.println("  stored: ciphertext " + data.length + " bytes (object + 12 nonce + 16 tag), wrapped data key " + wrapped.length + " bytes (32 + 12 + 16)");
        System.out.println("  bytes the KMS had to see: " + dek.getEncoded().length + " (the data key), not " + obj.length);
        SecretKey back = new SecretKeySpec(open(kek, wrapped, ctx), "AES");
        System.out.println("  unwrap, then decrypt: same bytes " + Arrays.equals(open(back, data, ctx), obj));

        System.out.println();
        System.out.println("B. What GCM refuses");
        System.out.println("  unwrap with context tenant=evil:     " + tryOpen(kek, wrapped, B("tenant=evil;bucket=invoices;object=o1")));
        byte[] flipped = data.clone(); flipped[5000] ^= 1;
        System.out.println("  one bit flipped in the ciphertext:   " + tryOpen(back, flipped, ctx));
        System.out.println("  the last byte cut off:               " + tryOpen(back, Arrays.copyOf(data, data.length - 1), ctx));
        System.out.println("  unwrap with a different KEK:         " + tryOpen(newKey(), wrapped, ctx));
        System.out.println("  the correct key and context:         " + tryOpen(back, data, ctx));

        System.out.println();
        System.out.println("C. Rotating the KEK: 10,000 objects of 4 KiB under KEK v1, then rotate to v2");
        SecretKey v1 = kek, v2 = newKey(); int N = 10_000;
        byte[][] blobs = new byte[N][], keys = new byte[N][]; int[] ver = new int[N]; byte[][] ctxs = new byte[N][];
        for (int i = 0; i < N; i++) {
            byte[] p = new byte[4096]; RND.nextBytes(p); ctxs[i] = B("object=" + i);
            SecretKey d = newKey(); blobs[i] = seal(d, p, ctxs[i]); keys[i] = seal(v1, d.getEncoded(), ctxs[i]); ver[i] = 1;
        }
        long rewrapBytes = 0, dataBytes = 0;
        for (int i = 0; i < N; i++) { byte[] d = open(v1, keys[i], ctxs[i]); keys[i] = seal(v2, d, ctxs[i]); ver[i] = 2; rewrapBytes += d.length; dataBytes += blobs[i].length; }
        int readable = 0;
        for (int i = 0; i < N; i++) { SecretKey d = new SecretKeySpec(open(ver[i] == 2 ? v2 : v1, keys[i], ctxs[i]), "AES"); open(d, blobs[i], ctxs[i]); readable++; }
        System.out.printf("  rewrapped %,d data keys: the KMS processed %,d bytes; the %,d bytes of data were not touched%n", N, rewrapBytes, dataBytes);
        System.out.printf("  readable after rotation: %,d of %,d; any still under v1: %s%n", readable, N, Arrays.stream(ver).anyMatch(v -> v == 1));
        System.out.println("  object 0's wrapped key opened with v1 after the rewrap: " + tryOpen(v1, keys[0], ctxs[0]));

        System.out.println();
        System.out.println("D. Crypto-shredding: delete one tenant's key and its data is gone, wherever copies are");
        SecretKey tenantKey = newKey(); byte[] tctx = B("tenant=beta");
        byte[] backup = seal(tenantKey, B("beta's customer list"), tctx);        // imagine this copied into 3 backups and a replica
        System.out.println("  with the key: " + new String(open(tenantKey, backup, tctx), StandardCharsets.UTF_8));
        tenantKey = null;                                                       // the KMS deletes the key (after a waiting period)
        System.out.println("  after deleting the key: the backup is " + backup.length + " bytes of ciphertext; a newly generated key: " + tryOpen(newKey(), backup, tctx));

        System.out.println();
        System.out.println("E. Reusing a GCM nonce");
        SecretKey k = newKey(); byte[] nonce = new byte[12];
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, k, new GCMParameterSpec(128, nonce));
        try { c.init(Cipher.ENCRYPT_MODE, k, new GCMParameterSpec(128, nonce)); System.out.println("  same Cipher, same key and nonce: accepted"); }
        catch (Exception e) { System.out.println("  same Cipher object, same key and nonce: " + e.getClass().getSimpleName() + ": " + e.getMessage()); }
        byte[] m1 = B("PAY 100 TO ALICE  "), m2 = B("PAY 999 TO MALLORY");
        Cipher c1 = Cipher.getInstance("AES/GCM/NoPadding"); c1.init(Cipher.ENCRYPT_MODE, k, new GCMParameterSpec(128, nonce));
        Cipher c2 = Cipher.getInstance("AES/GCM/NoPadding"); c2.init(Cipher.ENCRYPT_MODE, k, new GCMParameterSpec(128, nonce));
        byte[] e1 = c1.doFinal(m1), e2 = c2.doFinal(m2), rec = new byte[m2.length];
        for (int i = 0; i < m2.length; i++) rec[i] = (byte) (e1[i] ^ e2[i] ^ m1[i]);   // knowing one plaintext reveals the other
        System.out.println("  two new Cipher objects, same key and nonce: both accepted; ciphertext1 XOR ciphertext2 XOR plaintext1 = \"" + new String(rec, StandardCharsets.UTF_8) + "\"");
    }
}
```

Real output (JDK 21):

```text
A. Envelope encryption of a 1 MiB object
  stored: ciphertext 1048604 bytes (object + 12 nonce + 16 tag), wrapped data key 60 bytes (32 + 12 + 16)
  bytes the KMS had to see: 32 (the data key), not 1048576
  unwrap, then decrypt: same bytes true

B. What GCM refuses
  unwrap with context tenant=evil:     refused (AEADBadTagException)
  one bit flipped in the ciphertext:   refused (AEADBadTagException)
  the last byte cut off:               refused (AEADBadTagException)
  unwrap with a different KEK:         refused (AEADBadTagException)
  the correct key and context:         decrypted

C. Rotating the KEK: 10,000 objects of 4 KiB under KEK v1, then rotate to v2
  rewrapped 10,000 data keys: the KMS processed 320,000 bytes; the 41,240,000 bytes of data were not touched
  readable after rotation: 10,000 of 10,000; any still under v1: false
  object 0's wrapped key opened with v1 after the rewrap: refused (AEADBadTagException)

D. Crypto-shredding: delete one tenant's key and its data is gone, wherever copies are
  with the key: beta's customer list
  after deleting the key: the backup is 48 bytes of ciphertext; a newly generated key: refused (AEADBadTagException)

E. Reusing a GCM nonce
  same Cipher object, same key and nonce: InvalidAlgorithmParameterException: Cannot reuse iv for GCM encryption
  two new Cipher objects, same key and nonce: both accepted; ciphertext1 XOR ciphertext2 XOR plaintext1 = "PAY 999 TO MALLORY"
```

**What it shows:**
- **A. The KMS sees 32 bytes, not the object:** the 1 MiB object grew by 28 bytes (a 12-byte nonce and a 16-byte tag), and the wrapped data key is 60 bytes. Large data never travels to the KMS, which is why its load is tiny compared with the data.
- **B. GCM refuses anything not exactly right:** another tenant's context, a flipped bit, a missing byte and the wrong KEK all failed with `AEADBadTagException`. The context check is what stops a confused or malicious service from decrypting another tenant's data key with a valid key; it costs nothing, because the context is just AAD.
- **C. Rotation is a rewrap, not a re-encryption:** moving 10,000 objects to KEK v2 meant 320,000 bytes through the KMS (32 per key) instead of 41,240,000 bytes of data, and every object still decrypted. After the rewrap, the old KEK no longer opened the new wrapped keys. In practice old versions are kept, so data not yet rewrapped still opens; rewrapping happens lazily, on access, or in a background sweep. Rewrapping doesn't help if a **data key** leaked: then the data itself must be re-encrypted.
- **D. Deleting the key deletes the data,** including every backup and replica that only holds ciphertext. That's how "delete this customer from all backups" is done: one key per tenant, and deletion of that key after a waiting period (so a mistake can be undone).
- **E. Never reuse a nonce:** the JDK refused to reuse one on the same `Cipher` object, but two fresh `Cipher` objects accepted the same key and nonce, and the second message came back from the first. GCM with a repeated nonce also leaks its authentication key, so forgeries become possible, as I know it. Random 12-byte nonces with a per-key use limit (section 4), or a counter per key that is never reset, avoid it.

## 9. Deep dive: caching data keys
> **In one line:** how long a service keeps a data key decides KMS load, what happens in an outage, and how quickly disabling a key takes effect.
>
> **Picture:** a cleaner who keeps a copy of the office key in their pocket: fewer trips to the front desk, but a lost or revoked key keeps working until the copy is handed back.

Each of 200 instances encrypts about 20 times a second; on each encryption it uses its cached data key, or asks the KMS for a new one if the key is too old or too used. All instances start at t = 0, as after a deploy.

```java
import java.util.*;

public class KeyCache {                                                         // a seeded simulation: 200 instances encrypting, each caching its data key
    static final int INST = 200, SECS = 3600; static final double RATE = 20;   // 20 encryptions a second per instance, for an hour

    // ttl in s (0 = no cache), jitter as a fraction of ttl, maxUses (0 = no limit); mode 0 = normal, 1 = KMS down 2500..2680 s, 2 = key disabled at 1950 s
    static String sim(double ttl, double jitter, int maxUses, double staleMax, int mode) {
        Random r = new Random(5858);
        int[] perSec = new int[SECS]; long calls = 0, reqs = 0, failed = 0, maxPerKey = 0, inOutage = 0; double lastOldUse = 0;
        for (int i = 0; i < INST; i++) {
            double t = r.nextDouble() / RATE, expiry = -1, born = -1; long uses = 0;
            while (t < SECS) {
                reqs++; if (t >= 2500 && t < 2680) inOutage++;
                boolean need = ttl == 0 || t >= expiry || (maxUses > 0 && uses >= maxUses);
                if (need) {
                    boolean kmsOk = !(mode == 1 && t >= 2500 && t < 2680) && !(mode == 2 && t >= 1950);
                    if (kmsOk) {
                        calls++; perSec[(int) t]++; uses = 0; born = t;
                        expiry = t + ttl * (1 + jitter * (2 * r.nextDouble() - 1));
                    } else if (mode == 1 && born >= 0 && t - born < staleMax) {   // unreachable, not refused: keep the old key for a while
                    } else { failed++; expiry = -1; t += -Math.log(1 - r.nextDouble()) / RATE; continue; }
                }
                uses++; maxPerKey = Math.max(maxPerKey, uses);
                if (mode == 2 && t >= 1950 && born < 1950) lastOldUse = Math.max(lastOldUse, t - 1950);
                t += -Math.log(1 - r.nextDouble()) / RATE;
            }
        }
        int peak = Arrays.stream(perSec).max().getAsInt(), later = Arrays.stream(perSec, 300, SECS).max().getAsInt();
        if (mode == 0) return String.format("calls %,10d  avg %,7.1f/s  peak %,5d/s  after 5 min %,5d/s  most messages per key %,7d", calls, calls / (double) SECS, peak, later, maxPerKey);
        if (mode == 1) return String.format("failed: %,7d of the %,d requests in those 3 minutes (%.1f%%)", failed, inOutage, 100.0 * failed / inOutage);
        return lastOldUse >= SECS - 1950 - 1 ? "still encrypting with a key issued before the disable at the end of the hour (more than " + String.format("%,d", SECS - 1950 - 1) + " s)"
             : String.format("still encrypting with a key issued before the disable for %,.0f s after it", lastOldUse);
    }

    public static void main(String[] args) {
        System.out.printf("%d instances x %.0f encryptions/s for 1 hour = about %,.0f requests; all instances start at t = 0 (a deploy)%n%n", INST, RATE, INST * RATE * SECS);
        Object[][] S = {{"no cache", 0.0, 0.0, 0}, {"TTL 5 min", 300.0, 0.0, 0}, {"TTL 5 min ± 20%", 300.0, 0.2, 0},
                        {"TTL 5 min ± 20%, max 1,000 uses", 300.0, 0.2, 1000}, {"TTL 1 h ± 20%", 3600.0, 0.2, 0},
                        {"TTL 5 min ± 20%, stale up to 30 min", 300.0, 0.2, 0, 1800.0}};
        for (int mode = 0; mode < 3; mode++) {
            System.out.println(new String[]{"Normal hour:", "KMS unavailable for 3 minutes, from 41:40 to 44:40:", "KEK disabled at 32:30 (new data keys refused from then on):"}[mode]);
            for (Object[] s : S) System.out.printf("  %-37s %s%n", s[0], sim((double) s[1], (double) s[2], (int) s[3], s.length > 4 ? (double) s[4] : 0, mode));
            System.out.println();
        }
    }
}
```

Real output (JDK 21):

```text
200 instances x 20 encryptions/s for 1 hour = about 14,400,000 requests; all instances start at t = 0 (a deploy)

Normal hour:
  no cache                              calls 14,394,230  avg 3,998.4/s  peak 4,247/s  after 5 min 4,247/s  most messages per key       1
  TTL 5 min                             calls      2,400  avg     0.7/s  peak   200/s  after 5 min   200/s  most messages per key   6,246
  TTL 5 min ± 20%                       calls      2,508  avg     0.7/s  peak   200/s  after 5 min     6/s  most messages per key   7,364
  TTL 5 min ± 20%, max 1,000 uses       calls     14,502  avg     4.0/s  peak   200/s  after 5 min    27/s  most messages per key   1,000
  TTL 1 h ± 20%                         calls        293  avg     0.1/s  peak   200/s  after 5 min     2/s  most messages per key  72,614
  TTL 5 min ± 20%, stale up to 30 min   calls      2,508  avg     0.7/s  peak   200/s  after 5 min     6/s  most messages per key   7,364

KMS unavailable for 3 minutes, from 41:40 to 44:40:
  no cache                              failed: 718,301 of the 718,301 requests in those 3 minutes (100.0%)
  TTL 5 min                             failed:       0 of the 720,584 requests in those 3 minutes (0.0%)
  TTL 5 min ± 20%                       failed: 178,589 of the 720,541 requests in those 3 minutes (24.8%)
  TTL 5 min ± 20%, max 1,000 uses       failed: 624,048 of the 721,373 requests in those 3 minutes (86.5%)
  TTL 1 h ± 20%                         failed:       0 of the 720,774 requests in those 3 minutes (0.0%)
  TTL 5 min ± 20%, stale up to 30 min   failed:       0 of the 720,541 requests in those 3 minutes (0.0%)

KEK disabled at 32:30 (new data keys refused from then on):
  no cache                              still encrypting with a key issued before the disable for 0 s after it
  TTL 5 min                             still encrypting with a key issued before the disable for 151 s after it
  TTL 5 min ± 20%                       still encrypting with a key issued before the disable for 339 s after it
  TTL 5 min ± 20%, max 1,000 uses       still encrypting with a key issued before the disable for 51 s after it
  TTL 1 h ± 20%                         still encrypting with a key issued before the disable at the end of the hour (more than 1,649 s)
  TTL 5 min ± 20%, stale up to 30 min   still encrypting with a key issued before the disable for 339 s after it
```

**What it shows:**
- **Load:** a cache cut KMS calls from 14,394,230 to 2,400–2,508 an hour. Without jitter, every instance renewed in the same second every 5 minutes (a peak of 200 calls a second, all hour); with ± 20% the peak after the deploy burst was 6 a second. That's backend Day 61's herd again, now against a KMS with a quota.
- **A use limit costs availability:** limiting each key to 1,000 messages (about 50 s at this rate) means about 6 times more calls (14,502 against 2,508), and in the outage 86.5% of requests failed, because keys ran out every minute. Use limits matter for nonce budgets at huge volumes (section 4), not at 20 messages a second.
- **A cache rides out an outage only until its keys expire:** with ± 20% jitter, 24.8% of the requests during a 3-minute outage failed. The 0.0% for an exact 5-minute TTL is luck: every key was renewed at 40:00 and lasted until 45:00, just past the end of the outage; by the same reasoning (not run), an outage from 44:00 to 47:00 would have met the renewal at 45:00, and from then on most requests would have failed until the KMS came back. A 1-hour TTL failed none, but see the next point.
- **Keep the key while the KMS is unreachable:** "stale up to 30 min" (use the expired key if the KMS can't be reached, for at most 30 minutes after it was issued) failed 0 requests with the same 5-minute load. It must apply only to *unreachable*, never to *refused*: in the disable run it changed nothing (339 s, the same as the TTL alone). Real code should also back off rather than call the KMS on every request during an outage; the simulation doesn't count those attempts.
- **Disabling a key isn't instant:** instances kept encrypting with keys issued before the disable for 151 s (exact TTL), 339 s (± 20%), 51 s (use limit) and the rest of the hour (1-hour TTL). Whatever the cache TTL is, that's the longest a revocation can take; state it in the key's documentation, and keep TTLs to minutes for keys you might need to disable in an incident.

## 10. Deep dive: what a KMS call costs (timed)
> **In one line:** decrypt 4,000 objects through a real loopback HTTP "KMS", once per object, with a cache of unwrapped keys, and with keys already in memory.
>
> **Picture:** walking to the vault for every letter, keeping the box keys you've already fetched, or having them all in your desk drawer.

The KMS is the JDK's `HttpServer` on 127.0.0.1; it really unwraps each data key with AES-GCM, after sleeping 2 ms to stand in for the HSM and the network. The client uses `HttpClient` from 8 threads. The cache maps each wrapped key to a future, so 8 threads missing on the same key at once still make one call.

```java
import com.sun.net.httpserver.*;
import javax.crypto.*;
import javax.crypto.spec.*;
import java.net.*;
import java.net.http.*;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public class KmsCost {                                                          // timed: decrypt 4,000 objects with a real loopback "KMS", with and without a cache of unwrapped keys
    static final SecureRandom RND = new SecureRandom();
    static byte[] seal(SecretKey k, byte[] p, byte[] aad) throws Exception {
        byte[] n = new byte[12]; RND.nextBytes(n); Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, k, new GCMParameterSpec(128, n)); c.updateAAD(aad); byte[] ct = c.doFinal(p), o = new byte[12 + ct.length];
        System.arraycopy(n, 0, o, 0, 12); System.arraycopy(ct, 0, o, 12, ct.length); return o;
    }
    static byte[] open(SecretKey k, byte[] b, byte[] aad) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.DECRYPT_MODE, k, new GCMParameterSpec(128, b, 0, 12)); c.updateAAD(aad);
        return c.doFinal(b, 12, b.length - 12);
    }
    static SecretKey key() throws Exception { KeyGenerator g = KeyGenerator.getInstance("AES"); g.init(256); return g.generateKey(); }

    public static void main(String[] args) throws Exception {
        if (System.getProperty("sun.net.httpserver.nodelay") == null) System.setProperty("sun.net.httpserver.nodelay", "true");   // see "Things I changed"
        SecretKey kek = key(); byte[] aad = "app=billing".getBytes();
        AtomicInteger kmsCalls = new AtomicInteger();
        HttpServer srv = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 64);
        srv.createContext("/decrypt", ex -> {                                   // the "KMS": unwrap the data key with the KEK it never shares
            try {
                byte[] wrapped = ex.getRequestBody().readAllBytes(); kmsCalls.incrementAndGet();
                Thread.sleep(2);                                                // stands in for the HSM and the network (an assumption, not measured)
                byte[] dek = open(kek, wrapped, aad); ex.sendResponseHeaders(200, dek.length); ex.getResponseBody().write(dek);
            } catch (Exception e) { ex.sendResponseHeaders(400, -1); }
            ex.close();
        });
        srv.setExecutor(Executors.newFixedThreadPool(16)); srv.start();
        URI uri = URI.create("http://127.0.0.1:" + srv.getAddress().getPort() + "/decrypt");
        HttpClient http = HttpClient.newBuilder().executor(Executors.newFixedThreadPool(8)).build();

        int OBJ = 4000, KEYS = 200; byte[][] blob = new byte[OBJ][], wrappedOf = new byte[OBJ][];
        SecretKey[] deks = new SecretKey[KEYS]; byte[][] wrappedKeys = new byte[KEYS][];
        for (int k = 0; k < KEYS; k++) { deks[k] = key(); wrappedKeys[k] = seal(kek, deks[k].getEncoded(), aad); }
        Random r = new Random(58);
        for (int i = 0; i < OBJ; i++) { int k = r.nextInt(KEYS); byte[] p = new byte[4096]; r.nextBytes(p); blob[i] = seal(deks[k], p, aad); wrappedOf[i] = wrappedKeys[k]; }

        System.out.printf("%,d objects of 4 KiB, under %d data keys; 8 client threads; the KMS adds a 2 ms sleep per call; server TCP_NODELAY %s%n%n", OBJ, KEYS, System.getProperty("sun.net.httpserver.nodelay"));
        System.out.printf("%-34s %10s %9s %10s %10s%n", "", "KMS calls", "total ms", "p50 ms", "p99 ms");
        for (int mode = 0; mode < 4; mode++) {                                  // mode 0 is a warm-up of mode 1 and isn't printed
            kmsCalls.set(0); ConcurrentHashMap<String, CompletableFuture<SecretKey>> cache = new ConcurrentHashMap<>();
            ExecutorService pool = Executors.newFixedThreadPool(8); long[] lat = new long[OBJ]; final int m = mode;
            long t0 = System.nanoTime(); List<Future<?>> fs = new ArrayList<>();
            for (int i = 0; i < OBJ; i++) { final int j = i; fs.add(pool.submit(() -> {
                long s = System.nanoTime();
                try {
                    SecretKey dek;
                    if (m == 3) dek = findLocal(deks, wrappedKeys, wrappedOf[j]);
                    else if (m == 2) dek = cache.computeIfAbsent(Base64.getEncoder().encodeToString(wrappedOf[j]),
                                     w -> CompletableFuture.supplyAsync(() -> call(http, uri, wrappedOf[j]))).join();   // one call per key, even when 8 threads miss at once
                    else dek = call(http, uri, wrappedOf[j]);
                    open(dek, blob[j], aad);
                } catch (Exception e) { throw new RuntimeException(e); }
                lat[j] = System.nanoTime() - s; return null; })); }
            for (Future<?> f : fs) f.get();
            long total = (System.nanoTime() - t0) / 1_000_000; pool.shutdown();
            Arrays.sort(lat);
            if (mode == 0) continue;
            String name = new String[]{"", "KMS call for every object", "cache of unwrapped keys", "keys already in memory (AES only)"}[mode];
            System.out.printf("%-34s %,10d %9d %10.3f %10.3f%n", name, kmsCalls.get(), total, lat[OBJ / 2] / 1e6, lat[OBJ * 99 / 100] / 1e6);
        }
        srv.stop(0); System.exit(0);
    }
    static SecretKey call(HttpClient http, URI uri, byte[] wrapped) {
        try {
            HttpResponse<byte[]> res = http.send(HttpRequest.newBuilder(uri).POST(HttpRequest.BodyPublishers.ofByteArray(wrapped)).build(), HttpResponse.BodyHandlers.ofByteArray());
            return new SecretKeySpec(res.body(), "AES");
        } catch (Exception e) { throw new RuntimeException(e); }
    }
    static SecretKey findLocal(SecretKey[] deks, byte[][] wrappedKeys, byte[] w) {
        for (int k = 0; k < wrappedKeys.length; k++) if (wrappedKeys[k] == w) return deks[k];
        throw new IllegalStateException();
    }
}
```

Real output (JDK 21):

```text
4,000 objects of 4 KiB, under 200 data keys; 8 client threads; the KMS adds a 2 ms sleep per call; server TCP_NODELAY true

                                    KMS calls  total ms     p50 ms     p99 ms
KMS call for every object               4,000      1281      2.461      4.324
cache of unwrapped keys                   200        94      0.007      3.002
keys already in memory (AES only)           0        23      0.005      0.147
```

**What it shows (ranges over 7 runs):**
- **A call per object:** 4,000 calls, 1,266–1,291 ms in all, a median of 2.4–2.5 ms and a p99 of 3.5–5.8 ms per object. Almost all of it is the call; with 8 threads, about 8 calls are in flight at once.
- **A cache of unwrapped keys:** exactly 200 calls (one per data key), 85–104 ms in all; the median object took a few microseconds, and the p99 (2.7–3.6 ms) comes from the first read of each key (200 of the 4,000 reads, 5%).
- **AES-GCM alone:** 4,000 decryptions of 4 KiB in 16–28 ms in all, a p99 of 0.029–0.147 ms. Local cryptography wasn't the bottleneck here; KMS calls were.
- **The transport matters as much as the KMS:** without TCP_NODELAY the same calls took about 44 ms each (see "Things I changed"). A KMS client should keep connections alive, disable Nagle's algorithm, and set a timeout.

## 11. Rotation, deletion and access control
> **In one line:** rotate by adding versions, delete only after a wait, and let policies check both the caller and the context.
>
> **Picture:** changing the vault's locks without locking out the people who still have old keys.

- **Automatic rotation:** a new KEK version every year (or 90 days); new wraps use it, old versions stay for decryption. Nothing is re-encrypted, and that's fine as long as the old KEK hasn't leaked. Rewrap stored DEKs lazily (on read) or in a sweep if you want to retire old versions.
- **Compromise is different:** if a KEK leaked, rotate, rewrap everything, then disable the old version; if a DEK leaked, re-encrypt that data.
- **Deletion:** disable first (reversible), schedule deletion with a waiting period of days, alert on any attempted use during the wait (it means something still needs the key), then destroy the material in the HSMs and backups.
- **Policies:** per key, "which identities, which operations, which context". Separate who may *administer* a key (rotate, change the policy) from who may *use* it, so an administrator can't decrypt data and a service can't change its own permissions.
- **Grants for short delegation:** let a storage service use a key on a tenant's behalf for one operation, without a permanent policy change (AWS KMS has grants, as I know it).
- **Multi-tenant isolation:** a KEK per tenant (for crypto-shredding and per-tenant audit), or one KEK with the tenant in the context and a policy condition on it.

## 12. The secrets manager on top
> **In one line:** a secret is a small value encrypted with the KMS, stored with versions and labels, and rotated so that nothing breaks while old and new values overlap.
>
> **Picture:** a lock with two keyholes during a change of locks: the old key keeps working until everyone has the new one.

- **Storage:** each secret version is encrypted with a DEK wrapped by the secret's KEK; labels (current, pending, previous) point at versions.
- **Reading:** services fetch by label and cache for a few minutes; on an authentication failure they refetch once, because a rotation may just have happened.
- **Rotation with two credentials** (for a database password): create the new password as "pending", set it in the database alongside the old one (a second user, or a database that accepts both), test it, move "current" to it, keep the old one as "previous" until every cache has expired, then remove it. Changing the only password in place breaks every instance until it refetches.
- **Dynamic secrets:** instead of a shared password, issue short-lived credentials per service instance (Vault's database engine does this, as I know it), so a leak expires on its own and the audit log names the instance.
- **Never in code or images:** secrets come from the manager at start-up or through a mounted file the platform refreshes, and never appear in logs (redact at the logging layer).

## 13. Failures
> **In one line:** the KMS failing must not take everything down, and nothing failing may leak a key.
>
> **Picture:** a vault that keeps working through a power cut and never leaves the door open while it does.

- **KMS unavailable in a region:** cached data keys keep encryption and decryption going ("stale if unreachable", section 9); new objects with no cached key wait or fail. Decrypt of rarely read data fails; that's why the KMS needs higher availability than its callers, several zones, and HSMs in each.
- **HSM failure:** other HSMs in the pool hold the same keys (loaded from the wrapped key store); capacity drops, not correctness.
- **Key store partition:** reads of key metadata come from each node's cache; writes (rotate, disable) need a quorum and wait.
- **A key deleted by mistake:** the waiting period and alerts on use exist for this; after it, the data is gone by design.
- **Audit log unavailable:** fail closed for administrative operations; for data operations, buffer locally and ship later rather than stop the company, a policy decision to make explicitly.
- **Clock or nonce trouble:** random nonces from a strong generator; never counters that reset on restart.
- **Throttling:** a deploy or cache flush that makes every instance fetch keys at once; jitter TTLs and rate-limit per caller.

## 14. Java built-ins used today, explained
> **In one line:** every JDK class used in today's programs.
>
> **Picture:** the labels on the vault's tools.

- `KeyGenerator.getInstance("AES")`, `init(256)`, `generateKey()`: a random 256-bit AES key. `SecretKeySpec(bytes, "AES")`: a key from raw bytes (an unwrapped DEK).
- `Cipher.getInstance("AES/GCM/NoPadding")`, `init(mode, key, new GCMParameterSpec(128, nonce))`, `updateAAD`, `doFinal`: AES-GCM with a 128-bit tag; `doFinal` on decrypt throws `AEADBadTagException` if anything doesn't match.
- `SecureRandom.nextBytes`: random nonces.
- `com.sun.net.httpserver.HttpServer`: the JDK's small HTTP server, used as the KMS; `sun.net.httpserver.nodelay` turns on TCP_NODELAY for its sockets.
- `java.net.http.HttpClient`, `HttpRequest`, `BodyPublishers.ofByteArray`, `BodyHandlers.ofByteArray`: the client.
- `ConcurrentHashMap.computeIfAbsent` with a `CompletableFuture`: a cache where concurrent misses for the same key share one call.
- `Base64`: to use a wrapped key's bytes as a map key; `Arrays.equals`, `Arrays.sort`.
- `Random(seed)`: the seeded simulation and test data (never for keys or nonces).

## 15. Common mistakes
> **In one line:** the KMS mistakes that reach production.
>
> **Picture:** the vault's incident book.

- Sending large data to the KMS instead of using envelope encryption (it hits size limits and quotas).
- No encryption context, so any service with decrypt rights can open any tenant's data key, and the audit log can't say whose data was read.
- Storing the plaintext data key next to the data, or logging it.
- Reusing nonces: a fixed IV, a counter that resets, or `Random` instead of `SecureRandom`.
- One KEK for everything, used billions of times, with no rotation and no way to delete one tenant.
- Caches with identical TTLs that hit the KMS together, or a 24-hour TTL that makes "disable the key" meaningless.
- No plan for a KMS outage, so a regional KMS blip takes down every service.
- Rotating a secret in place, so every instance fails until it refetches.
- Deleting keys immediately, without a waiting period.
- Administrators who can also use keys, so one compromised account can read everything.

## 16. Every-corner checklist
> **In one line:** what to check before calling the design done.
>
> **Picture:** the vault inspector's clipboard.

- Envelope encryption everywhere; the KMS sees only keys and small values.
- Encryption context on every operation, checked by policy and logged.
- Key hierarchy: HSM domain key → KEKs (per tenant or per use) → DEKs.
- Nonce budget per key computed; random nonces from `SecureRandom`.
- Rotation: versions, lazy or swept rewrap, a separate procedure for compromise.
- Deletion: disable, wait, alert on use, destroy; crypto-shredding for tenant deletion.
- Client cache: TTL with jitter, use limit only if needed, stale if unreachable, never if refused; revocation time documented.
- Availability: several zones and HSMs per region; quotas per caller; transport tuned (keep-alive, no Nagle, timeouts).
- Policies: use and administration separated; grants for delegation.
- Audit: every call, append-only, hash-chained, retained.
- Secrets: versions and labels, two-credential rotation, short client caches, refetch on authentication failure.

## 17. Interview questions with answers
> **In one line:** short answers, with today's numbers.
>
> **Picture:** flash cards.

1. **What is envelope encryption and why use it?** Encrypt data with a data key locally, wrap the data key with a KEK in the KMS; the KMS saw 32 bytes for a 1 MiB object, and calls fell 197-fold in the estimate.
2. **How do you rotate a key without re-encrypting everything?** Add a KEK version and rewrap data keys: 320,000 bytes through the KMS for 10,000 objects instead of 41 MB of data.
3. **What does the encryption context do?** It's AAD: decrypting with the wrong tenant failed, policies can test it, and the log records it.
4. **How do you delete a customer's data from all backups?** Encrypt it under a per-tenant key and delete that key after a waiting period (crypto-shredding).
5. **What if the KMS is down?** Cached data keys keep services working; with "stale if unreachable", a 3-minute outage failed 0 requests against 24.8% with a plain TTL.
6. **How quickly does disabling a key take effect?** After the longest client cache TTL: up to 339 s with 5 minutes ± 20% here.
7. **Why can't a GCM key encrypt forever?** Random 96-bit nonces collide after about 2^32 uses with non-negligible probability; a KEK wrapping 167 keys a second gets there in 298 days.
8. **What happens if a nonce repeats?** The XOR of the two plaintexts leaks: one known message gave back the other, and the authentication key can be recovered too.
9. **How do you rotate a database password safely?** Two valid credentials during the change: pending, test, promote, keep previous until caches expire.
10. **Where does the KMS's capacity limit come from?** The HSMs; that's why envelope encryption and caching are part of the design, not an optimisation.

## 18. Scenario-based questions
> **In one line:** short production stories; say what you would check first.
>
> **Picture:** the security on-call channel.

1. **"Every 5 minutes the KMS throttles us for a second."** All instances renew data keys together; add jitter to the cache TTL.
2. **"A KMS blip of 2 minutes took down checkout."** Data keys weren't cached, or the cache had no "stale if unreachable"; also check per-call timeouts.
3. **"We disabled a compromised key, but writes with it continued for an hour."** The client cache TTL was an hour; shorten it, and add a push "flush key" signal.
4. **"Calls to our internal KMS take 40 ms though the server says 2 ms."** Nagle and delayed ACKs, or a new TLS connection per call; enable TCP_NODELAY and keep connections alive.
5. **"An auditor asks who decrypted tenant X's records last month."** Only answerable if the context included the tenant and every decrypt was logged with it.
6. **"After the password rotation, half the pods failed to connect for 10 minutes."** The password was changed in place; use two-credential rotation and refetch on authentication failure.

## 19. Practice tasks and quick revision
> **In one line:** the practice set has estimates, model answers and six coding problems on keys, caches, rotation and secrets; the revision list is six lines.
>
> **Picture:** a cue card to read on the way to the interview.

Practice: [day-58-practice-problems.md](day-58-practice-problems.md).

Quick revision:
- Envelope encryption: DEK per object, KEK in the HSM, the KMS sees only keys.
- GCM with the context as AAD; never reuse a nonce; budget 2^32 per key.
- Rotate by versions and rewrap; re-encrypt only if a data key leaked.
- Delete keys after a wait; one key per tenant for crypto-shredding.
- Cache data keys with jittered TTLs, stale if unreachable, never if refused.
- Secrets: versions, labels, two-credential rotation.
