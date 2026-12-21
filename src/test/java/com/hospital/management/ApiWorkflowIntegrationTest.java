package com.hospital.management;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:carepoint-test;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop", "app.jwt.secret=integration-test-secret-key-at-least-thirty-two-bytes",
        "ADMIN_BOOTSTRAP_EMAIL=admin@example.test", "ADMIN_BOOTSTRAP_PASSWORD=Integration-Only-Admin-2026!"
})
@AutoConfigureMockMvc
class ApiWorkflowIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired AppointmentRepository appointmentRepository;

    @Test void registrationApprovalAvailabilityBookingRecordsInvoicesAndPrivacy() throws Exception {
        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer not-a-valid-jwt"))
                .andExpect(status().isForbidden());
        register("patient@example.test", "PATIENT", "PatientPass9!", "Patient One");
        String patient = login("patient@example.test", "PatientPass9!");
        String otherPatient = register("other@example.test", "PATIENT", "PatientPass9!", "Patient Two");
        assertEquals(403, mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(java.util.Map.of("name", "No Admin", "email", "noadmin@example.test", "password", "SomePass9!", "role", "ADMIN")))).andReturn().getResponse().getStatus());

        MvcResult firstDoctorRegistration = mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(java.util.Map.of("name", "Doctor One", "email", "doctor@example.test",
                        "password", "DoctorPass9!", "role", "DOCTOR", "specialization", "Cardiology",
                        "department", "Heart", "licenseNumber", "LIC-001"))))
                .andExpect(status().isOk()).andReturn();
        JsonNode doctorRegistration = body(firstDoctorRegistration);
        assertEquals("PENDING", doctorRegistration.path("approvalStatus").asText());
        assertTrue(doctorRegistration.path("token").isNull() || doctorRegistration.path("token").asText().isBlank());
        assertEquals(403, mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(loginBody("doctor@example.test", "DoctorPass9!"))).andReturn().getResponse().getStatus());
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content(registerBody("Doctor Two", "doctor2@example.test", "DoctorPass9!", "DOCTOR")))
                .andExpect(status().isOk());

        String admin = login("admin@example.test", "Integration-Only-Admin-2026!");
        JsonNode pending = body(mvc.perform(get("/api/admin/doctors/pending").header("Authorization", bearer(admin))).andExpect(status().isOk()).andReturn());
        long doctorId = -1, rejectedDoctorId = -1;
        for (JsonNode application : pending) {
            if (application.path("email").asText().equals("doctor@example.test")) doctorId = application.path("id").asLong();
            if (application.path("email").asText().equals("doctor2@example.test")) rejectedDoctorId = application.path("id").asLong();
        }
        assertTrue(doctorId > 0); assertTrue(rejectedDoctorId > 0);
        mvc.perform(patch("/api/admin/doctors/{id}/approval", doctorId).header("Authorization", bearer(admin))
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(java.util.Map.of("status", "APPROVED")))).andExpect(status().isOk());
        mvc.perform(patch("/api/admin/doctors/{id}/approval", rejectedDoctorId).header("Authorization", bearer(admin))
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(java.util.Map.of("status", "REJECTED")))).andExpect(status().isOk());
        assertEquals(403, mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(loginBody("doctor2@example.test", "DoctorPass9!"))).andReturn().getResponse().getStatus());
        assertEquals(1, body(mvc.perform(get("/api/doctors").header("Authorization", bearer(patient)))
                .andExpect(status().isOk()).andReturn()).size());
        assertEquals(1, body(mvc.perform(get("/api/doctors?specialization=cardio").header("Authorization", bearer(patient)))
                .andExpect(status().isOk()).andReturn()).size());
        mvc.perform(get("/api/admin/users").header("Authorization", bearer(admin))).andExpect(status().isOk());
        String doctor = login("doctor@example.test", "DoctorPass9!");
        mvc.perform(get("/api/doctors/me/availability").header("Authorization", bearer(patient))).andExpect(status().isForbidden());

        LocalDateTime start = LocalDateTime.now().plusDays(3).withSecond(0).withNano(0);
        LocalDateTime end = start.plusMinutes(30);
        String slotJson = "{\"startTime\":\"" + start.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME) +
                "\",\"endTime\":\"" + end.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME) + "\"}";
        JsonNode slot = body(mvc.perform(post("/api/doctors/me/availability").header("Authorization", bearer(doctor))
                .contentType(MediaType.APPLICATION_JSON).content(slotJson)).andExpect(status().isOk()).andReturn());
        assertEquals(1, body(mvc.perform(get("/api/doctors/{id}/availability", doctorId).header("Authorization", bearer(patient)))
                .andExpect(status().isOk()).andReturn()).size());
        mvc.perform(post("/api/doctors/me/availability").header("Authorization", bearer(doctor))
                .contentType(MediaType.APPLICATION_JSON).content("{\"startTime\":\"" + start.plusMinutes(10).format(DateTimeFormatter.ISO_LOCAL_DATE_TIME) +
                        "\",\"endTime\":\"" + end.plusMinutes(10).format(DateTimeFormatter.ISO_LOCAL_DATE_TIME) + "\"}"))
                .andExpect(status().isConflict());
        String extendedSlot = "{\"startTime\":\"" + start.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME) +
                "\",\"endTime\":\"" + end.plusMinutes(15).format(DateTimeFormatter.ISO_LOCAL_DATE_TIME) + "\"}";
        mvc.perform(put("/api/doctors/me/availability/{id}", slot.get("id").asLong())
                .header("Authorization", bearer(doctor)).contentType(MediaType.APPLICATION_JSON).content(extendedSlot))
                .andExpect(status().isOk());
        LocalDateTime removableStart = start.plusDays(1);
        String removableSlot = "{\"startTime\":\"" + removableStart.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME) +
                "\",\"endTime\":\"" + removableStart.plusMinutes(30).format(DateTimeFormatter.ISO_LOCAL_DATE_TIME) + "\"}";
        JsonNode removable = body(mvc.perform(post("/api/doctors/me/availability").header("Authorization", bearer(doctor))
                .contentType(MediaType.APPLICATION_JSON).content(removableSlot)).andExpect(status().isOk()).andReturn());
        mvc.perform(delete("/api/doctors/me/availability/{id}", removable.get("id").asLong())
                .header("Authorization", bearer(doctor))).andExpect(status().isNoContent());
        String booking = "{\"doctorId\":" + doctorId + ",\"appointmentTime\":\"" + start.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME) +
                "\",\"availabilitySlotId\":" + slot.get("id").asLong() + ",\"reason\":\"Consultation\"}";
        JsonNode appointment = body(mvc.perform(post("/api/appointments").header("Authorization", bearer(patient))
                .contentType(MediaType.APPLICATION_JSON).content(booking)).andExpect(status().isOk()).andReturn());
        mvc.perform(post("/api/appointments").header("Authorization", bearer(otherPatient))
                .contentType(MediaType.APPLICATION_JSON).content(booking)).andExpect(status().isConflict());
        mvc.perform(patch("/api/appointments/{id}/status?status=CANCELLED", appointment.get("id").asLong())
                .header("Authorization", bearer(patient))).andExpect(status().isOk());
        long cancelledId = appointment.get("id").asLong();
        mvc.perform(patch("/api/appointments/{id}/status?status=CANCELLED", cancelledId)
                .header("Authorization", bearer(patient))).andExpect(status().isOk());
        assertRejectedTransition(cancelledId, AppointmentStatus.CONFIRMED, admin, AppointmentStatus.CANCELLED, null);
        assertRejectedTransition(cancelledId, AppointmentStatus.BOOKED, admin, AppointmentStatus.CANCELLED, null);
        assertRejectedTransition(cancelledId, AppointmentStatus.COMPLETED, admin, AppointmentStatus.CANCELLED, null);
        Appointment cancelled = appointmentRepository.findById(cancelledId).orElseThrow();
        assertEquals(AppointmentStatus.CANCELLED, cancelled.status);
        assertNull(cancelled.availabilitySlot);
        JsonNode availableAgain = body(mvc.perform(get("/api/doctors/{id}/availability", doctorId)
                .header("Authorization", bearer(otherPatient))).andExpect(status().isOk()).andReturn());
        assertEquals(1, availableAgain.size());
        assertEquals(slot.get("id").asLong(), availableAgain.get(0).get("id").asLong());
        JsonNode temporaryBooking = body(mvc.perform(post("/api/appointments").header("Authorization", bearer(otherPatient))
                .contentType(MediaType.APPLICATION_JSON).content(booking)).andExpect(status().isOk()).andReturn());
        mvc.perform(patch("/api/appointments/{id}/status?status=CANCELLED", temporaryBooking.get("id").asLong())
                .header("Authorization", bearer(otherPatient))).andExpect(status().isOk());
        appointment = body(mvc.perform(post("/api/appointments").header("Authorization", bearer(patient))
                .contentType(MediaType.APPLICATION_JSON).content(booking)).andExpect(status().isOk()).andReturn());
        mvc.perform(get("/api/admin/dashboard").header("Authorization", bearer(patient))).andExpect(status().isForbidden());

        long appointmentId = appointment.get("id").asLong();
        mvc.perform(post("/api/records").header("Authorization", bearer(doctor)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"appointmentId\":" + appointmentId + ",\"diagnosis\":\"Too soon\",\"prescription\":\"None\"}"))
                .andExpect(status().isConflict());
        mvc.perform(post("/api/invoices").header("Authorization", bearer(admin)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"appointmentId\":" + appointmentId + ",\"amount\":125.50,\"description\":\"Too soon\"}"))
                .andExpect(status().isConflict());
        mvc.perform(patch("/api/appointments/{id}/status?status=CONFIRMED", appointmentId)
                .header("Authorization", bearer(doctor))).andExpect(status().isOk());
        assertRejectedTransition(appointmentId, AppointmentStatus.BOOKED, admin,
                AppointmentStatus.CONFIRMED, slot.get("id").asLong());
        assertEquals(AppointmentStatus.CONFIRMED, appointmentRepository.findById(appointmentId).orElseThrow().status);
        mvc.perform(patch("/api/appointments/{id}/status?status=COMPLETED", appointmentId)
                .header("Authorization", bearer(patient))).andExpect(status().isForbidden());
        mvc.perform(patch("/api/appointments/{id}/status?status=COMPLETED", appointmentId)
                .header("Authorization", bearer(doctor))).andExpect(status().isOk());
        assertRejectedTransition(appointmentId, AppointmentStatus.BOOKED, admin,
                AppointmentStatus.COMPLETED, slot.get("id").asLong());
        assertRejectedTransition(appointmentId, AppointmentStatus.CANCELLED, admin,
                AppointmentStatus.COMPLETED, slot.get("id").asLong());
        assertRejectedTransition(appointmentId, AppointmentStatus.CONFIRMED, admin,
                AppointmentStatus.COMPLETED, slot.get("id").asLong());
        mvc.perform(patch("/api/appointments/{id}/status?status=COMPLETED", appointmentId)
                .header("Authorization", bearer(doctor))).andExpect(status().isOk());
        assertEquals(AppointmentStatus.COMPLETED, appointmentRepository.findById(appointmentId).orElseThrow().status);
        JsonNode record = body(mvc.perform(post("/api/records").header("Authorization", bearer(doctor))
                .contentType(MediaType.APPLICATION_JSON).content("{\"appointmentId\":" + appointmentId +
                        ",\"diagnosis\":\"Initial\",\"prescription\":\"Rest\",\"notes\":\"First visit\"}"))
                .andExpect(status().isOk()).andReturn());
        long recordId = record.get("id").asLong();
        mvc.perform(get("/api/records/{id}/audit", recordId).header("Authorization", bearer(otherPatient)))
                .andExpect(status().isForbidden());
        mvc.perform(put("/api/records/{id}", recordId).header("Authorization", bearer(doctor))
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(java.util.Map.of("diagnosis", "Updated", "prescription", "Medication", "notes", "Follow-up")))).andExpect(status().isOk());
        assertEquals(1, body(mvc.perform(get("/api/records/{id}/audit", recordId).header("Authorization", bearer(doctor)))
                .andExpect(status().isOk()).andReturn()).size());
        assertEquals(0, body(mvc.perform(get("/api/records").header("Authorization", bearer(otherPatient)))
                .andExpect(status().isOk()).andReturn()).size());
        assertEquals(1, body(mvc.perform(get("/api/records").header("Authorization", bearer(patient)))
                .andExpect(status().isOk()).andReturn()).size());

        String invoice = "{\"appointmentId\":" + appointmentId + ",\"amount\":125.50,\"description\":\"Consultation\"}";
        mvc.perform(post("/api/invoices").header("Authorization", bearer(admin)).contentType(MediaType.APPLICATION_JSON)
                .content(invoice)).andExpect(status().isOk());
        mvc.perform(post("/api/invoices").header("Authorization", bearer(admin)).contentType(MediaType.APPLICATION_JSON)
                .content(invoice)).andExpect(status().isConflict());
        assertEquals(1, body(mvc.perform(get("/api/invoices").header("Authorization", bearer(patient)))
                .andExpect(status().isOk()).andReturn()).size());
        assertEquals(0, body(mvc.perform(get("/api/invoices").header("Authorization", bearer(otherPatient)))
                .andExpect(status().isOk()).andReturn()).size());
        assertEquals(1, body(mvc.perform(get("/api/invoices").header("Authorization", bearer(admin)))
                .andExpect(status().isOk()).andReturn()).size());
    }

    @Test
    @Transactional
    void isolatedAppointmentLifecycle() throws Exception {
        String admin = login("admin@example.test", "Integration-Only-Admin-2026!");
        String patient = register("lifecycle-patient@example.test", "PATIENT", "PatientPass9!", "Lifecycle Patient");
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(java.util.Map.of("name", "Lifecycle Doctor", "email", "lifecycle-doctor@example.test",
                        "password", "DoctorPass9!", "role", "DOCTOR", "specialization", "General",
                        "department", "General", "licenseNumber", "LIFECYCLE-001"))))
                .andExpect(status().isOk());
        JsonNode pending = body(mvc.perform(get("/api/admin/doctors/pending").header("Authorization", bearer(admin)))
                .andExpect(status().isOk()).andReturn());
        long doctorId = -1;
        for (JsonNode application : pending) {
            if (application.path("email").asText().equals("lifecycle-doctor@example.test")) doctorId = application.path("id").asLong();
        }
        assertTrue(doctorId > 0);
        mvc.perform(patch("/api/admin/doctors/{id}/approval", doctorId).header("Authorization", bearer(admin))
                .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"APPROVED\"}"))
                .andExpect(status().isOk());
        String doctor = login("lifecycle-doctor@example.test", "DoctorPass9!");
        String patientLogin = login("lifecycle-patient@example.test", "PatientPass9!");
        assertFalse(patientLogin.isBlank());
        LocalDateTime start = LocalDateTime.now().plusDays(10).withSecond(0).withNano(0);
        JsonNode slot = body(mvc.perform(post("/api/doctors/me/availability").header("Authorization", bearer(doctor))
                .contentType(MediaType.APPLICATION_JSON).content(slotTimes(start, start.plusMinutes(30))))
                .andExpect(status().isOk()).andReturn());
        JsonNode doctors = body(mvc.perform(get("/api/doctors").header("Authorization", bearer(patient)))
                .andExpect(status().isOk()).andReturn());
        boolean listed = false;
        for (JsonNode item : doctors) if (item.path("id").asLong() == doctorId) listed = true;
        assertTrue(listed);
        assertEquals(slot.path("id").asLong(), body(mvc.perform(get("/api/doctors/{id}/availability", doctorId)
                .header("Authorization", bearer(patient))).andExpect(status().isOk()).andReturn()).get(0).path("id").asLong());
        String booking = json.writeValueAsString(java.util.Map.of("doctorId", doctorId, "availabilitySlotId", slot.path("id").asLong(),
                "appointmentTime", start.toString(), "reason", "Synthetic visit"));
        JsonNode first = body(mvc.perform(post("/api/appointments").header("Authorization", bearer(patient))
                .contentType(MediaType.APPLICATION_JSON).content(booking)).andExpect(status().isOk()).andReturn());
        mvc.perform(post("/api/appointments").header("Authorization", bearer(patient))
                .contentType(MediaType.APPLICATION_JSON).content(booking)).andExpect(status().isConflict());
        mvc.perform(patch("/api/appointments/{id}/status?status=CANCELLED", first.path("id").asLong())
                .header("Authorization", bearer(patient))).andExpect(status().isOk());
        assertEquals(1, body(mvc.perform(get("/api/doctors/{id}/availability", doctorId)
                .header("Authorization", bearer(patient))).andExpect(status().isOk()).andReturn()).size());
        long appointmentId = body(mvc.perform(post("/api/appointments").header("Authorization", bearer(patient))
                .contentType(MediaType.APPLICATION_JSON).content(booking)).andExpect(status().isOk()).andReturn()).path("id").asLong();
        mvc.perform(patch("/api/appointments/{id}/status?status=CONFIRMED", appointmentId)
                .header("Authorization", bearer(doctor))).andExpect(status().isOk());
        mvc.perform(patch("/api/appointments/{id}/status?status=COMPLETED", appointmentId)
                .header("Authorization", bearer(doctor))).andExpect(status().isOk());
        mvc.perform(post("/api/records").header("Authorization", bearer(doctor)).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(java.util.Map.of("appointmentId", appointmentId, "diagnosis", "Synthetic diagnosis",
                        "prescription", "Synthetic prescription")))).andExpect(status().isOk());
        JsonNode invoice = body(mvc.perform(post("/api/invoices").header("Authorization", bearer(admin)).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(java.util.Map.of("appointmentId", appointmentId, "amount", 100,
                        "description", "Synthetic invoice")))).andExpect(status().isOk()).andReturn());
        assertEquals(1, body(mvc.perform(get("/api/records").header("Authorization", bearer(patient)))
                .andExpect(status().isOk()).andReturn()).size());
        assertEquals(1, body(mvc.perform(get("/api/invoices").header("Authorization", bearer(patient)))
                .andExpect(status().isOk()).andReturn()).size());
        assertFalse(invoice.path("paid").asBoolean());
        mvc.perform(patch("/api/invoices/{id}/mark-paid", invoice.path("id").asLong())
                .header("Authorization", bearer(patient))).andExpect(status().isForbidden());
        mvc.perform(patch("/api/invoices/{id}/mark-paid", invoice.path("id").asLong())
                .header("Authorization", bearer(doctor))).andExpect(status().isForbidden());
        JsonNode paid = body(mvc.perform(patch("/api/invoices/{id}/mark-paid", invoice.path("id").asLong())
                .header("Authorization", bearer(admin))).andExpect(status().isOk()).andReturn());
        assertTrue(paid.path("paid").asBoolean());
        mvc.perform(patch("/api/invoices/{id}/mark-paid", invoice.path("id").asLong())
                .header("Authorization", bearer(admin))).andExpect(status().isConflict());
        assertTrue(body(mvc.perform(get("/api/invoices").header("Authorization", bearer(patient)))
                .andExpect(status().isOk()).andReturn()).get(0).path("paid").asBoolean());
    }

    @Test
    @Transactional
    void availabilityRejectsInvalidTimesAndOverlapsWithClearMessages() throws Exception {
        String admin = login("admin@example.test", "Integration-Only-Admin-2026!");
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(java.util.Map.of("name", "Availability Doctor", "email", "availability-doctor@example.test",
                        "password", "DoctorPass9!", "role", "DOCTOR", "specialization", "General",
                        "department", "General", "licenseNumber", "AVAILABILITY-001"))))
                .andExpect(status().isOk());
        JsonNode pending = body(mvc.perform(get("/api/admin/doctors/pending").header("Authorization", bearer(admin)))
                .andExpect(status().isOk()).andReturn());
        long doctorId = -1;
        for (JsonNode application : pending) {
            if (application.path("email").asText().equals("availability-doctor@example.test")) doctorId = application.path("id").asLong();
        }
        assertTrue(doctorId > 0);
        mvc.perform(patch("/api/admin/doctors/{id}/approval", doctorId).header("Authorization", bearer(admin))
                .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"APPROVED\"}"))
                .andExpect(status().isOk());
        String doctor = login("availability-doctor@example.test", "DoctorPass9!");
        LocalDateTime start = LocalDateTime.now().plusDays(7).withSecond(0).withNano(0);
        String[][] invalid = {
                {"{}", "Start and end times are required."},
                {json.writeValueAsString(java.util.Map.of("startTime", start.toString())), "Start and end times are required."},
                {json.writeValueAsString(java.util.Map.of("startTime", "not-a-date", "endTime", start.toString())), "Enter valid start and end date and time values."},
                {slotTimes(start.minusDays(10), start.minusDays(10).plusMinutes(30)), "Start time must be in the future."},
                {slotTimes(start, start), "End time must be after start time."},
                {slotTimes(start, start.minusMinutes(1)), "End time must be after start time."}
        };
        for (String[] example : invalid) {
            JsonNode response = body(mvc.perform(post("/api/doctors/me/availability").header("Authorization", bearer(doctor))
                    .contentType(MediaType.APPLICATION_JSON).content(example[0])).andExpect(status().isBadRequest()).andReturn());
            assertEquals(example[1], response.path("message").asText());
        }
        JsonNode slot = body(mvc.perform(post("/api/doctors/me/availability").header("Authorization", bearer(doctor))
                .contentType(MediaType.APPLICATION_JSON).content(slotTimes(start, start.plusMinutes(30))))
                .andExpect(status().isOk()).andReturn());
        JsonNode overlap = body(mvc.perform(post("/api/doctors/me/availability").header("Authorization", bearer(doctor))
                .contentType(MediaType.APPLICATION_JSON).content(slotTimes(start.plusMinutes(10), start.plusMinutes(40))))
                .andExpect(status().isConflict()).andReturn());
        assertEquals("This time overlaps an existing availability slot.", overlap.path("message").asText());
        JsonNode update = body(mvc.perform(put("/api/doctors/me/availability/{id}", slot.path("id").asLong())
                .header("Authorization", bearer(doctor)).contentType(MediaType.APPLICATION_JSON).content(slotTimes(start, start)))
                .andExpect(status().isBadRequest()).andReturn());
        assertEquals("End time must be after start time.", update.path("message").asText());
    }

    private String slotTimes(LocalDateTime start, LocalDateTime end) throws Exception {
        return json.writeValueAsString(java.util.Map.of("startTime", start.toString(), "endTime", end.toString()));
    }

    @Test
    @Transactional
    void bookedAppointmentCanBeCompletedDirectlyAndInvoiced() throws Exception {
        String patient = register("direct-patient@example.test", "PATIENT", "PatientPass9!", "Direct Patient");
        String admin = login("admin@example.test", "Integration-Only-Admin-2026!");
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(java.util.Map.of("name", "Direct Doctor", "email", "direct-doctor@example.test",
                        "password", "DoctorPass9!", "role", "DOCTOR", "specialization", "General",
                        "department", "General", "licenseNumber", "DIRECT-001"))))
                .andExpect(status().isOk());
        JsonNode pending = body(mvc.perform(get("/api/admin/doctors/pending").header("Authorization", bearer(admin)))
                .andExpect(status().isOk()).andReturn());
        long doctorId = -1;
        for (JsonNode application : pending) {
            if (application.path("email").asText().equals("direct-doctor@example.test")) doctorId = application.path("id").asLong();
        }
        assertTrue(doctorId > 0);
        mvc.perform(patch("/api/admin/doctors/{id}/approval", doctorId).header("Authorization", bearer(admin))
                .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"APPROVED\"}"))
                .andExpect(status().isOk());
        String doctor = login("direct-doctor@example.test", "DoctorPass9!");
        LocalDateTime start = LocalDateTime.now().plusDays(5).withSecond(0).withNano(0);
        JsonNode slot = body(mvc.perform(post("/api/doctors/me/availability").header("Authorization", bearer(doctor))
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(java.util.Map.of(
                        "startTime", start.toString(), "endTime", start.plusMinutes(30).toString()))))
                .andExpect(status().isOk()).andReturn());
        JsonNode appointment = body(mvc.perform(post("/api/appointments").header("Authorization", bearer(patient))
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(java.util.Map.of(
                        "doctorId", doctorId, "availabilitySlotId", slot.path("id").asLong(),
                        "appointmentTime", start.toString(), "reason", "Checkup"))))
                .andExpect(status().isOk()).andReturn());
        long appointmentId = appointment.path("id").asLong();
        mvc.perform(patch("/api/appointments/{id}/status?status=COMPLETED", appointmentId)
                .header("Authorization", bearer(doctor))).andExpect(status().isOk());
        Appointment completed = appointmentRepository.findById(appointmentId).orElseThrow();
        assertEquals(AppointmentStatus.COMPLETED, completed.status);
        assertEquals(slot.path("id").asLong(), completed.availabilitySlot.id);
        mvc.perform(post("/api/invoices").header("Authorization", bearer(admin)).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(java.util.Map.of("appointmentId", appointmentId,
                        "amount", 100, "description", "Consultation")))).andExpect(status().isOk());
    }

    private void assertRejectedTransition(long id, AppointmentStatus requested, String token,
                                          AppointmentStatus expected, Long slotId) throws Exception {
        mvc.perform(patch("/api/appointments/{id}/status", id).param("status", requested.name())
                .header("Authorization", bearer(token))).andExpect(status().isConflict());
        Appointment stored = appointmentRepository.findById(id).orElseThrow();
        assertEquals(expected, stored.status);
        assertEquals(slotId, stored.availabilitySlot == null ? null : stored.availabilitySlot.id);
    }

    private String register(String email, String role, String password, String name) throws Exception {
        MvcResult result = mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content(registerBody(name, email, password, role))).andExpect(status().isOk()).andReturn();
        return json.readTree(result.getResponse().getContentAsString()).path("token").asText();
    }
    private String registerBody(String name, String email, String password, String role) {
        return "{\"name\":\"" + name + "\",\"email\":\"" + email + "\",\"password\":\"" + password + "\",\"role\":\"" + role + "\"}";
    }
    private String login(String email, String password) throws Exception {
        MvcResult result = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(loginBody(email, password))).andExpect(status().isOk()).andReturn();
        return json.readTree(result.getResponse().getContentAsString()).path("token").asText();
    }
    private String loginBody(String email, String password) { return "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"; }
    private String bearer(String token) { return "Bearer " + token; }
    private JsonNode body(MvcResult result) throws Exception { return json.readTree(result.getResponse().getContentAsString()); }
}
