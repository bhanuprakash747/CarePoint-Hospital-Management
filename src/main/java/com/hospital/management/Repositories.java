package com.hospital.management;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

interface UserRepository extends JpaRepository<User, Long> {
    Optional<User> findByEmail(String email);
    List<User> findByRole(Role role);
    List<User> findByRoleAndDoctorApprovalStatus(Role role, DoctorApprovalStatus status);
    List<User> findByRoleAndSpecializationContainingIgnoreCase(Role role, String specialization);
    boolean existsByRole(Role role);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.id = :id")
    Optional<User> findByIdForUpdate(@Param("id") Long id);
}

interface AppointmentRepository extends JpaRepository<Appointment, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Appointment a where a.id = :id")
    Optional<Appointment> findByIdForUpdate(@Param("id") Long id);

    boolean existsByDoctorIdAndAppointmentTimeAndStatusNot(Long doctorId, LocalDateTime time, AppointmentStatus status);
    boolean existsByAvailabilitySlotIdAndStatusNot(Long availabilitySlotId, AppointmentStatus status);
    List<Appointment> findByPatientIdOrderByAppointmentTimeDesc(Long id);
    List<Appointment> findByDoctorIdOrderByAppointmentTimeDesc(Long id);
    List<Appointment> findByStatusOrderByAppointmentTimeAsc(AppointmentStatus status);
}

interface DoctorAvailabilityRepository extends JpaRepository<DoctorAvailabilitySlot, Long> {
    Optional<DoctorAvailabilitySlot> findByIdAndDoctorId(Long id, Long doctorId);
    Optional<DoctorAvailabilitySlot> findByDoctorIdAndStartTime(Long doctorId, LocalDateTime startTime);
    List<DoctorAvailabilitySlot> findByDoctorIdOrderByStartTimeAsc(Long doctorId);

    @Query("select s from DoctorAvailabilitySlot s where s.doctor.id = :doctorId " +
            "and s.startTime > :afterTime and not exists " +
            "(select a.id from Appointment a where a.availabilitySlot = s and a.status <> com.hospital.management.AppointmentStatus.CANCELLED) order by s.startTime")
    List<DoctorAvailabilitySlot> findAvailableForPatient(@Param("doctorId") Long doctorId,
                                                          @Param("afterTime") LocalDateTime afterTime);

    @Query("select s from DoctorAvailabilitySlot s where s.doctor.id = :doctorId " +
            "and s.startTime < :endTime and s.endTime > :startTime " +
            "and (:excludeId is null or s.id <> :excludeId)")
    List<DoctorAvailabilitySlot> findOverlaps(@Param("doctorId") Long doctorId,
                                              @Param("startTime") LocalDateTime startTime,
                                              @Param("endTime") LocalDateTime endTime,
                                              @Param("excludeId") Long excludeId);
}

interface MedicalRecordRepository extends JpaRepository<MedicalRecord, Long> {
    List<MedicalRecord> findByPatientIdOrderByCreatedAtDesc(Long id);
    List<MedicalRecord> findByDoctorIdOrderByCreatedAtDesc(Long id);
}

interface MedicalRecordAuditRepository extends JpaRepository<MedicalRecordAudit, Long> {
    List<MedicalRecordAudit> findByRecordIdOrderByChangedAtDesc(Long recordId);
}

interface InvoiceRepository extends JpaRepository<Invoice, Long> {
    List<Invoice> findByAppointmentPatientIdOrderByCreatedAtDesc(Long id);
    boolean existsByAppointmentId(Long appointmentId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Invoice i set i.paid = true where i.id = :id and i.paid = false")
    int markPaidIfPending(@Param("id") Long id);
}
