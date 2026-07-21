# AccessGuard RAG

A permission-aware, multi-tenant RAG platform: retrieval respects
document-level and group-level access control in real time, enforced at
query time — not in the UI, not as a post-filter, not as an afterthought.
Six independently deployable microservices, built incrementally over six
weeks, each with its own tests proving the claim in this document, not just
asserting it.

This README is written as a security review would want it: a direct answer
to the one question that matters, the actual mechanism behind it, and an
honest account of what this system does not yet do.

---

## The question a security review will ask

> **How do you guarantee the LLM won't leak a document the user can't see?**

Short answer: the language model is never given a chance to. Every layer
between a query and an answer is built so that inaccessible content cannot
reach the model as context in the first place — not filtered out after the
fact, not trusted to a prompt instruction, not dependent on the model
"deciding" to withhold something it already read.

### 1. Pre-filtering, not post-filtering, at the OpenSearch query level

The retrieval query ([`ChunkSearchService`](retrieval-service/src/main/java/com/accessguard/retrieval/search/ChunkSearchService.java))
puts the ACL check *inside* the k-NN query's own `filter` parameter, not
wrapped around it:

```json
{
  "query": {
    "knn": {
      "embedding": {
        "vector": [...],
        "k": 5,
        "filter": {
          "bool": {
            "filter": [
              { "term":  { "tenant_id": "..." } },
              { "terms": { "allowed_principal_ids": ["user-id", "group-id-1", "..."] } }
            ],
            "must_not": [
              { "terms": { "denied_principal_ids": ["user-id", "group-id-1", "..."] } }
            ]
          }
        }
      }
    }
  }
}
```

This distinction is the whole point. A `bool` query that *wraps* a `knn`
clause computes the global top-K first and only discards disallowed hits
afterward — that's post-filtering wearing a filter's clothes: inaccessible
chunks still get scored, still consume the K budget, and a caller with
almost no accessible content can end up with an empty or starved result set
even when relevant *accessible* content exists further down the ranking.
Putting the filter inside `knn.filter` means OpenSearch computes the top-K
**only** over chunks the caller is already allowed to see. A chunk the user
can't access is never scored, never ranked, and never has a chance to be
selected — it doesn't get filtered out later, because it was never a
candidate.

### 2. Tenant boundary as defense in depth

`tenant_id` is checked as its own hard `term` filter, entirely separate from
principal-level matching. This is deliberate redundancy: if a bug in
principal-set resolution ever produced a wrong or leaked principal ID, the
tenant filter still can't be bypassed by it — a principal ID accidentally
shared across tenants (verified directly in
[`RetrievalQueryIntegrationTest.tenantBoundaryHoldsEvenIfPrincipalIdsLeakAcrossTenants`](retrieval-service/src/test/java/com/accessguard/retrieval/query/RetrievalQueryIntegrationTest.java))
still cannot cross the tenant line.

### 3. Explicit DENY always wins, through every path

`denied_principal_ids` is checked as a `must_not` against the caller's
**entire** resolved principal set (their own ID plus every group they
belong to). A deny reachable through any one of those identities blocks the
chunk, even when an allow is reachable through a different one — the
group-exception case (a group can read a document, but one specific member
of that group explicitly cannot) is the subtlest and most commonly
mis-implemented part of a system like this, and it's asserted directly in
tests, not just claimed.

### 4. Group membership is resolved fresh, on every query — never cached, never in the token

The JWT issued at login carries only `sub` (principal ID) and `tenant_id` —
deliberately **no** group claims. `PrincipalSetResolver` re-reads the
caller's current group memberships from Postgres on every single request.
This closes a real leak class: if group membership were baked into a token,
the token's remaining lifetime would be a membership-staleness window — a
user removed from a group would keep their access until the token expired
or was refreshed. There is no such window here. Remove someone from a group
and their very next query reflects it, with no re-sync, no cache
invalidation, and no waiting for a token to expire.

The vector store's own ACL metadata takes the mirror-image approach for the
same reason: a group grant is stored as the group's own principal ID, never
expanded into its member list at sync time. Expanding membership into the
index would mean a member removed from a group keeps matching on their
personal ID indefinitely — a revocation leak, not mere staleness, until some
unrelated permission change happened to re-trigger a sync. Storing the
grant unexpanded and resolving membership at query time is what makes
instant revocation possible at all.

### 5. Zero accessible chunks means zero calls to the model — not zero answer

If ACL filtering leaves nothing retrievable, the system does not call the
model "just in case," and it does not let the model answer from its own
general knowledge. [`GroundedAnswer.noAccessibleInformation()`](retrieval-service/src/main/java/com/accessguard/retrieval/generation/GroundedAnswer.java)
short-circuits **before** the generation call happens at all. This matters
because a model asked "what does document X say" with zero retrieved
context could still produce a plausible-sounding answer from its training
data — indistinguishable, to the user, from a real grounded answer, and a
much subtler leak than returning the wrong document outright. This path is
treated as a security control, not a UX nicety.

### 6. Citations are structural, not parsed from the model's own words

The citation list returned alongside every answer is built directly from
the retrieval result by application code — `citations[n-1]` always
corresponds to the `[n]` marker the prompt instructs the model to use. Nothing
about which documents "actually" informed the answer depends on trusting
the model to accurately self-report what it read.

### 7. Every query and every permission change is on an immutable, queryable record

Every query publishes exactly who asked, their fully resolved principal
set, and which documents were actually retrieved — the record a security
review points to as proof retrieval was permission-filtered, not just
answered. It's written to an append-only table enforced by a database
trigger (a plain `REVOKE` was tried first and found to be a **complete
no-op**: Postgres table owners bypass ordinary ACL checks entirely — see
[`V1__audit_log.sql`](audit-service/src/main/resources/db/migration/V1__audit_log.sql)).
[DEMO.md](DEMO.md) walks through pulling this record up live.

### 8. Kafka delivery is not trusted as correctness

The sync path that keeps the vector store's ACL metadata current is
idempotent by construction — every sync re-reads the full permission set
from Postgres and writes a complete snapshot, so a duplicate or
out-of-order delivery always converges to the *current* correct state and
can never resurrect a revoked grant. On top of that, a scheduled
reconciliation job independently diffs the vector store's ACL metadata
against Postgres and self-heals any drift it finds — because Kafka
guarantees delivery, not the correctness of this service's own consumer
logic, and a belt-and-suspenders check that catches "the event was
processed but something still went wrong" is a different, necessary
guarantee from "the event was delivered."

---

## Architecture

```
                    ┌─────────────────────┐
                    │ Identity & Permission│
                    │      Service          │
                    └──────────┬───────────┘
                               │ permission.changed
                               ▼
┌──────────────┐    document.uploaded   ┌──────────────────┐
│  Ingestion    │───────────────────────▶│ Chunking &        │
│  Service      │                         │ Embedding Service │
└──────────────┘                         └────────┬──────────┘
                                                    │ document.embedded
                                                    ▼
                    ┌──────────────────────────────────────┐
                    │   Vector Store (OpenSearch / Serverless) │
                    │   chunk + embedding + ACL metadata      │
                    └───────────────┬────────────────────────┘
                                    ▲
                     permission.changed │ (re-sync ACLs)
                    ┌───────────────┴────────┐
                    │  Permission Sync Service │
                    └─────────────────────────┘
                                    ▲
                                    │ filtered query
                    ┌───────────────┴────────┐        query.audit
                    │ Retrieval & Query        │─────────────────▶ Audit Service
                    │ Service (Spring AI +     │
                    │ Bedrock LLM)             │
                    └─────────────────────────┘
```

Six services, each owning its own data:

| Service | Port | Owns |
|---|---|---|
| Identity & Permission | 8081 | Tenants, principals, groups, source-of-truth ACLs |
| Ingestion | 8082 | Raw document upload, S3 storage, metadata |
| Chunking & Embedding | 8083 | Text extraction, chunking, Titan embeddings, initial ACL write |
| Permission Sync | 8084 | Keeping the vector store's ACL metadata in sync; DLQ + reconciliation |
| Retrieval & Query | 8085 | The permission-enforced query flow; Bedrock generation |
| Audit & Observability | 8086 | The immutable trail; DLQ replay tooling |

Kafka topics connect them, each partitioned/keyed so related events process
in order (see `platform-events` for the full contract list). Postgres holds
relational metadata; OpenSearch (self-managed locally, OpenSearch Serverless
in AWS — see [DEPLOYMENT.md](DEPLOYMENT.md)) holds chunks, embeddings, and
denormalized ACL metadata for fast pre-filtered retrieval.

---

## Setup

> ### ⚠️ Every credential in this repository is a local development placeholder
>
> This repo intentionally contains hardcoded credentials so the stack runs
> with `docker compose up` and no setup steps. **None of them are real, and
> none of them protect anything.** Specifically:
>
> | Where | What | Note |
> |---|---|---|
> | `identity-service` / `retrieval-service` `application.yml` | `accessguard.auth.secret` — the HS256 JWT signing key | Shared between the issuer and the resource server. Identical in both files by design. |
> | `docker-compose.yml` | Postgres user/password (`accessguard` / `accessguard`) | Local container only, never exposed beyond localhost. |
> | `docker-compose.yml` | OpenSearch with the security plugin disabled | Local container only. |
>
> A real deployment replaces all of these: the JWT secret is swapped for a
> real IdP's JWKS endpoint (see **Limitations** — this is a config change,
> not a code change), and database credentials come from a secrets manager.
> Nothing here should be reused anywhere that matters.
>
> The one credential that *is* real is your **AWS access** — that resolves
> from the standard AWS credential chain (environment variables, `~/.aws`,
> or an instance role) and is never stored in this repository.

### Prerequisites

- Docker Desktop
- Java 21 (no local Maven install needed — this repo uses the Maven Wrapper)
- AWS credentials with Bedrock access to Titan Embeddings v2 and a chat
  model, in whichever region you configure (see each service's
  `application.yml`) — needed for embedding and generation to actually
  complete; everything else in the system works without it (see
  **Limitations** below for the current model situation)

### Bring up the local stack

```
docker compose up -d --wait
```

Starts Postgres, Kafka (KRaft mode), self-managed OpenSearch (k-NN plugin
enabled), and LocalStack (S3). Verify it's actually healthy, not just
running:

```
.\scripts\verify-stack.ps1
```

### Build and test

```
.\mvnw.cmd clean verify
```

Runs the full test suite for all seven modules — every test spins up its
own real Postgres/Kafka/OpenSearch via Testcontainers; nothing is mocked
except the Bedrock calls themselves (a stub embedding model and a stub chat
model, so the ACL-enforcement logic under test is exercised against real
infrastructure end to end).

### Run the services

Each service is a normal Spring Boot module:

```
.\mvnw.cmd -pl identity-service spring-boot:run
.\mvnw.cmd -pl ingestion-service spring-boot:run
.\mvnw.cmd -pl chunking-embedding-service spring-boot:run
.\mvnw.cmd -pl permission-sync-service spring-boot:run
.\mvnw.cmd -pl retrieval-service spring-boot:run
.\mvnw.cmd -pl audit-service spring-boot:run
```

(Note: use `-pl <module>` alone for `spring-boot:run`, not `-pl <module>
-am` — `-am` runs the goal across the whole reactor, including modules with
no main class, and fails. If this is the first time building from a clean
checkout, run `.\mvnw.cmd install -N` and `.\mvnw.cmd -pl platform-events
install` once first so the standalone module builds can resolve the parent
POM and the shared events module.)

### Seed realistic demo data

```
.\scripts\seed-demo-data.ps1
```

Creates 3 tenants, 5 users + 1 group per tenant, and 25 documents through
the real APIs — see the script itself for the full manifest. Idempotent:
safe to re-run.

### Local vs. OpenSearch Serverless

The default (`application.yml` in each service, `auth-mode: NONE`) targets
local self-managed OpenSearch — this is exactly what you get by doing
nothing. To point `chunking-embedding-service`, `permission-sync-service`,
and `retrieval-service` at a real OpenSearch Serverless collection instead,
activate the `serverless` Spring profile on those three (and only those
three — the other services don't touch OpenSearch):

```
.\mvnw.cmd -pl retrieval-service spring-boot:run "-Dspring-boot.run.profiles=serverless"
```

Full provisioning steps (encryption/network/data-access policies, the
IAM permissions, the collection itself) are in [DEPLOYMENT.md](DEPLOYMENT.md).

### Run the demo

[DEMO.md](DEMO.md) is a copy-pasteable, rehearsable script for the actual
four-step proof: query as one user, see permission-filtered results with
citations; query as a second user and see the explicit-deny-within-a-group
case in action; revoke a permission and watch it propagate; re-run the
query and show the document is gone; pull up the audit log and show why.

---

## Known limitations

Being upfront about what this system doesn't do is part of the point of a
security review — a list like this is a sign of a system that was reasoned
about deliberately, not one with hidden gaps.

- **Identity is simulated, not a real IdP integration.** `identity-service`
  plays the role a real Okta/Azure AD connector would; it was built as a
  clean interface specifically so that swap is plausible later (Phase 1
  goal, not an oversight).
- **JWT auth is dev-only.** HS256 with a shared secret in `application.yml`,
  no key rotation, no JWKS endpoint. Swapping to a real IdP's JWKS endpoint
  on the resource-server side is a config change, not a code change — the
  deliberate choice to keep *no group claims* in the token (see the security
  section above) carries over unchanged to a real IdP.
- **No nested groups.** A group member must be a `USER` principal; a group
  cannot itself be a member of another group. `GroupMembershipService`
  rejects this explicitly rather than silently misbehaving.
- **DOCX text extraction is stubbed.** Uploads of `.docx` files succeed and
  are accepted, but the chunking pipeline fails extraction with an explicit,
  visible reason (`DocumentStatus.FAILED`, not a silent no-op or a crash).
  PDF and plain text extraction are fully implemented. Real DOCX support
  (Apache POI) is a documented follow-up, not a forgotten gap.
- **Fixed-size chunking, not semantic chunking.** Chunks are split by
  character count with overlap, not by semantic boundaries. Called out in
  the build plan from week one as an intentional starting point, with
  smarter chunking strategies as a documented future improvement.
- **A few demo-scale limits are hardcoded, not paginated.** The
  reconciliation job's OpenSearch scan and the ACL-sync chunk lookup both
  cap at generous-but-fixed sizes (10,000 documents and 2,000 chunks per
  document, respectively) rather than implementing a true scroll/pagination
  cursor. Entirely adequate for this project's scale; a real
  production-scale deployment would need to revisit both.
- **Cross-schema database reads, not service-to-service APIs, for a few
  reads.** `permission-sync-service` and `chunking-embedding-service` read
  the `identity` and `documents` Postgres schemas directly via JDBC for a
  couple of specific, read-only lookups (owner lookup, permission lookup)
  rather than calling another service's API. This is an explicit, documented
  compromise for Phase 1 — a stricter microservices boundary would replace
  these with real service calls.
- **The OpenSearch Serverless network policy in DEPLOYMENT.md uses public
  access.** A deliberate simplification for a demo/portfolio deployment
  reachable from a laptop without VPC setup — a production deployment would
  restrict this to a VPC endpoint instead. Public network access does not
  bypass the data access policy, which is what actually controls read/write
  permissions regardless.
- **No rate limiting, no API gateway, no Bedrock Guardrails / PII masking.**
  All out of scope for Phase 1; Guardrails and an agent/action-taking layer
  are explicitly part of the planned Phase 2 (LegalEase 2.0).
- **No frontend.** Every interaction in this README and in DEMO.md is a
  direct API call. A minimal UI is a deliberately separate, later piece of
  work, not part of this phase.
- **Generation currently runs on Amazon Nova Lite, not Claude Sonnet 5.**
  Claude Sonnet 5 is the one Claude model on Bedrock gated behind an
  "elevated review" (it is only offered via *global cross-region* inference,
  which AWS routes through a slower approval process involving an Account
  Manager/TAM) — that request is still pending. Nova Lite had non-zero
  on-demand quota immediately, so it is the configured model today.
  Switching back is a **one-line config change**
  (`accessguard.generation.model` in `retrieval-service`'s
  `application.yml`) with no code change at all: Spring AI's
  `BedrockProxyChatModel` speaks the provider-agnostic Converse API, so
  nothing in this codebase depends on which model answers. Titan Embeddings
  v2 (retrieval) is fully unblocked and running live.

---

## Testing philosophy

Every test that exercises OpenSearch, Kafka, or Postgres does so against a
real instance via Testcontainers — never mocked. The only thing ever
stubbed is Bedrock itself (a deterministic embedding model, a canned chat
response), specifically so the ACL-enforcement logic under test — the part
this whole project is about — is always exercised for real. Tests intentionally 
assert on *retrieved chunks and citations*, never on the model's free-text
answer, for the same reason: an assertion on generated prose is fragile and
proves nothing about permission enforcement.

---

## License

[MIT](LICENSE) — free to use, modify, and distribute, with attribution and
no warranty.

Note the security caveat above: the credentials committed here are local
development placeholders, not a working security configuration. Read the
**Known limitations** section before adapting any of this for real use.
