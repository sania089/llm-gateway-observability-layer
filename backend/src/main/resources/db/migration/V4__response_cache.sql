-- Per-key cache lifetime: null uses the gateway default, 0 turns caching off for the key.
ALTER TABLE api_keys
    ADD COLUMN cache_ttl_seconds integer CHECK (cache_ttl_seconds >= 0);

-- On a cache hit notional_cost_micros is 0 and saved_cost_micros is what the avoided call would have cost
-- (null when the model has no price). It is 0 for every request that reached a provider.
ALTER TABLE request_logs
    ADD COLUMN saved_cost_micros bigint DEFAULT 0;
