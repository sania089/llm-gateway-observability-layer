# 7. Semantic cache and the per-key payload opt-out

Status: accepted (2026-12-07)

## Context

The exact cache (ADR 2) misses when the same question is worded differently. Embedding the prompt and matching by
similarity recovers some of those hits. Free tiers make two things matter: an embedding call spends the provider's
quota too, and Redis here is a plain `redis:7` with no vector module.

## Decision

- **Opt-in.** `gateway.semantic-cache.enabled` is false by default. When on, each request that misses the exact cache
  costs one embedding call (Gemini's OpenAI-compatible `/embeddings`, free tier). Exact hits never embed.
- **Vectors beside the exact cache, not instead of it.** Per API key, model and sampling parameters, a bounded Redis
  sorted set holds `exactCacheKey|base64(vector)`. The answer stays under its exact key, so TTL, size limit and
  `Cache-Control` handling are unchanged. A lookup compares at most `max-entries-per-key` unit vectors in the
  application, which is cheap at that size and needs no vector module.
- **Never across keys or models.** A match must share the API key, model and sampling parameters; only the wording
  may differ. The default threshold (0.95) favours missing over serving a wrong answer.
- **Fails open.** No embedding (no key, timeout, error) means the request goes to the provider as before.
- **Payload opt-out.** `api_keys.store_payloads = false` turns both caches off for that key. Payloads are never
  written to `request_logs`, so the response caches in Redis are the only place a key's prompts and answers persist.

## Consequences

- Exact scans are fine up to a few hundred vectors per key. Beyond that, move to RediSearch or pgvector.
- Embedding calls are not limited by the local request throttle; the opt-in default and the 3 s timeout bound the cost.
- Semantic hits are counted as `gateway.cache.requests{result="semantic_hit"}`.
