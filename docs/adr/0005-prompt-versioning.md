# ADR 5: Prompt versioning

Status: accepted (Day 9)

## Context
Prompts hardcoded in client services cannot be changed, compared or rolled back without a deploy.

## Decision
- A prompt has numbered, immutable versions. Aliases (`prod`, `staging`) point at a version. Nothing is deleted, so a
  version named in `request_logs` can always be read.
- A template is a list of chat messages with `{{variable}}` placeholders. Substitution is a single literal pass; there
  are no conditionals or loops. Missing variables are rejected and extra ones ignored, so a rollback to a version with
  fewer variables does not break callers.
- Requests use two extension fields, `prompt` and `variables`. The gateway renders them into messages before limits,
  routing and the cache, and never sends them upstream.
- Aliases are read from Postgres on every request that names a prompt, with no in-process cache, so a promotion applies
  at once on every instance.
- The cache key hashes the rendered messages, so moving an alias cannot serve the previous version's cached answer.
- Rollback undoes the last move once. Keeping only the previous version avoids a second rollback silently restoring the
  version that was just rejected; anything older is reached by promoting it explicitly.
- Stats are computed from `request_logs` through a partial index. Averages exclude cache hits and failures.

## Consequences
- A request that names a prompt costs one extra Postgres query and fails if Postgres is down.
- Prompts are shared by all gateway keys.
- Requests rejected before the prompt is rendered (per-minute request limit) are logged without a prompt.
- Stats scan raw logs until the rollup tables of Day 11.
