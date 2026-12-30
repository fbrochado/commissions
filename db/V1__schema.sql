-- Money is integer cents; rates and shares are basis points (10000 = 100%).
CREATE TABLE rep (id text PRIMARY KEY, name text NOT NULL, email text NOT NULL UNIQUE);
CREATE TABLE plan (id text PRIMARY KEY, name text NOT NULL);
CREATE TABLE plan_version (
  id text PRIMARY KEY, plan_id text NOT NULL REFERENCES plan, mode text NOT NULL CHECK (mode IN ('MARGINAL','RETROACTIVE')),
  effective_from date NOT NULL, effective_to date, CHECK (effective_to IS NULL OR effective_to >= effective_from));
CREATE TABLE tier (
  plan_version_id text NOT NULL REFERENCES plan_version, position int NOT NULL, up_to_cents bigint CHECK (up_to_cents > 0),
  rate_bp int NOT NULL CHECK (rate_bp BETWEEN 0 AND 10000), PRIMARY KEY (plan_version_id, position));
CREATE TABLE plan_assignment (
  rep_id text NOT NULL REFERENCES rep, plan_id text NOT NULL REFERENCES plan, effective_from date NOT NULL, effective_to date,
  PRIMARY KEY (rep_id, effective_from));
CREATE TABLE period (
  id text PRIMARY KEY, name text NOT NULL, starts_on date NOT NULL UNIQUE, ends_on date NOT NULL CHECK (ends_on >= starts_on),
  status text NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN','CLOSED')), closed_at timestamptz, changed_at timestamptz NOT NULL);
CREATE TABLE quota (rep_id text NOT NULL REFERENCES rep, period_id text NOT NULL REFERENCES period, amount_cents bigint NOT NULL CHECK (amount_cents > 0), PRIMARY KEY (rep_id, period_id));
CREATE TABLE deal (
  id text PRIMARY KEY, customer text NOT NULL, amount_cents bigint NOT NULL CHECK (amount_cents > 0), closed_on date NOT NULL,
  period_id text NOT NULL REFERENCES period, status text NOT NULL DEFAULT 'BOOKED' CHECK (status IN ('BOOKED','CANCELLED')), cancelled_at timestamptz);
CREATE INDEX deal_period ON deal (period_id, closed_on, id);
CREATE TABLE deal_split (
  deal_id text NOT NULL REFERENCES deal, rep_id text NOT NULL REFERENCES rep, share_bp int NOT NULL CHECK (share_bp BETWEEN 1 AND 10000),
  credit_cents bigint NOT NULL CHECK (credit_cents >= 0), PRIMARY KEY (deal_id, rep_id));
CREATE TABLE calculation_run (id text PRIMARY KEY, period_id text NOT NULL REFERENCES period, created_at timestamptz NOT NULL);
CREATE TABLE ledger_entry (
  id text PRIMARY KEY, type text NOT NULL CHECK (type IN ('COMMISSION','CLAWBACK','ADJUSTMENT')), rep_id text NOT NULL REFERENCES rep,
  period_id text NOT NULL REFERENCES period, deal_id text REFERENCES deal, run_id text REFERENCES calculation_run,
  plan_version_id text REFERENCES plan_version, tier_position int, credit_cents bigint, rate_bp int,
  amount_cents bigint NOT NULL, reason text, created_at timestamptz NOT NULL,
  CHECK ((type = 'COMMISSION') = (run_id IS NOT NULL)));
CREATE INDEX ledger_period ON ledger_entry (period_id, rep_id, created_at, id);
CREATE TABLE payout (
  run_id text NOT NULL REFERENCES calculation_run, rep_id text NOT NULL REFERENCES rep, credited_cents bigint NOT NULL, quota_cents bigint NOT NULL,
  commission_cents bigint NOT NULL, clawback_cents bigint NOT NULL, adjustment_cents bigint NOT NULL, carried_in_cents bigint NOT NULL,
  payable_cents bigint NOT NULL CHECK (payable_cents >= 0), carried_out_cents bigint NOT NULL CHECK (carried_out_cents <= 0), PRIMARY KEY (run_id, rep_id));
CREATE TABLE report_job (
  id text PRIMARY KEY, idempotency_key text NOT NULL UNIQUE, type text NOT NULL, period_id text NOT NULL REFERENCES period, rep_id text REFERENCES rep,
  run_id text REFERENCES calculation_run, status text NOT NULL DEFAULT 'QUEUED' CHECK (status IN ('QUEUED','RUNNING','COMPLETED','FAILED')),
  attempts int NOT NULL DEFAULT 0, lease_until timestamptz, requested_at timestamptz NOT NULL, completed_at timestamptz, error text, snapshot_id text);
CREATE INDEX report_job_queue ON report_job (requested_at) WHERE status IN ('QUEUED','RUNNING');
CREATE TABLE outbox (id bigserial PRIMARY KEY, event_id text NOT NULL UNIQUE, type text NOT NULL, payload jsonb NOT NULL, created_at timestamptz NOT NULL, published_at timestamptz);
CREATE INDEX outbox_unpublished ON outbox (id) WHERE published_at IS NULL;
CREATE FUNCTION reject_change() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'ledger_entry is append-only'; END $$;
CREATE TRIGGER ledger_append_only BEFORE UPDATE OR DELETE ON ledger_entry FOR EACH ROW EXECUTE FUNCTION reject_change();
