# Dev Essentials Day 12: gRPC and Protocol Buffers (the .proto schema, the wire format byte by byte, varints, zigzag, tags and wire types, defaults and presence, schema evolution, HTTP/2 underneath, the four kinds of call, status codes, deadlines, metadata, streaming, load balancing, and gRPC in Spring Boot)

**Goal:**
- Understand **Protocol Buffers (protobuf)**: a schema language (`.proto`) plus a compact binary format, and **gRPC**: a way to call a method on another server as if it were local, sending protobuf messages over HTTP/2.
- Read protobuf bytes by hand: **varints**, **zigzag**, **field tags** = `(field number << 3) | wire type`, length-delimited fields, fixed-width numbers, packed lists, maps and `oneof`.
- Know what is **not** sent (proto3 defaults), what `optional` changes, and which schema changes are safe (add a field) and which break old clients (renumber, change a type).
- Use gRPC well: the four kinds of call, **status codes**, **deadlines**, metadata, cancellation, retries, load balancing behind Kubernetes, and when to choose REST instead.
- Ready for: "gRPC vs REST?", "Why is protobuf smaller than JSON?", "What is a varint?", "Why sint32?", "Can I rename a field? Change its number?", "What happens when a client sends a field the server doesn't know?", "What is a deadline?", "Why does gRPC load balancing break on Kubernetes?", "Unary vs streaming?".

**How this relates to the others:** [Day 2](day-02-kubernetes-for-spring-boot-apps.md) covers Kubernetes Services (Section 8 explains why gRPC needs more than a plain Service); [Day 13](INDEX.md) is GraphQL, the other popular API style; [Day 20](INDEX.md) goes deeper into HTTP/2 and TLS; the [backend track](../backend/INDEX.md) covers REST design.

**How this was verified, honestly:**
- **Real libraries in a throwaway virtual environment** (`/tmp/d12venv`, deleted afterwards): **protobuf 7.36.2** for Python (the `upb` C backend), **grpcio 1.86.0**, **grpcio-tools** (its bundled **protoc 35.1** compiled `dms.proto` and ran `--decode_raw`), and **hpack 4.2.0** to decode HTTP/2 headers.
- `protolab.py` serialises Doc messages with the real library and prints the bytes: same output on 6 runs (md5 `6732f667`); the pasted output is a 7th run.
- `grpclab.py` runs a **real gRPC server and client on localhost** with a small proxy in the middle that copies every byte, so the HTTP/2 frames of one call are decoded from the wire, not described from memory. Same output on 6 runs (md5 `55cb22de`; the proxy's port and the `grpc-timeout` value are masked because they change each run).
- `ProtoLab` is one Java file with **no libraries** that encodes and decodes the wire format by hand. Same output on 6 runs (md5 `54659628`); the pasted output is a 7th run.
- **Independent check** (`xcheck.py`, seed 2212): **3,000 random messages** encoded by Java vs the **real protobuf library**: **0 differ**; 3,000 scrambled byte strings (random field order, unknown fields, unpacked lists) decoded by Java vs the real library's parser: **0 differ**. A test of the test spoils 30 answers per check and it counts exactly **30** and **30**.
- **Not run on the box, from memory:** everything about **gRPC in Java** (grpc-java, the Maven plugin, Spring Boot starters), Kubernetes load balancing, service meshes, retry policies, gRPC-Web and transcoding, and the HTTP mapping of status codes. Those parts are labelled.
- **What I changed after a run, disclosed:**
  - **The first `xcheck.py` run had 286 of 3,000 encodings differ.** All were maps: my Java sorted map keys like `TreeMap` (UTF-16 order), but the real library's "deterministic" mode wrote them in another order. I probed it (`protolab.py` Section 7): UTF-8 bytes compared unsigned, and when one key is a prefix of the other, the **longer key comes first** (`"aa"` before `"a"`, `"a"` before `""`). I changed the Java encoder to that order; then 0 differed. The lesson (Section 6) explains why this matters: "deterministic" is not "canonical".
  - `protolab.py`'s JSON line differed between runs (map keys came out in a different order each run); I added `sort_keys=True` and say so in the code.
  - In `ProtoLab`'s decoding demo, two hand-typed hex strings had typos (a missing data byte, two extra bytes); I fixed them before any check; the error cases shown are the ones I meant.
  - I masked the proxy port and `grpc-timeout` in `grpclab.py` so 6 runs could match, and added the status-code list after the first draft.

---

## 1. Words you need today
> **In one line:** protobuf is the **envelope format** (how a message becomes bytes); gRPC is the **postal service** (how those bytes reach a method on another server and an answer comes back).
>
> **Picture:** a ship's cargo manifest in a fixed form: every box has a numbered slot ("slot 1 = id, slot 2 = name"), so both ports read it the same way without writing the labels each time.

- **RPC (remote procedure call):** calling a function that runs on another machine as if it were local.
- **gRPC:** an RPC framework started at Google (open source since 2015, from memory). Calls go over **HTTP/2**; messages are usually **protobuf**.
- **Protocol Buffers / protobuf:** a language-neutral way to describe data (a `.proto` file) plus a binary encoding. **proto3:** the current syntax version (`syntax = "proto3";`). **Editions** (`edition = "2023";`) are the newer replacement for `syntax`, from memory, not run here.
- **Message:** a record type (like a Java class with fields). **Field number:** the small integer after `=` (`int32 id = 1;`); **it, not the name, is what goes on the wire.**
- **Service / rpc:** a group of remote methods in the `.proto` file; **stub:** the generated client class you call; **servicer / service implementation:** the generated base class you extend on the server.
- **protoc:** the protobuf compiler; it turns `.proto` into Java, Python, Go... classes.
- **Wire format:** the exact bytes. **Wire type:** a 3-bit code for how a field's value is laid out: `0` VARINT, `1` I64 (8 fixed bytes), `2` LEN (length then bytes), `5` I32 (4 fixed bytes); `3` and `4` are old "groups", not used in proto3.
- **Tag (key):** `(field number << 3) | wire type`, written as a varint before every field.
- **Varint:** a variable-length integer: 7 bits per byte, low bits first, the top bit of each byte says "more bytes follow". Small numbers take 1 byte.
- **Zigzag:** a mapping 0, −1, 1, −2, 2 → 0, 1, 2, 3, 4 so small negative numbers are small varints (`sint32`, `sint64`).
- **Little-endian:** the lowest byte first (protobuf's fixed-width numbers). **Big-endian:** the highest byte first (gRPC's 4-byte length prefix and HTTP/2's frame header).
- **Packed:** a repeated number field written as one LEN field holding all the values back to back (the proto3 default).
- **Presence:** whether you can tell "set to 0" from "not set". **Implicit presence:** plain proto3 scalars (0 is never sent). **Explicit presence:** `optional` fields, messages, `oneof` members (`HasField` works).
- **Unknown field:** a field number the reader's schema doesn't have; it is skipped by its wire type and (in most libraries) kept and written back out.
- **HTTP/2:** the binary version of HTTP: one TCP connection carries many **streams** (one per call) as **frames** (`HEADERS`, `DATA`, `SETTINGS`, `PING`, `WINDOW_UPDATE`, `RST_STREAM`, `GOAWAY`). **HPACK:** HTTP/2's header compression.
- **Unary call:** one request, one response. **Server streaming:** one request, many responses. **Client streaming:** many requests, one response. **Bidirectional streaming:** both sides send many, independently.
- **Status code:** gRPC's result code (`OK`, `NOT_FOUND`, `DEADLINE_EXCEEDED`, ...), sent in **trailers** (headers that come after the body).
- **Deadline:** an absolute time by which the call must finish; the client sends the remaining time as the `grpc-timeout` header. **Metadata:** key-value headers you add to a call (an auth token, a trace id).
- **Channel:** the client's long-lived connection manager to a target. **Interceptor:** code that wraps every call (logging, auth, metrics), like a servlet filter.

## 2. Why gRPC, and when REST is better
> **In one line:** gRPC gives you a typed contract, small binary messages, streaming and generated clients in many languages; REST/JSON gives you something any browser, `curl` and partner can read without tools.
>
> **Picture:** gRPC is a company's internal pneumatic tube system (fast, fixed-shape capsules, only works between offices that have the tubes); REST is the public post office (anyone can send a letter).

| Question | gRPC + protobuf | REST + JSON |
|---|---|---|
| Contract | `.proto` file, code generated for both sides | OpenAPI if you write one; often just docs |
| Message size | small binary (the sample document: **180 B vs 373 B** of JSON, real, Section 7) | text, field names repeated in every message |
| Transport | HTTP/2 only (streams over one connection) | HTTP/1.1 or HTTP/2 |
| Streaming | built in, both directions | server-sent events, WebSockets, chunked responses |
| Browser | not directly: needs **gRPC-Web** and a proxy (Envoy), from memory | native |
| Debugging | binary: needs `grpcurl`, reflection or the `.proto` | `curl`, browser dev tools |
| Caching by URL, CDNs | no (every call is a POST) | yes for GET |
| Errors | 17 status codes in trailers | HTTP status codes plus a body |

- **Choose gRPC** for service-to-service calls inside your system, high call volume, streaming (live tracking, chat, log tailing), polyglot teams that want generated clients, mobile clients on poor networks.
- **Choose REST** for public and partner APIs, browsers, simple CRUD, anything that must be cacheable or easy to try with `curl`. Many companies do both: REST at the edge, gRPC inside, or one `.proto` served both ways with **transcoding** (Section 9).
- **Speed claims:** gRPC is usually faster mainly because of the binary encoding and connection reuse; the exact factor depends on the payload and the JSON library. I did not benchmark it on the box, so no speed number is given here.

## 3. The .proto file
> **In one line:** a `.proto` file declares messages (with a type, a name and a **field number** for every field) and services (methods with request and response messages); the field numbers are the real contract.
>
> **Picture:** a form with numbered boxes: you may print a new label next to box 3, but you must never reuse box 3 for something else.

The schema used all day (`dms.proto`, a cut-down document service):

```proto
syntax = "proto3";
package dms.v1;
option java_package = "com.solverminds.dms.v1";
option java_multiple_files = true;

message Owner {
  string email = 1;
  uint32 level = 2;
}

message Doc {
  int32 id = 1;
  string name = 2;
  sint32 delta = 3;
  repeated int32 pages = 4;          // packed by default in proto3
  bool urgent = 5;
  int64 size = 6;
  fixed32 crc = 7;
  double score = 8;
  Owner owner = 9;
  repeated string tags = 10;
  uint64 big = 16;                   // field 16 needs a 2-byte tag
  optional int32 retries = 17;       // explicit presence: 0 is sent when set
  sfixed64 offset = 18;
  map<string, int32> counts = 19;
  oneof source {
    string url = 20;
    bytes blob = 21;
  }
}

message GetDocRequest { int32 id = 1; }
message ListPagesRequest { int32 id = 1; int32 count = 2; }
message Page { int32 doc_id = 1; int32 number = 2; }
message Chunk { bytes data = 1; }
message UploadSummary { int32 chunks = 1; int64 bytes = 2; }
message Note { string text = 1; }

service DocService {
  rpc GetDoc(GetDocRequest) returns (Doc);                       // unary
  rpc ListPages(ListPagesRequest) returns (stream Page);         // server streaming
  rpc Upload(stream Chunk) returns (UploadSummary);              // client streaming
  rpc Chat(stream Note) returns (stream Note);                   // bidirectional streaming
}
```

**Scalar types and their Java types** (Java mapping from memory; the encodings are checked on the box in Sections 7 and 11):

| Proto type | Java type | Wire type | Note |
|---|---|---|---|
| `int32`, `int64` | `int`, `long` | VARINT | **a negative value always takes 10 bytes** (sign-extended to 64 bits) |
| `uint32`, `uint64` | `int`, `long` (read as unsigned) | VARINT | Java has no unsigned types: use `Integer.toUnsignedString` |
| `sint32`, `sint64` | `int`, `long` | VARINT, zigzag | use for values that are often negative |
| `fixed32`, `fixed64` | `int`, `long` | I32, I64 | always 4 / 8 bytes; better than a varint for values that are usually ≥ 2²⁸ (hashes, CRCs) |
| `sfixed32`, `sfixed64` | `int`, `long` | I32, I64 | signed fixed width |
| `float`, `double` | `float`, `double` | I32, I64 | IEEE 754, little-endian |
| `bool` | `boolean` | VARINT | 1 byte |
| `string` | `String` | LEN | **must be valid UTF-8** |
| `bytes` | `ByteString` | LEN | any bytes |
| message | the generated class | LEN | nested |
| `enum` | a generated Java `enum` | VARINT | the first value must be 0; name it `..._UNSPECIFIED` |

**Rules for field numbers:**
- 1 to 536,870,911 (2²⁹ − 1); **19000–19999 are reserved** for protobuf itself (protoc rejects them, from memory).
- **1–15 take a 1-byte tag**, 16–2047 two bytes (Section 7: field 16's tag is `80 01`). Put the fields sent most often in 1–15.
- **Never reuse or renumber** a field. When you delete one, write `reserved 6; reserved "size";` so nobody reuses it by accident.

**Other parts of the language:**
- `repeated T x = n;` a list (`List<T>` in Java, never null, empty by default). `map<K, V> m = n;` a map; keys are integers or strings; order is **not** preserved.
- `oneof source { string url = 20; bytes blob = 21; }`: at most one of them is set; setting one clears the others (real: setting `blob` after `url` left `url` empty, Section 7).
- `optional int32 retries = 17;` gives explicit presence: `hasRetries()` in Java, and 0 is sent when set.
- `enum Status { STATUS_UNSPECIFIED = 0; ACTIVE = 1; }`: an unknown number from a newer schema is kept as an unrecognised value (`UNRECOGNIZED` in Java for open enums, from memory).
- `import "google/protobuf/timestamp.proto";`: the **well-known types**: `Timestamp`, `Duration`, `Empty`, `FieldMask`, `Any`, `Struct`, and the wrappers (`Int32Value`, `StringValue`) that were used for presence before `optional` came back in proto3 (3.15, from memory).
- `package dms.v1;` puts a version in the package: the method's real name is `/dms.v1.DocService/GetDoc` (that exact `:path` is in the captured call, Section 12). A breaking change means a new `dms.v2` package next to the old one.
- `option java_package`, `java_multiple_files`, `java_outer_classname` control the Java output.

## 4. The wire format, step by step
> **In one line:** a message is a list of `(tag, value)` pairs with no names, no separators and no end marker: the tag tells the reader the field number and how to read the value.
>
> **Picture:** a train of wagons; each wagon has a small plate with its slot number and its shape (fixed size, or "length painted on the side"), so a station can uncouple wagons it doesn't know without opening them.

**Dry run 1: `id = 150` → `08 96 01`** (real, Section 7)
1. Tag: field 1, wire type 0 → `(1 << 3) | 0 = 8` → one byte `08`.
2. 150 in binary is `1001 0110` (8 bits; more than 7, so 2 bytes).
3. Low 7 bits: `001 0110` = 0x16; more follows, so set the top bit: `1001 0110` = **0x96**.
4. Shift right by 7: 150 >> 7 = 1. That fits in 7 bits; no more follows: **0x01**.
5. Bytes: `08 96 01`. Reading back: `0x96 & 0x7F = 22`, `0x01 << 7 = 128`, 22 + 128 = **150**.

**Dry run 2: 300 → `ac 02`:** 300 = `1 0010 1100`; low 7 bits `010 1100` = 0x2C, with the top bit 0xAC; 300 >> 7 = 2 → `02`. Back: 44 + 2 × 128 = 300.

**Dry run 3: `id = -1` → 11 bytes.** `int32` is sign-extended to 64 bits (all ones), and a varint never treats the top bit as a sign, so 64 bits / 7 = 10 bytes: `ff ff ff ff ff ff ff ff ff 01`. That is why **negative numbers in `int32` are expensive**.

**Dry run 4: zigzag for `sint32 delta = -1` → `18 01`.** Tag `(3 << 3) | 0 = 24 = 0x18`. Zigzag: `(n << 1) ^ (n >> 31)`: for −1, `n << 1` = ...1110, `n >> 31` (arithmetic shift) = all ones, XOR = `...0001` = **1**. For +1: `2 ^ 0 = 2`. Back: `(z >>> 1) ^ -(z & 1)`: for 1: `0 ^ -1 = -1`.

**Dry run 5: `name = "DMS"` → `12 03 44 4d 53`.** Tag `(2 << 3) | 2 = 18 = 0x12`; length 3; then the UTF-8 bytes of D, M, S. For `"வணக்கம்"` (7 Java chars) the length is **21 bytes** (`12 15 ...`), because each Tamil letter is 3 bytes in UTF-8: **the length counts bytes, not characters.**

**Dry run 6: packed `pages = [1, 2, 300]` → `22 04 01 02 ac 02`.** Tag `(4 << 3) | 2 = 0x22`; length 4 = the bytes of the three varints `01`, `02`, `ac 02`.

**Dry run 7: a nested message** `owner {email "v@s.in" level 3}` → `4a 0a | 0a 06 76 40 73 2e 69 6e | 10 03`: field 9 LEN (`0x4a`) of length 10, and inside it field 1 LEN "v@s.in" and field 2 VARINT 3. A nested message is just a LEN field whose bytes are another message.

**Dry run 8: decoding `08 96 01 12 03 61 62 63`** (what every parser does, and what `ProtoLab.decode` does):
1. Read a varint: `08` → key 8 → field 8 >> 3 = **1**, wire type 8 & 7 = **0**. Read a varint: `96 01` → 150. Field 1 is `id` → id = 150.
2. Read a varint: `12` = 18 → field 2, wire type 2. Read the length varint: 3. Take 3 bytes: `61 62 63` = "abc" → name = "abc".
3. No bytes left → done. No end marker is needed because the outer layer (gRPC's length prefix, a file, a LEN field) knows the total length.

**Fixed-width values:** `crc = 1` (fixed32) is `3d 01 00 00 00`: tag `(7 << 3) | 5 = 0x3d`, then 4 bytes little-endian. `score = 1.5` (double) is `41 00 00 00 00 00 00 f8 3f`: 1.5's IEEE 754 bits `0x3FF8000000000000`, lowest byte first.

**Size rule for varints:** `bytes = ceil(bits / 7)`, with 1 byte for 0: up to 127 → 1, up to 16,383 → 2, up to 2,097,151 → 3, up to 268,435,455 → 4, ... and any negative `int32`/`int64` → 10 (ProtoLab Section 5 prints the table).

## 5. Defaults, presence and the zero-value trap
> **In one line:** in proto3 a plain scalar field equal to its default (0, `false`, `""`, empty bytes) is **not sent at all**, so the reader cannot tell "zero" from "not set" unless the field is `optional`, a message or in a `oneof`.
>
> **Picture:** a form where blank boxes are not photocopied: the receiver sees a blank and can't know whether you wrote 0 or skipped the question.

Real results (Section 7, Section 4 of the output):
- `id = 0`, `name = ""`, `urgent = false` → **0 bytes**. Parsing empty bytes gives `id 0`, `name ''`, and `HasField('retries') False`.
- `optional retries = 0` → `88 01 00` (3 bytes) and `HasField` is True after parsing.
- `score = -0.0` → **sent** (9 bytes): the library checks the bits, and −0.0 has the sign bit set.
- An unset sub-message (`owner`) reads as an empty `Owner` (`owner.email ''`) but `HasField('owner')` is False; a set but empty one is sent as `4a 00`.
- **Design rule:** if 0 is a meaningful value that differs from "unknown" (a price of 0, a discount of 0, a retry count of 0), use `optional`. For "unset" enums, give value 0 a name like `STATUS_UNSPECIFIED` and treat it as "not given".
- **Java consequence (from memory):** `getName()` never returns `null`, it returns `""`; generated builders throw `NullPointerException` on `setName(null)`. Null checks move to `hasX()` and empty checks.

## 6. Schema evolution: what you may change
> **In one line:** old and new programs must read each other's bytes: adding fields is safe, renaming is safe on the wire, but changing a number or an incompatible type breaks silently.
>
> **Picture:** adding a new box at the end of a form is fine (old clerks ignore it); renumbering boxes means old clerks write your phone number into the "amount" box.

| Change | Safe? | Why (real behaviour from Section 7 where shown) |
|---|---|---|
| Add a new field with a new number | **yes** | old readers skip it as unknown (real: field 100 was kept and written back out unchanged) |
| Delete a field | yes, if you `reserved` its number and name | readers that still have it see the default |
| Rename a field | **on the wire yes**, but it breaks JSON (names are used there) and source code | only numbers are sent |
| Change a field's number | **no** | it is a different field to every old reader |
| `int32` ↔ `int64` ↔ `uint32` ↔ `bool` | compatible on the wire, but values can be truncated (from memory: like a Java cast) | all are VARINT |
| `int32` ↔ `sint32` | **no**: same wire type, different meaning | zigzag 1 means −1, plain 1 means 1 |
| `string` ↔ `bytes` | yes if the bytes are valid UTF-8 | both LEN |
| a scalar → a message, `int32` → `string` | **no** | wrong wire type: real result: `0a 01 78` (field 1 as LEN) parsed into `id 0` and kept as an unknown field, **no error** |
| single → `repeated` (numbers) | readers accept packed and unpacked (real: `20 01 20 02` gave `[1, 2]`) | |
| move a field into a new `oneof` | risky (from memory: only safe for a single existing field) | |
| change the `package` or a service/method name | **breaks gRPC calls**: the URL path is `/package.Service/Method` | |

- **Silent breakage is the real danger:** a wrong wire type is not an error, it just becomes an unknown field and the value looks like the default. Catch it with a schema check in CI: **`buf breaking`** compares your `.proto` against the last release (from memory; Buf is a common protobuf tool).
- **Merging:** concatenating two serialised messages = merging them (real: `parse(b1 + b2)` gave `id 2` (last wins), `name a` (kept from b1), `tags ['t']` (lists append)). This is why a message has no end marker, and why a stream of messages needs a length prefix.
- **Field order:** writers emit fields in number order, but readers must accept any order (real: `12 01 61 08 07` parsed fine).
- **"Deterministic" is not "canonical":** with `deterministic=True` the Python library sorted map keys in a byte order where `"aa"` comes before `"a"` (probed on the box); Java's protobuf library sorts differently (by `String` order, from memory), and **different libraries or versions may produce different bytes for the same message**. So never hash or compare serialised protobuf bytes to decide whether two messages are equal; compare the parsed messages, or define your own canonical form. (This is the bug the first `xcheck.py` run found in my Java encoder.)
- **Corrupt input** is an error: truncated varints, a length that runs past the end, field number 0, an 11-byte varint, an unmatched group (real: all seven gave `DecodeError`).

## 7. The real protobuf session

`protolab.py` (run in the throwaway virtual environment):

```python
# Dev Essentials Day 12: protobuf wire format on the REAL library (protobuf for Python, upb backend) and REAL protoc --decode_raw
# run: /tmp/d12venv/bin/python protolab.py   (dms_pb2 generated by grpc_tools.protoc from dms.proto into /tmp/d12gen)
import sys, subprocess, json
sys.path.insert(0, '/tmp/d12gen')
import dms_pb2 as pb
from google.protobuf import json_format, __version__ as PBV
from google.protobuf.message import DecodeError

def hx(b): return b.hex(' ') if b else '(empty: 0 bytes)'
def show(label, msg): b = msg.SerializeToString(deterministic=True); print(f'  {label:<34} {len(b):>2} B  {hx(b)}'); return b

print('protobuf', PBV)
print('== 1. varints: int32 id = 1 (tag 08 = field 1, wire type 0) ==')
for v in [1, 127, 128, 150, 300, 16384, 2**31 - 1, -1, -2**31]:
    show(f'id = {v}', pb.Doc(id=v))
print('== 2. field numbers and tags: tag = (field << 3) | wire type, itself a varint ==')
show('urgent = true (field 5, VARINT)', pb.Doc(urgent=True))
show('crc = 1 (field 7, I32)', pb.Doc(crc=1))
show('score = 1.5 (field 8, I64)', pb.Doc(score=1.5))
show('big = 1 (field 16: 2-byte tag)', pb.Doc(big=1))
show('retries = 1 (field 17)', pb.Doc(retries=1))
show('offset = -2 (sfixed64, field 18)', pb.Doc(offset=-2))
print('== 3. negative numbers: int32 vs sint32 (zigzag) ==')
for v in [0, -1, 1, -2, 2, -64, 64, -2**31]:
    a = pb.Doc(id=v).SerializeToString(); z = pb.Doc(delta=v).SerializeToString()
    print(f'  {v:>11}: int32 id {len(a):>2} B {hx(a):<32} | sint32 delta {len(z):>2} B {hx(z)}')
print('== 4. proto3 defaults are not sent; optional gives presence ==')
show('id = 0', pb.Doc(id=0)); show('name = ""', pb.Doc(name='')); show('urgent = false', pb.Doc(urgent=False))
show('retries = 0 (optional)', pb.Doc(retries=0)); show('score = -0.0', pb.Doc(score=-0.0))
d = pb.Doc.FromString(b''); print('  empty bytes -> id', d.id, '| name', repr(d.name), '| HasField(retries)', d.HasField('retries'), '| HasField(owner)', d.HasField('owner'), '| owner.email', repr(d.owner.email))
d = pb.Doc.FromString(pb.Doc(retries=0).SerializeToString()); print('  88 01 00 -> HasField(retries)', d.HasField('retries'), '| retries', d.retries)
print('== 5. strings are UTF-8 bytes; length = bytes, not characters ==')
for s in ['DMS', 'வணக்கம்', 'é']:
    b = show(f'name = {s!r} ({len(s)} chars)', pb.Doc(name=s))
print('== 6. repeated scalars are packed; repeated strings are not ==')
show('pages = [1, 2, 300]', pb.Doc(pages=[1, 2, 300])); show('pages = [-1]', pb.Doc(pages=[-1])); show('tags = ["a", "bc"]', pb.Doc(tags=['a', 'bc']))
print('== 7. nested message, map, oneof ==')
show('owner {email "v@s.in" level 3}', pb.Doc(owner=pb.Owner(email='v@s.in', level=3)))
show('owner {} (set but empty)', pb.Doc(owner=pb.Owner()))
show('counts {"b": 2, "a": 1}', pb.Doc(counts={'b': 2, 'a': 1}))
for ks in [['b', 'a'], ['a', 'aa'], ['', 'a'], ['é', 'f'], ['😀', '\uffff']]:
    b = pb.Doc(counts={k: 1 for k in ks}).SerializeToString(deterministic=True); order, i = [], 0
    while i < len(b): n = b[i + 2]; e = b[i + 3:i + 3 + n]; order.append(e[2:2 + e[1]].decode()); i += 3 + n
    print(f'  deterministic map order: keys {ks!r:<16} written as {order!r}')
d = pb.Doc(url='s3://x'); d.blob = b'\x01'; print('  set url then blob -> WhichOneof', d.WhichOneof('source'), '| url', repr(d.url)); show('  (bytes)', d)
print('== 8. field order on the wire and merging ==')
b1 = pb.Doc(id=1, name='a').SerializeToString(); b2 = pb.Doc(id=2, tags=['t']).SerializeToString()
m = pb.Doc.FromString(b1 + b2); print('  parse(b1 + b2): id', m.id, '| name', m.name, '| tags', list(m.tags), '  (concatenation = merge: last scalar wins, repeated append)')
rev = bytes.fromhex('12 01 61 08 07'); print('  fields in reverse order', rev.hex(' '), '-> id', pb.Doc.FromString(rev).id, 'name', pb.Doc.FromString(rev).name)
unpacked = bytes.fromhex('20 01 20 02'); print('  unpacked pages 20 01 20 02 ->', list(pb.Doc.FromString(unpacked).pages), '(parsers accept both forms)')
print('== 9. unknown fields and wrong wire types ==')
newer = pb.Doc(id=5).SerializeToString() + bytes.fromhex('a0 06 2a')   # field 100 varint 42, from a newer schema
d = pb.Doc.FromString(newer); print('  parse', newer.hex(' '), '-> id', d.id, '| re-serialized', d.SerializeToString().hex(' '), '(unknown field 100 kept)')
wrong = bytes.fromhex('0a 01 78')   # field 1 as LEN "x", but id is int32 (VARINT)
d = pb.Doc.FromString(wrong); print('  parse', wrong.hex(' '), '-> id', d.id, '| re-serialized', d.SerializeToString().hex(' '), '(wrong wire type: treated as unknown, not an error)')
for bad in ['08', '08 96', '12 05 61 62', '0b', '0f 01', '08 ff ff ff ff ff ff ff ff ff ff 01', '00 01']:
    try: pb.Doc.FromString(bytes.fromhex(bad)); r = 'parsed OK'
    except DecodeError as e: r = 'DecodeError: ' + str(e)
    print(f'  parse {bad:<36} -> {r}')
print('== 10. size: binary vs JSON for one document ==')
doc = pb.Doc(id=48213, name='Safety certificate - MV Chennai Star', delta=-3, pages=list(range(1, 13)), urgent=True, size=1_843_200,
             crc=0xDEADBEEF, score=0.87, owner=pb.Owner(email='vicky@solverminds.com', level=2), tags=['safety', 'imo', 'expiring'],
             retries=0, counts={'views': 31, 'downloads': 4}, url='s3://dms/48213.pdf')
b = doc.SerializeToString(deterministic=True); j = json_format.MessageToJson(doc, indent=None, sort_keys=True)   # sort_keys: map order is otherwise random per run (seen on the box)
print(f'  binary {len(b)} B | JSON {len(j.encode())} B (sort_keys=True, camelCase names) | JSON/binary = {len(j.encode()) / len(b):.2f}')
print('  JSON:', j)
print('== 11. REAL protoc --decode_raw of that document (no schema: numbers only) ==')
r = subprocess.run([sys.executable, '-m', 'grpc_tools.protoc', '--decode_raw'], input=b, capture_output=True)
print('  ' + r.stdout.decode().rstrip().replace('\n', '\n  '))
open('/tmp/d12gen/doc.bin', 'wb').write(b)
```

Real output (protobuf 7.36.2, upb backend, 9 Dec 2026):

```text
protobuf 7.36.2
== 1. varints: int32 id = 1 (tag 08 = field 1, wire type 0) ==
  id = 1                              2 B  08 01
  id = 127                            2 B  08 7f
  id = 128                            3 B  08 80 01
  id = 150                            3 B  08 96 01
  id = 300                            3 B  08 ac 02
  id = 16384                          4 B  08 80 80 01
  id = 2147483647                     6 B  08 ff ff ff ff 07
  id = -1                            11 B  08 ff ff ff ff ff ff ff ff ff 01
  id = -2147483648                   11 B  08 80 80 80 80 f8 ff ff ff ff 01
== 2. field numbers and tags: tag = (field << 3) | wire type, itself a varint ==
  urgent = true (field 5, VARINT)     2 B  28 01
  crc = 1 (field 7, I32)              5 B  3d 01 00 00 00
  score = 1.5 (field 8, I64)          9 B  41 00 00 00 00 00 00 f8 3f
  big = 1 (field 16: 2-byte tag)      3 B  80 01 01
  retries = 1 (field 17)              3 B  88 01 01
  offset = -2 (sfixed64, field 18)   10 B  91 01 fe ff ff ff ff ff ff ff
== 3. negative numbers: int32 vs sint32 (zigzag) ==
            0: int32 id  0 B (empty: 0 bytes)                 | sint32 delta  0 B (empty: 0 bytes)
           -1: int32 id 11 B 08 ff ff ff ff ff ff ff ff ff 01 | sint32 delta  2 B 18 01
            1: int32 id  2 B 08 01                            | sint32 delta  2 B 18 02
           -2: int32 id 11 B 08 fe ff ff ff ff ff ff ff ff 01 | sint32 delta  2 B 18 03
            2: int32 id  2 B 08 02                            | sint32 delta  2 B 18 04
          -64: int32 id 11 B 08 c0 ff ff ff ff ff ff ff ff 01 | sint32 delta  2 B 18 7f
           64: int32 id  2 B 08 40                            | sint32 delta  3 B 18 80 01
  -2147483648: int32 id 11 B 08 80 80 80 80 f8 ff ff ff ff 01 | sint32 delta  6 B 18 ff ff ff ff 0f
== 4. proto3 defaults are not sent; optional gives presence ==
  id = 0                              0 B  (empty: 0 bytes)
  name = ""                           0 B  (empty: 0 bytes)
  urgent = false                      0 B  (empty: 0 bytes)
  retries = 0 (optional)              3 B  88 01 00
  score = -0.0                        9 B  41 00 00 00 00 00 00 00 80
  empty bytes -> id 0 | name '' | HasField(retries) False | HasField(owner) False | owner.email ''
  88 01 00 -> HasField(retries) True | retries 0
== 5. strings are UTF-8 bytes; length = bytes, not characters ==
  name = 'DMS' (3 chars)              5 B  12 03 44 4d 53
  name = 'வணக்கம்' (7 chars)         23 B  12 15 e0 ae b5 e0 ae a3 e0 ae 95 e0 af 8d e0 ae 95 e0 ae ae e0 af 8d
  name = 'é' (1 chars)                4 B  12 02 c3 a9
== 6. repeated scalars are packed; repeated strings are not ==
  pages = [1, 2, 300]                 6 B  22 04 01 02 ac 02
  pages = [-1]                       12 B  22 0a ff ff ff ff ff ff ff ff ff 01
  tags = ["a", "bc"]                  7 B  52 01 61 52 02 62 63
== 7. nested message, map, oneof ==
  owner {email "v@s.in" level 3}     12 B  4a 0a 0a 06 76 40 73 2e 69 6e 10 03
  owner {} (set but empty)            2 B  4a 00
  counts {"b": 2, "a": 1}            16 B  9a 01 05 0a 01 61 10 01 9a 01 05 0a 01 62 10 02
  deterministic map order: keys ['b', 'a']       written as ['a', 'b']
  deterministic map order: keys ['a', 'aa']      written as ['aa', 'a']
  deterministic map order: keys ['', 'a']        written as ['a', '']
  deterministic map order: keys ['é', 'f']       written as ['f', 'é']
  deterministic map order: keys ['😀', '\uffff']  written as ['\uffff', '😀']
  set url then blob -> WhichOneof blob | url ''
    (bytes)                           4 B  aa 01 01 01
== 8. field order on the wire and merging ==
  parse(b1 + b2): id 2 | name a | tags ['t']   (concatenation = merge: last scalar wins, repeated append)
  fields in reverse order 12 01 61 08 07 -> id 7 name a
  unpacked pages 20 01 20 02 -> [1, 2] (parsers accept both forms)
== 9. unknown fields and wrong wire types ==
  parse 08 05 a0 06 2a -> id 5 | re-serialized 08 05 a0 06 2a (unknown field 100 kept)
  parse 0a 01 78 -> id 0 | re-serialized 0a 01 78 (wrong wire type: treated as unknown, not an error)
  parse 08                                   -> DecodeError: Error parsing message with type 'dms.v1.Doc': Wire format was corrupt
  parse 08 96                                -> DecodeError: Error parsing message with type 'dms.v1.Doc': Wire format was corrupt
  parse 12 05 61 62                          -> DecodeError: Error parsing message with type 'dms.v1.Doc': Wire format was corrupt
  parse 0b                                   -> DecodeError: Error parsing message with type 'dms.v1.Doc': Wire format was corrupt
  parse 0f 01                                -> DecodeError: Error parsing message with type 'dms.v1.Doc': Wire format was corrupt
  parse 08 ff ff ff ff ff ff ff ff ff ff 01  -> DecodeError: Error parsing message with type 'dms.v1.Doc': Wire format was corrupt
  parse 00 01                                -> DecodeError: Error parsing message with type 'dms.v1.Doc': Wire format was corrupt
== 10. size: binary vs JSON for one document ==
  binary 180 B | JSON 373 B (sort_keys=True, camelCase names) | JSON/binary = 2.07
  JSON: {"counts": {"downloads": 4, "views": 31}, "crc": 3735928559, "delta": -3, "id": 48213, "name": "Safety certificate - MV Chennai Star", "owner": {"email": "vicky@solverminds.com", "level": 2}, "pages": [1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12], "retries": 0, "score": 0.87, "size": "1843200", "tags": ["safety", "imo", "expiring"], "urgent": true, "url": "s3://dms/48213.pdf"}
== 11. REAL protoc --decode_raw of that document (no schema: numbers only) ==
  1: 48213
  2: "Safety certificate - MV Chennai Star"
  3: 5
  4: "\001\002\003\004\005\006\007\010\t\n\013\014"
  5: 1
  6: 1843200
  7: 0xdeadbeef
  8: 0x3febd70a3d70a3d7
  9 {
    1: "vicky@solverminds.com"
    2: 2
  }
  10: "safety"
  10: "imo"
  10: "expiring"
  17: 0
  19 {
    1: "downloads"
    2: 4
  }
  19 {
    1: "views"
    2: 31
  }
  20: "s3://dms/48213.pdf"
```

**Reading the output:**
- **Section 1:** 127 is 1 byte, 128 is 2; `2147483647` is 5 bytes; **−1 and −2³¹ are 10 bytes** (plus the tag).
- **Section 3:** `sint32` keeps small negatives small: −64 is 1 byte, 64 is 2 (zigzag 128), −2³¹ is 5. Plain `int32` is better only for values that are never negative.
- **Section 10:** the same document is **180 bytes** as protobuf and **373 bytes** as JSON (2.07 times). JSON spells every name in camelCase, and **`int64` values become strings** (`"size": "1843200"`) because JavaScript numbers lose precision above 2⁵³.
- **Section 11:** `protoc --decode_raw` reads bytes **without the schema**: it sees only numbers and guesses (the packed pages look like a string `"\001\002..."`, the double shows as hex, `delta = -3` shows as **5**, its zigzag value). That's exactly what an old client "knows" about a field it lacks.

## 8. gRPC on top of HTTP/2
> **In one line:** each gRPC call is one HTTP/2 stream: a `HEADERS` frame with the method path and metadata, `DATA` frames carrying **length-prefixed** protobuf messages, and trailers with `grpc-status`.
>
> **Picture:** one motorway (the TCP connection) with many lanes (streams): every car (call) has its own lane, so a slow car doesn't block the others the way one HTTP/1.1 connection would.

**One unary call on the wire** (real capture, Section 12):
1. Client → `HEADERS` on stream 1: `:method POST`, `:path /dms.v1.DocService/GetDoc`, `content-type application/grpc`, `te trailers`, `grpc-timeout` (the deadline), and our metadata `authorization: Bearer t0k3n`.
2. Client → `DATA`, END_STREAM: **`00 00 00 00 03` + `08 96 01`**: 1 byte "compressed?" (0), 4 bytes big-endian length (3), then the message `id = 150`.
3. Server → `HEADERS`: `:status 200` (HTTP status is 200 even for most gRPC errors), `content-type application/grpc`.
4. Server → `DATA`: `00 00 00 00 11` + 17 bytes of `Doc`.
5. Server → `HEADERS` with END_STREAM = **trailers**: `grpc-status: 0`, `grpc-message`, and our trailing metadata `x-served-by: dms-1`.
- The connection also carried `SETTINGS`, `PING` and `WINDOW_UPDATE` frames (flow control and keepalive), not shown.
- **Why the length prefix:** protobuf has no end marker (Section 6), and one stream can carry many messages (streaming), so each message gets its own 5-byte header. `ProtoLab` Section 7 rebuilds the exact frame and matches the captured bytes.

**The four kinds of call** (all four run in Section 12):

| Kind | `.proto` | Example | Real result |
|---|---|---|---|
| Unary | `rpc GetDoc(Req) returns (Doc)` | fetch one document | `150 doc-150 [1, 2, 3]` |
| Server streaming | `returns (stream Page)` | page through a big result, live updates | 4 pages; reading 2 of 1,000 then cancelling → `CANCELLED` |
| Client streaming | `rpc Upload(stream Chunk)` | upload a file in chunks | 3 chunks, 2,500 bytes; 0 chunks also works |
| Bidirectional | `rpc Chat(stream Note) returns (stream Note)` | chat, live tracking | `HI, VANAKKAM, BYE` |

**Status codes** (the list is real from grpcio; the meanings and the "retry?" column are the usual guidance, from memory):

| Code | Name | Use it when | Retry? |
|---|---|---|---|
| 0 | OK | success | |
| 1 | CANCELLED | the caller cancelled | no |
| 2 | UNKNOWN | an exception with no status (a bug) | no |
| 3 | INVALID_ARGUMENT | bad input, whatever the server state | no |
| 4 | DEADLINE_EXCEEDED | time ran out (the work may still have happened!) | only if idempotent |
| 5 | NOT_FOUND | the entity doesn't exist | no |
| 6 | ALREADY_EXISTS | create of an existing entity | no |
| 7 | PERMISSION_DENIED | authenticated but not allowed | no |
| 8 | RESOURCE_EXHAUSTED | quota, rate limit, message too big | after a backoff |
| 9 | FAILED_PRECONDITION | the system isn't in the state needed (delete a non-empty folder) | not until fixed |
| 10 | ABORTED | concurrency conflict (optimistic lock) | yes, the whole read-modify-write |
| 11 | OUT_OF_RANGE | past the end (page 50 of 10) | no |
| 12 | UNIMPLEMENTED | no such method (real: `Method not found!`) | no |
| 13 | INTERNAL | a broken invariant (real: garbage request bytes gave this in grpcio) | no |
| 14 | UNAVAILABLE | server down, overloaded, connection lost | **yes**, with backoff: the standard retryable code |
| 15 | DATA_LOSS | unrecoverable data corruption | no |
| 16 | UNAUTHENTICATED | missing or bad credentials (real: no token) | no (refresh the token first) |

**Deadlines:**
- A **deadline** is "finish by 10:00:02", not "wait 2 s": the client sends the remaining time (`grpc-timeout`), and **each hop should pass on what's left** (grpc-java propagates it through `Context`, from memory). Real: `GetDoc(id=7)` slept 0.5 s on a 0.1 s deadline → `DEADLINE_EXCEEDED`.
- **Always set one.** With no deadline a stuck server holds the client's thread forever (grpc-java's default is no deadline, from memory).
- `DEADLINE_EXCEEDED` doesn't mean the server didn't do the work. Make writes idempotent (a request id) before retrying them.
- The server should check `isCancelled()` / `ctx.is_active()` in long loops (the real `ListPages` does) so it stops working for a client that has gone.

**Metadata:** headers you attach (`authorization`, `x-request-id`, trace context). Keys are lowercase ASCII; binary values need a key ending in `-bin` (base64 on the wire, from memory). Response metadata comes as headers (before the messages) or trailers (after).

**Errors with details (from memory):** a status has a code and a message; richer errors use `google.rpc.Status` with typed details (`BadRequest` with field violations, `RetryInfo`, `ErrorInfo`) in the `grpc-status-details-bin` trailer. In Java: `StatusProto.toStatusRuntimeException(...)`.

**Message size:** grpc-java and most implementations reject incoming messages over **4 MB** by default (`RESOURCE_EXHAUSTED`), from memory. For files, stream chunks (the `Upload` pattern, 32–64 KB each is common) or put the file in object storage (S3, [Day 3](day-03-aws-essentials-for-backend-developers.md)) and send a URL.

## 9. Running gRPC in real systems (from memory, not run on the box)
> **In one line:** gRPC keeps one long-lived HTTP/2 connection per client, which is great for speed and bad for load balancing unless something balances **per call**.
>
> **Picture:** one queue per counter at a bank: if every customer is assigned a counter at the door for the whole day, a new counter that opens at noon gets no one.

- **The Kubernetes trap:** a normal `Service` balances **TCP connections** (L4). A gRPC client opens one connection and sends every call on it, so **all its calls go to one pod**; when you scale from 3 to 6 pods the new pods sit idle. Fixes:
  1. **Client-side load balancing:** a **headless Service** (`clusterIP: None`) gives the client all pod IPs through DNS; the client uses `round_robin` (`defaultLoadBalancingPolicy("round_robin")` in grpc-java) and re-resolves when connections close.
  2. **An L7 proxy or service mesh** that understands HTTP/2 and balances per request: Envoy, Istio, Linkerd.
  3. On the server, `maxConnectionAge` makes clients reconnect periodically, so new pods get traffic.
- **Health checks:** the standard `grpc.health.v1.Health` service; Kubernetes has native gRPC probes (`grpc: port: 9090`, GA in 1.27, from memory).
- **Keepalive:** HTTP/2 `PING` frames keep idle connections alive through load balancers and detect dead peers; too-frequent pings get the client a `GOAWAY` ("too_many_pings").
- **Retries and hedging:** configured per method in the **service config** (`retryPolicy` with `maxAttempts`, backoff, `retryableStatusCodes: [UNAVAILABLE]`); hedging sends a second copy after a delay. Only for idempotent methods.
- **Security:** TLS on every connection (`useTransportSecurity()`); **mTLS** inside a mesh; per-call credentials (a JWT in `authorization` metadata) checked in a server interceptor.
- **Tools:** **grpcurl** (`grpcurl -plaintext localhost:9090 list`, `grpcurl -d '{"id": 150}' localhost:9090 dms.v1.DocService/GetDoc`) needs **server reflection** enabled or the `.proto` files; Postman and BloomRPC-style GUIs also speak gRPC.
- **Browsers and REST clients:** **gRPC-Web** (a browser library plus a proxy such as Envoy) or **transcoding**: annotate methods with `google.api.http` (`get: "/v1/docs/{id}"`) and let a gateway (grpc-gateway, Envoy, Google Cloud Endpoints) expose JSON/REST from the same service.
- **Observability:** interceptors for metrics (per-method latency and status code), OpenTelemetry tracing through metadata, and logging the status code, not just "error".

## 10. gRPC in Java and Spring Boot (from memory, not run on the box: no grpc-java download here)
> **In one line:** a Maven plugin runs protoc to generate message classes and a `DocServiceGrpc` class; you extend its `ImplBase` on the server and use its stubs on the client.
>
> **Picture:** the architect's drawing (`.proto`) goes to a factory (protoc) that delivers ready-made doors and frames for both houses.

**Build** (`pom.xml` sketch): `io.grpc:grpc-netty-shaded`, `grpc-protobuf`, `grpc-stub`, and the `protobuf-maven-plugin` (or `os-maven-plugin` + `protoc-gen-grpc-java`); the `.proto` files live in `src/main/proto`. Generated messages are **immutable** with **builders**.

```java
// Server (not run): extend the generated base class; reply through a StreamObserver
public class DocServiceImpl extends DocServiceGrpc.DocServiceImplBase {
    @Override
    public void getDoc(GetDocRequest req, StreamObserver<Doc> out) {
        if (req.getId() == 404) {                                         // an error is a status, not a thrown exception
            out.onError(Status.NOT_FOUND.withDescription("doc 404 not found").asRuntimeException());
            return;
        }
        out.onNext(Doc.newBuilder().setId(req.getId()).setName("doc-" + req.getId()).addAllPages(List.of(1, 2, 3)).build());
        out.onCompleted();                                                // exactly one onNext then onCompleted for unary
    }
    @Override
    public void listPages(ListPagesRequest req, StreamObserver<Page> out) {
        ServerCallStreamObserver<Page> obs = (ServerCallStreamObserver<Page>) out;
        for (int n = 1; n <= req.getCount() && !obs.isCancelled(); n++)   // stop when the client goes away
            out.onNext(Page.newBuilder().setDocId(req.getId()).setNumber(n).build());
        out.onCompleted();
    }
}
Server server = ServerBuilder.forPort(9090).addService(new DocServiceImpl()).build().start();

// Client (not run): one channel per target for the whole application; a fresh deadline per call
ManagedChannel channel = ManagedChannelBuilder.forTarget("dns:///dms-grpc:9090")
        .defaultLoadBalancingPolicy("round_robin").usePlaintext().build();
DocServiceGrpc.DocServiceBlockingStub stub = DocServiceGrpc.newBlockingStub(channel);
try {
    Doc d = stub.withDeadlineAfter(2, TimeUnit.SECONDS)                   // per call: the deadline clock starts HERE
                .getDoc(GetDocRequest.newBuilder().setId(150).build());
} catch (StatusRuntimeException e) {
    if (e.getStatus().getCode() == Status.Code.NOT_FOUND) { /* show "not found" */ }
}
```

- **Stub types:** blocking (`newBlockingStub`, simplest, one thread per call), async (`newStub` with `StreamObserver` callbacks, needed for client and bidi streaming), future (`newFutureStub`, returns `ListenableFuture`).
- **Deadline gotcha:** `withDeadlineAfter` computes an absolute deadline **when it is called**. Store `stub.withDeadlineAfter(2, SECONDS)` in a field at startup and every call after 2 s fails instantly with `DEADLINE_EXCEEDED`.
- **Channels are expensive, stubs are cheap:** create one `ManagedChannel` per target and reuse it; call `shutdown()` on application stop.
- **Spring Boot:** the official **Spring gRPC** project (`spring-grpc`, `@GrpcService`-style beans and auto-configured channels) or the older community starter `net.devh:grpc-spring-boot-starter` (`@GrpcService`, `@GrpcClient("dms")`). Versions change quickly; check the current docs before choosing.
- **Exceptions:** an uncaught exception in a server method becomes `UNKNOWN` with no message; map your domain exceptions to statuses in one place (a server interceptor or an exception handler).
- **Flow control on streams:** `onNext` on a fast producer can buffer without limit; use `ServerCallStreamObserver.isReady()` and `setOnReadyHandler` for back-pressure (Day 14 covers back-pressure in WebFlux).

## 11. The lab: the wire format by hand in Java

```java
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

// Dev Essentials Day 12: the protobuf wire format by hand (no libraries) for the Doc message of dms.proto.
// java ProtoLab.java          -> the demo
// java ProtoLab.java encode   -> stdin: one spec per line (k=v;k=v), stdout: the bytes in hex
// java ProtoLab.java decode   -> stdin: hex per line, stdout: the canonical spec (or "error: ...")
public class ProtoLab {
    static final int VARINT = 0, I64 = 1, LEN = 2, SGROUP = 3, EGROUP = 4, I32 = 5;

    // ---------- writing ----------
    static final class Out {
        byte[] b = new byte[16]; int n;
        void put(int x) { if (n == b.length) b = Arrays.copyOf(b, n * 2); b[n++] = (byte) x; }
        void varint(long v) {                                   // 7 bits per byte, low bits first, top bit = "more follows"
            while (Long.compareUnsigned(v, 0x7F) > 0) { put((int) (v & 0x7F) | 0x80); v >>>= 7; }
            put((int) v);
        }
        void tag(int field, int wt) { varint(((long) field << 3) | wt); }
        void fixed32(int v) { for (int i = 0; i < 4; i++) put(v >>> (8 * i)); }          // little-endian
        void fixed64(long v) { for (int i = 0; i < 8; i++) put((int) (v >>> (8 * i))); }
        void bytes(int field, byte[] x) { tag(field, LEN); varint(x.length); for (byte y : x) put(y); }
        byte[] toBytes() { return Arrays.copyOf(b, n); }
    }
    // upb's deterministic map order, as probed on the box: UTF-8 bytes compared unsigned; if one key is a prefix of the other, the LONGER comes first
    static final Comparator<String> UPB_ORDER = (x, y) -> {
        byte[] a = x.getBytes(StandardCharsets.UTF_8), b = y.getBytes(StandardCharsets.UTF_8);
        int c = Arrays.compareUnsigned(a, 0, Math.min(a.length, b.length), b, 0, Math.min(a.length, b.length));
        return c != 0 ? c : Integer.compare(b.length, a.length);
    };
    static int zigzag32(int n) { return (n << 1) ^ (n >> 31); }      // 0,-1,1,-2,2 -> 0,1,2,3,4
    static long zigzag64(long n) { return (n << 1) ^ (n >> 63); }
    static int unzigzag32(int z) { return (z >>> 1) ^ -(z & 1); }
    static int varintSize(long v) { return v == 0 ? 1 : (64 - Long.numberOfLeadingZeros(v) + 6) / 7; }

    static byte[] encode(String spec) {
        Map<String, String> f = new HashMap<>();
        for (String kv : spec.isEmpty() ? new String[0] : spec.split(";", -1)) { int e = kv.indexOf('='); f.put(kv.substring(0, e), kv.substring(e + 1)); }
        Out o = new Out(); String v;
        if ((v = f.get("id")) != null && Integer.parseInt(v) != 0) { o.tag(1, VARINT); o.varint(Integer.parseInt(v)); }   // int -> long sign-extends: 10 bytes if negative
        if ((v = f.get("name")) != null && !v.isEmpty()) o.bytes(2, v.getBytes(StandardCharsets.UTF_8));
        if ((v = f.get("delta")) != null && Integer.parseInt(v) != 0) { o.tag(3, VARINT); o.varint(zigzag32(Integer.parseInt(v)) & 0xFFFFFFFFL); }
        if ((v = f.get("pages")) != null) {                                              // packed: one LEN field holding all the varints
            Out p = new Out(); for (String s : v.split(",", -1)) p.varint(Integer.parseInt(s)); o.bytes(4, p.toBytes());
        }
        if ("true".equals(f.get("urgent"))) { o.tag(5, VARINT); o.varint(1); }
        if ((v = f.get("size")) != null && Long.parseLong(v) != 0) { o.tag(6, VARINT); o.varint(Long.parseLong(v)); }
        if ((v = f.get("crc")) != null && Long.parseLong(v) != 0) { o.tag(7, I32); o.fixed32((int) Long.parseLong(v)); }
        if ((v = f.get("score")) != null && Long.parseUnsignedLong(v.substring(2), 16) != 0) { o.tag(8, I64); o.fixed64(Long.parseUnsignedLong(v.substring(2), 16)); }  // -0.0 has bits != 0: sent
        if ((v = f.get("owner")) != null) {                                              // a set sub-message is sent even if empty
            String[] p = v.split("\\|", -1); Out s = new Out();
            if (!p[0].isEmpty()) s.bytes(1, p[0].getBytes(StandardCharsets.UTF_8));
            if (Long.parseLong(p[1]) != 0) { s.tag(2, VARINT); s.varint(Long.parseLong(p[1])); }
            o.bytes(9, s.toBytes());
        }
        if ((v = f.get("tags")) != null) for (String s : v.split(",", -1)) o.bytes(10, s.getBytes(StandardCharsets.UTF_8));   // not packed: one field each
        if ((v = f.get("big")) != null && Long.parseUnsignedLong(v) != 0) { o.tag(16, VARINT); o.varint(Long.parseUnsignedLong(v)); }
        if ((v = f.get("retries")) != null) { o.tag(17, VARINT); o.varint(Integer.parseInt(v)); }                         // optional: sent even when 0
        if ((v = f.get("offset")) != null && Long.parseLong(v) != 0) { o.tag(18, I64); o.fixed64(Long.parseLong(v)); }
        if ((v = f.get("counts")) != null) {                                             // map = repeated entry {key = 1; value = 2}, both always written
            TreeMap<String, Integer> m = new TreeMap<>(UPB_ORDER);                       // the order the real upb library wrote (see the lesson)
            for (String e : v.split(",", -1)) { int c = e.lastIndexOf(':'); m.put(e.substring(0, c), Integer.parseInt(e.substring(c + 1))); }
            for (var e : m.entrySet()) { Out s = new Out(); s.bytes(1, e.getKey().getBytes(StandardCharsets.UTF_8)); s.tag(2, VARINT); s.varint(e.getValue()); o.bytes(19, s.toBytes()); }
        }
        if ((v = f.get("url")) != null) o.bytes(20, v.getBytes(StandardCharsets.UTF_8));                                  // oneof member: has presence
        if ((v = f.get("blob")) != null) o.bytes(21, HexFormat.of().parseHex(v));
        return o.toBytes();
    }

    // ---------- reading ----------
    static final class In {
        final byte[] b; int i; final int end;
        In(byte[] b, int from, int to) { this.b = b; i = from; end = to; }
        boolean more() { return i < end; }
        long varint() {
            long v = 0;
            for (int k = 0; k < 10; k++) {
                if (i >= end) throw new IllegalStateException("truncated varint");
                int x = b[i++] & 0xFF; v |= (long) (x & 0x7F) << (7 * k);
                if ((x & 0x80) == 0) return v;
            }
            throw new IllegalStateException("varint longer than 10 bytes");
        }
        long fixed(int n) { if (end - i < n) throw new IllegalStateException("truncated fixed" + 8 * n); long v = 0; for (int k = 0; k < n; k++) v |= (long) (b[i++] & 0xFF) << (8 * k); return v; }
        In len() { long n = varint(); if (n < 0 || n > end - i) throw new IllegalStateException("length past the end"); In s = new In(b, i, i + (int) n); i += (int) n; return s; }
        String str() { In s = len(); return new String(b, s.i, s.end - s.i, StandardCharsets.UTF_8); }
        void skip(int wt) {
            switch (wt) { case VARINT -> varint(); case I64 -> fixed(8); case LEN -> len(); case I32 -> fixed(4);
                default -> throw new IllegalStateException("wire type " + wt + " not supported"); }
        }
    }

    static String decode(byte[] bytes) {
        int id = 0, delta = 0; String name = "", url = null; byte[] blob = null; List<Integer> pages = new ArrayList<>(); boolean urgent = false;
        long size = 0, crc = 0, score = 0, big = 0, offset = 0; Integer retries = null; String[] owner = null; List<String> tags = new ArrayList<>();
        TreeMap<String, Integer> counts = new TreeMap<>();
        In in = new In(bytes, 0, bytes.length);
        while (in.more()) {
            long key = in.varint(); int field = (int) (key >>> 3), wt = (int) (key & 7);
            if (field == 0) throw new IllegalStateException("field number 0");
            switch (field) {
                case 1 -> { if (wt == VARINT) id = (int) in.varint(); else in.skip(wt); }
                case 2 -> { if (wt == LEN) name = in.str(); else in.skip(wt); }
                case 3 -> { if (wt == VARINT) delta = unzigzag32((int) in.varint()); else in.skip(wt); }
                case 4 -> { if (wt == LEN) { In p = in.len(); while (p.more()) pages.add((int) p.varint()); } else if (wt == VARINT) pages.add((int) in.varint()); else in.skip(wt); }
                case 5 -> { if (wt == VARINT) urgent = in.varint() != 0; else in.skip(wt); }
                case 6 -> { if (wt == VARINT) size = in.varint(); else in.skip(wt); }
                case 7 -> { if (wt == I32) crc = in.fixed(4); else in.skip(wt); }
                case 8 -> { if (wt == I64) score = in.fixed(8); else in.skip(wt); }
                case 9 -> { if (wt == LEN) { In s = in.len(); if (owner == null) owner = new String[]{"", "0"};
                                while (s.more()) { long k = s.varint(); int fn = (int) (k >>> 3), w = (int) (k & 7);
                                    if (fn == 1 && w == LEN) owner[0] = s.str(); else if (fn == 2 && w == VARINT) owner[1] = Long.toString(s.varint() & 0xFFFFFFFFL); else s.skip(w); } }
                            else in.skip(wt); }
                case 10 -> { if (wt == LEN) tags.add(in.str()); else in.skip(wt); }
                case 16 -> { if (wt == VARINT) big = in.varint(); else in.skip(wt); }
                case 17 -> { if (wt == VARINT) retries = (int) in.varint(); else in.skip(wt); }
                case 18 -> { if (wt == I64) offset = in.fixed(8); else in.skip(wt); }
                case 19 -> { if (wt == LEN) { In s = in.len(); String k = ""; int val = 0;
                                 while (s.more()) { long t = s.varint(); int fn = (int) (t >>> 3), w = (int) (t & 7);
                                     if (fn == 1 && w == LEN) k = s.str(); else if (fn == 2 && w == VARINT) val = (int) s.varint(); else s.skip(w); }
                                 counts.put(k, val); } else in.skip(wt); }
                case 20 -> { if (wt == LEN) { url = in.str(); blob = null; } else in.skip(wt); }       // oneof: the last one set wins
                case 21 -> { if (wt == LEN) { In s = in.len(); blob = Arrays.copyOfRange(bytes, s.i, s.end); url = null; } else in.skip(wt); }
                default -> in.skip(wt);                                                                // unknown field: skip by its wire type
            }
        }
        StringJoiner sj = new StringJoiner(";");
        if (id != 0) sj.add("id=" + id);
        if (!name.isEmpty()) sj.add("name=" + name);
        if (delta != 0) sj.add("delta=" + delta);
        if (!pages.isEmpty()) sj.add("pages=" + String.join(",", pages.stream().map(String::valueOf).toList()));
        if (urgent) sj.add("urgent=true");
        if (size != 0) sj.add("size=" + size);
        if (crc != 0) sj.add("crc=" + crc);
        if (score != 0) sj.add(String.format("score=0x%016x", score));
        if (owner != null) sj.add("owner=" + owner[0] + "|" + owner[1]);
        if (!tags.isEmpty()) sj.add("tags=" + String.join(",", tags));
        if (big != 0) sj.add("big=" + Long.toUnsignedString(big));
        if (retries != null) sj.add("retries=" + retries);
        if (offset != 0) sj.add("offset=" + offset);
        if (!counts.isEmpty()) { StringJoiner c = new StringJoiner(","); counts.forEach((k, x) -> c.add(k + ":" + x)); sj.add("counts=" + c); }
        if (url != null) sj.add("url=" + url);
        if (blob != null) sj.add("blob=" + HexFormat.of().formatHex(blob));
        return sj.toString();
    }

    static String hex(byte[] b) { if (b.length == 0) return "(empty: 0 bytes)"; StringJoiner sj = new StringJoiner(" "); for (byte x : b) sj.add(String.format("%02x", x & 0xFF)); return sj.toString(); }
    static void show(PrintStream out, String spec) { byte[] b = encode(spec); out.printf("  %-34s %2d B  %s%n", spec.isEmpty() ? "(nothing set)" : spec, b.length, hex(b)); }

    public static void main(String[] a) throws IOException {
        PrintStream out = new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8);
        if (a.length > 0) {
            BufferedReader r = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8)); String l; StringBuilder sb = new StringBuilder();
            while ((l = r.readLine()) != null) {
                if (a[0].equals("encode")) sb.append(HexFormat.of().formatHex(encode(l))).append('\n');
                else { try { sb.append(decode(HexFormat.of().parseHex(l))); } catch (IllegalStateException e) { sb.append("error: ").append(e.getMessage()); } sb.append('\n'); }
            }
            out.print(sb); return;
        }
        out.println("== 1. varints (same cases as protolab.py Section 1) ==");
        for (long v : new long[]{1, 127, 128, 150, 300, 16384, Integer.MAX_VALUE, -1, Integer.MIN_VALUE}) show(out, "id=" + v);
        out.println("== 2. tags and wire types ==");
        for (String s : new String[]{"urgent=true", "crc=1", "score=0x3ff8000000000000", "big=1", "retries=1", "offset=-2"}) show(out, s);
        out.println("== 3. zigzag: n -> (n << 1) ^ (n >> 31) ==");
        for (int n : new int[]{0, -1, 1, -2, 2, -64, 64, Integer.MIN_VALUE, Integer.MAX_VALUE})
            out.printf("  %11d -> zigzag %10s -> %d varint bytes (int32 would need %d) -> back %d%n", n, Integer.toUnsignedString(zigzag32(n)), varintSize(zigzag32(n) & 0xFFFFFFFFL), n == 0 ? 1 : varintSize(n), unzigzag32(zigzag32(n)));
        out.println("== 4. defaults, presence, strings, packed, nested, map, oneof ==");
        for (String s : new String[]{"id=0", "retries=0", "score=0x8000000000000000", "name=வணக்கம்", "name=é", "pages=1,2,300", "pages=-1", "tags=a,bc",
                "owner=v@s.in|3", "owner=|0", "counts=b:2,a:1", "blob=01"}) show(out, s);
        out.println("== 5. varint size by value: (bits + 6) / 7 ==");
        for (long v : new long[]{0, 127, 128, 16383, 16384, 2097151, 2097152, 268435455, 268435456, (1L << 35) - 1, 1L << 35, Long.MAX_VALUE, -1})
            out.printf("  %20s -> %2d byte(s)%n", Long.toUnsignedString(v), varintSize(v));
        out.println("== 6. decoding (unknown fields skipped, wrong wire type skipped, merge on concatenation) ==");
        for (String h : new String[]{"0896011203616263", "0805a0062a", "0a0178", "08011201610802520174", "12016108 07".replace(" ", ""), "20012002", "aa010101a2010178",
                "08", "0896", "1205616 2".replace(" ", ""), "0b", "08ffffffffffffffffffff01", "0001"}) {
            String r; try { r = decode(HexFormat.of().parseHex(h)); } catch (IllegalStateException e) { r = "error: " + e.getMessage(); }
            out.printf("  %-26s -> %s%n", h, r.isEmpty() ? "(all defaults)" : r);
        }
        out.println("== 7. the gRPC message frame: 1 byte compressed flag + 4 bytes big-endian length + the message ==");
        byte[] reply = encode("id=150;name=doc-150;pages=1,2,3"); Out f = new Out(); f.put(0); for (int i = 3; i >= 0; i--) f.put(reply.length >>> (8 * i)); for (byte x : reply) f.put(x);
        out.println("  reply message " + reply.length + " B; frame " + hex(f.toBytes()));
        out.printf("  a 70,000-byte message -> prefix 00 %02x %02x %02x %02x%n", 70000 >>> 24, (70000 >>> 16) & 0xFF, (70000 >>> 8) & 0xFF, 70000 & 0xFF);
        out.println("== 8. inside String.getBytes(UTF_8): the simple version vs the JDK ==");
        int bad = 0, n = 0;
        for (int cp = 0; cp <= Character.MAX_CODE_POINT; cp++) { String t = "a" + Character.toString(cp) + "z"; n++; if (!Arrays.equals(utf8(t), t.getBytes(StandardCharsets.UTF_8))) bad++; }
        for (String t : new String[]{"\uD83D", "x\uDE00y", "\uDE00\uD83D", "\uD83D\uDE00"}) { n++; if (!Arrays.equals(utf8(t), t.getBytes(StandardCharsets.UTF_8))) bad++; }
        out.println("  " + n + " strings (every code point 0..10FFFF incl. lone surrogates, plus 4 surrogate cases): " + bad + " differ");
        out.println("  bytes per character: 'a' " + utf8("a").length + ", 'é' " + utf8("é").length + ", 'வ' " + utf8("வ").length + ", '😀' " + utf8("😀").length + " (\"😀\".length() = " + "😀".length() + " chars)");
        out.println("== 9. the same document as protolab.py Section 10 ==");
        String doc = "id=48213;name=Safety certificate - MV Chennai Star;delta=-3;pages=1,2,3,4,5,6,7,8,9,10,11,12;urgent=true;size=1843200;crc=3735928559;"
                + "score=0x3febd70a3d70a3d7;owner=vicky@solverminds.com|2;tags=safety,imo,expiring;retries=0;counts=views:31,downloads:4;url=s3://dms/48213.pdf";
        byte[] d = encode(doc); out.println("  " + d.length + " B, md5 of the bytes " + md5(d) + "; decodes back to the same spec: " + decode(d).equals(doc.replace("views:31,downloads:4", "downloads:4,views:31")));
    }
    // a simple equivalent of String.getBytes(StandardCharsets.UTF_8): 1 to 4 bytes per code point; a lone surrogate becomes '?' as the JDK does
    static byte[] utf8(String s) {
        Out o = new Out();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i); int cp = c;
            if (Character.isHighSurrogate(c) && i + 1 < s.length() && Character.isLowSurrogate(s.charAt(i + 1))) cp = Character.toCodePoint(c, s.charAt(++i));
            else if (Character.isSurrogate(c)) cp = '?';
            if (cp < 0x80) o.put(cp);
            else if (cp < 0x800) { o.put(0xC0 | cp >> 6); o.put(0x80 | cp & 0x3F); }
            else if (cp < 0x10000) { o.put(0xE0 | cp >> 12); o.put(0x80 | cp >> 6 & 0x3F); o.put(0x80 | cp & 0x3F); }
            else { o.put(0xF0 | cp >> 18); o.put(0x80 | cp >> 12 & 0x3F); o.put(0x80 | cp >> 6 & 0x3F); o.put(0x80 | cp & 0x3F); }
        }
        return o.toBytes();
    }
    static String md5(byte[] b) { try { return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("MD5").digest(b)).substring(0, 8); } catch (Exception e) { throw new RuntimeException(e); } }
}
```

Real output (JDK 21):

```text
== 1. varints (same cases as protolab.py Section 1) ==
  id=1                                2 B  08 01
  id=127                              2 B  08 7f
  id=128                              3 B  08 80 01
  id=150                              3 B  08 96 01
  id=300                              3 B  08 ac 02
  id=16384                            4 B  08 80 80 01
  id=2147483647                       6 B  08 ff ff ff ff 07
  id=-1                              11 B  08 ff ff ff ff ff ff ff ff ff 01
  id=-2147483648                     11 B  08 80 80 80 80 f8 ff ff ff ff 01
== 2. tags and wire types ==
  urgent=true                         2 B  28 01
  crc=1                               5 B  3d 01 00 00 00
  score=0x3ff8000000000000            9 B  41 00 00 00 00 00 00 f8 3f
  big=1                               3 B  80 01 01
  retries=1                           3 B  88 01 01
  offset=-2                          10 B  91 01 fe ff ff ff ff ff ff ff
== 3. zigzag: n -> (n << 1) ^ (n >> 31) ==
            0 -> zigzag          0 -> 1 varint bytes (int32 would need 1) -> back 0
           -1 -> zigzag          1 -> 1 varint bytes (int32 would need 10) -> back -1
            1 -> zigzag          2 -> 1 varint bytes (int32 would need 1) -> back 1
           -2 -> zigzag          3 -> 1 varint bytes (int32 would need 10) -> back -2
            2 -> zigzag          4 -> 1 varint bytes (int32 would need 1) -> back 2
          -64 -> zigzag        127 -> 1 varint bytes (int32 would need 10) -> back -64
           64 -> zigzag        128 -> 2 varint bytes (int32 would need 1) -> back 64
  -2147483648 -> zigzag 4294967295 -> 5 varint bytes (int32 would need 10) -> back -2147483648
   2147483647 -> zigzag 4294967294 -> 5 varint bytes (int32 would need 5) -> back 2147483647
== 4. defaults, presence, strings, packed, nested, map, oneof ==
  id=0                                0 B  (empty: 0 bytes)
  retries=0                           3 B  88 01 00
  score=0x8000000000000000            9 B  41 00 00 00 00 00 00 00 80
  name=வணக்கம்                       23 B  12 15 e0 ae b5 e0 ae a3 e0 ae 95 e0 af 8d e0 ae 95 e0 ae ae e0 af 8d
  name=é                              4 B  12 02 c3 a9
  pages=1,2,300                       6 B  22 04 01 02 ac 02
  pages=-1                           12 B  22 0a ff ff ff ff ff ff ff ff ff 01
  tags=a,bc                           7 B  52 01 61 52 02 62 63
  owner=v@s.in|3                     12 B  4a 0a 0a 06 76 40 73 2e 69 6e 10 03
  owner=|0                            2 B  4a 00
  counts=b:2,a:1                     16 B  9a 01 05 0a 01 61 10 01 9a 01 05 0a 01 62 10 02
  blob=01                             4 B  aa 01 01 01
== 5. varint size by value: (bits + 6) / 7 ==
                     0 ->  1 byte(s)
                   127 ->  1 byte(s)
                   128 ->  2 byte(s)
                 16383 ->  2 byte(s)
                 16384 ->  3 byte(s)
               2097151 ->  3 byte(s)
               2097152 ->  4 byte(s)
             268435455 ->  4 byte(s)
             268435456 ->  5 byte(s)
           34359738367 ->  5 byte(s)
           34359738368 ->  6 byte(s)
   9223372036854775807 ->  9 byte(s)
  18446744073709551615 -> 10 byte(s)
== 6. decoding (unknown fields skipped, wrong wire type skipped, merge on concatenation) ==
  0896011203616263           -> id=150;name=abc
  0805a0062a                 -> id=5
  0a0178                     -> (all defaults)
  08011201610802520174       -> id=2;name=a;tags=t
  1201610807                 -> id=7;name=a
  20012002                   -> pages=1,2
  aa010101a2010178           -> url=x
  08                         -> error: truncated varint
  0896                       -> error: truncated varint
  12056162                   -> error: length past the end
  0b                         -> error: wire type 3 not supported
  08ffffffffffffffffffff01   -> error: varint longer than 10 bytes
  0001                       -> error: field number 0
== 7. the gRPC message frame: 1 byte compressed flag + 4 bytes big-endian length + the message ==
  reply message 17 B; frame 00 00 00 00 11 08 96 01 12 07 64 6f 63 2d 31 35 30 22 03 01 02 03
  a 70,000-byte message -> prefix 00 00 01 11 70
== 8. inside String.getBytes(UTF_8): the simple version vs the JDK ==
  1114116 strings (every code point 0..10FFFF incl. lone surrogates, plus 4 surrogate cases): 0 differ
  bytes per character: 'a' 1, 'é' 2, 'வ' 3, '😀' 4 ("😀".length() = 2 chars)
== 9. the same document as protolab.py Section 10 ==
  180 B, md5 of the bytes d3872174; decodes back to the same spec: true
```

**Reading the output:**
- Sections 1, 2 and 4 print **the same bytes** as the real library in `protolab.py` (compare line by line); Section 9's document is the same 180 bytes (md5 of the bytes `d3872174`, equal to the library's file).
- Section 3: zigzag turns −2³¹ into 4,294,967,295 (a 5-byte varint) and back.
- Section 6: the decoder skips unknown field 100 and the LEN value sent for the VARINT field `id`, merges `b1 + b2` (`id=2;name=a;tags=t`), accepts reverse order and unpacked pages, lets the last `oneof` member win (`url=x` after `blob`), and reports the same corrupt inputs as errors.
- Section 7 builds the gRPC frame `00 00 00 00 11 ...`, byte for byte the `DATA` frame captured in Section 1 of the gRPC session (Section 12).

**How the lab works:**
- `Out.varint`: `while (v > 0x7F unsigned) { write (v & 0x7F) | 0x80; v >>>= 7; } write v`. It uses `Long.compareUnsigned` and `>>>` (unsigned shift) so `uint64` values above 2⁶³ and negative `int32`s work. With a signed `>` comparison, a negative number would stop after one byte; with `>>` it would never reach 0 and loop forever.
- `tag(field, wt)` computes `((long) field << 3) | wt`. Field numbers go up to 2²⁹ − 1, so `field << 3` can exceed `Integer.MAX_VALUE`: in an `int` it would overflow into a negative number (practice C4).
- `In.varint` stops with an error after 10 bytes, at the end of input, and `In.len` checks the length against the remaining bytes, so a corrupt length can't make it read past the end or allocate a huge array.
- Cost: encoding and decoding are **O(n)** in the message size, with O(n) extra space for the output. Each varint is O(1) (at most 10 bytes).

**Java inside 1: `String.getBytes(StandardCharsets.UTF_8)`** (protobuf strings are UTF-8 on the wire). Inside JDK 21 (`String.encodeUTF8`, read from the OpenJDK jdk21u sources): a `String` stores either **LATIN1** bytes (1 byte per char, when every char is ≤ U+00FF) or **UTF16** (2 bytes per char). For LATIN1 with no byte ≥ 0x80 (pure ASCII) it just **clones the array**; otherwise each char ≥ 0x80 becomes 2 bytes. For UTF16 (`encodeUTF8_UTF16`) it allocates `length × 3` bytes (the worst case), runs an ASCII fast loop, then writes 1, 2 or 3 bytes per char, combines a high and a low **surrogate** into one code point written as 4 bytes, and writes `?` for a lone surrogate; finally `Arrays.copyOf` trims the array. Time **O(n)**, space **O(n)** (up to 3n before trimming). The simple equivalent `utf8()` in the lab (1 to 4 bytes per code point, `?` for a lone surrogate) was compared with the JDK on **every code point from 0 to 10FFFF** plus 4 surrogate cases: **0 differ** (Section 8). Consequence for protobuf: `"😀".length()` is 2 chars but 4 bytes on the wire; the length prefix is always in bytes.

**Java inside 2: `Long.numberOfLeadingZeros`** (the lab's `varintSize`). Inside JDK 21: `Long.numberOfLeadingZeros(i)` checks the high 32 bits; if they are 0 it returns `32 + Integer.numberOfLeadingZeros(low)`, else `Integer.numberOfLeadingZeros(high)`. `Integer.numberOfLeadingZeros` is a binary search: start at 31 and test `i >= 1 << 16`, `1 << 8`, `1 << 4`, `1 << 2`, shifting right each time, then subtract `i >>> 1`. O(1) (4 steps), O(1) space, and HotSpot usually replaces the call with one CPU instruction (`LZCNT`), from memory. Simple equivalent: `int n = 0; for (long b = 1L << 63; b != 0 && (i & b) == 0; b >>>= 1) n++;` (O(64)). Then a varint needs `(64 − leadingZeros + 6) / 7` bytes, and 1 byte for 0.

**The independent check** (`xcheck.py`, run with the real library):

```python
# Independent check of ProtoLab.java against the REAL protobuf library (Python, upb) -- run with /tmp/d12venv/bin/python
# xcheck.py         -> encode: Java bytes vs SerializeToString(deterministic=True); decode: Java vs the library's parse of
#                      shuffled field order + unknown fields + unpacked repeated fields
# xcheck.py damage  -> test of the test: spoils every 100th Java answer, the check must count exactly those
import sys, random, struct, subprocess, tempfile, shutil
sys.path.insert(0, '/tmp/d12gen'); import dms_pb2 as pb
R = random.Random(2212); N = 3000; DAMAGE = len(sys.argv) > 1
ALPHA = 'abcXYZ09 -_./@வணக்கம்é😀'
def s(k=6): return ''.join(R.choice(ALPHA) for _ in range(R.randint(0, k)))
def i32(): return R.choice([0, 1, -1, 127, 128, 2**31 - 1, -2**31, R.randint(-2**31, 2**31 - 1), R.randint(-300, 300)])
def i64(): return R.choice([0, 1, -1, 2**63 - 1, -2**63, R.randint(-2**63, 2**63 - 1), R.randint(-10**6, 10**6)])
def dbl(): return R.choice([0.0, -0.0, 1.5, float('inf'), -float('inf'), R.uniform(-1e6, 1e6), R.random() * 1e-300])
def gen():
    f = {}
    if R.random() < .6: f['id'] = i32()
    if R.random() < .5: f['name'] = s()
    if R.random() < .5: f['delta'] = i32()
    if R.random() < .4: f['pages'] = [i32() for _ in range(R.randint(1, 5))]
    if R.random() < .4: f['urgent'] = R.random() < .5
    if R.random() < .4: f['size'] = i64()
    if R.random() < .3: f['crc'] = R.choice([0, 1, 2**32 - 1, R.randint(0, 2**32 - 1)])
    if R.random() < .4: f['score'] = dbl()
    if R.random() < .4: f['owner'] = (s(), R.choice([0, 1, 2**32 - 1, R.randint(0, 999)]))
    if R.random() < .4: f['tags'] = [s(3) for _ in range(R.randint(1, 3))]
    if R.random() < .3: f['big'] = R.choice([0, 1, 2**64 - 1, 2**63, R.randint(0, 2**64 - 1)])
    if R.random() < .3: f['retries'] = i32()
    if R.random() < .3: f['offset'] = i64()
    if R.random() < .3: f['counts'] = {s(3): i32() for _ in range(R.randint(1, 3))}
    r = R.random()
    if r < .2: f['url'] = s()
    elif r < .4: f['blob'] = bytes(R.randint(0, 255) for _ in range(R.randint(0, 4)))
    return f
def bits(x): return struct.unpack('<Q', struct.pack('<d', x))[0]
def spec(f):                                    # the generator's dict -> the Java encoder's input (defaults included on purpose)
    out = []
    for k, v in f.items():
        if k in ('pages',): out.append(k + '=' + ','.join(map(str, v)))
        elif k == 'urgent': out.append(k + '=' + ('true' if v else 'false'))
        elif k == 'score': out.append(f'score=0x{bits(v):016x}')
        elif k == 'owner': out.append(f'owner={v[0]}|{v[1]}')
        elif k == 'tags': out.append('tags=' + ','.join(v))
        elif k == 'counts': out.append('counts=' + ','.join(f'{a}:{b}' for a, b in v.items()))
        elif k == 'blob': out.append('blob=' + v.hex())
        else: out.append(f'{k}={v}')
    R.shuffle(out); return ';'.join(out)
def msg(f):
    m = pb.Doc()
    for k, v in f.items():
        if k == 'owner': m.owner.email, m.owner.level = v; m.owner.SetInParent()
        elif k in ('pages', 'tags'): getattr(m, k).extend(v)
        elif k == 'counts': m.counts.update(v)
        else: setattr(m, k, v)
    return m
def canon(m):                                   # the library's parsed message -> the canonical spec, read through the library's API
    o = []
    if m.id: o.append(f'id={m.id}')
    if m.name: o.append(f'name={m.name}')
    if m.delta: o.append(f'delta={m.delta}')
    if len(m.pages): o.append('pages=' + ','.join(map(str, m.pages)))
    if m.urgent: o.append('urgent=true')
    if m.size: o.append(f'size={m.size}')
    if m.crc: o.append(f'crc={m.crc}')
    if bits(m.score): o.append(f'score=0x{bits(m.score):016x}')
    if m.HasField('owner'): o.append(f'owner={m.owner.email}|{m.owner.level}')
    if len(m.tags): o.append('tags=' + ','.join(m.tags))
    if m.big: o.append(f'big={m.big}')
    if m.HasField('retries'): o.append(f'retries={m.retries}')
    if m.offset: o.append(f'offset={m.offset}')
    if len(m.counts): o.append('counts=' + ','.join(f'{k}:{m.counts[k]}' for k in sorted(m.counts, key=lambda k: k.encode('utf-16-be'))))
    w = m.WhichOneof('source')
    if w == 'url': o.append(f'url={m.url}')
    if w == 'blob': o.append(f'blob={m.blob.hex()}')
    return ';'.join(o)
def vb(v):                                      # a varint, written independently of the library (for the unknown and unpacked fields)
    v &= 2**64 - 1; b = bytearray()
    while True:
        b.append((v & 0x7F) | (0x80 if v > 0x7F else 0)); v >>= 7
        if not b[-1] & 0x80: return bytes(b)
def scramble(m):                                # one segment per field, in random order, plus unknown fields; pages sometimes unpacked
    segs = []
    for fd, v in m.ListFields():
        one = pb.Doc(); 
        if fd.name == 'pages' and R.random() < .5: segs.append(b''.join(vb(0x20) + vb(x) for x in v)); continue
        if fd.message_type and fd.name != 'counts': getattr(one, fd.name).CopyFrom(v)
        elif fd.name in ('pages', 'tags'): getattr(one, fd.name).extend(v)
        elif fd.name == 'counts': one.counts.update(v)
        else: setattr(one, fd.name, v)
        segs.append(one.SerializeToString())
    for _ in range(R.randint(0, 2)):
        fn = R.randint(22, 3000); wt = R.choice([0, 1, 2, 5]); t = vb(fn << 3 | wt)
        segs.append(t + {0: vb(R.randint(0, 2**64 - 1)), 1: bytes(8), 2: vb(3) + b'xyz', 5: bytes(4)}[wt])
    if m.WhichOneof('source') is None: R.shuffle(segs)
    else: o = segs.pop([i for i, (fd, _) in enumerate(m.ListFields()) if fd.name in ('url', 'blob')][0]); R.shuffle(segs); segs.append(o)
    return b''.join(segs)

d = tempfile.mkdtemp(); subprocess.run(['javac', '-Xlint:none', '-d', d, 'ProtoLab.java'], check=True)
def java(mode, lines):
    out = subprocess.run(['java', '-cp', d, 'ProtoLab', mode], input=('\n'.join(lines) + '\n').encode(), capture_output=True, check=True).stdout.decode().split('\n')[:len(lines)]
    return [('X' + x if DAMAGE and i % 100 == 7 else x) for i, x in enumerate(out)]
fs = [gen() for _ in range(N)]; ms = [msg(f) for f in fs]
enc = java('encode', [spec(f) for f in fs]); lib = [m.SerializeToString(deterministic=True).hex() for m in ms]
bad = [i for i in range(N) if enc[i] != lib[i]]
print(f'encode: {N} random Doc messages, Java bytes vs REAL protobuf (upb) bytes: {len(bad)} differ' + (f' (first: {spec(fs[bad[0]])} | java {enc[bad[0]]} | lib {lib[bad[0]]})' if bad and not DAMAGE else ''))
raw = [scramble(m) for m in ms]; lp = [canon(pb.Doc.FromString(b)) for b in raw]; dec = java('decode', [b.hex() for b in raw])
bad2 = [i for i in range(N) if dec[i] != lp[i]]
print(f'decode: {N} scrambled byte strings (random field order, unknown fields, unpacked pages), Java vs the REAL library parse: {len(bad2)} differ' + (f' (first: {raw[bad2[0]].hex()} | java {dec[bad2[0]]} | lib {lp[bad2[0]]})' if bad2 and not DAMAGE else ''))
same = sum(canon(m) == lp[i] for i, m in enumerate(ms)); print(f'        the library itself: scrambled bytes parse to the same message as the originals on {same} of {N}')
nonempty = sum(bool(b) for b in lib); neg = sum(any(k in f and isinstance(f[k], int) and f[k] < 0 for k in ('id',)) for f in fs)
mk = [list(f['counts']) for f in fs if len(f.get('counts', {})) > 1]; pre = sum(any(a != b and b.startswith(a) for a in k for b in k) for k in mk)
print(f'        coverage: {len(mk)} maps with 2+ keys ({pre} where one key is a prefix of another), {nonempty} non-empty encodings, {neg} with a negative int32 id, {sum("😀" in spec(f) for f in fs)} with a 4-byte UTF-8 character')
shutil.rmtree(d)
```

Real output (the second block is the same script run with `damage`, which spoils every 100th Java answer):

```text
encode: 3000 random Doc messages, Java bytes vs REAL protobuf (upb) bytes: 0 differ
decode: 3000 scrambled byte strings (random field order, unknown fields, unpacked pages), Java vs the REAL library parse: 0 differ
        the library itself: scrambled bytes parse to the same message as the originals on 3000 of 3000
        coverage: 563 maps with 2+ keys (286 where one key is a prefix of another), 2999 non-empty encodings, 601 with a negative int32 id, 594 with a 4-byte UTF-8 character

encode: 3000 random Doc messages, Java bytes vs REAL protobuf (upb) bytes: 30 differ
decode: 3000 scrambled byte strings (random field order, unknown fields, unpacked pages), Java vs the REAL library parse: 30 differ
        the library itself: scrambled bytes parse to the same message as the originals on 3000 of 3000
        coverage: 563 maps with 2+ keys (286 where one key is a prefix of another), 2999 non-empty encodings, 601 with a negative int32 id, 594 with a 4-byte UTF-8 character
```

## 12. The real gRPC session

`grpclab.py`:

```python
# Dev Essentials Day 12: a REAL gRPC server and client (grpcio, Python) on localhost, plus a byte-capturing TCP proxy
# that decodes the HTTP/2 frames (HPACK headers with the hpack library) so the gRPC wire format is seen, not described.
# run: /tmp/d12venv/bin/python grpclab.py
import sys, time, socket, threading, struct
sys.path.insert(0, '/tmp/d12gen')
from concurrent import futures
import grpc, hpack, dms_pb2 as pb, dms_pb2_grpc as rpc

class DocService(rpc.DocServiceServicer):
    def GetDoc(self, req, ctx):
        md = dict(ctx.invocation_metadata())
        if md.get('authorization') != 'Bearer t0k3n': ctx.abort(grpc.StatusCode.UNAUTHENTICATED, 'missing or bad token')
        if req.id == 7: time.sleep(0.5)                                   # a slow call, to meet a deadline
        if req.id == 404: ctx.abort(grpc.StatusCode.NOT_FOUND, f'doc {req.id} not found')
        if req.id < 0: ctx.abort(grpc.StatusCode.INVALID_ARGUMENT, 'id must be positive')
        ctx.set_trailing_metadata([('x-served-by', 'dms-1')])
        return pb.Doc(id=req.id, name=f'doc-{req.id}', pages=[1, 2, 3])
    def ListPages(self, req, ctx):
        for n in range(1, req.count + 1):
            if not ctx.is_active(): return
            yield pb.Page(doc_id=req.id, number=n)
    def Upload(self, it, ctx):
        c = b = 0
        for ch in it: c += 1; b += len(ch.data)
        return pb.UploadSummary(chunks=c, bytes=b)
    def Chat(self, it, ctx):
        for note in it: yield pb.Note(text=note.text.upper())

server = grpc.server(futures.ThreadPoolExecutor(max_workers=4)); rpc.add_DocServiceServicer_to_server(DocService(), server)
port = server.add_insecure_port('127.0.0.1:0'); server.start()

# --- the proxy: forwards bytes both ways and keeps a copy ---
cap = {'c2s': bytearray(), 's2c': bytearray()}
lsock = socket.socket(); lsock.bind(('127.0.0.1', 0)); lsock.listen(1); pport = lsock.getsockname()[1]
def pump(a, b, key):
    while True:
        try: d = a.recv(65536)
        except OSError: break
        if not d: break
        cap[key] += d
        try: b.sendall(d)
        except OSError: break
def accept():
    c, _ = lsock.accept(); s = socket.create_connection(('127.0.0.1', port))
    threading.Thread(target=pump, args=(c, s, 'c2s'), daemon=True).start(); threading.Thread(target=pump, args=(s, c, 's2c'), daemon=True).start()
threading.Thread(target=accept, daemon=True).start()

FT = {0: 'DATA', 1: 'HEADERS', 3: 'RST_STREAM', 4: 'SETTINGS', 6: 'PING', 7: 'GOAWAY', 8: 'WINDOW_UPDATE'}
def frames(buf, client):
    i = 24 if client else 0
    if client: assert bytes(buf[:24]) == b'PRI * HTTP/2.0\r\n\r\nSM\r\n\r\n'
    out = []
    while i + 9 <= len(buf):
        ln = int.from_bytes(buf[i:i + 3], 'big'); t, fl = buf[i + 3], buf[i + 4]; sid = int.from_bytes(buf[i + 5:i + 9], 'big') & 0x7FFFFFFF
        out.append((t, fl, sid, bytes(buf[i + 9:i + 9 + ln]))); i += 9 + ln
    return out
def dump(key, client):
    dec = hpack.Decoder(); print(f'  {"client -> server" if client else "server -> client"}' + (' (after the 24-byte preface "PRI * HTTP/2.0\\r\\n\\r\\nSM\\r\\n\\r\\n")' if client else ''))
    for t, fl, sid, p in frames(cap[key], client):
        if t == 1:
            hs = dec.decode(p); end = ' END_STREAM' if fl & 1 else ''
            hs = [(k, 'grpc-python/... (version removed)' if k == 'user-agent' else ('127.0.0.1:<proxy port>' if k == ':authority' else ('<n>m (remaining ms; value varies)' if k == 'grpc-timeout' else v))) for k, v in hs]
            print(f'    HEADERS stream {sid}{end}' + (' (trailers)' if end and not client else '')); [print(f'      {k}: {v}') for k, v in hs]
        elif t == 0 and p:
            flag, ln = p[0], int.from_bytes(p[1:5], 'big'); msg = p[5:5 + ln]
            print(f'    DATA stream {sid}{" END_STREAM" if fl & 1 else ""}: {len(p)} bytes = gRPC prefix {p[:5].hex(" ")} (compressed={flag}, length={ln}) + message {msg.hex(" ")}')
        elif t == 0: print(f'    DATA stream {sid} END_STREAM (empty)')
        elif t == 3: print(f'    RST_STREAM stream {sid}')
    kinds = sorted({FT.get(t, str(t)) for t, *_ in frames(cap[key], client)} - {'HEADERS', 'DATA'})
    print('    (also on the connection, not shown: ' + ', '.join(kinds) + ')')

print('grpcio', grpc.__version__, '| hpack', hpack.__version__)
print('== 1. one unary call, captured on the wire ==')
opts = [('grpc.http2.bdp_probe', 0), ('grpc.primary_user_agent', '')]
with grpc.insecure_channel(f'127.0.0.1:{pport}', options=opts) as ch:
    stub = rpc.DocServiceStub(ch)
    doc, call = stub.GetDoc.with_call(pb.GetDocRequest(id=150), timeout=5, metadata=[('authorization', 'Bearer t0k3n')])
    print('  reply:', doc.id, doc.name, list(doc.pages), '| code', call.code().name, '| trailing', [tuple(m) for m in call.trailing_metadata()])
time.sleep(0.3)
dump('c2s', True); dump('s2c', False)

with grpc.insecure_channel(f'127.0.0.1:{port}') as ch:
    stub = rpc.DocServiceStub(ch); auth = [('authorization', 'Bearer t0k3n')]
    print('== 2. status codes: errors are trailers, not HTTP status ==')
    print('  all codes in grpcio:', ', '.join(f'{c.value[0]} {c.name}' for c in grpc.StatusCode))
    for i, md, to in [(404, auth, 5), (-1, auth, 5), (1, [], 5), (7, auth, 0.1)]:
        try: stub.GetDoc(pb.GetDocRequest(id=i), metadata=md, timeout=to); print('  ok?')
        except grpc.RpcError as e: print(f'  GetDoc(id={i}, token={"yes" if md else "no"}, timeout={to}s) -> {e.code().name} ({e.code().value[0]}): {e.details()}')
    print('== 3. server streaming ==')
    print('  ListPages(id=9, count=4) ->', [(p.doc_id, p.number) for p in stub.ListPages(pb.ListPagesRequest(id=9, count=4), timeout=5)])
    it = stub.ListPages(pb.ListPagesRequest(id=9, count=1000), timeout=5); got = [next(it).number for _ in range(2)]; it.cancel()
    try: next(it)
    except grpc.RpcError as e: print('  read 2 of 1000, then cancel ->', got, e.code().name)
    print('== 4. client streaming ==')
    s = stub.Upload(iter([pb.Chunk(data=b'x' * n) for n in (1000, 1000, 500)]), timeout=5); print('  Upload(3 chunks) -> chunks', s.chunks, 'bytes', s.bytes)
    s = stub.Upload(iter([]), timeout=5); print('  Upload(no chunks) -> chunks', s.chunks, 'bytes', s.bytes)
    print('== 5. bidirectional streaming ==')
    print('  Chat(hi, vanakkam, bye) ->', [n.text for n in stub.Chat(iter([pb.Note(text=t) for t in ('hi', 'vanakkam', 'bye')]), timeout=5)])
    print('== 6. a method the server does not have ==')
    try: ch.unary_unary('/dms.v1.DocService/Delete')(b'', timeout=5)
    except grpc.RpcError as e: print('  /dms.v1.DocService/Delete ->', e.code().name, '|', e.details())
    print('== 7. garbage bytes as a request ==')
    try: ch.unary_unary('/dms.v1.DocService/GetDoc')(bytes.fromhex('08 96'), timeout=5, metadata=auth)
    except grpc.RpcError as e: print('  GetDoc(08 96) ->', e.code().name)
server.stop(0)
```

Real output (grpcio 1.86.0, localhost, 9 Dec 2026):

```text
grpcio 1.86.0 | hpack 4.2.0
== 1. one unary call, captured on the wire ==
  reply: 150 doc-150 [1, 2, 3] | code OK | trailing [('x-served-by', 'dms-1')]
  client -> server (after the 24-byte preface "PRI * HTTP/2.0\r\n\r\nSM\r\n\r\n")
    HEADERS stream 1
      :path: /dms.v1.DocService/GetDoc
      :authority: 127.0.0.1:<proxy port>
      :method: POST
      :scheme: http
      content-type: application/grpc
      te: trailers
      grpc-accept-encoding: identity, deflate, gzip
      grpc-timeout: <n>m (remaining ms; value varies)
      user-agent: grpc-python/... (version removed)
      authorization: Bearer t0k3n
    DATA stream 1 END_STREAM: 8 bytes = gRPC prefix 00 00 00 00 03 (compressed=0, length=3) + message 08 96 01
    (also on the connection, not shown: PING, SETTINGS, WINDOW_UPDATE)
  server -> client
    HEADERS stream 1
      :status: 200
      content-type: application/grpc
      grpc-accept-encoding: identity, deflate, gzip
    DATA stream 1: 22 bytes = gRPC prefix 00 00 00 00 11 (compressed=0, length=17) + message 08 96 01 12 07 64 6f 63 2d 31 35 30 22 03 01 02 03
    HEADERS stream 1 END_STREAM (trailers)
      grpc-status: 0
      grpc-message: 
      x-served-by: dms-1
    (also on the connection, not shown: PING, SETTINGS, WINDOW_UPDATE)
== 2. status codes: errors are trailers, not HTTP status ==
  all codes in grpcio: 0 OK, 1 CANCELLED, 2 UNKNOWN, 3 INVALID_ARGUMENT, 4 DEADLINE_EXCEEDED, 5 NOT_FOUND, 6 ALREADY_EXISTS, 7 PERMISSION_DENIED, 8 RESOURCE_EXHAUSTED, 9 FAILED_PRECONDITION, 10 ABORTED, 11 OUT_OF_RANGE, 12 UNIMPLEMENTED, 13 INTERNAL, 14 UNAVAILABLE, 15 DATA_LOSS, 16 UNAUTHENTICATED
  GetDoc(id=404, token=yes, timeout=5s) -> NOT_FOUND (5): doc 404 not found
  GetDoc(id=-1, token=yes, timeout=5s) -> INVALID_ARGUMENT (3): id must be positive
  GetDoc(id=1, token=no, timeout=5s) -> UNAUTHENTICATED (16): missing or bad token
  GetDoc(id=7, token=yes, timeout=0.1s) -> DEADLINE_EXCEEDED (4): Deadline Exceeded
== 3. server streaming ==
  ListPages(id=9, count=4) -> [(9, 1), (9, 2), (9, 3), (9, 4)]
  read 2 of 1000, then cancel -> [1, 2] CANCELLED
== 4. client streaming ==
  Upload(3 chunks) -> chunks 3 bytes 2500
  Upload(no chunks) -> chunks 0 bytes 0
== 5. bidirectional streaming ==
  Chat(hi, vanakkam, bye) -> ['HI', 'VANAKKAM', 'BYE']
== 6. a method the server does not have ==
  /dms.v1.DocService/Delete -> UNIMPLEMENTED | Method not found!
== 7. garbage bytes as a request ==
  GetDoc(08 96) -> INTERNAL
```

**Reading the output:**
- **Section 1** is the HTTP/2 conversation of one call (explained in Section 8 above). The request `DATA` is 8 bytes: 5 of gRPC prefix, 3 of protobuf. The reply's error status, if any, would be in the trailer `grpc-status`, not in `:status` (still 200).
- **Section 2:** four failures, four different codes; the deadline one took 0.1 s, not 0.5 s, because the client gave up at its deadline.
- **Section 3:** after `cancel()` the next read raises `CANCELLED`, and the server's `ctx.is_active()` check lets it stop producing the remaining 998 pages.
- **Sections 6 and 7:** an unknown method → `UNIMPLEMENTED`; bytes the server can't parse → `INTERNAL` in grpcio (another implementation may choose differently; don't depend on it).

## 13. Common mistakes
- Reusing or renumbering field numbers, or deleting a field without `reserved`.
- `int32` for values that are often negative (10 bytes each): use `sint32`.
- Treating 0 / `""` as "not provided" when it is a real value: use `optional` or a wrapper.
- Comparing or hashing serialised bytes to check equality (map order and unknown fields make bytes differ).
- No deadline on calls, or a deadline created once and reused (`withDeadlineAfter` in a field).
- Retrying `DEADLINE_EXCEEDED` on a non-idempotent write (the first attempt may have succeeded).
- One `ManagedChannel` per request (expensive) instead of one per target.
- Expecting a Kubernetes `ClusterIP` Service to spread gRPC calls across pods.
- Throwing raw exceptions from server methods (clients see `UNKNOWN`), or putting stack traces in status messages.
- Sending a 50 MB file as one message (over the 4 MB default limit) instead of streaming chunks.
- Changing `package` or method names in a "small refactor" (the URL path changes, every old client gets `UNIMPLEMENTED`).
- Assuming `string` length in characters (`String.length()`) equals bytes on the wire.
- Using gRPC for a public browser API without planning gRPC-Web or transcoding.

## 14. Every-corner checklist
- [ ] I can write a `.proto` with messages, enums (0 = UNSPECIFIED), `repeated`, `map`, `oneof`, `optional`, a versioned package and a service with all four kinds of method.
- [ ] I can encode and decode a varint, a zigzag number and a tag by hand, and say the four wire types in use.
- [ ] I can say which values are not sent in proto3 and how `optional`, messages and `oneof` give presence.
- [ ] I know which schema changes are safe (add, reserve, rename on the wire) and which break (renumber, int32 ↔ sint32, scalar ↔ message, package rename), and that wrong wire types fail silently.
- [ ] I can explain a gRPC call on HTTP/2: path, `content-type`, `te: trailers`, `grpc-timeout`, the 5-byte prefix, `grpc-status` in trailers.
- [ ] I know the main status codes and which ones are retryable.
- [ ] I set deadlines per call and propagate them; I make retried writes idempotent.
- [ ] I can explain why gRPC needs client-side or L7 load balancing on Kubernetes.
- [ ] I can sketch a grpc-java server and client with the stub types, and say how Spring Boot wires them.
- [ ] I can say when to choose REST, GraphQL (Day 13) or gRPC.

## 15. Interview questions with answers
1. **gRPC vs REST?** gRPC: typed `.proto` contract, generated clients, binary protobuf, HTTP/2 streams and streaming, best service-to-service. REST: JSON over HTTP, readable, cacheable, browser-native, best for public APIs.
2. **Why is protobuf smaller than JSON?** Field numbers instead of names, varints for small numbers, no quotes or separators, defaults not sent. The sample document was 180 B vs 373 B.
3. **What is a varint?** 7 data bits per byte, low bits first, top bit = more bytes follow; 150 is `96 01`.
4. **Why `sint32`?** `int32` sign-extends negatives to 10 bytes; zigzag maps −1 to 1, so small negatives stay 1–2 bytes.
5. **What is in a field tag?** `(field number << 3) | wire type`, as a varint; fields 1–15 fit in one byte.
6. **Can I rename a field? Change its number?** Rename: safe for binary (only numbers are sent) but breaks JSON and code. Number: never; reserve old numbers.
7. **What happens to a field the server doesn't know?** It's skipped using its wire type, usually kept as an unknown field and re-serialised; the call doesn't fail.
8. **How do you tell 0 from "not set" in proto3?** `optional` (has-methods), a wrapper type, a message field or a `oneof`; plain scalars can't.
9. **The four kinds of gRPC call?** Unary, server streaming, client streaming, bidirectional streaming.
10. **What is a deadline and why set one?** An absolute time limit sent with the call and passed on to downstream calls; without it, stuck calls hold resources forever and failures cascade.
11. **Why does gRPC load balancing break on Kubernetes?** A Service balances connections, gRPC multiplexes all calls on one long-lived connection; use a headless Service with client-side `round_robin`, or an L7 proxy/mesh.
12. **How are gRPC errors sent?** A status code and message in HTTP/2 trailers (`grpc-status`, `grpc-message`), with HTTP status usually 200; rich details in `grpc-status-details-bin`.

## 16. Scenario-based questions
1. **The DMS search service is moved to gRPC; after scaling from 3 to 6 pods, the new pods get no traffic.** Long-lived connections: headless Service plus `round_robin`, or Istio/Linkerd; add `maxConnectionAge` on the server.
2. **A new field `retentionDays` (number 22) is added; old clients keep working, but the new server reads 0 for every old document.** Expected: old clients never send it, and 0 means "not sent". If 0 is a valid value, make it `optional` and treat "not set" explicitly.
3. **Someone changed `int32 id = 1` to `string id = 1` in the shared `.proto`.** Old binaries send a VARINT, new ones expect LEN: values silently become defaults/unknown fields. Revert; add a new field (`string doc_key = 23`) and migrate; add `buf breaking` to CI.
4. **Uploading a 200 MB ship drawing over gRPC fails with `RESOURCE_EXHAUSTED`.** Over the message size limit: client streaming with 64 KB chunks and a checksum, or upload to S3 with a presigned URL and send the key.
5. **A payment-like "approve document" call times out and the client retries; the document is approved twice.** `DEADLINE_EXCEEDED` doesn't mean "not done". Add an idempotency key (request id) checked by the server; retry only idempotent methods automatically.
6. **The Angular frontend needs to call the gRPC service.** gRPC-Web through Envoy, or transcoding (`google.api.http` annotations) to a REST/JSON endpoint; or keep a REST BFF in front.
7. **A team caches responses by hashing the serialised request bytes, and the cache hit rate is lower than expected.** Map order and unknown fields make equal messages serialise differently; build the key from the parsed fields instead.
8. **Calls fail instantly with `DEADLINE_EXCEEDED` a few seconds after startup.** The stub was stored with `withDeadlineAfter` once; apply the deadline per call.
9. **Clients get `UNKNOWN` with no message on every server bug.** Uncaught exceptions: add an interceptor/exception handler that maps domain exceptions to `NOT_FOUND`, `INVALID_ARGUMENT`, `FAILED_PRECONDITION`, and logs the rest as `INTERNAL`.
10. **Live vessel positions must be pushed to an operations screen every few seconds.** Server streaming (or bidi if the screen changes its filter); keepalive pings; reconnect with backoff and resume from the last sequence number.

## 17. Practice tasks
- In `protolab.py`, encode `id = -5` and `delta = -5` and explain the byte counts.
- Write the bytes of `Doc{id: 1, tags: ["x"], big: 2}` by hand, then check with `ProtoLab.encode`.
- Take the `--decode_raw` output in Section 7 and say which fields an old client without the schema would misread, and how.
- Add a `reserved` line to `dms.proto` for a deleted field 6 and rerun protoc to see it compile.
- Sketch the grpc-java client for `ListPages` with a 5-second deadline and cancellation after 10 pages.
- The practice set: [day-12-practice-problems.md](day-12-practice-problems.md).

## 18. Quick revision
- protobuf = schema + binary format; gRPC = RPC over HTTP/2 with protobuf messages.
- Tag = `(field << 3) | wire type`; wire types 0 VARINT, 1 I64, 2 LEN, 5 I32; fields 1–15 = 1-byte tag.
- Varint: 7 bits per byte, low first, top bit = more; 150 → `96 01`; negative `int32` → 10 bytes; `sint32` zigzag → small.
- proto3: defaults not sent; `optional`/messages/`oneof` have presence; unknown fields skipped and kept; wrong wire type fails silently.
- Evolve: add fields, reserve deleted numbers, never renumber or change incompatible types; deterministic ≠ canonical.
- gRPC call: `POST /package.Service/Method`, `application/grpc`, 5-byte prefix (flag + big-endian length), status in trailers.
- Four kinds: unary, server stream, client stream, bidi. Always set per-call deadlines; retry only `UNAVAILABLE` (and idempotent calls).
- Kubernetes: Services balance connections, not calls: headless + round_robin, or a mesh.
- **Next:** Day 13, GraphQL.
