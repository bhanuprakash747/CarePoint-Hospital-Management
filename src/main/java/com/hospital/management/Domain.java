package com.hospital.management;

import jakarta.persistence.*;
import jakarta.validation.constraints.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

enum Role { ADMIN, DOCTOR, PATIENT }
enum DoctorApprovalStatus { PENDING, APPROVED, REJECTED }
enum AppointmentStatus { BOOKED, CONFIRMED, COMPLETED, CANCELLED }

@Entity
@Table(name = "users")
class User {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) Long id;
    @NotBlank String name;
    @Column(unique = true, nullable = false) @Email String email;
    @Column(nullable = false) String password;
    @Enumerated(EnumType.STRING) @Column(nullable = false) Role role;
    @Enumerated(EnumType.STRING) @Column(name = "doctor_approval_status", length = 20) DoctorApprovalStatus doctorApprovalStatus;
    String phone;
    String specialization;
    String department;
    String licenseNumber;
    String address;
    LocalDate dateOfBirth;
    String gender;
    boolean enabled = true;

    protected User() {}

    User(String name, String email, String password, Role role) {
        this.name = name;
        this.email = email;
        this.password = password;
        this.role = role;
        this.doctorApprovalStatus = role == Role.DOCTOR ? DoctorApprovalStatus.PENDING : null;
    }
}

@Entity
@Table(name = "doctor_availability_slots", uniqueConstraints =
        @UniqueConstraint(name = "uq_doctor_slot_start", columnNames = {"doctor_id", "start_time"}))
class DoctorAvailabilitySlot {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) Long id;
    @ManyToOne(optional = false) User doctor;
    @Column(name = "start_time", nullable = false) LocalDateTime startTime;
    @Column(name = "end_time", nullable = false) LocalDateTime endTime;

    protected DoctorAvailabilitySlot() {}

    DoctorAvailabilitySlot(User doctor, LocalDateTime startTime, LocalDateTime endTime) {
        this.doctor = doctor;
        this.startTime = startTime;
        this.endTime = endTime;
    }
}

@Entity
@Table(name = "appointments")
class Appointment {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) Long id;
    @ManyToOne(optional = false) User patient;
    @ManyToOne(optional = false) User doctor;
    @ManyToOne @JoinColumn(name = "availability_slot_id") DoctorAvailabilitySlot availabilitySlot;
    @Column(name = "appointment_time", nullable = false) LocalDateTime appointmentTime;
    @Enumerated(EnumType.STRING) AppointmentStatus status = AppointmentStatus.BOOKED;
    String reason;
    String notes;

    protected Appointment() {}

    Appointment(User patient, User doctor, DoctorAvailabilitySlot availabilitySlot, String reason) {
        this.patient = patient;
        this.doctor = doctor;
        this.availabilitySlot = availabilitySlot;
        this.appointmentTime = availabilitySlot.startTime;
        this.reason = reason;
    }
}

@Entity
@Table(name = "medical_record_audits")
class MedicalRecordAudit {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) Long id;
    @ManyToOne(optional = false) MedicalRecord record;
    @ManyToOne(optional = false) User changedBy;
    @Column(length = 4000) String previousDiagnosis;
    @Column(length = 4000) String previousPrescription;
    @Column(length = 4000) String previousNotes;
    @Column(nullable = false) LocalDateTime changedAt = LocalDateTime.now();

    protected MedicalRecordAudit() {}

    MedicalRecordAudit(MedicalRecord record, User changedBy) {
        this.record = record;
        this.changedBy = changedBy;
        this.previousDiagnosis = record.diagnosis;
        this.previousPrescription = record.prescription;
        this.previousNotes = record.notes;
    }
}

@Entity
@Table(name = "medical_record")
class MedicalRecord {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) Long id;
    @ManyToOne(optional = false) User patient;
    @ManyToOne(optional = false) User doctor;
    @ManyToOne Appointment appointment;
    @Column(length = 4000) String diagnosis;
    @Column(length = 4000) String prescription;
    @Column(length = 4000) String notes;
    LocalDateTime createdAt = LocalDateTime.now();

    protected MedicalRecord() {}
}

@Entity
class Invoice {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) Long id;
    @OneToOne(optional = false) Appointment appointment;
    @Column(nullable = false, precision = 10, scale = 2) BigDecimal amount;
    String description;
    boolean paid = false;
    LocalDateTime createdAt = LocalDateTime.now();

    protected Invoice() {}
}

record RegisterRequest(@NotBlank String name, @Email @NotBlank String email,
                       @NotBlank @Size(min = 8) String password, @NotNull Role role,
                       String phone, String specialization, String department, String licenseNumber) {}
record LoginRequest(@Email @NotBlank String email, @NotBlank String password) {}
record AuthResponse(String token, Long id, String name, String email, Role role,
                    DoctorApprovalStatus approvalStatus) {}
record AppointmentRequest(@NotNull Long doctorId, @NotNull LocalDateTime appointmentTime,
                          @NotBlank String reason, Long availabilitySlotId) {}
record AvailabilitySlotRequest(@NotNull LocalDateTime startTime, @NotNull LocalDateTime endTime) {}
record DoctorApprovalRequest(@NotNull DoctorApprovalStatus status) {}
record RecordRequest(@NotNull Long appointmentId, @NotBlank String diagnosis,
                     @NotBlank String prescription, String notes) {}
record RecordUpdateRequest(@NotBlank String diagnosis, @NotBlank String prescription, String notes) {}
record InvoiceRequest(@NotNull Long appointmentId, @NotNull @DecimalMin("0.01") BigDecimal amount,
                      @NotBlank String description) {}

record UserSummary(Long id, String name, String email, Role role, DoctorApprovalStatus approvalStatus,
                   String phone, String specialization, String department, String licenseNumber) {}
record AvailabilitySlotResponse(Long id, Long doctorId, LocalDateTime startTime, LocalDateTime endTime) {}
record AppointmentResponse(Long id, UserSummary patient, UserSummary doctor, Long availabilitySlotId,
                           LocalDateTime appointmentTime, AppointmentStatus status, String reason, String notes) {}
record MedicalRecordResponse(Long id, UserSummary patient, UserSummary doctor, Long appointmentId,
                             String diagnosis, String prescription, String notes, LocalDateTime createdAt) {}
record MedicalRecordAuditResponse(Long id, UserSummary changedBy, String previousDiagnosis,
                                  String previousPrescription, String previousNotes, LocalDateTime changedAt) {}
record AppointmentReference(Long id, UserSummary patient) {}
record InvoiceResponse(Long id, AppointmentReference appointment, BigDecimal amount,
                       String description, boolean paid, LocalDateTime createdAt) {}
