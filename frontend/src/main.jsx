import React, { useEffect, useRef, useState } from 'react';
import { createRoot } from 'react-dom/client';
import 'bootstrap/dist/css/bootstrap.min.css';
import './style.css';
import './layout.css';

export async function api(path, options = {}) {
  const token = localStorage.getItem('token');
  let response;
  try { response = await fetch(`/api${path}`, {
    ...options,
    headers: {
      'Content-Type': 'application/json',
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
      ...options.headers,
    },
  }); } catch {
    throw new Error('Cannot connect to CarePoint. Check that the backend is running and try again.');
  }
  if (!response.ok) {
    const body = await response.json().catch(() => null);
    if ([502, 503, 504].includes(response.status) || (response.status === 500 && !body)) {
      throw new Error('Cannot connect to CarePoint. Check that the backend is running and try again.');
    }
    if (response.status >= 500) throw new Error('CarePoint could not complete the request. Please try again.');
    throw new Error(body?.message || `Request failed (${response.status})`);
  }
  return response.status === 204 ? null : response.json();
}

function storedUser() {
  try { return JSON.parse(localStorage.getItem('user') || 'null'); }
  catch { return null; }
}

export function App() {
  const [user, setUser] = useState(storedUser);
  const [tab, setTab] = useState('Overview');
  const [data, setData] = useState({});
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const [loading, setLoading] = useState(false);
  const [loaded, setLoaded] = useState(false);
  const loadRequest = useRef(0);

  async function load() {
    if (!user) return;
    const request = ++loadRequest.current;
    setError('');
    setLoading(true);
    try {
      const common = [['appointments', '/appointments'], ['records', '/records']];
      const requests = user.role === 'ADMIN'
        ? [['stats', '/admin/dashboard'], ['users', '/admin/users'], ...common,
          ['invoices', '/invoices'], ['pendingDoctors', '/admin/doctors/pending']]
        : user.role === 'DOCTOR' ? common : [...common, ['invoices', '/invoices'], ['doctors', '/doctors']];
      const results = await Promise.allSettled(requests.map(([, path]) => api(path)));
      if (request !== loadRequest.current) return;
      const updates = {};
      const failures = [];
      results.forEach((result, index) => {
        if (result.status === 'fulfilled') updates[requests[index][0]] = result.value;
        else failures.push(result.reason.message);
      });
      setData(previous => ({ ...previous, ...updates }));
      if (failures.length) setError([...new Set(failures)].join(' '));
      setLoaded(true);
    } catch (loadError) {
      setError(loadError.message);
    } finally { if (request === loadRequest.current) setLoading(false); }
  }

  useEffect(() => { load(); }, [user]);

  function logout() {
    ++loadRequest.current;
    localStorage.removeItem('token');
    localStorage.removeItem('user');
    setUser(null);
    setData({});
    setLoaded(false);
  }

  if (!user) return <Auth onLogin={(loggedIn) => { setUser(loggedIn); setTab('Overview'); }} />;

  const menu = user.role === 'PATIENT'
    ? ['Overview', 'Find Doctors', 'My Appointments', 'Medical Records', 'Billing']
    : user.role === 'DOCTOR'
      ? ['Overview', 'My Appointments', 'Medical Records', 'Availability']
      : ['Overview', 'Doctor Applications', 'Doctors & Patients', 'Appointments', 'Medical Records', 'Billing'];
  const icons = {
    Overview: '◫', 'Find Doctors': '⌕', 'Doctors & Patients': '♧',
    'Doctor Applications': '✓', 'My Appointments': '▣', Appointments: '▣',
    'Medical Records': '▤', Billing: '＄', Availability: '◷',
  };

  return (
    <div className="app-shell">
      <aside className="sidebar" aria-label="Workspace sidebar">
        <div className="brand"><span className="brand-icon">✚</span> carepoint</div>
        <div className="small text-white-50 mt-5 mb-2">WORKSPACE</div>
        <nav className="workspace-nav" aria-label="Workspace navigation">{menu.map((item) => (
          <button type="button" key={item} className={`nav-item ${tab === item ? 'active' : ''}`} aria-current={tab === item ? 'page' : undefined} onClick={() => setTab(item)}>
            <span aria-hidden="true">{icons[item]}</span>{item}
          </button>
        ))}</nav>
        <div className="sidebar-bottom">
          <div className="avatar">{user.name?.[0]}</div>
          <div><b>{user.name}</b><small>{user.role.toLowerCase()}</small></div>
          <button type="button" className="logout" onClick={logout} aria-label="Sign out" title="Sign out">↗</button>
        </div>
      </aside>
      <main className="main">
        <header className="topbar">
          <div>
            <div className="eyebrow">{new Date().toLocaleDateString(undefined, { weekday: 'long', month: 'long', day: 'numeric' })}</div>
            <h1>{tab === 'Overview' ? `Good ${new Date().getHours() < 12 ? 'morning' : new Date().getHours() < 18 ? 'afternoon' : 'evening'}, ${user.name.split(' ')[0]}` : tab}</h1>
          </div>
          <button type="button" className="btn btn-light rounded-pill" onClick={load} disabled={loading}>{loading ? 'Refreshing…' : '↻  Refresh'}</button>
        </header>
        {error && <div className="alert alert-danger" role="alert">{error}{' '}
          <button type="button" className="btn btn-sm btn-outline-danger" onClick={load} disabled={loading}>Retry workspace</button>
        </div>}
        {!loaded && loading && <div className="content-card" role="status">Loading workspace…</div>}
        {loaded && (tab === 'Overview'
          ? <Overview user={user} data={data} setTab={setTab} />
          : <Section tab={tab} user={user} data={data} refresh={load} setError={setError} busy={busy} setBusy={setBusy} />)}
      </main>
    </div>
  );
}

function RegistrationTextField({ name, label, placeholder, required = false, hint, type = 'text' }) {
  const [touched, setTouched] = useState(false);
  const [value, setValue] = useState('');
  const invalid = touched && required && !value.trim();
  const description = invalid ? `${name}-error` : hint ? `${name}-hint` : undefined;
  return (
    <div>
      <label className="form-label mb-1" htmlFor={`register-${name}`}>{label}{required && ' *'}</label>
      <input className={`form-control${invalid ? ' is-invalid' : ''}`} id={`register-${name}`}
        name={name} type={type} placeholder={placeholder} required={required}
        pattern={required ? '.*\\S.*' : undefined}
        value={value} onChange={(event) => setValue(event.target.value)}
        onBlur={() => setTouched(true)} onInvalid={() => setTouched(true)}
        aria-invalid={invalid || undefined} aria-describedby={description} />
      {invalid ? <div className="invalid-feedback d-block" id={`${name}-error`}>{label} is required.</div>
        : hint && <div className="form-text" id={`${name}-hint`}>{hint}</div>}
    </div>
  );
}

export function Auth({ onLogin = () => {} }) {
  const [mode, setMode] = useState('login');
  const [role, setRole] = useState('PATIENT');
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  const [busy, setBusy] = useState(false);

  async function submit(event) {
    event.preventDefault();
    setBusy(true);
    setError('');
    setNotice('');
    const fields = Object.fromEntries(new FormData(event.currentTarget));
    try {
      const user = await api(`/auth/${mode}`, { method: 'POST', body: JSON.stringify(fields) });
      if (mode === 'register' && user.role === 'DOCTOR' && user.approvalStatus === 'PENDING') {
        setNotice('Your doctor application was submitted. You can sign in after an administrator approves it.');
        setMode('login');
        return;
      }
      if (!user.token) throw new Error('The account is not ready to sign in.');
      localStorage.setItem('token', user.token);
      localStorage.setItem('user', JSON.stringify(user));
      onLogin(user);
    } catch (submitError) {
      setError(submitError.message);
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="auth-page">
      <div className="auth-card">
        <div className="brand justify-content-center mb-2"><span className="brand-icon">✚</span> carepoint</div>
        <p className="text-center text-muted">Healthcare management, made simple.</p>
        <h2>{mode === 'login' ? 'Welcome back' : 'Create your account'}</h2>
        <p className="text-muted">{mode === 'login' ? 'Sign in to continue to your workspace.' : 'Register as a doctor or patient.'}</p>
        {notice && <div className="alert alert-info py-2" role="status">{notice}</div>}
        {error && <div className="alert alert-danger py-2" role="alert">{error}</div>}
        <form onSubmit={submit} className="d-grid gap-3">
          {mode === 'register' && <>
            <RegistrationTextField name="name" label="Full name" placeholder="Full name" required />
            <div>
              <label className="form-label mb-1" htmlFor="register-role">Account role</label>
              <select className="form-select" id="register-role" name="role" aria-label="Account role" value={role} onChange={(event) => setRole(event.target.value)}>
                <option value="PATIENT">Patient</option><option value="DOCTOR">Doctor</option>
              </select>
            </div>
            <RegistrationTextField name="phone" label="Phone number" placeholder="Phone number" type="tel" hint="Optional. Include your country code if applicable." />
            {role === 'DOCTOR' && <>
              <RegistrationTextField name="specialization" label="Specialization" placeholder="Specialization" required />
              <RegistrationTextField name="department" label="Department" placeholder="Department" required />
              <RegistrationTextField name="licenseNumber" label="Medical license" placeholder="Medical license" required />
            </>}
          </>}
          {mode === 'register' ? <label className="d-grid gap-1">Email address
            <input className="form-control" type="email" name="email" placeholder="Email address" required />
          </label> : <input className="form-control" type="email" name="email" placeholder="Email address" required />}
          {mode === 'register' ? <label className="d-grid gap-1">Password
            <input className="form-control" type="password" name="password" placeholder="Password (8+ characters)" minLength="8" required />
          </label> : <input className="form-control" type="password" name="password" placeholder="Password (8+ characters)" minLength="8" required />}
          <button className="btn btn-primary py-2" disabled={busy}>
            {busy ? 'Please wait…' : mode === 'login' ? 'Sign in' : 'Create account'}
          </button>
        </form>
        <p className="text-center mt-3 mb-0">
          {mode === 'login' ? 'New to Carepoint?' : 'Already have an account?'}{' '}
          <button className="text-button" onClick={() => { setMode(mode === 'login' ? 'register' : 'login'); setError(''); setNotice(''); }}>
            {mode === 'login' ? 'Create account' : 'Sign in'}
          </button>
        </p>
      </div>
    </div>
  );
}

function Overview({ user, data, setTab }) {
  const counts = user.role === 'ADMIN'
    ? [['Approved doctors', data.stats?.doctors || 0, '♧'], ['Pending applications', data.stats?.pendingDoctorApplications || 0, '✓'], ['Patients', data.stats?.patients || 0, '♡'], ['Appointments', data.stats?.appointments || 0, '▣']]
    : user.role === 'DOCTOR'
      ? [['Assigned appointments', data.appointments?.length || 0, '▣'], ['Confirmed visits', data.appointments?.filter((item) => item.status === 'CONFIRMED').length || 0, '✓'], ['Completed visits', data.appointments?.filter((item) => item.status === 'COMPLETED').length || 0, '◷'], ['Medical records', data.records?.length || 0, '▤']]
      : [['Appointments', data.appointments?.length || 0, '▣'], ['Medical records', data.records?.length || 0, '▤'], ['Invoices', data.invoices?.length || 0, '＄'], ['Available doctors', data.doctors?.length || 0, '♧']];
  const actions = user.role === 'PATIENT'
    ? [['Find a doctor', 'Browse approved specialists and book a visit', 'Find Doctors'], ['My appointments', 'Review upcoming and past visits', 'My Appointments'], ['Medical records', 'View prescriptions and notes', 'Medical Records']]
    : user.role === 'DOCTOR'
      ? [['Appointments', 'Review and update your schedule', 'My Appointments'], ['Availability', 'Publish and update available slots', 'Availability'], ['Medical records', 'Create and update visit notes', 'Medical Records']]
      : [['Doctor applications', 'Approve or reject provider applications', 'Doctor Applications'], ['Manage users', 'Browse patients and doctors', 'Doctors & Patients'], ['Billing', 'Issue invoices for completed visits', 'Billing']];
  return <>
    <div className="welcome-banner"><div><span className="pill">CARE OVERVIEW</span><h2>Your health, in good hands.</h2><p>See what needs your attention and manage your care in one place.</p></div><div className="banner-symbol">✚</div></div>
    <div className="stats-grid">{counts.map(([label, number, icon]) => <div className="stat-card" key={label}><div className="stat-icon" aria-hidden="true">{icon}</div><div className="stat-label">{label}</div><div className="stat-number">{number}</div></div>)}</div>
    <div className="content-card"><div className="section-title"><div><span className="eyebrow">YOUR WORKSPACE</span><h3>Quick actions</h3></div></div><div className="quick-actions">{actions.map(([title, description, target]) => <button className="quick-action" key={title} onClick={() => setTab(target)}><span className="quick-arrow">↗</span><b>{title}</b><small>{description}</small></button>)}</div></div>
  </>;
}

function Section({ tab, user, data, refresh, setError, busy, setBusy }) {
  const list = tab === 'Doctors & Patients' ? data.users?.filter((item) => item.role !== 'ADMIN')
    : tab === 'Find Doctors' ? data.doctors
      : tab === 'Doctor Applications' ? data.pendingDoctors
        : tab === 'My Appointments' || tab === 'Appointments' ? data.appointments
          : tab === 'Medical Records' ? data.records : tab === 'Billing' ? data.invoices : [];
  const title = tab;
  return <div className="content-card">
    <div className="section-title"><div><span className="eyebrow">CAREPOINT / {tab.toUpperCase()}</span><h3>{title}</h3></div>{tab === 'Find Doctors' && <button className="btn btn-primary" onClick={() => document.getElementById('book-form')?.scrollIntoView({ behavior: 'smooth' })}>+ Book appointment</button>}</div>
    {tab === 'Find Doctors' && <DoctorSearch doctors={list || []} />}
    {tab === 'Availability' && <AvailabilityManager setError={setError} />}
    {tab === 'Doctor Applications' && <DoctorApplications applications={list || []} refresh={refresh} setError={setError} />}
    {tab === 'Doctors & Patients' && <>
      <UserTable users={list || []} />
      <AddDoctorForm refresh={refresh} setError={setError} busy={busy} setBusy={setBusy} />
    </>}
    {user.role === 'ADMIN' && tab === 'Billing' && <BillingTotals invoices={list || []} />}
    {list?.length > 0 && ['My Appointments', 'Appointments', 'Medical Records', 'Billing'].includes(tab) && <DataTable tab={tab} user={user} rows={list} refresh={refresh} setError={setError} />}
    {list?.length === 0 && !['Find Doctors', 'Availability', 'Doctor Applications'].includes(tab) && <div className="empty-state"><div aria-hidden="true">✧</div><b>Nothing to show yet</b><p>New items will appear here when they’re available.</p></div>}
    {user.role === 'PATIENT' && tab === 'Find Doctors' && <div className="booking-box" id="book-form"><span className="eyebrow">SCHEDULE A VISIT</span><h4>Book an appointment</h4><BookingForm doctors={list || []} refresh={refresh} setError={setError} busy={busy} setBusy={setBusy} /></div>}
    {user.role === 'DOCTOR' && tab === 'Medical Records' && <RecordForm appointments={data.appointments || []} refresh={refresh} setError={setError} busy={busy} setBusy={setBusy} />}
    {user.role === 'ADMIN' && tab === 'Billing' && <InvoiceForm appointments={(data.appointments || []).filter((item) => item.status === 'COMPLETED')} refresh={refresh} setError={setError} busy={busy} setBusy={setBusy} />}
    {tab === 'Billing' && <p className="text-muted small mt-3 mb-0">CarePoint does not process online payments. Invoice amounts are recorded by an administrator.</p>}
  </div>;
}

function UserTable({ users }) {
  return users.length ? <div className="table-responsive"><table className="table align-middle"><thead><tr><th scope="col">Name</th><th scope="col">Email</th><th scope="col">Role</th><th scope="col">Approval</th><th scope="col">Department</th></tr></thead><tbody>{users.map((item) => <tr key={item.id}><td>{item.name}</td><td>{item.email}</td><td>{item.role}</td><td>{item.approvalStatus || '—'}</td><td>{item.department || item.specialization || '—'}</td></tr>)}</tbody></table></div> : null;
}

function DoctorApplications({ applications, refresh, setError }) {
  if (!applications.length) return <div className="empty-state"><b>No pending applications</b></div>;
  return <div className="table-responsive"><table className="table align-middle"><thead><tr><th scope="col">Name</th><th scope="col">Email</th><th scope="col">Specialty</th><th scope="col">Department</th><th scope="col">License</th><th scope="col">Decision</th></tr></thead><tbody>{applications.map((doctor) => <tr key={doctor.id}><td>{doctor.name}</td><td>{doctor.email}</td><td>{doctor.specialization || '—'}</td><td>{doctor.department || '—'}</td><td>{doctor.licenseNumber || '—'}</td><td className="d-flex gap-2"><button className="btn btn-sm btn-success" onClick={() => decide(doctor.id, 'APPROVED')}>Approve</button><button className="btn btn-sm btn-outline-danger" onClick={() => decide(doctor.id, 'REJECTED')}>Reject</button></td></tr>)}</tbody></table></div>;
  async function decide(id, status) { try { await api(`/admin/doctors/${id}/approval`, { method: 'PATCH', body: JSON.stringify({ status }) }); refresh(); } catch (error) { setError(error.message); } }
}

function AddDoctorForm({ refresh, setError, busy, setBusy }) {
  async function submit(event) {
    event.preventDefault(); const formElement = event.currentTarget; setBusy(true);
    try {
      const form = Object.fromEntries(new FormData(event.currentTarget));
      form.role = 'DOCTOR';
      await api('/admin/doctors', { method: 'POST', body: JSON.stringify(form) });
      formElement.reset(); refresh();
    } catch (error) { setError(error.message); }
    finally { setBusy(false); }
  }
  return <div className="booking-box"><span className="eyebrow">ADMIN TOOLS</span><h4>Add an approved doctor</h4><form className="row g-2" onSubmit={submit}><div className="col-md-3"><label className="form-label d-grid gap-1 w-100">Full name<input className="form-control" name="name" placeholder="Full name" required /></label></div><div className="col-md-3"><label className="form-label d-grid gap-1 w-100">Email address<input className="form-control" name="email" type="email" placeholder="Email" required /></label></div><div className="col-md-2"><label className="form-label d-grid gap-1 w-100">Temporary password<input className="form-control" name="password" type="password" minLength="8" placeholder="Temporary password" required /></label></div><div className="col-md-2"><label className="form-label d-grid gap-1 w-100">Specialty<input className="form-control" name="specialization" placeholder="Specialty" required /></label></div><div className="col-md-2"><button className="btn btn-primary" disabled={busy}>Add doctor</button></div></form></div>;
}

function DoctorSearch({ doctors }) {
  const [query, setQuery] = useState('');
  const shown = doctors.filter((doctor) => `${doctor.name} ${doctor.specialization || ''} ${doctor.department || ''}`.toLowerCase().includes(query.toLowerCase()));
  return <>
    <input className="form-control mb-3" placeholder="Search by doctor, specialty, or department" value={query} onChange={(event) => setQuery(event.target.value)} />
    <div className="doctor-grid">{shown.map((doctor) => <div className="doctor-card" key={doctor.id}><div className="doctor-avatar">{doctor.name?.split(' ').map((part) => part[0]).slice(0, 2).join('')}</div><div><b>Dr. {doctor.name}</b><p>{doctor.specialization || 'General physician'}</p><small>{doctor.department || 'CarePoint Medical'}</small></div></div>)}</div>
    {!shown.length && <p className="text-muted">No approved doctors match this search.</p>}
  </>;
}

export function BookingForm({ doctors, refresh = () => {}, setError = () => {}, busy = false, setBusy = () => {} }) {
  const [doctorId, setDoctorId] = useState('');
  const [slots, setSlots] = useState([]);
  const [loadingSlots, setLoadingSlots] = useState(false);
  const [slotError, setSlotError] = useState('');
  const slotRequest = useRef(0);

  async function loadSlots(id) {
    const request = ++slotRequest.current;
    setSlots([]); setSlotError('');
    if (!id) { setLoadingSlots(false); return; }
    setLoadingSlots(true);
    try { const result = await api(`/doctors/${id}/availability`); if (request === slotRequest.current) setSlots(result); }
    catch (error) { if (request === slotRequest.current) setSlotError(error.message); }
    finally { if (request === slotRequest.current) setLoadingSlots(false); }
  }

  function chooseDoctor(event) {
    const id = event.target.value;
    setDoctorId(id); loadSlots(id);
  }

  async function submit(event) {
    event.preventDefault(); const form = event.currentTarget; setBusy(true);
    try {
      const fields = Object.fromEntries(new FormData(form));
      const slot = slots.find((item) => String(item.id) === fields.availabilitySlotId);
      if (!slot) throw new Error('Choose an available time slot.');
      await api('/appointments', { method: 'POST', body: JSON.stringify({
        doctorId: Number(doctorId), availabilitySlotId: slot.id,
        appointmentTime: slot.startTime, reason: fields.reason,
      }) });
      form.reset(); setDoctorId(''); setSlots([]); refresh();
    } catch (error) { setError(error.message); }
    finally { setBusy(false); }
  }

  return <form className="row g-2" onSubmit={submit}>
    <div className="col-md-4"><label className="form-label w-100">Doctor<select name="doctorId" aria-label="Select doctor" className="form-select mt-1" value={doctorId} onChange={chooseDoctor} required><option value="">Select doctor</option>{doctors.map((doctor) => <option key={doctor.id} value={doctor.id}>Dr. {doctor.name} · {doctor.specialization || 'General'}</option>)}</select></label></div>
    <div className="col-md-4"><label className="form-label w-100">Available time slot<select name="availabilitySlotId" aria-label="Available time slot" className="form-select mt-1" required disabled={!doctorId || loadingSlots || !slots.length}><option value="">{loadingSlots ? 'Loading slots…' : slotError ? 'Unable to load slots' : doctorId && !slots.length ? 'No available slots' : 'Select available time'}</option>{slots.map((slot) => <option key={slot.id} value={slot.id}>{new Date(slot.startTime).toLocaleString()} – {new Date(slot.endTime).toLocaleTimeString()}</option>)}</select></label>
      {slotError && <div role="alert" className="text-danger small">{slotError}{' '}<button type="button" className="btn btn-sm btn-outline-secondary" onClick={() => loadSlots(doctorId)}>Retry slots</button></div>}
    </div>
    <div className="col-md-4"><label className="form-label w-100">Reason for visit<input className="form-control mt-1" name="reason" placeholder="Reason for visit" required /></label></div>
    <div className="col-12"><button disabled={busy || !doctors.length || !slots.length} className="btn btn-primary">{busy ? 'Booking…' : 'Confirm appointment'}</button></div>
  </form>;
}

export function AvailabilityManager({ setError = () => {} }) {
  const [slots, setSlots] = useState([]);
  const [editing, setEditing] = useState(null);
  const [busy, setBusy] = useState(false);
  const [startValue, setStartValue] = useState('');
  const [fieldErrors, setFieldErrors] = useState({});
  const [formError, setFormError] = useState('');
  const submitting = useRef(false);
  async function refresh() { try { setSlots(await api('/doctors/me/availability')); } catch (error) { setError(error.message); } }
  useEffect(() => { refresh(); }, []);
  async function submit(event) {
    event.preventDefault();
    if (submitting.current) return;
    const form = event.currentTarget;
    const values = Object.fromEntries(new FormData(form));
    const errors = {};
    const start = new Date(values.startTime).getTime();
    const end = new Date(values.endTime).getTime();
    if (!values.startTime || !Number.isFinite(start)) errors.startTime = 'Enter a valid start time.';
    else if (start <= Date.now()) errors.startTime = 'Start time must be in the future.';
    if (!values.endTime || !Number.isFinite(end)) errors.endTime = 'Enter a valid end time.';
    else if (Number.isFinite(start) && end <= start) errors.endTime = 'End time must be after start time.';
    setFieldErrors(errors); setFormError(''); setError('');
    if (Object.keys(errors).length) return;
    submitting.current = true; setBusy(true);
    const payload = { startTime: toLocalDateTime(values.startTime), endTime: toLocalDateTime(values.endTime) };
    try {
      await api(editing ? `/doctors/me/availability/${editing.id}` : '/doctors/me/availability', { method: editing ? 'PUT' : 'POST', body: JSON.stringify(payload) });
      setEditing(null); setStartValue(''); form.reset(); await refresh();
    } catch (error) { setFormError(error.message); }
    finally { submitting.current = false; setBusy(false); }
  }
  function edit(slot) {
    setEditing(slot); setStartValue(toDateTimeLocal(slot?.startTime));
    setFieldErrors({}); setFormError('');
  }
  const minimumStart = localInputTime(new Date((Math.floor(Date.now() / 60000) + 1) * 60000));
  const nextAfterStart = startValue ? localInputTime(new Date(new Date(startValue).getTime() + 60000)) : '';
  const minimumEnd = nextAfterStart && nextAfterStart > minimumStart ? nextAfterStart : minimumStart;
  async function remove(slot) {
    try { await api(`/doctors/me/availability/${slot.id}`, { method: 'DELETE' }); await refresh(); }
    catch (error) { setError(error.message); }
  }
  return <>
    <div className="booking-box"><h4>{editing ? 'Update available time' : 'Add available time'}</h4>
      {formError && <div className="alert alert-danger" role="alert">{formError}</div>}
      <form key={editing?.id ?? 'new'} className="row g-2" onSubmit={submit} noValidate>
      <div className="col-md-4"><label className="form-label" htmlFor="slot-start">Start</label><input id="slot-start" name="startTime" type="datetime-local" className={`form-control ${fieldErrors.startTime ? 'is-invalid' : ''}`} required min={minimumStart} defaultValue={editing ? toDateTimeLocal(editing.startTime) : ''} onChange={event => setStartValue(event.target.value)} aria-invalid={!!fieldErrors.startTime} aria-describedby={fieldErrors.startTime ? 'slot-start-error' : undefined} />
        {fieldErrors.startTime && <div id="slot-start-error" className="invalid-feedback" role="alert">{fieldErrors.startTime}</div>}</div>
      <div className="col-md-4"><label className="form-label" htmlFor="slot-end">End</label><input id="slot-end" name="endTime" type="datetime-local" className={`form-control ${fieldErrors.endTime ? 'is-invalid' : ''}`} required min={minimumEnd} defaultValue={editing ? toDateTimeLocal(editing.endTime) : ''} aria-invalid={!!fieldErrors.endTime} aria-describedby={fieldErrors.endTime ? 'slot-end-error' : undefined} />
        {fieldErrors.endTime && <div id="slot-end-error" className="invalid-feedback" role="alert">{fieldErrors.endTime}</div>}</div>
      <div className="col-md-4 d-flex align-items-end gap-2"><button className="btn btn-primary" disabled={busy}>{busy ? 'Saving…' : editing ? 'Save changes' : 'Add slot'}</button>{editing && <button type="button" className="btn btn-light" disabled={busy} onClick={() => edit(null)}>Cancel edit</button>}</div>
    </form></div>
    {slots.length ? <div className="table-responsive mt-3"><table className="table"><thead><tr><th scope="col">Start</th><th scope="col">End</th><th scope="col">Actions</th></tr></thead><tbody>{slots.map((slot) => <tr key={slot.id}><td>{new Date(slot.startTime).toLocaleString()}</td><td>{new Date(slot.endTime).toLocaleString()}</td><td className="d-flex gap-2"><button className="btn btn-sm btn-outline-primary" disabled={busy} onClick={() => edit(slot)}>Edit</button><button className="btn btn-sm btn-outline-danger" disabled={busy} onClick={() => remove(slot)}>Remove</button></td></tr>)}</tbody></table></div> : <div className="empty-state"><b>No availability slots yet</b><p>Future open slots will appear here.</p></div>}
  </>;
}

function DataTable({ tab, user, rows, refresh, setError }) {
  return <div className="table-responsive"><table className="table align-middle"><thead><tr>
    {tab.includes('Appointment') ? <><th scope="col">Time</th><th scope="col">Patient</th><th scope="col">Doctor</th><th scope="col">Reason</th><th scope="col">Status</th><th scope="col">Actions</th></>
      : tab === 'Medical Records' ? <><th scope="col">Date</th><th scope="col">Patient</th><th scope="col">Doctor</th><th scope="col">Diagnosis</th><th scope="col">Prescription</th><th scope="col">Actions</th></>
        : <><th scope="col">Invoice</th><th scope="col">Patient</th><th scope="col">Amount</th><th scope="col">Status</th></>}
  </tr></thead><tbody>{rows.map((item) => <tr key={item.id}>
    {tab.includes('Appointment') ? <><td>{new Date(item.appointmentTime).toLocaleString()}</td><td>{item.patient?.name}</td><td>{item.doctor?.name}</td><td>{item.reason}</td><td><span className={`status ${item.status?.toLowerCase()}`}>{item.status}</span></td><td><AppointmentActions appointment={item} user={user} refresh={refresh} setError={setError} /></td></>
      : tab === 'Medical Records' ? <><td>{new Date(item.createdAt).toLocaleDateString()}</td><td>{item.patient?.name}</td><td>{item.doctor?.name}</td><td>{item.diagnosis}</td><td>{item.prescription}</td><td>{(user.role === 'DOCTOR' || user.role === 'ADMIN') && <RecordEditor record={item} refresh={refresh} setError={setError} />}</td></>
        : <><td>INV-{item.id}</td><td>{item.appointment?.patient?.name}</td><td>{formatRupees(Math.round(Number(item.amount) * 100))}</td><td><InvoicePayment invoice={item} admin={user.role === 'ADMIN'} refresh={refresh} setError={setError} /></td></>}
  </tr>)}</tbody></table></div>;
}

function formatRupees(paise) {
  return (paise / 100).toLocaleString('en-IN', { style: 'currency', currency: 'INR' });
}

export function BillingTotals({ invoices }) {
  const totals = invoices.reduce((sum, invoice) => {
    const amount = Math.round(Number(invoice.amount) * 100);
    sum.billed += amount;
    if (invoice.paid) sum.paid += amount;
    else sum.outstanding += amount;
    return sum;
  }, { billed: 0, paid: 0, outstanding: 0 });
  return <div className="row g-2 mb-3" aria-label="Billing totals">
    {[['Total billed', totals.billed], ['Paid', totals.paid], ['Outstanding', totals.outstanding]].map(([label, amount]) =>
      <div className="col-sm-4" key={label}><div className="border rounded p-3"><small className="text-muted">{label}</small><div className="fw-semibold">{formatRupees(amount)}</div></div></div>)}
  </div>;
}

function InvoicePayment({ invoice, admin, refresh, setError }) {
  const [paid, setPaid] = useState(false);
  const [busy, setBusy] = useState(false);
  const submitting = useRef(false);
  const isPaid = invoice.paid || paid;
  async function markPaid() {
    if (submitting.current || isPaid) return;
    if (!window.confirm(`Confirm receipt of the offline payment for invoice INV-${invoice.id}?`)) return;
    submitting.current = true; setBusy(true);
    try {
      await api(`/invoices/${invoice.id}/mark-paid`, { method: 'PATCH' });
      setPaid(true); await refresh();
    } catch (error) { setError(error.message); }
    finally { submitting.current = false; setBusy(false); }
  }
  return <div className="d-flex flex-wrap align-items-center gap-2">
    <span className={`payment-status ${isPaid ? 'payment-paid' : 'payment-pending'}`}>{isPaid ? 'Paid' : 'Pending'}</span>
    {admin && !isPaid && <button type="button" className="btn btn-sm btn-outline-primary" disabled={busy} onClick={markPaid}>
      {busy ? 'Saving…' : 'Mark as Paid'}</button>}
  </div>;
}

function AppointmentActions({ appointment, user, refresh, setError }) {
  if (appointment.status === 'CANCELLED' || appointment.status === 'COMPLETED') return null;
  const actions = user.role === 'PATIENT' ? [['CANCELLED', 'Cancel']]
    : user.role === 'DOCTOR' ? [['CONFIRMED', 'Confirm'], ['COMPLETED', 'Complete'], ['CANCELLED', 'Cancel']]
      : [['CONFIRMED', 'Confirm'], ['COMPLETED', 'Complete'], ['CANCELLED', 'Cancel']];
  return <div className="d-flex gap-1">{actions.map(([status, label]) => <button key={status} className="btn btn-sm btn-outline-secondary" onClick={async () => { try { await api(`/appointments/${appointment.id}/status?status=${status}`, { method: 'PATCH' }); refresh(); } catch (error) { setError(error.message); } }}>{label}</button>)}</div>;
}

export function RecordEditor({ record, refresh, setError }) {
  const [editing, setEditing] = useState(false);
  const [audit, setAudit] = useState(null);
  async function submit(event) {
    event.preventDefault();
    const values = Object.fromEntries(new FormData(event.currentTarget));
    try { await api(`/records/${record.id}`, { method: 'PUT', body: JSON.stringify(values) }); setEditing(false); refresh(); }
    catch (error) { setError(error.message); }
  }
  async function showAudit() {
    try { setAudit(await api(`/records/${record.id}/audit`)); }
    catch (error) { setError(error.message); }
  }
  return <>
    <div className="d-flex gap-1"><button className="btn btn-sm btn-outline-primary" onClick={() => setEditing(!editing)}>{editing ? 'Close' : 'Edit'}</button><button className="btn btn-sm btn-outline-secondary" onClick={showAudit}>History</button></div>
    {editing && <form onSubmit={submit} className="record-edit-form mt-2"><label className="form-label d-grid gap-1">Diagnosis<input className="form-control form-control-sm mb-1" name="diagnosis" aria-label="Edit diagnosis" defaultValue={record.diagnosis} required /></label><label className="form-label d-grid gap-1">Prescription<input className="form-control form-control-sm mb-1" name="prescription" aria-label="Edit prescription" defaultValue={record.prescription} required /></label><label className="form-label d-grid gap-1">Notes<textarea className="form-control form-control-sm mb-1" name="notes" aria-label="Edit notes" defaultValue={record.notes || ''} /></label><button className="btn btn-sm btn-primary">Save record</button></form>}
    {audit && <div className="small text-muted mt-2">{audit.length ? audit.map((entry) => <p key={entry.id}>Updated by {entry.changedBy.name} on {new Date(entry.changedAt).toLocaleString()}. Previous diagnosis: {entry.previousDiagnosis}</p>) : <p>No changes recorded.</p>}</div>}
  </>;
}

function RecordForm({ appointments, refresh, setError, busy, setBusy }) {
  const completed = appointments.filter((appointment) => appointment.status === 'COMPLETED');
  async function submit(event) {
    event.preventDefault(); const form = event.currentTarget; setBusy(true);
    const values = Object.fromEntries(new FormData(form)); values.appointmentId = Number(values.appointmentId);
    try { await api('/records', { method: 'POST', body: JSON.stringify(values) }); form.reset(); refresh(); }
    catch (error) { setError(error.message); }
    finally { setBusy(false); }
  }
  return <div className="booking-box"><span className="eyebrow">DOCTOR TOOLS</span><h4>Add a medical record</h4>{completed.length ? <form onSubmit={submit} className="row g-2"><div className="col-md-4"><label className="form-label d-grid gap-1 w-100">Completed appointment<select className="form-select" name="appointmentId" aria-label="Completed appointment" required defaultValue=""><option value="" disabled>Choose completed appointment</option>{completed.map((appointment) => <option value={appointment.id} key={appointment.id}>#{appointment.id} · {appointment.patient?.name}</option>)}</select></label></div><div className="col-md-4"><label className="form-label d-grid gap-1 w-100">Diagnosis<input className="form-control" name="diagnosis" placeholder="Diagnosis" required /></label></div><div className="col-md-4"><label className="form-label d-grid gap-1 w-100">Prescription<input className="form-control" name="prescription" placeholder="Prescription" required /></label></div><div className="col-12"><label className="form-label d-grid gap-1 w-100">Notes (optional)<textarea className="form-control" name="notes" placeholder="Notes (optional)" /></label><button className="btn btn-primary mt-2" disabled={busy}>Save record</button></div></form> : <p className="text-muted mb-0">Complete an appointment first, then add its visit record.</p>}</div>;
}

function InvoiceForm({ appointments, refresh, setError, busy, setBusy }) {
  async function submit(event) {
    event.preventDefault(); const form = event.currentTarget; setBusy(true);
    const values = Object.fromEntries(new FormData(form)); values.appointmentId = Number(values.appointmentId); values.amount = Number(values.amount);
    try { await api('/invoices', { method: 'POST', body: JSON.stringify(values) }); form.reset(); refresh(); }
    catch (error) { setError(error.message); }
    finally { setBusy(false); }
  }
  return <div className="booking-box"><span className="eyebrow">ADMIN TOOLS</span><h4>Issue invoice for completed appointment</h4><form className="row g-2" onSubmit={submit}><div className="col-md-4"><label className="form-label d-grid gap-1 w-100">Completed appointment<select className="form-select" name="appointmentId" aria-label="Completed appointment for invoice" required defaultValue=""><option value="" disabled>Choose completed appointment</option>{appointments.map((appointment) => <option value={appointment.id} key={appointment.id}>#{appointment.id} · {appointment.patient?.name} · {new Date(appointment.appointmentTime).toLocaleDateString()}</option>)}</select></label></div><div className="col-md-3"><label className="form-label d-grid gap-1 w-100">Amount (₹)<input className="form-control" name="amount" type="number" min="0.01" step="0.01" placeholder="Amount (₹)" required /></label></div><div className="col-md-3"><label className="form-label d-grid gap-1 w-100">Description<input className="form-control" name="description" placeholder="Description" required /></label></div><div className="col-md-2"><button className="btn btn-primary" disabled={busy}>Create invoice</button></div></form><p className="text-muted small mt-2">This records an invoice only; no payment gateway is connected.</p></div>;
}

function toLocalDateTime(value) { return value.length === 16 ? `${value}:00` : value; }
function toDateTimeLocal(value) { return value ? value.slice(0, 16) : ''; }
function localInputTime(date) {
  if (!Number.isFinite(date.getTime())) return '';
  const pad = number => String(number).padStart(2, '0');
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}T${pad(date.getHours())}:${pad(date.getMinutes())}`;
}

if (typeof document !== 'undefined' && document.getElementById('root')) {
  createRoot(document.getElementById('root')).render(<App />);
}
