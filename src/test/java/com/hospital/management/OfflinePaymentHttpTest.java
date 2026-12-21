package com.hospital.management;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.*;

import java.time.LocalDateTime;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:payment-http-test;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.sql.init.mode=never",
        "spring.flyway.enabled=false", "app.jwt.secret=http-test-only-signing-key-at-least-thirty-two-bytes",
        "ADMIN_BOOTSTRAP_EMAIL=http-admin@example.test", "ADMIN_BOOTSTRAP_PASSWORD=HttpTestAdminOnly2026!"
})
class OfflinePaymentHttpTest {
    @Autowired TestRestTemplate client;

    @BeforeEach void usePatchCapableHttpClient() {
        client.getRestTemplate().setRequestFactory(new org.springframework.http.client.JdkClientHttpRequestFactory());
    }

    private ResponseEntity<JsonNode> request(HttpMethod method, String path, String token, Object body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) headers.setBearerAuth(token);
        return client.exchange(path, method, new HttpEntity<>(body, headers), JsonNode.class);
    }

    private JsonNode ok(HttpMethod method, String path, String token, Object body) {
        var response = request(method, path, token, body);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        return response.getBody();
    }

    private String login(String email, String password) {
        return ok(HttpMethod.POST, "/api/auth/login", null, Map.of("email", email, "password", password)).path("token").asText();
    }

    @Test void offlinePaymentThroughRealHttp() {
        String admin = login("http-admin@example.test", "HttpTestAdminOnly2026!");
        String patient = ok(HttpMethod.POST, "/api/auth/register", null, Map.of("name", "HTTP Patient", "email", "http-patient@example.test",
                "password", "PatientPass9!", "role", "PATIENT")).path("token").asText();
        ok(HttpMethod.POST, "/api/auth/register", null, Map.of("name", "HTTP Doctor", "email", "http-doctor@example.test",
                "password", "DoctorPass9!", "role", "DOCTOR", "specialization", "General", "department", "General", "licenseNumber", "HTTP-001"));
        long doctorId = ok(HttpMethod.GET, "/api/admin/doctors/pending", admin, null).get(0).path("id").asLong();
        ok(HttpMethod.PATCH, "/api/admin/doctors/" + doctorId + "/approval", admin, Map.of("status", "APPROVED"));
        String doctor = login("http-doctor@example.test", "DoctorPass9!");
        LocalDateTime start = LocalDateTime.now().plusDays(4).withSecond(0).withNano(0);
        long slot = ok(HttpMethod.POST, "/api/doctors/me/availability", doctor,
                Map.of("startTime", start.toString(), "endTime", start.plusMinutes(30).toString())).path("id").asLong();
        assertEquals(slot, ok(HttpMethod.GET, "/api/doctors/" + doctorId + "/availability", patient, null).get(0).path("id").asLong());
        var booking = Map.of("doctorId", doctorId, "availabilitySlotId", slot, "appointmentTime", start.toString(), "reason", "Synthetic visit");
        long appointment = ok(HttpMethod.POST, "/api/appointments", patient, booking).path("id").asLong();
        assertEquals(HttpStatus.CONFLICT, request(HttpMethod.POST, "/api/appointments", patient, booking).getStatusCode());
        ok(HttpMethod.PATCH, "/api/appointments/" + appointment + "/status?status=COMPLETED", doctor, null);
        long invoice = ok(HttpMethod.POST, "/api/invoices", admin,
                Map.of("appointmentId", appointment, "amount", 125.50, "description", "Synthetic invoice")).path("id").asLong();
        assertFalse(ok(HttpMethod.GET, "/api/invoices", patient, null).get(0).path("paid").asBoolean());
        String endpoint = "/api/invoices/" + invoice + "/mark-paid";
        assertEquals(HttpStatus.FORBIDDEN, request(HttpMethod.PATCH, endpoint, patient, null).getStatusCode());
        assertTrue(ok(HttpMethod.PATCH, endpoint, admin, null).path("paid").asBoolean());
        assertEquals(HttpStatus.CONFLICT, request(HttpMethod.PATCH, endpoint, admin, null).getStatusCode());
        assertTrue(ok(HttpMethod.GET, "/api/invoices", patient, null).get(0).path("paid").asBoolean());
    }
}
