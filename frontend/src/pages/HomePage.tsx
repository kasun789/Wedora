import BackendStatus from '../components/BackendStatus'

export default function HomePage() {
  return (
    <section className="mx-auto max-w-4xl px-6 py-20 text-center sm:py-28">
      <p className="mb-4 text-xs uppercase tracking-[0.3em] text-gold">Wedding invitations, reimagined</p>
      <h1 className="font-display text-4xl leading-tight text-rose-deep sm:text-6xl">
        Beautiful digital invitations for your special day
      </h1>
      <p className="mx-auto mt-6 max-w-2xl text-lg text-ink/70">
        Wedora helps couples share their story, manage guests and collect RSVPs, all in one elegant place.
      </p>
      <div className="mt-12 flex justify-center">
        <BackendStatus />
      </div>
    </section>
  )
}
