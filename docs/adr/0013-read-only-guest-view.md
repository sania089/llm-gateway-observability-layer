# 13. Visitors can view the dashboard read-only

Status: accepted (2026-12-08)

## Context

Every `/admin/v1` endpoint needed the admin key, so showing the project to someone meant handing them full control.

## Decision

- `GATEWAY_GUEST_VIEW=true` lets requests with no credentials call the read-only (`GET`) admin endpoints. It is off
  by default, and needs the admin API to be enabled.
- Writes always require the admin key. A wrong key is rejected rather than treated as a guest.
- The dashboard hides edit controls from guests. That is presentation only; the gateway does the enforcing.

A shared viewer key was the alternative. It adds a secret to hand out and protects nothing more for a public demo.

## Consequences

- Guests can read key owner names, key prefixes, usage, prices, routes and prompt templates. Deploy it with demo
  data.
- Guest reads are not rate limited. Queries are paginated and range-bounded, but heavy traffic still costs database
  time.
