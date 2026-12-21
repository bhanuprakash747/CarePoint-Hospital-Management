import React from 'react';
import { afterEach, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { App, BillingTotals } from './main.jsx';

const response = body => ({ ok: true, status: 200, json: async () => body });
afterEach(() => { cleanup(); vi.restoreAllMocks(); localStorage.clear(); });

function setup(role) {
  localStorage.setItem('user', JSON.stringify({ id: 1, name: 'Test User', role }));
  let paid = false;
  const fetchMock = vi.spyOn(globalThis, 'fetch').mockImplementation(async (url, options) => {
    if (url === '/api/invoices/7/mark-paid' && options.method === 'PATCH') {
      paid = true;
      return response({ id: 7, paid: true });
    }
    if (url === '/api/invoices') return response([{ id: 7, amount: 125.50, paid, appointment: { patient: { name: 'Test Patient' } } }]);
    if (url === '/api/admin/dashboard') return response({});
    return response([]);
  });
  render(<App />);
  return fetchMock;
}

it('confirms offline payment, refreshes totals and removes the action', async () => {
  const fetchMock = setup('ADMIN');
  fireEvent.click(await screen.findByRole('button', { name: 'Billing' }));
  const mark = await screen.findByRole('button', { name: 'Mark as Paid' });
  const confirm = vi.spyOn(window, 'confirm').mockReturnValueOnce(false).mockReturnValueOnce(true);
  fireEvent.click(mark);
  expect(screen.getByText('Pending')).toBeTruthy();
  expect(fetchMock.mock.calls.filter(([url]) => url.includes('mark-paid'))).toHaveLength(0);
  fireEvent.click(mark);
  expect(await screen.findByText('Paid', { selector: '.payment-paid' })).toBeTruthy();
  await waitFor(() => expect(screen.queryByRole('button', { name: 'Mark as Paid' })).toBeNull());
  expect(confirm).toHaveBeenCalledTimes(2);
  expect(fetchMock.mock.calls.filter(([url]) => url.includes('mark-paid'))).toHaveLength(1);
  expect(screen.getByText('Outstanding')).toBeTruthy();
  expect(screen.getByText('Total billed')).toBeTruthy();
});

it('shows patient invoice status without a payment action', async () => {
  setup('PATIENT');
  fireEvent.click(await screen.findByRole('button', { name: 'Billing' }));
  expect(await screen.findByText('Pending')).toBeTruthy();
  expect(screen.queryByRole('button', { name: 'Mark as Paid' })).toBeNull();
});

it('moves the amount from outstanding to paid without changing billed totals', () => {
  const { rerender } = render(<BillingTotals invoices={[{ amount: 125.50, paid: false }]} />);
  const total = label => within(screen.getByText(label).parentElement).getByText(/₹/).textContent;
  expect(total('Total billed')).toContain('125.50');
  expect(total('Outstanding')).toContain('125.50');
  rerender(<BillingTotals invoices={[{ amount: 125.50, paid: true }]} />);
  expect(total('Total billed')).toContain('125.50');
  expect(total('Paid')).toContain('125.50');
  expect(total('Outstanding')).toContain('0.00');
});
