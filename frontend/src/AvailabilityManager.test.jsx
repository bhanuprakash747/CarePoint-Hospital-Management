import React from 'react';
import { afterEach, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { AvailabilityManager } from './main.jsx';

const response = (body, status = 200) => ({ ok: status < 400, status, json: async () => body });
afterEach(() => { cleanup(); vi.restoreAllMocks(); localStorage.clear(); });

function enter(start, end) {
  fireEvent.change(screen.getByLabelText('Start'), { target: { value: start } });
  fireEvent.change(screen.getByLabelText('End'), { target: { value: end } });
}

it('blocks missing, past and non-increasing availability times', async () => {
  const fetchMock = vi.spyOn(globalThis, 'fetch').mockResolvedValue(response([]));
  render(<AvailabilityManager />);
  await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
  const submit = () => fireEvent.click(screen.getByRole('button', { name: 'Add slot' }));
  submit();
  expect(screen.getByText('Enter a valid start time.')).toBeTruthy();
  expect(screen.getByText('Enter a valid end time.')).toBeTruthy();
  enter('2000-01-01T10:00', '2000-01-01T10:30'); submit();
  expect(screen.getByText('Start time must be in the future.')).toBeTruthy();
  for (const end of ['2099-04-01T10:00', '2099-04-01T09:59']) {
    enter('2099-04-01T10:00', end); submit();
    expect(screen.getByText('End time must be after start time.')).toBeTruthy();
  }
  expect(fetchMock).toHaveBeenCalledTimes(1);
});

it('sends a valid slot once while pending and preserves inputs on an API error', async () => {
  let finish;
  const pending = new Promise(resolve => { finish = resolve; });
  const fetchMock = vi.spyOn(globalThis, 'fetch').mockImplementation((url, options) =>
    options?.method === 'POST' ? pending : Promise.resolve(response([])));
  render(<AvailabilityManager />);
  await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
  enter('2099-04-01T10:00', '2099-04-01T10:30');
  const form = screen.getByLabelText('Start').closest('form');
  fireEvent.submit(form); fireEvent.submit(form);
  expect(screen.getByRole('button', { name: 'Saving…' }).disabled).toBe(true);
  expect(fetchMock).toHaveBeenCalledTimes(2);
  expect(JSON.parse(fetchMock.mock.calls[1][1].body)).toEqual({ startTime: '2099-04-01T10:00:00', endTime: '2099-04-01T10:30:00' });
  finish(response({ message: 'This time overlaps an existing availability slot.' }, 409));
  expect((await screen.findByRole('alert')).textContent).toContain('This time overlaps an existing availability slot.');
  expect(screen.getByLabelText('Start').value).toBe('2099-04-01T10:00');
  expect(screen.getByLabelText('End').value).toBe('2099-04-01T10:30');
});

it('validates edits and displays a backend validation message', async () => {
  const slot = { id: 4, startTime: '2099-04-01T10:00:00', endTime: '2099-04-01T10:30:00' };
  const fetchMock = vi.spyOn(globalThis, 'fetch').mockImplementation((url, options) =>
    Promise.resolve(options?.method === 'PUT' ? response({ message: 'Start time must be in the future.' }, 400) : response([slot])));
  render(<AvailabilityManager />);
  fireEvent.click(await screen.findByRole('button', { name: 'Edit' }));
  fireEvent.change(screen.getByLabelText('End'), { target: { value: '2099-04-01T10:00' } });
  fireEvent.click(screen.getByRole('button', { name: 'Save changes' }));
  expect(screen.getByText('End time must be after start time.')).toBeTruthy();
  fireEvent.change(screen.getByLabelText('End'), { target: { value: '2099-04-01T10:45' } });
  fireEvent.click(screen.getByRole('button', { name: 'Save changes' }));
  expect((await screen.findByRole('alert')).textContent).toContain('Start time must be in the future.');
  expect(fetchMock).toHaveBeenCalledWith('/api/doctors/me/availability/4', expect.objectContaining({ method: 'PUT' }));
  expect(screen.getByLabelText('End').value).toBe('2099-04-01T10:45');
});
