-- Pre-aggregated request_logs, one row per UTC hour, API key, model and provider, so dashboard queries read a
-- small table instead of scanning raw logs. A scheduled job recomputes the recent hours (idempotent upsert).
-- provider is '' for requests that never reached one.
-- Latency is kept as a fixed histogram (lat_b00..lat_b12, counts of non-cache-hit requests per bucket; the bucket
-- bounds live in LatencyHistogram.BOUNDS_MS) because percentiles cannot be summed but histograms can.
-- Token and cost figures cover real provider calls only; cache hits are counted in saved_*.
CREATE TABLE request_rollups_hourly (
    hour                 timestamptz  NOT NULL,
    api_key_id           uuid         NOT NULL REFERENCES api_keys (id),
    model                varchar(100) NOT NULL,
    provider             varchar(50)  NOT NULL,
    requests             bigint       NOT NULL,
    errors               bigint       NOT NULL,
    cache_hits           bigint       NOT NULL,
    fallbacks            bigint       NOT NULL,
    prompt_tokens        bigint       NOT NULL,
    completion_tokens    bigint       NOT NULL,
    total_tokens         bigint       NOT NULL,
    notional_cost_micros bigint       NOT NULL,
    saved_tokens         bigint       NOT NULL,
    saved_cost_micros    bigint       NOT NULL,
    latency_requests     bigint       NOT NULL,
    latency_sum_ms       bigint       NOT NULL,
    lat_b00 bigint NOT NULL, lat_b01 bigint NOT NULL, lat_b02 bigint NOT NULL, lat_b03 bigint NOT NULL,
    lat_b04 bigint NOT NULL, lat_b05 bigint NOT NULL, lat_b06 bigint NOT NULL, lat_b07 bigint NOT NULL,
    lat_b08 bigint NOT NULL, lat_b09 bigint NOT NULL, lat_b10 bigint NOT NULL, lat_b11 bigint NOT NULL,
    lat_b12 bigint NOT NULL,
    PRIMARY KEY (hour, api_key_id, model, provider)
);

-- Serves the recent-requests page, which filters and sorts on created_at, newest first.
CREATE INDEX idx_request_logs_created_at_id ON request_logs (created_at DESC, id DESC);
