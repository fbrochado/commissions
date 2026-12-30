-- A column on deal, not a table of its own: the version before this one still runs on this schema, and its test reset
-- could not truncate a deal table that a table it doesn't know refers to.
ALTER TABLE deal ADD COLUMN idempotency_key text CONSTRAINT deal_idempotency_key UNIQUE;
