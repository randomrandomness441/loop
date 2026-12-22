import { useEffect, useRef, useState } from 'react'
import { api } from './api'
import { formatDay, formatTime } from './time'
import { expiredMessage } from './messages'
import TimerBox from './TimerBox'

const NOT_BOOKED = 'Your payment time is up and the slot was not booked. If you were charged, you will be refunded.'

// The slot goes HELD -> PAYING -> BOOKED while this screen is open.
// The slot and its countdown belong to the clinic page, which shows the same timer.
// onBack() leaves but keeps the slot. onTimeUp() ends it when the countdown reaches zero.
// onDone(message) means the slot is booked or no longer ours.
export default function PaymentScreen({
  slot,
  setSlot,
  secondsLeft,
  startCountdown,
  paymentLost,
  setPaymentLost,
  userId,
  clinic,
  onBack,
  onTimeUp,
  onDone,
}) {
  const [busy, setBusy] = useState(false) // true while a request runs
  const [error, setError] = useState(null)
  const [unknown, setUnknown] = useState(false) // true when we could not find out what happened
  const heading = useRef(null)

  const expired = secondsLeft === 0
  const booked = slot.status === 'BOOKED'
  const paying = slot.status === 'PAYING'

  // Moves keyboard and screen reader users to the new content.
  useEffect(() => {
    heading.current.focus()
  }, [slot.status])

  // Time is up. While a request runs or its result is unknown, do nothing:
  // this runs again as soon as that changes.
  useEffect(() => {
    if (!expired || busy || unknown || booked) return
    if (paymentLost) checkSlot(true)
    else onTimeUp()
  })

  async function startPayment() {
    setBusy(true)
    setError(null)
    try {
      const newSlot = await api(`/slots/${slot.id}/payment/start`, { method: 'POST', userId })
      setSlot(newSlot)
      startCountdown(newSlot.secondsLeft)
    } catch (problem) {
      await handleProblem(problem, paymentLost)
    }
    setBusy(false)
  }

  async function finishPayment(success) {
    setBusy(true)
    setError(null)
    try {
      // The countdown is not touched here: a failed payment never adds time.
      setSlot(await api(`/slots/${slot.id}/payment/finish`, { method: 'POST', body: { success }, userId }))
    } catch (problem) {
      if (problem.status !== 409) setPaymentLost(true)
      await handleProblem(problem, true)
    }
    setBusy(false)
  }

  async function handleProblem(problem, mayBeCharged) {
    if (problem.status === 409) {
      onDone(problem.message)
    } else {
      setError(problem.message)
      await checkSlot(mayBeCharged)
    }
  }

  // Asks the server what happened to the slot. mayBeCharged: a payment answer was lost.
  async function checkSlot(mayBeCharged) {
    setBusy(true)
    setUnknown(false)
    try {
      const newSlot = await api(`/slots/${slot.id}`, { userId })
      if (newSlot.mine) {
        setSlot(newSlot)
        if (newSlot.status !== slot.status) setError(null) // the request did work
        startCountdown(newSlot.secondsLeft)
      } else {
        onDone(mayBeCharged ? NOT_BOOKED : expiredMessage(slot))
      }
    } catch {
      setUnknown(true)
    }
    setBusy(false)
  }

  const details = (
    <dl className="details">
      <dt>Clinic</dt>
      <dd>
        {clinic.name}, {clinic.address}
      </dd>
      <dt>Doctor</dt>
      <dd>
        {slot.doctor.name}, {slot.doctor.specialty}
      </dd>
      <dt>Day</dt>
      <dd>{formatDay(slot.startsAt, slot.timeZone)}</dd>
      <dt>Time</dt>
      <dd>
        {formatTime(slot.startsAt, slot.timeZone)} - {formatTime(slot.endsAt, slot.timeZone)} ({slot.timeZone})
      </dd>
    </dl>
  )

  if (booked) {
    return (
      <section className="card">
        <h1 className="success-text" ref={heading} tabIndex={-1}>
          Slot booked
        </h1>
        {details}
        <button onClick={() => onDone()}>Back to clinic</button>
      </section>
    )
  }

  return (
    <section className="card">
      <h1 ref={heading} tabIndex={-1}>
        {paying ? 'Payment' : 'Confirm your slot'}
      </h1>
      <TimerBox slot={slot} secondsLeft={secondsLeft} />
      {details}

      <Notice slot={slot} busy={busy} unknown={unknown} error={error} />

      {unknown && (
        <button className="primary" onClick={() => checkSlot(paymentLost)}>
          Check again
        </button>
      )}
      {!unknown && !paying && (
        <button className="primary" disabled={busy} onClick={startPayment}>
          Pay now
        </button>
      )}
      {!unknown && paying && (
        <fieldset disabled={busy}>
          <legend>Mock payment: no real money is taken</legend>
          <button className="primary" onClick={() => finishPayment(true)}>
            Payment succeeds
          </button>
          <button onClick={() => finishPayment(false)}>Payment fails</button>
        </fieldset>
      )}

      <p>
        <button className="link" disabled={busy} onClick={expired ? () => onDone() : onBack}>
          Back to slots (this slot stays yours until the time runs out)
        </button>
      </p>
    </section>
  )
}

// The one message that fits the current situation, if any.
function Notice({ slot, busy, unknown, error }) {
  if (busy) {
    return <p role="status">{slot.status === 'PAYING' ? 'Confirming your payment...' : 'Please wait...'}</p>
  }

  let text = null
  if (unknown) text = 'Cannot reach the server, so we do not know yet what happened. Please check again.'
  else if (slot.paymentStatus === 'FAILED') text = 'Payment failed. You can try again.'
  else if (error) text = 'The slot is not booked yet. Please try again.'

  if (!text) return null
  return (
    <p className="message error" role="alert">
      {!unknown && error && (
        <>
          {error}
          <br />
        </>
      )}
      {text}
    </p>
  )
}
