import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'

import { fetchStatus } from './status-api.js'
import { StatusPanel } from './StatusPanel.jsx'

const up = { api: 'UP', database: 'UP', version: 'abc1234', serverTime: '2026-12-09T10:00:00Z' }

function mockFetch(handler) {
  const mock = vi.fn(async (url) => handler(url))
  vi.stubGlobal('fetch', mock)
  return mock
}

function renderPanel() {
  render(
    <QueryClientProvider client={new QueryClient()}>
      <StatusPanel />
    </QueryClientProvider>,
  )
}

afterEach(() => vi.unstubAllGlobals())

describe('fetchStatus', () => {
  it('wakes the API directly before using the proxy', async () => {
    const mock = mockFetch(() => Response.json(up))
    await fetchStatus('https://api.example.test')
    expect(mock.mock.calls.map(([url]) => url)).toEqual(['https://api.example.test/health', '/api/v1/status'])
  })

  it('skips the wake-up call when no API address is set', async () => {
    const mock = mockFetch(() => Response.json(up))
    await fetchStatus('')
    expect(mock).toHaveBeenCalledTimes(1)
  })

  it('rejects when the database is down', async () => {
    mockFetch(() => Response.json({ ...up, database: 'DOWN' }, { status: 503 }))
    await expect(fetchStatus('')).rejects.toThrow('503')
  })

  it('rejects an unexpected response', async () => {
    mockFetch(() => Response.json({ hello: 'world' }))
    await expect(fetchStatus('')).rejects.toThrow()
  })
})

describe('StatusPanel', () => {
  it('shows the running state', async () => {
    mockFetch(() => Response.json(up))
    renderPanel()
    expect(await screen.findByRole('heading', { name: 'Everything is running' })).toBeInTheDocument()
    expect(screen.getByText('abc1234')).toBeInTheDocument()
  })

  it('explains the wait while the server is asleep', async () => {
    mockFetch(() => Promise.reject(new TypeError('Failed to fetch')))
    renderPanel()
    expect(screen.getByRole('heading', { name: 'Connecting to the server' })).toBeInTheDocument()
    expect(await screen.findByRole('heading', { name: 'Waking the server' }, { timeout: 4_500 })).toBeInTheDocument()
  })

  it('offers a retry after giving up, and recovers', async () => {
    let working = false
    mockFetch(() => (working ? Response.json(up) : Promise.reject(new TypeError('Failed to fetch'))))
    const clock = vi.spyOn(Date, 'now')
    const realNow = performance.timeOrigin + performance.now()
    clock.mockReturnValueOnce(realNow).mockReturnValue(realNow + 300_000)

    renderPanel()
    const button = await screen.findByRole('button', { name: 'Try again' })
    clock.mockRestore()
    working = true
    button.click()
    expect(await screen.findByRole('heading', { name: 'Everything is running' })).toBeInTheDocument()
  })
})
