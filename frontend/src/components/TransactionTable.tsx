import { dateTime, money, shortId } from '../format'
import type { Transaction } from '../types'

export default function TransactionTable({ accountId, rows }: { accountId: string; rows: Transaction[] }) {
  if (rows.length === 0) return <p className="muted">No transactions yet.</p>

  return (
    <table>
      <thead>
        <tr>
          <th>When</th>
          <th>Type</th>
          <th>Details</th>
          <th>Status</th>
          <th className="right">Amount</th>
        </tr>
      </thead>
      <tbody>
        {rows.map((t) => {
          const incoming = t.destinationAccountId === accountId
          const detail =
            t.type === 'DEPOSIT'
              ? 'Cash deposit'
              : incoming
                ? `From ${shortId(t.sourceAccountId)}`
                : `To ${shortId(t.destinationAccountId)}`
          return (
            <tr key={t.id}>
              <td>{dateTime(t.createdAt)}</td>
              <td>{t.type === 'DEPOSIT' ? 'Deposit' : 'Transfer'}</td>
              <td>
                {detail}
                {t.reference && <span className="muted small"> · {t.reference}</span>}
              </td>
              <td>
                <span className={`badge ${t.status.toLowerCase()}`}>{t.status.toLowerCase()}</span>
              </td>
              <td className={`right ${incoming ? 'credit' : 'debit'}`}>
                {incoming ? '+' : '−'}
                {money(t.amount, t.currency)}
              </td>
            </tr>
          )
        })}
      </tbody>
    </table>
  )
}
