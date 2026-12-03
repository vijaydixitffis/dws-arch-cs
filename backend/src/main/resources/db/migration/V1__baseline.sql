-- ARB AI Agent MVP1 baseline schema

CREATE TABLE app_user (
  id            BIGSERIAL PRIMARY KEY,
  username      TEXT UNIQUE NOT NULL,
  password_hash TEXT NOT NULL,
  full_name     TEXT NOT NULL,
  role          TEXT NOT NULL CHECK (role IN ('SA','EA','ADMIN'))
);

-- Knowledge base (loaded from kb/*.md at startup; RAG is a future MVP)
CREATE TABLE kb_entry (
  id           TEXT PRIMARY KEY,
  type         TEXT NOT NULL,          -- PRINCIPLE | INTEGRATION_PRINCIPLE | STANDARD | PATTERN
  category     TEXT,
  title        TEXT NOT NULL,
  weight       TEXT,                   -- Critical | High | Medium | Low (ARB weight)
  content      TEXT NOT NULL,
  checklist    JSONB NOT NULL DEFAULT '[]',
  source_file  TEXT NOT NULL,
  content_sha256 TEXT NOT NULL,
  loaded_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE review_area (
  id     TEXT PRIMARY KEY,
  name   TEXT NOT NULL,
  items  JSONB NOT NULL DEFAULT '[]',
  ord    INT NOT NULL
);

-- Governance as code: every version of every rule is kept
CREATE TABLE rule (
  id          TEXT NOT NULL,
  version     TEXT NOT NULL,
  title       TEXT NOT NULL,
  severity    TEXT NOT NULL,
  mandatory   BOOLEAN NOT NULL,
  kb_refs     JSONB NOT NULL DEFAULT '[]',
  definition  JSONB NOT NULL,
  source_file TEXT NOT NULL,
  sha256      TEXT NOT NULL,
  active      BOOLEAN NOT NULL DEFAULT true,
  loaded_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
  PRIMARY KEY (id, version)
);

CREATE TABLE ruleset (
  id         BIGSERIAL PRIMARY KEY,
  hash       TEXT UNIQUE NOT NULL,
  rule_count INT NOT NULL,
  rules      JSONB NOT NULL,
  loaded_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE submission (
  id               BIGSERIAL PRIMARY KEY,
  ref              TEXT UNIQUE NOT NULL,
  title            TEXT NOT NULL,
  sa_user_id       BIGINT NOT NULL REFERENCES app_user(id),
  state            TEXT NOT NULL,
  current_revision INT NOT NULL DEFAULT 1,
  escalated        BOOLEAN NOT NULL DEFAULT false,
  escalation_reason TEXT,
  created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at       TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE submission_revision (
  id            BIGSERIAL PRIMARY KEY,
  submission_id BIGINT NOT NULL REFERENCES submission(id),
  revision_no   INT NOT NULL,
  form          JSONB NOT NULL,
  note          TEXT,
  created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
  UNIQUE (submission_id, revision_no)
);

CREATE TABLE artifact (
  id             BIGSERIAL PRIMARY KEY,
  submission_id  BIGINT NOT NULL REFERENCES submission(id),
  revision_no    INT NOT NULL,
  filename       TEXT NOT NULL,
  content_type   TEXT,
  kind           TEXT NOT NULL,       -- MARKDOWN | PDF | SVG | PNG | CALM | OTHER
  size_bytes     BIGINT NOT NULL,
  sha256         TEXT NOT NULL,
  storage_path   TEXT NOT NULL,
  extracted_text TEXT,
  created_at     TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE fact (
  id          BIGSERIAL PRIMARY KEY,
  revision_id BIGINT NOT NULL REFERENCES submission_revision(id),
  fact_key    TEXT NOT NULL,
  value       JSONB NOT NULL,
  source      TEXT NOT NULL,           -- FORM | CALM | AI
  confidence  NUMERIC(4,3) NOT NULL,
  citation    TEXT,
  used        BOOLEAN NOT NULL DEFAULT true
);

CREATE TABLE assessment_run (
  id             BIGSERIAL PRIMARY KEY,
  submission_id  BIGINT NOT NULL REFERENCES submission(id),
  revision_no    INT NOT NULL,
  ruleset_hash   TEXT,
  ai_provider    TEXT,
  ai_model       TEXT,
  prompt_version TEXT,
  status         TEXT NOT NULL,          -- RUNNING | COMPLETED | FAILED
  recommendation TEXT,
  ai_summary     TEXT,
  ai_raw         JSONB,
  error          TEXT,
  started_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
  completed_at   TIMESTAMPTZ
);

CREATE TABLE rule_result (
  id           BIGSERIAL PRIMARY KEY,
  run_id       BIGINT NOT NULL REFERENCES assessment_run(id),
  rule_id      TEXT NOT NULL,
  rule_version TEXT NOT NULL,
  title        TEXT NOT NULL,
  outcome      TEXT NOT NULL,           -- PASS | FAIL | INSUFFICIENT_INFO | NOT_APPLICABLE
  severity     TEXT NOT NULL,
  mandatory    BOOLEAN NOT NULL,
  kb_refs      JSONB NOT NULL DEFAULT '[]',
  message      TEXT,
  details      JSONB NOT NULL DEFAULT '{}',
  exception_allowed BOOLEAN NOT NULL DEFAULT false,
  escalate_to  TEXT
);

CREATE TABLE ai_finding (
  -- One table for every AI review result; result_type distinguishes them
  id          BIGSERIAL PRIMARY KEY,
  run_id      BIGINT NOT NULL REFERENCES assessment_run(id),
  result_type TEXT NOT NULL DEFAULT 'FINDING' CHECK (result_type IN ('FINDING','ISSUE','ACTION','ADR')),
  kb_ref      TEXT,
  title       TEXT NOT NULL,
  review_area TEXT,
  assessment  TEXT,                     -- FINDING: ALIGNED | CONCERN | NOT_ADDRESSED
  severity    TEXT NOT NULL,
  rationale   TEXT,                     -- FINDING/ISSUE: why · ACTION: what and why · ADR: context
  recommendation TEXT,                  -- FINDING/ISSUE: fix · ACTION: done-when · ADR: decision
  detail      JSONB NOT NULL DEFAULT '{}', -- ISSUE: impact · ACTION: owner, priority, dueInDays · ADR: alternatives, consequences, status
  citations   JSONB NOT NULL DEFAULT '[]',
  confidence  NUMERIC(4,3),
  ea_verdict  TEXT,                     -- AGREE | DISAGREE (ADR: AGREE = accepted)
  ea_note     TEXT
);

CREATE TABLE exception_request (
  id                  BIGSERIAL PRIMARY KEY,
  submission_id       BIGINT NOT NULL REFERENCES submission(id),
  rule_id             TEXT NOT NULL,
  rule_version        TEXT NOT NULL,
  justification       TEXT NOT NULL,
  compensating_control TEXT,
  requested_days      INT NOT NULL,
  status              TEXT NOT NULL,     -- REQUESTED | APPROVED | REJECTED
  requested_by        BIGINT NOT NULL REFERENCES app_user(id),
  decided_by          BIGINT REFERENCES app_user(id),
  decision_note       TEXT,
  expires_on          DATE,
  created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
  decided_at          TIMESTAMPTZ
);

CREATE TABLE decision (
  id            BIGSERIAL PRIMARY KEY,
  submission_id BIGINT NOT NULL REFERENCES submission(id),
  revision_no   INT NOT NULL,
  ea_user_id    BIGINT NOT NULL REFERENCES app_user(id),
  outcome       TEXT NOT NULL,
  rationale     TEXT NOT NULL,
  conditions    TEXT,
  checklist     JSONB NOT NULL DEFAULT '[]',
  created_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Append-only, hash-chained evidence ledger
CREATE TABLE evidence_event (
  id            BIGSERIAL PRIMARY KEY,
  submission_id BIGINT NOT NULL REFERENCES submission(id),
  seq           INT NOT NULL,
  event_type    TEXT NOT NULL,
  actor         TEXT NOT NULL,
  created_at    TIMESTAMPTZ NOT NULL,
  payload       TEXT NOT NULL,           -- canonical JSON exactly as hashed
  payload_sha256 TEXT NOT NULL,
  prev_hash     TEXT NOT NULL,
  event_hash    TEXT NOT NULL,
  UNIQUE (submission_id, seq)
);

CREATE OR REPLACE FUNCTION evidence_no_update() RETURNS trigger AS $$
BEGIN
  RAISE EXCEPTION 'evidence_event is append-only';
END; $$ LANGUAGE plpgsql;

CREATE TRIGGER evidence_append_only BEFORE UPDATE OR DELETE ON evidence_event
  FOR EACH ROW EXECUTE FUNCTION evidence_no_update();

CREATE INDEX idx_fact_revision ON fact(revision_id);
CREATE INDEX idx_rule_result_run ON rule_result(run_id);
CREATE INDEX idx_ai_finding_run ON ai_finding(run_id);
CREATE INDEX idx_evidence_submission ON evidence_event(submission_id, seq);
