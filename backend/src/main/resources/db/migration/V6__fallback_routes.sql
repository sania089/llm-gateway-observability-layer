-- Fallback chains set through the admin API. A row replaces the YAML chain of its model; an empty array turns
-- fallback off for that model.
CREATE TABLE model_routes (
    model      varchar(100) PRIMARY KEY,
    fallbacks  text[]       NOT NULL,
    updated_at timestamptz  NOT NULL
);

-- model and provider now record what served the request (so cost and quota follow them); requested_model is what
-- the client asked for. They differ exactly when fallback_used is true. Older rows were never routed elsewhere.
ALTER TABLE request_logs ADD COLUMN requested_model varchar(100);
UPDATE request_logs SET requested_model = model;
ALTER TABLE request_logs ALTER COLUMN requested_model SET NOT NULL;
