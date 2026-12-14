import { createContext, useContext, useState, type ReactNode } from 'react'
import { useAuth } from './auth'
import type { LiveNotification } from './types'
import { useLiveNotifications, type ConnectionState } from './useLiveNotifications'

interface LiveState {
  events: LiveNotification[]
  state: ConnectionState
  /** Increments on every new event so pages can refetch balances and history. */
  version: number
}

const LiveContext = createContext<LiveState>({ events: [], state: 'offline', version: 0 })

export function LiveProvider({ children }: { children: ReactNode }) {
  const { token } = useAuth()
  const [version, setVersion] = useState(0)
  const { events, state } = useLiveNotifications(token, () => setVersion((v) => v + 1))
  return <LiveContext.Provider value={{ events, state, version }}>{children}</LiveContext.Provider>
}

export const useLive = () => useContext(LiveContext)
