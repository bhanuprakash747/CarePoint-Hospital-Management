import React from 'react';
import { afterEach, expect, it, vi } from 'vitest';
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { api, App, BookingForm } from './main.jsx';

const response = (body, status = 200) => ({ ok: status < 400, status, json: async () => body });
function deferred() {
  let resolve, reject;
  const promise = new Promise((yes, no) => { resolve = yes; reject = no; });
  return { promise, resolve, reject };
}
afterEach(() => { cleanup(); vi.restoreAllMocks(); localStorage.clear(); });

it('ignores a late failure after switching to a doctor whose slots loaded', async () => {
  const first = deferred(), second = deferred();
  vi.spyOn(globalThis, 'fetch').mockImplementation(url => url.includes('/3/') ? first.promise : second.promise);
  render(<BookingForm doctors={[{ id: 3, name: 'First' }, { id: 4, name: 'Second' }]} />);
  const doctor = screen.getByLabelText('Select doctor');
  fireEvent.change(doctor, { target: { value: '3' } });
  fireEvent.change(doctor, { target: { value: '4' } });
  second.resolve(response([{ id: 9, startTime: '2099-04-01T10:00:00', endTime: '2099-04-01T10:30:00' }]));
  await screen.findByRole('option', { name: /2099/ });
  await act(async () => { first.reject(new TypeError('network')); await first.promise.catch(() => {}); });
  await waitFor(() => expect(screen.getByLabelText('Available time slot').disabled).toBe(false));
  expect(screen.queryByRole('alert')).toBeNull();
  expect(doctor.value).toBe('4');
});

it('ignores stale retry results after the selected doctor changes', async () => {
  const retry = deferred(), latest = deferred();
  vi.spyOn(globalThis, 'fetch').mockRejectedValueOnce(new TypeError('network'))
    .mockReturnValueOnce(retry.promise).mockReturnValueOnce(latest.promise);
  render(<BookingForm doctors={[{ id: 3, name: 'First' }, { id: 4, name: 'Second' }]} />);
  const doctor = screen.getByLabelText('Select doctor');
  fireEvent.change(doctor, { target: { value: '3' } });
  fireEvent.click(await screen.findByRole('button', { name: 'Retry slots' }));
  fireEvent.change(doctor, { target: { value: '4' } });
  await act(async () => {
    latest.resolve(response([{ id: 9, startTime: '2099-04-01T10:00:00', endTime: '2099-04-01T10:30:00' }]));
    await latest.promise;
  });
  await act(async () => {
    retry.resolve(response([{ id: 8, startTime: '2098-04-01T10:00:00', endTime: '2098-04-01T10:30:00' }]));
    await retry.promise;
  });
  await screen.findByRole('option', { name: /2099/ });
  expect(screen.queryByRole('option', { name: /2098/ })).toBeNull();
  expect(screen.queryByRole('alert')).toBeNull();
});

it('retries a failed availability request for the selected doctor', async () => {
  let fail = true;
  vi.spyOn(globalThis, 'fetch').mockImplementation(async () => {
    if (fail) throw new TypeError('network');
    return response([{ id: 8, startTime: '2099-04-01T10:00:00', endTime: '2099-04-01T10:30:00' }]);
  });
  render(<BookingForm doctors={[{ id: 3, name: 'Test Doctor' }]} />);
  fireEvent.change(screen.getByLabelText('Select doctor'), { target: { value: '3' } });
  const retry = await screen.findByRole('button', { name: 'Retry slots' });
  expect(screen.getByRole('alert').textContent).toContain('Cannot connect to CarePoint');
  fail = false;
  fireEvent.click(retry);
  await waitFor(() => expect(screen.queryByRole('alert')).toBeNull());
  expect(screen.getByLabelText('Available time slot').disabled).toBe(false);
});

it('distinguishes network failure from a rejected request', async () => {
  const fetchMock = vi.spyOn(globalThis, 'fetch').mockRejectedValueOnce(new TypeError('network'))
    .mockResolvedValueOnce(response({ message: 'Invalid email or password' }, 401));
  await expect(api('/auth/login')).rejects.toThrow('Cannot connect to CarePoint');
  await expect(api('/auth/login')).rejects.toThrow('Invalid email or password');
  expect(fetchMock).toHaveBeenCalledTimes(2);
});

it('keeps available dashboard sections and retries failed requests', async () => {
  localStorage.setItem('user', JSON.stringify({ id: 4, name: 'Patient One', role: 'PATIENT' }));
  let fail = true;
  vi.spyOn(globalThis, 'fetch').mockImplementation(async url => {
    if (url === '/api/records' && fail) throw new TypeError('network');
    return response([]);
  });
  render(<App />);
  expect(await screen.findByRole('heading', { name: /Good .* Patient/ })).toBeTruthy();
  expect((await screen.findByRole('alert')).textContent).toContain('Cannot connect to CarePoint');
  fail = false;
  fireEvent.click(screen.getByRole('button', { name: 'Retry workspace' }));
  await waitFor(() => expect(screen.queryByRole('alert')).toBeNull());
});
