# Chunking & Embedding Service

Consumes `document.uploaded`, downloads the raw file from S3, extracts text,
splits it into fixed-size chunks, embeds each chunk with **AWS Bedrock Titan
Embeddings v2**, and writes chunk + embedding + inherited ACL metadata to the
`document-chunks` OpenSearch index. On success the document status becomes
`EMBEDDED` and a `document.embedded` event is published; on failure the status
becomes `FAILED` with a stored reason and no event is published.

## AWS setup (the only real cloud dependency)

Embedding calls hit real Bedrock. Everything else (S3 via LocalStack, Kafka,
Postgres, OpenSearch) runs locally.

**Credentials** come from the AWS SDK default provider chain — simplest is
environment variables wherever the service runs:

| Variable | Example |
|---|---|
| `AWS_ACCESS_KEY_ID` | `AKIA...` |
| `AWS_SECRET_ACCESS_KEY` | `...` |
| `AWS_REGION` | `us-east-1` (must be a region where you enabled Titan v2) |

**IAM policy** — the caller needs `bedrock:InvokeModel` on the Titan model:

```json
{
  "Version": "2012-10-17",
  "Statement": [
    {
      "Effect": "Allow",
      "Action": "bedrock:InvokeModel",
      "Resource": "arn:aws:bedrock:*::foundation-model/amazon.titan-embed-text-v2:0"
    }
  ]
}
```

Model access must also be enabled once per region in the Bedrock console
(Model access → Amazon → Titan Text Embeddings V2).

## Configuration

| Property | Default | Notes |
|---|---|---|
| `accessguard.chunking.size` | `2000` | Chunk size in characters (~500 tokens at ~4 chars/token) |
| `accessguard.chunking.overlap` | `200` | Overlap between consecutive chunks (~50 tokens) |
| `accessguard.embedding.model` | `amazon.titan-embed-text-v2:0` | 1024-dimension output |
| `accessguard.embedding.region` | `us-east-1` | Bedrock region |
| `accessguard.opensearch.endpoint` | `http://localhost:9200` | Compose OpenSearch |
| `accessguard.s3.*` | LocalStack | Same convention as ingestion-service |

Chunking is character-based, not token-based, on purpose: an exact token count
would require a client-side tokenizer that still wouldn't match Titan's
internal one, so it's an approximation either way — and character-based is
deterministic and dependency-free.

## Deliberate v1 limitations

- **Fixed-size chunking**: semantic/recursive chunking is a documented future
  improvement (plan doc §1.3, stretch goal Week 7).
- **DOCX extraction is stubbed**: uploads are accepted, but extraction fails
  the document with a clear reason rather than pulling in Apache POI now.
- **Initial ACL = owner + grants existing at embed time**: read directly from
  identity's `document_permissions`. Group grants stay unexpanded (the group
  id, not its members) — membership is resolved at query time so it can never
  go stale in the index. Every permission change after embed is the
  Permission Sync Service's responsibility; the small grant-during-embed race
  window is backstopped by Week 5's reconciliation job.
- **Retry then fail, no DLQ**: Bedrock calls retry 3 times with exponential
  backoff, then the document is marked FAILED and the consumer moves on. The
  dead-letter topic pattern is Week 5 scope.

## Tests

Automated tests never call Bedrock: the Spring AI `EmbeddingModel` is replaced
with a deterministic stub, while Postgres, Kafka, S3 (LocalStack) and
OpenSearch are real Testcontainers — including verification of the k-NN index
mapping and the stored chunk shape.
