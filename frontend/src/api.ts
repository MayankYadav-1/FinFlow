import type { Account, Transaction, TransferResult } from './types'

export class ApiError extends Error {
  status: number
  constructor(status: number, message: string) {
    super(message)
    this.status = status
  }
}

let unauthorizedHandler: (() => void) | null = null

/** Called when the API rejects the token, so the app can log the user out. */
export function onUnauthorized(handler: () => void) {
  unauthorizedHandler = handler
}

async function request<T>(
  path: string,
  options: { method?: string; body?: unknown; token?: string | null; headers?: Record<string, string> } = {},
): Promise<T> {
  const headers: Record<string, string> = { ...options.headers }
  if (options.body !== undefined) headers['Content-Type'] = 'application/json'
  if (options.token) headers.Authorization = `Bearer ${options.token}`

  const response = await fetch(path, {
    method: options.method ?? 'GET',
    headers,
    body: options.body === undefined ? undefined : JSON.stringify(options.body),
  })

  if (response.status === 401 || response.status === 403) {
    if (options.token) unauthorizedHandler?.()
    throw new ApiError(response.status, 'Your session has ended. Please log in again.')
  }

  const text = await response.text()
  const data = text ? JSON.parse(text) : null

  if (!response.ok) {
    const message =
      response.status === 429
        ? 'Too many transfers in a short time. Wait a minute and try again.'
        : (data?.error ?? `Request failed (${response.status})`)
    throw new ApiError(response.status, message)
  }
  return data as T
}

export const api = {
  register: (email: string, password: string) =>
    request<{ id: string; email: string }>('/api/auth/register', {
      method: 'POST',
      body: { email, password },
    }),

  login: (email: string, password: string) =>
    request<{ accessToken: string }>('/api/auth/login', {
      method: 'POST',
      body: { email, password },
    }),

  listAccounts: (token: string) => request<Account[]>('/api/accounts', { token }),

  getAccount: (token: string, id: string) => request<Account>(`/api/accounts/${id}`, { token }),

  createAccount: (token: string) => request<Account>('/api/accounts', { method: 'POST', token }),

  deposit: (token: string, id: string, amount: string) =>
    request<TransferResult>(`/api/accounts/${id}/deposit`, {
      method: 'POST',
      token,
      body: { amount },
    }),

  transactions: (token: string, accountId: string) =>
    request<Transaction[]>(`/api/transactions/account/${accountId}`, { token }),

  transfer: (
    token: string,
    idempotencyKey: string,
    body: { sourceAccountId: string; destinationAccountId: string; amount: string; reference: string },
  ) =>
    request<TransferResult>('/api/transfers', {
      method: 'POST',
      token,
      body,
      headers: { 'Idempotency-Key': idempotencyKey },
    }),
}
