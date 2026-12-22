import { useEffect, useState } from 'react'
import { api } from './api'
import { ListStatus, Pager } from './ListParts'
import { expiredMessage } from './messages'
import PaymentScreen from './PaymentScreen'
import { formatDay, formatTime } from './time'
import TimerBox from './TimerBox'
import { useCountdown } from './useCountdown'
import { useList } from './useList'

// Asks the server to free a slot whose time is up. Done when the answer arrives,
// but after 2 seconds at most. A failure is fine: the cleanup job frees the slot later.
function releaseSlot(slotId, userId) {
  const release = api(`/slots/${slotId}/release`, { method: 'POST', userId }).catch(() => null)
  const twoSeconds = new Promise((resolve) => setTimeout(resolve, 2000))
  return Promise.race([release, twoSeconds])
}

export default function ClinicPage({ userId, clinic, onBack }) {
  const [page, setPage] = useState(0)
  const [paymentOpen, setPaymentOpen] = useState(false) // true while the payment screen is shown
  // The slots refresh every 2 seconds while they are on the screen.
  const slots = useList(`/clinics/${clinic.id}/slots?page=${page}`, userId, findMySlot, paymentOpen ? 0 : 2000)
  const [selectedId, setSelectedId] = useState(null) // the highlighted slot
  // Taken from the newest list, so it is no longer selected once somebody else takes it.
  const selected = slots.items.find((slot) => slot.id === selectedId && slot.status === 'AVAILABLE')
  const [holding, setHolding] = useState(false) // true while the hold request runs
  const [holdError, setHoldError] = useState(null)
  const [keptSlot, setMySlot] = useState(null)
  // The slot the user is holding or paying for. If the list shows it is booked, it was
  // booked in another tab, and there is no hold left to count down.
  const bookedElsewhere = slots.items.some((slot) => slot.id === keptSlot?.id && slot.status === 'BOOKED')
  const mySlot = bookedElsewhere && !paymentOpen ? null : keptSlot
  const [paymentLost, setPaymentLost] = useState(false) // true once a payment request got no answer
  const { secondsLeft, startCountdown } = useCountdown()
  const [message, setMessage] = useState(null)

  // Time is up while the clinic page is shown. The payment screen handles its own zero.
  useEffect(() => {
    if (mySlot && secondsLeft === 0 && !paymentOpen && !holding) checkZero()
  })

  function checkZero() {
    // After a lost payment the slot may be booked. The payment screen asks the server.
    if (paymentLost) setPaymentOpen(true)
    else timeIsUp()
  }

  // Used by both screens. Go to the slots at once; only loading them waits for the release.
  function timeIsUp() {
    const release = releaseSlot(mySlot.id, userId)
    forgetMySlot(expiredMessage(mySlot), release)
    // The same user may have booked it in another tab. Then "not charged" would be wrong.
    release.then((slot) => {
      if (slot?.status === 'BOOKED') setMessage(null)
    })
  }

  // Each time slots are loaded: the server knows best whether one of them is ours.
  function findMySlot(items) {
    if (paymentOpen) return // the payment screen already knows more than this list
    const found = items.find((slot) => slot.mine && slot.status !== 'BOOKED')
    if (found) {
      setMySlot(found)
      startCountdown(found.secondsLeft)
    } else {
      // Forget our slot if the list shows it is no longer ours. It may also be on another page.
      setMySlot((slot) => (items.some((item) => item.id === slot?.id) ? null : slot))
    }
  }

  function changePage(newPage) {
    setPage(newPage)
    setSelectedId(null)
    setHoldError(null)
    setMessage(null)
  }

  // Continues with the user's own slot. It may have been held in another tab.
  function openMySlot(slot) {
    if (mySlot?.id !== slot.id) {
      setMySlot(slot)
      startCountdown(slot.secondsLeft)
      setPaymentLost(false)
    }
    setPaymentOpen(true)
  }

  // Clicking the selected slot again unselects it.
  function selectSlot(slot) {
    setSelectedId(slot.id === selectedId ? null : slot.id)
    setHoldError(null)
    setMessage(null)
  }

  // Shows the slots with fresh data and an optional message.
  // With a promise, the slots are loaded when that promise is done.
  function showSlots(newMessage, waitFor) {
    setPaymentOpen(false)
    setSelectedId(null)
    setMessage(newMessage)
    slots.reload(waitFor)
    window.scrollTo(0, 0)
  }

  // The slot is booked or no longer ours: stop the timer and show the slots.
  function forgetMySlot(newMessage, waitFor) {
    setMySlot(null)
    showSlots(newMessage, waitFor)
  }

  async function hold() {
    setHolding(true)
    setHoldError(null)
    try {
      const slot = await api(`/slots/${selected.id}/hold`, { method: 'POST', userId })
      setMySlot(slot)
      startCountdown(slot.secondsLeft)
      setPaymentLost(false) // a new hold has no payments yet
      setPaymentOpen(true)
    } catch (error) {
      if (error.status === 409) showSlots(error.message)
      else setHoldError(error.message)
    }
    setHolding(false)
  }

  if (mySlot && paymentOpen) {
    return (
      <PaymentScreen
        slot={mySlot}
        setSlot={setMySlot}
        secondsLeft={secondsLeft}
        startCountdown={startCountdown}
        paymentLost={paymentLost}
        setPaymentLost={setPaymentLost}
        userId={userId}
        clinic={clinic}
        onBack={() => showSlots()}
        onTimeUp={timeIsUp}
        onDone={forgetMySlot}
      />
    )
  }

  return (
    <>
      <button className="link" onClick={onBack}>
        Back to clinics
      </button>
      <h1>{clinic.name}</h1>
      <p>
        {clinic.address}, {clinic.country}
      </p>
      <p>
        Times are shown in the clinic's time zone: <strong>{clinic.timeZone}</strong>
      </p>

      {mySlot && (
        <TimerBox slot={mySlot} secondsLeft={secondsLeft}>
          <div>
            {formatDay(mySlot.startsAt, mySlot.timeZone)}, {formatTime(mySlot.startsAt, mySlot.timeZone)}
          </div>
          <button className="primary" disabled={holding} onClick={() => setPaymentOpen(true)}>
            Continue
          </button>
        </TimerBox>
      )}

      {message && (
        <p className="message error" role="alert">
          {message}
        </p>
      )}

      <ListStatus list={slots} emptyText="There are no upcoming slots to show." />
      {groupByDay(slots.items).map((group) => (
        <section key={group.day}>
          <h2>{group.day}</h2>
          <ul className="slots">
            {group.slots.map((slot) => (
              <li key={slot.id}>
                <SlotButton
                  slot={slot}
                  selected={selected?.id === slot.id}
                  disabled={holding}
                  onClick={() => (slot.mine ? openMySlot(slot) : selectSlot(slot))}
                />
              </li>
            ))}
          </ul>
        </section>
      ))}
      <Pager page={page} hasNext={slots.hasNext} disabled={slots.loading || holding} onChange={changePage} />

      {selected && (
        <div className="hold-bar">
          <div>
            <strong>
              {formatDay(selected.startsAt, selected.timeZone)}, {formatTime(selected.startsAt, selected.timeZone)}
            </strong>
            <div>{selected.doctor.name}</div>
            {holdError && (
              <div className="error-text" role="alert">
                {holdError}
                <br />
                Please try again.
              </div>
            )}
          </div>
          <button className="primary" disabled={holding} onClick={hold}>
            Hold
          </button>
        </div>
      )}
    </>
  )
}

function SlotButton({ slot, selected, disabled, onClick }) {
  // The user's own HELD or PAYING slot can be opened again. BOOKED is final.
  const canSelect = slot.status === 'AVAILABLE' || (slot.mine && slot.status !== 'BOOKED')

  let className = 'slot'
  if (slot.mine) className += ' mine'
  if (selected) className += ' selected'

  return (
    <button className={className} aria-pressed={selected} disabled={disabled || !canSelect} onClick={onClick}>
      <strong>
        {formatTime(slot.startsAt, slot.timeZone)} - {formatTime(slot.endsAt, slot.timeZone)}
      </strong>
      <span>{slot.doctor.name}</span>
      <span>{slot.doctor.specialty}</span>
      <span className="status">{selected ? 'Selected' : statusText(slot)}</span>
    </button>
  )
}

function statusText(slot) {
  if (slot.status === 'AVAILABLE') return 'Available'
  if (slot.status === 'BOOKED') return 'Booked'
  if (!slot.mine) return 'On hold' // HELD or PAYING by somebody else
  return slot.status === 'PAYING' ? 'Payment in progress' : 'Held for you'
}

// The slots arrive earliest first, so a new day starts whenever the day changes.
function groupByDay(slots) {
  const groups = []
  for (const slot of slots) {
    const day = formatDay(slot.startsAt, slot.timeZone)
    const lastGroup = groups[groups.length - 1]
    if (lastGroup?.day === day) lastGroup.slots.push(slot)
    else groups.push({ day, slots: [slot] })
  }
  return groups
}
