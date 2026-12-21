-- MySQL 8 / InnoDB. Expected starting point is exactly the V1 schema,
-- including uq_appointments_doctor_time and ix_appointments_doctor_fk.
-- Do not use this script to reconcile an unknown existing installation.
-- Before any authorized upgrade, check for unexpected status values, null
-- statuses and conflicting non-cancelled doctor/time pairs. Resolve any
-- discrepancies through a separately approved process without deleting history.
-- Adding the unique index below fails if active pairs conflict. MySQL DDL can
-- commit each statement independently, so inspect the actual schema after any
-- failure before attempting recovery. Stop application writes during upgrade.

-- Cancelled rows keep their history and receive NULL in this generated column.
-- All other statuses, including a legacy NULL status, retain the doctor ID.
ALTER TABLE `appointments`
    ADD COLUMN `active_doctor_id` BIGINT
    GENERATED ALWAYS AS (CASE WHEN `status` = 'CANCELLED' THEN NULL ELSE `doctor_id` END) STORED;

-- Establish replacement enforcement before removing the old index. MySQL
-- permits multiple NULL values in a unique index, allowing cancelled history.
CREATE UNIQUE INDEX `uq_appointments_active_slot`
    ON `appointments` (`active_doctor_id`, `appointment_time`);

-- The legacy index also blocks rebooking a cancelled time. Remove only this
-- known V1 index after the replacement succeeds. The separate doctor index
-- remains available to support the doctor foreign key.
ALTER TABLE `appointments` DROP INDEX `uq_appointments_doctor_time`;
