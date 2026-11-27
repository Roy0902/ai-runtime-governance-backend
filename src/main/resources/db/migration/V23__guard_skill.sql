-- LLM-judge guard skills are versioned with their policy revision.
ALTER TABLE guard_policy_revision
    ADD COLUMN skills TEXT NOT NULL DEFAULT '[]';
