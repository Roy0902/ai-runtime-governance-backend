-- Versioned guard policies: a policy is a named set of enabled built-in rules.
-- A model binding overrides the default policy for one gateway model.

CREATE TABLE guard_policy (
    id UUID PRIMARY KEY,
    policy_key TEXT NOT NULL UNIQUE,
    name TEXT NOT NULL,
    current_revision INT NOT NULL CHECK (current_revision > 0),
    is_default BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL
);

CREATE UNIQUE INDEX guard_policy_single_default
    ON guard_policy (is_default) WHERE is_default;

CREATE TABLE guard_policy_revision (
    policy_id UUID NOT NULL REFERENCES guard_policy (id) ON DELETE CASCADE,
    revision INT NOT NULL CHECK (revision > 0),
    enabled_rule_ids TEXT NOT NULL,
    changed_by UUID REFERENCES app_user (id) ON DELETE SET NULL,
    created_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (policy_id, revision)
);

CREATE TABLE guard_policy_model (
    model TEXT PRIMARY KEY,
    policy_id UUID NOT NULL REFERENCES guard_policy (id) ON DELETE RESTRICT,
    updated_at TIMESTAMPTZ NOT NULL
);

INSERT INTO guard_policy (
    id, policy_key, name, current_revision, is_default, created_at, updated_at)
VALUES (
    '00000000-0000-0000-0000-000000000001',
    'builtin',
    'Built-in defaults',
    1,
    TRUE,
    now(),
    now());

INSERT INTO guard_policy_revision (
    policy_id, revision, enabled_rule_ids, changed_by, created_at)
VALUES (
    '00000000-0000-0000-0000-000000000001',
    1,
    'FX-EMAIL,FX-PHONE,FX-CREDENTIAL,FX-API-TOKEN,FX-CARD,FX-FINANCIAL,FX-INJECTION',
    NULL,
    now());
