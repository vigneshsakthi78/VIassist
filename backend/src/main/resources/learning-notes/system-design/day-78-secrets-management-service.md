# System Design Day 78: A Secrets Management Service (the system that keeps passwords, API keys, certificates and encryption keys out of code and config: an encrypted store under a master key that is itself split into shares, envelope encryption for application data, short-lived credentials issued on demand with leases, access policies by workload identity, and an audit log of every read; 3,333 reads a second during a full redeploy; 3 of 5 shares rebuilding the master key while 2 left every one of 257 possible secrets equally likely; a data-key cache that cut KMS calls from 1,000,000 to 122,205; a password rotation that broke 61,596 logins done at once and none done with two users; and leases where a 30-minute outage expired 2,172 of 10,000 one-hour credentials and no 24-hour ones)

**Goal:**
- Design the secrets service of a company with 200,000 pods: **storing and reading secrets** safely, **encrypting application data** without sending it to a key service, **issuing short-lived credentials**, **rotating** without downtime, deciding **who may read what**, and **auditing** it all.
- Know the trade-offs: one master key vs split shares, a KMS call per record vs cached data keys, long vs short credential lifetimes against outages, single vs dual credentials when rotating, and an agent beside each pod vs direct calls.
- Ready for: "Design a secrets manager like Vault / AWS Secrets Manager", "How do you rotate a database password without downtime?", "What is envelope encryption?", "How do services authenticate to the secrets store?", "What happens when the secrets service is down?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. No real secrets service, KMS, HSM or database was involved: fleet sizes, request rates and lifetimes are assumptions fed to arithmetic or to a seeded simulation, while the cryptography (AES-GCM, AES key wrap, Shamir's scheme) is real and run by the JDK. What I say about Vault, cloud KMS products, HSMs and standards is as I know them.
- `SecEstimates` and `SecSim` print the same output every run: the same md5 on 6 runs (`127a46df` and `2019635a`), and the pasted outputs are a 7th. `SecSim` uses fresh random keys and IVs on each run, but prints only counts and sizes, which don't depend on them.
- `SecBench` times the local cryptography; its times are ranges over 7 runs (6 before the build plus the one pasted).
- **The simulation (`SecSim`):**
  - **Shamir:** a random 126-bit secret split 3 of 5 over the integers mod 2^127 − 1, rebuilt from every subset of 3 and of 2. Then, over the integers mod 257, every one of the 257³ polynomials of degree 2 is checked against 2 and then 3 shares of one polynomial.
  - **Envelope encryption:** 10,000 random 1,024-byte records, each under its own AES-256 data key, encrypted with AES-GCM and the key wrapped with an AES-256 master key (`AESWrap`, the RFC 3394 key wrap as I know it); 1,000 records with one bit flipped in the ciphertext and in the wrapped key; a new master key by rewrapping. Then 1,000,000 messages under 2,000 data keys, chosen with probability proportional to 1 / rank (assumed), read through an LRU cache of unwrapped keys of 0 to 2,000.
  - **Rotation:** 200 instances, each re-reading the password from the store every 300 s at its own random phase and opening 2 connections a second for an hour; the rotation is at 30 minutes. A login fails when the instance's copy of the password isn't one the database accepts.
  - **Leases:** 100,000 pods started over 60 s, each holding a 1-hour lease renewed either at exactly 2/3 of its life or at a random 50–80%, for 6 hours. Then outages of 10, 30 and 60 minutes, long after start-up, for 10,000 pods with 15-minute, 1-hour and 24-hour leases: a pod's last renewal is placed uniformly over its renewal interval, every renewal inside the outage fails, and the pod loses its credential if the lease ends before the outage does.
- **What I changed after a run:** the first `SecSim` computed each login's outcome twice, through a muddled expression and then a clear one that overwrote it (the output was right); I removed the first. Its outage header said pods retry every 30 s, which the model doesn't use (any retry inside the outage fails, and one right after it succeeds); it now says they retry until the service answers. Neither changed a number.
- **What the runs showed:**
  - **Sizing:** 200,000 pods reading 10 secrets each at start-up are 3,333 reads a second if a redeploy restarts them all in 10 minutes; renewing 2 one-hour credentials per pod is 167 a second; a KMS call per record for 1 billion records a day is 11,574 a second, and a cached data key per pod for 5 minutes cuts that to 667.
  - **Shamir:** 10 of 10 subsets of 3 shares rebuilt the secret and 0 of 10 pairs did; with 2 shares, every one of the 257 possible secrets fitted exactly 1 polynomial, so 2 shares say nothing about the secret.
  - **Envelope:** all 10,000 records decrypted, and all 1,000 flipped bits were rejected, in the ciphertext and in the wrapped key; a new master key meant rewrapping 400,000 bytes of keys instead of re-encrypting 10,400,000 bytes of data. A cache of 1,000 data keys cut unwrap calls from 1,000,000 to 122,205.
  - **Rotation:** changing the password everywhere at once failed 61,596 logins of 1,440,000; re-reading the secret after a failed login cut that to 200; two database users, the new one published 300 s before the old one is dropped, to 0.
  - **Leases:** renewing at exactly 2/3 of the lease kept the start-up burst for good (1,741 renewals in the busiest second in hour 6); jitter cut it to 76. A 30-minute outage expired 2,172 of 10,000 one-hour leases, all 10,000 15-minute ones and no 24-hour ones.
  - **Timed:** encrypting a 1 KB record with AES-GCM took 0.81–0.92 µs and unwrapping a data key 0.64–0.73 µs locally; a KMS call adds a network round trip, which is what the cache saves.
- It builds on Day 77 (authentication and identity), Day 37 (feature flags and remote config), Day 63 (service discovery) and Day 67 (multi-region active-active).

---

## 1. The problem
> **In one line:** every service needs passwords and keys, and they must not sit in code, images or config files where anyone with read access can copy them.
>
> **Picture:** a bank's key room: the keys to every vault hang inside, the room itself opens only with three of the five managers' keys, and a guard writes down every key taken out and by whom.

- **Secrets everywhere:** database passwords, API keys of partners, TLS private keys, signing keys, encryption keys for customer data.
- **Where they leak from, as I know the incident reports:** source repositories, container images, logs and crash dumps, environment variables shown in dashboards, CI output, and laptops.
- **The service's job:** keep them encrypted at rest, hand each one only to the workloads allowed to have it, prefer short-lived secrets that expire on their own, rotate the long-lived ones, and record every access.

## 2. Key definitions
> **In one line:** master key, sealing, shares, data key, envelope encryption, KMS and HSM, lease, dynamic secret, rotation, policy.
>
> **Picture:** the labels on the key room's cabinets.

- **Master key (root key, key-encryption key):** the key that encrypts the store's own keys; whoever has it can read everything.
- **Sealed / unsealed:** a sealed server holds only encrypted data and can't read it; unsealing gives it the master key in memory.
- **Shamir's secret sharing:** splitting a secret into n shares so that any k rebuild it and k − 1 reveal nothing; the secret is f(0) of a random polynomial of degree k − 1, and share i is f(i).
- **Data key (DEK):** a key that encrypts one record or one batch; it is stored next to the data, **wrapped** (encrypted) by a key-encryption key.
- **Envelope encryption:** encrypt the data with a data key, and only the data key with the master key; the key service never sees the data.
- **KMS / HSM:** a key management service (cloud or in-house) that keeps keys and performs wrap, unwrap, sign and decrypt without releasing them; a hardware security module is the tamper-resistant box many KMSs keep their keys in.
- **Lease:** a secret handed out with a lifetime; the holder renews it or loses it.
- **Dynamic secret:** a credential created on request (a database user, a cloud role session) and destroyed when its lease ends.
- **Rotation:** replacing a secret with a new one; **dual credentials** keep the old one valid until every reader has the new one.
- **Policy:** rules of which identities may do what (read, write, list) on which secret paths.

## 3. Step 1: requirements
> **In one line:** store, read, issue, rotate, encrypt, authorise and audit, with reads that never become the outage.
>
> **Picture:** the key room's rule sheet.

- **Functional:**
  - Put, get, list and version secrets by path; read an older version; delete with a recovery window.
  - Issue dynamic credentials (database users, cloud roles, certificates) with leases; renew and revoke them.
  - Encryption as a service: wrap and unwrap data keys, encrypt and decrypt small payloads, sign; keys never leave.
  - Authenticate workloads by their platform identity (Kubernetes service account, cloud instance role, Day 77's tokens) and humans by single sign-on with a second factor.
  - Policies per path and capability; every request audited.
- **Non-functional:**
  - **Availability:** reads must keep working through a failure of one zone; a full outage must not stop running services (section 11).
  - **Latency:** a few milliseconds for a read or an unwrap in the same region.
  - **Security:** encrypted at rest and in transit, no single person able to read the master key, audit that can't be silently edited.
  - **Scale:** 200,000 pods, bursts of thousands of reads a second during deploys.

## 4. Step 2: estimates
> **In one line:** deploys and short leases set the read and renewal rates; cached data keys keep the KMS small.
>
> **Picture:** the key room's busiest morning, worked out on the back of the logbook.

```java
public class SecEstimates {                                                    // back-of-envelope sizing for a secrets service; every input is an assumption written here
    public static void main(String[] a) {
        long services = 5_000, pods = 200_000; int secretsPerPod = 10; double ttl = 3_600, renewAt = 2.0 / 3;
        System.out.printf("fleet: %,d services, %,d pods, %d secrets each (assumed) = %,d secret reads at start-up%n", services, pods, secretsPerPod, pods * secretsPerPod);
        System.out.printf("  a full redeploy that restarts every pod within 10 minutes: %,.0f reads a second%n", pods * secretsPerPod / 600.0);
        double dynamic = pods * 2;
        System.out.printf("  dynamic credentials, 2 per pod (a database and a cloud role), %.0f-minute leases renewed at 2/3 of their life: %,.0f renewals a second%n", ttl / 60, dynamic / (ttl * renewAt));
        System.out.printf("  the same with 15-minute leases: %,.0f renewals a second; with 24-hour leases: %,.0f%n", dynamic / (900 * renewAt), dynamic / (86_400 * renewAt));
        double records = 1e9;
        System.out.printf("%nenvelope encryption: %,.0f records written and read a day = %,.0f a second on average%n", records, records / 86_400);
        System.out.printf("  a call to the KMS for every record (wrap or unwrap a data key): %,.0f KMS calls a second%n", records / 86_400);
        System.out.printf("  one data key per pod, cached for 5 minutes: %,d / 300 s = %,.0f KMS calls a second%n", pods, pods / 300.0);
        double reqs = pods * secretsPerPod / 600.0 + dynamic / (ttl * renewAt) + pods / 300.0; int audit = 600;
        System.out.printf("%naudit log: at about %,.0f requests a second (the redeploy, renewals and data keys together) x %d bytes = %.1f GB an hour while it lasts%n", reqs, audit, reqs * audit * 3_600 / 1e9);
        System.out.printf("  in steady state (renewals and data keys only): %,.0f a second = %.1f GB a day, kept a year: %.1f TB%n", reqs - pods * secretsPerPod / 600.0,
            (reqs - pods * secretsPerPod / 600.0) * audit * 86_400 / 1e9, (reqs - pods * secretsPerPod / 600.0) * audit * 86_400 * 365 / 1e12);
        long secrets = 1_000_000; int versions = 10, size = 2_000;
        System.out.printf("%nstorage: %,d secrets x %d versions x %,d bytes encrypted = %.0f GB; the master key: 32 bytes, never stored in plain form%n", secrets, versions, size, secrets * versions * (double) size / 1e9);
    }
}
```

Real output (JDK 21):

```text
fleet: 5,000 services, 200,000 pods, 10 secrets each (assumed) = 2,000,000 secret reads at start-up
  a full redeploy that restarts every pod within 10 minutes: 3,333 reads a second
  dynamic credentials, 2 per pod (a database and a cloud role), 60-minute leases renewed at 2/3 of their life: 167 renewals a second
  the same with 15-minute leases: 667 renewals a second; with 24-hour leases: 7

envelope encryption: 1,000,000,000 records written and read a day = 11,574 a second on average
  a call to the KMS for every record (wrap or unwrap a data key): 11,574 KMS calls a second
  one data key per pod, cached for 5 minutes: 200,000 / 300 s = 667 KMS calls a second

audit log: at about 4,167 requests a second (the redeploy, renewals and data keys together) x 600 bytes = 9.0 GB an hour while it lasts
  in steady state (renewals and data keys only): 833 a second = 43.2 GB a day, kept a year: 15.8 TB

storage: 1,000,000 secrets x 10 versions x 2,000 bytes encrypted = 20 GB; the master key: 32 bytes, never stored in plain form
```

- **Bursts, not averages:** reads happen at start-up, so a full redeploy (3,333 a second here) is the peak to plan for, and an agent cache on each node, or spreading the rollout, shaves it.
- **Lease length is a load knob:** 15-minute leases are 667 renewals a second against 167 for 1-hour ones and 7 for 24-hour ones.
- **A KMS call per record doesn't scale:** 11,574 calls a second for 1 billion records a day, against 667 with a cached data key per pod; cloud KMSs also have request quotas, as I know them.
- **Audit log:** about 43 GB a day in steady state at 600 bytes an entry, and 9 GB an hour during the redeploy.

## 5. Step 3: the API
> **In one line:** paths for secrets, mounts for engines, and leases for anything that expires.
>
> **Picture:** the key room's request forms.

```text
POST /v1/auth/kubernetes/login      {role, service_account_jwt}  -> {client_token, ttl, policies}
GET  /v1/secret/data/payments/db?version=3                       -> {data, version, created_time}
PUT  /v1/secret/data/payments/db    {data, cas: 3}                -> {version: 4}        (check-and-set: refuse if not version 3)
GET  /v1/database/creds/payments-ro                              -> {username, password, lease_id, lease_duration: 3600}
PUT  /v1/sys/leases/renew           {lease_id, increment}        -> {lease_duration}
PUT  /v1/sys/leases/revoke          {lease_id}
POST /v1/transit/datakey/customer-data                           -> {plaintext_key, wrapped_key, key_version}
POST /v1/transit/unwrap/customer-data {wrapped_key}              -> {plaintext_key}
POST /v1/transit/rotate/customer-data                            -> {latest_version}
PUT  /v1/sys/unseal                 {share}                      -> {sealed, progress: "2 of 3"}
```

- The paths follow Vault's style, as I know it; the shape is what matters: authenticate once for a short-lived token, then read by path.
- **Check-and-set** on writes stops two writers from silently overwriting each other.
- **Plaintext data keys** go back only over TLS to the authorised caller, who uses them in memory and stores only the wrapped form.

## 6. Step 4: the data model
> **In one line:** everything stored is ciphertext; the keys to it are wrapped by keys above them, up to a master key that is never stored in plain form.
>
> **Picture:** locked boxes inside locked boxes, and the outermost key cut into five pieces.

- **`secret_version(path, version, ciphertext, iv, key_id, created_at, created_by, deleted_at)`:** the value encrypted with the store's data key `key_id`.
- **`keyring(key_id, wrapped_key, state active|decrypt_only|destroyed, created_at)`:** the store's own data keys, wrapped by the master key; old ones stay for decryption until everything has been rewritten.
- **`seal_config(threshold k, shares n, master_key_wrapped_by_hsm?)`:** the shares themselves are never stored by the service; they are with people, or the master key is wrapped by an HSM or cloud KMS (auto-unseal).
- **`lease(lease_id, path, issued_at, expires_at, max_expires_at, revoke_action)`:** what to undo when it ends (for example `DROP USER`).
- **`policy(name, rules: [path pattern, capabilities])`** and **`identity(entity, aliases, policies)`**.
- **`audit(time, request_id, identity, path, operation, result, hmac_of_sensitive_fields, prev_hash)`:** sensitive values are written as keyed hashes, never in clear; each entry includes the previous entry's hash, so a deletion or an edit breaks the chain.
- **The storage itself** can be any replicated store (Raft inside the service, or a database): it holds only ciphertext.

## 7. Step 5: the high-level design
> **In one line:** a small cluster that unseals with shares or an HSM, a replicated encrypted store, engines for static secrets, dynamic credentials and encryption, and agents next to the workloads.
>
> **Picture:** the key room, its locked cabinets, the clerk who makes temporary keys, and a runner at every office door.

```text
pod --(service account JWT)--> [node agent: auth, cache, renew, write secrets to a tmpfs file] --mTLS--> [secrets cluster: 3-5 nodes, one leader (Raft)]
                                                                                                    |      |            |
                                                                       [auth methods] [policies] [engines: kv | database | pki | transit]
                                                                                                    |                     |
                                                                    [encrypted replicated store]  [databases, cloud IAM: create/drop users]
                                                                                                    |
                                                                         unseal: k of n shares, or the master key wrapped by an HSM / cloud KMS
                                                                                                    |
                                                                         [audit devices: append-only, hash-chained, shipped off the cluster]
```
- **The agent** authenticates with the pod's platform identity, caches and renews, and hands secrets to the application as a file or an environment, so the application needn't know the API; it also smooths deploy bursts.
- **Engines** keep the core small: the key-value engine for static secrets, database and cloud engines for dynamic ones, a PKI engine for short-lived certificates, and a transit engine for encryption as a service.
- **Reads can go to standbys** (performance standbys or read replicas, as I know Vault's terms); writes and lease bookkeeping go to the leader.

## 8. Deep dive: the master key, sealing and Shamir shares
> **In one line:** split the master key so no single person or disk holds it, and know that fewer than k shares reveal nothing at all.
>
> **Picture:** five managers each holding one piece of the key room's key; any three can open it, and two together learn no more than one.

```java
import java.math.BigInteger; import java.security.*; import java.util.*; import javax.crypto.*; import javax.crypto.spec.*;

public class SecSim {                                                           // a secrets service's mechanisms, run for real or simulated with fixed seeds
    // ---- 1. Shamir's secret sharing over a prime field ----
    static final BigInteger P = BigInteger.ONE.shiftLeft(127).subtract(BigInteger.ONE);   // 2^127 - 1, a prime
    static BigInteger[] share(BigInteger secret, int k, int n, Random r) {        // a random polynomial of degree k - 1 with f(0) = secret; share i is f(i)
        BigInteger[] c = new BigInteger[k]; c[0] = secret; for (int i = 1; i < k; i++) c[i] = new BigInteger(126, r);
        BigInteger[] y = new BigInteger[n + 1];
        for (int x = 1; x <= n; x++) { BigInteger v = BigInteger.ZERO, bx = BigInteger.valueOf(x); for (int i = k - 1; i >= 0; i--) v = v.multiply(bx).add(c[i]).mod(P); y[x] = v; }
        return y;
    }
    static BigInteger at0(int[] xs, BigInteger[] y) {                           // Lagrange interpolation at x = 0
        BigInteger s = BigInteger.ZERO;
        for (int i : xs) {
            BigInteger num = BigInteger.ONE, den = BigInteger.ONE;
            for (int j : xs) if (j != i) { num = num.multiply(BigInteger.valueOf(-j)).mod(P); den = den.multiply(BigInteger.valueOf(i - j)).mod(P); }
            s = s.add(y[i].multiply(num).multiply(den.modInverse(P))).mod(P);
        }
        return s;
    }
    static List<int[]> subsets(int n, int k) { List<int[]> out = new ArrayList<>(); for (int m = 0; m < 1 << n; m++) if (Integer.bitCount(m) == k) { int[] s = new int[k]; int t = 0; for (int i = 0; i < n; i++) if ((m >> i & 1) == 1) s[t++] = i + 1; out.add(s); } return out; }

    // ---- 2. envelope encryption with the JDK's AES-GCM and AES key wrap ----
    static byte[] gcm(int mode, SecretKey k, byte[] iv, byte[] in) throws GeneralSecurityException { Cipher c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(mode, k, new GCMParameterSpec(128, iv)); return c.doFinal(in); }
    static byte[] wrap(SecretKey kek, SecretKey dek) throws GeneralSecurityException { Cipher c = Cipher.getInstance("AESWrap"); c.init(Cipher.WRAP_MODE, kek); return c.wrap(dek); }
    static SecretKey unwrap(SecretKey kek, byte[] w) throws GeneralSecurityException { Cipher c = Cipher.getInstance("AESWrap"); c.init(Cipher.UNWRAP_MODE, kek); return (SecretKey) c.unwrap(w, "AES", Cipher.SECRET_KEY); }

    public static void main(String[] a) throws Exception {
        Random r = new Random(7879);
        System.out.println("1. Shamir's secret sharing, 3 of 5, over the integers mod 2^127 - 1");
        BigInteger secret = new BigInteger(126, r); BigInteger[] y = share(secret, 3, 5, r); int ok3 = 0, ok2 = 0;
        for (int[] s : subsets(5, 3)) if (at0(s, y).equals(secret)) ok3++;
        for (int[] s : subsets(5, 2)) if (at0(s, y).equals(secret)) ok2++;
        System.out.printf("  any 3 of the 5 shares rebuild the secret: %d of %d subsets; any 2 (fitting a line instead): %d of %d%n", ok3, subsets(5, 3).size(), ok2, subsets(5, 2).size());
        int p = 257, s0 = r.nextInt(p), a1 = r.nextInt(p), a2 = r.nextInt(p); int[] fx = new int[6]; for (int x = 1; x <= 5; x++) fx[x] = (s0 + a1 * x + a2 * x * x) % p;
        int[] two = new int[p], three = new int[p];                             // for each candidate secret, how many polynomials agree with the shares seen
        for (int s = 0; s < p; s++) for (int b1 = 0; b1 < p; b1++) for (int b2 = 0; b2 < p; b2++) {
            if ((s + b1 + b2) % p != fx[1] || (s + 2 * b1 + 4 * b2) % p != fx[2]) continue;
            two[s]++; if ((s + 3 * b1 + 9 * b2) % p == fx[3]) three[s]++;
        }
        int mn = Arrays.stream(two).min().getAsInt(), mx = Arrays.stream(two).max().getAsInt(), cand = (int) Arrays.stream(three).filter(v -> v > 0).count();
        System.out.printf("  every polynomial over the integers mod 257 checked (%,d): with 2 shares, each of the 257 possible secrets fits between %d and %d polynomials; with 3 shares, %d secret fits (the true one: %b)%n",
            (long) p * p * p, mn, mx, cand, three[s0] == 1);

        System.out.println("2. Envelope encryption: a data key per record, wrapped by a master key");
        SecureRandom sr = new SecureRandom(); KeyGenerator kg = KeyGenerator.getInstance("AES"); kg.init(256);
        SecretKey kek = kg.generateKey(); int n = 10_000; byte[][] rec = new byte[n][], ct = new byte[n][], iv = new byte[n][], wk = new byte[n][];
        for (int i = 0; i < n; i++) { rec[i] = new byte[1_024]; r.nextBytes(rec[i]); SecretKey dek = kg.generateKey(); iv[i] = new byte[12]; sr.nextBytes(iv[i]); ct[i] = gcm(Cipher.ENCRYPT_MODE, dek, iv[i], rec[i]); wk[i] = wrap(kek, dek); }
        int good = 0; for (int i = 0; i < n; i++) if (Arrays.equals(gcm(Cipher.DECRYPT_MODE, unwrap(kek, wk[i]), iv[i], ct[i]), rec[i])) good++;
        int badCt = 0, badKey = 0;
        for (int i = 0; i < 1_000; i++) {
            byte[] c2 = ct[i].clone(); c2[r.nextInt(c2.length)] ^= 1 << r.nextInt(8);
            try { gcm(Cipher.DECRYPT_MODE, unwrap(kek, wk[i]), iv[i], c2); } catch (AEADBadTagException e) { badCt++; }
            byte[] w2 = wk[i].clone(); w2[r.nextInt(w2.length)] ^= 1 << r.nextInt(8);
            try { unwrap(kek, w2); } catch (InvalidKeyException e) { badKey++; }
        }
        System.out.printf("  %,d records of 1,024 bytes: ciphertext %,d bytes each (16-byte tag), wrapped data key %d bytes; decrypted correctly %,d of %,d%n", n, ct[0].length, wk[0].length, good, n);
        System.out.printf("  one flipped bit: in the ciphertext, rejected %,d of 1,000; in the wrapped key, rejected %,d of 1,000%n", badCt, badKey);
        SecretKey kek2 = kg.generateKey(); for (int i = 0; i < n; i++) wk[i] = wrap(kek2, unwrap(kek, wk[i]));
        good = 0; for (int i = 0; i < n; i++) if (Arrays.equals(gcm(Cipher.DECRYPT_MODE, unwrap(kek2, wk[i]), iv[i], ct[i]), rec[i])) good++;
        int oldWorks = 0; for (int i = 0; i < 100; i++) try { unwrap(kek, wk[i]); oldWorks++; } catch (InvalidKeyException e) { }
        System.out.printf("  master-key rotation by rewrapping: %,d bytes of keys rewrapped instead of %,d bytes of data re-encrypted; decrypted correctly %,d of %,d; the old master key opens %d of 100%n",
            (long) n * wk[0].length, (long) n * ct[0].length, good, n, oldWorks);
        int keys = 2_000, msgs = 1_000_000; double[] cdf = new double[keys]; double h = 0; for (int i = 0; i < keys; i++) { h += 1.0 / (i + 1); cdf[i] = h; }
        int[] pick = new int[msgs]; for (int i = 0; i < msgs; i++) { double u = r.nextDouble() * h; int lo = Arrays.binarySearch(cdf, u); pick[i] = lo >= 0 ? lo : -lo - 1; }
        System.out.printf("  %,d messages under %,d data keys (Zipf-like use), unwrap calls to the KMS by cache size:", msgs, keys);
        for (int cap : new int[] { 0, 10, 100, 1_000, 2_000 }) {
            int miss = 0; LinkedHashMap<Integer, Boolean> lru = new LinkedHashMap<>(16, 0.75f, true) { protected boolean removeEldestEntry(Map.Entry<Integer, Boolean> e) { return size() > cap; } };
            for (int k : pick) if (lru.get(k) == null) { miss++; if (cap > 0) lru.put(k, true); }
            System.out.printf(" %,d -> %,d;", cap, miss);
        }
        System.out.println();

        System.out.println("3. Rotating a static database password used by 200 instances that re-read the secret every 300 s");
        int inst = 200, refresh = 300, T = 3_600, rot = 1_800; int[] phase = new int[inst]; for (int i = 0; i < inst; i++) phase[i] = r.nextInt(refresh);
        String[] names = { "change the database and the store at once", "update the store, change the database 60 s later", "change both at once, re-read the secret after a failed login",
                           "two users: publish the new one, drop the old one 300 s later" };
        for (int v = 0; v < 4; v++) {
            long fail = 0, total = 0;
            for (int i = 0; i < inst; i++) {
                int seen = -1; boolean forced = false;                          // seen: when this instance last read the store
                for (int t = 0; t < T; t++) {
                    if ((t - phase[i]) % refresh == 0 || t == 0) seen = t;
                    for (int c = 0; c < 2; c++) {                               // two new connections a second
                        total++;
                        boolean storeNew = seen >= rot, dbNew = t >= (v == 1 ? rot + 60 : rot);   // the store holds the new password from the rotation on
                        boolean okLogin = v == 3 ? storeNew || t < rot + 300 : storeNew == dbNew;    // two users: the old one works until it is dropped
                        if (!okLogin) { fail++; if (v == 2) seen = t; }
                    }
                }
            }
            System.out.printf("  %-60s failed logins %,6d of %,d%n", names[v] + ":", fail, total);
        }

        System.out.println("4. Leases on dynamic credentials: 100,000 pods started over 60 s, 1-hour leases");
        int pods = 100_000; double ttl = 3_600; int[][] peaks = new int[2][];
        for (int jit = 0; jit < 2; jit++) {
            int[] perSec = new int[6 * 3_600];
            for (int i = 0; i < pods; i++) { double t = r.nextDouble() * 60; while (true) { t += ttl * (jit == 0 ? 2.0 / 3 : 0.5 + 0.3 * r.nextDouble()); if (t >= perSec.length) break; perSec[(int) t]++; } }
            int p1 = 0, p6 = 0; for (int s = 0; s < 3_600 * 2; s++) p1 = Math.max(p1, perSec[s]); for (int s = 5 * 3_600; s < 6 * 3_600; s++) p6 = Math.max(p6, perSec[s]);
            System.out.printf("  renew at %-28s busiest second in hours 1-2: %,5d renewals; in hour 6: %,5d%n", jit == 0 ? "exactly 2/3 of the lease:" : "a random 50-80% of the lease:", p1, p6);
        }
        System.out.println("  an outage of the secrets service (pods renew at a random 50-80% of the lease and retry until it answers): pods whose lease expired before it ended");
        for (double l : new double[] { 900, 3_600, 86_400 }) {
            StringBuilder sb = new StringBuilder();
            for (int d : new int[] { 10, 30, 60 }) {
                int lost = 0; double t0 = 10 * 86_400, t1 = t0 + d * 60;            // long after start-up, so phases are spread
                for (int i = 0; i < 10_000; i++) {
                    double f = 0.5 + 0.3 * r.nextDouble(), issued = t0 - r.nextDouble() * f * l;   // the last renewal, uniform over this pod's renewal interval
                    if (issued + l < t1) lost++;                                     // every renewal attempt inside the outage fails
                }
                sb.append(String.format("%d min: %,6d   ", d, lost));
            }
            System.out.printf("  lease %6s of 10,000 pods: %s%n", l < 3_600 ? "15 min" : l < 86_400 ? "1 h" : "24 h", sb.toString().trim());
        }
    }
}
```

Real output (JDK 21):

```text
1. Shamir's secret sharing, 3 of 5, over the integers mod 2^127 - 1
  any 3 of the 5 shares rebuild the secret: 10 of 10 subsets; any 2 (fitting a line instead): 0 of 10
  every polynomial over the integers mod 257 checked (16,974,593): with 2 shares, each of the 257 possible secrets fits between 1 and 1 polynomials; with 3 shares, 1 secret fits (the true one: true)
2. Envelope encryption: a data key per record, wrapped by a master key
  10,000 records of 1,024 bytes: ciphertext 1,040 bytes each (16-byte tag), wrapped data key 40 bytes; decrypted correctly 10,000 of 10,000
  one flipped bit: in the ciphertext, rejected 1,000 of 1,000; in the wrapped key, rejected 1,000 of 1,000
  master-key rotation by rewrapping: 400,000 bytes of keys rewrapped instead of 10,400,000 bytes of data re-encrypted; decrypted correctly 10,000 of 10,000; the old master key opens 0 of 100
  1,000,000 messages under 2,000 data keys (Zipf-like use), unwrap calls to the KMS by cache size: 0 -> 1,000,000; 10 -> 819,715; 100 -> 494,204; 1,000 -> 122,205; 2,000 -> 2,000;
3. Rotating a static database password used by 200 instances that re-read the secret every 300 s
  change the database and the store at once:                   failed logins 61,596 of 1,440,000
  update the store, change the database 60 s later:            failed logins 42,172 of 1,440,000
  change both at once, re-read the secret after a failed login: failed logins    200 of 1,440,000
  two users: publish the new one, drop the old one 300 s later: failed logins      0 of 1,440,000
4. Leases on dynamic credentials: 100,000 pods started over 60 s, 1-hour leases
  renew at exactly 2/3 of the lease:    busiest second in hours 1-2: 1,741 renewals; in hour 6: 1,741
  renew at a random 50-80% of the lease: busiest second in hours 1-2:   123 renewals; in hour 6:    76
  an outage of the secrets service (pods renew at a random 50-80% of the lease and retry until it answers): pods whose lease expired before it ended
  lease 15 min of 10,000 pods: 10 min:  4,805   30 min: 10,000   60 min: 10,000
  lease    1 h of 10,000 pods: 10 min:      0   30 min:  2,172   60 min: 10,000
  lease   24 h of 10,000 pods: 10 min:      0   30 min:      0   60 min:      0
```

- **k of n works, k − 1 doesn't:** every subset of 3 of the 5 shares rebuilt the 126-bit secret (10 of 10); every pair, interpolated as a line, gave a wrong value (0 of 10).
- **k − 1 shares reveal nothing:** over the integers mod 257, with 2 shares seen, each of the 257 possible secrets fitted exactly 1 polynomial of degree 2, so every secret stayed equally likely. With a third share only the true secret fitted. That is the property that makes Shamir's scheme information-theoretically secure, not merely hard to break.
- **The coefficients must be random:** the simulation uses a seeded `Random` so its runs repeat; a real split needs `SecureRandom`, or the shares can be guessed.
- **Operations:** unsealing needs k people after every restart, which is slow and a single point of human failure, so many teams auto-unseal with an HSM or cloud KMS holding a key that wraps the master key, as I know it. The shares then become **recovery** shares for emergencies.
- **Rekeying:** generate new shares (or a new master key) when a holder leaves; with Shamir, old shares become useless only if the secret or the polynomial changes.

## 9. Deep dive: envelope encryption and data-key caching
> **In one line:** encrypt data locally with a data key, keep only the wrapped key, and cache unwrapped keys briefly so the KMS sees keys, not records.
>
> **Picture:** each letter goes in its own locked box; only the small box keys are sent to the key room to be locked in its safe.

- **Integrity comes with it:** AES-GCM rejected all 1,000 records with a flipped bit, and the key wrap rejected all 1,000 wrapped keys with a flipped bit, so a tampered record fails loudly instead of decrypting to garbage.
- **Size:** a 1,024-byte record became 1,040 bytes (a 16-byte tag; the 12-byte IV is stored too), and each data key 40 bytes wrapped.
- **Rotating the master key is cheap:** rewrapping 10,000 data keys touched 400,000 bytes instead of 10,400,000 bytes of data, and afterwards the old master key opened none of the rewrapped keys. Rotating the data keys themselves means re-encrypting data, which is done lazily on the next write or by a background job.
- **The cache decides the KMS load:** with 1,000,000 messages under 2,000 keys, an LRU of 10 unwrapped keys still made 819,715 unwrap calls, 100 made 494,204, 1,000 made 122,205, and 2,000 (all of them) made 2,000. Bound the cache by time as well as size (for example 5 minutes), so a revoked key stops working soon.
- **Never reuse an IV with the same key in GCM:** as I know it, a repeated IV lets an attacker recover the authentication key and XOR plaintexts; use a random 96-bit IV per message and a fresh data key well before 2³² messages.
- **What the KMS gives you beyond crypto:** the master key never leaves the HSM, every unwrap is authorised and audited, and revoking a caller stops it at the next unwrap.

## 10. Deep dive: rotation without downtime
> **In one line:** never switch a credential in one step while readers cache it; run old and new side by side for at least one cache lifetime.
>
> **Picture:** changing the lock on a door used by 200 people who each check the noticeboard for the new key every five minutes: keep the old lock working until everyone has looked.

- **At once:** changing the database and the store at the same moment failed 61,596 of 1,440,000 logins in the hour, about 150 s of failures per instance on average (half the refresh interval).
- **Store first, database 60 s later** still failed 42,172: instances that picked up the new password early failed until the database changed, and those that hadn't looked yet failed after it.
- **Re-reading after a failure** cut it to 200, one failed login per instance, which is a useful safety net but still visible errors.
- **Two users (A/B):** create user B, publish B's password, wait one refresh interval (300 s), then drop A: 0 failures. The same pattern rotates API keys (two active keys per partner) and signing keys (Day 77: publish early, retire late).
- **Dynamic secrets avoid most of this:** each instance gets its own short-lived user, so rotation is just expiry; revoking one instance's credential doesn't touch the others.
- **Certificates:** short-lived certificates issued by the PKI engine (days or hours, as I know common practice) replace rotation with renewal.

## 11. Deep dive: leases, dynamic credentials and outages
> **In one line:** short leases limit what a leak is worth but turn every outage of the secrets service into an outage of its clients; renew early, with jitter.
>
> **Picture:** day passes that expire at closing time: losing one matters little, but if the pass office closes for long, nobody gets in.

- **Synchronised renewals never spread out:** pods started within 60 s and renewing at exactly 2/3 of a 1-hour lease kept renewing together: the busiest second had 1,741 renewals in the first two hours and still 1,741 in hour 6. Renewing at a random 50–80% cut the busiest second to 123 at first and 76 in hour 6.
- **Outages and lease length:** with renewal at a random 50–80% of the lease, 10,000 pods lost:

  | Lease | 10-minute outage | 30-minute outage | 60-minute outage |
  |---|---|---|---|
  | 15 minutes | 4,805 | 10,000 | 10,000 |
  | 1 hour | 0 | 2,172 | 10,000 |
  | 24 hours | 0 | 0 | 0 |

  A lease survives an outage if the time left at its start is longer than the outage; renewing at 50–80% leaves 20–50% of the lease. A 1-hour lease therefore survives any outage under 12 minutes, and a 24-hour lease any under 4.8 hours.
- **The trade-off:** a stolen 15-minute credential is worth 15 minutes; a stolen 24-hour one a day. Choose the lease from the outage you must survive and the leak you can accept, and make the service itself highly available (section 13) rather than lengthening every lease.
- **On expiry the engine revokes:** the database engine drops the user; a client must reconnect with a new credential, so connection pools must handle a password change.
- **Max TTL:** a lease can be renewed only up to a maximum lifetime, after which the client must ask for a new credential; this bounds how long a leaked-but-renewed credential lives.

## 12. Deep dive: the cost of the cryptography, timed
> **In one line:** the cryptography is microseconds; the network round trip to the key service is what to save.
>
> **Picture:** sealing an envelope takes a second; walking to the key room takes five minutes.

```java
import java.math.BigInteger; import java.security.*; import java.util.*; import javax.crypto.*; import javax.crypto.spec.*;

public class SecBench {                                                         // the local cost of a secrets service's cryptography; times change on every run
    static long sink;
    static double us(int ops, Runnable job) { long[] t = new long[5]; for (int rep = -2; rep < 5; rep++) { long t0 = System.nanoTime(); job.run(); if (rep >= 0) t[rep] = System.nanoTime() - t0; } Arrays.sort(t); return t[2] / 1e3 / ops; }
    interface Job { void run() throws Exception; }
    static Runnable q(Job j) { return () -> { try { j.run(); } catch (Exception e) { throw new RuntimeException(e); } }; }
    public static void main(String[] a) throws Exception {
        KeyGenerator kg = KeyGenerator.getInstance("AES"); kg.init(256); SecretKey kek = kg.generateKey(), dek = kg.generateKey(); SecureRandom sr = new SecureRandom();
        byte[] rec = new byte[1_024]; new Random(1).nextBytes(rec); byte[] iv = new byte[12]; Cipher gcm = Cipher.getInstance("AES/GCM/NoPadding");
        int n = 20_000;
        double enc = us(n, q(() -> { for (int i = 0; i < n; i++) { iv[0] = (byte) i; iv[1] = (byte) (i >> 8); iv[2]++; gcm.init(Cipher.ENCRYPT_MODE, dek, new GCMParameterSpec(128, iv)); sink += gcm.doFinal(rec).length; } }));
        gcm.init(Cipher.ENCRYPT_MODE, dek, new GCMParameterSpec(128, new byte[12])); byte[] ct = gcm.doFinal(rec);
        double dec = us(n, q(() -> { for (int i = 0; i < n; i++) { gcm.init(Cipher.DECRYPT_MODE, dek, new GCMParameterSpec(128, new byte[12])); sink += gcm.doFinal(ct).length; } }));
        Cipher w = Cipher.getInstance("AESWrap"); w.init(Cipher.WRAP_MODE, kek); byte[] wrapped = w.wrap(dek);
        double newKey = us(n, q(() -> { for (int i = 0; i < n; i++) { SecretKey k = kg.generateKey(); w.init(Cipher.WRAP_MODE, kek); sink += w.wrap(k).length; } }));
        Cipher u = Cipher.getInstance("AESWrap");
        double unwrap = us(n, q(() -> { for (int i = 0; i < n; i++) { u.init(Cipher.UNWRAP_MODE, kek); sink += ((SecretKey) u.unwrap(wrapped, "AES", Cipher.SECRET_KEY)).getEncoded().length; } }));
        Mac mac = Mac.getInstance("HmacSHA256"); mac.init(new SecretKeySpec(kek.getEncoded(), "HmacSHA256"));
        double derive = us(n, q(() -> { for (int i = 0; i < n; i++) { mac.update((byte) i); sink += mac.doFinal("record-key".getBytes()).length; } }));
        byte[] b32 = new byte[32]; double rnd = us(n, q(() -> { for (int i = 0; i < n; i++) { sr.nextBytes(b32); sink += b32[0]; } }));
        BigInteger P = BigInteger.ONE.shiftLeft(127).subtract(BigInteger.ONE); Random r = new Random(2); BigInteger[] y = new BigInteger[4]; for (int i = 1; i <= 3; i++) y[i] = new BigInteger(126, r);
        double shamir = us(2_000, q(() -> { for (int k = 0; k < 2_000; k++) { BigInteger s = BigInteger.ZERO; for (int i = 1; i <= 3; i++) { BigInteger num = BigInteger.ONE, den = BigInteger.ONE;
            for (int j = 1; j <= 3; j++) if (j != i) { num = num.multiply(BigInteger.valueOf(-j)).mod(P); den = den.multiply(BigInteger.valueOf(i - j)).mod(P); } s = s.add(y[i].multiply(num).multiply(den.modInverse(P))).mod(P); } sink += s.bitLength(); } }));
        System.out.printf("AES-256-GCM, 1 KB record, key already in memory: encrypt %.2f us, decrypt %.2f us%n", enc, dec);
        System.out.printf("new data key (KeyGenerator) and wrap it with the master key (AESWrap): %.2f us; unwrap a data key: %.2f us%n", newKey, unwrap);
        System.out.printf("derive a per-record key with HMAC-SHA256: %.2f us; 32 random bytes from SecureRandom: %.2f us%n", derive, rnd);
        System.out.printf("rebuild a 3-of-5 Shamir secret mod 2^127 - 1 (BigInteger): %.2f us%n", shamir);
        if (sink == 42) System.out.println();
    }
}
```

Real output (JDK 21):

```text
AES-256-GCM, 1 KB record, key already in memory: encrypt 0.81 us, decrypt 0.54 us
new data key (KeyGenerator) and wrap it with the master key (AESWrap): 0.96 us; unwrap a data key: 0.66 us
derive a per-record key with HMAC-SHA256: 0.27 us; 32 random bytes from SecureRandom: 0.29 us
rebuild a 3-of-5 Shamir secret mod 2^127 - 1 (BigInteger): 8.83 us
```

- **Over 7 runs, one thread, keys already in memory:**

  | Operation | µs per operation |
  |---|---|
  | AES-256-GCM encrypt, 1 KB | 0.81–0.92 |
  | AES-256-GCM decrypt, 1 KB | 0.46–0.54 |
  | new data key and wrap it | 0.95–1.06 |
  | unwrap a data key | 0.64–0.73 |
  | derive a key with HMAC-SHA256 | 0.26–0.31 |
  | 32 bytes from `SecureRandom` | 0.28–0.32 |
  | rebuild a 3-of-5 Shamir secret | 5.99–9.27 |

- **What a KMS call costs instead:** the same unwrap plus a network round trip, authentication and an audit write; I didn't measure one, but a round trip in a region is usually around a millisecond or more, as I know it, so a remote unwrap is roughly a thousand times the local one. That is why section 9's cache matters.
- **Shamir is not on the hot path:** 5.99–9.27 µs to rebuild, done once per unseal.
- **One machine's numbers:** these come from one 8-CPU box with AES instructions used by the JDK (as I know HotSpot's intrinsics); a different CPU gives different numbers.

## 13. Access, multi-region, scaling and failures
> **In one line:** authenticate workloads by platform identity, authorise by path, replicate reads widely and writes carefully, and plan for the service being down.
>
> **Picture:** the key room's guest list, its branch offices, and its emergency plan.

- **Workload identity, not shared passwords:** a pod proves who it is with its Kubernetes service account token or cloud instance identity, which the service checks with the platform (the "secret zero" problem: the first credential is the platform's, not one you deliver).
- **Policies:** least privilege per service (`payments` reads `secret/payments/*`), deny rules for sensitive paths, and humans through single sign-on with a second factor and short tokens (Day 77).
- **Multi-region:** replicate secrets to every region for reads (an outage of one region mustn't stop others), but keep lease and dynamic-credential bookkeeping local to the region that issued them; cross-region replication of writes is asynchronous, as I know the common products, so a just-written secret may take moments to appear elsewhere.
- **Scaling:** standbys for reads, agents caching on nodes, and separate clusters per environment (production never shares a cluster or keys with staging).
- **Failures:**
  - **The cluster is down:** running pods keep their cached secrets and leases until they expire (section 11); new pods can't start. Agents should serve cached static secrets and alert.
  - **The HSM or KMS for auto-unseal is down:** running nodes keep working; a restarted node stays sealed until it returns, so don't restart all nodes during such an outage.
  - **A leaked secret:** revoke its leases or rotate it (section 10), and use the audit log to see who read it.
  - **Lost shares:** with fewer than k shares and no recovery key, the data is gone by design; keep shares with different people in different places.

## 14. Java built-ins used today, explained
> **In one line:** AES-GCM, key wrap, key generation, HMAC, secure randomness and big-integer arithmetic.
>
> **Picture:** the tools on the key room's bench.

- **`Cipher.getInstance("AES/GCM/NoPadding")` with `GCMParameterSpec(128, iv)`:** authenticated encryption; `doFinal` appends the 16-byte tag on encryption and throws `AEADBadTagException` on decryption if anything changed.
- **`Cipher.getInstance("AESWrap")` with `WRAP_MODE` / `UNWRAP_MODE`:** wraps a key with another key; tampering throws `InvalidKeyException` on unwrap (as the run showed).
- **`KeyGenerator.getInstance("AES")`, `init(256)`:** a random AES key.
- **`Mac.getInstance("HmacSHA256")`:** keyed hashing, for deriving keys and for the audit log's hashes of sensitive fields.
- **`SecureRandom`:** IVs, keys and Shamir coefficients in real use; `java.util.Random` is predictable.
- **`BigInteger.mod`, `modInverse`:** the field arithmetic of Shamir's scheme.

## 15. Common mistakes
> **In one line:** each of these appeared in today's runs or follows from them.
>
> **Picture:** the key room's incident book.

1. **Secrets in environment variables, images or repositories:** they end up in dumps, logs and copies.
2. **One person or one file holding the master key:** split it, or keep it in an HSM.
3. **Calling the KMS for every record:** 11,574 calls a second instead of 667 here.
4. **A data-key cache without a time limit:** revocation never takes effect.
5. **Reusing a GCM IV with the same key.**
6. **Rotating a password in one step while readers cache it:** 61,596 failed logins in the run.
7. **Renewing leases at a fixed fraction:** the start-up burst never spreads (1,741 a second in hour 6).
8. **Choosing very short leases without making the service highly available:** a 30-minute outage expired every 15-minute credential.
9. **Shamir coefficients from a predictable random generator.**
10. **Writing secret values to the audit log in clear.**

## 16. Every-corner checklist
> **In one line:** tick each before calling the design done.
>
> **Picture:** the key room's inspection form.

- [ ] Master key split (k of n) or held by an HSM, with recovery shares stored apart.
- [ ] Everything at rest is ciphertext; data keys wrapped; IVs never repeated.
- [ ] Workload identity for authentication; least-privilege path policies.
- [ ] Dynamic credentials where possible; leases with jittered renewal and a max TTL.
- [ ] Rotation with two valid credentials for at least one reader refresh interval.
- [ ] Data-key cache bounded by size and time.
- [ ] Agents cache secrets so running services survive an outage.
- [ ] Audit log hash-chained, shipped off the cluster, with sensitive fields hashed.
- [ ] Separate clusters per environment; reads replicated per region.

## 17. Interview questions with answers
> **In one line:** short answers you can say aloud.
>
> **Picture:** the key room's FAQ.

1. **What is envelope encryption and why use it?** Encrypt data with a local data key and only the data key with the master key in the KMS; the KMS never sees data, calls drop to one per key, and rotating the master key means rewrapping small keys.
2. **How does unsealing with Shamir shares work?** The master key is f(0) of a random polynomial of degree k − 1; holders of k shares interpolate it; fewer than k learn nothing.
3. **How do you rotate a database password without downtime?** Two users: create the new one, publish it, wait one reader refresh interval, drop the old; or use dynamic per-instance credentials.
4. **How does a service authenticate to the secrets store?** With its platform identity (Kubernetes service account, cloud role), exchanged for a short-lived token with policies attached.
5. **What happens when the secrets service is down?** Running services keep cached secrets and leases until they expire; new ones can't start; leases longer than the outage you must survive, and agents with caches, keep it from cascading.
6. **Short or long leases?** Short limits the value of a leak; long survives outages and costs fewer renewals (667 against 167 a second for 15 minutes against 1 hour here).
7. **How do you keep the audit log trustworthy?** Append-only, each entry hashed with the previous one, shipped off the cluster, with secret values written as keyed hashes.
8. **Why not just encrypt the config file?** The key to it then needs a home too; the service moves that problem to an HSM or split shares, adds identity, policy and audit, and makes secrets short-lived.

## 18. Scenario-based questions
> **In one line:** symptoms and where to look.
>
> **Picture:** the incident log.

1. **"Every deploy, the secrets cluster's CPU spikes and some pods time out at start-up."** All pods read at once; node agents with caches, a slower rollout, or read standbys.
2. **"Database connection errors for about five minutes after every password rotation."** One-step rotation against cached readers; switch to two users, or re-read on auth failure.
3. **"Once an hour, renewals spike to thousands a second."** Renewal at a fixed fraction after a synchronised start; add jitter.
4. **"After a 20-minute secrets outage, half the fleet lost database access."** Leases too short for the outage; lengthen the lease or the time left at renewal, and make the cluster highly available.
5. **"Our KMS bill and throttling errors grew with traffic."** A KMS call per record; cache data keys per pod for a few minutes.
6. **"A cluster restart left the service sealed for hours."** Manual Shamir unseal with key holders asleep; auto-unseal with an HSM or KMS, keep shares for recovery.

## 19. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.
>
> **Picture:** the key room's training day and pocket card.

- **Practice:** [Day 78 practice problems](day-78-practice-problems.md): estimates (A1–A3), design questions with model answers (B1–B3), and 6 Java problems (rebuilding a Shamir secret mod a prime, a data-key cache with a time limit, a password rotation checked against cached readers, leases through an outage, path policies with deny, and a hash-chained audit log).
- **Quick revision:**
  - Master key: k of n shares or an HSM; k − 1 shares reveal nothing.
  - Envelope: data keys local, wrapped by the master key; cache them, bounded by time.
  - Rotation: two valid credentials for one refresh interval.
  - Leases: jittered renewal; lease longer than the outage you must survive.
  - Identity by platform, policy by path, audit chained and off-cluster.
