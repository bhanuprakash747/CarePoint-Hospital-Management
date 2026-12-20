import React from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { App, Auth, BookingForm } from './main.jsx';

function jsonResponse(body, status = 200) {
  return { ok: status < 400, status, json: async () => body };
}

beforeEach(() => { localStorage.clear(); });
afterEach(() => { cleanup(); vi.restoreAllMocks(); });

describe('CarePoint frontend workflows', () => {
  it('shows doctor search results without an unrelated invoice table', async () => {
    const user = userEvent.setup();
    localStorage.setItem('user', JSON.stringify({ id: 4, name: 'Patient One', role: 'PATIENT' }));
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (url) =>
      jsonResponse(url === '/api/doctors' ? [{ id: 3, name: 'Doctor One', specialization: 'General' }] : []));
    render(<App />);
    await user.click(screen.getByRole('button', { name: /Find Doctors/ }));
    expect(await screen.findByText('Dr. Doctor One')).toBeTruthy();
    expect(screen.queryByRole('columnheader', { name: 'Invoice' })).toBeNull();
  });

  it('shows pending applications without an unrelated invoice table', async () => {
    const user = userEvent.setup();
    localStorage.setItem('user', JSON.stringify({ id: 1, name: 'Admin User', role: 'ADMIN' }));
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (url) =>
      jsonResponse(url === '/api/admin/doctors/pending' ? [{ id: 3, name: 'Doctor One', email: 'doctor@example.test' }] : url === '/api/admin/dashboard' ? {} : []));
    render(<App />);
    await user.click(screen.getByRole('button', { name: /Doctor Applications/ }));
    expect(await screen.findByText('Doctor One')).toBeTruthy();
    expect(screen.queryByRole('columnheader', { name: 'Invoice' })).toBeNull();
  });

  it('registers a patient and stores the returned session', async () => {
    const user = userEvent.setup();
    const fetchMock = vi.spyOn(globalThis, 'fetch').mockResolvedValue(jsonResponse({
      token: 'patient-jwt', id: 4, name: 'A Patient', email: 'patient@example.test', role: 'PATIENT',
    }));
    const onLogin = vi.fn();
    render(<Auth onLogin={onLogin} />);
    await user.click(screen.getByRole('button', { name: 'Create account' }));
    await user.type(screen.getByPlaceholderText('Full name'), 'A Patient');
    await user.type(screen.getByPlaceholderText('Email address'), 'patient@example.test');
    await user.type(screen.getByPlaceholderText(/Password/), 'PatientPass9!');
    await user.click(screen.getByRole('button', { name: 'Create account' }));
    await waitFor(() => expect(fetchMock).toHaveBeenCalledWith('/api/auth/register', expect.objectContaining({ method: 'POST' })));
    expect(onLogin).toHaveBeenCalledWith(expect.objectContaining({ role: 'PATIENT' }));
    expect(localStorage.getItem('token')).toBe('patient-jwt');
  });

  it('logs in and shows only patient navigation', async () => {
    const user = userEvent.setup();
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (url) => {
      if (url === '/api/auth/login') return jsonResponse({ token: 'jwt', id: 2, name: 'Pat Patient', role: 'PATIENT' });
      if (url === '/api/appointments' || url === '/api/records' || url === '/api/invoices' || url === '/api/doctors') return jsonResponse([]);
      return jsonResponse({});
    });
    render(<App />);
    await user.type(screen.getByPlaceholderText('Email address'), 'pat@example.test');
    await user.type(screen.getByPlaceholderText(/Password/), 'PatientPass9!');
    await user.click(screen.getByRole('button', { name: 'Sign in' }));
    expect(await screen.findByRole('heading', { name: /Good .* Pat/ })).toBeTruthy();
    expect(screen.getByRole('button', { name: /Find Doctors/ })).toBeTruthy();
    expect(screen.queryByRole('button', { name: /Doctor Applications/ })).toBeNull();
    expect(screen.queryByRole('button', { name: /Availability/ })).toBeNull();
  });

  it('shows the admin workspace and admin-only navigation for an admin session', async () => {
    localStorage.setItem('token', 'admin-test-jwt');
    localStorage.setItem('user', JSON.stringify({ id: 1, name: 'Admin User', role: 'ADMIN' }));
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (url) => {
      if (url === '/api/admin/dashboard') return jsonResponse({ doctors: 1, patients: 2, appointments: 3, pendingDoctorApplications: 0 });
      if (url === '/api/admin/users' || url === '/api/appointments' || url === '/api/records' || url === '/api/invoices' || url === '/api/admin/doctors/pending') return jsonResponse([]);
      return jsonResponse({});
    });
    render(<App />);
    expect(await screen.findByRole('button', { name: /Doctor Applications/ })).toBeTruthy();
    expect(screen.getByRole('button', { name: /Doctors & Patients/ })).toBeTruthy();
    expect(screen.queryByRole('button', { name: /Availability/ })).toBeNull();
  });

  it('shows doctor workspace actions without patient or admin navigation', async () => {
    localStorage.setItem('token', 'doctor-test-jwt');
    localStorage.setItem('user', JSON.stringify({ id: 2, name: 'Doctor User', role: 'DOCTOR' }));
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(jsonResponse([]));
    render(<App />);
    expect((await screen.findAllByRole('button', { name: /Availability/ })).length).toBeGreaterThan(0);
    expect(screen.getByRole('button', { name: /Medical Records/ })).toBeTruthy();
    expect(screen.queryByRole('button', { name: /Find Doctors/ })).toBeNull();
    expect(screen.queryByRole('button', { name: /Doctor Applications/ })).toBeNull();
  });

  it('loads and books a listed doctor availability slot', async () => {
    const user = userEvent.setup();
    const slot = { id: 8, doctorId: 3, startTime: '2030-04-01T10:00:00', endTime: '2030-04-01T10:30:00' };
    const fetchMock = vi.spyOn(globalThis, 'fetch').mockImplementation(async (url) => {
      if (url === '/api/doctors/3/availability') return jsonResponse([slot]);
      if (url === '/api/appointments') return jsonResponse({ id: 15 });
      return jsonResponse([]);
    });
    render(<BookingForm doctors={[{ id: 3, name: 'Doctor One', specialization: 'Cardiology' }]} />);
    await user.selectOptions(screen.getByRole('combobox', { name: 'Select doctor' }), '3');
    await screen.findByRole('option', { name: /2030/ });
    await user.selectOptions(screen.getByRole('combobox', { name: 'Available time slot' }), '8');
    await user.type(screen.getByPlaceholderText('Reason for visit'), 'Checkup');
    await user.click(screen.getByRole('button', { name: 'Confirm appointment' }));
    await waitFor(() => expect(fetchMock).toHaveBeenCalledWith('/api/appointments', expect.objectContaining({ method: 'POST' })));
    const body = JSON.parse(fetchMock.mock.calls.find(([url]) => url === '/api/appointments')[1].body);
    expect(body).toMatchObject({ doctorId: 3, availabilitySlotId: 8, reason: 'Checkup' });
  });

  it('lets patients search approved doctors by specialty', async () => {
    const user = userEvent.setup();
    localStorage.setItem('token', 'patient-test-jwt');
    localStorage.setItem('user', JSON.stringify({ id: 4, name: 'Patient One', role: 'PATIENT' }));
    const doctors = [
      { id: 3, name: 'Doctor Cardio', specialization: 'Cardiology', department: 'Heart' },
      { id: 5, name: 'Doctor Skin', specialization: 'Dermatology', department: 'Skin' },
    ];
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (url) => {
      if (url === '/api/doctors') return jsonResponse(doctors);
      return jsonResponse([]);
    });
    render(<App />);
    await user.click(screen.getByRole('button', { name: /Find Doctors/ }));
    expect(await screen.findByText('Dr. Doctor Cardio')).toBeTruthy();
    await user.type(screen.getByPlaceholderText('Search by doctor, specialty, or department'), 'Dermatology');
    expect(screen.getByText('Dr. Doctor Skin')).toBeTruthy();
    expect(screen.queryByText('Dr. Doctor Cardio')).toBeNull();
  });

  it('sends cancellation for a patient appointment', async () => {
    const user = userEvent.setup();
    localStorage.setItem('token', 'patient-test-jwt');
    localStorage.setItem('user', JSON.stringify({ id: 4, name: 'Patient One', role: 'PATIENT' }));
    const appointment = {
      id: 42, appointmentTime: '2030-04-01T10:00:00', status: 'BOOKED', reason: 'Checkup',
      patient: { name: 'Patient One' }, doctor: { name: 'Doctor Cardio' },
    };
    const fetchMock = vi.spyOn(globalThis, 'fetch').mockImplementation(async (url) => {
      if (url === '/api/appointments/42/status?status=CANCELLED') return jsonResponse({ ...appointment, status: 'CANCELLED' });
      if (url === '/api/appointments') return jsonResponse([appointment]);
      return jsonResponse([]);
    });
    render(<App />);
    await user.click(screen.getByRole('button', { name: /My Appointments/ }));
    await user.click(await screen.findByRole('button', { name: 'Cancel' }));
    await waitFor(() => expect(fetchMock).toHaveBeenCalledWith('/api/appointments/42/status?status=CANCELLED', expect.objectContaining({ method: 'PATCH' })));
  });

  it('shows pending status instead of signing in an unapproved doctor', async () => {
    const user = userEvent.setup();
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(jsonResponse({ role: 'DOCTOR', approvalStatus: 'PENDING' }));
    render(<Auth />);
    await user.click(screen.getByRole('button', { name: 'Create account' }));
    await user.selectOptions(screen.getByRole('combobox', { name: 'Account role' }), 'DOCTOR');
    await user.type(screen.getByPlaceholderText('Full name'), 'Doctor One');
    await user.type(screen.getByPlaceholderText('Specialization'), 'Cardiology');
    await user.type(screen.getByPlaceholderText('Department'), 'Heart');
    await user.type(screen.getByPlaceholderText('Medical license'), 'LIC-009');
    await user.type(screen.getByPlaceholderText('Email address'), 'doctor@example.test');
    await user.type(screen.getByPlaceholderText(/Password/), 'DoctorPass9!');
    await user.click(screen.getByRole('button', { name: 'Create account' }));
    expect((await screen.findByRole('status')).textContent).toMatch(/after an administrator approves/i);
    expect(localStorage.getItem('token')).toBeNull();
  });

  it('shows login API errors without storing a token', async () => {
    const user = userEvent.setup();
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(jsonResponse({ message: 'Invalid credentials' }, 401));
    render(<Auth />);
    await user.type(screen.getByPlaceholderText('Email address'), 'patient@example.test');
    await user.type(screen.getByPlaceholderText(/Password/), 'WrongPassword9!');
    await user.click(screen.getByRole('button', { name: 'Sign in' }));
    expect((await screen.findByRole('alert')).textContent).toBe('Invalid credentials');
    expect(localStorage.getItem('token')).toBeNull();
  });

  it('does not submit registration while required fields are blank', async () => {
    const user = userEvent.setup();
    const fetchMock = vi.spyOn(globalThis, 'fetch');
    render(<Auth />);
    await user.click(screen.getByRole('button', { name: 'Create account' }));
    await user.click(screen.getByRole('button', { name: 'Create account' }));
    expect(fetchMock).not.toHaveBeenCalled();
    expect(screen.getByPlaceholderText('Full name').required).toBe(true);
    expect(screen.getByPlaceholderText('Email address').required).toBe(true);
  });
});
