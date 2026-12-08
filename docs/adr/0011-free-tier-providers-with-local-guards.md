# 11. Free-tier providers only, guarded locally

Status: accepted (2026-12-08; in use since day 3)

## Context

The project must cost nothing to run. Free tiers have low limits, and hammering them risks a blocked key.

## Decision

- The only providers are Google Gemini and Groq, both through OpenAI-compatible endpoints, so one client serves
  both and a provider is a block of YAML.
- Limits are enforced before a call leaves: requests per minute, concurrent calls, prompt size, `max_tokens`, and
  each API key's share of the daily quota.
- Fallback chains cross providers, so one provider's used-up quota is absorbed by the other.
- Automated, load and chaos tests use fake providers (WireMock) and spend no quota.

## Consequences

- Limits and model names change without notice. They are configuration, and the values in `application.yml` are
  only what the consoles showed on the date noted there.
- Throughput against the real providers is set by their quotas, not by the gateway.
