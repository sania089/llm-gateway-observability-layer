-- Reference (paid list) prices used for notional cost; real spend on the free tiers is always zero.
-- Units are micro-dollars per 1M tokens, so $0.30 per 1M is stored as 300000.
-- Change a price by inserting a row with a later effective_from, so past requests keep their old price.
CREATE TABLE model_pricing (
    provider                  varchar(50)  NOT NULL,
    model                     varchar(100) NOT NULL,
    input_micros_per_million  bigint       NOT NULL CHECK (input_micros_per_million >= 0),
    output_micros_per_million bigint       NOT NULL CHECK (output_micros_per_million >= 0),
    effective_from            timestamptz  NOT NULL,
    free_tier                 boolean      NOT NULL,
    PRIMARY KEY (provider, model, effective_from)
);

-- Standard-tier text prices from the Gemini and Groq documentation, checked on 2026-12-01.
INSERT INTO model_pricing
    (provider, model, input_micros_per_million, output_micros_per_million, effective_from, free_tier)
VALUES
    ('gemini', 'gemini-3.8-flash',        750000, 3750000, '2026-01-01T00:00:00Z', true),
    ('gemini', 'gemini-3.8-flash',       1500000, 7500000, '2027-01-01T00:00:00Z', true),
    ('gemini', 'gemini-3.6-flash',        750000, 3750000, '2026-01-01T00:00:00Z', true),
    ('gemini', 'gemini-3.6-flash',       1500000, 7500000, '2027-01-01T00:00:00Z', true),
    ('gemini', 'gemini-3.5-flash-lite',   300000, 2500000, '2026-01-01T00:00:00Z', true),
    ('gemini', 'gemini-3.1-flash-lite',   250000, 1500000, '2026-01-01T00:00:00Z', true),
    ('gemini', 'gemini-3-flash-preview',  500000, 3000000, '2026-01-01T00:00:00Z', true),
    ('gemini', 'gemini-2.5-flash-lite',   100000,  400000, '2026-01-01T00:00:00Z', true),
    ('groq',   'openai/gpt-oss-120b',     330000,  710000, '2026-01-01T00:00:00Z', true),
    ('groq',   'openai/gpt-oss-20b',      170000,  360000, '2026-01-01T00:00:00Z', true),
    ('groq',   'qwen/qwen3.8-27b',        800000, 4000000, '2026-01-01T00:00:00Z', true);

-- notional_cost_micros is null when the model has no price row (unknown is not the same as free).
-- actual_cost_micros is what was really paid; it stays separate so the two are never confused.
ALTER TABLE request_logs
    ADD COLUMN tokens_estimated     boolean NOT NULL DEFAULT false,
    ADD COLUMN notional_cost_micros bigint,
    ADD COLUMN actual_cost_micros   bigint  NOT NULL DEFAULT 0;
