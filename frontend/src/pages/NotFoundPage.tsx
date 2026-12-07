import { Link } from 'react-router-dom'

export default function NotFoundPage() {
  return (
    <section className="mx-auto max-w-xl px-6 py-24 text-center">
      <h1 className="font-display text-4xl text-rose-deep">Page not found</h1>
      <p className="mt-4 text-ink/70">The page you are looking for does not exist.</p>
      <Link to="/" className="mt-8 inline-block text-gold underline underline-offset-4">
        Back to home
      </Link>
    </section>
  )
}
