import { useEffect, useState } from 'react'
import { fetchBackendHealth } from '../services/healthService'
import type { HealthState } from '../types/health'

export type BackendStatus = HealthState | 'CHECKING' | 'UNREACHABLE'

export function useBackendHealth(): BackendStatus {
  const [status, setStatus] = useState<BackendStatus>('CHECKING')

  useEffect(() => {
    let cancelled = false
    fetchBackendHealth()
      .then((health) => !cancelled && setStatus(health.status))
      .catch(() => !cancelled && setStatus('UNREACHABLE'))
    return () => {
      cancelled = true
    }
  }, [])

  return status
}
