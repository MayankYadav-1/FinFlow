export interface Account {
  id: string
  accountNumber: string
  currency: string
  balance: number
}

export interface Transaction {
  id: string
  sourceAccountId: string | null
  destinationAccountId: string | null
  type: 'DEPOSIT' | 'TRANSFER'
  status: 'COMPLETED' | 'FAILED'
  amount: number
  currency: string
  reference: string | null
  createdAt: string
}

export interface TransferResult {
  id: string
  status: string
  amount: number
  currency: string
}

export interface LiveNotification {
  eventId: string
  transactionId: string
  eventType: string
  amount: number
  currency: string
  timestamp: string
}
