import { useEffect, useState, type FormEvent } from 'react'
import { Link, useSearchParams } from 'react-router-dom'
import { api } from '../api'
import { useToken } from '../auth'
import { isValidAmount, money, shortId } from '../format'
import { useLive } from '../LiveContext'
import type { Account, TransferResult } from '../types'

interface Attempt {
  key: string
  result?: TransferResult
  error?: string
}

export default function TransferPage() {
  const token = useToken()
  const { version } = useLive()
  const [params] = useSearchParams()
  const [accounts, setAccounts] = useState<Account[]>([])
  const [source, setSource] = useState(params.get('from') ?? '')
  const [destination, setDestination] = useState('')
  const [amount, setAmount] = useState('')
  const [reference, setReference] = useState('')
  // One key per transfer the user intends to make. Retrying reuses it,
  // so the backend returns the original transaction instead of moving money twice.
  const [idempotencyKey, setIdempotencyKey] = useState(() => crypto.randomUUID())
  const [attempts, setAttempts] = useState<Attempt[]>([])
  const [error, setError] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)

  useEffect(() => {
    api.listAccounts(token).then(setAccounts).catch((err) => setError(err.message))
  }, [token, version])

  const sourceAccount = accounts.find((a) => a.id === source)
  const submitted = attempts.some((a) => a.key === idempotencyKey && a.result)

  async function send(e?: FormEvent) {
    e?.preventDefault()
    setError(null)
    if (!source || !destination.trim()) return setError('Choose a source and a destination account.')
    if (source === destination.trim()) return setError('Source and destination must be different.')
    if (!isValidAmount(amount)) return setError('Enter a positive amount with at most 2 decimal places.')

    setBusy(true)
    const key = idempotencyKey
    try {
      const result = await api.transfer(token, key, {
        sourceAccountId: source,
        destinationAccountId: destination.trim(),
        amount: amount.trim(),
        reference: reference.trim(),
      })
      setAttempts((prev) => [{ key, result }, ...prev])
    } catch (err) {
      setAttempts((prev) => [{ key, error: err instanceof Error ? err.message : 'Transfer failed' }, ...prev])
    } finally {
      setBusy(false)
      api.listAccounts(token).then(setAccounts).catch(() => {})
    }
  }

  function newTransfer() {
    setIdempotencyKey(crypto.randomUUID())
    setAmount('')
    setReference('')
    setAttempts([])
  }

  return (
    <section>
      <h1>Transfer money</h1>

      <form className="card form" onSubmit={send}>
        <label>
          From
          <select value={source} onChange={(e) => setSource(e.target.value)} disabled={submitted}>
            <option value="">Select an account</option>
            {accounts.map((a) => (
              <option key={a.id} value={a.id}>
                {a.accountNumber} · {money(a.balance, a.currency)}
              </option>
            ))}
          </select>
        </label>

        <label>
          To
          <select
            value={accounts.some((a) => a.id === destination) ? destination : ''}
            onChange={(e) => setDestination(e.target.value)}
            disabled={submitted}
          >
            <option value="">One of your accounts…</option>
            {accounts
              .filter((a) => a.id !== source)
              .map((a) => (
                <option key={a.id} value={a.id}>{a.accountNumber}</option>
              ))}
          </select>
          <input
            placeholder="…or paste any account ID"
            value={destination}
            onChange={(e) => setDestination(e.target.value)}
            disabled={submitted}
          />
        </label>

        <div className="row">
          <label>
            Amount {sourceAccount && `(${sourceAccount.currency})`}
            <input
              inputMode="decimal"
              placeholder="500.00"
              value={amount}
              onChange={(e) => setAmount(e.target.value)}
              disabled={submitted}
            />
          </label>
          <label>
            Reference (optional)
            <input value={reference} onChange={(e) => setReference(e.target.value)} disabled={submitted} />
          </label>
        </div>

        <div className="key-box">
          <span className="muted small">Idempotency-Key</span>
          <code>{idempotencyKey}</code>
        </div>

        {error && <p className="error">{error}</p>}

        {!submitted ? (
          <button className="primary" disabled={busy}>{busy ? 'Sending…' : 'Send transfer'}</button>
        ) : (
          <div className="actions">
            <button type="button" onClick={() => send()} disabled={busy}>
              Send again with the same key
            </button>
            <button type="button" className="primary" onClick={newTransfer}>New transfer</button>
          </div>
        )}
      </form>

      {attempts.length > 0 && (
        <div className="card">
          <h3>Attempts</h3>
          <p className="muted small">
            Sending the same request again with the same key returns the original transaction. The
            balance only changes once.
          </p>
          <ol className="attempts">
            {attempts.map((a, i) => (
              <li key={i}>
                {a.result ? (
                  <>
                    <span className="badge completed">{a.result.status.toLowerCase()}</span> transaction{' '}
                    <code>{shortId(a.result.id)}</code> · {money(a.result.amount, a.result.currency)}
                  </>
                ) : (
                  <>
                    <span className="badge failed">error</span> {a.error}
                  </>
                )}
              </li>
            ))}
          </ol>
          {sourceAccount && (
            <p className="small">
              Source balance now: <strong>{money(sourceAccount.balance, sourceAccount.currency)}</strong>{' '}
              · <Link to={`/accounts/${sourceAccount.id}`}>view history</Link>
            </p>
          )}
        </div>
      )}
    </section>
  )
}
