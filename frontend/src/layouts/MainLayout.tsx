import { Link, Outlet } from 'react-router-dom'

export default function MainLayout() {
  return (
    <div className="flex min-h-screen flex-col">
      <header className="border-b border-gold/30">
        <div className="mx-auto flex max-w-6xl items-center justify-between px-6 py-5">
          <Link to="/" className="font-display text-2xl tracking-wide text-rose-deep">
            Wedora
          </Link>
          <span className="text-xs uppercase tracking-[0.25em] text-gold">Digital invitations</span>
        </div>
      </header>
      <main className="flex-1">
        <Outlet />
      </main>
      <footer className="border-t border-gold/30 py-6 text-center text-sm text-ink/60">
        © {new Date().getFullYear()} Wedora
      </footer>
    </div>
  )
}
