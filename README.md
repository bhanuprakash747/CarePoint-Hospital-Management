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
| Invoices | `GET`, `POST /api/invoices` |
| Administration | `GET /api/admin/dashboard`, `GET /api/admin/users`, `GET /api/admin/doctors/pending`, `PATCH /api/admin/doctors/{id}/approval`, `POST /api/admin/doctors` |

## Tests and builds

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

## Current limitations

- Invoices are billing records entered by an administrator. **Payment processing and a payment gateway are not implemented.**
- Doctor approval is required before doctors can manage appointments and records.
- The Vite development server is intended for local development. Production hosting requires a deployment configuration.

## Application Screenshots

The gallery shows the CarePoint administrator workspace.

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
