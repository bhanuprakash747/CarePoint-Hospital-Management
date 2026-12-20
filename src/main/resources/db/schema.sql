CREATE DATABASE IF NOT EXISTS hospital_db CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
USE hospital_db;
-- Hibernate creates and updates users, appointments, medical_record and invoice tables at startup.
-- Register the first administrator by inserting an account with a BCrypt password hash through a controlled bootstrap process.
