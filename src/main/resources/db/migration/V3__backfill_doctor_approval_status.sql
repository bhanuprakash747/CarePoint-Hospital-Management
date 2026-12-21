-- Preserve the existing DoctorApprovalMigration scope. Only doctors whose
-- approval status is missing become PENDING. Existing non-null statuses and
-- all non-doctor accounts remain unchanged.
UPDATE `users`
SET `doctor_approval_status` = 'PENDING'
WHERE `role` = 'DOCTOR'
  AND `doctor_approval_status` IS NULL;
