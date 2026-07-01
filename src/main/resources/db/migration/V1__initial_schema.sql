CREATE TYPE submission_status AS ENUM
  ('DRAFT','PROCESSING','EXTRACTED','REVIEWED','ENRICHED','SCORED','DECIDED','APPROVED',
   'FAILED_AI','FAILED_ENRICHMENT','FAILED_SCORING');

CREATE TABLE submissions (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  raw_text TEXT NOT NULL,
  status submission_status NOT NULL DEFAULT 'DRAFT',
  failure_reason TEXT,
  last_activity_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE cope_profiles (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  submission_id UUID NOT NULL REFERENCES submissions(id),
  field_name VARCHAR(64) NOT NULL,
  value TEXT,
  confidence NUMERIC(3,2),
  source_snippet TEXT,
  overridden_by_user BOOLEAN NOT NULL DEFAULT FALSE,
  updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  UNIQUE (submission_id, field_name)
);

CREATE TABLE photos (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  submission_id UUID NOT NULL REFERENCES submissions(id),
  image_ref TEXT NOT NULL,
  analysis_status VARCHAR(12) NOT NULL DEFAULT 'PENDING',  -- PENDING|DONE|FAILED
  condition_score INT,
  summary TEXT
);

CREATE TABLE photo_findings (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  photo_id UUID NOT NULL REFERENCES photos(id),
  label TEXT NOT NULL, severity VARCHAR(12) NOT NULL, detail TEXT
);

CREATE TABLE peril_exposures (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  submission_id UUID NOT NULL REFERENCES submissions(id),
  peril TEXT NOT NULL, severity VARCHAR(12) NOT NULL, score INT NOT NULL,
  rationale TEXT, is_secondary BOOLEAN NOT NULL DEFAULT FALSE, source TEXT NOT NULL
);

CREATE TABLE decisions (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  submission_id UUID NOT NULL REFERENCES submissions(id),
  version INT NOT NULL,
  is_current BOOLEAN NOT NULL DEFAULT TRUE,
  composite_score INT NOT NULL,
  recommendation VARCHAR(8) NOT NULL,          -- Accept|Refer|Decline
  narrative TEXT, narrative_source VARCHAR(20),-- ai|template-fallback
  pricing_guidance TEXT, exposure_flags JSONB,
  review_status VARCHAR(16) NOT NULL DEFAULT 'AI_PROPOSED', -- AI_PROPOSED|HUMAN_APPROVED
  approved_by TEXT, approved_at TIMESTAMPTZ,
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  UNIQUE (submission_id, version)
);
CREATE UNIQUE INDEX one_current_decision ON decisions(submission_id) WHERE is_current;

CREATE TABLE audit_entries (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  decision_id UUID NOT NULL REFERENCES decisions(id),
  factor TEXT NOT NULL, impact TEXT NOT NULL, explanation TEXT NOT NULL
);

CREATE TABLE task_results (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  task_id UUID NOT NULL UNIQUE,
  submission_id UUID NOT NULL REFERENCES submissions(id),
  task_type VARCHAR(12) NOT NULL, status VARCHAR(8) NOT NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE event_logs (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  submission_id UUID NOT NULL REFERENCES submissions(id),
  task_id UUID,
  event_type VARCHAR(64) NOT NULL, status VARCHAR(16) NOT NULL, actor VARCHAR(20) NOT NULL,
  detail JSONB, error_message TEXT, created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX idx_events_sub ON event_logs(submission_id, created_at);
CREATE INDEX idx_events_task ON event_logs(task_id) WHERE task_id IS NOT NULL;
