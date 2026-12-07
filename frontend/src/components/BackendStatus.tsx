import { useBackendHealth, type BackendStatus as Status } from '../hooks/useBackendHealth'

const STYLES: Record<Status, { label: string; dot: string }> = {
  CHECKING: { label: 'Checking backend…', dot: 'bg-gold animate-pulse' },
  UP: { label: 'Backend connected', dot: 'bg-emerald-500' },
  DOWN: { label: 'Backend reports a problem', dot: 'bg-red-500' },
  OUT_OF_SERVICE: { label: 'Backend out of service', dot: 'bg-red-500' },
  UNKNOWN: { label: 'Backend status unknown', dot: 'bg-gold' },
  UNREACHABLE: { label: 'Backend unreachable', dot: 'bg-red-500' },
}

export default function BackendStatus() {
  const status = useBackendHealth()
  const { label, dot } = STYLES[status]

  return (
    <div
      role="status"
      className="inline-flex items-center gap-3 rounded-full border border-gold/40 bg-white/60 px-5 py-2 text-sm shadow-sm"
    >
      <span className={`h-2.5 w-2.5 rounded-full ${dot}`} />
      {label}
    </div>
  )
}
