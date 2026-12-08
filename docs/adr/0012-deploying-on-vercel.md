# 12. The demo deployment runs on Vercel

Status: accepted (2026-12-08)

## Context

The plan allowed a single VM, Fly.io or Render for an optional live demo. Vercel was preferred. Since mid-2026 it
runs Dockerfiles (Container Runtime, Beta, all plans), so the Java gateway can run there as it is.

## Decision

- One Vercel project with two services (`vercel.json`): the dashboard as a static Vite build, the gateway as the
  container from `backend/Dockerfile`. One origin, so no CORS. `/actuator/prometheus` is not routed.
- Postgres and Redis are hosted elsewhere (for example Neon and Upstash) and configured through environment
  variables.

## Consequences

These come from how Vercel runs containers, and are acceptable for a demo rather than for production traffic.

- An idle instance is stopped after 5 minutes, so the next request pays a JVM cold start.
- A request, streams included, may last at most 300 s on the Hobby plan.
- Under load Vercel may run several instances; the requests-per-minute throttle and circuit breakers are per
  instance, so the free-tier guard weakens. Keys, budgets and quota shares stay correct (Redis).
- Prometheus and Grafana do not run there; the dashboard is the view into the deployment.
- Hobby is for non-commercial use.

For steady traffic, run the same images on an always-on host (any VM with `docker compose up`).
