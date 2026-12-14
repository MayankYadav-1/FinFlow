import { useCallback, useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { api } from '../api'
import { useToken } from '../auth'
import { money } from '../format'
import { useLive } from '../LiveContext'
import type { Account } from '../types'

export default function DashboardPage() {
  const token = useToken()
  const { version } = useLive()
  const [accounts, setAccounts] = useState<Account[] | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [creating, setCreating] = useState(false)

  const load = useCallback(async () => {
    try {
      setAccounts(await api.listAccounts(token))
      setError(null)
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Could not load accounts')
    }
  }, [token])

  useEffect(() => {
    void load()
  }, [load, version])

  async function createAccount() {
    setCreating(true)
    try {
      await api.createAccount(token)
      await load()
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Could not create account')
    } finally {
      setCreating(false)
    }
  }

  const total = accounts?.reduce((sum, a) => sum + a.balance, 0) ?? 0

  return (
    <section>
      <div className="page-head">
        <div>
          <h1>Your accounts</h1>
          {accounts && accounts.length > 0 && (
            <p className="muted">Total balance {money(total)}</p>
          )}
        </div>
        <button className="primary" onClick={createAccount} disabled={creating}>
          {creating ? 'Opening…' : '+ Open account'}
        </button>
      </div>

      {error && <p className="error">{error}</p>}
      {accounts === null && !error && <p className="muted">Loading…</p>}

      {accounts?.length === 0 && (
        <div className="card empty">
          <p>You don't have an account yet.</p>
          <p className="muted small">Open two accounts to try deposits and transfers between them.</p>
        </div>
      )}

      <div className="grid">
        {accounts?.map((a) => (
          <Link to={`/accounts/${a.id}`} key={a.id} className="card account-card">
            <span className="muted small">{a.accountNumber}</span>
            <span className="balance">{money(a.balance, a.currency)}</span>
            <span className="muted small">{a.currency} · view history →</span>
          </Link>
        ))}
      </div>
    </section>
  )
}
