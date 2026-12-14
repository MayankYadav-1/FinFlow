import { useCallback, useEffect, useState, type FormEvent } from 'react'
import { Link, useParams } from 'react-router-dom'
import { api } from '../api'
import { useToken } from '../auth'
import TransactionTable from '../components/TransactionTable'
import { isValidAmount, money } from '../format'
import { useLive } from '../LiveContext'
import type { Account, Transaction } from '../types'

export default function AccountPage() {
  const { id = '' } = useParams()
  const token = useToken()
  const { version } = useLive()
  const [account, setAccount] = useState<Account | null>(null)
  const [rows, setRows] = useState<Transaction[]>([])
  const [error, setError] = useState<string | null>(null)
  const [amount, setAmount] = useState('')
  const [busy, setBusy] = useState(false)
  const [notice, setNotice] = useState<string | null>(null)

  const load = useCallback(async () => {
    try {
      const [acc, txs] = await Promise.all([api.getAccount(token, id), api.transactions(token, id)])
      setAccount(acc)
      setRows(txs)
      setError(null)
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Could not load account')
    }
  }, [token, id])

  useEffect(() => {
    void load()
  }, [load, version])

  async function deposit(e: FormEvent) {
    e.preventDefault()
    setNotice(null)
    if (!isValidAmount(amount)) {
      setError('Enter a positive amount with at most 2 decimal places.')
      return
    }
    setBusy(true)
    try {
      await api.deposit(token, id, amount.trim())
      setAmount('')
      setNotice('Deposit completed.')
      await load()
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Deposit failed')
    } finally {
      setBusy(false)
    }
  }

  if (error && !account) {
    return (
      <section>
        <p className="error">{error}</p>
        <Link to="/">← Back to accounts</Link>
      </section>
    )
  }
  if (!account) return <p className="muted">Loading…</p>

  return (
    <section>
      <Link to="/" className="muted small">← All accounts</Link>
      <div className="page-head">
        <div>
          <h1>{account.accountNumber}</h1>
          <p className="balance big">{money(account.balance, account.currency)}</p>
        </div>
        <Link to={`/transfer?from=${account.id}`} className="button">Transfer from here</Link>
      </div>

      <form className="card inline-form" onSubmit={deposit}>
        <label>
          Deposit amount ({account.currency})
          <input
            inputMode="decimal"
            placeholder="1000.00"
            value={amount}
            onChange={(e) => setAmount(e.target.value)}
          />
        </label>
        <button className="primary" disabled={busy}>{busy ? 'Depositing…' : 'Deposit'}</button>
      </form>
      {error && <p className="error">{error}</p>}
      {notice && <p className="success">{notice}</p>}

      <h2>Recent transactions</h2>
      <p className="muted small">Latest 50, newest first.</p>
      <TransactionTable accountId={account.id} rows={rows} />
    </section>
  )
}
