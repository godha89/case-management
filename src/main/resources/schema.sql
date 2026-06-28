-- ─────────────────────────────────────────────────────────────────────────────
-- Case Management Schema
-- Uses VARCHAR + CHECK constraints so JPA @Enumerated(STRING) works without
-- custom Hibernate type mappings for PostgreSQL custom enum types.
-- ─────────────────────────────────────────────────────────────────────────────

-- ── cases ──────────────────────────────────────────────────────────────────
CREATE TABLE IF NOT EXISTS cases (
    case_id         BIGSERIAL       PRIMARY KEY,
    case_number     VARCHAR(64)     NOT NULL,
    customer_id     VARCHAR(64)     NOT NULL,
    journey_name    VARCHAR(128)    NOT NULL,
    status          VARCHAR(32)     NOT NULL DEFAULT 'CREATED',
    case_request    JSONB,
    retry_count     INT             NOT NULL DEFAULT 0,
    metadata        JSONB,
    idempotency_key VARCHAR(255),
    created_at      TIMESTAMPTZ     NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ     NOT NULL DEFAULT now(),
    completed_at    TIMESTAMPTZ,
    version         INT             NOT NULL DEFAULT 1,

    CONSTRAINT uq_case_number      UNIQUE (case_number),
    CONSTRAINT uq_idempotency_key  UNIQUE (idempotency_key),
    CONSTRAINT chk_case_status     CHECK  (status IN ('CREATED','IN_PROGRESS','REPAIR','SUCCESS','REJECTED'))
);

-- ── case_repair_reasons ─────────────────────────────────────────────────────
-- One case can have many repair reasons across its lifecycle.
CREATE TABLE IF NOT EXISTS case_repair_reasons (
    reason_id    BIGSERIAL       PRIMARY KEY,
    case_id      BIGINT          NOT NULL REFERENCES cases(case_id) ON DELETE CASCADE,
    reason_code  VARCHAR(128)    NOT NULL,
    repair_notes TEXT,
    created_at   TIMESTAMPTZ     NOT NULL DEFAULT now()
);

-- ── case_status_history ─────────────────────────────────────────────────────
-- Append-only audit log; populated by DB trigger so no app code can bypass it.
CREATE TABLE IF NOT EXISTS case_status_history (
    history_id  BIGSERIAL   PRIMARY KEY,
    case_id     BIGINT      NOT NULL REFERENCES cases(case_id) ON DELETE CASCADE,
    old_status  VARCHAR(32),
    new_status  VARCHAR(32) NOT NULL,
    changed_by  VARCHAR(128),
    changed_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- ── case_replay_history ─────────────────────────────────────────────────────
-- Each scheduler claim/attempt gets one row.
CREATE TABLE IF NOT EXISTS case_replay_history (
    replay_id          BIGSERIAL   PRIMARY KEY,
    case_id            BIGINT      NOT NULL REFERENCES cases(case_id) ON DELETE CASCADE,
    attempt_number     INT         NOT NULL,
    pre_replay_status  VARCHAR(32) NOT NULL,
    outcome            VARCHAR(32) NOT NULL DEFAULT 'IN_PROGRESS',
    error_detail       TEXT,
    triggered_by       VARCHAR(128),
    triggered_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    completed_at       TIMESTAMPTZ,

    CONSTRAINT uq_replay_attempt  UNIQUE (case_id, attempt_number),
    CONSTRAINT chk_replay_outcome CHECK  (outcome IN ('IN_PROGRESS','SUCCESS','FAILURE'))
);

-- ── Indexes ─────────────────────────────────────────────────────────────────
CREATE INDEX IF NOT EXISTS idx_cases_status_replayable
    ON cases (status, updated_at)
    WHERE status = 'REPAIR';                    -- partial index for scheduler scan

CREATE INDEX IF NOT EXISTS idx_cases_customer_id
    ON cases (customer_id);

CREATE INDEX IF NOT EXISTS idx_cases_journey
    ON cases (journey_name);

CREATE INDEX IF NOT EXISTS idx_repair_reasons_case
    ON case_repair_reasons (case_id);

CREATE INDEX IF NOT EXISTS idx_status_history_case
    ON case_status_history (case_id, changed_at DESC);

CREATE INDEX IF NOT EXISTS idx_replay_history_case
    ON case_replay_history (case_id, triggered_at DESC);

-- ── Trigger: keep updated_at current ─────────────────────────────────────────
CREATE OR REPLACE FUNCTION trg_set_updated_at() RETURNS TRIGGER AS $$
BEGIN
    NEW.updated_at = now();
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_trigger WHERE tgname = 'cases_set_updated_at') THEN
    CREATE TRIGGER cases_set_updated_at
        BEFORE UPDATE ON cases
        FOR EACH ROW EXECUTE FUNCTION trg_set_updated_at();
  END IF;
END $$;

-- ── Trigger: append-only status audit log ────────────────────────────────────
CREATE OR REPLACE FUNCTION trg_log_status_change() RETURNS TRIGGER AS $$
BEGIN
    IF NEW.status IS DISTINCT FROM OLD.status THEN
        INSERT INTO case_status_history (case_id, old_status, new_status, changed_at)
        VALUES (NEW.case_id, OLD.status, NEW.status, now());
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_trigger WHERE tgname = 'cases_log_status_change') THEN
    CREATE TRIGGER cases_log_status_change
        AFTER UPDATE ON cases
        FOR EACH ROW EXECUTE FUNCTION trg_log_status_change();
  END IF;
END $$;
