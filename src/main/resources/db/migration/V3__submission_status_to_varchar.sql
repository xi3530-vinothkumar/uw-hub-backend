-- Convert submissions.status from the Postgres ENUM type `submission_status`
-- to VARCHAR, matching every other status column in the schema
-- (analysis_status, review_status, task status, event status are all VARCHAR).
--
-- Why: the JPA entity maps status with @Enumerated(EnumType.STRING), so Hibernate
-- binds the value as `character varying`. Postgres provides no implicit cast between
-- a custom ENUM type and varchar, which made INSERTs fail with
--   column "status" is of type submission_status but expression is of type character varying
-- and reads fail with
--   operator does not exist: submission_status <> character varying
-- Using VARCHAR keeps the mapping working on both real Postgres and the H2
-- (PostgreSQL mode) schema Hibernate generates for the unit-test slices.

ALTER TABLE submissions
  ALTER COLUMN status DROP DEFAULT,
  ALTER COLUMN status TYPE VARCHAR(20) USING status::text,
  ALTER COLUMN status SET DEFAULT 'DRAFT';

DROP TYPE IF EXISTS submission_status;
