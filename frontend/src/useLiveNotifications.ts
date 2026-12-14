import { Client } from '@stomp/stompjs'
import { useEffect, useRef, useState } from 'react'
import type { LiveNotification } from './types'

export type ConnectionState = 'connecting' | 'live' | 'offline'

/**
 * Subscribes to FinFlow's STOMP endpoint for the logged-in user.
 * Delivery is at-least-once on the server, so duplicates are dropped by eventId.
 */
export function useLiveNotifications(token: string | null, onEvent?: (n: LiveNotification) => void) {
  const [events, setEvents] = useState<LiveNotification[]>([])
  const [state, setState] = useState<ConnectionState>('offline')
  const seen = useRef(new Set<string>())
  const handler = useRef(onEvent)
  handler.current = onEvent

  useEffect(() => {
    if (!token) return
    const protocol = window.location.protocol === 'https:' ? 'wss' : 'ws'
    const client = new Client({
      brokerURL: `${protocol}://${window.location.host}/ws`,
      connectHeaders: { Authorization: `Bearer ${token}` },
      reconnectDelay: 5000,
      onConnect: () => {
        setState('live')
        client.subscribe('/user/queue/transactions', (message) => {
          const event = JSON.parse(message.body) as LiveNotification
          if (seen.current.has(event.eventId)) return
          seen.current.add(event.eventId)
          setEvents((prev) => [event, ...prev].slice(0, 20))
          handler.current?.(event)
        })
      },
      onWebSocketClose: () => setState('offline'),
      onStompError: () => setState('offline'),
    })
    setState('connecting')
    client.activate()
    return () => {
      void client.deactivate()
    }
  }, [token])

  return { events, state }
}
