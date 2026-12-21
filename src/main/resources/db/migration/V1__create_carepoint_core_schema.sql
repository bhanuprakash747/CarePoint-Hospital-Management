-- Canonical MySQL 8 schema for a NEW CarePoint installation.
-- This file is also the proposed schema specification. Do not run it against an
-- existing database without a separate schema comparison and adoption plan.
-- The database must already exist. No database is created or selected here.
-- Names follow Spring Boot's default physical naming strategy. String lengths
-- without explicit JPA lengths use the JPA default of 255. Confirm enum types,
-- datetime precision, collation and Boolean mappings with Hibernate validation
-- on disposable MySQL before adopting this specification.
-- V2 replaces the legacy appointment unique index after establishing its
-- replacement. V3 backfills only missing doctor approval statuses.

CREATE TABLE `users` (
    `id` BIGINT NOT NULL AUTO_INCREMENT,
    `name` VARCHAR(255),
    `email` VARCHAR(255) NOT NULL,
    `password` VARCHAR(255) NOT NULL,
    `role` ENUM('ADMIN', 'DOCTOR', 'PATIENT') NOT NULL,
    `doctor_approval_status` ENUM('APPROVED', 'PENDING', 'REJECTED'),
    `phone` VARCHAR(255),
    `specialization` VARCHAR(255),
    `department` VARCHAR(255),
    `license_number` VARCHAR(255),
    `address` VARCHAR(255),
    `date_of_birth` DATE,
    `gender` VARCHAR(255),
    `enabled` BIT(1) NOT NULL,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uq_users_email` (`email`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `doctor_availability_slots` (
    `id` BIGINT NOT NULL AUTO_INCREMENT,
    `doctor_id` BIGINT NOT NULL,
    `start_time` DATETIME(6) NOT NULL,
    `end_time` DATETIME(6) NOT NULL,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uq_doctor_slot_start` (`doctor_id`, `start_time`),
    CONSTRAINT `fk_slots_doctor` FOREIGN KEY (`doctor_id`) REFERENCES `users` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `appointments` (
    `id` BIGINT NOT NULL AUTO_INCREMENT,
    `patient_id` BIGINT NOT NULL,
    `doctor_id` BIGINT NOT NULL,
    `availability_slot_id` BIGINT,
    `appointment_time` DATETIME(6) NOT NULL,
    `status` ENUM('BOOKED', 'CANCELLED', 'COMPLETED', 'CONFIRMED'),
    `reason` VARCHAR(255),
    `notes` VARCHAR(255),
    PRIMARY KEY (`id`),
    KEY `ix_appointments_patient_fk` (`patient_id`),
    KEY `ix_appointments_doctor_fk` (`doctor_id`),
    KEY `ix_appointments_slot_fk` (`availability_slot_id`),
    UNIQUE KEY `uq_appointments_doctor_time` (`doctor_id`, `appointment_time`),
    CONSTRAINT `fk_appointments_patient` FOREIGN KEY (`patient_id`) REFERENCES `users` (`id`),
    CONSTRAINT `fk_appointments_doctor` FOREIGN KEY (`doctor_id`) REFERENCES `users` (`id`),
    CONSTRAINT `fk_appointments_slot` FOREIGN KEY (`availability_slot_id`) REFERENCES `doctor_availability_slots` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `medical_record` (
    `id` BIGINT NOT NULL AUTO_INCREMENT,
    `patient_id` BIGINT NOT NULL,
    `doctor_id` BIGINT NOT NULL,
    `appointment_id` BIGINT,
    `diagnosis` VARCHAR(4000),
    `prescription` VARCHAR(4000),
    `notes` VARCHAR(4000),
    `created_at` DATETIME(6),
    PRIMARY KEY (`id`),
    KEY `ix_records_patient_fk` (`patient_id`),
    KEY `ix_records_doctor_fk` (`doctor_id`),
    KEY `ix_records_appointment_fk` (`appointment_id`),
    CONSTRAINT `fk_records_patient` FOREIGN KEY (`patient_id`) REFERENCES `users` (`id`),
    CONSTRAINT `fk_records_doctor` FOREIGN KEY (`doctor_id`) REFERENCES `users` (`id`),
    CONSTRAINT `fk_records_appointment` FOREIGN KEY (`appointment_id`) REFERENCES `appointments` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `medical_record_audits` (
    `id` BIGINT NOT NULL AUTO_INCREMENT,
    `record_id` BIGINT NOT NULL,
    `changed_by_id` BIGINT NOT NULL,
    `previous_diagnosis` VARCHAR(4000),
    `previous_prescription` VARCHAR(4000),
    `previous_notes` VARCHAR(4000),
    `changed_at` DATETIME(6) NOT NULL,
    PRIMARY KEY (`id`),
    KEY `ix_record_audits_record_fk` (`record_id`),
    KEY `ix_record_audits_user_fk` (`changed_by_id`),
    CONSTRAINT `fk_record_audits_record` FOREIGN KEY (`record_id`) REFERENCES `medical_record` (`id`),
    CONSTRAINT `fk_record_audits_user` FOREIGN KEY (`changed_by_id`) REFERENCES `users` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `invoice` (
    `id` BIGINT NOT NULL AUTO_INCREMENT,
    `appointment_id` BIGINT NOT NULL,
    `amount` DECIMAL(10,2) NOT NULL,
    `description` VARCHAR(255),
    `paid` BIT(1) NOT NULL,
    `created_at` DATETIME(6),
    PRIMARY KEY (`id`),
    UNIQUE KEY `uq_invoice_appointment` (`appointment_id`),
    CONSTRAINT `fk_invoice_appointment` FOREIGN KEY (`appointment_id`) REFERENCES `appointments` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
