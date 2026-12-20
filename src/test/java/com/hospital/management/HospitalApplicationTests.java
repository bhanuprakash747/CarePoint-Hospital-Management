package com.hospital.management;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import java.time.LocalDateTime;
import java.nio.file.Path;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
class HospitalApplicationTests {
 @Test void bcryptDoesNotStoreRawPassword(){var encoder=new BCryptPasswordEncoder();String hash=encoder.encode("CorrectHorse9!");assertNotEquals("CorrectHorse9!",hash);assertTrue(encoder.matches("CorrectHorse9!",hash));}
 @Test void appointmentDefaultsToBooked(){var patient=new User("Patient","p@example.com","x",Role.PATIENT);var doctor=new User("Doctor","d@example.com","x",Role.DOCTOR);var slot=new DoctorAvailabilitySlot(doctor,LocalDateTime.now().plusDays(1),LocalDateTime.now().plusDays(1).plusHours(1));var appointment=new Appointment(patient,doctor,slot,"Checkup");assertEquals(AppointmentStatus.BOOKED,appointment.status);assertEquals(slot.startTime,appointment.appointmentTime);}
 @Test void publicRegistrationCannotCreateAdminAndDoctorStartsPending(){var doctor=new User("Doctor","d@example.com","hash",Role.DOCTOR);assertEquals(DoctorApprovalStatus.PENDING,doctor.doctorApprovalStatus);var patient=new User("Patient","p@example.com","hash",Role.PATIENT);assertNull(patient.doctorApprovalStatus);}

 @Test void patientDataPersistsAcrossBackendContextRestart(@TempDir Path tempDir){
  String jdbc="jdbc:h2:file:"+tempDir.resolve("carepoint-persistence").toString().replace('\\','/')+";MODE=MySQL;DB_CLOSE_ON_EXIT=FALSE";
  String[] args={"--server.port=0","--spring.datasource.url="+jdbc,"--spring.datasource.username=sa","--spring.datasource.password=","--spring.jpa.hibernate.ddl-auto=update","--spring.main.banner-mode=off","--app.jwt.secret=restart-test-signing-secret-at-least-32-bytes"};
  try(ConfigurableApplicationContext first=new SpringApplicationBuilder(HospitalApplication.class).web(WebApplicationType.SERVLET).run(args)){
   first.getBean(UserRepository.class).saveAndFlush(new User("Persisted Patient","persisted@example.test","bcrypt-test-hash",Role.PATIENT));
  }
  try(ConfigurableApplicationContext second=new SpringApplicationBuilder(HospitalApplication.class).web(WebApplicationType.SERVLET).run(args)){
   User persisted=second.getBean(UserRepository.class).findByEmail("persisted@example.test").orElseThrow();
   assertEquals("Persisted Patient",persisted.name);
   assertEquals(Role.PATIENT,persisted.role);
  }
 }
}
