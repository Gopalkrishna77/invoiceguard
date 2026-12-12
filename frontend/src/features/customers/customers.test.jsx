import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it } from 'vitest'

import { mockApi, organization, ownerMe, problem, reference, renderRoute } from '../../test/render.jsx'

const salesMe = {
  ...ownerMe,
  role: 'SALES_MANAGER',
  permissions: ['EDIT_CUSTOMERS', 'EDIT_DRAFT_INVOICES', 'VIEW_REPORTS'],
}
const list = (items) => ({ items, totalItems: items.length, totalPages: 1 })
const northwind = {
  id: 'c1',
  displayName: 'Northwind Traders',
  email: 'accounts@northwind.test',
  city: 'Pune',
  countryCode: 'IN',
  currency: 'INR',
  accountManager: null,
  archived: false,
}

describe('customer list', () => {
  it('searches as you type and shows who manages each customer', async () => {
    const calls = mockApi({
      'GET /api/v1/auth/me': ownerMe,
      'GET /api/v1/customers?q=&archived=false&page=0&size=25': list([northwind]),
      'GET /api/v1/customers?q=north&archived=false&page=0&size=25': list([northwind]),
    })
    renderRoute('/customers')
    expect(await screen.findByText('Northwind Traders')).toBeInTheDocument()
    expect(screen.getByText('Unassigned')).toBeInTheDocument()

    await userEvent.type(screen.getByLabelText('Search customers'), 'north')
    await waitFor(() => expect(calls.some((c) => c.key.includes('q=north&'))).toBe(true))
  })

  it('tells sales managers they only see their own customers', async () => {
    mockApi({ 'GET /api/v1/auth/me': salesMe, 'GET /api/v1/customers?q=&archived=false&page=0&size=25': list([]) })
    renderRoute('/customers')
    expect(await screen.findByText('Customers assigned to you.')).toBeInTheDocument()
    expect(await screen.findByText('No customers yet')).toBeInTheDocument()
  })
})

describe('new customer form', () => {
  const handlers = (extra = {}) => ({
    'GET /api/v1/auth/me': ownerMe,
    'GET /api/v1/organization': organization,
    'GET /api/v1/reference': reference,
    'GET /api/v1/members?size=100': { items: [], totalItems: 0 },
    ...extra,
  })

  it('needs a name and defaults to the organisation’s currency', async () => {
    const calls = mockApi(handlers())
    renderRoute('/customers/new')
    expect(await screen.findByLabelText('Currency')).toHaveValue('INR')
    await userEvent.click(screen.getByRole('button', { name: 'Add customer' }))
    expect(await screen.findByText('Enter the customer’s name.')).toBeInTheDocument()
    expect(calls.some((c) => c.key === 'POST /api/v1/customers')).toBe(false)
  })

  it('sends contacts with the chosen billing contact, and shows server errors beside the field', async () => {
    document.cookie = 'XSRF-TOKEN=t; path=/'
    const calls = mockApi(
      handlers({
        'POST /api/v1/customers': problem(400, 'Some fields need attention.', {
          errors: [{ field: 'contacts[1].email', message: 'Enter a valid email address.' }],
        }),
      }),
    )
    renderRoute('/customers/new')
    await userEvent.type(await screen.findByLabelText('Name', { exact: true }), 'Northwind')
    await userEvent.click(screen.getByRole('button', { name: 'Add a contact' }))
    await userEvent.click(screen.getByRole('button', { name: 'Add a contact' }))
    // The customer's own name comes first, then one per contact.
    const [, firstContact, secondContact] = screen.getAllByLabelText('Name', { exact: true })
    await userEvent.type(firstContact, 'Priya Shah')
    await userEvent.type(secondContact, 'Rahul Rao')
    await userEvent.click(screen.getByRole('radio', { name: 'Contact 2 is the billing contact' }))
    await userEvent.click(screen.getByRole('button', { name: 'Add customer' }))

    await waitFor(() => expect(calls.some((c) => c.key === 'POST /api/v1/customers')).toBe(true))
    const body = calls.find((c) => c.key === 'POST /api/v1/customers').body
    expect(body.displayName).toBe('Northwind')
    expect(body.paymentTermsDays).toBeNull()
    expect(body.accountManagerId).toBeNull()
    expect(body.contacts.map((c) => [c.name, c.billing])).toEqual([
      ['Priya Shah', false],
      ['Rahul Rao', true],
    ])
    const secondEmail = screen.getAllByLabelText('Email', { exact: true })[2]
    await waitFor(() => expect(secondEmail).toHaveAttribute('aria-invalid', 'true'))
    expect(screen.getByText('Enter a valid email address.')).toBeInTheDocument()
  })
})
