import { NavLink, Outlet } from 'react-router-dom'
import { useAuth } from '../auth'
import { dateTime, money, shortId } from '../format'
import { useLive } from '../LiveContext'

export default function Layout() {
  const { email, logout } = useAuth()
  const { events, state } = useLive()

  return (
    <div className="shell">
      <header className="topbar">
        <div className="brand">
          <img src="/favicon.svg" alt="" width={26} height={26} />
          FinFlow
        </div>
        <nav>
          <NavLink to="/" end>Accounts</NavLink>
          <NavLink to="/transfer">Transfer</NavLink>
        </nav>
        <div className="user">
          <span>{email}</span>
          <button className="link" onClick={logout}>Log out</button>
        </div>
      </header>

      <div className="content">
        <main>
          <Outlet />
        </main>

        <aside className="feed">
          <div className="feed-head">
            <h3>Live events</h3>
            <span className={`dot ${state}`} title={`WebSocket: ${state}`}>{state}</span>
          </div>
          <p className="muted small">
            Pushed over WebSocket after each Kafka event is processed.
          </p>
          {events.length === 0 ? (
            <p className="muted small">No events yet. Make a deposit or transfer.</p>
          ) : (
            <ul>
              {events.map((e) => (
                <li key={e.eventId}>
                  <strong>{e.eventType.replace(/_/g, ' ').toLowerCase()}</strong>
                  <span>{money(e.amount, e.currency)}</span>
                  <span className="muted small">
                    tx {shortId(e.transactionId)} · {dateTime(e.timestamp)}
                  </span>
                </li>
              ))}
            </ul>
          )}
        </aside>
      </div>
    </div>
  )
}
