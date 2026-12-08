# 8. Spring MVC with virtual threads, not WebFlux

Status: accepted (2026-12-08; in use since day 1)

## Context

A gateway mostly waits: on a provider that answers in seconds, often as a long stream. A thread pool sized for CPU
work would run out of threads long before it ran out of CPU.

## Decision

Spring MVC with `spring.threads.virtual.enabled=true`. Request code stays blocking and sequential; streams use
`SseEmitter` on a virtual thread. No reactive types anywhere.

## Consequences

- Stack traces, debugging and `try`/`finally` behave as in ordinary Java, which matters for settling reservations
  and logging a request exactly once.
- Concurrency is bounded by what is behind the threads (database pool, provider limits), not by threads.
- Anything shared and contended becomes the limit instead. Load testing found one: updates to a busy key's token
  bucket collided until they timed out, fixed by batching them (see [ADR 9](0009-redis-for-shared-state.md)).
