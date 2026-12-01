# 2. Exact-match response cache

Status: accepted (2026-12-01)

## Context

Repeating a prompt spends free-tier quota and adds provider latency for an answer the gateway has already seen.

## Decision

- **Key:** SHA-256 of the API key id plus everything sent upstream that can change the answer (model, messages,
  `temperature`, `top_p`, `max_tokens` after gateway defaults), as `gw:v1:cache:{hash}`. Text is not normalised.
- **Private per API key.** One caller never receives, or can probe for, another caller's cached answer.
- **TTL:** every entry expires. `api_keys.cache_ttl_seconds` overrides `gateway.cache.default-ttl`; 0 turns
  caching off for that key.
- **Streams are cached.** A stream is rebuilt into a normal response, so streamed and non-streamed requests share
  entries. It is stored only if every choice ends with `stop` or `length`, so cut-off and abandoned streams are
  never cached. A hit is replayed as SSE.
- **All temperatures are cached.** A client that wants a new sample sends `Cache-Control: no-cache` (skip the
  lookup, replace the entry) or `no-store` (also save nothing).
- **Accounting:** a hit has notional cost 0 and charges no quota. Its tokens stay on the log row, and the avoided
  cost goes in `saved_cost_micros`, so savings never mix with spend.
- **Fails open.** A Redis error or an unreadable entry is a miss.
- **Bounded:** answers over `max-entry-chars` are not stored, and the Compose Redis evicts least recently used
  keys at 256 MB.

## Consequences

- Hit rates are lower than with a shared or semantic cache. A semantic cache is planned for Day 13.
- Completions are stored in Redis until they expire. Prompts are only present as part of the hash, and neither is
  logged.
- A replayed stream sends the text in one chunk, without the original timing.
- Identical requests that arrive at the same moment can all miss and all reach the provider.
- A change of provider configuration (such as the base URL) does not invalidate entries; they expire by TTL.
- With Redis down, cache calls add up to the 250 ms Redis timeout each, on top of quota tracking.
