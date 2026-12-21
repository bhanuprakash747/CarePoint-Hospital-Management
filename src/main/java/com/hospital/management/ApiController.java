package com.hospital.management;

import jakarta.validation.Valid;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.MethodArgumentNotValidException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

@RestController
@RequestMapping("/api")
class ApiController {
    private final UserRepository users;
    private final AppointmentRepository appointments;
    private final DoctorAvailabilityRepository availability;
    private final MedicalRecordRepository records;
    private final MedicalRecordAuditRepository recordAudits;
    private final InvoiceRepository invoices;
    private final PasswordEncoder encoder;
    private final JwtService jwt;

    ApiController(UserRepository users, AppointmentRepository appointments,
                  DoctorAvailabilityRepository availability, MedicalRecordRepository records,
                  MedicalRecordAuditRepository recordAudits, InvoiceRepository invoices,
                  PasswordEncoder encoder, JwtService jwt) {
        this.users = users;
        this.appointments = appointments;
        this.availability = availability;
        this.records = records;
        this.recordAudits = recordAudits;
        this.invoices = invoices;
        this.encoder = encoder;
        this.jwt = jwt;
    }

    private User current(Authentication authentication) {
        if (authentication == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        User user = users.findByEmail(authentication.getName())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
        if (!user.enabled) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Account is disabled");
        return user;
    }

    private User requireRole(Authentication authentication, Role... allowed) {
        User user = current(authentication);
        if (Arrays.stream(allowed).noneMatch(role -> role == user.role)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Insufficient role");
        }
        if (user.role == Role.DOCTOR) requireApprovedDoctor(user);
        return user;
    }

    private User requireApprovedDoctor(User user) {
        if (user.role != Role.DOCTOR || user.doctorApprovalStatus != DoctorApprovalStatus.APPROVED) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Doctor approval is required");
        }
        return user;
    }

    private UserSummary userView(User user) {
        return new UserSummary(user.id, user.name, user.email, user.role, user.doctorApprovalStatus,
                user.phone, user.specialization, user.department, user.licenseNumber);
    }

    private AvailabilitySlotResponse availabilityView(DoctorAvailabilitySlot slot) {
        return new AvailabilitySlotResponse(slot.id, slot.doctor.id, slot.startTime, slot.endTime);
    }

    private AppointmentResponse appointmentView(Appointment appointment) {
        return new AppointmentResponse(appointment.id, userView(appointment.patient), userView(appointment.doctor),
                appointment.availabilitySlot == null ? null : appointment.availabilitySlot.id,
                appointment.appointmentTime, appointment.status, appointment.reason, appointment.notes);
    }

    private MedicalRecordResponse recordView(MedicalRecord record) {
        return new MedicalRecordResponse(record.id, userView(record.patient), userView(record.doctor),
                record.appointment == null ? null : record.appointment.id, record.diagnosis,
                record.prescription, record.notes, record.createdAt);
    }

    private InvoiceResponse invoiceView(Invoice invoice) {
        return new InvoiceResponse(invoice.id,
                new AppointmentReference(invoice.appointment.id, userView(invoice.appointment.patient)),
                invoice.amount, invoice.description, invoice.paid, invoice.createdAt);
    }

    private void validateSlotTime(LocalDateTime start, LocalDateTime end) {
        if (start == null || end == null) {
            throw new AvailabilityProblem(HttpStatus.BAD_REQUEST, "Start and end times are required.");
        }
        if (!end.isAfter(start)) {
            throw new AvailabilityProblem(HttpStatus.BAD_REQUEST, "End time must be after start time.");
        }
        if (!start.isAfter(LocalDateTime.now())) {
            throw new AvailabilityProblem(HttpStatus.BAD_REQUEST, "Start time must be in the future.");
        }
    }

    private void validateNoOverlap(Long doctorId, LocalDateTime start, LocalDateTime end, Long excludedSlotId) {
        if (!availability.findOverlaps(doctorId, start, end, excludedSlotId).isEmpty()) {
            throw new AvailabilityProblem(HttpStatus.CONFLICT, "This time overlaps an existing availability slot.");
        }
    }

    private static class AvailabilityProblem extends RuntimeException {
        final HttpStatus status;
        AvailabilityProblem(HttpStatus status, String message) { super(message); this.status = status; }
    }

    @ExceptionHandler(AvailabilityProblem.class)
    ResponseEntity<Map<String, String>> availabilityProblem(AvailabilityProblem problem) {
        return ResponseEntity.status(problem.status).body(Map.of("message", problem.getMessage()));
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class})
    ResponseEntity<Map<String, String>> availabilityRequestError(Exception error, HttpServletRequest request)
            throws Exception {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        boolean availabilityRequest = ("POST".equals(request.getMethod()) && path.equals("/api/doctors/me/availability"))
                || ("PUT".equals(request.getMethod()) && path.matches("/api/doctors/me/availability/[^/]+"));
        if (!availabilityRequest) throw error;
        String message = error instanceof MethodArgumentNotValidException
                ? "Start and end times are required."
                : "Enter valid start and end date and time values.";
        return ResponseEntity.badRequest().body(Map.of("message", message));
    }

    @GetMapping("/health")
    Map<String, String> health() {
        return Map.of("status", "ok", "service", "hospital-management");
    }

    @PostMapping("/auth/register")
    @Transactional
    AuthResponse register(@Valid @RequestBody RegisterRequest request) {
        if (request.role() == Role.ADMIN) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Admin registration is disabled");
        }
        String email = request.email().trim().toLowerCase(Locale.ROOT);
        if (users.findByEmail(email).isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Email already registered");
        }
        User user = new User(request.name().trim(), email, encoder.encode(request.password()), request.role());
        user.phone = request.phone();
        user.specialization = request.specialization();
        user.department = request.department();
        user.licenseNumber = request.licenseNumber();
        user = users.saveAndFlush(user);
        if (user.role == Role.DOCTOR) {
            return new AuthResponse(null, user.id, user.name, user.email, user.role, user.doctorApprovalStatus);
        }
        return auth(user);
    }

    @PostMapping("/auth/login")
    AuthResponse login(@Valid @RequestBody LoginRequest request) {
        String email = request.email().trim().toLowerCase(Locale.ROOT);
        User user = users.findByEmail(email)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid credentials"));
        if (!user.enabled || !encoder.matches(request.password(), user.password)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid credentials");
        }
        if (user.role == Role.DOCTOR && user.doctorApprovalStatus != DoctorApprovalStatus.APPROVED) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Doctor application is not approved");
        }
        return auth(user);
    }

    private AuthResponse auth(User user) {
        return new AuthResponse(jwt.create(user), user.id, user.name, user.email, user.role,
                user.doctorApprovalStatus);
    }

    @GetMapping("/auth/me")
    Map<String, Object> me(Authentication authentication) {
        User user = current(authentication);
        return Map.of("id", user.id, "name", user.name, "email", user.email, "role", user.role,
                "approvalStatus", Objects.toString(user.doctorApprovalStatus, ""),
                "phone", Objects.toString(user.phone, ""));
    }

    @GetMapping("/doctors")
    List<UserSummary> doctors(@RequestParam(defaultValue = "") String specialization) {
        List<User> found = specialization.isBlank()
                ? users.findByRoleAndDoctorApprovalStatus(Role.DOCTOR, DoctorApprovalStatus.APPROVED)
                : users.findByRoleAndSpecializationContainingIgnoreCase(Role.DOCTOR, specialization).stream()
                    .filter(user -> user.doctorApprovalStatus == DoctorApprovalStatus.APPROVED).toList();
        return found.stream().map(this::userView).toList();
    }

    @GetMapping("/departments")
    List<String> departments() {
        return users.findByRoleAndDoctorApprovalStatus(Role.DOCTOR, DoctorApprovalStatus.APPROVED)
                .stream().map(user -> user.department).filter(Objects::nonNull).distinct().sorted().toList();
    }

    @GetMapping("/doctors/{doctorId}/availability")
    List<AvailabilitySlotResponse> publicAvailability(@PathVariable Long doctorId, Authentication authentication) {
        current(authentication);
        User doctor = users.findById(doctorId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Doctor not found"));
        requireApprovedDoctor(doctor);
        return availability.findAvailableForPatient(doctorId, LocalDateTime.now()).stream()
                .map(this::availabilityView).toList();
    }

    @GetMapping("/doctors/me/availability")
    List<AvailabilitySlotResponse> myAvailability(Authentication authentication) {
        User doctor = requireRole(authentication, Role.DOCTOR);
        return availability.findByDoctorIdOrderByStartTimeAsc(doctor.id).stream()
                .map(this::availabilityView).toList();
    }

    @PostMapping("/doctors/me/availability")
    @Transactional
    AvailabilitySlotResponse addAvailability(@Valid @RequestBody AvailabilitySlotRequest request,
                                               Authentication authentication) {
        User identity = requireRole(authentication, Role.DOCTOR);
        User doctor = users.findByIdForUpdate(identity.id).orElseThrow();
        validateSlotTime(request.startTime(), request.endTime());
        validateNoOverlap(doctor.id, request.startTime(), request.endTime(), null);
        try {
            return availabilityView(availability.saveAndFlush(
                    new DoctorAvailabilitySlot(doctor, request.startTime(), request.endTime())));
        } catch (DataIntegrityViolationException duplicate) {
            throw new AvailabilityProblem(HttpStatus.CONFLICT, "This availability slot already exists.");
        }
    }

    @PutMapping("/doctors/me/availability/{slotId}")
    @Transactional
    AvailabilitySlotResponse updateAvailability(@PathVariable Long slotId,
                                                 @Valid @RequestBody AvailabilitySlotRequest request,
                                                 Authentication authentication) {
        User identity = requireRole(authentication, Role.DOCTOR);
        User doctor = users.findByIdForUpdate(identity.id).orElseThrow();
        DoctorAvailabilitySlot slot = availability.findByIdAndDoctorId(slotId, doctor.id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Availability slot not found"));
        if (appointments.existsByAvailabilitySlotIdAndStatusNot(slot.id, AppointmentStatus.CANCELLED)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A booked slot cannot be changed");
        }
        validateSlotTime(request.startTime(), request.endTime());
        validateNoOverlap(doctor.id, request.startTime(), request.endTime(), slot.id);
        slot.startTime = request.startTime();
        slot.endTime = request.endTime();
        try {
            return availabilityView(availability.saveAndFlush(slot));
        } catch (DataIntegrityViolationException duplicate) {
            throw new AvailabilityProblem(HttpStatus.CONFLICT, "This availability slot already exists.");
        }
    }

    @DeleteMapping("/doctors/me/availability/{slotId}")
    @Transactional
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteAvailability(@PathVariable Long slotId, Authentication authentication) {
        User identity = requireRole(authentication, Role.DOCTOR);
        User doctor = users.findByIdForUpdate(identity.id).orElseThrow();
        DoctorAvailabilitySlot slot = availability.findByIdAndDoctorId(slotId, doctor.id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Availability slot not found"));
        if (appointments.existsByAvailabilitySlotIdAndStatusNot(slot.id, AppointmentStatus.CANCELLED)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A booked slot cannot be removed");
        }
        availability.delete(slot);
    }

    @PostMapping("/appointments")
    @Transactional
    AppointmentResponse book(@Valid @RequestBody AppointmentRequest request, Authentication authentication) {
        User patient = requireRole(authentication, Role.PATIENT);
        User doctor = users.findByIdForUpdate(request.doctorId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Doctor not found"));
        requireApprovedDoctor(doctor);
        if (!request.appointmentTime().isAfter(LocalDateTime.now())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Appointment must be in the future");
        }
        DoctorAvailabilitySlot slot = request.availabilitySlotId() == null
                ? availability.findByDoctorIdAndStartTime(doctor.id, request.appointmentTime()).orElse(null)
                : availability.findByIdAndDoctorId(request.availabilitySlotId(), doctor.id).orElse(null);
        if (slot == null || !slot.startTime.equals(request.appointmentTime())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Choose an available doctor time slot");
        }
        if (appointments.existsByAvailabilitySlotIdAndStatusNot(slot.id, AppointmentStatus.CANCELLED) ||
                appointments.existsByDoctorIdAndAppointmentTimeAndStatusNot(doctor.id, slot.startTime,
                        AppointmentStatus.CANCELLED)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Doctor is already booked at this time");
        }
        try {
            Appointment appointment = appointments.saveAndFlush(new Appointment(patient, doctor, slot, request.reason()));
            return appointmentView(appointment);
        } catch (DataIntegrityViolationException duplicate) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Doctor is already booked at this time", duplicate);
        }
    }

    @GetMapping("/appointments")
    List<AppointmentResponse> myAppointments(Authentication authentication) {
        User user = current(authentication);
        List<Appointment> found;
        if (user.role == Role.PATIENT) found = appointments.findByPatientIdOrderByAppointmentTimeDesc(user.id);
        else if (user.role == Role.DOCTOR) {
            requireApprovedDoctor(user);
            found = appointments.findByDoctorIdOrderByAppointmentTimeDesc(user.id);
        } else {
            requireRole(authentication, Role.ADMIN);
            found = appointments.findAll();
        }
        return found.stream().map(this::appointmentView).toList();
    }

    @PatchMapping("/appointments/{id}/status")
    @Transactional
    AppointmentResponse status(@PathVariable Long id, @RequestParam AppointmentStatus status,
                               Authentication authentication) {
        Appointment appointment = appointments.findByIdForUpdate(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        User user = current(authentication);
        if (user.role == Role.DOCTOR) requireApprovedDoctor(user);
        if (user.role != Role.ADMIN && !Objects.equals(user.id, appointment.doctor.id) &&
                !Objects.equals(user.id, appointment.patient.id)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        if (user.role == Role.PATIENT && status != AppointmentStatus.CANCELLED) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Patients may only cancel their appointments");
        }
        if (user.role == Role.DOCTOR && status == AppointmentStatus.BOOKED) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Doctors cannot reset an appointment to BOOKED");
        }
        if (appointment.status == status) return appointmentView(appointment);
        boolean allowed = switch (appointment.status) {
            case BOOKED -> status == AppointmentStatus.CONFIRMED || status == AppointmentStatus.COMPLETED
                    || status == AppointmentStatus.CANCELLED;
            case CONFIRMED -> status == AppointmentStatus.COMPLETED || status == AppointmentStatus.CANCELLED;
            case COMPLETED, CANCELLED -> false;
        };
        if (!allowed) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Appointment status transition is not allowed");
        }
        appointment.status = status;
        if (status == AppointmentStatus.CANCELLED) appointment.availabilitySlot = null;
        return appointmentView(appointments.save(appointment));
    }

    @PostMapping("/records")
    @Transactional
    MedicalRecordResponse createRecord(@Valid @RequestBody RecordRequest request, Authentication authentication) {
        User user = requireRole(authentication, Role.DOCTOR, Role.ADMIN);
        Appointment appointment = appointments.findById(request.appointmentId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (user.role == Role.DOCTOR && !Objects.equals(user.id, appointment.doctor.id)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        if (appointment.status != AppointmentStatus.COMPLETED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Medical records can only be created for completed appointments");
        }
        MedicalRecord record = new MedicalRecord();
        record.patient = appointment.patient;
        record.doctor = appointment.doctor;
        record.appointment = appointment;
        record.diagnosis = request.diagnosis();
        record.prescription = request.prescription();
        record.notes = request.notes();
        return recordView(records.save(record));
    }

    @PutMapping("/records/{id}")
    @Transactional
    MedicalRecordResponse updateRecord(@PathVariable Long id, @Valid @RequestBody RecordUpdateRequest request,
                                       Authentication authentication) {
        User user = requireRole(authentication, Role.DOCTOR, Role.ADMIN);
        MedicalRecord record = records.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (user.role == Role.DOCTOR && !Objects.equals(user.id, record.doctor.id)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        if (record.appointment == null || record.appointment.status != AppointmentStatus.COMPLETED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Only completed visit records can be updated");
        }
        recordAudits.save(new MedicalRecordAudit(record, user));
        record.diagnosis = request.diagnosis();
        record.prescription = request.prescription();
        record.notes = request.notes();
        return recordView(records.save(record));
    }

    @GetMapping("/records")
    List<MedicalRecordResponse> records(Authentication authentication) {
        User user = current(authentication);
        List<MedicalRecord> found;
        if (user.role == Role.PATIENT) found = records.findByPatientIdOrderByCreatedAtDesc(user.id);
        else if (user.role == Role.DOCTOR) {
            requireApprovedDoctor(user);
            found = records.findByDoctorIdOrderByCreatedAtDesc(user.id);
        } else {
            requireRole(authentication, Role.ADMIN);
            found = records.findAll();
        }
        return found.stream().map(this::recordView).toList();
    }

    @GetMapping("/records/{id}/audit")
    List<MedicalRecordAuditResponse> recordAudit(@PathVariable Long id, Authentication authentication) {
        User user = current(authentication);
        MedicalRecord record = records.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (user.role == Role.DOCTOR) requireApprovedDoctor(user);
        if (user.role != Role.ADMIN && (user.role != Role.DOCTOR || !Objects.equals(user.id, record.doctor.id))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        return recordAudits.findByRecordIdOrderByChangedAtDesc(id).stream()
                .map(audit -> new MedicalRecordAuditResponse(audit.id, userView(audit.changedBy),
                        audit.previousDiagnosis, audit.previousPrescription, audit.previousNotes, audit.changedAt))
                .toList();
    }

    @PostMapping("/invoices")
    @Transactional
    InvoiceResponse createInvoice(@Valid @RequestBody InvoiceRequest request, Authentication authentication) {
        requireRole(authentication, Role.ADMIN);
        Appointment appointment = appointments.findById(request.appointmentId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (appointment.status != AppointmentStatus.COMPLETED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Invoices can only be issued for completed appointments");
        }
        if (invoices.existsByAppointmentId(appointment.id)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Invoice already exists");
        }
        Invoice invoice = new Invoice();
        invoice.appointment = appointment;
        invoice.amount = request.amount();
        invoice.description = request.description();
        try {
            return invoiceView(invoices.saveAndFlush(invoice));
        } catch (DataIntegrityViolationException duplicate) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Invoice already exists", duplicate);
        }
    }

    @GetMapping("/invoices")
    List<InvoiceResponse> invoices(Authentication authentication) {
        User user = current(authentication);
        List<Invoice> found;
        if (user.role == Role.PATIENT) found = invoices.findByAppointmentPatientIdOrderByCreatedAtDesc(user.id);
        else {
            requireRole(authentication, Role.ADMIN);
            found = invoices.findAll();
        }
        return found.stream().map(this::invoiceView).toList();
    }

    @PatchMapping("/invoices/{id}/mark-paid")
    @Transactional
    InvoiceResponse markInvoicePaid(@PathVariable Long id, Authentication authentication) {
        requireRole(authentication, Role.ADMIN);
        int updated = invoices.markPaidIfPending(id);
        Invoice invoice = invoices.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Invoice not found"));
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Invoice is already marked as paid");
        }
        return invoiceView(invoice);
    }

    @GetMapping("/admin/users")
    List<UserSummary> allUsers(Authentication authentication) {
        requireRole(authentication, Role.ADMIN);
        return users.findAll().stream().map(this::userView).toList();
    }

    @GetMapping("/admin/doctors/pending")
    List<UserSummary> pendingDoctors(Authentication authentication) {
        requireRole(authentication, Role.ADMIN);
        return users.findByRoleAndDoctorApprovalStatus(Role.DOCTOR, DoctorApprovalStatus.PENDING)
                .stream().map(this::userView).toList();
    }

    @PatchMapping("/admin/doctors/{id}/approval")
    @Transactional
    UserSummary approveDoctor(@PathVariable Long id, @Valid @RequestBody DoctorApprovalRequest request,
                              Authentication authentication) {
        requireRole(authentication, Role.ADMIN);
        if (request.status() == DoctorApprovalStatus.PENDING) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "An application must be approved or rejected");
        }
        User doctor = users.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (doctor.role != Role.DOCTOR) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "User is not a doctor");
        doctor.doctorApprovalStatus = request.status();
        return userView(users.save(doctor));
    }

    @PostMapping("/admin/doctors")
    @Transactional
    UserSummary addDoctor(@Valid @RequestBody RegisterRequest request, Authentication authentication) {
        requireRole(authentication, Role.ADMIN);
        String email = request.email().trim().toLowerCase(Locale.ROOT);
        if (users.findByEmail(email).isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Email already registered");
        }
        User doctor = new User(request.name().trim(), email, encoder.encode(request.password()), Role.DOCTOR);
        doctor.doctorApprovalStatus = DoctorApprovalStatus.APPROVED;
        doctor.phone = request.phone();
        doctor.specialization = request.specialization();
        doctor.department = request.department();
        doctor.licenseNumber = request.licenseNumber();
        return userView(users.save(doctor));
    }

    @GetMapping("/admin/dashboard")
    Map<String, Long> dashboard(Authentication authentication) {
        requireRole(authentication, Role.ADMIN);
        return Map.of(
                "doctors", (long) users.findByRoleAndDoctorApprovalStatus(Role.DOCTOR, DoctorApprovalStatus.APPROVED).size(),
                "pendingDoctorApplications", (long) users.findByRoleAndDoctorApprovalStatus(Role.DOCTOR, DoctorApprovalStatus.PENDING).size(),
                "patients", (long) users.findByRole(Role.PATIENT).size(),
                "appointments", appointments.count(),
                "records", records.count(),
                "invoices", invoices.count());
    }
}
