-- Prompts and completions are never written to request_logs; the response caches in Redis are the only place a
-- key's payloads are kept. A key with store_payloads = false is never cached, exact or semantic.
ALTER TABLE api_keys
    ADD COLUMN store_payloads boolean NOT NULL DEFAULT true;
