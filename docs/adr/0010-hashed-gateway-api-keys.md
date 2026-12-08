# 10. Gateway API keys are stored as SHA-256 hashes

Status: accepted (2026-12-08; in use since day 4)

## Context

Clients authenticate with keys the gateway issues, so provider keys never leave the server. A copy of the database
must not give anyone a usable key.

## Decision

- A key is `gw-` plus 256 random bits. It is returned once, at creation; only its SHA-256 hash and a short display
  prefix are stored.
- A plain hash is enough: salting and slow hashing protect guessable secrets, and these cannot be guessed. It also
  lets a request find its key with one indexed lookup.
- The single admin key comes from the environment and is compared in constant time. Blank disables the admin API.

## Consequences

- A lost key cannot be recovered, only replaced.
- Every request reads Postgres to authenticate, so revoking takes effect at once, and when Postgres is unreachable
  the gateway answers `503 database_unavailable` (it fails closed).
