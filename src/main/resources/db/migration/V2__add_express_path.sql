-- F2: add express_path flag to submissions so the orchestration state machine
-- can auto-skip the COPE review step when POST /evaluate is used.
-- The column is NOT NULL with default FALSE so existing rows are unaffected.
ALTER TABLE submissions ADD COLUMN IF NOT EXISTS express_path BOOLEAN NOT NULL DEFAULT FALSE;
