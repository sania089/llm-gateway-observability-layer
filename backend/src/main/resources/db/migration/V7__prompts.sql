-- Versioned prompt registry. Versions are immutable; an alias such as 'prod' points at one of them.
CREATE TABLE prompts (
    id             bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name           varchar(64) NOT NULL UNIQUE,
    latest_version integer     NOT NULL,
    created_at     timestamptz NOT NULL
);

-- template is the list of chat messages, with {{variable}} placeholders in their content.
CREATE TABLE prompt_versions (
    prompt_id  bigint       NOT NULL REFERENCES prompts (id),
    version    integer      NOT NULL,
    template   jsonb        NOT NULL,
    variables  text[]       NOT NULL,
    created_by varchar(100) NOT NULL,
    created_at timestamptz  NOT NULL,
    PRIMARY KEY (prompt_id, version)
);

-- previous_version is what a rollback returns to; it is null when there is nothing to undo.
CREATE TABLE prompt_aliases (
    prompt_id        bigint      NOT NULL REFERENCES prompts (id),
    alias            varchar(32) NOT NULL,
    version          integer     NOT NULL,
    previous_version integer,
    updated_at       timestamptz NOT NULL,
    PRIMARY KEY (prompt_id, alias),
    FOREIGN KEY (prompt_id, version) REFERENCES prompt_versions (prompt_id, version)
);

-- Which prompt version built a request; both null for a request that used none.
ALTER TABLE request_logs ADD COLUMN prompt_name varchar(64);
ALTER TABLE request_logs ADD COLUMN prompt_version integer;

CREATE INDEX idx_request_logs_prompt ON request_logs (prompt_name, created_at) WHERE prompt_name IS NOT NULL;
