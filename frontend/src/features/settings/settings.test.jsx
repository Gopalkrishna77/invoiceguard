import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it } from 'vitest'

import { accountantMe, mockApi, organization, ownerMe, reference, renderRoute } from '../../test/render.jsx'

describe('tax codes', () => {
  it('adds up the parts exactly and sends them to the server', async () => {
    document.cookie = 'XSRF-TOKEN=t; path=/'
    const calls = mockApi({
      'GET /api/v1/auth/me': ownerMe,
      'GET /api/v1/tax-codes?includeArchived=false': [],
      'POST /api/v1/tax-codes': { id: 't1' },
    })
    renderRoute('/settings/tax')
    await userEvent.click(await screen.findByRole('button', { name: 'New tax code' }))
    await userEvent.type(screen.getByLabelText(/^Name/), 'Odd tax')
    await userEvent.type(screen.getByLabelText('Part 1 name'), 'A')
    await userEvent.type(screen.getByLabelText('Rate %'), '0.1')
    await userEvent.click(screen.getByRole('button', { name: 'Add a part' }))
    await userEvent.type(screen.getByLabelText('Part 2 name'), 'B')
    await userEvent.type(screen.getAllByLabelText('Rate %')[1], '0.2')
    // Floating point would say 0.30000000000000004.
    expect(screen.getByText('0.3%')).toBeInTheDocument()

    await userEvent.click(screen.getByRole('button', { name: 'Add tax code' }))
    await waitFor(() => expect(calls.some((c) => c.key === 'POST /api/v1/tax-codes')).toBe(true))
    expect(calls.find((c) => c.key === 'POST /api/v1/tax-codes').body.components).toEqual([
      { name: 'A', rate: '0.1' },
      { name: 'B', rate: '0.2' },
    ])
  })

  it('rejects rates over 100 before calling the server', async () => {
    const calls = mockApi({ 'GET /api/v1/auth/me': ownerMe, 'GET /api/v1/tax-codes?includeArchived=false': [] })
    renderRoute('/settings/tax')
    await userEvent.click(await screen.findByRole('button', { name: 'New tax code' }))
    await userEvent.type(screen.getByLabelText(/^Name/), 'Too much')
    await userEvent.type(screen.getByLabelText('Part 1 name'), 'X')
    await userEvent.type(screen.getByLabelText('Rate %'), '150')
    await userEvent.click(screen.getByRole('button', { name: 'Add tax code' }))
    expect(await screen.findByText('Use a rate from 0 to 100.')).toBeInTheDocument()
    expect(calls.some((c) => c.key.startsWith('POST'))).toBe(false)
  })
})

describe('organisation settings', () => {
  it('is read-only for roles that cannot change settings', async () => {
    mockApi({
      'GET /api/v1/auth/me': accountantMe,
      'GET /api/v1/organization': organization,
      'GET /api/v1/reference': reference,
    })
    renderRoute('/settings/organization')
    expect(await screen.findByLabelText('Trading name')).toBeDisabled()
    expect(screen.queryByRole('button', { name: 'Save changes' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Upload logo/ })).not.toBeInTheDocument()
  })

  it('treats empty payment terms as a mistake, not zero days', async () => {
    const calls = mockApi({
      'GET /api/v1/auth/me': ownerMe,
      'GET /api/v1/organization': organization,
      'GET /api/v1/reference': reference,
    })
    renderRoute('/settings/organization')
    await userEvent.clear(await screen.findByLabelText(/^Payment terms/))
    await userEvent.click(screen.getByRole('button', { name: 'Save changes' }))
    expect(await screen.findByText('Enter a whole number of days.')).toBeInTheDocument()
    expect(calls.some((c) => c.key.startsWith('PUT'))).toBe(false)
  })
})
