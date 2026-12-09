import { useQuery } from '@tanstack/react-query'
import { useEffect, useState } from 'react'

import { fetchStatus } from './status-api.js'

const RETRY_EVERY_MS = 3_000
const GIVE_UP_AFTER_MS = 240_000
// A server that is already awake answers sooner than this, so don't claim it was asleep.
const ASSUME_ASLEEP_AFTER_S = 3

export function StatusPanel() {
  const [startedAt, setStartedAt] = useState(() => Date.now())
  const { data, isError, refetch } = useQuery({
    queryKey: ['status'],
    queryFn: () => fetchStatus(),
    retry: () => Date.now() - startedAt < GIVE_UP_AFTER_MS,
    retryDelay: RETRY_EVERY_MS,
    refetchOnWindowFocus: false,
  })

  function tryAgain() {
    setStartedAt(Date.now())
    refetch()
  }

  return (
    <section aria-labelledby="status-title" aria-live="polite" className="rounded-xl border border-line bg-surface p-6">
      {data ? <Ready status={data} /> : isError ? <Failed onRetry={tryAgain} /> : <Waking startedAt={startedAt} />}
    </section>
  )
}

function Ready({ status }) {
  return (
    <>
      <Title tone="text-good">Everything is running</Title>
      <dl className="mt-5 divide-y divide-line border-y border-line">
        <Row label="Server" value="Running" />
        <Row label="Database" value="Connected" />
        <Row label="Version" value={status.version} />
      </dl>
    </>
  )
}

function Waking({ startedAt }) {
  const seconds = useSecondsSince(startedAt)
  if (seconds < ASSUME_ASLEEP_AFTER_S) return <Title tone="text-ink-soft">Connecting to the server</Title>

  return (
    <>
      <Title tone="text-wait">Waking the server</Title>
      <p className="mt-3 leading-relaxed text-ink-soft">
        This demo runs on free hosting that sleeps when nobody is using it. The first visit can take a minute or two.
      </p>
      {/* Hidden from screen readers so the count is not announced every second. */}
      <p aria-hidden="true" className="mt-5 text-3xl font-semibold tabular-nums">
        {seconds}s
      </p>
    </>
  )
}

function Failed({ onRetry }) {
  return (
    <>
      <Title tone="text-bad">The server didn’t respond</Title>
      <p className="mt-3 leading-relaxed text-ink-soft">
        It may be restarting or over its free limit. Wait a moment, then try again.
      </p>
      <button
        type="button"
        onClick={onRetry}
        className="mt-5 min-h-11 cursor-pointer rounded-lg bg-brand px-5 font-medium text-on-brand hover:opacity-90"
      >
        Try again
      </button>
    </>
  )
}

function Title({ tone, children }) {
  return (
    <h2 id="status-title" className={`text-xl font-semibold ${tone}`}>
      {children}
    </h2>
  )
}

function Row({ label, value }) {
  return (
    <div className="flex justify-between gap-4 py-3">
      <dt className="text-ink-soft">{label}</dt>
      <dd className="font-medium tabular-nums">{value}</dd>
    </div>
  )
}

function useSecondsSince(startedAt) {
  const [now, setNow] = useState(() => Date.now())
  useEffect(() => {
    const timer = setInterval(() => setNow(Date.now()), 1_000)
    return () => clearInterval(timer)
  }, [])
  return Math.max(0, Math.floor((now - startedAt) / 1_000))
}
