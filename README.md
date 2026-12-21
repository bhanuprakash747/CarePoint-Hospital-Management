# CarePoint – Hospital Management & Appointment Booking

CarePoint is a hospital management and appointment booking application with a React frontend, Spring Boot REST API, and MySQL database.

## Architecture

- **Frontend** — React 18, Vite, JavaScript and Bootstrap 5. The development server runs on port 5173.
- **Backend** — Java 21, Spring Boot 3.4.5, Spring Data JPA and Hibernate. The API runs on port 8080.
- **Database** — MySQL 8, using the `hospital_db` schema for local development.
- **Communication** — The frontend calls `/api` endpoints. Vite proxies these requests to the backend during development.

## Features

### Patient
- Register and sign in.
- Search approved doctors and view available slots.
- Book, view and cancel appointments.
- View personal medical records and invoices.

### Doctor
- Submit a registration application for administrator approval.
- After approval, manage availability and assigned appointments.
- Create and update medical records for completed appointments.

### Administrator
- View dashboard counts, users, appointments, records and invoices.
- Approve or reject doctor applications.
- Add approved doctors and issue invoices for completed appointments.
- Record receipt of offline payments by marking pending invoices as paid.

## Project layout

```text
frontend/
  src/                 React application, styles and tests
  package.json         Frontend scripts and dependencies
  vite.config.js       Development server and API proxy
src/main/java/         Spring Boot controllers, models and repositories
src/main/resources/    Application configuration and SQL references
src/test/java/         Backend tests
pom.xml                Maven project
Dockerfile             Backend container build
docker-compose.yml     Optional isolated container setup
```

## Prerequisites

- Windows PowerShell 7 for the commands below
- JDK 21 and Maven 3.9 or later
- Node.js 22.13 or later in the 22.x release line, with npm
- MySQL Server 8 and an application account for `hospital_db`

Check local installations with `java -version`, `mvn -version`, `node --version` and `npm --version`.

## Safe startup against an existing schema

The `safe-startup` profile validates Hibernate mappings and checks the generated appointment column and unique index. It disables SQL initialization, Flyway and Liquibase, and skips the appointment migration, doctor backfill and administrator bootstrap runners. Missing schema elements fail startup. It does not provision or repair a database. Normal startup retains the existing update and runner behavior.

Use an already provisioned schema and the existing private backend environment variables. In PowerShell, from the project root, run

```powershell
mvn spring-boot:run "-Dspring-boot.run.profiles=safe-startup"
```

Then check the health endpoint from a second terminal

```powershell
(Invoke-WebRequest http://localhost:8080/api/health -UseBasicParsing).StatusCode
```

If validation fails, review the schema separately before authorizing any migration. Do not switch to ordinary startup to bypass the failure. The profile controls startup operations. Normal application requests can still write data.

## Windows development setup

1. Open PowerShell in the project root.

   ```powershell
   Set-Location "C:\Users\<your-user>\Documents\New project"
   ```

2. Ensure the local MySQL service and `hospital_db` are available. Use an application account scoped to that database. Hibernate is configured to update the schema at startup. Review the schema and back up existing data before starting against an existing database. The SQL files under `src/main/resources/db` are references and should not be rerun blindly.

3. Supply the following environment variables to the backend process through your local environment management method. Keep values private and out of source files and shell history.

   | Variable | Purpose |
   |---|---|
   | `DB_URL` | JDBC URL for the intended MySQL database |
   | `DB_USER` | MySQL application account |
   | `DB_PASSWORD` | Application account password |
   | `JWT_SECRET` | Backend signing secret |

   The local configuration has defaults for the database URL and user. The password and signing secret must be supplied privately. Optional first-administrator setup uses `ADMIN_BOOTSTRAP_EMAIL` and `ADMIN_BOOTSTRAP_PASSWORD` when no administrator exists. Keep these values private and remove the bootstrap variables from the process environment after initial setup.

4. Start the backend from the project root in the environment containing those variables.

   ```powershell
   mvn spring-boot:run
   ```

   Check [backend health](http://localhost:8080/api/health).

5. In a second PowerShell window, start the frontend from the project root.

   ```powershell
   Set-Location frontend
   npm ci
   npm run dev
   ```

   Open [CarePoint](http://localhost:5173/). Keep both processes running while using the application.

## Optional Docker Compose

The Compose setup uses a separate MySQL container and volume, published on host port 3307. It requires private values for `DB_PASSWORD`, `MYSQL_ROOT_PASSWORD` and `JWT_SECRET` in the Compose environment. It does not use the Windows MySQL service on port 3306. Review the Compose configuration before running it against any existing volume.

## API routes

All paths are relative to the backend base URL. Application routes use JSON where a request body is required.

| Area | Method and path |
|---|---|
| Health | `GET /api/health` |
| Accounts | `POST /api/auth/register`, `POST /api/auth/login`, `GET /api/auth/me` |
| Doctors | `GET /api/doctors`, `GET /api/departments`, `GET /api/doctors/{doctorId}/availability` |
| Doctor availability | `GET`, `POST /api/doctors/me/availability`; `PUT`, `DELETE /api/doctors/me/availability/{slotId}` |
| Appointments | `GET`, `POST /api/appointments`; `PATCH /api/appointments/{id}/status` |
| Medical records | `GET`, `POST /api/records`; `PUT /api/records/{id}`; `GET /api/records/{id}/audit` |
| Invoices | `GET`, `POST /api/invoices`; `PATCH /api/invoices/{id}/mark-paid` |
| Administration | `GET /api/admin/dashboard`, `GET /api/admin/users`, `GET /api/admin/doctors/pending`, `PATCH /api/admin/doctors/{id}/approval`, `POST /api/admin/doctors` |

## Tests and builds

### Appointment transitions

Appointment status updates lock the appointment row while checking the transition. BOOKED can move to CONFIRMED, COMPLETED or CANCELLED. CONFIRMED can move to COMPLETED or CANCELLED. COMPLETED and CANCELLED are terminal. Repeating the current status returns the existing appointment, subject to the usual role restrictions. Cancellation releases the slot association. The backend workflow tests cover rejected transitions, repeated cancellation and direct completion followed by invoicing.

### Migration testing

The versioned SQL files in `src/main/resources/db/migration` describe the core schema, active appointment uniqueness and doctor approval backfill. Flyway dependencies are **test-scoped**. Normal application startup does not run Flyway and the development datasource and Hibernate settings remain unchanged.

The MySQL integration tests use the separate `carepoint_migration_test` schema and the `migration-test` profile. The fresh-schema and V2-resume tests write migrations and synthetic fixtures and require explicit opt-in. They are not part of ordinary `mvn test`. Do not run them against an existing migrated schema without reviewing their prerequisites. The V3 verification test checks the existing schema and current data read-only. Its private test-account password is supplied through `CAREPOINT_MIGRATION_TEST_PASSWORD` in the test process environment.

To verify an already migrated V3 test database, use PowerShell from the project root.

```powershell
mvn "-Dtest=CarePointMySqlMigrationVerificationIT" "-Dcarepoint.mysql.verify=true" test
```

The verification test validates Flyway history and Hibernate mappings and checks schema and data invariants. Matching cancelled and active rows provide evidence of rebooking. Read-only inspection cannot establish historical fixture preservation or prove that a duplicate insert was rejected.

From the project root, run backend tests and package the application.

```powershell
mvn test
mvn package
```

Backend tests use H2 for isolated test data. The persistence test uses a temporary file-backed H2 database across two application contexts.

Run frontend tests and the production build from `frontend`.

```powershell
Set-Location frontend
npm ci
npm test
npm run build
```

### Latest regression results

- Ordinary Maven suite: 14 passed, 0 failures, 0 errors, 0 skipped (H2 and isolated unit tests).
- Frontend Vitest suite: 23 passed. The Vite production build succeeded.
- The reported MySQL 8.0.46 V3 verification passed: 1 test, 0 failures, 0 errors, 0 skipped. Flyway validation and Hibernate initialization succeeded.
- A complete fresh-schema migration run and historical fixture preservation remain unverified. The read-only V3 verification does not replace those behavioral tests.

## Current limitations

- Administrators can confirm receipt of an offline payment from Billing. The action updates the invoice's paid status, and patients see the updated status after refreshing. Billing totals show billed, paid and outstanding amounts. CarePoint does not transfer money or verify receipt with a bank.
- Invoices are billing records entered by an administrator. **Payment processing and a payment gateway are not implemented.**
- Doctor approval is required before doctors can manage appointments and records.
- The Vite development server is intended for local development. Production hosting requires a deployment configuration.

## Application Screenshots

The patient and doctor screenshots were captured from an isolated H2-backed CarePoint instance using synthetic accounts and records. The administrator gallery below retains the existing project screenshots.

### Sign in

![CarePoint sign in](docs/screenshots/login.png)

### Patient workspace

![Patient overview](docs/screenshots/patient-dashboard.png)

Overview and quick actions.

![Patient doctor search and booking](docs/screenshots/patient-find-doctors.png)

Search approved doctors and select a time for booking.

![Patient appointments](docs/screenshots/patient-appointments.png)

Review appointment history and available actions.

![Patient medical records](docs/screenshots/patient-medical-records.png)

View visit records and prescriptions.

![Patient invoices](docs/screenshots/patient-invoices.png)

View invoice amounts and offline payment status.

### Doctor workspace

![Doctor overview](docs/screenshots/doctor-dashboard.png)

Review assigned visits and workspace activity.

![Doctor appointments](docs/screenshots/doctor-appointments.png)

Manage assigned appointment statuses.

![Doctor availability](docs/screenshots/doctor-availability.png)

Create and manage available time slots.

![Doctor medical records](docs/screenshots/doctor-medical-records.png)

Create and update visit records.

### Administrator workspace

### Admin Overview

![CarePoint admin overview](docs/screenshots/admin-overview.png)

The overview brings dashboard statistics and quick actions together.

### Doctor Applications

![CarePoint doctor applications](docs/screenshots/doctor-applications.png)

Review pending doctor applications and their approval options.

### Doctors & Patients

![CarePoint doctors and patients](docs/screenshots/doctors-patients.png)

Browse the users listed in the administrator workspace.

### Appointments

![CarePoint admin appointments](docs/screenshots/admin-appointments.png)

View appointment details and status in the admin workspace.

### Medical Records

![CarePoint admin medical records](docs/screenshots/admin-medical-records.png)

Review medical records and prescriptions in the records view.

### Billing

![CarePoint admin billing](docs/screenshots/admin-billing.png)

View invoice records in the billing section.

## GitHub preparation

Review the files to be committed before the first push. Local environment files, configuration backups, logs, build output, installed dependencies and temporary recovery scripts should stay outside the repository. Keep dependency lockfiles and source SQL references in version control after reviewing them for private data. Never upload local credentials or database exports.
