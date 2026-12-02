-- Per-key limits; null means no limit (for provider_share_percent: the gateway default).
-- requests_per_minute and monthly_budget_micros already exist since V2.
ALTER TABLE api_keys
    ADD COLUMN tokens_per_minute      integer,
    ADD COLUMN daily_budget_micros    bigint,
    ADD COLUMN daily_token_budget     bigint,
    ADD COLUMN monthly_token_budget   bigint,
    ADD COLUMN provider_share_percent integer,
    ADD CONSTRAINT api_keys_limits_positive CHECK (
        requests_per_minute > 0 AND tokens_per_minute > 0 AND daily_budget_micros > 0
        AND monthly_budget_micros > 0 AND daily_token_budget > 0 AND monthly_token_budget > 0),
    ADD CONSTRAINT api_keys_provider_share_range CHECK (provider_share_percent BETWEEN 1 AND 100);

-- A lost budget counter is rebuilt from one key's logs for the day or month. The composite index serves that
-- query and everything the single-column index did.
CREATE INDEX idx_request_logs_api_key_id_created_at ON request_logs (api_key_id, created_at);
DROP INDEX idx_request_logs_api_key_id;
